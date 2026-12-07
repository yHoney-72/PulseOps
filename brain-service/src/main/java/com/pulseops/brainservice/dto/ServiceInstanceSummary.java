package com.pulseops.brainservice.dto;

import java.time.Instant;

public record ServiceInstanceSummary(
        String instanceId,
        String runtimeType,
        String host,
        int port,
        String containerName,
        String status,
        Instant lastHeartbeatAt,
        boolean active) {
}
