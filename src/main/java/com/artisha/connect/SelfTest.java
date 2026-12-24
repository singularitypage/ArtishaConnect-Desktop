package com.artisha.connect;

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

            // Offscreen rendering smoke test for every page
            Path shots = tmp.resolve("shots");
            Screenshots.render(shots);
            check(Files.isRegularFile(shots.resolve("01-home-connected.png")) && Files.size(shots.resolve("01-home-connected.png")) > 20_000, "All desktop pages render offscreen");
            check(Files.isRegularFile(shots.resolve("11-update-downloading.png")) && Files.size(shots.resolve("11-update-downloading.png")) > 20_000
                && Files.isRegularFile(shots.resolve("12-update-ready.png")), "Update download/ready status bar renders");
            check(Files.isRegularFile(shots.resolve("13-discord-home.png")) && Files.size(shots.resolve("13-discord-home.png")) > 20_000
                && Files.isRegularFile(shots.resolve("15-discord-light-home.png")) && Files.isRegularFile(shots.resolve("17-classic-light-home.png")),
                "Discord dark/light and classic light themes render");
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
}
