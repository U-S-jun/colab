package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.RecommendationCandidate;
import com.colab.kolabshop.dto.RecommendationEventRequest;
import com.colab.kolabshop.dto.RecommendationEventResponse;
import com.colab.kolabshop.dto.RecommendationPreviewResponse;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class RecommendationEventService {
    private final AtomicLong sequence = new AtomicLong();
    private final ConcurrentMap<String, CopyOnWriteArrayList<RecommendationEventResponse>> eventsByRecommendationId = new ConcurrentHashMap<>();

    public RecommendationEventResponse recordPreview(RecommendationPreviewResponse response) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("query", response.query());
        metadata.put("query_summary", response.querySummary());
        metadata.put("scenario", response.scenario());
        metadata.put("warnings", response.warnings());
        metadata.put("candidate_item_ids", response.candidates().stream()
                .map(RecommendationCandidate::itemId)
                .filter(value -> !value.isBlank())
                .distinct()
                .toList());
        metadata.put("candidate_option_ids", response.candidates().stream()
                .map(RecommendationCandidate::optionId)
                .filter(value -> !value.isBlank())
                .distinct()
                .toList());
        metadata.put("evidence_doc_ids", evidenceDocIds(response.candidates()));
        return record(
                response.recommendationId(),
                new RecommendationEventRequest("preview", "", "", "", "", "", metadata)
        );
    }

    public RecommendationEventResponse recordCustomerEvent(String recommendationId, RecommendationEventRequest request) {
        String eventType = firstNonBlank(request.eventType(), request.customerAction(), "customer_event");
        return record(recommendationId, new RecommendationEventRequest(
                eventType,
                request.candidateItemId(),
                request.candidateOptionId(),
                request.customerAction(),
                request.operatorDecision(),
                request.note(),
                request.metadata()
        ));
    }

    public RecommendationEventResponse recordOperatorFeedback(String recommendationId, RecommendationEventRequest request) {
        String decision = firstNonBlank(request.operatorDecision(), "reviewed");
        return record(recommendationId, new RecommendationEventRequest(
                "operator_feedback",
                request.candidateItemId(),
                request.candidateOptionId(),
                request.customerAction(),
                decision,
                request.note(),
                request.metadata()
        ));
    }

    public List<RecommendationEventResponse> events(String recommendationId) {
        return List.copyOf(eventsByRecommendationId.getOrDefault(safe(recommendationId), new CopyOnWriteArrayList<>()));
    }

    private RecommendationEventResponse record(String recommendationId, RecommendationEventRequest request) {
        String safeRecommendationId = safe(recommendationId);
        RecommendationEventResponse response = new RecommendationEventResponse(
                sequence.incrementAndGet(),
                safeRecommendationId,
                firstNonBlank(request.eventType(), "event"),
                request.candidateItemId(),
                request.candidateOptionId(),
                request.customerAction(),
                request.operatorDecision(),
                request.note(),
                request.metadata(),
                Instant.now()
        );
        eventsByRecommendationId.computeIfAbsent(safeRecommendationId, ignored -> new CopyOnWriteArrayList<>()).add(response);
        return response;
    }

    private List<String> evidenceDocIds(List<RecommendationCandidate> candidates) {
        LinkedHashSet<String> docIds = new LinkedHashSet<>();
        for (RecommendationCandidate candidate : candidates) {
            candidate.evidence().forEach(evidence -> {
                if (!evidence.docId().isBlank()) {
                    docIds.add(evidence.docId());
                }
            });
        }
        return new ArrayList<>(docIds);
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    private String safe(String value) {
        return value == null ? "" : value.trim();
    }
}
