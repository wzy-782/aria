package com.aria.companion.client.render;

import com.aria.companion.game.AriaCompanionEntity;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * Client-only bounded per-entity animation memory and thinking-indicator hook for procedural
 * companion animations.
 *
 * <p>Holds no OpenGL state and never calls {@code Minecraft.getInstance()}, so it can be exercised
 * directly in headless JUnit tests.
 */
@OnlyIn(Dist.CLIENT)
public final class CompanionClientPoseState {

    /** Maximum number of companion entity pose memories retained simultaneously (LRU eviction). */
    public static final int MAX_TRACKED_ENTITIES = 64;

    private static final int MIN_GESTURE_DURATION_TICKS = 4;
    private static final int MAX_GESTURE_DURATION_TICKS = 200;

    private static final Map<Integer, EntityPoseMemory> ENTITY_MEMORIES =
            new LinkedHashMap<>(MAX_TRACKED_ENTITIES + 1, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Integer, EntityPoseMemory> eldest) {
                    return size() > MAX_TRACKED_ENTITIES;
                }
            };

    private static volatile boolean clientThinking = false;

    private CompanionClientPoseState() {}

    /**
     * Sets the client-local thinking indicator (e.g. while waiting for a dialogue reply), driving a
     * subtle head-tilt listening/thinking posture.
     */
    public static void setClientThinking(boolean thinking) {
        clientThinking = thinking;
    }

    /** Returns whether the client-local thinking indicator is currently active. */
    public static boolean isClientThinking() {
        return clientThinking;
    }

    /**
     * Returns the existing {@link EntityPoseMemory} for {@code entityId} or creates a new bounded
     * entry (evicting the least-recently-used entry if the cap of {@link #MAX_TRACKED_ENTITIES} is
     * exceeded).
     */
    public static EntityPoseMemory getOrCreate(int entityId) {
        synchronized (ENTITY_MEMORIES) {
            return ENTITY_MEMORIES.computeIfAbsent(entityId, EntityPoseMemory::new);
        }
    }

    /** Returns the tracked {@link EntityPoseMemory} for {@code entityId}, or {@code null} if absent. */
    public static EntityPoseMemory getIfPresent(int entityId) {
        synchronized (ENTITY_MEMORIES) {
            return ENTITY_MEMORIES.get(entityId);
        }
    }

    /** Removes any tracked pose memory for {@code entityId}. */
    public static void remove(int entityId) {
        synchronized (ENTITY_MEMORIES) {
            ENTITY_MEMORIES.remove(entityId);
        }
    }

    /** Clears all tracked per-entity pose memories. */
    public static void clear() {
        synchronized (ENTITY_MEMORIES) {
            ENTITY_MEMORIES.clear();
        }
    }

    /** Returns the current number of tracked companion entities (always {@code <= 64}). */
    public static int trackedCount() {
        synchronized (ENTITY_MEMORIES) {
            return ENTITY_MEMORIES.size();
        }
    }

    /** Derives a deterministic 32-bit blink/phase seed from an entity id. */
    public static int deriveBlinkSeed(int entityId) {
        int x = entityId ^ 0x9E3779B9;
        x = (x ^ (x >>> 16)) * 0x85EBCA6B;
        x = (x ^ (x >>> 13)) * 0xC2B2AE35;
        return x ^ (x >>> 16);
    }

    /**
     * Per-entity client pose memory tracking smoothed head yaw/pitch, active gesture nonce/start
     * tick, and deterministic blink seed.
     */
    @OnlyIn(Dist.CLIENT)
    public static final class EntityPoseMemory {
        private final int entityId;
        private final int blinkSeed;

        private boolean headInitialized;
        private float smoothedHeadYawDeg;
        private float smoothedHeadPitchDeg;
        private float lastAgeInTicks = Float.NaN;

        private String activeGestureId = AriaCompanionEntity.GESTURE_NONE;
        private int lastGestureNonce = 0;
        private float gestureStartAgeTicks = Float.NaN;
        private int gestureDurationTicks = 0;

        public EntityPoseMemory(int entityId) {
            this.entityId = entityId;
            this.blinkSeed = deriveBlinkSeed(entityId);
        }

        public int entityId() {
            return this.entityId;
        }

        public int blinkSeed() {
            return this.blinkSeed;
        }

        public boolean isHeadInitialized() {
            return this.headInitialized;
        }

        public float smoothedHeadYawDeg() {
            return this.smoothedHeadYawDeg;
        }

        public float smoothedHeadPitchDeg() {
            return this.smoothedHeadPitchDeg;
        }

        public String activeGestureId() {
            return this.activeGestureId;
        }

        public int lastGestureNonce() {
            return this.lastGestureNonce;
        }

        public float gestureStartAgeTicks() {
            return this.gestureStartAgeTicks;
        }

        public int gestureDurationTicks() {
            return this.gestureDurationTicks;
        }

        /**
         * Advances frame time and computes a non-negative delta in ticks while handling duplicate
         * render passes ({@code dt == 0}) and time rewinds/world reloads cleanly.
         */
        float advanceFrameAndComputeDt(float safeAgeInTicks) {
            float dt;
            if (!Float.isFinite(this.lastAgeInTicks)) {
                dt = -1.0F; // First frame sentinel
            } else if (safeAgeInTicks < this.lastAgeInTicks - 0.5F) {
                // Significant rewind (world reload or test reset): re-anchor smoothly.
                dt = -1.0F;
                this.headInitialized = false;
                if (Float.isFinite(this.gestureStartAgeTicks)) {
                    this.gestureStartAgeTicks = safeAgeInTicks;
                }
            } else {
                dt = Math.max(0.0F, safeAgeInTicks - this.lastAgeInTicks);
            }
            this.lastAgeInTicks = safeAgeInTicks;
            return dt;
        }

        /** Updates smoothed head yaw/pitch using exponential partialTick-safe damping. */
        void updateSmoothedHead(
                float clampedTargetYawDeg,
                float clampedTargetPitchDeg,
                float dtTicks,
                float responseRate) {
            if (!this.headInitialized || dtTicks < 0.0F) {
                this.smoothedHeadYawDeg = clampedTargetYawDeg;
                this.smoothedHeadPitchDeg = clampedTargetPitchDeg;
                this.headInitialized = true;
                return;
            }
            this.smoothedHeadYawDeg = CompanionProceduralAnimator.smoothHeadAngleDeg(
                    this.smoothedHeadYawDeg, clampedTargetYawDeg, dtTicks, responseRate);
            this.smoothedHeadPitchDeg = CompanionProceduralAnimator.smoothHeadAngleDeg(
                    this.smoothedHeadPitchDeg, clampedTargetPitchDeg, dtTicks, responseRate);
        }

        /**
         * Synchronizes gesture state against the entity's latest gesture id, trigger nonce, and
         * duration, returning normalized gesture progress {@code [0, 1]} when active or {@code -1}
         * when idle/finished.
         */
        float updateAndSampleGestureProgress(
                String rawGestureId, int gestureNonce, int rawDurationTicks, float safeAgeInTicks) {
            String normalized = AriaCompanionEntity.normalizeGestureId(rawGestureId);
            if (AriaCompanionEntity.GESTURE_NONE.equals(normalized) || rawDurationTicks <= 0) {
                this.activeGestureId = AriaCompanionEntity.GESTURE_NONE;
                this.gestureDurationTicks = 0;
                this.gestureStartAgeTicks = Float.NaN;
                this.lastGestureNonce = gestureNonce;
                return -1.0F;
            }

            int clampedDuration = Mth.clamp(rawDurationTicks, MIN_GESTURE_DURATION_TICKS, MAX_GESTURE_DURATION_TICKS);
            boolean nonceChanged = gestureNonce != this.lastGestureNonce;
            boolean gestureStartedFresh = !normalized.equals(this.activeGestureId)
                    || !Float.isFinite(this.gestureStartAgeTicks);

            if (nonceChanged || gestureStartedFresh) {
                this.activeGestureId = normalized;
                this.lastGestureNonce = gestureNonce;
                this.gestureDurationTicks = clampedDuration;
                this.gestureStartAgeTicks = safeAgeInTicks;
            } else if (this.gestureDurationTicks <= 0) {
                this.gestureDurationTicks = clampedDuration;
            }

            float elapsed = safeAgeInTicks - this.gestureStartAgeTicks;
            if (!Float.isFinite(elapsed) || elapsed < 0.0F) {
                elapsed = 0.0F;
            }
            float progress = elapsed / (float) this.gestureDurationTicks;
            if (!Float.isFinite(progress) || progress >= 1.0F) {
                return -1.0F;
            }
            return progress;
        }
    }
}
