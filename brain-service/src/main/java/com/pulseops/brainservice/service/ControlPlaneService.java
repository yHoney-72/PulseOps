package com.pulseops.brainservice.service;

import com.pulseops.brainservice.dto.ControlPlaneInstanceView;
import com.pulseops.brainservice.dto.ControlPlaneServiceView;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.entity.RegisteredServiceInstanceEntity;
import com.pulseops.brainservice.repository.RegisteredServiceInstanceRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class ControlPlaneService {

    private final RegisteredServiceRepository serviceRepository;
    private final RegisteredServiceInstanceRepository instanceRepository;
    private final ObservabilitySnapshotStore snapshotStore;

    @Value("${pulseops.registry.instance-timeout-ms:30000}")
    private long instanceTimeoutMs = 30_000;

    @Value("${pulseops.polling.interval-ms:10000}")
    private long pollingIntervalMs = 10_000;

    public ControlPlaneService(
            RegisteredServiceRepository serviceRepository,
            RegisteredServiceInstanceRepository instanceRepository,
            ObservabilitySnapshotStore snapshotStore) {
        this.serviceRepository = serviceRepository;
        this.instanceRepository = instanceRepository;
        this.snapshotStore = snapshotStore;
    }

    public List<ControlPlaneServiceView> listServices() {
        return serviceRepository.findAll().stream()
                .map(this::toServiceView)
                .sorted(Comparator.comparing(ControlPlaneServiceView::serviceName))
                .toList();
    }

    public Optional<ControlPlaneServiceView> getService(String serviceName) {
        return serviceRepository.findById(serviceName).map(this::toServiceView);
    }

    public Optional<List<ControlPlaneInstanceView>> listInstances(String serviceName) {
        if (!serviceRepository.existsById(serviceName)) {
            return Optional.empty();
        }
        return Optional.of(instanceRepository
                .findAllByServiceNameOrderByLastHeartbeatAtDesc(serviceName).stream()
                .map(this::toInstanceView)
                .toList());
    }

    public Optional<ControlPlaneInstanceView> getInstance(String instanceId) {
        return instanceRepository.findById(instanceId).map(this::toInstanceView);
    }

    private ControlPlaneServiceView toServiceView(RegisteredServiceEntity service) {
        List<ControlPlaneInstanceView> instances = instanceRepository
                .findAllByServiceNameOrderByLastHeartbeatAtDesc(service.getServiceName()).stream()
                .map(this::toInstanceView)
                .toList();
        Instant latestHeartbeat = instances.stream()
                .map(ControlPlaneInstanceView::lastHeartbeatAt)
                .filter(value -> value != null)
                .max(Instant::compareTo)
                .orElse(service.getLastHeartbeat());
        int healthyInstances = (int) instances.stream()
                .filter(instance -> "HEALTHY".equals(instance.availability()))
                .count();
        return new ControlPlaneServiceView(
                service.getServiceName(),
                aggregateState(instances),
                instances.size(),
                healthyInstances,
                latestHeartbeat,
                instances);
    }

    private ControlPlaneInstanceView toInstanceView(RegisteredServiceInstanceEntity instance) {
        Instant now = Instant.now();
        boolean stopped = "STOPPED".equalsIgnoreCase(instance.getStatus());
        boolean heartbeatFresh = instance.getLastHeartbeatAt() != null
                && !instance.getLastHeartbeatAt().isBefore(
                        now.minusMillis(Math.max(1, instanceTimeoutMs)));
        Instant healthCheckedAt = instance.getHealthCheckedAt();
        boolean healthFresh = healthCheckedAt != null
                && !healthCheckedAt.isBefore(now.minusMillis(evidenceFreshnessWindowMs()));

        String availability;
        if (stopped) {
            availability = "STOPPED";
        } else if (!heartbeatFresh) {
            availability = "STALE";
        } else if (!healthFresh) {
            availability = "UNKNOWN";
        } else if ("HEALTHY".equals(instance.getHealthState())) {
            availability = "HEALTHY";
        } else if ("UNHEALTHY".equals(instance.getHealthState())) {
            availability = "UNHEALTHY";
        } else if ("UNREACHABLE".equals(instance.getHealthState())) {
            availability = "UNREACHABLE";
        } else {
            availability = "UNKNOWN";
        }

        var snapshot = snapshotStore.get(instance.getInstanceId()).orElse(null);
        String observabilityState = snapshot == null ? "MISSING"
                : snapshot.collectedAt().isBefore(now.minusMillis(evidenceFreshnessWindowMs()))
                        ? "STALE" : "AVAILABLE";
        boolean registered = !stopped && heartbeatFresh;
        return new ControlPlaneInstanceView(
                instance.getServiceName(),
                instance.getInstanceId(),
                instance.getHost(),
                instance.getHostIp(),
                instance.getPort(),
                instance.getPid(),
                instance.getRuntimeType(),
                instance.getJavaVersion(),
                instance.getJavaVendor(),
                registered ? "REGISTERED" : stopped ? "DEREGISTERED" : "STALE",
                availability,
                instance.getLastHeartbeatAt(),
                new ControlPlaneInstanceView.HealthEvidence(
                        normalizedHealthState(instance.getHealthState()), healthCheckedAt),
                new ControlPlaneInstanceView.DiagnosticAvailability(
                        instance.getHealthUrl() != null && !instance.getHealthUrl().isBlank(),
                        instance.getHealthUrl() != null && !instance.getHealthUrl().isBlank(),
                        instance.getLogsUrl() != null && !instance.getLogsUrl().isBlank(),
                        instance.getLogsUrl() != null && !instance.getLogsUrl().isBlank(),
                        snapshot != null,
                        snapshot == null ? null : snapshot.collectedAt(),
                        observabilityState));
    }

    private long evidenceFreshnessWindowMs() {
        long interval = Math.max(1, pollingIntervalMs);
        long threeIntervals = interval > Long.MAX_VALUE / 3
                ? Long.MAX_VALUE : interval * 3;
        return Math.max(Math.max(1, instanceTimeoutMs), threeIntervals);
    }

    private String normalizedHealthState(String healthState) {
        if ("HEALTHY".equals(healthState)
                || "UNHEALTHY".equals(healthState)
                || "UNREACHABLE".equals(healthState)) {
            return healthState;
        }
        return "UNKNOWN";
    }

    private String aggregateState(List<ControlPlaneInstanceView> instances) {
        if (instances.isEmpty()) {
            return "UNKNOWN";
        }
        if (instances.stream().anyMatch(instance -> "HEALTHY".equals(instance.availability()))) {
            return "HEALTHY";
        }
        for (String state : List.of("UNHEALTHY", "UNREACHABLE", "UNKNOWN", "STALE")) {
            if (instances.stream().anyMatch(instance -> state.equals(instance.availability()))) {
                return state;
            }
        }
        return "STOPPED";
    }
}
