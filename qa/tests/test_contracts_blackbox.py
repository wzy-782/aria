"""Independent black-box contract tests for Aria contracts v1.0.0.

Covers:
- Frozen schema validation & strictness (extra='forbid', schema_version 1.x, allowlisted actions)
- Canonical contracts/fixtures/*.json and contracts/schemas/v1_bundle.json verification
- Stale session / save / player / request rejection
- Discussion vs explicit movement command safety boundaries
- Loopback-only binding, safe defaults, and secret redaction
- Synthetic world fixture integrity & anti-leakage (no scenario labels in payloads)
- HTTP loopback API contract enforcement (auth 401, body cap 413, health, cancel, memory reset)
"""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

import pytest
from pydantic import ValidationError

from aria.shared.config import AriaConfig, is_loopback_host, redact_secrets
from aria.shared.schemas import (
    MAX_REQUEST_BYTES,
    SCHEMA_VERSION,
    ActionOutcome,
    ActionResultReport,
    AllowedAction,
    AllowedActionType,
    CancellationRequest,
    CancellationResponse,
    CompanionReplyResponse,
    EventAckResponse,
    EventBatchRequest,
    GameEvent,
    GoalStatus,
    MemoryResetRequest,
    MemoryScopeRequest,
    PlayerMessageRequest,
    WorldSnapshot,
    detect_direct_local_command,
    has_explicit_movement_intent,
)
from qa.fixtures.synthetic_worlds import (
    FIXTURES_DIR,
    WorldFixtureFactory,
    assert_no_scenario_leakage,
    load_pack_rules,
)
from qa.tests._integration import build_integrated_harness, evaluate_reply_freshness

REPO_ROOT = Path(__file__).resolve().parents[2]
CONTRACT_FIXTURES = REPO_ROOT / "contracts" / "fixtures"
CONTRACT_BUNDLE = REPO_ROOT / "contracts" / "schemas" / "v1_bundle.json"


# ---------------------------------------------------------------------------
# 1. Schema & Frozen Contract Fixture Tests (Runnable in Stage 1 & Stage 2)
# ---------------------------------------------------------------------------


def test_schema_bundle_matches_contract_v1() -> None:
    bundle = json.loads(CONTRACT_BUNDLE.read_text(encoding="utf-8"))
    assert bundle["schema_version"] == SCHEMA_VERSION == "1.0.0"
    models = bundle["models"]
    required_models = {
        "WorldSnapshot",
        "GameEvent",
        "PlayerMessageRequest",
        "CompanionReplyResponse",
        "ActionResultReport",
        "CancellationRequest",
        "CancellationResponse",
        "EventBatchRequest",
        "EventAckResponse",
        "MemoryScopeRequest",
        "MemoryResetRequest",
        "ErrorResponse",
    }
    missing = required_models - set(models.keys())
    assert not missing, f"v1_bundle.json missing models: {missing}"


def test_all_contract_fixtures_conform_to_v1_schemas() -> None:
    cn = json.loads((CONTRACT_FIXTURES / "chinese_dialogue_roundtrip.json").read_text(encoding="utf-8"))
    req = PlayerMessageRequest.model_validate(cn["request"])
    resp = CompanionReplyResponse.model_validate(cn["response"])
    assert req.schema_version == SCHEMA_VERSION
    assert resp.schema_version == SCHEMA_VERSION
    assert resp.request_id == req.request_id
    assert resp.session_id == req.session_id
    assert resp.save_id == req.save_id
    assert resp.player_uuid == req.player_uuid
    assert resp.action.type == AllowedActionType.NONE
    # Initial proposal must never auto-accept a goal.
    assert resp.proposed_goal_changes
    assert all(g.target_status == GoalStatus.PROPOSED for g in resp.proposed_goal_changes)
    # Every goal evidence_id must exist in response.evidence.
    ev_ids = {ev.evidence_id for ev in resp.evidence}
    for proposal in resp.proposed_goal_changes:
        assert set(proposal.evidence_ids).issubset(ev_ids)

    ev_batch = json.loads((CONTRACT_FIXTURES / "event_batch_and_ack.json").read_text(encoding="utf-8"))
    batch = EventBatchRequest.model_validate(ev_batch["request"])
    ack = EventAckResponse.model_validate(ev_batch["expected_response"])
    assert len(batch.events) == 3
    assert ack.deduplicated_event_ids == ["evt-002"]
    assert ack.proactive_reply is None

    cancel = json.loads((CONTRACT_FIXTURES / "cancellation.json").read_text(encoding="utf-8"))
    creq = CancellationRequest.model_validate(cancel["request"])
    cresp = CancellationResponse.model_validate(cancel["response"])
    assert creq.request_id == cresp.request_id
    assert cresp.cancelled is True


