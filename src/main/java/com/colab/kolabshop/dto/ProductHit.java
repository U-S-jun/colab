package com.colab.kolabshop.dto;

import java.util.List;

public record ProductHit(
        String itemId,
        String name,
        String category,
        String maker,
        String brand,
        String model,
        int price,
        int stockQty,
        boolean soldOut,
        int popularity,
        double score,
        List<String> matchedReasons,
        List<OptionHit> matchedOptions,
        List<RecommendationEvidence> evidence
) {
    public ProductHit(
            String itemId,
            String name,
            String category,
            String maker,
            String brand,
            String model,
            int price,
            int stockQty,
            boolean soldOut,
            int popularity,
            double score,
            List<String> matchedReasons,
            List<OptionHit> matchedOptions
    ) {
        this(
                itemId,
                name,
                category,
                maker,
                brand,
                model,
                price,
                stockQty,
                soldOut,
                popularity,
                score,
                matchedReasons,
                matchedOptions,
                List.of()
        );
    }

    public ProductHit {
        itemId = itemId == null ? "" : itemId.trim();
        name = name == null ? "" : name.trim();
        category = category == null ? "" : category.trim();
        maker = maker == null ? "" : maker.trim();
        brand = brand == null ? "" : brand.trim();
        model = model == null ? "" : model.trim();
        matchedReasons = matchedReasons == null ? List.of() : List.copyOf(matchedReasons);
        matchedOptions = matchedOptions == null ? List.of() : List.copyOf(matchedOptions);
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
    }
}
