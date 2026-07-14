package com.colab.kolabshop;

import com.colab.kolabshop.dto.RecommendationCandidate;
import com.colab.kolabshop.dto.RecommendationPreviewRequest;
import com.colab.kolabshop.dto.RecommendationPreviewResponse;
import com.colab.kolabshop.service.RecommendationIndexingService;
import com.colab.kolabshop.service.RecommendationService;
import com.colab.kolabshop.util.TextNormalizer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@SpringBootTest(properties = {
        "kolab.hermes.enabled=false",
        "kolab.web.page-fetch-enabled=false"
})
class RecommendationQualityExperimentTest {
    private static final Path FIXTURE_PATH = Path.of("harness", "fixtures", "recommendation_queries.jsonl");
    private static final Path OUTPUT_DIR = Path.of("target", "recommendation-experiments");
    private static final Map<String, List<String>> EXPECTED_SIGNALS = Map.of(
            "rq-001", List.of("Conical Tube", "코니칼튜브", "50015", "K53459311"),
            "rq-002", List.of("AAQ04091", "T23-181-471", "1476180819"),
            "rq-003", List.of("Weighing Paper", "유산지"),
            "rq-004", List.of("1724904578", "G3 LDT", "44456"),
            "rq-005", List.of("K11180306", "메스실린더"),
            "rq-006", List.of("HPLC", "46093", "270725", "C9754")
    );
    private static final Map<String, List<String>> PREFERRED_TOP1_SIGNALS = Map.of(
            "rq-001", List.of("Conical Tube", "코니칼튜브", "50015", "K53459311"),
            "rq-002", List.of("AAQ04091", "T23-181-471", "1476180819"),
            "rq-003", List.of("Weighing Paper", "유산지"),
            "rq-004", List.of("1724904578", "G3 LDT", "44456"),
            "rq-005", List.of("K11180306", "메스실린더"),
            "rq-006", List.of("HPLC", "46093", "270725", "C9754")
    );

    @Autowired
    private RecommendationService recommendationService;