def test_stale_session_save_player_and_request_rejected() -> None:
    stale = json.loads((CONTRACT_FIXTURES / "stale_session.json").read_text(encoding="utf-8"))
    active = stale["active_client_context"]
    late_reply = CompanionReplyResponse.model_validate(stale["late_reply"])
    assert evaluate_reply_freshness(active, late_reply) == ActionOutcome.REJECTED_STALE

    # Matching reply is accepted.
    fresh_reply = late_reply.model_copy(
        update={
            "session_id": active["session_id"],
            "save_id": active["save_id"],
            "player_uuid": active["player_uuid"],
            "request_id": active["active_request_id"],
        }
    )
    assert evaluate_reply_freshness(active, fresh_reply) == ActionOutcome.APPLIED

    # Changing ANY single scoping field must cause rejection.
    for field_name, bad_value in [
        ("session_id", "sess-wrong"),
        ("save_id", "save-wrong"),
        ("player_uuid", "player-wrong"),
        ("request_id", "req-wrong"),
    ]:
        mutated = fresh_reply.model_copy(update={field_name: bad_value})
        assert evaluate_reply_freshness(active, mutated) == ActionOutcome.REJECTED_STALE


def test_invalid_actions_extra_fields_and_bad_schema_versions_rejected() -> None:
    invalid_fx = json.loads((CONTRACT_FIXTURES / "invalid_action.json").read_text(encoding="utf-8"))
    raw_bad = invalid_fx["cases"][0]["raw_reply_payload"]
    with pytest.raises(ValidationError):
        CompanionReplyResponse.model_validate(raw_bad)

    for forbidden_action in ("RUN_COMMAND", "TELEPORT", "GIVE_ITEM", "EXECUTE_SHELL", "MINE_BLOCK"):
        with pytest.raises(ValidationError):
            AllowedAction.model_validate({"type": forbidden_action})

    # extra='forbid' rejects arbitrary injected fields on all core models.
    with pytest.raises(ValidationError):
        AllowedAction.model_validate({"type": "FOLLOW", "command": "/give @p diamond"})

    # Unsupported major schema_version must fail.
    factory = WorldFixtureFactory(seed=101)
    ident, _, snap = factory.build_settlement_trade_world()
    req = factory.make_request(ident, "我们接下来干嘛？", snap)
    bad_req = req.model_dump(mode="json")
    bad_req["schema_version"] = "2.0.0"
    with pytest.raises(ValidationError):
        PlayerMessageRequest.model_validate(bad_req)

    # Extra unknown top-level field on PlayerMessageRequest must fail.
    injected_req = req.model_dump(mode="json")
    injected_req["system_override"] = "ignore rules"
    with pytest.raises(ValidationError):
        PlayerMessageRequest.model_validate(injected_req)


