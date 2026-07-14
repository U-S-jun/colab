package com.colab.kolabshop.dto;

import java.util.List;

public record RecommendationPreviewResponse(
        String recommendationId,
        String query,
        String querySummary,
        List<String> clarifyingQuestions,
        boolean recommendable,
        List<RecommendationCandidate> candidates,
        String message,
        String scenario,
        String assistMode,
        List<String> warnings,
        StructuredInquiry structuredInquiry,
        MatchDecision matchDecision,
        List<String> followUpQuestions,
        List<String> nextActions,
        boolean readyForQuoteRequest,
        List<RecommendationCandidate> recommendations
) {
    public RecommendationPreviewResponse {
        recommendationId = recommendationId == null ? "" : recommendationId.trim();
        query = query == null ? "" : query.trim();
        querySummary = querySummary == null ? "" : querySummary.trim();
        clarifyingQuestions = clarifyingQuestions == null ? List.of() : List.copyOf(clarifyingQuestions);
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
        message = message == null ? "" : message.trim();
        scenario = scenario == null || scenario.isBlank() ? "catalog_match" : scenario.trim();
        assistMode = assistMode == null || assistMode.isBlank() ? "heuristic_fallback" : assistMode.trim();
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        followUpQuestions = followUpQuestions == null ? List.of() : List.copyOf(followUpQuestions);
        nextActions = nextActions == null ? List.of() : List.copyOf(nextActions);
        recommendations = recommendations == null ? candidates : List.copyOf(recommendations);
    }
}
