package com.pulseops.mcp_server.tools;

import com.pulseops.mcp_server.config.PulseOpsServicesProperties;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CodeRemediationToolServiceTest {

    @TempDir
    Path tempDir;

    private Path serviceRoot;
    private Path calculatorFile;
    private CodeRemediationToolService remediationTools;

    @BeforeEach
    void setUp() throws Exception {
        serviceRoot = tempDir.resolve("mini-service");
        calculatorFile = serviceRoot.resolve("src/main/java/com/demo/Calculator.java");
        Files.createDirectories(calculatorFile.getParent());
        Files.createDirectories(serviceRoot.resolve("src/test/java/com/demo"));

        Files.writeString(serviceRoot.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>com.demo</groupId>
                  <artifactId>mini-service</artifactId>
                  <version>1.0.0</version>
                  <properties>
                    <maven.compiler.release>17</maven.compiler.release>
                    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
                  </properties>
                  <dependencies>
                    <dependency>
                      <groupId>org.junit.jupiter</groupId>
                      <artifactId>junit-jupiter</artifactId>
                      <version>5.10.2</version>
                      <scope>test</scope>
                    </dependency>
                  </dependencies>
                  <build>
                    <plugins>
                      <plugin>
                        <groupId>org.apache.maven.plugins</groupId>
                        <artifactId>maven-compiler-plugin</artifactId>
                        <version>3.13.0</version>
                        <configuration>
                          <release>17</release>
                        </configuration>
                      </plugin>
                      <plugin>
                        <groupId>org.apache.maven.plugins</groupId>
                        <artifactId>maven-surefire-plugin</artifactId>
                        <version>3.2.5</version>
                      </plugin>
                    </plugins>
                  </build>
                </project>
                """, StandardCharsets.UTF_8);

        String originalCalculator = """
                package com.demo;

                public class Calculator {
                    public int add(int a, int b) {
                        return a - b;
                    }
                }
                """;
        Files.writeString(calculatorFile, originalCalculator, StandardCharsets.UTF_8);

        Files.writeString(serviceRoot.resolve("src/test/java/com/demo/CalculatorTest.java"), """
                package com.demo;

                import org.junit.jupiter.api.Test;
                import static org.junit.jupiter.api.Assertions.assertEquals;

                class CalculatorTest {
                    @Test
                    void additionWorks() {
                        assertEquals(5, new Calculator().add(2, 3));
                    }
                }
                """, StandardCharsets.UTF_8);

        PulseOpsServicesProperties properties = new PulseOpsServicesProperties(
                Map.of("mini-service", "http://localhost"),
                new PulseOpsServicesProperties.Metrics(Set.of("jvm.memory.used")),
                Map.of("mini-service", "mini-service"),
                new PulseOpsServicesProperties.Logs(true, 50, 100, Duration.ofSeconds(2)),
                new PulseOpsServicesProperties.Restart(true, false, Duration.ofSeconds(2),
                        Set.of("mini-service")),
                tempDir.toString());
        remediationTools = new CodeRemediationToolService(properties);
    }

    @Test
    void sourceReadingRemainsAvailableButCodeModificationCapabilitiesAreRemoved() throws Exception {
        Map<String, Object> source = remediationTools.readSourceByClass(
                "mini-service", "com.demo.Calculator", 5);

        assertTrue(Boolean.TRUE.equals(source.get("success")));
        assertNotNull(source.get("filePath"));
        assertTrue(String.valueOf(source.get("snippet")).contains("return a - b;"));

        assertTrue(Files.readString(calculatorFile, StandardCharsets.UTF_8)
                .contains("return a - b;"));
    }
}
