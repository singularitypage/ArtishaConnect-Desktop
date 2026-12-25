package com.artisha.connect;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Base64;

/** Dependency-free smoke test suite for the desktop core and bundled resources. */
public final class SelfTest {
    private SelfTest() {}
    private static int passed = 0;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        passed++;
        System.out.println("PASS " + message);
    }

    public static int run() {
        passed = 0;
        try {
            System.setProperty("java.awt.headless", "true");
            // JSON parser/writer roundtrip
            String src = "{\"a\":1,\"b\":[true,null,\"Привет\\nмир\",-2.5],\"c\":{\"x\":\"\\u0410\"}}";
            Map<String, Object> parsed = Json.object(Json.parse(src));
            check(Json.lng(parsed.get("a")) == 1, "Json: number");
            check(Json.array(parsed.get("b")).size() == 4, "Json: array");
            check("А".equals(Json.object(parsed.get("c")).get("x")), "Json: unicode escape");
            check(Json.compact(Json.parse(Json.pretty(parsed))).equals(Json.compact(parsed)), "Json: pretty/compact roundtrip");

            // Native Rust core through JNI
            check(CoreService.init(), "Rust JNI loads: " + (CoreService.init() ? "ok" : CoreService.loadError()));
            check(CoreService.rustVersion().contains("0.3.0"), "Rust core reports 0.3.0");
            String link = "vless://11111111-1111-4111-8111-111111111111@example.org:443?security=tls&sni=example.org&type=ws&path=%2Fws#Demo%20Node";
            List<Models.Profile> profiles = CoreService.parseText(link, "local-selftest");
            check(profiles.size() == 1 && "vless".equals(profiles.get(0).type), "Rust parses VLESS share link");
            check("Demo Node".equals(profiles.get(0).name), "Rust profile name decoding");
            String xray = "{\"outbounds\":[{\"tag\":\"X\",\"protocol\":\"vless\",\"settings\":{\"vnext\":[{\"address\":\"example.org\",\"port\":443,\"users\":[{\"id\":\"11111111-1111-4111-8111-111111111111\"}]}]},\"streamSettings\":{\"network\":\"ws\",\"security\":\"tls\",\"wsSettings\":{\"path\":\"/ws\"}}}]}";
            check(CoreService.parseText(xray, "local-xray").get(0).type.equals("vless"), "Rust parses Xray JSON");
            String xrayArray = "[" + xray.replaceFirst("\\{", "{\"remarks\":\"Регион A\",") + "," + xray.replaceFirst("\\{", "{\"remarks\":\"Регион B\",") + "]";
            List<Models.Profile> arrayProfiles = CoreService.parseText(xrayArray, "local-xray-array");
            check(arrayProfiles.size() == 2 && !arrayProfiles.get(0).id.equals(arrayProfiles.get(1).id)
                && arrayProfiles.get(0).name.contains("Регион A") && arrayProfiles.get(0).id.equals(String.valueOf(arrayProfiles.get(0).outbound.get("tag"))),
                "Happ array of Xray configs expands with region names and unique tags");
            String wg = "[Interface]\nPrivateKey = private=\nAddress = 10.0.0.2/32\n[Peer]\nPublicKey = pub=\nEndpoint = wg.example.org:51820\nAllowedIPs = 0.0.0.0/0\n";
            check(CoreService.parseText(wg, "local-wg").get(0).isWireGuard(), "Rust parses WireGuard .conf");

            // Config build via Rust + transform to desktop mixed inbound; validate with bundled sing-box.
            Models.Settings settings = new Models.Settings(); settings.blockAds = true; settings.bypassRu = true; settings.autoSelectServer = false;
            String config = CoreService.buildEngineConfig(profiles.get(0), profiles, settings, 2080, 19099);
            Map<String, Object> cfg = Json.object(Json.parse(config));
            check("mixed".equals(Json.object(Json.array(cfg.get("inbounds")).get(0)).get("type")), "Desktop config uses mixed inbound");
            check(cfg.get("experimental") != null && cfg.get("route") != null, "Desktop config has route + clash API");
            Path tmp;
            try { tmp = Files.createTempDirectory("artisha-desktop-selftest-"); }
            catch (Exception denied) {
                tmp = java.nio.file.Paths.get(System.getProperty("user.home", "."), ".artisha-connect-selftest-" + System.nanoTime());
                try { Files.createDirectories(tmp); }
                catch (Exception deniedAgain) {
                    tmp = CoreService.home().getParent().resolve(".selftest-" + System.nanoTime());
                    Files.createDirectories(tmp);
                }
            }
            Path cfgFile = tmp.resolve("engine.json"); Files.writeString(cfgFile, config, StandardCharsets.UTF_8);
            Process checkProc = new ProcessBuilder(CoreService.singBoxExe().toString(), "check", "-c", cfgFile.toString()).redirectErrorStream(true).start();
            String checkOut = new String(checkProc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            check(checkProc.waitFor() == 0, "sing-box 1.14.10 accepts generated config" + (checkOut.isEmpty() ? "" : ": " + checkOut));
            settings.autoSelectServer = true;
            String autoCfg = CoreService.buildEngineConfig(profiles.get(0), profiles, settings, 2080, 19099);
            check(autoCfg.contains("\"default\": \"auto\"") && autoCfg.contains("\"interval\": \"3m\""), "Rust auto-select config (default=auto, interval=3m)");
            settings.autoSelectServer = false;
            settings.processRules.put("roblox.exe", "direct");
            settings.processRules.put("chrome.exe", "proxy");
            String ruledConfig = CoreService.buildEngineConfig(profiles.get(0), profiles, settings, 2080, 19099);
            check(ruledConfig.contains("\"process_name\"") && ruledConfig.indexOf("roblox.exe") < ruledConfig.indexOf("\"action\": \"sniff\""), "Per-process rules are injected before generic route rules");
            Path ruledFile = tmp.resolve("engine-rules.json"); Files.writeString(ruledFile, ruledConfig, StandardCharsets.UTF_8);
            Process ruledCheck = new ProcessBuilder(CoreService.singBoxExe().toString(), "check", "-c", ruledFile.toString()).redirectErrorStream(true).start();
            String ruledOut = new String(ruledCheck.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            check(ruledCheck.waitFor() == 0, "sing-box accepts process_name routing rules" + (ruledOut.isEmpty() ? "" : ": " + ruledOut));
            String tunConfig = CoreService.buildTunConfig(profiles.get(0), profiles, settings, 19099);
            check(tunConfig.contains("\"type\": \"tun\"") && tunConfig.contains("\"process_name\""), "TUN config keeps Rust TUN inbound and process rules");
            check(tunConfig.contains("\"mtu\": 1400"), "TUN config uses Windows-safe UDP MTU 1400");
            check(tunConfig.contains("\"stack\": \"system\""), "Windows TUN uses native system stack for stable UDP/WebRTC");
            check(tunConfig.contains("\"strategy\": \"ipv4_only\"") && tunConfig.contains("\"::/0\""), "Windows TUN rejects broken IPv6 path and resolves IPv4-only");
            Path tunFile = tmp.resolve("engine-tun.json"); Files.writeString(tunFile, tunConfig, StandardCharsets.UTF_8);
            Process tunCheck = new ProcessBuilder(CoreService.singBoxExe().toString(), "check", "-c", tunFile.toString()).redirectErrorStream(true).start();
            String tunOut = new String(tunCheck.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            check(tunCheck.waitFor() == 0, "sing-box accepts TUN (Wintun) config" + (tunOut.isEmpty() ? "" : ": " + tunOut));
            String vmessJson = "{\"v\":\"2\",\"ps\":\"VMess UDP Test\",\"add\":\"example.org\",\"port\":\"443\",\"id\":\"11111111-1111-4111-8111-111111111111\",\"aid\":\"0\",\"scy\":\"auto\",\"net\":\"ws\",\"type\":\"none\",\"host\":\"example.org\",\"path\":\"/ws\",\"tls\":\"tls\",\"sni\":\"example.org\"}";
            String vmessLink = "vmess://" + Base64.getEncoder().encodeToString(vmessJson.getBytes(StandardCharsets.UTF_8));
            List<Models.Profile> vmessProfiles = CoreService.parseText(vmessLink, "vmess-selftest");
            String vmessTun = CoreService.buildTunConfig(vmessProfiles.get(0), vmessProfiles, settings, 19099);
            check(vmessTun.contains("\"packet_encoding\": \"xudp\""), "VMess automatically gets XUDP encoding for Discord RTC/UDP");
            Path vmessFile = tmp.resolve("engine-vmess-tun.json"); Files.writeString(vmessFile, vmessTun, StandardCharsets.UTF_8);
            Process vmessCheck = new ProcessBuilder(CoreService.singBoxExe().toString(), "check", "-c", vmessFile.toString()).redirectErrorStream(true).start();
            String vmessOut = new String(vmessCheck.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            check(vmessCheck.waitFor() == 0, "sing-box accepts VMess XUDP TUN config" + (vmessOut.isEmpty() ? "" : ": " + vmessOut));
            check(Files.isRegularFile(CoreService.resource("bin").resolve("wintun.dll")), "Wintun driver bundled beside sing-box.exe");
            settings.processRules.clear();

            // Import + persistence roundtrip
            Models.Subscription sub = ImportService.importInput(link, "SelfTest");
            check(sub.profiles.size() == 1 && "SelfTest".equals(sub.title) && sub.local, "ImportService local import");
            Store store = new Store(tmp.resolve("data"));
            store.addOrReplaceSubscription(sub, null);
            check(store.data.selectedProfile() != null && store.data.selectedProfile().id.equals(sub.profiles.get(0).id), "First profile selected after import");
            Store reopened = new Store(tmp.resolve("data"));
            check(reopened.data.allProfiles().size() == 1 && reopened.data.settings.selectedProfileId.equals(store.data.settings.selectedProfileId), "Store persistence roundtrip");
            Models.Subscription second = ImportService.importInput(link.replace("example.org", "example.net"), "Second");
            Store twoSubs = new Store(tmp.resolve("data-two-subs"));
            twoSubs.addOrReplaceSubscription(sub, null); twoSubs.addOrReplaceSubscription(second, null);
            check(twoSubs.data.subscriptions.size() == 2 && twoSubs.data.settings.selectedProfileId.equals(second.profiles.get(0).id),
                "Adding a new subscription selects its first profile even when an old subscription exists");
  reopened.data.settings.showMemoryUsage = true; reopened.data.settings.autoSelectServer = true; reopened.data.settings.newYearTheme = false; reopened.save();
  Store reopened2 = new Store(tmp.resolve("data"));
  check(reopened2.data.settings.showMemoryUsage && reopened2.data.settings.autoSelectServer && !reopened2.data.settings.newYearTheme, "New settings persisted");
            check(new Models.Settings().pingWithoutVpn, "Ping without VPN is ON by default on desktop");
            check(!new Models.Settings().pauseZapret, "Zapret pause is opt-in by default");
            reopened2.data.settings.pingWithoutVpn = false; reopened2.data.settings.pauseZapret = true; reopened2.save();
            Store reopened3 = new Store(tmp.resolve("data"));
            check(!reopened3.data.settings.pingWithoutVpn && reopened3.data.settings.pauseZapret, "Ping and Zapret settings persisted");

            // Appearance: one permanent default palette; old experimentalDesign=false must be ignored.
            Path legacyDir = tmp.resolve("legacy-theme");
            Files.createDirectories(legacyDir);
            Files.writeString(legacyDir.resolve("desktop-data.json"),
                "{\"version\":1,\"settings\":{\"themeMode\":\"DARK\",\"experimentalDesign\":false,\"designRevision\":1},\"subscriptions\":[]}",
                StandardCharsets.UTF_8);
            Store legacyTheme = new Store(legacyDir);
            Theme.apply(legacyTheme.data.settings.themeMode);
            check(Theme.BG.equals(new Color(11, 29, 47)) && Theme.SURFACE.equals(new Color(17, 40, 61)) && !Theme.isLight(),
                "Persisted experimentalDesign=false is ignored: default dark palette is always active");
            legacyTheme.save();
            check(!Files.readString(legacyTheme.dataFile, StandardCharsets.UTF_8).contains("experimentalDesign")
                && !new Models.Settings().toPersistJson().containsKey("designRevision"),
                "Removed theme toggle/design revision are no longer written to settings");
            Theme.apply("LIGHT");
            check(Theme.isLight() && Theme.SURFACE.equals(new Color(255, 255, 255)), "Light theme still switches the default palette");
            Theme.apply("DARK");
            Theme.applyCustomPalette("#FF6FB5", "#0D1B2A");
            check(Theme.ACCENT.equals(new Color(0xFF, 0x6F, 0xB5)) && Theme.BG.equals(new Color(0x0D, 0x1B, 0x2A)),
                "Custom accent/background palette still overrides the default theme");
            Theme.apply("DARK");

            // Desktop telemetry: non-secret config metadata for the admin panel.
            Models.Profile ownProfile = makeProfile("own-1", "vless", "node.artishavpn.hopto.org");
            Models.Subscription ownSub = makeSubscription("own-sub", "ARTISHA-01", "https://artishavpn.hopto.org/sub/private-token", false, ownProfile);
            check("own".equals(TelemetryService.configOrigin(ownProfile, ownSub)), "Telemetry origin: official server is own");
            check("ARTISHA-01 · artishavpn.hopto.org".equals(TelemetryService.configSubscription(ownSub)),
                "Telemetry subscription: title + official host");
            Models.Profile viaSub = makeProfile("own-2", "vmess", "edge.example.net");
            Models.Subscription ownSubDomain = makeSubscription("own-sub2", "Artisha", "https://Sub.ArtishaVPN.Hopto.ORG./sub/private-token?token=abc", false, viaSub);
            check("own".equals(TelemetryService.configOrigin(viaSub, ownSubDomain)),
                "Telemetry origin: official subscription subdomain is own");
            Models.Profile foreignProfile = makeProfile("third-1", "trojan", "provider.example");
            Models.Subscription foreignSub = makeSubscription("foreign-sub", "Provider X", "https://user:pass@gw.provider.example:8443/sub/private-token?token=abc#frag", false, foreignProfile);
            check("third_party".equals(TelemetryService.configOrigin(foreignProfile, foreignSub)),
                "Telemetry origin: third-party subscription is third_party");
            String foreignId = TelemetryService.configSubscription(foreignSub);
            check("Provider X · gw.provider.example".equals(foreignId), "Telemetry subscription: title + third-party host only");
            check(!foreignId.contains("user") && !foreignId.contains("pass") && !foreignId.contains("private-token")
                && !foreignId.contains("token") && !foreignId.contains("/sub/"),
                "Telemetry subscription never carries credentials, path or query token");
            Models.Profile lookalike = makeProfile("look-1", "vless", "evil.example");
            Models.Subscription lookalikeSub = makeSubscription("look-sub", "Lookalike", "https://evil.artishavpn.hopto.org.attacker.net/sub/private-token", false, lookalike);
            check("third_party".equals(TelemetryService.configOrigin(lookalike, lookalikeSub)),
                "Telemetry origin: lookalike domain is not own");
            Models.Profile localProfile = makeProfile("local-1", "vless", "artishavpn.hopto.org");
            Models.Subscription localSub = makeSubscription("local-sub", "Мой профиль", null, true, localProfile);
            check("third_party".equals(TelemetryService.configOrigin(localProfile, localSub)), "Telemetry origin: local import is third_party");
            check("Мой профиль · локальный импорт".equals(TelemetryService.configSubscription(localSub)),
                "Telemetry subscription: local import marker");
            Models.Profile bareProfile = makeProfile("bare-1", "hysteria2", "node.provider.example");
            check("third_party".equals(TelemetryService.configOrigin(bareProfile, null)),
                "Telemetry origin: profile without subscription is third_party");
            check("".equals(TelemetryService.configOrigin(null, null)), "Telemetry origin: empty when no profile/subscription exists");
            Models.AppData subOnly = new Models.AppData();
            subOnly.subscriptions.add(makeSubscription("empty-sub", "Empty", "https://artishavpn.hopto.org/sub/private-token", false));
            Map<String, Object> subOnlyMeta = new LinkedHashMap<>();
            TelemetryService.putConfigMetadata(subOnlyMeta, subOnly);
            check("own".equals(subOnlyMeta.get("configOrigin")) && "Empty · artishavpn.hopto.org".equals(subOnlyMeta.get("configSubscription")),
                "Telemetry metadata still identifies a subscription with no selected profile");
            Models.Subscription pastedTitle = makeSubscription("pasted", "Мой https://provider.example/sub/secret-token?token=leak",
                "https://provider.example/sub/secret-token?token=leak", false, makeProfile("pasted-p", "vless", "provider.example"));
            String pastedId = TelemetryService.configSubscription(pastedTitle);
            check(!pastedId.contains("secret-token") && !pastedId.contains("token=leak") && pastedId.contains("provider.example"),
                "Telemetry subscription title never echoes a pasted URL/token");

            Models.AppData cfgData = new Models.AppData();
            Models.Profile chosen = makeProfile("chosen-1", "vless", "provider.example");
            Models.Subscription chosenSub = makeSubscription("chosen-sub", "Provider X",
                "https://user:secret@cfg.provider.example/sub/private-token?token=topsecret", false, chosen);
            cfgData.subscriptions.add(chosenSub);
            cfgData.settings.selectedProfileId = chosen.id;
            Store cfgStore = new Store(tmp.resolve("telemetry-test"));
            cfgStore.data = cfgData;
            Engine cfgEngine = new Engine(cfgStore);
            Map<String, Object> payload = TelemetryService.buildPayload(cfgStore, cfgEngine);
            check("third_party".equals(payload.get("configOrigin")) && "provider.example".equals(payload.get("configServer"))
                && "VLESS".equals(payload.get("configProtocol")) && "Provider X · cfg.provider.example".equals(payload.get("configSubscription")),
                "Telemetry payload carries configOrigin/configServer/configProtocol/configSubscription");
            check(AppInfo.VERSION_NAME.equals(payload.get("version")) && payload.get("phase") != null && payload.get("os") != null,
                "Telemetry payload still carries version, platform details and connection state");
            String wire = Json.compact(payload);
            check(!wire.contains("private-token") && !wire.contains("topsecret") && !wire.contains("user:secret")
                && !wire.contains("https://cfg.provider.example"),
                "Telemetry payload contains no subscription URL, credentials or token");

            // Remote metadata + redaction through Rust
            Models.RemoteMeta meta = CoreService.parseRemoteMetadata("upload=100; download=250; total=1000; expire=1780000000", "12");
            check(meta.usedBytes == 350 && meta.totalBytes == 1000 && meta.updateIntervalHours == 12 && meta.expiresAt == 1_780_000_000_000L, "Rust remote metadata headers");
            String redacted = CoreService.redact("password=hunter2 https://example.org/secret/path");
            check(!redacted.contains("hunter2") && !redacted.contains("secret/path"), "Rust log redaction");

            Updater.Manifest parsedManifest = Updater.parseManifest("{\"versionName\":\"1.0.2-beta\",\"versionCode\":999,\"notes\":\"demo\",\"installer\":{\"url\":\"https://example.org/setup.exe\",\"sha256\":\"" + "a".repeat(64) + "\",\"sizeBytes\":123456}}");
            check(parsedManifest.versionCode == 999 && parsedManifest.versionName.equals("1.0.2-beta") && parsedManifest.sizeBytes == 123456, "Desktop OTA manifest parser");

            MemoryMonitor.Snapshot mem = MemoryMonitor.sample();
            check(mem.totalBytes > 0 && mem.appUsedBytes > 0 && mem.freeBytes >= 0, "MemoryMonitor returns real RAM values");
            check(Files.isRegularFile(CoreService.resource("bin").resolve("ArtishaMemProbe.exe")), "Task Manager memory probe helper is bundled");

            // Glyph geometry + animation scheduling policy.
            check(powerGlyphSymmetricWithTopGap(), "Power glyph is mirror-symmetric about its centered stick with an open top gap");
            Store animStore = new Store(tmp.resolve("anim-policy"));
            animStore.data = Screenshots.demoData();
            animStore.data.settings.newYearTheme = false;
            Engine animEngine = new Engine(animStore);
            RootView animView = new RootView(animStore, animEngine, false);
            animView.setPage(RootView.Page.MORE);
            animEngine.setDemoState(Engine.Phase.DISCONNECTED, "", 0, 0, 0, 0, 0);
            long t0 = System.currentTimeMillis();
            check(!animView.needsAnimationFrame(t0), "Idle non-home screen requests no animation frames");
            animView.setPage(RootView.Page.HOME);
            animEngine.setDemoState(Engine.Phase.CONNECTED, "demo-vless", t0, 0, 0, 0, 0);
            check(animView.needsAnimationFrame(t0), "Connected pulse requests 60 fps frames on HOME");
            animView.setPage(RootView.Page.MORE);
            check(!animView.needsAnimationFrame(t0), "Connected pulse does not repaint an off-screen hero");
            animStore.data.settings.newYearTheme = true;
            check(animView.needsAnimationFrame(t0), "Enabled snowfall requests 60 fps frames on any page");
            animStore.data.settings.newYearTheme = false;
            long toastAt = System.currentTimeMillis();
            animView.toast("Проверка", false);
            check(animView.needsAnimationFrame(toastAt + 1), "Toast fade-in requests animation frames");
            check(!animView.needsAnimationFrame(toastAt + 4000), "Static toast hold does not waste animation frames");
            check(animView.needsAnimationFrame(toastAt + 4400), "Toast fade-out requests animation frames");
            check(!animView.needsAnimationFrame(toastAt + 4600), "Expired toast requests no more animation frames");

            // Offscreen rendering smoke test for every page
            Path shots = tmp.resolve("shots");
            Screenshots.render(shots);
            check(Files.isRegularFile(shots.resolve("01-home-connected.png")) && Files.size(shots.resolve("01-home-connected.png")) > 20_000, "All desktop pages render offscreen");
            check(Files.isRegularFile(shots.resolve("11-update-downloading.png")) && Files.size(shots.resolve("11-update-downloading.png")) > 20_000
                && Files.isRegularFile(shots.resolve("12-update-ready.png")), "Update download/ready status bar renders");
            check(Files.isRegularFile(shots.resolve("13-default-dark-home.png")) && Files.size(shots.resolve("13-default-dark-home.png")) > 20_000
                && Files.isRegularFile(shots.resolve("15-default-light-home.png")) && Files.isRegularFile(shots.resolve("16-default-light-more.png")),
                "Default dark/light palette previews render");
            int scrollPages = Screenshots.scrollSelfCheck(shots);
            check(scrollPages >= 4, "Scroll is monotonic and maximum stays constant on " + scrollPages + " pages");
            System.out.println("SELF_TEST_OK passed=" + passed);
            return 0;
        } catch (Throwable t) {
            System.out.println("SELF_TEST_FAILED after " + passed + " checks: " + t);
            t.printStackTrace(System.out);
            return 1;
        }
    }

    private static Models.Profile makeProfile(String id, String type, String server) {
        Models.Profile p = new Models.Profile();
        p.id = id; p.name = "Node " + id; p.type = type; p.server = server;
        return p;
    }

    private static Models.Subscription makeSubscription(String id, String title, String url, boolean local, Models.Profile... profiles) {
        Models.Subscription s = new Models.Subscription();
        s.id = id; s.title = title; s.url = url; s.local = local;
        for (Models.Profile p : profiles) s.profiles.add(p);
        return s;
    }

    /** Renders the real "power" icon and checks mirror symmetry, the centered stick and the top gap. */
    private static boolean powerGlyphSymmetricWithTopGap() {
        int size = 240;
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            Ui.antialias(g);
            Ui.icon(g, "power", 0, 0, size, Color.BLACK, 20f);
        } finally { g.dispose(); }
        int cx = size / 2;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < cx; x++) {
                int left = image.getRGB(x, y) >>> 24;
                int right = image.getRGB(size - 1 - x, y) >>> 24;
                // Compare coverage, not exact anti-aliased alpha: Java2D rounds diagonal AA samples
                // slightly differently on the two sides, while the drawn geometry is symmetric.
                if ((left >= 64) != (right >= 64)) return false;
            }
        }
        // 24x24 grid at 10 px/unit: stroke is 20 px wide, center is (120,124), outer radius 78 px.
        // y=50 lies inside the top gap above the 45°/135° arc caps, so only the stick (x 110..130)
        // may be painted there. A full/top-shifted arc would paint extra pixels outside it.
        int gapY = 50, stickHalf = 14;
        for (int x = 0; x < size; x++) {
            if (Math.abs(x - cx) <= stickHalf) continue;
            if ((image.getRGB(x, gapY) >>> 24) > 0) return false;
        }
        if ((image.getRGB(cx, 40) >>> 24) == 0) return false; // centered vertical stick
        boolean leftArc = false, rightArc = false;
        for (int x = 0; x < cx; x++) {
            if ((image.getRGB(x, 70) >>> 24) > 0) leftArc = true;
            if ((image.getRGB(size - 1 - x, 70) >>> 24) > 0) rightArc = true;
        }
        return leftArc && rightArc;
    }
}
