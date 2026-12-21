package com.aria.companion.runtime;

import com.aria.companion.planning.tools.PlanningToolRegistry;
import com.aria.companion.planning.verification.ExternalDocumentSanitizer;
import com.aria.companion.protocol.ActionAllowlist;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.TurnToolContext;
import com.aria.companion.providers.CloudReplyParser;
import com.aria.companion.tools.LocalGuideIndex;
import com.aria.companion.tools.NearbySubjectResolver;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Resolve a single known gameplay subject before the first answer, on the turn worker only. */
final class ObjectAdvice {
    private static final Set<String> QUESTIONS = Set.of("HELD_ITEM", "ITEM_USES", "IDENTIFY_OBJECT",
            "OBJECT_USES", "ENTITY_BEHAVIOR", "MACHINE_PROCESSING", "CRAFTING_RECIPE");

    private static final Pattern DISPLAY_NAME = Pattern.compile("[\\p{L}\\p{N} '·’_-]{1,50}");
    private static final Pattern ASK_ID = Pattern.compile("(?i)注册名|注册号|标识符|命名空间|(?<![a-z])id(?![a-z])|registry");
    private static final Pattern PASSIVE_CLAIM = Pattern.compile(
            "(?:看起来|似乎|应该|属于|就是|是个?|表现得)(?:很|比较|是)?(?:被动|温顺|无害)|(?:可以|能)放心靠近");
    private static final Pattern UNCHECKED_MISS = Pattern.compile(
            "(?:我(?:也|还|暂时)?|手册里)?(?:没有|没|未)(?:能)?(?:查到|查着|检索到)(?:可靠的?|有用的?|相关的?)?(?:资料|文档|记录|说明)");
    private static final Pattern FALSE_EXTERNAL_LOOKUP_ZH = Pattern.compile(
            "我(?:刚才|刚刚|刚)?(?:联网|上网)查(?:了|过)(?:一下)?(?:公开说明|公开资料|资料|文档)?"
                    + "|我(?:刚才|刚刚|刚)?查(?:了|过)(?:一下)?(?:公开说明|公开资料|网上资料|在线文档|百科)");
    private static final Pattern FALSE_EXTERNAL_LOOKUP_EN = Pattern.compile(
            "(?i)\\bI\\s+(?:just\\s+)?(?:checked|searched)\\s+(?:online|the\\s+(?:public\\s+)?docs|the\\s+wiki)\\b");
    private static final Pattern FALSE_ANY_LOOKUP_ZH = Pattern.compile(
            "我(?:刚才|刚刚|刚)?查了(?:一下)?(?=[，。！？；：、,.:;!?\\s]|$)");

    private ObjectAdvice() {}

