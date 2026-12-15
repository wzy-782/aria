"""Local initiative gate controlling opt-in proactive companion turns."""

from __future__ import annotations

import re
from typing import Any

from aria.planning.sanitization import (
    detect_injection_attempt,
    make_evidence_id,
    sanitize_untrusted_text,
)
from aria.shared.ports import InitiativeDecision, MemoryRecord, MemoryStorePort
from aria.shared.schemas import (
    EventImportance,
    EventType,
    EvidenceRef,
    EvidenceSource,
    GameEvent,
    GoalStatus,
    WorldSnapshot,
)

_TOKEN_RE = re.compile(r"[a-z0-9_]+|[\u4e00-\u9fff]{2,}", re.I)

_BILINGUAL_EQUIV: dict[str, tuple[str, ...]] = {
    "盾": ("shield", "iron", "planks"),
    "盾牌": ("shield", "iron", "planks"),
    "铁": ("iron", "iron_ingot"),
    "木板": ("planks", "oak_planks"),
    "面包": ("bread", "food"),
    "食物": ("food", "bread"),
    "补给": ("food", "bread"),
    "村庄": ("village", "villager", "trade"),
    "交易": ("trade", "emerald", "villager"),
    "护甲": ("armor", "chestplate"),
    "胸甲": ("chestplate", "armor"),
    "塔": ("tower", "ruin"),
    "遗迹": ("ruin", "tower"),
    "遗物": ("relic", "artifact"),
}


def _extract_topic_tokens(text: str) -> set[str]:
    lowered = text.lower()
    tokens: set[str] = set()
    for m in _TOKEN_RE.findall(lowered):
        tokens.add(m)
        if "_" in m:
            tokens.update(part for part in m.split("_") if len(part) >= 3)
        if m and "\u4e00" <= m[0] <= "\u9fff":
            for i in range(len(m) - 1):
                tokens.add(m[i : i + 2])
    expanded = set(tokens)
    for zh, aliases in _BILINGUAL_EQUIV.items():
        if zh in lowered:
            expanded.update(aliases)
    return expanded


def _event_text(event: GameEvent) -> str:
    parts = [event.summary, event.dedup_key, event.event_type.value]
    for k in ("item_id", "label", "name", "cause", "villager_profession"):
        v = event.payload.get(k)
        if isinstance(v, str) and v:
            parts.append(v)
    return " ".join(parts)


def _matches_goal(event: GameEvent, goal: MemoryRecord) -> bool:
    ev_tokens = _extract_topic_tokens(_event_text(event))
    goal_text = " ".join(
        [
            goal.summary,
            str(goal.metadata.get("reason", "")),
            " ".join(str(c) for c in goal.metadata.get("constraints", [])),
        ]
    )
    goal_tokens = _extract_topic_tokens(goal_text)
    if not ev_tokens or not goal_tokens:
        return False
    # Ignore ultra-generic filler tokens.
    generic = {"pickup", "event", "minecraft", "overworld", "location", "discovery", "player"}
    meaningful = (ev_tokens & goal_tokens) - generic
    return len(meaningful) > 0


