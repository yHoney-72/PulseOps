package com.pulseops.brainservice.config;

import jakarta.validation.constraints.AssertTrue;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties(prefix = "pulseops.mcp")
public class McpProperties {
    private boolean enabled;
    private String url = "http://localhost:8085";
    private Duration timeout = Duration.ofSeconds(10);

    @AssertTrue(message = "pulseops.mcp timeout must be positive")
    public boolean isTimeoutPositive() {
        return timeout != null && !timeout.isZero() && !timeout.isNegative();
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public Duration getTimeout() { return timeout; }
    public void setTimeout(Duration timeout) { this.timeout = timeout; }
}
