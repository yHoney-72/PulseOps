package com.pulseops.starter.config;

import java.net.URI;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.env.Environment;

@ConfigurationProperties(prefix = "pulseops")
public class PulseOpsProperties {

    private boolean enabled = true;
    private String serverUrl;
    private String runtimeType = "";
    private String containerName = "";
    private String restartCommand = "";
    private String restartWebhookUrl = "";
    private int logBufferSize = 200;
    private Security security = new Security();
    private Registration registration = new Registration();
    private Observability observability = new Observability();
    private Quickstart quickstart = new Quickstart();
    private Chaos chaos = new Chaos();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getServerUrl() {
        if (serverUrl != null) {
            return serverUrl;
        }
        String detectedRuntime = runtimeType.isBlank()
                ? RuntimeEnvironment.detectRuntimeType() : runtimeType;
        return RuntimeEnvironment.defaultServerUrl(detectedRuntime);
    }

    public String getServerUrl(Environment environment) {
        String environmentUrl = environment.getProperty("PULSEOPS_SERVER_URL");
        return environmentUrl == null || environmentUrl.isBlank()
                ? getServerUrl() : normalizeServerUrl(environmentUrl);
    }

    public void setServerUrl(String serverUrl) {
        if (serverUrl == null || serverUrl.isBlank()) {
            this.serverUrl = null;
            return;
        }
        this.serverUrl = normalizeServerUrl(serverUrl);
    }

    private String normalizeServerUrl(String serverUrl) {
        String normalized = serverUrl.trim();
        try {
            URI uri = URI.create(normalized);
            String scheme = uri.getScheme();
            if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    || uri.getHost() == null || uri.getHost().isBlank()
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null) {
                throw new IllegalArgumentException(
                        "pulseops.server-url must be an HTTP(S) base URL without credentials, "
                                + "query, or fragment");
            }
        } catch (IllegalArgumentException exception) {
            if (exception.getMessage() != null
                    && exception.getMessage().startsWith("pulseops.server-url")) {
                throw exception;
            }
            throw new IllegalArgumentException("pulseops.server-url must be a valid HTTP(S) base URL",
                    exception);
        }
        return normalized;
    }

    public String getRuntimeType() {
        return runtimeType;
    }

    public void setRuntimeType(String runtimeType) {
        this.runtimeType = runtimeType == null ? "" : runtimeType.trim().toUpperCase(Locale.ROOT);
    }

    public String getContainerName() {
        return containerName;
    }

    public void setContainerName(String containerName) {
        this.containerName = containerName == null ? "" : containerName.trim();
    }

    public String getRestartCommand() {
        return restartCommand;
    }

    public void setRestartCommand(String restartCommand) {
        this.restartCommand = restartCommand == null ? "" : restartCommand.trim();
    }

    public String getRestartWebhookUrl() {
        return restartWebhookUrl;
    }

    public void setRestartWebhookUrl(String restartWebhookUrl) {
        this.restartWebhookUrl = restartWebhookUrl == null ? "" : restartWebhookUrl.trim();
    }

    public int getLogBufferSize() {
        return logBufferSize;
    }

    public void setLogBufferSize(int logBufferSize) {
        if (logBufferSize < 1) {
            throw new IllegalArgumentException("pulseops.log-buffer-size must be at least 1");
        }
        this.logBufferSize = logBufferSize;
    }

    public Security getSecurity() {
        return security;
    }

    public void setSecurity(Security security) {
        this.security = security == null ? new Security() : security;
    }

    public Registration getRegistration() {
        return registration;
    }

    public void setRegistration(Registration registration) {
        this.registration = registration == null ? new Registration() : registration;
    }

    public Observability getObservability() {
        return observability;
    }

    public void setObservability(Observability observability) {
        this.observability = observability == null ? new Observability() : observability;
    }

    public Quickstart getQuickstart() {
        return quickstart;
    }

    public void setQuickstart(Quickstart quickstart) {
        this.quickstart = quickstart == null ? new Quickstart() : quickstart;
    }

    public Chaos getChaos() {
        return chaos;
    }

    public void setChaos(Chaos chaos) {
        this.chaos = chaos == null ? new Chaos() : chaos;
    }

    public static class Security {
        private String apiKey = "";
        private String operatorApiKey = "";

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getOperatorApiKey() {
            return operatorApiKey;
        }

        public void setOperatorApiKey(String operatorApiKey) {
            this.operatorApiKey = operatorApiKey;
        }
    }

    public static class Registration {
        private String hostIp = "";
        private long heartbeatIntervalMs = 15_000;

        public String getHostIp() {
            return hostIp;
        }

        public void setHostIp(String hostIp) {
            this.hostIp = hostIp == null ? "" : hostIp.trim();
        }

        public long getHeartbeatIntervalMs() {
            return heartbeatIntervalMs;
        }

        public void setHeartbeatIntervalMs(long heartbeatIntervalMs) {
            if (heartbeatIntervalMs < 1_000) {
                throw new IllegalArgumentException(
                        "pulseops.registration.heartbeat-interval-ms must be at least 1000");
            }
            this.heartbeatIntervalMs = heartbeatIntervalMs;
        }
    }

    public static class Quickstart {
        private boolean enabled = true;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }

    public static class Chaos {
        private boolean enabled = false;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }

    public static class Observability {
        private boolean enabled = true;
        private long collectionIntervalMs = 15_000;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public long getCollectionIntervalMs() {
            return collectionIntervalMs;
        }

        public void setCollectionIntervalMs(long collectionIntervalMs) {
            if (collectionIntervalMs < 1_000) {
                throw new IllegalArgumentException(
                        "pulseops.observability.collection-interval-ms must be at least 1000");
            }
            this.collectionIntervalMs = collectionIntervalMs;
        }
    }
}
