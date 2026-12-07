package com.pulseops.brainservice.dto;

import java.time.Instant;
import java.util.Map;

public record ObservabilitySnapshot(
        int schemaVersion,
        String serviceName,
        String instanceId,
        Instant collectedAt,
        Map<String, Double> metrics) {
}
