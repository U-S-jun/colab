package com.colab.kolabshop.dto;

import jakarta.validation.constraints.Size;

import java.util.Map;

public record RecommendationEventRequest(
        @Size(max = 40)
        String eventType,
        @Size(max = 80)
        String candidateItemId,
        @Size(max = 160)
        String candidateOptionId,
        @Size(max = 40)
        String customerAction,
        @Size(max = 40)
        String operatorDecision,
        @Size(max = 2000)
        String note,
        Map<String, Object> metadata
) {
    public RecommendationEventRequest {
        eventType = safe(eventType);
        candidateItemId = safe(candidateItemId);
        candidateOptionId = safe(candidateOptionId);
        customerAction = safe(customerAction);
        operatorDecision = safe(operatorDecision);
        note = safe(note);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }
}
