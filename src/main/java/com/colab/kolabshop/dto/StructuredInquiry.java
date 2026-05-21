package com.colab.kolabshop.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record StructuredInquiry(
        String query,
        List<String> intents,
        List<ProductMention> productMentions,
        List<String> productCodes,
        List<QuantityMention> quantities,
        List<SpecMention> specs,
        List<String> urls,
        List<String> requestedOutputs,
        List<String> adminRequests,
        List<String> unclearParts,
        double confidence,
        String source
) {
    public StructuredInquiry {
        query = query == null ? "" : query.trim();
        intents = safeList(intents);
        productMentions = safeList(productMentions);
        productCodes = safeList(productCodes);
        quantities = safeList(quantities);
        specs = safeList(specs);
        urls = safeList(urls);
        requestedOutputs = safeList(requestedOutputs);
        adminRequests = safeList(adminRequests);
        unclearParts = safeList(unclearParts);
        confidence = Math.max(0.0, Math.min(1.0, confidence));
        source = source == null || source.isBlank() ? "heuristic" : source.trim();
    }

    private static <T> List<T> safeList(List<T> values) {
        return values == null ? List.of() : List.copyOf(values);
    }
}
