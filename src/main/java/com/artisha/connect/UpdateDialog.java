package com.artisha.connect;

import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/**
 * Modal OTA dialog opened from the HOME update plaque. It is fully custom-painted with the
 * shared Theme tokens and observes the Updater through its listener, so download progress and
 * the READY / ERROR transitions appear live. All network I/O remains in Updater's worker thread.
 */
final class UpdateDialog extends JDialog {
    private final Panel panel;
    private final Runnable updaterListener;

    UpdateDialog(Window owner, Updater updater, Runnable primaryAction) {
        super(owner, "Обновление Artisha Connect", ModalityType.APPLICATION_MODAL);
        setUndecorated(true);
        boolean transparent = false;
        try { setBackground(new Color(0, 0, 0, 0)); transparent = true; } catch (Exception ignored) {}
        panel = new Panel(updater, primaryAction, this::dispose, transparent);
        setContentPane(panel);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        updaterListener = () -> SwingUtilities.invokeLater(() -> {
            if (!isDisplayable()) return;
            panel.stateChanged();
        });
        updater.addListener(updaterListener);
        addWindowListener(new WindowAdapter() {
            @Override public void windowOpened(WindowEvent e) { panel.requestFocusInWindow(); }
            @Override public void windowClosed(WindowEvent e) { updater.removeListener(updaterListener); }
        });
        pack();
        setLocationRelativeTo(owner);
        setAlwaysOnTop(true);
    }

    /** Custom-painted content, split from JDialog so the headless self-test can render and click it. */
    static final class Panel extends JPanel {
        static final int DESIGN_W = 560;
        static final int PAD = 26;
        static final int MAX_NOTE_LINES = 9;
        static final int NOTES_TOP = 119, NOTE_LINE_H = 18, STATUS_H = 64, BUTTON_H = 42;

        private final Updater updater;
        private final Runnable primaryAction;
        private final Runnable closeAction;
        private final Rectangle primaryBounds = new Rectangle();
        private final Rectangle secondaryBounds = new Rectangle();
        private final Rectangle closeBounds = new Rectangle();
        private Point hover;
        private boolean dragging;
        private int dragStartScreenX, dragStartScreenY, dragWindowX, dragWindowY;

