package com.pulseops.brainservice.entity;

import com.pulseops.brainservice.util.DatabaseText;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "monitoring_failure_states")
public class MonitoringFailureStateEntity {

    @Id
    @Column(name = "state_key", length = 512, nullable = false)
    private String stateKey;

    @Column(name = "service_name", nullable = false)
    private String serviceName;

    @Column(name = "instance_id")
    private String instanceId;

    @Column(name = "signal", nullable = false)
    private String signal;

    @Column(name = "failure_count", nullable = false)
    private int failureCount;

    @Column(name = "last_observed_at", nullable = false)
    private Instant lastObservedAt;

    public MonitoringFailureStateEntity() {}

    public MonitoringFailureStateEntity(
            String stateKey,
            String serviceName,
            String instanceId,
            String signal,
            int failureCount,
            Instant lastObservedAt) {
        this.stateKey = DatabaseText.limit(stateKey, 512);
        this.serviceName = DatabaseText.limit(serviceName, DatabaseText.VARCHAR_LIMIT);
        this.instanceId = DatabaseText.limit(instanceId, DatabaseText.VARCHAR_LIMIT);
        this.signal = DatabaseText.limit(signal, DatabaseText.VARCHAR_LIMIT);
        this.failureCount = failureCount;
        this.lastObservedAt = lastObservedAt;
    }

    public String getStateKey() { return stateKey; }
    public String getServiceName() { return serviceName; }
    public String getInstanceId() { return instanceId; }
    public String getSignal() { return signal; }
    public int getFailureCount() { return failureCount; }
    public void setFailureCount(int failureCount) { this.failureCount = failureCount; }
    public Instant getLastObservedAt() { return lastObservedAt; }
    public void setLastObservedAt(Instant lastObservedAt) { this.lastObservedAt = lastObservedAt; }
}