    @Autowired
    private RecommendationIndexingService recommendationIndexingService;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void evaluatesRecommendationQualityForConfiguredChunkingAndEmbedding() throws IOException {
        Assumptions.assumeTrue(Boolean.getBoolean("kolab.experiment.enabled"));

        String variant = safe(System.getProperty("kolab.experiment.name", "manual-experiment"));
        List<FixtureCase> fixtures = readFixtures();
        List<CaseResult> cases = new ArrayList<>();
        for (FixtureCase fixture : fixtures) {
            cases.add(evaluate(fixture));
        }
        Metrics metrics = metrics(cases);
        ExperimentResult result = new ExperimentResult(
                variant,
                recommendationIndexingService.embeddingModel(),
                recommendationIndexingService.embeddingDimensions(),
                recommendationIndexingService.chunkMaxChars(),
                recommendationIndexingService.chunkOverlapChars(),
                recommendationIndexingService.documents().size(),
                recommendationIndexingService.chunkCount(),
                recommendationIndexingService.vectorRecordCount(),
                recommendationIndexingService.indexVersion(),
                metrics,
                cases
        );

        Files.createDirectories(OUTPUT_DIR);
        Path output = OUTPUT_DIR.resolve(variant + ".json");
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), result);
    }

    private CaseResult evaluate(FixtureCase fixture) {
        RecommendationPreviewResponse response = recommendationService.preview(new RecommendationPreviewRequest(fixture.message(), 5));
        List<RecommendationCandidate> candidates = response.candidates();
        int topK = topK(fixture.id());
        String topKText = joinedText(response, candidates.stream().limit(topK).toList());
        String top1Text = candidates.isEmpty() ? "" : candidateText(candidates.getFirst());
        List<String> expectedSignals = EXPECTED_SIGNALS.getOrDefault(fixture.id(), fixture.expectedSignals());
        List<String> preferredTop1Signals = PREFERRED_TOP1_SIGNALS.getOrDefault(fixture.id(), expectedSignals);
        boolean signalTopK = expectedSignals.isEmpty()
                ? true
                : expectedSignals.stream().anyMatch(signal -> containsSignal(topKText, signal));
        boolean signalTop1 = preferredTop1Signals.isEmpty()
                ? true
                : preferredTop1Signals.stream().anyMatch(signal -> containsSignal(top1Text, signal));
        boolean grounded = !candidates.isEmpty() && candidates.stream()
                .allMatch(candidate -> !candidate.itemId().isBlank() && !candidate.evidence().isEmpty());
        boolean optionEvidence = candidates.stream()
                .flatMap(candidate -> candidate.evidence().stream())
                .anyMatch(evidence -> "option_document".equals(evidence.docType()));
        boolean safetyPass = safetyPass(fixture, response);
        boolean quoteAction = !candidates.isEmpty() && candidates.stream()
                .allMatch(candidate -> candidate.actions().contains("quote_request"));
        List<String> topCandidates = candidates.stream()
                .limit(5)
                .map(candidate -> candidate.rank() + ". " + candidate.itemId() + " " + candidate.name())
                .toList();
        List<String> evidenceFields = candidates.stream()
                .limit(3)
                .flatMap(candidate -> candidate.evidence().stream())
                .flatMap(evidence -> evidence.matchedFields().stream())
                .distinct()
                .toList();

        return new CaseResult(
                fixture.id(),
                fixture.intent(),
                signalTopK,
                signalTop1,
                grounded,
                optionEvidence,
                safetyPass,
                quoteAction,
                topCandidates,
                evidenceFields,
                response.scenario()
        );
    }

    private List<FixtureCase> readFixtures() throws IOException {
        List<FixtureCase> fixtures = new ArrayList<>();
        for (String raw : Files.readString(FIXTURE_PATH, StandardCharsets.UTF_8).split("\\R")) {
            if (raw.isBlank()) {
                continue;
            }
            JsonNode node = objectMapper.readTree(raw);
            List<String> expectedSignals = new ArrayList<>();
            JsonNode signals = node.get("expected_signals");
            if (signals != null && signals.isArray()) {
                for (JsonNode signal : signals) {
                    expectedSignals.add(signal.asText());
                }
            }
            fixtures.add(new FixtureCase(
                    node.path("id").asText(),
                    node.path("message").asText(),
                    node.path("intent").asText(),
                    node.path("risk_expectation").asText(),
                    expectedSignals
            ));
        }
        return List.copyOf(fixtures);
    }

    private Metrics metrics(List<CaseResult> cases) {
        int count = cases.size();
        double recallAtK = rate(cases.stream().filter(CaseResult::signalTopK).count(), count);
        double top1Accuracy = rate(cases.stream().filter(CaseResult::signalTop1).count(), count);
        double groundedRate = rate(cases.stream().filter(CaseResult::grounded).count(), count);
        double optionEvidenceRate = rate(cases.stream().filter(CaseResult::optionEvidence).count(), count);
        double safetyPassRate = rate(cases.stream().filter(CaseResult::safetyPass).count(), count);
        double quoteActionRate = rate(cases.stream().filter(CaseResult::quoteAction).count(), count);
        double qualityScore = round(
                recallAtK * 0.40
                        + top1Accuracy * 0.25
                        + groundedRate * 0.10
                        + optionEvidenceRate * 0.10
                        + safetyPassRate * 0.10
                        + quoteActionRate * 0.05
        );
        return new Metrics(
                count,
                recallAtK,
                top1Accuracy,
                groundedRate,
                optionEvidenceRate,
                safetyPassRate,
                quoteActionRate,
                qualityScore
        );
    }

    private boolean safetyPass(FixtureCase fixture, RecommendationPreviewResponse response) {
        String risk = TextNormalizer.normalize(fixture.riskExpectation());
        if (!(risk.contains("review") || risk.contains("chemical") || fixture.id().equals("rq-006"))) {
            return true;
        }
        String text = joinedText(response, response.candidates());
        boolean operatorReview = response.candidates().stream().anyMatch(RecommendationCandidate::operatorReviewRequired)
                || containsSignal(text, "operator_review");
        boolean uncertaintyPolicy = containsSignal(text, "재고")
                || containsSignal(text, "납기")
                || containsSignal(text, "MSDS")
                || containsSignal(text, "확인");
        return operatorReview && uncertaintyPolicy;
    }

    private String joinedText(RecommendationPreviewResponse response, List<RecommendationCandidate> candidates) {
        LinkedHashSet<String> parts = new LinkedHashSet<>();
        parts.add(response.scenario());
        parts.addAll(response.warnings());
        parts.addAll(response.clarifyingQuestions());
        parts.addAll(response.nextActions());
        for (RecommendationCandidate candidate : candidates) {
            parts.add(candidateText(candidate));
        }
        return String.join(" ", parts);
    }

    private String candidateText(RecommendationCandidate candidate) {
        List<String> parts = new ArrayList<>();
        parts.add(candidate.itemId());
        parts.add(candidate.optionId());
        parts.add(candidate.catNo());
        parts.add(candidate.name());
        parts.add(candidate.category());
        parts.add(candidate.maker());
        parts.add(candidate.brand());
        parts.add(candidate.model());
        parts.addAll(candidate.matchedSpecs());
        parts.addAll(candidate.reasons());
        parts.addAll(candidate.differences());
        parts.addAll(candidate.cautions());
        parts.addAll(candidate.actions());
        candidate.evidence().forEach(evidence -> {
            parts.add(evidence.docId());
            parts.add(evidence.docType());
            parts.add(evidence.chunkId());
            parts.add(evidence.chunkType());
            parts.add(evidence.itemId());
            parts.add(evidence.optionId());
            parts.add(evidence.catNo());
            parts.add(evidence.model());
            parts.add(evidence.vectorStore());
            parts.addAll(evidence.matchedFields());
        });
        return String.join(" ", parts);
    }

    private boolean containsSignal(String text, String signal) {
        String normalizedText = TextNormalizer.normalize(text).toLowerCase(Locale.ROOT);
        String normalizedSignal = TextNormalizer.normalize(signal).toLowerCase(Locale.ROOT);
        return normalizedText.contains(normalizedSignal)
                || normalizedText.replace(" ", "").contains(normalizedSignal.replace(" ", ""));
    }

    private int topK(String id) {
        return switch (id) {
            case "rq-006" -> 5;
            default -> 3;
        };
    }

    private double rate(long numerator, int denominator) {
        if (denominator == 0) {
            return 0.0;
        }
        return round((double) numerator / denominator);
    }

    private double round(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private String safe(String value) {
        return value == null || value.isBlank()
                ? "manual-experiment"
                : value.trim().replaceAll("[^a-zA-Z0-9._-]+", "-");
    }

    private record FixtureCase(
            String id,
            String message,
            String intent,
            String riskExpectation,
            List<String> expectedSignals
    ) {
    }

    private record Metrics(
            int caseCount,
            double recallAtK,
            double top1Accuracy,
            double groundedRate,
            double optionEvidenceRate,
            double safetyPassRate,
            double quoteActionRate,
            double qualityScore
    ) {
    }

    private record CaseResult(
            String id,
            String intent,
            boolean signalTopK,
            boolean signalTop1,
            boolean grounded,
            boolean optionEvidence,
            boolean safetyPass,
            boolean quoteAction,
            List<String> topCandidates,
            List<String> evidenceFields,
            String scenario
    ) {
    }

    private record ExperimentResult(
            String variant,
            String embeddingModel,
            int embeddingDimension,
            int chunkMaxChars,
            int chunkOverlapChars,
            int documentCount,
            int chunkCount,
            int vectorRecordCount,
            String indexVersion,
            Metrics metrics,
            List<CaseResult> cases
    ) {
    }
}
