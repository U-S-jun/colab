package com.colab.kolabshop.model;

import java.util.List;
import java.util.Set;

public record Product(
        String itemId,
        String categoryId,
        String categoryName,
        String name,
        String maker,
        String brand,
        String model,
        String basic,
        String explanation,
        int price,
        int stockQty,
        boolean soldOut,
        boolean active,
        String optionSubject,
        int popularity,
        List<ProductOption> options,
        String normalizedName,
        String normalizedText,
        String identifierText,
        Set<String> nameTokens,
        Set<String> bodyTokens,
        Set<String> allTokens,
        String sourceType,
        String sourceUrl,
        String sourceContentHash
) {
    public Product {
        sourceType = sourceType == null || sourceType.isBlank() ? "kolab_sample_sql" : sourceType.trim();
        sourceUrl = sourceUrl == null ? "" : sourceUrl.trim();
        sourceContentHash = sourceContentHash == null ? "" : sourceContentHash.trim();
    }
}
