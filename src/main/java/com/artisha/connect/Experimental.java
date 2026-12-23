package com.artisha.connect;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Shared opt-in switch for the experimental Avalonia desktop channel. */
public final class Experimental {
    private Experimental() {}
    public static final String AVALONIA_MANIFEST_URL = "https://github.com/singularitypage/ArtishaConnect-Desktop/releases/download/v2.2.0-avalonia-experimental/latest-experimental.json";
    public static Path file() {
        String appdata = System.getenv("APPDATA");
        if (appdata == null || appdata.isEmpty()) appdata = System.getProperty("user.home", ".");
        return Paths.get(appdata, "ArtishaConnect", "experimental-features.json");
    }
    public static boolean isAvaloniaEnabled() {
        try {
            Path p = file(); if (!Files.isRegularFile(p)) return false;
            java.util.Map<String,Object> m = Json.object(Json.parse(Files.readString(p, StandardCharsets.UTF_8)));
            return Boolean.TRUE.equals(m.get("avalonia"));
        } catch (Exception ignored) { return false; }
    }
    public static void setAvaloniaEnabled(boolean on) {
        try { Path p = file(); Files.createDirectories(p.getParent()); Files.writeString(p, "{\n  \"avalonia\": " + on + "\n}\n", StandardCharsets.UTF_8); } catch (Exception ignored) {}
    }
}
