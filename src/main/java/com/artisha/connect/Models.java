package com.artisha.connect;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Domain models shared by the desktop backend, persistence and Swing UI. */
public final class Models {
    private Models() {}

    public static final class Profile {
        public String id = "";
        public String name = "";
        public String type = "";
        public String server = "";
        public int port;
        public String subscriptionId = "";
        public Map<String, Object> outbound = new LinkedHashMap<>();

        public Profile copy() {
            Profile p = new Profile();
            p.id = id; p.name = name; p.type = type; p.server = server; p.port = port;
            p.subscriptionId = subscriptionId; p.outbound = Json.object(Json.parse(Json.compact(outbound)));
            return p;
        }

        public boolean isWireGuard() { return "wireguard".equalsIgnoreCase(type); }

        public String protocolLabel() {
            switch (type.toLowerCase()) {
                case "vless": return "VLESS";
                case "vmess": return "VMess";
                case "trojan": return "Trojan";
                case "hysteria2": return "Hysteria2";
                case "hysteria": return "Hysteria";
                case "tuic": return "TUIC";
                case "shadowsocks": return "Shadowsocks";
                case "anytls": return "AnyTLS";
                case "wireguard": return "WireGuard";
                case "socks": return "SOCKS";
                case "http": return "HTTP";
                case "ssh": return "SSH";
                default: return type.isEmpty() ? "PROXY" : type.substring(0, 1).toUpperCase() + type.substring(1);
            }
        }

        public String protocolShort() {
            switch (type.toLowerCase()) {
                case "vless": return "VLESS";
                case "vmess": return "VMESS";
                case "trojan": return "TROJ";
                case "hysteria2": return "HY2";
                case "hysteria": return "HY";
                case "tuic": return "TUIC";
                case "shadowsocks": return "SS";
                case "anytls": return "ANY";
                case "wireguard": return "WG";
                case "socks": return "SOCKS";
                case "http": return "HTTP";
                case "ssh": return "SSH";
                default: return type.toUpperCase();
            }
        }

        public String securityLabel() {
            Map<String, Object> tls = Json.object(outbound.get("tls"));
            if (!Json.bool(tls.get("enabled"))) return "";
            Map<String, Object> reality = Json.object(tls.get("reality"));
            return Json.bool(reality.get("enabled")) ? "Reality" : "TLS";
        }

        public boolean isQuic() {
            return type.equalsIgnoreCase("hysteria2") || type.equalsIgnoreCase("hysteria") || type.equalsIgnoreCase("tuic");
        }

        public String subtitle() {
            if (isWireGuard()) return "WireGuard · UDP " + port;
            if (isQuic()) return "QUIC · UDP " + port;
            String sec = securityLabel();
            if (!sec.isEmpty()) return sec + " · TCP " + port;
            return "TCP " + port;
        }

        public String hostLine() {
            String serverPart = server.isEmpty() ? "сервер не указан" : server;
            return serverPart + " · " + protocolLabel();
        }

        public static Profile fromJson(Map<String, Object> map) {
            Profile p = new Profile();
            p.id = Json.str(map.get("id"));
            p.name = Json.str(map.get("name"));
            p.type = Json.str(map.get("type"));
            p.server = Json.str(map.get("server"));
            p.port = Json.integer(map.get("port"));
            p.subscriptionId = Json.str(map.get("subscriptionId"));
            p.outbound = Json.object(map.get("outbound"));
            return p;
        }

