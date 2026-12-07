package com.pulseops.starter.security;

import static org.junit.jupiter.api.Assertions.assertEquals;

import jakarta.servlet.FilterChain;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class PulseOpsActuatorSecurityFilterTest {

    @Test
    void protectedActuatorEndpointsFailClosedWithoutConfiguredToken() throws Exception {
        PulseOpsActuatorSecurityFilter filter = new PulseOpsActuatorSecurityFilter("");
        for (String path : List.of("/actuator/prometheus", "/actuator/info", "/actuator/metrics")) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            request.setServletPath(path);
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = (ignoredRequest, ignoredResponse) -> {
                throw new AssertionError("Protected Actuator request reached the application");
            };

            filter.doFilter(request, response, chain);

            assertEquals(401, response.getStatus(), path);
        }
    }

    @Test
    void configuredTokenProtectsMetricsWhileHealthRemainsAvailable() throws Exception {
        PulseOpsActuatorSecurityFilter filter =
                new PulseOpsActuatorSecurityFilter("monitoring-token");
        MockHttpServletRequest request = new MockHttpServletRequest(
                "GET", "/actuator/prometheus");
        request.setServletPath("/actuator/prometheus");
        request.addHeader("Authorization", "Bearer monitoring-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = (ignoredRequest, ignoredResponse) -> {};

        filter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus());

        MockHttpServletRequest healthRequest =
                new MockHttpServletRequest("GET", "/actuator/health");
        healthRequest.setServletPath("/actuator/health");
        MockHttpServletResponse healthResponse = new MockHttpServletResponse();
        filter.doFilter(healthRequest, healthResponse, chain);

        assertEquals(200, healthResponse.getStatus());
    }

    @Test
    void customActuatorBasePathProtectsMetricsAndLeavesHealthPublic() throws Exception {
        PulseOpsActuatorSecurityFilter filter =
                new PulseOpsActuatorSecurityFilter("monitoring-token", "/manage/");
        FilterChain allowChain = (ignoredRequest, ignoredResponse) -> {};

        MockHttpServletRequest unauthMetrics = new MockHttpServletRequest("GET", "/manage/prometheus");
        unauthMetrics.setServletPath("/manage/prometheus");
        MockHttpServletResponse unauthMetricsResponse = new MockHttpServletResponse();
        filter.doFilter(unauthMetrics, unauthMetricsResponse, (req, res) -> {
            throw new AssertionError("Unauthenticated /manage/prometheus should be rejected");
        });
        assertEquals(401, unauthMetricsResponse.getStatus());

        MockHttpServletRequest authMetrics = new MockHttpServletRequest("GET", "/manage/prometheus");
        authMetrics.setServletPath("/manage/prometheus");
        authMetrics.addHeader("Authorization", "Bearer monitoring-token");
        MockHttpServletResponse authMetricsResponse = new MockHttpServletResponse();
        filter.doFilter(authMetrics, authMetricsResponse, allowChain);
        assertEquals(200, authMetricsResponse.getStatus());

        MockHttpServletRequest customHealth = new MockHttpServletRequest("GET", "/manage/health");
        customHealth.setServletPath("/manage/health");
        MockHttpServletResponse customHealthResponse = new MockHttpServletResponse();
        filter.doFilter(customHealth, customHealthResponse, allowChain);
        assertEquals(200, customHealthResponse.getStatus());

        MockHttpServletRequest unrelatedRoot = new MockHttpServletRequest("GET", "/orders");
        unrelatedRoot.setServletPath("/orders");
        MockHttpServletResponse unrelatedResponse = new MockHttpServletResponse();
        filter.doFilter(unrelatedRoot, unrelatedResponse, allowChain);
        assertEquals(200, unrelatedResponse.getStatus());
    }

    @Test
    void slashBasePathFallsBackToDefaultActuatorPathWithoutLockingDownRootRoutes() throws Exception {
        PulseOpsActuatorSecurityFilter filter = new PulseOpsActuatorSecurityFilter("", "/");
        FilterChain allowChain = (ignoredRequest, ignoredResponse) -> {};

        MockHttpServletRequest appRequest = new MockHttpServletRequest("GET", "/api/orders");
        appRequest.setServletPath("/api/orders");
        MockHttpServletResponse appResponse = new MockHttpServletResponse();
        filter.doFilter(appRequest, appResponse, allowChain);
        assertEquals(200, appResponse.getStatus());

        MockHttpServletRequest actuatorRequest = new MockHttpServletRequest("GET", "/actuator/prometheus");
        actuatorRequest.setServletPath("/actuator/prometheus");
        MockHttpServletResponse actuatorResponse = new MockHttpServletResponse();
        filter.doFilter(actuatorRequest, actuatorResponse, (req, res) -> {
            throw new AssertionError("Protected /actuator/prometheus should fail closed");
        });
        assertEquals(401, actuatorResponse.getStatus());
    }
}
