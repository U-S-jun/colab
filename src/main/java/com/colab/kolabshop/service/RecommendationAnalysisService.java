package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.MatchDecision;
import com.colab.kolabshop.dto.ProductHit;
import com.colab.kolabshop.dto.RecommendationAnalysisResult;
import com.colab.kolabshop.dto.StructuredInquiry;
import com.colab.kolabshop.util.TextNormalizer;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class RecommendationAnalysisService {
    private final HeuristicInquiryExtractor heuristicExtractor;
    private final ProductSearchService productSearchService;

    public RecommendationAnalysisService(
            HeuristicInquiryExtractor heuristicExtractor,
            ProductSearchService productSearchService
    ) {
        this.heuristicExtractor = heuristicExtractor;
        this.productSearchService = productSearchService;
    }

    public RecommendationAnalysisResult analyze(String message, int limit) {
        StructuredInquiry structured = heuristicExtractor.extract(message, "recommendation");
        List<ProductHit> hits = productSearchService.search(searchQuery(structured), Math.max(1, limit));
        MatchDecision matchDecision = decideMatch(structured, hits);
        List<String> missingInfo = missingInfo(message, structured, matchDecision);
        List<String> followUpQuestions = followUpQuestions(missingInfo, matchDecision);
        List<String> blockedAutoAnswers = blockedAutoAnswers(structured, matchDecision);

        return new RecommendationAnalysisResult(
                message,
                "recommendation_heuristic",
                List.of(),
                structured,
                hits,
                matchDecision,
                missingInfo,
                followUpQuestions,
                blockedAutoAnswers
        );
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
            reasons.add("상위 후보 간 점수 차이가 작아 고객 확인이 필요합니다.");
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

    private List<String> missingInfo(String message, StructuredInquiry structured, MatchDecision decision) {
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

    private boolean containsAny(List<String> values, String part) {
        return values.stream().anyMatch(value -> value.contains(part));
    }
}
