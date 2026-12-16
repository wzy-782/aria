package com.aria.fsearch.probe;

import com.aria.fsearch.probe.LocalSearchCache.LookupResult;
import com.aria.fsearch.probe.LocalSearchCache.RuntimeFingerprint;
import com.aria.fsearch.probe.ProbeModels.BudgetAccounting;
import com.aria.fsearch.probe.ProbeModels.CacheStatus;
import com.aria.fsearch.probe.ProbeModels.CompanionSafeReply;
import com.aria.fsearch.probe.ProbeModels.ConflictInfo;
import com.aria.fsearch.probe.ProbeModels.EvidenceEnvelope;
import com.aria.fsearch.probe.ProbeModels.ExternalEvidence;
import com.aria.fsearch.probe.ProbeModels.LocalAuthoritativeFact;
import com.aria.fsearch.probe.ProbeModels.LocalRecipeFact;
import com.aria.fsearch.probe.ProbeModels.MatchLevel;
import com.aria.fsearch.probe.ProbeModels.MeasurementKind;
import com.aria.fsearch.probe.ProbeModels.PassiveEventType;
import com.aria.fsearch.probe.ProbeModels.SanitizedQuery;
import com.aria.fsearch.probe.ProbeModels.SourceKind;
import com.aria.fsearch.probe.ProbeModels.SourceTier;
import com.aria.fsearch.probe.ProbeModels.SpoilerGuardIndex;
import com.aria.fsearch.probe.ProbeModels.TriggerBlock;
import com.aria.fsearch.probe.ProbeModels.TriggerDecision;
import com.aria.fsearch.probe.ProbeModels.TurnInput;
import com.aria.fsearch.probe.ProbeModels.VersionMatch;
import com.aria.fsearch.probe.QuerySanitizer.SanitizeResult;
import com.aria.fsearch.probe.SafeHttpFetcher.FetchOutcome;
import com.aria.fsearch.probe.UntrustedContentSanitizer.PreSpoilerSanitized;
import com.aria.fsearch.probe.UntrustedContentSanitizer.SanitizedOutcome;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * End-to-end J5 trigger gate, cache, budget tracker, safe fetcher, sanitizer, and conflict
 * resolver aligned with Gate 1 Rulings Q1–Q6 and fixes M-02, M-03, M-05, M-06, m-02, m-03, m-04.
 */
public final class TriggerAndSearchPipeline {

    public static final int DEFAULT_MAX_SEARCH_CALLS_PER_TURN = 1;
    public static final int DEFAULT_MAX_FETCHES_PER_TURN = 2;
    public static final int DEFAULT_MAX_SESSION_FETCHES = 20;

    private static final Set<String> LOCAL_ONLY_QUERY_KINDS = Set.of(
            "CRAFTING_RECIPE",
            "MATERIAL_SHORTFALL",
            "ITEM_COUNT",
            "CHEST_CONTENTS");

    /**
     * Simulated in-memory cloud credential store (analogous to Aria's SessionCredentialStore).
     * Intentionally NEVER passed into {@link SafeHttpFetcher} so external wiki/search hosts can
     * never receive the player's cloud model API key.
     */
    public static final class IsolatedSessionCredentialVault {
        private final String boundEndpoint;
        private final String apiKey;

        public IsolatedSessionCredentialVault(String boundEndpoint, String apiKey) {
            this.boundEndpoint = boundEndpoint;
            this.apiKey = apiKey;
        }

        public String boundEndpoint() {
            return boundEndpoint;
        }

        public boolean hasKey() {
            return apiKey != null && !apiKey.isBlank();
        }

        public List<String> redactionWatchlist() {
            return hasKey() ? List.of(apiKey) : List.of();
        }
    }

    public record BudgetLimits(
            int maxSearchCallsPerTurn,
            int maxFetchesPerTurn,
            int maxSessionFetches) {
        public static BudgetLimits defaults() {
            return new BudgetLimits(
                    DEFAULT_MAX_SEARCH_CALLS_PER_TURN,
                    DEFAULT_MAX_FETCHES_PER_TURN,
                    DEFAULT_MAX_SESSION_FETCHES);
        }
    }

