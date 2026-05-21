package com.colab.kolabshop.model;

import java.util.Set;

public record InquiryExample(
        String source,
        String text,
        String normalizedText,
        Set<String> tokens
) {
}
