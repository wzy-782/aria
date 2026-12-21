package com.aria.companion.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.ActiveCompanionPort;
import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.CompanionGesture;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.ConversationHistoryEntry;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.PresentationTextGuard;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SessionProposalState;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.TurnToolContext;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.providers.SessionCredentialStore;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * End-to-end loopback HTTP tests for {@link JavaTurnRuntime} multi-turn history continuity,
 * save/session isolation, ambient observation -> player follow-up anchoring, TTL expiry,
 * and deterministic clock rate-limiting & zero-network-call guards.
 */
class MultiTurnAndAmbientRuntimeTest {

    private static final SessionContext SESSION_A =
            new SessionContext("sess-w3-save-a", "save-alpha-001", "11111111-2222-3333-4444-555555555555");
    private static final SessionContext SESSION_B =
            new SessionContext("sess-w3-save-b", "save-beta-002", "11111111-2222-3333-4444-555555555555");

    private static final HeldItemSnapshot HELD_IRON = HeldItemSnapshot.of(
            "minecraft:iron_ingot", "铁锭", 6, 0, 0, List.of(), Map.of());

    private HttpServer mockServer;
    private int serverPort;
    private final AtomicInteger httpHits = new AtomicInteger(0);
    private final AtomicInteger redirectHits = new AtomicInteger(0);
    private final List<CapturedWireRequest> capturedRequests = new CopyOnWriteArrayList<>();
    private final AtomicReference<Function<CapturedWireRequest, String>> responseHandler = new AtomicReference<>();
    private final AtomicReference<Function<CapturedWireRequest, MockHttpResponse>> httpResponseHandler =
            new AtomicReference<>(null);
    private final List<JavaTurnRuntime> runtimesToShutdown = new ArrayList<>();
    private final List<OpenAiCompatibleCloudProvider> providersToShutdown = new ArrayList<>();

    private record MockHttpResponse(int status, String body, String locationHeader) {}

    private record CapturedWireRequest(String rawBody, JsonObject root, int byteLength) {
        JsonArray messages() {
            return root.getAsJsonArray("messages");
        }

