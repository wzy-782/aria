"""Unit and acceptance tests for the local InitiativeGate."""

from __future__ import annotations

from pathlib import Path

from aria.memory.store import SQLiteMemoryStore
from aria.planning.initiative import InitiativeGate
from aria.planning.planner import AdventurePlanner
from aria.shared.schemas import (
    EventImportance,
    EventType,
    GameEvent,
    GoalStatus,
    PlayerStateSummary,
    WorldSnapshot,
)


def _make_event(
    *,
    event_id: str = "evt-1",
    dedup_key: str = "key-1",
    save_id: str = "save-init",
    player_uuid: str = "player-1",
    session_id: str = "sess-1",
    timestamp_ms: int = 1_765_793_500_000,
    event_type: EventType = EventType.PICKUP,
    summary: str = "Picked up minecraft:cobblestone x4",
    importance: EventImportance = EventImportance.LOW,
    payload: dict | None = None,
) -> GameEvent:
    return GameEvent(
        event_id=event_id,
        dedup_key=dedup_key,
        session_id=session_id,
        save_id=save_id,
        player_uuid=player_uuid,
        timestamp_ms=timestamp_ms,
        event_type=event_type,
        summary=summary,
        importance=importance,
        payload=payload or {},
    )


def _make_snapshot(
    *,
    save_id: str = "save-init",
    player_uuid: str = "player-1",
    session_id: str = "sess-1",
    in_combat: bool = False,
    in_screen: bool = False,
) -> WorldSnapshot:
    return WorldSnapshot(
        session_id=session_id,
        save_id=save_id,
        player_uuid=player_uuid,
        player_state=PlayerStateSummary(in_combat=in_combat, in_screen=in_screen),
    )


def test_zero_background_calls_when_disabled(tmp_path: Path) -> None:
    store = SQLiteMemoryStore(tmp_path / "init_off.db")
    store.initialize()
    planner = AdventurePlanner()

    death_ev = _make_event(
        event_id="evt-death",
        dedup_key="death:1",
        event_type=EventType.DEATH,
        summary="Player died in cave",
        importance=EventImportance.HIGH,
    )
    decision = planner.evaluate_initiative(
        [death_ev],
        _make_snapshot(),
        store,
        initiative_enabled=False,
        cooldown_s=60,
        max_calls_per_session=6,
    )
    assert decision.should_speak is False
    assert decision.reason == "initiative_disabled"
    store.close()


def test_routine_pickups_and_rejected_goals_never_trigger(tmp_path: Path) -> None:
    store = SQLiteMemoryStore(tmp_path / "init_filter.db")
    store.initialize()
    gate = InitiativeGate()

    # Record a rejected travel goal.
    store.upsert_goal(
        "save-init",
        "player-1",
        "前往河对岸高塔探索",
        GoalStatus.REJECTED,
        "今天不想跑那么远",
        constraints=["avoid_long_travel"],
    )

    # Routine cobblestone pickups must never trigger.
    pickups = [
        _make_event(
            event_id=f"p-{i}",
            dedup_key=f"pickup:cobble:{i}",
            timestamp_ms=1_000_000 + i * 1000,
            payload={"item_id": "minecraft:cobblestone", "count": 2},
            importance=EventImportance.LOW,
        )
        for i in range(10)
    ]
    d_pickup = gate.evaluate(
        pickups,
        _make_snapshot(),
        store,
        initiative_enabled=True,
        cooldown_s=60,
        max_calls_per_session=6,
    )
    assert d_pickup.should_speak is False

    # High-importance event relating only to the REJECTED tower goal must be suppressed.
    ev_rejected = _make_event(
        event_id="evt-tower-again",
        dedup_key="bookmark:river_tower_2",
        timestamp_ms=1_100_000,
        event_type=EventType.LOCATION_BOOKMARK,
        summary="Spotted 河对岸高塔 again",
        payload={"label": "河对岸高塔"},
        importance=EventImportance.HIGH,
    )
    d_rej = gate.evaluate(
        [ev_rejected],
        _make_snapshot(),
        store,
        initiative_enabled=True,
        cooldown_s=60,
        max_calls_per_session=6,
    )
    assert d_rej.should_speak is False
    assert d_rej.reason == "matches_rejected_goal_suppressed"
    store.close()


