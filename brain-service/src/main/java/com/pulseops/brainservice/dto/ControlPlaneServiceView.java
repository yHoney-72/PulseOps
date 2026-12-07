package com.pulseops.brainservice.dto;

import java.time.Instant;
import java.util.List;

public record ControlPlaneServiceView(
        String serviceName,
        String state,
        int instanceCount,
        int healthyInstances,
        Instant latestHeartbeatAt,
        List<ControlPlaneInstanceView> instances) {
}
