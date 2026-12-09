package com.pulseops.starter.security;

import com.pulseops.starter.config.PulseOpsProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.web.filter.OncePerRequestFilter;

public class PulseOpsEndpointSecurityFilter extends OncePerRequestFilter {

    private final PulseOpsProperties properties;

    public PulseOpsEndpointSecurityFilter(PulseOpsProperties properties) {
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {
        String path = request.getServletPath();
        if (!isPulseOpsPath(path)) {
            filterChain.doFilter(request, response);
            return;
        }

        boolean operatorAction = isOperatorActionPath(path);
        String apiKey = operatorAction
                ? properties.getSecurity().getOperatorApiKey()
                : properties.getSecurity().getApiKey();
        String suppliedKey = operatorAction ? operatorHeaderValue(request) : headerValue(request);
        if (apiKey == null || apiKey.isBlank()
                || !MessageDigest.isEqual(
                        apiKey.getBytes(StandardCharsets.UTF_8),
                        suppliedKey.getBytes(StandardCharsets.UTF_8))) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private static String headerValue(HttpServletRequest request) {
        String value = request.getHeader("X-PulseOps-Key");
        return value == null ? "" : value;
    }

    private static String operatorHeaderValue(HttpServletRequest request) {
        String value = request.getHeader("X-PulseOps-Operator-Key");
        return value == null ? "" : value;
    }

    private static boolean isOperatorActionPath(String path) {
        return isPath(path, "/pulseops/chaos") || isPath(path, "/pulseops/heal");
    }

    private static boolean isPath(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    private static boolean isPulseOpsPath(String path) {
        return path != null && (path.equals("/pulseops") || path.startsWith("/pulseops/"));
    }
}
