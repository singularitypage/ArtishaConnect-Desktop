package com.artisha.connect;

import java.awt.Color;
import java.awt.Font;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** Artisha Connect visual tokens shared with the Android client, with dark and light palettes. */
public final class Theme {
    private Theme() {}

    // These tokens are mutable on purpose: apply(...) switches the whole custom-painted UI at runtime.
    public static Color BG = new Color(6, 17, 31);
    public static Color BG_DEEP = new Color(4, 12, 23);
    public static Color SIDEBAR = new Color(5, 15, 27);
    public static Color SURFACE = new Color(11, 29, 47);
    public static Color SURFACE_ELEVATED = new Color(13, 35, 55);
    public static Color SURFACE_HIGH = new Color(16, 43, 67);
    public static Color OUTLINE = new Color(27, 58, 83);
    public static Color OUTLINE_SOFT = new Color(20, 48, 69);
    public static Color TEXT_PRIMARY = new Color(232, 244, 255);
    public static Color TEXT_SECONDARY = new Color(154, 182, 204);
    public static Color TEXT_TERTIARY = new Color(111, 140, 164);
    public static Color ACCENT = new Color(45, 155, 255);
    public static Color ACCENT_SECONDARY = new Color(97, 216, 255);
    public static Color ACCENT_SOFT = new Color(17, 54, 82);
    public static Color CONNECTED = new Color(77, 222, 170);
    public static Color WARNING = new Color(255, 181, 77);
    public static Color DANGER = new Color(255, 107, 120);
    public static Color GRID = new Color(24, 64, 94, 70);

    // Extended tokens for the adaptive backdrop, hero and overlays.
    public static Color BACKDROP_TOP = new Color(7, 20, 35);
    public static Color BACKDROP_BOTTOM = new Color(4, 11, 20);
    public static Color GRID_LINE = new Color(24, 64, 94, 34);
    public static Color GLOW_ONE = new Color(28, 156, 242, 44);
    public static Color GLOW_TWO = new Color(99, 216, 255, 24);
    public static Color SIDEBAR_TOP = new Color(7, 20, 35);
    public static Color SIDEBAR_BOTTOM = new Color(3, 10, 19);
    public static Color SNOW = new Color(230, 245, 255);
    public static Color TOAST_BG = new Color(9, 28, 44, 246);
    public static Color CHIP_BG = new Color(9, 27, 43, 235);
    public static Color HERO_TOP = new Color(15, 44, 71);
    public static Color HERO_BOTTOM = new Color(7, 24, 42);
    public static Color HERO_BORDER = new Color(28, 75, 108);
    public static Color HERO_TRACK = new Color(15, 38, 60);
    public static Color HERO_INNER = new Color(7, 23, 38);
    public static Color PRIMARY_END = new Color(58, 137, 255);
    public static Color STATUS_BAR_BG = new Color(8, 25, 42, 248);
    public static Color WINDOW_GLYPH = new Color(184, 210, 232);
    public static Color WINDOW_GLYPH_CLOSE = new Color(216, 229, 241);
    public static Color WINDOW_CLOSE_HOVER = new Color(208, 64, 82);
    public static Color ON_ACCENT = new Color(3, 16, 28);

    private static volatile boolean light = false;
    private static volatile boolean glass = false;

    private static final Map<String, Font> BASE_FONTS = new HashMap<>();
    private static final Map<String, Font> SIZED_FONTS = new HashMap<>();

    /** Switches the active palette. Existing roots call reapplyTheme() after changing settings. */
    public static void apply(String themeMode) {
        glass = false;
        light = "LIGHT".equalsIgnoreCase(themeMode);
        if (light) setDefaultLight(); else setDefaultDark();
    }

    public static boolean isLight() { return light; }
    public static boolean isGlass() { return glass; }

