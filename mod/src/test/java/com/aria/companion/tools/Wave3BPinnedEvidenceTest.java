package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.planning.AdventurePlanningService;
import com.aria.companion.planning.tools.DefaultPlanningToolExecutor;
import com.aria.companion.planning.verification.RouteProposalAdmissionValidator;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.CompanionGesture;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.PlanningMemoryPort.HomeCoordinate;
import com.aria.companion.protocol.PlanningToolExecutorPort.PlanningLoopConfig;
import com.aria.companion.protocol.SessionProposalState;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnEvidenceProvider;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.TurnPlanningProvider;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.providers.SessionCredentialStore;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Independent Wave 3B end-to-end verification of pinned crosshair evidence continuity across:
 * {@link AriaBridgeService} -> {@link DefaultTurnEvidenceProvider} -> {@link AdventurePlanningService}
 * -> {@link JavaTurnRuntime} -> {@link OpenAiCompatibleCloudProvider} -> loopback HTTP wire JSON.
 */
class Wave3BPinnedEvidenceTest {

    private static final String LOOPBACK_API_KEY = "sk-wave3b-pinned-evidence-loopback";
    private static final SessionContext SESSION = new SessionContext(
            "sess-w3b-pinned",
            "save-w3b-pinned",
            "bbbbbbbb-1111-2222-3333-444444444444");

