package com.aria.companion.client.dialogue;

import com.aria.companion.client.render.CompanionClientPoseState;
import com.aria.companion.game.ActiveCompanionRegistry;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaCompanionMode;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import java.lang.ref.WeakReference;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/**
 * Client-only companion lookup, HUD snapshot capture, owner-scoped thinking-pose scoping, and
 * world/logout lifecycle cleanup.
 */
@OnlyIn(Dist.CLIENT)
public final class CompanionClientSync {
    private static final double INTERACTION_RANGE_MARGIN = 1.0;

    private final Consumer<Boolean> thinkingSink;
    private final Runnable poseClearSink;

    private boolean thinkingActive;
    private String thinkingRequestId;
    private UUID thinkingCompanionUuid;
    private String thinkingCharacterId;
    private String suppressedRequestId;

    private boolean hadLevel;
    private WeakReference<Object> lastLevelRef;
    private String lastDimensionId;
    private String lastRegistryCharacterId;

    public CompanionClientSync() {
        this(CompanionClientPoseState::setClientThinking, CompanionClientPoseState::clear);
    }

    CompanionClientSync(Consumer<Boolean> thinkingSink, Runnable poseClearSink) {
        this.thinkingSink = Objects.requireNonNull(thinkingSink, "thinkingSink");
        this.poseClearSink = Objects.requireNonNull(poseClearSink, "poseClearSink");
    }

    public static boolean isOwnedBy(Optional<UUID> ownerUuid, UUID localPlayerUuid) {
        return ownerUuid != null
                && localPlayerUuid != null
                && ownerUuid.isPresent()
                && localPlayerUuid.equals(ownerUuid.get());
    }

    public static boolean isEligibleInteractionTarget(
            boolean sameThread,
            boolean playerAlive,
            boolean playerSpectator,
            boolean targetAlive,
            boolean targetBusyInCombat,
            boolean sameLevel,
            Optional<UUID> targetOwnerUuid,
            UUID localPlayerUuid,
            double distance,
            double interactionRange) {
        if (!sameThread
                || !playerAlive
                || playerSpectator
                || !targetAlive
                || targetBusyInCombat
                || !sameLevel
                || !isOwnedBy(targetOwnerUuid, localPlayerUuid)) {
            return false;
        }
        if (!Double.isFinite(distance) || !Double.isFinite(interactionRange) || interactionRange <= 0.0) {
            return false;
        }
        double maxDistance = Math.min(
                DialogueCameraController.MAX_FRAMING_DISTANCE,
                interactionRange + INTERACTION_RANGE_MARGIN);
        return distance >= DialogueCameraController.MIN_FRAMING_DISTANCE && distance <= maxDistance;
    }

    public static AriaCompanionEntity resolveInteractedOwnedCompanion(Minecraft mc) {
        if (mc == null || !mc.isSameThread() || mc.player == null || mc.level == null) {
            return null;
        }
        if (!(mc.hitResult instanceof EntityHitResult entityHit)
                || !(entityHit.getEntity() instanceof AriaCompanionEntity companion)) {
            return null;
        }
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        Vec3 eyePos = player.getEyePosition();
        Vec3 targetPos = companion.position().add(0.0, DialogueCameraController.targetHeightOffset(companion), 0.0);
        double distance = eyePos.distanceTo(targetPos);
        boolean eligible = isEligibleInteractionTarget(
                true,
                player.isAlive() && !player.isRemoved(),
                player.isSpectator(),
                companion.isAlive() && !companion.isRemoved(),
                companion.isBusyInCombat(),
                companion.level() == level,
                companion.getOwnerUuid(),
                player.getUUID(),
                distance,
                player.entityInteractionRange());
        return eligible ? companion : null;
    }

    public static AriaCompanionEntity findOwnedCompanion(Minecraft mc) {
        if (mc == null || !mc.isSameThread() || mc.player == null || mc.level == null) {
            return null;
        }
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        UUID localPlayerUuid = player.getUUID();
        if (localPlayerUuid == null) {
            return null;
        }
        Iterable<Entity> entities = level.entitiesForRendering();
        if (entities == null) {
            return null;
        }
        AriaCompanionEntity best = null;
        double bestDistSqr = Double.POSITIVE_INFINITY;
        for (Entity entity : entities) {
            if (!(entity instanceof AriaCompanionEntity companion)) {
                continue;
            }
            if (companion.isRemoved() || !companion.isAlive() || companion.level() != level) {
                continue;
            }
            if (!isOwnedBy(companion.getOwnerUuid(), localPlayerUuid)) {
                continue;
            }
            double distSqr = player.distanceToSqr(companion);
            if (!Double.isFinite(distSqr)) {
                distSqr = Double.POSITIVE_INFINITY;
            }
            if (best == null
                    || distSqr < bestDistSqr
                    || (distSqr == bestDistSqr && compareUuid(companion.getUUID(), best.getUUID()) < 0)) {
                best = companion;
                bestDistSqr = distSqr;
            }
        }
        return best;
    }

