package com.colab.kolabshop.dto;

import java.time.Instant;

public record InquiryCaseResponse(
        long id,
        String status,
        String operatorNote,
        Instant createdAt,
        Instant updatedAt,
        InquiryAnalysisResponse analysis
) {
}
