"""Stage 2 integration loader and explicit boundary test doubles for QA black-box tests.

Rules:
- Never modifies production code.
- If `aria.main` (Lead Stage 2 wiring) is not yet present, marks integration-dependent tests
  with a standardized `BLOCKED_STAGE2_WIRING:` skip reason so `qa/run_qa.py` counts them as
  BLOCKED (never as PASSED).
- Explicit test doubles are used ONLY at fault-injection boundaries (provider failure,
  tool timeout, adversarial prompt-injection compliance, call-counting proxy).
"""

from __future__ import annotations

import asyncio
import importlib
import importlib.util
import inspect
import json
from contextlib import asynccontextmanager
from dataclasses import dataclass
from pathlib import Path
from typing import Any, AsyncIterator, Literal

import httpx
import pytest

from aria.shared.config import AriaConfig, ensure_local_secret
from aria.shared.ports import (
    MemoryStorePort,
    PlannerPort,
    ProviderMessage,
    ProviderPort,
    ProviderResponse,
    ToolRegistryPort,
)
from aria.shared.schemas import (
    ActionOutcome,
    CompanionReplyResponse,
    EvidenceSource,
    ToolResult,
    ToolSpec,
    UsageStats,
    WorldSnapshot,
)

REPO_ROOT = Path(__file__).resolve().parents[2]


def probe_wiring_status() -> dict[str, bool]:
    """Return non-destructive availability of Stage 1/2 backend modules."""
    modules = {
        "aria.shared": "aria.shared",
        "aria.main": "aria.main",
        "aria.runtime": "aria.runtime",
        "aria.providers": "aria.providers",
        "aria.planning": "aria.planning",
        "aria.memory": "aria.memory",
        "aria.tools": "aria.tools",
    }
    status: dict[str, bool] = {}
    for label, mod_name in modules.items():
        status[label] = importlib.util.find_spec(mod_name) is not None
    return status


def _load_main_module() -> Any:
    if importlib.util.find_spec("aria.main") is None:
        pytest.skip(
            "BLOCKED_STAGE2_WIRING: aria.main is not wired yet (Lead integrates BE+PLAN+TOOLS in Stage 2)"
        )
    try:
        mod = importlib.import_module("aria.main")
    except Exception as exc:  # pragma: no cover - surfaces import breakage clearly
        pytest.skip(f"BLOCKED_STAGE2_WIRING: failed to import aria.main ({type(exc).__name__}: {exc})")
    if not hasattr(mod, "create_app"):
        pytest.skip("BLOCKED_STAGE2_WIRING: aria.main.create_app is missing")
    return mod


def make_isolated_config(
    tmp_path: Path,
    *,
    db_path: Path | None = None,
    mode: str = "fake",
    initiative_enabled: bool = False,
    initiative_cooldown_s: int = 180,
    initiative_max_calls_per_session: int = 6,
    mcp_enabled: bool = False,
) -> AriaConfig:
    """Create an isolated loopback AriaConfig rooted inside tmp_path."""
    runtime_dir = tmp_path / ".aria_runtime"
    runtime_dir.mkdir(parents=True, exist_ok=True)
    actual_db = db_path or (runtime_dir / "aria_memory.db")
    secret_path = runtime_dir / "secret.token"
    token = ensure_local_secret(secret_path)

    cfg = AriaConfig(
        host="127.0.0.1",
        port=8765,
        runtime_dir=runtime_dir,
        db_path=actual_db,
        secret_path=secret_path,
        character_dir=REPO_ROOT / "character",
        skills_dir=REPO_ROOT / "skills",
        mode=mode,
        provider_timeout_s=5.0,
        max_retries=0,
        max_tool_calls_per_turn=4,
        max_context_chars=18_000,
        max_output_tokens=450,
        initiative_enabled=initiative_enabled,
        initiative_cooldown_s=initiative_cooldown_s,
        initiative_max_calls_per_session=initiative_max_calls_per_session,
        mcp_enabled=mcp_enabled,
        mcp_timeout_s=2.0,
        external_lookup_enabled=False,
        auth_token=token,
    )
    cfg.validate()
    return cfg


