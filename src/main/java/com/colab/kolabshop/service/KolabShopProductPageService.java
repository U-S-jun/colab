package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.ProductHit;
import com.colab.kolabshop.dto.ProductPageEvidence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class KolabShopProductPageService {
    private static final Logger log = LoggerFactory.getLogger(KolabShopProductPageService.class);
    private static final Pattern TITLE_PATTERN = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");
    private static final Pattern META_PATTERN = Pattern.compile("(?is)<meta\\b[^>]*>");
    private static final Pattern NAME_ATTR_PATTERN = Pattern.compile("(?is)\\bname\\s*=\\s*(['\"])(.*?)\\1");
    private static final Pattern CONTENT_ATTR_PATTERN = Pattern.compile("(?is)\\bcontent\\s*=\\s*(['\"])(.*?)\\1");
    private static final Pattern HREF_ATTR_PATTERN = Pattern.compile("(?is)\\bhref\\s*=\\s*(['\"])(.*?)\\1");
    private static final Pattern NUMERIC_ENTITY_PATTERN = Pattern.compile("&#(x?[0-9A-Fa-f]+);");

    private final HttpClient httpClient;
    private final String baseUrl;
    private final Duration requestTimeout;
    private final int maxBodyChars;
    private final boolean enabled;
    private final ConcurrentHashMap<String, ProductPageEvidence> cache = new ConcurrentHashMap<>();

    public KolabShopProductPageService(
            @Value("${kolab.web.base-url:https://www.kolabshop.com}") String baseUrl,
            @Value("${kolab.web.page-timeout-seconds:4}") int timeoutSeconds,
            @Value("${kolab.web.page-summary-chars:3500}") int maxBodyChars,
            @Value("${kolab.web.page-fetch-enabled:true}") boolean enabled
    ) {
        this.baseUrl = normalizeBaseUrl(baseUrl);
        this.requestTimeout = Duration.ofSeconds(Math.max(1, timeoutSeconds));
        this.maxBodyChars = Math.max(500, maxBodyChars);
        this.enabled = enabled;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.max(1, timeoutSeconds)))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public List<ProductPageEvidence> fetchCandidatePages(List<ProductHit> hits, int limit) {
        int effectiveLimit = Math.max(0, limit);
        if (!enabled || effectiveLimit == 0 || hits == null || hits.isEmpty()) {
            return List.of();
        }
        Set<String> itemIds = new LinkedHashSet<>();
        for (ProductHit hit : hits) {
            if (hit != null && hit.itemId() != null && !hit.itemId().isBlank()) {
                itemIds.add(hit.itemId());
            }
            if (itemIds.size() >= effectiveLimit) {
                break;
            }
        }
        return itemIds.stream()
                .map(this::fetchPage)
                .toList();
    }

    public String productUrl(String itemId) {
        String encoded = URLEncoder.encode(itemId == null ? "" : itemId, StandardCharsets.UTF_8)
                .replace("+", "%20");
        return baseUrl + "/shop/item.php?it_id=" + encoded;
    }

    public ProductPageEvidence fetchProductPage(String itemId) {
        if (!enabled || itemId == null || itemId.isBlank()) {
            return failed(itemId, productUrl(itemId), 0, "코랩샵 제품 페이지 수집이 비활성화되어 있습니다.");
        }
        return fetchPage(itemId);
    }

    private ProductPageEvidence fetchPage(String itemId) {
        return cache.computeIfAbsent(itemId, this::fetchPageUncached);
    }

    private ProductPageEvidence fetchPageUncached(String itemId) {
        String url = productUrl(itemId);
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(requestTimeout)
                    .header("Accept", "text/html,application/xhtml+xml")
                    .header("User-Agent", "KolabshopInquiryMvp/0.1")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return failed(itemId, url, response.statusCode(), "HTTP " + response.statusCode());
            }
            ParsedPage parsed = parseHtml(response.body());
            return new ProductPageEvidence(
                    itemId,
                    url,
                    "fetched",
                    response.statusCode(),
                    parsed.title(),
                    parsed.metaDescription(),
                    truncate(parsed.bodyText(), maxBodyChars),
                    parsed.externalLinks(),
                    ""
            );
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("Kolabshop product page fetch failed for {}: {}", itemId, exception.getMessage());
            return failed(itemId, url, 0, exception.getMessage());
        } catch (RuntimeException exception) {
            log.warn("Kolabshop product page fetch failed for {}: {}", itemId, exception.getMessage());
            return failed(itemId, url, 0, exception.getMessage());
        }
    }

    private ProductPageEvidence failed(String itemId, String url, int status, String reason) {
        return new ProductPageEvidence(itemId, url, "failed", status, "", "", "", List.of(), reason);
    }

    ParsedPage parseHtml(String html) {
        String safeHtml = html == null ? "" : html;
        return new ParsedPage(
                truncate(extractTitle(safeHtml), 180),
                truncate(extractMetaDescription(safeHtml), 260),
                htmlToVisibleText(safeHtml),
                extractExternalLinks(safeHtml)
        );
    }

    private String extractTitle(String html) {
        Matcher matcher = TITLE_PATTERN.matcher(html);
        return matcher.find() ? normalizeWhitespace(decodeHtmlEntities(stripTags(matcher.group(1)))) : "";
    }

    private String extractMetaDescription(String html) {
        Matcher metaMatcher = META_PATTERN.matcher(html);
        while (metaMatcher.find()) {
            String tag = metaMatcher.group();
            String name = attrValue(NAME_ATTR_PATTERN, tag);
            if (!"description".equalsIgnoreCase(name)) {
                continue;
            }
            return normalizeWhitespace(decodeHtmlEntities(attrValue(CONTENT_ATTR_PATTERN, tag)));
        }
        return "";
    }

    private String attrValue(Pattern pattern, String tag) {
        Matcher matcher = pattern.matcher(tag);
        return matcher.find() ? matcher.group(2).trim() : "";
    }

    private List<String> extractExternalLinks(String html) {
        Matcher matcher = HREF_ATTR_PATTERN.matcher(html == null ? "" : html);
        Set<String> links = new LinkedHashSet<>();
        while (matcher.find()) {
            String href = decodeHtmlEntities(matcher.group(2)).trim();
            if (!href.startsWith("http://") && !href.startsWith("https://")) {
                continue;
            }
            try {
                URI uri = URI.create(href);
                URI base = URI.create(baseUrl);
                String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
                String baseHost = base.getHost() == null ? "" : base.getHost().toLowerCase();
                if (host.isBlank() || host.equals(baseHost)) {
                    continue;
                }
                links.add(href);
            } catch (RuntimeException ignored) {
            }
            if (links.size() >= 8) {
                break;
            }
        }
        return List.copyOf(links);
    }

    private String htmlToVisibleText(String html) {
        String withoutBlocks = html
                .replaceAll("(?is)<(script|style|noscript|svg|iframe)\\b[^>]*>.*?</\\1>", " ")
                .replaceAll("(?is)<!--.*?-->", " ");
        String withBreaks = withoutBlocks
                .replaceAll("(?is)<br\\b[^>]*>", "\n")
                .replaceAll("(?is)</(p|div|li|tr|table|section|article|h[1-6])>", "\n");
        String text = stripTags(withBreaks);
        return normalizeLines(decodeHtmlEntities(text));
    }

    private String stripTags(String value) {
        return value.replaceAll("(?is)<[^>]+>", " ");
    }

    private String decodeHtmlEntities(String value) {
        String decoded = value
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#039;", "'")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">");
        Matcher matcher = NUMERIC_ENTITY_PATTERN.matcher(decoded);
        StringBuilder builder = new StringBuilder();
        while (matcher.find()) {
            String raw = matcher.group(1);
            try {
                int codePoint = raw.startsWith("x") || raw.startsWith("X")
                        ? Integer.parseInt(raw.substring(1), 16)
                        : Integer.parseInt(raw);
                matcher.appendReplacement(builder, Matcher.quoteReplacement(new String(Character.toChars(codePoint))));
            } catch (IllegalArgumentException exception) {
                matcher.appendReplacement(builder, Matcher.quoteReplacement(matcher.group()));
            }
        }
        matcher.appendTail(builder);
        return builder.toString();
    }

    private String normalizeWhitespace(String value) {
        return value.replaceAll("\\s+", " ").trim();
    }

    private String normalizeLines(String value) {
        String normalized = value
                .replace("\r", "\n")
                .replaceAll("[\\t\\x0B\\f ]+", " ")
                .replaceAll(" *\\n *", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
        return normalized.lines()
                .map(String::trim)
                .filter(line -> !line.isBlank())
                .reduce((left, right) -> left + "\n" + right)
                .orElse("");
    }

    private String truncate(String value, int limit) {
        if (value == null || value.length() <= limit) {
            return value == null ? "" : value;
        }
        return value.substring(0, Math.max(0, limit - 1)) + "...";
    }

    private String normalizeBaseUrl(String value) {
        String normalized = value == null || value.isBlank() ? "https://www.kolabshop.com" : value.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    record ParsedPage(String title, String metaDescription, String bodyText, List<String> externalLinks) {
    }
}
