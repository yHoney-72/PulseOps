package com.pulseops.starter.diagnostics;

import java.time.Instant;
import java.util.Map;

public record PulseOpsMetricsSnapshot(
        int schemaVersion,
        String serviceName,
        String instanceId,
        Instant collectedAt,
        Map<String, Double> metrics) {

    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_METRICS = 128;
    public static final int MAX_PAYLOAD_BYTES = 64 * 1024;
}
