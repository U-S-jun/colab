package com.colab.kolabshop.dto;

import java.time.Instant;

public record InquiryCaseSummary(
        long id,
        String status,
        String title,
        String topIntent,
        String selectedName,
        boolean requiresOperatorReview,
        int missingInfoCount,
        int lineItemCount,
        Instant createdAt,
        Instant updatedAt
) {
}