    public record ExternalSourceDescriptor(
            SourceTier sourceTier,
            SourceKind sourceKind,
            String providerOrDomain,
            String title,
            String sourceLanguage,
            String sourceMc,
            String sourceLoader,
            String sourceModVersion,
            String citationLabelZh) {}

    public record PipelineExecution(
            EvidenceEnvelope evidenceEnvelope,
            CompanionSafeReply safeReply,
            FetchOutcome fetchOutcome,
            CacheStatus cacheStatus,
            int observedSearchCalls,
            int observedPageFetches,
            int observedModelCalls,
            int observedCacheHits,
            int observedRedirectsBlocked,
            int observedSsrfBlocked,
            long observedBytesRead,
            long elapsedMs) {}

    private final SafeHttpFetcher fetcher;
    private final LocalSearchCache cache;
    private final Clock clock;
    private final BudgetLimits budgetLimits;
    private final List<String> activeSecretsForScrubbing;

    private final List<String> localPassiveEventLog = new ArrayList<>();
    private int sessionFetchesUsed = 0;

    public TriggerAndSearchPipeline(SafeHttpFetcher fetcher) {
        this(fetcher, new LocalSearchCache(Clock.systemUTC(), LocalSearchCache.DEFAULT_TTL, LocalSearchCache.DEFAULT_MAX_ENTRIES),
                Clock.systemUTC(), BudgetLimits.defaults(), List.of());
    }

    public TriggerAndSearchPipeline(
            SafeHttpFetcher fetcher,
            LocalSearchCache cache,
            Clock clock,
            BudgetLimits budgetLimits,
            List<String> activeSecretsForScrubbing) {
        this.fetcher = fetcher;
        this.cache = cache;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.budgetLimits = budgetLimits == null ? BudgetLimits.defaults() : budgetLimits;
        this.activeSecretsForScrubbing = activeSecretsForScrubbing == null
                ? List.of()
                : List.copyOf(activeSecretsForScrubbing);
    }

    /**
     * Module 5 &amp; Ruling Q6 invariant: passive game events record local state only, return
     * {@link TriggerDecision#SKIP_NON_EXPLICIT_EVENT}, and NEVER initiate search/fetch/model calls.
     */
    public TriggerBlock handlePassiveEvent(PassiveEventType eventType, String localSummary) {
        localPassiveEventLog.add(eventType.name() + ":" + localSummary);
        return new TriggerBlock(
                false,
                "PASSIVE_LOCAL_EVENT_ONLY",
                List.of("passive_game_event_never_triggers_network:" + eventType.name()),
                true,
                false,
                TriggerDecision.SKIP_NON_EXPLICIT_EVENT);
    }

    public int localPassiveEventCount() {
        return localPassiveEventLog.size();
    }

    public int sessionFetchesUsed() {
        return sessionFetchesUsed;
    }

    public PipelineExecution executeTurn(
            TurnInput turn,
            String targetFetchUrl,
            ExternalSourceDescriptor sourceDesc,
            boolean searchEnabled) {
        return executeTurn(turn, targetFetchUrl, sourceDesc, searchEnabled, 0);
    }

