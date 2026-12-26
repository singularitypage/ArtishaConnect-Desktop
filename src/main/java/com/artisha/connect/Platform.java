package com.artisha.connect;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

/** Small OS abstraction so the same desktop client runs on Windows and Linux. */
public final class Platform {
    private Platform() {}

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    public static boolean isLinux() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux");
    }

    public static String name() { return isWindows() ? "Windows" : (isLinux() ? "Linux" : System.getProperty("os.name", "PC")); }
    public static String launcherName() { return isWindows() ? "Artisha Connect.exe" : "ArtishaConnect"; }

    public static Path home() { return Paths.get(System.getProperty("user.home", ".")).toAbsolutePath().normalize(); }
    public static Path xdgConfigHome() {
        String v = System.getenv("XDG_CONFIG_HOME");
        return v != null && !v.trim().isEmpty() ? Paths.get(v).toAbsolutePath().normalize() : home().resolve(".config");
    }
    public static Path xdgDataHome() {
        String v = System.getenv("XDG_DATA_HOME");
        return v != null && !v.trim().isEmpty() ? Paths.get(v).toAbsolutePath().normalize() : home().resolve(".local/share");
    }
    public static Path configDir() {
        if (isWindows()) {
            Path base = Paths.get(System.getenv().getOrDefault("APPDATA", home().toString()));
            return base.resolve("ArtishaConnect");
        }
        return xdgConfigHome().resolve("ArtishaConnect");
    }
    public static Path dataDir() {
        if (isWindows()) {
            Path old = configDir();
            return old;
        }
        return xdgDataHome().resolve("ArtishaConnect");
    }
    public static Path experimentalFile() { return configDir().resolve("experimental-features.json"); }
    public static Path autostartFile() { return xdgConfigHome().resolve("autostart/artisha-connect.desktop"); }
    public static Path ensureDataDir() { try { Files.createDirectories(dataDir()); } catch (Exception ignored) {} return dataDir(); }
}