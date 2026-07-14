package com.colab.kolabshop.dto;

import java.util.List;

public record InquiryAnalysisResponse(
        String query,
        String assistMode,
        List<String> assistWarnings,
        StructuredInquiry structuredInquiry,
        List<ProductHit> productHits,
        MatchDecision matchDecision,
        List<String> missingInfo,
        List<String> followUpQuestions,
        boolean requiresOperatorReview,
        List<String> blockedAutoAnswers,
        OperatorBrief operatorBrief,
        String customerMessage,
        List<SimilarInquiry> similarInquiries,
        List<InquiryLineItemAnalysis> lineItems,
        List<OperatorTask> operatorTasks,
        List<QuoteLineItem> quoteLineItems
) {
    public InquiryAnalysisResponse {
        lineItems = lineItems == null ? List.of() : List.copyOf(lineItems);
        operatorTasks = operatorTasks == null ? List.of() : List.copyOf(operatorTasks);
        quoteLineItems = quoteLineItems == null ? List.of() : List.copyOf(quoteLineItems);
    }
}