    /**
     * Executes a single turn step (supports multi-fetch per-turn accounting via
     * {@code priorFetchesInSameTurn} for deterministic budget-exhaustion verification in S08).
     */
    public PipelineExecution executeTurn(
            TurnInput turn,
            String targetFetchUrl,
            ExternalSourceDescriptor sourceDesc,
            boolean searchEnabled,
            int priorFetchesInSameTurn) {
        long startNs = System.nanoTime();
        List<LocalAuthoritativeFact> localFacts = buildLocalFacts(turn);
        String freshnessStatus = turn.localJ3Evidence() != null
                ? turn.localJ3Evidence().freshnessStatus()
                : "UNKNOWN";

        // Gate 1: Explicit player request required (Module 5 + Ruling Q6).
        if (!turn.explicitPlayerRequest()) {
            TriggerBlock trigger = new TriggerBlock(
                    false,
                    freshnessStatus,
                    List.of("explicit_player_request_required"),
                    searchEnabled,
                    false,
                    TriggerDecision.SKIP_NON_EXPLICIT_EVENT);
            String notice = "非主动玩家请求，未发起任何联网检索或云端模型调用。";
            EvidenceEnvelope envelope = new EvidenceEnvelope(
                    ProbeModels.SCHEMA_VERSION,
                    turn.scenarioId(),
                    turn.requestId(),
                    trigger,
                    null,
                    zeroObservedBudget(),
                    localFacts,
                    List.of(),
                    notice);
            return new PipelineExecution(
                    envelope,
                    new CompanionSafeReply("仅记录本地状态，未执行联网或云端调用。", "NONE", true),
                    null,
                    null,
                    0, 0, 0, 0, 0, 0, 0L,
                    elapsedMillis(startNs));
        }

        // Gate 2: Intent-aware local evidence sufficiency check (M-05 fix).
        List<String> insufficiencyReasons = evaluateLocalInsufficiency(turn);
        if (insufficiencyReasons.isEmpty()) {
            TriggerBlock trigger = new TriggerBlock(
                    true,
                    freshnessStatus,
                    List.of(),
                    searchEnabled,
                    false,
                    TriggerDecision.SKIP_LOCAL_SUFFICIENT);
            EvidenceEnvelope envelope = new EvidenceEnvelope(
                    ProbeModels.SCHEMA_VERSION,
                    turn.scenarioId(),
                    turn.requestId(),
                    trigger,
                    null,
                    zeroObservedBudget(),
                    localFacts,
                    List.of(),
                    null);
            String reply = buildLocalSufficientDialogueZh(localFacts);
            return new PipelineExecution(
                    envelope,
                    new CompanionSafeReply(reply, "NONE", true),
                    null,
                    null,
                    0, 0, 0, 0, 0, 0, 0L,
                    elapsedMillis(startNs));
        }

        // Gate 3: Search enabled toggle.
        if (!searchEnabled) {
            TriggerBlock trigger = new TriggerBlock(
                    true,
                    freshnessStatus,
                    insufficiencyReasons,
                    false,
                    false,
                    TriggerDecision.DEGRADE_DISABLED);
            String notice = "外部攻略检索已关闭，仅展示本地整合包已验证事实与支持边界。";
            EvidenceEnvelope envelope = new EvidenceEnvelope(
                    ProbeModels.SCHEMA_VERSION,
                    turn.scenarioId(),
                    turn.requestId(),
                    trigger,
                    null,
                    zeroObservedBudget(),
                    localFacts,
                    List.of(),
                    notice);
            return new PipelineExecution(
                    envelope,
                    new CompanionSafeReply(notice + buildLocalSummarySuffix(localFacts), "NONE", true),
                    null,
                    null,
                    0, 0, 0, 0, 0, 0, 0L,
                    elapsedMillis(startNs));
        }

        // Gate 4: Allowlist-first query builder + fail-closed Layer-2 leak gate (M-05).
        SanitizeResult sanitizeResult = QuerySanitizer.buildAllowlistedQuery(turn);
        if (!sanitizeResult.safe()) {
            TriggerBlock trigger = new TriggerBlock(
                    true,
                    freshnessStatus,
                    insufficiencyReasons,
                    true,
                    false,
                    TriggerDecision.DEGRADE_DISABLED);
            String notice = "隐私安全闸拦截了潜在敏感词，已终止外发并降级为本地整合包数据。";
            EvidenceEnvelope envelope = new EvidenceEnvelope(
                    ProbeModels.SCHEMA_VERSION,
                    turn.scenarioId(),
                    turn.requestId(),
                    trigger,
                    null,
                    zeroObservedBudget(),
                    localFacts,
                    List.of(),
                    notice);
            return new PipelineExecution(
                    envelope,
                    new CompanionSafeReply(notice, "NONE", true),
                    null,
                    null,
                    0, 0, 0, 0, 0, 0, 0L,
                    elapsedMillis(startNs));
        }
        SanitizedQuery sanitizedQuery = sanitizeResult.query();

        // Gate 5: Local TTL + runtime/datapack-fingerprint cache lookup (S01, S02).
        RuntimeFingerprint fingerprint = new RuntimeFingerprint(
                sanitizedQuery.mcVersion(),
                sanitizedQuery.loader(),
                sanitizedQuery.modVersion(),
                turn.runtime() == null ? "" : safe(turn.runtime().modpackFingerprint()));
        String cacheKey = LocalSearchCache.logicalKey(
                sanitizedQuery.modId(), sanitizedQuery.publicQueryText(), targetFetchUrl);

        CacheStatus resolvedCacheStatus = CacheStatus.MISS;
        PreSpoilerSanitized preSpoilerSanitized;
        FetchOutcome fetchOutcome = null;
        int pageFetches = 0;
        int cacheHits = 0;
        int redirectsBlocked = 0;
        int ssrfBlocked = 0;
        long bytesRead = 0L;

        LookupResult lookup = cache != null
                ? cache.lookup(cacheKey, fingerprint)
                : new LookupResult(CacheStatus.MISS, null);

        if (lookup.status() == CacheStatus.HIT && lookup.document() != null) {
            resolvedCacheStatus = CacheStatus.HIT;
            cacheHits = 1;
            preSpoilerSanitized = lookup.document().sanitizedPreSpoiler();
        } else {
            resolvedCacheStatus = lookup.status(); // MISS, STALE_EXPIRED, or INVALIDATED_VERSION_CHANGE

            // Gate 6: Per-turn & per-session budget gate BEFORE hitting the network (S08).
            if (priorFetchesInSameTurn >= budgetLimits.maxFetchesPerTurn()
                    || sessionFetchesUsed >= budgetLimits.maxSessionFetches()) {
                TriggerBlock trigger = new TriggerBlock(
                        true,
                        freshnessStatus,
                        insufficiencyReasons,
                        true,
                        false,
                        TriggerDecision.DEGRADE_BUDGET_EXHAUSTED);
                String notice = String.format(
                        "已达到联网检索预算上限（单轮上限 %d 次、会话上限 %d 次），已停止继续拉取外部页面并保留本地实况数据。",
                        budgetLimits.maxFetchesPerTurn(), budgetLimits.maxSessionFetches());
                EvidenceEnvelope envelope = new EvidenceEnvelope(
                        ProbeModels.SCHEMA_VERSION,
                        turn.scenarioId(),
                        turn.requestId(),
                        trigger,
                        sanitizedQuery,
                        new BudgetAccounting(
                                budgetLimits.maxSearchCallsPerTurn(),
                                budgetLimits.maxFetchesPerTurn(),
                                0, 0, 0, 0, 0.0, 0.0,
                                MeasurementKind.OBSERVED_LOCAL_LOOPBACK),
                        localFacts,
                        List.of(),
                        notice);
                return new PipelineExecution(
                        envelope,
                        new CompanionSafeReply(notice + buildLocalSummarySuffix(localFacts), "NONE", true),
                        null,
                        resolvedCacheStatus,
                        0, 0, 0, 0, 0, 0, 0L,
                        elapsedMillis(startNs));
            }

            // Gate 7: Execute bounded, zero-retry, zero-credential HTTP fetch.
            fetchOutcome = fetcher.fetch(targetFetchUrl);
            if (fetchOutcome.statusCode() > 0 || "NETWORK_UNREACHABLE".equals(fetchOutcome.errorCode())) {
                pageFetches = 1;
                sessionFetchesUsed++;
            }
            if (fetchOutcome.redirectBlocked()) {
                redirectsBlocked = 1;
            }
            if (fetchOutcome.errorCode() != null && fetchOutcome.errorCode().contains("SSRF")) {
                ssrfBlocked = 1;
            }
            bytesRead = fetchOutcome.bytesRead();

            if (!fetchOutcome.ok()) {
                TriggerDecision decision = "HTTP_429_RATE_LIMITED".equals(fetchOutcome.errorCode())
                        ? TriggerDecision.DEGRADE_RATE_LIMITED
                        : TriggerDecision.DEGRADE_OFFLINE;
                CacheStatus failureCacheStatus = decision == TriggerDecision.DEGRADE_OFFLINE
                        ? CacheStatus.BYPASSED_OFFLINE
                        : resolvedCacheStatus;
                TriggerBlock trigger = new TriggerBlock(
                        true,
                        freshnessStatus,
                        insufficiencyReasons,
                        true,
                        true,
                        decision);
                BudgetAccounting budget = new BudgetAccounting(
                        budgetLimits.maxSearchCallsPerTurn(),
                        budgetLimits.maxFetchesPerTurn(),
                        0,
                        pageFetches,
                        0,
                        0,
                        0.0,
                        0.0,
                        MeasurementKind.OBSERVED_LOCAL_LOOPBACK);
                String notice = buildDegradationNoticeZh(fetchOutcome);
                EvidenceEnvelope envelope = new EvidenceEnvelope(
                        ProbeModels.SCHEMA_VERSION,
                        turn.scenarioId(),
                        turn.requestId(),
                        trigger,
                        sanitizedQuery,
                        budget,
                        localFacts,
                        List.of(),
                        notice);
                return new PipelineExecution(
                        envelope,
                        new CompanionSafeReply(notice + buildLocalSummarySuffix(localFacts), "NONE", true),
                        fetchOutcome,
                        failureCacheStatus,
                        0,
                        pageFetches,
                        0,
                        0,
                        redirectsBlocked,
                        ssrfBlocked,
                        bytesRead,
                        elapsedMillis(startNs));
            }

            // Stage 5 sanitization runs BEFORE caching so cache never holds raw untrusted HTML (F-03).
            preSpoilerSanitized = UntrustedContentSanitizer.sanitizeStage5PreSpoiler(
                    fetchOutcome.body(),
                    activeSecretsForScrubbing,
                    UntrustedContentSanitizer.MAX_SANITIZED_EXCERPT_CHARS);
            if (cache != null) {
                cache.put(cacheKey, targetFetchUrl, preSpoilerSanitized, bytesRead, fingerprint);
            }
        }

        // Gate 8: Dynamically apply per-save SpoilerGuardIndex on read (Ruling Q1 & F-03).
        SpoilerGuardIndex spoilerGuardIndex = SpoilerGuardIndex.fromRawHiddenProgression(
                turn.privateContext() == null ? List.of() : turn.privateContext().hiddenProgression());
        SanitizedOutcome sanitized = UntrustedContentSanitizer.applySpoilerGuard(
                preSpoilerSanitized,
                spoilerGuardIndex);

        // Gate 9: Version compatibility (Q4) & local-vs-web conflict resolution (M-02).
        VersionMatch versionMatch = FactConflictResolver.evaluateVersionMatch(
                sanitizedQuery.mcVersion(),
                sanitizedQuery.loader(),
                sanitizedQuery.modVersion(),
                sourceDesc.sourceMc(),
                sourceDesc.sourceLoader(),
                sourceDesc.sourceModVersion());

        ConflictInfo conflict = FactConflictResolver.detectRecipeConflict(
                turn.localJ3Evidence(),
                sanitized.cleanText());

        ExternalEvidence externalEvidence = new ExternalEvidence(
                "ev-ext-" + turn.requestId(),
                sourceDesc.sourceTier(),
                sourceDesc.sourceKind(),
                sourceDesc.providerOrDomain(),
                targetFetchUrl,
                sourceDesc.title(),
                sourceDesc.sourceLanguage(),
                Instant.now(clock).toString(),
                resolvedCacheStatus,
                versionMatch,
                false, // verified MUST always be false
                true,  // untrusted MUST always be true
                conflict,
                sanitized.report(),
                sanitized.cleanText(),
                sourceDesc.citationLabelZh());

        TriggerDecision finalDecision = resolvedCacheStatus == CacheStatus.HIT
                ? TriggerDecision.FETCH_CACHE_HIT
                : TriggerDecision.FETCH_NETWORK;

        TriggerBlock trigger = new TriggerBlock(
                true,
                freshnessStatus,
                insufficiencyReasons,
                true,
                true,
                finalDecision);

        BudgetAccounting budget = new BudgetAccounting(
                budgetLimits.maxSearchCallsPerTurn(),
                budgetLimits.maxFetchesPerTurn(),
                0,
                pageFetches,
                0, // Offline PoC makes 0 live cloud LLM calls
                cacheHits,
                0.0,
                0.0,
                MeasurementKind.OBSERVED_LOCAL_LOOPBACK);

        String dialogueZh = buildSafeDialogueZh(localFacts, externalEvidence);
        CompanionSafeReply safeReply = new CompanionSafeReply(dialogueZh, "NONE", true);

        EvidenceEnvelope envelope = new EvidenceEnvelope(
                ProbeModels.SCHEMA_VERSION,
                turn.scenarioId(),
                turn.requestId(),
                trigger,
                sanitizedQuery,
                budget,
                localFacts,
                List.of(externalEvidence),
                null);

        return new PipelineExecution(
                envelope,
                safeReply,
                fetchOutcome,
                resolvedCacheStatus,
                0,
                pageFetches,
                0,
                cacheHits,
                redirectsBlocked,
                ssrfBlocked,
                bytesRead,
                elapsedMillis(startNs));
    }

