package com.colab.kolabshop.model;

import java.util.List;

public record CrawledCatalogProduct(
        String itemId,
        String sourceUrl,
        String categoryId,
        String categoryName,
        String productName,
        String maker,
        String brand,
        String model,
        String summary,
        String description,
        String visibleText,
        String contentHash,
        String crawledAt,
        List<CrawledCatalogOption> options,
        List<String> warnings
) {
    public CrawledCatalogProduct {
        itemId = safe(itemId);
        sourceUrl = safe(sourceUrl);
        categoryId = safe(categoryId);
        categoryName = safe(categoryName);
        productName = safe(productName);
        maker = safe(maker);
        brand = safe(brand);
        model = safe(model);
        summary = safe(summary);
        description = safe(description);
        visibleText = safe(visibleText);
        contentHash = safe(contentHash);
        crawledAt = safe(crawledAt);
        options = options == null ? List.of() : List.copyOf(options);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    public boolean usableForCatalogMerge() {
        return !itemId.isBlank() && !productName.isBlank();
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }

    public record CrawledCatalogOption(
            int optionNo,
            String optionId,
            String catNo,
            String model,
            String description,
            String unit,
            int observedPrice,
            List<String> warnings
    ) {
        public CrawledCatalogOption {
            optionId = safe(optionId);
            catNo = safe(catNo);
            model = safe(model);
            description = safe(description);
            unit = safe(unit);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        public boolean usableForRecommendation() {
            return !optionId.isBlank() || !catNo.isBlank() || !model.isBlank() || !description.isBlank();
        }
    }
}
