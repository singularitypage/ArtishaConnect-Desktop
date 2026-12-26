package com.artisha.connect;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Linux GUI elevation: pkexec (polkit password window), with a sudo askpass fallback. */
final class LinuxElevation {
    private static volatile String lastError = "";
    private LinuxElevation() {}

    static String lastError() { return lastError; }

    /** Environment that lets the root process keep the user's settings and X11/Wayland session. */
    static LinkedHashMap<String, String> environmentForElevated() {
        LinkedHashMap<String, String> env = new LinkedHashMap<>();
        String[] keys = {"DISPLAY", "WAYLAND_DISPLAY", "XAUTHORITY", "XDG_RUNTIME_DIR", "DBUS_SESSION_BUS_ADDRESS",
                "XDG_SESSION_TYPE", "XDG_CURRENT_DESKTOP", "DESKTOP_SESSION", "LANG", "LC_ALL", "LC_CTYPE",
                "LANGUAGE", "PATH", "APPIMAGE", "APPDIR", "TERM", "COLORTERM"};
        for (String key : keys) {
            String value = System.getenv(key);
            if (value != null && !value.isEmpty()) env.put(key, value);
        }
        // The root JVM must read the same profiles/settings as the unprivileged UI process.
        env.put("XDG_CONFIG_HOME", Platform.xdgConfigHome().toString());
        env.put("XDG_DATA_HOME", Platform.xdgDataHome().toString());
        String cache = System.getenv("XDG_CACHE_HOME");
        if (cache == null || cache.isEmpty()) cache = Platform.home().resolve(".cache").toString();
        env.put("XDG_CACHE_HOME", cache);
        env.put("HOME", Platform.home().toString());
        return env;
    }

    static String findExecutable(String name) {
        String path = System.getenv("PATH");
        if (path != null) for (String dir : path.split(File.pathSeparator)) {
            try { Path p = Paths.get(dir, name); if (Files.isRegularFile(p) && Files.isExecutable(p)) return p.toAbsolutePath().normalize().toString(); } catch (Exception ignored) {}
        }
        for (String fixed : new String[]{"/usr/bin/" + name, "/bin/" + name, "/usr/local/bin/" + name}) {
            try { Path p = Paths.get(fixed); if (Files.isRegularFile(p) && Files.isExecutable(p)) return p.toString(); } catch (Exception ignored) {}
        }
        return null;
    }

    static String launcherPath() {
        String launcher = AutoStart.launcherPath();
        if (launcher == null || launcher.trim().isEmpty()) return null;
        try { return Files.isRegularFile(Paths.get(launcher)) ? launcher : null; } catch (Exception e) { return null; }
    }

    /** Command array for pkexec (testable without spawning). */
    static List<String> pkexecCommand(String pkexec, String launcher) {
        List<String> cmd = new ArrayList<>();
        cmd.add(pkexec);
        cmd.add(envExecutable());
        for (Map.Entry<String, String> e : environmentForElevated().entrySet()) cmd.add(e.getKey() + "=" + e.getValue());
        cmd.add(launcher);
        return cmd;
    }

    private static String envExecutable() {
        String env = findExecutable("env");
        return env != null ? env : "/usr/bin/env";
    }

    private static String shQuote(String value) { return "'" + value.replace("'", "'\"'\"'") + "'"; }

    /** Starts the system authentication window and relaunches the app; caller closes the old UI. */
    static boolean relaunch() {
        lastError = "";
        if (!Platform.isLinux()) { lastError = "Только для Linux"; return false; }
        try {
            String launcher = launcherPath();
            if (launcher == null || !Files.isExecutable(Paths.get(launcher))) {
                lastError = "Не найден исполняемый файл Artisha Connect для перезапуска с правами root";
                return false;
            }
            String pkexec = findExecutable("pkexec");
            if (pkexec != null) {
                ProcessBuilder pb = new ProcessBuilder(pkexecCommand(pkexec, launcher));
                pb.redirectInput(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
                pb.start();
                return true;
            }
            String sudo = findExecutable("sudo");
            if (sudo != null) {
                Path askpass = Platform.configDir().resolve("sudo-askpass.sh");
                Files.createDirectories(askpass.getParent());
                String script = "#!/bin/sh\nexec " + shQuote(launcher) + " --askpass \"$@\"\n";
                Files.writeString(askpass, script, StandardCharsets.UTF_8);
                askpass.toFile().setExecutable(true, true);
                List<String> cmd = new ArrayList<>(); cmd.add(sudo); cmd.add("-A"); cmd.add(envExecutable());
                for (Map.Entry<String, String> e : environmentForElevated().entrySet()) cmd.add(e.getKey() + "=" + e.getValue());
                cmd.add(launcher);
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.environment().put("SUDO_ASKPASS", askpass.toString());
                pb.redirectInput(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
                pb.start();
                return true;
            }
            lastError = "Не найден pkexec (polkit) или sudo — установите polkit либо запустите Artisha Connect через sudo";
            return false;
        } catch (Exception e) {
            lastError = e.getMessage() == null ? e.toString() : e.getMessage();
            return false;
        }
    }
}