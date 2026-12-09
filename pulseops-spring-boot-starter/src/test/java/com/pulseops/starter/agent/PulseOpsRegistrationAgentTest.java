package com.pulseops.starter.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.starter.config.PulseOpsProperties;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class PulseOpsRegistrationAgentTest {

    @Test
    void registrationKeyIsBlankByDefault() {
        assertTrue(new PulseOpsProperties().getSecurity().getApiKey().isBlank());
    }

    @Test
    void registrationDoesNotSendAKeyWhenNoneIsConfigured() throws Exception {
        AtomicReference<String> requestApiKey = new AtomicReference<>();
        CountDownLatch registered = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/registry/register", exchange -> {
            String requestKey = exchange.getRequestHeaders().getFirst("X-PulseOps-Key");
            requestApiKey.set(requestKey);
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
            registered.countDown();
        });
        server.createContext("/api/v1/system/status", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.createContext("/api/v1/registry/deregister", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            PulseOpsProperties properties = new PulseOpsProperties();
            properties.setServerUrl("http://127.0.0.1:" + server.getAddress().getPort());
            MockEnvironment environment = new MockEnvironment()
                    .withProperty("spring.application.name", "local-service")
                    .withProperty("server.port", "8080");
            PulseOpsRegistrationAgent agent =
                    new PulseOpsRegistrationAgent(properties, environment, new ObjectMapper());

            agent.register();

            assertTrue(registered.await(3, TimeUnit.SECONDS));
            assertNull(requestApiKey.get());
            agent.deregister();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void registrationSendsRuntimeMetadataAndConfiguredRestartOptions() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        AtomicReference<Map<String, Object>> requestBody = new AtomicReference<>();
        AtomicReference<Map<String, Object>> deregistrationBody = new AtomicReference<>();
        AtomicReference<String> requestApiKey = new AtomicReference<>();
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch deregistered = new CountDownLatch(1);
        CountDownLatch statusRead = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/registry/register", exchange -> {
            requestApiKey.set(exchange.getRequestHeaders().getFirst("X-PulseOps-Key"));
            requestBody.set(objectMapper.readValue(exchange.getRequestBody(),
                    new TypeReference<>() {}));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
            registered.countDown();
        });
        server.createContext("/api/v1/system/status", exchange -> {
            byte[] body = objectMapper.writeValueAsBytes(Map.of(
                    "aiProvider", "google-gemini",
                    "aiEnabled", false,
                    "aiApiKeyConfigured", false,
                    "remediationDryRun", true));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
            statusRead.countDown();
        });
        server.createContext("/api/v1/registry/deregister", exchange -> {
            requestApiKey.set(exchange.getRequestHeaders().getFirst("X-PulseOps-Key"));
            deregistrationBody.set(objectMapper.readValue(exchange.getRequestBody(),
                    new TypeReference<>() {}));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
            deregistered.countDown();
        });
        server.start();
        try {
            PulseOpsProperties properties = new PulseOpsProperties();
            properties.setServerUrl("http://127.0.0.1:" + server.getAddress().getPort());
            properties.getRegistration().setHeartbeatIntervalMs(1_000);
            properties.setRuntimeType("SYSTEMD");
            properties.setContainerName("payment-deployment");
            properties.setRestartCommand("systemctl restart payment");
            properties.setRestartWebhookUrl("https://operations.example/restart");
            MockEnvironment environment = new MockEnvironment()
                    .withProperty("local.server.port", "8087")
                    .withProperty("spring.application.name", "payment-service")
                    .withProperty("PULSEOPS_API_KEY", "test-registration-key")
                    .withProperty("pulseops.registration.host-ip", "10.0.0.8");

            PulseOpsRegistrationAgent agent =
                    new PulseOpsRegistrationAgent(properties, environment, objectMapper);
            agent.register();

            assertTrue(registered.await(3, TimeUnit.SECONDS));
            assertTrue(statusRead.await(3, TimeUnit.SECONDS));
            Map<String, Object> payload = requestBody.get();
            assertEquals("payment-service", payload.get("serviceName"));
            assertTrue(String.valueOf(payload.get("instanceId"))
                    .matches("SYSTEMD:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"));
            assertEquals("10.0.0.8", payload.get("hostIp"));
            assertTrue(String.valueOf(payload.get("host")).length() > 0);
            assertEquals(8087, payload.get("port"));
            assertTrue(((Number) payload.get("pid")).longValue() > 0);
            assertEquals("SYSTEMD", payload.get("runtimeType"));
            assertEquals(System.getProperty("java.version"), payload.get("javaVersion"));
            assertEquals(System.getProperty("java.vendor"), payload.get("javaVendor"));
            assertEquals("payment-deployment", payload.get("containerName"));
            assertEquals("systemctl restart payment", payload.get("restartCommand"));
            assertEquals("https://operations.example/restart", payload.get("restartWebhookUrl"));
            assertEquals("test-registration-key", requestApiKey.get());
            agent.deregister();
            assertTrue(deregistered.await(3, TimeUnit.SECONDS));
            assertEquals("payment-service", deregistrationBody.get().get("serviceName"));
            assertEquals(payload.get("instanceId"), deregistrationBody.get().get("instanceId"));
            assertEquals("test-registration-key", requestApiKey.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void registrationUsesCanonicalInstanceIdReturnedByControlPlane() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        CountDownLatch registered = new CountDownLatch(1);
        AtomicReference<Map<String, Object>> deregistrationBody = new AtomicReference<>();
        CountDownLatch deregistered = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/registry/register", exchange -> {
            byte[] response = objectMapper.writeValueAsBytes(
                    Map.of("instanceId", "DOCKER:existing-instance"));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
            registered.countDown();
        });
        server.createContext("/api/v1/system/status", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.createContext("/api/v1/registry/deregister", exchange -> {
            deregistrationBody.set(objectMapper.readValue(exchange.getRequestBody(),
                    new TypeReference<>() {}));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
            deregistered.countDown();
        });
        server.start();
        PulseOpsRegistrationAgent agent = null;
        try {
            PulseOpsProperties properties = new PulseOpsProperties();
            properties.setServerUrl("http://127.0.0.1:" + server.getAddress().getPort());
            properties.setRuntimeType("DOCKER");
            MockEnvironment environment = new MockEnvironment()
                    .withProperty("spring.application.name", "payment-service")
                    .withProperty("server.port", "8081");
            agent = new PulseOpsRegistrationAgent(properties, environment, objectMapper);
            agent.register();
            assertTrue(registered.await(3, TimeUnit.SECONDS));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (!"DOCKER:existing-instance".equals(agent.getRegisteredInstanceId())
                    && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertEquals("DOCKER:existing-instance", agent.getRegisteredInstanceId());
            agent.deregister();
            agent = null;
            assertTrue(deregistered.await(3, TimeUnit.SECONDS));
            assertEquals("DOCKER:existing-instance", deregistrationBody.get().get("instanceId"));
        } finally {
            if (agent != null) {
                agent.deregister();
            }
            server.stop(0);
        }
    }

    @Test
    void retriesFailuresAndReusesOneInstanceIdentityForHeartbeats() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        AtomicInteger registrations = new AtomicInteger();
        var payloads = Collections.synchronizedList(new ArrayList<Map<String, Object>>());
        AtomicReference<String> firstInstanceId = new AtomicReference<>();
        CountDownLatch initialRequests = new CountDownLatch(3);
        CountDownLatch firstInstanceRequests = new CountDownLatch(3);
        CountDownLatch secondInstanceRegistered = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/registry/register", exchange -> {
            Map<String, Object> payload = objectMapper.readValue(exchange.getRequestBody(),
                    new TypeReference<>() {});
            payloads.add(payload);
            String instanceId = String.valueOf(payload.get("instanceId"));
            int attempt = registrations.incrementAndGet();
            exchange.sendResponseHeaders(attempt == 1 ? 503 : 200, -1);
            exchange.close();
            if (firstInstanceId.compareAndSet(null, instanceId)
                    || firstInstanceId.get().equals(instanceId)) {
                firstInstanceRequests.countDown();
            } else {
                secondInstanceRegistered.countDown();
            }
            initialRequests.countDown();
        });
        server.createContext("/api/v1/system/status", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.createContext("/api/v1/registry/deregister", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        PulseOpsRegistrationAgent agent = null;
        PulseOpsRegistrationAgent secondAgent = null;
        try {
            PulseOpsProperties properties = new PulseOpsProperties();
            properties.setServerUrl("http://127.0.0.1:" + server.getAddress().getPort());
            properties.getRegistration().setHeartbeatIntervalMs(1_000);
            properties.setRuntimeType("LOCAL_JVM");
            MockEnvironment environment = new MockEnvironment()
                    .withProperty("spring.application.name", "orders-service")
                    .withProperty("local.server.port", "12345");
            agent = new PulseOpsRegistrationAgent(properties, environment, objectMapper);
            agent.register();

            assertTrue(initialRequests.await(5, TimeUnit.SECONDS),
                    "registration should retry rejection and continue heartbeat requests");
            assertEquals("orders-service", payloads.get(0).get("serviceName"));
            assertEquals(12345, payloads.get(0).get("port"));
            assertEquals("LOCAL_JVM", payloads.get(0).get("runtimeType"));
            String instanceId = String.valueOf(payloads.get(0).get("instanceId"));
            assertTrue(instanceId.matches(
                    "LOCAL_JVM:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"));

            PulseOpsProperties secondProperties = new PulseOpsProperties();
            secondProperties.setServerUrl("http://127.0.0.1:" + server.getAddress().getPort());
            secondProperties.getRegistration().setHeartbeatIntervalMs(1_000);
            secondProperties.setRuntimeType("LOCAL_JVM");
            MockEnvironment secondEnvironment = new MockEnvironment()
                    .withProperty("spring.application.name", "orders-service")
                    .withProperty("local.server.port", "12346");
            secondAgent = new PulseOpsRegistrationAgent(
                    secondProperties, secondEnvironment, objectMapper);
            secondAgent.register();

            assertTrue(secondInstanceRegistered.await(3, TimeUnit.SECONDS));
            assertTrue(firstInstanceRequests.await(5, TimeUnit.SECONDS));
            assertTrue(registrations.get() >= 4);
            assertTrue(payloads.stream()
                    .filter(payload -> instanceId.equals(payload.get("instanceId")))
                    .count() >= 3);
            assertTrue(payloads.stream()
                    .anyMatch(payload -> !instanceId.equals(payload.get("instanceId"))));
        } finally {
            if (agent != null) {
                agent.deregister();
            }
            if (secondAgent != null) {
                secondAgent.deregister();
            }
            server.stop(0);
        }
    }

    @Test
    void registrationRespectsServerAddressSslAndEnvironmentServerUrl() throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        AtomicReference<Map<String, Object>> requestBody = new AtomicReference<>();
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch statusRequested = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/registry/register", exchange -> {
            requestBody.set(objectMapper.readValue(exchange.getRequestBody(),
                    new TypeReference<>() {}));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
            registered.countDown();
        });
        server.createContext("/api/v1/system/status", exchange -> {
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
            statusRequested.countDown();
        });
        server.createContext("/api/v1/registry/deregister", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        PulseOpsRegistrationAgent agent = null;
        try {
            PulseOpsProperties properties = new PulseOpsProperties();
            properties.setRuntimeType("SYSTEMD");
            MockEnvironment environment = new MockEnvironment()
                    .withProperty("PULSEOPS_SERVER_URL", "http://127.0.0.1:" + server.getAddress().getPort() + "/")
                    .withProperty("spring.application.name", "tls-service")
                    .withProperty("local.server.port", "8443")
                    .withProperty("server.address", "127.0.0.1")
                    .withProperty("server.ssl.enabled", "true");
            agent = new PulseOpsRegistrationAgent(properties, environment, objectMapper);
            agent.register();

            assertTrue(registered.await(3, TimeUnit.SECONDS));
            assertTrue(statusRequested.await(3, TimeUnit.SECONDS));
            Map<String, Object> payload = requestBody.get();
            assertEquals("127.0.0.1", payload.get("hostIp"));
            assertEquals("https://127.0.0.1:8443/actuator/health", payload.get("healthUrl"));
            assertEquals("https://127.0.0.1:8443/pulseops/logs", payload.get("logsUrl"));
        } finally {
            if (agent != null) {
                agent.deregister();
            }
            server.stop(0);
        }
    }
}
