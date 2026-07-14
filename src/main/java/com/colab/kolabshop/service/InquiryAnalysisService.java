package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.AnalyzeInquiryRequest;
import com.colab.kolabshop.dto.InquiryAnalysisResponse;
import com.colab.kolabshop.dto.InquiryLineItemAnalysis;
import com.colab.kolabshop.dto.LlmAnalysisSuggestion;
import com.colab.kolabshop.dto.MatchDecision;
import com.colab.kolabshop.dto.OptionHit;
import com.colab.kolabshop.dto.OperatorBrief;
import com.colab.kolabshop.dto.OperatorTask;
import com.colab.kolabshop.dto.ProductHit;
import com.colab.kolabshop.dto.ProductPageEvidence;
import com.colab.kolabshop.dto.QuantityMention;
import com.colab.kolabshop.dto.QuoteLineItem;
import com.colab.kolabshop.dto.SimilarInquiry;
import com.colab.kolabshop.dto.StructuredInquiry;
import com.colab.kolabshop.dto.StructuringResult;
import com.colab.kolabshop.model.InquiryExample;
import com.colab.kolabshop.util.TextNormalizer;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class InquiryAnalysisService {
    private static final Pattern NUMBERED_ITEM_PATTERN = Pattern.compile(
            "(?m)^\\s*(?:\\d+[.)]|[-*])\\s+(.+\\S)\\s*$"
    );
    private static final Set<String> OPERATOR_INTENTS = Set.of(
            "quote", "stock_check", "delivery_check", "tax_invoice", "purchase_agent", "sample_moq", "order_support"
    );
    private static final Set<String> MATCH_STATUSES = Set.of(
            "exact_match", "candidate", "ambiguous", "low_confidence", "no_match"
    );
    private static final List<String> FORBIDDEN_CUSTOMER_COMMITMENTS = List.of(
            "재고있", "재고보유", "납기가능", "납기확정", "출고가능", "출고확정",
            "견적금액", "최종견적", "세금계산서발행가능", "구매대행가능", "확정되었습니다"
    );

    private final InquiryStructuringService structuringService;
    private final ProductSearchService productSearchService;
    private final KnowledgeBaseService knowledgeBaseService;
    private final HeuristicInquiryExtractor heuristicExtractor;
    private final LlmAssistService llmAssistService;
    private final KolabShopProductPageService productPageService;

    public InquiryAnalysisService(
            InquiryStructuringService structuringService,
            ProductSearchService productSearchService,
            KnowledgeBaseService knowledgeBaseService,
            HeuristicInquiryExtractor heuristicExtractor,
            LlmAssistService llmAssistService,
            KolabShopProductPageService productPageService
    ) {
        this.structuringService = structuringService;
        this.productSearchService = productSearchService;
        this.knowledgeBaseService = knowledgeBaseService;
        this.heuristicExtractor = heuristicExtractor;
        this.llmAssistService = llmAssistService;
        this.productPageService = productPageService;
    }

    public InquiryAnalysisResponse analyze(AnalyzeInquiryRequest request) {
        StructuringResult structuringResult = structuringService.structure(request.message());
        StructuredInquiry structured = structuringResult.structuredInquiry();
        List<ProductHit> hits = productSearchService.search(searchQuery(structured), request.effectiveLimit());
        MatchDecision matchDecision = decideMatch(structured, hits);
        List<String> missingInfo = missingInfo(request.message(), structured, matchDecision, hits);
        List<String> followUpQuestions = followUpQuestions(missingInfo, matchDecision);
        List<String> blockedAutoAnswers = blockedAutoAnswers(structured, matchDecision);
        List<SimilarInquiry> similarInquiries = similarInquiries(request.message());
        List<InquiryLineItemAnalysis> lineItems = lineItemAnalyses(request.message(), request.effectiveLimit());
        missingInfo = mergeLineItemMissingInfo(missingInfo, lineItems);
        followUpQuestions = followUpQuestions(missingInfo, matchDecision);
        OperatorBrief brief = operatorBrief(structured, matchDecision, missingInfo, hits, structuringResult);
        String customerMessage = customerMessage(structured, matchDecision, missingInfo);
        List<String> assistWarnings = new ArrayList<>(structuringResult.warnings());
        if (!lineItems.isEmpty()) {
            assistWarnings.add("문의에서 여러 품목이 감지되어 품목별 후보와 확인 항목을 별도로 제시했습니다.");
        }
        String assistMode = structuringResult.assistMode();

        if ("llm_assisted".equals(structuringResult.assistMode())) {
            List<ProductPageEvidence> pageEvidence = productPageService.fetchCandidatePages(hits, 2);
            long fetchedPageCount = pageEvidence.stream().filter(ProductPageEvidence::fetched).count();
            if (!pageEvidence.isEmpty() && fetchedPageCount == 0) {
                assistWarnings.add("코랩샵 후보 상품 페이지 정보를 가져오지 못해 로컬 카탈로그 정보 중심으로 2차 분석했습니다.");
            } else if (!pageEvidence.isEmpty() && fetchedPageCount < pageEvidence.size()) {
                assistWarnings.add("일부 코랩샵 후보 상품 페이지 정보를 가져오지 못했습니다.");
            }
            Map<String, Object> context = secondPassContext(
                    request.message(),
                    structured,
                    hits,
                    pageEvidence,
                    matchDecision,
                    missingInfo,
                    followUpQuestions,
                    blockedAutoAnswers,
                    brief,
                    customerMessage,
                    similarInquiries,
                    lineItems
            );
            var secondPass = llmAssistService.tryAnalyzeResult(context);
            if (secondPass.isPresent()) {
                SecondPassResult enhanced = applySecondPass(
                        secondPass.get(),
                        matchDecision,
                        missingInfo,
                        followUpQuestions,
                        brief,
                        customerMessage,
                        hits
                );
                matchDecision = enhanced.matchDecision();
                missingInfo = enhanced.missingInfo();
                followUpQuestions = enhanced.followUpQuestions();
                brief = enhanced.operatorBrief();
                customerMessage = enhanced.customerMessage();
                assistWarnings.addAll(enhanced.warnings());
                assistMode = "llm_enhanced";
            } else {
                assistWarnings.add("2차 LLM 분석 호출이 실패해 규칙 기반 결과를 유지했습니다.");
            }
        }

        boolean requiresOperatorReview = requiresOperatorReview(structured, matchDecision, missingInfo);
        List<OperatorTask> operatorTasks = operatorTasks(structured, matchDecision, missingInfo, hits, lineItems);
        List<QuoteLineItem> quoteLineItems = quoteLineItems(request.message(), structured, matchDecision, missingInfo, followUpQuestions, lineItems);

        return new InquiryAnalysisResponse(
                request.message(),
                assistMode,
                List.copyOf(assistWarnings),
                structured,
                hits,
                matchDecision,
                missingInfo,
                followUpQuestions,
                requiresOperatorReview,
                blockedAutoAnswers,
                brief,
                customerMessage,
                similarInquiries,
                lineItems,
                operatorTasks,
                quoteLineItems
        );
    }

    private Map<String, Object> secondPassContext(
            String message,
            StructuredInquiry structured,
            List<ProductHit> hits,
            List<ProductPageEvidence> pageEvidence,
            MatchDecision matchDecision,
            List<String> missingInfo,
            List<String> followUpQuestions,
            List<String> blockedAutoAnswers,
            OperatorBrief brief,
            String customerMessage,
            List<SimilarInquiry> similarInquiries,
            List<InquiryLineItemAnalysis> lineItems
    ) {
        Map<String, Object> ruleResult = new LinkedHashMap<>();
        ruleResult.put("match_decision", matchDecision);
        ruleResult.put("missing_info", missingInfo);
        ruleResult.put("follow_up_questions", followUpQuestions);
        ruleResult.put("blocked_auto_answers", blockedAutoAnswers);
        ruleResult.put("operator_brief", brief);
        ruleResult.put("customer_message", customerMessage);

        Map<String, Object> context = new LinkedHashMap<>();
        context.put("original_message", message);
        context.put("structured_inquiry", structured);
        context.put("candidate_products", hits.stream().limit(5).map(this::productContext).toList());
        context.put("candidate_product_pages", pageEvidence.stream().map(this::productPageContext).toList());
        context.put("rule_result", ruleResult);
        context.put("similar_inquiries", similarInquiries);
        context.put("line_item_analyses", lineItems.stream().map(this::lineItemContext).toList());
        return context;
    }

    private Map<String, Object> productContext(ProductHit hit) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("item_id", hit.itemId());
        context.put("product_page_url", productPageService.productUrl(hit.itemId()));
        context.put("name", hit.name());
        context.put("category", hit.category());
        context.put("maker", hit.maker());
        context.put("model", hit.model());
        context.put("price", hit.price());
        context.put("stock_qty", hit.stockQty());
        context.put("sold_out", hit.soldOut());
        context.put("score", hit.score());
        context.put("matched_reasons", hit.matchedReasons());
        context.put("matched_options", hit.matchedOptions().stream().limit(3).map(this::optionContext).toList());
        return context;
    }

    private Map<String, Object> productPageContext(ProductPageEvidence evidence) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("item_id", evidence.itemId());
        context.put("url", evidence.url());
        context.put("fetch_status", evidence.fetchStatus());
        context.put("http_status", evidence.httpStatus());
        context.put("title", evidence.title());
        context.put("meta_description", evidence.metaDescription());
        context.put("body_text", evidence.bodyText());
        if (!evidence.errorMessage().isBlank()) {
            context.put("error_message", evidence.errorMessage());
        }
        return context;
    }

    private Map<String, Object> lineItemContext(InquiryLineItemAnalysis item) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("label", item.label());
        context.put("text", item.text());
        context.put("structured_inquiry", item.structuredInquiry());
        context.put("candidate_products", item.productHits().stream().limit(3).map(this::productContext).toList());
        context.put("match_decision", item.matchDecision());
        context.put("missing_info", item.missingInfo());
        context.put("follow_up_questions", item.followUpQuestions());
        context.put("requires_operator_review", item.requiresOperatorReview());
        return context;
    }

    private Map<String, Object> optionContext(OptionHit option) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("catno", option.catno());
        context.put("model", option.model());
        context.put("description", option.description());
        context.put("unit", option.unit());
        context.put("price", option.price());
        context.put("stock_qty", option.stockQty());
        context.put("score", option.score());
        return context;
    }

    private SecondPassResult applySecondPass(
            LlmAnalysisSuggestion suggestion,
            MatchDecision matchDecision,
            List<String> missingInfo,
            List<String> followUpQuestions,
            OperatorBrief brief,
            String customerMessage,
            List<ProductHit> hits
    ) {
        List<String> warnings = new ArrayList<>();
        MatchDecision enhancedDecision = enhancedMatchDecision(matchDecision, suggestion, hits, warnings);
        List<String> enhancedMissingInfo = mergeUnique(missingInfo, suggestion.missingInfo());
        List<String> enhancedFollowUpQuestions = suggestion.followUpQuestions().isEmpty()
                ? followUpQuestions
                : mergeUnique(suggestion.followUpQuestions(), followUpQuestions);
        OperatorBrief enhancedBrief = new OperatorBrief(
                suggestion.operatorSummary().isBlank() ? brief.summary() : suggestion.operatorSummary(),
                suggestion.nextActions().isEmpty() ? brief.nextActions() : mergeUnique(suggestion.nextActions(), brief.nextActions()),
                mergeUnique(brief.riskFlags(), suggestion.riskFlags())
        );
        String enhancedCustomerMessage = customerMessage;
        if (!suggestion.customerMessage().isBlank()) {
            enhancedCustomerMessage = suggestion.customerMessage();
            if (containsForbiddenCustomerCommitment(suggestion.customerMessage())) {
                warnings.add("2차 LLM 회신 초안에 재고/납기/견적 등 확정 표현이 포함되어 운영자 검토가 필요합니다.");
            }
        }
        return new SecondPassResult(
                enhancedDecision,
                enhancedMissingInfo,
                enhancedFollowUpQuestions,
                enhancedBrief,
                enhancedCustomerMessage,
                warnings
        );
    }

    private MatchDecision enhancedMatchDecision(
            MatchDecision current,
            LlmAnalysisSuggestion suggestion,
            List<ProductHit> hits,
            List<String> warnings
    ) {
        String status = current.status();
        if (!suggestion.matchStatus().isBlank()) {
            if (MATCH_STATUSES.contains(suggestion.matchStatus())) {
                status = suggestion.matchStatus();
            } else {
                warnings.add("2차 LLM이 알 수 없는 매칭 상태를 반환해 기존 상태를 유지했습니다.");
            }
        }

        String selectedItemId = current.selectedItemId();
        String selectedName = current.selectedName();
        if (!suggestion.selectedItemId().isBlank()) {
            ProductHit selectedHit = hits.stream()
                    .filter(hit -> hit.itemId().equals(suggestion.selectedItemId()))
                    .findFirst()
                    .orElse(null);
            if (selectedHit == null) {
                warnings.add("2차 LLM이 후보 목록 밖의 상품을 선택해 기존 후보를 유지했습니다.");
            } else {
                selectedItemId = selectedHit.itemId();
                selectedName = selectedHit.name();
            }
        }

        double confidence = suggestion.confidence() > 0.0 ? suggestion.confidence() : current.confidence();
        List<String> reasons = mergeUnique(
                current.reasons(),
                List.of("2차 LLM 분석으로 후보 판단과 운영자 안내를 보강했습니다.")
        );
        return new MatchDecision(status, confidence, selectedItemId, selectedName, reasons);
    }

    private List<String> mergeLineItemMissingInfo(List<String> missingInfo, List<InquiryLineItemAnalysis> lineItems) {
        LinkedHashSet<String> merged = new LinkedHashSet<>(missingInfo);
        if (lineItems.isEmpty()) {
            return List.copyOf(merged);
        }
        boolean quantityMissing = lineItems.stream().anyMatch(item ->
                item.structuredInquiry().intents().contains("quote")
                        && item.structuredInquiry().quantities().isEmpty()
        );
        if (quantityMissing) {
            merged.add("품목별 구매 수량과 포장 단위");
        }
        boolean ambiguousItem = lineItems.stream().anyMatch(item ->
                Set.of("ambiguous", "low_confidence", "no_match").contains(item.matchDecision().status())
        );
        if (ambiguousItem) {
            merged.add("품목별 정확한 상품 선택");
        }
        return List.copyOf(merged);
    }

    private List<OperatorTask> operatorTasks(
            StructuredInquiry structured,
            MatchDecision decision,
            List<String> missingInfo,
            List<ProductHit> hits,
            List<InquiryLineItemAnalysis> lineItems
    ) {
        List<OperatorTask> tasks = new ArrayList<>();
        if (!Set.of("exact_match", "candidate").contains(decision.status())) {
            tasks.add(task("product_match", "상품 후보 확인", "상위 후보가 고객 요청과 일치하는지 상품명, 모델명, Cat.No, 옵션을 대조합니다.", "operator_check"));
        }
        if (!missingInfo.isEmpty()) {
            tasks.add(task("missing_info", "고객 보완 정보 요청", String.join(", ", missingInfo), "needs_customer"));
        }
        if (!lineItems.isEmpty()) {
            tasks.add(task("line_items", "품목표 검토", lineItems.size() + "개 품목의 후보, 수량, 누락 정보를 확인합니다.", "operator_check"));
        }
        if (structured.intents().contains("stock_check")) {
            tasks.add(task("stock_check", "재고 확인", "관리자/공급사 기준 실시간 재고를 확인하고 재고 확정 표현은 확인 후 사용합니다.", "operator_check"));
        }
        if (structured.intents().contains("delivery_check")) {
            tasks.add(task("delivery_check", "납기 확인", "공급사 리드타임과 출고 가능일을 확인합니다.", "operator_check"));
        }
        if (structured.intents().contains("quote")) {
            tasks.add(task("quote", "견적 산정", "선택 옵션, 수량, VAT, 배송 조건 기준으로 견적서를 작성합니다.", "operator_check"));
        }
        if (structured.intents().contains("tax_invoice")) {
            tasks.add(task("tax_invoice", "세금계산서 조건 확인", "사업자 정보와 결제 조건을 확인합니다.", "operator_check"));
        }
        if (structured.intents().contains("purchase_agent")) {
            String detail = structured.urls().isEmpty()
                    ? "외부 구매대행 대상 URL 또는 제조사/모델 정보를 확인합니다."
                    : "외부 URL, 수량, 배송 조건을 기준으로 구매대행 가능 여부를 검토합니다.";
            tasks.add(task("purchase_agent", "구매대행 검토", detail, "operator_check"));
        }
        if (structured.intents().contains("sample_moq")) {
            tasks.add(task("sample_moq", "샘플/MOQ 확인", "샘플 제공 가능 여부, MOQ, 최소 구매 포장단위, 비용을 확인합니다.", "operator_check"));
        }
        if (tasks.isEmpty()) {
            tasks.add(task("general_review", "문의 내용 검토", "문의 의도와 상위 상품 후보를 확인합니다.", "operator_check"));
        }
        return List.copyOf(tasks);
    }

    private OperatorTask task(String category, String title, String detail, String status) {
        return new OperatorTask(category, title, detail, status, true);
    }

    private List<QuoteLineItem> quoteLineItems(
            String message,
            StructuredInquiry structured,
            MatchDecision decision,
            List<String> missingInfo,
            List<String> followUpQuestions,
            List<InquiryLineItemAnalysis> lineItems
    ) {
        if (!lineItems.isEmpty()) {
            return lineItems.stream().map(item -> quoteLineItem(
                    item.label(),
                    item.text(),
                    item.structuredInquiry(),
                    item.matchDecision(),
                    item.missingInfo(),
                    item.followUpQuestions(),
                    item.operatorBrief().nextActions()
            )).toList();
        }
        return List.of(quoteLineItem(
                "요청 1",
                message,
                structured,
                decision,
                missingInfo,
                followUpQuestions,
                operatorTasks(structured, decision, missingInfo, List.of(), List.of()).stream()
                        .map(OperatorTask::title)
                        .toList()
        ));
    }

    private QuoteLineItem quoteLineItem(
            String label,
            String sourceText,
            StructuredInquiry structured,
            MatchDecision decision,
            List<String> missingInfo,
            List<String> followUpQuestions,
            List<String> taskTitles
    ) {
        return new QuoteLineItem(
                label,
                sourceText,
                structured.productCodes(),
                structured.quantities().stream().map(QuantityMention::text).toList(),
                structured.requestedOutputs(),
                decision.selectedItemId(),
                decision.selectedName(),
                decision.status(),
                missingInfo,
                followUpQuestions,
                taskTitles.stream()
                        .map(title -> task("line_item", title, sourceText, "operator_check"))
                        .toList()
        );
    }

    private List<InquiryLineItemAnalysis> lineItemAnalyses(String message, int limit) {
        List<String> itemTexts = lineItemTexts(message);
        if (itemTexts.isEmpty()) {
            return List.of();
        }

        List<InquiryLineItemAnalysis> analyses = new ArrayList<>();
        int itemLimit = Math.min(12, itemTexts.size());
        for (int index = 0; index < itemLimit; index++) {
            String itemText = itemTexts.get(index);
            StructuredInquiry itemStructured = heuristicExtractor.extract(itemText, "line_item");
            List<ProductHit> itemHits = productSearchService.search(searchQuery(itemStructured), Math.min(3, Math.max(1, limit)));
            MatchDecision itemDecision = decideMatch(itemStructured, itemHits);
            List<String> itemMissingInfo = missingInfo(itemText, itemStructured, itemDecision, itemHits);
            List<String> itemFollowUpQuestions = followUpQuestions(itemMissingInfo, itemDecision);
            StructuringResult itemStructuringResult = new StructuringResult(itemStructured, "line_item", List.of());
            OperatorBrief itemBrief = operatorBrief(itemStructured, itemDecision, itemMissingInfo, itemHits, itemStructuringResult);
            analyses.add(new InquiryLineItemAnalysis(
                    "품목 " + (index + 1),
                    itemText,
                    itemStructured,
                    itemHits,
                    itemDecision,
                    itemMissingInfo,
                    itemFollowUpQuestions,
                    requiresOperatorReview(itemStructured, itemDecision, itemMissingInfo),
                    itemBrief
            ));
        }
        return List.copyOf(analyses);
    }

    private List<String> lineItemTexts(String message) {
        String normalized = message == null ? "" : message
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .trim();
        if (normalized.isBlank()) {
            return List.of();
        }

        List<String> productBlocks = cleanedBlocks(normalized.split("(?m)(?=^\\s*제품\\s*번호\\s*:)"));
        if (productBlocks.size() >= 2) {
            return productBlocks;
        }

        List<String> separatorBlocks = cleanedBlocks(normalized.split("(?m)^={5,}.*$"));
        if (separatorBlocks.size() >= 2) {
            return separatorBlocks;
        }

        List<String> numberedItems = new ArrayList<>();
        Matcher matcher = NUMBERED_ITEM_PATTERN.matcher(normalized);
        while (matcher.find()) {
            String text = matcher.group(1).trim();
            if (text.length() >= 4) {
                numberedItems.add(text);
            }
        }
        return numberedItems.size() >= 2 ? List.copyOf(numberedItems) : List.of();
    }

    private List<String> cleanedBlocks(String[] rawBlocks) {
        List<String> blocks = new ArrayList<>();
        for (String raw : rawBlocks) {
            String text = raw == null ? "" : raw
                    .replaceAll("(?m)^={5,}.*$", " ")
                    .replaceAll("\\s+", " ")
                    .trim();
            if (text.length() >= 8) {
                blocks.add(text);
            }
        }
        return blocks.size() >= 2 ? List.copyOf(blocks) : List.of();
    }

    private String searchQuery(StructuredInquiry structured) {
        LinkedHashSet<String> parts = new LinkedHashSet<>();
        parts.add(structured.query());
        structured.productCodes().forEach(parts::add);
        structured.productMentions().forEach(mention -> parts.add(mention.text()));
        structured.specs().forEach(spec -> parts.add(spec.text()));
        return String.join(" ", parts);
    }

    private MatchDecision decideMatch(StructuredInquiry structured, List<ProductHit> hits) {
        if (hits.isEmpty()) {
            return new MatchDecision("no_match", 0.05, "", "", List.of("카탈로그에서 유의미한 후보를 찾지 못했습니다."));
        }

        ProductHit top = hits.getFirst();
        double topScore = top.score();
        double secondScore = hits.size() > 1 ? hits.get(1).score() : 0.0;
        boolean exactCodeMatch = structured.productCodes().stream().anyMatch(code -> matchesCode(top, code));
        List<String> reasons = new ArrayList<>(top.matchedReasons());

        if (exactCodeMatch || topScore >= 42.0) {
            reasons.add(exactCodeMatch ? "입력 코드가 상위 후보 식별자와 일치합니다." : "검색 점수가 확정 후보 기준을 넘었습니다.");
            return new MatchDecision("exact_match", exactCodeMatch ? 0.94 : 0.88, top.itemId(), top.name(), reasons);
        }
        if (hits.size() > 1 && secondScore >= topScore * 0.82 && topScore < 35.0) {
            reasons.add("상위 후보 간 점수 차이가 작아 운영자 확인이 필요합니다.");
            return new MatchDecision("ambiguous", 0.52, top.itemId(), top.name(), reasons);
        }
        if (topScore >= 12.0) {
            reasons.add("상위 후보로 제안할 수 있으나 고객 확인이 필요합니다.");
            return new MatchDecision("candidate", 0.72, top.itemId(), top.name(), reasons);
        }
        reasons.add("검색 점수가 낮아 후보 신뢰도가 낮습니다.");
        return new MatchDecision("low_confidence", 0.32, top.itemId(), top.name(), reasons);
    }

    private boolean matchesCode(ProductHit hit, String code) {
        String normalizedCode = TextNormalizer.normalize(code);
        List<String> parts = new ArrayList<>();
        parts.add(hit.itemId());
        parts.add(hit.model());
        parts.addAll(hit.matchedOptions().stream().map(option -> option.catno() + " " + option.model()).toList());
        String searchable = TextNormalizer.normalize(String.join(" ", parts));
        return !normalizedCode.isBlank() && searchable.contains(normalizedCode);
    }

    private List<String> missingInfo(String message, StructuredInquiry structured, MatchDecision decision, List<ProductHit> hits) {
        List<String> missing = new ArrayList<>();
        boolean hasInputReference = !structured.productCodes().isEmpty()
                || !structured.productMentions().isEmpty()
                || !structured.urls().isEmpty();
        if (!hasInputReference || Set.of("no_match", "low_confidence").contains(decision.status())) {
            missing.add("제품명, 모델명, Cat.No 또는 구매 링크");
        }
        if (decision.status().equals("ambiguous")) {
            missing.add("상위 후보 중 정확한 상품 선택");
        }
        if (structured.intents().contains("quote") && structured.quantities().isEmpty()) {
            missing.add("구매 수량과 포장 단위");
        }
        if (structured.intents().contains("purchase_agent") && structured.urls().isEmpty()
                && structured.productCodes().isEmpty() && structured.productMentions().isEmpty()) {
            missing.add("구매대행 대상 URL 또는 제조사/모델 정보");
        }
        if (structured.intents().contains("tax_invoice") && !heuristicExtractor.hasBillingInfo(message)) {
            missing.add("세금계산서 발행 정보");
        }
        if (structured.intents().contains("sample_moq") && structured.quantities().isEmpty()) {
            missing.add("희망 샘플 수량 또는 목표 구매 수량");
        }
        if (structured.intents().contains("delivery_check") && !containsAny(missing, "상위 후보") && decision.status().equals("no_match")) {
            missing.add("납기 확인 대상 상품");
        }
        return List.copyOf(new LinkedHashSet<>(missing));
    }

    private List<String> followUpQuestions(List<String> missingInfo, MatchDecision decision) {
        List<String> questions = new ArrayList<>();
        for (String missing : missingInfo) {
            questions.add(switch (missing) {
                case "제품명, 모델명, Cat.No 또는 구매 링크" -> "확인할 제품명, 모델명, Cat.No 또는 구매 링크를 알려주실 수 있을까요?";
                case "상위 후보 중 정확한 상품 선택" -> "후보 상품 중 어떤 제품이 맞는지 확인해 주실 수 있을까요?";
                case "구매 수량과 포장 단위" -> "필요 수량과 포장 단위를 알려주실 수 있을까요?";
                case "품목별 구매 수량과 포장 단위" -> "각 품목별 필요 수량과 포장 단위를 알려주실 수 있을까요?";
                case "품목별 정확한 상품 선택" -> "품목별 후보 상품이 맞는지 확인해 주실 수 있을까요?";
                case "구매대행 대상 URL 또는 제조사/모델 정보" -> "구매대행 대상 URL이나 제조사/모델 정보를 보내주실 수 있을까요?";
                case "세금계산서 발행 정보" -> "세금계산서 발행을 위한 사업자등록번호, 상호, 담당자 이메일을 알려주실 수 있을까요?";
                case "희망 샘플 수량 또는 목표 구매 수량" -> "샘플/MOQ 확인을 위해 희망 샘플 수량 또는 목표 구매 수량을 알려주실 수 있을까요?";
                case "납기 확인 대상 상품" -> "납기 확인 대상 상품을 특정할 수 있는 정보를 알려주실 수 있을까요?";
                default -> missing + " 정보를 알려주실 수 있을까요?";
            });
        }
        if (questions.isEmpty() && !decision.status().equals("exact_match")) {
            questions.add("상위 후보 상품이 문의하신 제품과 맞는지 확인해 주실 수 있을까요?");
        }
        return List.copyOf(questions);
    }

    private List<String> blockedAutoAnswers(StructuredInquiry structured, MatchDecision decision) {
        List<String> blocked = new ArrayList<>();
        if (structured.intents().contains("stock_check")) {
            blocked.add("실시간 재고 수량 확정");
        }
        if (structured.intents().contains("delivery_check")) {
            blocked.add("확정 납기 또는 출고일");
        }
        if (structured.intents().contains("quote")) {
            blocked.add("최종 견적 금액");
        }
        if (structured.intents().contains("tax_invoice")) {
            blocked.add("세금계산서 발행 가능 여부 확정");
        }
        if (structured.intents().contains("purchase_agent")) {
            blocked.add("외부 구매대행 가능 여부와 총비용 확정");
        }
        if (structured.intents().contains("sample_moq")) {
            blocked.add("샘플 제공 가능 여부와 MOQ 조건 확정");
        }
        if (!Set.of("exact_match", "candidate").contains(decision.status())) {
            blocked.add("상품 미확정 상태의 구매 안내");
        }
        return List.copyOf(blocked);
    }

    private boolean requiresOperatorReview(StructuredInquiry structured, MatchDecision decision, List<String> missingInfo) {
        boolean operatorIntent = structured.intents().stream().anyMatch(OPERATOR_INTENTS::contains);
        return operatorIntent
                || !missingInfo.isEmpty()
                || !Set.of("exact_match", "candidate").contains(decision.status());
    }

    private OperatorBrief operatorBrief(
            StructuredInquiry structured,
            MatchDecision decision,
            List<String> missingInfo,
            List<ProductHit> hits,
            StructuringResult structuringResult
    ) {
        List<String> nextActions = new ArrayList<>();
        if (!Set.of("exact_match", "candidate").contains(decision.status())) {
            nextActions.add("상품 후보를 고객에게 확인");
        }
        if (!missingInfo.isEmpty()) {
            nextActions.add("누락 정보 요청: " + String.join(", ", missingInfo));
        }
        if (structured.intents().contains("stock_check")) {
            nextActions.add("관리자/공급사 기준 실시간 재고 확인");
        }
        if (structured.intents().contains("delivery_check")) {
            nextActions.add("공급사 납기와 출고 가능일 확인");
        }
        if (structured.intents().contains("quote")) {
            nextActions.add("수량, 옵션, 배송 조건 기준 견적 산정");
        }
        if (structured.intents().contains("tax_invoice")) {
            nextActions.add("세금계산서 발행 정보와 결제 조건 확인");
        }
        if (structured.intents().contains("purchase_agent")) {
            nextActions.add("외부 링크 상품의 구매대행 가능 여부 검토");
        }
        if (structured.intents().contains("sample_moq")) {
            nextActions.add("샘플 제공 가능 여부와 MOQ 확인");
        }
        if (nextActions.isEmpty()) {
            nextActions.add("상위 후보 상품과 고객 문의 의도 검토");
        }

        List<String> riskFlags = new ArrayList<>();
        if (!structuringResult.warnings().isEmpty()) {
            riskFlags.addAll(structuringResult.warnings());
        }
        if (decision.status().equals("ambiguous")) {
            riskFlags.add("상품 후보가 복수로 유사합니다.");
        }
        if (decision.status().equals("no_match") || decision.status().equals("low_confidence")) {
            riskFlags.add("카탈로그 매칭 신뢰도가 낮습니다.");
        }
        if (!hits.isEmpty() && (hits.getFirst().soldOut() || hits.getFirst().stockQty() <= 0)) {
            riskFlags.add("샘플 데이터 기준 품절 또는 재고 0 후보입니다.");
        }
        if (!structured.urls().isEmpty()) {
            riskFlags.add("외부 URL은 코랩샵 카탈로그 밖의 정보일 수 있습니다.");
        }
        if (structured.confidence() < 0.6) {
            riskFlags.add("문의 구조화 신뢰도가 낮습니다.");
        }

        String product = decision.selectedName().isBlank() ? "후보 없음" : decision.selectedName();
        String summary = "의도: " + String.join(", ", structured.intents())
                + " / 후보: " + product
                + " / 상태: " + decision.status();
        return new OperatorBrief(summary, nextActions, riskFlags);
    }

    private String customerMessage(StructuredInquiry structured, MatchDecision decision, List<String> missingInfo) {
        if (!missingInfo.isEmpty()) {
            return "확인을 위해 " + String.join(", ", missingInfo)
                    + " 정보를 알려주세요. 확인 후 담당자가 재고, 납기, 견적 가능 여부를 안내드리겠습니다.";
        }
        if (decision.selectedName().isBlank()) {
            return "문의 내용을 확인했습니다. 담당자가 상품 정보를 확인한 뒤 안내드리겠습니다.";
        }
        return "'" + decision.selectedName()
                + "' 기준으로 문의 내용을 접수했습니다. 담당자가 실재고, 납기, 견적 조건을 확인한 뒤 안내드리겠습니다.";
    }

    private List<SimilarInquiry> similarInquiries(String query) {
        Set<String> queryTokens = TextNormalizer.tokenSet(query);
        String normalizedQuery = TextNormalizer.normalize(query);
        if (queryTokens.isEmpty()) {
            return List.of();
        }

        List<ScoredExample> scoredExamples = new ArrayList<>();
        for (InquiryExample example : knowledgeBaseService.getKnowledgeBase().inquiryExamples()) {
            int overlap = 0;
            for (String token : queryTokens) {
                if (example.tokens().contains(token)) {
                    overlap++;
                }
            }
            double score = overlap * 3.0 + TextNormalizer.similarity(normalizedQuery, example.normalizedText()) * 5.0;
            if (score >= 2.5) {
                scoredExamples.add(new ScoredExample(score, example));
            }
        }
        scoredExamples.sort(Comparator.comparingDouble(ScoredExample::score).reversed());
        return scoredExamples.stream()
                .limit(3)
                .map(scored -> new SimilarInquiry(
                        scored.example().source(),
                        truncate(scored.example().text(), 160),
                        scored.score()
                ))
                .toList();
    }

    private List<String> mergeUnique(List<String> primary, List<String> secondary) {
        LinkedHashSet<String> merged = new LinkedHashSet<>();
        if (primary != null) {
            primary.stream()
                    .filter(value -> value != null && !value.isBlank())
                    .map(String::trim)
                    .forEach(merged::add);
        }
        if (secondary != null) {
            secondary.stream()
                    .filter(value -> value != null && !value.isBlank())
                    .map(String::trim)
                    .forEach(merged::add);
        }
        return List.copyOf(merged);
    }

    private boolean containsForbiddenCustomerCommitment(String message) {
        String normalized = message == null ? "" : message.replaceAll("\\s+", "");
        return FORBIDDEN_CUSTOMER_COMMITMENTS.stream().anyMatch(normalized::contains);
    }

    private boolean containsAny(List<String> values, String part) {
        return values.stream().anyMatch(value -> value.contains(part));
    }

    private String truncate(String value, int limit) {
        return value.length() <= limit ? value : value.substring(0, limit - 1) + "...";
    }

    private record ScoredExample(double score, InquiryExample example) {
    }

    private record SecondPassResult(
            MatchDecision matchDecision,
            List<String> missingInfo,
            List<String> followUpQuestions,
            OperatorBrief operatorBrief,
            String customerMessage,
            List<String> warnings
    ) {
    }
}
