"""Tests for StdioMcpClient lifecycle, JSON-RPC 2.0 round-trip, timeouts, malformed payloads, and cleanup."""

from __future__ import annotations

import os
import sys
import textwrap

import pytest

from aria.tools.mcp_client import StdioMcpClient, validate_arguments_against_schema
from aria.tools.probe import simulated_server_env


def _pid_alive(pid: int) -> bool:
    try:
        os.kill(pid, 0)
        return True
    except ProcessLookupError:
        return False
    except PermissionError:
        return True


async def test_missing_binary_degrades_cleanly() -> None:
    client = StdioMcpClient(
        ["nonexistent_aria_node_binary_xyz_999", "--stdio"],
        enabled=True,
        timeout_s=2.0,
    )
    ok = await client.startup()
    assert ok is False
    assert client.is_connected is False
    status = client.status()
    assert status["executable_found"] is False
    assert status["state"] == "unavailable"
    assert "not found" in (status["last_error"] or "").lower()

    outcome = await client.call_tool("mc_status", {})
    assert outcome.ok is False
    assert outcome.error_code == "MCP_UNAVAILABLE"
    await client.shutdown()


async def test_disabled_mcp_never_spawns() -> None:
    client = StdioMcpClient(["echo", "nope"], enabled=False)
    ok = await client.startup()
    assert ok is False
    assert client.status()["state"] == "disabled"
    assert client.pid is None


async def test_simulated_stdio_mcp_roundtrip_and_zero_orphan_shutdown() -> None:
    cmd = [sys.executable, "-m", "aria.tools.probe", "--run-simulated-server"]
    client = StdioMcpClient(cmd, enabled=True, timeout_s=5.0, extra_env=simulated_server_env())
    try:
        connected = await client.startup()
        assert connected is True
        assert client.is_connected is True
        pid = client.pid
        assert pid is not None and _pid_alive(pid)

        tools = client.list_tools()
        names = {t.name for t in tools}
        assert {"mc_status", "mc_player_state", "mc_query_recipes", "mc_guides"}.issubset(names)

        status_out = await client.call_tool("mc_status", {"includeMods": False})
        assert status_out.ok is True
        assert status_out.data["minecraftVersion"] == "1.21.1"
        assert status_out.elapsed_ms >= 0

        # Unknown tool rejected locally before sending
        unknown_out = await client.call_tool("mc_delete_world", {})
        assert unknown_out.ok is False
        assert unknown_out.error_code == "UNKNOWN_TOOL"

        # Schema mismatch rejected locally before sending
        bad_schema_out = await client.call_tool("mc_guides", {"action": "invalid_action"})
        assert bad_schema_out.ok is False
        assert bad_schema_out.error_code == "INVALID_PARAMETER"
    finally:
        pid = client.pid
        await client.shutdown()

    assert client.is_connected is False
    assert pid is not None
    assert not _pid_alive(pid)


async def test_timeout_and_malformed_mcp_server_cleanup(tmp_path) -> None:
    # A tiny buggy MCP subprocess that responds with malformed JSON on one tool and hangs on another.
    script = tmp_path / "buggy_mcp.py"
    script.write_text(
        textwrap.dedent(
            """
            import json, sys, time
            for line in sys.stdin:
                req = json.loads(line)
                m = req.get("method")
                rid = req.get("id")
                if m == "initialize":
                    sys.stdout.write(json.dumps({"jsonrpc": "2.0", "id": rid, "result": {
                        "protocolVersion": "2026-07-28", "capabilities": {}, "serverInfo": {"name": "buggy"}
                    }}) + "\\n")
                    sys.stdout.flush()
                elif m == "tools/list":
                    sys.stdout.write(json.dumps({"jsonrpc": "2.0", "id": rid, "result": {"tools": [
                        {"name": "bad_json", "inputSchema": {"type": "object", "properties": {}}},
                        {"name": "hang_tool", "inputSchema": {"type": "object", "properties": {}}}
                    ]}}) + "\\n")
                    sys.stdout.flush()
                elif m == "tools/call":
                    name = req["params"]["name"]
                    if name == "bad_json":
                        sys.stdout.write(json.dumps({"jsonrpc": "2.0", "id": rid, "result": {
                            "content": [{"type": "text", "text": "{not valid json"}]
                        }}) + "\\n")
                        sys.stdout.flush()
                    elif name == "hang_tool":
                        time.sleep(30)
            """
        ),
        encoding="utf-8",
    )

    client = StdioMcpClient([sys.executable, str(script)], enabled=True, timeout_s=3.0)
    try:
        assert await client.startup() is True
        pid = client.pid
        assert pid is not None

        bad = await client.call_tool("bad_json", {})
        assert bad.ok is False
        assert bad.error_code == "MALFORMED_RESPONSE"

        slow = await client.call_tool("hang_tool", {}, timeout_s=0.3)
        assert slow.ok is False
        assert slow.error_code == "TIMEOUT"
    finally:
        pid = client.pid
        await client.shutdown()

    assert pid is not None
    assert not _pid_alive(pid)


async def test_secret_redaction_in_mcp_errors(tmp_path) -> None:
    secret_val = "mcinsight-super-secret-token-999999"
    script = tmp_path / "fail_secret.py"
    script.write_text(
        f'import sys\nsys.stderr.write("auth failed for {secret_val}\\n")\nsys.stderr.flush()\nsys.exit(1)\n',
        encoding="utf-8",
    )
    client = StdioMcpClient(
        [sys.executable, str(script)],
        enabled=True,
        timeout_s=2.0,
        extra_secrets=[secret_val],
    )
    ok = await client.startup()
    assert ok is False
    assert secret_val not in (client.last_error or "")
    assert "[REDACTED]" in (client.last_error or "")


def test_schema_validation_rejects_invalid_types_and_extra_keys() -> None:
    schema = {
        "type": "object",
        "properties": {
            "kind": {"type": "string", "enum": ["loot", "trades"]},
            "limit": {"type": "integer", "minimum": 1, "maximum": 50},
        },
        "required": ["kind"],
        "additionalProperties": False,
    }
    assert validate_arguments_against_schema({"kind": "trades", "limit": 10}, schema) == (True, None)
    assert validate_arguments_against_schema({}, schema)[0] is False
    assert validate_arguments_against_schema({"kind": "trades", "limit": True}, schema)[0] is False
    assert validate_arguments_against_schema({"kind": "trades", "limit": 0}, schema)[0] is False
    assert validate_arguments_against_schema({"kind": "trades", "extra": "bad"}, schema)[0] is False
    assert validate_arguments_against_schema("not-a-dict", schema)[0] is False
