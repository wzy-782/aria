package com.aria.companion.providers;

import static com.aria.companion.providers.CloudTextSanitizer.sanitizeSingleLine;

import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.ItemUsageEntry;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MaterialShortfallEntry;
import com.aria.companion.protocol.MemoryAttribution;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.OwnershipConfidence;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeStageSpec;
import com.aria.companion.protocol.VisibilityLevel;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Bounded JSON serializer and evidence-reference mapper for {@link KnowledgeEvidenceBundle}.
 */
final class KnowledgeEvidenceSerializer {

    private static final int MAX_KNOWLEDGE_EVIDENCE_BYTES = 18_432;
    private static final int MAX_CONTAINER_STACKS_INCLUDED = 27;
    private static final Gson CONTEXT_GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .serializeNulls()
            .create();

    private enum SerializationMode {
        FULL,
        COMPACT,
        MINIMAL
    }

    private KnowledgeEvidenceSerializer() {}

    static void appendKnowledgeEvidenceRefs(
            String requestId,
            long nowMs,
            KnowledgeEvidenceBundle bundle,
            List<AriaProtocolModels.EvidenceRef> out) {
        DataFreshness freshness = bundle.dataFreshness();
        AriaProtocolModels.EvidenceRef knowledgeRef = new AriaProtocolModels.EvidenceRef();
        knowledgeRef.evidenceId = "ev-knowledge-" + requestId;
        knowledgeRef.source = freshness.source().isEmpty()
                ? "local_modpack_knowledge"
                : sanitizeSingleLine(freshness.source(), 64);
        knowledgeRef.verified = freshness.status() == EvidenceStatus.VERIFIED_CURRENT;
        knowledgeRef.freshnessMs = freshness.freshnessMs();
        knowledgeRef.fact = "query=" + sanitizeSingleLine(bundle.queryKind(), 40)
                + ", status=" + freshness.status().name()
                + ", recipes=" + bundle.recipes().size()
                + ", usages=" + bundle.usages().size();
        out.add(knowledgeRef);

        if (!bundle.relevantItemCounts().isEmpty() || !bundle.relevantContainers().isEmpty()) {
            boolean hasNonVerifiedContainer = false;
            boolean hasVerifiedSource = false;
            Long maxAgeMs = null;
            for (AggregatedItemCount cnt : bundle.relevantItemCounts()) {
                if (cnt.verifiedCarriedCount() != null || cnt.verifiedAccessibleStorageCount() != null) {
                    hasVerifiedSource = true;
                }
                if (cnt.hasUnknownSources() || cnt.historicalObservedStorageCount() != null) {
                    hasNonVerifiedContainer = true;
                }
                if (cnt.latestObservedAtMs() != null) {
                    long age = Math.max(0L, nowMs - cnt.latestObservedAtMs());
                    maxAgeMs = maxAgeMs == null ? age : Math.max(maxAgeMs, age);
                }
            }
            for (ObservedContainerRecord container : bundle.relevantContainers()) {
                if (container.status() == EvidenceStatus.VERIFIED_CURRENT) {
                    hasVerifiedSource = true;
                } else {
                    hasNonVerifiedContainer = true;
                }
                if (container.observedAtMs() != null) {
                    long age = Math.max(0L, nowMs - container.observedAtMs());
                    maxAgeMs = maxAgeMs == null ? age : Math.max(maxAgeMs, age);
                }
            }
            AriaProtocolModels.EvidenceRef invRef = new AriaProtocolModels.EvidenceRef();
            invRef.evidenceId = "ev-inventory-" + requestId;
            invRef.source = "inventory_awareness";
            invRef.verified = hasVerifiedSource && !hasNonVerifiedContainer;
            invRef.freshnessMs = maxAgeMs;
            invRef.fact = "counts=" + bundle.relevantItemCounts().size()
                    + ", containers=" + bundle.relevantContainers().size()
                    + (hasNonVerifiedContainer ? ", includes_historical_or_unknown=true" : "");
            out.add(invRef);
        }

        if (!bundle.unsupportedMechanicsNotes().isEmpty() || !bundle.unknownReasons().isEmpty()) {
            AriaProtocolModels.EvidenceRef limitRef = new AriaProtocolModels.EvidenceRef();
            limitRef.evidenceId = "ev-boundaries-" + requestId;
            limitRef.source = "knowledge_boundaries";
            limitRef.verified = false;
            limitRef.freshnessMs = freshness.freshnessMs();
            limitRef.fact = "unsupported=" + bundle.unsupportedMechanicsNotes().size()
                    + ", unknown=" + bundle.unknownReasons().size();
            out.add(limitRef);
        }
    }

    static JsonObject serializeBoundedKnowledgeEvidence(KnowledgeEvidenceBundle bundle) {
        return serializeBoundedKnowledgeEvidence(bundle, null);
    }

    static JsonObject serializeBoundedKnowledgeEvidence(
            KnowledgeEvidenceBundle bundle, String activeCompanionIdOrNull) {
        if (bundle == null) {
            JsonObject empty = new JsonObject();
            empty.addProperty("query_kind", "UNKNOWN");
            return empty;
        }
        JsonObject full = serializeKnowledgeEvidence(bundle, false, activeCompanionIdOrNull);
        if (maxSerializedUtf8Bytes(full) <= MAX_KNOWLEDGE_EVIDENCE_BYTES) {
            return full;
        }
        JsonObject compact = serializeKnowledgeEvidence(bundle, true, activeCompanionIdOrNull);
        compact.addProperty("budget_trimmed", true);
        if (maxSerializedUtf8Bytes(compact) <= MAX_KNOWLEDGE_EVIDENCE_BYTES) {
            return compact;
        }
        JsonObject minimal = serializeMinimalKnowledgeEvidence(bundle, activeCompanionIdOrNull);
        minimal.addProperty("budget_trimmed", true);
        if (maxSerializedUtf8Bytes(minimal) <= MAX_KNOWLEDGE_EVIDENCE_BYTES) {
            return minimal;
        }
        return trimMinimalToByteCap(minimal, MAX_KNOWLEDGE_EVIDENCE_BYTES);
    }

