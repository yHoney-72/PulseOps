package com.pulseops.brainservice.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class OperatorApiKeyFilterTest {

    @Test
    void protectsLegacyIncidentCollectionAndApprovalRoutes() throws Exception {
        OperatorApiKeyFilter filter = new OperatorApiKeyFilter("operator-secret");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setServletPath("/api/v1/incidents");
        request.setMethod("GET");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        verifyNoInteractions(chain);
    }

    @Test
    void blankOperatorKeyFailsClosedForRegistryPolicyAndDoesNotAcceptConsumerKey() throws Exception {
        OperatorApiKeyFilter filter = new OperatorApiKeyFilter("");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setServletPath("/api/v1/registry/services/payment/policy");
        request.setMethod("PATCH");
        request.addHeader("X-PulseOps-Key", "consumer-secret");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        verifyNoInteractions(chain);
    }

    @Test
    void protectsRegistryEnumerationAndLogsProxy() throws Exception {
        OperatorApiKeyFilter filter = new OperatorApiKeyFilter("operator-secret");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setServletPath("/api/v1/registry/services/payment/logs");
        request.setMethod("GET");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        verifyNoInteractions(chain);
    }

    @Test
    void consumerRegistrationRemainsOutsideOperatorBoundary() throws Exception {
        OperatorApiKeyFilter filter = new OperatorApiKeyFilter("operator-secret");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setServletPath("/api/v1/registry/register");
        request.setMethod("POST");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    void acceptsOnlyConfiguredOperatorHeaderForIncidentLifecycle() throws Exception {
        OperatorApiKeyFilter filter = new OperatorApiKeyFilter("operator-secret");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setServletPath("/api/v1/incident-lifecycle/incidents");
        request.setMethod("GET");
        request.addHeader("X-PulseOps-Operator-Key", "operator-secret");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    void allowsAuthenticatedOidcSessionOnObservabilityRoutesEvenWhenOperatorKeyIsBlank()
            throws Exception {
        OperatorApiKeyFilter filter = new OperatorApiKeyFilter("");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setServletPath("/api/v1/observability/history");
        request.setMethod("GET");
        request.getSession(true).setAttribute(
                com.pulseops.brainservice.controller.OperatorSessionController.AUTHENTICATED_ATTRIBUTE,
                Boolean.TRUE);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    void allowsSpringSecurityOidcPrincipalOnObservabilitySnapshotRoute() throws Exception {
        OperatorApiKeyFilter filter = new OperatorApiKeyFilter("");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setServletPath("/api/v1/observability/snapshots/inst-1");
        request.setMethod("GET");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        org.springframework.security.core.context.SecurityContextHolder.getContext()
                .setAuthentication(new org.springframework.security.authentication
                        .UsernamePasswordAuthenticationToken(
                        "viewer-user", "N/A",
                        java.util.List.of(new org.springframework.security.core.authority
                                .SimpleGrantedAuthority("ROLE_VIEWER"))));
        try {
            filter.doFilter(request, response, chain);
            verify(chain).doFilter(request, response);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }
}
