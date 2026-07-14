package com.colab.kolabshop.dto;

import java.util.List;

public record InquiryLineItemAnalysis(
        String label,
        String text,
        StructuredInquiry structuredInquiry,
        List<ProductHit> productHits,
        MatchDecision matchDecision,
        List<String> missingInfo,
        List<String> followUpQuestions,
        boolean requiresOperatorReview,
        OperatorBrief operatorBrief
) {
    public InquiryLineItemAnalysis {
        label = label == null ? "" : label.trim();
        text = text == null ? "" : text.trim();
        productHits = productHits == null ? List.of() : List.copyOf(productHits);
        missingInfo = missingInfo == null ? List.of() : List.copyOf(missingInfo);
        followUpQuestions = followUpQuestions == null ? List.of() : List.copyOf(followUpQuestions);
    }
}
