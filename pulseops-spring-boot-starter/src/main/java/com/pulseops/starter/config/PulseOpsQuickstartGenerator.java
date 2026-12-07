package com.pulseops.starter.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;

public final class PulseOpsQuickstartGenerator {

    private static final Logger log = LoggerFactory.getLogger(PulseOpsQuickstartGenerator.class);
    private static final String HASH_MARKER_PREFIX =
            "<!-- PulseOps generated-content-sha256: ";

    private final PulseOpsProperties properties;
    private final Environment environment;
    private final AtomicBoolean generated = new AtomicBoolean();

    public PulseOpsQuickstartGenerator(PulseOpsProperties properties, Environment environment) {
        this.properties = properties;
        this.environment = environment;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void generateOnApplicationReady() {
        generate(Path.of(System.getProperty("user.dir")));
    }

    void generate(Path workingDir) {
        if (!generated.compareAndSet(false, true)) {
            return;
        }

        Path quickstart = workingDir.resolve("PULSEOPS_QUICKSTART.md");
        try {
            String content = renderQuickstart();
            String generatedContent = addGeneratedContentMarker(content);
            if (Files.exists(quickstart)) {
                String existing = Files.readString(quickstart, StandardCharsets.UTF_8);
                if (!isUnmodifiedGeneratedContent(existing)) {
                    log.info("Keeping existing {}; manual edits are preserved", quickstart);
                    return;
                }
                if (existing.equals(generatedContent)) {
                    log.info("PulseOps quickstart is current at {}", quickstart);
                    return;
                }
                Files.writeString(quickstart, generatedContent, StandardCharsets.UTF_8,
                        StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
                log.info("Refreshed generated PulseOps quickstart at {}", quickstart);
                return;
            }
            Files.createDirectories(quickstart.getParent());
            Files.writeString(
                    quickstart,
                    generatedContent,
                    StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE);
            log.info("Generated PulseOps quickstart at {}", quickstart);
        } catch (FileAlreadyExistsException exception) {
            log.info("Keeping existing {}; manual edits are preserved", quickstart);
        } catch (IOException | SecurityException exception) {
            log.warn("Could not write PulseOps quickstart at {}; service startup will continue",
                    quickstart, exception);
        }
    }

    private String addGeneratedContentMarker(String content) throws IOException {
        return content + HASH_MARKER_PREFIX + sha256(content) + " -->\n";
    }

    private boolean isUnmodifiedGeneratedContent(String existing) throws IOException {
        int markerIndex = existing.lastIndexOf(HASH_MARKER_PREFIX);
        if (markerIndex < 0) {
            return false;
        }
        int markerEnd = existing.indexOf(" -->", markerIndex);
        if (markerEnd < 0 || !existing.substring(markerEnd + 4).isBlank()) {
            return false;
        }
        String originalContent = existing.substring(0, markerIndex);
        String expectedHash = existing.substring(markerIndex + HASH_MARKER_PREFIX.length(), markerEnd);
        return expectedHash.equals(sha256(originalContent));
    }

    private String sha256(String content) throws IOException {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IOException("SHA-256 is unavailable", exception);
        }
    }

    private String renderQuickstart() throws IOException {
        String serviceName = environment.getProperty("spring.application.name", "unknown-service");
        String port = environment.getProperty(
                "local.server.port",
                environment.getProperty("server.port", "8080"));
        String runtimeType = properties.getRuntimeType().isBlank()
                ? RuntimeEnvironment.detectRuntimeType()
                : properties.getRuntimeType().trim().toUpperCase(java.util.Locale.ROOT);
        String serverUrl = properties.getServerUrl(environment);

        try (InputStream template = PulseOpsQuickstartGenerator.class.getResourceAsStream(
                "/META-INF/PULSEOPS_QUICKSTART.md")) {
            if (template == null) {
                throw new IOException("Packaged PULSEOPS_QUICKSTART.md template is missing");
            }
            return new String(template.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("@SERVICE_NAME@", serviceName)
                    .replace("@SERVICE_PORT@", port)
                    .replace("@RUNTIME_TYPE@", runtimeType)
                    .replace("@PULSEOPS_SERVER_URL@", serverUrl);
        }
    }
}
