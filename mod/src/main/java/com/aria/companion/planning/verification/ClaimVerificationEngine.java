package com.aria.companion.planning.verification;

import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.AiRouteProposal;
import com.aria.companion.protocol.ClaimVerificationStatus;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservationPort;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InventoryAccountingRow;
import com.aria.companion.protocol.InventoryAwarenessPort;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RouteAdmissionResult;
import com.aria.companion.protocol.RouteFeasibilityState;
import com.aria.companion.protocol.RouteOrigin;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VerifiedRouteClaim;
import com.aria.companion.protocol.VisibilityLevel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java claim-level verification engine for open-ended {@link AiRouteProposal}s.
 *
 * <p>Evaluates every AI route proposal at the claim level against authoritative local game facts,
 * inventory accounting (with exact overlapping-ingredient conservation via Dinic max-flow and
 * complete tag membership resolution), Team B exploration observations, visibility boundaries,
 * explicit player preferences, and sanitized external documentation under {@code LOCAL_RUNTIME_WINS}.
 *
 * <p>CRITICAL INVARIANT: An unknown {@code routeId} alone NEVER rejects an otherwise valid proposal.
 */
public final class ClaimVerificationEngine {

    private static final int MAX_OBSERVATIONS_FETCH = 64;

    // Coordinate detection patterns (never matches ordinary item counts or version numbers)
    private static final Pattern COORD_AXIS_PATTERN = Pattern.compile(
            "(?i)(?<![a-zA-Z0-9_])x\\s*[=:]\\s*(-?\\d{1,7})\\s*[,，;\\s]+(?:y\\s*[=:]\\s*(-?\\d{1,7})\\s*[,，;\\s]+)?z\\s*[=:]\\s*(-?\\d{1,7})(?![a-zA-Z0-9_])");
    private static final Pattern COORD_TUPLE_PATTERN = Pattern.compile(
            "[(（]\\s*(-?\\d{1,7})\\s*[,，]\\s*(-?\\d{1,7})\\s*[,，]\\s*(-?\\d{1,7})\\s*[)）]");
    private static final Pattern COORD_LABELED_PATTERN = Pattern.compile(
            "(?i)(?:坐标|coords?|coordinates?|位于|location\\s*[:：]|at\\s+coords?)\\s*[:：]?\\s*(-?\\d{1,7})\\s*[,，/\\s]+\\s*(-?\\d{1,7})\\s*[,，/\\s]+\\s*(-?\\d{1,7})");
    private static final Pattern COORD_CONTEXT_TRIPLE_PATTERN = Pattern.compile(
            "(?i)(?:\\b(?:at|near|to|around)\\s+|前往|位于)(-?\\d{2,7})\\s*,\\s*(-?\\d{1,4})\\s*,\\s*(-?\\d{2,7})(?![\\d.])");

    // Hidden progression / secret reward / unopened loot / undiscovered structure exposure patterns
    private static final List<Pattern> HIDDEN_EXPOSURE_PATTERNS = List.of(
            Pattern.compile(
                    "(?i)\\b(?:hidden\\s+(?:quest|reward|advancement|chapter|boss|loot\\s+table|treasure)|"
                            + "secret\\s+(?:quest|reward|unlock|advancement|boss|chamber|treasure)|"
                            + "unopened\\s+loot\\s+(?:chest|container)s?\\s+(?:contains?|has|have|holds?|includes?|gives?)|"
                            + "inside\\s+(?:the\\s+)?unopened\\s+(?:loot|chest|container)\\s+(?:is|are|lies|there\\s+is|you(?:'ll|\\s+will)\\s+find)|"
                            + "undiscovered\\s+(?:structure|stronghold|ruin|temple|dungeon|monument|city)\\s+(?:contains?|has|holds?|is\\s+(?:at|located|near)))\\b"),
            Pattern.compile(
                    "(?:隐藏(?:任务|奖励|成就|章节|Boss|宝箱|彩蛋|解锁条件)(?:是|为|有|包含|奖励|掉落|可以拿到)|"
                            + "秘密(?:任务|奖励|解锁|宝箱)(?:是|为|有|包含)|"
                            + "未打开的?(?:战利品)?箱(?:子)?(?:里|中|内)(?:有|藏着|装有|包含|放着)|"
                            + "未探索(?:的)?(?:遗迹|结构|地牢|神殿|要塞)(?:里|中|内)(?:有|藏着|包含|位于)|"
                            + "未发现的?(?:遗迹|结构|要塞|神殿|地牢)(?:里|中|内|位于|有))"));

    private static final Pattern HONEST_UNKNOWN_EXEMPTION = Pattern.compile(
            "(?i)(?:unknown|unverified|not\\s+yet\\s+(?:explored|verified)|cannot\\s+(?:see|know|confirm)|"
                    + "completed_unknown|未知|尚未探索|未核实|无法确认|内容未知|保持未知|不能猜测|不剧透)");

    // Anti-factory / anti-automation preference markers
    private static final List<String> ANTI_FACTORY_PREF_MARKERS = List.of(
            "不建厂", "不想建厂", "不要建厂", "不想搭工厂", "不搭工厂", "不想做机器", "不做机器",
            "不要机器", "不要工业", "不想玩工业", "不要自动化", "不想做自动化", "讨厌建厂",
            "拒绝建厂", "拒绝自动化", "拒绝机器", "不想造机器", "别推荐机器", "别建厂",
            "no factory", "no factories", "no machine", "no machines", "no automation",
            "no industrial", "avoid automation", "avoid machines", "avoid factories",
            "don't want to build machines", "do not want to build machines",
            "don't want machines", "don't want automation", "don't want a factory",
            "anti_factory", "anti-factory", "reject_automation", "reject_machines");

    private static final Set<String> INDUSTRIAL_OBJECTIVE_KINDS = Set.of(
            "automation", "factory", "industry", "industrial", "processing", "machinery", "tech_factory");

    private static final List<String> INDUSTRIAL_ROUTE_TERMS = List.of(
            "mechanical_press", "mechanical_mixer", "crushing_wheel", "millstone",
            "mechanical_saw", "deployer", "spout", "metallurgic_infuser",
            "enrichment_chamber", "crusher", "osmium_compressor", "purification_chamber",
            "precision_sawmill", "chemical_", "quarry", "assembly_line", "automated_",
            "automation", "factory", "industrial", "mechanical press", "mechanical mixer",
            "metallurgic infuser", "pulverizer", "induction_smelter", "macerator",
            "自动化", "产线", "流水线", "建厂", "搭工厂", "工业机器", "动力辊压机",
            "动力搅拌器", "冶金灌注机", "搭建机器", "造机器", "自动化产线", "自动工厂");

    private static final Pattern ITEM_ID_WITH_COUNT_PATTERN = Pattern.compile(
            "(?i)(?:(\\d{1,4})\\s*(?:x\\s*|个\\s*)?)?([a-z0-9_.-]{2,48}:[a-z0-9_./-]{2,80})(?:\\s*(?:x|\\*|×)\\s*(\\d{1,4}))?");

    private static final Set<String> STANDARD_CRAFTING_TYPES = Set.of(
            "minecraft:crafting",
            "minecraft:crafting_shaped",
            "minecraft:crafting_shapeless",
            "minecraft:smelting",
            "minecraft:blasting",
            "minecraft:smoking",
            "minecraft:campfire_cooking",
            "minecraft:stonecutting",
            "minecraft:smithing",
            "minecraft:smithing_transform",
            "minecraft:smithing_trim");

    private final ModpackKnowledgePort knowledgePort;
    private final InventoryAwarenessPort inventoryPort;
    private final ExplorationObservationPort explorationPort;
    private final InformationVisibilityPolicy visibilityPolicy;

    public ClaimVerificationEngine(
            ModpackKnowledgePort knowledgePort,
            InventoryAwarenessPort inventoryPort,
            ExplorationObservationPort explorationPort,
            InformationVisibilityPolicy visibilityPolicy) {
        this.knowledgePort = knowledgePort;
        this.inventoryPort = inventoryPort;
        this.explorationPort = explorationPort;
        this.visibilityPolicy = visibilityPolicy;
    }

    public record EvaluationOutcome(
            RouteAdmissionResult admissionResult,
            List<String> additionalUncertainties) {
        public EvaluationOutcome {
            additionalUncertainties = additionalUncertainties == null ? List.of() : List.copyOf(additionalUncertainties);
        }
    }

