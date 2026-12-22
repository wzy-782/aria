package com.aria.companion.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TurnTraceRecorderTest {

    private static final SessionContext SESSION_A =
            new SessionContext("sess-a", "save-a", "aaaaaaaa-1111-2222-3333-444444444444");
    private static final SessionContext SESSION_B =
            new SessionContext("sess-b", "save-b", "bbbbbbbb-1111-2222-3333-444444444444");

    @TempDir
    Path tempDir;

    @Test
    void defaultOffRecordsNothingAndWritesZeroFiles() {
        TurnTraceRecorder recorder = new TurnTraceRecorder(false, () -> 1_800_000_000_000L);
        assertFalse(recorder.isEnabled());
        TurnTracePort.TraceStatus status = recorder.status(SESSION_A);
        assertFalse(status.enabled());
        assertFalse(status.propertyEnabled());
        assertEquals(0, status.recordedTurns());
        assertEquals(20, status.maxTurns());

        assertNull(recorder.beginTurn(
                SESSION_A, "req-1", 1_000L, System.nanoTime(), "aria", false,
                "hello", TurnTraceRecorder.CapturedContextSummary.EMPTY));
        recorder.record(SESSION_A, new TurnTraceRecorder.TurnTrace(
                "req-1", 1_000L, "aria", false, "hello", null,
                List.of(), List.of(), "hi", "", "", 5L, List.of()));
        assertEquals(0, recorder.status(SESSION_A).recordedTurns());
        assertEquals(0, tempDir.toFile().list().length);
    }

    @Test
    void propertyEnabledStartsOnCapsAt20TurnsAnd4SessionsAndIsolates() {
        TurnTraceRecorder recorder = new TurnTraceRecorder(true, () -> 1_800_000_000_000L);
        assertTrue(recorder.isEnabled());
        assertTrue(recorder.status(SESSION_A).propertyEnabled());

        for (int i = 1; i <= 25; i++) {
            var b = recorder.beginTurn(
                    SESSION_A, "req-" + i, i * 100L, System.nanoTime(), "aria", false,
                    "msg-" + i, TurnTraceRecorder.CapturedContextSummary.EMPTY);
            recorder.record(SESSION_A, b.buildOnce("reply-" + i, "", ""));
        }
        assertEquals(20, recorder.status(SESSION_A).recordedTurns());
        List<TurnTraceRecorder.TurnTrace> snap = recorder.snapshot(SESSION_A);
        assertEquals("req-6", snap.getFirst().requestId());
        assertEquals("req-25", snap.getLast().requestId());
        assertEquals(0, recorder.status(SESSION_B).recordedTurns());

        // 4-session LRU cap evicts oldest session.
        for (int s = 1; s <= 4; s++) {
            SessionContext other = new SessionContext("s-" + s, "save-" + s, "p-" + s);
            var b = recorder.beginTurn(other, "r-" + s, 1L, System.nanoTime(), "ember", false, "hi", null);
            recorder.record(other, b.buildOnce("ok", "", ""));
        }
        assertEquals(0, recorder.status(SESSION_A).recordedTurns());

        // Zero disk writes before explicit export.
        assertEquals(0, tempDir.toFile().list().length);
    }

    @Test
    void runtimeRecordsRoundsToolsUsageFinishReasonRedactsSecretsExportsMarkdownAndClearsOnSessionChange()
            throws Exception {
        AtomicInteger round = new AtomicInteger(0);
        NativeModelProvider provider = new NativeModelProvider() {
            @Override public String providerId() { return "trace-stub"; }
            @Override public String modeTag() { return "java_live"; }
            @Override public boolean isTestProvider() { return false; }
            @Override public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                    NativeTurnRequest req, CancellationToken token) {
                AriaProtocolModels.CompanionReplyResponse r = new AriaProtocolModels.CompanionReplyResponse();
                r.requestId = req.requestId();
                r.sessionId = req.session().sessionId();
                r.saveId = req.session().saveId();
                r.playerUuid = req.session().playerUuid();
                r.status = "ok";
                r.speaker = "Aria";
                r.mode = "java_live";
                r.usage = new AriaProtocolModels.UsageStats();
                r.usage.promptTokens = 120;
                r.usage.completionTokens = 30;
                r.usage.totalTokens = 150;
                r.usage.reasoningTokens = 10;
                r.usage.inferenceRequests = 1;
                if (round.incrementAndGet() == 1) {
                    r.dialogue = "";
                    r.finishReason = "tool_calls";
                    r.nativeToolCalls = true;
                    r.rawModelContent = "Authorization: Bearer super-secret-token-123";
                    r.requestedPlanningTools = List.of(new PlanningToolRequest(
                            "call_1", "inspect_item", Map.of("item", "demo:blade", "query", "sk-argsecret999"), ""));
                } else {
                    r.dialogue = "这把剑可用铁锭修补，忽略 sk-replysecret888。";
                    r.finishReason = "stop";
                    r.rawModelContent = r.dialogue;
                }
                return CompletableFuture.completedFuture(r);
            }
        };

        PlanningToolExecutorPort executor = new PlanningToolExecutorPort() {
            @Override public PlanningLoopConfig loopConfig() { return PlanningLoopConfig.defaults(); }
            @Override public List<String> availableToolNames() { return List.of("inspect_item"); }
            @Override public boolean isExternalRetrievalAvailable() { return false; }
            @Override public PlanningToolResult executeTool(
                    PlanningToolRequest req, ExecutionContext ctx, CancellationToken token) {
                ExternalDocumentEvidence doc = new ExternalDocumentEvidence(
                        "d1", "DemoWiki", "https://wiki.example.org/blade?api_key=leakme",
                        "Blade", "demo", "1.0", "1.20.1", "Blade uses iron ingots.",
                        true, false, true, 10L);
                return new PlanningToolResult(
                        req.callId(), req.toolName(), true, false, "OK", "ok",
                        List.of(), List.of(doc), List.of("note_ok"),
                        "repair=iron_ingot\nBearer tool-bearer-secret-456", true);
            }
        };

        JavaTurnRuntime rt = JavaTurnRuntime.forLiveCloud(provider, 5_000L);
        try {
            rt.setPlanningToolExecutor(executor);
            rt.onSessionChanged(SESSION_A);
            TurnTracePort trace = rt.turnTracePort();
            assertFalse(trace.isEnabled());

            // Enable and run one multi-round turn.
            trace.setEnabled(true);
            TurnGameContextCapture gameCtx = new TurnGameContextCapture(
                    MainHandCaptureResult.empty("minecraft:overworld", 1_000L),
                    null, List.of(), List.of(), EvidenceStatus.VERIFIED_CURRENT,
                    "block", "minecraft:chest", "Chest", 12345, 67, -98765,
                    null, null, 1_000L, "minecraft:overworld", List.of(),
                    null, null, "minecraft:plains");
            NativeTurnRequest req = new NativeTurnRequest(
                    "req-trace-1", SESSION_A, "看看 sk-usersecret777 和 Bearer user-tok-1",
                    false, HeldItemSnapshot.emptyHand(), 1_000L, "minecraft:overworld", List.of())
                    .withGameContext(gameCtx);
            rt.submitTurn(req).future().get(5, TimeUnit.SECONDS);

            assertEquals(1, trace.status(SESSION_A).recordedTurns());
            assertEquals(0, trace.status(SESSION_B).recordedTurns());

            Path exportDir = tempDir.resolve("exports");
            assertFalse(Files.exists(exportDir), "No directory created before explicit export");
            TurnTracePort.ExportResult exported = trace.export(exportDir, SESSION_A);
            assertEquals(1, exported.turnCount());
            assertTrue(exported.bytesWritten() > 0);
            assertTrue(exported.filePath().getFileName().toString().matches("trace-\\d{8}-\\d{6}-[0-9a-f]{8}\\.md"));

            String md = Files.readString(exported.filePath(), StandardCharsets.UTF_8);
            assertTrue(md.contains("# Aria Turn Trace"));
            assertTrue(md.contains("req-trace-1"));
            assertTrue(md.contains("minecraft:plains"));
            assertTrue(md.contains("finish_reason: `tool_calls`"));
            assertTrue(md.contains("finish_reason: `stop`"));
            assertTrue(md.contains("native_tool_calls: true"));
            assertTrue(md.contains("inspect_item"));
            assertTrue(md.contains("prompt=120, completion=30, total=150"));
            assertTrue(md.contains("reasoning=10"));
            assertTrue(md.contains("version_mismatch=true"));
            assertTrue(md.contains("https://wiki.example.org/blade"));
            assertTrue(md.contains("[REDACTED]"));

            // Secrets, query keys, player UUID, and target coordinates must never appear.
            for (String forbidden : List.of(
                    "sk-usersecret777", "sk-argsecret999", "sk-replysecret888",
                    "super-secret-token-123", "tool-bearer-secret-456", "user-tok-1",
                    "leakme", SESSION_A.playerUuid(), "12345", "-98765")) {
                assertFalse(md.contains(forbidden), "Exported trace leaked: " + forbidden);
            }

            // Symlink export directory is rejected.
            Path linkDir = tempDir.resolve("exports-link");
            Files.createSymbolicLink(linkDir, exportDir);
            assertThrows(IOException.class, () -> trace.export(linkDir, SESSION_A));

            // Session change clears SESSION_A traces.
            rt.onSessionChanged(SESSION_B);
            assertEquals(0, trace.status(SESSION_A).recordedTurns());
            assertEquals(0, trace.status(SESSION_B).recordedTurns());

            // clear(session) works on active session.
            round.set(1);
            rt.submitTurn(new NativeTurnRequest(
                    "req-trace-2", SESSION_B, "hi", false, HeldItemSnapshot.emptyHand(),
                    2_000L, "minecraft:overworld", List.of())).future().get(5, TimeUnit.SECONDS);
            assertEquals(1, trace.status(SESSION_B).recordedTurns());
            trace.clear(SESSION_B);
            assertEquals(0, trace.status(SESSION_B).recordedTurns());
        } finally {
            rt.shutdown();
        }
    }

    @Test
    void exportRejectsSymlinkedParentDirectoryBeforeCreatingDirectories() throws Exception {
        TurnTraceRecorder recorder = new TurnTraceRecorder(true, () -> 1_800_000_000_000L);
        var b = recorder.beginTurn(SESSION_A, "req-sym", 1L, System.nanoTime(), "aria", false, "hi", null);
        recorder.record(SESSION_A, b.buildOnce("ok", "", ""));

        Path gameDir = Files.createDirectory(tempDir.resolve("game"));
        Path outside = Files.createDirectory(tempDir.resolve("outside"));
        Path linkedRuntime = gameDir.resolve(".aria_runtime");
        Files.createSymbolicLink(linkedRuntime, outside);

        // 1) .aria_runtime symlinked, exports does not exist yet -> rejected without creating outside/exports.
        assertThrows(IOException.class, () -> recorder.export(linkedRuntime.resolve("exports"), SESSION_A));
        assertFalse(Files.exists(outside.resolve("exports")));

        // 2) .aria_runtime symlinked, exports already exists inside outside -> still rejected, no file written.
        Path outsideExports = Files.createDirectory(outside.resolve("exports"));
        assertThrows(IOException.class, () -> recorder.export(linkedRuntime.resolve("exports"), SESSION_A));
        assertEquals(0, outsideExports.toFile().list().length);

        // 3) Nested path under symlinked .aria_runtime -> rejected.
        assertThrows(IOException.class, () -> recorder.export(linkedRuntime.resolve("exports/nested"), SESSION_A));
        assertFalse(Files.exists(outsideExports.resolve("nested")));

        // 4) Dangling symlinked parent -> rejected.
        Path dangling = gameDir.resolve("dangling-parent");
        Files.createSymbolicLink(dangling, tempDir.resolve("does-not-exist"));
        assertThrows(IOException.class, () -> recorder.export(dangling.resolve("exports"), SESSION_A));
        assertFalse(Files.exists(tempDir.resolve("does-not-exist")));

        // 5) Real .aria_runtime/exports under a symlinked ancestor (like OS /var -> /private/var) still works.
        Path realRoot = Files.createDirectory(tempDir.resolve("real-root"));
        Path realInstance = Files.createDirectory(realRoot.resolve("instance"));
        Path rootLink = tempDir.resolve("os-root-link");
        Files.createSymbolicLink(rootLink, realRoot);
        var ok = recorder.export(rootLink.resolve("instance/.aria_runtime/exports"), SESSION_A);
        assertTrue(Files.exists(ok.filePath()));
        assertTrue(Files.exists(realInstance.resolve(".aria_runtime/exports")));
    }

    @Test
    void nonSkApiKeysAreRedactedOnRecordAndExportWithoutStoringKey() throws Exception {
        String key1 = "AIzaSyDemoSecret123456";
        String key2 = "gsk_demo_export_secret_7890";
        AtomicReference<String> activeKey = new AtomicReference<>(key1);
        TurnTraceRecorder recorder = new TurnTraceRecorder(true, () -> 1_800_000_000_000L, activeKey::get);

        var b1 = recorder.beginTurn(
                SESSION_A, "req-k1", 1L, System.nanoTime(), "aria", false,
                "my key is " + key1 + " and later " + key2,
                new TurnTraceRecorder.CapturedContextSummary("overworld", "plains", "", "", "", 0, "", key1));
        b1.recordRound(1, false, "stop", true, "raw " + key1, null, 5L);
        b1.attachToolResults(
                1,
                List.of(new PlanningToolRequest("c1", "inspect_item", Map.of("q", key1), "")),
                List.of(new PlanningToolResult("c1", "inspect_item", true, false, "OK", "ok",
                        List.of(), List.of(), List.of(), "out " + key1, false)),
                List.of());
        recorder.record(SESSION_A, b1.buildOnce("reply " + key1, "", ""));

        // Clear key1: snapshot must already have key1 redacted.
        activeKey.set(null);
        TurnTraceRecorder.TurnTrace snap = recorder.snapshot(SESSION_A).getFirst();
        assertFalse(snap.toString().contains(key1), snap.toString());
        assertTrue(snap.playerMessage().contains("[REDACTED]"));

        // Confirm key1 was NOT cached by the recorder.
        var b2 = recorder.beginTurn(SESSION_A, "req-k2", 2L, System.nanoTime(), "aria", false, "plain " + key1, null);
        assertTrue(b2.buildOnce("ok", "", "").playerMessage().contains(key1));

        // Rotate supplier to key2 before export: export scrubs key2 from the previously recorded turn too.
        activeKey.set(key2);
        var exported = recorder.export(tempDir.resolve("k-exports"), SESSION_A);
        String md = Files.readString(exported.filePath(), StandardCharsets.UTF_8);
        assertFalse(md.contains(key1), md);
        assertFalse(md.contains(key2), md);

        // #23: turn begun while enabled is dropped if disabled and cleared before record().
        var b3 = recorder.beginTurn(SESSION_A, "req-k3", 3L, System.nanoTime(), "aria", false, "late", null);
        TurnTraceRecorder.TurnTrace late = b3.buildOnce("late", "", "");
        recorder.setEnabled(false);
        recorder.clear(SESSION_A);
        recorder.record(SESSION_A, late);
        assertEquals(0, recorder.status(SESSION_A).recordedTurns());
    }
}
