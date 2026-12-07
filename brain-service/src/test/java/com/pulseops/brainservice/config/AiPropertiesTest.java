package com.pulseops.brainservice.config;

import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiPropertiesTest {
    @Test
    void leavesAiDisabledUnlessItIsExplicitlyEnabled() {
        assertFalse(new AiProperties().isEnabled());
    }

    @Test
    void acceptsSupportedOpenAiCompatibleConfiguration() {
        AiProperties properties = new AiProperties();
        properties.setProvider("openai-compatible");
        properties.setBaseUrl("http://localhost:9000/v1");
        properties.setApiKey("local-key");

        assertTrue(Validation.buildDefaultValidatorFactory().getValidator()
                .validate(properties).isEmpty());
    }

    @Test
    void rejectsUnknownProviderAndMissingOpenAiBaseUrl() {
        AiProperties properties = new AiProperties();
        properties.setProvider("unknown");
        properties.setApiKey("key");
        properties.setConnectTimeout(Duration.ofSeconds(1));

        var violations = Validation.buildDefaultValidatorFactory().getValidator()
                .validate(properties);

        assertFalse(violations.isEmpty());
    }

    @Test
    void rejectsEndpointsWithEmbeddedCredentialsOrInvalidSchemes() {
        var validator = Validation.buildDefaultValidatorFactory().getValidator();
        AiProperties properties = new AiProperties();
        properties.setBaseUrl("https://user:secret@provider.example/v1");
        assertFalse(validator.validate(properties).isEmpty());

        properties.setBaseUrl("file:///tmp/provider");
        assertFalse(validator.validate(properties).isEmpty());
    }

    @Test
    void rejectsTemperatureOutsideSupportedRange() {
        AiProperties properties = new AiProperties();
        properties.setTemperature(2.1);

        assertFalse(Validation.buildDefaultValidatorFactory().getValidator()
                .validate(properties).isEmpty());
    }

    @Test
    void rejectsResponseTimeoutOutsideProviderClientRange() {
        AiProperties properties = new AiProperties();
        properties.setResponseTimeout(Duration.ofDays(30));

        assertFalse(Validation.buildDefaultValidatorFactory().getValidator()
                .validate(properties).isEmpty());
    }
}
