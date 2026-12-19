package com.aria.companion.gametest;

import com.aria.companion.game.GameEventCapture;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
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
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wave-3 Team H (Gap 4a) headless 22-mod GameTests verifying recipe freshness during
 * server-thread capture before asynchronous index dispatch.
 *
 * <p>Uses a {@link Proxy} around the live {@code McRegistrationHooks$AsyncIndexingKnowledgePort}
 * installed directly on {@code GameEventCapture.modpackKnowledgePort} so it compiles both before
 * and after {@code ModpackKnowledgePort.markReloadPending} is introduced, without replaying
 * {@code latestKnowledgeCapture}, without {@code Thread.sleep}, without wall-clock timing
 * assertions, and without blocking the server thread during capture.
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
    private static final String PROBE_PACK_DIR = "aria_w3_reload_probe_pack";
    private static final String PROBE_PACK_ID = "file/" + PROBE_PACK_DIR;
    private static final int TEST_TIMEOUT_TICKS = 1200;
    private static final long SETTLE_FALLBACK_TICK = 400L;
    private static final long DRAIN_PUBLISH_FALLBACK_TICK = 1000L;
    private static final long DRAIN_GUARD_TICK = 1150L;
    private static final long ASYNC_SAFETY_TIMEOUT_SECONDS = 15L;
    private static final int READER_WARMUP_CALLS = 5;

    private static final Field PORT_FIELD = resolveField(GameEventCapture.class, "modpackKnowledgePort");
    private static final Field ACTIVE_SESSION_FIELD = resolveField(GameEventCapture.class, "activeCaptureSession");
    private static final Method ON_DATAPACK_SYNC_METHOD =
            resolveMethod(GameEventCapture.class, "onDatapackSync", OnDatapackSyncEvent.class);

    private W3ReloadFreshnessGameTests() {}

    // =========================================================================
    // Batch w3_reload_01: Real 22-mod /reload (R1 iron -> R2 copper -> R1)
    // =========================================================================

    @GameTest(template = "empty", timeoutTicks = TEST_TIMEOUT_TICKS, batch = "w3_reload_01")
    public static void w3Reload01RealReloadPreDispatchFreshness(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        LocalModpackKnowledgeService knowledgeService = McRegistrationHooks.getOrCreateKnowledgeService();
        GameEventCapture eventCapture = McRegistrationHooks.getEventCapture();
        helper.assertTrue(eventCapture != null, "Expected common GameEventCapture wired via McRegistrationHooks");

        AtomicBoolean started = new AtomicBoolean(false);
        helper.onEachTick(() -> {
            if (started.get()) {
                return;
            }
            if (!isKnowledgeSettled(eventCapture, knowledgeService)) {
                if (helper.getTick() >= SETTLE_FALLBACK_TICK
                        && getActiveCaptureSession(eventCapture) == null
                        && eventCapture.getLatestKnowledgeCapture().isPresent()) {
                    awaitPublished(server, knowledgeService, eventCapture.getKnowledgeGeneration());
                }
                if (!isKnowledgeSettled(eventCapture, knowledgeService)) {
                    if (helper.getTick() >= DRAIN_GUARD_TICK) {
                        started.set(true);
                        helper.fail("w3_reload_01 timed out waiting for initial settle: "
                                + describeSettleState(eventCapture, knowledgeService));
                    }
                    return;
                }
            }
            started.set(true);
            runW3Reload01(helper, server, knowledgeService, eventCapture);
        });
    }

    private static void runW3Reload01(
            GameTestHelper helper,
            MinecraftServer server,
            LocalModpackKnowledgeService knowledgeService,
            GameEventCapture eventCapture) {
        List<String> failures = new ArrayList<>();
        PackRepository packRepo = server.getPackRepository();
        List<String> originalSelected = new ArrayList<>(packRepo.getSelectedIds());
        Path datapackRoot = server.getWorldPath(LevelResource.DATAPACK_DIR).resolve(PROBE_PACK_DIR);
        ReloadEventObserver eventObserver = new ReloadEventObserver();
        boolean observerRegistered = false;
        ModpackKnowledgePort originalPort = null;
        boolean portInstalled = false;
        boolean rollbackCompleted = false;
        boolean packSelectionModified = false;

        DefaultTurnEvidenceProvider evidenceProvider = createIsolatedEvidenceProvider(knowledgeService);
        SessionContext session = new SessionContext(
                "w3-reload-01-sess", "w3-reload-01-save", UUID.randomUUID().toString());
        TurnGameContextCapture turnCtx = verifiedCarriedContext();

        try {
            originalPort = getPortDirect(eventCapture);
            String originalPortClass = originalPort == null ? "null" : originalPort.getClass().getName();
            LOGGER.info("[W3_RELOAD_01] start settle={} originalPortClass={}",
                    describeSettleState(eventCapture, knowledgeService), originalPortClass);
            if (originalPort == null || !EXPECTED_ASYNC_PORT_CLASS.equals(originalPortClass)) {
                throw new IllegalStateException(
                        "Expected originalPort=" + EXPECTED_ASYNC_PORT_CLASS + ", got " + originalPortClass);
            }

            // Verify R1 (iron) is VERIFIED_CURRENT before reload via both findRecipes and resolveEvidence.
            QuerySample preFind = sampleFindRecipes(knowledgeService);
            QuerySample preEv = sampleResolveEvidence(evidenceProvider, session, turnCtx);
            LOGGER.info("[W3_RELOAD_01] preR1 find={} evidence={}", preFind.describe(), preEv.describe());
            checkSteadyShield(failures, "preR1.findRecipes", preFind, IRON_INGOT, COPPER_INGOT);
            checkSteadyShield(failures, "preR1.resolveEvidence", preEv, IRON_INGOT, COPPER_INGOT);

            // Create temporary datapack overriding minecraft:shield (iron -> copper).
            writeCopperShieldDatapack(datapackRoot);
            packRepo.reload();
            if (!packRepo.getAvailableIds().contains(PROBE_PACK_ID)) {
                throw new IllegalStateException("PackRepository did not discover " + PROBE_PACK_ID);
            }
            List<String> withPack = new ArrayList<>(originalSelected);
            withPack.add(PROBE_PACK_ID);

            ObservingPortHandler portObserver = new ObservingPortHandler(originalPort);
            ModpackKnowledgePort proxy = createPortProxy(portObserver);
            setPortDirect(eventCapture, proxy);
            portInstalled = true;

            NeoForge.EVENT_BUS.register(eventObserver);
            observerRegistered = true;

            // Phase A: R1 (iron) -> R2 (copper)
            packSelectionModified = true;
            ReloadPhaseOutcome loadOutcome = runObservedReload(
                    server,
                    knowledgeService,
                    eventCapture,
                    evidenceProvider,
                    session,
                    turnCtx,
                    eventObserver,
                    portObserver,
                    withPack,
                    "r1_to_r2_load",
                    IRON_INGOT,
                    COPPER_INGOT);
            logReloadPhase(loadOutcome);
            evaluateReloadPhase(failures, loadOutcome);

            QuerySample postLoadFind = sampleFindRecipes(knowledgeService);
            QuerySample postLoadEv = sampleResolveEvidence(evidenceProvider, session, turnCtx);
            LOGGER.info("[W3_RELOAD_01] postR2 find={} evidence={}", postLoadFind.describe(), postLoadEv.describe());
            checkSteadyShield(failures, "postR2.findRecipes", postLoadFind, COPPER_INGOT, IRON_INGOT);
            checkSteadyShield(failures, "postR2.resolveEvidence", postLoadEv, COPPER_INGOT, IRON_INGOT);

            // Phase B: Rollback R2 (copper) -> R1 (iron) (always executed even when Phase A checks fail)
            deleteRecursivelyIfExists(datapackRoot);
            packRepo.reload();
            ReloadPhaseOutcome rollbackOutcome = runObservedReload(
                    server,
                    knowledgeService,
                    eventCapture,
                    evidenceProvider,
                    session,
                    turnCtx,
                    eventObserver,
                    portObserver,
                    originalSelected,
                    "r2_to_r1_rollback",
                    COPPER_INGOT,
                    IRON_INGOT);
            rollbackCompleted = new ArrayList<>(packRepo.getSelectedIds()).equals(originalSelected)
                    && !Files.exists(datapackRoot)
                    && isKnowledgeSettled(eventCapture, knowledgeService);
            logReloadPhase(rollbackOutcome);
            evaluateReloadPhase(failures, rollbackOutcome);

            QuerySample postRollbackFind = sampleFindRecipes(knowledgeService);
            QuerySample postRollbackEv = sampleResolveEvidence(evidenceProvider, session, turnCtx);
            LOGGER.info("[W3_RELOAD_01] postRollbackR1 find={} evidence={}",
                    postRollbackFind.describe(), postRollbackEv.describe());
            checkSteadyShield(failures, "postRollbackR1.findRecipes", postRollbackFind, IRON_INGOT, COPPER_INGOT);
            checkSteadyShield(failures, "postRollbackR1.resolveEvidence", postRollbackEv, IRON_INGOT, COPPER_INGOT);

            // Phase C: Per-player OnDatapackSyncEvent (login sync) must not bump gen or mark pending/dispatch.
            portObserver.reset();
            long genBeforeLogin = eventCapture.getKnowledgeGeneration();
            long reqBeforeLogin = knowledgeService.requestedGeneration();
            long pubBeforeLogin = knowledgeService.publishedGeneration();
            ServerPlayer fakePlayer = createIsolatedFakePlayer(helper.getLevel(), "AriaW3Reload01Sync");
            invokeOnDatapackSync(eventCapture, new OnDatapackSyncEvent(server.getPlayerList(), fakePlayer));
            long genAfterLogin = eventCapture.getKnowledgeGeneration();
            long reqAfterLogin = knowledgeService.requestedGeneration();
            long pubAfterLogin = knowledgeService.publishedGeneration();
            int loginPendingCalls = portObserver.pendingCount.get();
            int loginDispatchCalls = portObserver.dispatchCount.get();
            boolean inPlayerList = server.getPlayerList().getPlayers().contains(fakePlayer);
            QuerySample afterLoginFind = sampleFindRecipes(knowledgeService);
            LOGGER.info(
                    "[W3_RELOAD_01] loginSync genBefore={} genAfter={} reqBefore={} reqAfter={} pubBefore={} pubAfter={}"
                            + " pendingCalls={} dispatchCalls={} inPlayerList={} findStatus={}",
                    genBeforeLogin, genAfterLogin, reqBeforeLogin, reqAfterLogin, pubBeforeLogin, pubAfterLogin,
                    loginPendingCalls, loginDispatchCalls, inPlayerList, afterLoginFind.status());
            if (loginPendingCalls != 0) {
                failures.add("loginSync: expected 0 markReloadPending, got " + loginPendingCalls);
            }
            if (loginDispatchCalls != 0) {
                failures.add("loginSync: expected 0 updateFromCapture, got " + loginDispatchCalls);
            }
            if (genAfterLogin != genBeforeLogin) {
                failures.add("loginSync: expected gen unchanged at " + genBeforeLogin + ", got " + genAfterLogin);
            }
            if (reqAfterLogin != reqBeforeLogin || pubAfterLogin != pubBeforeLogin) {
                failures.add("loginSync: expected req/pub unchanged (" + reqBeforeLogin + "/" + pubBeforeLogin
                        + "), got " + reqAfterLogin + "/" + pubAfterLogin);
            }
            if (inPlayerList) {
                failures.add("loginSync: fakePlayer unexpectedly present in PlayerList");
            }
            checkSteadyShield(failures, "afterLoginSync.findRecipes", afterLoginFind, IRON_INGOT, COPPER_INGOT);
        } catch (Throwable ex) {
            LOGGER.error("[W3_RELOAD_01] unexpected exception", ex);
            failures.add("unexpected exception: " + ex);
        } finally {
            if (observerRegistered) {
                try {
                    eventObserver.disarm();
                    NeoForge.EVENT_BUS.unregister(eventObserver);
                } catch (Throwable ex) {
                    LOGGER.warn("[W3_RELOAD_01] failed to unregister event observer: {}", ex.toString());
                }
            }
            if (portInstalled && originalPort != null) {
                try {
                    setPortDirect(eventCapture, originalPort);
                    if (getPortDirect(eventCapture) != originalPort) {
                        failures.add("finally: failed to restore exact original modpackKnowledgePort");
                    }
                } catch (Throwable ex) {
                    LOGGER.error("[W3_RELOAD_01] failed to restore original port", ex);
                    failures.add("finally: restore port error: " + ex);
                }
            }
            try {
                boolean packStillExists = Files.exists(datapackRoot);
                boolean selectionDiffers = !new ArrayList<>(packRepo.getSelectedIds()).equals(originalSelected);
                if (packStillExists) {
                    deleteRecursivelyIfExists(datapackRoot);
                    packRepo.reload();
                }
                if ((packSelectionModified && !rollbackCompleted) || packStillExists || selectionDiffers) {
                    LOGGER.info("[W3_RELOAD_01] finally restoring originalSelected (packStillExists={}, selectionDiffers={}, rollbackCompleted={})",
                            packStillExists, selectionDiffers, rollbackCompleted);
                    CompletableFuture<Void> restore = server.reloadResources(originalSelected);
                    server.managedBlock(restore::isDone);
                    restore.join();
                    awaitPublished(server, knowledgeService, eventCapture.getKnowledgeGeneration());
                }
            } catch (Throwable ex) {
                LOGGER.error("[W3_RELOAD_01] finally rollback failed", ex);
                failures.add("finally: rollback error: " + ex);
            }
            LOGGER.info("[W3_RELOAD_01] cleanupDone portRestored={} packExists={} selectedRestored={} settle={}",
                    originalPort == null || getPortDirect(eventCapture) == originalPort,
                    Files.exists(datapackRoot),
                    new ArrayList<>(packRepo.getSelectedIds()).equals(originalSelected),
                    describeSettleState(eventCapture, knowledgeService));
        }

        if (!failures.isEmpty()) {
            String summary = String.join(" | ", failures);
            LOGGER.info("[W3_RELOAD_01] FAIL count={} reasons={}", failures.size(), summary);
            helper.fail("w3_reload_01 failed (" + failures.size() + "): " + summary);
            return;
        }
        LOGGER.info("[W3_RELOAD_01] PASS");
        helper.succeed();
    }

    private static ReloadPhaseOutcome runObservedReload(
            MinecraftServer server,
            LocalModpackKnowledgeService knowledgeService,
            GameEventCapture eventCapture,
            DefaultTurnEvidenceProvider evidenceProvider,
            SessionContext session,
            TurnGameContextCapture turnCtx,
            ReloadEventObserver eventObserver,
            ObservingPortHandler portObserver,
            List<String> targetPacks,
            String phaseName,
            String oldIngredient,
            String newIngredient) throws Exception {
        long genBefore = eventCapture.getKnowledgeGeneration();
        long reqBefore = knowledgeService.requestedGeneration();
        long pubBefore = knowledgeService.publishedGeneration();
        long expectedNextGen = genBefore + 1L;

        eventObserver.reset();
        portObserver.reset();
        eventObserver.arm();

        AtomicBoolean stopRequested = new AtomicBoolean(false);
        CountDownLatch readersReady = new CountDownLatch(2);
        ReaderStats findStats = new ReaderStats();
        ReaderStats evidenceStats = new ReaderStats();

        Thread findReader = startReaderThread(
                "aria-w3-find-reader-" + phaseName,
                readersReady,
                stopRequested,
                genBefore,
                oldIngredient,
                newIngredient,
                eventCapture,
                knowledgeService,
                eventObserver,
                portObserver,
                findStats,
                () -> sampleFindRecipes(knowledgeService));

        Thread evidenceReader = startReaderThread(
                "aria-w3-evidence-reader-" + phaseName,
                readersReady,
                stopRequested,
                genBefore,
                oldIngredient,
                newIngredient,
                eventCapture,
                knowledgeService,
                eventObserver,
                portObserver,
                evidenceStats,
                () -> sampleResolveEvidence(evidenceProvider, session, turnCtx));

        boolean readersReadyOk = false;
        long reloadStartNs = 0L;
        long reloadEndNs = 0L;
        long ariaOwnCaptureNs = -1L;
        boolean settledAfterReload = false;
        try {
            readersReadyOk = readersReady.await(ASYNC_SAFETY_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            reloadStartNs = System.nanoTime();
            CompletableFuture<Void> reloadFuture = server.reloadResources(targetPacks);
            server.managedBlock(reloadFuture::isDone);
            reloadFuture.join();
            reloadEndNs = System.nanoTime();
            ariaOwnCaptureNs = RuntimeRegistryAndRecipeCapture.lastCaptureDurationNs();
            eventObserver.disarm();

            long targetGen = Math.max(expectedNextGen, eventCapture.getKnowledgeGeneration());
            if (portObserver.firstDispatchGen > 0L) {
                targetGen = Math.max(targetGen, portObserver.firstDispatchGen);
            }
            settledAfterReload = awaitPublished(server, knowledgeService, targetGen);
        } finally {
            eventObserver.disarm();
            stopRequested.set(true);
            findReader.join(TimeUnit.SECONDS.toMillis(ASYNC_SAFETY_TIMEOUT_SECONDS));
            evidenceReader.join(TimeUnit.SECONDS.toMillis(ASYNC_SAFETY_TIMEOUT_SECONDS));
        }

        long pendingToDispatchNs = (portObserver.firstPendingEndNs > 0L && portObserver.firstDispatchStartNs > 0L)
                ? (portObserver.firstDispatchStartNs - portObserver.firstPendingEndNs)
                : -1L;
        long tagsHighestToPendingNs = (eventObserver.tagsHighestNs > 0L && portObserver.firstPendingStartNs > 0L)
                ? (portObserver.firstPendingStartNs - eventObserver.tagsHighestNs)
                : -1L;
        long tagsHighestToDispatchNs = (eventObserver.tagsHighestNs > 0L && portObserver.firstDispatchStartNs > 0L)
                ? (portObserver.firstDispatchStartNs - eventObserver.tagsHighestNs)
                : -1L;

        return new ReloadPhaseOutcome(
                phaseName,
                genBefore,
                reqBefore,
                pubBefore,
                expectedNextGen,
                eventCapture.getKnowledgeGeneration(),
                knowledgeService.requestedGeneration(),
                knowledgeService.publishedGeneration(),
                readersReadyOk,
                settledAfterReload,
                !findReader.isAlive() && !evidenceReader.isAlive(),
                eventObserver.tagsEventCount.get(),
                eventObserver.datapackSyncEventCount.get(),
                portObserver.pendingCount.get(),
                portObserver.firstPendingGen,
                portObserver.firstPendingSeq,
                portObserver.firstPendingSelfNs,
                List.copyOf(portObserver.pendingEvents),
                portObserver.dispatchCount.get(),
                portObserver.firstDispatchGen,
                portObserver.firstDispatchSeq,
                portObserver.firstDispatchSelfNs,
                List.copyOf(portObserver.dispatchEvents),
                pendingToDispatchNs,
                tagsHighestToPendingNs,
                tagsHighestToDispatchNs,
                ariaOwnCaptureNs,
                reloadEndNs - reloadStartNs,
                findStats,
                evidenceStats);
    }

    private static Thread startReaderThread(
            String threadName,
            CountDownLatch readersReady,
            AtomicBoolean stopRequested,
            long genBefore,
            String oldIngredient,
            String newIngredient,
            GameEventCapture eventCapture,
            LocalModpackKnowledgeService knowledgeService,
            ReloadEventObserver eventObserver,
            ObservingPortHandler portObserver,
            ReaderStats stats,
            Supplier<QuerySample> querySupplier) {
        Thread thread = new Thread(() -> {
            try {
                for (int i = 0; i < READER_WARMUP_CALLS && !stopRequested.get(); i++) {
                    querySupplier.get();
                }
            } catch (Throwable ex) {
                stats.error = ex;
                readersReady.countDown();
                return;
            }
            readersReady.countDown();
            try {
                while (!stopRequested.get()) {
                    // Read flags in forward causal order before query; classify from latest to earliest.
                    boolean tagsBefore = eventObserver.tagsHighestSeen;
                    long eventGenBeforeQuery = eventCapture.getKnowledgeGeneration();
                    boolean pendingBefore = portObserver.pendingMarked;
                    boolean dispatchCompletedBefore = portObserver.dispatchCompleted;
                    long dispatchGenBefore = dispatchCompletedBefore ? portObserver.firstDispatchGen : -1L;

                    QuerySample sample = querySupplier.get();

                    // Read boundary flags after query so each counted sample sits strictly inside its interval.
                    boolean tagsAfter = eventObserver.tagsHighestSeen;
                    long eventGenAfterQuery = eventCapture.getKnowledgeGeneration();
                    boolean dispatchEnteredAfter = portObserver.dispatchEntered;
                    long curGenAfter = knowledgeService.currentGeneration();
                    long pubGenAfter = knowledgeService.publishedGeneration();

                    if (dispatchCompletedBefore && dispatchGenBefore > genBefore) {
                        if (pubGenAfter < dispatchGenBefore && curGenAfter < dispatchGenBefore) {
                            stats.sub4DispatchToPublish.record(sample, oldIngredient, newIngredient);
                        } else if (pubGenAfter >= dispatchGenBefore
                                && curGenAfter >= dispatchGenBefore
                                && knowledgeService.getMetrics().indexReady()) {
                            stats.postPublishObserved++;
                            return;
                        } else {
                            stats.straddling++;
                        }
                    } else if (pendingBefore && !dispatchEnteredAfter) {
                        stats.sub3bPendingToDispatch.record(sample, oldIngredient, newIngredient);
                    } else if (eventGenBeforeQuery > genBefore && !pendingBefore && !dispatchEnteredAfter) {
                        stats.sub3aGenBumpToPending.record(sample, oldIngredient, newIngredient);
                    } else if (tagsBefore && eventGenBeforeQuery == genBefore && eventGenAfterQuery == genBefore) {
                        stats.sub2TagsHighestToGenBump.record(sample, oldIngredient, newIngredient);
                    } else if (!tagsBefore && !tagsAfter) {
                        stats.sub1BeforeTagsHighest.record(sample, oldIngredient, newIngredient);
                    } else {
                        stats.straddling++;
                    }
                    Thread.onSpinWait();
                }
            } catch (Throwable ex) {
                stats.error = ex;
            }
        }, threadName);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static void logReloadPhase(ReloadPhaseOutcome o) {
        LOGGER.info(
                "[W3_RELOAD_01] phase={} genBefore={} reqBefore={} pubBefore={} expectedNextGen={} genAfter={} reqAfter={} pubAfter={}"
                        + " readersReady={} settled={} readersJoined={} tagsUpdatedCount={} globalDatapackSyncCount={}"
                        + " pendingCalls={} pendingGen={} pendingSeq={} pendingSelfNs={} pendingEvents={}"
                        + " dispatchCalls={} dispatchGen={} dispatchSeq={} dispatchSelfNs={} dispatchEvents={}"
                        + " pendingToDispatchNs={} tagsHighestToPendingNs={} tagsHighestToDispatchNs={} ariaOwnCaptureNs={} reloadTotalNs={}",
                o.phaseName, o.genBefore, o.reqBefore, o.pubBefore, o.expectedNextGen, o.genAfter, o.reqAfter, o.pubAfter,
                o.readersReady, o.settled, o.readersJoined, o.tagsUpdatedCount, o.globalDatapackSyncCount,
                o.pendingCalls, o.pendingGen, o.pendingSeq, o.pendingSelfNs, o.pendingEvents,
                o.dispatchCalls, o.dispatchGen, o.dispatchSeq, o.dispatchSelfNs, o.dispatchEvents,
                o.pendingToDispatchNs, o.tagsHighestToPendingNs, o.tagsHighestToDispatchNs, o.ariaOwnCaptureNs, o.reloadTotalNs);
        LOGGER.info("[W3_RELOAD_01] phase={} reader=findRecipes {}", o.phaseName, o.findStats.describe());
        LOGGER.info("[W3_RELOAD_01] phase={} reader=resolveEvidence {}", o.phaseName, o.evidenceStats.describe());
    }

    private static void evaluateReloadPhase(List<String> failures, ReloadPhaseOutcome o) {
        String p = o.phaseName;
        if (!o.readersReady) {
            failures.add(p + ": concurrent readers did not signal ready before reload");
        }
        if (!o.settled) {
            failures.add(p + ": async index did not settle (genAfter=" + o.genAfter + ", pubAfter=" + o.pubAfter + ")");
        }
        if (!o.readersJoined) {
            failures.add(p + ": concurrent reader thread did not terminate cleanly");
        }
        if (o.tagsUpdatedCount != 1) {
            failures.add(p + ": expected tagsUpdatedCount=1, got " + o.tagsUpdatedCount);
        }
        if (o.globalDatapackSyncCount != 1) {
            failures.add(p + ": expected globalDatapackSyncCount=1, got " + o.globalDatapackSyncCount);
        }
        if (o.pendingCalls != 1) {
            failures.add(p + ": expected pendingCalls=1, got " + o.pendingCalls + " events=" + o.pendingEvents);
        }
        if (o.dispatchCalls != 1) {
            failures.add(p + ": expected dispatchCalls=1, got " + o.dispatchCalls + " events=" + o.dispatchEvents);
        }
        if (o.pendingCalls >= 1 && o.dispatchCalls >= 1 && !(o.pendingSeq < o.dispatchSeq)) {
            failures.add(p + ": expected pendingSeq < dispatchSeq, got " + o.pendingSeq + " vs " + o.dispatchSeq);
        }
        if (o.pendingCalls >= 1 && o.pendingGen != o.expectedNextGen) {
            failures.add(p + ": expected pendingGen=" + o.expectedNextGen + ", got " + o.pendingGen);
        }
        if (o.dispatchCalls >= 1 && o.dispatchGen != o.expectedNextGen) {
            failures.add(p + ": expected dispatchGen=" + o.expectedNextGen + ", got " + o.dispatchGen);
        }
        if (o.genAfter != o.expectedNextGen || o.pubAfter != o.expectedNextGen || o.reqAfter != o.expectedNextGen) {
            failures.add(p + ": expected settled gen/req/pub=" + o.expectedNextGen
                    + ", got " + o.genAfter + "/" + o.reqAfter + "/" + o.pubAfter);
        }
        String expectedReason = "index_rebuilding_pending_gen_" + o.expectedNextGen;
        evaluateReaderStats(failures, p + ".findRecipes", o.findStats, expectedReason);
        evaluateReaderStats(failures, p + ".resolveEvidence", o.evidenceStats, expectedReason);
    }

    private static void evaluateReaderStats(
            List<String> failures, String label, ReaderStats stats, String expectedReason) {
        if (stats.error != null) {
            failures.add(label + ": reader threw " + stats.error);
        }
        // Note: sub3a is intentionally logged only (not asserted == 0) because of the tiny window
        // between knowledgeGeneration.incrementAndGet() and markReloadPending() returning.
        BucketCounts sub3b = stats.sub3bPendingToDispatch;
        if (sub3b.verifiedCurrentOld != 0) {
            failures.add(label + ".sub3b: expected verifiedCurrentOld=0, got " + sub3b.verifiedCurrentOld);
        }
        if (sub3b.incompleteOld <= 0) {
            failures.add(label + ".sub3b: expected incompleteOld>0, got " + sub3b.describe());
        } else {
            if (sub3b.incompleteOld != sub3b.total) {
                failures.add(label + ".sub3b: expected all samples to retain old recipe as INCOMPLETE, got "
                        + sub3b.describe());
            }
            if (!sub3b.firstIncompleteReason.contains(expectedReason)) {
                failures.add(label + ".sub3b: expected reason containing " + expectedReason
                        + ", got '" + sub3b.firstIncompleteReason + "'");
            }
        }
        BucketCounts sub4 = stats.sub4DispatchToPublish;
        if (sub4.verifiedCurrentOld != 0) {
            failures.add(label + ".sub4: expected verifiedCurrentOld=0, got " + sub4.verifiedCurrentOld);
        }
        if (sub4.total > 0 && sub4.incompleteOld <= 0) {
            failures.add(label + ".sub4: expected incompleteOld>0 when observed, got " + sub4.describe());
        }
        if (sub4.total > 0 && sub4.incompleteOld != sub4.total) {
            failures.add(label + ".sub4: expected all pre-publish samples to retain old recipe as INCOMPLETE, got "
                    + sub4.describe());
        }
    }

    // =========================================================================
    // Batch w3_reload_02: Deterministic multi-tick recaptureKnowledgeAsync()
    // pre-dispatch + login sync while active + supersession + natural drain
    // =========================================================================

    @GameTest(template = "empty", timeoutTicks = TEST_TIMEOUT_TICKS, batch = "w3_reload_02")
    public static void w3Reload02IncrementalRecapturePreDispatchAndSupersession(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        LocalModpackKnowledgeService knowledgeService = McRegistrationHooks.getOrCreateKnowledgeService();
        GameEventCapture eventCapture = McRegistrationHooks.getEventCapture();
        helper.assertTrue(eventCapture != null, "Expected common GameEventCapture wired via McRegistrationHooks");

        final int stateWaitSettle = 0;
        final int stateWaitDrain = 1;
        final int stateDone = 2;

        AtomicInteger state = new AtomicInteger(stateWaitSettle);
        List<String> failures = new ArrayList<>();
        AtomicReference<ModpackKnowledgePort> originalPortRef = new AtomicReference<>();
        AtomicBoolean portInstalled = new AtomicBoolean(false);
        AtomicReference<ObservingPortHandler> portObserverRef = new AtomicReference<>();
        AtomicReference<ExecutorService> workerExecRef = new AtomicReference<>();
        AtomicReference<DefaultTurnEvidenceProvider> evidenceProviderRef = new AtomicReference<>();
        AtomicReference<CompletableFuture<RuntimeKnowledgeCapture>> f2Ref = new AtomicReference<>();
        AtomicLong genBeforeRef = new AtomicLong(-1L);
        AtomicLong gen1Ref = new AtomicLong(-1L);
        AtomicLong gen2Ref = new AtomicLong(-1L);
        AtomicInteger drainTicks = new AtomicInteger(0);

        SessionContext session = new SessionContext(
                "w3-reload-02-sess", "w3-reload-02-save", UUID.randomUUID().toString());
        TurnGameContextCapture turnCtx = verifiedCarriedContext();
        Thread serverThread = Thread.currentThread();

        helper.onEachTick(() -> {
            int current = state.get();
            if (current == stateDone) {
                return;
            }

            if (current == stateWaitSettle) {
                if (!isKnowledgeSettled(eventCapture, knowledgeService)) {
                    if (helper.getTick() >= SETTLE_FALLBACK_TICK
                            && getActiveCaptureSession(eventCapture) == null
                            && eventCapture.getLatestKnowledgeCapture().isPresent()) {
                        awaitPublished(server, knowledgeService, eventCapture.getKnowledgeGeneration());
                    }
                    if (!isKnowledgeSettled(eventCapture, knowledgeService)) {
                        if (helper.getTick() >= DRAIN_GUARD_TICK) {
                            state.set(stateDone);
                            helper.fail("w3_reload_02 timed out waiting for initial settle: "
                                    + describeSettleState(eventCapture, knowledgeService));
                        }
                        return;
                    }
                }

                ExecutorService workerExec = Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "aria-w3-reload02-reader");
                    t.setDaemon(true);
                    return t;
                });
                workerExecRef.set(workerExec);
                DefaultTurnEvidenceProvider evidenceProvider = createIsolatedEvidenceProvider(knowledgeService);
                evidenceProviderRef.set(evidenceProvider);

                try {
                    ModpackKnowledgePort originalPort = getPortDirect(eventCapture);
                    originalPortRef.set(originalPort);
                    String originalPortClass = originalPort == null ? "null" : originalPort.getClass().getName();
                    LOGGER.info("[W3_RELOAD_02] start settle={} originalPortClass={}",
                            describeSettleState(eventCapture, knowledgeService), originalPortClass);
                    if (originalPort == null || !EXPECTED_ASYNC_PORT_CLASS.equals(originalPortClass)) {
                        throw new IllegalStateException(
                                "Expected originalPort=" + EXPECTED_ASYNC_PORT_CLASS + ", got " + originalPortClass);
                    }

                    OffThreadSnapshot preSnap = readOffThread(
                            workerExec, serverThread, knowledgeService, evidenceProvider, session, turnCtx);
                    LOGGER.info("[W3_RELOAD_02] preR1 {}", preSnap.describe());
                    if (!preSnap.offThread) {
                        failures.add("preR1: reader did not run off server thread");
                    }
                    checkSteadyShield(failures, "preR1.findRecipes", preSnap.find, IRON_INGOT, COPPER_INGOT);
                    checkSteadyShield(failures, "preR1.resolveEvidence", preSnap.evidence, IRON_INGOT, COPPER_INGOT);

                    ObservingPortHandler portObserver = new ObservingPortHandler(originalPort);
                    portObserverRef.set(portObserver);
                    setPortDirect(eventCapture, createPortProxy(portObserver));
                    portInstalled.set(true);

                    long genBefore = eventCapture.getKnowledgeGeneration();
                    genBeforeRef.set(genBefore);

                    // 1. Start incremental recapture f1 (advances slice 1 only).
                    CompletableFuture<RuntimeKnowledgeCapture> f1 = eventCapture.recaptureKnowledgeAsync();
                    long gen1 = eventCapture.getKnowledgeGeneration();
                    gen1Ref.set(gen1);
                    boolean f1DoneImmediately = f1.isDone();
                    boolean session1Active = getActiveCaptureSession(eventCapture) != null;
                    int pendingAfterF1 = portObserver.pendingCount.get();
                    int dispatchAfterF1 = portObserver.dispatchCount.get();
                    List<PortCall> pendingEventsAfterF1 = List.copyOf(portObserver.pendingEvents);

                    OffThreadSnapshot snap1 = readOffThread(
                            workerExec, serverThread, knowledgeService, evidenceProvider, session, turnCtx);
                    LOGGER.info(
                            "[W3_RELOAD_02] midF1 genBefore={} gen1={} f1Done={} sessionActive={} pendingCalls={} dispatchCalls={} pendingEvents={} {}",
                            genBefore, gen1, f1DoneImmediately, session1Active, pendingAfterF1, dispatchAfterF1,
                            pendingEventsAfterF1, snap1.describe());

                    if (f1DoneImmediately) {
                        failures.add("midF1: expected !f1.isDone() after initial slice");
                    }
                    if (!session1Active) {
                        failures.add("midF1: expected activeCaptureSession != null");
                    }
                    if (gen1 != genBefore + 1L) {
                        failures.add("midF1: expected gen1=" + (genBefore + 1L) + ", got " + gen1);
                    }
                    if (dispatchAfterF1 != 0) {
                        failures.add("midF1: expected dispatchCalls=0, got " + dispatchAfterF1);
                    }
                    if (pendingAfterF1 != 1) {
                        failures.add("midF1: expected pendingCalls=1, got " + pendingAfterF1);
                    }
                    if (!snap1.offThread) {
                        failures.add("midF1: reader did not run off server thread");
                    }
                    if (snap1.requestedGen != gen1 || snap1.publishedGen != genBefore) {
                        failures.add("midF1: expected req/pub=" + gen1 + "/" + genBefore
                                + ", got " + snap1.requestedGen + "/" + snap1.publishedGen);
                    }
                    String expectedReason1 = "index_rebuilding_pending_gen_" + gen1;
                    checkPendingShield(failures, "midF1.findRecipes", snap1.find, expectedReason1);
                    checkPendingShield(failures, "midF1.resolveEvidence", snap1.evidence, expectedReason1);

                    // 2. Per-player OnDatapackSyncEvent while f1 is active -> zero extra pending/dispatch/gen bump.
                    ServerPlayer fakePlayer = createIsolatedFakePlayer(helper.getLevel(), "AriaW3Reload02Sync");
                    invokeOnDatapackSync(eventCapture, new OnDatapackSyncEvent(server.getPlayerList(), fakePlayer));
                    long genAfterLogin = eventCapture.getKnowledgeGeneration();
                    int loginPendingDelta = portObserver.pendingCount.get() - pendingAfterF1;
                    int loginDispatchDelta = portObserver.dispatchCount.get() - dispatchAfterF1;
                    boolean inPlayerList = server.getPlayerList().getPlayers().contains(fakePlayer);
                    LOGGER.info(
                            "[W3_RELOAD_02] loginSyncWhileF1Active genBefore={} genAfter={} pendingDelta={} dispatchDelta={} f1Done={} inPlayerList={}",
                            gen1, genAfterLogin, loginPendingDelta, loginDispatchDelta, f1.isDone(), inPlayerList);
                    if (loginPendingDelta != 0) {
                        failures.add("loginSyncWhileF1Active: expected pendingDelta=0, got " + loginPendingDelta);
                    }
                    if (loginDispatchDelta != 0) {
                        failures.add("loginSyncWhileF1Active: expected dispatchDelta=0, got " + loginDispatchDelta);
                    }
                    if (genAfterLogin != gen1) {
                        failures.add("loginSyncWhileF1Active: expected gen unchanged at " + gen1 + ", got " + genAfterLogin);
                    }
                    if (inPlayerList) {
                        failures.add("loginSyncWhileF1Active: fakePlayer unexpectedly present in PlayerList");
                    }

                    // 3. Supersede f1 with f2 while f1 is still in flight.
                    CompletableFuture<RuntimeKnowledgeCapture> f2 = eventCapture.recaptureKnowledgeAsync();
                    f2Ref.set(f2);
                    long gen2 = eventCapture.getKnowledgeGeneration();
                    gen2Ref.set(gen2);
                    boolean f1DoneAfterF2 = f1.isDone();
                    RuntimeKnowledgeCapture f1Cap = f1DoneAfterF2 ? f1.getNow(null) : null;
                    boolean f1Complete = f1Cap != null && f1Cap.complete();
                    List<String> f1Reasons = f1Cap == null ? List.of() : f1Cap.unknownReasons();
                    boolean f2DoneImmediately = f2.isDone();
                    boolean session2Active = getActiveCaptureSession(eventCapture) != null;
                    int pendingAfterF2 = portObserver.pendingCount.get();
                    int dispatchAfterF2 = portObserver.dispatchCount.get();
                    List<PortCall> pendingEventsAfterF2 = List.copyOf(portObserver.pendingEvents);

                    OffThreadSnapshot snap2 = readOffThread(
                            workerExec, serverThread, knowledgeService, evidenceProvider, session, turnCtx);
                    LOGGER.info(
                            "[W3_RELOAD_02] midF2 gen2={} f1Done={} f1Complete={} f1Reasons={} f2Done={} sessionActive={}"
                                    + " pendingCalls={} dispatchCalls={} pendingEvents={} {}",
                            gen2, f1DoneAfterF2, f1Complete, f1Reasons, f2DoneImmediately, session2Active,
                            pendingAfterF2, dispatchAfterF2, pendingEventsAfterF2, snap2.describe());

                    if (!f1DoneAfterF2) {
                        failures.add("midF2: expected f1.isDone() after supersession");
                    } else if (f1Cap == null || f1Complete || !f1Reasons.contains("superseded_by_manual_recapture")) {
                        failures.add("midF2: expected f1 incomplete with superseded_by_manual_recapture, got complete="
                                + f1Complete + " reasons=" + f1Reasons);
                    }
                    if (f2DoneImmediately) {
                        failures.add("midF2: expected !f2.isDone() after initial slice");
                    }
                    if (gen2 != gen1 + 1L) {
                        failures.add("midF2: expected gen2=" + (gen1 + 1L) + ", got " + gen2);
                    }
                    if (dispatchAfterF2 != 0) {
                        failures.add("midF2: expected dispatchCalls=0, got " + dispatchAfterF2);
                    }
                    if (pendingAfterF2 != 2) {
                        failures.add("midF2: expected pendingCalls=2, got " + pendingAfterF2);
                    }
                    if (!snap2.offThread) {
                        failures.add("midF2: reader did not run off server thread");
                    }
                    if (snap2.requestedGen != gen2 || snap2.publishedGen != genBefore) {
                        failures.add("midF2: expected req/pub=" + gen2 + "/" + genBefore
                                + ", got " + snap2.requestedGen + "/" + snap2.publishedGen);
                    }
                    String expectedReason2 = "index_rebuilding_pending_gen_" + gen2;
                    checkPendingShield(failures, "midF2.findRecipes", snap2.find, expectedReason2);
                    checkPendingShield(failures, "midF2.resolveEvidence", snap2.evidence, expectedReason2);
                } catch (Throwable ex) {
                    LOGGER.error("[W3_RELOAD_02] unexpected exception during setup/mid-capture", ex);
                    failures.add("unexpected exception: " + ex);
                }
                // Always transition to natural tick drain so f2 finishes and port is restored before failing/succeeding.
                state.set(stateWaitDrain);
                return;
            }

            // stateWaitDrain: let ServerTickEvent.Post advance f2 naturally (never block on f2.get()).
            int ticks = drainTicks.incrementAndGet();
            CompletableFuture<RuntimeKnowledgeCapture> f2 = f2Ref.get();
            long targetGen = Math.max(gen2Ref.get(), eventCapture.getKnowledgeGeneration());
            boolean sessionCleared = getActiveCaptureSession(eventCapture) == null;
            boolean f2Done = f2 == null || f2.isDone();

            if (f2Done && sessionCleared && !isPublished(knowledgeService, targetGen)
                    && helper.getTick() >= DRAIN_PUBLISH_FALLBACK_TICK) {
                awaitPublished(server, knowledgeService, targetGen);
            }
            boolean settled = f2Done && sessionCleared && isPublished(knowledgeService, targetGen);
            if (!settled && helper.getTick() < DRAIN_GUARD_TICK) {
                return;
            }

            state.set(stateDone);
            ObservingPortHandler portObserver = portObserverRef.get();
            ModpackKnowledgePort originalPort = originalPortRef.get();
            ExecutorService workerExec = workerExecRef.get();
            DefaultTurnEvidenceProvider evidenceProvider = evidenceProviderRef.get();
            try {
                if (portInstalled.get() && originalPort != null) {
                    setPortDirect(eventCapture, originalPort);
                    portInstalled.set(false);
                    if (getPortDirect(eventCapture) != originalPort) {
                        failures.add("postDrain: failed to restore exact original modpackKnowledgePort");
                    }
                }
                long gen1 = gen1Ref.get();
                long gen2 = gen2Ref.get();
                RuntimeKnowledgeCapture f2Cap = (f2 != null && f2.isDone()) ? f2.getNow(null) : null;
                boolean f2Complete = f2Cap != null && f2Cap.complete();
                long f2Gen = f2Cap == null ? -1L : f2Cap.generation();
                int finalPendingCalls = portObserver == null ? -1 : portObserver.pendingCount.get();
                int finalDispatchCalls = portObserver == null ? -1 : portObserver.dispatchCount.get();
                List<PortCall> finalPendingEvents = portObserver == null ? List.of() : List.copyOf(portObserver.pendingEvents);
                List<PortCall> finalDispatchEvents = portObserver == null ? List.of() : List.copyOf(portObserver.dispatchEvents);

                OffThreadSnapshot postSnap = (workerExec != null && evidenceProvider != null)
                        ? readOffThread(workerExec, serverThread, knowledgeService, evidenceProvider, session, turnCtx)
                        : null;
                LOGGER.info(
                        "[W3_RELOAD_02] postDrain drainTicks={} settled={} f2Done={} f2Complete={} f2Gen={}"
                                + " pendingCalls={} pendingEvents={} dispatchCalls={} dispatchEvents={}"
                                + " portRestored={} settle={} post={}",
                        ticks, settled, f2Done, f2Complete, f2Gen,
                        finalPendingCalls, finalPendingEvents, finalDispatchCalls, finalDispatchEvents,
                        originalPort == null || getPortDirect(eventCapture) == originalPort,
                        describeSettleState(eventCapture, knowledgeService),
                        postSnap == null ? "null" : postSnap.describe());

                if (!settled) {
                    failures.add("postDrain: did not settle at targetGen=" + targetGen
                            + " (" + describeSettleState(eventCapture, knowledgeService) + ")");
                }
                if (f2 == null || !f2Done || !f2Complete || f2Gen != gen2) {
                    failures.add("postDrain: expected completed f2 at gen=" + gen2
                            + ", got done=" + f2Done + " complete=" + f2Complete + " gen=" + f2Gen);
                }
                List<Long> pendingGens = finalPendingEvents.stream().map(PortCall::generation).toList();
                List<Long> dispatchGens = finalDispatchEvents.stream().map(PortCall::generation).toList();
                if (finalPendingCalls != 2 || !pendingGens.equals(List.of(gen1, gen2))) {
                    failures.add("postDrain: expected pendingCalls=2 for [" + gen1 + ", " + gen2 + "], got "
                            + finalPendingCalls + " " + finalPendingEvents);
                }
                if (finalDispatchCalls != 1 || !dispatchGens.equals(List.of(gen2))) {
                    failures.add("postDrain: expected dispatchCalls=1 for [" + gen2 + "], got "
                            + finalDispatchCalls + " " + finalDispatchEvents);
                }
                if (finalPendingEvents.size() == 2 && finalDispatchEvents.size() == 1) {
                    long p1Seq = finalPendingEvents.get(0).seq();
                    long p2Seq = finalPendingEvents.get(1).seq();
                    long dSeq = finalDispatchEvents.get(0).seq();
                    if (!(p1Seq < p2Seq && p2Seq < dSeq)) {
                        failures.add("postDrain: expected p1Seq < p2Seq < dSeq, got "
                                + p1Seq + ", " + p2Seq + ", " + dSeq);
                    }
                }
                if (postSnap != null) {
                    if (postSnap.requestedGen != gen2 || postSnap.publishedGen != gen2) {
                        failures.add("postDrain: expected req/pub=" + gen2 + "/" + gen2
                                + ", got " + postSnap.requestedGen + "/" + postSnap.publishedGen);
                    }
                    checkSteadyShield(failures, "postDrain.findRecipes", postSnap.find, IRON_INGOT, COPPER_INGOT);
                    checkSteadyShield(failures, "postDrain.resolveEvidence", postSnap.evidence, IRON_INGOT, COPPER_INGOT);
                }
            } catch (Throwable ex) {
                LOGGER.error("[W3_RELOAD_02] unexpected exception during postDrain", ex);
                failures.add("postDrain exception: " + ex);
            } finally {
                if (portInstalled.get() && originalPort != null) {
                    try {
                        setPortDirect(eventCapture, originalPort);
                    } catch (Throwable ex) {
                        LOGGER.error("[W3_RELOAD_02] finally restore port failed", ex);
                    }
                }
                if (workerExec != null) {
                    workerExec.shutdownNow();
                }
            }

            if (!failures.isEmpty()) {
                String summary = String.join(" | ", failures);
                LOGGER.info("[W3_RELOAD_02] FAIL count={} reasons={}", failures.size(), summary);
                helper.fail("w3_reload_02 failed (" + failures.size() + "): " + summary);
                return;
            }
            LOGGER.info("[W3_RELOAD_02] PASS");
            helper.succeed();
        });
    }

    // =========================================================================
    // Query, Assertion & Lifecycle Helpers
    // =========================================================================

    private static OffThreadSnapshot readOffThread(
            ExecutorService workerExec,
            Thread serverThread,
            LocalModpackKnowledgeService knowledgeService,
            DefaultTurnEvidenceProvider evidenceProvider,
            SessionContext session,
            TurnGameContextCapture turnCtx) throws Exception {
        return CompletableFuture.supplyAsync(() -> {
            Thread cur = Thread.currentThread();
            long req = knowledgeService.requestedGeneration();
            long pub = knowledgeService.publishedGeneration();
            QuerySample find = sampleFindRecipes(knowledgeService);
            QuerySample ev = sampleResolveEvidence(evidenceProvider, session, turnCtx);
            return new OffThreadSnapshot(cur != serverThread, cur.getName(), req, pub, find, ev);
        }, workerExec).get(ASYNC_SAFETY_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private static QuerySample sampleFindRecipes(LocalModpackKnowledgeService knowledgeService) {
        ModpackKnowledgePort.RecipeQueryResult res = knowledgeService.findRecipes(SHIELD_ID, true, 8);
        DataFreshness freshness = res.freshness();
        Optional<RecipeRecord> shield = extractExactRecipe(res.recipes(), SHIELD_ID);
        boolean hasIron = shield.isPresent() && recipeConsumesItem(shield.get(), IRON_INGOT);
        boolean hasCopper = shield.isPresent() && recipeConsumesItem(shield.get(), COPPER_INGOT);
        return new QuerySample(
                freshness.status(),
                freshness.unknownReason(),
                List.of(),
                res.recipes().size(),
                shield.isPresent(),
                hasIron,
                hasCopper);
    }

    private static QuerySample sampleResolveEvidence(
            DefaultTurnEvidenceProvider evidenceProvider,
            SessionContext session,
            TurnGameContextCapture turnCtx) {
        KnowledgeEvidenceBundle bundle = evidenceProvider.resolveEvidence(session, SHIELD_QUERY, turnCtx);
        DataFreshness freshness = bundle.dataFreshness();
        Optional<RecipeRecord> shield = extractExactRecipe(bundle.recipes(), SHIELD_ID);
        boolean hasIron = shield.isPresent() && recipeConsumesItem(shield.get(), IRON_INGOT);
        boolean hasCopper = shield.isPresent() && recipeConsumesItem(shield.get(), COPPER_INGOT);
        return new QuerySample(
                freshness.status(),
                freshness.unknownReason(),
                bundle.unknownReasons(),
                bundle.recipes().size(),
                shield.isPresent(),
                hasIron,
                hasCopper);
    }

    private static void checkSteadyShield(
            List<String> failures,
            String label,
            QuerySample sample,
            String expectedIngredient,
            String forbiddenIngredient) {
        if (sample.status() != EvidenceStatus.VERIFIED_CURRENT) {
            failures.add(label + ": expected VERIFIED_CURRENT, got " + sample.describe());
        }
        if (!sample.hasOnlyIngredient(expectedIngredient, forbiddenIngredient)) {
            failures.add(label + ": expected shield with " + expectedIngredient
                    + " (not " + forbiddenIngredient + "), got " + sample.describe());
        }
    }

    private static void checkPendingShield(
            List<String> failures, String label, QuerySample sample, String expectedReason) {
        if (sample.status() != EvidenceStatus.INCOMPLETE) {
            failures.add(label + ": expected INCOMPLETE, got " + sample.describe());
        }
        if (!sample.reason().contains(expectedReason)) {
            failures.add(label + ": expected reason containing " + expectedReason + ", got " + sample.describe());
        }
        if (!sample.hasOnlyIngredient(IRON_INGOT, COPPER_INGOT)) {
            failures.add(label + ": expected retained R1 iron shield while pending, got " + sample.describe());
        }
    }

    private static DefaultTurnEvidenceProvider createIsolatedEvidenceProvider(
            LocalModpackKnowledgeService knowledgeService) {
        DefaultInformationVisibilityPolicy policy = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(policy);
        return new DefaultTurnEvidenceProvider(knowledgeService, inventory, policy);
    }

    private static TurnGameContextCapture verifiedCarriedContext() {
        long now = 1_765_800_000_000L;
        ItemStackData planks = ItemStackData.of("minecraft:oak_planks", "Oak Planks", 6, 0, 0, List.of(), Map.of());
        return new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", now),
                null,
                List.of(),
                List.of(planks),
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

    private static ServerPlayer createIsolatedFakePlayer(ServerLevel level, String name) {
        return FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), name));
    }

    private static boolean isKnowledgeSettled(
            GameEventCapture eventCapture, LocalModpackKnowledgeService knowledgeService) {
        if (eventCapture.getLatestKnowledgeCapture().isEmpty()) {
            return false;
        }
        if (getActiveCaptureSession(eventCapture) != null) {
            return false;
        }
        long gen = eventCapture.getKnowledgeGeneration();
        return gen >= 1L
                && knowledgeService.requestedGeneration() == gen
                && knowledgeService.publishedGeneration() == gen
                && knowledgeService.currentGeneration() == gen
                && knowledgeService.getMetrics().indexReady();
    }

    private static boolean isPublished(LocalModpackKnowledgeService knowledgeService, long targetGen) {
        return targetGen >= 1L
                && knowledgeService.publishedGeneration() >= targetGen
                && knowledgeService.currentGeneration() >= targetGen
                && knowledgeService.getMetrics().indexReady();
    }

    private static boolean awaitPublished(
            MinecraftServer server, LocalModpackKnowledgeService knowledgeService, long targetGen) {
        long deadlineNs = System.nanoTime() + TimeUnit.SECONDS.toNanos(ASYNC_SAFETY_TIMEOUT_SECONDS);
        server.managedBlock(() -> isPublished(knowledgeService, targetGen) || System.nanoTime() >= deadlineNs);
        return isPublished(knowledgeService, targetGen);
    }

    private static String describeSettleState(
            GameEventCapture eventCapture, LocalModpackKnowledgeService knowledgeService) {
        return "{eventGen=" + eventCapture.getKnowledgeGeneration()
                + ",reqGen=" + knowledgeService.requestedGeneration()
                + ",pubGen=" + knowledgeService.publishedGeneration()
                + ",curGen=" + knowledgeService.currentGeneration()
                + ",indexReady=" + knowledgeService.getMetrics().indexReady()
                + ",latestPresent=" + eventCapture.getLatestKnowledgeCapture().isPresent()
                + ",activeSession=" + (getActiveCaptureSession(eventCapture) != null) + "}";
    }

    private static Optional<RecipeRecord> extractExactRecipe(List<RecipeRecord> recipes, String recipeId) {
        for (RecipeRecord recipe : recipes) {
            if (recipeId.equals(recipe.recipeId())) {
                return Optional.of(recipe);
            }
        }
        return Optional.empty();
    }

    private static boolean recipeConsumesItem(RecipeRecord recipe, String itemId) {
        for (RecipeIngredientSpec spec : recipe.inputs()) {
            for (IngredientAlternative alt : spec.alternatives()) {
                if (itemId.equals(alt.itemId())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void writeCopperShieldDatapack(Path datapackRoot) throws IOException {
        deleteRecursivelyIfExists(datapackRoot);
        Files.createDirectories(datapackRoot.resolve("data/minecraft/recipe"));
        Files.writeString(
                datapackRoot.resolve("pack.mcmeta"),
                "{\"pack\":{\"pack_format\":48,\"description\":\"Aria Wave-3 Reload Freshness Probe Pack\"}}",
                StandardCharsets.UTF_8);
        Files.writeString(
                datapackRoot.resolve("data/minecraft/recipe/shield.json"),
                """
                {
                  "type": "minecraft:crafting_shaped",
                  "category": "equipment",
                  "pattern": ["SCS", "SSS", " S "],
                  "key": {
                    "C": { "item": "minecraft:copper_ingot" },
                    "S": { "item": "minecraft:stick" }
                  },
                  "result": { "id": "minecraft:shield", "count": 1 }
                }
                """,
                StandardCharsets.UTF_8);
    }

    private static void deleteRecursivelyIfExists(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            });
        }
    }

    private static Field resolveField(Class<?> owner, String name) {
        try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException ex) {
            throw new IllegalStateException("Missing expected field " + owner.getName() + "." + name, ex);
        }
    }

    private static Method resolveMethod(Class<?> owner, String name, Class<?>... paramTypes) {
        try {
            Method m = owner.getDeclaredMethod(name, paramTypes);
            m.setAccessible(true);
            return m;
        } catch (NoSuchMethodException ex) {
            throw new IllegalStateException("Missing expected method " + owner.getName() + "." + name, ex);
        }
    }

    private static ModpackKnowledgePort getPortDirect(GameEventCapture eventCapture) {
        try {
            return (ModpackKnowledgePort) PORT_FIELD.get(eventCapture);
        } catch (IllegalAccessException ex) {
            throw new IllegalStateException("Cannot read modpackKnowledgePort", ex);
        }
    }

    private static void setPortDirect(GameEventCapture eventCapture, ModpackKnowledgePort port) {
        try {
            PORT_FIELD.set(eventCapture, port);
        } catch (IllegalAccessException ex) {
            throw new IllegalStateException("Cannot set modpackKnowledgePort", ex);
        }
    }

    private static Object getActiveCaptureSession(GameEventCapture eventCapture) {
        try {
            return ACTIVE_SESSION_FIELD.get(eventCapture);
        } catch (IllegalAccessException ex) {
            throw new IllegalStateException("Cannot read activeCaptureSession", ex);
        }
    }

    private static void invokeOnDatapackSync(GameEventCapture eventCapture, OnDatapackSyncEvent event)
            throws Exception {
        try {
            ON_DATAPACK_SYNC_METHOD.invoke(eventCapture, event);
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

    private static ModpackKnowledgePort createPortProxy(ObservingPortHandler handler) {
        return (ModpackKnowledgePort) Proxy.newProxyInstance(
                ModpackKnowledgePort.class.getClassLoader(),
                new Class<?>[] {ModpackKnowledgePort.class},
                handler);
    }

    // =========================================================================
    // Observing Proxy, Event Listener & Counter Types
    // =========================================================================

    private record PortCall(long generation, long seq, long selfNs) {
        @Override
        public String toString() {
            return "{gen=" + generation + ",seq=" + seq + ",selfNs=" + selfNs + "}";
        }
    }

    private static final class ObservingPortHandler implements InvocationHandler {
        private final ModpackKnowledgePort delegate;
        final AtomicLong seqCounter = new AtomicLong(0L);
        final AtomicInteger pendingCount = new AtomicInteger(0);
        final AtomicInteger dispatchCount = new AtomicInteger(0);
        final ConcurrentLinkedQueue<PortCall> pendingEvents = new ConcurrentLinkedQueue<>();
        final ConcurrentLinkedQueue<PortCall> dispatchEvents = new ConcurrentLinkedQueue<>();

        volatile boolean pendingMarked = false;
        volatile boolean dispatchEntered = false;
        volatile boolean dispatchCompleted = false;

        volatile long firstPendingGen = -1L;
        volatile long firstPendingSeq = -1L;
        volatile long firstPendingStartNs = -1L;
        volatile long firstPendingEndNs = -1L;
        volatile long firstPendingSelfNs = -1L;

        volatile long firstDispatchGen = -1L;
        volatile long firstDispatchSeq = -1L;
        volatile long firstDispatchStartNs = -1L;
        volatile long firstDispatchEndNs = -1L;
        volatile long firstDispatchSelfNs = -1L;

        ObservingPortHandler(ModpackKnowledgePort delegate) {
            this.delegate = delegate;
        }

        void reset() {
            pendingMarked = false;
            dispatchEntered = false;
            dispatchCompleted = false;
            firstPendingGen = -1L;
            firstPendingSeq = -1L;
            firstPendingStartNs = -1L;
            firstPendingEndNs = -1L;
            firstPendingSelfNs = -1L;
            firstDispatchGen = -1L;
            firstDispatchSeq = -1L;
            firstDispatchStartNs = -1L;
            firstDispatchEndNs = -1L;
            firstDispatchSelfNs = -1L;
            pendingEvents.clear();
            dispatchEvents.clear();
            pendingCount.set(0);
            dispatchCount.set(0);
            seqCounter.set(0L);
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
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
                long gen = extractGenerationArg(args);
                long seq = seqCounter.incrementAndGet();
                long startNs = System.nanoTime();
                boolean ok = false;
                try {
                    Object out = invokeDelegate(method, args);
                    ok = true;
                    return out;
                } finally {
                    long endNs = System.nanoTime();
                    long selfNs = endNs - startNs;
                    int idx = pendingCount.incrementAndGet();
                    if (idx == 1) {
                        firstPendingGen = gen;
                        firstPendingSeq = seq;
                        firstPendingStartNs = startNs;
                        firstPendingEndNs = endNs;
                        firstPendingSelfNs = selfNs;
                    }
                    // Publish pendingMarked only after delegate.markReloadPending returned so sub3b
                    // has a strict happens-before edge after requestedGeneration advancement.
                    if (ok) {
                        pendingMarked = true;
                    }
                    pendingEvents.add(new PortCall(gen, seq, selfNs));
                }
            }
            if ("updateFromCapture".equals(name)) {
                // Mark dispatchEntered before calling delegate so sub3a/sub3b strictly precede dispatch.
                dispatchEntered = true;
                long startNs = System.nanoTime();
                long gen = (args != null && args.length > 0 && args[0] instanceof RuntimeKnowledgeCapture cap)
                        ? cap.generation()
                        : -1L;
                long seq = seqCounter.incrementAndGet();
                boolean ok = false;
                try {
                    Object out = invokeDelegate(method, args);
                    ok = true;
                    return out;
                } finally {
                    long endNs = System.nanoTime();
                    long selfNs = endNs - startNs;
                    int idx = dispatchCount.incrementAndGet();
                    if (idx == 1) {
                        firstDispatchGen = gen;
                        firstDispatchSeq = seq;
                        firstDispatchStartNs = startNs;
                        firstDispatchEndNs = endNs;
                        firstDispatchSelfNs = selfNs;
                    }
                    if (ok) {
                        dispatchCompleted = true;
                    }
                    dispatchEvents.add(new PortCall(gen, seq, selfNs));
                }
            }
            return invokeDelegate(method, args);
        }

        private Object invokeDelegate(Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(delegate, args);
            } catch (InvocationTargetException ex) {
                throw ex.getCause();
            }
        }

        private static long extractGenerationArg(Object[] args) {
            if (args != null) {
                for (Object arg : args) {
                    if (arg instanceof Long l) {
                        return l;
                    }
                }
                for (Object arg : args) {
                    if (arg instanceof Number n) {
                        return n.longValue();
                    }
                }
            }
            return -1L;
        }
    }

    private static final class ReloadEventObserver {
        private final AtomicBoolean armed = new AtomicBoolean(false);
        final AtomicInteger tagsEventCount = new AtomicInteger(0);
        final AtomicInteger datapackSyncEventCount = new AtomicInteger(0);
        volatile long tagsHighestNs = -1L;
        volatile boolean tagsHighestSeen = false;

        void reset() {
            armed.set(false);
            tagsEventCount.set(0);
            datapackSyncEventCount.set(0);
            tagsHighestNs = -1L;
            tagsHighestSeen = false;
        }

        void arm() {
            armed.set(true);
        }

        void disarm() {
            armed.set(false);
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onTagsHighest(TagsUpdatedEvent event) {
            if (armed.get() && event.getUpdateCause() == TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD) {
                if (tagsHighestNs < 0L) {
                    tagsHighestNs = System.nanoTime();
                }
                tagsHighestSeen = true;
                tagsEventCount.incrementAndGet();
            }
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onDatapackSyncHighest(OnDatapackSyncEvent event) {
            if (armed.get() && event.getPlayer() == null) {
                datapackSyncEventCount.incrementAndGet();
            }
        }
    }

    private record QuerySample(
            EvidenceStatus status,
            String reason,
            List<String> unknownReasons,
            int recipeCount,
            boolean shieldPresent,
            boolean hasIron,
            boolean hasCopper) {

        boolean hasOnlyIngredient(String expected, String forbidden) {
            if (!shieldPresent) {
                return false;
            }
            return has(expected) && !has(forbidden);
        }

        private boolean has(String itemId) {
            if (IRON_INGOT.equals(itemId)) {
                return hasIron;
            }
            if (COPPER_INGOT.equals(itemId)) {
                return hasCopper;
            }
            return false;
        }

        String describe() {
            return "{status=" + status
                    + ",reason='" + reason + "'"
                    + (unknownReasons.isEmpty() ? "" : ",unknownReasons=" + unknownReasons)
                    + ",recipes=" + recipeCount
                    + ",shield=" + shieldPresent
                    + ",iron=" + hasIron
                    + ",copper=" + hasCopper + "}";
        }
    }

    private record OffThreadSnapshot(
            boolean offThread,
            String threadName,
            long requestedGen,
            long publishedGen,
            QuerySample find,
            QuerySample evidence) {

        String describe() {
            return "offThread=" + offThread
                    + " thread=" + threadName
                    + " reqGen=" + requestedGen
                    + " pubGen=" + publishedGen
                    + " find=" + find.describe()
                    + " evidence=" + evidence.describe();
        }
    }

    private static final class BucketCounts {
        long total;
        long verifiedCurrentOld;
        long incompleteOld;
        long unknown;
        long verifiedCurrentNew;
        long other;
        String firstIncompleteReason = "";

        void record(QuerySample sample, String oldIngredient, String newIngredient) {
            total++;
            boolean isOld = sample.hasOnlyIngredient(oldIngredient, newIngredient);
            boolean isNew = sample.hasOnlyIngredient(newIngredient, oldIngredient);
            if (sample.status() == EvidenceStatus.VERIFIED_CURRENT && isOld) {
                verifiedCurrentOld++;
            } else if (sample.status() == EvidenceStatus.INCOMPLETE && isOld) {
                incompleteOld++;
                if (firstIncompleteReason.isEmpty()) {
                    firstIncompleteReason = sample.reason();
                }
            } else if (sample.status() == EvidenceStatus.UNKNOWN) {
                unknown++;
            } else if (sample.status() == EvidenceStatus.VERIFIED_CURRENT && isNew) {
                verifiedCurrentNew++;
            } else {
                other++;
            }
        }

        String describe() {
            return "{total=" + total
                    + ",verifiedCurrentOld=" + verifiedCurrentOld
                    + ",incompleteOld=" + incompleteOld
                    + ",unknown=" + unknown
                    + ",verifiedCurrentNew=" + verifiedCurrentNew
                    + ",other=" + other
                    + (firstIncompleteReason.isEmpty() ? "" : ",firstIncompleteReason='" + firstIncompleteReason + "'")
                    + "}";
        }
    }

    private static final class ReaderStats {
        final BucketCounts sub1BeforeTagsHighest = new BucketCounts();
        final BucketCounts sub2TagsHighestToGenBump = new BucketCounts();
        final BucketCounts sub3aGenBumpToPending = new BucketCounts();
        final BucketCounts sub3bPendingToDispatch = new BucketCounts();
        final BucketCounts sub4DispatchToPublish = new BucketCounts();
        long straddling;
        long postPublishObserved;
        volatile Throwable error;

        String describe() {
            return "sub1_beforeTagsHighest=" + sub1BeforeTagsHighest.describe()
                    + " sub2_tagsHighestToGenBump=" + sub2TagsHighestToGenBump.describe()
                    + " sub3a_genBumpToPending=" + sub3aGenBumpToPending.describe()
                    + " sub3b_pendingToDispatch=" + sub3bPendingToDispatch.describe()
                    + " sub4_dispatchToPublish=" + sub4DispatchToPublish.describe()
                    + " straddling=" + straddling
                    + " postPublishObserved=" + postPublishObserved
                    + (error == null ? "" : " error=" + error);
        }
    }

    private record ReloadPhaseOutcome(
            String phaseName,
            long genBefore,
            long reqBefore,
            long pubBefore,
            long expectedNextGen,
            long genAfter,
            long reqAfter,
            long pubAfter,
            boolean readersReady,
            boolean settled,
            boolean readersJoined,
            int tagsUpdatedCount,
            int globalDatapackSyncCount,
            int pendingCalls,
            long pendingGen,
            long pendingSeq,
            long pendingSelfNs,
            List<PortCall> pendingEvents,
            int dispatchCalls,
            long dispatchGen,
            long dispatchSeq,
            long dispatchSelfNs,
            List<PortCall> dispatchEvents,
            long pendingToDispatchNs,
            long tagsHighestToPendingNs,
            long tagsHighestToDispatchNs,
            long ariaOwnCaptureNs,
            long reloadTotalNs,
            ReaderStats findStats,
            ReaderStats evidenceStats) {}
}
