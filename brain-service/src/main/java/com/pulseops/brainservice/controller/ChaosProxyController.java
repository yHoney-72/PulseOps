package com.pulseops.brainservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;

@RestController
@RequestMapping("/api/v1/chaos")
public class ChaosProxyController {

    private final RegisteredServiceRepository registeredServiceRepository;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Value("${pulseops.security.operator-api-key:}")
    private String operatorApiKey = "";

    public ChaosProxyController(RegisteredServiceRepository registeredServiceRepository,
                                ObjectMapper objectMapper) {
        this.registeredServiceRepository = registeredServiceRepository;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    @PostMapping("/{serviceName}")
    public ResponseEntity<Map<String, Object>> trigger(
            @PathVariable String serviceName,
            @RequestBody Map<String, Object> request) {
        return proxy(serviceName, "POST", request);
    }

    @PostMapping("/{serviceName}/reset")
    public ResponseEntity<Map<String, Object>> reset(@PathVariable String serviceName) {
        return proxy(serviceName, "POST", Map.of("type", "RESET", "value", 0));
    }

    @GetMapping("/{serviceName}")
    public ResponseEntity<Map<String, Object>> status(@PathVariable String serviceName) {
        return proxy(serviceName, "GET", null);
    }

    @PostMapping("/{serviceName}/heal")
    public ResponseEntity<Map<String, Object>> heal(
            @PathVariable String serviceName,
            @RequestBody Map<String, Object> request) {
        return proxyHeal(serviceName, request);
    }

    private ResponseEntity<Map<String, Object>> proxyHeal(String serviceName,
                                                           Map<String, Object> body) {
        var registered = registeredServiceRepository.findById(serviceName);
        if (registered.isEmpty()) {
            Map<String, Object> outcome = Map.of(
                    "error", "Registered service not found",
                    "serviceName", serviceName);
            return ResponseEntity.status(404).body(outcome);
        }
        var service = registered.get();
        try {
            URI healthUri = URI.create(service.getHealthUrl());
            URI healUri = URI.create(healthUri.getScheme() + "://"
                    + healthUri.getRawAuthority() + "/pulseops/heal");
            HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(healUri)
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body)));
            addOperatorKey(requestBuilder);
            HttpResponse<String> response = httpClient.send(requestBuilder.build(),
                    HttpResponse.BodyHandlers.ofString());
            Map<String, Object> payload = objectMapper.readValue(
                    response.body(),
                    new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
            return ResponseEntity.status(response.statusCode()).body(payload);
        } catch (Exception exception) {
            Map<String, Object> outcome = Map.of(
                    "error", "Healing endpoint unavailable",
                    "serviceName", serviceName,
                    "detail", exception.getClass().getSimpleName());
            return ResponseEntity.status(502).body(outcome);
        }
    }

    private ResponseEntity<Map<String, Object>> proxy(String serviceName,
                                                       String method,
                                                       Map<String, Object> body) {
        var registered = registeredServiceRepository.findById(serviceName);
        if (registered.isEmpty()) {
            Map<String, Object> outcome = Map.of(
                    "error", "Registered service not found",
                    "serviceName", serviceName);
            return ResponseEntity.status(404).body(outcome);
        }

        var service = registered.get();
        try {
                        URI healthUri = URI.create(service.getHealthUrl());
                        URI chaosUri = URI.create(healthUri.getScheme() + "://"
                                + healthUri.getRawAuthority() + "/pulseops/chaos");
                        HttpRequest.Builder builder = HttpRequest.newBuilder(chaosUri)
                                .timeout(Duration.ofSeconds(5));
                        if ("POST".equals(method)) {
                            builder.header("Content-Type", "application/json")
                                    .POST(HttpRequest.BodyPublishers.ofString(
                                            objectMapper.writeValueAsString(body)));
                        } else {
                            builder.GET();
                        }
                        addOperatorKey(builder);
                        HttpResponse<String> response = httpClient.send(
                                builder.build(), HttpResponse.BodyHandlers.ofString());
                        Map<String, Object> payload = objectMapper.readValue(
                                response.body(), new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
                        return ResponseEntity.status(response.statusCode()).body(payload);
        } catch (Exception exception) {
            Map<String, Object> outcome = Map.of(
                    "error", "Chaos endpoint unavailable",
                    "serviceName", serviceName,
                    "detail", exception.getClass().getSimpleName());
            return ResponseEntity.status(502).body(outcome);
        }
    }

    private void addOperatorKey(HttpRequest.Builder requestBuilder) {
        if (operatorApiKey != null && !operatorApiKey.isBlank()) {
            requestBuilder.header("X-PulseOps-Operator-Key", operatorApiKey);
        }
    }
}
