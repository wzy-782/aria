"""Lead-owned Stage 0 contract schema & fixture validation tests."""

from __future__ import annotations

import json
from pathlib import Path

import pytest
from pydantic import ValidationError

from aria.shared.config import AriaConfig, is_loopback_host, redact_secrets
from aria.shared.schemas import (
    SCHEMA_VERSION,
    AllowedActionType,
    CancellationRequest,
    CancellationResponse,
    CompanionReplyResponse,
    EventAckResponse,
    EventBatchRequest,
    PlayerMessageRequest,
    detect_direct_local_command,
    has_explicit_movement_intent,
)

ROOT = Path(__file__).resolve().parents[2]
FIXTURES = ROOT / "contracts" / "fixtures"


def test_chinese_dialogue_roundtrip_fixture() -> None:
    data = json.loads((FIXTURES / "chinese_dialogue_roundtrip.json").read_text(encoding="utf-8"))
    req = PlayerMessageRequest.model_validate(data["request"])
    resp = CompanionReplyResponse.model_validate(data["response"])
    assert req.schema_version == SCHEMA_VERSION
    assert req.message == "我们接下来干嘛？"
    assert resp.request_id == req.request_id
    assert resp.action.type == AllowedActionType.NONE
    assert all(g.target_status.value == "proposed" for g in resp.proposed_goal_changes)


def test_stale_session_fixture_parses_and_differs_from_active() -> None:
    data = json.loads((FIXTURES / "stale_session.json").read_text(encoding="utf-8"))
    late = CompanionReplyResponse.model_validate(data["late_reply"])
    active = data["active_client_context"]
    assert late.session_id != active["session_id"]
    assert late.save_id != active["save_id"]


def test_invalid_action_fixture_rejected() -> None:
    data = json.loads((FIXTURES / "invalid_action.json").read_text(encoding="utf-8"))
    bad_cmd = data["cases"][0]["raw_reply_payload"]
    with pytest.raises(ValidationError):
        CompanionReplyResponse.model_validate(bad_cmd)

    disc = data["cases"][1]
    assert not has_explicit_movement_intent(disc["player_message"], AllowedActionType.FOLLOW)
    assert has_explicit_movement_intent("跟我来", AllowedActionType.FOLLOW)
    assert has_explicit_movement_intent("在这里等我", AllowedActionType.STAY)
    assert detect_direct_local_command("要不要跟我来？") is None


def test_event_batch_and_cancellation_fixtures() -> None:
    ev_data = json.loads((FIXTURES / "event_batch_and_ack.json").read_text(encoding="utf-8"))
    batch = EventBatchRequest.model_validate(ev_data["request"])
    ack = EventAckResponse.model_validate(ev_data["expected_response"])
    assert len(batch.events) == 3
    assert ack.proactive_reply is None

    c_data = json.loads((FIXTURES / "cancellation.json").read_text(encoding="utf-8"))
    creq = CancellationRequest.model_validate(c_data["request"])
    cresp = CancellationResponse.model_validate(c_data["response"])
    assert creq.request_id == cresp.request_id and cresp.cancelled is True


def test_loopback_and_secret_redaction(tmp_path: Path) -> None:
    assert is_loopback_host("127.0.0.1")
    assert is_loopback_host("::1")
    assert is_loopback_host("localhost")
    assert not is_loopback_host("0.0.0.0")
    assert not is_loopback_host("192.168.1.5")

    cfg = AriaConfig(host="0.0.0.0", runtime_dir=tmp_path)
    with pytest.raises(ValueError):
        cfg.validate()

    leaked = "Authorization: Bearer sk-secret1234567890 X-Aria-Token: my-local-token-xyz"
    cleaned = redact_secrets(leaked, ["my-local-token-xyz"])
    assert "sk-secret1234567890" not in cleaned
    assert "my-local-token-xyz" not in cleaned
