"""Async JSON-RPC 2.0 MCP client over stdio with strict lifecycle cleanup and schema validation."""

from __future__ import annotations

import asyncio
import contextlib
import json
import os
import shutil
import time
from collections import deque
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from aria.shared.config import redact_secrets

DEFAULT_MCP_PROTOCOL_VERSION = "2026-07-28"
MAX_STDIO_LINE_BYTES = 4 * 1024 * 1024


@dataclass(slots=True)
class McpToolDefinition:
    name: str
    description: str = ""
    input_schema: dict[str, Any] = field(default_factory=dict)
    read_only_hint: bool = True


@dataclass(slots=True)
class McpCallOutcome:
    ok: bool
    tool_name: str
    data: dict[str, Any] = field(default_factory=dict)
    error_code: str | None = None
    error: str | None = None
    elapsed_ms: int = 0
    raw_text: str | None = None


def validate_arguments_against_schema(
    arguments: Any,
    schema: dict[str, Any] | None,
) -> tuple[bool, str | None]:
    """Validate tool call arguments against a JSON Schema subset safely."""
    if not isinstance(arguments, dict):
        return False, "Tool arguments must be a JSON object"
    if not schema or not isinstance(schema, dict):
        return True, None

    props = schema.get("properties")
    if props is not None and not isinstance(props, dict):
        return False, "Malformed tool schema: properties must be an object"

    required = schema.get("required") or []
    if not isinstance(required, list):
        return False, "Malformed tool schema: required must be a list"
    for req_key in required:
        if req_key not in arguments or arguments[req_key] is None:
            return False, f"Missing required argument: {req_key!r}"

    if schema.get("additionalProperties") is False and isinstance(props, dict):
        extras = [k for k in arguments if k not in props]
        if extras:
            return False, f"Unexpected arguments not in schema: {', '.join(sorted(extras))}"

    if isinstance(props, dict):
        for key, value in arguments.items():
            if value is None:
                continue
            prop_schema = props.get(key)
            if not isinstance(prop_schema, dict):
                continue
            ok, err = _validate_value_type(key, value, prop_schema)
            if not ok:
                return False, err

    return True, None


def _validate_value_type(key: str, value: Any, prop_schema: dict[str, Any]) -> tuple[bool, str | None]:
    expected_type = prop_schema.get("type")
    if isinstance(expected_type, list):
        allowed_types = expected_type
    elif isinstance(expected_type, str):
        allowed_types = [expected_type]
    else:
        allowed_types = []

    if allowed_types:
        matched = False
        for t in allowed_types:
            if t == "string" and isinstance(value, str):
                matched = True
            elif t == "boolean" and isinstance(value, bool):
                matched = True
            elif t == "integer" and isinstance(value, int) and not isinstance(value, bool):
                matched = True
            elif t == "number" and isinstance(value, (int, float)) and not isinstance(value, bool):
                matched = True
            elif t == "array" and isinstance(value, list):
                matched = True
            elif t == "object" and isinstance(value, dict):
                matched = True
            elif t == "null" and value is None:
                matched = True
        if not matched:
            return False, f"Argument {key!r} has wrong type (expected {allowed_types})"

    enum_vals = prop_schema.get("enum")
    if isinstance(enum_vals, list) and value not in enum_vals:
        return False, f"Argument {key!r} value {value!r} not in allowed enum {enum_vals}"

    if isinstance(value, (int, float)) and not isinstance(value, bool):
        minimum = prop_schema.get("minimum")
        maximum = prop_schema.get("maximum")
        if isinstance(minimum, (int, float)) and value < minimum:
            return False, f"Argument {key!r} must be >= {minimum}"
        if isinstance(maximum, (int, float)) and value > maximum:
            return False, f"Argument {key!r} must be <= {maximum}"

    if isinstance(value, str):
        min_len = prop_schema.get("minLength")
        if isinstance(min_len, int) and len(value) < min_len:
            return False, f"Argument {key!r} length must be >= {min_len}"

    return True, None


def _resolve_executable(binary: str) -> str | None:
    if not binary or not binary.strip():
        return None
    candidate = Path(binary)
    if candidate.is_file() and os.access(candidate, os.X_OK):
        return str(candidate)
    return shutil.which(binary)


