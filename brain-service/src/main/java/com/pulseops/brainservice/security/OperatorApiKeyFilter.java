package com.pulseops.brainservice.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class OperatorApiKeyFilter extends OncePerRequestFilter {

    private final String operatorApiKey;

    public OperatorApiKeyFilter(
            @Value("${pulseops.security.operator-api-key:}") String operatorApiKey) {
        this.operatorApiKey = operatorApiKey;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        if (!isOperatorRoute(request)) {
            filterChain.doFilter(request, response);
            return;
        }
        if (isAuthorized(request.getHeader("X-PulseOps-Operator-Key"))) {
            filterChain.doFilter(request, response);
            return;
        }
        if (isAuthenticatedSession(request)) {
            if (operatorApiKey == null || operatorApiKey.isBlank()) {
                filterChain.doFilter(request, response);
                return;
            }
            filterChain.doFilter(new HttpServletRequestWrapper(request) {
                @Override
                public String getHeader(String name) {
                    if ("X-PulseOps-Operator-Key".equalsIgnoreCase(name)) {
                        return operatorApiKey;
                    }
                    return super.getHeader(name);
                }

                @Override
                public Enumeration<String> getHeaders(String name) {
                    if ("X-PulseOps-Operator-Key".equalsIgnoreCase(name)) {
                        return Collections.enumeration(List.of(operatorApiKey));
                    }
                    return super.getHeaders(name);
                }

                @Override
                public Enumeration<String> getHeaderNames() {
                    Enumeration<String> headerNames = super.getHeaderNames();
                    var names = Collections.list(headerNames);
                    if (names.stream().noneMatch(
                            name -> "X-PulseOps-Operator-Key".equalsIgnoreCase(name))) {
                        names.add("X-PulseOps-Operator-Key");
                    }
                    return Collections.enumeration(names);
                }
            }, response);
            return;
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    }

    private boolean isOperatorRoute(HttpServletRequest request) {
        String path = request.getServletPath();
        if (isPath(path, "/api/v1/control-plane")
                || isPath(path, "/api/v1/ai")
                || isPath(path, "/api/v1/incident-lifecycle")
                || isPath(path, "/api/v1/incidents")
                || isPath(path, "/api/v1/chaos")
                || isPath(path, "/api/v1/operations")
                || isPath(path, "/api/v1/diagnosis")
                || isPath(path, "/api/v1/system")
                || isPath(path, "/api/v1/action-history")
                || isPath(path, "/api/v1/observability/history")) {
            return true;
        }
        if (path.equals("/api/v1/registry") || path.equals("/api/v1/registry/services")) {
            return "GET".equalsIgnoreCase(request.getMethod());
        }
        if (path.startsWith("/api/v1/registry/services/")) {
            return true;
        }
        return path.startsWith("/api/v1/observability/snapshots/")
                && "GET".equalsIgnoreCase(request.getMethod());
    }

    private boolean isPath(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    private boolean isAuthorized(String requestApiKey) {
        return operatorApiKey != null && !operatorApiKey.isBlank()
                && MessageDigest.isEqual(
                        operatorApiKey.getBytes(StandardCharsets.UTF_8),
                        (requestApiKey == null ? "" : requestApiKey)
                                .getBytes(StandardCharsets.UTF_8));
    }

    private boolean isAuthenticatedSession(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null && Boolean.TRUE.equals(session.getAttribute(
                com.pulseops.brainservice.controller.OperatorSessionController.AUTHENTICATED_ATTRIBUTE))) {
            return true;
        }
        var authentication = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        return authentication != null
                && authentication.isAuthenticated()
                && !(authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken)
                && authentication.getAuthorities().stream().anyMatch(authority ->
                        java.util.Set.of("ROLE_VIEWER", "ROLE_OPERATOR", "ROLE_ADMIN")
                                .contains(authority.getAuthority()));
    }
}
