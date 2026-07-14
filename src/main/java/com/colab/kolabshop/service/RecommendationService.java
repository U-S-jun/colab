package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.OptionHit;
import com.colab.kolabshop.dto.ProductHit;
import com.colab.kolabshop.dto.RecommendationAnalysisResult;
import com.colab.kolabshop.dto.RecommendationCandidate;
import com.colab.kolabshop.dto.RecommendationPreviewRequest;
import com.colab.kolabshop.dto.RecommendationPreviewResponse;
import com.colab.kolabshop.dto.StructuredInquiry;
import com.colab.kolabshop.util.TextNormalizer;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class RecommendationService {
    private static final Set<String> EXPLICIT_RECOMMENDATION_TOKENS = Set.of(
            "추천", "추천해줘", "추천해주세요", "대체", "대체품", "유사", "비슷한", "찾아줘", "찾아주세요"
    );

    private final RecommendationAnalysisService recommendationAnalysisService;
    private final KolabShopProductPageService productPageService;
    private final RecommendationEventService recommendationEventService;

    public RecommendationService(
            RecommendationAnalysisService recommendationAnalysisService,
            KolabShopProductPageService productPageService,
            RecommendationEventService recommendationEventService
    ) {
        this.recommendationAnalysisService = recommendationAnalysisService;
        this.productPageService = productPageService;
        this.recommendationEventService = recommendationEventService;
    }

    public RecommendationPreviewResponse preview(RecommendationPreviewRequest request) {
        RecommendationAnalysisResult analysis = recommendationAnalysisService.analyze(request.message(), request.effectiveLimit());
        boolean explicitRecommendation = isExplicitRecommendation(request.message());
        String scenario = scenario(analysis, explicitRecommendation);
        List<ProductHit> orderedHits = orderedHits(analysis.productHits(), scenario, explicitRecommendation);
        List<RecommendationCandidate> candidates = candidates(orderedHits, analysis, scenario);
        List<String> clarifyingQuestions = blockingClarifyingQuestions(analysis, candidates);
        List<String> followUpQuestions = quoteFollowUpQuestions(analysis, candidates, clarifyingQuestions);
        boolean hasOperatorReviewCandidate = candidates.stream().anyMatch(RecommendationCandidate::operatorReviewRequired);
        List<String> nextActions = nextActions(scenario, candidates, hasOperatorReviewCandidate);
        List<String> warnings = warnings(analysis, candidates);
        String recommendationId = "rec-" + UUID.randomUUID();
        String querySummary = querySummary(analysis);

        RecommendationPreviewResponse response = new RecommendationPreviewResponse(
                recommendationId,
                request.message(),
                querySummary,
                clarifyingQuestions,
                !candidates.isEmpty(),
                candidates,
                request.message(),
                scenario,
                analysis.assistMode(),
                warnings,
                analysis.structuredInquiry(),
                analysis.matchDecision(),
                followUpQuestions,
                nextActions,
                !candidates.isEmpty(),
                candidates
        );
        recommendationEventService.recordPreview(response);
        return response;
    }

    private List<RecommendationCandidate> candidates(
            List<ProductHit> hits,
            RecommendationAnalysisResult analysis,
            String scenario
    ) {
        List<RecommendationCandidate> candidates = new ArrayList<>();
        int rank = 1;
        for (ProductHit hit : hits) {
            OptionHit option = hit.matchedOptions().isEmpty() ? null : hit.matchedOptions().getFirst();
            boolean operatorReviewRequired = operatorReviewRequired(analysis, hit, option, scenario);
            List<String> reasons = recommendationReasons(hit, option, analysis.structuredInquiry(), scenario);
            candidates.add(new RecommendationCandidate(
                    rank,
                    recommendationType(rank, hit, scenario),
                    recommendationLabel(rank, hit, scenario),
                    hit.itemId(),
                    option == null ? "" : option.optionId(),
                    option == null ? "" : option.catno(),
                    hit.name(),
                    hit.category(),
                    hit.maker(),
                    hit.brand(),
                    hit.model(),
                    hit.price(),
                    hit.stockQty(),
                    hit.soldOut(),
                    hit.score(),
                    productPageService.productUrl(hit.itemId()),
                    option,
                    matchedSpecs(hit, option, analysis.structuredInquiry()),
                    reasons,
                    reasons,
                    differences(hit, option, analysis.matchDecision().status()),
                    cautions(hit, analysis.structuredInquiry(), analysis.matchDecision().status()),
                    hit.evidence(),
                    operatorReviewRequired,
                    candidateActions(operatorReviewRequired)
            ));
            rank++;
        }
        return List.copyOf(candidates);
    }

    private List<ProductHit> orderedHits(List<ProductHit> hits, String scenario, boolean explicitRecommendation) {
        if (hits.isEmpty()) {
            return List.of();
        }
        return hits.stream()
                .sorted(Comparator
                        .comparingDouble(ProductHit::score).reversed()
                        .thenComparing(ProductHit::soldOut))
                .toList();
    }

    private String scenario(RecommendationAnalysisResult analysis, boolean explicitRecommendation) {
        if (analysis.productHits().isEmpty()) {
            return "no_catalog_candidate";
        }
        ProductHit top = analysis.productHits().getFirst();
        if (top.soldOut() || top.stockQty() <= 0) {
            return "sold_out_or_zero_stock";
        }
        if (Set.of("no_match", "low_confidence", "ambiguous").contains(analysis.matchDecision().status())) {
            return "needs_clarification";
        }
        if (explicitRecommendation) {
            return "purpose_based_recommendation";
        }
        return "catalog_match";
    }

    private String recommendationType(int rank, ProductHit hit, String scenario) {
        if (hit.soldOut()) {
            return "review_required_candidate";
        }
        if (rank == 1 && scenario.equals("catalog_match")) {
            return "primary_candidate";
        }
        return "alternative_candidate";
    }

    private String recommendationLabel(int rank, ProductHit hit, String scenario) {
        if (hit.soldOut() || hit.stockQty() <= 0 || scenario.equals("sold_out_or_zero_stock")) {
            return "대체 검토 후보";
        }
        if (rank == 1 && scenario.equals("catalog_match")) {
            return "유사 규격 후보";
        }
        return "목적 기반 검토 후보";
    }

    private List<String> recommendationReasons(
            ProductHit hit,
            OptionHit option,
            StructuredInquiry structured,
            String scenario
    ) {
        LinkedHashSet<String> reasons = new LinkedHashSet<>();
        if (scenario.equals("purpose_based_recommendation") || scenario.equals("needs_clarification")) {
            reasons.add("고객 자연어에서 추출한 목적/규격 단서를 기준으로 검색된 후보입니다.");
        }
        hit.matchedReasons().stream().limit(3).forEach(reasons::add);
        if (option != null) {
            String optionName = firstNonBlank(option.catno(), option.model(), option.description());
            if (!optionName.isBlank()) {
                reasons.add("요청 단서와 매칭된 대표 옵션: " + optionName);
            }
        }
        if (!hit.soldOut() && hit.stockQty() > 0) {
            reasons.add("샘플 카탈로그에 재고 메타데이터가 있어 운영자가 실제 구매 가능 여부를 확인할 수 있습니다.");
        }
        if (hit.price() > 0) {
            reasons.add("샘플 가격 메타데이터가 있어 견적 요청 후보로 전환하기 쉽습니다.");
        }
        if (!structured.specs().isEmpty()) {
            reasons.add("입력된 규격 단서가 후보 검색에 반영되었습니다.");
        }
        return List.copyOf(reasons);
    }

    private List<String> matchedSpecs(ProductHit hit, OptionHit option, StructuredInquiry structured) {
        LinkedHashSet<String> specs = new LinkedHashSet<>();
        structured.productCodes().forEach(specs::add);
        structured.specs().forEach(spec -> specs.add(spec.text()));
        if (option != null) {
            addIfPresent(specs, option.catno());
            addIfPresent(specs, option.model());
            addIfPresent(specs, option.description());
            addIfPresent(specs, option.unit());
        } else {
            addIfPresent(specs, hit.model());
        }
        return specs.stream()
                .filter(value -> !value.isBlank())
                .limit(8)
                .toList();
    }

    private List<String> differences(ProductHit hit, OptionHit option, String matchStatus) {
        LinkedHashSet<String> differences = new LinkedHashSet<>();
        if (!matchStatus.equals("exact_match")) {
            differences.add("고객 요청과 완전 일치로 확정된 후보는 아니므로 용도와 규격 확인이 필요합니다.");
        }
        if (hit.soldOut()) {
            differences.add("상품에 품절 표시가 있어 실제 구매 가능 여부 확인이 필요합니다.");
        } else if (hit.stockQty() <= 0) {
            differences.add("샘플 데이터의 재고 수량이 0 또는 미표기입니다.");
        }
        if (option == null) {
            differences.add("매칭된 세부 옵션이 없어 포장 단위와 옵션 선택 확인이 필요합니다.");
        } else if (option.stockQty() <= 0) {
            differences.add("매칭된 옵션의 샘플 재고 수량이 0 또는 미표기입니다.");
        }
        if (hit.maker().isBlank() && hit.brand().isBlank()) {
            differences.add("제조사/브랜드 정보가 비어 있어 운영자 검토가 필요합니다.");
        }
        return List.copyOf(differences);
    }

    private List<String> cautions(ProductHit hit, StructuredInquiry structured, String matchStatus) {
        LinkedHashSet<String> cautions = new LinkedHashSet<>();
        cautions.add("재고, 납기, 최종 견적은 운영자 확인 전 확정하지 않습니다.");
        if (!matchStatus.equals("exact_match")) {
            cautions.add("대체 가능 여부는 상품 상세 규격과 제조사 근거 확인 후 안내해야 합니다.");
        }
        if (containsChemicalCue(structured.query()) || containsChemicalCue(hit.name()) || containsChemicalCue(hit.category())) {
            cautions.add("시약/CAS/MSDS/안전 조건은 별도 근거 확인이 필요합니다.");
        }
        return List.copyOf(cautions);
    }

    private List<String> candidateActions(boolean operatorReviewRequired) {
        List<String> actions = new ArrayList<>();
        actions.add("quote_request");
        if (operatorReviewRequired) {
            actions.add("operator_review");
        }
        actions.add("change_conditions");
        return List.copyOf(actions);
    }

    private boolean operatorReviewRequired(
            RecommendationAnalysisResult analysis,
            ProductHit hit,
            OptionHit option,
            String scenario
    ) {
        String query = TextNormalizer.normalize(analysis.structuredInquiry().query());
        String candidateText = TextNormalizer.normalize(String.join(" ",
                hit.name(),
                hit.category(),
                hit.maker(),
                hit.brand(),
                hit.model(),
                option == null ? "" : option.catno(),
                option == null ? "" : option.model(),
                option == null ? "" : option.description()
        ));
        String combined = query + " " + candidateText;

        boolean commercialRisk = containsAny(query,
                "재고", "납기", "리드타임", "세금계산서", "계산서", "구매대행", "확정"
        );
        boolean replacementRisk = containsAny(query,
                "품절", "없으면", "대체품", "대체 후보", "유사품", "대체 가능"
        );
        boolean reagentRisk = containsChemicalCue(query)
                || containsAny(query,
                "용매", "시약", "acid", "acetone", "colchicine",
                "benzoyl", "hydrochloric", "conductivity standard", "표준액", "표준품"
        );
        boolean sterileOrCellRisk = containsAny(combined,
                "멸균", "sterile", "무균", "세포", "cell culture", "배지",
                "tc 처리", "cryovial", "freezing container", "동결",
                "pcr clean", "pyrogen", "dnase", "rnase"
        );
        boolean filterMaterialRisk = containsAny(query,
                "ptfe", "pvdf", "pes", "nylon", "mce", "h-ptfe"
        ) && containsAny(query, "filter", "필터", "여과", "membrane", "멤브레인", "시린지");
        boolean sensitiveMaterialRisk = containsAny(query,
                "내화학", "유기용매", "low binding", "lobind", "protein lobind",
                "dna lobind", "quartz", "석영", "uv"
        );
        boolean materialCompatibilityRisk = filterMaterialRisk || sensitiveMaterialRisk;
        boolean ppeRisk = containsAny(combined,
                "latex", "nitrile", "라텍스", "니트릴", "글러브", "glove", "장갑",
                "액체질소", "cryogenic glove", "오토클레이브", "autoclave", "biohazard"
        ) && !containsAny(combined, "슈즈커버", "shoe cover", "실험복", "팔토시");
        boolean equipmentRisk = containsAny(combined,
                "장비", "교반기", "스터러", "stirrer", "mixer", "shaker", "vortex",
                "점도", "torque", "ncm", "rpm", "수조", "water bath", "항온"
        ) && !containsAny(combined, "마그네틱바", "stir bar");
        boolean culturewareRisk = containsAny(combined,
                "petri dish", "페트리", "패트리", "bacteriological"
        ) && containsAny(combined, "cell", "세포", "배양", "culture", "멸균", "sterile");

        return commercialRisk
                || replacementRisk
                || reagentRisk
                || sterileOrCellRisk
                || materialCompatibilityRisk
                || ppeRisk
                || equipmentRisk
                || culturewareRisk;
    }

    private List<String> blockingClarifyingQuestions(
            RecommendationAnalysisResult analysis,
            List<RecommendationCandidate> candidates
    ) {
        LinkedHashSet<String> questions = new LinkedHashSet<>();
        StructuredInquiry structured = analysis.structuredInquiry();
        if (candidates.isEmpty()) {
            questions.add("사용 목적, 장비명, 필수 규격, 선호 브랜드 중 알고 계신 정보를 추가로 알려주실 수 있을까요?");
            return List.copyOf(questions);
        }
        if (Set.of("no_match", "low_confidence", "ambiguous").contains(analysis.matchDecision().status())
                && needsCandidateConfirmation(structured)) {
            analysis.followUpQuestions().stream()
                    .filter(question -> !isQuoteConversionQuestion(question))
                    .forEach(questions::add);
        }
        if (needsEssentialSpecClarification(structured, candidates)) {
            questions.add("추천 정확도를 높이기 위해 필요한 용량, 재질, 사이즈, 멸균 여부 같은 필수 규격을 알려주실 수 있을까요?");
        }
        return List.copyOf(questions);
    }

    private boolean needsCandidateConfirmation(StructuredInquiry structured) {
        String query = TextNormalizer.normalize(structured.query());
        return !hasSpecificProductCue(query)
                && (structured.specs().isEmpty()
                || containsAny(query, "장비", "소모품", "튜브", "tube", "필터", "filter", "교반", "측정", "분주"));
    }

    private List<String> quoteFollowUpQuestions(
            RecommendationAnalysisResult analysis,
            List<RecommendationCandidate> candidates,
            List<String> blockingQuestions
    ) {
        LinkedHashSet<String> questions = new LinkedHashSet<>();
        analysis.followUpQuestions().stream()
                .filter(question -> !blockingQuestions.contains(question))
                .filter(this::isQuoteConversionQuestion)
                .forEach(questions::add);
        StructuredInquiry structured = analysis.structuredInquiry();
        if (!candidates.isEmpty() && structured.quantities().isEmpty()) {
            questions.add("견적 전환을 위해 필요한 수량이나 포장 단위를 알려주실 수 있을까요?");
        }
        return List.copyOf(questions);
    }

    private boolean needsEssentialSpecClarification(StructuredInquiry structured, List<RecommendationCandidate> candidates) {
        String query = TextNormalizer.normalize(structured.query());
        if (!isExplicitRecommendation(query) || !structured.productCodes().isEmpty() || !structured.specs().isEmpty()) {
            return false;
        }
        if (hasSpecificProductCue(query)) {
            return false;
        }
        String topText = candidates.isEmpty() ? "" : TextNormalizer.normalize(candidateTextForSpecificity(candidates.getFirst()));
        return containsAny(query,
                "튜브", "tube", "장갑", "glove", "소모품", "필터", "filter",
                "큐벳", "cuvette", "용매", "시약", "피펫팁", "pipette tip",
                "필름", "장비", "교반", "측정", "분주"
        ) || containsAny(topText, "dry bath", "heating block", "장비", "기기");
    }

    private boolean hasSpecificProductCue(String query) {
        return containsAny(query,
                "cat.no", "cat no", "cat", "parafilm", "rpmi", "gibco", "fluorodish",
                "pdl", "poly-d-lysine", "t75", "75cm", "bacteriological", "autoclave glove",
                "bottle top", "bottle-top", "vacuum filter", "autovial", "spartan", "uniflo",
                "ptfe", "pvdf", "pes", "nylon", "mce", "pcr plate", "snap ring",
                "lobind", "safe-lock", "safe lock", "eppendorf", "serological",
                "acetone", "conductivity", "quartz", "석영셀", "ps 큐벳", "ps 일회용",
                "overhead", "오버헤드", "flask mixer", "flask shaker", "side arm",
                "vortex", "autoclave", "액체질소", "cryogenic", "cleanroom glove",
                "disposable cleanroom glove", "내화학 장갑", "nitrile", "latex",
                "니트릴", "라텍스", "슈즈커버", "shoe cover"
        );
    }

    private String candidateTextForSpecificity(RecommendationCandidate candidate) {
        return String.join(" ",
                candidate.itemId(),
                candidate.catNo(),
                candidate.name(),
                candidate.category(),
                candidate.model(),
                String.join(" ", candidate.matchedSpecs())
        );
    }

    private boolean isQuoteConversionQuestion(String question) {
        String normalized = TextNormalizer.normalize(question);
        return containsAny(normalized,
                "수량", "포장 단위", "포장단위", "견적", "세금계산서", "사업자",
                "이메일", "납기", "재고", "구매대행", "샘플", "moq"
        );
    }

    private boolean containsAny(String value, Iterable<String> needles) {
        for (String needle : needles) {
            if (value.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private List<String> nextActions(String scenario, List<RecommendationCandidate> candidates, boolean requiresOperatorReview) {
        List<String> actions = new ArrayList<>();
        if (candidates.isEmpty()) {
            actions.add("상품명, Cat.No, 사용 목적, 필수 규격을 보완한 뒤 다시 추천합니다.");
            actions.add("코랩샵 카탈로그 밖의 구매대행 문의로 운영자에게 전달할 수 있습니다.");
            return List.copyOf(actions);
        }
        actions.add("추천 후보 카드의 규격, 가격, 품절 여부를 비교합니다.");
        actions.add("고객이 선택한 후보를 기존 견적 요청 흐름으로 제출합니다.");
        if (scenario.equals("sold_out_or_zero_stock")) {
            actions.add("품절/재고 0 후보는 운영자가 공급사 재고와 대체 가능성을 확인합니다.");
        }
        if (requiresOperatorReview) {
            actions.add("운영자 확인 전에는 대체품 확정, 재고, 납기, 견적 금액을 단정하지 않습니다.");
        }
        return List.copyOf(actions);
    }

    private List<String> warnings(RecommendationAnalysisResult analysis, List<RecommendationCandidate> candidates) {
        LinkedHashSet<String> warnings = new LinkedHashSet<>(analysis.assistWarnings());
        if (candidates.isEmpty()) {
            warnings.add("현재 카탈로그에서 추천 후보를 찾지 못했습니다.");
        }
        if (candidates.stream().anyMatch(RecommendationCandidate::operatorReviewRequired)) {
            warnings.add("일부 추천 후보는 운영자 확인 후 고객 안내가 필요합니다.");
        }
        return List.copyOf(warnings);
    }

    private String querySummary(RecommendationAnalysisResult analysis) {
        StructuredInquiry structured = analysis.structuredInquiry();
        List<String> parts = new ArrayList<>();
        if (!structured.intents().isEmpty()) {
            parts.add("의도: " + String.join(", ", structured.intents()));
        }
        if (!structured.productCodes().isEmpty()) {
            parts.add("식별자: " + String.join(", ", structured.productCodes()));
        }
        if (!structured.specs().isEmpty()) {
            parts.add("규격: " + structured.specs().stream()
                    .map(spec -> spec.text())
                    .limit(4)
                    .toList());
        }
        if (!structured.quantities().isEmpty()) {
            parts.add("수량: " + structured.quantities().stream()
                    .map(quantity -> quantity.text())
                    .limit(4)
                    .toList());
        }
        if (parts.isEmpty()) {
            return "고객 원문 기반 추천 요청";
        }
        return String.join(" / ", parts);
    }

    private boolean isExplicitRecommendation(String message) {
        Set<String> tokens = TextNormalizer.tokenSet(message);
        return tokens.stream().anyMatch(EXPLICIT_RECOMMENDATION_TOKENS::contains)
                || containsAny(TextNormalizer.normalize(message), "추천", "대체", "유사", "비슷한", "찾아");
    }

    private boolean containsChemicalCue(String value) {
        String normalized = TextNormalizer.normalize(value);
        return containsAny(normalized, "cas", "msds", "acid", "solution", "시약", "화학", "sigma", "merck");
    }

    private boolean containsAny(String value, String... needles) {
        for (String needle : needles) {
            if (value.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    private void addIfPresent(Set<String> values, String value) {
        if (value != null && !value.isBlank()) {
            values.add(value.trim());
        }
    }
}
