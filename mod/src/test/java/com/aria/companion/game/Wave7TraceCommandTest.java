package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnTracePort;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Wave7TraceCommandTest {

    private static final SessionContext SESSION = new SessionContext("sess-1", "save-1", "player-1");

    @TempDir
    Path tempDir;

    @Test
    void registersTraceSubcommandsAndRejectsNonPlayerSource() throws Exception {
        AriaBridgeService bridge = new AriaBridgeService(stubRuntime(TurnTracePort.NONE));
        try {
            GameEventCapture capture = new GameEventCapture(bridge);
            CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
            capture.registerCommands(dispatcher);

            CommandNode<CommandSourceStack> traceNode = dispatcher.getRoot().getChild("aria").getChild("trace");
            assertNotNull(traceNode);
            assertNotNull(traceNode.getCommand());
            for (String sub : Set.of("status", "on", "off", "clear", "export")) {
                CommandNode<CommandSourceStack> child = traceNode.getChild(sub);
                assertNotNull(child, "Missing /aria trace " + sub);
                assertNotNull(child.getCommand(), "Non-executable /aria trace " + sub);
            }

            List<String> failures = new ArrayList<>();
            CommandSource sink = new CommandSource() {
                @Override public void sendSystemMessage(Component msg) { failures.add(msg.getString()); }
                @Override public boolean acceptsSuccess() { return true; }
                @Override public boolean acceptsFailure() { return true; }
                @Override public boolean shouldInformAdmins() { return false; }
            };
            CommandSourceStack console = new CommandSourceStack(
                    sink, Vec3.ZERO, Vec2.ZERO, null, 4, "console", Component.literal("console"), null, null);
            for (String cmd : List.of(
                    "aria trace", "aria trace status", "aria trace on",
                    "aria trace off", "aria trace clear", "aria trace export")) {
                assertEquals(0, dispatcher.execute(cmd, console), cmd);
            }
            assertEquals(6, failures.size());
        } finally {
            bridge.shutdown();
        }
    }

    @Test
    void traceHandlersFallBackToBridgeOverrideAndNeverLeakRawExportPath() {
        FakeTracePort bridgePort = new FakeTracePort(true, 3, 20);
        FakeTracePort overridePort = new FakeTracePort(false, 5, 16);
        AriaBridgeService bridge = new AriaBridgeService(stubRuntime(bridgePort));
        try {
            GameEventCapture capture = new GameEventCapture(bridge);
            assertSame(bridgePort, capture.getTurnTracePort());

            List<Component> out = new ArrayList<>();
            assertEquals(1, capture.runTraceStatus(SESSION, out::add));
            TranslatableContents statusTc = (TranslatableContents) out.get(0).getContents();
            assertEquals("message.aria.trace_status", statusTc.getKey());
            assertEquals(4, statusTc.getArgs().length);
            assertTrue(out.get(0).getString().contains("3/20"));
            assertTrue(out.get(0).getString().contains("关闭"));
            assertTrue(out.get(0).getString().contains("开启"));

            // Override port
            capture.setTurnTracePort(overridePort);
            assertSame(overridePort, capture.getTurnTracePort());
            capture.setMemoryExportDir(tempDir);

            out.clear();
            assertEquals(1, capture.runTraceToggle(SESSION, true, out::add));
            assertTrue(overridePort.enabled);
            assertEquals("message.aria.trace_enabled", keyOf(out.get(0)));
            assertTrue(out.get(0).getString().contains("/aria trace export"));

            out.clear();
            assertEquals(1, capture.runTraceToggle(SESSION, false, out::add));
            assertFalse(overridePort.enabled);
            assertEquals("message.aria.trace_disabled", keyOf(out.get(0)));

            out.clear();
            assertEquals(1, capture.runTraceExport(SESSION, out::add));
            assertEquals(tempDir, overridePort.lastExportDir);
            assertEquals(SESSION, overridePort.lastExportSession);
            assertEquals("message.aria.trace_exported", keyOf(out.get(0)));
            String exportedText = out.get(0).getString();
            assertTrue(exportedText.contains(".aria_runtime/exports/aria-trace-test.json"), exportedText);
            assertFalse(exportedText.contains(tempDir.toString()), "Must not leak raw filesystem path: " + exportedText);

            overridePort.failExport = true;
            out.clear();
            assertEquals(0, capture.runTraceExport(SESSION, out::add));
            assertEquals("message.aria.trace_export_failed", keyOf(out.get(0)));

            out.clear();
            assertEquals(1, capture.runTraceClear(SESSION, out::add));
            assertEquals(SESSION, overridePort.lastClearedSession);
            assertEquals("message.aria.trace_cleared", keyOf(out.get(0)));

            // Null session handling
            out.clear();
            assertEquals(0, capture.runTraceStatus(null, out::add));
            assertEquals(0, capture.runTraceToggle(null, true, out::add));
            assertEquals(0, capture.runTraceClear(null, out::add));
            assertTrue(out.isEmpty());
            assertEquals(0, capture.runTraceExport(null, out::add));
            assertEquals("message.aria.trace_export_failed", keyOf(out.get(0)));

            // NONE port reports unavailable honestly instead of claiming enabled/cleared.
            capture.setTurnTracePort(TurnTracePort.NONE);
            out.clear();
            assertEquals(0, capture.runTraceToggle(SESSION, true, out::add));
            assertEquals("message.aria.trace_unavailable", keyOf(out.get(0)));
            out.clear();
            assertEquals(0, capture.runTraceClear(SESSION, out::add));
            assertEquals("message.aria.trace_unavailable", keyOf(out.get(0)));
            out.clear();
            assertEquals(0, capture.runTraceExport(SESSION, out::add));
            assertEquals("message.aria.trace_export_failed", keyOf(out.get(0)));
        } finally {
            bridge.shutdown();
        }
    }

    private static String keyOf(Component component) {
        return ((TranslatableContents) component.getContents()).getKey();
    }

    private static NativeTurnRuntimePort stubRuntime(TurnTracePort tracePort) {
        return new NativeTurnRuntimePort() {
            @Override public NativeRuntimeMode mode() { return NativeRuntimeMode.JAVA_LIVE; }
            @Override public NativeTurnHandle submitTurn(NativeTurnRequest request) {
                throw new UnsupportedOperationException();
            }
            @Override public boolean cancel(String requestId, String reason) { return false; }
            @Override public void onSessionChanged(SessionContext newSessionOrNull) {}
            @Override public void shutdown() {}
            @Override public TurnTracePort turnTracePort() { return tracePort; }
        };
    }

    private static final class FakeTracePort implements TurnTracePort {
        boolean enabled;
        final boolean propertyEnabled;
        int recorded;
        final int max;
        boolean failExport;
        SessionContext lastClearedSession;
        SessionContext lastExportSession;
        Path lastExportDir;

        FakeTracePort(boolean propertyEnabled, int recorded, int max) {
            this.propertyEnabled = propertyEnabled;
            this.recorded = recorded;
            this.max = max;
        }

        @Override public boolean isEnabled() { return enabled; }
        @Override public void setEnabled(boolean enabled) { this.enabled = enabled; }
        @Override public TraceStatus status(SessionContext session) {
            return new TraceStatus(enabled, recorded, max, propertyEnabled);
        }
        @Override public void clear(SessionContext session) {
            this.lastClearedSession = session;
            this.recorded = 0;
        }
        @Override public ExportResult export(Path exportDir, SessionContext session) throws IOException {
            if (failExport) {
                throw new IOException("disk_full");
            }
            this.lastExportDir = exportDir;
            this.lastExportSession = session;
            return new ExportResult(exportDir.resolve("aria-trace-test.json"), recorded, 128L);
        }
    }
}
