package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.OptionHit;
import com.colab.kolabshop.dto.ProductHit;
import com.colab.kolabshop.model.KnowledgeBase;
import com.colab.kolabshop.model.Product;
import com.colab.kolabshop.model.ProductOption;
import com.colab.kolabshop.util.TextNormalizer;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class ProductSearchService {
    private static final Set<String> SEARCH_STOPWORDS = Set.of(
            "재고", "납기", "리드타임", "견적", "견적서", "문의", "확인", "부탁",
            "드립니다", "가능", "가능한가요", "가능할까요", "세금계산서", "주문",
            "요청", "필요", "대행", "구매대행", "관련", "제품", "상품", "가격"
    );

    private final KnowledgeBaseService knowledgeBaseService;

    public ProductSearchService(KnowledgeBaseService knowledgeBaseService) {
        this.knowledgeBaseService = knowledgeBaseService;
    }

    public List<ProductHit> search(String query, int limit) {
        String normalized = TextNormalizer.normalize(query);
        if (normalized.isEmpty()) {
            return List.of();
        }
        KnowledgeBase knowledgeBase = knowledgeBaseService.getKnowledgeBase();
        List<ScoredProduct> scoredProducts = new ArrayList<>();
        for (Product product : knowledgeBase.products().values()) {
            Score score = score(product, query);
            if (score.value() <= 0) {
                continue;
            }
            ProductHit hit = new ProductHit(
                    product.itemId(),
                    product.name(),
                    product.categoryName(),
                    product.maker(),
                    product.brand(),
                    product.model(),
                    product.price(),
                    product.stockQty(),
                    product.soldOut(),
                    product.popularity(),
                    round(score.value()),
                    score.reasons(),
                    score.options()
            );
            scoredProducts.add(new ScoredProduct(score.value(), product.popularity(), product.soldOut(), hit));
        }

        scoredProducts.sort((left, right) -> {
            int scoreCompare = Double.compare(right.score(), left.score());
            if (scoreCompare != 0) {
                return scoreCompare;
            }
            int popularityCompare = Integer.compare(right.popularity(), left.popularity());
            if (popularityCompare != 0) {
                return popularityCompare;
            }
            return Boolean.compare(left.soldOut(), right.soldOut());
        });

        return scoredProducts.stream()
                .limit(Math.max(1, limit))
                .map(ScoredProduct::hit)
                .toList();
    }

    private Score score(Product product, String query) {
        List<String> rawTokens = TextNormalizer.tokenize(query);
        List<String> baseTokens = rawTokens.stream()
                .filter(token -> !SEARCH_STOPWORDS.contains(token))
                .toList();
        String normalizedQuery = baseTokens.isEmpty() ? TextNormalizer.normalize(query) : String.join(" ", baseTokens);
        Set<String> expandedTokens = TextNormalizer.expand(baseTokens);

        if (normalizedQuery.isEmpty()) {
            return new Score(0.0, List.of(), List.of());
        }

        double score = 0.0;
        List<String> reasons = new ArrayList<>();

        if (normalizedQuery.equals(product.identifierText())) {
            score += 40;
            reasons.add("상품/옵션 식별자 정확 일치");
        } else if (product.identifierText().contains(normalizedQuery)) {
            score += 26;
            reasons.add("상품/옵션 식별자 부분 일치");
        }

        if (product.normalizedName().contains(normalizedQuery)) {
            score += 22;
            reasons.add("상품명 직접 일치");
        } else if (product.normalizedText().contains(normalizedQuery)) {
            score += 10;
            reasons.add("상품 설명 직접 일치");
        }

        int tokenMatches = 0;
        for (String token : expandedTokens) {
            if (product.nameTokens().contains(token)) {
                score += 6;
                tokenMatches++;
            } else if (product.bodyTokens().contains(token)) {
                score += 3;
                tokenMatches++;
            } else if (product.allTokens().contains(token)) {
                score += 2;
                tokenMatches++;
            }
        }

        if (!baseTokens.isEmpty() && baseTokens.stream()
                .filter(token -> token.length() >= 2)
                .allMatch(product.normalizedText()::contains)) {
            score += 8;
            reasons.add("핵심 토큰 모두 포함");
        } else if (tokenMatches > 0) {
            reasons.add("핵심 토큰 " + tokenMatches + "개 매칭");
        }

        if (baseTokens.stream().anyMatch(token -> TextNormalizer.isCodeLike(token) && product.identifierText().contains(token))) {
            score += 16;
            reasons.add("모델/카탈로그 코드 매칭");
        }

        double similarity = TextNormalizer.similarity(normalizedQuery, truncate(product.normalizedName(), 200));
        if (similarity >= 0.58) {
            score += similarity * 8;
            reasons.add("상품명 유사도 매칭");
        }

        List<OptionScore> optionScores = scoreOptions(product, normalizedQuery, baseTokens, expandedTokens);
        if (!optionScores.isEmpty()) {
            score += optionScores.getFirst().score();
            reasons.add("옵션 상세 매칭");
        }

        score += Math.min(4.5, Math.log1p(product.popularity()));
        List<OptionHit> options = optionScores.stream()
                .limit(3)
                .map(OptionScore::hit)
                .toList();
        return new Score(score, reasons, options);
    }

    private List<OptionScore> scoreOptions(Product product, String normalizedQuery, List<String> baseTokens, Set<String> expandedTokens) {
        List<OptionScore> optionScores = new ArrayList<>();
        for (ProductOption option : product.options()) {
            double optionScore = 0.0;
            if (!normalizedQuery.isEmpty() && option.normalizedText().contains(normalizedQuery)) {
                optionScore += 18;
            }

            Set<String> deduped = new LinkedHashSet<>(expandedTokens);
            for (String token : deduped) {
                if (option.tokens().contains(token)) {
                    optionScore += 5;
                }
            }

            if (baseTokens.stream().anyMatch(token -> TextNormalizer.isCodeLike(token) && option.normalizedText().contains(token))) {
                optionScore += 18;
            }

            double similarity = TextNormalizer.similarity(normalizedQuery, truncate(option.normalizedText(), 200));
            if (similarity >= 0.58) {
                optionScore += similarity * 8;
            }

            if (optionScore > 0) {
                optionScores.add(new OptionScore(optionScore, new OptionHit(
                        option.catno(),
                        option.model(),
                        option.description(),
                        option.unit(),
                        option.price(),
                        option.stockQty(),
                        round(optionScore)
                )));
            }
        }
        optionScores.sort(Comparator.comparingDouble(OptionScore::score).reversed());
        return optionScores;
    }

    private String truncate(String value, int limit) {
        return value.length() <= limit ? value : value.substring(0, limit);
    }

    private double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record Score(double value, List<String> reasons, List<OptionHit> options) {
    }

    private record OptionScore(double score, OptionHit hit) {
    }

    private record ScoredProduct(double score, int popularity, boolean soldOut, ProductHit hit) {
    }
}
