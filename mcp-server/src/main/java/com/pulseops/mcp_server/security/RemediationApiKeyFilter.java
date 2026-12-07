package com.pulseops.mcp_server.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class RemediationApiKeyFilter extends OncePerRequestFilter {

    private final String apiKey;

    public RemediationApiKeyFilter(
            @Value("${pulseops.security.operator-api-key:}") String apiKey) {
        this.apiKey = apiKey;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        boolean remediationEndpoint = path.equals("/api/v1/remediation")
                || path.startsWith("/api/v1/remediation/");
        boolean mcpTransportEndpoint = path.equals("/mcp")
                || path.startsWith("/mcp/")
                || path.equals("/sse")
                || path.equals("/message");
        return !remediationEndpoint && !mcpTransportEndpoint;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {
        String header = request.getHeader("X-PulseOps-Operator-Key");
        byte[] expected = apiKey == null ? new byte[0] : apiKey.getBytes(StandardCharsets.UTF_8);
        byte[] provided = header == null ? new byte[0] : header.getBytes(StandardCharsets.UTF_8);
        if (apiKey == null || apiKey.isBlank() || !MessageDigest.isEqual(expected, provided)) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        filterChain.doFilter(request, response);
    }
}