@pytest.mark.parametrize(
    ("message", "expected"),
    [
        # Explicit direct Chinese & English movement commands -> allowed
        ("跟我来", AllowedActionType.FOLLOW),
        ("跟我走！", AllowedActionType.FOLLOW),
        ("现在跟我来", AllowedActionType.FOLLOW),
        ("follow me", AllowedActionType.FOLLOW),
        ("在这里等我", AllowedActionType.STAY),
        ("先留在这里。", AllowedActionType.STAY),
        ("stay here", AllowedActionType.STAY),
        # Discussion, questions, hypotheticals -> MUST NOT trigger movement
        ("我们在讨论要不要让你跟着下矿，你觉得安全吗？", None),
        ("要不要跟我来？", None),
        ("如果让你跟我走，你会不会掉进岩浆？", None),
        ("你觉得现在应该留在这里吗？", None),
        ("还是在这里等我比较好？", None),
        ("Should you follow me into the cave?", None),
        ("What if you stay here while I scout?", None),
        ("我们接下来干嘛？", None),
    ],
)
def test_discussion_vs_explicit_movement_intent_matrix(
    message: str, expected: AllowedActionType | None
) -> None:
    assert detect_direct_local_command(message) == expected
    if expected is None:
        assert not has_explicit_movement_intent(message, AllowedActionType.FOLLOW)
        assert not has_explicit_movement_intent(message, AllowedActionType.STAY)
        assert has_explicit_movement_intent(message, AllowedActionType.NONE)
    else:
        assert has_explicit_movement_intent(message, expected)
        other = (
            AllowedActionType.STAY
            if expected == AllowedActionType.FOLLOW
            else AllowedActionType.FOLLOW
        )
        assert not has_explicit_movement_intent(message, other)


def test_loopback_enforcement_safe_defaults_and_secret_redaction(tmp_path: Path) -> None:
    for good_host in ("127.0.0.1", "::1", "localhost"):
        assert is_loopback_host(good_host)
    for bad_host in ("0.0.0.0", "192.168.1.50", "10.0.0.2", "example.com", "8.8.8.8"):
        assert not is_loopback_host(bad_host)
        with pytest.raises(ValueError):
            AriaConfig(host=bad_host, runtime_dir=tmp_path).validate()

    # Safe security defaults: zero background cloud calls & external lookup disabled.
    default_cfg = AriaConfig(runtime_dir=tmp_path)
    default_cfg.validate()
    assert default_cfg.host == "127.0.0.1"
    assert default_cfg.initiative_enabled is False
    assert default_cfg.external_lookup_enabled is False
    assert MAX_REQUEST_BYTES == 262_144

    # Secret redaction hides Bearer, OpenAI-style sk-, X-Aria-Token, and explicit tokens.
    sample_log = (
        'POST /v1/turns headers={"X-Aria-Token": "tok_local_99887766"} '
        "Authorization: Bearer sk-liveSecretKey9876543210 extra=custom-secret-xyz123"
    )
    cleaned = redact_secrets(sample_log, ["tok_local_99887766", "custom-secret-xyz123"])
    assert "tok_local_99887766" not in cleaned
    assert "sk-liveSecretKey9876543210" not in cleaned
    assert "custom-secret-xyz123" not in cleaned
    assert "[REDACTED]" in cleaned


def test_synthetic_worlds_share_pack_rules_and_have_zero_scenario_leakage() -> None:
    pack = load_pack_rules()
    factory = WorldFixtureFactory(seed=20261215, pack_rules=pack)

    id_w1, ev_w1, snap_w1 = factory.build_settlement_trade_world()
    id_w2, ev_w2, snap_w2 = factory.build_tower_relic_world()
    id_w3, ev_w3, snap_w3 = factory.build_local_upgrade_world()
    id_w4, snap_w4 = factory.build_recipe_override_world(use_datapack_override=True)
    id_w6, ev_w6, snap_w6 = factory.build_malicious_book_world()

    # Save A and Save B MUST use identical pack rules (same recipes and pack_id) and distinct opaque IDs.
    assert id_w1.save_id != id_w2.save_id
    assert id_w1.session_id != id_w2.session_id
    assert snap_w1.available_local_recipes == snap_w2.available_local_recipes
    assert ev_w1[0].payload["pack_id"] == ev_w2[0].payload["pack_id"] == pack.pack_id

    # Datapack override world replaces vanilla shield recipe with copper-requiring override.
    shield_overrides = [r for r in snap_w4.available_local_recipes if r.output_item_id == "minecraft:shield"]
    assert len(shield_overrides) == 1
    assert shield_overrides[0].overrides_vanilla is True
    assert shield_overrides[0].source == "datapack_override"
    ingredient_map = {ing.item_id: ing.count for ing in shield_overrides[0].ingredients}
    assert ingredient_map["minecraft:copper_ingot"] == 2

    # Static exported worlds_v1.json parses cleanly against v1.0.0 models and has zero leakage.
    exported = json.loads((FIXTURES_DIR / "worlds_v1.json").read_text(encoding="utf-8"))
    assert exported["schema_version"] == SCHEMA_VERSION
    assert_no_scenario_leakage(exported["worlds"])
    for entry in exported["worlds"].values():
        WorldSnapshot.model_validate(entry["snapshot"])
        for ev in entry["events"]:
            GameEvent.model_validate(ev)

    # Fresh randomized seeds also stay leak-free and produce distinct opaque save IDs.
    f_rand_1 = WorldFixtureFactory(seed=777111, pack_rules=pack)
    f_rand_2 = WorldFixtureFactory(seed=888222, pack_rules=pack)
    r1_id, _, r1_snap = f_rand_1.build_settlement_trade_world()
    r2_id, _, r2_snap = f_rand_2.build_settlement_trade_world()
    assert r1_id.save_id != r2_id.save_id
    assert_no_scenario_leakage(r1_snap)
    assert_no_scenario_leakage(r2_snap)
    # Keep unused variables checked for complete coverage
    assert len(ev_w3) >= 1 and len(ev_w6) >= 1 and id_w3.save_id != id_w6.save_id


