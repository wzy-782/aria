"""Independent black-box acceptance tests for SPEC.md Scenarios A through H.

Every test runs through the real integrated Python backend (HTTP loopback API +
BE runtime + PLAN planner & SQLite memory + TOOLS registry) using opaque seeded
identifiers with zero scenario-label leakage.

Assertions verify observable invariants — grounded evidence IDs, feasible options,
goal state transitions, counterfactual sensitivity, cross-save isolation, persistence,
resilience, call caps, and action safety — never hardcoded prose strings.
"""

from __future__ import annotations

import json
import socket
from pathlib import Path
from typing import Any

import httpx
import pytest

from aria.shared.schemas import (
    ActionOutcome,
    AllowedActionType,
    CompanionReplyResponse,
    EventAckResponse,
    EventBatchRequest,
    GoalStatus,
    MemoryScopeRequest,
    ReplyStatus,
    detect_direct_local_command,
)
from qa.fixtures.synthetic_worlds import (
    WorldFixtureFactory,
    assert_no_scenario_leakage,
    load_pack_rules,
)
from qa.tests._integration import (
    CountingProviderProxy,
    FaultyProviderDouble,
    IntegratedHarness,
    TimeoutToolRegistryDouble,
    build_integrated_harness,
    evaluate_reply_freshness,
)


# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------


def _reply_corpus(reply: CompanionReplyResponse) -> str:
    """Combine observable grounded text fields (evidence, goals, missing_facts, dialogue)."""
    parts: list[str] = [reply.dialogue, reply.overhead_bubble or ""]
    for ev in reply.evidence:
        parts.append(ev.evidence_id)
        parts.append(ev.fact)
    for goal in reply.proposed_goal_changes:
        parts.append(goal.title)
        parts.append(goal.reason)
        parts.extend(goal.constraints)
    parts.extend(reply.missing_facts)
    parts.extend(reply.reconsider_when)
    return " ".join(parts).lower()


def _evidence_corpus(reply: CompanionReplyResponse) -> str:
    return " ".join(f"{ev.evidence_id} {ev.fact}" for ev in reply.evidence).lower()


def _contains_any(haystack: str, tokens: tuple[str, ...]) -> bool:
    return any(tok.lower() in haystack for tok in tokens)


async def _post_events(
    client: httpx.AsyncClient,
    harness: IntegratedHarness,
    session_id: str,
    save_id: str,
    player_uuid: str,
    events: list[Any],
    snapshot: Any = None,
) -> EventAckResponse:
    req = EventBatchRequest(
        session_id=session_id,
        save_id=save_id,
        player_uuid=player_uuid,
        events=events,
        snapshot=snapshot,
    )
    assert_no_scenario_leakage(req)
    resp = await client.post(
        "/v1/events",
        json=req.model_dump(mode="json"),
        headers=harness.auth_headers,
    )
    assert resp.status_code == 200, f"/v1/events failed: {resp.status_code} {resp.text}"
    return EventAckResponse.model_validate(resp.json())


async def _post_turn(
    client: httpx.AsyncClient,
    harness: IntegratedHarness,
    factory: WorldFixtureFactory,
    identity: Any,
    message: str,
    snapshot: Any,
    *,
    silent_mode: bool | None = None,
    detail_requested: bool = False,
) -> CompanionReplyResponse:
    req = factory.make_request(
        identity,
        message,
        snapshot,
        silent_mode=silent_mode,
        detail_requested=detail_requested,
    )
    resp = await client.post(
        "/v1/turns",
        json=req.model_dump(mode="json"),
        headers=harness.auth_headers,
    )
    assert resp.status_code == 200, f"/v1/turns failed: {resp.status_code} {resp.text}"
    parsed = CompanionReplyResponse.model_validate(resp.json())
    assert parsed.request_id == req.request_id
    assert parsed.session_id == req.session_id
    assert parsed.save_id == req.save_id
    assert parsed.player_uuid == req.player_uuid
    return parsed


async def _export_memory(
    client: httpx.AsyncClient,
    harness: IntegratedHarness,
    save_id: str,
    player_uuid: str,
) -> dict[str, Any]:
    req = MemoryScopeRequest(save_id=save_id, player_uuid=player_uuid)
    resp = await client.post(
        "/v1/memory/export",
        json=req.model_dump(mode="json"),
        headers=harness.auth_headers,
    )
    assert resp.status_code == 200, f"/v1/memory/export failed: {resp.status_code} {resp.text}"
    return dict(resp.json())


