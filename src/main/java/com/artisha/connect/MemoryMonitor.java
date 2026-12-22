package com.artisha.connect;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;

/** Live RAM sample: JVM heap/non-heap for the app plus physical memory counters for Windows. */
public final class MemoryMonitor {
    private MemoryMonitor() {}

    public static final class Snapshot {
        public final long appUsedBytes;
        public final long totalBytes;
        public final long usedBytes;
        public final long freeBytes;
        public Snapshot(long app, long total, long used, long free) { appUsedBytes = app; totalBytes = total; usedBytes = used; freeBytes = free; }
        public float usedFraction() { return totalBytes > 0 ? Math.max(0f, Math.min(1f, usedBytes / (float) totalBytes)) : 0f; }
    }

    public static Snapshot sample() {
        long app = 0L, total = 0L, free = 0L;
        try {
            MemoryMXBean bean = ManagementFactory.getMemoryMXBean();
            MemoryUsage heap = bean.getHeapMemoryUsage();
            MemoryUsage nonHeap = bean.getNonHeapMemoryUsage();
            app = Math.max(0L, heap.getUsed()) + Math.max(0L, nonHeap.getUsed());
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
        return new Snapshot(app, total, used, free);
    }
}
