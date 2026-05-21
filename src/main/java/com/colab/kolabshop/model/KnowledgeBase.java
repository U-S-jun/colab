package com.colab.kolabshop.model;

import java.util.List;
import java.util.Map;

public record KnowledgeBase(
        Map<String, Product> products,
        Map<String, String> categories,
        Map<String, String> manufacturers,
        List<CartLine> cartLines,
        List<OrderMemo> orderMemos,
        List<InquiryExample> inquiryExamples,
        List<String> sampleQuestions
) {
    public int productCount() {
        return products.size();
    }

    public int optionCount() {
        return products.values().stream().mapToInt(product -> product.options().size()).sum();
    }
}
