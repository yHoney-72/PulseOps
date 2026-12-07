package com.pulseops.brainservice.dto;

import java.time.Instant;

public record IncidentSummaryView(
        String incidentId,
        String serviceName,
        String instanceId,
        String triggerType,
        String severity,
        String status,
        Instant triggeredAt,
        Instant acknowledgedAt,
        Instant resolvedAt,
        String detectionReason,
        String evidenceSummary,
        String resolutionNote,
        IncidentDiagnosisView diagnosis) {}