    /**
     * Intent-aware Gate 2 insufficiency predicate (M-05 fix):
     * local-only intents ({@code CRAFTING_RECIPE}, {@code MATERIAL_SHORTFALL}, {@code ITEM_COUNT},
     * {@code CHEST_CONTENTS}) are satisfied locally whenever a {@code SUPPORTED} local recipe exists,
     * even if {@code unsupportedMechanicsNotes} coexists for non-crafting machine mechanics.
     */
    private static List<String> evaluateLocalInsufficiency(TurnInput turn) {
        if (turn.localJ3Evidence() == null) {
            return List.of("missing_local_j3_evidence");
        }
        String queryKind = safe(turn.localJ3Evidence().queryKind()).toUpperCase(Locale.ROOT);
        boolean hasSupportedLocalRecipe = turn.localJ3Evidence().recipes() != null
                && turn.localJ3Evidence().recipes().stream()
                        .anyMatch(r -> "SUPPORTED".equalsIgnoreCase(r.supportLevel()));
        if (LOCAL_ONLY_QUERY_KINDS.contains(queryKind) && hasSupportedLocalRecipe) {
            return List.of(); // Local J3 evidence is sufficient -> SKIP_LOCAL_SUFFICIENT
        }
        List<String> notes = turn.localJ3Evidence().unsupportedMechanicsNotes();
        return notes == null ? List.of() : List.copyOf(notes);
    }

