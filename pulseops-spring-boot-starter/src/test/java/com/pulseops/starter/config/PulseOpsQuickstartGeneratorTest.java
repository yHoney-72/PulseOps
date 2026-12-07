package com.pulseops.starter.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

class PulseOpsQuickstartGeneratorTest {

    @TempDir
    Path tempDir;

    @Test
    void writesDetectedServiceDetailsAndRequiredGuidanceOnce() throws Exception {
        PulseOpsProperties properties = new PulseOpsProperties();
        properties.setRuntimeType("local_jvm");
        properties.setServerUrl("http://pulseops.internal:8084/");
        MockEnvironment environment = new MockEnvironment()
                .withProperty("spring.application.name", "testing")
                .withProperty("local.server.port", "9123");
        PulseOpsQuickstartGenerator generator =
                new PulseOpsQuickstartGenerator(properties, environment);

        generator.generate(tempDir);
        Path quickstart = tempDir.resolve("PULSEOPS_QUICKSTART.md");
        String generated = Files.readString(quickstart);

        assertTrue(generated.contains("| Service name | `testing` |"));
        assertTrue(generated.contains("| Bound service port | `9123` |"));
        assertTrue(generated.contains("| Detected runtime | `LOCAL_JVM` |"));
        assertTrue(generated.contains("http://pulseops.internal:8084/"));
        assertTrue(generated.contains("creates a missing file"));
        assertTrue(generated.contains("your application's database"));
        assertTrue(generated.contains("AI diagnosis is off by default"));
        assertTrue(generated.contains("platform owner's free or paid model account"));
        assertTrue(generated.contains("lsof -nP -iTCP:8084 -sTCP:LISTEN"));
        assertTrue(generated.contains("ss -ltnp"));
        assertTrue(generated.contains("pulseops.server-url` / `PULSEOPS_SERVER_URL`"));
        assertTrue(generated.contains("http://localhost:8086"));
        assertTrue(generated.contains("HTTP 500 errors"));
        assertTrue(generated.contains("Chaos and Recovery controls"));
        assertTrue(generated.contains("`DOCKER`"));
        assertTrue(generated.contains("`SYSTEMD`"));
        assertTrue(generated.contains("| ON | OFF | ON |"));
        assertTrue(generated.contains("| ON | ON | ON |"));
        assertTrue(generated.contains("| OFF | OFF or ON | Either |"));
        assertTrue(generated.contains("PULSEOPS_REMEDIATION_DRY_RUN=false"));
        assertTrue(generated.contains("GEMINI_API_KEY"));
        assertTrue(generated.contains("`X-PulseOps-Key`"));
        assertTrue(generated.contains(
                "Set the same non-empty secret in the service and Brain Service environments"));
        assertFalse(generated.contains("GITHUB_TOKEN"));
        assertTrue(generated.contains("`AWAITING_APPROVAL`"));
        assertTrue(generated.contains("| `LOCAL_JVM` | Restart is disabled for `LOCAL_JVM`"));
        assertTrue(!generated.contains("@SERVICE_NAME@"));
        assertTrue(!generated.contains("@PULSEOPS_SERVER_URL@"));

        environment.setProperty("spring.application.name", "updated-service");
        environment.setProperty("local.server.port", "9210");
        properties.setServerUrl("http://localhost:8090");
        new PulseOpsQuickstartGenerator(properties, environment).generate(tempDir);
        String refreshed = Files.readString(quickstart);
        assertTrue(refreshed.contains("| Service name | `updated-service` |"));
        assertTrue(refreshed.contains("| Bound service port | `9210` |"));
        assertTrue(refreshed.contains("http://localhost:8090"));

        String editedGeneratedCopy = refreshed.replace(
                "Welcome! This handbook", "My notes: Welcome! This handbook");
        Files.writeString(quickstart, editedGeneratedCopy);
        new PulseOpsQuickstartGenerator(properties, environment).generate(tempDir);
        assertEquals(editedGeneratedCopy, Files.readString(quickstart));
    }

    @Test
    void usesDefaultsWhenOptionalPropertiesAreMissing() throws Exception {
        PulseOpsQuickstartGenerator generator = new PulseOpsQuickstartGenerator(
                new PulseOpsProperties(), new MockEnvironment());

        generator.generate(tempDir);

        String generated = Files.readString(tempDir.resolve("PULSEOPS_QUICKSTART.md"));
        assertTrue(generated.contains("| Service name | `unknown-service` |"));
        assertTrue(generated.contains("| Bound service port | `8080` |"));
        assertTrue(generated.contains("| PulseOps server URL | `http://127.0.0.1:8084` |"));
    }

    @Test
    void packagesTheQuickstartTemplateInStarterResources() throws Exception {
        try (var template = PulseOpsQuickstartGenerator.class.getResourceAsStream(
                "/META-INF/PULSEOPS_QUICKSTART.md")) {
            assertTrue(template != null);
            String markdown = new String(template.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(markdown.contains("## 4. Your database and configuration"));
            assertTrue(markdown.contains("## 5. AI models, routers, and keys"));
            assertTrue(markdown.contains("## 8. Ports and dashboard tour"));
            assertTrue(markdown.contains("@SERVICE_NAME@"));
        }
    }
}
