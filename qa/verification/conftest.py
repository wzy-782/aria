"""Shared helpers for independent @verifier tests (unseen namespaces, capturing providers)."""

from __future__ import annotations

import json
import sys
from pathlib import Path
from typing import Any, Literal

REPO_ROOT = Path(__file__).resolve().parents[2]
for candidate in (str(REPO_ROOT / "backend"), str(REPO_ROOT)):
    if candidate not in sys.path:
        sys.path.insert(0, candidate)

from aria.main import RuntimeComponents, build_runtime_components
from aria.providers.fake_provider import CONTEXT_END_MARKER, CONTEXT_START_MARKER
from aria.shared.config import AriaConfig
from aria.shared.ports import ProviderMessage, ProviderResponse
from aria.shared.schemas import (
    ItemStackSummary,
    NearbySummary,
    PlayerStateSummary,
    Position3D,
    ToolSpec,
    UsageStats,
    WorldSnapshot,
)


class CapturingProvider:
    """Deterministic local ProviderPort that captures every outbound request without network I/O."""

    def __init__(
        self,
        *,
        responses: list[ProviderResponse] | None = None,
        default_dialogue: str = "我看过你的背包了，先按手头材料来安排。",
    ) -> None:
        self._responses = list(responses or [])
        self._default_dialogue = default_dialogue
        self.captured_calls: list[dict[str, Any]] = []

    @property
    def mode(self) -> Literal["live", "fake"]:
        return "fake"

    @property
    def provider_name(self) -> str:
        return "verifier_capturing_provider"

    async def complete(
        self,
        messages: list[ProviderMessage],
        tools: list[ToolSpec],
        *,
        timeout_s: float,
        max_output_tokens: int,
        cancel_event: Any = None,
    ) -> ProviderResponse:
        self.captured_calls.append(
            {
                "messages": list(messages),
                "tools": list(tools),
                "timeout_s": timeout_s,
                "max_output_tokens": max_output_tokens,
            }
        )
        if self._responses:
            return self._responses.pop(0)
        payload = json.dumps(
            {
                "dialogue": self._default_dialogue,
                "overhead_bubble": "先看手头材料",
                "action": {"type": "NONE", "reason": "read_only_advice"},
                "proposed_goal_changes": [],
                "cited_evidence_ids": [],
                "missing_facts": [],
                "reconsider_when": [],
                "choose_silence": False,
            },
            ensure_ascii=False,
        )
        return ProviderResponse(
            content=payload,
            tool_calls=[],
            usage=UsageStats(provider_reported=False),
            raw_model="verifier-capture",
            finish_reason="stop",
        )


def extract_context_json(messages: list[ProviderMessage]) -> dict[str, Any]:
    """Extract the structured JSON context payload sent to the model in a user message."""
    for msg in reversed(messages):
        if msg.role != "user":
            continue
        start = msg.content.find(CONTEXT_START_MARKER)
        end = msg.content.find(CONTEXT_END_MARKER)
        if start != -1 and end != -1 and end > start:
            raw = msg.content[start + len(CONTEXT_START_MARKER) : end].strip()
            return json.loads(raw)
    raise AssertionError("No structured CONTEXT_START_MARKER..CONTEXT_END_MARKER block found in outbound messages")


def build_isolated_runtime(
    tmp_path: Path,
    *,
    provider: Any,
    max_context_chars: int = 18_000,
    max_tool_calls_per_turn: int = 4,
) -> RuntimeComponents:
    """Create a real Aria runtime (BE + PLAN + SQLiteMemoryStore + AriaToolRegistry) in tmp_path."""
    cfg = AriaConfig(
        host="127.0.0.1",
        port=8765,
        runtime_dir=tmp_path / "runtime",
        db_path=tmp_path / "runtime" / "verifier_memory.db",
        secret_path=tmp_path / "runtime" / "secret.token",
        character_dir=REPO_ROOT / "character",
        skills_dir=REPO_ROOT / "skills",
        mode="fake",
        mcp_enabled=False,
        external_lookup_enabled=False,
        max_context_chars=max_context_chars,
        max_tool_calls_per_turn=max_tool_calls_per_turn,
        auth_token="verifier-local-token-0123456789abcdef",
    )
    comps = build_runtime_components(cfg, provider=provider)
    comps.memory_store.initialize()
    return comps


def make_unseen_snapshot(
    *,
    session_id: str = "vrf-sess-77a1",
    save_id: str = "vrf-save-99c2",
    player_uuid: str = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee",
    inventory: list[ItemStackSummary] | None = None,
    **kwargs: Any,
) -> WorldSnapshot:
    return WorldSnapshot(
        session_id=session_id,
        save_id=save_id,
        player_uuid=player_uuid,
        dimension=kwargs.pop("dimension", "minecraft:overworld"),
        biome=kwargs.pop("biome", "zephyria:azure_steppe"),
        position=kwargs.pop("position", Position3D(x=312.5, y=71.0, z=-184.25)),
        player_state=kwargs.pop("player_state", PlayerStateSummary(health=20.0, food_level=19)),
        nearby_summary=kwargs.pop("nearby_summary", NearbySummary(companion_present=True, companion_mode="idle")),
        inventory=list(inventory or []),
        **kwargs,
    )
