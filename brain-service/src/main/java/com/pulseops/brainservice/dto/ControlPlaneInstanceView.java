package com.pulseops.brainservice.dto;

import java.time.Instant;

public record ControlPlaneInstanceView(
        String serviceName,
        String instanceId,
        String host,
        String hostIp,
        int port,
        long pid,
        String runtimeType,
        String javaVersion,
        String javaVendor,
        String registrationState,
        String availability,
        Instant lastHeartbeatAt,
        HealthEvidence health,
        DiagnosticAvailability diagnostics) {

    public record HealthEvidence(String state, Instant checkedAt) {
    }

    public record DiagnosticAvailability(
            boolean health,
            boolean runtime,
            boolean logs,
            boolean exceptions,
            boolean metrics,
            Instant latestSnapshotAt,
            String observabilityState) {
    }
}
