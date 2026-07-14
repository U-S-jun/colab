package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.AvailabilityCheckRequest;
import com.colab.kolabshop.service.SupplierDirectoryService.SupplierProfile;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class HermesAgentClient {
    private static final Logger log = LoggerFactory.getLogger(HermesAgentClient.class);

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final boolean enabled;
    private final String baseUrl;
    private final String apiKey;
    private final int timeoutSeconds;
    private final int pollIntervalMillis;
    private final int runStartMaxAttempts;
    private final int runStartBaseDelayMillis;
    private final int runStartMaxDelayMillis;
    private final int runStartMinIntervalMillis;
    private final Object runStartLock = new Object();
    private Instant nextRunStartAttemptAt = Instant.EPOCH;

    public HermesAgentClient(
            ObjectMapper objectMapper,
            @Value("${kolab.hermes.enabled:true}") boolean enabled,
            @Value("${kolab.hermes.api.base-url:http://127.0.0.1:8642/v1}") String baseUrl,
            @Value("${kolab.hermes.api.key:}") String apiKey,
            @Value("${kolab.hermes.timeout-seconds:90}") int timeoutSeconds,
            @Value("${kolab.hermes.poll-interval-millis:2000}") int pollIntervalMillis,
            @Value("${kolab.hermes.run-start-max-attempts:8}") int runStartMaxAttempts,
            @Value("${kolab.hermes.run-start-base-delay-millis:15000}") int runStartBaseDelayMillis,
            @Value("${kolab.hermes.run-start-max-delay-millis:60000}") int runStartMaxDelayMillis,
            @Value("${kolab.hermes.run-start-min-interval-millis:20000}") int runStartMinIntervalMillis
    ) {
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.baseUrl = normalizeBaseUrl(baseUrl);
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.timeoutSeconds = Math.max(10, timeoutSeconds);
        this.pollIntervalMillis = Math.max(500, pollIntervalMillis);
        this.runStartMaxAttempts = Math.max(1, runStartMaxAttempts);
        this.runStartBaseDelayMillis = Math.max(500, runStartBaseDelayMillis);
        this.runStartMaxDelayMillis = Math.max(this.runStartBaseDelayMillis, runStartMaxDelayMillis);
        this.runStartMinIntervalMillis = Math.max(0, runStartMinIntervalMillis);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public boolean isConfigured() {
        return enabled && !baseUrl.isBlank() && !apiKey.isBlank();
    }

    public HermesAvailabilityResult checkAvailability(
            long jobId,
            AvailabilityCheckRequest request,
            SupplierProfile supplier
    ) {
        if (!isConfigured()) {
            return unavailable("Hermes API 설정이 없습니다. .env의 HERMES_API_KEY와 HERMES_API_BASE_URL을 확인하세요.");
        }

        try {
            String runId = startRun(jobId, request, supplier);
            return waitForRun(runId);
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("Hermes availability check failed: {}", exception.getMessage());
            return new HermesAvailabilityResult(
                    "failed",
                    false,
                    "",
                    "",
                    "",
                    "",
                    "",
                    Instant.now(),
                    0.0,
                    List.of("Hermes 호출 실패: " + exception.getMessage()),
                    "",
                    ""
            );
        } catch (RuntimeException exception) {
            log.warn("Hermes availability check failed: {}", exception.getMessage());
            return new HermesAvailabilityResult(
                    "failed",
                    false,
                    "",
                    "",
                    "",
                    "",
                    "",
                    Instant.now(),
                    0.0,
                    List.of("Hermes 응답 처리 실패: " + exception.getMessage()),
                    "",
                    ""
            );
        }
    }

    private String startRun(long jobId, AvailabilityCheckRequest request, SupplierProfile supplier)
            throws IOException, InterruptedException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("session_id", "kolab-availability-" + jobId);
        body.put("instructions", instructions());
        body.put("input", inputPayload(request, supplier));

        String jsonBody = objectMapper.writeValueAsString(body);
        HttpResponse<String> response = null;
        for (int attempt = 1; attempt <= runStartMaxAttempts; attempt++) {
            response = sendRunStartRequest(jsonBody);
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                break;
            }
            if (!isRetryableStartStatus(response.statusCode()) || attempt == runStartMaxAttempts) {
                throw new IOException("Hermes run start returned HTTP " + response.statusCode()
                        + " after " + attempt + " attempt(s)");
            }
            long delayMillis = runStartDelayMillis(response, attempt);
            log.info(
                    "Hermes run start returned HTTP {}. Retrying in {} ms ({}/{})",
                    response.statusCode(),
                    delayMillis,
                    attempt + 1,
                    runStartMaxAttempts
            );
            Thread.sleep(delayMillis);
        }
        if (response == null || response.statusCode() < 200 || response.statusCode() >= 300) {
            int statusCode = response == null ? 0 : response.statusCode();
            throw new IOException("Hermes run start returned HTTP " + statusCode);
        }
        JsonNode root = objectMapper.readTree(response.body());
        String runId = text(root, "run_id", "id");
        if (runId.isBlank()) {
            throw new IOException("Hermes run_id missing.");
        }
        return runId;
    }

    private HttpResponse<String> sendRunStartRequest(String jsonBody) throws IOException, InterruptedException {
        waitForRunStartSlot();
        HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(endpoint("/runs")))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", authorizationHeader())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();
        return httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());
    }

    private void waitForRunStartSlot() throws InterruptedException {
        if (runStartMinIntervalMillis <= 0) {
            return;
        }
        synchronized (runStartLock) {
            Instant now = Instant.now();
            if (nextRunStartAttemptAt.isAfter(now)) {
                Thread.sleep(Duration.between(now, nextRunStartAttemptAt).toMillis());
            }
            nextRunStartAttemptAt = Instant.now().plusMillis(runStartMinIntervalMillis);
        }
    }

    private boolean isRetryableStartStatus(int statusCode) {
        return statusCode == 408
                || statusCode == 429
                || statusCode == 500
                || statusCode == 502
                || statusCode == 503
                || statusCode == 504;
    }

    private long runStartDelayMillis(HttpResponse<?> response, int attempt) {
        Optional<Long> retryAfterMillis = response.headers()
                .firstValue("Retry-After")
                .flatMap(this::parseRetryAfterMillis);
        if (retryAfterMillis.isPresent()) {
            return Math.min(runStartMaxDelayMillis, Math.max(runStartBaseDelayMillis, retryAfterMillis.get()));
        }
        long multiplier = 1L << Math.min(8, Math.max(0, attempt - 1));
        long delay = (long) runStartBaseDelayMillis * multiplier;
        return Math.min(runStartMaxDelayMillis, delay);
    }

    private Optional<Long> parseRetryAfterMillis(String value) {
        try {
            long seconds = Long.parseLong(clean(value));
            return Optional.of(Math.max(0, seconds) * 1000L);
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    private HermesAvailabilityResult waitForRun(String runId) throws IOException, InterruptedException {
        Instant deadline = Instant.now().plusSeconds(timeoutSeconds);
        String lastStatus = "";
        while (Instant.now().isBefore(deadline)) {
            Thread.sleep(pollIntervalMillis);
            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(endpoint("/runs/" + runId)))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", authorizationHeader())
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IOException("Hermes run status returned HTTP " + response.statusCode());
            }

            JsonNode root = objectMapper.readTree(response.body());
            lastStatus = text(root, "status");
            if ("completed".equalsIgnoreCase(lastStatus)) {
                String output = outputText(root);
                return parseOutput(runId, output);
            }
            if ("failed".equalsIgnoreCase(lastStatus)
                    || "stopped".equalsIgnoreCase(lastStatus)
                    || "cancelled".equalsIgnoreCase(lastStatus)) {
                return new HermesAvailabilityResult(
                        "failed",
                        false,
                        "",
                        "",
                        "",
                        "",
                        "",
                        Instant.now(),
                        0.0,
                        List.of("Hermes run ended with status: " + lastStatus),
                        runId,
                        response.body()
                );
            }
        }
        return new HermesAvailabilityResult(
                "failed",
                false,
                "",
                "",
                "",
                "",
                "",
                Instant.now(),
                0.0,
                List.of("Hermes 조회가 " + timeoutSeconds + "초 안에 완료되지 않았습니다. 마지막 상태: " + lastStatus),
                runId,
                ""
        );
    }

    private HermesAvailabilityResult parseOutput(String runId, String output) throws IOException {
        Optional<String> json = extractJson(output);
        if (json.isEmpty()) {
            return new HermesAvailabilityResult(
                    "needs_review",
                    false,
                    "",
                    "",
                    "",
                    "",
                    "",
                    Instant.now(),
                    0.0,
                    List.of("Hermes 응답에서 JSON 결과를 찾지 못했습니다."),
                    runId,
                    output
            );
        }
        JsonNode root = objectMapper.readTree(json.get());
        return new HermesAvailabilityResult(
                defaultText(text(root, "status"), "needs_review"),
                bool(root, "matched"),
                text(root, "matched_product_name", "matchedProductName"),
                text(root, "stock_text", "stockText"),
                text(root, "lead_time_text", "leadTimeText"),
                text(root, "price_text", "priceText"),
                text(root, "evidence_url", "evidenceUrl"),
                parseInstant(text(root, "checked_at", "checkedAt")).orElseGet(Instant::now),
                number(root, "confidence"),
                stringArray(root.path("warnings")),
                runId,
                output
        );
    }

    private String instructions() {
        return """
                You are a browser agent dedicated to Kolabshop supplier availability checks.
                Stay within the allowed supplier domains given in the input when allowed_domains is not empty.
                If allowed_domains is empty, this is an unprofiled supplier discovery check: start from candidate_urls, then use public supplier/manufacturer pages found from the maker, brand, model, Cat.No, and Kolabshop page context.
                You may log in only if the current browser/session already has the required supplier access.
                Never add items to cart, order, checkout, pay, change account settings, or submit forms that mutate business state.
                Stop and return status "needs_review" for CAPTCHA, two-factor authentication, login failure, ambiguous product identity, or missing stock/lead-time evidence.
                Apply the supplier-specific site hints in the input before deciding evidence is missing.
                For unprofiled supplier discovery, do not claim a supplier is verified; return the best evidence URL and warnings about uncertainty.
                Inspect product option/order areas, including iframes and dynamically loaded frames, when stock or price is not visible on the parent product page.
                Use only information visible on the supplier site. Do not guess stock, lead time, price, or product identity.
                Prefer the exact row that matches the requested model or Cat.No. over page-level generic shipping text.
                Treat planned stock or incoming-stock counts as stock context, not as lead_time_text unless a concrete date or dispatch schedule is visible.
                Return status "succeeded" only when you have item-specific stock, price, or lead-time evidence from the matched product row.
                Return only one JSON object. No markdown.
                Required JSON fields:
                {
                  "status": "succeeded" | "needs_review" | "failed",
                  "matched": boolean,
                  "matched_product_name": string,
                  "stock_text": string,
                  "lead_time_text": string,
                  "price_text": string,
                  "evidence_url": string,
                  "checked_at": string,
                  "confidence": number,
                  "warnings": [string]
                }
                """;
    }

    private String inputPayload(AvailabilityCheckRequest request, SupplierProfile supplier) throws IOException {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("task", "supplier_availability_check");
        payload.put("supplier", Map.of(
                "id", supplier.id(),
                "name", supplier.name(),
                "homepage", supplier.homepage(),
                "allowed_domains", supplier.allowedDomains(),
                "direct_url_templates", supplier.directUrlTemplates(),
                "candidate_urls", candidateUrls(request, supplier),
                "site_hints", siteHints(supplier)
        ));
        payload.put("product", productPayload(request));
        payload.put("search_priority", searchPriority(request));
        payload.put("success_criteria", List.of(
                "Open the matched product detail page.",
                "Find the row that exactly matches the requested model or Cat.No when an option/order table exists.",
                "Extract item-specific stock, lead time, and price text with labels.",
                "Put planned-stock or incoming-stock counts in stock_text with the current stock labels.",
                "Use generic delivery text only as lead-time context, not as proof of item stock."
        ));
        payload.put("read_only", true);
        payload.put("forbidden_actions", List.of("add_to_cart", "order", "checkout", "payment", "account_change"));
        return """
                Run the following supplier availability check and return only the required JSON.

                %s
                """.formatted(objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(payload));
    }

    private Map<String, Object> productPayload(AvailabilityCheckRequest request) {
        Map<String, Object> product = new LinkedHashMap<>();
        product.put("kolab_item_id", clean(request.itemId()));
        product.put("name", clean(request.productName()));
        product.put("model", clean(request.model()));
        product.put("cat_no", clean(request.catNo()));
        product.put("quantity", request.quantity() == null ? 0 : request.quantity());
        return product;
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

    List<String> siteHints(SupplierProfile supplier) {
        return supplier.siteHints();
    }

    private List<String> candidateUrls(AvailabilityCheckRequest request, SupplierProfile supplier) {
        List<String> urls = new ArrayList<>();
        for (String template : supplier.directUrlTemplates()) {
            Optional<String> expanded = expandTemplate(template, request);
            expanded.ifPresent(urls::add);
        }
        return urls;
    }

    private Optional<String> expandTemplate(String template, AvailabilityCheckRequest request) {
        String expanded = clean(template);
        if (expanded.isBlank()) {
            return Optional.empty();
        }
        Map<String, String> values = Map.of(
                "cat_no", clean(request.catNo()),
                "model", clean(request.model()),
                "item_id", clean(request.itemId())
        );
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String placeholder = "{" + entry.getKey() + "}";
            if (expanded.contains(placeholder)) {
                if (entry.getValue().isBlank()) {
                    return Optional.empty();
                }
                expanded = expanded.replace(placeholder, encodeUrlPart(entry.getValue()));
            }
        }
        return Optional.of(expanded);
    }

    private String encodeUrlPart(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private HermesAvailabilityResult unavailable(String warning) {
        return new HermesAvailabilityResult(
                "needs_review",
                false,
                "",
                "",
                "",
                "",
                "",
                Instant.now(),
                0.0,
                List.of(warning),
                "",
                ""
        );
    }

    private String outputText(JsonNode root) {
        JsonNode output = root.path("output");
        if (output.isTextual()) {
            return output.asText();
        }
        if (output.isArray() || output.isObject()) {
            return output.toString();
        }
        return root.toString();
    }

    private Optional<String> extractJson(String text) {
        String value = clean(text);
        int start = value.indexOf('{');
        int end = value.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return Optional.empty();
        }
        return Optional.of(value.substring(start, end + 1));
    }

    private String endpoint(String path) {
        return baseUrl + path;
    }

    private String authorizationHeader() {
        return "Bearer " + apiKey;
    }

    private String normalizeBaseUrl(String value) {
        String normalized = value == null || value.isBlank() ? "http://127.0.0.1:8642/v1" : value.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private String text(JsonNode node, String... names) {
        for (String name : names) {
            JsonNode value = node.path(name);
            if (value.isTextual()) {
                return value.asText("");
            }
            if (value.isNumber() || value.isBoolean()) {
                return value.asText("");
            }
        }
        return "";
    }

    private boolean bool(JsonNode node, String name) {
        JsonNode value = node.path(name);
        if (value.isBoolean()) {
            return value.asBoolean();
        }
        if (value.isTextual()) {
            return Boolean.parseBoolean(value.asText());
        }
        return false;
    }

    private double number(JsonNode node, String name) {
        JsonNode value = node.path(name);
        if (value.isNumber()) {
            return value.asDouble();
        }
        if (value.isTextual()) {
            try {
                return Double.parseDouble(value.asText());
            } catch (NumberFormatException ignored) {
                return 0.0;
            }
        }
        return 0.0;
    }

    private List<String> stringArray(JsonNode node) {
        if (!node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        node.forEach(item -> {
            if (item.isTextual()) {
                values.add(item.asText());
            }
        });
        return values;
    }

    private Optional<Instant> parseInstant(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(value));
        } catch (RuntimeException ignored) {
            return Optional.empty();
        }
    }

    private String defaultText(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