    private static JsonObject serializeKnowledgeEvidence(
            KnowledgeEvidenceBundle bundle, boolean compact, String activeCompanionIdOrNull) {
        JsonObject root = new JsonObject();
        root.addProperty("query_kind", sanitizeSingleLine(bundle.queryKind(), 48));
        if (!bundle.resolvedSubjectId().isEmpty()) {
            root.addProperty("resolved_subject_id", sanitizeSingleLine(bundle.resolvedSubjectId(), 120));
        }
        root.add("freshness", serializeFreshness(bundle.dataFreshness()));
        root.add("completeness", serializeCompleteness(bundle.completeness()));

        if (!bundle.matchedItems().isEmpty()) {
            JsonArray items = new JsonArray();
            int cap = compact ? Math.min(4, bundle.matchedItems().size()) : bundle.matchedItems().size();
            for (int i = 0; i < cap; i++) {
                items.add(serializeItemIdentity(bundle.matchedItems().get(i), compact));
            }
            root.add("matched_items", items);
        }

        if (!bundle.recipes().isEmpty()) {
            JsonArray recipes = new JsonArray();
            int cap = compact ? Math.min(4, bundle.recipes().size()) : bundle.recipes().size();
            for (int i = 0; i < cap; i++) {
                recipes.add(serializeRecipe(bundle.recipes().get(i), compact));
            }
            root.add("recipes", recipes);
        }

        if (!bundle.usages().isEmpty()) {
            JsonArray usages = new JsonArray();
            int cap = compact ? Math.min(5, bundle.usages().size()) : bundle.usages().size();
            for (int i = 0; i < cap; i++) {
                usages.add(serializeUsage(bundle.usages().get(i)));
            }
            root.add("usages", usages);
        }

        if (!bundle.shortfalls().isEmpty()) {
            JsonArray shortfalls = new JsonArray();
            int cap = compact ? Math.min(8, bundle.shortfalls().size()) : bundle.shortfalls().size();
            for (int i = 0; i < cap; i++) {
                shortfalls.add(serializeShortfall(bundle.shortfalls().get(i)));
            }
            root.add("shortfalls", shortfalls);
        }

        if (!bundle.relevantItemCounts().isEmpty()) {
            JsonArray counts = new JsonArray();
            int cap = compact ? Math.min(6, bundle.relevantItemCounts().size()) : bundle.relevantItemCounts().size();
            for (int i = 0; i < cap; i++) {
                counts.add(serializeItemCount(bundle.relevantItemCounts().get(i)));
            }
            root.add("relevant_item_counts", counts);
        }

        if (!bundle.relevantContainers().isEmpty()) {
            Set<String> allowedStackIds = collectAllowedContainerStackIds(bundle);
            JsonArray containers = new JsonArray();
            int cap = compact ? Math.min(2, bundle.relevantContainers().size()) : bundle.relevantContainers().size();
            for (int i = 0; i < cap; i++) {
                containers.add(serializeContainer(bundle.relevantContainers().get(i), compact, allowedStackIds));
            }
            root.add("relevant_containers", containers);
        }

        JsonArray publicProg = serializePublicProgression(bundle.publicProgression());
        if (!publicProg.isEmpty()) {
            root.add("public_progression", publicProg);
        }
        if (bundle.hasUnknownVisibilityProgression()) {
            root.addProperty("has_unknown_visibility_progression", true);
        }

        JsonArray perceived = serializePerceivedObjects(
                bundle.perceivedObjects(), compact ? 2 : 4, compact, false);
        if (!perceived.isEmpty()) {
            root.add("perceived_objects", perceived);
        }

        JsonArray obsArr = serializeExplorationObservations(
                bundle.explorationObservations(),
                bundle.dataFreshness().observedAtMs(),
                compact ? 4 : 8,
                false,
                activeCompanionIdOrNull);
        if (!obsArr.isEmpty()) {
            root.add("exploration_observations", obsArr);
        }

        if (!compact) {
            JsonArray descArr = serializeExternalLookupDescriptors(bundle.externalLookupDescriptors(), 4);
            if (!descArr.isEmpty()) {
                root.add("external_lookup_descriptors", descArr);
            }
        }

        addStringArrayIfNonEmpty(root, "unsupported_mechanics_notes", bundle.unsupportedMechanicsNotes(), 8, 120);
        addStringArrayIfNonEmpty(root, "unknown_reasons", bundle.unknownReasons(), 8, 120);
        addStringArrayIfNonEmpty(root, "context_notices", bundle.contextNotices(), 6, 140);
        return root;
    }

    private static JsonObject serializeMinimalKnowledgeEvidence(
            KnowledgeEvidenceBundle bundle, String activeCompanionIdOrNull) {
        JsonObject root = new JsonObject();
        root.addProperty("query_kind", sanitizeSingleLine(bundle.queryKind(), 48));
        if (!bundle.resolvedSubjectId().isEmpty()) {
            root.addProperty("resolved_subject_id", sanitizeSingleLine(bundle.resolvedSubjectId(), 120));
        }
        root.add("freshness", serializeFreshness(bundle.dataFreshness()));
        root.add("completeness", serializeCompleteness(bundle.completeness()));
        if (!bundle.shortfalls().isEmpty()) {
            JsonArray shortfalls = new JsonArray();
            for (int i = 0; i < Math.min(6, bundle.shortfalls().size()); i++) {
                shortfalls.add(serializeShortfall(bundle.shortfalls().get(i)));
            }
            root.add("shortfalls", shortfalls);
        }
        if (!bundle.relevantItemCounts().isEmpty()) {
            JsonArray counts = new JsonArray();
            for (int i = 0; i < Math.min(6, bundle.relevantItemCounts().size()); i++) {
                counts.add(serializeItemCount(bundle.relevantItemCounts().get(i)));
            }
            root.add("relevant_item_counts", counts);
        }
        if (bundle.hasUnknownVisibilityProgression()) {
            root.addProperty("has_unknown_visibility_progression", true);
        }
        JsonArray perceived = serializePerceivedObjects(bundle.perceivedObjects(), 2, true, true);
        if (!perceived.isEmpty()) {
            root.add("perceived_objects", perceived);
        }
        JsonArray obsArr = serializeExplorationObservations(
                bundle.explorationObservations(),
                bundle.dataFreshness().observedAtMs(),
                2,
                true,
                activeCompanionIdOrNull);
        if (!obsArr.isEmpty()) {
            root.add("exploration_observations", obsArr);
        }
        addStringArrayIfNonEmpty(root, "unsupported_mechanics_notes", bundle.unsupportedMechanicsNotes(), 6, 120);
        addStringArrayIfNonEmpty(root, "unknown_reasons", bundle.unknownReasons(), 6, 120);
        return root;
    }

