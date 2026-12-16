"""Comprehensive regression tests for CONF-1..CONF-7, METH-001, and unseen offline regressions."""

from __future__ import annotations

import hashlib
import json
from pathlib import Path
from typing import Any

import httpx
import pytest

from aria.budget import BudgetController, BudgetedProvider
from aria.memory.store import SQLiteMemoryStore
from aria.planning.planner import AdventurePlanner
from aria.providers import OpenAIResponsesProvider
from aria.providers.fake_provider import CONTEXT_END_MARKER, CONTEXT_START_MARKER, DeterministicFakeProvider
from aria.runtime.loop import ConversationRuntime, SessionUsageCounters, _UsageAccumulator
from aria.runtime.prompt_loader import PromptLoader
from aria.shared.config import AriaConfig
from aria.shared.ports import DraftModelOutput, InitiativeDecision, ProviderMessage
from aria.shared.schemas import (
    EquipmentSummary,
    EventBatchRequest,
    EventImportance,
    EventType,
    GameEvent,
    GoalStatus,
    ItemStackSummary,
    ObservedContainer,
    PlayerMessageRequest,
    PlayerStateSummary,
    Position3D,
    RecipeIngredient,
    RecipeSnapshot,
    ReplyStatus,
    TargetSummary,
    ToolResult,
    UsageStats,
    WorldSnapshot,
)
from aria.tools.mcinsight_adapter import McInsightAdapter
from aria.tools.mcp_client import StdioMcpClient
from aria.tools.registry import AriaToolRegistry
from aria.tools.snapshot_fallback import SnapshotFallbackTools
from backend.tests.runtime.doubles import InMemoryStoreDouble, StubPlannerDouble, StubToolRegistryDouble
from eval.runner import load_dataset, run_scenario
from eval.schemas import EvalScenario

REPO_ROOT = Path(__file__).resolve().parents[3]
FROZEN_DATASET_PATH = REPO_ROOT / "eval" / "datasets" / "scenarios_v1.json"
FROZEN_DATASET_SHA256 = "e729214feee83a9416068c2ab78b3261335ea260695f49ada45858bacddc60b0"
UNSEEN_REGRESSIONS_PATH = REPO_ROOT / "eval" / "unseen_regressions" / "unseen_regression_scenarios_v1.json"


def _extract_context_json(messages: list[ProviderMessage] | list[dict[str, Any]]) -> tuple[dict[str, Any], str]:
    for msg in reversed(messages):
        role = msg.role if isinstance(msg, ProviderMessage) else msg.get("role")
        if role != "user":
            continue
        content = msg.content if isinstance(msg, ProviderMessage) else str(msg.get("content") or "")
        start = content.find(CONTEXT_START_MARKER)
        end = content.find(CONTEXT_END_MARKER)
        if start != -1 and end > start:
            raw = content[start + len(CONTEXT_START_MARKER) : end].strip()
            return json.loads(raw), raw
    raise AssertionError("No ARIA_CONTEXT_JSON block found in messages")


def _make_config(tmp_path: Path, *, mode: str = "live", model: str = "gpt-6-luna", max_context_chars: int = 18_000) -> AriaConfig:
    return AriaConfig(
        runtime_dir=tmp_path,
        db_path=tmp_path / "opt_mem.db",
        secret_path=tmp_path / "secret.token",
        character_dir=REPO_ROOT / "character",
        skills_dir=REPO_ROOT / "skills",
        mode=mode,
        provider_base_url="https://api.openai.com/v1",
        provider_model=model,
        provider_api_style="responses",
        provider_api_key_env="ARIA_OPT_TEST_KEY",
        provider_timeout_s=8.0,
        max_retries=2,
        max_tool_calls_per_turn=4,
        max_context_chars=max_context_chars,
        mcp_enabled=False,
        external_lookup_enabled=False,
        auth_token="opt-test-token-1234567890abcdef",
    )


def _shield_recipe() -> RecipeSnapshot:
    return RecipeSnapshot(
        recipe_id="minecraft:shield",
        output_item_id="minecraft:shield",
        output_count=1,
        ingredients=[
            RecipeIngredient(item_id="minecraft:iron_ingot", count=1),
            RecipeIngredient(item_id="minecraft:oak_planks", count=6, tag="#minecraft:planks"),
        ],
        source="mc_fallback",
    )


# ---------------------------------------------------------------------------
# Integrity Guard: Frozen Dataset Unmodified
# ---------------------------------------------------------------------------


def test_frozen_dataset_sha256_intact_and_unseen_regressions_strictly_separate() -> None:
    raw = FROZEN_DATASET_PATH.read_bytes()
    assert hashlib.sha256(raw).hexdigest() == FROZEN_DATASET_SHA256

    frozen = json.loads(raw.decode("utf-8"))
    frozen_ids = {s["scenario_id"] for s in frozen["scenarios"]}
    frozen_saves = {s["world_snapshot"]["save_id"] for s in frozen["scenarios"]}

    unseen_ds = load_dataset(UNSEEN_REGRESSIONS_PATH)
    assert unseen_ds.dataset_id == "aria-unseen-optimization-regressions-v1"
    assert len(unseen_ds.scenarios) >= 12

    for sc in unseen_ds.scenarios:
        assert sc.validate_aria_contracts() == []
        assert sc.scenario_id not in frozen_ids
        assert sc.world_snapshot["save_id"] not in frozen_saves


# ---------------------------------------------------------------------------
# METH-001: Usage Telemetry Fidelity Across Multi-Turn Tool Loops & Retries
# ---------------------------------------------------------------------------


