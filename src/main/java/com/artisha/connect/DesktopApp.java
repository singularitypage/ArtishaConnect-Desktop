package com.artisha.connect;

import javax.imageio.ImageIO;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import java.awt.AWTException;
import java.awt.Frame;
import java.awt.Image;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Creates the main desktop window, tray integration and import dialog wiring. */
public final class DesktopApp {
    private DesktopApp() {}

    public static void launch(Store store, boolean startHidden) {
        if (AutoStart.isSupported()) {
            boolean actual = AutoStart.isEnabled();
            if (store.data.settings.autoStart != actual) { store.data.settings.autoStart = actual; store.save(); }
        }
        // Native menu/popup chrome should follow the OS theme (Windows/Linux), not Swing's Metal default.
        try { javax.swing.UIManager.setLookAndFeel(javax.swing.UIManager.getSystemLookAndFeelClassName()); } catch (Exception ignored) {}
        Theme.apply(store.data.settings.themeMode);
        if (store.data.settings.paletteEnabled) Theme.applyCustomPalette(store.data.settings.accentColor, store.data.settings.backgroundColor);
        // Migrate installs that enabled glass before it required a custom backdrop.
        if (store.data.settings.experimentalGlass) {
            String bgPath = store.data.settings.backgroundImagePath;
            boolean usable = false;
            if (bgPath != null && !bgPath.isBlank()) {
                try { usable = ImageIO.read(new java.io.File(bgPath)) != null; } catch (Exception ignored) {}
            }
            if (!usable) { store.data.settings.experimentalGlass = false; store.save(); }
        }
        Theme.setGlass(store.data.settings.experimentalGlass);
        Theme.installDarkUiDefaults();
        Engine engine = new Engine(store);
        final JFrame frame = new JFrame("Artisha Connect — " + Platform.name() + " · Beta");
        // The window is fully custom-painted: Artisha's own minimize/maximize/close controls
        // replace the native Windows caption bar.
        frame.setUndecorated(true);
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.setMinimumSize(new java.awt.Dimension(1100, 740));
        frame.setSize(1240, 860);
        frame.setLocationRelativeTo(null);
        BufferedImage icon = null;
        try { icon = ImageIO.read(CoreService.resource("app-icon-512.png").toFile()); frame.setIconImage(icon); } catch (Exception ignored) {}
        RootView root = new RootView(store, engine, true);
        TelemetryService.start(store, engine);
        Updater updater = new Updater(store);
        root.setUpdater(updater);
        frame.setContentPane(root);
        root.applyWindowAppearance();
        final AtomicBoolean exiting = new AtomicBoolean(false);
        final TrayIcon[] trayHolder = new TrayIcon[1];

        Runnable exit = () -> {
            if (!exiting.compareAndSet(false, true)) return;
            try { engine.shutdown(); } catch (Exception ignored) {}
            if (trayHolder[0] != null) { try { SystemTray.getSystemTray().remove(trayHolder[0]); } catch (Exception ignored) {} }
            SingleInstance.close();
            frame.dispose();
            System.exit(0);
        };
        Runnable hideToTray = () -> {
            if (trayHolder[0] != null) frame.setVisible(false);
            else exit.run();
        };
        root.setHost(new RootView.JFrameHost() {
            @Override public void openImport() { showImport(frame, root, store, engine); }
            @Override public void exit() { exit.run(); }
            @Override public void hideToTray() { hideToTray.run(); }
        });
        if (!SingleInstance.becomePrimary(() -> restoreExistingWindow(frame))) {
            try { engine.shutdown(); } catch (Exception ignored) {}
            frame.dispose();
            return;
        }
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { hideToTray.run(); }
        });

        try {
            if (SystemTray.isSupported() && icon != null) {
                Image trayImage = icon.getScaledInstance(32, 32, Image.SCALE_SMOOTH);
                TrayIcon tray = new TrayIcon(trayImage, "Artisha Connect");
                tray.setImageAutoSize(true);
                PopupMenu menu = new PopupMenu();
                MenuItem open = new MenuItem("Открыть Artisha Connect");
                open.addActionListener(e -> SwingUtilities.invokeLater(() -> restoreExistingWindow(frame)));
                MenuItem connect = new MenuItem("Подключиться / отключиться");
                connect.addActionListener(e -> engine.toggleAsync());
                MenuItem quit = new MenuItem("Выход");
                quit.addActionListener(e -> exit.run());
                menu.add(open); menu.add(connect); menu.addSeparator(); menu.add(quit);
                tray.setPopupMenu(menu);
                tray.addActionListener(e -> SwingUtilities.invokeLater(() -> { frame.setVisible(true); frame.setExtendedState(JFrame.NORMAL); frame.toFront(); }));
                SystemTray.getSystemTray().add(tray);
                trayHolder[0] = tray;
            }
        } catch (AWTException | UnsupportedOperationException ignored) {}

        boolean startInTray = startHidden && trayHolder[0] != null;
        if (!startInTray) frame.setVisible(true);
        else store.addLog(1, "Автозапуск: Artisha Connect запущен в трее");
        updater.checkAsync(false);
        if (store.data.settings.autoConnect && store.data.selectedProfile() != null) engine.connectAsync();
    }

    private static void restoreExistingWindow(JFrame frame) {
        if (!frame.isVisible()) frame.setVisible(true);
        int state = frame.getExtendedState();
        frame.setExtendedState(state & ~Frame.ICONIFIED);
        frame.toFront();
        frame.requestFocus();
    }

    private static void showImport(JFrame frame, RootView root, Store store, Engine engine) {
        ImportDialog dialog = new ImportDialog(frame, (text, title) -> {
            root.toast("Импортирую подписку или конфиг…", false);
            new Thread(() -> {
                try {
                    Models.Subscription sub = ImportService.importInput(text, title);
                    SwingUtilities.invokeLater(() -> {
                        boolean active = engine.isActive();
                        store.addOrReplaceSubscription(sub, null);
                        root.pruneLatencyToCurrentProfiles();
                        store.addLog(1, "Импортировано: " + sub.title + " · профилей " + sub.profiles.size() + (sub.local ? " · локально" : " · " + maskedHost(sub.url)));
                        String pickedName = store.data.selectedProfile() == null ? "" : " · выбран: " + store.data.selectedProfile().name;
                        root.toast("Добавлено: " + sub.title + " · профилей " + sub.profiles.size() + pickedName, false);
                        if (active) engine.reconnectAsync();
                        root.repaint();
                    });
                } catch (Exception e) {
                    SwingUtilities.invokeLater(() -> { root.toast((e.getMessage() == null ? e.toString() : e.getMessage()), true); root.repaint(); });
                }
            }, "artisha-import").start();
        });
        dialog.setVisible(true);
    }

    private static String maskedHost(String url) {
        try { return java.net.URI.create(url).getHost(); } catch (Exception e) { return "источник"; }
    }
}
