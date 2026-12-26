package com.artisha.connect;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Finds a country flag in a profile name (flag emoji or a country/city alias) and draws the
 * bundled PNG. Copying a flag image into resources/flags and naming the profile with its
 * two-letter code also works, so custom flags need no code change.
 */
public final class CountryFlags {
    public static final class Flag {
        public final String code;
        public final String displayName;
        public final String countryName;

        Flag(String code, String displayName, String countryName) {
            this.code = code; this.displayName = displayName; this.countryName = countryName == null ? "" : countryName;
        }
    }

    private static final class Alias { final String text; final String code; Alias(String text, String code) { this.text = text; this.code = code; } }
    private static final ConcurrentMap<String, Optional<Flag>> CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentMap<String, BufferedImage> IMAGES = new ConcurrentHashMap<>();
    private static final java.util.Set<String> MISSING = ConcurrentHashMap.newKeySet();
    private static volatile boolean catalogLoaded;
    private static volatile List<Alias> aliases = new ArrayList<>();
    private static volatile Map<String, String> countryNames = new java.util.HashMap<>();

    private CountryFlags() {}

    private static synchronized void loadCatalog() {
        if (catalogLoaded) return;
        catalogLoaded = true;
        try {
            Object root = Json.parse(Files.readString(CoreService.resource("countries.json"), StandardCharsets.UTF_8));
            for (Object value : Json.array(root)) {
                Map<String, Object> row = Json.object(value);
                String code = Json.str(row.get("code")).trim().toUpperCase(Locale.ROOT);
                String name = Json.str(row.get("name")).trim();
                if (code.isEmpty()) continue;
                if (!name.isEmpty()) countryNames.put(code, name);
                for (Object a : Json.array(row.get("aliases"))) {
                    String raw = String.valueOf(a);
                    String norm = normalize(raw).trim();
                    if (norm.length() >= 3) aliases.add(new Alias(norm, code));
                }
            }
            aliases.sort(Comparator.comparingInt((Alias a) -> a.text.length()).reversed());
        } catch (Throwable ignored) { aliases = new ArrayList<>(); }
    }

    /** Lowercase, ё→е and non-letter/digit runs to single spaces, with surrounding spaces. */
    private static String normalize(String text) {
        String s = text == null ? "" : text.toLowerCase(Locale.ROOT).replace('ё', 'е');
        return " " + s.replaceAll("[^\\p{L}\\p{N}]+", " ").trim() + " ";
    }

    private static boolean isRegional(int cp) { return cp >= 0x1F1E6 && cp <= 0x1F1FF; }

    private static String emojiCode(String name) {
        int[] cp = name.codePoints().toArray();
        for (int i = 0; i + 1 < cp.length; i++) {
            if (isRegional(cp[i]) && isRegional(cp[i + 1])) {
                return "" + (char) ('A' + cp[i] - 0x1F1E6) + (char) ('A' + cp[i + 1] - 0x1F1E6);
            }
        }
        return null;
    }

    private static String withoutEmojiFlags(String name) {
        StringBuilder out = new StringBuilder();
        int[] cp = name.codePoints().toArray();
        for (int i = 0; i < cp.length; i++) {
            if (i + 1 < cp.length && isRegional(cp[i]) && isRegional(cp[i + 1])) { i++; continue; }
            if (cp[i] == 0xFE0F && out.length() > 0) continue;
            out.appendCodePoint(cp[i]);
        }
        return out.toString().replaceAll("\\s+", " ").trim();
    }

    private static String aliasCode(String name) {
        loadCatalog();
        String norm = normalize(name);
        for (Alias a : aliases) if (norm.contains(" " + a.text + " ")) return a.code;
        return null;
    }

    /** Returns the flag for a profile, or null when the name has neither a flag nor a known country. */
    public static Flag flagFor(String name) {
        if (name == null || name.isEmpty()) return null;
        Optional<Flag> cached = CACHE.get(name);
        if (cached != null) return cached.orElse(null);
        loadCatalog();
        String code = emojiCode(name);
        String display = withoutEmojiFlags(name);
        if (code == null) { code = aliasCode(name); display = name; }
        Flag result = null;
        if (code != null) {
            String country = countryNames.get(code);
            if (display.isEmpty()) display = country != null && !country.isEmpty() ? country : code;
            result = new Flag(code, display.isEmpty() ? name : display, country);
        }
        CACHE.put(name, Optional.ofNullable(result));
        return result;
    }

    /** Text safe to draw in the UI: removes unsupported flag emoji from a profile name. */
    public static String displayName(String name) {
        Flag f = flagFor(name);
        return f == null ? (name == null ? "" : name) : f.displayName;
    }

    /** Loads a bundled flag PNG; returns null if the code is invalid or the asset is missing. */
    public static BufferedImage image(String code) {
        if (code == null) return null;
        String key = code.trim().toLowerCase(Locale.ROOT);
        if (!key.matches("[a-z]{2}")) return null;
        BufferedImage found = IMAGES.get(key);
        if (found != null) return found;
        if (MISSING.contains(key)) return null;
        try {
            Path file = CoreService.resource("flags").resolve(key + ".png");
            BufferedImage img = ImageIO.read(file.toFile());
            if (img != null) { IMAGES.put(key, img); return img; }
        } catch (Throwable ignored) {}
        MISSING.add(key);
        return null;
    }

    public static boolean hasImage(String code) { return image(code) != null; }

    public static float inlineWidth(String code, float maxHeight) {
        BufferedImage img = image(code); if (img == null) return 0f;
        float h = Math.min(maxHeight, img.getHeight());
        return h * img.getWidth() / (float) img.getHeight();
    }

    /** Draws a small rounded inline flag for a name headline; returns the drawn width (0 if missing). */
    public static float drawInline(Graphics2D g, String code, float x, float centerY, float maxHeight) {
        BufferedImage img = image(code); if (img == null) return 0f;
        float h = Math.min(maxHeight, img.getHeight());
        float w = h * img.getWidth() / (float) img.getHeight();
        Graphics2D cg = (Graphics2D) g.create();
        try {
            cg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            cg.setClip(Ui.roundRect(x, centerY - h / 2f, w, h, Math.min(3.5f, h * 0.2f)));
            cg.drawImage(img, Math.round(x), Math.round(centerY - h / 2f), Math.round(w), Math.round(h), null);
        } finally { cg.dispose(); }
        return w;
    }

    /** Draws the 34px location row tile with a country flag. Returns false when there is no image. */
    public static boolean drawTile(Graphics2D g, String code, float x, float y, float size) {
        BufferedImage img = image(code); if (img == null) return false;
        Ui.fillRound(g, x, y, size, size, size * 0.32f, Theme.SURFACE_HIGH);
        Ui.strokeRound(g, x, y, size, size, size * 0.32f, Theme.alpha(Theme.ACCENT, 0.18f), 1f);
        float scale = Math.min((size - 10f) / img.getWidth(), (size - 12f) / img.getHeight());
        float w = img.getWidth() * scale, h = img.getHeight() * scale;
        float ix = x + (size - w) / 2f, iy = y + (size - h) / 2f;
        Graphics2D cg = (Graphics2D) g.create();
        try {
            cg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            cg.setClip(Ui.roundRect(ix, iy, w, h, 3.5f));
            cg.drawImage(img, Math.round(ix), Math.round(iy), Math.round(w), Math.round(h), null);
        } finally { cg.dispose(); }
        return true;
    }
}