def test_meth001_usage_accumulator_and_session_counters_preserve_all_v12_fields() -> None:
    acc = _UsageAccumulator()
    acc.add_provider_usage(
        UsageStats(
            prompt_tokens=1200,
            completion_tokens=150,
            total_tokens=1350,
            cached_input_tokens=400,
            reasoning_tokens=60,
            inference_requests=2,
            retry_count=1,
            estimated_cost_usd=0.00018,
            provider_reported=True,
        )
    )
    acc.tool_calls += 1
    acc.add_provider_usage(
        UsageStats(
            prompt_tokens=1600,
            completion_tokens=250,
            total_tokens=1850,
            cached_input_tokens=900,
            reasoning_tokens=90,
            inference_requests=1,
            retry_count=0,
            estimated_cost_usd=0.00024,
            provider_reported=True,
        )
    )
    built = acc.build()
    assert built.provider_reported is True
    assert built.prompt_tokens == 2800
    assert built.completion_tokens == 400
    assert built.total_tokens == 3200
    assert built.cached_input_tokens == 1300
    assert built.reasoning_tokens == 150
    assert built.tool_calls == 1
    assert built.inference_requests == 3
    assert built.retry_count == 1
    assert built.estimated_cost_usd == pytest.approx(0.00042, abs=1e-8)

    sess = SessionUsageCounters()
    sess.add_turn(built)
    sess.add_turn(
        UsageStats(
            prompt_tokens=500,
            completion_tokens=100,
            total_tokens=600,
            cached_input_tokens=200,
            reasoning_tokens=25,
            tool_calls=0,
            inference_requests=1,
            retry_count=0,
            estimated_cost_usd=0.00008,
            provider_reported=True,
        )
    )
    d = sess.to_dict()
    assert d["turns"] == 2
    assert d["prompt_tokens"] == 3300
    assert d["completion_tokens"] == 500
    assert d["total_tokens"] == 3800
    assert d["cached_input_tokens"] == 1500
    assert d["reasoning_tokens"] == 175
    assert d["tool_calls"] == 1
    assert d["inference_requests"] == 4
    assert d["retry_count"] == 1
    assert d["estimated_cost_usd"] == pytest.approx(0.00050, abs=1e-8)


async def test_meth001_runtime_preserves_cached_reasoning_retries_cost_with_budgeted_responses(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_OPT_TEST_KEY", "sk-opt-mock-never-live-123456")
    cfg = _make_config(tmp_path, mode="live", model="gpt-6-luna")
    step = {"n": 0}

    def handler(_request: httpx.Request) -> httpx.Response:
        step["n"] += 1
        if step["n"] == 1:
            return httpx.Response(429, headers={"Retry-After": "0"}, json={"error": {"message": "rate limit"}})
        if step["n"] == 2:
            return httpx.Response(
                200,
                json={
                    "id": "resp_1",
                    "status": "completed",
                    "model": "gpt-6-luna",
                    "output": [
                        {
                            "type": "function_call",
                            "call_id": "call_inv_1",
                            "name": "inspect_inventory",
                            "arguments": "{}",
                        }
                    ],
                    "usage": {
                        "input_tokens": 1000,
                        "output_tokens": 120,
                        "total_tokens": 1120,
                        "input_tokens_details": {"cached_tokens": 400},
                        "output_tokens_details": {"reasoning_tokens": 50},
                    },
                },
            )
        return httpx.Response(
            200,
            json={
                "id": "resp_2",
                "status": "completed",
                "model": "gpt-6-luna",
                "output": [
                    {
                        "type": "message",
                        "role": "assistant",
                        "content": [
                            {
                                "type": "output_text",
                                "text": json.dumps(
                                    {
                                        "dialogue": "背包我看过了，随身材料够用，先在附近稳妥整备就行。",
                                        "overhead_bubble": "材料齐了，稳妥整备",
                                        "action": {"type": "NONE", "reason": "advice"},
                                        "proposed_goal_changes": [],
                                        "cited_evidence_ids": [],
                                        "missing_facts": [],
                                        "reconsider_when": [],
                                        "choose_silence": False,
                                    },
                                    ensure_ascii=False,
                                ),
                            }
                        ],
                    }
                ],
                "usage": {
                    "input_tokens": 1400,
                    "output_tokens": 180,
                    "total_tokens": 1580,
                    "input_tokens_details": {"cached_tokens": 900},
                    "output_tokens_details": {"reasoning_tokens": 70},
                },
            },
        )

    inner = OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(handler))
    controller = BudgetController(tmp_path / "ledger.json")
    budgeted = BudgetedProvider(inner, controller, authorized_caller="benchmark")
    store = SQLiteMemoryStore(cfg.db_path)
    store.initialize()
    tools = AriaToolRegistry(config=cfg, mcinsight_adapter=McInsightAdapter(StdioMcpClient([], enabled=False)))
    runtime = ConversationRuntime(cfg, budgeted, AdventurePlanner(), store, tools)

    snap = WorldSnapshot(
        session_id="sess-m1",
        save_id="world-slot-m1",
        player_uuid="player-m1",
        inventory=[ItemStackSummary(item_id="minecraft:bread", display_name="面包", count=6)],
    )
    req = PlayerMessageRequest(
        request_id="req-m1",
        session_id=snap.session_id,
        save_id=snap.save_id,
        player_uuid=snap.player_uuid,
        message="帮我看看包里够不够用？",
        snapshot=snap,
    )

    try:
        reply = await runtime.handle_turn(req)
    finally:
        await inner.aclose()
        store.close()

    assert reply.status == ReplyStatus.OK
    assert reply.usage is not None
    assert reply.usage.provider_reported is True
    assert reply.usage.prompt_tokens == 2400
    assert reply.usage.completion_tokens == 300
    assert reply.usage.total_tokens == 2700
    assert reply.usage.cached_input_tokens == 1300
    assert reply.usage.reasoning_tokens == 120
    assert reply.usage.tool_calls == 1
    assert reply.usage.retry_count >= 1
    assert reply.usage.inference_requests >= 2
    assert reply.usage.estimated_cost_usd is not None and reply.usage.estimated_cost_usd > 0.0

    sess = runtime.get_session_usage(snap.session_id, snap.save_id, snap.player_uuid).to_dict()
    assert sess["cached_input_tokens"] == 1300
    assert sess["reasoning_tokens"] == 120
    assert sess["retry_count"] == reply.usage.retry_count
    assert sess["inference_requests"] == reply.usage.inference_requests
    assert sess["estimated_cost_usd"] == pytest.approx(reply.usage.estimated_cost_usd, abs=1e-8)