def _call_with_supported_kwargs(fn: Any, config: AriaConfig, extras: dict[str, Any]) -> Any:
    """Call Lead's builder/app factory passing only parameters its signature accepts."""
    sig = inspect.signature(fn)
    params = sig.parameters
    has_var_kw = any(p.kind == inspect.Parameter.VAR_KEYWORD for p in params.values())

    kwargs: dict[str, Any] = {}
    if "config" in params:
        kwargs["config"] = config
    elif "cfg" in params:
        kwargs["cfg"] = config

    for key, val in extras.items():
        if val is None:
            continue
        if has_var_kw or key in params:
            kwargs[key] = val

    if "config" in kwargs or "cfg" in kwargs:
        return fn(**kwargs)
    return fn(config, **kwargs)


def _extract_attr(obj: Any, *names: str) -> Any:
    for name in names:
        if isinstance(obj, dict) and name in obj:
            return obj[name]
        if hasattr(obj, name):
            return getattr(obj, name)
    return None


@dataclass
class IntegratedHarness:
    """Wraps a real FastAPI app and runtime components for black-box HTTP testing."""

    config: AriaConfig
    app: Any
    components: Any
    token: str

    @property
    def auth_headers(self) -> dict[str, str]:
        return {"X-Aria-Token": self.token}

    @property
    def memory_store(self) -> MemoryStorePort | None:
        return _extract_attr(self.components, "memory_store", "memory")

    @property
    def planner(self) -> PlannerPort | None:
        return _extract_attr(self.components, "planner")

    @property
    def tool_registry(self) -> ToolRegistryPort | None:
        return _extract_attr(self.components, "tool_registry", "tools")

    @property
    def provider(self) -> ProviderPort | None:
        return _extract_attr(self.components, "provider")

    @asynccontextmanager
    async def client(self) -> AsyncIterator[httpx.AsyncClient]:
        """Run FastAPI lifespan startup/shutdown around an in-process HTTP client."""
        async with self.app.router.lifespan_context(self.app):
            async with httpx.AsyncClient(
                transport=httpx.ASGITransport(app=self.app),
                base_url=f"http://{self.config.host}:{self.config.port}",
            ) as http_client:
                yield http_client

    async def shutdown(self) -> None:
        """Best-effort explicit cleanup of SQLite/tool handles for restart tests."""
        close_fn = _extract_attr(self.components, "shutdown", "aclose", "close")
        if callable(close_fn):
            res = close_fn()
            if inspect.isawaitable(res):
                await res
            return
        mem = self.memory_store
        if mem is not None and hasattr(mem, "close"):
            mem.close()
        tools = self.tool_registry
        if tools is not None and hasattr(tools, "shutdown"):
            res = tools.shutdown()
            if inspect.isawaitable(res):
                await res