    private final List<AriaBridgeService> services = new ArrayList<>();
    private final List<JavaTurnRuntime> runtimes = new ArrayList<>();
    private final List<OpenAiCompatibleCloudProvider> cloudProviders = new ArrayList<>();
    private final List<LocalModpackKnowledgeService> knowledgeServices = new ArrayList<>();
    private final List<LoopbackServer> servers = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (AriaBridgeService service : services) {
            try {
                service.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
        }
        services.clear();
        for (JavaTurnRuntime runtime : runtimes) {
            try {
                runtime.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
        }
        runtimes.clear();
        for (OpenAiCompatibleCloudProvider cloud : cloudProviders) {
            try {
                cloud.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
        }
        cloudProviders.clear();
        for (LocalModpackKnowledgeService knowledge : knowledgeServices) {
            try {
                knowledge.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
        }
        knowledgeServices.clear();
        for (LoopbackServer server : servers) {
            server.close();
        }
        servers.clear();
    }

    @Test
    void livePinnedEntityStaysSubjectAcrossEvidencePlanningAndCloudWireWhenCrosshairMovedToCow()
            throws Exception {
        long fixedNowMs = 1_765_900_010_000L;
        LongSupplier clock = () -> fixedNowMs;

        LoopbackServer http = new LoopbackServer();
        servers.add(http);
        Harness harness = createHarness(http.baseUrl(), clock);

        PerceivedObjectSnapshot pinnedCreatureA = livePinnedCreatureSnapshot(
                "astral_fauna:void_stalker",
                "虚空潜行者",
                "astral_fauna",
                28.0D,
                30.0D,
                PerceivedObjectSnapshot.AGGRESSION_CURRENTLY_AGGRESSIVE);
        PerceivedObjectSnapshot crosshairCowB = livePinnedCreatureSnapshot(
                "minecraft:cow",
                "牛",
                "minecraft",
                10.0D,
                10.0D,
                PerceivedObjectSnapshot.AGGRESSION_PASSIVE);

        PinnedCrosshairTarget pinA = new PinnedCrosshairTarget(
                PerceivedObjectKind.ENTITY,
                "astral_fauna:void_stalker",
                "虚空潜行者",
                "astral_fauna",
                14.0D,
                64.0D,
                18.0D,
                true,
                7.5D,
                fixedNowMs - 1_200L,
                "pinned creature A while player later looked at cow B");

        harness.nextCaptureSupplier.set(incomingPin -> {
            assertNotNull(incomingPin);
            assertEquals("astral_fauna:void_stalker", incomingPin.registryId());
            // Reconciled TurnGameContextCapture preserves pinned A even though crosshair moved to minecraft:cow B.
            TurnGameContextCapture ctx = emptyHandContext(
                    fixedNowMs,
                    "entity",
                    pinnedCreatureA.registryId(),
                    pinnedCreatureA.displayName(),
                    pinnedCreatureA,
                    "astral_fauna:void_steppe");
            return new GameThreadBridge.TurnServerCaptureResult(
                    GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA),
                    ctx,
                    pinA,
                    List.of(pinnedCreatureA, crosshairCowB));
        });

        harness.ui.replyLatch = new CountDownLatch(1);
        harness.service.sendMessage("这个生物危险吗？", false, pinA);
        assertTrue(harness.ui.replyLatch.await(5, TimeUnit.SECONDS), "Cloud reply must complete");
        assertTrue(harness.ui.errors.isEmpty(), () -> "Unexpected UI error: " + harness.ui.errors);

        // 1. DefaultTurnEvidenceProvider saw pinned A (not B) and emitted A in perceivedObjects.
        KnowledgeEvidenceBundle bundle = harness.lastEvidenceBundle.get();
        assertNotNull(bundle);
        assertEquals("astral_fauna:void_stalker", bundle.resolvedSubjectId());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, bundle.dataFreshness().status());
        assertFalse(bundle.perceivedObjects().isEmpty());
        assertTrue(bundle.perceivedObjects().stream()
                .anyMatch(p -> "astral_fauna:void_stalker".equals(p.registryId())));
        assertTrue(bundle.perceivedObjects().stream()
                .noneMatch(p -> "minecraft:cow".equals(p.registryId())),
                "Crosshair cow B must not replace pinned void_stalker A in perceived_objects");

        // 2. Real AdventurePlanningService.preparePlanningTurn saw reconciled A in both gameContext and evidence.
        TurnGameContextCapture planningCtx = harness.lastPlanningGameContext.get();
        KnowledgeEvidenceBundle planningBundle = harness.lastPlanningKnowledgeBundle.get();
        PlanningTurnBundle planningOut = harness.lastPlanningResult.get();
        assertNotNull(planningCtx);
        assertNotNull(planningBundle);
        assertNotNull(planningOut);
        assertEquals("astral_fauna:void_stalker", planningCtx.targetedObjectPerception().registryId());
        assertTrue(planningBundle.perceivedObjects().stream()
                .anyMatch(p -> "astral_fauna:void_stalker".equals(p.registryId())));
        assertFalse(planningOut.planningActive(), "Direct creature danger question stays on J3 path");

        // 3. Outgoing cloud wire JSON contains pinned_target A and knowledge_evidence.perceived_objects A (never B).
        assertEquals(1, http.capturedRequests.size());
        JsonObject wire = extractUserContext(http.capturedRequests.get(0));
        assertTrue(wire.has("pinned_target"), "Wire payload must contain pinned_target");
        JsonObject wirePin = wire.getAsJsonObject("pinned_target");
        assertEquals("astral_fauna:void_stalker", wirePin.get("registry_id").getAsString());
        assertEquals("ENTITY", wirePin.get("kind").getAsString());

        JsonObject wireEvidence = wire.getAsJsonObject("knowledge_evidence");
        assertEquals("astral_fauna:void_stalker", wireEvidence.get("resolved_subject_id").getAsString());
        JsonArray wirePerceived = wireEvidence.getAsJsonArray("perceived_objects");
        assertFalse(wirePerceived.isEmpty());
        assertTrue(containsRegistryId(wirePerceived, "astral_fauna:void_stalker"));
        assertFalse(containsRegistryId(wirePerceived, "minecraft:cow"),
                "Wire perceived_objects must never swap pinned A to crosshair cow B");
        JsonObject firstPerceived = wirePerceived.get(0).getAsJsonObject();
        assertEquals(PerceivedObjectSnapshot.AGGRESSION_CURRENTLY_AGGRESSIVE,
                firstPerceived.get("behavior_or_aggression_state").getAsString());
        assertEquals(28.0D, firstPerceived.get("health").getAsDouble(), 0.01D);
    }

    @Test
    void pastUnverifiablePinnedEntityStaysQualifiedAWithUnknownStateAndNoticeWithoutSwappingToB()
            throws Exception {
        long fixedNowMs = 1_765_900_050_000L;
        LongSupplier clock = () -> fixedNowMs;

        LoopbackServer http = new LoopbackServer();
        servers.add(http);
        Harness harness = createHarness(http.baseUrl(), clock);

        // Pinned creature A despawned/unloaded while player moved crosshair onto minecraft:cow B.
        PerceivedObjectSnapshot pastUnverifiedA = new PerceivedObjectSnapshot(
                PerceivedObjectKind.ENTITY,
                "astral_fauna:void_stalker",
                "astral_fauna",
                "虚空潜行者",
                "entity.astral_fauna.void_stalker",
                ModOwnershipResolution.inferred("astral_fauna", "Astral Fauna", "1.21.1", "neoforge", "test"),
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
                List.of("pinned_target_unverified_now", "past_observation", "realtime_state_unknown"));

        PinnedCrosshairTarget pastPinA = new PinnedCrosshairTarget(
                PerceivedObjectKind.ENTITY,
                "astral_fauna:void_stalker",
                "虚空潜行者",
                "astral_fauna",
                40.0D,
                64.0D,
                40.0D,
                true,
                32.0D,
                fixedNowMs - 15_000L,
                "pinned_target_unverified_now");

        PerceivedObjectSnapshot cowB = livePinnedCreatureSnapshot(
                "minecraft:cow",
                "牛",
                "minecraft",
                10.0D,
                10.0D,
                PerceivedObjectSnapshot.AGGRESSION_PASSIVE);

        harness.nextCaptureSupplier.set(incomingPin -> new GameThreadBridge.TurnServerCaptureResult(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA),
                emptyHandContext(
                        fixedNowMs,
                        "entity",
                        pastUnverifiedA.registryId(),
                        pastUnverifiedA.displayName(),
                        pastUnverifiedA,
                        "minecraft:plains"),
                pastPinA,
                List.of(cowB)));

        harness.ui.replyLatch = new CountDownLatch(1);
        harness.service.sendMessage("这个生物危险吗？", false, pastPinA);
        assertTrue(harness.ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertTrue(harness.ui.errors.isEmpty(), () -> "Unexpected UI error: " + harness.ui.errors);

        // 1. Evidence marks A with honest unknown markers and notice, never swapping to cow B.
        KnowledgeEvidenceBundle bundle = harness.lastEvidenceBundle.get();
        assertNotNull(bundle);
        assertEquals("astral_fauna:void_stalker", bundle.resolvedSubjectId());
        assertNotEquals(EvidenceStatus.VERIFIED_CURRENT, bundle.dataFreshness().status());
        assertFalse(bundle.perceivedObjects().isEmpty());
        PerceivedObjectSnapshot perceivedA = bundle.perceivedObjects().get(0);
        assertEquals("astral_fauna:void_stalker", perceivedA.registryId());
        assertNull(perceivedA.health());
        assertEquals(PerceivedObjectSnapshot.AGGRESSION_UNKNOWN, perceivedA.behaviorOrAggressionState());
        assertTrue(perceivedA.unknownFields().contains("pinned_target_unverified_now"));
        assertTrue(perceivedA.unknownFields().contains("past_observation"));
        assertTrue(bundle.unknownReasons().contains("pinned_target_unverified_now"),
                () -> "Expected pinned_target_unverified_now in " + bundle.unknownReasons());
        assertFalse(bundle.contextNotices().isEmpty(), "Expected honest context notice for unverified pin");
        assertTrue(bundle.perceivedObjects().stream()
                .noneMatch(p -> "minecraft:cow".equals(p.registryId())));

        // 2. Planning receives unverified A cleanly.
        assertEquals("astral_fauna:void_stalker",
                harness.lastPlanningGameContext.get().targetedObjectPerception().registryId());

        // 3. Wire JSON preserves past/unverifiable A with UNKNOWN status & contextNotice, never B.
        assertEquals(1, http.capturedRequests.size());
        JsonObject wire = extractUserContext(http.capturedRequests.get(0));
        assertEquals("astral_fauna:void_stalker",
                wire.getAsJsonObject("pinned_target").get("registry_id").getAsString());

        JsonObject wireEvidence = wire.getAsJsonObject("knowledge_evidence");
        assertEquals("astral_fauna:void_stalker", wireEvidence.get("resolved_subject_id").getAsString());
        assertNotEquals("VERIFIED_CURRENT",
                wireEvidence.getAsJsonObject("freshness").get("status").getAsString());
        assertFalse(wireEvidence.getAsJsonArray("context_notices").isEmpty());
        assertTrue(containsString(wireEvidence.getAsJsonArray("unknown_reasons"), "pinned_target_unverified_now"));

        JsonArray wirePerceived = wireEvidence.getAsJsonArray("perceived_objects");
        assertTrue(containsRegistryId(wirePerceived, "astral_fauna:void_stalker"));
        assertFalse(containsRegistryId(wirePerceived, "minecraft:cow"));
        JsonObject wireA = wirePerceived.get(0).getAsJsonObject();
        assertTrue(!wireA.has("health") || wireA.get("health").isJsonNull(),
                "Past/unverified entity health must remain absent/null on wire");
        assertEquals(PerceivedObjectSnapshot.AGGRESSION_UNKNOWN,
                wireA.get("behavior_or_aggression_state").getAsString());
        assertTrue(containsString(wireA.getAsJsonArray("unknown_fields"), "pinned_target_unverified_now"));
        assertTrue(containsString(wireA.getAsJsonArray("unknown_fields"), "past_observation"));
    }

    @Test
    void explicitItemRecipeAndHeldItemQueriesPreservedCleanlyEvenWhenPinned() throws Exception {
        long fixedNowMs = 1_765_900_090_000L;
        LongSupplier clock = () -> fixedNowMs;

        LoopbackServer http = new LoopbackServer();
        servers.add(http);
        Harness harness = createHarness(http.baseUrl(), clock);

        PerceivedObjectSnapshot pinnedCreatureA = livePinnedCreatureSnapshot(
                "astral_fauna:void_stalker",
                "虚空潜行者",
                "astral_fauna",
                25.0D,
                30.0D,
                PerceivedObjectSnapshot.AGGRESSION_HOSTILE_TYPE_IDLE);
        PinnedCrosshairTarget pinA = new PinnedCrosshairTarget(
                PerceivedObjectKind.ENTITY,
                "astral_fauna:void_stalker",
                "虚空潜行者",
                "astral_fauna",
                12.0D,
                64.0D,
                12.0D,
                true,
                6.0D,
                fixedNowMs - 500L,
                "pinned creature while asking recipe or held item");

        ItemStackData heldWand = ItemStackData.of(
                "lumina_flora:starlight_wand", "星光法杖", 1, 0, 0, List.of(), Map.of());
        PerceivedObjectSnapshot heldWandSnapshot = new PerceivedObjectSnapshot(
                PerceivedObjectKind.ITEM,
                "lumina_flora:starlight_wand",
                "lumina_flora",
                "星光法杖",
                "item.lumina_flora.starlight_wand",
                ModOwnershipResolution.inferred("lumina_flora", "Lumina Flora", "1.21.1", "neoforge", "test"),
                List.of(),
                1,
                0,
                0,
                List.of("Channels twilight pollen"),
                Map.of(),
                "",
                "",
                null,
                null,
                "",
                EvidenceStatus.VERIFIED_CURRENT,
                1,
                List.of());

        // Turn 1: explicit item recipe query "minecraft:iron_sword 怎么合成？" while pinA is bound.
        harness.nextCaptureSupplier.set(incomingPin -> {
            TurnGameContextCapture ctx = new TurnGameContextCapture(
                    MainHandCaptureResult.of(heldWand.toHeldItemSnapshot(), "minecraft:overworld", fixedNowMs),
                    null,
                    List.of(),
                    List.of(heldWand),
                    EvidenceStatus.VERIFIED_CURRENT,
                    "entity",
                    pinnedCreatureA.registryId(),
                    pinnedCreatureA.displayName(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    fixedNowMs,
                    "minecraft:overworld",
                    List.of(),
                    heldWandSnapshot,
                    pinnedCreatureA,
                    "minecraft:plains");
            return new GameThreadBridge.TurnServerCaptureResult(
                    GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA),
                    ctx,
                    pinA,
                    List.of(pinnedCreatureA));
        });

        harness.ui.replyLatch = new CountDownLatch(1);
        harness.service.sendMessage("minecraft:iron_sword 怎么合成？", false, pinA);
        assertTrue(harness.ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertTrue(harness.ui.errors.isEmpty(), () -> "Unexpected UI error: " + harness.ui.errors);

        KnowledgeEvidenceBundle recipeBundle = harness.lastEvidenceBundle.get();
        assertNotNull(recipeBundle);
        assertEquals("CRAFTING_RECIPE", recipeBundle.queryKind());
        assertEquals("minecraft:iron_sword", recipeBundle.resolvedSubjectId());
        assertFalse(recipeBundle.recipes().isEmpty(), "Expected iron_sword recipe even while creature is pinned");
        assertEquals("minecraft:iron_sword", recipeBundle.recipes().get(0).recipeId());
        assertFalse(harness.lastPlanningResult.get().planningActive());

        JsonObject recipeWire = extractUserContext(http.capturedRequests.get(0));
        JsonObject recipeEvidence = recipeWire.getAsJsonObject("knowledge_evidence");
        assertEquals("CRAFTING_RECIPE", recipeEvidence.get("query_kind").getAsString());
        assertEquals("minecraft:iron_sword", recipeEvidence.get("resolved_subject_id").getAsString());
        assertFalse(recipeEvidence.getAsJsonArray("recipes").isEmpty());

        // Turn 2: hand-focused query "我手里这是什么？" (unpinned AND with pin context present -> hand item wins).
        harness.nextCaptureSupplier.set(incomingPin -> {
            assertNull(incomingPin, "Unpinned held-item query sends null pinnedTarget");
            TurnGameContextCapture ctx = new TurnGameContextCapture(
                    MainHandCaptureResult.of(heldWand.toHeldItemSnapshot(), "minecraft:overworld", fixedNowMs + 100L),
                    null,
                    List.of(),
                    List.of(heldWand),
                    EvidenceStatus.VERIFIED_CURRENT,
                    "entity",
                    pinnedCreatureA.registryId(),
                    pinnedCreatureA.displayName(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    fixedNowMs + 100L,
                    "minecraft:overworld",
                    List.of(),
                    heldWandSnapshot,
                    pinnedCreatureA,
                    "minecraft:plains");
            return new GameThreadBridge.TurnServerCaptureResult(
                    GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA),
                    ctx,
                    null,
                    List.of(pinnedCreatureA));
        });

        harness.ui.replyLatch = new CountDownLatch(1);
        harness.service.sendMessage("我手里这是什么？", false);
        assertTrue(harness.ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertTrue(harness.ui.errors.isEmpty());

        KnowledgeEvidenceBundle heldBundle = harness.lastEvidenceBundle.get();
        assertNotNull(heldBundle);
        assertEquals("HELD_ITEM", heldBundle.queryKind());
        assertEquals("lumina_flora:starlight_wand", heldBundle.resolvedSubjectId());
        assertTrue(heldBundle.perceivedObjects().stream()
                .anyMatch(p -> "lumina_flora:starlight_wand".equals(p.registryId())));

        JsonObject heldWire = extractUserContext(http.capturedRequests.get(1));
        JsonObject heldEvidence = heldWire.getAsJsonObject("knowledge_evidence");
        assertEquals("HELD_ITEM", heldEvidence.get("query_kind").getAsString());
        assertEquals("lumina_flora:starlight_wand", heldEvidence.get("resolved_subject_id").getAsString());
        assertTrue(containsRegistryId(heldEvidence.getAsJsonArray("perceived_objects"), "lumina_flora:starlight_wand"));

        // Also confirm explicit held-item question "我手里这是什么？" STILL resolves main-hand item even if a pin is passed!
        harness.nextCaptureSupplier.set(incomingPin -> {
            assertEquals("astral_fauna:void_stalker", incomingPin.registryId());
            TurnGameContextCapture ctx = new TurnGameContextCapture(
                    MainHandCaptureResult.of(heldWand.toHeldItemSnapshot(), "minecraft:overworld", fixedNowMs + 200L),
                    null,
                    List.of(),
                    List.of(heldWand),
                    EvidenceStatus.VERIFIED_CURRENT,
                    "entity",
                    pinnedCreatureA.registryId(),
                    pinnedCreatureA.displayName(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    fixedNowMs + 200L,
                    "minecraft:overworld",
                    List.of(),
                    heldWandSnapshot,
                    pinnedCreatureA,
                    "minecraft:plains");
            return new GameThreadBridge.TurnServerCaptureResult(
                    GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA),
                    ctx,
                    pinA,
                    List.of(pinnedCreatureA));
        });

        harness.ui.replyLatch = new CountDownLatch(1);
        harness.service.sendMessage("我手里这是什么？", false, pinA);
        assertTrue(harness.ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals("HELD_ITEM", harness.lastEvidenceBundle.get().queryKind());
        assertEquals("lumina_flora:starlight_wand", harness.lastEvidenceBundle.get().resolvedSubjectId());
        assertEquals("lumina_flora:starlight_wand",
                extractUserContext(http.capturedRequests.get(2))
                        .getAsJsonObject("knowledge_evidence")
                        .get("resolved_subject_id")
                        .getAsString());
    }

    @Test
    void nonDeicticAndHeldDangerQuestionsNeverRouteToCrosshairUnknownWhilePositiveSightControlsDo()
            throws Exception {
        long fixedNowMs = 1_765_900_120_000L;
        LongSupplier clock = () -> fixedNowMs;

        LoopbackServer http = new LoopbackServer();
        servers.add(http);
        Harness harness = createHarness(http.baseUrl(), clock);

        List<String> negativeControls = List.of(
                "How do I fight the ender dragon with iron gear?",
                "Is it safe to build a base in the nether?",
                "这个模组有什么危险的怪物？",
                "僵尸和骷髅哪个怪物更危险？",
                "这个地方安全吗？",
                "手里这个安全吗？",
                "我手里这个安全吗？",
                "Wait, is the nether safe?");

        harness.nextCaptureSupplier.set(incomingPin -> new GameThreadBridge.TurnServerCaptureResult(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA),
                emptyHandContext(fixedNowMs, "none", "", "", null, "minecraft:plains"),
                null,
                List.of()));

        for (String question : negativeControls) {
            harness.ui.replyLatch = new CountDownLatch(1);
            harness.service.sendMessage(question, false);
            assertTrue(harness.ui.replyLatch.await(5, TimeUnit.SECONDS),
                    () -> "Expected reply for negative control: " + question);
            assertTrue(harness.ui.errors.isEmpty(),
                    () -> "Unexpected UI error for " + question + ": " + harness.ui.errors);

            KnowledgeEvidenceBundle bundle = harness.lastEvidenceBundle.get();
            assertNotNull(bundle, () -> "Bundle missing for " + question);
            assertNotEquals(EvidenceStatus.UNKNOWN, bundle.dataFreshness().status(),
                    () -> "Negative control must not route to crosshair UNKNOWN: " + question);
            assertFalse(bundle.unknownReasons().contains("no_crosshair_target"),
                    () -> "Negative control must not emit no_crosshair_target: " + question);
            assertFalse(bundle.unknownReasons().contains("crosshair_target"),
                    () -> "Negative control must not emit crosshair_target: " + question);
            assertTrue(bundle.perceivedObjects().isEmpty(),
                    () -> "Negative control must not inject sight perceivedObjects: " + question);
            assertTrue(bundle.contextNotices().stream()
                    .noneMatch(n -> n.contains("nearby_entities_in_view")
                            || n.contains("当前视线近距射线")
                            || n.contains("无法识别目标或判断危险性")),
                    () -> "Negative control emitted unexpected sight notice for " + question + ": "
                            + bundle.contextNotices());
        }

        // Also verify "我手里这个安全吗？" resolves held item cleanly when an item IS held.
        ItemStackData heldWand = ItemStackData.of(
                "lumina_flora:starlight_wand", "星光法杖", 1, 0, 0, List.of(), Map.of());
        PerceivedObjectSnapshot heldWandSnapshot = new PerceivedObjectSnapshot(
                PerceivedObjectKind.ITEM,
                "lumina_flora:starlight_wand",
                "lumina_flora",
                "星光法杖",
                "item.lumina_flora.starlight_wand",
                ModOwnershipResolution.inferred("lumina_flora", "Lumina Flora", "1.21.1", "neoforge", "test"),
                List.of(),
                1,
                0,
                0,
                List.of(),
                Map.of(),
                "",
                "",
                null,
                null,
                "",
                EvidenceStatus.VERIFIED_CURRENT,
                1,
                List.of());
        harness.nextCaptureSupplier.set(incomingPin -> {
            TurnGameContextCapture ctx = new TurnGameContextCapture(
                    MainHandCaptureResult.of(heldWand.toHeldItemSnapshot(), "minecraft:overworld", fixedNowMs),
                    null,
                    List.of(),
                    List.of(heldWand),
                    EvidenceStatus.VERIFIED_CURRENT,
                    "none",
                    "",
                    "",
                    null,
                    null,
                    null,
                    null,
                    null,
                    fixedNowMs,
                    "minecraft:overworld",
                    List.of(),
                    heldWandSnapshot,
                    null,
                    "minecraft:plains");
            return new GameThreadBridge.TurnServerCaptureResult(
                    GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA),
                    ctx,
                    null,
                    List.of());
        });
        harness.ui.replyLatch = new CountDownLatch(1);
        harness.service.sendMessage("我手里这个安全吗？", false);
        assertTrue(harness.ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals("HELD_ITEM", harness.lastEvidenceBundle.get().queryKind());
        assertEquals("lumina_flora:starlight_wand", harness.lastEvidenceBundle.get().resolvedSubjectId());
        assertFalse(harness.lastEvidenceBundle.get().unknownReasons().contains("no_crosshair_target"));

        // Positive controls STILL route to sight-target evidence when target is present.
        PerceivedObjectSnapshot targetMob = livePinnedCreatureSnapshot(
                "astral_fauna:void_stalker",
                "虚空潜行者",
                "astral_fauna",
                24.0D,
                30.0D,
                PerceivedObjectSnapshot.AGGRESSION_HOSTILE_TYPE_IDLE);
        harness.nextCaptureSupplier.set(incomingPin -> new GameThreadBridge.TurnServerCaptureResult(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA),
                emptyHandContext(
                        fixedNowMs,
                        "entity",
                        targetMob.registryId(),
                        targetMob.displayName(),
                        targetMob,
                        "minecraft:plains"),
                null,
                List.of()));

        for (String entityPositive : List.of(
                "这个生物危险吗？",
                "Is this creature dangerous?",
                "这只怪危险吗？")) {
            harness.ui.replyLatch = new CountDownLatch(1);
            harness.service.sendMessage(entityPositive, false);
            assertTrue(harness.ui.replyLatch.await(5, TimeUnit.SECONDS));
            assertTrue(harness.ui.errors.isEmpty());
            KnowledgeEvidenceBundle bundle = harness.lastEvidenceBundle.get();
            assertEquals("ENTITY_BEHAVIOR", bundle.queryKind(), entityPositive);
            assertEquals("astral_fauna:void_stalker", bundle.resolvedSubjectId(), entityPositive);
            assertTrue(bundle.perceivedObjects().stream()
                    .anyMatch(p -> "astral_fauna:void_stalker".equals(p.registryId())), entityPositive);
        }

        PerceivedObjectSnapshot targetBlock = new PerceivedObjectSnapshot(
                PerceivedObjectKind.BLOCK,
                "lumina_flora:star_altar",
                "lumina_flora",
                "星坛",
                "block.lumina_flora.star_altar",
                ModOwnershipResolution.inferred("lumina_flora", "Lumina Flora", "1.21.1", "neoforge", "test"),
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
                List.of());
        harness.nextCaptureSupplier.set(incomingPin -> new GameThreadBridge.TurnServerCaptureResult(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA),
                emptyHandContext(
                        fixedNowMs,
                        "block",
                        targetBlock.registryId(),
                        targetBlock.displayName(),
                        targetBlock,
                        "minecraft:plains"),
                null,
                List.of()));
        harness.ui.replyLatch = new CountDownLatch(1);
        harness.service.sendMessage("眼前这个方块安全吗？", false);
        assertTrue(harness.ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertTrue(harness.ui.errors.isEmpty());
        KnowledgeEvidenceBundle blockBundle = harness.lastEvidenceBundle.get();
        assertEquals("IDENTIFY_OBJECT", blockBundle.queryKind());
        assertEquals("lumina_flora:star_altar", blockBundle.resolvedSubjectId());
        assertTrue(blockBundle.perceivedObjects().stream()
                .anyMatch(p -> "lumina_flora:star_altar".equals(p.registryId())));

        // Verify all 4 positive controls route to crosshair UNKNOWN with non-contradictory notice when targetKind == "none".
        harness.nextCaptureSupplier.set(incomingPin -> new GameThreadBridge.TurnServerCaptureResult(
                GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA),
                emptyHandContext(fixedNowMs, "none", "", "", null, "minecraft:plains"),
                null,
                List.of()));
        for (String positive : List.of(
                "这个生物危险吗？",
                "Is this creature dangerous?",
                "这只怪危险吗？",
                "眼前这个方块安全吗？")) {
            harness.ui.replyLatch = new CountDownLatch(1);
            harness.service.sendMessage(positive, false);
            assertTrue(harness.ui.replyLatch.await(5, TimeUnit.SECONDS));
            KnowledgeEvidenceBundle bundle = harness.lastEvidenceBundle.get();
            assertEquals(EvidenceStatus.UNKNOWN, bundle.dataFreshness().status(), positive);
            assertTrue(bundle.unknownReasons().contains("no_crosshair_target"), positive);
            assertTrue(bundle.contextNotices().stream().anyMatch(n ->
                    n.contains("当前没有固定锁定目标") && n.contains("nearby_entities_in_view")),
                    () -> "Expected non-contradictory notice for " + positive + ", got " + bundle.contextNotices());
            assertTrue(bundle.contextNotices().stream().noneMatch(n ->
                    n.contains("无法识别目标或判断危险性") || n.contains("当前未锁定或对准任何目标")),
                    () -> "Must not emit contradictory notice for " + positive + ", got " + bundle.contextNotices());
        }
    }

    @Test
    void distantConeMobWithNoCrosshairTargetEmitsNonContradictoryNoticeAndWireNearbyCandidates()
            throws Exception {
        long fixedNowMs = 1_765_900_160_000L;
        LongSupplier clock = () -> fixedNowMs;

        LoopbackServer http = new LoopbackServer();
        servers.add(http);
        Harness harness = createHarness(http.baseUrl(), clock);

        PerceivedObjectSnapshot distantMob10Blocks = livePinnedCreatureSnapshot(
                "astral_fauna:void_stalker",
                "虚空潜行者",
                "astral_fauna",
                30.0D,
                30.0D,
                PerceivedObjectSnapshot.AGGRESSION_HOSTILE_TYPE_IDLE);

        harness.nextCaptureSupplier.set(incomingPin -> {
            assertNull(incomingPin);
            return new GameThreadBridge.TurnServerCaptureResult(
                    GameThreadBridge.CompanionPresenceResult.present(PlanningCompanionId.ARIA),
                    emptyHandContext(fixedNowMs, "none", "", "", null, "minecraft:plains"),
                    null,
                    List.of(distantMob10Blocks));
        });

        harness.ui.replyLatch = new CountDownLatch(1);
        harness.service.sendMessage("这只怪危险吗？", false);
        assertTrue(harness.ui.replyLatch.await(5, TimeUnit.SECONDS));
        assertTrue(harness.ui.errors.isEmpty(), () -> "Unexpected UI error: " + harness.ui.errors);

        KnowledgeEvidenceBundle bundle = harness.lastEvidenceBundle.get();
        assertNotNull(bundle);
        assertEquals(EvidenceStatus.UNKNOWN, bundle.dataFreshness().status());
        assertTrue(bundle.unknownReasons().contains("no_crosshair_target"));
        assertTrue(bundle.perceivedObjects().isEmpty());
        assertTrue(bundle.contextNotices().stream().anyMatch(n ->
                n.contains("当前没有固定锁定目标")
                        && n.contains("nearby_entities_in_view")
                        && n.contains("未锁定的候选实体")),
                () -> "Expected unpinned nearby candidate notice, got " + bundle.contextNotices());
        assertTrue(bundle.contextNotices().stream().noneMatch(n ->
                n.contains("无法识别目标或判断危险性") || n.contains("当前未锁定或对准任何目标")),
                () -> "Must never emit contradictory phrasing, got " + bundle.contextNotices());

        assertEquals(1, http.capturedRequests.size());
        JsonObject wire = extractUserContext(http.capturedRequests.get(0));
        assertFalse(wire.has("pinned_target"));
        assertTrue(wire.has("nearby_entities_in_view"),
                "Wire payload must include distant forward-cone nearby_entities_in_view");
        assertTrue(containsRegistryId(wire.getAsJsonArray("nearby_entities_in_view"), "astral_fauna:void_stalker"));

        JsonObject wireEvidence = wire.getAsJsonObject("knowledge_evidence");
        assertEquals("UNKNOWN", wireEvidence.getAsJsonObject("freshness").get("status").getAsString());
        JsonArray wireNotices = wireEvidence.getAsJsonArray("context_notices");
        assertTrue(wireNotices.size() > 0);
        boolean foundNonContradictoryNotice = false;
        for (JsonElement elem : wireNotices) {
            String notice = elem.getAsString();
            assertFalse(notice.contains("无法识别目标或判断危险性"),
                    () -> "Wire notice must not contain contradictory text: " + notice);
            if (notice.contains("nearby_entities_in_view") && notice.contains("当前没有固定锁定目标")) {
                foundNonContradictoryNotice = true;
            }
        }
        assertTrue(foundNonContradictoryNotice, "Wire notices must explain unpinned nearby_entities_in_view");
    }

    // -------------------------------------------------------------------------
    // Harness & Helpers
    // -------------------------------------------------------------------------

    private Harness createHarness(String baseUrl, LongSupplier clock) {
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L,
                clock.getAsLong(),
                List.of(
                        new ItemIdentity("minecraft:iron_sword", "minecraft", "iron_sword", "铁剑", "", List.of(), true),
                        new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "铁锭", "", List.of("c:ingots/iron"), true),
                        new ItemIdentity("minecraft:stick", "minecraft", "stick", "木棍", "", List.of(), true),
                        new ItemIdentity("lumina_flora:starlight_wand", "lumina_flora", "starlight_wand", "星光法杖", "", List.of(), true)),
                Map.of("c:ingots/iron", List.of("minecraft:iron_ingot")),
                List.of(new RecipeRecord(
                        "minecraft:iron_sword",
                        "minecraft:crafting_shaped",
                        "minecraft",
                        "equipment",
                        RecipeSupportLevel.SUPPORTED,
                        List.of(
                                RecipeIngredientSpec.item(0, "minecraft:iron_ingot", "铁锭", 2),
                                RecipeIngredientSpec.item(1, "minecraft:stick", "木棍", 1)),
                        List.of(RecipeOutputSpec.of("minecraft:iron_sword", "铁剑", 1)),
                        false,
                        false,
                        List.of(),
                        "minecraft_recipe_manager")),
                List.of(),
                true,
                List.of(),
                List.of()));
        knowledgeServices.add(knowledge);

        DefaultInformationVisibilityPolicy visibilityPolicy = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventoryService = new SaveScopedInventoryService(clock, visibilityPolicy);
        SaveScopedExplorationService explorationService = new SaveScopedExplorationService(clock, visibilityPolicy);
        DefaultExternalKnowledgeLookupService externalLookupService = new DefaultExternalKnowledgeLookupService();
        NoOpPlanningMemoryPort memoryPort = new NoOpPlanningMemoryPort();

        DefaultTurnEvidenceProvider realEvidence = new DefaultTurnEvidenceProvider(
                knowledge, inventoryService, visibilityPolicy, null, externalLookupService, explorationService);
        AdventurePlanningService realPlanning = new AdventurePlanningService(
                knowledge,
                inventoryService,
                visibilityPolicy,
                memoryPort,
                clock,
                16,
                24,
                3,
                16_384,
                explorationService,
                externalLookupService,
                new DefaultPlanningToolExecutor(
                        knowledge,
                        inventoryService,
                        explorationService,
                        externalLookupService,
                        visibilityPolicy,
                        ExternalKnowledgeRetrievalPort.UNAVAILABLE,
                        PlanningLoopConfig.defaults()),
                new RouteProposalAdmissionValidator(knowledge, inventoryService, explorationService, visibilityPolicy),
                null);

        AtomicReference<KnowledgeEvidenceBundle> lastEvidenceBundle = new AtomicReference<>();
        AtomicReference<TurnGameContextCapture> lastPlanningCtx = new AtomicReference<>();
        AtomicReference<KnowledgeEvidenceBundle> lastPlanningKnowledge = new AtomicReference<>();
        AtomicReference<PlanningTurnBundle> lastPlanningResult = new AtomicReference<>();

        TurnEvidenceProvider spyEvidence = (session, msg, ctx) -> {
            KnowledgeEvidenceBundle bundle = realEvidence.resolveEvidence(session, msg, ctx);
            lastEvidenceBundle.set(bundle);
            return bundle;
        };
        TurnPlanningProvider spyPlanning = new TurnPlanningProvider() {
            @Override
            public PlanningTurnBundle preparePlanningTurn(
                    String requestId,
                    SessionContext session,
                    String playerMessage,
                    TurnGameContextCapture gameContext,
                    KnowledgeEvidenceBundle knowledgeBundle) {
                lastPlanningCtx.set(gameContext);
                lastPlanningKnowledge.set(knowledgeBundle);
                PlanningTurnBundle result = realPlanning.preparePlanningTurn(
                        requestId, session, playerMessage, gameContext, knowledgeBundle);
                lastPlanningResult.set(result);
                return result;
            }

            @Override
            public PlanningMemoryPort memoryPort() {
                return realPlanning.memoryPort();
            }
        };

        SessionCredentialStore creds = new SessionCredentialStore();
        creds.setSessionCredential(LOOPBACK_API_KEY, baseUrl);
        CloudProviderConfig config = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "wave3b-pinned-test", 10_000, 512);
        OpenAiCompatibleCloudProvider cloud = new OpenAiCompatibleCloudProvider(() -> config, creds);
        cloudProviders.add(cloud);

        JavaTurnRuntime runtime = JavaTurnRuntime.forLiveCloud(cloud, 5_000L);
        runtimes.add(runtime);

        CaptureBridge bridge = new CaptureBridge();
        AriaBridgeService service = new AriaBridgeService(runtime, bridge, Runnable::run);
        service.setTurnEvidenceProvider(spyEvidence);
        service.setTurnPlanningProvider(spyPlanning);
        RecordingUi ui = new RecordingUi();
        service.setUiCallback(ui);
        service.onSessionStarted(SESSION);
        services.add(service);

        return new Harness(
                service,
                bridge.captureSupplier,
                ui,
                lastEvidenceBundle,
                lastPlanningCtx,
                lastPlanningKnowledge,
                lastPlanningResult);
    }

    private static PerceivedObjectSnapshot livePinnedCreatureSnapshot(
            String registryId,
            String displayName,
            String namespace,
            double health,
            double maxHealth,
            String aggressionState) {
        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.ENTITY,
                registryId,
                namespace,
                displayName,
                "entity." + registryId.replace(':', '.'),
                ModOwnershipResolution.inferred(namespace, namespace, "1.21.1", "neoforge", "test"),
                List.of(),
                0,
                0,
                0,
                List.of(),
                Map.of(),
                "",
                "",
                health,
                maxHealth,
                aggressionState,
                EvidenceStatus.UNKNOWN,
                null,
                List.of());
    }

    private static TurnGameContextCapture emptyHandContext(
            long capturedAtMs,
            String targetKind,
            String targetId,
            String targetDisplayName,
            PerceivedObjectSnapshot targetSnapshot,
            String biomeId) {
        return new TurnGameContextCapture(
                MainHandCaptureResult.of(HeldItemSnapshot.emptyHand(), "minecraft:overworld", capturedAtMs),
                null,
                List.of(),
                List.of(),
                EvidenceStatus.VERIFIED_CURRENT,
                targetKind,
                targetId,
                targetDisplayName,
                null,
                null,
                null,
                null,
                null,
                capturedAtMs,
                "minecraft:overworld",
                List.of(),
                PerceivedObjectSnapshot.unknown("main_hand_empty"),
                targetSnapshot,
                biomeId);
    }

    private static JsonObject extractUserContext(String rawRequestBody) {
        JsonObject root = JsonParser.parseString(rawRequestBody).getAsJsonObject();
        JsonArray messages = root.getAsJsonArray("messages");
        String userContent = messages.get(messages.size() - 1).getAsJsonObject().get("content").getAsString();
        return JsonParser.parseString(userContent).getAsJsonObject();
    }

    private static boolean containsRegistryId(JsonArray array, String registryId) {
        for (JsonElement element : array) {
            if (element.isJsonObject()
                    && element.getAsJsonObject().has("registry_id")
                    && registryId.equals(element.getAsJsonObject().get("registry_id").getAsString())) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsString(JsonArray array, String needle) {
        if (array == null) {
            return false;
        }
        for (JsonElement element : array) {
            if (element.isJsonPrimitive() && needle.equals(element.getAsString())) {
                return true;
            }
        }
        return false;
    }

    private record Harness(
            AriaBridgeService service,
            AtomicReference<java.util.function.Function<PinnedCrosshairTarget, GameThreadBridge.TurnServerCaptureResult>>
                    nextCaptureSupplier,
            RecordingUi ui,
            AtomicReference<KnowledgeEvidenceBundle> lastEvidenceBundle,
            AtomicReference<TurnGameContextCapture> lastPlanningGameContext,
            AtomicReference<KnowledgeEvidenceBundle> lastPlanningKnowledgeBundle,
            AtomicReference<PlanningTurnBundle> lastPlanningResult) {}

    private static final class CaptureBridge implements GameThreadBridge {
        final AtomicReference<java.util.function.Function<PinnedCrosshairTarget, TurnServerCaptureResult>>
                captureSupplier = new AtomicReference<>();

        @Override
        public void runOnServerThread(Runnable task) {
            if (task != null) {
                task.run();
            }
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            return GameThreadBridge.NO_OP.captureSnapshotAsync(session);
        }

        @Override
        public CompanionPresenceResult checkCompanionPresenceOnServerThread(SessionContext session) {
            return CompanionPresenceResult.present(PlanningCompanionId.ARIA);
        }

        @Override
        public CompletableFuture<TurnServerCaptureResult> captureTurnContextForSendAsync(
                SessionContext session, PinnedCrosshairTarget rawPinnedTarget) {
            var fn = captureSupplier.get();
            assertNotNull(fn, "captureSupplier must be configured for test turn");
            return CompletableFuture.completedFuture(fn.apply(rawPinnedTarget));
        }

        @Override
        public ApplyOutcome applyCompanionActionOnServerThread(
                SessionContext session, AllowedActionType action, String reason) {
            return ApplyOutcome.APPLIED;
        }

        @Override
        public boolean summonOrCallCompanion(SessionContext session) {
            return true;
        }

        @Override
        public void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs) {}

        @Override
        public boolean isSessionStillCurrent(SessionContext session) {
            return SESSION.equals(session);
        }
    }

    private static final class RecordingUi implements DialogueUiCallback {
        volatile CountDownLatch replyLatch = new CountDownLatch(0);
        final List<AriaProtocolModels.CompanionReplyResponse> replies = new CopyOnWriteArrayList<>();
        final List<String> errors = new CopyOnWriteArrayList<>();

        @Override
        public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
            replies.add(reply);
            replyLatch.countDown();
        }

        @Override
        public void onError(String requestId, String errorCode, String userMessage) {
            errors.add(errorCode + ":" + userMessage);
            replyLatch.countDown();
        }

        @Override
        public void onPendingChanged(boolean pending, String requestId) {}

        @Override
        public void onConnectionStateChanged(
                com.aria.companion.protocol.ConnectionState state, String detail) {}

        @Override
        public void onOverheadBubble(String speakerName, String bubbleText, long durationMs) {}

        @Override
        public void onSessionChanged(SessionContext session) {}
    }

    private static final class LoopbackServer implements AutoCloseable {
        private final HttpServer server;
        private final ExecutorService executor = Executors.newCachedThreadPool();
        final List<String> capturedRequests = new CopyOnWriteArrayList<>();

        LoopbackServer() throws IOException {
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            this.server.setExecutor(executor);
            this.server.createContext("/v1/chat/completions", exchange -> {
                try {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    capturedRequests.add(body);
                    String assistantJson = "{\"dialogue\":\"已查看并确认。\",\"overhead_bubble\":\"已查看\"}";
                    String response = "{\"id\":\"w3b-pin\",\"model\":\"wave3b-pinned-test\","
                            + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":"
                            + ProtocolConstants.GSON.toJson(assistantJson)
                            + "},\"finish_reason\":\"stop\"}],"
                            + "\"usage\":{\"prompt_tokens\":60,\"completion_tokens\":20,\"total_tokens\":80}}";
                    byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                    exchange.sendResponseHeaders(200, bytes.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(bytes);
                    }
                } finally {
                    exchange.close();
                }
            });
            this.server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        }

        @Override
        public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    private static final class NoOpPlanningMemoryPort implements PlanningMemoryPort {
        @Override
        public SavePlayerPlanningSnapshot loadSnapshot(SessionContext session) {
            return new SavePlayerPlanningSnapshot(
                    session.saveId(),
                    session.playerUuid(),
                    PlayerPreferenceProfile.empty("aria"),
                    List.of(),
                    null,
                    null,
                    false,
                    "");
        }

        @Override
        public Optional<SessionProposalState> getSessionProposals(SessionContext session) {
            return Optional.empty();
        }

        @Override
        public void recordSessionProposals(SessionContext session, SessionProposalState proposals) {}

        @Override
        public void clearSessionProposals(SessionContext session) {}

        @Override
        public SelectionResolution resolvePlayerSelection(
                SessionContext session, String playerMessage, String explicitRouteIdOrNull) {
            return SelectionResolution.noActiveProposals();
        }

        @Override
        public MemoryMutationOutcome applyGuardedMutation(
                SessionContext session, PendingMemoryMutation mutation, boolean turnStillCurrentAndUninterrupted) {
            return MemoryMutationOutcome.rejected("not_used");
        }

        @Override
        public void onSessionEnded(SessionContext session) {}

        @Override
        public Optional<HomeCoordinate> getHome(SessionContext session) {
            return Optional.empty();
        }

        @Override
        public void setHome(SessionContext session, HomeCoordinate home) {}
    }
}
