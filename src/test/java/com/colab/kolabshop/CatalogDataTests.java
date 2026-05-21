package com.colab.kolabshop;

import com.colab.kolabshop.dto.ProductHit;
import com.colab.kolabshop.model.CartLine;
import com.colab.kolabshop.model.KnowledgeBase;
import com.colab.kolabshop.service.KnowledgeBaseService;
import com.colab.kolabshop.service.ProductSearchService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class CatalogDataTests {
    @Autowired
    private KnowledgeBaseService knowledgeBaseService;

    @Autowired
    private ProductSearchService productSearchService;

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
        assertThat(hits.getFirst().matchedOptions())
                .anyMatch(option -> "AAQ04091".equals(option.model()) || "T23-181-471".equals(option.catno()));
    }

    @Test
    void findsNaturalLanguageConicalTubeQuery() {
        List<ProductHit> hits = productSearchService.search("50ml 코니칼튜브 견적 재고", 5);
        assertThat(hits).isNotEmpty();
        assertThat(hits.getFirst().score()).isGreaterThan(0);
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
