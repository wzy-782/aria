package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Immutable, privacy-safe local perception snapshot for any vanilla or modded item, block, or
 * entity without requiring per-mod adapters.
 *
 * <p>Deliberately omits private coordinates, player UUIDs, save paths, and raw arbitrary NBT dumps.
 */
public record PerceivedObjectSnapshot(
        PerceivedObjectKind objectKind,
        String registryId,
        String namespace,
        String displayName,
        String translationKey,
        ModOwnershipResolution ownership,
        List<String> tags,
        int stackCount,
        int durabilityDamage,
        int durabilityMax,
        List<String> tooltipSummaries,
        Map<String, String> blockStateProperties,
        String blockEntityTypeId,
        String interactionHint,
        Double health,
        Double maxHealth,
        String behaviorOrAggressionState,
        EvidenceStatus possessionStatus,
        Integer possessedTotalCount,
        List<String> unknownFields) {

    public static final String AGGRESSION_CURRENTLY_AGGRESSIVE = "CURRENTLY_AGGRESSIVE";
    public static final String AGGRESSION_ANGRY_NEUTRAL = "ANGRY_NEUTRAL";
    public static final String AGGRESSION_HOSTILE_TYPE_IDLE = "HOSTILE_TYPE_NOT_CURRENTLY_AGGRESSIVE";
    public static final String AGGRESSION_NEUTRAL_CALM = "NEUTRAL_CALM";
    public static final String AGGRESSION_PASSIVE = "PASSIVE";
    public static final String AGGRESSION_TAMED_OR_ALLY = "TAMED_OR_ALLY";
    public static final String AGGRESSION_UNKNOWN = "UNKNOWN";

    private static final int MAX_TAGS = 32;
    private static final int MAX_TOOLTIPS = 8;
    private static final int MAX_BLOCK_STATES = 16;
    private static final int MAX_UNKNOWN_FIELDS = 16;

    public PerceivedObjectSnapshot {
        objectKind = objectKind == null ? PerceivedObjectKind.UNKNOWN : objectKind;
        registryId = InstalledModMetadata.sanitizeToken(registryId, 160).toLowerCase(Locale.ROOT);
        String parsedNs = "";
        int colon = registryId.indexOf(':');
        if (colon > 0) {
            parsedNs = registryId.substring(0, colon);
        }
        namespace = (namespace == null || namespace.isBlank())
                ? parsedNs
                : InstalledModMetadata.sanitizeToken(namespace, 80).toLowerCase(Locale.ROOT);
        displayName = InstalledModMetadata.sanitizeInline(displayName, 160);
        translationKey = InstalledModMetadata.sanitizeToken(translationKey, 160);
        ownership = ownership == null ? ModOwnershipResolution.unknown("unattributed") : ownership;
        tags = normalizeTags(tags);
        stackCount = Math.max(0, Math.min(999, stackCount));
        durabilityDamage = Math.max(0, durabilityDamage);
        durabilityMax = Math.max(0, durabilityMax);
        tooltipSummaries = boundStrings(tooltipSummaries, MAX_TOOLTIPS, 160);
        blockStateProperties = sanitizeProperties(blockStateProperties);
        blockEntityTypeId = InstalledModMetadata.sanitizeToken(blockEntityTypeId, 160).toLowerCase(Locale.ROOT);
        interactionHint = InstalledModMetadata.sanitizeInline(interactionHint, 160);
        if (health != null && (!Double.isFinite(health) || health < 0.0d)) {
            health = null;
        }
        if (maxHealth != null && (!Double.isFinite(maxHealth) || maxHealth <= 0.0d)) {
            maxHealth = null;
        }
        behaviorOrAggressionState = InstalledModMetadata.sanitizeToken(behaviorOrAggressionState, 64);
        possessionStatus = possessionStatus == null ? EvidenceStatus.UNKNOWN : possessionStatus;
        if (possessedTotalCount != null && possessedTotalCount < 0) {
            possessedTotalCount = null;
        }
        unknownFields = boundStrings(unknownFields, MAX_UNKNOWN_FIELDS, 96);
    }

    public boolean isValidTarget() {
        return objectKind != PerceivedObjectKind.UNKNOWN
                && !registryId.isEmpty()
                && !"unknown".equals(registryId);
    }

    public PerceivedObjectSnapshot withPossession(EvidenceStatus status, Integer count) {
        return new PerceivedObjectSnapshot(
                objectKind,
                registryId,
                namespace,
                displayName,
                translationKey,
                ownership,
                tags,
                stackCount,
                durabilityDamage,
                durabilityMax,
                tooltipSummaries,
                blockStateProperties,
                blockEntityTypeId,
                interactionHint,
                health,
                maxHealth,
                behaviorOrAggressionState,
                status,
                count,
                unknownFields);
    }

    public static PerceivedObjectSnapshot unknown(String reason) {
        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.UNKNOWN,
                "",
                "",
                "",
                "",
                ModOwnershipResolution.unknown(reason),
                List.of(),
                0,
                0,
                0,
                List.of(),
                Map.of(),
                "",
                "",
                null,
                null,
                "",
                EvidenceStatus.UNKNOWN,
                null,
                reason == null || reason.isBlank() ? List.of() : List.of(reason));
    }

    private static List<String> normalizeTags(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String tag : raw) {
            if (out.size() >= MAX_TAGS) {
                break;
            }
            String norm = ItemIdentity.normalizeTagId(tag);
            if (!norm.isEmpty() && norm.length() <= 128) {
                out.add(norm);
            }
        }
        return List.copyOf(new ArrayList<>(out));
    }

    private static List<String> boundStrings(List<String> raw, int maxItems, int maxLen) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String s : raw) {
            if (out.size() >= maxItems) {
                break;
            }
            String clean = InstalledModMetadata.sanitizeInline(s, maxLen);
            if (!clean.isEmpty()) {
                out.add(clean);
            }
        }
        return List.copyOf(new ArrayList<>(out));
    }

    private static Map<String, String> sanitizeProperties(Map<String, String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : raw.entrySet()) {
            if (out.size() >= MAX_BLOCK_STATES) {
                break;
            }
            String key = InstalledModMetadata.sanitizeToken(entry.getKey(), 64);
            String val = InstalledModMetadata.sanitizeInline(entry.getValue(), 64);
            if (!key.isEmpty() && !val.isEmpty()) {
                out.put(key, val);
            }
        }
        return Collections.unmodifiableMap(out);
    }
}