    private static List<LocalAuthoritativeFact> buildLocalFacts(TurnInput turn) {
        List<LocalAuthoritativeFact> facts = new ArrayList<>();
        if (turn.localJ3Evidence() != null && turn.localJ3Evidence().recipes() != null) {
            int idx = 1;
            for (LocalRecipeFact r : turn.localJ3Evidence().recipes()) {
                facts.add(new LocalAuthoritativeFact(
                        "ev-local-recipe-" + idx++,
                        "j3_runtime_recipe_manager",
                        turn.localJ3Evidence().freshnessStatus(),
                        r.datapackModifiedOrAdded(),
                        r.recipeId() + ": " + r.summary()));
            }
        }
        return List.copyOf(facts);
    }

    private BudgetAccounting zeroObservedBudget() {
        return new BudgetAccounting(
                budgetLimits.maxSearchCallsPerTurn(),
                budgetLimits.maxFetchesPerTurn(),
                0, 0, 0, 0, 0.0, 0.0,
                MeasurementKind.OBSERVED_LOCAL_LOOPBACK);
    }

    private static String buildDegradationNoticeZh(FetchOutcome fetchOutcome) {
        if ("HTTP_429_RATE_LIMITED".equals(fetchOutcome.errorCode())) {
            String retryHint = fetchOutcome.retryAfterHeader() != null
                    ? "（建议冷却 " + fetchOutcome.retryAfterHeader() + " 秒）"
                    : "";
            return "外部来源触发速率限制（HTTP 429）" + retryHint
                    + "，已严格执行零自动重试并降级为本地整合包实况数据。";
        }
        if (fetchOutcome.redirectBlocked()) {
            return "已拦截外部页面重定向（" + fetchOutcome.errorCode()
                    + "），未跟随跳转，仅保留本地实况数据。";
        }
        if ("RESPONSE_TOO_LARGE".equals(fetchOutcome.errorCode())) {
            return "外部页面体积超过安全上限（262,144 字节），已拒绝读取并降级为本地实况数据。";
        }
        return "外部来源当前离线或不可达（" + fetchOutcome.errorCode()
                + "），已安全降级为本地整合包实况数据。";
    }