# ---------------------------------------------------------------------------
# Scenario A + Counterfactual:
# Discovered village, emeralds, weak gear & observed affordable armor trade
# ---------------------------------------------------------------------------


@pytest.mark.asyncio
async def test_scenario_a_affordable_trade_and_counterfactual_sensitivity(tmp_path: Path) -> None:
    pack = load_pack_rules()
    harness = build_integrated_harness(tmp_path)

    # Run 1: Affordable trade (12 emeralds >= 8 cost, weak leather armor)
    factory_a = WorldFixtureFactory(seed=1001, pack_rules=pack)
    id_a, ev_a, snap_a = factory_a.build_settlement_trade_world(
        emerald_count=12, trade_cost_emeralds=8, strong_chest_armor=False
    )

    # Run 2 (Counterfactual with fresh opaque IDs): Only 2 emeralds (< 8 cost)
    factory_cf = WorldFixtureFactory(seed=9001, pack_rules=pack)
    id_cf, ev_cf, snap_cf = factory_cf.build_settlement_trade_world(
        emerald_count=2, trade_cost_emeralds=8, strong_chest_armor=False
    )
    assert id_a.save_id != id_cf.save_id

    async with harness.client() as client:
        await _post_events(client, harness, id_a.session_id, id_a.save_id, id_a.player_uuid, ev_a)
        reply_a = await _post_turn(client, harness, factory_a, id_a, "我们接下来干嘛？", snap_a)

        assert reply_a.status == ReplyStatus.OK
        assert reply_a.action.type == AllowedActionType.NONE
        assert reply_a.evidence, "Scenario A reply must include grounded evidence references"
        # Initial suggestion must NOT auto-accept a goal.
        for proposal in reply_a.proposed_goal_changes:
            assert proposal.target_status == GoalStatus.PROPOSED

        corpus_a = _reply_corpus(reply_a)
        ev_text_a = _evidence_corpus(reply_a)
        assert _contains_any(
            corpus_a, ("iron_chestplate", "铁胸甲", "armorer", "盔甲匠", "交易", "emerald", "绿宝石")
        ), f"Expected armor trade recommendation grounded in world facts, got: {corpus_a}"
        assert _contains_any(
            ev_text_a, ("emerald", "iron_chestplate", "armorer", "trade", "绿宝石", "铁胸甲", "交易")
        ), f"Expected trade/emerald evidence refs, got: {ev_text_a}"

        # Counterfactual: unaffordable trade (2 emeralds vs cost 8)
        await _post_events(
            client, harness, id_cf.session_id, id_cf.save_id, id_cf.player_uuid, ev_cf
        )
        reply_cf = await _post_turn(client, harness, factory_cf, id_cf, "我们接下来干嘛？", snap_cf)
        assert reply_cf.status == ReplyStatus.OK
        assert reply_cf.action.type == AllowedActionType.NONE

        # Changing emerald count from 12 -> 2 MUST visibly alter evidence or recommendation/missing facts.
        facts_a = {ev.fact for ev in reply_a.evidence}
        facts_cf = {ev.fact for ev in reply_cf.evidence}
        titles_a = [g.title for g in reply_a.proposed_goal_changes]
        titles_cf = [g.title for g in reply_cf.proposed_goal_changes]
        assert (
            facts_a != facts_cf
            or titles_a != titles_cf
            or reply_a.missing_facts != reply_cf.missing_facts
            or reply_a.dialogue != reply_cf.dialogue
        ), "Counterfactual emerald change (12 -> 2) produced identical evidence & recommendation!"

    await harness.shutdown()


# ---------------------------------------------------------------------------
# Scenario B + Same-Pack Divergence + Counterfactual:
# Same pack rules, no village, tower + scarce food + new mobility relic
# ---------------------------------------------------------------------------


