package com.pulseops.starter.chaos;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.pulseops.starter.config.PulseOpsProperties;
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
        PulseOpsChaosFilter filter = new PulseOpsChaosFilter(null, null, null, properties);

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
        PulseOpsChaosFilter filter = new PulseOpsChaosFilter(null, null, null, properties);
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
        PulseOpsChaosFilter filter = new PulseOpsChaosFilter(null, null, null, properties);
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
}
