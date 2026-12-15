"""Explicit in-memory test doubles for PLAN and TOOLS ports used by BE unit/component tests."""

from __future__ import annotations

import asyncio
import json
from pathlib import Path
from typing import Any, Literal

from aria.shared.ports import (
    CandidateOption,
    DraftModelOutput,
    EventIngestResult,
    InitiativeDecision,
    MemoryRecord,
    PlanningContext,
    RetrievedMemory,
)
from aria.shared.schemas import (
    AllowedAction,
    AllowedActionType,
    CompanionReplyResponse,
    EvidenceRef,
    EvidenceSource,
    GameEvent,
    GoalStatus,
    PlayerMessageRequest,
    ReplyStatus,
    RuntimeMode,
    ToolResult,
    ToolSpec,
    WorldSnapshot,
    new_id,
)

REPO_ROOT = Path(__file__).resolve().parents[3]
FIXTURES_DIR = REPO_ROOT / "contracts" / "fixtures"


def load_fixture(name: str) -> dict[str, Any]:
    return json.loads((FIXTURES_DIR / name).read_text(encoding="utf-8"))


def make_sample_request(
    *,
    message: str = "我们接下来干嘛？",
    request_id: str | None = None,
    session_id: str = "sess-be-test-001",
    save_id: str = "save-be-test-001",
    player_uuid: str = "11111111-2222-3333-4444-555555555555",
    **extra: Any,
) -> PlayerMessageRequest:
    data = load_fixture("chinese_dialogue_roundtrip.json")["request"]
    data["message"] = message
    data["request_id"] = request_id or new_id()
    data["session_id"] = session_id
    data["save_id"] = save_id
    data["player_uuid"] = player_uuid
    data["snapshot"]["session_id"] = session_id
    data["snapshot"]["save_id"] = save_id
    data["snapshot"]["player_uuid"] = player_uuid
    data.update(extra)
    return PlayerMessageRequest.model_validate(data)