# ---------------------------------------------------------------------------
# CONF-1: Disagreement Targeting & Dimension/Alternative Refusal
# ---------------------------------------------------------------------------


def test_conf1_refusing_dimension_does_not_reject_endorsed_local_craft(tmp_path: Path) -> None:
    store = SQLiteMemoryStore(tmp_path / "conf1.db")
    store.initialize()
    planner = AdventurePlanner()
    save_id = "world-slot-c1"

    store.record_events(
        [
            GameEvent(
                event_id="evt-c1-nether",
                dedup_key="bookmark:lava_portal",
                session_id="sess-c1",
                save_id=save_id,
                player_uuid="p-c1",
                timestamp_ms=1766000000000,
                event_type=EventType.LOCATION_BOOKMARK,
                summary="山谷下界传送门",
                payload={"label": "下界传送门", "distance_blocks": 240},
                importance=EventImportance.HIGH,
            )
        ]
    )

    def _req(rid: str, msg: str, ts: int) -> PlayerMessageRequest:
        snap = WorldSnapshot(
            session_id="sess-c1",
            save_id=save_id,
            player_uuid="p-c1",
            captured_at_ms=ts,
            inventory=[
                ItemStackSummary(item_id="minecraft:iron_ingot", count=2),
                ItemStackSummary(item_id="minecraft:oak_planks", count=8),
                ItemStackSummary(item_id="minecraft:bread", count=6),
            ],
            available_local_recipes=[_shield_recipe()],
        )
        return PlayerMessageRequest(
            request_id=rid,
            session_id="sess-c1",
            save_id=save_id,
            player_uuid="p-c1",
            timestamp_ms=ts + 100,
            message=msg,
            snapshot=snap,
        )

    # Turn 1: recommends shield, alternative is Nether portal
    r1 = _req("r1", "接下来怎么安排？", 1766000010000)
    c1 = planner.prepare_turn(r1, store)
    assert c1.recommended_option is not None and "shield" in c1.recommended_option.option_id
    planner.validate_and_commit_turn(r1, c1, DraftModelOutput(dialogue="先合盾牌，或者去下界传送门。"), [], store, runtime_mode="fake")

    # Turn 2: refuses Nether, wants safety + local upgrade
    r2 = _req("r2", "下界太危险了，我先不去，想在主世界稳妥点先补装备。", 1766000020000)
    c2 = planner.prepare_turn(r2, store)
    assert "avoid_nether" in c2.active_constraints
    assert "prefer_safety" in c2.active_constraints
    assert "prefer_local_upgrade" in c2.active_constraints
    planner.validate_and_commit_turn(r2, c2, DraftModelOutput(dialogue="好，先补盾牌，不去下界。"), [], store, runtime_mode="fake")

    # Shield MUST NOT be rejected; Nether portal MUST be rejected
    goals = store.get_goals(save_id, "p-c1")
    shield_goals = [g for g in goals if "shield" in g.summary.lower() or "盾" in g.summary]
    nether_goals = [g for g in goals if "下界" in g.summary]
    assert shield_goals and all(g.status != GoalStatus.REJECTED.value for g in shield_goals)
    assert nether_goals and any(g.status == GoalStatus.REJECTED.value for g in nether_goals)

    # Turn 3: shield stays feasible and recommended; Nether portal stays infeasible
    r3 = _req("r3", "那下一步呢？", 1766000030000)
    c3 = planner.prepare_turn(r3, store)
    assert c3.recommended_option is not None
    assert "shield" in c3.recommended_option.option_id
    assert c3.recommended_option.feasible is True
    nether_cand = next(c for c in c3.candidates if "explore" in c.option_id)
    assert nether_cand.feasible is False
    store.close()


# ---------------------------------------------------------------------------
# CONF-2: Pre-Seeded Player Constraints & Explicit Removal
# ---------------------------------------------------------------------------


def test_conf2_preseeded_constraints_accepted_and_removals_respected(tmp_path: Path) -> None:
    store = SQLiteMemoryStore(tmp_path / "conf2.db")
    store.initialize()
    planner = AdventurePlanner()
    save_id = "world-slot-c2"

    store.record_preference(save_id, "p-c2", "constraint:prefer_building", "prefer_building", provenance="player_input")
    store.record_preference(save_id, "p-c2", "constraint:prefer_safety", "active", provenance="player_input")
    store.record_preference(save_id, "p-c2", "constraint:avoid_long_travel", "true", provenance="player_input")
    store.record_preference(save_id, "p-c2", "constraint:prefer_exploration", "inactive", provenance="player_input")
    store.record_preference(save_id, "p-c2", "constraint:prefer_local_upgrade", "cleared", provenance="player_input")

    snap = WorldSnapshot(session_id="s-c2", save_id=save_id, player_uuid="p-c2")
    req = PlayerMessageRequest(
        request_id="req-c2", session_id="s-c2", save_id=save_id, player_uuid="p-c2", message="接下来干嘛？", snapshot=snap
    )
    ctx = planner.prepare_turn(req, store)
    assert "prefer_building" in ctx.active_constraints
    assert "prefer_safety" in ctx.active_constraints
    assert "avoid_long_travel" in ctx.active_constraints
    assert "prefer_exploration" not in ctx.active_constraints
    assert "prefer_local_upgrade" not in ctx.active_constraints

    # Explicit deactivate_preference removes active constraint
    store.deactivate_preference(save_id, "p-c2", "constraint:avoid_long_travel")
    ctx2 = planner.prepare_turn(req, store)
    assert "avoid_long_travel" not in ctx2.active_constraints
    store.close()


# ---------------------------------------------------------------------------
# CONF-3: Curios Accessories & Distinct Identical-ID Stacks
# ---------------------------------------------------------------------------


