package com.artisha.connect;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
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

    private static final String[] OTHER_VPN_MARKERS = {
            "throne", "sing-box", "singbox", "mihomo", "clash", "nekoray", "nekobox", "hiddify",
            "xray", "v2ray", "wireguard", "openvpn", "amnezia", "mullvad", "nordvpn", "protonvpn",
            "surfshark", "windscribe", "cyberghost", "expressvpn", "outline", "psiphon", "lantern"
    };

    /** A process is a force-close target only if its executable path names another VPN stack. */
    static boolean looksLikeOtherVpnProcess(String executablePath) {
        if (executablePath == null) return false;
        String lower = executablePath.toLowerCase(Locale.ROOT).replace('\\', '/');
        if (lower.contains("artishaconnect") || lower.contains("artisha connect") || lower.contains("artisha-connect")) return false;
        for (String marker : OTHER_VPN_MARKERS) if (lower.contains(marker)) return true;
        return false;
    }

    private static String exeName(ProcessHandle h) {
        String path = h.info().command().orElse("");
        int cut = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return cut >= 0 ? path.substring(cut + 1) : (path.isEmpty() ? ("PID " + h.pid()) : path);
    }

    /** Image names for PIDs whose executable path is unavailable (e.g. a watchdog-launched core). */
    private static Map<Long, String> processNamesByPid() {
        Map<Long, String> result = new HashMap<>();
        String script = "[Console]::OutputEncoding=[System.Text.Encoding]::UTF8; "
                + "Get-Process -ErrorAction SilentlyContinue | ForEach-Object { $_.Id.ToString() + [char]9 + $_.ProcessName }";
        try {
            Process p = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script)
                    .redirectErrorStream(true).start();
            String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(5, TimeUnit.SECONDS)) { p.destroyForcibly(); return result; }
            if (p.exitValue() != 0) return result;
            for (String line : output.split("\\R")) {
                String[] f = line.trim().split("\\t", -1);
                if (f.length >= 2) { try { result.put(Long.parseLong(f[0]), f[1]); } catch (NumberFormatException ignored) {} }
            }
        } catch (Exception ignored) {}
        return result;
    }

    /**
     * Experimental opt-in. Closes other active VPN/TUN clients (Throne, Mihomo/Clash, sing-box,
     * WireGuard, OpenVPN, etc.) that are known to hold similar Wintun adapters. Only executable
     * paths are matched; browsers, games and unrelated programs are never touched.
     */
    static List<String> stopConflictingVpnProcesses(List<TunAdapter> conflicts) {
        List<ProcessHandle> victims = new ArrayList<>();
        List<String> names = new ArrayList<>();
        if (!Platform.isWindows() || conflicts == null || conflicts.isEmpty()) return names;
        long ownPid = ProcessHandle.current().pid();
        Map<Long, String> imageNames = processNamesByPid();
        ProcessHandle.allProcesses().forEach(h -> {
            try {
                if (h.pid() == ownPid) return;
                String exe = h.info().command().orElse("");
                String image = imageNames.getOrDefault(h.pid(), "");
                if (!looksLikeOtherVpnProcess(exe) && !looksLikeOtherVpnProcess(image)) return;
                victims.add(h);
                names.add(!image.isEmpty() ? image : exeName(h));
            } catch (Throwable ignored) {}
        });
        for (ProcessHandle h : victims) {
            try { h.destroyForcibly(); } catch (Throwable ignored) {}
        }
        return names;
    }

    /**
     * Experimental "выбивать чужие VPN". Returns names of stopped processes (empty when there was
     * no conflict), then waits until the conflicting TUN adapters/routes are gone. If the conflict
     * remains, it throws the normal explanatory conflict error.
     */
    static List<String> forceClearConflictingTun() {
        List<TunAdapter> conflicts = activeTunConflicts();
        if (conflicts.isEmpty()) return new ArrayList<>();
        List<String> stopped = stopConflictingVpnProcesses(conflicts);
        if (stopped.isEmpty()) {
            throw new IllegalStateException("Не удалось найти процесс другого VPN/TUN. " + conflictMessage(conflicts));
        }
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            if (activeTunConflicts().isEmpty()) return stopped;
        }
        throw new IllegalStateException("Закрыл " + String.join(", ", stopped)
                + ", но чужой TUN-маршрут остался. " + conflictMessage(activeTunConflicts()));
    }

    /** Throws a readable, blocking error before sing-box starts if another active TUN exists. */
    static void requireNoConflictingTun() {
        if (!Platform.isWindows()) return;
        List<TunAdapter> conflicts = activeTunConflicts();
        if (!conflicts.isEmpty()) throw new IllegalStateException(conflictMessage(conflicts));
    }
}