class InitiativeGate:
    """Strictly local event filter enforcing zero-idle-call default, mute, cooldown, and call caps."""

    def __init__(self) -> None:
        # Scoped fallback tracker only used if a custom MemoryStorePort test double lacks state methods.
        self._fallback_state: dict[tuple[str, str, str], dict[str, Any]] = {}

    def _get_state(
        self,
        memory_store: MemoryStorePort,
        save_id: str,
        player_uuid: str,
        session_id: str,
    ) -> dict[str, Any]:
        getter = getattr(memory_store, "get_initiative_state", None)
        if callable(getter):
            return getter(save_id, player_uuid, session_id)
        key = (save_id, player_uuid, session_id)
        return self._fallback_state.setdefault(
            key,
            {
                "silent_mode": memory_store.get_silent_mode(save_id, player_uuid),
                "last_initiative_ms": 0,
                "session_calls": 0,
                "seen_keys": [],
            },
        )

    def _record_spoken(
        self,
        memory_store: MemoryStorePort,
        save_id: str,
        player_uuid: str,
        session_id: str,
        timestamp_ms: int,
        trigger_key: str,
    ) -> None:
        recorder = getattr(memory_store, "record_initiative_spoken", None)
        if callable(recorder):
            recorder(save_id, player_uuid, session_id, timestamp_ms, trigger_key)
            return
        state = self._get_state(memory_store, save_id, player_uuid, session_id)
        state["last_initiative_ms"] = timestamp_ms
        state["session_calls"] = int(state["session_calls"]) + 1
        seen: list[str] = state["seen_keys"]
        if trigger_key not in seen:
            seen.append(trigger_key)

    def evaluate(
        self,
        events: list[GameEvent],
        snapshot: WorldSnapshot | None,
        memory_store: MemoryStorePort,
        *,
        initiative_enabled: bool,
        cooldown_s: int,
        max_calls_per_session: int,
    ) -> InitiativeDecision:
        # 1) Default zero background cloud calls when disabled.
        if not initiative_enabled:
            return InitiativeDecision(should_speak=False, reason="initiative_disabled")

        if not events:
            return InitiativeDecision(should_speak=False, reason="no_events")

        first = events[0]
        save_id = first.save_id
        player_uuid = first.player_uuid
        session_id = first.session_id

        # 2) Respect silent mode ("先别主动说话").
        if memory_store.get_silent_mode(save_id, player_uuid):
            return InitiativeDecision(should_speak=False, reason="silent_mode_active")

        # 3) Quiet periods during combat or open screens.
        if snapshot is not None:
            if snapshot.player_state.in_combat:
                return InitiativeDecision(should_speak=False, reason="player_in_combat")
            if snapshot.player_state.in_screen:
                return InitiativeDecision(should_speak=False, reason="player_in_screen")

        # 4) Enforce strict per-session call cap.
        state = self._get_state(memory_store, save_id, player_uuid, session_id)
        if max_calls_per_session <= 0 or int(state["session_calls"]) >= max_calls_per_session:
            return InitiativeDecision(should_speak=False, reason="session_call_cap_reached")

        # 5) Enforce cooldown using deterministic event timestamps.
        now_ts = max(ev.timestamp_ms for ev in events)
        last_ms = int(state["last_initiative_ms"])
        if last_ms > 0 and cooldown_s > 0 and (now_ts - last_ms) < cooldown_s * 1000:
            return InitiativeDecision(should_speak=False, reason="cooldown_active")

        # 6) Retrieve accepted and rejected goals for this save only.
        get_goals = getattr(memory_store, "get_goals", None)
        if callable(get_goals):
            accepted_goals = get_goals(
                save_id, player_uuid, statuses={GoalStatus.ACCEPTED.value}
            )
            rejected_goals = get_goals(
                save_id, player_uuid, statuses={GoalStatus.REJECTED.value}
            )
        else:
            retrieved = memory_store.retrieve_context(save_id, player_uuid, "", snapshot=snapshot, limit=12)
            accepted_goals = [g for g in retrieved.goals if g.status == GoalStatus.ACCEPTED.value]
            rejected_goals = [g for g in retrieved.goals if g.status == GoalStatus.REJECTED.value]

        seen_keys = set(state.get("seen_keys", []))
        batch_seen: set[str] = set()
        saw_duplicate_only = True
        saw_rejected_match = False

        # Prefer highest-importance triggering candidate in the batch.
        selected_event: GameEvent | None = None
        selected_reason = ""
        selected_topic = ""
        selected_goal: MemoryRecord | None = None

        for ev in events:
            # Scope guard: never mix events from another save/player.
            if ev.save_id != save_id or ev.player_uuid != player_uuid:
                continue
            if ev.dedup_key in seen_keys or ev.dedup_key in batch_seen:
                continue
            batch_seen.add(ev.dedup_key)
            saw_duplicate_only = False

            # Never trigger on prompt-injection text.
            if detect_injection_attempt(ev.summary):
                continue

            # Never trigger on routine low-importance events or routine pickups.
            if ev.importance == EventImportance.LOW:
                continue

            # Serious setback / hazard: DEATH or RESOURCE_LOSS.
            if ev.event_type in (EventType.DEATH, EventType.RESOURCE_LOSS):
                affected_goal = next((g for g in accepted_goals if _matches_goal(ev, g)), None)
                if affected_goal is None and accepted_goals:
                    affected_goal = accepted_goals[0]
                selected_event = ev
                selected_goal = affected_goal
                selected_reason = f"serious_hazard:{ev.event_type.value}"
                selected_topic = (
                    f"发生{ev.event_type.value}，需要重新评估物资与当前计划"
                    if affected_goal is None
                    else f"发生{ev.event_type.value}，可能影响已接受目标「{affected_goal.summary}」"
                )
                break

            # Non-hazard events require HIGH importance AND must materially affect an accepted goal.
            if ev.importance != EventImportance.HIGH:
                continue

            matched_accepted = next((g for g in accepted_goals if _matches_goal(ev, g)), None)
            if matched_accepted is not None:
                selected_event = ev
                selected_goal = matched_accepted
                selected_reason = f"affects_accepted_goal:{matched_accepted.record_id}"
                selected_topic = f"新事件与已接受目标「{matched_accepted.summary}」直接相关"
                break

            # Track if event only relates to previously rejected advice so we explicitly suppress it.
            if any(_matches_goal(ev, rg) for rg in rejected_goals):
                saw_rejected_match = True

        if selected_event is None:
            if saw_duplicate_only:
                return InitiativeDecision(should_speak=False, reason="duplicate_event_suppressed")
            if saw_rejected_match:
                return InitiativeDecision(should_speak=False, reason="matches_rejected_goal_suppressed")
            return InitiativeDecision(should_speak=False, reason="no_material_goal_or_hazard_trigger")

        # Record spoken state to enforce cooldown, dedup, and session cap.
        self._record_spoken(
            memory_store,
            save_id,
            player_uuid,
            session_id,
            now_ts,
            selected_event.dedup_key,
        )

        safe_summary = sanitize_untrusted_text(selected_event.summary, max_len=200).text
        evidence = [
            EvidenceRef(
                evidence_id=make_evidence_id("evt", selected_event.dedup_key),
                source=EvidenceSource.MEMORY,
                fact=safe_summary,
                freshness_ms=0,
                verified=True,
            )
        ]
        if selected_goal is not None:
            evidence.append(
                EvidenceRef(
                    evidence_id=make_evidence_id("goal", selected_goal.record_id),
                    source=EvidenceSource.MEMORY,
                    fact=f"accepted goal: {selected_goal.summary}",
                    freshness_ms=max(0, now_ts - selected_goal.timestamp_ms),
                    verified=True,
                )
            )

        return InitiativeDecision(
            should_speak=True,
            reason=selected_reason,
            trigger_event_id=selected_event.event_id,
            suggested_topic=selected_topic,
            evidence=evidence,
        )


def evaluate_initiative(
    events: list[GameEvent],
    snapshot: WorldSnapshot | None,
    memory_store: MemoryStorePort,
    *,
    initiative_enabled: bool,
    cooldown_s: int,
    max_calls_per_session: int,
) -> InitiativeDecision:
    """Functional wrapper around InitiativeGate for callers preferring stateless invocation."""
    return InitiativeGate().evaluate(
        events,
        snapshot,
        memory_store,
        initiative_enabled=initiative_enabled,
        cooldown_s=cooldown_s,
        max_calls_per_session=max_calls_per_session,
    )
