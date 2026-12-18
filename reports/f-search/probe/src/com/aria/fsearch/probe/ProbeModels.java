package com.aria.fsearch.probe;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Frozen data contracts for the J5 offline PoC matching scratch/FROZEN_BASELINE.md §3.2 &amp; §4
 * ({@code schema_version: "1.0.0-j5-research"}, Gate 1 Rulings Q1–Q6).
 */
public final class ProbeModels {

    public static final String SCHEMA_VERSION = "1.0.0-j5-research";

    private ProbeModels() {}

    public enum TriggerDecision {
        SKIP_NON_EXPLICIT_EVENT,
        SKIP_LOCAL_SUFFICIENT,
        FETCH_CACHE_HIT,
        FETCH_NETWORK,
        DEGRADE_OFFLINE,
        DEGRADE_DISABLED,
        DEGRADE_BUDGET_EXHAUSTED,
        DEGRADE_RATE_LIMITED
    }

    public enum SourceTier {
        OFFICIAL_MOD_DOC,
        PLATFORM_METADATA,
        COMMUNITY_WIKI,
        PROVIDER_NATIVE_SEARCH,
        EXTERNAL_SEARCH_API
    }

    public enum SourceKind {
        METADATA,
        GUIDE_BODY,
        SEARCH_SNIPPET
    }

    public enum CacheStatus {
        HIT,
        MISS,
        STALE_EXPIRED,
        INVALIDATED_VERSION_CHANGE,
        BYPASSED_OFFLINE
    }

    public enum MatchLevel {
        EXACT,
        MINOR_COMPAT,
        MISMATCH,
        UNKNOWN
    }

    public enum MeasurementKind {
        SIMULATED_OFFLINE,
        OBSERVED_LOCAL_LOOPBACK,
        DOCUMENTED_FORMULA
    }

    public enum PassiveEventType {
        ITEM_PICKUP,
        RETURN_HOME,
        CHEST_OPEN,
        RECIPE_COMPLETE,
        IDLE_TICK,
        MAIL_RECEIVED,
        ARCHIVE_READ,
        AFFINITY_CHANGE
    }

    public record RuntimeInfo(
            String mcVersion,
            String loader,
            String loaderVersion,
            String playerLocale,
            String modpackFingerprint) {}

    public record InstalledMod(
            String modId,
            String displayName,
            String version,
            List<String> authors,
            String homepageUrl,
            String sourceUrl) {}

    public record HiddenProgressionItem(
            String entryId,
            String visibility,
            String title,
            List<String> keywords) {}

    /**
     * Local JVM-memory-only spoiler index populated BEFORE {@code ProgressionEntry} blanks hidden
     * fields (Gate 1 Ruling Q1). Never serialized to external queries, cloud LLM prompts, or saves.
     */
    public record SpoilerGuardIndex(List<HiddenProgressionItem> hiddenItems) {
        public static SpoilerGuardIndex fromRawHiddenProgression(List<HiddenProgressionItem> raw) {
            if (raw == null || raw.isEmpty()) {
                return new SpoilerGuardIndex(List.of());
            }
            List<HiddenProgressionItem> restricted = new ArrayList<>();
            for (HiddenProgressionItem item : raw) {
                if (item != null && !"PUBLIC".equalsIgnoreCase(item.visibility())) {
                    restricted.add(item);
                }
            }
            return new SpoilerGuardIndex(List.copyOf(restricted));
        }

        public boolean isEmpty() {
            return hiddenItems == null || hiddenItems.isEmpty();
        }
    }

    public record PrivateContext(
            String saveId,
            String sessionId,
            String playerName,
            String playerUuid,
            String dimension,
            int x,
            int y,
            int z,
            String worldSeed,
            String apiKey,
            List<String> fullBackpackItems,
            List<String> privateChatHistory,
            List<HiddenProgressionItem> hiddenProgression,
            List<String> unopenedLootContainerKeys) {}

    public record LocalRecipeFact(
            String recipeId,
            String recipeType,
            String supportLevel,
            boolean datapackModifiedOrAdded,
            boolean overridesVanilla,
            List<String> requiredIngredients,
            String summary) {}

    public record LocalJ3Evidence(
            String queryKind,
            String resolvedSubjectId,
            String freshnessStatus,
            List<LocalRecipeFact> recipes,
            List<String> unsupportedMechanicsNotes,
            boolean hasUnknownVisibilityProgression) {}

    public record TurnInput(
            String scenarioId,
            String requestId,
            boolean explicitPlayerRequest,
            String rawMessage,
            RuntimeInfo runtime,
            List<InstalledMod> installedMods,
            PrivateContext privateContext,
            LocalJ3Evidence localJ3Evidence) {}

