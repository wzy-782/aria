"""Pre-fix TDD regression tests reproducing Bug 1 (inventory truncation) and Bug 2 (component loss).

These tests execute real production classes (ConversationRuntime, AriaToolRegistry,
SnapshotFallbackTools) with zero network/paid API calls (using httpx.MockTransport).
They MUST fail against pre-fix production code and pass after fixes.
"""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

import httpx
import pytest

from aria.providers import OpenAICompatibleProvider
from aria.providers.fake_provider import CONTEXT_END_MARKER, CONTEXT_START_MARKER
from aria.runtime.loop import ConversationRuntime
from aria.shared.config import AriaConfig
from aria.shared.schemas import (
    EquipmentSummary,
    ItemStackSummary,
    ObservedContainer,
    PlayerMessageRequest,
    Position3D,
    WorldSnapshot,
)
from aria.tools.mcinsight_adapter import McInsightAdapter
from aria.tools.mcp_client import StdioMcpClient
from aria.tools.registry import AriaToolRegistry
from backend.tests.runtime.doubles import InMemoryStoreDouble, StubPlannerDouble


def _extract_outbound_context(body: dict[str, Any]) -> dict[str, Any]:
    for msg in reversed(body.get("messages") or []):
        if msg.get("role") != "user":
            continue
        content = str(msg.get("content") or "")
        start = content.find(CONTEXT_START_MARKER)
        end = content.find(CONTEXT_END_MARKER)
        if start != -1 and end > start:
            return json.loads(content[start + len(CONTEXT_START_MARKER) : end].strip())
    raise AssertionError("No ARIA_CONTEXT_JSON block found in outbound LLM messages")


def _make_config(tmp_path: Path, *, max_context_chars: int = 18_000) -> AriaConfig:
    return AriaConfig(
        runtime_dir=tmp_path,
        db_path=tmp_path / "mem.db",
        secret_path=tmp_path / "secret.token",
        character_dir=tmp_path / "character",
        skills_dir=tmp_path / "skills",
        mode="live",
        provider_base_url="https://mock.aria.local/v1",
        provider_model="mock-fidelity",
        provider_api_key_env="ARIA_FIDELITY_TEST_KEY",
        provider_timeout_s=5.0,
        max_retries=0,
        max_tool_calls_per_turn=4,
        max_context_chars=max_context_chars,
        auth_token="local-fidelity-token-1234567890",
    )


def _make_request(snapshot: WorldSnapshot, message: str = "帮我看看包里都有什么好东西？") -> PlayerMessageRequest:
    return PlayerMessageRequest(
        request_id="req-fidelity-001",
        session_id=snapshot.session_id,
        save_id=snapshot.save_id,
        player_uuid=snapshot.player_uuid,
        message=message,
        snapshot=snapshot,
    )


def _make_36_item_inventory() -> list[ItemStackSummary]:
    namespaces = ["minecraft", "create", "mekanism", "apotheosis", "artifacts", "farmersdelight"]
    items: list[ItemStackSummary] = []
    for i in range(36):
        ns = namespaces[i % len(namespaces)]
        items.append(
            ItemStackSummary(
                item_id=f"{ns}:test_item_{i:02d}",
                display_name=f"测试物品{i:02d}",
                count=(i % 16) + 1,
            )
        )
    return items