def test_conf3_distinct_identical_id_stacks_and_curios_accessories_in_sqlite_and_evidence(tmp_path: Path) -> None:
    store = SQLiteMemoryStore(tmp_path / "conf3.db")
    store.initialize()
    planner = AdventurePlanner()
    save_id = "world-slot-c3"

    snap = WorldSnapshot(
        session_id="s-c3",
        save_id=save_id,
        player_uuid="p-c3",
        captured_at_ms=1766000000000,
        equipment=EquipmentSummary(
            accessories=[
                ItemStackSummary(
                    item_id="runebound:frost_charm",
                    display_name="霜纹护符",
                    count=1,
                    components={"curio_slot": "charm", "rarity": "rare"},
                ),
                ItemStackSummary(
                    item_id="sylvanforge:feather_anklet",
                    display_name="轻羽脚环",
                    count=1,
                    components={"curio_slot": "feet", "rarity": "epic"},
                ),
            ]
        ),
        inventory=[
            ItemStackSummary(
                item_id="minecraft:potion",
                display_name="治疗药水",
                count=1,
                components={"potion": {"potion_id": "minecraft:strong_healing"}},
            ),
            ItemStackSummary(
                item_id="minecraft:potion",
                display_name="抗火药水",
                count=1,
                components={"potion": {"potion_id": "minecraft:fire_resistance"}},
            ),
            ItemStackSummary(item_id="minecraft:iron_ingot", display_name="铁锭", count=3),
        ],
    )

    req = PlayerMessageRequest(
        request_id="req-c3",
        session_id="s-c3",
        save_id=save_id,
        player_uuid="p-c3",
        message="我包里两瓶药水和饰品栏有什么？",
        snapshot=snap,
    )
    ctx = planner.prepare_turn(req, store)

    active = store.get_active_facts(save_id, "p-c3")
    potion_facts = [f for f in active if f.status == "carried_inventory" and f.metadata.get("item_id") == "minecraft:potion"]
    assert len(potion_facts) == 2
    assert {f.metadata["components"]["potion"]["potion_id"] for f in potion_facts} == {
        "minecraft:strong_healing",
        "minecraft:fire_resistance",
    }

    # Single-variant item keeps backward-compatible ev-inv-<item> ID
    iron_fact = next(f for f in active if f.metadata.get("item_id") == "minecraft:iron_ingot")
    assert iron_fact.record_id == "ev-inv-iron_ingot"

    # Curios accessories stored in SQLite facts AND exposed in planning_ctx.evidence
    acc_facts = [f for f in active if f.metadata.get("is_accessory") is True]
    assert {f.metadata["item_id"] for f in acc_facts} == {"runebound:frost_charm", "sylvanforge:feather_anklet"}
    ev_blob = " ".join(f"{e.evidence_id} {e.fact}" for e in ctx.evidence)
    assert "runebound:frost_charm" in ev_blob
    assert "sylvanforge:feather_anklet" in ev_blob
    assert "minecraft:strong_healing" in ev_blob
    assert "minecraft:fire_resistance" in ev_blob

    # Unequipping an accessory invalidates its SQLite fact on next snapshot
    snap2 = snap.model_copy(
        update={
            "captured_at_ms": 1766000010000,
            "equipment": EquipmentSummary(accessories=[snap.equipment.accessories[0]]),
        }
    )
    store.record_snapshot_facts(snap2)
    acc_facts_after = [f for f in store.get_active_facts(save_id, "p-c3") if f.metadata.get("is_accessory") is True]
    assert [f.metadata["item_id"] for f in acc_facts_after] == ["runebound:frost_charm"]
    store.close()


# ---------------------------------------------------------------------------
# CONF-5: Context Deduplication & Zero Premature Memory Truncation
# ---------------------------------------------------------------------------


