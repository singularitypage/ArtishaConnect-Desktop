package com.artisha.connect;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** JSON persistence for desktop settings and subscriptions (no Android dependencies). */
public final class Store {
    public final Path dataDir;
    public final Path dataFile;
    public Models.AppData data = new Models.AppData();
    public final List<LogEntry> logs = Collections.synchronizedList(new ArrayList<>());
    private java.util.function.Consumer<String> logSink = s -> {};

    public static final class LogEntry {
        public final long timestamp;
        public final int level; // 1 info, 2 warn, 3 error
        public final String message;
        public LogEntry(long timestamp, int level, String message) { this.timestamp = timestamp; this.level = level; this.message = message; }
    }

    public Store(Path dataDir) {
        this.dataDir = dataDir;
        this.dataFile = dataDir.resolve("desktop-data.json");
        try { Files.createDirectories(dataDir); } catch (Exception ignored) {}
        load();
    }

    public static Store defaultStore() {
        String prop = System.getProperty("artisha.dataDir", "").trim();
        Path dir;
        if (!prop.isEmpty()) dir = Paths.get(prop);
        else dir = Platform.dataDir();
        if (prop.isEmpty() && !isWritable(dir)) {
            // Sandboxed or restricted environments may forbid %APPDATA%; stay portable instead of failing to save.
            try { dir = CoreService.home().getParent().resolve("data"); } catch (Exception ignored) {}
        }
        return new Store(dir);
    }

    private static boolean isWritable(Path dir) {
        try {
            Files.createDirectories(dir);
            Path probe = dir.resolve(".write-probe");
            Files.writeString(probe, "ok", StandardCharsets.UTF_8);
            Files.deleteIfExists(probe);
            return true;
        } catch (Exception e) { return false; }
    }

    public void setLogSink(java.util.function.Consumer<String> sink) { this.logSink = sink; }

    public void load() {
        try {
            if (Files.isRegularFile(dataFile)) {
                String raw = Files.readString(dataFile, StandardCharsets.UTF_8);
                data = Models.AppData.fromJson(Json.object(Json.parse(raw)));
            }
        } catch (Exception e) {
            try { Files.copy(dataFile, dataDir.resolve("desktop-data.corrupt.json"), StandardCopyOption.REPLACE_EXISTING); } catch (Exception ignored) {}
            data = new Models.AppData();
            addLog(2, "Файл данных повреждён — создан новый профиль");
        }
    }

    public synchronized void save() {
        try {
            Files.createDirectories(dataDir);
            Path tmp = dataFile.resolveSibling(dataFile.getFileName() + ".tmp");
            Files.writeString(tmp, Json.pretty(data.toJson()), StandardCharsets.UTF_8);
            try { Files.move(tmp, dataFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (Exception e) { Files.move(tmp, dataFile, StandardCopyOption.REPLACE_EXISTING); }
        } catch (Exception e) {
            addLog(3, "Не удалось сохранить данные: " + e.getMessage());
        }
    }

    public void addLog(int level, String message) {
        String line = CoreService.redact(message == null ? "" : message);
        LogEntry entry = new LogEntry(System.currentTimeMillis(), level, line);
        logs.add(entry);
        while (logs.size() > 800) logs.remove(0);
        try { logSink.accept(line); } catch (Exception ignored) {}
    }

    public List<LogEntry> snapshotLogs() {
        synchronized (logs) { return new ArrayList<>(logs); }
    }

    public Models.Profile addOrReplaceSubscription(Models.Subscription sub, String preferredSelection) {
        int existing = -1;
        for (int i = 0; i < data.subscriptions.size(); i++) if (data.subscriptions.get(i).id.equals(sub.id)) { existing = i; break; }
        if (existing >= 0) data.subscriptions.set(existing, sub); else data.subscriptions.add(sub);
        Models.Profile first = sub.profiles.isEmpty() ? null : sub.profiles.get(0);
        // Every successful import switches to the subscription that was just added (or re-added).
        // Otherwise an older copy stays selected when a provider rotates the link/credentials;
        // the UI shows the new subscription while the tunnel still uses the dead old profile.
        if (first != null) data.settings.selectedProfileId = first.id;
        if (preferredSelection != null && data.findProfile(preferredSelection) != null) data.settings.selectedProfileId = preferredSelection;
        save();
        return first;
    }

    public void removeSubscription(String id) {
        data.subscriptions.removeIf(s -> s.id.equals(id));
        if (data.findProfile(data.settings.selectedProfileId) == null) {
            Models.Profile p = data.selectedProfile();
            data.settings.selectedProfileId = p == null ? "" : p.id;
        }
        save();
    }

    /**
     * Removes exactly one profile from its subscription. The new hidden-profile tombstone keeps
     * it gone after the next subscription refresh (which would otherwise rebuild the full list).
     * The rest of the subscription stays intact; the selected profile moves to the next available
     * one if the removed row was selected.
     */
    public boolean removeProfile(String profileId) {
        if (profileId == null || profileId.isEmpty()) return false;
        for (Models.Subscription sub : data.subscriptions) {
            Models.Profile found = null;
            for (Models.Profile p : sub.profiles) if (profileId.equals(p.id)) { found = p; break; }
            if (found == null) continue;
            sub.profiles.remove(found);
            if (!sub.hiddenProfileIds.contains(profileId)) sub.hiddenProfileIds.add(profileId);
            if (profileId.equals(data.settings.selectedProfileId)) {
                Models.Profile next = data.selectedProfile();
                data.settings.selectedProfileId = next == null ? "" : next.id;
            }
            save();
            return true;
        }
        return false;
    }
}
