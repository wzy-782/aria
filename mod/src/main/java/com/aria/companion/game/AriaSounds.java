package com.aria.companion.game;

import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.ProtocolConstants;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Common-side NeoForge {@link SoundEvent} registration for all 24 per-character voice cues
 * ({@code aria:voice.<char>.<cue>}, 3 characters x 8 cues).
 * Resource-pack replaceable via {@code assets/aria/sounds.json} with zero startup warnings by default.
 */
public final class AriaSounds {
    public static final DeferredRegister<SoundEvent> SOUND_EVENTS =
            DeferredRegister.create(Registries.SOUND_EVENT, ProtocolConstants.MOD_ID);

    private static final Map<PlanningCompanionId, Map<CompanionVoiceCue, DeferredHolder<SoundEvent, SoundEvent>>>
            VOICE_HOLDERS;
    private static final List<DeferredHolder<SoundEvent, SoundEvent>> ALL_VOICE_HOLDERS;
    private static final Set<String> ALL_VOICE_SOUND_KEYS;

    static {
        EnumMap<PlanningCompanionId, Map<CompanionVoiceCue, DeferredHolder<SoundEvent, SoundEvent>>> byChar =
                new EnumMap<>(PlanningCompanionId.class);
        List<DeferredHolder<SoundEvent, SoundEvent>> allHolders = new ArrayList<>();
        LinkedHashSet<String> allKeys = new LinkedHashSet<>();

        for (PlanningCompanionId character : PlanningCompanionId.values()) {
            EnumMap<CompanionVoiceCue, DeferredHolder<SoundEvent, SoundEvent>> byCue =
                    new EnumMap<>(CompanionVoiceCue.class);
            for (CompanionVoiceCue cue : CompanionVoiceCue.values()) {
                String key = soundKey(character, cue);
                ResourceLocation location = ResourceLocation.fromNamespaceAndPath(ProtocolConstants.MOD_ID, key);
                DeferredHolder<SoundEvent, SoundEvent> holder =
                        SOUND_EVENTS.register(key, () -> SoundEvent.createVariableRangeEvent(location));
                byCue.put(cue, holder);
                allHolders.add(holder);
                allKeys.add(key);
            }
            byChar.put(character, Collections.unmodifiableMap(byCue));
        }

        VOICE_HOLDERS = Collections.unmodifiableMap(byChar);
        ALL_VOICE_HOLDERS = List.copyOf(allHolders);
        ALL_VOICE_SOUND_KEYS = Collections.unmodifiableSet(allKeys);
    }

    private AriaSounds() {}

    public static void register(IEventBus modEventBus) {
        Objects.requireNonNull(modEventBus, "modEventBus");
        SOUND_EVENTS.register(modEventBus);
    }

    public static String soundKey(PlanningCompanionId character, CompanionVoiceCue cue) {
        PlanningCompanionId safeChar = character == null ? PlanningCompanionId.ARIA : character;
        Objects.requireNonNull(cue, "cue");
        return "voice." + safeChar.id() + "." + cue.cueKey();
    }

    public static ResourceLocation soundLocation(PlanningCompanionId character, CompanionVoiceCue cue) {
        return ResourceLocation.fromNamespaceAndPath(ProtocolConstants.MOD_ID, soundKey(character, cue));
    }

    public static DeferredHolder<SoundEvent, SoundEvent> getVoiceHolder(
            PlanningCompanionId character, CompanionVoiceCue cue) {
        PlanningCompanionId safeChar = character == null ? PlanningCompanionId.ARIA : character;
        Objects.requireNonNull(cue, "cue");
        Map<CompanionVoiceCue, DeferredHolder<SoundEvent, SoundEvent>> byCue = VOICE_HOLDERS.get(safeChar);
        DeferredHolder<SoundEvent, SoundEvent> holder = byCue == null ? null : byCue.get(cue);
        if (holder == null) {
            throw new IllegalStateException("Missing registered voice holder for " + soundKey(safeChar, cue));
        }
        return holder;
    }

    /**
     * Returns the bound {@link SoundEvent} once NeoForge registries are initialized, or {@code null}
     * if invoked in a headless environment prior to registry binding.
     */
    public static SoundEvent getVoiceEvent(PlanningCompanionId character, CompanionVoiceCue cue) {
        DeferredHolder<SoundEvent, SoundEvent> holder = getVoiceHolder(character, cue);
        return holder.isBound() ? holder.get() : null;
    }

    public static List<DeferredHolder<SoundEvent, SoundEvent>> allVoiceHolders() {
        return ALL_VOICE_HOLDERS;
    }

    public static Set<String> allVoiceSoundKeys() {
        return ALL_VOICE_SOUND_KEYS;
    }
}