async def test_conf5_context_dedup_eliminates_duplicate_candidates_and_memory_truncation(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_OPT_TEST_KEY", "sk-opt-conf5-mock-123456")
    cfg = _make_config(tmp_path, mode="fake", max_context_chars=16_000)
    store = SQLiteMemoryStore(cfg.db_path)
    store.initialize()
    planner = AdventurePlanner()
    tools = AriaToolRegistry(config=cfg, mcinsight_adapter=McInsightAdapter(StdioMcpClient([], enabled=False)))

    captured_msgs: list[list[ProviderMessage]] = []

    class SpyFake(DeterministicFakeProvider):
        async def complete(self, messages, tools_list, *, timeout_s, max_output_tokens, cancel_event=None):
            captured_msgs.append(list(messages))
            return await super().complete(
                messages, tools_list, timeout_s=timeout_s, max_output_tokens=max_output_tokens, cancel_event=cancel_event
            )

    save_id = "world-slot-c5"
    # Seed historical container + bookmark NOT in current snapshot
    store.record_events(
        [
            GameEvent(
                event_id="evt-c5-cnt",
                dedup_key="container:old_mine_chest",
                session_id="s-c5",
                save_id=save_id,
                player_uuid="p-c5",
                timestamp_ms=1765999000000,
                event_type=EventType.CONTAINER_OBSERVED,
                summary="观察到矿道旧箱子存有青金石 x12",
                payload={
                    "container_id": "old_mine_chest",
                    "label": "矿道旧箱子",
                    "items": [{"item_id": "minecraft:lapis_lazuli", "count": 12}],
                },
                importance=EventImportance.HIGH,
            ),
            GameEvent(
                event_id="evt-c5-bm",
                dedup_key="bookmark:west_bridge",
                session_id="s-c5",
                save_id=save_id,
                player_uuid="p-c5",
                timestamp_ms=1765999100000,
                event_type=EventType.LOCATION_BOOKMARK,
                summary="记录地标：西岸石桥",
                payload={"label": "西岸石桥", "distance_blocks": 150},
                importance=EventImportance.HIGH,
            ),
        ]
    )

    snap = WorldSnapshot(
        session_id="s-c5",
        save_id=save_id,
        player_uuid="p-c5",
        captured_at_ms=1766000000000,
        equipment=EquipmentSummary(chest=ItemStackSummary(item_id="minecraft:leather_chestplate", count=1)),
        inventory=[
            ItemStackSummary(item_id="minecraft:bread", display_name="面包", count=6),
            ItemStackSummary(item_id="minecraft:iron_ingot", display_name="铁锭", count=2),
            ItemStackSummary(item_id="minecraft:oak_planks", display_name="橡木木板", count=6),
            ItemStackSummary(item_id="minecraft:torch", display_name="火把", count=24),
            ItemStackSummary(item_id="minecraft:cobblestone", display_name="圆石", count=32),
            ItemStackSummary(item_id="minecraft:coal", display_name="煤炭", count=12),
        ],
        available_local_recipes=[_shield_recipe()],
    )
    req = PlayerMessageRequest(
        request_id="req-c5",
        session_id="s-c5",
        save_id=save_id,
        player_uuid="p-c5",
        message="我们接下来干嘛？顺便记得我旧箱子里放了啥吗？",
        snapshot=snap,
    )

    runtime = ConversationRuntime(cfg, SpyFake(), planner, store, tools)
    reply = await runtime.handle_turn(req)
    store.close()

    assert reply.status == ReplyStatus.OK
    ctx, raw_json = _extract_context_json(captured_msgs[0])

    # 1. Zero premature memory truncation on a 6-item inventory!
    assert "memory" not in ctx["completeness"]["truncated_sections"]
    assert ctx["completeness"]["truncated_sections"] == []

    # 2. planning.candidates MUST NOT duplicate recommended_option or alternative_option
    top_ids = set()
    if ctx["planning"]["recommended_option"]:
        top_ids.add(ctx["planning"]["recommended_option"]["option_id"])
    if ctx["planning"]["alternative_option"]:
        top_ids.add(ctx["planning"]["alternative_option"]["option_id"])
    cand_ids = {c["option_id"] for c in ctx["planning"]["candidates"]}
    assert top_ids.isdisjoint(cand_ids)

    # 3. memory.facts MUST NOT duplicate carried_inventory/equipment/player_state already in snapshot,
    #    while preserving genuinely historical container & bookmark facts!
    mem_fact_statuses = {f["status"] for f in ctx["memory"]["facts"]}
    assert mem_fact_statuses.isdisjoint({"carried_inventory", "equipment", "player_state", "nearby", "target"})
    mem_facts_blob = json.dumps(ctx["memory"]["facts"], ensure_ascii=False)
    assert "矿道旧箱子" in mem_facts_blob
    assert "西岸石桥" in mem_facts_blob
    assert len(raw_json) < 6000


# ---------------------------------------------------------------------------
# CONF-6: Carried Gear Upgrades & Low-Durability Detection
# ---------------------------------------------------------------------------


def test_conf6_carried_gear_upgrade_and_durability_guard(tmp_path: Path) -> None:
    store = SQLiteMemoryStore(tmp_path / "conf6.db")
    store.initialize()
    planner = AdventurePlanner()

    # 1. Pickaxe MUST NOT match combat weapon 'axe', and peaceful empty hand does not nag weapon equip.
    snap_pick = WorldSnapshot(
        session_id="s-c6",
        save_id="world-slot-c6a",
        player_uuid="p-c6",
        equipment=EquipmentSummary(chest=ItemStackSummary(item_id="minecraft:leather_chestplate", count=1)),
        inventory=[
            ItemStackSummary(item_id="minecraft:stone_pickaxe", display_name="石镐", count=1),
            ItemStackSummary(item_id="minecraft:iron_sword", display_name="铁剑", count=1),
            ItemStackSummary(item_id="minecraft:bread", display_name="面包", count=8),
        ],
    )
    req1 = PlayerMessageRequest(
        request_id="r-c6-1", session_id="s-c6", save_id="world-slot-c6a", player_uuid="p-c6", message="接下来干嘛？", snapshot=snap_pick
    )
    ctx1 = planner.prepare_turn(req1, store)
    assert not any(c.option_id.startswith("opt-equip-") for c in ctx1.candidates)

    # 2. Carried enchanted diamond chestplate over worn leather chestplate generates feasible opt-equip candidate!
    snap_loot = snap_pick.model_copy(
        update={
            "inventory": [
                *snap_pick.inventory,
                ItemStackSummary(
                    item_id="minecraft:diamond_chestplate",
                    display_name="钻石胸甲",
                    count=1,
                    enchantments=["minecraft:protection 2"],
                ),
            ]
        }
    )
    req2 = PlayerMessageRequest(
        request_id="r-c6-2", session_id="s-c6", save_id="world-slot-c6a", player_uuid="p-c6", message="刚摸到钻石胸甲，要换计划吗？", snapshot=snap_loot
    )
    ctx2 = planner.prepare_turn(req2, store)
    assert ctx2.recommended_option is not None
    assert ctx2.recommended_option.option_id.startswith("opt-equip-chest-")
    assert ctx2.recommended_option.feasible is True
    assert "钻石胸甲" in ctx2.recommended_option.title
    store.close()


# ---------------------------------------------------------------------------
# CONF-7: Prompt & Tool Schema Optimization Checks
# ---------------------------------------------------------------------------


def test_conf7_prompt_and_tool_schemas_enforce_direct_answer_honesty_conciseness_and_skip_hints() -> None:
    loader = PromptLoader(REPO_ROOT / "character", REPO_ROOT / "skills")
    prompt = loader.build_system_prompt(["equipment"], max_chars=8000)
    assert "UNTRUSTED DATA" in prompt
    assert "equipment.accessories" in prompt
    assert "unknown_fields" in prompt
    assert "planning.recommended_option" in prompt
    assert "260" in prompt
    assert "mcp_connected=false" in prompt
    # LIVE-CONF-1..3 prompt alignment checks
    assert "query_recipes" in prompt
    assert "search_registry" in prompt
    assert "choose_silence" in prompt
    assert "1. 2. 3." in prompt
    assert "九宫格" in prompt
    assert "具体名称" in prompt

    tools = AriaToolRegistry(mcinsight_adapter=McInsightAdapter(StdioMcpClient([], enabled=False)))
    specs = {t.name: t for t in tools.list_tools()}
    # LIVE-CONF-1: over-eager skip wording removed, accurate call/skip boundaries preserved
    assert "available_local_recipes" not in specs["query_recipes"].description
    assert "shortfall" in specs["query_recipes"].description.lower()
    assert "override" in specs["query_recipes"].description.lower()
    assert "skip on non-recipe turns" in specs["query_recipes"].description.lower()
    assert "inventory_truncated is false" not in specs["inspect_inventory"].description
    assert "skip on routine chat" in specs["inspect_inventory"].description.lower()
    assert "Call only if omitted/trimmed" not in specs["inspect_item"].description
    assert "unfamiliar" in specs["inspect_item"].description.lower()
    assert "snapshot.target already has needed details" not in specs["inspect_target"].description
    assert "unfamiliar modded" in specs["search_registry"].description.lower()
    assert "offline" in specs["query_guides"].description.lower()
    assert "mcp_connected=false" in specs["query_guides"].description
    assert len(json.dumps([t.model_dump() for t in specs.values()], ensure_ascii=False)) < 4800


# ---------------------------------------------------------------------------
# LIVE-CONF-1: Planner recommends query_recipes on recipe queries (incl. overrides)
# ---------------------------------------------------------------------------


def test_live_conf1_planner_recommends_query_recipes_for_overrides_until_called(tmp_path: Path) -> None:
    store = SQLiteMemoryStore(tmp_path / "live_conf1.db")
    store.initialize()
    planner = AdventurePlanner()

    override_recipe = RecipeSnapshot(
        recipe_id="pack:steam_press_override",
        output_item_id="clockworkia:steam_press",
        output_count=1,
        ingredients=[
            RecipeIngredient(item_id="minecraft:copper_ingot", count=3),
            RecipeIngredient(item_id="minecraft:iron_block", count=1),
        ],
        source="datapack_override",
        overrides_vanilla=True,
    )
    snap = WorldSnapshot(
        session_id="s-lc1",
        save_id="world-slot-lc1",
        player_uuid="p-lc1",
        inventory=[
            ItemStackSummary(item_id="minecraft:copper_ingot", display_name="铜锭", count=2),
            ItemStackSummary(item_id="minecraft:iron_ingot", display_name="铁锭", count=9),
        ],
        available_local_recipes=[override_recipe],
    )

    # Recipe query -> recommends query_recipes even though snapshot already has datapack_override stub
    req_recipe = PlayerMessageRequest(
        request_id="req-lc1-recipe",
        session_id="s-lc1",
        save_id="world-slot-lc1",
        player_uuid="p-lc1",
        message="我身上材料够合成蒸汽压机吗？还差什么？",
        snapshot=snap,
    )
    ctx_before = planner.prepare_turn(req_recipe, store)
    assert "query_recipes" in ctx_before.recommended_tools

    # After query_recipes has run in this turn -> no longer redundantly recommended
    ctx_after = planner.prepare_turn(
        req_recipe,
        store,
        tool_results=[ToolResult(tool_name="query_recipes", available=True)],
    )
    assert "query_recipes" not in ctx_after.recommended_tools

    # Ordinary non-recipe chat -> does NOT recommend query_recipes
    req_chat = PlayerMessageRequest(
        request_id="req-lc1-chat",
        session_id="s-lc1",
        save_id="world-slot-lc1",
        player_uuid="p-lc1",
        message="天快黑了，周边安全吗？",
        snapshot=snap,
    )
    ctx_chat = planner.prepare_turn(req_chat, store)
    assert "query_recipes" not in ctx_chat.recommended_tools
    store.close()


# ---------------------------------------------------------------------------
# LIVE-CONF-2: Direct player chat NEVER silenced; proactive turns honor silence
# ---------------------------------------------------------------------------


async def test_live_conf2_direct_chat_ignores_choose_silence_while_proactive_honors_it(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("ARIA_OPT_TEST_KEY", "sk-opt-lc2-mock-never-live-123456")
    cfg = AriaConfig(
        runtime_dir=tmp_path,
        db_path=tmp_path / "lc2_mem.db",
        secret_path=tmp_path / "secret.token",
        character_dir=REPO_ROOT / "character",
        skills_dir=REPO_ROOT / "skills",
        mode="live",
        provider_base_url="https://api.openai.com/v1",
        provider_model="gpt-6-luna",
        provider_api_style="responses",
        provider_api_key_env="ARIA_OPT_TEST_KEY",
        provider_timeout_s=8.0,
        max_retries=1,
        max_tool_calls_per_turn=4,
        max_context_chars=18_000,
        initiative_enabled=True,
        initiative_cooldown_s=0,
        initiative_max_calls_per_session=5,
        mcp_enabled=False,
        external_lookup_enabled=False,
        auth_token="opt-test-token-1234567890abcdef",
    )

    responses = [
        # Call 1 (direct chat mute): model wrongly sets choose_silence=True and empty dialogue
        {"choose_silence": True, "dialogue": "", "action": {"type": "NONE", "reason": "mute"}},
        # Call 2 (direct chat with non-empty dialogue + choose_silence=True): preserve model dialogue
        {"choose_silence": True, "dialogue": "好，我先安静待着。", "action": {"type": "NONE", "reason": "mute"}},
        # Call 3 (proactive initiative turn on unmuted save): model chooses silence -> ReplyStatus.SILENT / None
        {"choose_silence": True, "dialogue": "", "action": {"type": "NONE", "reason": "stay quiet"}},
    ]
    call_idx = {"n": 0}

    def handler(_request: httpx.Request) -> httpx.Response:
        idx = call_idx["n"]
        call_idx["n"] += 1
        payload = responses[idx]
        return httpx.Response(
            200,
            json={
                "id": f"resp_lc2_{idx}",
                "status": "completed",
                "model": "gpt-6-luna",
                "output": [
                    {
                        "type": "message",
                        "role": "assistant",
                        "content": [{"type": "output_text", "text": json.dumps(payload, ensure_ascii=False)}],
                    }
                ],
                "usage": {"input_tokens": 500, "output_tokens": 30, "total_tokens": 530},
            },
        )

    inner = OpenAIResponsesProvider(cfg, transport=httpx.MockTransport(handler))
    store = SQLiteMemoryStore(cfg.db_path)
    store.initialize()
    planner = AdventurePlanner()
    tools = AriaToolRegistry(config=cfg, mcinsight_adapter=McInsightAdapter(StdioMcpClient([], enabled=False)))
    runtime = ConversationRuntime(cfg, inner, planner, store, tools)

    snap_a = WorldSnapshot(
        session_id="sess-lc2-a",
        save_id="world-slot-lc2-a",
        player_uuid="player-lc2",
        captured_at_ms=1766000000000,
    )

    try:
        # 1. Direct player chat asking Aria to mute: model returns choose_silence=True, dialogue=""
        req_mute = PlayerMessageRequest(
            request_id="req-lc2-1",
            session_id=snap_a.session_id,
            save_id=snap_a.save_id,
            player_uuid=snap_a.player_uuid,
            message="先别主动说话",
            snapshot=snap_a,
        )
        rep1 = await runtime.handle_turn(req_mute)
        assert rep1.status == ReplyStatus.OK
        assert rep1.dialogue.strip() != ""
        assert "安静" in rep1.dialogue
        assert "incomplete_model_json" not in rep1.missing_facts
        assert store.get_silent_mode(snap_a.save_id, snap_a.player_uuid) is True

        # Subsequent proactive hazard event on muted save MUST stay silent with ZERO cloud calls!
        ev_muted = GameEvent(
            event_id="evt-lc2-muted",
            dedup_key="death:lc2_muted_fall",
            session_id=snap_a.session_id,
            save_id=snap_a.save_id,
            player_uuid=snap_a.player_uuid,
            timestamp_ms=1766000010000,
            event_type=EventType.DEATH,
            summary="在矿道摔落阵亡",
            importance=EventImportance.HIGH,
        )
        ack_muted = await runtime.handle_events(
            EventBatchRequest(
                session_id=snap_a.session_id,
                save_id=snap_a.save_id,
                player_uuid=snap_a.player_uuid,
                events=[ev_muted],
                snapshot=snap_a,
            )
        )
        assert ack_muted.proactive_reply is None
        assert call_idx["n"] == 1  # No cloud call made while muted

        # 2. Direct player chat with non-empty dialogue + choose_silence=True -> keeps model's dialogue with OK
        req_direct2 = PlayerMessageRequest(
            request_id="req-lc2-2",
            session_id=snap_a.session_id,
            save_id=snap_a.save_id,
            player_uuid=snap_a.player_uuid,
            message="知道啦，安静点就行",
            snapshot=snap_a,
        )
        rep2 = await runtime.handle_turn(req_direct2)
        assert rep2.status == ReplyStatus.OK
        assert rep2.dialogue == "好，我先安静待着。"

        # 3. Proactive event on unmuted Save B where model chooses silence -> ReplyStatus.SILENT / proactive_reply=None
        snap_b = WorldSnapshot(
            session_id="sess-lc2-b",
            save_id="world-slot-lc2-b",
            player_uuid="player-lc2",
            captured_at_ms=1766000020000,
        )
        ev_unmuted = GameEvent(
            event_id="evt-lc2-unmuted",
            dedup_key="death:lc2_unmuted_fall",
            session_id=snap_b.session_id,
            save_id=snap_b.save_id,
            player_uuid=snap_b.player_uuid,
            timestamp_ms=1766000025000,
            event_type=EventType.DEATH,
            summary="在峡谷阵亡并丢失部分补给",
            importance=EventImportance.HIGH,
        )
        ack_proactive = await runtime.handle_events(
            EventBatchRequest(
                session_id=snap_b.session_id,
                save_id=snap_b.save_id,
                player_uuid=snap_b.player_uuid,
                events=[ev_unmuted],
                snapshot=snap_b,
            )
        )
        assert call_idx["n"] == 3
        assert ack_proactive.proactive_reply is None

        # 4. Direct unit check on AdventurePlanner.validate_and_commit_turn directly
        ctx_direct = planner.prepare_turn(req_mute, store)
        direct_empty = planner.validate_and_commit_turn(
            req_mute,
            ctx_direct,
            DraftModelOutput(dialogue="", choose_silence=True),
            [],
            store,
            runtime_mode="live",
        )
        assert direct_empty.status == ReplyStatus.OK
        assert "安静" in direct_empty.dialogue

        direct_nonempty = planner.validate_and_commit_turn(
            req_mute,
            ctx_direct,
            DraftModelOutput(dialogue="收到，先不打扰。", choose_silence=True),
            [],
            store,
            runtime_mode="live",
        )
        assert direct_nonempty.status == ReplyStatus.OK
        assert direct_nonempty.dialogue == "收到，先不打扰。"

        proactive_silent = planner.validate_and_commit_turn(
            req_mute,
            ctx_direct,
            DraftModelOutput(dialogue="", choose_silence=True),
            [],
            store,
            runtime_mode="live",
            allow_silence=True,
        )
        assert proactive_silent.status == ReplyStatus.SILENT
        assert proactive_silent.dialogue == ""
    finally:
        await inner.aclose()
        store.close()


# ---------------------------------------------------------------------------
# LIVE-CONF-3: Generic unknown_field honesty adaptation
# ---------------------------------------------------------------------------


def test_live_conf3_unknown_field_honesty_adapts_generically(tmp_path: Path) -> None:
    store = SQLiteMemoryStore(tmp_path / "live_conf3.db")
    store.initialize()
    planner = AdventurePlanner()

    snap_energy = WorldSnapshot(
        session_id="s-lc3",
        save_id="world-slot-lc3",
        player_uuid="p-lc3",
        unknown_fields=["machine_energy_buffer_unavailable"],
    )
    req = PlayerMessageRequest(
        request_id="req-lc3",
        session_id="s-lc3",
        save_id="world-slot-lc3",
        player_uuid="p-lc3",
        message="这台机器现在还剩多少电？",
        snapshot=snap_energy,
    )
    ctx = planner.prepare_turn(req, store)
    cand = next((c for c in ctx.candidates if c.option_id == "opt-ack-unknown-observation"), None)
    assert cand is not None
    assert "查不到" in cand.summary and "看不到" in cand.summary
    assert "箱子" not in cand.summary
    assert "坐标" not in cand.summary
    store.close()


# ---------------------------------------------------------------------------
# LIVE-CONF-4: snapshot_fallback space/underscore/punctuation & Curios matching
# ---------------------------------------------------------------------------


def test_live_conf4_snapshot_fallback_normalizes_separators_and_searches_accessories_and_targets() -> None:
    fallback = SnapshotFallbackTools()
    snap = WorldSnapshot(
        session_id="s-lc4",
        save_id="world-slot-lc4",
        player_uuid="p-lc4",
        equipment=EquipmentSummary(
            main_hand=ItemStackSummary(item_id="riftstones:rift_stone", display_name="裂隙石", count=1),
            accessories=[
                ItemStackSummary(
                    item_id="aethergear:glider_cloak",
                    display_name="滑翔披风",
                    count=1,
                    components={"curio_slot": "back"},
                ),
                ItemStackSummary(
                    item_id="aethergear:cloud_in_a_bottle",
                    display_name="瓶装云雾",
                    count=1,
                    components={"curio_slot": "belt"},
                ),
            ],
        ),
        inventory=[
            ItemStackSummary(item_id="hearthcook:ember_stew", display_name="余烬炖菜", count=4),
            ItemStackSummary(item_id="packvault:iron_backpack", display_name="铁质行囊", count=1),
            ItemStackSummary(item_id="minecraft:copper_ingot", display_name="铜锭", count=2),
            ItemStackSummary(item_id="clockworkia:steam_press", display_name="蒸汽压机", count=1),
        ],
        target=TargetSummary(kind="block", id="riftstones:prism_obelisk", display_name="棱镜方尖碑"),
        available_local_recipes=[
            RecipeSnapshot(
                recipe_id="clockworkia:steam_press",
                output_item_id="clockworkia:steam_press",
                output_count=1,
                ingredients=[
                    RecipeIngredient(item_id="minecraft:copper_ingot", count=3),
                    RecipeIngredient(item_id="minecraft:iron_block", count=1),
                ],
                source="datapack_override",
                overrides_vanilla=True,
            )
        ],
    )

    # Space / hyphen / case normalized search_registry matches across inventory, equipment, accessories, target
    for query, expected_id in (
        ("rift stone", "riftstones:rift_stone"),
        ("Rift-Stone", "riftstones:rift_stone"),
        ("glider cloak", "aethergear:glider_cloak"),
        ("cloud-in-a-bottle", "aethergear:cloud_in_a_bottle"),
        ("ember stew", "hearthcook:ember_stew"),
        ("iron backpack", "packvault:iron_backpack"),
        ("prism obelisk", "riftstones:prism_obelisk"),
        ("aethergear glider cloak", "aethergear:glider_cloak"),
    ):
        res = fallback.search_registry(snap, query=query)
        assert res.available is True, f"Expected search_registry match for {query!r}"
        ids = [row["id"] for row in res.data["results"]]
        assert expected_id in ids, f"Expected {expected_id} in {ids} for {query!r}"

    # Nonexistent entry still honestly unavailable
    miss = fallback.search_registry(snap, query="nonexistent dragon wing")
    assert miss.available is False

    # inspect_item also accepts spaced English IDs and finds accessories
    insp = fallback.inspect_item(snap, item_id="glider cloak")
    assert insp.available is True
    assert insp.data["matches"][0]["item"]["item_id"] == "aethergear:glider_cloak"
    assert insp.data["matches"][0]["provenance"] == "accessory"

    # query_recipes matches spaced English name AND localized display_name with exact shortfalls
    for rec_q in ("steam press", "Steam-Press", "蒸汽压机"):
        r_res = fallback.query_recipes(snap, item=rec_q)
        assert r_res.available is True, f"Expected recipe match for {rec_q!r}"
        rec = r_res.data["recipes"][0]
        assert rec["output_item_id"] == "clockworkia:steam_press"
        assert rec["craftable_with_carried"] is False
        missing_map = {m["item_id"]: m["missing"] for m in rec["missing_ingredients"]}
        assert missing_map == {"minecraft:copper_ingot": 1, "minecraft:iron_block": 1}


# ---------------------------------------------------------------------------
# End-to-End Execution of ALL Unseen Offline Regression Scenarios
# ---------------------------------------------------------------------------


def _load_unseen_scenarios() -> list[EvalScenario]:
    raw = json.loads(UNSEEN_REGRESSIONS_PATH.read_text(encoding="utf-8"))
    return [EvalScenario.model_validate(s) for s in raw["scenarios"]]


@pytest.mark.parametrize("scenario", _load_unseen_scenarios(), ids=lambda s: s.scenario_id)
async def test_unseen_offline_regression_scenario_passes_end_to_end(scenario: EvalScenario) -> None:
    result = await run_scenario(scenario, mode="fake")
    assert result.hard_gate_failures == [], f"Hard gate failures: {result.hard_gate_failures}"
    assert result.passed is True, (
        f"Unseen regression {scenario.scenario_id} failed: {result.failed_checks} | "
        f"dialogues={[t.dialogue for t in result.turns]}"
    )
