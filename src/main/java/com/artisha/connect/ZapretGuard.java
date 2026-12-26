package com.artisha.connect;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Safe hand-off between Zapret/GoodbyeDPI (WinDivert based DPI bypass) and VPN.
 *
 * On Windows Zapret injects packets with WinDivert and commonly runs as winws.exe behind
 * a service. Two engines fighting over the same flow makes connections silently fail. This
 * guard snapshots the detected services/standalone processes plus the per-user Internet
 * Settings registry key, stops the DPI bypass, temporarily resets proxy/DNS state, and can
 * put everything back exactly as it was when the VPN is disconnected.
 */
public final class ZapretGuard {
    private final Store store;
    private final Path stateFile;
    private final Path internetSettingsBackup;
    private static final String INTERNET_KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings";

    public ZapretGuard(Store store) {
        this.store = store;
        this.stateFile = store.dataDir.resolve("zapret-paused-state.json");
        this.internetSettingsBackup = store.dataDir.resolve("zapret-internet-settings.reg");
    }

    public synchronized boolean isPaused() { return Files.isRegularFile(stateFile); }

    /** Called from Engine constructor: after a crash put Zapret/network settings back. */
    public synchronized void recoverStale() {
        if (!Platform.isWindows()) return;
        if (!Files.isRegularFile(stateFile)) return;
        store.addLog(2, "Найден незавершённый режим паузы Zapret — возвращаю его после прошлого запуска");
        restore();
    }

