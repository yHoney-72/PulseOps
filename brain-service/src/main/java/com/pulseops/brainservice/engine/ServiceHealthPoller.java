package com.pulseops.brainservice.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.dto.EvidenceBundle;
import com.pulseops.brainservice.dto.RemediationDecision;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.entity.RegisteredServiceInstanceEntity;
import com.pulseops.brainservice.repository.RegisteredServiceInstanceRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import com.pulseops.brainservice.service.McpOperationsService;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "pulseops.polling.enabled", havingValue = "true", matchIfMissing = true)
public class ServiceHealthPoller {

    private static final Logger log = LoggerFactory.getLogger(ServiceHealthPoller.class);

    private final McpOperationsService mcpOperationsService;
    private final IncidentDetector incidentDetector;
    private final IncidentRegistry incidentRegistry;
    private final EvidenceCollectorService evidenceCollectorService;
    private final AutonomousDiagnosisEngine autonomousDiagnosisEngine;
    private final RegisteredServiceRepository registeredServiceRepository;
    private final RegisteredServiceInstanceRepository instanceRepository;
    private final ServiceProbeClient probeClient;
    private final ServiceInstanceFailoverCoordinator failoverCoordinator;
    private final Map<String, String> latestExceptionFingerprints = new ConcurrentHashMap<>();

    @Value("${pulseops.security.api-key:}")
    private String apiKey = "";

    @Value("${pulseops.registry.instance-timeout-ms:30000}")
    private long instanceTimeoutMs = 30_000;

    @Value("${pulseops.registry.eureka-url:}")
    private String eurekaUrl = "";

    @Autowired(required = false)
    private CascadingFailureAnalyzer cascadingFailureAnalyzer;

    @Autowired(required = false)
    private ActionPolicyEngine actionPolicyEngine;

    @Autowired(required = false)
    private IncidentPersistenceService persistenceService;

    @Autowired
    public ServiceHealthPoller(McpOperationsService mcpOperationsService,
                               IncidentDetector incidentDetector,
                               IncidentRegistry incidentRegistry,
                               EvidenceCollectorService evidenceCollectorService,
                               AutonomousDiagnosisEngine autonomousDiagnosisEngine,
                               RegisteredServiceRepository registeredServiceRepository,
                               RegisteredServiceInstanceRepository instanceRepository,
                               ObjectMapper objectMapper) {
        this.mcpOperationsService = mcpOperationsService;
        this.incidentDetector = incidentDetector;
        this.incidentRegistry = incidentRegistry;
        this.evidenceCollectorService = evidenceCollectorService;
        this.autonomousDiagnosisEngine = autonomousDiagnosisEngine;
        this.registeredServiceRepository = registeredServiceRepository;
        this.instanceRepository = instanceRepository;
        this.probeClient = new ServiceProbeClient(objectMapper);
        this.failoverCoordinator = new ServiceInstanceFailoverCoordinator(
                registeredServiceRepository, instanceRepository, incidentDetector, probeClient);
    }

    public ServiceHealthPoller(McpOperationsService mcpOperationsService,
                               IncidentDetector incidentDetector,
                               IncidentRegistry incidentRegistry,
                               EvidenceCollectorService evidenceCollectorService,
                               AutonomousDiagnosisEngine autonomousDiagnosisEngine,
                               RegisteredServiceRepository registeredServiceRepository,
                               ObjectMapper objectMapper) {
        this(mcpOperationsService, incidentDetector, incidentRegistry, evidenceCollectorService,
                autonomousDiagnosisEngine, registeredServiceRepository, null, objectMapper);
    }

    public ServiceHealthPoller(McpOperationsService mcpOperationsService,
                               IncidentDetector incidentDetector,
                               IncidentRegistry incidentRegistry,
                               EvidenceCollectorService evidenceCollectorService,
                               AutonomousDiagnosisEngine autonomousDiagnosisEngine,
                               RegisteredServiceRepository registeredServiceRepository) {
        this(mcpOperationsService, incidentDetector, incidentRegistry, evidenceCollectorService,
                autonomousDiagnosisEngine, registeredServiceRepository, null, new ObjectMapper());
    }

    @Scheduled(fixedDelayString = "${pulseops.polling.interval-ms:10000}")
    @SchedulerLock(
            name = "ServiceHealthPoller_pollMonitoredServices",
            lockAtMostFor = "PT30S",
            lockAtLeastFor = "PT2S")
    public void pollMonitoredServices() {
        if (instanceRepository != null) {
            pollRegisteredInstances();
            return;
        }
        List<RegisteredServiceEntity> services = registeredServiceRepository.findAll();
        log.debug("Initiating scheduled health poll across {} registered targets...", services.size());

        for (RegisteredServiceEntity service : services) {
            pollSingleServiceTarget(service);
        }
    }