class InMemoryStoreDouble:
    """Explicit test double for MemoryStorePort with save/player isolation and lifecycle tracking."""

    def __init__(self) -> None:
        self.initialized = False
        self.closed = False
        self.events_by_scope: dict[tuple[str, str], list[GameEvent]] = {}
        self.dedup_keys_by_scope: dict[tuple[str, str], set[str]] = {}
        self.goals_by_scope: dict[tuple[str, str], list[MemoryRecord]] = {}
        self.preferences_by_scope: dict[tuple[str, str], dict[str, str]] = {}
        self.recommendations_by_scope: dict[tuple[str, str], list[MemoryRecord]] = {}
        self.silent_by_scope: dict[tuple[str, str], bool] = {}

    def initialize(self) -> None:
        self.initialized = True

    def close(self) -> None:
        self.closed = True

    def record_events(self, events: list[GameEvent]) -> EventIngestResult:
        accepted: list[str] = []
        deduped: list[str] = []
        for ev in events:
            scope = (ev.save_id, ev.player_uuid)
            seen = self.dedup_keys_by_scope.setdefault(scope, set())
            if ev.dedup_key in seen:
                deduped.append(ev.event_id)
                continue
            seen.add(ev.dedup_key)
            self.events_by_scope.setdefault(scope, []).append(ev)
            accepted.append(ev.event_id)
        return EventIngestResult(accepted_ids=accepted, deduplicated_ids=deduped)

    def record_snapshot_facts(self, snapshot: WorldSnapshot) -> list[EvidenceRef]:
        refs: list[EvidenceRef] = []
        for item in snapshot.inventory[:6]:
            refs.append(
                EvidenceRef(
                    evidence_id=f"ev-inv-{item.item_id.split(':')[-1]}",
                    source=EvidenceSource.SNAPSHOT,
                    fact=f"carried {item.item_id} x{item.count}",
                    freshness_ms=0,
                    verified=True,
                )
            )
        return refs

    def retrieve_context(
        self,
        save_id: str,
        player_uuid: str,
        query: str,
        *,
        snapshot: WorldSnapshot | None = None,
        limit: int = 12,
    ) -> RetrievedMemory:
        del query, snapshot
        scope = (save_id, player_uuid)
        episodes = [
            MemoryRecord(
                record_id=ev.event_id,
                kind="episode",
                summary=ev.summary,
                provenance=ev.provenance,
                timestamp_ms=ev.timestamp_ms,
            )
            for ev in self.events_by_scope.get(scope, [])[-limit:]
        ]
        goals = list(self.goals_by_scope.get(scope, []))[-limit:]
        prefs = [
            MemoryRecord(
                record_id=f"pref-{k}",
                kind="preference",
                summary=f"{k}={v}",
                provenance="player_input",
                timestamp_ms=0,
            )
            for k, v in self.preferences_by_scope.get(scope, {}).items()
        ]
        recs = list(self.recommendations_by_scope.get(scope, []))[-limit:]
        return RetrievedMemory(
            episodes=episodes,
            facts=[],
            preferences=prefs,
            goals=goals,
            recent_recommendations=recs,
        )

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
    ) -> str:
        gid = goal_id or new_id()
        scope = (save_id, player_uuid)
        self.goals_by_scope.setdefault(scope, []).append(
            MemoryRecord(
                record_id=gid,
                kind="goal",
                summary=f"{title}: {reason}",
                provenance="planner",
                timestamp_ms=0,
                status=status.value,
                metadata={"constraints": constraints or [], "evidence_ids": evidence_ids or []},
            )
        )
        return gid

    def record_preference(
        self,
        save_id: str,
        player_uuid: str,
        key: str,
        value: str,
        provenance: str = "player_input",
    ) -> str:
        del provenance
        self.preferences_by_scope.setdefault((save_id, player_uuid), {})[key] = value
        return f"pref-{key}"

    def record_recommendation(
        self,
        save_id: str,
        player_uuid: str,
        request_id: str,
        summary: str,
        evidence_ids: list[str],
        missing_facts: list[str],
        reconsider_when: list[str],
    ) -> str:
        scope = (save_id, player_uuid)
        self.recommendations_by_scope.setdefault(scope, []).append(
            MemoryRecord(
                record_id=request_id,
                kind="recommendation",
                summary=summary,
                provenance="planner",
                timestamp_ms=0,
                metadata={
                    "evidence_ids": evidence_ids,
                    "missing_facts": missing_facts,
                    "reconsider_when": reconsider_when,
                },
            )
        )
        return request_id

    def get_silent_mode(self, save_id: str, player_uuid: str) -> bool:
        return self.silent_by_scope.get((save_id, player_uuid), False)

    def set_silent_mode(self, save_id: str, player_uuid: str, silent: bool) -> None:
        self.silent_by_scope[(save_id, player_uuid)] = bool(silent)

    def export_world(self, save_id: str, player_uuid: str) -> dict[str, Any]:
        scope = (save_id, player_uuid)
        return {
            "save_id": save_id,
            "player_uuid": player_uuid,
            "silent_mode": self.get_silent_mode(save_id, player_uuid),
            "events": [ev.model_dump() for ev in self.events_by_scope.get(scope, [])],
            "goals": [g.summary for g in self.goals_by_scope.get(scope, [])],
            "preferences": dict(self.preferences_by_scope.get(scope, {})),
            "recommendations": [r.summary for r in self.recommendations_by_scope.get(scope, [])],
        }

    def reset_world(
        self,
        save_id: str,
        player_uuid: str,
        *,
        confirm: bool,
        confirm_save_id: str,
    ) -> dict[str, int]:
        if not confirm or confirm_save_id != save_id:
            raise ValueError("Confirmation required.")
        scope = (save_id, player_uuid)
        counts = {
            "events": len(self.events_by_scope.pop(scope, [])),
            "goals": len(self.goals_by_scope.pop(scope, [])),
            "preferences": len(self.preferences_by_scope.pop(scope, {})),
            "recommendations": len(self.recommendations_by_scope.pop(scope, [])),
        }
        self.dedup_keys_by_scope.pop(scope, None)
        self.silent_by_scope.pop(scope, None)
        return counts


