package com.pulseops.starter.diagnostics;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class PulseOpsObservabilityCollectorTest {

    @Test
    void collectsRuntimeAndAggregatedHttpMetricsWithoutExportingMetricTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        Timer.builder("http.server.requests")
                .tag("method", "GET")
                .tag("status", "200")
                .tag("uri", "/customers/123")
                .register(registry)
                .record(Duration.ofMillis(37));
        Timer.builder("http.server.requests")
                .tag("method", "POST")
                .tag("status", "500")
                .tag("uri", "/payments/private-account")
                .register(registry)
                .record(Duration.ofMillis(19));

        PulseOpsObservabilityCollector collector = new PulseOpsObservabilityCollector(
                new MockEnvironment().withProperty("spring.application.name", "orders-service"),
                registry);

        PulseOpsMetricsSnapshot snapshot = collector.collect("LOCAL_JVM:test-id");

        assertThat(snapshot.schemaVersion()).isEqualTo(1);
        assertThat(snapshot.serviceName()).isEqualTo("orders-service");
        assertThat(snapshot.instanceId()).isEqualTo("LOCAL_JVM:test-id");
        assertThat(snapshot.collectedAt()).isNotNull();
        assertThat(snapshot.metrics())
                .containsKeys(
                        "jvm.memory.heap.used.bytes",
                        "jvm.memory.nonheap.used.bytes",
                        "jvm.threads.live",
                        "process.uptime.seconds",
                        "http.server.requests.count",
                        "http.server.requests.duration.seconds",
                        "http.server.requests.status.200.count",
                        "http.server.requests.status.500.count")
                .containsEntry("http.server.requests.count", 2.0)
                .containsEntry("http.server.requests.status.200.count", 1.0)
                .containsEntry("http.server.requests.status.500.count", 1.0);
        assertThat(snapshot.metrics().keySet())
                .noneMatch(key -> key.contains("customers") || key.contains("private-account"));
        assertThat(snapshot.metrics().size())
                .isLessThanOrEqualTo(PulseOpsMetricsSnapshot.MAX_METRICS);
    }

    @Test
    void preservesServiceIdentityAndOmitsUnavailableMeasurements() {
        PulseOpsObservabilityCollector collector = new PulseOpsObservabilityCollector(
                new MockEnvironment().withProperty("spring.application.name", "bad service/name"),
                null);

        PulseOpsMetricsSnapshot snapshot = collector.collect("instance");

        assertThat(snapshot.serviceName()).isEqualTo("bad service/name");
        assertThat(snapshot.metrics()).containsKeys(
                "jvm.memory.heap.used.bytes",
                "jvm.threads.live",
                "process.uptime.seconds");
        assertThat(snapshot.metrics().values()).allMatch(value ->
                Double.isFinite(value) && value >= 0);
    }
}
