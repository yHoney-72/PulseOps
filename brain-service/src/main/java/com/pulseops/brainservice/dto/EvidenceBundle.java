package com.pulseops.brainservice.dto;

import java.time.Instant;
import java.util.Map;

public record EvidenceBundle(
        String incidentId,
        String serviceName,
        String severity,
        String healthStatus,
        String recentLogs,
        Map<String, String> metrics,
        Map<String, Object> latestException,
        Instant collectedAt
) {}