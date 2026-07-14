package com.colab.kolabshop.service;

import com.colab.kolabshop.model.RecommendationChunk;
import com.colab.kolabshop.model.VectorSearchHit;

import java.util.List;

public interface RecommendationVectorStore {
    void upsertAll(List<RecommendationChunk> chunks, String indexVersion);

    List<VectorSearchHit> search(double[] queryEmbedding, int limit);

    int count();

    String storeType();

    String indexVersion();
}
