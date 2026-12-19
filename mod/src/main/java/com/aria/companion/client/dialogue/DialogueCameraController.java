package com.aria.companion.client.dialogue;

import com.aria.companion.game.AriaCompanionEntity;
import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.ViewportEvent;

/**
 * Reversible, client-only first-person camera framing for in-person companion dialogue.
 *
 * <p>Applies bounded yaw/pitch offsets solely to {@link ViewportEvent.ComputeCameraAngles} so the
 * companion sits in the unobstructed left viewport beside the right-docked dialogue panel. Never
 * mutates player rotation, client options, FOV, roll, ray-trace authority, or server state.
 */
@OnlyIn(Dist.CLIENT)
public final class DialogueCameraController {
    public static final double MIN_FRAMING_DISTANCE = 1.0;
    public static final double MAX_FRAMING_DISTANCE = 6.0;
    public static final double MIN_HORIZONTAL_DISTANCE = 0.75;
    public static final float MAX_LEFT_BIAS_DEG = 24.0F;
    public static final float MAX_YAW_DELTA_DEG = 26.0F;
    public static final float MAX_PITCH_DELTA_DEG = 10.0F;
    public static final float MAX_TARGET_YAW_OFFSET_DEG = 65.0F;
    public static final float MAX_TARGET_PITCH_OFFSET_DEG = 45.0F;
    public static final float MAX_BASE_PITCH_DEG = 70.0F;
    public static final int MIN_WORLD_VIEWPORT_WIDTH = 80;

    private static final double MIN_CLAMPED_FOV_DEG = 30.0;
    private static final double MAX_CLAMPED_FOV_DEG = 110.0;
    private static final double MAX_VALID_FOV_DEG = 179.0;
    private static final float MAX_FINAL_PITCH_DEG = 85.0F;
    private static final double TARGET_EYE_HEIGHT_FACTOR = 0.85;
    private static final double TARGET_BB_HEIGHT_FALLBACK_FACTOR = 0.75;

    @OnlyIn(Dist.CLIENT)
    public record SessionAnchor(
            UUID ownerUuid,
            UUID companionUuid,
            String characterId,
            String dimensionId,
            int screenWidth,
            int screenHeight) {
        public SessionAnchor {
            if (characterId != null && !characterId.isBlank()) {
                characterId = characterId.trim().toLowerCase(Locale.ROOT);
            }
        }
    }

    @OnlyIn(Dist.CLIENT)
    public record FramingAngles(boolean framed, float yaw, float pitch, float deltaYaw, float deltaPitch) {
        public static FramingAngles unchanged(float baseYaw, float basePitch) {
            return new FramingAngles(false, baseYaw, basePitch, 0.0F, 0.0F);
        }
    }

    @OnlyIn(Dist.CLIENT)
    public record FramingInput(
            boolean sessionActive,
            DialogueOpenOrigin origin,
            boolean screenMatches,
            boolean firstPerson,
            boolean cameraIsPlayer,
            boolean playerAlive,
            boolean playerSpectator,
            boolean playerPassenger,
            boolean playerSleeping,
            boolean companionPresent,
            boolean companionAlive,
            boolean companionBusyInCombat,
            boolean sameLevel,
            boolean sameDimension,
            boolean ownerMatches,
            boolean sameCompanionUuid,
            boolean sameCharacterId,
            boolean hasLineOfSight,
            double eyeX,
            double eyeY,
            double eyeZ,
            double targetX,
            double targetY,
            double targetZ,
            float baseYaw,
            float basePitch,
            double fovDegrees,
            int screenWidth,
            int screenHeight,
            int worldViewportWidth) {}

    private WeakReference<Object> activeScreen;
    private WeakReference<AriaCompanionEntity> activeTarget;
    private SessionAnchor activeAnchor;

    public DialogueCameraController() {}

