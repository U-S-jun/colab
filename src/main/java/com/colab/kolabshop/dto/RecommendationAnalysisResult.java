package com.colab.kolabshop.dto;

import java.util.List;

public record RecommendationAnalysisResult(
        String query,
        String assistMode,
        List<String> assistWarnings,
        StructuredInquiry structuredInquiry,
        List<ProductHit> productHits,
        MatchDecision matchDecision,
        List<String> missingInfo,
        List<String> followUpQuestions,
        List<String> blockedAutoAnswers
) {
    public RecommendationAnalysisResult {
        query = query == null ? "" : query.trim();
        assistMode = assistMode == null || assistMode.isBlank() ? "recommendation_heuristic" : assistMode.trim();
        assistWarnings = assistWarnings == null ? List.of() : List.copyOf(assistWarnings);
        productHits = productHits == null ? List.of() : List.copyOf(productHits);
        missingInfo = missingInfo == null ? List.of() : List.copyOf(missingInfo);
        followUpQuestions = followUpQuestions == null ? List.of() : List.copyOf(followUpQuestions);
        blockedAutoAnswers = blockedAutoAnswers == null ? List.of() : List.copyOf(blockedAutoAnswers);
    }
}
