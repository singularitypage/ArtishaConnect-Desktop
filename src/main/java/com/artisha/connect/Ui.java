package com.artisha.connect;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.GeneralPath;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;

/** Graphics2D drawing primitives; all desktop screens are painted with these helpers. */
public final class Ui {
    private Ui() {}

    public static void antialias(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
    }

    public static Shape roundRect(double x, double y, double w, double h, double radius) {
        if (radius >= 16) radius *= 0.62;
        return new RoundRectangle2D.Double(x, y, w, h, radius * 2, radius * 2);
    }

    public static void fillRound(Graphics2D g, double x, double y, double w, double h, double r, Color fill) {
        g.setColor(fill);
        g.fill(roundRect(x, y, w, h, r));
    }

    public static void fillRoundGradient(Graphics2D g, double x, double y, double w, double h, double r, Color a, Color b) {
        Shape old = g.getClip();
        g.clip(roundRect(x, y, w, h, r));
        g.setPaint(new GradientPaint((float) x, (float) y, a, (float) (x + w), (float) (y + h), b));
        g.fillRect((int) Math.floor(x), (int) Math.floor(y), (int) Math.ceil(w), (int) Math.ceil(h));
        g.setClip(old);
    }

    public static void strokeRound(Graphics2D g, double x, double y, double w, double h, double r, Color color, float width) {
        if (Theme.OUTLINE_SOFT.equals(color) || Theme.OUTLINE.equals(color)) return;
        g.setColor(color); g.setStroke(new BasicStroke(width));
        g.draw(roundRect(x + width / 2, y + width / 2, w - width, h - width, Math.max(0, r - width / 2)));
    }

    public static void line(Graphics2D g, double x1, double y1, double x2, double y2, Color c, float w) {
        g.setColor(c); g.setStroke(new BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Line2D.Double(x1, y1, x2, y2));
    }

    public static void text(Graphics2D g, String s, float x, float top, Font font, Color color) {
        g.setFont(font); g.setColor(color);
        FontMetrics fm = g.getFontMetrics();
        g.drawString(s == null ? "" : s, x, top + fm.getAscent());
    }

    public static void textCentered(Graphics2D g, String s, float cx, float top, Font font, Color color) {
        g.setFont(font); g.setColor(color);
        FontMetrics fm = g.getFontMetrics();
        g.drawString(s == null ? "" : s, cx - fm.stringWidth(s == null ? "" : s) / 2f, top + fm.getAscent());
    }

    public static void textRight(Graphics2D g, String s, float right, float top, Font font, Color color) {
        g.setFont(font); g.setColor(color);
        FontMetrics fm = g.getFontMetrics();
        g.drawString(s == null ? "" : s, right - fm.stringWidth(s == null ? "" : s), top + fm.getAscent());
    }

    public static int width(Graphics2D g, String s, Font font) {
        return g.getFontMetrics(font).stringWidth(s == null ? "" : s);
    }

    public static String elide(Graphics2D g, String s, Font font, float maxWidth) {
        s = s == null ? "" : s;
        if (g.getFontMetrics(font).stringWidth(s) <= maxWidth) return s;
        String ell = "…";
        int end = s.length();
        while (end > 1 && g.getFontMetrics(font).stringWidth(s.substring(0, end) + ell) > maxWidth) end--;
        return s.substring(0, end).trim() + ell;
    }

    /** Greedy word-wrap returning lines; splits overlong tokens as a last resort. */
    public static List<String> wrap(Graphics2D g, String text, Font font, float maxWidth) {
        List<String> lines = new ArrayList<>();
        if (text == null) return lines;
        FontMetrics fm = g.getFontMetrics(font);
        for (String paragraph : text.replace("\r\n", "\n").split("\n", -1)) {
            if (paragraph.trim().isEmpty()) { lines.add(""); continue; }
            String[] words = paragraph.trim().split("\\s+");
            StringBuilder line = new StringBuilder();
            for (String word : words) {
                String candidate = line.length() == 0 ? word : line + " " + word;
                if (fm.stringWidth(candidate) <= maxWidth) { line.setLength(0); line.append(candidate); continue; }
                if (line.length() > 0) { lines.add(line.toString()); line.setLength(0); }
                while (fm.stringWidth(word) > maxWidth && word.length() > 1) {
                    int cut = word.length() - 1;
                    while (cut > 1 && fm.stringWidth(word.substring(0, cut)) > maxWidth) cut--;
                    lines.add(word.substring(0, cut));
                    word = word.substring(cut);
                }
                line.append(word);
            }
            if (line.length() > 0) lines.add(line.toString());
        }
        return lines;
    }