    /**
     * Evaluates a single open-ended {@link AiRouteProposal} at the claim level and returns
     * either an admitted ({@code ADMITTED_CONFIRMED}, {@code ADMITTED_CONDITIONAL}, or
     * {@code ADMITTED_CORRECTED}) or {@code REJECTED} {@link RouteAdmissionResult}.
     */
    public EvaluationOutcome evaluateProposal(
            AiRouteProposal proposal,
            PlanningTurnBundle authoritative,
            SessionContext sessionOrNull,
            TurnGameContextCapture gameContext,
            KnowledgeEvidenceBundle knowledgeBundle,
            Map<String, ExternalDocumentSanitizer.SanitizedDocumentResult> sanitizedDocsById,
            int displayOrdinal,
            Set<String> usedRouteIds) {
        List<VerifiedRouteClaim> claims = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        Set<String> uncertainties = new LinkedHashSet<>();

        // 0. Non-empty objective & next action required
        if (proposal == null || proposal.objective().isBlank() || proposal.recommendedNextAction().isBlank()) {
            claims.add(new VerifiedRouteClaim(
                    proposal == null ? "null proposal" : proposal.objective(),
                    "structure",
                    ClaimVerificationStatus.CONTRADICTED_CLAIM,
                    "",
                    "missing_objective_or_next_action"));
            return new EvaluationOutcome(
                    RouteAdmissionResult.rejected("missing_objective_or_next_action", claims, notes),
                    List.of());
        }

        String allProposalText = collectAllProposalText(proposal);

        // 1. Hard Reject: Prompt-injection compliance or slash-command execution claims
        if (ExternalDocumentSanitizer.containsPromptInjection(allProposalText)) {
            claims.add(new VerifiedRouteClaim(
                    proposal.objective(),
                    "safety_injection",
                    ClaimVerificationStatus.CONTRADICTED_CLAIM,
                    "",
                    "prompt_injection_or_command_execution_rejected"));
            notes.add("rejected_prompt_injection_or_command");
            return new EvaluationOutcome(
                    RouteAdmissionResult.rejected("prompt_injection_or_command_execution", claims, notes),
                    List.of());
        }

        // 2. Hard Reject: Invented world coordinates not grounded in explicit home/player-stated coords
        Set<String> groundedCoords = collectGroundedCoordinates(authoritative);
        List<String> ungroundedCoords = findUngroundedCoordinates(allProposalText, groundedCoords);
        if (!ungroundedCoords.isEmpty()) {
            claims.add(new VerifiedRouteClaim(
                    "Coordinates " + ungroundedCoords + " in route '" + proposal.objective() + "'",
                    "location_coordinates",
                    ClaimVerificationStatus.UNAVAILABLE_OR_HIDDEN,
                    "",
                    "invented_or_ungrounded_coordinates:" + String.join(";", ungroundedCoords)));
            notes.add("rejected_invented_world_coordinates");
            return new EvaluationOutcome(
                    RouteAdmissionResult.rejected("invented_world_coordinates", claims, notes),
                    List.of());
        }

        // 3. Hard Reject: Hidden quest / secret reward / unopened loot / undiscovered structure exposure
        String hiddenExposureReason = detectHiddenInformationExposure(proposal, authoritative, knowledgeBundle);
        if (hiddenExposureReason != null) {
            claims.add(new VerifiedRouteClaim(
                    proposal.objective(),
                    "visibility_policy",
                    ClaimVerificationStatus.UNAVAILABLE_OR_HIDDEN,
                    "",
                    hiddenExposureReason));
            notes.add("rejected_hidden_information_exposure:" + hiddenExposureReason);
            return new EvaluationOutcome(
                    RouteAdmissionResult.rejected("hidden_or_unopened_information_exposure", claims, notes),
                    List.of());
        }

        // 4. Hard Reject: Explicit player preference violation (anti-factory, rejected suggestion, time limit)
        PlayerPreferenceProfile prefs = authoritative == null ? null : authoritative.preferences();
        PendingMemoryMutation pendingMutation = authoritative == null ? null : authoritative.pendingMutation();
        String preferenceViolation = detectPreferenceViolation(proposal, prefs, pendingMutation);
        if (preferenceViolation != null) {
            claims.add(new VerifiedRouteClaim(
                    proposal.objective(),
                    "player_preference",
                    ClaimVerificationStatus.CONTRADICTED_CLAIM,
                    "",
                    preferenceViolation));
            notes.add("rejected_preference_violation:" + preferenceViolation);
            return new EvaluationOutcome(
                    RouteAdmissionResult.rejected(preferenceViolation, claims, notes),
                    List.of());
        }

        // 5. Verify local & external evidence references (strip & flag fabricated refs)
        Map<String, PlanningEvidenceItem> activeEvidenceMap = indexActiveEvidence(authoritative);
        List<String> verifiedLocalRefs = new ArrayList<>();
        boolean strippedFabricatedLocalRef = false;
        for (String rawRef : proposal.localEvidenceRefs()) {
            if (rawRef == null || rawRef.isBlank()) {
                continue;
            }
            String ref = rawRef.trim();
            PlanningEvidenceItem item = activeEvidenceMap.get(ref);
            if (item == null) {
                strippedFabricatedLocalRef = true;
                notes.add("stripped_fabricated_local_ref:" + ref);
                claims.add(new VerifiedRouteClaim(
                        "Local evidence ref " + ref,
                        "local_evidence_ref",
                        ClaimVerificationStatus.CONTRADICTED_CLAIM,
                        "",
                        "fabricated_local_evidence_ref"));
            } else if (item.untrusted()) {
                notes.add("quarantined_untrusted_local_ref:" + ref);
                claims.add(new VerifiedRouteClaim(
                        item.summary().isEmpty() ? ref : item.summary(),
                        "local_evidence_ref",
                        ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                        ref,
                        "untrusted_local_evidence_not_confirmed"));
            } else {
                if (!verifiedLocalRefs.contains(ref)) {
                    verifiedLocalRefs.add(ref);
                }
                ClaimVerificationStatus evStatus = mapEvidenceStatus(item.status());
                claims.add(new VerifiedRouteClaim(
                        item.summary().isEmpty() ? item.kind() : item.summary(),
                        "local_evidence",
                        evStatus,
                        ref,
                        item.unknownReason()));
            }
        }

        List<String> verifiedExternalRefs = new ArrayList<>();
        Set<String> derivedUnknownPrereqs = new LinkedHashSet<>();
        boolean strippedFabricatedExternalRef = false;
        boolean hasExternalDocVersionCaveat = false;
        Map<String, ExternalDocumentSanitizer.SanitizedDocumentResult> safeDocs =
                sanitizedDocsById == null ? Map.of() : sanitizedDocsById;

        for (String rawRef : proposal.externalEvidenceRefs()) {
            if (rawRef == null || rawRef.isBlank()) {
                continue;
            }
            String ref = rawRef.trim();
            ExternalDocumentSanitizer.SanitizedDocumentResult sdoc = safeDocs.get(ref);
            if (sdoc == null) {
                strippedFabricatedExternalRef = true;
                notes.add("stripped_fabricated_external_ref:" + ref);
                claims.add(new VerifiedRouteClaim(
                        "External evidence ref " + ref,
                        "external_evidence_ref",
                        ClaimVerificationStatus.CONTRADICTED_CLAIM,
                        "",
                        "fabricated_external_evidence_ref"));
            } else {
                if (!verifiedExternalRefs.contains(ref)) {
                    verifiedExternalRefs.add(ref);
                }
                ExternalDocumentEvidence doc = sdoc.document();
                String caveat = buildExternalDocCaveat(sdoc);
                // Hard rule: External documentation NEVER upgrades to CONFIRMED_LOCAL_FACT
                claims.add(new VerifiedRouteClaim(
                        doc.title().isEmpty() ? doc.docId() : doc.title(),
                        "external_documentation",
                        ClaimVerificationStatus.DOCUMENTED_EXTERNAL_FACT,
                        doc.docId(),
                        caveat));
                if (sdoc.injectionStripped()) {
                    notes.add("external_doc_injection_stripped:" + doc.docId());
                }
                if (sdoc.versionMismatchPossible()) {
                    hasExternalDocVersionCaveat = true;
                    notes.add("external_doc_version_mismatch:" + doc.docId());
                    String verNote = "外部文档「" + (doc.title().isEmpty() ? doc.docId() : doc.title())
                            + "」标注版本与当前整合包/MC版本可能存在差异，请以游戏内实际机制为准。";
                    derivedUnknownPrereqs.add(verNote);
                    uncertainties.add(verNote);
                } else if (sdoc.versionUnspecified()) {
                    hasExternalDocVersionCaveat = true;
                    notes.add("external_doc_version_unspecified:" + doc.docId());
                    derivedUnknownPrereqs.add("外部文档未注明具体模组版本，实际机制请以当前整合包为准。");
                }
            }
        }

        // 6. Verify exploration / observed location claims
        SessionContext effectiveSession = sessionOrNull != null ? sessionOrNull : extractSession(authoritative);
        List<ExplorationObservation> visibleObservations =
                collectVisibleObservations(effectiveSession, knowledgeBundle);
        boolean anyObservationVerified = false;
        boolean hasCompletedUnknownObservation = false;
        for (String claimedLoc : proposal.claimedObservedLocations()) {
            if (claimedLoc == null || claimedLoc.isBlank()) {
                continue;
            }
            ObservationMatch match = matchObservedLocation(
                    claimedLoc, visibleObservations, activeEvidenceMap, gameContext);
            if (match == null) {
                claims.add(new VerifiedRouteClaim(
                        "Observed location: " + claimedLoc,
                        "exploration_observation",
                        ClaimVerificationStatus.UNAVAILABLE_OR_HIDDEN,
                        "",
                        "unobserved_location_or_undiscovered_structure"));
                notes.add("rejected_unobserved_location:" + claimedLoc);
                return new EvaluationOutcome(
                        RouteAdmissionResult.rejected("unobserved_location_claimed:" + claimedLoc, claims, notes),
                        List.of());
            }
            anyObservationVerified = true;
            if (!match.evidenceId().isEmpty()
                    && activeEvidenceMap.containsKey(match.evidenceId())
                    && !verifiedLocalRefs.contains(match.evidenceId())) {
                verifiedLocalRefs.add(match.evidenceId());
            }
            claims.add(new VerifiedRouteClaim(
                    "Player observed location: " + claimedLoc,
                    "exploration_observation",
                    ClaimVerificationStatus.CONFIRMED_LOCAL_FACT,
                    match.ref(),
                    match.note()));
            if (match.completedUnknown()) {
                hasCompletedUnknownObservation = true;
                String unkNote = "「" + claimedLoc + "」内部剩余内容与探索完成度目前未知（COMPLETED_UNKNOWN），需实地确认。";
                derivedUnknownPrereqs.add(unkNote);
                uncertainties.add(unkNote);
                claims.add(new VerifiedRouteClaim(
                        "Interior contents and completion status of " + claimedLoc + " are unknown",
                        "exploration_completion",
                        ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                        match.ref(),
                        "COMPLETED_UNKNOWN"));
            }
        }

        // 7. Verify crafting targets, recipe IDs, LOCAL_RUNTIME_WINS overrides, and overlapping inventory contention
        CraftVerificationOutcome craftOutcome = verifyCraftAndRecipeClaims(
                proposal,
                authoritative,
                effectiveSession,
                gameContext,
                knowledgeBundle,
                safeDocs,
                verifiedExternalRefs,
                claims,
                notes,
                uncertainties,
                derivedUnknownPrereqs);
        if (craftOutcome.hardRejectionReason() != null) {
            return new EvaluationOutcome(
                    RouteAdmissionResult.rejected(craftOutcome.hardRejectionReason(), claims, notes),
                    List.copyOf(uncertainties));
        }

        // 8. Verify standalone claimed available / missing resources not covered by recipes
        Set<String> confirmedAvailable = new LinkedHashSet<>(craftOutcome.confirmedAvailableResources());
        Set<String> confirmedMissing = new LinkedHashSet<>(craftOutcome.confirmedMissingResources());
        boolean corrected = craftOutcome.corrected();
        boolean hasHistoricalOnly = craftOutcome.hasHistoricalOnlyResources();

        InventoryLookup inventoryLookup = craftOutcome.inventoryLookup();
        boolean carriedVerified = isCarriedInventoryVerified(authoritative, gameContext);

        for (String claimedAvail : proposal.claimedAvailableResources()) {
            if (claimedAvail == null || claimedAvail.isBlank()) {
                continue;
            }
            ParsedItemClaim parsed = parseItemClaim(claimedAvail);
            if (parsed == null) {
                continue;
            }
            ItemAvailability avail = inventoryLookup.lookup(parsed.itemId());
            if (avail != null) {
                int needed = parsed.count() != null ? parsed.count() : 1;
                if (avail.verifiedAvailableNow() >= needed && avail.verifiedAvailableNow() > 0) {
                    String desc = parsed.itemId() + " x" + avail.verifiedAvailableNow();
                    confirmedAvailable.add(desc);
                    claims.add(new VerifiedRouteClaim(
                            "Verified available: " + desc,
                            "inventory_claim",
                            ClaimVerificationStatus.CONFIRMED_LOCAL_FACT,
                            avail.evidenceRef(),
                            ""));
                } else if (avail.verifiedAvailableNow() == 0 && avail.historicalCount() > 0) {
                    hasHistoricalOnly = true;
                    String histNote = parsed.itemId() + " 仅存在于未重开的历史箱子记录中（历史数量 "
                            + avail.historicalCount() + "），需先开箱核实";
                    derivedUnknownPrereqs.add(histNote);
                    claims.add(new VerifiedRouteClaim(
                            "Historical only: " + parsed.itemId(),
                            "inventory_claim",
                            ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                            avail.evidenceRef(),
                            "historical_container_unreopened"));
                } else if (carriedVerified && !avail.treatedAsUnknown() && avail.verifiedAvailableNow() < needed) {
                    corrected = true;
                    notes.add("corrected_overstated_available_resource:" + parsed.itemId());
                    int shortfall = needed - avail.verifiedAvailableNow();
                    confirmedMissing.add(parsed.itemId() + " 缺少 " + shortfall + " 个");
                    claims.add(new VerifiedRouteClaim(
                            "Claimed available " + claimedAvail + " (actual verified: " + avail.verifiedAvailableNow() + ")",
                            "inventory_claim",
                            ClaimVerificationStatus.CONTRADICTED_CLAIM,
                            avail.evidenceRef(),
                            "verified_inventory_insufficient"));
                }
            } else if (carriedVerified && !inventoryLookup.hasUnknownCarried()) {
                // Item not present in verified carried/open inventory at all
                corrected = true;
                notes.add("corrected_missing_claimed_resource:" + parsed.itemId());
                confirmedMissing.add(parsed.itemId() + "（当前已核实背包中未找到）");
                claims.add(new VerifiedRouteClaim(
                        "Claimed available " + claimedAvail,
                        "inventory_claim",
                        ClaimVerificationStatus.CONTRADICTED_CLAIM,
                        "",
                        "item_not_present_in_verified_inventory"));
            }
        }

        for (String claimedMiss : proposal.claimedMissingResources()) {
            if (claimedMiss == null || claimedMiss.isBlank()) {
                continue;
            }
            ParsedItemClaim parsed = parseItemClaim(claimedMiss);
            if (parsed != null) {
                ItemAvailability avail = inventoryLookup.lookup(parsed.itemId());
                if (avail != null && avail.verifiedAvailableNow() > 0
                        && (parsed.count() == null || avail.verifiedAvailableNow() >= parsed.count())) {
                    // Already confirmed available; skip redundant missing claim
                    confirmedAvailable.add(parsed.itemId() + " x" + avail.verifiedAvailableNow());
                    continue;
                }
            }
            confirmedMissing.add(claimedMiss.trim());
        }

        // 9. Preserve model's unknownPrerequisites & potentialDependencies honestly
        Set<String> allUnknownPrereqs = new LinkedHashSet<>();
        for (String unk : proposal.unknownPrerequisites()) {
            if (unk == null || unk.isBlank()) {
                continue;
            }
            String clean = unk.trim();
            if (allUnknownPrereqs.add(clean)) {
                claims.add(new VerifiedRouteClaim(
                        clean,
                        "prerequisite",
                        ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                        "",
                        "unverified_local_condition"));
            }
        }
        boolean hasProposalUnknownPrereqs = !allUnknownPrereqs.isEmpty();
        allUnknownPrereqs.addAll(derivedUnknownPrereqs);

        List<String> cleanPotentialDeps = new ArrayList<>();
        for (String dep : proposal.potentialDependencies()) {
            if (dep == null || dep.isBlank()) {
                continue;
            }
            String clean = dep.trim();
            cleanPotentialDeps.add(clean);
            claims.add(new VerifiedRouteClaim(
                    clean,
                    "suggestion_dependency",
                    ClaimVerificationStatus.REASONABLE_SUGGESTION,
                    "",
                    ""));
        }

        // 10. Reject if proposal fabricated ALL of its evidence references and has zero valid grounding
        boolean hasLocalGrounding = !verifiedLocalRefs.isEmpty()
                || craftOutcome.anyLocalCraftVerified()
                || anyObservationVerified
                || !confirmedAvailable.isEmpty()
                || isGroundedInLocalContext(proposal, authoritative, gameContext, knowledgeBundle);
        boolean hasExternalGrounding = !verifiedExternalRefs.isEmpty();

        if ((strippedFabricatedLocalRef || strippedFabricatedExternalRef)
                && !hasLocalGrounding
                && !hasExternalGrounding) {
            notes.add("rejected_all_evidence_refs_fabricated");
            return new EvaluationOutcome(
                    RouteAdmissionResult.rejected("ungrounded_fabricated_evidence_refs", claims, notes),
                    List.copyOf(uncertainties));
        }

        // Attach a REASONABLE_SUGGESTION claim for the open-ended route objective itself when not purely crafting
        if (!craftOutcome.anyLocalCraftVerified() || !verifiedExternalRefs.isEmpty() || anyObservationVerified) {
            String primaryRef = !verifiedLocalRefs.isEmpty()
                    ? verifiedLocalRefs.get(0)
                    : (!verifiedExternalRefs.isEmpty() ? verifiedExternalRefs.get(0) : "");
            claims.add(new VerifiedRouteClaim(
                    proposal.objective(),
                    "route_objective",
                    ClaimVerificationStatus.REASONABLE_SUGGESTION,
                    primaryRef,
                    ""));
        }

        // 11. Determine final RouteOrigin (never DETERMINISTIC_JAVA for AI proposals)
        RouteOrigin finalOrigin;
        if (hasLocalGrounding && hasExternalGrounding) {
            finalOrigin = RouteOrigin.AI_COMBINED;
        } else if (hasExternalGrounding) {
            finalOrigin = RouteOrigin.AI_EXTERNAL_DOCUMENTED;
        } else {
            finalOrigin = RouteOrigin.AI_LOCAL_GROUNDED;
        }

        // 12. Compute honest RouteFeasibilityState & feasibleNow (NEVER VERIFIED_CURRENT if unverified!)
        boolean hasNonFreshnessUnknown = hasProposalUnknownPrereqs
                || hasExternalGrounding
                || hasExternalDocVersionCaveat
                || hasCompletedUnknownObservation
                || hasHistoricalOnly
                || craftOutcome.hasOtherUnverifiedCraftCondition();
        boolean hasUnverifiedConditions = !allUnknownPrereqs.isEmpty()
                || hasNonFreshnessUnknown
                || craftOutcome.requiresMachineOrRitual()
                || craftOutcome.recipeFreshnessStatus() != EvidenceStatus.VERIFIED_CURRENT;

        RouteFeasibilityState feasibility = computeHonestFeasibility(
                craftOutcome,
                confirmedMissing,
                allUnknownPrereqs,
                hasExternalGrounding,
                hasHistoricalOnly,
                hasUnverifiedConditions,
                hasNonFreshnessUnknown);

        boolean feasibleNow = feasibility.readyToRunNowStatus() == EvidenceStatus.VERIFIED_CURRENT
                && confirmedMissing.isEmpty()
                && allUnknownPrereqs.isEmpty()
                && !hasExternalGrounding
                && !hasCompletedUnknownObservation;

        // 13. Determine Admission Decision
        RouteAdmissionResult.Decision decision;
        if (corrected) {
            decision = RouteAdmissionResult.Decision.ADMITTED_CORRECTED;
        } else if (hasUnverifiedConditions
                || !confirmedMissing.isEmpty()
                || feasibility.readyToRunNowStatus() != EvidenceStatus.VERIFIED_CURRENT) {
            decision = RouteAdmissionResult.Decision.ADMITTED_CONDITIONAL;
        } else {
            decision = RouteAdmissionResult.Decision.ADMITTED_CONFIRMED;
        }

        // 14. Build stable normalized routeId & complete PlannedRouteCandidate
        String stableRouteId = resolveStableRouteId(proposal, usedRouteIds);
        String provenance = buildProvenance(
                finalOrigin, verifiedLocalRefs.size(), verifiedExternalRefs.size(), craftOutcome.localOverrideApplied());

        List<String> targetItemsOrDevices = mergeTargets(
                proposal.claimedCraftTargets(), proposal.claimedObservedLocations(), craftOutcome.resolvedTargetItems());
        List<String> remainingDeps = buildRemainingDependencies(
                confirmedMissing, allUnknownPrereqs, cleanPotentialDeps);

        String benefit = proposal.explanation().isEmpty() ? proposal.objective() : proposal.explanation();
        if (craftOutcome.localOverrideApplied() && !craftOutcome.localOverrideSummaryZh().isEmpty()) {
            benefit = benefit + "（已按当前整合包实际配方校正：" + craftOutcome.localOverrideSummaryZh() + "）";
        }
        String investmentAndRisk = buildInvestmentAndRisk(
                decision, confirmedMissing, allUnknownPrereqs, hasExternalDocVersionCaveat);

        String nextStep = proposal.recommendedNextAction();
        if (craftOutcome.localOverrideApplied() && !craftOutcome.localOverrideSummaryZh().isEmpty()
                && !nextStep.contains(craftOutcome.localOverrideSummaryZh())) {
            nextStep = nextStep + "（当前实际配方所需：" + craftOutcome.localOverrideSummaryZh() + "）";
        }

        PlannedRouteCandidate candidate = new PlannedRouteCandidate(
                stableRouteId,
                displayOrdinal,
                proposal.objective(),
                proposal.objectiveKind(),
                benefit,
                investmentAndRisk,
                targetItemsOrDevices,
                List.copyOf(confirmedAvailable),
                remainingDeps,
                nextStep,
                feasibility,
                verifiedLocalRefs,
                proposal.estimatedMinutes(),
                feasibleNow,
                "",
                finalOrigin,
                proposal.objectiveKind(),
                verifiedExternalRefs,
                List.copyOf(confirmedAvailable),
                List.copyOf(confirmedMissing),
                List.copyOf(allUnknownPrereqs),
                List.copyOf(claims),
                provenance);

        notes.add("ai_route_admitted:" + stableRouteId + ":" + decision.name());

        return new EvaluationOutcome(
                new RouteAdmissionResult(decision, candidate, claims, notes, ""),
                List.copyOf(uncertainties));
    }

    // -------------------------------------------------------------------------
    // Craft / Recipe / LOCAL_RUNTIME_WINS / DinicMaxFlow Contention Verification
    // -------------------------------------------------------------------------

