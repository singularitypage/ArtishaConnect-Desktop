package com.artisha.connect;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.Arrays;

/** Password dialog used by sudo -A when a desktop has no pkexec/polkit agent. */
public final class Askpass {
    private Askpass() {}

    public static void run() {
        try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); } catch (Exception ignored) {}
        JPasswordField field = new JPasswordField(24);
        field.setPreferredSize(new Dimension(280, 32));
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(8, 4, 2, 4));
        panel.add(new JLabel("Для TUN-режима Artisha Connect нужны права root."), BorderLayout.NORTH);
        panel.add(new JLabel("Введите пароль пользователя (sudo):"), BorderLayout.CENTER);
        panel.add(field, BorderLayout.SOUTH);
        int answer = JOptionPane.showConfirmDialog(null, panel, "Artisha Connect · sudo", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) System.exit(1);
        char[] password = field.getPassword();
        if (password.length == 0) { Arrays.fill(password, '\0'); System.exit(1); }
        System.out.println(new String(password));
        System.out.flush();
        Arrays.fill(password, '\0');
        System.exit(0);
    }
}