    private void pollSingleServiceTarget(RegisteredServiceEntity service) {
        String serviceName = service.getServiceName();
        try {
            String healthStatus = probeClient.probeHealth(service.getHealthUrl(), apiKey);
            service.setStatus(ServiceProbeClient.isHealthy(healthStatus) ? "UP" : "DOWN");
            service.setLastHeartbeat(Instant.now());
            registeredServiceRepository.save(service);

            boolean healthIncidentDetected =
                    incidentDetector.evaluateHealth(serviceName, serviceName, healthStatus);
            boolean runtimeIncidentDetected = probeRuntime(service, true);
            boolean exceptionIncidentDetected = detectNewException(service, serviceName);

            if (healthIncidentDetected || runtimeIncidentDetected) {
                log.warn("New incident triggered for target: {}", serviceName);
                handleNewIncident(serviceName, IncidentRegistry.TRIGGER_HEALTH);
            }
            if (exceptionIncidentDetected) {
                log.warn("New exception incident triggered for target: {}", serviceName);
                handleNewIncident(serviceName, IncidentRegistry.TRIGGER_EXCEPTION);
            }
        } catch (Exception e) {
            log.error("Health polling failed for target '{}': {}", serviceName, e.getMessage());
            service.setHeapUsedMb(0L);
            service.setActiveThreads(0);
            service.setStatus("DOWN");
            service.setLastHeartbeat(Instant.now());
            registeredServiceRepository.save(service);
            if (incidentDetector.evaluateHealth(serviceName, serviceName, "DOWN: " + e.getMessage())) {
                handleIncidentSafely(serviceName);
            }
        }
    }

    private void pollRegisteredInstances() {
        failoverCoordinator.retireStaleInstances(instanceTimeoutMs, apiKey, eurekaUrl, instance ->
                handleIncidentSafely(instance.getServiceName()));
        Instant cutoff = Instant.now().minusMillis(Math.max(1, instanceTimeoutMs));
        List<RegisteredServiceInstanceEntity> instances =
                instanceRepository.findAllByLastHeartbeatAtAfterAndStatusNot(cutoff, "STOPPED");
        log.debug("Polling {} live registered service instances", instances.size());
        for (RegisteredServiceInstanceEntity instance : instances) {
            pollSingleInstance(instance, cutoff);
        }
    }

    private void pollSingleInstance(RegisteredServiceInstanceEntity instance, Instant cutoff) {
        RegisteredServiceEntity currentService = registeredServiceRepository
                .findById(instance.getServiceName()).orElse(null);
        String activeInstanceId = currentService == null ? null : currentService.getActiveInstanceId();
        boolean primary = instance.getInstanceId().equals(activeInstanceId);
        RegisteredServiceEntity service = primary && currentService != null
                ? currentService : failoverCoordinator.serviceSnapshot(instance);
        boolean healthProbeCompleted = false;
        try {
            String healthStatus = probeClient.probeHealth(instance.getHealthUrl(), apiKey);
            healthProbeCompleted = true;
            recordHealthEvidence(instance, ServiceProbeClient.healthEvidenceState(healthStatus));
            if (!ServiceProbeClient.isHealthy(healthStatus)
                    && failoverUnhealthyInstance(instance, currentService, service, primary, cutoff)) {
                return;
            }
            instance.setStatus(ServiceProbeClient.isHealthy(healthStatus) ? "UP" : "DOWN");
            instanceRepository.save(instance);
            if (primary) {
                service.setStatus(instance.getStatus());
                registeredServiceRepository.save(service);
            }

            boolean healthIncidentDetected = incidentDetector.evaluateHealth(
                    instance.getServiceName(), instance.getInstanceId(), healthStatus);
            boolean runtimeIncidentDetected = probeRuntime(service, primary);
            boolean exceptionIncidentDetected = primary
                    && detectNewException(service, instance.getInstanceId());
            if (healthIncidentDetected || runtimeIncidentDetected) {
                log.warn("New incident triggered for live instance {} of service {}",
                        instance.getInstanceId(), instance.getServiceName());
                handleNewIncident(instance.getServiceName(), IncidentRegistry.TRIGGER_HEALTH);
            }
            if (exceptionIncidentDetected) {
                log.warn("New exception incident triggered for live instance {} of service {}",
                        instance.getInstanceId(), instance.getServiceName());
                handleNewIncident(instance.getServiceName(), IncidentRegistry.TRIGGER_EXCEPTION);
            }
        } catch (Exception exception) {
            log.error("Health polling failed for instance '{}' of service '{}': {}",
                    instance.getInstanceId(), instance.getServiceName(), exception.getMessage());
            instance.setStatus("DOWN");
            if (!healthProbeCompleted) {
                recordHealthEvidence(instance, "UNREACHABLE");
            }
            instanceRepository.save(instance);
            if (failoverUnhealthyInstance(instance, currentService, service, primary, cutoff)) {
                return;
            }
            if (primary) {
                service.setStatus("DOWN");
                service.setHeapUsedMb(0L);
                service.setActiveThreads(0);
                registeredServiceRepository.save(service);
            }
            if (incidentDetector.evaluateHealth(
                    instance.getServiceName(), instance.getInstanceId(),
                    "DOWN: " + exception.getMessage())) {
                handleIncidentSafely(instance.getServiceName());
            }
        }
    }