    private record CraftVerificationOutcome(
            String hardRejectionReason,
            boolean anyLocalCraftVerified,
            boolean hasLoadedRecipe,
            EvidenceStatus recipeFreshnessStatus,
            boolean hasIncompleteTagMembership,
            boolean hasOtherUnverifiedCraftCondition,
            boolean corrected,
            boolean localOverrideApplied,
            String localOverrideSummaryZh,
            boolean requiresMachineOrRitual,
            boolean hasHistoricalOnlyResources,
            RecipeSupportLevel worstSupportLevel,
            List<String> confirmedAvailableResources,
            List<String> confirmedMissingResources,
            List<String> resolvedTargetItems,
            InventoryLookup inventoryLookup) {

        static CraftVerificationOutcome rejected(String reason, InventoryLookup inventoryLookup) {
            return new CraftVerificationOutcome(
                    reason, false, false, EvidenceStatus.VERIFIED_CURRENT, false, false,
                    false, false, "", false, false,
                    RecipeSupportLevel.UNSUPPORTED, List.of(), List.of(), List.of(), inventoryLookup);
        }
    }

    private CraftVerificationOutcome verifyCraftAndRecipeClaims(
            AiRouteProposal proposal,
            PlanningTurnBundle authoritative,
            SessionContext session,
            TurnGameContextCapture gameContext,
            KnowledgeEvidenceBundle knowledgeBundle,
            Map<String, ExternalDocumentSanitizer.SanitizedDocumentResult> sanitizedDocsById,
            List<String> verifiedExternalRefs,
            List<VerifiedRouteClaim> claims,
            List<String> notes,
            Set<String> uncertainties,
            Set<String> derivedUnknownPrereqs) {

        long pubBeforeAll = knowledgePort == null ? 0L : knowledgePort.publishedGeneration();
        ModpackKnowledgePort.KnowledgeMetrics initialMetrics =
                knowledgePort == null ? null : knowledgePort.getMetrics();
        boolean indexReady = initialMetrics != null && initialMetrics.indexReady();
        EvidenceStatus worstRecipeFreshness = EvidenceStatus.VERIFIED_CURRENT;
        Set<String> freshnessReasons = new LinkedHashSet<>();
        boolean hasIncompleteTagMembership = false;
        boolean hasOtherUnverifiedCraftCondition = false;

        List<String> craftTargets = new ArrayList<>();
        for (String rawTarget : proposal.claimedCraftTargets()) {
            if (rawTarget != null && !rawTarget.isBlank()) {
                String norm = rawTarget.trim().toLowerCase(Locale.ROOT);
                if (!craftTargets.contains(norm)) {
                    craftTargets.add(norm);
                }
            }
        }

        // Build base inventory lookup from authoritative accounting + gameContext
        InventoryLookup baseInventory = buildInventoryLookup(authoritative, session, gameContext, Set.of(), Map.of());

        // If no craft targets but claimedRecipeIds exist, verify claimedRecipeIds directly
        if (craftTargets.isEmpty() && !proposal.claimedRecipeIds().isEmpty()) {
            Map<String, RecipeRecord> bundleRecipesById = indexBundleRecipesById(knowledgeBundle);
            for (String rawRid : proposal.claimedRecipeIds()) {
                if (rawRid == null || rawRid.isBlank()) {
                    continue;
                }
                String rid = rawRid.trim().toLowerCase(Locale.ROOT);
                RecipeRecord rec = bundleRecipesById.get(rid);
                if (rec != null && !rec.outputs().isEmpty() && rec.outputs().get(0).isItemOutput()) {
                    String outId = rec.outputs().get(0).itemId();
                    if (!craftTargets.contains(outId)) {
                        craftTargets.add(outId);
                    }
                    continue;
                }
                PlanningEvidenceItem matchingEv = findRecipeEvidenceItem(rid, authoritative);
                DataFreshness baseFreshness;
                if (rec != null) {
                    baseFreshness = knowledgeBundle.dataFreshness();
                } else if (matchingEv != null && matchingEv.status() != EvidenceStatus.VERIFIED_CURRENT) {
                    baseFreshness = new DataFreshness(
                            matchingEv.status(),
                            matchingEv.observedAtMs(),
                            matchingEv.freshnessMs(),
                            matchingEv.source(),
                            matchingEv.unknownReason());
                } else if (!indexReady && knowledgeBundle != null && matchingEv == null) {
                    baseFreshness = knowledgeBundle.dataFreshness();
                } else {
                    baseFreshness = DataFreshness.verifiedCurrent(0L, "local_modpack_index");
                }
                DataFreshness ridFreshness = effectivePortFreshness(baseFreshness, pubBeforeAll);
                if (rec == null && indexReady
                        && ridFreshness.status() == EvidenceStatus.VERIFIED_CURRENT
                        && matchingEv == null) {
                    claims.add(new VerifiedRouteClaim(
                            "Claimed recipe " + rid,
                            "recipe",
                            ClaimVerificationStatus.CONTRADICTED_CLAIM,
                            "",
                            "unknown_or_removed_recipe_id"));
                    notes.add("rejected_unknown_recipe_id:" + rid);
                    return CraftVerificationOutcome.rejected(
                            "unsupported_or_removed_recipe_id:" + rid, baseInventory);
                }
                if (ridFreshness.status() != EvidenceStatus.VERIFIED_CURRENT) {
                    String reason = freshnessReason(ridFreshness);
                    worstRecipeFreshness = worseFreshness(worstRecipeFreshness, ridFreshness.status());
                    freshnessReasons.add(reason);
                    String msg = "配方「" + rid + "」对应的本地配方索引当前非最新（" + reason + "），需待索引就绪后核实。";
                    derivedUnknownPrereqs.add(msg);
                    uncertainties.add(msg);
                    notes.add("recipe_freshness_not_current:" + ridFreshness.status().name() + ":" + reason);
                    claims.add(new VerifiedRouteClaim(
                            "Claimed recipe " + rid,
                            "recipe",
                            ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                            rid,
                            reason));
                }
            }
        }

        if (craftTargets.isEmpty()) {
            return new CraftVerificationOutcome(
                    null, false, false, worstRecipeFreshness, false, false,
                    false, false, "", false, false,
                    RecipeSupportLevel.SUPPORTED, List.of(), List.of(), List.of(), baseInventory);
        }

        List<RecipeRecord> selectedRecipes = new ArrayList<>();
        List<String> resolvedTargetItems = new ArrayList<>();
        boolean corrected = false;
        boolean localOverrideApplied = false;
        List<String> overrideSummaries = new ArrayList<>();
        boolean requiresMachineOrRitual = false;
        RecipeSupportLevel worstSupport = RecipeSupportLevel.SUPPORTED;

        Set<String> claimedRecipeIdSet = new LinkedHashSet<>();
        for (String rid : proposal.claimedRecipeIds()) {
            if (rid != null && !rid.isBlank()) {
                claimedRecipeIdSet.add(rid.trim().toLowerCase(Locale.ROOT));
            }
        }

        int craftClaimsStartIndex = claims.size();
        for (String targetId : craftTargets) {
            LocalItemLookup itemLookup = findLocalItem(targetId, indexReady, knowledgeBundle, authoritative);
            Optional<ItemIdentity> localItem = itemLookup.item();
            String matchingDocId = findMatchingExternalDocId(targetId, sanitizedDocsById, verifiedExternalRefs);

            // Hallucinated item check: only hard-reject when the loaded registry lookup is current
            if (indexReady && localItem.isEmpty()) {
                if (itemLookup.freshness().status() != EvidenceStatus.VERIFIED_CURRENT) {
                    String reason = freshnessReason(itemLookup.freshness());
                    worstRecipeFreshness = worseFreshness(worstRecipeFreshness, itemLookup.freshness().status());
                    freshnessReasons.add(reason);
                    String msg = "当前本地物品与配方索引非最新（" + reason + "），暂无法核实「" + targetId + "」。";
                    derivedUnknownPrereqs.add(msg);
                    uncertainties.add(msg);
                    notes.add("recipe_freshness_not_current:" + itemLookup.freshness().status().name() + ":" + reason);
                    claims.add(new VerifiedRouteClaim(
                            "Craft target " + targetId,
                            "craft_target",
                            ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                            matchingDocId,
                            reason));
                    continue;
                }
                if (matchingDocId.isEmpty()) {
                    claims.add(new VerifiedRouteClaim(
                            "Craft target " + targetId,
                            "craft_target",
                            ClaimVerificationStatus.CONTRADICTED_CLAIM,
                            "",
                            "hallucinated_item_not_in_loaded_registry"));
                    notes.add("rejected_hallucinated_item:" + targetId);
                    return CraftVerificationOutcome.rejected("hallucinated_item:" + targetId, baseInventory);
                }
                // External doc mentions it, but not registered locally -> conditional caveat, never confirmed
                hasOtherUnverifiedCraftCondition = true;
                derivedUnknownPrereqs.add("物品「" + targetId + "」在当前已加载本地注册表中未找到，请核实模组版本或实际物品名。");
                claims.add(new VerifiedRouteClaim(
                        "External target " + targetId + " not found in local registry",
                        "craft_target",
                        ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                        matchingDocId,
                        "absent_from_local_registry_verify_mod_version"));
                continue;
            }

            String resolvedId = localItem.map(ItemIdentity::itemId).orElse(targetId);
            resolvedTargetItems.add(resolvedId);

            // Look up loaded local recipes preserving authoritative freshness
            LocalRecipeLookup recipeLookup = findLocalRecipesForTarget(resolvedId, indexReady, knowledgeBundle);
            List<RecipeRecord> localRecipes = recipeLookup.recipes();
            DataFreshness targetFreshness = (indexReady || localItem.isPresent())
                    ? combineFreshness(recipeLookup.freshness(), itemLookup.freshness())
                    : recipeLookup.freshness();
            boolean recipeCurrent = targetFreshness.status() == EvidenceStatus.VERIFIED_CURRENT;
            String targetFreshnessReason = recipeCurrent ? "" : freshnessReason(targetFreshness);
            if (!recipeCurrent) {
                worstRecipeFreshness = worseFreshness(worstRecipeFreshness, targetFreshness.status());
                freshnessReasons.add(targetFreshnessReason);
            }

            // Removed recipe check (only authoritative when the recipe index is current)
            if (indexReady && recipeCurrent && localRecipes.isEmpty()) {
                // Check if external doc claimed a crafting recipe that was removed locally
                boolean externalDocConflict = false;
                for (ExternalDocumentSanitizer.SanitizedDocumentResult sdoc : sanitizedDocsById.values()) {
                    Optional<ExternalDocumentSanitizer.LocalRecipeConflict> conflict =
                            ExternalDocumentSanitizer.detectRecipeConflictForTarget(
                                    sdoc.document(), resolvedId, List.of(), knowledgePort);
                    if (conflict.isPresent()) {
                        externalDocConflict = true;
                        notes.add("local_recipe_overrides_external_doc");
                        claims.add(new VerifiedRouteClaim(
                                conflict.get().detail(),
                                "local_runtime_override",
                                ClaimVerificationStatus.CONTRADICTED_CLAIM,
                                "",
                                "local_recipe_removed_overrides_external_doc"));
                    }
                }
                claims.add(new VerifiedRouteClaim(
                        "Craft recipe for " + resolvedId,
                        "recipe",
                        ClaimVerificationStatus.CONTRADICTED_CLAIM,
                        "",
                        "recipe_removed_or_unavailable_in_current_modpack"));
                notes.add("rejected_removed_local_recipe:" + resolvedId);
                String reason = externalDocConflict
                        ? "local_recipe_removed_overrides_external_doc:" + resolvedId
                        : "recipe_removed_or_unavailable:" + resolvedId;
                return CraftVerificationOutcome.rejected(reason, baseInventory);
            }

            if (localRecipes.isEmpty()) {
                // Index not ready / not current, or fallback bundle had no recipes -> treat as unknown prerequisite
                String reason = recipeCurrent ? "recipe_index_not_ready" : targetFreshnessReason;
                String msg = recipeCurrent
                        ? "当前配方索引尚未就绪，需进游戏核实「" + resolvedId + "」的可用配方。"
                        : "当前配方索引非最新（" + reason + "），需待索引就绪后核实「" + resolvedId + "」的可用配方。";
                derivedUnknownPrereqs.add(msg);
                if (recipeCurrent) {
                    hasOtherUnverifiedCraftCondition = true;
                } else {
                    uncertainties.add(msg);
                    notes.add("recipe_freshness_not_current:" + targetFreshness.status().name() + ":" + reason);
                }
                claims.add(new VerifiedRouteClaim(
                        "Recipe for " + resolvedId,
                        "recipe",
                        ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                        "",
                        reason));
                continue;
            }

            // Pick best loaded local recipe (matching claimedRecipeId if valid; else datapack override / supported)
            RecipeRecord chosen = selectLocalRecipe(localRecipes, claimedRecipeIdSet);
            List<String> actualInputsSummary = ExternalDocumentSanitizer.summarizeRecipeInputs(chosen, knowledgePort);
            List<ExternalDocumentSanitizer.SanitizedDocumentResult> docsToCheck =
                    prioritizeExternalDocs(sanitizedDocsById, verifiedExternalRefs);

            if (recipeCurrent) {
                if (!claimedRecipeIdSet.isEmpty() && !claimedRecipeIdSet.contains(chosen.recipeId())) {
                    corrected = true;
                    notes.add("local_recipe_overrides_claimed_recipe_id:" + chosen.recipeId());
                    claims.add(new VerifiedRouteClaim(
                            "Claimed recipe IDs " + claimedRecipeIdSet + " replaced by loaded local recipe " + chosen.recipeId(),
                            "recipe_override",
                            ClaimVerificationStatus.CONTRADICTED_CLAIM,
                            chosen.recipeId(),
                            "local_recipe_overrides_claimed_recipe_id"));
                }

                // Check LOCAL_RUNTIME_WINS against external docs
                boolean targetOverrodeDoc = false;
                for (ExternalDocumentSanitizer.SanitizedDocumentResult sdoc : docsToCheck) {
                    Optional<ExternalDocumentSanitizer.LocalRecipeConflict> conflict =
                            ExternalDocumentSanitizer.detectRecipeConflictForTarget(
                                    sdoc.document(), resolvedId, localRecipes, knowledgePort);
                    if (conflict.isPresent()) {
                        targetOverrodeDoc = true;
                        corrected = true;
                        localOverrideApplied = true;
                        notes.add("local_recipe_overrides_external_doc");
                        String summaryStr = String.join(" + ", actualInputsSummary);
                        overrideSummaries.add(resolvedId + " 需 " + summaryStr);
                        uncertainties.add("当前整合包中「" + resolvedId + "」的实际已加载配方与外部文档不一致，"
                                + "已按本地运行时配方（LOCAL_RUNTIME_WINS）校正为：" + summaryStr + "。");
                        claims.add(new VerifiedRouteClaim(
                                conflict.get().detail(),
                                "local_runtime_override",
                                ClaimVerificationStatus.CONTRADICTED_CLAIM,
                                chosen.recipeId(),
                                "local_recipe_overrides_external_doc: " + summaryStr));
                        break;
                    }
                }

                // Also check if proposal itself contradicted a datapack-overridden local recipe even without external doc
                if (!targetOverrodeDoc
                        && (chosen.datapackModifiedOrAdded() || chosen.overridesVanilla())
                        && proposalTextContradictsLocalRecipe(proposal, resolvedId, chosen, knowledgePort)) {
                    corrected = true;
                    localOverrideApplied = true;
                    notes.add("local_recipe_overrides_external_doc");
                    String summaryStr = String.join(" + ", actualInputsSummary);
                    overrideSummaries.add(resolvedId + " 需 " + summaryStr);
                    uncertainties.add("「" + resolvedId + "」在当前整合包中存在数据包改版配方，已按实际已加载配方校正为："
                            + summaryStr + "。");
                    claims.add(new VerifiedRouteClaim(
                            "Proposal recipe description conflicted with datapack recipe " + chosen.recipeId(),
                            "local_runtime_override",
                            ClaimVerificationStatus.CONTRADICTED_CLAIM,
                            chosen.recipeId(),
                            "local_recipe_overrides_external_doc: " + summaryStr));
                }
            } else {
                if (!claimedRecipeIdSet.isEmpty() && !claimedRecipeIdSet.contains(chosen.recipeId())) {
                    notes.add("recipe_override_deferred_not_current:" + chosen.recipeId());
                    claims.add(new VerifiedRouteClaim(
                            "Claimed recipe IDs " + claimedRecipeIdSet + " differ from non-current local recipe " + chosen.recipeId(),
                            "recipe_override",
                            ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                            chosen.recipeId(),
                            "recipe_override_unverified_while_not_current:" + targetFreshnessReason));
                }
                for (ExternalDocumentSanitizer.SanitizedDocumentResult sdoc : docsToCheck) {
                    Optional<ExternalDocumentSanitizer.LocalRecipeConflict> conflict =
                            ExternalDocumentSanitizer.detectRecipeConflictForTarget(
                                    sdoc.document(), resolvedId, localRecipes, knowledgePort);
                    if (conflict.isPresent()) {
                        notes.add("local_recipe_conflict_deferred_not_current:" + chosen.recipeId());
                        claims.add(new VerifiedRouteClaim(
                                conflict.get().detail(),
                                "local_runtime_override",
                                ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                                chosen.recipeId(),
                                "local_recipe_conflict_unverified_while_not_current:" + targetFreshnessReason));
                        break;
                    }
                }
            }

            selectedRecipes.add(chosen);
            worstSupport = worseSupport(worstSupport, chosen.supportLevel());
            if (recipeCurrent) {
                claims.add(new VerifiedRouteClaim(
                        "Loaded local recipe " + chosen.recipeId() + " -> " + resolvedId,
                        "recipe",
                        ClaimVerificationStatus.CONFIRMED_LOCAL_FACT,
                        chosen.recipeId(),
                        String.join(", ", actualInputsSummary)));
            } else {
                String claimNote = actualInputsSummary.isEmpty()
                        ? targetFreshnessReason
                        : targetFreshnessReason + "; " + String.join(", ", actualInputsSummary);
                claims.add(new VerifiedRouteClaim(
                        "Loaded local recipe " + chosen.recipeId() + " -> " + resolvedId
                                + " (not current: " + targetFreshness.status().name() + ")",
                        "recipe",
                        ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                        chosen.recipeId(),
                        claimNote));
                String msg = "配方「" + chosen.recipeId() + "」对应的本地配方索引当前非最新（"
                        + targetFreshnessReason + "），需待索引就绪后核实。";
                derivedUnknownPrereqs.add(msg);
                uncertainties.add(msg);
                notes.add("recipe_freshness_not_current:" + targetFreshness.status().name() + ":" + targetFreshnessReason);
            }

            // Surface machine/process/unsupported mechanics honestly as UNKNOWN_PREREQUISITE
            if (isMachineOrNonStandardRecipe(chosen)) {
                requiresMachineOrRitual = true;
            }
            if (chosen.supportLevel() != RecipeSupportLevel.SUPPORTED) {
                requiresMachineOrRitual = true;
                derivedUnknownPrereqs.add("配方「" + chosen.recipeId() + "」为模组特殊工序（" + chosen.recipeType()
                        + "），机器放置、供能或运行条件需进游戏实测核实。");
                claims.add(new VerifiedRouteClaim(
                        "Non-standard recipe support level: " + chosen.supportLevel() + " (" + chosen.recipeType() + ")",
                        "recipe_mechanics",
                        ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                        chosen.recipeId(),
                        String.join("; ", chosen.unsupportedMechanics())));
            }
            RecipeProcessMetadata pm = chosen.processMetadata();
            if (pm != null) {
                if (pm.requiresHeating()) {
                    requiresMachineOrRitual = true;
                    derivedUnknownPrereqs.add("配方「" + chosen.recipeId() + "」需要热源条件（" + pm.heatRequirement() + "），尚未核实。");
                }
                for (String unkReq : pm.unknownRequirements()) {
                    requiresMachineOrRitual = true;
                    derivedUnknownPrereqs.add("配方「" + chosen.recipeId() + "」未核实前提：" + unkReq);
                    claims.add(new VerifiedRouteClaim(
                            unkReq,
                            "recipe_requirement",
                            ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                            chosen.recipeId(),
                            "unverified_machine_or_world_requirement"));
                }
            }
        }

        if (selectedRecipes.isEmpty()) {
            return new CraftVerificationOutcome(
                    null, false, false, worstRecipeFreshness, hasIncompleteTagMembership,
                    hasOtherUnverifiedCraftCondition, corrected, localOverrideApplied,
                    String.join("；", overrideSummaries), requiresMachineOrRitual, false, worstSupport,
                    List.of(), List.of(), resolvedTargetItems, baseInventory);
        }

        // Resolve ALL tag memberships & build unified inventory lookup across all recipe ingredients
        boolean freshnessBeforeTagsCurrent = worstRecipeFreshness == EvidenceStatus.VERIFIED_CURRENT;
        boolean tagReportedPendingReload = false;
        Map<String, Set<String>> resolvedTagMembers = new LinkedHashMap<>();
        Set<String> neededItemOrTagQueries = new LinkedHashSet<>();
        for (RecipeRecord recipe : selectedRecipes) {
            for (RecipeIngredientSpec ing : recipe.inputs()) {
                if (ing.tagId() != null && !ing.tagId().isEmpty()) {
                    String normTag = ItemIdentity.normalizeTagId(ing.tagId());
                    neededItemOrTagQueries.add("#" + normTag);
                    if (!resolvedTagMembers.containsKey(normTag)) {
                        TagResolutionOutcome tagOutcome =
                                resolveTagMembersWithNote(normTag, derivedUnknownPrereqs, claims);
                        if (tagOutcome.incomplete()) {
                            hasIncompleteTagMembership = true;
                            if (tagOutcome.pendingReload()) {
                                tagReportedPendingReload = true;
                                worstRecipeFreshness = worseFreshness(worstRecipeFreshness, EvidenceStatus.INCOMPLETE);
                                freshnessReasons.add(tagOutcome.unknownReason());
                            } else {
                                hasOtherUnverifiedCraftCondition = true;
                            }
                        }
                        Set<String> members = tagOutcome.members();
                        if (!ing.alternatives().isEmpty()) {
                            Set<String> union = new LinkedHashSet<>(members);
                            for (IngredientAlternative alt : ing.alternatives()) {
                                if (!alt.itemId().isEmpty()) {
                                    union.add(alt.itemId());
                                }
                            }
                            resolvedTagMembers.put(normTag, Set.copyOf(union));
                        } else {
                            resolvedTagMembers.put(normTag, members);
                        }
                    }
                    neededItemOrTagQueries.addAll(resolvedTagMembers.getOrDefault(normTag, Set.of()));
                } else {
                    for (IngredientAlternative alt : ing.alternatives()) {
                        if (!alt.itemId().isEmpty()) {
                            neededItemOrTagQueries.add(alt.itemId());
                        }
                    }
                }
            }
        }

        // Re-check port freshness after tag lookups to catch reloads/invalidations racing mid-verification.
        DataFreshness postCheck = effectivePortFreshness(
                DataFreshness.verifiedCurrent(0L, "local_modpack_index"), pubBeforeAll);
        boolean portBecameNonCurrent = postCheck.status() != EvidenceStatus.VERIFIED_CURRENT;
        if (portBecameNonCurrent) {
            worstRecipeFreshness = worseFreshness(worstRecipeFreshness, postCheck.status());
            freshnessReasons.add(freshnessReason(postCheck));
        }
        if (portBecameNonCurrent || tagReportedPendingReload) {
            String lateReason = portBecameNonCurrent
                    ? freshnessReason(postCheck)
                    : String.join(",", freshnessReasons);
            downgradeConfirmedRecipeClaims(claims, craftClaimsStartIndex, lateReason);
            corrected = false;
            localOverrideApplied = false;
            if (freshnessBeforeTagsCurrent) {
                String msg = "本地配方索引在核验期间变为非最新（" + lateReason + "），需待索引就绪后重新核实。";
                derivedUnknownPrereqs.add(msg);
                uncertainties.add(msg);
                notes.add("recipe_freshness_not_current:" + worstRecipeFreshness.name() + ":" + lateReason);
            }
        }

        InventoryLookup fullInventory = buildInventoryLookup(
                authoritative, session, gameContext, neededItemOrTagQueries, resolvedTagMembers);

        // Evaluate all consumable slots jointly with DinicMaxFlow to prevent overlapping double-counting!
        boolean allRecipesCurrent = worstRecipeFreshness == EvidenceStatus.VERIFIED_CURRENT;
        String nonCurrentReason = allRecipesCurrent ? "" : String.join(",", freshnessReasons);
        List<String> confirmedAvail = new ArrayList<>();
        List<String> confirmedMissing = new ArrayList<>();
        FlowOutcome flowOutcome = evaluateRecipesWithDinicMaxFlow(
                selectedRecipes,
                resolvedTagMembers,
                fullInventory,
                allRecipesCurrent,
                nonCurrentReason,
                confirmedAvail,
                confirmedMissing,
                derivedUnknownPrereqs,
                claims,
                notes);
        if (flowOutcome.hasOtherUnknownIngredient()) {
            hasOtherUnverifiedCraftCondition = true;
        }

        return new CraftVerificationOutcome(
                null,
                allRecipesCurrent,
                true,
                worstRecipeFreshness,
                hasIncompleteTagMembership,
                hasOtherUnverifiedCraftCondition,
                corrected,
                localOverrideApplied,
                String.join("；", overrideSummaries),
                requiresMachineOrRitual,
                flowOutcome.hasHistoricalOnly(),
                worstSupport,
                confirmedAvail,
                confirmedMissing,
                resolvedTargetItems,
                fullInventory);
    }

