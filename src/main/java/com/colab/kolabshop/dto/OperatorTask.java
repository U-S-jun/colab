package com.colab.kolabshop.dto;

public record OperatorTask(
        String category,
        String title,
        String detail,
        String status,
        boolean automated
) {
    public OperatorTask {
        category = category == null ? "" : category.trim();
        title = title == null ? "" : title.trim();
        detail = detail == null ? "" : detail.trim();
        status = status == null ? "" : status.trim();
    }
}
