package com.colab.kolabshop.dto;

import java.util.List;

public record BuyerQuotePreviewResponse(
        String composedMessage,
        List<String> requestedOutputs,
        List<String> missingInfo,
        List<String> buyerQuestions,
        List<String> operatorHandoff,
        boolean readyToSubmit,
        InquiryAnalysisResponse analysis
) {
    public BuyerQuotePreviewResponse {
        composedMessage = composedMessage == null ? "" : composedMessage.trim();
        requestedOutputs = requestedOutputs == null ? List.of() : List.copyOf(requestedOutputs);
        missingInfo = missingInfo == null ? List.of() : List.copyOf(missingInfo);
        buyerQuestions = buyerQuestions == null ? List.of() : List.copyOf(buyerQuestions);
        operatorHandoff = operatorHandoff == null ? List.of() : List.copyOf(operatorHandoff);
    }
}
