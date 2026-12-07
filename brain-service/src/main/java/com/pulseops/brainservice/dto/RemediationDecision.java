package com.pulseops.brainservice.dto;

public record RemediationDecision(
        String serviceName,
        ActionType actionType,
        boolean approved,
        boolean dryRun,
        String reason
) {
    public enum ActionType {
        RESTART_SERVICE,
        SCALE_UP,
        FLUSH_CACHE,
        THROTTLE_TRAFFIC,
        CODE_FIX,
        NOTIFY_OPS,
        NO_ACTION
    }
    private ActionType determineAction(DiagnosisResponse diagnosis) {
        if (diagnosis != null && diagnosis.isHasCodeFix()) {
            return ActionType.CODE_FIX;
        }
        if (diagnosis == null || diagnosis.getRecommendedNextSteps() == null) {
            return ActionType.NO_ACTION;
        }

        String recommendationsText = String.join(" ", diagnosis.getRecommendedNextSteps()).toLowerCase();
        String rootCause = diagnosis.getRootCause() != null ? diagnosis.getRootCause().toLowerCase() : "";
        if (recommendationsText.contains("restart")
                || rootCause.contains("crash")
                || rootCause.contains("container-level failure")
                || rootCause.contains("lifecycle failure")
                || recommendationsText.contains("crash")
                || recommendationsText.contains("docker restart")) {
            return ActionType.RESTART_SERVICE;
        }

        return ActionType.NOTIFY_OPS;
    }
}