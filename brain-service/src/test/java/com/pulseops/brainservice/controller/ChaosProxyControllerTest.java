package com.pulseops.brainservice.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class ChaosProxyControllerTest {

    @Test
    void forwardsOperatorKeyInsteadOfConsumerKeyToServiceChaosAction() throws Exception {
        AtomicReference<String> receivedOperatorKey = new AtomicReference<>();
        AtomicReference<String> receivedConsumerKey = new AtomicReference<>();
        HttpServer target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        target.createContext("/pulseops/chaos", exchange -> {
            receivedOperatorKey.set(
                    exchange.getRequestHeaders().getFirst("X-PulseOps-Operator-Key"));
            receivedConsumerKey.set(exchange.getRequestHeaders().getFirst("X-PulseOps-Key"));
            byte[] response = "{\"active\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        target.start();
        try {
            RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
            RegisteredServiceEntity service = new RegisteredServiceEntity();
            service.setHealthUrl("http://127.0.0.1:" + target.getAddress().getPort()
                    + "/actuator/health");
            when(repository.findById("order-service")).thenReturn(Optional.of(service));

            ChaosProxyController controller =
                    new ChaosProxyController(repository, new ObjectMapper());
            ReflectionTestUtils.setField(controller, "operatorApiKey", "operator-key");

            var response = controller.trigger("order-service", Map.of("type", "LATENCY", "value", 1));

            assertEquals(200, response.getStatusCode().value());
            assertEquals("operator-key", receivedOperatorKey.get());
            assertNull(receivedConsumerKey.get());
        } finally {
            target.stop(0);
        }
    }
}