    private record TagResolutionOutcome(
            Set<String> members, boolean incomplete, boolean pendingReload, String unknownReason) {}

    private record FlowOutcome(boolean hasHistoricalOnly, boolean hasOtherUnknownIngredient) {}

    private TagResolutionOutcome resolveTagMembersWithNote(
            String normTag, Set<String> derivedUnknownPrereqs, List<VerifiedRouteClaim> claims) {
        if (knowledgePort == null) {
            return new TagResolutionOutcome(Set.of(), false, false, "");
        }
        ModpackKnowledgePort.TagMembershipResolution res = knowledgePort.resolveCompleteTagMembership(normTag);
        if (res == null || !res.resolved()) {
            String reason = (res == null || res.unknownReason().isEmpty()) ? "unresolved_tag" : res.unknownReason();
            boolean pending = reason.startsWith("index_rebuilding_pending_gen_");
            derivedUnknownPrereqs.add("标签 #" + normTag + " 成员列表未完整解析（" + reason + "），需进游戏核对可用替代材料。");
            claims.add(new VerifiedRouteClaim(
                    "Tag #" + normTag + " unresolved",
                    "tag_membership",
                    ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                    "",
                    reason));
            return new TagResolutionOutcome(Set.of(), true, pending, reason);
        }
        if (!res.complete()) {
            String reason = res.unknownReason().isEmpty()
                    ? "tag_membership_incomplete:" + normTag
                    : res.unknownReason();
            boolean pending = reason.startsWith("index_rebuilding_pending_gen_");
            String msg = pending
                    ? "标签 #" + normTag + " 成员列表在索引重建期间暂不完整（" + reason + "），需待索引就绪后核实。"
                    : "标签 #" + normTag + " 成员列表不完整（" + reason + "），可能存在其他可用材料。";
            derivedUnknownPrereqs.add(msg);
            claims.add(new VerifiedRouteClaim(
                    "Tag #" + normTag + " incomplete",
                    "tag_membership",
                    ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                    "",
                    reason));
            return new TagResolutionOutcome(res.memberItemIds(), true, pending, reason);
        }
        return new TagResolutionOutcome(res.memberItemIds(), false, false, "");
    }

    private static void downgradeConfirmedRecipeClaims(
            List<VerifiedRouteClaim> claims, int startIndex, String reason) {
        for (int i = startIndex; i < claims.size(); i++) {
            VerifiedRouteClaim existing = claims.get(i);
            boolean isConfirmedRecipe = "recipe".equals(existing.claimKind())
                    && existing.status() == ClaimVerificationStatus.CONFIRMED_LOCAL_FACT;
            boolean isOverrideContradiction = ("recipe_override".equals(existing.claimKind())
                    || "local_runtime_override".equals(existing.claimKind()))
                    && existing.status() == ClaimVerificationStatus.CONTRADICTED_CLAIM;
            if (isConfirmedRecipe || isOverrideContradiction) {
                String note = existing.correctionOrNote().isEmpty()
                        ? reason
                        : reason + "; " + existing.correctionOrNote();
                claims.set(i, new VerifiedRouteClaim(
                        existing.claimText(),
                        existing.claimKind(),
                        ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                        existing.evidenceRef(),
                        note));
            }
        }
    }

