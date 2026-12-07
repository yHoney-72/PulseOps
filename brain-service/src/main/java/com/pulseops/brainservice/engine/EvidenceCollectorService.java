package com.pulseops.brainservice.engine;

import com.pulseops.brainservice.dto.EvidenceBundle;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.pulseops.brainservice.service.McpOperationsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.List;

@Service
public class EvidenceCollectorService {

    private static final Logger log = LoggerFactory.getLogger(EvidenceCollectorService.class);

    private final McpOperationsService mcpOperationsService;
    private final RegisteredServiceRepository registeredServiceRepository;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    @Value("${pulseops.security.api-key:}")
    private String apiKey = "";

    public EvidenceCollectorService(McpOperationsService mcpOperationsService,
                                    RegisteredServiceRepository registeredServiceRepository,
                                    ObjectMapper objectMapper) {
        this.mcpOperationsService = mcpOperationsService;
        this.registeredServiceRepository = registeredServiceRepository;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public EvidenceBundle collectEvidence(IncidentRegistry.ActiveIncident incident) {
        String serviceName = incident.serviceName();
        log.info("🔍 [EvidenceCollector] Collecting forensic evidence for {} (Incident: {})",
                serviceName, incident.incidentId());
        String logs = null;
        Map<String, Object> latestException = new HashMap<>();
        Optional<RegisteredServiceEntity> registeredService =
                registeredServiceRepository.findById(serviceName);
        if (registeredService.isPresent()) {
            String logsUrl = registeredService.get().getLogsUrl();
            if (logsUrl != null && !logsUrl.isBlank()) {
                try {
                    logs = getRegisteredServiceLogs(logsUrl);
                } catch (Exception e) {
                    log.warn("⚠️ Direct log collection failed for {}: {}: {}",
                            serviceName, e.getClass().getName(), e.getMessage());
                }
            }
            try {
                latestException = getLatestException(registeredService.get());
            } catch (Exception e) {
                log.warn("⚠️ Stack-frame collection failed for {}: {}: {}",
                        serviceName, e.getClass().getName(), e.getMessage());
            }
        }
        if (logs == null && registeredService.isPresent()
                && "LOCAL_JVM".equalsIgnoreCase(registeredService.get().getRuntimeType())) {
            logs = localJvmFailureLogs(serviceName);
        } else if (logs == null) {
            try {
                logs = mcpOperationsService.getServiceLogs(serviceName, 50);
            } catch (Exception e) {
                log.warn("⚠️ MCP fallback log collection failed for {}: {}: {}",
                        serviceName, e.getClass().getName(), e.getMessage());
                logs = "LOG_COLLECTION_FAILED: " + e.getClass().getName() + ": " + e.getMessage();
            }
        }
        Map<String, String> metrics = new HashMap<>();
        if (registeredService.isPresent()) {
            try {
                Map<String, Object> runtime = getRuntimeMetadata(registeredService.get());
                runtime.forEach((key, value) -> metrics.put(key, String.valueOf(value)));
            } catch (Exception e) {
                log.warn("⚠️ Runtime metric collection failed for {}: {}", serviceName, e.getMessage());
            }
        }
        try {
            String httpMetric = mcpOperationsService.getServiceMetric(serviceName, "http.server.requests");
            metrics.put("http.server.requests", httpMetric != null ? httpMetric : "N/A");
        } catch (Exception e) {
            metrics.put("http.server.requests", "METRIC_UNAVAILABLE: " + e.getMessage());
        }
        String health = null;
        if (!mcpOperationsService.isEnabled() && registeredService.isPresent()) {
            try {
                health = getRegisteredServiceHealth(registeredService.get());
            } catch (Exception exception) {
                log.warn("Direct health collection failed for {}: {}",
                        serviceName, exception.getClass().getSimpleName());
            }
        }
        if (health == null) {
            try {
                health = mcpOperationsService.checkServiceHealth(serviceName);
            } catch (Exception e) {
                health = "HEALTH_CHECK_FAILED: " + e.getClass().getSimpleName();
            }
        }

        EvidenceBundle bundle = new EvidenceBundle(
                incident.incidentId(),
                serviceName,
                incident.severity(),
                health,
                logs,
                metrics,
                latestException,
                Instant.now()
        );

        log.info("📦 [EvidenceCollector] Evidence collection complete for {}. Logs length: {} chars, Metrics count: {}",
                serviceName, logs != null ? logs.length() : 0, metrics.size());

        return bundle;
    }

    private String localJvmFailureLogs(String serviceName) {
        StringBuilder logs = new StringBuilder(
                "LOCAL_JVM process is unreachable or stopped; Docker container logs were not queried.");
        String safeServiceName = serviceName.replaceAll("[^A-Za-z0-9._-]", "_");
        Path restartLog = Path.of(System.getProperty("java.io.tmpdir"),
                safeServiceName + "-pulseops-restart.log");
        if (Files.isRegularFile(restartLog)) {
            try {
                List<String> lines = Files.readAllLines(restartLog, StandardCharsets.UTF_8);
                int start = Math.max(0, lines.size() - 50);
                logs.append(System.lineSeparator()).append("Recent restart log output:")
                        .append(System.lineSeparator())
                        .append(String.join(System.lineSeparator(), lines.subList(start, lines.size())));
            } catch (Exception exception) {
                log.warn("Could not read local restart log for '{}': {}",
                        serviceName, exception.getMessage());
                logs.append(System.lineSeparator())
                        .append("Restart log could not be read: ").append(exception.getMessage());
            }
        } else {
            logs.append(System.lineSeparator()).append("No local restart log is present at ")
                    .append(restartLog);
        }
        return logs.toString();
    }

    private String getRegisteredServiceLogs(String logsUrl) throws Exception {
        if (logsUrl == null || logsUrl.isBlank()) {
            throw new IllegalStateException("Registered service logs URL is missing");
        }
        String separator = logsUrl.contains("?") ? "&" : "?";
        URI uri = URI.create(logsUrl + separator + "lines=100");
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(3))
                .GET();
        addApiKey(requestBuilder);
        HttpResponse<String> response = httpClient.send(requestBuilder.build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 200 && response.statusCode() < 300) {
            return response.body();
        }
        throw new IllegalStateException("Logs endpoint returned HTTP " + response.statusCode());
    }

