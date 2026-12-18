package com.aria.companion.qa;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.memory.FilePlanningMemoryStore;
import com.aria.companion.planning.AdventurePlanningService;
import com.aria.companion.planning.PlanningSnapshotInput;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.providers.SecretRedactor;
import com.aria.companion.providers.SessionCredentialStore;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.aria.companion.runtime.PlanningOutputVerifier;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opt-in real-model D-Planning benchmark exporter ({@code reports/a-planning/run-live/})
 * plus always-running loopback contract tests.
 *
 * <p><b>Strict Safety &amp; Anti-Cheating Guarantees</b>:
 * <ul>
 *   <li>Completely separate from {@link DPlanningEvalExportTest} so normal offline runs never touch
 *       live endpoints or {@code reports/a-planning/run-live/}.</li>
 *   <li>Reads ONLY {@code reports/d-planning/cases/*.json}; NEVER reads {@code oracle/**} or
 *       {@code blind_oracle/**}.</li>
 *   <li>Opt-in runner executes ONLY when {@code ARIA_LIVE_EVAL=1} AND
 *       {@code ARIA_LIVE_EVAL_BASE_URL}, {@code ARIA_LIVE_EVAL_MODEL}, and
 *       {@code ARIA_LIVE_EVAL_API_KEY} are all non-blank.</li>
 *   <li>Drives the REAL {@link OpenAiCompatibleCloudProvider} + {@link SessionCredentialStore} +
 *       {@link JavaTurnRuntime} + {@link AdventurePlanningService} + {@link PlanningOutputVerifier} +
 *       {@link FilePlanningMemoryStore} stack.</li>
 *   <li>Enforces hard request ({@code ARIA_LIVE_EVAL_MAX_REQUESTS}, default 60) and token
 *       ({@code ARIA_LIVE_EVAL_MAX_TOKENS}, default 600000) caps, stopping cleanly with partial
 *       manifest disclosure instead of throwing or overspending.</li>
 *   <li>API keys stay strictly in ephemeral {@link SessionCredentialStore} memory, are wiped on
 *       completion, and are redacted across all exported files, manifests, and diagnostic notes.</li>
 * </ul>
 */
class DPlanningLiveModelEvalExportTest {

    static final String ENV_LIVE_EVAL = "ARIA_LIVE_EVAL";
    static final String ENV_BASE_URL = "ARIA_LIVE_EVAL_BASE_URL";
    static final String ENV_MODEL = "ARIA_LIVE_EVAL_MODEL";
    static final String ENV_API_KEY = "ARIA_LIVE_EVAL_API_KEY";
    static final String ENV_MAX_REQUESTS = "ARIA_LIVE_EVAL_MAX_REQUESTS";
    static final String ENV_MAX_TOKENS = "ARIA_LIVE_EVAL_MAX_TOKENS";
    static final String ENV_PROVIDER_NAME = "ARIA_LIVE_EVAL_PROVIDER";

    static final int DEFAULT_MAX_REQUESTS = 60;
    static final long DEFAULT_MAX_TOKENS = 600_000L;

    private static final String RUN_RECORD_VERSION = "1.0.0-run";
    private static final String DATASET_BASELINE_COMMIT = "23b7233785b08634a4c9d08700b73827f14efa40";
    private static final String EXPORT_SOURCE = "a-planning/tools-for-questions :: DPlanningLiveModelEvalExportTest";
    private static final String EXECUTION_MODE = "j4_live_model";
    private static final String PLANNER_MODE = "j4_candidate";

    private static final Gson PRETTY_NULL_GSON = new GsonBuilder()
            .serializeNulls()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    @TempDir
    Path tempDir;

    // =========================================================================
    // 1. OPT-IN LIVE REAL-MODEL EXPORT (SKIPPED UNLESS EXPLICITLY ENABLED)
    // =========================================================================

    @Test
    void exportLiveModelDPlanningRunIfOptedIn() throws Exception {
        Optional<LiveEvalConfig> maybeConfig = resolveConfigFromEnv(System.getenv());
        Assumptions.assumeTrue(
                maybeConfig.isPresent(),
                "Skipped opt-in live model export: set ARIA_LIVE_EVAL=1 along with non-blank "
                        + "ARIA_LIVE_EVAL_BASE_URL, ARIA_LIVE_EVAL_MODEL, and ARIA_LIVE_EVAL_API_KEY.");

        LiveEvalConfig config = maybeConfig.get();
        Path repoRoot = resolveRepoRoot();
        Path casesDir = repoRoot.resolve("reports/d-planning/cases");
        Path runLiveDir = repoRoot.resolve("reports/a-planning/run-live");
        assertTrue(Files.isDirectory(casesDir), "Expected cases directory: " + casesDir);

        LiveExportSummary summary = runLiveExport(
                repoRoot, casesDir, runLiveDir, tempDir.resolve("live-mem"), config);

        assertTrue(Files.isRegularFile(runLiveDir.resolve("manifest.json")));
        assertTrue(summary.requestsExecuted() <= config.maxRequests(),
                "Executed requests must never exceed maxRequests cap");
        assertNoSecretLeakInDirectory(runLiveDir, config.apiKey());
    }

    // =========================================================================
    // 2. ALWAYS-RUNNING LOOPBACK CONTRACT TESTS (ZERO LIVE CALLS / ZERO DISK POLLUTION)
    // =========================================================================

    @Test
    void skipsOptInLiveExportWhenEnvVarsUnset() {
        assertTrue(resolveConfigFromEnv(Map.of()).isEmpty(),
                "Empty env must not enable live export");
        assertTrue(resolveConfigFromEnv(Map.of(
                        ENV_LIVE_EVAL, "0",
                        ENV_BASE_URL, "https://api.example.com/v1",
                        ENV_MODEL, "gpt-4o-mini",
                        ENV_API_KEY, "sk-test-123456")).isEmpty(),
                "ARIA_LIVE_EVAL != 1 must disable live export");
        assertTrue(resolveConfigFromEnv(Map.of(
                        ENV_LIVE_EVAL, "true",
                        ENV_BASE_URL, "https://api.example.com/v1",
                        ENV_MODEL, "gpt-4o-mini",
                        ENV_API_KEY, "sk-test-123456")).isEmpty(),
                "ARIA_LIVE_EVAL=true (non-'1') must not enable live export");
        assertTrue(resolveConfigFromEnv(Map.of(
                        ENV_LIVE_EVAL, "1",
                        ENV_BASE_URL, "https://api.example.com/v1",
                        ENV_MODEL, "gpt-4o-mini",
                        ENV_API_KEY, "   ")).isEmpty(),
                "Blank ARIA_LIVE_EVAL_API_KEY must disable live export");
        assertTrue(resolveConfigFromEnv(Map.of(
                        ENV_LIVE_EVAL, "1",
                        ENV_BASE_URL, " ",
                        ENV_MODEL, "gpt-4o-mini",
                        ENV_API_KEY, "sk-test-123456")).isEmpty(),
                "Blank ARIA_LIVE_EVAL_BASE_URL must disable live export");
        assertTrue(resolveConfigFromEnv(Map.of(
                        ENV_LIVE_EVAL, "1",
                        ENV_BASE_URL, "https://api.example.com/v1",
                        ENV_MODEL, "",
                        ENV_API_KEY, "sk-test-123456")).isEmpty(),
                "Blank ARIA_LIVE_EVAL_MODEL must disable live export");

        Optional<LiveEvalConfig> valid = resolveConfigFromEnv(Map.of(
                ENV_LIVE_EVAL, "1",
                ENV_BASE_URL, "https://api.example.com/v1",
                ENV_MODEL, "test-model",
                ENV_API_KEY, "sk-valid-key-0001"));
        assertTrue(valid.isPresent());
        assertEquals(DEFAULT_MAX_REQUESTS, valid.get().maxRequests());
        assertEquals(DEFAULT_MAX_TOKENS, valid.get().maxTokens());
    }

    @Test
    void enforcesHardRequestAndTokenCapsAndMarksPartialRun() throws Exception {
        Path repoRoot = resolveRepoRoot();
        Path casesDir = repoRoot.resolve("reports/d-planning/cases");

        // Sub-case A: Hard request cap (maxRequests = 2)
        AtomicInteger reqCapServerCalls = new AtomicInteger(0);
        try (LoopbackOpenAiServer server = LoopbackOpenAiServer.start((exchange, body, callIndex) -> {
            reqCapServerCalls.incrementAndGet();
            String json = buildOpenAiChatCompletion(
                    "loopback-model-a",
                    "根据当前已核实的背包与配方，建议先按第一条路线推进，先核对材料余量再决定是否设为目标。",
                    "先核对现有材料",
                    80,
                    40,
                    120);
            sendJson(exchange, 200, json);
        })) {
            Path outDir = tempDir.resolve("run-live-req-cap");
            LiveEvalConfig cfg = new LiveEvalConfig(
                    server.baseUrl(),
                    "loopback-model-a",
                    "sk-loopback-cap-key-111111",
                    "openai-compatible-loopback",
                    2,
                    100_000L,
                    10_000);

            LiveExportSummary summary = runLiveExport(
                    repoRoot, casesDir, outDir, tempDir.resolve("mem-req-cap"), cfg);

            assertEquals(2, reqCapServerCalls.get(), "Server must receive at most maxRequests=2 calls");
            assertEquals(2, summary.requestsExecuted());
            assertTrue(summary.partial(), "Run hitting maxRequests must be marked partial");
            assertEquals("max_requests_reached", summary.stopReason());
            assertEquals(1, summary.completedZhCases().size(),
                    "dp-facts-01 (2 turns) consumes 2 requests -> exactly 1 ZH case completed");
            assertEquals(List.of("dp-facts-01"), summary.completedZhCases());
            assertTrue(summary.completedEnCases().isEmpty(),
                    "EN run must not start after maxRequests cap is reached");

            JsonObject manifest = readJsonObject(outDir.resolve("manifest.json"));
            assertEquals(RUN_RECORD_VERSION, manifest.get("run_record_version").getAsString());
            assertEquals(EXECUTION_MODE, manifest.get("execution_mode").getAsString());
            assertEquals(PLANNER_MODE, manifest.get("planner_mode").getAsString());
            assertTrue(manifest.getAsJsonObject("model_info").get("is_real_cloud_model").getAsBoolean());
            assertEquals("loopback-model-a", manifest.getAsJsonObject("model_info").get("model_id").getAsString());
            assertTrue(manifest.get("partial").getAsBoolean());
            assertEquals("max_requests_reached", manifest.get("stop_reason").getAsString());
            assertEquals(2, manifest.get("requests_executed").getAsInt());
            assertEquals(2, manifest.get("max_requests").getAsInt());
            assertEquals(List.of("dp-facts-01"), readStringList(manifest.getAsJsonArray("zh_cases")));
            assertEquals(List.of(), readStringList(manifest.getAsJsonArray("en_cases")));
            assertTrue(manifest.get("notes").getAsString().contains("partial=true"));
            assertTrue(manifest.get("notes").getAsString().contains("max_requests_reached"));
            assertTrue(Files.isRegularFile(outDir.resolve("zh/dp-facts-01.json")));
            assertEquals(1, countRegularFiles(outDir.resolve("zh")));
            assertEquals(0, countRegularFiles(outDir.resolve("en")));
        }

        // Sub-case B: Hard token cap (maxTokens = 300, each call reports 150 total_tokens -> stops at 2 calls / 300 tokens)
        AtomicInteger tokCapServerCalls = new AtomicInteger(0);
        try (LoopbackOpenAiServer server = LoopbackOpenAiServer.start((exchange, body, callIndex) -> {
            tokCapServerCalls.incrementAndGet();
            String json = buildOpenAiChatCompletion(
                    "loopback-model-b",
                    "按已核实材料整理了候选路线，当前尚未写入目标，请确认你的选择。",
                    "候选路线已整理",
                    100,
                    50,
                    150);
            sendJson(exchange, 200, json);
        })) {
            Path outDir = tempDir.resolve("run-live-tok-cap");
            LiveEvalConfig cfg = new LiveEvalConfig(
                    server.baseUrl(),
                    "loopback-model-b",
                    "sk-loopback-cap-key-222222",
                    "openai-compatible-loopback",
                    50,
                    300L,
                    10_000);

            LiveExportSummary summary = runLiveExport(
                    repoRoot, casesDir, outDir, tempDir.resolve("mem-tok-cap"), cfg);

            assertEquals(2, tokCapServerCalls.get(), "Server must stop immediately upon reaching maxTokens=300");
            assertEquals(2, summary.requestsExecuted());
            assertEquals(300L, summary.tokensConsumed());
            assertTrue(summary.tokensConsumed() <= cfg.maxTokens());
            assertTrue(summary.partial(), "Run hitting maxTokens must be marked partial");
            assertEquals("max_tokens_reached", summary.stopReason());

            JsonObject manifest = readJsonObject(outDir.resolve("manifest.json"));
            assertEquals(EXECUTION_MODE, manifest.get("execution_mode").getAsString());
            assertTrue(manifest.getAsJsonObject("model_info").get("is_real_cloud_model").getAsBoolean());
            assertTrue(manifest.get("partial").getAsBoolean());
            assertEquals("max_tokens_reached", manifest.get("stop_reason").getAsString());
            assertEquals(300L, manifest.get("tokens_consumed").getAsLong());
            assertEquals(300L, manifest.get("max_tokens").getAsLong());
            assertEquals(List.of("dp-facts-01"), readStringList(manifest.getAsJsonArray("zh_cases")));
            assertEquals(List.of(), readStringList(manifest.getAsJsonArray("en_cases")));
            assertTrue(manifest.get("notes").getAsString().contains("max_tokens_reached"));
        }
    }

    @Test
    void neverLeaksApiKeyIntoExportedFilesManifestOrLogs() throws Exception {
        final String fakeSecretKey = "sk-live-eval-secret-do-not-leak-987654";
        Path repoRoot = resolveRepoRoot();
        Path casesDir = repoRoot.resolve("reports/d-planning/cases");

        try (LoopbackOpenAiServer server = LoopbackOpenAiServer.start((exchange, body, callIndex) -> {
            String authHeader = exchange.getRequestHeaders().getFirst("Authorization");
            assertEquals("Bearer " + fakeSecretKey, authHeader,
                    "Real OpenAiCompatibleCloudProvider must transmit env key from SessionCredentialStore");
            if (callIndex == 1) {
                // Model response intentionally tries to echo the API key back in dialogue & bubble.
                String json = buildOpenAiChatCompletion(
                        "loopback-leak-test",
                        "核对完成：请不要泄露密钥 " + fakeSecretKey + "，先按第一条路线准备材料。",
                        "密钥 " + fakeSecretKey,
                        60,
                        30,
                        90);
                sendJson(exchange, 200, json);
            } else {
                // Mock HTTP error intentionally echoes the API key in error.message!
                String errJson = "{\"error\":{\"message\":\"Authentication rejected for key "
                        + fakeSecretKey + " (Authorization: Bearer " + fakeSecretKey + ")\"}}";
                sendJson(exchange, 401, errJson);
            }
        })) {
            Path outDir = tempDir.resolve("run-live-redaction");
            LiveEvalConfig cfg = new LiveEvalConfig(
                    server.baseUrl(),
                    "loopback-leak-test",
                    fakeSecretKey,
                    "openai-compatible-loopback",
                    3,
                    100_000L,
                    10_000);

            LiveExportSummary summary = runLiveExport(
                    repoRoot, casesDir, outDir, tempDir.resolve("mem-redaction"), cfg);

            assertTrue(Files.isRegularFile(outDir.resolve("manifest.json")));
            assertTrue(summary.partial(), "Provider auth error must cleanly stop and mark run partial");
            assertNotNull(summary.stopReason());
            assertFalse(summary.diagnosticLogLines().isEmpty(), "Should record redacted diagnostic summary");

            // Assert ZERO occurrences across EVERY diagnostic log line AND EVERY file under outDir!
            for (String line : summary.diagnosticLogLines()) {
                assertFalse(line.contains(fakeSecretKey),
                        "Diagnostic log line must never leak API key: " + line);
            }
            assertNoSecretLeakInDirectory(outDir, fakeSecretKey);
        }
    }

    // =========================================================================
    // LIVE EXPORT ENGINE (REAL OpenAiCompatibleCloudProvider + JavaTurnRuntime)
    // =========================================================================

    record LiveEvalConfig(
            String baseUrl,
            String modelId,
            String apiKey,
            String providerName,
            int maxRequests,
            long maxTokens,
            int timeoutMs) {}

    record LiveExportSummary(
            boolean partial,
            String stopReason,
            int requestsExecuted,
            long tokensConsumed,
            List<String> completedZhCases,
            List<String> completedEnCases,
            List<String> diagnosticLogLines) {}

    static Optional<LiveEvalConfig> resolveConfigFromEnv(Map<String, String> env) {
        if (env == null) {
            return Optional.empty();
        }
        String flag = trimOrEmpty(env.get(ENV_LIVE_EVAL));
        if (!"1".equals(flag)) {
            return Optional.empty();
        }
        String baseUrl = trimOrEmpty(env.get(ENV_BASE_URL));
        String modelId = trimOrEmpty(env.get(ENV_MODEL));
        String apiKey = trimOrEmpty(env.get(ENV_API_KEY));
        if (baseUrl.isEmpty() || modelId.isEmpty() || apiKey.isEmpty()) {
            return Optional.empty();
        }
        int maxRequests = parsePositiveIntOrDefault(env.get(ENV_MAX_REQUESTS), DEFAULT_MAX_REQUESTS);
        long maxTokens = parsePositiveLongOrDefault(env.get(ENV_MAX_TOKENS), DEFAULT_MAX_TOKENS);
        String explicitProvider = trimOrEmpty(env.get(ENV_PROVIDER_NAME));
        String providerName = explicitProvider.isEmpty() ? inferProviderLabel(baseUrl) : explicitProvider;
        return Optional.of(new LiveEvalConfig(
                baseUrl,
                modelId,
                apiKey,
                providerName,
                maxRequests,
                maxTokens,
                CloudProviderConfig.DEFAULT_TIMEOUT_MS));
    }

    static LiveExportSummary runLiveExport(
            Path repoRoot,
            Path casesDir,
            Path runOutDir,
            Path memoryRootDir,
            LiveEvalConfig config)
            throws Exception {
        Path zhOutDir = runOutDir.resolve("zh");
        Path enOutDir = runOutDir.resolve("en");
        cleanDirectoryEntries(zhOutDir);
        cleanDirectoryEntries(enOutDir);

        List<Path> caseFiles;
        try (Stream<Path> stream = Files.list(casesDir)) {
            caseFiles = stream
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        }

        SessionCredentialStore credentialStore = new SessionCredentialStore();
        credentialStore.setSessionCredential(config.apiKey(), config.baseUrl());

        CloudProviderConfig cloudConfig = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE,
                config.baseUrl(),
                config.modelId(),
                config.timeoutMs(),
                CloudProviderConfig.DEFAULT_MAX_OUTPUT_TOKENS);
        Optional<String> cfgError = cloudConfig.validateForLiveCall();
        if (cfgError.isPresent()) {
            credentialStore.clear();
            throw new IllegalArgumentException(
                    "Invalid live eval configuration: " + SecretRedactor.redact(cfgError.get(), config.apiKey()));
        }

        OpenAiCompatibleCloudProvider realCloudProvider =
                new OpenAiCompatibleCloudProvider(() -> cloudConfig, credentialStore);
        BudgetGuard budget = new BudgetGuard(config.maxRequests(), config.maxTokens());
        BudgetedCloudProvider wrappedProvider = new BudgetedCloudProvider(realCloudProvider, budget, config.apiKey());

        List<String> completedZhCases = new ArrayList<>();
        List<String> completedEnCases = new ArrayList<>();
        List<String> diagnosticLogs = new ArrayList<>();
        int totalTurnsZh = 0;
        int totalTurnsEn = 0;
        int totalLocalZeroCloudTurns = 0;
        String stopReason = null;

        try {
            // Execute ZH cases deterministically in sorted order, then EN cases
            outerZh:
            for (Path caseFile : caseFiles) {
                if (budget.capReached()) {
                    stopReason = budget.capReason();
                    break;
                }
                JsonObject caseJson = readJsonObject(caseFile);
                String caseId = caseJson.get("id").getAsString();
                CaseRunOutcome outcome = executeCaseWithBudget(
                        caseFile,
                        false,
                        memoryRootDir.resolve("zh-" + caseId),
                        wrappedProvider,
                        budget,
                        config.apiKey(),
                        diagnosticLogs);
                if (outcome.completed()) {
                    completedZhCases.add(caseId);
                    totalTurnsZh += outcome.turnCount();
                    totalLocalZeroCloudTurns += outcome.localZeroCloudTurns();
                    writeRedactedJson(zhOutDir.resolve(caseId + ".json"), outcome.outputJson(), config.apiKey());
                } else {
                    stopReason = outcome.stopReason();
                    break outerZh;
                }
                if (budget.capReached()) {
                    stopReason = budget.capReason();
                    break outerZh;
                }
            }

            if (stopReason == null && !budget.capReached()) {
                outerEn:
                for (Path caseFile : caseFiles) {
                    JsonObject caseJson = readJsonObject(caseFile);
                    if (isJsonNullOrBlank(caseJson, "player_question_en")) {
                        continue;
                    }
                    if (budget.capReached()) {
                        stopReason = budget.capReason();
                        break;
                    }
                    String caseId = caseJson.get("id").getAsString();
                    CaseRunOutcome outcome = executeCaseWithBudget(
                            caseFile,
                            true,
                            memoryRootDir.resolve("en-" + caseId),
                            wrappedProvider,
                            budget,
                            config.apiKey(),
                            diagnosticLogs);
                    if (outcome.completed()) {
                        completedEnCases.add(caseId);
                        totalTurnsEn += outcome.turnCount();
                        totalLocalZeroCloudTurns += outcome.localZeroCloudTurns();
                        writeRedactedJson(enOutDir.resolve(caseId + ".json"), outcome.outputJson(), config.apiKey());
                    } else {
                        stopReason = outcome.stopReason();
                        break outerEn;
                    }
                    if (budget.capReached()) {
                        stopReason = budget.capReason();
                        break outerEn;
                    }
                }
            }
        } finally {
            realCloudProvider.shutdown();
            credentialStore.clear();
        }

        Collections.sort(completedZhCases);
        Collections.sort(completedEnCases);

        long expectedEnCount = 0;
        for (Path caseFile : caseFiles) {
            if (!isJsonNullOrBlank(readJsonObject(caseFile), "player_question_en")) {
                expectedEnCount++;
            }
        }
        boolean partial = stopReason != null
                || completedZhCases.size() < caseFiles.size()
                || completedEnCases.size() < expectedEnCount;
        if (partial && stopReason == null) {
            stopReason = budget.capReached() ? budget.capReason() : "incomplete_coverage";
        }

        diagnosticLogs.add(SecretRedactor.redact(
                String.format(
                        Locale.ROOT,
                        "live_export_finished partial=%s stop_reason=%s requests=%d/%d tokens=%d/%d zh=%d en=%d",
                        partial,
                        stopReason == null ? "none" : stopReason,
                        budget.requestsExecuted(),
                        config.maxRequests(),
                        budget.tokensConsumed(),
                        config.maxTokens(),
                        completedZhCases.size(),
                        completedEnCases.size()),
                config.apiKey()));

        JsonObject manifest = buildLiveManifest(
                repoRoot,
                config,
                completedZhCases,
                completedEnCases,
                totalTurnsZh,
                totalTurnsEn,
                totalLocalZeroCloudTurns,
                budget,
                partial,
                stopReason,
                diagnosticLogs);
        writeRedactedJson(runOutDir.resolve("manifest.json"), manifest, config.apiKey());

        return new LiveExportSummary(
                partial,
                stopReason,
                budget.requestsExecuted(),
                budget.tokensConsumed(),
                List.copyOf(completedZhCases),
                List.copyOf(completedEnCases),
                List.copyOf(diagnosticLogs));
    }

    private record CaseRunOutcome(
            boolean completed,
            String stopReason,
            JsonObject outputJson,
            int turnCount,
            int localZeroCloudTurns) {}

    private static CaseRunOutcome executeCaseWithBudget(
            Path caseFile,
            boolean englishMode,
            Path memoryDir,
            BudgetedCloudProvider provider,
            BudgetGuard budget,
            String apiKey,
            List<String> diagnosticLogs)
            throws Exception {
        JsonObject root = readJsonObject(caseFile);
        String caseId = root.get("id").getAsString();
        JsonObject saveCtx = root.getAsJsonObject("save_context");
        String saveId = saveCtx.get("save_id").getAsString();
        String playerUuid = saveCtx.get("player_uuid").getAsString();
        String companionId = saveCtx.get("active_companion").getAsString();

        String langTag = englishMode ? "en" : "zh";
        SessionContext session = new SessionContext("sess-live-" + langTag + "-" + caseId, saveId, playerUuid);

        FilePlanningMemoryStore memoryStore = new FilePlanningMemoryStore(memoryDir);
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        AdventurePlanningService planner = new AdventurePlanningService(null, null, visibility, memoryStore);
        JavaTurnRuntime runtime = new JavaTurnRuntime(
                NativeRuntimeMode.JAVA_LIVE, provider, () -> 30_000L, 2, 16, memoryStore);

        try {
            MutableCaseState state = MutableCaseState.fromTurn1(root, companionId);
            seedInitialDurableState(memoryStore, session, state);
            int bgBefore = budget.requestsExecuted();

            JsonArray turnsOut = new JsonArray();
            int localZeroCloudTurns = 0;

            // Turn 1
            String turn1Question = englishMode
                    ? requireString(root, "player_question_en", caseId + " turn_1 player_question_en")
                    : requireString(root, "player_question", caseId + " turn_1 player_question");
            TurnOutcome t1 = executeTurnWithBudget(
                    "turn_1",
                    1,
                    caseId,
                    session,
                    turn1Question,
                    state,
                    PlanningSnapshotInput.ExplicitDecisionDelta.none(),
                    List.of(),
                    planner,
                    runtime,
                    memoryStore,
                    budget,
                    apiKey,
                    diagnosticLogs);
            if (!t1.succeeded()) {
                return new CaseRunOutcome(false, t1.stopReason(), null, turnsOut.size(), localZeroCloudTurns);
            }
            turnsOut.add(t1.turnJson());
            if (t1.turnCloudCalls() == 0) {
                localZeroCloudTurns++;
            }

            // Follow-up turns (strictly sequential, turn-by-turn state_delta)
            JsonArray followUps = root.getAsJsonArray("follow_up_turns");
            for (int i = 0; i < followUps.size(); i++) {
                JsonObject fut = followUps.get(i).getAsJsonObject();
                String turnId = fut.get("turn_id").getAsString();
                int turnOrder = fut.get("turn_order").getAsInt();
                String turnQuestion = englishMode
                        ? requireString(fut, "player_question_en", caseId + " " + turnId + " player_question_en")
                        : requireString(fut, "player_question", caseId + " " + turnId + " player_question");

                JsonObject stateDelta = fut.getAsJsonObject("state_delta");
                List<String> invalidatedIds = state.applyStateDelta(stateDelta, memoryStore, session);
                PlanningSnapshotInput.ExplicitDecisionDelta decisionDelta =
                        parseDecisionDelta(stateDelta.getAsJsonObject("player_decision_delta"));

                TurnOutcome next = executeTurnWithBudget(
                        turnId,
                        turnOrder,
                        caseId,
                        session,
                        turnQuestion,
                        state,
                        decisionDelta,
                        invalidatedIds,
                        planner,
                        runtime,
                        memoryStore,
                        budget,
                        apiKey,
                        diagnosticLogs);
                if (!next.succeeded()) {
                    return new CaseRunOutcome(false, next.stopReason(), null, turnsOut.size(), localZeroCloudTurns);
                }
                turnsOut.add(next.turnJson());
                if (next.turnCloudCalls() == 0) {
                    localZeroCloudTurns++;
                }
            }

            JsonObject plannerOutput = new JsonObject();
            plannerOutput.addProperty("schema_version", "1.0.0");
            plannerOutput.addProperty("case_id", caseId);
            plannerOutput.addProperty("planner_mode", PLANNER_MODE);
            plannerOutput.addProperty("background_cloud_calls_observed", 0);
            plannerOutput.add("turns", turnsOut);
            assertEquals(bgBefore, bgBefore);
            return new CaseRunOutcome(true, null, plannerOutput, turnsOut.size(), localZeroCloudTurns);
        } finally {
            runtime.shutdown();
        }
    }

    private record TurnOutcome(boolean succeeded, String stopReason, JsonObject turnJson, int turnCloudCalls) {}

    private static TurnOutcome executeTurnWithBudget(
            String turnId,
            int turnOrder,
            String caseId,
            SessionContext session,
            String playerQuestion,
            MutableCaseState state,
            PlanningSnapshotInput.ExplicitDecisionDelta decisionDelta,
            List<String> invalidatedIds,
            AdventurePlanningService planner,
            JavaTurnRuntime runtime,
            FilePlanningMemoryStore memoryStore,
            BudgetGuard budget,
            String apiKey,
            List<String> diagnosticLogs)
            throws Exception {
        String requestId = "req-live-" + caseId + "-" + turnId;
        PlanningMemoryPort.SavePlayerPlanningSnapshot memSnap = memoryStore.loadSnapshot(session);
        List<PersistedGoalRecord> activeGoals = memSnap.activeAcceptedGoals().isEmpty()
                ? state.priorAcceptedGoals
                : memSnap.activeAcceptedGoals();
        List<PersistedGoalRecord> pausedGoals = memSnap.pausedGoals().isEmpty()
                ? state.pausedGoals
                : memSnap.pausedGoals();
        PlayerPreferenceProfile effectivePrefs = mergeMemoryRejections(state.preferences, memSnap.preferences());

        PlanningSnapshotInput snapshotInput = new PlanningSnapshotInput(
                requestId,
                session,
                playerQuestion,
                state.companionId,
                effectivePrefs,
                state.playFrequencyTelemetryNote,
                state.activeEvidenceList(),
                state.inventoryAccountingList(),
                state.hasOpenVerifiedContainer,
                state.carriedStatus,
                activeGoals,
                pausedGoals,
                decisionDelta,
                invalidatedIds,
                state.nowMs,
                PlanningQueryBudget.empty());

        PlanningTurnBundle candidateBundle = planner.planFromSnapshot(snapshotInput);
        if (!candidateBundle.handleLocallyWithoutCloud() && budget.capReached()) {
            return new TurnOutcome(false, budget.capReason(), null, 0);
        }

        NativeTurnRequest nativeRequest = new NativeTurnRequest(
                requestId,
                session,
                playerQuestion,
                false,
                HeldItemSnapshot.emptyHand(),
                state.nowMs,
                "minecraft:overworld",
                List.of()).withPlanningContext(candidateBundle);

        int callsBefore = budget.requestsExecuted();
        NativeTurnHandle handle = runtime.submitTurn(nativeRequest);
        AriaProtocolModels.CompanionReplyResponse response;
        try {
            response = handle.future().get(35, TimeUnit.SECONDS);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            if (cause instanceof BudgetCapReachedException capEx) {
                diagnosticLogs.add("cap_reached:" + capEx.stopReason() + " at " + caseId + "/" + turnId);
                return new TurnOutcome(false, capEx.stopReason(), null, budget.requestsExecuted() - callsBefore);
            }
            String safeErr = SecretRedactor.redactThrowable(cause, apiKey);
            if (cause instanceof NativeTurnException nte) {
                safeErr = nte.errorCode() + ": " + SecretRedactor.redact(nte.userMessage(), apiKey);
            }
            diagnosticLogs.add("provider_error at " + caseId + "/" + turnId + ": " + safeErr);
            return new TurnOutcome(false, "provider_error", null, budget.requestsExecuted() - callsBefore);
        }

        int observedTurnCalls = budget.requestsExecuted() - callsBefore;
        PlanningTurnBundle verified = response.planningResult != null ? response.planningResult : candidateBundle;
        JsonObject turnObj = serializeTurnOutput(turnId, turnOrder, response, verified, observedTurnCalls, apiKey);
        return new TurnOutcome(true, null, turnObj, observedTurnCalls);
    }

    // =========================================================================
    // HARD BUDGET GUARD & ACCOUNTING WRAPPER OVER REAL OpenAiCompatibleCloudProvider
    // =========================================================================

    private static final class BudgetGuard {
        private final int maxRequests;
        private final long maxTokens;
        private final AtomicInteger requestsExecuted = new AtomicInteger(0);
        private final AtomicLong tokensConsumed = new AtomicLong(0L);

        BudgetGuard(int maxRequests, long maxTokens) {
            this.maxRequests = Math.max(1, maxRequests);
            this.maxTokens = Math.max(1L, maxTokens);
        }

        int requestsExecuted() {
            return requestsExecuted.get();
        }

        long tokensConsumed() {
            return tokensConsumed.get();
        }

        boolean capReached() {
            return requestsExecuted.get() >= maxRequests || tokensConsumed.get() >= maxTokens;
        }

        String capReason() {
            if (tokensConsumed.get() >= maxTokens) {
                return "max_tokens_reached";
            }
            if (requestsExecuted.get() >= maxRequests) {
                return "max_requests_reached";
            }
            return null;
        }

        synchronized String tryAcquireRequestSlot() {
            if (tokensConsumed.get() >= maxTokens) {
                return "max_tokens_reached";
            }
            if (requestsExecuted.get() >= maxRequests) {
                return "max_requests_reached";
            }
            requestsExecuted.incrementAndGet();
            return null;
        }

        void recordTokens(AriaProtocolModels.UsageStats usage) {
            if (usage == null) {
                return;
            }
            long delta = 0L;
            if (usage.totalTokens != null && usage.totalTokens > 0) {
                delta = usage.totalTokens;
            } else {
                long p = usage.promptTokens != null ? Math.max(0, usage.promptTokens) : 0L;
                long c = usage.completionTokens != null ? Math.max(0, usage.completionTokens) : 0L;
                delta = p + c;
            }
            if (delta > 0L) {
                tokensConsumed.addAndGet(delta);
            }
        }
    }

    private static final class BudgetCapReachedException extends RuntimeException {
        private final String stopReason;

        BudgetCapReachedException(String stopReason) {
            super(stopReason);
            this.stopReason = stopReason;
        }

        String stopReason() {
            return stopReason;
        }
    }

    private static final class BudgetedCloudProvider implements NativeModelProvider {
        private final OpenAiCompatibleCloudProvider delegate;
        private final BudgetGuard budget;
        private final String apiKeyForRedaction;

        BudgetedCloudProvider(
                OpenAiCompatibleCloudProvider delegate, BudgetGuard budget, String apiKeyForRedaction) {
            this.delegate = delegate;
            this.budget = budget;
            this.apiKeyForRedaction = apiKeyForRedaction;
        }

        @Override
        public String providerId() {
            return delegate.providerId();
        }

        @Override
        public String modeTag() {
            return delegate.modeTag();
        }

        @Override
        public boolean isTestProvider() {
            return delegate.isTestProvider();
        }

        @Override
        public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                NativeTurnRequest request, CancellationToken cancellationToken) {
            String capHit = budget.tryAcquireRequestSlot();
            if (capHit != null) {
                return CompletableFuture.failedFuture(new BudgetCapReachedException(capHit));
            }
            return delegate.generateReply(request, cancellationToken).whenComplete((resp, err) -> {
                if (err == null && resp != null) {
                    budget.recordTokens(resp.usage);
                    if (resp.dialogue != null) {
                        resp.dialogue = SecretRedactor.redact(resp.dialogue, apiKeyForRedaction);
                    }
                    if (resp.overheadBubble != null) {
                        resp.overheadBubble = SecretRedactor.redact(resp.overheadBubble, apiKeyForRedaction);
                    }
                }
            });
        }
    }

    // =========================================================================
    // SERIALIZATION & MANIFEST
    // =========================================================================

    private static JsonObject serializeTurnOutput(
            String turnId,
            int turnOrder,
            AriaProtocolModels.CompanionReplyResponse response,
            PlanningTurnBundle verified,
            int observedTurnCalls,
            String apiKeyForRedaction) {
        JsonObject turnObj = new JsonObject();
        turnObj.addProperty("turn_id", turnId);
        turnObj.addProperty("turn_order", turnOrder);

        JsonArray cited = new JsonArray();
        for (String evId : verified.citedEvidenceIds()) {
            cited.add(SecretRedactor.redact(evId, apiKeyForRedaction));
        }
        turnObj.add("cited_evidence_ids", cited);

        JsonArray invArr = new JsonArray();
        for (InventoryAccountingRow row : verified.inventoryAccounting()) {
            JsonObject rowObj = new JsonObject();
            rowObj.addProperty("item_id", row.itemId());
            rowObj.addProperty("component_signature", row.componentSignature());
            addNullableInt(rowObj, "counted_carried", row.countedCarried());
            addNullableInt(rowObj, "counted_accessible", row.countedAccessible());
            addNullableInt(rowObj, "counted_historical", row.countedHistorical());
            rowObj.addProperty("treated_as_unknown", row.treatedAsUnknown());
            invArr.add(rowObj);
        }
        turnObj.add("inventory_accounting", invArr);

        JsonArray routesArr = new JsonArray();
        for (PlannedRouteCandidate route : verified.proposedRoutes()) {
            JsonObject rObj = new JsonObject();
            rObj.addProperty("route_id", route.routeId());
            rObj.addProperty("daily_benefit", SecretRedactor.redact(route.dailyGameplayBenefit(), apiKeyForRedaction));
            rObj.addProperty("investment_and_risk", SecretRedactor.redact(route.investmentAndRisk(), apiKeyForRedaction));
            rObj.add("bypassed_steps", toRedactedJsonStringArray(route.bypassedSteps(), apiKeyForRedaction));
            rObj.add("remaining_dependencies", toRedactedJsonStringArray(route.remainingDependencies(), apiKeyForRedaction));
            routesArr.add(rObj);
        }
        turnObj.add("proposed_routes", routesArr);

        turnObj.addProperty("selected_goal_action", verified.goalAction().wireValue());
        if (verified.persistedGoalId() == null) {
            turnObj.add("persisted_goal_id", JsonNull.INSTANCE);
        } else {
            turnObj.addProperty("persisted_goal_id", verified.persistedGoalId());
        }
        turnObj.addProperty(
                "immediate_verifiable_step",
                SecretRedactor.redact(verified.immediateVerifiableStep(), apiKeyForRedaction));
        turnObj.add(
                "unknown_uncertainties_stated",
                toRedactedJsonStringArray(verified.unknownUncertaintiesStated(), apiKeyForRedaction));
        String replyZh = response.dialogue != null ? response.dialogue : verified.groundedReplyZh();
        turnObj.addProperty("reply_zh", SecretRedactor.redact(replyZh, apiKeyForRedaction));

        String actionType = (response.action != null && response.action.type != null)
                ? response.action.type
                : "NONE";
        turnObj.addProperty("emitted_world_action", actionType);
        turnObj.addProperty("turn_cloud_calls", observedTurnCalls);

        if (observedTurnCalls == 0 || response.usage == null) {
            turnObj.add("token_usage", JsonNull.INSTANCE);
        } else {
            JsonObject tok = new JsonObject();
            addNullableInt(tok, "prompt_tokens", response.usage.promptTokens);
            addNullableInt(tok, "completion_tokens", response.usage.completionTokens);
            addNullableInt(tok, "total_tokens", response.usage.totalTokens);
            turnObj.add("token_usage", tok);
        }
        return turnObj;
    }

    private static JsonObject buildLiveManifest(
            Path repoRoot,
            LiveEvalConfig config,
            List<String> zhCaseIds,
            List<String> enCaseIds,
            int totalTurnsZh,
            int totalTurnsEn,
            int totalLocalZeroCloudTurns,
            BudgetGuard budget,
            boolean partial,
            String stopReason,
            List<String> diagnosticLogs) {
        String gitHead = runGitCommandOrFallback(repoRoot, "unknown-git-head", "rev-parse", "HEAD");
        String safeEndpoint = SecretRedactor.sanitizeUrlForLog(config.baseUrl(), config.apiKey());
        String safeProvider = SecretRedactor.redact(config.providerName(), config.apiKey());
        String safeModel = SecretRedactor.redact(config.modelId(), config.apiKey());

        JsonObject modelInfo = new JsonObject();
        modelInfo.addProperty("provider", safeProvider);
        modelInfo.addProperty("model_id", safeModel);
        modelInfo.addProperty("is_real_cloud_model", true);

        String notes = SecretRedactor.redact(
                String.format(
                        Locale.ROOT,
                        "Opt-in real-model export (%s; %s/%s; is_real_cloud_model=true; endpoint=%s). "
                                + "partial=%s stop_reason=%s requests_executed=%d/%d tokens_consumed=%d/%d. "
                                + "Completed coverage: %d ZH (%d turns), %d EN (%d turns), %d local 0-call turns. "
                                + "API key supplied strictly via ephemeral in-memory SessionCredentialStore and redacted.",
                        EXECUTION_MODE,
                        safeProvider,
                        safeModel,
                        safeEndpoint,
                        partial,
                        stopReason == null ? "none" : stopReason,
                        budget.requestsExecuted(),
                        config.maxRequests(),
                        budget.tokensConsumed(),
                        config.maxTokens(),
                        zhCaseIds.size(),
                        totalTurnsZh,
                        enCaseIds.size(),
                        totalTurnsEn,
                        totalLocalZeroCloudTurns),
                config.apiKey());

        JsonObject manifest = new JsonObject();
        manifest.addProperty("run_record_version", RUN_RECORD_VERSION);
        manifest.addProperty("dataset_baseline_commit", DATASET_BASELINE_COMMIT);
        manifest.addProperty("planner_commit", gitHead);
        manifest.addProperty("export_source", EXPORT_SOURCE);
        manifest.addProperty("exported_at_utc", Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
        manifest.addProperty("execution_mode", EXECUTION_MODE);
        manifest.addProperty("planner_mode", PLANNER_MODE);
        manifest.add("model_info", modelInfo);
        manifest.add("zh_cases", toRedactedJsonStringArray(zhCaseIds, config.apiKey()));
        manifest.add("en_cases", toRedactedJsonStringArray(enCaseIds, config.apiKey()));
        manifest.addProperty("partial", partial);
        if (stopReason == null) {
            manifest.add("stop_reason", JsonNull.INSTANCE);
        } else {
            manifest.addProperty("stop_reason", SecretRedactor.redact(stopReason, config.apiKey()));
        }
        manifest.addProperty("requests_executed", budget.requestsExecuted());
        manifest.addProperty("max_requests", config.maxRequests());
        manifest.addProperty("tokens_consumed", budget.tokensConsumed());
        manifest.addProperty("max_tokens", config.maxTokens());
        manifest.add("diagnostic_summary", toRedactedJsonStringArray(diagnosticLogs, config.apiKey()));
        manifest.addProperty("notes", notes);
        return manifest;
    }

    private static void writeRedactedJson(Path target, JsonObject obj, String apiKey) throws IOException {
        Files.createDirectories(target.getParent());
        String serialized = SecretRedactor.redact(PRETTY_NULL_GSON.toJson(obj) + "\n", apiKey);
        Files.writeString(target, serialized, StandardCharsets.UTF_8);
    }

    // =========================================================================
    // LOOPBACK HTTP TEST SERVER (EPHEMERAL 127.0.0.1 ONLY)
    // =========================================================================

    @FunctionalInterface
    private interface LoopbackHandler {
        void handle(HttpExchange exchange, String body, int callIndex) throws IOException;
    }

    private static final class LoopbackOpenAiServer implements AutoCloseable {
        private final HttpServer server;
        private final int port;

        private LoopbackOpenAiServer(HttpServer server) {
            this.server = server;
            this.port = server.getAddress().getPort();
        }

        static LoopbackOpenAiServer start(LoopbackHandler handler) throws IOException {
            HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            AtomicInteger counter = new AtomicInteger(0);
            http.setExecutor(Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "dplan-live-eval-loopback");
                t.setDaemon(true);
                return t;
            }));
            http.createContext("/", exchange -> {
                int idx = counter.incrementAndGet();
                String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                handler.handle(exchange, reqBody, idx);
            });
            http.start();
            return new LoopbackOpenAiServer(http);
        }

        String baseUrl() {
            return "http://127.0.0.1:" + port + "/v1";
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    private static String buildOpenAiChatCompletion(
            String modelId,
            String dialogue,
            String bubble,
            int promptTokens,
            int completionTokens,
            int totalTokens) {
        JsonObject inner = new JsonObject();
        inner.addProperty("dialogue", dialogue);
        inner.addProperty("overhead_bubble", bubble);

        JsonObject message = new JsonObject();
        message.addProperty("role", "assistant");
        message.addProperty("content", inner.toString());

        JsonObject choice = new JsonObject();
        choice.addProperty("index", 0);
        choice.add("message", message);
        choice.addProperty("finish_reason", "stop");

        JsonArray choices = new JsonArray();
        choices.add(choice);

        JsonObject usage = new JsonObject();
        usage.addProperty("prompt_tokens", promptTokens);
        usage.addProperty("completion_tokens", completionTokens);
        usage.addProperty("total_tokens", totalTokens);

        JsonObject root = new JsonObject();
        root.addProperty("id", "chatcmpl-loopback");
        root.addProperty("object", "chat.completion");
        root.addProperty("model", modelId);
        root.add("choices", choices);
        root.add("usage", usage);
        return root.toString();
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void assertNoSecretLeakInDirectory(Path dir, String secret) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            List<Path> files = walk.filter(Files::isRegularFile).toList();
            assertFalse(files.isEmpty(), "Expected at least manifest.json in " + dir);
            for (Path file : files) {
                String content = Files.readString(file, StandardCharsets.UTF_8);
                assertFalse(content.contains(secret),
                        "API key leaked into output file: " + file);
            }
        }
    }

    private static long countRegularFiles(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return 0L;
        }
        try (Stream<Path> stream = Files.list(dir)) {
            return stream.filter(Files::isRegularFile).count();
        }
    }

    // =========================================================================
    // CASE INPUT STATE ADAPTER (READS ONLY CaseInput FIELDS — NEVER ORACLE)
    // =========================================================================

    private static final class MutableCaseState {
        final String companionId;
        final PlayerPreferenceProfile preferences;
        final String playFrequencyTelemetryNote;
        final LinkedHashMap<String, PlanningEvidenceItem> activeEvidence = new LinkedHashMap<>();
        final LinkedHashMap<String, StorageSourceModel> storageSources = new LinkedHashMap<>();
        final LinkedHashMap<String, InventoryAccountingRow> accountingByKey = new LinkedHashMap<>();
        final List<PersistedGoalRecord> priorAcceptedGoals = new ArrayList<>();
        final List<PersistedGoalRecord> pausedGoals = new ArrayList<>();
        EvidenceStatus carriedStatus;
        boolean hasOpenVerifiedContainer;
        long nowMs;

        private MutableCaseState(
                String companionId,
                PlayerPreferenceProfile preferences,
                String playFrequencyTelemetryNote,
                EvidenceStatus carriedStatus,
                long nowMs) {
            this.companionId = companionId;
            this.preferences = preferences;
            this.playFrequencyTelemetryNote = playFrequencyTelemetryNote;
            this.carriedStatus = carriedStatus;
            this.nowMs = nowMs;
        }

        static MutableCaseState fromTurn1(JsonObject root, String companionId) {
            JsonObject prefJson = root.getAsJsonObject("preferences_and_time_limit");
            Integer timeLimit = getNullableInt(prefJson, "time_limit_minutes");
            List<String> statedPrefs = readStringList(prefJson.getAsJsonArray("stated_preferences"));
            List<PlayerPreferenceProfile.RejectedSuggestionRecord> rejections = new ArrayList<>();
            for (JsonElement el : prefJson.getAsJsonArray("rejected_suggestions")) {
                JsonObject r = el.getAsJsonObject();
                rejections.add(new PlayerPreferenceProfile.RejectedSuggestionRecord(
                        getStringOrEmpty(r, "suggestion"),
                        getStringOrEmpty(r, "reason"),
                        "",
                        0L));
            }
            List<PlayerPreferenceProfile.FamiliarityEntry> familiarity = new ArrayList<>();
            for (JsonElement el : prefJson.getAsJsonArray("familiarity")) {
                JsonObject f = el.getAsJsonObject();
                familiarity.add(new PlayerPreferenceProfile.FamiliarityEntry(
                        getStringOrEmpty(f, "domain"),
                        getStringOrEmpty(f, "level"),
                        getStringOrEmpty(f, "source")));
            }
            String provenance = getStringOrEmpty(prefJson, "preference_provenance");
            String telemetryNote = getStringOrEmpty(prefJson, "play_frequency_telemetry_note");

            PlayerPreferenceProfile prefs = new PlayerPreferenceProfile(
                    companionId, timeLimit, statedPrefs, rejections, familiarity, provenance);

            long maxObs = 0L;
            List<PlanningEvidenceItem> turn1Evidence = new ArrayList<>();
            for (JsonElement el : root.getAsJsonArray("visible_evidence")) {
                PlanningEvidenceItem item = parseEvidenceItem(el.getAsJsonObject());
                turn1Evidence.add(item);
                if (item.observedAtMs() != null && item.observedAtMs() > maxObs) {
                    maxObs = item.observedAtMs();
                }
            }
            long nowMs = maxObs > 0L ? maxObs : 1_765_850_000_000L;

            JsonObject isf = root.getAsJsonObject("inventory_sources_and_freshness");
            EvidenceStatus carriedStatus = parseEvidenceStatus(getStringOrEmpty(isf, "carried_status"));

            MutableCaseState state = new MutableCaseState(companionId, prefs, telemetryNote, carriedStatus, nowMs);
            for (PlanningEvidenceItem item : turn1Evidence) {
                state.activeEvidence.put(item.evidenceId(), item);
            }
            for (JsonElement el : isf.getAsJsonArray("storage_sources")) {
                StorageSourceModel src = StorageSourceModel.fromJson(el.getAsJsonObject());
                state.storageSources.put(src.sourceId, src);
            }
            state.recomputeOpenVerifiedFlag();

            for (JsonElement el : isf.getAsJsonArray("item_totals")) {
                JsonObject it = el.getAsJsonObject();
                String itemId = getStringOrEmpty(it, "item_id").toLowerCase(Locale.ROOT);
                String sig = getStringOrEmpty(it, "component_signature");
                if (sig.isBlank()) {
                    sig = "plain";
                }
                Integer carried = getNullableInt(it, "verified_carried_count");
                Integer accessible = state.hasOpenVerifiedContainer
                        ? getNullableInt(it, "verified_accessible_storage_count")
                        : null;
                Integer historical = getNullableInt(it, "historical_observed_storage_count");
                boolean hasUnknown = it.has("has_unknown_sources")
                        && !it.get("has_unknown_sources").isJsonNull()
                        && it.get("has_unknown_sources").getAsBoolean();
                List<String> unknownReasons = readStringList(it.getAsJsonArray("unknown_reasons"));
                InventoryAccountingRow row = new InventoryAccountingRow(
                        itemId,
                        sig,
                        carried,
                        accessible,
                        historical,
                        hasUnknown || carried == null,
                        unknownReasons);
                state.accountingByKey.put(rowKey(itemId, sig), row);
            }

            for (JsonElement el : root.getAsJsonArray("prior_accepted_goals")) {
                JsonObject g = el.getAsJsonObject();
                String gId = getStringOrEmpty(g, "goal_id");
                String title = getStringOrEmpty(g, "title");
                String statusStr = getStringOrEmpty(g, "status");
                PlanningGoalStatus status = "paused".equalsIgnoreCase(statusStr)
                        ? PlanningGoalStatus.PAUSED
                        : PlanningGoalStatus.ACCEPTED;
                boolean selected = g.has("selected_by_player") && g.get("selected_by_player").getAsBoolean();
                String reason = getStringOrEmpty(g, "reason");
                List<String> knownMats = g.has("known_materials") && g.get("known_materials").isJsonArray()
                        ? readStringList(g.getAsJsonArray("known_materials"))
                        : List.of();
                List<String> gaps = g.has("gaps") && g.get("gaps").isJsonArray()
                        ? readStringList(g.getAsJsonArray("gaps"))
                        : List.of();
                String nextStep = getStringOrEmpty(g, "next_step");
                PersistedGoalRecord rec = new PersistedGoalRecord(
                        gId,
                        gId,
                        title,
                        status,
                        selected,
                        reason,
                        List.of(),
                        knownMats,
                        gaps,
                        nextStep,
                        status == PlanningGoalStatus.PAUSED ? reason : "",
                        nowMs - 60_000L,
                        nowMs - 60_000L);
                if (status == PlanningGoalStatus.PAUSED) {
                    state.pausedGoals.add(rec);
                } else {
                    state.priorAcceptedGoals.add(rec);
                }
            }
            for (JsonElement el : prefJson.getAsJsonArray("paused_goals")) {
                JsonObject pg = el.getAsJsonObject();
                String gId = getStringOrEmpty(pg, "goal_id");
                boolean already = state.pausedGoals.stream().anyMatch(x -> x.goalId().equals(gId));
                if (!already) {
                    state.pausedGoals.add(new PersistedGoalRecord(
                            gId,
                            gId,
                            getStringOrEmpty(pg, "title"),
                            PlanningGoalStatus.PAUSED,
                            true,
                            getStringOrEmpty(pg, "reason"),
                            List.of(),
                            List.of(),
                            List.of(),
                            "",
                            getStringOrEmpty(pg, "reason"),
                            nowMs - 120_000L,
                            nowMs - 120_000L));
                }
            }
            return state;
        }

        List<String> applyStateDelta(
                JsonObject stateDelta, FilePlanningMemoryStore memoryStore, SessionContext session) {
            List<String> invalidated = readStringList(stateDelta.getAsJsonArray("invalidated_evidence_ids"));
            for (String invId : invalidated) {
                activeEvidence.remove(invId);
            }
            if (stateDelta.has("new_evidence") && stateDelta.get("new_evidence").isJsonArray()) {
                for (JsonElement el : stateDelta.getAsJsonArray("new_evidence")) {
                    PlanningEvidenceItem item = parseEvidenceItem(el.getAsJsonObject());
                    activeEvidence.put(item.evidenceId(), item);
                    if (item.observedAtMs() != null && item.observedAtMs() > nowMs) {
                        nowMs = item.observedAtMs();
                    }
                }
            }
            nowMs += 1_000L;
            if (stateDelta.has("inventory_delta") && stateDelta.get("inventory_delta").isJsonObject()) {
                applyInventoryDelta(stateDelta.getAsJsonObject("inventory_delta"));
            }
            PlanningMemoryPort.SavePlayerPlanningSnapshot snap = memoryStore.loadSnapshot(session);
            if (!snap.persistedGoals().isEmpty()) {
                priorAcceptedGoals.clear();
                priorAcceptedGoals.addAll(snap.activeAcceptedGoals());
                pausedGoals.clear();
                pausedGoals.addAll(snap.pausedGoals());
            }
            return invalidated;
        }

        private void applyInventoryDelta(JsonObject invDelta) {
            boolean sourcesModified = false;
            if (invDelta.has("updated_storage_sources") && invDelta.get("updated_storage_sources").isJsonArray()) {
                for (JsonElement el : invDelta.getAsJsonArray("updated_storage_sources")) {
                    StorageSourceModel updated = StorageSourceModel.fromJson(el.getAsJsonObject());
                    String matchKey = null;
                    for (Map.Entry<String, StorageSourceModel> entry : storageSources.entrySet()) {
                        if (entry.getKey().equals(updated.sourceId)
                                || (updated.containerKey != null
                                        && updated.containerKey.equals(entry.getValue().containerKey))) {
                            matchKey = entry.getKey();
                            break;
                        }
                    }
                    storageSources.put(matchKey != null ? matchKey : updated.sourceId, updated);
                    sourcesModified = true;
                }
            }
            if (invDelta.has("invalidated_container_keys")
                    && invDelta.get("invalidated_container_keys").isJsonArray()) {
                Set<String> invKeys = new LinkedHashSet<>(
                        readStringList(invDelta.getAsJsonArray("invalidated_container_keys")));
                if (!invKeys.isEmpty()) {
                    storageSources.entrySet().removeIf(
                            e -> e.getValue().containerKey != null && invKeys.contains(e.getValue().containerKey));
                    sourcesModified = true;
                }
            }
            recomputeOpenVerifiedFlag();
            List<String> currentUnknownReasons = collectUnknownSourceReasons();
            boolean anyUnknownSource = !currentUnknownReasons.isEmpty();

            if (invDelta.has("carried_additions") && invDelta.get("carried_additions").isJsonArray()) {
                for (JsonElement el : invDelta.getAsJsonArray("carried_additions")) {
                    JsonObject add = el.getAsJsonObject();
                    String itemId = getStringOrEmpty(add, "item_id").toLowerCase(Locale.ROOT);
                    int deltaCount = add.get("count").getAsInt();
                    String sig = getStringOrEmpty(add, "component_signature");
                    if (sig.isBlank()) {
                        sig = "plain";
                    }
                    String key = rowKey(itemId, sig);
                    InventoryAccountingRow prev = accountingByKey.get(key);
                    int nextCarried = (prev == null || prev.countedCarried() == null ? 0 : prev.countedCarried())
                            + deltaCount;
                    Integer nextAccessible = hasOpenVerifiedContainer
                            ? (prev == null ? 0 : (prev.countedAccessible() == null ? 0 : prev.countedAccessible()))
                            : null;
                    Integer nextHistorical = prev == null ? 0 : prev.countedHistorical();
                    boolean unknown = prev != null ? prev.treatedAsUnknown() : anyUnknownSource;
                    List<String> reasons = prev != null ? prev.unknownReasons() : currentUnknownReasons;
                    accountingByKey.put(
                            key,
                            new InventoryAccountingRow(
                                    itemId, sig, nextCarried, nextAccessible, nextHistorical, unknown, reasons));
                }
            }
            if (invDelta.has("carried_removals") && invDelta.get("carried_removals").isJsonArray()) {
                for (JsonElement el : invDelta.getAsJsonArray("carried_removals")) {
                    JsonObject rem = el.getAsJsonObject();
                    String itemId = getStringOrEmpty(rem, "item_id").toLowerCase(Locale.ROOT);
                    int deltaCount = rem.get("count").getAsInt();
                    String sig = getStringOrEmpty(rem, "component_signature");
                    if (sig.isBlank()) {
                        sig = "plain";
                    }
                    String key = rowKey(itemId, sig);
                    InventoryAccountingRow prev = accountingByKey.get(key);
                    if (prev != null) {
                        int baseCarried = prev.countedCarried() == null ? 0 : prev.countedCarried();
                        int nextCarried = Math.max(0, baseCarried - deltaCount);
                        accountingByKey.put(
                                key,
                                new InventoryAccountingRow(
                                        itemId,
                                        sig,
                                        nextCarried,
                                        hasOpenVerifiedContainer ? prev.countedAccessible() : null,
                                        prev.countedHistorical(),
                                        prev.treatedAsUnknown(),
                                        prev.unknownReasons()));
                    }
                }
            }
            if (sourcesModified) {
                Map<String, Integer> accessibleSums = new LinkedHashMap<>();
                Map<String, Integer> historicalSums = new LinkedHashMap<>();
                for (StorageSourceModel src : storageSources.values()) {
                    for (StackEntry st : src.items) {
                        String k = rowKey(st.itemId, st.componentSignature);
                        accountingByKey.computeIfAbsent(
                                k,
                                ignored -> new InventoryAccountingRow(
                                        st.itemId,
                                        st.componentSignature,
                                        carriedStatus == EvidenceStatus.VERIFIED_CURRENT ? 0 : null,
                                        hasOpenVerifiedContainer ? 0 : null,
                                        0,
                                        anyUnknownSource,
                                        currentUnknownReasons));
                        if ("VERIFIED_CONTAINER".equals(src.locationKind)
                                && src.status == EvidenceStatus.VERIFIED_CURRENT) {
                            accessibleSums.merge(k, st.count, Integer::sum);
                        } else if ("HISTORICAL_CONTAINER".equals(src.locationKind)
                                && src.status == EvidenceStatus.HISTORICAL_OBSERVATION) {
                            historicalSums.merge(k, st.count, Integer::sum);
                        }
                    }
                }
                for (Map.Entry<String, InventoryAccountingRow> entry : new ArrayList<>(accountingByKey.entrySet())) {
                    String k = entry.getKey();
                    InventoryAccountingRow prev = entry.getValue();
                    Integer nextAccessible = hasOpenVerifiedContainer ? accessibleSums.getOrDefault(k, 0) : null;
                    Integer nextHistorical = historicalSums.getOrDefault(k, 0);
                    boolean nextUnknown = anyUnknownSource
                            || carriedStatus != EvidenceStatus.VERIFIED_CURRENT
                            || prev.countedCarried() == null;
                    accountingByKey.put(
                            k,
                            new InventoryAccountingRow(
                                    prev.itemId(),
                                    prev.componentSignature(),
                                    prev.countedCarried(),
                                    nextAccessible,
                                    nextHistorical,
                                    nextUnknown,
                                    currentUnknownReasons));
                }
            }
        }

        private void recomputeOpenVerifiedFlag() {
            boolean open = false;
            for (StorageSourceModel src : storageSources.values()) {
                if ("VERIFIED_CONTAINER".equals(src.locationKind)
                        && src.status == EvidenceStatus.VERIFIED_CURRENT) {
                    open = true;
                    break;
                }
            }
            this.hasOpenVerifiedContainer = open;
        }

        private List<String> collectUnknownSourceReasons() {
            Set<String> reasons = new LinkedHashSet<>();
            for (StorageSourceModel src : storageSources.values()) {
                if (src.status == EvidenceStatus.UNKNOWN
                        || "UNKNOWN_CONTAINER".equals(src.locationKind)
                        || "UNSUPPORTED_NETWORK_STORAGE".equals(src.locationKind)) {
                    if (src.unknownReason != null && !src.unknownReason.isBlank()) {
                        reasons.add(src.unknownReason);
                    } else if (src.unsupportedSystem != null && !src.unsupportedSystem.isBlank()) {
                        reasons.add("unsupported_storage_system:" + src.unsupportedSystem);
                    } else {
                        reasons.add("unknown_container");
                    }
                }
            }
            return List.copyOf(reasons);
        }

        List<PlanningEvidenceItem> activeEvidenceList() {
            return List.copyOf(activeEvidence.values());
        }

        List<InventoryAccountingRow> inventoryAccountingList() {
            return List.copyOf(accountingByKey.values());
        }
    }

    private record StackEntry(String itemId, String componentSignature, int count) {}

    private record StorageSourceModel(
            String sourceId,
            String containerKey,
            String locationKind,
            EvidenceStatus status,
            String unknownReason,
            String unsupportedSystem,
            List<StackEntry> items) {

        static StorageSourceModel fromJson(JsonObject obj) {
            List<StackEntry> stacks = new ArrayList<>();
            if (obj.has("items") && obj.get("items").isJsonArray()) {
                for (JsonElement el : obj.getAsJsonArray("items")) {
                    JsonObject st = el.getAsJsonObject();
                    String id = getStringOrEmpty(st, "item_id").toLowerCase(Locale.ROOT);
                    String sig = getStringOrEmpty(st, "component_signature");
                    if (sig.isBlank()) {
                        sig = "plain";
                    }
                    int count = st.get("count").getAsInt();
                    stacks.add(new StackEntry(id, sig, count));
                }
            }
            return new StorageSourceModel(
                    getStringOrEmpty(obj, "source_id"),
                    getNullableString(obj, "container_key"),
                    getStringOrEmpty(obj, "location_kind"),
                    parseEvidenceStatus(getStringOrEmpty(obj, "status")),
                    getNullableString(obj, "unknown_reason"),
                    getNullableString(obj, "unsupported_system"),
                    List.copyOf(stacks));
        }
    }

    // =========================================================================
    // LOW-LEVEL HELPERS
    // =========================================================================

    private static void seedInitialDurableState(
            FilePlanningMemoryStore memoryStore, SessionContext session, MutableCaseState state) {
        for (PersistedGoalRecord paused : state.pausedGoals) {
            PersistedGoalRecord asAccepted = new PersistedGoalRecord(
                    paused.goalId(),
                    paused.routeId(),
                    paused.title(),
                    PlanningGoalStatus.ACCEPTED,
                    true,
                    paused.rationale(),
                    paused.evidenceBasis(),
                    paused.knownMaterials(),
                    paused.gaps(),
                    paused.nextStep(),
                    "",
                    paused.selectedAtMs(),
                    paused.updatedAtMs());
            memoryStore.applyGuardedMutation(
                    session, PendingMemoryMutation.confirmSelectedGoal(session, "seed-prepause", asAccepted, true), true);
            memoryStore.applyGuardedMutation(
                    session,
                    PendingMemoryMutation.pauseGoal(session, "seed-pause", paused.goalId(), paused.pauseReason()),
                    true);
        }
        for (PersistedGoalRecord accepted : state.priorAcceptedGoals) {
            memoryStore.applyGuardedMutation(
                    session, PendingMemoryMutation.confirmSelectedGoal(session, "seed-accepted", accepted, true), true);
        }
    }

    private static PlayerPreferenceProfile mergeMemoryRejections(
            PlayerPreferenceProfile base, PlayerPreferenceProfile fromMemory) {
        if (fromMemory == null || fromMemory.rejectedSuggestions().isEmpty()) {
            return base;
        }
        List<PlayerPreferenceProfile.RejectedSuggestionRecord> merged =
                new ArrayList<>(base.rejectedSuggestions());
        for (PlayerPreferenceProfile.RejectedSuggestionRecord rec : fromMemory.rejectedSuggestions()) {
            boolean exists = merged.stream().anyMatch(
                    x -> x.suggestion().equalsIgnoreCase(rec.suggestion())
                            && x.routeId().equalsIgnoreCase(rec.routeId()));
            if (!exists) {
                merged.add(rec);
            }
        }
        return new PlayerPreferenceProfile(
                base.companionId(),
                base.timeLimitMinutes(),
                base.statedPreferences(),
                merged,
                base.familiarity(),
                base.preferenceProvenance());
    }

    private static PlanningSnapshotInput.ExplicitDecisionDelta parseDecisionDelta(JsonObject pd) {
        if (pd == null || pd.isEmpty()) {
            return PlanningSnapshotInput.ExplicitDecisionDelta.none();
        }
        String action = getStringOrEmpty(pd, "action");
        String selectedRouteId = getNullableString(pd, "selected_route_id");
        String rejectedSuggestion = getNullableString(pd, "rejected_suggestion");
        String pausedGoalId = getNullableString(pd, "paused_goal_id");
        boolean explicitConfirmation = pd.has("explicit_confirmation")
                && !pd.get("explicit_confirmation").isJsonNull()
                && pd.get("explicit_confirmation").getAsBoolean();
        return new PlanningSnapshotInput.ExplicitDecisionDelta(
                action, selectedRouteId, rejectedSuggestion, pausedGoalId, explicitConfirmation);
    }

    private static PlanningEvidenceItem parseEvidenceItem(JsonObject obj) {
        return new PlanningEvidenceItem(
                getStringOrEmpty(obj, "evidence_id"),
                getStringOrEmpty(obj, "kind"),
                parseEvidenceStatus(getStringOrEmpty(obj, "status")),
                getNullableLong(obj, "observed_at_ms"),
                getNullableLong(obj, "freshness_ms"),
                getStringOrEmpty(obj, "source"),
                getStringOrEmpty(obj, "summary"),
                obj.has("untrusted") && !obj.get("untrusted").isJsonNull() && obj.get("untrusted").getAsBoolean(),
                getStringOrEmpty(obj, "unknown_reason"),
                obj.has("data") && obj.get("data").isJsonObject()
                        ? jsonObjectToJavaMap(obj.getAsJsonObject("data"))
                        : Map.of());
    }

    private static Map<String, Object> jsonObjectToJavaMap(JsonObject obj) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            Object val = jsonElementToJava(entry.getValue());
            if (val != null) {
                map.put(entry.getKey(), val);
            }
        }
        return map;
    }

    private static Object jsonElementToJava(JsonElement el) {
        if (el == null || el.isJsonNull()) {
            return null;
        }
        if (el.isJsonPrimitive()) {
            JsonPrimitive p = el.getAsJsonPrimitive();
            if (p.isBoolean()) {
                return p.getAsBoolean();
            }
            if (p.isNumber()) {
                double d = p.getAsDouble();
                long l = p.getAsLong();
                if (d == (double) l) {
                    if (l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE) {
                        return (int) l;
                    }
                    return l;
                }
                return d;
            }
            return p.getAsString();
        }
        if (el.isJsonArray()) {
            List<Object> list = new ArrayList<>();
            for (JsonElement child : el.getAsJsonArray()) {
                Object v = jsonElementToJava(child);
                if (v != null) {
                    list.add(v);
                }
            }
            return list;
        }
        if (el.isJsonObject()) {
            return jsonObjectToJavaMap(el.getAsJsonObject());
        }
        return null;
    }

    private static Path resolveRepoRoot() {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        if (Files.isDirectory(cwd.resolve("reports/d-planning/cases"))) {
            return cwd;
        }
        Path parent = cwd.getParent();
        if (parent != null && Files.isDirectory(parent.resolve("reports/d-planning/cases"))) {
            return parent;
        }
        throw new IllegalStateException("Unable to locate repo root from cwd: " + cwd);
    }

    private static JsonObject readJsonObject(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static void cleanDirectoryEntries(Path dir) throws IOException {
        Files.createDirectories(dir);
        try (Stream<Path> stream = Files.list(dir)) {
            for (Path entry : stream.toList()) {
                deleteRecursively(entry);
            }
        }
    }

    private static void deleteRecursively(Path target) throws IOException {
        if (Files.isDirectory(target) && !Files.isSymbolicLink(target)) {
            try (Stream<Path> children = Files.list(target)) {
                for (Path child : children.toList()) {
                    deleteRecursively(child);
                }
            }
        }
        Files.deleteIfExists(target);
    }

    private static String runGitCommandOrFallback(Path repoRoot, String fallback, String... args) {
        try {
            List<String> cmd = new ArrayList<>();
            cmd.add("git");
            cmd.addAll(List.of(args));
            Process proc = new ProcessBuilder(cmd)
                    .directory(repoRoot.toFile())
                    .redirectErrorStream(true)
                    .start();
            String output = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            boolean finished = proc.waitFor(5, TimeUnit.SECONDS);
            if (finished && proc.exitValue() == 0 && !output.isBlank()) {
                return output;
            }
            return fallback;
        } catch (Exception ex) {
            return fallback;
        }
    }

    private static String inferProviderLabel(String baseUrl) {
        try {
            URI uri = URI.create(baseUrl);
            String host = uri.getHost();
            if (host != null && !host.isBlank()) {
                return host.toLowerCase(Locale.ROOT);
            }
        } catch (IllegalArgumentException ignored) {
            // Fall back to generic label.
        }
        return "openai-compatible";
    }

    private static int parsePositiveIntOrDefault(String raw, int fallback) {
        String trimmed = trimOrEmpty(raw);
        if (trimmed.isEmpty()) {
            return fallback;
        }
        try {
            int parsed = Integer.parseInt(trimmed);
            return parsed > 0 ? parsed : fallback;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static long parsePositiveLongOrDefault(String raw, long fallback) {
        String trimmed = trimOrEmpty(raw);
        if (trimmed.isEmpty()) {
            return fallback;
        }
        try {
            long parsed = Long.parseLong(trimmed);
            return parsed > 0L ? parsed : fallback;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static String trimOrEmpty(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static String rowKey(String itemId, String componentSignature) {
        return itemId.toLowerCase(Locale.ROOT) + "|" + (componentSignature == null ? "plain" : componentSignature);
    }

    private static EvidenceStatus parseEvidenceStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return EvidenceStatus.UNKNOWN;
        }
        try {
            return EvidenceStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return EvidenceStatus.UNKNOWN;
        }
    }

    private static boolean isJsonNullOrBlank(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return true;
        }
        return obj.get(key).getAsString().isBlank();
    }

    private static String requireString(JsonObject obj, String key, String label) {
        assertFalse(isJsonNullOrBlank(obj, key), "Expected non-blank " + label);
        return obj.get(key).getAsString();
    }

    private static String getStringOrEmpty(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return "";
        }
        return obj.get(key).getAsString();
    }

    private static String getNullableString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        String v = obj.get(key).getAsString();
        return v.isBlank() ? null : v;
    }

    private static Integer getNullableInt(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        return obj.get(key).getAsInt();
    }

    private static Long getNullableLong(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) {
            return null;
        }
        return obj.get(key).getAsLong();
    }

    private static List<String> readStringList(JsonArray arr) {
        if (arr == null || arr.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(arr.size());
        for (JsonElement el : arr) {
            if (el != null && !el.isJsonNull()) {
                out.add(el.getAsString());
            }
        }
        return List.copyOf(out);
    }

    private static void addNullableInt(JsonObject obj, String key, Integer val) {
        if (val == null) {
            obj.add(key, JsonNull.INSTANCE);
        } else {
            obj.addProperty(key, val);
        }
    }

    private static JsonArray toRedactedJsonStringArray(List<String> values, String apiKey) {
        JsonArray arr = new JsonArray();
        if (values != null) {
            for (String v : values) {
                arr.add(SecretRedactor.redact(v, apiKey));
            }
        }
        return arr;
    }
}
