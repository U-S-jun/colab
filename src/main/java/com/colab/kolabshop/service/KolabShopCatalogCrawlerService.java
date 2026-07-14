package com.colab.kolabshop.service;

import com.colab.kolabshop.model.CrawledCatalogProduct;
import com.colab.kolabshop.model.CrawledCatalogProduct.CrawledCatalogOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class KolabShopCatalogCrawlerService {
    private static final Logger log = LoggerFactory.getLogger(KolabShopCatalogCrawlerService.class);
    private static final Pattern HREF_PATTERN = Pattern.compile("(?is)\\bhref\\s*=\\s*(['\"])(.*?)\\1");
    private static final Pattern ITEM_ID_PATTERN = Pattern.compile("(?i)(?:^|[?&])it_id=([^&#]+)");
    private static final Pattern CATEGORY_ID_PATTERN = Pattern.compile("(?i)(?:^|[?&])ca_id=([^&#]+)");
    private static final Pattern PAGE_PATTERN = Pattern.compile("(?i)(?:^|[?&])page=([0-9]+)");
    private static final Pattern PRICE_PATTERN = Pattern.compile("([0-9][0-9,]*)\\s*원");
    private static final Pattern TABLE_ROW_PATTERN = Pattern.compile("(?is)<tr\\b[^>]*>(.*?)</tr>");
    private static final Pattern TABLE_CELL_PATTERN = Pattern.compile("(?is)<td\\b[^>]*>(.*?)</td>");
    private static final Pattern OPTION_ROW_PATTERN = Pattern.compile(
            "^([A-Za-z0-9가-힣._/-]{2,})\\s+([A-Za-z0-9가-힣._()/-]{1,})\\s+(?:[0-9]+\\.\\s*)?(.+?)\\s+([^\\s]+)\\s+소비자가\\s*:\\s*([0-9,]+)원.*$"
    );

    private final HttpClient httpClient;
    private final KolabShopProductPageService productPageService;
    private final CrawledCatalogSnapshotService snapshotService;
    private final Clock clock;
    private final String baseUrl;
    private final boolean enabled;
    private final int maxItems;
    private final int maxCategoryPages;
    private final Duration timeout;
    private final List<String> categorySeeds;
    private final String userAgent;

    @Autowired
    public KolabShopCatalogCrawlerService(
            KolabShopProductPageService productPageService,
            CrawledCatalogSnapshotService snapshotService,
            @Value("${kolab.web.base-url:https://www.kolabshop.com}") String baseUrl,
            @Value("${kolab.crawler.enabled:false}") boolean enabled,
            @Value("${kolab.crawler.max-items:25}") int maxItems,
            @Value("${kolab.crawler.max-category-pages:3}") int maxCategoryPages,
            @Value("${kolab.crawler.timeout-seconds:6}") int timeoutSeconds,
            @Value("${kolab.crawler.category-seeds:10,104050,205050,302010,406010,701030,702010,801020,a0}") List<String> categorySeeds,
            @Value("${kolab.crawler.user-agent:KolabshopExperimentCrawler/0.1}") String userAgent
    ) {
        this(
                productPageService,
                snapshotService,
                Clock.systemUTC(),
                baseUrl,
                enabled,
                maxItems,
                maxCategoryPages,
                timeoutSeconds,
                categorySeeds,
                userAgent
        );
    }

    KolabShopCatalogCrawlerService(
            KolabShopProductPageService productPageService,
            CrawledCatalogSnapshotService snapshotService,
            Clock clock,
            String baseUrl,
            boolean enabled,
            int maxItems,
            int maxCategoryPages,
            int timeoutSeconds,
            List<String> categorySeeds,
            String userAgent
    ) {
        this.productPageService = productPageService;
        this.snapshotService = snapshotService;
        this.clock = clock;
        this.baseUrl = normalizeBaseUrl(baseUrl);
        this.enabled = enabled;
        this.maxItems = Math.max(1, Math.min(maxItems, 1000));
        this.maxCategoryPages = Math.max(1, Math.min(maxCategoryPages, 50));
        this.timeout = Duration.ofSeconds(Math.max(1, timeoutSeconds));
        this.categorySeeds = categorySeeds == null ? List.of() : List.copyOf(categorySeeds);
        this.userAgent = userAgent == null || userAgent.isBlank() ? "KolabshopExperimentCrawler/0.1" : userAgent.trim();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public CrawlResult crawlExperimentProductsToSnapshot() {
        CrawlResult result = crawlExperimentProducts();
        if (!result.products().isEmpty()) {
            snapshotService.writeProducts(result.products());
        }
        return result;
    }

    public CrawlResult crawlExperimentProducts() {
        if (!enabled) {
            return new CrawlResult(List.of(), List.of("Crawler is disabled by kolab.crawler.enabled=false"));
        }
        List<String> warnings = new ArrayList<>();
        Map<String, ProductSeed> productSeeds = discoverProductSeeds(warnings);
        List<CrawledCatalogProduct> products = new ArrayList<>();
        for (ProductSeed seed : productSeeds.values()) {
            if (products.size() >= maxItems) {
                break;
            }
            try {
                FetchResult fetched = fetch(seed.productUrl());
                if (fetched.statusCode() < 200 || fetched.statusCode() >= 300) {
                    warnings.add("Skipped " + seed.productUrl() + " because HTTP status was " + fetched.statusCode());
                    continue;
                }
                CrawledCatalogProduct parsed = parseProductPage(seed, fetched.body(), Instant.now(clock));
                if (parsed.usableForCatalogMerge()) {
                    products.add(parsed);
                } else {
                    warnings.add("Skipped " + seed.productUrl() + " because parsed item_id or product name was blank");
                }
            } catch (IOException | InterruptedException exception) {
                if (exception instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                warnings.add("Failed item crawl for " + seed.productUrl() + ": " + exception.getMessage());
            }
        }
        log.info("Kolabshop experiment-product crawl completed: {} products, {} warnings", products.size(), warnings.size());
        return new CrawlResult(List.copyOf(products), List.copyOf(warnings));
    }

    private Map<String, ProductSeed> discoverProductSeeds(List<String> warnings) {
        Map<String, ProductSeed> seeds = new LinkedHashMap<>();
        for (CategorySeed category : discoverCategorySeeds(warnings)) {
            if (seeds.size() >= maxItems) {
                break;
            }
            if (isDisallowedUrl(category.categoryUrl())) {
                warnings.add("Skipped disallowed category URL " + category.categoryUrl());
                continue;
            }
            try {
                FetchResult fetched = fetch(category.categoryUrl());
                if (fetched.statusCode() < 200 || fetched.statusCode() >= 300) {
                    warnings.add("Skipped category " + category.categoryUrl() + " because HTTP status was " + fetched.statusCode());
                    continue;
                }
                addProductSeeds(seeds, category, fetched.body());
                for (String pageUrl : discoverPaginationUrls(fetched.body(), category.categoryId())) {
                    if (seeds.size() >= maxItems) {
                        break;
                    }
                    FetchResult page = fetch(pageUrl);
                    if (page.statusCode() < 200 || page.statusCode() >= 300) {
                        warnings.add("Skipped category page " + pageUrl + " because HTTP status was " + page.statusCode());
                        continue;
                    }
                    addProductSeeds(seeds, category, page.body());
                }
            } catch (IOException | InterruptedException exception) {
                if (exception instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                warnings.add("Failed category crawl for " + category.categoryUrl() + ": " + exception.getMessage());
            }
        }
        return seeds;
    }

    private List<CategorySeed> discoverCategorySeeds(List<String> warnings) {
        Map<String, CategorySeed> categories = new LinkedHashMap<>();
        for (String categorySeed : categorySeeds) {
            String rootUrl = categoryUrl(categorySeed);
            String rootId = categoryId(rootUrl);
            if (isDisallowedUrl(rootUrl) || rootId.isBlank()) {
                warnings.add("Skipped invalid category seed " + categorySeed);
                continue;
            }
            categories.putIfAbsent(rootUrl, new CategorySeed(rootId, rootUrl));
            try {
                FetchResult fetched = fetch(rootUrl);
                if (fetched.statusCode() < 200 || fetched.statusCode() >= 300) {
                    warnings.add("Skipped category discovery for " + rootUrl + " because HTTP status was " + fetched.statusCode());
                    continue;
                }
                for (String categoryId : discoverCategoryIds(fetched.body())) {
                    if (!categoryId.startsWith(rootId)) {
                        continue;
                    }
                    String categoryUrl = categoryUrl(categoryId);
                    categories.putIfAbsent(categoryUrl, new CategorySeed(categoryId, categoryUrl));
                }
            } catch (IOException | InterruptedException exception) {
                if (exception instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                warnings.add("Failed category discovery for " + rootUrl + ": " + exception.getMessage());
            }
        }
        return List.copyOf(categories.values());
    }

    private void addProductSeeds(Map<String, ProductSeed> seeds, CategorySeed category, String html) {
        for (String itemId : discoverItemIds(html)) {
            if (seeds.size() >= maxItems) {
                break;
            }
            seeds.putIfAbsent(itemId, new ProductSeed(
                    itemId,
                    productPageService.productUrl(itemId),
                    category.categoryId(),
                    ""
            ));
        }
    }

    List<String> discoverItemIds(String html) {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        Matcher matcher = HREF_PATTERN.matcher(html == null ? "" : html);
        while (matcher.find()) {
            String href = decodeHtmlEntities(matcher.group(2)).trim();
            if (isDisallowedUrl(href) || !href.contains("/shop/item.php") && !href.contains("shop/item.php")) {
                continue;
            }
            String itemId = queryValue(href, ITEM_ID_PATTERN);
            if (!itemId.isBlank()) {
                ids.add(urlDecode(itemId));
            }
        }
        return List.copyOf(ids);
    }

    List<String> discoverCategoryIds(String html) {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        Matcher matcher = HREF_PATTERN.matcher(html == null ? "" : html);
        while (matcher.find()) {
            String href = decodeHtmlEntities(matcher.group(2)).trim();
            if (isDisallowedUrl(href) || !href.contains("/shop/list.php") && !href.contains("shop/list.php")) {
                continue;
            }
            String categoryId = queryValue(href, CATEGORY_ID_PATTERN);
            if (!categoryId.isBlank()) {
                ids.add(urlDecode(categoryId));
            }
        }
        return List.copyOf(ids);
    }

    List<String> discoverPaginationUrls(String html, String expectedCategoryId) {
        Map<Integer, String> pageUrls = new LinkedHashMap<>();
        Matcher matcher = HREF_PATTERN.matcher(html == null ? "" : html);
        while (matcher.find()) {
            String href = decodeHtmlEntities(matcher.group(2)).trim();
            if (isDisallowedUrl(href) || !href.contains("/shop/list.php") && !href.contains("shop/list.php")) {
                continue;
            }
            String categoryId = urlDecode(queryValue(href, CATEGORY_ID_PATTERN));
            String page = queryValue(href, PAGE_PATTERN);
            if (!safe(expectedCategoryId).equals(categoryId) || page.isBlank()) {
                continue;
            }
            int pageNumber = parseInt(page);
            if (pageNumber <= 1 || pageNumber > maxCategoryPages) {
                continue;
            }
            pageUrls.putIfAbsent(pageNumber, absoluteUrl(href));
        }
        return pageUrls.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(Map.Entry::getValue)
                .toList();
    }

    CrawledCatalogProduct parseProductPage(ProductSeed seed, String html, Instant crawledAt) {
        KolabShopProductPageService.ParsedPage page = productPageService.parseHtml(html);
        String itemId = seed.itemId();
        String productName = productName(page.title());
        String categoryName = categoryName(page.title());
        String bodyText = page.bodyText();
        List<CrawledCatalogOption> options = parseOptions(html, bodyText);
        List<String> warnings = new ArrayList<>();
        if (options.isEmpty()) {
            warnings.add("No option table rows were parsed from product page");
        }
        String description = stableDescription(bodyText);
        String hashSeed = String.join("\n", seed.productUrl(), page.title(), description, options.toString());
        return new CrawledCatalogProduct(
                itemId,
                seed.productUrl(),
                seed.categoryId(),
                firstNonBlank(categoryName, seed.categoryName()),
                productName,
                "",
                "",
                options.isEmpty() ? "" : firstNonBlank(options.getFirst().model(), options.getFirst().catNo()),
                page.metaDescription(),
                description,
                truncate(bodyText, 6000),
                contentHash(hashSeed),
                crawledAt.toString(),
                options,
                warnings
        );
    }

    List<CrawledCatalogOption> parseOptions(String html, String bodyText) {
        List<CrawledCatalogOption> options = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        int optionNo = 1;
        Matcher rowMatcher = TABLE_ROW_PATTERN.matcher(safe(html));
        while (rowMatcher.find()) {
            List<String> cells = tableCells(rowMatcher.group(1));
            if (cells.size() < 5 || !cells.get(4).contains("소비자가")) {
                continue;
            }
            String catNo = cells.get(0);
            String model = cells.get(1);
            String description = cells.get(2).replaceFirst("^[0-9]+\\.\\s*", "");
            String unit = cells.get(3);
            int observedPrice = parsePrice(cells.get(4));
            if (catNo.isBlank() && model.isBlank() && description.isBlank()) {
                continue;
            }
            String key = (catNo + "|" + model + "|" + description).toLowerCase(Locale.ROOT);
            if (!seen.add(key)) {
                continue;
            }
            options.add(new CrawledCatalogOption(
                    optionNo++,
                    firstNonBlank(catNo, model),
                    catNo,
                    model,
                    description,
                    unit,
                    observedPrice,
                    List.of("Observed page price is stored for operator context only and must be rechecked before quote.")
            ));
        }
        for (String rawLine : safe(bodyText).split("\\R")) {
            String line = rawLine.trim().replaceAll("\\s+", " ");
            if (!line.contains("소비자가") || !line.contains("원")) {
                continue;
            }
            Matcher textRowMatcher = OPTION_ROW_PATTERN.matcher(line);
            if (!textRowMatcher.matches()) {
                continue;
            }
            String catNo = textRowMatcher.group(1).trim();
            String model = textRowMatcher.group(2).trim();
            String description = textRowMatcher.group(3).trim();
            String unit = textRowMatcher.group(4).trim();
            int observedPrice = parsePrice(textRowMatcher.group(5));
            String key = (catNo + "|" + model + "|" + description).toLowerCase(Locale.ROOT);
            if (!seen.add(key)) {
                continue;
            }
            options.add(new CrawledCatalogOption(
                    optionNo++,
                    firstNonBlank(catNo, model),
                    catNo,
                    model,
                    description,
                    unit,
                    observedPrice,
                    List.of("Observed page price is stored for operator context only and must be rechecked before quote.")
            ));
        }
        return List.copyOf(options);
    }

    private List<String> tableCells(String rowHtml) {
        List<String> cells = new ArrayList<>();
        Matcher cellMatcher = TABLE_CELL_PATTERN.matcher(rowHtml == null ? "" : rowHtml);
        while (cellMatcher.find()) {
            cells.add(stripTags(cellMatcher.group(1)));
        }
        return cells;
    }

    private FetchResult fetch(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("Accept", "text/html,application/xhtml+xml")
                .header("User-Agent", userAgent)
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return new FetchResult(response.statusCode(), response.body());
    }

    private String categoryUrl(String seed) {
        String clean = safe(seed);
        if (clean.startsWith("http://") || clean.startsWith("https://")) {
            return clean;
        }
        return baseUrl + "/shop/list.php?ca_id=" + URLEncoder.encode(clean, StandardCharsets.UTF_8);
    }

    private String absoluteUrl(String href) {
        String clean = safe(href);
        if (clean.startsWith("http://") || clean.startsWith("https://")) {
            return clean;
        }
        if (clean.startsWith("/")) {
            return baseUrl + clean;
        }
        return baseUrl + "/" + clean;
    }

    private String categoryId(String categoryUrl) {
        return urlDecode(queryValue(categoryUrl, CATEGORY_ID_PATTERN));
    }

    private String productName(String title) {
        String clean = safe(title);
        int separator = clean.indexOf('|');
        if (separator >= 0) {
            clean = clean.substring(0, separator).trim();
        }
        int breadcrumb = clean.lastIndexOf('>');
        if (breadcrumb >= 0 && breadcrumb + 1 < clean.length()) {
            clean = clean.substring(breadcrumb + 1).trim();
        }
        return clean;
    }

    private String categoryName(String title) {
        String clean = safe(title);
        int separator = clean.indexOf('|');
        if (separator >= 0) {
            clean = clean.substring(0, separator).trim();
        }
        int breadcrumb = clean.lastIndexOf('>');
        if (breadcrumb > 0) {
            return clean.substring(0, breadcrumb).trim();
        }
        return "";
    }

    private String stableDescription(String bodyText) {
        String text = safe(bodyText);
        int start = indexOfAny(text, "※ 환율", "※", "제품상세정보", "상품 정보");
        if (start >= 0) {
            text = text.substring(start);
        }
        int end = indexOfAny(text, "상품 정보 고시", "배송/교환", "관련상품", "고객센터", "공지사항");
        if (end > 0) {
            text = text.substring(0, end);
        }
        return truncate(text.replaceAll("\\s+", " ").trim(), 2500);
    }

    private int indexOfAny(String text, String... needles) {
        int best = -1;
        for (String needle : needles) {
            int found = text.indexOf(needle);
            if (found >= 0 && (best < 0 || found < best)) {
                best = found;
            }
        }
        return best;
    }

    private boolean isDisallowedUrl(String url) {
        String lower = safe(url).toLowerCase(Locale.ROOT);
        return lower.contains("/shop/search.php")
                || lower.contains("/bbs/search.php")
                || lower.contains("/search.php")
                || lower.contains("/bbs/login")
                || lower.contains("/shop/cart")
                || lower.contains("/shop/order")
                || lower.contains("/shop/checkout");
    }

    private String queryValue(String url, Pattern pattern) {
        Matcher matcher = pattern.matcher(url == null ? "" : url);
        return matcher.find() ? matcher.group(1) : "";
    }

    private String urlDecode(String value) {
        return java.net.URLDecoder.decode(safe(value), StandardCharsets.UTF_8);
    }

    private String decodeHtmlEntities(String value) {
        return safe(value)
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#039;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">");
    }

    private String stripTags(String html) {
        return decodeHtmlEntities(safe(html).replaceAll("(?is)<[^>]+>", " "))
                .replaceAll("\\s+", " ")
                .trim();
    }

    private int parsePrice(String value) {
        Matcher matcher = PRICE_PATTERN.matcher(safe(value) + "원");
        if (!matcher.find()) {
            return 0;
        }
        try {
            return Integer.parseInt(matcher.group(1).replace(",", ""));
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    private int parseInt(String value) {
        try {
            return Integer.parseInt(safe(value));
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            String clean = safe(value);
            if (!clean.isBlank()) {
                return clean;
            }
        }
        return "";
    }

    private String contentHash(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(safe(content).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 digest unavailable", exception);
        }
    }

    private String normalizeBaseUrl(String value) {
        String clean = safe(value);
        if (clean.endsWith("/")) {
            return clean.substring(0, clean.length() - 1);
        }
        return clean.isBlank() ? "https://www.kolabshop.com" : clean;
    }

    private String truncate(String value, int limit) {
        String clean = safe(value);
        return clean.length() <= limit ? clean : clean.substring(0, limit);
    }

    private String safe(String value) {
        return value == null ? "" : value.trim();
    }

    private record FetchResult(int statusCode, String body) {
    }

    record ProductSeed(String itemId, String productUrl, String categoryId, String categoryName) {
        ProductSeed {
            itemId = itemId == null ? "" : itemId.trim();
            productUrl = productUrl == null ? "" : productUrl.trim();
            categoryId = categoryId == null ? "" : categoryId.trim();
            categoryName = categoryName == null ? "" : categoryName.trim();
        }
    }

    private record CategorySeed(String categoryId, String categoryUrl) {
        private CategorySeed {
            categoryId = categoryId == null ? "" : categoryId.trim();
            categoryUrl = categoryUrl == null ? "" : categoryUrl.trim();
        }
    }

    public record CrawlResult(List<CrawledCatalogProduct> products, List<String> warnings) {
        public CrawlResult {
            products = products == null ? List.of() : List.copyOf(products);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }
    }
}
