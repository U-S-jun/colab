package com.colab.kolabshop;

import com.colab.kolabshop.dto.AnalyzeInquiryRequest;
import com.colab.kolabshop.dto.InquiryAnalysisResponse;
import com.colab.kolabshop.service.InquiryAnalysisService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "kolab.hermes.enabled=false",
        "kolab.web.page-fetch-enabled=false"
})
@AutoConfigureMockMvc
class InquiryAnalysisTests {
    @Autowired
    private InquiryAnalysisService inquiryAnalysisService;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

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
        assertThat(response.operatorTasks())
                .extracting("category")
                .contains("stock_check", "delivery_check", "quote");
        assertThat(response.quoteLineItems()).isNotEmpty();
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
    void splitsMultiItemInquiryIntoLineItemAnalyses() {
        InquiryAnalysisResponse response = inquiryAnalysisService.analyze(new AnalyzeInquiryRequest(
                """
                        제품 번호 : 1472453155
                        제품 내용 : [견적문의] Cellulose Acetate Syringe Filter, Sterile
                        제품 수량 : 6
                        =====================================================
                        제품 번호 : 1476180819
                        제품 내용 : [견적문의] AAQ04091 Microbore Tubing
                        제품 수량 : 10
                        """,
                5
        ));

        assertThat(response.lineItems()).hasSize(2);
        assertThat(response.assistWarnings())
                .contains("문의에서 여러 품목이 감지되어 품목별 후보와 확인 항목을 별도로 제시했습니다.");
        assertThat(response.lineItems().getFirst().label()).isEqualTo("품목 1");
        assertThat(response.lineItems().getFirst().productHits()).isNotEmpty();
        assertThat(response.quoteLineItems()).hasSize(2);
        assertThat(response.operatorTasks())
                .extracting("category")
                .contains("line_items");
    }

    @Test
    void createsSampleMoqTasksAndBuyerQuestions() {
        InquiryAnalysisResponse response = inquiryAnalysisService.analyze(new AnalyzeInquiryRequest(
                "Octadecane, Hexadecane 샘플 제공 가능 여부와 MOQ, 최소 구매 포장단위 확인 부탁드립니다.",
                5
        ));

        assertThat(response.structuredInquiry().intents()).contains("sample_moq");
        assertThat(response.missingInfo()).contains("희망 샘플 수량 또는 목표 구매 수량");
        assertThat(response.followUpQuestions())
                .contains("샘플/MOQ 확인을 위해 희망 샘플 수량 또는 목표 구매 수량을 알려주실 수 있을까요?");
        assertThat(response.operatorTasks())
                .extracting("category")
                .contains("sample_moq", "missing_info");
        assertThat(response.blockedAutoAnswers()).contains("샘플 제공 가능 여부와 MOQ 조건 확정");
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
                .andExpect(jsonPath("$.operator_brief.next_actions").isArray())
                .andExpect(jsonPath("$.operator_tasks").isArray())
                .andExpect(jsonPath("$.quote_line_items").isArray());
    }

