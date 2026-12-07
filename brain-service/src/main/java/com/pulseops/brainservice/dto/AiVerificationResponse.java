package com.pulseops.brainservice.dto;

import java.time.Instant;

public record AiVerificationResponse(
        boolean success,
        String provider,
        String model,
        Instant checkedAt,
        String errorCode,
        String message) {
}