        Panel(Updater updater, Runnable primaryAction, Runnable closeAction, boolean transparent) {
            this.updater = updater;
            this.primaryAction = primaryAction == null ? () -> {} : primaryAction;
            this.closeAction = closeAction == null ? () -> {} : closeAction;
            setOpaque(!transparent);
            if (!transparent) setBackground(Theme.SURFACE);
            setFocusable(true);
            setPreferredSize(new Dimension(DESIGN_W, computePreferredHeight()));
            MouseAdapter mouse = new MouseAdapter() {
                @Override public void mouseMoved(MouseEvent e) {
                    hover = e.getPoint();
                    boolean hand = (primaryEnabled() && primaryBounds.contains(hover))
                            || secondaryBounds.contains(hover) || closeBounds.contains(hover);
                    setCursor(Cursor.getPredefinedCursor(hand ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
                    repaint();
                }
                @Override public void mouseExited(MouseEvent e) {
                    hover = null; setCursor(Cursor.getDefaultCursor()); repaint();
                }
                @Override public void mousePressed(MouseEvent e) {
                    if (e.getButton() != MouseEvent.BUTTON1) return;
                    if (handleClick(e.getX(), e.getY())) return;
                    if (e.getY() < 84) {
                        Window win = SwingUtilities.getWindowAncestor(Panel.this);
                        if (win != null) {
                            dragging = true;
                            dragStartScreenX = e.getXOnScreen(); dragStartScreenY = e.getYOnScreen();
                            dragWindowX = win.getX(); dragWindowY = win.getY();
                        }
                    }
                }
                @Override public void mouseDragged(MouseEvent e) {
                    if (!dragging) return;
                    Window win = SwingUtilities.getWindowAncestor(Panel.this);
                    if (win == null) return;
                    win.setLocation(dragWindowX + e.getXOnScreen() - dragStartScreenX,
                            dragWindowY + e.getYOnScreen() - dragStartScreenY);
                }
                @Override public void mouseReleased(MouseEvent e) { dragging = false; }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
        }

        private Updater.Phase phase() {
            Updater.Phase p = updater == null ? null : updater.phase();
            return p == null ? Updater.Phase.IDLE : p;
        }
        private Updater.Manifest manifest() { return updater == null ? null : updater.manifest(); }
        private boolean primaryEnabled() {
            Updater.Phase p = phase();
            return manifest() != null && (p == Updater.Phase.AVAILABLE || p == Updater.Phase.READY_TO_INSTALL || p == Updater.Phase.ERROR);
        }
        private boolean isOffered() {
            Updater.Phase p = phase();
            return manifest() != null && (p == Updater.Phase.AVAILABLE || p == Updater.Phase.DOWNLOADING
                    || p == Updater.Phase.READY_TO_INSTALL || p == Updater.Phase.ERROR);
        }
        private long totalLong() {
            Updater.Manifest m = manifest();
            long total = updater == null ? 0 : updater.totalBytes();
            if (total <= 0) total = m == null ? 0 : m.sizeBytes;
            return Math.max(1, total);
        }
        private long doneLong() {
            if (phase() == Updater.Phase.READY_TO_INSTALL) return totalLong();
            return Math.max(0, Math.min(updater == null ? 0 : updater.downloadedBytes(), totalLong()));
        }
        private int progressPercent() {
            if (phase() == Updater.Phase.READY_TO_INSTALL) return 100;
            if (phase() != Updater.Phase.DOWNLOADING) return 0;
            return (int) Math.round(100.0 * doneLong() / totalLong());
        }
        private String stateTitle() {
            switch (phase()) {
                case AVAILABLE: return "Доступно обновление";
                case DOWNLOADING: return "Загрузка обновления";
                case READY_TO_INSTALL: return "Обновление готово к установке";
                case ERROR: return "Не удалось скачать обновление";
                default: return "Обновление Artisha Connect";
            }
        }
        private String primaryLabel() {
            return phase() == Updater.Phase.DOWNLOADING ? "Загрузка… " + progressPercent() + "%" : "Скачать и установить";
        }
        private String secondaryLabel() { return phase() == Updater.Phase.DOWNLOADING ? "Скрыть" : "Позже"; }

        private static final class Notes {
            final List<String> lines;
            final boolean truncated;
            Notes(List<String> lines, boolean truncated) { this.lines = lines; this.truncated = truncated; }
        }

        private static Graphics2D scratchGraphics() {
            BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            Ui.antialias(g);
            return g;
        }

        private Notes wrapNotes(Graphics2D g, float maxWidth) {
            Updater.Manifest m = manifest();
            String text = m == null || m.notes == null ? "" : m.notes.trim();
            if (text.isEmpty()) text = "Улучшения и исправления ПК-версии.";
            Font font = Theme.regular(11.1f);
            List<String> lines = new ArrayList<>();
            for (String raw : Ui.wrap(g, text, font, maxWidth)) {
                if (raw.isEmpty()) {
                    if (!lines.isEmpty() && !lines.get(lines.size() - 1).isEmpty()) lines.add("");
                } else lines.add(raw);
            }
            while (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) lines.remove(lines.size() - 1);
            boolean truncated = lines.size() > MAX_NOTE_LINES;
            if (truncated) {
                lines = new ArrayList<>(lines.subList(0, MAX_NOTE_LINES));
                while (lines.size() > 1 && lines.get(lines.size() - 1).isEmpty()) lines.remove(lines.size() - 1);
                int last = lines.size() - 1;
                lines.set(last, Ui.elide(g, lines.get(last) + "…", font, maxWidth));
            }
            return new Notes(lines, truncated);
        }

        private int computePreferredHeight() {
            Graphics2D g = scratchGraphics();
            try {
                int noteLines = wrapNotes(g, DESIGN_W - PAD * 2).lines.size();
                int notesBottom = NOTES_TOP + noteLines * NOTE_LINE_H;
                int statusTop = notesBottom + 12;
                int buttonsTop = statusTop + STATUS_H + 16;
                return buttonsTop + BUTTON_H + 22;
            } finally { g.dispose(); }
        }

        /** Called by the dialog listener on the EDT whenever the updater changes phase or progress. */
        void stateChanged() {
            if (!isOffered()) { closeAction.run(); return; }
            repaint();
        }

        private boolean handleClick(int x, int y) {
            if (closeBounds.contains(x, y)) { closeAction.run(); return true; }
            if (secondaryBounds.contains(x, y)) { closeAction.run(); return true; }
            if (primaryBounds.contains(x, y)) {
                if (primaryEnabled()) { primaryAction.run(); repaint(); }
                return true;
            }
            return false;
        }

        boolean clickForTest(int x, int y) { return handleClick(x, y); }
        boolean primaryEnabledForTest() { return primaryEnabled(); }
        String primaryLabelForTest() { return primaryLabel(); }
        String titleForTest() { return stateTitle(); }
        Rectangle primaryButtonBoundsForTest() { return new Rectangle(primaryBounds); }
        Rectangle secondaryButtonBoundsForTest() { return new Rectangle(secondaryBounds); }
        List<String> notesLinesForTest() {
            Graphics2D g = scratchGraphics();
            try { return new ArrayList<>(wrapNotes(g, DESIGN_W - PAD * 2).lines); } finally { g.dispose(); }
        }
        boolean notesTruncatedForTest() {
            Graphics2D g = scratchGraphics();
            try { return wrapNotes(g, DESIGN_W - PAD * 2).truncated; } finally { g.dispose(); }
        }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            Ui.antialias(g);
            try { paintDialog(g); } finally { g.dispose(); }
        }

        private void paintDialog(Graphics2D g) {
            int w = getWidth(), h = getHeight();
            Ui.fillRound(g, 1, 1, w - 2, h - 2, 24, Theme.SURFACE);
            Ui.strokeRound(g, 1, 1, w - 2, h - 2, 24, Theme.alpha(Theme.ACCENT, 0.34f), 1.1f);
            Updater.Manifest m = manifest();
            Updater.Phase p = phase();
            boolean error = p == Updater.Phase.ERROR, ready = p == Updater.Phase.READY_TO_INSTALL, downloading = p == Updater.Phase.DOWNLOADING;
            Color tone = error ? Theme.DANGER : ready ? Theme.CONNECTED : Theme.ACCENT;
            Color toneText = error ? Theme.DANGER : ready ? Theme.CONNECTED : Theme.ACCENT_SECONDARY;

            int tile = 44, tileX = PAD, tileY = 22;
            Ui.fillRound(g, tileX, tileY, tile, tile, 15, Theme.alpha(tone, 0.16f));
            Ui.icon(g, error ? "warning" : ready ? "shieldCheck" : "download", tileX + 11, tileY + 11, 22, toneText, 1.8f);
            int titleX = PAD + 56;
            int titleMax = w - titleX - PAD - 40;
            Ui.text(g, Ui.elide(g, stateTitle(), Theme.bold(20), titleMax), titleX, 16, Theme.bold(20), Theme.TEXT_PRIMARY);
            String version = m == null || m.versionName == null ? "" : m.versionName;
            String subtitle = "Версия клиента " + version
                    + (m != null && m.sizeBytes > 0 ? " · " + RootView.formatBytes(m.sizeBytes) : "")
                    + " · у вас " + AppInfo.VERSION_NAME + " (код " + AppInfo.VERSION_CODE + ")";
            Ui.text(g, Ui.elide(g, subtitle, Theme.regular(10.2f), w - titleX - PAD - 6), titleX, 48,
                    Theme.regular(10.2f), Theme.TEXT_SECONDARY);

            closeBounds.setBounds(w - PAD - 28, 18, 28, 28);
            boolean closeHover = hover != null && closeBounds.contains(hover);
            if (closeHover) Ui.fillRound(g, closeBounds.x, closeBounds.y, closeBounds.width, closeBounds.height, 10, Theme.alpha(Theme.SURFACE_HIGH, 0.9f));
            Ui.icon(g, "close", closeBounds.x + 7, closeBounds.y + 7, 14, closeHover ? Theme.TEXT_PRIMARY : Theme.TEXT_TERTIARY, 1.8f);

            g.setColor(Theme.OUTLINE_SOFT); g.drawLine(PAD, 84, w - PAD, 84);
            Ui.text(g, "ЧТО НОВОГО В ВЕРСИИ", PAD, 97, Theme.semibold(9.2f), Theme.TEXT_TERTIARY);
            Notes notes = wrapNotes(g, w - PAD * 2);
            Font noteFont = Theme.regular(11.1f);
            int ny = NOTES_TOP;
            for (String line : notes.lines) {
                if (!line.isEmpty()) Ui.text(g, line, PAD, ny, noteFont, Theme.TEXT_SECONDARY);
                ny += NOTE_LINE_H;
            }
            int notesBottom = NOTES_TOP + notes.lines.size() * NOTE_LINE_H;
            int statusX = PAD, statusW = w - PAD * 2, statusY = notesBottom + 12;
            Ui.fillRound(g, statusX, statusY, statusW, STATUS_H, 14, Theme.alpha(Theme.SURFACE_HIGH, 0.55f));
            int innerX = statusX + 14, innerW = statusW - 28;
            int innerRight = innerX + innerW;
            if (downloading || ready) {
                int percent = progressPercent();
                Ui.text(g, downloading ? "Загрузка…" : "Готово", innerX, statusY + 10, Theme.semibold(11.2f), toneText);
                Ui.textRight(g, percent + "%", innerRight, statusY + 8, Theme.bold(12.5f), toneText);
                int barX = innerX, barY = statusY + 31, barW = innerW, barH = 6;
                Ui.fillRound(g, barX, barY, barW, barH, 3, Theme.alpha(Theme.SURFACE_HIGH, 0.95f));
                float frac = ready ? 1f : Math.min(1f, doneLong() / (float) totalLong());
                int fill = Math.round(barW * frac);
                if (fill > 0) {
                    Shape old = g.getClip();
                    g.clip(Ui.roundRect(barX, barY, barW, barH, 3));
                    g.setPaint(new GradientPaint(barX, barY, ready ? Theme.CONNECTED : Theme.ACCENT_SECONDARY,
                            barX + barW, barY, ready ? Theme.CONNECTED : Theme.ACCENT));
                    g.fillRect(barX, barY, Math.max(3, fill), barH);
                    g.setClip(old);
                }
                String detail = ready
                        ? "Файл проверен по SHA-256 · установка запустится после нажатия кнопки ниже"
                        : RootView.formatBytes(doneLong()) + " из " + RootView.formatBytes(totalLong())
                                + " · " + RootView.formatBytes(updater == null ? 0 : updater.downloadSpeed()) + "/с";
                Ui.text(g, Ui.elide(g, detail, Theme.regular(10.0f), innerW), innerX, statusY + 44, Theme.regular(10.0f), Theme.TEXT_SECONDARY);
            } else if (error) {
                Ui.text(g, "Загрузка не завершена", innerX, statusY + 9, Theme.semibold(11.0f), Theme.DANGER);
                String err = updater == null || updater.error() == null || updater.error().trim().isEmpty()
                        ? "Попробуйте ещё раз — загрузка начнётся заново." : updater.error().trim();
                List<String> errLines = Ui.wrap(g, err, Theme.regular(10.2f), innerW);
                for (int i = 0; i < Math.min(2, errLines.size()); i++) {
                    Ui.text(g, Ui.elide(g, errLines.get(i), Theme.regular(10.2f), innerW), innerX, statusY + 27 + i * 16,
                            Theme.regular(10.2f), Theme.TEXT_SECONDARY);
                }
            } else {
                Ui.text(g, "Загрузка начнётся после нажатия", innerX, statusY + 8, Theme.semibold(11.0f), Theme.ACCENT_SECONDARY);
                Ui.text(g, Ui.elide(g, "Установщик будет скачан в фоне и проверен по SHA-256.", Theme.regular(10.2f), innerW),
                        innerX, statusY + 26, Theme.regular(10.2f), Theme.TEXT_SECONDARY);
                Ui.text(g, Ui.elide(g, "После загрузки нажмите кнопку ещё раз, чтобы установить обновление.", Theme.regular(10.2f), innerW),
                        innerX, statusY + 42, Theme.regular(10.2f), Theme.TEXT_SECONDARY);
            }

            int buttonsTop = statusY + STATUS_H + 16;
            int primaryW = 222, secondaryW = 96, secondaryX = PAD + primaryW + 10;
            primaryBounds.setBounds(PAD, buttonsTop, primaryW, BUTTON_H);
            secondaryBounds.setBounds(secondaryX, buttonsTop, secondaryW, BUTTON_H);
            boolean enabled = primaryEnabled();
            boolean primaryHover = enabled && hover != null && primaryBounds.contains(hover);
            Font primaryFont = Theme.semibold(12f);
            if (enabled) {
                Ui.fillRoundGradient(g, PAD, buttonsTop, primaryW, BUTTON_H, 13,
                        primaryHover ? new Color(66, 171, 255) : Theme.ACCENT, Theme.PRIMARY_END);
                Ui.icon(g, "download", PAD + 18, buttonsTop + 13, 16, Color.WHITE, 1.8f);
                Ui.text(g, primaryLabel(), PAD + 43, buttonsTop + 13, primaryFont, Color.WHITE);
            } else {
                Ui.fillRound(g, PAD, buttonsTop, primaryW, BUTTON_H, 13, Theme.alpha(Theme.SURFACE_HIGH, 0.9f));
                Ui.icon(g, "refresh", PAD + 18, buttonsTop + 13, 16, Theme.TEXT_TERTIARY, 1.8f);
                Ui.text(g, primaryLabel(), PAD + 43, buttonsTop + 13, primaryFont, Theme.TEXT_TERTIARY);
            }
            boolean secondaryHover = hover != null && secondaryBounds.contains(hover);
            Ui.fillRound(g, secondaryX, buttonsTop, secondaryW, BUTTON_H, 13,
                    secondaryHover ? Theme.alpha(Theme.SURFACE_HIGH, 0.95f) : Theme.alpha(Theme.SURFACE_HIGH, 0.45f));
            Ui.textCentered(g, secondaryLabel(), secondaryX + secondaryW / 2f, buttonsTop + 13, Theme.semibold(11f),
                    secondaryHover ? Theme.TEXT_PRIMARY : Theme.TEXT_SECONDARY);
        }
    }
}