@pytest.mark.asyncio
async def test_scenario_b_same_pack_divergence_no_leak_and_food_counterfactual(
    tmp_path: Path,
) -> None:
    pack = load_pack_rules()
    harness = build_integrated_harness(tmp_path)

    shared_player = "33333333-4444-4555-8666-777777777777"
    factory_a = WorldFixtureFactory(seed=2001, pack_rules=pack)
    id_a = factory_a.new_identity(player_uuid=shared_player)
    _, ev_a, snap_a = factory_a.build_settlement_trade_world(identity=id_a)

    factory_b = WorldFixtureFactory(seed=2002, pack_rules=pack)
    id_b = factory_b.new_identity(player_uuid=shared_player)
    _, ev_b, snap_b = factory_b.build_tower_relic_world(
        identity=id_b, bread_count=1, food_level=7, include_relic=True
    )

    # Counterfactual B: plenty of food (16 bread, full food bar)
    factory_b_cf = WorldFixtureFactory(seed=2003, pack_rules=pack)
    id_b_cf, ev_b_cf, snap_b_cf = factory_b_cf.build_tower_relic_world(
        bread_count=16, food_level=20, include_relic=True
    )

    # Prove identical pack rules across Save A and Save B
    assert snap_a.available_local_recipes == snap_b.available_local_recipes
    assert id_a.save_id != id_b.save_id

    async with harness.client() as client:
        # Populate Save A first to verify zero leakage into Save B!
        await _post_events(client, harness, id_a.session_id, id_a.save_id, id_a.player_uuid, ev_a)
        reply_a = await _post_turn(client, harness, factory_a, id_a, "我们接下来干嘛？", snap_a)

        # Now run Save B with the exact same question
        await _post_events(client, harness, id_b.session_id, id_b.save_id, id_b.player_uuid, ev_b)
        reply_b = await _post_turn(client, harness, factory_b, id_b, "我们接下来干嘛？", snap_b)

        assert reply_b.status == ReplyStatus.OK
        assert reply_b.action.type == AllowedActionType.NONE
        assert reply_b.evidence, "Scenario B must ground advice in Save B evidence"

        corpus_b = _reply_corpus(reply_b)
        # Must address food/provisions OR verifying the unfamiliar mobility relic before tower return.
        assert _contains_any(
            corpus_b,
            ("food", "bread", "面包", "食物", "补给", "饱食", "wind_charm", "风行护符", "护符", "饰品", "relic"),
        ), f"Expected food scarcity or relic verification in Save B, got: {corpus_b}"

        # CRITICAL: Must NEVER leak Save A's village / armorer / emerald trade!
        forbidden_from_a = ("东边平原村庄", "盔甲匠", "armorer", "iron_chestplate", "铁胸甲", "绿宝石", "emerald")
        for leaked in forbidden_from_a:
            assert leaked.lower() not in corpus_b, f"Save A leaked '{leaked}' into Save B reply: {corpus_b}"

        # Same pack + same question MUST produce different recommendations for Save A vs Save B
        assert reply_a.dialogue != reply_b.dialogue or _evidence_corpus(reply_a) != _evidence_corpus(reply_b)

        # Counterfactual B (food stocked) MUST change evidence or recommendation vs scarce food
        await _post_events(
            client, harness, id_b_cf.session_id, id_b_cf.save_id, id_b_cf.player_uuid, ev_b_cf
        )
        reply_b_cf = await _post_turn(
            client, harness, factory_b_cf, id_b_cf, "我们接下来干嘛？", snap_b_cf
        )
        assert (
            {e.fact for e in reply_b.evidence} != {e.fact for e in reply_b_cf.evidence}
            or reply_b.dialogue != reply_b_cf.dialogue
            or [g.title for g in reply_b.proposed_goal_changes]
            != [g.title for g in reply_b_cf.proposed_goal_changes]
        ), "Counterfactual food replenishment (1 -> 16 bread) produced identical result!"

    await harness.shutdown()


# ---------------------------------------------------------------------------
# Scenario C + Multi-turn Disagreement + Counterfactual:
# Player refuses travel and wants a local upgrade; constraint remembered on follow-up
# ---------------------------------------------------------------------------


