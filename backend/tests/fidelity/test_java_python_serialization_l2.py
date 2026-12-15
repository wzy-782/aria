"""L2 cross-language Java-to-Python JSON serialization fidelity integration tests.

Compiles and executes a real JDK 21 helper against AriaProtocolModels + ProtocolConstants.GSON
(producing authentic Java Gson UTF-8 JSON bytes on stdout) and feeds that exact JSON into
Python's WorldSnapshot, ConversationRuntime, and AriaToolRegistry to verify zero field/component
loss across the Java <-> Python wire boundary.
"""

from __future__ import annotations

import json
import os
import subprocess
from pathlib import Path
from typing import Any

import httpx
import pytest

from aria.memory import SQLiteMemoryStore
from aria.planning.planner import AdventurePlanner
from aria.providers import OpenAICompatibleProvider
from aria.providers.fake_provider import CONTEXT_END_MARKER, CONTEXT_START_MARKER
from aria.runtime.loop import ConversationRuntime
from aria.shared.config import AriaConfig
from aria.shared.schemas import PlayerMessageRequest, ReplyStatus, WorldSnapshot
from aria.tools.mcinsight_adapter import McInsightAdapter
from aria.tools.mcp_client import StdioMcpClient
from aria.tools.registry import AriaToolRegistry

REPO_ROOT = Path(__file__).resolve().parents[3]
JDK_DIR = REPO_ROOT / ".tools" / "jdk-21"
JAVAC_BIN = JDK_DIR / "bin" / "javac"
JAVA_BIN = JDK_DIR / "bin" / "java"

_JAVA_EMITTER_SOURCE = r"""
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ProtocolConstants;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class FidelitySnapshotEmitter {
    public static void main(String[] args) throws Exception {
        AriaProtocolModels.WorldSnapshot snap = new AriaProtocolModels.WorldSnapshot();
        snap.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        snap.snapshotId = "snap-java-py-001";
        snap.sessionId = "sess-java-py-001";
        snap.saveId = "save-java-py-001";
        snap.playerUuid = "11111111-2222-3333-4444-555555555555";
        snap.capturedAtMs = 1_765_800_000_000L;
        snap.gameTick = 4200L;
        snap.dimension = "minecraft:overworld";
        snap.biome = "minecraft:plains";

        // Main-hand enchanted damaged weapon with attribute modifiers & lore
        AriaProtocolModels.ItemStackSummary sword = new AriaProtocolModels.ItemStackSummary();
        sword.itemId = "minecraft:netherite_sword";
        sword.displayName = "星陨长剑★";
        sword.count = 1;
        sword.damage = 77;
        sword.maxDamage = 2031;
        sword.enchantments.add("minecraft:sharpness 5");
        sword.enchantments.add("minecraft:looting 3");
        sword.components.put("has_custom_name", true);
        sword.components.put("rarity", "epic");
        sword.components.put("unbreakable", true);
        Map<String, Object> mod = new LinkedHashMap<>();
        mod.put("attribute", "minecraft:generic.attack_damage");
        mod.put("amount", 11.5);
        mod.put("operation", "add_value");
        mod.put("slot", "mainhand");
        sword.components.put("attribute_modifiers", List.of(mod));
        sword.components.put("lore", List.of("刻着古老星图的武器"));
        snap.equipment.mainHand = sword;

        // Curios accessory
        AriaProtocolModels.ItemStackSummary curio = new AriaProtocolModels.ItemStackSummary();
        curio.itemId = "artifacts:night_vision_goggles";
        curio.displayName = "夜视镜";
        curio.count = 1;
        curio.components.put("curio_slot", "head");
        curio.components.put("rarity", "rare");
        curio.components.put("custom_component_keys", List.of("artifacts:toggle_state"));
        snap.equipment.accessories.add(curio);

        // 36 distinct inventory items including identical-ID differing-component potions & Chinese Unicode
        for (int i = 0; i < 34; i++) {
            AriaProtocolModels.ItemStackSummary it = new AriaProtocolModels.ItemStackSummary();
            it.itemId = (i % 3 == 0 ? "create:cog_" : i % 3 == 1 ? "mekanism:alloy_" : "farmersdelight:dish_") + i;
            it.displayName = "跨语言测试物品_" + i;
            it.count = (i % 12) + 1;
            if (i == 33) {
                it.components.put("custom_data_keys", List.of("alphaKey", "betaKey"));
                it.components.put("components_omitted_count", 2);
            }
            snap.inventory.add(it);
        }

        AriaProtocolModels.ItemStackSummary healPot = new AriaProtocolModels.ItemStackSummary();
        healPot.itemId = "minecraft:potion";
        healPot.displayName = "药水";
        healPot.count = 1;
        Map<String, Object> healMap = new LinkedHashMap<>();
        healMap.put("potion_id", "minecraft:strong_healing");
        healMap.put("effects", List.of(Map.of(
                "effect_id", "minecraft:instant_health",
                "amplifier", 1,
                "duration_ticks", 1)));
        healPot.components.put("potion", healMap);
        snap.inventory.add(healPot);

        AriaProtocolModels.ItemStackSummary poisonPot = new AriaProtocolModels.ItemStackSummary();
        poisonPot.itemId = "minecraft:potion";
        poisonPot.displayName = "药水";
        poisonPot.count = 1;
        Map<String, Object> poisonMap = new LinkedHashMap<>();
        poisonMap.put("potion_id", "minecraft:poison");
        poisonMap.put("effects", List.of(Map.of(
                "effect_id", "minecraft:poison",
                "amplifier", 0,
                "duration_ticks", 900)));
        poisonPot.components.put("potion", poisonMap);
        snap.inventory.add(poisonPot);

        String json = ProtocolConstants.GSON.toJson(snap);
        System.out.write(json.getBytes(StandardCharsets.UTF_8));
    }
}
"""