    static void present(NativeTurnRequest request, AriaProtocolModels.CompanionReplyResponse reply) {
        if (reply.dialogue == null) return;
        var ctx = request.toolContext();
        boolean noDocs = ctx == null || (!ctx.hasUntrustedLocalData() && ctx.externalDocuments().isEmpty());
        var facts = request.knowledgeEvidence();
        if (facts != null) {
            // On a broken envelope the client can still ask a useful question without a paid retry.
            boolean malformed = reply.missingFacts != null && reply.missingFacts.contains(CloudReplyParser.FORMAT_FALLBACK);
            boolean askedForId = ASK_ID.matcher(request.playerMessage()).find();
            if (!askedForId && facts.unknownReasons().contains("target_reference_ambiguous")
                    && (malformed || (!reply.dialogue.contains("？") && !reply.dialogue.contains("?"))
                            || request.nearbyEntitiesInView().stream().anyMatch(s -> reply.dialogue.contains(s.registryId())))) {
                var names = request.nearbyEntitiesInView().stream().filter(NearbySubjectResolver::isCurrentEntity)
                        .map(PerceivedObjectSnapshot::displayName).filter(name -> DISPLAY_NAME.matcher(name).matches())
                        .distinct().limit(3).toList();
                if (names.size() == 2) {
                    reply.dialogue = "你指的是" + names.getFirst() + "，还是" + names.getLast() + "？";
                    reply.overheadBubble = null;
                    return;
                }
            }
            if (!askedForId) {
                for (var object : facts.perceivedObjects()) {
                    String id = object.registryId();
                    String name = object.displayName();
                    if (!id.equals(facts.resolvedSubjectId()) || id.isBlank() || name.equals(id)
                            || !DISPLAY_NAME.matcher(name).matches()) continue;
                    if (NearbySubjectResolver.isCurrentEntity(object) && (malformed
                            || (noDocs && PerceivedObjectSnapshot.AGGRESSION_UNKNOWN.equals(object.behaviorOrAggressionState())
                                    && PASSIVE_CLAIM.matcher(reply.dialogue).find()))) {
                        String hint = object.interactionHint().contains("tamable(untamed)") ? "，还没被驯服" : "";
                        reply.dialogue = "那是" + name + hint + "。它会不会主动攻击，我还不能确定。";
                        reply.overheadBubble = null;
                        return;
                    }
                    Pattern exact = Pattern.compile("(?<![a-zA-Z0-9_.:/-])" + Pattern.quote(id) + "(?![a-zA-Z0-9_:/-])");
                    reply.dialogue = exact.matcher(reply.dialogue).replaceAll(name);
                    if (reply.overheadBubble != null) reply.overheadBubble = exact.matcher(reply.overheadBubble).replaceAll(name);
                }
            }
        }
        boolean ranExternal = ctx != null && (ctx.externalRetrievalsExecuted() > 0
                || ctx.toolHistory().stream().anyMatch(r -> r.externalCall() || r.guardNotes().contains("external_cache_hit")));
        boolean ranSuccessfulExternal = ctx != null && ctx.toolHistory().stream().anyMatch(r -> r.success()
                && (r.externalCall() || r.guardNotes().contains("external_cache_hit")));
        boolean ranSuccessfulLocal = ctx != null && ctx.toolHistory().stream()
                .anyMatch(r -> r.success() && !r.externalCall() && !PlanningToolRegistry.isExternalTool(r.toolName()));
        boolean hasPreloadedKnowledge = facts != null
                && (!facts.matchedItems().isEmpty() || !facts.recipes().isEmpty());
        if (!ranExternal) {
            reply.dialogue = FALSE_EXTERNAL_LOOKUP_ZH.matcher(reply.dialogue).replaceAll("我这轮没有联网查询");
            reply.dialogue = FALSE_EXTERNAL_LOOKUP_EN.matcher(reply.dialogue).replaceAll("I haven't checked online this turn");
            if (reply.overheadBubble != null
                    && (FALSE_EXTERNAL_LOOKUP_ZH.matcher(reply.overheadBubble).find()
                            || FALSE_EXTERNAL_LOOKUP_EN.matcher(reply.overheadBubble).find())) {
                reply.overheadBubble = null;
            }
            if (noDocs && !ranSuccessfulLocal && !hasPreloadedKnowledge) {
                reply.dialogue = FALSE_ANY_LOOKUP_ZH.matcher(reply.dialogue).replaceAll("我这轮还没实际查询");
                if (reply.overheadBubble != null && FALSE_ANY_LOOKUP_ZH.matcher(reply.overheadBubble).find()) {
                    reply.overheadBubble = null;
                }
            }
        }
        if (ctx != null && noDocs && !ranSuccessfulExternal && !ranSuccessfulLocal) {
            reply.dialogue = UNCHECKED_MISS.matcher(reply.dialogue).replaceAll("我还不能确定");
            if (reply.overheadBubble != null && UNCHECKED_MISS.matcher(reply.overheadBubble).find()) reply.overheadBubble = null;
        }
    }

    static String observedEntityId(NativeTurnRequest request) {
        var facts = request.knowledgeEvidence();
        if (facts == null || facts.resolvedSubjectId().isEmpty() || !QUESTIONS.contains(facts.queryKind())
                || !NearbySubjectResolver.isCurrentSight(request.gameContext())) return "";
        return facts.perceivedObjects().stream().anyMatch(s -> NearbySubjectResolver.isCurrentEntity(s)
                && s.registryId().equals(facts.resolvedSubjectId())) ? facts.resolvedSubjectId() : "";
    }

    static boolean movement(String text) {
        return ActionAllowlist.hasExplicitMovementIntent(text, AllowedActionType.FOLLOW)
                || ActionAllowlist.hasExplicitMovementIntent(text, AllowedActionType.STAY);
    }

