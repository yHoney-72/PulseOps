package com.pulseops.brainservice.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pulseops.brainservice.config.AiProperties;
import com.pulseops.brainservice.config.McpProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class SystemStatusControllerTest {

    @Test
    void reportsProviderConfigurationWithoutExposingTheApiKey() {
        AiProperties ai = new AiProperties();
        ai.setEnabled(true);
        ai.setApiKey("a-secret-value");
        McpProperties mcp = new McpProperties();
        mcp.setEnabled(false);
        MockEnvironment environment = new MockEnvironment()
                .withProperty("server.port", "8084");

        var status = new SystemStatusController(ai, mcp, environment).status();

        assertTrue((Boolean) status.get("aiEnabled"));
        assertTrue((Boolean) status.get("aiApiKeyConfigured"));
        assertFalse((Boolean) status.get("mcpEnabled"));
        assertTrue((Boolean) status.get("remediationDryRun"));
        assertTrue((Boolean) status.get("healthPollingEnabled"));
        assertEquals("google-gemini", status.get("aiProvider"));
        assertEquals("http://localhost:8084/", status.get("dashboardUrl"));
        assertFalse(status.containsValue("a-secret-value"));
    }
}
