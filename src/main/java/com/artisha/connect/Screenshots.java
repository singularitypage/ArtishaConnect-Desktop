package com.artisha.connect;

import javax.imageio.ImageIO;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Offscreen renderer that produces deterministic screenshots of every desktop page. */
public final class Screenshots {
    private Screenshots() {}

    public static void render(Path outDir) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Theme.apply("DARK");
        Files.createDirectories(outDir);
        Path temp;
        try { temp = Files.createTempDirectory(outDir.toAbsolutePath().getParent(), "artisha-desktop-shots-"); }
        catch (Exception denied) { temp = outDir.resolve("_demo-data").toAbsolutePath(); Files.createDirectories(temp); }
        Store store = new Store(temp);
        store.data = demoData();
        Engine engine = new Engine(store);
        long now = System.currentTimeMillis();
        String selectedId = store.data.settings.selectedProfileId;
        engine.setDemoState(Engine.Phase.CONNECTED, selectedId, now - 22_998_000L, 5_100_000L, 1_013_000L, 6_849_000_000L, 1_024_000_000L);
        RootView view = new RootView(store, engine, false);
        view.setSize(1240, 860);
        view.setMemorySnapshot(new MemoryMonitor.Snapshot(184L * 1024 * 1024, 16L * 1024 * 1024 * 1024, 9_800L * 1024 * 1024, 6_200L * 1024 * 1024));
        String[] ids = {"demo-vless", "demo-hy2", "demo-tuic", "demo-vmess", "demo-trojan"};
        int[] lat = {46, 52, 64, 58, 46};
        for (int i = 0; i < ids.length; i++) view.setLatencyForDemo(ids[i], lat[i]);
        render(view, outDir.resolve("01-home-connected.png"));
        store.data.settings.showMemoryUsage = true;
        render(view, outDir.resolve("02-home-memory.png"));
        store.data.settings.showMemoryUsage = false;
        view.setPage(RootView.Page.LOCATIONS); render(view, outDir.resolve("03-locations.png"));
        view.setPage(RootView.Page.PROTECTION); render(view, outDir.resolve("04-protection.png"));
        view.setPage(RootView.Page.MORE); render(view, outDir.resolve("05-more.png"));
        view.setPage(RootView.Page.EXPERIMENTS); render(view, outDir.resolve("28-experiments-dark.png"));
        view.setPage(RootView.Page.MORE);
        store.data.settings.processRules.put("roblox.exe", "direct");
        store.data.settings.processRules.put("chrome.exe", "proxy");
        store.data.settings.siteRules.put("example.com", "direct");
        store.data.settings.siteRules.put("chatgpt.com", "proxy");
        view.setProcessesForDemo(java.util.Arrays.asList("chrome.exe", "discord.exe", "explorer.exe", "roblox.exe", "steam.exe", "telegram.exe"));
        view.setPage(RootView.Page.PROCESSES); render(view, outDir.resolve("10-processes.png"));
        store.data.settings.processRules.clear();
        store.data.settings.siteRules.clear();
        view.setPage(RootView.Page.MORE);
        // logs have useful content in a real session; seed a few demo lines for the screenshot
        store.addLog(1, "Соединение: " + store.data.selectedProfile().name + " · vless · artishavpn.hopto.org:9443");
        store.addLog(1, "Конфигурация собрана Rust-ядром; системный прокси → 127.0.0.1:2080");
        store.addLog(2, "sing-box: rule-set geosite-ru loaded");
        view.setPage(RootView.Page.LOGS); render(view, outDir.resolve("06-logs.png"));
        view.setPage(RootView.Page.LEGAL); render(view, outDir.resolve("07-legal.png"));
        view.setPage(RootView.Page.ABOUT); render(view, outDir.resolve("08-about.png"));
        view.setPage(RootView.Page.HISTORY); render(view, outDir.resolve("33-history.png"));
        view.setPage(RootView.Page.HOME);
        engine.setDemoState(Engine.Phase.DISCONNECTED, "", 0, 0, 0, 0, 0);
        render(view, outDir.resolve("09-home-disconnected.png"));
        Updater updater = new Updater(store);
        Updater.Manifest update = new Updater.Manifest();
        update.versionName = "1.0.25-beta"; update.versionCode = 26; update.sizeBytes = 78_363_136L;
        update.notes = "Плашка обновления теперь всегда видна на главной — с версией, описанием изменений и прогрессом загрузки.\n"
                + "Серверы сгруппированы по подпискам: группы можно свернуть, а выбранный сервер остаётся отмеченным.\n"
                + "Установщик проверяется по SHA-256 и запускается только по вашей команде.";
        view.setUpdater(updater);
        view.setPage(RootView.Page.MORE);
        updater.setDemoStateForScreenshots(Updater.Phase.DOWNLOADING, update, 31_400_000L, update.sizeBytes, 4_200_000L);
        render(view, outDir.resolve("11-update-downloading.png"));
        updater.setDemoStateForScreenshots(Updater.Phase.READY_TO_INSTALL, update, update.sizeBytes, update.sizeBytes, 0);
        render(view, outDir.resolve("12-update-ready.png"));
        // HOME keeps the OTA offer visible even when the user never opens «Ещё».
        view.setPage(RootView.Page.HOME);
        updater.setDemoStateForScreenshots(Updater.Phase.AVAILABLE, update, 0, update.sizeBytes, 0);
        render(view, outDir.resolve("20-home-update-available.png"));
        renderUpdateDialog(updater, outDir.resolve("24-update-dialog-available.png"));
        updater.setDemoStateForScreenshots(Updater.Phase.DOWNLOADING, update, 31_400_000L, update.sizeBytes, 4_200_000L);
        render(view, outDir.resolve("21-home-update-downloading.png"));
        renderUpdateDialog(updater, outDir.resolve("25-update-dialog-downloading.png"));
        updater.setDemoStateForScreenshots(Updater.Phase.READY_TO_INSTALL, update, update.sizeBytes, update.sizeBytes, 0);
        render(view, outDir.resolve("22-home-update-ready.png"));
        renderUpdateDialog(updater, outDir.resolve("26-update-dialog-ready.png"));
        updater.setDemoStateForScreenshots(Updater.Phase.ERROR, update, 12_000_000L, update.sizeBytes, 0);
        updater.setDemoErrorForScreenshots("Соединение с сервером обновлений прервано. Проверьте интернет и попробуйте ещё раз.");
        render(view, outDir.resolve("23-home-update-error.png"));
        renderUpdateDialog(updater, outDir.resolve("27-update-dialog-error.png"));
        updater.setDemoStateForScreenshots(Updater.Phase.IDLE, null, 0, 0, 0);
        // Theme previews: the single default palette in dark and light modes.
        engine.setDemoState(Engine.Phase.CONNECTED, selectedId, System.currentTimeMillis() - 22_998_000L, 5_100_000L, 1_013_000L, 6_849_000_000L, 1_024_000_000L);
        store.data.settings.themeMode = "DARK"; view.reapplyTheme();
        view.setPage(RootView.Page.HOME); render(view, outDir.resolve("13-default-dark-home.png"));
        view.setPage(RootView.Page.MORE); render(view, outDir.resolve("14-default-dark-more.png"));
        view.setPage(RootView.Page.EXPERIMENTS); render(view, outDir.resolve("29-experiments-default-dark.png"));
        view.setPage(RootView.Page.PROTECTION); render(view, outDir.resolve("18-default-dark-protection.png"));
        store.data.settings.themeMode = "LIGHT"; view.reapplyTheme();
        view.setPage(RootView.Page.HOME); render(view, outDir.resolve("15-default-light-home.png"));
        view.setPage(RootView.Page.MORE); render(view, outDir.resolve("16-default-light-more.png"));
        view.setPage(RootView.Page.EXPERIMENTS); render(view, outDir.resolve("30-experiments-default-light.png"));
        view.setPage(RootView.Page.PROTECTION); render(view, outDir.resolve("19-default-light-protection.png"));
        store.data.settings.themeMode = "DARK"; view.reapplyTheme();
        store.data.settings.paletteEnabled = true;
        store.data.settings.accentColor = "#FF6FB5";
        store.data.settings.backgroundColor = "#0D1B2A";
        view.reapplyTheme();
        view.setPage(RootView.Page.HOME); render(view, outDir.resolve("31-custom-palette-home.png"));
        view.setPage(RootView.Page.EXPERIMENTS); render(view, outDir.resolve("32-custom-palette-experiments.png"));
        store.data.settings.paletteEnabled = false; store.data.settings.accentColor = "#2D9BFF"; store.data.settings.backgroundColor = "#0B1D2F";
        view.reapplyTheme();
        view.setPage(RootView.Page.HOME);
        System.out.println("SCREENSHOTS_OK " + outDir.toAbsolutePath());
    }

    private static void render(RootView view, Path file) throws Exception {
        BufferedImage image = new BufferedImage(1240, 860, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try { view.paint(g); } finally { g.dispose(); }
        ImageIO.write(image, "png", file.toFile());
    }

    /** Renders the custom-painted OTA dialog content on the app background for visual QA. */
    private static void renderUpdateDialog(Updater updater, Path file) throws Exception {
        UpdateDialog.Panel panel = new UpdateDialog.Panel(updater, () -> {}, () -> {}, true);
        Dimension size = panel.getPreferredSize();
        panel.setSize(size);
        BufferedImage image = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            Ui.antialias(g);
            g.setColor(Theme.BG); g.fillRect(0, 0, size.width, size.height);
            panel.paint(g);
        } finally { g.dispose(); }
        ImageIO.write(image, "png", file.toFile());
    }

    /**
     * Regression test for the scroll rebound: maxPageScroll used to be computed from a coordinate
     * already shifted by -scroll, so every downward wheel step decreased the allowed maximum and
     * snapped the page back up. Render each scrollable page, wheel to the bottom and assert the
     * offset never decreases and the maximum stays constant.
     */
    public static int scrollSelfCheck(Path dataDir) throws Exception {
        System.setProperty("java.awt.headless", "true");
        Theme.apply("DARK");
        Path temp = dataDir.resolve("scroll-check-data");
        Files.createDirectories(temp);
        Store store = new Store(temp);
        store.data = demoData();
        store.data.settings.processRules.put("roblox.exe", "direct");
        store.data.settings.processRules.put("chrome.exe", "proxy");
        for (int i = 0; i < 80; i++) store.addLog(1, "Scroll regression test log line " + i);
        Engine engine = new Engine(store);
        RootView view = new RootView(store, engine, false);
        // A deliberately short viewport makes every page (Locations, Protection, Processes,
        // Experiments, More, Logs, Legal, About, History) scrollable so the regression check covers all scroll formulas.
        view.setSize(1240, 560);
        store.data.settings.siteRules.put("example.com", "direct");
        store.data.settings.siteRules.put("chatgpt.com", "proxy");
        view.setMemorySnapshot(new MemoryMonitor.Snapshot(184L * 1024 * 1024, 16L * 1024 * 1024 * 1024, 9_800L * 1024 * 1024, 6_200L * 1024 * 1024));
        view.setProcessesForDemo(java.util.Arrays.asList("chrome.exe", "discord.exe", "explorer.exe", "roblox.exe", "steam.exe", "telegram.exe"));
        int checked = 0;
        RootView.Page[] pages = {RootView.Page.LOCATIONS, RootView.Page.PROTECTION, RootView.Page.PROCESSES, RootView.Page.EXPERIMENTS, RootView.Page.MORE, RootView.Page.LOGS, RootView.Page.LEGAL, RootView.Page.ABOUT, RootView.Page.HISTORY};
        for (RootView.Page page : pages) {
            view.setPage(page);
            BufferedImage image = new BufferedImage(1240, 560, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            try { view.paint(g); } finally { g.dispose(); }
            int initialMax = view.maxScrollForTest();
            System.out.println("SCROLL_CHECK " + page + " max=" + initialMax);
            if (initialMax <= 0) continue;
            int previous = -1;
            for (int step = 0; step < 20; step++) {
                view.wheelForTest(700, 300, 1);
                g = image.createGraphics();
                try { view.paint(g); } finally { g.dispose(); }
                int current = view.scrollForTest(page);
                if (current < previous) throw new AssertionError("Scroll rebounded on " + page + ": " + previous + " -> " + current);
                if (view.maxScrollForTest() < initialMax) throw new AssertionError("Scroll maximum shrank on " + page + ": " + initialMax + " -> " + view.maxScrollForTest());
                previous = current;
            }
            if (previous <= 0) throw new AssertionError("Page did not scroll: " + page);
            view.wheelForTest(700, 300, -1);
            g = image.createGraphics();
            try { view.paint(g); } finally { g.dispose(); }
            if (view.scrollForTest(page) >= previous) throw new AssertionError("Scroll up did not work on " + page);
            checked++;
        }
        return checked;
    }

    public static Models.AppData demoData() {
        Models.AppData d = new Models.AppData();
        Models.Settings s = new Models.Settings();
        s.selectedProfileId = "demo-vless";
        s.routingMode = "SMART"; s.bypassRu = true; s.blockAds = true; s.autoSelectServer = false;
        d.settings = s;
        Models.Subscription sub = new Models.Subscription();
        sub.id = "demo-sub"; sub.title = "ARTISHA-01"; sub.url = "https://artishavpn.hopto.org/sub/demo-secret-token"; sub.updatedAt = System.currentTimeMillis(); sub.local = false;
        sub.usedBytes = 35_000_000_000L; sub.totalBytes = 100_000_000_000L; sub.expiresAt = System.currentTimeMillis() + 9L * 24 * 3600 * 1000; sub.updateIntervalHours = 12;
        sub.profiles = new ArrayList<>();
        sub.profiles.add(profile("demo-vless", "Протокол VLESS v1", "vless", 9443, "artishavpn.hopto.org"));
        sub.profiles.add(profile("demo-hy2", "Протокол Hysteria2 v1", "hysteria2", 447, "artishavpn.hopto.org"));
        sub.profiles.add(profile("demo-tuic", "Протокол TUIC v1", "tuic", 446, "artishavpn.hopto.org"));
        sub.profiles.add(profile("demo-vmess", "Протокол VLESS v2", "vless", 7443, "artishavpn.hopto.org"));
        sub.profiles.add(profile("demo-trojan", "ОБХОД № 1 [БЕТА]", "trojan", 8443, "artishavpn.hopto.org"));
        d.subscriptions.add(sub);
        return d;
    }

    private static Models.Profile profile(String id, String name, String type, int port, String server) {
        Models.Profile p = new Models.Profile();
        p.id = id; p.name = name; p.type = type; p.port = port; p.server = server; p.subscriptionId = "demo-sub";
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", type); out.put("tag", id); out.put("server", server); out.put("server_port", (long) port);
        if (type.equals("vless")) {
            out.put("uuid", "00000000-0000-4000-8000-000000000000");
            Map<String, Object> tls = new LinkedHashMap<>();
            tls.put("enabled", true);
            Map<String, Object> reality = new LinkedHashMap<>();
            reality.put("enabled", true); reality.put("public_key", "demo"); reality.put("short_id", "0000");
            tls.put("reality", reality); tls.put("server_name", "example.org");
            out.put("tls", tls);
        } else if (type.equals("hysteria2")) {
            out.put("password", "demo"); Map<String, Object> tls = new LinkedHashMap<>(); tls.put("enabled", true); tls.put("server_name", "example.org"); out.put("tls", tls);
        } else if (type.equals("tuic")) {
            out.put("uuid", "00000000-0000-4000-8000-000000000000"); out.put("password", "demo"); Map<String, Object> tls = new LinkedHashMap<>(); tls.put("enabled", true); out.put("tls", tls);
        } else if (type.equals("trojan")) {
            out.put("password", "demo"); Map<String, Object> tls = new LinkedHashMap<>(); tls.put("enabled", true); tls.put("server_name", "example.org"); out.put("tls", tls);
        }
        p.outbound = out;
        return p;
    }
}
