package com.pulseops.starter.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.starter.config.PulseOpsProperties;
import com.pulseops.starter.diagnostics.PulseOpsMetricsSnapshot;
import com.pulseops.starter.diagnostics.PulseOpsObservabilityCollector;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;

public class PulseOpsObservabilityAgent {

    private static final Logger log = LoggerFactory.getLogger(PulseOpsObservabilityAgent.class);
    private final PulseOpsProperties properties;
    private final Environment environment;
    private final ObjectMapper objectMapper;
    private final PulseOpsRegistrationAgent registrationAgent;
    private final PulseOpsObservabilityCollector collector;
    private final HttpClient httpClient;
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "pulseops-observability");
                thread.setDaemon(true);
                return thread;
            });

    public PulseOpsObservabilityAgent(
            PulseOpsProperties properties,
            Environment environment,
            ObjectMapper objectMapper,
            PulseOpsRegistrationAgent registrationAgent,
            PulseOpsObservabilityCollector collector) {
        this.properties = properties;
        this.environment = environment;
        this.objectMapper = objectMapper;
        this.registrationAgent = registrationAgent;
        this.collector = collector;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        long intervalMs = properties.getObservability().getCollectionIntervalMs();
        scheduler.scheduleWithFixedDelay(this::collectAndSend, 0, intervalMs, TimeUnit.MILLISECONDS);
        log.info("PulseOps observability enabled; snapshots will be sent every {} ms", intervalMs);
    }

    void collectAndSend() {
        if (!registrationAgent.isRegistered()) {
            return;
        }
        try {
            PulseOpsMetricsSnapshot snapshot =
                    collector.collect(registrationAgent.getRegisteredInstanceId());
            byte[] payload = objectMapper.writeValueAsBytes(snapshot);
            if (payload.length > PulseOpsMetricsSnapshot.MAX_PAYLOAD_BYTES) {
                log.warn("PulseOps observability snapshot exceeded {} bytes and was not sent",
                        PulseOpsMetricsSnapshot.MAX_PAYLOAD_BYTES);
                return;
            }
            HttpRequest.Builder request = HttpRequest.newBuilder(
                            URI.create(trimTrailingSlash(properties.getServerUrl(environment))
                                    + "/api/v1/observability/snapshots"))
                    .timeout(Duration.ofSeconds(3))
                    .header("Content-Type", "application/json");
            String apiKey = registrationApiKey();
            if (apiKey != null && !apiKey.isBlank()) {
                request.header("X-PulseOps-Key", apiKey);
            }
            HttpResponse<Void> response = httpClient.send(
                    request.POST(HttpRequest.BodyPublishers.ofByteArray(payload)).build(),
                    HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("PulseOps observability snapshot for '{}' was rejected: HTTP {}",
                        snapshot.serviceName(), response.statusCode());
            } else {
                log.debug("PulseOps observability snapshot sent for instance {}",
                        snapshot.instanceId());
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            log.warn("PulseOps observability collection was interrupted");
        } catch (JsonProcessingException exception) {
            log.warn("PulseOps observability snapshot could not be serialized: {}",
                    exception.getOriginalMessage());
        } catch (Exception exception) {
            log.warn("PulseOps observability snapshot failed: {}", failureReason(exception));
        }
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }

    private String registrationApiKey() {
        String configuredProperty = environment.getProperty("pulseops.security.api-key");
        if (configuredProperty != null) {
            return configuredProperty;
        }
        return environment.getProperty("PULSEOPS_API_KEY", properties.getSecurity().getApiKey());
    }

    private String failureReason(Exception exception) {
        if (exception instanceof ConnectException) {
            return "connection refused; confirm Brain Service is running at the configured URL";
        }
        if (exception instanceof HttpTimeoutException) {
            return "request timed out";
        }
        if (exception instanceof SSLException) {
            return "TLS connection failed";
        }
        if (exception instanceof IOException) {
            return "network communication failed";
        }
        if (exception instanceof IllegalArgumentException) {
            return "configured PulseOps URL or snapshot metadata is invalid";
        }
        return exception.getClass().getSimpleName();
    }

    private static String trimTrailingSlash(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }
}
