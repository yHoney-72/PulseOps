package com.pulseops.brainservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "observability_snapshots")
public class ObservabilitySnapshotEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "service_name", nullable = false, length = 100)
    private String serviceName;

    @Column(name = "instance_id", nullable = false, length = 128)
    private String instanceId;

    @Column(name = "collected_at", nullable = false)
    private Instant collectedAt;

    @Column(name = "metrics_json", nullable = false, columnDefinition = "TEXT")
    private String metricsJson;

    protected ObservabilitySnapshotEntity() {}

    public ObservabilitySnapshotEntity(
            String serviceName, String instanceId, Instant collectedAt, String metricsJson) {
        this.serviceName = serviceName;
        this.instanceId = instanceId;
        this.collectedAt = collectedAt;
        this.metricsJson = metricsJson;
    }

    public String getServiceName() { return serviceName; }
    public String getInstanceId() { return instanceId; }
    public Instant getCollectedAt() { return collectedAt; }
    public String getMetricsJson() { return metricsJson; }
}