def test_silent_mode_combat_and_screen_quiet_periods(tmp_path: Path) -> None:
    store = SQLiteMemoryStore(tmp_path / "init_quiet.db")
    store.initialize()
    gate = InitiativeGate()

    hazard = _make_event(
        event_id="evt-loss",
        dedup_key="loss:1",
        event_type=EventType.RESOURCE_LOSS,
        summary="Lost iron_ingot after creeper blast",
        importance=EventImportance.HIGH,
    )

    # Quiet in combat.
    d_combat = gate.evaluate(
        [hazard],
        _make_snapshot(in_combat=True),
        store,
        initiative_enabled=True,
        cooldown_s=60,
        max_calls_per_session=6,
    )
    assert d_combat.should_speak is False
    assert d_combat.reason == "player_in_combat"

    # Quiet in open UI screen.
    d_screen = gate.evaluate(
        [hazard],
        _make_snapshot(in_screen=True),
        store,
        initiative_enabled=True,
        cooldown_s=60,
        max_calls_per_session=6,
    )
    assert d_screen.should_speak is False
    assert d_screen.reason == "player_in_screen"

    # Quiet in silent mode ("先别主动说话").
    store.set_silent_mode("save-init", "player-1", True)
    d_silent = gate.evaluate(
        [hazard],
        _make_snapshot(),
        store,
        initiative_enabled=True,
        cooldown_s=60,
        max_calls_per_session=6,
    )
    assert d_silent.should_speak is False
    assert d_silent.reason == "silent_mode_active"

    # Unmute -> serious hazard triggers cleanly.
    store.set_silent_mode("save-init", "player-1", False)
    d_ok = gate.evaluate(
        [hazard],
        _make_snapshot(),
        store,
        initiative_enabled=True,
        cooldown_s=60,
        max_calls_per_session=6,
    )
    assert d_ok.should_speak is True
    assert d_ok.trigger_event_id == "evt-loss"
    assert len(d_ok.evidence) >= 1
    store.close()


def test_accepted_goal_trigger_cooldown_dedup_and_session_cap(tmp_path: Path) -> None:
    db_path = tmp_path / "init_caps.db"
    store = SQLiteMemoryStore(db_path)
    store.initialize()
    gate = InitiativeGate()

    store.upsert_goal(
        "save-init",
        "player-1",
        "补齐盾牌提升近战防护",
        GoalStatus.ACCEPTED,
        "玩家接受做盾牌",
        goal_id="goal-shield",
    )

    # 1) High-importance iron pickup directly unlocks accepted shield goal -> triggers!
    ev1 = _make_event(
        event_id="evt-iron-1",
        dedup_key="pickup:iron:1",
        timestamp_ms=2_000_000,
        event_type=EventType.PICKUP,
        summary="Picked up minecraft:iron_ingot x3",
        payload={"item_id": "minecraft:iron_ingot", "count": 3},
        importance=EventImportance.HIGH,
    )
    d1 = gate.evaluate(
        [ev1], _make_snapshot(), store, initiative_enabled=True, cooldown_s=120, max_calls_per_session=2
    )
    assert d1.should_speak is True
    assert "affects_accepted_goal:goal-shield" == d1.reason

    # 2) Another event within cooldown_s=120s is blocked.
    ev2_early = _make_event(
        event_id="evt-iron-2",
        dedup_key="pickup:iron:2",
        timestamp_ms=2_060_000,
        event_type=EventType.PICKUP,
        summary="Picked up minecraft:oak_planks x6",
        payload={"item_id": "minecraft:oak_planks", "count": 6},
        importance=EventImportance.HIGH,
    )
    d2 = gate.evaluate(
        [ev2_early], _make_snapshot(), store, initiative_enabled=True, cooldown_s=120, max_calls_per_session=2
    )
    assert d2.should_speak is False
    assert d2.reason == "cooldown_active"

    # 3) Replaying exact same dedup_key AFTER cooldown is still suppressed.
    ev1_replay = _make_event(
        event_id="evt-iron-1-dup",
        dedup_key="pickup:iron:1",
        timestamp_ms=2_200_000,
        event_type=EventType.PICKUP,
        summary="Picked up minecraft:iron_ingot x3",
        payload={"item_id": "minecraft:iron_ingot", "count": 3},
        importance=EventImportance.HIGH,
    )
    d_dup = gate.evaluate(
        [ev1_replay], _make_snapshot(), store, initiative_enabled=True, cooldown_s=120, max_calls_per_session=2
    )
    assert d_dup.should_speak is False
    assert d_dup.reason == "duplicate_event_suppressed"

    # 4) Distinct event after cooldown succeeds (2nd call -> hits session cap of 2).
    ev3 = _make_event(
        event_id="evt-planks-3",
        dedup_key="pickup:planks:3",
        timestamp_ms=2_250_000,
        event_type=EventType.PICKUP,
        summary="Picked up minecraft:oak_planks x6",
        payload={"item_id": "minecraft:oak_planks", "count": 6},
        importance=EventImportance.HIGH,
    )
    d3 = gate.evaluate(
        [ev3], _make_snapshot(), store, initiative_enabled=True, cooldown_s=120, max_calls_per_session=2
    )
    assert d3.should_speak is True

    # 5) Even after cooldown and reopening SQLite, 3rd call in SAME session hits cap.
    store.close()
    store2 = SQLiteMemoryStore(db_path)
    store2.initialize()
    ev4 = _make_event(
        event_id="evt-death-4",
        dedup_key="death:4",
        timestamp_ms=2_500_000,
        event_type=EventType.DEATH,
        summary="Player died",
        importance=EventImportance.HIGH,
    )
    d4 = gate.evaluate(
        [ev4], _make_snapshot(), store2, initiative_enabled=True, cooldown_s=120, max_calls_per_session=2
    )
    assert d4.should_speak is False
    assert d4.reason == "session_call_cap_reached"

    # 6) New session resets per-session call cap cleanly.
    ev5_new_sess = _make_event(
        event_id="evt-death-5",
        dedup_key="death:5",
        session_id="sess-2",
        timestamp_ms=2_800_000,
        event_type=EventType.DEATH,
        summary="Player died in new session",
        importance=EventImportance.HIGH,
    )
    d5 = gate.evaluate(
        [ev5_new_sess],
        _make_snapshot(session_id="sess-2"),
        store2,
        initiative_enabled=True,
        cooldown_s=120,
        max_calls_per_session=2,
    )
    assert d5.should_speak is True
    store2.close()


