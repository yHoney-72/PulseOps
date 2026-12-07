package com.pulseops.starter.agent;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.starter.config.PulseOpsProperties;
import com.pulseops.starter.config.RuntimeEnvironment;
import jakarta.annotation.PreDestroy;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.Environment;

public class PulseOpsRegistrationAgent {

    private static final Logger log = LoggerFactory.getLogger(PulseOpsRegistrationAgent.class);

    private final PulseOpsProperties properties;
    private final Environment environment;
    private final ObjectMapper objectMapper;
    private final ApplicationContext applicationContext;
    private final HttpClient httpClient;
    private final String instanceToken = UUID.randomUUID().toString();
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "pulseops-registration-heartbeat");
                thread.setDaemon(true);
                return thread;
            });
    private final AtomicBoolean registered = new AtomicBoolean();
    private volatile String registeredServiceName;
    private volatile String registeredInstanceId;
    private volatile String registryUrl;
    private volatile long heartbeatIntervalMs;

    public PulseOpsRegistrationAgent(PulseOpsProperties properties,
                                    Environment environment,
                                    ObjectMapper objectMapper,
                                    ApplicationContext applicationContext) {
        this.properties = properties;
        this.environment = environment;
        this.objectMapper = objectMapper;
        this.applicationContext = applicationContext;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public PulseOpsRegistrationAgent(PulseOpsProperties properties,
                                     Environment environment,
                                     ObjectMapper objectMapper) {
        this(properties, environment, objectMapper, null);
    }

    public String getRegisteredServiceName() {
        return registeredServiceName;
    }

    public String getRegisteredInstanceId() {
        return registeredInstanceId;
    }

    public boolean isRegistered() {
        return registered.get();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void register() {
        String boundPort = environment.getProperty("local.server.port",
                environment.getProperty("server.port", "8080"));
        int port;
        try {
            port = Integer.parseInt(boundPort);
        } catch (NumberFormatException exception) {
            throw new IllegalStateException("Could not determine the bound application port: "
                    + boundPort, exception);
        }
        String serviceName = environment.getProperty("spring.application.name", "unknown-service");
        String runtimeType = properties.getRuntimeType().isBlank()
                ? RuntimeEnvironment.detectRuntimeType()
                : properties.getRuntimeType().trim().toUpperCase(java.util.Locale.ROOT);
        String serverAddress = environment.getProperty("server.address");
        String defaultHostIp;
        if ("LOCAL_JVM".equals(runtimeType)) {
            defaultHostIp = "127.0.0.1";
        } else if (serverAddress != null && !serverAddress.isBlank()
                && !("0.0.0.0".equals(serverAddress.trim()) || "::".equals(serverAddress.trim()))) {
            defaultHostIp = "localhost".equalsIgnoreCase(serverAddress.trim())
                    ? "127.0.0.1" : serverAddress.trim();
        } else {
            defaultHostIp = hostIp();
        }
        String configuredHostIp = environment.getProperty(
                "pulseops.registration.host-ip",
                environment.getProperty("PULSEOPS_HOST_IP",
                        properties.getRegistration().getHostIp()));
        String hostIp = configuredHostIp == null || configuredHostIp.isBlank()
                ? defaultHostIp : configuredHostIp.trim();
        long pid = ProcessHandle.current().pid();
        String containerName = "DOCKER".equals(runtimeType)
                ? RuntimeEnvironment.detectContainerName(properties.getContainerName())
                : properties.getContainerName().trim();
        String host = System.getenv("HOSTNAME");
        if (host == null || host.isBlank()) {
            host = hostName();
        }
        boolean sslEnabled = Boolean.parseBoolean(environment.getProperty("server.ssl.enabled", "false"));
        String scheme = sslEnabled ? "https" : "http";
        String healthUrl = scheme + "://" + hostIp + ":" + port + "/actuator/health";
        String logsUrl = scheme + "://" + hostIp + ":" + port + "/pulseops/logs";
        String workingDir = System.getProperty("user.dir");
        String launchCommand = launchCommand();
        String instanceId = runtimeType + ":" + instanceToken;
        registeredServiceName = serviceName;
        registeredInstanceId = instanceId;

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("serviceName", serviceName);
        payload.put("instanceId", instanceId);
        payload.put("host", host);
        payload.put("hostIp", hostIp);
        payload.put("port", port);
        payload.put("pid", pid);
        payload.put("runtimeType", runtimeType);
        payload.put("javaVersion", System.getProperty("java.version"));
        payload.put("javaVendor", System.getProperty("java.vendor"));
        payload.put("containerName", containerName);
        payload.put("restartCommand", properties.getRestartCommand());
        payload.put("restartWebhookUrl", properties.getRestartWebhookUrl());
        payload.put("healthUrl", healthUrl);
        payload.put("logsUrl", logsUrl);
        payload.put("workingDir", workingDir);
        payload.put("launchCommand", launchCommand);

        String resolvedServerUrl = trimTrailingSlash(properties.getServerUrl(environment));
        String url = resolvedServerUrl + "/api/v1/registry/register";
        registryUrl = url;
        heartbeatIntervalMs = properties.getRegistration().getHeartbeatIntervalMs();

        log.info("PulseOps is enabled for '{}' on port {} ({})", serviceName, port, runtimeType);
        log.info("PulseOps control plane: {} | Dashboard: {}/",
                resolvedServerUrl,
                resolvedServerUrl);
        String registrationApiKey = registrationApiKey();
        log.info("Connecting this service to PulseOps; registration/heartbeat interval is {} ms. "
                        + "X-PulseOps-Key: {} (value hidden)",
                heartbeatIntervalMs,
                isConfigured(registrationApiKey) ? "configured" : "not configured");
        log.info("The control plane reports AI-provider and remediation status; "
                + "model API keys are not sent to this service.");

        scheduler.scheduleWithFixedDelay(() -> {
            try {
                HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(3))
                        .header("Content-Type", "application/json");
                if (isConfigured(registrationApiKey)) {
                    request.header("X-PulseOps-Key", registrationApiKey);
                }
                HttpResponse<String> response = httpClient.send(
                        request.POST(HttpRequest.BodyPublishers.ofString(toJson(payload))).build(),
                        HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    registeredInstanceId = acceptedInstanceId(response.body(), instanceId);
                    if (registered.compareAndSet(false, true)) {
                        log.info("PulseOps connected: '{}' is registered and sending heartbeats to {}",
                                serviceName, resolvedServerUrl);
                        logControlPlaneStatus();
                    }
                } else {
                    log.warn("PulseOps registration for '{}' was rejected: HTTP {} {}; "
                                    + "retrying in {} ms",
                            serviceName, response.statusCode(),
                            registrationFailureReason(response.statusCode()), heartbeatIntervalMs);
                }
            } catch (Exception exception) {
                log.warn("Could not register '{}' with PulseOps at {}: {}; retrying in {} ms",
                        serviceName, resolvedServerUrl,
                        registrationFailureReason(exception), heartbeatIntervalMs);
            }
        }, 0, heartbeatIntervalMs, TimeUnit.MILLISECONDS);
    }

    private String acceptedInstanceId(String responseBody, String requestedInstanceId)
            throws JsonProcessingException {
        if (responseBody == null || responseBody.isBlank()) {
            return requestedInstanceId;
        }
        Map<String, Object> response = objectMapper.readValue(
                responseBody, new TypeReference<>() {});
        Object acceptedId = response.get("instanceId");
        if (!(acceptedId instanceof String value) || value.isBlank()) {
            throw new IllegalStateException(
                    "PulseOps registration response did not contain a valid instanceId");
        }
        return value;
    }

    private String registrationApiKey() {
        String configuredProperty = environment.getProperty("pulseops.security.api-key");
        if (configuredProperty != null) {
            return configuredProperty;
        }
        return environment.getProperty("PULSEOPS_API_KEY", properties.getSecurity().getApiKey());
    }

    private String registrationFailureReason(int statusCode) {
        if (statusCode == 401) {
            return "Unauthorized. Check that the service and Brain Service use the same "
                    + "PULSEOPS_API_KEY / pulseops.security.api-key value.";
        }
        if (statusCode == 403) {
            return "Forbidden. Check the Brain Service registration policy.";
        }
        if (statusCode == 400) {
            return "Bad Request. Check the registered service name, port, and health/log URLs.";
        }
        return "request failed";
    }

    private String registrationFailureReason(Exception exception) {
        if (exception instanceof ConnectException) {
            return "connection refused; confirm Brain Service is running at the configured URL";
        }
        if (exception instanceof HttpTimeoutException) {
            return "request timed out";
        }
        if (exception instanceof UnknownHostException) {
            return "the configured PulseOps hostname could not be resolved";
        }
        if (exception instanceof SSLException) {
            return "TLS connection failed";
        }
        return exception.getClass().getSimpleName();
    }

    private void logControlPlaneStatus() {
        String resolvedServerUrl = trimTrailingSlash(properties.getServerUrl(environment));
        String statusUrl = resolvedServerUrl + "/api/v1/system/status";
        try {
            HttpResponse<String> response = httpClient.send(
                    HttpRequest.newBuilder(URI.create(statusUrl))
                            .timeout(Duration.ofSeconds(3))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 401 || response.statusCode() == 403) {
                log.debug("PulseOps connected; /api/v1/system/status requires operator credentials (HTTP {}).",
                        response.statusCode());
                return;
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.debug("PulseOps connected, control-plane status endpoint returned HTTP {}.",
                        response.statusCode());
                return;
            }
            Map<String, Object> status = objectMapper.readValue(
                    response.body(), new TypeReference<>() {});
            log.info("PulseOps control-plane status: AI provider={} enabled={} API key configured={} "
                            + "| automated remediation dry-run={}",
                    status.getOrDefault("aiProvider", "unknown"),
                    status.getOrDefault("aiEnabled", "unknown"),
                    status.getOrDefault("aiApiKeyConfigured", "unknown"),
                    status.getOrDefault("remediationDryRun", "unknown"));
        } catch (Exception exception) {
            log.debug("PulseOps connected, control-plane status could not be read: {}",
                    registrationFailureReason(exception));
        }
    }

    private boolean isConfigured(String value) {
        return value != null && !value.isBlank();
    }

    @PreDestroy
    public void deregister() {
        scheduler.shutdown();
        try {
            if (!scheduler.awaitTermination(3, TimeUnit.SECONDS)) {
                scheduler.shutdownNow();
            }
        } catch (InterruptedException exception) {
            scheduler.shutdownNow();
            Thread.currentThread().interrupt();
        }
        if (!registered.get() || registeredServiceName == null || registryUrl == null) {
            return;
        }
        try {
            Map<String, String> payload = Map.of(
                    "serviceName", registeredServiceName,
                    "instanceId", registeredInstanceId);
            HttpRequest.Builder request = HttpRequest.newBuilder(
                            URI.create(registryUrl.replaceFirst("/register$", "/deregister")))
                    .timeout(Duration.ofSeconds(3))
                    .header("Content-Type", "application/json");
            String apiKey = registrationApiKey();
            if (isConfigured(apiKey)) {
                request.header("X-PulseOps-Key", apiKey);
            }
            HttpResponse<Void> response = httpClient.send(
                    request.POST(HttpRequest.BodyPublishers.ofString(toJson(payload))).build(),
                    HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("PulseOps deregistration for '{}' was rejected: HTTP {} {}",
                        registeredServiceName, response.statusCode(),
                        registrationFailureReason(response.statusCode()));
            }
        } catch (Exception exception) {
            log.warn("Could not deregister '{}' from PulseOps: {}",
                    registeredServiceName, registrationFailureReason(exception));
        }
    }

    private String toJson(Map<String, ?> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize PulseOps registration request",
                    exception);
        }
    }

    private static String trimTrailingSlash(String url) {
        if (url == null) {
            return "http://127.0.0.1:8084";
        }
        String trimmed = url.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private static String hostIp() {
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (UnknownHostException exception) {
            return "127.0.0.1";
        }
    }

    private static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException exception) {
            return hostIp();
        }
    }

    private String launchCommand() {
        String configuredCommand = properties.getRestartCommand();
        if (!configuredCommand.isBlank()) {
            return configuredCommand;
        }

        String javaBinary = System.getProperty("java.home") + "/bin/java";
        String classpath = System.getProperty("java.class.path", "");
        String mainClassAndArgs = System.getProperty("sun.java.command", "").trim();
        if (mainClassAndArgs.startsWith("@")) {
            String mainClass = resolveApplicationMainClass();
            if (mainClass == null) {
                log.error("Cannot capture restart command: IntelliJ supplied an @argfile and "
                        + "the Spring Boot application class could not be resolved");
                return "";
            }
            StringBuilder command = new StringBuilder(mainClass);
            if (applicationContext != null) {
                ApplicationArguments arguments = applicationContext.getBeanProvider(ApplicationArguments.class)
                        .getIfAvailable();
                if (arguments != null) {
                    for (String argument : arguments.getSourceArgs()) {
                        command.append(' ').append(quoteArgument(argument));
                    }
                }
            }
            mainClassAndArgs = command.toString();
        }

        return quoteArgument(javaBinary) + " -cp " + quoteArgument(classpath)
                + (mainClassAndArgs.isBlank() ? "" : " " + mainClassAndArgs);
    }

    private String resolveApplicationMainClass() {
        if (applicationContext == null) {
            return null;
        }
        for (String beanName : applicationContext.getBeanDefinitionNames()) {
            Class<?> beanType = applicationContext.getType(beanName);
            if (beanType != null
                    && AnnotatedElementUtils.hasAnnotation(beanType, SpringBootApplication.class)) {
                return beanType.getName();
            }
        }
        return null;
    }

    private String quoteArgument(String value) {
        if (System.getProperty("os.name").toLowerCase().contains("win")) {
            return "\"" + value.replace("\"", "\\\"") + "\"";
        }
        return "\"" + value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("$", "\\$")
                .replace("`", "\\`") + "\"";
    }
}