    @Test
    void storesAndUpdatesInquiryCases() throws Exception {
        String createdJson = mockMvc.perform(post("/api/inquiries")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "message": "AAQ04091 10개 견적서와 재고 납기 확인 부탁드립니다",
                                  "limit": 3
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.status").exists())
                .andExpect(jsonPath("$.analysis.product_hits").isArray())
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode created = objectMapper.readTree(createdJson);
        long id = created.get("id").asLong();

        mockMvc.perform(get("/api/inquiries"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        mockMvc.perform(patch("/api/inquiries/{id}", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "status": "quoting",
                                  "operator_note": "공급사 재고 확인 후 견적 작성"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("quoting"))
                .andExpect(jsonPath("$.operator_note").value("공급사 재고 확인 후 견적 작성"));
    }

    @Test
    void createsAvailabilityCheckWhenHermesIsNotConfigured() throws Exception {
        String createdJson = mockMvc.perform(post("/api/availability-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "item_id": "1476180819",
                                  "product_name": "Microbore Tubing, Tygon",
                                  "model": "AAQ04091",
                                  "cat_no": "T23-181-471",
                                  "quantity": 10,
                                  "supplier_name": "(주)엘케이랩코리아"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.status").value("needs_review"))
                .andExpect(jsonPath("$.supplier_id").value("lklab"))
                .andExpect(jsonPath("$.search_keyword").value("AAQ04091"))
                .andExpect(jsonPath("$.warnings").isArray())
                .andReturn()
                .getResponse()
                .getContentAsString();

        long id = objectMapper.readTree(createdJson).get("id").asLong();
        mockMvc.perform(get("/api/availability-checks/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));
    }

    @Test
    void createsAvailabilityCheckForNavimroSupplier() throws Exception {
        mockMvc.perform(post("/api/availability-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "item_id": "K01395440",
                                  "product_name": "수정테이프 (WH-605/WH-605R)",
                                  "model": "WH-605",
                                  "cat_no": "K01395440",
                                  "quantity": 1
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("needs_review"))
                .andExpect(jsonPath("$.supplier_id").value("navimro"))
                .andExpect(jsonPath("$.search_keyword").value("WH-605"))
                .andExpect(jsonPath("$.warnings").isArray());
    }

    @Test
    void enrichesAvailabilityCheckRequestFromSampleProductWhenOnlyItemIdIsProvided() throws Exception {
        mockMvc.perform(post("/api/availability-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "item_id": "1476180819",
                                  "quantity": 1
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("needs_review"))
                .andExpect(jsonPath("$.supplier_id").value("lklab"))
                .andExpect(jsonPath("$.product_name").isNotEmpty())
                .andExpect(jsonPath("$.model").isNotEmpty())
                .andExpect(jsonPath("$.cat_no").isNotEmpty())
                .andExpect(jsonPath("$.search_keyword").isNotEmpty())
                .andExpect(jsonPath("$.search_keyword").value(not("1476180819")))
                .andExpect(jsonPath("$.warnings").isArray())
                .andExpect(jsonPath("$.warnings").value(hasItem(containsString("샘플 데이터의 대표 옵션"))));
    }

    @Test
    void keepsUnverifiedMerckSupplierForManualReview() throws Exception {
        mockMvc.perform(post("/api/availability-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "item_id": "1.09974",
                                  "product_name": "Hydrochloric acid solution for 1000 ml, c(HCl) = 0.01 mol/l (0.01 N) Titrisol®",
                                  "model": "1.09974",
                                  "cat_no": "1099740001",
                                  "quantity": 1
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("needs_review"))
                .andExpect(jsonPath("$.supplier_id").value("merck"))
                .andExpect(jsonPath("$.supplier_name").value("Merck / Sigma-Aldrich"))
                .andExpect(jsonPath("$.warnings[0]").value(containsString("샘플 데이터")))
                .andExpect(jsonPath("$.warnings[1]").value(containsString("안정 조회가 검증되지 않아")));
    }

    @Test
    void createsUnprofiledSupplierDiscoveryCheck() throws Exception {
        mockMvc.perform(post("/api/availability-checks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "item_id": "1471400911",
                                  "product_name": "PE Handle Beaker, 10L / 10LPE핸들비이커",
                                  "model": "301204",
                                  "cat_no": "B05-173-201",
                                  "quantity": 1
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("needs_review"))
                .andExpect(jsonPath("$.supplier_id").value("unprofiled"))
                .andExpect(jsonPath("$.supplier_name").value(containsString("Universal")))
                .andExpect(jsonPath("$.warnings[1]").value(containsString("Hermes 탐색 조회")))
                .andExpect(jsonPath("$.warnings[2]").value(containsString("미등록 공급사 탐색 결과")));
    }

    @Test
    void previewsBuyerQuoteRequest() throws Exception {
        mockMvc.perform(post("/api/buyer/quote-requests/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "message": "Perchloric acid 0.01 M HClO4 상품코드 50439 견적서 요청드립니다. 재고와 납기도 확인 부탁드립니다.",
                                  "email": "buyer@example.com",
                                  "quote_required": true,
                                  "stock_check_required": true,
                                  "delivery_check_required": true,
                                  "limit": 3
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requested_outputs").isArray())
                .andExpect(jsonPath("$.requested_outputs[0]").value("견적서"))
                .andExpect(jsonPath("$.analysis.product_hits").isArray())
                .andExpect(jsonPath("$.analysis.operator_tasks").isArray())
                .andExpect(jsonPath("$.analysis.quote_line_items").isArray())
                .andExpect(jsonPath("$.operator_handoff").isArray());
    }

    @Test
    void previewsSalesRecommendationsFromNaturalLanguageNeed() throws Exception {
        mockMvc.perform(post("/api/recommendations/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "message": "세포 배양 실험에 사용할 50ml 코니칼 튜브를 찾고 있습니다. 비슷한 상품 추천해주세요.",
                                  "limit": 3
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendation_id").isNotEmpty())
                .andExpect(jsonPath("$.query").value(containsString("코니칼 튜브")))
                .andExpect(jsonPath("$.query_summary").isNotEmpty())
                .andExpect(jsonPath("$.recommendable").value(true))
                .andExpect(jsonPath("$.candidates").isArray())
                .andExpect(jsonPath("$.candidates[0].item_id").isNotEmpty())
                .andExpect(jsonPath("$.candidates[0].evidence[0].doc_id").isNotEmpty())
                .andExpect(jsonPath("$.candidates[0].evidence[0].chunk_id").isNotEmpty())
                .andExpect(jsonPath("$.candidates[0].evidence[0].chunk_type").isNotEmpty())
                .andExpect(jsonPath("$.candidates[0].evidence[0].embedding_model").value("local-hash-token-v1"))
                .andExpect(jsonPath("$.candidates[0].evidence[0].vector_store").value("jdbc-h2-vector"))
                .andExpect(jsonPath("$.candidates[0].actions").isArray())
                .andExpect(jsonPath("$.candidates[0].reasons").isArray())
                .andExpect(jsonPath("$.candidates[0].matched_specs").isArray())
                .andExpect(jsonPath("$.candidates[0].search_score").doesNotExist())
                .andExpect(jsonPath("$.candidates[0].name")
                        .value(anyOf(
                                containsString("Conical"),
                                containsString("코니칼"),
                                containsString("Centrifuge"),
                                containsString("원심")
                        )))
                .andExpect(jsonPath("$.scenario").exists())
                .andExpect(jsonPath("$.structured_inquiry.intents").isArray())
                .andExpect(jsonPath("$.recommendations").isArray())
                .andExpect(jsonPath("$.recommendations[0].item_id").isNotEmpty())
                .andExpect(jsonPath("$.recommendations[0].recommendation_reasons").isArray())
                .andExpect(jsonPath("$.recommendations[0].cautions").isArray())
                .andExpect(jsonPath("$.next_actions").isArray());
    }

    @Test
    void recordsRecommendationEventsAndOperatorFeedback() throws Exception {
        String previewJson = mockMvc.perform(post("/api/recommendations/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "message": "클린룸에서 쓸 내화학 니트릴 장갑 중형을 찾고 있습니다.",
                                  "limit": 3
                                }
                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendation_id").isNotEmpty())
                .andExpect(jsonPath("$.candidates[0].item_id").isNotEmpty())
                .andExpect(jsonPath("$.candidates[0].name")
                        .value(anyOf(containsString("Nitrile"), containsString("니트릴"))))
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode preview = objectMapper.readTree(previewJson);
        String recommendationId = preview.path("recommendation_id").asText();
        String itemId = preview.path("candidates").get(0).path("item_id").asText();
        String optionId = preview.path("candidates").get(0).path("option_id").asText();

        mockMvc.perform(get("/api/recommendations/{recommendationId}/events", recommendationId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].event_type").value("preview"))
                .andExpect(jsonPath("$[0].metadata.candidate_item_ids").isArray())
                .andExpect(jsonPath("$[0].metadata.evidence_doc_ids").isArray());

        mockMvc.perform(post("/api/recommendations/{recommendationId}/events", recommendationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "event_type": "click",
                                  "customer_action": "click",
                                  "candidate_item_id": "%s",
                                  "candidate_option_id": "%s",
                                  "note": "고객이 후보 카드를 요청문에 반영"
                                }
                                """.formatted(itemId, optionId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.event_type").value("click"))
                .andExpect(jsonPath("$.candidate_item_id").value(itemId));

        mockMvc.perform(patch("/api/recommendations/{recommendationId}/operator-feedback", recommendationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "candidate_item_id": "%s",
                                  "candidate_option_id": "%s",
                                  "operator_decision": "approved",
                                  "note": "클린룸/내화학/중형 조건에 맞는 후보로 승인"
                                }
                                """.formatted(itemId, optionId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.event_type").value("operator_feedback"))
                .andExpect(jsonPath("$.operator_decision").value("approved"));

        mockMvc.perform(get("/api/recommendations/{recommendationId}/events", recommendationId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].event_type").value("preview"))
                .andExpect(jsonPath("$[1].event_type").value("click"))
                .andExpect(jsonPath("$[2].event_type").value("operator_feedback"));
    }

    @Test
    void submitsBuyerQuoteRequestToOperatorQueue() throws Exception {
        String createdJson = mockMvc.perform(post("/api/buyer/quote-requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "message": "https://www.bio-rad.com/ko-kr/sku/1660003EDU-pglo-bacterial-transformation-kit?ID=1660003EDU 제품 2개 구매대행 가능 여부와 세금계산서 발행 가능 여부 문의드립니다.",
                                  "customer_name": "홍길동",
                                  "organization": "한랩서비스",
                                  "email": "buyer@example.com",
                                  "purchase_agent_required": true,
                                  "tax_invoice_required": true,
                                  "limit": 3
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.operator_note").value(containsString("구매자 견적/구매 요청서 접수")))
                .andExpect(jsonPath("$.analysis.structured_inquiry.intents").isArray())
                .andReturn()
                .getResponse()
                .getContentAsString();

        long id = objectMapper.readTree(createdJson).get("id").asLong();
        mockMvc.perform(get("/api/inquiries/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));

        mockMvc.perform(get("/api/inquiries"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].selected_name").value("외부 구매대행 URL 확인"));
    }

    @Test
    void servesOperatorDesk() throws Exception {
        String html = mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("KolabShop Operator Workbench")))
                .andExpect(content().string(containsString("llmLoginButton")))
                .andExpect(content().string(containsString("saveCaseButton")))
                .andExpect(content().string(containsString("caseQueue")))
                .andExpect(content().string(containsString("operatorTasks")))
                .andExpect(content().string(containsString("quoteLineItems")))
                .andExpect(content().string(containsString("data-detail-tab=\"supplier\"")))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(html.indexOf("processingSummary")).isLessThan(html.indexOf("operatorChecklist"));
        assertThat(html.indexOf("operatorChecklist")).isLessThan(html.indexOf("customerMessage"));
        assertThat(html.indexOf("customerMessage")).isLessThan(html.indexOf("caseStatusSelect"));
        assertThat(html.indexOf("operatorTasks")).isGreaterThan(html.indexOf("detail-sidebar"));
    }

    @Test
    void servesOperatorConfirmationAssistScript() throws Exception {
        mockMvc.perform(get("/app.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("confirmCandidateButton")))
                .andExpect(content().string(containsString("renderConfirmedChecklist")))
                .andExpect(content().string(containsString("automation-checklist")))
                .andExpect(content().string(containsString("kolabshopProductUrl")))
                .andExpect(content().string(containsString("externalProductReferences")))
                .andExpect(content().string(containsString("startAvailabilityCheck")))
                .andExpect(content().string(containsString("/api/availability-checks")))
                .andExpect(content().string(containsString("lineItemStates")))
                .andExpect(content().string(containsString("lineItemPollTimers")))
                .andExpect(content().string(containsString("data-line-item-confirm")))
                .andExpect(content().string(containsString("data-line-item-availability")))
                .andExpect(content().string(containsString("customerMessageWithLineItemStatus")))
                .andExpect(content().string(containsString("https://www.rhfs.com/tubing-hose/0040.010")))
                .andExpect(content().string(containsString("https://www.sun-source.com/Product/AAQ04091-Saint-Gobain-Performance-Plastics")))
                .andExpect(content().string(containsString("https://www.navimro.com/p/")));
    }

    @Test
    void servesBuyerSearchDesk() throws Exception {
        mockMvc.perform(get("/buyer.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Kolabshop Quote Request")))
                .andExpect(content().string(containsString("buyerQuoteForm")))
                .andExpect(content().string(containsString("/recommendation.html")))
                .andExpect(content().string(containsString("submitQuoteButton")))
                .andExpect(content().string(containsString("buyerOperatorTasks")));
    }

    @Test
    void servesRecommendationDesk() throws Exception {
        mockMvc.perform(get("/recommendation.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Kolabshop RAG Recommendation")))
                .andExpect(content().string(containsString("recommendationForm")))
                .andExpect(content().string(containsString("recommendationResults")))
                .andExpect(content().string(containsString("/recommendation.js")));
    }

    @Test
    void servesRecommendationPreviewScript() throws Exception {
        mockMvc.perform(get("/recommendation.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/api/recommendations/preview")))
                .andExpect(content().string(containsString("renderRecommendations")))
                .andExpect(content().string(containsString("data-record-recommendation")));
    }

    @Test
    void exposesSupplierCoverageForSampleCatalog() throws Exception {
        mockMvc.perform(get("/api/suppliers/coverage"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_products").isNumber())
                .andExpect(jsonPath("$.automatic_products").isNumber())
                .andExpect(jsonPath("$.manual_review_products").isNumber())
                .andExpect(jsonPath("$.unprofiled_discovery_products").isNumber())
                .andExpect(jsonPath("$.unresolved_products").value(0))
                .andExpect(jsonPath("$.profiles").isArray())
                .andExpect(content().string(containsString("lklab")))
                .andExpect(content().string(containsString("navimro")))
                .andExpect(content().string(containsString("merck")))
                .andExpect(content().string(containsString("unprofiled")));
    }

    @Test
    void exposesLlmStatusEndpoint() throws Exception {
        mockMvc.perform(get("/api/llm/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").exists())
                .andExpect(jsonPath("$.configured").exists());
    }
}
