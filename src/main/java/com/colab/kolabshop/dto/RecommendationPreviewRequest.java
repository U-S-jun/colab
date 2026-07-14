package com.colab.kolabshop.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Map;

public record RecommendationPreviewRequest(
        @NotBlank
        @Size(max = 4000)
        String message,
        Integer limit,
        Map<String, Object> context
) {
    public RecommendationPreviewRequest(String message, Integer limit) {
        this(message, limit, Map.of());
    }

    public RecommendationPreviewRequest {
        context = context == null ? Map.of() : Map.copyOf(context);
    }

    public int effectiveLimit() {
        if (limit == null || limit <= 0) {
            return 3;
        }
        return Math.min(limit, 3);
    }
}
