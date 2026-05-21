package com.colab.kolabshop.dto;

public record OptionHit(
        String catno,
        String model,
        String description,
        String unit,
        int price,
        int stockQty,
        double score
) {
}
