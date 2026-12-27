package com.artisha.connect;

import javax.swing.SwingUtilities;
import java.nio.file.Path;
import java.nio.file.Paths;

public final class Main {
    private Main() {}

    public static void main(String[] args) throws Exception {
        if (args != null && args.length > 0) {
            if ("--askpass".equals(args[0])) { Askpass.run(); return; }
            if ("--self-test".equals(args[0])) {
                int code = SelfTest.run();
                System.exit(code);
            }
            if ("--render-screenshots".equals(args[0])) {
                Path dir = args.length > 1 ? Paths.get(args[1]) : Paths.get("build", "screenshots");
                Screenshots.render(dir);
                System.exit(0);
            }
            if ("--version".equals(args[0])) {
                System.out.println("Artisha Connect Desktop " + AppInfo.VERSION_NAME + " (Beta, code " + AppInfo.VERSION_CODE + ") · " + AppInfo.CORE_DISPLAY + " · sing-box 1.14.10");
                return;
            }
            if ("--check-update".equals(args[0])) {
                java.nio.file.Path tmp = java.nio.file.Files.createTempDirectory("artisha-update-check-");
                Store s = new Store(tmp);
                String manifest = System.getProperty("artisha.update.manifest", AppInfo.UPDATE_MANIFEST_URL);
                Updater u = new Updater(s, manifest);
                u.checkNow(false);
                System.out.println("UPDATE_PHASE=" + u.phase());
                System.out.println("CURRENT_VERSION=" + AppInfo.VERSION_NAME + " CURRENT_CODE=" + AppInfo.VERSION_CODE);
                if (u.manifest() != null) System.out.println("LATEST_VERSION=" + u.manifest().versionName + " LATEST_CODE=" + u.manifest().versionCode + " NOTES=" + u.manifest().notes.replace('\n', ' '));
                if (u.error() != null) System.out.println("UPDATE_ERROR=" + u.error());
                System.exit(u.phase() == Updater.Phase.UP_TO_DATE || u.phase() == Updater.Phase.AVAILABLE ? 0 : 1);
                return;
            }
        }
        // A shortcut/second EXE launch asks the already-running window to restore and exits
        // immediately; no second JFrame, tray icon or engine process is created.
        boolean autoStartLaunch = false;
        if (args != null) for (String arg : args) if ("--autostart".equals(arg)) autoStartLaunch = true;
        if (autoStartLaunch) { if (SingleInstance.exists()) return; }
        else if (SingleInstance.notifyExisting()) return;
        // Packaged Windows launcher has requireAdministrator in its manifest. If an internal test or
        // another launcher started this process non-elevated, self-elevate before any UI or Engine is
        // created; the non-elevated process exits so the selected TUN/UDP mode is applied by the
        // elevated instance without an in-app restart dialog.
        if (Platform.isWindows() && !Engine.isElevated() && !WindowsElevation.launcherPath().isEmpty()) {
            if (WindowsElevation.relaunch(args)) return;
        }
        final boolean startHidden = autoStartLaunch;
        SwingUtilities.invokeLater(() -> {
            try {
                DesktopApp.launch(Store.defaultStore(), startHidden);
            } catch (Throwable t) {
                t.printStackTrace();
                javax.swing.JOptionPane.showMessageDialog(null, "Не удалось запустить Artisha Connect: " + t, "Artisha Connect", javax.swing.JOptionPane.ERROR_MESSAGE);
                System.exit(1);
            }
        });
    }
}