async def test_bug1_full_36_slot_inventory_reaches_outbound_model_context(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    """Bug 1 regression: 36 distinct inventory items must NOT silently truncate to 24."""
    monkeypatch.setenv("ARIA_FIDELITY_TEST_KEY", "sk-fidelity-offline-key-0001")
    cfg = _make_config(tmp_path, max_context_chars=18_000)
    captured_bodies: list[dict[str, Any]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        captured_bodies.append(json.loads(request.content.decode("utf-8")))
        return httpx.Response(
            200,
            json={
                "choices": [
                    {
                        "message": {
                            "role": "assistant",
                            "content": json.dumps({"dialogue": "看到了你包里的36件物品。"}, ensure_ascii=False),
                        }
                    }
                ]
            },
        )

    snap = WorldSnapshot(
        session_id="sess-fid-1",
        save_id="save-fid-1",
        player_uuid="11111111-2222-3333-4444-555555555555",
        inventory=_make_36_item_inventory(),
    )
    provider = OpenAICompatibleProvider(cfg, transport=httpx.MockTransport(handler))
    tools = AriaToolRegistry(mcinsight_adapter=McInsightAdapter(StdioMcpClient([], enabled=False)))
    runtime = ConversationRuntime(cfg, provider, StubPlannerDouble(), InMemoryStoreDouble(), tools)

    await runtime.handle_turn(_make_request(snap))
    await provider.aclose()

    assert len(captured_bodies) == 1
    ctx = _extract_outbound_context(captured_bodies[0])
    outbound_inv = ctx["snapshot"]["inventory"]
    assert len(outbound_inv) == 36, f"Expected all 36 inventory items in outbound context, got {len(outbound_inv)}"
    outbound_ids = [item["item_id"] for item in outbound_inv]
    assert "farmersdelight:test_item_35" in outbound_ids
    assert ctx["completeness"]["inventory_total"] == 36
    assert ctx["completeness"]["inventory_shown"] == 36
    assert ctx["completeness"]["inventory_truncated"] is False


async def test_bug1_budget_exhaustion_emits_explicit_completeness_notice(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    """Bug 1b regression: when max_context_chars forces trimming, completeness metadata MUST be explicit."""
    monkeypatch.setenv("ARIA_FIDELITY_TEST_KEY", "sk-fidelity-offline-key-0002")
    cfg = _make_config(tmp_path, max_context_chars=4200)
    captured_bodies: list[dict[str, Any]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        captured_bodies.append(json.loads(request.content.decode("utf-8")))
        return httpx.Response(
            200,
            json={
                "choices": [
                    {
                        "message": {
                            "role": "assistant",
                            "content": json.dumps({"dialogue": "包里东西太多，我可以按需查。"}, ensure_ascii=False),
                        }
                    }
                ]
            },
        )

    items = [
        ItemStackSummary(
            item_id=f"mekanism:complex_module_{i:02d}",
            display_name=f"精密模组核心单元编号{i:02d}",
            count=i + 1,
            components={
                "rarity": "rare",
                "lore": [f"模组说明第{i}条：用于高级能源转换与自动化控制"],
                "custom_component_keys": [f"mekanism:energy_tier_{i}", f"mekanism:module_cfg_{i}"],
            },
        )
        for i in range(48)
    ]
    containers = [
        ObservedContainer(
            container_id=f"chest-{c}",
            label=f"仓库箱子{c}",
            position=Position3D(x=float(c), y=64.0, z=0.0),
            items=[
                ItemStackSummary(item_id=f"create:part_{c}_{k}", display_name=f"零件{c}-{k}", count=8)
                for k in range(6)
            ],
        )
        for c in range(6)
    ]
    snap = WorldSnapshot(
        session_id="sess-fid-2",
        save_id="save-fid-2",
        player_uuid="11111111-2222-3333-4444-555555555555",
        inventory=items,
        observed_containers=containers,
    )
    provider = OpenAICompatibleProvider(cfg, transport=httpx.MockTransport(handler))
    tools = AriaToolRegistry(mcinsight_adapter=McInsightAdapter(StdioMcpClient([], enabled=False)))
    runtime = ConversationRuntime(cfg, provider, StubPlannerDouble(), InMemoryStoreDouble(), tools)

    await runtime.handle_turn(_make_request(snap))
    await provider.aclose()

    ctx = _extract_outbound_context(captured_bodies[0])
    assert "completeness" in ctx, "Outbound context MUST contain explicit completeness metadata"
    comp = ctx["completeness"]
    assert comp["inventory_total"] == 48
    assert comp["inventory_shown"] == len(ctx["snapshot"]["inventory"])
    assert comp["inventory_shown"] < 48
    assert comp["inventory_truncated"] is True
    assert "inventory" in comp["truncated_sections"]
    assert "inspect_item" in comp["inspection_hint"] or "inspect_inventory" in comp["inspection_hint"]


async def test_bug2_identical_registry_ids_preserve_differentiating_components(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    """Bug 2 regression: inventory components MUST NOT be excluded; identical IDs remain distinguishable."""
    monkeypatch.setenv("ARIA_FIDELITY_TEST_KEY", "sk-fidelity-offline-key-0003")
    cfg = _make_config(tmp_path, max_context_chars=18_000)
    captured_bodies: list[dict[str, Any]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        captured_bodies.append(json.loads(request.content.decode("utf-8")))
        return httpx.Response(
            200,
            json={
                "choices": [
                    {
                        "message": {
                            "role": "assistant",
                            "content": json.dumps({"dialogue": "这两瓶药水和两颗宝石效果都不一样。"}, ensure_ascii=False),
                        }
                    }
                ]
            },
        )

    snap = WorldSnapshot(
        session_id="sess-fid-3",
        save_id="save-fid-3",
        player_uuid="11111111-2222-3333-4444-555555555555",
        inventory=[
            ItemStackSummary(
                item_id="minecraft:potion",
                display_name="药水",
                count=1,
                components={
                    "potion": {
                        "potion_id": "minecraft:strong_healing",
                        "effects": [
                            {"effect_id": "minecraft:instant_health", "amplifier": 1, "duration_ticks": 1}
                        ],
                    }
                },
            ),
            ItemStackSummary(
                item_id="minecraft:potion",
                display_name="药水",
                count=1,
                components={
                    "potion": {
                        "potion_id": "minecraft:poison",
                        "effects": [
                            {"effect_id": "minecraft:poison", "amplifier": 0, "duration_ticks": 900}
                        ],
                    }
                },
            ),
            ItemStackSummary(
                item_id="apotheosis:gem",
                display_name="宝石",
                count=1,
                components={
                    "rarity": "epic",
                    "attribute_modifiers": [
                        {
                            "attribute": "minecraft:generic.attack_damage",
                            "amount": 4.0,
                            "operation": "add_value",
                            "slot": "mainhand",
                        }
                    ],
                },
            ),
            ItemStackSummary(
                item_id="apotheosis:gem",
                display_name="宝石",
                count=1,
                components={
                    "rarity": "rare",
                    "attribute_modifiers": [
                        {
                            "attribute": "minecraft:generic.movement_speed",
                            "amount": 0.15,
                            "operation": "add_multiplied_base",
                            "slot": "feet",
                        }
                    ],
                },
            ),
        ],
    )
    provider = OpenAICompatibleProvider(cfg, transport=httpx.MockTransport(handler))
    tools = AriaToolRegistry(mcinsight_adapter=McInsightAdapter(StdioMcpClient([], enabled=False)))
    runtime = ConversationRuntime(cfg, provider, StubPlannerDouble(), InMemoryStoreDouble(), tools)

    await runtime.handle_turn(_make_request(snap))
    await provider.aclose()

    ctx = _extract_outbound_context(captured_bodies[0])
    inv = ctx["snapshot"]["inventory"]
    potions = [it for it in inv if it["item_id"] == "minecraft:potion"]
    gems = [it for it in inv if it["item_id"] == "apotheosis:gem"]

    assert len(potions) == 2
    potion_ids = {p.get("components", {}).get("potion", {}).get("potion_id") for p in potions}
    assert potion_ids == {"minecraft:strong_healing", "minecraft:poison"}

    assert len(gems) == 2
    gem_rarities = {g.get("components", {}).get("rarity") for g in gems}
    assert gem_rarities == {"epic", "rare"}
    gem_attrs = {
        g.get("components", {}).get("attribute_modifiers", [{}])[0].get("attribute")
        for g in gems
    }
    assert gem_attrs == {"minecraft:generic.attack_damage", "minecraft:generic.movement_speed"}


async def test_bug1_and_bug2_tools_preserve_accessories_36_items_and_provide_inspect_item(
    tmp_path: Path,
) -> None:
    """Regression: inspect_inventory must preserve accessories & 36 items through tool serialization; inspect_item must exist."""
    cfg = _make_config(tmp_path, max_context_chars=18_000)
    tools = AriaToolRegistry(mcinsight_adapter=McInsightAdapter(StdioMcpClient([], enabled=False)))
    runtime = ConversationRuntime(
        cfg,
        OpenAICompatibleProvider(cfg),
        StubPlannerDouble(),
        InMemoryStoreDouble(),
        tools,
    )

    snap = WorldSnapshot(
        session_id="sess-fid-4",
        save_id="save-fid-4",
        player_uuid="11111111-2222-3333-4444-555555555555",
        equipment=EquipmentSummary(
            accessories=[
                ItemStackSummary(
                    item_id="artifacts:running_shoes",
                    display_name="跑鞋",
                    count=1,
                    components={
                        "curio_slot": "feet",
                        "attribute_modifiers": [
                            {
                                "attribute": "minecraft:generic.movement_speed",
                                "amount": 0.4,
                                "operation": "add_multiplied_base",
                                "slot": "feet",
                            }
                        ],
                    },
                )
            ]
        ),
        inventory=_make_36_item_inventory(),
    )

    # 1. inspect_inventory must include Curios accessories and survive tool-result serialization without silent truncation/wipe.
    inv_res = await tools.invoke("inspect_inventory", {}, snapshot=snap)
    assert inv_res.available is True
    assert "accessories" in inv_res.data["equipment"]
    assert len(inv_res.data["equipment"]["accessories"]) == 1
    assert inv_res.data["equipment"]["accessories"][0]["item_id"] == "artifacts:running_shoes"

    wire_str = runtime._serialize_tool_result_for_model(inv_res)
    wire_obj = json.loads(wire_str)
    assert "carried_inventory" in wire_obj["data"], f"Tool result data was wiped: {wire_obj['data']}"
    assert len(wire_obj["data"]["carried_inventory"]) == 36

    # 2. inspect_item must be registered and able to inspect slot 35 & Curios accessories.
    tool_names = {spec.name for spec in tools.list_tools()}
    assert "inspect_item" in tool_names

    slot35_res = await tools.invoke("inspect_item", {"index": 35}, snapshot=snap)
    assert slot35_res.available is True
    assert slot35_res.data["matches"][0]["item"]["item_id"] == "farmersdelight:test_item_35"

    acc_res = await tools.invoke("inspect_item", {"slot": "accessories"}, snapshot=snap)
    assert acc_res.available is True
    assert acc_res.data["matches"][0]["item"]["item_id"] == "artifacts:running_shoes"
    assert acc_res.data["matches"][0]["provenance"] == "accessory"
