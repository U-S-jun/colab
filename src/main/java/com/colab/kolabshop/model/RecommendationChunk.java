package com.colab.kolabshop.model;

import java.util.Arrays;
import java.util.Set;

public record RecommendationChunk(
        String chunkId,
        String docId,
        String docType,
        String chunkType,
        String itemId,
        String optionId,
        String catNo,
        String model,
        String categoryId,
        String categoryName,
        String maker,
        String brand,
        String sourceType,
        String content,
        String contentHash,
        String normalizedContent,
        Set<String> tokens,
        String embeddingModel,
        int embeddingDimension,
        double[] embedding
) {
    public RecommendationChunk {
        chunkId = safe(chunkId);
        docId = safe(docId);
        docType = safe(docType);
        chunkType = safe(chunkType);
        itemId = safe(itemId);
        optionId = safe(optionId);
        catNo = safe(catNo);
        model = safe(model);
        categoryId = safe(categoryId);
        categoryName = safe(categoryName);
        maker = safe(maker);
        brand = safe(brand);
        sourceType = safe(sourceType);
        content = safe(content);
        contentHash = safe(contentHash);
        normalizedContent = safe(normalizedContent);
        tokens = tokens == null ? Set.of() : Set.copyOf(tokens);
        embeddingModel = safe(embeddingModel);
        embedding = embedding == null ? new double[0] : Arrays.copyOf(embedding, embedding.length);
    }

    public boolean embedded() {
        return embedding.length > 0 && embeddingDimension == embedding.length;
    }

    @Override
    public double[] embedding() {
        return Arrays.copyOf(embedding, embedding.length);
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }
}
