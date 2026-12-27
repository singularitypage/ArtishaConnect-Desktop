package com.artisha.connect;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Owns the bundled sing-box child process and the Windows system-proxy integration. */
public final class Engine {
    public enum Phase { DISCONNECTED, CONNECTING, CONNECTED, DISCONNECTING, ERROR }

    public final int mixedPort = 2080;
    public final int clashPort = 19099;
    private final Store store;
    private final ZapretGuard zapretGuard;
    private final Path backupFile;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private final List<Thread> readers = new CopyOnWriteArrayList<>();
    private volatile Phase phase = Phase.DISCONNECTED;
    private volatile Process process;
    private volatile String error;
    private volatile String connectedProfileId = "";
    private volatile String activeMode = "PROXY";
    private volatile long connectedAt;
    private volatile long downloadBytesPerSec, uploadBytesPerSec, downloadTotal, uploadTotal;
    private volatile Thread statsThread;
    private final ArrayDeque<String> recent = new ArrayDeque<>();
    private final Object lifeCycle = new Object();
    private final java.util.concurrent.ExecutorService lifecycleWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "artisha-lifecycle"); t.setDaemon(true); return t;
    });
    private final AtomicLong switchGeneration = new AtomicLong();

    public Engine(Store store) {
        this.store = store;
        this.zapretGuard = new ZapretGuard(store);
        this.backupFile = store.dataDir.resolve("system-proxy-backup.json");
        Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "artisha-shutdown"));
        // If an earlier process crashed, put the user's proxy settings back before the app is used.
        try { SystemProxy.restoreIfStale(backupFile, s -> store.addLog(2, s)); } catch (Exception ignored) {}
        try { zapretGuard.recoverStale(); } catch (Exception ignored) {}
        try { cleanupOrphanedEngine(); } catch (Exception ignored) {}
    }

    /** Removes a sing-box child left behind by an abrupt exit (its old port would break reconnect). */
    private void cleanupOrphanedEngine() {
        try {
            String exe = CoreService.singBoxExe().toAbsolutePath().normalize().toString();
            ProcessHandle.allProcesses().forEach(h -> {
                try {
                    String command = h.info().command().orElse("").replace('/', '\\');
                    if (!command.isEmpty() && command.equalsIgnoreCase(exe) && h.isAlive()) {
                        h.destroyForcibly();
                        store.addLog(2, "Закрыт оставшийся от прошлого запуска процесс sing-box (PID " + h.pid() + ")");
                    }
                } catch (Throwable ignored) {}
            });
        } catch (Throwable ignored) {}
    }

    public ZapretGuard zapretGuard() { return zapretGuard; }

    public void addListener(Runnable listener) { listeners.add(listener); }
    private void notifyListeners() { for (Runnable r : listeners) try { r.run(); } catch (Exception ignored) {} }

    public Phase phase() { return phase; }
    public boolean isActive() { return phase == Phase.CONNECTED || phase == Phase.CONNECTING; }
    public String error() { return error; }
    public String connectedProfileId() { return connectedProfileId; }
    public String activeMode() { return activeMode; }
    public long connectedAt() { return connectedAt; }
    public long downloadRate() { return downloadBytesPerSec; }
    public long uploadRate() { return uploadBytesPerSec; }
    public long downloadTotal() { return downloadTotal; }
    public long uploadTotal() { return uploadTotal; }
    public Path configFile() { return store.dataDir.resolve("engine-config.json"); }

    /** Deterministic state for offscreen screenshot rendering and UI previews only. */
    public void setDemoState(Phase phase, String profileId, long connectedAt, long downRate, long upRate, long downTotal, long upTotal) {
        this.phase = phase;
        this.connectedProfileId = profileId == null ? "" : profileId;
        this.connectedAt = connectedAt;
        this.downloadBytesPerSec = downRate;
        this.uploadBytesPerSec = upRate;
        this.downloadTotal = downTotal;
        this.uploadTotal = upTotal;
    }

    public void connectAsync() {
        switchGeneration.incrementAndGet();
        lifecycleWorker.execute(() -> { if (!isActive()) connect(); });
    }

    public void disconnectAsync() {
        switchGeneration.incrementAndGet();
        lifecycleWorker.execute(this::disconnect);
    }

    public void toggleAsync() {
        long mine = switchGeneration.incrementAndGet();
        lifecycleWorker.execute(() -> {
            if (mine != switchGeneration.get()) return;
            if (isActive()) disconnect(); else connect();
        });
    }

    public void reconnectAsync() {
        long mine = switchGeneration.incrementAndGet();
        lifecycleWorker.execute(() -> {
            // Serialized on one worker: a newer profile click supersedes an older reconnect
            // before the expensive connect step instead of racing it for the same local ports.
            if (mine != switchGeneration.get()) return;
            if (phase == Phase.CONNECTED || phase == Phase.CONNECTING || phase == Phase.DISCONNECTING || phase == Phase.ERROR) disconnect();
            if (mine != switchGeneration.get()) return;
            connect();
        });
    }

    public void selectProfile(String id, boolean reconnect) {
        store.data.settings.selectedProfileId = id == null ? "" : id;
        store.save();
        notifyListeners();
        if (reconnect) reconnectAsync();
    }

    /** True when the current process has an elevated Windows token. */
    public static boolean isElevated() {
        if (Platform.isLinux()) {
            try {
                Process p = new ProcessBuilder("id", "-u").redirectErrorStream(true).start();
                String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
                return p.waitFor(3, TimeUnit.SECONDS) && p.exitValue() == 0 && "0".equals(out);
            } catch (Exception ignored) { return false; }
        }
        // `net session` needs the LanmanServer service and returns exit code 2 even for an elevated
        // administrator on some Windows Home/optimized installs. That made TUN mode (needed for
        // Discord screen share/voice UDP and QUIC sites) unreachable. whoami /groups always reports
        // the integrity SID regardless of language or service state.
        try {
            Process p = new ProcessBuilder("whoami.exe", "/groups").redirectErrorStream(true).start();
            String output = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            if (p.waitFor(4, TimeUnit.SECONDS) && p.exitValue() == 0 &&
                (output.contains("S-1-16-12288") || output.contains("S-1-16-16384"))) return true;
        } catch (Exception ignored) {}
        // Fallback: HKU\S-1-5-19 is the SAM hive of the built-in LocalService account and is only
        // readable by processes running with administrator rights.
        try {
            Process p = new ProcessBuilder("reg.exe", "query", "HKU\\S-1-5-19").redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor(4, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception ignored) { return false; }
    }

    /** Blocking connect; run from a worker thread (the UI calls connectAsync/toggleAsync). */
    public void connect() {
        synchronized (lifeCycle) {
            if (phase == Phase.CONNECTED || phase == Phase.CONNECTING) return;
            error = null;
            connectedProfileId = "";
            phase = Phase.CONNECTING;
            notifyListeners();
            Process p = null;
            try {
                Models.Profile selected = store.data.selectedProfile();
                if (selected == null) throw new IllegalStateException("Сначала добавьте подписку или выберите профиль");
                boolean tun = "TUN".equalsIgnoreCase(store.data.settings.connectionMode);
                if (Platform.isWindows()) {
                    if (store.data.settings.forceKillOtherVpn) {
                        List<String> stopped = NetworkGuard.forceClearConflictingTun();
                        if (!stopped.isEmpty()) store.addLog(1, "Экспериментальная функция: принудительно отключены чужие VPN/TUN-процессы: " + String.join(", ", stopped));
                    }
                    if (tun) NetworkGuard.requireNoConflictingTun();
                }
                if (store.data.settings.pauseZapret) {
                    boolean paused = zapretGuard.suspendForVpn();
                    if (paused) store.addLog(1, "Zapret приостановлен на время VPN");
                }
                if (!CoreService.init()) throw new IllegalStateException("Rust-ядро недоступно: " + CoreService.loadError());
                if (portOpen(mixedPort) || portOpen(clashPort)) {
                    // A just-stopped sing-box can keep its listeners for a short moment after exit.
                    long waitUntil = System.currentTimeMillis() + 900;
                    while (System.currentTimeMillis() < waitUntil && (portOpen(mixedPort) || portOpen(clashPort))) {
                        try { Thread.sleep(70); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); break; }
                    }
                }
                if (portOpen(mixedPort) || portOpen(clashPort)) {
                    int busyPort = portOpen(mixedPort) ? mixedPort : clashPort;
                    throw new IllegalStateException("Локальный порт " + busyPort + " уже занят. Закройте другой VPN/прокси (например, Throne) или повторите через пару секунд.");
                }
                if (tun && !isElevated()) throw new IllegalStateException(Platform.isWindows()
                        ? "TUN-режим требует прав администратора. Запустите Artisha Connect от имени администратора или выберите «Системный прокси» в разделе «Защита»."
                        : "TUN-режим требует прав root. Запустите Artisha Connect через sudo или выберите «Системный прокси» в разделе «Защита».");
                if (Platform.isWindows() && tun && !Files.isRegularFile(CoreService.resource("bin").resolve("wintun.dll"))) throw new IllegalStateException("Не найден wintun.dll рядом с sing-box.exe");
                activeMode = tun ? "TUN" : "PROXY";
                String config = tun
                    ? CoreService.buildTunConfig(selected, store.data.allProfiles(), store.data.settings, clashPort)
                    : CoreService.buildEngineConfig(selected, store.data.allProfiles(), store.data.settings, mixedPort, clashPort);
                Path cfg = configFile();
                Files.createDirectories(cfg.getParent());
                Files.writeString(cfg, config, StandardCharsets.UTF_8);
                store.addLog(1, "Соединение: " + selected.name + " · " + selected.type + " · " + selected.server + ":" + selected.port);
                store.addLog(1, "Конфигурация собрана ArtishaCore; режим " + (tun ? (Platform.isWindows() ? "TUN (Wintun)" : "TUN") + " · весь трафик через VPN-адаптер" : "системный прокси → 127.0.0.1:" + mixedPort));

                Process check = new ProcessBuilder(CoreService.singBoxExe().toString(), "check", "-c", cfg.toString())
                    .redirectErrorStream(true).start();
                String checkOut = readAll(check.getInputStream());
                boolean checkDone = check.waitFor(8, TimeUnit.SECONDS);
                if (!checkDone) { check.destroyForcibly(); throw new IllegalStateException("Проверка конфигурации sing-box не завершилась"); }
                if (check.exitValue() != 0) throw new IllegalStateException("Конфигурация не прошла проверку sing-box: " + firstLine(checkOut));

                p = new ProcessBuilder(CoreService.singBoxExe().toString(), "run", "-c", cfg.toString(), "--disable-color")
                // Keep the engine's own directory as cwd so wintun.dll and other DLLs beside
                // sing-box.exe are always resolved on Windows, independent of the data directory.
                .directory(CoreService.resource("bin").toFile()).redirectErrorStream(true).start();
                process = p;
                final Process running = p;
                Thread reader = new Thread(() -> {
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(running.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            synchronized (recent) { recent.addLast(line); while (recent.size() > 10) recent.removeFirst(); }
                            String low = line.toLowerCase();
                            int level = (low.contains("error") || low.contains("fatal") || low.contains("panic")) ? 3 : low.contains("warn") ? 2 : 1;
                            store.addLog(level, line);
                        }
                    } catch (Exception ignored) {}
                }, "sing-box-log");
                reader.setDaemon(true);
                reader.start();
                readers.add(reader);

                boolean ready = false;
                long deadline = System.currentTimeMillis() + 12000;
                while (System.currentTimeMillis() < deadline) {
                    if (!p.isAlive()) throw new IllegalStateException("sing-box завершился: " + lastLines());
                    if (tun ? clashReady() : portOpen(mixedPort)) { ready = true; break; }
                    Thread.sleep(150);
                }
                if (!ready) throw new IllegalStateException("sing-box не открыл " + (tun ? "TUN-интерфейс (Clash API)" : "локальный прокси") + " за 12 секунд: " + lastLines());
                if (!tun) {
                    boolean proxyOk = SystemProxy.enable(mixedPort, backupFile, s -> store.addLog(1, s));
                    if (!proxyOk && Platform.isWindows()) throw new IllegalStateException("Не удалось включить системный прокси Windows");
                    if (!proxyOk) store.addLog(2, "Системный прокси не настроен автоматически; локальный прокси работает на 127.0.0.1:" + mixedPort);
                }
                waitForInternet(tun, p);
                downloadTotal = 0; uploadTotal = 0; downloadBytesPerSec = 0; uploadBytesPerSec = 0;
                connectedProfileId = selected.id;
                connectedAt = System.currentTimeMillis();
                phase = Phase.CONNECTED;
                startStats();
                store.addLog(1, "Подключено (" + (tun ? "TUN" : "system proxy") + "): " + selected.name + " через " + CoreService.singBoxVersion() + " и " + CoreService.rustVersion());
                notifyListeners();
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                error = msg;
                stopProcess(p, 1200);
                process = null;
                SystemProxy.restore(backupFile, s -> store.addLog(1, s));
                try { zapretGuard.restore(); } catch (Exception ignored) {}
                phase = Phase.ERROR;
                store.addLog(3, "Ошибка подключения: " + msg);
                notifyListeners();
            }
        }
    }

    public void disconnect() {
        synchronized (lifeCycle) {
            if (phase == Phase.DISCONNECTED || phase == Phase.DISCONNECTING) return;
            phase = Phase.DISCONNECTING;
            notifyListeners();
            try { SystemProxy.restore(backupFile, s -> store.addLog(1, s)); } catch (Exception ignored) {}
            Process p = process;
            process = null;
            stopProcess(p, 3000);
            try { zapretGuard.restore(); } catch (Exception ignored) {}
            Thread s = statsThread; statsThread = null; if (s != null) s.interrupt();
            connectedProfileId = "";
            connectedAt = 0;
            downloadBytesPerSec = 0; uploadBytesPerSec = 0; downloadTotal = 0; uploadTotal = 0;
            error = null;
            phase = Phase.DISCONNECTED;
            store.addLog(1, "Соединение остановлено, системный прокси восстановлен");
            notifyListeners();
        }
    }

    public void shutdown() {
        switchGeneration.incrementAndGet();
        synchronized (lifeCycle) {
        try { SystemProxy.restore(backupFile, s -> {}); } catch (Exception ignored) {}
        Process p = process;
        stopProcess(p, 2000);
        process = null;
        try { zapretGuard.restore(); } catch (Exception ignored) {}
        }
    }

    /**
     * sing-box can report "started" while real traffic still times out (a competing TUN or a dead
     * outbound). Do a real HTTP 204 request through the new tunnel/proxy before exposing the
     * green CONNECTED state; on failure the caller rolls the process and routes back.
     */
    private void waitForInternet(boolean tun, Process p) {
        long started = System.currentTimeMillis();
        long deadline = started + ConnectionProbe.TOTAL_BUDGET_MS;
        store.addLog(1, "Проверка интернета через " + (tun ? "TUN" : "локальный прокси") + "…");
        String lastDetail = "";
        int attempts = 0;
        while (System.currentTimeMillis() < deadline) {
            if (p != null && !p.isAlive()) throw new IllegalStateException("sing-box завершился во время проверки соединения: " + lastLines());
            long now = System.currentTimeMillis();
            int attemptBudget = (int) Math.max(250, Math.min(1800, deadline - now));
            ConnectionProbe.Result result = ConnectionProbe.probe(tun, mixedPort, attemptBudget);
            attempts++;
            if (result.success) {
                store.addLog(1, "Проверка интернета пройдена за " + (System.currentTimeMillis() - started) + " мс (попыток: " + attempts + ")");
                return;
            }
            lastDetail = result.detail();
            long remain = deadline - System.currentTimeMillis();
            if (remain <= 0) break;
            try { Thread.sleep(Math.min(120, remain)); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException("Проверка соединения прервана"); }
        }
        store.addLog(2, "Проверка интернета не прошла за " + (System.currentTimeMillis() - started) + " мс: " + lastDetail);
        throw new IllegalStateException(ConnectionProbe.timeoutMessage(tun, lastDetail));
    }

    private void startStats() {
        Thread t = new Thread(() -> {
            long lastAt = System.currentTimeMillis();
            long lastDown = 0, lastUp = 0;
            boolean died = false;
            while (phase == Phase.CONNECTED && !Thread.currentThread().isInterrupted()) {
                Process watched = process;
                if (watched == null || !watched.isAlive()) { died = true; break; }
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + clashPort + "/connections").openConnection();
                    c.setConnectTimeout(800); c.setReadTimeout(1200);
                    c.setRequestProperty("Authorization", "Bearer artisha-desktop");
                    try {
                        if (c.getResponseCode() == 200) {
                            Map<String, Object> m = Json.object(Json.parse(readAll(c.getInputStream())));
                            long down = Json.lng(m.get("downloadTotal"));
                            long up = Json.lng(m.get("uploadTotal"));
                            long now = System.currentTimeMillis();
                            double dt = Math.max(0.2, (now - lastAt) / 1000.0);
                            if (down >= lastDown) downloadBytesPerSec = (long) ((down - lastDown) / dt);
                            if (up >= lastUp) uploadBytesPerSec = (long) ((up - lastUp) / dt);
                            downloadTotal = Math.max(downloadTotal, down);
                            uploadTotal = Math.max(uploadTotal, up);
                            lastDown = down; lastUp = up; lastAt = now;
                            notifyListeners();
                        }
                    } finally { c.disconnect(); }
                } catch (Exception ignored) {}
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
            }
            if (died) {
                store.addLog(3, "sing-box неожиданно завершился — восстанавливаю сетевые настройки");
                disconnect();
            }
        }, "sing-box-stats");
        t.setDaemon(true);
        statsThread = t;
        t.start();
    }

    private String lastLines() {
        synchronized (recent) {
            if (recent.isEmpty()) return "нет вывода sing-box";
            StringBuilder b = new StringBuilder();
            int skip = Math.max(0, recent.size() - 3);
            int i = 0;
            for (String s : recent) { if (i++ >= skip) { if (b.length() > 0) b.append(" | "); b.append(s.trim()); } }
            return b.toString();
        }
    }

    private static String firstLine(String s) {
        if (s == null) return "";
        for (String line : s.split("\\R")) if (!line.trim().isEmpty()) return line.trim();
        return s.trim();
    }

    private static boolean portOpen(int port) {
        try (Socket socket = new Socket()) { socket.connect(new InetSocketAddress("127.0.0.1", port), 250); return true; }
        catch (Exception e) { return false; }
    }

    /** Stops the child and waits for the OS to close its listeners before a reconnect starts. */
    private static void stopProcess(Process p, long graceMs) {
        if (p == null) return;
        try {
            p.destroy();
            if (p.waitFor(graceMs, TimeUnit.MILLISECONDS)) return;
            if (p.isAlive()) {
                p.destroyForcibly();
                p.waitFor(2000, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        catch (Exception ignored) { try { p.destroyForcibly(); } catch (Exception ignored2) {} }
    }

    private boolean clashReady() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + clashPort + "/connections").openConnection();
            c.setConnectTimeout(250); c.setReadTimeout(400);
            c.setRequestProperty("Authorization", "Bearer artisha-desktop");
            int code = c.getResponseCode(); c.disconnect();
            return code == 200;
        } catch (Exception e) { return false; }
    }

    private static String readAll(java.io.InputStream input) throws Exception {
        try (java.io.InputStream in = input; java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) >= 0) { out.write(buf, 0, n); if (out.size() > 4 * 1024 * 1024) break; }
            return out.toString(StandardCharsets.UTF_8);
        }
    }
}
