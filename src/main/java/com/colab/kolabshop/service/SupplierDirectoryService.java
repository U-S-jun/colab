package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.AvailabilityCheckRequest;
import com.colab.kolabshop.dto.ProductPageEvidence;
import com.colab.kolabshop.model.Product;
import com.colab.kolabshop.model.ProductOption;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@Service
public class SupplierDirectoryService {
    public static final String UNPROFILED_SUPPLIER_ID = "unprofiled";

    private static final Pattern NAVIMRO_CODE_PATTERN = Pattern.compile("\\bK\\d{8}\\b", Pattern.CASE_INSENSITIVE);
    private static final int MAX_GENERIC_HINT_CHARS = 1000;

    private final KnowledgeBaseService knowledgeBaseService;
    private final KolabShopProductPageService productPageService;
    private final List<SupplierProfile> profiles;

    public SupplierDirectoryService(
            KnowledgeBaseService knowledgeBaseService,
            KolabShopProductPageService productPageService
    ) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.productPageService = productPageService;
        this.profiles = List.of(
                new SupplierProfile(
                        "lklab",
                        "엘케이랩코리아",
                        "https://www.lklab.com/",
                        List.of("lklab.com"),
                        "031-573-4952 / info@lklab.com",
                        true,
                        List.of("lklab", "lk lab", "lk labkorea", "엘케이랩", "엘케이랩코리아", "(주)엘케이랩코리아"),
                        List.of("https://www.lklab.com/"),
                        List.of(
                                "On LKLab product pages, the parent product_info.asp page may show only product specifications and generic delivery text.",
                                "Product-specific option, price, stock, and planned-stock rows are loaded in iframe name/id product_order.",
                                "If product_order is present, open or inspect its src, usually /product/product_info_order_job.asp?g_no={g_no}.",
                                "For LKLab order rows, extract Cat.No, Model, Price(VAT별도), 재고, and 예정재고 from the matching row.",
                                "Stock labels such as 본사 and 공장 are item-specific evidence; include them in stock_text with 예정재고 when visible.",
                                "Do not put 예정재고 alone in lead_time_text; use LKLab delivery/shipping guidance from the parent detail page for lead_time_text when visible.",
                                "Price labels such as 소비자가 and VAT별도 are item-specific evidence; include them in price_text."
                        )
                ),
                new SupplierProfile(
                        "navimro",
                        "NaviMRO",
                        "https://www.navimro.com/",
                        List.of("navimro.com"),
                        "https://www.navimro.com/customer/customerMain",
                        true,
                        List.of("navimro", "navi mro", "나비엠알오", "나비엠알오주식회사"),
                        List.of("https://www.navimro.com/p/{cat_no}/"),
                        List.of(
                                "NaviMRO product detail pages use product code URLs like /p/{cat_no}.",
                                "Open the direct URL https://www.navimro.com/p/{cat_no} when the requested Cat.No starts with K.",
                                "Match the visible 상품코드 and model text against the requested Cat.No or model.",
                                "Extract item-specific dispatch or shipping text such as 오늘 출하, 출하예정일, or 당일출하 into lead_time_text.",
                                "Extract 판매가 and VAT 포함가 into price_text when visible.",
                                "If no explicit stock quantity is visible but item-specific dispatch text is visible, leave stock_text blank and add a warning explaining that stock quantity was not visible."
                        )
                ),
                new SupplierProfile(
                        "merck",
                        "Merck / Sigma-Aldrich",
                        "https://www.sigmaaldrich.com/KR/ko",
                        List.of("sigmaaldrich.com", "merckmillipore.com"),
                        "https://www.sigmaaldrich.com/KR/ko/support/customer-support",
                        false,
                        List.of("merck", "sigma", "sigmaaldrich", "sigma-aldrich", "sial", "aldrich", "supelco"),
                        List.of("https://www.sigmaaldrich.com/KR/ko/product/{brand}/{item_id}"),
                        List.of(
                                "Merck/Sigma-Aldrich availability can be region, account, and browser-session dependent.",
                                "Use the direct product URL from the Kolabshop product page when present.",
                                "Return needs_review when product pages fail with HTTP2, timeout, access denied, or sign-in requirements."
                        )
                )
        );
    }

    public Optional<SupplierProfile> find(String supplierId, String supplierName) {
        String normalized = normalize((supplierId == null || supplierId.isBlank()) ? supplierName : supplierId);
        return findByNormalizedText(normalized);
    }

    public SupplierResolution resolve(AvailabilityCheckRequest request) {
        List<String> warnings = new ArrayList<>();

        Optional<SupplierProfile> explicit = find(request.supplierId(), request.supplierName());
        if (explicit.isPresent()) {
            appendAutomationWarning(explicit.get(), warnings);
            return new SupplierResolution(explicit, "request_supplier", warnings);
        }

        Optional<SupplierProfile> codeBased = inferByIdentifier(request);
        if (codeBased.isPresent()) {
            warnings.add("상품 코드 패턴으로 공급사 프로필을 자동 추론했습니다.");
            appendAutomationWarning(codeBased.get(), warnings);
            return new SupplierResolution(codeBased, "identifier_pattern", warnings);
        }

        Optional<Product> product = findProduct(request.itemId());
        if (product.isPresent()) {
            Optional<SupplierProfile> catalogBased = findByText(
                    product.get().maker(),
                    product.get().brand(),
                    product.get().name(),
                    product.get().model(),
                    request.productName(),
                    request.model(),
                    request.catNo()
            );
            if (catalogBased.isPresent()) {
                warnings.add("샘플 데이터의 제조사/브랜드 정보로 공급사 프로필을 자동 추론했습니다.");
                appendAutomationWarning(catalogBased.get(), warnings);
                return new SupplierResolution(catalogBased, "sample_catalog", warnings);
            }
        }

        ProductPageEvidence page = clean(request.itemId()).isBlank() ? null : productPageService.fetchProductPage(clean(request.itemId()));
        if (page != null && page.fetched()) {
            Optional<SupplierProfile> pageBased = findByText(
                    page.title(),
                    page.metaDescription(),
                    page.bodyText(),
                    page.url(),
                    request.productName(),
                    request.model(),
                    request.catNo()
            );
            if (pageBased.isPresent()) {
                warnings.add("코랩샵 제품 페이지의 공급사/제조사 표시 또는 외부 링크로 공급사 프로필을 자동 추론했습니다.");
                appendAutomationWarning(pageBased.get(), warnings);
                return new SupplierResolution(pageBased, "kolab_product_page", warnings);
            }
        } else if (page != null) {
            warnings.add("코랩샵 제품 페이지 정보를 확인하지 못했습니다: " + page.errorMessage());
        }

        Optional<SupplierProfile> unprofiled = unprofiledProfile(request, product.orElse(null), page);
        if (unprofiled.isPresent()) {
            warnings.add("등록된 공급사 프로필은 없지만 샘플 데이터와 코랩샵 제품 페이지 정보를 바탕으로 Hermes 탐색 조회를 시도합니다.");
            warnings.add("미등록 공급사 탐색 결과는 근거 도메인이 사전 검증되지 않아 운영자 확인 후 고객에게 안내해야 합니다.");
            return new SupplierResolution(unprofiled, "unprofiled_discovery", warnings);
        }

        return new SupplierResolution(Optional.empty(), "unresolved", warnings);
    }

    public SupplierResolution resolveCatalogProduct(Product product) {
        if (product == null) {
            return new SupplierResolution(Optional.empty(), "unresolved", List.of());
        }
        List<String> warnings = new ArrayList<>();
        Optional<SupplierProfile> catalogBased = findByText(
                product.maker(),
                product.brand(),
                product.name(),
                product.model()
        );
        if (catalogBased.isPresent()) {
            appendAutomationWarning(catalogBased.get(), warnings);
            return new SupplierResolution(catalogBased, "sample_catalog", warnings);
        }
        String optionIdentifiers = safeOptions(product).stream()
                .map(option -> String.join(" ", clean(option.catno()), clean(option.model()), clean(option.description())))
                .reduce((left, right) -> left + " " + right)
                .orElse("");
        String productIdentifiers = String.join(" ",
                clean(product.itemId()),
                clean(product.model()),
                clean(product.name()),
                optionIdentifiers
        );
        if (NAVIMRO_CODE_PATTERN.matcher(productIdentifiers).find()) {
            Optional<SupplierProfile> navimro = find("navimro", "");
            navimro.ifPresent(profile -> appendAutomationWarning(profile, warnings));
            return new SupplierResolution(navimro, "identifier_pattern", warnings);
        }
        Optional<SupplierProfile> unprofiled = unprofiledProfile(null, product, null);
        if (unprofiled.isPresent()) {
            return new SupplierResolution(unprofiled, "unprofiled_discovery", warnings);
        }
        return new SupplierResolution(Optional.empty(), "unresolved", warnings);
    }

    private Optional<Product> findProduct(String itemId) {
        if (clean(itemId).isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(knowledgeBaseService.getKnowledgeBase().products().get(clean(itemId)));
    }

    private Optional<SupplierProfile> inferByIdentifier(AvailabilityCheckRequest request) {
        String haystack = String.join(" ",
                clean(request.itemId()),
                clean(request.catNo()),
                clean(request.model()),
                clean(request.productName())
        );
        if (NAVIMRO_CODE_PATTERN.matcher(haystack).find()) {
            return find("navimro", "");
        }
        return Optional.empty();
    }

    private Optional<SupplierProfile> findByText(String... values) {
        String text = Stream.of(values)
                .map(this::clean)
                .reduce((left, right) -> left + " " + right)
                .orElse("");
        return findByNormalizedText(normalize(text));
    }

    private Optional<SupplierProfile> findByNormalizedText(String normalized) {
        if (normalized.isBlank()) {
            return Optional.empty();
        }
        return profiles.stream()
                .filter(profile -> normalized.contains(normalize(profile.id()))
                        || normalized.contains(normalize(profile.name()))
                        || profile.aliases().stream().anyMatch(alias -> normalized.contains(normalize(alias)))
                        || profile.allowedDomains().stream().anyMatch(domain -> normalized.contains(normalize(domain))))
                .findFirst();
    }

    private Optional<SupplierProfile> unprofiledProfile(
            AvailabilityCheckRequest request,
            Product product,
            ProductPageEvidence page
    ) {
        String maker = firstNonBlank(product == null ? "" : product.maker(), "");
        String brand = firstNonBlank(product == null ? "" : product.brand(), "");
        String requestSupplier = request == null ? "" : clean(request.supplierName());
        String requestName = request == null ? "" : clean(request.productName());
        String itemId = firstNonBlank(request == null ? "" : request.itemId(), product == null ? "" : product.itemId());
        String productName = firstNonBlank(requestName, product == null ? "" : product.name());
        String model = firstNonBlank(request == null ? "" : request.model(), product == null ? "" : product.model());
        String catNo = request == null ? "" : clean(request.catNo());

        if (Stream.of(maker, brand, requestSupplier, productName, model, catNo, itemId).map(this::clean).allMatch(String::isBlank)) {
            return Optional.empty();
        }

        List<String> supplierHints = distinctSupplierHints(requestSupplier, maker, brand);
        String supplierName = supplierHints.isEmpty()
                ? "미등록 공급사/제조사"
                : "미등록 공급사/제조사: " + String.join(" / ", supplierHints);

        List<String> directUrls = new ArrayList<>();
        if (!clean(itemId).isBlank()) {
            directUrls.add(productPageService.productUrl(itemId));
        }
        if (page != null) {
            directUrls.addAll(page.externalLinks());
        }

        List<String> hints = new ArrayList<>();
        hints.add("This is an unprofiled supplier discovery check. The supplier is not in the verified profile list.");
        hints.add("Start with the Kolabshop product page and any external links from that page, then use the maker/brand/product identifiers as public supplier/manufacturer search hints.");
        hints.add("Never treat Kolabshop's internal catalog stock as supplier stock. Use it only to understand product identity.");
        hints.add("Return needs_review if the supplier page, manufacturer page, distributor page, or item-specific stock/lead-time evidence cannot be verified.");
        addHint(hints, "Requested supplier", requestSupplier);
        addHint(hints, "Sample maker", maker);
        addHint(hints, "Sample brand", brand);
        addHint(hints, "Sample product", productName);
        addHint(hints, "Requested model", model);
        addHint(hints, "Requested Cat.No", catNo);
        if (product != null) {
            addHint(hints, "Sample options", optionSummary(product));
        }
        if (page != null && page.fetched()) {
            addHint(hints, "Kolabshop page title", page.title());
            addHint(hints, "Kolabshop page text", truncate(page.bodyText(), MAX_GENERIC_HINT_CHARS));
        }

        return Optional.of(new SupplierProfile(
                UNPROFILED_SUPPLIER_ID,
                supplierName,
                directUrls.isEmpty() ? "" : directUrls.getFirst(),
                List.of(),
                "",
                true,
                distinctSupplierHints(requestSupplier, maker, brand, productName),
                List.copyOf(directUrls),
                List.copyOf(hints)
        ));
    }

    private void addHint(List<String> hints, String label, String value) {
        String cleanValue = clean(value);
        if (!cleanValue.isBlank()) {
            hints.add(label + ": " + cleanValue);
        }
    }

    private String optionSummary(Product product) {
        return safeOptions(product).stream()
                .limit(8)
                .map(option -> String.join(" / ",
                        clean(option.catno()),
                        clean(option.model()),
                        clean(option.description()),
                        clean(option.unit())
                ).replaceAll("\\s*/\\s*/\\s*", " / ").trim())
                .filter(text -> !text.isBlank())
                .reduce((left, right) -> left + "; " + right)
                .orElse("");
    }

    private List<String> distinctNonBlank(String... values) {
        return Stream.of(values)
                .map(this::clean)
                .filter(value -> !value.isBlank())
                .distinct()
                .toList();
    }

    private List<String> distinctSupplierHints(String... values) {
        return Stream.of(values)
                .map(this::clean)
                .filter(value -> !value.isBlank())
                .filter(value -> !value.matches("\\d+"))
                .distinct()
                .toList();
    }

    private String firstNonBlank(String primary, String fallback) {
        return clean(primary).isBlank() ? clean(fallback) : clean(primary);
    }

    private void appendAutomationWarning(SupplierProfile profile, List<String> warnings) {
        if (!profile.automaticEnabled()) {
            warnings.add(profile.name() + " 공급사는 안정 조회가 검증되지 않아 Hermes 조회 결과를 운영자 검토 대상으로 처리합니다.");
        }
    }

    private List<ProductOption> safeOptions(Product product) {
        return product.options() == null ? List.of() : product.options();
    }

    private String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private String truncate(String value, int limit) {
        String cleanValue = clean(value);
        return cleanValue.length() <= limit ? cleanValue : cleanValue.substring(0, Math.max(0, limit - 1)) + "...";
    }

    private String normalize(String value) {
        return String.valueOf(value == null ? "" : value)
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", "");
    }

    public record SupplierProfile(
            String id,
            String name,
            String homepage,
            List<String> allowedDomains,
            String contact,
            boolean automaticEnabled,
            List<String> aliases,
            List<String> directUrlTemplates,
            List<String> siteHints
    ) {
    }

    public record SupplierResolution(
            Optional<SupplierProfile> profile,
            String source,
            List<String> warnings
    ) {
    }
}
