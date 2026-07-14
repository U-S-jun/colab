package com.colab.kolabshop.dto;

import java.util.List;

public record QuoteLineItem(
        String label,
        String sourceText,
        List<String> productCodes,
        List<String> quantities,
        List<String> requestedOutputs,
        String selectedItemId,
        String selectedName,
        String matchStatus,
        List<String> missingInfo,
        List<String> followUpQuestions,
        List<OperatorTask> operatorTasks
) {
    public QuoteLineItem {
        label = label == null ? "" : label.trim();
        sourceText = sourceText == null ? "" : sourceText.trim();
        productCodes = productCodes == null ? List.of() : List.copyOf(productCodes);
        quantities = quantities == null ? List.of() : List.copyOf(quantities);
        requestedOutputs = requestedOutputs == null ? List.of() : List.copyOf(requestedOutputs);
        selectedItemId = selectedItemId == null ? "" : selectedItemId.trim();
        selectedName = selectedName == null ? "" : selectedName.trim();
        matchStatus = matchStatus == null ? "" : matchStatus.trim();
        missingInfo = missingInfo == null ? List.of() : List.copyOf(missingInfo);
        followUpQuestions = followUpQuestions == null ? List.of() : List.copyOf(followUpQuestions);
        operatorTasks = operatorTasks == null ? List.of() : List.copyOf(operatorTasks);
    }
}
