package com.artisha.connect;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
            String host;
            try { host = InetAddress.getLocalHost().getHostName(); } catch (Exception e) { host = System.getenv().getOrDefault("COMPUTERNAME", "Windows PC"); }
            String os = System.getProperty("os.name", "Windows") + " " + System.getProperty("os.version", "") + " · " + System.getProperty("os.arch", "x64");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("clientId", clientId != null ? clientId : loadClientId(store));
            m.put("hostname", host == null ? "" : host);
            m.put("os", os);
            m.put("version", AppInfo.VERSION_NAME);
            m.put("phase", engine.phase().name());
            m.put("connected", engine.phase() == Engine.Phase.CONNECTED);
            m.put("mode", engine.activeMode());
            Models.Profile selected = store.data.selectedProfile();
            m.put("profile", selected == null ? "" : selected.name);
            List<String> lines = new ArrayList<>();
            List<Store.LogEntry> logs = store.snapshotLogs();
            SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss", Locale.US);
            int from = Math.max(0, logs.size() - 300);
            for (int i = from; i < logs.size(); i++) { Store.LogEntry e = logs.get(i); lines.add(fmt.format(new java.util.Date(e.timestamp)) + "  " + CoreService.redact(e.message)); }
            m.put("logs", lines);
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
}
