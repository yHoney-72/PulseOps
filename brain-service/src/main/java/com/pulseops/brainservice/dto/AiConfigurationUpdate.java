package com.pulseops.brainservice.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record AiConfigurationUpdate(
        @NotNull Boolean enabled,
        @NotBlank
        @Pattern(regexp = "(?i)google-gemini|openai-compatible")
        String provider,
        String baseUrl,
        @NotBlank @jakarta.validation.constraints.Size(max = 200) String model,
        @NotNull @DecimalMin("0.0") @DecimalMax("2.0") Double temperature,
        @NotNull @Min(1) @Max(Integer.MAX_VALUE) Long connectTimeoutMs,
        @NotNull @Min(1) @Max(Integer.MAX_VALUE) Long responseTimeoutMs) {
}
