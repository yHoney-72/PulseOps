package com.pulseops.starter.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.web.filter.OncePerRequestFilter;

public class PulseOpsActuatorSecurityFilter extends OncePerRequestFilter {

    private static final String DEFAULT_BASE_PATH = "/actuator";

    private final String actuatorToken;
    private final String basePath;

    public PulseOpsActuatorSecurityFilter(String actuatorToken) {
        this(actuatorToken, DEFAULT_BASE_PATH);
    }

    public PulseOpsActuatorSecurityFilter(String actuatorToken, String basePath) {
        this.actuatorToken = actuatorToken == null ? "" : actuatorToken;
        this.basePath = normalizeBasePath(basePath);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {
        String path = request.getServletPath();
        if (!isActuatorPath(path) || isPublicHealthPath(path) || hasValidToken(request)) {
            filterChain.doFilter(request, response);
            return;
        }
        response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
    }

    private boolean hasValidToken(HttpServletRequest request) {
        String authorization = request.getHeader("Authorization");
        if (actuatorToken.isBlank() || authorization == null
                || !authorization.startsWith("Bearer ")) {
            return false;
        }
        byte[] expected = actuatorToken.getBytes(StandardCharsets.UTF_8);
        byte[] supplied = authorization.substring("Bearer ".length())
                .getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, supplied);
    }

    private boolean isActuatorPath(String path) {
        return path.equals(basePath) || path.startsWith(basePath + "/");
    }

    private boolean isPublicHealthPath(String path) {
        String healthPath = basePath + "/health";
        return path.equals(healthPath) || path.startsWith(healthPath + "/");
    }

    private static String normalizeBasePath(String configured) {
        if (configured == null || configured.isBlank()) {
            return DEFAULT_BASE_PATH;
        }
        String normalized = configured.trim();
        if (!normalized.startsWith("/")) {
            normalized = "/" + normalized;
        }
        while (normalized.length() > 1 && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return "/".equals(normalized) ? DEFAULT_BASE_PATH : normalized;
    }
}
