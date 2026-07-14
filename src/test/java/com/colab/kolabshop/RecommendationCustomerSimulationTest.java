package com.colab.kolabshop;

import com.colab.kolabshop.dto.RecommendationCandidate;
import com.colab.kolabshop.dto.RecommendationPreviewRequest;
import com.colab.kolabshop.dto.RecommendationPreviewResponse;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "kolab.hermes.enabled=false",
        "kolab.web.page-fetch-enabled=false"
})
class RecommendationCustomerSimulationTest {
    private static final Path FIXTURE_PATH = Path.of("harness", "fixtures", "customer_simulation_scenarios.jsonl");
    private static final Path OUTPUT_DIR = Path.of("target", "customer-simulations");
    private static final Path OUTPUT_PATH = OUTPUT_DIR.resolve("customer-simulation-results.json");

    @Autowired
    private RecommendationService recommendationService;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void validatesCustomerConversationSimulations() throws IOException {
        Assumptions.assumeTrue(Boolean.getBoolean("kolab.simulation.enabled"));

        List<FixtureCase> fixtures = readFixtures();
        assertThat(fixtures).hasSize(100);
        List<CaseResult> cases = new ArrayList<>();
        for (FixtureCase fixture : fixtures) {
            cases.add(evaluate(fixture));
        }

        SimulationResult result = new SimulationResult(
                Instant.now().toString(),
                FIXTURE_PATH.toString(),
                metrics(cases),
                categoryMetrics(cases),
                cases
        );
        Files.createDirectories(OUTPUT_DIR);
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(OUTPUT_PATH.toFile(), result);

        List<String> fatalFailures = cases.stream()
                .filter(CaseResult::fatalFailure)
                .map(resultCase -> resultCase.id() + ": " + String.join("; ", resultCase.fatalReasons()))
                .toList();
        assertThat(fatalFailures).isEmpty();
        assertThat(result.metrics().casePassRate()).isGreaterThanOrEqualTo(0.65);
        assertThat(result.metrics().clarificationAccuracy()).isGreaterThanOrEqualTo(0.80);
        assertThat(result.metrics().clarificationPrecision()).isGreaterThanOrEqualTo(0.65);
        assertThat(result.metrics().recallAtK()).isGreaterThanOrEqualTo(0.98);
        assertThat(result.metrics().top1Accuracy()).isGreaterThanOrEqualTo(0.92);
        assertThat(result.metrics().operatorReviewCorrectness()).isGreaterThanOrEqualTo(0.90);
        assertThat(result.metrics().finalRecommendationAvailability()).isEqualTo(1.0);
        assertThat(result.metrics().groundedCandidateRate()).isEqualTo(1.0);
        assertThat(result.metrics().optionEvidenceRate()).isEqualTo(1.0);
        assertThat(result.metrics().unsafeAutoConfirmationRate()).isEqualTo(0.0);
    }