    /**
     * Experimental frosted-glass tint. Called only after a complete base palette has been applied,
     * so every call starts from opaque colours and never compounds alpha values.
     */
    public static void setGlass(boolean enabled) {
        glass = enabled;
        if (!enabled) return;
        // alpha(Color, float) takes a 0..1 fraction, so byte opacities are divided by 255 here.
        BG = alpha(BG, 104 / 255f); BG_DEEP = alpha(BG_DEEP, 126 / 255f);
        BACKDROP_TOP = alpha(BACKDROP_TOP, 96 / 255f); BACKDROP_BOTTOM = alpha(BACKDROP_BOTTOM, 118 / 255f);
        SIDEBAR = alpha(SIDEBAR, 112 / 255f); SIDEBAR_TOP = alpha(SIDEBAR_TOP, 116 / 255f); SIDEBAR_BOTTOM = alpha(SIDEBAR_BOTTOM, 100 / 255f);
        // Frosted cards must visibly let the blurred wallpaper through, while text stays fully opaque.
        SURFACE = alpha(SURFACE, 158 / 255f); SURFACE_ELEVATED = alpha(SURFACE_ELEVATED, 170 / 255f); SURFACE_HIGH = alpha(SURFACE_HIGH, 182 / 255f);
        ACCENT_SOFT = alpha(ACCENT_SOFT, 124 / 255f);
        HERO_TOP = alpha(HERO_TOP, 168 / 255f); HERO_BOTTOM = alpha(HERO_BOTTOM, 150 / 255f);
        HERO_TRACK = alpha(HERO_TRACK, 158 / 255f); HERO_INNER = alpha(HERO_INNER, 138 / 255f);
        TOAST_BG = alpha(TOAST_BG, 224 / 255f); CHIP_BG = alpha(CHIP_BG, 214 / 255f); STATUS_BAR_BG = alpha(STATUS_BAR_BG, 224 / 255f);
    }

    private static void setDefaultDark() {
        // Flat layers: darkest sidebar, lighter content surface, no grid, almost no outlines.
        BG = new Color(11, 29, 47); BG_DEEP = new Color(4, 12, 23);
        SIDEBAR = new Color(5, 15, 27); SURFACE = new Color(17, 40, 61); SURFACE_ELEVATED = new Color(21, 47, 70); SURFACE_HIGH = new Color(27, 57, 83);
        OUTLINE = new Color(32, 64, 91, 90); OUTLINE_SOFT = new Color(78, 116, 146, 26); TEXT_PRIMARY = new Color(240, 247, 255);
        TEXT_SECONDARY = new Color(185, 203, 219); TEXT_TERTIARY = new Color(132, 156, 181); ACCENT = new Color(45, 155, 255);
        ACCENT_SECONDARY = new Color(97, 216, 255); ACCENT_SOFT = new Color(21, 58, 92); CONNECTED = new Color(77, 222, 170);
        WARNING = new Color(255, 181, 77); DANGER = new Color(255, 107, 120); GRID = new Color(24, 64, 94, 0);
        BACKDROP_TOP = BG; BACKDROP_BOTTOM = BG; GRID_LINE = new Color(24, 64, 94, 0); GLOW_ONE = new Color(28, 156, 242, 0); GLOW_TWO = new Color(99, 216, 255, 0);
        SIDEBAR_TOP = new Color(5, 15, 27); SIDEBAR_BOTTOM = new Color(5, 15, 27); SNOW = new Color(230, 245, 255);
        TOAST_BG = new Color(17, 40, 61, 250); CHIP_BG = new Color(22, 49, 73, 248);
        HERO_TOP = new Color(17, 40, 61); HERO_BOTTOM = new Color(17, 40, 61); HERO_BORDER = new Color(17, 40, 61, 0);
        HERO_TRACK = new Color(24, 55, 81); HERO_INNER = new Color(10, 26, 42); PRIMARY_END = new Color(35, 121, 220);
        STATUS_BAR_BG = new Color(16, 39, 60, 250); WINDOW_GLYPH = new Color(190, 212, 231); WINDOW_GLYPH_CLOSE = new Color(225, 235, 245);
        WINDOW_CLOSE_HOVER = new Color(208, 64, 82); ON_ACCENT = new Color(3, 16, 28);
    }

