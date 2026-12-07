package com.pulseops.starter.chaos;

import com.pulseops.starter.config.PulseOpsProperties;
import com.pulseops.starter.diagnostics.PulseOpsExceptionTracker;
import com.pulseops.starter.healing.PulseOpsLiveHealingService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.Semaphore;
import org.springframework.web.filter.OncePerRequestFilter;

public class PulseOpsChaosFilter extends OncePerRequestFilter {

    private final PulseOpsChaosService chaosService;
    private final PulseOpsLiveHealingService healingService;
    private final PulseOpsExceptionTracker exceptionTracker;
    private final PulseOpsProperties properties;

    public PulseOpsChaosFilter(PulseOpsChaosService chaosService,
                               PulseOpsLiveHealingService healingService,
                               PulseOpsExceptionTracker exceptionTracker,
                               PulseOpsProperties properties) {
        this.chaosService = chaosService;
        this.healingService = healingService;
        this.exceptionTracker = exceptionTracker;
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {
        String path = request.getServletPath();
        if (isPulseOpsPath(path)) {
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
            return;
        }

        Semaphore semaphore = healingService.getThrottleSemaphore();
        if (!semaphore.tryAcquire()) {
            response.setStatus(429);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Too Many Requests\"}");
            return;
        }

        try {
            long latencyMs = chaosService.getLatencyMs();
            if (latencyMs > 0) {
                try {
                    Thread.sleep(latencyMs);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    exceptionTracker.capture(exception);
                    response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                            exception.getMessage());
                    return;
                }
            }

            if (Math.random() < chaosService.getErrorRate()) {
                RuntimeException injected =
                        new RuntimeException("PulseOps Chaos Error Injection");
                exceptionTracker.capture(injected);
                response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                        injected.getMessage());
                return;
            }

            try {
                filterChain.doFilter(request, response);
            } catch (RuntimeException | ServletException | IOException exception) {
                exceptionTracker.capture(exception);
                if (!response.isCommitted()) {
                    response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                            exception.getMessage());
                }
                return;
            }
        } finally {
            semaphore.release();
        }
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
        return path.equals("/pulseops") || path.startsWith("/pulseops/");
    }
}