class StdioMcpClient:
    """Manages an MCP stdio child process and speaks newline-delimited JSON-RPC 2.0."""

    def __init__(
        self,
        command: list[str],
        *,
        enabled: bool = True,
        timeout_s: float = 8.0,
        mc_url: str | None = None,
        token_env: str = "MCINSIGHT_TOKEN",
        protocol_version: str = DEFAULT_MCP_PROTOCOL_VERSION,
        extra_env: dict[str, str] | None = None,
        extra_secrets: list[str] | None = None,
    ) -> None:
        self._command = list(command)
        self._enabled = bool(enabled)
        self._timeout_s = max(0.2, float(timeout_s))
        self._mc_url = mc_url
        self._token_env = token_env
        self._protocol_version = protocol_version
        self._extra_env = dict(extra_env or {})
        self._extra_secrets = list(extra_secrets or [])

        self._proc: asyncio.subprocess.Process | None = None
        self._stdout_task: asyncio.Task[None] | None = None
        self._stderr_task: asyncio.Task[None] | None = None
        self._write_lock = asyncio.Lock()
        self._pending: dict[int, asyncio.Future[dict[str, Any]]] = {}
        self._next_id = 1
        self._stderr_tail: deque[str] = deque(maxlen=30)

        self._state: str = "disabled" if not self._enabled else "stopped"
        self._connected: bool = False
        self._server_info: dict[str, Any] = {}
        self._negotiated_protocol: str | None = None
        self._tools: dict[str, McpToolDefinition] = {}
        self._last_error: str | None = None

    @property
    def is_connected(self) -> bool:
        return (
            self._connected
            and self._proc is not None
            and self._proc.returncode is None
        )

    @property
    def pid(self) -> int | None:
        return self._proc.pid if self._proc is not None else None

    @property
    def discovered_tools(self) -> dict[str, McpToolDefinition]:
        return dict(self._tools)

    @property
    def last_error(self) -> str | None:
        return self._last_error

    def _redact(self, text: str) -> str:
        secrets_list = list(self._extra_secrets)
        tok = os.environ.get(self._token_env, "").strip()
        if tok:
            secrets_list.append(tok)
        return redact_secrets(text, extra_secrets=secrets_list)

    def status(self) -> dict[str, Any]:
        executable = self._command[0] if self._command else ""
        resolved = _resolve_executable(executable) if executable else None
        return {
            "enabled": self._enabled,
            "connected": self.is_connected,
            "state": self._state if self.is_connected or not self._connected else "exited",
            "command_executable": executable,
            "executable_found": resolved is not None,
            "server_info": dict(self._server_info),
            "protocol_version": self._negotiated_protocol,
            "discovered_tools": sorted(self._tools.keys()),
            "last_error": self._last_error,
        }

    async def startup(self, *, timeout_s: float | None = None) -> bool:
        """Spawn the child process, run MCP initialize + tools/list, or degrade cleanly."""
        if not self._enabled:
            self._state = "disabled"
            self._connected = False
            self._last_error = "MCP integration disabled by configuration"
            return False

        if self.is_connected:
            return True

        await self.shutdown()
        effective_timeout = max(0.2, float(timeout_s if timeout_s is not None else self._timeout_s))

        if not self._command or not all(isinstance(part, str) and part for part in self._command):
            self._state = "unavailable"
            self._last_error = "Invalid empty MCP command configuration"
            return False

        resolved = _resolve_executable(self._command[0])
        if resolved is None:
            self._state = "unavailable"
            self._last_error = f"MCP executable not found on PATH: {self._command[0]!r}"
            return False

        env = os.environ.copy()
        if self._mc_url:
            env["MCINSIGHT_URL"] = self._mc_url
        token_val = os.environ.get(self._token_env, "").strip()
        if token_val:
            env["MCINSIGHT_TOKEN"] = token_val
        env.update(self._extra_env)

        try:
            self._proc = await asyncio.create_subprocess_exec(
                resolved,
                *self._command[1:],
                stdin=asyncio.subprocess.PIPE,
                stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.PIPE,
                env=env,
                limit=MAX_STDIO_LINE_BYTES,
            )
        except OSError as exc:
            self._state = "unavailable"
            self._last_error = f"Failed to spawn MCP server: {self._redact(str(exc))}"
            self._proc = None
            return False

        self._stdout_task = asyncio.create_task(self._stdout_loop(), name="aria-mcp-stdout")
        self._stderr_task = asyncio.create_task(self._stderr_loop(), name="aria-mcp-stderr")

        try:
            init_res = await self._send_request(
                "initialize",
                {
                    "protocolVersion": self._protocol_version,
                    "capabilities": {},
                    "clientInfo": {"name": "aria-companion", "version": "0.1.0"},
                },
                timeout_s=effective_timeout,
            )
            if not isinstance(init_res, dict):
                raise ValueError("MCP initialize returned non-object result")

            self._negotiated_protocol = str(init_res.get("protocolVersion") or self._protocol_version)
            raw_info = init_res.get("serverInfo")
            self._server_info = dict(raw_info) if isinstance(raw_info, dict) else {}

            await self._send_notification("notifications/initialized", {})
            await self.refresh_tools(timeout_s=effective_timeout)

            self._connected = True
            self._state = "connected"
            self._last_error = None
            return True
        except Exception as exc:
            err_msg = self._redact(str(exc))
            if self._stderr_tail:
                tail_snippet = " | ".join(list(self._stderr_tail)[-3:])
                err_msg = f"{err_msg} (stderr: {tail_snippet[:240]})"
            await self.shutdown()
            self._state = "unavailable"
            self._last_error = f"MCP startup failed: {err_msg}"
            return False

    async def refresh_tools(self, *, timeout_s: float | None = None) -> list[McpToolDefinition]:
        """Fetch and validate tools/list from the connected MCP server."""
        effective_timeout = max(0.2, float(timeout_s if timeout_s is not None else self._timeout_s))
        res = await self._send_request("tools/list", {}, timeout_s=effective_timeout)
        if not isinstance(res, dict) or not isinstance(res.get("tools"), list):
            raise ValueError("MCP tools/list returned malformed payload (missing tools list)")

        parsed: dict[str, McpToolDefinition] = {}
        for item in res["tools"]:
            if not isinstance(item, dict):
                continue
            name = item.get("name")
            if not isinstance(name, str) or not name.strip():
                continue
            description = item.get("description")
            input_schema = item.get("inputSchema")
            if input_schema is not None and not isinstance(input_schema, dict):
                continue
            annotations = item.get("annotations")
            read_only = True
            if isinstance(annotations, dict) and isinstance(annotations.get("readOnlyHint"), bool):
                read_only = annotations["readOnlyHint"]
            parsed[name.strip()] = McpToolDefinition(
                name=name.strip(),
                description=str(description or ""),
                input_schema=dict(input_schema) if isinstance(input_schema, dict) else {},
                read_only_hint=read_only,
            )

        self._tools = parsed
        return list(parsed.values())

    def list_tools(self) -> list[McpToolDefinition]:
        return list(self._tools.values())

    async def call_tool(
        self,
        name: str,
        arguments: dict[str, Any] | None = None,
        *,
        timeout_s: float | None = None,
    ) -> McpCallOutcome:
        """Invoke a discovered MCP tool with argument schema validation and strict timeout."""
        started = time.monotonic()
        if not self.is_connected:
            return McpCallOutcome(
                ok=False,
                tool_name=name,
                error_code="MCP_UNAVAILABLE",
                error=self._last_error or "MCP server is not connected",
                elapsed_ms=0,
            )

        tool_def = self._tools.get(name)
        if tool_def is None:
            return McpCallOutcome(
                ok=False,
                tool_name=name,
                error_code="UNKNOWN_TOOL",
                error=f"Tool {name!r} was not discovered via MCP tools/list",
                elapsed_ms=int((time.monotonic() - started) * 1000),
            )

        args = {} if arguments is None else arguments
        valid, schema_err = validate_arguments_against_schema(args, tool_def.input_schema)
        if not valid:
            return McpCallOutcome(
                ok=False,
                tool_name=name,
                error_code="INVALID_PARAMETER",
                error=schema_err or "Arguments failed schema validation",
                elapsed_ms=int((time.monotonic() - started) * 1000),
            )

        effective_timeout = max(0.2, float(timeout_s if timeout_s is not None else self._timeout_s))
        try:
            result = await self._send_request(
                "tools/call",
                {"name": name, "arguments": args},
                timeout_s=effective_timeout,
            )
        except asyncio.TimeoutError:
            return McpCallOutcome(
                ok=False,
                tool_name=name,
                error_code="TIMEOUT",
                error=f"MCP tool {name!r} timed out after {effective_timeout:.1f}s",
                elapsed_ms=int((time.monotonic() - started) * 1000),
            )
        except Exception as exc:
            return McpCallOutcome(
                ok=False,
                tool_name=name,
                error_code="RPC_ERROR",
                error=self._redact(str(exc)),
                elapsed_ms=int((time.monotonic() - started) * 1000),
            )

        elapsed_ms = int((time.monotonic() - started) * 1000)
        return self._parse_tool_call_result(name, result, elapsed_ms)

    def _parse_tool_call_result(
        self,
        name: str,
        result: Any,
        elapsed_ms: int,
    ) -> McpCallOutcome:
        if not isinstance(result, dict):
            return McpCallOutcome(
                ok=False,
                tool_name=name,
                error_code="MALFORMED_RESPONSE",
                error="MCP tools/call result is not a JSON object",
                elapsed_ms=elapsed_ms,
            )

        content = result.get("content")
        is_error = bool(result.get("isError", False))
        if not isinstance(content, list):
            return McpCallOutcome(
                ok=False,
                tool_name=name,
                error_code="MALFORMED_RESPONSE",
                error="MCP tools/call result missing content list",
                elapsed_ms=elapsed_ms,
            )

        text_parts: list[str] = []
        for block in content:
            if isinstance(block, dict) and block.get("type") == "text" and isinstance(block.get("text"), str):
                text_parts.append(block["text"])

        if not text_parts:
            return McpCallOutcome(
                ok=False,
                tool_name=name,
                error_code="MALFORMED_RESPONSE",
                error="MCP tools/call returned no text content block",
                elapsed_ms=elapsed_ms,
            )

        joined_text = "\n".join(text_parts)
        try:
            parsed = json.loads(joined_text)
        except json.JSONDecodeError:
            if is_error:
                return McpCallOutcome(
                    ok=False,
                    tool_name=name,
                    error_code="SCHEMA_OR_TOOL_ERROR",
                    error=self._redact(joined_text[:400]),
                    elapsed_ms=elapsed_ms,
                    raw_text=joined_text,
                )
            return McpCallOutcome(
                ok=False,
                tool_name=name,
                error_code="MALFORMED_RESPONSE",
                error="MCP tool text block was not valid JSON",
                elapsed_ms=elapsed_ms,
                raw_text=joined_text,
            )

        if not isinstance(parsed, dict):
            return McpCallOutcome(
                ok=False,
                tool_name=name,
                error_code="MALFORMED_RESPONSE",
                error="MCP tool JSON payload is not an object",
                elapsed_ms=elapsed_ms,
                raw_text=joined_text,
            )

        if is_error or parsed.get("ok") is False:
            code = str(parsed.get("code") or ("TOOL_ERROR" if is_error else "FAILED"))
            err = str(parsed.get("error") or parsed.get("message") or "MCP tool returned failure")
            return McpCallOutcome(
                ok=False,
                tool_name=name,
                data=parsed,
                error_code=code,
                error=self._redact(err[:400]),
                elapsed_ms=elapsed_ms,
                raw_text=joined_text,
            )

        return McpCallOutcome(
            ok=True,
            tool_name=name,
            data=parsed,
            elapsed_ms=elapsed_ms,
            raw_text=joined_text,
        )

    async def shutdown(self) -> None:
        """Terminate and reap the child process cleanly, guaranteeing zero orphan processes."""
        self._connected = False
        if self._enabled and self._state == "connected":
            self._state = "stopped"

        for fut in list(self._pending.values()):
            if not fut.done():
                fut.set_exception(ConnectionError("MCP client shut down"))
        self._pending.clear()

        proc = self._proc
        self._proc = None

        if proc is not None:
            if proc.stdin is not None:
                with contextlib.suppress(Exception):
                    proc.stdin.close()
                    await proc.stdin.wait_closed()

            if proc.returncode is None:
                with contextlib.suppress(asyncio.TimeoutError):
                    await asyncio.wait_for(proc.wait(), timeout=0.4)

            if proc.returncode is None:
                with contextlib.suppress(ProcessLookupError):
                    proc.terminate()
                with contextlib.suppress(asyncio.TimeoutError):
                    await asyncio.wait_for(proc.wait(), timeout=1.5)

            if proc.returncode is None:
                with contextlib.suppress(ProcessLookupError):
                    proc.kill()
                with contextlib.suppress(asyncio.TimeoutError):
                    await asyncio.wait_for(proc.wait(), timeout=1.5)

        for task in (self._stdout_task, self._stderr_task):
            if task is not None and not task.done():
                task.cancel()
                with contextlib.suppress(asyncio.CancelledError, Exception):
                    await task
        self._stdout_task = None
        self._stderr_task = None

    async def _send_notification(self, method: str, params: dict[str, Any]) -> None:
        payload = {"jsonrpc": "2.0", "method": method, "params": params}
        await self._write_message(payload)

    async def _send_request(
        self,
        method: str,
        params: dict[str, Any],
        *,
        timeout_s: float,
    ) -> Any:
        if self._proc is None or self._proc.returncode is not None:
            raise ConnectionError("MCP subprocess is not running")

        req_id = self._next_id
        self._next_id += 1
        loop = asyncio.get_running_loop()
        fut: asyncio.Future[dict[str, Any]] = loop.create_future()
        self._pending[req_id] = fut

        try:
            await self._write_message(
                {
                    "jsonrpc": "2.0",
                    "id": req_id,
                    "method": method,
                    "params": params,
                }
            )
            response = await asyncio.wait_for(fut, timeout=timeout_s)
        finally:
            self._pending.pop(req_id, None)

        if "error" in response and response["error"] is not None:
            err_obj = response["error"]
            if isinstance(err_obj, dict):
                msg = f"JSON-RPC error {err_obj.get('code')}: {err_obj.get('message')}"
            else:
                msg = f"JSON-RPC error: {err_obj}"
            raise RuntimeError(msg)

        if "result" not in response:
            raise ValueError(f"Malformed JSON-RPC response for {method}: missing result")
        return response["result"]

    async def _write_message(self, payload: dict[str, Any]) -> None:
        proc = self._proc
        if proc is None or proc.stdin is None or proc.returncode is not None:
            raise ConnectionError("MCP subprocess stdin is closed")
        line = (json.dumps(payload, separators=(",", ":"), ensure_ascii=False) + "\n").encode("utf-8")
        async with self._write_lock:
            proc.stdin.write(line)
            await proc.stdin.drain()

    async def _stdout_loop(self) -> None:
        proc = self._proc
        if proc is None or proc.stdout is None:
            return
        try:
            while True:
                raw_line = await proc.stdout.readline()
                if not raw_line:
                    break
                text = raw_line.decode("utf-8", errors="replace").strip()
                if not text:
                    continue
                try:
                    msg = json.loads(text)
                except json.JSONDecodeError:
                    self._stderr_tail.append(self._redact(f"[non-json stdout] {text[:200]}"))
                    continue
                if not isinstance(msg, dict):
                    continue
                msg_id = msg.get("id")
                if isinstance(msg_id, int) and msg_id in self._pending:
                    fut = self._pending.get(msg_id)
                    if fut is not None and not fut.done():
                        fut.set_result(msg)
        except asyncio.CancelledError:
            raise
        except Exception as exc:
            self._stderr_tail.append(self._redact(f"[stdout loop error] {exc}"))
        finally:
            self._connected = False
            for fut in list(self._pending.values()):
                if not fut.done():
                    fut.set_exception(ConnectionError("MCP subprocess stdout closed unexpectedly"))
            self._pending.clear()

    async def _stderr_loop(self) -> None:
        proc = self._proc
        if proc is None or proc.stderr is None:
            return
        try:
            while True:
                raw_line = await proc.stderr.readline()
                if not raw_line:
                    break
                text = raw_line.decode("utf-8", errors="replace").strip()
                if text:
                    self._stderr_tail.append(self._redact(text[:300]))
        except asyncio.CancelledError:
            raise
        except Exception:
            return
