"""HTTP / ASGI security, lifecycle, and contract v1.0.0 endpoint tests."""

from __future__ import annotations

import asyncio
import json
import logging
from pathlib import Path
from typing import AsyncIterator

import httpx
import pytest

from aria.providers import DeterministicFakeProvider, OpenAICompatibleProvider
from aria.runtime.app import create_app
from aria.shared.config import AriaConfig
from aria.shared.schemas import (
    MAX_REQUEST_BYTES,
    SCHEMA_VERSION,
    ActionOutcome,
    AllowedActionType,
    CompanionReplyResponse,
    EventAckResponse,
    ReplyStatus,
)
from backend.tests.runtime.doubles import (
    InMemoryStoreDouble,
    StubPlannerDouble,
    StubToolRegistryDouble,
    load_fixture,
    make_sample_request,
)


def _cfg(
    tmp_path: Path,
    *,
    host: str = "127.0.0.1",
    mode: str = "fake",
    auth_token: str = "aria-local-secret-token-abcdef123456",
) -> AriaConfig:
    return AriaConfig(
        host=host,
        port=8765,
        runtime_dir=tmp_path,
        db_path=tmp_path / "mem.db",
        secret_path=tmp_path / "secret.token",
        character_dir=tmp_path / "character",
        skills_dir=tmp_path / "skills",
        mode=mode,
        provider_base_url="https://mock.aria.local/v1",
        provider_model="mock-gpt",
        provider_api_key_env="ARIA_TEST_HTTP_KEY",
        provider_timeout_s=5.0,
        auth_token=auth_token,
    )


def test_create_app_refuses_non_loopback_host(tmp_path: Path) -> None:
    cfg = _cfg(tmp_path, host="0.0.0.0")
    with pytest.raises(ValueError, match="non-loopback"):
        create_app(
            cfg,
            DeterministicFakeProvider(),
            StubPlannerDouble(),
            InMemoryStoreDouble(),
            StubToolRegistryDouble(),
        )


async def test_lifespan_startup_shutdown_and_health_without_auth(tmp_path: Path) -> None:
    cfg = _cfg(tmp_path, mode="fake")
    memory = InMemoryStoreDouble()
    tools = StubToolRegistryDouble()
    app = create_app(cfg, DeterministicFakeProvider(), StubPlannerDouble(), memory, tools)

    assert memory.initialized is False
    assert tools.started is False
    async with app.router.lifespan_context(app):
        assert memory.initialized is True
        assert tools.started is True
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://127.0.0.1:8765") as client:
            resp = await client.get("/v1/health")
            assert resp.status_code == 200
            body = resp.json()
            assert body["status"] == "ok"
            assert body["schema_version"] == SCHEMA_VERSION
            assert body["mode"] == "fake"
            assert body["provider_name"] == "deterministic_fake"
            assert "mcp_status" in body

    assert tools.shutdown_called is True
    assert memory.closed is True


async def test_auth_rejection_401_on_all_protected_v1_routes(tmp_path: Path) -> None:
    cfg = _cfg(tmp_path, mode="fake")
    app = create_app(
        cfg,
        DeterministicFakeProvider(),
        StubPlannerDouble(),
        InMemoryStoreDouble(),
        StubToolRegistryDouble(),
    )

    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://127.0.0.1:8765") as client:
        # GET /v1/health does not require auth
        r_health = await client.get("/v1/health")
        assert r_health.status_code == 200

        protected = [
            ("POST", "/v1/turns"),
            ("POST", "/v1/turns/req-1/cancel"),
            ("POST", "/v1/events"),
            ("POST", "/v1/actions/result"),
            ("POST", "/v1/memory/export"),
            ("POST", "/v1/memory/reset"),
        ]
        for method, path in protected:
            r_missing = await client.request(method, path, json={})
            assert r_missing.status_code == 401, f"{method} {path} must reject missing token"
            assert r_missing.json()["error_code"] == "unauthorized"

            r_wrong = await client.request(
                method, path, headers={"X-Aria-Token": "wrong-token"}, json={}
            )
            assert r_wrong.status_code == 401, f"{method} {path} must reject wrong token"


