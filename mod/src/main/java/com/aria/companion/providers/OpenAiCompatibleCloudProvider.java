package com.aria.companion.providers;

import static com.aria.companion.providers.CloudTextSanitizer.containsControlChars;
import static com.aria.companion.providers.CloudTextSanitizer.sanitizeSingleLine;

import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CloudErrorCategory;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CredentialStorePort;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.TurnToolContext;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pure-Java asynchronous OpenAI-compatible Chat Completions cloud provider implementing
 * {@link NativeModelProvider} using JDK 21 {@link HttpClient}.
 *
 * <p>Security &amp; reliability invariants:
 * <ul>
 *   <li>Zero external libraries (JDK 21 stdlib + Minecraft-bundled Gson &amp; SLF4J only).</li>
 *   <li>No automatic retries on auth, rate-limit, server, redirect, timeout, network, or generic errors;
 *       allows at most one targeted HTTP 400 parameter-compatibility retry per call ({@code retryCount = 1}
 *       when it succeeds, {@code 0} otherwise) within the remaining timeout budget.</li>
 *   <li>{@link HttpClient.Redirect#NEVER} prevents cross-origin {@code Authorization} header forwarding.</li>
 *   <li>Strict request ({@value #MAX_REQUEST_BYTES} bytes) and streaming response ({@value #MAX_RESPONSE_BYTES} bytes) caps.</li>
 *   <li>Treats player messages, item metadata, and model outputs as untrusted data; defaults to
 *       {@code action.type = "NONE"} (permitting {@code FOLLOW}/{@code STAY} only on non-planning turns with
 *       explicit player movement intent) and redacts secrets in all logs, exceptions, and user-facing errors.</li>
 *   <li>Explicit-only execution: never initiates startup probes or background network traffic.</li>
 * </ul>
 */
public final class OpenAiCompatibleCloudProvider implements NativeModelProvider {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria.providers.cloud");

    public static final String PROVIDER_ID = "openai_compatible_cloud_provider";
    public static final String MODE_TAG = "java_live";

    public static final int MAX_REQUEST_BYTES = 196_608;
    public static final int MAX_RESPONSE_BYTES = 262_144;
    public static final int CONNECTION_TEST_MAX_TOKENS = 512;

    static final int MAX_CAPABILITY_CACHE_ENTRIES = 64;

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int AMBIENT_MAX_TIMEOUT_MS = 20_000;
    private static final int STREAM_READ_BUFFER_BYTES = 8_192;
    private static final int MAX_ERROR_DETAIL_CHARS = 240;
    private static final Set<String> KNOWN_REASONING_EFFORTS = Set.of("none", "low", "medium");
    private static final Set<String> PROMPT_OR_CONTEXT_ERROR_CODES =
            Set.of("context_length_exceeded", "invalid_prompt", "content_policy_violation");
    private static final Pattern ALLOWED_LIST_PATTERN =
            Pattern.compile("\\b(?:allowed|supported)(?:\\s+(?:parameters|params|fields|keys))?\\s*:");
    private static final Pattern TOOLS_WORD_PATTERN = Pattern.compile("\\btools\\b");

    private static final AtomicInteger POOL_COUNTER = new AtomicInteger(1);

    private final Supplier<CloudProviderConfig> configSupplier;
    private final CredentialStorePort credentialStore;
    private final HttpClient httpClient;
    private final ExecutorService httpClientExecutor;
    private final ExecutorService streamReadExecutor;
    private final ScheduledThreadPoolExecutor deadlineScheduler;
    private final Map<String, EndpointCapability> capabilityCache = createCapabilityCache();
    private final Map<String, JsonArray> responsesOutputCache = createResponsesOutputCache();
    private final byte[] responsesCacheSalt = createCacheSalt();
    private long responsesCacheGeneration = 0L;
    private final AtomicBoolean shutdown = new AtomicBoolean(false);

    public OpenAiCompatibleCloudProvider(
            Supplier<CloudProviderConfig> configSupplier,
            CredentialStorePort credentialStore) {
        this(configSupplier, credentialStore, null);
    }

    public OpenAiCompatibleCloudProvider(
            Supplier<CloudProviderConfig> configSupplier,
            CredentialStorePort credentialStore,
            HttpClient customHttpClient) {
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.credentialStore = Objects.requireNonNull(credentialStore, "credentialStore");

        int poolId = POOL_COUNTER.getAndIncrement();
        this.streamReadExecutor = createBoundedDaemonPool("aria-cloud-read-" + poolId + "-", 4, 32);

        ThreadFactory deadlineFactory = runnable -> {
            Thread thread = new Thread(runnable, "aria-cloud-deadline-" + poolId);
            thread.setDaemon(true);
            return thread;
        };
        this.deadlineScheduler = new ScheduledThreadPoolExecutor(1, deadlineFactory);
        this.deadlineScheduler.setRemoveOnCancelPolicy(true);

        if (customHttpClient != null) {
            this.httpClientExecutor = null;
            this.httpClient = customHttpClient;
        } else {
            this.httpClientExecutor = createBoundedDaemonPool("aria-cloud-http-" + poolId + "-", 4, 32);
            this.httpClient = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .connectTimeout(Duration.ofMillis(CONNECT_TIMEOUT_MS))
                    .executor(this.httpClientExecutor)
                    .build();
        }
    }

    private static ExecutorService createBoundedDaemonPool(String prefix, int threads, int queueCapacity) {
        AtomicInteger threadIndex = new AtomicInteger(1);
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, prefix + threadIndex.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                threads,
                threads,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                factory,
                new ThreadPoolExecutor.AbortPolicy());
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    @Override
    public String modeTag() {
        return MODE_TAG;
    }

    @Override
    public boolean isTestProvider() {
        return false;
    }

    /** Avoid automatic public lookups on a turn that cannot reach its configured provider. */
    public boolean isConfiguredForTurn() {
        CloudProviderConfig config = configSupplier.get();
        return config != null && config.validateForLiveCall().isEmpty() && credentialStore.hasCredentialFor(config.baseUrl());
    }

    public void shutdown() {
        if (shutdown.compareAndSet(false, true)) {
            clearResponsesOutputCache();
            deadlineScheduler.shutdownNow();
            streamReadExecutor.shutdownNow();
            if (httpClientExecutor != null) {
                httpClientExecutor.shutdownNow();
            }
        }
    }

    @Override
    public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
            NativeTurnRequest request, CancellationToken cancellationToken) {
        return generateTracedReply(request, cancellationToken, null);
    }

    @Override
    public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateTracedReply(
            NativeTurnRequest request, CancellationToken cancellationToken, Consumer<String> trace) {
        Objects.requireNonNull(request, "request");
        CancellationToken token = cancellationToken == null ? CancellationToken.NONE : cancellationToken;
        if (token.isCancelled()) {
            return cancelledFuture();
        }

        CloudProviderConfig config = configSupplier.get();
        if (config == null) {
            return CompletableFuture.failedFuture(CloudErrorCategory.INVALID_CONFIGURATION.toException());
        }
        Optional<String> validationError = config.validateForLiveCall();
        if (validationError.isPresent()) {
            return CompletableFuture.failedFuture(CloudErrorCategory.INVALID_CONFIGURATION.toException(
                    SecretRedactor.redact(validationError.get()), null));
        }

        // Capture before reading the credential so a concurrent clear/rotate blocks late cache writes.
        final long cacheGen;
        synchronized (responsesOutputCache) {
            cacheGen = responsesCacheGeneration;
        }
        Optional<String> resolvedKey = credentialStore.resolveApiKeyFor(config.baseUrl());
        if (resolvedKey.isEmpty() || resolvedKey.get().isBlank()) {
            return CompletableFuture.failedFuture(CloudErrorCategory.MISSING_CREDENTIALS.toException());
        }
        String apiKey = resolvedKey.get().trim();
        if (containsControlChars(apiKey)) {
            return CompletableFuture.failedFuture(CloudErrorCategory.INVALID_CONFIGURATION.toException(
                    "API Key 包含非法控制字符，请在「设置」中重新输入。", null));
        }

        PlanningTurnBundle planning = request.planningContext();
        boolean planningActive = planning != null && planning.planningActive();
        boolean toolsActive = CloudPromptAssembler.isToolsActive(request);
        TurnToolContext toolCtx = request.toolContext();
        boolean finalRound = toolCtx != null && toolCtx.finalRound();
        boolean hasNativeRounds = toolCtx != null && toolCtx.rounds().stream()
                .anyMatch(r -> r != null && r.nativeCalls() && !r.requests().isEmpty());
        boolean willSendTools = toolsActive && (!finalRound || hasNativeRounds);
        boolean openAiNative = CloudPromptAssembler.usesOpenAiNativeProtocol(config);
        String capKey = capabilityCacheKey(config);
        EndpointCapability cachedCap = capabilityCache.get(capKey);
        CloudPromptAssembler.RequestProtocolOptions initialOptions = resolveProtocolOptions(
                config,
                cachedCap,
                CloudPromptAssembler.targetReasoningEffort(config, request),
                true,
                willSendTools,
                openAiNative);

        URI endpointUri;
        try {
            endpointUri = buildEndpointUri(config, initialOptions);
            if (openAiNative) {
                buildResponsesUri(config);
            }
        } catch (IllegalArgumentException ex) {
            return CompletableFuture.failedFuture(CloudErrorCategory.INVALID_CONFIGURATION.toException(
                    "云端接口地址格式无效，请在「设置」中检查 Base URL。", null));
        }

        Function<CloudPromptAssembler.RequestProtocolOptions, JsonObject> payloadBuilder = opts -> {
            JsonObject chatPayload = CloudPromptAssembler.buildTurnRequestPayload(config, request, opts);
            if (!opts.useResponsesApi()) {
                return chatPayload;
            }
            return OpenAiResponsesCodec.toResponsesRequest(
                    chatPayload,
                    callIds -> responsesOutputCache.get(
                            OpenAiResponsesCodec.outputCacheKey(
                                    responsesCacheSalt, capKey, apiKey, request.requestId(), callIds)),
                    MAX_REQUEST_BYTES);
        };
        JsonObject payload = payloadBuilder.apply(initialOptions);
        boolean initialSentTools = payload.has(CloudPromptAssembler.PARAM_TOOLS);
        boolean initialSentToolChoiceNone = finalRound
                && "none".equals(readLowerString(payload.get(CloudPromptAssembler.PARAM_TOOL_CHOICE)));
        byte[] requestBytes = CloudPromptAssembler.CONTEXT_GSON.toJson(payload).getBytes(StandardCharsets.UTF_8);
        if (requestBytes.length > MAX_REQUEST_BYTES) {
            return CompletableFuture.failedFuture(requestTooLargeException(requestBytes.length, MAX_REQUEST_BYTES));
        }

        boolean fallbackNoneToLow = !(!initialOptions.useResponsesApi()
                && initialSentTools
                && cachedCap != null
                && cachedCap.toolsRequireReasoningNone());
        boolean allowMovementAction = !planningActive;
        CompletableFuture<CloudReplyParser.ParsedCompletion> rawFuture = executePostWithAdaptationAsync(
                endpointUri,
                config,
                config.timeoutMs(),
                apiKey,
                initialOptions,
                initialSentTools,
                initialSentToolChoiceNone,
                fallbackNoneToLow,
                openAiNative,
                requestBytes,
                MAX_REQUEST_BYTES,
                payloadBuilder,
                trace,
                token,
                (bodyText, retryCount, usedOptions) -> {
                    boolean allowNativeToolCalls = toolsActive && !finalRound && usedOptions.useNativeTools();
                    String effectiveBody = bodyText;
                    OpenAiResponsesCodec.TranslatedResponse translated = null;
                    if (usedOptions.useResponsesApi()) {
                        translated = OpenAiResponsesCodec.toChatCompletionJson(bodyText, apiKey);
                        effectiveBody = translated.chatCompletionJson();
                    }
                    ModelWireTrace.answer(trace, effectiveBody, apiKey);
                    CloudReplyParser.ParsedCompletion parsed = CloudReplyParser.parseCompletionResponse(
                            effectiveBody,
                            config.modelId(),
                            apiKey,
                            request.playerMessage(),
                            allowMovementAction,
                            allowNativeToolCalls);
                    if (translated != null
                            && allowNativeToolCalls
                            && parsed.nativeToolCalls
                            && translated.replayableOutput() != null
                            && !translated.callIds().isEmpty()
                            && translated.callIds().equals(
                                    parsed.toolRequests.stream().map(PlanningToolRequest::callId).toList())) {
                        String cacheKey = OpenAiResponsesCodec.outputCacheKey(
                                responsesCacheSalt, capKey, apiKey, request.requestId(), translated.callIds());
                        synchronized (responsesOutputCache) {
                            if (!shutdown.get() && !token.isCancelled() && cacheGen == responsesCacheGeneration) {
                                responsesOutputCache.putIfAbsent(cacheKey, translated.replayableOutput());
                            }
                        }
                    }
                    applyRetryUsage(parsed.usage, retryCount);
                    return parsed;
                });
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> replyFuture = new CompletableFuture<>();
        token.onCancel(() -> replyFuture.cancel(false));
        replyFuture.whenComplete((ignored, err) -> {
            if (replyFuture.isCancelled()) {
                rawFuture.cancel(true);
            }
        });
        rawFuture.whenComplete((parsed, err) -> {
            if (err != null) {
                Throwable cause = unwrap(err);
                if (rawFuture.isCancelled() || token.isCancelled() || cause instanceof CancellationException) {
                    replyFuture.cancel(false);
                } else {
                    replyFuture.completeExceptionally(cause);
                }
                return;
            }
            if (token.isCancelled() || replyFuture.isCancelled()) {
                replyFuture.cancel(false);
                return;
            }
            try {
                replyFuture.complete(CloudReplyParser.toCompanionReplyResponse(request, parsed, apiKey));
            } catch (Throwable ex) {
                replyFuture.completeExceptionally(unwrap(ex));
            }
        });
        return replyFuture;
    }

    @Override
    public CompletableFuture<AmbientReactionResult> generateAmbientReaction(
            AmbientReactionRequest request, CancellationToken cancellationToken) {
        if (request == null || shutdown.get()) {
            return CompletableFuture.completedFuture(AmbientReactionResult.error());
        }
        CancellationToken token = cancellationToken == null ? CancellationToken.NONE : cancellationToken;
        if (token.isCancelled()) {
            return CompletableFuture.completedFuture(AmbientReactionResult.error());
        }

        CloudProviderConfig config = configSupplier.get();
        if (config == null || config.validateForLiveCall().isPresent()) {
            return CompletableFuture.completedFuture(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED));
        }

        Optional<String> resolvedKey = credentialStore.resolveApiKeyFor(config.baseUrl());
        if (resolvedKey.isEmpty() || resolvedKey.get().isBlank()) {
            return CompletableFuture.completedFuture(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED));
        }
        String apiKey = resolvedKey.get().trim();
        if (containsControlChars(apiKey)) {
            return CompletableFuture.completedFuture(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED));
        }

        URI endpointUri;
        try {
            endpointUri = buildChatCompletionsUri(config);
        } catch (IllegalArgumentException ex) {
            return CompletableFuture.completedFuture(
                    AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED));
        }

        CloudPromptAssembler.RequestProtocolOptions initialOptions = resolveProtocolOptions(config, "none", false);
        JsonObject payload = CloudPromptAssembler.buildAmbientReactionPayload(config, request, initialOptions);
        byte[] requestBytes = ProtocolConstants.GSON.toJson(payload).getBytes(StandardCharsets.UTF_8);
        if (requestBytes.length > CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES) {
            return CompletableFuture.completedFuture(AmbientReactionResult.error());
        }

        int ambientTimeoutMs = Math.min(AMBIENT_MAX_TIMEOUT_MS, config.timeoutMs());
        String safeEndpoint = SecretRedactor.sanitizeUrlForLog(endpointUri.toString(), apiKey);
        CompletableFuture<AmbientReactionResult> rawFuture = executePostWithAdaptationAsync(
                endpointUri,
                config,
                ambientTimeoutMs,
                apiKey,
                initialOptions,
                false,
                false,
                false,
                false,
                requestBytes,
                CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES,
                opts -> CloudPromptAssembler.buildAmbientReactionPayload(config, request, opts),
                null,
                token,
                (bodyText, retryCount, usedOptions) -> {
                    AmbientReactionResult parsed = CloudReplyParser.parseAmbientReactionResponse(
                            bodyText, request.companionId(), apiKey, List.of(request.targetDisplayName()));
                    applyRetryUsage(parsed.usage(), retryCount);
                    return parsed;
                });

        CompletableFuture<AmbientReactionResult> ambientFuture = new CompletableFuture<>();
        ambientFuture.whenComplete((ignored, err) -> {
            if (ambientFuture.isCancelled()) {
                rawFuture.cancel(true);
            }
        });
        rawFuture.whenComplete((result, err) -> {
            if (err != null) {
                Throwable cause = unwrap(err);
                if (!(cause instanceof CancellationException)) {
                    LOGGER.debug("Cloud ambient reaction failed for {}: {}",
                            safeEndpoint, SecretRedactor.redactThrowable(cause, apiKey));
                }
                ambientFuture.complete(AmbientReactionResult.error());
                return;
            }
            if (token.isCancelled() || result == null) {
                ambientFuture.complete(AmbientReactionResult.error());
                return;
            }
            ambientFuture.complete(result);
        });
        return ambientFuture;
    }

    /**
     * Explicit user-triggered connectivity probe (never invoked automatically on startup or screen open).
     * Reuses stored session credentials ONLY if already bound to {@code candidateConfig.baseUrl()}.
     */
    public CompletableFuture<CloudConnectionTestResult> testConnectionAsync(
            CloudProviderConfig candidateConfig, String candidateApiKeyOrNull) {
        long startNanos = System.nanoTime();
        if (candidateConfig == null) {
            return CompletableFuture.completedFuture(
                    CloudConnectionTestResult.failure(CloudErrorCategory.INVALID_CONFIGURATION, null, 0L));
        }
        Optional<String> validationError = candidateConfig.validateForLiveCall();
        if (validationError.isPresent()) {
            return CompletableFuture.completedFuture(CloudConnectionTestResult.failure(
                    CloudErrorCategory.INVALID_CONFIGURATION,
                    SecretRedactor.redact(validationError.get()),
                    0L));
        }

        String candidateKey = candidateApiKeyOrNull == null ? "" : candidateApiKeyOrNull.trim();
        String effectiveKey;
        if (!candidateKey.isEmpty()) {
            effectiveKey = candidateKey;
        } else {
            Optional<String> stored = credentialStore.resolveApiKeyFor(candidateConfig.baseUrl());
            if (stored.isEmpty() || stored.get().isBlank()) {
                return CompletableFuture.completedFuture(
                        CloudConnectionTestResult.failure(CloudErrorCategory.MISSING_CREDENTIALS, null, 0L));
            }
            effectiveKey = stored.get().trim();
        }

        if (containsControlChars(effectiveKey)) {
            return CompletableFuture.completedFuture(CloudConnectionTestResult.failure(
                    CloudErrorCategory.INVALID_CONFIGURATION,
                    "API Key 包含非法控制字符，请重新输入。",
                    0L));
        }

        URI endpointUri;
        try {
            endpointUri = buildChatCompletionsUri(candidateConfig);
        } catch (IllegalArgumentException ex) {
            return CompletableFuture.completedFuture(CloudConnectionTestResult.failure(
                    CloudErrorCategory.INVALID_CONFIGURATION,
                    "云端接口地址格式无效，请检查 Base URL。",
                    0L));
        }

        CloudPromptAssembler.RequestProtocolOptions initialOptions =
                resolveProtocolOptions(candidateConfig, "none", false);
        JsonObject probePayload = CloudPromptAssembler.buildConnectionProbePayload(candidateConfig, initialOptions);
        byte[] requestBytes = ProtocolConstants.GSON.toJson(probePayload).getBytes(StandardCharsets.UTF_8);
        if (requestBytes.length > MAX_REQUEST_BYTES) {
            return CompletableFuture.completedFuture(CloudConnectionTestResult.failure(
                    CloudErrorCategory.REQUEST_TOO_LARGE, null, 0L));
        }

        CompletableFuture<CloudReplyParser.ParsedCompletion> rawFuture = executePostWithAdaptationAsync(
                endpointUri,
                candidateConfig,
                candidateConfig.timeoutMs(),
                effectiveKey,
                initialOptions,
                false,
                false,
                false,
                false,
                requestBytes,
                MAX_REQUEST_BYTES,
                opts -> CloudPromptAssembler.buildConnectionProbePayload(candidateConfig, opts),
                null,
                CancellationToken.NONE,
                (bodyText, retryCount, usedOptions) -> {
                    CloudReplyParser.ParsedCompletion parsed = CloudReplyParser.parseCompletionResponse(
                            bodyText, candidateConfig.modelId(), effectiveKey);
                    applyRetryUsage(parsed.usage, retryCount);
                    return parsed;
                });
        CompletableFuture<CloudConnectionTestResult> testFuture = rawFuture.handle((parsed, err) -> {
            long latencyMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos));
            if (err != null) {
                Throwable cause = unwrap(err);
                if (cause instanceof NativeTurnException nte) {
                    CloudErrorCategory category = CloudErrorCategory.fromErrorCode(nte.errorCode());
                    String safeMessage = SecretRedactor.redact(nte.userMessage(), effectiveKey);
                    return CloudConnectionTestResult.failure(category, safeMessage, latencyMs);
                }
                if (cause instanceof CancellationException) {
                    return CloudConnectionTestResult.failure(CloudErrorCategory.CANCELLED, null, latencyMs);
                }
                NativeTurnException mapped = classifyTransportException(cause, effectiveKey);
                CloudErrorCategory category = CloudErrorCategory.fromErrorCode(mapped.errorCode());
                return CloudConnectionTestResult.failure(
                        category,
                        SecretRedactor.redact(mapped.userMessage(), effectiveKey),
                        latencyMs);
            }
            String resolvedModel = sanitizeSingleLine(
                    SecretRedactor.redact(parsed.resolvedModel, effectiveKey), 128);
            String displayModel = resolvedModel.isEmpty() ? candidateConfig.modelId() : resolvedModel;
            String okMessage = "连接测试成功（模型：" + displayModel + "，延迟 " + latencyMs + " ms）。";
            return CloudConnectionTestResult.ok(okMessage, latencyMs, displayModel, parsed.usage);
        });
        testFuture.whenComplete((ignored, err) -> {
            if (testFuture.isCancelled()) {
                rawFuture.cancel(true);
            }
        });
        return testFuture;
    }

    int capabilityCacheSize() {
        return capabilityCache.size();
    }

    int responsesOutputCacheSize() {
        return responsesOutputCache.size();
    }

    void clearResponsesOutputCache() {
        synchronized (responsesOutputCache) {
            responsesCacheGeneration++;
            responsesOutputCache.clear();
        }
    }

    void clearCapabilityCache() {
        capabilityCache.clear();
    }

    private static byte[] createCacheSalt() {
        byte[] salt = new byte[32];
        new SecureRandom().nextBytes(salt);
        return salt;
    }

    private static Map<String, JsonArray> createResponsesOutputCache() {
        return Collections.synchronizedMap(new LinkedHashMap<String, JsonArray>(16, 0.75f, true) {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, JsonArray> eldest) {
                return size() > OpenAiResponsesCodec.MAX_CACHED_OUTPUT_ROUNDS;
            }
        });
    }

    private static Map<String, EndpointCapability> createCapabilityCache() {
        return Collections.synchronizedMap(new LinkedHashMap<String, EndpointCapability>(32, 0.75f, true) {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, EndpointCapability> eldest) {
                return size() > MAX_CAPABILITY_CACHE_ENTRIES;
            }
        });
    }

    private static String capabilityCacheKey(CloudProviderConfig config) {
        return config.endpointBindingKey() + "|" + config.modelId();
    }

    private CloudPromptAssembler.RequestProtocolOptions resolveProtocolOptions(
            CloudProviderConfig config, String targetEffort, boolean fallbackNoneToLow) {
        return resolveProtocolOptions(
                config, capabilityCache.get(capabilityCacheKey(config)), targetEffort, fallbackNoneToLow, false, false);
    }

    private static CloudPromptAssembler.RequestProtocolOptions resolveProtocolOptions(
            CloudProviderConfig config,
            EndpointCapability cached,
            String targetEffort,
            boolean fallbackNoneToLow,
            boolean willSendTools,
            boolean allowResponsesApi) {
        CloudPromptAssembler.RequestProtocolOptions defaults =
                CloudPromptAssembler.defaultProtocolOptions(config, targetEffort);
        if (cached == null) {
            return defaults;
        }
        boolean useMaxCompletion = cached.useMaxCompletionTokens() != null
                ? cached.useMaxCompletionTokens()
                : defaults.useMaxCompletionTokens();
        boolean useNativeTools = cached.nativeToolsSupported() != null
                ? cached.nativeToolsSupported()
                : defaults.useNativeTools();
        boolean useResponsesApi = allowResponsesApi && Boolean.TRUE.equals(cached.useResponsesApi());
        String effort = defaults.reasoningEffortOrNull();
        if (!useResponsesApi
                && willSendTools
                && useNativeTools
                && cached.toolsRequireReasoningNone()
                && !cached.omittedReasoningEfforts().contains("none")) {
            effort = "none";
        } else if (effort != null) {
            String normalized = effort.trim().toLowerCase(Locale.ROOT);
            if (cached.omittedReasoningEfforts().contains(normalized)) {
                effort = fallbackReasoningEffort(normalized, fallbackNoneToLow, cached.omittedReasoningEfforts());
            }
        }
        return new CloudPromptAssembler.RequestProtocolOptions(
                useMaxCompletion, effort, useNativeTools, useResponsesApi);
    }

    private EndpointCapability capabilityFor(CloudProviderConfig config) {
        EndpointCapability cached = capabilityCache.get(capabilityCacheKey(config));
        return cached == null ? EndpointCapability.EMPTY : cached;
    }

    private static String fallbackReasoningEffort(
            String rejectedEffort, boolean fallbackNoneToLow, Set<String> omittedEfforts) {
        if (fallbackNoneToLow
                && "none".equals(rejectedEffort)
                && (omittedEfforts == null || !omittedEfforts.contains("low"))) {
            return "low";
        }
        return null;
    }

    private void recordCapabilityAdaptation(CloudProviderConfig config, ProtocolAdaptation adaptation) {
        if (adaptation.useMaxCompletionTokensOverride() == null
                && adaptation.omittedReasoningEffort() == null
                && adaptation.nativeToolsSupportedOverride() == null
                && adaptation.useResponsesApiOverride() == null
                && adaptation.toolsRequireReasoningNoneOverride() == null) {
            return;
        }
        String key = capabilityCacheKey(config);
        synchronized (capabilityCache) {
            EndpointCapability existing = capabilityCache.get(key);
            if (existing == null) {
                existing = EndpointCapability.EMPTY;
            }
            Boolean nextUseMaxCompletion = adaptation.useMaxCompletionTokensOverride() != null
                    ? adaptation.useMaxCompletionTokensOverride()
                    : existing.useMaxCompletionTokens();
            Set<String> nextOmitted = existing.omittedReasoningEfforts();
            if (adaptation.omittedReasoningEffort() != null) {
                Set<String> merged = new LinkedHashSet<>(nextOmitted);
                merged.add(adaptation.omittedReasoningEffort());
                nextOmitted = merged;
            }
            Boolean nextNativeTools = adaptation.nativeToolsSupportedOverride() != null
                    ? adaptation.nativeToolsSupportedOverride()
                    : existing.nativeToolsSupported();
            Boolean nextUseResponses = adaptation.useResponsesApiOverride() != null
                    ? adaptation.useResponsesApiOverride()
                    : existing.useResponsesApi();
            boolean nextToolsRequireNone = adaptation.toolsRequireReasoningNoneOverride() != null
                    ? adaptation.toolsRequireReasoningNoneOverride()
                    : existing.toolsRequireReasoningNone();
            boolean nextResponsesFallbackNone = existing.responsesFallbackToReasoningNone()
                    || adaptation.fallbackToReasoningNoneOnResponsesFailure();
            capabilityCache.put(key, new EndpointCapability(
                    nextUseMaxCompletion,
                    nextOmitted,
                    nextNativeTools,
                    nextUseResponses,
                    nextToolsRequireNone,
                    nextResponsesFallbackNone));
        }
    }

    private static ParsedHttpError parseHttpError(String bodyText) {
        if (bodyText == null || bodyText.isBlank()) {
            return ParsedHttpError.EMPTY;
        }
        try {
            JsonElement parsed = JsonParser.parseString(bodyText);
            if (parsed == null || !parsed.isJsonObject()) {
                return ParsedHttpError.EMPTY;
            }
            JsonObject obj = parsed.getAsJsonObject();
            JsonElement errEl = obj.get("error");
            if (errEl != null && errEl.isJsonObject()) {
                JsonObject errObj = errEl.getAsJsonObject();
                return new ParsedHttpError(
                        readLowerString(errObj.get("param")),
                        readLowerString(errObj.get("code")),
                        readLowerString(errObj.get("message")));
            }
            String topMsg = readLowerString(obj.get("message"));
            String msg = !topMsg.isEmpty() ? topMsg : readLowerString(errEl);
            return new ParsedHttpError("", "", msg);
        } catch (RuntimeException ex) {
            return ParsedHttpError.EMPTY;
        }
    }

    private static boolean hasUnsupportedSignal(String msg, String code) {
        return msg.contains("unsupported")
                || msg.contains("not supported")
                || msg.contains("unknown")
                || msg.contains("unrecognized")
                || msg.contains("extra inputs")
                || code.contains("unsupported");
    }

    private static boolean isValueOrRangeError(ParsedHttpError error) {
        String code = error.code();
        String msg = error.msg();
        return code.equals("unsupported_value")
                || code.contains("above_max")
                || code.contains("below_min")
                || code.contains("invalid_value")
                || code.contains("out_of_range")
                || msg.contains("unsupported value")
                || msg.contains("invalid value");
    }

    private static String stripTrailingAllowedList(String lowerMsg) {
        if (lowerMsg.isEmpty() || (!lowerMsg.contains("allowed") && !lowerMsg.contains("supported"))) {
            return lowerMsg;
        }
        Matcher matcher = ALLOWED_LIST_PATTERN.matcher(lowerMsg);
        while (matcher.find()) {
            String prefix = lowerMsg.substring(0, matcher.start()).trim();
            if (prefix.equals("not")
                    || (prefix.endsWith("not")
                            && !Character.isLetterOrDigit(prefix.charAt(prefix.length() - 4))
                            && prefix.charAt(prefix.length() - 4) != '_')) {
                continue;
            }
            return prefix;
        }
        return lowerMsg;
    }

    private static ProtocolAdaptation detectProtocolAdaptation(
            String bodyText,
            CloudPromptAssembler.RequestProtocolOptions sentOptions,
            boolean sentTools,
            boolean sentToolChoiceNone,
            boolean fallbackNoneToLow,
            boolean allowResponsesApi,
            EndpointCapability cached) {
        if (bodyText == null || bodyText.isBlank() || sentOptions == null) {
            return null;
        }
        return detectProtocolAdaptation(
                parseHttpError(bodyText),
                sentOptions,
                sentTools,
                sentToolChoiceNone,
                fallbackNoneToLow,
                allowResponsesApi,
                cached);
    }

    private static ProtocolAdaptation detectProtocolAdaptation(
            ParsedHttpError error,
            CloudPromptAssembler.RequestProtocolOptions sentOptions,
            boolean sentTools,
            boolean sentToolChoiceNone,
            boolean fallbackNoneToLow,
            boolean allowResponsesApi,
            EndpointCapability cached) {
        if (error == null || sentOptions == null) {
            return null;
        }
        EndpointCapability cap = cached == null ? EndpointCapability.EMPTY : cached;
        Set<String> omittedEfforts = cap.omittedReasoningEfforts();
        String param = error.param();
        String code = error.code();
        String msg = error.msg();
        if (param.isEmpty() && code.isEmpty() && msg.isEmpty()) {
            return null;
        }

        boolean isValueOrRangeError = isValueOrRangeError(error);
        boolean hasUnsupportedSignal = hasUnsupportedSignal(msg, code);

        String maxTokens = CloudPromptAssembler.PARAM_MAX_TOKENS;
        String maxCompletionTokens = CloudPromptAssembler.PARAM_MAX_COMPLETION_TOKENS;
        String reasoningParam = CloudPromptAssembler.PARAM_REASONING_EFFORT;
        String effort = sentOptions.reasoningEffortOrNull();
        boolean useNativeTools = sentOptions.useNativeTools();

        if (sentOptions.useResponsesApi()) {
            return detectResponsesAdaptation(
                    param, code, msg, isValueOrRangeError, sentOptions, sentTools, sentToolChoiceNone,
                    fallbackNoneToLow, cap);
        }

        // OpenAI rejects combining function tools with non-"none" (or omitted default) reasoning_effort
        // on /v1/chat/completions; check before param-specific branches so we never retry by omitting it.
        String primaryMsg = stripTrailingAllowedList(msg);
        boolean hasPrimaryUnsupported = hasUnsupportedSignal(primaryMsg, code);
        boolean offersReasoningNone = offersReasoningEffortNone(msg);
        boolean suggestsResponses = msg.contains("v1/responses");
        boolean canUseResponses = allowResponsesApi && !Boolean.FALSE.equals(cap.useResponsesApi());
        if (isToolsWithReasoningConflict(primaryMsg, hasPrimaryUnsupported,
                offersReasoningNone, suggestsResponses, sentTools, useNativeTools)) {
            boolean canUseNone = offersReasoningNone
                    && !omittedEfforts.contains("none")
                    && !"none".equalsIgnoreCase(effort);
            if (canUseResponses && suggestsResponses) {
                return new ProtocolAdaptation(
                        new CloudPromptAssembler.RequestProtocolOptions(
                                sentOptions.useMaxCompletionTokens(), effort, true, true),
                        null, null, null, Boolean.TRUE, null, canUseNone);
            }
            if (canUseNone) {
                return new ProtocolAdaptation(
                        new CloudPromptAssembler.RequestProtocolOptions(
                                sentOptions.useMaxCompletionTokens(), "none", true, false),
                        null, null, null, null, Boolean.TRUE, false);
            }
            return new ProtocolAdaptation(
                    new CloudPromptAssembler.RequestProtocolOptions(
                            sentOptions.useMaxCompletionTokens(), effort, false, false),
                    null, null, Boolean.FALSE);
        }
        // shortcut: tool-free Responses-only models are not routed here, add when testConnectionAsync and ambient also support /responses.

        if (!param.isEmpty()) {
            if (!sentOptions.useMaxCompletionTokens() && param.equals(maxTokens)) {
                if (!isValueOrRangeError && ((msg.isEmpty() && code.isEmpty()) || hasUnsupportedSignal)) {
                    return new ProtocolAdaptation(
                            new CloudPromptAssembler.RequestProtocolOptions(true, effort, useNativeTools),
                            Boolean.TRUE,
                            null,
                            null);
                }
                return null;
            }
            if (sentOptions.useMaxCompletionTokens() && param.equals(maxCompletionTokens)) {
                if (!isValueOrRangeError && ((msg.isEmpty() && code.isEmpty()) || hasUnsupportedSignal)) {
                    return new ProtocolAdaptation(
                            new CloudPromptAssembler.RequestProtocolOptions(false, effort, useNativeTools),
                            Boolean.FALSE,
                            null,
                            null);
                }
                return null;
            }
            if (effort != null && param.equals(reasoningParam)) {
                String normalizedEffort = effort.trim().toLowerCase(Locale.ROOT);
                String nextEffort = fallbackReasoningEffort(normalizedEffort, fallbackNoneToLow, omittedEfforts);
                return new ProtocolAdaptation(
                        new CloudPromptAssembler.RequestProtocolOptions(
                                sentOptions.useMaxCompletionTokens(), nextEffort, useNativeTools),
                        null,
                        normalizedEffort,
                        null);
            }
            if (sentTools && useNativeTools && isToolsParam(param)) {
                boolean ephemeralToolChoiceNone = sentToolChoiceNone
                        && param.equals(CloudPromptAssembler.PARAM_TOOL_CHOICE)
                        && (isValueOrRangeError || msg.contains("not one of"));
                return new ProtocolAdaptation(
                        new CloudPromptAssembler.RequestProtocolOptions(
                                sentOptions.useMaxCompletionTokens(), effort, false),
                        null,
                        null,
                        ephemeralToolChoiceNone ? null : Boolean.FALSE);
            }
            return null;
        }

        if (effort != null
                && primaryMsg.contains(reasoningParam)
                && (hasPrimaryUnsupported
                        || primaryMsg.contains("invalid")
                        || code.contains("invalid")
                        || primaryMsg.contains("not one of"))) {
            String normalizedEffort = effort.trim().toLowerCase(Locale.ROOT);
            String nextEffort = fallbackReasoningEffort(normalizedEffort, fallbackNoneToLow, omittedEfforts);
            return new ProtocolAdaptation(
                    new CloudPromptAssembler.RequestProtocolOptions(
                            sentOptions.useMaxCompletionTokens(), nextEffort, useNativeTools),
                    null,
                    normalizedEffort,
                    null);
        }

        if (!isValueOrRangeError && hasPrimaryUnsupported) {
            if (!sentOptions.useMaxCompletionTokens()) {
                if (primaryMsg.contains(maxTokens) && primaryMsg.contains(maxCompletionTokens)) {
                    return new ProtocolAdaptation(
                            new CloudPromptAssembler.RequestProtocolOptions(true, effort, useNativeTools),
                            Boolean.TRUE,
                            null,
                            null);
                }
            } else if (primaryMsg.contains(maxCompletionTokens)) {
                return new ProtocolAdaptation(
                        new CloudPromptAssembler.RequestProtocolOptions(false, effort, useNativeTools),
                        Boolean.FALSE,
                        null,
                        null);
            }
        }

        if (sentTools && useNativeTools && isNativeToolsUnsupportedMessage(primaryMsg, hasPrimaryUnsupported)) {
            boolean ephemeralToolChoiceNone = sentToolChoiceNone
                    && primaryMsg.contains(CloudPromptAssembler.PARAM_TOOL_CHOICE)
                    && (isValueOrRangeError || primaryMsg.contains("not one of"));
            return new ProtocolAdaptation(
                    new CloudPromptAssembler.RequestProtocolOptions(
                            sentOptions.useMaxCompletionTokens(), effort, false),
                    null,
                    null,
                    ephemeralToolChoiceNone ? null : Boolean.FALSE);
        }
        return null;
    }

    private static ProtocolAdaptation detectResponsesAdaptation(
            String param,
            String code,
            String msg,
            boolean isValueOrRangeError,
            CloudPromptAssembler.RequestProtocolOptions sentOptions,
            boolean sentTools,
            boolean sentToolChoiceNone,
            boolean fallbackNoneToLow,
            EndpointCapability cap) {
        String effort = sentOptions.reasoningEffortOrNull();
        boolean useNativeTools = sentOptions.useNativeTools();
        Set<String> omittedEfforts = cap.omittedReasoningEfforts();
        String primaryMsg = stripTrailingAllowedList(msg);
        boolean hasPrimaryUnsupported = hasUnsupportedSignal(primaryMsg, code);
        boolean isReasoningMsg = param.isEmpty()
                && (primaryMsg.contains("reasoning.effort")
                        || primaryMsg.contains(CloudPromptAssembler.PARAM_REASONING_EFFORT))
                && (hasPrimaryUnsupported
                        || primaryMsg.contains("invalid")
                        || code.contains("invalid")
                        || primaryMsg.contains("not one of"));
        if (effort != null && (isReasoningParam(param) || isReasoningMsg)) {
            String normalized = effort.trim().toLowerCase(Locale.ROOT);
            String nextEffort = fallbackReasoningEffort(normalized, fallbackNoneToLow, omittedEfforts);
            return new ProtocolAdaptation(
                    new CloudPromptAssembler.RequestProtocolOptions(
                            sentOptions.useMaxCompletionTokens(), nextEffort, useNativeTools, true),
                    null, normalized, null);
        }
        if (isAcceptedMaxOutputTokensError(param, primaryMsg, isValueOrRangeError, hasPrimaryUnsupported)) {
            return null;
        }
        if (sentTools && useNativeTools && sentToolChoiceNone
                && (param.equals(CloudPromptAssembler.PARAM_TOOL_CHOICE)
                        || (param.isEmpty() && primaryMsg.contains(CloudPromptAssembler.PARAM_TOOL_CHOICE)))
                && (isValueOrRangeError || primaryMsg.contains("not one of"))) {
            return new ProtocolAdaptation(
                    new CloudPromptAssembler.RequestProtocolOptions(
                            sentOptions.useMaxCompletionTokens(), effort, false, true),
                    null, null, null);
        }
        if (sentTools && useNativeTools
                && !PROMPT_OR_CONTEXT_ERROR_CODES.contains(code)
                && cap.responsesFallbackToReasoningNone()
                && !omittedEfforts.contains("none")) {
            return new ProtocolAdaptation(
                    new CloudPromptAssembler.RequestProtocolOptions(
                            sentOptions.useMaxCompletionTokens(), "none", true, false),
                    null, null, null, Boolean.FALSE, Boolean.TRUE, false);
        }
        return null;
    }

    private static boolean isToolsWithReasoningConflict(
            String msg,
            boolean hasUnsupportedSignal,
            boolean offersReasoningNone,
            boolean suggestsResponses,
            boolean sentTools,
            boolean useNativeTools) {
        if (!sentTools || !useNativeTools || msg.isEmpty()) {
            return false;
        }
        boolean mentionsReasoning = msg.contains(CloudPromptAssembler.PARAM_REASONING_EFFORT)
                || msg.contains("reasoning.effort");
        boolean mentionsTools = msg.contains("function tool")
                || msg.contains(CloudPromptAssembler.PARAM_TOOL_CHOICE)
                || TOOLS_WORD_PATTERN.matcher(msg).find();
        return mentionsReasoning && mentionsTools
                && (hasUnsupportedSignal || offersReasoningNone || suggestsResponses);
    }

    private static boolean offersReasoningEffortNone(String msg) {
        return msg.contains("reasoning_effort to 'none'")
                || msg.contains("reasoning_effort to \"none\"")
                || msg.contains("reasoning_effort to none")
                || msg.contains("reasoning_effort='none'")
                || msg.contains("reasoning_effort=\"none\"");
    }

    private static boolean isReasoningParam(String param) {
        return param.equals("reasoning.effort")
                || param.equals("reasoning")
                || param.equals(CloudPromptAssembler.PARAM_REASONING_EFFORT);
    }

    private static boolean isAcceptedMaxOutputTokensError(
            String param, String primaryMsg, boolean isValueOrRangeError, boolean hasPrimaryUnsupported) {
        if (param.equals("max_output_tokens")) {
            return isValueOrRangeError || !hasPrimaryUnsupported;
        }
        return param.isEmpty() && isValueOrRangeError && primaryMsg.contains("max_output_tokens");
    }

    private static boolean isToolsParam(String param) {
        return param.equals(CloudPromptAssembler.PARAM_TOOLS)
                || param.equals(CloudPromptAssembler.PARAM_TOOL_CHOICE)
                || param.startsWith("tools[")
                || param.startsWith("tools.");
    }

    private static boolean isNativeToolsUnsupportedMessage(String primaryMsg, boolean hasPrimaryUnsupported) {
        if (primaryMsg.contains("does not support tool")
                || primaryMsg.contains("doesn't support tool")
                || primaryMsg.contains("do not support tool")
                || primaryMsg.contains("not support tool")
                || primaryMsg.contains("does not support function")
                || primaryMsg.contains("doesn't support function")) {
            return true;
        }
        if (!hasPrimaryUnsupported) {
            return false;
        }
        return primaryMsg.contains(CloudPromptAssembler.PARAM_TOOL_CHOICE)
                || primaryMsg.contains("function call")
                || primaryMsg.contains("function_call")
                || primaryMsg.contains("tool use")
                || primaryMsg.contains("tool calling")
                || TOOLS_WORD_PATTERN.matcher(primaryMsg).find();
    }

    private static String readLowerString(JsonElement el) {
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            return "";
        }
        return el.getAsString().trim().toLowerCase(Locale.ROOT);
    }

    private static void applyRetryUsage(AriaProtocolModels.UsageStats usage, int retryCount) {
        if (usage != null && retryCount > 0) {
            usage.retryCount = retryCount;
            usage.inferenceRequests = 1;
        }
    }

    private static NativeTurnException requestTooLargeException(int actualBytes, int maxBytes) {
        return CloudErrorCategory.REQUEST_TOO_LARGE.toException(
                "本次请求大小（" + actualBytes + " 字节）超过安全上限（" + maxBytes + " 字节），已拦截。",
                null);
    }

    private static int remainingTimeoutMs(long startNanos, int timeoutMs) {
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(Math.max(0L, System.nanoTime() - startNanos));
        long remaining = (long) timeoutMs - elapsedMs;
        if (remaining <= 0L) {
            return 0;
        }
        return (int) Math.min(timeoutMs, remaining);
    }

    @FunctionalInterface
    private interface ResponseBodyParser<T> {
        T parse(String bodyText);
    }

    @FunctionalInterface
    private interface AttemptResponseParser<T> {
        T parse(String bodyText, int retryCount, CloudPromptAssembler.RequestProtocolOptions usedOptions);
    }

    private <T> CompletableFuture<T> executePostWithAdaptationAsync(
            URI endpointUri,
            CloudProviderConfig config,
            int timeoutMs,
            String apiKey,
            CloudPromptAssembler.RequestProtocolOptions initialOptions,
            boolean initialSentTools,
            boolean initialSentToolChoiceNone,
            boolean fallbackNoneToLow,
            boolean allowResponsesApi,
            byte[] initialRequestBytes,
            int maxRequestBytes,
            Function<CloudPromptAssembler.RequestProtocolOptions, JsonObject> payloadBuilder,
            Consumer<String> trace,
            CancellationToken token,
            AttemptResponseParser<T> responseParser) {
        if (shutdown.get()) {
            return CompletableFuture.failedFuture(CloudErrorCategory.CANCELLED.toException(
                    "云端推理客户端已关闭。", null));
        }
        if (token.isCancelled()) {
            return cancelledFuture();
        }

        long startNanos = System.nanoTime();
        String safeEndpoint = SecretRedactor.sanitizeUrlForLog(endpointUri.toString(), apiKey);
        CompletableFuture<T> outerFuture = new CompletableFuture<>();
        AtomicReference<CompletableFuture<HttpAttemptOutcome<T>>> activeAttemptRef = new AtomicReference<>(null);

        Runnable cancelActive = () -> {
            CompletableFuture<HttpAttemptOutcome<T>> active = activeAttemptRef.get();
            if (active != null) {
                active.cancel(true);
            }
        };
        token.onCancel(() -> {
            cancelActive.run();
            outerFuture.cancel(false);
        });
        outerFuture.whenComplete((ignored, err) -> {
            if (outerFuture.isCancelled()) {
                cancelActive.run();
            }
        });

        CompletableFuture<HttpAttemptOutcome<T>> firstAttempt = executePostAttemptAsync(
                endpointUri,
                timeoutMs,
                apiKey,
                initialRequestBytes,
                initialOptions.useResponsesApi(),
                trace,
                token,
                bodyText -> responseParser.parse(bodyText, 0, initialOptions));
        activeAttemptRef.set(firstAttempt);
        if (outerFuture.isCancelled() || token.isCancelled()) {
            firstAttempt.cancel(true);
            outerFuture.cancel(false);
            return outerFuture;
        }

        firstAttempt.whenComplete((outcome, err) -> {
            if (err != null) {
                Throwable cause = unwrap(err);
                if (firstAttempt.isCancelled() || token.isCancelled() || cause instanceof CancellationException) {
                    outerFuture.cancel(false);
                } else {
                    outerFuture.completeExceptionally(cause);
                }
                return;
            }
            if (outerFuture.isCancelled() || token.isCancelled()) {
                outerFuture.cancel(false);
                return;
            }
            if (!outcome.badRequest()) {
                outerFuture.complete(outcome.value());
                return;
            }

            try {
                String badRequestBody = outcome.badRequestBody();
                if (outcome.httpStatus() != 400) {
                    EndpointCapability cap = capabilityFor(config);
                    if (!shutdown.get() && cap.responsesFallbackToReasoningNone()) {
                        recordResponsesProbeFailure(
                                config,
                                initialOptions,
                                !cap.omittedReasoningEfforts().contains("none"),
                                outcome.httpStatus(),
                                badRequestBody,
                                apiKey,
                                safeEndpoint);
                    }
                    failWithHttpStatus(outerFuture, outcome.httpStatus(), badRequestBody, apiKey, safeEndpoint);
                    return;
                }
                int remainingMs = remainingTimeoutMs(startNanos, timeoutMs);
                ProtocolAdaptation adaptation = (!shutdown.get() && remainingMs > 0)
                        ? detectProtocolAdaptation(
                                badRequestBody,
                                initialOptions,
                                initialSentTools,
                                initialSentToolChoiceNone,
                                fallbackNoneToLow,
                                allowResponsesApi,
                                capabilityFor(config))
                        : null;
                if (adaptation == null) {
                    failWithHttp400(outerFuture, badRequestBody, apiKey, safeEndpoint);
                    return;
                }

                JsonObject retryPayload = payloadBuilder.apply(adaptation.nextOptions());
                boolean retrySentTools = retryPayload.has(CloudPromptAssembler.PARAM_TOOLS);
                boolean retrySentToolChoiceNone = retrySentTools
                        && "none".equals(readLowerString(retryPayload.get(CloudPromptAssembler.PARAM_TOOL_CHOICE)));
                byte[] retryBytes = CloudPromptAssembler.CONTEXT_GSON.toJson(retryPayload)
                        .getBytes(StandardCharsets.UTF_8);
                if (retryBytes.length > maxRequestBytes) {
                    outerFuture.completeExceptionally(requestTooLargeException(retryBytes.length, maxRequestBytes));
                    return;
                }
                if (outerFuture.isCancelled() || token.isCancelled()) {
                    outerFuture.cancel(false);
                    return;
                }
                remainingMs = remainingTimeoutMs(startNanos, timeoutMs);
                if (shutdown.get() || remainingMs <= 0) {
                    failWithHttp400(outerFuture, badRequestBody, apiKey, safeEndpoint);
                    return;
                }

                URI retryUri = buildEndpointUri(config, adaptation.nextOptions());
                String safeRetryEndpoint = SecretRedactor.sanitizeUrlForLog(retryUri.toString(), apiKey);
                boolean switchedToResponses = !initialOptions.useResponsesApi()
                        && adaptation.nextOptions().useResponsesApi();
                boolean downgradedFromResponses = initialOptions.useResponsesApi()
                        && !adaptation.nextOptions().useResponsesApi();
                if (downgradedFromResponses) {
                    LOGGER.warn(
                            "Cloud /responses returned HTTP 400 for {}; retrying once on /chat/completions "
                                    + "with reasoning_effort=none: {}",
                            safeEndpoint,
                            extractRedactedErrorDetail(badRequestBody, apiKey));
                } else {
                    LOGGER.debug(
                            "Retrying cloud request once for {} after HTTP 400 parameter mismatch "
                                    + "(useMaxCompletionTokens={}, reasoningEffort={}, useNativeTools={}, useResponsesApi={})",
                            safeRetryEndpoint,
                            adaptation.nextOptions().useMaxCompletionTokens(),
                            adaptation.nextOptions().reasoningEffortOrNull() == null
                                    ? "omitted"
                                    : adaptation.nextOptions().reasoningEffortOrNull(),
                            adaptation.nextOptions().useNativeTools(),
                            adaptation.nextOptions().useResponsesApi());
                }

                // Capture a second HTTP 400 (or 404/405 when probing /responses) only to decide caching and which error to surface; never retry a 3rd time.
                CompletableFuture<HttpAttemptOutcome<T>> secondAttempt = executePostAttemptAsync(
                        retryUri,
                        remainingMs,
                        apiKey,
                        retryBytes,
                        switchedToResponses,
                        trace,
                        token,
                        bodyText -> responseParser.parse(bodyText, 1, adaptation.nextOptions()));
                activeAttemptRef.set(secondAttempt);
                if (outerFuture.isCancelled() || token.isCancelled()) {
                    secondAttempt.cancel(true);
                    outerFuture.cancel(false);
                    return;
                }
                secondAttempt.whenComplete((retryOutcome, retryErr) -> {
                    if (retryErr != null) {
                        Throwable cause = unwrap(retryErr);
                        if (outerFuture.isCancelled()
                                || secondAttempt.isCancelled()
                                || token.isCancelled()
                                || cause instanceof CancellationException) {
                            outerFuture.cancel(false);
                        } else {
                            if (CloudReplyParser.isFinishReasonLengthError(cause)) {
                                // HTTP 200 truncated at output limit still proves the adapted wire protocol was accepted.
                                recordCapabilityAdaptation(config, adaptation);
                            }
                            outerFuture.completeExceptionally(cause);
                        }
                        return;
                    }
                    if (outerFuture.isCancelled() || token.isCancelled()) {
                        outerFuture.cancel(false);
                        return;
                    }
                    try {
                        if (!retryOutcome.badRequest()) {
                            recordCapabilityAdaptation(config, adaptation);
                            if (switchedToResponses) {
                                LOGGER.info("Switched cloud endpoint {} (model={}) to /responses",
                                        safeRetryEndpoint, sanitizeSingleLine(config.modelId(), 64));
                            }
                            outerFuture.complete(retryOutcome.value());
                            return;
                        }
                        if (retryOutcome.httpStatus() != 400) {
                            recordResponsesProbeFailure(
                                    config,
                                    adaptation.nextOptions(),
                                    adaptation.fallbackToReasoningNoneOnResponsesFailure(),
                                    retryOutcome.httpStatus(),
                                    retryOutcome.badRequestBody(),
                                    apiKey,
                                    safeRetryEndpoint);
                            failWithHttpStatus(outerFuture, retryOutcome.httpStatus(),
                                    retryOutcome.badRequestBody(), apiKey, safeRetryEndpoint);
                            return;
                        }
                        handleRetryBadRequest(
                                outerFuture,
                                config,
                                initialOptions,
                                adaptation,
                                retrySentTools,
                                retrySentToolChoiceNone,
                                fallbackNoneToLow,
                                allowResponsesApi,
                                badRequestBody,
                                retryOutcome.badRequestBody(),
                                apiKey,
                                safeRetryEndpoint);
                    } catch (Throwable ex) {
                        if (outerFuture.isCancelled() || token.isCancelled()) {
                            outerFuture.cancel(false);
                        } else {
                            outerFuture.completeExceptionally(classifyTransportException(unwrap(ex), apiKey));
                        }
                    }
                });
            } catch (Throwable ex) {
                if (outerFuture.isCancelled() || token.isCancelled()) {
                    outerFuture.cancel(false);
                } else {
                    outerFuture.completeExceptionally(classifyTransportException(unwrap(ex), apiKey));
                }
            }
        });
        return outerFuture;
    }

    private void handleRetryBadRequest(
            CompletableFuture<?> outerFuture,
            CloudProviderConfig config,
            CloudPromptAssembler.RequestProtocolOptions initialOptions,
            ProtocolAdaptation adaptation,
            boolean retrySentTools,
            boolean retrySentToolChoiceNone,
            boolean fallbackNoneToLow,
            boolean allowResponsesApi,
            String initialBadRequestBody,
            String retryBadBody,
            String apiKey,
            String safeEndpoint) {
        ParsedHttpError retryErr400 = parseHttpError(retryBadBody);
        ProtocolAdaptation secondAdaptation = detectProtocolAdaptation(
                retryErr400,
                adaptation.nextOptions(),
                retrySentTools,
                retrySentToolChoiceNone,
                fallbackNoneToLow,
                allowResponsesApi,
                capabilityFor(config));
        boolean secondDisablesTools = secondAdaptation != null
                && (secondAdaptation.nativeToolsSupportedOverride() != null
                        || (adaptation.nextOptions().useNativeTools()
                                && !secondAdaptation.nextOptions().useNativeTools()));
        if (Boolean.TRUE.equals(adaptation.useResponsesApiOverride())) {
            String retryPrimaryMsg = stripTrailingAllowedList(retryErr400.msg());
            boolean keepResponses = isAcceptedMaxOutputTokensError(
                            retryErr400.param(),
                            retryPrimaryMsg,
                            isValueOrRangeError(retryErr400),
                            hasUnsupportedSignal(retryPrimaryMsg, retryErr400.code()))
                    || (secondAdaptation != null && secondAdaptation.omittedReasoningEffort() != null)
                    || secondDisablesTools;
            if (keepResponses) {
                recordCapabilityAdaptation(config, adaptation);
            } else if (!PROMPT_OR_CONTEXT_ERROR_CODES.contains(retryErr400.code())) {
                recordResponsesProbeFailure(
                        config,
                        adaptation.nextOptions(),
                        adaptation.fallbackToReasoningNoneOnResponsesFailure(),
                        400,
                        retryBadBody,
                        apiKey,
                        safeEndpoint);
            }
            failWithHttp400(outerFuture, retryBadBody, apiKey, safeEndpoint);
            return;
        }

        if (adaptation.useMaxCompletionTokensOverride() != null) {
            String swappedParam = adaptation.nextOptions().useMaxCompletionTokens()
                    ? CloudPromptAssembler.PARAM_MAX_COMPLETION_TOKENS
                    : CloudPromptAssembler.PARAM_MAX_TOKENS;
            String originalParam = initialOptions.useMaxCompletionTokens()
                    ? CloudPromptAssembler.PARAM_MAX_COMPLETION_TOKENS
                    : CloudPromptAssembler.PARAM_MAX_TOKENS;
            if (retryErr400.param().equals(swappedParam) && isValueOrRangeError(retryErr400)) {
                ParsedHttpError initialErr400 = parseHttpError(initialBadRequestBody);
                boolean initialExplicitUnsupported = initialErr400.code().equals("unsupported_parameter")
                        || (initialErr400.param().equals(originalParam)
                                && hasUnsupportedSignal(initialErr400.msg(), initialErr400.code())
                                && !isValueOrRangeError(initialErr400));
                if (initialExplicitUnsupported) {
                    recordCapabilityAdaptation(config, adaptation);
                    failWithHttp400(outerFuture, retryBadBody, apiKey, safeEndpoint);
                    return;
                }
            }
            String retryPrimaryMsg = stripTrailingAllowedList(retryErr400.msg());
            boolean retryHasUnsupported = hasUnsupportedSignal(retryPrimaryMsg, retryErr400.code());
            boolean rejectsSwappedTokenParam =
                    (secondAdaptation != null && secondAdaptation.useMaxCompletionTokensOverride() != null)
                            || retryErr400.param().equals(swappedParam)
                            || retryErr400.param().equals(originalParam)
                            || (retryErr400.param().isEmpty()
                                    && secondAdaptation == null
                                    && retryPrimaryMsg.contains(swappedParam)
                                    && retryHasUnsupported);
            if (rejectsSwappedTokenParam) {
                failWithHttp400(outerFuture, initialBadRequestBody, apiKey, safeEndpoint);
                return;
            }
            boolean failsOnDifferentParam = !retryErr400.param().isEmpty()
                    || (secondAdaptation != null
                            && (secondAdaptation.omittedReasoningEffort() != null
                                    || secondAdaptation.useResponsesApiOverride() != null
                                    || secondAdaptation.toolsRequireReasoningNoneOverride() != null))
                    || secondDisablesTools;
            if (failsOnDifferentParam) {
                recordCapabilityAdaptation(config, adaptation);
            }
            failWithHttp400(outerFuture, retryBadBody, apiKey, safeEndpoint);
            return;
        }

        if (adaptation.omittedReasoningEffort() != null) {
            boolean sameResponsesReasoning = adaptation.nextOptions().useResponsesApi()
                    && isReasoningParam(retryErr400.param());
            boolean failsOnDifferentParam = !sameResponsesReasoning && (
                    (!retryErr400.param().isEmpty() && !isReasoningParam(retryErr400.param()))
                            || (secondAdaptation != null
                                    && (secondAdaptation.useMaxCompletionTokensOverride() != null
                                            || secondAdaptation.useResponsesApiOverride() != null
                                            || secondAdaptation.toolsRequireReasoningNoneOverride() != null))
                            || secondDisablesTools);
            if (failsOnDifferentParam) {
                recordCapabilityAdaptation(config, adaptation);
            }
        } else if (adaptation.nativeToolsSupportedOverride() != null) {
            boolean failsOnDifferentParam =
                    (!retryErr400.param().isEmpty() && !isToolsParam(retryErr400.param()))
                            || (secondAdaptation != null
                                    && (secondAdaptation.useMaxCompletionTokensOverride() != null
                                            || secondAdaptation.omittedReasoningEffort() != null));
            if (failsOnDifferentParam) {
                recordCapabilityAdaptation(config, adaptation);
            }
        } else if (Boolean.TRUE.equals(adaptation.toolsRequireReasoningNoneOverride())) {
            if (adaptation.useResponsesApiOverride() == null) {
                if (secondAdaptation != null && "none".equals(secondAdaptation.omittedReasoningEffort())) {
                    recordCapabilityAdaptation(config, new ProtocolAdaptation(
                            adaptation.nextOptions(), null, "none", null));
                } else {
                    boolean failsOnDifferentParam =
                            (!retryErr400.param().isEmpty()
                                            && !isReasoningParam(retryErr400.param())
                                            && !isToolsParam(retryErr400.param()))
                                    || (secondAdaptation != null
                                            && secondAdaptation.useMaxCompletionTokensOverride() != null)
                                    || secondDisablesTools;
                    if (failsOnDifferentParam) {
                        recordCapabilityAdaptation(config, adaptation);
                    }
                }
            } else if (Boolean.FALSE.equals(adaptation.useResponsesApiOverride())
                    && secondAdaptation != null
                    && secondAdaptation.useMaxCompletionTokensOverride() != null) {
                recordCapabilityAdaptation(config, adaptation);
            }
        }
        failWithHttp400(outerFuture, retryBadBody, apiKey, safeEndpoint);
    }

    private void recordResponsesProbeFailure(
            CloudProviderConfig config,
            CloudPromptAssembler.RequestProtocolOptions options,
            boolean fallbackNone,
            int status,
            String bodyText,
            String apiKey,
            String safeEndpoint) {
        LOGGER.warn(
                "Cloud /responses attempt returned HTTP {} for {}; subsequent requests will use /chat/completions{}: {}",
                status,
                safeEndpoint,
                fallbackNone ? " with reasoning_effort=none" : "",
                extractRedactedErrorDetail(bodyText, apiKey));
        recordCapabilityAdaptation(config, new ProtocolAdaptation(
                options,
                null,
                null,
                null,
                Boolean.FALSE,
                fallbackNone ? Boolean.TRUE : null,
                false));
    }

    private static void failWithHttp400(
            CompletableFuture<?> target, String bodyText, String apiKey, String safeEndpoint) {
        failWithHttpStatus(target, 400, bodyText, apiKey, safeEndpoint);
    }

    private static void failWithHttpStatus(
            CompletableFuture<?> target, int status, String bodyText, String apiKey, String safeEndpoint) {
        NativeTurnException httpError = classifyHttpStatusError(status, bodyText, apiKey);
        LOGGER.debug("Cloud HTTP {} from {}: {}",
                status, safeEndpoint, SecretRedactor.redact(httpError.userMessage(), apiKey));
        target.completeExceptionally(httpError);
    }

    private <T> CompletableFuture<HttpAttemptOutcome<T>> executePostAttemptAsync(
            URI endpointUri,
            int timeoutMs,
            String apiKey,
            byte[] requestBytes,
            boolean captureEndpointMissing,
            Consumer<String> trace,
            CancellationToken token,
            ResponseBodyParser<T> responseParser) {
        if (shutdown.get()) {
            return CompletableFuture.failedFuture(CloudErrorCategory.CANCELLED.toException(
                    "云端推理客户端已关闭。", null));
        }
        if (token.isCancelled()) {
            return cancelledFuture();
        }

        HttpRequest httpRequest = HttpRequest.newBuilder(endpointUri)
                .POST(HttpRequest.BodyPublishers.ofByteArray(requestBytes))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "application/json")
                .build();

        String safeEndpoint = SecretRedactor.sanitizeUrlForLog(endpointUri.toString(), apiKey);
        CompletableFuture<HttpAttemptOutcome<T>> resultFuture = new CompletableFuture<>();
        AtomicBoolean cancelledByToken = new AtomicBoolean(false);
        AtomicBoolean timedOutByDeadline = new AtomicBoolean(false);
        AtomicReference<InputStream> activeStream = new AtomicReference<>(null);
        AtomicReference<ScheduledFuture<?>> deadlineTaskRef = new AtomicReference<>(null);

        CompletableFuture<HttpResponse<InputStream>> httpFuture;
        try {
            httpFuture = httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofInputStream());
            ModelWireTrace.request(trace, endpointUri.getPath().endsWith("/responses"), requestBytes, apiKey);
        } catch (Throwable ex) {
            LOGGER.debug("Cloud HTTP sendAsync failed synchronously for {}: {}",
                    safeEndpoint, SecretRedactor.redactThrowable(ex, apiKey));
            return CompletableFuture.failedFuture(classifyTransportException(unwrap(ex), apiKey));
        }

        Runnable cancelUnderlying = () -> {
            httpFuture.cancel(true);
            closeQuietly(activeStream.getAndSet(null));
            ScheduledFuture<?> task = deadlineTaskRef.getAndSet(null);
            if (task != null) {
                task.cancel(false);
            }
        };

        token.onCancel(() -> {
            cancelledByToken.set(true);
            cancelUnderlying.run();
            resultFuture.cancel(false);
        });

        resultFuture.whenComplete((ignored, err) -> {
            ScheduledFuture<?> task = deadlineTaskRef.getAndSet(null);
            if (task != null) {
                task.cancel(false);
            }
            if (resultFuture.isCancelled()) {
                cancelledByToken.set(true);
                httpFuture.cancel(true);
                closeQuietly(activeStream.getAndSet(null));
            }
        });

        // Overall deadline guard covering both headers and incremental body streaming.
        try {
            ScheduledFuture<?> deadlineTask = deadlineScheduler.schedule(() -> {
                if (!resultFuture.isDone() && timedOutByDeadline.compareAndSet(false, true)) {
                    cancelUnderlying.run();
                    resultFuture.completeExceptionally(CloudErrorCategory.TIMEOUT.toException());
                }
            }, timeoutMs, TimeUnit.MILLISECONDS);
            deadlineTaskRef.set(deadlineTask);
            if (resultFuture.isDone()) {
                deadlineTask.cancel(false);
            }
        } catch (Throwable ignored) {
            // Scheduler shut down concurrently; HttpRequest timeout still applies.
        }

        httpFuture.whenCompleteAsync((response, err) -> {
            if (cancelledByToken.get() || token.isCancelled() || resultFuture.isCancelled()) {
                if (response != null) {
                    closeQuietly(response.body());
                }
                resultFuture.cancel(false);
                return;
            }
            if (timedOutByDeadline.get()) {
                if (response != null) {
                    closeQuietly(response.body());
                }
                resultFuture.completeExceptionally(CloudErrorCategory.TIMEOUT.toException());
                return;
            }
            if (err != null) {
                Throwable cause = unwrap(err);
                if (cancelledByToken.get() || token.isCancelled()) {
                    resultFuture.cancel(false);
                    return;
                }
                if (timedOutByDeadline.get()) {
                    resultFuture.completeExceptionally(CloudErrorCategory.TIMEOUT.toException());
                    return;
                }
                LOGGER.debug("Cloud HTTP transport error for {}: {}",
                        safeEndpoint, SecretRedactor.redactThrowable(cause, apiKey));
                resultFuture.completeExceptionally(classifyTransportException(cause, apiKey));
                return;
            }

            InputStream bodyStream = response.body();
            activeStream.set(bodyStream);
            if (cancelledByToken.get() || token.isCancelled() || resultFuture.isCancelled()) {
                closeQuietly(activeStream.getAndSet(null));
                resultFuture.cancel(false);
                return;
            }

            try {
                OptionalLong contentLength = response.headers().firstValueAsLong("content-length");
                if (contentLength.isPresent() && contentLength.getAsLong() > MAX_RESPONSE_BYTES) {
                    closeQuietly(activeStream.getAndSet(null));
                    resultFuture.completeExceptionally(CloudErrorCategory.RESPONSE_TOO_LARGE.toException());
                    return;
                }

                byte[] bodyBytes = readBounded(bodyStream, MAX_RESPONSE_BYTES, token, cancelledByToken, timedOutByDeadline);
                if (cancelledByToken.get() || token.isCancelled() || resultFuture.isCancelled()) {
                    resultFuture.cancel(false);
                    return;
                }
                if (timedOutByDeadline.get()) {
                    resultFuture.completeExceptionally(CloudErrorCategory.TIMEOUT.toException());
                    return;
                }

                String bodyText = new String(bodyBytes, StandardCharsets.UTF_8);
                int status = response.statusCode();
                if (trace != null) trace.accept("HTTP " + status);
                if (status < 200 || status >= 300) {
                    if (status == 400 || (captureEndpointMissing && (status == 404 || status == 405))) {
                        closeQuietly(activeStream.getAndSet(null));
                        ScheduledFuture<?> task = deadlineTaskRef.getAndSet(null);
                        if (task != null) {
                            task.cancel(false);
                        }
                        if (cancelledByToken.get() || token.isCancelled() || resultFuture.isCancelled()) {
                            resultFuture.cancel(false);
                        } else if (timedOutByDeadline.get()) {
                            resultFuture.completeExceptionally(CloudErrorCategory.TIMEOUT.toException());
                        } else {
                            resultFuture.complete(HttpAttemptOutcome.httpError(status, bodyText));
                        }
                        return;
                    }
                    NativeTurnException httpError = classifyHttpStatusError(status, bodyText, apiKey);
                    LOGGER.debug("Cloud HTTP {} from {}: {}",
                            status, safeEndpoint, SecretRedactor.redact(httpError.userMessage(), apiKey));
                    resultFuture.completeExceptionally(httpError);
                    return;
                }

                T parsed = responseParser.parse(bodyText);
                resultFuture.complete(HttpAttemptOutcome.ok(parsed));
            } catch (ResponseTooLargeSignal ex) {
                LOGGER.debug("Cloud response exceeded {} bytes from {}", MAX_RESPONSE_BYTES, safeEndpoint);
                resultFuture.completeExceptionally(CloudErrorCategory.RESPONSE_TOO_LARGE.toException());
            } catch (StreamCancelledSignal ex) {
                resultFuture.cancel(false);
            } catch (StreamTimedOutSignal ex) {
                resultFuture.completeExceptionally(CloudErrorCategory.TIMEOUT.toException());
            } catch (NativeTurnException ex) {
                resultFuture.completeExceptionally(ex);
            } catch (Throwable ex) {
                if (cancelledByToken.get() || token.isCancelled() || resultFuture.isCancelled()) {
                    resultFuture.cancel(false);
                    return;
                }
                if (timedOutByDeadline.get()) {
                    resultFuture.completeExceptionally(CloudErrorCategory.TIMEOUT.toException());
                    return;
                }
                Throwable cause = unwrap(ex);
                LOGGER.debug("Cloud response read/parse failed for {}: {}",
                        safeEndpoint, SecretRedactor.redactThrowable(cause, apiKey));
                resultFuture.completeExceptionally(classifyTransportException(cause, apiKey));
            } finally {
                closeQuietly(activeStream.getAndSet(null));
                ScheduledFuture<?> task = deadlineTaskRef.getAndSet(null);
                if (task != null) {
                    task.cancel(false);
                }
            }
        }, streamReadExecutor).exceptionally(ex -> {
            closeQuietly(activeStream.getAndSet(null));
            ScheduledFuture<?> task = deadlineTaskRef.getAndSet(null);
            if (task != null) {
                task.cancel(false);
            }
            if (!resultFuture.isDone()) {
                if (cancelledByToken.get() || token.isCancelled()) {
                    resultFuture.cancel(false);
                } else {
                    resultFuture.completeExceptionally(
                            CloudErrorCategory.CANCELLED.toException("云端推理客户端已关闭或队列已满。", null));
                }
            }
            return null;
        });

        return resultFuture;
    }

    private static byte[] readBounded(
            InputStream stream,
            int maxBytes,
            CancellationToken token,
            AtomicBoolean cancelledByToken,
            AtomicBoolean timedOutByDeadline)
            throws IOException, ResponseTooLargeSignal, StreamCancelledSignal, StreamTimedOutSignal {
        if (stream == null) {
            return new byte[0];
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(4_096, maxBytes));
        byte[] buffer = new byte[STREAM_READ_BUFFER_BYTES];
        int totalRead = 0;
        int read;
        while ((read = stream.read(buffer)) != -1) {
            if (cancelledByToken.get() || token.isCancelled()) {
                throw new StreamCancelledSignal();
            }
            if (timedOutByDeadline.get()) {
                throw new StreamTimedOutSignal();
            }
            totalRead += read;
            if (totalRead > maxBytes) {
                closeQuietly(stream);
                throw new ResponseTooLargeSignal();
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static NativeTurnException classifyHttpStatusError(int status, String body, String apiKey) {
        String redactedDetail = extractRedactedErrorDetail(body, apiKey);
        if (status == 401 || status == 403) {
            String msg = redactedDetail.isEmpty()
                    ? CloudErrorCategory.AUTHENTICATION_FAILED.defaultUserMessageZh()
                    : CloudErrorCategory.AUTHENTICATION_FAILED.defaultUserMessageZh() + "（" + redactedDetail + "）";
            return CloudErrorCategory.AUTHENTICATION_FAILED.toException(msg, null);
        }
        if (status == 429) {
            String msg = redactedDetail.isEmpty()
                    ? CloudErrorCategory.RATE_LIMITED.defaultUserMessageZh()
                    : CloudErrorCategory.RATE_LIMITED.defaultUserMessageZh() + "（" + redactedDetail + "）";
            return CloudErrorCategory.RATE_LIMITED.toException(msg, null);
        }
        if (status == 408) {
            return CloudErrorCategory.TIMEOUT.toException();
        }
        if (status == 413) {
            return CloudErrorCategory.REQUEST_TOO_LARGE.toException();
        }
        if (status >= 300 && status < 400) {
            return CloudErrorCategory.INVALID_CONFIGURATION.toException(
                    "云端接口返回重定向（HTTP " + status + "），出于密钥安全已禁止自动跳转，请检查 Base URL。", null);
        }
        if (status == 400 || status == 404 || status == 405 || status == 422) {
            String msg = redactedDetail.isEmpty()
                    ? "云端模型或接口地址配置无效（HTTP " + status + "），请在「设置」中检查 Base URL 与模型名称。"
                    : "云端模型或接口地址配置无效（HTTP " + status + "）：" + redactedDetail;
            return CloudErrorCategory.INVALID_CONFIGURATION.toException(msg, null);
        }
        if (status >= 500 && status <= 599) {
            String msg = redactedDetail.isEmpty()
                    ? "云端服务返回异常（HTTP " + status + "），已安全中止且未自动重试，请稍后再试。"
                    : "云端服务返回异常（HTTP " + status + "，未自动重试）：" + redactedDetail;
            return CloudErrorCategory.PROVIDER_ERROR.toException(msg, null);
        }
        String msg = redactedDetail.isEmpty()
                ? "云端接口返回异常状态（HTTP " + status + "），已安全中止。"
                : "云端接口返回异常状态（HTTP " + status + "）：" + redactedDetail;
        return CloudErrorCategory.PROVIDER_ERROR.toException(msg, null);
    }

    private static NativeTurnException classifyTransportException(Throwable cause, String apiKey) {
        if (cause instanceof NativeTurnException nte) {
            return nte;
        }
        if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
            return CloudErrorCategory.TIMEOUT.toException(
                    CloudErrorCategory.TIMEOUT.defaultUserMessageZh(), null);
        }
        if (cause instanceof ConnectException
                || cause instanceof UnresolvedAddressException
                || cause instanceof IOException) {
            String detail = SecretRedactor.redact(cause.getMessage(), apiKey);
            String clean = sanitizeSingleLine(detail, 120);
            String msg = clean.isEmpty()
                    ? CloudErrorCategory.NETWORK_ERROR.defaultUserMessageZh()
                    : CloudErrorCategory.NETWORK_ERROR.defaultUserMessageZh() + "（" + clean + "）";
            return CloudErrorCategory.NETWORK_ERROR.toException(msg, null);
        }
        if (cause instanceof CancellationException) {
            return CloudErrorCategory.CANCELLED.toException();
        }
        String detail = SecretRedactor.redact(cause == null ? "" : cause.getMessage(), apiKey);
        String clean = sanitizeSingleLine(detail, 120);
        String msg = clean.isEmpty()
                ? CloudErrorCategory.PROVIDER_ERROR.defaultUserMessageZh()
                : CloudErrorCategory.PROVIDER_ERROR.defaultUserMessageZh() + "（" + clean + "）";
        return CloudErrorCategory.PROVIDER_ERROR.toException(msg, null);
    }

    private static URI buildEndpointUri(
            CloudProviderConfig config, CloudPromptAssembler.RequestProtocolOptions options) {
        return (options != null && options.useResponsesApi())
                ? buildResponsesUri(config)
                : buildChatCompletionsUri(config);
    }

    private static URI buildChatCompletionsUri(CloudProviderConfig config) {
        return URI.create(config.baseUrl() + "/chat/completions");
    }

    private static URI buildResponsesUri(CloudProviderConfig config) {
        return URI.create(config.baseUrl() + "/responses");
    }

    private static String extractRedactedErrorDetail(String body, String apiKey) {
        if (body == null || body.isBlank()) {
            return "";
        }
        String rawDetail = "";
        try {
            JsonElement parsed = JsonParser.parseString(body);
            if (parsed.isJsonObject()) {
                JsonObject obj = parsed.getAsJsonObject();
                JsonElement errEl = obj.get("error");
                if (errEl != null && errEl.isJsonObject()) {
                    JsonElement msgEl = errEl.getAsJsonObject().get("message");
                    if (msgEl != null && msgEl.isJsonPrimitive()) {
                        rawDetail = msgEl.getAsString();
                    }
                } else if (errEl != null && errEl.isJsonPrimitive()) {
                    rawDetail = errEl.getAsString();
                } else {
                    JsonElement msgEl = obj.get("message");
                    if (msgEl != null && msgEl.isJsonPrimitive()) {
                        rawDetail = msgEl.getAsString();
                    }
                }
            }
        } catch (JsonParseException | IllegalStateException ignored) {
            String trimmed = body.trim();
            if (!trimmed.startsWith("<!") && !trimmed.startsWith("<html") && !trimmed.startsWith("<HTML")) {
                rawDetail = trimmed;
            }
        }
        if (rawDetail == null || rawDetail.isBlank()) {
            return "";
        }
        String redacted = SecretRedactor.redact(rawDetail, apiKey);
        return sanitizeSingleLine(redacted, MAX_ERROR_DETAIL_CHARS);
    }

    private static <T> CompletableFuture<T> cancelledFuture() {
        CompletableFuture<T> future = new CompletableFuture<>();
        future.cancel(false);
        return future;
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static void closeQuietly(InputStream stream) {
        if (stream == null) {
            return;
        }
        try {
            stream.close();
        } catch (IOException ignored) {
            // Best-effort close on cancel / overflow / completion.
        }
    }

    private record EndpointCapability(
            Boolean useMaxCompletionTokens,
            Set<String> omittedReasoningEfforts,
            Boolean nativeToolsSupported,
            Boolean useResponsesApi,
            boolean toolsRequireReasoningNone,
            boolean responsesFallbackToReasoningNone) {
        private static final EndpointCapability EMPTY =
                new EndpointCapability(null, Set.of(), null, null, false, false);

        private EndpointCapability {
            if (omittedReasoningEfforts == null || omittedReasoningEfforts.isEmpty()) {
                omittedReasoningEfforts = Set.of();
            } else {
                Set<String> bounded = new LinkedHashSet<>();
                for (String effort : omittedReasoningEfforts) {
                    if (effort != null) {
                        String normalized = effort.trim().toLowerCase(Locale.ROOT);
                        if (KNOWN_REASONING_EFFORTS.contains(normalized)) {
                            bounded.add(normalized);
                        }
                    }
                }
                omittedReasoningEfforts = Set.copyOf(bounded);
            }
        }
    }

    private record ParsedHttpError(String param, String code, String msg) {
        private static final ParsedHttpError EMPTY = new ParsedHttpError("", "", "");
    }

    private record ProtocolAdaptation(
            CloudPromptAssembler.RequestProtocolOptions nextOptions,
            Boolean useMaxCompletionTokensOverride,
            String omittedReasoningEffort,
            Boolean nativeToolsSupportedOverride,
            Boolean useResponsesApiOverride,
            Boolean toolsRequireReasoningNoneOverride,
            boolean fallbackToReasoningNoneOnResponsesFailure) {
        private ProtocolAdaptation(
                CloudPromptAssembler.RequestProtocolOptions nextOptions,
                Boolean useMaxCompletionTokensOverride,
                String omittedReasoningEffort,
                Boolean nativeToolsSupportedOverride) {
            this(nextOptions, useMaxCompletionTokensOverride, omittedReasoningEffort,
                    nativeToolsSupportedOverride, null, null, false);
        }
    }

    private record HttpAttemptOutcome<T>(T value, int httpStatus, String badRequestBody) {
        private boolean badRequest() {
            return httpStatus != 0;
        }

        private static <T> HttpAttemptOutcome<T> ok(T value) {
            return new HttpAttemptOutcome<>(value, 0, null);
        }

        private static <T> HttpAttemptOutcome<T> httpError(int status, String bodyText) {
            return new HttpAttemptOutcome<>(null, status, bodyText);
        }
    }

    private static final class ResponseTooLargeSignal extends Exception {
        private static final long serialVersionUID = 1L;
    }

    private static final class StreamCancelledSignal extends Exception {
        private static final long serialVersionUID = 1L;
    }

    private static final class StreamTimedOutSignal extends Exception {
        private static final long serialVersionUID = 1L;
    }
}
