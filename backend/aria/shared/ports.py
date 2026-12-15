"""Frozen v1.0.0 port interfaces connecting BE, PLAN, TOOLS, and UX prompt assets."""

from __future__ import annotations

import asyncio
from dataclasses import dataclass, field
from typing import Any, Literal, Protocol, runtime_checkable

from aria.shared.schemas import (
    AllowedAction,
    CompanionReplyResponse,
    EvidenceRef,
    GameEvent,
    GoalChangeProposal,
    GoalStatus,
    PlayerMessageRequest,
    ToolResult,
    ToolSpec,
    UsageStats,
    WorldSnapshot,
)


@dataclass(slots=True)
class ProviderMessage:
    role: Literal["system", "user", "assistant", "tool"]
    content: str
    tool_call_id: str | None = None
    name: str | None = None
    tool_calls: list[dict[str, Any]] = field(default_factory=list)


@dataclass(slots=True)
class ProviderToolCall:
    call_id: str
    name: str
    arguments: dict[str, Any]


@dataclass(slots=True)
class ProviderResponse:
    content: str
    tool_calls: list[ProviderToolCall] = field(default_factory=list)
    usage: UsageStats | None = None
    raw_model: str = ""
    finish_reason: str = "stop"


@dataclass(slots=True)
class MemoryRecord:
    record_id: str
    kind: Literal["episode", "fact", "preference", "goal", "recommendation"]
    summary: str
    provenance: str
    timestamp_ms: int
    importance: float = 0.5
    status: str = ""
    metadata: dict[str, Any] = field(default_factory=dict)


@dataclass(slots=True)
class RetrievedMemory:
    episodes: list[MemoryRecord] = field(default_factory=list)
    facts: list[MemoryRecord] = field(default_factory=list)
    preferences: list[MemoryRecord] = field(default_factory=list)
    goals: list[MemoryRecord] = field(default_factory=list)
    recent_recommendations: list[MemoryRecord] = field(default_factory=list)


@dataclass(slots=True)
class EventIngestResult:
    accepted_ids: list[str] = field(default_factory=list)
    deduplicated_ids: list[str] = field(default_factory=list)
    invalidated_fact_ids: list[str] = field(default_factory=list)


@dataclass(slots=True)
class CandidateOption:
    option_id: str
    title: str
    category: str
    summary: str
    score: float
    feasible: bool
    missing_prerequisites: list[str] = field(default_factory=list)
    evidence_ids: list[str] = field(default_factory=list)
    risks: list[str] = field(default_factory=list)
    reconsider_when: list[str] = field(default_factory=list)
    rejected_reason: str | None = None


@dataclass(slots=True)
class PlanningContext:
    save_id: str
    player_uuid: str
    session_id: str
    player_intent: str
    active_constraints: list[str] = field(default_factory=list)
    retrieved_memory: RetrievedMemory = field(default_factory=RetrievedMemory)
    evidence: list[EvidenceRef] = field(default_factory=list)
    candidates: list[CandidateOption] = field(default_factory=list)
    recommended_option: CandidateOption | None = None
    alternative_option: CandidateOption | None = None
    missing_facts: list[str] = field(default_factory=list)
    recommended_tools: list[str] = field(default_factory=list)
    required_skills: list[str] = field(default_factory=list)
    silent_mode: bool = False
    detail_requested: bool = False
    is_disagreement: bool = False
    is_acceptance: bool = False
    is_deferral: bool = False


@dataclass(slots=True)
class DraftModelOutput:
    dialogue: str
    overhead_bubble: str | None = None
    proposed_action: AllowedAction | None = None
    proposed_goal_changes: list[GoalChangeProposal] = field(default_factory=list)
    cited_evidence_ids: list[str] = field(default_factory=list)
    missing_facts: list[str] = field(default_factory=list)
    reconsider_when: list[str] = field(default_factory=list)
    usage: UsageStats | None = None
    choose_silence: bool = False


@dataclass(slots=True)
class InitiativeDecision:
    should_speak: bool
    reason: str
    trigger_event_id: str | None = None
    suggested_topic: str | None = None
    evidence: list[EvidenceRef] = field(default_factory=list)


@runtime_checkable
class ProviderPort(Protocol):
    @property
    def mode(self) -> Literal["live", "fake"]: ...

    @property
    def provider_name(self) -> str: ...

    async def complete(
        self,
        messages: list[ProviderMessage],
        tools: list[ToolSpec],
        *,
        timeout_s: float,
        max_output_tokens: int,
        cancel_event: asyncio.Event | None = None,
    ) -> ProviderResponse: ...


@runtime_checkable
class ToolRegistryPort(Protocol):
    async def startup(self) -> None: ...

    async def shutdown(self) -> None: ...

    def list_tools(self) -> list[ToolSpec]: ...

    def status(self) -> dict[str, Any]: ...

    async def invoke(
        self,
        tool_name: str,
        arguments: dict[str, Any],
        *,
        snapshot: WorldSnapshot | None = None,
        timeout_s: float = 10.0,
    ) -> ToolResult: ...


@runtime_checkable
class MemoryStorePort(Protocol):
    def initialize(self) -> None: ...

    def record_events(self, events: list[GameEvent]) -> EventIngestResult: ...

    def record_snapshot_facts(self, snapshot: WorldSnapshot) -> list[EvidenceRef]: ...

    def retrieve_context(
        self,
        save_id: str,
        player_uuid: str,
        query: str,
        *,
        snapshot: WorldSnapshot | None = None,
        limit: int = 12,
    ) -> RetrievedMemory: ...

    def upsert_goal(
        self,
        save_id: str,
        player_uuid: str,
        title: str,
        status: GoalStatus,
        reason: str,
        *,
        goal_id: str | None = None,
        constraints: list[str] | None = None,
        evidence_ids: list[str] | None = None,
    ) -> str: ...

    def record_preference(
        self,
        save_id: str,
        player_uuid: str,
        key: str,
        value: str,
        provenance: str = "player_input",
    ) -> str: ...

    def record_recommendation(
        self,
        save_id: str,
        player_uuid: str,
        request_id: str,
        summary: str,
        evidence_ids: list[str],
        missing_facts: list[str],
        reconsider_when: list[str],
    ) -> str: ...

    def get_silent_mode(self, save_id: str, player_uuid: str) -> bool: ...

    def set_silent_mode(self, save_id: str, player_uuid: str, silent: bool) -> None: ...

    def export_world(self, save_id: str, player_uuid: str) -> dict[str, Any]: ...

    def reset_world(
        self,
        save_id: str,
        player_uuid: str,
        *,
        confirm: bool,
        confirm_save_id: str,
    ) -> dict[str, int]: ...

    def close(self) -> None: ...


@runtime_checkable
class PlannerPort(Protocol):
    def prepare_turn(
        self,
        request: PlayerMessageRequest,
        memory_store: MemoryStorePort,
        *,
        tool_results: list[ToolResult] | None = None,
    ) -> PlanningContext: ...

    def validate_and_commit_turn(
        self,
        request: PlayerMessageRequest,
        planning_ctx: PlanningContext,
        draft: DraftModelOutput,
        tool_results: list[ToolResult],
        memory_store: MemoryStorePort,
        *,
        runtime_mode: Literal["live", "fake", "offline_fallback"],
    ) -> CompanionReplyResponse: ...

    def evaluate_initiative(
        self,
        events: list[GameEvent],
        snapshot: WorldSnapshot | None,
        memory_store: MemoryStorePort,
        *,
        initiative_enabled: bool,
        cooldown_s: int,
        max_calls_per_session: int,
    ) -> InitiativeDecision: ...
