"""Lead-owned Stage 2.3 cross-process integration verification:
Starts the real Python FastAPI loopback service and drives the real compiled Java
AriaHttpClient + AriaBridgeService + DialogueViewState against it over HTTP.
"""

from __future__ import annotations

import json
import os
import socket
import subprocess
import sys
import tempfile
import time
import urllib.request
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent


def _free_loopback_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])


def _wait_for_health(base_url: str, timeout_s: float = 15.0) -> dict:
    deadline = time.monotonic() + timeout_s
    last_err = ""
    while time.monotonic() < deadline:
        try:
            with urllib.request.urlopen(f"{base_url}/v1/health", timeout=2.0) as resp:
                if resp.status == 200:
                    return json.loads(resp.read().decode("utf-8"))
        except Exception as exc:
            last_err = str(exc)
        time.sleep(0.2)
    raise RuntimeError(f"Backend did not become healthy at {base_url}: {last_err}")


JAVA_HARNESS = r"""
import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.AriaHttpClient;
import com.aria.companion.bridge.EventCoalescer;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.client.dialogue.DialogueViewState;
import com.aria.companion.client.dialogue.OverheadBubbleState;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class LiveBridgeRoundtripHarness {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        Path secretPath = Path.of(args[1]);
        AriaConfig cfg = new AriaConfig("127.0.0.1", port, secretPath, 10_000);

        String saveId = "save-e2e-java-py-001";
        String sessionId = "sess-e2e-java-py-001";
        String playerUuid = "11111111-2222-3333-4444-555555555555";
        SessionContext session = new SessionContext(sessionId, saveId, playerUuid);

        List<AllowedActionType> appliedActions = new CopyOnWriteArrayList<>();
        AtomicReference<AriaProtocolModels.CompanionReplyResponse> lastReply = new AtomicReference<>();
        AtomicReference<CountDownLatch> replyLatch = new AtomicReference<>(new CountDownLatch(1));

        OverheadBubbleState bubbleState = new OverheadBubbleState();
        DialogueViewState viewState = new DialogueViewState(bubbleState);

        GameThreadBridge gameBridge = new GameThreadBridge() {
            @Override
            public void runOnServerThread(Runnable task) {
                task.run();
            }

            @Override
            public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext s) {
                AriaProtocolModels.WorldSnapshot snap = new AriaProtocolModels.WorldSnapshot();
                snap.snapshotId = "snap-e2e-1";
                snap.sessionId = s.sessionId();
                snap.saveId = s.saveId();
                snap.playerUuid = s.playerUuid();
                snap.capturedAtMs = System.currentTimeMillis();
                snap.gameTick = 12000L;
                snap.dimension = "minecraft:overworld";
                snap.biome = "minecraft:plains";
                snap.isDay = true;
                snap.position = new AriaProtocolModels.Position3D(120.0, 65.0, -40.0);
                snap.playerState.health = 20.0;
                snap.playerState.foodLevel = 18;

                AriaProtocolModels.ItemStackSummary bread = new AriaProtocolModels.ItemStackSummary();
                bread.itemId = "minecraft:bread";
                bread.displayName = "面包";
                bread.count = 6;
                snap.inventory.add(bread);

                AriaProtocolModels.ItemStackSummary iron = new AriaProtocolModels.ItemStackSummary();
                iron.itemId = "minecraft:iron_ingot";
                iron.displayName = "铁锭";
                iron.count = 1;
                snap.inventory.add(iron);

                AriaProtocolModels.ItemStackSummary planks = new AriaProtocolModels.ItemStackSummary();
                planks.itemId = "minecraft:oak_planks";
                planks.displayName = "橡木木板";
                planks.count = 4;
                snap.inventory.add(planks);

                snap.nearbySummary.nearbyBlocksOfInterest.add("minecraft:oak_log");
                snap.nearbySummary.companionPresent = true;
                snap.nearbySummary.companionMode = "idle";

                AriaProtocolModels.RecipeSnapshot shield = new AriaProtocolModels.RecipeSnapshot();
                shield.recipeId = "minecraft:shield";
                shield.outputItemId = "minecraft:shield";
                shield.outputCount = 1;
                AriaProtocolModels.RecipeIngredient ingIron = new AriaProtocolModels.RecipeIngredient();
                ingIron.itemId = "minecraft:iron_ingot";
                ingIron.count = 1;
                AriaProtocolModels.RecipeIngredient ingPlanks = new AriaProtocolModels.RecipeIngredient();
                ingPlanks.itemId = "minecraft:oak_planks";
                ingPlanks.count = 6;
                ingPlanks.tag = "#minecraft:planks";
                shield.ingredients.add(ingIron);
                shield.ingredients.add(ingPlanks);
                snap.availableLocalRecipes.add(shield);
                return CompletableFuture.completedFuture(snap);
            }

            @Override
            public ApplyOutcome applyCompanionActionOnServerThread(
                    SessionContext expected, AllowedActionType actionType, String reason) {
                if (!session.equals(expected)) {
                    return ApplyOutcome.REJECTED_STALE;
                }
                appliedActions.add(actionType);
                return ApplyOutcome.APPLIED;
            }

            @Override
            public boolean summonOrCallCompanion(SessionContext s) {
                return session.equals(s);
            }

            @Override
            public void showOverheadBubbleOnCompanion(SessionContext s, String bubbleText, long durationMs) {
                bubbleState.show("Aria", bubbleText, durationMs);
            }

            @Override
            public boolean isSessionStillCurrent(SessionContext s) {
                return session.equals(s);
            }
        };

        AriaHttpClient httpClient = new AriaHttpClient(cfg);
        AriaBridgeService bridge = new AriaBridgeService(httpClient, gameBridge, Runnable::run, new EventCoalescer());
        bridge.setUiCallback(new com.aria.companion.protocol.DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                viewState.onReplyReceived(reply);
                lastReply.set(reply);
                replyLatch.get().countDown();
            }

            @Override
            public void onError(String requestId, String errorCode, String userMessage) {
                viewState.onError(requestId, errorCode, userMessage);
                replyLatch.get().countDown();
            }

            @Override
            public void onPendingChanged(boolean pending, String activeRequestId) {
                viewState.onPendingChanged(pending, activeRequestId);
            }

            @Override
            public void onConnectionStateChanged(ConnectionState state, String detail) {
                viewState.onConnectionStateChanged(state, detail);
            }

            @Override
            public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
                viewState.onOverheadBubble(speaker, bubbleText, durationMs);
            }

            @Override
            public void onSessionChanged(SessionContext newSession) {
                viewState.onSessionChanged(newSession);
            }
        });
        bridge.onSessionStarted(session);
        viewState.onSessionChanged(session);

        try {
            // 1. Send event batch with pickup + distant bookmark
            AriaProtocolModels.GameEvent ev1 = new AriaProtocolModels.GameEvent();
            ev1.eventId = "ev-pick-1";
            ev1.dedupKey = "pickup:minecraft:cobblestone:1";
            ev1.sessionId = sessionId;
            ev1.saveId = saveId;
            ev1.playerUuid = playerUuid;
            ev1.timestampMs = System.currentTimeMillis();
            ev1.eventType = "pickup";
            ev1.summary = "Picked up cobblestone x4";
            ev1.importance = "low";

            AriaProtocolModels.GameEvent ev2 = new AriaProtocolModels.GameEvent();
            ev2.eventId = "ev-mark-1";
            ev2.dedupKey = "bookmark:north_ruin";
            ev2.sessionId = sessionId;
            ev2.saveId = saveId;
            ev2.playerUuid = playerUuid;
            ev2.timestampMs = System.currentTimeMillis();
            ev2.eventType = "location_bookmark";
            ev2.summary = "北岸废墟塔（约 380 格）";
            ev2.position = new AriaProtocolModels.Position3D(450.0, 72.0, -240.0);
            ev2.payload.put("label", "北岸废墟塔");
            ev2.importance = "high";

            bridge.enqueueEvent(ev1);
            bridge.enqueueEvent(ev2);
            bridge.flushEventsAsync();
            Thread.sleep(600);

            // 2. Turn 1: "我们接下来干嘛？" -> grounded Chinese reply & NONE action
            bridge.sendMessage("我们接下来干嘛？", false);
            if (!replyLatch.get().await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Turn 1 timed out");
            }
            AriaProtocolModels.CompanionReplyResponse r1 = lastReply.get();
            if (r1 == null || !"ok".equals(r1.status) || r1.dialogue.isBlank()) {
                throw new AssertionError("Unexpected Turn 1 reply: " + ProtocolConstants.GSON.toJson(r1));
            }
            if (!"NONE".equals(r1.action.type)) {
                throw new AssertionError("Turn 1 must not trigger movement, got: " + r1.action.type);
            }
            if (!appliedActions.isEmpty()) {
                throw new AssertionError("No movement action should have applied on Turn 1: " + appliedActions);
            }

            // 3. Turn 2: Disagreement -> revised local craft plan
            replyLatch.set(new CountDownLatch(1));
            lastReply.set(null);
            bridge.sendMessage("今天不想跑那么远，想先变强。", false);
            if (!replyLatch.get().await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Turn 2 timed out");
            }
            AriaProtocolModels.CompanionReplyResponse r2 = lastReply.get();
            if (r2 == null || !"ok".equals(r2.status) || !r2.dialogue.contains("shield")) {
                throw new AssertionError("Turn 2 should revise to local shield craft: " + ProtocolConstants.GSON.toJson(r2));
            }

            // 4. Explicit local FOLLOW works cleanly
            boolean followed = bridge.issueLocalControl(AllowedActionType.FOLLOW);
            if (!followed || !appliedActions.contains(AllowedActionType.FOLLOW)) {
                throw new AssertionError("Explicit FOLLOW failed");
            }

            // 5. Verify DialogueViewState received history + overhead bubble
            if (viewState.getEntries().size() < 2) {
                throw new AssertionError("Expected UX viewState history >= 2, got " + viewState.getEntries().size());
            }
            if (bubbleState.getActiveText().isEmpty()) {
                throw new AssertionError("Expected active overhead bubble after Chinese reply");
            }

            System.out.println("JAVA_PYTHON_BRIDGE_E2E_OK: turns=2, entries=" + viewState.getEntries().size()
                    + ", bubble=" + bubbleState.getActiveText().get()
                    + ", connection=" + bridge.getConnectionState());
        } finally {
            bridge.shutdown();
        }
    }
}
"""


