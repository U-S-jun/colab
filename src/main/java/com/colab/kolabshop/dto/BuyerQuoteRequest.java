package com.colab.kolabshop.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record BuyerQuoteRequest(
        @NotBlank
        @Size(max = 4000)
        String message,
        @Size(max = 80)
        String customerName,
        @Size(max = 120)
        String organization,
        @Email
        @Size(max = 160)
        String email,
        @Size(max = 40)
        String phone,
        Boolean quoteRequired,
        Boolean stockCheckRequired,
        Boolean deliveryCheckRequired,
        Boolean taxInvoiceRequired,
        Boolean purchaseAgentRequired,
        Boolean sampleMoqRequired,
        Integer limit
) {
    public int effectiveLimit() {
        if (limit == null || limit <= 0) {
            return 5;
        }
        return Math.min(limit, 10);
    }
}
