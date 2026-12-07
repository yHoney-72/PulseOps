package com.pulseops.brainservice.dto;

import java.time.Instant;
import java.util.Map;

public record ManualActionHistoryView(
        String target,
        String actor,
        String actionType,
        boolean successful,
        int httpStatus,
        Map<String, Object> request,
        Map<String, Object> outcome,
        Instant occurredAt) {
}