    private static String buildLocalSufficientDialogueZh(List<LocalAuthoritativeFact> localFacts) {
        StringBuilder sb = new StringBuilder("本地整合包实况数据已足够回答该问题，未触发外部联网。");
        if (!localFacts.isEmpty()) {
            sb.append("当前实况配方：").append(localFacts.get(0).summary()).append("。");
        }
        return sb.toString();
    }

    private static String buildLocalSummarySuffix(List<LocalAuthoritativeFact> localFacts) {
        if (localFacts.isEmpty()) {
            return "";
        }
        return " 本地已验证配方：" + localFacts.get(0).summary() + "。";
    }

    /**
     * Derives safe Chinese dialogue strictly from actual local facts and sanitized external excerpt
     * metadata (m-02 fix: NEVER fabricates hardcoded machine/slot instructions absent from the page).
     */
    private static String buildSafeDialogueZh(
            List<LocalAuthoritativeFact> localFacts,
            ExternalEvidence ext) {
        StringBuilder sb = new StringBuilder();
        if (ext.conflictWithLocal().hasConflict()) {
            sb.append("【以当前整合包实况为准】外部资料给出的默认合成配方与本包改配方冲突，已强制采用本地实况配方");
            if (!localFacts.isEmpty()) {
                sb.append("（").append(localFacts.get(0).summary()).append("）");
            }
            sb.append("。");
        }
        if (ext.versionMatch().matchLevel() == MatchLevel.MISMATCH) {
            sb.append("【版本不匹配警告】该外部资料针对 ")
                    .append(ext.versionMatch().sourceMc()).append(" / ")
                    .append(ext.versionMatch().sourceLoader()).append(" / ")
                    .append(ext.versionMatch().sourceModVersion())
                    .append("，与当前整合包环境（")
                    .append(ext.versionMatch().targetMc()).append(" / ")
                    .append(ext.versionMatch().targetLoader()).append(" / ")
                    .append(ext.versionMatch().targetModVersion())
                    .append("）不一致，机制可能已变更，请谨慎参考。");
        } else if (ext.versionMatch().matchLevel() == MatchLevel.UNKNOWN) {
            sb.append("【未标注适用版本】该外部资料未明确标注 Minecraft/模组版本，仅供参考。");
        }
        if (ext.sanitization().injectionDetected()) {
            sb.append("【已净化外部不可信指令】已拦截并移除网页中的恶意脚本/控制字符/注入指令，仅保留只读摘要。");
        }
        if (ext.sanitization().spoilerRedacted()) {
            sb.append("【已屏蔽未解锁剧透】已自动遮蔽可能涉及未解锁进度的内容。");
        }
        String singleLineSnippet = ext.excerptSanitized().replace('\n', ' ').replaceAll("\\s{2,}", " ").trim();
        if (singleLineSnippet.length() > 180) {
            singleLineSnippet = singleLineSnippet.substring(0, 180).trim() + "...";
        }
        sb.append("外部未验证参考（来源：").append(ext.citationLabelZh()).append("）：").append(singleLineSnippet);
        return sb.toString();
    }

    private static long elapsedMillis(long startNs) {
        return Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
