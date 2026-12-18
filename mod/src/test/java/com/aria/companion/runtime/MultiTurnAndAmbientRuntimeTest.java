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
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.providers.SessionCredentialStore;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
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
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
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
    private final List<CapturedWireRequest> capturedRequests = new CopyOnWriteArrayList<>();
    private final AtomicReference<Function<CapturedWireRequest, String>> responseHandler = new AtomicReference<>();
    private final List<JavaTurnRuntime> runtimesToShutdown = new ArrayList<>();
    private final List<OpenAiCompatibleCloudProvider> providersToShutdown = new ArrayList<>();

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
        capturedRequests.clear();
        responseHandler.set(req -> chatJson("收到，我明白了。", "已收到", null, "calm", "none"));
        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "w3-runtime-loopback-http");
            t.setDaemon(true);
            return t;
        }));
        mockServer.createContext("/", exchange -> {
            byte[] bytes = exchange.getRequestBody().readAllBytes();
            String raw = new String(bytes, StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
            CapturedWireRequest captured = new CapturedWireRequest(raw, root, bytes.length);
            capturedRequests.add(captured);
            httpHits.incrementAndGet();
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

        // Switch to Save B: must wipe Save A's history, mood, pendingObservation, and rate limiter
        runtime.onSessionChanged(SESSION_B);
        assertTrue(runtime.conversationHistory(SESSION_A).isEmpty());
        assertEquals(CompanionMood.CALM, runtime.currentMood(SESSION_A));
        assertTrue(runtime.peekPendingObservation(SESSION_A).isEmpty());
        assertEquals(0, runtime.ambientRateLimiter().callsInLastHour(SESSION_A));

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
        assertEquals(3, followUpWire.messages().size()); // system + ambient(assistant) + current user
        JsonObject ambientHistMsg = followUpWire.messages().get(1).getAsJsonObject();
        assertEquals("assistant", ambientHistMsg.get("role").getAsString());
        assertEquals("[刚才的见闻] Aria 忽然停步，偏头盯着右前方那座陌生基座。", ambientHistMsg.get("content").getAsString());

        JsonObject followUpCtx = followUpWire.lastUserContext();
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

    private OpenAiCompatibleCloudProvider createCloudProvider(String apiKey) {
        String baseUrl = "http://127.0.0.1:" + serverPort + "/v1";
        SessionCredentialStore store = new SessionCredentialStore();
        store.setSessionCredential(apiKey, baseUrl);
        CloudProviderConfig cfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "gpt-4.1-mini", 5_000, 512);
        OpenAiCompatibleCloudProvider provider = new OpenAiCompatibleCloudProvider(() -> cfg, store);
        providersToShutdown.add(provider);
        return provider;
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
