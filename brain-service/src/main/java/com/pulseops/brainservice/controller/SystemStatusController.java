package com.pulseops.brainservice.controller;

import com.pulseops.brainservice.config.AiProperties;
import com.pulseops.brainservice.config.McpProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/system")
public class SystemStatusController {

    private final AiProperties aiProperties;
    private final McpProperties mcpProperties;
    private final Environment environment;

    public SystemStatusController(AiProperties aiProperties, McpProperties mcpProperties,
                                  Environment environment) {
        this.aiProperties = aiProperties;
        this.mcpProperties = mcpProperties;
        this.environment = environment;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        int port = environment.getProperty("local.server.port", Integer.class,
                environment.getProperty("server.port", Integer.class, 8084));
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("aiEnabled", aiProperties.isEnabled());
        status.put("aiProvider", aiProperties.getProvider());
        status.put("aiModel", aiProperties.getModel());
        status.put("aiApiKeyConfigured",
                aiProperties.getApiKey() != null && !aiProperties.getApiKey().isBlank());
        status.put("mcpEnabled", mcpProperties.isEnabled());
        status.put("remediationDryRun",
                environment.getProperty("pulseops.remediation.dry-run", Boolean.class, true));
        status.put("healthPollingEnabled",
                environment.getProperty("pulseops.polling.enabled", Boolean.class, true));
        status.put("dashboardUrl", "http://localhost:" + port + "/");
        return status;
    }
}
