package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.AvailabilityCheckRequest;
import com.colab.kolabshop.dto.AvailabilityCheckResponse;
import com.colab.kolabshop.model.Product;
import com.colab.kolabshop.model.ProductOption;
import com.colab.kolabshop.service.SupplierDirectoryService.SupplierProfile;
import com.colab.kolabshop.service.SupplierDirectoryService.SupplierResolution;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class AvailabilityCheckService {
    private static final List<String> FINAL_STATUSES = List.of("succeeded", "needs_review", "failed", "approved");

    private final SupplierDirectoryService supplierDirectoryService;
    private final HermesAgentClient hermesAgentClient;
    private final KnowledgeBaseService knowledgeBaseService;
    private final AtomicLong sequence = new AtomicLong(1);
    private final ConcurrentHashMap<Long, AvailabilityCheckResponse> checks = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newFixedThreadPool(2);

    public AvailabilityCheckService(
            SupplierDirectoryService supplierDirectoryService,
            HermesAgentClient hermesAgentClient,
            KnowledgeBaseService knowledgeBaseService
    ) {
        this.supplierDirectoryService = supplierDirectoryService;
        this.hermesAgentClient = hermesAgentClient;
        this.knowledgeBaseService = knowledgeBaseService;
    }

    public AvailabilityCheckResponse create(AvailabilityCheckRequest request) {
        long id = sequence.getAndIncrement();
        Instant now = Instant.now();
        AvailabilityCheckRequest enrichedRequest = enrichRequest(request);
        SupplierResolution resolution = supplierDirectoryService.resolve(enrichedRequest);
        Optional<SupplierProfile> supplier = resolution.profile();
        List<String> enrichmentWarnings = enrichmentWarnings(request, enrichedRequest);
        if (supplier.isEmpty()) {
            List<String> warnings = new ArrayList<>(resolution.warnings());
            warnings.addAll(enrichmentWarnings);
            warnings.add("등록된 공급사 프로필이 없어 Hermes 자동 조회 대신 수동 확인이 필요합니다.");
            AvailabilityCheckResponse response = baseResponse(
                    id,
                    enrichedRequest,
                    "needs_review",
                    clean(enrichedRequest.supplierId()),
                    clean(enrichedRequest.supplierName()),
                    now,
                    warnings
            );
            checks.put(id, response);
            return response;
        }

        if (!supplier.get().automaticEnabled() && !hermesAgentClient.isConfigured()) {
            List<String> warnings = new ArrayList<>(resolution.warnings());
            warnings.addAll(enrichmentWarnings);
            AvailabilityCheckResponse response = baseResponse(
                    id,
                    enrichedRequest,
                    "needs_review",
                    supplier.get().id(),
                    supplier.get().name(),
                    now,
                    warnings
            );
            checks.put(id, response);
            return response;
        }

        List<String> runningWarnings = new ArrayList<>(resolution.warnings());
        runningWarnings.addAll(enrichmentWarnings);
        runningWarnings.add(hermesAgentClient.isConfigured()
                ? "Hermes 조회가 실행 중입니다. 완료 전 고객 답변에 확정 반영하지 마세요."
                : "Hermes API 설정이 없어 공급사 페이지를 수동 확인해야 합니다. .env의 HERMES_API_KEY를 확인하세요.");

        AvailabilityCheckResponse running = baseResponse(
                id,
                enrichedRequest,
                hermesAgentClient.isConfigured() ? "running" : "needs_review",
                supplier.get().id(),
                supplier.get().name(),
                now,
                runningWarnings
        );
        checks.put(id, running);

        if (hermesAgentClient.isConfigured()) {
            executor.submit(() -> runHermesCheck(id, enrichedRequest, supplier.get()));
        }
        return running;
    }

    public Optional<AvailabilityCheckResponse> find(long id) {
        return Optional.ofNullable(checks.get(id));
    }

    public Optional<AvailabilityCheckResponse> approve(long id) {
        AvailabilityCheckResponse existing = checks.get(id);
        if (existing == null) {
            return Optional.empty();
        }
        AvailabilityCheckResponse approved = copyWithStatus(existing, "approved");
        checks.put(id, approved);
        return Optional.of(approved);
    }

    private void runHermesCheck(long id, AvailabilityCheckRequest request, SupplierProfile supplier) {
        HermesAvailabilityResult result = hermesAgentClient.checkAvailability(id, request, supplier);
        AvailabilityCheckResponse existing = checks.get(id);
        if (existing == null || FINAL_STATUSES.contains(existing.status())) {
            return;
        }
        AvailabilityCheckResponse response = toResponse(existing, request, supplier, result);
        checks.put(id, response);
    }

    private AvailabilityCheckResponse toResponse(
            AvailabilityCheckResponse existing,
            AvailabilityCheckRequest request,
            SupplierProfile supplier,
            HermesAvailabilityResult result
    ) {
        List<String> warnings = new ArrayList<>(safeList(result.warnings()));
        boolean hasAllowedDomains = !safeList(supplier.allowedDomains()).isEmpty();
        boolean evidenceDomainAllowed = !hasAllowedDomains || isAllowedEvidenceUrl(result.evidenceUrl(), supplier.allowedDomains());
        if (!clean(result.evidenceUrl()).isBlank() && !hasAllowedDomains) {
            warnings.add("미등록 공급사 탐색 결과라 근거 도메인을 등록 프로필 기준으로 검증하지 못했습니다.");
        } else if (!clean(result.evidenceUrl()).isBlank() && !evidenceDomainAllowed) {
            warnings.add("Hermes가 허용되지 않은 도메인의 근거 URL을 반환했습니다.");
        }
        boolean searchKeyVisible = searchPriority(request).stream()
                .filter(value -> value.length() >= 3)
                .anyMatch(value -> containsIgnoreCase(result.matchedProductName() + " " + result.rawOutput(), value));
        if (result.matched() && !searchKeyVisible) {
            warnings.add("반환 결과에서 모델명 또는 Cat.No 일치 근거를 충분히 확인하지 못했습니다.");
        }

        String status = normalizeResultStatus(result.status(), result, warnings, evidenceDomainAllowed, searchKeyVisible);
        if ("succeeded".equals(status) && !supplier.automaticEnabled()) {
            status = "needs_review";
            warnings.add("검증되지 않은 공급사 프로필의 Hermes 조회 결과이므로 운영자가 근거 URL과 재고/납기 문구를 확인한 뒤 고객에게 안내해야 합니다.");
        }
        if ("succeeded".equals(status) && SupplierDirectoryService.UNPROFILED_SUPPLIER_ID.equals(supplier.id())) {
            status = "needs_review";
            warnings.add("미등록 공급사 탐색 조회 결과이므로 운영자가 근거 URL과 재고/납기 문구를 확인한 뒤 고객에게 안내해야 합니다.");
        }
        return new AvailabilityCheckResponse(
                existing.id(),
                existing.inquiryId(),
                status,
                supplier.id(),
                supplier.name(),
                existing.itemId(),
                existing.productName(),
                existing.model(),
                existing.catNo(),
                existing.quantity(),
                searchKeyword(request),
                result.matched(),
                clean(result.matchedProductName()),
                clean(result.stockText()),
                clean(result.leadTimeText()),
                clean(result.priceText()),
                clean(result.evidenceUrl()),
                existing.requestedAt(),
                result.checkedAt(),
                result.confidence(),
                warnings,
                clean(result.hermesRunId()),
                clean(result.rawOutput())
        );
    }

    private String normalizeResultStatus(
            String status,
            HermesAvailabilityResult result,
            List<String> warnings,
            boolean evidenceDomainAllowed,
            boolean searchKeyVisible
    ) {
        String normalized = clean(status).toLowerCase(Locale.ROOT);
        if ("failed".equals(normalized)) {
            return "failed";
        }
        if (!"succeeded".equals(normalized)) {
            return "needs_review";
        }
        if (!result.matched() || !evidenceDomainAllowed || !searchKeyVisible || result.confidence() < 0.65) {
            return "needs_review";
        }
        if (clean(result.stockText()).isBlank() && clean(result.leadTimeText()).isBlank() && clean(result.priceText()).isBlank()) {
            warnings.add("재고, 납기, 가격 중 확인된 텍스트가 없습니다.");
            return "needs_review";
        }
        return "succeeded";
    }

    private AvailabilityCheckResponse baseResponse(
            long id,
            AvailabilityCheckRequest request,
            String status,
            String supplierId,
            String supplierName,
            Instant requestedAt,
            List<String> warnings
    ) {
        return new AvailabilityCheckResponse(
                id,
                request.inquiryId(),
                status,
                supplierId,
                supplierName,
                clean(request.itemId()),
                clean(request.productName()),
                clean(request.model()),
                clean(request.catNo()),
                request.quantity() == null ? 0 : request.quantity(),
                searchKeyword(request),
                false,
                "",
                "",
                "",
                "",
                "",
                requestedAt,
                null,
                0.0,
                warnings,
                "",
                ""
        );
    }

    private AvailabilityCheckResponse copyWithStatus(AvailabilityCheckResponse existing, String status) {
        return new AvailabilityCheckResponse(
                existing.id(),
                existing.inquiryId(),
                status,
                existing.supplierId(),
                existing.supplierName(),
                existing.itemId(),
                existing.productName(),
                existing.model(),
                existing.catNo(),
                existing.quantity(),
                existing.searchKeyword(),
                existing.matched(),
                existing.matchedProductName(),
                existing.stockText(),
                existing.leadTimeText(),
                existing.priceText(),
                existing.evidenceUrl(),
                existing.requestedAt(),
                existing.checkedAt(),
                existing.confidence(),
                existing.warnings(),
                existing.hermesRunId(),
                existing.rawOutput()
        );
    }

    private boolean isAllowedEvidenceUrl(String evidenceUrl, List<String> allowedDomains) {
        if (clean(evidenceUrl).isBlank()) {
            return true;
        }
        try {
            String host = URI.create(evidenceUrl).getHost();
            if (host == null || host.isBlank()) {
                return false;
            }
            String normalizedHost = host.toLowerCase(Locale.ROOT);
            return allowedDomains.stream()
                    .map(domain -> domain.toLowerCase(Locale.ROOT))
                    .anyMatch(domain -> normalizedHost.equals(domain) || normalizedHost.endsWith("." + domain));
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private String searchKeyword(AvailabilityCheckRequest request) {
        return searchPriority(request).stream().findFirst().orElse("");
    }

    private List<String> searchPriority(AvailabilityCheckRequest request) {
        List<String> values = new ArrayList<>();
        if (!clean(request.model()).isBlank()) {
            values.add(clean(request.model()));
        }
        if (!clean(request.catNo()).isBlank()) {
            values.add(clean(request.catNo()));
        }
        if (!clean(request.itemId()).isBlank()) {
            values.add(clean(request.itemId()));
        }
        return values;
    }

    private boolean containsIgnoreCase(String haystack, String needle) {
        return haystack.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT));
    }

    private List<String> safeList(List<String> values) {
        return values == null ? List.of() : values;
    }

    private AvailabilityCheckRequest enrichRequest(AvailabilityCheckRequest request) {
        if (request == null || clean(request.itemId()).isBlank()) {
            return request;
        }
        Product product = knowledgeBaseService.getKnowledgeBase().products().get(clean(request.itemId()));
        if (product == null) {
            return request;
        }
        Optional<ProductOption> option = representativeOption(request, product);
        return new AvailabilityCheckRequest(
                request.inquiryId(),
                firstNonBlank(request.itemId(), product.itemId()),
                firstNonBlank(request.productName(), product.name()),
                firstNonBlank(
                        request.model(),
                        option.map(ProductOption::model).orElse(""),
                        product.model(),
                        option.map(ProductOption::catno).orElse("")
                ),
                firstNonBlank(
                        request.catNo(),
                        option.map(ProductOption::catno).orElse("")
                ),
                request.quantity(),
                request.supplierId(),
                request.supplierName()
        );
    }

    private Optional<ProductOption> representativeOption(AvailabilityCheckRequest request, Product product) {
        List<ProductOption> options = product.options() == null ? List.of() : product.options();
        if (options.isEmpty()) {
            return Optional.empty();
        }
        Optional<ProductOption> requested = options.stream()
                .filter(option -> matchesRequestedIdentifier(request, option))
                .findFirst();
        if (requested.isPresent()) {
            return requested;
        }
        return options.stream()
                .filter(ProductOption::active)
                .filter(this::hasUsableIdentifier)
                .findFirst()
                .or(() -> options.stream().filter(this::hasUsableIdentifier).findFirst());
    }

    private boolean matchesRequestedIdentifier(AvailabilityCheckRequest request, ProductOption option) {
        String optionText = String.join(" ", clean(option.model()), clean(option.catno()), clean(option.description()))
                .toLowerCase(Locale.ROOT);
        return List.of(clean(request.model()), clean(request.catNo())).stream()
                .filter(value -> value.length() >= 3)
                .map(value -> value.toLowerCase(Locale.ROOT))
                .anyMatch(optionText::contains);
    }

    private boolean hasUsableIdentifier(ProductOption option) {
        return !clean(option.model()).isBlank() || !clean(option.catno()).isBlank();
    }

    private List<String> enrichmentWarnings(AvailabilityCheckRequest original, AvailabilityCheckRequest enriched) {
        if (original == null || enriched == null) {
            return List.of();
        }
        boolean filled = clean(original.productName()).isBlank() && !clean(enriched.productName()).isBlank()
                || clean(original.model()).isBlank() && !clean(enriched.model()).isBlank()
                || clean(original.catNo()).isBlank() && !clean(enriched.catNo()).isBlank();
        if (!filled) {
            return List.of();
        }
        return List.of("요청에 누락된 상품명/모델/Cat.No를 샘플 데이터의 대표 옵션으로 보강했습니다.");
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            String cleanValue = clean(value);
            if (!cleanValue.isBlank()) {
                return cleanValue;
            }
        }
        return "";
    }

    private String clean(String value) {
        return value == null ? "" : value.trim();
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
