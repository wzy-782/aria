package com.aria.companion.game;

import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Reconciles a client-captured {@link PinnedCrosshairTarget} on the server thread against live
 * loaded chunks without ever force-loading chunks, leaking excluded entities, or swapping pinned
 * subject A for a newer crosshair object B.
 */
public final class PinnedTargetReconciler {
    public static final long MAX_PIN_AGE_MS = 180_000L;
    public static final double MAX_PIN_DISTANCE_BLOCKS = CompanionPresencePolicy.MAX_PRESENCE_DISTANCE_BLOCKS;
    public static final double MAX_PIN_DISTANCE_SQR = CompanionPresencePolicy.MAX_PRESENCE_DISTANCE_SQR;

    private static final double ENTITY_PIN_SEARCH_RADIUS_BLOCKS = 12.0D;
    private static final Pattern VALID_REGISTRY_ID_PATTERN =
            Pattern.compile("^[a-z0-9_.-]+:[a-z0-9/._-]+$");
    private static final Pattern HINT_DIM_PATTERN =
            Pattern.compile("(?i)(?:^|[\\s;|,(])(?:dim|dimension)\\s*[:=]\\s*([a-z0-9_.-]+(?::[a-z0-9/._-]+)?)");

    private static final String PAST_HINT_SUFFIX = "past_observation; realtime_state_unknown";
    private static final List<String> UNVERIFIED_ENTITY_UNKNOWN_FIELDS = List.of(
            "pinned_target_unverified_now",
            "past_observation",
            "realtime_state_unknown");
    private static final List<String> UNVERIFIED_BLOCK_UNLOADED_UNKNOWN_FIELDS = List.of(
            "pinned_target_unverified_now",
            "past_observation",
            "realtime_state_unknown",
            "chunk_unloaded");
    private static final List<String> UNVERIFIED_BLOCK_CHANGED_UNKNOWN_FIELDS = List.of(
            "pinned_target_changed_or_removed",
            "pinned_target_unverified_now",
            "past_observation",
            "realtime_state_unknown");

    public record ReconciledPinnedTarget(
            PinnedCrosshairTarget wirePin,
            PerceivedObjectSnapshot perceptionSnapshot,
            String targetKind,
            String targetId,
            String targetDisplayName,
            Integer targetBlockX,
            Integer targetBlockY,
            Integer targetBlockZ,
            boolean verifiedLive) {}

    private PinnedTargetReconciler() {}

    public static Optional<ReconciledPinnedTarget> reconcile(
            ServerPlayer player,
            MinecraftServer server,
            PinnedCrosshairTarget rawPin,
            ModpackKnowledgePort knowledgePort,
            GenericObjectPerceptionCapture.OwnershipLookup ownershipLookup,
            long nowMs,
            long lastDimensionChangeMs) {
        if (player == null || player.isRemoved()) {
            return Optional.empty();
        }
        Level level = player.level();
        if (level == null) {
            return Optional.empty();
        }
        MinecraftServer effectiveServer = server != null ? server : level.getServer();
        if (effectiveServer != null && !effectiveServer.isSameThread()) {
            throw new IllegalStateException(
                    "PinnedTargetReconciler.reconcile must run on the server thread");
        }
        if (rawPin == null || !rawPin.isValid()) {
            return Optional.empty();
        }
        PerceivedObjectKind kind = rawPin.kind();
        if (kind != PerceivedObjectKind.ENTITY && kind != PerceivedObjectKind.BLOCK) {
            return Optional.empty();
        }

        String regId = normalizeRegistryId(rawPin.registryId());
        if (regId.isEmpty() || !isValidRegistryId(regId) || "minecraft:air".equals(regId)) {
            return Optional.empty();
        }
        if (TargetEntityExclusion.isExcludedEntityId(regId, true)) {
            return Optional.empty();
        }

        long capturedAtMs = rawPin.capturedAtMs();
        if (capturedAtMs > 0L && nowMs > capturedAtMs && (nowMs - capturedAtMs) > MAX_PIN_AGE_MS) {
            return Optional.empty();
        }
        if (lastDimensionChangeMs > 0L && capturedAtMs > 0L && capturedAtMs <= lastDimensionChangeMs) {
            return Optional.empty();
        }

        String currentDim = resolveDimensionId(level);
        if (hasDifferentDimensionHint(rawPin.summaryHint(), currentDim)) {
            return Optional.empty();
        }

        if (rawPin.distanceBlocks() > MAX_PIN_DISTANCE_BLOCKS) {
            return Optional.empty();
        }
        if (rawPin.hasPos()) {
            BlockPos pinPos = BlockPos.containing(rawPin.posX(), rawPin.posY(), rawPin.posZ());
            if (!level.isInWorldBounds(pinPos)) {
                return Optional.empty();
            }
            double distSqrToPlayer = player.distanceToSqr(rawPin.posX(), rawPin.posY(), rawPin.posZ());
            if (!Double.isFinite(distSqrToPlayer) || distSqrToPlayer > MAX_PIN_DISTANCE_SQR) {
                return Optional.empty();
            }
        } else if (kind == PerceivedObjectKind.BLOCK) {
            return Optional.empty();
        }

        GenericObjectPerceptionCapture.OwnershipLookup effectiveLookup =
                resolveEffectiveLookup(ownershipLookup, knowledgePort);

        if (kind == PerceivedObjectKind.ENTITY) {
            return Optional.of(reconcileEntityPin(player, level, rawPin, regId, effectiveLookup));
        }
        return Optional.of(reconcileBlockPin(player, level, rawPin, regId, effectiveLookup));
    }