def main() -> int:
    java_home = Path(os.environ.get("JAVA_HOME", str(REPO_ROOT / ".tools" / "jdk-21")))
    javac_bin = java_home / "bin" / "javac"
    java_bin = java_home / "bin" / "java"
    mod_jar = REPO_ROOT / "mod" / "build" / "libs" / "aria-neoforge-1.21.1-0.1.0.jar"
    if not mod_jar.exists():
        print(f"ERROR: Mod JAR not found at {mod_jar}. Run Gradle build first.", file=sys.stderr)
        return 1

    # Locate gson + slf4j jars from Gradle cache (read-only)
    gradle_cache = Path.home() / ".gradle" / "caches" / "modules-2" / "files-2.1"
    gson_jars = sorted(gradle_cache.glob("com.google.code.gson/gson/*/*/gson-*.jar"))
    slf4j_jars = sorted(gradle_cache.glob("org.slf4j/slf4j-api/*/*/slf4j-api-*.jar"))
    if not gson_jars or not slf4j_jars:
        print("ERROR: Could not locate gson/slf4j jars in Gradle cache.", file=sys.stderr)
        return 1
    classpath = os.pathsep.join([str(mod_jar), str(gson_jars[-1]), str(slf4j_jars[-1])])

    port = _free_loopback_port()
    with tempfile.TemporaryDirectory(prefix="aria_bridge_e2e_") as tmp:
        tmp_path = Path(tmp)
        secret_path = tmp_path / "secret.token"
        db_path = tmp_path / "e2e_memory.db"

        env = os.environ.copy()
        env["PYTHONPATH"] = str(REPO_ROOT / "backend")
        env["ARIA_HOST"] = "127.0.0.1"
        env["ARIA_PORT"] = str(port)
        env["ARIA_MODE"] = "fake"
        env["ARIA_MCP_ENABLED"] = "false"
        env["ARIA_RUNTIME_DIR"] = str(tmp_path)
        env["ARIA_DB_PATH"] = str(db_path)
        env["ARIA_SECRET_PATH"] = str(secret_path)

        server_proc = subprocess.Popen(
            [str(REPO_ROOT / ".venv" / "bin" / "python"), "-m", "aria.main", "serve", "--mode", "fake", "--port", str(port)],
            cwd=str(REPO_ROOT),
            env=env,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
        )
        try:
            health = _wait_for_health(f"http://127.0.0.1:{port}")
            print(f"[Bridge E2E] Python backend healthy: {health}")

            src_file = tmp_path / "LiveBridgeRoundtripHarness.java"
            src_file.write_text(JAVA_HARNESS, encoding="utf-8")
            classes_dir = tmp_path / "classes"
            classes_dir.mkdir()

            comp = subprocess.run(
                [str(javac_bin), "-encoding", "UTF-8", "-cp", classpath, "-d", str(classes_dir), str(src_file)],
                capture_output=True,
                text=True,
                check=False,
            )
            if comp.returncode != 0:
                print("JAVAC FAILED:\n", comp.stdout, comp.stderr, file=sys.stderr)
                return 1

            run_cp = os.pathsep.join([str(classes_dir), classpath])
            run = subprocess.run(
                [str(java_bin), "-cp", run_cp, "LiveBridgeRoundtripHarness", str(port), str(secret_path)],
                capture_output=True,
                text=True,
                check=False,
                timeout=30,
            )
            print(run.stdout.strip())
            if run.returncode != 0:
                print("JAVA HARNESS FAILED:\n", run.stderr, file=sys.stderr)
                return 1
            return 0
        finally:
            server_proc.terminate()
            try:
                server_proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                server_proc.kill()
                server_proc.wait(timeout=5)


if __name__ == "__main__":
    raise SystemExit(main())
