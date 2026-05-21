package com.colab.kolabshop.dto;

import java.util.List;

public record OperatorBrief(
        String summary,
        List<String> nextActions,
        List<String> riskFlags
) {
    public OperatorBrief {
        summary = summary == null ? "" : summary.trim();
        nextActions = nextActions == null ? List.of() : List.copyOf(nextActions);
        riskFlags = riskFlags == null ? List.of() : List.copyOf(riskFlags);
    }
}
