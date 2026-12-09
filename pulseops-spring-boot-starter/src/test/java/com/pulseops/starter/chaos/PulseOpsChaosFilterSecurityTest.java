package com.pulseops.starter.chaos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pulseops.starter.config.PulseOpsProperties;
import com.pulseops.starter.diagnostics.PulseOpsExceptionTracker;
import com.pulseops.starter.healing.PulseOpsLiveHealingService;
import com.pulseops.starter.security.PulseOpsEndpointSecurityFilter;
import jakarta.servlet.FilterChain;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class PulseOpsChaosFilterSecurityTest {

    @Test
    void everyPulseOpsRouteRejectsRequestsWhenConsumerKeyIsBlank() throws Exception {
        PulseOpsProperties properties = new PulseOpsProperties();
        properties.getSecurity().setApiKey("");
        PulseOpsEndpointSecurityFilter filter = new PulseOpsEndpointSecurityFilter(properties);

        for (String path : List.of(
                "/pulseops/runtime",
                "/pulseops/logs",
                "/pulseops/exceptions",
                "/pulseops/metrics",
                "/pulseops/chaos",
                "/pulseops/heal")) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            request.setServletPath(path);
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = (ignoredRequest, ignoredResponse) -> {
                throw new AssertionError("Unauthenticated PulseOps request reached the application");
            };

            filter.doFilter(request, response, chain);

            assertEquals(401, response.getStatus(), path);
        }
    }

    @Test
    void incorrectConsumerKeyIsRejected() throws Exception {
        PulseOpsProperties properties = new PulseOpsProperties();
        properties.getSecurity().setApiKey("expected-key");
        PulseOpsEndpointSecurityFilter filter = new PulseOpsEndpointSecurityFilter(properties);
        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/pulseops/runtime");
        request.setServletPath("/pulseops/runtime");
        request.addHeader("X-PulseOps-Key", "wrong-key");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (ignoredRequest, ignoredResponse) -> {
            throw new AssertionError("Invalid consumer key reached the application");
        });

        assertEquals(401, response.getStatus());
    }

    @Test
    void consumerKeyCannotAuthorizeChaosOrHealingActions() throws Exception {
        PulseOpsProperties properties = new PulseOpsProperties();
        properties.getSecurity().setApiKey("consumer-key");
        properties.getSecurity().setOperatorApiKey("operator-key");
        PulseOpsEndpointSecurityFilter filter = new PulseOpsEndpointSecurityFilter(properties);
        MockHttpServletRequest request =
                new MockHttpServletRequest("POST", "/pulseops/heal");
        request.setServletPath("/pulseops/heal");
        request.addHeader("X-PulseOps-Key", "consumer-key");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (ignoredRequest, ignoredResponse) -> {
            throw new AssertionError("Consumer key authorized an operator action");
        });

        assertEquals(401, response.getStatus());
    }

    @Test
    void chaosFilterUsesAtomicInFlightSlotControlAcrossDynamicThrottleResizes() throws Exception {
        PulseOpsChaosService chaosService = new PulseOpsChaosService();
        PulseOpsLiveHealingService healingService = new PulseOpsLiveHealingService(null, chaosService);
        PulseOpsChaosFilter filter = new PulseOpsChaosFilter(
                chaosService, healingService, new PulseOpsExceptionTracker());

        healingService.applyTrafficThrottle(1);
        assertTrue(healingService.tryAcquireRequestSlot());

        MockHttpServletRequest throttledReq = new MockHttpServletRequest("GET", "/api/orders");
        throttledReq.setServletPath("/api/orders");
        MockHttpServletResponse throttledRes = new MockHttpServletResponse();
        filter.doFilter(throttledReq, throttledRes, (req, res) -> {
            throw new AssertionError("Throttled request should not invoke downstream chain");
        });
        assertEquals(429, throttledRes.getStatus());

        // Dynamic throttle update must preserve accurate in-flight accounting without orphaning permits.
        healingService.applyTrafficThrottle(2);
        assertEquals(1, healingService.getAvailableRequestSlots());
        assertTrue(healingService.tryAcquireRequestSlot());
        assertFalse(healingService.tryAcquireRequestSlot());

        healingService.releaseRequestSlot();
        healingService.releaseRequestSlot();
        assertEquals(0, healingService.getInFlightRequests());
        assertEquals(2, healingService.getAvailableRequestSlots());
    }
}
