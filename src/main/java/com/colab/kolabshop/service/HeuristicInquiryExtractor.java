package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.ProductMention;
import com.colab.kolabshop.dto.QuantityMention;
import com.colab.kolabshop.dto.SpecMention;
import com.colab.kolabshop.dto.StructuredInquiry;
import com.colab.kolabshop.util.TextNormalizer;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class HeuristicInquiryExtractor {
    private static final Pattern URL_PATTERN = Pattern.compile("(https?://\\S+|www\\.\\S+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern QUANTITY_PATTERN = Pattern.compile(
            "(?<![a-z0-9])(\\d{1,5})\\s*(개|ea|pcs|pc|box|boxes|박스|팩|set|sets|세트|병|통|roll|rolls|롤|case|cases|카톤|봉|매)(?![a-z0-9])",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern SPEC_PATTERN = Pattern.compile(
            "(?<![a-z0-9])(\\d+(?:\\.\\d+)?)\\s*(ml|ul|µl|μl|l|g|kg|mg|mm|cm|m|nm|%|well|wells|홀|구|공)(?![a-z0-9])",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern EMAIL_PATTERN = Pattern.compile("[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}", Pattern.CASE_INSENSITIVE);

    private static final Set<String> ADMIN_TOKENS = Set.of(
            "재고", "납기", "리드타임", "견적", "견적서", "문의", "확인", "부탁", "드립니다",
            "가능", "가능한가요", "가능할까요", "세금계산서", "주문", "요청", "필요", "대행",
            "구매대행", "관련", "제품", "상품", "가격", "단가", "배송", "출고", "결제",
            "사업자", "상호", "이메일", "메일", "url", "링크", "외부", "사이트", "주실", "수량",
            "주세요", "알려주세요", "문의드립니다", "받고", "싶습니다", "하고", "합니다",
            "추천", "추천해줘", "추천해주세요", "대체", "대체품", "유사", "비슷한",
            "찾아줘", "찾아주세요", "찾고", "목적", "용도", "적합", "적합한", "알맞은", "실험"
    );
    private static final Set<String> QUANTITY_UNITS = Set.of(
            "개", "ea", "pcs", "pc", "box", "boxes", "박스", "팩", "set", "sets", "세트",
            "병", "통", "roll", "rolls", "롤", "case", "cases", "카톤", "봉", "매"
    );

    public StructuredInquiry extract(String message, String source) {
        String normalized = TextNormalizer.normalize(message);
        List<String> tokens = TextNormalizer.tokenize(message);
        List<String> urls = extractUrls(message);
        List<String> productCodes = extractProductCodes(tokens);
        List<QuantityMention> quantities = extractQuantities(message);
        List<SpecMention> specs = extractSpecs(message);
        List<String> intents = detectIntents(normalized, tokens, urls, productCodes);
        List<ProductMention> productMentions = extractProductMentions(message, tokens, specs, productCodes, urls);
        List<String> requestedOutputs = requestedOutputs(intents);
        List<String> adminRequests = adminRequests(intents);
        List<String> unclearParts = unclearParts(productMentions, productCodes, urls, intents);

        double confidence = 0.45;
        if (!intents.contains("general_inquiry")) {
            confidence += 0.15;
        }
        if (!productMentions.isEmpty() || !productCodes.isEmpty() || !urls.isEmpty()) {
            confidence += 0.2;
        }
        if (!quantities.isEmpty() || !specs.isEmpty()) {
            confidence += 0.05;
        }

        return new StructuredInquiry(
                message,
                intents,
                productMentions,
                productCodes,
                quantities,
                specs,
                urls,
                requestedOutputs,
                adminRequests,
                unclearParts,
                confidence,
                source
        );
    }

    public boolean hasBillingInfo(String message) {
        String normalized = TextNormalizer.normalize(message);
        return EMAIL_PATTERN.matcher(message).find()
                || normalized.contains("사업자등록")
                || normalized.contains("사업자 번호")
                || normalized.contains("사업자번호")
                || normalized.contains("상호")
                || normalized.contains("담당자");
    }

    private List<String> detectIntents(String normalized, List<String> tokens, List<String> urls, List<String> productCodes) {
        LinkedHashSet<String> intents = new LinkedHashSet<>();
        if (containsAny(normalized, "견적", "견적서", "quote", "quotation", "단가", "가격")) {
            intents.add("quote");
        }
        if (containsAny(normalized, "재고", "stock", "available", "보유")) {
            intents.add("stock_check");
        }
        if (containsAny(normalized, "납기", "리드타임", "leadtime", "lead time", "배송", "출고", "delivery")) {
            intents.add("delivery_check");
        }
        if (containsAny(normalized, "세금계산서", "계산서", "tax invoice", "증빙")) {
            intents.add("tax_invoice");
        }
        if (containsAny(normalized, "구매대행", "대행", "해외사이트", "외부사이트", "외부 링크", "대신 구매")
                || !urls.isEmpty()) {
            intents.add("purchase_agent");
        }
        if (containsAny(normalized, "샘플", "sample", "moq", "최소 주문", "최소주문", "최소 구매", "최소구매",
                "소량", "포장단위", "구매 포장단위")) {
            intents.add("sample_moq");
        }
        if (containsAny(normalized, "주문", "결제", "배송지", "취소", "반품", "교환")) {
            intents.add("order_support");
        }
        if (!productCodes.isEmpty() || tokens.stream().anyMatch(token -> !isAdministrativeToken(token)) || !urls.isEmpty()) {
            intents.add("product_lookup");
        }
        if (intents.isEmpty()) {
            intents.add("general_inquiry");
        }
        return List.copyOf(intents);
    }

    private List<String> extractUrls(String message) {
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        Matcher matcher = URL_PATTERN.matcher(message);
        while (matcher.find()) {
            urls.add(cleanTrailingPunctuation(matcher.group()));
        }
        return List.copyOf(urls);
    }

    private List<String> extractProductCodes(List<String> tokens) {
        LinkedHashSet<String> codes = new LinkedHashSet<>();
        for (String token : tokens) {
            if (TextNormalizer.isCodeLike(token) && !QUANTITY_UNITS.contains(token) && !ADMIN_TOKENS.contains(token)) {
                codes.add(token);
            }
        }
        return List.copyOf(codes);
    }

    private List<QuantityMention> extractQuantities(String message) {
        List<QuantityMention> quantities = new ArrayList<>();
        Matcher matcher = QUANTITY_PATTERN.matcher(message);
        while (matcher.find()) {
            quantities.add(new QuantityMention(matcher.group(), Integer.valueOf(matcher.group(1)), matcher.group(2)));
        }
        return List.copyOf(quantities);
    }

    private List<SpecMention> extractSpecs(String message) {
        List<SpecMention> specs = new ArrayList<>();
        Matcher matcher = SPEC_PATTERN.matcher(message);
        while (matcher.find()) {
            specs.add(new SpecMention(matcher.group(), specType(matcher.group(2))));
        }
        return List.copyOf(specs);
    }

    private List<ProductMention> extractProductMentions(
            String message,
            List<String> tokens,
            List<SpecMention> specs,
            List<String> productCodes,
            List<String> urls
    ) {
        LinkedHashSet<String> productTokens = new LinkedHashSet<>();
        for (String token : tokens) {
            if (isAdministrativeToken(token) || TextNormalizer.isCodeLike(token) || token.matches("\\d+")) {
                continue;
            }
            productTokens.add(token);
        }
        for (SpecMention spec : specs) {
            productTokens.add(TextNormalizer.normalize(spec.text()).replace(" ", ""));
        }

        List<ProductMention> mentions = new ArrayList<>();
        if (!productTokens.isEmpty()) {
            String text = String.join(" ", productTokens.stream().limit(12).toList());
            mentions.add(new ProductMention(text, TextNormalizer.normalize(text), "핵심 제품 토큰"));
        }
        for (String code : productCodes) {
            mentions.add(new ProductMention(code, TextNormalizer.normalize(code), "모델/Cat.No 후보"));
        }
        for (String url : urls) {
            mentions.add(new ProductMention(url, TextNormalizer.normalize(url), "외부 구매 링크"));
        }
        return List.copyOf(mentions);
    }

    private List<String> requestedOutputs(List<String> intents) {
        List<String> outputs = new ArrayList<>();
        if (intents.contains("quote")) {
            outputs.add("견적서");
        }
        if (intents.contains("stock_check")) {
            outputs.add("재고 확인");
        }
        if (intents.contains("delivery_check")) {
            outputs.add("납기 확인");
        }
        if (intents.contains("tax_invoice")) {
            outputs.add("세금계산서");
        }
        if (intents.contains("purchase_agent")) {
            outputs.add("구매대행 가능 여부");
        }
        if (intents.contains("sample_moq")) {
            outputs.add("샘플/MOQ 확인");
        }
        return List.copyOf(outputs);
    }

    private List<String> adminRequests(List<String> intents) {
        List<String> requests = new ArrayList<>();
        if (intents.contains("product_lookup")) {
            requests.add("카탈로그 후보 매칭");
        }
        if (intents.contains("stock_check")) {
            requests.add("실시간 재고 확인");
        }
        if (intents.contains("delivery_check")) {
            requests.add("공급사/창고 납기 확인");
        }
        if (intents.contains("quote")) {
            requests.add("견적 조건 산정");
        }
        if (intents.contains("tax_invoice")) {
            requests.add("세금계산서 발행 조건 확인");
        }
        if (intents.contains("purchase_agent")) {
            requests.add("외부 구매대행 가능성 검토");
        }
        if (intents.contains("sample_moq")) {
            requests.add("샘플 제공 가능 여부와 MOQ 확인");
        }
        return List.copyOf(requests);
    }

    private List<String> unclearParts(
            List<ProductMention> productMentions,
            List<String> productCodes,
            List<String> urls,
            List<String> intents
    ) {
        List<String> parts = new ArrayList<>();
        if (productMentions.isEmpty() && productCodes.isEmpty() && urls.isEmpty()) {
            parts.add("제품 식별 정보");
        }
        if (intents.contains("general_inquiry")) {
            parts.add("문의 의도");
        }
        return List.copyOf(parts);
    }

    private boolean isAdministrativeToken(String token) {
        return token.length() < 2
                || ADMIN_TOKENS.contains(token)
                || QUANTITY_UNITS.contains(token)
                || ADMIN_TOKENS.stream().anyMatch(token::contains);
    }

    private boolean containsAny(String normalized, String... candidates) {
        for (String candidate : candidates) {
            if (normalized.contains(TextNormalizer.normalize(candidate))) {
                return true;
            }
        }
        return false;
    }

    private String specType(String unit) {
        String normalized = TextNormalizer.normalize(unit);
        if (Set.of("ml", "ul", "µl", "μl", "l").contains(normalized)) {
            return "volume";
        }
        if (Set.of("g", "kg", "mg").contains(normalized)) {
            return "weight";
        }
        if (Set.of("mm", "cm", "m", "nm").contains(normalized)) {
            return "length";
        }
        if (Set.of("well", "wells", "홀", "구", "공").contains(normalized)) {
            return "format";
        }
        return "spec";
    }

    private String cleanTrailingPunctuation(String url) {
        return url.replaceAll("[),.;]+$", "");
    }
}