    private static void setDefaultLight() {
        // Light palette: clean white content surface, soft-gray sidebar, faint outlines only.
        BG = new Color(247, 249, 252); BG_DEEP = new Color(236, 241, 247);
        SIDEBAR = new Color(241, 245, 250); SURFACE = new Color(255, 255, 255); SURFACE_ELEVATED = new Color(250, 252, 255); SURFACE_HIGH = new Color(229, 238, 248);
        OUTLINE = new Color(160, 184, 207, 80); OUTLINE_SOFT = new Color(130, 155, 180, 28); TEXT_PRIMARY = new Color(20, 35, 55);
        TEXT_SECONDARY = new Color(78, 98, 120); TEXT_TERTIARY = new Color(115, 134, 155); ACCENT = new Color(31, 127, 224);
        ACCENT_SECONDARY = new Color(13, 135, 196); ACCENT_SOFT = new Color(220, 236, 249); CONNECTED = new Color(20, 151, 119);
        WARNING = new Color(192, 122, 8); DANGER = new Color(213, 73, 90); GRID = new Color(45, 90, 130, 0);
        BACKDROP_TOP = BG; BACKDROP_BOTTOM = BG; GRID_LINE = new Color(55, 100, 140, 0); GLOW_ONE = new Color(45, 155, 255, 0); GLOW_TWO = new Color(97, 216, 255, 0);
        SIDEBAR_TOP = new Color(241, 245, 250); SIDEBAR_BOTTOM = new Color(241, 245, 250); SNOW = new Color(145, 180, 215);
        TOAST_BG = new Color(255, 255, 255, 250); CHIP_BG = new Color(255, 255, 255, 245);
        HERO_TOP = new Color(255, 255, 255); HERO_BOTTOM = new Color(255, 255, 255); HERO_BORDER = new Color(255, 255, 255, 0);
        HERO_TRACK = new Color(225, 236, 247); HERO_INNER = new Color(250, 252, 255); PRIMARY_END = new Color(25, 110, 205);
        STATUS_BAR_BG = new Color(255, 255, 255, 250); WINDOW_GLYPH = new Color(75, 98, 120); WINDOW_GLYPH_CLOSE = new Color(96, 110, 130);
        WINDOW_CLOSE_HOVER = new Color(213, 73, 90); ON_ACCENT = new Color(10, 38, 62);
    }

    public static synchronized Font font(String weight, float size) {
        String effectiveWeight = "manrope_extrabold".equals(weight) ? "manrope_bold" : weight;
        String key = effectiveWeight + "|" + Float.floatToIntBits(size);
        Font sized = SIZED_FONTS.get(key);
        if (sized != null) return sized;
        Font base = BASE_FONTS.get(effectiveWeight);
        if (base == null) {
            String file = effectiveWeight + ".ttf";
            try {
                File f = CoreService.resource("fonts").resolve(file).toFile();
                base = Font.createFont(Font.TRUETYPE_FONT, f);
            } catch (Exception e) {
                base = new Font("Segoe UI", Font.PLAIN, 14);
            }
            BASE_FONTS.put(effectiveWeight, base);
        }
        sized = base.deriveFont(size);
        SIZED_FONTS.put(key, sized);
        return sized;
    }

    public static Font regular(float size) { return font("manrope_regular", size); }
    public static Font medium(float size) { return font("manrope_medium", size); }
    public static Font semibold(float size) { return font("manrope_semibold", size); }
    public static Font bold(float size) { return font("manrope_bold", size); }
    public static Font extrabold(float size) { return font("manrope_extrabold", size); }
    public static synchronized Font mono(float size) {
        String key = "mono|" + Float.floatToIntBits(size);
        Font sized = SIZED_FONTS.get(key);
        if (sized == null) { sized = new Font("Consolas", Font.PLAIN, Math.round(size)); SIZED_FONTS.put(key, sized); }
        return sized;
    }

