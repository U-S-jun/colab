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
        List<OptionHit> matchedOptions
) {
}
