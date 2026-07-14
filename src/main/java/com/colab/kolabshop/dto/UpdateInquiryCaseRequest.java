package com.colab.kolabshop.dto;

import jakarta.validation.constraints.Size;

public record UpdateInquiryCaseRequest(
        String status,
        @Size(max = 2000)
        String operatorNote,
        @Size(max = 4000)
        String customerMessage
) {
}
