package com.colab.kolabshop.model;

public record VectorSearchHit(
        String chunkId,
        double similarity
) {
    public VectorSearchHit {
        chunkId = chunkId == null ? "" : chunkId.trim();
        similarity = Math.round(similarity * 1000.0) / 1000.0;
    }
}
