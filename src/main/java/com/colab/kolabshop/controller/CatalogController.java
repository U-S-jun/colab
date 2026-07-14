package com.colab.kolabshop.controller;

import com.colab.kolabshop.dto.ProductHit;
import com.colab.kolabshop.model.KnowledgeBase;
import com.colab.kolabshop.service.KnowledgeBaseService;
import com.colab.kolabshop.service.ProductSearchService;
import com.colab.kolabshop.service.RecommendationIndexingService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class CatalogController {
    private final KnowledgeBaseService knowledgeBaseService;
    private final ProductSearchService productSearchService;
    private final RecommendationIndexingService recommendationIndexingService;

    public CatalogController(
            KnowledgeBaseService knowledgeBaseService,
            ProductSearchService productSearchService,
            RecommendationIndexingService recommendationIndexingService
    ) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.productSearchService = productSearchService;
        this.recommendationIndexingService = recommendationIndexingService;
    }

    @GetMapping("/api/meta")
    public Map<String, Object> meta() {
        KnowledgeBase knowledgeBase = knowledgeBaseService.getKnowledgeBase();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("product_count", knowledgeBase.productCount());
        response.put("option_count", knowledgeBase.optionCount());
        response.put("cart_line_count", knowledgeBase.cartLines().size());
        response.put("order_count", knowledgeBase.orderMemos().size());
        response.put("inquiry_example_count", knowledgeBase.inquiryExamples().size());
        response.put("recommendation_document_count", recommendationIndexingService.documents().size());
        response.put("recommendation_chunk_count", recommendationIndexingService.chunkCount());
        response.put("embedding_model", recommendationIndexingService.embeddingModel());
        response.put("embedding_dimension", recommendationIndexingService.embeddingDimensions());
        response.put("chunk_max_chars", recommendationIndexingService.chunkMaxChars());
        response.put("chunk_overlap_chars", recommendationIndexingService.chunkOverlapChars());
        response.put("vector_store", recommendationIndexingService.vectorStoreType());
        response.put("vector_record_count", recommendationIndexingService.vectorRecordCount());
        response.put("vector_index_version", recommendationIndexingService.indexVersion());
        response.put("sample_questions", knowledgeBase.sampleQuestions().stream().limit(10).toList());
        return response;
    }

    @GetMapping("/api/search")
    public List<ProductHit> search(
            @RequestParam String q,
            @RequestParam(defaultValue = "5") int limit
    ) {
        return productSearchService.search(q, limit);
    }
}
