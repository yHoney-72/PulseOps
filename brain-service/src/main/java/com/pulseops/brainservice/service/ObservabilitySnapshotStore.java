package com.pulseops.brainservice.service;

import com.pulseops.brainservice.dto.ObservabilitySnapshot;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

@Service
public class ObservabilitySnapshotStore {

    private static final int MAX_SNAPSHOTS = 1_000;
    private static final long RETENTION_HOURS = 24;
    private final Map<String, ObservabilitySnapshot> snapshots = new ConcurrentHashMap<>();

    public synchronized boolean canAccept(ObservabilitySnapshot snapshot) {
        Instant cutoff = Instant.now().minus(RETENTION_HOURS, ChronoUnit.HOURS);
        snapshots.entrySet().removeIf(entry -> entry.getValue().collectedAt().isBefore(cutoff));
        return snapshots.containsKey(snapshot.instanceId()) || snapshots.size() < MAX_SNAPSHOTS;
    }

    public synchronized boolean put(ObservabilitySnapshot snapshot) {
        Instant cutoff = Instant.now().minus(RETENTION_HOURS, ChronoUnit.HOURS);
        snapshots.entrySet().removeIf(entry -> entry.getValue().collectedAt().isBefore(cutoff));
        ObservabilitySnapshot previous = snapshots.get(snapshot.instanceId());
        if (previous != null && previous.collectedAt().isAfter(snapshot.collectedAt())) {
            return true;
        }
        if (previous == null && snapshots.size() >= MAX_SNAPSHOTS) {
            return false;
        }
        snapshots.put(snapshot.instanceId(), snapshot);
        return true;
    }

    public synchronized Optional<ObservabilitySnapshot> get(String instanceId) {
        ObservabilitySnapshot snapshot = snapshots.get(instanceId);
        if (snapshot != null
                && snapshot.collectedAt().isBefore(
                        Instant.now().minus(RETENTION_HOURS, ChronoUnit.HOURS))) {
            snapshots.remove(instanceId);
            return Optional.empty();
        }
        return Optional.ofNullable(snapshot);
    }
}
