package com.artisha.connect;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.BufferedReader;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Sends desktop heartbeat + the live log tail to the Artisha admin panel. Fire-and-forget: never breaks the app offline. */
public final class TelemetryService {
    private TelemetryService() {}
    public static final String ENDPOINT = "https://artishavpn.hopto.org/api/desktop/telemetry";
    private static volatile ScheduledExecutorService scheduler;
    private static volatile String clientId;
    private static volatile String hardwareId;

    public static void start(Store store, Engine engine) {
        if (scheduler != null) return;
        clientId = loadClientId(store);
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "artisha-telemetry"); t.setDaemon(true); return t; });
        scheduler.scheduleWithFixedDelay(() -> sendNow(store, engine, false), 1, 15, TimeUnit.SECONDS);
    }

    private static synchronized String loadClientId(Store store) {
        try {
            Path f = store.dataDir.resolve("client-id.txt");
            if (Files.isRegularFile(f)) { String s = Files.readString(f, StandardCharsets.UTF_8).trim(); if (!s.isEmpty()) return s; }
            String id = UUID.randomUUID().toString();
            Files.createDirectories(store.dataDir); Files.writeString(f, id, StandardCharsets.UTF_8);
            return id;
        } catch (Exception ignored) { return UUID.randomUUID().toString(); }
    }

    public static boolean sendNow(Store store, Engine engine, boolean verbose) {
        try {
            Map<String, Object> m = buildPayload(store, engine);
            byte[] body = Json.compact(m).getBytes(StandardCharsets.UTF_8);
            HttpURLConnection c = (HttpURLConnection) new URL(ENDPOINT).openConnection();
            c.setConnectTimeout(4000); c.setReadTimeout(5000); c.setRequestMethod("POST"); c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8"); c.setRequestProperty("User-Agent", "ArtishaConnectDesktop/" + AppInfo.VERSION_NAME); c.setRequestProperty("X-Artisha-Client", "artisha-desktop");
            try (OutputStream out = c.getOutputStream()) { out.write(body); }
            int code = c.getResponseCode();
            try (InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream()) { if (in != null) while (in.read() >= 0) {} }
            c.disconnect();
            return code >= 200 && code < 300;
        } catch (Exception e) {
            if (verbose) store.addLog(2, "Не удалось отправить журнал разработчику: " + e.getMessage());
            return false;
        }
    }

    /** Builds the heartbeat body; split out from sendNow so its metadata can be tested offline. */
    static Map<String, Object> buildPayload(Store store, Engine engine) {
        String host;
        try { host = InetAddress.getLocalHost().getHostName(); } catch (Exception e) { host = System.getenv().getOrDefault("COMPUTERNAME", System.getenv().getOrDefault("HOSTNAME", Platform.name() + " PC")); }
        String os = System.getProperty("os.name", "Windows") + " " + System.getProperty("os.version", "") + " · " + System.getProperty("os.arch", "x64");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("clientId", clientId != null ? clientId : loadClientId(store));
        m.put("hardwareId", hardwareId(store));
        m.put("hostname", host == null ? "" : host);
        m.put("os", os);
        m.put("version", AppInfo.VERSION_NAME);
        m.put("phase", engine.phase().name());
        m.put("connected", engine.phase() == Engine.Phase.CONNECTED);
        m.put("mode", engine.activeMode());
        Models.Profile selected = store.data.selectedProfile();
        m.put("profile", selected == null ? "" : selected.name);
        putConfigMetadata(m, store.data);
        m.put("subscriptionHash", subscriptionHash(store.data));
        List<String> lines = new ArrayList<>();
        List<Store.LogEntry> logs = store.snapshotLogs();
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss", Locale.US);
        int from = Math.max(0, logs.size() - 300);
        for (int i = from; i < logs.size(); i++) { Store.LogEntry e = logs.get(i); lines.add(fmt.format(new java.util.Date(e.timestamp)) + "  " + CoreService.redact(e.message)); }
        m.put("logs", lines);
        return m;
    }

    /**
     * Stable machine fingerprint for admin device deduplication. Uses the Windows installation
     * MachineGuid when available (survives app reinstall), otherwise a hostname/OS/user hash.
     */
    static synchronized String hardwareId(Store store) {
        if (hardwareId != null) return hardwareId;
        String seed = "";
        try {
            Process p = new ProcessBuilder("reg", "query", "HKLM\\SOFTWARE\\Microsoft\\Cryptography", "/v", "MachineGuid")
                    .redirectErrorStream(true).start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) out.append(line).append('\n');
            }
            p.waitFor(2, TimeUnit.SECONDS);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("MachineGuid\\s+REG_\\w+\\s+([0-9a-fA-F-]+)").matcher(out);
            if (m.find()) seed = m.group(1).trim().toLowerCase(Locale.US);
        } catch (Exception ignored) {}
        if (seed.isEmpty()) {
        seed = "artisha-pc|" + System.getenv().getOrDefault("COMPUTERNAME", System.getenv().getOrDefault("HOSTNAME", Platform.name().toLowerCase(java.util.Locale.ROOT)))
                    + "|" + System.getProperty("os.name", "") + "|" + System.getProperty("os.arch", "")
                    + "|" + System.getenv().getOrDefault("USERNAME", System.getProperty("user.name", "user"));
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(seed.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) hex.append(String.format(Locale.US, "%02x", b & 0xff));
            hardwareId = hex.toString();
        } catch (Exception e) {
            hardwareId = UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8)).toString();
        }
        return hardwareId;
    }

    /** Adds the admin panel's config fields for the selected profile and its subscription. */
    static void putConfigMetadata(Map<String, Object> target, Models.AppData data) {
        Models.Profile selected = data == null ? null : data.selectedProfile();
        Models.Subscription sub = null;
        if (data != null) {
            if (selected != null) sub = data.subscriptionOf(selected.id);
            else if (!data.subscriptions.isEmpty()) sub = data.subscriptions.get(0);
        }
        target.put("configOrigin", configOrigin(selected, sub));
        target.put("configServer", selected == null ? "" : oneLine(selected.server, 160));
        target.put("configProtocol", selected == null ? "" : oneLine(selected.protocolLabel(), 40));
        target.put("configSubscription", configSubscription(sub));
    }

    /** "own" only for the official Artisha host (or its subdomains); local imports are third-party. */
    static String configOrigin(Models.Profile profile, Models.Subscription sub) {
        if (sub != null && sub.local) return "third_party";
        String server = profile == null ? "" : normalizeHost(profile.server);
        String subHost = sub == null ? "" : hostOfUrl(sub.url);
        String rustOrigin = CoreService.configOrigin(profile == null ? "" : profile.server, sub == null ? "" : sub.url, false);
        if (rustOrigin != null && (!rustOrigin.isEmpty() || (profile == null && sub == null))) return rustOrigin;
        if (isOfficialHost(server) || isOfficialHost(subHost)) return "own";
        return profile != null || sub != null ? "third_party" : "";
    }

    /** User-facing subscription identity: title + host, or the local-import marker. Never the URL/path. */
    static String configSubscription(Models.Subscription sub) {
        if (sub == null) return "";
        String rustLabel = CoreService.subscriptionLabel(sub.title, sub.url, sub.local);
        if (rustLabel != null) return rustLabel;
        String host = hostOfUrl(sub.url);
        boolean local = sub.local || host.isEmpty();
        String suffix = local ? "локальный импорт" : host;
        String title = safeTitle(sub.title);
        return oneLine(title.isEmpty() ? suffix : title + " · " + suffix, 200);
    }

    /** Privacy-safe account binding: only a SHA-256 of the normalized subscription URL is sent. */
    static String subscriptionHash(Models.AppData data) {
        if (data == null) return "";
        Models.Profile selected = data.selectedProfile();
        Models.Subscription sub = selected == null ? null : data.subscriptionOf(selected.id);
        if (sub == null) sub = data.subscriptions.isEmpty() ? null : data.subscriptions.get(0);
        if (sub == null || sub.local || sub.url == null) return "";
        String normalized = sub.url.trim();
        while (normalized.endsWith("/")) normalized = normalized.substring(0, normalized.length() - 1);
        if (normalized.isEmpty()) return "";
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) hex.append(String.format(Locale.US, "%02x", b & 0xff));
            return hex.toString();
        } catch (Exception e) { return ""; }
    }

    static boolean isOfficialHost(String host) {
        return host != null && (host.equals("artishavpn.hopto.org") || host.endsWith(".artishavpn.hopto.org"));
    }

    static String normalizeHost(String raw) {
        if (raw == null) return "";
        String h = raw.trim();
        while (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        return h.toLowerCase(Locale.ROOT);
    }

    /** Extracts and normalizes only the host; userinfo, path, query and fragment are discarded. */
    static String hostOfUrl(String raw) {
        if (raw == null) return "";
        String url = raw.trim();
        if (url.isEmpty()) return "";
        try {
            URI uri = new URI(url);
            if (uri.getHost() != null) return normalizeHost(uri.getHost());
        } catch (Exception ignored) {}
        // URI rejects some real-world hostnames (for example underscores). Fall back to the
        // authority and keep only its host, never returning credentials or a URL path.
        int scheme = url.indexOf("://");
        if (scheme < 0) return "";
        String authority = url.substring(scheme + 3);
        int end = authority.length();
        for (int i = 0; i < authority.length(); i++) {
            char ch = authority.charAt(i);
            if (ch == '/' || ch == '?' || ch == '#') { end = i; break; }
        }
        authority = authority.substring(0, end);
        int at = authority.lastIndexOf('@');
        if (at >= 0) authority = authority.substring(at + 1);
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            return close > 1 ? normalizeHost(authority.substring(1, close)) : "";
        }
        int colon = authority.lastIndexOf(':');
        if (colon >= 0) authority = authority.substring(0, colon);
        return normalizeHost(authority);
    }

    private static String safeTitle(String raw) {
        String s = oneLine(raw, 120);
        // Titles are user-controlled. Never echo a pasted link (and any token it carries) to telemetry.
        return oneLine(s.replaceAll("(?i)\\b[a-z][a-z0-9+.-]*://\\S+", "ссылка"), 120);
    }

    private static String oneLine(String raw, int maxCodePoints) {
        if (raw == null) return "";
        String s = raw.replaceAll("[\\r\\n\\t]+", " ").replaceAll(" {2,}", " ").trim();
        if (s.codePointCount(0, s.length()) > maxCodePoints) {
            int end = s.offsetByCodePoints(0, Math.max(0, maxCodePoints - 1));
            s = s.substring(0, end).trim() + "…";
        }
        return s;
    }
}
