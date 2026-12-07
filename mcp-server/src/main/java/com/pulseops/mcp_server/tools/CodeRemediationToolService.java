package com.pulseops.mcp_server.tools;

import com.pulseops.mcp_server.config.PulseOpsServicesProperties;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
public class CodeRemediationToolService {

    private final PulseOpsServicesProperties properties;

    public CodeRemediationToolService(PulseOpsServicesProperties properties) {
        this.properties = properties;
    }

    @Tool(description = "Read Java source context for a fully qualified class and stack-frame line")
    public Map<String, Object> readSourceByClass(
            @ToolParam(description = "Service directory name") String serviceName,
            @ToolParam(description = "Fully qualified Java class name") String className,
            @ToolParam(description = "Exception line number") int lineNumber) {
        Map<String, Object> result = new LinkedHashMap<>();
        try {
            Path file = resolveSourceFile(serviceName, className);
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            int center = Math.max(1, lineNumber);
            int start = Math.max(1, center - 25);
            int end = Math.min(lines.size(), center + 25);
            StringBuilder snippet = new StringBuilder();
            for (int i = start; i <= end; i++) {
                snippet.append(String.format("%6d  %s%n", i, lines.get(i - 1)));
            }
            result.put("success", true);
            result.put("filePath", file.toAbsolutePath().normalize().toString());
            result.put("snippet", snippet.toString());
            result.put("startLine", start);
            result.put("endLine", end);
        } catch (Exception exception) {
            result.put("success", false);
            result.put("error", "Source could not be read");
        }
        return result;
    }

    private Path resolveSourceFile(String serviceName, String className) throws Exception {
        if (className == null || className.isBlank()
                || className.contains("..") || className.startsWith("/")
                || className.contains("\\")) {
            throw new IllegalArgumentException("Invalid class name");
        }
        if (serviceName == null || serviceName.isBlank()) {
            throw new IllegalArgumentException("Invalid service name");
        }
        Path servicePath = Path.of(serviceName);
        if (servicePath.isAbsolute() || servicePath.normalize().startsWith("..")
                || serviceName.contains("/") || serviceName.contains("\\")) {
            throw new IllegalArgumentException("Invalid service name");
        }
        String classPath = className.replace('$', '.').replace('.', '/');
        Path serviceRoot = workspaceRoot().resolve(serviceName).normalize().toRealPath().normalize();
        Path relativeJavaPath = Path.of(classPath + ".java");
        for (Path sourceRoot : List.of(
                serviceRoot.resolve("src/main/java"),
                serviceRoot.resolve("src/test/java"),
                serviceRoot.resolve("src"))) {
            if (!Files.isDirectory(sourceRoot)) {
                continue;
            }
            Path realSourceRoot = sourceRoot.toRealPath().normalize();
            if (!realSourceRoot.startsWith(serviceRoot)) {
                throw new IllegalArgumentException("Source root resolves outside the service directory");
            }
            Path source = sourceRoot.resolve(relativeJavaPath).normalize();
            if (!source.startsWith(sourceRoot.normalize()) || !Files.isRegularFile(source)) {
                continue;
            }
            Path realSource = source.toRealPath().normalize();
            if (!realSource.startsWith(realSourceRoot) || !realSource.startsWith(serviceRoot)) {
                throw new IllegalArgumentException("Source file resolves outside the service directory");
            }
            return realSource;
        }
        throw new IllegalArgumentException("Source file not found");
    }

    private Path workspaceRoot() {
        String configured = properties.workspaceRoot();
        if (configured == null || configured.isBlank()) {
            return Path.of("..").toAbsolutePath().normalize();
        }
        Path root = Path.of(configured);
        return root.isAbsolute() ? root.normalize() : root.toAbsolutePath().normalize();
    }
}