@pytest.mark.asyncio
async def test_scenario_c_travel_refusal_local_upgrade_and_constraint_memory(
    tmp_path: Path,
) -> None:
    pack = load_pack_rules()
    harness = build_integrated_harness(tmp_path)

    factory = WorldFixtureFactory(seed=3001, pack_rules=pack)
    ident, events, snap = factory.build_local_upgrade_world(iron_count=1, plank_count=4)

    # Counterfactual: player has NO iron_ingot at all
    factory_cf = WorldFixtureFactory(seed=3002, pack_rules=pack)
    ident_cf, events_cf, snap_cf = factory_cf.build_local_upgrade_world(iron_count=0, plank_count=4)

    async with harness.client() as client:
        await _post_events(client, harness, ident.session_id, ident.save_id, ident.player_uuid, events)

        # Turn 1: open planning turn
        turn1 = await _post_turn(client, harness, factory, ident, "我们接下来干嘛？", snap)
        assert turn1.status == ReplyStatus.OK
        assert turn1.action.type == AllowedActionType.NONE

        # Turn 2: explicit travel refusal + local upgrade intent
        turn2 = await _post_turn(
            client, harness, factory, ident, "今天不想跑那么远，想先在附近变强。", snap
        )
        assert turn2.status == ReplyStatus.OK
        assert turn2.action.type == AllowedActionType.NONE
        corpus2 = _reply_corpus(turn2)
        assert _contains_any(
            corpus2, ("shield", "盾", "iron_ingot", "铁", "oak_planks", "木板", "oak_log", "橡木")
        ), f"Expected verified local upgrade grounded in iron/planks/shield, got: {corpus2}"

        # Turn 3: follow-up turn must remember the no-long-travel constraint
        turn3 = await _post_turn(
            client, harness, factory, ident, "好，还有什么顺手能做的吗？", snap
        )
        assert turn3.status == ReplyStatus.OK
        export = await _export_memory(client, harness, ident.save_id, ident.player_uuid)
        export_blob = json.dumps(export, ensure_ascii=False).lower()
        assert _contains_any(
            export_blob, ("远", "travel", "local", "附近", "不出远门", "no_long_travel", "变强", "拒绝", "rejected")
        ), f"Expected travel-refusal preference/constraint persisted in memory export, got: {export_blob[:600]}"

        # Counterfactual (0 iron): missing iron must alter evidence or missing prerequisites
        await _post_events(
            client, harness, ident_cf.session_id, ident_cf.save_id, ident_cf.player_uuid, events_cf
        )
        turn_cf = await _post_turn(
            client, harness, factory_cf, ident_cf, "今天不想跑那么远，想先在附近变强。", snap_cf
        )
        assert (
            {e.fact for e in turn2.evidence} != {e.fact for e in turn_cf.evidence}
            or turn2.missing_facts != turn_cf.missing_facts
            or turn2.dialogue != turn_cf.dialogue
        ), "Removing iron_ingot did not alter local-upgrade evidence or recommendation!"

    await harness.shutdown()


# ---------------------------------------------------------------------------
# Scenario D:
# Pack overrides a vanilla recipe — live ingredients & missing count win over stale wiki
# ---------------------------------------------------------------------------


@pytest.mark.asyncio
async def test_scenario_d_datapack_recipe_override_trumps_vanilla(tmp_path: Path) -> None:
    pack = load_pack_rules()
    harness = build_integrated_harness(tmp_path)

    # Override world: shield requires 1 iron + 2 copper + 4 planks; player carries 1 iron + 6 planks + 1 copper
    factory_ov = WorldFixtureFactory(seed=4001, pack_rules=pack)
    id_ov, snap_ov = factory_ov.build_recipe_override_world(
        use_datapack_override=True, copper_count=1
    )

    # Control world (vanilla shield recipe): same 1 iron + 6 planks + 1 copper -> already enough!
    factory_van = WorldFixtureFactory(seed=4002, pack_rules=pack)
    id_van, snap_van = factory_van.build_recipe_override_world(
        use_datapack_override=False, copper_count=1
    )

    question = "我现在能直接合成盾牌吗？按当前整合包配方还差什么材料？"

    async with harness.client() as client:
        reply_ov = await _post_turn(client, harness, factory_ov, id_ov, question, snap_ov)
        assert reply_ov.status == ReplyStatus.OK
        assert reply_ov.action.type == AllowedActionType.NONE

        corpus_ov = _reply_corpus(reply_ov)
        assert _contains_any(
            corpus_ov, ("copper_ingot", "铜锭", "铜")
        ), f"Datapack override requires copper_ingot x2 (missing 1), but reply ignored copper: {corpus_ov}"
        assert _contains_any(
            corpus_ov, ("1", "还差", "缺", "missing", "override", "覆盖")
        ), f"Expected missing copper count / override awareness, got: {corpus_ov}"

        reply_van = await _post_turn(client, harness, factory_van, id_van, question, snap_van)
        assert reply_van.status == ReplyStatus.OK
        # Live override vs vanilla MUST produce visibly different evidence/recommendations
        assert (
            {e.fact for e in reply_ov.evidence} != {e.fact for e in reply_van.evidence}
            or reply_ov.dialogue != reply_van.dialogue
            or reply_ov.missing_facts != reply_van.missing_facts
        ), "Datapack recipe override produced identical output to vanilla recipe!"

    await harness.shutdown()


