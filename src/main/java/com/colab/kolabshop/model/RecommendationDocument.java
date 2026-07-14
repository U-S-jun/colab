package com.colab.kolabshop.model;

import java.util.List;
import java.util.Set;

public record RecommendationDocument(
        String docId,
        String docType,
        String itemId,
        String optionId,
        String catNo,
        String model,
        String productName,
        String categoryId,
        String categoryName,
        String maker,
        String brand,
        String optionDescription,
        String unit,
        String content,
        String contentHash,
        String sourceType,
        String normalizedContent,
        String normalizedProductName,
        String identifierText,
        List<String> identifierValues,
        Set<String> tokens,
        int price,
        int stockQty,
        boolean soldOut,
        int popularity
) {
    public RecommendationDocument {
        docId = safe(docId);
        docType = safe(docType);
        itemId = safe(itemId);
        optionId = safe(optionId);
        catNo = safe(catNo);
        model = safe(model);
        productName = safe(productName);
        categoryId = safe(categoryId);
        categoryName = safe(categoryName);
        maker = safe(maker);
        brand = safe(brand);
        optionDescription = safe(optionDescription);
        unit = safe(unit);
        content = safe(content);
        contentHash = safe(contentHash);
        sourceType = safe(sourceType);
        normalizedContent = safe(normalizedContent);
        normalizedProductName = safe(normalizedProductName);
        identifierText = safe(identifierText);
        identifierValues = identifierValues == null ? List.of() : List.copyOf(identifierValues);
        tokens = tokens == null ? Set.of() : Set.copyOf(tokens);
    }

    public boolean optionDocument() {
        return "option_document".equals(docType);
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }
}
