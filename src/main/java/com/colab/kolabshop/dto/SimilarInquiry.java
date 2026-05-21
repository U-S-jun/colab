package com.colab.kolabshop.dto;

public record SimilarInquiry(
        String source,
        String text,
        double score
) {
    public SimilarInquiry {
        source = source == null ? "" : source.trim();
        text = text == null ? "" : text.trim();
        score = Math.round(Math.max(0.0, score) * 100.0) / 100.0;
    }
}
