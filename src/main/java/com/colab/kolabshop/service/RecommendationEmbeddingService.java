package com.colab.kolabshop.service;

import com.colab.kolabshop.util.TextNormalizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class RecommendationEmbeddingService {
    private static final Pattern VOLUME_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)(ml|ul|µl|μl|l)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ALNUM_KOREAN_PATTERN = Pattern.compile("[a-z0-9가-힣]+", Pattern.CASE_INSENSITIVE);

    private final String modelId;
    private final int dimensions;

    public RecommendationEmbeddingService(
            @Value("${kolab.rag.embedding.model:local-hash-token-v1}") String modelId,
            @Value("${kolab.rag.embedding.dimension:256}") int dimensions
    ) {
        this.modelId = normalizeModel(modelId);
        this.dimensions = clamp(dimensions, 64, 1024);
    }

    public String modelId() {
        return modelId;
    }

    public int dimensions() {
        return dimensions;
    }

    public double[] embed(String text) {
        List<String> tokens = TextNormalizer.tokenize(text);
        Set<String> terms = new LinkedHashSet<>();

        double[] vector = new double[dimensions];
        addTokens(vector, terms, tokens, 1.0);

        if (modelId.equals("local-hash-subword-v2") || modelId.equals("local-hash-subword-v3")) {
            addTokens(vector, terms, new ArrayList<>(TextNormalizer.expand(tokens)), 1.15);
            addNgrams(vector, terms, tokens, 2, 1.1);
            addNgrams(vector, terms, tokens, 3, 0.8);
            addNormalizedSpecTerms(vector, terms, text, 1.25);
            addCharacterNgrams(vector, terms, text, 3, modelId.equals("local-hash-subword-v3") ? 5 : 4, 0.35);
        } else {
            addTokens(vector, terms, new ArrayList<>(TextNormalizer.expand(tokens)), 1.0);
            addNgrams(vector, terms, tokens, 2, 1.0);
        }
        normalize(vector);
        return vector;
    }

    public double cosineSimilarity(double[] left, double[] right) {
        if (left == null || right == null || left.length == 0 || right.length == 0 || left.length != right.length) {
            return 0.0;
        }
        double dot = 0.0;
        double leftNorm = 0.0;
        double rightNorm = 0.0;
        for (int index = 0; index < left.length; index++) {
            dot += left[index] * right[index];
            leftNorm += left[index] * left[index];
            rightNorm += right[index] * right[index];
        }
        if (leftNorm == 0.0 || rightNorm == 0.0) {
            return 0.0;
        }
        return dot / (Math.sqrt(leftNorm) * Math.sqrt(rightNorm));
    }

    private void addTokens(double[] vector, Set<String> seenTerms, List<String> tokens, double weight) {
        for (String token : tokens) {
            addTerm(vector, seenTerms, token, weight);
        }
    }

    private void addNgrams(double[] vector, Set<String> seenTerms, List<String> tokens, int size, double weight) {
        if (tokens.size() < size) {
            return;
        }
        List<String> cleanTokens = new ArrayList<>(tokens);
        for (int index = 0; index <= cleanTokens.size() - size; index++) {
            addTerm(vector, seenTerms, String.join("_", cleanTokens.subList(index, index + size)), weight);
        }
    }

    private void addNormalizedSpecTerms(double[] vector, Set<String> seenTerms, String text, double weight) {
        String normalized = TextNormalizer.normalize(text);
        Matcher matcher = VOLUME_PATTERN.matcher(normalized);
        while (matcher.find()) {
            String amount = matcher.group(1).replaceAll("\\.0$", "");
            String unit = matcher.group(2).toLowerCase(Locale.ROOT)
                    .replace("µ", "u")
                    .replace("μ", "u");
            addTerm(vector, seenTerms, amount + unit, weight);
            addTerm(vector, seenTerms, amount + "_" + unit, weight);
            addTerm(vector, seenTerms, "volume_" + amount + "_" + unit, weight);
        }
    }

    private void addCharacterNgrams(
            double[] vector,
            Set<String> seenTerms,
            String text,
            int minSize,
            int maxSize,
            double weight
    ) {
        Matcher matcher = ALNUM_KOREAN_PATTERN.matcher(TextNormalizer.normalize(text));
        while (matcher.find()) {
            String value = matcher.group();
            if (value.length() < minSize) {
                continue;
            }
            for (int size = minSize; size <= maxSize; size++) {
                if (value.length() < size) {
                    continue;
                }
                for (int index = 0; index <= value.length() - size; index++) {
                    addTerm(vector, seenTerms, "char_" + value.substring(index, index + size), weight);
                }
            }
        }
    }

    private void addTerm(double[] vector, Set<String> seenTerms, String term, double weight) {
        if (term == null || term.isBlank()) {
            return;
        }
        String normalizedTerm = TextNormalizer.simplify(term);
        if (normalizedTerm.isBlank()) {
            return;
        }
        if (!seenTerms.add(normalizedTerm + "@" + weight)) {
            return;
        }
        int hash = normalizedTerm.hashCode();
        int bucket = Math.floorMod(hash, vector.length);
        double sign = ((hash >>> 1) & 1) == 0 ? 1.0 : -1.0;
        vector[bucket] += sign * weight;
    }

    private void normalize(double[] vector) {
        double norm = 0.0;
        for (double value : vector) {
            norm += value * value;
        }
        if (norm == 0.0) {
            return;
        }
        double scale = 1.0 / Math.sqrt(norm);
        for (int index = 0; index < vector.length; index++) {
            vector[index] *= scale;
        }
    }

    private String normalizeModel(String value) {
        String clean = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (clean.equals("local-hash-subword-v2") || clean.equals("local-hash-subword-v3")) {
            return clean;
        }
        return "local-hash-token-v1";
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
