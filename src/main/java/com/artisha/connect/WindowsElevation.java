package com.artisha.connect;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Belt-and-braces Windows elevation. The jpackage launcher manifest is patched to
 * requireAdministrator at build time, so Explorer/shortcuts start elevated directly. This class
 * only covers launches that bypass that exe (dev runs, damaged installer, automated launchers):
 * a non-elevated UI process relaunches itself through UAC once and exits before creating any
 * UI, tray icon or Engine.
 */
final class WindowsElevation {
    private WindowsElevation() {}

    static String launcherPath() {
        String appPath = System.getProperty("jpackage.app-path", "").trim();
        if (!appPath.isEmpty()) {
            try { Path p = Paths.get(appPath).toAbsolutePath().normalize(); if (Files.isRegularFile(p)) return p.toString(); } catch (Exception ignored) {}
        }
        try {
            String command = ProcessHandle.current().info().command().orElse("").trim();
            if (!command.isEmpty()) {
                String lower = command.toLowerCase(java.util.Locale.ROOT);
                if (!lower.endsWith("java.exe") && !lower.endsWith("javaw.exe")) return command;
            }
        } catch (Exception ignored) {}
        return "";
    }

    /** PowerShell script for Start-Process -Verb RunAs; package-private for deterministic tests. */
    static String powerShellScript(String exe, String[] args) {
        StringBuilder b = new StringBuilder("$ErrorActionPreference='Stop'; Start-Process -FilePath '");
        b.append(exe == null ? "" : exe.replace("'", "''")).append("' -Verb RunAs");
        List<String> a = new ArrayList<>();
        if (args != null) for (String arg : args) if (arg != null && !arg.isEmpty()) a.add(arg);
        if (!a.isEmpty()) {
            b.append(" -ArgumentList @(");
            for (int i = 0; i < a.size(); i++) {
                if (i > 0) b.append(',');
                b.append("'").append(a.get(i).replace("'", "''")).append("'");
            }
            b.append(")");
        }
        return b.toString();
    }

    /** Returns true when a fresh elevated copy was requested; caller must then exit. */
    static boolean relaunch(String[] args) {
        String exe = launcherPath();
        if (exe.isEmpty()) return false;
        try {
            String script = powerShellScript(exe, args);
            String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
            Process p = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-EncodedCommand", encoded).redirectErrorStream(true).start();
            p.getOutputStream().close();
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
