package com.colab.kolabshop.dto;

public record OptionHit(
        String optionId,
        String catno,
        String model,
        String description,
        String unit,
        int price,
        int stockQty,
        double score
) {
    public OptionHit(String catno, String model, String description, String unit, int price, int stockQty, double score) {
        this("", catno, model, description, unit, price, stockQty, score);
    }

    public OptionHit {
        optionId = optionId == null ? "" : optionId.trim();
        catno = catno == null ? "" : catno.trim();
        model = model == null ? "" : model.trim();
        description = description == null ? "" : description.trim();
        unit = unit == null ? "" : unit.trim();
    }
}