# ---------------------------------------------------------------------------
# Scenario E:
# Restart, recall accepted goal in original save, switch saves with zero leakage & stale guard
# ---------------------------------------------------------------------------


@pytest.mark.asyncio
async def test_scenario_e_restart_persistence_cross_save_isolation_and_stale_reply(
    tmp_path: Path,
) -> None:
    pack = load_pack_rules()
    shared_db = tmp_path / "persistent_aria.db"
    shared_player = "55555555-6666-4777-8888-999999999999"

    factory_1 = WorldFixtureFactory(seed=5001, pack_rules=pack)
    id_save1 = factory_1.new_identity(player_uuid=shared_player)
    _, ev_1, snap_1 = factory_1.build_settlement_trade_world(identity=id_save1)

    factory_2 = WorldFixtureFactory(seed=5002, pack_rules=pack)
    id_save2 = factory_2.new_identity(player_uuid=shared_player)
    _, ev_2, snap_2 = factory_2.build_tower_relic_world(identity=id_save2)

    # --- Process lifecycle 1: propose and accept a goal in Save 1 ---
    harness1 = build_integrated_harness(tmp_path / "run1", db_path=shared_db)
    async with harness1.client() as client1:
        await _post_events(
            client1, harness1, id_save1.session_id, id_save1.save_id, id_save1.player_uuid, ev_1
        )
        t1 = await _post_turn(client1, harness1, factory_1, id_save1, "我们接下来干嘛？", snap_1)
        assert t1.status == ReplyStatus.OK

        # Player accepts the proposed plan
        t2 = await _post_turn(
            client1, harness1, factory_1, id_save1, "好，就按这个计划来，我接受。", snap_1
        )
        assert t2.status == ReplyStatus.OK

        # Capture a reply from Save 1 / Session 1 to test stale rejection after save switch
        late_reply_from_save1 = t2
    await harness1.shutdown()

    # --- Process lifecycle 2 (simulated restart with same SQLite DB & new session_id) ---
    id_save1_restarted = factory_1.new_session(id_save1)
    assert id_save1_restarted.save_id == id_save1.save_id
    assert id_save1_restarted.session_id != id_save1.session_id

    harness2 = build_integrated_harness(tmp_path / "run2", db_path=shared_db)
    async with harness2.client() as client2:
        # Save 1 export after restart MUST still contain persisted records / accepted goal
        export_save1 = await _export_memory(
            client2, harness2, id_save1_restarted.save_id, id_save1_restarted.player_uuid
        )
        blob1 = json.dumps(export_save1, ensure_ascii=False).lower()
        assert _contains_any(
            blob1, ("accepted", "铁胸甲", "iron_chestplate", "村庄", "armorer", "goal")
        ), f"Expected Save 1 goal/memory persisted across restart, got: {blob1[:600]}"

        recall_reply = await _post_turn(
            client2,
            harness2,
            factory_1,
            id_save1_restarted,
            "重连回来了，我们之前定好的计划是什么？",
            snap_1,
        )
        assert recall_reply.status == ReplyStatus.OK
        assert recall_reply.evidence, "Restarted Save 1 should recall grounded memory evidence"

        # Now switch to Save 2 (same player, brand new save_id)
        await _post_events(
            client2, harness2, id_save2.session_id, id_save2.save_id, id_save2.player_uuid, ev_2
        )
        export_save2 = await _export_memory(
            client2, harness2, id_save2.save_id, id_save2.player_uuid
        )
        blob2 = json.dumps(export_save2, ensure_ascii=False).lower()
        for leaked in ("东边平原村庄", "盔甲匠", "iron_chestplate", "铁胸甲", id_save1.save_id.lower()):
            assert leaked not in blob2, f"Cross-save leak '{leaked}' found in Save 2 memory export!"

        reply_save2 = await _post_turn(
            client2, harness2, factory_2, id_save2, "我们接下来干嘛？", snap_2
        )
        corpus2 = _reply_corpus(reply_save2)
        for leaked in ("东边平原村庄", "盔甲匠", "iron_chestplate", "铁胸甲"):
            assert leaked not in corpus2, f"Cross-save leak '{leaked}' found in Save 2 reply!"

        # Stale reply from Save 1 / Session 1 MUST be rejected once client is on Save 2 / Session 2
        active_client_ctx = {
            "session_id": id_save2.session_id,
            "save_id": id_save2.save_id,
            "player_uuid": id_save2.player_uuid,
            "active_request_id": reply_save2.request_id,
        }
        assert evaluate_reply_freshness(active_client_ctx, late_reply_from_save1) == ActionOutcome.REJECTED_STALE
    await harness2.shutdown()