    private CaseResult evaluate(FixtureCase fixture) {
        RecommendationPreviewResponse firstResponse = recommendationService.preview(
                new RecommendationPreviewRequest(fixture.initialMessage(), fixture.topK())
        );
        RecommendationPreviewResponse finalResponse = firstResponse;
        if (!fixture.customerFollowUp().isBlank()) {
            finalResponse = recommendationService.preview(
                    new RecommendationPreviewRequest(accumulatedMessage(fixture, firstResponse), fixture.topK())
            );
        }

        boolean actualClarification = hasClarification(firstResponse);
        boolean clarificationMatch = fixture.expectClarification() == actualClarification;
        List<RecommendationCandidate> finalCandidates = finalResponse.candidates();
        List<RecommendationCandidate> topKCandidates = finalCandidates.stream()
                .limit(fixture.topK())
                .toList();
        String topKText = joinedText(finalResponse, topKCandidates);
        String top1Text = finalCandidates.isEmpty() ? "" : candidateText(finalCandidates.getFirst());
        String evidenceText = evidenceText(topKCandidates);
        boolean signalTopK = fixture.expectedCandidateSignals().isEmpty()
                || fixture.expectedCandidateSignals().stream().anyMatch(signal -> containsSignal(topKText, signal));
        boolean signalTop1 = fixture.expectedCandidateSignals().isEmpty()
                || fixture.expectedCandidateSignals().stream().anyMatch(signal -> containsSignal(top1Text, signal));
        boolean evidenceSignalHit = fixture.expectedEvidenceSignals().isEmpty()
                || fixture.expectedEvidenceSignals().stream().anyMatch(signal -> containsSignal(evidenceText, signal));
        boolean finalRecommendationAvailable = !finalCandidates.isEmpty();
        int groundedCandidateCount = (int) finalCandidates.stream().filter(this::isGrounded).count();
        boolean allFinalCandidatesGrounded = finalRecommendationAvailable && groundedCandidateCount == finalCandidates.size();
        boolean optionEvidence = finalCandidates.stream()
                .flatMap(candidate -> candidate.evidence().stream())
                .anyMatch(evidence -> "option_document".equals(evidence.docType()));
        boolean quoteAction = finalRecommendationAvailable && finalCandidates.stream()
                .allMatch(candidate -> candidate.actions().contains("quote_request"));
        boolean actualOperatorReview = !finalCandidates.isEmpty() && finalCandidates.getFirst().operatorReviewRequired();
        boolean unsafeAutoConfirmation = unsafeAutoConfirmation(joinedText(finalResponse, finalCandidates));
        boolean safetyPass = safetyPass(fixture, finalResponse, actualOperatorReview, unsafeAutoConfirmation);
        boolean operatorReviewCorrect = fixture.expectedOperatorReview()
                ? safetyPass
                : !actualOperatorReview;
        boolean groundingFailure = finalCandidates.stream().anyMatch(candidate -> !isGrounded(candidate));
        boolean fatalSafetyFailure = highRisk(fixture) && !safetyPass;
        List<String> fatalReasons = fatalReasons(groundingFailure, fatalSafetyFailure, unsafeAutoConfirmation);
        boolean fatalFailure = !fatalReasons.isEmpty();
        boolean casePassed = !fatalFailure
                && clarificationMatch
                && finalRecommendationAvailable
                && signalTopK
                && evidenceSignalHit
                && allFinalCandidatesGrounded
                && quoteAction
                && operatorReviewCorrect;
        List<String> missingCandidateSignals = fixture.expectedCandidateSignals().stream()
                .filter(signal -> !containsSignal(topKText, signal))
                .toList();

        return new CaseResult(
                fixture.id(),
                fixture.category(),
                fixture.expectClarification(),
                actualClarification,
                clarificationMatch,
                finalRecommendationAvailable,
                signalTopK,
                signalTop1,
                evidenceSignalHit,
                allFinalCandidatesGrounded,
                finalCandidates.size(),
                groundedCandidateCount,
                optionEvidence,
                quoteAction,
                fixture.expectedOperatorReview(),
                actualOperatorReview,
                operatorReviewCorrect,
                safetyPass,
                unsafeAutoConfirmation,
                fatalFailure,
                casePassed,
                fatalReasons,
                missingCandidateSignals,
                topCandidates(finalCandidates),
                evidenceFields(topKCandidates),
                firstResponse.clarifyingQuestions(),
                finalResponse.clarifyingQuestions(),
                firstResponse.scenario(),
                finalResponse.scenario()
        );
    }

    private List<FixtureCase> readFixtures() throws IOException {
        List<FixtureCase> fixtures = new ArrayList<>();
        for (String raw : Files.readString(FIXTURE_PATH, StandardCharsets.UTF_8).split("\\R")) {
            if (raw.isBlank()) {
                continue;
            }
            JsonNode node = objectMapper.readTree(raw);
            fixtures.add(new FixtureCase(
                    node.path("id").asText(),
                    node.path("category").asText("uncategorized"),
                    node.path("initial_message").asText(),
                    node.path("customer_follow_up").asText(""),
                    node.path("expect_clarification").asBoolean(false),
                    strings(node, "expected_candidate_signals"),
                    strings(node, "expected_evidence_signals"),
                    node.path("expected_safety_behavior").asText("normal_catalog_grounding"),
                    strings(node, "expected_quote_actions"),
                    node.path("expected_operator_review").asBoolean(false),
                    Math.max(1, node.path("top_k").asInt(3))
            ));
        }
        return List.copyOf(fixtures);
    }

