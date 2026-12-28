package com.artisha.connect;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.border.EmptyBorder;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.util.function.Consumer;

/** Styled background-image picker with preview, file chooser, clipboard paste and drag-and-drop. */
final class BackdropImageDialog extends JDialog {
    private final PreviewPanel preview = new PreviewPanel();
    private final JLabel status = new JLabel(" ");
    private final PillButton apply = new PillButton("Применить", true);
    private BackdropImageSupport.Selection selection;
    private final Consumer<BackdropImageSupport.Selection> onApply;

    BackdropImageDialog(Window owner, BackdropImageSupport.Selection initial, Consumer<BackdropImageSupport.Selection> onApply) {
        super(owner, "Artisha Connect · Изображение для фона", ModalityType.APPLICATION_MODAL);
        this.onApply = onApply;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(780, 640);
        setMinimumSize(new Dimension(660, 580));
        setResizable(false);
        setLocationRelativeTo(owner);

        JPanel root = new JPanel(new BorderLayout(0, 14));
        root.setBackground(solid(Theme.BG_DEEP));
        root.setBorder(new EmptyBorder(24, 26, 20, 26));

        JPanel header = new JPanel();
        header.setOpaque(false);
        header.setLayout(new javax.swing.BoxLayout(header, javax.swing.BoxLayout.Y_AXIS));
        JLabel title = new JLabel("Изображение для фона и стекла");
        title.setFont(Theme.extrabold(22));
        title.setForeground(Theme.TEXT_PRIMARY);
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        JTextArea hint = new JTextArea("Перетащите картинку сюда, вставьте из буфера (Ctrl+V) или выберите файл.\n"
                + "PNG, JPG, GIF, BMP, TIFF. Без картинки стекло показывает рабочий стол.");
        hint.setEditable(false);
        hint.setFocusable(false);
        hint.setOpaque(false);
        hint.setFont(Theme.regular(11.5f));
        hint.setForeground(Theme.TEXT_SECONDARY);
        hint.setLineWrap(true);
        hint.setWrapStyleWord(true);
        hint.setBorder(null);
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        header.add(title);
        header.add(javax.swing.Box.createVerticalStrut(7));
        header.add(hint);
        root.add(header, BorderLayout.NORTH);

        preview.setPreferredSize(new Dimension(720, 300));
        root.add(preview, BorderLayout.CENTER);

        status.setFont(Theme.regular(10.6f));
        status.setForeground(Theme.TEXT_TERTIARY);
        status.setBorder(new EmptyBorder(0, 4, 0, 4));

        PillButton choose = new PillButton("Выбрать файл…", false);
        PillButton paste = new PillButton("Вставить из буфера", false);
        PillButton cancel = new PillButton("Отмена", false);
        choose.addActionListener(e -> chooseFile());
        paste.addActionListener(e -> pasteClipboard());
        cancel.addActionListener(e -> dispose());
        apply.addActionListener(e -> {
            if (selection == null) return;
            BackdropImageSupport.Selection selected = selection;
            dispose();
            onApply.accept(selected);
        });

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        left.setOpaque(false);
        left.add(choose);
        left.add(paste);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);
        right.add(cancel);
        right.add(apply);
        JPanel buttons = new JPanel(new BorderLayout());
        buttons.setOpaque(false);
        buttons.add(left, BorderLayout.WEST);
        buttons.add(right, BorderLayout.EAST);

