package com.colab.kolabshop.dto;

public record LlmStatusResponse(
        String provider,
        boolean configured,
        boolean httpConfigured,
        boolean codexRuntimeEnabled,
        boolean codexLoggedIn,
        boolean codexLoginActive,
        String codexStatus,
        String loginOutput
) {
}