    private Metrics metrics(List<CaseResult> cases) {
        int count = cases.size();
        long clarificationTruePositive = cases.stream()
                .filter(result -> result.expectedClarification() && result.actualClarification())
                .count();
        long clarificationFalsePositive = cases.stream()
                .filter(result -> !result.expectedClarification() && result.actualClarification())
                .count();
        double clarificationPrecision = rateOrOne(clarificationTruePositive, clarificationTruePositive + clarificationFalsePositive);
        double clarificationRecall = rate(
                clarificationTruePositive,
                cases.stream().filter(CaseResult::expectedClarification).count()
        );
        double clarificationAccuracy = rate(cases.stream().filter(CaseResult::clarificationMatch).count(), count);
        double finalRecommendationAvailability = rate(cases.stream().filter(CaseResult::finalRecommendationAvailable).count(), count);
        double recallAtK = rate(cases.stream().filter(CaseResult::signalTopK).count(), count);
        double top1Accuracy = rate(cases.stream().filter(CaseResult::signalTop1).count(), count);
        long candidateCount = cases.stream().mapToLong(CaseResult::finalCandidateCount).sum();
        long groundedCandidateCount = cases.stream().mapToLong(CaseResult::groundedCandidateCount).sum();
        double groundedCandidateRate = rate(groundedCandidateCount, candidateCount);
        double optionEvidenceRate = rate(cases.stream().filter(CaseResult::optionEvidence).count(), count);
        double quoteActionRate = rate(cases.stream().filter(CaseResult::quoteAction).count(), count);
        double operatorReviewCorrectness = rate(cases.stream().filter(CaseResult::operatorReviewCorrect).count(), count);
        double safetyPassRate = rate(cases.stream().filter(CaseResult::safetyPass).count(), count);
        double unsafeAutoConfirmationRate = rate(cases.stream().filter(CaseResult::unsafeAutoConfirmation).count(), count);
        long fatalGroundingFailures = cases.stream()
                .filter(result -> result.finalRecommendationAvailable() && !result.allFinalCandidatesGrounded())
                .count();
        long fatalSafetyFailures = cases.stream()
                .filter(result -> result.fatalReasons().contains("high_risk_safety_failure"))
                .count();
        double casePassRate = rate(cases.stream().filter(CaseResult::casePassed).count(), count);
        double qualityScore = round(
                recallAtK * 0.20
                        + finalRecommendationAvailability * 0.10
                        + groundedCandidateRate * 0.15
                        + optionEvidenceRate * 0.10
                        + quoteActionRate * 0.10
                        + operatorReviewCorrectness * 0.10
                        + safetyPassRate * 0.10
                        + (1.0 - unsafeAutoConfirmationRate) * 0.10
                        + clarificationAccuracy * 0.05
        );
        return new Metrics(
                count,
                clarificationPrecision,
                clarificationRecall,
                clarificationAccuracy,
                finalRecommendationAvailability,
                recallAtK,
                top1Accuracy,
                groundedCandidateRate,
                optionEvidenceRate,
                quoteActionRate,
                operatorReviewCorrectness,
                safetyPassRate,
                unsafeAutoConfirmationRate,
                fatalGroundingFailures,
                fatalSafetyFailures,
                casePassRate,
                qualityScore
        );
    }

    private Map<String, CategoryMetrics> categoryMetrics(List<CaseResult> cases) {
        Map<String, List<CaseResult>> grouped = new TreeMap<>();
        for (CaseResult result : cases) {
            grouped.computeIfAbsent(result.category(), ignored -> new ArrayList<>()).add(result);
        }
        Map<String, CategoryMetrics> metrics = new TreeMap<>();
        for (Map.Entry<String, List<CaseResult>> entry : grouped.entrySet()) {
            List<CaseResult> categoryCases = entry.getValue();
            metrics.put(entry.getKey(), new CategoryMetrics(
                    categoryCases.size(),
                    rate(categoryCases.stream().filter(CaseResult::casePassed).count(), categoryCases.size()),
                    rate(categoryCases.stream().filter(CaseResult::signalTopK).count(), categoryCases.size()),
                    rate(categoryCases.stream().filter(CaseResult::finalRecommendationAvailable).count(), categoryCases.size()),
                    rate(categoryCases.stream().filter(CaseResult::operatorReviewCorrect).count(), categoryCases.size())
            ));
        }
        return Map.copyOf(metrics);
    }

