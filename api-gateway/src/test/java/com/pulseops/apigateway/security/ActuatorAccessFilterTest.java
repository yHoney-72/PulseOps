package com.pulseops.apigateway.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

class ActuatorAccessFilterTest {

    @Test
    void protectedActuatorEndpointRejectsMissingToken() {
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/actuator/prometheus").build());
        AtomicBoolean chainCalled = new AtomicBoolean();
        WebFilterChain chain = ignored -> {
            chainCalled.set(true);
            return Mono.empty();
        };

        new ActuatorAccessFilter("monitoring-token").filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        assertFalse(chainCalled.get());
    }

    @Test
    void protectedActuatorEndpointAcceptsConfiguredBearerToken() {
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/actuator/prometheus")
                        .header("Authorization", "Bearer monitoring-token")
                        .build());
        AtomicBoolean chainCalled = new AtomicBoolean();
        WebFilterChain chain = ignored -> {
            chainCalled.set(true);
            return Mono.empty();
        };

        new ActuatorAccessFilter("monitoring-token").filter(exchange, chain).block();

        assertTrue(chainCalled.get());
    }

    @Test
    void healthEndpointRemainsAvailableWithoutMonitoringToken() {
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/actuator/health/readiness").build());
        AtomicBoolean chainCalled = new AtomicBoolean();
        WebFilterChain chain = ignored -> {
            chainCalled.set(true);
            return Mono.empty();
        };

        new ActuatorAccessFilter("").filter(exchange, chain).block();

        assertTrue(chainCalled.get());
    }
}
