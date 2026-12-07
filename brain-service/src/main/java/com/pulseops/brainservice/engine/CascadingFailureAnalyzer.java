package com.pulseops.brainservice.engine;

import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class CascadingFailureAnalyzer {

    private static final long WINDOW_MINUTES = 3;
    private final IncidentRepository incidentRepository;
    private final RegisteredServiceRepository registeredServiceRepository;
    private final Map<String, Set<String>> dependencies = new ConcurrentHashMap<>();

    public CascadingFailureAnalyzer(IncidentRepository incidentRepository,
                                    RegisteredServiceRepository registeredServiceRepository) {
        this.incidentRepository = incidentRepository;
        this.registeredServiceRepository = registeredServiceRepository;
        addDependency("api-gateway", "order-service");
        addDependency("api-gateway", "payment-service");
        addDependency("order-service", "payment-service");
    }

    public void inferDependencies(String sourceService, String logs) {
        if (sourceService == null || logs == null) {
            return;
        }
        String lowerLogs = logs.toLowerCase(Locale.ROOT);
        if (!lowerLogs.contains("connection refused") && !lowerLogs.contains("read timed out")) {
            return;
        }
        for (RegisteredServiceEntity service : registeredServiceRepository.findAll()) {
            String target = service.getServiceName();
            if (target != null && !target.equalsIgnoreCase(sourceService)
                    && lowerLogs.contains(target.toLowerCase(Locale.ROOT))) {
                addDependency(sourceService, target);
            }
        }
    }

    public void addDependency(String upstream, String downstream) {
        if (upstream == null || downstream == null) {
            return;
        }
        dependencies.computeIfAbsent(upstream, ignored -> ConcurrentHashMap.newKeySet()).add(downstream);
        dependencies.computeIfAbsent(downstream, ignored -> ConcurrentHashMap.newKeySet()).add(upstream);
    }

    public void analyzeNewIncident(String newServiceName, String incidentId) {
        Instant cutoff = Instant.now().minus(Duration.ofMinutes(WINDOW_MINUTES));
        List<IncidentEntity> recentActive = incidentRepository.findAll().stream()
                .filter(incident -> incident.getTriggeredAt() != null)
                .filter(incident -> incident.getTriggeredAt().isAfter(cutoff))
                .filter(incident -> isActiveStatus(incident.getStatus()))
                .filter(incident -> incident.getServiceName() != null)
                .filter(incident -> incident.getIncidentId() != null
                        && !incident.getIncidentId().equals(incidentId))
                .filter(incident -> areRelated(newServiceName, incident.getServiceName()))
                .toList();

        if (recentActive.isEmpty()) {
            incidentRepository.findByIncidentId(incidentId).ifPresent(incident -> {
                incident.setRootCauseService(newServiceName);
                incidentRepository.save(incident);
            });
            return;
        }

        List<String> failingServices = new ArrayList<>();
        failingServices.add(newServiceName);
        recentActive.stream().map(IncidentEntity::getServiceName).forEach(failingServices::add);

        String rootCause = failingServices.stream()
                .distinct()
                .max((left, right) -> Integer.compare(dependencyDepth(left), dependencyDepth(right)))
                .orElse(newServiceName);

        LinkedHashSet<String> blastRadius = new LinkedHashSet<>();
        for (String service : failingServices) {
            blastRadius.add(service);
            blastRadius.addAll(reachableServices(service));
        }
        String blast = String.join(",", blastRadius);

        incidentRepository.findByIncidentId(incidentId).ifPresent(incident -> {
            incident.setRootCauseService(rootCause);
            incident.setCascadingAffectedServices(blast);
            incident.setSuppressedAsCascade(!rootCause.equalsIgnoreCase(newServiceName));
            incidentRepository.save(incident);
        });

        for (IncidentEntity incident : recentActive) {
            if (incident.getIncidentId() != null) {
                incident.setRootCauseService(rootCause);
                incident.setCascadingAffectedServices(blast);
                incident.setSuppressedAsCascade(
                        !rootCause.equalsIgnoreCase(incident.getServiceName()));
                incidentRepository.save(incident);
            }
        }
    }

    public boolean isSuppressed(String incidentId) {
        return incidentRepository.findByIncidentId(incidentId)
                .map(IncidentEntity::isSuppressedAsCascade)
                .orElse(false);
    }

    private boolean isActiveStatus(String status) {
        if (status == null) {
            return false;
        }
        return "OPEN".equalsIgnoreCase(status)
                || "DIAGNOSING".equalsIgnoreCase(status)
                || "INVESTIGATING".equalsIgnoreCase(status)
                || "AWAITING_APPROVAL".equalsIgnoreCase(status);
    }

    private boolean areRelated(String left, String right) {
        return left.equalsIgnoreCase(right) || shortestDistance(left, right) >= 0;
    }

    private int shortestDistance(String left, String right) {
        Deque<String> queue = new ArrayDeque<>();
        Set<String> visited = new LinkedHashSet<>();
        queue.add(left);
        int distance = 0;
        while (!queue.isEmpty()) {
            int levelSize = queue.size();
            for (int i = 0; i < levelSize; i++) {
                String current = queue.removeFirst();
                if (current.equalsIgnoreCase(right)) {
                    return distance;
                }
                if (!visited.add(current)) {
                    continue;
                }
                for (String neighbor : dependencies.getOrDefault(current, Collections.emptySet())) {
                    queue.addLast(neighbor);
                }
            }
            distance++;
        }
        return -1;
    }

    private int dependencyDepth(String service) {
        int depth = shortestDistance("api-gateway", service);
        return depth >= 0 ? depth : 0;
    }

    private Set<String> reachableServices(String service) {
        LinkedHashSet<String> reachable = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(service);
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            if (!reachable.add(current)) {
                continue;
            }
            queue.addAll(dependencies.getOrDefault(current, Collections.emptySet()));
        }
        return reachable;
    }
}
