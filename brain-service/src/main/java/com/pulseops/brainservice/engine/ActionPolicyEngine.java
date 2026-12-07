package com.pulseops.brainservice.engine;

import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.dto.RemediationDecision;
import com.pulseops.brainservice.dto.RemediationDecision.ActionType;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;


@Service
public class ActionPolicyEngine {

    private static final Logger log = LoggerFactory.getLogger(ActionPolicyEngine.class);

    @Value("${pulseops.remediation.dry-run:true}")
    private boolean dryRun;

    @Value("${pulseops.remediation.allowed-services:}")
    private String allowedServices;

    private final RegisteredServiceRepository registeredServiceRepository;

    public ActionPolicyEngine(RegisteredServiceRepository registeredServiceRepository) {
        this.registeredServiceRepository = registeredServiceRepository;
    }

    public RemediationDecision evaluate(String serviceName, DiagnosisResponse diagnosis) {
        log.info("🛡️ [PolicyEngine] Evaluating safety policy for target '{}'...", serviceName);
        RegisteredServiceEntity service = registeredServiceRepository.findById(serviceName).orElse(null);
        if (service != null && !service.isAutoHealEnabled()) {
            log.warn("⛔ [PolicyEngine] Auto-healing disabled for '{}'", serviceName);
            return new RemediationDecision(
                    serviceName,
                    ActionType.NO_ACTION,
                    false,
                    dryRun,
                    "Auto-healing disabled for this registered service"
            );
        }
        if (service == null || !isServiceAllowed(serviceName)) {
            log.warn("⛔ [PolicyEngine] Service '{}' is not in pulseops.remediation.allowed-services",
                    serviceName);
            return new RemediationDecision(
                    serviceName,
                    ActionType.NO_ACTION,
                    false,
                    dryRun,
                    "Service is not allowed by remediation policy"
            );
        }

        ActionType proposedAction = determineAction(diagnosis, service);

        if (proposedAction == ActionType.NO_ACTION) {
            log.info("ℹ️ [PolicyEngine] No automated remediation action required or detected.");
            return new RemediationDecision(
                    serviceName,
                    ActionType.NO_ACTION,
                    false,
                    dryRun,
                    "No actionable automated recommendation found"
            );
        }

        if (service != null && service.isApprovalRequired()) {
            log.warn("⛔ [PolicyEngine] Co-Pilot approval required for '{}' action '{}'",
                    serviceName, proposedAction);
            return new RemediationDecision(
                    serviceName,
                    proposedAction,
                    false,
                    dryRun,
                    "Co-Pilot approval required before remediation"
            );
        }

        if (dryRun) {
            log.warn("🧪 [PolicyEngine] [DRY-RUN ACTIVE] Action '{}' for '{}' is APPROVED for simulation only.",
                    proposedAction, serviceName);
            log.warn("   └─ Reason: Gemini Root Cause: {}",
                    diagnosis == null ? "unknown" : diagnosis.getRootCause());
            return new RemediationDecision(
                    serviceName,
                    proposedAction,
                    true,
                    true,
                    "Dry-run simulation mode enabled; action not executed on production target"
            );
        }

        log.info("⚡ [PolicyEngine] LIVE ACTION APPROVED: '{}' on service '{}'", proposedAction, serviceName);
        return new RemediationDecision(
                serviceName,
                proposedAction,
                true,
                false,
                "Action approved for live autonomous execution"
        );
    }

    private boolean isServiceAllowed(String serviceName) {
        if (allowedServices == null || allowedServices.isBlank()) {
            return false;
        }
        Set<String> allowed = Arrays.stream(allowedServices.split(","))
                .map(String::trim)
                .filter(name -> !name.isEmpty())
                .collect(Collectors.toSet());
        return allowed.contains(serviceName);
    }

    private ActionType determineAction(DiagnosisResponse diagnosis, RegisteredServiceEntity service) {
        if (diagnosis != null && diagnosis.isHasCodeFix()) {
            return ActionType.CODE_FIX;
        }
        if (service != null && "DOWN".equalsIgnoreCase(service.getStatus())) {
            return ActionType.RESTART_SERVICE;
        }

        String recommendationsText = diagnosis == null || diagnosis.getRecommendedNextSteps() == null
                ? ""
                : String.join(" ", diagnosis.getRecommendedNextSteps()).toLowerCase();
        String rootCause = diagnosis != null && diagnosis.getRootCause() != null
                ? diagnosis.getRootCause().toLowerCase()
                : "";
        String diagnosisText = (rootCause + " " + recommendationsText).toLowerCase();

        if (recommendationsText.contains("flush cache")
                || recommendationsText.contains("cache")
                || rootCause.contains("memory pressure")
                || rootCause.contains("heap")) {
            return ActionType.FLUSH_CACHE;
        }

        if (recommendationsText.contains("throttle")
                || rootCause.contains("traffic overload")
                || rootCause.contains("rate limit")) {
            return ActionType.THROTTLE_TRAFFIC;
        }

        if (recommendationsText.contains("restart")
                || rootCause.contains("restart")
                || rootCause.contains("crash")
                || rootCause.contains("shutdown")
                || rootCause.contains("unresponsive")
                || rootCause.contains("stopped")
                || diagnosisText.contains("unavailable")
                || diagnosisText.contains("crashed")
                || diagnosisText.contains("service down")
                || rootCause.contains("container-level failure")
                || rootCause.contains("lifecycle failure")) {
            return ActionType.RESTART_SERVICE;
        }

        return ActionType.NOTIFY_OPS;
    }
}