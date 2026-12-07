package com.pulseops.starter.diagnostics;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.core.env.Environment;

public class PulseOpsObservabilityCollector {

    private static final Pattern SAFE_SERVICE_NAME = Pattern.compile("[^\\p{Cntrl}]{1,100}");
    private final Environment environment;
    private final MeterRegistry meterRegistry;

    public PulseOpsObservabilityCollector(
            Environment environment, MeterRegistry meterRegistry) {
        this.environment = environment;
        this.meterRegistry = meterRegistry;
    }

    public PulseOpsMetricsSnapshot collect(String instanceId) {
        String serviceName = environment.getProperty("spring.application.name", "unknown-service");
        if (!SAFE_SERVICE_NAME.matcher(serviceName).matches()) {
            serviceName = "unknown-service";
        }

        Map<String, Double> metrics = new LinkedHashMap<>();
        Runtime runtime = Runtime.getRuntime();
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        MemoryUsage nonHeap = ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage();
        put(metrics, "jvm.memory.heap.used.bytes", heap.getUsed());
        put(metrics, "jvm.memory.heap.committed.bytes", heap.getCommitted());
        put(metrics, "jvm.memory.heap.max.bytes", heap.getMax());
        put(metrics, "jvm.memory.nonheap.used.bytes", nonHeap.getUsed());
        put(metrics, "jvm.memory.nonheap.committed.bytes", nonHeap.getCommitted());
        put(metrics, "jvm.memory.nonheap.max.bytes", nonHeap.getMax());
        put(metrics, "jvm.memory.runtime.max.bytes", runtime.maxMemory());
        put(metrics, "jvm.runtime.available.processors",
                ManagementFactory.getOperatingSystemMXBean().getAvailableProcessors());

        var threads = ManagementFactory.getThreadMXBean();
        put(metrics, "jvm.threads.live", threads.getThreadCount());
        put(metrics, "jvm.threads.daemon", threads.getDaemonThreadCount());
        put(metrics, "jvm.threads.peak", threads.getPeakThreadCount());
        put(metrics, "process.uptime.seconds", ManagementFactory.getRuntimeMXBean().getUptime() / 1000.0);

        long gcCount = 0;
        long gcTimeMs = 0;
        boolean gcCountAvailable = false;
        boolean gcTimeAvailable = false;
        for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (collector.getCollectionCount() >= 0) {
                gcCount += collector.getCollectionCount();
                gcCountAvailable = true;
            }
            if (collector.getCollectionTime() >= 0) {
                gcTimeMs += collector.getCollectionTime();
                gcTimeAvailable = true;
            }
        }
        if (gcCountAvailable) {
            put(metrics, "jvm.gc.collections.count", gcCount);
        }
        if (gcTimeAvailable) {
            put(metrics, "jvm.gc.collection.time.ms", gcTimeMs);
        }

        if (ManagementFactory.getOperatingSystemMXBean()
                instanceof com.sun.management.OperatingSystemMXBean operatingSystem) {
            double processCpuLoad = operatingSystem.getProcessCpuLoad();
            if (Double.isFinite(processCpuLoad) && processCpuLoad >= 0) {
                put(metrics, "process.cpu.usage", processCpuLoad);
            }
            double systemCpuLoad = operatingSystem.getCpuLoad();
            if (Double.isFinite(systemCpuLoad) && systemCpuLoad >= 0) {
                put(metrics, "system.cpu.usage", systemCpuLoad);
            }
            long totalMemory = operatingSystem.getTotalMemorySize();
            long freeMemory = operatingSystem.getFreeMemorySize();
            if (totalMemory > 0) {
                put(metrics, "system.memory.total.bytes", totalMemory);
            }
            if (freeMemory >= 0) {
                put(metrics, "system.memory.free.bytes", freeMemory);
            }
        }

        collectHttpRequestMetrics(metrics);
        return new PulseOpsMetricsSnapshot(
                PulseOpsMetricsSnapshot.SCHEMA_VERSION,
                serviceName,
                instanceId,
                Instant.now(),
                Map.copyOf(metrics));
    }

    private void collectHttpRequestMetrics(Map<String, Double> metrics) {
        if (meterRegistry == null) {
            return;
        }
        long count = 0;
        double durationSeconds = 0;
        boolean foundTimer = false;
        Map<String, Long> statusCounts = new LinkedHashMap<>();
        for (Meter meter : meterRegistry.getMeters()) {
            if (!"http.server.requests".equals(meter.getId().getName())
                    || !(meter instanceof Timer timer)) {
                continue;
            }
            foundTimer = true;
            count += timer.count();
            durationSeconds += timer.totalTime(java.util.concurrent.TimeUnit.SECONDS);
            String status = meter.getId().getTag("status");
            if (status != null && status.matches("[1-5][0-9]{2}")) {
                statusCounts.merge(status, timer.count(), Long::sum);
            }
        }
        if (foundTimer) {
            put(metrics, "http.server.requests.count", count);
            put(metrics, "http.server.requests.duration.seconds", durationSeconds);
        }
        statusCounts.forEach((status, statusCount) ->
                put(metrics, "http.server.requests.status." + status + ".count", statusCount));
    }

    private void put(Map<String, Double> metrics, String name, double value) {
        if (metrics.size() < PulseOpsMetricsSnapshot.MAX_METRICS
                && Double.isFinite(value) && value >= 0) {
            metrics.put(name, value);
        }
    }
}
