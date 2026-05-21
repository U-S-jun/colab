package com.colab.kolabshop.dto;

import java.util.List;

public record StructuringResult(
        StructuredInquiry structuredInquiry,
        String assistMode,
        List<String> warnings
) {
    public StructuringResult {
        assistMode = assistMode == null || assistMode.isBlank() ? "heuristic_fallback" : assistMode.trim();
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
