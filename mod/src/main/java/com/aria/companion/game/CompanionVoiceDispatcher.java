package com.aria.companion.game;

import com.aria.companion.protocol.PlanningCompanionId;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import java.util.function.LongSupplier;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.neoforge.registries.DeferredHolder;

/**
 * Server-side throttled dispatcher for companion semantic voice cues.
 * Enforces global, combat-category, and per-cue cooldowns, global/owner/silent-mode mutes,
 * and subtle pitch jitter within [{@link #MIN_VOICE_PITCH}, {@link #MAX_VOICE_PITCH}].
 */
public final class CompanionVoiceDispatcher {
    public static final long GLOBAL_COOLDOWN_MS = 3_500L;
    public static final long DEFAULT_PER_CUE_COOLDOWN_MS = 10_000L;
    public static final long COMBAT_CATEGORY_COOLDOWN_MS = 6_000L;
    public static final float VOICE_VOLUME = 0.85F;
    public static final float MIN_VOICE_PITCH = 0.97F;
    public static final float MAX_VOICE_PITCH = 1.03F;

    private static final int MAX_TRACKED_COMPANIONS = 256;
    private static final long STALE_ENTRY_PRUNE_MS = 60_000L;

    private static final CompanionVoiceDispatcher DEFAULT_INSTANCE = new CompanionVoiceDispatcher();

    private final LongSupplier clockMs;
    private final DoubleSupplier random01;
    private final Object lock = new Object();
    private final Map<UUID, CooldownState> cooldownsByCompanion = new HashMap<>();
    private final Set<UUID> mutedOwners = new HashSet<>();
    private boolean voiceCuesEnabled = true;
    private boolean muted = false;

    public record DispatchResult(
            boolean played,
            String reason,
            ResourceLocation soundLocation,
            float volume,
            float pitch) {}

    private static final class CooldownState {
        long lastGlobalPlayMs = Long.MIN_VALUE;
        long lastCombatPlayMs = Long.MIN_VALUE;
        final EnumMap<CompanionVoiceCue, Long> lastPerCuePlayMs = new EnumMap<>(CompanionVoiceCue.class);
    }

    public CompanionVoiceDispatcher() {
        this(System::currentTimeMillis, () -> ThreadLocalRandom.current().nextDouble());
    }

    public CompanionVoiceDispatcher(LongSupplier clockMs, DoubleSupplier random01) {
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        this.random01 = Objects.requireNonNull(random01, "random01");
    }

    public static CompanionVoiceDispatcher getDefault() {
        return DEFAULT_INSTANCE;
    }

    /**
     * Dispatches a semantic voice cue through the default thread-safe singleton.
     *
     * @return {@code true} if the cue passed all mute/cooldown checks and played on a {@link ServerLevel}.
     */
    public static boolean playCue(AriaCompanionEntity companion, CompanionVoiceCue cue) {
        return DEFAULT_INSTANCE.dispatchCue(companion, cue);
    }

    public void setVoiceCuesEnabled(boolean enabled) {
        synchronized (this.lock) {
            this.voiceCuesEnabled = enabled;
        }
    }

    public boolean isVoiceCuesEnabled() {
        synchronized (this.lock) {
            return this.voiceCuesEnabled;
        }
    }

    public void setMuted(boolean muted) {
        synchronized (this.lock) {
            this.muted = muted;
        }
    }

    public boolean isMuted() {
        synchronized (this.lock) {
            return this.muted;
        }
    }

    public void setOwnerMuted(UUID ownerId, boolean muted) {
        if (ownerId == null) {
            return;
        }
        synchronized (this.lock) {
            if (muted) {
                this.mutedOwners.add(ownerId);
            } else {
                this.mutedOwners.remove(ownerId);
            }
        }
    }

    public boolean isOwnerMuted(UUID ownerId) {
        if (ownerId == null) {
            return false;
        }
        synchronized (this.lock) {
            return this.mutedOwners.contains(ownerId);
        }
    }

    public void resetCooldowns() {
        synchronized (this.lock) {
            this.cooldownsByCompanion.clear();
        }
    }

    public void resetCooldowns(UUID companionId) {
        if (companionId == null) {
            return;
        }
        synchronized (this.lock) {
            this.cooldownsByCompanion.remove(companionId);
        }
    }

