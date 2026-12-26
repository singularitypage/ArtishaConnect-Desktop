package com.artisha.connect;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Live RAM sample: real Windows working set (Task Manager-style) plus physical memory counters. */
public final class MemoryMonitor {
    private MemoryMonitor() {}

    public static final class Snapshot {
        /** Working set of the app process tree; on a normal Windows run this is the Task Manager value. */
        public final long appUsedBytes;
        public final long totalBytes;
        public final long usedBytes;
        public final long freeBytes;
        public final long jvmUsedBytes;
        public final long privateBytes;
        public final int processCount;
        public final boolean taskManagerSample;

        /** Convenience constructor for demos/tests. */
        public Snapshot(long app, long total, long used, long free) {
            this(app, total, used, free, app, app, 1, true);
        }

        public Snapshot(long app, long total, long used, long free, long jvm, long privateBytes, int processCount, boolean taskManagerSample) {
            this.appUsedBytes = app; this.totalBytes = total; this.usedBytes = used; this.freeBytes = free;
            this.jvmUsedBytes = jvm; this.privateBytes = privateBytes; this.processCount = processCount; this.taskManagerSample = taskManagerSample;
        }

        public float usedFraction() { return totalBytes > 0 ? Math.max(0f, Math.min(1f, usedBytes / (float) totalBytes)) : 0f; }
    }

    public static Snapshot sample() {
        long jvm = 0L, total = 0L, free = 0L;
        try {
            MemoryMXBean bean = ManagementFactory.getMemoryMXBean();
            MemoryUsage heap = bean.getHeapMemoryUsage();
            MemoryUsage nonHeap = bean.getNonHeapMemoryUsage();
            jvm = Math.max(0L, heap.getUsed()) + Math.max(0L, nonHeap.getUsed());
        } catch (Throwable ignored) {}
        try {
            java.lang.management.OperatingSystemMXBean raw = ManagementFactory.getOperatingSystemMXBean();
            if (raw instanceof com.sun.management.OperatingSystemMXBean) {
                com.sun.management.OperatingSystemMXBean os = (com.sun.management.OperatingSystemMXBean) raw;
                total = os.getTotalMemorySize();
                free = os.getFreeMemorySize();
            }
        } catch (Throwable ignored) {}
        long used = Math.max(0L, total - free);
        ProcessMemory pm = Platform.isWindows() ? queryWindowsProcessMemory() : queryLinuxProcessMemory();
        long workingSet = pm == null ? jvm : pm.workingSet;
        long privateBytes = pm == null ? jvm : pm.privateBytes;
        int count = pm == null ? 1 : pm.count;
        boolean real = pm != null && pm.workingSet > 0;
        return new Snapshot(workingSet, total, used, free, jvm, privateBytes, count, real);
    }

    private static final class ProcessMemory {
        long workingSet, privateBytes; int count;
    }

    /**
     * Asks the tiny bundled GUI-subsystem helper for GetProcessMemoryInfo-equivalent WorkingSet64 /
     * PrivateMemorySize64 of this app (current process + descendants such as sing-box + the
     * Artisha Connect jpackage launcher parent). Unlike JVM heap+non-heap this includes native
     * JVM/JavaFX/Windows overhead and therefore matches Task Manager memory consumption.
     */
    private static ProcessMemory queryWindowsProcessMemory() {
        try {
            Path helper = CoreService.resource("bin").resolve("ArtishaMemProbe.exe");
            if (!java.nio.file.Files.isRegularFile(helper)) return null;
            Set<Long> pids = new LinkedHashSet<>();
            pids.add(ProcessHandle.current().pid());
            try { ProcessHandle.current().descendants().forEach(h -> pids.add(h.pid())); } catch (Throwable ignored) {}
            try {
                ProcessHandle parent = ProcessHandle.current().parent().orElse(null);
                if (parent != null) {
                    String cmd = parent.info().command().orElse("");
                    String name = cmd.replace('\\', '/');
                    int slash = name.lastIndexOf('/');
                    if (slash >= 0) name = name.substring(slash + 1);
                    if (name.toLowerCase(Locale.ROOT).startsWith("artisha connect")) pids.add(parent.pid());
                }
            } catch (Throwable ignored) {}
            List<String> command = new ArrayList<>();
            command.add(helper.toAbsolutePath().toString());
            for (Long pid : pids) command.add(String.valueOf(pid));
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line; while ((line = reader.readLine()) != null) out.append(line).append('\n');
            }
            if (!process.waitFor(2, TimeUnit.SECONDS)) { process.destroyForcibly(); return null; }
            String[] lines = out.toString().trim().split("\\R");
            if (lines.length < 3) return null;
            ProcessMemory pm = new ProcessMemory();
            pm.workingSet = Long.parseLong(lines[0].trim());
            pm.privateBytes = Long.parseLong(lines[1].trim());
            pm.count = Integer.parseInt(lines[2].trim());
            return pm.count > 0 ? pm : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Linux /proc equivalent: RSS of this JVM, bundled sing-box and the launcher shell. */
    private static ProcessMemory queryLinuxProcessMemory() {
        try {
            Set<Long> pids = new LinkedHashSet<>();
            long self = ProcessHandle.current().pid(); pids.add(self);
            try { ProcessHandle.current().descendants().forEach(h -> pids.add(h.pid())); } catch (Throwable ignored) {}
            try {
                ProcessHandle parent = ProcessHandle.current().parent().orElse(null);
                if (parent != null && parent.info().command().orElse("").toLowerCase(Locale.ROOT).contains("artisha")) pids.add(parent.pid());
            } catch (Throwable ignored) {}
            long rssKb = 0; int count = 0;
            for (Long pid : pids) {
                Path status = java.nio.file.Paths.get("/proc", String.valueOf(pid), "status");
                try {
                    for (String line : java.nio.file.Files.readAllLines(status, StandardCharsets.UTF_8)) {
                        if (line.startsWith("VmRSS:")) {
                            String[] parts = line.trim().split("\\s+");
                            if (parts.length >= 2) { rssKb += Long.parseLong(parts[1]); count++; }
                            break;
                        }
                    }
                } catch (Exception ignored) {}
            }
            if (count == 0 || rssKb <= 0) return null;
            ProcessMemory pm = new ProcessMemory();
            pm.workingSet = rssKb * 1024L; pm.privateBytes = pm.workingSet; pm.count = count;
            return pm;
        } catch (Throwable ignored) { return null; }
    }
}