    /**
     * Queries and suspends Zapret/GoodbyeDPI. Returns true if there was something to pause.
     * Throws when a running service/process cannot be stopped so Engine can show the reason.
     */
    public synchronized boolean suspendForVpn() {
        if (!Platform.isWindows()) return false;
        if (isPaused()) return true;
        List<Map<String, Object>> services = queryServices();
        List<Map<String, Object>> processes = queryProcesses();
        List<Map<String, Object>> runningServices = new ArrayList<>();
        for (Map<String, Object> svc : services) {
            if ("running".equalsIgnoreCase(Json.str(svc.get("state")))) runningServices.add(svc);
        }
        if (runningServices.isEmpty() && processes.isEmpty()) return false;

        Map<String, Object> state = new LinkedHashMap<>();
        state.put("createdAt", System.currentTimeMillis());
        state.put("services", runningServices);
        List<Map<String, Object>> savedProcesses = new ArrayList<>();
        for (Map<String, Object> proc : processes) {
            Map<String, Object> saved = new LinkedHashMap<>(proc);
            long pid = Json.lng(proc.get("pid"));
            String rawLine = Json.str(proc.get("command"));
            String exe = Json.str(proc.get("path"));
            List<String> argList = new ArrayList<>();
            boolean argsCaptured = false;
            try {
                ProcessHandle ph = ProcessHandle.of(pid).orElse(null);
                if (ph != null) {
                    ProcessHandle.Info info = ph.info();
                    String fromInfo = info.command().orElse("");
                    if (!fromInfo.isEmpty()) exe = fromInfo;
                    String[] args = info.arguments().orElse(null);
                    if (args != null && args.length > 0) {
                        for (String a : args) argList.add(a);
                        argsCaptured = true;
                    }
                }
            } catch (Throwable ignored) {}
            // ProcessHandle.Info.arguments() is often empty on Windows. Fall back to the full
            // command line returned by Win32_Process and parse it so standalone winws can be
            // launched again with its real flags (otherwise it exits immediately after restore).
            if (!argsCaptured && !rawLine.isEmpty()) {
                List<String> parsed = splitWindowsCommandLine(rawLine);
                if (!parsed.isEmpty()) {
                    if (exe.isEmpty()) exe = parsed.get(0);
                    argList = new ArrayList<>(parsed.subList(1, parsed.size()));
                }
            }
            saved.put("command", exe);
            saved.put("commandLine", rawLine);
            if (!argList.isEmpty()) saved.put("args", argList); else saved.remove("args");
            savedProcesses.add(saved);
        }
        state.put("processes", savedProcesses);

        // Save the whole per-user Internet Settings key (ProxyEnable/ProxyServer/ProxyOverride/
        // AutoConfigURL/PAC and the other WinINet values) before temporarily clearing the proxy.
        try { snapshotInternetSettings(); } catch (Throwable t) { store.addLog(2, "Zapret: не удалось сохранить настройки прокси: " + t.getMessage()); }
        try {
            Files.writeString(stateFile, Json.pretty(state), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось сохранить состояние Zapret: " + e.getMessage());
        }

        boolean stoppedAny = false;
        for (Map<String, Object> svc : runningServices) {
            String name = Json.str(svc.get("name"));
            if (name.isEmpty()) continue;
            run(java.util.Arrays.asList("sc.exe", "stop", name), 8000);
            waitServiceStopped(name);
            stoppedAny = true;
            store.addLog(1, "Zapret: служба «" + name + "» остановлена");
        }
        for (Map<String, Object> proc : savedProcesses) {
            long pid = Json.lng(proc.get("pid"));
            try {
                ProcessHandle h = ProcessHandle.of(pid).orElse(null);
                if (h != null && h.isAlive()) { h.destroyForcibly(); stoppedAny = true; }
            } catch (Throwable ignored) {}
        }
        try { Thread.sleep(450); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        List<Map<String, Object>> left = queryProcesses();
        if (!left.isEmpty()) {
            // A service may have spawned a fresh worker between the first query and stop.
            for (Map<String, Object> proc : left) {
                try {
                    ProcessHandle h = ProcessHandle.of(Json.lng(proc.get("pid"))).orElse(null);
                    if (h != null && h.isAlive()) h.destroyForcibly();
                } catch (Throwable ignored) {}
            }
            try { Thread.sleep(300); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            if (!queryProcesses().isEmpty()) {
                store.addLog(3, "Zapret не удалось остановить полностью. Запустите Artisha Connect от имени администратора");
                throw new IllegalStateException("Не удалось остановить Zapret. Запустите Artisha Connect от имени администратора и повторите подключение.");
            }
        }

        // Temporarily return normal (non-Zapret) networking. The full previous registry state
        // is returned in restore(); DNS is flushed on both transitions.
        try { if (Files.isRegularFile(internetSettingsBackup)) resetInternetProxy(); } catch (Throwable t) { store.addLog(2, "Zapret: сброс прокси: " + t.getMessage()); }
        run(java.util.Arrays.asList("ipconfig.exe", "/flushdns"), 5000);
        run(java.util.Arrays.asList("netsh.exe", "winhttp", "reset", "proxy"), 5000);
        store.addLog(1, "Zapret приостановлен (" + savedProcesses.size() + " проц., " + runningServices.size() + " служб); прокси и DNS-кеш сброшены");
        return stoppedAny || !runningServices.isEmpty() || !savedProcesses.isEmpty();
    }

    /** Returns the suspended Zapret services/processes and the original network registry state. */
    public synchronized boolean restore() {
        if (!Platform.isWindows()) return true;
        if (!Files.isRegularFile(stateFile)) return true;
        Map<String, Object> state;
        try { state = Json.object(Json.parse(Files.readString(stateFile, StandardCharsets.UTF_8))); }
        catch (Exception e) { store.addLog(3, "Zapret: не удалось прочитать сохранённое состояние: " + e.getMessage()); return false; }

        try { if (Files.isRegularFile(internetSettingsBackup)) importInternetSettings(); } catch (Throwable t) { store.addLog(2, "Zapret: возврат настроек прокси: " + t.getMessage()); }
        run(java.util.Arrays.asList("ipconfig.exe", "/flushdns"), 5000);
        run(java.util.Arrays.asList("netsh.exe", "winhttp", "import", "proxy", "source=ie"), 5000);

        boolean ok = true;
        List<Map<String, Object>> services = asMaps(state.get("services"));
        for (Map<String, Object> svc : services) {
            String name = Json.str(svc.get("name"));
            if (name.isEmpty()) continue;
            if (!serviceRunning(name)) run(java.util.Arrays.asList("sc.exe", "start", name), 8000);
        }
        try { Thread.sleep(700); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }

        for (Map<String, Object> proc : asMaps(state.get("processes"))) {
            String command = Json.str(proc.get("command"));
            if (command.isEmpty()) command = Json.str(proc.get("path"));
            if (command.isEmpty() || !Files.isRegularFile(Path.of(command))) { ok = false; continue; }
            if (processWithCommandRunning(command)) continue; // already restarted by its Windows service
            List<String> cmd = new ArrayList<>();
            cmd.add(command);
            for (Object a : Json.array(proc.get("args"))) cmd.add(Json.str(a));
            try {
                ProcessBuilder pb = new ProcessBuilder(cmd);
                Path parent = Path.of(command).getParent();
                if (parent != null) pb.directory(parent.toFile());
                pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
                pb.redirectError(ProcessBuilder.Redirect.DISCARD);
                Process again = pb.start();
                try { Thread.sleep(300); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                if (!again.isAlive()) {
                    ok = false;
                    store.addLog(3, "Zapret: процесс " + Path.of(command).getFileName() + " завершился сразу после запуска");
                } else {
                    store.addLog(1, "Zapret: процесс возвращён — " + Path.of(command).getFileName());
                }
            } catch (Exception e) { ok = false; store.addLog(3, "Zapret: не удалось вернуть процесс " + Path.of(command).getFileName() + ": " + e.getMessage()); }
        }
        if (!ok) {
            store.addLog(3, "Zapret пока не вернулся полностью — подробности в журнале");
            return false;
        }
        try { Files.deleteIfExists(stateFile); Files.deleteIfExists(internetSettingsBackup); } catch (Exception ignored) {}
        store.addLog(1, "Функционал Zapret возвращён; временные сетевые настройки восстановлены");
        return true;
    }

    private static List<String> splitWindowsCommandLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') { quotes = !quotes; continue; }
            if (Character.isWhitespace(c) && !quotes) {
                if (cur.length() > 0) { out.add(cur.toString()); cur.setLength(0); }
            } else cur.append(c);
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    public static List<Map<String, Object>> asMaps(Object value) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (value instanceof List<?>) {
            for (Object o : (List<?>) value) if (o instanceof Map<?, ?>) out.add(Json.object(o));
        } else if (value instanceof Map<?, ?>) out.add(Json.object(value));
        return out;
    }

    // ------------------------------------------------------------------ detection

    private static final String PS_QUERY = """
        $ErrorActionPreference = 'SilentlyContinue'
        $ProgressPreference = 'SilentlyContinue'
        [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
        $p = @(Get-CimInstance Win32_Process | Where-Object { $_.Name -match '^(winws\\d*|goodbyedpi.*|zapret.*|byedpi.*)\\.exe$' } | ForEach-Object { [pscustomobject]@{ pid=[int]$_.ProcessId; name=[string]$_.Name; path=[string]$_.ExecutablePath; command=[string]$_.CommandLine } })
        $s = @(Get-CimInstance Win32_Service | Where-Object { $_.Name -match '(zapret|winws|goodbyedpi|byedpi)' -or $_.PathName -match '(winws|zapret|goodbyedpi|byedpi)' } | ForEach-Object { [pscustomobject]@{ name=[string]$_.Name; state=[string]$_.State; path=[string]$_.PathName } })
        [pscustomobject]@{ processes=$p; services=$s } | ConvertTo-Json -Depth 4 -Compress
        """;

    private List<Map<String, Object>> queryProcesses() { return queryTargets().get("processes"); }
    private List<Map<String, Object>> queryServices() { return queryTargets().get("services"); }

    private Map<String, List<Map<String, Object>>> queryTargets() {
        Map<String, List<Map<String, Object>>> empty = new LinkedHashMap<>();
        empty.put("processes", new ArrayList<>());
        empty.put("services", new ArrayList<>());
        try {
            ProcessBuilder pb = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-EncodedCommand",
                Base64.getEncoder().encodeToString(PS_QUERY.getBytes(StandardCharsets.UTF_16LE)));
            // Do not merge stderr: Windows PowerShell writes CLIXML progress records there,
            // which would make stdout JSON unparsable. Stdout only is our machine-readable channel.
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process proc = pb.start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> { try (InputStream in = proc.getInputStream()) { in.transferTo(out); } catch (Exception ignored) {} }, "artisha-zapret-probe");
            reader.setDaemon(true); reader.start();
            boolean finished = proc.waitFor(10, TimeUnit.SECONDS);
            if (!finished) { proc.destroyForcibly(); return empty; }
            reader.join(1000);
            String text = out.toString(StandardCharsets.UTF_8).trim();
            int start = text.indexOf('{'); if (start < 0) return empty;
            Map<String, Object> root = Json.object(Json.parse(text.substring(start)));
            empty.put("processes", asMaps(root.get("processes")));
            empty.put("services", asMaps(root.get("services")));
        } catch (Throwable ignored) {}
        return empty;
    }

    private boolean serviceRunning(String name) {
        for (Map<String, Object> svc : queryServices()) {
            if (name.equalsIgnoreCase(Json.str(svc.get("name"))) && "running".equalsIgnoreCase(Json.str(svc.get("state")))) return true;
        }
        return false;
    }

    private void waitServiceStopped(String name) {
        long until = System.currentTimeMillis() + 4000;
        while (System.currentTimeMillis() < until) {
            if (!serviceRunning(name)) return;
            try { Thread.sleep(200); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); return; }
        }
    }

