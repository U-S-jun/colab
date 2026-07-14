package com.colab.kolabshop;

import com.colab.kolabshop.dto.AnalyzeInquiryRequest;
import com.colab.kolabshop.dto.LlmAnalysisSuggestion;
import com.colab.kolabshop.dto.OptionHit;
import com.colab.kolabshop.dto.ProductHit;
import com.colab.kolabshop.dto.ProductPageEvidence;
import com.colab.kolabshop.dto.StructuredInquiry;
import com.colab.kolabshop.dto.StructuringResult;
import com.colab.kolabshop.model.KnowledgeBase;
import com.colab.kolabshop.service.HeuristicInquiryExtractor;
import com.colab.kolabshop.service.InquiryAnalysisService;
import com.colab.kolabshop.service.InquiryStructuringService;
import com.colab.kolabshop.service.KnowledgeBaseService;
import com.colab.kolabshop.service.KolabShopProductPageService;
import com.colab.kolabshop.service.LlmAssistService;
import com.colab.kolabshop.service.ProductSearchService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InquirySecondPassContextTests {
    @Test
    @SuppressWarnings("unchecked")
    void passesTopTwoCandidateProductPagesToSecondPassLlm() {
        InquiryStructuringService structuringService = mock(InquiryStructuringService.class);
        ProductSearchService productSearchService = mock(ProductSearchService.class);
        KnowledgeBaseService knowledgeBaseService = mock(KnowledgeBaseService.class);
        HeuristicInquiryExtractor heuristicExtractor = mock(HeuristicInquiryExtractor.class);
        LlmAssistService llmAssistService = mock(LlmAssistService.class);
        KolabShopProductPageService productPageService = mock(KolabShopProductPageService.class);

        StructuredInquiry structured = new StructuredInquiry(
                "AAQ04091",
                List.of("quote", "product_lookup"),
                List.of(),
                List.of("AAQ04091"),
                List.of(),
                List.of(),
                List.of(),
                List.of("견적서"),
                List.of(),
                List.of(),
                0.9,
                "llm"
        );
        ProductHit first = hit("1476180819", "Microbore Tubing");
        ProductHit second = hit("K10171461", "Second Candidate");
        List<ProductHit> hits = List.of(first, second);
        List<ProductPageEvidence> pageEvidence = List.of(
                new ProductPageEvidence(
                        "1476180819",
                        "https://www.kolabshop.com/shop/item.php?it_id=1476180819",
                        "fetched",
                        200,
                        "Microbore Tubing",
                        "AAQ04091 detail",
                        "Tygon Tubing Microbore id 0.25mm",
                        List.of("https://www.example-supplier.com/product/AAQ04091"),
                        ""
                ),
                new ProductPageEvidence(
                        "K10171461",
                        "https://www.kolabshop.com/shop/item.php?it_id=K10171461",
                        "fetched",
                        200,
                        "Second Candidate",
                        "",
                        "Second candidate page text",
                        List.of(),
                        ""
                )
        );

        when(structuringService.structure(anyString()))
                .thenReturn(new StructuringResult(structured, "llm_assisted", List.of()));
        when(productSearchService.search(anyString(), anyInt())).thenReturn(hits);
        when(knowledgeBaseService.getKnowledgeBase()).thenReturn(new KnowledgeBase(
                Map.of(),
                Map.of(),
                Map.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of()
        ));
        when(productPageService.fetchCandidatePages(hits, 2)).thenReturn(pageEvidence);
        when(productPageService.productUrl("1476180819"))
                .thenReturn("https://www.kolabshop.com/shop/item.php?it_id=1476180819");
        when(productPageService.productUrl("K10171461"))
                .thenReturn("https://www.kolabshop.com/shop/item.php?it_id=K10171461");
        when(llmAssistService.tryAnalyzeResult(any())).thenReturn(Optional.of(new LlmAnalysisSuggestion(
                "candidate",
                0.72,
                "1476180819",
                "AAQ04091",
                "후보 상품 페이지 정보까지 확인했습니다.",
                List.of("상품 상세 페이지의 규격과 고객 요청을 대조"),
                List.of(),
                List.of(),
                List.of(),
                ""
        )));

        InquiryAnalysisService service = new InquiryAnalysisService(
                structuringService,
                productSearchService,
                knowledgeBaseService,
                heuristicExtractor,
                llmAssistService,
                productPageService
        );

        service.analyze(new AnalyzeInquiryRequest("AAQ04091 견적 부탁드립니다", 5));

        verify(productPageService).fetchCandidatePages(hits, 2);
        ArgumentCaptor<Map<String, Object>> contextCaptor = ArgumentCaptor.forClass(Map.class);
        verify(llmAssistService).tryAnalyzeResult(contextCaptor.capture());
        List<Map<String, Object>> pages = (List<Map<String, Object>>) contextCaptor.getValue().get("candidate_product_pages");

        assertThat(pages).hasSize(2);
        assertThat(pages.getFirst())
                .containsEntry("item_id", "1476180819")
                .containsEntry("fetch_status", "fetched")
                .containsEntry("title", "Microbore Tubing");
        assertThat(pages.getFirst().get("body_text")).asString().contains("Tygon Tubing Microbore");
    }

    @Test
    void keepsFlaggedSecondPassCustomerDraftWithWarning() {
        InquiryStructuringService structuringService = mock(InquiryStructuringService.class);
        ProductSearchService productSearchService = mock(ProductSearchService.class);
        KnowledgeBaseService knowledgeBaseService = mock(KnowledgeBaseService.class);
        HeuristicInquiryExtractor heuristicExtractor = mock(HeuristicInquiryExtractor.class);
        LlmAssistService llmAssistService = mock(LlmAssistService.class);
        KolabShopProductPageService productPageService = mock(KolabShopProductPageService.class);

        StructuredInquiry structured = new StructuredInquiry(
                "AAQ04091",
                List.of("quote", "stock_check", "delivery_check"),
                List.of(),
                List.of("AAQ04091"),
                List.of(),
                List.of(),
                List.of(),
                List.of("견적서", "재고", "납기"),
                List.of(),
                List.of(),
                0.9,
                "llm"
        );
        ProductHit hit = hit("1476180819", "Microbore Tubing");
        List<ProductHit> hits = List.of(hit);
        String llmDraft = "문의하신 AAQ04091은 재고 보유 중이며 납기 가능합니다. 담당자가 최종 확인 후 안내드리겠습니다.";

        when(structuringService.structure(anyString()))
                .thenReturn(new StructuringResult(structured, "llm_assisted", List.of()));
        when(productSearchService.search(anyString(), anyInt())).thenReturn(hits);
        when(knowledgeBaseService.getKnowledgeBase()).thenReturn(emptyKnowledgeBase());
        when(productPageService.fetchCandidatePages(hits, 2)).thenReturn(List.of());
        when(productPageService.productUrl("1476180819"))
                .thenReturn("https://www.kolabshop.com/shop/item.php?it_id=1476180819");
        when(llmAssistService.tryAnalyzeResult(any())).thenReturn(Optional.of(new LlmAnalysisSuggestion(
                "candidate",
                0.72,
                "1476180819",
                "AAQ04091",
                "재고와 납기 확인이 필요한 문의입니다.",
                List.of("실재고와 납기 확인 후 답변"),
                List.of(),
                List.of(),
                List.of(),
                llmDraft
        )));

        InquiryAnalysisService service = new InquiryAnalysisService(
                structuringService,
                productSearchService,
                knowledgeBaseService,
                heuristicExtractor,
                llmAssistService,
                productPageService
        );

        var response = service.analyze(new AnalyzeInquiryRequest("AAQ04091 10개 견적서와 재고 납기 확인 부탁드립니다", 5));

        assertThat(response.customerMessage()).isEqualTo(llmDraft);
        assertThat(response.assistWarnings())
                .contains("2차 LLM 회신 초안에 재고/납기/견적 등 확정 표현이 포함되어 운영자 검토가 필요합니다.");
    }

    private ProductHit hit(String itemId, String name) {
        return new ProductHit(
                itemId,
                name,
                "튜브/튜빙",
                "(주)엘케이랩코리아",
                "8",
                "",
                0,
                99999,
                false,
                1,
                50.0,
                List.of("상품/옵션 식별자 부분 일치"),
                List.of(new OptionHit("T23-181-471", "AAQ04091", "Tygon Tubing", "1/EA", 371030, 9997, 41.0))
        );
    }

    private KnowledgeBase emptyKnowledgeBase() {
        return new KnowledgeBase(
                Map.of(),
                Map.of(),
                Map.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of()
        );
    }
}
