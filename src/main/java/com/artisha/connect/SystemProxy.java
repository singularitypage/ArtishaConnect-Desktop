package com.artisha.connect;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    public static String describeMode(int port) { return "Системный прокси Windows → 127.0.0.1:" + port; }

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