    private boolean processWithCommandRunning(String command) {
        try {
            return ProcessHandle.allProcesses().anyMatch(h -> {
                try { return h.info().command().map(c -> c.equalsIgnoreCase(command)).orElse(false); }
                catch (Throwable ignored) { return false; }
            });
        } catch (Throwable ignored) { return false; }
    }

    // ------------------------------------------------------------------ network snapshot

    private void snapshotInternetSettings() throws Exception {
        Files.deleteIfExists(internetSettingsBackup);
        run(java.util.Arrays.asList("reg.exe", "export", INTERNET_KEY, internetSettingsBackup.toAbsolutePath().toString(), "/y"), 6000);
    }

    private void resetInternetProxy() {
        run(java.util.Arrays.asList("reg.exe", "add", INTERNET_KEY, "/v", "ProxyEnable", "/t", "REG_DWORD", "/d", "0", "/f"), 5000);
        run(java.util.Arrays.asList("reg.exe", "delete", INTERNET_KEY, "/v", "AutoConfigURL", "/f"), 5000);
        run(java.util.Arrays.asList("reg.exe", "delete", INTERNET_KEY, "/v", "AutoDetect", "/f"), 5000);
    }

    private void importInternetSettings() throws Exception {
        CmdResult r = run(java.util.Arrays.asList("reg.exe", "import", internetSettingsBackup.toAbsolutePath().toString()), 6000);
        if (r.exit != 0) throw new Exception(r.output.trim());
    }

    private static final class CmdResult { final int exit; final String output; CmdResult(int exit, String output) { this.exit = exit; this.output = output; } }

    private static CmdResult run(List<String> command, long timeoutMs) {
        try {
            Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> { try (InputStream in = p.getInputStream()) { in.transferTo(out); } catch (Exception ignored) {} }, "artisha-zapret-cmd");
            reader.setDaemon(true); reader.start();
            boolean finished = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) { p.destroyForcibly(); return new CmdResult(-1, ""); }
            reader.join(800);
            return new CmdResult(p.exitValue(), out.toString(StandardCharsets.UTF_8));
        } catch (Exception e) { return new CmdResult(-1, e.getMessage() == null ? "" : e.getMessage()); }
    }
}