def _find_gson_jar() -> Path:
    gradle_cache = Path.home() / ".gradle" / "caches" / "modules-2" / "files-2.1" / "com.google.code.gson"
    matches = sorted(gradle_cache.rglob("gson-*.jar"))
    matches = [p for p in matches if not p.name.endswith(("-sources.jar", "-javadoc.jar"))]
    if not matches:
        pytest.skip("Gson JAR not found in local Gradle cache")
    return matches[-1]


def _compile_and_emit_java_snapshot(tmp_path: Path) -> str:
    if not JAVAC_BIN.exists() or not JAVA_BIN.exists():
        pytest.skip("Project-local JDK 21 not found at .tools/jdk-21")

    gson_jar = _find_gson_jar()
    proto_dir = REPO_ROOT / "mod" / "src" / "main" / "java" / "com" / "aria" / "companion" / "protocol"
    out_classes = tmp_path / "java_classes"
    out_classes.mkdir(parents=True, exist_ok=True)
    emitter_src = tmp_path / "FidelitySnapshotEmitter.java"
    emitter_src.write_text(_JAVA_EMITTER_SOURCE, encoding="utf-8")

    compile_cmd = [
        str(JAVAC_BIN),
        "--release",
        "21",
        "-encoding",
        "UTF-8",
        "-cp",
        str(gson_jar),
        "-d",
        str(out_classes),
        str(proto_dir / "AriaProtocolModels.java"),
        str(proto_dir / "ProtocolConstants.java"),
        str(emitter_src),
    ]
    comp = subprocess.run(compile_cmd, capture_output=True, text=True, check=False)
    assert comp.returncode == 0, f"javac failed: {comp.stderr}"

    run_cmd = [
        str(JAVA_BIN),
        "-Dfile.encoding=UTF-8",
        "-cp",
        f"{out_classes}{os.pathsep}{gson_jar}",
        "FidelitySnapshotEmitter",
    ]
    run = subprocess.run(run_cmd, capture_output=True, check=False)
    assert run.returncode == 0, f"java emitter failed: {run.stderr.decode('utf-8', errors='replace')}"
    return run.stdout.decode("utf-8")


