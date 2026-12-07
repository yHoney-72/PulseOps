package com.pulseops.brainservice.dto;

public record AiConfigurationView(
        boolean enabled,
        String provider,
        String model,
        boolean apiKeyConfigured,
        boolean customEndpointConfigured,
        double temperature,
        long connectTimeoutMs,
        long responseTimeoutMs) {
}