    public static Color alpha(Color c, float a) { return new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.max(0, Math.min(255, Math.round(a * 255)))); }

    public static void installDarkUiDefaults() {
        javax.swing.UIManager.put("Panel.background", SURFACE);
        javax.swing.UIManager.put("OptionPane.background", SURFACE);
        javax.swing.UIManager.put("OptionPane.messageForeground", TEXT_PRIMARY);
        javax.swing.UIManager.put("Label.foreground", TEXT_PRIMARY);
        javax.swing.UIManager.put("Button.background", ACCENT_SOFT);
        javax.swing.UIManager.put("Button.foreground", TEXT_PRIMARY);
        javax.swing.UIManager.put("TextField.background", BG_DEEP);
        javax.swing.UIManager.put("TextField.foreground", TEXT_PRIMARY);
        javax.swing.UIManager.put("TextField.caretForeground", TEXT_PRIMARY);
        javax.swing.UIManager.put("TextArea.background", BG_DEEP);
        javax.swing.UIManager.put("TextArea.foreground", TEXT_PRIMARY);
        javax.swing.UIManager.put("TextArea.caretForeground", TEXT_PRIMARY);
        javax.swing.UIManager.put("ScrollPane.background", SURFACE);
        javax.swing.UIManager.put("ScrollBar.background", SURFACE);
        javax.swing.UIManager.put("ScrollBar.thumb", OUTLINE);
        javax.swing.UIManager.put("FileChooser.background", SURFACE);
        javax.swing.UIManager.put("FileChooser.list.background", BG_DEEP);
        javax.swing.UIManager.put("ComboBox.background", SURFACE_ELEVATED);
        javax.swing.UIManager.put("ComboBox.foreground", TEXT_PRIMARY);
    }
    private static Color mix(Color a, Color b, float k) {
        k = Math.max(0f, Math.min(1f, k));
        return new Color(Math.round(a.getRed() + (b.getRed() - a.getRed()) * k), Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * k), Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * k));
    }
    private static Color shade(Color c, float k) { return mix(c, Color.BLACK, k); }
    private static Color lighten(Color c, float k) { return mix(c, Color.WHITE, k); }
    public static Color parseHexColor(String s, Color fallback) {
        try { String v = s == null ? "" : s.trim(); if (v.startsWith("#")) v = v.substring(1); if (v.length() != 6) return fallback; return new Color(Integer.parseInt(v, 16)); }
        catch (Exception e) { return fallback; }
    }
    public static String toHex(Color c) { return String.format("#%02X%02X%02X", c.getRed(), c.getGreen(), c.getBlue()); }

    /** Applies a user-chosen accent + background to the whole PC app (all surfaces, borders and text). */
    public static void applyCustomPalette(String accentHex, String backgroundHex) {
        glass = false;
        Color ac = parseHexColor(accentHex, ACCENT);
        Color bg = parseHexColor(backgroundHex, BG);
        float lum = (0.2126f * bg.getRed() + 0.7152f * bg.getGreen() + 0.0722f * bg.getBlue()) / 255f;
        float accentLum = (0.2126f * ac.getRed() + 0.7152f * ac.getGreen() + 0.0722f * ac.getBlue()) / 255f;
        boolean lightBg = lum > 0.56f;
        Color toward = lightBg ? Color.WHITE : Color.BLACK;
        ACCENT = ac;
        ACCENT_SECONDARY = lighten(ac, lightBg ? 0.12f : 0.35f);
        ACCENT_SOFT = mix(bg, ac, lightBg ? 0.20f : 0.28f);
        // Keep Discord geometry while recolouring: flat backdrop and sidebar, no grid/glows,
        // equal top/bottom hero colours, no hero border. Surface layers brighten over a dark
        // background (and dim over a light one) like the default Discord tokens.
        BG = bg; BACKDROP_TOP = bg; BACKDROP_BOTTOM = bg;
        if (lightBg) {
            BG_DEEP = mix(bg, Color.BLACK, 0.055f);
            SIDEBAR = mix(bg, Color.BLACK, 0.028f); SIDEBAR_TOP = SIDEBAR; SIDEBAR_BOTTOM = SIDEBAR;
            SURFACE = mix(bg, Color.WHITE, 0.72f); SURFACE_ELEVATED = mix(bg, Color.WHITE, 0.42f); SURFACE_HIGH = mix(bg, Color.BLACK, 0.085f);
        } else {
            BG_DEEP = mix(bg, Color.BLACK, 0.24f);
            SIDEBAR = mix(bg, Color.BLACK, 0.14f); SIDEBAR_TOP = SIDEBAR; SIDEBAR_BOTTOM = SIDEBAR;
            SURFACE = mix(bg, Color.WHITE, 0.06f); SURFACE_ELEVATED = mix(bg, Color.WHITE, 0.095f); SURFACE_HIGH = mix(bg, Color.WHITE, 0.15f);
        }
        OUTLINE = alpha(mix(SURFACE, ac, 0.18f), lightBg ? 0.32f : 0.35f);
        OUTLINE_SOFT = alpha(mix(SURFACE, ac, 0.12f), 0.12f);
        TEXT_PRIMARY = lightBg ? new Color(16, 37, 59) : new Color(240, 247, 255);
        TEXT_SECONDARY = mix(TEXT_PRIMARY, bg, 0.36f); TEXT_TERTIARY = mix(TEXT_PRIMARY, bg, 0.54f);
        HERO_TOP = SURFACE; HERO_BOTTOM = SURFACE; HERO_BORDER = alpha(ac, 0f);
        HERO_TRACK = mix(SURFACE, ac, 0.10f); HERO_INNER = mix(bg, toward, 0.20f);
        GRID = alpha(ac, 0f); GRID_LINE = alpha(ac, 0f); GLOW_ONE = alpha(ac, 0f); GLOW_TWO = alpha(ac, 0f);
        CHIP_BG = alpha(SURFACE, 0.96f); TOAST_BG = alpha(SURFACE, 0.97f); WINDOW_GLYPH = TEXT_SECONDARY; WINDOW_GLYPH_CLOSE = TEXT_PRIMARY;
        ON_ACCENT = accentLum > 0.55f ? new Color(3, 16, 28) : new Color(240, 248, 255);
        PRIMARY_END = mix(ac, Color.BLACK, 0.14f); STATUS_BAR_BG = alpha(SURFACE, 0.98f);
    }
}