async def test_l2_java_gson_to_python_pydantic_to_outbound_llm_context_fidelity(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    """Authentically serialize WorldSnapshot in Java 21 Gson -> validate in Python -> send to Mock LLM -> inspect via tool."""
    raw_java_json = _compile_and_emit_java_snapshot(tmp_path)

    # 1. Python Pydantic parses Java Gson JSON cleanly with zero field loss!
    snap = WorldSnapshot.model_validate_json(raw_java_json)
    assert len(snap.inventory) == 36
    assert snap.equipment.main_hand is not None
    assert snap.equipment.main_hand.display_name == "星陨长剑★"
    assert snap.equipment.main_hand.damage == 77
    assert snap.equipment.main_hand.max_damage == 2031
    assert snap.equipment.main_hand.components["attribute_modifiers"][0]["amount"] == 11.5
    assert len(snap.equipment.accessories) == 1
    assert snap.equipment.accessories[0].display_name == "夜视镜"
    assert snap.equipment.accessories[0].components["curio_slot"] == "head"

    # 2. Feed Java-produced snapshot into real ConversationRuntime -> verify outbound LLM JSON preserves everything!
    monkeypatch.setenv("ARIA_JAVA_PY_KEY", "sk-java-py-offline-key-0001")
    cfg = AriaConfig(
        runtime_dir=tmp_path,
        db_path=tmp_path / "jp.db",
        secret_path=tmp_path / "secret.tok",
        character_dir=REPO_ROOT / "character",
        skills_dir=REPO_ROOT / "skills",
        mode="live",
        provider_base_url="https://mock.aria.local/v1",
        provider_model="mock-jp",
        provider_api_key_env="ARIA_JAVA_PY_KEY",
        provider_timeout_s=5.0,
        max_retries=0,
        max_context_chars=18_000,
        auth_token="local-jp-token-1234567890123456",
    )
    captured: list[dict[str, Any]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        captured.append(json.loads(request.content.decode("utf-8")))
        return httpx.Response(
            200,
            json={"choices": [{"message": {"role": "assistant", "content": '{"dialogue":"装备和36件背包物资都同步过来了。"}'}}]},
        )

    store = SQLiteMemoryStore(cfg.db_path)
    store.initialize()
    tools = AriaToolRegistry(mcinsight_adapter=McInsightAdapter(StdioMcpClient([], enabled=False)))
    provider = OpenAICompatibleProvider(cfg, transport=httpx.MockTransport(handler))
    runtime = ConversationRuntime(cfg, provider, AdventurePlanner(), store, tools)
    req = PlayerMessageRequest(
        request_id="req-jp-001",
        session_id=snap.session_id,
        save_id=snap.save_id,
        player_uuid=snap.player_uuid,
        message="我身上现在带了什么装备和药水？",
        snapshot=snap,
    )

    try:
        reply = await runtime.handle_turn(req)
        slot33 = await tools.invoke("inspect_item", {"index": 33}, snapshot=snap)
        goggles = await tools.invoke("inspect_item", {"display_name": "夜视镜"}, snapshot=snap)
    finally:
        await provider.aclose()
        store.close()

    assert reply.status == ReplyStatus.OK
    user_msg = captured[0]["messages"][-1]["content"]
    raw_ctx = user_msg.split(CONTEXT_START_MARKER, 1)[1].split(CONTEXT_END_MARKER, 1)[0].strip()
    ctx = json.loads(raw_ctx)

    # All 36 items, Chinese names, components, and Curios accessory preserved end-to-end!
    assert len(ctx["snapshot"]["inventory"]) == 36
    assert ctx["completeness"]["inventory_truncated"] is False
    assert ctx["snapshot"]["equipment"]["main_hand"]["display_name"] == "星陨长剑★"
    assert ctx["snapshot"]["equipment"]["main_hand"]["components"]["unbreakable"] is True
    assert ctx["snapshot"]["equipment"]["accessories"][0]["components"]["curio_slot"] == "head"

    potions = [it for it in ctx["snapshot"]["inventory"] if it["item_id"] == "minecraft:potion"]
    assert len(potions) == 2
    assert {p["components"]["potion"]["potion_id"] for p in potions} == {
        "minecraft:strong_healing",
        "minecraft:poison",
    }

    assert slot33.available is True
    assert slot33.data["matches"][0]["item"]["display_name"] == "跨语言测试物品_33"
    assert slot33.data["matches"][0]["item"]["components"]["custom_data_keys"] == ["alphaKey", "betaKey"]
    assert slot33.data["matches"][0]["item"]["components"]["components_omitted_count"] == 2

    assert goggles.available is True
    assert goggles.data["matches"][0]["provenance"] == "accessory"
    assert goggles.data["matches"][0]["item"]["components"]["custom_component_keys"] == ["artifacts:toggle_state"]