class StubPlannerDouble:
    """Explicit test double for PlannerPort tracking prepare/commit/initiative calls."""

    def __init__(
        self,
        *,
        recommended_tools: list[str] | None = None,
        recommended_option: CandidateOption | None = None,
        initiative_decision: InitiativeDecision | None = None,
    ) -> None:
        self.recommended_tools = list(recommended_tools or [])
        self.recommended_option = recommended_option
        self.initiative_decision = initiative_decision
        self.prepare_calls: list[tuple[str, int]] = []
        self.commit_calls: list[tuple[str, DraftModelOutput]] = []
        self.initiative_calls: int = 0

    def prepare_turn(
        self,
        request: PlayerMessageRequest,
        memory_store: Any,
        *,
        tool_results: list[ToolResult] | None = None,
    ) -> PlanningContext:
        self.prepare_calls.append((request.request_id, len(tool_results or [])))
        evidence = memory_store.record_snapshot_facts(request.snapshot)
        for tr in tool_results or []:
            evidence.extend(tr.evidence)
        retrieved = memory_store.retrieve_context(
            request.save_id, request.player_uuid, request.message, snapshot=request.snapshot
        )
        return PlanningContext(
            save_id=request.save_id,
            player_uuid=request.player_uuid,
            session_id=request.session_id,
            player_intent="planning",
            retrieved_memory=retrieved,
            evidence=evidence,
            candidates=[self.recommended_option] if self.recommended_option else [],
            recommended_option=self.recommended_option,
            recommended_tools=list(self.recommended_tools),
            required_skills=["equipment", "exploration"],
            silent_mode=memory_store.get_silent_mode(request.save_id, request.player_uuid),
            detail_requested=request.detail_requested,
        )

    def validate_and_commit_turn(
        self,
        request: PlayerMessageRequest,
        planning_ctx: PlanningContext,
        draft: DraftModelOutput,
        tool_results: list[ToolResult],
        memory_store: Any,
        *,
        runtime_mode: Literal["live", "fake", "offline_fallback"],
    ) -> CompanionReplyResponse:
        self.commit_calls.append((request.request_id, draft))
        all_evidence = list(planning_ctx.evidence)
        known_ids = {ev.evidence_id for ev in all_evidence}
        for tr in tool_results:
            for ev in tr.evidence:
                if ev.evidence_id not in known_ids:
                    all_evidence.append(ev)
                    known_ids.add(ev.evidence_id)

        cited = [ev for ev in all_evidence if ev.evidence_id in set(draft.cited_evidence_ids)] or all_evidence[:4]
        for prop in draft.proposed_goal_changes:
            memory_store.upsert_goal(
                request.save_id,
                request.player_uuid,
                prop.title,
                prop.target_status,
                prop.reason,
                goal_id=prop.goal_id,
                constraints=prop.constraints,
                evidence_ids=prop.evidence_ids,
            )
        if draft.dialogue:
            memory_store.record_recommendation(
                request.save_id,
                request.player_uuid,
                request.request_id,
                draft.dialogue[:200],
                [ev.evidence_id for ev in cited],
                list(draft.missing_facts),
                list(draft.reconsider_when),
            )

        status = ReplyStatus.SILENT if draft.choose_silence else ReplyStatus.OK
        return CompanionReplyResponse(
            request_id=request.request_id,
            session_id=request.session_id,
            save_id=request.save_id,
            player_uuid=request.player_uuid,
            status=status,
            speaker="Aria",
            dialogue="" if draft.choose_silence else draft.dialogue,
            overhead_bubble=None if draft.choose_silence else draft.overhead_bubble,
            action=draft.proposed_action or AllowedAction(type=AllowedActionType.NONE),
            proposed_goal_changes=list(draft.proposed_goal_changes),
            evidence=cited,
            missing_facts=list(draft.missing_facts),
            reconsider_when=list(draft.reconsider_when),
            mode=RuntimeMode(runtime_mode),
            usage=draft.usage,
        )

    def evaluate_initiative(
        self,
        events: list[GameEvent],
        snapshot: WorldSnapshot | None,
        memory_store: Any,
        *,
        initiative_enabled: bool,
        cooldown_s: int,
        max_calls_per_session: int,
    ) -> InitiativeDecision:
        del events, snapshot, memory_store, cooldown_s, max_calls_per_session
        self.initiative_calls += 1
        if not initiative_enabled:
            return InitiativeDecision(should_speak=False, reason="initiative_disabled")
        if self.initiative_decision is not None:
            return self.initiative_decision
        return InitiativeDecision(should_speak=False, reason="no_trigger")


