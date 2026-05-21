package com.colab.kolabshop;

import com.colab.kolabshop.dto.AnalyzeInquiryRequest;
import com.colab.kolabshop.dto.InquiryAnalysisResponse;
import com.colab.kolabshop.service.InquiryAnalysisService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class InquiryAnalysisTests {
    @Autowired
    private InquiryAnalysisService inquiryAnalysisService;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void analyzesKnownCodeCommercialInquiry() {
        InquiryAnalysisResponse response = inquiryAnalysisService.analyze(new AnalyzeInquiryRequest(
                "AAQ04091 10개 견적서와 재고 납기 확인 부탁드립니다",
                5
        ));

        assertThat(response.assistMode()).isEqualTo("heuristic_fallback");
        assertThat(response.structuredInquiry().intents())
                .contains("quote", "stock_check", "delivery_check", "product_lookup");
        assertThat(response.structuredInquiry().quantities())
                .anyMatch(quantity -> Integer.valueOf(10).equals(quantity.amount()));
        assertThat(response.productHits()).isNotEmpty();
        assertThat(response.matchDecision().status()).isIn("exact_match", "candidate");
        assertThat(response.requiresOperatorReview()).isTrue();
        assertThat(response.blockedAutoAnswers())
                .contains("실시간 재고 수량 확정", "확정 납기 또는 출고일", "최종 견적 금액");
    }

    @Test
    void asksForMissingPurchaseAgentDetails() {
        InquiryAnalysisResponse response = inquiryAnalysisService.analyze(new AnalyzeInquiryRequest(
                "구매대행 가능한가요? 세금계산서도 가능한가요?",
                5
        ));

        assertThat(response.structuredInquiry().intents()).contains("purchase_agent", "tax_invoice");
        assertThat(response.missingInfo())
                .contains("제품명, 모델명, Cat.No 또는 구매 링크", "구매대행 대상 URL 또는 제조사/모델 정보", "세금계산서 발행 정보");
        assertThat(response.followUpQuestions()).isNotEmpty();
        assertThat(response.requiresOperatorReview()).isTrue();
    }

    @Test
    void exposesAnalyzeEndpoint() throws Exception {
        mockMvc.perform(post("/api/analyze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "message": "50ml 코니칼튜브 2박스 견적 재고 확인",
                                  "limit": 3
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.structured_inquiry.intents").isArray())
                .andExpect(jsonPath("$.product_hits").isArray())
                .andExpect(jsonPath("$.operator_brief.next_actions").isArray());
    }

    @Test
    void servesOperatorDesk() throws Exception {
        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Kolabshop Inquiry Desk")))
                .andExpect(content().string(containsString("llmLoginButton")));
    }

    @Test
    void servesBuyerSearchDesk() throws Exception {
        mockMvc.perform(get("/buyer.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Kolabshop Buyer Search")))
                .andExpect(content().string(containsString("buyerSearchForm")))
                .andExpect(content().string(containsString("buyerResults")));
    }

    @Test
    void exposesLlmStatusEndpoint() throws Exception {
        mockMvc.perform(get("/api/llm/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").exists())
                .andExpect(jsonPath("$.configured").exists());
    }
}
