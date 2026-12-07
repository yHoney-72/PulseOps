package com.pulseops.brainservice.engine;

import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.dto.EvidenceBundle;
import com.pulseops.brainservice.dto.RemediationDecision;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.entity.RegisteredServiceInstanceEntity;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.pulseops.brainservice.repository.RegisteredServiceInstanceRepository;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import com.pulseops.brainservice.service.McpOperationsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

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
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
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
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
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
    public void pollMonitoredServices() {
        if (instanceRepository != null) {
            pollRegisteredInstances();
            return;
        }
        java.util.List<RegisteredServiceEntity> services = registeredServiceRepository.findAll();
        log.debug("🔄 [ServiceHealthPoller] Initiating scheduled health poll across {} registered targets...", services.size());

        for (RegisteredServiceEntity service : services) {
            String serviceName = service.getServiceName();
            try {
                String healthStatus = probeHealth(service.getHealthUrl());
                service.setStatus(isHealthy(healthStatus) ? "UP" : "DOWN");
                service.setLastHeartbeat(Instant.now());
                registeredServiceRepository.save(service);

                boolean healthIncidentDetected =
                        incidentDetector.evaluateHealth(serviceName, serviceName, healthStatus);
                boolean runtimeIncidentDetected = probeRuntime(service);
                boolean exceptionIncidentDetected = detectNewException(service, serviceName);

                if (healthIncidentDetected || runtimeIncidentDetected) {
                    log.warn("🚨 [ServiceHealthPoller] New incident triggered for target: {}", serviceName);
                    handleNewIncident(serviceName, IncidentRegistry.TRIGGER_HEALTH);
                }
                if (exceptionIncidentDetected) {
                    log.warn("🚨 [ServiceHealthPoller] New exception incident triggered for target: {}", serviceName);
                    handleNewIncident(serviceName, IncidentRegistry.TRIGGER_EXCEPTION);
                }
            } catch (Exception e) {
                log.error("⚠️ [ServiceHealthPoller] Health polling failed for target '{}': {}", serviceName, e.getMessage());
                service.setHeapUsedMb(0L);
                service.setActiveThreads(0);
                service.setStatus("DOWN");
                service.setLastHeartbeat(Instant.now());
                registeredServiceRepository.save(service);
                if (incidentDetector.evaluateHealth(serviceName, serviceName, "DOWN: " + e.getMessage())) {
                    try {
                        handleNewIncident(serviceName, IncidentRegistry.TRIGGER_HEALTH);
                    } catch (Exception incidentException) {
                        log.error("Incident handling failed for down target '{}': {}",
                                serviceName, incidentException.getMessage(), incidentException);
                    }
                }
            }
        }
    }

    private void pollRegisteredInstances() {
        retireStaleInstances();
        Instant cutoff = Instant.now().minusMillis(Math.max(1, instanceTimeoutMs));
        java.util.List<RegisteredServiceInstanceEntity> instances =
                instanceRepository.findAllByLastHeartbeatAtAfterAndStatusNot(cutoff, "STOPPED");
        log.debug("Polling {} live registered service instances", instances.size());
        for (RegisteredServiceInstanceEntity instance : instances) {
            RegisteredServiceEntity currentService = registeredServiceRepository
                    .findById(instance.getServiceName()).orElse(null);
            String activeInstanceId = currentService == null
                    ? null : currentService.getActiveInstanceId();
            boolean primary = instance.getInstanceId().equals(activeInstanceId);
            RegisteredServiceEntity service = primary && currentService != null
                    ? currentService : serviceSnapshot(instance);
            boolean healthProbeCompleted = false;
            try {
                String healthStatus = probeHealth(instance.getHealthUrl());
                healthProbeCompleted = true;
                recordHealthEvidence(instance, healthEvidenceState(healthStatus));
                if (!isHealthy(healthStatus)) {
                    instance.setStatus("DOWN");
                    instanceRepository.save(instance);
                    RegisteredServiceInstanceEntity liveAlternative = findLiveHealthyAlternative(
                            instance.getServiceName(), instance.getInstanceId(), cutoff);
                    if (liveAlternative != null) {
                        incidentDetector.clearInstanceFailures(
                                instance.getServiceName(), instance.getInstanceId());
                        if (primary && currentService != null) {
                            copyInstanceSnapshot(liveAlternative, currentService);
                            currentService.setStatus("UP");
                            registeredServiceRepository.save(currentService);
                            log.info("Failed over active instance for '{}' from '{}' to healthy replica '{}'",
                                    instance.getServiceName(), instance.getInstanceId(),
                                    liveAlternative.getInstanceId());
                        }
                        continue;
                    }
                    if (primary && promoteLocalInstance(service, instance)) {
                        continue;
                    }
                }
                instance.setStatus(isHealthy(healthStatus) ? "UP" : "DOWN");
                instanceRepository.save(instance);
                if (primary) {
                    service.setStatus(instance.getStatus());
                    registeredServiceRepository.save(service);
                }

                boolean healthIncidentDetected =
                        incidentDetector.evaluateHealth(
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
                    handleNewIncident(
                            instance.getServiceName(), IncidentRegistry.TRIGGER_EXCEPTION);
                }
            } catch (Exception exception) {
                log.error("Health polling failed for instance '{}' of service '{}': {}",
                        instance.getInstanceId(), instance.getServiceName(),
                        exception.getMessage());
                instance.setStatus("DOWN");
                if (!healthProbeCompleted) {
                    recordHealthEvidence(instance, "UNREACHABLE");
                }
                instanceRepository.save(instance);
                RegisteredServiceInstanceEntity liveAlternative = findLiveHealthyAlternative(
                        instance.getServiceName(), instance.getInstanceId(), cutoff);
                if (liveAlternative != null) {
                    incidentDetector.clearInstanceFailures(
                            instance.getServiceName(), instance.getInstanceId());
                    if (primary && currentService != null) {
                        copyInstanceSnapshot(liveAlternative, currentService);
                        currentService.setStatus("UP");
                        registeredServiceRepository.save(currentService);
                        log.info("Failed over unreachable active instance for '{}' from '{}' to healthy replica '{}'",
                                instance.getServiceName(), instance.getInstanceId(),
                                liveAlternative.getInstanceId());
                    }
                    continue;
                }
                if (primary && promoteLocalInstance(service, instance)) {
                    continue;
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
                    try {
                        handleNewIncident(
                                instance.getServiceName(), IncidentRegistry.TRIGGER_HEALTH);
                    } catch (Exception incidentException) {
                        log.error("Incident handling failed for down target '{}': {}",
                                instance.getServiceName(), incidentException.getMessage(),
                                incidentException);
                    }
                }
            }
        }
    }

    private RegisteredServiceInstanceEntity findLiveHealthyAlternative(
            String serviceName, String failingInstanceId, Instant cutoff) {
        for (RegisteredServiceInstanceEntity candidate : instanceRepository
                .findAllByServiceNameOrderByLastHeartbeatAtDesc(serviceName)) {
            if (candidate.getInstanceId().equals(failingInstanceId)
                    || "STOPPED".equalsIgnoreCase(candidate.getStatus())
                    || candidate.getLastHeartbeatAt() == null
                    || candidate.getLastHeartbeatAt().isBefore(cutoff)) {
                continue;
            }
            try {
                if (isHealthy(probeHealth(candidate.getHealthUrl()))) {
                    return candidate;
                }
            } catch (Exception ignored) {
                log.debug("Candidate replica '{}' for '{}' is also unreachable during failover check",
                        candidate.getInstanceId(), serviceName);
            }
        }
        return null;
    }

    private void retireStaleInstances() {
        Instant cutoff = Instant.now().minusMillis(Math.max(1, instanceTimeoutMs));
        for (RegisteredServiceInstanceEntity instance : instanceRepository.findAll()) {
            if ("STOPPED".equalsIgnoreCase(instance.getStatus())
                    || (instance.getLastHeartbeatAt() != null
                    && !instance.getLastHeartbeatAt().isBefore(cutoff))) {
                continue;
            }
            RegisteredServiceEntity service = registeredServiceRepository
                    .findById(instance.getServiceName()).orElse(null);
            boolean primary = service != null
                    && instance.getInstanceId().equals(service.getActiveInstanceId());
            RegisteredServiceInstanceEntity liveAlternative =
                    instanceRepository.findAllByServiceNameOrderByLastHeartbeatAtDesc(
                                    instance.getServiceName()).stream()
                            .filter(candidate -> !candidate.getInstanceId()
                                    .equals(instance.getInstanceId()))
                            .filter(candidate ->
                                    !"STOPPED".equalsIgnoreCase(candidate.getStatus()))
                            .filter(candidate -> candidate.getLastHeartbeatAt() != null
                                    && !candidate.getLastHeartbeatAt().isBefore(cutoff))
                            .findFirst()
                            .orElse(null);

            if (liveAlternative != null || !primary
                    || (service != null && "STOPPED".equalsIgnoreCase(service.getStatus()))) {
                incidentDetector.clearInstanceFailures(
                        instance.getServiceName(), instance.getInstanceId());
                instance.setStatus("STOPPED");
                instanceRepository.save(instance);
                if (primary && service != null && liveAlternative != null) {
                    copyInstanceSnapshot(liveAlternative, service);
                    registeredServiceRepository.save(service);
                }
                continue;
            }

            if (service != null && promoteLocalInstance(service, instance)) {
                incidentDetector.clearInstanceFailures(
                        instance.getServiceName(), instance.getInstanceId());
                instance.setStatus("STOPPED");
                instanceRepository.save(instance);
                continue;
            }

            instance.setStatus("DOWN");
            instanceRepository.save(instance);
            if (service != null) {
                service.setStatus("DOWN");
                registeredServiceRepository.save(service);
                if (incidentDetector.evaluateHealth(
                        instance.getServiceName(), instance.getInstanceId(),
                        "DOWN: registered instance heartbeat expired")) {
                    try {
                        handleNewIncident(
                                instance.getServiceName(), IncidentRegistry.TRIGGER_HEALTH);
                    } catch (Exception exception) {
                        log.error("Incident handling failed for crashed service '{}': {}",
                                instance.getServiceName(), exception.getMessage(), exception);
                    }
                }
            }
        }
    }

    private RegisteredServiceEntity serviceSnapshot(RegisteredServiceInstanceEntity instance) {
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName(instance.getServiceName());
        service.setHostIp(instance.getHostIp());
        service.setHost(instance.getHost());
        service.setPort(instance.getPort());
        service.setPid(instance.getPid());
        service.setRuntimeType(instance.getRuntimeType());
        service.setContainerName(instance.getContainerName());
        service.setRestartCommand(instance.getRestartCommand());
        service.setRestartWebhookUrl(instance.getRestartWebhookUrl());
        service.setHealthUrl(instance.getHealthUrl());
        service.setLogsUrl(instance.getLogsUrl());
        service.setWorkingDir(instance.getWorkingDir());
        service.setLaunchCommand(instance.getLaunchCommand());
        service.setStatus(instance.getStatus());
        service.setLastHeartbeat(instance.getLastHeartbeatAt());
        service.setActiveInstanceId(instance.getInstanceId());
        return service;
    }

    private void copyInstanceSnapshot(
            RegisteredServiceInstanceEntity instance, RegisteredServiceEntity service) {
        RegisteredServiceEntity snapshot = serviceSnapshot(instance);
        service.setHostIp(snapshot.getHostIp());
        service.setHost(snapshot.getHost());
        service.setPort(snapshot.getPort());
        service.setPid(snapshot.getPid());
        service.setRuntimeType(snapshot.getRuntimeType());
        service.setJavaVersion(snapshot.getJavaVersion());
        service.setJavaVendor(snapshot.getJavaVendor());
        service.setContainerName(snapshot.getContainerName());
        service.setRestartCommand(snapshot.getRestartCommand());
        service.setRestartWebhookUrl(snapshot.getRestartWebhookUrl());
        service.setHealthUrl(snapshot.getHealthUrl());
        service.setLogsUrl(snapshot.getLogsUrl());
        service.setWorkingDir(snapshot.getWorkingDir());
        service.setLaunchCommand(snapshot.getLaunchCommand());
        service.setStatus(snapshot.getStatus());
        service.setLastHeartbeat(snapshot.getLastHeartbeat());
        service.setActiveInstanceId(snapshot.getActiveInstanceId());
    }

    private boolean promoteLocalInstance(
            RegisteredServiceEntity service, RegisteredServiceInstanceEntity staleInstance) {
        if ("DOCKER".equalsIgnoreCase(staleInstance.getRuntimeType())
                || "STOPPED".equalsIgnoreCase(staleInstance.getStatus())
                || (service != null && "STOPPED".equalsIgnoreCase(service.getStatus()))) {
            return false;
        }
        int port = staleInstance.getPort();
        if (port <= 0) {
            return false;
        }
        String baseUrl = "http://localhost:" + port;
        String localHealthUrl = baseUrl + "/actuator/health";
        try {
            if (!isHealthy(probeHealth(localHealthUrl))
                    || !matchesServiceIdentity(baseUrl, service.getServiceName(), port, staleInstance.getPid())) {
                return false;
            }

            String instanceId = "LOCAL_JVM:localhost:" + port;
            RegisteredServiceInstanceEntity local = instanceRepository.findById(instanceId)
                    .orElseGet(RegisteredServiceInstanceEntity::new);
            local.setInstanceId(instanceId);
            local.setServiceName(service.getServiceName());
            local.setHostIp("127.0.0.1");
            local.setHost("localhost");
            local.setPort(port);
            local.setPid(0);
            local.setRuntimeType("LOCAL_JVM");
            local.setContainerName(null);
            local.setRestartCommand(null);
            local.setRestartWebhookUrl(null);
            local.setHealthUrl(localHealthUrl);
            local.setLogsUrl(baseUrl + "/pulseops/logs");
            local.setWorkingDir(null);
            local.setLaunchCommand(null);
            local.setStatus("UP");
            local.setLastHeartbeatAt(Instant.now());
            local.setHealthState("HEALTHY");
            local.setHealthCheckedAt(Instant.now());
            instanceRepository.save(local);

            staleInstance.setStatus("STOPPED");
            instanceRepository.save(staleInstance);
            service.setHostIp("127.0.0.1");
            service.setHost("localhost");
            service.setPort(port);
            service.setPid(0);
            service.setRuntimeType("LOCAL_JVM");
            service.setContainerName(null);
            service.setRestartCommand(null);
            service.setRestartWebhookUrl(null);
            service.setHealthUrl(localHealthUrl);
            service.setLogsUrl(baseUrl + "/pulseops/logs");
            service.setWorkingDir(null);
            service.setLaunchCommand(null);
            service.setStatus("UP");
            service.setLastHeartbeat(Instant.now());
            service.setActiveInstanceId(instanceId);
            registeredServiceRepository.save(service);
            log.info("Promoted live LOCAL_JVM instance {} for service {} and retired stale {}",
                    instanceId, service.getServiceName(), staleInstance.getInstanceId());
            return true;
        } catch (Exception exception) {
            log.debug("Local instance fallback failed for service '{}': {}",
                    service.getServiceName(), exception.getMessage());
            return false;
        }
    }

    private boolean matchesServiceIdentity(String baseUrl, String serviceName, int port, long stalePid)
            throws Exception {
        boolean runtimeMatches = false;
        try {
            URI runtimeUri = URI.create(baseUrl + "/pulseops/runtime");
            HttpRequest.Builder runtimeRequest = HttpRequest.newBuilder(runtimeUri)
                    .timeout(Duration.ofSeconds(3)).GET();
            addApiKey(runtimeRequest);
            HttpResponse<String> runtimeResponse = httpClient.send(
                    runtimeRequest.build(), HttpResponse.BodyHandlers.ofString());
            if (runtimeResponse.statusCode() >= 200 && runtimeResponse.statusCode() < 300) {
                Map<String, Object> metadata = objectMapper.readValue(
                        runtimeResponse.body(), new TypeReference<Map<String, Object>>() {});
                Object runtimePidValue = metadata.get("pid");
                if (stalePid > 0 && runtimePidValue instanceof Number number && number.longValue() == stalePid) {
                    return false;
                }
                runtimeMatches = serviceName.equalsIgnoreCase(
                        String.valueOf(metadata.getOrDefault("serviceName", "")));
            }
        } catch (Exception exception) {
            log.debug("PulseOps runtime identity check failed for {}: {}",
                    serviceName, exception.getMessage());
        }

        if (eurekaUrl == null || eurekaUrl.isBlank()) {
            return runtimeMatches;
        }
        return isRegisteredInEureka(serviceName, port);
    }

    private boolean isRegisteredInEureka(String serviceName, int port) throws Exception {
        String url = eurekaUrl.trim().replaceAll("/+$", "")
                + "/apps/" + URLEncoder.encode(serviceName, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(3))
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(
                request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return false;
        }
        Map<String, Object> document = objectMapper.readValue(
                response.body(), new TypeReference<Map<String, Object>>() {});
        Object applicationValue = document.get("application");
        if (!(applicationValue instanceof Map<?, ?> application)
                || !serviceName.equalsIgnoreCase(
                String.valueOf(application.get("name")))) {
            return false;
        }
        Object instancesValue = application.get("instance");
        java.util.List<?> eurekaInstances = instancesValue instanceof java.util.List<?> list
                ? list : instancesValue == null ? java.util.List.of() : java.util.List.of(instancesValue);
        return eurekaInstances.stream().anyMatch(value -> {
            if (!(value instanceof Map<?, ?> instance)
                    || !"UP".equalsIgnoreCase(String.valueOf(instance.get("status")))) {
                return false;
            }
            Object appName = instance.get("app");
            if (appName != null && !serviceName.equalsIgnoreCase(String.valueOf(appName))) {
                return false;
            }
            Object portValue = instance.get("port");
            if (portValue instanceof Map<?, ?> portMap) {
                Object valuePort = portMap.get("$");
                return valuePort instanceof Number number && number.intValue() == port;
            }
            return false;
        });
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
                log.info("🌊 [CascadingFailureAnalyzer] Suppressing cascade noise for incident {}",
                        incident.incidentId());
                return;
            }
        }

        incidentRegistry.markIncidentInvestigating(incident.incidentId());
        EvidenceBundle bundle = evidenceCollectorService.collectEvidence(incident);
        log.info("✅ [ServiceHealthPoller] Evidence collected successfully for Incident: {}", bundle.incidentId());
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

    private boolean detectNewException(RegisteredServiceEntity service) {
        return detectNewException(service, service.getActiveInstanceId());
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
                log.warn("New uncaught exception detected for service '{}'",
                        service.getServiceName());
            }
            return created;
        } catch (Exception exception) {
            log.debug("Exception polling unavailable for '{}': {}",
                    service.getServiceName(), exception.getMessage());
            return false;
        }
    }

    private String exceptionFingerprint(Map<String, Object> exception) {
        return String.join("|",
                String.valueOf(exception.getOrDefault("timestamp", "")),
                String.valueOf(exception.getOrDefault("exceptionType", "")),
                String.valueOf(exception.getOrDefault("className", "")),
                String.valueOf(exception.getOrDefault("methodName", "")),
                String.valueOf(exception.getOrDefault("lineNumber", "")),
                String.valueOf(exception.getOrDefault("message", "")));
    }

    private String probeHealth(String healthUrl) throws Exception {
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(URI.create(healthUrl))
                .timeout(Duration.ofSeconds(3))
                .GET();
        addApiKey(requestBuilder);
        HttpResponse<String> response = httpClient.send(requestBuilder.build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 200 && response.statusCode() < 300) {
            String body = response.body();
            if (body != null && !body.isBlank()) {
                try {
                    Map<String, Object> health = objectMapper.readValue(
                            body, new TypeReference<Map<String, Object>>() {});
                    Object status = health.get("status");
                    if (status != null) {
                        return String.valueOf(status);
                    }
                } catch (Exception ignored) {
                    String normalized = body.trim();
                    if ("DOWN".equalsIgnoreCase(normalized)
                            || "OUT_OF_SERVICE".equalsIgnoreCase(normalized)
                            || "ERROR".equalsIgnoreCase(normalized)) {
                        return normalized;
                    }
                }
            }
            return "UP";
        }
        throw new IllegalStateException("Health endpoint returned HTTP " + response.statusCode());
    }

    private boolean isHealthy(String healthStatus) {
        return !IncidentDetector.isUnhealthyOutput(healthStatus);
    }

    private String healthEvidenceState(String healthStatus) {
        if (healthStatus == null || healthStatus.isBlank()) {
            return "UNKNOWN";
        }
        String normalized = healthStatus.trim().toUpperCase(java.util.Locale.ROOT);
        if ("UP".equals(normalized) || "OK".equals(normalized) || "HEALTHY".equals(normalized)) {
            return "HEALTHY";
        }
        if (IncidentDetector.isUnhealthyOutput(healthStatus)) {
            return "UNHEALTHY";
        }
        return "UNKNOWN";
    }

    private void recordHealthEvidence(
            RegisteredServiceInstanceEntity instance, String healthState) {
        instance.setHealthState(healthState);
        instance.setHealthCheckedAt(Instant.now());
    }

    private boolean probeRuntime(RegisteredServiceEntity service) {
        return probeRuntime(service, true);
    }

    private boolean probeRuntime(RegisteredServiceEntity service, boolean persistMetrics) {
        boolean incidentCreated = false;
        try {
            URI healthUri = URI.create(service.getHealthUrl());
            URI runtimeUri = URI.create(healthUri.getScheme() + "://" + healthUri.getRawAuthority()
                    + "/pulseops/runtime");
            HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(runtimeUri)
                    .timeout(Duration.ofSeconds(3))
                    .GET();
            addApiKey(requestBuilder);
            HttpResponse<String> response = httpClient.send(requestBuilder.build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return false;
            }

            Map<String, Object> runtime = objectMapper.readValue(
                    response.body(), new TypeReference<Map<String, Object>>() {});
            Object pid = runtime.get("pid");
            if (pid instanceof Number number) {
                service.setPid(number.longValue());
            }
            Object runtimeType = runtime.get("runtimeType");
            if (runtimeType != null) {
                service.setRuntimeType(String.valueOf(runtimeType));
            }
            Object heapUsedValue = runtime.get("heapUsedMb");
            if (heapUsedValue instanceof Number number) {
                service.setHeapUsedMb(number.longValue());
            }
            Object heapMaxValue = runtime.get("heapMaxMb");
            if (heapMaxValue instanceof Number number) {
                service.setHeapMaxMb(number.longValue());
            }
            Object threadsValue = runtime.get("activeThreads");
            if (threadsValue instanceof Number number) {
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
                                + String.format(java.util.Locale.ROOT, "%.1f", heapUsed)
                                + "MB / "
                                + String.format(java.util.Locale.ROOT, "%.1f", heapMax) + "MB");
            }
        } catch (Exception e) {
            log.debug("Runtime polling unavailable for '{}': {}", service.getServiceName(), e.getMessage());
        }
        return incidentCreated;
    }

    private double numberValue(Map<String, Object> values, String key) {
        Object value = values.get(key);
        return value instanceof Number number ? number.doubleValue() : 0.0;
    }

    private void addApiKey(HttpRequest.Builder requestBuilder) {
        if (apiKey != null && !apiKey.isBlank()) {
            requestBuilder.header("X-PulseOps-Key", apiKey);
        }
    }
}