    private boolean failoverUnhealthyInstance(
            RegisteredServiceInstanceEntity instance,
            RegisteredServiceEntity currentService,
            RegisteredServiceEntity service,
            boolean primary,
            Instant cutoff) {
        RegisteredServiceInstanceEntity liveAlternative = failoverCoordinator.findLiveHealthyAlternative(
                instance.getServiceName(), instance.getInstanceId(), cutoff, apiKey);
        if (liveAlternative != null) {
            incidentDetector.clearInstanceFailures(
                    instance.getServiceName(), instance.getInstanceId());
            if (primary && currentService != null) {
                failoverCoordinator.copyInstanceSnapshot(liveAlternative, currentService);
                currentService.setStatus("UP");
                registeredServiceRepository.save(currentService);
                log.info("Failed over active instance for '{}' from '{}' to healthy replica '{}'",
                        instance.getServiceName(), instance.getInstanceId(),
                        liveAlternative.getInstanceId());
            }
            return true;
        }
        return primary && promoteLocalInstance(service, instance);
    }

    private boolean promoteLocalInstance(
            RegisteredServiceEntity service, RegisteredServiceInstanceEntity staleInstance) {
        return failoverCoordinator.promoteLocalInstance(service, staleInstance, apiKey, eurekaUrl);
    }

    private void handleIncidentSafely(String serviceName) {
        try {
            handleNewIncident(serviceName, IncidentRegistry.TRIGGER_HEALTH);
        } catch (Exception incidentException) {
            log.error("Incident handling failed for down target '{}': {}",
                    serviceName, incidentException.getMessage(), incidentException);
        }
    }

    private void handleNewIncident(String serviceName, String triggerType) throws Exception {
        Optional<IncidentRegistry.ActiveIncident> activeIncident =
                incidentRegistry.getActiveIncident(serviceName, triggerType)
                        .or(() -> incidentRegistry.getActiveIncident(serviceName));
        if (activeIncident.isEmpty()) {
            return;
        }

        IncidentRegistry.ActiveIncident incident = activeIncident.get();
        if (cascadingFailureAnalyzer != null) {
            cascadingFailureAnalyzer.analyzeNewIncident(serviceName, incident.incidentId());
            if (cascadingFailureAnalyzer.isSuppressed(incident.incidentId())) {
                log.info("[CascadingFailureAnalyzer] Suppressing cascade noise for incident {}",
                        incident.incidentId());
                return;
            }
        }

        incidentRegistry.markIncidentInvestigating(incident.incidentId());
        EvidenceBundle bundle = evidenceCollectorService.collectEvidence(incident);
        log.info("Evidence collected successfully for Incident: {}", bundle.incidentId());
        if (cascadingFailureAnalyzer != null) {
            cascadingFailureAnalyzer.inferDependencies(incident.serviceName(), bundle.recentLogs());
        }

        DiagnosisResponse diagnosis = autonomousDiagnosisEngine.analyzeIncident(bundle);
        if (diagnosis != null) {
            log.info("AI diagnosis hypothesis recorded for incident {}; evaluating approval policy without auto-execution",
                    incident.incidentId());
            maybeQueueForApproval(incident.incidentId(), serviceName, diagnosis);
        }
    }

    private void maybeQueueForApproval(
            String incidentId, String serviceName, DiagnosisResponse diagnosis) {
        if (actionPolicyEngine == null || persistenceService == null || diagnosis == null) {
            return;
        }
        RegisteredServiceEntity service = registeredServiceRepository.findById(serviceName).orElse(null);
        if (service == null || !service.isAutoHealEnabled() || !service.isApprovalRequired()) {
            return;
        }
        RemediationDecision decision = actionPolicyEngine.evaluate(serviceName, diagnosis);
        if (decision != null
                && decision.actionType() != RemediationDecision.ActionType.NO_ACTION
                && decision.actionType() != RemediationDecision.ActionType.NOTIFY_OPS
                && !decision.approved()) {
            persistenceService.markInvestigationAwaitingApproval(
                    incidentId, decision.actionType().name(), decision.reason());
        }
    }