class StubToolRegistryDouble:
    """Explicit test double for ToolRegistryPort supporting custom handlers & lifecycle tracking."""

    def __init__(
        self,
        specs: list[ToolSpec] | None = None,
        handlers: dict[str, Any] | None = None,
    ) -> None:
        self.started = False
        self.shutdown_called = False
        self._specs = specs or [
            ToolSpec(
                name="lookup_recipe",
                description="Inspect live crafting recipe for an item_id",
                parameters_schema={
                    "type": "object",
                    "properties": {"item_id": {"type": "string"}},
                    "required": ["item_id"],
                },
                read_only=True,
            ),
            ToolSpec(
                name="inspect_item",
                description="Inspect item attributes and metadata",
                parameters_schema={
                    "type": "object",
                    "properties": {"item_id": {"type": "string"}},
                    "required": ["item_id"],
                },
                read_only=True,
            ),
        ]
        self._handlers = handlers or {}
        self.invocations: list[tuple[str, dict[str, Any]]] = []

    async def startup(self) -> None:
        self.started = True

    async def shutdown(self) -> None:
        self.shutdown_called = True

    def list_tools(self) -> list[ToolSpec]:
        return list(self._specs)

    def status(self) -> dict[str, Any]:
        return {"connected": False, "mode": "test_double", "tools": [s.name for s in self._specs]}

    async def invoke(
        self,
        tool_name: str,
        arguments: dict[str, Any],
        *,
        snapshot: WorldSnapshot | None = None,
        timeout_s: float = 10.0,
    ) -> ToolResult:
        del timeout_s
        self.invocations.append((tool_name, dict(arguments)))
        if tool_name in self._handlers:
            handler = self._handlers[tool_name]
            res = handler(arguments, snapshot)
            if asyncio.iscoroutine(res):
                return await res
            return res

        item_id = str(arguments.get("item_id") or "minecraft:shield")
        if tool_name == "lookup_recipe":
            return ToolResult(
                tool_name=tool_name,
                available=True,
                source=EvidenceSource.MCINSIGHT,
                freshness_ms=100,
                data={
                    "recipe": {
                        "recipe_id": f"pack:{item_id.split(':')[-1]}",
                        "output_item_id": item_id,
                        "overrides_vanilla": True,
                        "ingredients": [
                            {"item_id": "minecraft:iron_ingot", "count": 2},
                            {"item_id": "minecraft:oak_planks", "count": 6},
                        ],
                    }
                },
                evidence=[
                    EvidenceRef(
                        evidence_id="ev-tool-recipe-shield",
                        source=EvidenceSource.MCINSIGHT,
                        fact=f"{item_id} live recipe requires iron_ingot x2 + oak_planks x6",
                        freshness_ms=100,
                        verified=True,
                    )
                ],
            )
        return ToolResult(
            tool_name=tool_name,
            available=True,
            source=EvidenceSource.MC_FALLBACK,
            freshness_ms=50,
            data={"item_id": item_id, "verified": True},
            evidence=[
                EvidenceRef(
                    evidence_id=f"ev-tool-{tool_name}",
                    source=EvidenceSource.MC_FALLBACK,
                    fact=f"inspected {item_id}",
                    freshness_ms=50,
                    verified=True,
                )
            ],
        )
