package com.artisha.connect;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.ActionEvent;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.function.BiConsumer;

/** Dark modal dialog for pasting or loading a subscription/config. */
public final class ImportDialog extends JDialog {
    private final JTextArea input = new JTextArea();
    private final JTextField title = new JTextField();

    public ImportDialog(JFrame owner, BiConsumer<String, String> onSubmit) {
        super(owner, "Artisha Connect · Импорт", true);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(660, 560);
        setMinimumSize(new Dimension(560, 480));
        setLocationRelativeTo(owner);
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(Theme.SURFACE);
        root.setBorder(new EmptyBorder(22, 26, 18, 26));

        JPanel header = new JPanel(); header.setOpaque(false); header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
        JLabel titleLabel = new JLabel("Добавить подписку или конфиг");
        titleLabel.setFont(Theme.extrabold(22)); titleLabel.setForeground(Theme.TEXT_PRIMARY); titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        header.add(titleLabel); header.add(Box.createVerticalStrut(7));
        JTextArea hint = new JTextArea("Вставьте ссылку https://, share-ссылку, sing-box / Xray JSON или WireGuard .conf.\nПодписка загружается напрямую с указанного сервера; Artisha Connect её не пересылает.");
        hint.setEditable(false); hint.setOpaque(false); hint.setFont(Theme.regular(11.5f)); hint.setForeground(Theme.TEXT_SECONDARY); hint.setLineWrap(true); hint.setWrapStyleWord(true); hint.setAlignmentX(Component.LEFT_ALIGNMENT); hint.setBorder(null);
        header.add(hint);
        root.add(header, BorderLayout.NORTH);

        JPanel form = new JPanel(new BorderLayout(0, 10)); form.setOpaque(false);
        JPanel inputWrap = new JPanel(new BorderLayout(0, 8)); inputWrap.setOpaque(false);
        JLabel inputLabel = new JLabel("Ссылка или содержимое конфига"); inputLabel.setFont(Theme.semibold(11)); inputLabel.setForeground(Theme.TEXT_TERTIARY);
        input.setFont(Theme.mono(12)); input.setLineWrap(true); input.setWrapStyleWord(false); input.setBackground(Theme.BG_DEEP); input.setForeground(Theme.TEXT_PRIMARY); input.setCaretColor(Theme.ACCENT_SECONDARY);
        input.setBorder(new EmptyBorder(10, 12, 10, 12));
        JScrollPane scroll = new JScrollPane(input); scroll.setBorder(BorderFactory.createLineBorder(Theme.OUTLINE, 1)); scroll.getViewport().setBackground(Theme.BG_DEEP);
        inputWrap.add(inputLabel, BorderLayout.NORTH); inputWrap.add(scroll, BorderLayout.CENTER);
        form.add(inputWrap, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(0, 12)); bottom.setOpaque(false);
        JPanel titleRow = new JPanel(new BorderLayout(10, 0)); titleRow.setOpaque(false);
        JLabel tl = new JLabel("Название (необязательно)"); tl.setFont(Theme.semibold(11)); tl.setForeground(Theme.TEXT_TERTIARY);
        titleRow.add(tl, BorderLayout.WEST);
        title.setFont(Theme.regular(12.5f)); title.setBackground(Theme.BG_DEEP); title.setForeground(Theme.TEXT_PRIMARY); title.setCaretColor(Theme.ACCENT_SECONDARY);
        title.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Theme.OUTLINE, 1), new EmptyBorder(7, 10, 7, 10)));
        titleRow.add(title, BorderLayout.CENTER);
        bottom.add(titleRow, BorderLayout.NORTH);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0)); buttons.setOpaque(false);
        JButton file = button("Из файла…", false, Theme.TEXT_PRIMARY, Theme.SURFACE_ELEVATED);
        JButton cancel = button("Отмена", false, Theme.TEXT_SECONDARY, Theme.SURFACE_ELEVATED);
        JButton add = button("Импортировать", true, Color.WHITE, Theme.ACCENT);
        file.addActionListener(e -> chooseFile());
        cancel.addActionListener(e -> dispose());
        add.addActionListener((ActionEvent e) -> {
            if (input.getText().trim().isEmpty()) { input.requestFocus(); return; }
            String text = input.getText(); String t = title.getText();
            dispose();
            onSubmit.accept(text, t);
        });
        buttons.add(file); buttons.add(Box.createHorizontalStrut(150)); buttons.add(cancel); buttons.add(add);
        bottom.add(buttons, BorderLayout.SOUTH);
        form.add(bottom, BorderLayout.SOUTH);
        root.add(form, BorderLayout.CENTER);
        setContentPane(root);
        getRootPane().setDefaultButton(add);
    }

    private static JButton button(String text, boolean primary, Color fg, Color bg) {
        JButton b = new JButton(text);
        b.setFont(primary ? Theme.bold(12.2f) : Theme.semibold(11.8f));
        b.setForeground(fg); b.setBackground(bg); b.setOpaque(true); b.setFocusPainted(false);
        b.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(primary ? Theme.ACCENT : Theme.OUTLINE, 1), new EmptyBorder(8, 16, 8, 16)));
        b.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        return b;
    }

    private void chooseFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Выберите конфиг или текстовый файл");
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        chooser.setAcceptAllFileFilterUsed(true);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File file = chooser.getSelectedFile();
        try {
            if (file.length() > 5L * 1024L * 1024L) throw new IllegalArgumentException("Файл больше 5 МБ");
            input.setText(Files.readString(file.toPath(), StandardCharsets.UTF_8));
            if (title.getText().trim().isEmpty()) title.setText(file.getName().replaceAll("\\.[^.]+$", ""));
        } catch (Exception e) {
            javax.swing.JOptionPane.showMessageDialog(this, "Не удалось прочитать файл: " + e.getMessage(), "Artisha Connect", javax.swing.JOptionPane.ERROR_MESSAGE);
        }
    }
}