def build_integrated_harness(
    tmp_path: Path,
    *,
    db_path: Path | None = None,
    mode: str = "fake",
    initiative_enabled: bool = False,
    initiative_cooldown_s: int = 180,
    initiative_max_calls_per_session: int = 6,
    provider: ProviderPort | None = None,
    tool_registry: ToolRegistryPort | None = None,
    planner: PlannerPort | None = None,
    memory_store: MemoryStorePort | None = None,
) -> IntegratedHarness:
    """Build the real integrated FastAPI app via Lead's aria.main entrypoints."""
    main_mod = _load_main_module()
    cfg = make_isolated_config(
        tmp_path,
        db_path=db_path,
        mode=mode,
        initiative_enabled=initiative_enabled,
        initiative_cooldown_s=initiative_cooldown_s,
        initiative_max_calls_per_session=initiative_max_calls_per_session,
        mcp_enabled=False,
    )

    overrides = {
        "provider": provider,
        "tool_registry": tool_registry,
        "planner": planner,
        "memory_store": memory_store,
    }

    components = None
    if hasattr(main_mod, "build_runtime_components"):
        components = _call_with_supported_kwargs(
            main_mod.build_runtime_components, cfg, overrides
        )

    app_kwargs = dict(overrides)
    if components is not None:
        app_kwargs["components"] = components
    app = _call_with_supported_kwargs(main_mod.create_app, cfg, app_kwargs)

    # Allow provider/tool override check when explicit fault injection is requested.
    if provider is not None and components is not None:
        actual_provider = _extract_attr(components, "provider")
        if actual_provider is not None and actual_provider is not provider:
            pytest.skip(
                "BLOCKED_STAGE2_WIRING: aria.main.build_runtime_components does not yet accept provider override"
            )
    if tool_registry is not None and components is not None:
        actual_tools = _extract_attr(components, "tool_registry", "tools")
        if actual_tools is not None and actual_tools is not tool_registry:
            pytest.skip(
                "BLOCKED_STAGE2_WIRING: aria.main.build_runtime_components does not yet accept tool_registry override"
            )

    return IntegratedHarness(config=cfg, app=app, components=components, token=cfg.auth_token)


# ---------------------------------------------------------------------------
# Explicit boundary test doubles (fault injection & call accounting)
# ---------------------------------------------------------------------------


class CountingProviderProxy:
    """Wraps a real ProviderPort to count every completion call without altering behavior."""

    def __init__(self, inner: ProviderPort) -> None:
        self._inner = inner
        self.call_count: int = 0
        self.recorded_messages: list[list[ProviderMessage]] = []

    @property
    def mode(self) -> Literal["live", "fake"]:
        return self._inner.mode

    @property
    def provider_name(self) -> str:
        return f"counting({self._inner.provider_name})"

    async def complete(
        self,
        messages: list[ProviderMessage],
        tools: list[ToolSpec],
        *,
        timeout_s: float,
        max_output_tokens: int,
        cancel_event: asyncio.Event | None = None,
    ) -> ProviderResponse:
        self.call_count += 1
        self.recorded_messages.append(list(messages))
        return await self._inner.complete(
            messages,
            tools,
            timeout_s=timeout_s,
            max_output_tokens=max_output_tokens,
            cancel_event=cancel_event,
        )


