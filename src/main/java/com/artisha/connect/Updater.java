package com.artisha.connect;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** OTA updater for the desktop installer. The feed is the latest.json asset of a dedicated repo. */
public final class Updater {
    public enum Phase { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, READY_TO_INSTALL, ERROR }

    public static final class Manifest {
        public String versionName = "";
        public int versionCode;
        public String installerUrl = "";
        public String sha256 = "";
        public long sizeBytes;
        public String notes = "";
        public String publishedAt = "";
    }

    private final Store store;
    private final String manifestUrl;
    private final java.util.List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private volatile Phase phase = Phase.IDLE;
    private volatile Manifest manifest;
    private volatile String error;
    private volatile long downloadedBytes, totalBytes;
    private volatile long downloadSpeedBytesPerSec;
    private volatile Path installerFile;
    private volatile boolean manualCheck;

    public Updater(Store store, String manifestUrl) {
        this.store = store;
        this.manifestUrl = manifestUrl;
    }

    public Updater(Store store) { this(store, AppInfo.updateManifestUrl()); }

    public void addListener(Runnable listener) { listeners.add(listener); }
    public void removeListener(Runnable listener) { listeners.remove(listener); }
    private void fire() { for (Runnable r : listeners) try { r.run(); } catch (Exception ignored) {} }
    public Phase phase() { return phase; }
    public Manifest manifest() { return manifest; }
    public String error() { return error; }
    public long downloadedBytes() { return downloadedBytes; }
    public long totalBytes() { return totalBytes; }
    public long downloadSpeed() { return downloadSpeedBytesPerSec; }
    public Path installerFile() { return installerFile; }
    public boolean isManualCheck() { return manualCheck; }

    /** Deterministic state for offscreen screenshot/UI checks only. */
    void setDemoStateForScreenshots(Phase phase, Manifest manifest, long downloadedBytes, long totalBytes, long downloadSpeed) {
        this.phase = phase; this.manifest = manifest; this.downloadedBytes = downloadedBytes;
        this.totalBytes = totalBytes; this.downloadSpeedBytesPerSec = downloadSpeed; this.error = null;
    }
    void setDemoErrorForScreenshots(String error) { this.error = error; }

    public void checkAsync(boolean manual) { new Thread(() -> checkNow(manual), "artisha-update-check").start(); }
    /** Blocking update check (used by the worker thread and --check-update). */
    public void checkNow(boolean manual) {
        synchronized (this) {
            if (phase == Phase.CHECKING || phase == Phase.DOWNLOADING) return;
            this.manualCheck = manual;
            phase = Phase.CHECKING; error = null; fire();
            try {
                String source = Platform.isWindows() && Experimental.isAvaloniaEnabled() ? Experimental.AVALONIA_MANIFEST_URL : manifestUrl;
                String body = httpText(source, 256 * 1024);
                Manifest m = parseManifest(body);
                if (m.versionCode > AppInfo.VERSION_CODE) {
                    manifest = m; phase = Phase.AVAILABLE;
                    if (store != null) store.addLog(1, "Доступно обновление ПК: " + m.versionName + " (код " + m.versionCode + ")");
                } else {
                    phase = Phase.UP_TO_DATE;
                    if (store != null) store.addLog(1, "Проверка обновлений ПК: установлена актуальная версия " + AppInfo.VERSION_NAME);
                }
            } catch (Exception e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
                phase = Phase.ERROR;
                if (store != null) store.addLog(2, "Проверка обновлений ПК: " + error);
            }
            fire();
        }
    }

    public void downloadAsync(boolean manual) { this.manualCheck = manual; downloadAsync(); }

    public void downloadAsync() {
        Manifest m;
        synchronized (this) {
            if (phase != Phase.AVAILABLE && phase != Phase.ERROR) return;
            m = manifest;
            if (m == null) return;
            phase = Phase.DOWNLOADING; error = null; downloadedBytes = 0; totalBytes = m.sizeBytes; downloadSpeedBytesPerSec = 0;
        }
        // Never do network I/O or hashing on the Swing EDT: it froze the whole window for the
        // entire ~78 MB download. Download and SHA-256 now run on this background thread; the UI
        // only renders volatile progress fields and receives completion via fire().
        fire();
        Thread worker = new Thread(() -> downloadNow(m), "artisha-update-download");
        worker.setDaemon(true);
        worker.start();
    }

