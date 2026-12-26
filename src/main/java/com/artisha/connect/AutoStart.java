package com.artisha.connect;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

/** Per-user autostart: Windows HKCU Run key or freedesktop XDG autostart entry on Linux. */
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
        String appImage = System.getenv("APPIMAGE");
        if (appImage != null && !appImage.trim().isEmpty() && Files.isRegularFile(Paths.get(appImage))) return Paths.get(appImage).toAbsolutePath().normalize().toString();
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
                    Path exe = install.resolve(Platform.launcherName());
                    if (Files.isRegularFile(exe)) return exe.toAbsolutePath().normalize().toString();
                    Path bin = install.resolve("bin").resolve(Platform.launcherName());
                    if (Files.isRegularFile(bin)) return bin.toAbsolutePath().normalize().toString();
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static boolean isSupported() { return (isWindows() || Platform.isLinux()) && launcherPath() != null; }

    public static boolean isEnabled() {
        if (Platform.isLinux()) {
            try { return Files.isRegularFile(Platform.autostartFile()); } catch (Exception e) { return false; }
        }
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
        if (Platform.isLinux()) return setLinuxAutostart(enabled);
        if (!isWindows()) { lastError = "Автозапуск недоступен на этой ОС"; return false; }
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

    private static boolean setLinuxAutostart(boolean enabled) {
        Path file = Platform.autostartFile();
        try {
            if (!enabled) {
                Files.deleteIfExists(file);
                return true;
            }
            String launcher = launcherPath();
            if (launcher == null) { lastError = "Не найден исполняемый файл Artisha Connect"; return false; }
            Files.createDirectories(file.getParent());
            StringBuilder d = new StringBuilder();
            d.append("[Desktop Entry]\n");
            d.append("Type=Application\n");
            d.append("Version=1.0\n");
            d.append("Name=Artisha Connect\n");
            d.append("Comment=Artisha Connect — защищённое сетевое подключение\n");
            d.append("Exec=").append(desktopQuote(launcher)).append(" --autostart\n");
            d.append("TryExec=").append(desktopQuote(launcher)).append("\n");
            d.append("Icon=artisha-connect\n");
            d.append("Terminal=false\n");
            d.append("X-GNOME-Autostart-enabled=true\n");
            d.append("StartupNotify=false\n");
            Files.writeString(file, d.toString(), StandardCharsets.UTF_8);
            return true;
        } catch (Exception e) { lastError = e.getMessage() == null ? e.toString() : e.getMessage(); return false; }
    }

    /** Quotes an Exec/TryExec argument per the freedesktop Desktop Entry specification. */
    static String desktopQuote(String path) {
        String s = path == null ? "" : path.trim();
        if (!s.isEmpty() && s.matches("[A-Za-z0-9_./:@%+=,-]+")) return s.replace("%", "%%");
        String escaped = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("`", "\\`").replace("$", "\\$").replace("%", "%%");
        return "\"" + escaped + "\"";
    }

    private static String firstLine(String s) {
        if (s == null) return "";
        for (String line : s.split("\\R")) if (!line.trim().isEmpty()) return line.trim();
        return "";
    }
}