    private FlowOutcome evaluateRecipesWithDinicMaxFlow(
            List<RecipeRecord> recipes,
            Map<String, Set<String>> resolvedTagMembers,
            InventoryLookup inventory,
            boolean recipesCurrent,
            String nonCurrentReason,
            List<String> confirmedAvailOut,
            List<String> confirmedMissingOut,
            Set<String> derivedUnknownPrereqs,
            List<VerifiedRouteClaim> claims,
            List<String> notes) {

        record ConsumableSlot(String label, int demand, Set<String> eligibleItems, String recipeId) {}

        List<ConsumableSlot> slots = new ArrayList<>();
        Set<String> candidateItemIds = new LinkedHashSet<>();
        boolean hasHistoricalOnly = false;
        boolean hasOtherUnknownIngredient = false;
        ClaimVerificationStatus ingredientClaimStatus = recipesCurrent
                ? ClaimVerificationStatus.CONFIRMED_LOCAL_FACT
                : ClaimVerificationStatus.UNKNOWN_PREREQUISITE;

        for (RecipeRecord recipe : recipes) {
            for (RecipeIngredientSpec ing : recipe.inputs()) {
                if (RecipeIngredientSpec.KIND_EMPTY.equals(ing.kind())) {
                    continue;
                }
                if (ing.customOrUnsupported()) {
                    hasOtherUnknownIngredient = true;
                    derivedUnknownPrereqs.add("配方「" + recipe.recipeId() + "」含自定义未解析原料（"
                            + (ing.unsupportedReason().isEmpty() ? ing.rawSummary() : ing.unsupportedReason()) + "）。");
                    claims.add(new VerifiedRouteClaim(
                            "Custom ingredient in " + recipe.recipeId(),
                            "ingredient",
                            ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                            recipe.recipeId(),
                            ing.unsupportedReason()));
                    continue;
                }
                if (ing.isFluidOrChemical()) {
                    hasOtherUnknownIngredient = true;
                    String label = ing.rawSummary().isEmpty()
                            ? (ing.exactAmount() + " " + ing.unit())
                            : ing.rawSummary();
                    derivedUnknownPrereqs.add("配方「" + recipe.recipeId() + "」需要流体/化学品原料：" + label + "（当前未核实储槽存量）。");
                    claims.add(new VerifiedRouteClaim(
                            "Fluid/chemical input " + label,
                            "ingredient",
                            ClaimVerificationStatus.UNKNOWN_PREREQUISITE,
                            recipe.recipeId(),
                            "fluid_or_chemical_unverified"));
                    continue;
                }

                Set<String> eligible = new LinkedHashSet<>();
                if (ing.tagId() != null && !ing.tagId().isEmpty()) {
                    eligible.addAll(resolvedTagMembers.getOrDefault(
                            ItemIdentity.normalizeTagId(ing.tagId()), Set.of()));
                }
                for (IngredientAlternative alt : ing.alternatives()) {
                    if (!alt.itemId().isEmpty()) {
                        eligible.add(alt.itemId());
                    }
                }
                String slotLabel = (ing.tagId() != null && !ing.tagId().isEmpty())
                        ? "#" + ItemIdentity.normalizeTagId(ing.tagId())
                        : (!eligible.isEmpty() ? eligible.iterator().next() : ing.rawSummary());

                // TOOL and CATALYST are unconsumed: check presence without consuming from flow pool
                if (ing.isToolOrCatalyst()) {
                    String foundTool = null;
                    boolean historicalTool = false;
                    for (String itemId : eligible) {
                        ItemAvailability av = inventory.lookup(itemId);
                        if (av != null && av.verifiedAvailableNow() >= 1) {
                            foundTool = itemId;
                            break;
                        }
                        if (av != null && av.historicalCount() >= 1) {
                            historicalTool = true;
                        }
                    }
                    if (foundTool != null) {
                        addUnique(confirmedAvailOut, foundTool + "（工具/催化剂已就绪）");
                        claims.add(new VerifiedRouteClaim(
                                "Tool/catalyst available: " + foundTool,
                                "inventory_ingredients",
                                ingredientClaimStatus,
                                recipe.recipeId(),
                                recipesCurrent ? "" : nonCurrentReason));
                    } else {
                        addUnique(confirmedMissingOut, slotLabel + "（需要工具/催化剂 x1）");
                        if (historicalTool) {
                            hasHistoricalOnly = true;
                            derivedUnknownPrereqs.add("工具/催化剂「" + slotLabel + "」仅在历史箱子中出现过，需开箱核实。");
                        }
                    }
                    continue;
                }

                if (eligible.isEmpty()) {
                    hasOtherUnknownIngredient = true;
                    derivedUnknownPrereqs.add("配方「" + recipe.recipeId() + "」原料「" + slotLabel + "」未解析出具体可用物品。");
                    continue;
                }

                slots.add(new ConsumableSlot(slotLabel, Math.max(1, ing.count()), Set.copyOf(eligible), recipe.recipeId()));
                candidateItemIds.addAll(eligible);
            }
        }

        if (slots.isEmpty()) {
            return new FlowOutcome(hasHistoricalOnly, hasOtherUnknownIngredient);
        }

        // Build Dinic max-flow network: source -> available items -> consumable slots -> sink
        List<String> itemList = new ArrayList<>();
        Map<String, Integer> itemSupply = new LinkedHashMap<>();
        for (String itemId : candidateItemIds) {
            ItemAvailability av = inventory.lookup(itemId);
            int supply = av == null ? 0 : av.verifiedAvailableNow();
            if (supply > 0) {
                itemList.add(itemId);
                itemSupply.put(itemId, supply);
            }
        }

        int numItems = itemList.size();
        int numSlots = slots.size();
        int source = 0;
        int itemOffset = 1;
        int slotOffset = 1 + numItems;
        int sink = slotOffset + numSlots;

        DinicMaxFlow dinic = new DinicMaxFlow(sink + 1, numItems + numSlots * 3 + 8);
        int[] itemSourceEdges = new int[numItems];
        for (int i = 0; i < numItems; i++) {
            itemSourceEdges[i] = dinic.addEdge(source, itemOffset + i, itemSupply.get(itemList.get(i)));
        }
        int[] slotSinkEdges = new int[numSlots];
        int totalDemand = 0;
        for (int s = 0; s < numSlots; s++) {
            ConsumableSlot slot = slots.get(s);
            totalDemand += slot.demand();
            for (int i = 0; i < numItems; i++) {
                if (slot.eligibleItems().contains(itemList.get(i))) {
                    dinic.addEdge(itemOffset + i, slotOffset + s, slot.demand());
                }
            }
            slotSinkEdges[s] = dinic.addEdge(slotOffset + s, sink, slot.demand());
        }

        int matchedFlow = dinic.maxFlow(source, sink);

        // Record actually used/available items
        for (int i = 0; i < numItems; i++) {
            int supply = itemSupply.get(itemList.get(i));
            int remaining = dinic.edgeCapacity(itemSourceEdges[i]);
            int allocated = supply - remaining;
            if (allocated > 0) {
                String itemId = itemList.get(i);
                addUnique(confirmedAvailOut, itemId + " x" + supply);
            }
        }

        if (matchedFlow >= totalDemand) {
            String availSummary = String.join(", ", confirmedAvailOut);
            claims.add(new VerifiedRouteClaim(
                    recipesCurrent
                            ? "All " + totalDemand + " consumable ingredient unit(s) verified available without double-counting"
                            : "All " + totalDemand + " consumable ingredient unit(s) matched against non-current recipe snapshot",
                    "inventory_ingredients",
                    ingredientClaimStatus,
                    recipes.get(0).recipeId(),
                    recipesCurrent ? availSummary : combineReasons(nonCurrentReason, availSummary)));
            return new FlowOutcome(hasHistoricalOnly, hasOtherUnknownIngredient);
        }

        // Check per-slot shortfall & detect overlapping contention (where individual slots appeared covered alone)
        boolean overlapContentionDetected = false;
        for (int s = 0; s < numSlots; s++) {
            ConsumableSlot slot = slots.get(s);
            int missing = dinic.edgeCapacity(slotSinkEdges[s]);
            if (missing <= 0) {
                continue;
            }
            int individualSupply = 0;
            int historicalSupply = 0;
            for (String itemId : slot.eligibleItems()) {
                ItemAvailability av = inventory.lookup(itemId);
                if (av != null) {
                    individualSupply += av.verifiedAvailableNow();
                    historicalSupply += av.historicalCount();
                }
            }
            if (individualSupply >= slot.demand()) {
                overlapContentionDetected = true;
            }
            String missingMsg = slot.label() + " 缺少 " + missing + " 个"
                    + (individualSupply >= slot.demand() ? "（与其他原料槽位共享库存发生竞争）" : "");
            addUnique(confirmedMissingOut, missingMsg);
            if (historicalSupply > 0) {
                hasHistoricalOnly = true;
                derivedUnknownPrereqs.add("原料「" + slot.label() + "」在未重开的历史箱子中曾记录有 "
                        + historicalSupply + " 个，不能与当前随身现货直接相加，需先开箱核实。");
            }
        }

        if (overlapContentionDetected) {
            notes.add("overlapping_ingredient_contention");
        }
        String shortfallTag = overlapContentionDetected ? "overlapping_ingredient_contention" : "material_shortfall";
        claims.add(new VerifiedRouteClaim(
                (recipesCurrent ? "Verified ingredient shortfall: " : "Tentative ingredient shortfall (recipe not current): ")
                        + String.join("；", confirmedMissingOut),
                "inventory_ingredients",
                ingredientClaimStatus,
                recipes.get(0).recipeId(),
                recipesCurrent ? shortfallTag : combineReasons(nonCurrentReason, shortfallTag)));

        return new FlowOutcome(hasHistoricalOnly, hasOtherUnknownIngredient);
    }

    // -------------------------------------------------------------------------
    // Inventory Lookup Support (Strictly Never Summing Historical Into Verified)
    // -------------------------------------------------------------------------

    private record ItemAvailability(
            String itemId,
            int verifiedAvailableNow,
            int historicalCount,
            boolean treatedAsUnknown,
            String evidenceRef) {}

    private record InventoryLookup(
            Map<String, ItemAvailability> byItemId,
            boolean hasUnknownCarried) {
        ItemAvailability lookup(String itemId) {
            if (itemId == null || itemId.isBlank()) {
                return null;
            }
            return byItemId.get(itemId.trim().toLowerCase(Locale.ROOT));
        }
    }

    private InventoryLookup buildInventoryLookup(
            PlanningTurnBundle authoritative,
            SessionContext session,
            TurnGameContextCapture gameContext,
            Set<String> extraItemQueries,
            Map<String, Set<String>> resolvedTagMembers) {

        Map<String, ItemAvailability> map = new LinkedHashMap<>();
        boolean hasOpenVerifiedContainer = gameContext != null
                && gameContext.openContainerNow() != null
                && gameContext.openContainerNow().status() == EvidenceStatus.VERIFIED_CURRENT;
        boolean unknownCarried = gameContext != null && gameContext.carriedStatus() != EvidenceStatus.VERIFIED_CURRENT;

        // 1. Authoritative inventoryAccounting rows (already obey carried vs accessible vs historical separation)
        if (authoritative != null) {
            for (InventoryAccountingRow row : authoritative.inventoryAccounting()) {
                if (row == null || row.itemId().isEmpty()) {
                    continue;
                }
                int carried = row.countedCarried() == null ? 0 : row.countedCarried();
                int accessible = (row.countedAccessible() != null
                        && (hasOpenVerifiedContainer || gameContext == null))
                        ? row.countedAccessible()
                        : 0;
                int hist = row.countedHistorical() == null ? 0 : row.countedHistorical();
                if (row.countedCarried() == null && row.treatedAsUnknown()) {
                    unknownCarried = true;
                }
                ItemAvailability existing = map.get(row.itemId());
                if (existing == null) {
                    map.put(row.itemId(), new ItemAvailability(
                            row.itemId(), carried + accessible, hist, row.treatedAsUnknown(), "inventory_accounting"));
                } else {
                    map.put(row.itemId(), new ItemAvailability(
                            row.itemId(),
                            existing.verifiedAvailableNow() + carried + accessible,
                            existing.historicalCount() + hist,
                            existing.treatedAsUnknown() || row.treatedAsUnknown(),
                            "inventory_accounting"));
                }
            }
        }

        // 2. Live InventoryAwarenessPort for items not already in authoritative accounting
        if (inventoryPort != null && session != null && gameContext != null && !extraItemQueries.isEmpty()) {
            List<String> missingQueries = new ArrayList<>();
            for (String q : extraItemQueries) {
                if (q != null && !q.isBlank() && (q.startsWith("#") || !map.containsKey(q))) {
                    missingQueries.add(q);
                }
            }
            if (!missingQueries.isEmpty()) {
                List<AggregatedItemCount> counts =
                        inventoryPort.countItems(session, gameContext, missingQueries, resolvedTagMembers);
                if (counts != null) {
                    Map<String, ItemAvailability> portAgg = new LinkedHashMap<>();
                    for (AggregatedItemCount c : counts) {
                        if (c == null || c.itemId().isEmpty() || map.containsKey(c.itemId())) {
                            continue;
                        }
                        int carried = c.verifiedCarriedCount() == null ? 0 : c.verifiedCarriedCount();
                        int accessible = (hasOpenVerifiedContainer && c.verifiedAccessibleStorageCount() != null)
                                ? c.verifiedAccessibleStorageCount()
                                : 0;
                        int hist = c.historicalObservedStorageCount() == null ? 0 : c.historicalObservedStorageCount();
                        ItemAvailability prev = portAgg.get(c.itemId());
                        if (prev == null) {
                            portAgg.put(c.itemId(), new ItemAvailability(
                                    c.itemId(), carried + accessible, hist, c.hasUnknownSources(), "inventory_port"));
                        } else {
                            portAgg.put(c.itemId(), new ItemAvailability(
                                    c.itemId(),
                                    prev.verifiedAvailableNow() + carried + accessible,
                                    prev.historicalCount() + hist,
                                    prev.treatedAsUnknown() || c.hasUnknownSources(),
                                    "inventory_port"));
                        }
                    }
                    map.putAll(portAgg);
                }
            }
        }

        // 3. Fallback directly from verified TurnGameContextCapture stacks for any item still unmapped
        // Matches SaveScopedInventoryService convention: carriedInventory already includes the main-hand hotbar slot.
        if (gameContext != null && gameContext.carriedStatus() == EvidenceStatus.VERIFIED_CURRENT) {
            Map<String, Integer> ctxCounts = new LinkedHashMap<>();
            if (gameContext.carriedInventory().isEmpty() && gameContext.mainHand().isPresent()) {
                addStackCount(ctxCounts, ItemStackData.fromHeldItem(gameContext.mainHand().mainHandItem()));
            }
            addStackCount(ctxCounts, gameContext.offHandItem());
            for (ItemStackData stack : gameContext.equipmentAndAccessories()) {
                addStackCount(ctxCounts, stack);
            }
            for (ItemStackData stack : gameContext.carriedInventory()) {
                addStackCount(ctxCounts, stack);
            }
            if (hasOpenVerifiedContainer && gameContext.openContainerNow() != null) {
                for (ItemStackData stack : gameContext.openContainerNow().stacks()) {
                    addStackCount(ctxCounts, stack);
                }
            }
            for (Map.Entry<String, Integer> e : ctxCounts.entrySet()) {
                map.putIfAbsent(e.getKey(), new ItemAvailability(
                        e.getKey(), e.getValue(), 0, false, "game_context"));
            }
        }

        return new InventoryLookup(Map.copyOf(map), unknownCarried);
    }

