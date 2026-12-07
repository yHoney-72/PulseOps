package com.pulseops.apigateway.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ActuatorAccessFilter implements WebFilter {

    private final String actuatorToken;

    public ActuatorAccessFilter(
            @Value("${pulseops.security.actuator-token:}") String actuatorToken) {
        this.actuatorToken = actuatorToken == null ? "" : actuatorToken;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getURI().getPath();
        if (!isActuatorPath(path) || isPublicHealthPath(path) || hasValidToken(exchange)) {
            return chain.filter(exchange);
        }
        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        return exchange.getResponse().setComplete();
    }

    private boolean hasValidToken(ServerWebExchange exchange) {
        String authorization = exchange.getRequest().getHeaders()
                .getFirst(HttpHeaders.AUTHORIZATION);
        if (actuatorToken.isBlank() || authorization == null
                || !authorization.startsWith("Bearer ")) {
            return false;
        }
        byte[] expected = actuatorToken.getBytes(StandardCharsets.UTF_8);
        byte[] supplied = authorization.substring("Bearer ".length())
                .getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, supplied);
    }

    private static boolean isActuatorPath(String path) {
        return path.equals("/actuator") || path.startsWith("/actuator/");
    }

    private static boolean isPublicHealthPath(String path) {
        return path.equals("/actuator/health") || path.startsWith("/actuator/health/");
    }
}