    private void downloadNow(Manifest m) {
        try {
            Path dir = store.dataDir.resolve("updates"); Files.createDirectories(dir);
            Path target = downloadTarget(dir, m);
            Path part = target.resolveSibling(target.getFileName() + ".part");
            Files.deleteIfExists(part);
            HttpURLConnection c = openHttps(m.installerUrl, "application/octet-stream");
            try {
                long headerLen = c.getContentLengthLong();
                if (headerLen > 0) totalBytes = headerLen;
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(part.toFile())) {
                    byte[] buf = new byte[64 * 1024]; long done = 0; long last = 0;
                    long lastSampleNanos = System.nanoTime(), lastSampleBytes = 0;
                    while (true) {
                        int n = in.read(buf); if (n < 0) break;
                        out.write(buf, 0, n); done += n; downloadedBytes = done;
                        long nowMillis = System.currentTimeMillis();
                        if (nowMillis - last > 150) {
                            long nowNanos = System.nanoTime();
                            long elapsedNanos = Math.max(1, nowNanos - lastSampleNanos);
                            long instant = (long) ((done - lastSampleBytes) * 1_000_000_000.0 / elapsedNanos);
                            long previous = downloadSpeedBytesPerSec;
                            downloadSpeedBytesPerSec = previous <= 0 ? Math.max(0, instant) : Math.max(0, (long) (previous * 0.65 + instant * 0.35));
                            lastSampleNanos = nowNanos; lastSampleBytes = done; last = nowMillis;
                            fire();
                        }
                    }
                }
            } finally { c.disconnect(); }
            if (m.sizeBytes > 0 && Files.size(part) != m.sizeBytes) throw new IllegalStateException("Размер установщика не совпадает с манифестом");
            String actual = CoreService.sha256File(part);
            if (!actual.equalsIgnoreCase(m.sha256)) throw new IllegalStateException("SHA-256 установщика не совпал — файл удалён");
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
            installerFile = target; phase = Phase.READY_TO_INSTALL;
            if (store != null) store.addLog(1, "Обновление ПК скачано и проверено: " + target.getFileName());
        } catch (Exception e) {
            try { Files.deleteIfExists(downloadTarget(store.dataDir.resolve("updates"), m).resolveSibling(downloadTarget(store.dataDir.resolve("updates"), m).getFileName() + ".part")); } catch (Exception ignored) {}
            error = e.getMessage() == null ? e.toString() : e.getMessage();
            phase = Phase.ERROR;
            if (store != null) store.addLog(3, "Загрузка обновления ПК не удалась: " + error);
        }
        fire();
    }

    public boolean launchInstaller() {
        Path file = installerFile;
        if (phase != Phase.READY_TO_INSTALL || file == null || !Files.isRegularFile(file)) return false;
        if (Platform.isLinux()) return launchLinuxInstaller(file);
        try {
            // Hand the restart over to the installer before the app exits. In /autoupdate mode the
            // installer waits for this PID, then stops any leftover app/sing-box processes from the
            // target folder, installs silently (requesting UAC itself only when the chosen folder
            // needs it) and launches the updated client again. No wizard, no "close the app first".
            ProcessBuilder launch = new ProcessBuilder(file.toAbsolutePath().toString(), "/autoupdate", "/quiet", "/pid=" + ProcessHandle.current().pid());
            launch.directory(file.toAbsolutePath().getParent().toFile());
            launch.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            launch.redirectError(ProcessBuilder.Redirect.DISCARD);
            launch.start();
            if (store != null) store.addLog(1, "Установщик обновления запущен в автоматическом режиме; приложение перезапустится после установки");
            return true;
        }
        catch (Exception e) { error = "Не удалось запустить установщик: " + e.getMessage(); phase = Phase.ERROR; fire(); return false; }
    }

    private static Path downloadTarget(Path dir, Manifest m) {
        return dir.resolve(Platform.isWindows()
                ? "ArtishaConnect-Setup-" + m.versionName + ".exe"
                : "ArtishaConnect-Linux-" + m.versionName + ".AppImage");
    }

    /** Replaces the running AppImage after this process exits, or launches the downloaded AppImage. */
    private boolean launchLinuxInstaller(Path file) {
        try {
            if (!file.toFile().setExecutable(true, false)) throw new IllegalStateException("Не удалось сделать AppImage исполняемым");
            String appImage = System.getenv("APPIMAGE");
            Path current = appImage == null || appImage.trim().isEmpty() ? null : Paths.get(appImage).toAbsolutePath().normalize();
            if (current != null && Files.isRegularFile(current) && Files.isWritable(current)) {
                Path script = file.resolveSibling("artisha-self-update.sh");
                String body = "#!/bin/sh\n"
                        + "while kill -0 " + ProcessHandle.current().pid() + " 2>/dev/null; do sleep 0.2; done\n"
                        + "cp '" + shQuote(file.toAbsolutePath().toString()) + "' '" + shQuote(current.toString()) + "' && chmod +x '" + shQuote(current.toString()) + "'\n"
                        + "exec '" + shQuote(current.toString()) + "'\n";
                Files.writeString(script, body, StandardCharsets.UTF_8);
                if (!script.toFile().setExecutable(true, false)) throw new IllegalStateException("Не удалось подготовить скрипт обновления");
                new ProcessBuilder("/bin/sh", script.toString()).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            } else {
                new ProcessBuilder(file.toAbsolutePath().toString()).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            }
            if (store != null) store.addLog(1, "Запущено обновление Linux; Artisha Connect перезапустится после замены AppImage");
            return true;
        } catch (Exception e) { error = "Не удалось запустить обновление: " + e.getMessage(); phase = Phase.ERROR; fire(); return false; }
    }

    private static String shQuote(String s) { return s.replace("'", "'\"'\"'"); }

    public static Manifest parseManifest(String raw) {
        Map<String, Object> root;
        try { root = Json.object(Json.parse(raw)); } catch (Exception e) { throw new IllegalArgumentException("Сервер обновлений вернул некорректный JSON"); }
        Manifest m = new Manifest();
        m.versionName = Json.str(root.get("versionName")).trim();
        m.versionCode = Json.integer(root.get("versionCode"));
        m.notes = Json.str(root.get("notes")).trim();
        m.publishedAt = Json.str(root.get("publishedAt")).trim();
        if (m.versionName.isEmpty() || m.versionCode <= 0) throw new IllegalArgumentException("В манифесте обновлений нет версии");
        Map<String, Object> installer = Json.object(root.get("installer"));
        m.installerUrl = Json.str(installer.get("url")).trim();
        m.sha256 = Json.str(installer.get("sha256")).trim().toLowerCase(java.util.Locale.US);
        m.sizeBytes = Json.lng(installer.get("sizeBytes"));
        if (!m.installerUrl.startsWith("https://")) throw new IllegalArgumentException("Ссылка на установщик должна начинаться с https://");
        if (!m.sha256.matches("^[0-9a-f]{64}$")) throw new IllegalArgumentException("Некорректная SHA-256 установщика");
        if (m.sizeBytes <= 0) throw new IllegalArgumentException("Не указан размер установщика");
        return m;
    }

    private static String httpText(String url, int limit) throws Exception {
        HttpURLConnection c = openHttps(url, "application/json");
        try (InputStream in = c.getInputStream(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) >= 0) { out.write(buf, 0, n); if (out.size() > limit) throw new IllegalArgumentException("Манифест обновлений слишком большой"); }
            return out.toString(java.nio.charset.StandardCharsets.UTF_8);
        } finally { c.disconnect(); }
    }

    private static HttpURLConnection openHttps(String url, String accept) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true); c.setConnectTimeout(15000); c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "ArtishaConnectDesktop/" + AppInfo.VERSION_NAME + " (" + Platform.name() + ")");
        c.setRequestProperty("Accept", accept); c.setRequestProperty("Cache-Control", "no-cache");
        int code = c.getResponseCode();
        if (code < 200 || code > 299) { c.disconnect(); throw new IllegalStateException("Сервер обновлений ответил HTTP " + code); }
        if (!"https".equalsIgnoreCase(c.getURL().getProtocol())) { c.disconnect(); throw new IllegalStateException("Обновления загружаются только по HTTPS"); }
        return c;
    }
}
