package com.colab.kolabshop.model;

public record CartLine(
        int cartId,
        String orderId,
        String itemId,
        String itemName,
        String catno,
        String model,
        String description,
        String unit,
        int quantity,
        int price,
        String status
) {
}
