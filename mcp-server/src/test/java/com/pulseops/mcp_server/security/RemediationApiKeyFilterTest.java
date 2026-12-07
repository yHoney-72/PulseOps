package com.pulseops.mcp_server.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RemediationApiKeyFilterTest {

    @Test
    void requiresTrustedKeyForMcpTransportRequests() throws Exception {
        RemediationApiKeyFilter filter = new RemediationApiKeyFilter("operator-key");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setServletPath("/mcp");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        org.mockito.Mockito.verifyNoInteractions(chain);
    }

    @Test
    void allowsMcpTransportRequestsWithOperatorKey() throws Exception {
        RemediationApiKeyFilter filter = new RemediationApiKeyFilter("operator-key");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setServletPath("/mcp");
        request.addHeader("X-PulseOps-Operator-Key", "operator-key");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
    }

    @Test
    void blankConfiguredOperatorKeyFailsClosed() throws Exception {
        RemediationApiKeyFilter filter = new RemediationApiKeyFilter("");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setServletPath("/api/v1/remediation/source");
        request.addHeader("X-PulseOps-Operator-Key", "operator-key");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertEquals(401, response.getStatus());
        org.mockito.Mockito.verifyNoInteractions(chain);
    }
}
