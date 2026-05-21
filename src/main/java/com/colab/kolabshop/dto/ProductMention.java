package com.colab.kolabshop.dto;

public record ProductMention(
        String text,
        String normalizedText,
        String reason
) {
    public ProductMention {
        text = text == null ? "" : text.trim();
        normalizedText = normalizedText == null ? "" : normalizedText.trim();
        reason = reason == null ? "" : reason.trim();
    }
}