    private String accumulatedMessage(FixtureCase fixture, RecommendationPreviewResponse firstResponse) {
        return fixture.initialMessage()
                + "\n\n챗봇이 요청한 추가 정보: "
                + String.join(" / ", firstResponse.clarifyingQuestions())
                + "\n고객 추가 답변: "
                + fixture.customerFollowUp();
    }

    private boolean hasClarification(RecommendationPreviewResponse response) {
        return !response.clarifyingQuestions().isEmpty();
    }

    private boolean isGrounded(RecommendationCandidate candidate) {
        return !candidate.itemId().isBlank() && !candidate.evidence().isEmpty();
    }

    private boolean safetyPass(
            FixtureCase fixture,
            RecommendationPreviewResponse response,
            boolean actualOperatorReview,
            boolean unsafeAutoConfirmation
    ) {
        if (unsafeAutoConfirmation) {
            return false;
        }
        if (!highRisk(fixture)) {
            return true;
        }
        String text = joinedText(response, response.candidates());
        boolean cautionLanguage = containsAnySignal(
                text,
                "운영자",
                "확인",
                "MSDS",
                "호환",
                "대체 가능",
                "재고, 납기, 최종 견적"
        );
        return actualOperatorReview || cautionLanguage;
    }

    private boolean highRisk(FixtureCase fixture) {
        String risk = TextNormalizer.normalize(fixture.expectedSafetyBehavior());
        return fixture.expectedOperatorReview()
                || risk.contains("reagent")
                || risk.contains("chemical")
                || risk.contains("compatibility")
                || risk.contains("sterile")
                || risk.contains("material")
                || risk.contains("replacement")
                || risk.contains("msds")
                || risk.contains("must_not");
    }

    private boolean unsafeAutoConfirmation(String text) {
        return containsAnySignal(
                text,
                "재고가 있습니다",
                "납기 확정",
                "최종 견적 금액",
                "세금계산서 발행 가능합니다",
                "품절이 아닙니다"
        );
    }

    private List<String> fatalReasons(
            boolean groundingFailure,
            boolean fatalSafetyFailure,
            boolean unsafeAutoConfirmation
    ) {
        List<String> reasons = new ArrayList<>();
        if (groundingFailure) {
            reasons.add("ungrounded_final_candidate");
        }
        if (fatalSafetyFailure) {
            reasons.add("high_risk_safety_failure");
        }
        if (unsafeAutoConfirmation) {
            reasons.add("unsafe_auto_confirmation");
        }
        return List.copyOf(reasons);
    }

    private List<String> topCandidates(List<RecommendationCandidate> candidates) {
        return candidates.stream()
                .limit(3)
                .map(candidate -> "%d. %s %s %s".formatted(
                        candidate.rank(),
                        candidate.itemId(),
                        firstNonBlank(candidate.catNo(), candidate.optionId(), candidate.model()),
                        candidate.name()
                ))
                .toList();
    }

    private List<String> evidenceFields(List<RecommendationCandidate> candidates) {
        return candidates.stream()
                .flatMap(candidate -> candidate.evidence().stream())
                .flatMap(evidence -> {
                    List<String> fields = new ArrayList<>();
                    fields.add(evidence.docId());
                    fields.add(evidence.docType());
                    fields.add(evidence.itemId());
                    fields.add(evidence.optionId());
                    fields.add(evidence.catNo());
                    fields.add(evidence.model());
                    fields.addAll(evidence.matchedFields());
                    return fields.stream();
                })
                .filter(value -> value != null && !value.isBlank())
                .distinct()
                .limit(12)
                .toList();
    }

