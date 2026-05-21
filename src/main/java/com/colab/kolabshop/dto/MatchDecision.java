package com.colab.kolabshop.dto;

import java.util.List;

public record MatchDecision(
        String status,
        double confidence,
        String selectedItemId,
        String selectedName,
        List<String> reasons
) {
    public MatchDecision {
        status = status == null || status.isBlank() ? "no_match" : status.trim();
        confidence = Math.max(0.0, Math.min(1.0, confidence));
        selectedItemId = selectedItemId == null ? "" : selectedItemId.trim();
        selectedName = selectedName == null ? "" : selectedName.trim();
        reasons = reasons == null ? List.of() : List.copyOf(reasons);
    }
}
