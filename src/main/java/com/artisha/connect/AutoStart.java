package com.artisha.connect;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

/** Per-user Windows autostart through the documented HKCU Run key (no admin rights needed). */
public final class AutoStart {
    private static final String RUN_KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run";
    private static final String VALUE_NAME = "Artisha Connect";
    private static final String FLAG = "--autostart";
    private static volatile String lastError = "";

    private AutoStart() {}

    public static String lastError() { return lastError; }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    /** Quoted launcher command stored in HKCU Run. Kept separate for deterministic tests. */
    static String commandLineFor(String launcher) {
        return "\"" + launcher.trim() + "\" " + FLAG;
    }

    static String launcherPath() {
        String explicit = System.getProperty("artisha.autostart.launcher", "").trim();
        if (!explicit.isEmpty()) return explicit;
        String appPath = System.getProperty("jpackage.app-path", "").trim();
        if (!appPath.isEmpty()) {
            try { Path p = Paths.get(appPath).toAbsolutePath().normalize(); if (Files.isRegularFile(p)) return p.toString(); } catch (Exception ignored) {}
        }
        try {
            Path home = CoreService.home();
            if (home != null) {
                Path app = home.getParent();
                Path install = app == null ? null : app.getParent();
                if (install != null) {
                    Path exe = install.resolve("Artisha Connect.exe");
                    if (Files.isRegularFile(exe)) return exe.toAbsolutePath().normalize().toString();
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static boolean isSupported() { return isWindows() && launcherPath() != null; }

    public static boolean isEnabled() {
        if (!isWindows()) return false;
        try {
            Process p = new ProcessBuilder("reg.exe", "query", RUN_KEY, "/v", VALUE_NAME).redirectErrorStream(true).start();
            boolean done = p.waitFor(4, TimeUnit.SECONDS);
            if (!done) { p.destroyForcibly(); return false; }
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return p.exitValue() == 0 && out.contains(VALUE_NAME);
        } catch (Exception e) { return false; }
    }

    /** Writes/removes the current-user Run value; returns false and sets lastError on failure. */
    public static boolean setEnabled(boolean enabled) {
        lastError = "";
        if (!isWindows()) { lastError = "Автозапуск доступен только в Windows"; return false; }
        if (enabled) {
            String launcher = launcherPath();
            if (launcher == null) { lastError = "Не найден исполняемый файл Artisha Connect"; return false; }
            String value = commandLineFor(launcher).replace("'", "''");
            String script = "$ErrorActionPreference='Stop'; $p='HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Run'; "
                    + "New-Item -Path $p -Force | Out-Null; "
                    + "Set-ItemProperty -Path $p -Name 'Artisha Connect' -Value '" + value + "' -Type String";
            return runPowerShell(script);
        }
        String script = "$ErrorActionPreference='SilentlyContinue'; "
                + "Remove-ItemProperty -Path 'HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Run' -Name 'Artisha Connect' -ErrorAction SilentlyContinue";
        return runPowerShell(script);
    }

    /**
     * Windows PowerShell handles registry values with spaces and quotes far more reliably than
     * reg.exe when launched through ProcessBuilder (which escapes inner quotes).
     */
    private static boolean runPowerShell(String script) {
        try {
            String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
            Process p = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-EncodedCommand", encoded)
                    .redirectErrorStream(true).start();
            boolean done = p.waitFor(8, TimeUnit.SECONDS);
            if (!done) { p.destroyForcibly(); lastError = "PowerShell не ответил"; return false; }
            p.getInputStream().readAllBytes();
            if (p.exitValue() == 0) return true;
            lastError = "Windows не принял изменение автозапуска";
            return false;
        } catch (Exception e) { lastError = e.getMessage() == null ? e.toString() : e.getMessage(); return false; }
    }

    private static String firstLine(String s) {
        if (s == null) return "";
        for (String line : s.split("\\R")) if (!line.trim().isEmpty()) return line.trim();
        return "";
    }
}