    public static CompanionHudSnapshot snapshotFromEntity(AriaCompanionEntity entity) {
        if (entity == null) {
            return CompanionHudSnapshot.absentDefault();
        }
        PlanningCompanionId character = entity.getActiveCharacter();
        if (character == null) {
            character = PlanningCompanionId.ARIA;
        }
        String displayName = resolveDisplayName(entity, character);
        if (!entity.isAlive() || entity.isRemoved()) {
            return CompanionHudSnapshot.absent(character.id(), displayName);
        }
        AriaCompanionMode mode = entity.getCompanionMode();
        String modeId = mode != null ? mode.wireName() : null;
        return new CompanionHudSnapshot(
                true,
                entity.getUUID(),
                character.id(),
                displayName,
                entity.getHealth(),
                entity.getMaxHealth(),
                modeId,
                entity.getActiveMoodId(),
                entity.isBusyInCombat());
    }

    public static CompanionHudSnapshot captureSnapshot(Minecraft mc, SessionContext session) {
        AriaCompanionEntity companion = findOwnedCompanion(mc);
        if (companion != null) {
            return snapshotFromEntity(companion);
        }
        PlanningCompanionId fallback = ActiveCompanionRegistry.resolve(session);
        if (fallback == null) {
            fallback = PlanningCompanionId.ARIA;
        }
        return CompanionHudSnapshot.absent(fallback.id(), fallback.displayName());
    }

    void resetRegistryTracking() {
        this.lastRegistryCharacterId = null;
    }

    String resolveAuthoritativeCompanionId(
            CompanionHudSnapshot snapshot, SessionContext session, String currentActiveCompanionId) {
        String regId = session != null
                ? normalizeRegistryCharacterId(ActiveCompanionRegistry.resolve(session))
                : null;
        if (snapshot != null && snapshot.present()) {
            if (regId != null && (regId.equals(snapshot.characterId()) || this.lastRegistryCharacterId == null)) {
                this.lastRegistryCharacterId = regId;
            }
            return snapshot.characterId();
        }
        if (regId == null) {
            return null;
        }
        String prevReg = this.lastRegistryCharacterId;
        this.lastRegistryCharacterId = regId;
        if (prevReg != null && !prevReg.equals(regId)) {
            return regId;
        }
        if (!PlanningCompanionId.ARIA.id().equals(regId)) {
            return regId;
        }
        if (currentActiveCompanionId == null) {
            return regId;
        }
        return null;
    }

    String resolveAuthoritativeCompanionIdFromRegistry(
            SessionContext session, String currentActiveCompanionId) {
        return resolveAuthoritativeCompanionId(null, session, currentActiveCompanionId);
    }

    public void updateThinking(
            boolean explicitPending,
            String requestId,
            boolean playerAlive,
            CompanionHudSnapshot snapshot) {
        if (!explicitPending || requestId == null || requestId.isBlank()) {
            clearThinkingBinding();
            this.suppressedRequestId = null;
            this.thinkingSink.accept(false);
            return;
        }
        if (requestId.equals(this.suppressedRequestId)) {
            clearThinkingBinding();
            this.thinkingSink.accept(false);
            return;
        }

        boolean eligible = playerAlive
                && snapshot != null
                && snapshot.present()
                && snapshot.entityUuid() != null;

        if (requestId.equals(this.thinkingRequestId)) {
            if (!eligible
                    || !Objects.equals(this.thinkingCompanionUuid, snapshot.entityUuid())
                    || !Objects.equals(this.thinkingCharacterId, snapshot.characterId())) {
                this.suppressedRequestId = requestId;
                clearThinkingBinding();
                this.thinkingSink.accept(false);
                return;
            }
            this.thinkingActive = true;
            this.thinkingSink.accept(true);
            return;
        }

        // New request distinct from any previously suppressed request.
        this.suppressedRequestId = null;
        if (!eligible) {
            clearThinkingBinding();
            this.thinkingSink.accept(false);
            return;
        }
        this.thinkingRequestId = requestId;
        this.thinkingCompanionUuid = snapshot.entityUuid();
        this.thinkingCharacterId = snapshot.characterId();
        this.thinkingActive = true;
        this.thinkingSink.accept(true);
    }

    public boolean isThinkingActive() {
        return this.thinkingActive;
    }

    public UUID getThinkingCompanionUuid() {
        return this.thinkingCompanionUuid;
    }