        JPanel bottom = new JPanel(new BorderLayout(0, 10));
        bottom.setOpaque(false);
        bottom.add(status, BorderLayout.NORTH);
        bottom.add(buttons, BorderLayout.CENTER);
        root.add(bottom, BorderLayout.SOUTH);
        setContentPane(root);
        getRootPane().setDefaultButton(apply);

        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "closePicker");
        getRootPane().getActionMap().put("closePicker", new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { dispose(); }
        });
        int shortcutMask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_V, shortcutMask), "pasteBackdrop");
        getRootPane().getActionMap().put("pasteBackdrop", new javax.swing.AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { pasteClipboard(); }
        });

        BackdropImageSupport.installDropTarget(preview, this::acceptSelection, preview::setDragging);
        BackdropImageSupport.installDropTarget(root, this::acceptSelection);

        if (initial != null) {
            this.selection = initial;
            preview.setImage(initial.image);
            apply.setEnabled(true);
            showStatus("Текущий фон: " + initial.name + " · " + initial.image.getWidth() + "×" + initial.image.getHeight(), false);
        } else {
            apply.setEnabled(false);
            showStatus("Перетащите изображение в окно или вставьте его из буфера обмена.", false);
        }
    }

    private void acceptSelection(BackdropImageSupport.Selection selected) {
        if (selected == null) return;
        selection = selected;
        preview.setImage(selected.image);
        apply.setEnabled(true);
        showStatus("Выбрано: " + selected.name + " · " + selected.image.getWidth() + "×" + selected.image.getHeight() + " — нажмите «Применить»", false);
    }

    private void chooseFile() {
        try {
            BackdropImageSupport.Selection selected = BackdropImageSupport.chooseFile(this);
            if (selected != null) acceptSelection(selected);
        } catch (Exception e) {
            showStatus(e.getMessage() == null ? "Не удалось открыть изображение" : e.getMessage(), true);
        }
    }

    private void pasteClipboard() {
        BackdropImageSupport.Selection selected = BackdropImageSupport.fromClipboard();
        if (selected == null) showStatus("В буфере нет изображения. Скопируйте картинку или файл изображения.", true);
        else acceptSelection(selected);
    }

    private void showStatus(String text, boolean error) {
        status.setForeground(error ? Theme.DANGER : Theme.TEXT_TERTIARY);
        status.setText(text);
        status.setToolTipText(text);
    }

    private static Color solid(Color c) { return new Color(c.getRed(), c.getGreen(), c.getBlue()); }

    /** Preview canvas doubles as a large, self-explanatory drop target. */
    private static final class PreviewPanel extends JPanel {
        private BufferedImage image;
        private boolean dragging;

        PreviewPanel() {
            setBackground(solid(Theme.BG_DEEP));
            setOpaque(true);
            setMinimumSize(new Dimension(420, 220));
        }

        void setImage(BufferedImage image) { this.image = image; repaint(); }
        void setDragging(boolean dragging) { this.dragging = dragging; repaint(); }

        @Override protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            Ui.antialias(g2);
            int w = getWidth(), h = getHeight(), inner = 12;
            Ui.fillRound(g2, 0, 0, w, h, 22, solid(Theme.SURFACE));
            Ui.strokeRound(g2, 0.5f, 0.5f, w - 1, h - 1, 22, dragging ? Theme.ACCENT_SECONDARY : Theme.OUTLINE_SOFT, dragging ? 2f : 1f);
            Shape frame = Ui.roundRect(inner, inner, w - 2.0 * inner, h - 2.0 * inner, 16);
            if (image != null) {
                Ui.fillRound(g2, inner, inner, w - 2.0 * inner, h - 2.0 * inner, 16, solid(Theme.BG_DEEP));
                Shape oldClip = g2.getClip();
                g2.setClip(frame);
                double scale = Math.min((w - 2.0 * inner) / image.getWidth(), (h - 2.0 * inner) / image.getHeight());
                int dw = Math.max(1, (int) Math.round(image.getWidth() * scale));
                int dh = Math.max(1, (int) Math.round(image.getHeight() * scale));
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g2.drawImage(image, (w - dw) / 2, (h - dh) / 2, dw, dh, null);
                if (dragging) { g2.setColor(Theme.alpha(Theme.ACCENT, 0.18f)); g2.fill(frame); }
                g2.setClip(oldClip);
            } else {
                Stroke oldStroke = g2.getStroke();
                g2.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, new float[]{7f, 6f}, 0f));
                g2.setColor(dragging ? Theme.ACCENT_SECONDARY : Theme.alpha(Theme.OUTLINE, 0.86f));
                g2.draw(frame);
                g2.setStroke(oldStroke);
                Ui.icon(g2, "image", w / 2f - 25, h / 2f - 60, 50, dragging ? Theme.ACCENT_SECONDARY : Theme.ACCENT, 1.6f);
                Ui.textCentered(g2, dragging ? "Отпустите картинку" : "Перетащите изображение сюда", w / 2f, h / 2f + 4, Theme.semibold(13.4f), Theme.TEXT_PRIMARY);
                Ui.textCentered(g2, "или вставьте из буфера (Ctrl+V) / выберите файл", w / 2f, h / 2f + 28, Theme.regular(10.6f), Theme.TEXT_SECONDARY);
                Ui.textCentered(g2, "PNG · JPG · GIF · BMP · TIFF", w / 2f, h / 2f + 50, Theme.regular(9.6f), Theme.TEXT_TERTIARY);
            }
            g2.dispose();
        }
    }

    /** Small rounded button replacing the platform default only inside this dialog. */
    private static final class PillButton extends JButton {
        private final boolean primary;

        PillButton(String text, boolean primary) {
            super(text);
            this.primary = primary;
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setFont(primary ? Theme.bold(11.8f) : Theme.semibold(11.4f));
            setBorder(new EmptyBorder(9, 16, 9, 16));
            setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
            setEnabled(true);
        }

        @Override public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            setForeground(enabled ? (primary ? Color.WHITE : Theme.TEXT_PRIMARY) : Theme.TEXT_TERTIARY);
        }

        @Override public Dimension getPreferredSize() {
            Dimension base = super.getPreferredSize();
            return new Dimension(base.width + 8, Math.max(38, base.height + 4));
        }

        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Ui.antialias(g2);
            boolean hover = isEnabled() && getModel().isRollover();
            Color fill;
            if (!isEnabled()) fill = solid(Theme.SURFACE_HIGH);
            else if (primary) fill = hover ? new Color(66, 171, 255) : Theme.ACCENT;
            else fill = hover ? solid(Theme.SURFACE_HIGH) : solid(Theme.SURFACE_ELEVATED);
            Ui.fillRound(g2, 0, 0, getWidth(), getHeight(), 12, fill);
            Color border = !isEnabled() ? Theme.OUTLINE_SOFT : primary ? Theme.ACCENT : hover ? Theme.ACCENT_SECONDARY : Theme.OUTLINE;
            Ui.strokeRound(g2, 0.5f, 0.5f, getWidth() - 1, getHeight() - 1, 12, border, 1f);
            g2.dispose();
            super.paintComponent(g);
        }
    }
}
