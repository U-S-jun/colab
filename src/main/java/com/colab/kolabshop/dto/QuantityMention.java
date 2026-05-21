package com.colab.kolabshop.dto;

public record QuantityMention(
        String text,
        Integer amount,
        String unit
) {
    public QuantityMention {
        text = text == null ? "" : text.trim();
        unit = unit == null ? "" : unit.trim();
    }
}
