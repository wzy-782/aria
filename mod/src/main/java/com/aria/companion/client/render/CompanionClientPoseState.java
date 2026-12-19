package com.aria.companion.client.render;

import com.aria.companion.game.AriaCompanionEntity;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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

    /** Backward age-in-ticks jump strictly exceeding this threshold triggers a pose-memory rewind reset. */
    public static final float REWIND_THRESHOLD_TICKS = 2.0F;

    /** Smooth ease-out duration (in ticks) when an active gesture is cleared early to {@code "none"}. */
    public static final float GESTURE_FADE_OUT_TICKS = 5.0F;

    private static final int MIN_GESTURE_DURATION_TICKS = 4;
    private static final int MAX_GESTURE_DURATION_TICKS = 200;

    private static final Map<UUID, EntityPoseMemory> ENTITY_MEMORIES =
            new LinkedHashMap<>(MAX_TRACKED_ENTITIES + 1, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<UUID, EntityPoseMemory> eldest) {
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
     * Returns the existing {@link EntityPoseMemory} for {@code entityUuid} or creates a new bounded
     * entry (evicting the least-recently-used entry if the cap of {@link #MAX_TRACKED_ENTITIES} is
     * exceeded).
     */
    public static EntityPoseMemory getOrCreate(UUID entityUuid) {
        Objects.requireNonNull(entityUuid, "entityUuid");
        synchronized (ENTITY_MEMORIES) {
            return ENTITY_MEMORIES.computeIfAbsent(entityUuid, EntityPoseMemory::new);
        }
    }

    /** Returns the tracked {@link EntityPoseMemory} for {@code entityUuid}, or {@code null} if absent. */
    public static EntityPoseMemory getIfPresent(UUID entityUuid) {
        if (entityUuid == null) {
            return null;
        }
        synchronized (ENTITY_MEMORIES) {
            return ENTITY_MEMORIES.get(entityUuid);
        }
    }

    /** Removes any tracked pose memory for {@code entityUuid}. */
    public static void remove(UUID entityUuid) {
        if (entityUuid == null) {
            return;
        }
        synchronized (ENTITY_MEMORIES) {
            ENTITY_MEMORIES.remove(entityUuid);
        }
    }

    /** Clears all tracked per-entity pose memories and resets the client thinking indicator. */
    public static void clear() {
        clientThinking = false;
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

    /** Derives a deterministic 32-bit blink/phase seed from an entity UUID (null-safe). */
    public static int deriveBlinkSeed(UUID entityUuid) {
        long msb = entityUuid == null ? 0L : entityUuid.getMostSignificantBits();
        long lsb = entityUuid == null ? 0L : entityUuid.getLeastSignificantBits();
        long h = (msb * 0x9E3779B97F4A7C15L) ^ (lsb * 0xBF58476D1CE4E5B9L) ^ 0x94D049BB133111EBL;
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        h = h ^ (h >>> 31);
        return (int) (h ^ (h >>> 32));
    }

    /** Package-private sampled gesture state (active or fading out) for a single frame. */
    @OnlyIn(Dist.CLIENT)
    record GestureSample(String gestureId, float progress, float weight) {
        static final GestureSample NONE = new GestureSample(AriaCompanionEntity.GESTURE_NONE, -1.0F, 0.0F);
    }

    /**
     * Per-entity client pose memory tracking smoothed head yaw/pitch, smoothed idle-scan weight,
     * active/fading gesture nonce &amp; start tick, and deterministic blink seed.
     */
    @OnlyIn(Dist.CLIENT)
    public static final class EntityPoseMemory {
        private final UUID entityUuid;
        private final int blinkSeed;

        private boolean headInitialized;
        private float smoothedHeadYawDeg;
        private float smoothedHeadPitchDeg;
        private float lastAgeInTicks = Float.NaN;

        private boolean idleScanInitialized;
        private float smoothedIdleScanWeight;

        private String activeGestureId = AriaCompanionEntity.GESTURE_NONE;
        private int lastGestureNonce = 0;
        private float gestureStartAgeTicks = Float.NaN;
        private int gestureDurationTicks = 0;
        private String suppressedRewindGestureId = null;

        private boolean fadingOut;
        private float fadeOutStartAgeTicks = Float.NaN;
        private float fadeOutStartWeight = 0.0F;
        private float fadeOutProgress = 0.0F;

        public EntityPoseMemory(UUID entityUuid) {
            this.entityUuid = Objects.requireNonNull(entityUuid, "entityUuid");
            this.blinkSeed = deriveBlinkSeed(entityUuid);
        }

        public UUID entityUuid() {
            return this.entityUuid;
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

        public float lastAgeInTicks() {
            return this.lastAgeInTicks;
        }

        public float smoothedIdleScanWeight() {
            return this.smoothedIdleScanWeight;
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

        public boolean isGestureFadingOut() {
            return this.fadingOut;
        }

        /**
         * Advances frame time and computes a non-negative delta in ticks while handling duplicate
         * render passes ({@code dt == 0}), small backward dips up to
         * {@link #REWIND_THRESHOLD_TICKS} ({@code dt == 0}, retaining the high-water
         * {@code lastAgeInTicks}), and larger time rewinds/world reloads ({@code dt == -1},
         * resetting head/idle-scan smoothing and clearing active/fading gesture state).
         */
        float advanceFrameAndComputeDt(float safeAgeInTicks) {
            if (!Float.isFinite(this.lastAgeInTicks)) {
                this.lastAgeInTicks = safeAgeInTicks;
                return -1.0F; // First frame sentinel
            }
            if (safeAgeInTicks < this.lastAgeInTicks - REWIND_THRESHOLD_TICKS) {
                // Significant rewind (world reload or test reset): reset smoothing and clear gesture.
                // Remember a still-reported (gestureId, lastGestureNonce) so a stale/expired gesture
                // does not immediately re-anchor on the rewound frame; seeing "none", a different
                // gestureId, or a different nonce clears this suppression.
                this.lastAgeInTicks = safeAgeInTicks;
                this.headInitialized = false;
                this.idleScanInitialized = false;
                this.smoothedIdleScanWeight = 0.0F;
                if (!this.fadingOut && !AriaCompanionEntity.GESTURE_NONE.equals(this.activeGestureId)) {
                    this.suppressedRewindGestureId = this.activeGestureId;
                }
                clearGestureState();
                return -1.0F;
            }
            if (safeAgeInTicks < this.lastAgeInTicks) {
                this.lastAgeInTicks = Math.max(this.lastAgeInTicks, safeAgeInTicks);
                return 0.0F;
            }
            float dt = safeAgeInTicks - this.lastAgeInTicks;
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
         * Updates smoothed idle-scan weight in {@code [0, 1]} using exponential damping.
         * Initializes directly to {@code targetWeight} on the first frame or after a rewind so
         * freshly suppressed evaluations start immediately at {@code 0}.
         */
        float updateSmoothedIdleScanWeight(float targetWeight, float dtTicks, float responseRate) {
            float clampedTarget = Mth.clamp(CompanionProceduralAnimator.sanitizeFinite(targetWeight), 0.0F, 1.0F);
            if (!this.idleScanInitialized || dtTicks < 0.0F) {
                this.smoothedIdleScanWeight = clampedTarget;
                this.idleScanInitialized = true;
                return this.smoothedIdleScanWeight;
            }
            float safeRate = Math.max(0.0F, CompanionProceduralAnimator.sanitizeFinite(responseRate));
            if (dtTicks <= 0.0F || safeRate <= 0.0F) {
                return this.smoothedIdleScanWeight;
            }
            float alpha = 1.0F - (float) Math.exp(-Math.min(dtTicks, 40.0F) * safeRate);
            float next = this.smoothedIdleScanWeight
                    + (clampedTarget - this.smoothedIdleScanWeight) * Mth.clamp(alpha, 0.0F, 1.0F);
            if (clampedTarget == 0.0F && next < 1.0e-4F) {
                next = 0.0F;
            }
            this.smoothedIdleScanWeight = Mth.clamp(next, 0.0F, 1.0F);
            return this.smoothedIdleScanWeight;
        }

        /**
         * Synchronizes gesture state against the entity's latest gesture id, trigger nonce, and
         * duration, smoothly easing out over {@link #GESTURE_FADE_OUT_TICKS} when cleared early to
         * {@code "none"} while mid-play.
         */
        GestureSample updateAndSampleGesture(
                String rawGestureId, int gestureNonce, int rawDurationTicks, float safeAgeInTicks) {
            String normalized = AriaCompanionEntity.normalizeGestureId(rawGestureId);
            if (AriaCompanionEntity.GESTURE_NONE.equals(normalized) || rawDurationTicks <= 0) {
                this.lastGestureNonce = gestureNonce;
                this.suppressedRewindGestureId = null;
                return sampleOrStartFadeOut(safeAgeInTicks);
            }

            if (this.suppressedRewindGestureId != null) {
                if (normalized.equals(this.suppressedRewindGestureId) && gestureNonce == this.lastGestureNonce) {
                    return GestureSample.NONE;
                }
                this.suppressedRewindGestureId = null;
            }

            int clampedDuration = Mth.clamp(rawDurationTicks, MIN_GESTURE_DURATION_TICKS, MAX_GESTURE_DURATION_TICKS);
            boolean nonceChanged = gestureNonce != this.lastGestureNonce;
            boolean gestureStartedFresh = this.fadingOut
                    || !normalized.equals(this.activeGestureId)
                    || !Float.isFinite(this.gestureStartAgeTicks);

            if (nonceChanged || gestureStartedFresh) {
                clearFadeOutState();
                this.activeGestureId = normalized;
                this.lastGestureNonce = gestureNonce;
                this.gestureDurationTicks = clampedDuration;
                this.gestureStartAgeTicks = safeAgeInTicks;
            } else if (this.gestureDurationTicks <= 0) {
                this.gestureDurationTicks = clampedDuration;
            }

            float progress = computeActiveProgress(safeAgeInTicks);
            if (progress < 0.0F || progress >= 1.0F) {
                return GestureSample.NONE;
            }
            float weight = CompanionProceduralAnimator.gestureEnvelope(
                    progress,
                    CompanionProceduralAnimator.GESTURE_EASE_IN_FRACTION,
                    CompanionProceduralAnimator.GESTURE_EASE_OUT_FRACTION);
            return new GestureSample(this.activeGestureId, progress, weight);
        }

        private GestureSample sampleOrStartFadeOut(float safeAgeInTicks) {
            if (!this.fadingOut) {
                if (AriaCompanionEntity.GESTURE_NONE.equals(this.activeGestureId)
                        || !Float.isFinite(this.gestureStartAgeTicks)
                        || this.gestureDurationTicks <= 0) {
                    clearGestureState();
                    return GestureSample.NONE;
                }
                float progress = computeActiveProgress(safeAgeInTicks);
                if (progress < 0.0F || progress >= 1.0F) {
                    clearGestureState();
                    return GestureSample.NONE;
                }
                float currentWeight = CompanionProceduralAnimator.gestureEnvelope(
                        progress,
                        CompanionProceduralAnimator.GESTURE_EASE_IN_FRACTION,
                        CompanionProceduralAnimator.GESTURE_EASE_OUT_FRACTION);
                if (currentWeight <= 0.0F) {
                    clearGestureState();
                    return GestureSample.NONE;
                }
                this.fadingOut = true;
                this.fadeOutStartAgeTicks = safeAgeInTicks;
                this.fadeOutStartWeight = currentWeight;
                this.fadeOutProgress = progress;
                return new GestureSample(this.activeGestureId, this.fadeOutProgress, currentWeight);
            }

            float fadeElapsed = safeAgeInTicks - this.fadeOutStartAgeTicks;
            if (!Float.isFinite(fadeElapsed) || fadeElapsed >= GESTURE_FADE_OUT_TICKS) {
                clearGestureState();
                return GestureSample.NONE;
            }
            if (fadeElapsed < 0.0F) {
                fadeElapsed = 0.0F;
            }
            float fadeFactor = 1.0F - CompanionProceduralAnimator.smoothstep(0.0F, GESTURE_FADE_OUT_TICKS, fadeElapsed);
            float weight = this.fadeOutStartWeight * fadeFactor;
            if (weight <= 0.0F) {
                clearGestureState();
                return GestureSample.NONE;
            }
            return new GestureSample(this.activeGestureId, this.fadeOutProgress, weight);
        }

        private float computeActiveProgress(float safeAgeInTicks) {
            float elapsed = safeAgeInTicks - this.gestureStartAgeTicks;
            if (!Float.isFinite(elapsed)) {
                return 1.0F;
            }
            if (elapsed < 0.0F) {
                elapsed = 0.0F;
            }
            float progress = elapsed / (float) this.gestureDurationTicks;
            return Float.isFinite(progress) ? progress : 1.0F;
        }

        private void clearGestureState() {
            this.activeGestureId = AriaCompanionEntity.GESTURE_NONE;
            this.gestureDurationTicks = 0;
            this.gestureStartAgeTicks = Float.NaN;
            clearFadeOutState();
        }

        private void clearFadeOutState() {
            this.fadingOut = false;
            this.fadeOutStartAgeTicks = Float.NaN;
            this.fadeOutStartWeight = 0.0F;
            this.fadeOutProgress = 0.0F;
        }
    }
}