    private static ExternalKnowledgeLookupDescriptor subject(NativeTurnRequest request) {
        var evidence = request.knowledgeEvidence();
        if (evidence == null || !QUESTIONS.contains(evidence.queryKind()) || evidence.resolvedSubjectId().isBlank()
                || ("CRAFTING_RECIPE".equals(evidence.queryKind()) && !evidence.recipes().isEmpty())) return null;
        for (var d : evidence.externalLookupDescriptors()) {
            if (!d.registryId().equals(evidence.resolvedSubjectId()) || "minecraft".equals(d.namespace())
                    || "mod_ownership_lookup".equals(d.lookupHint()) || "AMBIGUOUS".equals(d.ownershipConfidence())) continue;
            if (!"ITEM".equals(d.objectType()) && !NearbySubjectResolver.isCurrentSight(request.gameContext())) continue;
            // Do not turn an arbitrary chat-supplied registry string into outbound traffic.
            boolean observed = evidence.perceivedObjects().stream().anyMatch(s -> s.isValidTarget()
                    && s.possessionStatus() != EvidenceStatus.HISTORICAL_OBSERVATION
                    && d.registryId().equals(s.registryId()) && d.objectType().equals(s.objectKind().name()));
            if (observed || ("ITEM".equals(d.objectType()) && evidence.matchedItems().stream().anyMatch(
                    item -> item.registered() && item.itemId().equals(d.registryId())))) return d;
        }
        return null;
    }

    static NativeTurnRequest prepare(NativeTurnRequest request, PlanningToolExecutorPort executor,
            CancellationToken token, boolean enoughTime) {
        TurnToolContext ctx = request.toolContext();
        if (ctx == null || !ctx.toolsEnabled() || token.isCancelled() || !ctx.toolHistory().isEmpty()
                || ctx.externalRetrievalsExecuted() > 0 || !ctx.externalDocuments().isEmpty()
                || ctx.hasUntrustedLocalData() || movement(request.playerMessage())) return request;
        var d = subject(request);
        if (d == null) return request;
        var hit = LocalGuideIndex.lookup(d.registryId(), d.objectType());
        if (hit.isPresent()) {
            var guide = hit.get();
            var clean = ExternalDocumentSanitizer.sanitizeUntrustedText(guide.title() + "：" + guide.text());
            if (!clean.injectionStripped() && !clean.text().isBlank()) {
                var ev = new PlanningEvidenceItem("guide-1", "public_guide", EvidenceStatus.INCOMPLETE,
                        null, null, "installed_public_guide", clean.text(), true, "", Map.of());
                return request.withToolContext(ctx.withRoundResults(List.of(ev), List.of(), List.of(), 0, 0, List.of()));
            }
        }
        if (!ctx.externalRetrievalAvailable()) return request.withToolContext(ctx.withGuardNote("public_docs_off"));
        var cfg = executor.loopConfig();
        if (!enoughTime || cfg.maxExternalRetrievals() == 0 || cfg.maxToolCalls() == 0) {
            return request.withToolContext(ctx.withGuardNote("public_docs_budget_skipped"));
        }
        var lookup = new PlanningToolRequest("prefetch-1", PlanningToolRegistry.TOOL_LOOKUP_MOD_DOCUMENTATION,
                Map.of("object_id", d.registryId(), "mod_id", d.modId()), "");
        var context = new PlanningToolExecutorPort.ExecutionContext(request.session(), request.gameContext(),
                request.knowledgeEvidence(), null, 0, 0, cfg, request.nearbyEntitiesInView());
        PlanningToolResult result;
        try {
            result = executor.executeTool(lookup, context, token);
        } catch (RuntimeException failure) {
            result = new PlanningToolResult(lookup.callId(), lookup.toolName(), false, true, "ERROR",
                    "暂时无法读取外部资料。", List.of(), List.of(), List.of());
        }
        if (result == null) return request.withToolContext(ctx.withGuardNote("public_docs_unavailable"));
        return request.withToolContext(ctx.withRoundResults(result.addedLocalEvidence(), result.addedExternalDocs(),
                List.of(result), 0, result.externalCall() ? 1 : 0, result.guardNotes()));
    }
}
