package com.pulseops.brainservice.engine;

import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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
    private static final List<String> ACTIVE_STATUSES =
            List.of("OPEN", "DIAGNOSING", "INVESTIGATING", "AWAITING_APPROVAL");

    private final IncidentRepository incidentRepository;
    private final RegisteredServiceRepository registeredServiceRepository;
    private final Map<String, Set<String>> dependencies = new ConcurrentHashMap<>();

    public CascadingFailureAnalyzer(IncidentRepository incidentRepository,
                                    RegisteredServiceRepository registeredServiceRepository) {
        this(incidentRepository, registeredServiceRepository, "");
    }

    @Autowired
    public CascadingFailureAnalyzer(
            IncidentRepository incidentRepository,
            RegisteredServiceRepository registeredServiceRepository,
            @Value("${pulseops.cascade.dependencies:}") String configuredDependencies) {
        this.incidentRepository = incidentRepository;
        this.registeredServiceRepository = registeredServiceRepository;
        loadConfiguredDependencies(configuredDependencies);
    }

    private void loadConfiguredDependencies(String configuredDependencies) {
        if (configuredDependencies == null || configuredDependencies.isBlank()) {
            return;
        }
        for (String rawEdge : configuredDependencies.split(",")) {
            String edge = rawEdge.trim();
            if (edge.isEmpty()) {
                continue;
            }
            int arrow = edge.indexOf("->");
            if (arrow > 0 && arrow + 2 < edge.length()) {
                addDependency(edge.substring(0, arrow).trim(), edge.substring(arrow + 2).trim());
            }
        }
    }

    public void inferDependencies(String sourceService, String logs) {
        if (sourceService == null || sourceService.isBlank() || logs == null) {
            return;
        }
        String lowerLogs = logs.toLowerCase(Locale.ROOT);
        if (!lowerLogs.contains("connection refused")
                && !lowerLogs.contains("read timed out")
                && !lowerLogs.contains("connect timed out")) {
            return;
        }
        for (RegisteredServiceEntity service : registeredServiceRepository.findAll()) {
            String target = service.getServiceName();
            if (target != null && !target.isBlank() && !target.equalsIgnoreCase(sourceService)
                    && lowerLogs.contains(target.toLowerCase(Locale.ROOT))) {
                addDependency(sourceService, target);
            }
        }
    }

    public void addDependency(String upstream, String downstream) {
        if (upstream == null || upstream.isBlank()
                || downstream == null || downstream.isBlank()
                || upstream.equalsIgnoreCase(downstream)) {
            return;
        }
        String from = normalize(upstream);
        String to = normalize(downstream);
        dependencies.computeIfAbsent(from, ignored -> ConcurrentHashMap.newKeySet()).add(to);
    }

    public Set<String> getDownstreamDependencies(String serviceName) {
        if (serviceName == null || serviceName.isBlank()) {
            return Collections.emptySet();
        }
        return Collections.unmodifiableSet(
                dependencies.getOrDefault(normalize(serviceName), Collections.emptySet()));
    }

    public void analyzeNewIncident(String newServiceName, String incidentId) {
        if (newServiceName == null || newServiceName.isBlank()) {
            return;
        }
        Instant cutoff = Instant.now().minus(Duration.ofMinutes(WINDOW_MINUTES));
        List<IncidentEntity> recentActive = incidentRepository
                .findByTriggeredAtAfterAndStatusIn(cutoff, ACTIVE_STATUSES)
                .stream()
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

    private boolean areRelated(String left, String right) {
        return left.equalsIgnoreCase(right)
                || shortestDirectedDistance(left, right) >= 0
                || shortestDirectedDistance(right, left) >= 0;
    }

    private int shortestDirectedDistance(String left, String right) {
        String source = normalize(left);
        String target = normalize(right);
        Deque<String> queue = new ArrayDeque<>();
        Set<String> visited = new LinkedHashSet<>();
        queue.add(source);
        int distance = 0;
        while (!queue.isEmpty()) {
            int levelSize = queue.size();
            for (int i = 0; i < levelSize; i++) {
                String current = queue.removeFirst();
                if (current.equals(target)) {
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
        String target = normalize(service);
        Set<String> allTargets = new LinkedHashSet<>();
        dependencies.values().forEach(allTargets::addAll);

        List<String> roots = dependencies.keySet().stream()
                .filter(node -> !allTargets.contains(node))
                .toList();
        if (roots.isEmpty()) {
            roots = new ArrayList<>(dependencies.keySet());
        }

        int maxDepth = 0;
        for (String root : roots) {
            int depth = shortestDirectedDistance(root, target);
            if (depth > maxDepth) {
                maxDepth = depth;
            }
        }
        return maxDepth;
    }

    private Set<String> reachableServices(String service) {
        LinkedHashSet<String> reachable = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(normalize(service));
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            if (!reachable.add(current)) {
                continue;
            }
            queue.addAll(dependencies.getOrDefault(current, Collections.emptySet()));
        }
        return reachable;
    }

    private static String normalize(String serviceName) {
        return serviceName.trim().toLowerCase(Locale.ROOT);
    }
}