async def test_oversized_payload_413_content_length_and_chunked(tmp_path: Path) -> None:
    cfg = _cfg(tmp_path, mode="fake")
    app = create_app(
        cfg,
        DeterministicFakeProvider(),
        StubPlannerDouble(),
        InMemoryStoreDouble(),
        StubToolRegistryDouble(),
    )
    headers = {"X-Aria-Token": cfg.auth_token, "Content-Type": "application/json"}

    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://127.0.0.1:8765") as client:
        # 1. Fixed oversized payload (with Content-Length)
        oversized = b"{" + (b"a" * (MAX_REQUEST_BYTES + 100)) + b"}"
        r_cl = await client.post("/v1/turns", headers=headers, content=oversized)
        assert r_cl.status_code == 413
        assert r_cl.json()["error_code"] == "payload_too_large"

        # 2. Streamed/chunked oversized payload without Content-Length header
        async def chunk_gen() -> AsyncIterator[bytes]:
            chunk = b"x" * 65_536
            for _ in range(5):  # 327,680 bytes > 262,144
                yield chunk

        r_stream = await client.post("/v1/turns", headers=headers, content=chunk_gen())
        assert r_stream.status_code == 413
        assert r_stream.json()["error_code"] == "payload_too_large"


async def test_all_v1_endpoints_roundtrip_and_memory_reset_confirmation(tmp_path: Path) -> None:
    cfg = _cfg(tmp_path, mode="fake")
    memory = InMemoryStoreDouble()
    planner = StubPlannerDouble(recommended_tools=["lookup_recipe"])
    tools = StubToolRegistryDouble()
    app = create_app(cfg, DeterministicFakeProvider(), planner, memory, tools)
    headers = {"X-Aria-Token": cfg.auth_token}

    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://127.0.0.1:8765") as client:
        # 1. POST /v1/turns using contract Chinese fixture
        turn_fixture = load_fixture("chinese_dialogue_roundtrip.json")["request"]
        r_turn = await client.post("/v1/turns", headers=headers, json=turn_fixture)
        assert r_turn.status_code == 200
        reply = CompanionReplyResponse.model_validate(r_turn.json())
        assert reply.status == ReplyStatus.OK
        assert reply.mode.value == "fake"
        assert reply.request_id == turn_fixture["request_id"]
        assert reply.action.type == AllowedActionType.NONE
        assert reply.usage is not None and reply.usage.tool_calls == 1

        # 2. POST /v1/events using contract event batch fixture
        ev_fixture = load_fixture("event_batch_and_ack.json")["request"]
        r_ev = await client.post("/v1/events", headers=headers, json=ev_fixture)
        assert r_ev.status_code == 200
        ack = EventAckResponse.model_validate(r_ev.json())
        assert ack.accepted_event_ids == ["evt-001", "evt-003"]
        assert ack.deduplicated_event_ids == ["evt-002"]
        assert ack.proactive_reply is None

        # 3. POST /v1/actions/result
        r_act = await client.post(
            "/v1/actions/result",
            headers=headers,
            json={
                "schema_version": SCHEMA_VERSION,
                "action_id": "act-http-001",
                "request_id": turn_fixture["request_id"],
                "session_id": turn_fixture["session_id"],
                "save_id": turn_fixture["save_id"],
                "player_uuid": turn_fixture["player_uuid"],
                "action_type": AllowedActionType.NONE.value,
                "outcome": ActionOutcome.APPLIED.value,
                "detail": "ok",
            },
        )
        assert r_act.status_code == 200
        assert r_act.json() == {"recorded": True}

        # 4. POST /v1/memory/export
        r_exp = await client.post(
            "/v1/memory/export",
            headers=headers,
            json={
                "schema_version": SCHEMA_VERSION,
                "save_id": turn_fixture["save_id"],
                "player_uuid": turn_fixture["player_uuid"],
            },
        )
        assert r_exp.status_code == 200
        exported = r_exp.json()
        assert exported["save_id"] == turn_fixture["save_id"]
        assert len(exported["events"]) >= 2

        # 5. POST /v1/memory/reset rejects unconfirmed or mismatched save_id
        r_reset_bad1 = await client.post(
            "/v1/memory/reset",
            headers=headers,
            json={
                "schema_version": SCHEMA_VERSION,
                "save_id": turn_fixture["save_id"],
                "player_uuid": turn_fixture["player_uuid"],
                "confirm": False,
                "confirm_save_id": turn_fixture["save_id"],
            },
        )
        assert r_reset_bad1.status_code == 400

        r_reset_bad2 = await client.post(
            "/v1/memory/reset",
            headers=headers,
            json={
                "schema_version": SCHEMA_VERSION,
                "save_id": turn_fixture["save_id"],
                "player_uuid": turn_fixture["player_uuid"],
                "confirm": True,
                "confirm_save_id": "wrong-save-id",
            },
        )
        assert r_reset_bad2.status_code == 400

        # Confirmed reset succeeds
        r_reset_ok = await client.post(
            "/v1/memory/reset",
            headers=headers,
            json={
                "schema_version": SCHEMA_VERSION,
                "save_id": turn_fixture["save_id"],
                "player_uuid": turn_fixture["player_uuid"],
                "confirm": True,
                "confirm_save_id": turn_fixture["save_id"],
            },
        )
        assert r_reset_ok.status_code == 200
        reset_body = r_reset_ok.json()
        assert reset_body["reset"] is True
        assert reset_body["deleted_counts"]["events"] >= 2