    private String getRegisteredServiceHealth(RegisteredServiceEntity service) throws Exception {
        String healthUrl = service.getHealthUrl();
        if (healthUrl == null || healthUrl.isBlank()) {
            throw new IllegalStateException("Registered health endpoint is missing");
        }
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(URI.create(healthUrl))
                .timeout(Duration.ofSeconds(3))
                .GET();
        addApiKey(requestBuilder);
        HttpResponse<String> response = httpClient.send(requestBuilder.build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 200 && response.statusCode() < 300) {
            return response.body();
        }
        throw new IllegalStateException("Health endpoint returned HTTP " + response.statusCode());
    }

    public Map<String, Object> getLatestException(RegisteredServiceEntity service) throws Exception {
        if (service == null) {
            throw new IllegalArgumentException("Registered service metadata is missing");
        }
        URI exceptionUri = serviceBaseUri(service).resolve("/pulseops/exceptions");
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(exceptionUri)
                .timeout(Duration.ofSeconds(3))
                .GET();
        addApiKey(requestBuilder);
        HttpResponse<String> response = httpClient.send(requestBuilder.build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return new HashMap<>();
        }
        List<Map<String, Object>> exceptions = objectMapper.readValue(
                response.body(), new TypeReference<List<Map<String, Object>>>() {});
        return exceptions.isEmpty() ? new HashMap<>() : exceptions.get(0);
    }

    private Map<String, Object> getRuntimeMetadata(RegisteredServiceEntity service) throws Exception {
        URI runtimeUri = serviceBaseUri(service).resolve("/pulseops/runtime");
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(runtimeUri)
                .timeout(Duration.ofSeconds(3))
                .GET();
        addApiKey(requestBuilder);
        HttpResponse<String> response = httpClient.send(requestBuilder.build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Runtime endpoint returned HTTP " + response.statusCode());
        }
        Map<String, Object> runtime = objectMapper.readValue(
                response.body(), new TypeReference<Map<String, Object>>() {});

        Object pid = runtime.get("pid");
        if (pid instanceof Number number) {
            service.setPid(number.longValue());
        }
        Object runtimeType = runtime.get("runtimeType");
        if (runtimeType != null) {
            service.setRuntimeType(String.valueOf(runtimeType));
        }
        Object heapUsedValue = runtime.get("heapUsedMb");
        if (heapUsedValue instanceof Number number) {
            service.setHeapUsedMb(number.longValue());
        }
        Object heapMaxValue = runtime.get("heapMaxMb");
        if (heapMaxValue instanceof Number number) {
            service.setHeapMaxMb(number.longValue());
        }
        Object threadsValue = runtime.get("activeThreads");
        if (threadsValue instanceof Number number) {
            service.setActiveThreads(number.intValue());
        }
        registeredServiceRepository.save(service);
        return runtime;
    }

    private URI serviceBaseUri(RegisteredServiceEntity service) {
        String url = service.getHealthUrl();
        if (url == null || url.isBlank()) {
            url = service.getLogsUrl();
        }
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("Registered service health/logs URL is missing for "
                    + service.getServiceName());
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Invalid registered service URL: " + url, exception);
        }
        if (uri.getScheme() == null || uri.getRawAuthority() == null) {
            throw new IllegalStateException("Registered service URL must include scheme and host: " + url);
        }
        return URI.create(uri.getScheme() + "://" + uri.getRawAuthority());
    }

    private void addApiKey(HttpRequest.Builder requestBuilder) {
        if (apiKey != null && !apiKey.isBlank()) {
            requestBuilder.header("X-PulseOps-Key", apiKey);
        }
    }
}