        public Map<String, Object> toPersistJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id); m.put("name", name); m.put("type", type); m.put("server", server);
            m.put("port", port); m.put("subscriptionId", subscriptionId); m.put("outbound", outbound);
            return m;
        }

        public Map<String, Object> toRustJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id); m.put("name", name); m.put("type", type); m.put("server", server);
            m.put("port", port); m.put("subscriptionId", subscriptionId); m.put("outbound", outbound);
            return m;
        }
    }

    public static final class RemoteMeta {
        public long usedBytes;
        public long totalBytes;
        public long expiresAt;
        public int updateIntervalHours = 24;
    }

    public static final class Subscription {
        public String id = "";
        public String title = "";
        public String url; // null for local imports
        public long updatedAt;
        public boolean local;
        public List<Profile> profiles = new ArrayList<>();
        /** Stable IDs explicitly removed by the user; a subscription refresh must not resurrect them. */
        public List<String> hiddenProfileIds = new ArrayList<>();
        public long usedBytes;
        public long totalBytes;
        public long expiresAt;
        public int updateIntervalHours = 24;

        public Map<String, Object> toPersistJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id); m.put("title", title); m.put("url", url); m.put("updatedAt", updatedAt);
            m.put("isLocal", local); m.put("usedBytes", usedBytes); m.put("totalBytes", totalBytes);
            m.put("expiresAt", expiresAt); m.put("updateIntervalHours", updateIntervalHours);
            m.put("hiddenProfileIds", new ArrayList<String>(hiddenProfileIds));
            List<Object> ps = new ArrayList<>();
            for (Profile p : profiles) ps.add(p.toPersistJson());
            m.put("profiles", ps);
            return m;
        }

        public static Subscription fromPersistJson(Map<String, Object> m) {
            Subscription s = new Subscription();
            s.id = Json.str(m.get("id")); s.title = Json.str(m.get("title"));
            s.url = m.get("url") instanceof String ? (String) m.get("url") : null;
            s.updatedAt = Json.lng(m.get("updatedAt")); s.local = Json.bool(m.get("isLocal"));
            s.usedBytes = Json.lng(m.get("usedBytes")); s.totalBytes = Json.lng(m.get("totalBytes"));
            s.expiresAt = Json.lng(m.get("expiresAt"));
            s.updateIntervalHours = m.containsKey("updateIntervalHours") ? Json.integer(m.get("updateIntervalHours")) : (s.local ? 0 : 24);
            for (Object o : Json.array(m.get("hiddenProfileIds"))) {
                String hiddenId = Json.str(o);
                if (!hiddenId.isEmpty() && !s.hiddenProfileIds.contains(hiddenId)) s.hiddenProfileIds.add(hiddenId);
            }
            for (Object o : Json.array(m.get("profiles"))) s.profiles.add(Profile.fromJson(Json.object(o)));
            return s;
        }
    }

    public static final class Settings {
        public String selectedProfileId = "";
        public String routingMode = "SMART"; // SMART or GLOBAL
        public boolean bypassRu = true;
        public boolean blockAds = false;
        public boolean autoConnect = false;
        public boolean autoStart = false;
        public boolean autoSelectServer = false;
        public boolean killSwitch = false;
        public boolean showMemoryUsage = false;
        public String connectionMode = "PROXY"; // PROXY (system proxy) or TUN (full VPN adapter)
        public Map<String, String> processRules = new LinkedHashMap<>(); // exe name (lowercase) -> direct | proxy
        public Map<String, String> siteRules = new LinkedHashMap<>(); // domain suffix / IP -> direct | proxy
        public String themeMode = "DARK";
        public boolean newYearTheme = true;
        public boolean showPacketLoss = false;
        public boolean pingWithoutVpn = true;
        public boolean pauseZapret = false;
        public boolean forceKillOtherVpn = false; // experimental opt-in: close conflicting VPN/TUN clients on connect
        public boolean paletteEnabled = false;
        public boolean experimentalGlass = false;
        public String backgroundImagePath = "";
        public String accentColor = "#2D9BFF";
        public String backgroundColor = "#0B1D2F";

        public Map<String, Object> toPersistJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("selectedProfileId", selectedProfileId.isEmpty() ? null : selectedProfileId);
            m.put("routingMode", routingMode); m.put("bypassRu", bypassRu); m.put("blockAds", blockAds);
            m.put("autoConnect", autoConnect); m.put("autoSelectServer", autoSelectServer);
            m.put("autoStart", autoStart);
            m.put("killSwitch", killSwitch); m.put("showMemoryUsage", showMemoryUsage); m.put("themeMode", themeMode);
            m.put("newYearTheme", newYearTheme);
            m.put("showPacketLoss", showPacketLoss);
            m.put("pingWithoutVpn", pingWithoutVpn);
            m.put("pauseZapret", pauseZapret);
            m.put("forceKillOtherVpn", forceKillOtherVpn);
            m.put("paletteEnabled", paletteEnabled);
            m.put("experimentalGlass", experimentalGlass);
            m.put("backgroundImagePath", backgroundImagePath == null ? "" : backgroundImagePath);
            m.put("accentColor", accentColor);
            m.put("backgroundColor", backgroundColor);
            m.put("connectionMode", connectionMode);
            m.put("processRules", new LinkedHashMap<String, Object>(processRules));
            m.put("siteRules", new LinkedHashMap<String, Object>(siteRules));
            return m;
        }

        public static Settings fromPersistJson(Map<String, Object> m) {
            Settings s = new Settings();
            s.selectedProfileId = m.get("selectedProfileId") instanceof String ? Json.str(m.get("selectedProfileId")) : "";
            String rm = Json.str(m.get("routingMode"));
            if ("GLOBAL".equals(rm)) s.routingMode = "GLOBAL";
            s.bypassRu = !m.containsKey("bypassRu") || Json.bool(m.get("bypassRu"));
            s.blockAds = Json.bool(m.get("blockAds"));
            s.autoConnect = Json.bool(m.get("autoConnect"));
            s.autoStart = Json.bool(m.get("autoStart"));
            s.autoSelectServer = Json.bool(m.get("autoSelectServer"));
            s.killSwitch = Json.bool(m.get("killSwitch"));
            s.showMemoryUsage = Json.bool(m.get("showMemoryUsage"));
            String cm = Json.str(m.get("connectionMode"));
            s.connectionMode = "TUN".equalsIgnoreCase(cm) ? "TUN" : "PROXY";
            Map<String, Object> rules = Json.object(m.get("processRules"));
            for (Map.Entry<String, Object> e : rules.entrySet()) {
                String action = Json.str(e.getValue());
                if ("direct".equals(action) || "proxy".equals(action)) s.processRules.put(e.getKey().toLowerCase(java.util.Locale.US), action);
            }
            Map<String, Object> siteRules = Json.object(m.get("siteRules"));
            for (Map.Entry<String, Object> e : siteRules.entrySet()) {
                String action = Json.str(e.getValue());
                String site = SiteRules.normalizeSite(e.getKey());
                if (!site.isEmpty() && ("direct".equals(action) || "proxy".equals(action))) s.siteRules.put(site, action);
            }
            String tm = Json.str(m.get("themeMode")); if (!tm.isEmpty()) s.themeMode = tm;
            s.newYearTheme = !m.containsKey("newYearTheme") || Json.bool(m.get("newYearTheme"));
            s.showPacketLoss = Json.bool(m.get("showPacketLoss"));
            s.pingWithoutVpn = !m.containsKey("pingWithoutVpn") || Json.bool(m.get("pingWithoutVpn"));
            s.pauseZapret = Json.bool(m.get("pauseZapret"));
            s.forceKillOtherVpn = Json.bool(m.get("forceKillOtherVpn"));
            s.paletteEnabled = Json.bool(m.get("paletteEnabled"));
            s.experimentalGlass = Json.bool(m.get("experimentalGlass"));
            s.backgroundImagePath = m.get("backgroundImagePath") instanceof String ? Json.str(m.get("backgroundImagePath")) : "";
            String ac = Json.str(m.get("accentColor")); if (ac.matches("^#[0-9a-fA-F]{6}$")) s.accentColor = ac;
            String bc = Json.str(m.get("backgroundColor")); if (bc.matches("^#[0-9a-fA-F]{6}$")) s.backgroundColor = bc;
            return s;
        }
    }

    public static final class AppData {
        public Settings settings = new Settings();
        public List<Subscription> subscriptions = new ArrayList<>();

        public Profile findProfile(String id) {
            if (id == null) return null;
            for (Subscription s : subscriptions) for (Profile p : s.profiles) if (id.equals(p.id)) return p;
            return null;
        }

        public Profile selectedProfile() {
            Profile p = findProfile(settings.selectedProfileId);
            if (p != null) return p;
            for (Subscription s : subscriptions) if (!s.profiles.isEmpty()) return s.profiles.get(0);
            return null;
        }

        public List<Profile> allProfiles() {
            List<Profile> out = new ArrayList<>();
            for (Subscription s : subscriptions) out.addAll(s.profiles);
            return out;
        }

        public Subscription subscriptionOf(String profileId) {
            for (Subscription s : subscriptions) for (Profile p : s.profiles) if (p.id.equals(profileId)) return s;
            return null;
        }

        public Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("version", 1); m.put("settings", settings.toPersistJson());
            List<Object> subs = new ArrayList<>();
            for (Subscription s : subscriptions) subs.add(s.toPersistJson());
            m.put("subscriptions", subs);
            return m;
        }

        public static AppData fromJson(Map<String, Object> m) {
            AppData d = new AppData();
            d.settings = Settings.fromPersistJson(Json.object(m.get("settings")));
            for (Object o : Json.array(m.get("subscriptions"))) d.subscriptions.add(Subscription.fromPersistJson(Json.object(o)));
            return d;
        }
    }
}