    private boolean detectNewException(RegisteredServiceEntity service, String instanceId) {
        try {
            Map<String, Object> exception = evidenceCollectorService.getLatestException(service);
            if (exception == null || exception.isEmpty()) {
                return false;
            }
            String fingerprint = exceptionFingerprint(exception);
            String previous = latestExceptionFingerprints.put(service.getServiceName(), fingerprint);
            if (fingerprint.equals(previous)) {
                return false;
            }
            String description = String.format("%s at %s.%s:%s (%s)",
                    exception.getOrDefault("exceptionType", "Exception"),
                    exception.getOrDefault("className", "Unknown"),
                    exception.getOrDefault("methodName", "Unknown"),
                    exception.getOrDefault("lineNumber", "unknown"),
                    exception.getOrDefault("message", ""));
            boolean created = incidentDetector.evaluateException(
                    service.getServiceName(), instanceId, description);
            if (created) {
                log.warn("New uncaught exception detected for service '{}'", service.getServiceName());
            }
            return created;
        } catch (Exception exception) {
            log.debug("Exception polling unavailable for '{}': {}",
                    service.getServiceName(), exception.getMessage());
            return false;
        }
    }

    private static String exceptionFingerprint(Map<String, Object> exception) {
        return String.join("|",
                String.valueOf(exception.getOrDefault("timestamp", "")),
                String.valueOf(exception.getOrDefault("exceptionType", "")),
                String.valueOf(exception.getOrDefault("className", "")),
                String.valueOf(exception.getOrDefault("methodName", "")),
                String.valueOf(exception.getOrDefault("lineNumber", "")),
                String.valueOf(exception.getOrDefault("message", "")));
    }

    private void recordHealthEvidence(RegisteredServiceInstanceEntity instance, String healthState) {
        instance.setHealthState(healthState);
        instance.setHealthCheckedAt(Instant.now());
    }

    private boolean probeRuntime(RegisteredServiceEntity service, boolean persistMetrics) {
        boolean incidentCreated = false;
        try {
            Optional<Map<String, Object>> runtimeOpt =
                    probeClient.fetchRuntimeMetadata(service.getHealthUrl(), apiKey);
            if (runtimeOpt.isEmpty()) {
                return false;
            }
            Map<String, Object> runtime = runtimeOpt.get();
            if (runtime.get("pid") instanceof Number number) {
                service.setPid(number.longValue());
            }
            if (runtime.get("runtimeType") != null) {
                service.setRuntimeType(String.valueOf(runtime.get("runtimeType")));
            }
            if (runtime.get("heapUsedMb") instanceof Number number) {
                service.setHeapUsedMb(number.longValue());
            }
            if (runtime.get("heapMaxMb") instanceof Number number) {
                service.setHeapMaxMb(number.longValue());
            }
            if (runtime.get("activeThreads") instanceof Number number) {
                service.setActiveThreads(number.intValue());
            }
            if (persistMetrics) {
                RegisteredServiceEntity current = registeredServiceRepository
                        .findById(service.getServiceName()).orElse(null);
                if (current != null
                        && (service.getActiveInstanceId() == null
                        || service.getActiveInstanceId().equals(current.getActiveInstanceId()))) {
                    current.setPid(service.getPid());
                    current.setRuntimeType(service.getRuntimeType());
                    current.setHeapUsedMb(service.getHeapUsedMb());
                    current.setHeapMaxMb(service.getHeapMaxMb());
                    current.setActiveThreads(service.getActiveThreads());
                    registeredServiceRepository.save(current);
                }
            }

            double heapUsed = numberValue(runtime, "heapUsedMb");
            double heapMax = numberValue(runtime, "heapMaxMb");
            if (heapMax > 0 && heapUsed / heapMax > 0.80) {
                incidentCreated = incidentDetector.evaluateHealth(
                        service.getServiceName(),
                        service.getActiveInstanceId() == null
                                ? service.getServiceName() : service.getActiveInstanceId(),
                        "HIGH_MEMORY_PRESSURE: heap usage "
                                + String.format(Locale.ROOT, "%.1f", heapUsed)
                                + "MB / "
                                + String.format(Locale.ROOT, "%.1f", heapMax) + "MB");
            }
        } catch (Exception e) {
            log.debug("Runtime polling unavailable for '{}': {}", service.getServiceName(), e.getMessage());
        }
        return incidentCreated;
    }

    private static double numberValue(Map<String, Object> values, String key) {
        Object value = values.get(key);
        return value instanceof Number number ? number.doubleValue() : 0.0;
    }
}