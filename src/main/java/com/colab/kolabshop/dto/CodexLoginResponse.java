package com.colab.kolabshop.dto;

public record CodexLoginResponse(
        boolean started,
        boolean alreadyLoggedIn,
        String message,
        String output
) {
}
