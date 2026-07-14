package com.colab.kolabshop.util;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class TextNormalizer {
    private static final Pattern TOKEN_PATTERN = Pattern.compile(
            "[a-z0-9]+(?:[./_-][a-z0-9]+)*|[가-힣]+",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern CODE_LIKE_SPEC_PATTERN = Pattern.compile(
            "\\d+(?:\\.\\d+)?(mm|cm|m|ml|ul|µl|μl|l|g|kg|mg|nm|%)",
            Pattern.CASE_INSENSITIVE
    );
    private static final List<Set<String>> ALIAS_GROUPS = List.of(
            Set.of("피펫", "pipet", "pipette", "pipettes"),
            Set.of("팁", "tip", "tips"),
            Set.of("코니칼", "conical", "원심관", "centrifuge", "tube", "tubes"),
            Set.of("튜빙", "튜브", "tubing", "tube", "tubes"),
            Set.of("글러브", "glove", "gloves", "장갑"),
            Set.of("비이커", "beaker", "beakers"),
            Set.of("페트리", "패트리", "petri", "dish", "dishes"),
            Set.of("시린지", "syringe", "syringes"),
            Set.of("필터", "filter", "filters"),
            Set.of("칭량", "평량", "천평", "저울", "weighing", "balance"),
            Set.of("종이", "유산지", "paper", "papers"),
            Set.of("니트릴", "nitrile"),
            Set.of("클린룸", "크린룸", "cleanroom"),
            Set.of("내화학", "chemical-resistant", "chemical", "resistant"),
            Set.of("중형", "medium"),
            Set.of("용매", "solvent", "solvents", "시약", "reagent", "reagents"),
            Set.of("견적", "견적서", "quote", "quotation"),
            Set.of("납기", "리드타임", "leadtime", "lead", "delivery"),
            Set.of("세금계산서", "tax", "invoice")
    );
    private static final Map<String, Set<String>> SYNONYMS = new HashMap<>();

    static {
        for (Set<String> group : ALIAS_GROUPS) {
            Set<String> normalized = new HashSet<>();
            for (String token : group) {
                normalized.add(normalize(token));
            }
            for (String token : normalized) {
                SYNONYMS.put(token, normalized);
            }
        }
    }

    private TextNormalizer() {
    }

    public static String normalize(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .trim();
        return normalized.replaceAll("\\s+", " ");
    }

    public static List<String> tokenize(String text) {
        String normalized = normalize(text);
        if (normalized.isEmpty()) {
            return List.of();
        }
        Matcher matcher = TOKEN_PATTERN.matcher(normalized);
        List<String> tokens = new ArrayList<>();
        while (matcher.find()) {
            String token = simplify(matcher.group());
            if (!token.isEmpty()) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    public static Set<String> tokenSet(String text) {
        return new LinkedHashSet<>(tokenize(text));
    }

    public static Set<String> expand(Collection<String> tokens) {
        Set<String> expanded = new LinkedHashSet<>();
        for (String token : tokens) {
            String simplified = simplify(token);
            if (simplified.isEmpty()) {
                continue;
            }
            expanded.add(simplified);
            expanded.addAll(SYNONYMS.getOrDefault(simplified, Set.of(simplified)));
            for (Map.Entry<String, Set<String>> entry : SYNONYMS.entrySet()) {
                if (!entry.getKey().equals(simplified) && entry.getKey().length() >= 2 && simplified.contains(entry.getKey())) {
                    expanded.addAll(entry.getValue());
                }
            }
        }
        return expanded;
    }

    public static String simplify(String token) {
        if (token == null) {
            return "";
        }
        String simplified = token.trim().toLowerCase(Locale.ROOT);
        simplified = stripKoreanParticle(simplified);
        if (simplified.endsWith("s") && simplified.length() >= 5 && simplified.substring(0, simplified.length() - 1).matches("[a-z0-9]+")) {
            return simplified.substring(0, simplified.length() - 1);
        }
        return simplified;
    }

    private static String stripKoreanParticle(String token) {
        if (!token.matches("[가-힣]{3,}")) {
            return token;
        }
        for (String suffix : List.of("에서", "으로", "에게", "까지", "부터", "을", "를", "은", "는", "이", "가", "에", "로")) {
            if (token.endsWith(suffix) && token.length() > suffix.length() + 1) {
                return token.substring(0, token.length() - suffix.length());
            }
        }
        return token;
    }

    public static boolean isCodeLike(String token) {
        if (token == null || token.length() < 4) {
            return false;
        }
        String normalized = simplify(token);
        if (CODE_LIKE_SPEC_PATTERN.matcher(normalized).matches()) {
            return false;
        }
        int digits = 0;
        int letters = 0;
        for (char character : normalized.toCharArray()) {
            if (Character.isDigit(character)) {
                digits++;
            } else if (Character.isLetter(character)) {
                letters++;
            }
        }
        return digits >= 2 || (digits >= 1 && letters >= 2);
    }

    public static double similarity(String left, String right) {
        String a = normalize(left);
        String b = normalize(right);
        if (a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        int distance = levenshtein(a, b);
        int max = Math.max(a.length(), b.length());
        return Math.max(0.0, 1.0 - (double) distance / max);
    }

    private static int levenshtein(String left, String right) {
        int[] previous = new int[right.length() + 1];
        int[] current = new int[right.length() + 1];
        for (int i = 0; i <= right.length(); i++) {
            previous[i] = i;
        }
        for (int i = 1; i <= left.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= right.length(); j++) {
                int cost = left.charAt(i - 1) == right.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(
                        Math.min(current[j - 1] + 1, previous[j] + 1),
                        previous[j - 1] + cost
                );
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[right.length()];
    }
}