    /**
     * Pure framing calculation returning bounded camera angles or an unchanged result whenever any
     * eligibility gate fails or any numeric input is non-finite.
     */
    public static FramingAngles computeFraming(FramingInput input) {
        if (input == null) {
            return FramingAngles.unchanged(0.0F, 0.0F);
        }
        float baseYaw = input.baseYaw();
        float basePitch = input.basePitch();
        if (!passesBooleanGates(input)) {
            return FramingAngles.unchanged(baseYaw, basePitch);
        }
        if (!Float.isFinite(baseYaw)
                || !Float.isFinite(basePitch)
                || !Double.isFinite(input.eyeX())
                || !Double.isFinite(input.eyeY())
                || !Double.isFinite(input.eyeZ())
                || !Double.isFinite(input.targetX())
                || !Double.isFinite(input.targetY())
                || !Double.isFinite(input.targetZ())
                || !Double.isFinite(input.fovDegrees())) {
            return FramingAngles.unchanged(baseYaw, basePitch);
        }
        if (input.fovDegrees() <= 0.0 || input.fovDegrees() >= MAX_VALID_FOV_DEG) {
            return FramingAngles.unchanged(baseYaw, basePitch);
        }
        if (input.screenWidth() <= 0
                || input.screenHeight() <= 0
                || input.worldViewportWidth() < MIN_WORLD_VIEWPORT_WIDTH
                || input.worldViewportWidth() >= input.screenWidth()) {
            return FramingAngles.unchanged(baseYaw, basePitch);
        }
        if (Math.abs(basePitch) > MAX_BASE_PITCH_DEG) {
            return FramingAngles.unchanged(baseYaw, basePitch);
        }

        double dx = input.targetX() - input.eyeX();
        double dy = input.targetY() - input.eyeY();
        double dz = input.targetZ() - input.eyeZ();
        double horizDist = Math.hypot(dx, dz);
        double dist = Math.hypot(horizDist, dy);
        if (!Double.isFinite(horizDist)
                || !Double.isFinite(dist)
                || dist < MIN_FRAMING_DISTANCE
                || dist > MAX_FRAMING_DISTANCE
                || horizDist < MIN_HORIZONTAL_DISTANCE) {
            return FramingAngles.unchanged(baseYaw, basePitch);
        }

        // In MC 1.21.1 Camera.setRotation, increasing yaw turns the camera right, shifting the
        // companion into the left viewport; negative pitch looks upward.
        double yawToTarget = Math.toDegrees(Math.atan2(-dx, dz));
        double pitchToTarget = -Math.toDegrees(Math.atan2(dy, horizDist));
        double targetYawOffset = Mth.wrapDegrees(yawToTarget - baseYaw);
        double targetPitchOffset = pitchToTarget - basePitch;
        if (!Double.isFinite(targetYawOffset)
                || !Double.isFinite(targetPitchOffset)
                || Math.abs(targetYawOffset) > MAX_TARGET_YAW_OFFSET_DEG
                || Math.abs(targetPitchOffset) > MAX_TARGET_PITCH_OFFSET_DEG) {
            return FramingAngles.unchanged(baseYaw, basePitch);
        }

        double ndcX = (input.worldViewportWidth() / (double) input.screenWidth()) - 1.0;
        double clampedFov = Mth.clamp(input.fovDegrees(), MIN_CLAMPED_FOV_DEG, MAX_CLAMPED_FOV_DEG);
        double tanHalfH = Math.tan(Math.toRadians(clampedFov * 0.5))
                * (input.screenWidth() / (double) input.screenHeight());
        double leftBias = Mth.clamp(Math.toDegrees(Math.atan((-ndcX) * tanHalfH)), 0.0, MAX_LEFT_BIAS_DEG);
        double targetYaw = yawToTarget + leftBias;

        float deltaYaw = (float) Mth.clamp(
                Mth.wrapDegrees(targetYaw - baseYaw), -MAX_YAW_DELTA_DEG, MAX_YAW_DELTA_DEG);
        float deltaPitch = (float) Mth.clamp(
                pitchToTarget - basePitch, -MAX_PITCH_DELTA_DEG, MAX_PITCH_DELTA_DEG);
        float finalYaw = baseYaw + deltaYaw;
        float unclampedPitch = basePitch + deltaPitch;
        float finalPitch = Mth.clamp(unclampedPitch, -MAX_FINAL_PITCH_DEG, MAX_FINAL_PITCH_DEG);
        if (finalPitch != unclampedPitch) {
            deltaPitch = finalPitch - basePitch;
        }
        if (deltaYaw == 0.0F) {
            deltaYaw = 0.0F;
        }
        if (deltaPitch == 0.0F) {
            deltaPitch = 0.0F;
        }
        if (!Float.isFinite(finalYaw)
                || !Float.isFinite(finalPitch)
                || !Float.isFinite(deltaYaw)
                || !Float.isFinite(deltaPitch)) {
            return FramingAngles.unchanged(baseYaw, basePitch);
        }
        return new FramingAngles(true, finalYaw, finalPitch, deltaYaw, deltaPitch);
    }

