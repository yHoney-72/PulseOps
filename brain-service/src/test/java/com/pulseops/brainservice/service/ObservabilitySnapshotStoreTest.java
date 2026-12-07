package com.pulseops.brainservice.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulseops.brainservice.dto.ObservabilitySnapshot;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ObservabilitySnapshotStoreTest {

    @Test
    void retainsOnlyTheLatestSnapshotPerInstanceAndIgnoresOutOfOrderData() {
        ObservabilitySnapshotStore store = new ObservabilitySnapshotStore();
        Instant firstTime = Instant.now();
        ObservabilitySnapshot first = snapshot("instance-a", firstTime, 1.0);
        ObservabilitySnapshot latest = snapshot("instance-a", firstTime.plusSeconds(1), 2.0);
        ObservabilitySnapshot stale = snapshot("instance-a", firstTime.minusSeconds(1), 3.0);

        assertThat(store.put(first)).isTrue();
        assertThat(store.put(latest)).isTrue();
        assertThat(store.put(stale)).isTrue();

        assertThat(store.get("instance-a")).contains(latest);
        assertThat(store.get("instance-b")).isEmpty();
    }

    @Test
    void boundsNumberOfCachedInstances() {
        ObservabilitySnapshotStore store = new ObservabilitySnapshotStore();
        Instant now = Instant.now();
        for (int i = 0; i < 1_000; i++) {
            assertThat(store.put(snapshot("instance-" + i, now, i)))
                    .as("instance %s should fit in the bounded cache", i)
                    .isTrue();
        }

        assertThat(store.put(snapshot("instance-overflow", now, 1_001.0))).isFalse();
    }

    private ObservabilitySnapshot snapshot(String instanceId, Instant collectedAt, double value) {
        return new ObservabilitySnapshot(
                1, "metrics-consumer", instanceId, collectedAt, Map.of("jvm.threads.live", value));
    }
}