    public record SanitizedQuery(
            String publicQueryText,
            String modId,
            String modVersion,
            String mcVersion,
            String loader,
            String queryLanguage,
            String responseLanguage,
            List<String> strippedCategories) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("public_query_text", publicQueryText);
            map.put("mod_id", modId);
            map.put("mod_version", modVersion);
            map.put("mc_version", mcVersion);
            map.put("loader", loader);
            map.put("query_language", queryLanguage);
            map.put("response_language", responseLanguage);
            map.put("stripped_categories", strippedCategories);
            return map;
        }
    }

    public record TriggerBlock(
            boolean explicitPlayerRequest,
            String localEvidenceStatus,
            List<String> insufficiencyReasons,
            boolean searchEnabled,
            boolean searchAllowed,
            TriggerDecision decision) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("explicit_player_request", explicitPlayerRequest);
            map.put("local_evidence_status", localEvidenceStatus);
            map.put("insufficiency_reasons", insufficiencyReasons);
            map.put("search_enabled", searchEnabled);
            map.put("search_allowed", searchAllowed);
            map.put("decision", decision.name());
            return map;
        }
    }

    public record BudgetAccounting(
            int maxSearchCallsPerTurn,
            int maxFetchesPerTurn,
            int searchCalls,
            int pageFetches,
            int modelCalls,
            int cacheHits,
            double estimatedSearchCostUsd,
            double estimatedModelCostUsd,
            MeasurementKind measurementKind) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("max_search_calls_per_turn", maxSearchCallsPerTurn);
            map.put("max_fetches_per_turn", maxFetchesPerTurn);
            map.put("search_calls", searchCalls);
            map.put("page_fetches", pageFetches);
            map.put("model_calls", modelCalls);
            map.put("cache_hits", cacheHits);
            map.put("estimated_search_cost_usd", estimatedSearchCostUsd);
            map.put("estimated_model_cost_usd", estimatedModelCostUsd);
            map.put("measurement_kind", measurementKind.name());
            return map;
        }
    }

    public record LocalAuthoritativeFact(
            String evidenceId,
            String source,
            String status,
            boolean datapackModified,
            String summary) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("evidence_id", evidenceId);
            map.put("source", source);
            map.put("status", status);
            map.put("datapack_modified", datapackModified);
            map.put("summary", summary);
            return map;
        }
    }

    public record VersionMatch(
            String targetMc,
            String targetLoader,
            String targetModVersion,
            String sourceMc,
            String sourceLoader,
            String sourceModVersion,
            MatchLevel matchLevel) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("target_mc", targetMc);
            map.put("target_loader", targetLoader);
            map.put("target_mod_version", targetModVersion);
            map.put("source_mc", sourceMc);
            map.put("source_loader", sourceLoader);
            map.put("source_mod_version", sourceModVersion);
            map.put("match_level", matchLevel.name());
            return map;
        }
    }

    public record ConflictInfo(
            boolean hasConflict,
            String resolution,
            String detail) {

        public ConflictInfo {
            if (!"NONE".equals(resolution) && !"LOCAL_RUNTIME_WINS".equals(resolution)) {
                throw new IllegalArgumentException(
                        "Invariant violated: conflict_with_local.resolution MUST be NONE or LOCAL_RUNTIME_WINS (got "
                                + resolution + ")");
            }
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("has_conflict", hasConflict);
            map.put("resolution", resolution);
            map.put("detail", detail);
            return map;
        }
    }

    public record SanitizationReport(
            boolean injectionDetected,
            List<String> neutralizedPatterns,
            boolean spoilerRedacted,
            List<String> redactedSpoilerIds) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("injection_detected", injectionDetected);
            map.put("neutralized_patterns", neutralizedPatterns);
            map.put("spoiler_redacted", spoilerRedacted);
            map.put("redacted_spoiler_ids", redactedSpoilerIds);
            return map;
        }

        /**
         * Gate 1 Ruling Q1 anti-meta-leak projection for cloud LLM prompts: omits
         * {@code redacted_spoiler_ids} so hidden quest identifiers never leak to the model.
         */
        public Map<String, Object> toLlmSafeMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("injection_detected", injectionDetected);
            map.put("neutralized_patterns", neutralizedPatterns);
            map.put("spoiler_redacted", spoilerRedacted);
            return map;
        }
    }

    public record ExternalEvidence(
            String evidenceId,
            SourceTier sourceTier,
            SourceKind sourceKind,
            String providerOrDomain,
            String sourceUrl,
            String title,
            String sourceLanguage,
            String retrievedAtUtc,
            CacheStatus cacheStatus,
            VersionMatch versionMatch,
            boolean verified,
            boolean untrusted,
            ConflictInfo conflictWithLocal,
            SanitizationReport sanitization,
            String excerptSanitized,
            String citationLabelZh) {

        public ExternalEvidence {
            if (verified) {
                throw new IllegalArgumentException(
                        "Invariant violated: ExternalEvidence.verified MUST always be false");
            }
            if (!untrusted) {
                throw new IllegalArgumentException(
                        "Invariant violated: ExternalEvidence.untrusted MUST always be true");
            }
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("evidence_id", evidenceId);
            map.put("source_tier", sourceTier.name());
            map.put("source_kind", sourceKind.name());
            map.put("provider_or_domain", providerOrDomain);
            map.put("source_url", sourceUrl);
            map.put("title", title);
            map.put("source_language", sourceLanguage);
            map.put("retrieved_at_utc", retrievedAtUtc);
            map.put("cache_status", cacheStatus.name());
            map.put("version_match", versionMatch.toMap());
            map.put("verified", verified);
            map.put("untrusted", untrusted);
            map.put("conflict_with_local", conflictWithLocal.toMap());
            map.put("sanitization", sanitization.toMap());
            map.put("excerpt_sanitized", excerptSanitized);
            map.put("citation_label_zh", citationLabelZh);
            return map;
        }

        /**
         * Projects external evidence for LLM prompt context while enforcing Ruling Q1
         * (strips {@code redacted_spoiler_ids}, retains {@code verified=false}, {@code untrusted=true}).
         */
        public Map<String, Object> toLlmProjectedMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("evidence_id", evidenceId);
            map.put("source_tier", sourceTier.name());
            map.put("source_kind", sourceKind.name());
            map.put("provider_or_domain", providerOrDomain);
            map.put("title", title);
            map.put("source_language", sourceLanguage);
            map.put("cache_status", cacheStatus.name());
            map.put("version_match", versionMatch.toMap());
            map.put("verified", false);
            map.put("untrusted", true);
            map.put("conflict_with_local", conflictWithLocal.toMap());
            map.put("sanitization", sanitization.toLlmSafeMap());
            map.put("excerpt_sanitized", excerptSanitized);
            map.put("citation_label_zh", citationLabelZh);
            return map;
        }
    }

    public record EvidenceEnvelope(
            String schemaVersion,
            String scenarioId,
            String requestId,
            TriggerBlock trigger,
            SanitizedQuery sanitizedQuery,
            BudgetAccounting budgetAccounting,
            List<LocalAuthoritativeFact> localAuthoritativeFacts,
            List<ExternalEvidence> externalEvidence,
            String degradationNoticeZh) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("schema_version", schemaVersion);
            map.put("scenario_id", scenarioId);
            map.put("request_id", requestId);
            map.put("trigger", trigger.toMap());
            map.put("sanitized_query", sanitizedQuery == null ? null : sanitizedQuery.toMap());
            map.put("budget_accounting", budgetAccounting.toMap());
            map.put("local_authoritative_facts",
                    localAuthoritativeFacts.stream().map(LocalAuthoritativeFact::toMap).toList());
            map.put("external_evidence",
                    externalEvidence.stream().map(ExternalEvidence::toMap).toList());
            map.put("degradation_notice_zh", degradationNoticeZh);
            return map;
        }

        /**
         * Projects this envelope into the LLM-bound context JSON payload (Ruling Q1): strips
         * {@code redacted_spoiler_ids[]} and internal audit fields while keeping authoritative
         * local facts and untrusted sanitized external excerpts.
         */
        public Map<String, Object> toLlmPromptContextMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("request_id", requestId);
            map.put("local_authoritative_facts",
                    localAuthoritativeFacts.stream().map(LocalAuthoritativeFact::toMap).toList());
            map.put("external_evidence",
                    externalEvidence.stream().map(ExternalEvidence::toLlmProjectedMap).toList());
            map.put("degradation_notice_zh", degradationNoticeZh);
            return map;
        }
    }

    /**
     * Gate 1 Ruling Q6 connection-test billing guard: rejects search-billing model suffixes
     * ({@code :online}, {@code -search-preview}) during {@code testConnectionAsync} so a simple
     * connectivity ping never triggers paid web search or leaks raw prompt text.
     */
    public static final class ConnectionTestGuard {
        private ConnectionTestGuard() {}

        public record GuardVerdict(boolean allowed, String reasonCode, String noticeZh) {}

        public static GuardVerdict checkModelIdForConnectionTest(String modelId, boolean sendSearchTools) {
            if (sendSearchTools) {
                return new GuardVerdict(
                        false,
                        "CONNECTION_TEST_SEARCH_TOOLS_FORBIDDEN",
                        "连通性测试禁止携带联网搜索工具参数。");
            }
            String normalized = modelId == null ? "" : modelId.trim().toLowerCase(Locale.ROOT);
            if (normalized.endsWith(":online") || normalized.contains(":online")) {
                return new GuardVerdict(
                        false,
                        "CONNECTION_TEST_ONLINE_SUFFIX_BLOCKED",
                        "检测到 :online 后缀：该后缀会导致连通性测试 ping 触发额外联网计费，已拦截。");
            }
            if (normalized.contains("-search-preview") || normalized.endsWith("-search")) {
                return new GuardVerdict(
                        false,
                        "CONNECTION_TEST_SEARCH_MODEL_BLOCKED",
                        "检测到内置搜索预览模型（*-search-preview）：连通性测试已拦截以避免静默联网计费。");
            }
            return new GuardVerdict(true, "OK", "");
        }
    }

    public record CompanionSafeReply(
            String dialogueZh,
            String actionType,
            boolean requiresExplicitIntent) {

        public CompanionSafeReply {
            if (!"NONE".equals(actionType)) {
                throw new IllegalArgumentException(
                        "Invariant violated: external search advice MUST keep action.type=NONE");
            }
            if (!requiresExplicitIntent) {
                throw new IllegalArgumentException(
                        "Invariant violated: requiresExplicitIntent MUST remain true");
            }
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("dialogue_zh", dialogueZh);
            map.put("action", Map.of(
                    "type", actionType,
                    "requires_explicit_intent", requiresExplicitIntent));
            return map;
        }
    }

    public record ObservedLoopbackMetrics(
            int searchCalls,
            int pageFetches,
            int modelCalls,
            int cacheHits,
            int stubServerHttpHits,
            int redirectsBlocked,
            int ssrfTargetsBlocked,
            int authHeadersObservedOnStub,
            int secretTokensObservedOnStub,
            long totalResponseBytesRead,
            long elapsedMs) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("measurement_kind", MeasurementKind.OBSERVED_LOCAL_LOOPBACK.name());
            map.put("search_calls", searchCalls);
            map.put("page_fetches", pageFetches);
            map.put("model_calls", modelCalls);
            map.put("cache_hits", cacheHits);
            map.put("stub_server_http_hits", stubServerHttpHits);
            map.put("redirects_blocked", redirectsBlocked);
            map.put("ssrf_targets_blocked", ssrfTargetsBlocked);
            map.put("auth_headers_observed_on_stub", authHeadersObservedOnStub);
            map.put("secret_tokens_observed_on_stub", secretTokensObservedOnStub);
            map.put("total_response_bytes_read", totalResponseBytesRead);
            map.put("elapsed_ms", elapsedMs);
            return map;
        }
    }

    public record SimulatedBillingMetrics(
            double illustrativeSearchUnitUsd,
            double illustrativeModelTurnUsd,
            double simulatedSearchCostUsd,
            double simulatedModelCostUsd,
            String disclaimer) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("measurement_kind", MeasurementKind.SIMULATED_OFFLINE.name());
            map.put("illustrative_search_unit_usd", illustrativeSearchUnitUsd);
            map.put("illustrative_model_turn_usd", illustrativeModelTurnUsd);
            map.put("simulated_search_cost_usd", simulatedSearchCostUsd);
            map.put("simulated_model_cost_usd", simulatedModelCostUsd);
            map.put("disclaimer", disclaimer);
            return map;
        }
    }

    public record ScenarioResult(
            String scenarioId,
            String title,
            boolean passed,
            List<String> checksPassed,
            List<String> checksFailed,
            ObservedLoopbackMetrics observedLoopbackMetrics,
            SimulatedBillingMetrics simulatedBillingMetrics,
            EvidenceEnvelope evidenceEnvelope,
            CompanionSafeReply safeReply) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("scenario_id", scenarioId);
            map.put("title", title);
            map.put("passed", passed);
            map.put("checks_passed", checksPassed);
            map.put("checks_failed", checksFailed);
            map.put("observed_local_loopback", observedLoopbackMetrics.toMap());
            map.put("simulated_billing_estimate", simulatedBillingMetrics.toMap());
            map.put("evidence_envelope", evidenceEnvelope == null ? null : evidenceEnvelope.toMap());
            map.put("companion_safe_reply", safeReply == null ? null : safeReply.toMap());
            return map;
        }
    }
}