    public void beginSession(Object screenToken, SessionAnchor anchor) {
        clear();
        if (screenToken == null
                || anchor == null
                || anchor.ownerUuid() == null
                || anchor.companionUuid() == null
                || anchor.characterId() == null
                || anchor.characterId().isBlank()
                || anchor.dimensionId() == null
                || anchor.dimensionId().isBlank()
                || anchor.screenWidth() <= 0
                || anchor.screenHeight() <= 0) {
            return;
        }
        this.activeScreen = new WeakReference<>(screenToken);
        this.activeAnchor = anchor;
    }

    public void beginInPersonIfEligible(Minecraft mc, AriaDialogueScreen screen, AriaCompanionEntity target) {
        clear();
        if (mc == null || !mc.isSameThread() || screen == null || target == null) {
            return;
        }
        if (screen.getOpenOrigin() != DialogueOpenOrigin.IN_PERSON || mc.screen != screen) {
            return;
        }
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null || mc.options == null) {
            return;
        }
        CameraType cameraType = mc.options.getCameraType();
        Camera mainCamera = mc.gameRenderer != null ? mc.gameRenderer.getMainCamera() : null;
        boolean firstPerson = cameraType != null
                && cameraType.isFirstPerson()
                && (mainCamera == null || !mainCamera.isDetached());
        boolean cameraIsPlayer = mc.getCameraEntity() == player;
        boolean playerAlive = player.isAlive() && !player.isRemoved();
        boolean playerSpectator = player.isSpectator();
        boolean playerPassenger = player.isPassenger();
        boolean playerSleeping = player.isSleeping();
        boolean companionAlive = target.isAlive() && !target.isRemoved();
        boolean companionBusy = target.isBusyInCombat();
        boolean sameLevel = target.level() == level;
        UUID ownerUuid = player.getUUID();
        UUID companionUuid = target.getUUID();
        String dimensionId = dimensionIdOf(level);
        if (!firstPerson
                || !cameraIsPlayer
                || !playerAlive
                || playerSpectator
                || playerPassenger
                || playerSleeping
                || !companionAlive
                || companionBusy
                || !sameLevel
                || ownerUuid == null
                || companionUuid == null
                || dimensionId == null) {
            return;
        }
        Double fovDegrees = readFovDegrees(mc);
        if (fovDegrees == null) {
            return;
        }
        Vec3 eyePos = player.getEyePosition(1.0F);
        Vec3 targetPos = computeTargetPosition(target, 1.0F);
        if (!isFinite(eyePos) || !isFinite(targetPos)) {
            return;
        }
        double distance = eyePos.distanceTo(targetPos);
        if (!CompanionClientSync.isEligibleInteractionTarget(
                true,
                true,
                false,
                true,
                false,
                true,
                target.getOwnerUuid(),
                ownerUuid,
                distance,
                player.entityInteractionRange())) {
            return;
        }
        boolean hasLineOfSight = hasVisualLineOfSight(level, player, eyePos, targetPos);
        FramingInput input = new FramingInput(
                true,
                DialogueOpenOrigin.IN_PERSON,
                true,
                true,
                true,
                true,
                false,
                false,
                false,
                true,
                true,
                false,
                true,
                true,
                true,
                true,
                true,
                hasLineOfSight,
                eyePos.x,
                eyePos.y,
                eyePos.z,
                targetPos.x,
                targetPos.y,
                targetPos.z,
                player.getViewYRot(1.0F),
                player.getViewXRot(1.0F),
                fovDegrees,
                screen.width,
                screen.height,
                screen.getWorldViewportWidth());
        if (!computeFraming(input).framed()) {
            return;
        }
        String characterId = CompanionHudSnapshot.normalizeCharacterId(target.getCharacterId());
        beginSession(screen, new SessionAnchor(
                ownerUuid, companionUuid, characterId, dimensionId, screen.width, screen.height));
        if (this.activeAnchor != null) {
            this.activeTarget = new WeakReference<>(target);
        }
    }

    public void clear() {
        this.activeScreen = null;
        this.activeTarget = null;
        this.activeAnchor = null;
    }

    public boolean isActive() {
        if (this.activeAnchor == null || this.activeScreen == null) {
            return false;
        }
        if (this.activeScreen.get() == null) {
            clear();
            return false;
        }
        return true;
    }

    public SessionAnchor getActiveAnchor() {
        return isActive() ? this.activeAnchor : null;
    }

    public void onScreenClosed(Object screenToken) {
        if (!isActive()) {
            return;
        }
        if (this.activeScreen.get() == screenToken) {
            clear();
        }
    }

    public void onScreenResized(Object screenToken, int newWidth, int newHeight) {
        if (!isActive() || this.activeScreen.get() != screenToken) {
            return;
        }
        if (newWidth != this.activeAnchor.screenWidth() || newHeight != this.activeAnchor.screenHeight()) {
            clear();
        }
    }

    public void onSettingsOpened(Object screenToken) {
        if (!isActive()) {
            return;
        }
        if (screenToken == null || this.activeScreen.get() == screenToken) {
            clear();
        }
    }

    public void onRequestCancelled() {
        clear();
    }

    public void validateState(
            Object currentScreen,
            boolean playerAlive,
            UUID currentOwnerUuid,
            String currentDimensionId,
            CompanionHudSnapshot snapshot) {
        if (!isActive()) {
            return;
        }
        Object expectedScreen = this.activeScreen.get();
        SessionAnchor anchor = this.activeAnchor;
        if (currentScreen == null
                || currentScreen != expectedScreen
                || !playerAlive
                || currentOwnerUuid == null
                || !anchor.ownerUuid().equals(currentOwnerUuid)
                || currentDimensionId == null
                || !anchor.dimensionId().equals(currentDimensionId)
                || snapshot == null
                || !snapshot.present()
                || snapshot.entityUuid() == null
                || !anchor.companionUuid().equals(snapshot.entityUuid())
                || !anchor.characterId().equals(snapshot.characterId())) {
            clear();
        }
    }

    public void onComputeCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        if (event == null || !isActive()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || !mc.isSameThread()) {
            return;
        }
        Object expectedScreen = this.activeScreen.get();
        SessionAnchor anchor = this.activeAnchor;
        if (!(mc.screen instanceof AriaDialogueScreen screen)
                || mc.screen != expectedScreen
                || screen.getOpenOrigin() != DialogueOpenOrigin.IN_PERSON
                || screen.width != anchor.screenWidth()
                || screen.height != anchor.screenHeight()) {
            clear();
            return;
        }
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null || !player.isAlive() || player.isRemoved()) {
            clear();
            return;
        }
        UUID currentOwnerUuid = player.getUUID();
        String currentDimensionId = dimensionIdOf(level);
        if (currentOwnerUuid == null
                || !anchor.ownerUuid().equals(currentOwnerUuid)
                || currentDimensionId == null
                || !anchor.dimensionId().equals(currentDimensionId)) {
            clear();
            return;
        }
        AriaCompanionEntity target = resolveAnchoredCompanion(level, anchor.companionUuid());
        if (target == null
                || !target.isAlive()
                || target.isRemoved()
                || target.level() != level
                || !anchor.companionUuid().equals(target.getUUID())
                || !CompanionClientSync.isOwnedBy(target.getOwnerUuid(), currentOwnerUuid)) {
            clear();
            return;
        }
        String targetCharacterId = CompanionHudSnapshot.normalizeCharacterId(target.getCharacterId());
        if (!anchor.characterId().equals(targetCharacterId)) {
            clear();
            return;
        }

        // Transient gates leave the session anchored and the event untouched.
        Camera camera = event.getCamera();
        if (camera == null || camera.isDetached() || mc.options == null) {
            return;
        }
        CameraType cameraType = mc.options.getCameraType();
        boolean firstPerson = cameraType != null && cameraType.isFirstPerson();
        boolean cameraIsPlayer = mc.getCameraEntity() == player
                && (camera.getEntity() == null || camera.getEntity() == player);
        double rawPartialTick = event.getPartialTick();
        if (!Double.isFinite(rawPartialTick)) {
            return;
        }
        float partialTick = (float) rawPartialTick;
        Double fovDegrees = readFovDegrees(mc);
        if (!Float.isFinite(partialTick) || fovDegrees == null) {
            return;
        }

        // Camera.setup fires ComputeCameraAngles before updating the camera's own position,
        // so always sample the player's interpolated eye position directly.
        Vec3 eyePos = player.getEyePosition(partialTick);
        Vec3 targetPos = computeTargetPosition(target, partialTick);
        if (!isFinite(eyePos) || !isFinite(targetPos)) {
            return;
        }

        boolean playerSpectator = player.isSpectator();
        boolean playerPassenger = player.isPassenger();
        boolean playerSleeping = player.isSleeping();
        boolean companionBusy = target.isBusyInCombat();
        double maxDistSqr = MAX_FRAMING_DISTANCE * MAX_FRAMING_DISTANCE;
        boolean canClip = firstPerson
                && cameraIsPlayer
                && !playerSpectator
                && !playerPassenger
                && !playerSleeping
                && !companionBusy
                && eyePos.distanceToSqr(targetPos) <= maxDistSqr;
        boolean hasLineOfSight = canClip && hasVisualLineOfSight(level, player, eyePos, targetPos);

        FramingInput input = new FramingInput(
                true,
                screen.getOpenOrigin(),
                true,
                firstPerson,
                cameraIsPlayer,
                true,
                playerSpectator,
                playerPassenger,
                playerSleeping,
                true,
                true,
                companionBusy,
                true,
                true,
                true,
                true,
                true,
                hasLineOfSight,
                eyePos.x,
                eyePos.y,
                eyePos.z,
                targetPos.x,
                targetPos.y,
                targetPos.z,
                event.getYaw(),
                event.getPitch(),
                fovDegrees,
                screen.width,
                screen.height,
                screen.getWorldViewportWidth());
        FramingAngles angles = computeFraming(input);
        if (angles.framed()) {
            event.setYaw(angles.yaw());
            event.setPitch(angles.pitch());
        }
    }

    static double targetHeightOffset(AriaCompanionEntity target) {
        float eyeHeight = target.getEyeHeight();
        if (Float.isFinite(eyeHeight) && eyeHeight > 0.0F) {
            return eyeHeight * TARGET_EYE_HEIGHT_FACTOR;
        }
        float bbHeight = target.getBbHeight();
        if (Float.isFinite(bbHeight) && bbHeight > 0.0F) {
            return bbHeight * TARGET_BB_HEIGHT_FALLBACK_FACTOR;
        }
        return 0.0;
    }

    private static Vec3 computeTargetPosition(AriaCompanionEntity target, float partialTick) {
        Vec3 base = target.getPosition(partialTick);
        return base.add(0.0, targetHeightOffset(target), 0.0);
    }

    private static boolean hasVisualLineOfSight(
            ClientLevel level, LocalPlayer player, Vec3 eyePos, Vec3 targetPos) {
        BlockHitResult hit = level.clip(new ClipContext(
                eyePos, targetPos, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player));
        return hit != null && hit.getType() == HitResult.Type.MISS;
    }

    private static Double readFovDegrees(Minecraft mc) {
        OptionInstance<Integer> fovOption = mc.options.fov();
        if (fovOption == null) {
            return null;
        }
        Integer value = fovOption.get();
        return value != null ? value.doubleValue() : null;
    }

    private static String dimensionIdOf(ClientLevel level) {
        if (level == null || level.dimension() == null || level.dimension().location() == null) {
            return null;
        }
        return level.dimension().location().toString();
    }

    private static boolean isFinite(Vec3 vec) {
        return vec != null && Double.isFinite(vec.x) && Double.isFinite(vec.y) && Double.isFinite(vec.z);
    }

    private static boolean passesBooleanGates(FramingInput input) {
        return input.sessionActive()
                && input.origin() == DialogueOpenOrigin.IN_PERSON
                && input.screenMatches()
                && input.firstPerson()
                && input.cameraIsPlayer()
                && input.playerAlive()
                && !input.playerSpectator()
                && !input.playerPassenger()
                && !input.playerSleeping()
                && input.companionPresent()
                && input.companionAlive()
                && !input.companionBusyInCombat()
                && input.sameLevel()
                && input.sameDimension()
                && input.ownerMatches()
                && input.sameCompanionUuid()
                && input.sameCharacterId()
                && input.hasLineOfSight();
    }

    private AriaCompanionEntity resolveAnchoredCompanion(ClientLevel level, UUID companionUuid) {
        if (this.activeTarget != null) {
            AriaCompanionEntity cached = this.activeTarget.get();
            if (cached != null
                    && !cached.isRemoved()
                    && cached.level() == level
                    && companionUuid.equals(cached.getUUID())
                    && level.getEntity(cached.getId()) == cached) {
                return cached;
            }
            this.activeTarget = null;
        }
        Iterable<Entity> entities = level.entitiesForRendering();
        if (entities == null) {
            return null;
        }
        for (Entity entity : entities) {
            if (entity instanceof AriaCompanionEntity companion
                    && !companion.isRemoved()
                    && companion.level() == level
                    && companionUuid.equals(companion.getUUID())) {
                this.activeTarget = new WeakReference<>(companion);
                return companion;
            }
        }
        return null;
    }
}
