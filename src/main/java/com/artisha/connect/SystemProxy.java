package com.artisha.connect;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Base64;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Windows per-user system proxy management through the documented Internet Settings registry
 * values. The previous user settings are backed up to a file and restored on disconnect/exit.
 */
public final class SystemProxy {
    private static final String KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings";
    private static final String[] VALUES = {"ProxyEnable", "ProxyServer", "ProxyOverride"};

    private SystemProxy() {}

    public static boolean enable(int port, Path backupFile, Consumer<String> log) {
        if (Platform.isLinux()) return enableLinux(port, backupFile, log);
        try {
            if (!Files.exists(backupFile)) {
                Map<String, Map<String, Object>> backup = new LinkedHashMap<>();
                for (String name : VALUES) {
                    String[] v = query(name);
                    if (v == null) backup.put(name, null);
                    else {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("type", v[0]); m.put("data", v[1]); backup.put(name, m);
                    }
                }
                Files.createDirectories(backupFile.getParent());
                Files.writeString(backupFile, Json.pretty(backup), StandardCharsets.UTF_8);
            }
            boolean ok = true;
            ok &= reg("add", "ProxyEnable", "REG_DWORD", "1");
            ok &= reg("add", "ProxyServer", "REG_SZ", "127.0.0.1:" + port);
            ok &= reg("add", "ProxyOverride", "REG_SZ", "localhost;127.*;10.*;192.168.*;<local>");
            notifyWinInet();
            if (log != null) log.accept(ok ? "Системный прокси Windows включён: 127.0.0.1:" + port : "Не удалось применить системный прокси Windows");
            return ok;
        } catch (Exception e) {
            if (log != null) log.accept("Ошибка системного прокси: " + e.getMessage());
            return false;
        }
    }

    public static boolean restore(Path backupFile, Consumer<String> log) {
        if (!Files.exists(backupFile)) return true;
        try {
            Map<String, Object> backup = Json.object(Json.parse(Files.readString(backupFile, StandardCharsets.UTF_8)));
            String platform = Json.str(backup.get("platform"));
            if (platform.startsWith("linux-")) return restoreLinux(backup, backupFile, log);
            boolean ok = true;
            for (String name : VALUES) {
                Object raw = backup.get(name);
                if (raw instanceof Map<?, ?>) {
                    Map<String, Object> m = Json.object(raw);
                    ok &= reg("add", name, Json.str(m.get("type")), Json.str(m.get("data")));
                } else {
                    // The value was absent before we changed it; remove our override.
                    run(List.of("reg", "delete", KEY, "/v", name, "/f"));
                }
            }
            notifyWinInet();
            Files.deleteIfExists(backupFile);
            if (log != null) log.accept("Системный прокси Windows восстановлен");
            return ok;
        } catch (Exception e) {
            if (log != null) log.accept("Не удалось восстановить системный прокси: " + e.getMessage());
            return false;
        }
    }

    /** Called at startup if a previous run left a backup behind (for example after a crash). */
    public static boolean restoreIfStale(Path backupFile, Consumer<String> log) {
        return Files.exists(backupFile) && restore(backupFile, log);
    }

    private static boolean reg(String action, String name, String type, String data) {
        return run(List.of("reg", action, KEY, "/v", name, "/t", type, "/d", data, "/f")).exit == 0;
    }

