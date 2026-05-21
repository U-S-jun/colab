package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.CodexLoginResponse;
import com.colab.kolabshop.dto.LlmAnalysisSuggestion;
import com.colab.kolabshop.dto.LlmStatusResponse;
import com.colab.kolabshop.dto.StructuredInquiry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class LlmAssistService {
    private static final Logger log = LoggerFactory.getLogger(LlmAssistService.class);
    private static final String SYSTEM_PROMPT = """
            You structure Korean B2B lab-supply purchase inquiries for an operator dashboard.
            Return only JSON matching this shape:
            {
              "query": string,
              "intents": ["quote"|"stock_check"|"delivery_check"|"tax_invoice"|"purchase_agent"|"order_support"|"product_lookup"|"general_inquiry"],
              "product_mentions": [{"text": string, "normalized_text": string, "reason": string}],
              "product_codes": [string],
              "quantities": [{"text": string, "amount": number, "unit": string}],
              "specs": [{"text": string, "type": "volume"|"weight"|"length"|"format"|"spec"}],
              "urls": [string],
              "requested_outputs": [string],
              "admin_requests": [string],
              "unclear_parts": [string],
              "confidence": number,
              "source": "llm"
            }
            Do not invent catalog availability, stock, lead time, price, or tax eligibility.
            """;
    private static final String ANALYSIS_PROMPT = """
            You improve Korean B2B lab-supply inquiry analysis for a Kolabshop operator.
            You will receive JSON containing the original inquiry, structured inquiry, candidate products,
            Kolabshop product-page summaries for up to two top candidates, rule-based match result,
            missing information, blocked auto-answers, and similar inquiries.

            Return only JSON matching this shape:
            {
              "match_status": "exact_match"|"candidate"|"ambiguous"|"low_confidence"|"no_match",
              "confidence": number,
              "selected_item_id": string,
              "selected_option_model": string,
              "operator_summary": string,
              "next_actions": [string],
              "risk_flags": [string],
              "missing_info": [string],
              "follow_up_questions": [string],
              "customer_message": string
            }

            Use only candidate_products for selected_item_id and selected_option_model.
            Use candidate_product_pages only as supplementary evidence for product identity, specifications, and option context.
            Do not invent products, prices, stock, lead time, tax eligibility, or purchase-agent feasibility.
            Never confirm real-time stock, delivery date, final quote amount, tax invoice eligibility, or purchase-agent feasibility.
            Make the operator_summary and next_actions concrete enough for an operator to process quickly.
            Make the customer_message polite, short, and clear that a 담당자 will confirm stock, lead time, quote, and eligibility.
            """;

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String provider;
    private final String endpoint;
    private final String apiKey;
    private final String model;
    private final String codexCommand;
    private final String codexModel;
    private final int codexTimeoutSeconds;
    private final AtomicBoolean codexRuntimeEnabled = new AtomicBoolean(false);
    private final Object codexLoginLock = new Object();
    private final StringBuilder codexLoginOutput = new StringBuilder();
    private volatile Process codexLoginProcess;

    public LlmAssistService(
            ObjectMapper objectMapper,
            @Value("${kolab.llm.provider:http}") String provider,
            @Value("${kolab.llm.endpoint:}") String endpoint,
            @Value("${kolab.llm.api-key:}") String apiKey,
            @Value("${kolab.llm.model:gpt-4o-mini}") String model,
            @Value("${kolab.llm.codex.command:codex}") String codexCommand,
            @Value("${kolab.llm.codex.model:}") String codexModel,
            @Value("${kolab.llm.codex.timeout-seconds:90}") int codexTimeoutSeconds
    ) {
        this.objectMapper = objectMapper;
        this.provider = provider == null || provider.isBlank() ? "http" : provider.trim();
        this.endpoint = endpoint == null ? "" : endpoint.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null || model.isBlank() ? "gpt-4o-mini" : model.trim();
        this.codexCommand = codexCommand == null || codexCommand.isBlank() ? "codex" : codexCommand.trim();
        this.codexModel = codexModel == null ? "" : codexModel.trim();
        this.codexTimeoutSeconds = Math.max(10, codexTimeoutSeconds);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public boolean isConfigured() {
        if (shouldUseCodexCli()) {
            return !codexCommand.isBlank();
        }
        if (isAutoProvider() && !isHttpConfigured() && codexStatus().loggedIn()) {
            return true;
        }
        return isHttpConfigured();
    }

    public LlmStatusResponse status() {
        CodexStatus codexStatus = codexStatus();
        boolean codexLoginActive = codexLoginProcess != null && codexLoginProcess.isAlive();
        return new LlmStatusResponse(
                activeProvider(codexStatus),
                isConfigured(),
                isHttpConfigured(),
                codexRuntimeEnabled.get(),
                codexStatus.loggedIn(),
                codexLoginActive,
                codexStatus.output(),
                recentCodexLoginOutput()
        );
    }

    public CodexLoginResponse beginCodexLogin() {
        codexRuntimeEnabled.set(true);
        CodexStatus status = codexStatus();
        if (status.loggedIn()) {
            return new CodexLoginResponse(false, true, "Codex CLI is already logged in.", status.output());
        }
        synchronized (codexLoginLock) {
            if (codexLoginProcess != null && codexLoginProcess.isAlive()) {
                return new CodexLoginResponse(true, false, "Codex login is already running.", recentCodexLoginOutput());
            }
            codexLoginOutput.setLength(0);
            try {
                ProcessBuilder processBuilder = new ProcessBuilder(codexCommand, "login", "--device-auth")
                        .redirectErrorStream(true)
                        .directory(Path.of(".").toAbsolutePath().normalize().toFile());
                codexLoginProcess = processBuilder.start();
                Thread reader = new Thread(() -> captureCodexLoginOutput(codexLoginProcess), "codex-login-output");
                reader.setDaemon(true);
                reader.start();
                sleepSilently(2500);
                return new CodexLoginResponse(true, false, "Codex device login started.", recentCodexLoginOutput());
            } catch (IOException exception) {
                return new CodexLoginResponse(false, false, "Failed to start Codex login.", exception.getMessage());
            }
        }
    }

    private boolean isHttpConfigured() {
        return !endpoint.isBlank() && !apiKey.isBlank();
    }

    public Optional<StructuredInquiry> tryStructure(String message) {
        if (!isConfigured()) {
            return Optional.empty();
        }
        if (shouldUseCodexCli()) {
            return tryStructureWithCodexCli(message);
        }
        if (isAutoProvider() && !isHttpConfigured() && codexStatus().loggedIn()) {
            return tryStructureWithCodexCli(message);
        }
        return tryStructureWithHttp(message);
    }

    public Optional<LlmAnalysisSuggestion> tryAnalyzeResult(Map<String, Object> context) {
        if (!isConfigured()) {
            return Optional.empty();
        }
        try {
            String contextJson = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(context);
            if (shouldUseCodexCli()) {
                return tryAnalyzeResultWithCodexCli(contextJson);
            }
            if (isAutoProvider() && !isHttpConfigured() && codexStatus().loggedIn()) {
                return tryAnalyzeResultWithCodexCli(contextJson);
            }
            return tryAnalyzeResultWithHttp(contextJson);
        } catch (IOException exception) {
            log.warn("Second-pass LLM analysis context serialization failed: {}", exception.getMessage());
            return Optional.empty();
        }
    }

    private Optional<StructuredInquiry> tryStructureWithHttp(String message) {
        try {
            log.info("Invoking LLM via http provider.");
            HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(12))
                    .header("Content-Type", "application/json")
                    .header("Authorization", authorizationHeader())
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody(SYSTEM_PROMPT, message)))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("LLM http provider returned status {}.", response.statusCode());
                return Optional.empty();
            }
            return parseResponse(response.body());
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("LLM http provider failed: {}", exception.getMessage());
            return Optional.empty();
        } catch (RuntimeException exception) {
            log.warn("LLM http provider failed: {}", exception.getMessage());
            return Optional.empty();
        }
    }

    private Optional<StructuredInquiry> tryStructureWithCodexCli(String message) {
        Path outputPath = null;
        Path processOutputPath = null;
        try {
            log.info("Invoking LLM via codex-cli provider.");
            outputPath = Files.createTempFile("kolab-codex-llm-", ".json");
            processOutputPath = Files.createTempFile("kolab-codex-process-", ".log");
            List<String> command = codexCommand();
            command.add("--output-last-message");
            command.add(outputPath.toString());
            command.add("-");

            ProcessBuilder processBuilder = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(processOutputPath.toFile())
                    .directory(Path.of(".").toAbsolutePath().normalize().toFile());
            Process process = processBuilder.start();
            process.getOutputStream().write(codexPrompt(SYSTEM_PROMPT, message).getBytes(StandardCharsets.UTF_8));
            process.getOutputStream().close();
            boolean finished = process.waitFor(codexTimeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                log.warn("LLM codex-cli provider timed out after {} seconds.", codexTimeoutSeconds);
                return Optional.empty();
            }
            if (process.exitValue() != 0) {
                log.warn("LLM codex-cli provider exited with code {}: {}", process.exitValue(), readFileSafely(processOutputPath));
                return Optional.empty();
            }
            String content = Files.readString(outputPath, StandardCharsets.UTF_8);
            if (content.isBlank()) {
                log.warn("LLM codex-cli provider returned an empty response. Process output: {}", readFileSafely(processOutputPath));
                return Optional.empty();
            }
            return parseStructuredJson("codex-cli", content);
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("LLM codex-cli provider failed: {}", exception.getMessage());
            return Optional.empty();
        } catch (RuntimeException exception) {
            log.warn("LLM codex-cli provider failed: {}", exception.getMessage());
            return Optional.empty();
        } finally {
            if (outputPath != null) {
                try {
                    Files.deleteIfExists(outputPath);
                } catch (IOException exception) {
                    // Temporary output cleanup failure should not affect inquiry handling.
                }
            }
            if (processOutputPath != null) {
                try {
                    Files.deleteIfExists(processOutputPath);
                } catch (IOException exception) {
                    // Temporary process output cleanup failure should not affect inquiry handling.
                }
            }
        }
    }

    private Optional<LlmAnalysisSuggestion> tryAnalyzeResultWithHttp(String contextJson) {
        try {
            log.info("Invoking second-pass LLM analysis via http provider.");
            HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(18))
                    .header("Content-Type", "application/json")
                    .header("Authorization", authorizationHeader())
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody(ANALYSIS_PROMPT, contextJson)))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("Second-pass LLM http provider returned status {}.", response.statusCode());
                return Optional.empty();
            }
            return parseAnalysisResponse(response.body(), "http");
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("Second-pass LLM http provider failed: {}", exception.getMessage());
            return Optional.empty();
        } catch (RuntimeException exception) {
            log.warn("Second-pass LLM http provider failed: {}", exception.getMessage());
            return Optional.empty();
        }
    }

    private Optional<LlmAnalysisSuggestion> tryAnalyzeResultWithCodexCli(String contextJson) {
        Path outputPath = null;
        Path processOutputPath = null;
        try {
            log.info("Invoking second-pass LLM analysis via codex-cli provider.");
            outputPath = Files.createTempFile("kolab-codex-analysis-", ".json");
            processOutputPath = Files.createTempFile("kolab-codex-analysis-process-", ".log");
            List<String> command = codexCommand();
            command.add("--output-last-message");
            command.add(outputPath.toString());
            command.add("-");

            ProcessBuilder processBuilder = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(processOutputPath.toFile())
                    .directory(Path.of(".").toAbsolutePath().normalize().toFile());
            Process process = processBuilder.start();
            process.getOutputStream().write(codexPrompt(ANALYSIS_PROMPT, contextJson).getBytes(StandardCharsets.UTF_8));
            process.getOutputStream().close();
            boolean finished = process.waitFor(codexTimeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                log.warn("Second-pass LLM codex-cli provider timed out after {} seconds.", codexTimeoutSeconds);
                return Optional.empty();
            }
            if (process.exitValue() != 0) {
                log.warn("Second-pass LLM codex-cli provider exited with code {}: {}", process.exitValue(), readFileSafely(processOutputPath));
                return Optional.empty();
            }
            String content = Files.readString(outputPath, StandardCharsets.UTF_8);
            if (content.isBlank()) {
                log.warn("Second-pass LLM codex-cli provider returned an empty response. Process output: {}", readFileSafely(processOutputPath));
                return Optional.empty();
            }
            return parseAnalysisJson("codex-cli", content);
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("Second-pass LLM codex-cli provider failed: {}", exception.getMessage());
            return Optional.empty();
        } catch (RuntimeException exception) {
            log.warn("Second-pass LLM codex-cli provider failed: {}", exception.getMessage());
            return Optional.empty();
        } finally {
            deleteTempFile(outputPath);
            deleteTempFile(processOutputPath);
        }
    }

    private String requestBody(String systemPrompt, String userContent) throws IOException {
        Map<String, Object> body = Map.of(
                "model", model,
                "temperature", 0,
                "response_format", Map.of("type", "json_object"),
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", userContent)
                )
        );
        return objectMapper.writeValueAsString(body);
    }

    private Optional<StructuredInquiry> parseResponse(String responseBody) throws IOException {
        JsonNode root = objectMapper.readTree(responseBody);
        String content = root.at("/choices/0/message/content").asText("");
        if (content.isBlank()) {
            return Optional.empty();
        }
        return parseStructuredJson("http", content);
    }

    private Optional<LlmAnalysisSuggestion> parseAnalysisResponse(String responseBody, String providerName) throws IOException {
        JsonNode root = objectMapper.readTree(responseBody);
        String content = root.at("/choices/0/message/content").asText("");
        if (content.isBlank()) {
            return Optional.empty();
        }
        return parseAnalysisJson(providerName, content);
    }

    private Optional<StructuredInquiry> parseStructuredJson(String providerName, String content) throws IOException {
        log.info("LLM response via {} provider: {}", providerName, content);
        String json = extractJson(content);
        if (json.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(objectMapper.readValue(json, StructuredInquiry.class));
    }

    private Optional<LlmAnalysisSuggestion> parseAnalysisJson(String providerName, String content) throws IOException {
        log.info("Second-pass LLM analysis response via {} provider: {}", providerName, content);
        String json = extractJson(content);
        if (json.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(objectMapper.readValue(json, LlmAnalysisSuggestion.class));
    }

    private String authorizationHeader() {
        return apiKey.regionMatches(true, 0, "Bearer ", 0, 7) ? apiKey : "Bearer " + apiKey;
    }

    private boolean isCodexCliProvider() {
        return provider.equalsIgnoreCase("codex-cli") || provider.equalsIgnoreCase("codex_oauth");
    }

    private boolean isAutoProvider() {
        return provider.equalsIgnoreCase("auto");
    }

    private boolean shouldUseCodexCli() {
        return isCodexCliProvider() || codexRuntimeEnabled.get();
    }

    private String activeProvider(CodexStatus codexStatus) {
        if (shouldUseCodexCli() || (isAutoProvider() && !isHttpConfigured() && codexStatus.loggedIn())) {
            return "codex-cli";
        }
        if (isHttpConfigured()) {
            return "http";
        }
        return "heuristic";
    }

    private CodexStatus codexStatus() {
        if (codexCommand.isBlank()) {
            return new CodexStatus(false, "Codex command is not configured.");
        }
        CommandResult result = runCommand(List.of(codexCommand, "login", "status"), 5);
        String output = result.output().isBlank() ? "No Codex login status output." : result.output();
        boolean loggedIn = result.exitCode() == 0 && output.toLowerCase().contains("logged in");
        return new CodexStatus(loggedIn, output);
    }

    private List<String> codexCommand() {
        List<String> command = new ArrayList<>();
        command.add(codexCommand);
        command.add("exec");
        command.add("--ephemeral");
        command.add("--skip-git-repo-check");
        command.add("--sandbox");
        command.add("read-only");
        command.add("--ignore-rules");
        if (!codexModel.isBlank()) {
            command.add("-m");
            command.add(codexModel);
        }
        return command;
    }

    private String readFileSafely(Path path) {
        if (path == null) {
            return "";
        }
        try {
            return Files.readString(path, StandardCharsets.UTF_8).trim();
        } catch (IOException exception) {
            return "";
        }
    }

    private void deleteTempFile(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException exception) {
            // Temporary file cleanup failure should not affect inquiry handling.
        }
    }

    private String codexPrompt(String systemPrompt, String userContent) {
        return systemPrompt + """

                You are being called from a Spring application as a JSON worker.
                Do not inspect files, run tools, browse, or modify anything.
                Return the JSON object only.

                User content:
                """ + userContent;
    }

    private CommandResult runCommand(List<String> command, int timeoutSeconds) {
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .directory(Path.of(".").toAbsolutePath().normalize().toFile())
                    .start();
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new CommandResult(124, "Command timed out.");
            }
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            return new CommandResult(process.exitValue(), output);
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new CommandResult(1, exception.getMessage() == null ? "" : exception.getMessage());
        }
    }

    private void captureCodexLoginOutput(Process process) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                appendCodexLoginOutput(line);
            }
        } catch (IOException exception) {
            appendCodexLoginOutput(exception.getMessage());
        }
    }

    private void appendCodexLoginOutput(String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        synchronized (codexLoginLock) {
            codexLoginOutput.append(text).append('\n');
            int excess = codexLoginOutput.length() - 6000;
            if (excess > 0) {
                codexLoginOutput.delete(0, excess);
            }
        }
    }

    private String recentCodexLoginOutput() {
        synchronized (codexLoginLock) {
            return codexLoginOutput.toString().trim();
        }
    }

    private void sleepSilently(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private String extractJson(String content) {
        String trimmed = content.trim();
        if (trimmed.startsWith("```")) {
            trimmed = trimmed.replaceFirst("^```[a-zA-Z]*\\s*", "").replaceFirst("\\s*```$", "").trim();
        }
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start < 0 || end < start) {
            return "";
        }
        return trimmed.substring(start, end + 1);
    }

    private record CodexStatus(boolean loggedIn, String output) {
    }

    private record CommandResult(int exitCode, String output) {
    }
}
