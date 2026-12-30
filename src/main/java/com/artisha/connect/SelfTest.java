package com.artisha.connect;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Base64;
import java.util.Set;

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
            check(CoreService.rustVersion().contains("ArtishaCore 1.0.0"), "ArtishaCore reports 1.0.0");
            boolean blurSymbol = false;
            try { com.artisha.vpn.rust.RustCore.nativeSetBackdropBlur("__artisha_missing_window__", true); blurSymbol = true; }
            catch (Throwable ignored) {}
            check(blurSymbol, "Native desktop backdrop-blur JNI symbol is available");
            check("\"C:\\Program Files\\Artisha Connect\\Artisha Connect.exe\" --autostart".equals(
                    AutoStart.commandLineFor("C:\\Program Files\\Artisha Connect\\Artisha Connect.exe")),
                    "Autostart Run command quotes the packaged launcher and passes --autostart");
            Models.Settings autostartSettings = new Models.Settings();
            autostartSettings.autoStart = true;
            check(Models.Settings.fromPersistJson(autostartSettings.toPersistJson()).autoStart,
                    "Autostart preference survives settings persistence");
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
            check(autoCfg.contains("\"interrupt_exist_connections\": true") && config.contains("\"interrupt_exist_connections\": false"), "Auto-select switches existing connections to the new node; manual mode does not");
            settings.autoSelectServer = false;
            settings.processRules.put("roblox.exe", "direct");
            settings.processRules.put("chrome.exe", "proxy");
            String ruledConfig = CoreService.buildEngineConfig(profiles.get(0), profiles, settings, 2080, 19099);
            check(ruledConfig.contains("\"process_name\"") && ruledConfig.indexOf("roblox.exe") < ruledConfig.indexOf("\"action\": \"sniff\""), "Per-process rules are injected before generic route rules");
            Path ruledFile = tmp.resolve("engine-rules.json"); Files.writeString(ruledFile, ruledConfig, StandardCharsets.UTF_8);
            Process ruledCheck = new ProcessBuilder(CoreService.singBoxExe().toString(), "check", "-c", ruledFile.toString()).redirectErrorStream(true).start();
            String ruledOut = new String(ruledCheck.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            check(ruledCheck.waitFor() == 0, "sing-box accepts process_name routing rules" + (ruledOut.isEmpty() ? "" : ": " + ruledOut));
            settings.siteRules.put("Example.COM", "direct");
            settings.siteRules.put("https://ChatGPT.com/c/123", "proxy");
            settings.siteRules.put("8.8.8.8", "proxy");
            String siteConfig = CoreService.buildEngineConfig(profiles.get(0), profiles, settings, 2080, 19099);
            Map<String, Object> siteParsed = Json.object(Json.parse(siteConfig));
            List<Object> routeRules = Json.array(Json.object(siteParsed.get("route")).get("rules"));
            Map<String, Object> firstSiteRule = Json.object(routeRules.get(0));
            Map<String, Object> secondSiteRule = Json.object(routeRules.get(1));
            Map<String, Object> ipSiteRule = Json.object(routeRules.get(2));
            Map<String, Object> firstProcessRule = Json.object(routeRules.get(3));
            check(Json.array(firstSiteRule.get("domain_suffix")).contains("example.com") && "direct".equals(firstSiteRule.get("outbound"))
                    && Json.array(secondSiteRule.get("domain_suffix")).contains("chatgpt.com") && "proxy".equals(secondSiteRule.get("outbound"))
                    && Json.array(ipSiteRule.get("ip_cidr")).contains("8.8.8.8/32")
                    && Json.array(firstProcessRule.get("process_name")).contains("roblox.exe"),
                    "Manual site rules are inserted above process and generated route rules");
            Path siteFile = tmp.resolve("engine-site-rules.json"); Files.writeString(siteFile, siteConfig, StandardCharsets.UTF_8);
            Process siteCheck = new ProcessBuilder(CoreService.singBoxExe().toString(), "check", "-c", siteFile.toString()).redirectErrorStream(true).start();
            String siteOut = new String(siteCheck.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            check(siteCheck.waitFor() == 0, "sing-box accepts manual domain and IP routing rules" + (siteOut.isEmpty() ? "" : ": " + siteOut));
            Models.Settings siteReloaded = Models.Settings.fromPersistJson(settings.toPersistJson());
            check("direct".equals(siteReloaded.siteRules.get("example.com")) && "proxy".equals(siteReloaded.siteRules.get("chatgpt.com"))
                    && "proxy".equals(siteReloaded.siteRules.get("8.8.8.8")),
                    "Manual site rules survive persistence and URL inputs are normalized");
            check("sub.example.com".equals(SiteRules.normalizeSite("https://Sub.Example.com./path?q=1"))
                    && "example.com".equals(SiteRules.normalizeSite("*.example.com"))
                    && "8.8.8.8".equals(SiteRules.normalizeSite("8.8.8.8"))
                    && SiteRules.normalizeSite("not a site").isEmpty(),
                    "Site input accepts domains, URLs, wildcards and IP literals while rejecting spaces");
            String tunConfig = CoreService.buildTunConfig(profiles.get(0), profiles, settings, 19099);
            check(tunConfig.contains("\"type\": \"tun\"") && tunConfig.contains("\"process_name\""), "TUN config keeps Rust TUN inbound and process rules");
            check(tunConfig.contains("\"mtu\": 1400"), "TUN config uses Windows-safe UDP MTU 1400");
            check(tunConfig.contains("\"stack\": \"system\""), "Windows TUN uses native system stack for stable UDP/WebRTC");
            check(tunConfig.contains("\"strategy\": \"ipv4_only\"") && tunConfig.contains("\"::/0\""), "Windows TUN rejects broken IPv6 path and resolves IPv4-only");
            Map<String,Object> tunParsed = Json.object(Json.parse(tunConfig));
            Map<String,Object> tunInbound = Json.object(Json.array(tunParsed.get("inbounds")).get(0));
            check("artisha-tun".equals(tunInbound.get("interface_name")), "TUN uses a distinctive Artisha interface name");
            check(Json.array(tunInbound.get("address")).contains("172.30.0.1/30"), "TUN uses 172.30.0.1/30 instead of the collision-prone 172.19 subnet");
            List<NetworkGuard.TunAdapter> sampleAdapters = NetworkGuard.parseAdapters(
                    "throne-tun\tsing-tun Tunnel\tWintun Userspace Tunnel\t21\n" +
                    "Ethernet 2\tRealtek Gaming GbE Family Controller\tRealtek Gaming GbE Family Controller\t5\n" +
                    "artisha-tun\tsing-tun Tunnel\tWintun Userspace Tunnel\t22\n");
            List<NetworkGuard.TunAdapter> sampleConflicts = NetworkGuard.conflicts(sampleAdapters);
            check(sampleConflicts.size() == 1 && "throne-tun".equals(sampleConflicts.get(0).name), "TUN conflict detector finds another active Wintun adapter");
            check(NetworkGuard.conflictMessage(sampleConflicts).contains("Throne") && NetworkGuard.conflictMessage(sampleConflicts).contains("ThroneCore.exe"), "TUN conflict message names the culprit and what to close");
            check(NetworkGuard.conflicts(NetworkGuard.parseAdapters("artisha-tun\tsing-tun Tunnel\tWintun Userspace Tunnel\t22\nEthernet 2\tRealtek Ethernet\tRealtek Ethernet\t5\n")).isEmpty(), "TUN conflict detector ignores its own artisha-tun and physical Ethernet adapters");
            check(ConnectionProbe.isSuccess(204) && !ConnectionProbe.isSuccess(200) && !ConnectionProbe.isSuccess(503), "Post-connect health probe accepts only HTTP 204");
            check(ConnectionProbe.timeoutMessage(true).contains("проверка интернета") && ConnectionProbe.timeoutMessage(true).contains("конфликт"), "Failed health probe has a clear conflict/timeout message");
            check(NetworkGuard.looksLikeOtherVpnProcess("C:\\Users\\ArtishaDev\\AppData\\Roaming\\Throne\\ThroneCore.exe"), "Force-kill detector recognizes ThroneCore.exe");
            check(NetworkGuard.looksLikeOtherVpnProcess("C:\\Users\\ArtishaDev\\AppData\\Roaming\\Throne\\Throne.exe") && NetworkGuard.looksLikeOtherVpnProcess("C:\\Program Files\\WireGuard\\wireguard.exe"), "Force-kill detector recognizes other VPN stacks");
            check(!NetworkGuard.looksLikeOtherVpnProcess("C:\\Windows\\System32\\notepad.exe") && !NetworkGuard.looksLikeOtherVpnProcess("C:\\Users\\ArtishaDev\\ArtishaConnect\\ArtishaConnect.exe"), "Force-kill detector never targets notepad or Artisha Connect itself");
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
            if (Platform.isWindows()) check(Files.isRegularFile(CoreService.resource("bin").resolve("wintun.dll")), "Wintun driver bundled beside sing-box.exe");
            else check(Files.isExecutable(CoreService.singBoxExe()), "Linux sing-box binary is bundled and executable");
            settings.processRules.clear(); settings.siteRules.clear();

            // Country flags: emoji and country names resolve to bundled offline PNG assets.
            CountryFlags.Flag fiFlag = CountryFlags.flagFor("🇫🇮 Быстрый узел");
            check(fiFlag != null && "FI".equals(fiFlag.code) && "Быстрый узел".equals(fiFlag.displayName), "Flag emoji resolves to country code and clean profile title");
            check(CountryFlags.hasImage("FI") && CountryFlags.hasImage("RU"), "Bundled country flag PNGs load offline");
            CountryFlags.Flag byName = CountryFlags.flagFor("Финляндия · Хельсинки");
            check(byName != null && "FI".equals(byName.code), "Country name resolves to its flag");
            check("Обычный сервер".equals(CountryFlags.displayName("Обычный сервер")) && CountryFlags.flagFor("Обычный сервер") == null, "Profile without a country stays unchanged");
            BufferedImage flagShot = new BufferedImage(48, 48, BufferedImage.TYPE_INT_ARGB);
            Graphics2D flagGraphics = flagShot.createGraphics();
            Ui.antialias(flagGraphics);
            boolean flagDrawn = CountryFlags.drawTile(flagGraphics, "FI", 7, 4, 34);
            flagGraphics.dispose();
            boolean flagVisible = false; for (int yy = 4; yy < 38 && !flagVisible; yy++) for (int xx = 7; xx < 41; xx++) if ((flagShot.getRGB(xx, yy) >>> 24) > 0) { flagVisible = true; break; }
            check(flagDrawn && flagVisible, "Country flag tile renders into the profile row");

            // Linux TUN elevation must show a polkit/sudo window and keep the user profile paths.
            List<String> elevation = LinuxElevation.pkexecCommand("/usr/bin/pkexec", "/opt/artisha-connect/bin/Artisha Connect");
            check(elevation.get(0).equals("/usr/bin/pkexec") && elevation.contains("/usr/bin/env") && elevation.get(elevation.size() - 1).equals("/opt/artisha-connect/bin/Artisha Connect"), "Linux TUN elevation launches through pkexec and the real launcher");
            check(elevation.contains("XDG_CONFIG_HOME=" + Platform.xdgConfigHome()) && elevation.contains("XDG_DATA_HOME=" + Platform.xdgDataHome()), "Elevated Linux process keeps the user's XDG profile directories");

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
            check(!new Models.Settings().forceKillOtherVpn, "Force-kill other VPNs is OFF by default (experimental opt-in)");
            Models.Settings forceSettings = new Models.Settings(); forceSettings.forceKillOtherVpn = true;
            check(Models.Settings.fromPersistJson(forceSettings.toPersistJson()).forceKillOtherVpn, "Force-kill other VPNs setting survives persistence");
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
            check(Theme.BACKDROP_TOP.equals(Theme.BACKDROP_BOTTOM) && Theme.SIDEBAR_TOP.equals(Theme.SIDEBAR_BOTTOM)
                    && Theme.HERO_TOP.equals(Theme.HERO_BOTTOM) && Theme.HERO_BORDER.getAlpha() == 0
                    && Theme.GRID_LINE.getAlpha() == 0 && Theme.GLOW_ONE.getAlpha() == 0 && Theme.GLOW_TWO.getAlpha() == 0,
                "Custom palette only recolours: flat Discord backdrop/sidebar/hero and no grid, glows or hero border");
            Theme.apply("DARK");
            Models.Settings appearance = new Models.Settings(); appearance.experimentalGlass = true; appearance.backgroundImagePath = "C:\\Users\\Test\\wallpaper.webp.png";
            Models.Settings appearanceReloaded = Models.Settings.fromPersistJson(appearance.toPersistJson());
            check(appearanceReloaded.experimentalGlass && "C:\\Users\\Test\\wallpaper.webp.png".equals(appearanceReloaded.backgroundImagePath),
                    "Experimental glass and custom background path survive persistence");
            Theme.setGlass(true);
            check(Theme.isGlass() && Theme.SURFACE.getAlpha() <= 180 && Theme.SIDEBAR.getAlpha() < 150
                    && Theme.TEXT_PRIMARY.getAlpha() == 255 && Theme.OUTLINE.getAlpha() < 100,
                    "Glass mode keeps cards deeply translucent while text stays opaque");
            Theme.apply("DARK");
            check(!Theme.isGlass() && Theme.SURFACE.getAlpha() == 255,
                    "Theme reset disables glass and restores opaque surfaces");
            Store glassNoImage = new Store(tmp.resolve("glass-no-image"));
            glassNoImage.data.settings.experimentalGlass = true; glassNoImage.data.settings.backgroundImagePath = "";
            RootView glassNoImageView = new RootView(glassNoImage, new Engine(glassNoImage), false);
            glassNoImageView.reapplyTheme();
            check(glassNoImage.data.settings.experimentalGlass && Theme.isGlass(),
                    "Glass mode works without a custom picture and keeps the desktop backdrop enabled");
            String perPixelOptIn = System.getenv("ARTISHA_ALLOW_PERPIXEL_GLASS");
            boolean linuxPerPixelOptIn = perPixelOptIn != null
                    && ("1".equals(perPixelOptIn) || "true".equalsIgnoreCase(perPixelOptIn));
            check(RootView.perPixelGlassAllowed(true) == (!Platform.isLinux() || linuxPerPixelOptIn)
                            && !RootView.perPixelGlassAllowed(false),
                    "Per-pixel ARGB main window is disabled on Linux by default to avoid empty frames");
            check(RootView.glassWindowOpacity(true, false) == 0.94f
                            && RootView.glassWindowOpacity(true, true) == 1.0f
                            && RootView.glassWindowOpacity(false, false) == 1.0f,
                    "Glass fallback uses uniform opacity only when no custom backdrop is shown");
            Theme.apply("DARK");
            Store backdropStore = new Store(tmp.resolve("backdrop-image-store"));
            BufferedImage pasted = new BufferedImage(12, 8, BufferedImage.TYPE_INT_ARGB); pasted.setRGB(0, 0, 0x80FF0000);
            String savedBackdrop = BackdropImageSupport.store(backdropStore, new BackdropImageSupport.Selection(pasted, "clip.png"));
            BufferedImage storedBackdrop = javax.imageio.ImageIO.read(new java.io.File(savedBackdrop));
            check(Files.isRegularFile(Path.of(savedBackdrop)) && storedBackdrop != null && storedBackdrop.getWidth() == 12
                    && storedBackdrop.getHeight() == 8, "Pasted or dropped wallpaper is saved as a persistent PNG copy");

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
            if (Platform.isWindows()) check(Files.isRegularFile(CoreService.resource("bin").resolve("ArtishaMemProbe.exe")), "Task Manager memory probe helper is bundled");
            else check(mem.taskManagerSample && mem.processCount >= 1, "Linux /proc memory sampler reports process-tree RSS");

            // HOME subscription groups: row model, collapse rules and titles for local/untitled subs.
            Models.AppData groupedData = new Models.AppData();
            Models.Profile ga1 = makeProfile("ga-1", "vless", "alpha.example"); ga1.name = "Alpha один";
            Models.Profile ga2 = makeProfile("ga-2", "trojan", "alpha.example"); ga2.name = "Alpha два";
            Models.Profile gl1 = makeProfile("gl-1", "hysteria2", "local.example"); gl1.name = "Локальный один";
            Models.Profile gl2 = makeProfile("gl-2", "vless", "local.example"); gl2.name = "Локальный два";
            Models.Profile gu1 = makeProfile("gu-1", "vmess", "untitled.example"); gu1.name = "Без имени";
            Models.Subscription groupA = makeSubscription("group-a", "Provider Alpha", "https://alpha.example/sub/token", false, ga1, ga2);
            Models.Subscription groupLocal = makeSubscription("group-local", "", null, true, gl1, gl2);
            Models.Subscription groupUntitled = makeSubscription("group-untitled", "   ", "https://untitled.example/sub/token", false, gu1);
            groupedData.subscriptions.add(groupA); groupedData.subscriptions.add(groupLocal); groupedData.subscriptions.add(groupUntitled);
            Set<String> collapsedGroups = new HashSet<>();
            List<RootView.HomeRow> expandedRows = RootView.buildHomeRows(groupedData, collapsedGroups);
            check(expandedRows.size() == 8 && expandedRows.stream().noneMatch(row -> row.kind == RootView.HomeRow.Kind.AUTO),
                "HOME rows contain no Auto selector row and place every profile under its subscription group");
            check(expandedRows.get(0).kind == RootView.HomeRow.Kind.GROUP && expandedRows.get(0).subscription == groupA
                    && "group-a".equals(expandedRows.get(0).key)
                    && expandedRows.get(1).kind == RootView.HomeRow.Kind.SERVER && expandedRows.get(1).profile == ga1
                    && expandedRows.get(3).kind == RootView.HomeRow.Kind.GROUP && expandedRows.get(3).subscription == groupLocal
                    && expandedRows.get(4).profile == gl1,
                "HOME rows follow subscription order and profile order while all groups are expanded by default");
            check("Локальный импорт".equals(RootView.subscriptionGroupTitle(groupLocal))
                    && "Подписка без названия".equals(RootView.subscriptionGroupTitle(groupUntitled))
                    && "Provider Alpha".equals(RootView.subscriptionGroupTitle(groupA)),
                "Untitled local and remote subscriptions get sensible group titles");
            collapsedGroups.add("group-a");
            List<RootView.HomeRow> rowsAfterCollapseA = RootView.buildHomeRows(groupedData, collapsedGroups);
            check(rowsAfterCollapseA.size() == 6 && rowsAfterCollapseA.get(0).kind == RootView.HomeRow.Kind.GROUP
                    && rowsAfterCollapseA.get(0).subscription == groupA
                    && rowsAfterCollapseA.get(1).kind == RootView.HomeRow.Kind.GROUP
                    && rowsAfterCollapseA.get(1).subscription == groupLocal
                    && rowsAfterCollapseA.stream().noneMatch(row -> row.kind == RootView.HomeRow.Kind.SERVER && "group-a".equals(row.key)),
                "Collapsing a group hides only its profile rows; its header and other groups remain");
            check("1 сервер".equals(RootView.serversCountLabel(1)) && "3 сервера".equals(RootView.serversCountLabel(3))
                    && "5 серверов".equals(RootView.serversCountLabel(5)), "Group counters use correct Russian plural forms");

            // End-to-end HOME group hit-testing, collapse state, and pixel scroll math with two groups.
            Models.AppData groupViewData = new Models.AppData();
            groupViewData.settings = new Models.Settings();
            groupViewData.settings.selectedProfileId = "ga-1";
            groupViewData.settings.newYearTheme = false;
            groupViewData.subscriptions.add(groupA); groupViewData.subscriptions.add(groupLocal);
            Store groupStore = new Store(tmp.resolve("home-group-view"));
            groupStore.data = groupViewData;
            Engine groupEngine = new Engine(groupStore);
            RootView groupView = new RootView(groupStore, groupEngine, false);
            groupView.setSize(1240, 860);
            paintView(groupView);
            int expandedMax = groupView.homeServerMaxForTest();
            Rectangle groupAHeader = groupView.homeGroupHeaderBoundsForTest("group-a");
            check(expandedMax > 0 && groupView.homeAutoRowBoundsForTest() == null,
                "Expanded subscription groups render a scrollable HOME list without an Auto selector row");
            check(groupAHeader != null && groupAHeader.height == 34 && groupView.hasHotspotForTest(groupAHeader),
                "HOME paints a collapsible group header whose hitbox matches the painted row");
            check("ga-1".equals(groupStore.data.settings.selectedProfileId) && !groupStore.data.settings.autoSelectServer
                    && groupView.clickForTest(groupAHeader.x + groupAHeader.width / 2, groupAHeader.y + groupAHeader.height / 2),
                "Clicking a subscription group header is routed to the toggle hotspot");
            paintView(groupView);
            check(groupView.isSubscriptionCollapsedForTest("group-a")
                    && "ga-1".equals(groupStore.data.settings.selectedProfileId) && !groupStore.data.settings.autoSelectServer,
                "Clicking a group header collapses it without selecting a server");
            check(groupView.homeProfileRowBoundsForTest("ga-1") == null && groupView.homeProfileRowBoundsForTest("ga-2") == null
                    && groupView.homeProfileRowBoundsForTest("gl-1") != null && groupView.homeServerMaxForTest() == 0,
                "Collapsed profiles are excluded from HOME rows, hitboxes and scroll range");
            Rectangle groupAHeaderClosed = groupView.homeGroupHeaderBoundsForTest("group-a");
            check(groupAHeaderClosed != null
                    && groupView.clickForTest(groupAHeaderClosed.x + 20, groupAHeaderClosed.y + groupAHeaderClosed.height / 2),
                "The collapsed group header stays available for further clicks");
            paintView(groupView);
            check(!groupView.isSubscriptionCollapsedForTest("group-a") && groupView.homeServerMaxForTest() == expandedMax
                    && groupView.homeProfileRowBoundsForTest("ga-1") != null,
                "Reopening a group restores its profiles and the exact scroll range");
            groupView.wheelForTest(700, 650, 1); paintView(groupView);
            check(groupView.homeServerScrollForTest() == Math.min(54, expandedMax) && groupView.homeServerScrollForTest() <= groupView.homeServerMaxForTest(),
                "HOME server list scrolls in pixels within its content height");
            for (int i = 0; i < 12; i++) groupView.wheelForTest(700, 650, 1);
            paintView(groupView);
            check(groupView.homeServerScrollForTest() == expandedMax, "HOME wheel scrolling clamps at the exact maximum offset");
            for (int i = 0; i < 12; i++) groupView.wheelForTest(700, 650, -1);
            paintView(groupView);
            check(groupView.homeServerScrollForTest() == 0, "HOME wheel scrolling clamps at the top");
            groupView.wheelForTest(700, 650, 1); paintView(groupView);
            Rectangle rowWhileScrolled = groupView.homeProfileRowBoundsForTest("ga-2");
            check(groupView.homeServerScrollForTest() == Math.min(54, expandedMax) && rowWhileScrolled != null
                    && groupView.hasHotspotForTest(rowWhileScrolled) && groupView.homeGroupHeaderBoundsForTest("group-a") == null,
                "Scrolling clips the top group header and keeps visible profile hitboxes in place");
            groupView.wheelForTest(700, 650, -1); paintView(groupView);
            Rectangle headerBeforeCollapse = groupView.homeGroupHeaderBoundsForTest("group-a");
            check(headerBeforeCollapse != null && groupView.clickForTest(headerBeforeCollapse.x + 30, headerBeforeCollapse.y + headerBeforeCollapse.height / 2),
                "Scrolling back to the top restores the subscription group header hotspot");
            paintView(groupView);
            check(groupView.homeServerScrollForTest() == 0 && groupView.homeServerMaxForTest() == 0,
                "Collapsing a group clamps the scroll offset when content becomes shorter");
            Rectangle localHeader = groupView.homeGroupHeaderBoundsForTest("group-local");
            check(localHeader != null && groupView.clickForTest(localHeader.x + 30, localHeader.y + localHeader.height / 2),
                "A collapsed first group leaves the second group header clickable");
            paintView(groupView);
            check(groupView.isSubscriptionCollapsedForTest("group-local") && !groupView.isSubscriptionCollapsedForTest("group-untitled")
                    && groupView.homeProfileRowBoundsForTest("gl-1") == null && groupView.homeProfileRowBoundsForTest("gu-1") == null,
                "Local subscription groups collapse independently by id and hide all of their profiles");
            Rectangle localHeaderClosed = groupView.homeGroupHeaderBoundsForTest("group-local");
            groupView.clickForTest(localHeaderClosed.x + 30, localHeaderClosed.y + localHeaderClosed.height / 2); paintView(groupView);
            Rectangle groupAHeaderAgain = groupView.homeGroupHeaderBoundsForTest("group-a");
            check(!groupView.isSubscriptionCollapsedForTest("group-local") && groupView.homeProfileRowBoundsForTest("gl-1") != null,
                "Reopening a local group restores its profiles");
            groupView.clickForTest(groupAHeaderAgain.x + 30, groupAHeaderAgain.y + groupAHeaderAgain.height / 2); paintView(groupView);
            Rectangle ga2Row = groupView.homeProfileRowBoundsForTest("ga-2");
            check(!groupView.isSubscriptionCollapsedForTest("group-a") && ga2Row != null
                    && groupView.clickForTest(ga2Row.x + ga2Row.width / 2, ga2Row.y + ga2Row.height / 2),
                "Expanded profile rows are clickable again after reopening the group");
            paintView(groupView);
            check("ga-2".equals(groupStore.data.settings.selectedProfileId) && !groupStore.data.settings.autoSelectServer,
                "Clicking a profile row still selects that server after group toggling");

            // A completed ping that returns no delay must be distinguishable from “not measured yet”.
            groupView.setLatencyUnavailableForDemo("ga-2");
            check(groupView.isLatencyUndefinedForTest("ga-2") && !groupView.isLatencyUndefinedForTest("ga-1"),
                    "Failed ping marks only the affected server as undefined so the row can paint its red cross");
            groupView.setLatencyForDemo("ga-2", 80);
            check(!groupView.isLatencyUndefinedForTest("ga-2") && 80 == groupView.latencyForTest("ga-2"),
                    "A successful subsequent ping clears the undefined cross and restores the delay badge");

            // Context-menu targeting (right click) and persistent per-profile removal.
            Rectangle ctxGa = groupView.homeProfileRowBoundsForTest("ga-1");
            Rectangle ctxGroup = groupView.homeGroupHeaderBoundsForTest("group-a");
            check(ctxGa != null && "ga-1".equals(groupView.contextProfileIdAtForTest(ctxGa.x + ctxGa.width / 2, ctxGa.y + ctxGa.height / 2))
                    && ctxGroup != null && "group-a".equals(groupView.contextSubscriptionIdAtForTest(ctxGroup.x + ctxGroup.width / 2, ctxGroup.y + ctxGroup.height / 2)),
                    "Right-click target lookup maps HOME profile rows and subscription headers to the right objects");
            boolean removedGa2 = groupStore.removeProfile("ga-2");
            Store afterRemoveReload = new Store(tmp.resolve("home-group-view"));
            check(removedGa2 && groupStore.data.findProfile("ga-2") == null && groupStore.data.findProfile("ga-1") != null
                    && "ga-1".equals(groupStore.data.settings.selectedProfileId)
                    && afterRemoveReload.data.findProfile("ga-2") == null
                    && afterRemoveReload.data.subscriptionOf("ga-1").hiddenProfileIds.contains("ga-2")
                    && afterRemoveReload.data.subscriptionOf("ga-1").hiddenProfileIds.size() == 1,
                    "removeProfile deletes one profile, selects the next available server and persists the hidden tombstone");
            Models.Subscription reloadedSub = afterRemoveReload.data.subscriptionOf("ga-1");
            check(reloadedSub.profiles.stream().noneMatch(p -> p.id.equals("ga-2")) && Models.Subscription.fromPersistJson(reloadedSub.toPersistJson()).hiddenProfileIds.contains("ga-2"),
                    "Hidden profile IDs survive Subscription JSON serialization");

            // LOCATIONS is a complete grouped catalogue: every subscription title gets its own card,
            // independent of which profile is currently selected.
            Models.AppData locData = new Models.AppData();
            locData.settings.newYearTheme = false; locData.settings.selectedProfileId = "loc-p1";
            Models.Subscription locAkenai = makeSubscription("loc-akenai", "akenaivpn", "https://akenaivpn.example/sub/token", false, makeProfile("loc-p1", "vless", "akenai.example"));
            Models.Subscription locEmber = makeSubscription("loc-ember", "emberlorig.com", "https://emberlorig.com/sub/token", false, makeProfile("loc-p2", "vless", "ember.example"));
            Models.Subscription locFoxy = makeSubscription("loc-foxy", "foxyvpn", "https://foxyvpn.example/sub/token", false, makeProfile("loc-p3", "vless", "foxy.example"));
            locData.subscriptions.add(locAkenai); locData.subscriptions.add(locEmber); locData.subscriptions.add(locFoxy);
            Store locStore = new Store(tmp.resolve("locations-all-subscriptions")); locStore.data = locData;
            Engine locEngine = new Engine(locStore);
            RootView locView = new RootView(locStore, locEngine, false); locView.setSize(1240, 860);
            locView.setPage(RootView.Page.LOCATIONS); paintView(locView);
            boolean allLocationGroups = true;
            for (Models.Subscription locSub : locData.subscriptions) {
                Rectangle lb = locView.homeGroupHeaderBoundsForTest(locSub.id);
                allLocationGroups &= lb != null && locSub.id.equals(locView.contextSubscriptionIdAtForTest(lb.x + lb.width / 2, lb.y + lb.height / 2));
            }
            check(allLocationGroups && locView.homeProfileRowBoundsForTest("loc-p2") != null,
                    "LOCATIONS renders all three subscription groups (akenaivpn, emberlorig.com, foxyvpn), not only the selected one");
            String elevationScript = WindowsElevation.powerShellScript("C:\\Program Files\\Artisha Connect\\Artisha Connect.exe", new String[]{"--autostart"});
            check(elevationScript.contains("-Verb RunAs") && elevationScript.contains("--autostart") && ConnectionProbe.TOTAL_BUDGET_MS == 3000,
                    "Windows elevation helper preserves arguments and the health-probe budget is hard-bounded to 3 seconds");

            List<ReleaseHistory.Release> history = ReleaseHistory.load();
            check(history.size() >= 42 && history.get(0).version.equals(AppInfo.VERSION_NAME)
                    && history.get(history.size() - 1).version.equals("1.0.0")
                    && history.get(history.size() - 1).blocks.get(0).text.contains("Первая полноценная"),
                    "Release history contains every desktop version from 1.0.0 to current");
            check(!history.get(0).blocks.isEmpty() && history.get(0).blocks.stream().anyMatch(b -> b.kind == ReleaseHistory.Kind.SECTION)
                    && history.get(0).blocks.stream().anyMatch(b -> b.kind == ReleaseHistory.Kind.BULLET),
                    "Release history parses sections and bullets from changelog entries");

            // HOME update plaque: all offered phases with a manifest, exact hotspot, no hero overlap.
            Store plaqueStore = new Store(tmp.resolve("home-update-plaque"));
            Models.AppData plaqueData = Screenshots.demoData();
            plaqueData.settings.newYearTheme = false;
            plaqueStore.data = plaqueData;
            Engine plaqueEngine = new Engine(plaqueStore);
            RootView plaqueView = new RootView(plaqueStore, plaqueEngine, false);
            plaqueView.setSize(1240, 860);
            Updater plaqueUpdater = new Updater(plaqueStore);
            Updater.Manifest plaqueManifest = new Updater.Manifest();
            plaqueManifest.versionName = "1.0.25-beta"; plaqueManifest.versionCode = 26; plaqueManifest.sizeBytes = 78_363_136L;
            plaqueManifest.notes = "Плашка обновления на главной и сворачиваемые группы серверов.";
            plaqueView.setUpdater(plaqueUpdater);
            paintView(plaqueView);
            check(plaqueView.homeUpdatePlaqueBoundsForTest() == null, "HOME shows no update plaque when no update is offered");
            for (Updater.Phase phase : new Updater.Phase[]{Updater.Phase.AVAILABLE, Updater.Phase.DOWNLOADING, Updater.Phase.READY_TO_INSTALL, Updater.Phase.ERROR}) {
                long done = phase == Updater.Phase.AVAILABLE ? 0 : phase == Updater.Phase.DOWNLOADING ? 31_400_000L : plaqueManifest.sizeBytes;
                plaqueUpdater.setDemoStateForScreenshots(phase, plaqueManifest, done, plaqueManifest.sizeBytes, 4_200_000L);
                if (phase == Updater.Phase.ERROR) plaqueUpdater.setDemoErrorForScreenshots("Сервер обновлений недоступен");
                paintView(plaqueView);
                Rectangle plaqueRect = plaqueView.homeUpdatePlaqueBoundsForTest();
                check(plaqueRect != null && plaqueRect.width > 180 && plaqueRect.height > 0
                        && plaqueRect.x >= 264 && plaqueRect.y + plaqueRect.height < 112,
                    "HOME update plaque is painted for " + phase + " with a manifest, above hero/Engine/server cards");
                check(plaqueRect != null && plaqueView.hasHotspotForTest(plaqueRect),
                    "HOME update plaque hotspot exactly matches its painted bounds for " + phase);
            }
            plaqueUpdater.setDemoStateForScreenshots(Updater.Phase.ERROR, null, 0, 0, 0); paintView(plaqueView);
            check(plaqueView.homeUpdatePlaqueBoundsForTest() == null, "ERROR without a manifest shows no update plaque");
            plaqueUpdater.setDemoStateForScreenshots(Updater.Phase.CHECKING, plaqueManifest, 0, plaqueManifest.sizeBytes, 0); paintView(plaqueView);
            check(plaqueView.homeUpdatePlaqueBoundsForTest() == null && plaqueView.homeUpdateBannerBoundsForTest() == null,
                    "CHECKING hides the HOME update plaque and large banner");
            plaqueUpdater.setDemoStateForScreenshots(Updater.Phase.UP_TO_DATE, plaqueManifest, 0, plaqueManifest.sizeBytes, 0); paintView(plaqueView);
            check(plaqueView.homeUpdatePlaqueBoundsForTest() == null && plaqueView.homeUpdateBannerBoundsForTest() == null,
                    "UP_TO_DATE hides the HOME update plaque and large banner");
            plaqueUpdater.setDemoStateForScreenshots(Updater.Phase.AVAILABLE, plaqueManifest, 0, plaqueManifest.sizeBytes, 0); paintView(plaqueView);
            Rectangle offeredBanner = plaqueView.homeUpdateBannerBoundsForTest();
            check(offeredBanner != null && offeredBanner.x >= 264 && offeredBanner.y >= 112 && offeredBanner.width > 400
                    && offeredBanner.height >= 44 && plaqueView.hasHotspotForTest(offeredBanner),
                    "HOME shows a large available-update banner below the header with a working hotspot");
            Rectangle offeredPlaque = plaqueView.homeUpdatePlaqueBoundsForTest();
            check(offeredPlaque != null && plaqueView.clickForTest(offeredPlaque.x + 8, offeredPlaque.y + 10)
                    && plaqueView.page() == RootView.Page.HOME,
                "Clicking the HOME update plaque is handled and stays on HOME");
            plaqueView.setSize(1100, 740); paintView(plaqueView);
            Rectangle smallPlaque = plaqueView.homeUpdatePlaqueBoundsForTest();
            check(smallPlaque != null && smallPlaque.x >= 264 && smallPlaque.x + smallPlaque.width <= 1100 - 28
                    && smallPlaque.y + smallPlaque.height < 112,
                "HOME update plaque fits between the header text and the right-aligned status pill at the 1100 px minimum width");

            // Update dialog content: notes wrap/truncate, primary CTA per phase, disabled progress, close.
            Updater dialogUpdater = new Updater(plaqueStore);
            Updater.Manifest dialogManifest = new Updater.Manifest();
            dialogManifest.versionName = "1.0.25-beta"; dialogManifest.versionCode = 26; dialogManifest.sizeBytes = 78_363_136L;
            StringBuilder longNotes = new StringBuilder();
            for (int i = 1; i <= 30; i++) longNotes.append("Изменение номер ").append(i).append(": подробное описание обновления, которое должно переноситься по строкам.\n");
            dialogManifest.notes = longNotes.toString();
            dialogUpdater.setDemoStateForScreenshots(Updater.Phase.AVAILABLE, dialogManifest, 0, dialogManifest.sizeBytes, 0);
            int[] primaryCalls = {0};
            UpdateDialog.Panel updatePanel = new UpdateDialog.Panel(dialogUpdater, () -> primaryCalls[0]++, () -> {}, true);
            updatePanel.setSize(updatePanel.getPreferredSize());
            check(updatePanel.notesTruncatedForTest() && updatePanel.notesLinesForTest().size() <= UpdateDialog.Panel.MAX_NOTE_LINES
                    && updatePanel.notesLinesForTest().size() >= 5
                    && updatePanel.notesLinesForTest().get(updatePanel.notesLinesForTest().size() - 1).endsWith("…"),
                "Update dialog wraps manifest notes and truncates overly long notes with an ellipsis");
            dialogUpdater.setDemoStateForScreenshots(Updater.Phase.AVAILABLE, dialogManifest, 0, dialogManifest.sizeBytes, 0);
            updatePanel.stateChanged(); paintPanel(updatePanel);
            Rectangle primary = updatePanel.primaryButtonBoundsForTest();
            check(updatePanel.primaryEnabledForTest() && "Скачать и установить".equals(updatePanel.primaryLabelForTest()) && primary.width > 180,
                "Update dialog offers the primary «Скачать и установить» action for an available build");
            check(updatePanel.clickForTest(primary.x + primary.width / 2, primary.y + primary.height / 2) && primaryCalls[0] == 1,
                "Update dialog primary click triggers the updater action in AVAILABLE");
            dialogUpdater.setDemoStateForScreenshots(Updater.Phase.DOWNLOADING, dialogManifest, 31_400_000L, dialogManifest.sizeBytes, 4_200_000L);
            updatePanel.stateChanged(); paintPanel(updatePanel);
            Rectangle progressButton = updatePanel.primaryButtonBoundsForTest();
            check(!updatePanel.primaryEnabledForTest() && updatePanel.primaryLabelForTest().startsWith("Загрузка…")
                    && updatePanel.primaryLabelForTest().endsWith("%"),
                "Update dialog shows download progress and disables the primary action while DOWNLOADING");
            int callsBeforeDownloadingClick = primaryCalls[0];
            updatePanel.clickForTest(progressButton.x + 12, progressButton.y + 12);
            check(primaryCalls[0] == callsBeforeDownloadingClick, "Disabled progress button does not start a second download");
            dialogUpdater.setDemoStateForScreenshots(Updater.Phase.READY_TO_INSTALL, dialogManifest, dialogManifest.sizeBytes, dialogManifest.sizeBytes, 0);
            updatePanel.stateChanged(); paintPanel(updatePanel);
            Rectangle readyButton = updatePanel.primaryButtonBoundsForTest();
            check(updatePanel.primaryEnabledForTest() && "Скачать и установить".equals(updatePanel.primaryLabelForTest())
                    && updatePanel.clickForTest(readyButton.x + readyButton.width / 2, readyButton.y + readyButton.height / 2)
                    && primaryCalls[0] == callsBeforeDownloadingClick + 1,
                "READY update dialog re-enables the primary action for install/restart");
            dialogUpdater.setDemoStateForScreenshots(Updater.Phase.ERROR, dialogManifest, 12_000_000L, dialogManifest.sizeBytes, 0);
            dialogUpdater.setDemoErrorForScreenshots("Сервер обновлений ответил HTTP 503");
            updatePanel.stateChanged(); paintPanel(updatePanel);
            Rectangle retryButton = updatePanel.primaryButtonBoundsForTest();
            check(updatePanel.primaryEnabledForTest() && updatePanel.titleForTest().contains("Не удалось")
                    && updatePanel.clickForTest(retryButton.x + retryButton.width / 2, retryButton.y + retryButton.height / 2)
                    && primaryCalls[0] == callsBeforeDownloadingClick + 2,
                "ERROR with manifest keeps the primary action available for retry");
            boolean[] closed = {false};
            UpdateDialog.Panel closePanel = new UpdateDialog.Panel(dialogUpdater, () -> {}, () -> closed[0] = true, true);
            closePanel.setSize(closePanel.getPreferredSize()); paintPanel(closePanel);
            Rectangle secondary = closePanel.secondaryButtonBoundsForTest();
            check(closePanel.clickForTest(secondary.x + 8, secondary.y + 8) && closed[0],
                "The secondary «Позже» button closes the update dialog without starting an action");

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
            animView.setSize(1240, 860);
            paintView(animView);
            check(animView.garlandBulbCountForTest() >= 18, "New Year garland paints festive bulbs across the header gap");
            animStore.data.settings.newYearTheme = false;
            paintView(animView);
            check(animView.garlandBulbCountForTest() == 0, "Garland disappears with the New Year theme");
            animStore.data.settings.newYearTheme = true;
            animView.setPage(RootView.Page.LOGS);
            check(!animView.needsAnimationFrame(t0), "Journal page stays out of the 60 fps snow repaint loop");
            animView.setPage(RootView.Page.MORE);
            animStore.data.settings.newYearTheme = false;
            long toastAt = System.currentTimeMillis();
            animView.toast("Проверка", false);
            check(animView.needsAnimationFrame(toastAt + 1), "Toast fade-in requests animation frames");
            check(!animView.needsAnimationFrame(toastAt + 4000), "Static toast hold does not waste animation frames");
            check(animView.needsAnimationFrame(toastAt + 4400), "Toast fade-out requests animation frames");
            check(!animView.needsAnimationFrame(toastAt + 4600), "Expired toast requests no more animation frames");

            Store journalStore = new Store(tmp.resolve("journal-layout"));
            journalStore.data = Screenshots.demoData();
            RootView journalView = new RootView(journalStore, new Engine(journalStore), false);
            journalView.setPage(RootView.Page.LOGS);
            journalView.setSize(1240, 860);
            for (int i = 0; i < 80; i++) journalStore.addLog(1, "Событие журнала " + i + " · длинное описание для проверки кэширования строк и быстрой прокрутки");
            paintView(journalView);
            Rectangle clearLog = journalView.logHeaderButtonBoundsForTest(0);
            Rectangle copyLog = journalView.logHeaderButtonBoundsForTest(1);
            Rectangle sendLog = journalView.logHeaderButtonBoundsForTest(2);
            check(clearLog != null && copyLog != null && sendLog != null
                    && clearLog.y == copyLog.y && copyLog.y == sendLog.y
                    && sendLog.x + sendLog.width + 10 <= copyLog.x
                    && copyLog.x + copyLog.width + 10 <= clearLog.x,
                    "Journal buttons are aligned and separated by a visible gap");
            int buildsBefore = journalView.logRenderBuildsForTest();
            paintView(journalView);
            check(buildsBefore == 1 && journalView.logRenderBuildsForTest() == buildsBefore,
                    "Journal caches wrapped/redacted rows between paints");

            // Offscreen rendering smoke test for every page
            Path shots = tmp.resolve("shots");
            Screenshots.render(shots);
            check(Files.isRegularFile(shots.resolve("01-home-connected.png")) && Files.size(shots.resolve("01-home-connected.png")) > 20_000
                    && Files.isRegularFile(shots.resolve("33-history.png")) && Files.size(shots.resolve("33-history.png")) > 20_000, "All desktop pages render offscreen");
            check(Files.isRegularFile(shots.resolve("11-update-downloading.png")) && Files.size(shots.resolve("11-update-downloading.png")) > 20_000
                && Files.isRegularFile(shots.resolve("12-update-ready.png")), "Update download/ready status bar renders");
            check(Files.isRegularFile(shots.resolve("20-home-update-available.png")) && Files.size(shots.resolve("20-home-update-available.png")) > 20_000
                    && Files.isRegularFile(shots.resolve("21-home-update-downloading.png"))
                    && Files.isRegularFile(shots.resolve("22-home-update-ready.png"))
                    && Files.isRegularFile(shots.resolve("23-home-update-error.png"))
                    && Files.isRegularFile(shots.resolve("24-update-dialog-available.png"))
                    && Files.isRegularFile(shots.resolve("25-update-dialog-downloading.png"))
                    && Files.isRegularFile(shots.resolve("26-update-dialog-ready.png"))
                    && Files.isRegularFile(shots.resolve("27-update-dialog-error.png")),
                "HOME update plaque and OTA dialog previews render in every offered state");
            check(Files.isRegularFile(shots.resolve("13-default-dark-home.png")) && Files.size(shots.resolve("13-default-dark-home.png")) > 20_000
                && Files.isRegularFile(shots.resolve("15-default-light-home.png")) && Files.isRegularFile(shots.resolve("16-default-light-more.png"))
                && Files.isRegularFile(shots.resolve("29-experiments-default-dark.png"))
                && Files.isRegularFile(shots.resolve("30-experiments-default-light.png"))
                && Files.isRegularFile(shots.resolve("31-custom-palette-home.png"))
                && Files.isRegularFile(shots.resolve("32-custom-palette-experiments.png")),
                "Default dark/light and custom palette previews plus Experiments render");
            Store layoutStore = new Store(tmp.resolve("home-layout"));
            layoutStore.data = Screenshots.demoData();
            layoutStore.data.settings.newYearTheme = false;
            Engine layoutEngine = new Engine(layoutStore);
            RootView layoutView = new RootView(layoutStore, layoutEngine, false);
            layoutView.setSize(1240, 860);
            long layoutNow = System.currentTimeMillis();
            layoutEngine.setDemoState(Engine.Phase.CONNECTED, "demo-vless", layoutNow, 0, 0, 0, 0);
            paintView(layoutView);
            Rectangle headerStatus = layoutView.headerStatusBoundsForTest();
            check(headerStatus != null && headerStatus.x + headerStatus.width == 1240 - 28 && headerStatus.y >= 38
                    && layoutView.headerStatusLabelForTest().contains("VLESS")
                    && "Подключено · VLESS".equals(layoutView.sidebarStatusTitleForTest()),
                "ONLINE pill is right-aligned to the 28px content margin below window controls and names the active protocol");
            Rectangle betaBounds = layoutView.betaBadgeBoundsForTest();
            check(betaBounds != null && betaBounds.getCenterY() >= 61,
                "Sidebar Beta badge is lowered below the Artisha Connect wordmark");
            layoutEngine.setDemoState(Engine.Phase.CONNECTED, "demo-hy2", layoutNow, 0, 0, 0, 0);
            paintView(layoutView);
            check(layoutView.headerStatusLabelForTest().contains("Hysteria2")
                    && "Подключено · Hysteria2".equals(layoutView.sidebarStatusTitleForTest()),
                "Status protocol name follows the actual connected profile (VLESS → Hysteria2)");
            layoutView.setSize(1100, 740);
            paintView(layoutView);
            Rectangle narrowHeaderStatus = layoutView.headerStatusBoundsForTest();
            check(narrowHeaderStatus != null && narrowHeaderStatus.x + narrowHeaderStatus.width == 1100 - 28
                    && narrowHeaderStatus.x >= 264,
                "Right-aligned ONLINE pill stays within the minimum-width layout");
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

    private static void paintView(RootView view) {
        BufferedImage image = new BufferedImage(Math.max(1, view.getWidth()), Math.max(1, view.getHeight()), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try { view.paint(g); } finally { g.dispose(); }
    }

    private static void paintPanel(UpdateDialog.Panel panel) {
        BufferedImage image = new BufferedImage(Math.max(1, panel.getWidth()), Math.max(1, panel.getHeight()), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try { panel.paint(g); } finally { g.dispose(); }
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
