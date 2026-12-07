package com.pulseops.brainservice.dto;

import java.time.Instant;
import java.util.List;

public record IncidentDiagnosisView(
        boolean aiGeneratedHypothesis,
        String rootCause,
        Double confidence,
        String evidenceSummary,
        List<String> recommendations,
        Instant diagnosedAt) {}