    public void beforeRenderCompanion(
            UUID entityUuid, Optional<UUID> ownerUuid, UUID localPlayerUuid, boolean canceled) {
        if (canceled) {
            return;
        }
        boolean isTarget = this.thinkingActive
                && this.thinkingCompanionUuid != null
                && this.thinkingCompanionUuid.equals(entityUuid)
                && isOwnedBy(ownerUuid, localPlayerUuid);
        this.thinkingSink.accept(isTarget);
    }

    public void afterRenderCompanion() {
        this.thinkingSink.accept(this.thinkingActive);
    }

    public void onRenderLivingPre(RenderLivingEvent.Pre<?, ?> event) {
        if (event == null || !(event.getEntity() instanceof AriaCompanionEntity companion)) {
            return;
        }
        if (event.isCanceled()) {
            beforeRenderCompanion(companion.getUUID(), companion.getOwnerUuid(), null, true);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        UUID localPlayerUuid = (mc != null && mc.player != null) ? mc.player.getUUID() : null;
        beforeRenderCompanion(companion.getUUID(), companion.getOwnerUuid(), localPlayerUuid, false);
    }

    public void onRenderLivingPost(RenderLivingEvent.Post<?, ?> event) {
        if (event == null || !(event.getEntity() instanceof AriaCompanionEntity)) {
            return;
        }
        afterRenderCompanion();
    }

    /**
     * Tracks client level identity and dimension transitions. Returns {@code true} when an
     * already-observed level was unloaded or replaced (including a dimension change).
     */
    public boolean observeWorld(Object levelIdentity, String dimensionId) {
        if (levelIdentity == null) {
            if (!this.hadLevel) {
                return false;
            }
            onClientWorldUnload();
            return true;
        }
        if (!this.hadLevel) {
            recordLevel(levelIdentity, dimensionId);
            return false;
        }
        Object previousLevel = this.lastLevelRef != null ? this.lastLevelRef.get() : null;
        if (previousLevel == levelIdentity && Objects.equals(this.lastDimensionId, dimensionId)) {
            return false;
        }
        onClientWorldUnload();
        recordLevel(levelIdentity, dimensionId);
        return true;
    }

    public void onClientWorldUnload() {
        if (this.thinkingRequestId != null) {
            this.suppressedRequestId = this.thinkingRequestId;
        }
        clearThinkingBinding();
        clearLevelTracking();
        this.thinkingSink.accept(false);
        this.poseClearSink.run();
    }

    public void onClientLogout() {
        clearThinkingBinding();
        this.suppressedRequestId = null;
        clearLevelTracking();
        resetRegistryTracking();
        this.thinkingSink.accept(false);
        this.poseClearSink.run();
    }

    public void onPlayerClone(String oldDimensionId, String newDimensionId, boolean oldPlayerDead) {
        boolean dimensionChanged = !Objects.equals(oldDimensionId, newDimensionId);
        if (dimensionChanged || oldPlayerDead) {
            onClientWorldUnload();
        }
    }

    public void onLevelUnloadEvent(LevelEvent.Unload event, DialogueCameraController cameraController) {
        if (event == null || event.getLevel() == null || !event.getLevel().isClientSide()) {
            return;
        }
        if (cameraController != null) {
            cameraController.clear();
        }
        onClientWorldUnload();
    }

    private void clearThinkingBinding() {
        this.thinkingActive = false;
        this.thinkingRequestId = null;
        this.thinkingCompanionUuid = null;
        this.thinkingCharacterId = null;
    }

    private void recordLevel(Object levelIdentity, String dimensionId) {
        this.hadLevel = true;
        this.lastLevelRef = new WeakReference<>(levelIdentity);
        this.lastDimensionId = dimensionId;
    }

    private void clearLevelTracking() {
        this.hadLevel = false;
        this.lastLevelRef = null;
        this.lastDimensionId = null;
    }

    private static String normalizeRegistryCharacterId(PlanningCompanionId character) {
        if (character == null || character.id() == null || character.id().isBlank()) {
            return null;
        }
        return CompanionHudSnapshot.normalizeCharacterId(character.id());
    }

    private static String resolveDisplayName(AriaCompanionEntity entity, PlanningCompanionId character) {
        Component customName = entity.getCustomName();
        if (customName != null) {
            String sanitized = OverheadBubbleState.sanitizeSingleLine(customName.getString());
            if (!sanitized.isBlank()) {
                return sanitized;
            }
        }
        return character.displayName();
    }

    private static int compareUuid(UUID left, UUID right) {
        if (left == right) {
            return 0;
        }
        if (left == null) {
            return 1;
        }
        if (right == null) {
            return -1;
        }
        return left.compareTo(right);
    }
}
