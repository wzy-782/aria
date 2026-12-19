package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.mojang.authlib.GameProfile;
import com.mojang.serialization.Lifecycle;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.SystemReport;
import net.minecraft.commands.Commands;
import net.minecraft.core.Holder;
import net.minecraft.core.LayeredRegistryAccess;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.RegistryLayer;
import net.minecraft.server.ReloadableServerResources;
import net.minecraft.server.Services;
import net.minecraft.server.WorldStem;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionSerializer;
import net.minecraft.server.packs.repository.KnownPack;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.CloseableResourceManager;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.debugchart.SampleLogger;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.WorldData;
import net.minecraft.world.level.validation.DirectoryValidator;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Deterministic unit/integration tests for Wave-3 Gap 4a pre-dispatch reload freshness across
 * {@link McRegistrationHooks.AsyncIndexingKnowledgePort}, {@link ModpackKnowledgePort},
 * {@link GameEventCapture}, {@link LocalModpackKnowledgeService}, and
 * {@link DefaultTurnEvidenceProvider}.
 *
 * <p>Uses a real-constructor {@link MinecraftServer} subclass (no {@code sun.misc.Unsafe}),
 * explicit latches/barriers, zero sleeps, and zero wall-clock timing assertions.
 *
 * <p>Note on per-player {@link OnDatapackSyncEvent} login sync: constructing a non-null
 * {@code ServerPlayer} without {@code sun.misc.Unsafe} requires a full {@code ServerLevel}, so
 * per-player login sync with a real {@code FakePlayer} is covered in
 * {@code W3ReloadFreshnessGameTests} ({@code w3_reload_01} when settled with
 * {@code latestKnowledgeCapture != null}, and {@code w3_reload_02} while an incremental
 * {@code activeCaptureSession} is in flight).
 */
class W3ReloadFreshnessCaptureTest {

    private static final SessionContext SESSION =
            new SessionContext("sess-w3-cap", "save-w3-cap", "player-w3-cap");
    private static final String SHIELD_ID = "minecraft:shield";
    private static final String IRON_INGOT = "minecraft:iron_ingot";
    private static final String COPPER_INGOT = "minecraft:copper_ingot";
    private static final String SHIELD_QUERY = "How do I craft minecraft:shield?";
    private static final long LATCH_TIMEOUT_SECONDS = 5L;
    private static final int MAX_INCREMENTAL_DRAIN_STEPS = 128;

    private static final Field ACTIVE_SERVER_FIELD = field("activeServer");
    private static final Field ACTIVE_SESSION_FIELD = field("activeCaptureSession");
    private static final Field ACTIVE_GEN_FIELD = field("activeCaptureGeneration");
    private static final Method ON_TAGS_UPDATED = method("onTagsUpdated", TagsUpdatedEvent.class);
    private static final Method ON_DATAPACK_SYNC = method("onDatapackSync", OnDatapackSyncEvent.class);
    private static final Method ON_SERVER_STARTED = method("onServerStarted", ServerStartedEvent.class);
    private static final Method ON_SERVER_STOPPING = method("onServerStopping", ServerStoppingEvent.class);
    private static final Method ADVANCE_SLICE = method("advanceActiveCaptureSlice", MinecraftServer.class);

    @TempDir
    static Path sharedTempDir;

    private static RegistryAccess.Frozen registries;
    private static StubMinecraftServer sharedServer;