    private static String[] query(String name) throws Exception {
        Result r = run(List.of("reg", "query", KEY, "/v", name));
        if (r.exit != 0) return null;
        for (String line : r.output.split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith(name)) continue;
            String[] parts = trimmed.split("\\s{2,}");
            if (parts.length >= 3) return new String[]{parts[1].trim(), parts[2].trim()};
        }
        return null;
    }

    public static String describeMode(int port) { return "Системный прокси ОС → 127.0.0.1:" + port; }

    // ------------------------------------------------------------------ Linux

    private static final String[][] GNOME_PROXY_KEYS = {
        {"org.gnome.system.proxy", "mode"},
        {"org.gnome.system.proxy", "ignore-hosts"},
        {"org.gnome.system.proxy.http", "host"}, {"org.gnome.system.proxy.http", "port"},
        {"org.gnome.system.proxy.https", "host"}, {"org.gnome.system.proxy.https", "port"},
        {"org.gnome.system.proxy.socks", "host"}, {"org.gnome.system.proxy.socks", "port"},
        {"org.gnome.system.proxy.ftp", "host"}, {"org.gnome.system.proxy.ftp", "port"}
    };

    private static boolean enableLinux(int port, Path backupFile, Consumer<String> log) {
        try {
            if (hasCommand("gsettings")) {
                if (!Files.exists(backupFile)) {
                    Map<String, Object> values = new LinkedHashMap<>();
                    for (String[] k : GNOME_PROXY_KEYS) values.put(k[0] + "|" + k[1], run(List.of("gsettings", "get", k[0], k[1])).output.trim());
                    Map<String, Object> backup = new LinkedHashMap<>(); backup.put("platform", "linux-gnome"); backup.put("values", values);
                    Files.createDirectories(backupFile.getParent()); Files.writeString(backupFile, Json.pretty(backup), StandardCharsets.UTF_8);
                }
                boolean ok = true;
                ok &= gsets("org.gnome.system.proxy", "mode", "'manual'");
                for (String scheme : new String[]{"http", "https", "socks", "ftp"}) {
                    String schema = "org.gnome.system.proxy." + scheme;
                    ok &= gsets(schema, "host", "'127.0.0.1'");
                    ok &= gsets(schema, "port", String.valueOf(port));
                }
                if (ok) {
                    if (log != null) log.accept("Системный прокси GNOME включён: 127.0.0.1:" + port);
                    return true;
                }
                // A KDE session can have the GLib tools installed without GNOME schemas; try KDE next.
                restore(backupFile, log);
            }
            if (isKde()) {
                if (!Files.exists(backupFile)) {
                    Path kioslaverc = Platform.xdgConfigHome().resolve("kioslaverc");
                    Map<String, Object> backup = new LinkedHashMap<>(); backup.put("platform", "linux-kde");
                    backup.put("original", Files.isRegularFile(kioslaverc) ? Base64.getEncoder().encodeToString(Files.readAllBytes(kioslaverc)) : "");
                    Files.createDirectories(backupFile.getParent()); Files.writeString(backupFile, Json.pretty(backup), StandardCharsets.UTF_8);
                }
                Map<String, String> kv = new LinkedHashMap<>();
                kv.put("ProxyType", "1");
                kv.put("httpProxy", "http://127.0.0.1:" + port); kv.put("httpsProxy", "http://127.0.0.1:" + port);
                kv.put("socksProxy", "socks://127.0.0.1:" + port); kv.put("NoProxyFor", "localhost,127.0.0.1,::1");
                setIni(Platform.xdgConfigHome().resolve("kioslaverc"), "Proxy Settings", kv);
                // Ask KIO to reread kioslaverc when DBus tools are present; failure is harmless.
                for (String dbus : new String[]{"qdbus6", "qdbus"}) if (hasCommand(dbus)) { run(List.of(dbus, "org.kde.KIO.Scheduler", "/KIO/Scheduler", "reparseSlaveConfiguration", "")); break; }
                if (log != null) log.accept("Системный прокси KDE включён: 127.0.0.1:" + port);
                return true;
            }
            if (log != null) log.accept("Системный прокси не настроен автоматически: используйте 127.0.0.1:" + port + " (HTTP/SOCKS5) в настройках приложений или окружении");
            return false;
        } catch (Exception e) { if (log != null) log.accept("Ошибка системного прокси: " + e.getMessage()); return false; }
    }

    private static boolean restoreLinux(Map<String, Object> backup, Path backupFile, Consumer<String> log) throws Exception {
        String platform = Json.str(backup.get("platform"));
        if ("linux-gnome".equals(platform)) {
            Map<String, Object> values = Json.object(backup.get("values"));
            boolean ok = true;
            for (Map.Entry<String, Object> e : values.entrySet()) {
                String[] parts = e.getKey().split("\\|", 2); if (parts.length != 2) continue;
                ok &= gsets(parts[0], parts[1], Json.str(e.getValue()));
            }
            Files.deleteIfExists(backupFile);
            if (log != null) log.accept(ok ? "Системный прокси GNOME восстановлен" : "Не удалось полностью восстановить системный прокси GNOME");
            return ok;
        }
        if ("linux-kde".equals(platform)) {
            Path kioslaverc = Platform.xdgConfigHome().resolve("kioslaverc");
            String original = Json.str(backup.get("original"));
            if (original.isEmpty()) Files.deleteIfExists(kioslaverc);
            else Files.write(kioslaverc, Base64.getDecoder().decode(original));
            Files.deleteIfExists(backupFile);
            if (log != null) log.accept("Системный прокси KDE восстановлен");
            return true;
        }
        Files.deleteIfExists(backupFile);
        return true;
    }

    private static boolean gsets(String schema, String key, String value) { return run(List.of("gsettings", "set", schema, key, value)).exit == 0; }

    private static boolean isKde() {
        String desktop = System.getenv("XDG_CURRENT_DESKTOP");
        return (desktop != null && desktop.toUpperCase(Locale.ROOT).contains("KDE")) || hasCommand("kwriteconfig6") || hasCommand("kwriteconfig5");
    }

    private static boolean hasCommand(String name) {
        try {
            Process p = new ProcessBuilder("sh", "-c", "command -v " + name + " >/dev/null 2>&1").start();
            return p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) { return false; }
    }

    /** Edits an INI file in place while preserving unrelated groups and keys. */
    private static void setIni(Path file, String group, Map<String, String> updates) throws Exception {
        java.util.List<String> lines = Files.isRegularFile(file) ? new java.util.ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8)) : new java.util.ArrayList<>();
        int start = -1;
        for (int i = 0; i < lines.size(); i++) if (("[" + group + "]").equals(lines.get(i).trim())) { start = i; break; }
        if (start < 0) { lines.add("[" + group + "]"); start = lines.size() - 1; }
        int end = lines.size();
        for (int i = start + 1; i < lines.size(); i++) if (lines.get(i).trim().startsWith("[") && lines.get(i).trim().endsWith("]")) { end = i; break; }
        Map<String, String> pending = new LinkedHashMap<>(updates);
        for (int i = start + 1; i < end; i++) {
            String line = lines.get(i); int eq = line.indexOf('='); if (eq <= 0) continue;
            String key = line.substring(0, eq).trim();
            if (pending.containsKey(key)) { lines.set(i, key + "=" + pending.remove(key)); }
        }
        int insertAt = end;
        for (Map.Entry<String, String> e : pending.entrySet()) lines.add(insertAt++, e.getKey() + "=" + e.getValue());
        Files.createDirectories(file.getParent()); Files.write(file, lines, StandardCharsets.UTF_8);
    }

    private static void notifyWinInet() {
        String script = "$sig='[DllImport(\"wininet.dll\",SetLastError=true)] public static extern bool InternetSetOption(IntPtr hInternet,int dwOption,IntPtr lpBuffer,int dwBufferLength);';" +
            "$t=Add-Type -MemberDefinition $sig -Name WinInet -Namespace Native -PassThru;" +
            "[Native.WinInet]::InternetSetOption([IntPtr]::Zero,39,[IntPtr]::Zero,0) | Out-Null;" +
            "[Native.WinInet]::InternetSetOption([IntPtr]::Zero,37,[IntPtr]::Zero,0) | Out-Null";
        try { run(List.of("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script)); } catch (Exception ignored) {}
    }

    private static final class Result { final int exit; final String output; Result(int e, String o) { exit = e; output = o; } }

    private static Result run(List<String> command) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            String output = readAll(process.getInputStream());
            boolean finished = process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
            if (!finished) { process.destroyForcibly(); return new Result(-1, output); }
            return new Result(process.exitValue(), output);
        } catch (Exception e) { return new Result(-1, e.toString()); }
    }

    private static String readAll(InputStream input) {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096]; int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }
}
