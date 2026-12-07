package com.pulseops.brainservice.service;

import com.pulseops.brainservice.config.AiProperties;
import com.pulseops.brainservice.dto.AiConfigurationUpdate;
import com.pulseops.brainservice.entity.AiRuntimeSettingsEntity;
import com.pulseops.brainservice.repository.AiRuntimeSettingsRepository;
import jakarta.annotation.PostConstruct;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.time.Duration;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AiRuntimeSettingsService {

    private static final Logger log = LoggerFactory.getLogger(AiRuntimeSettingsService.class);
    private final AiProperties properties;
    private final ReloadableDiagnosisAiClient client;
    private final AiRuntimeSettingsRepository repository;
    private final Validator validator;

    public AiRuntimeSettingsService(
            AiProperties properties,
            ReloadableDiagnosisAiClient client,
            AiRuntimeSettingsRepository repository,
            Validator validator) {
        this.properties = properties;
        this.client = client;
        this.repository = repository;
        this.validator = validator;
    }

    @PostConstruct
    public void restorePersistedSettings() {
        repository.findById("active").ifPresent(entity -> {
            SettingsSnapshot previous = snapshot();
            apply(entity);
            Set<ConstraintViolation<AiProperties>> violations = validator.validate(properties);
            if (!violations.isEmpty()) {
                log.warn("Persisted AI runtime settings could not be activated on startup ({}); disabling AI until updated",
                        violations.stream().map(ConstraintViolation::getMessage)
                                .collect(Collectors.joining("; ")));
                restore(previous);
                properties.setEnabled(false);
            }
        });
        client.reconfigure();
    }

    @Transactional
    public void update(AiConfigurationUpdate update) {
        SettingsSnapshot previous = snapshot();
        apply(update);
        Set<ConstraintViolation<AiProperties>> violations = validator.validate(properties);
        if (!violations.isEmpty()) {
            restore(previous);
            throw new IllegalArgumentException(violations.stream()
                    .map(ConstraintViolation::getMessage)
                    .collect(Collectors.joining("; ")));
        }

        try {
            client.reconfigure();
            repository.saveAndFlush(toEntity());
        } catch (RuntimeException exception) {
            restore(previous);
            try {
                client.reconfigure();
            } catch (RuntimeException restoreFailure) {
                exception.addSuppressed(restoreFailure);
            }
            throw exception;
        }
    }

    private SettingsSnapshot snapshot() {
        return new SettingsSnapshot(
                properties.isEnabled(),
                properties.getProvider(),
                properties.getBaseUrl(),
                properties.getModel(),
                properties.getTemperature(),
                properties.getConnectTimeout(),
                properties.getResponseTimeout());
    }

    private void restore(SettingsSnapshot snapshot) {
        properties.setEnabled(snapshot.enabled());
        properties.setProvider(snapshot.provider());
        properties.setBaseUrl(snapshot.baseUrl());
        properties.setModel(snapshot.model());
        properties.setTemperature(snapshot.temperature());
        properties.setConnectTimeout(snapshot.connectTimeout());
        properties.setResponseTimeout(snapshot.responseTimeout());
    }

    private void apply(AiConfigurationUpdate update) {
        properties.setEnabled(update.enabled());
        properties.setProvider(update.provider());
        if (update.baseUrl() != null) {
            properties.setBaseUrl(update.baseUrl());
        } else if ("google-gemini".equalsIgnoreCase(update.provider())) {
            properties.setBaseUrl(null);
        }
        properties.setModel(update.model());
        properties.setTemperature(update.temperature());
        properties.setConnectTimeout(Duration.ofMillis(update.connectTimeoutMs()));
        properties.setResponseTimeout(Duration.ofMillis(update.responseTimeoutMs()));
    }

    private void apply(AiRuntimeSettingsEntity entity) {
        properties.setEnabled(entity.isEnabled());
        properties.setProvider(entity.getProvider());
        properties.setBaseUrl(entity.getBaseUrl());
        properties.setModel(entity.getModel());
        properties.setTemperature(entity.getTemperature());
        properties.setConnectTimeout(Duration.ofMillis(entity.getConnectTimeoutMs()));
        properties.setResponseTimeout(Duration.ofMillis(entity.getResponseTimeoutMs()));
    }

    private AiRuntimeSettingsEntity toEntity() {
        return new AiRuntimeSettingsEntity(
                properties.isEnabled(),
                properties.getProvider(),
                properties.getBaseUrl(),
                properties.getModel(),
                properties.getTemperature(),
                properties.getConnectTimeout().toMillis(),
                properties.getResponseTimeout().toMillis());
    }

    private record SettingsSnapshot(
            boolean enabled,
            String provider,
            String baseUrl,
            String model,
            Double temperature,
            Duration connectTimeout,
            Duration responseTimeout) {}
}
