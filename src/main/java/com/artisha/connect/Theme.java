package com.artisha.connect;

import java.awt.Color;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** Artisha Connect visual tokens shared with the Android client. */
public final class Theme {
    private Theme() {}

    public static final Color BG = new Color(6, 17, 31);
    public static final Color BG_DEEP = new Color(4, 12, 23);
    public static final Color SIDEBAR = new Color(5, 15, 27);
    public static final Color SURFACE = new Color(11, 29, 47);
    public static final Color SURFACE_ELEVATED = new Color(13, 35, 55);
    public static final Color SURFACE_HIGH = new Color(16, 43, 67);
    public static final Color OUTLINE = new Color(27, 58, 83);
    public static final Color OUTLINE_SOFT = new Color(20, 48, 69);
    public static final Color TEXT_PRIMARY = new Color(232, 244, 255);
    public static final Color TEXT_SECONDARY = new Color(154, 182, 204);
    public static final Color TEXT_TERTIARY = new Color(111, 140, 164);
    public static final Color ACCENT = new Color(45, 155, 255);
    public static final Color ACCENT_SECONDARY = new Color(97, 216, 255);
    public static final Color ACCENT_SOFT = new Color(17, 54, 82);
    public static final Color CONNECTED = new Color(77, 222, 170);
    public static final Color WARNING = new Color(255, 181, 77);
    public static final Color DANGER = new Color(255, 107, 120);
    public static final Color GRID = new Color(24, 64, 94, 70);

    private static final Map<String, Font> BASE_FONTS = new HashMap<>();
    private static final Map<String, Font> SIZED_FONTS = new HashMap<>();

    public static synchronized Font font(String weight, float size) {
        String key = weight + "|" + Float.floatToIntBits(size);
        Font sized = SIZED_FONTS.get(key);
        if (sized != null) return sized;
        Font base = BASE_FONTS.get(weight);
        if (base == null) {
            String file = weight + ".ttf";
            try {
                File f = CoreService.resource("fonts").resolve(file).toFile();
                base = Font.createFont(Font.TRUETYPE_FONT, f);
            } catch (Exception e) {
                base = new Font("Segoe UI", Font.PLAIN, 14);
            }
            BASE_FONTS.put(weight, base);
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
}