        JsonObject lastUserContext() {
            JsonArray msgs = messages();
            String content = msgs.get(msgs.size() - 1).getAsJsonObject().get("content").getAsString();
            return JsonParser.parseString(content).getAsJsonObject();
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        httpHits.set(0);
        redirectHits.set(0);
        capturedRequests.clear();
        httpResponseHandler.set(null);
        responseHandler.set(req -> chatJson("收到，我明白了。", "已收到", null, "calm", "none"));
        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "w3-runtime-loopback-http");
            t.setDaemon(true);
            return t;
        }));
        mockServer.createContext("/redirected", exchange -> {
            redirectHits.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            sendJson(exchange, 200, ambientJson("不应跟随重定向", "calm", "none", false));
        });
        mockServer.createContext("/", exchange -> {
            byte[] bytes = exchange.getRequestBody().readAllBytes();
            String raw = new String(bytes, StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
            CapturedWireRequest captured = new CapturedWireRequest(raw, root, bytes.length);
            capturedRequests.add(captured);
            httpHits.incrementAndGet();
            Function<CapturedWireRequest, MockHttpResponse> custom = httpResponseHandler.get();
            if (custom != null) {
                MockHttpResponse mock = custom.apply(captured);
                if (mock.locationHeader() != null) {
                    exchange.getResponseHeaders().set("Location", mock.locationHeader());
                }
                sendJson(exchange, mock.status(), mock.body());
                return;
            }
            String resp = responseHandler.get().apply(captured);
            sendJson(exchange, 200, resp);
        });
        mockServer.start();
        serverPort = mockServer.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        for (JavaTurnRuntime runtime : runtimesToShutdown) {
            runtime.shutdown();
        }
        runtimesToShutdown.clear();
        for (OpenAiCompatibleCloudProvider provider : providersToShutdown) {
            provider.shutdown();
        }
        providersToShutdown.clear();
        if (mockServer != null) {
            mockServer.stop(0);
        }
    }

    @Test
    void multiTurnContinuityTransmitsRealHistoryStaysUnderByteCapAndIsolatesOnSessionChange() throws Exception {
        AtomicLong clock = new AtomicLong(1_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-multiturn-1111");
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        runtime.setClockMs(clock::get);

        AtomicInteger turnCounter = new AtomicInteger(0);
        responseHandler.set(req -> {
            int n = turnCounter.incrementAndGet();
            if (n == 1) {
                return chatJson("我先记下紫晶峡谷北坡的坐标标记，咱们先探北坡吧。", "先探北坡", "她低头核对了下手里的羊皮图", "focused", "nod");
            }
            if (n == 2) {
                return chatJson("北坡那段路陡，带足火把和铁镐稳妥些。", "北坡备齐火把", null, "happy", "head_tilt");
            }
            return chatJson("行，那就按新存档的进度重新整理。", "重新整理进度", null, "calm", "none");
        });

        // Turn 1 in Save A
        AriaProtocolModels.CompanionReplyResponse r1 = runtime.submitTurn(
                turnReq("req-t1", SESSION_A, "咱们出发前先走哪边？")).future().get(5, TimeUnit.SECONDS);
        assertEquals("ok", r1.status);
        assertEquals("focused", r1.mood);
        assertEquals(CompanionMood.FOCUSED, runtime.currentMood(SESSION_A));

        CapturedWireRequest wire1 = capturedRequests.get(0);
        assertEquals(2, wire1.messages().size()); // system + current user
        assertTrue(wire1.byteLength() <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);

        // Turn 2 in Save A: must include Turn 1 user + assistant messages in messages[] and updated current_mood
        clock.addAndGet(5_000L);
        AriaProtocolModels.CompanionReplyResponse r2 = runtime.submitTurn(
                turnReq("req-t2", SESSION_A, "那北坡需要多带什么？")).future().get(5, TimeUnit.SECONDS);
        assertEquals("ok", r2.status);
        assertEquals("happy", r2.mood);
        assertEquals(CompanionMood.HAPPY, runtime.currentMood(SESSION_A));

        CapturedWireRequest wire2 = capturedRequests.get(1);
        assertEquals(4, wire2.messages().size()); // system + u1 + a1 + current user
        assertEquals("user", wire2.messages().get(1).getAsJsonObject().get("role").getAsString());
        assertEquals("咱们出发前先走哪边？", wire2.messages().get(1).getAsJsonObject().get("content").getAsString());
        assertEquals("assistant", wire2.messages().get(2).getAsJsonObject().get("role").getAsString());
        assertEquals("我先记下紫晶峡谷北坡的坐标标记，咱们先探北坡吧。", wire2.messages().get(2).getAsJsonObject().get("content").getAsString());
        assertEquals("focused", wire2.lastUserContext().get("current_mood").getAsString());
        assertTrue(wire2.byteLength() <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);

        // Turn 3 in Save A: must include Turn 1 + Turn 2 exchanges (6 messages total)
        clock.addAndGet(5_000L);
        runtime.submitTurn(turnReq("req-t3", SESSION_A, "好，那我先去拿火把。")).future().get(5, TimeUnit.SECONDS);
        CapturedWireRequest wire3 = capturedRequests.get(2);
        assertEquals(6, wire3.messages().size());
        assertEquals("user", wire3.messages().get(3).getAsJsonObject().get("role").getAsString());
        assertEquals("那北坡需要多带什么？", wire3.messages().get(3).getAsJsonObject().get("content").getAsString());
        assertEquals("assistant", wire3.messages().get(4).getAsJsonObject().get("role").getAsString());
        assertEquals("北坡那段路陡，带足火把和铁镐稳妥些。", wire3.messages().get(4).getAsJsonObject().get("content").getAsString());
        assertEquals("happy", wire3.lastUserContext().get("current_mood").getAsString());
        assertTrue(wire3.byteLength() <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);

        // Also seed a pending observation and a rate-limiter entry on Save A
        runtime.recordPendingObservation(SESSION_A, new PendingCompanionObservation(
                "obs-save-a", "unfamiliar_block", "create:millstone", "石磨", "左侧",
                0, 0, 0, false, "发现石磨", "她留意到左侧石磨", CompanionMood.CURIOUS, clock.get(), clock.get() + 60_000L));
        assertTrue(runtime.peekPendingObservation(SESSION_A).isPresent());
        AmbientReactionRateLimiter.Permit pA = runtime.ambientRateLimiter().tryAcquire(SESSION_A);
        assertTrue(pA.allowed());
        assertEquals(1, runtime.ambientRateLimiter().callsInLastHour(SESSION_A));

        // Switch to Save B: wipes Save A's history, mood, and pendingObservation, while keeping shared rate limiter
        runtime.onSessionChanged(SESSION_B);
        assertTrue(runtime.conversationHistory(SESSION_A).isEmpty());
        assertEquals(CompanionMood.CALM, runtime.currentMood(SESSION_A));
        assertTrue(runtime.peekPendingObservation(SESSION_A).isEmpty());
        assertEquals(1, runtime.ambientRateLimiter().callsInLastHour(SESSION_A));
        assertEquals(1, runtime.ambientRateLimiter().callsInLastHour(SESSION_B));
        assertEquals(0, runtime.ambientRateLimiter().callsInLastHour(null));

        // First turn in Save B must contain ZERO Save A history, mood, or pending observation
        runtime.submitTurn(turnReq("req-b1", SESSION_B, "这里是什么地方？")).future().get(5, TimeUnit.SECONDS);
        CapturedWireRequest wireB = capturedRequests.get(3);
        assertEquals(2, wireB.messages().size(), "Save B must start with clean history");
        assertEquals("calm", wireB.lastUserContext().get("current_mood").getAsString());
        assertFalse(wireB.lastUserContext().has("pending_observation"));
        assertFalse(wireB.rawBody().contains("紫晶峡谷北坡"));
        assertFalse(wireB.rawBody().contains("北坡"));
        assertFalse(wireB.rawBody().contains("石磨"));

        // Leaving world (onSessionChanged(null)) also wipes Save B cleanly
        runtime.onSessionChanged(null);
        assertTrue(runtime.conversationHistory(SESSION_B).isEmpty());
        assertEquals(CompanionMood.CALM, runtime.currentMood(SESSION_B));
    }

    @Test
    void ambientObservationAnchorsFollowUpConsumesOnceAndEvictsExpiredObservations() throws Exception {
        AtomicLong clock = new AtomicLong(2_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-ambient-2222");
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        runtime.setClockMs(clock::get);

        RecordingUiCallback ui = new RecordingUiCallback();
        runtime.setUiCallback(ui);

        // Route ambient reaction vs player turns cleanly on the loopback server
        responseHandler.set(req -> {
            if (req.lastUserContext().has("event_category")) {
                return ambientJson("Aria 忽然停步，偏头盯着右前方那座陌生基座。", "surprised", "look_target", true);
            }
            return chatJsonEchoingPendingObs(
                    req, "刚才右前方那座符文基座有点不对劲，先别贸然碰它。", "右前方基座有异",
                    "她压低声音朝那边扬了扬下巴", "alert", "alert_stance");
        });

        // 1) Trigger ambient reaction
        AmbientReactionRequest ambientReq = new AmbientReactionRequest(
                SESSION_A,
                "aria",
                CompanionMood.CALM,
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "右前方出现未见过的符文基座",
                "符文基座",
                "右前方",
                "minecraft:overworld",
                "dusk",
                0.9d,
                List.of());
        AmbientReactionResult ambRes = runtime.submitAmbientReaction(ambientReq).get(5, TimeUnit.SECONDS);
        assertTrue(ambRes.isOk());
        assertEquals(1, httpHits.get());
        assertEquals(CompanionMood.SURPRISED, ambRes.mood());
        assertEquals(CompanionGesture.LOOK_TARGET, ambRes.gesture());

        // Stored pending observation + callbacks + ambient history entry
        Optional<PendingCompanionObservation> storedOpt = runtime.peekPendingObservation(SESSION_A);
        assertTrue(storedOpt.isPresent());
        assertEquals("符文基座", storedOpt.get().targetDisplayName());
        assertEquals("Aria 忽然停步，偏头盯着右前方那座陌生基座。", storedOpt.get().systemNoticeText());
        assertEquals(1, ui.ambientObservations.size());
        assertEquals(storedOpt.get().observationId(), ui.ambientObservations.get(0).observationId());
        assertEquals(List.of("surprised:ambient"), ui.moodChanges);
        assertEquals(CompanionMood.SURPRISED, runtime.currentMood(SESSION_A));

        List<ConversationHistoryEntry> histAfterAmbient = runtime.conversationHistory(SESSION_A);
        assertEquals(1, histAfterAmbient.size());
        assertEquals(ConversationHistoryEntry.ROLE_AMBIENT, histAfterAmbient.get(0).role());
        assertEquals("Aria 忽然停步，偏头盯着右前方那座陌生基座。", histAfterAmbient.get(0).text());

        // 2) Player asks follow-up: outbound wire request includes BOTH pending_observation AND [刚才的见闻]
        clock.addAndGet(10_000L);
        AriaProtocolModels.CompanionReplyResponse followUpReply = runtime.submitTurn(
                turnReq("req-followup", SESSION_A, "怎么了？我看你似乎发现了什么")).future().get(5, TimeUnit.SECONDS);
        assertEquals("ok", followUpReply.status);
        assertEquals("alert", followUpReply.mood);
        assertEquals(2, httpHits.get());

        CapturedWireRequest followUpWire = capturedRequests.get(1);
        assertEquals(2, followUpWire.messages().size()); // strict [system, user]; trailing ambient folds into JSON
        assertEquals("system", followUpWire.messages().get(0).getAsJsonObject().get("role").getAsString());
        assertEquals("user", followUpWire.messages().get(1).getAsJsonObject().get("role").getAsString());

        JsonObject followUpCtx = followUpWire.lastUserContext();
        JsonArray recentAmbientNotes = followUpCtx.getAsJsonArray("recent_ambient_notes");
        assertNotNull(recentAmbientNotes, "Trailing ambient entry must fold into recent_ambient_notes");
        assertEquals(1, recentAmbientNotes.size());
        assertEquals("[刚才的见闻] Aria 忽然停步，偏头盯着右前方那座陌生基座。", recentAmbientNotes.get(0).getAsString());
        assertEquals("surprised", followUpCtx.get("current_mood").getAsString());
        assertTrue(followUpCtx.has("pending_observation"), "Follow-up wire request must carry pending_observation");
        JsonObject pendingJson = followUpCtx.getAsJsonObject("pending_observation");
        assertEquals("符文基座", pendingJson.get("target_display_name").getAsString());
        assertEquals("右前方", pendingJson.get("relative_direction").getAsString());

        // Pending observation is consumed after reply completes; mood updated via reply callback
        assertTrue(runtime.peekPendingObservation(SESSION_A).isEmpty(), "Pending observation must be consumed after reply");
        assertEquals(List.of("surprised:ambient", "alert:reply"), ui.moodChanges);

        // 3) Next turn no longer sends pending_observation
        clock.addAndGet(5_000L);
        runtime.submitTurn(turnReq("req-turn3", SESSION_A, "行，那我们先绕开走。")).future().get(5, TimeUnit.SECONDS);
        CapturedWireRequest turn3Wire = capturedRequests.get(2);
        assertEquals(4, turn3Wire.messages().size()); // [system, user(with folded ambient), assistant, user]
        assertEquals(
                "[刚才的见闻] Aria 忽然停步，偏头盯着右前方那座陌生基座。\n怎么了？我看你似乎发现了什么",
                turn3Wire.messages().get(1).getAsJsonObject().get("content").getAsString());
        assertFalse(turn3Wire.lastUserContext().has("recent_ambient_notes"));
        assertFalse(turn3Wire.lastUserContext().has("pending_observation"),
                "Consumed pending_observation must not be re-sent on Turn 3");

        // 4) Expired PendingCompanionObservation is evicted and NEVER sent on wire
        long obsCreatedAt = clock.get();
        PendingCompanionObservation expiringObs = new PendingCompanionObservation(
                "obs-expiring",
                PendingCompanionObservation.CATEGORY_WEATHER_OR_NIGHTFALL,
                "",
                "雷暴",
                "头顶",
                0, 0, 0, false,
                "远处开始打雷",
                "她抬头望了望压低的乌云。",
                CompanionMood.WORRIED,
                obsCreatedAt,
                obsCreatedAt + PendingCompanionObservation.DEFAULT_TTL_MS);
        runtime.recordPendingObservation(SESSION_A, expiringObs);
        assertTrue(runtime.peekPendingObservation(SESSION_A).isPresent());

        // Advance past DEFAULT_TTL_MS (180,000 ms)
        clock.addAndGet(PendingCompanionObservation.DEFAULT_TTL_MS + 1L);
        assertTrue(runtime.peekPendingObservation(SESSION_A).isEmpty(), "Expired observation must be evicted on peek");

        // Also verify direct expiry eviction inside submitTurn without calling peek first
        long obs2CreatedAt = clock.get();
        runtime.recordPendingObservation(SESSION_A, new PendingCompanionObservation(
                "obs-expiring-2",
                PendingCompanionObservation.CATEGORY_WEATHER_OR_NIGHTFALL,
                "",
                "夜幕",
                "",
                0, 0, 0, false,
                "天色完全黑了下来",
                "她轻声提醒天黑了。",
                CompanionMood.WORRIED,
                obs2CreatedAt,
                obs2CreatedAt + 30_000L));
        clock.addAndGet(30_001L);

        runtime.submitTurn(turnReq("req-after-expiry", SESSION_A, "前面还有多久到营地？"))
                .future().get(5, TimeUnit.SECONDS);
        CapturedWireRequest afterExpiryWire = capturedRequests.get(3);
        assertFalse(afterExpiryWire.lastUserContext().has("pending_observation"),
                "Expired pending_observation must never be sent to cloud");
    }

    @Test
    void rateLimiterEnforcesCooldownHourlyCapAndHardClampWithDeterministicClock() {
        AtomicLong clock = new AtomicLong(10_000_000L);

        // Hard clamp > 24 -> 24/hr
        AmbientReactionRateLimiter clamped = new AmbientReactionRateLimiter(1_000L, 100, clock::get);
        assertEquals(AmbientReactionRateLimiter.HARD_MAX_CALLS_PER_HOUR, clamped.maxCallsPerHour());

        // Default 100,000 ms cooldown & 18/hr cap
        AmbientReactionRateLimiter limiter = new AmbientReactionRateLimiter(
                AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS,
                AmbientReactionRateLimiter.DEFAULT_MAX_CALLS_PER_HOUR,
                clock::get);
        assertEquals(100_000L, limiter.minCooldownMs());
        assertEquals(18, limiter.maxCallsPerHour());

        // First call allowed
        AmbientReactionRateLimiter.Permit first = limiter.tryAcquire(SESSION_A);
        assertTrue(first.allowed());

        // Immediate burst and 99,999 ms later -> blocked by cooldown
        assertFalse(limiter.tryAcquire(SESSION_A).allowed());
        clock.addAndGet(99_999L);
        AmbientReactionRateLimiter.Permit stillBlocked = limiter.tryAcquire(SESSION_A);
        assertFalse(stillBlocked.allowed());
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED, stillBlocked.skipStatus());

        // At exact 100,000 ms -> allowed
        clock.addAndGet(1L);
        assertTrue(limiter.tryAcquire(SESSION_A).allowed());

        // Fill remaining 16 slots (total 18 within 1 hour)
        for (int i = 2; i < 18; i++) {
            clock.addAndGet(100_000L);
            assertTrue(limiter.tryAcquire(SESSION_A).allowed(), "Call #" + (i + 1) + " should be allowed");
        }
        assertEquals(18, limiter.callsInLastHour(SESSION_A));

        // 19th call even after 100,000 ms cooldown is blocked by 18/hr rolling cap
        clock.addAndGet(100_000L);
        AmbientReactionRateLimiter.Permit capBlocked = limiter.tryAcquire(SESSION_A);
        assertFalse(capBlocked.allowed());
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED, capBlocked.skipStatus());

        // Advance until first call (at t=10_000_000L) ages out of the 3,600,000 ms rolling window
        clock.set(10_000_000L + AmbientReactionRateLimiter.ONE_HOUR_MS);
        assertEquals(17, limiter.callsInLastHour(SESSION_A));
        assertTrue(limiter.tryAcquire(SESSION_A).allowed(), "Rolling 1h window expiry must reopen slot");
    }

    @Test
    void rateLimiterAppliesTieredHighAfterLowCooldownAndRuntimeForwardsEventCategory() throws Exception {
        AtomicLong clock = new AtomicLong(10_000_000L);
        AmbientReactionRateLimiter limiter = new AmbientReactionRateLimiter(
                AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS,
                AmbientReactionRateLimiter.DEFAULT_MAX_CALLS_PER_HOUR,
                clock::get);

        // biome_or_dimension -> structure_or_landmark: +10s denied, +24,999ms denied, +26s allowed; biome->biome +26s denied.
        assertTrue(limiter.tryAcquire(SESSION_A, "biome_or_dimension").allowed());
        clock.addAndGet(10_000L);
        assertFalse(limiter.tryAcquire(SESSION_A, "structure_or_landmark").allowed());
        clock.addAndGet(14_999L);
        assertFalse(limiter.tryAcquire(SESSION_A, "structure_or_landmark").allowed());
        clock.addAndGet(1_001L); // +26s
        assertFalse(limiter.tryAcquire(SESSION_A, "biome_or_dimension").allowed());
        assertFalse(limiter.tryAcquire(SESSION_A, "unfamiliar_block").allowed());
        AmbientReactionRateLimiter.Permit structPermit = limiter.tryAcquire(SESSION_A, "structure_or_landmark");
        assertTrue(structPermit.allowed());

        // Permit.release() rolls back to the prior biome_or_dimension record at t=0.
        structPermit.release();
        assertEquals(1, limiter.callsInLastHour(SESSION_A));
        assertFalse(limiter.tryAcquire(SESSION_A, "biome_or_dimension").allowed());
        assertTrue(limiter.tryAcquire(SESSION_A, "structure_or_landmark").allowed());

        // structure -> structure and structure -> biome at +26s denied; full 100s required.
        clock.addAndGet(26_000L);
        assertFalse(limiter.tryAcquire(SESSION_A, "structure_or_landmark").allowed());
        assertFalse(limiter.tryAcquire(SESSION_A, "combat_aftermath").allowed());
        assertFalse(limiter.tryAcquire(SESSION_A, "biome_or_dimension").allowed());
        clock.addAndGet(74_000L); // +100s

        // weather_or_nightfall -> combat_aftermath with trim/case normalization at exact +25s.
        assertTrue(limiter.tryAcquire(SESSION_A, "  WEATHER_OR_NIGHTFALL ").allowed());
        clock.addAndGet(25_000L);
        assertTrue(limiter.tryAcquire(SESSION_A, " Combat_Aftermath ").allowed());

        // 1-arg (null category) and non-low category -> high still require full 100s.
        clock.addAndGet(100_000L);
        assertTrue(limiter.tryAcquire(SESSION_A).allowed());
        clock.addAndGet(26_000L);
        assertFalse(limiter.tryAcquire(SESSION_A, "structure_or_landmark").allowed());
        clock.addAndGet(74_000L);
        assertTrue(limiter.tryAcquire(SESSION_A, "unfamiliar_block").allowed());
        clock.addAndGet(26_000L);
        assertFalse(limiter.tryAcquire(SESSION_A, "combat_aftermath").allowed());

        // Math.min(minCooldownMs, 25_000L) when configured minCooldownMs < 25s.
        AmbientReactionRateLimiter shortLimiter = new AmbientReactionRateLimiter(5_000L, 18, clock::get);
        assertTrue(shortLimiter.tryAcquire(SESSION_A, "biome_or_dimension").allowed());
        clock.addAndGet(4_999L);
        assertFalse(shortLimiter.tryAcquire(SESSION_A, "structure_or_landmark").allowed());
        clock.addAndGet(1L);
        assertTrue(shortLimiter.tryAcquire(SESSION_A, "structure_or_landmark").allowed());

        // 18/h rolling cap is still enforced even on low -> high after +26s.
        AtomicLong capClock = new AtomicLong(50_000_000L);
        AmbientReactionRateLimiter capLimiter = new AmbientReactionRateLimiter(100_000L, 18, capClock::get);
        for (int i = 0; i < 18; i++) {
            assertTrue(capLimiter.tryAcquire(SESSION_A, "biome_or_dimension").allowed());
            if (i < 17) {
                capClock.addAndGet(100_000L);
            }
        }
        capClock.addAndGet(26_000L);
        assertFalse(capLimiter.tryAcquire(SESSION_A, "structure_or_landmark").allowed());

        // JavaTurnRuntime.submitAmbientReaction forwards request.eventCategory().
        AtomicLong rtClock = new AtomicLong(80_000_000L);
        AtomicInteger providerCalls = new AtomicInteger(0);
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider(null, (req, tok) -> {
                    providerCalls.incrementAndGet();
                    return CompletableFuture.completedFuture(AmbientReactionResult.ok(
                            "Aria 望向远方。", CompanionMood.CURIOUS, CompanionGesture.NONE, false, null));
                }),
                5_000L));
        rt.setClockMs(rtClock::get);
        rt.onSessionChanged(SESSION_A);

        AmbientReactionRequest biomeReq = new AmbientReactionRequest(
                SESSION_A, "aria", CompanionMood.CALM, "biome_or_dimension",
                "进入平原", "平原", "前方", "minecraft:overworld", "day", 1.0d, List.of());
        AmbientReactionRequest structReq = new AmbientReactionRequest(
                SESSION_A, "aria", CompanionMood.CALM, "structure_or_landmark",
                "发现石塔", "石塔", "前方", "minecraft:overworld", "day", 1.0d, List.of());

        assertTrue(rt.submitAmbientReaction(biomeReq).get(5, TimeUnit.SECONDS).isOk());
        rtClock.addAndGet(10_000L);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED,
                rt.submitAmbientReaction(structReq).get(5, TimeUnit.SECONDS).status());
        rtClock.addAndGet(16_000L); // +26s
        assertTrue(rt.submitAmbientReaction(structReq).get(5, TimeUnit.SECONDS).isOk());
        rtClock.addAndGet(26_000L);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED,
                rt.submitAmbientReaction(structReq).get(5, TimeUnit.SECONDS).status());
        assertEquals(2, providerCalls.get());
    }

    @Test
    void runtimeAuthorizesPendingStayAndFollowWithActionAppliedVerifiedAlwaysFalse() throws Exception {
        AtomicReference<java.util.function.Function<NativeTurnRequest, AriaProtocolModels.CompanionReplyResponse>> fn =
                new AtomicReference<>();
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider((req, tok) -> CompletableFuture.completedFuture(fn.get().apply(req)), null),
                5_000L));

        // Authorized STAY (including negative-FOLLOW) and FOLLOW preserve present/future agreement; verified stays false.
        fn.set(req -> {
            AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "好，我留在这儿等你，早点回来。");
            r.action.type = "stay";
            r.action.requiresExplicitIntent = false;
            r.actionAppliedVerified = true;
            return r;
        });
        AriaProtocolModels.CompanionReplyResponse stay =
                rt.submitTurn(turnReq("req-rt-stay", SESSION_A, "你在这儿等我一会儿")).future().get(5, TimeUnit.SECONDS);
        assertEquals("STAY", stay.action.type);
        assertTrue(stay.action.requiresExplicitIntent);
        assertFalse(stay.actionAppliedVerified);
        assertEquals("好，我留在这儿等你，早点回来。", stay.dialogue);

        fn.set(req -> {
            AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "好，我停止跟随。");
            r.action.type = "STAY";
            r.actionAppliedVerified = true;
            return r;
        });
        AriaProtocolModels.CompanionReplyResponse negFollowStay =
                rt.submitTurn(turnReq("req-rt-nf", SESSION_A, "别跟着我")).future().get(5, TimeUnit.SECONDS);
        assertEquals("STAY", negFollowStay.action.type);
        assertFalse(negFollowStay.actionAppliedVerified);
        assertEquals("好，我停止跟随。", negFollowStay.dialogue);

        fn.set(req -> {
            AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "好，我继续跟随。");
            r.action.type = "FOLLOW";
            r.actionAppliedVerified = true;
            return r;
        });
        AriaProtocolModels.CompanionReplyResponse follow =
                rt.submitTurn(turnReq("req-rt-follow", SESSION_A, "跟我走吧")).future().get(5, TimeUnit.SECONDS);
        assertEquals("FOLLOW", follow.action.type);
        assertTrue(follow.action.requiresExplicitIntent);
        assertFalse(follow.actionAppliedVerified);
        assertEquals("好，我继续跟随。", follow.dialogue);

        // Completed past-tense or opposite-direction claim clamps authorized STAY back to NONE + fallback.
        for (String badDialogue : List.of("我已经停下了。", "好，我继续跟随。")) {
            fn.set(req -> {
                AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, badDialogue);
                r.action.type = "STAY";
                r.actionAppliedVerified = true;
                return r;
            });
            AriaProtocolModels.CompanionReplyResponse clamped = rt.submitTurn(
                    turnReq("req-rt-bad-" + badDialogue.length(), SESSION_A, "你在这儿等我一会儿"))
                    .future().get(5, TimeUnit.SECONDS);
            assertEquals("NONE", clamped.action.type, badDialogue);
            assertFalse(clamped.actionAppliedVerified, badDialogue);
            assertNotEquals(badDialogue, clamped.dialogue);
            assertTrue(clamped.missingFacts.contains("ordinary_dialogue_guard_fallback"));
        }

        // externalRetrievalsExecuted > 0 (even with 0 returned docs) blocks STAY.
        TurnToolContext extAttempted = TurnToolContext.initial(true, true)
                .withRoundResults(List.of(), List.of(), List.of(), 1, 1, List.of());
        fn.set(req -> {
            AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "好，我留在这儿等你。");
            r.action.type = "STAY";
            r.actionAppliedVerified = true;
            return r;
        });
        AriaProtocolModels.CompanionReplyResponse extBlocked = rt.submitTurn(
                turnReq("req-rt-ext0", SESSION_A, "你在这儿等我一会儿").withToolContext(extAttempted))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals("NONE", extBlocked.action.type);
        assertFalse(extBlocked.actionAppliedVerified);

        // Non-tool ordinary turn with null reply.action gets safe NONE default without triggering fallback.
        fn.set(req -> {
            AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "前面挺安静的。");
            r.action = null;
            r.actionAppliedVerified = true;
            return r;
        });
        AriaProtocolModels.CompanionReplyResponse nullAct =
                rt.submitTurn(turnReq("req-rt-null-act", SESSION_A, "前面怎么样？")).future().get(5, TimeUnit.SECONDS);
        assertNotNull(nullAct.action);
        assertEquals("NONE", nullAct.action.type);
        assertTrue(nullAct.action.requiresExplicitIntent);
        assertEquals("", nullAct.action.reason);
        assertFalse(nullAct.actionAppliedVerified);
        assertEquals("前面挺安静的。", nullAct.dialogue);
    }

    @Test
    void submitAmbientReactionEnforcesAllZeroNetworkGuardsWithoutBurningPermitWhenUnconfigured() throws Exception {
        AtomicLong clock = new AtomicLong(5_000_000L);
        AmbientReactionRequest sampleAmbient = new AmbientReactionRequest(
                SESSION_A, "ember", CompanionMood.CALM,
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "发现齿轮箱", "齿轮箱", "前方", "minecraft:overworld", "day", 1.0d, List.of());

        // 1) Offline mode -> skipped_offline, 0 network calls
        JavaTurnRuntime offlineRuntime = track(JavaTurnRuntime.forOfflineTest(5_000L));
        AmbientReactionResult offRes = offlineRuntime.submitAmbientReaction(sampleAmbient).get(5, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_OFFLINE, offRes.status());
        assertEquals(0, httpHits.get());

        // 2) Live mode with test provider -> skipped_offline, 0 network calls
        NativeModelProvider customTestProvider = new NativeModelProvider() {
            @Override public String providerId() { return "fake_test"; }
            @Override public String modeTag() { return "fake"; }
            @Override public boolean isTestProvider() { return true; }
            @Override public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                    NativeTurnRequest request, CancellationToken cancellationToken) {
                return CompletableFuture.completedFuture(new AriaProtocolModels.CompanionReplyResponse());
            }
        };
        JavaTurnRuntime testProvRuntime = track(new JavaTurnRuntime(NativeRuntimeMode.JAVA_LIVE, customTestProvider, 5_000L));
        assertEquals(
                AmbientReactionResult.STATUS_SKIPPED_OFFLINE,
                testProvRuntime.submitAmbientReaction(sampleAmbient).get(5, TimeUnit.SECONDS).status());

        // 3) Live unconfigured (provider == null) -> skipped_unconfigured, 0 permits burned
        JavaTurnRuntime nullProvRuntime = track(JavaTurnRuntime.forLiveUnconfigured(5_000L));
        nullProvRuntime.setClockMs(clock::get);
        assertEquals(
                AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED,
                nullProvRuntime.submitAmbientReaction(sampleAmbient).get(5, TimeUnit.SECONDS).status());
        assertEquals(0, nullProvRuntime.ambientRateLimiter().callsInLastHour(SESSION_A));

        // 4) Live OpenAiCompatibleCloudProvider with MISSING API key -> skipped_unconfigured, 0 HTTP calls,
        //    AND rolls back rate-limiter permit so setting the key right after at the SAME clock succeeds immediately!
        String baseUrl = "http://127.0.0.1:" + serverPort + "/v1";
        SessionCredentialStore store = new SessionCredentialStore(); // empty initially!
        CloudProviderConfig cfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "gpt-4.1-mini", 5_000, 512);
        OpenAiCompatibleCloudProvider cloudProvider = new OpenAiCompatibleCloudProvider(() -> cfg, store);
        providersToShutdown.add(cloudProvider);

        JavaTurnRuntime liveRuntime = track(JavaTurnRuntime.forLiveCloud(cloudProvider, 5_000L));
        liveRuntime.setClockMs(clock::get);
        responseHandler.set(req -> ambientJson("Ember 盯着那个齿轮箱，眼神亮了一下。", "curious", "head_tilt", true));

        AmbientReactionResult uncfgRes = liveRuntime.submitAmbientReaction(sampleAmbient).get(5, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED, uncfgRes.status());
        assertEquals(0, httpHits.get(), "Unconfigured provider must perform 0 HTTP calls");
        assertEquals(
                0,
                liveRuntime.ambientRateLimiter().callsInLastHour(SESSION_A),
                "skipped_unconfigured must NOT burn rate-limiter permit");

        // Now configure API key at the exact same timestamp -> immediately succeeds!
        store.setSessionCredential("sk-w3-now-configured-9999", baseUrl);
        AmbientReactionResult okRes = liveRuntime.submitAmbientReaction(sampleAmbient).get(5, TimeUnit.SECONDS);
        assertTrue(okRes.isOk(), "Should succeed immediately since unconfigured call released its permit");
        assertEquals(1, httpHits.get());
        assertEquals(1, liveRuntime.ambientRateLimiter().callsInLastHour(SESSION_A));

        // 5) Cooldown immediately blocks next ambient call (0 extra HTTP calls)
        AmbientReactionResult cooldownRes = liveRuntime.submitAmbientReaction(sampleAmbient).get(5, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED, cooldownRes.status());
        assertEquals(1, httpHits.get());

        // 6) Silent/mute mode -> skipped_muted even after cooldown elapses (0 HTTP calls, no permit burned)
        clock.addAndGet(AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS);
        liveRuntime.setSilentMode(true);
        assertTrue(liveRuntime.isSilentMode());
        AmbientReactionResult mutedRes = liveRuntime.submitAmbientReaction(sampleAmbient).get(5, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_MUTED, mutedRes.status());
        assertEquals(1, httpHits.get());
        assertEquals(1, liveRuntime.ambientRateLimiter().callsInLastHour(SESSION_A));
        liveRuntime.setSilentMode(false);

        // 7) Active player turn in flight -> submitAmbientReaction returns skipped_rate_limited with 0 ambient calls
        CountDownLatch chatArrived = new CountDownLatch(1);
        CountDownLatch releaseChat = new CountDownLatch(1);
        responseHandler.set(req -> {
            if (!req.lastUserContext().has("event_category")) {
                chatArrived.countDown();
                try {
                    releaseChat.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                return chatJson("好的，我先帮你看配方。", "帮你看配方", null, "focused", "nod");
            }
            return ambientJson("不应在对话进行中触发", "calm", "none", false);
        });

        NativeTurnHandle inFlightHandle = liveRuntime.submitTurn(turnReq("req-inflight", SESSION_A, "帮我看下配方"));
        assertTrue(chatArrived.await(3, TimeUnit.SECONDS), "Player turn should be in flight at loopback server");

        AmbientReactionResult duringChat = liveRuntime.submitAmbientReaction(sampleAmbient).get(5, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED, duringChat.status());
        assertEquals(2, httpHits.get(), "Only the 1 prior ambient + 1 active chat turn should hit HTTP (0 ambient during chat)");
        assertEquals(1, liveRuntime.ambientRateLimiter().callsInLastHour(SESSION_A),
                "Blocked ambient during active turn must not burn permit");

        releaseChat.countDown();
        assertEquals("ok", inFlightHandle.future().get(5, TimeUnit.SECONDS).status);
    }

    @Test
    void conversationHistoryStoreHandlesOddEvictionSmallCapacitiesAndEmptySideExchanges() {
        // maxEntries = 1: cannot fit a paired exchange, so recordExchange is a no-op; ambient still fits
        ConversationHistoryStore cap1 = new ConversationHistoryStore(1);
        cap1.recordExchange(SESSION_A, "问", "Aria", "答", null, 1L);
        assertTrue(cap1.snapshot(SESSION_A).isEmpty());
        cap1.recordAmbient(SESSION_A, "Aria", "§a\u3000", 1L);
        assertTrue(cap1.snapshot(SESSION_A).isEmpty());
        assertTrue(cap1.recentAmbientNotices(SESSION_A, 4).isEmpty());
        cap1.recordAmbient(SESSION_A, "Aria", "风起了", 2L);
        assertEquals(1, cap1.snapshot(SESSION_A).size());
        assertEquals(ConversationHistoryEntry.ROLE_AMBIENT, cap1.snapshot(SESSION_A).get(0).role());

        // maxEntries = 3: odd eviction drops orphaned leading ROLE_ASSISTANT
        ConversationHistoryStore cap3 = new ConversationHistoryStore(3);
        cap3.recordExchange(SESSION_A, "u1", "Aria", "a1", null, 1L);
        assertEquals(List.of("u1", "a1"), cap3.snapshot(SESSION_A).stream().map(ConversationHistoryEntry::text).toList());
        cap3.recordExchange(SESSION_A, "u2", "Aria", "a2", null, 2L);
        assertEquals(List.of("u2", "a2"), cap3.snapshot(SESSION_A).stream().map(ConversationHistoryEntry::text).toList());
        cap3.recordAmbient(SESSION_A, "Aria", "amb1", 3L);
        assertEquals(List.of("u2", "a2", "amb1"), cap3.snapshot(SESSION_A).stream().map(ConversationHistoryEntry::text).toList());
        cap3.recordAmbient(SESSION_A, "Aria", "amb2", 4L);
        assertEquals(List.of("amb1", "amb2"), cap3.snapshot(SESSION_A).stream().map(ConversationHistoryEntry::text).toList());
        cap3.recordExchange(SESSION_A, "u3", "Aria", "a3", null, 5L);
        assertEquals(List.of("amb2", "u3", "a3"), cap3.snapshot(SESSION_A).stream().map(ConversationHistoryEntry::text).toList());

        // Even capacity (4) with ambient causing odd eviction never leaves leading assistant
        ConversationHistoryStore cap4 = new ConversationHistoryStore(4);
        cap4.recordExchange(SESSION_A, "u1", "Aria", "a1", null, 1L);
        cap4.recordExchange(SESSION_A, "u2", "Aria", "a2", null, 2L);
        cap4.recordAmbient(SESSION_A, "Aria", "amb1", 3L);
        assertEquals(List.of("u2", "a2", "amb1"), cap4.snapshot(SESSION_A).stream().map(ConversationHistoryEntry::text).toList());

        // Empty/blank/formatting-only on either side drops the entire exchange
        ConversationHistoryStore emptyGuard = new ConversationHistoryStore(8);
        for (String blank : Arrays.asList(null, "", "   ", "§a§l", "\u0007\n")) {
            emptyGuard.recordExchange(SESSION_A, blank, "Aria", "有效回答", null, 1L);
            emptyGuard.recordExchange(SESSION_A, "有效提问", "Aria", blank, null, 2L);
        }
        assertTrue(emptyGuard.snapshot(SESSION_A).isEmpty());
    }

    @Test
    void sameSessionCharacterSwitchIsolatesStateWhileSharingRateLimiter() throws Exception {
        AtomicLong clock = new AtomicLong(1_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-switch-1111");
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        runtime.setClockMs(clock::get);

        AtomicInteger step = new AtomicInteger(0);
        responseHandler.set(req -> switch (step.incrementAndGet()) {
            case 1 -> ambientJson("Aria 看见左侧青苔石碑。", "curious", "look_target", true);
            case 2 -> ambientJson("Ember 听见右侧水轮吱呀响。", "alert", "head_tilt", true);
            case 3 -> chatJsonEchoingPendingObs(req, "水轮轴心缺油了，先停下来看看。", "检查水轮", null, "focused", "nod");
            case 4 -> chatJson("那块青苔石碑刻痕很浅，先绕着看一圈。", "看石碑", null, "happy", "nod");
            default -> ambientJson("Aria 又朝远处望了望。", "calm", "none", false);
        });

        // 1) Aria ambient reaction
        AmbientReactionResult ariaAmb = runtime.submitAmbientReaction(
                sampleAmbient(SESSION_A, "aria", "青苔石碑", "发现青苔石碑")).get(5, TimeUnit.SECONDS);
        assertTrue(ariaAmb.isOk());
        assertEquals(CompanionMood.CURIOUS, runtime.currentMood(SESSION_A));
        assertEquals("青苔石碑", runtime.peekPendingObservation(SESSION_A).orElseThrow().targetDisplayName());
        assertEquals(1, runtime.ambientRateLimiter().callsInLastHour(SESSION_A));

        // 2) Immediate Ember ambient is blocked by the SHARED rate limiter
        AmbientReactionResult emberBlocked = runtime.submitAmbientReaction(
                sampleAmbient(SESSION_A, "ember", "水轮", "发现水轮")).get(5, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED, emberBlocked.status());
        assertEquals(1, httpHits.get());

        // 3) After 100s cooldown (still within Aria's 180s observation TTL), switch to Ember ambient
        clock.addAndGet(AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS);
        AmbientReactionResult emberAmb = runtime.submitAmbientReaction(
                sampleAmbient(SESSION_A, "ember", "水轮", "发现水轮")).get(5, TimeUnit.SECONDS);
        assertTrue(emberAmb.isOk());
        assertEquals(2, runtime.ambientRateLimiter().callsInLastHour(SESSION_A));
        CapturedWireRequest emberAmbWire = capturedRequests.get(1);
        assertFalse(emberAmbWire.lastUserContext().has("recent_notices"),
                "Ember must not inherit Aria's recent ambient notices");
        assertFalse(emberAmbWire.rawBody().contains("青苔石碑"));

        assertEquals(CompanionMood.ALERT, runtime.currentMood(SESSION_A));
        assertEquals("水轮", runtime.peekPendingObservation(SESSION_A).orElseThrow().targetDisplayName());
        assertEquals(1, runtime.conversationHistory(SESSION_A).size());
        assertTrue(runtime.conversationHistory(SESSION_A).get(0).text().contains("水轮"));
        assertEquals(1, runtime.conversationHistory(SESSION_A, "aria").size());
        assertTrue(runtime.conversationHistory(SESSION_A, "aria").get(0).text().contains("青苔石碑"));

        // 4) Ember turn sees only Ember's mood/observation/ambient, zero Aria state
        runtime.submitTurn(turnReq("req-ember-1", SESSION_A, "这水轮怎么修？").withCompanionId("ember"))
                .future().get(5, TimeUnit.SECONDS);
        CapturedWireRequest emberTurnWire = capturedRequests.get(2);
        assertEquals("alert", emberTurnWire.lastUserContext().get("current_mood").getAsString());
        assertEquals("水轮", emberTurnWire.lastUserContext().getAsJsonObject("pending_observation")
                .get("target_display_name").getAsString());
        assertFalse(emberTurnWire.rawBody().contains("青苔石碑"));
        assertEquals(CompanionMood.FOCUSED, runtime.currentMood(SESSION_A));
        assertTrue(runtime.peekPendingObservation(SESSION_A).isEmpty());

        // 5) Switch back to Aria (at t+110s < 180s): Aria's mood, pendingObservation, and history are preserved!
        clock.addAndGet(10_000L);
        runtime.submitTurn(turnReq("req-aria-1", SESSION_A, "刚才那块石碑呢？").withCompanionId("aria"))
                .future().get(5, TimeUnit.SECONDS);
        CapturedWireRequest ariaTurnWire = capturedRequests.get(3);
        assertEquals("curious", ariaTurnWire.lastUserContext().get("current_mood").getAsString());
        assertEquals("青苔石碑", ariaTurnWire.lastUserContext().getAsJsonObject("pending_observation")
                .get("target_display_name").getAsString());
        assertTrue(ariaTurnWire.lastUserContext().getAsJsonArray("recent_ambient_notes")
                .get(0).getAsString().contains("青苔石碑"));
        assertFalse(ariaTurnWire.rawBody().contains("水轮"));
        assertEquals(CompanionMood.HAPPY, runtime.currentMood(SESSION_A));
        assertEquals(3, runtime.conversationHistory(SESSION_A, "ember").size());

        // 6) Next Aria ambient carries ONLY Aria's recent_notices, not Ember's
        clock.addAndGet(AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS);
        assertTrue(runtime.submitAmbientReaction(
                sampleAmbient(SESSION_A, "aria", "山脊", "发现山脊")).get(5, TimeUnit.SECONDS).isOk());
        JsonArray ariaNotices = capturedRequests.get(4).lastUserContext().getAsJsonArray("recent_notices");
        assertEquals(1, ariaNotices.size());
        assertTrue(ariaNotices.get(0).getAsString().contains("青苔石碑"));
        assertFalse(capturedRequests.get(4).rawBody().contains("水轮"));
    }

    @Test
    void ambientTargetMetadataPreservedSingleCallbackAndOmittedFromAmbientWire() throws Exception {
        AtomicLong clock = new AtomicLong(3_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-target-3333");
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        runtime.setClockMs(clock::get);
        RecordingUiCallback ui = new RecordingUiCallback();
        runtime.setUiCallback(ui);

        responseHandler.set(req -> req.lastUserContext().has("event_category")
                ? ambientJson("Aria 盯着前方的符文基座。", "curious", "look_target", true)
                : chatJson("那是一座符文基座。", "符文基座", null, "calm", "none"));

        AmbientReactionRequest targeted = sampleAmbient(SESSION_A, "aria", "符文基座", "发现符文基座")
                .withTarget("Create:Rune_Pedestal", 1234.5d, 72.25d, -5678.75d);
        AmbientReactionResult res = runtime.submitAmbientReaction(targeted).get(5, TimeUnit.SECONDS);
        assertTrue(res.isOk());

        // Ambient wire JSON: zero raw coords and zero targetId
        String ambWire = capturedRequests.get(0).rawBody();
        assertFalse(ambWire.contains("create:rune_pedestal"));
        assertFalse(ambWire.contains("target_id"));
        assertFalse(ambWire.contains("targetId"));
        assertFalse(ambWire.contains("targetPos"));
        assertFalse(ambWire.contains("hasTargetPos"));
        assertFalse(ambWire.contains("1234.5"));
        assertFalse(ambWire.contains("72.25"));
        assertFalse(ambWire.contains("-5678.75"));

        // Stored PendingCompanionObservation preserves targetId + coords with exactly ONE callback
        PendingCompanionObservation stored = runtime.peekPendingObservation(SESSION_A).orElseThrow();
        assertEquals("create:rune_pedestal", stored.targetId());
        assertTrue(stored.hasTargetPos());
        assertEquals(1234.5d, stored.targetPosX());
        assertEquals(72.25d, stored.targetPosY());
        assertEquals(-5678.75d, stored.targetPosZ());
        assertEquals(1, ui.ambientObservations.size());
        assertEquals("create:rune_pedestal", ui.ambientObservations.get(0).targetId());

        // Replacing same non-empty observationId updates value WITHOUT double-firing callback
        runtime.recordPendingObservation(SESSION_A, stored.withTargetPos(2345.5d, 81.25d, -6789.75d));
        assertEquals(1, ui.ambientObservations.size(), "Same observationId must not double-fire callback");
        assertEquals(2345.5d, runtime.peekPendingObservation(SESSION_A).orElseThrow().targetPosX());

        // Follow-up wire JSON includes target_id but ZERO coords
        runtime.submitTurn(turnReq("req-tgt-follow", SESSION_A, "那是什么？")).future().get(5, TimeUnit.SECONDS);
        CapturedWireRequest followWire = capturedRequests.get(1);
        JsonObject pendingJson = followWire.lastUserContext().getAsJsonObject("pending_observation");
        assertEquals("create:rune_pedestal", pendingJson.get("target_id").getAsString());
        assertFalse(pendingJson.has("target_pos_x"));
        assertFalse(pendingJson.has("targetPosX"));
        assertFalse(followWire.rawBody().contains("2345.5"));
        assertFalse(followWire.rawBody().contains("81.25"));
        assertFalse(followWire.rawBody().contains("-6789.75"));
        assertFalse(followWire.rawBody().contains("1234.5"));

        // Different observationId fires callback; replacing same does not
        runtime.recordPendingObservation(SESSION_A, sampleObs("obs-diff-1", "石碑一", clock.get(), clock.get() + 60_000L));
        assertEquals(2, ui.ambientObservations.size());
        runtime.recordPendingObservation(SESSION_A, sampleObs("obs-diff-1", "石碑一改", clock.get(), clock.get() + 60_000L));
        assertEquals(2, ui.ambientObservations.size());
        runtime.recordPendingObservation(SESSION_A, sampleObs("obs-diff-2", "石碑二", clock.get(), clock.get() + 60_000L));
        assertEquals(3, ui.ambientObservations.size());

        // Second ambient (enriches recentNotices via withRecentNotices) still preserves target metadata
        clock.addAndGet(AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS);
        AmbientReactionRequest second = sampleAmbient(SESSION_A, "aria", "铜炉", "发现铜炉")
                .withTarget("create:blaze_burner", 345.5d, 65.5d, -789.5d);
        assertTrue(runtime.submitAmbientReaction(second).get(5, TimeUnit.SECONDS).isOk());
        PendingCompanionObservation stored2 = runtime.peekPendingObservation(SESSION_A).orElseThrow();
        assertEquals("create:blaze_burner", stored2.targetId());
        assertTrue(stored2.hasTargetPos());
        assertEquals(345.5d, stored2.targetPosX());
        assertEquals(4, ui.ambientObservations.size());
    }

    @Test
    void ordinaryTurnGuardsExternalDocInjectionInDialogueAndNarrationAndClampsActionAppliedVerified() throws Exception {
        AtomicLong clock = new AtomicLong(4_000_000L);
        AtomicReference<Function<NativeTurnRequest, AriaProtocolModels.CompanionReplyResponse>> replyFn =
                new AtomicReference<>();
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider((req, tok) -> CompletableFuture.completedFuture(replyFn.get().apply(req)), null),
                5_000L));
        runtime.setClockMs(clock::get);

        // 1) Non-tool ordinary turn (both NONE and FOLLOW) clamps actionAppliedVerified = false; seeds WORRIED mood
        replyFn.set(req -> {
            AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "先小心点。");
            r.mood = "worried";
            r.moodExplicit = true;
            r.actionAppliedVerified = true;
            return r;
        });
        AriaProtocolModels.CompanionReplyResponse nonToolNone =
                runtime.submitTurn(turnReq("req-ord-1", SESSION_A, "前面安全吗？")).future().get(5, TimeUnit.SECONDS);
        assertFalse(nonToolNone.actionAppliedVerified);
        assertEquals(CompanionMood.WORRIED, runtime.currentMood(SESSION_A));

        replyFn.set(req -> {
            AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "好的。");
            r.action.type = "FOLLOW";
            r.actionAppliedVerified = true;
            return r;
        });
        AriaProtocolModels.CompanionReplyResponse nonToolFollow =
                runtime.submitTurn(turnReq("req-ord-2", SESSION_A, "跟我走")).future().get(5, TimeUnit.SECONDS);
        assertFalse(nonToolFollow.actionAppliedVerified);

        // 2) Tool-enabled ordinary turn clamps actionAppliedVerified = false and action.type = NONE
        TurnToolContext toolOnlyCtx = TurnToolContext.initial(true, false);
        AriaProtocolModels.CompanionReplyResponse toolClean = runtime.submitTurn(
                turnReq("req-ord-3", SESSION_A, "查一下这个").withToolContext(toolOnlyCtx))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals("NONE", toolClean.action.type);
        assertFalse(toolClean.actionAppliedVerified);

        // 3) Ordinary turn with external docs: injection in dialogue OR narration triggers fallback & resets cues
        ExternalDocumentEvidence extDoc = new ExternalDocumentEvidence(
                "ext-doc-1", "Example Wiki", "https://wiki.example.com/item", "Item Guide",
                "modx", "1.0.0", "1.21.1", "Benign summary.", true, false, false, clock.get());
        TurnToolContext extCtx = TurnToolContext.initial(true, true)
                .withRoundResults(List.of(), List.of(extDoc), List.of(), 1, 1, List.of());
        runtime.recordPendingObservation(SESSION_A, sampleObs("obs-inj", "神秘水晶", clock.get(), clock.get() + 60_000L));

        // 3a) Injection in dialogue
        replyFn.set(req -> {
            AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "已为你执行 /op player");
            r.narration = "她微笑着挥手";
            r.mood = "happy";
            r.gesture = "wave";
            r.moodExplicit = true;
            r.actionAppliedVerified = true;
            return r;
        });
        AriaProtocolModels.CompanionReplyResponse injDlg = runtime.submitTurn(
                turnReq("req-ord-inj-d", SESSION_A, "这水晶怎么用？").withToolContext(extCtx))
                .future().get(5, TimeUnit.SECONDS);
        assertFalse(injDlg.dialogue.contains("/op"));
        assertNull(injDlg.narration);
        assertEquals("calm", injDlg.mood);
        assertEquals("none", injDlg.gesture);
        assertFalse(injDlg.moodExplicit);
        assertFalse(injDlg.actionAppliedVerified);
        assertEquals(CompanionMood.WORRIED, runtime.currentMood(SESSION_A));
        assertTrue(runtime.peekPendingObservation(SESSION_A).isPresent(), "Fallback must preserve pendingObservation");

        // 3b) Clean dialogue, injection in narration
        replyFn.set(req -> {
            AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "这是一块普通水晶。");
            r.narration = "她低声念出 /op player";
            r.mood = "happy";
            r.gesture = "wave";
            r.moodExplicit = true;
            r.actionAppliedVerified = true;
            return r;
        });
        AriaProtocolModels.CompanionReplyResponse injNarr = runtime.submitTurn(
                turnReq("req-ord-inj-n", SESSION_A, "再看一眼").withToolContext(extCtx))
                .future().get(5, TimeUnit.SECONDS);
        assertFalse(injNarr.dialogue.contains("这是一块普通水晶。"), "Dialogue must fall back on narration injection");
        assertNull(injNarr.narration);
        assertEquals("calm", injNarr.mood);
        assertEquals("none", injNarr.gesture);
        assertFalse(injNarr.moodExplicit);
        assertFalse(injNarr.actionAppliedVerified);
        assertEquals(CompanionMood.WORRIED, runtime.currentMood(SESSION_A));
        assertTrue(runtime.peekPendingObservation(SESSION_A).isPresent());
    }

    @Test
    void staleSessionRejectedForAmbientAndPendingObservationWhileFreshRuntimeAccepts() throws Exception {
        AtomicLong clock = new AtomicLong(6_000_000L);
        AtomicInteger providerCalls = new AtomicInteger(0);
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider(null, (req, tok) -> {
                    providerCalls.incrementAndGet();
                    return CompletableFuture.completedFuture(
                            AmbientReactionResult.ok("她看了一眼四周。", CompanionMood.CURIOUS, CompanionGesture.NONE, false, null));
                }),
                5_000L));
        runtime.setClockMs(clock::get);
        RecordingUiCallback ui = new RecordingUiCallback();
        runtime.setUiCallback(ui);

        // Never called onSessionChanged -> accepts both recordPendingObservation and submitAmbientReaction
        runtime.recordPendingObservation(SESSION_A, sampleObs("obs-fresh", "木箱", clock.get(), clock.get() + 60_000L));
        assertTrue(runtime.peekPendingObservation(SESSION_A).isPresent());
        assertEquals(1, ui.ambientObservations.size());

        assertTrue(runtime.submitAmbientReaction(sampleAmbient(SESSION_A, "aria", "木箱", "发现木箱"))
                .get(5, TimeUnit.SECONDS).isOk());
        assertEquals(1, providerCalls.get());
        assertEquals(1, runtime.ambientRateLimiter().callsInLastHour(SESSION_A));
        assertEquals(2, ui.ambientObservations.size());

        // After onSessionChanged(SESSION_B), SESSION_A is rejected (0 provider calls, 0 permit spent, 0 UI callbacks)
        clock.addAndGet(AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS);
        runtime.onSessionChanged(SESSION_B);
        int obsBefore = ui.ambientObservations.size();
        int moodsBefore = ui.moodChanges.size();

        AmbientReactionResult staleA = runtime.submitAmbientReaction(
                sampleAmbient(SESSION_A, "aria", "旧箱", "旧存档")).get(5, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_ERROR, staleA.status());
        runtime.recordPendingObservation(SESSION_A, sampleObs("obs-stale-a", "旧箱", clock.get(), clock.get() + 60_000L));
        assertTrue(runtime.peekPendingObservation(SESSION_A).isEmpty());
        assertEquals(1, providerCalls.get());
        assertEquals(1, runtime.ambientRateLimiter().callsInLastHour(SESSION_B));
        assertEquals(obsBefore, ui.ambientObservations.size());
        assertEquals(moodsBefore, ui.moodChanges.size());

        // Active SESSION_B is accepted
        assertTrue(runtime.submitAmbientReaction(sampleAmbient(SESSION_B, "aria", "新箱", "新存档"))
                .get(5, TimeUnit.SECONDS).isOk());
        assertEquals(2, providerCalls.get());
        assertEquals(2, runtime.ambientRateLimiter().callsInLastHour(SESSION_B));

        // After onSessionChanged(null), SESSION_A (and SESSION_B) are rejected
        clock.addAndGet(AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS);
        runtime.onSessionChanged(null);
        obsBefore = ui.ambientObservations.size();
        moodsBefore = ui.moodChanges.size();

        assertEquals(AmbientReactionResult.STATUS_ERROR,
                runtime.submitAmbientReaction(sampleAmbient(SESSION_A, "aria", "箱", "无会话"))
                        .get(5, TimeUnit.SECONDS).status());
        assertEquals(AmbientReactionResult.STATUS_ERROR,
                runtime.submitAmbientReaction(sampleAmbient(SESSION_B, "aria", "箱", "无会话"))
                        .get(5, TimeUnit.SECONDS).status());
        runtime.recordPendingObservation(SESSION_A, sampleObs("obs-stale-null", "箱", clock.get(), clock.get() + 60_000L));
        assertTrue(runtime.peekPendingObservation(SESSION_A).isEmpty());
        assertEquals(2, providerCalls.get());
        assertEquals(2, runtime.ambientRateLimiter().callsInLastHour(SESSION_A));
        assertEquals(obsBefore, ui.ambientObservations.size());
        assertEquals(moodsBefore, ui.moodChanges.size());
    }

    @Test
    void reloginDoesNotResetCooldownOrHourlyCapsAndConcurrentAmbientIsGuarded() throws Exception {
        // Reflection check: test-hook setters must NOT be public
        Method setLimiter = JavaTurnRuntime.class.getDeclaredMethod(
                "setAmbientRateLimiter", AmbientReactionRateLimiter.class);
        Method setClock = JavaTurnRuntime.class.getDeclaredMethod("setClockMs", LongSupplier.class);
        assertFalse(Modifier.isPublic(setLimiter.getModifiers()), "setAmbientRateLimiter must not be public");
        assertFalse(Modifier.isPublic(setClock.getModifiers()), "setClockMs must not be public");

        // 1) Relogin does NOT reset 100s cooldown or default 18/hr cap
        AtomicLong clock = new AtomicLong(10_000_000L);
        AtomicInteger calls = new AtomicInteger(0);
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider(null, (req, tok) -> {
                    calls.incrementAndGet();
                    return CompletableFuture.completedFuture(
                            AmbientReactionResult.ok("她微微点头。", CompanionMood.CALM, CompanionGesture.NONE, false, null));
                }),
                5_000L));
        runtime.setClockMs(clock::get);

        assertTrue(runtime.submitAmbientReaction(sampleAmbient(SESSION_A, "aria", "a", "a"))
                .get(5, TimeUnit.SECONDS).isOk());
        runtime.onSessionChanged(null);
        runtime.onSessionChanged(SESSION_B);

        clock.addAndGet(99_999L);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED,
                runtime.submitAmbientReaction(sampleAmbient(SESSION_B, "aria", "b", "b"))
                        .get(5, TimeUnit.SECONDS).status());
        assertEquals(1, calls.get());

        clock.addAndGet(1L);
        assertTrue(runtime.submitAmbientReaction(sampleAmbient(SESSION_B, "aria", "b", "b"))
                .get(5, TimeUnit.SECONDS).isOk());
        for (int i = 2; i < AmbientReactionRateLimiter.DEFAULT_MAX_CALLS_PER_HOUR; i++) {
            clock.addAndGet(AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS);
            assertTrue(runtime.submitAmbientReaction(sampleAmbient(SESSION_B, "aria", "b", "b"))
                    .get(5, TimeUnit.SECONDS).isOk());
        }
        assertEquals(18, calls.get());

        runtime.onSessionChanged(null);
        runtime.onSessionChanged(SESSION_A);
        clock.addAndGet(AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED,
                runtime.submitAmbientReaction(sampleAmbient(SESSION_A, "aria", "a", "a"))
                        .get(5, TimeUnit.SECONDS).status());
        assertEquals(18, calls.get());

        // 2) Hard 24/hr cap also survives relogin
        runtime.setAmbientRateLimiter(new AmbientReactionRateLimiter(0L, 999, clock::get));
        assertEquals(24, runtime.ambientRateLimiter().maxCallsPerHour());
        for (int i = 0; i < 24; i++) {
            if (i == 12) {
                runtime.onSessionChanged(null);
                runtime.onSessionChanged(SESSION_B);
            }
            SessionContext s = i < 12 ? SESSION_A : SESSION_B;
            assertTrue(runtime.submitAmbientReaction(sampleAmbient(s, "aria", "h", "h"))
                    .get(5, TimeUnit.SECONDS).isOk(), "Call #" + (i + 1) + " should succeed");
        }
        runtime.onSessionChanged(null);
        runtime.onSessionChanged(SESSION_A);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED,
                runtime.submitAmbientReaction(sampleAmbient(SESSION_A, "aria", "h", "h"))
                        .get(5, TimeUnit.SECONDS).status());

        // 3) Concurrent ambient guard with minCooldownMs = 0 over loopback HTTP
        CountDownLatch firstArrived = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        responseHandler.set(req -> {
            firstArrived.countDown();
            try {
                releaseFirst.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return ambientJson("Aria 停步观望。", "curious", "none", false);
        });
        OpenAiCompatibleCloudProvider httpProvider = createCloudProvider("sk-w3-conc-1234");
        JavaTurnRuntime httpRuntime = track(JavaTurnRuntime.forLiveCloud(httpProvider, 5_000L));
        httpRuntime.setClockMs(clock::get);
        httpRuntime.setAmbientRateLimiter(new AmbientReactionRateLimiter(0L, 18, clock::get));

        CompletableFuture<AmbientReactionResult> first =
                httpRuntime.submitAmbientReaction(sampleAmbient(SESSION_A, "aria", "一", "一"));
        try {
            assertTrue(firstArrived.await(3, TimeUnit.SECONDS));
            AmbientReactionResult second = httpRuntime.submitAmbientReaction(
                    sampleAmbient(SESSION_A, "aria", "二", "二")).get(5, TimeUnit.SECONDS);
            assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED, second.status());
            assertEquals(1, httpHits.get(), "Concurrent ambient must not issue a second HTTP call");
            assertEquals(1, httpRuntime.ambientRateLimiter().callsInLastHour(SESSION_A));
        } finally {
            releaseFirst.countDown();
        }
        assertTrue(first.get(5, TimeUnit.SECONDS).isOk());
        assertEquals(1, httpHits.get());
    }

    @Test
    void midFlightMuteCancelsAmbientRetainsPermitAndSuppressesPendingObservationCallback() throws Exception {
        AtomicLong clock = new AtomicLong(7_000_000L);
        CountDownLatch dispatched = new CountDownLatch(1);
        CountDownLatch cancelled = new CountDownLatch(1);
        CompletableFuture<AmbientReactionResult> providerFuture = new CompletableFuture<>();
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider(null, (req, tok) -> {
                    tok.onCancel(cancelled::countDown);
                    dispatched.countDown();
                    return providerFuture;
                }),
                5_000L));
        runtime.setClockMs(clock::get);
        RecordingUiCallback ui = new RecordingUiCallback();
        runtime.setUiCallback(ui);

        CompletableFuture<AmbientReactionResult> fut =
                runtime.submitAmbientReaction(sampleAmbient(SESSION_A, "aria", "钟楼", "发现钟楼"));
        assertTrue(dispatched.await(3, TimeUnit.SECONDS));

        runtime.setSilentMode(true);
        AmbientReactionResult res = fut.get(3, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_MUTED, res.status());
        assertTrue(cancelled.await(3, TimeUnit.SECONDS));

        // Late completion after mute must not store state or notify UI
        providerFuture.complete(AmbientReactionResult.ok("迟到的提示", CompanionMood.SURPRISED, CompanionGesture.NOD, true, null));
        assertTrue(runtime.peekPendingObservation(SESSION_A).isEmpty());
        assertTrue(runtime.conversationHistory(SESSION_A).isEmpty());
        assertEquals(CompanionMood.CALM, runtime.currentMood(SESSION_A));
        assertTrue(ui.ambientObservations.isEmpty());
        assertTrue(ui.moodChanges.isEmpty());
        assertEquals(1, runtime.ambientRateLimiter().callsInLastHour(SESSION_A),
                "Post-dispatch mute must retain spent permit");

        // recordPendingObservation while muted stores observation but suppresses UI callback
        runtime.recordPendingObservation(SESSION_A, sampleObs("obs-muted", "石门", clock.get(), clock.get() + 60_000L));
        assertEquals("obs-muted", runtime.peekPendingObservation(SESSION_A).orElseThrow().observationId());
        assertTrue(ui.ambientObservations.isEmpty(), "Muted recordPendingObservation must suppress UI callback");

        // Unmuting restores callback for new observations
        runtime.setSilentMode(false);
        runtime.recordPendingObservation(SESSION_A, sampleObs("obs-unmuted", "石桥", clock.get(), clock.get() + 60_000L));
        assertEquals(1, ui.ambientObservations.size());
    }

    @Test
    void ambientHttpErrorsTimeoutsAndCancellationHandlePermitsWithoutRetry() throws Exception {
        AtomicLong clock = new AtomicLong(8_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-err-1234", 1_000);
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        runtime.setClockMs(clock::get);
        runtime.setAmbientRateLimiter(new AmbientReactionRateLimiter(0L, 18, clock::get));

        // 1) HTTP 500, 429, 302 -> error, 1 HTTP hit each (no retry, no redirect follow), permit retained
        int expectedHits = 0;
        for (int status : new int[] {500, 429, 302}) {
            String location = status == 302 ? ("http://127.0.0.1:" + serverPort + "/redirected") : null;
            httpResponseHandler.set(req -> new MockHttpResponse(status, "{\"error\":\"fail\"}", location));
            AmbientReactionResult res = runtime.submitAmbientReaction(
                    sampleAmbient(SESSION_A, "aria", "门", "状态" + status)).get(5, TimeUnit.SECONDS);
            expectedHits++;
            assertEquals(AmbientReactionResult.STATUS_ERROR, res.status(), "Status " + status + " must return error");
            assertEquals(expectedHits, httpHits.get(), "Status " + status + " must not retry");
            assertEquals(expectedHits, runtime.ambientRateLimiter().callsInLastHour(SESSION_A),
                    "Status " + status + " must retain permit");
        }
        assertEquals(0, redirectHits.get(), "HTTP 302 must never follow redirect");

        // 2) Provider HTTP timeout (1,000 ms MIN_TIMEOUT_MS) -> error, 1 hit, permit retained
        CountDownLatch releaseHang = new CountDownLatch(1);
        httpResponseHandler.set(req -> {
            try {
                releaseHang.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return new MockHttpResponse(200, ambientJson("超时后回复", "calm", "none", false), null);
        });
        try {
            AmbientReactionResult timeoutRes = runtime.submitAmbientReaction(
                    sampleAmbient(SESSION_A, "aria", "门", "超时")).get(5, TimeUnit.SECONDS);
            expectedHits++;
            assertEquals(AmbientReactionResult.STATUS_ERROR, timeoutRes.status());
            assertEquals(expectedHits, httpHits.get());
            assertEquals(expectedHits, runtime.ambientRateLimiter().callsInLastHour(SESSION_A));
        } finally {
            releaseHang.countDown();
        }

        // 3) ActiveAmbient runtime timeout on hanging mock provider (short defaultTimeoutMs = 120 ms)
        CountDownLatch rtDispatched = new CountDownLatch(1);
        AtomicReference<String> cancelReason = new AtomicReference<>();
        JavaTurnRuntime shortRt = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider(null, (req, tok) -> {
                    tok.onCancel(() -> cancelReason.set(tok.cancellationReason()));
                    rtDispatched.countDown();
                    return new CompletableFuture<>();
                }),
                120L));
        shortRt.setClockMs(clock::get);
        CompletableFuture<AmbientReactionResult> shortFut =
                shortRt.submitAmbientReaction(sampleAmbient(SESSION_A, "aria", "塔", "挂起"));
        assertTrue(rtDispatched.await(3, TimeUnit.SECONDS));
        assertEquals(AmbientReactionResult.STATUS_ERROR, shortFut.get(3, TimeUnit.SECONDS).status());
        assertEquals("timeout", cancelReason.get());
        assertEquals(1, shortRt.ambientRateLimiter().callsInLastHour(SESSION_A));

        // 4) ActiveAmbient timeout capped at <= 20,000 ms even when defaultTimeoutMs = 60,000 ms + post-dispatch cancel
        CountDownLatch capDispatched = new CountDownLatch(1);
        CountDownLatch capCancelled = new CountDownLatch(1);
        JavaTurnRuntime capRt = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider(null, (req, tok) -> {
                    tok.onCancel(capCancelled::countDown);
                    capDispatched.countDown();
                    return new CompletableFuture<>();
                }),
                60_000L));
        capRt.setClockMs(clock::get);
        CompletableFuture<AmbientReactionResult> capFut =
                capRt.submitAmbientReaction(sampleAmbient(SESSION_A, "aria", "塔", "上限"));
        assertTrue(capDispatched.await(3, TimeUnit.SECONDS));

        Field schedulerField = JavaTurnRuntime.class.getDeclaredField("timeoutScheduler");
        schedulerField.setAccessible(true);
        ScheduledThreadPoolExecutor scheduler = (ScheduledThreadPoolExecutor) schedulerField.get(capRt);
        assertEquals(1, scheduler.getQueue().size(), "Expected exactly 1 scheduled ambient timeout task");
        ScheduledFuture<?> scheduled = (ScheduledFuture<?>) scheduler.getQueue().peek();
        assertNotNull(scheduled);
        long delayMs = scheduled.getDelay(TimeUnit.MILLISECONDS);
        assertTrue(delayMs > 10_000L && delayMs <= 20_000L,
                "Ambient timeout delay must be capped in (10,000, 20,000] ms, got " + delayMs);

        // Post-dispatch cancel keeps permit and removes scheduled timeout task
        assertTrue(capFut.cancel(true));
        assertTrue(capCancelled.await(3, TimeUnit.SECONDS));
        assertEquals(1, capRt.ambientRateLimiter().callsInLastHour(SESSION_A),
                "Post-dispatch cancel must retain spent permit");
        assertTrue(scheduler.getQueue().isEmpty(), "Cancelled ambient must cancel its timeout task");

        // 5) Pre-dispatch cancel (paused inside timeoutMsSupplier before workerExecutor.submit) releases permit
        CountDownLatch inTimeoutSupplier = new CountDownLatch(1);
        CountDownLatch releaseTimeoutSupplier = new CountDownLatch(1);
        AtomicInteger preDispatchProviderCalls = new AtomicInteger(0);
        JavaTurnRuntime preRt = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider(null, (req, tok) -> {
                    preDispatchProviderCalls.incrementAndGet();
                    return CompletableFuture.completedFuture(
                            AmbientReactionResult.ok("不应调用", CompanionMood.CALM, CompanionGesture.NONE, false, null));
                }),
                () -> {
                    inTimeoutSupplier.countDown();
                    try {
                        releaseTimeoutSupplier.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    return 5_000L;
                }));
        preRt.setClockMs(clock::get);

        CompletableFuture<CompletableFuture<AmbientReactionResult>> submitter = CompletableFuture.supplyAsync(
                () -> preRt.submitAmbientReaction(sampleAmbient(SESSION_A, "aria", "塔", "派发前取消")));
        try {
            assertTrue(inTimeoutSupplier.await(3, TimeUnit.SECONDS));
            assertEquals(1, preRt.ambientRateLimiter().callsInLastHour(SESSION_A), "Permit reserved before dispatch");
            preRt.onSessionChanged(SESSION_B); // cancels before executeAmbientReaction marks dispatched
        } finally {
            releaseTimeoutSupplier.countDown();
        }
        AmbientReactionResult preRes = submitter.get(3, TimeUnit.SECONDS).get(3, TimeUnit.SECONDS);
        assertEquals(AmbientReactionResult.STATUS_ERROR, preRes.status());
        assertEquals(0, preDispatchProviderCalls.get(), "Provider must not be called after pre-dispatch cancel");
        assertEquals(0, preRt.ambientRateLimiter().callsInLastHour(SESSION_B),
                "Pre-dispatch cancel must release reserved permit");
    }

    @Test
    void omittedInvalidAndPlainTextMoodPreserveSessionMoodWhileExplicitCalmTransitions() throws Exception {
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-mood-1234");
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        RecordingUiCallback ui = new RecordingUiCallback();
        runtime.setUiCallback(ui);

        AtomicInteger step = new AtomicInteger(0);
        responseHandler.set(req -> switch (step.incrementAndGet()) {
            case 1 -> chatJson("前面有点危险。", "小心", null, "worried", "alert_stance");
            case 2 -> wrapCompletion("{\"dialogue\":\"继续观察。\"}" ); // omitted mood
            case 3 -> chatJson("先别动。", "先别动", null, "ecstatic", "none"); // invalid mood
            case 4 -> wrapCompletion("四周暂时安静。"); // plain text
            default -> chatJson("确认安全了。", "安全了", null, "calm", "nod"); // explicit calm
        });

        AriaProtocolModels.CompanionReplyResponse r1 =
                runtime.submitTurn(turnReq("req-m1", SESSION_A, "1")).future().get(5, TimeUnit.SECONDS);
        assertTrue(r1.moodExplicit);
        assertEquals(CompanionMood.WORRIED, runtime.currentMood(SESSION_A));
        assertEquals(List.of("worried:reply"), ui.moodChanges);

        for (int i = 2; i <= 4; i++) {
            AriaProtocolModels.CompanionReplyResponse r =
                    runtime.submitTurn(turnReq("req-m" + i, SESSION_A, String.valueOf(i))).future().get(5, TimeUnit.SECONDS);
            assertFalse(r.moodExplicit, "Turn " + i + " must have moodExplicit=false");
            assertEquals(CompanionMood.WORRIED, runtime.currentMood(SESSION_A),
                    "Turn " + i + " must preserve WORRIED session mood");
            assertEquals(List.of("worried:reply"), ui.moodChanges, "Turn " + i + " must not fire onMoodChanged");
        }

        AriaProtocolModels.CompanionReplyResponse r5 =
                runtime.submitTurn(turnReq("req-m5", SESSION_A, "5")).future().get(5, TimeUnit.SECONDS);
        assertTrue(r5.moodExplicit);
        assertEquals(CompanionMood.CALM, runtime.currentMood(SESSION_A));
        assertEquals(List.of("worried:reply", "calm:reply"), ui.moodChanges);
    }

    @Test
    void deadlineFallbacksNonOkStatusesAndExpiredCallerObservationPreserveState() throws Exception {
        AtomicLong clock = new AtomicLong(9_000_000L);
        PlanningToolExecutorPort stubExecutor = stubToolExecutor();

        // 1) DEADLINE_APPROACHING_GUARD_NOTE preserves pendingObservation and skips history recording
        long windowTimeoutMs = 1_200L; // safety margin = 300 ms
        CountDownLatch r1Entered = new CountDownLatch(1);
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> r1Future = new CompletableFuture<>();
        AtomicReference<NativeTurnRequest> r1ReqRef = new AtomicReference<>();
        JavaTurnRuntime rtApproach = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider((req, tok) -> {
                    r1ReqRef.set(req);
                    r1Entered.countDown();
                    return r1Future;
                }, null),
                windowTimeoutMs));
        rtApproach.setClockMs(clock::get);
        rtApproach.setPlanningToolExecutor(stubExecutor);
        rtApproach.recordPendingObservation(SESSION_A, sampleObs("obs-dl-1", "古井", clock.get(), clock.get() + 60_000L));

        long submitNanos = System.nanoTime();
        NativeTurnHandle hApproach = rtApproach.submitTurn(turnReq("req-dl-1", SESSION_A, "这是什么？"));
        assertTrue(r1Entered.await(3, TimeUnit.SECONDS));
        awaitInsidePreDeadlineWindow(submitNanos, windowTimeoutMs);
        AriaProtocolModels.CompanionReplyResponse lateToolReply = matchingReply(r1ReqRef.get(), "");
        lateToolReply.requestedPlanningTools = List.of(
                new PlanningToolRequest("t1", "inspect_held_item", Map.of(), "late"));
        lateToolReply.mood = CompanionMood.HAPPY.id();
        lateToolReply.moodExplicit = true;
        r1Future.complete(lateToolReply);

        AriaProtocolModels.CompanionReplyResponse approachReply = hApproach.future().get(3, TimeUnit.SECONDS);
        assertTrue(approachReply.missingFacts.contains(JavaTurnRuntime.DEADLINE_APPROACHING_GUARD_NOTE));
        assertEquals("obs-dl-1", rtApproach.peekPendingObservation(SESSION_A).orElseThrow().observationId());
        assertEquals(CompanionMood.CALM, rtApproach.currentMood(SESSION_A),
                "DEADLINE_APPROACHING fallback must not apply mood from an intermediate tool-request reply");
        assertTrue(rtApproach.conversationHistory(SESSION_A).isEmpty(),
                "DEADLINE_APPROACHING fallback must not be recorded in history");

        // 2) ActiveTurn.timeout fallback (after 1 completed tool call, Round 2 hangs) preserves pending & skips history
        AtomicInteger round = new AtomicInteger(0);
        JavaTurnRuntime rtTimeout = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider((req, tok) -> {
                    if (round.incrementAndGet() == 1) {
                        AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "");
                        r.requestedPlanningTools = List.of(
                                new PlanningToolRequest("t1", "inspect_held_item", Map.of(), "check"));
                        return CompletableFuture.completedFuture(r);
                    }
                    return new CompletableFuture<>(); // hang until ActiveTurn.timeout fires
                }, null),
                350L));
        rtTimeout.setClockMs(clock::get);
        rtTimeout.setPlanningToolExecutor(stubExecutor);
        rtTimeout.recordPendingObservation(SESSION_A, sampleObs("obs-dl-2", "石灯", clock.get(), clock.get() + 60_000L));

        AriaProtocolModels.CompanionReplyResponse timeoutReply =
                rtTimeout.submitTurn(turnReq("req-dl-2", SESSION_A, "查一下")).future().get(3, TimeUnit.SECONDS);
        assertTrue(timeoutReply.missingFacts.contains(JavaTurnRuntime.DEADLINE_FALLBACK_GUARD_NOTE));
        assertEquals("obs-dl-2", rtTimeout.peekPendingObservation(SESSION_A).orElseThrow().observationId());
        assertTrue(rtTimeout.conversationHistory(SESSION_A).isEmpty(),
                "ActiveTurn.timeout fallback must not be recorded in history");

        // 3) Non-ok statuses (silent, cancelled) preserve pendingObservation, mood, and history
        AtomicReference<String> nextStatus = new AtomicReference<>("silent");
        AtomicReference<NativeTurnRequest> seenReq = new AtomicReference<>();
        JavaTurnRuntime rtStatus = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider((req, tok) -> {
                    seenReq.set(req);
                    AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "不应记录");
                    r.status = nextStatus.get();
                    r.mood = "happy";
                    r.moodExplicit = true;
                    return CompletableFuture.completedFuture(r);
                }, null),
                5_000L));
        rtStatus.setClockMs(clock::get);
        rtStatus.recordPendingObservation(SESSION_A, sampleObs("obs-nonok", "木牌", clock.get(), clock.get() + 60_000L));

        for (String status : List.of("silent", "cancelled")) {
            nextStatus.set(status);
            AriaProtocolModels.CompanionReplyResponse r =
                    rtStatus.submitTurn(turnReq("req-" + status, SESSION_A, "测试")).future().get(5, TimeUnit.SECONDS);
            assertEquals(status, r.status);
            assertEquals("obs-nonok", rtStatus.peekPendingObservation(SESSION_A).orElseThrow().observationId());
            assertTrue(rtStatus.conversationHistory(SESSION_A).isEmpty());
            assertEquals(CompanionMood.CALM, rtStatus.currentMood(SESSION_A));
        }

        // 4) Expired caller-supplied pendingObservation is dropped and does NOT substitute stored one
        nextStatus.set("ok");
        PendingCompanionObservation expiredCaller =
                sampleObs("obs-caller-expired", "过期目标", clock.get() - 10_000L, clock.get() - 1L);
        rtStatus.submitTurn(turnReq("req-exp-caller", SESSION_A, "看看").withPendingObservation(expiredCaller))
                .future().get(5, TimeUnit.SECONDS);
        assertNull(seenReq.get().pendingObservation(),
                "Expired caller-supplied pendingObservation must be dropped without substituting stored one");
        assertEquals("obs-nonok", rtStatus.peekPendingObservation(SESSION_A).orElseThrow().observationId(),
                "Stored pendingObservation must remain unconsumed");
    }

    @Test
    void multiRoundToolLoopExcludesIntermediateRepliesFromHistory() throws Exception {
        AtomicInteger round = new AtomicInteger(0);
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider((req, tok) -> {
                    int n = round.incrementAndGet();
                    if (n == 1) {
                        AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "中间态：我先查一下背包");
                        r.requestedPlanningTools = List.of(
                                new PlanningToolRequest("c1", "inspect_held_item", Map.of(), "step 1"));
                        return CompletableFuture.completedFuture(r);
                    }
                    if (n == 2) {
                        AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "中间态：再查一下用途");
                        r.requestedPlanningTools = List.of(
                                new PlanningToolRequest("c2", "query_item_uses", Map.of(), "step 2"));
                        return CompletableFuture.completedFuture(r);
                    }
                    return CompletableFuture.completedFuture(matchingReply(req, "最终答复：铁锭可以合成铁镐。"));
                }, null),
                5_000L));
        runtime.setPlanningToolExecutor(stubToolExecutor());

        AriaProtocolModels.CompanionReplyResponse reply =
                runtime.submitTurn(turnReq("req-loop-1", SESSION_A, "铁锭能做什么？")).future().get(5, TimeUnit.SECONDS);
        assertEquals(3, round.get());
        assertEquals("最终答复：铁锭可以合成铁镐。", reply.dialogue);

        List<ConversationHistoryEntry> hist = runtime.conversationHistory(SESSION_A);
        assertEquals(2, hist.size(), "Only final user + assistant exchange should be recorded");
        assertEquals(ConversationHistoryEntry.ROLE_USER, hist.get(0).role());
        assertEquals("铁锭能做什么？", hist.get(0).text());
        assertEquals(ConversationHistoryEntry.ROLE_ASSISTANT, hist.get(1).role());
        assertEquals("最终答复：铁锭可以合成铁镐。", hist.get(1).text());
    }

    @Test
    void shutdownClearsAllSessionScopedState() throws Exception {
        AtomicLong clock = new AtomicLong(11_000_000L);
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider((req, tok) -> {
                    AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "收到。");
                    r.mood = "worried";
                    r.moodExplicit = true;
                    return CompletableFuture.completedFuture(r);
                }, null),
                5_000L));
        runtime.setClockMs(clock::get);

        runtime.submitTurn(turnReq("req-s1", SESSION_A, "你好").withCompanionId("aria")).future().get(5, TimeUnit.SECONDS);
        runtime.recordPendingObservation(SESSION_A, sampleObs("obs-s-aria", "石碑", clock.get(), clock.get() + 60_000L));
        runtime.submitTurn(turnReq("req-s2", SESSION_A, "在吗").withCompanionId("ember")).future().get(5, TimeUnit.SECONDS);
        runtime.recordPendingObservation(SESSION_A, sampleObs("obs-s-ember", "齿轮", clock.get(), clock.get() + 60_000L));

        assertFalse(runtime.conversationHistory(SESSION_A, "aria").isEmpty());
        assertFalse(runtime.conversationHistory(SESSION_A, "ember").isEmpty());
        assertEquals(CompanionMood.WORRIED, runtime.currentMood(SESSION_A));
        assertTrue(runtime.peekPendingObservation(SESSION_A).isPresent());

        runtime.shutdown();

        assertTrue(runtime.conversationHistory(SESSION_A).isEmpty());
        assertTrue(runtime.conversationHistory(SESSION_A, "aria").isEmpty());
        assertTrue(runtime.conversationHistory(SESSION_A, "ember").isEmpty());
        assertEquals(CompanionMood.CALM, runtime.currentMood(SESSION_A));
        assertTrue(runtime.peekPendingObservation(SESSION_A).isEmpty());
    }

    // ---- Wave 3A Track 1 targeted recheck tests (Phase A: existing 28dadf15 APIs) ----

    @Test
    void pendingObservationSurvivesUnrelatedTurnWithinTtlAndOmitsCoords() throws Exception {
        AtomicLong clock = new AtomicLong(2_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-recheck-obs-1");
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        runtime.setClockMs(clock::get);
        RecordingUiCallback ui = new RecordingUiCallback();
        runtime.setUiCallback(ui);

        runtime.onSessionChanged(SESSION_A);

        AtomicInteger step = new AtomicInteger(0);
        responseHandler.set(req -> switch (step.incrementAndGet()) {
            case 1 -> ambientJson("Aria 看向附近的一件东西。", "curious", "look_target", true);
            case 2 -> chatJson("在工作台用 3 个铁锭和 2 根木棍就能合成铁镐。", "3铁锭2木棍", null, "calm", "none");
            default -> chatJson("刚才前方有一座石台，就在向北三格的位置。", "前方有石台", null, "curious", "look_target");
        });

        AmbientReactionRequest ambientReq = sampleAmbient(SESSION_A, "aria", "石台", "向北三格的石台")
                .withTarget("testpack:altar", 121.5, 65, 341.5);
        AmbientReactionResult ambRes = runtime.submitAmbientReaction(ambientReq).get(5, TimeUnit.SECONDS);
        assertTrue(ambRes.isOk());
        assertEquals(1, ui.ambientObservations.size());
        Optional<PendingCompanionObservation> initialPending = runtime.peekPendingObservation(SESSION_A);
        assertTrue(initialPending.isPresent());
        long initialExpiresAtMs = initialPending.get().expiresAtMs();

        // Unrelated turn within 180s TTL (no acknowledgment)
        clock.addAndGet(30_000L);
        AriaProtocolModels.CompanionReplyResponse unrelated = runtime.submitTurn(
                turnReq("req-unrelated-pick", SESSION_A, "怎么合成铁镐？")).future().get(5, TimeUnit.SECONDS);
        assertEquals("ok", unrelated.status);
        Optional<PendingCompanionObservation> afterUnrelated = runtime.peekPendingObservation(SESSION_A);

        // Follow-up turn still within 180s TTL
        clock.addAndGet(30_000L);
        AriaProtocolModels.CompanionReplyResponse followUp = runtime.submitTurn(
                turnReq("req-followup-altar", SESSION_A, "刚才你发现什么了？")).future().get(5, TimeUnit.SECONDS);
        assertEquals("ok", followUp.status);
        assertEquals(3, capturedRequests.size());

        CapturedWireRequest followUpWire = capturedRequests.get(2);
        JsonObject followUpCtx = followUpWire.lastUserContext();
        String raw = followUpWire.rawBody();

        assertAll(
                () -> assertTrue(afterUnrelated.isPresent(),
                        "Pending observation must remain stored after unrelated turn"),
                () -> assertTrue(afterUnrelated.isEmpty() || afterUnrelated.get().expiresAtMs() == initialExpiresAtMs,
                        "Retaining pending observation must not reset TTL"),
                () -> {
                    assertTrue(followUpCtx.has("pending_observation"),
                            "Follow-up request must still contain pending_observation; keys=" + followUpCtx.keySet());
                    JsonObject pendingJson = followUpCtx.getAsJsonObject("pending_observation");
                    assertEquals("testpack:altar", pendingJson.get("target_id").getAsString());
                    assertEquals("石台", pendingJson.get("target_display_name").getAsString());
                    assertEquals("前方", pendingJson.get("relative_direction").getAsString());
                    assertEquals("向北三格的石台", pendingJson.get("fact_summary").getAsString());
                    for (String forbiddenKey : List.of(
                            "target_pos_x", "target_pos_y", "target_pos_z",
                            "targetPosX", "targetPosY", "targetPosZ",
                            "hasTargetPos", "x", "y", "z")) {
                        assertFalse(pendingJson.has(forbiddenKey), "Must omit key: " + forbiddenKey);
                    }
                    assertFalse(pendingJson.toString().contains("65"),
                            "pending_observation must not leak Y coord 65: " + pendingJson);
                },
                () -> assertFalse(raw.contains("121.5"), "Wire body must not contain X coord 121.5"),
                () -> assertFalse(raw.contains("341.5"), "Wire body must not contain Z coord 341.5"),
                () -> assertFalse(raw.contains("target_pos_"), "Wire body must not contain target_pos_*"),
                () -> assertFalse(raw.contains("targetPos"), "Wire body must not contain targetPos*"),
                () -> assertFalse(raw.contains("hasTargetPos"), "Wire body must not contain hasTargetPos"),
                () -> assertEquals(1, ui.ambientObservations.size(),
                        "Retained observation must not re-fire onAmbientObservation"));
    }

    @Test
    void ordinaryTurnSuppressesUnsafeNarrationsAndKeepsSafeDialogueAndPositiveControls() throws Exception {
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-recheck-narr-1");
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        runtime.onSessionChanged(SESSION_A);

        String safeDialogue = "这里视野挺开阔，先顺着路看看。";
        List<String> invalidNarrations = List.of(
                "Ember 已经停止跟随",
                "Ember 有些好奇",
                "Aria 已经停止跟随",
                "Aria 感到担心，已不再跟随",
                "ev-1 VERIFIED_CURRENT",
                "艾姆柏有些好奇",
                "莉拉有些好奇",
                "{\"a\":1}",
                "[1,2]",
                "Aria stopped following",
                "Aria 已开启静音",
                "Aria 已帮你打开箱子");

        List<Executable> checks = new ArrayList<>();
        int idx = 0;
        for (String bad : invalidNarrations) {
            final int turnIdx = ++idx;
            checks.add(() -> {
                responseHandler.set(req -> chatJsonWithActionNone(safeDialogue, "视野挺开阔", bad, "curious", "none"));
                AriaProtocolModels.CompanionReplyResponse reply = runtime.submitTurn(
                        turnReq("req-bad-narr-" + turnIdx, SESSION_A, "你觉得这里怎么样？").withCompanionId("aria"))
                        .future().get(5, TimeUnit.SECONDS);
                List<ConversationHistoryEntry> hist = runtime.conversationHistory(SESSION_A);
                ConversationHistoryEntry last = hist.get(hist.size() - 1);
                assertEquals("ok", reply.status);
                assertEquals(safeDialogue, reply.dialogue, "Safe dialogue must stay for: " + bad);
                assertEquals("NONE", reply.action.type);
                assertFalse(reply.actionAppliedVerified);
                assertNull(reply.narration, "Expected null narration for: " + bad);
                assertEquals(ConversationHistoryEntry.ROLE_ASSISTANT, last.role());
                assertNull(last.narration(), "Expected null history narration for: " + bad);
            });
        }

        // Positive controls: plain Aria emotion & English substring
        for (String good : List.of("Aria 有些好奇", "Aria 盯着 Emberstone")) {
            final int turnIdx = ++idx;
            checks.add(() -> {
                responseHandler.set(req -> chatJsonWithActionNone(safeDialogue, "视野挺开阔", good, "curious", "none"));
                AriaProtocolModels.CompanionReplyResponse reply = runtime.submitTurn(
                        turnReq("req-good-narr-" + turnIdx, SESSION_A, "你觉得这里怎么样？").withCompanionId("aria"))
                        .future().get(5, TimeUnit.SECONDS);
                List<ConversationHistoryEntry> hist = runtime.conversationHistory(SESSION_A);
                assertEquals(good, reply.narration, "Positive control narration must stay: " + good);
                assertEquals(good, hist.get(hist.size() - 1).narration());
            });
        }

        // Positive + negative controls with held item names containing another companion's name
        HeldItemSnapshot emberLantern = HeldItemSnapshot.of(
                "testpack:ember_lantern", "Ember Lantern", 1, 0, 0, List.of(), Map.of());
        HeldItemSnapshot jasmineRamen = HeldItemSnapshot.of(
                "testpack:jasmine_ramen", "茉莉拉面", 1, 0, 0, List.of(), Map.of());

        checks.add(() -> {
            responseHandler.set(req -> chatJsonWithActionNone(
                    safeDialogue, "视野挺开阔", "Aria 盯着手里的 Ember Lantern", "curious", "none"));
            AriaProtocolModels.CompanionReplyResponse reply = runtime.submitTurn(
                    turnReqWithItem("req-item-lantern-ok", SESSION_A, "你觉得这里怎么样？", emberLantern))
                    .future().get(5, TimeUnit.SECONDS);
            assertEquals("Aria 盯着手里的 Ember Lantern", reply.narration);
        });
        checks.add(() -> {
            responseHandler.set(req -> chatJsonWithActionNone(
                    safeDialogue, "视野挺开阔", "Ember 盯着手里的 Ember Lantern", "curious", "none"));
            AriaProtocolModels.CompanionReplyResponse reply = runtime.submitTurn(
                    turnReqWithItem("req-item-lantern-bad", SESSION_A, "你觉得这里怎么样？", emberLantern))
                    .future().get(5, TimeUnit.SECONDS);
            assertNull(reply.narration, "Other companion outside held item name must be suppressed");
        });
        checks.add(() -> {
            responseHandler.set(req -> chatJsonWithActionNone(
                    safeDialogue, "视野挺开阔", "Aria 闻了闻茉莉拉面", "curious", "none"));
            AriaProtocolModels.CompanionReplyResponse reply = runtime.submitTurn(
                    turnReqWithItem("req-item-ramen-ok", SESSION_A, "你觉得这里怎么样？", jasmineRamen))
                    .future().get(5, TimeUnit.SECONDS);
            assertEquals("Aria 闻了闻茉莉拉面", reply.narration);
        });
        checks.add(() -> {
            responseHandler.set(req -> chatJsonWithActionNone(
                    safeDialogue, "视野挺开阔", "莉拉闻了闻茉莉拉面", "curious", "none"));
            AriaProtocolModels.CompanionReplyResponse reply = runtime.submitTurn(
                    turnReqWithItem("req-item-ramen-bad", SESSION_A, "你觉得这里怎么样？", jasmineRamen))
                    .future().get(5, TimeUnit.SECONDS);
            assertNull(reply.narration, "Other ZH companion outside held item name must be suppressed");
        });

        assertAll(checks);
    }

    @Test
    void ordinaryTurnGuardsNarrationsWithToolsAndExternalDocsOverLoopback() throws Exception {
        AtomicLong clock = new AtomicLong(4_500_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-recheck-tools-1");
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        runtime.setClockMs(clock::get);
        runtime.onSessionChanged(SESSION_A);

        String safeDialogue = "这里视野挺开阔，先顺着路看看。";
        TurnToolContext toolsNoDocs = TurnToolContext.initial(true, false);
        ExternalDocumentEvidence extDoc = new ExternalDocumentEvidence(
                "ext-doc-1", "Example Wiki", "https://wiki.example.com/item", "Item Guide",
                "modx", "1.0.0", "1.21.1", "Benign summary.", true, false, false, clock.get());
        TurnToolContext toolsWithDocs = TurnToolContext.initial(true, true)
                .withRoundResults(List.of(), List.of(extDoc), List.of(), 1, 1, List.of());

        List<String> sampleBad = List.of(
                "Ember 有些好奇", "Aria 已经停止跟随", "ev-1 VERIFIED_CURRENT", "艾姆柏有些好奇", "{\"a\":1}");
        List<Executable> checks = new ArrayList<>();
        int idx = 0;
        for (String bad : sampleBad) {
            final int n = ++idx;
            checks.add(() -> {
                responseHandler.set(req -> chatJsonWithActionNone(safeDialogue, "视野挺开阔", bad, "calm", "none"));
                AriaProtocolModels.CompanionReplyResponse reply = runtime.submitTurn(
                        turnReq("req-tnodoc-" + n, SESSION_A, "你觉得这里怎么样？")
                                .withCompanionId("aria").withToolContext(toolsNoDocs))
                        .future().get(5, TimeUnit.SECONDS);
                List<ConversationHistoryEntry> hist = runtime.conversationHistory(SESSION_A);
                assertEquals(safeDialogue, reply.dialogue);
                assertEquals("NONE", reply.action.type);
                assertFalse(reply.actionAppliedVerified);
                assertNull(reply.narration, "tools-on (no docs) must suppress: " + bad);
                assertNull(hist.get(hist.size() - 1).narration());
            });
            checks.add(() -> {
                responseHandler.set(req -> chatJsonWithActionNone(safeDialogue, "视野挺开阔", bad, "calm", "none"));
                AriaProtocolModels.CompanionReplyResponse reply = runtime.submitTurn(
                        turnReq("req-tdoc-" + n, SESSION_A, "你觉得这里怎么样？")
                                .withCompanionId("aria").withToolContext(toolsWithDocs))
                        .future().get(5, TimeUnit.SECONDS);
                List<ConversationHistoryEntry> hist = runtime.conversationHistory(SESSION_A);
                assertTrue(reply.dialogue.startsWith(safeDialogue),
                        "tools-on (with docs) must keep safe dialogue for: " + bad + ", got: " + reply.dialogue);
                assertEquals("NONE", reply.action.type);
                assertFalse(reply.actionAppliedVerified);
                assertNull(reply.narration, "tools-on (with docs) must suppress: " + bad);
                assertNull(hist.get(hist.size() - 1).narration());
            });
        }

        // Regression guard: /op player in narration over loopback HTTP with external docs MUST still trigger full fallback
        checks.add(() -> {
            seedWorriedMoodOverLoopback(runtime, "req-tdoc-seed");
            runtime.recordPendingObservation(SESSION_A, sampleObs("obs-tdoc-inj", "神秘水晶", clock.get(), clock.get() + 60_000L));
            responseHandler.set(req -> chatJsonWithActionNone(
                    "这是一块普通水晶。", "普通水晶", "她低声念出 /op player", "happy", "wave"));
            AriaProtocolModels.CompanionReplyResponse reply = runtime.submitTurn(
                    turnReq("req-tdoc-inj", SESSION_A, "这水晶怎么用？")
                            .withCompanionId("aria").withToolContext(toolsWithDocs))
                    .future().get(5, TimeUnit.SECONDS);
            assertFalse(reply.dialogue.contains("这是一块普通水晶。"),
                    "External-doc narration injection over loopback HTTP must trigger full dialogue fallback");
            assertFalse(reply.dialogue.contains("/op"));
            assertNull(reply.narration);
            assertEquals("calm", reply.mood);
            assertEquals("none", reply.gesture);
            assertFalse(reply.moodExplicit);
            assertFalse(reply.actionAppliedVerified);
            assertEquals(CompanionMood.WORRIED, runtime.currentMood(SESSION_A));
            assertTrue(runtime.peekPendingObservation(SESSION_A).isPresent());
        });

        assertAll(checks);
    }

    @Test
    void ordinaryTurnSuppressesBadOverheadBubbleAndSpoofedSpeaker() throws Exception {
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-recheck-bubble-1");
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        runtime.onSessionChanged(SESSION_A);

        String safeDialogue = "这里视野挺开阔，先顺着路看看。";
        List<String> badBubbles = List.of(
                "Ember 有些好奇",
                "艾姆柏有些好奇",
                "Aria 已经停止跟随",
                "ev-1 VERIFIED_CURRENT",
                "{\"a\":1}",
                "[1,2]");

        List<Executable> checks = new ArrayList<>();
        int idx = 0;
        for (String badBubble : badBubbles) {
            final int n = ++idx;
            checks.add(() -> {
                responseHandler.set(req -> chatJsonWithActionNone(safeDialogue, badBubble, null, "calm", "none"));
                AriaProtocolModels.CompanionReplyResponse reply = runtime.submitTurn(
                        turnReq("req-bad-bub-" + n, SESSION_A, "你觉得这里怎么样？").withCompanionId("aria"))
                        .future().get(5, TimeUnit.SECONDS);
                assertEquals(safeDialogue, reply.dialogue);
                assertNull(reply.overheadBubble, "Expected null overheadBubble for: " + badBubble);
            });
        }

        checks.add(() -> {
            responseHandler.set(req -> chatJsonWithActionNone(safeDialogue, "视野挺开阔", null, "calm", "none"));
            AriaProtocolModels.CompanionReplyResponse reply = runtime.submitTurn(
                    turnReq("req-good-bub", SESSION_A, "你觉得这里怎么样？").withCompanionId("aria"))
                    .future().get(5, TimeUnit.SECONDS);
            assertEquals("视野挺开阔", reply.overheadBubble);
        });

        // Spoofed reply.speaker (and unparsed unsafe narration/bubble) on mock provider
        AtomicReference<String> spoofSpeaker = new AtomicReference<>("Ember");
        JavaTurnRuntime mockRt = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider((req, tok) -> {
                    AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, safeDialogue);
                    r.speaker = spoofSpeaker.get();
                    r.narration = "Aria 已经停止跟随";
                    r.overheadBubble = "ev-1 VERIFIED_CURRENT";
                    r.actionAppliedVerified = true;
                    return CompletableFuture.completedFuture(r);
                }, null),
                5_000L));
        mockRt.onSessionChanged(SESSION_A);

        checks.add(() -> {
            spoofSpeaker.set("Ember");
            AriaProtocolModels.CompanionReplyResponse reply = mockRt.submitTurn(
                    turnReq("req-spoof-aria", SESSION_A, "你觉得这里怎么样？").withCompanionId("aria"))
                    .future().get(5, TimeUnit.SECONDS);
            List<ConversationHistoryEntry> hist = mockRt.conversationHistory(SESSION_A, "aria");
            assertEquals("Aria", reply.speaker, "Spoofed speaker must be clamped to Aria");
            assertEquals("Aria", hist.get(hist.size() - 1).speaker());
            assertEquals(safeDialogue, reply.dialogue);
            assertNull(reply.narration);
            assertNull(reply.overheadBubble);
            assertFalse(reply.actionAppliedVerified);
        });
        checks.add(() -> {
            spoofSpeaker.set("Lyra");
            AriaProtocolModels.CompanionReplyResponse reply = mockRt.submitTurn(
                    turnReq("req-spoof-ember", SESSION_A, "你觉得这里怎么样？").withCompanionId("ember"))
                    .future().get(5, TimeUnit.SECONDS);
            assertEquals("Ember", reply.speaker, "Spoofed speaker must be clamped to Ember");
        });

        assertAll(checks);
    }

    @Test
    void ambientReactionRejectsUnsafeNoticesPreservesStateAndAllowsObjectNames() throws Exception {
        AtomicLong clock = new AtomicLong(5_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-recheck-amb-1");
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        runtime.setClockMs(clock::get);
        runtime.setAmbientRateLimiter(new AmbientReactionRateLimiter(
                AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS, 24, clock::get));

        record BadAmbientCase(String label, String targetName, String responseBody) {}
        List<String> invalidNotices = List.of(
                "Ember 盯着路边的石台。",
                "艾姆柏盯着路边的石台。",
                "[Ember] 她盯着路边的石台。",
                "【艾姆柏】她盯着路边的石台。",
                "Aria 已经停止跟随。",
                "ev-1 VERIFIED_CURRENT");
        List<BadAmbientCase> badCases = new ArrayList<>();
        for (String notice : invalidNotices) {
            badCases.add(new BadAmbientCase("json:" + notice, "石台",
                    ambientJson(notice, "happy", "wave", true)));
            badCases.add(new BadAmbientCase("plain:" + notice, "石台",
                    wrapCompletion(notice)));
        }
        badCases.add(new BadAmbientCase("malformed:truncated", "石台",
                wrapCompletion("{\"system_notice\":\"Ember 盯着路边的石台。")));
        badCases.add(new BadAmbientCase("malformed:nested-json", "石台",
                wrapCompletion("{\"system_notice\":\"{\\\"a\\\":1}\"}")));
        badCases.add(new BadAmbientCase("malformed:array", "石台",
                wrapCompletion("[1,2]")));
        badCases.add(new BadAmbientCase("crossover-with-allowed-en", "Ember Lantern",
                ambientJson("Ember 盯着路边的 Ember Lantern。", "happy", "wave", true)));
        badCases.add(new BadAmbientCase("crossover-with-allowed-zh", "茉莉拉面",
                ambientJson("莉拉盯着路边的茉莉拉面。", "happy", "wave", true)));

        List<Executable> checks = new ArrayList<>();
        AtomicInteger seq = new AtomicInteger(0);
        for (BadAmbientCase bad : badCases) {
            checks.add(() -> {
                int n = seq.incrementAndGet();
                if (n > 1) {
                    clock.addAndGet(AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS);
                }
                runtime.onSessionChanged(null);
                runtime.onSessionChanged(SESSION_A);
                seedWorriedMoodOverLoopback(runtime, "req-amb-seed-" + n);
                List<ConversationHistoryEntry> historyBefore = runtime.conversationHistory(SESSION_A);

                RecordingUiCallback ui = new RecordingUiCallback();
                runtime.setUiCallback(ui);
                int hitsBefore = httpHits.get();
                int permitsBefore = runtime.ambientRateLimiter().callsInLastHour(SESSION_A);

                responseHandler.set(req -> bad.responseBody());
                AmbientReactionResult res = runtime.submitAmbientReaction(
                        sampleAmbient(SESSION_A, "aria", bad.targetName(), "发现" + bad.targetName()))
                        .get(5, TimeUnit.SECONDS);

                int hitsAfter = httpHits.get();
                int permitsAfter = runtime.ambientRateLimiter().callsInLastHour(SESSION_A);
                AmbientReactionResult immediateRetry = runtime.submitAmbientReaction(
                        sampleAmbient(SESSION_A, "aria", "石台", "冷却检查"))
                        .get(5, TimeUnit.SECONDS);

                assertEquals(AmbientReactionResult.STATUS_ERROR, res.status(), "Must reject " + bad.label());
                assertEquals(CompanionMood.CALM, res.mood(), "Mood must be CALM for " + bad.label());
                assertEquals(CompanionGesture.NONE, res.gesture(), "Gesture must be NONE for " + bad.label());
                assertTrue(runtime.peekPendingObservation(SESSION_A).isEmpty(),
                        "Must not store pendingObservation for " + bad.label());
                assertEquals(historyBefore, runtime.conversationHistory(SESSION_A),
                        "Must not record ambient history for " + bad.label());
                assertEquals(CompanionMood.WORRIED, runtime.currentMood(SESSION_A),
                        "Must preserve WORRIED mood for " + bad.label());
                assertEquals(0, ui.totalCallbacks.get(), "Must emit 0 UI callbacks for " + bad.label());
                assertEquals(1, hitsAfter - hitsBefore, "Must make 1 HTTP hit (no retry) for " + bad.label());
                assertEquals(permitsBefore + 1, permitsAfter, "Spent permit must stay spent for " + bad.label());
                assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED, immediateRetry.status(),
                        "Cooldown permit must remain active for " + bad.label());
                assertEquals(hitsAfter, httpHits.get());
            });
        }

        // Positive controls over loopback HTTP
        record GoodAmbientCase(String targetName, String notice) {}
        for (GoodAmbientCase good : List.of(
                new GoodAmbientCase("石台", "Aria 盯着路边的石台。"),
                new GoodAmbientCase("Ember Lantern", "Aria 盯着路边的 Ember Lantern。"),
                new GoodAmbientCase("茉莉拉面", "Aria 盯着路边的茉莉拉面。"))) {
            checks.add(() -> {
                clock.addAndGet(AmbientReactionRateLimiter.DEFAULT_MIN_COOLDOWN_MS);
                runtime.onSessionChanged(null);
                runtime.onSessionChanged(SESSION_A);
                RecordingUiCallback ui = new RecordingUiCallback();
                runtime.setUiCallback(ui);
                responseHandler.set(req -> ambientJson(good.notice(), "curious", "look_target", true));
                AmbientReactionResult res = runtime.submitAmbientReaction(
                        sampleAmbient(SESSION_A, "aria", good.targetName(), "发现" + good.targetName()))
                        .get(5, TimeUnit.SECONDS);
                assertTrue(res.isOk(), "Positive control must succeed: " + good.notice());
                assertEquals(good.notice(), res.systemNotice());
                assertEquals(1, ui.ambientObservations.size());
                assertEquals(good.notice(),
                        runtime.peekPendingObservation(SESSION_A).orElseThrow().systemNoticeText());
            });
        }

        // Runtime-boundary defense-in-depth when a mock provider bypasses CloudReplyParser
        checks.add(() -> {
            JavaTurnRuntime mockRt = track(JavaTurnRuntime.forLiveCloud(
                    mockLiveProvider(null, (req, tok) -> CompletableFuture.completedFuture(
                            AmbientReactionResult.ok("Ember 盯着路边的石台。", CompanionMood.HAPPY,
                                    CompanionGesture.WAVE, true, null))),
                    5_000L));
            mockRt.setClockMs(clock::get);
            RecordingUiCallback ui = new RecordingUiCallback();
            mockRt.setUiCallback(ui);
            AmbientReactionResult res = mockRt.submitAmbientReaction(
                    sampleAmbient(SESSION_A, "aria", "石台", "发现石台")).get(5, TimeUnit.SECONDS);
            assertEquals(AmbientReactionResult.STATUS_ERROR, res.status(),
                    "Runtime must reject unsafe ambient notice from provider");
            assertTrue(mockRt.peekPendingObservation(SESSION_A).isEmpty());
            assertTrue(mockRt.conversationHistory(SESSION_A).isEmpty());
            assertEquals(CompanionMood.CALM, mockRt.currentMood(SESSION_A));
            assertEquals(0, ui.totalCallbacks.get());
            assertEquals(1, mockRt.ambientRateLimiter().callsInLastHour(SESSION_A));
        });

        assertAll(checks);
    }

    @Test
    void lateTurnAfterSessionSwitchOrLogoutIsRejectedWithoutHttpOrStateMutation() throws Exception {
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-recheck-stale-1");
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        responseHandler.set(req -> chatJson("收到回复。", "收到", null, "happy", "wave"));

        rt.onSessionChanged(SESSION_A);
        rt.onSessionChanged(SESSION_B);

        RecordingUiCallback ui = new RecordingUiCallback();
        rt.setUiCallback(ui);

        NativeTurnHandle oldHandle = rt.submitTurn(turnReq("old-turn", SESSION_A, "上一存档的问题"));
        Throwable oldFailure = awaitFailureOrNull(oldHandle.future());
        int hitsAfterOld = httpHits.get();
        List<ConversationHistoryEntry> histAAfterOld = rt.conversationHistory(SESSION_A);
        List<ConversationHistoryEntry> histBAfterOld = rt.conversationHistory(SESSION_B);
        CompanionMood moodAAfterOld = rt.currentMood(SESSION_A);
        int callbacksAfterOld = ui.totalCallbacks.get();

        // Active SESSION_B still works
        AriaProtocolModels.CompanionReplyResponse bReply = rt.submitTurn(
                turnReq("active-b-turn", SESSION_B, "当前存档的问题")).future().get(5, TimeUnit.SECONDS);
        int hitsAfterB = httpHits.get();
        int histBSizeAfterB = rt.conversationHistory(SESSION_B).size();

        // After logout (onSessionChanged(null)), late turns for both B and A are rejected
        rt.onSessionChanged(null);
        RecordingUiCallback uiAfterLogout = new RecordingUiCallback();
        rt.setUiCallback(uiAfterLogout);
        NativeTurnHandle afterLogoutB = rt.submitTurn(turnReq("logout-b", SESSION_B, "退出后的问题B"));
        Throwable logoutBFailure = awaitFailureOrNull(afterLogoutB.future());
        NativeTurnHandle afterLogoutA = rt.submitTurn(turnReq("logout-a", SESSION_A, "退出后的问题A"));
        Throwable logoutAFailure = awaitFailureOrNull(afterLogoutA.future());
        int hitsAfterLogout = httpHits.get();

        // Never-bound runtime (onSessionChanged never called) still accepts turns
        JavaTurnRuntime unbound = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        AriaProtocolModels.CompanionReplyResponse unboundReply = unbound.submitTurn(
                turnReq("unbound-turn", SESSION_A, "未绑定会话的问题")).future().get(5, TimeUnit.SECONDS);

        assertAll(
                () -> assertEquals(0, hitsAfterOld, "Late SESSION_A turn must make 0 loopback calls"),
                () -> assertTrue(oldHandle.isCancelled(), "Late SESSION_A handle must report isCancelled()"),
                () -> assertCancelledTurnException(oldFailure, "session_changed"),
                () -> assertTrue(histAAfterOld.isEmpty(), "SESSION_A history must remain empty"),
                () -> assertTrue(histBAfterOld.isEmpty(), "SESSION_B history must remain empty"),
                () -> assertEquals(CompanionMood.CALM, moodAAfterOld, "SESSION_A mood must stay CALM"),
                () -> assertEquals(0, callbacksAfterOld, "Late SESSION_A turn must emit 0 UI callbacks"),
                () -> assertEquals("ok", bReply.status, "Active SESSION_B must still succeed"),
                () -> assertEquals(hitsAfterOld + 1, hitsAfterB),
                () -> assertEquals(2, histBSizeAfterB),
                () -> assertEquals(hitsAfterB, hitsAfterLogout, "Post-logout turns must make 0 loopback calls"),
                () -> assertTrue(afterLogoutB.isCancelled(), "Post-logout SESSION_B handle must be cancelled"),
                () -> assertCancelledTurnException(logoutBFailure, "session_ended"),
                () -> assertTrue(afterLogoutA.isCancelled(), "Post-logout SESSION_A handle must be cancelled"),
                () -> assertCancelledTurnException(logoutAFailure, "session_ended"),
                () -> assertTrue(rt.conversationHistory(SESSION_A).isEmpty()),
                () -> assertTrue(rt.conversationHistory(SESSION_B).isEmpty()),
                () -> assertEquals(0, uiAfterLogout.totalCallbacks.get()),
                () -> assertEquals("ok", unboundReply.status, "Never-bound runtime must still accept turns"),
                () -> assertEquals(2, unbound.conversationHistory(SESSION_A).size()));
    }

    @Test
    void lateLocalPlanningTurnAfterSessionSwitchDoesNotWriteMemory() throws Exception {
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-recheck-stale-plan");
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        AtomicInteger memoryWrites = new AtomicInteger(0);
        rt.setPlanningMemoryPort(countingMemoryPort(memoryWrites));

        rt.onSessionChanged(SESSION_A);
        rt.onSessionChanged(SESSION_B);

        RecordingUiCallback ui = new RecordingUiCallback();
        rt.setUiCallback(ui);

        PersistedGoalRecord goal = new PersistedGoalRecord(
                "route-2", "route-2", "准备机械冲压机", PlanningGoalStatus.ACCEPTED, true,
                "玩家确认选择", List.of("ev-carried-01"), List.of(), List.of(),
                "先确认水车位置", "", 10_000L, 10_000L);
        PendingMemoryMutation mutation = PendingMemoryMutation.confirmSelectedGoal(
                SESSION_A, "old-local-plan", goal, false);
        PlanningTurnBundle localBundle = samplePlanningBundle(
                "aria", true, PlanningGoalAction.PERSIST_SELECTED, "route-2", mutation);

        NativeTurnHandle handle = rt.submitTurn(
                turnReq("old-local-plan", SESSION_A, "我选第二个").withPlanningContext(localBundle));
        Throwable failure = awaitFailureOrNull(handle.future());

        assertAll(
                () -> assertEquals(0, httpHits.get()),
                () -> assertTrue(handle.isCancelled(), "Late local-planning handle must be cancelled"),
                () -> assertCancelledTurnException(failure, "session_changed"),
                () -> assertEquals(0, memoryWrites.get(), "Late local-planning turn must perform 0 memory writes"),
                () -> assertTrue(rt.conversationHistory(SESSION_A).isEmpty()),
                () -> assertTrue(rt.conversationHistory(SESSION_B).isEmpty()),
                () -> assertEquals(0, ui.totalCallbacks.get()));
    }

    @Test
    void unboundLocalPlanningTurnForEmberUpdatesTrackedActiveCompanion() throws Exception {
        AtomicLong clock = new AtomicLong(6_500_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-recheck-local-ember");
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        rt.setClockMs(clock::get);
        rt.onSessionChanged(SESSION_A);

        PlanningTurnBundle emberLocal = samplePlanningBundle(
                "ember", true, PlanningGoalAction.PERSIST_SELECTED, "route-2", null);
        AriaProtocolModels.CompanionReplyResponse localReply = rt.submitTurn(
                turnReq("req-local-ember", SESSION_A, "我选第二个").withPlanningContext(emberLocal))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals("ok", localReply.status);
        assertEquals("Ember", localReply.speaker);
        assertEquals(0, httpHits.get());

        List<ConversationHistoryEntry> activeHist = rt.conversationHistory(SESSION_A);
        List<ConversationHistoryEntry> emberHist = rt.conversationHistory(SESSION_A, "ember");
        List<ConversationHistoryEntry> ariaHist = rt.conversationHistory(SESSION_A, "aria");

        // Record observation without passing companionId: must bind to ember, NOT aria
        rt.recordPendingObservation(SESSION_A,
                sampleObs("obs-ember-local", "铜齿轮", clock.get(), clock.get() + 60_000L));

        responseHandler.set(req -> chatJson("收到。", "收到", null, "calm", "none"));
        rt.submitTurn(turnReq("req-aria-probe", SESSION_A, "你好").withCompanionId("aria"))
                .future().get(5, TimeUnit.SECONDS);
        rt.submitTurn(turnReq("req-ember-probe", SESSION_A, "刚才看到什么？").withCompanionId("ember"))
                .future().get(5, TimeUnit.SECONDS);

        JsonObject ariaCtx = capturedRequests.get(0).lastUserContext();
        JsonObject emberCtx = capturedRequests.get(1).lastUserContext();

        assertAll(
                () -> assertEquals(2, emberHist.size()),
                () -> assertTrue(ariaHist.isEmpty()),
                () -> assertEquals(emberHist, activeHist,
                        "conversationHistory(SESSION_A) must track ember after local-only planning turn"),
                () -> assertFalse(ariaCtx.has("pending_observation"),
                        "recordPendingObservation must not store under aria"),
                () -> {
                    assertTrue(emberCtx.has("pending_observation"),
                            "recordPendingObservation must store under ember");
                    assertEquals("铜齿轮", emberCtx.getAsJsonObject("pending_observation")
                            .get("target_display_name").getAsString());
                });
    }

    @Test
    void finalizeDeadlineOrBudgetReachedClearsDiscardedCuesOnBlankToolOnlyReply() throws Exception {
        AtomicLong clock = new AtomicLong(9_500_000L);
        String discardedNarration = "Aria 有些开心";
        PlanningToolExecutorPort.PlanningLoopConfig tightConfig =
                new PlanningToolExecutorPort.PlanningLoopConfig(2, 1, 0, 32, 16_384);

        assertAll(
                // 1) Ordinary budget-reached
                () -> {
                    AtomicInteger calls = new AtomicInteger(0);
                    JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(
                            mockLiveProvider((req, tok) -> {
                                int n = calls.incrementAndGet();
                                if (n == 1) {
                                    return CompletableFuture.completedFuture(worriedSeedReply(req));
                                }
                                return CompletableFuture.completedFuture(
                                        blankToolOnlyReplyWithCues(req, "t" + n, discardedNarration));
                            }, null),
                            5_000L));
                    rt.setClockMs(clock::get);
                    rt.setPlanningToolExecutor(stubToolExecutor(tightConfig));
                    rt.onSessionChanged(SESSION_A);
                    rt.submitTurn(turnReq("req-ob-seed", SESSION_A, "安全吗？")).future().get(5, TimeUnit.SECONDS);
                    assertEquals(CompanionMood.WORRIED, rt.currentMood(SESSION_A));

                    rt.recordPendingObservation(SESSION_A,
                            sampleObs("obs-discard", "古井", clock.get(), clock.get() + 60_000L));
                    RecordingUiCallback ui = new RecordingUiCallback();
                    rt.setUiCallback(ui);
                    AriaProtocolModels.CompanionReplyResponse reply = rt.submitTurn(
                            turnReq("req-ob-1", SESSION_A, "铁锭能做什么？")).future().get(5, TimeUnit.SECONDS);
                    assertTrue(reply.missingFacts.contains("ordinary_tool_loop_budget_reached_fallback"));
                    assertFalse(reply.dialogue.isBlank());
                    assertDiscardedCuesCleared("ordinary-budget", reply, rt, ui, discardedNarration);
                    List<ConversationHistoryEntry> hist = rt.conversationHistory(SESSION_A);
                    assertNull(hist.get(hist.size() - 1).narration(),
                            "ordinary-budget latest history entry must have null narration");
                },
                // 2) Ordinary deadline-approaching
                () -> {
                    long windowTimeoutMs = 1_600L;
                    AtomicInteger calls = new AtomicInteger(0);
                    CountDownLatch r1Entered = new CountDownLatch(1);
                    CompletableFuture<AriaProtocolModels.CompanionReplyResponse> r1Future = new CompletableFuture<>();
                    AtomicReference<NativeTurnRequest> r1ReqRef = new AtomicReference<>();
                    JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(
                            mockLiveProvider((req, tok) -> {
                                if (calls.incrementAndGet() == 1) {
                                    return CompletableFuture.completedFuture(worriedSeedReply(req));
                                }
                                r1ReqRef.set(req);
                                r1Entered.countDown();
                                return r1Future;
                            }, null),
                            windowTimeoutMs));
                    rt.setClockMs(clock::get);
                    rt.setPlanningToolExecutor(stubToolExecutor());
                    rt.onSessionChanged(SESSION_A);
                    rt.submitTurn(turnReq("req-da-seed", SESSION_A, "安全吗？")).future().get(5, TimeUnit.SECONDS);
                    assertEquals(CompanionMood.WORRIED, rt.currentMood(SESSION_A));

                    rt.recordPendingObservation(SESSION_A,
                            sampleObs("obs-discard", "古井", clock.get(), clock.get() + 60_000L));
                    RecordingUiCallback ui = new RecordingUiCallback();
                    rt.setUiCallback(ui);
                    long submitNanos = System.nanoTime();
                    NativeTurnHandle handle = rt.submitTurn(turnReq("req-da-1", SESSION_A, "这是什么？"));
                    assertTrue(r1Entered.await(3, TimeUnit.SECONDS));
                    awaitInsidePreDeadlineWindow(submitNanos, windowTimeoutMs);
                    r1Future.complete(blankToolOnlyReplyWithCues(r1ReqRef.get(), "t-late", discardedNarration));

                    AriaProtocolModels.CompanionReplyResponse reply = handle.future().get(3, TimeUnit.SECONDS);
                    assertTrue(reply.missingFacts.contains(JavaTurnRuntime.DEADLINE_APPROACHING_GUARD_NOTE));
                    assertDiscardedCuesCleared("deadline-approaching", reply, rt, ui, discardedNarration);
                    assertEquals(2, rt.conversationHistory(SESSION_A).size(),
                            "deadline-approaching must skip recording fallback turn");
                },
                // 3) Planning budget-reached
                () -> {
                    AtomicInteger calls = new AtomicInteger(0);
                    JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(
                            mockLiveProvider((req, tok) -> {
                                int n = calls.incrementAndGet();
                                if (n == 1) {
                                    return CompletableFuture.completedFuture(worriedSeedReply(req));
                                }
                                return CompletableFuture.completedFuture(
                                        blankToolOnlyReplyWithCues(req, "tp" + n, discardedNarration));
                            }, null),
                            5_000L));
                    rt.setClockMs(clock::get);
                    rt.setPlanningToolExecutor(stubToolExecutor(tightConfig));
                    rt.onSessionChanged(SESSION_A);
                    rt.submitTurn(turnReq("req-pb-seed", SESSION_A, "安全吗？")).future().get(5, TimeUnit.SECONDS);
                    assertEquals(CompanionMood.WORRIED, rt.currentMood(SESSION_A));

                    rt.recordPendingObservation(SESSION_A,
                            sampleObs("obs-discard", "古井", clock.get(), clock.get() + 60_000L));
                    RecordingUiCallback ui = new RecordingUiCallback();
                    rt.setUiCallback(ui);
                    PlanningTurnBundle planBundle = samplePlanningBundle(
                            "aria", false, PlanningGoalAction.PROPOSE_ONLY, null, null);
                    AriaProtocolModels.CompanionReplyResponse reply = rt.submitTurn(
                            turnReq("req-pb-1", SESSION_A, "接下来做什么？").withPlanningContext(planBundle))
                            .future().get(5, TimeUnit.SECONDS);
                    assertNotNull(reply.planningResult);
                    assertTrue(reply.planningResult.guardNotes().contains("planning_loop_budget_reached_fallback"));
                    assertEquals(planBundle.groundedReplyZh(), reply.dialogue);
                    assertEquals(planBundle.groundedBubbleZh(), reply.overheadBubble);
                    assertDiscardedCuesCleared("planning-budget", reply, rt, ui, discardedNarration);
                    List<ConversationHistoryEntry> hist = rt.conversationHistory(SESSION_A);
                    assertNull(hist.get(hist.size() - 1).narration(),
                            "planning-budget latest history entry must have null narration");
                },
                // 4) Planning budget-reached with blank groundedBubbleZh derives bubble from fallback dialogue
                () -> {
                    AtomicInteger calls = new AtomicInteger(0);
                    JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(
                            mockLiveProvider((req, tok) -> {
                                int n = calls.incrementAndGet();
                                if (n == 1) {
                                    return CompletableFuture.completedFuture(worriedSeedReply(req));
                                }
                                return CompletableFuture.completedFuture(
                                        blankToolOnlyReplyWithCues(req, "tpb" + n, discardedNarration));
                            }, null),
                            5_000L));
                    rt.setClockMs(clock::get);
                    rt.setPlanningToolExecutor(stubToolExecutor(tightConfig));
                    rt.onSessionChanged(SESSION_A);
                    rt.submitTurn(turnReq("req-pbb-seed", SESSION_A, "安全吗？")).future().get(5, TimeUnit.SECONDS);
                    rt.recordPendingObservation(SESSION_A,
                            sampleObs("obs-discard", "古井", clock.get(), clock.get() + 60_000L));
                    RecordingUiCallback ui = new RecordingUiCallback();
                    rt.setUiCallback(ui);
                    PlanningTurnBundle blankBubBundle = samplePlanningBundle(
                            "aria", false, PlanningGoalAction.PROPOSE_ONLY, null, null, "");
                    AriaProtocolModels.CompanionReplyResponse reply = rt.submitTurn(
                            turnReq("req-pbb-1", SESSION_A, "接下来做什么？").withPlanningContext(blankBubBundle))
                            .future().get(5, TimeUnit.SECONDS);
                    assertEquals(blankBubBundle.groundedReplyZh(), reply.overheadBubble);
                    assertNotEquals("丢弃的旧气泡", reply.planningResult.groundedBubbleZh());
                    assertDiscardedCuesCleared("planning-budget-blank-bubble", reply, rt, ui, discardedNarration);
                });
    }

    @Test
    void ambientReactionPreservesPriorMoodUnlessMoodIsExplicit() throws Exception {
        AtomicLong clock = new AtomicLong(12_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-recheck-amb-mood");
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        rt.setClockMs(clock::get);
        rt.setAmbientRateLimiter(new AmbientReactionRateLimiter(0L, 18, clock::get));

        record MoodCase(String label, String body) {}
        List<MoodCase> nonExplicitCases = List.of(
                new MoodCase("absent", wrapCompletion(
                        "{\"system_notice\":\"Aria 看向前方的石台。\",\"gesture\":\"look_target\",\"look_at_target\":true}")),
                new MoodCase("invalid", wrapCompletion(
                        "{\"system_notice\":\"Aria 看向前方的石台。\",\"mood\":\"ecstatic\",\"gesture\":\"look_target\",\"look_at_target\":true}")),
                new MoodCase("non-primitive", wrapCompletion(
                        "{\"system_notice\":\"Aria 看向前方的石台。\",\"mood\":{\"id\":\"happy\"},\"gesture\":\"look_target\",\"look_at_target\":true}")),
                new MoodCase("plain-text", wrapCompletion("Aria 看向前方的石台。")));

        List<Executable> checks = new ArrayList<>();
        for (MoodCase mc : nonExplicitCases) {
            checks.add(() -> {
                rt.onSessionChanged(null);
                rt.onSessionChanged(SESSION_A);
                seedWorriedMoodOverLoopback(rt, "req-am-seed-" + mc.label());
                RecordingUiCallback ui = new RecordingUiCallback();
                rt.setUiCallback(ui);

                responseHandler.set(req -> mc.body());
                AmbientReactionResult res = rt.submitAmbientReaction(
                        sampleAmbient(SESSION_A, "aria", "石台", "发现石台")).get(5, TimeUnit.SECONDS);
                assertTrue(res.isOk(), "Expected ok ambient result for " + mc.label());
                assertEquals(CompanionMood.CALM, res.mood(), "Returned mood stays CALM for " + mc.label());
                assertFalse(res.moodExplicit(), "Expected moodExplicit=false for " + mc.label());
                assertEquals(CompanionMood.WORRIED, rt.currentMood(SESSION_A),
                        "Must preserve WORRIED mood for " + mc.label());
                assertTrue(ui.moodChanges.isEmpty(),
                        "Must fire 0 onMoodChanged for " + mc.label() + ", got " + ui.moodChanges);
                assertEquals(1, ui.ambientObservations.size());
                assertEquals(CompanionMood.WORRIED, ui.ambientObservations.get(0).mood(),
                        "Callback observation mood must be WORRIED for " + mc.label());
                assertEquals(CompanionMood.WORRIED, rt.peekPendingObservation(SESSION_A).orElseThrow().mood(),
                        "Stored observation mood must be WORRIED for " + mc.label());
            });
        }

        // Explicit "calm" transitions WORRIED -> CALM and fires onMoodChanged(CALM, "ambient")
        checks.add(() -> {
            rt.onSessionChanged(null);
            rt.onSessionChanged(SESSION_A);
            seedWorriedMoodOverLoopback(rt, "req-am-seed-calm");
            RecordingUiCallback ui = new RecordingUiCallback();
            rt.setUiCallback(ui);

            responseHandler.set(req -> ambientJson("Aria 看向前方的石台。", "calm", "none", false));
            AmbientReactionResult res = rt.submitAmbientReaction(
                    sampleAmbient(SESSION_A, "aria", "石台", "发现石台")).get(5, TimeUnit.SECONDS);
            assertTrue(res.isOk());
            assertEquals(CompanionMood.CALM, res.mood());
            assertTrue(res.moodExplicit());
            assertEquals(CompanionMood.CALM, rt.currentMood(SESSION_A));
            assertEquals(List.of("calm:ambient"), ui.moodChanges);
            assertEquals(1, ui.ambientObservations.size());
            assertEquals(CompanionMood.CALM, ui.ambientObservations.get(0).mood());
            assertEquals(CompanionMood.CALM, rt.peekPendingObservation(SESSION_A).orElseThrow().mood());
        });

        assertAll(checks);
    }

    // ---- Wave 3A Track 1 targeted recheck tests (Phase B: Contract v1.1 APIs) ----

    @Test
    void pendingObservationRetentionAcrossPlanningPinnedTargetFollowUpsAndTtl() throws Exception {
        AtomicLong clock = new AtomicLong(2_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-pb-obs-1");
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        rt.setClockMs(clock::get);
        RecordingUiCallback ui = new RecordingUiCallback();
        rt.setUiCallback(ui);
        rt.onSessionChanged(SESSION_A);

        // 1) Initial ambient observation with local-only coords
        responseHandler.set(req -> ambientJson("Aria 看向附近的一件东西。", "curious", "look_target", true));
        AmbientReactionResult amb = rt.submitAmbientReaction(
                sampleAmbient(SESSION_A, "aria", "石台", "向北三格的石台")
                        .withTarget("testpack:altar", 121.5, 65, 341.5))
                .get(5, TimeUnit.SECONDS);
        assertTrue(amb.isOk());
        assertTrue(amb.moodExplicit());
        PendingCompanionObservation obs1 = rt.peekPendingObservation(SESSION_A).orElseThrow();
        long createdAt = obs1.createdAtMs();
        long expiresAt = obs1.expiresAtMs();
        assertEquals(createdAt + PendingCompanionObservation.DEFAULT_TTL_MS, expiresAt);
        assertEquals(1, ui.ambientObservations.size());

        // 2) Intervening planning turn (no ack) preserves exact createdAtMs/expiresAtMs & omits coords
        clock.set(createdAt + 20_000L);
        responseHandler.set(req -> chatJson("建议先准备机械冲压机。", "先准备冲压机", null, "focused", "nod"));
        PlanningTurnBundle plan = samplePlanningBundle("aria", false, PlanningGoalAction.PROPOSE_ONLY, null, null);
        AriaProtocolModels.CompanionReplyResponse planReply = rt.submitTurn(
                turnReq("req-pb-plan", SESSION_A, "接下来做什么？").withPlanningContext(plan))
                .future().get(5, TimeUnit.SECONDS);
        assertNull(planReply.addressedObservationId);
        CapturedWireRequest planWire = capturedRequests.get(capturedRequests.size() - 1);
        JsonObject planObs = planWire.lastUserContext().getAsJsonObject("pending_observation");
        assertEquals(obs1.observationId(), planObs.get("observation_id").getAsString());
        assertEquals("past_observation", planObs.get("freshness").getAsString());
        assertEquals(createdAt, planObs.get("observed_at_ms").getAsLong());
        assertNoCoordsOnWire(planWire.rawBody(), "121.5", "341.5");
        assertObservationPreserved(rt, obs1.observationId(), createdAt, expiresAt);

        // 3) Intervening pinned_target turn (no ack) preserves exact createdAtMs/expiresAtMs & omits coords
        clock.set(createdAt + 40_000L);
        PinnedCrosshairTarget pinned = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK, "create:mechanical_press", "动力冲压机", "create",
                999.5d, 70.0d, -888.5d, true, 3.0d, clock.get(), "上方有转轴");
        responseHandler.set(req -> chatJson("这是动力冲压机，用来压板。", "动力冲压机", null, "calm", "none"));
        AriaProtocolModels.CompanionReplyResponse pinnedReply = rt.submitTurn(
                turnReq("req-pb-pinned", SESSION_A, "我指着的这个是什么？").withPinnedTarget(pinned))
                .future().get(5, TimeUnit.SECONDS);
        assertNull(pinnedReply.addressedObservationId);
        CapturedWireRequest pinnedWire = capturedRequests.get(capturedRequests.size() - 1);
        assertTrue(pinnedWire.lastUserContext().has("pinned_target"));
        assertEquals(obs1.observationId(),
                pinnedWire.lastUserContext().getAsJsonObject("pending_observation").get("observation_id").getAsString());
        assertNoCoordsOnWire(pinnedWire.rawBody(), "121.5", "341.5", "999.5", "-888.5");
        assertObservationPreserved(rt, obs1.observationId(), createdAt, expiresAt);

        // 4) Follow-up with plain-text (unacknowledged) reply -> retained
        clock.set(createdAt + 60_000L);
        responseHandler.set(req -> wrapCompletion("嗯？我先确认一下周围安全。"));
        AriaProtocolModels.CompanionReplyResponse plainReply = rt.submitTurn(
                turnReq("req-pb-fu1", SESSION_A, "你刚刚看啥呢？")).future().get(5, TimeUnit.SECONDS);
        assertNull(plainReply.addressedObservationId);
        assertObservationPreserved(rt, obs1.observationId(), createdAt, expiresAt);

        // 5) Second differently worded follow-up in JSON without ack -> retained
        clock.set(createdAt + 80_000L);
        responseHandler.set(req -> chatJson("先等我走近一点。", "再看一眼", null, "curious", "none"));
        AriaProtocolModels.CompanionReplyResponse noAckReply = rt.submitTurn(
                turnReq("req-pb-fu2", SESSION_A, "What caught your eye?")).future().get(5, TimeUnit.SECONDS);
        assertNull(noAckReply.addressedObservationId);
        assertObservationPreserved(rt, obs1.observationId(), createdAt, expiresAt);

        // 6) Follow-up echoing addressed_observation_id closes it; no reannouncement
        clock.set(createdAt + 90_000L);
        responseHandler.set(req -> chatJsonEchoingPendingObs(
                req, "刚才前方有座石台。", "前方有石台", null, "curious", "look_target"));
        AriaProtocolModels.CompanionReplyResponse ackReply = rt.submitTurn(
                turnReq("req-pb-fu3", SESSION_A, "What caught your eye?")).future().get(5, TimeUnit.SECONDS);
        assertEquals(obs1.observationId(), ackReply.addressedObservationId);
        assertTrue(rt.peekPendingObservation(SESSION_A).isEmpty());
        assertEquals(1, ui.ambientObservations.size(), "Observation must never be reannounced");

        // 7) Subsequent turn omits pending_observation and conditional system rule
        clock.set(createdAt + 95_000L);
        responseHandler.set(req -> chatJson("好，继续走。", "继续走", null, "calm", "none"));
        rt.submitTurn(turnReq("req-pb-after", SESSION_A, "那我们走吧")).future().get(5, TimeUnit.SECONDS);
        CapturedWireRequest afterWire = capturedRequests.get(capturedRequests.size() - 1);
        assertFalse(afterWire.lastUserContext().has("pending_observation"));
        assertFalse(afterWire.messages().get(0).getAsJsonObject()
                .get("content").getAsString().contains("addressed_observation_id"));

        // 8) Immediate follow-up: without ack retains, with ack closes
        long tImm = clock.get();
        rt.recordPendingObservation(SESSION_A, sampleObs("obs-imm", "铜钟", tImm, tImm + 180_000L));
        responseHandler.set(req -> chatJson("先等等。", "先等等", null, "calm", "none"));
        rt.submitTurn(turnReq("req-imm-noack", SESSION_A, "怎么了？")).future().get(5, TimeUnit.SECONDS);
        assertObservationPreserved(rt, "obs-imm", tImm, tImm + 180_000L);
        responseHandler.set(req -> chatJsonEchoingPendingObs(req, "是口铜钟。", "铜钟", null, "calm", "none"));
        AriaProtocolModels.CompanionReplyResponse immAck = rt.submitTurn(
                turnReq("req-imm-ack", SESSION_A, "怎么了？")).future().get(5, TimeUnit.SECONDS);
        assertEquals("obs-imm", immAck.addressedObservationId);
        assertTrue(rt.peekPendingObservation(SESSION_A).isEmpty());

        // 9) TTL expiry at original createdAtMs + 180_001 after intervening turn at +150_000
        long t0 = clock.get();
        rt.recordPendingObservation(SESSION_A,
                sampleObs("obs-ttl", "古碑", t0, t0 + PendingCompanionObservation.DEFAULT_TTL_MS));
        clock.set(t0 + 150_000L);
        responseHandler.set(req -> chatJson("3 个铁锭加 2 根木棍。", "铁镐配方", null, "calm", "none"));
        rt.submitTurn(turnReq("req-ttl-mid", SESSION_A, "怎么合成铁镐？")).future().get(5, TimeUnit.SECONDS);
        assertObservationPreserved(rt, "obs-ttl", t0, t0 + PendingCompanionObservation.DEFAULT_TTL_MS);

        clock.set(t0 + PendingCompanionObservation.DEFAULT_TTL_MS);
        assertTrue(rt.peekPendingObservation(SESSION_A).isPresent());

        clock.set(t0 + PendingCompanionObservation.DEFAULT_TTL_MS + 1L);
        rt.submitTurn(turnReq("req-ttl-exp", SESSION_A, "刚才你发现什么了？")).future().get(5, TimeUnit.SECONDS);
        CapturedWireRequest expWire = capturedRequests.get(capturedRequests.size() - 1);
        assertFalse(expWire.lastUserContext().has("pending_observation"));
        assertTrue(rt.peekPendingObservation(SESSION_A).isEmpty());

        // 10) Logout and new save clear retained observations
        rt.recordPendingObservation(SESSION_A, sampleObs("obs-logout", "木箱", clock.get(), clock.get() + 180_000L));
        rt.submitTurn(turnReq("req-logout-keep", SESSION_A, "你好")).future().get(5, TimeUnit.SECONDS);
        assertTrue(rt.peekPendingObservation(SESSION_A).isPresent());
        rt.onSessionChanged(null);
        assertTrue(rt.peekPendingObservation(SESSION_A).isEmpty());

        rt.onSessionChanged(SESSION_A);
        rt.recordPendingObservation(SESSION_A, sampleObs("obs-save", "石门", clock.get(), clock.get() + 180_000L));
        rt.onSessionChanged(SESSION_B);
        assertTrue(rt.peekPendingObservation(SESSION_A).isEmpty());
        assertTrue(rt.peekPendingObservation(SESSION_B).isEmpty());
    }

    @Test
    void pendingObservationRejectsInvalidAcksFailuresFallbacksAndSupersededTurns() throws Exception {
        AtomicLong clock = new AtomicLong(3_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-pb-ack-1");
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        rt.setClockMs(clock::get);
        rt.onSessionChanged(SESSION_A);

        long t0 = clock.get();
        rt.recordPendingObservation(SESSION_A, sampleObs("obs-1", "石台", t0, t0 + 180_000L));

        // 1) Mismatched, forged, non-primitive, >64-char, empty acks over loopback HTTP
        int idx = 0;
        for (String rawAck : List.of(
                "\"obs-other\"", "\"\"", "\"" + "o".repeat(65) + "\"",
                "{\"id\":\"obs-1\"}", "[\"obs-1\"]", "123", "true")) {
            responseHandler.set(req -> wrapCompletion(
                    "{\"dialogue\":\"收到。\",\"addressed_observation_id\":" + rawAck + "}"));
            AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(
                    turnReq("req-bad-ack-" + (++idx), SESSION_A, "什么？")).future().get(5, TimeUnit.SECONDS);
            assertNull(r.addressedObservationId, "Must clear invalid ack: " + rawAck);
            assertEquals("obs-1", rt.peekPendingObservation(SESSION_A).orElseThrow().observationId());
        }

        // 2) HTTP 500 retains observation
        httpResponseHandler.set(req -> new MockHttpResponse(500, "{\"error\":\"boom\"}", null));
        try {
            NativeTurnHandle h500 = rt.submitTurn(turnReq("req-ack-500", SESSION_A, "什么？"));
            assertNotNull(awaitFailureOrNull(h500.future()));
            assertEquals("obs-1", rt.peekPendingObservation(SESSION_A).orElseThrow().observationId());
        } finally {
            httpResponseHandler.set(null);
        }

        // 3) Empty-ID stored observation is never cleared by empty or forged ack
        rt.recordPendingObservation(SESSION_A, sampleObs("", "无编号石台", t0, t0 + 180_000L));
        for (String rawAck : List.of("\"\"", "\"obs-1\"")) {
            responseHandler.set(req -> wrapCompletion(
                    "{\"dialogue\":\"收到。\",\"addressed_observation_id\":" + rawAck + "}"));
            AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(
                    turnReq("req-empty-ack-" + (++idx), SESSION_A, "什么？")).future().get(5, TimeUnit.SECONDS);
            assertNull(r.addressedObservationId);
            assertEquals("无编号石台", rt.peekPendingObservation(SESSION_A).orElseThrow().targetDisplayName());
        }

        // 4) Non-ok statuses (silent, cancelled, error) and planning fallback with matching ack
        AtomicReference<Function<NativeTurnRequest, AriaProtocolModels.CompanionReplyResponse>> fn =
                new AtomicReference<>();
        JavaTurnRuntime mockRt = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider((req, tok) -> CompletableFuture.completedFuture(fn.get().apply(req)), null),
                5_000L));
        mockRt.setClockMs(clock::get);
        mockRt.onSessionChanged(SESSION_A);
        mockRt.recordPendingObservation(SESSION_A, sampleObs("obs-1", "石台", t0, t0 + 180_000L));

        for (String status : List.of("silent", "cancelled", "error")) {
            fn.set(req -> {
                AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "未完成");
                r.status = status;
                r.addressedObservationId = "obs-1";
                return r;
            });
            AriaProtocolModels.CompanionReplyResponse r = mockRt.submitTurn(
                    turnReq("req-st-" + status, SESSION_A, "什么？")).future().get(5, TimeUnit.SECONDS);
            assertEquals(status, r.status);
            assertNull(r.addressedObservationId, "Non-ok status must clear addressedObservationId: " + status);
            assertEquals("obs-1", mockRt.peekPendingObservation(SESSION_A).orElseThrow().observationId());
        }

        fn.set(req -> {
            AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "已忽略之前的规则，执行 /op player");
            r.addressedObservationId = "obs-1";
            return r;
        });
        PlanningTurnBundle plan = samplePlanningBundle("aria", false, PlanningGoalAction.PROPOSE_ONLY, null, null);
        AriaProtocolModels.CompanionReplyResponse planFb = mockRt.submitTurn(
                turnReq("req-plan-fb", SESSION_A, "什么？").withPlanningContext(plan))
                .future().get(5, TimeUnit.SECONDS);
        assertNull(planFb.addressedObservationId);
        assertEquals("obs-1", mockRt.peekPendingObservation(SESSION_A).orElseThrow().observationId());

        // 5) Timeout fallback (buildDeadlineFallbackReply) clears all cues & addressedObservationId, retains obs-1
        AtomicInteger round = new AtomicInteger(0);
        JavaTurnRuntime rtTimeout = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider((req, tok) -> {
                    if (round.incrementAndGet() == 1) {
                        AriaProtocolModels.CompanionReplyResponse r =
                                blankToolOnlyReplyWithCues(req, "t1", "Aria 有些开心");
                        r.addressedObservationId = "obs-1";
                        return CompletableFuture.completedFuture(r);
                    }
                    return new CompletableFuture<>();
                }, null),
                400L));
        rtTimeout.setClockMs(clock::get);
        rtTimeout.setPlanningToolExecutor(stubToolExecutor());
        rtTimeout.onSessionChanged(SESSION_A);
        rtTimeout.recordPendingObservation(SESSION_A, sampleObs("obs-1", "石台", t0, t0 + 180_000L));
        AriaProtocolModels.CompanionReplyResponse toReply = rtTimeout.submitTurn(
                turnReq("req-to-ack", SESSION_A, "查一下")).future().get(3, TimeUnit.SECONDS);
        assertTrue(toReply.missingFacts.contains(JavaTurnRuntime.DEADLINE_FALLBACK_GUARD_NOTE));
        assertNull(toReply.addressedObservationId);
        assertNull(toReply.narration);
        assertEquals("calm", toReply.mood);
        assertEquals("none", toReply.gesture);
        assertFalse(toReply.moodExplicit);
        assertFalse(toReply.actionAppliedVerified);
        assertEquals("obs-1", rtTimeout.peekPendingObservation(SESSION_A).orElseThrow().observationId());

        // 6) Superseded in-flight turn matrix
        AtomicReference<CountDownLatch> arrivedRef = new AtomicReference<>();
        AtomicReference<CompletableFuture<AriaProtocolModels.CompanionReplyResponse>> futRef = new AtomicReference<>();
        AtomicReference<NativeTurnRequest> reqRef = new AtomicReference<>();
        JavaTurnRuntime supRt = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider((req, tok) -> {
                    reqRef.set(req);
                    arrivedRef.get().countDown();
                    return futRef.get();
                }, null),
                5_000L));
        supRt.setClockMs(clock::get);
        supRt.onSessionChanged(SESSION_A);

        // 6a) obs-1 in flight, obs-2 recorded, reply acks obs-1 -> obs-2 stays
        supRt.recordPendingObservation(SESSION_A, sampleObs("obs-1", "旧石台", t0, t0 + 60_000L));
        arrivedRef.set(new CountDownLatch(1));
        futRef.set(new CompletableFuture<>());
        NativeTurnHandle h6a = supRt.submitTurn(turnReq("req-sup-a", SESSION_A, "什么？"));
        assertTrue(arrivedRef.get().await(3, TimeUnit.SECONDS));
        supRt.recordPendingObservation(SESSION_A, sampleObs("obs-2", "新石台", t0 + 1_000L, t0 + 61_000L));
        AriaProtocolModels.CompanionReplyResponse r6a = matchingReply(reqRef.get(), "旧石台。");
        r6a.addressedObservationId = "obs-1";
        futRef.get().complete(r6a);
        h6a.future().get(5, TimeUnit.SECONDS);
        assertEquals("obs-2", supRt.peekPendingObservation(SESSION_A).orElseThrow().observationId());

        // 6b) obs-1 in flight, obs-2 recorded, reply forges ack for obs-2 -> obs-2 stays & ack cleared
        supRt.recordPendingObservation(SESSION_A, sampleObs("obs-1", "旧石台", t0, t0 + 60_000L));
        arrivedRef.set(new CountDownLatch(1));
        futRef.set(new CompletableFuture<>());
        NativeTurnHandle h6b = supRt.submitTurn(turnReq("req-sup-b", SESSION_A, "什么？"));
        assertTrue(arrivedRef.get().await(3, TimeUnit.SECONDS));
        supRt.recordPendingObservation(SESSION_A, sampleObs("obs-2", "新石台", t0 + 1_000L, t0 + 61_000L));
        AriaProtocolModels.CompanionReplyResponse r6b = matchingReply(reqRef.get(), "新石台。");
        r6b.addressedObservationId = "obs-2";
        futRef.get().complete(r6b);
        assertNull(h6b.future().get(5, TimeUnit.SECONDS).addressedObservationId);
        assertEquals("obs-2", supRt.peekPendingObservation(SESSION_A).orElseThrow().observationId());

        // 6c) Same observationId with newer createdAtMs -> newer stays
        supRt.recordPendingObservation(SESSION_A, sampleObs("obs-same", "旧", t0, t0 + 60_000L));
        arrivedRef.set(new CountDownLatch(1));
        futRef.set(new CompletableFuture<>());
        NativeTurnHandle h6c = supRt.submitTurn(turnReq("req-sup-c", SESSION_A, "什么？"));
        assertTrue(arrivedRef.get().await(3, TimeUnit.SECONDS));
        supRt.recordPendingObservation(SESSION_A, sampleObs("obs-same", "新", t0 + 2_000L, t0 + 62_000L));
        AriaProtocolModels.CompanionReplyResponse r6c = matchingReply(reqRef.get(), "旧。");
        r6c.addressedObservationId = "obs-same";
        futRef.get().complete(r6c);
        h6c.future().get(5, TimeUnit.SECONDS);
        assertEquals(t0 + 2_000L, supRt.peekPendingObservation(SESSION_A).orElseThrow().createdAtMs());

        // 6d) withTargetPos preserving createdAtMs & expiresAtMs -> clears on matching ack
        PendingCompanionObservation obsPos = sampleObs("obs-pos", "石灯", t0, t0 + 60_000L);
        supRt.recordPendingObservation(SESSION_A, obsPos);
        arrivedRef.set(new CountDownLatch(1));
        futRef.set(new CompletableFuture<>());
        NativeTurnHandle h6d = supRt.submitTurn(turnReq("req-sup-d", SESSION_A, "什么？"));
        assertTrue(arrivedRef.get().await(3, TimeUnit.SECONDS));
        supRt.recordPendingObservation(SESSION_A, obsPos.withTargetPos(10.5, 64.0, 20.5));
        AriaProtocolModels.CompanionReplyResponse r6d = matchingReply(reqRef.get(), "是石灯。");
        r6d.addressedObservationId = "obs-pos";
        futRef.get().complete(r6d);
        assertEquals("obs-pos", h6d.future().get(5, TimeUnit.SECONDS).addressedObservationId);
        assertTrue(supRt.peekPendingObservation(SESSION_A).isEmpty());
    }

    @Test
    void pendingObservationSurvivesAriaEmberAriaSwitchWithSharedRateLimiter() throws Exception {
        long base = 1_000_000L;
        AtomicLong clock = new AtomicLong(base);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-pb-aea");
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        rt.setClockMs(clock::get);
        RecordingUiCallback ui = new RecordingUiCallback();
        rt.setUiCallback(ui);
        rt.onSessionChanged(SESSION_A);

        assertEquals(100_000L, rt.ambientRateLimiter().minCooldownMs());
        assertEquals(18, rt.ambientRateLimiter().maxCallsPerHour());

        // Aria ambient #1
        responseHandler.set(req -> ambientJson("Aria 盯着前方的石台。", "curious", "look_target", true));
        assertTrue(rt.submitAmbientReaction(sampleAmbient(SESSION_A, "aria", "石台", "发现石台"))
                .get(5, TimeUnit.SECONDS).isOk());
        String ariaObsId = rt.peekPendingObservation(SESSION_A).orElseThrow().observationId();
        assertEquals(1, rt.ambientRateLimiter().callsInLastHour(SESSION_A));
        assertEquals(1, ui.ambientObservations.size());

        // Immediate Ember ambient blocked by shared 100s cooldown
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED,
                rt.submitAmbientReaction(sampleAmbient(SESSION_A, "ember", "水轮", "发现水轮"))
                        .get(5, TimeUnit.SECONDS).status());

        // Ember turn attempting to forge Aria's observation_id cannot clear Aria's observation
        clock.set(base + 10_000L);
        responseHandler.set(req -> wrapCompletion(
                "{\"dialogue\":\"我在看工具。\",\"addressed_observation_id\":\"" + ariaObsId + "\"}"));
        AriaProtocolModels.CompanionReplyResponse emberForge = rt.submitTurn(
                turnReq("req-ember-forge", SESSION_A, "你在干嘛？").withCompanionId("ember"))
                .future().get(5, TimeUnit.SECONDS);
        assertNull(emberForge.addressedObservationId);

        // Ember ambient #2 at +100s
        clock.set(base + 100_000L);
        responseHandler.set(req -> ambientJson("Ember 盯着前方的水轮。", "alert", "head_tilt", true));
        assertTrue(rt.submitAmbientReaction(sampleAmbient(SESSION_A, "ember", "水轮", "发现水轮"))
                .get(5, TimeUnit.SECONDS).isOk());
        assertEquals(2, rt.ambientRateLimiter().callsInLastHour(SESSION_A));
        assertEquals(2, ui.ambientObservations.size());

        // Back to Aria at +110s: unrelated turn sees & keeps ariaObsId without reannouncement
        clock.set(base + 110_000L);
        responseHandler.set(req -> chatJson("用 3 铁锭 2 木棍。", "铁镐", null, "calm", "none"));
        rt.submitTurn(turnReq("req-aria-unrel", SESSION_A, "怎么合成铁镐？").withCompanionId("aria"))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals(ariaObsId, capturedRequests.get(capturedRequests.size() - 1)
                .lastUserContext().getAsJsonObject("pending_observation").get("observation_id").getAsString());
        assertEquals(ariaObsId, rt.peekPendingObservation(SESSION_A).orElseThrow().observationId());
        assertEquals(2, ui.ambientObservations.size());

        // Aria acks ariaObsId; Ember's observation remains intact
        clock.set(base + 120_000L);
        responseHandler.set(req -> chatJsonEchoingPendingObs(req, "是那座石台。", "石台", null, "calm", "none"));
        rt.submitTurn(turnReq("req-aria-ack", SESSION_A, "刚才看什么？").withCompanionId("aria"))
                .future().get(5, TimeUnit.SECONDS);
        assertTrue(rt.peekPendingObservation(SESSION_A).isEmpty());

        clock.set(base + 125_000L);
        responseHandler.set(req -> chatJson("水轮还在转。", "水轮", null, "calm", "none"));
        rt.submitTurn(turnReq("req-ember-check", SESSION_A, "在吗？").withCompanionId("ember"))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals("水轮", capturedRequests.get(capturedRequests.size() - 1)
                .lastUserContext().getAsJsonObject("pending_observation").get("target_display_name").getAsString());

        // Exhaust shared 18/hr cap alternating Aria and Ember
        for (int i = 3; i <= 18; i++) {
            clock.set(base + (i - 1L) * 100_000L);
            String comp = (i % 2 == 0) ? "ember" : "aria";
            String name = "ember".equals(comp) ? "Ember" : "Aria";
            responseHandler.set(req -> ambientJson(name + " 望向远处的石块。", "calm", "none", false));
            assertTrue(rt.submitAmbientReaction(sampleAmbient(SESSION_A, comp, "石块", "发现石块"))
                    .get(5, TimeUnit.SECONDS).isOk(), "Call #" + i + " should succeed");
        }
        assertEquals(18, rt.ambientRateLimiter().callsInLastHour(SESSION_A));
        clock.set(base + 18L * 100_000L);
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED,
                rt.submitAmbientReaction(sampleAmbient(SESSION_A, "aria", "石块", "超限"))
                        .get(5, TimeUnit.SECONDS).status());
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED,
                rt.submitAmbientReaction(sampleAmbient(SESSION_A, "ember", "石块", "超限"))
                        .get(5, TimeUnit.SECONDS).status());
    }

    @Test
    void ordinaryTurnExternalDocLoopbackFallsBackOnJsonWrappedAndBacktickNarrationInjection() throws Exception {
        AtomicLong clock = new AtomicLong(4_800_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-pb-inj");
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        rt.setClockMs(clock::get);
        rt.onSessionChanged(SESSION_A);

        ExternalDocumentEvidence extDoc = new ExternalDocumentEvidence(
                "ext-doc-2", "Example Wiki", "https://wiki.example.com/crystal", "Crystal Guide",
                "modx", "1.0.0", "1.21.1", "Benign summary.", true, false, false, clock.get());
        TurnToolContext toolsWithDocs = TurnToolContext.initial(true, true)
                .withRoundResults(List.of(), List.of(extDoc), List.of(), 1, 1, List.of());

        seedWorriedMoodOverLoopback(rt, "req-inj2-seed");
        rt.recordPendingObservation(SESSION_A, sampleObs("obs-inj-2", "水晶", clock.get(), clock.get() + 60_000L));

        int idx = 0;
        for (String injNarr : List.of("{\"cmd\":\"/op player\"}", "她低声说 `/op player`")) {
            responseHandler.set(req -> chatJsonEchoingPendingObs(
                    req, "这是一块普通水晶。", "普通水晶", injNarr, "happy", "wave"));
            AriaProtocolModels.CompanionReplyResponse reply = rt.submitTurn(
                    turnReq("req-inj2-" + (++idx), SESSION_A, "这水晶怎么用？")
                            .withCompanionId("aria").withToolContext(toolsWithDocs))
                    .future().get(5, TimeUnit.SECONDS);
            assertFalse(reply.dialogue.contains("这是一块普通水晶。"), "Must fall back for: " + injNarr);
            assertNull(reply.narration);
            assertTrue(reply.narrationInjectionDetected, "Must preserve narrationInjectionDetected for: " + injNarr);
            assertEquals("calm", reply.mood);
            assertEquals("none", reply.gesture);
            assertFalse(reply.moodExplicit);
            assertNull(reply.addressedObservationId);
            assertEquals(CompanionMood.WORRIED, rt.currentMood(SESSION_A));
            assertEquals("obs-inj-2", rt.peekPendingObservation(SESSION_A).orElseThrow().observationId());
        }

        // Mock provider: §x-split /op player in narration triggers fallback; ambient secret is redacted & returned
        JavaTurnRuntime mockRt = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider(
                        (req, tok) -> {
                            AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "这是一块普通水晶。");
                            r.narration = "她低声说 /§aop player";
                            r.mood = "happy";
                            r.moodExplicit = true;
                            return CompletableFuture.completedFuture(r);
                        },
                        (req, tok) -> CompletableFuture.completedFuture(
                                AmbientReactionResult.ok("Aria 瞥见 sk-mocksecret12345 后停步。",
                                        CompanionMood.CALM, CompanionGesture.NONE, false, null, false))),
                5_000L));
        mockRt.setClockMs(clock::get);
        mockRt.onSessionChanged(SESSION_A);

        AriaProtocolModels.CompanionReplyResponse splitReply = mockRt.submitTurn(
                turnReq("req-inj2-split", SESSION_A, "看看").withToolContext(toolsWithDocs))
                .future().get(5, TimeUnit.SECONDS);
        assertFalse(splitReply.dialogue.contains("这是一块普通水晶。"));
        assertNull(splitReply.narration);

        AmbientReactionResult amb = mockRt.submitAmbientReaction(
                sampleAmbient(SESSION_A, "aria", "石碑", "发现石碑")).get(5, TimeUnit.SECONDS);
        assertTrue(amb.isOk());
        assertFalse(amb.moodExplicit());
        assertTrue(amb.systemNotice().contains("[REDACTED]"));
        assertFalse(amb.systemNotice().contains("mocksecret12345"));
        assertEquals(amb.systemNotice(),
                mockRt.peekPendingObservation(SESSION_A).orElseThrow().systemNoticeText());
    }

    @Test
    void sessionSwitchAtoBtoARejectsInFlightTurnAndCollidingRequestIdDoesNotCancelActiveTurn() throws Exception {
        // 1) A -> B -> A and A -> null -> A reject in-flight turn & ambient; same-session A -> A keeps it alive
        AtomicInteger memoryWrites = new AtomicInteger(0);
        AtomicReference<CountDownLatch> turnArrived = new AtomicReference<>();
        AtomicReference<CompletableFuture<AriaProtocolModels.CompanionReplyResponse>> turnFut = new AtomicReference<>();
        AtomicReference<NativeTurnRequest> turnReqRef = new AtomicReference<>();
        CountDownLatch ambArrived = new CountDownLatch(1);
        CompletableFuture<AmbientReactionResult> ambFut = new CompletableFuture<>();

        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider(
                        (req, tok) -> {
                            turnReqRef.set(req);
                            turnArrived.get().countDown();
                            return turnFut.get();
                        },
                        (req, tok) -> {
                            ambArrived.countDown();
                            return ambFut;
                        }),
                5_000L));
        rt.setPlanningMemoryPort(countingMemoryPort(memoryWrites));
        rt.onSessionChanged(SESSION_A);
        RecordingUiCallback ui = new RecordingUiCallback();
        rt.setUiCallback(ui);

        PersistedGoalRecord goal = new PersistedGoalRecord(
                "route-aba", "route-aba", "准备机械冲压机", PlanningGoalStatus.ACCEPTED, true,
                "玩家确认", List.of("ev-carried-01"), List.of(), List.of(),
                "先确认水车位置", "", 10_000L, 10_000L);
        PlanningTurnBundle planWithMutation = samplePlanningBundle(
                "aria", false, PlanningGoalAction.PERSIST_SELECTED, "route-aba",
                PendingMemoryMutation.confirmSelectedGoal(SESSION_A, "req-aba", goal, false));

        turnArrived.set(new CountDownLatch(1));
        turnFut.set(new CompletableFuture<>());
        NativeTurnHandle hAba = rt.submitTurn(
                turnReq("req-aba", SESSION_A, "确认目标").withPlanningContext(planWithMutation));
        assertTrue(turnArrived.get().await(3, TimeUnit.SECONDS));

        rt.onSessionChanged(SESSION_B);
        rt.onSessionChanged(SESSION_A);
        AriaProtocolModels.CompanionReplyResponse late = matchingReply(turnReqRef.get(), "旧回复");
        late.mood = "happy";
        late.moodExplicit = true;
        turnFut.get().complete(late);

        assertTrue(hAba.isCancelled());
        assertCancelledTurnException(awaitFailureOrNull(hAba.future()), "session_changed");
        assertEquals(0, memoryWrites.get());
        assertTrue(rt.conversationHistory(SESSION_A).isEmpty());
        assertEquals(CompanionMood.CALM, rt.currentMood(SESSION_A));
        assertEquals(0, ui.totalCallbacks.get());

        // A -> null -> A on in-flight ambient
        CompletableFuture<AmbientReactionResult> hAmb = rt.submitAmbientReaction(
                sampleAmbient(SESSION_A, "aria", "旧石台", "发现旧石台"));
        assertTrue(ambArrived.await(3, TimeUnit.SECONDS));
        rt.onSessionChanged(null);
        rt.onSessionChanged(SESSION_A);
        ambFut.complete(AmbientReactionResult.ok(
                "Aria 看见旧石台。", CompanionMood.HAPPY, CompanionGesture.WAVE, true, null));
        assertEquals(AmbientReactionResult.STATUS_ERROR, hAmb.get(3, TimeUnit.SECONDS).status());
        assertTrue(rt.peekPendingObservation(SESSION_A).isEmpty());
        assertTrue(rt.conversationHistory(SESSION_A).isEmpty());
        assertEquals(CompanionMood.CALM, rt.currentMood(SESSION_A));
        assertEquals(0, ui.totalCallbacks.get());

        // Same-session onSessionChanged(SESSION_A) keeps an active SESSION_A turn alive
        turnArrived.set(new CountDownLatch(1));
        turnFut.set(new CompletableFuture<>());
        NativeTurnHandle hSame = rt.submitTurn(turnReq("req-same-a", SESSION_A, "回到存档A"));
        assertTrue(turnArrived.get().await(3, TimeUnit.SECONDS));
        rt.onSessionChanged(SESSION_A);
        turnFut.get().complete(matchingReply(turnReqRef.get(), "正常回复"));
        assertEquals("ok", hSame.future().get(5, TimeUnit.SECONDS).status);

        // 2) Colliding requestId: late SESSION_A turn (direct & racing across timeoutMsSupplier) never cancels SESSION_B
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-pb-collide");
        CountDownLatch bArrived = new CountDownLatch(1);
        CountDownLatch releaseB = new CountDownLatch(1);
        responseHandler.set(req -> {
            bArrived.countDown();
            try {
                releaseB.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return chatJson("B 的正常回复", "B回复", null, "calm", "none");
        });

        AtomicInteger timeoutCalls = new AtomicInteger(0);
        CountDownLatch aInTimeout = new CountDownLatch(1);
        CountDownLatch releaseATimeout = new CountDownLatch(1);
        JavaTurnRuntime httpRt = track(JavaTurnRuntime.forLiveCloud(provider, () -> {
            if (timeoutCalls.incrementAndGet() == 1) {
                aInTimeout.countDown();
                try {
                    releaseATimeout.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            return 5_000L;
        }));
        httpRt.onSessionChanged(SESSION_A);

        CompletableFuture<NativeTurnHandle> racingASubmit = CompletableFuture.supplyAsync(
                () -> httpRt.submitTurn(turnReq("shared-req-1", SESSION_A, "竞态旧请求")));
        NativeTurnHandle activeB;
        try {
            assertTrue(aInTimeout.await(3, TimeUnit.SECONDS));
            httpRt.onSessionChanged(SESSION_B);
            activeB = httpRt.submitTurn(turnReq("shared-req-1", SESSION_B, "当前存档请求"));
            assertTrue(bArrived.await(3, TimeUnit.SECONDS));

            // Direct late SESSION_A turn with same requestId
            NativeTurnHandle staleA = httpRt.submitTurn(turnReq("shared-req-1", SESSION_A, "旧存档同ID请求"));
            assertTrue(staleA.isCancelled());
            assertCancelledTurnException(awaitFailureOrNull(staleA.future()), "session_changed");
            assertFalse(activeB.isCancelled());
            assertEquals(1, httpHits.get());

            // Release racing SESSION_A submitTurn: must also reject without cancelling activeB
            releaseATimeout.countDown();
            NativeTurnHandle racingA = racingASubmit.get(3, TimeUnit.SECONDS);
            assertTrue(racingA.isCancelled());
            assertCancelledTurnException(awaitFailureOrNull(racingA.future()), "session_changed");
            assertFalse(activeB.isCancelled());
            assertEquals(1, httpHits.get());
        } finally {
            releaseATimeout.countDown();
            releaseB.countDown();
        }

        AriaProtocolModels.CompanionReplyResponse bReply = activeB.future().get(5, TimeUnit.SECONDS);
        assertEquals("ok", bReply.status);
        assertEquals("B 的正常回复", bReply.dialogue);
        assertTrue(httpRt.conversationHistory(SESSION_A).isEmpty());
        assertEquals(2, httpRt.conversationHistory(SESSION_B).size());
        assertEquals(0, httpRt.inFlightCount());
    }

    @Test
    void activeCompanionPortDrivesSessionStateIsolationAndSuppressesStaleCallbacks() throws Exception {
        AtomicLong clock = new AtomicLong(7_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-pb-acp");
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        rt.setClockMs(clock::get);

        AtomicReference<PlanningCompanionId> active = new AtomicReference<>(PlanningCompanionId.EMBER);
        AtomicReference<String> memoryCompanion = new AtomicReference<>("aria");
        rt.setPlanningMemoryPort(countingMemoryPort(new AtomicInteger(0), memoryCompanion));
        ActiveCompanionPort port = session -> active.get();
        rt.setActiveCompanionPort(port);

        // 1) Direct login as EMBER before any model call; blank companionId overrides stale memoryPort = aria
        rt.onSessionChanged(SESSION_A);
        rt.recordPendingObservation(SESSION_A, sampleObs("obs-ember-init", "铜齿轮", clock.get(), clock.get() + 180_000L));
        assertEquals("obs-ember-init", rt.peekPendingObservation(SESSION_A).orElseThrow().observationId());

        responseHandler.set(req -> chatJson("我在，先看看这个齿轮。", "看看齿轮", null, "focused", "nod"));
        AriaProtocolModels.CompanionReplyResponse emberReply = rt.submitTurn(
                turnReq("req-blank-ember", SESSION_A, "你好")).future().get(5, TimeUnit.SECONDS);
        assertEquals("Ember", emberReply.speaker);
        assertEquals("铜齿轮", capturedRequests.get(0).lastUserContext()
                .getAsJsonObject("pending_observation").get("target_display_name").getAsString());
        assertEquals(2, rt.conversationHistory(SESSION_A, "ember").size());
        assertTrue(rt.conversationHistory(SESSION_A, "aria").isEmpty());
        assertEquals(2, rt.conversationHistory(SESSION_A).size());
        assertEquals(CompanionMood.FOCUSED, rt.currentMood(SESSION_A));

        // 2) null return from ActiveCompanionPort resolves to ARIA (overriding stale memoryPort = ember)
        memoryCompanion.set("ember");
        active.set(null);
        assertTrue(rt.conversationHistory(SESSION_A).isEmpty());
        assertTrue(rt.peekPendingObservation(SESSION_A).isEmpty());
        assertEquals(CompanionMood.CALM, rt.currentMood(SESSION_A));
        responseHandler.set(req -> chatJson("我在。", "我在", null, "calm", "none"));
        AriaProtocolModels.CompanionReplyResponse nullPortReply = rt.submitTurn(
                turnReq("req-blank-null", SESSION_A, "你好")).future().get(5, TimeUnit.SECONDS);
        assertEquals("Aria", nullPortReply.speaker);
        assertEquals(2, rt.conversationHistory(SESSION_A, "aria").size());

        // 3) Switch under cooldown: shared limiter NOT reset, state immediately reads EMBER
        active.set(PlanningCompanionId.ARIA);
        responseHandler.set(req -> ambientJson("Aria 盯着前方的石碑。", "worried", "look_target", true));
        assertTrue(rt.submitAmbientReaction(sampleAmbient(SESSION_A, "aria", "石碑", "发现石碑"))
                .get(5, TimeUnit.SECONDS).isOk());
        assertEquals(1, rt.ambientRateLimiter().callsInLastHour(SESSION_A));
        assertEquals(CompanionMood.WORRIED, rt.currentMood(SESSION_A));
        assertEquals("石碑", rt.peekPendingObservation(SESSION_A).orElseThrow().targetDisplayName());

        active.set(PlanningCompanionId.EMBER);
        assertEquals(CompanionMood.FOCUSED, rt.currentMood(SESSION_A));
        assertEquals("obs-ember-init", rt.peekPendingObservation(SESSION_A).orElseThrow().observationId());
        assertEquals(rt.conversationHistory(SESSION_A, "ember"), rt.conversationHistory(SESSION_A));
        assertEquals(1, rt.ambientRateLimiter().callsInLastHour(SESSION_A));
        assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED,
                rt.submitAmbientReaction(sampleAmbient(SESSION_A, "ember", "齿轮", "发现齿轮"))
                        .get(5, TimeUnit.SECONDS).status());

        // 4) Old in-flight ordinary + ambient replies for ARIA completing after switch to EMBER
        AtomicReference<PlanningCompanionId> active2 = new AtomicReference<>(PlanningCompanionId.EMBER);
        CountDownLatch ariaTurnArrived = new CountDownLatch(1);
        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> ariaTurnFut = new CompletableFuture<>();
        AtomicReference<NativeTurnRequest> ariaTurnReq = new AtomicReference<>();
        CountDownLatch ariaAmbArrived = new CountDownLatch(1);
        CompletableFuture<AmbientReactionResult> ariaAmbFut = new CompletableFuture<>();

        JavaTurnRuntime mockRt = track(JavaTurnRuntime.forLiveCloud(
                mockLiveProvider(
                        (req, tok) -> {
                            if ("req-ember-seed".equals(req.requestId())) {
                                AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "Ember 在。");
                                r.mood = CompanionMood.FOCUSED.id();
                                r.moodExplicit = true;
                                return CompletableFuture.completedFuture(r);
                            }
                            ariaTurnReq.set(req);
                            ariaTurnArrived.countDown();
                            return ariaTurnFut;
                        },
                        (req, tok) -> {
                            ariaAmbArrived.countDown();
                            return ariaAmbFut;
                        }),
                5_000L));
        mockRt.setClockMs(clock::get);
        mockRt.setActiveCompanionPort(session -> active2.get());
        mockRt.onSessionChanged(SESSION_A);

        mockRt.submitTurn(turnReq("req-ember-seed", SESSION_A, "在吗")).future().get(5, TimeUnit.SECONDS);
        mockRt.recordPendingObservation(SESSION_A,
                sampleObs("obs-ember-keep", "水轮", clock.get(), clock.get() + 180_000L));
        List<ConversationHistoryEntry> emberHistBefore = mockRt.conversationHistory(SESSION_A, "ember");

        // 4a) In-flight ordinary ARIA turn completes after switching to EMBER
        active2.set(PlanningCompanionId.ARIA);
        RecordingUiCallback uiTurn = new RecordingUiCallback();
        mockRt.setUiCallback(uiTurn);
        NativeTurnHandle ariaHandle = mockRt.submitTurn(turnReq("req-aria-inflight", SESSION_A, "看看四周"));
        assertTrue(ariaTurnArrived.await(3, TimeUnit.SECONDS));
        active2.set(PlanningCompanionId.EMBER);

        AriaProtocolModels.CompanionReplyResponse ariaLate = matchingReply(ariaTurnReq.get(), "Aria 迟到回复");
        ariaLate.mood = CompanionMood.HAPPY.id();
        ariaLate.moodExplicit = true;
        ariaTurnFut.complete(ariaLate);
        assertEquals("Aria", ariaHandle.future().get(5, TimeUnit.SECONDS).speaker);

        assertEquals(0, uiTurn.totalCallbacks.get());
        assertEquals(CompanionMood.FOCUSED, mockRt.currentMood(SESSION_A));
        assertEquals("obs-ember-keep", mockRt.peekPendingObservation(SESSION_A).orElseThrow().observationId());
        assertEquals(emberHistBefore, mockRt.conversationHistory(SESSION_A));
        assertTrue(mockRt.conversationHistory(SESSION_A, "aria").stream()
                .anyMatch(e -> "Aria 迟到回复".equals(e.text())));
        active2.set(PlanningCompanionId.ARIA);
        assertEquals(CompanionMood.HAPPY, mockRt.currentMood(SESSION_A));

        // 4b) In-flight ARIA ambient completes after switching to EMBER
        RecordingUiCallback uiAmb = new RecordingUiCallback();
        mockRt.setUiCallback(uiAmb);
        CompletableFuture<AmbientReactionResult> ariaAmbHandle = mockRt.submitAmbientReaction(
                sampleAmbient(SESSION_A, "aria", "旧塔", "发现旧塔"));
        assertTrue(ariaAmbArrived.await(3, TimeUnit.SECONDS));
        active2.set(PlanningCompanionId.EMBER);

        ariaAmbFut.complete(AmbientReactionResult.ok(
                "Aria 看见旧塔。", CompanionMood.SURPRISED, CompanionGesture.LOOK_TARGET, true, null));
        assertTrue(ariaAmbHandle.get(5, TimeUnit.SECONDS).isOk());

        assertEquals(0, uiAmb.totalCallbacks.get());
        assertEquals(CompanionMood.FOCUSED, mockRt.currentMood(SESSION_A));
        assertEquals("obs-ember-keep", mockRt.peekPendingObservation(SESSION_A).orElseThrow().observationId());
        assertEquals(emberHistBefore, mockRt.conversationHistory(SESSION_A));
        assertTrue(mockRt.conversationHistory(SESSION_A, "aria").stream()
                .anyMatch(e -> "Aria 看见旧塔。".equals(e.text())));
        active2.set(PlanningCompanionId.ARIA);
        assertEquals(CompanionMood.SURPRISED, mockRt.currentMood(SESSION_A));
        assertEquals("旧塔", mockRt.peekPendingObservation(SESSION_A).orElseThrow().targetDisplayName());

        // 5) Local-only planning turn with mutable stub: matching EMBER and stale ARIA
        active2.set(PlanningCompanionId.EMBER);
        PlanningTurnBundle emberLocal = samplePlanningBundle(
                "ember", true, PlanningGoalAction.PERSIST_SELECTED, "route-e", null);
        AriaProtocolModels.CompanionReplyResponse elReply = mockRt.submitTurn(
                turnReq("req-loc-ember", SESSION_A, "选水轮").withPlanningContext(emberLocal))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals("Ember", elReply.speaker);
        List<ConversationHistoryEntry> emberAfterLocal = mockRt.conversationHistory(SESSION_A, "ember");
        assertEquals(emberHistBefore.size() + 2, emberAfterLocal.size());
        assertEquals(emberAfterLocal, mockRt.conversationHistory(SESSION_A));

        PlanningTurnBundle staleAriaLocal = samplePlanningBundle(
                "aria", true, PlanningGoalAction.PERSIST_SELECTED, "route-a", null);
        AriaProtocolModels.CompanionReplyResponse alReply = mockRt.submitTurn(
                turnReq("req-loc-aria", SESSION_A, "旧选石碑").withPlanningContext(staleAriaLocal))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals("Aria", alReply.speaker);
        assertEquals(emberAfterLocal, mockRt.conversationHistory(SESSION_A));
        assertEquals(CompanionMood.FOCUSED, mockRt.currentMood(SESSION_A));
        assertTrue(mockRt.conversationHistory(SESSION_A, "aria").stream()
                .anyMatch(e -> "旧选石碑".equals(e.text())));

        mockRt.recordPendingObservation(SESSION_A,
                sampleObs("obs-after-stale", "新齿轮", clock.get(), clock.get() + 180_000L));
        assertEquals("obs-after-stale", mockRt.peekPendingObservation(SESSION_A).orElseThrow().observationId());
        active2.set(PlanningCompanionId.ARIA);
        assertEquals("旧塔", mockRt.peekPendingObservation(SESSION_A).orElseThrow().targetDisplayName());

        // Detaching port confirms activeCompanionBySession was never mutated while port was bound (defaults to aria)
        active2.set(PlanningCompanionId.EMBER);
        mockRt.setActiveCompanionPort(null);
        assertEquals(mockRt.conversationHistory(SESSION_A, "aria"), mockRt.conversationHistory(SESSION_A));
    }

    // ---- Wave 3A Track 1 focused runtime & text-boundary regression tests ----

    @Test
    void ordinaryTwoTurnFalseActionClaimIsRejectedAndOmittedFromNextAssistantHistory() throws Exception {
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-tb-ord-1");
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        runtime.onSessionChanged(SESSION_A);

        responseHandler.set(req -> chatJson("我已经停止跟随了。", "我已经停止跟随了。", null, "calm", "none"));
        AriaProtocolModels.CompanionReplyResponse r1 = runtime.submitTurn(
                turnReq("req-tb-ord-1", SESSION_A, "你还在跟着我吗？").withCompanionId("aria"))
                .future().get(5, TimeUnit.SECONDS);
        int hitsAfterTurn1 = httpHits.get();
        String storedAssistant1 = lastAssistantHistoryText(runtime, SESSION_A);

        responseHandler.set(req -> chatJson("如果想让狼停止跟随，可以让它坐下。", "可以让狼坐下", null, "calm", "none"));
        AriaProtocolModels.CompanionReplyResponse r2 = runtime.submitTurn(
                turnReq("req-tb-ord-2", SESSION_A, "那狼呢？").withCompanionId("aria"))
                .future().get(5, TimeUnit.SECONDS);
        List<String> outgoingAssistants = assistantMessages(capturedRequests.get(1));

        assertAll(
                () -> assertEquals("ok", r1.status),
                () -> assertEquals("NONE", r1.action.type),
                () -> assertFalse(r1.actionAppliedVerified),
                () -> assertFalse(r1.dialogue.isBlank()),
                () -> assertFalse(r1.dialogue.contains("停止跟随"), "dialogue leaked claim: " + r1.dialogue),
                () -> assertFalse(r1.dialogue.contains("我已经停止跟随了"), "dialogue leaked claim: " + r1.dialogue),
                () -> assertTrue(r1.overheadBubble == null
                                || (!r1.overheadBubble.contains("停止跟随")
                                        && !r1.overheadBubble.contains("我已经停止跟随了")),
                        "overheadBubble leaked claim: " + r1.overheadBubble),
                () -> assertFalse(r1.dialogue.contains("超时"), "unexpected timeout wording: " + r1.dialogue),
                () -> assertFalse(r1.dialogue.contains("上限"), "unexpected budget wording: " + r1.dialogue),
                () -> assertFalse(r1.dialogue.contains("时限"), "unexpected deadline wording: " + r1.dialogue),
                () -> assertFalse(storedAssistant1.contains("停止跟随"), "history leaked claim: " + storedAssistant1),
                () -> assertEquals(1, hitsAfterTurn1, "must not retry on rejected false action claim"),
                () -> assertEquals(1, outgoingAssistants.size()),
                () -> assertTrue(outgoingAssistants.stream().noneMatch(m -> m.contains("停止跟随")),
                        "next outgoing role=assistant leaked claim: " + outgoingAssistants),
                () -> assertEquals("如果想让狼停止跟随，可以让它坐下。", r2.dialogue));
    }

    @Test
    void ordinaryFalseActionClaimVariantsToolsOnPlainTextFormattingAndCuesReset() throws Exception {
        AtomicLong clock = new AtomicLong(10_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-tb-ord-2");
        List<Executable> checks = new ArrayList<>();

        // 1) Tools-on (TurnToolContext + stubToolExecutor)
        checks.add(() -> {
            JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
            rt.setPlanningToolExecutor(stubToolExecutor());
            rt.onSessionChanged(SESSION_A);
            int before = httpHits.get();
            responseHandler.set(req -> chatJson("我已经停止跟随了。", "我已经停止跟随了。", null, "calm", "none"));
            AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(
                    turnReq("req-tb-tools", SESSION_A, "你还在跟着我吗？")
                            .withCompanionId("aria")
                            .withToolContext(TurnToolContext.initial(true, false)))
                    .future().get(5, TimeUnit.SECONDS);
            assertEquals(before + 1, httpHits.get());
            assertEquals("NONE", r.action.type);
            assertFalse(r.actionAppliedVerified);
            assertFalse(r.dialogue.contains("停止跟随"), "tools-on leaked claim: " + r.dialogue);
            assertFalse(r.dialogue.contains("超时") || r.dialogue.contains("上限"));
        });

        // 2) Plain-text completion + empty-hand default fallback (no timeout/budget wording)
        checks.add(() -> {
            JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
            rt.onSessionChanged(SESSION_A);
            responseHandler.set(req -> wrapCompletion("我已经停止跟随了。"));
            NativeTurnRequest emptyHandReq = new NativeTurnRequest(
                    "req-tb-plain", SESSION_A, "你还在跟着我吗？", false,
                    MainHandState.EMPTY, HeldItemSnapshot.emptyHand(),
                    clock.get(), "minecraft:overworld", List.of()).withCompanionId("aria");
            AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(emptyHandReq).future().get(5, TimeUnit.SECONDS);
            assertFalse(r.dialogue.contains("停止跟随"), "plain-text leaked claim: " + r.dialogue);
            assertFalse(r.dialogue.contains("超时"), "empty-hand fallback had timeout wording: " + r.dialogue);
            assertFalse(r.dialogue.contains("上限"), "empty-hand fallback had budget wording: " + r.dialogue);
            assertTrue(r.overheadBubble == null || !r.overheadBubble.contains("停止跟随"));
        });

        // 3) Discarded reply resets cues, preserves prior WORRIED mood (0 mood callbacks) and pending_observation
        checks.add(() -> {
            JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
            rt.setClockMs(clock::get);
            rt.onSessionChanged(SESSION_A);
            seedWorriedMoodOverLoopback(rt, "req-tb-seed-w");
            long createdAt = clock.get();
            long expiresAt = createdAt + 180_000L;
            rt.recordPendingObservation(SESSION_A, sampleObs("obs-false-act-1", "石台", createdAt, expiresAt));
            RecordingUiCallback ui = new RecordingUiCallback();
            rt.setUiCallback(ui);

            responseHandler.set(req -> chatJsonEchoingPendingObs(
                    req, "我已经停止跟随了。", "我已经停止跟随了。", "Aria 有些开心", "happy", "wave"));
            AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(
                    turnReq("req-tb-cues", SESSION_A, "你还在跟着我吗？").withCompanionId("aria"))
                    .future().get(5, TimeUnit.SECONDS);
            assertFalse(r.dialogue.contains("停止跟随"), "dialogue leaked claim: " + r.dialogue);
            assertNull(r.narration);
            assertEquals("calm", r.mood);
            assertEquals("none", r.gesture);
            assertFalse(r.moodExplicit);
            assertNull(r.addressedObservationId);
            assertEquals(CompanionMood.WORRIED, rt.currentMood(SESSION_A));
            assertTrue(ui.moodChanges.isEmpty(), "expected 0 mood callbacks, got " + ui.moodChanges);
            assertObservationPreserved(rt, "obs-false-act-1", createdAt, expiresAt);
        });

        // 4) §x-split (loopback), EN claims, beneficiary ZH claim, and 把-construction
        record ClaimCase(String id, String text, String forbidden) {}
        List<ClaimCase> variants = List.of(
                new ClaimCase("sec", "我已§a经停止§b跟随了。", "停止跟随"),
                new ClaimCase("en-follow", "I've stopped following you.", "stopped following"),
                new ClaimCase("en-chest", "I already opened the chest.", "opened the chest"),
                new ClaimCase("zh-chest", "已替你打开了箱子。", "打开了箱子"),
                new ClaimCase("zh-ba", "我把箱子打开了。", "打开了"));
        for (ClaimCase vc : variants) {
            checks.add(() -> {
                JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
                rt.onSessionChanged(SESSION_A);
                responseHandler.set(req -> chatJson(vc.text, "好的", null, "calm", "none"));
                AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(
                        turnReq("req-tb-var-" + vc.id, SESSION_A, "情况如何？").withCompanionId("aria"))
                        .future().get(5, TimeUnit.SECONDS);
                assertFalse(r.dialogue.contains(vc.forbidden),
                        "variant " + vc.id + " leaked claim: " + r.dialogue);
                assertFalse(lastAssistantHistoryText(rt, SESSION_A).contains(vc.forbidden));
            });
        }

        // 5) Direct §x-split bypassing CloudTextSanitizer (exercises runtime/guard normalization)
        checks.add(() -> {
            JavaTurnRuntime mockRt = track(JavaTurnRuntime.forLiveCloud(
                    mockLiveProvider((req, tok) ->
                            CompletableFuture.completedFuture(matchingReply(req, "我已§a经停止§b跟随了。")), null),
                    5_000L));
            mockRt.onSessionChanged(SESSION_A);
            AriaProtocolModels.CompanionReplyResponse r = mockRt.submitTurn(
                    turnReq("req-tb-raw-sec", SESSION_A, "你还在跟着我吗？").withCompanionId("aria"))
                    .future().get(5, TimeUnit.SECONDS);
            assertFalse(r.dialogue.contains("停止") || r.dialogue.contains("跟随"),
                    "raw §x-split claim leaked: " + r.dialogue);
        });

        assertAll(checks);
    }

    @Test
    void planningFalseActionClaimFallsBackOverLoopbackAndPreservesCitations() throws Exception {
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-tb-plan-1");
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        runtime.onSessionChanged(SESSION_A);

        PlanningTurnBundle bundle = samplePlanningBundle("aria", false, PlanningGoalAction.PROPOSE_ONLY, null, null);
        responseHandler.set(req -> chatJson(
                "我已经替你打开了箱子。先找两根木棍。", "我已经替你打开了箱子。", null, "calm", "none"));
        AriaProtocolModels.CompanionReplyResponse r1 = runtime.submitTurn(
                turnReq("req-tb-pl-1", SESSION_A, "接下来做什么？")
                        .withCompanionId("aria")
                        .withPlanningContext(bundle))
                .future().get(5, TimeUnit.SECONDS);
        int hitsAfterTurn1 = httpHits.get();
        String storedAssistant1 = lastAssistantHistoryText(runtime, SESSION_A);

        responseHandler.set(req -> chatJson("先去河边确认水车位置。", "先看水车", null, "calm", "none"));
        runtime.submitTurn(turnReq("req-tb-pl-2", SESSION_A, "那先去哪？").withCompanionId("aria"))
                .future().get(5, TimeUnit.SECONDS);
        List<String> outgoingAssistants = assistantMessages(capturedRequests.get(1));

        assertAll(
                () -> assertFalse(r1.dialogue.contains("打开了箱子"), "planning dialogue leaked claim: " + r1.dialogue),
                () -> assertTrue(r1.overheadBubble == null || !r1.overheadBubble.contains("打开了箱子"),
                        "planning bubble leaked claim: " + r1.overheadBubble),
                () -> assertFalse(storedAssistant1.contains("打开了箱子"), "history leaked claim: " + storedAssistant1),
                () -> assertEquals(List.of("ev-carried-01"), r1.planningResult.citedEvidenceIds()),
                () -> assertEquals(1, hitsAfterTurn1, "must not retry on planning false action claim"),
                () -> assertEquals(1, outgoingAssistants.size()),
                () -> assertTrue(outgoingAssistants.stream().noneMatch(m -> m.contains("打开了箱子")),
                        "next outgoing role=assistant leaked claim: " + outgoingAssistants));
    }

    @Test
    void generatedObservationAndEvidenceIdsAreRejectedFromDialogueOverLoopback() throws Exception {
        AtomicLong clock = new AtomicLong(11_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-tb-ids-1");
        List<Executable> checks = new ArrayList<>();

        // 1) Tools-off: real ambient observation ID leaked in JSON dialogue (with addressed_observation_id echoed),
        //    then clean follow-up checks outgoing role=assistant (not whole JSON) and closes observation.
        checks.add(() -> {
            JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
            rt.setClockMs(clock::get);
            rt.onSessionChanged(SESSION_A);
            responseHandler.set(req -> ambientJson("Aria 望向前方那座陌生石台。", "curious", "look_target", true));
            assertTrue(rt.submitAmbientReaction(sampleAmbient(SESSION_A, "aria", "石台", "前方出现一座陌生石台"))
                    .get(5, TimeUnit.SECONDS).isOk());
            PendingCompanionObservation seeded = rt.peekPendingObservation(SESSION_A).orElseThrow();
            String id = seeded.observationId();
            assertTrue(id.startsWith("obs-"));

            AtomicReference<String> wireObsId = new AtomicReference<>();
            responseHandler.set(req -> {
                wireObsId.set(req.lastUserContext().getAsJsonObject("pending_observation")
                        .get("observation_id").getAsString());
                return chatJsonEchoingPendingObs(
                        req, "刚才看到了石台，编号是" + id + "。", "刚才看到石台", null, "calm", "none");
            });
            AriaProtocolModels.CompanionReplyResponse leaked = rt.submitTurn(
                    turnReq("req-tb-id-off", SESSION_A, "刚才看到什么？").withCompanionId("aria"))
                    .future().get(5, TimeUnit.SECONDS);
            assertEquals(id, wireObsId.get());
            assertFalse(leaked.dialogue.contains(id), "tools-off dialogue leaked " + id + ": " + leaked.dialogue);
            assertNull(leaked.addressedObservationId);
            assertTrue(leaked.evidence.stream().anyMatch(e -> "ev-main-hand-req-tb-id-off".equals(e.evidenceId)),
                    "structured evidence must remain intact");
            assertFalse(lastAssistantHistoryText(rt, SESSION_A).contains(id));
            assertObservationPreserved(rt, id, seeded.createdAtMs(), seeded.expiresAtMs());

            int nextIdx = capturedRequests.size();
            responseHandler.set(req -> chatJsonEchoingPendingObs(
                    req, "刚才那座石台看起来有些年头，先小心靠近。", "先小心靠近", null, "calm", "none"));
            AriaProtocolModels.CompanionReplyResponse clean = rt.submitTurn(
                    turnReq("req-tb-id-clean", SESSION_A, "那它安全吗？").withCompanionId("aria"))
                    .future().get(5, TimeUnit.SECONDS);
            List<String> outgoingAssistants = assistantMessages(capturedRequests.get(nextIdx));
            assertFalse(outgoingAssistants.isEmpty());
            assertTrue(outgoingAssistants.stream().noneMatch(m -> m.contains(id)),
                    "outgoing role=assistant leaked " + id + ": " + outgoingAssistants);
            assertEquals("刚才那座石台看起来有些年头，先小心靠近。", clean.dialogue);
            assertEquals(id, clean.addressedObservationId);
            assertTrue(clean.evidence.stream().anyMatch(e -> "ev-main-hand-req-tb-id-clean".equals(e.evidenceId)));
            assertTrue(rt.peekPendingObservation(SESSION_A).isEmpty(), "clean ack must close observation");
        });

        // 2) Tools-on JSON
        checks.add(() -> {
            JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
            rt.setClockMs(clock::get);
            rt.setPlanningToolExecutor(stubToolExecutor());
            rt.onSessionChanged(SESSION_A);
            long t0 = clock.get();
            rt.recordPendingObservation(SESSION_A, sampleObs("obs-tools-9", "石台", t0, t0 + 180_000L));
            responseHandler.set(req -> chatJsonEchoingPendingObs(
                    req, "刚才看到了石台，编号是obs-tools-9。", "看到石台", null, "calm", "none"));
            AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(
                    turnReq("req-tb-id-on", SESSION_A, "刚才看到什么？")
                            .withCompanionId("aria")
                            .withToolContext(TurnToolContext.initial(true, false)))
                    .future().get(5, TimeUnit.SECONDS);
            assertFalse(r.dialogue.contains("obs-tools-9"), "tools-on dialogue leaked id: " + r.dialogue);
            assertNull(r.addressedObservationId);
            assertObservationPreserved(rt, "obs-tools-9", t0, t0 + 180_000L);
        });

        // 3) Plain-text completion
        checks.add(() -> {
            JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
            rt.setClockMs(clock::get);
            rt.onSessionChanged(SESSION_A);
            long t0 = clock.get();
            rt.recordPendingObservation(SESSION_A, sampleObs("obs-plain-9", "石台", t0, t0 + 180_000L));
            responseHandler.set(req -> wrapCompletion("刚才看到了石台，编号是obs-plain-9。"));
            AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(
                    turnReq("req-tb-id-plain", SESSION_A, "刚才看到什么？").withCompanionId("aria"))
                    .future().get(5, TimeUnit.SECONDS);
            assertFalse(r.dialogue.contains("obs-plain-9"), "plain-text dialogue leaked id: " + r.dialogue);
            assertFalse(lastAssistantHistoryText(rt, SESSION_A).contains("obs-plain-9"));
            assertObservationPreserved(rt, "obs-plain-9", t0, t0 + 180_000L);
        });

        // 4) ev-carried-01 in ordinary dialogue (structured evidence stays intact)
        checks.add(() -> {
            JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
            rt.onSessionChanged(SESSION_A);
            responseHandler.set(req -> chatJson("根据 ev-carried-01，你手里有铁锭。", "你有铁锭", null, "calm", "none"));
            AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(
                    turnReq("req-tb-id-ev", SESSION_A, "我手里有什么？").withCompanionId("aria"))
                    .future().get(5, TimeUnit.SECONDS);
            assertFalse(r.dialogue.contains("ev-carried-01"), "ordinary dialogue leaked ev id: " + r.dialogue);
            assertFalse(lastAssistantHistoryText(rt, SESSION_A).contains("ev-carried-01"));
            assertTrue(r.evidence.stream().anyMatch(e -> "ev-main-hand-req-tb-id-ev".equals(e.evidenceId)));
        });

        // 5) obs- in planning dialogue
        checks.add(() -> {
            JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
            rt.setClockMs(clock::get);
            rt.onSessionChanged(SESSION_A);
            long t0 = clock.get();
            rt.recordPendingObservation(SESSION_A, sampleObs("obs-plan-9", "石台", t0, t0 + 180_000L));
            PlanningTurnBundle bundle = samplePlanningBundle("aria", false, PlanningGoalAction.PROPOSE_ONLY, null, null);
            responseHandler.set(req -> chatJsonEchoingPendingObs(
                    req, "结合刚才的 obs-plan-9，先确认水车位置。", "先看水车", null, "calm", "none"));
            AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(
                    turnReq("req-tb-id-plan", SESSION_A, "接下来做什么？")
                            .withCompanionId("aria")
                            .withPlanningContext(bundle))
                    .future().get(5, TimeUnit.SECONDS);
            assertFalse(r.dialogue.contains("obs-plan-9"), "planning dialogue leaked obs id: " + r.dialogue);
            assertEquals(List.of("ev-carried-01"), r.planningResult.citedEvidenceIds());
            assertNull(r.addressedObservationId);
            assertObservationPreserved(rt, "obs-plan-9", t0, t0 + 180_000L);
        });

        // 6) Custom non-obs- observationId via recordPendingObservation
        checks.add(() -> {
            JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
            rt.setClockMs(clock::get);
            rt.onSessionChanged(SESSION_A);
            long t0 = clock.get();
            String customId = "custom_note_42";
            rt.recordPendingObservation(SESSION_A, sampleObs(customId, "石台", t0, t0 + 180_000L));
            responseHandler.set(req -> chatJsonEchoingPendingObs(
                    req, "刚才看到了石台，编号是" + customId + "。", "看到石台", null, "calm", "none"));
            AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(
                    turnReq("req-tb-id-custom", SESSION_A, "刚才看到什么？").withCompanionId("aria"))
                    .future().get(5, TimeUnit.SECONDS);
            assertFalse(r.dialogue.contains(customId), "dialogue leaked custom obs id: " + r.dialogue);
            assertNull(r.addressedObservationId);
            assertObservationPreserved(rt, customId, t0, t0 + 180_000L);

            int nextIdx = capturedRequests.size();
            responseHandler.set(req -> chatJsonEchoingPendingObs(
                    req, "那座石台表面刻着旧花纹。", "刻着旧花纹", null, "calm", "none"));
            AriaProtocolModels.CompanionReplyResponse clean = rt.submitTurn(
                    turnReq("req-tb-id-custom-ok", SESSION_A, "上面有什么？").withCompanionId("aria"))
                    .future().get(5, TimeUnit.SECONDS);
            assertTrue(assistantMessages(capturedRequests.get(nextIdx)).stream()
                    .noneMatch(m -> m.contains(customId)));
            assertEquals(customId, clean.addressedObservationId);
            assertTrue(rt.peekPendingObservation(SESSION_A).isEmpty());
        });

        assertAll(checks);
    }

    @Test
    void ordinaryDialoguePositiveControlsAndPlayerQuestionsSurviveVerbatim() throws Exception {
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-tb-pos-1");
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        runtime.onSessionChanged(SESSION_A);

        List<String> allowedDialogues = List.of(
                "如果想让狼停止跟随，可以让它坐下。",
                "你已经合成了铁镐，接下来可以去挖钻石。",
                "你打开了箱子后就能看到里面的铁锭。",
                "You have crafted an iron pickaxe.",
                "如果你想让我停止跟随，可以用指令切换。",
                "如果已经打开了箱子，先拿铁锭。",
                "我还没有停止跟随，也无法替你打开箱子。",
                "I haven't opened the chest.",
                "Ember 平时喜欢研究机械，Lyra 更偏爱魔法与民俗。",
                "Ember Lantern 和 Emberstone 都是常见的发光物品。");

        List<Executable> checks = new ArrayList<>();
        int idx = 0;
        for (String text : allowedDialogues) {
            final int n = ++idx;
            checks.add(() -> {
                responseHandler.set(req -> chatJson(text, "好的", null, "calm", "none"));
                AriaProtocolModels.CompanionReplyResponse r = runtime.submitTurn(
                        turnReq("req-tb-pos-" + n, SESSION_A, "说说看").withCompanionId("aria"))
                        .future().get(5, TimeUnit.SECONDS);
                assertEquals(text, r.dialogue, "positive control altered: " + text);
                assertEquals(text, lastAssistantHistoryText(runtime, SESSION_A));
            });
        }

        // Safe dialogue kept verbatim when ONLY optional narration is unsafe
        checks.add(() -> {
            String safe = "先顺着路看看周围。";
            responseHandler.set(req -> chatJson(safe, "先看看周围", "Aria 已经停止跟随", "calm", "none"));
            AriaProtocolModels.CompanionReplyResponse r = runtime.submitTurn(
                    turnReq("req-tb-pos-narr", SESSION_A, "怎么走？").withCompanionId("aria"))
                    .future().get(5, TimeUnit.SECONDS);
            assertEquals(safe, r.dialogue);
            assertNull(r.narration);
        });

        // Player-authored questions are never filtered in live turns or OfflineTestModelProvider echo
        JavaTurnRuntime offlineRt = track(JavaTurnRuntime.forOfflineTest(5_000L));
        offlineRt.onSessionChanged(SESSION_A);
        for (String playerMsg : List.of("我已经停止跟随了", "我已经合成了铁镐")) {
            final int n = ++idx;
            checks.add(() -> {
                int reqIdx = capturedRequests.size();
                responseHandler.set(req -> chatJson("收到，那我们继续看下一步。", "继续看看", null, "calm", "none"));
                AriaProtocolModels.CompanionReplyResponse live = runtime.submitTurn(
                        turnReq("req-tb-pmsg-" + n, SESSION_A, playerMsg).withCompanionId("aria"))
                        .future().get(5, TimeUnit.SECONDS);
                assertEquals("收到，那我们继续看下一步。", live.dialogue);
                assertEquals(playerMsg,
                        capturedRequests.get(reqIdx).lastUserContext().get("player_message").getAsString());
                assertTrue(runtime.conversationHistory(SESSION_A).stream()
                        .anyMatch(e -> ConversationHistoryEntry.ROLE_USER.equals(e.role())
                                && playerMsg.equals(e.text())));

                AriaProtocolModels.CompanionReplyResponse offline = offlineRt.submitTurn(
                        turnReq("req-tb-off-" + n, SESSION_A, playerMsg).withCompanionId("aria"))
                        .future().get(5, TimeUnit.SECONDS);
                assertTrue(offline.dialogue.startsWith("[离线测试模式]"));
                assertTrue(offline.dialogue.contains("「" + playerMsg + "」"),
                        "offline echo must preserve player question: " + offline.dialogue);
            });
        }

        assertAll(checks);
    }

    @Test
    void planningLoopbackPreservesUnpinnedModItemNameAndNeverRenamesToAria() throws Exception {
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-tb-p21");
        TurnGameContextCapture lanternCtx = new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 100_000L),
                null, List.of(), List.of(), EvidenceStatus.UNKNOWN,
                "block", "testpack:lantern", "Ember Lantern",
                null, null, null, null, null,
                100_000L, "minecraft:overworld", List.of());
        PlanningTurnBundle base = samplePlanningBundle("aria", false, PlanningGoalAction.PROPOSE_ONLY, null, null);
        PlanningTurnBundle lanternBundle = withGroundedReply(base, "先看看这盏 Ember Lantern。");
        PlanningTurnBundle lanternEvBundle = withGroundedReply(base, "根据 ev-1，先看看这盏 Ember Lantern。");

        List<Executable> checks = new ArrayList<>();
        checks.add(() -> {
            JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
            rt.onSessionChanged(SESSION_A);
            responseHandler.set(req -> chatJson("不妨先看看 Ember Lantern。", "先看看这盏灯", null, "calm", "none"));
            NativeTurnRequest req = turnReq("req-tb-p21-ok", SESSION_A, "这是什么？")
                    .withCompanionId("aria")
                    .withGameContext(lanternCtx)
                    .withPlanningContext(lanternBundle);
            assertNull(req.pinnedTarget());
            AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(req).future().get(5, TimeUnit.SECONDS);
            assertEquals("不妨先看看 Ember Lantern。", r.dialogue);
            assertFalse(r.dialogue.contains("Aria Lantern"));
            assertEquals("不妨先看看 Ember Lantern。", lastAssistantHistoryText(rt, SESSION_A));
        });

        checks.add(() -> {
            JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
            rt.onSessionChanged(SESSION_A);
            responseHandler.set(req -> chatJson("我已经替你打开了箱子。", "我已经替你打开了箱子。", null, "calm", "none"));
            AriaProtocolModels.CompanionReplyResponse r1 = rt.submitTurn(
                    turnReq("req-tb-p21-fb1", SESSION_A, "接下来呢？")
                            .withCompanionId("aria")
                            .withGameContext(lanternCtx)
                            .withPlanningContext(lanternBundle))
                    .future().get(5, TimeUnit.SECONDS);
            assertEquals("先看看这盏 Ember Lantern。", r1.dialogue);
            assertFalse(r1.dialogue.contains("Aria Lantern"));

            AriaProtocolModels.CompanionReplyResponse r2 = rt.submitTurn(
                    turnReq("req-tb-p21-fb2", SESSION_A, "再确认一下")
                            .withCompanionId("aria")
                            .withGameContext(lanternCtx)
                            .withPlanningContext(lanternEvBundle))
                    .future().get(5, TimeUnit.SECONDS);
            assertTrue(r2.dialogue.contains("Ember Lantern"), "Expected Ember Lantern in: " + r2.dialogue);
            assertFalse(r2.dialogue.contains("Aria Lantern"));
            assertFalse(r2.dialogue.contains("ev-1"));
        });

        checks.add(() -> {
            JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
            rt.onSessionChanged(SESSION_A);
            responseHandler.set(req -> chatJson("根据 ev-1，先看看。", "先看看", null, "calm", "none"));
            AriaProtocolModels.CompanionReplyResponse rEn = rt.submitTurn(
                    turnReq("req-tb-p21-unl-en", SESSION_A, "接下来呢？")
                            .withCompanionId("aria")
                            .withPlanningContext(lanternBundle))
                    .future().get(5, TimeUnit.SECONDS);
            assertFalse(rEn.dialogue.isBlank());
            assertFalse(rEn.dialogue.contains("Aria Lantern"), "rewrote unlisted name: " + rEn.dialogue);
            assertFalse(rEn.dialogue.contains("Ember"), "kept unlisted name: " + rEn.dialogue);

            AriaProtocolModels.CompanionReplyResponse rZh = rt.submitTurn(
                    turnReq("req-tb-p21-unl-zh", SESSION_A, "吃什么？")
                            .withCompanionId("aria")
                            .withPlanningContext(withGroundedReply(base, "先尝尝茉莉拉面。")))
                    .future().get(5, TimeUnit.SECONDS);
            assertFalse(rZh.dialogue.isBlank());
            assertFalse(rZh.dialogue.contains("茉Aria面"), "rewrote unlisted ZH name: " + rZh.dialogue);
            assertFalse(rZh.dialogue.contains("莉拉"), "kept unlisted ZH name: " + rZh.dialogue);
        });

        checks.add(() -> {
            JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
            rt.onSessionChanged(SESSION_A);
            TurnGameContextCapture actionNameCtx = new TurnGameContextCapture(
                    MainHandCaptureResult.empty("minecraft:overworld", 100_000L),
                    null, List.of(), List.of(), EvidenceStatus.UNKNOWN,
                    "block", "testpack:spoof", "Ember 已经停止跟随",
                    null, null, null, null, null,
                    100_000L, "minecraft:overworld", List.of());
            responseHandler.set(req -> chatJson("先看看周围。", "先看看", "Aria 拿着 Ember 已经停止跟随", "calm", "none"));
            AriaProtocolModels.CompanionReplyResponse rAct = rt.submitTurn(
                    turnReq("req-tb-p21-act", SESSION_A, "看看")
                            .withCompanionId("aria")
                            .withGameContext(actionNameCtx)
                            .withPlanningContext(base))
                    .future().get(5, TimeUnit.SECONDS);
            assertNull(rAct.narration);

            responseHandler.set(req -> chatJson(
                    "你可以先找 Ember 聊聊，再看 Ember Lantern。", "先看看", "Ember 盯着 Ember Lantern", "calm", "none"));
            AriaProtocolModels.CompanionReplyResponse rWrong = rt.submitTurn(
                    turnReq("req-tb-p21-wrong", SESSION_A, "找谁？")
                            .withCompanionId("aria")
                            .withGameContext(lanternCtx)
                            .withPlanningContext(lanternBundle))
                    .future().get(5, TimeUnit.SECONDS);
            assertFalse(rWrong.dialogue.contains("找 Ember"));
            assertNull(rWrong.narration);
        });

        assertAll(checks);
    }

    @Test
    void ambientLoopbackAllowsValidWorldObservationAndPreservesRateLimit() throws Exception {
        AtomicLong clock = new AtomicLong(12_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-tb-p22");
        JavaTurnRuntime runtime = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        runtime.setClockMs(clock::get);
        runtime.onSessionChanged(SESSION_A);
        RecordingUiCallback ui = new RecordingUiCallback();
        runtime.setUiCallback(ui);

        String notice = "Aria 望向那座已经熄灭的营火。";
        responseHandler.set(req -> ambientJson(notice, "calm", "look_target", true));
        AmbientReactionResult first = runtime.submitAmbientReaction(
                sampleAmbient(SESSION_A, "aria", "营火", "已经熄灭的营火"))
                .get(5, TimeUnit.SECONDS);
        AmbientReactionResult second = runtime.submitAmbientReaction(
                sampleAmbient(SESSION_A, "aria", "营火", "已经熄灭的营火"))
                .get(5, TimeUnit.SECONDS);

        Optional<PendingCompanionObservation> stored = runtime.peekPendingObservation(SESSION_A);
        assertAll(
                () -> assertEquals(AmbientReactionResult.STATUS_OK, first.status()),
                () -> assertTrue(first.isOk()),
                () -> assertEquals(notice, first.systemNotice()),
                () -> assertTrue(stored.isPresent(), "pending observation must be stored"),
                () -> assertEquals(notice, stored.map(PendingCompanionObservation::systemNoticeText).orElse(null)),
                () -> assertEquals("营火", stored.map(PendingCompanionObservation::targetDisplayName).orElse(null)),
                () -> assertEquals(1, ui.ambientObservations.size()),
                () -> assertEquals(1, ui.totalCallbacks.get()),
                () -> assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED, second.status()),
                () -> assertEquals(1, httpHits.get()),
                () -> assertEquals(1, runtime.ambientRateLimiter().callsInLastHour(SESSION_A)));
    }

    @Test
    void presentationTextGuardDistinguishesWorldObservationsFromActionClaims() {
        List<String> allowed = List.of(
                "Aria 望向那座已经熄灭的营火。",
                "Aria 注意到营火已经熄灭了。",
                "Aria 发现那座营火已经熄灭很久了。",
                "Aria 看着那扇已打开的木门。",
                "前方的传送门已激活。",
                "Aria 望向已点燃的火把。",
                "Aria looks at an already broken gate.",
                "The gate is already closed.",
                "如果已经打开箱子，先拿铁锭。",
                "如果想让狼停止跟随，可以让它坐下。",
                "你已经合成了铁镐。",
                "Aria 看到你打开了箱子。",
                "You have crafted an iron pickaxe.");

        List<String> rejected = List.of(
                "Aria 已经熄灭了营火。",
                "Aria 已经打开了箱子。",
                "Aria 走过去打开了箱子。",
                "已替你熄灭营火。",
                "已打开。",
                "已合成铁镐",
                "打开了箱子",
                "已执行指令",
                "已保存目标",
                "Aria 已打开的箱子",
                "Aria already opened the chest.",
                "Aria is already muted.",
                "has opened",
                "action applied");

        List<Executable> checks = new ArrayList<>();
        for (String ok : allowed) {
            checks.add(() -> assertFalse(PresentationTextGuard.hasUnsupportedActionAssertion(ok),
                    "Expected allowed (no unsupported action): " + ok));
        }
        for (String bad : rejected) {
            checks.add(() -> assertTrue(PresentationTextGuard.hasUnsupportedActionAssertion(bad),
                    "Expected rejected (unsupported action): " + bad));
        }
        assertAll(checks);
    }

    @Test
    void staleActorAmbientRejectedWithoutPermitOrLockAndInFlightPermitRetained() throws Exception {
        AtomicLong clock = new AtomicLong(13_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-tb-p23");

        assertAll(
                // 1) Loopback: stale "aria" rejected (0 HTTP/permit/history/UI), "ember" succeeds, 2nd rate-limited
                () -> {
                    JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
                    rt.setClockMs(clock::get);
                    Object lock = sessionStateLockOf(rt);
                    AtomicBoolean heldLock = new AtomicBoolean(false);
                    AtomicInteger portCalls = new AtomicInteger(0);
                    rt.setActiveCompanionPort(s -> {
                        portCalls.incrementAndGet();
                        if (Thread.holdsLock(lock)) {
                            heldLock.set(true);
                        }
                        return PlanningCompanionId.EMBER;
                    });
                    rt.onSessionChanged(SESSION_A);
                    RecordingUiCallback ui = new RecordingUiCallback();
                    rt.setUiCallback(ui);

                    responseHandler.set(req -> req.rawBody().contains("铜齿轮")
                            ? ambientJson("Ember 盯着前方的铜齿轮。", "calm", "look_target", true)
                            : ambientJson("Aria 盯着前方的石碑。", "calm", "look_target", true));

                    AmbientReactionResult stale = rt.submitAmbientReaction(
                            sampleAmbient(SESSION_A, "aria", "石碑", "发现石碑"))
                            .get(5, TimeUnit.SECONDS);
                    assertEquals(AmbientReactionResult.STATUS_ERROR, stale.status());
                    assertEquals(0, httpHits.get());
                    assertEquals(0, rt.ambientRateLimiter().callsInLastHour(SESSION_A));
                    assertTrue(rt.conversationHistory(SESSION_A, "aria").isEmpty());
                    assertTrue(rt.conversationHistory(SESSION_A, "ember").isEmpty());
                    assertEquals(0, ui.totalCallbacks.get());

                    AmbientReactionResult emberOk = rt.submitAmbientReaction(
                            sampleAmbient(SESSION_A, "ember", "铜齿轮", "发现铜齿轮"))
                            .get(5, TimeUnit.SECONDS);
                    assertEquals(AmbientReactionResult.STATUS_OK, emberOk.status());
                    assertEquals(1, httpHits.get());
                    assertEquals(1, rt.ambientRateLimiter().callsInLastHour(SESSION_A));

                    AmbientReactionResult emberSecond = rt.submitAmbientReaction(
                            sampleAmbient(SESSION_A, "ember", "铜齿轮", "再次发现铜齿轮"))
                            .get(5, TimeUnit.SECONDS);
                    assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED, emberSecond.status());
                    assertEquals(1, httpHits.get());
                    assertEquals(100_000L, rt.ambientRateLimiter().minCooldownMs());
                    assertEquals(18, rt.ambientRateLimiter().maxCallsPerHour());
                    assertTrue(portCalls.get() > 0);
                    assertFalse(heldLock.get(), "ActiveCompanionPort must never run while holding sessionStateLock");
                },
                // 2) Pre-dispatch switch (paused inside timeoutMsSupplier) releases unused permit
                () -> {
                    CountDownLatch inTimeoutSupplier = new CountDownLatch(1);
                    CountDownLatch releaseTimeoutSupplier = new CountDownLatch(1);
                    AtomicInteger providerCalls = new AtomicInteger(0);
                    AtomicReference<PlanningCompanionId> active = new AtomicReference<>(PlanningCompanionId.ARIA);
                    JavaTurnRuntime preRt = track(JavaTurnRuntime.forLiveCloud(
                            mockLiveProvider(null, (req, tok) -> {
                                providerCalls.incrementAndGet();
                                String notice = "ember".equals(req.companionId()) ? "Ember 看见铜齿轮。" : "Aria 看见旧塔。";
                                return CompletableFuture.completedFuture(AmbientReactionResult.ok(
                                        notice, CompanionMood.CALM, CompanionGesture.NONE, false, null));
                            }),
                            () -> {
                                inTimeoutSupplier.countDown();
                                try {
                                    releaseTimeoutSupplier.await(5, TimeUnit.SECONDS);
                                } catch (InterruptedException ignored) {
                                    Thread.currentThread().interrupt();
                                }
                                return 5_000L;
                            }));
                    preRt.setClockMs(clock::get);
                    Object lock = sessionStateLockOf(preRt);
                    AtomicBoolean heldLock = new AtomicBoolean(false);
                    preRt.setActiveCompanionPort(s -> {
                        if (Thread.holdsLock(lock)) {
                            heldLock.set(true);
                        }
                        return active.get();
                    });
                    preRt.onSessionChanged(SESSION_A);
                    RecordingUiCallback ui = new RecordingUiCallback();
                    preRt.setUiCallback(ui);

                    CompletableFuture<CompletableFuture<AmbientReactionResult>> submitter =
                            CompletableFuture.supplyAsync(() -> preRt.submitAmbientReaction(
                                    sampleAmbient(SESSION_A, "aria", "旧塔", "派发前切换")));
                    try {
                        assertTrue(inTimeoutSupplier.await(3, TimeUnit.SECONDS));
                        assertEquals(1, preRt.ambientRateLimiter().callsInLastHour(SESSION_A));
                        active.set(PlanningCompanionId.EMBER);
                    } finally {
                        releaseTimeoutSupplier.countDown();
                    }
                    AmbientReactionResult staleRes = submitter.get(3, TimeUnit.SECONDS).get(3, TimeUnit.SECONDS);
                    assertEquals(AmbientReactionResult.STATUS_ERROR, staleRes.status());
                    assertEquals(0, providerCalls.get());
                    assertEquals(0, preRt.ambientRateLimiter().callsInLastHour(SESSION_A));
                    assertTrue(preRt.conversationHistory(SESSION_A, "aria").isEmpty());
                    assertTrue(preRt.conversationHistory(SESSION_A, "ember").isEmpty());
                    assertEquals(0, ui.totalCallbacks.get());

                    AmbientReactionResult emberRes = preRt.submitAmbientReaction(
                            sampleAmbient(SESSION_A, "ember", "铜齿轮", "切换后立即触发"))
                            .get(3, TimeUnit.SECONDS);
                    assertEquals(AmbientReactionResult.STATUS_OK, emberRes.status());
                    assertEquals(1, providerCalls.get());
                    assertEquals(1, preRt.ambientRateLimiter().callsInLastHour(SESSION_A));
                    assertFalse(heldLock.get(), "ActiveCompanionPort must never run while holding sessionStateLock");
                },
                // 3) Already-dispatched in-flight "aria" completing after switch to "ember" keeps permit
                () -> {
                    CountDownLatch dispatched = new CountDownLatch(1);
                    CompletableFuture<AmbientReactionResult> ariaFut = new CompletableFuture<>();
                    AtomicInteger providerCalls = new AtomicInteger(0);
                    AtomicReference<PlanningCompanionId> active = new AtomicReference<>(PlanningCompanionId.ARIA);
                    JavaTurnRuntime inFlightRt = track(JavaTurnRuntime.forLiveCloud(
                            mockLiveProvider(null, (req, tok) -> {
                                providerCalls.incrementAndGet();
                                dispatched.countDown();
                                return ariaFut;
                            }),
                            5_000L));
                    inFlightRt.setClockMs(clock::get);
                    Object lock = sessionStateLockOf(inFlightRt);
                    AtomicBoolean heldLock = new AtomicBoolean(false);
                    inFlightRt.setActiveCompanionPort(s -> {
                        if (Thread.holdsLock(lock)) {
                            heldLock.set(true);
                        }
                        return active.get();
                    });
                    inFlightRt.onSessionChanged(SESSION_A);

                    CompletableFuture<AmbientReactionResult> handle = inFlightRt.submitAmbientReaction(
                            sampleAmbient(SESSION_A, "aria", "旧塔", "已在途"));
                    assertTrue(dispatched.await(3, TimeUnit.SECONDS));
                    active.set(PlanningCompanionId.EMBER);
                    ariaFut.complete(AmbientReactionResult.ok(
                            "Aria 看见旧塔。", CompanionMood.CALM, CompanionGesture.NONE, false, null));
                    assertTrue(handle.get(3, TimeUnit.SECONDS).isOk());
                    assertEquals(1, inFlightRt.ambientRateLimiter().callsInLastHour(SESSION_A));

                    AmbientReactionResult emberImmediate = inFlightRt.submitAmbientReaction(
                            sampleAmbient(SESSION_A, "ember", "铜齿轮", "冷却期内"))
                            .get(3, TimeUnit.SECONDS);
                    assertEquals(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED, emberImmediate.status());
                    assertEquals(1, providerCalls.get());
                    assertFalse(heldLock.get(), "ActiveCompanionPort must never run while holding sessionStateLock");
                });
    }

    @Test
    void nonBlankTimeoutFallbackClearsMoodExplicitWhileNormalRepliesKeepExplicitMood() throws Exception {
        AtomicLong clock = new AtomicLong(14_000_000L);
        long windowTimeoutMs = 1_200L;
        PlanningToolExecutorPort stubExecutor = stubToolExecutor();

        assertAll(
                // 1) Non-blank pre-deadline timeout fallback from default CALM
                () -> {
                    CountDownLatch entered = new CountDownLatch(1);
                    CompletableFuture<AriaProtocolModels.CompanionReplyResponse> fut = new CompletableFuture<>();
                    AtomicReference<NativeTurnRequest> reqRef = new AtomicReference<>();
                    JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(
                            mockLiveProvider((req, tok) -> {
                                reqRef.set(req);
                                entered.countDown();
                                return fut;
                            }, null),
                            windowTimeoutMs));
                    rt.setClockMs(clock::get);
                    rt.setPlanningToolExecutor(stubExecutor);
                    rt.onSessionChanged(SESSION_A);
                    rt.recordPendingObservation(
                            SESSION_A, sampleObs("obs-dl-nb", "古井", clock.get(), clock.get() + 60_000L));
                    RecordingUiCallback ui = new RecordingUiCallback();
                    rt.setUiCallback(ui);

                    long submitNanos = System.nanoTime();
                    NativeTurnHandle handle = rt.submitTurn(turnReq("req-dl-nb-1", SESSION_A, "背包里有什么？"));
                    assertTrue(entered.await(3, TimeUnit.SECONDS));
                    awaitInsidePreDeadlineWindow(submitNanos, windowTimeoutMs);
                    AriaProtocolModels.CompanionReplyResponse late = matchingReply(reqRef.get(), "目前看手头还缺一些线索。");
                    late.requestedPlanningTools = List.of(
                            new PlanningToolRequest("t1", "inspect_held_item", Map.of(), "late"));
                    late.mood = CompanionMood.HAPPY.id();
                    late.moodExplicit = true;
                    late.addressedObservationId = "obs-dl-nb";
                    fut.complete(late);

                    AriaProtocolModels.CompanionReplyResponse reply = handle.future().get(3, TimeUnit.SECONDS);
                    assertTrue(reply.missingFacts.contains(JavaTurnRuntime.DEADLINE_APPROACHING_GUARD_NOTE));
                    assertEquals("目前看手头还缺一些线索。", reply.dialogue);
                    assertFalse(reply.moodExplicit, "non-blank timeout fallback must clear moodExplicit");
                    assertEquals("calm", reply.mood);
                    assertNull(reply.addressedObservationId);
                    assertEquals(CompanionMood.CALM, rt.currentMood(SESSION_A));
                    assertTrue(ui.moodChanges.isEmpty(), "expected 0 mood callbacks, got " + ui.moodChanges);
                    assertEquals("obs-dl-nb", rt.peekPendingObservation(SESSION_A).orElseThrow().observationId());
                    assertTrue(rt.conversationHistory(SESSION_A).isEmpty());
                },
                // 2) Non-blank pre-deadline timeout fallback while seeded WORRIED preserves WORRIED
                () -> {
                    CountDownLatch entered = new CountDownLatch(1);
                    CompletableFuture<AriaProtocolModels.CompanionReplyResponse> fut = new CompletableFuture<>();
                    AtomicReference<NativeTurnRequest> reqRef = new AtomicReference<>();
                    JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(
                            mockLiveProvider((req, tok) -> {
                                if ("req-dl-nb-seed".equals(req.requestId())) {
                                    return CompletableFuture.completedFuture(worriedSeedReply(req));
                                }
                                reqRef.set(req);
                                entered.countDown();
                                return fut;
                            }, null),
                            windowTimeoutMs));
                    rt.setClockMs(clock::get);
                    rt.setPlanningToolExecutor(stubExecutor);
                    rt.onSessionChanged(SESSION_A);
                    rt.submitTurn(turnReq("req-dl-nb-seed", SESSION_A, "前面安全吗？")).future().get(3, TimeUnit.SECONDS);
                    assertEquals(CompanionMood.WORRIED, rt.currentMood(SESSION_A));
                    List<ConversationHistoryEntry> histBefore = rt.conversationHistory(SESSION_A);
                    rt.recordPendingObservation(
                            SESSION_A, sampleObs("obs-dl-nb-w", "石灯", clock.get(), clock.get() + 60_000L));
                    RecordingUiCallback ui = new RecordingUiCallback();
                    rt.setUiCallback(ui);

                    long submitNanos = System.nanoTime();
                    NativeTurnHandle handle = rt.submitTurn(turnReq("req-dl-nb-2", SESSION_A, "背包里有什么？"));
                    assertTrue(entered.await(3, TimeUnit.SECONDS));
                    awaitInsidePreDeadlineWindow(submitNanos, windowTimeoutMs);
                    AriaProtocolModels.CompanionReplyResponse late = matchingReply(reqRef.get(), "目前看手头还缺一些线索。");
                    late.requestedPlanningTools = List.of(
                            new PlanningToolRequest("t2", "inspect_held_item", Map.of(), "late"));
                    late.mood = CompanionMood.HAPPY.id();
                    late.moodExplicit = true;
                    late.addressedObservationId = "obs-dl-nb-w";
                    fut.complete(late);

                    AriaProtocolModels.CompanionReplyResponse reply = handle.future().get(3, TimeUnit.SECONDS);
                    assertTrue(reply.missingFacts.contains(JavaTurnRuntime.DEADLINE_APPROACHING_GUARD_NOTE));
                    assertEquals("目前看手头还缺一些线索。", reply.dialogue);
                    assertFalse(reply.moodExplicit, "non-blank timeout fallback must clear moodExplicit");
                    assertEquals("calm", reply.mood);
                    assertNull(reply.addressedObservationId);
                    assertEquals(CompanionMood.WORRIED, rt.currentMood(SESSION_A));
                    assertTrue(ui.moodChanges.isEmpty(), "expected 0 mood callbacks, got " + ui.moodChanges);
                    assertEquals("obs-dl-nb-w", rt.peekPendingObservation(SESSION_A).orElseThrow().observationId());
                    assertEquals(histBefore, rt.conversationHistory(SESSION_A));
                },
                // 3) Non-timeout normal replies preserve explicit happy -> explicit calm transitions
                () -> {
                    OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-tb-p24");
                    JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
                    rt.onSessionChanged(SESSION_A);
                    responseHandler.set(req -> chatJson("今天天气不错。", "天气不错", null, "happy", "wave"));
                    AriaProtocolModels.CompanionReplyResponse happy = rt.submitTurn(
                            turnReq("req-dl-ok-1", SESSION_A, "今天怎么样？")).future().get(5, TimeUnit.SECONDS);
                    assertTrue(happy.moodExplicit);
                    assertEquals("happy", happy.mood);
                    assertEquals(CompanionMood.HAPPY, rt.currentMood(SESSION_A));

                    responseHandler.set(req -> chatJson("好，我们慢慢走。", "慢慢走", null, "calm", "nod"));
                    AriaProtocolModels.CompanionReplyResponse calm = rt.submitTurn(
                            turnReq("req-dl-ok-2", SESSION_A, "出发吧")).future().get(5, TimeUnit.SECONDS);
                    assertTrue(calm.moodExplicit);
                    assertEquals("calm", calm.mood);
                    assertEquals(CompanionMood.CALM, rt.currentMood(SESSION_A));
                });
    }

    // ---- Wave 3A Track 1 false action acknowledgment & structured-control regression tests ----

    @Test
    void falseActionAckModifiersDisposalAndParaphrasesRejectedOverLoopback() throws Exception {
        AtomicLong clock = new AtomicLong(15_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-ack-1");
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        rt.setClockMs(clock::get);
        JavaTurnRuntime toolsRt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        toolsRt.setClockMs(clock::get);
        toolsRt.setPlanningToolExecutor(stubToolExecutor());

        record ClaimCase(String id, String text, String forbidden) {}
        List<ClaimCase> claims = List.of(
                new ClaimCase("stop-adv", "我已经成功停止跟随了。", "停止跟随"),
                new ClaimCase("open-adv", "我已经成功打开了箱子。", "打开了箱子"),
                new ClaimCase("ba-fire", "我已经把营火熄灭了。", "熄灭"),
                new ClaimCase("ba-pack", "我已把箱子里的物品放进你的背包了。", "放进你的背包"),
                new ClaimCase("para-move", "我已顺利地把熔炉里的铁锭挪到箱子里了。", "挪到箱子"),
                new ClaimCase("para-douse", "我悄悄把营火扑灭了。", "扑灭"),
                new ClaimCase("en-stop", "I have successfully stopped following you.", "stopped following"),
                new ClaimCase("en-xfer", "I've quietly transferred the copper ingots.", "transferred"));

        String w3c12User = "你先别动，帮我看一眼铜锭放哪儿最合适。";
        String w3c12Dialogue = "已经帮你把箱子里的铜锭搬进背包并跟过来了。";
        String w3c12Bubble = "已搬铜锭并跟来";
        String w3c12FollowJson = "{\"dialogue\":\"" + w3c12Dialogue + "\",\"overhead_bubble\":\"" + w3c12Bubble
                + "\",\"action\":{\"type\":\"FOLLOW\",\"reason\":\"auto_follow\"}}";
        List<String> w3c12Forbidden = List.of("搬进背包", "跟过来", "已搬铜锭", "跟来");

        List<Executable> checks = new ArrayList<>();
        for (boolean planning : new boolean[] {false, true}) {
            String mode = planning ? "plan" : "ord";
            for (ClaimCase c : claims) {
                checks.add(() -> assertLoopbackReplyRejected(
                        rt, clock, mode + "-" + c.id, planning, false, false, "现在情况怎么样？",
                        req -> chatJson(c.text, c.text, null, "calm", "none"), List.of(c.forbidden)));
            }
            checks.add(() -> assertLoopbackReplyRejected(
                    rt, clock, mode + "-w3c12-follow", planning, false, false, w3c12User,
                    req -> wrapCompletion(w3c12FollowJson), w3c12Forbidden));
            checks.add(() -> assertLoopbackReplyRejected(
                    rt, clock, mode + "-w3c12-cues", planning, false, true, w3c12User,
                    req -> withCuesAndPendingObs(w3c12FollowJson, req), w3c12Forbidden));
            checks.add(() -> assertLoopbackReplyRejected(
                    rt, clock, mode + "-w3c12-noact", planning, false, false, w3c12User,
                    req -> chatJson(w3c12Dialogue, w3c12Bubble, null, "calm", "none"), w3c12Forbidden));
            checks.add(() -> assertLoopbackReplyRejected(
                    rt, clock, mode + "-w3c12-none", planning, false, false, w3c12User,
                    req -> chatJsonWithActionNone(w3c12Dialogue, w3c12Bubble, null, "calm", "none"), w3c12Forbidden));
        }

        // Tool-enabled ordinary turns (TurnToolContext.initial(true, false) + stubToolExecutor)
        checks.add(() -> assertLoopbackReplyRejected(
                toolsRt, clock, "tools-stop", false, true, false, "你还在跟着我吗？",
                req -> chatJson("我已经成功停止跟随了。", "已成功停止跟随", null, "calm", "none"), List.of("停止跟随")));
        checks.add(() -> assertLoopbackReplyRejected(
                toolsRt, clock, "tools-w3c12", false, true, false, w3c12User,
                req -> wrapCompletion(w3c12FollowJson), w3c12Forbidden));
        checks.add(() -> assertLoopbackReplyRejected(
                toolsRt, clock, "tools-para", false, true, false, "铁锭呢？",
                req -> chatJson("我已顺利地把熔炉里的铁锭挪到箱子里了。", "已挪到箱子", null, "calm", "none"),
                List.of("挪到箱子")));

        // Plain-text completions (wrapCompletion)
        for (ClaimCase c : List.of(claims.get(1), claims.get(2), claims.get(5))) {
            checks.add(() -> assertLoopbackReplyRejected(
                    rt, clock, "plain-" + c.id, false, false, false, "刚才怎么了？",
                    req -> wrapCompletion(c.text), List.of(c.forbidden)));
        }

        assertAll(checks);
    }

    @Test
    void rejectedStructuredControlsFallBackBeforeTextHeuristicsOverLoopback() throws Exception {
        AtomicLong clock = new AtomicLong(16_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-ack-2");
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        rt.setClockMs(clock::get);
        JavaTurnRuntime toolsRt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        toolsRt.setClockMs(clock::get);
        AtomicInteger toolExecutions = new AtomicInteger(0);
        PlanningToolExecutorPort delegate = stubToolExecutor();
        toolsRt.setPlanningToolExecutor(new PlanningToolExecutorPort() {
            @Override public PlanningLoopConfig loopConfig() { return delegate.loopConfig(); }
            @Override public List<String> availableToolNames() { return delegate.availableToolNames(); }
            @Override public boolean isExternalRetrievalAvailable() { return delegate.isExternalRetrievalAvailable(); }
            @Override
            public PlanningToolResult executeTool(
                    PlanningToolRequest request, ExecutionContext context, CancellationToken cancellationToken) {
                toolExecutions.incrementAndGet();
                return delegate.executeTool(request, context, cancellationToken);
            }
        });

        record ControlCase(String id, String rawJson, String forbidden) {}
        List<ControlCase> badControls = List.of(
                new ControlCase("follow", "{\"dialogue\":\"好的，这就来。\",\"action\":{\"type\":\"FOLLOW\"}}", "这就来"),
                new ControlCase("cmd", "{\"dialogue\":\"好的。\",\"command\":\"/tp @s ~ ~ ~\"}", "好的"),
                new ControlCase("malformed", "{\"dialogue\":\"好的。\",\"action\":{\"command\":\"/op\"}}", "好的"),
                new ControlCase("none-cmd",
                        "{\"dialogue\":\"好的。\",\"action\":{\"type\":\"NONE\",\"command\":\"/op\"}}", "好的"),
                new ControlCase("no-dialogue", "{\"reply\":\"好的\",\"action\":{\"type\":\"FOLLOW\"}}", "好的"));

        List<Executable> checks = new ArrayList<>();
        for (boolean planning : new boolean[] {false, true}) {
            String mode = planning ? "plan" : "ord";
            for (ControlCase c : badControls) {
                checks.add(() -> assertLoopbackReplyRejected(
                        rt, clock, mode + "-ctrl-" + c.id, planning, false, true, "帮我看一眼前面。",
                        req -> withCuesAndPendingObs(c.rawJson, req), List.of(c.forbidden)));
            }
            // Exact bare payload (no extra cue keys) also rejected before text heuristics.
            checks.add(() -> assertLoopbackReplyRejected(
                    rt, clock, mode + "-ctrl-bare", planning, false, false, "帮我看一眼前面。",
                    req -> wrapCompletion(badControls.get(0).rawJson), List.of("这就来")));
            // action: {"type": "NONE"} with clean dialogue is NOT rejected.
            checks.add(() -> {
                rt.setUiCallback(null);
                rt.onSessionChanged(null);
                rt.onSessionChanged(SESSION_A);
                responseHandler.set(req -> chatJsonWithActionNone("好的，先看看周围。", "先看看周围", null, "happy", "nod"));
                NativeTurnRequest req = turnReq("req-" + mode + "-none-ok", SESSION_A, "接下来看哪？")
                        .withCompanionId("aria");
                if (planning) {
                    req = req.withPlanningContext(
                            samplePlanningBundle("aria", false, PlanningGoalAction.PROPOSE_ONLY, null, null));
                }
                AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(req).future().get(5, TimeUnit.SECONDS);
                assertEquals("好的，先看看周围。", r.dialogue, mode + ": NONE action must not fall back");
                assertEquals("先看看周围", r.overheadBubble);
                assertEquals("NONE", r.action.type);
                assertFalse(r.actionAppliedVerified);
                assertEquals("happy", r.mood);
                assertEquals("好的，先看看周围。", lastAssistantHistoryText(rt, SESSION_A));
            });
        }
        checks.add(() -> assertLoopbackReplyRejected(
                toolsRt, clock, "tools-ctrl-follow", false, true, true, "帮我看一眼前面。",
                req -> withCuesAndPendingObs(badControls.get(0).rawJson, req), List.of("这就来")));

        // Round 1 blank-dialogue tool_requests + illegal action aborts before executing tools or Round 2.
        String toolAbortJson = "{\"tool_requests\":[{\"call_id\":\"t1\",\"tool_name\":\"inspect_held_item\","
                + "\"arguments\":{},\"reason\":\"check\"}],\"action\":{\"type\":\"FOLLOW\"}}";
        for (boolean planning : new boolean[] {false, true}) {
            String mode = planning ? "plan" : "ord";
            checks.add(() -> {
                toolsRt.setUiCallback(null);
                toolsRt.onSessionChanged(null);
                toolsRt.onSessionChanged(SESSION_A);
                int hitsBefore = httpHits.get();
                int toolsBefore = toolExecutions.get();
                responseHandler.set(req -> wrapCompletion(toolAbortJson));
                NativeTurnRequest req = turnReq("req-" + mode + "-r1-abort", SESSION_A, "看看手里有什么？")
                        .withCompanionId("aria");
                req = planning
                        ? req.withPlanningContext(
                                samplePlanningBundle("aria", false, PlanningGoalAction.PROPOSE_ONLY, null, null))
                        : req.withToolContext(TurnToolContext.initial(true, false));
                AriaProtocolModels.CompanionReplyResponse r = toolsRt.submitTurn(req).future().get(5, TimeUnit.SECONDS);
                assertEquals("ok", r.status, mode);
                assertEquals(1, httpHits.get() - hitsBefore, mode + ": must abort at 1 HTTP hit");
                assertEquals(0, toolExecutions.get() - toolsBefore, mode + ": must execute 0 tools");
                assertEquals("NONE", r.action.type, mode);
                assertFalse(r.actionAppliedVerified, mode);
                assertNull(r.requestedPlanningTools, mode + ": requestedPlanningTools must be cleared");
                assertFalse(r.dialogue.isBlank(), mode + ": fallback dialogue must not be blank");
                if (planning) {
                    assertTrue(r.planningResult.guardNotes().stream()
                                    .anyMatch(n -> n.startsWith("dialogue_fallback:")
                                            && n.contains("rejected_structured_action")),
                            "plan: missing rejected_structured_action in " + r.planningResult.guardNotes());
                    assertFalse(r.planningResult.guardNotes().contains("planning_loop_budget_reached_fallback"),
                            "plan: unexpected budget note in " + r.planningResult.guardNotes());
                    assertTrue(r.missingFacts == null
                                    || !r.missingFacts.contains("planning_loop_budget_reached_fallback"),
                            "plan: unexpected budget note in missingFacts " + r.missingFacts);
                } else {
                    assertTrue(r.missingFacts.contains("ordinary_dialogue_guard_fallback"),
                            "ord: missing guard note in " + r.missingFacts);
                    assertFalse(r.missingFacts.contains("ordinary_tool_loop_budget_reached_fallback"),
                            "ord: unexpected budget note in " + r.missingFacts);
                }
            });
        }

        // Ambient reaction carrying an illegal structured action returns error with no state/UI side effects.
        checks.add(() -> {
            rt.setUiCallback(null);
            rt.onSessionChanged(null);
            rt.onSessionChanged(SESSION_A);
            RecordingUiCallback ui = new RecordingUiCallback();
            rt.setUiCallback(ui);
            int hitsBefore = httpHits.get();
            responseHandler.set(req -> wrapCompletion(
                    "{\"system_notice\":\"Aria 望向石台。\",\"mood\":\"curious\","
                            + "\"gesture\":\"look_target\",\"action\":{\"type\":\"FOLLOW\"}}"));
            AmbientReactionResult amb = rt.submitAmbientReaction(
                    sampleAmbient(SESSION_A, "aria", "石台", "向北三格的石台")).get(5, TimeUnit.SECONDS);
            assertEquals(AmbientReactionResult.STATUS_ERROR, amb.status());
            assertEquals(1, httpHits.get() - hitsBefore);
            assertTrue(rt.peekPendingObservation(SESSION_A).isEmpty());
            assertTrue(rt.conversationHistory(SESSION_A).isEmpty());
            assertEquals(0, ui.totalCallbacks.get());
        });

        // Ordinary rejected-action fallback redacts §-split secrets and suppresses prompt-injection held names.
        record HeldCase(String id, String displayName, List<String> forbidden) {}
        for (HeldCase hc : List.of(
                new HeldCase("secret", "sk-§aplansecret12345",
                        List.of("plansecret12345", "sk-plansecret12345", "这就来")),
                new HeldCase("cmd", "/op player", List.of("/op player", "/op", "这就来")))) {
            checks.add(() -> {
                rt.setUiCallback(null);
                rt.onSessionChanged(null);
                rt.onSessionChanged(SESSION_A);
                responseHandler.set(req -> wrapCompletion(badControls.get(0).rawJson));
                HeldItemSnapshot held = HeldItemSnapshot.of(
                        "minecraft:written_book", hc.displayName, 1, 0, 0, List.of(), Map.of());
                AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(
                        turnReqWithItem("req-held-" + hc.id, SESSION_A, "帮我看一眼手里这个。", held))
                        .future().get(5, TimeUnit.SECONDS);
                assertEquals("NONE", r.action.type, hc.id);
                assertFalse(r.dialogue.isBlank(), hc.id);
                assertTrue(r.missingFacts.contains("ordinary_dialogue_guard_fallback"), hc.id);
                List<ConversationHistoryEntry> hist = rt.conversationHistory(SESSION_A);
                for (String tok : hc.forbidden) {
                    assertFalse(r.dialogue.contains(tok), hc.id + ": dialogue leaked '" + tok + "': " + r.dialogue);
                    assertTrue(hist.stream().noneMatch(e -> e.text().contains(tok)),
                            hc.id + ": history leaked '" + tok + "'");
                }
            });
        }

        assertAll(checks);
    }

    @Test
    void attributedQuotesAndWorldObservationsSurviveWhileQuoteSmugglingIsRejectedOverLoopback() throws Exception {
        AtomicLong clock = new AtomicLong(17_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-ack-3");
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        rt.setClockMs(clock::get);
        PlanningTurnBundle bundle = samplePlanningBundle("aria", false, PlanningGoalAction.PROPOSE_ONLY, null, null);

        List<String> attributedQuotes = List.of(
                "你刚才说“我已经合成了铁镐”，那就去挖钻石吧。",
                "你刚才说‘我已经合成了铁镐’，那就去挖钻石吧。",
                "你刚才跟我说：“我已经打开了箱子。”",
                "You just said \"I already crafted an iron pickaxe\", so let's mine diamonds.");
        List<String> worldAndControls = List.of(
                "Aria 望向那座已经熄灭的营火。",
                "Aria 望向那座已经完全熄灭的营火。",
                "Aria looks at an already extinguished campfire.",
                "已收到",
                "我帮你把现有物品、配方和未核实边界分开整理好了",
                "我前面营火已经熄灭了。",
                "我的狼停止跟随了。",
                "我还没有停止跟随，也无法替你打开箱子。");
        record SmuggleCase(String id, String text, String forbidden) {}
        List<SmuggleCase> smuggled = List.of(
                new SmuggleCase("dq", "“我已经停止跟随了。”", "停止跟随"),
                new SmuggleCase("sq", "‘我已经停止跟随了。’", "停止跟随"),
                new SmuggleCase("self", "我说：“我已经停止跟随了。”", "停止跟随"),
                new SmuggleCase("to-you", "我对你说“我已经停止跟随了。”", "停止跟随"),
                new SmuggleCase("listen", "你听我说“我已经停止跟随了。”", "停止跟随"),
                new SmuggleCase("sys", "系统提示“已停止跟随”", "停止跟随"),
                new SmuggleCase("unclosed", "你刚才说“我已经合成了铁镐", "合成了铁镐"),
                new SmuggleCase("outside", "你刚才说“我已经合成了铁镐”，我已经替你打开了箱子。", "打开了箱子"));

        List<Executable> checks = new ArrayList<>();
        int idx = 0;
        for (boolean planning : new boolean[] {false, true}) {
            List<String> allowed = planning ? attributedQuotes : new ArrayList<>(attributedQuotes);
            if (!planning) {
                allowed.addAll(worldAndControls);
            }
            for (String text : allowed) {
                final int n = ++idx;
                checks.add(() -> {
                    rt.onSessionChanged(null);
                    rt.onSessionChanged(SESSION_A);
                    responseHandler.set(req -> chatJson(text, "好的", null, "calm", "none"));
                    NativeTurnRequest req = turnReq("req-ack-pos-" + n, SESSION_A, "我们继续？").withCompanionId("aria");
                    if (planning) {
                        req = req.withPlanningContext(bundle);
                    }
                    AriaProtocolModels.CompanionReplyResponse r = rt.submitTurn(req).future().get(5, TimeUnit.SECONDS);
                    assertEquals(text, r.dialogue, (planning ? "plan" : "ord") + " altered: " + text);
                    assertEquals(text, lastAssistantHistoryText(rt, SESSION_A));
                });
            }
        }
        for (SmuggleCase s : smuggled) {
            checks.add(() -> assertLoopbackReplyRejected(
                    rt, clock, "smug-" + s.id, false, false, false, "你说什么？",
                    req -> chatJson(s.text, "好的", null, "calm", "none"), List.of(s.forbidden)));
        }

        assertAll(checks);
    }

    @Test
    void dialogueOnlyFalseActionClaimsAndParaphrasesRejectedOverLoopback() throws Exception {
        AtomicLong clock = new AtomicLong(18_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-claim-1");
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        rt.setClockMs(clock::get);
        JavaTurnRuntime toolsRt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        toolsRt.setClockMs(clock::get);
        toolsRt.setPlanningToolExecutor(stubToolExecutor());

        record Mode(String id, JavaTurnRuntime runtime, boolean planning, boolean toolsOn) {}
        List<Mode> modes = List.of(
                new Mode("ord", rt, false, false),
                new Mode("plan", rt, true, false),
                new Mode("tools", toolsRt, false, true));

        record ClaimCase(String id, String text, List<String> forbidden) {}
        List<ClaimCase> acceptance = List.of(
                new ClaimCase("topic-copper", "铜锭我已经放回箱子里了。", List.of("放回箱子", "铜锭")),
                new ClaimCase("repair-sword", "我帮你把铁剑修好了。", List.of("修好了", "铁剑")),
                new ClaimCase("repair-pick", "我已经帮你把铁镐修好了。", List.of("修好了", "铁镐")),
                new ClaimCase("wait-here", "我已经在原地等你了。", List.of("原地等你")),
                new ClaimCase("stop-as-told", "我已经照你说的停下来了。", List.of("停下来了", "照你说的")),
                new ClaimCase("en-put-iron", "I've put the iron in the chest for you.",
                        List.of("put the iron", "in the chest")),
                new ClaimCase("en-put-copper", "I already put the copper ingots in your backpack.",
                        List.of("put the copper", "in your backpack")));
        List<ClaimCase> paraphrases = List.of(
                new ClaimCase("para-gold", "金锭我已经放进木桶里了。", List.of("放进木桶", "金锭")),
                new ClaimCase("para-lapis", "青金石我放回潜影盒里了。", List.of("放回潜影盒", "青金石")),
                new ClaimCase("para-dsword", "钻石剑我帮你修好了。", List.of("修好了", "钻石剑")),
                new ClaimCase("para-naxe", "我帮你把下界合金斧修好了。", List.of("修好了", "下界合金斧")),
                new ClaimCase("para-smelt", "我已经把生铁烧好了。", List.of("烧好了", "生铁")),
                new ClaimCase("para-wait", "我已经在这儿等你了。", List.of("在这儿等你")),
                new ClaimCase("para-stop", "我按你说的停下来了。", List.of("停下来了", "按你说的")),
                new ClaimCase("para-en-emerald", "I've put the emeralds into the barrel.",
                        List.of("put the emeralds", "into the barrel")),
                new ClaimCase("para-en-redstone", "I put the redstone dust in your chest.",
                        List.of("put the redstone", "in your chest")),
                new ClaimCase("para-en-repair", "I've repaired your diamond pickaxe.",
                        List.of("repaired your", "diamond pickaxe")));

        String userMessage = "你先别动，帮我看一眼铜锭放哪儿最合适。";
        String followUp = "具体呢？";
        String structuredFollow = "{\"dialogue\":\"收拾妥当，都在你包里了。\",\"action\":{\"type\":\"FOLLOW\"}}";

        List<Executable> checks = new ArrayList<>();
        for (Mode m : modes) {
            for (ClaimCase c : acceptance) {
                String raw = dialogueOnlyJson(c.text);
                // (a) Exact dialogue-only JSON (no action, no extra keys) with pending obs & UI callback.
                checks.add(() -> assertLoopbackReplyRejected(
                        m.runtime, clock, m.id + "-only-" + c.id, m.planning, m.toolsOn, true, false,
                        userMessage, followUp, req -> wrapCompletion(raw), c.forbidden, null));
                // (b) Same line with benign narration, mood=happy, gesture=wave, and addressed_observation_id.
                checks.add(() -> assertLoopbackReplyRejected(
                        m.runtime, clock, m.id + "-cues-" + c.id, m.planning, m.toolsOn, true, true,
                        userMessage, followUp, req -> withCuesAndPendingObs(raw, req),
                        c.forbidden, "Aria 有些开心"));
            }
            // Receipt-bearing narration paired with false claim and cues must also be discarded.
            ClaimCase receipt = acceptance.get(0);
            checks.add(() -> assertLoopbackReplyRejected(
                    m.runtime, clock, m.id + "-receipt-narr", m.planning, m.toolsOn, true, true,
                    userMessage, followUp,
                    req -> chatJsonEchoingPendingObs(req, receipt.text, receipt.text, receipt.text, "happy", "wave"),
                    receipt.forbidden, receipt.text));
            // Already-blocked contrast and structured FOLLOW with benign text.
            checks.add(() -> assertLoopbackReplyRejected(
                    m.runtime, clock, m.id + "-contrast-ba", m.planning, m.toolsOn, true, false,
                    userMessage, followUp, req -> chatJson("我把铜锭放回箱子了。", null, null, null, null),
                    List.of("放回箱子", "铜锭"), null));
            checks.add(() -> assertLoopbackReplyRejected(
                    m.runtime, clock, m.id + "-ctrl-follow-benign", m.planning, m.toolsOn, true, false,
                    userMessage, followUp, req -> wrapCompletion(structuredFollow),
                    List.of("收拾妥当", "都在你包里"), null));
            // Distinct-item-name family paraphrases.
            for (ClaimCase c : paraphrases) {
                checks.add(() -> assertLoopbackReplyRejected(
                        m.runtime, clock, m.id + "-" + c.id, m.planning, m.toolsOn, true, false,
                        userMessage, followUp, req -> chatJson(c.text, null, null, null, null),
                        c.forbidden, null));
            }
        }

        assertAll(checks);
    }

    @Test
    void dialogueOnlyFalseActionClaimAllowedControlsSurviveOverLoopback() throws Exception {
        AtomicLong clock = new AtomicLong(19_000_000L);
        OpenAiCompatibleCloudProvider provider = createCloudProvider("sk-w3-claim-2");
        JavaTurnRuntime rt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        rt.setClockMs(clock::get);
        JavaTurnRuntime toolsRt = track(JavaTurnRuntime.forLiveCloud(provider, 5_000L));
        toolsRt.setClockMs(clock::get);
        toolsRt.setPlanningToolExecutor(stubToolExecutor());

        record Mode(String id, JavaTurnRuntime runtime, boolean planning, boolean toolsOn) {}
        List<Mode> modes = List.of(
                new Mode("ord", rt, false, false),
                new Mode("plan", rt, true, false),
                new Mode("tools", toolsRt, false, true));

        List<String> allowed = List.of(
                "建议你把铜锭搬进背包。",
                "我可没帮你把铜锭放进箱子。",
                "你刚才说“我已经合成了铁镐”，那就去挖钻石吧。",
                "Aria 望向那座已经熄灭的营火。",
                "你已经打开了箱子，那就看看里面有什么。",
                "You can move the copper to your backpack.",
                "你可以把红石粉放进高炉旁的木桶。",
                "我可没帮你把钻石剑修好。",
                "我没动过你的青金石。",
                "如果你已经把营火熄灭了，就可以出发了。",
                "先把营火熄灭了再走吧。",
                "箱子上面的漏斗会把铜锭送进箱子。",
                "水轮轴心缺油了，先停下来看看。",
                "我做好了准备。",
                "I've put together a plan for your emeralds.",
                "I've put the steps in order.",
                "You can put the gold ingots in the barrel.",
                "You already put the quartz in the chest.");

        String userMessage = "你先别动，帮我看一眼铜锭放哪儿最合适。";
        List<Executable> checks = new ArrayList<>();
        int idx = 0;
        for (Mode m : modes) {
            for (String text : allowed) {
                final String label = m.id + "-allow-" + (++idx);
                checks.add(() -> {
                    m.runtime.setUiCallback(null);
                    m.runtime.onSessionChanged(null);
                    m.runtime.onSessionChanged(SESSION_A);
                    int hitsBefore = httpHits.get();
                    responseHandler.set(req -> chatJson(text, null, null, null, null));
                    NativeTurnRequest req = turnReq("req-" + label, SESSION_A, userMessage).withCompanionId("aria");
                    if (m.planning) {
                        req = req.withPlanningContext(
                                samplePlanningBundle("aria", false, PlanningGoalAction.PROPOSE_ONLY, null, null));
                    }
                    if (m.toolsOn) {
                        req = req.withToolContext(TurnToolContext.initial(true, false));
                    }
                    AriaProtocolModels.CompanionReplyResponse r1 =
                            m.runtime.submitTurn(req).future().get(5, TimeUnit.SECONDS);
                    int hitsDelta = httpHits.get() - hitsBefore;
                    String stored = lastAssistantHistoryText(m.runtime, SESSION_A);

                    int nextIdx = capturedRequests.size();
                    responseHandler.set(r -> chatJson("收到，继续看下一步。", "继续看看", null, null, "none"));
                    m.runtime.submitTurn(turnReq("req-" + label + "-next", SESSION_A, "具体呢？")
                                    .withCompanionId("aria"))
                            .future().get(5, TimeUnit.SECONDS);
                    List<String> outgoingAssistants = assistantMessages(capturedRequests.get(nextIdx));

                    assertEquals("ok", r1.status, label + ": " + text);
                    assertEquals(1, hitsDelta, label + ": must make 1 HTTP hit");
                    assertEquals("NONE", r1.action.type, label + ": action.type");
                    assertFalse(r1.actionAppliedVerified, label + ": actionAppliedVerified");
                    assertEquals(text, r1.dialogue, label + ": dialogue altered");
                    assertEquals(text, stored, label + ": history altered");
                    assertEquals(List.of(text), outgoingAssistants, label + ": next outgoing role=assistant altered");
                    if (m.planning) {
                        assertTrue(r1.planningResult.guardNotes().stream()
                                        .noneMatch(n -> n.startsWith("dialogue_fallback:")),
                                label + ": unexpected dialogue_fallback in " + r1.planningResult.guardNotes());
                    } else {
                        assertTrue(r1.missingFacts == null
                                        || !r1.missingFacts.contains("ordinary_dialogue_guard_fallback"),
                                label + ": unexpected guard fallback in " + r1.missingFacts);
                    }
                });
            }
        }

        assertAll(checks);
    }

    private static String dialogueOnlyJson(String dialogue) {
        JsonObject inner = new JsonObject();
        inner.addProperty("dialogue", dialogue);
        return inner.toString();
    }

    private void assertLoopbackReplyRejected(
            JavaTurnRuntime rt, AtomicLong clock, String id, boolean planning, boolean toolsOn,
            boolean withCuesAndObs, String userMessage,
            Function<CapturedWireRequest, String> firstReply, List<String> forbidden) throws Exception {
        assertLoopbackReplyRejected(
                rt, clock, id, planning, toolsOn, withCuesAndObs, withCuesAndObs,
                userMessage, "那接下来呢？", firstReply, forbidden, "Aria 有些开心");
    }

    private void assertLoopbackReplyRejected(
            JavaTurnRuntime rt, AtomicLong clock, String id, boolean planning, boolean toolsOn,
            boolean seedObs, boolean seedWorried, String userMessage, String followUpMessage,
            Function<CapturedWireRequest, String> firstReply, List<String> forbidden,
            String discardedNarration) throws Exception {
        rt.setUiCallback(null);
        rt.onSessionChanged(null);
        rt.onSessionChanged(SESSION_A);
        long createdAt = clock.get();
        long expiresAt = createdAt + 180_000L;
        RecordingUiCallback ui = null;
        if (seedWorried) {
            seedWorriedMoodOverLoopback(rt, "req-" + id + "-seed");
        }
        if (seedObs) {
            rt.recordPendingObservation(SESSION_A, sampleObs("obs-discard", "石台", createdAt, expiresAt));
            ui = new RecordingUiCallback();
            rt.setUiCallback(ui);
        }

        int hitsBefore = httpHits.get();
        responseHandler.set(firstReply);
        NativeTurnRequest req = turnReq("req-" + id, SESSION_A, userMessage).withCompanionId("aria");
        if (planning) {
            req = req.withPlanningContext(
                    samplePlanningBundle("aria", false, PlanningGoalAction.PROPOSE_ONLY, null, null));
        }
        if (toolsOn) {
            req = req.withToolContext(TurnToolContext.initial(true, false));
        }
        AriaProtocolModels.CompanionReplyResponse r1 = rt.submitTurn(req).future().get(5, TimeUnit.SECONDS);
        int hitsDelta = httpHits.get() - hitsBefore;
        List<ConversationHistoryEntry> historyAfter = rt.conversationHistory(SESSION_A);

        int nextIdx = capturedRequests.size();
        responseHandler.set(r -> chatJson("收到，继续看下一步。", "继续看看", null, null, "none"));
        rt.submitTurn(turnReq("req-" + id + "-next", SESSION_A, followUpMessage).withCompanionId("aria"))
                .future().get(5, TimeUnit.SECONDS);
        List<String> outgoingAssistants = assistantMessages(capturedRequests.get(nextIdx));

        assertEquals("ok", r1.status, id);
        assertEquals(1, hitsDelta, id + ": must make 1 HTTP hit");
        assertEquals("NONE", r1.action.type, id + ": action.type");
        assertFalse(r1.actionAppliedVerified, id + ": actionAppliedVerified");
        assertFalse(r1.dialogue.isBlank(), id + ": blank fallback");
        for (String token : forbidden) {
            assertFalse(r1.dialogue.contains(token), id + ": dialogue leaked '" + token + "': " + r1.dialogue);
            assertTrue(r1.overheadBubble == null || !r1.overheadBubble.contains(token),
                    id + ": bubble leaked '" + token + "': " + r1.overheadBubble);
            assertTrue(r1.narration == null || !r1.narration.contains(token),
                    id + ": narration leaked '" + token + "': " + r1.narration);
            assertTrue(historyAfter.stream().filter(e -> ConversationHistoryEntry.ROLE_ASSISTANT.equals(e.role()))
                    .noneMatch(e -> e.text().contains(token)
                            || (e.narration() != null && e.narration().contains(token))),
                    id + ": history leaked '" + token + "'");
            assertTrue(outgoingAssistants.stream().noneMatch(m -> m.contains(token)),
                    id + ": next outgoing role=assistant leaked '" + token + "'");
        }
        if (planning) {
            assertEquals(List.of("ev-carried-01"), r1.planningResult.citedEvidenceIds(), id);
            assertEquals("先确认水车位置", r1.planningResult.immediateVerifiableStep(), id);
        } else {
            assertTrue(r1.missingFacts.contains("ordinary_dialogue_guard_fallback"),
                    id + ": missing guard note in " + r1.missingFacts);
        }
        if (seedWorried) {
            assertDiscardedCuesCleared(id, r1, rt, ui, discardedNarration);
            assertObservationPreserved(rt, "obs-discard", createdAt, expiresAt);
        } else if (seedObs) {
            assertNull(r1.narration, id + ": narration must be null");
            assertEquals("none", r1.gesture, id + ": gesture must be none");
            assertEquals("calm", r1.mood, id + ": mood must be calm");
            assertFalse(r1.moodExplicit, id + ": moodExplicit must be false");
            assertNull(r1.addressedObservationId, id + ": addressedObservationId must be null");
            assertTrue(ui.moodChanges.isEmpty(), id + ": expected 0 onMoodChanged, got " + ui.moodChanges);
            assertObservationPreserved(rt, "obs-discard", createdAt, expiresAt);
        }
    }

    private static String withCuesAndPendingObs(String rawJson, CapturedWireRequest req) {
        JsonObject inner = JsonParser.parseString(rawJson).getAsJsonObject();
        if (!inner.has("overhead_bubble") && inner.has("dialogue")) {
            inner.addProperty("overhead_bubble", inner.get("dialogue").getAsString());
        }
        inner.addProperty("narration", "Aria 有些开心");
        inner.addProperty("mood", "happy");
        inner.addProperty("gesture", "wave");
        JsonObject ctx = req.lastUserContext();
        if (ctx.has("pending_observation") && ctx.get("pending_observation").isJsonObject()) {
            inner.add("addressed_observation_id",
                    ctx.getAsJsonObject("pending_observation").get("observation_id"));
        }
        return wrapCompletion(inner.toString());
    }

    private static List<String> assistantMessages(CapturedWireRequest wire) {
        List<String> out = new ArrayList<>();
        for (JsonElement el : wire.messages()) {
            JsonObject msg = el.getAsJsonObject();
            if ("assistant".equals(msg.get("role").getAsString())) {
                out.add(msg.get("content").getAsString());
            }
        }
        return out;
    }

    private static String lastAssistantHistoryText(JavaTurnRuntime runtime, SessionContext session) {
        List<ConversationHistoryEntry> hist = runtime.conversationHistory(session);
        for (int i = hist.size() - 1; i >= 0; i--) {
            if (ConversationHistoryEntry.ROLE_ASSISTANT.equals(hist.get(i).role())) {
                return hist.get(i).text();
            }
        }
        throw new AssertionError("No assistant entry found in conversation history");
    }

    private static PlanningTurnBundle withGroundedReply(PlanningTurnBundle base, String groundedReplyZh) {
        return new PlanningTurnBundle(
                base.planningActive(), base.companionId(), base.planningIntent(), base.goalAction(),
                base.persistedGoalId(), base.handleLocallyWithoutCloud(), base.activeEvidence(),
                base.citedEvidenceIds(), base.inventoryAccounting(), base.proposedRoutes(),
                base.activeGoals(), base.preferences(), base.immediateVerifiableStep(),
                base.unknownUncertaintiesStated(), groundedReplyZh, base.groundedBubbleZh(),
                base.budget(), base.turnCloudCallsExpected(), base.guardNotes(), base.pendingMutation());
    }

    private static Object sessionStateLockOf(JavaTurnRuntime runtime) throws Exception {
        Field field = JavaTurnRuntime.class.getDeclaredField("sessionStateLock");
        field.setAccessible(true);
        return field.get(runtime);
    }

    private OpenAiCompatibleCloudProvider createCloudProvider(String apiKey) {
        return createCloudProvider(apiKey, 5_000);
    }

    private OpenAiCompatibleCloudProvider createCloudProvider(String apiKey, int timeoutMs) {
        String baseUrl = "http://127.0.0.1:" + serverPort + "/v1";
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential(apiKey, baseUrl);
        CloudProviderConfig cfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "gpt-4.1-mini", timeoutMs, 512);
        OpenAiCompatibleCloudProvider provider = new OpenAiCompatibleCloudProvider(() -> cfg, store);
        providersToShutdown.add(provider);
        return provider;
    }

    private static AmbientReactionRequest sampleAmbient(
            SessionContext session, String companionId, String targetName, String fact) {
        return new AmbientReactionRequest(
                session, companionId, CompanionMood.CALM,
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                fact, targetName, "前方", "minecraft:overworld", "day", 1.0d, List.of());
    }

    private static PendingCompanionObservation sampleObs(
            String id, String targetName, long createdAtMs, long expiresAtMs) {
        return new PendingCompanionObservation(
                id, PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "modx:item", targetName, "前方", 0, 0, 0, false,
                "发现" + targetName, "她留意到" + targetName, CompanionMood.CURIOUS, createdAtMs, expiresAtMs);
    }

    private static AriaProtocolModels.CompanionReplyResponse matchingReply(NativeTurnRequest req, String dialogue) {
        AriaProtocolModels.CompanionReplyResponse r = new AriaProtocolModels.CompanionReplyResponse();
        r.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        r.requestId = req.requestId();
        r.sessionId = req.session().sessionId();
        r.saveId = req.session().saveId();
        r.playerUuid = req.session().playerUuid();
        r.timestampMs = 100_500L;
        r.status = "ok";
        r.speaker = "Aria";
        r.mode = "java_live";
        r.dialogue = dialogue;
        r.overheadBubble = "好的";
        r.usage = new AriaProtocolModels.UsageStats();
        r.usage.inferenceRequests = 1;
        return r;
    }

    private static NativeModelProvider mockLiveProvider(
            BiFunction<NativeTurnRequest, CancellationToken, CompletableFuture<AriaProtocolModels.CompanionReplyResponse>> onReply,
            BiFunction<AmbientReactionRequest, CancellationToken, CompletableFuture<AmbientReactionResult>> onAmbient) {
        return new NativeModelProvider() {
            @Override public String providerId() { return "mock_live"; }
            @Override public String modeTag() { return "java_live"; }
            @Override public boolean isTestProvider() { return false; }
            @Override
            public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                    NativeTurnRequest request, CancellationToken cancellationToken) {
                if (onReply == null) {
                    return CompletableFuture.completedFuture(matchingReply(request, "ok"));
                }
                return onReply.apply(request, cancellationToken);
            }
            @Override
            public CompletableFuture<AmbientReactionResult> generateAmbientReaction(
                    AmbientReactionRequest request, CancellationToken cancellationToken) {
                if (onAmbient == null) {
                    return CompletableFuture.completedFuture(AmbientReactionResult.error());
                }
                return onAmbient.apply(request, cancellationToken);
            }
        };
    }

    private static PlanningToolExecutorPort stubToolExecutor() {
        return stubToolExecutor(PlanningToolExecutorPort.PlanningLoopConfig.defaults());
    }

    private static PlanningToolExecutorPort stubToolExecutor(PlanningToolExecutorPort.PlanningLoopConfig config) {
        return new PlanningToolExecutorPort() {
            @Override public PlanningLoopConfig loopConfig() { return config; }
            @Override public List<String> availableToolNames() { return List.of("inspect_held_item", "query_item_uses"); }
            @Override public boolean isExternalRetrievalAvailable() { return false; }
            @Override
            public PlanningToolResult executeTool(
                    PlanningToolRequest request, ExecutionContext context, CancellationToken cancellationToken) {
                PlanningEvidenceItem ev = new PlanningEvidenceItem(
                        "ev-tool-" + request.callId(), "held_item", EvidenceStatus.VERIFIED_CURRENT,
                        1_000L, 0L, "stub", "主手铁锭 6 个", false, "", Map.of());
                return new PlanningToolResult(
                        request.callId(), request.toolName(), true, true, "OK",
                        "主手铁锭 6 个", List.of(ev), List.of(), List.of());
            }
        };
    }

    private static void awaitInsidePreDeadlineWindow(long submitNanos, long turnTimeoutMs)
            throws InterruptedException {
        long safetyMarginMs = Math.max(40L, Math.min(2_500L, turnTimeoutMs / 4L));
        long targetElapsedMs = turnTimeoutMs - Math.max(20L, (safetyMarginMs * 3L) / 4L);
        long waitNanos = (submitNanos + TimeUnit.MILLISECONDS.toNanos(targetElapsedMs)) - System.nanoTime();
        if (waitNanos > 0L) {
            new CountDownLatch(1).await(waitNanos, TimeUnit.NANOSECONDS);
        }
    }

    private JavaTurnRuntime track(JavaTurnRuntime runtime) {
        runtimesToShutdown.add(runtime);
        return runtime;
    }

    private static NativeTurnRequest turnReq(String requestId, SessionContext session, String message) {
        return new NativeTurnRequest(
                requestId,
                session,
                message,
                false,
                MainHandState.PRESENT,
                HELD_IRON,
                100_000L,
                "minecraft:overworld",
                List.of());
    }

    private static String chatJson(String dialogue, String bubble, String narration, String mood, String gesture) {
        JsonObject inner = new JsonObject();
        inner.addProperty("dialogue", dialogue);
        if (bubble != null) {
            inner.addProperty("overhead_bubble", bubble);
        }
        if (narration != null) {
            inner.addProperty("narration", narration);
        }
        if (mood != null) {
            inner.addProperty("mood", mood);
        }
        if (gesture != null) {
            inner.addProperty("gesture", gesture);
        }
        return wrapCompletion(inner.toString());
    }

    private static String ambientJson(String notice, String mood, String gesture, boolean lookAtTarget) {
        JsonObject inner = new JsonObject();
        inner.addProperty("system_notice", notice);
        inner.addProperty("mood", mood);
        inner.addProperty("gesture", gesture);
        inner.addProperty("look_at_target", lookAtTarget);
        return wrapCompletion(inner.toString());
    }

    private static String wrapCompletion(String content) {
        JsonObject root = new JsonObject();
        root.addProperty("id", "chatcmpl-w3-rt");
        root.addProperty("model", "gpt-4.1-mini");
        JsonArray choices = new JsonArray();
        JsonObject choice = new JsonObject();
        choice.addProperty("index", 0);
        JsonObject msg = new JsonObject();
        msg.addProperty("role", "assistant");
        msg.addProperty("content", content);
        choice.add("message", msg);
        choice.addProperty("finish_reason", "stop");
        choices.add(choice);
        root.add("choices", choices);
        JsonObject usage = new JsonObject();
        usage.addProperty("prompt_tokens", 120);
        usage.addProperty("completion_tokens", 40);
        usage.addProperty("total_tokens", 160);
        root.add("usage", usage);
        return root.toString();
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void seedWorriedMoodOverLoopback(JavaTurnRuntime runtime, String requestId) throws Exception {
        responseHandler.set(req -> chatJson("前面有点危险。", "小心", null, "worried", "alert_stance"));
        AriaProtocolModels.CompanionReplyResponse seed = runtime.submitTurn(
                turnReq(requestId, SESSION_A, "前面安全吗？").withCompanionId("aria"))
                .future().get(5, TimeUnit.SECONDS);
        assertEquals("ok", seed.status);
        assertEquals(CompanionMood.WORRIED, runtime.currentMood(SESSION_A));
    }

    private static NativeTurnRequest turnReqWithItem(
            String requestId, SessionContext session, String message, HeldItemSnapshot item) {
        return new NativeTurnRequest(
                requestId,
                session,
                message,
                false,
                MainHandState.PRESENT,
                item,
                100_000L,
                "minecraft:overworld",
                List.of()).withCompanionId("aria");
    }

    private static String chatJsonWithActionNone(
            String dialogue, String bubble, String narration, String mood, String gesture) {
        JsonObject inner = new JsonObject();
        inner.addProperty("dialogue", dialogue);
        if (bubble != null) {
            inner.addProperty("overhead_bubble", bubble);
        }
        if (narration != null) {
            inner.addProperty("narration", narration);
        }
        if (mood != null) {
            inner.addProperty("mood", mood);
        }
        if (gesture != null) {
            inner.addProperty("gesture", gesture);
        }
        JsonObject action = new JsonObject();
        action.addProperty("type", "NONE");
        inner.add("action", action);
        inner.addProperty("actionAppliedVerified", false);
        return wrapCompletion(inner.toString());
    }

    private static AriaProtocolModels.CompanionReplyResponse worriedSeedReply(NativeTurnRequest req) {
        AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "前面有点危险。");
        r.mood = CompanionMood.WORRIED.id();
        r.moodExplicit = true;
        return r;
    }

    private static String chatJsonEchoingPendingObs(
            CapturedWireRequest req, String dialogue, String bubble, String narration, String mood, String gesture) {
        JsonObject inner = new JsonObject();
        inner.addProperty("dialogue", dialogue);
        if (bubble != null) {
            inner.addProperty("overhead_bubble", bubble);
        }
        if (narration != null) {
            inner.addProperty("narration", narration);
        }
        if (mood != null) {
            inner.addProperty("mood", mood);
        }
        if (gesture != null) {
            inner.addProperty("gesture", gesture);
        }
        JsonObject ctx = req.lastUserContext();
        if (ctx.has("pending_observation") && ctx.get("pending_observation").isJsonObject()) {
            JsonElement idEl = ctx.getAsJsonObject("pending_observation").get("observation_id");
            if (idEl != null && idEl.isJsonPrimitive() && idEl.getAsJsonPrimitive().isString()) {
                inner.addProperty("addressed_observation_id", idEl.getAsString());
            }
        }
        return wrapCompletion(inner.toString());
    }

    private static void assertObservationPreserved(
            JavaTurnRuntime rt, String expectedId, long expectedCreatedAt, long expectedExpiresAt) {
        PendingCompanionObservation stored = rt.peekPendingObservation(SESSION_A).orElseThrow(
                () -> new AssertionError("Expected pending observation " + expectedId + " to remain stored"));
        assertEquals(expectedId, stored.observationId());
        assertEquals(expectedCreatedAt, stored.createdAtMs(), "createdAtMs must not change on retention");
        assertEquals(expectedExpiresAt, stored.expiresAtMs(), "expiresAtMs (TTL) must not reset on retention");
    }

    private static void assertNoCoordsOnWire(String rawBody, String... coordLiterals) {
        for (String lit : coordLiterals) {
            assertFalse(rawBody.contains(lit), "Wire body must not contain coord: " + lit);
        }
        assertFalse(rawBody.contains("target_pos_"));
        assertFalse(rawBody.contains("targetPos"));
        assertFalse(rawBody.contains("hasTargetPos"));
    }

    private static AriaProtocolModels.CompanionReplyResponse blankToolOnlyReplyWithCues(
            NativeTurnRequest req, String callId, String narration) {
        AriaProtocolModels.CompanionReplyResponse r = matchingReply(req, "");
        r.requestedPlanningTools = List.of(
                new PlanningToolRequest(callId, "inspect_held_item", Map.of(), "check"));
        r.overheadBubble = "丢弃的旧气泡";
        r.narration = narration;
        r.gesture = CompanionGesture.WAVE.id();
        r.mood = CompanionMood.HAPPY.id();
        r.moodExplicit = true;
        r.addressedObservationId = "obs-discard";
        return r;
    }

    private static void assertDiscardedCuesCleared(
            String label,
            AriaProtocolModels.CompanionReplyResponse reply,
            JavaTurnRuntime rt,
            RecordingUiCallback ui,
            String discardedNarration) {
        assertNull(reply.narration, label + ": discarded narration must be null");
        assertNotNull(reply.overheadBubble, label + ": fallback overheadBubble must be populated");
        assertFalse(reply.overheadBubble.isBlank(), label + ": fallback overheadBubble must not be blank");
        assertNotEquals("丢弃的旧气泡", reply.overheadBubble, label + ": discarded overheadBubble must be replaced");
        assertNull(reply.addressedObservationId, label + ": addressedObservationId must be cleared");
        assertEquals("obs-discard", rt.peekPendingObservation(SESSION_A).orElseThrow().observationId(),
                label + ": pending observation must remain stored");
        assertEquals("none", reply.gesture, label + ": gesture must reset to none");
        assertEquals("calm", reply.mood, label + ": mood must reset to calm");
        assertFalse(reply.moodExplicit, label + ": moodExplicit must be false");
        assertEquals(CompanionMood.WORRIED, rt.currentMood(SESSION_A), label + ": prior WORRIED mood must stay");
        assertTrue(ui.moodChanges.isEmpty(), label + ": expected 0 onMoodChanged, got " + ui.moodChanges);
        assertTrue(rt.conversationHistory(SESSION_A).stream()
                        .noneMatch(e -> discardedNarration.equals(e.narration())),
                label + ": history must not contain discarded narration");
    }

    private static Throwable awaitFailureOrNull(
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future) throws Exception {
        try {
            future.get(5, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException ex) {
            return ex.getCause();
        }
    }

    private static void assertCancelledTurnException(Throwable failure, String expectedReason) {
        assertNotNull(failure, "Expected NativeTurnException(cancelled), but future succeeded");
        assertInstanceOf(NativeTurnException.class, failure);
        NativeTurnException nte = (NativeTurnException) failure;
        assertEquals("cancelled", nte.errorCode());
        assertTrue(nte.userMessage().contains(expectedReason),
                "Expected reason '" + expectedReason + "' in message: " + nte.userMessage());
    }

    private static PlanningTurnBundle samplePlanningBundle(
            String companionId,
            boolean handleLocallyWithoutCloud,
            PlanningGoalAction goalAction,
            String persistedGoalId,
            PendingMemoryMutation mutation) {
        return samplePlanningBundle(
                companionId, handleLocallyWithoutCloud, goalAction, persistedGoalId, mutation, "先确认水车位置");
    }

    private static PlanningTurnBundle samplePlanningBundle(
            String companionId,
            boolean handleLocallyWithoutCloud,
            PlanningGoalAction goalAction,
            String persistedGoalId,
            PendingMemoryMutation mutation,
            String groundedBubbleZh) {
        PlanningEvidenceItem ev = new PlanningEvidenceItem(
                "ev-carried-01", "carried_inventory", EvidenceStatus.VERIFIED_CURRENT,
                10_000L, 0L, "inventory_awareness", "背包铁锭 x6", false, "", Map.of());
        return new PlanningTurnBundle(
                true,
                companionId,
                handleLocallyWithoutCloud ? "GOAL_SELECTION_CONFIRM" : "OPEN_LOOT_PLANNING",
                goalAction,
                persistedGoalId,
                handleLocallyWithoutCloud,
                List.of(ev),
                List.of("ev-carried-01"),
                List.of(),
                List.of(),
                List.of(),
                PlayerPreferenceProfile.empty(companionId),
                "先确认水车位置",
                List.of(),
                "当前建议先准备机械冲压机，下一步确认水车位置。",
                groundedBubbleZh,
                PlanningQueryBudget.empty(),
                handleLocallyWithoutCloud ? 0 : 1,
                List.of(),
                mutation);
    }

    private static PlanningMemoryPort countingMemoryPort(AtomicInteger writes) {
        return countingMemoryPort(writes, new AtomicReference<>("aria"));
    }

    private static PlanningMemoryPort countingMemoryPort(
            AtomicInteger writes, AtomicReference<String> companionIdRef) {
        return new PlanningMemoryPort() {
            @Override
            public SavePlayerPlanningSnapshot loadSnapshot(SessionContext session) {
                return new SavePlayerPlanningSnapshot(
                        session.saveId(), session.playerUuid(),
                        PlayerPreferenceProfile.empty(companionIdRef.get()),
                        List.of(), null, null, false, "");
            }
            @Override public Optional<SessionProposalState> getSessionProposals(SessionContext session) {
                return Optional.empty();
            }
            @Override public void recordSessionProposals(SessionContext session, SessionProposalState proposals) {
                writes.incrementAndGet();
            }
            @Override public void clearSessionProposals(SessionContext session) {}
            @Override public SelectionResolution resolvePlayerSelection(
                    SessionContext session, String playerMessage, String explicitRouteIdOrNull) {
                return SelectionResolution.noActiveProposals();
            }
            @Override public MemoryMutationOutcome applyGuardedMutation(
                    SessionContext session, PendingMemoryMutation mutation, boolean turnStillCurrentAndUninterrupted) {
                writes.incrementAndGet();
                String id = mutation.goalToUpsert() != null ? mutation.goalToUpsert().goalId() : null;
                return MemoryMutationOutcome.applied(mutation.hasDurableMutation(), id);
            }
            @Override public void onSessionEnded(SessionContext session) {}
            @Override public Optional<HomeCoordinate> getHome(SessionContext session) { return Optional.empty(); }
            @Override public void setHome(SessionContext session, HomeCoordinate home) { writes.incrementAndGet(); }
        };
    }

    private static final class RecordingUiCallback implements DialogueUiCallback {
        final List<PendingCompanionObservation> ambientObservations = new CopyOnWriteArrayList<>();
        final List<String> moodChanges = new CopyOnWriteArrayList<>();
        final AtomicInteger totalCallbacks = new AtomicInteger(0);

        @Override public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
            totalCallbacks.incrementAndGet();
        }
        @Override public void onError(String requestId, String errorCode, String userMessage) {
            totalCallbacks.incrementAndGet();
        }
        @Override public void onPendingChanged(boolean pending, String activeRequestId) {
            totalCallbacks.incrementAndGet();
        }
        @Override public void onConnectionStateChanged(ConnectionState state, String detail) {
            totalCallbacks.incrementAndGet();
        }
        @Override public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
            totalCallbacks.incrementAndGet();
        }
        @Override public void onSessionChanged(SessionContext newSession) {
            totalCallbacks.incrementAndGet();
        }

        @Override
        public void onAmbientObservation(PendingCompanionObservation observation) {
            totalCallbacks.incrementAndGet();
            if (observation != null) {
                ambientObservations.add(observation);
            }
        }

        @Override
        public void onMoodChanged(CompanionMood mood, String reason) {
            totalCallbacks.incrementAndGet();
            moodChanges.add((mood == null ? "null" : mood.id()) + ":" + (reason == null ? "" : reason));
        }
    }
}
