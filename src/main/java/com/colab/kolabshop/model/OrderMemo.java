package com.colab.kolabshop.model;

public record OrderMemo(
        String orderId,
        String memberId,
        String status,
        String paymentMethod,
        String memo,
        int totalPrice,
        int cartCount
) {
}
