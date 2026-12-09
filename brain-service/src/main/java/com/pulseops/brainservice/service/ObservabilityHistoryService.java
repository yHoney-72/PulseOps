package com.pulseops.brainservice.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.dto.ObservabilityHistoryView;
import com.pulseops.brainservice.dto.ObservabilitySnapshot;
import com.pulseops.brainservice.entity.ObservabilitySnapshotEntity;
import com.pulseops.brainservice.repository.ObservabilitySnapshotRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ObservabilityHistoryService {

    private static final TypeReference<java.util.Map<String, Double>> METRIC_MAP =
            new TypeReference<>() {};

    private final ObservabilitySnapshotRepository repository;
    private final ObjectMapper objectMapper;

    public ObservabilityHistoryService(
            ObservabilitySnapshotRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void record(ObservabilitySnapshot snapshot) {
        try {
            repository.save(new ObservabilitySnapshotEntity(
                    snapshot.serviceName(),
                    snapshot.instanceId(),
                    snapshot.collectedAt(),
                    objectMapper.writeValueAsString(snapshot.metrics())));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize validated observability metrics", exception);
        }
    }

    @Transactional(readOnly = true)
    public List<ObservabilityHistoryView> search(
            String serviceName, String instanceId, Instant from, Instant to, int page, int limit) {
        return repository.search(
                        serviceName,
                        instanceId,
                        from,
                        to,
                        PageRequest.of(page, limit))
                .stream()
                .map(this::toView)
                .toList();
    }

    @Scheduled(cron = "${pulseops.observability.retention-cleanup-cron:0 15 3 * * *}")
    @SchedulerLock(
            name = "ObservabilityHistoryService_purgeExpired",
            lockAtMostFor = "PT5M",
            lockAtLeastFor = "PT5S")
    @Transactional
    public int purgeExpired() {
        return repository.deleteOlderThan(Instant.now().minus(7, ChronoUnit.DAYS));
    }

    private ObservabilityHistoryView toView(ObservabilitySnapshotEntity entity) {
        try {
            return new ObservabilityHistoryView(
                    entity.getServiceName(),
                    entity.getInstanceId(),
                    entity.getCollectedAt(),
                    objectMapper.readValue(entity.getMetricsJson(), METRIC_MAP));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored observability metrics are invalid", exception);
        }
    }
}