    private static ReconciledPinnedTarget reconcileEntityPin(
            ServerPlayer player,
            Level level,
            PinnedCrosshairTarget rawPin,
            String regId,
            GenericObjectPerceptionCapture.OwnershipLookup effectiveLookup) {
        Entity matched = findLoadedMatchingEntity(player, level, rawPin, regId);
        if (matched != null) {
            PerceivedObjectSnapshot liveSnap =
                    GenericObjectPerceptionCapture.captureTargetedEntity(matched, effectiveLookup);
            if (liveSnap != null && liveSnap.isValidTarget() && regId.equals(liveSnap.registryId())) {
                String displayName = resolveCanonicalDisplayName(
                        PerceivedObjectKind.ENTITY, liveSnap.displayName(), rawPin.displayName(), regId);
                String modId = resolveModId(liveSnap.ownership(), liveSnap.namespace(), rawPin.modId(), regId);
                double dist = Math.sqrt(Math.max(0.0D, player.distanceToSqr(matched)));
                PinnedCrosshairTarget updatedWire = new PinnedCrosshairTarget(
                        PerceivedObjectKind.ENTITY,
                        regId,
                        displayName,
                        modId,
                        matched.getX(),
                        matched.getY(),
                        matched.getZ(),
                        true,
                        dist,
                        rawPin.capturedAtMs(),
                        rawPin.summaryHint());
                return new ReconciledPinnedTarget(
                        updatedWire,
                        liveSnap,
                        "entity",
                        regId,
                        displayName,
                        null,
                        null,
                        null,
                        true);
            }
        }

        String namespace = namespaceOf(regId);
        String displayName = resolveCanonicalDisplayName(
                PerceivedObjectKind.ENTITY, "", rawPin.displayName(), regId);
        ModOwnershipResolution ownership = GenericObjectPerceptionCapture.resolveOwnershipSafe(
                effectiveLookup, regId, "");
        String modId = resolveModId(ownership, namespace, rawPin.modId(), regId);
        PerceivedObjectSnapshot pastSnap = new PerceivedObjectSnapshot(
                PerceivedObjectKind.ENTITY,
                regId,
                namespace,
                displayName,
                "",
                ownership,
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
                PerceivedObjectSnapshot.AGGRESSION_UNKNOWN,
                EvidenceStatus.UNKNOWN,
                null,
                UNVERIFIED_ENTITY_UNKNOWN_FIELDS);
        PinnedCrosshairTarget pastWire = new PinnedCrosshairTarget(
                PerceivedObjectKind.ENTITY,
                regId,
                displayName,
                modId,
                rawPin.posX(),
                rawPin.posY(),
                rawPin.posZ(),
                rawPin.hasPos(),
                rawPin.distanceBlocks(),
                rawPin.capturedAtMs(),
                appendPastObservationHint(rawPin.summaryHint()));
        return new ReconciledPinnedTarget(
                pastWire,
                pastSnap,
                "entity",
                regId,
                displayName,
                null,
                null,
                null,
                false);
    }

