package com.colab.kolabshop.service;

import java.time.Instant;
import java.util.List;

public record HermesAvailabilityResult(
        String status,
        boolean matched,
        String matchedProductName,
        String stockText,
        String leadTimeText,
        String priceText,
        String evidenceUrl,
        Instant checkedAt,
        double confidence,
        List<String> warnings,
        String hermesRunId,
        String rawOutput
) {
}
