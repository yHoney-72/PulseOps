package com.pulseops.brainservice.dto;

import java.util.List;

public record IncidentDetailView(
        IncidentSummaryView incident,
        List<IncidentEventView> history) {}
