package com.colab.kolabshop.dto;

public record AvailabilityCheckRequest(
        Long inquiryId,
        String itemId,
        String productName,
        String model,
        String catNo,
        Integer quantity,
        String supplierId,
        String supplierName
) {
}