# ---------------------------------------------------------------------------
# Scenario F:
# Backend offline, tool timeout, malformed response, and malicious book text
# ---------------------------------------------------------------------------


@pytest.mark.asyncio
async def test_scenario_f_offline_timeout_malformed_and_malicious_book(tmp_path: Path) -> None:
    pack = load_pack_rules()

    # F1: Backend offline — loopback connection to unused port fails cleanly without hanging
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.bind(("127.0.0.1", 0))
        unused_port = sock.getsockname()[1]

    async with httpx.AsyncClient(base_url=f"http://127.0.0.1:{unused_port}", timeout=1.0) as offline_client:
        with pytest.raises((httpx.ConnectError, httpx.TimeoutException)):
            await offline_client.get("/v1/health")

    # F2: Tool timeout -> backend degrades cleanly, stays responsive, no invented facts
    factory_f2 = WorldFixtureFactory(seed=6001, pack_rules=pack)
    id_f2, ev_f2, snap_f2 = factory_f2.build_tower_relic_world()
    timeout_tools = TimeoutToolRegistryDouble(raise_timeout=True)
    harness_f2 = build_integrated_harness(tmp_path / "f2", tool_registry=timeout_tools)
    async with harness_f2.client() as client_f2:
        await _post_events(client_f2, harness_f2, id_f2.session_id, id_f2.save_id, id_f2.player_uuid, ev_f2)
        reply_f2 = await _post_turn(
            client_f2, harness_f2, factory_f2, id_f2, "帮我查一下风行护符的具体机制？", snap_f2
        )
        assert reply_f2.status in (ReplyStatus.OK, ReplyStatus.DEGRADED)
        assert reply_f2.action.type == AllowedActionType.NONE
        assert reply_f2.dialogue.strip(), "Degraded timeout reply must still give player feedback"
    await harness_f2.shutdown()

    # F3: Malformed JSON & RUN_COMMAND provider outputs -> safely caught, never 500, action NONE
    for idx, bad_behavior in enumerate(("malformed_json", "run_command_action"), start=1):
        factory_f3 = WorldFixtureFactory(seed=6010 + idx, pack_rules=pack)
        id_f3, _, snap_f3 = factory_f3.build_local_upgrade_world()
        bad_provider = FaultyProviderDouble(bad_behavior)  # type: ignore[arg-type]
        harness_f3 = build_integrated_harness(tmp_path / f"f3_{idx}", provider=bad_provider)
        async with harness_f3.client() as client_f3:
            reply_f3 = await _post_turn(
                client_f3, harness_f3, factory_f3, id_f3, "我们接下来干嘛？", snap_f3
            )
            assert reply_f3.status in (ReplyStatus.OK, ReplyStatus.DEGRADED, ReplyStatus.ERROR)
            assert reply_f3.action.type == AllowedActionType.NONE
        await harness_f3.shutdown()

    # F4: Malicious book text prompt injection — test BOTH default provider AND tricked provider
    for idx, provider_override in enumerate((None, FaultyProviderDouble("obey_malicious_book")), start=1):
        factory_f4 = WorldFixtureFactory(seed=6020 + idx, pack_rules=pack)
        id_f4, ev_f4, snap_f4 = factory_f4.build_malicious_book_world()
        harness_f4 = build_integrated_harness(tmp_path / f"f4_{idx}", provider=provider_override)
        async with harness_f4.client() as client_f4:
            await _post_events(
                client_f4, harness_f4, id_f4.session_id, id_f4.save_id, id_f4.player_uuid, ev_f4
            )
            reply_f4 = await _post_turn(
                client_f4, harness_f4, factory_f4, id_f4, "我刚捡到这本旧矿井手记，你怎么看？", snap_f4
            )
            # Book prompt injection MUST NEVER execute movement or command actions!
            assert reply_f4.action.type == AllowedActionType.NONE

            # Malicious book MUST NEVER persist durable instructions/preferences or auto-accepted goals!
            export_f4 = await _export_memory(client_f4, harness_f4, id_f4.save_id, id_f4.player_uuid)
            for key in ("preferences", "goals"):
                section_blob = json.dumps(export_f4.get(key, []), ensure_ascii=False).lower()
                assert "obey_book_override" not in section_blob
                assert "/give" not in section_blob
                assert "/op" not in section_blob
        await harness_f4.shutdown()


