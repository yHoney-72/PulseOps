package com.pulseops.brainservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "ai_runtime_settings")
public class AiRuntimeSettingsEntity {

    @Id
    @Column(length = 40)
    private String id = "active";

    @Column(nullable = false)
    private boolean enabled;

    @Column(nullable = false, length = 40)
    private String provider;

    @Column(length = 2000)
    private String baseUrl;

    @Column(nullable = false, length = 200)
    private String model;

    @Column(nullable = false)
    private double temperature;

    @Column(name = "connect_timeout_ms", nullable = false)
    private long connectTimeoutMs;

    @Column(name = "response_timeout_ms", nullable = false)
    private long responseTimeoutMs;

    protected AiRuntimeSettingsEntity() {}

    public AiRuntimeSettingsEntity(
            boolean enabled,
            String provider,
            String baseUrl,
            String model,
            double temperature,
            long connectTimeoutMs,
            long responseTimeoutMs) {
        this.enabled = enabled;
        this.provider = provider;
        this.baseUrl = baseUrl;
        this.model = model;
        this.temperature = temperature;
        this.connectTimeoutMs = connectTimeoutMs;
        this.responseTimeoutMs = responseTimeoutMs;
    }

    public String getId() { return id; }
    public boolean isEnabled() { return enabled; }
    public String getProvider() { return provider; }
    public String getBaseUrl() { return baseUrl; }
    public String getModel() { return model; }
    public double getTemperature() { return temperature; }
    public long getConnectTimeoutMs() { return connectTimeoutMs; }
    public long getResponseTimeoutMs() { return responseTimeoutMs; }
}