    /**
     * Pure-Java cooldown, mute, and pitch evaluation entry point suitable for deterministic unit tests.
     * Updates cooldown timestamps atomically if and only if the cue is permitted to play.
     */
    public DispatchResult tryAcquireCue(
            UUID companionId,
            UUID ownerId,
            PlanningCompanionId character,
            CompanionVoiceCue cue,
            boolean externalSilentMode) {
        if (companionId == null || cue == null) {
            return new DispatchResult(false, "invalid_args", null, 0.0F, 1.0F);
        }
        PlanningCompanionId safeChar = character == null ? PlanningCompanionId.ARIA : character;
        ResourceLocation location = AriaSounds.soundLocation(safeChar, cue);

        synchronized (this.lock) {
            if (!this.voiceCuesEnabled) {
                return new DispatchResult(false, "voice_cues_disabled", location, 0.0F, 1.0F);
            }
            if (this.muted) {
                return new DispatchResult(false, "global_muted", location, 0.0F, 1.0F);
            }
            if (externalSilentMode) {
                return new DispatchResult(false, "silent_mode", location, 0.0F, 1.0F);
            }
            if (ownerId != null && this.mutedOwners.contains(ownerId)) {
                return new DispatchResult(false, "owner_muted", location, 0.0F, 1.0F);
            }

            long now = this.clockMs.getAsLong();
            CooldownState state = this.cooldownsByCompanion.get(companionId);
            if (state != null) {
                if (isWithinCooldown(now, state.lastGlobalPlayMs, GLOBAL_COOLDOWN_MS)) {
                    return new DispatchResult(false, "global_cooldown", location, 0.0F, 1.0F);
                }
                if (cue.isCombatCategory()
                        && isWithinCooldown(now, state.lastCombatPlayMs, COMBAT_CATEGORY_COOLDOWN_MS)) {
                    return new DispatchResult(false, "combat_category_cooldown", location, 0.0F, 1.0F);
                }
                Long lastCuePlay = state.lastPerCuePlayMs.get(cue);
                long perCueCooldown = cue.perCueCooldownMs() > 0L
                        ? cue.perCueCooldownMs()
                        : DEFAULT_PER_CUE_COOLDOWN_MS;
                if (lastCuePlay != null && isWithinCooldown(now, lastCuePlay, perCueCooldown)) {
                    return new DispatchResult(false, "per_cue_cooldown", location, 0.0F, 1.0F);
                }
            } else {
                pruneStaleEntriesIfNeeded(now);
                state = new CooldownState();
                this.cooldownsByCompanion.put(companionId, state);
            }

            state.lastGlobalPlayMs = now;
            state.lastPerCuePlayMs.put(cue, now);
            if (cue.isCombatCategory()) {
                state.lastCombatPlayMs = now;
            }

            float pitch = samplePitch();
            return new DispatchResult(true, "played", location, VOICE_VOLUME, pitch);
        }
    }

    /**
     * Live server-side dispatch for an {@link AriaCompanionEntity}.
     * Checks live {@code /aria mute} silent mode via {@link McRegistrationHooks#getOrCreateBridgeService()},
     * verifies the registered {@link SoundEvent} holder is bound, and plays spatialized audio on the server level.
     */
    public boolean dispatchCue(AriaCompanionEntity companion, CompanionVoiceCue cue) {
        if (companion == null || cue == null || !companion.isAlive() || companion.isRemoved()) {
            return false;
        }
        if (!(companion.level() instanceof ServerLevel serverLevel)) {
            return false;
        }

        PlanningCompanionId character = companion.getActiveCharacter();
        DeferredHolder<SoundEvent, SoundEvent> holder = AriaSounds.getVoiceHolder(character, cue);
        if (holder == null || !holder.isBound()) {
            return false;
        }

        boolean silentMode = false;
        try {
            silentMode = McRegistrationHooks.getOrCreateBridgeService().isSilentMode();
        } catch (RuntimeException ignored) {
            silentMode = false;
        }

        DispatchResult decision = tryAcquireCue(
                companion.getUUID(),
                companion.getOwnerUuid().orElse(null),
                character,
                cue,
                silentMode);
        if (!decision.played()) {
            return false;
        }

        SoundEvent event = holder.get();
        serverLevel.playSound(
                null,
                companion.getX(),
                companion.getEyeY(),
                companion.getZ(),
                event,
                companion.getSoundSource(),
                decision.volume(),
                decision.pitch());
        return true;
    }

    private float samplePitch() {
        double raw = this.random01.getAsDouble();
        double unit = Double.isFinite(raw) ? Math.max(0.0D, Math.min(1.0D, raw)) : 0.5D;
        float pitch = (float) (MIN_VOICE_PITCH + (MAX_VOICE_PITCH - MIN_VOICE_PITCH) * unit);
        return Math.max(MIN_VOICE_PITCH, Math.min(MAX_VOICE_PITCH, pitch));
    }

    private static boolean isWithinCooldown(long nowMs, long lastPlayMs, long cooldownMs) {
        if (lastPlayMs == Long.MIN_VALUE || cooldownMs <= 0L) {
            return false;
        }
        long elapsed = nowMs - lastPlayMs;
        return elapsed >= 0L && elapsed < cooldownMs;
    }

    private void pruneStaleEntriesIfNeeded(long nowMs) {
        if (this.cooldownsByCompanion.size() < MAX_TRACKED_COMPANIONS) {
            return;
        }
        Iterator<Map.Entry<UUID, CooldownState>> it = this.cooldownsByCompanion.entrySet().iterator();
        while (it.hasNext()) {
            CooldownState entry = it.next().getValue();
            if (entry.lastGlobalPlayMs == Long.MIN_VALUE
                    || (nowMs - entry.lastGlobalPlayMs) >= STALE_ENTRY_PRUNE_MS
                    || (nowMs - entry.lastGlobalPlayMs) < 0L) {
                it.remove();
            }
        }
        if (this.cooldownsByCompanion.size() >= MAX_TRACKED_COMPANIONS) {
            Iterator<UUID> evict = this.cooldownsByCompanion.keySet().iterator();
            if (evict.hasNext()) {
                evict.next();
                evict.remove();
            }
        }
    }
}
