package com.colab.kolabshop.dto;

public record SpecMention(
        String text,
        String type
) {
    public SpecMention {
        text = text == null ? "" : text.trim();
        type = type == null ? "" : type.trim();
    }
}
