package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.protocol.PlanningCompanionId;
import com.google.gson.JsonElement;
import com.mojang.authlib.GameProfile;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.locale.Language;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.world.Difficulty;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionBrewing;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.level.storage.WritableLevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.ticks.BlackholeTickAccess;
import net.minecraft.world.ticks.LevelTickAccess;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * Unit tests for {@link AriaCompanionEntity#mobInteract} combat-busy guarding, ownership checks,
 * local action-bar component contract, serialization/localization, external mood isolation, and
 * {@link Player#interactOn} held-item non-leakage on common-only stub levels (no {@code ClientLevel}).
 */
final class W3CombatInteractionTest {
    private static final String BUSY_KEY = "message.aria.companion_busy";
    private static final String BUSY_FALLBACK = "%s 正在战斗，顾不上说话。";

    private static RegistryAccess.Frozen registries;

    @BeforeAll
    static synchronized void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        Bootstrap.bootStrap();

        HolderLookup.Provider vanillaLookup = VanillaRegistries.createLookup();
        Map<ResourceKey<? extends Registry<?>>, Registry<?>> regMap = new LinkedHashMap<>();
        for (Registry<?> reg : BuiltInRegistries.REGISTRY) {
            regMap.put(reg.key(), reg);
        }
        copyDatapackRegistry(vanillaLookup, Registries.DAMAGE_TYPE, regMap);
        copyDatapackRegistry(vanillaLookup, Registries.BIOME, regMap);
        registries = new RegistryAccess.ImmutableRegistryAccess(regMap).freeze();
    }

    private static <T> void copyDatapackRegistry(
            HolderLookup.Provider source,
            ResourceKey<Registry<T>> registryKey,
            Map<ResourceKey<? extends Registry<?>>, Registry<?>> out) {
        MappedRegistry<T> copy = new MappedRegistry<>(registryKey, Lifecycle.stable());
        source.lookupOrThrow(registryKey).listElements().forEach(ref ->
                Registry.register(copy, ref.key(), ref.value()));
        copy.freeze();
        out.put(registryKey, copy);
    }

    @Test
    void logicalClientMobInteractMatrix() {
        assertTrue(InteractionResult.CONSUME_PARTIAL.consumesAction(), "CONSUME_PARTIAL must consume action");
        assertFalse(InteractionResult.CONSUME_PARTIAL.shouldSwing(), "CONSUME_PARTIAL must not swing");
        assertFalse(InteractionResult.CONSUME_PARTIAL.indicateItemUse(), "CONSUME_PARTIAL must not indicate item use");

        StubLevel serverLevel = new StubLevel(registries, false);
        StubLevel clientLevel = new StubLevel(registries, true);
        UUID ownerUuid = UUID.randomUUID();
        UUID otherUuid = UUID.randomUUID();

        RecordingPlayer clientOwner = new RecordingPlayer(clientLevel, ownerUuid, "Owner", false);
        RecordingPlayer clientOther = new RecordingPlayer(clientLevel, otherUuid, "Other", false);
        RecordingPlayer clientOwnerSpec = new RecordingPlayer(clientLevel, ownerUuid, "OwnerSpec", true);
        RecordingPlayer clientOtherSpec = new RecordingPlayer(clientLevel, otherUuid, "OtherSpec", true);

        RecordingPlayer serverOwner = new RecordingPlayer(serverLevel, ownerUuid, "Owner", false);
        RecordingPlayer serverOther = new RecordingPlayer(serverLevel, otherUuid, "Other", false);
        RecordingPlayer serverOwnerSpec = new RecordingPlayer(serverLevel, ownerUuid, "OwnerSpec", true);

        Zombie zombie = new Zombie(EntityType.ZOMBIE, serverLevel);
        AtomicInteger opens = new AtomicInteger();
        List<Executable> checks = new ArrayList<>();

        McRegistrationHooks.setDialogueOpenHandler(opens::incrementAndGet);
        try {
            // Verify packDirty() true -> false transition on an existing client replica.
            AriaCompanionEntity syncServer = newServerCompanion(serverLevel, ownerUuid, PlanningCompanionId.ARIA);
            AriaCompanionEntity syncClient = new AriaCompanionEntity(EntityType.IRON_GOLEM, clientLevel);
            syncServer.setTarget(zombie);
            syncDirty(syncServer, syncClient);
            assertTrue(syncServer.isBusyInCombat(), "server stub must be busy while targeting live zombie");
            assertTrue(syncClient.isBusyInCombat(), "client replica must sync busy=true via packDirty");
            assertTrue(freshClientReplica(syncServer, clientLevel).isBusyInCombat(),
                    "fresh client replica must sync busy=true via getNonDefaultValues");

            syncServer.setTarget(null);
            assertFalse(syncServer.isBusyInCombat(), "server stub must be calm after setTarget(null)");
            assertTrue(syncClient.isBusyInCombat(), "existing replica stays stale before packDirty");
            syncDirty(syncServer, syncClient);
            assertFalse(syncClient.isBusyInCombat(), "packDirty must transition existing replica true -> false");
            assertFalse(freshClientReplica(syncServer, clientLevel).isBusyInCombat(),
                    "fresh client replica must read default busy=false via getNonDefaultValues");

            for (boolean busy : new boolean[] {true, false}) {
                AriaCompanionEntity ownedServer = newServerCompanion(serverLevel, ownerUuid, PlanningCompanionId.ARIA);
                AriaCompanionEntity unownedServer = newServerCompanion(serverLevel, null, PlanningCompanionId.ARIA);
                if (busy) {
                    ownedServer.setTarget(zombie);
                    unownedServer.setTarget(zombie);
                }
                AriaCompanionEntity ownedClient = freshClientReplica(ownedServer, clientLevel);
                AriaCompanionEntity unownedClient = freshClientReplica(unownedServer, clientLevel);
                assertEquals(busy, ownedClient.isBusyInCombat(), "owned client busy mismatch");
                assertEquals(busy, unownedClient.isBusyInCombat(), "unowned client busy mismatch");

                String state = busy ? "busy" : "calm";
                for (InteractionHand hand : InteractionHand.values()) {
                    boolean main = hand == InteractionHand.MAIN_HAND;
                    InteractionResult expectedClientAllowed = busy
                            ? InteractionResult.CONSUME_PARTIAL
                            : (main ? InteractionResult.SUCCESS : InteractionResult.PASS);
                    int expectedOpens = (!busy && main) ? 1 : 0;
                    int expectedClientHints = (busy && main) ? 1 : 0;

                    recordClientCase(checks, opens, "client/owned/" + state + "/owner/" + hand,
                            ownedClient, clientOwner, hand, expectedClientAllowed, expectedOpens, expectedClientHints);
                    recordClientCase(checks, opens, "client/owned/" + state + "/other/" + hand,
                            ownedClient, clientOther, hand, InteractionResult.PASS, 0, 0);
                    recordClientCase(checks, opens, "client/owned/" + state + "/ownerSpec/" + hand,
                            ownedClient, clientOwnerSpec, hand, InteractionResult.PASS, 0, 0);
                    recordClientCase(checks, opens, "client/owned/" + state + "/nullPlayer/" + hand,
                            ownedClient, null, hand, InteractionResult.PASS, 0, 0);

                    recordClientCase(checks, opens, "client/unowned/" + state + "/player/" + hand,
                            unownedClient, clientOther, hand, expectedClientAllowed, expectedOpens, expectedClientHints);
                    recordClientCase(checks, opens, "client/unowned/" + state + "/spec/" + hand,
                            unownedClient, clientOtherSpec, hand, InteractionResult.PASS, 0, 0);
                    recordClientCase(checks, opens, "client/unowned/" + state + "/nullPlayer/" + hand,
                            unownedClient, null, hand, InteractionResult.PASS, 0, 0);

                    InteractionResult expectedServerAllowed = busy
                            ? InteractionResult.CONSUME_PARTIAL
                            : (main ? InteractionResult.CONSUME : InteractionResult.PASS);
                    recordClientCase(checks, opens, "server/owned/" + state + "/owner/" + hand,
                            ownedServer, serverOwner, hand, expectedServerAllowed, 0, 0);
                    recordClientCase(checks, opens, "server/owned/" + state + "/other/" + hand,
                            ownedServer, serverOther, hand, InteractionResult.PASS, 0, 0);
                    recordClientCase(checks, opens, "server/owned/" + state + "/ownerSpec/" + hand,
                            ownedServer, serverOwnerSpec, hand, InteractionResult.PASS, 0, 0);
                    recordClientCase(checks, opens, "server/owned/" + state + "/nullPlayer/" + hand,
                            ownedServer, null, hand, InteractionResult.PASS, 0, 0);
                    recordClientCase(checks, opens, "server/unowned/" + state + "/player/" + hand,
                            unownedServer, serverOther, hand, expectedServerAllowed, 0, 0);
                }

                // Null-hand guards (both sides, owned and unowned).
                recordClientCase(checks, opens, "client/owned/" + state + "/owner/nullHand",
                        ownedClient, clientOwner, null, InteractionResult.PASS, 0, 0);
                recordClientCase(checks, opens, "client/unowned/" + state + "/player/nullHand",
                        unownedClient, clientOther, null, InteractionResult.PASS, 0, 0);
                recordClientCase(checks, opens, "client/owned/" + state + "/nullPlayer/nullHand",
                        ownedClient, null, null, InteractionResult.PASS, 0, 0);
                recordClientCase(checks, opens, "server/owned/" + state + "/owner/nullHand",
                        ownedServer, serverOwner, null, InteractionResult.PASS, 0, 0);
                recordClientCase(checks, opens, "server/unowned/" + state + "/player/nullHand",
                        unownedServer, serverOther, null, InteractionResult.PASS, 0, 0);
            }

            assertAll("mobInteract matrix", checks);
        } finally {
            McRegistrationHooks.setDialogueOpenHandler(null);
        }
    }

    @Test
    void busyActionBarMessageContractForAllCharactersAndUntrustedCustomName() {
        StubLevel serverLevel = new StubLevel(registries, false);
        StubLevel clientLevel = new StubLevel(registries, true);
        UUID ownerUuid = UUID.randomUUID();
        RecordingPlayer clientOwner = new RecordingPlayer(clientLevel, ownerUuid, "Owner", false);
        RecordingPlayer clientOther = new RecordingPlayer(clientLevel, UUID.randomUUID(), "Other", false);
        Zombie zombie = new Zombie(EntityType.ZOMBIE, serverLevel);
        AtomicInteger opens = new AtomicInteger();

        Map<PlanningCompanionId, String> expectedRendered = new LinkedHashMap<>();
        expectedRendered.put(PlanningCompanionId.ARIA, "Aria 正在战斗，顾不上说话。");
        expectedRendered.put(PlanningCompanionId.EMBER, "Ember 正在战斗，顾不上说话。");
        expectedRendered.put(PlanningCompanionId.LYRA, "Lyra 正在战斗，顾不上说话。");

        McRegistrationHooks.setDialogueOpenHandler(opens::incrementAndGet);
        try {
            List<Executable> checks = new ArrayList<>();
            for (Map.Entry<PlanningCompanionId, String> entry : expectedRendered.entrySet()) {
                PlanningCompanionId character = entry.getKey();
                String expectedText = entry.getValue();

                AriaCompanionEntity server = newServerCompanion(serverLevel, ownerUuid, character);
                server.setTarget(zombie);
                AriaCompanionEntity client = freshClientReplica(server, clientLevel);

                clientOwner.messages.clear();
                opens.set(0);
                InteractionResult result = client.mobInteract(clientOwner, InteractionHand.MAIN_HAND);
                int openCount = opens.get();
                List<RecordedMessage> captured = List.copyOf(clientOwner.messages);

                checks.add(() -> {
                    assertEquals(InteractionResult.CONSUME_PARTIAL, result, character + " result");
                    assertEquals(0, openCount, character + " must not open dialogue");
                    assertEquals(1, captured.size(), character + " must emit exactly 1 action-bar hint");
                    RecordedMessage msg = captured.get(0);
                    assertTrue(msg.actionBar(), character + " hint must use actionBar=true");
                    assertBusyTranslatable(msg.component(), character.displayName(), expectedText, character.name());
                });
            }

            // Untrusted custom name tag must not override the active character display name.
            AriaCompanionEntity emberServer = newServerCompanion(serverLevel, ownerUuid, PlanningCompanionId.EMBER);
            emberServer.setCustomName(Component.literal("EvilName"));
            emberServer.setTarget(zombie);
            AriaCompanionEntity emberClient = freshClientReplica(emberServer, clientLevel);
            assertNotNull(emberClient.getCustomName());
            assertEquals("EvilName", emberClient.getCustomName().getString());

            clientOwner.messages.clear();
            clientOther.messages.clear();
            opens.set(0);
            InteractionResult mainResult = emberClient.mobInteract(clientOwner, InteractionHand.MAIN_HAND);
            InteractionResult offResult = emberClient.mobInteract(clientOwner, InteractionHand.OFF_HAND);
            InteractionResult otherResult = emberClient.mobInteract(clientOther, InteractionHand.MAIN_HAND);
            int openCount = opens.get();
            List<RecordedMessage> ownerMsgs = List.copyOf(clientOwner.messages);
            List<RecordedMessage> otherMsgs = List.copyOf(clientOther.messages);

            checks.add(() -> {
                assertEquals(InteractionResult.CONSUME_PARTIAL, mainResult, "EMBER EvilName MAIN_HAND");
                assertEquals(InteractionResult.CONSUME_PARTIAL, offResult, "EMBER EvilName OFF_HAND");
                assertEquals(InteractionResult.PASS, otherResult, "EMBER EvilName other player");
                assertEquals(0, openCount, "EMBER EvilName must not open dialogue");
                assertTrue(otherMsgs.isEmpty(), "other player must receive 0 messages");
                assertEquals(1, ownerMsgs.size(), "OFF_HAND must remain silent; expected 1 message total");
                RecordedMessage msg = ownerMsgs.get(0);
                assertTrue(msg.actionBar(), "actionBar must be true");
                assertBusyTranslatable(msg.component(), "Ember", "Ember 正在战斗，顾不上说话。", "EMBER+EvilName");
                assertFalse(msg.component().getString().contains("EvilName"),
                        "hint must not leak untrusted custom name");
            });

            assertAll("busy action-bar message contract", checks);
        } finally {
            McRegistrationHooks.setDialogueOpenHandler(null);
        }
    }

    @Test
    void busyActionBarComponentSerializationRoundTripAndLanguageOverride() {
        StubLevel serverLevel = new StubLevel(registries, false);
        StubLevel clientLevel = new StubLevel(registries, true);
        UUID ownerUuid = UUID.randomUUID();
        RecordingPlayer clientOwner = new RecordingPlayer(clientLevel, ownerUuid, "Owner", false);
        Zombie zombie = new Zombie(EntityType.ZOMBIE, serverLevel);

        AriaCompanionEntity server = newServerCompanion(serverLevel, ownerUuid, PlanningCompanionId.EMBER);
        server.setTarget(zombie);
        AriaCompanionEntity client = freshClientReplica(server, clientLevel);

        McRegistrationHooks.setDialogueOpenHandler(null);
        try {
            InteractionResult result = client.mobInteract(clientOwner, InteractionHand.MAIN_HAND);
            assertEquals(InteractionResult.CONSUME_PARTIAL, result, "busy MAIN_HAND must return CONSUME_PARTIAL");
            assertEquals(1, clientOwner.messages.size(), "expected 1 emitted busy component");
        } finally {
            McRegistrationHooks.setDialogueOpenHandler(null);
        }

        Component emitted = clientOwner.messages.get(0).component();
        String expectedFallbackText = "Ember 正在战斗，顾不上说话。";
        assertBusyTranslatable(emitted, "Ember", expectedFallbackText, "emitted");

        // JSON Codec round-trip.
        JsonElement encodedJson = ComponentSerialization.CODEC.encodeStart(JsonOps.INSTANCE, emitted).getOrThrow();
        Component jsonDecoded = ComponentSerialization.CODEC.parse(JsonOps.INSTANCE, encodedJson).getOrThrow();
        assertBusyTranslatable(jsonDecoded, "Ember", expectedFallbackText, "jsonDecoded");

        // Registry-aware StreamCodec round-trip.
        ByteBuf raw = Unpooled.buffer();
        Component streamDecoded;
        try {
            RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(raw, registries, ConnectionType.NEOFORGE);
            ComponentSerialization.TRUSTED_STREAM_CODEC.encode(buf, emitted);
            streamDecoded = ComponentSerialization.TRUSTED_STREAM_CODEC.decode(buf);
        } finally {
            raw.release();
        }
        assertBusyTranslatable(streamDecoded, "Ember", expectedFallbackText, "streamDecoded");

        // Language override proves a future resource-pack/lang translation overrides the fallback.
        Language previous = Language.getInstance();
        Language override = new Language() {
            @Override
            public String getOrDefault(String key, String defaultValue) {
                if (BUSY_KEY.equals(key)) {
                    return "%s is busy fighting!";
                }
                return previous.getOrDefault(key, defaultValue);
            }

            @Override
            public boolean has(String id) {
                return BUSY_KEY.equals(id) || previous.has(id);
            }

            @Override
            public boolean isDefaultRightToLeft() {
                return previous.isDefaultRightToLeft();
            }

            @Override
            public FormattedCharSequence getVisualOrder(FormattedText text) {
                return previous.getVisualOrder(text);
            }
        };
        try {
            Language.inject(override);
            assertEquals("Ember is busy fighting!", emitted.getString());
            assertEquals("Ember is busy fighting!", jsonDecoded.getString());
            assertEquals("Ember is busy fighting!", streamDecoded.getString());
        } finally {
            Language.inject(previous);
        }
        assertEquals(expectedFallbackText, emitted.getString(), "restored Language must return fallback text");
    }

    @Test
    void externalMoodAlertAloneIsNotBusyAndStillOpensDialogue() {
        StubLevel serverLevel = new StubLevel(registries, false);
        StubLevel clientLevel = new StubLevel(registries, true);
        UUID ownerUuid = UUID.randomUUID();
        RecordingPlayer clientOwner = new RecordingPlayer(clientLevel, ownerUuid, "Owner", false);
        RecordingPlayer serverOwner = new RecordingPlayer(serverLevel, ownerUuid, "Owner", false);

        AriaCompanionEntity server = newServerCompanion(serverLevel, ownerUuid, PlanningCompanionId.ARIA);
        server.setMoodState(AriaCompanionEntity.MOOD_ALERT);
        AriaCompanionEntity client = freshClientReplica(server, clientLevel);

        assertEquals(AriaCompanionEntity.MOOD_ALERT, server.getActiveMoodId());
        assertEquals(AriaCompanionEntity.MOOD_ALERT, client.getActiveMoodId());
        assertFalse(server.isBusyInCombat(), "external MOOD_ALERT alone must not mark server busy");
        assertFalse(client.isBusyInCombat(), "external MOOD_ALERT alone must not mark synced client busy");

        AtomicInteger opens = new AtomicInteger();
        McRegistrationHooks.setDialogueOpenHandler(opens::incrementAndGet);
        try {
            assertEquals(InteractionResult.SUCCESS, client.mobInteract(clientOwner, InteractionHand.MAIN_HAND));
            assertEquals(1, opens.get(), "external MOOD_ALERT must still open dialogue on MAIN_HAND");
            assertTrue(clientOwner.messages.isEmpty(), "calm MAIN_HAND must emit no busy hint");

            assertEquals(InteractionResult.PASS, client.mobInteract(clientOwner, InteractionHand.OFF_HAND));
            assertEquals(1, opens.get(), "calm OFF_HAND must not open dialogue");
            assertTrue(clientOwner.messages.isEmpty());

            assertEquals(InteractionResult.CONSUME, server.mobInteract(serverOwner, InteractionHand.MAIN_HAND));
            assertTrue(serverOwner.messages.isEmpty());
        } finally {
            McRegistrationHooks.setDialogueOpenHandler(null);
        }
    }

    @Test
    void playerInteractOnWithHeldItemsAndQuickAskHookAfterBusy() {
        StubLevel serverLevel = new StubLevel(registries, false);
        StubLevel clientLevel = new StubLevel(registries, true);
        UUID ownerUuid = UUID.randomUUID();
        RecordingPlayer clientOwner = new RecordingPlayer(clientLevel, ownerUuid, "Owner", false);
        RecordingPlayer serverOwner = new RecordingPlayer(serverLevel, ownerUuid, "Owner", false);
        Zombie zombie = new Zombie(EntityType.ZOMBIE, serverLevel);

        AriaCompanionEntity server = newServerCompanion(serverLevel, ownerUuid, PlanningCompanionId.EMBER);
        server.setTarget(zombie);
        AriaCompanionEntity client = freshClientReplica(server, clientLevel);
        syncDirty(server, client);

        AtomicInteger opens = new AtomicInteger();
        List<Executable> checks = new ArrayList<>();
        McRegistrationHooks.setDialogueOpenHandler(opens::incrementAndGet);
        try {
            record HeldSpec(Item item, int count) {}
            List<HeldSpec> specs = List.of(
                    new HeldSpec(Items.ENDER_PEARL, 4),
                    new HeldSpec(Items.SHIELD, 1),
                    new HeldSpec(Items.NAME_TAG, 2));

            for (HeldSpec spec : specs) {
                clientOwner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(spec.item(), spec.count()));
                clientOwner.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD, 1));
                serverOwner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(spec.item(), spec.count()));
                serverOwner.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD, 1));
                clientOwner.messages.clear();
                serverOwner.messages.clear();
                int opensBefore = opens.get();

                // Mirror Minecraft.startUseItem: iterate MAIN_HAND then OFF_HAND, stopping on consumesAction().
                InteractionResult clientMain = InteractionResult.PASS;
                boolean offHandReached = false;
                boolean useItemReached = false;
                for (InteractionHand hand : InteractionHand.values()) {
                    if (hand == InteractionHand.OFF_HAND) {
                        offHandReached = true;
                    }
                    InteractionResult res = clientOwner.interactOn(client, hand);
                    if (hand == InteractionHand.MAIN_HAND) {
                        clientMain = res;
                    }
                    if (res.consumesAction()) {
                        break;
                    }
                    if (!clientOwner.getItemInHand(hand).isEmpty()) {
                        useItemReached = true;
                        break;
                    }
                }
                InteractionResult serverMain = serverOwner.interactOn(server, InteractionHand.MAIN_HAND);
                int hintsAfterMain = clientOwner.messages.size();

                // Direct OFF_HAND call with the same item must also return CONSUME_PARTIAL silently.
                clientOwner.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(spec.item(), spec.count()));
                serverOwner.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(spec.item(), spec.count()));
                InteractionResult clientOff = clientOwner.interactOn(client, InteractionHand.OFF_HAND);
                InteractionResult serverOff = serverOwner.interactOn(server, InteractionHand.OFF_HAND);

                int opensDelta = opens.get() - opensBefore;
                int hintsAfterOff = clientOwner.messages.size();
                int serverHints = serverOwner.messages.size();
                int clientMainCount = clientOwner.getItemInHand(InteractionHand.MAIN_HAND).getCount();
                int clientOffCount = clientOwner.getItemInHand(InteractionHand.OFF_HAND).getCount();
                int serverMainCount = serverOwner.getItemInHand(InteractionHand.MAIN_HAND).getCount();
                int serverOffCount = serverOwner.getItemInHand(InteractionHand.OFF_HAND).getCount();
                boolean clientUsing = clientOwner.isUsingItem();
                boolean serverUsing = serverOwner.isUsingItem();
                String clientName = client.getCustomName() != null ? client.getCustomName().getString() : "";
                String serverName = server.getCustomName() != null ? server.getCustomName().getString() : "";
                InteractionResult finalClientMain = clientMain;
                boolean finalOffReached = offHandReached;
                boolean finalUseReached = useItemReached;

                String label = spec.item().toString();
                checks.add(() -> {
                    assertEquals(InteractionResult.CONSUME_PARTIAL, finalClientMain, label + " client MAIN_HAND");
                    assertEquals(InteractionResult.CONSUME_PARTIAL, serverMain, label + " server MAIN_HAND");
                    assertFalse(finalOffReached, label + " startUseItem must stop before OFF_HAND");
                    assertFalse(finalUseReached, label + " startUseItem must stop before useItem");
                    assertEquals(1, hintsAfterMain, label + " expected 1 client hint on MAIN_HAND");
                    assertEquals(InteractionResult.CONSUME_PARTIAL, clientOff, label + " client direct OFF_HAND");
                    assertEquals(InteractionResult.CONSUME_PARTIAL, serverOff, label + " server direct OFF_HAND");
                    assertEquals(hintsAfterMain, hintsAfterOff, label + " direct OFF_HAND must be silent");
                    assertEquals(0, serverHints, label + " server must emit 0 hints");
                    assertEquals(0, opensDelta, label + " busy interactOn must not open dialogue");
                    assertEquals(spec.count(), clientMainCount, label + " client MAIN_HAND count");
                    assertEquals(spec.count(), clientOffCount, label + " client OFF_HAND count");
                    assertEquals(spec.count(), serverMainCount, label + " server MAIN_HAND count");
                    assertEquals(spec.count(), serverOffCount, label + " server OFF_HAND count");
                    assertFalse(clientUsing, label + " client must not be using item");
                    assertFalse(serverUsing, label + " server must not be using item");
                    assertEquals("Ember", clientName, label + " client custom name unchanged");
                    assertEquals("Ember", serverName, label + " server custom name unchanged");
                });
            }

            // Direct package-private triggerDialogueOpen() is the registered right-click dialogue-open hook
            // (not AriaClientKeybinds.OPEN_DIALOGUE_KEY, which calls openDialogueScreenOnClientThread directly
            // and bypasses mobInteract); verify it stays live after a busy click.
            int beforeDirectTrigger = opens.get();
            McRegistrationHooks.triggerDialogueOpen();
            int afterDirectTrigger = opens.get();
            checks.add(() -> assertEquals(beforeDirectTrigger + 1, afterDirectTrigger,
                    "busy mobInteract must not clear or block McRegistrationHooks.triggerDialogueOpen()"));

            // Calm interactOn with held items resumes normal SUCCESS (MAIN_HAND) / PASS (OFF_HAND).
            server.setTarget(null);
            syncDirty(server, client);
            clientOwner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.NAME_TAG, 2));
            clientOwner.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD, 1));
            clientOwner.messages.clear();
            int beforeCalm = opens.get();
            InteractionResult calmMain = clientOwner.interactOn(client, InteractionHand.MAIN_HAND);
            InteractionResult calmOff = clientOwner.interactOn(client, InteractionHand.OFF_HAND);
            int calmDelta = opens.get() - beforeCalm;
            checks.add(() -> {
                assertEquals(InteractionResult.SUCCESS, calmMain, "calm client MAIN_HAND with unnamed NAME_TAG");
                assertEquals(InteractionResult.PASS, calmOff, "calm client OFF_HAND with SHIELD");
                assertEquals(1, calmDelta, "calm MAIN_HAND must open once");
                assertTrue(clientOwner.messages.isEmpty(), "calm interactOn must emit 0 hints");
                assertEquals(2, clientOwner.getItemInHand(InteractionHand.MAIN_HAND).getCount());
                assertEquals("Ember", client.getCustomName() != null ? client.getCustomName().getString() : "");
            });

            assertAll("player.interactOn held items and quick-ask hook", checks);
        } finally {
            McRegistrationHooks.setDialogueOpenHandler(null);
        }
    }

    private static void recordClientCase(
            List<Executable> checks,
            AtomicInteger opens,
            String label,
            AriaCompanionEntity companion,
            RecordingPlayer player,
            InteractionHand hand,
            InteractionResult expectedResult,
            int expectedOpens,
            int expectedHints) {
        opens.set(0);
        if (player != null) {
            player.messages.clear();
        }
        InteractionResult actualResult = companion.mobInteract(player, hand);
        int actualOpens = opens.get();
        List<RecordedMessage> actualMessages = player != null ? List.copyOf(player.messages) : List.of();
        checks.add(() -> {
            assertEquals(expectedResult, actualResult, label + " result");
            assertEquals(expectedOpens, actualOpens, label + " openCount");
            assertEquals(expectedHints, actualMessages.size(), label + " hintCount");
            if (expectedHints > 0 && !actualMessages.isEmpty()) {
                assertTrue(actualMessages.get(0).actionBar(), label + " actionBar");
            }
        });
    }

    private static void assertBusyTranslatable(
            Component component, String expectedArg, String expectedRendered, String label) {
        TranslatableContents contents = assertInstanceOf(
                TranslatableContents.class, component.getContents(), label + " contents type");
        assertEquals(BUSY_KEY, contents.getKey(), label + " translation key");
        assertEquals(BUSY_FALLBACK, contents.getFallback(), label + " fallback");
        assertArrayEquals(new Object[] {expectedArg}, contents.getArgs(), label + " args");
        assertEquals(expectedRendered, component.getString(), label + " rendered text");
    }

    private static AriaCompanionEntity newServerCompanion(
            StubLevel serverLevel, UUID ownerUuid, PlanningCompanionId character) {
        // DefaultAttributes lacks ARIA_COMPANION in standalone JUnit; IRON_GOLEM is a PathfinderMob
        // with ATTACK_DAMAGE and FOLLOW_RANGE, while SynchedEntityData follows the Java class.
        AriaCompanionEntity entity = new AriaCompanionEntity(EntityType.IRON_GOLEM, serverLevel);
        entity.setOwnerUuid(ownerUuid);
        entity.setCompanionMode(AriaCompanionMode.FOLLOW);
        entity.setActiveCharacter(character);
        return entity;
    }

    private static AriaCompanionEntity freshClientReplica(AriaCompanionEntity server, StubLevel clientLevel) {
        AriaCompanionEntity replica = new AriaCompanionEntity(EntityType.IRON_GOLEM, clientLevel);
        List<SynchedEntityData.DataValue<?>> nonDefault = server.getEntityData().getNonDefaultValues();
        if (nonDefault != null) {
            replica.getEntityData().assignValues(nonDefault);
        }
        return replica;
    }

    private static void syncDirty(AriaCompanionEntity server, AriaCompanionEntity replica) {
        List<SynchedEntityData.DataValue<?>> dirty = server.getEntityData().packDirty();
        if (dirty != null) {
            replica.getEntityData().assignValues(dirty);
        }
    }

    private record RecordedMessage(Component component, boolean actionBar) {}

    private static final class RecordingPlayer extends Player {
        private final boolean spectator;
        final List<RecordedMessage> messages = new ArrayList<>();

        RecordingPlayer(Level level, UUID uuid, String name, boolean spectator) {
            super(level, BlockPos.ZERO, 0.0F, new GameProfile(uuid, name));
            this.spectator = spectator;
        }

        @Override
        public boolean isSpectator() {
            return spectator;
        }

        @Override
        public boolean isCreative() {
            return false;
        }

        @Override
        public void displayClientMessage(Component chatComponent, boolean actionBar) {
            messages.add(new RecordedMessage(chatComponent, actionBar));
        }

        @Override
        public void sendSystemMessage(Component component) {
            messages.add(new RecordedMessage(component, false));
        }
    }

    private static final class StubLevel extends Level {
        private final RegistryAccess.Frozen access;
        private final Scoreboard scoreboard = new Scoreboard();
        private final RecipeManager recipeManager;
        private final TickRateManager tickRateManager = new TickRateManager();
        private final ChunkSource chunkSource;
        private final LevelEntityGetter<Entity> entityGetter;

        StubLevel(RegistryAccess.Frozen access, boolean isClientSide) {
            super(
                    new StubWritableLevelData(),
                    Level.OVERWORLD,
                    access,
                    Holder.direct(new DimensionType(
                            OptionalLong.empty(),
                            true,
                            false,
                            false,
                            true,
                            1.0D,
                            true,
                            false,
                            -64,
                            384,
                            384,
                            BlockTags.INFINIBURN_OVERWORLD,
                            BuiltinDimensionTypes.OVERWORLD_EFFECTS,
                            0.0F,
                            new DimensionType.MonsterSettings(false, true, ConstantInt.of(0), 0))),
                    () -> InactiveProfiler.INSTANCE,
                    isClientSide,
                    false,
                    0L,
                    1000);
            this.access = access;
            this.recipeManager = new RecipeManager(access);
            this.chunkSource = new ChunkSource() {
                private final LevelLightEngine lightEngine = new LevelLightEngine(this, false, false);

                @Override
                public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean load) {
                    return null;
                }

                @Override
                public boolean hasChunk(int x, int z) {
                    return true;
                }

                @Override
                public void tick(BooleanSupplier hasTimeLeft, boolean tickChunks) {}

                @Override
                public String gatherStats() {
                    return "stub";
                }

                @Override
                public int getLoadedChunksCount() {
                    return 0;
                }

                @Override
                public LevelLightEngine getLightEngine() {
                    return lightEngine;
                }

                @Override
                public Level getLevel() {
                    return StubLevel.this;
                }
            };
            this.entityGetter = new LevelEntityGetter<>() {
                @Override
                public Entity get(int id) {
                    return null;
                }

                @Override
                public Entity get(UUID uuid) {
                    return null;
                }

                @Override
                public Iterable<Entity> getAll() {
                    return List.of();
                }

                @Override
                public <U extends Entity> void get(
                        EntityTypeTest<Entity, U> test, AbortableIterationConsumer<U> consumer) {}

                @Override
                public void get(AABB box, Consumer<Entity> consumer) {}

                @Override
                public <U extends Entity> void get(
                        EntityTypeTest<Entity, U> test, AABB box, AbortableIterationConsumer<U> consumer) {}
            };
        }

        @Override
        public boolean isLoaded(BlockPos pos) {
            return true;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return Blocks.AIR.defaultBlockState();
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return Blocks.AIR.defaultBlockState().getFluidState();
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public boolean setBlock(BlockPos pos, BlockState state, int flags, int recursionLeft) {
            return false;
        }

        @Override
        public LevelChunk getChunkAt(BlockPos pos) {
            return new LevelChunk(this, new ChunkPos(pos));
        }

        @Override
        public void sendBlockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags) {}

        @Override
        public void playSeededSound(
                Player player, double x, double y, double z, Holder<SoundEvent> sound,
                SoundSource source, float volume, float pitch, long seed) {}

        @Override
        public void playSeededSound(
                Player player, Entity entity, Holder<SoundEvent> sound,
                SoundSource source, float volume, float pitch, long seed) {}

        @Override
        public String gatherChunkSourceStats() {
            return "stub";
        }

        @Override
        public Entity getEntity(int id) {
            return null;
        }

        @Override
        public TickRateManager tickRateManager() {
            return tickRateManager;
        }

        @Override
        public MapItemSavedData getMapData(MapId mapId) {
            return null;
        }

        @Override
        public void setMapData(MapId mapId, MapItemSavedData mapData) {}

        @Override
        public MapId getFreeMapId() {
            return new MapId(0);
        }

        @Override
        public void destroyBlockProgress(int breakerId, BlockPos pos, int progress) {}

        @Override
        public Scoreboard getScoreboard() {
            return scoreboard;
        }

        @Override
        public RecipeManager getRecipeManager() {
            return recipeManager;
        }

        @Override
        protected LevelEntityGetter<Entity> getEntities() {
            return entityGetter;
        }

        @Override
        public PotionBrewing potionBrewing() {
            return PotionBrewing.EMPTY;
        }

        @Override
        public void setDayTimeFraction(float dayTimeFraction) {}

        @Override
        public float getDayTimeFraction() {
            return 0.0F;
        }

        @Override
        public float getDayTimePerTick() {
            return 1.0F;
        }

        @Override
        public void setDayTimePerTick(float dayTimePerTick) {}

        @Override
        public long nextSubTickCount() {
            return 0L;
        }

        @Override
        public LevelTickAccess<Block> getBlockTicks() {
            return BlackholeTickAccess.emptyLevelList();
        }

        @Override
        public LevelTickAccess<Fluid> getFluidTicks() {
            return BlackholeTickAccess.emptyLevelList();
        }

        @Override
        public DifficultyInstance getCurrentDifficultyAt(BlockPos pos) {
            return new DifficultyInstance(Difficulty.NORMAL, 0L, 0L, 0.0F);
        }

        @Override
        public MinecraftServer getServer() {
            return null;
        }

        @Override
        public ChunkSource getChunkSource() {
            return chunkSource;
        }

        @Override
        public void levelEvent(Player player, int type, BlockPos pos, int data) {}

        @Override
        public void gameEvent(Holder<GameEvent> event, Vec3 pos, GameEvent.Context context) {}

        @Override
        public List<? extends Player> players() {
            return List.of();
        }

        @Override
        public Holder<Biome> getUncachedNoiseBiome(int x, int y, int z) {
            return Holder.direct(null);
        }

        @Override
        public RegistryAccess registryAccess() {
            return access;
        }

        @Override
        public FeatureFlagSet enabledFeatures() {
            return FeatureFlags.VANILLA_SET;
        }

        @Override
        public float getShade(Direction direction, boolean shade) {
            return 1.0F;
        }

        @Override
        public BiomeManager getBiomeManager() {
            return new BiomeManager(this, 0L);
        }

        @Override
        public List<Entity> getEntities(Entity entity, AABB area, Predicate<? super Entity> predicate) {
            return List.of();
        }

        @Override
        public <T extends Entity> List<T> getEntities(
                EntityTypeTest<Entity, T> entityTypeTest, AABB area, Predicate<? super T> predicate) {
            return List.of();
        }
    }

    private static final class StubWritableLevelData implements WritableLevelData {
        private final GameRules gameRules = new GameRules();
        private BlockPos spawnPos = BlockPos.ZERO;
        private float spawnAngle = 0.0F;

        @Override
        public void setSpawn(BlockPos spawnPos, float spawnAngle) {
            this.spawnPos = spawnPos;
            this.spawnAngle = spawnAngle;
        }

        @Override
        public BlockPos getSpawnPos() {
            return spawnPos;
        }

        @Override
        public float getSpawnAngle() {
            return spawnAngle;
        }

        @Override
        public long getGameTime() {
            return 100L;
        }

        @Override
        public long getDayTime() {
            return 6000L;
        }

        @Override
        public boolean isThundering() {
            return false;
        }

        @Override
        public boolean isRaining() {
            return false;
        }

        @Override
        public void setRaining(boolean isRaining) {}

        @Override
        public boolean isHardcore() {
            return false;
        }

        @Override
        public GameRules getGameRules() {
            return gameRules;
        }

        @Override
        public Difficulty getDifficulty() {
            return Difficulty.NORMAL;
        }

        @Override
        public boolean isDifficultyLocked() {
            return false;
        }
    }
}
