package com.colab.kolabshop.model;

import java.util.Set;

public record ProductOption(
        int optionNo,
        String optionId,
        String itemId,
        String catno,
        String model,
        String description,
        String unit,
        int price,
        int stockQty,
        boolean active,
        String normalizedText,
        Set<String> tokens
) {
}
