package com.colab.kolabshop.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.List;

public record RecommendationCandidate(
        int rank,
        String recommendationType,
        String recommendationLabel,
        String itemId,
        String optionId,
        String catNo,
        String name,
        String category,
        String maker,
        String brand,
        String model,
        int price,
        int stockQty,
        boolean soldOut,
        @JsonIgnore
        double searchScore,
        String productUrl,
        OptionHit matchedOption,
        List<String> matchedSpecs,
        List<String> recommendationReasons,
        List<String> reasons,
        List<String> differences,
        List<String> cautions,
        List<RecommendationEvidence> evidence,
        boolean operatorReviewRequired,
        List<String> actions
) {
    public RecommendationCandidate {
        recommendationType = recommendationType == null || recommendationType.isBlank()
                ? "alternative_candidate"
                : recommendationType.trim();
        recommendationLabel = recommendationLabel == null || recommendationLabel.isBlank()
                ? labelFor(recommendationType)
                : recommendationLabel.trim();
        itemId = itemId == null ? "" : itemId.trim();
        optionId = optionId == null ? "" : optionId.trim();
        catNo = catNo == null ? "" : catNo.trim();
        name = name == null ? "" : name.trim();
        category = category == null ? "" : category.trim();
        maker = maker == null ? "" : maker.trim();
        brand = brand == null ? "" : brand.trim();
        model = model == null ? "" : model.trim();
        productUrl = productUrl == null ? "" : productUrl.trim();
        matchedSpecs = matchedSpecs == null ? List.of() : List.copyOf(matchedSpecs);
        recommendationReasons = recommendationReasons == null ? List.of() : List.copyOf(recommendationReasons);
        reasons = reasons == null || reasons.isEmpty() ? recommendationReasons : List.copyOf(reasons);
        differences = differences == null ? List.of() : List.copyOf(differences);
        cautions = cautions == null ? List.of() : List.copyOf(cautions);
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
        actions = actions == null ? List.of() : List.copyOf(actions);
    }

    private static String labelFor(String type) {
        return switch (type) {
            case "primary_candidate" -> "유사 규격 후보";
            case "review_required_candidate" -> "대체 검토 후보";
            default -> "대체 검토 후보";
        };
    }
}
