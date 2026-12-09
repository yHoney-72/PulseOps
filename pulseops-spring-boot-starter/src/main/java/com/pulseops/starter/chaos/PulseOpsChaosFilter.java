package com.pulseops.starter.chaos;

import com.pulseops.starter.config.PulseOpsProperties;
import com.pulseops.starter.diagnostics.PulseOpsExceptionTracker;
import com.pulseops.starter.healing.PulseOpsLiveHealingService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

public class PulseOpsChaosFilter extends OncePerRequestFilter {

    private final PulseOpsChaosService chaosService;
    private final PulseOpsLiveHealingService healingService;
    private final PulseOpsExceptionTracker exceptionTracker;

    public PulseOpsChaosFilter(PulseOpsChaosService chaosService,
                               PulseOpsLiveHealingService healingService,
                               PulseOpsExceptionTracker exceptionTracker,
                               PulseOpsProperties ignoredProperties) {
        this(chaosService, healingService, exceptionTracker);
    }

    public PulseOpsChaosFilter(PulseOpsChaosService chaosService,
                               PulseOpsLiveHealingService healingService,
                               PulseOpsExceptionTracker exceptionTracker) {
        this.chaosService = chaosService;
        this.healingService = healingService;
        this.exceptionTracker = exceptionTracker;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {
        String path = request.getServletPath();
        if (isPulseOpsPath(path)) {
            filterChain.doFilter(request, response);
            return;
        }

        boolean acquired = healingService == null || healingService.tryAcquireRequestSlot();
        if (!acquired) {
            response.setStatus(429);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Too Many Requests\"}");
            return;
        }

        try {
            long latencyMs = chaosService == null ? 0 : chaosService.getLatencyMs();
            if (latencyMs > 0) {
                try {
                    Thread.sleep(latencyMs);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    if (exceptionTracker != null) {
                        exceptionTracker.capture(exception);
                    }
                    response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                            exception.getMessage());
                    return;
                }
            }

            if (chaosService != null && Math.random() < chaosService.getErrorRate()) {
                RuntimeException injected =
                        new RuntimeException("PulseOps Chaos Error Injection");
                if (exceptionTracker != null) {
                    exceptionTracker.capture(injected);
                }
                response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                        injected.getMessage());
                return;
            }

            try {
                filterChain.doFilter(request, response);
            } catch (RuntimeException | ServletException | IOException exception) {
                if (exceptionTracker != null) {
                    exceptionTracker.capture(exception);
                }
                if (!response.isCommitted()) {
                    response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                            exception.getMessage());
                }
            }
        } finally {
            if (healingService != null) {
                healingService.releaseRequestSlot();
            }
        }
    }

    private static boolean isPulseOpsPath(String path) {
        return path != null && (path.equals("/pulseops") || path.startsWith("/pulseops/"));
    }
}
