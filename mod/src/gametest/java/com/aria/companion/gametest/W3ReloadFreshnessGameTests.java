package com.aria.companion.gametest;

import com.aria.companion.game.GameEventCapture;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
import com.aria.companion.game.RuntimeRegistryAndRecipeCapture.IncrementalCaptureSession;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.mojang.authlib.GameProfile;
import java.io.Closeable;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.FolderRepositorySource;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.validation.DirectoryValidator;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wave-3 Team H (Gap 4a) headless 22-mod GameTests verifying recipe freshness across pre-dispatch,
 * queued pending-build, and post-publication phases using uniquely owned temporary datapacks and
 * bounded cross-tick off-thread polling.
 *
 * <p>Wraps the live {@code McRegistrationHooks$AsyncIndexingKnowledgePort} via a {@link Proxy} on
 * {@code GameEventCapture.modpackKnowledgePort} (avoiding {@code setModpackKnowledgePort} replay).
 * During {@code pendingBuild}, the capture has been forwarded and is queued on the live FIFO
 * single-thread {@code aria-knowledge-indexer} behind a self-releasing {@link IndexGate}, strictly
 * before {@code executeBuildAndPublish} runs (mid-build barriers live in the JUnit suites). Vanilla
 * {@link MinecraftServer#reloadResources} runs its own internal server-thread wait when invoked on
 * the server thread; this test adds no long synchronous waits, busy-spin readers, or sleeps.
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class W3ReloadFreshnessGameTests {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria_gametest.w3_reload");
    private static final String EXPECTED_ASYNC_PORT_CLASS =
            "com.aria.companion.game.McRegistrationHooks$AsyncIndexingKnowledgePort";
    private static final String SHIELD_ID = "minecraft:shield";
    private static final String IRON_INGOT = "minecraft:iron_ingot";
    private static final String COPPER_INGOT = "minecraft:copper_ingot";
    private static final String SHIELD_QUERY = "How do I craft minecraft:shield?";
    private static final String PROBE_PACK_PREFIX = "aria_w3_reload_probe_";
    private static final String BATCH_01 = "w3_reload_01";
    private static final String BATCH_02 = "w3_reload_02";
    private static final String BATCH_03 = "w3_reload_03";
    private static final int TEST_TIMEOUT_TICKS = 1200;
    private static final int GUARD_TEST_TIMEOUT_TICKS = 200;
    private static final long ABORT_TICK = 900L;
    private static final long DRAIN_GUARD_TICK = 1150L;
    private static final long PENDING_BUILD_MAX_TICKS = 250L;
    private static final long POLL_SLICE_MILLIS = 4L;
    private static final long GATE_SAFETY_SECONDS = 5L;
    private static final int MAX_FAIL_MESSAGE_CHARS = 800;
    private static final String PACK_MCMETA =
            "{\"pack\":{\"pack_format\":48,\"description\":\"Aria Wave-3 Reload Freshness Probe Pack\"}}";
    private static final String COPPER_SHIELD_JSON = """
            {"type":"minecraft:crafting_shaped","category":"equipment","pattern":["SCS","SSS"," S "],
             "key":{"C":{"item":"minecraft:copper_ingot"},"S":{"item":"minecraft:stick"}},
             "result":{"id":"minecraft:shield","count":1}}
            """;

    private static final Field PORT_FIELD = resolveField(GameEventCapture.class, "modpackKnowledgePort");
    private static final Field ACTIVE_SESSION_FIELD = resolveField(GameEventCapture.class, "activeCaptureSession");
    private static final Field INDEX_EXECUTOR_FIELD = resolveField(LocalModpackKnowledgeService.class, "indexExecutor");
    private static final Field OWNED_EXECUTOR_FIELD = resolveField(LocalModpackKnowledgeService.class, "ownedExecutor");
    private static final Method ON_DATAPACK_SYNC_METHOD =
            resolveMethod(GameEventCapture.class, "onDatapackSync", OnDatapackSyncEvent.class);
    private static final Map<String, ReloadTestSession> ACTIVE_RUNS = new ConcurrentHashMap<>();

    private W3ReloadFreshnessGameTests() {}

    @GameTest(template = "empty", timeoutTicks = TEST_TIMEOUT_TICKS, batch = BATCH_01)
    public static void w3Reload01RealReloadPreDispatchFreshness(GameTestHelper helper) {
        GameEventCapture ec = McRegistrationHooks.getEventCapture();
        helper.assertTrue(ec != null, "Expected common GameEventCapture wired via McRegistrationHooks");
        new Reload01Run(helper, McRegistrationHooks.getOrCreateKnowledgeService(), ec).register();
    }

    @GameTest(template = "empty", timeoutTicks = TEST_TIMEOUT_TICKS, batch = BATCH_02)
    public static void w3Reload02IncrementalRecapturePreDispatchAndSupersession(GameTestHelper helper) {
        GameEventCapture ec = McRegistrationHooks.getEventCapture();
        helper.assertTrue(ec != null, "Expected common GameEventCapture wired via McRegistrationHooks");
        new Reload02Run(helper, McRegistrationHooks.getOrCreateKnowledgeService(), ec).register();
    }

    @GameTest(template = "empty", timeoutTicks = GUARD_TEST_TIMEOUT_TICKS, batch = BATCH_03)
    public static void w3Reload03OwnedDatapackAndBoundedPollGuards(GameTestHelper helper) {
        new Guard03Run(helper).register();
    }

    @AfterBatch(batch = BATCH_01)
    public static void afterBatch01(ServerLevel level) { runAfterBatch(BATCH_01, level); }

    @AfterBatch(batch = BATCH_02)
    public static void afterBatch02(ServerLevel level) { runAfterBatch(BATCH_02, level); }

    @AfterBatch(batch = BATCH_03)
    public static void afterBatch03(ServerLevel level) { runAfterBatch(BATCH_03, level); }

    private static void runAfterBatch(String batch, ServerLevel level) {
        ReloadTestSession run = ACTIVE_RUNS.get(batch);
        if (run == null) return;
        try {
            run.onAfterBatch(level == null ? null : level.getServer());
        } catch (Throwable ex) {
            LOGGER.error("[{}] @AfterBatch cleanup failed", batch, ex);
        } finally {
            ACTIVE_RUNS.remove(batch, run);
        }
    }

    private enum PollStatus { READY, PENDING, TIMED_OUT, STOPPING, INTERRUPTED }
    private enum StepResult { CONTINUE, DONE, ABORT }
    @FunctionalInterface private interface IoRunnable { void run() throws IOException; }
    @FunctionalInterface private interface IoConsumer<T> { void accept(T value) throws IOException; }
    @FunctionalInterface private interface ThrowingRunnable { void run() throws Throwable; }

    // ---- Batch w3_reload_01: Real 22-mod /reload (R1 iron -> R2 copper -> R1) ----

    private static final class Reload01Run extends ReloadTestSession {
        private enum State { LOAD_PHASE, ROLLBACK_PHASE }

        private final PackRepository packRepo;
        private final Path datapacksDir;
        private final ReloadEventObserver eventObserver = new ReloadEventObserver();
        private State state = State.LOAD_PHASE;
        private List<String> originalSelected;
        private WorldDataConfiguration originalDataConfig;
        private Set<String> originalDatapackEntries;
        private volatile OwnedDatapack ownedPack;
        private String ownedPackId;
        private boolean ownedPackCloseFailed;
        private boolean packRepoDirty;
        private volatile boolean packSelectionModified;
        private volatile boolean rollbackReloadCompleted;
        private boolean dataConfigRestored;
        private boolean eventObserverRegistered;
        private GatedDispatchRunner activePhase;

        Reload01Run(GameTestHelper helper, LocalModpackKnowledgeService ks, GameEventCapture ec) {
            super(helper, ks, ec, BATCH_01, "W3_RELOAD_01", "aria-w3-reload01-", "w3-reload-01",
                    ABORT_TICK, DRAIN_GUARD_TICK);
            this.packRepo = server.getPackRepository();
            this.datapacksDir = server.getWorldPath(LevelResource.DATAPACK_DIR);
        }

        @Override String describeBodyState() {
            return activePhase == null ? state.name() : state.name() + "/" + activePhase.stage;
        }

        @Override void onBeforePreR1() throws IOException {
            originalSelected = List.copyOf(packRepo.getSelectedIds());
            originalDataConfig = copyDataConfig(server.getWorldData().getDataConfiguration());
            originalDatapackEntries = snapshotEntryNames(datapacksDir);
        }

        @Override void onPreR1Ready(long tick) throws Exception {
            ownedPack = createOwnedCopperShieldDatapack(datapacksDir);
            ownedPackId = ownedPack.packId();
            if (packRepo.isAvailable(ownedPackId) || originalSelected.contains(ownedPackId)) {
                throw new IllegalStateException("Owned pack ID collided with existing pack: " + ownedPackId);
            }
            packRepoDirty = true;
            packRepo.reload();
            Pack discovered = packRepo.getPack(ownedPackId);
            if (!packRepo.getAvailableIds().contains(ownedPackId)
                    || discovered == null || discovered.getPackSource() != PackSource.WORLD) {
                throw new IllegalStateException("PackRepository did not discover WORLD pack " + ownedPackId);
            }
            installPortProxy();
            NeoForge.EVENT_BUS.register(eventObserver);
            eventObserverRegistered = true;

            List<String> withPack = new ArrayList<>(originalSelected);
            withPack.add(ownedPackId);
            packSelectionModified = true;
            dataConfigRestored = false;
            activePhase = triggerObservedReload("r1_to_r2_load", withPack, IRON_INGOT, COPPER_INGOT, null);
            if (activePhase == null) beginCleanup(true);
        }

        @Override void stepBody(long tick) throws Exception {
            StepResult res = activePhase.step(tick);
            if (res == StepResult.CONTINUE) return;
            activePhase = null;
            if (res == StepResult.ABORT) {
                beginCleanup(true);
                return;
            }
            if (state == State.LOAD_PHASE) {
                dataConfigRestored = false;
                GatedDispatchRunner rollback = triggerObservedReload(
                        "r2_to_r1_rollback", originalSelected, COPPER_INGOT, IRON_INGOT,
                        () -> rollbackReloadCompleted = true);
                // Close owned pack only after reloadResources(originalSelected) swapped & closed old resources.
                if (rollbackReloadCompleted) {
                    closeOwnedPack("rollback");
                    reloadPackRepoIfDirty("rollback");
                    restoreOriginalDataConfig("rollback");
                }
                if (rollback == null) {
                    beginCleanup(true);
                } else {
                    activePhase = rollback;
                    state = State.ROLLBACK_PHASE;
                }
                return;
            }
            drainObserverErrors("preLoginSync");
            portObserver.reset(false);
            runLoginSyncCheck("loginSync", "AriaW3Reload01Sync");
            checkSteadySnapshot(failures, "afterLoginSync", captureSnapshot(), false,
                    eventCapture.getKnowledgeGeneration(), IRON_INGOT);
            drainObserverErrors("loginSync");
            beginCleanup(true);
        }

        private GatedDispatchRunner triggerObservedReload(
                String phase, List<String> targetPacks, String oldIng, String newIng, Runnable afterReloadJoin) {
            if (!server.isRunning()) {
                failures.add(phase + ": server stopped before reloadResources");
                return null;
            }
            drainObserverErrors(phase + ".preReset");
            long genBefore = eventCapture.getKnowledgeGeneration();
            long expectedGen = genBefore + 1L;
            Object statsBefore = RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats();
            eventObserver.resetAndArm();
            portObserver.reset(true);
            long startNs = System.nanoTime();
            try {
                CompletableFuture<Void> reloadFuture = server.reloadResources(targetPacks);
                if (!reloadFuture.isDone()) {
                    throw new IllegalStateException(phase + ": reloadResources did not complete on server thread");
                }
                reloadFuture.join();
                if (afterReloadJoin != null) afterReloadJoin.run();
            } finally {
                eventObserver.disarm();
            }
            long reloadNs = System.nanoTime() - startNs;
            int tags = eventObserver.tagsEventCount.get();
            int syncs = eventObserver.datapackSyncEventCount.get();
            List<PendingCall> pendings = List.copyOf(portObserver.pendingEvents);
            List<DispatchCall> dispatches = List.copyOf(portObserver.dispatchEvents);
            int fwd = portObserver.forwardedCount.get();
            PendingCall p = pendings.isEmpty() ? null : pendings.get(0);
            DispatchCall d = dispatches.isEmpty() ? null : dispatches.get(0);

            LOGGER.info("[{}] phase={} gen={}->{} (actual={}) tags={} globalSync={} pending={} dispatch={} fwd={}"
                            + " pSeq={} dSeq={} pSelfNs={} statsEqPending={} statsChangedDispatch={} captureNs={} reloadNs={}",
                    tag, phase, genBefore, expectedGen, eventCapture.getKnowledgeGeneration(),
                    tags, syncs, pendings.size(), dispatches.size(), fwd,
                    p == null ? -1L : p.seq(), d == null ? -1L : d.seq(), p == null ? -1L : p.selfNs(),
                    p != null && p.statsAtPending() == statsBefore,
                    d != null && d.statsAtDispatch() != statsBefore,
                    RuntimeRegistryAndRecipeCapture.lastCaptureDurationNs(), reloadNs);

            check(tags == 1, phase + ": expected tagsUpdatedCount=1, got " + tags);
            check(syncs == 1, phase + ": expected globalDatapackSyncCount=1, got " + syncs);
            check(pendings.size() == 1, phase + ": expected pendingCalls=1, got " + pendings.size());
            check(dispatches.size() == 1, phase + ": expected dispatchCalls=1, got " + dispatches.size());
            check(fwd == 0, phase + ": expected forwarded=0 before gate, got " + fwd);
            check(eventCapture.getKnowledgeGeneration() == expectedGen,
                    phase + ": expected eventGen=" + expectedGen + ", got " + eventCapture.getKnowledgeGeneration());
            if (p != null) {
                checkPendingCall(failures, phase + ".atMarkPending", p, serverThread, expectedGen, genBefore, statsBefore, oldIng);
            }
            if (d != null) checkDispatchCall(failures, phase + ".dispatch", d, expectedGen, statsBefore);
            if (p != null && d != null) {
                check(p.seq() < d.seq(), phase + ": expected pendingSeq < dispatchSeq, got " + p.seq() + " vs " + d.seq());
            }
            if (portObserver.deferredCaptures.isEmpty()) {
                failures.add(phase + ": no deferred capture recorded after reloadResources");
                return null;
            }
            return startGatedPhase(phase, genBefore, expectedGen, oldIng, newIng, () -> true, null);
        }

        private void closeOwnedPack(String ctx) {
            OwnedDatapack pack = ownedPack;
            if (pack == null || pack.isDeleted()) return;
            try {
                closeIfNonNull(pack);
            } catch (Throwable ex) {
                LOGGER.error("[{}] {} failed to close owned datapack {}", tag, ctx, pack.path(), ex);
                if (!ownedPackCloseFailed) {
                    ownedPackCloseFailed = true;
                    failures.add(ctx + ": ownedPack.close failed: " + ex);
                }
            }
        }

        private void reloadPackRepoIfDirty(String ctx) {
            if (!packRepoDirty || !server.isRunning()) return;
            runStep(ctx + ": packRepo.reload", () -> {
                packRepo.reload();
                if (ownedPack == null || ownedPack.isDeleted()) packRepoDirty = false;
            });
        }

        private void restoreOriginalDataConfig(String ctx) {
            if (!packSelectionModified || originalDataConfig == null || dataConfigRestored) return;
            runStep(ctx + ": restore WorldDataConfiguration", () -> {
                server.getWorldData().setDataConfiguration(copyDataConfig(originalDataConfig));
                dataConfigRestored = true;
            });
        }

        @Override void onCleanupBeforePortRestore() {
            if (!eventObserverRegistered) return;
            eventObserverRegistered = false;
            runStep("cleanup: unregister event observer", () -> {
                eventObserver.disarm();
                NeoForge.EVENT_BUS.unregister(eventObserver);
            });
        }

        @Override void onCleanupResources(boolean running) {
            if (running && packSelectionModified) {
                boolean selectionDiffers;
                try {
                    selectionDiffers = originalSelected != null
                            && !List.copyOf(packRepo.getSelectedIds()).equals(originalSelected);
                } catch (Throwable ex) {
                    failures.add("cleanup: read selectedIds failed: " + ex);
                    selectionDiffers = true;
                }
                if (!rollbackReloadCompleted || selectionDiffers) {
                    // Never forward stale R2; rollback supersedes at gen + 1, or failure stays fail-closed INCOMPLETE.
                    discardDeferredCaptures();
                    final boolean differs = selectionDiffers;
                    boolean restored = runStep("cleanup: rollback reload", () -> {
                        dataConfigRestored = false;
                        LOGGER.info("[{}] cleanup reloading originalSelected (rollbackDone={}, selectionDiffers={})",
                                tag, rollbackReloadCompleted, differs);
                        CompletableFuture<Void> r = server.reloadResources(originalSelected);
                        if (!r.isDone()) throw new IllegalStateException("reloadResources did not finish on server thread");
                        r.join();
                        rollbackReloadCompleted = true;
                    });
                    if (!restored) expectKnowledgeSettle = false;
                } else {
                    forwardDeferredCaptures(); // Rollback already succeeded: any held capture is R1.
                }
            } else {
                discardDeferredCaptures();
            }
            closeOwnedPack("cleanup");
            if (running) reloadPackRepoIfDirty("cleanup");
            restoreOriginalDataConfig("cleanup");
        }

        @Override void onFinalizeChecks(boolean portRestored) {
            boolean packExists = false;
            if (ownedPack != null) {
                try {
                    packExists = pathExistsNoFollow(ownedPack.path());
                    check(!packExists, "cleanup: owned datapack still exists: " + ownedPack.path());
                } catch (IOException ex) {
                    packExists = true;
                    failures.add("cleanup: failed to verify owned datapack absence: " + ex);
                }
            }
            boolean selectedRestored = originalSelected == null
                    || List.copyOf(packRepo.getSelectedIds()).equals(originalSelected);
            check(selectedRestored, "cleanup: selected packs not restored; expected="
                    + originalSelected + " actual=" + packRepo.getSelectedIds());
            boolean availableClean = ownedPackId == null || !packRepo.isAvailable(ownedPackId);
            boolean disabledClean = ownedPackId == null || !server.getWorldData().getDataConfiguration()
                    .dataPacks().getDisabled().contains(ownedPackId);
            check(availableClean, "cleanup: owned pack still available: " + ownedPackId);
            check(disabledClean, "cleanup: owned pack leaked into disabled DataPackConfig: " + ownedPackId);
            boolean entriesRestored = true;
            if (originalDatapackEntries != null) {
                try {
                    Set<String> after = snapshotEntryNames(datapacksDir);
                    entriesRestored = after.equals(originalDatapackEntries);
                    check(entriesRestored, "cleanup: datapacks entries changed; expected="
                            + originalDatapackEntries + " actual=" + after);
                } catch (IOException ex) {
                    entriesRestored = false;
                    failures.add("cleanup: failed to snapshot datapacksDir: " + ex);
                }
            }
            LOGGER.info("[{}] cleanupDone portRestored={} packExists={} selectedRestored={} entriesRestored={}"
                            + " availableClean={} disabledClean={} settle={}",
                    tag, portRestored, packExists, selectedRestored, entriesRestored,
                    availableClean, disabledClean, describeSettleState(eventCapture, knowledgeService));
        }
    }

    // ---- Batch w3_reload_02: Incremental recapture + login sync + supersession ----

    private static final class Reload02Run extends ReloadTestSession {
        private long genBefore = -1L;
        private long gen1 = -1L;
        private long gen2 = -1L;
        private long startTick = -1L;
        private Object statsBefore;
        private IncrementalCaptureSession session1;
        private CompletableFuture<RuntimeKnowledgeCapture> f2;
        private GatedDispatchRunner activePhase;

        Reload02Run(GameTestHelper helper, LocalModpackKnowledgeService ks, GameEventCapture ec) {
            super(helper, ks, ec, BATCH_02, "W3_RELOAD_02", "aria-w3-reload02-", "w3-reload-02",
                    ABORT_TICK, DRAIN_GUARD_TICK);
        }

        @Override String describeBodyState() {
            return activePhase == null ? "F2_PHASE" : "F2_PHASE/" + activePhase.stage;
        }

        @Override void onPreR1Ready(long tick) throws Exception {
            installPortProxy();
            portObserver.reset(true); // Arm before f1 so neither f1 nor f2 reaches delegate before checks.
            genBefore = eventCapture.getKnowledgeGeneration();
            statsBefore = RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats();

            // Start f1 (slice 1), check synchronously, run login sync, and supersede on the same tick
            // so f1 cannot finish slicing before supersession on a single-core host.
            CompletableFuture<RuntimeKnowledgeCapture> f1 = eventCapture.recaptureKnowledgeAsync();
            gen1 = eventCapture.getKnowledgeGeneration();
            session1 = getActiveCaptureSession(eventCapture);
            List<PendingCall> p1List = List.copyOf(portObserver.pendingEvents);
            int d1 = portObserver.dispatchCount.get();
            ReadSnapshot midF1 = captureSnapshot();
            LOGGER.info("[{}] midF1 gen={}->{} f1Done={} session1={} pending={} dispatch={} {}",
                    tag, genBefore, gen1, f1.isDone(), session1 != null, p1List.size(), d1, midF1.describe());

            check(!f1.isDone(), "midF1: expected !f1.isDone() after initial slice");
            check(session1 != null && !session1.isCancelled() && session1.generation() == gen1,
                    "midF1: expected active uncancelled session1 at gen " + gen1);
            check(gen1 == genBefore + 1L, "midF1: expected gen1=" + (genBefore + 1L) + ", got " + gen1);
            check(p1List.size() == 1, "midF1: expected pendingCalls=1, got " + p1List.size());
            check(d1 == 0 && portObserver.forwardedCount.get() == 0, "midF1: expected dispatch/forwarded=0/0");
            if (!p1List.isEmpty()) {
                checkPendingCall(failures, "midF1.atMarkPending", p1List.get(0), serverThread,
                        gen1, genBefore, statsBefore, IRON_INGOT);
            }
            checkPendingSnapshot(failures, "midF1.sync", midF1, false, gen1, genBefore, IRON_INGOT);

            runLoginSyncCheck("loginSyncWhileF1Active", "AriaW3Reload02Sync");
            check(!f1.isDone(), "loginSyncWhileF1Active: f1 unexpectedly completed");

            f2 = eventCapture.recaptureKnowledgeAsync();
            gen2 = eventCapture.getKnowledgeGeneration();
            IncrementalCaptureSession session2 = getActiveCaptureSession(eventCapture);
            RuntimeKnowledgeCapture f1Cap = (f1.isDone() && !f1.isCompletedExceptionally()) ? f1.getNow(null) : null;
            List<PendingCall> p2List = List.copyOf(portObserver.pendingEvents);
            int d2 = portObserver.dispatchCount.get();
            ReadSnapshot midF2 = captureSnapshot();
            LOGGER.info("[{}] midF2 gen2={} f1Done={} f1Complete={} f1Reasons={} s1Cancelled={} f2Done={} s2={}"
                            + " pending={} dispatch={} {}",
                    tag, gen2, f1.isDone(), f1Cap != null && f1Cap.complete(),
                    f1Cap == null ? List.of() : f1Cap.unknownReasons(),
                    session1 != null && session1.isCancelled(), f2.isDone(), session2 != null,
                    p2List.size(), d2, midF2.describe());

            check(f1.isDone() && !f1.isCompletedExceptionally(), "midF2: expected f1 done normally");
            check(f1Cap != null && !f1Cap.complete() && f1Cap.generation() == gen1
                            && f1Cap.unknownReasons().contains("superseded_by_manual_recapture"),
                    "midF2: expected incomplete f1 with superseded_by_manual_recapture at gen " + gen1);
            check(session1 != null && session1.isCancelled(), "midF2: expected session1.isCancelled()");
            check(!f2.isDone(), "midF2: expected !f2.isDone() after initial slice");
            check(session2 != null && session2 != session1 && !session2.isCancelled() && session2.generation() == gen2,
                    "midF2: expected distinct active session2 at gen " + gen2);
            check(gen2 == gen1 + 1L, "midF2: expected gen2=" + (gen1 + 1L) + ", got " + gen2);
            List<Long> pGens = p2List.stream().map(PendingCall::generation).toList();
            check(pGens.equals(List.of(gen1, gen2)), "midF2: expected pending=" + List.of(gen1, gen2) + ", got " + pGens);
            check(d2 == 0 && portObserver.forwardedCount.get() == 0, "midF2: expected dispatch/forwarded=0/0");
            if (p2List.size() >= 2) {
                checkPendingCall(failures, "midF2.atMarkPending", p2List.get(1), serverThread,
                        gen2, genBefore, statsBefore, IRON_INGOT);
            }
            checkPendingSnapshot(failures, "midF2.sync", midF2, false, gen2, genBefore, IRON_INGOT);

            startTick = tick;
            activePhase = startGatedPhase("f2_incremental", genBefore, gen2, IRON_INGOT, IRON_INGOT,
                    () -> f2.isDone(), this::verifyF2CaptureDone);
        }

        @Override void stepBody(long tick) {
            StepResult res = activePhase.step(tick);
            if (res == StepResult.CONTINUE) return;
            activePhase = null;
            if (res == StepResult.DONE) {
                List<Long> pGens = portObserver.pendingEvents.stream().map(PendingCall::generation).toList();
                List<Long> dGens = portObserver.dispatchEvents.stream().map(DispatchCall::generation).toList();
                check(pGens.equals(List.of(gen1, gen2)), "postDrain: expected pending=" + List.of(gen1, gen2) + ", got " + pGens);
                check(dGens.equals(List.of(gen2)), "postDrain: expected dispatch=" + List.of(gen2) + ", got " + dGens);
                check(portObserver.forwardedCount.get() == 1, "postDrain: expected forwarded=1, got " + portObserver.forwardedCount.get());
                check(session1 != null && session1.isCancelled(), "postDrain: expected session1 cancelled");
                LOGGER.info("[{}] postDrain elapsedTicks={} pending={} dispatch={} forwarded={} settle={}",
                        tag, tick - startTick, pGens, dGens, portObserver.forwardedCount.get(),
                        describeSettleState(eventCapture, knowledgeService));
            }
            beginCleanup(true);
        }

        private void verifyF2CaptureDone() {
            check(getActiveCaptureSession(eventCapture) == null, "f2_incremental: activeCaptureSession not cleared");
            if (f2.isCompletedExceptionally()) {
                failures.add("f2_incremental: f2 completed exceptionally");
            } else {
                RuntimeKnowledgeCapture cap = f2.getNow(null);
                check(cap != null && cap.complete() && cap.generation() == gen2,
                        "f2_incremental: expected complete f2 at gen=" + gen2);
            }
            List<PendingCall> ps = List.copyOf(portObserver.pendingEvents);
            List<DispatchCall> ds = List.copyOf(portObserver.dispatchEvents);
            check(ps.stream().map(PendingCall::generation).toList().equals(List.of(gen1, gen2)),
                    "f2_incremental: unexpected pending gens");
            check(ds.stream().map(DispatchCall::generation).toList().equals(List.of(gen2)),
                    "f2_incremental: unexpected dispatch gens");
            if (ds.size() == 1) checkDispatchCall(failures, "f2_incremental.dispatch", ds.get(0), gen2, statsBefore);
            if (ps.size() == 2 && ds.size() == 1) {
                long p1 = ps.get(0).seq(), p2 = ps.get(1).seq(), d = ds.get(0).seq();
                check(p1 < p2 && p2 < d, "f2_incremental: expected p1 < p2 < d, got " + p1 + "," + p2 + "," + d);
            }
        }

        @Override void onCleanupResources(boolean running) {
            if (running) forwardDeferredCaptures(); else discardDeferredCaptures();
        }

        @Override void onFinalizeChecks(boolean portRestored) {
            LOGGER.info("[{}] cleanupDone portRestored={} settle={}",
                    tag, portRestored, describeSettleState(eventCapture, knowledgeService));
        }
    }

    // ---- Batch w3_reload_03: OwnedDatapack, pollFuture & IndexGate regressions ----

    private static final class Guard03Run extends ReloadTestSession {
        private enum State { INIT, WAIT_RELEASE_ENTERED, WAIT_RELEASE_DONE, WAIT_EXPIRY_DONE }
        private State state = State.INIT;

        Guard03Run(GameTestHelper helper) {
            super(helper, null, null, BATCH_03, "W3_RELOAD_03", "aria-w3-reload03-", "w3-reload-03", 140L, 180L);
        }

        @Override String describeBodyState() { return state.name(); }

        @Override void stepBody(long tick) throws Exception {
            switch (state) {
                case INIT -> {
                    runOwnedDatapackChecks(failures);
                    runPollFutureChecks(failures, serverThread);
                    worker = new TrackedWorker(threadPrefix + "gate");
                    IndexGate g = new IndexGate(serverThread, 1000L);
                    activeGate = g;
                    worker.executor.execute(g);
                    state = State.WAIT_RELEASE_ENTERED;
                }
                case WAIT_RELEASE_ENTERED -> {
                    IndexGate g = activeGate;
                    PollStatus st = pollFuture(g.entered, server.isRunning(), tick, abortTick, POLL_SLICE_MILLIS);
                    if (st == PollStatus.PENDING) return;
                    check(st == PollStatus.READY && g.isStillHeld(),
                            "gate.release: expected held on entry, st=" + st + " gate=" + g.describe());
                    g.release();
                    if (st != PollStatus.READY) { beginCleanup(server.isRunning()); return; }
                    state = State.WAIT_RELEASE_DONE;
                }
                case WAIT_RELEASE_DONE -> {
                    IndexGate g = activeGate;
                    PollStatus st = pollFuture(g.done, server.isRunning(), tick, abortTick, POLL_SLICE_MILLIS);
                    if (st == PollStatus.PENDING) return;
                    check(st == PollStatus.READY && g.exited && g.released && !g.timedOut && !g.interrupted,
                            "gate.release: unexpected exit st=" + st + " gate=" + g.describe());
                    if (st != PollStatus.READY) { beginCleanup(server.isRunning()); return; }
                    IndexGate expiry = new IndexGate(serverThread, 15L);
                    activeGate = expiry;
                    worker.executor.execute(expiry);
                    state = State.WAIT_EXPIRY_DONE;
                }
                case WAIT_EXPIRY_DONE -> {
                    IndexGate g = activeGate;
                    PollStatus st = pollFuture(g.done, server.isRunning(), tick, abortTick, POLL_SLICE_MILLIS);
                    if (st == PollStatus.PENDING) return;
                    check(st == PollStatus.READY && g.entered.isDone() && g.exited
                                    && g.timedOut && !g.released && !g.interrupted && !g.isStillHeld(),
                            "gate.expiry: expected 15ms timeout, st=" + st + " gate=" + g.describe());
                    beginCleanup(true);
                }
            }
        }
    }

    private static void runPollFutureChecks(List<String> failures, Thread serverThread) {
        CompletableFuture<Void> never = new CompletableFuture<>();
        check(failures, pollFuture(never, true, 0L, 2L, 1L) == PollStatus.PENDING, "pollFuture tick 0 != PENDING");
        check(failures, pollFuture(never, true, 1L, 2L, 1L) == PollStatus.PENDING, "pollFuture tick 1 != PENDING");
        check(failures, pollFuture(never, true, 2L, 2L, 1L) == PollStatus.TIMED_OUT, "pollFuture tick 2 != TIMED_OUT");
        check(failures, pollFuture(never, false, 0L, 2L, 1L) == PollStatus.STOPPING, "pollFuture !running != STOPPING");
        check(failures, pollFuture(CompletableFuture.completedFuture(null), true, 5L, 2L, 1L) == PollStatus.READY,
                "pollFuture completed != READY");
        check(failures, pollFuture(CompletableFuture.failedFuture(new IllegalStateException("x")),
                true, 0L, 2L, 1L) == PollStatus.READY, "pollFuture failed != READY");
        IndexGate sameThread = new IndexGate(serverThread, 1000L);
        sameThread.run();
        check(failures, sameThread.ranOnServerThread && sameThread.exited && sameThread.entered.isDone()
                        && !sameThread.timedOut && !sameThread.isStillHeld(),
                "gate.serverThreadGuard failed: " + sameThread.describe());
    }

    private static void runOwnedDatapackChecks(List<String> failures) throws IOException {
        Path tempRoot = Files.createTempDirectory("aria-w3-sentinel-root-");
        try {
            Path datapacksDir = Files.createDirectory(tempRoot.resolve("datapacks"));
            Path stagingDir = Files.createDirectory(tempRoot.resolve("staging"));
            boolean posix = Files.getFileStore(tempRoot).supportsFileAttributeView(PosixFileAttributeView.class);
            Object parentKey = readFileKey(datapacksDir);
            Object stagingKey = readFileKey(stagingDir);

            String s1Name = "aria_w3_reload_probe_pack", s2Name = "aria_w3_reload_probe_existing";
            byte[] s1Meta = "{\"pack\":{\"pack_format\":48,\"description\":\"sentinel-1\"}}\n".getBytes(StandardCharsets.UTF_8);
            byte[] s1Txt = "SENTINEL_LEGACY_KEEP\n".getBytes(StandardCharsets.UTF_8);
            byte[] s2Meta = "{\"pack\":{\"pack_format\":48,\"description\":\"sentinel-2\"}}\n".getBytes(StandardCharsets.UTF_8);
            byte[] s2Txt = "SENTINEL_SIBLING_KEEP\n".getBytes(StandardCharsets.UTF_8);
            Path s1 = writeSentinelPack(datapacksDir.resolve(s1Name), s1Meta, s1Txt);
            Path s2 = writeSentinelPack(datapacksDir.resolve(s2Name), s2Meta, s2Txt);
            Set<String> expectedEntries = Set.of(s1Name, s2Name);
            List<String> expectedSelected = List.of("file/" + s1Name);

            PackRepository repo = new PackRepository(new FolderRepositorySource(
                    datapacksDir, PackType.SERVER_DATA, PackSource.WORLD, new DirectoryValidator(p -> false)));
            repo.reload();
            repo.setSelected(expectedSelected);
            check(failures, repo.getAvailableIds().containsAll(List.of("file/" + s1Name, "file/" + s2Name)),
                    "setup: sentinels not discovered: " + repo.getAvailableIds());
            Runnable verifyIntact = () -> assertSentinelsIntact(
                    failures, datapacksDir, repo, expectedEntries, expectedSelected, s1, s1Meta, s1Txt, s2, s2Meta, s2Txt);
            verifyIntact.run();

            // (a) Success path + idempotent close().
            OwnedDatapack owned = createOwnedCopperShieldDatapack(datapacksDir);
            try {
                String name = owned.path().getFileName().toString();
                check(failures, name.startsWith(PROBE_PACK_PREFIX) && !owned.path().equals(s1) && !owned.path().equals(s2),
                        "a: bad/colliding owned dir " + name);
                check(failures, owned.packId().equals("file/" + name), "a: packId mismatch " + owned.packId());
                check(failures, !repo.isAvailable(owned.packId()) && !expectedSelected.contains(owned.packId()),
                        "a: packId already available/selected before reload");
                repo.reload();
                Pack discovered = repo.getPack(owned.packId());
                check(failures, repo.getAvailableIds().contains(owned.packId())
                        && discovered != null && discovered.getPackSource() == PackSource.WORLD,
                        "a: owned pack not discovered as WORLD");
                check(failures, List.copyOf(repo.getSelectedIds()).equals(expectedSelected), "a: selection changed");
            } finally {
                owned.close();
            }
            check(failures, owned.isDeleted() && !pathExistsNoFollow(owned.path()), "a: owned dir not deleted");
            owned.close();
            repo.reload();
            check(failures, !repo.isAvailable(owned.packId()), "a: owned pack still available after close");
            verifyIntact.run();

            // (b) Init failure after createTempDirectory removes owned dir with 0 leaks.
            AtomicReference<Path> partialRef = new AtomicReference<>();
            IOException initEx = expectIoFailure(failures, "b.initFailure", () -> createOwnedDatapack(datapacksDir, dir -> {
                partialRef.set(dir);
                Files.writeString(dir.resolve("partial.txt"), "x", StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
                throw new IOException("simulated_init_failure");
            }));
            check(failures, initEx != null && "simulated_init_failure".equals(initEx.getMessage())
                    && initEx.getSuppressed().length == 0, "b: unexpected init failure " + initEx);
            check(failures, partialRef.get() != null && !pathExistsNoFollow(partialRef.get()), "b: partial dir leaked");
            verifyIntact.run();

            // (c) Init failure before creation (regular file, symlink on POSIX) + null/created=false no-op.
            byte[] keep = "KEEP_FILE".getBytes(StandardCharsets.UTF_8);
            Path regularFile = Files.write(stagingDir.resolve("not_a_dir"), keep, StandardOpenOption.CREATE_NEW);
            expectIoFailure(failures, "c.regularFileParent", () -> createOwnedCopperShieldDatapack(regularFile));
            check(failures, Arrays.equals(keep, Files.readAllBytes(regularFile)), "c: regular file mutated");
            if (posix) {
                Path linkParent = Files.createSymbolicLink(stagingDir.resolve("link_parent"), datapacksDir);
                Path brokenParent = Files.createSymbolicLink(stagingDir.resolve("broken_parent"), stagingDir.resolve("missing"));
                expectIoFailure(failures, "c.symlinkParent", () -> createOwnedCopperShieldDatapack(linkParent));
                expectIoFailure(failures, "c.brokenSymlinkParent", () -> createOwnedCopperShieldDatapack(brokenParent));
                check(failures, Files.isSymbolicLink(linkParent) && Files.isSymbolicLink(brokenParent), "c: symlink removed");
            }
            closeIfNonNull(null);
            new OwnedDatapack(datapacksDir, parentKey, s1, readFileKey(s1), false).close();
            verifyIntact.run();

            // (d1) Symlinks inside ownedDir are unlinked without touching external targets.
            if (posix) {
                Path extFile = Files.write(stagingDir.resolve("ext_file.txt"), keep, StandardOpenOption.CREATE_NEW);
                Path extDir = Files.createDirectory(stagingDir.resolve("ext_dir"));
                Path extInner = Files.write(extDir.resolve("inside.txt"), keep, StandardOpenOption.CREATE_NEW);
                OwnedDatapack withLinks = createOwnedCopperShieldDatapack(datapacksDir);
                Files.createSymbolicLink(withLinks.path().resolve("link_file"), extFile);
                Files.createSymbolicLink(withLinks.path().resolve("link_dir"), extDir);
                withLinks.close();
                check(failures, withLinks.isDeleted() && !pathExistsNoFollow(withLinks.path()), "d1: not deleted");
                check(failures, Arrays.equals(keep, Files.readAllBytes(extFile))
                        && Arrays.equals(keep, Files.readAllBytes(extInner)), "d1: symlink target altered");
            }

            // (d2/d3) Replaced by symlink (POSIX) or new dir/inode (original kept alive to prevent inode reuse).
            OwnedDatapack swap = createOwnedCopperShieldDatapack(datapacksDir);
            Path movedOrig = stagingDir.resolve("moved_orig");
            Files.move(swap.path(), movedOrig);
            try {
                if (posix) {
                    Files.createSymbolicLink(swap.path(), s1);
                    expectIoFailure(failures, "d2.replacedBySymlink", swap::close);
                    check(failures, !swap.isDeleted() && Files.isSymbolicLink(swap.path()), "d2: symlink deleted");
                    Files.deleteIfExists(swap.path());
                }
                if (swap.fileKey() != null) {
                    Files.createDirectory(swap.path());
                    Path decoy = Files.write(swap.path().resolve("decoy.txt"), keep, StandardOpenOption.CREATE_NEW);
                    expectIoFailure(failures, "d3.replacedByNewDir", swap::close);
                    check(failures, !swap.isDeleted() && Arrays.equals(keep, Files.readAllBytes(decoy)), "d3: decoy deleted");
                    if (pathExistsNoFollow(swap.path())) deleteDirectoryTreeChecked(swap.path());
                } else {
                    LOGGER.info("[W3_RELOAD_03] skipping inode-replacement check (fileKey == null)");
                }
            } finally {
                if (!pathExistsNoFollow(swap.path()) && pathExistsNoFollow(movedOrig)) {
                    Files.move(movedOrig, swap.path());
                }
            }
            if (parentKey != null && stagingKey != null) {
                expectIoFailure(failures, "d3.parentFileKeyMismatch",
                        () -> new OwnedDatapack(datapacksDir, stagingKey, swap.path(), swap.fileKey(), true).close());
                check(failures, pathExistsNoFollow(swap.path()), "d3: deleted despite parentFileKey mismatch");
            }
            swap.close();
            check(failures, swap.isDeleted() && !pathExistsNoFollow(swap.path()), "d3: restored original not deleted");

            // (d4) Boundary rejections: ownedDir == expectedParent, ../sibling, and missing prefix.
            expectIoFailure(failures, "d4.equalsParent",
                    () -> new OwnedDatapack(datapacksDir, parentKey, datapacksDir, parentKey, true).close());
            Path sibling = Files.createDirectory(stagingDir.resolve(PROBE_PACK_PREFIX + "sibling"));
            Path siblingFile = Files.write(sibling.resolve("keep.txt"), keep, StandardOpenOption.CREATE_NEW);
            Path traversal = datapacksDir.resolve("../staging/" + PROBE_PACK_PREFIX + "sibling");
            expectIoFailure(failures, "d4.dotDotSibling",
                    () -> new OwnedDatapack(datapacksDir, parentKey, traversal, readFileKey(sibling), true).close());
            check(failures, Arrays.equals(keep, Files.readAllBytes(siblingFile)), "d4: sibling mutated");
            Path unprefixed = Files.createDirectory(datapacksDir.resolve("unprefixed_pack"));
            try {
                Path uFile = Files.write(unprefixed.resolve("keep.txt"), keep, StandardOpenOption.CREATE_NEW);
                expectIoFailure(failures, "d4.missingPrefix",
                        () -> new OwnedDatapack(datapacksDir, parentKey, unprefixed, readFileKey(unprefixed), true).close());
                check(failures, Arrays.equals(keep, Files.readAllBytes(uFile)), "d4: unprefixed dir mutated");
            } finally {
                deleteDirectoryTreeChecked(unprefixed);
            }

            // (d5) POSIX 0500 non-writable subdir throws IOException with suppressed errors; 0700 restores cleanup.
            boolean ranPosix0500 = posix && isNonRootUnix(tempRoot);
            if (ranPosix0500) {
                OwnedDatapack locked = createOwnedCopperShieldDatapack(datapacksDir);
                Path lockedDir = locked.path().resolve("data/minecraft/recipe");
                Path lockedFile = lockedDir.resolve("shield.json");
                Files.setPosixFilePermissions(lockedDir, PosixFilePermissions.fromString("r-x------"));
                try {
                    IOException thrown = expectIoFailure(failures, "d5.posix0500", locked::close);
                    check(failures, thrown != null && thrown.getSuppressed().length >= 1, "d5: missing suppressed errors");
                    check(failures, !locked.isDeleted() && pathExistsNoFollow(lockedFile), "d5: locked file removed");
                } finally {
                    Files.setPosixFilePermissions(lockedDir, PosixFilePermissions.fromString("rwx------"));
                }
                locked.close();
                check(failures, locked.isDeleted() && !pathExistsNoFollow(locked.path()), "d5: close after 0700 failed");
            } else {
                LOGGER.info("[W3_RELOAD_03] skipping POSIX 0500 check (posix={})", posix);
            }
            verifyIntact.run();
            LOGGER.info("[W3_RELOAD_03] ownedDatapackChecks posix={} fileKeyPresent={} ranPosix0500={}",
                    posix, parentKey != null, ranPosix0500);
        } finally {
            try {
                if (pathExistsNoFollow(tempRoot)) deleteDirectoryTreeChecked(tempRoot);
            } catch (IOException ex) {
                LOGGER.error("[W3_RELOAD_03] failed to delete tempRoot {}", tempRoot, ex);
                failures.add("finally: failed to delete tempRoot: " + ex);
            }
        }
    }

    private static Path writeSentinelPack(Path dir, byte[] mcmeta, byte[] sentinel) throws IOException {
        Files.createDirectory(dir);
        Files.write(dir.resolve("pack.mcmeta"), mcmeta, StandardOpenOption.CREATE_NEW);
        Files.write(dir.resolve("sentinel.txt"), sentinel, StandardOpenOption.CREATE_NEW);
        return dir;
    }

    private static void assertSentinelsIntact(
            List<String> failures, Path datapacksDir, PackRepository repo, Set<String> expectedEntries,
            List<String> expectedSelected, Path s1, byte[] s1Meta, byte[] s1Txt, Path s2, byte[] s2Meta, byte[] s2Txt) {
        try {
            Set<String> expectedFiles = Set.of("pack.mcmeta", "sentinel.txt");
            Set<String> actual = snapshotEntryNames(datapacksDir);
            check(failures, actual.equals(expectedEntries), "entries mismatch: " + expectedEntries + " vs " + actual);
            check(failures, snapshotEntryNames(s1).equals(expectedFiles)
                    && Arrays.equals(s1Meta, Files.readAllBytes(s1.resolve("pack.mcmeta")))
                    && Arrays.equals(s1Txt, Files.readAllBytes(s1.resolve("sentinel.txt"))), "sentinel1 altered");
            check(failures, snapshotEntryNames(s2).equals(expectedFiles)
                    && Arrays.equals(s2Meta, Files.readAllBytes(s2.resolve("pack.mcmeta")))
                    && Arrays.equals(s2Txt, Files.readAllBytes(s2.resolve("sentinel.txt"))), "sentinel2 altered");
            check(failures, List.copyOf(repo.getSelectedIds()).equals(expectedSelected),
                    "selection mismatch: " + expectedSelected + " vs " + repo.getSelectedIds());
        } catch (IOException ex) {
            failures.add("sentinel verification failed: " + ex);
        }
    }

    private static IOException expectIoFailure(List<String> failures, String label, IoRunnable action) {
        try {
            action.run();
            failures.add(label + ": expected IOException, but succeeded");
            return null;
        } catch (IOException ex) {
            return ex;
        }
    }

    private static boolean isNonRootUnix(Path path) {
        try {
            return Files.getAttribute(path, "unix:uid") instanceof Number n && n.longValue() != 0L;
        } catch (IOException | UnsupportedOperationException ex) {
            return false;
        }
    }

    // ---- Shared cross-tick session & gated 3-phase runner ----

    private abstract static class ReloadTestSession {
        private enum Lifecycle { WAIT_SETTLE, PRE_R1, BODY }

        final GameTestHelper helper;
        final MinecraftServer server;
        final LocalModpackKnowledgeService knowledgeService;
        final GameEventCapture eventCapture;
        final String batchName, tag, threadPrefix;
        final long abortTick, drainGuardTick;
        final SessionContext session;
        final TurnGameContextCapture turnCtx = verifiedCarriedContext();
        final Thread serverThread = Thread.currentThread();
        final List<String> failures = new ArrayList<>();
        private final StoppingListener stoppingListener;
        private final Executor indexExecutor;

        private Lifecycle lifecycle;
        private long preGen = -1L;
        private DefaultTurnEvidenceProvider evidenceProvider;
        TrackedWorker worker;
        private ModpackKnowledgePort originalPort, installedProxy;
        private boolean portInstalled;
        ObservingPortHandler portObserver;
        volatile IndexGate activeGate;
        private volatile CompletableFuture<ReadSnapshot> pendingRead;
        private volatile CompletableFuture<Void> publishDone, settleMarker;
        private volatile boolean stoppingListenerRegistered, cleanupStarted, done;
        boolean expectKnowledgeSettle;
        private long lastProcessedTick = -1L;

        ReloadTestSession(GameTestHelper helper, LocalModpackKnowledgeService ks, GameEventCapture ec,
                String batchName, String tag, String threadPrefix, String sessionPrefix,
                long abortTick, long drainGuardTick) {
            this.helper = helper;
            this.server = helper.getLevel().getServer();
            this.knowledgeService = ks;
            this.eventCapture = ec;
            this.batchName = batchName;
            this.tag = tag;
            this.threadPrefix = threadPrefix;
            this.abortTick = abortTick;
            this.drainGuardTick = drainGuardTick;
            this.session = new SessionContext(sessionPrefix + "-sess", sessionPrefix + "-save", UUID.randomUUID().toString());
            this.stoppingListener = new StoppingListener(this.server, this);
            this.indexExecutor = ks == null ? null : readLiveSingleThreadIndexExecutor(ks);
            this.expectKnowledgeSettle = ks != null;
            this.lifecycle = ks == null ? Lifecycle.BODY : Lifecycle.WAIT_SETTLE;
        }

        void register() {
            ACTIVE_RUNS.put(batchName, this);
            try {
                NeoForge.EVENT_BUS.register(stoppingListener);
                stoppingListenerRegistered = true;
            } catch (Throwable ex) {
                ACTIVE_RUNS.remove(batchName, this);
                throw ex;
            }
            helper.onEachTick(this::tick);
        }

        abstract String describeBodyState();
        void onBeforePreR1() throws Exception {}
        void onPreR1Ready(long tick) throws Exception {}
        abstract void stepBody(long tick) throws Exception;
        void onCleanupBeforePortRestore() {}
        void onCleanupResources(boolean running) {}
        void onFinalizeChecks(boolean portRestored) {}

        private String describeState() {
            return lifecycle == Lifecycle.BODY ? describeBodyState() : lifecycle.name();
        }

        final void check(boolean cond, String msg) {
            if (!cond) failures.add(msg);
        }

        final boolean runStep(String label, ThrowingRunnable action) {
            try {
                action.run();
                return true;
            } catch (Throwable ex) {
                LOGGER.error("[{}] {} failed", tag, label, ex);
                failures.add(label + " failed: " + ex);
                return false;
            }
        }

        private void tick() {
            if (done) return;
            long tick = helper.getTick();
            if (tick == lastProcessedTick) return;
            lastProcessedTick = tick;
            if (!server.isRunning()) {
                failures.add("server stopped before test completed at tick " + tick);
                abortForShutdown();
                finishTest(helper, tag, failures);
                return;
            }
            boolean startedCleanupThisTick = false;
            if (!cleanupStarted) {
                if (tick >= abortTick) {
                    failures.add("timed out at tick " + tick + " in " + describeState()
                            + (knowledgeService == null ? "" : " settle=" + describeSettleState(eventCapture, knowledgeService)));
                    beginCleanup(true);
                } else {
                    try {
                        stepLifecycle(tick);
                    } catch (Throwable ex) {
                        LOGGER.error("[{}] unexpected error at tick {} in {}", tag, tick, describeState(), ex);
                        failures.add("unexpected error in " + describeState() + ": " + ex);
                        beginCleanup(true);
                    }
                }
                startedCleanupThisTick = cleanupStarted;
            }
            if (!cleanupStarted || done) return;
            boolean ready;
            try {
                ready = stepDrain(tick, !startedCleanupThisTick);
            } catch (Throwable ex) {
                LOGGER.error("[{}] cleanup drain error at tick {}", tag, tick, ex);
                failures.add("cleanup drain error: " + ex);
                ready = true;
            }
            if (ready) {
                runStep("cleanup: finalizeChecks", this::finalizeChecks);
                done = true;
                unregisterStoppingListener();
                ACTIVE_RUNS.remove(batchName, this);
                finishTest(helper, tag, failures); // Outside try/catch: helper.fail throws GameTestAssertException.
            }
        }

        private void stepLifecycle(long tick) throws Exception {
            switch (lifecycle) {
                case WAIT_SETTLE -> {
                    PollStatus st = pollSettle(tick, abortTick);
                    if (st == PollStatus.PENDING) return;
                    if (st != PollStatus.READY) {
                        failures.add("initial settle ended with " + st + ": " + describeSettleState(eventCapture, knowledgeService));
                        beginCleanup(server.isRunning());
                        return;
                    }
                    // Track worker immediately; tick()'s try/catch runs beginCleanup on any subsequent failure.
                    worker = new TrackedWorker(threadPrefix + "reader");
                    DefaultInformationVisibilityPolicy policy = new DefaultInformationVisibilityPolicy();
                    evidenceProvider = new DefaultTurnEvidenceProvider(
                            knowledgeService, new SaveScopedInventoryService(policy), policy);
                    originalPort = getPortDirect(eventCapture);
                    String cls = originalPort == null ? "null" : originalPort.getClass().getName();
                    LOGGER.info("[{}] start settle={} originalPortClass={}",
                            tag, describeSettleState(eventCapture, knowledgeService), cls);
                    if (!EXPECTED_ASYNC_PORT_CLASS.equals(cls)) {
                        throw new IllegalStateException("Expected originalPort=" + EXPECTED_ASYNC_PORT_CLASS + ", got " + cls);
                    }
                    if (indexExecutor == null) {
                        throw new IllegalStateException("Expected live owned single-thread indexExecutor");
                    }
                    onBeforePreR1();
                    preGen = eventCapture.getKnowledgeGeneration();
                    submitRead();
                    lifecycle = Lifecycle.PRE_R1;
                }
                case PRE_R1 -> {
                    ReadSnapshot pre = takeRead(tick, abortTick, "preR1");
                    if (pre == null) return;
                    LOGGER.info("[{}] preR1 {}", tag, pre.describe());
                    checkSteadySnapshot(failures, "preR1", pre, true, preGen, IRON_INGOT);
                    if (!failures.isEmpty()) { beginCleanup(true); return; }
                    lifecycle = Lifecycle.BODY;
                    onPreR1Ready(tick);
                }
                case BODY -> stepBody(tick);
            }
        }

        void installPortProxy() {
            portObserver = new ObservingPortHandler(originalPort, eventCapture, this::captureSnapshot);
            installedProxy = (ModpackKnowledgePort) Proxy.newProxyInstance(
                    ModpackKnowledgePort.class.getClassLoader(), new Class<?>[] {ModpackKnowledgePort.class}, portObserver);
            setPortDirect(eventCapture, installedProxy);
            portInstalled = true;
        }

        ReadSnapshot captureSnapshot() {
            Thread cur = Thread.currentThread();
            long req = knowledgeService.requestedGeneration();
            long pub = knowledgeService.publishedGeneration();
            long curGen = knowledgeService.currentGeneration();
            ModpackKnowledgePort.RecipeQueryResult res = knowledgeService.findRecipes(SHIELD_ID, true, 8);
            KnowledgeEvidenceBundle ev = evidenceProvider.resolveEvidence(session, SHIELD_QUERY, turnCtx);
            return new ReadSnapshot(cur != serverThread, cur.getName(), req, pub, curGen,
                    toSample(res.freshness(), List.of(), res.recipes()),
                    toSample(ev.dataFreshness(), ev.unknownReasons(), ev.recipes()));
        }

        void submitRead() {
            pendingRead = CompletableFuture.supplyAsync(this::captureSnapshot, worker.executor);
        }

        ReadSnapshot takeRead(long tick, long deadlineTick, String label) {
            CompletableFuture<ReadSnapshot> fut = pendingRead;
            if (fut == null) {
                failures.add(label + ": missing pendingRead future");
                beginCleanup(server.isRunning());
                return null;
            }
            PollStatus st = pollFuture(fut, server.isRunning(), tick, deadlineTick, POLL_SLICE_MILLIS);
            if (st == PollStatus.PENDING) return null;
            pendingRead = null;
            if (st != PollStatus.READY) {
                fut.cancel(true);
                failures.add(label + ": off-thread read ended with " + st + " at tick " + tick);
                beginCleanup(server.isRunning());
                return null;
            }
            try {
                ReadSnapshot snap = fut.join();
                if (snap == null) {
                    failures.add(label + ": off-thread read returned null");
                    beginCleanup(server.isRunning());
                    return null;
                }
                return snap;
            } catch (Throwable ex) {
                failures.add(label + ": off-thread read failed: " + ex);
                beginCleanup(server.isRunning());
                return null;
            }
        }

        GatedDispatchRunner startGatedPhase(String label, long genBefore, long expectedGen,
                String oldIng, String newIng, BooleanSupplier captureReady, Runnable onCaptureReady) {
            submitRead();
            return new GatedDispatchRunner(label, genBefore, expectedGen, oldIng, newIng, captureReady, onCaptureReady);
        }

        private IndexGate enqueueGateAndForward(RuntimeKnowledgeCapture cap) {
            IndexGate gate = new IndexGate(serverThread, TimeUnit.SECONDS.toMillis(GATE_SAFETY_SECONDS));
            CompletableFuture<Void> marker = new CompletableFuture<>();
            activeGate = gate;
            publishDone = marker;
            boolean forwarded = false;
            try {
                indexExecutor.execute(gate);
                portObserver.forwardOne(cap);
                forwarded = true;
                indexExecutor.execute(() -> marker.complete(null));
                return gate;
            } catch (Throwable ex) {
                if (!forwarded) portObserver.deferredCaptures.add(cap);
                releaseActiveGate();
                marker.cancel(false);
                publishDone = null;
                throw ex;
            }
        }

        void releaseActiveGate() {
            IndexGate g = activeGate;
            activeGate = null;
            if (g != null) g.release();
        }

        void drainObserverErrors(String ctx) {
            if (portObserver == null) return;
            for (String err; (err = portObserver.observerErrors.poll()) != null; ) {
                failures.add(ctx + ": observer error: " + err);
            }
        }

        void forwardDeferredCaptures() {
            if (portObserver == null || originalPort == null) return;
            for (RuntimeKnowledgeCapture cap : portObserver.drainDeferred()) {
                runStep("cleanup: forward deferred gen=" + cap.generation(), () -> originalPort.updateFromCapture(cap));
            }
        }

        void discardDeferredCaptures() {
            if (portObserver == null) return;
            List<RuntimeKnowledgeCapture> dropped = portObserver.drainDeferred();
            if (!dropped.isEmpty()) LOGGER.info("[{}] discarded {} unforwarded deferred capture(s)", tag, dropped.size());
        }

        void runLoginSyncCheck(String label, String playerName) throws Exception {
            long genB = eventCapture.getKnowledgeGeneration(), reqB = knowledgeService.requestedGeneration();
            long pubB = knowledgeService.publishedGeneration(), curB = knowledgeService.currentGeneration();
            int pB = portObserver.pendingCount.get(), dB = portObserver.dispatchCount.get(), fB = portObserver.forwardedCount.get();
            ServerPlayer fake = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), playerName));
            invokeOnDatapackSync(eventCapture, new OnDatapackSyncEvent(server.getPlayerList(), fake));
            long genA = eventCapture.getKnowledgeGeneration(), reqA = knowledgeService.requestedGeneration();
            long pubA = knowledgeService.publishedGeneration(), curA = knowledgeService.currentGeneration();
            int pD = portObserver.pendingCount.get() - pB, dD = portObserver.dispatchCount.get() - dB;
            int fD = portObserver.forwardedCount.get() - fB;
            boolean inList = server.getPlayerList().getPlayers().contains(fake);
            LOGGER.info("[{}] {} gen={}->{} req={}->{} pub={}->{} pDelta={} dDelta={} inPlayerList={}",
                    tag, label, genB, genA, reqB, reqA, pubB, pubA, pD, dD, inList);
            check(pD == 0 && dD == 0 && fD == 0, label + ": expected 0/0/0 deltas, got " + pD + "/" + dD + "/" + fD);
            check(genA == genB && reqA == reqB && pubA == pubB && curA == curB,
                    label + ": gen/req/pub/cur changed to " + genA + "/" + reqA + "/" + pubA + "/" + curA);
            check(!inList, label + ": fakePlayer unexpectedly present in PlayerList");
        }

        private CompletableFuture<Void> tryEnqueueMarker() {
            if (indexExecutor == null) return null;
            CompletableFuture<Void> marker = new CompletableFuture<>();
            try {
                indexExecutor.execute(() -> marker.complete(null));
                return marker;
            } catch (RejectedExecutionException ex) {
                return null;
            }
        }

        private PollStatus pollSettle(long tick, long deadlineTick) {
            if (isKnowledgeSettled(eventCapture, knowledgeService)) { settleMarker = null; return PollStatus.READY; }
            if (!server.isRunning()) return PollStatus.STOPPING;
            if (tick >= deadlineTick) return PollStatus.TIMED_OUT;
            if (getActiveCaptureSession(eventCapture) != null) return PollStatus.PENDING; // ServerTickEvent.Post drives slices.
            if (eventCapture.getLatestKnowledgeCapture().isEmpty()) { parkSlice(); return PollStatus.PENDING; }
            if (settleMarker == null) {
                settleMarker = tryEnqueueMarker();
                if (settleMarker == null) { parkSlice(); return PollStatus.PENDING; }
            }
            boolean wasDone = settleMarker.isDone();
            PollStatus st = pollFuture(settleMarker, server.isRunning(), tick, deadlineTick, POLL_SLICE_MILLIS);
            if (st != PollStatus.READY) return st;
            settleMarker = null;
            if (isKnowledgeSettled(eventCapture, knowledgeService)) return PollStatus.READY;
            if (wasDone) parkSlice(); // Cap per-tick wait at one POLL_SLICE_MILLIS.
            return PollStatus.PENDING;
        }

        private boolean stepDrain(long tick, boolean allowWait) {
            if (!server.isRunning()) {
                failures.add("server stopped during cleanup drain at tick " + tick);
                abortForShutdown();
                return true;
            }
            boolean settled = !expectKnowledgeSettle || isKnowledgeSettled(eventCapture, knowledgeService);
            boolean workerStopped = worker == null || worker.isFullyStopped();
            if ((settled && workerStopped) || tick >= drainGuardTick) return true;
            if (!allowWait) return false;
            if (!settled) {
                PollStatus st = pollSettle(tick, drainGuardTick);
                if (st == PollStatus.STOPPING || st == PollStatus.INTERRUPTED) {
                    failures.add("cleanup drain ended with " + st + " at tick " + tick);
                    return true;
                }
                return st == PollStatus.TIMED_OUT || (st == PollStatus.READY && (worker == null || worker.isFullyStopped()));
            }
            return worker.pollStop(POLL_SLICE_MILLIS);
        }

        final synchronized void beginCleanup(boolean allowRunningServerOps) {
            runStep("cleanup: releaseGate", this::releaseActiveGate);
            if (cleanupStarted) {
                if (!allowRunningServerOps) {
                    runStep("cleanup: cancelSettle", () -> {
                        if (settleMarker != null) { settleMarker.cancel(false); settleMarker = null; }
                    });
                }
                if (worker != null) runStep("cleanup: worker shutdownNow", worker::shutdownNow);
                return;
            }
            cleanupStarted = true;
            runStep("cleanup: cancelFutures", () -> {
                if (pendingRead != null) { pendingRead.cancel(true); pendingRead = null; }
                if (publishDone != null) { publishDone.cancel(false); publishDone = null; }
                if (settleMarker != null) { settleMarker.cancel(false); settleMarker = null; }
            });
            if (portObserver != null) {
                runStep("cleanup: drain observer errors", () -> {
                    portObserver.holdDispatch = false;
                    drainObserverErrors("cleanup");
                });
            }
            runStep("cleanup: beforePortRestore", this::onCleanupBeforePortRestore);
            if (portInstalled && originalPort != null) {
                runStep("cleanup: restore port", () -> {
                    ModpackKnowledgePort cur = getPortDirect(eventCapture);
                    if (cur == installedProxy) setPortDirect(eventCapture, originalPort);
                    else if (cur != originalPort) failures.add("cleanup: port changed externally; kept " + cur);
                    portInstalled = false;
                });
            }
            boolean running = allowRunningServerOps && server.isRunning();
            runStep("cleanup: resources", () -> onCleanupResources(running));
            if (running && server.isRunning() && expectKnowledgeSettle) {
                runStep("cleanup: enqueue settle marker", () -> {
                    if (!isKnowledgeSettled(eventCapture, knowledgeService)
                            && getActiveCaptureSession(eventCapture) == null) {
                        settleMarker = tryEnqueueMarker();
                    }
                });
            }
            if (worker != null) runStep("cleanup: worker shutdownNow", worker::shutdownNow);
        }

        private void finalizeChecks() {
            drainObserverErrors("finalize");
            boolean portRestored = originalPort == null || getPortDirect(eventCapture) == originalPort;
            check(portRestored, "cleanup: original modpackKnowledgePort was not restored");
            if (expectKnowledgeSettle && server.isRunning() && !isKnowledgeSettled(eventCapture, knowledgeService)) {
                failures.add("cleanup: knowledge did not settle: " + describeSettleState(eventCapture, knowledgeService));
            }
            if (worker != null && !worker.isFullyStopped()) {
                failures.add("cleanup: worker did not terminate (terminated="
                        + worker.executor.isTerminated() + ", alive=" + worker.aliveCount() + ")");
            }
            List<String> leaked = findLiveThreads(threadPrefix);
            check(leaked.isEmpty(), "cleanup: leaked threads: " + leaked);
            onFinalizeChecks(portRestored);
        }

        private void unregisterStoppingListener() {
            if (!stoppingListenerRegistered) return;
            stoppingListenerRegistered = false;
            try {
                NeoForge.EVENT_BUS.unregister(stoppingListener);
            } catch (Throwable ex) {
                LOGGER.warn("[{}] failed to unregister stopping listener: {}", tag, ex.toString());
            }
        }

        void onAfterBatch(MinecraftServer srv) {
            finishExternal(!cleanupStarted && srv != null && srv.isRunning());
        }

        void abortForShutdown() {
            finishExternal(false);
        }

        private void finishExternal(boolean allowRunning) {
            try {
                done = true;
                beginCleanup(allowRunning);
            } catch (Throwable ex) {
                LOGGER.error("[{}] external cleanup failed (allowRunning={})", tag, allowRunning, ex);
            } finally {
                unregisterStoppingListener();
                ACTIVE_RUNS.remove(batchName, this);
            }
        }

        final class GatedDispatchRunner {
            enum Stage { WAIT_BEFORE_DISPATCH, WAIT_CAPTURE_DONE, WAIT_GATE_ENTERED, WAIT_PENDING_BUILD, WAIT_PUBLISH, WAIT_AFTER_PUBLISH }

            private final String label, oldIng, newIng;
            private final long genBefore, expectedGen;
            private final BooleanSupplier captureReady;
            private final Runnable onCaptureReady;
            Stage stage = Stage.WAIT_BEFORE_DISPATCH;
            private IndexGate gate;
            private long pendingBuildDeadline;

            GatedDispatchRunner(String label, long genBefore, long expectedGen, String oldIng, String newIng,
                    BooleanSupplier captureReady, Runnable onCaptureReady) {
                this.label = label;
                this.genBefore = genBefore;
                this.expectedGen = expectedGen;
                this.oldIng = oldIng;
                this.newIng = newIng;
                this.captureReady = captureReady;
                this.onCaptureReady = onCaptureReady;
            }

            StepResult step(long tick) {
                if (stage == Stage.WAIT_BEFORE_DISPATCH) {
                    ReadSnapshot snap = takeRead(tick, abortTick, label + ".beforeDispatch");
                    if (snap == null) return cleanupStarted ? StepResult.ABORT : StepResult.CONTINUE;
                    int fwd = portObserver.forwardedCount.get();
                    LOGGER.info("[{}] phase={} beforeDispatch forwarded={} dispatchCalls={} {}",
                            tag, label, fwd, portObserver.dispatchCount.get(), snap.describe());
                    check(fwd == 0, label + ".beforeDispatch: expected forwarded=0, got " + fwd);
                    checkPendingSnapshot(failures, label + ".beforeDispatch", snap, true, expectedGen, genBefore, oldIng);
                    stage = Stage.WAIT_CAPTURE_DONE;
                }
                if (stage == Stage.WAIT_CAPTURE_DONE) {
                    if (!captureReady.getAsBoolean()) return StepResult.CONTINUE; // Unparked for ServerTickEvent.Post.
                    if (onCaptureReady != null) onCaptureReady.run();
                    List<RuntimeKnowledgeCapture> held = portObserver.drainDeferred();
                    if (held.isEmpty()) {
                        failures.add(label + ": capture completed with empty deferredCaptures");
                        return StepResult.ABORT;
                    }
                    check(held.size() == 1, label + ": expected 1 deferred capture, got " + held.size());
                    RuntimeKnowledgeCapture cap = held.get(held.size() - 1);
                    check(cap.generation() == expectedGen, label + ": expected deferred gen=" + expectedGen + ", got " + cap.generation());
                    gate = enqueueGateAndForward(cap);
                    pendingBuildDeadline = Math.min(abortTick, tick + PENDING_BUILD_MAX_TICKS);
                    stage = Stage.WAIT_GATE_ENTERED;
                    return StepResult.CONTINUE;
                }
                if (stage == Stage.WAIT_GATE_ENTERED) {
                    PollStatus st = pollFuture(gate.entered, server.isRunning(), tick, pendingBuildDeadline, POLL_SLICE_MILLIS);
                    if (st == PollStatus.PENDING) return StepResult.CONTINUE;
                    if (st != PollStatus.READY || !gate.isStillHeld()) {
                        failures.add(label + ".pendingBuild: gate not held on entry (st=" + st + ", gate=" + gate.describe() + ")");
                        releaseActiveGate();
                        return StepResult.ABORT;
                    }
                    submitRead();
                    stage = Stage.WAIT_PENDING_BUILD;
                    return StepResult.CONTINUE;
                }
                if (stage == Stage.WAIT_PENDING_BUILD) {
                    ReadSnapshot snap = takeRead(tick, pendingBuildDeadline, label + ".pendingBuild");
                    if (snap == null) return cleanupStarted ? StepResult.ABORT : StepResult.CONTINUE;
                    boolean gateHeld = gate.isStillHeld();
                    String gateDesc = gate.describe();
                    CompletableFuture<Void> marker = publishDone;
                    boolean markerDone = marker == null || marker.isDone();
                    long pubNow = knowledgeService.publishedGeneration(), curNow = knowledgeService.currentGeneration();
                    int fwd = portObserver.forwardedCount.get();
                    releaseActiveGate();
                    LOGGER.info("[{}] phase={} pendingBuild forwarded={} gate={} publishDone={} pub={} cur={} {}",
                            tag, label, fwd, gateDesc, markerDone, pubNow, curNow, snap.describe());
                    check(fwd == 1, label + ".pendingBuild: expected forwarded=1, got " + fwd);
                    check(gateHeld, label + ".pendingBuild: gate not held during read: " + gateDesc);
                    check(!markerDone, label + ".pendingBuild: publishDone completed before gate release");
                    check(pubNow == genBefore && curNow == genBefore,
                            label + ".pendingBuild: expected pub/cur=" + genBefore + ", got " + pubNow + "/" + curNow);
                    checkPendingSnapshot(failures, label + ".pendingBuild", snap, true, expectedGen, genBefore, oldIng);
                    stage = Stage.WAIT_PUBLISH;
                    return StepResult.CONTINUE;
                }
                if (stage == Stage.WAIT_PUBLISH) {
                    CompletableFuture<Void> marker = publishDone;
                    if (marker == null) {
                        failures.add(label + ".publish: missing publishDone marker");
                        return StepResult.ABORT;
                    }
                    PollStatus st = pollFuture(marker, server.isRunning(), tick, abortTick, POLL_SLICE_MILLIS);
                    if (st == PollStatus.PENDING) return StepResult.CONTINUE;
                    publishDone = null;
                    if (st != PollStatus.READY || marker.isCompletedExceptionally()) {
                        boolean exceptional = marker.isCompletedExceptionally();
                        boolean cancelled = marker.isCancelled();
                        marker.cancel(false);
                        failures.add(label + ".publish: ended with " + st + " (completedExceptionally="
                                + exceptional + ", cancelled=" + cancelled + ") at tick " + tick);
                        return StepResult.ABORT;
                    }
                    boolean published = isPublished(knowledgeService, expectedGen)
                            && eventCapture.getKnowledgeGeneration() == expectedGen
                            && knowledgeService.requestedGeneration() == expectedGen
                            && knowledgeService.publishedGeneration() == expectedGen
                            && knowledgeService.currentGeneration() == expectedGen;
                    if (!published) {
                        failures.add(label + ".publish: expected settled gen=" + expectedGen + ", got "
                                + describeSettleState(eventCapture, knowledgeService));
                        return StepResult.ABORT;
                    }
                    submitRead();
                    stage = Stage.WAIT_AFTER_PUBLISH;
                    return StepResult.CONTINUE;
                }
                ReadSnapshot snap = takeRead(tick, abortTick, label + ".afterPublish");
                if (snap == null) return cleanupStarted ? StepResult.ABORT : StepResult.CONTINUE;
                LOGGER.info("[{}] phase={} afterPublish {}", tag, label, snap.describe());
                checkSteadySnapshot(failures, label + ".afterPublish", snap, true, expectedGen, newIng);
                drainObserverErrors(label);
                return StepResult.DONE;
            }
        }
    }

    // ---- OwnedDatapack & checked filesystem helpers ----

    private static OwnedDatapack createOwnedCopperShieldDatapack(Path datapacksDir) throws IOException {
        return createOwnedDatapack(datapacksDir, dir -> {
            Files.createDirectories(dir.resolve("data/minecraft/recipe"));
            Files.writeString(dir.resolve("pack.mcmeta"), PACK_MCMETA, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            Files.writeString(dir.resolve("data/minecraft/recipe/shield.json"), COPPER_SHIELD_JSON,
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        });
    }

    private static OwnedDatapack createOwnedDatapack(Path datapacksDir, IoConsumer<Path> initializer) throws IOException {
        Objects.requireNonNull(datapacksDir, "datapacksDir");
        Objects.requireNonNull(initializer, "initializer");
        Path expectedParent = datapacksDir.toAbsolutePath().normalize();
        BasicFileAttributes parentAttrs;
        try {
            parentAttrs = Files.readAttributes(expectedParent, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException missing) {
            Files.createDirectories(expectedParent);
            parentAttrs = Files.readAttributes(expectedParent, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        }
        if (parentAttrs.isSymbolicLink() || !parentAttrs.isDirectory()) {
            throw new IOException("datapacksDir must be a real directory (not symlink/file): " + expectedParent);
        }
        Path ownedDir = Files.createTempDirectory(expectedParent, PROBE_PACK_PREFIX).toAbsolutePath().normalize();
        Object fileKey;
        try {
            fileKey = readFileKey(ownedDir);
        } catch (Throwable attrEx) {
            try { Files.delete(ownedDir); } catch (Throwable delEx) { attrEx.addSuppressed(delEx); }
            throw attrEx;
        }
        OwnedDatapack owned = new OwnedDatapack(expectedParent, parentAttrs.fileKey(), ownedDir, fileKey, true);
        try {
            initializer.accept(ownedDir);
            return owned;
        } catch (Throwable initEx) {
            try { owned.close(); } catch (Throwable closeEx) { initEx.addSuppressed(closeEx); }
            throw initEx;
        }
    }

    private static void closeIfNonNull(OwnedDatapack pack) throws IOException {
        if (pack != null) pack.close();
    }

    private static final class OwnedDatapack implements Closeable {
        private final Path expectedParent, ownedDir;
        private final Object parentFileKey, fileKey;
        private final String packId;
        private final boolean created;
        private boolean deleted;

        OwnedDatapack(Path expectedParent, Object parentFileKey, Path ownedDir, Object fileKey, boolean created) {
            this.expectedParent = Objects.requireNonNull(expectedParent, "expectedParent").toAbsolutePath().normalize();
            this.parentFileKey = parentFileKey;
            this.ownedDir = Objects.requireNonNull(ownedDir, "ownedDir");
            this.fileKey = fileKey;
            Path fn = this.ownedDir.toAbsolutePath().normalize().getFileName();
            this.packId = "file/" + (fn == null ? "" : fn.toString());
            this.created = created;
        }

        Path path() { return ownedDir; }
        String packId() { return packId; }
        Object fileKey() { return fileKey; }
        synchronized boolean isDeleted() { return deleted; }

        @Override public synchronized void close() throws IOException {
            if (!created || deleted) return;
            Path normalized = ownedDir.toAbsolutePath().normalize();
            if (!Objects.equals(normalized.getParent(), expectedParent)) {
                throw new IOException("Refusing to delete path outside " + expectedParent + ": " + normalized);
            }
            Path fn = normalized.getFileName();
            if (fn == null || !fn.toString().startsWith(PROBE_PACK_PREFIX)) {
                throw new IOException("Refusing to delete path without prefix " + PROBE_PACK_PREFIX + ": " + normalized);
            }
            BasicFileAttributes parentAttrs = readAttrsOrNull(expectedParent);
            if (parentAttrs == null) { deleted = true; return; }
            if (parentAttrs.isSymbolicLink() || !parentAttrs.isDirectory()) {
                throw new IOException("Refusing to delete under non-directory/symlink parent: " + expectedParent);
            }
            if (parentFileKey != null && !Objects.equals(parentFileKey, parentAttrs.fileKey())) {
                throw new IOException("Refusing to delete under replaced parent (fileKey mismatch): " + expectedParent);
            }
            BasicFileAttributes attrs = readAttrsOrNull(normalized);
            if (attrs == null) { deleted = true; return; }
            if (attrs.isSymbolicLink()) throw new IOException("Refusing to delete symlink: " + normalized);
            if (!attrs.isDirectory()) throw new IOException("Refusing to delete non-directory: " + normalized);
            if (fileKey != null && !Objects.equals(fileKey, attrs.fileKey())) {
                throw new IOException("Refusing to delete replaced directory (fileKey mismatch): " + normalized);
            }
            deleteDirectoryTreeChecked(normalized);
            deleted = true;
        }
    }

    private static void deleteDirectoryTreeChecked(Path root) throws IOException {
        List<IOException> errors = new ArrayList<>();
        try {
            // Two-arg walkFileTree never follows symlinks; inner symlinks are unlinked in visitFile.
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    try { Files.delete(file); } catch (IOException ex) { errors.add(ex); }
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    errors.add(exc != null ? exc : new IOException("Failed to visit " + file));
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult postVisitDirectory(Path dir, IOException exc) {
                    if (exc != null) errors.add(exc);
                    try { Files.delete(dir); } catch (IOException ex) { errors.add(ex); }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ex) {
            errors.add(ex);
        }
        try {
            if (pathExistsNoFollow(root) && errors.isEmpty()) {
                errors.add(new IOException("Directory still exists after deletion: " + root));
            }
        } catch (IOException ex) {
            errors.add(ex);
        }
        if (!errors.isEmpty()) {
            IOException first = errors.get(0);
            IOException combined = new IOException("Failed to delete " + root + " (" + errors.size() + " error(s)): " + first, first);
            for (int i = 1; i < errors.size(); i++) combined.addSuppressed(errors.get(i));
            throw combined;
        }
    }

    private static BasicFileAttributes readAttrsOrNull(Path path) throws IOException {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException missing) {
            return null;
        }
    }

    private static boolean pathExistsNoFollow(Path path) throws IOException { return readAttrsOrNull(path) != null; }

    private static Object readFileKey(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).fileKey();
    }

    private static Set<String> snapshotEntryNames(Path dir) throws IOException {
        BasicFileAttributes attrs = readAttrsOrNull(dir);
        if (attrs == null) return Set.of();
        if (attrs.isSymbolicLink() || !attrs.isDirectory()) {
            throw new IOException("Expected real directory when snapshotting " + dir);
        }
        try (Stream<Path> entries = Files.list(dir)) {
            Set<String> names = new TreeSet<>();
            entries.forEach(p -> names.add(p.getFileName().toString()));
            return names;
        }
    }

    private static WorldDataConfiguration copyDataConfig(WorldDataConfiguration cfg) {
        DataPackConfig packs = cfg.dataPacks();
        return new WorldDataConfiguration(new DataPackConfig(packs.getEnabled(), packs.getDisabled()), cfg.enabledFeatures());
    }

    // ---- Bounded polling, IndexGate, TrackedWorker & observers ----

    private static PollStatus pollFuture(CompletableFuture<?> future, boolean serverRunning,
            long currentTick, long deadlineTick, long pollMillis) {
        if (future.isDone()) return PollStatus.READY;
        if (!serverRunning) return PollStatus.STOPPING;
        if (currentTick >= deadlineTick) return PollStatus.TIMED_OUT;
        try {
            future.get(pollMillis, TimeUnit.MILLISECONDS);
            return PollStatus.READY;
        } catch (TimeoutException ex) {
            return future.isDone() ? PollStatus.READY : PollStatus.PENDING;
        } catch (ExecutionException | CancellationException ex) {
            return PollStatus.READY;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return PollStatus.INTERRUPTED;
        }
    }

    private static void parkSlice() { LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(POLL_SLICE_MILLIS)); }

    private static final class IndexGate implements Runnable {
        private final Thread serverThread;
        private final long timeoutMillis;
        private final CountDownLatch releaseLatch = new CountDownLatch(1);
        final CompletableFuture<Void> entered = new CompletableFuture<>();
        final CompletableFuture<Void> done = new CompletableFuture<>();
        volatile boolean released, timedOut, interrupted, ranOnServerThread, exited;

        IndexGate(Thread serverThread, long timeoutMillis) {
            this.serverThread = serverThread;
            this.timeoutMillis = timeoutMillis;
        }

        @Override public void run() {
            try {
                if (Thread.currentThread() == serverThread) {
                    ranOnServerThread = true;
                    entered.complete(null);
                    return;
                }
                entered.complete(null);
                if (!releaseLatch.await(timeoutMillis, TimeUnit.MILLISECONDS)) timedOut = true;
            } catch (InterruptedException ex) {
                interrupted = true;
                Thread.currentThread().interrupt();
            } finally {
                exited = true;
                done.complete(null);
            }
        }

        void release() { released = true; releaseLatch.countDown(); }

        boolean isStillHeld() {
            return entered.isDone() && !exited && !timedOut && !interrupted && !released && !ranOnServerThread;
        }

        String describe() {
            return "{entered=" + entered.isDone() + ",exited=" + exited + ",timedOut=" + timedOut
                    + ",interrupted=" + interrupted + ",released=" + released + ",ranOnServerThread=" + ranOnServerThread + "}";
        }
    }

    private static final class TrackedWorker {
        private final ConcurrentLinkedQueue<Thread> createdThreads = new ConcurrentLinkedQueue<>();
        final ExecutorService executor;

        TrackedWorker(String threadName) {
            AtomicInteger idx = new AtomicInteger(0);
            this.executor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, threadName + "-" + idx.incrementAndGet());
                t.setDaemon(true);
                createdThreads.add(t);
                return t;
            });
        }

        void shutdownNow() { executor.shutdownNow(); }
        long aliveCount() { return createdThreads.stream().filter(Thread::isAlive).count(); }
        boolean isFullyStopped() { return executor.isTerminated() && createdThreads.stream().noneMatch(Thread::isAlive); }

        boolean pollStop(long millis) {
            try {
                if (!executor.isTerminated()) {
                    executor.awaitTermination(millis, TimeUnit.MILLISECONDS);
                } else {
                    for (Thread t : createdThreads) {
                        if (t.isAlive()) { t.join(millis); break; }
                    }
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return isFullyStopped();
        }
    }

    private static List<String> findLiveThreads(String prefix) {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.isAlive() && t.getName().startsWith(prefix))
                .map(Thread::getName).sorted().toList();
    }

    private record PendingCall(long generation, long seq, long selfNs, Thread thread, long latestGenAtPending,
            Object statsAtPending, IncrementalCaptureSession activeSessionAtPending,
            int dispatchCountAtPending, int forwardedCountAtPending, ReadSnapshot snapshot) {}

    private record DispatchCall(long generation, long seq, long latestGenAtDispatch, Object statsAtDispatch, boolean held) {}

    private static final class ObservingPortHandler implements InvocationHandler {
        private final ModpackKnowledgePort delegate;
        private final GameEventCapture eventCapture;
        private final Supplier<ReadSnapshot> snapshotSupplier;
        private final AtomicLong seqCounter = new AtomicLong(0L);
        final AtomicInteger pendingCount = new AtomicInteger(0);
        final AtomicInteger dispatchCount = new AtomicInteger(0);
        final AtomicInteger forwardedCount = new AtomicInteger(0);
        final ConcurrentLinkedQueue<PendingCall> pendingEvents = new ConcurrentLinkedQueue<>();
        final ConcurrentLinkedQueue<DispatchCall> dispatchEvents = new ConcurrentLinkedQueue<>();
        final ConcurrentLinkedQueue<RuntimeKnowledgeCapture> deferredCaptures = new ConcurrentLinkedQueue<>();
        final ConcurrentLinkedQueue<String> observerErrors = new ConcurrentLinkedQueue<>();
        volatile boolean holdDispatch;

        ObservingPortHandler(ModpackKnowledgePort delegate, GameEventCapture ec, Supplier<ReadSnapshot> snapshotSupplier) {
            this.delegate = delegate;
            this.eventCapture = ec;
            this.snapshotSupplier = snapshotSupplier;
        }

        void reset(boolean hold) {
            holdDispatch = hold;
            seqCounter.set(0L);
            pendingCount.set(0);
            dispatchCount.set(0);
            forwardedCount.set(0);
            pendingEvents.clear();
            dispatchEvents.clear();
            observerErrors.clear();
            if (!deferredCaptures.isEmpty()) {
                observerErrors.add("reset() called with " + deferredCaptures.size() + " unforwarded capture(s)");
                deferredCaptures.clear();
            }
        }

        void forwardOne(RuntimeKnowledgeCapture cap) {
            delegate.updateFromCapture(cap);
            forwardedCount.incrementAndGet();
        }

        List<RuntimeKnowledgeCapture> drainDeferred() {
            List<RuntimeKnowledgeCapture> out = new ArrayList<>();
            for (RuntimeKnowledgeCapture cap; (cap = deferredCaptures.poll()) != null; ) out.add(cap);
            return out;
        }

        @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if (method.getDeclaringClass() == Object.class) {
                return switch (name) {
                    case "toString" -> "W3ObservingModpackKnowledgePort(" + delegate + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> invokeDelegate(method, args);
                };
            }
            if ("markReloadPending".equals(name)) {
                long gen = (Long) args[0], seq = seqCounter.incrementAndGet(), startNs = System.nanoTime();
                Thread caller = Thread.currentThread();
                Throwable delegateErr = null;
                try {
                    delegate.markReloadPending(gen);
                } catch (Throwable ex) {
                    delegateErr = ex;
                    observerErrors.add("markReloadPending(" + gen + ") delegate threw: " + ex);
                }
                long selfNs = System.nanoTime() - startNs, latestGen = -1L;
                Object stats = null;
                IncrementalCaptureSession activeSession = null;
                ReadSnapshot snap = null;
                int dispAt = dispatchCount.get(), fwdAt = forwardedCount.get();
                try {
                    latestGen = latestCaptureGen(eventCapture);
                    stats = RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats();
                    activeSession = getActiveCaptureSession(eventCapture);
                    snap = snapshotSupplier.get();
                } catch (Throwable ex) {
                    observerErrors.add("markReloadPending(" + gen + ") snapshot threw: " + ex);
                }
                pendingEvents.add(new PendingCall(gen, seq, selfNs, caller, latestGen, stats, activeSession, dispAt, fwdAt, snap));
                pendingCount.incrementAndGet();
                if (delegateErr != null) throw delegateErr;
                return null;
            }
            if ("updateFromCapture".equals(name)) {
                RuntimeKnowledgeCapture cap = (RuntimeKnowledgeCapture) args[0];
                long gen = cap == null ? -1L : cap.generation(), seq = seqCounter.incrementAndGet(), latestGen = -1L;
                boolean held = holdDispatch;
                Object stats = null;
                if (held) {
                    try {
                        if (cap != null) deferredCaptures.add(cap);
                        else observerErrors.add("updateFromCapture(null) received while held");
                    } catch (Throwable ex) {
                        observerErrors.add("updateFromCapture(" + gen + ") defer threw: " + ex);
                    }
                }
                try {
                    latestGen = latestCaptureGen(eventCapture);
                    stats = RuntimeRegistryAndRecipeCapture.lastCaptureWorkStats();
                } catch (Throwable ex) {
                    observerErrors.add("updateFromCapture(" + gen + ") observe threw: " + ex);
                }
                if (held) {
                    dispatchEvents.add(new DispatchCall(gen, seq, latestGen, stats, true));
                    dispatchCount.incrementAndGet();
                    return null;
                }
                try {
                    delegate.updateFromCapture(cap);
                    forwardedCount.incrementAndGet();
                    return null;
                } catch (Throwable ex) {
                    observerErrors.add("updateFromCapture(" + gen + ") delegate threw: " + ex);
                    throw ex;
                } finally {
                    dispatchEvents.add(new DispatchCall(gen, seq, latestGen, stats, false));
                    dispatchCount.incrementAndGet();
                }
            }
            return invokeDelegate(method, args);
        }

        private Object invokeDelegate(Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(delegate, args);
            } catch (InvocationTargetException ex) {
                observerErrors.add(method.getName() + " delegate threw: " + ex.getCause());
                throw ex.getCause();
            }
        }
    }

    private static final class ReloadEventObserver {
        private final AtomicBoolean armed = new AtomicBoolean(false);
        final AtomicInteger tagsEventCount = new AtomicInteger(0);
        final AtomicInteger datapackSyncEventCount = new AtomicInteger(0);

        void resetAndArm() { armed.set(false); tagsEventCount.set(0); datapackSyncEventCount.set(0); armed.set(true); }
        void disarm() { armed.set(false); }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onTagsHighest(TagsUpdatedEvent event) {
            if (armed.get() && event.getUpdateCause() == TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD) {
                tagsEventCount.incrementAndGet();
            }
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onDatapackSyncHighest(OnDatapackSyncEvent event) {
            if (armed.get() && event.getPlayer() == null) datapackSyncEventCount.incrementAndGet();
        }
    }

    private static final class StoppingListener {
        private final MinecraftServer server;
        private final ReloadTestSession run;
        StoppingListener(MinecraftServer server, ReloadTestSession run) { this.server = server; this.run = run; }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onServerStopping(ServerStoppingEvent event) {
            if (event.getServer() == server) {
                try { run.abortForShutdown(); } catch (Throwable ex) { LOGGER.error("ServerStoppingEvent cleanup failed", ex); }
            }
        }
    }

    // ---- Query, assertion, formatting & reflection helpers ----

    private record QuerySample(EvidenceStatus status, String reason, List<String> unknownReasons,
            int recipeCount, boolean shieldPresent, boolean hasIron, boolean hasCopper) {
        boolean hasOnlyIngredient(String expected, String forbidden) {
            return shieldPresent && has(expected) && !has(forbidden);
        }
        private boolean has(String id) { return IRON_INGOT.equals(id) ? hasIron : (COPPER_INGOT.equals(id) && hasCopper); }
        String describe() {
            return "{status=" + status + ",reason='" + reason + "'"
                    + (unknownReasons == null || unknownReasons.isEmpty() ? "" : ",unknownReasons=" + unknownReasons)
                    + ",recipes=" + recipeCount + ",shield=" + shieldPresent + ",iron=" + hasIron + ",copper=" + hasCopper + "}";
        }
    }

    private record ReadSnapshot(boolean offThread, String threadName, long requestedGen, long publishedGen,
            long currentGen, QuerySample find, QuerySample evidence) {
        String describe() {
            return "offThread=" + offThread + " thread=" + threadName + " req/pub/cur=" + requestedGen + "/"
                    + publishedGen + "/" + currentGen + " find=" + find.describe() + " evidence=" + evidence.describe();
        }
    }

    private static QuerySample toSample(DataFreshness f, List<String> unknownReasons, List<RecipeRecord> recipes) {
        Optional<RecipeRecord> shield = recipes.stream().filter(r -> SHIELD_ID.equals(r.recipeId())).findFirst();
        return new QuerySample(f.status(), f.unknownReason() == null ? "" : f.unknownReason(),
                unknownReasons == null ? List.of() : unknownReasons, recipes.size(), shield.isPresent(),
                shield.isPresent() && recipeConsumesItem(shield.get(), IRON_INGOT),
                shield.isPresent() && recipeConsumesItem(shield.get(), COPPER_INGOT));
    }

    private static boolean recipeConsumesItem(RecipeRecord recipe, String itemId) {
        for (RecipeIngredientSpec spec : recipe.inputs()) {
            for (IngredientAlternative alt : spec.alternatives()) {
                if (itemId.equals(alt.itemId())) return true;
            }
        }
        return false;
    }

    private static String otherIngredient(String ing) { return IRON_INGOT.equals(ing) ? COPPER_INGOT : IRON_INGOT; }
    private static void check(List<String> failures, boolean cond, String msg) { if (!cond) failures.add(msg); }

    private static void checkPendingCall(List<String> failures, String label, PendingCall p, Thread serverThread,
            long expectedGen, long genBefore, Object statsBefore, String oldIng) {
        check(failures, p.generation() == expectedGen, label + ": expected gen=" + expectedGen + ", got " + p.generation());
        check(failures, p.thread() == serverThread, label + ": expected server thread, got " + p.thread());
        check(failures, p.latestGenAtPending() == genBefore, label + ": expected latestGen=" + genBefore + ", got " + p.latestGenAtPending());
        check(failures, p.statsAtPending() == statsBefore, label + ": lastCaptureWorkStats changed before markReloadPending");
        check(failures, p.activeSessionAtPending() == null, label + ": expected activeCaptureSession == null");
        check(failures, p.dispatchCountAtPending() == 0 && p.forwardedCountAtPending() == 0,
                label + ": expected dispatch/forwarded=0/0, got " + p.dispatchCountAtPending() + "/" + p.forwardedCountAtPending());
        checkPendingSnapshot(failures, label, p.snapshot(), false, expectedGen, genBefore, oldIng);
    }

    private static void checkDispatchCall(List<String> failures, String label, DispatchCall d, long expectedGen, Object statsBefore) {
        check(failures, d.generation() == expectedGen, label + ": expected gen=" + expectedGen + ", got " + d.generation());
        check(failures, d.latestGenAtDispatch() == expectedGen, label + ": expected latestGen=" + expectedGen + ", got " + d.latestGenAtDispatch());
        check(failures, d.statsAtDispatch() != null && d.statsAtDispatch() != statsBefore, label + ": expected new lastCaptureWorkStats");
        check(failures, d.held(), label + ": expected dispatch to be held");
    }

    private static void checkSteadySnapshot(List<String> failures, String label, ReadSnapshot snap,
            boolean requireOffThread, long expectedGen, String expectedIng) {
        if (snap == null) { failures.add(label + ": snapshot is null"); return; }
        check(failures, !requireOffThread || snap.offThread(), label + ": expected off-thread read, got " + snap.threadName());
        check(failures, snap.requestedGen() == expectedGen && snap.publishedGen() == expectedGen && snap.currentGen() == expectedGen,
                label + ": expected req/pub/cur=" + expectedGen + ", got " + snap.requestedGen() + "/" + snap.publishedGen() + "/" + snap.currentGen());
        String forbidden = otherIngredient(expectedIng);
        checkSteadyShield(failures, label + ".findRecipes", snap.find(), expectedIng, forbidden);
        checkSteadyShield(failures, label + ".resolveEvidence", snap.evidence(), expectedIng, forbidden);
    }

    private static void checkPendingSnapshot(List<String> failures, String label, ReadSnapshot snap,
            boolean requireOffThread, long expectedReqGen, long expectedPubGen, String oldIng) {
        if (snap == null) { failures.add(label + ": snapshot is null"); return; }
        check(failures, !requireOffThread || snap.offThread(), label + ": expected off-thread read, got " + snap.threadName());
        check(failures, snap.requestedGen() == expectedReqGen && snap.publishedGen() == expectedPubGen && snap.currentGen() == expectedPubGen,
                label + ": expected req/pub/cur=" + expectedReqGen + "/" + expectedPubGen + "/" + expectedPubGen
                        + ", got " + snap.requestedGen() + "/" + snap.publishedGen() + "/" + snap.currentGen());
        String reason = "index_rebuilding_pending_gen_" + expectedReqGen;
        String forbidden = otherIngredient(oldIng);
        checkPendingShield(failures, label + ".findRecipes", snap.find(), reason, oldIng, forbidden, false);
        checkPendingShield(failures, label + ".resolveEvidence", snap.evidence(), reason, oldIng, forbidden, true);
    }

    private static void checkSteadyShield(List<String> failures, String label, QuerySample s, String expected, String forbidden) {
        check(failures, s.status() == EvidenceStatus.VERIFIED_CURRENT, label + ": expected VERIFIED_CURRENT, got " + s.describe());
        check(failures, s.hasOnlyIngredient(expected, forbidden), label + ": expected " + expected + " (not " + forbidden + "), got " + s.describe());
    }

    private static void checkPendingShield(List<String> failures, String label, QuerySample s, String expectedReason,
            String oldIng, String newIng, boolean checkUnknownReasons) {
        check(failures, s.status() == EvidenceStatus.INCOMPLETE, label + ": expected INCOMPLETE, got " + s.describe());
        String reason = s.reason() == null ? "" : s.reason();
        check(failures, reason.contains(expectedReason), label + ": expected reason " + expectedReason + ", got " + s.describe());
        if (checkUnknownReasons) {
            check(failures, s.unknownReasons() != null && s.unknownReasons().contains(expectedReason),
                    label + ": expected unknownReasons containing " + expectedReason + ", got " + s.describe());
        }
        check(failures, s.hasOnlyIngredient(oldIng, newIng), label + ": expected retained " + oldIng + " (not " + newIng + "), got " + s.describe());
    }

    private static void finishTest(GameTestHelper helper, String tag, List<String> failures) {
        if (failures.isEmpty()) {
            LOGGER.info("[{}] PASS", tag);
            helper.succeed();
            return;
        }
        String full = tag + " failed (" + failures.size() + "): " + String.join(" | ", failures);
        LOGGER.error("[{}] FAIL count={} reasons={}", tag, failures.size(), full);
        String suffix = "... (see log)";
        helper.fail(full.length() <= MAX_FAIL_MESSAGE_CHARS
                ? full : full.substring(0, MAX_FAIL_MESSAGE_CHARS - suffix.length()) + suffix);
    }

    private static TurnGameContextCapture verifiedCarriedContext() {
        long now = 1_765_800_000_000L;
        ItemStackData planks = ItemStackData.of("minecraft:oak_planks", "Oak Planks", 6, 0, 0, List.of(), Map.of());
        return new TurnGameContextCapture(MainHandCaptureResult.empty("minecraft:overworld", now), null, List.of(),
                List.of(planks), EvidenceStatus.VERIFIED_CURRENT, "", "", "", null, null, null, null, null,
                now, "minecraft:overworld", List.of());
    }

    private static long latestCaptureGen(GameEventCapture ec) {
        return ec.getLatestKnowledgeCapture().map(RuntimeKnowledgeCapture::generation).orElse(-1L);
    }

    private static boolean isKnowledgeSettled(GameEventCapture ec, LocalModpackKnowledgeService ks) {
        if (ec.getLatestKnowledgeCapture().isEmpty() || getActiveCaptureSession(ec) != null) return false;
        long gen = ec.getKnowledgeGeneration();
        return gen >= 1L && ks.requestedGeneration() == gen && ks.publishedGeneration() == gen
                && ks.currentGeneration() == gen && ks.getMetrics().indexReady();
    }

    private static boolean isPublished(LocalModpackKnowledgeService ks, long targetGen) {
        return targetGen >= 1L && ks.publishedGeneration() >= targetGen
                && ks.currentGeneration() >= targetGen && ks.getMetrics().indexReady();
    }

    private static String describeSettleState(GameEventCapture ec, LocalModpackKnowledgeService ks) {
        return "{eventGen=" + ec.getKnowledgeGeneration() + ",reqGen=" + ks.requestedGeneration()
                + ",pubGen=" + ks.publishedGeneration() + ",curGen=" + ks.currentGeneration()
                + ",indexReady=" + ks.getMetrics().indexReady()
                + ",latestPresent=" + ec.getLatestKnowledgeCapture().isPresent()
                + ",activeSession=" + (getActiveCaptureSession(ec) != null) + "}";
    }

    private static Field resolveField(Class<?> owner, String name) {
        try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException ex) {
            throw new IllegalStateException("Missing field " + owner.getName() + "." + name, ex);
        }
    }

    private static Method resolveMethod(Class<?> owner, String name, Class<?>... params) {
        try {
            Method m = owner.getDeclaredMethod(name, params);
            m.setAccessible(true);
            return m;
        } catch (NoSuchMethodException ex) {
            throw new IllegalStateException("Missing method " + owner.getName() + "." + name, ex);
        }
    }

    private static Object readField(Field f, Object target) {
        try { return f.get(target); }
        catch (IllegalAccessException ex) { throw new IllegalStateException("Cannot read " + f.getName(), ex); }
    }

    private static ModpackKnowledgePort getPortDirect(GameEventCapture ec) { return (ModpackKnowledgePort) readField(PORT_FIELD, ec); }

    private static void setPortDirect(GameEventCapture ec, ModpackKnowledgePort port) {
        try { PORT_FIELD.set(ec, port); }
        catch (IllegalAccessException ex) { throw new IllegalStateException("Cannot set modpackKnowledgePort", ex); }
    }

    private static IncrementalCaptureSession getActiveCaptureSession(GameEventCapture ec) {
        return (IncrementalCaptureSession) readField(ACTIVE_SESSION_FIELD, ec);
    }

    private static Executor readLiveSingleThreadIndexExecutor(LocalModpackKnowledgeService ks) {
        Object idx = readField(INDEX_EXECUTOR_FIELD, ks);
        return (idx instanceof Executor ex && idx == readField(OWNED_EXECUTOR_FIELD, ks)) ? ex : null;
    }

    private static void invokeOnDatapackSync(GameEventCapture ec, OnDatapackSyncEvent event) throws Exception {
        try {
            ON_DATAPACK_SYNC_METHOD.invoke(ec, event);
        } catch (InvocationTargetException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof Exception e) throw e;
            if (cause instanceof Error err) throw err;
            throw ex;
        }
    }
}
