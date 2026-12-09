package com.pulseops.brainservice.engine;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class ServiceProbeClient {

    private static final Logger log = LoggerFactory.getLogger(ServiceProbeClient.class);
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    ServiceProbeClient(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    String probeHealth(String healthUrl, String apiKey) throws Exception {
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(URI.create(healthUrl))
                .timeout(Duration.ofSeconds(3))
                .GET();
        addApiKey(requestBuilder, apiKey);
        HttpResponse<String> response = httpClient.send(
                requestBuilder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 200 && response.statusCode() < 300) {
            String body = response.body();
            if (body != null && !body.isBlank()) {
                try {
                    Map<String, Object> health = objectMapper.readValue(body, MAP_TYPE);
                    Object status = health.get("status");
                    if (status != null) {
                        return String.valueOf(status);
                    }
                } catch (Exception ignored) {
                    String normalized = body.trim();
                    if ("DOWN".equalsIgnoreCase(normalized)
                            || "OUT_OF_SERVICE".equalsIgnoreCase(normalized)
                            || "ERROR".equalsIgnoreCase(normalized)) {
                        return normalized;
                    }
                }
            }
            return "UP";
        }
        throw new IllegalStateException("Health endpoint returned HTTP " + response.statusCode());
    }

    Optional<Map<String, Object>> fetchRuntimeMetadata(String healthUrl, String apiKey)
            throws Exception {
        URI healthUri = URI.create(healthUrl);
        URI runtimeUri = URI.create(
                healthUri.getScheme() + "://" + healthUri.getRawAuthority() + "/pulseops/runtime");
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(runtimeUri)
                .timeout(Duration.ofSeconds(3))
                .GET();
        addApiKey(requestBuilder, apiKey);
        HttpResponse<String> response = httpClient.send(
                requestBuilder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return Optional.empty();
        }
        return Optional.of(objectMapper.readValue(response.body(), MAP_TYPE));
    }

    boolean matchesServiceIdentity(
            String baseUrl,
            String serviceName,
            int port,
            long stalePid,
            String apiKey,
            String eurekaUrl) throws Exception {
        boolean runtimeMatches = false;
        try {
            Optional<Map<String, Object>> metadataOpt =
                    fetchRuntimeMetadata(baseUrl + "/actuator/health", apiKey);
            if (metadataOpt.isPresent()) {
                Map<String, Object> metadata = metadataOpt.get();
                Object runtimePidValue = metadata.get("pid");
                if (stalePid > 0
                        && runtimePidValue instanceof Number number
                        && number.longValue() == stalePid) {
                    return false;
                }
                runtimeMatches = serviceName.equalsIgnoreCase(
                        String.valueOf(metadata.getOrDefault("serviceName", "")));
            }
        } catch (Exception exception) {
            log.debug("PulseOps runtime identity check failed for {}: {}",
                    serviceName, exception.getMessage());
        }

        if (eurekaUrl == null || eurekaUrl.isBlank()) {
            return runtimeMatches;
        }
        return isRegisteredInEureka(serviceName, port, eurekaUrl);
    }

    private boolean isRegisteredInEureka(String serviceName, int port, String eurekaUrl)
            throws Exception {
        String url = eurekaUrl.trim().replaceAll("/+$", "")
                + "/apps/" + URLEncoder.encode(serviceName, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(3))
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(
                request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return false;
        }
        Map<String, Object> document = objectMapper.readValue(response.body(), MAP_TYPE);
        Object applicationValue = document.get("application");
        if (!(applicationValue instanceof Map<?, ?> application)
                || !serviceName.equalsIgnoreCase(String.valueOf(application.get("name")))) {
            return false;
        }
        Object instancesValue = application.get("instance");
        List<?> eurekaInstances = instancesValue instanceof List<?> list
                ? list
                : instancesValue == null ? List.of() : List.of(instancesValue);
        return eurekaInstances.stream().anyMatch(value -> {
            if (!(value instanceof Map<?, ?> instance)
                    || !"UP".equalsIgnoreCase(String.valueOf(instance.get("status")))) {
                return false;
            }
            Object appName = instance.get("app");
            if (appName != null && !serviceName.equalsIgnoreCase(String.valueOf(appName))) {
                return false;
            }
            Object portValue = instance.get("port");
            if (portValue instanceof Map<?, ?> portMap) {
                Object valuePort = portMap.get("$");
                return valuePort instanceof Number number && number.intValue() == port;
            }
            return false;
        });
    }

    static boolean isHealthy(String healthStatus) {
        return !IncidentDetector.isUnhealthyOutput(healthStatus);
    }

    static String healthEvidenceState(String healthStatus) {
        if (healthStatus == null || healthStatus.isBlank()) {
            return "UNKNOWN";
        }
        String normalized = healthStatus.trim().toUpperCase(Locale.ROOT);
        if ("UP".equals(normalized) || "OK".equals(normalized) || "HEALTHY".equals(normalized)) {
            return "HEALTHY";
        }
        if (IncidentDetector.isUnhealthyOutput(healthStatus)) {
            return "UNHEALTHY";
        }
        return "UNKNOWN";
    }

    private static void addApiKey(HttpRequest.Builder requestBuilder, String apiKey) {
        if (apiKey != null && !apiKey.isBlank()) {
            requestBuilder.header("X-PulseOps-Key", apiKey);
        }
    }
}
