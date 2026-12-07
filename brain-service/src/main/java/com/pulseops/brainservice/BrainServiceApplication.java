package com.pulseops.brainservice;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Profiles;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.scheduling.annotation.EnableScheduling;
import com.pulseops.brainservice.config.AiProperties;
import com.pulseops.brainservice.config.McpProperties;

@SpringBootApplication
@EnableScheduling
public class BrainServiceApplication {

    private static final Logger log = LoggerFactory.getLogger(BrainServiceApplication.class);

    public static void main(String[] args) {
        SpringApplication.run(BrainServiceApplication.class, args);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void announceDashboard(ApplicationReadyEvent event) {
        Environment environment = event.getApplicationContext().getEnvironment();
        String port = environment.getProperty("local.server.port",
                environment.getProperty("server.port", "8084"));
        String dashboardUrl = "http://localhost:" + port + "/";

        log.info("============================================================");
        log.info("PulseOps dashboard is live at {}", dashboardUrl);
        log.info("Service registration endpoint: {}/api/v1/registry/register",
                "http://localhost:" + port);
        log.info("============================================================");

        AiProperties ai = event.getApplicationContext().getBean(AiProperties.class);
        McpProperties mcp = event.getApplicationContext().getBean(McpProperties.class);
        boolean keyConfigured = ai.getApiKey() != null && !ai.getApiKey().isBlank();
        log.info("AI/RCA status: {} | provider={} | model={} | API key {} (value hidden)",
                ai.isEnabled() ? "enabled" : "disabled",
                ai.getProvider(), ai.getModel(),
                keyConfigured ? "configured" : "not configured");
        if (ai.isEnabled() && keyConfigured) {
            log.info("Gemini/OpenAI diagnosis calls will be logged as incidents are investigated.");
        } else if (!ai.isEnabled()) {
            log.info("To enable AI diagnosis, set PULSEOPS_AI_ENABLED=true and configure "
                    + "PULSEOPS_AI_PROVIDER, PULSEOPS_AI_MODEL and PULSEOPS_AI_API_KEY "
                    + "(or GEMINI_API_KEY for Gemini).");
        }
        log.info("MCP operations: {} (optional)", mcp.isEnabled() ? "enabled" : "disabled");
        boolean dryRun = environment.getProperty(
                "pulseops.remediation.dry-run", Boolean.class, true);
        boolean pollingEnabled = environment.getProperty(
                "pulseops.polling.enabled", Boolean.class, true);
        log.info("Incident monitoring does not execute remediation; configured remediation dry-run {} | health polling {}",
                dryRun ? "ON" : "OFF (explicit legacy approvals may execute live actions)",
                pollingEnabled ? "ON" : "OFF");

        boolean browserOpenEnabled = environment.getProperty(
                "pulseops.ui.open-browser",
                Boolean.class,
                environment.getProperty("pulseops.ui.auto-open", Boolean.class, true));
        if (!browserOpenEnabled) {
            log.debug("Browser launch disabled by pulseops.ui.open-browser");
            return;
        }
        if (isAutomatedTest(environment)) {
            log.debug("Skipping dashboard browser launch during automated tests");
            return;
        }
        openDashboard(dashboardUrl);
    }

    private boolean isAutomatedTest(Environment environment) {
        return environment.acceptsProfiles(Profiles.of("test"))
                || ClassUtils.isPresent(
                        "org.springframework.test.context.junit.jupiter.SpringExtension",
                        getClass().getClassLoader());
    }

    private void openDashboard(String dashboardUrl) {
        if (isLinuxDesktopSession()) {
            try {
                Process process = new ProcessBuilder("xdg-open", dashboardUrl).start();
                log.info("Opening PulseOps dashboard in the default browser");
                Thread monitor = new Thread(() -> {
                    try {
                        if (process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() != 0) {
                            log.warn("xdg-open could not open the PulseOps dashboard; "
                                    + "trying the desktop browser API");
                            browseDashboard(dashboardUrl);
                        }
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    }
                }, "pulseops-dashboard-browser");
                monitor.setDaemon(true);
                monitor.start();
                return;
            } catch (IOException | SecurityException exception) {
                log.warn("Could not launch xdg-open; trying the desktop browser API");
            }
        }

        browseDashboard(dashboardUrl);
    }

    private void browseDashboard(String dashboardUrl) {
        try {
            if (!Desktop.isDesktopSupported()) {
                log.warn("No desktop browser integration is available; open {} manually",
                        dashboardUrl);
                return;
            }
            Desktop desktop = Desktop.getDesktop();
            if (desktop.isSupported(Desktop.Action.BROWSE)) {
                desktop.browse(URI.create(dashboardUrl));
            } else {
                log.warn("No desktop browser integration is available; open {} manually",
                        dashboardUrl);
            }
        } catch (IOException | SecurityException | UnsupportedOperationException exception) {
            log.warn("Could not open the PulseOps dashboard automatically; open {} manually",
                    dashboardUrl);
        }
    }

    private boolean isLinuxDesktopSession() {
        return System.getProperty("os.name").toLowerCase().contains("linux")
                && (System.getenv("DISPLAY") != null || System.getenv("WAYLAND_DISPLAY") != null);
    }

}
