package com.pulseops.starter.healing;

import com.pulseops.starter.chaos.PulseOpsChaosService;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationContext;

public class PulseOpsLiveHealingService {

    public static final int DEFAULT_MAX_CONCURRENT_REQUESTS = 1000;

    private final ApplicationContext applicationContext;
    private final PulseOpsChaosService chaosService;
    private volatile Semaphore throttleSemaphore =
            new Semaphore(DEFAULT_MAX_CONCURRENT_REQUESTS, true);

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
        System.gc();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("heapBeforeMb", heapBeforeMb);
        result.put("heapAfterMb", usedHeapMb());
        return result;
    }

    public void applyTrafficThrottle(int maxConcurrentRequests) {
        throttleSemaphore = new Semaphore(Math.max(0, maxConcurrentRequests), true);
    }

    public void resetHealingControls() {
        throttleSemaphore = new Semaphore(DEFAULT_MAX_CONCURRENT_REQUESTS, true);
    }

    public Semaphore getThrottleSemaphore() {
        return throttleSemaphore;
    }

    public long usedHeapMb() {
        Runtime runtime = Runtime.getRuntime();
        return (runtime.totalMemory() - runtime.freeMemory()) / 1024 / 1024;
    }
}
