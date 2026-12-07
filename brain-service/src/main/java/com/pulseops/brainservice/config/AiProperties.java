package com.pulseops.brainservice.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;

@Validated
@ConfigurationProperties(prefix = "pulseops.ai")
public class AiProperties {

    private static final Set<String> SUPPORTED_PROVIDERS = Set.of("google-gemini", "openai-compatible");

    private boolean enabled;
    @NotBlank
    private String provider = "google-gemini";
    private String baseUrl;
    private String apiKey;
    @NotBlank
    private String model = "gemini-3.5-flash-lite";
    @NotNull
    @DecimalMin("0.0")
    @DecimalMax("2.0")
    private Double temperature = 0.0;
    private Duration connectTimeout = Duration.ofSeconds(10);
    private Duration responseTimeout = Duration.ofSeconds(90);

    @AssertTrue(message = "pulseops.ai.provider must be google-gemini or openai-compatible")
    public boolean isSupportedProvider() {
        return provider != null && SUPPORTED_PROVIDERS.contains(provider.trim().toLowerCase(Locale.ROOT));
    }

    @AssertTrue(message = "pulseops.ai.api-key is required when pulseops.ai.enabled is true")
    public boolean isApiKeyConfigured() {
        return !enabled || (apiKey != null && !apiKey.isBlank());
    }

    @AssertTrue(message = "pulseops.ai.base-url is required for openai-compatible")
    public boolean isBaseUrlConfigured() {
        return !enabled || !"openai-compatible".equalsIgnoreCase(
                provider == null ? "" : provider.trim())
                || (baseUrl != null && !baseUrl.isBlank());
    }

    @AssertTrue(message = "pulseops.ai.base-url must be an HTTP(S) URL without credentials, query, or fragment")
    public boolean isBaseUrlValid() {
        if (baseUrl == null || baseUrl.isBlank()) {
            return true;
        }
        try {
            URI uri = new URI(baseUrl.trim());
            return ("http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null
                    && uri.getUserInfo() == null
                    && uri.getQuery() == null
                    && uri.getFragment() == null;
        } catch (URISyntaxException ex) {
            return false;
        }
    }

    @AssertTrue(message = "pulseops.ai timeouts must be positive and response-timeout must fit the provider client")
    public boolean isTimeoutConfigurationValid() {
        return connectTimeout != null && !connectTimeout.isNegative() && !connectTimeout.isZero()
                && responseTimeout != null && !responseTimeout.isNegative() && !responseTimeout.isZero()
                && responseTimeout.compareTo(Duration.ofMillis(Integer.MAX_VALUE)) <= 0;
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) {
        this.provider = provider == null ? null : provider.trim();
    }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl == null ? null : baseUrl.trim();
    }
    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
    public String getModel() { return model; }
    public void setModel(String model) {
        this.model = model == null ? null : model.trim();
    }
    public Double getTemperature() { return temperature; }
    public void setTemperature(Double temperature) { this.temperature = temperature; }
    public Duration getConnectTimeout() { return connectTimeout; }
    public void setConnectTimeout(Duration connectTimeout) { this.connectTimeout = connectTimeout; }
    public Duration getResponseTimeout() { return responseTimeout; }
    public void setResponseTimeout(Duration responseTimeout) { this.responseTimeout = responseTimeout; }
}