    public static int pill(Graphics2D g, String label, float x, float centerY, Font font, Color fg, Color bg) {
        int tw = width(g, label, font);
        FontMetrics fm = g.getFontMetrics(font);
        float h = Math.max(22, fm.getAscent() + fm.getDescent() + 8);
        float w = tw + 22;
        float top = centerY - h / 2;
        fillRound(g, x, top, w, h, h / 2, bg);
        // Draw by baseline using actual cap metrics instead of FontMetrics.getHeight(), which
        // includes leading and shifted the label slightly downward inside the pill.
        g.setFont(font); g.setColor(fg);
        g.drawString(label, x + (w - tw) / 2f, centerY + (fm.getAscent() - fm.getDescent()) / 2f);
        return (int) Math.ceil(w);
    }

    public static void checkbox(Graphics2D g, float cx, float cy, boolean checked, Color accent, Color idle) {
        float r = 11f;
        if (checked) {
            g.setColor(accent); g.fill(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
            g.setColor(Theme.ON_ACCENT);
            g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Path2D p = new Path2D.Float(); p.moveTo(cx - 5, cy + 0.3); p.lineTo(cx - 1.2, cy + 4); p.lineTo(cx + 5.2, cy - 4.2); g.draw(p);
        } else {
            g.setColor(idle); g.setStroke(new BasicStroke(1.8f)); g.draw(new Ellipse2D.Double(cx - r + 1, cy - r + 1, r * 2 - 2, r * 2 - 2));
        }
    }

    public static void toggle(Graphics2D g, float x, float cy, boolean on, Color trackOn, Color trackOff, Color knob) {
        float w = 42f, h = 24f; float top = cy - h / 2;
        fillRound(g, x, top, w, h, h / 2, on ? trackOn : trackOff);
        float cx = on ? x + w - 12 : x + 12;
        g.setColor(knob); g.fill(new Ellipse2D.Double(cx - 9, cy - 9, 18, 18));
    }

    public static void drawImage(Graphics2D g, java.awt.image.BufferedImage img, int x, int y, int w, int h) {
        g.drawImage(img, x, y, w, h, null);
    }

    // Power glyph geometry (24x24 design grid). The open top gap spans 45°..135° around
    // 12 o'clock and is symmetric about the vertical stick at x = 12.
    static final double POWER_ARC_X = 4.2, POWER_ARC_Y = 4.6, POWER_ARC_SIZE = 15.6;
    static final double POWER_ARC_START_DEG = 45.0, POWER_ARC_SWEEP_DEG = -270.0;
    static final double POWER_STICK_X = 12.0, POWER_STICK_TOP = 2.6, POWER_STICK_BOTTOM = 11.4;

    /** Small line-icon set drawn at a 24x24 design grid. */
    public static void icon(Graphics2D g, String name, float x, float y, float size, Color color, float strokeWidth) {
        Graphics2D c = (Graphics2D) g.create();
        c.translate(x, y); c.scale(size / 24f, size / 24f);
        c.setColor(color);
        c.setStroke(new BasicStroke(strokeWidth * 24f / size, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        Path2D p = new Path2D.Float();
        switch (name) {
            case "home":
                p.moveTo(3, 11); p.lineTo(12, 3.5); p.lineTo(21, 11); p.moveTo(5.3, 9.8); p.lineTo(5.3, 20); p.lineTo(18.7, 20); p.lineTo(18.7, 9.8); p.moveTo(9.6, 20); p.lineTo(9.6, 13.6); p.lineTo(14.4, 13.6); p.lineTo(14.4, 20); c.draw(p); break;
            case "globe":
                c.draw(new Ellipse2D.Double(3, 3, 18, 18)); c.draw(new Ellipse2D.Double(7, 3, 10, 18)); c.draw(new Line2D.Double(3, 12, 21, 12)); c.draw(new Arc2D.Double(3, 1, 18, 10, 20, 140, Arc2D.OPEN)); c.draw(new Arc2D.Double(3, 13, 18, 10, 200, 140, Arc2D.OPEN)); break;
            case "shield":
                p.moveTo(12, 2.8); p.lineTo(20, 6); p.lineTo(20, 11.6); p.curveTo(20, 16, 16.8, 19.3, 12, 21.2); p.curveTo(7.2, 19.3, 4, 16, 4, 11.6); p.lineTo(4, 6); p.closePath(); c.draw(p); break;
            case "shieldCheck":
                p.moveTo(12, 2.8); p.lineTo(20, 6); p.lineTo(20, 11.6); p.curveTo(20, 16, 16.8, 19.3, 12, 21.2); p.curveTo(7.2, 19.3, 4, 16, 4, 11.6); p.lineTo(4, 6); p.closePath(); c.draw(p);
                p = new Path2D.Float(); p.moveTo(8.2, 12.1); p.lineTo(11, 15); p.lineTo(16.2, 9.4); c.draw(p); break;
            case "more":
                c.fill(new Ellipse2D.Double(4.5, 10.4, 3.2, 3.2)); c.fill(new Ellipse2D.Double(10.4, 10.4, 3.2, 3.2)); c.fill(new Ellipse2D.Double(16.3, 10.4, 3.2, 3.2)); break;
            case "power":
                c.draw(new Arc2D.Double(POWER_ARC_X, POWER_ARC_Y, POWER_ARC_SIZE, POWER_ARC_SIZE, POWER_ARC_START_DEG, POWER_ARC_SWEEP_DEG, Arc2D.OPEN));
                c.draw(new Line2D.Double(POWER_STICK_X, POWER_STICK_TOP, POWER_STICK_X, POWER_STICK_BOTTOM));
                break;
            case "timer":
                c.draw(new Ellipse2D.Double(4, 5, 16, 16)); p.moveTo(12, 8.8); p.lineTo(12, 13.2); p.lineTo(15.2, 15.2); c.draw(p); p = new Path2D.Float(); p.moveTo(9.5, 2.5); p.lineTo(14.5, 2.5); c.draw(p); break;
            case "up":
                p.moveTo(12, 20); p.lineTo(12, 4.5); p.moveTo(5.5, 11); p.lineTo(12, 4.5); p.lineTo(18.5, 11); c.draw(p); break;
            case "down":
                p.moveTo(12, 4); p.lineTo(12, 19.5); p.moveTo(5.5, 13); p.lineTo(12, 19.5); p.lineTo(18.5, 13); c.draw(p); break;
            case "plus":
                c.draw(new Line2D.Double(12, 4.5, 12, 19.5)); c.draw(new Line2D.Double(4.5, 12, 19.5, 12)); break;
            case "refresh":
                c.draw(new Arc2D.Double(4, 4, 16, 16, 40, 280, Arc2D.OPEN)); p.moveTo(17, 3); p.lineTo(20.5, 8); p.lineTo(15.2, 9.2); c.draw(p); break;
            case "check":
                p.moveTo(4.5, 12.5); p.lineTo(9.6, 17.4); p.lineTo(19.6, 6.8); c.draw(p); break;
            case "chevron":
                p.moveTo(9, 4.5); p.lineTo(16.5, 12); p.lineTo(9, 19.5); c.draw(p); break;
            case "back":
                p.moveTo(19.5, 12); p.lineTo(4.5, 12); p.moveTo(11, 5.5); p.lineTo(4.5, 12); p.lineTo(11, 18.5); c.draw(p); break;
            case "close":
                c.draw(new Line2D.Double(5.5, 5.5, 18.5, 18.5)); c.draw(new Line2D.Double(18.5, 5.5, 5.5, 18.5)); break;
            case "memory":
                c.draw(roundRect(4.2, 4.2, 15.6, 15.6, 2.5)); c.draw(roundRect(8.2, 8.2, 7.6, 7.6, 1.2));
                for (float v : new float[]{8f, 12f, 16f}) { c.draw(new Line2D.Double(v, 1.6f, v, 4.2f)); c.draw(new Line2D.Double(v, 19.8f, v, 22.4f)); c.draw(new Line2D.Double(1.6f, v, 4.2f, v)); c.draw(new Line2D.Double(19.8f, v, 22.4f, v)); } break;
            case "history":
                c.draw(new Ellipse2D.Double(4, 4.5, 16, 16)); p.moveTo(12, 8); p.lineTo(12, 12.6); p.lineTo(15.5, 14.6); c.draw(p); break;
            case "doc":
                p.moveTo(6, 2.8); p.lineTo(14, 2.8); p.lineTo(19, 7.8); p.lineTo(19, 21.2); p.lineTo(6, 21.2); p.closePath(); p.moveTo(14, 2.8); p.lineTo(14, 7.8); p.lineTo(19, 7.8); c.draw(p);
                c.draw(new Line2D.Double(9, 12.3, 16, 12.3)); c.draw(new Line2D.Double(9, 16.2, 15, 16.2)); break;
            case "info":
                c.draw(new Ellipse2D.Double(3.5, 3.5, 17, 17)); c.draw(new Line2D.Double(12, 11, 12, 17)); c.fill(new Ellipse2D.Double(11, 6.8, 2, 2)); break;
            case "download":
                p.moveTo(12, 3.2); p.lineTo(12, 15.2); p.moveTo(6.5, 10); p.lineTo(12, 15.5); p.lineTo(17.5, 10); p.moveTo(4.5, 20); p.lineTo(19.5, 20); c.draw(p); break;
            case "warning":
                p.moveTo(12, 3); p.lineTo(22, 20.2); p.lineTo(2, 20.2); p.closePath(); c.draw(p); c.draw(new Line2D.Double(12, 9, 12, 14)); c.fill(new Ellipse2D.Double(11, 16.4, 2, 2)); break;
            case "trash":
                p.moveTo(4, 6.5); p.lineTo(20, 6.5); p.moveTo(9.2, 6.5); p.lineTo(9.2, 3.8); p.lineTo(14.8, 3.8); p.lineTo(14.8, 6.5); p.moveTo(6.8, 6.5); p.lineTo(7.8, 21); p.lineTo(16.2, 21); p.lineTo(17.2, 6.5); c.draw(p); c.draw(new Line2D.Double(10.2, 10, 10.5, 17.5)); c.draw(new Line2D.Double(13.8, 10, 13.5, 17.5)); break;
            case "lock":
                c.draw(roundRect(5, 10.5, 14, 10.5, 2.2)); p.moveTo(8, 10.5); p.lineTo(8, 7.5); p.curveTo(8, 2.8, 16, 2.8, 16, 7.5); p.lineTo(16, 10.5); c.draw(p); c.fill(new Ellipse2D.Double(11, 14.4, 2, 2)); break;
            case "bolt":
                p.moveTo(13.5, 2.2); p.lineTo(4.2, 13.4); p.lineTo(10.9, 13.4); p.lineTo(9.9, 21.8); p.lineTo(19.8, 10); p.lineTo(13.1, 10); p.closePath(); c.fill(p); break;
            case "folder":
                p.moveTo(3, 6.5); p.lineTo(9.5, 6.5); p.lineTo(11.5, 9); p.lineTo(21, 9); p.lineTo(21, 19); p.lineTo(3, 19); p.closePath(); c.draw(p); break;
            case "image":
                c.draw(roundRect(3.5, 4.5, 17, 15, 3)); p.moveTo(5, 17); p.lineTo(10, 12); p.lineTo(13, 15); p.lineTo(15.5, 12.5); p.lineTo(19.5, 16.5); c.draw(p); c.fill(new Ellipse2D.Double(14.6, 7, 2.2, 2.2)); break;
            case "snow":
                c.draw(new Line2D.Double(12, 3, 12, 21)); c.draw(new Line2D.Double(4.2, 7.5, 19.8, 16.5)); c.draw(new Line2D.Double(19.8, 7.5, 4.2, 16.5)); break;
            case "apps":
                c.draw(roundRect(3.5, 3.5, 7, 7, 1.8)); c.draw(roundRect(13.5, 3.5, 7, 7, 1.8));
                c.draw(roundRect(3.5, 13.5, 7, 7, 1.8)); c.draw(roundRect(13.5, 13.5, 7, 7, 1.8)); break;
            default:
                c.draw(new Ellipse2D.Double(4, 4, 16, 16)); break;
        }
        c.dispose();
    }
}
