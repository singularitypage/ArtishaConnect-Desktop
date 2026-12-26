package com.artisha.connect;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Preflight guard for the Windows TUN mode. Two active Wintun/TUN clients (and especially two
 * clients using the same 172.19.0.1 subnet) compete for the routing table: packets to the VPN
 * endpoint itself can end up in the other tunnel and every dial fails with "i/o timeout".
 * We refuse to start silently in that situation and name the conflicting adapter instead.
 */
final class NetworkGuard {
    private NetworkGuard() {}

    /** The dedicated Artisha TUN name; distinct from the generic tun0/Throne defaults. */
    static final String OWN_TUN_NAME = "artisha-tun";

    static final class TunAdapter {
        final String name;
        final String description;
        final String driver;
        final String ifIndex;

        TunAdapter(String name, String description, String driver, String ifIndex) {
            this.name = name == null ? "" : name;
            this.description = description == null ? "" : description;
            this.driver = driver == null ? "" : driver;
            this.ifIndex = ifIndex == null ? "" : ifIndex;
        }
    }

    static List<TunAdapter> parseAdapters(String output) {
        List<TunAdapter> result = new ArrayList<>();
        if (output == null) return result;
        for (String line : output.split("\\R")) {
            String[] fields = line.trim().split("\\t", -1);
            if (fields.length >= 4 && !fields[0].isEmpty()) {
                result.add(new TunAdapter(fields[0], fields[1], fields[2], fields[3]));
            }
        }
        return result;
    }

    private static boolean looksLikeTun(TunAdapter adapter) {
        String text = (adapter.name + " " + adapter.description + " " + adapter.driver).toLowerCase(Locale.ROOT);
        return text.contains("wintun") || text.contains("tun") || text.contains("tap-") || text.contains("wireguard");
    }

    /** Returns active TUN adapters except Artisha's own interface. */
    static List<TunAdapter> conflicts(List<TunAdapter> adapters) {
        List<TunAdapter> result = new ArrayList<>();
        for (TunAdapter adapter : adapters) {
            if (looksLikeTun(adapter) && !OWN_TUN_NAME.equalsIgnoreCase(adapter.name)) result.add(adapter);
        }
        return result;
    }

    static String conflictMessage(List<TunAdapter> conflicts) {
        StringBuilder names = new StringBuilder();
        boolean throne = false;
        for (TunAdapter adapter : conflicts) {
            if (names.length() > 0) names.append(", ");
            names.append(adapter.name);
            if (!adapter.description.isEmpty()) names.append(" (").append(adapter.description).append(")");
            if (adapter.name.toLowerCase(Locale.ROOT).contains("throne")) throne = true;
        }
        String how = throne
                ? "Полностью закройте Throne (Throne.exe и ThroneCore.exe) и отключите его автозапуск. "
                : "Полностью закройте другой VPN-клиент и отключите его автозапуск. ";
        return "Конфликт VPN: активен другой TUN-адаптер — " + names + ". " + how
                + "Одновременно два TUN работать не могут: их маршруты перехватывают трафик друг друга. После этого повторите подключение.";
    }

    private static List<TunAdapter> activeAdapters() {
        if (!Platform.isWindows()) return new ArrayList<>();
        String script = "[Console]::OutputEncoding=[System.Text.Encoding]::UTF8; $ErrorActionPreference='SilentlyContinue'; "
                + "Get-NetAdapter | Where-Object { $_.Status -eq 'Up' } | ForEach-Object { "
                + "$_.Name + [char]9 + $_.InterfaceDescription + [char]9 + $_.DriverDescription + [char]9 + $_.ifIndex }";
        try {
            Process process = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script)
                    .redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!process.waitFor(6, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new ArrayList<>();
            }
            if (process.exitValue() != 0) return new ArrayList<>();
            return parseAdapters(output);
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    static List<TunAdapter> activeTunConflicts() {
        return conflicts(activeAdapters());
    }

    /** Throws a readable, blocking error before sing-box starts if another active TUN exists. */
    static void requireNoConflictingTun() {
        if (!Platform.isWindows()) return;
        List<TunAdapter> conflicts = activeTunConflicts();
        if (!conflicts.isEmpty()) throw new IllegalStateException(conflictMessage(conflicts));
    }
}