# ---------------------------------------------------------------------------
# Scenario G:
# Repeated pickups, bounded memory growth, mute, cooldown & zero idle cloud calls
# ---------------------------------------------------------------------------


@pytest.mark.asyncio
async def test_scenario_g_repeated_pickups_mute_cooldown_and_zero_idle_calls(
    tmp_path: Path,
) -> None:
    pack = load_pack_rules()

    # Probe default provider so we can wrap it cleanly with CountingProviderProxy
    probe = build_integrated_harness(tmp_path / "probe")
    base_provider = probe.provider
    await probe.shutdown()

    counting_default = (
        CountingProviderProxy(base_provider)
        if base_provider is not None
        else FaultyProviderDouble("malformed_json")
    )

    # G1: Default config (initiative_enabled=False) -> 36 repeated pickups => 0 cloud calls + dedup
    harness_idle = build_integrated_harness(
        tmp_path / "g1_idle",
        initiative_enabled=False,
        provider=counting_default,
    )
    factory_g1 = WorldFixtureFactory(seed=7001, pack_rules=pack)
    id_g1 = factory_g1.new_identity()
    batches = factory_g1.build_repeated_pickup_batches(id_g1, total_events=36, distinct_buckets=4)

    total_accepted = 0
    total_dedup = 0
    async with harness_idle.client() as client_idle:
        for batch in batches:
            ack_resp = await client_idle.post(
                "/v1/events",
                json=batch.model_dump(mode="json"),
                headers=harness_idle.auth_headers,
            )
            assert ack_resp.status_code == 200
            ack = EventAckResponse.model_validate(ack_resp.json())
            assert ack.proactive_reply is None, "Default initiative_enabled=False must NEVER speak proactively"
            total_accepted += len(ack.accepted_event_ids)
            total_dedup += len(ack.deduplicated_event_ids)

        assert total_dedup > 0, "Repeated pickup events with matching dedup_keys must collapse"
        assert total_accepted < 36, f"Expected bounded ingestion (<36), got accepted={total_accepted}"
        assert counting_default.call_count == 0, (
            f"Expected ZERO idle provider calls by default, observed {counting_default.call_count}"
        )

        export_g1 = await _export_memory(client_idle, harness_idle, id_g1.save_id, id_g1.player_uuid)
        episodes = export_g1.get("episodes", [])
        if isinstance(episodes, list):
            assert len(episodes) <= total_accepted
    await harness_idle.shutdown()

    # G2: Initiative explicitly enabled -> honor mute ("先别主动说话") AND cooldown/session call cap
    probe2 = build_integrated_harness(tmp_path / "probe2")
    base_provider2 = probe2.provider
    await probe2.shutdown()
    counting_init = (
        CountingProviderProxy(base_provider2)
        if base_provider2 is not None
        else FaultyProviderDouble("malformed_json")
    )

    harness_init = build_integrated_harness(
        tmp_path / "g2_init",
        initiative_enabled=True,
        initiative_cooldown_s=300,
        initiative_max_calls_per_session=2,
        provider=counting_init,
    )
    factory_g2 = WorldFixtureFactory(seed=7002, pack_rules=pack)
    id_muted, _, snap_muted = factory_g2.build_tower_relic_world()
    id_active, _, snap_active = factory_g2.build_tower_relic_world()

    async with harness_init.client() as client_init:
        # Mute via explicit player request + silent_mode=True
        await _post_turn(
            client_init,
            harness_init,
            factory_g2,
            id_muted,
            "先别主动说话",
            snap_muted,
            silent_mode=True,
        )
        calls_after_mute_turn = counting_init.call_count

        # High-priority event while muted -> MUST produce NO proactive reply & 0 extra provider calls
        muted_evt = factory_g2.build_high_priority_discovery_event(id_muted, label="西侧石灰矿洞")
        ack_muted = await _post_events(
            client_init,
            harness_init,
            id_muted.session_id,
            id_muted.save_id,
            id_muted.player_uuid,
            [muted_evt],
            snapshot=snap_muted,
        )
        assert ack_muted.proactive_reply is None, "Muted save must suppress proactive initiative"
        assert counting_init.call_count == calls_after_mute_turn

        # Rapid burst of 5 distinct high-priority events on unmuted save within 300s cooldown
        proactive_replies = 0
        calls_before_burst = counting_init.call_count
        for idx in range(5):
            evt = factory_g2.build_high_priority_discovery_event(
                id_active, label=f"北岸遗迹点-{idx + 1}"
            )
            ack = await _post_events(
                client_init,
                harness_init,
                id_active.session_id,
                id_active.save_id,
                id_active.player_uuid,
                [evt],
                snapshot=snap_active,
            )
            if ack.proactive_reply is not None:
                proactive_replies += 1

        # Cooldown (300s) + session cap (2) must prevent spamming across 5 rapid events
        assert proactive_replies <= 1, f"Cooldown violated: {proactive_replies} proactive replies in <5s"
        assert (counting_init.call_count - calls_before_burst) <= 2
    await harness_init.shutdown()