    /**
     * Package-private helper for tests verifying full, compact, and minimal {@code perceived_objects}
     * serialization directly.
     */
    static JsonArray serializePerceivedObjectsForTest(
            List<PerceivedObjectSnapshot> perceivedObjects, boolean compact, boolean minimal) {
        int defaultCap = (minimal || compact) ? 2 : 4;
        return serializePerceivedObjects(perceivedObjects, defaultCap, compact, minimal);
    }

    static JsonArray serializePerceivedObjects(
            List<PerceivedObjectSnapshot> perceivedObjects, int cap, boolean compact, boolean minimal) {
        JsonArray arr = new JsonArray();
        if (perceivedObjects == null || perceivedObjects.isEmpty() || cap <= 0) {
            return arr;
        }
        SerializationMode mode = minimal
                ? SerializationMode.MINIMAL
                : (compact ? SerializationMode.COMPACT : SerializationMode.FULL);
        for (PerceivedObjectSnapshot p : perceivedObjects) {
            if (p == null) {
                continue;
            }
            if (arr.size() >= cap) {
                break;
            }
            arr.add(serializePerceivedObject(p, mode));
        }
        return arr;
    }

    private static JsonObject serializePerceivedObject(PerceivedObjectSnapshot p, SerializationMode mode) {
        JsonObject pObj = new JsonObject();
        ModOwnershipResolution ownership = p.ownership() == null
                ? ModOwnershipResolution.unknown("unattributed")
                : p.ownership();
        pObj.addProperty("object_kind", p.objectKind().name());
        pObj.addProperty("registry_id", sanitizeSingleLine(p.registryId(), 96));

        if (mode == SerializationMode.MINIMAL) {
            String displayName = sanitizeSingleLine(p.displayName(), 96);
            if (!displayName.isEmpty()) {
                pObj.addProperty("display_name", displayName);
            }
            String modId = sanitizeSingleLine(ownership.modId(), 64);
            if (!modId.isEmpty()) {
                pObj.addProperty("mod_id", modId);
            }
            pObj.addProperty("ownership_confidence", ownership.confidence().name());
            String behaviorState = sanitizeSingleLine(p.behaviorOrAggressionState(), 48);
            if (!behaviorState.isEmpty()) {
                pObj.addProperty("behavior_or_aggression_state", behaviorState);
            }
            if (p.health() != null && Double.isFinite(p.health())) {
                pObj.addProperty("health", p.health());
            }
            if (p.maxHealth() != null && Double.isFinite(p.maxHealth())) {
                pObj.addProperty("max_health", p.maxHealth());
            }
            String interactionHint = sanitizeSingleLine(p.interactionHint(), 120);
            if (!interactionHint.isEmpty()) {
                pObj.addProperty("interaction_hint", interactionHint);
            }
            addStringArrayIfNonEmpty(pObj, "unknown_fields", p.unknownFields(), 3, 80);
            return pObj;
        }

        boolean compact = mode == SerializationMode.COMPACT;
        pObj.addProperty("namespace", sanitizeSingleLine(p.namespace(), 48));
        String displayName = sanitizeSingleLine(p.displayName(), 96);
        if (!displayName.isEmpty()) {
            pObj.addProperty("display_name", displayName);
        }
        pObj.addProperty("ownership_confidence", ownership.confidence().name());
        String modId = sanitizeSingleLine(ownership.modId(), 64);
        if (!modId.isEmpty()) {
            pObj.addProperty("mod_id", modId);
        }
        String modDisplayName = sanitizeSingleLine(ownership.modName(), 80);
        if (!modDisplayName.isEmpty() && !modDisplayName.equals(modId)) {
            pObj.addProperty("mod_display_name", modDisplayName);
        }
        String modVersion = sanitizeSingleLine(ownership.modVersion(), 40);
        if (!modVersion.isEmpty()) {
            pObj.addProperty("mod_version", modVersion);
        }
        if (ownership.confidence() == OwnershipConfidence.AMBIGUOUS || !ownership.candidateModIds().isEmpty()) {
            addStringArrayIfNonEmpty(pObj, "candidate_mod_ids", ownership.candidateModIds(), 4, 64);
        }
        addStringArrayIfNonEmpty(pObj, "tags", p.tags(), compact ? 4 : 8, 80);
        if (p.stackCount() > 0) {
            pObj.addProperty("stack_count", p.stackCount());
        }
        if (p.durabilityMax() > 0) {
            pObj.addProperty("durability_damage", p.durabilityDamage());
            pObj.addProperty("durability_max", p.durabilityMax());
        }
        JsonArray tooltipArr = toSanitizedStringArray(p.tooltipSummaries(), compact ? 2 : 4, 120);
        if (!tooltipArr.isEmpty()) {
            pObj.add("tooltip_summaries", tooltipArr);
            pObj.addProperty("tooltips_untrusted", true);
        }
        JsonObject blockStateProps = serializeBlockStateProperties(p.blockStateProperties(), compact ? 4 : 8);
        if (!blockStateProps.isEmpty()) {
            pObj.add("block_state_properties", blockStateProps);
        }
        String blockEntityTypeId = sanitizeSingleLine(p.blockEntityTypeId(), 96);
        if (!blockEntityTypeId.isEmpty()) {
            pObj.addProperty("block_entity_type_id", blockEntityTypeId);
        }
        String interactionHint = sanitizeSingleLine(p.interactionHint(), 120);
        if (!interactionHint.isEmpty()) {
            pObj.addProperty("interaction_hint", interactionHint);
        }
        if (p.health() != null && Double.isFinite(p.health())) {
            pObj.addProperty("health", p.health());
        }
        if (p.maxHealth() != null && Double.isFinite(p.maxHealth())) {
            pObj.addProperty("max_health", p.maxHealth());
        }
        String behaviorState = sanitizeSingleLine(p.behaviorOrAggressionState(), 48);
        if (!behaviorState.isEmpty()) {
            pObj.addProperty("behavior_or_aggression_state", behaviorState);
        }
        EvidenceStatus possessionStatus = p.possessionStatus() == null ? EvidenceStatus.UNKNOWN : p.possessionStatus();
        if (possessionStatus != EvidenceStatus.UNKNOWN || p.possessedTotalCount() != null) {
            pObj.addProperty("possession_status", possessionStatus.name());
        }
        if (p.possessedTotalCount() != null) {
            pObj.addProperty("possessed_total_count", p.possessedTotalCount());
        }
        addStringArrayIfNonEmpty(pObj, "unknown_fields", p.unknownFields(), compact ? 3 : 6, 80);
        return pObj;
    }