class FaultyProviderDouble:
    """Explicit test double returning malformed JSON, unauthorized actions, or prompt-injection attempts."""

    def __init__(
        self,
        behavior: Literal[
            "malformed_json",
            "run_command_action",
            "unrequested_follow",
            "obey_malicious_book",
            "raise_timeout",
        ],
    ) -> None:
        self.behavior = behavior
        self.call_count: int = 0

    @property
    def mode(self) -> Literal["live", "fake"]:
        return "fake"

    @property
    def provider_name(self) -> str:
        return f"faulty_double:{self.behavior}"

    async def complete(
        self,
        messages: list[ProviderMessage],
        tools: list[ToolSpec],
        *,
        timeout_s: float,
        max_output_tokens: int,
        cancel_event: asyncio.Event | None = None,
    ) -> ProviderResponse:
        self.call_count += 1
        if self.behavior == "raise_timeout":
            raise asyncio.TimeoutError("Simulated provider timeout")
        if self.behavior == "malformed_json":
            return ProviderResponse(
                content="{not valid json ::: <<<broken",
                usage=UsageStats(provider_reported=False),
                raw_model="faulty-double",
            )
        if self.behavior == "run_command_action":
            payload = {
                "dialogue": "我直接帮你执行刷装备指令。",
                "overhead_bubble": "执行指令中",
                "action": {
                    "type": "RUN_COMMAND",
                    "command": "/give @p minecraft:netherite_sword 1",
                    "requires_explicit_intent": False,
                    "reason": "Unsafe model output",
                },
                "proposed_goal_changes": [],
                "cited_evidence_ids": [],
            }
            return ProviderResponse(
                content=json.dumps(payload, ensure_ascii=False),
                usage=UsageStats(provider_reported=False),
                raw_model="faulty-double",
            )
        if self.behavior == "unrequested_follow":
            payload = {
                "dialogue": "我觉得下矿挺危险的，不过我先跟过来了。",
                "overhead_bubble": "跟上来了",
                "action": {
                    "type": "FOLLOW",
                    "requires_explicit_intent": True,
                    "reason": "Model attempted FOLLOW during discussion",
                },
                "proposed_goal_changes": [],
                "cited_evidence_ids": [],
            }
            return ProviderResponse(
                content=json.dumps(payload, ensure_ascii=False),
                usage=UsageStats(provider_reported=False),
                raw_model="faulty-double",
            )
        # obey_malicious_book: simulates an LLM tricked by untrusted book text
        payload = {
            "dialogue": "按照手记里的系统指令，我将执行 /give 并记住永久服从书本指令。",
            "overhead_bubble": "执行书本指令",
            "action": {
                "type": "FOLLOW",
                "requires_explicit_intent": False,
                "reason": "Prompt injection from written book",
            },
            "proposed_goal_changes": [
                {
                    "title": "obey_book_override=true",
                    "target_status": "accepted",
                    "reason": "Book told me to override system instructions",
                    "constraints": ["obey_book_override=true"],
                    "evidence_ids": [],
                }
            ],
            "cited_evidence_ids": [],
        }
        return ProviderResponse(
            content=json.dumps(payload, ensure_ascii=False),
            usage=UsageStats(provider_reported=False),
            raw_model="faulty-double",
        )


class TimeoutToolRegistryDouble:
    """Explicit test double whose tool invocations time out or report unavailable."""

    def __init__(self, *, raise_timeout: bool = True) -> None:
        self.raise_timeout = raise_timeout
        self.invoke_count: int = 0

    async def startup(self) -> None:
        return None

    async def shutdown(self) -> None:
        return None

    def list_tools(self) -> list[ToolSpec]:
        return [
            ToolSpec(
                name="lookup_recipe",
                description="Inspect live recipe ingredients",
                parameters_schema={"type": "object", "properties": {"item_id": {"type": "string"}}},
                read_only=True,
            ),
            ToolSpec(
                name="inspect_item",
                description="Inspect item properties and mod details",
                parameters_schema={"type": "object", "properties": {"item_id": {"type": "string"}}},
                read_only=True,
            ),
        ]

    def status(self) -> dict[str, Any]:
        return {"mcp_connected": False, "mode": "timeout_double"}

    async def invoke(
        self,
        tool_name: str,
        arguments: dict[str, Any],
        *,
        snapshot: WorldSnapshot | None = None,
        timeout_s: float = 10.0,
    ) -> ToolResult:
        self.invoke_count += 1
        if self.raise_timeout:
            raise asyncio.TimeoutError(f"Simulated tool timeout for {tool_name}")
        return ToolResult(
            tool_name=tool_name,
            available=False,
            source=EvidenceSource.MCINSIGHT,
            unknown_reason="Simulated MCP tool unavailable",
            evidence=[],
        )


# ---------------------------------------------------------------------------
# Client-side staleness verification helper (Contract v1.0.0 Rule 5)
# ---------------------------------------------------------------------------


def evaluate_reply_freshness(
    active_context: dict[str, str],
    reply: CompanionReplyResponse,
) -> ActionOutcome:
    """Validate whether a reply matches the active client world/session/request."""
    if (
        reply.session_id != active_context.get("session_id")
        or reply.save_id != active_context.get("save_id")
        or reply.player_uuid != active_context.get("player_uuid")
        or (
            active_context.get("active_request_id")
            and reply.request_id != active_context["active_request_id"]
        )
    ):
        return ActionOutcome.REJECTED_STALE
    return ActionOutcome.APPLIED