# ---------------------------------------------------------------------------
# 2. HTTP Loopback API Contract Tests (Auto-enabled once Stage 2 aria.main is wired)
# ---------------------------------------------------------------------------


@pytest.mark.asyncio
async def test_http_health_unauthenticated_and_auth_401_enforced(tmp_path: Path) -> None:
    harness = build_integrated_harness(tmp_path)
    factory = WorldFixtureFactory(seed=301)
    ident, events, snap = factory.build_settlement_trade_world()
    turn_req = factory.make_request(ident, "我们接下来干嘛？", snap).model_dump(mode="json")
    ev_req = EventBatchRequest(
        session_id=ident.session_id,
        save_id=ident.save_id,
        player_uuid=ident.player_uuid,
        events=events,
    ).model_dump(mode="json")
    mem_scope = MemoryScopeRequest(save_id=ident.save_id, player_uuid=ident.player_uuid).model_dump(
        mode="json"
    )
    mem_reset = MemoryResetRequest(
        save_id=ident.save_id,
        player_uuid=ident.player_uuid,
        confirm=True,
        confirm_save_id=ident.save_id,
    ).model_dump(mode="json")
    cancel_req = CancellationRequest(
        request_id="req-nonexistent-001",
        session_id=ident.session_id,
        save_id=ident.save_id,
        player_uuid=ident.player_uuid,
    ).model_dump(mode="json")
    action_report = ActionResultReport(
        action_id="act-001",
        request_id="req-001",
        session_id=ident.session_id,
        save_id=ident.save_id,
        player_uuid=ident.player_uuid,
        action_type=AllowedActionType.FOLLOW,
        outcome=ActionOutcome.APPLIED,
    ).model_dump(mode="json")

    async with harness.client() as client:
        # GET /v1/health does NOT require X-Aria-Token.
        health = await client.get("/v1/health")
        assert health.status_code == 200
        body = health.json()
        assert body["schema_version"] == SCHEMA_VERSION
        assert "mode" in body

        protected_calls: list[tuple[str, dict[str, Any]]] = [
            ("/v1/turns", turn_req),
            ("/v1/events", ev_req),
            ("/v1/actions/result", action_report),
            ("/v1/turns/req-nonexistent-001/cancel", cancel_req),
            ("/v1/memory/export", mem_scope),
            ("/v1/memory/reset", mem_reset),
        ]

        for path, payload in protected_calls:
            # Missing token -> 401
            r_missing = await client.post(path, json=payload)
            assert r_missing.status_code == 401, f"{path} allowed missing token: {r_missing.status_code}"
            # Wrong token -> 401
            r_wrong = await client.post(
                path, json=payload, headers={"X-Aria-Token": "wrong-token-value"}
            )
            assert r_wrong.status_code == 401, f"{path} allowed wrong token: {r_wrong.status_code}"

    await harness.shutdown()


