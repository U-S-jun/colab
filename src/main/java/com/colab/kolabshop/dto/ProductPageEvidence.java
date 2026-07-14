package com.colab.kolabshop.dto;

import java.util.List;

public record ProductPageEvidence(
        String itemId,
        String url,
        String fetchStatus,
        int httpStatus,
        String title,
        String metaDescription,
        String bodyText,
        List<String> externalLinks,
        String errorMessage
) {
    public ProductPageEvidence {
        itemId = itemId == null ? "" : itemId.trim();
        url = url == null ? "" : url.trim();
        fetchStatus = fetchStatus == null || fetchStatus.isBlank() ? "unknown" : fetchStatus.trim();
        title = title == null ? "" : title.trim();
        metaDescription = metaDescription == null ? "" : metaDescription.trim();
        bodyText = bodyText == null ? "" : bodyText.trim();
        externalLinks = externalLinks == null
                ? List.of()
                : externalLinks.stream()
                .map(link -> link == null ? "" : link.trim())
                .filter(link -> !link.isBlank())
                .distinct()
                .toList();
        errorMessage = errorMessage == null ? "" : errorMessage.trim();
    }

    public boolean fetched() {
        return "fetched".equals(fetchStatus);
    }
}
