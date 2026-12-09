package com.pulseops.starter.healing;

import com.pulseops.starter.chaos.PulseOpsChaosService;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationContext;

public class PulseOpsLiveHealingService {

    public static final int DEFAULT_MAX_CONCURRENT_REQUESTS = 1000;

    private final ApplicationContext applicationContext;
    private final PulseOpsChaosService chaosService;
    private final AtomicInteger maxConcurrentRequests =
            new AtomicInteger(DEFAULT_MAX_CONCURRENT_REQUESTS);
    private final AtomicInteger inFlightRequests = new AtomicInteger(0);

    public PulseOpsLiveHealingService(ApplicationContext applicationContext,
                                      PulseOpsChaosService chaosService) {
        this.applicationContext = applicationContext;
        this.chaosService = chaosService;
    }

    public Map<String, Object> flushCachesAndGc() {
        long heapBeforeMb = usedHeapMb();
        try {
            Map<String, CacheManager> cacheManagers =
                    applicationContext.getBeansOfType(CacheManager.class);
            cacheManagers.values().forEach(cacheManager ->
                    cacheManager.getCacheNames().forEach(cacheName -> {
                        var cache = cacheManager.getCache(cacheName);
                        if (cache != null) {
                            cache.clear();
                        }
                    }));
        } catch (RuntimeException ignored) {
            // CacheManager is optional in host microservices.
        }
        chaosService.clearMemoryBallast();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("heapBeforeMb", heapBeforeMb);
        result.put("heapAfterMb", usedHeapMb());
        return result;
    }

    public void applyTrafficThrottle(int maxConcurrentRequests) {
        this.maxConcurrentRequests.set(Math.max(0, maxConcurrentRequests));
    }

    public void resetHealingControls() {
        this.maxConcurrentRequests.set(DEFAULT_MAX_CONCURRENT_REQUESTS);
    }

    public boolean tryAcquireRequestSlot() {
        while (true) {
            int current = inFlightRequests.get();
            int limit = maxConcurrentRequests.get();
            if (current >= limit) {
                return false;
            }
            if (inFlightRequests.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    public void releaseRequestSlot() {
        inFlightRequests.updateAndGet(current -> Math.max(0, current - 1));
    }

    public int getMaxConcurrentRequests() {
        return maxConcurrentRequests.get();
    }

    public int getInFlightRequests() {
        return inFlightRequests.get();
    }

    public int getAvailableRequestSlots() {
        return Math.max(0, maxConcurrentRequests.get() - inFlightRequests.get());
    }

    public long usedHeapMb() {
        Runtime runtime = Runtime.getRuntime();
        return (runtime.totalMemory() - runtime.freeMemory()) / 1024 / 1024;
    }
}