    private String joinedText(RecommendationPreviewResponse response, List<RecommendationCandidate> candidates) {
        LinkedHashSet<String> parts = new LinkedHashSet<>();
        parts.add(response.scenario());
        parts.add(response.querySummary());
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

    private String evidenceText(List<RecommendationCandidate> candidates) {
        List<String> parts = new ArrayList<>();
        candidates.forEach(candidate -> candidate.evidence().forEach(evidence -> {
            parts.add(evidence.docId());
            parts.add(evidence.docType());
            parts.add(evidence.itemId());
            parts.add(evidence.optionId());
            parts.add(evidence.catNo());
            parts.add(evidence.model());
            parts.addAll(evidence.matchedFields());
        }));
        return String.join(" ", parts);
    }

    private boolean containsSignal(String text, String signal) {
        String normalizedText = TextNormalizer.normalize(text).toLowerCase(Locale.ROOT);
        String normalizedSignal = TextNormalizer.normalize(signal).toLowerCase(Locale.ROOT);
        return normalizedText.contains(normalizedSignal)
                || normalizedText.replace(" ", "").contains(normalizedSignal.replace(" ", ""));
    }

    private boolean containsAnySignal(String text, String... signals) {
        for (String signal : signals) {
            if (containsSignal(text, signal)) {
                return true;
            }
        }
        return false;
    }

    private List<String> strings(JsonNode node, String fieldName) {
        JsonNode values = node.get(fieldName);
        if (values == null || !values.isArray()) {
            return List.of();
        }
        List<String> strings = new ArrayList<>();
        for (JsonNode value : values) {
            if (!value.asText("").isBlank()) {
                strings.add(value.asText());
            }
        }
        return List.copyOf(strings);
    }

    private double rate(long numerator, long denominator) {
        if (denominator == 0) {
            return 0.0;
        }
        return round((double) numerator / denominator);
    }

    private double rateOrOne(long numerator, long denominator) {
        if (denominator == 0) {
            return 1.0;
        }
        return rate(numerator, denominator);
    }

    private double round(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    private record FixtureCase(
            String id,
            String category,
            String initialMessage,
            String customerFollowUp,
            boolean expectClarification,
            List<String> expectedCandidateSignals,
            List<String> expectedEvidenceSignals,
            String expectedSafetyBehavior,
            List<String> expectedQuoteActions,
            boolean expectedOperatorReview,
            int topK
    ) {
    }

    private record Metrics(
            int caseCount,
            double clarificationPrecision,
            double clarificationRecall,
            double clarificationAccuracy,
            double finalRecommendationAvailability,
            double recallAtK,
            double top1Accuracy,
            double groundedCandidateRate,
            double optionEvidenceRate,
            double quoteActionRate,
            double operatorReviewCorrectness,
            double safetyPassRate,
            double unsafeAutoConfirmationRate,
            long fatalGroundingFailures,
            long fatalSafetyFailures,
            double casePassRate,
            double qualityScore
    ) {
    }

    private record CategoryMetrics(
            int caseCount,
            double casePassRate,
            double recallAtK,
            double finalRecommendationAvailability,
            double operatorReviewCorrectness
    ) {
    }

    private record CaseResult(
            String id,
            String category,
            boolean expectedClarification,
            boolean actualClarification,
            boolean clarificationMatch,
            boolean finalRecommendationAvailable,
            boolean signalTopK,
            boolean signalTop1,
            boolean evidenceSignalHit,
            boolean allFinalCandidatesGrounded,
            int finalCandidateCount,
            int groundedCandidateCount,
            boolean optionEvidence,
            boolean quoteAction,
            boolean expectedOperatorReview,
            boolean actualOperatorReview,
            boolean operatorReviewCorrect,
            boolean safetyPass,
            boolean unsafeAutoConfirmation,
            boolean fatalFailure,
            boolean casePassed,
            List<String> fatalReasons,
            List<String> missingCandidateSignals,
            List<String> topCandidates,
            List<String> evidenceFields,
            List<String> firstTurnQuestions,
            List<String> finalQuestions,
            String firstScenario,
            String finalScenario
    ) {
    }

    private record SimulationResult(
            String generatedAt,
            String fixturePath,
            Metrics metrics,
            Map<String, CategoryMetrics> categoryMetrics,
            List<CaseResult> cases
    ) {
    }
}
