package com.aria.companion.tools;

import com.aria.companion.protocol.ConversationHistoryEntry;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.TurnGameContextCapture;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Re-resolve player references against this turn's visible snapshots, never a remembered instance. */
public final class NearbySubjectResolver {
    private static final Set<String> NOT_CURRENT = Set.of(
            "past_observation", "pinned_target_unverified_now", "pinned_target_changed_or_removed",
            "realtime_state_unknown", "chunk_unloaded");
    private static final Pattern PREFIX = Pattern.compile(
            "^(?:我(?:指|说|问)的是?|就是|我是说|请问|看看)?(?:.{1,24}(?:旁边|边上)的)?(?:[这那]一?[只条头匹个]?|this |that )?\\s*");
    private static final Pattern QUESTION_TAIL = Pattern.compile(
            "^[，, ]*(?:呢|啊|呀|吗|是|你|能|可以|会|吃|有|怎么|如何|到底|什么|哪个|来自|危险|安全吗|叫|属于|要|可否|好像|的(?:品种|种类|名字|用途|属性))");
    private static final Pattern ENTITY_QUESTION = Pattern.compile(
            "(?:[这那][只条头匹个]?|附近的?|旁边的?)?(?:是|是什么|是啥|什么)?(?:生物|动物|实体|怪物|怪|家伙)(?:是什么|是啥|呢|吗)?");
    private static final Pattern OBJECT_QUESTION = Pattern.compile(
            "(?:这|这个|这东西|这个东西|这玩意)(?:是)?(?:什么|啥)(?:东西)?|what is this");
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "(?:那|所以|那到底)?[，, ]*(?:它|这个|这东西|那只|这只|这条|那个)?(?:到底|具体|还|又|要)?"
                    + "(?:怎么用|怎么使用|如何使用|有什么用|有啥用|干嘛用的|能干嘛|是什么|是啥|叫啥|啥|什么|有毒吗|危险吗|安全吗|"
                    + "会(?:不会)?攻击我|(?:能|能不能|可以)(?:骑|驯服)|是?什么品种|怎么驯服|怎么养|吃什么|吃啥|怎么喂|怎么做|哪个模组的|怎么获得|"
                    + "详细点|说详细点|具体点|再说说|详细说说|再查查|查一下|然后呢|还有呢|how do i use it|它|这个|这只|那只|这条|那个|it)"
                    + "(?:的|啊|呀|呢|吗)?");
    private static final Pattern NAMED_CREATURE = Pattern.compile(
            "[这那]一?[只条头匹].+(?:是什么|是啥|怎么驯服|能骑|会攻击|怎么用|有什么用|吃什么|什么品种).*");

    private NearbySubjectResolver() {}

    public static NativeTurnRequest resolve(NativeTurnRequest request) {
        TurnGameContextCapture game = request.gameContext();
        PerceivedObjectSnapshot sight = game == null ? null : game.targetedObjectPerception();
        List<PerceivedObjectSnapshot> nearby = request.nearbyEntitiesInView().stream()
                .filter(NearbySubjectResolver::isCurrentEntity).toList();
        if (nearby.size() != request.nearbyEntitiesInView().size()) {
            request = request.withNearbyEntitiesInView(nearby);
        }
        if (!isCurrentSight(game)) {
            return request; // Preserve explicit unverified pin notices, never upgrade them.
        }
        if (sight != null && (!sight.isValidTarget() || ObjectTargetingResolver.isExcludedId(sight.registryId()))) {
            sight = null; // An excluded crosshair ray does not invalidate separate LOS-checked nearby captures.
        }
        List<PerceivedObjectSnapshot> entities = isCurrentEntity(sight) ? List.of(sight) : nearby;
        String text = normalize(request.playerMessage());
        ObjectTargetingResolver.TargetingAnalysis analysis = ObjectTargetingResolver.analyze(text);
        if (analysis.scope() == ObjectTargetingResolver.TargetingScope.HAND_ONLY
                || analysis.expectedKind() == PerceivedObjectKind.BLOCK) {
            return request;
        }
        List<PerceivedObjectSnapshot> named = namedEntities(text, entities);
        if (!named.isEmpty()) {
            return bind(request, named, analysis);
        }
        if (ENTITY_QUESTION.matcher(text).matches()) {
            return bind(request, entities, analysis);
        }
        boolean followUp = followUp(text);
        if (!followUp && NAMED_CREATURE.matcher(text).matches()) {
            return bind(request, List.of(), analysis);
        }
        if (!followUp && analysis.scope() != ObjectTargetingResolver.TargetingScope.EXPLICIT_SUBJECT) {
            return request;
        }
        PerceivedObjectSnapshot hand = ObjectTargetingResolver.currentHeldTarget(request);
        List<PerceivedObjectSnapshot> held = hand != null && current(hand) ? List.of(hand) : List.of();
        if (!followUp) {
            return !held.isEmpty() && names(text, hand) ? bind(request, held, analysis) : request;
        }
        boolean entityOnly = analysis.expectedKind() == PerceivedObjectKind.ENTITY
                || analysis.asksBehaviorOrAggression();
        if (isCurrentEntity(sight) && (entityOnly || text.matches(".*(?:它|这条|品种|骑|吃|喂|养|危险|安全).*"))) {
            return bind(request, entities, analysis);
        }
        boolean genericUse = text.startsWith("这个") && analysis.asksUsesOrCapability();
        // Only a recent *player* turn can narrow the candidates. Do not read the assistant's
        // answer, narration or speaker name, even when it sounds like a confident identification.
        int turns = 0;
        for (ConversationHistoryEntry entry : request.conversationHistory().reversed()) {
            if (!ConversationHistoryEntry.ROLE_USER.equals(entry.role())) {
                continue;
            }
            if (++turns > 3) {
                break;
            }
            if (!entry.observedEntityId().isEmpty()) {
                // Names can be shared by unrelated mods. Historical identity can only narrow current evidence.
                return bind(request, entities.stream()
                        .filter(s -> s.registryId().equals(entry.observedEntityId())).toList(), analysis);
            }
            String prior = normalize(entry.text());
            List<PerceivedObjectSnapshot> matches = namedEntities(prior, entities);
            if (!matches.isEmpty()) {
                return bind(request, matches, analysis);
            }
            if (ENTITY_QUESTION.matcher(prior).matches()) {
                return bind(request, entities, analysis);
            }
            ObjectTargetingResolver.TargetingAnalysis previous = ObjectTargetingResolver.analyze(prior);
            if (previous.scope() == ObjectTargetingResolver.TargetingScope.HAND_ONLY
                    || !held.isEmpty() && names(prior, hand)) {
                return bind(request, entityOnly ? entities : held, analysis);
            }
            if (OBJECT_QUESTION.matcher(prior).matches()) {
                if (entityOnly) {
                    return bind(request, entities, analysis);
                }
                if (sight == null && !held.isEmpty()) {
                    return bind(request, held, analysis);
                }
                if (held.isEmpty() && (isCurrentEntity(sight) || sight == null && text.contains("它"))) {
                    return bind(request, entities, analysis);
                }
                return request;
            }
            if (!followUp(prior)) {
                // An absent named subject must not silently become a different mob or held item.
                return entityOnly || text.contains("它") || analysis.asksUsesOrCapability()
                        || prior.matches("[这那][只条头匹].+")
                        ? bind(request, List.of(), analysis) : request;
            }
            // A use question can itself refer back to a named creature, not necessarily the hand.
            genericUse |= prior.startsWith("这个") && previous.asksUsesOrCapability();
        }
        if (entityOnly || (text.contains("它") && held.isEmpty() && (sight == null || isCurrentEntity(sight)))) {
            return bind(request, entities, analysis);
        }
        if (genericUse && sight == null && !held.isEmpty()) {
            return bind(request, held, analysis);
        }
        return request;
    }

    public static boolean isCurrentSight(TurnGameContextCapture game) {
        return game == null || (game.unknownFields().stream().noneMatch(NOT_CURRENT::contains)
                && (game.targetedObjectPerception() == null || current(game.targetedObjectPerception())));
    }

    public static boolean isCurrentEntity(PerceivedObjectSnapshot snapshot) {
        return snapshot != null && snapshot.objectKind() == PerceivedObjectKind.ENTITY
                && snapshot.isValidTarget() && !ObjectTargetingResolver.isExcludedId(snapshot.registryId()) && current(snapshot);
    }

    private static boolean current(PerceivedObjectSnapshot snapshot) {
        return snapshot.possessionStatus() != EvidenceStatus.HISTORICAL_OBSERVATION
                && snapshot.unknownFields().stream().noneMatch(NOT_CURRENT::contains);
    }

    private static String normalize(String text) {
        return KnowledgeTextNormalizer.sanitizeSingleLine(text, 400).toLowerCase(Locale.ROOT)
                .replaceAll("[?？!！。.…]+$", "").trim();
    }

    private static boolean followUp(String text) {
        return !text.isBlank() && text.length() <= 24 && FOLLOW_UP.matcher(text).matches();
    }

    private static List<PerceivedObjectSnapshot> namedEntities(String text, List<PerceivedObjectSnapshot> entities) {
        List<PerceivedObjectSnapshot> matches = entities.stream().filter(s -> names(text, s)).toList();
        if (matches.size() == 1) {
            String id = matches.getFirst().registryId();
            return entities.stream().filter(s -> id.equals(s.registryId())).toList();
        }
        return matches;
    }

    private static boolean names(String text, PerceivedObjectSnapshot snapshot) {
        String subject = PREFIX.matcher(text).replaceFirst("");
        for (String name : List.of(snapshot.registryId(), snapshot.displayName().toLowerCase(Locale.ROOT))) {
            if (!name.isBlank() && subject.startsWith(name)
                    && (subject.equals(name) || QUESTION_TAIL.matcher(subject.substring(name.length())).find())) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesCurrentSubject(KnowledgeEvidenceBundle evidence, PerceivedObjectSnapshot selected,
            long timestamp) {
        var freshness = evidence.dataFreshness();
        if (!selected.registryId().equals(evidence.resolvedSubjectId()) || freshness.observedAtMs() == null
                || freshness.status() == EvidenceStatus.UNKNOWN || freshness.status() == EvidenceStatus.HISTORICAL_OBSERVATION
                || evidence.externalLookupDescriptors().stream().anyMatch(d -> !selected.registryId().equals(d.registryId())
                        || !selected.objectKind().name().equals(d.objectType()))) {
            return false;
        }
        boolean sameTurn = freshness.observedAtMs() == timestamp;
        if (selected.objectKind() != PerceivedObjectKind.ITEM) {
            return sameTurn && evidence.perceivedObjects().equals(List.of(selected));
        }
        // A current recipe index is stamped at reload, not at hand capture. Legacy captures
        // may have only the registry identity, with no live stack or lookup descriptor.
        return (sameTurn || "local_modpack_index".equals(freshness.source()))
                && evidence.perceivedObjects().stream().allMatch(p -> current(p)
                        && p.objectKind() == PerceivedObjectKind.ITEM && selected.registryId().equals(p.registryId())
                        && (p.stackCount() == 0 || p.stackCount() == selected.stackCount()
                                && p.durabilityDamage() == selected.durabilityDamage()
                                && p.tooltipSummaries().equals(selected.tooltipSummaries())));
    }

    private static NativeTurnRequest bind(NativeTurnRequest request, List<PerceivedObjectSnapshot> candidates,
            ObjectTargetingResolver.TargetingAnalysis analysis) {
        long timestamp = request.gameContext() == null ? request.capturedAtMs() : request.gameContext().capturedAtMs();
        KnowledgeEvidenceBundle existing = request.knowledgeEvidence();
        String kind = analysis.asksModOwnership() ? "MOD_OWNERSHIP"
                : (analysis.asksBehaviorOrAggression() ? "ENTITY_BEHAVIOR" : "IDENTIFY_OBJECT");
        if (candidates.size() == 1) {
            PerceivedObjectSnapshot selected = candidates.getFirst();
            if (existing != null && matchesCurrentSubject(existing, selected, timestamp)) {
                return request;
            }
            if (selected.objectKind() == PerceivedObjectKind.ITEM) {
                kind = analysis.asksUsesOrCapability() ? "ITEM_USES" : "HELD_ITEM";
            }
        }
        return request.withKnowledgeEvidence(DefaultTurnEvidenceProvider.conversationalSubject(kind, timestamp, candidates));
    }
}
