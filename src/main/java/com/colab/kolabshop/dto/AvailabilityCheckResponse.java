package com.colab.kolabshop.dto;

import java.time.Instant;
import java.util.List;

public record AvailabilityCheckResponse(
        long id,
        Long inquiryId,
        String status,
        String supplierId,
        String supplierName,
        String itemId,
        String productName,
        String model,
        String catNo,
        Integer quantity,
        String searchKeyword,
        Boolean matched,
        String matchedProductName,
        String stockText,
        String leadTimeText,
        String priceText,
        String evidenceUrl,
        Instant requestedAt,
        Instant checkedAt,
        Double confidence,
        List<String> warnings,
        String hermesRunId,
        String rawOutput
) {
}