    private final List<LocalModpackKnowledgeService> services = new ArrayList<>();
    private final List<ExecutorService> pools = new ArrayList<>();
    private final List<AriaBridgeService> bridges = new ArrayList<>();

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        if (BuiltInRegistries.ITEM.getTag(ItemTags.PLANKS).map(hs -> hs.size() == 0).orElse(true)) {
            Map<TagKey<Item>, List<Holder<Item>>> tags = new LinkedHashMap<>();
            BuiltInRegistries.ITEM.getTags().forEach(pair ->
                    tags.put(pair.getFirst(), pair.getSecond().stream().toList()));
            tags.put(
                    ItemTags.PLANKS,
                    List.of(
                            holderOf(Items.OAK_PLANKS),
                            holderOf(Items.BIRCH_PLANKS),
                            holderOf(Items.SPRUCE_PLANKS)));
            BuiltInRegistries.ITEM.bindTags(tags);
        }
    }

    @AfterAll
    static void closeSharedServer() throws IOException {
        if (sharedServer != null) {
            sharedServer.closeResources();
            sharedServer = null;
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        for (AriaBridgeService bridge : bridges) {
            bridge.shutdown();
        }
        bridges.clear();
        for (LocalModpackKnowledgeService svc : services) {
            svc.shutdown();
        }
        services.clear();
        for (ExecutorService pool : pools) {
            pool.shutdownNow();
        }
        pools.clear();
        if (sharedServer != null) {
            sharedServer.reset(null, null, 1);
        }
        clearAllCaptureCaches();
    }

    private static StubMinecraftServer acquireServer(RecipeFixture fixture, int tickCount) throws Exception {
        if (sharedServer == null) {
            sharedServer = StubMinecraftServer.create(sharedTempDir.resolve("stub_server"));
        }
        sharedServer.reset(fixture.recipeManager, fixture.resourceManager, tickCount);
        return sharedServer;
    }

    private ExecutorService newSinglePool(String name) {
        ExecutorService pool = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        });
        pools.add(pool);
        return pool;
    }

    private AriaBridgeService newBridge() {
        AriaBridgeService bridge = new AriaBridgeService(new DummyRuntime());
        bridges.add(bridge);
        return bridge;
    }

    private LocalModpackKnowledgeService track(LocalModpackKnowledgeService svc) {
        services.add(svc);
        return svc;
    }

    // 1. AsyncIndexingKnowledgePort forwards markReloadPending before and during async dispatch.
    @Test
    void asyncIndexingKnowledgePortForwardsMarkReloadPendingBeforeAndDuringDispatch() throws Exception {
        ExecutorService pool = newSinglePool("aria-w3-cap-barrier");
        AtomicInteger submissions = new AtomicInteger(0);
        AtomicInteger buildsStarted = new AtomicInteger(0);
        CountDownLatch gen2Entered = new CountDownLatch(1);
        CountDownLatch releaseGen2 = new CountDownLatch(1);

        LocalModpackKnowledgeService backend = track(LocalModpackKnowledgeService.createForLifecycleTesting(
                cmd -> {
                    submissions.incrementAndGet();
                    pool.execute(cmd);
                },
                cap -> {
                    buildsStarted.incrementAndGet();
                    if (cap.generation() == 2L) {
                        gen2Entered.countDown();
                        awaitLatch(releaseGen2, "releaseGen2");
                    }
                }));
        ModpackKnowledgePort asyncPort = new McRegistrationHooks.AsyncIndexingKnowledgePort(backend);
        DefaultTurnEvidenceProvider provider = createProvider(backend);
        TurnGameContextCapture ctx = verifiedCarriedContext();
        GameEventCapture capture = new GameEventCapture(newBridge());
        capture.setModpackKnowledgePort(asyncPort);

        try {
            backend.updateFromCapture(syntheticShieldCapture(1L, IRON_INGOT));
            assertEquals(1, buildsStarted.get());
            assertEquals(0, submissions.get());
            assertEquals(1L, asyncPort.requestedGeneration());
            assertEquals(1L, asyncPort.publishedGeneration());
            assertShieldResult(asyncPort.findRecipes(SHIELD_ID, true, 8), EvidenceStatus.VERIFIED_CURRENT, "", IRON_INGOT);
            assertShieldEvidence(provider.resolveEvidence(SESSION, SHIELD_QUERY, ctx), EvidenceStatus.VERIFIED_CURRENT, "", IRON_INGOT);

            // Forward markReloadPending(2) before dispatchKnowledgeCapture: 0 builds, 0 submissions, INCOMPLETE.
            asyncPort.markReloadPending(2L);
            assertEquals(1, buildsStarted.get());
            assertEquals(0, submissions.get());
            assertEquals(2L, asyncPort.requestedGeneration());
            assertEquals(1L, asyncPort.publishedGeneration());
            assertEquals(2L, backend.requestedGeneration());
            assertEquals(1L, backend.publishedGeneration());
            assertShieldResult(
                    asyncPort.findRecipes(SHIELD_ID, true, 8),
                    EvidenceStatus.INCOMPLETE,
                    "index_rebuilding_pending_gen_2",
                    IRON_INGOT);
            assertShieldResult(
                    backend.findRecipes(SHIELD_ID, true, 8),
                    EvidenceStatus.INCOMPLETE,
                    "index_rebuilding_pending_gen_2",
                    IRON_INGOT);
            assertShieldEvidence(
                    provider.resolveEvidence(SESSION, SHIELD_QUERY, ctx),
                    EvidenceStatus.INCOMPLETE,
                    "index_rebuilding_pending_gen_2",
                    IRON_INGOT);

            // Dispatch cap(2) via GameEventCapture; returns without blocking while paused at barrier.
            capture.dispatchKnowledgeCapture(syntheticShieldCapture(2L, COPPER_INGOT));
            awaitLatch(gen2Entered, "gen2Entered");
            assertEquals(2, buildsStarted.get());
            assertEquals(1, submissions.get());
            assertEquals(2L, asyncPort.requestedGeneration());
            assertEquals(1L, asyncPort.publishedGeneration());
            assertShieldResult(
                    asyncPort.findRecipes(SHIELD_ID, true, 8),
                    EvidenceStatus.INCOMPLETE,
                    "index_rebuilding_pending_gen_2",
                    IRON_INGOT);
            assertShieldEvidence(
                    provider.resolveEvidence(SESSION, SHIELD_QUERY, ctx),
                    EvidenceStatus.INCOMPLETE,
                    "index_rebuilding_pending_gen_2",
                    IRON_INGOT);

            // Release barrier and drain single-thread indexer pool -> VERIFIED_CURRENT R2.
            releaseGen2.countDown();
            drainPool(pool);
            assertEquals(2L, asyncPort.requestedGeneration());
            assertEquals(2L, asyncPort.publishedGeneration());
            assertShieldResult(asyncPort.findRecipes(SHIELD_ID, true, 8), EvidenceStatus.VERIFIED_CURRENT, "", COPPER_INGOT);
            assertShieldEvidence(provider.resolveEvidence(SESSION, SHIELD_QUERY, ctx), EvidenceStatus.VERIFIED_CURRENT, "", COPPER_INGOT);
        } finally {
            releaseGen2.countDown();
        }
    }

    // 2. ModpackKnowledgePort default markReloadPending no-op backward compatibility.
    @Test
    void modpackKnowledgePortDefaultMarkReloadPendingIsNoOp() {
        AtomicInteger updates = new AtomicInteger(0);
        AtomicInteger invalidations = new AtomicInteger(0);
        ModpackKnowledgePort legacyPort = new ModpackKnowledgePort() {
            @Override
            public void updateFromCapture(RuntimeKnowledgeCapture c) {
                updates.incrementAndGet();
            }

            @Override
            public void invalidate(String reason) {
                invalidations.incrementAndGet();
            }

            @Override
            public long currentGeneration() {
                return 5L;
            }

            @Override
            public ItemLookupResult inspectItem(String queryOrItemId, int maxResults) {
                return new ItemLookupResult(DataFreshness.unknown("t", "t"), CompletenessInfo.complete(0), List.of());
            }

            @Override
            public RecipeQueryResult findRecipes(String outputItemOrQuery, boolean includePartialAndUnsupported, int maxRecipes) {
                return new RecipeQueryResult(DataFreshness.unknown("t", "t"), CompletenessInfo.complete(0), List.of(), List.of());
            }

            @Override
            public UsageQueryResult findItemUses(String inputItemOrQuery, boolean includePartialAndUnsupported, int maxUsages) {
                return new UsageQueryResult(DataFreshness.unknown("t", "t"), CompletenessInfo.complete(0), List.of(), List.of());
            }

            @Override
            public IngredientResolutionResult resolveIngredient(RecipeIngredientSpec ingredient, int maxAlternatives) {
                return new IngredientResolutionResult(DataFreshness.unknown("t", "t"), CompletenessInfo.complete(0), ingredient, List.of(), false, "");
            }

            @Override
            public List<String> getRecipeInputsSummary(RecipeRecord recipe, int maxInputs) {
                return List.of();
            }

            @Override
            public List<String> getRecipeOutputsSummary(RecipeRecord recipe, int maxOutputs) {
                return List.of();
            }

            @Override
            public List<IngredientAlternative> getAvailableAlternatives(
                    RecipeIngredientSpec ingredient, InventoryEvidenceSnapshot inventoryOrNull, int maxAlternatives) {
                return List.of();
            }

            @Override
            public List<String> resolveTagMembers(String tagId, int maxMembers) {
                return List.of();
            }

            @Override
            public KnowledgeMetrics getMetrics() {
                return new KnowledgeMetrics(5L, true, 0, 0, 0, 0, 0, 0, 0, Map.of(), "");
            }
        };

        assertDoesNotThrow(() -> {
            legacyPort.markReloadPending(6L);
            legacyPort.markReloadPending(0L);
            legacyPort.markReloadPending(-1L);
        });
        assertEquals(0, updates.get());
        assertEquals(0, invalidations.get());
        assertEquals(5L, legacyPort.currentGeneration());
        assertEquals(5L, legacyPort.requestedGeneration());
        assertEquals(5L, legacyPort.publishedGeneration());
    }

    // 3. Throwing port.markReloadPending is swallowed and does not abort sync or incremental capture/dispatch.
    @Test
    void throwingMarkReloadPendingIsSwallowedForSyncAndIncrementalCapture() throws Exception {
        clearAllCaptureCaches();
        RecipeFixture r1 = shieldFixture(Items.IRON_INGOT, PackSource.BUILT_IN);
        RecipeFixture r2 = shieldFixture(Items.COPPER_INGOT, PackSource.WORLD);
        StubMinecraftServer server = acquireServer(r1, 10);

        ExecutorService pool = newSinglePool("aria-w3-cap-throw");
        LocalModpackKnowledgeService backend = track(LocalModpackKnowledgeService.createForLifecycleTesting(pool, null));
        RecordingPort recorder = new RecordingPort(new McRegistrationHooks.AsyncIndexingKnowledgePort(backend));
        recorder.pendingFailure = new RuntimeException("boom_sync_pending");

        GameEventCapture capture = new GameEventCapture(newBridge());
        capture.setModpackKnowledgePort(recorder.proxy);
        ACTIVE_SERVER_FIELD.set(capture, server);

        // Sync reload path.
        assertDoesNotThrow(capture::handleServerTagsReload);
        drainPool(pool);
        assertEquals(1L, capture.getKnowledgeGeneration());
        assertEquals(List.of("pending:1", "update:1"), recorder.snapshotEvents());
        assertTrue(capture.getLatestKnowledgeCapture().orElseThrow().complete());
        assertShieldResult(backend.findRecipes(SHIELD_ID, true, 8), EvidenceStatus.VERIFIED_CURRENT, "", IRON_INGOT);

        // Incremental recapture path (verifies Throwable catch does not abort session startup or dispatch).
        recorder.clear();
        recorder.pendingFailure = new IllegalStateException("boom_incremental_pending");
        server.setFixture(r2, 11);
        CompletableFuture<RuntimeKnowledgeCapture> f = assertDoesNotThrow(capture::recaptureKnowledgeAsync);
        assertFalse(f.isDone());
        assertEquals(List.of("pending:2"), recorder.snapshotEvents());

        drainIncremental(capture, server, f);
        drainPool(pool);
        assertTrue(f.join().complete());
        assertEquals(2L, f.join().generation());
        assertEquals(List.of("pending:2", "update:2"), recorder.snapshotEvents());
        assertShieldResult(backend.findRecipes(SHIELD_ID, true, 8), EvidenceStatus.VERIFIED_CURRENT, "", COPPER_INGOT);
    }

    // 4. Capture exception marks pending first, dispatches empty(nextGen, runtime_capture_failed:...) -> UNKNOWN, then recovers.
    @Test
    void captureExceptionMarksPendingFirstThenDispatchesEmptyUnknownAndRecovers() throws Exception {
        clearAllCaptureCaches();
        RecipeFixture r1 = shieldFixture(Items.IRON_INGOT, PackSource.BUILT_IN);
        RecipeFixture r2 = shieldFixture(Items.COPPER_INGOT, PackSource.WORLD);
        StubMinecraftServer server = acquireServer(r1, 1);

        ExecutorService pool = newSinglePool("aria-w3-cap-fail");
        LocalModpackKnowledgeService backend = track(LocalModpackKnowledgeService.createForLifecycleTesting(pool, null));
        DefaultTurnEvidenceProvider provider = createProvider(backend);
        TurnGameContextCapture ctx = verifiedCarriedContext();
        RecordingPort recorder = new RecordingPort(new McRegistrationHooks.AsyncIndexingKnowledgePort(backend));

        GameEventCapture capture = new GameEventCapture(newBridge());
        capture.setModpackKnowledgePort(recorder.proxy);
        ACTIVE_SERVER_FIELD.set(capture, server);

        // Seed R1 (gen 1).
        capture.handleServerTagsReload();
        drainPool(pool);
        assertShieldResult(backend.findRecipes(SHIELD_ID, true, 8), EvidenceStatus.VERIFIED_CURRENT, "", IRON_INGOT);

        // Sync capture failure (gen 2): observe freshness inside getResourceManager() right before throwing.
        recorder.clear();
        AtomicLong reqDuringCapture = new AtomicLong(-1L);
        AtomicLong pubDuringCapture = new AtomicLong(-1L);
        AtomicReference<ModpackKnowledgePort.RecipeQueryResult> findDuringCapture = new AtomicReference<>();
        AtomicReference<KnowledgeEvidenceBundle> evDuringCapture = new AtomicReference<>();
        AtomicInteger updatesDuringCapture = new AtomicInteger(-1);
        server.setTickCount(2);
        server.onGetResourceManager = () -> {
            recorder.events.add("getResourceManager");
            reqDuringCapture.set(backend.requestedGeneration());
            pubDuringCapture.set(backend.publishedGeneration());
            updatesDuringCapture.set(recorder.dispatchedCaptures.size());
            findDuringCapture.set(backend.findRecipes(SHIELD_ID, true, 8));
            evDuringCapture.set(provider.resolveEvidence(SESSION, SHIELD_QUERY, ctx));
        };
        server.resourceManagerFailure = new IllegalStateException("simulated_rm_failure");

        capture.handleServerTagsReload();
        assertEquals(List.of("pending:2", "getResourceManager", "update:2"), recorder.snapshotEvents());
        assertEquals(2L, reqDuringCapture.get());
        assertEquals(1L, pubDuringCapture.get());
        assertEquals(0, updatesDuringCapture.get());
        assertShieldResult(
                findDuringCapture.get(), EvidenceStatus.INCOMPLETE, "index_rebuilding_pending_gen_2", IRON_INGOT);
        assertShieldEvidence(
                evDuringCapture.get(), EvidenceStatus.INCOMPLETE, "index_rebuilding_pending_gen_2", IRON_INGOT);

        RuntimeKnowledgeCapture failedSync = recorder.dispatchedCaptures.get(0);
        assertEquals(2L, failedSync.generation());
        assertFalse(failedSync.complete());
        assertTrue(failedSync.unknownReasons().contains("runtime_capture_failed:IllegalStateException"));

        drainPool(pool);
        assertFalse(backend.getMetrics().indexReady());
        assertEquals("runtime_capture_failed:IllegalStateException", backend.getMetrics().invalidationReason());
        assertEquals(EvidenceStatus.UNKNOWN, backend.findRecipes(SHIELD_ID, true, 8).freshness().status());

        // Incremental start failure (gen 3): also marks pending before startIncrementalCapture, then dispatches empty.
        recorder.clear();
        server.setTickCount(3);
        server.onGetResourceManager = () -> recorder.events.add("getResourceManager");
        CompletableFuture<RuntimeKnowledgeCapture> failedInc = capture.recaptureKnowledgeAsync();
        assertTrue(failedInc.isDone());
        assertFalse(failedInc.join().complete());
        assertEquals(3L, failedInc.join().generation());
        assertTrue(failedInc.join().unknownReasons().contains("runtime_capture_failed:IllegalStateException"));
        assertEquals(List.of("pending:3", "getResourceManager", "update:3"), recorder.snapshotEvents());
        drainPool(pool);
        assertEquals(EvidenceStatus.UNKNOWN, backend.findRecipes(SHIELD_ID, true, 8).freshness().status());

        // Healthy reload (gen 4) recovers to VERIFIED_CURRENT R2.
        recorder.clear();
        server.resourceManagerFailure = null;
        server.setFixture(r2, 4);
        capture.handleServerTagsReload();
        assertEquals(List.of("pending:4", "getResourceManager", "update:4"), recorder.snapshotEvents());
        drainPool(pool);
        assertEquals(4L, backend.requestedGeneration());
        assertEquals(4L, backend.publishedGeneration());
        assertShieldResult(backend.findRecipes(SHIELD_ID, true, 8), EvidenceStatus.VERIFIED_CURRENT, "", COPPER_INGOT);
        assertShieldEvidence(provider.resolveEvidence(SESSION, SHIELD_QUERY, ctx), EvidenceStatus.VERIFIED_CURRENT, "", COPPER_INGOT);
    }

    // 5. Superseded/cancelled incremental capture (by another incremental recapture and by sync reload).
    @Test
    void incrementalCaptureMarksPendingAndHandlesSupersessionByIncrementalAndSyncReload() throws Exception {
        clearAllCaptureCaches();
        RecipeFixture r1 = shieldFixture(Items.IRON_INGOT, PackSource.BUILT_IN);
        RecipeFixture r2 = shieldFixture(Items.COPPER_INGOT, PackSource.WORLD);
        StubMinecraftServer server = acquireServer(r1, 1);

        ExecutorService pool = newSinglePool("aria-w3-cap-inc");
        LocalModpackKnowledgeService backend = track(LocalModpackKnowledgeService.createForLifecycleTesting(pool, null));
        DefaultTurnEvidenceProvider provider = createProvider(backend);
        TurnGameContextCapture ctx = verifiedCarriedContext();
        RecordingPort recorder = new RecordingPort(new McRegistrationHooks.AsyncIndexingKnowledgePort(backend));

        GameEventCapture capture = new GameEventCapture(newBridge());
        capture.setModpackKnowledgePort(recorder.proxy);
        ACTIVE_SERVER_FIELD.set(capture, server);

        capture.handleServerTagsReload();
        drainPool(pool);
        assertShieldResult(backend.findRecipes(SHIELD_ID, true, 8), EvidenceStatus.VERIFIED_CURRENT, "", IRON_INGOT);

        // Start f1 (gen 2) and verify pending precedes getResourceManager and R1 is INCOMPLETE.
        recorder.clear();
        server.onGetResourceManager = () -> recorder.events.add("getResourceManager");
        CompletableFuture<RuntimeKnowledgeCapture> f1 = capture.recaptureKnowledgeAsync();
        assertFalse(f1.isDone());
        assertEquals(2L, capture.getKnowledgeGeneration());
        assertEquals(List.of("pending:2", "getResourceManager"), recorder.snapshotEvents());
        assertShieldResult(
                backend.findRecipes(SHIELD_ID, true, 8),
                EvidenceStatus.INCOMPLETE,
                "index_rebuilding_pending_gen_2",
                IRON_INGOT);
        assertShieldEvidence(
                provider.resolveEvidence(SESSION, SHIELD_QUERY, ctx),
                EvidenceStatus.INCOMPLETE,
                "index_rebuilding_pending_gen_2",
                IRON_INGOT);

        // Supersede f1 with f2 (gen 3, R2).
        server.setFixture(r2, 2);
        CompletableFuture<RuntimeKnowledgeCapture> f2 = capture.recaptureKnowledgeAsync();
        assertTrue(f1.isDone());
        assertFalse(f1.join().complete());
        assertTrue(f1.join().unknownReasons().contains("superseded_by_manual_recapture"));
        assertFalse(f2.isDone());
        assertEquals(3L, capture.getKnowledgeGeneration());
        assertEquals(
                List.of("pending:2", "getResourceManager", "pending:3", "getResourceManager"),
                recorder.snapshotEvents());
        assertShieldResult(
                backend.findRecipes(SHIELD_ID, true, 8),
                EvidenceStatus.INCOMPLETE,
                "index_rebuilding_pending_gen_3",
                IRON_INGOT);

        // Drain f2 -> only gen 3 is dispatched and published.
        drainIncremental(capture, server, f2);
        drainPool(pool);
        assertTrue(f2.join().complete());
        assertEquals(
                List.of("pending:2", "getResourceManager", "pending:3", "getResourceManager", "update:3"),
                recorder.snapshotEvents());
        assertEquals(3L, backend.publishedGeneration());
        assertShieldResult(backend.findRecipes(SHIELD_ID, true, 8), EvidenceStatus.VERIFIED_CURRENT, "", COPPER_INGOT);

        // Start f3 (gen 4), then supersede with synchronous TagsUpdatedEvent reload (gen 5, R1).
        recorder.clear();
        server.onGetResourceManager = null;
        CompletableFuture<RuntimeKnowledgeCapture> f3 = capture.recaptureKnowledgeAsync();
        assertFalse(f3.isDone());
        server.setFixture(r1, 3);
        capture.handleServerTagsReload();
        assertTrue(f3.isDone());
        assertFalse(f3.join().complete());
        assertTrue(f3.join().unknownReasons().contains("superseded_by_TagsUpdatedEvent"));
        assertNull(ACTIVE_SESSION_FIELD.get(capture));
        assertEquals(List.of("pending:4", "pending:5", "update:5"), recorder.snapshotEvents());
        drainPool(pool);
        assertEquals(5L, backend.publishedGeneration());
        assertShieldResult(backend.findRecipes(SHIELD_ID, true, 8), EvidenceStatus.VERIFIED_CURRENT, "", IRON_INGOT);
    }

    // 6. onServerStopping cancels active capture, bumps stopGen, invalidates without pending, rejects late gen, next world succeeds.
    @Test
    void onServerStoppingCancelsActiveCaptureInvalidatesWithoutPendingAndRejectsLateCapture() throws Exception {
        clearAllCaptureCaches();
        RecipeFixture r1 = shieldFixture(Items.IRON_INGOT, PackSource.BUILT_IN);
        RecipeFixture r2 = shieldFixture(Items.COPPER_INGOT, PackSource.WORLD);
        StubMinecraftServer server = acquireServer(r1, 1);

        ExecutorService pool = newSinglePool("aria-w3-cap-stop");
        AtomicInteger buildsStarted = new AtomicInteger(0);
        LocalModpackKnowledgeService backend = track(LocalModpackKnowledgeService.createForLifecycleTesting(
                pool, cap -> buildsStarted.incrementAndGet()));
        ModpackKnowledgePort asyncPort = new McRegistrationHooks.AsyncIndexingKnowledgePort(backend);
        RecordingPort recorder = new RecordingPort(asyncPort);

        GameEventCapture capture = new GameEventCapture(newBridge());
        capture.setModpackKnowledgePort(recorder.proxy);
        ACTIVE_SERVER_FIELD.set(capture, server);

        capture.handleServerTagsReload();
        drainPool(pool);
        assertEquals(1L, backend.publishedGeneration());

        // Start incremental gen 2 (pending, not yet dispatched).
        CompletableFuture<RuntimeKnowledgeCapture> inFlight = capture.recaptureKnowledgeAsync();
        assertFalse(inFlight.isDone());
        assertEquals(2L, capture.getKnowledgeGeneration());
        assertEquals(2L, backend.requestedGeneration());
        assertEquals(EvidenceStatus.INCOMPLETE, backend.findRecipes(SHIELD_ID, true, 8).freshness().status());

        // Stop server: stopGen=3, 0 markReloadPending for stopGen, invalidate("server_stopping").
        recorder.clear();
        invoke(ON_SERVER_STOPPING, capture, (ServerStoppingEvent) null);
        assertEquals(3L, capture.getKnowledgeGeneration());
        assertEquals(3L, ACTIVE_GEN_FIELD.getLong(capture));
        assertNull(ACTIVE_SESSION_FIELD.get(capture));
        assertNull(ACTIVE_SERVER_FIELD.get(capture));
        assertTrue(inFlight.isDone());
        assertFalse(inFlight.join().complete());
        assertTrue(inFlight.join().unknownReasons().contains("server_stopping"));
        assertEquals(List.of("invalidate:server_stopping"), recorder.snapshotEvents());
        assertEquals(2L, backend.requestedGeneration());
        assertFalse(backend.getMetrics().indexReady());
        assertEquals("server_stopping", backend.getMetrics().invalidationReason());
        assertEquals(EvidenceStatus.UNKNOWN, backend.findRecipes(SHIELD_ID, true, 8).freshness().status());

        // Late pre-stop gen 2 dispatches must be rejected without building or overwriting server_stopping.
        int buildsBeforeLate = buildsStarted.get();
        asyncPort.updateFromCapture(syntheticShieldCapture(2L, COPPER_INGOT));
        backend.updateFromCapture(syntheticShieldCapture(2L, COPPER_INGOT));
        backend.updateFromCapture(RuntimeKnowledgeCapture.empty(2L, "late_pre_stop"));
        drainPool(pool);
        assertEquals(buildsBeforeLate, buildsStarted.get());
        assertEquals(1L, backend.publishedGeneration());
        assertFalse(backend.getMetrics().indexReady());
        assertEquals("server_stopping", backend.getMetrics().invalidationReason());

        // Next world via onServerStarted -> gen 4 pending (stays UNKNOWN while in flight) -> publishes R2.
        recorder.clear();
        server.setFixture(r2, 1);
        invoke(ON_SERVER_STARTED, capture, new ServerStartedEvent(server));
        assertEquals(4L, capture.getKnowledgeGeneration());
        assertEquals(List.of("pending:4"), recorder.snapshotEvents());
        assertNotNull(ACTIVE_SESSION_FIELD.get(capture));
        assertEquals(EvidenceStatus.UNKNOWN, backend.findRecipes(SHIELD_ID, true, 8).freshness().status());
        assertEquals("server_stopping", backend.findRecipes(SHIELD_ID, true, 8).freshness().unknownReason());

        drainActiveSession(capture, server);
        drainPool(pool);
        assertEquals(List.of("pending:4", "update:4"), recorder.snapshotEvents());
        assertEquals(4L, backend.requestedGeneration());
        assertEquals(4L, backend.publishedGeneration());
        assertShieldResult(backend.findRecipes(SHIELD_ID, true, 8), EvidenceStatus.VERIFIED_CURRENT, "", COPPER_INGOT);
    }

    // 7. Same-tick global OnDatapackSyncEvent coalescing + different tick / different RecipeManager triggers.
    @Test
    void sameTickGlobalDatapackSyncCoalescesAndDifferentTickOrManagerTriggers() throws Exception {
        clearAllCaptureCaches();
        RecipeFixture r1 = shieldFixture(Items.IRON_INGOT, PackSource.BUILT_IN);
        RecipeFixture r2 = shieldFixture(Items.COPPER_INGOT, PackSource.WORLD);
        StubMinecraftServer server = acquireServer(r1, 42);

        ExecutorService pool = newSinglePool("aria-w3-cap-sync");
        LocalModpackKnowledgeService backend = track(LocalModpackKnowledgeService.createForLifecycleTesting(pool, null));
        RecordingPort recorder = new RecordingPort(new McRegistrationHooks.AsyncIndexingKnowledgePort(backend));

        GameEventCapture capture = new GameEventCapture(newBridge());
        capture.setModpackKnowledgePort(recorder.proxy);

        // activeServer == null -> no-op.
        invoke(ON_DATAPACK_SYNC, capture, new OnDatapackSyncEvent(null, null));
        assertEquals(0L, capture.getKnowledgeGeneration());
        assertEquals(List.of(), recorder.snapshotEvents());

        ACTIVE_SERVER_FIELD.set(capture, server);

        // TagsUpdatedEvent (SERVER_DATA_LOAD) at tick 42 with r1.
        TagsUpdatedEvent serverTags = new TagsUpdatedEvent(registries, false, false);
        assertEquals(TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD, serverTags.getUpdateCause());
        invoke(ON_TAGS_UPDATED, capture, serverTags);
        assertEquals(1L, capture.getKnowledgeGeneration());
        assertEquals(List.of("pending:1", "update:1"), recorder.snapshotEvents());

        // Same tick (42) + same RecipeManager + cause TagsUpdatedEvent -> coalesced (0 pending, 0 update, 0 gen bump).
        recorder.clear();
        invoke(ON_DATAPACK_SYNC, capture, new OnDatapackSyncEvent(null, null));
        assertEquals(1L, capture.getKnowledgeGeneration());
        assertEquals(List.of(), recorder.snapshotEvents());

        // Different tick (43), same RecipeManager -> triggers reload capture.
        server.setTickCount(43);
        invoke(ON_DATAPACK_SYNC, capture, new OnDatapackSyncEvent(null, null));
        assertEquals(2L, capture.getKnowledgeGeneration());
        assertEquals(List.of("pending:2", "update:2"), recorder.snapshotEvents());

        // Fresh TagsUpdatedEvent at tick 50 with r1, then same tick 50 with a DIFFERENT RecipeManager (r2) -> triggers.
        recorder.clear();
        server.setTickCount(50);
        invoke(ON_TAGS_UPDATED, capture, new TagsUpdatedEvent(registries, false, false));
        assertEquals(3L, capture.getKnowledgeGeneration());
        assertEquals(List.of("pending:3", "update:3"), recorder.snapshotEvents());

        recorder.clear();
        server.setFixture(r2, 50);
        invoke(ON_DATAPACK_SYNC, capture, new OnDatapackSyncEvent(null, null));
        assertEquals(4L, capture.getKnowledgeGeneration());
        assertEquals(List.of("pending:4", "update:4"), recorder.snapshotEvents());

        // Off-thread global OnDatapackSyncEvent -> no-op.
        recorder.clear();
        server.setTickCount(51);
        server.sameThread = false;
        invoke(ON_DATAPACK_SYNC, capture, new OnDatapackSyncEvent(null, null));
        assertEquals(4L, capture.getKnowledgeGeneration());
        assertEquals(List.of(), recorder.snapshotEvents());

        drainPool(pool);
        assertShieldResult(backend.findRecipes(SHIELD_ID, true, 8), EvidenceStatus.VERIFIED_CURRENT, "", COPPER_INGOT);
    }

    // 8. TagsUpdatedEvent with CLIENT_PACKET_RECEIVED is ignored (both before and after server start).
    @Test
    void clientPacketTagsUpdatedEventIsIgnored() throws Exception {
        clearAllCaptureCaches();
        RecipeFixture r1 = shieldFixture(Items.IRON_INGOT, PackSource.BUILT_IN);
        ExecutorService pool = newSinglePool("aria-w3-cap-client-tags");
        LocalModpackKnowledgeService backend = track(LocalModpackKnowledgeService.createForLifecycleTesting(pool, null));
        RecordingPort recorder = new RecordingPort(new McRegistrationHooks.AsyncIndexingKnowledgePort(backend));

        GameEventCapture capture = new GameEventCapture(newBridge());
        capture.setModpackKnowledgePort(recorder.proxy);

        TagsUpdatedEvent clientEvent = new TagsUpdatedEvent(registries, true, false);
        assertEquals(TagsUpdatedEvent.UpdateCause.CLIENT_PACKET_RECEIVED, clientEvent.getUpdateCause());

        // activeServer == null
        invoke(ON_TAGS_UPDATED, capture, clientEvent);
        assertEquals(0L, capture.getKnowledgeGeneration());
        assertEquals(List.of(), recorder.snapshotEvents());

        // activeServer != null with steady R1
        StubMinecraftServer server = acquireServer(r1, 7);
        ACTIVE_SERVER_FIELD.set(capture, server);
        capture.handleServerTagsReload();
        drainPool(pool);
        recorder.clear();

        invoke(ON_TAGS_UPDATED, capture, clientEvent);
        assertEquals(1L, capture.getKnowledgeGeneration());
        assertEquals(List.of(), recorder.snapshotEvents());
        assertEquals(1L, backend.requestedGeneration());
        assertEquals(1L, backend.publishedGeneration());
        assertShieldResult(backend.findRecipes(SHIELD_ID, true, 8), EvidenceStatus.VERIFIED_CURRENT, "", IRON_INGOT);
    }

    // 9. handleServerTagsReload: null server invalidates with 0 pending; off-thread is a no-op with 0 pending.
    @Test
    void handleServerTagsReloadNullServerInvalidatesAndOffThreadIsNoOp() throws Exception {
        clearAllCaptureCaches();
        RecipeFixture r1 = shieldFixture(Items.IRON_INGOT, PackSource.BUILT_IN);
        ExecutorService pool = newSinglePool("aria-w3-cap-tags-guard");
        ExecutorService offThread = newSinglePool("aria-w3-cap-offthread");
        LocalModpackKnowledgeService backend = track(LocalModpackKnowledgeService.createForLifecycleTesting(pool, null));
        RecordingPort recorder = new RecordingPort(new McRegistrationHooks.AsyncIndexingKnowledgePort(backend));

        GameEventCapture capture = new GameEventCapture(newBridge());
        capture.setModpackKnowledgePort(recorder.proxy);

        // activeServer == null -> invalidates, bumps gen, 0 markReloadPending.
        capture.handleServerTagsReload();
        assertEquals(1L, capture.getKnowledgeGeneration());
        assertEquals(List.of("invalidate:tags_updated_before_server_start"), recorder.snapshotEvents());
        assertEquals(0L, backend.requestedGeneration());
        assertEquals("tags_updated_before_server_start", backend.getMetrics().invalidationReason());

        // activeServer != null, steady R1 at gen 2.
        StubMinecraftServer server = acquireServer(r1, 5);
        ACTIVE_SERVER_FIELD.set(capture, server);
        capture.handleServerTagsReload();
        drainPool(pool);
        assertEquals(2L, capture.getKnowledgeGeneration());
        assertEquals(2L, backend.publishedGeneration());
        recorder.clear();

        // Off-thread via real background thread (!isSameThread()) -> no-op, 0 markReloadPending.
        CompletableFuture.runAsync(capture::handleServerTagsReload, offThread)
                .get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertEquals(2L, capture.getKnowledgeGeneration());
        assertEquals(2L, backend.requestedGeneration());
        assertEquals(List.of(), recorder.snapshotEvents());
        assertShieldResult(backend.findRecipes(SHIELD_ID, true, 8), EvidenceStatus.VERIFIED_CURRENT, "", IRON_INGOT);

        // Also via stubbed sameThread = false on caller thread -> no-op, 0 markReloadPending.
        server.sameThread = false;
        capture.handleServerTagsReload();
        assertEquals(2L, capture.getKnowledgeGeneration());
        assertEquals(2L, backend.requestedGeneration());
        assertEquals(List.of(), recorder.snapshotEvents());
        assertShieldResult(backend.findRecipes(SHIELD_ID, true, 8), EvidenceStatus.VERIFIED_CURRENT, "", IRON_INGOT);
    }

    // 10. recaptureKnowledgeAsync() when activeServer == null returns server_unavailable with 0 pending and 0 gen bump.
    @Test
    void recaptureKnowledgeAsyncWithNullServerReturnsUnavailableWithoutPendingOrGenBump() {
        ExecutorService pool = newSinglePool("aria-w3-cap-null-srv");
        LocalModpackKnowledgeService backend = track(LocalModpackKnowledgeService.createForLifecycleTesting(pool, null));
        RecordingPort recorder = new RecordingPort(new McRegistrationHooks.AsyncIndexingKnowledgePort(backend));

        GameEventCapture capture = new GameEventCapture(newBridge());
        capture.setModpackKnowledgePort(recorder.proxy);

        CompletableFuture<RuntimeKnowledgeCapture> future = capture.recaptureKnowledgeAsync();
        assertTrue(future.isDone());
        RuntimeKnowledgeCapture result = future.join();
        assertFalse(result.complete());
        assertEquals(0L, result.generation());
        assertTrue(result.unknownReasons().contains("server_unavailable"));
        assertEquals(0L, capture.getKnowledgeGeneration());
        assertEquals(0L, backend.requestedGeneration());
        assertEquals(List.of(), recorder.snapshotEvents());
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static void drainIncremental(
            GameEventCapture capture,
            MinecraftServer server,
            CompletableFuture<RuntimeKnowledgeCapture> future) throws Exception {
        int steps = 0;
        while (!future.isDone() && steps < MAX_INCREMENTAL_DRAIN_STEPS) {
            invoke(ADVANCE_SLICE, capture, server);
            steps++;
        }
        assertTrue(steps > 0, "Expected at least one additional slice to finish incremental capture");
        assertTrue(future.isDone(), "Incremental capture did not finish within " + MAX_INCREMENTAL_DRAIN_STEPS + " slices");
    }

    private static void drainActiveSession(GameEventCapture capture, MinecraftServer server) throws Exception {
        int steps = 0;
        while (ACTIVE_SESSION_FIELD.get(capture) != null && steps < MAX_INCREMENTAL_DRAIN_STEPS) {
            invoke(ADVANCE_SLICE, capture, server);
            steps++;
        }
        assertTrue(steps > 0, "Expected at least one additional slice to drain active session");
        assertNull(ACTIVE_SESSION_FIELD.get(capture), "Active capture session did not finish within bound");
    }

    private static void drainPool(ExecutorService singleThreadPool) throws Exception {
        singleThreadPool.submit(() -> {}).get(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private static void assertShieldResult(
            ModpackKnowledgePort.RecipeQueryResult result,
            EvidenceStatus expectedStatus,
            String expectedReason,
            String expectedIngredient) {
        assertNotNull(result);
        assertEquals(expectedStatus, result.freshness().status());
        assertEquals(expectedReason, result.freshness().unknownReason());
        RecipeRecord shield = result.recipes().stream()
                .filter(r -> SHIELD_ID.equals(r.recipeId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing minecraft:shield in " + result.recipes()));
        assertTrue(
                recipeConsumes(shield, expectedIngredient),
                "Expected shield to consume " + expectedIngredient + ", got " + shield.inputs());
    }

    private static void assertShieldEvidence(
            KnowledgeEvidenceBundle bundle,
            EvidenceStatus expectedStatus,
            String expectedReason,
            String expectedIngredient) {
        assertNotNull(bundle);
        assertEquals(expectedStatus, bundle.dataFreshness().status());
        if (expectedReason.isEmpty()) {
            assertTrue(bundle.unknownReasons().stream().noneMatch(r -> r.contains("index_rebuilding")));
        } else {
            assertTrue(bundle.unknownReasons().contains(expectedReason));
            assertTrue(bundle.dataFreshness().unknownReason().contains(expectedReason));
        }
        RecipeRecord shield = bundle.recipes().stream()
                .filter(r -> SHIELD_ID.equals(r.recipeId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing minecraft:shield in " + bundle.recipes()));
        assertTrue(
                recipeConsumes(shield, expectedIngredient),
                "Expected shield evidence to consume " + expectedIngredient + ", got " + shield.inputs());
    }

    private static boolean recipeConsumes(RecipeRecord recipe, String itemId) {
        return recipe.inputs().stream()
                .flatMap(spec -> spec.alternatives().stream())
                .anyMatch(alt -> itemId.equals(alt.itemId()));
    }

    private static RuntimeKnowledgeCapture syntheticShieldCapture(long generation, String ingotId) {
        String ingotPath = ingotId.substring(ingotId.indexOf(':') + 1);
        ItemIdentity ingot = new ItemIdentity(ingotId, "minecraft", ingotPath, ingotId, "", List.of(), true);
        ItemIdentity shield = new ItemIdentity(SHIELD_ID, "minecraft", "shield", "Shield", "", List.of(), true);
        RecipeRecord recipe = new RecipeRecord(
                SHIELD_ID,
                "minecraft:crafting_shapeless",
                "minecraft",
                "equipment",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.item(0, ingotId, ingotId, 1)),
                List.of(RecipeOutputSpec.of(SHIELD_ID, "Shield", 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager");
        return new RuntimeKnowledgeCapture(
                generation,
                1_765_800_000_000L + generation * 1_000L,
                List.of(ingot, shield),
                Map.of(),
                List.of(recipe),
                List.of(),
                true,
                List.of());
    }

    private static RecipeFixture shieldFixture(Item ingot, PackSource packSource) {
        ResourceLocation recipeId = ResourceLocation.parse(SHIELD_ID);
        NonNullList<Ingredient> ings = NonNullList.create();
        ings.add(Ingredient.of(ingot));
        ings.add(Ingredient.of(Items.STICK));
        RecipeHolder<?> holder = new RecipeHolder<>(
                recipeId,
                new ShapelessRecipe("", CraftingBookCategory.EQUIPMENT, new ItemStack(Items.SHIELD, 1), ings));
        RecipeManager recipeManager = new RecipeManager(registries);
        recipeManager.replaceRecipes(List.of(holder));

        String packId = packSource == PackSource.BUILT_IN ? "vanilla" : "file/w3_test_pack";
        Optional<KnownPack> known = packSource == PackSource.BUILT_IN
                ? Optional.of(KnownPack.vanilla("core"))
                : Optional.empty();
        PackResources pack = new StubPackResources(
                new PackLocationInfo(packId, Component.literal(packId), packSource, known));
        ResourceLocation loc = ResourceLocation.fromNamespaceAndPath("minecraft", "recipe/shield.json");
        IoSupplier<InputStream> emptyJson = () -> new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8));
        ResourceManager rm = new StubResourceManager(
                Map.of(loc, List.of(new Resource(pack, emptyJson))),
                List.of(pack));
        return new RecipeFixture(recipeManager, rm);
    }

    private static DefaultTurnEvidenceProvider createProvider(LocalModpackKnowledgeService knowledge) {
        DefaultInformationVisibilityPolicy policy = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(policy);
        return new DefaultTurnEvidenceProvider(knowledge, inventory, policy);
    }

    private static TurnGameContextCapture verifiedCarriedContext() {
        long now = 1_765_800_000_000L;
        ItemStackData stick = ItemStackData.of("minecraft:stick", "Stick", 2, 0, 0, List.of(), Map.of());
        return new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", now),
                null,
                List.of(),
                List.of(stick),
                EvidenceStatus.VERIFIED_CURRENT,
                "",
                "",
                "",
                null,
                null,
                null,
                null,
                null,
                now,
                "minecraft:overworld",
                List.of());
    }

    private static Holder<Item> holderOf(Item item) {
        return BuiltInRegistries.ITEM.getHolder(BuiltInRegistries.ITEM.getKey(item)).orElseThrow();
    }

    private static void clearAllCaptureCaches() throws Exception {
        RuntimeRegistryAndRecipeCapture.clearItemMetadataCacheForTesting();
        RuntimeRegistryAndRecipeCapture.clearImmutablePackCacheForTesting();
        Field f = RuntimeRegistryAndRecipeCapture.class.getDeclaredField("RECIPE_RECORD_CACHE");
        f.setAccessible(true);
        Object map = f.get(null);
        if (map instanceof Map<?, ?> m) {
            synchronized (m) {
                m.clear();
            }
        }
    }

    private static void awaitLatch(CountDownLatch latch, String name) {
        try {
            assertTrue(latch.await(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS), "Timed out waiting for latch " + name);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            fail("Interrupted waiting for latch " + name);
        }
    }

    private static Field field(String name) {
        try {
            Field f = GameEventCapture.class.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException ex) {
            throw new IllegalStateException("Missing GameEventCapture field: " + name, ex);
        }
    }

    private static Method method(String name, Class<?>... params) {
        try {
            Method m = GameEventCapture.class.getDeclaredMethod(name, params);
            m.setAccessible(true);
            return m;
        } catch (NoSuchMethodException ex) {
            throw new IllegalStateException("Missing GameEventCapture method: " + name, ex);
        }
    }

    private static Object invoke(Method m, Object target, Object... args) throws Exception {
        try {
            return m.invoke(target, args);
        } catch (InvocationTargetException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof Exception e) {
                throw e;
            }
            if (cause instanceof Error err) {
                throw err;
            }
            throw ex;
        }
    }

    private record RecipeFixture(RecipeManager recipeManager, ResourceManager resourceManager) {}

    private static final class RecordingPort {
        final List<String> events = Collections.synchronizedList(new ArrayList<>());
        final List<RuntimeKnowledgeCapture> dispatchedCaptures = Collections.synchronizedList(new ArrayList<>());
        final ModpackKnowledgePort proxy;
        volatile RuntimeException pendingFailure;

        RecordingPort(ModpackKnowledgePort delegate) {
            this.proxy = (ModpackKnowledgePort) java.lang.reflect.Proxy.newProxyInstance(
                    ModpackKnowledgePort.class.getClassLoader(),
                    new Class<?>[] {ModpackKnowledgePort.class},
                    (p, m, args) -> {
                        String name = m.getName();
                        if (m.getDeclaringClass() == Object.class) {
                            return switch (name) {
                                case "toString" -> "RecordingPort(" + delegate + ")";
                                case "hashCode" -> System.identityHashCode(p);
                                case "equals" -> p == args[0];
                                default -> m.invoke(delegate, args);
                            };
                        }
                        if ("markReloadPending".equals(name)) {
                            events.add("pending:" + args[0]);
                            RuntimeException fail = pendingFailure;
                            if (fail != null) {
                                throw fail;
                            }
                        } else if ("updateFromCapture".equals(name)) {
                            RuntimeKnowledgeCapture cap = (RuntimeKnowledgeCapture) args[0];
                            events.add("update:" + (cap == null ? "null" : cap.generation()));
                            dispatchedCaptures.add(cap);
                        } else if ("invalidate".equals(name)) {
                            events.add("invalidate:" + args[0]);
                        }
                        try {
                            return m.invoke(delegate, args);
                        } catch (InvocationTargetException ex) {
                            throw ex.getCause();
                        }
                    });
        }

        void clear() {
            events.clear();
            dispatchedCaptures.clear();
        }

        List<String> snapshotEvents() {
            synchronized (events) {
                return List.copyOf(events);
            }
        }
    }

    /**
     * Minimal {@link MinecraftServer} subclass initialized through its real public constructor
     * (no {@code sun.misc.Unsafe}) with controllable thread, tick, recipe manager, and resource
     * manager hooks for deterministic {@link GameEventCapture} unit tests.
     */
    private static final class StubMinecraftServer extends MinecraftServer {
        private final LevelStorageSource.LevelStorageAccess storageAccess;
        private final CloseableResourceManager emptyResources;
        private volatile Thread ownerThread;
        private volatile boolean runningState = true;
        private volatile int tickCountOverride = 1;
        private volatile RecipeManager recipeManagerOverride;
        private volatile ResourceManager resourceManagerOverride;
        volatile boolean sameThread = true;
        volatile Runnable onGetResourceManager;
        volatile RuntimeException resourceManagerFailure;

        private StubMinecraftServer(
                Thread serverThread,
                LevelStorageSource.LevelStorageAccess storageAccess,
                CloseableResourceManager emptyResources,
                WorldStem worldStem) {
            super(
                    serverThread,
                    storageAccess,
                    new PackRepository(),
                    worldStem,
                    java.net.Proxy.NO_PROXY,
                    null,
                    new Services(null, null, null, null),
                    null);
            this.storageAccess = storageAccess;
            this.emptyResources = emptyResources;
            this.ownerThread = serverThread;
        }

        static StubMinecraftServer create(Path dir) throws Exception {
            LevelStorageSource storageSource = new LevelStorageSource(
                    dir.resolve("saves"),
                    dir.resolve("backups"),
                    new DirectoryValidator(path -> true),
                    null);
            LevelStorageSource.LevelStorageAccess access = storageSource.createAccess("w3_stub");
            CloseableResourceManager emptyResources = new MultiPackResourceManager(PackType.SERVER_DATA, List.of());
            try {
                MappedRegistry<LevelStem> levelStems =
                        new MappedRegistry<>(Registries.LEVEL_STEM, Lifecycle.stable());
                levelStems.register(LevelStem.OVERWORLD, new LevelStem(null, null), RegistrationInfo.BUILT_IN);
                RegistryAccess.Frozen dimAccess =
                        new RegistryAccess.ImmutableRegistryAccess(List.of(levelStems)).freeze();
                LayeredRegistryAccess<RegistryLayer> layered =
                        RegistryLayer.createRegistryAccess().replaceFrom(RegistryLayer.DIMENSIONS, dimAccess);

                RegistryAccess.Frozen fallback = createFallbackRegistryAccess(registries);
                Constructor<ReloadableServerResources> ctor = ReloadableServerResources.class.getDeclaredConstructor(
                        RegistryAccess.Frozen.class,
                        FeatureFlagSet.class,
                        Commands.CommandSelection.class,
                        int.class);
                ctor.setAccessible(true);
                ReloadableServerResources dataPackResources = ctor.newInstance(
                        fallback, FeatureFlags.DEFAULT_FLAGS, Commands.CommandSelection.INTEGRATED, 2);

                WorldData worldData = (WorldData) java.lang.reflect.Proxy.newProxyInstance(
                        WorldData.class.getClassLoader(),
                        new Class<?>[] {WorldData.class},
                        (p, m, args) -> {
                            if ("enabledFeatures".equals(m.getName())) {
                                return FeatureFlags.DEFAULT_FLAGS;
                            }
                            if ("toString".equals(m.getName())) {
                                return "StubWorldData";
                            }
                            if ("hashCode".equals(m.getName())) {
                                return System.identityHashCode(p);
                            }
                            if ("equals".equals(m.getName())) {
                                return p == args[0];
                            }
                            throw new UnsupportedOperationException("Unexpected WorldData call: " + m.getName());
                        });

                WorldStem stem = new WorldStem(emptyResources, dataPackResources, layered, worldData);
                return new StubMinecraftServer(Thread.currentThread(), access, emptyResources, stem);
            } catch (Throwable ex) {
                try {
                    emptyResources.close();
                } finally {
                    access.close();
                }
                throw ex;
            }
        }

        private static RegistryAccess.Frozen createFallbackRegistryAccess(RegistryAccess.Frozen base) {
            Map<ResourceKey<?>, Registry<?>> synthetic = new HashMap<>();
            return new RegistryAccess.Frozen() {
                @Override
                @SuppressWarnings("unchecked")
                public <E> Optional<Registry<E>> registry(ResourceKey<? extends Registry<? extends E>> key) {
                    Optional<Registry<E>> existing = base.registry(key);
                    if (existing.isPresent()) {
                        return existing;
                    }
                    Registry<?> created = synthetic.computeIfAbsent(
                            key, k -> new MappedRegistry<>((ResourceKey<Registry<E>>) k, Lifecycle.stable()));
                    return Optional.of((Registry<E>) created);
                }

                @Override
                public Stream<RegistryEntry<?>> registries() {
                    return base.registries();
                }

                @Override
                public Frozen freeze() {
                    return this;
                }
            };
        }

        void reset(RecipeManager recipeManager, ResourceManager resourceManager, int tickCount) {
            this.ownerThread = Thread.currentThread();
            this.sameThread = true;
            this.runningState = true;
            this.tickCountOverride = tickCount;
            this.recipeManagerOverride = recipeManager;
            this.resourceManagerOverride = resourceManager;
            this.onGetResourceManager = null;
            this.resourceManagerFailure = null;
        }

        void setFixture(RecipeFixture fixture, int tickCount) {
            this.recipeManagerOverride = fixture.recipeManager;
            this.resourceManagerOverride = fixture.resourceManager;
            this.tickCountOverride = tickCount;
        }

        void setTickCount(int tickCount) {
            this.tickCountOverride = tickCount;
        }

        void closeResources() throws IOException {
            try {
                emptyResources.close();
            } finally {
                storageAccess.close();
            }
        }

        @Override
        public Thread getRunningThread() {
            Thread t = this.ownerThread;
            return t != null ? t : super.getRunningThread();
        }

        @Override
        public boolean isSameThread() {
            return sameThread && Thread.currentThread() == getRunningThread();
        }

        @Override
        public boolean isRunning() {
            return runningState;
        }

        @Override
        public int getTickCount() {
            return tickCountOverride;
        }

        @Override
        public RecipeManager getRecipeManager() {
            return recipeManagerOverride;
        }

        @Override
        public RegistryAccess.Frozen registryAccess() {
            return registries != null ? registries : super.registryAccess();
        }

        @Override
        public ResourceManager getResourceManager() {
            Runnable hook = onGetResourceManager;
            if (hook != null) {
                hook.run();
            }
            RuntimeException failure = resourceManagerFailure;
            if (failure != null) {
                throw failure;
            }
            return resourceManagerOverride;
        }

        @Override
        protected boolean initServer() {
            return true;
        }

        @Override
        public int getOperatorUserPermissionLevel() {
            return 2;
        }

        @Override
        public int getFunctionCompilationLevel() {
            return 2;
        }

        @Override
        public boolean shouldRconBroadcast() {
            return false;
        }

        @Override
        protected SampleLogger getTickTimeLogger() {
            return null;
        }

        @Override
        public boolean isTickTimeLoggingEnabled() {
            return false;
        }

        @Override
        public SystemReport fillServerSystemReport(SystemReport report) {
            return report;
        }

        @Override
        public boolean isDedicatedServer() {
            return false;
        }

        @Override
        public int getRateLimitPacketsPerSecond() {
            return 0;
        }

        @Override
        public boolean isEpollEnabled() {
            return false;
        }

        @Override
        public boolean isCommandBlockEnabled() {
            return false;
        }

        @Override
        public boolean isPublished() {
            return false;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }

        @Override
        public boolean isSingleplayerOwner(GameProfile profile) {
            return false;
        }
    }

    private static final class StubPackResources implements PackResources {
        private final PackLocationInfo info;

        StubPackResources(PackLocationInfo info) {
            this.info = info;
        }

        @Override
        public IoSupplier<InputStream> getRootResource(String... elements) {
            return null;
        }

        @Override
        public IoSupplier<InputStream> getResource(PackType type, ResourceLocation location) {
            return null;
        }

        @Override
        public void listResources(PackType type, String namespace, String path, ResourceOutput out) {}

        @Override
        public Set<String> getNamespaces(PackType type) {
            return Set.of();
        }

        @Override
        public <T> T getMetadataSection(MetadataSectionSerializer<T> deserializer) {
            return null;
        }

        @Override
        public PackLocationInfo location() {
            return info;
        }

        @Override
        public void close() {}
    }

    private static final class StubResourceManager implements ResourceManager {
        private final Map<ResourceLocation, List<Resource>> stacks;
        private final List<PackResources> activePacks;

        StubResourceManager(Map<ResourceLocation, List<Resource>> stacks, List<PackResources> activePacks) {
            this.stacks = stacks;
            this.activePacks = activePacks;
        }

        @Override
        public Set<String> getNamespaces() {
            return Set.of();
        }

        @Override
        public List<Resource> getResourceStack(ResourceLocation location) {
            return stacks.getOrDefault(location, List.of());
        }

        @Override
        public Map<ResourceLocation, Resource> listResources(String path, Predicate<ResourceLocation> filter) {
            return Map.of();
        }

        @Override
        public Map<ResourceLocation, List<Resource>> listResourceStacks(
                String path, Predicate<ResourceLocation> filter) {
            Map<ResourceLocation, List<Resource>> filtered = new LinkedHashMap<>();
            for (Map.Entry<ResourceLocation, List<Resource>> entry : stacks.entrySet()) {
                if (entry.getKey().getPath().startsWith(path + "/") && filter.test(entry.getKey())) {
                    filtered.put(entry.getKey(), entry.getValue());
                }
            }
            return filtered;
        }

        @Override
        public Stream<PackResources> listPacks() {
            return activePacks.stream();
        }

        @Override
        public Optional<Resource> getResource(ResourceLocation location) {
            List<Resource> s = stacks.get(location);
            return (s == null || s.isEmpty()) ? Optional.empty() : Optional.of(s.get(s.size() - 1));
        }
    }

    private static final class DummyRuntime implements NativeTurnRuntimePort {
        @Override
        public NativeRuntimeMode mode() {
            return NativeRuntimeMode.JAVA_OFFLINE_TEST;
        }

        @Override
        public NativeTurnHandle submitTurn(NativeTurnRequest request) {
            throw new AssertionError("No turn expected");
        }

        @Override
        public boolean cancel(String requestId, String reason) {
            return false;
        }

        @Override
        public void onSessionChanged(SessionContext newSessionOrNull) {}

        @Override
        public void shutdown() {}
    }
}
