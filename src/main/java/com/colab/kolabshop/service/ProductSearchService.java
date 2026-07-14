package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.OptionHit;
import com.colab.kolabshop.dto.ProductHit;
import com.colab.kolabshop.dto.RecommendationEvidence;
import com.colab.kolabshop.model.KnowledgeBase;
import com.colab.kolabshop.model.Product;
import com.colab.kolabshop.model.RecommendationChunk;
import com.colab.kolabshop.model.RecommendationDocument;
import com.colab.kolabshop.model.VectorSearchHit;
import com.colab.kolabshop.util.TextNormalizer;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ProductSearchService {
    private static final Set<String> CONICAL_TOKENS = Set.of("코니칼", "conical", "원심관", "centrifuge");
    private static final Set<String> CONICAL_PRODUCT_TOKENS = Set.of(
            "코니칼 튜브", "코니칼튜브", "conical tube", "conical tubes", "centrifuge tube", "centrifuge tubes", "원심관"
    );
    private static final Set<String> RACK_TOKENS = Set.of(
            "rack", "racks", "튜브 랙", "튜브랙", "랙", "holder", "holders", "stand", "거치대", "스탠드"
    );
    private static final Set<String> HEATING_BLOCK_TOKENS = Set.of(
            "dry bath", "heating block", "드라이배스", "히팅블럭", "히팅 블럭"
    );
    private static final Set<String> GLOVE_TOKENS = Set.of("글러브", "glove", "장갑");
    private static final Set<String> SHOE_COVER_TOKENS = Set.of(
            "슈즈커버", "슈즈 커버", "shoe cover", "shoe covers", "shoes cover"
    );
    private static final Set<String> CLEANROOM_TOKENS = Set.of("클린룸", "크린룸", "cleanroom");
    private static final Set<String> CHEMICAL_RESISTANT_TOKENS = Set.of("내화학", "chemical-resistant", "chemical", "resistant");
    private static final Set<String> MEDIUM_SIZE_TOKENS = Set.of("중형", "medium");
    private static final Set<String> HPLC_TOKENS = Set.of("hplc");
    private static final Set<String> SOLVENT_QUERY_TOKENS = Set.of("용매", "solvent");
    private static final Set<String> SOLVENT_CONTENT_TOKENS = Set.of(
            "acetone", "acetonitrile", "methanol", "ethanol", "isopropanol", "dmso", "solution", "용매"
    );
    private static final Set<String> LABWARE_TOKENS = Set.of("큐벳", "cuvette", "석영셀", "cell");
    private static final Set<String> MAGNETIC_STIR_BAR_TOKENS = Set.of(
            "마그네틱바", "magnetic stir bar", "stir bar", "팔면체형", "octagonal"
    );
    private static final Set<String> STIRRER_EQUIPMENT_TOKENS = Set.of(
            "stirrer", "교반기", "자력 교반기", "hotplate", "hotplate stirrer"
    );
    private static final Set<String> QUARTZ_CELL_TOKENS = Set.of(
            "석영셀", "quartz", "quartz cell", "quartz cuvette"
    );
    private static final Set<String> CUVETTE_TOKENS = Set.of("큐벳", "cuvette", "셀");
    private static final Set<String> OVERHEAD_STIRRER_TOKENS = Set.of(
            "overhead", "오버헤드", "오버헤드스터러", "dc motor", "dc모터", "30l"
    );
    private static final Set<String> FLASK_MIXER_TOKENS = Set.of(
            "laboratory flask mixer", "flask mixer", "플라스크 믹서", "플라스크믹서", "lm100", "lm200"
    );
    private static final Set<String> NON_MIXER_FLASK_TOKENS = Set.of(
            "cell culture flask", "culture flask", "canted neck", "플라스크", "rack", "racks", "conical bottom"
    );
    private static final Set<String> SEARCH_STOPWORDS = Set.of(
            "재고", "납기", "리드타임", "견적", "견적서", "문의", "확인", "부탁",
            "드립니다", "가능", "가능한가요", "가능할까요", "세금계산서", "주문",
            "요청", "필요", "대행", "구매대행", "관련", "제품", "상품", "가격",
            "샘플", "sample", "moq", "최소", "최소주문", "포장단위",
            "추천", "추천해줘", "추천해주세요", "대체", "대체품", "유사",
            "비슷한", "찾아줘", "찾아주세요", "찾고", "목적", "용도", "적합",
            "적합한", "알맞은", "실험", "사용", "사용할", "쓸"
    );

    private final KnowledgeBaseService knowledgeBaseService;
    private final RecommendationIndexingService indexingService;
    private final RecommendationEmbeddingService embeddingService;

    public ProductSearchService(
            KnowledgeBaseService knowledgeBaseService,
            RecommendationIndexingService indexingService,
            RecommendationEmbeddingService embeddingService
    ) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.indexingService = indexingService;
        this.embeddingService = embeddingService;
    }

    public List<ProductHit> search(String query, int limit) {
        SearchInput input = SearchInput.from(query, embeddingService);
        if (input.normalizedQuery().isEmpty()) {
            return List.of();
        }

        KnowledgeBase knowledgeBase = knowledgeBaseService.getKnowledgeBase();
        Map<String, Double> vectorSimilarities = vectorSimilarities(input.queryEmbedding(), limit);
        Map<String, AggregatedProduct> aggregated = new LinkedHashMap<>();
        for (RecommendationChunk chunk : indexingService.chunks()) {
            RecommendationDocument document = indexingService.documentById(chunk.docId()).orElse(null);
            if (document == null) {
                continue;
            }
            Product product = knowledgeBase.products().get(document.itemId());
            if (product == null) {
                continue;
            }
            Score score = score(document, chunk, input, vectorSimilarities.getOrDefault(chunk.chunkId(), 0.0));
            if (score.value() <= 0) {
                continue;
            }
            aggregated.computeIfAbsent(document.itemId(), ignored -> new AggregatedProduct(product))
                    .add(document, chunk, score);
        }

        return aggregated.values().stream()
                .sorted(Comparator
                        .comparing(AggregatedProduct::exactIdentifierMatch).reversed()
                        .thenComparing(Comparator.comparingDouble(AggregatedProduct::finalScore).reversed())
                        .thenComparing(Comparator.comparingInt(AggregatedProduct::popularity).reversed())
                        .thenComparing(AggregatedProduct::soldOut))
                .limit(Math.max(1, limit))
                .map(AggregatedProduct::toProductHit)
                .toList();
    }

    private Map<String, Double> vectorSimilarities(double[] queryEmbedding, int limit) {
        Map<String, Double> similarities = new LinkedHashMap<>();
        int vectorLimit = Math.max(120, Math.max(1, limit) * 80);
        for (VectorSearchHit hit : indexingService.vectorSearch(queryEmbedding, vectorLimit)) {
            similarities.put(hit.chunkId(), hit.similarity());
        }
        return similarities;
    }

    private Score score(RecommendationDocument document, RecommendationChunk chunk, SearchInput input, double vectorSimilarity) {
        double score = 0.0;
        boolean exactIdentifierMatch = false;
        LinkedHashSet<String> reasons = new LinkedHashSet<>();
        LinkedHashSet<String> matchedFields = new LinkedHashSet<>();

        for (String code : input.codeTokens()) {
            if (document.identifierValues().contains(code)) {
                score += 80;
                exactIdentifierMatch = true;
                reasons.add("Cat.No/모델/상품 식별자 정확 일치");
                matchedFields.add("identifier");
            } else if (document.identifierText().contains(code)) {
                score += 45;
                reasons.add("Cat.No/모델/상품 식별자 부분 일치");
                matchedFields.add("identifier");
            }
        }

        if (!input.normalizedQuery().isBlank() && document.identifierText().contains(input.normalizedQuery())) {
            score += 26;
            reasons.add("상품/옵션 식별자 직접 일치");
            matchedFields.add("identifier");
        }

        if (document.normalizedProductName().contains(input.normalizedQuery())) {
            score += 22;
            reasons.add("상품명 직접 일치");
            matchedFields.add("product_name");
        } else if (chunk.normalizedContent().contains(input.normalizedQuery())
                || document.normalizedContent().contains(input.normalizedQuery())) {
            score += document.optionDocument() ? 14 : 10;
            reasons.add(document.optionDocument() ? "옵션 청크 직접 일치" : "상품 청크 직접 일치");
            matchedFields.add("chunk:" + chunk.chunkType());
        }

        int tokenMatches = 0;
        for (String token : input.expandedTokens()) {
            if (chunk.tokens().contains(token) || document.tokens().contains(token)) {
                score += document.optionDocument() ? 4.5 : 3.0;
                tokenMatches++;
            }
        }
        if (!input.baseTokens().isEmpty() && input.baseTokens().stream()
                .filter(token -> token.length() >= 2)
                .allMatch(token -> chunk.normalizedContent().contains(token) || document.normalizedContent().contains(token))) {
            score += 10;
            reasons.add("핵심 토큰 모두 포함");
            matchedFields.add("content");
        } else if (tokenMatches > 0) {
            reasons.add("핵심 토큰 " + tokenMatches + "개 매칭");
            matchedFields.add("content");
        }

        boolean shouldUseFuzzySimilarity = score > 0 || vectorSimilarity >= 0.18;
        if (shouldUseFuzzySimilarity) {
            double nameSimilarity = TextNormalizer.similarity(input.normalizedQuery(), truncate(document.normalizedProductName(), 200));
            if (nameSimilarity >= 0.58) {
                score += nameSimilarity * 8;
                reasons.add("상품명 유사도 매칭");
                matchedFields.add("product_name");
            }

            double contentSimilarity = TextNormalizer.similarity(input.normalizedQuery(), truncate(chunk.normalizedContent(), 260));
            if (contentSimilarity >= 0.48) {
                score += contentSimilarity * 5;
                reasons.add("청크 유사도 매칭");
                matchedFields.add("content");
            }
        }

        if (score > 0 && vectorSimilarity >= 0.18) {
            score += vectorSimilarity * 12;
            reasons.add("임베딩 벡터 유사도 매칭");
            matchedFields.add("vector_embedding");
            matchedFields.add("vector_database");
        }

        if (document.optionDocument() && score > 0) {
            score += 3;
            reasons.add("옵션 단위 추천 문서 매칭");
            matchedFields.add("option_document");
        }

        if (input.hasConicalCue()) {
            if (containsAnyToken(document, chunk, CONICAL_PRODUCT_TOKENS)) {
                score += 36;
                reasons.add("코니칼 튜브/원심관 제품 단서 매칭");
                matchedFields.add("content");
            } else if (containsAnyToken(document, chunk, CONICAL_TOKENS)) {
                score += 16;
                reasons.add("코니칼/원심관 목적 단서 매칭");
                matchedFields.add("content");
            } else {
                score -= 14;
            }
            if (containsAnyToken(document, chunk, HEATING_BLOCK_TOKENS)) {
                score -= 24;
            }
            if (!input.hasRackCue() && isRackOrHolderProduct(document)) {
                score -= 34;
            }
        }

        if (input.hasShoeCoverCue()) {
            if (containsAnyToken(document, chunk, SHOE_COVER_TOKENS)) {
                score += 42;
                reasons.add("슈즈커버/PPE subtype 단서 매칭");
                matchedFields.add("content");
            } else if (containsAnyToken(document, chunk, GLOVE_TOKENS)
                    || containsAnyToken(document, chunk, CLEANROOM_TOKENS)
                    || containsAnyToken(document, chunk, Set.of("filter", "필터"))) {
                score -= 14;
            }
        }

        if (input.hasCleanroomCue()) {
            if (containsAnyToken(document, chunk, CLEANROOM_TOKENS)) {
                score += 18;
                reasons.add("클린룸 사용 환경 단서 매칭");
                matchedFields.add("content");
            } else if (containsAnyToken(document, chunk, GLOVE_TOKENS)) {
                score -= 6;
            }
        }

        if (input.hasChemicalResistantCue()) {
            if (containsAnyToken(document, chunk, CHEMICAL_RESISTANT_TOKENS)) {
                score += 18;
                reasons.add("내화학 조건 단서 매칭");
                matchedFields.add("content");
            } else if (containsAnyToken(document, chunk, GLOVE_TOKENS)) {
                score -= 6;
            }
        }

        if (input.hasMediumSizeCue()) {
            if (containsMediumSize(document, chunk)) {
                score += 8;
                reasons.add("중형(M) 규격 단서 매칭");
                matchedFields.add("content");
            } else if (containsAnyToken(document, chunk, GLOVE_TOKENS)) {
                score -= 2;
            }
        }

        if (input.hasSolventCue()) {
            if (isReagentCategory(document)) {
                score += 18;
                reasons.add("시약/용매 카테고리 단서 매칭");
                matchedFields.add("category");
            }
            if (containsAnyToken(document, chunk, SOLVENT_CONTENT_TOKENS)) {
                score += 16;
                reasons.add("용매명/시약 단서 매칭");
                matchedFields.add("content");
            } else if (containsAnyToken(document, chunk, LABWARE_TOKENS) || document.categoryId().startsWith("c0b")) {
                score -= 10;
            }
            if (input.hasHplcCue() && isReagentCategory(document)) {
                score += 6;
                reasons.add("HPLC 시약 후보 단서 매칭");
                matchedFields.add("category");
            }
        }

        if (input.hasMagneticStirBarCue()) {
            if (containsAnyToken(document, chunk, MAGNETIC_STIR_BAR_TOKENS)) {
                score += 28;
                reasons.add("마그네틱바/팔면체형 단서 매칭");
                matchedFields.add("content");
            } else if (containsAnyToken(document, chunk, STIRRER_EQUIPMENT_TOKENS)) {
                score -= 10;
            }
        }

        if (input.hasQuartzCuvetteCue()) {
            if (containsAnyToken(document, chunk, QUARTZ_CELL_TOKENS)) {
                score += 30;
                reasons.add("UV/석영셀 측정 단서 매칭");
                matchedFields.add("content");
            } else if (containsAnyToken(document, chunk, CUVETTE_TOKENS)) {
                score -= 6;
            }
        }

        if (input.hasOverheadStirrerCue()) {
            if (containsAnyToken(document, chunk, OVERHEAD_STIRRER_TOKENS)) {
                score += 26;
                reasons.add("오버헤드스터러/30L/DC 모터 단서 매칭");
                matchedFields.add("content");
            } else if (containsAnyToken(document, chunk, STIRRER_EQUIPMENT_TOKENS)
                    || containsAnyToken(document, chunk, MAGNETIC_STIR_BAR_TOKENS)) {
                score -= 6;
            }
        }

        if (input.hasFlaskMixerCue()) {
            if (containsAnyToken(document, chunk, FLASK_MIXER_TOKENS)) {
                score += 42;
                reasons.add("플라스크 믹서 장비 단서 매칭");
                matchedFields.add("content");
                if (input.normalizedQuery().contains("디지털") && containsAnyToken(document, chunk, Set.of("lm200", "digital", "디지털"))) {
                    score += 8;
                    reasons.add("디지털 플라스크 믹서 단서 매칭");
                }
            } else if (containsAnyToken(document, chunk, NON_MIXER_FLASK_TOKENS)
                    || containsAnyToken(document, chunk, CONICAL_TOKENS)) {
                score -= 16;
            }
        }

        for (String volumeMl : input.volumeMlValues()) {
            if (containsVolumeMl(document, chunk, volumeMl)) {
                score += 14;
                reasons.add(volumeMl + "ml 용량 단서 매칭");
                matchedFields.add("content");
            }
        }

        if (score > 0) {
            score += Math.min(4.5, Math.log1p(document.popularity()));
        }
        return new Score(round(score), exactIdentifierMatch, round(vectorSimilarity), List.copyOf(reasons), List.copyOf(matchedFields));
    }

    private boolean containsAnyToken(RecommendationDocument document, RecommendationChunk chunk, Set<String> tokens) {
        for (String token : tokens) {
            if (chunk.tokens().contains(token)
                    || document.tokens().contains(token)
                    || chunk.normalizedContent().contains(token)
                    || document.normalizedContent().contains(token)) {
                return true;
            }
        }
        return false;
    }

    private boolean isRackOrHolderProduct(RecommendationDocument document) {
        String identity = TextNormalizer.normalize(String.join(" ",
                document.productName(),
                document.categoryName(),
                document.optionDescription()
        ));
        for (String token : RACK_TOKENS) {
            if (identity.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private boolean isReagentCategory(RecommendationDocument document) {
        return document.categoryId().startsWith("a");
    }

    private boolean containsMediumSize(RecommendationDocument document, RecommendationChunk chunk) {
        String compact = (chunk.normalizedContent() + " " + document.normalizedContent())
                .replace(" ", "")
                .toLowerCase();
        return compact.contains("중형")
                || compact.contains("(m)")
                || compact.contains("사이즈:m")
                || compact.contains("size:m")
                || containsAnyToken(document, chunk, MEDIUM_SIZE_TOKENS);
    }

    private boolean containsVolumeMl(RecommendationDocument document, RecommendationChunk chunk, String volumeMl) {
        String compact = (chunk.normalizedContent() + " " + document.normalizedContent()).replace(" ", "");
        return compact.contains(volumeMl + "ml")
                || compact.contains("ml):" + volumeMl)
                || compact.contains("용량(ml):" + volumeMl)
                || compact.contains("용량:" + volumeMl + "ml");
    }

    private String truncate(String value, int limit) {
        return value.length() <= limit ? value : value.substring(0, limit);
    }

    private double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record SearchInput(
            String normalizedQuery,
            List<String> rawTokens,
            List<String> baseTokens,
            Set<String> expandedTokens,
            List<String> codeTokens,
            double[] queryEmbedding,
            boolean hasConicalCue,
            boolean hasCleanroomCue,
            boolean hasChemicalResistantCue,
            boolean hasMediumSizeCue,
            boolean hasHplcCue,
            boolean hasSolventCue,
            boolean hasMagneticStirBarCue,
            boolean hasQuartzCuvetteCue,
            boolean hasOverheadStirrerCue,
            boolean hasShoeCoverCue,
            boolean hasFlaskMixerCue,
            boolean hasRackCue,
            List<String> volumeMlValues
    ) {
        private static SearchInput from(String query, RecommendationEmbeddingService embeddingService) {
            List<String> rawTokens = TextNormalizer.tokenize(query);
            List<String> baseTokens = rawTokens.stream()
                    .filter(token -> !SEARCH_STOPWORDS.contains(token))
                    .toList();
            String normalizedQuery = baseTokens.isEmpty()
                    ? TextNormalizer.normalize(query)
                    : String.join(" ", baseTokens);
            Set<String> expandedTokens = TextNormalizer.expand(baseTokens);
            List<String> codeTokens = rawTokens.stream()
                    .filter(TextNormalizer::isCodeLike)
                    .map(TextNormalizer::normalize)
                    .distinct()
                    .toList();
            double[] queryEmbedding = embeddingService.embed(normalizedQuery);
            boolean hasConicalCue = expandedTokens.stream().anyMatch(CONICAL_TOKENS::contains);
            boolean hasCleanroomCue = containsAny(expandedTokens, CLEANROOM_TOKENS);
            boolean hasChemicalResistantCue = containsAny(expandedTokens, CHEMICAL_RESISTANT_TOKENS)
                    || normalizedQuery.contains("내화학");
            boolean hasMediumSizeCue = containsAny(expandedTokens, MEDIUM_SIZE_TOKENS)
                    || normalizedQuery.contains("중형")
                    || normalizedQuery.contains("사이즈 m");
            boolean hasHplcCue = containsAny(expandedTokens, HPLC_TOKENS);
            boolean hasSolventCue = containsAny(expandedTokens, SOLVENT_QUERY_TOKENS);
            boolean hasMagneticStirBarCue = normalizedQuery.contains("마그네틱바")
                    || normalizedQuery.contains("stir bar")
                    || normalizedQuery.contains("팔면체형")
                    || normalizedQuery.contains("octagonal");
            boolean hasQuartzCuvetteCue = normalizedQuery.contains("석영셀")
                    || normalizedQuery.contains("quartz")
                    || (normalizedQuery.contains("uv") && (normalizedQuery.contains("큐벳") || normalizedQuery.contains("cuvette")));
            boolean hasOverheadStirrerCue = normalizedQuery.contains("오버헤드")
                    || normalizedQuery.contains("overhead")
                    || (normalizedQuery.contains("30l") && normalizedQuery.contains("dc") && normalizedQuery.contains("stirrer"));
            boolean hasShoeCoverCue = normalizedQuery.contains("슈즈커버")
                    || normalizedQuery.contains("슈즈 커버")
                    || normalizedQuery.contains("shoe cover")
                    || normalizedQuery.contains("바닥 오염");
            boolean hasFlaskMixerCue = normalizedQuery.contains("flask mixer")
                    || normalizedQuery.contains("플라스크 믹서")
                    || normalizedQuery.contains("플라스크믹서")
                    || (normalizedQuery.contains("플라스크") && (normalizedQuery.contains("mixer") || normalizedQuery.contains("믹서") || normalizedQuery.contains("섞")));
            boolean hasRackCue = containsAny(expandedTokens, RACK_TOKENS)
                    || normalizedQuery.contains("튜브 랙")
                    || normalizedQuery.contains("튜브랙")
                    || normalizedQuery.contains("거치대");
            List<String> volumeMlValues = rawTokens.stream()
                    .map(TextNormalizer::normalize)
                    .filter(token -> token.matches("\\d+(?:\\.\\d+)?ml"))
                    .map(token -> token.substring(0, token.length() - 2))
                    .distinct()
                    .toList();
            return new SearchInput(
                    normalizedQuery,
                    rawTokens,
                    baseTokens,
                    expandedTokens,
                    codeTokens,
                    queryEmbedding,
                    hasConicalCue,
                    hasCleanroomCue,
                    hasChemicalResistantCue,
                    hasMediumSizeCue,
                    hasHplcCue,
                    hasSolventCue,
                    hasMagneticStirBarCue,
                    hasQuartzCuvetteCue,
                    hasOverheadStirrerCue,
                    hasShoeCoverCue,
                    hasFlaskMixerCue,
                    hasRackCue,
                    volumeMlValues
            );
        }

        private static boolean containsAny(Set<String> tokens, Set<String> expected) {
            for (String token : tokens) {
                if (expected.contains(token)) {
                    return true;
                }
            }
            return false;
        }
    }

    private record Score(
            double value,
            boolean exactIdentifierMatch,
            double vectorSimilarity,
            List<String> reasons,
            List<String> matchedFields
    ) {
    }

    private record ScoredChunk(RecommendationDocument document, RecommendationChunk chunk, Score score) {
    }

    private class AggregatedProduct {
        private final Product product;
        private final List<ScoredChunk> scoredChunks = new ArrayList<>();
        private final LinkedHashSet<String> reasons = new LinkedHashSet<>();
        private double topScore;
        private double supportScore;
        private boolean exactIdentifierMatch;

        private AggregatedProduct(Product product) {
            this.product = product;
        }

        private void add(RecommendationDocument document, RecommendationChunk chunk, Score score) {
            scoredChunks.add(new ScoredChunk(document, chunk, score));
            reasons.addAll(score.reasons());
            if (score.value() > topScore) {
                supportScore += topScore * 0.12;
                topScore = score.value();
            } else {
                supportScore += score.value() * 0.12;
            }
            exactIdentifierMatch = exactIdentifierMatch || score.exactIdentifierMatch();
        }

        private boolean exactIdentifierMatch() {
            return exactIdentifierMatch;
        }

        private double finalScore() {
            return round(topScore + Math.min(4.0, supportScore));
        }

        private int popularity() {
            return product.popularity();
        }

        private boolean soldOut() {
            return product.soldOut() || product.stockQty() <= 0;
        }

        private ProductHit toProductHit() {
            List<ScoredChunk> orderedChunks = scoredChunks.stream()
                    .sorted(Comparator.comparingDouble((ScoredChunk value) -> value.score().value()).reversed())
                    .toList();
            List<OptionHit> options = optionHits(orderedChunks);
            List<RecommendationEvidence> evidence = orderedChunks.stream()
                    .map(this::evidence)
                    .distinct()
                    .limit(5)
                    .toList();
            return new ProductHit(
                    product.itemId(),
                    product.name(),
                    product.categoryName(),
                    product.maker(),
                    product.brand(),
                    product.model(),
                    product.price(),
                    product.stockQty(),
                    soldOut(),
                    product.popularity(),
                    finalScore(),
                    List.copyOf(reasons),
                    options,
                    evidence
            );
        }

        private List<OptionHit> optionHits(List<ScoredChunk> orderedChunks) {
            Map<String, OptionHit> byOption = new LinkedHashMap<>();
            for (ScoredChunk scored : orderedChunks) {
                RecommendationDocument document = scored.document();
                if (!document.optionDocument()) {
                    continue;
                }
                String optionKey = document.itemId() + "|" + document.optionId() + "|" + document.catNo() + "|" + document.model();
                byOption.putIfAbsent(optionKey, optionHit(scored));
                if (byOption.size() >= 3) {
                    break;
                }
            }
            return List.copyOf(byOption.values());
        }

        private OptionHit optionHit(ScoredChunk scored) {
            RecommendationDocument document = scored.document();
            return new OptionHit(
                    document.optionId(),
                    document.catNo(),
                    document.model(),
                    document.optionDescription(),
                    document.unit(),
                    document.price(),
                    document.stockQty(),
                    scored.score().value()
            );
        }

        private RecommendationEvidence evidence(ScoredChunk scored) {
            RecommendationDocument document = scored.document();
            RecommendationChunk chunk = scored.chunk();
            return new RecommendationEvidence(
                    document.docId(),
                    document.docType(),
                    chunk.chunkId(),
                    chunk.chunkType(),
                    document.itemId(),
                    document.optionId(),
                    document.catNo(),
                    document.model(),
                    document.sourceType(),
                    chunk.contentHash(),
                    chunk.embeddingModel(),
                    indexingService.vectorStoreType(),
                    scored.score().vectorSimilarity(),
                    scored.score().matchedFields()
            );
        }
    }
}
