package com.artisha.connect;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;

/**
 * The festive garland drawn in the quiet strip between the header copy and the HOME cards.
 * It is deliberately paint-only: no hotspots, no allocations of background images and no
 * extra animation timer. RootView already schedules frames while the New Year theme is on.
 */
final class Garland {
    private Garland() {}

    private static final Color[] COLORS = {
            new Color(0xFFFF5E7D), new Color(0xFFFFD166), new Color(0xFF67F0B2), new Color(0xFF4ED7FF),
            new Color(0xFFB999FF), new Color(0xFFFF8AD8), new Color(0xFFFFA94D), new Color(0xFFC8F56B),
    };

    /** Paints the garland and returns the number of bulbs (0 when the window is too narrow). */
    static int paint(Graphics2D g, int width, float seconds) {
        int x0 = 264 + 14;
        int x1 = width - 28 - 14;
        if (x1 - x0 < 280) return 0;
        int count = Math.max(8, Math.min(26, Math.round((x1 - x0) / 42f) + 1));
        float top = 88f;
        float sag = 5f;
        float mid = (x0 + x1) / 2f;
        Path2D.Float wire = new Path2D.Float();
        wire.moveTo(x0, top);
        wire.quadTo(mid, top + sag * 2f, x1, top);
        Paint oldPaint = g.getPaint();
        java.awt.Stroke oldStroke = g.getStroke();
        try {
            g.setStroke(new BasicStroke(1.15f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(Theme.alpha(Theme.TEXT_TERTIARY, 0.62f));
            g.draw(wire);
            for (int i = 0; i < count; i++) {
                float t = i / (float) (count - 1);
                float x = x0 + (x1 - x0) * t;
                float wireY = top + 4f * sag * t * (1f - t);
                Color c = COLORS[i % COLORS.length];
                float shimmer = 0.5f + 0.5f * (float) Math.sin(seconds * 2.05f - i * 0.67f);
                float strength = 0.68f + 0.32f * shimmer;
                float glowY = wireY + 8f;
                // Three translucent halos: soft like the site garland, without costly large gradients.
                drawGlow(g, c, x, glowY, 16.5f, 0.052f * strength);
                drawGlow(g, c, x, glowY, 10.5f, 0.10f * strength);
                drawGlow(g, c, x, glowY, 6.0f, 0.16f * strength);
                // Brass cap and a tiny highlight give the bulbs their glass-lamp silhouette.
                g.setColor(new Color(123, 105, 72));
                g.fillRoundRect(Math.round(x - 2.5f), Math.round(wireY - 0.4f), 5, 4, 2, 2);
                g.setColor(new Color(222, 200, 148, Math.round(185 * strength)));
                g.fillRoundRect(Math.round(x - 1.7f), Math.round(wireY - 0.2f), 2, 3, 1, 1);
                Ellipse2D.Float glass = new Ellipse2D.Float(x - 4.25f, wireY + 1.55f, 8.5f, 11.5f);
                g.setPaint(new GradientPaint(x - 3.4f, wireY + 2.1f, brighten(c, 0.46f, strength),
                        x + 3.4f, wireY + 12.4f, darken(c, 0.28f, strength)));
                g.fill(glass);
                g.setColor(withAlpha(c, Math.round(140 * strength)));
                g.setStroke(new BasicStroke(0.7f));
                g.draw(glass);
                g.setColor(new Color(255, 255, 255, Math.round(156 * strength)));
                g.fill(new Ellipse2D.Float(x - 2.05f, wireY + 3.05f, 1.55f, 2.75f));
            }
        } finally {
            g.setPaint(oldPaint);
            g.setStroke(oldStroke);
        }
        return count;
    }

    private static void drawGlow(Graphics2D g, Color c, float x, float y, float radius, float alpha) {
        g.setColor(withAlpha(c, Math.max(0, Math.min(255, Math.round(alpha * 255f)))));
        g.fill(new Ellipse2D.Float(x - radius, y - radius, radius * 2f, radius * 2f));
    }

    private static Color brighten(Color c, float amount, float strength) {
        int r = Math.round(c.getRed() + (255 - c.getRed()) * amount);
        int gr = Math.round(c.getGreen() + (255 - c.getGreen()) * amount);
        int b = Math.round(c.getBlue() + (255 - c.getBlue()) * amount);
        return new Color(clamp(r), clamp(gr), clamp(b), Math.round(238 * strength));
    }

    private static Color darken(Color c, float amount, float strength) {
        int r = Math.round(c.getRed() * (1f - amount));
        int gr = Math.round(c.getGreen() * (1f - amount));
        int b = Math.round(c.getBlue() * (1f - amount));
        return new Color(clamp(r), clamp(gr), clamp(b), Math.round(185 * strength));
    }

    private static Color withAlpha(Color c, int alpha) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), clamp(alpha));
    }

    private static int clamp(int v) { return Math.max(0, Math.min(255, v)); }
}
