package com.aria.companion.runtime;

import static org.junit.jupiter.api.Assertions.*;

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
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnToolContext;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.providers.SessionCredentialStore;
import com.google.gson.JsonArray;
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
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
            return chatJson("刚才右前方那座符文基座有点不对劲，先别贸然碰它。", "右前方基座有异", "她压低声音朝那边扬了扬下巴", "alert", "alert_stance");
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
            case 3 -> chatJson("水轮轴心缺油了，先停下来看看。", "检查水轮", null, "focused", "nod");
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

        // 4) ActiveAmbient timeout capped at <= 10,000 ms even when defaultTimeoutMs = 60,000 ms + post-dispatch cancel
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
        assertTrue(delayMs > 0L && delayMs <= 10_000L,
                "Ambient timeout delay must be capped at <= 10,000 ms, got " + delayMs);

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
        return new PlanningToolExecutorPort() {
            @Override public PlanningLoopConfig loopConfig() { return PlanningLoopConfig.defaults(); }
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

    private static final class RecordingUiCallback implements DialogueUiCallback {
        final List<PendingCompanionObservation> ambientObservations = new CopyOnWriteArrayList<>();
        final List<String> moodChanges = new CopyOnWriteArrayList<>();

        @Override public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {}
        @Override public void onError(String requestId, String errorCode, String userMessage) {}
        @Override public void onPendingChanged(boolean pending, String activeRequestId) {}
        @Override public void onConnectionStateChanged(ConnectionState state, String detail) {}
        @Override public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}
        @Override public void onSessionChanged(SessionContext newSession) {}

        @Override
        public void onAmbientObservation(PendingCompanionObservation observation) {
            if (observation != null) {
                ambientObservations.add(observation);
            }
        }

        @Override
        public void onMoodChanged(CompanionMood mood, String reason) {
            moodChanges.add((mood == null ? "null" : mood.id()) + ":" + (reason == null ? "" : reason));
        }
    }
}
