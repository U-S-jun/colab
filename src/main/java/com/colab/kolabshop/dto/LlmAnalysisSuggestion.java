package com.colab.kolabshop.dto;

import java.util.List;

public record LlmAnalysisSuggestion(
        String matchStatus,
        double confidence,
        String selectedItemId,
        String selectedOptionModel,
        String operatorSummary,
        List<String> nextActions,
        List<String> riskFlags,
        List<String> missingInfo,
        List<String> followUpQuestions,
        String customerMessage
) {
    public LlmAnalysisSuggestion {
        matchStatus = matchStatus == null ? "" : matchStatus.trim();
        confidence = Math.max(0.0, Math.min(1.0, confidence));
        selectedItemId = selectedItemId == null ? "" : selectedItemId.trim();
        selectedOptionModel = selectedOptionModel == null ? "" : selectedOptionModel.trim();
        operatorSummary = operatorSummary == null ? "" : operatorSummary.trim();
        nextActions = nextActions == null ? List.of() : clean(nextActions);
        riskFlags = riskFlags == null ? List.of() : clean(riskFlags);
        missingInfo = missingInfo == null ? List.of() : clean(missingInfo);
        followUpQuestions = followUpQuestions == null ? List.of() : clean(followUpQuestions);
        customerMessage = customerMessage == null ? "" : customerMessage.trim();
    }

    private static List<String> clean(List<String> values) {
        return values.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(String::trim)
                .distinct()
                .limit(12)
                .toList();
    }
}