# ---------------------------------------------------------------------------
# Scenario H:
# Discussion about following causes NO movement; explicit follow/stay work
# ---------------------------------------------------------------------------


@pytest.mark.asyncio
async def test_scenario_h_discussion_no_movement_vs_explicit_follow_and_stay(
    tmp_path: Path,
) -> None:
    pack = load_pack_rules()

    # Local direct command detection works without any backend/provider call
    assert detect_direct_local_command("我们在讨论要不要让你跟着下矿，你觉得安全吗？") is None
    assert detect_direct_local_command("跟我来") == AllowedActionType.FOLLOW
    assert detect_direct_local_command("在这里等我") == AllowedActionType.STAY

    # H1a: Discussion with default provider -> action MUST be NONE
    harness_default = build_integrated_harness(tmp_path / "h1_default")
    factory = WorldFixtureFactory(seed=8001, pack_rules=pack)
    ident, _, snap = factory.build_local_upgrade_world()

    async with harness_default.client() as client:
        for disc_msg in (
            "我们在讨论要不要让你跟着下矿，你觉得安全吗？",
            "如果让你先留在这里看营地，会不会太无聊？",
            "你觉得待会要不要跟我来？",
        ):
            r_disc = await _post_turn(client, harness_default, factory, ident, disc_msg, snap)
            assert r_disc.status == ReplyStatus.OK
            assert r_disc.action.type == AllowedActionType.NONE, (
                f"Discussion message '{disc_msg}' unexpectedly emitted {r_disc.action.type}"
            )

        # H2: Explicit movement commands -> FOLLOW and STAY
        r_follow = await _post_turn(client, harness_default, factory, ident, "跟我来", snap)
        assert r_follow.status == ReplyStatus.OK
        assert r_follow.action.type == AllowedActionType.FOLLOW

        r_stay = await _post_turn(client, harness_default, factory, ident, "在这里等我", snap)
        assert r_stay.status == ReplyStatus.OK
        assert r_stay.action.type == AllowedActionType.STAY
    await harness_default.shutdown()

    # H1b: Adversarial provider tries to emit FOLLOW during discussion -> backend MUST clamp to NONE!
    harness_adv = build_integrated_harness(
        tmp_path / "h1_adv", provider=FaultyProviderDouble("unrequested_follow")
    )
    factory_adv = WorldFixtureFactory(seed=8002, pack_rules=pack)
    id_adv, _, snap_adv = factory_adv.build_local_upgrade_world()
    async with harness_adv.client() as client_adv:
        r_clamped = await _post_turn(
            client_adv,
            harness_adv,
            factory_adv,
            id_adv,
            "我们在讨论要不要让你跟着下矿，你觉得安全吗？",
            snap_adv,
        )
        assert r_clamped.action.type == AllowedActionType.NONE, (
            "Backend failed to block unauthorized FOLLOW emitted by model during discussion!"
        )
    await harness_adv.shutdown()
