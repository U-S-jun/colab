package com.colab.kolabshop;

import com.colab.kolabshop.dto.ProductHit;
import com.colab.kolabshop.model.CartLine;
import com.colab.kolabshop.model.KnowledgeBase;
import com.colab.kolabshop.model.RecommendationChunk;
import com.colab.kolabshop.model.RecommendationDocument;
import com.colab.kolabshop.service.KnowledgeBaseService;
import com.colab.kolabshop.service.ProductSearchService;
import com.colab.kolabshop.service.RecommendationIndexingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class CatalogDataTests {
    @Autowired
    private KnowledgeBaseService knowledgeBaseService;

    @Autowired
    private ProductSearchService productSearchService;

    @Autowired
    private RecommendationIndexingService recommendationIndexingService;

    @Test
    void loadsSampleCatalogAndInquiryExamples() {
        assertThat(knowledgeBaseService.getKnowledgeBase().productCount()).isGreaterThanOrEqualTo(100);
        assertThat(knowledgeBaseService.getKnowledgeBase().optionCount()).isGreaterThanOrEqualTo(480);
        assertThat(knowledgeBaseService.getKnowledgeBase().orderMemos()).hasSize(100);
        assertThat(knowledgeBaseService.getKnowledgeBase().sampleQuestions()).hasSizeGreaterThanOrEqualTo(10);
    }

    @Test
    void sampleQuestionsAreDerivedFromKolabshopSampleData() {
        KnowledgeBase knowledgeBase = knowledgeBaseService.getKnowledgeBase();

        assertThat(knowledgeBase.sampleQuestions())
                .isNotEmpty()
                .allMatch(sample -> knowledgeBase.cartLines().stream()
                        .anyMatch(line -> containsCartLineIdentifier(sample, line)));
        assertThat(knowledgeBase.sampleQuestions())
                .noneMatch(sample -> sample.contains("bio-rad") || sample.contains("1678075830"));
        assertThat(knowledgeBase.sampleQuestions())
                .anyMatch(sample -> sample.contains("구매 진행 시 절차"))
                .anyMatch(sample -> sample.contains("제품 번호"))
                .anyMatch(sample -> sample.contains("샘플 제공 가능 여부"))
                .anyMatch(sample -> sample.contains("수업에 필요한"))
                .anyMatch(sample -> sample.contains("https://www.kolabshop.com/shop/item.php?it_id="));
    }

    @Test
    void findsOptionByKnownModelCode() {
        List<ProductHit> hits = productSearchService.search("AAQ04091", 5);
        assertThat(hits).isNotEmpty();
        assertThat(hits.getFirst().evidence())
                .anySatisfy(evidence -> {
                    assertThat(evidence.docType()).isEqualTo("option_document");
                    assertThat(evidence.matchedFields()).contains("identifier");
                });
        assertThat(hits.getFirst().matchedOptions())
                .anyMatch(option -> "AAQ04091".equals(option.model()) || "T23-181-471".equals(option.catno()));
    }

    @Test
    void findsNaturalLanguageConicalTubeQuery() {
        List<ProductHit> hits = productSearchService.search("50ml 코니칼튜브 견적 재고", 5);
        assertThat(hits).isNotEmpty();
        assertThat(hits.getFirst().score()).isGreaterThan(0);
        assertThat(hits.getFirst().evidence()).isNotEmpty();
        assertThat(hits.getFirst().evidence())
                .anySatisfy(evidence -> {
                    assertThat(evidence.chunkId()).isNotBlank();
                    assertThat(evidence.embeddingModel()).isEqualTo(recommendationIndexingService.embeddingModel());
                    assertThat(evidence.vectorStore()).isEqualTo("jdbc-h2-vector");
                    assertThat(evidence.matchedFields()).contains("vector_embedding", "vector_database");
                });
        assertThat(hits.getFirst().name()).containsAnyOf("Conical", "코니칼", "Centrifuge", "원심");
        assertThat(hits.getFirst().name().toLowerCase()).contains("tube");
        assertThat(hits.getFirst().name().toLowerCase()).doesNotContain("rack");
    }

    @Test
    void buildsOptionLevelRecommendationDocumentsFromSampleCatalog() {
        KnowledgeBase knowledgeBase = knowledgeBaseService.getKnowledgeBase();
        List<RecommendationDocument> optionDocuments = recommendationIndexingService.optionDocuments();
        List<RecommendationChunk> chunks = recommendationIndexingService.chunks();
        long activeOptionCount = knowledgeBase.products().values().stream()
                .flatMap(product -> product.options().stream())
                .filter(option -> option.active())
                .count();

        assertThat(optionDocuments.size()).isPositive();
        assertThat(optionDocuments.size()).isLessThanOrEqualTo((int) activeOptionCount);
        assertThat(optionDocuments.stream().map(RecommendationDocument::docId))
                .doesNotHaveDuplicates();
        assertThat(optionDocuments)
                .allSatisfy(document -> {
                    assertThat(document.docId()).startsWith("option:");
                    assertThat(document.docType()).isEqualTo("option_document");
                    assertThat(document.itemId()).isNotBlank();
                    assertThat(document.contentHash()).isNotBlank();
                    assertThat(Arrays.asList(document.sourceType().split("\\+")))
                            .isNotEmpty()
                            .allMatch(sourceType -> sourceType.equals("kolab_sample_sql")
                                    || sourceType.equals("kolabshop_partial_crawl"));
                });
        assertThat(optionDocuments.stream().map(RecommendationDocument::sourceType))
                .anyMatch(sourceType -> sourceType.contains("kolab_sample_sql"));
        assertThat(recommendationIndexingService.documents())
                .anySatisfy(document -> {
                    assertThat(document.docType()).isEqualTo("product_document");
                    assertThat(document.itemId()).isNotBlank();
                });
        assertThat(chunks.size()).isGreaterThan(optionDocuments.size());
        assertThat(chunks.stream().map(RecommendationChunk::chunkId))
                .doesNotHaveDuplicates();
        assertThat(chunks)
                .allSatisfy(chunk -> {
                    assertThat(chunk.docId()).isNotBlank();
                    assertThat(chunk.itemId()).isNotBlank();
                    assertThat(chunk.chunkType()).isNotBlank();
                    assertThat(chunk.contentHash()).isNotBlank();
                    assertThat(chunk.embeddingModel()).isEqualTo(recommendationIndexingService.embeddingModel());
                    assertThat(chunk.embeddingDimension()).isEqualTo(recommendationIndexingService.embeddingDimensions());
                    assertThat(chunk.embedding()).hasSize(recommendationIndexingService.embeddingDimensions());
                    assertThat(chunk.embedded()).isTrue();
                });
        assertThat(chunks.stream().map(RecommendationChunk::chunkType))
                .contains("option_identity", "option_specs", "product_context");
        assertThat(recommendationIndexingService.chunksForDocument(optionDocuments.getFirst().docId()))
                .isNotEmpty()
                .allSatisfy(chunk -> assertThat(chunk.docId()).isEqualTo(optionDocuments.getFirst().docId()));
        assertThat(recommendationIndexingService.vectorStoreType()).isEqualTo("jdbc-h2-vector");
        assertThat(recommendationIndexingService.vectorRecordCount()).isEqualTo(chunks.size());
        assertThat(recommendationIndexingService.indexVersion()).isNotBlank();
        assertThat(recommendationIndexingService.reindexVectorStore()).isEqualTo(chunks.size());
        assertThat(recommendationIndexingService.chunkMaxChars()).isGreaterThanOrEqualTo(240);
    }

    private static boolean containsCartLineIdentifier(String sample, CartLine line) {
        return containsNonBlank(sample, line.model())
                || containsNonBlank(sample, line.catno())
                || containsNonBlank(sample, line.itemId());
    }

    private static boolean containsNonBlank(String sample, String value) {
        return value != null && !value.isBlank() && sample.contains(value);
    }
}
