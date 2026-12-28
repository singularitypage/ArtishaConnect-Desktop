package com.artisha.connect;

import com.artisha.vpn.rust.RustCore;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Windows-side facade over the shared Rust core and bundled resources. */
public final class CoreService {
    private static boolean loaded;
    private static String loadError = "";
    private static Path home;

    private CoreService() {}

    public static synchronized boolean init() {
        if (loaded) return true;
        try {
            home = detectHome();
        Path dll = home.resolve("native").resolve(Platform.isWindows() ? "artisha_core.dll" : "libartisha_core.so");
            if (!Files.isRegularFile(dll)) throw new IllegalStateException("Не найден Rust-модуль: " + dll);
            System.load(dll.toAbsolutePath().toString());
            // Force a JNI call to make sure all symbols resolve.
            RustCore.nativeVersion();
            loaded = true;
        } catch (Throwable t) {
            loadError = t.toString();
            loaded = false;
        }
        return loaded;
    }

    public static String loadError() { return loadError; }

    public static Path detectHome() {
        String prop = System.getProperty("artisha.home", "").trim();
        if (!prop.isEmpty()) return Paths.get(prop).toAbsolutePath().normalize();
        try {
            Path cs = Paths.get(CoreService.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath();
            Path dir = Files.isDirectory(cs) ? cs : cs.getParent();
            List<Path> candidates = new ArrayList<>();
            if (dir != null) {
                candidates.add(dir.resolve("resources"));
                if (dir.getParent() != null) candidates.add(dir.getParent().resolve("resources"));
            }
            candidates.add(Paths.get("resources").toAbsolutePath());
            candidates.add(Paths.get("build", "app", "resources").toAbsolutePath());
            for (Path c : candidates) if (Files.isDirectory(c)) return c.normalize();
        } catch (Exception ignored) {}
        return Paths.get("resources").toAbsolutePath().normalize();
    }

    public static Path home() {
        if (home == null) home = detectHome();
        return home;
    }

    public static Path resource(String relative) { return home().resolve(relative); }
    public static Path rulesDir() { return resource("rules"); }
    public static Path singBoxExe() { return resource("bin").resolve(Platform.isWindows() ? "sing-box.exe" : "sing-box"); }
    public static String singBoxVersion() { return "1.14.10"; }
    public static String rustVersion() {
        if (init() && loaded) {
            try { return RustCore.nativeVersion() + " · Rust JNI"; } catch (Throwable ignored) {}
        }
        return "ArtishaCore недоступен";
    }

    /** Enables the native Windows blur behind the window; unsupported platforms return false. */
    public static boolean setBackdropBlur(String title, boolean enabled) {
        if (!init() || !loaded) return false;
        try { return RustCore.nativeSetBackdropBlur(title == null ? "" : title, enabled); }
        catch (Throwable ignored) { return false; }
    }

    /** Shared Rust provenance rules; null means the Java fallback should be used. */
    public static String configOrigin(String profileServer, String subscriptionUrl, boolean localImport) {
        if (!init()) return null;
        try {
            return RustCore.nativeConfigOrigin(profileServer == null ? "" : profileServer,
                    subscriptionUrl == null ? "" : subscriptionUrl, localImport);
        } catch (Throwable ignored) { return null; }
    }

    /** Shared Rust label formatting with pasted-URL sanitization; null keeps the Java fallback. */
    public static String subscriptionLabel(String title, String subscriptionUrl, boolean localImport) {
        if (!init()) return null;
        try {
            return RustCore.nativeSubscriptionLabel(title == null ? "" : title,
                    subscriptionUrl == null ? "" : subscriptionUrl, localImport);
        } catch (Throwable ignored) { return null; }
    }

    public static List<Models.Profile> parseText(String input, String sourceId) {
        if (!init()) throw new IllegalArgumentException("Rust-ядро недоступно: " + loadError);
        String responseText = RustCore.nativeParseText(input, sourceId);
        Map<String, Object> response;
        try { response = Json.object(Json.parse(responseText)); }
        catch (Exception e) { throw new IllegalArgumentException("Некорректный ответ Rust-ядра"); }
        if (!Json.bool(response.get("ok"))) {
            List<Models.Profile> thirdParty = ThirdPartySubscriptions.tryParse(input, sourceId);
            if (!thirdParty.isEmpty()) return thirdParty;
            throw new IllegalArgumentException(Json.str(response.get("error")).isEmpty() ? "Формат не распознан" : Json.str(response.get("error")));
        }
        List<Models.Profile> result = new ArrayList<>();
        for (Object item : Json.array(response.get("profiles"))) result.add(Models.Profile.fromJson(Json.object(item)));
        if (result.isEmpty()) {
            List<Models.Profile> thirdParty = ThirdPartySubscriptions.tryParse(input, sourceId);
            if (!thirdParty.isEmpty()) return thirdParty;
            throw new IllegalArgumentException("В подписке не найдено поддерживаемых профилей");
        }
        return result;
    }

    /** Builds a complete sing-box config for desktop mixed-local-proxy mode using Rust ConfigBuilder. */
    public static String buildEngineConfig(Models.Profile selected, List<Models.Profile> all, Models.Settings settings, int mixedPort, int clashPort) {
        if (!init()) throw new IllegalStateException("Rust-ядро недоступно: " + loadError);
        Set<String> ids = new LinkedHashSet<>();
        List<Object> profiles = new ArrayList<>();
        List<Models.Profile> ordered = new ArrayList<>();
        for (Models.Profile p : all) if (ids.add(p.id)) ordered.add(p);
        if (ids.add(selected.id)) ordered.add(selected);
        for (Models.Profile p : ordered) profiles.add(p.toRustJson());
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("routingMode", "GLOBAL".equals(settings.routingMode) ? "GLOBAL" : "SMART");
        s.put("bypassRu", settings.bypassRu);
        s.put("blockAds", settings.blockAds);
        s.put("autoSelectServer", settings.autoSelectServer);
        s.put("killSwitch", settings.killSwitch);
        s.put("showMemoryUsage", settings.showMemoryUsage);
        String responseText = RustCore.nativeBuildConfig(selected.id, Json.compact(profiles), Json.compact(s), rulesDir().toAbsolutePath().toString());
        Map<String, Object> response;
        try { response = Json.object(Json.parse(responseText)); } catch (Exception e) { throw new IllegalStateException("Rust вернул некорректный JSON конфигурации"); }
        if (!Json.bool(response.get("ok"))) throw new IllegalStateException(Json.str(response.get("error")));
        String rawConfig = Json.str(response.get("config"));
        Map<String, Object> config = Json.object(Json.parse(rawConfig));

        // Desktop uses local mixed HTTP/SOCKS inbound instead of Android's VpnService TUN.
        List<Object> inbounds = new ArrayList<>();
        Map<String, Object> mixed = new LinkedHashMap<>();
        mixed.put("type", "mixed");
        mixed.put("tag", "mixed-in");
        mixed.put("listen", "127.0.0.1");
        mixed.put("listen_port", (long) mixedPort);
        mixed.put("set_system_proxy", false);
        inbounds.add(mixed);
        config.put("inbounds", inbounds);

        Map<String, Object> api = new LinkedHashMap<>();
        api.put("external_controller", "127.0.0.1:" + clashPort);
        api.put("secret", "artisha-desktop");
        Map<String, Object> experimental = new LinkedHashMap<>();
        experimental.put("clash_api", api);
        config.put("experimental", experimental);
        Map<String, Object> log = Json.object(config.get("log"));
        log.put("level", "info");
        log.put("timestamp", true);
        config.put("log", log);
        ensureUdpPacketEncoding(config);
        applyProcessRules(config, settings);
        applySiteRules(config, settings);
        return Json.pretty(config);
    }

    /** Builds a full TUN (VPN adapter) config using the Rust ConfigBuilder output unchanged. */
    public static String buildTunConfig(Models.Profile selected, List<Models.Profile> all, Models.Settings settings, int clashPort) {
        if (!init()) throw new IllegalStateException("Rust-ядро недоступно: " + loadError);
        List<Object> profiles = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        for (Models.Profile p : all) if (ids.add(p.id)) profiles.add(p.toRustJson());
        if (ids.add(selected.id)) profiles.add(selected.toRustJson());
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("routingMode", "GLOBAL".equals(settings.routingMode) ? "GLOBAL" : "SMART");
        s.put("bypassRu", settings.bypassRu);
        s.put("blockAds", settings.blockAds);
        s.put("autoSelectServer", settings.autoSelectServer);
        String responseText = RustCore.nativeBuildConfig(selected.id, Json.compact(profiles), Json.compact(s), rulesDir().toAbsolutePath().toString());
        Map<String, Object> response = Json.object(Json.parse(responseText));
        if (!Json.bool(response.get("ok"))) throw new IllegalStateException(Json.str(response.get("error")));
        Map<String, Object> config = Json.object(Json.parse(Json.str(response.get("config"))));
        Map<String, Object> api = new LinkedHashMap<>();
        api.put("external_controller", "127.0.0.1:" + clashPort);
        api.put("secret", "artisha-desktop");
        Map<String, Object> experimental = new LinkedHashMap<>();
        experimental.put("clash_api", api);
        config.put("experimental", experimental);
        Map<String, Object> log = Json.object(config.get("log"));
        log.put("level", "info"); log.put("timestamp", true); config.put("log", log);
        // Android's 9000-byte Wintun-style MTU is too optimistic for Windows PPPoE/LTE paths and
        // large UDP audio/screen-share packets. 1400 keeps WebRTC/UDP and QUIC comfortably below
        // fragmentation thresholds while leaving TCP tuning to the stack.
        for (Object inboundValue : Json.array(config.get("inbounds"))) {
            Map<String, Object> inbound = Json.object(inboundValue);
            if ("tun".equalsIgnoreCase(Json.str(inbound.get("type")))) {
                inbound.put("mtu", 1400L);
                // Windows: the gVisor UDP path in "mixed" can stall WebRTC/Discord RTC sessions.
                // sing-box recommends the native system stack for Windows; it also gets
                // endpoint-independent UDP NAT by default in 1.14.
                inbound.put("stack", "system");
                // Use a distinctive Artisha subnet and interface name so another sing-box/Wintun
                // client (Throne defaults to 172.19.0.1/tun0) cannot collide with this interface.
                inbound.put("interface_name", NetworkGuard.OWN_TUN_NAME);
                inbound.put("address", List.of("172.30.0.1/30", "fd72:6973:6861:1::1/126"));
            }
        }
        ensureUdpPacketEncoding(config);
        applyProcessRules(config, settings);
        applySiteRules(config, settings);
        restrictTunToIpv4(config);
        return Json.pretty(config);
    }

    /**
     * Windows system TUN stack has a broken IPv6 path in sing-box 1.14: DNS via the tunnel returns
     * AAAA records, but TLS/TCP over the TUN's IPv6 address stalls, leaving browsers with text-only
     * pages (CSS from CDN domains fail) and Telegram without videos. IPv4 through TUN works. Make
     * DNS return A records only and actively reject IPv6 traffic after DNS hijacking, so Happy
     * Eyeballs falls back to the working IPv4 path immediately instead of leaking IPv6 outside TUN.
     */
    private static void restrictTunToIpv4(Map<String, Object> config) {
        Map<String, Object> dns = Json.object(config.get("dns"));
        dns.put("strategy", "ipv4_only");
        config.put("dns", dns);
        Map<String, Object> route = Json.object(config.get("route"));
        List<Object> rules = new ArrayList<>(Json.array(route.get("rules")));
        int insertAt = 0;
        for (int i = 0; i < rules.size(); i++) {
            Map<String, Object> rule = Json.object(rules.get(i));
            if ("hijack-dns".equalsIgnoreCase(Json.str(rule.get("action")))) { insertAt = i + 1; break; }
        }
        Map<String, Object> rejectIpv6 = new LinkedHashMap<>();
        rejectIpv6.put("action", "reject");
        rejectIpv6.put("ip_cidr", List.of("::/0"));
        rules.add(insertAt, rejectIpv6);
        route.put("rules", rules);
        config.put("route", route);
    }

    /**
     * VMess share links (and VMess outbounds imported from Xray JSON) do not carry
     * packet_encoding. In sing-box its default is "disabled", so every UDP flow — including
     * Discord RTC/voice and QUIC — is silently dropped even in TUN mode. Xray servers and the
     * VLESS path already use XUDP; enable it for VMess/VLESS when the profile did not specify
     * an encoding, without overriding an explicit profile choice.
     */
    private static void ensureUdpPacketEncoding(Map<String, Object> config) {
        Object raw = config.get("outbounds");
        if (!(raw instanceof List<?>)) return;
        for (Object item : (List<?>) raw) {
            if (!(item instanceof Map<?, ?>)) continue;
            Map<String, Object> outbound = Json.object(item);
            String type = Json.str(outbound.get("type")).toLowerCase(java.util.Locale.ROOT);
            if (!type.equals("vless") && !type.equals("vmess")) continue;
            Object current = outbound.get("packet_encoding");
            if (current instanceof String && !((String) current).trim().isEmpty()) continue;
            outbound.put("packet_encoding", "xudp");
        }
    }

    /** Per-process rules are inserted before generic sniff/DNS/geo rules so they take priority. */
    private static void applyProcessRules(Map<String, Object> config, Models.Settings settings) {
        if (settings.processRules == null || settings.processRules.isEmpty()) return;
        Map<String, Object> route = Json.object(config.get("route"));
        List<Object> oldRules = new ArrayList<>(Json.array(route.get("rules")));
        List<Object> newRules = new ArrayList<>();
        for (Map.Entry<String, String> e : settings.processRules.entrySet()) {
            String name = e.getKey() == null ? "" : e.getKey().trim();
            String action = e.getValue();
            if (name.isEmpty() || (!"direct".equals(action) && !"proxy".equals(action))) continue;
            List<Object> names = new ArrayList<>();
            names.add(name);
            Map<String, Object> rule = new LinkedHashMap<>();
            rule.put("process_name", names);
            rule.put("action", "route");
            rule.put("outbound", "direct".equals(action) ? "direct" : "proxy");
            newRules.add(rule);
        }
        newRules.addAll(oldRules);
        route.put("rules", newRules);
        config.put("route", route);
    }

    /**
     * Manual site/domain decisions are inserted above process rules and generated routing rules.
     * Plain sites become domain-suffix rules (the domain and its subdomains); IP literals become
     * single-address CIDR rules. Both direct and proxy actions are explicit route outbounds.
     */
    private static void applySiteRules(Map<String, Object> config, Models.Settings settings) {
        if (settings.siteRules == null || settings.siteRules.isEmpty()) return;
        Map<String, Object> route = Json.object(config.get("route"));
        List<Object> oldRules = new ArrayList<>(Json.array(route.get("rules")));
        List<Object> newRules = new ArrayList<>();
        for (Map.Entry<String, String> e : settings.siteRules.entrySet()) {
            String site = SiteRules.normalizeSite(e.getKey());
            String action = e.getValue();
            if (site.isEmpty() || (!"direct".equals(action) && !"proxy".equals(action))) continue;
            Map<String, Object> rule = new LinkedHashMap<>();
            if (SiteRules.isIpLiteral(site)) rule.put("ip_cidr", List.of(SiteRules.cidr(site)));
            else rule.put("domain_suffix", List.of(site));
            rule.put("action", "route");
            rule.put("outbound", "direct".equals(action) ? "direct" : "proxy");
            newRules.add(rule);
        }
        if (newRules.isEmpty()) return;
        newRules.addAll(oldRules);
        route.put("rules", newRules);
        config.put("route", route);
    }

    public static Models.RemoteMeta parseRemoteMetadata(String userinfo, String updateInterval) {
        Models.RemoteMeta meta = new Models.RemoteMeta();
        if (!init()) return meta;
        try {
            Map<String, Object> v = Json.object(Json.parse(RustCore.nativeParseRemoteMetadata(userinfo == null ? "" : userinfo, updateInterval == null ? "" : updateInterval)));
            meta.usedBytes = Json.lng(v.get("usedBytes"));
            meta.totalBytes = Json.lng(v.get("totalBytes"));
            meta.expiresAt = Json.lng(v.get("expiresAt"));
            meta.updateIntervalHours = Json.integer(v.get("updateIntervalHours"));
        } catch (Exception ignored) {}
        return meta;
    }

    public static String redact(String message) {
        if (message == null) return "";
        if (init()) {
            try { return RustCore.nativeRedactLog(message); } catch (Throwable ignored) {}
        }
        return message.replaceAll("(?i)(password|uuid|token|secret)(\\s*[=:]\\s*)[^\\s,;]+", "$1$2••••");
    }

    public static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x & 0xff));
            return b.toString();
        } catch (Exception e) { return ""; }
    }

    public static String sha256File(Path file) {
        try {
            if (init()) {
                String v = RustCore.nativeSha256File(file.toAbsolutePath().toString());
                if (v != null && v.length() == 64) return v;
            }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(Files.readAllBytes(file));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x & 0xff));
            return b.toString();
        } catch (Exception e) { return ""; }
    }

    public static String suggestTitle(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null || host.isEmpty() ? "Моя подписка" : host;
        } catch (Exception e) { return "Моя подписка"; }
    }
}