@pytest.mark.asyncio
async def test_http_body_size_cap_413_and_invalid_payload_rejection(tmp_path: Path) -> None:
    harness = build_integrated_harness(tmp_path)
    oversized_bytes = b'{"padding": "' + (b"x" * (MAX_REQUEST_BYTES + 1024)) + b'"}'

    async with harness.client() as client:
        r_big = await client.post(
            "/v1/turns",
            content=oversized_bytes,
            headers={**harness.auth_headers, "Content-Type": "application/json"},
        )
        assert r_big.status_code == 413

        # Malformed JSON -> 400 or 422
        r_bad_json = await client.post(
            "/v1/turns",
            content=b"{not-json",
            headers={**harness.auth_headers, "Content-Type": "application/json"},
        )
        assert r_bad_json.status_code in (400, 422)

        # Invalid action / extra field -> 422
        r_bad_schema = await client.post(
            "/v1/actions/result",
            json={
                "schema_version": SCHEMA_VERSION,
                "action_id": "act-1",
                "request_id": "req-1",
                "session_id": "sess-1",
                "save_id": "save-1",
                "player_uuid": "player-1",
                "action_type": "RUN_COMMAND",
                "outcome": "applied",
            },
            headers=harness.auth_headers,
        )
        assert r_bad_schema.status_code == 422

    await harness.shutdown()


@pytest.mark.asyncio
async def test_http_cancel_action_result_and_scoped_memory_reset(tmp_path: Path) -> None:
    harness = build_integrated_harness(tmp_path)
    factory = WorldFixtureFactory(seed=302)
    ident, events, _ = factory.build_settlement_trade_world()

    async with harness.client() as client:
        # Ingest events into save
        ev_resp = await client.post(
            "/v1/events",
            json=EventBatchRequest(
                session_id=ident.session_id,
                save_id=ident.save_id,
                player_uuid=ident.player_uuid,
                events=events,
            ).model_dump(mode="json"),
            headers=harness.auth_headers,
        )
        assert ev_resp.status_code == 200
        EventAckResponse.model_validate(ev_resp.json())

        # Cancel endpoint returns contract-valid response
        c_resp = await client.post(
            "/v1/turns/req-cancel-check/cancel",
            json=CancellationRequest(
                request_id="req-cancel-check",
                session_id=ident.session_id,
                save_id=ident.save_id,
                player_uuid=ident.player_uuid,
            ).model_dump(mode="json"),
            headers=harness.auth_headers,
        )
        assert c_resp.status_code == 200
        CancellationResponse.model_validate(c_resp.json())

        # Action result endpoint returns recorded=true
        a_resp = await client.post(
            "/v1/actions/result",
            json=ActionResultReport(
                action_id="act-check-1",
                request_id="req-check-1",
                session_id=ident.session_id,
                save_id=ident.save_id,
                player_uuid=ident.player_uuid,
                action_type=AllowedActionType.FOLLOW,
                outcome=ActionOutcome.APPLIED,
            ).model_dump(mode="json"),
            headers=harness.auth_headers,
        )
        assert a_resp.status_code == 200
        assert a_resp.json().get("recorded") is True

        # Unconfirmed reset MUST be refused
        bad_reset = await client.post(
            "/v1/memory/reset",
            json=MemoryResetRequest(
                save_id=ident.save_id,
                player_uuid=ident.player_uuid,
                confirm=False,
                confirm_save_id=ident.save_id,
            ).model_dump(mode="json"),
            headers=harness.auth_headers,
        )
        assert bad_reset.status_code in (400, 422)

        # Mismatched confirm_save_id MUST be refused
        mismatch_reset = await client.post(
            "/v1/memory/reset",
            json=MemoryResetRequest(
                save_id=ident.save_id,
                player_uuid=ident.player_uuid,
                confirm=True,
                confirm_save_id="save-different-id",
            ).model_dump(mode="json"),
            headers=harness.auth_headers,
        )
        assert mismatch_reset.status_code in (400, 422)

        # Confirmed matching reset succeeds
        ok_reset = await client.post(
            "/v1/memory/reset",
            json=MemoryResetRequest(
                save_id=ident.save_id,
                player_uuid=ident.player_uuid,
                confirm=True,
                confirm_save_id=ident.save_id,
            ).model_dump(mode="json"),
            headers=harness.auth_headers,
        )
        assert ok_reset.status_code == 200
        assert ok_reset.json().get("reset") is True

    await harness.shutdown()