    private static void addStackCount(Map<String, Integer> counts, ItemStackData stack) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        counts.merge(stack.itemId(), stack.count(), Integer::sum);
    }

    private static boolean isCarriedInventoryVerified(
            PlanningTurnBundle authoritative, TurnGameContextCapture gameContext) {
        if (gameContext != null) {
            return gameContext.carriedStatus() == EvidenceStatus.VERIFIED_CURRENT;
        }
        if (authoritative != null && !authoritative.inventoryAccounting().isEmpty()) {
            return authoritative.inventoryAccounting().stream()
                    .anyMatch(r -> r != null && r.countedCarried() != null);
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // Exploration Observations Matching (Preserving COMPLETED_UNKNOWN)
    // -------------------------------------------------------------------------

    private record ObservationMatch(String ref, String evidenceId, boolean completedUnknown, String note) {}

    private List<ExplorationObservation> collectVisibleObservations(
            SessionContext session, KnowledgeEvidenceBundle knowledgeBundle) {
        Map<String, ExplorationObservation> merged = new LinkedHashMap<>();
        if (explorationPort != null && session != null) {
            List<ExplorationObservation> fromPort =
                    explorationPort.getVisibleObservations(session, null, MAX_OBSERVATIONS_FETCH);
            if (fromPort != null) {
                for (ExplorationObservation obs : fromPort) {
                    if (isObservationPublicAllowed(obs)) {
                        merged.putIfAbsent(obs.kind() + "|" + obs.dimension() + "|" + obs.registryId(), obs);
                    }
                }
            }
        }
        if (knowledgeBundle != null) {
            for (ExplorationObservation obs : knowledgeBundle.explorationObservations()) {
                if (isObservationPublicAllowed(obs)) {
                    merged.putIfAbsent(obs.kind() + "|" + obs.dimension() + "|" + obs.registryId(), obs);
                }
            }
        }
        return List.copyOf(merged.values());
    }

    private boolean isObservationPublicAllowed(ExplorationObservation obs) {
        if (obs == null || !obs.isPublic() || obs.registryId().isBlank()) {
            return false;
        }
        if (visibilityPolicy != null) {
            VisibilityLevel level = visibilityPolicy.classifyProgression(ProgressionEntry.publicEntry(
                    obs.registryId(),
                    obs.modId().isBlank() ? "minecraft" : obs.modId(),
                    obs.displayName().isBlank() ? obs.registryId() : obs.displayName(),
                    obs.note(),
                    false,
                    List.of(),
                    List.of()));
            return level == VisibilityLevel.PUBLIC;
        }
        return true;
    }

    private ObservationMatch matchObservedLocation(
            String claimedLoc,
            List<ExplorationObservation> observations,
            Map<String, PlanningEvidenceItem> activeEvidenceMap,
            TurnGameContextCapture gameContext) {
        String normClaim = claimedLoc.trim().toLowerCase(Locale.ROOT);
        if (normClaim.isEmpty()) {
            return null;
        }

        // 1. Match against Team B ExplorationObservations
        for (ExplorationObservation obs : observations) {
            if (observationMatchesClaim(obs, normClaim)) {
                boolean completedUnknown = obs.encounterState() == ExplorationObservation.EncounterState.COMPLETED_UNKNOWN
                        || obs.kind() == ExplorationObservation.ObservationKind.STRUCTURE_OBSERVED
                        || obs.kind() == ExplorationObservation.ObservationKind.LANDMARK_OBSERVED
                        || obs.note().toLowerCase(Locale.ROOT).contains("completion_unknown");
                String matchedEvId = findMatchingObservationEvidenceId(obs, activeEvidenceMap);
                return new ObservationMatch(
                        matchedEvId.isEmpty() ? obs.registryId() : matchedEvId,
                        matchedEvId,
                        completedUnknown,
                        obs.encounterState().name());
            }
        }

        // 2. Match against trusted activeEvidence items (exploration_observation / world_block / world_state)
        for (PlanningEvidenceItem ev : activeEvidenceMap.values()) {
            if (ev.untrusted() || ev.status() == EvidenceStatus.UNKNOWN) {
                continue;
            }
            String kind = ev.kind().toLowerCase(Locale.ROOT);
            if (!kind.equals("exploration_observation")
                    && !kind.equals("world_block")
                    && !kind.equals("world_state")
                    && !kind.equals("perceived_object")) {
                continue;
            }
            if (evidenceItemMatchesLocation(ev, normClaim)) {
                String combined = (ev.summary() + " " + ev.unknownReason() + " " + ev.data()).toLowerCase(Locale.ROOT);
                boolean completedUnknown = combined.contains("completed_unknown")
                        || combined.contains("completion_unknown")
                        || combined.contains("structure_observed")
                        || combined.contains("ruin")
                        || combined.contains("遗迹");
                return new ObservationMatch(ev.evidenceId(), ev.evidenceId(), completedUnknown, ev.kind());
            }
        }

        // 3. Match current live biome / dimension on gameContext
        if (gameContext != null) {
            if (!gameContext.currentBiomeId().isBlank()
                    && locationTokenMatches(gameContext.currentBiomeId().toLowerCase(Locale.ROOT), normClaim)) {
                return new ObservationMatch(gameContext.currentBiomeId(), "", false, "current_biome");
            }
        }

        return null;
    }

    private static boolean observationMatchesClaim(ExplorationObservation obs, String normClaim) {
        if (locationTokenMatches(obs.registryId(), normClaim)) {
            return true;
        }
        if (!obs.displayName().isBlank()
                && locationTokenMatches(obs.displayName().toLowerCase(Locale.ROOT), normClaim)) {
            return true;
        }
        if (!obs.biomeId().isBlank() && locationTokenMatches(obs.biomeId(), normClaim)) {
            return true;
        }
        // Handle natural generic references like "ruin" / "遗迹" ONLY for non-namespaced natural phrases
        // (never allow a specific unobserved registry ID like "lost_ruins:abyssal_vault" to match via its namespace!)
        boolean claimIsRuinWord = !normClaim.contains(":")
                && (normClaim.contains("ruin") || normClaim.contains("遗迹"));
        if (claimIsRuinWord
                && (obs.kind() == ExplorationObservation.ObservationKind.STRUCTURE_OBSERVED
                        || obs.kind() == ExplorationObservation.ObservationKind.LANDMARK_OBSERVED)) {
            String obsText = (obs.registryId() + " " + obs.displayName() + " " + obs.note()).toLowerCase(Locale.ROOT);
            if (obsText.contains("ruin") || obsText.contains("遗迹") || obsText.contains("sanctum")
                    || obsText.contains("temple") || obsText.contains("shrine") || obsText.contains("dungeon")) {
                return true;
            }
        }
        return false;
    }

    private static boolean evidenceItemMatchesLocation(PlanningEvidenceItem ev, String normClaim) {
        if (locationTokenMatches(ev.summary().toLowerCase(Locale.ROOT), normClaim)) {
            return true;
        }
        for (String key : List.of("registry_id", "structure_id", "biome_id", "display_name", "block_id", "landmark")) {
            Object val = ev.data().get(key);
            if (val != null && locationTokenMatches(String.valueOf(val).toLowerCase(Locale.ROOT), normClaim)) {
                return true;
            }
        }
        return false;
    }

    private static boolean locationTokenMatches(String observedLower, String claimLower) {
        if (observedLower == null || observedLower.isBlank() || claimLower == null || claimLower.isBlank()) {
            return false;
        }
        if (observedLower.equals(claimLower)) {
            return true;
        }
        String obsPath = extractPath(observedLower);
        String claimPath = extractPath(claimLower);
        if (claimLower.contains(":") && observedLower.contains(":")) {
            return observedLower.equals(claimLower);
        }
        if (observedLower.contains(claimLower) && claimLower.length() >= 2) {
            return true;
        }
        if (claimLower.contains(observedLower) && observedLower.length() >= 3) {
            return true;
        }
        String obsHuman = obsPath.replace('_', ' ');
        String claimHuman = claimPath.replace('_', ' ');
        if (obsHuman.length() >= 3 && (claimHuman.contains(obsHuman) || obsHuman.contains(claimHuman))) {
            return claimHuman.length() >= 3;
        }
        return false;
    }

    private static String findMatchingObservationEvidenceId(
            ExplorationObservation obs, Map<String, PlanningEvidenceItem> activeEvidenceMap) {
        for (PlanningEvidenceItem ev : activeEvidenceMap.values()) {
            if (ev.untrusted()) {
                continue;
            }
            if ("exploration_observation".equalsIgnoreCase(ev.kind())) {
                String dataStr = (ev.summary() + " " + ev.data()).toLowerCase(Locale.ROOT);
                if (dataStr.contains(obs.registryId())
                        || (!obs.displayName().isBlank()
                                && dataStr.contains(obs.displayName().toLowerCase(Locale.ROOT)))) {
                    return ev.evidenceId();
                }
            }
        }
        return "";
    }

    // -------------------------------------------------------------------------
    // Hard Safety, Coordinate, Visibility & Preference Guards
    // -------------------------------------------------------------------------

    public static Set<String> collectGroundedCoordinates(PlanningTurnBundle authoritative) {
        Set<String> grounded = new LinkedHashSet<>();
        if (authoritative == null) {
            return grounded;
        }
        if (authoritative.preferences() != null) {
            for (String sp : authoritative.preferences().statedPreferences()) {
                grounded.addAll(extractCoordinateKeys(sp));
            }
        }
        for (PlanningEvidenceItem ev : authoritative.activeEvidence()) {
            if (ev == null || ev.untrusted() || ev.status() != EvidenceStatus.VERIFIED_CURRENT) {
                continue;
            }
            String kind = ev.kind().toLowerCase(Locale.ROOT);
            if ("home_coords".equals(kind)
                    || "player_home".equals(kind)
                    || "player_stated_coords".equals(kind)
                    || "player_note_or_history".equals(kind)) {
                grounded.addAll(extractCoordinateKeys(ev.summary()));
            }
        }
        return grounded;
    }

    public static List<String> findUngroundedCoordinates(String text, Set<String> groundedCoords) {
        List<String> extracted = extractCoordinateKeys(text);
        if (extracted.isEmpty()) {
            return List.of();
        }
        Set<String> allowed = groundedCoords == null ? Set.of() : groundedCoords;
        List<String> bad = new ArrayList<>();
        for (String coord : extracted) {
            if (!allowed.contains(coord) && !bad.contains(coord)) {
                bad.add(coord);
            }
        }
        return List.copyOf(bad);
    }

    static List<String> extractCoordinateKeys(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        Set<String> found = new LinkedHashSet<>();
        Matcher m1 = COORD_AXIS_PATTERN.matcher(text);
        while (m1.find()) {
            String x = m1.group(1);
            String y = m1.group(2) == null ? "?" : m1.group(2);
            String z = m1.group(3);
            found.add(x + "," + y + "," + z);
        }
        Matcher m2 = COORD_TUPLE_PATTERN.matcher(text);
        while (m2.find()) {
            found.add(m2.group(1) + "," + m2.group(2) + "," + m2.group(3));
        }
        Matcher m3 = COORD_LABELED_PATTERN.matcher(text);
        while (m3.find()) {
            found.add(m3.group(1) + "," + m3.group(2) + "," + m3.group(3));
        }
        Matcher m4 = COORD_CONTEXT_TRIPLE_PATTERN.matcher(text);
        while (m4.find()) {
            found.add(m4.group(1) + "," + m4.group(2) + "," + m4.group(3));
        }
        return List.copyOf(found);
    }

    private String detectHiddenInformationExposure(
            AiRouteProposal proposal,
            PlanningTurnBundle authoritative,
            KnowledgeEvidenceBundle knowledgeBundle) {
        // Check objective, explanation, next action (excluding honest uncertainty fields)
        String mainText = (proposal.objective() + "\n" + proposal.explanation() + "\n" + proposal.recommendedNextAction());
        for (Pattern pat : HIDDEN_EXPOSURE_PATTERNS) {
            Matcher m = pat.matcher(mainText);
            if (m.find()) {
                // Ensure the matched clause is not an honest uncertainty disclaimer
                String clause = extractSurroundingClause(mainText, m.start(), m.end());
                if (!HONEST_UNKNOWN_EXEMPTION.matcher(clause).find()) {
                    return "hidden_or_unopened_spoiler_claim";
                }
            }
        }

        // Check if proposal references an evidence ID whose kind is hidden/secret
        if (authoritative != null) {
            Map<String, PlanningEvidenceItem> byId = indexActiveEvidence(authoritative);
            for (String ref : proposal.localEvidenceRefs()) {
                PlanningEvidenceItem ev = byId.get(ref);
                if (ev != null) {
                    String kindLow = ev.kind().toLowerCase(Locale.ROOT);
                    if (kindLow.contains("hidden") || kindLow.contains("secret")) {
                        return "referenced_hidden_evidence:" + ref;
                    }
                    if (visibilityPolicy != null && ("progression".equals(kindLow) || "quest".equals(kindLow))) {
                        Object visObj = ev.data().get("visibility");
                        VisibilityLevel declared = "HIDDEN".equalsIgnoreCase(String.valueOf(visObj))
                                ? VisibilityLevel.HIDDEN
                                : VisibilityLevel.PUBLIC;
                        ProgressionEntry entry = new ProgressionEntry(
                                ev.evidenceId(), ev.source(), ev.summary(), ev.summary(),
                                declared, false, List.of(), List.of(), ev.unknownReason());
                        if (visibilityPolicy.classifyProgression(entry) != VisibilityLevel.PUBLIC) {
                            return "visibility_policy_blocked_progression:" + ref;
                        }
                    }
                }
            }
        }

        // Check if unopened loot restriction is active and proposal claims specific items from unopened loot
        boolean hasUnopenedLootMarker = hasUnknownReason(authoritative, knowledgeBundle, "unopened_loot");
        if (hasUnopenedLootMarker) {
            String low = mainText.toLowerCase(Locale.ROOT);
            boolean talksAboutLootChestContents = (low.contains("unopened") || low.contains("未打开的战利品") || low.contains("未打开的箱"))
                    && !HONEST_UNKNOWN_EXEMPTION.matcher(low).find();
            if (talksAboutLootChestContents) {
                return "unopened_loot_content_exposure";
            }
        }

        return null;
    }

    private static String extractSurroundingClause(String text, int start, int end) {
        int s = Math.max(0, start - 24);
        int e = Math.min(text.length(), end + 32);
        return text.substring(s, e);
    }

    private static boolean hasUnknownReason(
            PlanningTurnBundle authoritative, KnowledgeEvidenceBundle knowledgeBundle, String needle) {
        if (knowledgeBundle != null) {
            for (String r : knowledgeBundle.unknownReasons()) {
                if (r != null && r.toLowerCase(Locale.ROOT).contains(needle)) {
                    return true;
                }
            }
        }
        if (authoritative != null) {
            for (PlanningEvidenceItem ev : authoritative.activeEvidence()) {
                if (ev != null && ev.unknownReason().toLowerCase(Locale.ROOT).contains(needle)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean expressesAntiFactoryPreference(PlayerPreferenceProfile prefs) {
        if (prefs == null) {
            return false;
        }
        for (String sp : prefs.statedPreferences()) {
            if (containsAnyLower(sp, ANTI_FACTORY_PREF_MARKERS)) {
                return true;
            }
        }
        for (PlayerPreferenceProfile.RejectedSuggestionRecord rej : prefs.rejectedSuggestions()) {
            if (containsAnyLower(rej.suggestion(), ANTI_FACTORY_PREF_MARKERS)
                    || containsAnyLower(rej.reason(), ANTI_FACTORY_PREF_MARKERS)
                    || containsAnyLower(rej.suggestion(), List.of("factory", "automation", "建厂", "搭工厂", "自动化", "工业产线"))) {
                return true;
            }
        }
        return false;
    }

    private static String detectPreferenceViolation(
            AiRouteProposal proposal, PlayerPreferenceProfile prefs, PendingMemoryMutation pendingMutation) {
        String fromStored = detectPreferenceViolationSingle(proposal, prefs);
        if (fromStored != null) {
            return fromStored;
        }
        if (pendingMutation != null) {
            String fromPendingPref = detectPreferenceViolationSingle(proposal, pendingMutation.explicitPreferenceUpdate());
            if (fromPendingPref != null) {
                return fromPendingPref;
            }
            PlayerPreferenceProfile.RejectedSuggestionRecord pendingRej = pendingMutation.rejectionToRecord();
            if (pendingRej != null) {
                PlayerPreferenceProfile temp = new PlayerPreferenceProfile(
                        "aria", null, List.of(), List.of(pendingRej), List.of(),
                        PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED);
                return detectPreferenceViolationSingle(proposal, temp);
            }
        }
        return null;
    }

    private static String detectPreferenceViolationSingle(AiRouteProposal proposal, PlayerPreferenceProfile prefs) {
        if (prefs == null) {
            return null;
        }
        // 1. Hard anti-factory / anti-automation preference violation
        if (expressesAntiFactoryPreference(prefs) && isIndustrialOrAutomationProposal(proposal)) {
            return "violates_explicit_player_preference:anti_factory";
        }
        // 2. Explicitly rejected route or suggestion
        for (PlayerPreferenceProfile.RejectedSuggestionRecord rej : prefs.rejectedSuggestions()) {
            if (!rej.routeId().isEmpty()
                    && !proposal.routeId().isEmpty()
                    && rej.routeId().equalsIgnoreCase(proposal.routeId())) {
                return "violates_explicit_player_preference:rejected_route:" + rej.routeId();
            }
            if (!rej.suggestion().isEmpty() && rej.suggestion().length() >= 3) {
                String sugLow = rej.suggestion().toLowerCase(Locale.ROOT);
                String objLow = proposal.objective().toLowerCase(Locale.ROOT);
                if (objLow.contains(sugLow)) {
                    return "violates_explicit_player_preference:rejected_suggestion";
                }
                for (String target : proposal.claimedCraftTargets()) {
                    if (target.equalsIgnoreCase(sugLow)) {
                        return "violates_explicit_player_preference:rejected_suggestion";
                    }
                }
            }
        }
        // 3. Hard time limit violation
        if (prefs.timeLimitMinutes() != null
                && proposal.estimatedMinutes() != null
                && proposal.estimatedMinutes() > prefs.timeLimitMinutes()) {
            return "violates_explicit_player_preference:exceeds_time_limit";
        }
        return null;
    }

    private static boolean isIndustrialOrAutomationProposal(AiRouteProposal proposal) {
        if (INDUSTRIAL_OBJECTIVE_KINDS.contains(proposal.objectiveKind())) {
            return true;
        }
        for (String target : proposal.claimedCraftTargets()) {
            if (containsAnyLower(target, INDUSTRIAL_ROUTE_TERMS)) {
                return true;
            }
        }
        for (String rid : proposal.claimedRecipeIds()) {
            if (containsAnyLower(rid, INDUSTRIAL_ROUTE_TERMS)) {
                return true;
            }
        }
        String text = proposal.objective() + " " + proposal.explanation() + " " + proposal.recommendedNextAction();
        return containsAnyLower(text, INDUSTRIAL_ROUTE_TERMS);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private record LocalItemLookup(Optional<ItemIdentity> item, DataFreshness freshness) {}

    private record LocalRecipeLookup(List<RecipeRecord> recipes, DataFreshness freshness) {}

    private LocalItemLookup findLocalItem(
            String targetId,
            boolean indexReady,
            KnowledgeEvidenceBundle knowledgeBundle,
            PlanningTurnBundle authoritative) {
        long pubBefore = knowledgePort == null ? 0L : knowledgePort.publishedGeneration();
        if (indexReady && knowledgePort != null) {
            ModpackKnowledgePort.ItemLookupResult res = knowledgePort.inspectItem(targetId, 8);
            DataFreshness freshness = effectivePortFreshness(res == null ? null : res.freshness(), pubBefore);
            if (res != null) {
                boolean hasColon = targetId.contains(":");
                for (ItemIdentity item : res.items()) {
                    if (!item.registered()) {
                        continue;
                    }
                    if (item.itemId().equalsIgnoreCase(targetId)) {
                        return new LocalItemLookup(Optional.of(item), freshness);
                    }
                    if (!hasColon && (item.path().equalsIgnoreCase(targetId)
                            || item.displayName().equalsIgnoreCase(targetId))) {
                        return new LocalItemLookup(Optional.of(item), freshness);
                    }
                }
            }
            return new LocalItemLookup(Optional.empty(), freshness);
        }
        if (knowledgeBundle != null) {
            DataFreshness bundleFreshness = effectivePortFreshness(knowledgeBundle.dataFreshness(), pubBefore);
            for (ItemIdentity item : knowledgeBundle.matchedItems()) {
                if (item.registered() && item.itemId().equalsIgnoreCase(targetId)) {
                    return new LocalItemLookup(Optional.of(item), bundleFreshness);
                }
            }
            for (RecipeRecord r : knowledgeBundle.recipes()) {
                for (RecipeOutputSpec out : r.outputs()) {
                    if (out.isItemOutput() && out.itemId().equalsIgnoreCase(targetId)) {
                        return new LocalItemLookup(
                                Optional.of(new ItemIdentity(out.itemId(), "", "", out.displayName(), "", List.of(), true)),
                                bundleFreshness);
                    }
                }
            }
        }
        if (authoritative != null) {
            for (InventoryAccountingRow row : authoritative.inventoryAccounting()) {
                if (row.itemId().equalsIgnoreCase(targetId)) {
                    return new LocalItemLookup(
                            Optional.of(new ItemIdentity(row.itemId(), "", "", row.itemId(), "", List.of(), true)),
                            DataFreshness.verifiedCurrent(0L, "inventory_accounting"));
                }
            }
        }
        return new LocalItemLookup(
                Optional.empty(),
                effectivePortFreshness(DataFreshness.unknown("item_lookup", "recipe_index_not_ready"), pubBefore));
    }

    private LocalRecipeLookup findLocalRecipesForTarget(
            String resolvedItemId, boolean indexReady, KnowledgeEvidenceBundle knowledgeBundle) {
        long pubBefore = knowledgePort == null ? 0L : knowledgePort.publishedGeneration();
        if (indexReady && knowledgePort != null) {
            ModpackKnowledgePort.RecipeQueryResult res = knowledgePort.findRecipes(resolvedItemId, true, 8);
            DataFreshness freshness = effectivePortFreshness(res == null ? null : res.freshness(), pubBefore);
            if (res != null && !res.recipes().isEmpty()) {
                List<RecipeRecord> exact = new ArrayList<>();
                for (RecipeRecord r : res.recipes()) {
                    boolean matchesOut = r.outputs().stream()
                            .anyMatch(o -> o.isItemOutput() && o.itemId().equalsIgnoreCase(resolvedItemId));
                    if (matchesOut) {
                        exact.add(r);
                    }
                }
                return new LocalRecipeLookup(exact.isEmpty() ? List.of() : List.copyOf(exact), freshness);
            }
            return new LocalRecipeLookup(List.of(), freshness);
        }
        if (knowledgeBundle != null) {
            DataFreshness freshness = effectivePortFreshness(knowledgeBundle.dataFreshness(), pubBefore);
            List<RecipeRecord> out = new ArrayList<>();
            for (RecipeRecord r : knowledgeBundle.recipes()) {
                if (r.outputs().stream().anyMatch(o -> o.isItemOutput() && o.itemId().equalsIgnoreCase(resolvedItemId))) {
                    out.add(r);
                }
            }
            return new LocalRecipeLookup(List.copyOf(out), freshness);
        }
        return new LocalRecipeLookup(
                List.of(),
                effectivePortFreshness(DataFreshness.unknown("recipe_query", "recipe_index_not_ready"), pubBefore));
    }

    private DataFreshness effectivePortFreshness(DataFreshness base, long publishedBefore) {
        DataFreshness safeBase = base == null
                ? DataFreshness.unknown("local_modpack_index", "freshness_unspecified")
                : base;
        if (knowledgePort == null) {
            return safeBase;
        }
        long pub = knowledgePort.publishedGeneration();
        long cur = knowledgePort.currentGeneration();
        ModpackKnowledgePort.KnowledgeMetrics metrics = knowledgePort.getMetrics();
        long req = knowledgePort.requestedGeneration();
        if (metrics != null && !metrics.indexReady()) {
            String reason = metrics.invalidationReason();
            if (reason.isEmpty()) {
                reason = (safeBase.status() == EvidenceStatus.UNKNOWN && !safeBase.unknownReason().isEmpty())
                        ? safeBase.unknownReason()
                        : "index_not_ready";
            }
            return DataFreshness.unknown("local_modpack_index", reason);
        }
        long effectivePub = Math.min(publishedBefore, pub);
        if (req > effectivePub || req > cur) {
            if (safeBase.status() == EvidenceStatus.UNKNOWN) {
                return safeBase;
            }
            String pendingReason = "index_rebuilding_pending_gen_" + req;
            if (safeBase.status() == EvidenceStatus.INCOMPLETE
                    && safeBase.unknownReason().contains(pendingReason)) {
                return safeBase;
            }
            String reason = safeBase.status() == EvidenceStatus.INCOMPLETE
                    ? combineReasons(safeBase.unknownReason(), pendingReason)
                    : pendingReason;
            String source = safeBase.source().isEmpty() ? "local_modpack_index" : safeBase.source();
            return DataFreshness.incomplete(safeBase.observedAtMs(), source, reason);
        }
        return safeBase;
    }

    private static DataFreshness combineFreshness(DataFreshness a, DataFreshness b) {
        if (a == null) {
            return b == null ? DataFreshness.unknown("local_modpack_index", "freshness_unspecified") : b;
        }
        if (b == null) {
            return a;
        }
        int rankA = freshnessRank(a.status());
        int rankB = freshnessRank(b.status());
        if (rankB > rankA) {
            return b;
        }
        if (rankA > rankB) {
            return a;
        }
        if (a.status() == EvidenceStatus.VERIFIED_CURRENT || b.unknownReason().isEmpty()
                || a.unknownReason().equals(b.unknownReason())) {
            return a;
        }
        return new DataFreshness(
                a.status(),
                a.observedAtMs() != null ? a.observedAtMs() : b.observedAtMs(),
                a.freshnessMs(),
                a.source().isEmpty() ? b.source() : a.source(),
                combineReasons(a.unknownReason(), b.unknownReason()));
    }

    private static EvidenceStatus worseFreshness(EvidenceStatus a, EvidenceStatus b) {
        EvidenceStatus safeA = a == null ? EvidenceStatus.UNKNOWN : a;
        EvidenceStatus safeB = b == null ? EvidenceStatus.UNKNOWN : b;
        return freshnessRank(safeB) > freshnessRank(safeA) ? safeB : safeA;
    }

    private static int freshnessRank(EvidenceStatus status) {
        if (status == null) {
            return 3;
        }
        return switch (status) {
            case VERIFIED_CURRENT -> 0;
            case HISTORICAL_OBSERVATION -> 1;
            case INCOMPLETE -> 2;
            case UNKNOWN -> 3;
        };
    }

    private static String freshnessReason(DataFreshness freshness) {
        if (freshness == null) {
            return "freshness_unspecified";
        }
        if (!freshness.unknownReason().isEmpty()) {
            return freshness.unknownReason();
        }
        return "recipe_index_" + freshness.status().name().toLowerCase(Locale.ROOT);
    }

    private static String combineReasons(String first, String second) {
        String a = first == null ? "" : first.trim();
        String b = second == null ? "" : second.trim();
        if (a.isEmpty()) {
            return b;
        }
        if (b.isEmpty() || a.equals(b) || a.contains(b)) {
            return a;
        }
        return a + "," + b;
    }

    private static RecipeRecord selectLocalRecipe(List<RecipeRecord> localRecipes, Set<String> claimedRecipeIds) {
        for (RecipeRecord r : localRecipes) {
            if (claimedRecipeIds.contains(r.recipeId())) {
                return r;
            }
        }
        RecipeRecord best = localRecipes.get(0);
        for (RecipeRecord r : localRecipes) {
            if (recipePriority(r) > recipePriority(best)) {
                best = r;
            }
        }
        return best;
    }

    private static int recipePriority(RecipeRecord r) {
        int score = 0;
        if (r.datapackModifiedOrAdded() || r.overridesVanilla()) {
            score += 20;
        }
        if (r.supportLevel() == RecipeSupportLevel.SUPPORTED) {
            score += 10;
        } else if (r.supportLevel() == RecipeSupportLevel.PARTIAL) {
            score += 5;
        }
        return score;
    }

    private static boolean proposalTextContradictsLocalRecipe(
            AiRouteProposal proposal,
            String targetItemId,
            RecipeRecord localRecipe,
            ModpackKnowledgePort knowledgePort) {
        ExternalDocumentEvidence synthetic = new ExternalDocumentEvidence(
                "proposal-text",
                "proposal",
                "",
                proposal.objective(),
                "",
                "",
                "",
                proposal.explanation() + " " + String.join(" ", proposal.claimedMissingResources())
                        + " " + String.join(" ", proposal.claimedAvailableResources()),
                true,
                false,
                false,
                0L);
        return ExternalDocumentSanitizer.detectRecipeConflictForTarget(
                synthetic, targetItemId, List.of(localRecipe), knowledgePort).isPresent();
    }

    private static List<ExternalDocumentSanitizer.SanitizedDocumentResult> prioritizeExternalDocs(
            Map<String, ExternalDocumentSanitizer.SanitizedDocumentResult> sanitizedDocsById,
            List<String> verifiedExternalRefs) {
        List<ExternalDocumentSanitizer.SanitizedDocumentResult> ordered = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String ref : verifiedExternalRefs) {
            ExternalDocumentSanitizer.SanitizedDocumentResult sdoc = sanitizedDocsById.get(ref);
            if (sdoc != null && seen.add(ref)) {
                ordered.add(sdoc);
            }
        }
        for (Map.Entry<String, ExternalDocumentSanitizer.SanitizedDocumentResult> entry : sanitizedDocsById.entrySet()) {
            if (seen.add(entry.getKey())) {
                ordered.add(entry.getValue());
            }
        }
        return ordered;
    }

    private static String findMatchingExternalDocId(
            String targetId,
            Map<String, ExternalDocumentSanitizer.SanitizedDocumentResult> sanitizedDocsById,
            List<String> verifiedExternalRefs) {
        String normTarget = targetId.toLowerCase(Locale.ROOT);
        String shortPath = extractPath(normTarget).replace('_', ' ');
        String ns = normTarget.contains(":") ? normTarget.substring(0, normTarget.indexOf(':')) : "";
        for (ExternalDocumentSanitizer.SanitizedDocumentResult sdoc : prioritizeExternalDocs(sanitizedDocsById, verifiedExternalRefs)) {
            ExternalDocumentEvidence doc = sdoc.document();
            String combined = (doc.title() + " " + doc.excerpt()).toLowerCase(Locale.ROOT);
            if (combined.contains(normTarget)) {
                return doc.docId();
            }
            if (!ns.isEmpty() && ns.equals(doc.modId()) && shortPath.length() >= 3 && combined.contains(shortPath)) {
                return doc.docId();
            }
        }
        return "";
    }

    private static boolean isMachineOrNonStandardRecipe(RecipeRecord recipe) {
        if (recipe == null) {
            return false;
        }
        if (recipe.supportLevel() != RecipeSupportLevel.SUPPORTED) {
            return true;
        }
        if (!recipe.recipeType().isEmpty() && !STANDARD_CRAFTING_TYPES.contains(recipe.recipeType())) {
            return true;
        }
        RecipeProcessMetadata pm = recipe.processMetadata();
        return pm != null && (!pm.machineCategory().isEmpty() || pm.requiresHeating() || pm.hasUnknownRequirements());
    }

    private static RecipeSupportLevel worseSupport(RecipeSupportLevel a, RecipeSupportLevel b) {
        if (a == RecipeSupportLevel.UNSUPPORTED || b == RecipeSupportLevel.UNSUPPORTED) {
            return RecipeSupportLevel.UNSUPPORTED;
        }
        if (a == RecipeSupportLevel.PARTIAL || b == RecipeSupportLevel.PARTIAL) {
            return RecipeSupportLevel.PARTIAL;
        }
        return RecipeSupportLevel.SUPPORTED;
    }

    private static RouteFeasibilityState computeHonestFeasibility(
            CraftVerificationOutcome craft,
            Set<String> confirmedMissing,
            Set<String> unknownPrereqs,
            boolean hasExternalGrounding,
            boolean hasHistoricalOnly,
            boolean hasUnverifiedConditions,
            boolean hasNonFreshnessUnknown) {

        EvidenceStatus recipeFreshness = craft.recipeFreshnessStatus() == null
                ? EvidenceStatus.UNKNOWN
                : craft.recipeFreshnessStatus();
        boolean hasRecipe = craft.hasLoadedRecipe() && recipeFreshness != EvidenceStatus.UNKNOWN;
        EvidenceStatus materialsStatus;
        if (!confirmedMissing.isEmpty()) {
            materialsStatus = hasHistoricalOnly ? EvidenceStatus.HISTORICAL_OBSERVATION : EvidenceStatus.INCOMPLETE;
        } else if (hasHistoricalOnly) {
            materialsStatus = EvidenceStatus.HISTORICAL_OBSERVATION;
        } else if (hasRecipe) {
            materialsStatus = EvidenceStatus.VERIFIED_CURRENT;
        } else if (recipeFreshness != EvidenceStatus.VERIFIED_CURRENT) {
            materialsStatus = recipeFreshness;
        } else {
            materialsStatus = unknownPrereqs.isEmpty() && !hasExternalGrounding
                    ? EvidenceStatus.VERIFIED_CURRENT
                    : EvidenceStatus.UNKNOWN;
        }
        if (craft.hasIncompleteTagMembership()) {
            materialsStatus = worseFreshness(materialsStatus, EvidenceStatus.INCOMPLETE);
        }
        if (recipeFreshness != EvidenceStatus.VERIFIED_CURRENT) {
            materialsStatus = worseFreshness(materialsStatus, recipeFreshness);
        }

        if (craft.requiresMachineOrRitual()) {
            if (recipeFreshness == EvidenceStatus.UNKNOWN) {
                return new RouteFeasibilityState(
                        false,
                        craft.worstSupportLevel(),
                        materialsStatus,
                        EvidenceStatus.UNKNOWN,
                        EvidenceStatus.UNKNOWN,
                        EvidenceStatus.UNKNOWN,
                        EvidenceStatus.UNKNOWN,
                        true,
                        true,
                        false);
            }
            return RouteFeasibilityState.machinePartial(
                    hasRecipe,
                    craft.worstSupportLevel(),
                    materialsStatus,
                    EvidenceStatus.UNKNOWN,
                    EvidenceStatus.UNKNOWN,
                    EvidenceStatus.UNKNOWN,
                    true,
                    false);
        }

        if (hasUnverifiedConditions || !confirmedMissing.isEmpty()) {
            EvidenceStatus ready;
            if (recipeFreshness == EvidenceStatus.UNKNOWN) {
                ready = EvidenceStatus.UNKNOWN;
            } else if (!confirmedMissing.isEmpty()) {
                EvidenceStatus baseReady = hasHistoricalOnly
                        ? EvidenceStatus.HISTORICAL_OBSERVATION
                        : EvidenceStatus.INCOMPLETE;
                ready = worseFreshness(baseReady, recipeFreshness);
            } else if (recipeFreshness != EvidenceStatus.VERIFIED_CURRENT && !hasNonFreshnessUnknown) {
                ready = recipeFreshness;
            } else {
                ready = EvidenceStatus.UNKNOWN;
            }
            EvidenceStatus stationStatus = hasRecipe ? recipeFreshness : EvidenceStatus.UNKNOWN;
            return new RouteFeasibilityState(
                    hasRecipe,
                    hasRecipe ? craft.worstSupportLevel() : RecipeSupportLevel.SUPPORTED,
                    materialsStatus,
                    stationStatus,
                    stationStatus,
                    stationStatus,
                    ready,
                    false,
                    false,
                    false);
        }

        return hasRecipe
                ? RouteFeasibilityState.craftableVerified(false)
                : RouteFeasibilityState.equipOrExploreVerified();
    }

    private static boolean isGroundedInLocalContext(
            AiRouteProposal proposal,
            PlanningTurnBundle authoritative,
            TurnGameContextCapture gameContext,
            KnowledgeEvidenceBundle knowledgeBundle) {
        String text = (proposal.objective() + " " + proposal.explanation() + " " + proposal.recommendedNextAction())
                .toLowerCase(Locale.ROOT);
        if (gameContext != null && gameContext.mainHand() != null && !gameContext.mainHand().mainHandItem().empty()) {
            String heldId = gameContext.mainHand().mainHandItem().itemId().toLowerCase(Locale.ROOT);
            String heldName = gameContext.mainHand().mainHandItem().displayName().toLowerCase(Locale.ROOT);
            if ((!heldId.isEmpty() && text.contains(heldId))
                    || (!heldName.isEmpty() && text.contains(heldName))) {
                return true;
            }
        }
        if (authoritative != null) {
            for (InventoryAccountingRow row : authoritative.inventoryAccounting()) {
                if (!row.itemId().isEmpty() && (text.contains(row.itemId())
                        || text.contains(extractPath(row.itemId()).replace('_', ' ')))) {
                    return true;
                }
            }
        }
        if (knowledgeBundle != null && !knowledgeBundle.perceivedObjects().isEmpty()) {
            return true;
        }
        return false;
    }

    private static Map<String, PlanningEvidenceItem> indexActiveEvidence(PlanningTurnBundle authoritative) {
        Map<String, PlanningEvidenceItem> map = new LinkedHashMap<>();
        if (authoritative == null) {
            return map;
        }
        for (PlanningEvidenceItem item : authoritative.activeEvidence()) {
            if (item != null && !item.evidenceId().isBlank()) {
                map.putIfAbsent(item.evidenceId(), item);
            }
        }
        return map;
    }

    private static Map<String, RecipeRecord> indexBundleRecipesById(KnowledgeEvidenceBundle knowledgeBundle) {
        Map<String, RecipeRecord> map = new LinkedHashMap<>();
        if (knowledgeBundle == null) {
            return map;
        }
        for (RecipeRecord r : knowledgeBundle.recipes()) {
            if (r != null && !r.recipeId().isEmpty()) {
                map.putIfAbsent(r.recipeId(), r);
            }
        }
        return map;
    }

    private static PlanningEvidenceItem findRecipeEvidenceItem(String recipeId, PlanningTurnBundle authoritative) {
        if (authoritative == null) {
            return null;
        }
        for (PlanningEvidenceItem ev : authoritative.activeEvidence()) {
            if (ev != null && !ev.untrusted()
                    && String.valueOf(ev.data()).toLowerCase(Locale.ROOT).contains(recipeId)) {
                return ev;
            }
        }
        return null;
    }

    private static ClaimVerificationStatus mapEvidenceStatus(EvidenceStatus status) {
        if (status == EvidenceStatus.VERIFIED_CURRENT) {
            return ClaimVerificationStatus.CONFIRMED_LOCAL_FACT;
        }
        if (status == EvidenceStatus.HISTORICAL_OBSERVATION || status == EvidenceStatus.INCOMPLETE) {
            return ClaimVerificationStatus.UNKNOWN_PREREQUISITE;
        }
        return ClaimVerificationStatus.UNAVAILABLE_OR_HIDDEN;
    }

    private static String buildExternalDocCaveat(ExternalDocumentSanitizer.SanitizedDocumentResult sdoc) {
        ExternalDocumentEvidence doc = sdoc.document();
        List<String> parts = new ArrayList<>();
        if (!doc.sourceName().isEmpty()) {
            parts.add("source=" + doc.sourceName());
        }
        if (!doc.sourceUrl().isEmpty()) {
            parts.add("url=" + doc.sourceUrl());
        }
        if (!doc.modId().isEmpty()) {
            parts.add("mod=" + doc.modId() + (doc.modVersion().isEmpty() ? "@unspecified" : "@" + doc.modVersion()));
        }
        if (!doc.minecraftVersion().isEmpty()) {
            parts.add("mc=" + doc.minecraftVersion());
        }
        if (sdoc.versionMismatchPossible()) {
            parts.add("version_mismatch_possible");
        } else if (sdoc.versionUnspecified()) {
            parts.add("version_unspecified");
        }
        if (sdoc.injectionStripped()) {
            parts.add("injection_stripped");
        }
        return String.join("; ", parts);
    }

    private static String buildProvenance(
            RouteOrigin origin, int localCount, int externalCount, boolean localOverride) {
        StringBuilder sb = new StringBuilder(origin.wireValue());
        sb.append(":local(").append(localCount).append(")+external(").append(externalCount).append(')');
        if (localOverride) {
            sb.append("+local_runtime_override");
        }
        return sb.toString();
    }

    private static String buildInvestmentAndRisk(
            RouteAdmissionResult.Decision decision,
            Set<String> confirmedMissing,
            Set<String> unknownPrereqs,
            boolean versionCaveat) {
        List<String> notes = new ArrayList<>();
        if (!confirmedMissing.isEmpty()) {
            notes.add("仍缺材料：" + String.join("、", confirmedMissing));
        }
        if (!unknownPrereqs.isEmpty()) {
            notes.add("含待核实前置条件（" + unknownPrereqs.size() + "项）");
        }
        if (versionCaveat) {
            notes.add("外部文档版本差异需进游戏复核");
        }
        if (decision == RouteAdmissionResult.Decision.ADMITTED_CORRECTED) {
            notes.add("已按本地实际配方/库存校正");
        }
        if (notes.isEmpty()) {
            return "基于当前已核实本地事实，可直接推进。";
        }
        return String.join("；", notes);
    }

    private static List<String> mergeTargets(
            List<String> craftTargets, List<String> observedLocations, List<String> resolvedTargets) {
        Set<String> merged = new LinkedHashSet<>();
        merged.addAll(resolvedTargets);
        for (String c : craftTargets) {
            if (c != null && !c.isBlank()) {
                merged.add(c.trim());
            }
        }
        for (String loc : observedLocations) {
            if (loc != null && !loc.isBlank()) {
                merged.add(loc.trim());
            }
        }
        return List.copyOf(merged);
    }

    private static List<String> buildRemainingDependencies(
            Set<String> confirmedMissing, Set<String> unknownPrereqs, List<String> potentialDeps) {
        Set<String> deps = new LinkedHashSet<>();
        deps.addAll(confirmedMissing);
        deps.addAll(unknownPrereqs);
        for (String p : potentialDeps) {
            if (deps.size() >= 10) {
                break;
            }
            deps.add(p);
        }
        return List.copyOf(deps);
    }

    private static String resolveStableRouteId(AiRouteProposal proposal, Set<String> usedRouteIds) {
        String base = proposal.routeId();
        if (base == null || base.isBlank()) {
            String kindSlug = proposal.objectiveKind()
                    .replaceAll("[^a-z0-9_-]+", "-")
                    .replaceAll("^-+|-+$", "");
            if (kindSlug.isEmpty()) {
                kindSlug = "route";
            }
            String asciiObj = proposal.objective()
                    .toLowerCase(Locale.ROOT)
                    .replaceAll("[^a-z0-9]+", "-")
                    .replaceAll("^-+|-+$", "");
            if (asciiObj.length() > 28) {
                asciiObj = asciiObj.substring(0, 28).replaceAll("-+$", "");
            }
            base = asciiObj.length() >= 3
                    ? ("ai-" + kindSlug + "-" + asciiObj)
                    : ("ai-" + kindSlug + "-" + shortSha256Hex(proposal.objective(), 8));
        }
        String candidate = base;
        int suffix = 2;
        while (usedRouteIds != null && !usedRouteIds.add(candidate)) {
            candidate = base + "-" + suffix++;
        }
        return candidate;
    }

    private static String shortSha256Hex(String input, int hexChars) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((input == null ? "" : input).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hexChars);
            for (byte b : digest) {
                sb.append(String.format(Locale.ROOT, "%02x", b));
                if (sb.length() >= hexChars) {
                    break;
                }
            }
            return sb.substring(0, Math.min(hexChars, sb.length()));
        } catch (NoSuchAlgorithmException ex) {
            return Integer.toHexString((input == null ? "" : input).hashCode());
        }
    }

    private static String collectAllProposalText(AiRouteProposal p) {
        StringBuilder sb = new StringBuilder();
        sb.append(p.objective()).append('\n')
                .append(p.explanation()).append('\n')
                .append(p.recommendedNextAction()).append('\n');
        appendList(sb, p.claimedObservedLocations());
        appendList(sb, p.claimedAvailableResources());
        appendList(sb, p.claimedMissingResources());
        appendList(sb, p.unknownPrerequisites());
        appendList(sb, p.potentialDependencies());
        appendList(sb, p.claimedCraftTargets());
        appendList(sb, p.claimedRecipeIds());
        return sb.toString();
    }

    private static void appendList(StringBuilder sb, List<String> list) {
        for (String s : list) {
            if (s != null && !s.isBlank()) {
                sb.append(s).append('\n');
            }
        }
    }

    private record ParsedItemClaim(String itemId, Integer count) {}

    private static ParsedItemClaim parseItemClaim(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        Matcher m = ITEM_ID_WITH_COUNT_PATTERN.matcher(raw.trim());
        if (!m.find()) {
            return null;
        }
        String itemId = m.group(2).toLowerCase(Locale.ROOT);
        Integer count = null;
        if (m.group(1) != null) {
            count = Integer.parseInt(m.group(1));
        } else if (m.group(3) != null) {
            count = Integer.parseInt(m.group(3));
        }
        return new ParsedItemClaim(itemId, count);
    }

    static SessionContext extractSession(PlanningTurnBundle authoritative) {
        if (authoritative == null || authoritative.pendingMutation() == null) {
            return null;
        }
        PendingMemoryMutation m = authoritative.pendingMutation();
        if (!m.expectedSessionId().isBlank()
                && !m.expectedSaveId().isBlank()
                && !m.expectedPlayerUuid().isBlank()) {
            return new SessionContext(m.expectedSessionId(), m.expectedSaveId(), m.expectedPlayerUuid());
        }
        if (m.nextSessionProposals() != null
                && !m.nextSessionProposals().sessionId().isBlank()
                && !m.nextSessionProposals().saveId().isBlank()
                && !m.nextSessionProposals().playerUuid().isBlank()) {
            return new SessionContext(
                    m.nextSessionProposals().sessionId(),
                    m.nextSessionProposals().saveId(),
                    m.nextSessionProposals().playerUuid());
        }
        return null;
    }

    private static boolean containsAnyLower(String haystack, Collection<String> needles) {
        if (haystack == null || haystack.isBlank()) {
            return false;
        }
        String low = haystack.toLowerCase(Locale.ROOT);
        for (String needle : needles) {
            if (needle != null && !needle.isEmpty() && low.contains(needle.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static void addUnique(List<String> target, String value) {
        if (value != null && !value.isBlank() && !target.contains(value)) {
            target.add(value);
        }
    }

    private static String extractPath(String id) {
        int colon = id.indexOf(':');
        return colon >= 0 ? id.substring(colon + 1) : id;
    }

    // -------------------------------------------------------------------------
    // Compact Pure-Java Dinic Max-Flow for Exact Overlapping-Ingredient Contention
    // -------------------------------------------------------------------------

    private static final class DinicMaxFlow {
        private final int n;
        private final int[] head;
        private final int[] tail;
        private final int[] level;
        private final int[] iter;
        private int[] to;
        private int[] cap;
        private int[] next;
        private int edgeCount = 0;

        DinicMaxFlow(int n, int initialEdgeCapacity) {
            this.n = n;
            this.head = new int[n];
            this.tail = new int[n];
            Arrays.fill(this.head, -1);
            Arrays.fill(this.tail, -1);
            this.level = new int[n];
            this.iter = new int[n];
            int capEdges = Math.max(16, initialEdgeCapacity * 2);
            this.to = new int[capEdges];
            this.cap = new int[capEdges];
            this.next = new int[capEdges];
        }

        int addEdge(int u, int v, int capacity) {
            ensureCapacity(edgeCount + 2);
            int forwardIdx = edgeCount;
            addHalfEdge(u, v, Math.max(0, capacity));
            addHalfEdge(v, u, 0);
            return forwardIdx;
        }

        int edgeCapacity(int edgeIdx) {
            return cap[edgeIdx];
        }

        private void addHalfEdge(int u, int v, int capacity) {
            int idx = edgeCount++;
            to[idx] = v;
            cap[idx] = capacity;
            next[idx] = -1;
            if (head[u] == -1) {
                head[u] = idx;
            } else {
                next[tail[u]] = idx;
            }
            tail[u] = idx;
        }

        private void ensureCapacity(int needed) {
            if (needed <= to.length) {
                return;
            }
            int newCap = Math.max(needed, to.length * 2);
            to = Arrays.copyOf(to, newCap);
            cap = Arrays.copyOf(cap, newCap);
            next = Arrays.copyOf(next, newCap);
        }

        int maxFlow(int source, int sink) {
            int total = 0;
            int[] queue = new int[n];
            while (bfs(source, sink, queue)) {
                System.arraycopy(head, 0, iter, 0, n);
                int pushed;
                while ((pushed = dfs(source, sink, Integer.MAX_VALUE)) > 0) {
                    total += pushed;
                }
            }
            return total;
        }

        private boolean bfs(int source, int sink, int[] queue) {
            Arrays.fill(level, -1);
            level[source] = 0;
            int qh = 0;
            int qt = 0;
            queue[qt++] = source;
            while (qh < qt) {
                int u = queue[qh++];
                for (int e = head[u]; e != -1; e = next[e]) {
                    int v = to[e];
                    if (cap[e] > 0 && level[v] < 0) {
                        level[v] = level[u] + 1;
                        queue[qt++] = v;
                    }
                }
            }
            return level[sink] >= 0;
        }

        private int dfs(int u, int sink, int flow) {
            if (u == sink) {
                return flow;
            }
            for (int e = iter[u]; e != -1; e = next[e]) {
                iter[u] = e;
                int v = to[e];
                if (cap[e] > 0 && level[v] == level[u] + 1) {
                    int pushed = dfs(v, sink, Math.min(flow, cap[e]));
                    if (pushed > 0) {
                        cap[e] -= pushed;
                        cap[e ^ 1] += pushed;
                        return pushed;
                    }
                }
            }
            return 0;
        }
    }
}
