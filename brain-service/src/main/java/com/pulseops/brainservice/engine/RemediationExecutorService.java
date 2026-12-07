package com.pulseops.brainservice.engine;

import com.pulseops.brainservice.dto.RemediationDecision;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import com.pulseops.brainservice.service.McpOperationsService;
import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.time.LocalDateTime;
import java.util.Map;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.List;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.regex.Pattern;
import java.util.concurrent.TimeUnit;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RemediationExecutorService {

    private static final Logger log = LoggerFactory.getLogger(RemediationExecutorService.class);
    private static final Pattern SAFE_COMMAND_TARGET =
            Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9_.-]+$");

    private final McpOperationsService mcpOperationsService;
    private final IncidentRepository incidentRepository;
    private final RegisteredServiceRepository registeredServiceRepository;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final RestartCommandRunner restartCommandRunner;

    @Value("${pulseops.security.api-key:}")
    private String apiKey = "";

    @Value("${pulseops.security.operator-api-key:}")
    private String operatorApiKey = "";

    @Value("${pulseops.remediation.dry-run:true}")
    private boolean dryRun = true;

    @Value("${pulseops.remediation.allowed-services:}")
    private String allowedServices = "";

    @Value("${pulseops.remediation.allowed-webhook-hosts:}")
    private String allowedWebhookHosts = "";

    @Autowired(required = false)
    private IncidentPersistenceService persistenceService;

    @Autowired(required = false)
    private IncidentRegistry incidentRegistry;

    @Autowired(required = false)
    private RecoveryVerificationService recoveryVerificationService;

    @Autowired
    public RemediationExecutorService(McpOperationsService mcpOperationsService,
                                      IncidentRepository incidentRepository,
                                      RegisteredServiceRepository registeredServiceRepository,
                                      ObjectMapper objectMapper) {
        this(mcpOperationsService, incidentRepository, registeredServiceRepository,
                objectMapper, null);
    }

    RemediationExecutorService(McpOperationsService mcpOperationsService,
                               IncidentRepository incidentRepository,
                               RegisteredServiceRepository registeredServiceRepository,
                               ObjectMapper objectMapper,
                               RestartCommandRunner restartCommandRunner) {
        this.mcpOperationsService = mcpOperationsService;
        this.incidentRepository = incidentRepository;
        this.registeredServiceRepository = registeredServiceRepository;
        this.objectMapper = objectMapper;
        this.restartCommandRunner = restartCommandRunner == null
                ? this::runProcessCommand : restartCommandRunner;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public boolean executeRemediation(RemediationDecision decision) {
        String serviceName = decision.serviceName();

        IncidentEntity pendingIncident = findActiveIncident(serviceName);
        boolean hasCodeFix = pendingIncident != null
                && pendingIncident.getPatchedSnippet() != null
                && !pendingIncident.getPatchedSnippet().isBlank();
        boolean approvalRequired = registeredServiceRepository.findById(serviceName)
                .map(service -> service.isApprovalRequired())
                .orElse(false);

        if (hasCodeFix && approvalRequired && !decision.approved()) {
            pendingIncident.setAwaitingApproval(true);
            pendingIncident.setTestVerificationStatus("PENDING");
            pendingIncident.setStatus("AWAITING_APPROVAL");
            pendingIncident.setPendingAction(decision.actionType().name());
            incidentRepository.save(pendingIncident);
            log.warn("⛔ [RemediationExecutor] Code-fix awaiting Co-Pilot approval for incident '{}'",
                    pendingIncident.getIncidentId());
            return false;
        }

        if (approvalRequired
                && pendingIncident != null
                && !decision.approved()
                && decision.actionType() != com.pulseops.brainservice.dto.RemediationDecision.ActionType.NOTIFY_OPS
                && decision.actionType() != com.pulseops.brainservice.dto.RemediationDecision.ActionType.NO_ACTION) {
            pendingIncident.setAwaitingApproval(true);
            pendingIncident.setStatus("AWAITING_APPROVAL");
            pendingIncident.setPendingAction(decision.actionType().name());
            incidentRepository.save(pendingIncident);
            log.warn("⛔ [RemediationExecutor] Live action '{}' awaiting approval for incident '{}'",
                    decision.actionType(), pendingIncident.getIncidentId());
            return false;
        }

        if (!decision.approved()) {
            log.warn("⛔ [RemediationExecutor] Execution SKIPPED for '{}': Decision not approved. Reason: {}",
                    serviceName, decision.reason());
            return false;
        }

        if (decision.actionType() != com.pulseops.brainservice.dto.RemediationDecision.ActionType.NO_ACTION
                && decision.actionType() != com.pulseops.brainservice.dto.RemediationDecision.ActionType.NOTIFY_OPS
                && !isServiceAllowed(serviceName)) {
            recordAudit(serviceName, decision.actionType().name(), true,
                    "Denied by server remediation allowlist", false);
            log.warn("Remediation denied because service '{}' is not allowlisted", serviceName);
            return false;
        }

        if (dryRun || decision.dryRun()) {
            log.warn("🧪 [RemediationExecutor] DRY-RUN SIMULATION ONLY: No live action made for '{}'. "
                    + "Action would be: {}", serviceName, decision.actionType());
            recordAudit(serviceName, decision.actionType().name(), true,
                    "DRY_RUN: " + decision.reason(), true);
            return true;
        }

        if (hasCodeFix) {
            boolean success = executePendingCodeFix(pendingIncident);
            recordAudit(serviceName, "CODE_FIX",
                    false, success ? "Code fix passed tests and PR was prepared" : "Code fix or PR failed",
                    success);
            if (success) {
                markResolved(pendingIncident);
            }
            return success;
        }

        log.info("🚀 [RemediationExecutor] INITIATING AUTONOMOUS HEALING: Executing '{}' on '{}'...",
                decision.actionType(), serviceName);

        try {
            switch (decision.actionType()) {
                case NOTIFY_OPS -> {
                    if (pendingIncident != null && hasCodeFix) {
                        boolean success = executePendingCodeFix(pendingIncident);
                        recordAudit(serviceName, "CODE_FIX",
                                false, success ? "Code fix tested and PR prepared" : "Code fix or PR failed",
                                success);
                        return success;
                    }
                    String infoMsg = "Notification dispatched to Ops team for manual intervention on " + serviceName;
                    log.info("📢 [RemediationExecutor] {}", infoMsg);
                    recordAudit(serviceName, decision.actionType().name(), false, infoMsg, true);
                    return true;
                }
                case RESTART_SERVICE -> {
                    RestartResult restart = restartService(serviceName);
                    recordAudit(serviceName, decision.actionType().name(), false,
                            restart.output(), restart.success());
                    return restart.success();
                }
                case FLUSH_CACHE -> {
                    boolean success = postLiveHealing(serviceName,
                            Map.of("action", "FLUSH_CACHE"));
                    recordAudit(serviceName, decision.actionType().name(), false,
                            success ? "FLUSH_CACHE sent successfully" : "FLUSH_CACHE request failed", success);
                    return success;
                }
                case THROTTLE_TRAFFIC -> {
                    boolean success = postLiveHealing(serviceName,
                            Map.of("action", "THROTTLE", "value", 5));
                    recordAudit(serviceName, decision.actionType().name(), false,
                            success ? "THROTTLE=5 sent successfully" : "THROTTLE request failed", success);
                    return success;
                }
                case CODE_FIX -> {
                    if (pendingIncident != null && hasCodeFix) {
                        boolean success = executePendingCodeFix(pendingIncident);
                        recordAuditForIncident(pendingIncident.getIncidentId(), serviceName, "CODE_FIX",
                                false, success ? "Code fix passed tests and PR was prepared" : "Code fix or PR failed",
                                success);
                        return success;
                    }
                    String msg = "No pending code patch is available for " + serviceName;
                    recordAudit(serviceName, "CODE_FIX", false, msg, false);
                    return false;
                }
                default -> {
                    log.warn("⚠️ [RemediationExecutor] Unsupported remediation action: {}", decision.actionType());
                    recordAudit(serviceName, decision.actionType().name(), false, "Unsupported action", false);
                    return false;
                }
            }
        } catch (Exception e) {
            log.error("❌ [RemediationExecutor] Remediation execution failed for '{}': {}", serviceName, e.getMessage(), e);

            recordAudit(serviceName, decision.actionType().name(), false, "Exception: " + e.getMessage(), false);
            return false;
        }
    }

    private RestartResult restartService(String serviceName) {
        RegisteredServiceEntity service = registeredServiceRepository.findById(serviceName).orElse(null);
        if (service == null) {
            return new RestartResult(false, "Registered service not found: " + serviceName);
        }
        try {
            if (hasText(service.getRestartWebhookUrl())) {
                if (!isAllowedWebhook(service.getRestartWebhookUrl())) {
                    return new RestartResult(false, "Restart webhook is not server-allowlisted");
                }
                return triggerRestartWebhook(service);
            }
            String runtimeType = service.getRuntimeType() == null
                    ? "LOCAL_JVM" : service.getRuntimeType().trim().toUpperCase(Locale.ROOT);
            return switch (runtimeType) {
                case "DOCKER" -> restartDockerService(service);
                case "KUBERNETES" -> restartKubernetesService(service);
                case "SYSTEMD" -> restartSystemdService(service);
                case "LOCAL_JVM" -> new RestartResult(
                        false, "LOCAL_JVM restart is disabled; no isolated launcher is configured");
                default -> new RestartResult(false, "Unsupported runtime type: " + runtimeType);
            };
        } catch (Exception exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            String result = "Restart command failed: " + exception.getMessage();
            log.error("Restart command failed for '{}': {}", serviceName, exception.getMessage(), exception);
            return new RestartResult(false, result);
        }
    }

    private RestartResult triggerRestartWebhook(RegisteredServiceEntity service)
            throws IOException, InterruptedException {
        URI webhookUri = URI.create(service.getRestartWebhookUrl().trim());
        HttpRequest request = HttpRequest.newBuilder(webhookUri)
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(
                        Map.of("serviceName", service.getServiceName()))))
                .build();
        HttpResponse<String> response = httpClient.send(
                request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 200 && response.statusCode() < 300) {
            return new RestartResult(true, "Restart webhook accepted with HTTP " + response.statusCode());
        }
        return new RestartResult(false, "Restart webhook returned HTTP " + response.statusCode());
    }

    private RestartResult restartDockerService(RegisteredServiceEntity service) {
        String registeredHost = service.getHost();
        String containerName = firstText(
                service.getContainerName(),
                hasText(registeredHost) && !registeredHost.equalsIgnoreCase(service.getHostIp())
                        ? registeredHost : null,
                service.getServiceName());
        if (!isSafeCommandTarget(containerName)) {
            return new RestartResult(false, "Registered Docker container name is invalid");
        }
        String result = mcpOperationsService.restartService(service.getServiceName(), containerName);
        boolean success = isSuccessfulOperation(result);
        log.info("Docker restart for '{}'. Result: {}", service.getServiceName(), result);
        return new RestartResult(success, result);
    }

    private RestartResult restartKubernetesService(RegisteredServiceEntity service)
            throws IOException, InterruptedException {
        String deploymentName = firstText(service.getContainerName(), service.getServiceName());
        if (!isSafeCommandTarget(deploymentName)) {
            return new RestartResult(false, "Registered Kubernetes deployment name is invalid");
        }
        return executeRestartCommand(
                List.of("kubectl", "rollout", "restart", "deployment/" + deploymentName), null);
    }

    private RestartResult restartSystemdService(RegisteredServiceEntity service)
            throws IOException, InterruptedException {
        String systemdServiceName = service.getServiceName();
        if (!isSafeCommandTarget(systemdServiceName)) {
            return new RestartResult(false, "Registered systemd service name is invalid");
        }
        RestartResult result = executeRestartCommand(
                List.of("systemctl", "restart", systemdServiceName), null);
        return result;
    }

    private boolean isAllowedWebhook(String value) {
        if (allowedWebhookHosts == null || allowedWebhookHosts.isBlank() || !hasText(value)) {
            return false;
        }
        try {
            URI uri = URI.create(value);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && uri.getHost() != null
                    && uri.getRawUserInfo() == null
                    && java.util.Arrays.stream(allowedWebhookHosts.split(","))
                            .map(String::trim)
                            .filter(host -> !host.isEmpty())
                            .anyMatch(host -> host.equalsIgnoreCase(uri.getHost()));
        } catch (Exception exception) {
            return false;
        }
    }

    private RestartResult executeRestartCommand(List<String> command, File directory)
            throws IOException, InterruptedException {
        return restartCommandRunner.execute(command, directory);
    }

    private RestartResult runProcessCommand(List<String> command, File directory)
            throws IOException, InterruptedException {
        Path outputFile = Files.createTempFile("pulseops-restart-", ".log");
        try {
            ProcessBuilder processBuilder = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(outputFile.toFile());
            if (directory != null) {
                if (!directory.isDirectory()) {
                    return new RestartResult(false, "Restart working directory does not exist: " + directory);
                }
                processBuilder.directory(directory);
            }
            Process process = processBuilder.start();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new RestartResult(false, "Restart command timed out");
            }
            String output = Files.readString(outputFile, StandardCharsets.UTF_8).trim();
            if (process.exitValue() != 0) {
                return new RestartResult(false, "Restart command exited with code "
                        + process.exitValue() + (output.isBlank() ? "" : ": " + output));
            }
            return new RestartResult(true, output.isBlank() ? "Restart command completed" : output);
        } finally {
            Files.deleteIfExists(outputFile);
        }
    }

    private boolean isSuccessfulOperation(String result) {
        String normalizedResult = result == null ? "" : result.toLowerCase(Locale.ROOT);
        return !normalizedResult.contains("failed")
                && !normalizedResult.contains("unavailable")
                && !normalizedResult.contains("disabled")
                && !normalizedResult.contains("rejected")
                && !normalizedResult.contains("not approved")
                && !normalizedResult.contains("not permitted");
    }

    private boolean isSafeCommandTarget(String target) {
        return target != null && SAFE_COMMAND_TARGET.matcher(target).matches();
    }

    private String firstText(String... values) {
        for (String value : values) {
            if (hasText(value)) {
                return value.trim();
            }
        }
        return "";
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    record RestartResult(boolean success, String output) {
    }

    @FunctionalInterface
    interface RestartCommandRunner {
        RestartResult execute(List<String> command, File directory)
                throws IOException, InterruptedException;
    }

    @Transactional
    public synchronized boolean approveIncident(String incidentId) {
        IncidentEntity incident = incidentRepository.findByIncidentIdAndAwaitingApprovalTrue(incidentId).orElse(null);
        if (incident == null) {
            return false;
        }
        if (!incident.isAwaitingApproval()) {
            return false;
        }
        boolean autoHealEnabled = registeredServiceRepository.findById(incident.getServiceName())
                .map(RegisteredServiceEntity::isAutoHealEnabled)
                .orElse(false);
        if (!autoHealEnabled) {
            incident.setAwaitingApproval(false);
            incident.setPendingAction(null);
            incident.setStatus("OPEN");
            incident.setResolutionNote("Auto-Heal is disabled; the approved action was not executed.");
            incidentRepository.save(incident);
            recordLifecycleEvent(incidentId, "APPROVAL_BLOCKED", "OPERATOR", incident.getResolutionNote());
            return false;
        }
        if (!isServiceAllowed(incident.getServiceName())) {
            incident.setAwaitingApproval(false);
            incident.setStatus("OPEN");
            incident.setResolutionNote("Service is not allowed by server remediation policy.");
            incidentRepository.save(incident);
            recordAuditForIncident(incidentId, incident.getServiceName(), "REMEDIATION", true,
                    incident.getResolutionNote(), false);
            recordLifecycleEvent(incidentId, "APPROVAL_BLOCKED", "OPERATOR", incident.getResolutionNote());
            return false;
        }
        String action = incident.getPendingAction() == null
                ? "REMEDIATION" : incident.getPendingAction();
        incident.setAwaitingApproval(false);
        incident.setStatus("APPROVING");
        incidentRepository.saveAndFlush(incident);
        if (dryRun) {
            incident.setPendingAction(null);
            incident.setStatus("DRY_RUN");
            incident.setResolutionNote("Approval recorded for " + action
                    + "; dry-run is ON, so no live action was executed.");
            incidentRepository.save(incident);
            recordAuditForIncident(incidentId, incident.getServiceName(), action, true,
                    incident.getResolutionNote(), true);
            recordLifecycleEvent(incidentId, "DRY_RUN", "OPERATOR", incident.getResolutionNote());
            clearRegistryIncident(incident);
            return true;
        }
        if (incident.getPatchedSnippet() != null && !incident.getPatchedSnippet().isBlank()) {
            boolean success = executePendingCodeFix(incident);
            if (success) {
                markResolved(incident);
                recordAuditForIncident(incidentId, incident.getServiceName(), "CODE_FIX", false,
                        "Approved code fix passed tests and PR was prepared", true);
                recordLifecycleEvent(incidentId, "RESOLVED", "OPERATOR",
                        "Approved code fix passed verification and PR was prepared");
            } else {
                incident.setStatus("APPROVAL_EXECUTION_FAILED");
                incident.setResolutionNote("Approved code fix failed verification or pull request creation");
                incidentRepository.save(incident);
                recordAuditForIncident(incidentId, incident.getServiceName(), "CODE_FIX", false,
                        incident.getResolutionNote(), false);
                recordLifecycleEvent(incidentId, "APPROVAL_EXECUTION_FAILED", "SYSTEM",
                        incident.getResolutionNote());
                clearRegistryIncident(incident);
            }
            return success;
        }

        if (incident.getPendingAction() != null) {
            boolean success;
            if ("FLUSH_CACHE".equalsIgnoreCase(incident.getPendingAction())) {
                success = postLiveHealing(incident.getServiceName(), Map.of("action", "FLUSH_CACHE"));
            } else if ("THROTTLE_TRAFFIC".equalsIgnoreCase(incident.getPendingAction())) {
                success = postLiveHealing(incident.getServiceName(),
                        Map.of("action", "THROTTLE", "value", 5));
            } else {
                RestartResult restart = restartService(incident.getServiceName());
                recordAuditForIncident(incidentId, incident.getServiceName(), "RESTART_SERVICE", false,
                        restart.output(), restart.success());
                return completeApprovedRestart(incident, restart);
            }
            incident.setPendingAction(null);
            if (success) {
                recordAuditForIncident(incidentId, incident.getServiceName(), action,
                        false, "Approved live remediation executed", true);
                markResolved(incident);
                recordLifecycleEvent(incidentId, "RESOLVED", "OPERATOR",
                        "Approved live remediation executed (" + action + ")");
            } else {
                incident.setStatus("OPEN");
                incident.setResolutionNote("Approved live remediation failed (" + action + ")");
                incidentRepository.save(incident);
                recordAuditForIncident(incidentId, incident.getServiceName(), action,
                        false, incident.getResolutionNote(), false);
                recordLifecycleEvent(incidentId, "APPROVAL_EXECUTION_FAILED", "SYSTEM",
                        incident.getResolutionNote());
            }
            return success;
        }

        RestartResult restart = restartService(incident.getServiceName());
        recordAuditForIncident(incidentId, incident.getServiceName(), "RESTART_SERVICE", false,
                restart.output(), restart.success());
        return completeApprovedRestart(incident, restart);
    }

    private boolean completeApprovedRestart(IncidentEntity incident, RestartResult restart) {
        if (!restart.success()) {
            incident.setStatus("OPEN");
            incident.setResolutionNote(restart.output());
            incidentRepository.save(incident);
            recordLifecycleEvent(incident.getIncidentId(), "APPROVAL_EXECUTION_FAILED", "SYSTEM",
                    restart.output());
            return false;
        }
        boolean verified = recoveryVerificationService != null
                && recoveryVerificationService.verifyAndClose(
                        incident.getServiceName(), incident.getIncidentId(), false);
        if (!verified) {
            IncidentEntity current = incidentRepository.findByIncidentId(incident.getIncidentId())
                    .orElse(incident);
            current.setStatus("OPEN");
            current.setResolutionNote("Autonomous restart verification failed");
            current.setAwaitingApproval(false);
            incidentRepository.save(current);
            recordLifecycleEvent(incident.getIncidentId(), "APPROVAL_EXECUTION_FAILED", "SYSTEM",
                    current.getResolutionNote());
            return false;
        }
        clearRegistryIncident(incident);
        return true;
    }

    @Transactional
    public synchronized boolean rejectIncident(String incidentId) {
        return incidentRepository.findByIncidentIdAndAwaitingApprovalTrue(incidentId).map(incident -> {
            incident.setAwaitingApproval(false);
            incident.setStatus("REJECTED");
            incident.setResolutionNote("Pending remediation rejected by Co-Pilot");
            incidentRepository.save(incident);
            recordAuditForIncident(incident.getIncidentId(), incident.getServiceName(), "CO_PILOT_REJECTED",
                    false, "Pending remediation rejected", true);
            recordLifecycleEvent(incident.getIncidentId(), "REJECTED", "OPERATOR",
                    "Pending remediation rejected by Co-Pilot");
            clearRegistryIncident(incident);
            return true;
        }).orElse(false);
    }

    private boolean executePendingCodeFix(IncidentEntity incident) {
        incident.setTestVerificationStatus("DISABLED_UNSANDBOXED_EXECUTION");
        incident.setResolutionNote(
                "Code patch execution is disabled until an isolated sandbox is available.");
        incidentRepository.save(incident);
        return false;
    }

    private boolean isServiceAllowed(String serviceName) {
        if (allowedServices == null || allowedServices.isBlank() || serviceName == null) {
            return false;
        }
        Set<String> allowed = Arrays.stream(allowedServices.split(","))
                .map(String::trim)
                .filter(name -> !name.isEmpty())
                .collect(Collectors.toSet());
        return allowed.contains(serviceName);
    }

    private IncidentEntity findActiveIncident(String serviceName) {
        if (incidentRegistry == null) {
            return null;
        }
        return incidentRegistry.getActiveIncident(serviceName)
                .flatMap(active -> incidentRepository.findByIncidentId(active.incidentId()))
                .orElse(null);
    }

    private void markResolved(IncidentEntity incident) {
        incident.setStatus("RESOLVED");
        incident.setResolvedAt(java.time.Instant.now());
        if (incident.getTriggeredAt() != null) {
            incident.setMttrSeconds(java.time.Duration.between(
                    incident.getTriggeredAt(), incident.getResolvedAt()).getSeconds());
        }
        incidentRepository.save(incident);
        clearRegistryIncident(incident);
    }

    private void clearRegistryIncident(IncidentEntity incident) {
        if (incidentRegistry != null && incident != null) {
            incidentRegistry.resolveIncidentById(incident.getServiceName(), incident.getIncidentId());
        }
    }

    private void recordLifecycleEvent(
            String incidentId, String eventType, String actorType, String description) {
        if (persistenceService != null) {
            persistenceService.recordLifecycleEvent(incidentId, eventType, actorType, description);
        }
    }

    private void recordAudit(String serviceName, String actionType, boolean dryRun, String output, boolean isSuccess) {
        if (persistenceService == null) {
            return;
        }

        String incidentId = null;
        if (incidentRegistry != null) {
            incidentId = incidentRegistry.getActiveIncident(serviceName)
                    .map(IncidentRegistry.ActiveIncident::incidentId)
                    .orElse(null);
        }

        if (incidentId != null) {
            persistenceService.recordRemediation(incidentId, actionType, dryRun, output, isSuccess);
        } else {
            log.warn("⚠️ [RemediationExecutor] Active Incident not found in registry for '{}'. Remediation audit skipped.", serviceName);
        }
    }

    private void recordAuditForIncident(
            String incidentId, String serviceName, String actionType,
            boolean dryRun, String output, boolean isSuccess) {
        if (persistenceService == null) {
            return;
        }
        if (incidentId != null && !incidentId.isBlank()) {
            persistenceService.recordRemediation(incidentId, actionType, dryRun, output, isSuccess);
        } else {
            recordAudit(serviceName, actionType, dryRun, output, isSuccess);
        }
    }

    private boolean postLiveHealing(String serviceName, Map<String, Object> body) {
        return registeredServiceRepository.findById(serviceName).map(service -> {
            try {
                URI healthUri = URI.create(service.getHealthUrl());
                URI healUri = URI.create(healthUri.getScheme() + "://"
                        + healthUri.getRawAuthority() + "/pulseops/heal");
                HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(healUri)
                        .timeout(Duration.ofSeconds(3))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
                if (operatorApiKey != null && !operatorApiKey.isBlank()) {
                    requestBuilder.header("X-PulseOps-Operator-Key", operatorApiKey);
                }
                HttpResponse<String> response = httpClient.send(requestBuilder.build(),
                        HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    log.info("✅ [RemediationExecutor] Live heal '{}' completed on '{}'",
                            body.get("action"), serviceName);
                    return true;
                }
                log.error("❌ [RemediationExecutor] Live heal '{}' failed with HTTP {}",
                        body.get("action"), response.statusCode());
                return false;
            } catch (Exception exception) {
                log.error("❌ [RemediationExecutor] Live heal request failed for '{}': {}",
                        serviceName, exception.getMessage());
                return false;
            }
        }).orElse(false);
    }
}