async def test_http_in_flight_cancel_and_redacted_logs(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture
) -> None:
    secret_key = "sk-http-secret-do-not-log-123456"
    local_token = "aria-http-local-token-do-not-log-999"
    monkeypatch.setenv("ARIA_TEST_HTTP_KEY", secret_key)
    cfg = _cfg(tmp_path, mode="live", auth_token=local_token)

    started = asyncio.Event()

    async def slow_handler(_request: httpx.Request) -> httpx.Response:
        started.set()
        await asyncio.sleep(3.0)
        return httpx.Response(200, json={"choices": [{"message": {"content": '{"dialogue":"late"}'}}]})

    provider = OpenAICompatibleProvider(cfg, transport=httpx.MockTransport(slow_handler))
    app = create_app(cfg, provider, StubPlannerDouble(), InMemoryStoreDouble(), StubToolRegistryDouble())
    headers = {"X-Aria-Token": local_token}

    req = make_sample_request(request_id="req-http-cancel-1")
    transport = httpx.ASGITransport(app=app)
    with caplog.at_level(logging.INFO, logger="aria"):
        async with httpx.AsyncClient(transport=transport, base_url="http://127.0.0.1:8765") as client:
            # Trigger an unauthorized warning too and confirm token is not logged
            await client.post("/v1/turns", headers={"X-Aria-Token": "bad-attempt"}, json={})

            turn_task = asyncio.create_task(
                client.post("/v1/turns", headers=headers, json=req.model_dump())
            )
            await asyncio.wait_for(started.wait(), timeout=2.0)

            # Mismatched path vs body request_id -> 400
            r_mismatch = await client.post(
                "/v1/turns/other-id/cancel",
                headers=headers,
                json={
                    "schema_version": SCHEMA_VERSION,
                    "request_id": req.request_id,
                    "session_id": req.session_id,
                    "save_id": req.save_id,
                    "player_uuid": req.player_uuid,
                    "reason": "mismatch",
                },
            )
            assert r_mismatch.status_code == 400

            # Valid cancel -> cancelled: true
            r_cancel = await client.post(
                f"/v1/turns/{req.request_id}/cancel",
                headers=headers,
                json={
                    "schema_version": SCHEMA_VERSION,
                    "request_id": req.request_id,
                    "session_id": req.session_id,
                    "save_id": req.save_id,
                    "player_uuid": req.player_uuid,
                    "reason": "player_pressed_cancel",
                },
            )
            assert r_cancel.status_code == 200
            assert r_cancel.json()["cancelled"] is True

            r_turn = await asyncio.wait_for(turn_task, timeout=2.0)
            assert r_turn.status_code == 200
            assert r_turn.json()["status"] == "cancelled"

    await provider.aclose()
    assert secret_key not in caplog.text
    assert local_token not in caplog.text


async def test_http_live_missing_key_and_event_scope_mismatch(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.delenv("ARIA_TEST_HTTP_KEY", raising=False)
    cfg = _cfg(tmp_path, mode="live")
    provider = OpenAICompatibleProvider(cfg)
    app = create_app(cfg, provider, StubPlannerDouble(), InMemoryStoreDouble(), StubToolRegistryDouble())
    headers = {"X-Aria-Token": cfg.auth_token}

    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://127.0.0.1:8765") as client:
        # 1. Missing API key in live mode returns explicit status="error", error_code="missing_api_key"
        req = make_sample_request()
        r_missing_key = await client.post("/v1/turns", headers=headers, json=req.model_dump())
        assert r_missing_key.status_code == 200
        body = r_missing_key.json()
        assert body["status"] == "error"
        assert body["mode"] == "live"
        assert body["error_code"] == "missing_api_key"
        assert body["action"]["type"] == "NONE"

        # 2. Mismatched event save_id in batch rejected with HTTP 400
        ev_fixture = load_fixture("event_batch_and_ack.json")["request"]
        ev_fixture["events"][0]["save_id"] = "save-foreign-999"
        r_bad_ev = await client.post("/v1/events", headers=headers, json=ev_fixture)
        assert r_bad_ev.status_code == 400
        assert r_bad_ev.json()["error_code"] == "invalid_event_batch"
    await provider.aclose()