    private static Entity findLoadedMatchingEntity(
            ServerPlayer player, Level level, PinnedCrosshairTarget rawPin, String regId) {
        Vec3 anchor;
        AABB searchBox;
        if (rawPin.hasPos()) {
            BlockPos pinBlockPos = BlockPos.containing(rawPin.posX(), rawPin.posY(), rawPin.posZ());
            if (!level.isLoaded(pinBlockPos)) {
                return null;
            }
            anchor = new Vec3(rawPin.posX(), rawPin.posY(), rawPin.posZ());
            searchBox = new AABB(anchor, anchor).inflate(ENTITY_PIN_SEARCH_RADIUS_BLOCKS);
        } else {
            anchor = player.position();
            searchBox = player.getBoundingBox().inflate(MAX_PIN_DISTANCE_BLOCKS);
        }

        List<Entity> candidates = level.getEntities(
                player,
                searchBox,
                candidate -> candidate != null
                        && candidate != player
                        && candidate.isAlive()
                        && !candidate.isRemoved()
                        && !candidate.isSpectator()
                        && !TargetEntityExclusion.isExcludedEntity(candidate));
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }

        Entity nearest = null;
        double nearestAnchorDistSqr = Double.POSITIVE_INFINITY;
        for (Entity candidate : candidates) {
            if (candidate.level() != level) {
                continue;
            }
            BlockPos candPos = candidate.blockPosition();
            if (candPos == null || !level.isInWorldBounds(candPos) || !level.isLoaded(candPos)) {
                continue;
            }
            if (player.distanceToSqr(candidate) > MAX_PIN_DISTANCE_SQR) {
                continue;
            }
            ResourceLocation typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(candidate.getType());
            if (typeKey == null || !regId.equals(typeKey.toString().toLowerCase(Locale.ROOT))) {
                continue;
            }
            double anchorDistSqr = candidate.position().distanceToSqr(anchor);
            if (anchorDistSqr < nearestAnchorDistSqr) {
                nearestAnchorDistSqr = anchorDistSqr;
                nearest = candidate;
            }
        }
        return nearest;
    }

    private static ReconciledPinnedTarget reconcileBlockPin(
            ServerPlayer player,
            Level level,
            PinnedCrosshairTarget rawPin,
            String regId,
            GenericObjectPerceptionCapture.OwnershipLookup effectiveLookup) {
        BlockPos pos = BlockPos.containing(rawPin.posX(), rawPin.posY(), rawPin.posZ());
        if (!level.isLoaded(pos)) {
            return buildUnverifiedBlockResult(
                    rawPin, regId, pos, effectiveLookup, UNVERIFIED_BLOCK_UNLOADED_UNKNOWN_FIELDS);
        }

        BlockState state = level.getBlockState(pos);
        ResourceLocation currentKey = state == null ? null : BuiltInRegistries.BLOCK.getKey(state.getBlock());
        String currentBlockId = currentKey == null ? "" : currentKey.toString().toLowerCase(Locale.ROOT);
        if (state == null || state.isAir() || !regId.equals(currentBlockId)) {
            return buildUnverifiedBlockResult(
                    rawPin, regId, pos, effectiveLookup, UNVERIFIED_BLOCK_CHANGED_UNKNOWN_FIELDS);
        }

        PerceivedObjectSnapshot liveSnap =
                GenericObjectPerceptionCapture.captureTargetedBlock(level, pos, effectiveLookup);
        if (liveSnap == null || !liveSnap.isValidTarget() || !regId.equals(liveSnap.registryId())) {
            return buildUnverifiedBlockResult(
                    rawPin, regId, pos, effectiveLookup, UNVERIFIED_BLOCK_CHANGED_UNKNOWN_FIELDS);
        }

        String displayName = resolveCanonicalDisplayName(
                PerceivedObjectKind.BLOCK, liveSnap.displayName(), rawPin.displayName(), regId);
        String modId = resolveModId(liveSnap.ownership(), liveSnap.namespace(), rawPin.modId(), regId);
        double dist = Math.sqrt(Math.max(
                0.0D,
                player.distanceToSqr(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D)));
        PinnedCrosshairTarget updatedWire = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK,
                regId,
                displayName,
                modId,
                rawPin.posX(),
                rawPin.posY(),
                rawPin.posZ(),
                true,
                dist,
                rawPin.capturedAtMs(),
                rawPin.summaryHint());
        return new ReconciledPinnedTarget(
                updatedWire,
                liveSnap,
                "block",
                regId,
                displayName,
                pos.getX(),
                pos.getY(),
                pos.getZ(),
                true);
    }

    private static ReconciledPinnedTarget buildUnverifiedBlockResult(
            PinnedCrosshairTarget rawPin,
            String regId,
            BlockPos pos,
            GenericObjectPerceptionCapture.OwnershipLookup effectiveLookup,
            List<String> unknownFields) {
        String namespace = namespaceOf(regId);
        String displayName = resolveCanonicalDisplayName(
                PerceivedObjectKind.BLOCK, "", rawPin.displayName(), regId);
        ModOwnershipResolution ownership = GenericObjectPerceptionCapture.resolveOwnershipSafe(
                effectiveLookup, regId, "");
        String modId = resolveModId(ownership, namespace, rawPin.modId(), regId);
        PerceivedObjectSnapshot pastSnap = new PerceivedObjectSnapshot(
                PerceivedObjectKind.BLOCK,
                regId,
                namespace,
                displayName,
                "",
                ownership,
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
                unknownFields);
        PinnedCrosshairTarget pastWire = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK,
                regId,
                displayName,
                modId,
                rawPin.posX(),
                rawPin.posY(),
                rawPin.posZ(),
                true,
                rawPin.distanceBlocks(),
                rawPin.capturedAtMs(),
                appendPastObservationHint(rawPin.summaryHint()));
        return new ReconciledPinnedTarget(
                pastWire,
                pastSnap,
                "block",
                regId,
                displayName,
                pos.getX(),
                pos.getY(),
                pos.getZ(),
                false);
    }

    private static GenericObjectPerceptionCapture.OwnershipLookup resolveEffectiveLookup(
            GenericObjectPerceptionCapture.OwnershipLookup explicitLookup,
            ModpackKnowledgePort knowledgePort) {
        if (explicitLookup != null) {
            return explicitLookup;
        }
        return SnapshotCapture.resolveTurnOwnershipLookup(knowledgePort);
    }

    private static String normalizeRegistryId(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return InstalledModMetadata.sanitizeToken(raw, 160).toLowerCase(Locale.ROOT);
    }

    private static boolean isValidRegistryId(String regId) {
        if (!VALID_REGISTRY_ID_PATTERN.matcher(regId).matches()) {
            return false;
        }
        return ResourceLocation.tryParse(regId) != null;
    }

    private static String resolveDimensionId(Level level) {
        try {
            return level.dimension() == null
                    ? ""
                    : level.dimension().location().toString().toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static boolean hasDifferentDimensionHint(String summaryHint, String currentDim) {
        if (summaryHint == null || summaryHint.isBlank() || currentDim == null || currentDim.isBlank()) {
            return false;
        }
        Matcher matcher = HINT_DIM_PATTERN.matcher(summaryHint);
        while (matcher.find()) {
            String rawDim = matcher.group(1);
            if (rawDim == null || rawDim.isBlank()) {
                continue;
            }
            String normalizedHintDim = rawDim.trim().toLowerCase(Locale.ROOT);
            if (!normalizedHintDim.contains(":")) {
                normalizedHintDim = "minecraft:" + normalizedHintDim;
            }
            if (!normalizedHintDim.equals(currentDim)) {
                return true;
            }
        }
        return false;
    }

    private static String appendPastObservationHint(String existing) {
        String cleanExisting = existing == null ? "" : InstalledModMetadata.sanitizeInline(existing, 180);
        if (cleanExisting.contains("past_observation") && cleanExisting.contains("realtime_state_unknown")) {
            return cleanExisting;
        }
        if (cleanExisting.isEmpty()) {
            return PAST_HINT_SUFFIX;
        }
        int maxPrefixLen = 180 - 2 - PAST_HINT_SUFFIX.length();
        String prefix = cleanExisting.length() <= maxPrefixLen
                ? cleanExisting
                : cleanExisting.substring(0, maxPrefixLen).trim();
        while (prefix.endsWith(";") || prefix.endsWith(",")) {
            prefix = prefix.substring(0, prefix.length() - 1).trim();
        }
        return prefix.isEmpty() ? PAST_HINT_SUFFIX : prefix + "; " + PAST_HINT_SUFFIX;
    }

    private static String resolveCanonicalDisplayName(
            PerceivedObjectKind kind, String liveName, String pinName, String regId) {
        if (liveName != null && !liveName.isBlank()) {
            return SnapshotCapture.sanitizeUntrustedInline(liveName, 120);
        }
        String registryName = lookupRegistryDisplayName(kind, regId);
        if (!registryName.isEmpty()) {
            return registryName;
        }
        if (pinName != null && !pinName.isBlank()) {
            return SnapshotCapture.sanitizeUntrustedInline(pinName, 120);
        }
        return regId;
    }

    private static String lookupRegistryDisplayName(PerceivedObjectKind kind, String regId) {
        if (regId == null || regId.isBlank()) {
            return "";
        }
        ResourceLocation rl = ResourceLocation.tryParse(regId);
        if (rl == null) {
            return "";
        }
        try {
            if (kind == PerceivedObjectKind.ENTITY) {
                if (!BuiltInRegistries.ENTITY_TYPE.containsKey(rl)) {
                    return "";
                }
                return BuiltInRegistries.ENTITY_TYPE.getOptional(rl)
                        .filter(type -> {
                            ResourceLocation resolvedKey = BuiltInRegistries.ENTITY_TYPE.getKey(type);
                            return resolvedKey != null
                                    && regId.equals(resolvedKey.toString().toLowerCase(Locale.ROOT));
                        })
                        .map(type -> SnapshotCapture.sanitizeUntrustedInline(type.getDescription().getString(), 120))
                        .orElse("");
            }
            if (kind == PerceivedObjectKind.BLOCK) {
                if (!BuiltInRegistries.BLOCK.containsKey(rl)) {
                    return "";
                }
                return BuiltInRegistries.BLOCK.getOptional(rl)
                        .filter(block -> {
                            ResourceLocation resolvedKey = BuiltInRegistries.BLOCK.getKey(block);
                            return resolvedKey != null
                                    && !"minecraft:air".equals(resolvedKey.toString().toLowerCase(Locale.ROOT))
                                    && regId.equals(resolvedKey.toString().toLowerCase(Locale.ROOT));
                        })
                        .map(block -> SnapshotCapture.sanitizeUntrustedInline(block.getName().getString(), 120))
                        .orElse("");
            }
        } catch (Throwable ignored) {
            // Safe fallback when registries are unbootstrapped in isolated unit tests.
        }
        return "";
    }

    private static String resolveModId(
            ModOwnershipResolution ownership, String namespace, String pinModId, String regId) {
        if (ownership != null && ownership.modId() != null && !ownership.modId().isBlank()) {
            return ownership.modId();
        }
        if (namespace != null && !namespace.isBlank()) {
            return namespace;
        }
        if (pinModId != null && !pinModId.isBlank()) {
            return pinModId;
        }
        return namespaceOf(regId);
    }

    private static String namespaceOf(String regId) {
        int colon = regId.indexOf(':');
        return colon > 0 ? regId.substring(0, colon) : "";
    }
}
