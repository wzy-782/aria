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
                List.of(), List.of(), "hi", "", "", 5L));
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
}
