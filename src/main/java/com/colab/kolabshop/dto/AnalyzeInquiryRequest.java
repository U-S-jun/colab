package com.colab.kolabshop.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AnalyzeInquiryRequest(
        @NotBlank
        @Size(max = 4000)
        String message,
        Integer limit
) {
    public int effectiveLimit() {
        if (limit == null || limit <= 0) {
            return 5;
        }
        return Math.min(limit, 10);
    }
}
