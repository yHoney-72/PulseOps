package com.pulseops.brainservice.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.dto.ManualActionHistoryView;
import com.pulseops.brainservice.entity.ManualActionHistoryEntity;
import com.pulseops.brainservice.repository.ManualActionHistoryRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ManualActionHistoryService {

    private static final TypeReference<Map<String, Object>> JSON_MAP = new TypeReference<>() {};
    private final ManualActionHistoryRepository repository;
    private final ObjectMapper objectMapper;

    public ManualActionHistoryService(
            ManualActionHistoryRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void record(
            String target,
            String actor,
            String actionType,
            int httpStatus,
            Map<String, Object> request,
            Map<String, Object> outcome) {
        try {
            repository.save(new ManualActionHistoryEntity(
                    target,
                    actor,
                    actionType,
                    httpStatus >= 200 && httpStatus < 300,
                    httpStatus,
                    objectMapper.writeValueAsString(sanitize(request)),
                    objectMapper.writeValueAsString(sanitize(outcome)),
                    Instant.now()));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize action outcome", exception);
        }
    }

    @Transactional(readOnly = true)
    public List<ManualActionHistoryView> latest(String target, int page, int limit) {
        return repository.latest(target, PageRequest.of(page, limit))
                .stream()
                .map(this::toView)
                .toList();
    }

    @Scheduled(cron = "${pulseops.action-history.retention-cleanup-cron:0 25 3 * * *}")
    @SchedulerLock(
            name = "ManualActionHistoryService_purgeExpired",
            lockAtMostFor = "PT5M",
            lockAtLeastFor = "PT5S")
    @Transactional
    public int purgeExpired() {
        return repository.deleteOlderThan(Instant.now().minus(90, ChronoUnit.DAYS));
    }

    private ManualActionHistoryView toView(ManualActionHistoryEntity entity) {
        try {
            return new ManualActionHistoryView(
                    entity.getTarget(),
                    entity.getActor(),
                    entity.getActionType(),
                    entity.isSuccessful(),
                    entity.getHttpStatus(),
                    objectMapper.readValue(entity.getRequestJson(), JSON_MAP),
                    objectMapper.readValue(entity.getOutcomeJson(), JSON_MAP),
                    entity.getOccurredAt());
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored action outcome is invalid", exception);
        }
    }

    private Object sanitize(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sanitized = new LinkedHashMap<>();
            map.forEach((key, item) -> {
                String name = String.valueOf(key);
                String normalized = name.toLowerCase(java.util.Locale.ROOT);
                if (!normalized.contains("secret")
                        && !normalized.contains("password")
                        && !normalized.contains("token")
                        && !normalized.contains("apikey")
                        && !normalized.contains("api_key")
                        && !normalized.contains("credential")
                        && !normalized.equals("detail")
                        && !normalized.equals("stacktrace")) {
                    sanitized.put(name, sanitize(item));
                }
            });
            return sanitized;
        }
        if (value instanceof Iterable<?> values) {
            return java.util.stream.StreamSupport.stream(values.spliterator(), false)
                    .map(this::sanitize)
                    .toList();
        }
        return value;
    }
}
