package com.colab.kolabshop.dto;

import java.time.Instant;
import java.util.Map;

public record RecommendationEventResponse(
        long eventId,
        String recommendationId,
        String eventType,
        String candidateItemId,
        String candidateOptionId,
        String customerAction,
        String operatorDecision,
        String note,
        Map<String, Object> metadata,
        Instant createdAt
) {
    public RecommendationEventResponse {
        recommendationId = safe(recommendationId);
        eventType = eventType == null || eventType.isBlank() ? "event" : eventType.trim();
        candidateItemId = safe(candidateItemId);
        candidateOptionId = safe(candidateOptionId);
        customerAction = safe(customerAction);
        operatorDecision = safe(operatorDecision);
        note = safe(note);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        createdAt = createdAt == null ? Instant.now() : createdAt;
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }
}
