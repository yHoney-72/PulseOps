package com.pulseops.brainservice.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class OperatorApiKeyAuthenticationFilter extends OncePerRequestFilter {

    private final String operatorApiKey;

    public OperatorApiKeyAuthenticationFilter(
            @Value("${pulseops.security.operator-api-key:}") String operatorApiKey) {
        this.operatorApiKey = operatorApiKey;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        var session = request.getSession(false);
        boolean oidcSession = session != null && Boolean.TRUE.equals(session.getAttribute(
                com.pulseops.brainservice.controller.OperatorSessionController.AUTHENTICATED_ATTRIBUTE));
        if (!oidcSession && isAuthorized(request.getHeader("X-PulseOps-Operator-Key"))) {
            var authentication = new UsernamePasswordAuthenticationToken(
                    "pulseops-service-account", "N/A",
                    List.of(new SimpleGrantedAuthority("ROLE_OPERATOR")));
            SecurityContextHolder.getContext().setAuthentication(authentication);
        }
        filterChain.doFilter(request, response);
    }

    private boolean isAuthorized(String requestApiKey) {
        return operatorApiKey != null && !operatorApiKey.isBlank()
                && MessageDigest.isEqual(
                        operatorApiKey.getBytes(StandardCharsets.UTF_8),
                        (requestApiKey == null ? "" : requestApiKey)
                                .getBytes(StandardCharsets.UTF_8));
    }
}
