package com.colab.kolabshop.dto;

import java.util.List;

public record RecommendationEvidence(
        String docId,
        String docType,
        String chunkId,
        String chunkType,
        String itemId,
        String optionId,
        String catNo,
        String model,
        String sourceType,
        String contentHash,
        String embeddingModel,
        String vectorStore,
        double vectorSimilarity,
        List<String> matchedFields
) {
    public RecommendationEvidence {
        docId = docId == null ? "" : docId.trim();
        docType = docType == null ? "" : docType.trim();
        chunkId = chunkId == null ? "" : chunkId.trim();
        chunkType = chunkType == null ? "" : chunkType.trim();
        itemId = itemId == null ? "" : itemId.trim();
        optionId = optionId == null ? "" : optionId.trim();
        catNo = catNo == null ? "" : catNo.trim();
        model = model == null ? "" : model.trim();
        sourceType = sourceType == null ? "" : sourceType.trim();
        contentHash = contentHash == null ? "" : contentHash.trim();
        embeddingModel = embeddingModel == null ? "" : embeddingModel.trim();
        vectorStore = vectorStore == null ? "" : vectorStore.trim();
        vectorSimilarity = Math.round(vectorSimilarity * 1000.0) / 1000.0;
        matchedFields = matchedFields == null ? List.of() : List.copyOf(matchedFields);
    }
}
