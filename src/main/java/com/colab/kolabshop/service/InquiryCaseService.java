package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.AnalyzeInquiryRequest;
import com.colab.kolabshop.dto.InquiryAnalysisResponse;
import com.colab.kolabshop.dto.InquiryCaseResponse;
import com.colab.kolabshop.dto.InquiryCaseSummary;
import com.colab.kolabshop.dto.UpdateInquiryCaseRequest;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class InquiryCaseService {
    private static final Set<String> STATUSES = Set.of(
            "new", "checking", "waiting_customer", "quoting", "done"
    );

    private final InquiryAnalysisService analysisService;
    private final AtomicLong sequence = new AtomicLong(1);
    private final ConcurrentHashMap<Long, StoredInquiryCase> cases = new ConcurrentHashMap<>();

    public InquiryCaseService(InquiryAnalysisService analysisService) {
        this.analysisService = analysisService;
    }

    public InquiryCaseResponse create(AnalyzeInquiryRequest request) {
        return create(request, "");
    }

    public InquiryCaseResponse create(AnalyzeInquiryRequest request, String operatorNote) {
        InquiryAnalysisResponse analysis = analysisService.analyze(request);
        Instant now = Instant.now();
        long id = sequence.getAndIncrement();
        StoredInquiryCase stored = new StoredInquiryCase(
                id,
                initialStatus(analysis),
                operatorNote == null ? "" : operatorNote.trim(),
                now,
                now,
                analysis
        );
        cases.put(id, stored);
        return response(stored);
    }

    public List<InquiryCaseSummary> list() {
        return cases.values().stream()
                .sorted(Comparator.comparing(StoredInquiryCase::updatedAt).reversed())
                .map(this::summary)
                .toList();
    }

    public Optional<InquiryCaseResponse> find(long id) {
        return Optional.ofNullable(cases.get(id)).map(this::response);
    }

    public Optional<InquiryCaseResponse> update(long id, UpdateInquiryCaseRequest request) {
        StoredInquiryCase existing = cases.get(id);
        if (existing == null) {
            return Optional.empty();
        }
        String status = normalizeStatus(request.status(), existing.status());
        String note = request.operatorNote() == null ? existing.operatorNote() : request.operatorNote().trim();
        InquiryAnalysisResponse analysis = existing.analysis();
        if (request.customerMessage() != null) {
            analysis = replaceCustomerMessage(analysis, request.customerMessage().trim());
        }
        StoredInquiryCase updated = new StoredInquiryCase(
                existing.id(),
                status,
                note,
                existing.createdAt(),
                Instant.now(),
                analysis
        );
        cases.put(id, updated);
        return Optional.of(response(updated));
    }

    private String initialStatus(InquiryAnalysisResponse analysis) {
        if (!analysis.missingInfo().isEmpty()) {
            return "waiting_customer";
        }
        if (analysis.requiresOperatorReview()) {
            return "checking";
        }
        return "new";
    }

    private String normalizeStatus(String status, String current) {
        if (status == null || status.isBlank()) {
            return current;
        }
        String normalized = status.trim();
        if (!STATUSES.contains(normalized)) {
            throw new IllegalArgumentException("Unknown inquiry status: " + status);
        }
        return normalized;
    }

    private InquiryAnalysisResponse replaceCustomerMessage(InquiryAnalysisResponse source, String customerMessage) {
        return new InquiryAnalysisResponse(
                source.query(),
                source.assistMode(),
                source.assistWarnings(),
                source.structuredInquiry(),
                source.productHits(),
                source.matchDecision(),
                source.missingInfo(),
                source.followUpQuestions(),
                source.requiresOperatorReview(),
                source.blockedAutoAnswers(),
                source.operatorBrief(),
                customerMessage,
                source.similarInquiries(),
                source.lineItems(),
                source.operatorTasks(),
                source.quoteLineItems()
        );
    }

    private InquiryCaseResponse response(StoredInquiryCase stored) {
        return new InquiryCaseResponse(
                stored.id(),
                stored.status(),
                stored.operatorNote(),
                stored.createdAt(),
                stored.updatedAt(),
                stored.analysis()
        );
    }

    private InquiryCaseSummary summary(StoredInquiryCase stored) {
        InquiryAnalysisResponse analysis = stored.analysis();
        String topIntent = analysis.structuredInquiry().intents().stream().findFirst().orElse("");
        return new InquiryCaseSummary(
                stored.id(),
                stored.status(),
                title(analysis.query()),
                topIntent,
                summarySelectedName(analysis),
                analysis.requiresOperatorReview(),
                analysis.missingInfo().size(),
                analysis.lineItems().size(),
                stored.createdAt(),
                stored.updatedAt()
        );
    }

    private String summarySelectedName(InquiryAnalysisResponse analysis) {
        if (analysis.structuredInquiry().intents().contains("purchase_agent")
                && !analysis.structuredInquiry().urls().isEmpty()) {
            return "외부 구매대행 URL 확인";
        }
        return analysis.matchDecision().selectedName();
    }

    private String title(String query) {
        String normalized = query == null ? "" : query.replaceAll("\\s+", " ").trim();
        if (normalized.length() <= 72) {
            return normalized;
        }
        return normalized.substring(0, 71) + "...";
    }

    public Map<String, String> statusLabels() {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("new", "신규");
        labels.put("checking", "확인 중");
        labels.put("waiting_customer", "고객 확인 요청");
        labels.put("quoting", "견적 작성");
        labels.put("done", "완료");
        return labels;
    }

    private record StoredInquiryCase(
            long id,
            String status,
            String operatorNote,
            Instant createdAt,
            Instant updatedAt,
            InquiryAnalysisResponse analysis
    ) {
    }
}
