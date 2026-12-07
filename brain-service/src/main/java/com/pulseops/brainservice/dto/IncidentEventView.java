package com.pulseops.brainservice.dto;

import java.time.Instant;

public record IncidentEventView(
        String eventType,
        String actorType,
        String description,
        Instant occurredAt) {}