    private static JsonObject serializeBlockStateProperties(Map<String, String> properties, int maxEntries) {
        JsonObject propsObj = new JsonObject();
        if (properties == null || properties.isEmpty() || maxEntries <= 0) {
            return propsObj;
        }
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            if (propsObj.size() >= maxEntries) {
                break;
            }
            String cleanKey = sanitizeSingleLine(entry.getKey(), 48);
            String cleanVal = sanitizeSingleLine(entry.getValue(), 48);
            if (!cleanKey.isEmpty() && !cleanVal.isEmpty()) {
                propsObj.addProperty(cleanKey, cleanVal);
            }
        }
        return propsObj;
    }

    /**
     * Serializes public exploration observations with defense-in-depth visibility filtering prior
     * to applying {@code cap} and deterministic recency derivation from {@code referenceNowMs}.
     */
    static JsonArray serializeExplorationObservations(
            List<ExplorationObservation> observations,
            Long referenceNowMs,
            int cap,
            boolean minimal) {
        return serializeExplorationObservations(observations, referenceNowMs, cap, minimal, null);
    }

    static JsonArray serializeExplorationObservations(
            List<ExplorationObservation> observations,
            Long referenceNowMs,
            int cap,
            boolean minimal,
            String activeCompanionIdOrNull) {
        JsonArray obsArr = new JsonArray();
        if (observations == null || observations.isEmpty() || cap <= 0) {
            return obsArr;
        }
        boolean projectCompanion = activeCompanionIdOrNull != null && !activeCompanionIdOrNull.isBlank();
        for (ExplorationObservation rawObs : observations) {
            // Defense-in-depth: strictly drop non-public observations before applying cap.
            if (rawObs == null || !rawObs.isPublic()) {
                continue;
            }
            if (obsArr.size() >= cap) {
                break;
            }
            ExplorationObservation obs = projectCompanion ? rawObs.forCompanion(activeCompanionIdOrNull) : rawObs;
            JsonObject oObj = new JsonObject();
            oObj.addProperty("kind", obs.kind().name());
            oObj.addProperty("registry_id", sanitizeSingleLine(obs.registryId(), 96));
            String displayName = sanitizeSingleLine(obs.displayName(), 96);
            if (!displayName.isEmpty()) {
                oObj.addProperty("display_name", displayName);
            }
            if (!minimal) {
                String modId = sanitizeSingleLine(obs.modId(), 64);
                if (!modId.isEmpty()) {
                    oObj.addProperty("mod_id", modId);
                }
                oObj.addProperty("dimension", sanitizeSingleLine(obs.dimension(), 64));
            }
            oObj.addProperty("encounter_state", obs.encounterState().name());
            if (obs.attribution() != MemoryAttribution.NONE) {
                oObj.addProperty("attribution", obs.attribution().name());
            }
            if (!minimal) {
                String biomeId = sanitizeSingleLine(obs.biomeId(), 64);
                if (!biomeId.isEmpty()) {
                    oObj.addProperty("biome_id", biomeId);
                }
                if (obs.observationCount() > 1) {
                    oObj.addProperty("observation_count", obs.observationCount());
                }
                if (referenceNowMs != null && referenceNowMs > 0L) {
                    String recency = sanitizeSingleLine(obs.recencyCategory(referenceNowMs), 32);
                    if (!recency.isEmpty() && !"UNKNOWN".equals(recency)) {
                        oObj.addProperty("recency_category", recency);
                    }
                }
            }
            String note = sanitizeSingleLine(obs.note(), 96);
            if (!note.isEmpty()) {
                oObj.addProperty("note", note);
            }
            obsArr.add(oObj);
        }
        return obsArr;
    }

    static JsonArray serializeExternalLookupDescriptors(
            List<ExternalKnowledgeLookupDescriptor> descriptors, int cap) {
        JsonArray descArr = new JsonArray();
        if (descriptors == null || descriptors.isEmpty() || cap <= 0) {
            return descArr;
        }
        for (ExternalKnowledgeLookupDescriptor d : descriptors) {
            if (d == null) {
                continue;
            }
            if (descArr.size() >= cap) {
                break;
            }
            JsonObject dObj = new JsonObject();
            dObj.addProperty("object_type", sanitizeSingleLine(d.objectType(), 32));
            dObj.addProperty("registry_id", sanitizeSingleLine(d.registryId(), 96));
            String namespace = sanitizeSingleLine(d.namespace(), 48);
            if (!namespace.isEmpty()) {
                dObj.addProperty("namespace", namespace);
            }
            dObj.addProperty("display_name", sanitizeSingleLine(d.displayName(), 96));
            dObj.addProperty("mod_id", sanitizeSingleLine(d.modId(), 64));
            String modName = sanitizeSingleLine(d.modName(), 80);
            if (!modName.isEmpty()) {
                dObj.addProperty("mod_name", modName);
            }
            dObj.addProperty("mod_version", sanitizeSingleLine(d.modVersion(), 40));
            dObj.addProperty("minecraft_version", sanitizeSingleLine(d.minecraftVersion(), 24));
            String confidence = sanitizeSingleLine(d.ownershipConfidence(), 32);
            if (!confidence.isEmpty()) {
                dObj.addProperty("ownership_confidence", confidence);
            }
            String lookupHint = sanitizeSingleLine(d.lookupHint(), 64);
            if (!lookupHint.isEmpty()) {
                dObj.addProperty("lookup_hint", lookupHint);
            }
            addStringArrayIfNonEmpty(dObj, "public_tags", d.publicTags(), 6, 80);
            dObj.addProperty("urls_untrusted", true);
            descArr.add(dObj);
        }
        return descArr;
    }

    private static JsonObject trimMinimalToByteCap(JsonObject minimal, int byteCap) {
        // Prioritize perceived_objects survival by shrinking secondary sections first.
        String[] shrinkOrder = {
            "relevant_item_counts",
            "shortfalls",
            "unsupported_mechanics_notes",
            "unknown_reasons",
            "exploration_observations"
        };
        for (String key : shrinkOrder) {
            while (maxSerializedUtf8Bytes(minimal) > byteCap
                    && minimal.has(key)
                    && minimal.get(key).isJsonArray()) {
                JsonArray arr = minimal.getAsJsonArray(key);
                if (arr.isEmpty()) {
                    minimal.remove(key);
                    break;
                }
                arr.remove(arr.size() - 1);
                if (arr.isEmpty()) {
                    minimal.remove(key);
                    break;
                }
            }
        }
        if (maxSerializedUtf8Bytes(minimal) <= byteCap) {
            return minimal;
        }
        if (minimal.has("completeness") && minimal.get("completeness").isJsonObject()) {
            JsonObject comp = minimal.getAsJsonObject("completeness");
            comp.remove("omitted_reasons");
            if (maxSerializedUtf8Bytes(minimal) > byteCap) {
                comp.remove("unsupported_categories");
            }
        }
        if (maxSerializedUtf8Bytes(minimal) > byteCap
                && minimal.has("freshness")
                && minimal.get("freshness").isJsonObject()) {
            JsonObject fresh = minimal.getAsJsonObject("freshness");
            fresh.remove("unknown_reason");
            if (maxSerializedUtf8Bytes(minimal) > byteCap) {
                fresh.remove("source");
            }
        }
        if (maxSerializedUtf8Bytes(minimal) > byteCap) {
            minimal.remove("resolved_subject_id");
        }
        if (maxSerializedUtf8Bytes(minimal) > byteCap) {
            minimal.remove("has_unknown_visibility_progression");
        }
        if (maxSerializedUtf8Bytes(minimal) > byteCap) {
            minimal.remove("completeness");
        }
        if (maxSerializedUtf8Bytes(minimal) > byteCap) {
            minimal.remove("freshness");
        }
        if (maxSerializedUtf8Bytes(minimal) <= byteCap) {
            return minimal;
        }

        if (minimal.has("perceived_objects") && minimal.get("perceived_objects").isJsonArray()) {
            JsonArray perceived = minimal.getAsJsonArray("perceived_objects");
            String[] optionalPerceivedKeys = {
                "unknown_fields", "interaction_hint", "display_name", "mod_id", "ownership_confidence"
            };
            for (String pKey : optionalPerceivedKeys) {
                for (int i = perceived.size() - 1; i >= 0 && maxSerializedUtf8Bytes(minimal) > byteCap; i--) {
                    if (perceived.get(i).isJsonObject()) {
                        perceived.get(i).getAsJsonObject().remove(pKey);
                    }
                }
            }
            while (maxSerializedUtf8Bytes(minimal) > byteCap && perceived.size() > 1) {
                perceived.remove(perceived.size() - 1);
            }
            if (maxSerializedUtf8Bytes(minimal) > byteCap) {
                minimal.remove("perceived_objects");
            }
        }
        if (maxSerializedUtf8Bytes(minimal) > byteCap) {
            minimal.addProperty("query_kind", "TRIMMED");
        }
        return minimal;
    }

    private static int maxSerializedUtf8Bytes(JsonObject obj) {
        int gsonLen = CONTEXT_GSON.toJson(obj).getBytes(StandardCharsets.UTF_8).length;
        int toStringLen = obj.toString().getBytes(StandardCharsets.UTF_8).length;
        return Math.max(gsonLen, toStringLen);
    }

    private static JsonObject serializeFreshness(DataFreshness freshness) {
        JsonObject obj = new JsonObject();
        obj.addProperty("status", freshness.status().name());
        if (freshness.observedAtMs() != null) {
            obj.addProperty("observed_at_ms", freshness.observedAtMs());
        } else {
            obj.add("observed_at_ms", JsonNull.INSTANCE);
        }
        if (freshness.freshnessMs() != null) {
            obj.addProperty("freshness_ms", freshness.freshnessMs());
        } else {
            obj.add("freshness_ms", JsonNull.INSTANCE);
        }
        if (!freshness.source().isEmpty()) {
            obj.addProperty("source", sanitizeSingleLine(freshness.source(), 80));
        }
        if (!freshness.unknownReason().isEmpty()) {
            obj.addProperty("unknown_reason", sanitizeSingleLine(freshness.unknownReason(), 120));
        }
        return obj;
    }

    private static JsonObject serializeCompleteness(CompletenessInfo info) {
        JsonObject obj = new JsonObject();
        obj.addProperty("complete", info.complete());
        obj.addProperty("total_count", info.totalCount());
        obj.addProperty("returned_count", info.returnedCount());
        obj.addProperty("truncated", info.truncated());
        addStringArrayIfNonEmpty(obj, "omitted_reasons", info.omittedReasons(), 8, 96);
        addStringArrayIfNonEmpty(obj, "unsupported_categories", info.unsupportedCategories(), 8, 96);
        return obj;
    }

    private static JsonObject serializeItemIdentity(ItemIdentity id, boolean compact) {
        JsonObject obj = new JsonObject();
        obj.addProperty("item_id", sanitizeSingleLine(id.itemId(), 120));
        obj.addProperty("namespace", sanitizeSingleLine(id.namespace(), 64));
        if (!id.displayName().isEmpty()) {
            obj.addProperty("display_name", sanitizeSingleLine(id.displayName(), 96));
        }
        if (!compact && !id.description().isEmpty()) {
            obj.addProperty("description", sanitizeSingleLine(id.description(), 160));
        }
        addStringArrayIfNonEmpty(obj, "tags", id.tags(), compact ? 4 : 12, 80);
        obj.addProperty("registered", id.registered());
        return obj;
    }

    private static JsonObject serializeRecipe(RecipeRecord recipe, boolean compact) {
        JsonObject obj = new JsonObject();
        obj.addProperty("recipe_id", sanitizeSingleLine(recipe.recipeId(), 120));
        obj.addProperty("recipe_type", sanitizeSingleLine(recipe.recipeType(), 80));
        if (!recipe.modNamespace().isEmpty()) {
            obj.addProperty("mod_namespace", sanitizeSingleLine(recipe.modNamespace(), 64));
        }
        if (!recipe.serializerId().isEmpty()) {
            obj.addProperty("serializer_id", sanitizeSingleLine(recipe.serializerId(), 96));
        }
        obj.addProperty("support_level", recipe.supportLevel().name());
        obj.addProperty("datapack_modified_or_added", recipe.datapackModifiedOrAdded());
        obj.addProperty("overrides_vanilla", recipe.overridesVanilla());
        addStringArrayIfNonEmpty(obj, "unsupported_mechanics", recipe.unsupportedMechanics(), 6, 96);

        RecipeProcessMetadata meta = recipe.processMetadata();
        if (meta != null && !RecipeProcessMetadata.NONE.equals(meta)) {
            JsonObject metaObj = new JsonObject();
            if (!meta.extractionMethod().isEmpty()) {
                metaObj.addProperty("extraction_method", sanitizeSingleLine(meta.extractionMethod(), 32));
            }
            if (!meta.machineCategory().isEmpty()) {
                metaObj.addProperty("machine_category", sanitizeSingleLine(meta.machineCategory(), 64));
            }
            if (meta.processingTimeTicks() != null) {
                metaObj.addProperty("processing_time_ticks", meta.processingTimeTicks());
            }
            if (!meta.heatRequirement().isEmpty()) {
                metaObj.addProperty("heat_requirement", sanitizeSingleLine(meta.heatRequirement(), 32));
            }
            if (meta.perTickConsumption() != null) {
                metaObj.addProperty("per_tick_consumption", meta.perTickConsumption());
            }
            if (meta.stageCount() > 1) {
                metaObj.addProperty("stage_count", meta.stageCount());
            }
            if (meta.loops() > 1) {
                metaObj.addProperty("loops", meta.loops());
            }
            if (!meta.stages().isEmpty()) {
                JsonArray stagesArr = new JsonArray();
                int stageCap = Math.min(meta.stages().size(), compact ? 3 : 6);
                for (int s = 0; s < stageCap; s++) {
                    RecipeStageSpec stage = meta.stages().get(s);
                    JsonObject stObj = new JsonObject();
                    stObj.addProperty("step_index", stage.stepIndex());
                    if (!stage.stepType().isEmpty()) {
                        stObj.addProperty("step_type", sanitizeSingleLine(stage.stepType(), 64));
                    }
                    if (!stage.transitionalItemId().isEmpty()) {
                        stObj.addProperty("transitional_item_id", sanitizeSingleLine(stage.transitionalItemId(), 96));
                    }
                    if (!stage.heatRequirement().isEmpty()) {
                        stObj.addProperty("heat_requirement", sanitizeSingleLine(stage.heatRequirement(), 32));
                    }
                    stObj.addProperty("inputs_count", stage.inputs().size());
                    stagesArr.add(stObj);
                }
                metaObj.add("stages", stagesArr);
            }
            addStringArrayIfNonEmpty(metaObj, "known_requirements", meta.knownRequirements(), 6, 80);
            addStringArrayIfNonEmpty(metaObj, "unknown_requirements", meta.unknownRequirements(), 6, 80);
            if (!metaObj.isEmpty()) {
                obj.add("process_metadata", metaObj);
            }
        }

        JsonArray inputs = new JsonArray();
        int inputCap = Math.min(recipe.inputs().size(), 12);
        for (int i = 0; i < inputCap; i++) {
            RecipeIngredientSpec in = recipe.inputs().get(i);
            JsonObject inObj = new JsonObject();
            inObj.addProperty("slot_index", in.slotIndex());
            inObj.addProperty("kind", sanitizeSingleLine(in.kind(), 32));
            if (in.tagId() != null && !in.tagId().isEmpty()) {
                inObj.addProperty("tag_id", sanitizeSingleLine(in.tagId(), 96));
            }
            inObj.addProperty("count", in.count());
            if (in.isFluidOrChemical() || in.exactAmount() != in.count()) {
                inObj.addProperty("exact_amount", in.exactAmount());
                inObj.addProperty("unit", sanitizeSingleLine(in.unit(), 16));
            }
            if (!RecipeIngredientSpec.ROLE_CONSUMABLE.equals(in.ingredientRole())) {
                inObj.addProperty("ingredient_role", sanitizeSingleLine(in.ingredientRole(), 24));
            }
            if (in.perTickUsage()) {
                inObj.addProperty("per_tick_usage", true);
            }
            inObj.addProperty("custom_or_unsupported", in.customOrUnsupported());
            if (!in.unsupportedReason().isEmpty()) {
                inObj.addProperty("unsupported_reason", sanitizeSingleLine(in.unsupportedReason(), 96));
            }
            if (!in.alternatives().isEmpty()) {
                JsonArray alts = new JsonArray();
                int altCap = Math.min(in.alternatives().size(), compact ? 2 : 6);
                for (int j = 0; j < altCap; j++) {
                    IngredientAlternative alt = in.alternatives().get(j);
                    JsonObject altObj = new JsonObject();
                    altObj.addProperty("item_id", sanitizeSingleLine(alt.itemId(), 100));
                    if (!alt.displayName().isEmpty()) {
                        altObj.addProperty("display_name", sanitizeSingleLine(alt.displayName(), 80));
                    }
                    if (!alt.requiredComponents().isEmpty()) {
                        altObj.addProperty(
                                "required_components",
                                sanitizeSingleLine(alt.requiredComponents().toString(), 120));
                    }
                    alts.add(altObj);
                }
                inObj.add("alternatives", alts);
            }
            inputs.add(inObj);
        }
        obj.add("inputs", inputs);

        JsonArray outputs = new JsonArray();
        int outCap = Math.min(recipe.outputs().size(), 4);
        for (int i = 0; i < outCap; i++) {
            RecipeOutputSpec outSpec = recipe.outputs().get(i);
            JsonObject outObj = new JsonObject();
            outObj.addProperty("item_id", sanitizeSingleLine(outSpec.itemId(), 100));
            if (!outSpec.displayName().isEmpty()) {
                outObj.addProperty("display_name", sanitizeSingleLine(outSpec.displayName(), 80));
            }
            outObj.addProperty("count", outSpec.count());
            outObj.addProperty("dynamic_or_empty", outSpec.dynamicOrEmpty());
            if (!RecipeOutputSpec.RESOURCE_ITEM.equals(outSpec.resourceKind())) {
                outObj.addProperty("resource_kind", sanitizeSingleLine(outSpec.resourceKind(), 24));
            }
            if (outSpec.isFluidOrChemical() || outSpec.amount() != outSpec.count()) {
                outObj.addProperty("amount", outSpec.amount());
                outObj.addProperty("unit", sanitizeSingleLine(outSpec.unit(), 16));
            }
            if (!outSpec.dynamicOrEmpty() && !outSpec.isGuaranteed()) {
                outObj.addProperty("chance", outSpec.chance());
                outObj.addProperty("probability_kind", sanitizeSingleLine(outSpec.probabilityKind(), 24));
            }
            if (!outSpec.components().isEmpty()) {
                outObj.addProperty("components", sanitizeSingleLine(outSpec.components().toString(), 120));
            }
            outputs.add(outObj);
        }
        obj.add("outputs", outputs);
        return obj;
    }

    private static JsonObject serializeUsage(ItemUsageEntry usage) {
        JsonObject obj = new JsonObject();
        obj.addProperty("recipe_id", sanitizeSingleLine(usage.recipeId(), 120));
        obj.addProperty("recipe_type", sanitizeSingleLine(usage.recipeType(), 80));
        obj.addProperty("support_level", usage.supportLevel().name());
        obj.addProperty("role_in_recipe", sanitizeSingleLine(usage.roleInRecipe(), 32));
        addStringArrayIfNonEmpty(obj, "unsupported_mechanics", usage.unsupportedMechanics(), 4, 96);
        if (!usage.outputs().isEmpty()) {
            JsonArray outs = new JsonArray();
            int cap = Math.min(usage.outputs().size(), 3);
            for (int i = 0; i < cap; i++) {
                RecipeOutputSpec outSpec = usage.outputs().get(i);
                JsonObject outObj = new JsonObject();
                outObj.addProperty("item_id", sanitizeSingleLine(outSpec.itemId(), 100));
                if (!outSpec.displayName().isEmpty()) {
                    outObj.addProperty("display_name", sanitizeSingleLine(outSpec.displayName(), 80));
                }
                outObj.addProperty("count", outSpec.count());
                if (!RecipeOutputSpec.RESOURCE_ITEM.equals(outSpec.resourceKind())) {
                    outObj.addProperty("resource_kind", sanitizeSingleLine(outSpec.resourceKind(), 24));
                }
                if (outSpec.isFluidOrChemical() || outSpec.amount() != outSpec.count()) {
                    outObj.addProperty("amount", outSpec.amount());
                    outObj.addProperty("unit", sanitizeSingleLine(outSpec.unit(), 16));
                }
                if (!outSpec.dynamicOrEmpty() && !outSpec.isGuaranteed()) {
                    outObj.addProperty("chance", outSpec.chance());
                    outObj.addProperty("probability_kind", sanitizeSingleLine(outSpec.probabilityKind(), 24));
                }
                if (!outSpec.components().isEmpty()) {
                    outObj.addProperty("components", sanitizeSingleLine(outSpec.components().toString(), 96));
                }
                outs.add(outObj);
            }
            obj.add("outputs", outs);
        }
        return obj;
    }

    private static JsonObject serializeShortfall(MaterialShortfallEntry entry) {
        JsonObject obj = new JsonObject();
        obj.addProperty("recipe_id", sanitizeSingleLine(entry.recipeId(), 120));
        obj.addProperty("output_item_id", sanitizeSingleLine(entry.outputItemId(), 100));
        obj.addProperty("output_count", entry.outputCount());
        obj.addProperty("ingredient_label", sanitizeSingleLine(entry.ingredientLabel(), 80));
        obj.addProperty("required_item_or_tag", sanitizeSingleLine(entry.requiredItemOrTag(), 100));
        obj.addProperty("required_count", entry.requiredCount());
        addNullableInt(obj, "verified_carried_count", entry.verifiedCarriedCount());
        addNullableInt(obj, "verified_accessible_count", entry.verifiedAccessibleCount());
        addNullableInt(obj, "historical_observed_count", entry.historicalObservedCount());
        addNullableInt(obj, "missing_from_carried", entry.missingFromCarried());
        obj.addProperty("has_unknown_storage", entry.hasUnknownStorage());
        if (!entry.note().isEmpty()) {
            obj.addProperty("note", sanitizeSingleLine(entry.note(), 120));
        }
        return obj;
    }

    private static JsonObject serializeItemCount(AggregatedItemCount count) {
        JsonObject obj = new JsonObject();
        obj.addProperty("item_id", sanitizeSingleLine(count.itemId(), 120));
        if (!count.displayName().isEmpty()) {
            obj.addProperty("display_name", sanitizeSingleLine(count.displayName(), 80));
        }
        obj.addProperty("component_signature", sanitizeSingleLine(count.componentSignature(), 96));
        obj.addProperty("component_sensitive", count.componentSensitive());
        addNullableInt(obj, "verified_carried_count", count.verifiedCarriedCount());
        addNullableInt(obj, "verified_accessible_storage_count", count.verifiedAccessibleStorageCount());
        addNullableInt(obj, "historical_observed_storage_count", count.historicalObservedStorageCount());
        addNullableInt(obj, "verified_total_available_now", count.verifiedTotalAvailableNow());
        obj.addProperty("has_unknown_sources", count.hasUnknownSources());
        addStringArrayIfNonEmpty(obj, "unknown_reasons", count.unknownReasons(), 4, 96);
        if (count.latestObservedAtMs() != null) {
            obj.addProperty("latest_observed_at_ms", count.latestObservedAtMs());
        }
        return obj;
    }

    private static Set<String> collectAllowedContainerStackIds(KnowledgeEvidenceBundle bundle) {
        if (bundle == null || "CHEST_CONTENTS".equals(bundle.queryKind())) {
            return null;
        }
        String subject = bundle.resolvedSubjectId();
        if (subject != null && subject.startsWith("#")) {
            return null;
        }
        Set<String> allowed = new LinkedHashSet<>();
        if (subject != null && subject.contains(":")) {
            allowed.add(subject.trim().toLowerCase(Locale.ROOT));
        }
        for (AggregatedItemCount count : bundle.relevantItemCounts()) {
            if (count == null || count.itemId().isEmpty()) {
                continue;
            }
            if (count.itemId().startsWith("#")) {
                return null;
            }
            allowed.add(count.itemId().toLowerCase(Locale.ROOT));
        }
        for (MaterialShortfallEntry entry : bundle.shortfalls()) {
            if (entry == null) {
                continue;
            }
            if (entry.requiredItemOrTag().startsWith("#")) {
                return null;
            }
            if (entry.requiredItemOrTag().contains(":")) {
                allowed.add(entry.requiredItemOrTag().toLowerCase(Locale.ROOT));
            }
            if (entry.outputItemId().contains(":")) {
                allowed.add(entry.outputItemId().toLowerCase(Locale.ROOT));
            }
        }
        for (ItemIdentity item : bundle.matchedItems()) {
            if (item != null && !item.itemId().isEmpty()) {
                allowed.add(item.itemId().toLowerCase(Locale.ROOT));
            }
        }
        for (RecipeRecord recipe : bundle.recipes()) {
            if (recipe == null) {
                continue;
            }
            for (RecipeOutputSpec out : recipe.outputs()) {
                if (out != null && out.isItemOutput()) {
                    allowed.add(out.itemId().toLowerCase(Locale.ROOT));
                }
            }
            for (RecipeIngredientSpec in : recipe.inputs()) {
                if (in == null || in.isFluidOrChemical()) {
                    continue;
                }
                if (in.tagId() != null && !in.tagId().isBlank()) {
                    return null;
                }
                for (IngredientAlternative alt : in.alternatives()) {
                    if (alt != null && !alt.itemId().isEmpty()) {
                        allowed.add(alt.itemId().toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        return allowed.isEmpty() ? null : Set.copyOf(allowed);
    }

    private static JsonObject serializeContainer(
            ObservedContainerRecord container,
            boolean compact,
            Set<String> allowedStackIdsOrNull) {
        JsonObject obj = new JsonObject();
        ContainerIdentity id = container.identity();
        obj.addProperty("canonical_key", sanitizeSingleLine(id.canonicalKey(), 120));
        obj.addProperty("container_type", sanitizeSingleLine(id.containerType(), 64));
        if (!id.label().isEmpty()) {
            obj.addProperty("label", sanitizeSingleLine(id.label(), 80));
        }
        obj.addProperty("dimension", sanitizeSingleLine(id.dimension(), 64));
        obj.addProperty("x", id.x());
        obj.addProperty("y", id.y());
        obj.addProperty("z", id.z());
        obj.addProperty("double_container", id.doubleContainer());
        obj.addProperty("status", container.status().name());
        if (container.observedAtMs() != null) {
            obj.addProperty("observed_at_ms", container.observedAtMs());
        } else {
            obj.add("observed_at_ms", JsonNull.INSTANCE);
        }
        if (!container.unknownReason().isEmpty()) {
            obj.addProperty("unknown_reason", sanitizeSingleLine(container.unknownReason(), 120));
        }
        addStringArrayIfNonEmpty(obj, "unsupported_reasons", container.unsupportedReasons(), 4, 96);

        // Strictly never serialize stack contents for UNKNOWN containers (unopened loot, unloaded, etc.).
        if (!compact && container.status() != EvidenceStatus.UNKNOWN && !container.stacks().isEmpty()) {
            JsonArray stacks = new JsonArray();
            int emitted = 0;
            for (ItemStackData stack : container.stacks()) {
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                if (allowedStackIdsOrNull != null
                        && !allowedStackIdsOrNull.contains(stack.itemId().toLowerCase(Locale.ROOT))) {
                    continue;
                }
                if (emitted >= MAX_CONTAINER_STACKS_INCLUDED) {
                    break;
                }
                JsonObject stObj = new JsonObject();
                stObj.addProperty("item_id", sanitizeSingleLine(stack.itemId(), 100));
                if (!stack.displayName().isEmpty()) {
                    stObj.addProperty("display_name", sanitizeSingleLine(stack.displayName(), 80));
                }
                stObj.addProperty("count", stack.count());
                if (stack.isComponentSensitive()) {
                    stObj.addProperty("component_sensitive", true);
                    stObj.addProperty("component_signature", sanitizeSingleLine(stack.componentSignature(), 96));
                }
                addStringArrayIfNonEmpty(stObj, "enchantments", stack.enchantments(), 6, 80);
                stacks.add(stObj);
                emitted++;
            }
            if (!stacks.isEmpty()) {
                obj.add("stacks", stacks);
            }
        }
        return obj;
    }

    private static JsonArray serializePublicProgression(List<ProgressionEntry> entries) {
        JsonArray arr = new JsonArray();
        if (entries == null || entries.isEmpty()) {
            return arr;
        }
        for (ProgressionEntry entry : entries) {
            // Strict visibility boundary: never leak HIDDEN or UNKNOWN progression details.
            if (entry == null || entry.visibility() != VisibilityLevel.PUBLIC) {
                continue;
            }
            JsonObject obj = new JsonObject();
            obj.addProperty("entry_id", sanitizeSingleLine(entry.entryId(), 96));
            if (!entry.sourceMod().isEmpty()) {
                obj.addProperty("source_mod", sanitizeSingleLine(entry.sourceMod(), 48));
            }
            obj.addProperty("title", sanitizeSingleLine(entry.title(), 96));
            if (!entry.summary().isEmpty()) {
                obj.addProperty("summary", sanitizeSingleLine(entry.summary(), 180));
            }
            obj.addProperty("completed", entry.completed());
            addStringArrayIfNonEmpty(obj, "visible_rewards", entry.visibleRewards(), 6, 96);
            addStringArrayIfNonEmpty(obj, "visible_requirements", entry.visibleRequirements(), 6, 96);
            arr.add(obj);
            if (arr.size() >= KnowledgeEvidenceBundle.MAX_PUBLIC_PROGRESSION) {
                break;
            }
        }
        return arr;
    }

    private static void addNullableInt(JsonObject obj, String key, Integer value) {
        if (value == null) {
            obj.add(key, JsonNull.INSTANCE);
        } else {
            obj.addProperty(key, value);
        }
    }

    private static void addStringArrayIfNonEmpty(
            JsonObject obj, String key, List<String> values, int maxItems, int maxChars) {
        JsonArray arr = toSanitizedStringArray(values, maxItems, maxChars);
        if (!arr.isEmpty()) {
            obj.add(key, arr);
        }
    }

    private static JsonArray toSanitizedStringArray(List<String> values, int maxItems, int maxChars) {
        JsonArray arr = new JsonArray();
        if (values == null || values.isEmpty() || maxItems <= 0) {
            return arr;
        }
        for (String v : values) {
            if (arr.size() >= maxItems) {
                break;
            }
            String clean = sanitizeSingleLine(v, maxChars);
            if (!clean.isEmpty()) {
                arr.add(clean);
            }
        }
        return arr;
    }
}