def test_chat_mute_toggle_and_cross_save_initiative_isolation(tmp_path: Path) -> None:
    store = SQLiteMemoryStore(tmp_path / "init_iso.db")
    store.initialize()
    planner = AdventurePlanner()

    from aria.shared.ports import DraftModelOutput
    from aria.shared.schemas import PlayerMessageRequest

    # Player mutes Aria in Save A via natural Chinese command.
    req_mute = PlayerMessageRequest(
        request_id="req-mute",
        session_id="sess-shared",
        save_id="save-A",
        player_uuid="player-1",
        message="先别主动说话",
        snapshot=_make_snapshot(save_id="save-A", session_id="sess-shared"),
    )
    ctx_mute = planner.prepare_turn(req_mute, store)
    assert ctx_mute.silent_mode is True
    planner.validate_and_commit_turn(
        req_mute, ctx_mute, DraftModelOutput(dialogue="好，我先保持安静。"), [], store, runtime_mode="fake"
    )

    ev_a = _make_event(
        event_id="evt-a-death",
        dedup_key="death:a1",
        save_id="save-A",
        session_id="sess-shared",
        event_type=EventType.DEATH,
        summary="Player died in Save A",
        importance=EventImportance.HIGH,
    )
    ev_b = _make_event(
        event_id="evt-b-death",
        dedup_key="death:b1",
        save_id="save-B",
        session_id="sess-shared",
        event_type=EventType.DEATH,
        summary="Player died in Save B",
        importance=EventImportance.HIGH,
    )

    # Save A is muted, but Save B (same player & session) is NOT muted and triggers independently.
    d_a = planner.evaluate_initiative(
        [ev_a],
        _make_snapshot(save_id="save-A", session_id="sess-shared"),
        store,
        initiative_enabled=True,
        cooldown_s=60,
        max_calls_per_session=2,
    )
    d_b = planner.evaluate_initiative(
        [ev_b],
        _make_snapshot(save_id="save-B", session_id="sess-shared"),
        store,
        initiative_enabled=True,
        cooldown_s=60,
        max_calls_per_session=2,
    )
    assert d_a.should_speak is False
    assert d_a.reason == "silent_mode_active"
    assert d_b.should_speak is True
    store.close()
