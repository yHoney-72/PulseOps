package com.pulseops.starter.chaos;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

public class PulseOpsChaosService {

    private volatile long latencyMs;
    private volatile double errorRate;
    private final List<byte[]> memoryBallast = new CopyOnWriteArrayList<>();
    private final Object ballastLock = new Object();

    public void injectLatency(long ms) {
        latencyMs = Math.max(0, ms);
    }

    public void injectErrorRate(double rate) {
        if (!Double.isNaN(rate)) {
            errorRate = Math.max(0.0, Math.min(1.0, rate));
        }
    }

    public void injectMemorySpike(int megabytes) {
        if (megabytes <= 0) {
            return;
        }
        int requested = Math.min(256, megabytes);
        synchronized (ballastLock) {
            int currentMb = memoryBallast.size();
            int toAllocate = Math.min(requested, Math.max(0, 256 - currentMb));
            for (int i = 0; i < toAllocate; i++) {
                memoryBallast.add(new byte[1024 * 1024]);
            }
        }
    }

    public void resetAll() {
        latencyMs = 0;
        errorRate = 0.0;
        clearMemoryBallast();
        System.gc();
    }

    public long getLatencyMs() {
        return latencyMs;
    }

    public double getErrorRate() {
        return errorRate;
    }

    public List<byte[]> getMemoryBallast() {
        synchronized (ballastLock) {
            return new ArrayList<>(memoryBallast);
        }
    }

    public Map<String, Object> getActiveConfiguration() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("latencyMs", latencyMs);
        config.put("errorRate", errorRate);
        config.put("memoryBallastMb", getMemoryBallast().size());
        return config;
    }

    public void clearMemoryBallast() {
        synchronized (ballastLock) {
            memoryBallast.clear();
        }
    }
}
