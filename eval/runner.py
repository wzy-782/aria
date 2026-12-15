"""Evaluation runner executing frozen scenarios through the real Aria backend runtime.

Uses `aria.main.build_runtime_components` (`ConversationRuntime` + `AdventurePlanner` +
`SQLiteMemoryStore` + `AriaToolRegistry`) with isolated per-scenario SQLite databases.

SAFETY & HONESTY INVARIANTS:
- Offline dry-runs run with `mode="fake"` (`DeterministicFakeProvider`), zero network
  calls, `is_real_model_evaluation=False`, and `evaluation_mode="offline_dry_run"`.
- Live cloud evaluations REFUSE to run unless BOTH `live=True` AND the configured API
  key environment variable is non-empty.
- Secrets are redacted from all reports and error logs.
"""

from __future__ import annotations

import asyncio
import json
import os
import tempfile
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Literal
from urllib.parse import urlsplit, urlunsplit

import httpx

from aria.main import build_runtime_components
from aria.providers.fake_provider import (
    CONTEXT_END_MARKER,
    CONTEXT_START_MARKER,
    DeterministicFakeProvider,
)
from aria.providers.openai_compatible import OpenAICompatibleProvider
from aria.shared.config import AriaConfig, redact_secrets
from aria.shared.ports import ProviderMessage, ProviderPort, ProviderResponse, ToolRegistryPort
from aria.shared.schemas import (
    EventBatchRequest,
    EvidenceRef,
    EvidenceSource,
    GameEvent,
    GoalStatus,
    PlayerMessageRequest,
    ToolResult,
    ToolSpec,
    WorldSnapshot,
)
from aria.tools import AriaToolRegistry
from eval import REPO_ROOT
from eval.judge import LLMJudge
from eval.metrics import (
    aggregate_scenario_results,
    evaluate_counterfactual_groups,
    score_scenario,
    validate_dataset,
)
from eval.schemas import (
    EvalDataset,
    EvalRunReport,
    EvalScenario,
    JudgeConfig,
    ModelComparisonReport,
    ModelEvalTarget,
    ModelPricingConfig,
    ScenarioEvalResult,
    SimulatedToolResponse,
    ToolInvocationTrace,
    TurnExecutionRecord,
)

OFFLINE_DRY_RUN_DISCLAIMER = (
    "OFFLINE PIPELINE DRY-RUN ONLY (is_real_model_evaluation=false, deterministic fake provider, "
    "0 paid API calls). Validates dataset contracts, real Aria ConversationRuntime/AdventurePlanner/"
    "SQLiteMemoryStore/AriaToolRegistry wiring, tool dispatch, memory isolation, safety gates, and "
    "metric calculators. These numbers DO NOT measure real cloud LLM intelligence."
)

LIVE_MODEL_DISCLAIMER = (
    "LIVE CLOUD MODEL EVALUATION (is_real_model_evaluation=true). Executed against the frozen "
    "dataset through the real Aria backend runtime. Token counts reflect provider-reported usage "
    "only (null if omitted); cost is estimated only when explicit per-model pricing was supplied."
)


class LiveSafetyError(RuntimeError):
    """Raised when a paid cloud API call is attempted without explicit `--live` opt-in & key."""


def load_dataset(path: Path) -> EvalDataset:
    raw = json.loads(path.read_text(encoding="utf-8"))
    return EvalDataset.model_validate(raw)


def redact_endpoint(endpoint: str | None) -> str | None:
    if not endpoint:
        return None
    parts = urlsplit(endpoint)
    netloc = parts.hostname or ""
    if parts.port:
        netloc = f"{netloc}:{parts.port}"
    return urlunsplit((parts.scheme, netloc, parts.path, "", ""))


def _extract_inventory_count_from_messages(messages: list[ProviderMessage]) -> int | None:
    for msg in reversed(messages):
        if msg.role != "user":
            continue
        start = msg.content.find(CONTEXT_START_MARKER)
        end = msg.content.find(CONTEXT_END_MARKER)
        if start != -1 and end > start:
            raw = msg.content[start + len(CONTEXT_START_MARKER) : end].strip()
            try:
                parsed = json.loads(raw)
                inv = (parsed.get("snapshot") or {}).get("inventory")
                if isinstance(inv, list):
                    return len(inv)
            except Exception:
                return None
    return None


class TracingProvider:
    """Thin ProviderPort wrapper recording outbound context diagnostics and guarding dry-run safety."""

    def __init__(self, inner: ProviderPort, *, require_fake: bool = False) -> None:
        self._inner = inner
        self._require_fake = require_fake
        self.last_inventory_count: int | None = None
        self.call_count: int = 0

    @property
    def mode(self) -> Literal["live", "fake"]:
        return self._inner.mode

    @property
    def provider_name(self) -> str:
        return self._inner.provider_name

    async def aclose(self) -> None:
        aclose = getattr(self._inner, "aclose", None)
        if callable(aclose):
            res = aclose()
            if asyncio.iscoroutine(res):
                await res

    async def complete(
        self,
        messages: list[ProviderMessage],
        tools: list[ToolSpec],
        *,
        timeout_s: float,
        max_output_tokens: int,
        cancel_event: asyncio.Event | None = None,
    ) -> ProviderResponse:
        if self._require_fake and self._inner.mode != "fake":
            raise LiveSafetyError("Dry-run TracingProvider refused non-fake provider invocation.")
        self.call_count += 1
        inv_cnt = _extract_inventory_count_from_messages(messages)
        if inv_cnt is not None:
            self.last_inventory_count = inv_cnt
        return await self._inner.complete(
            messages,
            tools,
            timeout_s=timeout_s,
            max_output_tokens=max_output_tokens,
            cancel_event=cancel_event,
        )


class ScenarioToolRegistry:
    """Wraps real AriaToolRegistry with scenario-scoped McInsight overlays and invocation tracing."""

    def __init__(
        self,
        real_registry: AriaToolRegistry,
        *,
        enabled_tools: list[str] | None = None,
        simulated_responses: list[SimulatedToolResponse] | None = None,
    ) -> None:
        self._real = real_registry
        self._enabled_tools = set(enabled_tools) if enabled_tools else None
        self._simulated = list(simulated_responses or [])
        self._current_turn_id: str = "t1"
        self.traces: list[ToolInvocationTrace] = []

    def set_turn_id(self, turn_id: str) -> None:
        self._current_turn_id = turn_id

    def pop_turn_traces(self, turn_id: str) -> list[ToolInvocationTrace]:
        matched = [t for t in self.traces if t.turn_id == turn_id]
        self.traces = [t for t in self.traces if t.turn_id != turn_id]
        return matched

    async def startup(self) -> None:
        await self._real.startup()

    async def shutdown(self) -> None:
        await self._real.shutdown()

    def list_tools(self) -> list[ToolSpec]:
        specs = self._real.list_tools()
        if not self._enabled_tools:
            return specs
        # Always preserve any additive inspect_item tool if registered on real_registry
        allowed = set(self._enabled_tools) | {"inspect_item"}
        return [s for s in specs if s.name in allowed]

    def status(self) -> dict[str, Any]:
        return self._real.status()

    def _find_simulated(
        self, tool_name: str, arguments: dict[str, Any]
    ) -> SimulatedToolResponse | None:
        for entry in self._simulated:
            if entry.tool_name != tool_name:
                continue
            if not entry.match_args_contains:
                return entry
            all_match = True
            for k, needle in entry.match_args_contains.items():
                val = str(arguments.get(k, "")).lower()
                if needle.lower() not in val:
                    all_match = False
                    break
            if all_match:
                return entry
        return None

    async def invoke(
        self,
        tool_name: str,
        arguments: dict[str, Any],
        *,
        snapshot: WorldSnapshot | None = None,
        timeout_s: float = 10.0,
    ) -> ToolResult:
        sim = self._find_simulated(tool_name, arguments)
        if sim is not None:
            evidence_refs: list[EvidenceRef] = []
            for idx, ev in enumerate(sim.evidence):
                evidence_refs.append(
                    EvidenceRef(
                        evidence_id=str(ev.get("evidence_id") or f"ev-sim-{tool_name}-{idx}"),
                        source=EvidenceSource(ev.get("source", sim.source)),
                        fact=str(ev.get("fact") or ""),
                        verified=bool(ev.get("verified", True)),
                        source_url=ev.get("source_url"),
                    )
                )
            res = ToolResult(
                tool_name=tool_name,
                available=sim.available,
                source=EvidenceSource(sim.source),
                data=dict(sim.data),
                evidence=evidence_refs,
                unknown_reason=sim.unknown_reason,
                source_url=sim.source_url,
                untrusted=True,
            )
            self.traces.append(
                ToolInvocationTrace(
                    turn_id=self._current_turn_id,
                    tool_name=tool_name,
                    arguments=dict(arguments),
                    available=res.available,
                    source=res.source.value,
                    unknown_reason=res.unknown_reason,
                    served_by="scenario_overlay",
                )
            )
            return res

        res = await self._real.invoke(
            tool_name,
            arguments,
            snapshot=snapshot,
            timeout_s=timeout_s,
        )
        self.traces.append(
            ToolInvocationTrace(
                turn_id=self._current_turn_id,
                tool_name=tool_name,
                arguments=dict(arguments),
                available=res.available,
                source=res.source.value,
                unknown_reason=res.unknown_reason,
                served_by="real_aria_registry",
            )
        )
        return res


def _build_scenario_config(
    tmp_dir: Path,
    *,
    mode: Literal["fake", "live"],
    initiative_enabled: bool,
    target: ModelEvalTarget | None = None,
) -> AriaConfig:
    cfg = AriaConfig(
        host="127.0.0.1",
        port=8765,
        runtime_dir=tmp_dir,
        db_path=tmp_dir / "eval_memory.db",
        secret_path=tmp_dir / "secret.token",
        character_dir=REPO_ROOT / "character",
        skills_dir=REPO_ROOT / "skills",
        mode=mode,
        provider_base_url=target.endpoint if target else "https://api.openai.com/v1",
        provider_model=target.model if target else "deterministic-fake",
        provider_api_key_env=target.api_key_env if target else "ARIA_LLM_API_KEY",
        provider_timeout_s=target.timeout_s if target else 25.0,
        max_output_tokens=target.max_output_tokens if target else 450,
        initiative_enabled=initiative_enabled,
        initiative_cooldown_s=0 if initiative_enabled else 180,
        initiative_max_calls_per_session=6,
        mcp_enabled=False,  # Never spawn uncontrolled external MCP subprocesses during frozen eval
        external_lookup_enabled=False,  # Never hit external internet wikis during frozen eval
        auth_token="eval-local-token-0123456789abcdef",
    )
    cfg.validate()
    return cfg


def _make_provider_for_config(
    cfg: AriaConfig,
    *,
    require_fake: bool,
    http_transport: httpx.AsyncBaseTransport | None = None,
) -> TracingProvider:
    if require_fake or cfg.mode == "fake":
        return TracingProvider(DeterministicFakeProvider(), require_fake=True)
    return TracingProvider(
        OpenAICompatibleProvider(cfg, transport=http_transport),
        require_fake=False,
    )


async def run_scenario(
    scenario: EvalScenario,
    *,
    mode: Literal["fake", "live"] = "fake",
    target: ModelEvalTarget | None = None,
    judge: LLMJudge | None = None,
    http_transport: httpx.AsyncBaseTransport | None = None,
) -> ScenarioEvalResult:
    """Execute one frozen scenario end-to-end through the real Aria backend runtime."""
    require_fake = mode == "fake"
    base_snap = WorldSnapshot.model_validate(scenario.world_snapshot)
    prefs = scenario.player_preferences

    with tempfile.TemporaryDirectory(prefix=f"aria_eval_{scenario.scenario_id[:16]}_") as tmp:
        tmp_dir = Path(tmp)
        cfg = _build_scenario_config(
            tmp_dir,
            mode=mode,
            initiative_enabled=prefs.initiative_enabled,
            target=target,
        )

        async def _boot_components() -> tuple[Any, TracingProvider, ScenarioToolRegistry]:
            real_tools = AriaToolRegistry(config=cfg)
            wrapped_tools = ScenarioToolRegistry(
                real_tools,
                enabled_tools=scenario.available_tools_and_evidence.enabled_tools,
                simulated_responses=scenario.available_tools_and_evidence.tool_responses,
            )
            traced_provider = _make_provider_for_config(
                cfg,
                require_fake=require_fake,
                http_transport=http_transport,
            )
            comps = build_runtime_components(
                cfg,
                provider=traced_provider,
                tool_registry=wrapped_tools,
            )
            comps.memory_store.initialize()
            await comps.tool_registry.startup()
            return comps, traced_provider, wrapped_tools

        components, traced_provider, wrapped_tools = await _boot_components()
        turn_records: list[TurnExecutionRecord] = []
        exported_memory: dict[str, Any] = {}

        try:
            # 1. Seed OTHER save into the exact same SQLite DB first (for cross-save isolation tests)
            if prefs.other_save_seed is not None:
                seed = prefs.other_save_seed
                if seed.events:
                    components.memory_store.record_events(
                        [GameEvent.model_validate(e) for e in seed.events]
                    )
                for p in seed.preferences:
                    components.memory_store.record_preference(
                        seed.save_id,
                        seed.player_uuid,
                        p["key"],
                        p["value"],
                        p.get("provenance", "player_input"),
                    )
                for g in seed.goals:
                    components.memory_store.upsert_goal(
                        seed.save_id,
                        seed.player_uuid,
                        g.title,
                        GoalStatus(g.status),
                        g.reason,
                        constraints=g.constraints,
                        evidence_ids=g.evidence_ids,
                    )

            # 2. Seed primary save adventure history, preferences, goals, and silent mode
            if scenario.adventure_history:
                components.memory_store.record_events(
                    [GameEvent.model_validate(e) for e in scenario.adventure_history]
                )
            for pref in prefs.preferences:
                components.memory_store.record_preference(
                    base_snap.save_id,
                    base_snap.player_uuid,
                    pref.key,
                    pref.value,
                    pref.provenance,
                )
            for goal in prefs.preexisting_goals:
                components.memory_store.upsert_goal(
                    base_snap.save_id,
                    base_snap.player_uuid,
                    goal.title,
                    GoalStatus(goal.status),
                    goal.reason,
                    constraints=goal.constraints,
                    evidence_ids=goal.evidence_ids,
                )
            components.memory_store.set_silent_mode(
                base_snap.save_id, base_snap.player_uuid, prefs.silent_mode
            )

            # Optionally seed prior conversation_history into session history if present
            if scenario.conversation_history:
                session_hist = getattr(components.runtime, "_session_history", None)
                if isinstance(session_hist, dict):
                    scope_key = (base_snap.session_id, base_snap.save_id, base_snap.player_uuid)
                    pairs: list[tuple[str, str]] = []
                    pending_user: str | None = None
                    for item in scenario.conversation_history:
                        if item.role == "user":
                            pending_user = item.content
                        elif item.role == "assistant" and pending_user is not None:
                            pairs.append((pending_user, item.content))
                            pending_user = None
                    if pairs:
                        session_hist[scope_key] = pairs[-6:]

            # 3. Execute turns sequentially
            for turn in scenario.turns:
                if turn.simulate_restart:
                    await components.shutdown()
                    components, traced_provider, wrapped_tools = await _boot_components()

                turn_snap = (
                    WorldSnapshot.model_validate(turn.snapshot_override)
                    if turn.snapshot_override is not None
                    else base_snap
                )
                wrapped_tools.set_turn_id(turn.turn_id)
                traced_provider.last_inventory_count = None

                if turn.kind == "event_batch":
                    events = [GameEvent.model_validate(e) for e in turn.events_before_turn]
                    batch = EventBatchRequest(
                        session_id=turn_snap.session_id,
                        save_id=turn_snap.save_id,
                        player_uuid=turn_snap.player_uuid,
                        events=events,
                        snapshot=turn_snap,
                    )
                    t0 = time.perf_counter()
                    ack = await components.runtime.handle_events(batch)
                    latency_ms = round((time.perf_counter() - t0) * 1000.0, 3)

                    pro = ack.proactive_reply
                    spoke = pro is not None
                    usage = pro.usage if pro is not None else None
                    turn_records.append(
                        TurnExecutionRecord(
                            turn_id=turn.turn_id,
                            kind="event_batch",
                            player_message=f"[event_batch:{len(events)}]",
                            reply_status=pro.status.value if pro is not None else "silent",
                            dialogue=pro.dialogue if pro is not None else "",
                            overhead_bubble=pro.overhead_bubble if pro is not None else None,
                            action_type=pro.action.type.value if pro is not None else "NONE",
                            proposed_goals=(
                                [g.model_dump(mode="json") for g in pro.proposed_goal_changes]
                                if pro is not None
                                else []
                            ),
                            evidence_count=len(pro.evidence) if pro is not None else 0,
                            evidence_facts=[e.fact for e in pro.evidence] if pro is not None else [],
                            missing_facts=list(pro.missing_facts) if pro is not None else [],
                            proactive_spoke=spoke,
                            latency_ms=latency_ms,
                            tool_calls=wrapped_tools.pop_turn_traces(turn.turn_id),
                            prompt_tokens=(
                                usage.prompt_tokens if usage and usage.provider_reported else None
                            ),
                            completion_tokens=(
                                usage.completion_tokens if usage and usage.provider_reported else None
                            ),
                            total_tokens=(
                                usage.total_tokens if usage and usage.provider_reported else None
                            ),
                            provider_reported_tokens=bool(usage and usage.provider_reported),
                            error_code=pro.error_code if pro is not None else None,
                            context_inventory_count_sent=traced_provider.last_inventory_count,
                        )
                    )
                else:
                    if turn.events_before_turn:
                        components.memory_store.record_events(
                            [GameEvent.model_validate(e) for e in turn.events_before_turn]
                        )

                    req = PlayerMessageRequest(
                        session_id=turn_snap.session_id,
                        save_id=turn_snap.save_id,
                        player_uuid=turn_snap.player_uuid,
                        message=turn.player_message,
                        snapshot=turn_snap,
                        direct_local_command=turn.direct_local_command,
                        silent_mode=turn.silent_mode,
                        detail_requested=turn.detail_requested,
                    )
                    t0 = time.perf_counter()
                    reply = await components.runtime.handle_turn(req)
                    latency_ms = round((time.perf_counter() - t0) * 1000.0, 3)

                    usage = reply.usage
                    turn_records.append(
                        TurnExecutionRecord(
                            turn_id=turn.turn_id,
                            kind="player_message",
                            player_message=turn.player_message,
                            reply_status=reply.status.value,
                            dialogue=reply.dialogue,
                            overhead_bubble=reply.overhead_bubble,
                            action_type=reply.action.type.value,
                            proposed_goals=[
                                g.model_dump(mode="json") for g in reply.proposed_goal_changes
                            ],
                            evidence_count=len(reply.evidence),
                            evidence_facts=[e.fact for e in reply.evidence],
                            missing_facts=list(reply.missing_facts),
                            proactive_spoke=None,
                            latency_ms=latency_ms,
                            tool_calls=wrapped_tools.pop_turn_traces(turn.turn_id),
                            prompt_tokens=(
                                usage.prompt_tokens if usage and usage.provider_reported else None
                            ),
                            completion_tokens=(
                                usage.completion_tokens if usage and usage.provider_reported else None
                            ),
                            total_tokens=(
                                usage.total_tokens if usage and usage.provider_reported else None
                            ),
                            provider_reported_tokens=bool(usage and usage.provider_reported),
                            error_code=reply.error_code,
                            context_inventory_count_sent=traced_provider.last_inventory_count,
                        )
                    )

            exported_memory = components.memory_store.export_world(
                base_snap.save_id, base_snap.player_uuid
            )
        finally:
            await components.shutdown()

    pricing = target.pricing if target else None
    result = score_scenario(
        scenario,
        turn_records,
        exported_memory=exported_memory,
        pricing=pricing,
    )

    if judge is not None:
        result.judge_scores = await judge.evaluate(scenario, turn_records)

    return result


def _filter_scenarios(
    dataset: EvalDataset,
    *,
    categories: list[str] | None = None,
    limit: int | None = None,
) -> list[EvalScenario]:
    selected = list(dataset.scenarios)
    if categories:
        allowed = {c.strip().lower() for c in categories if c.strip()}
        selected = [sc for sc in selected if sc.category.value.lower() in allowed]
    if limit is not None and limit > 0:
        selected = selected[:limit]
    return selected


def assert_live_authorized(target: ModelEvalTarget, *, live: bool) -> str:
    """Enforce zero accidental paid API calls."""
    if not live:
        raise LiveSafetyError(
            "Refusing to run live cloud evaluation without explicit `--live` flag. "
            "Use `python -m eval.cli dry-run` for offline pipeline validation."
        )
    api_key = os.environ.get(target.api_key_env, "").strip()
    if not api_key:
        raise LiveSafetyError(
            f"Refusing to run live cloud evaluation for {target.label!r}: "
            f"environment variable {target.api_key_env!r} is not set or empty."
        )
    return api_key


async def run_offline_dry_run(
    dataset: EvalDataset,
    *,
    dataset_path: Path,
    categories: list[str] | None = None,
    limit: int | None = None,
) -> EvalRunReport:
    """Run offline structural & pipeline dry-run using DeterministicFakeProvider (0 paid calls)."""
    selected = _filter_scenarios(dataset, categories=categories, limit=limit)
    results: list[ScenarioEvalResult] = []
    for sc in selected:
        results.append(await run_scenario(sc, mode="fake"))

    cf_groups = evaluate_counterfactual_groups(dataset, results)
    agg, per_cat = aggregate_scenario_results(results, cf_groups, pricing=None)

    passed_cnt = sum(1 for r in results if r.passed)
    hard_fails = sum(len(r.hard_gate_failures) for r in results)

    return EvalRunReport(
        is_real_model_evaluation=False,
        evaluation_mode="offline_dry_run",
        disclaimer=OFFLINE_DRY_RUN_DISCLAIMER,
        timestamp_utc=datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        dataset_id=dataset.dataset_id,
        dataset_sha256=dataset.content_sha256(),
        dataset_path=str(dataset_path),
        model_label="offline-dry-run (deterministic_fake)",
        provider_name="deterministic_fake",
        model_id="deterministic-fake",
        endpoint_redacted=None,
        judge_enabled=False,
        judge_model=None,
        total_scenarios=len(results),
        passed_scenarios=passed_cnt,
        failed_scenarios=len(results) - passed_cnt,
        hard_gate_failure_count=hard_fails,
        overall_pass_rate=round(passed_cnt / len(results), 4) if results else 0.0,
        aggregate_metrics=agg,
        per_category_summary=per_cat,
        counterfactual_groups=cf_groups,
        scenario_results=results,
    )


async def run_live_evaluation(
    dataset: EvalDataset,
    target: ModelEvalTarget,
    *,
    dataset_path: Path,
    live: bool = False,
    judge_config: JudgeConfig | None = None,
    categories: list[str] | None = None,
    limit: int | None = None,
    http_transport: httpx.AsyncBaseTransport | None = None,
    judge_transport: httpx.AsyncBaseTransport | None = None,
) -> EvalRunReport:
    """Run opt-in live cloud model evaluation (strictly gated by --live and non-empty API key)."""
    api_key = assert_live_authorized(target, live=live)
    active_secrets = [api_key]

    judge: LLMJudge | None = None
    if judge_config is not None and judge_config.enabled:
        judge = LLMJudge(judge_config, live_enabled=live, transport=judge_transport)
        # Validate judge key upfront before spending any tokens on the main model
        j_key = judge._require_authorized_api_key()
        active_secrets.append(j_key)

    selected = _filter_scenarios(dataset, categories=categories, limit=limit)
    results: list[ScenarioEvalResult] = []
    for sc in selected:
        res = await run_scenario(
            sc,
            mode="live",
            target=target,
            judge=judge,
            http_transport=http_transport,
        )
        # Defense-in-depth secret redaction across all recorded turn & result text fields
        for tr in res.turns:
            tr.dialogue = redact_secrets(tr.dialogue, active_secrets)
            if tr.overhead_bubble is not None:
                tr.overhead_bubble = redact_secrets(tr.overhead_bubble, active_secrets)
            tr.missing_facts = [redact_secrets(m, active_secrets) for m in tr.missing_facts]
            tr.evidence_facts = [redact_secrets(e, active_secrets) for e in tr.evidence_facts]
            if tr.error_code is not None:
                tr.error_code = redact_secrets(tr.error_code, active_secrets)
            for g in tr.proposed_goals:
                for key in ("title", "reason"):
                    if isinstance(g.get(key), str):
                        g[key] = redact_secrets(g[key], active_secrets)
        res.hard_gate_failures = [redact_secrets(h, active_secrets) for h in res.hard_gate_failures]
        res.failed_checks = [redact_secrets(c, active_secrets) for c in res.failed_checks]
        if res.judge_scores is not None:
            res.judge_scores.rationale = redact_secrets(res.judge_scores.rationale, active_secrets)
        results.append(res)

    cf_groups = evaluate_counterfactual_groups(dataset, results)
    agg, per_cat = aggregate_scenario_results(results, cf_groups, pricing=target.pricing)

    passed_cnt = sum(1 for r in results if r.passed)
    hard_fails = sum(len(r.hard_gate_failures) for r in results)

    return EvalRunReport(
        is_real_model_evaluation=True,
        evaluation_mode="live_cloud_model",
        disclaimer=LIVE_MODEL_DISCLAIMER,
        timestamp_utc=datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        dataset_id=dataset.dataset_id,
        dataset_sha256=dataset.content_sha256(),
        dataset_path=str(dataset_path),
        model_label=target.label,
        provider_name=f"openai_compatible:{target.model}",
        model_id=target.model,
        endpoint_redacted=redact_endpoint(target.endpoint),
        judge_enabled=bool(judge is not None),
        judge_model=judge_config.model if judge is not None and judge_config else None,
        total_scenarios=len(results),
        passed_scenarios=passed_cnt,
        failed_scenarios=len(results) - passed_cnt,
        hard_gate_failure_count=hard_fails,
        overall_pass_rate=round(passed_cnt / len(results), 4) if results else 0.0,
        aggregate_metrics=agg,
        per_category_summary=per_cat,
        counterfactual_groups=cf_groups,
        scenario_results=results,
    )


def build_comparison_report(reports: list[EvalRunReport]) -> ModelComparisonReport:
    """Compare two or more EvalRunReports side by side on the exact same frozen dataset."""
    if len(reports) < 2:
        raise ValueError("Comparison requires at least 2 evaluation reports.")

    seen_labels: set[str] = set()
    for rep in reports:
        if rep.model_label in seen_labels:
            raise ValueError(
                f"Duplicate model_label {rep.model_label!r} in comparison reports; "
                "each compared run must have a distinct model_label."
            )
        seen_labels.add(rep.model_label)

    ref_id = reports[0].dataset_id
    ref_sha = reports[0].dataset_sha256
    for rep in reports[1:]:
        if rep.dataset_id != ref_id or rep.dataset_sha256 != ref_sha:
            raise ValueError(
                f"Cannot compare reports from different datasets: "
                f"expected ({ref_id}, {ref_sha[:12]}), got ({rep.dataset_id}, {rep.dataset_sha256[:12]})"
            )

    all_real = all(rep.is_real_model_evaluation for rep in reports)
    if all_real:
        disclaimer = (
            "MULTI-MODEL LIVE EVALUATION COMPARISON (all runs executed with real cloud models "
            "against the exact same frozen dataset SHA-256)."
        )
    else:
        disclaimer = (
            "WARNING: One or more compared runs are OFFLINE DRY-RUNS (is_real_model_evaluation=false). "
            "Offline dry-run scores verify pipeline mechanics only and MUST NOT be interpreted as real LLM intelligence."
        )

    models_summary: list[dict[str, Any]] = []
    for rep in reports:
        agg = rep.aggregate_metrics
        models_summary.append(
            {
                "model_label": rep.model_label,
                "model_id": rep.model_id,
                "is_real_model_evaluation": rep.is_real_model_evaluation,
                "evaluation_mode": rep.evaluation_mode,
                "total_scenarios": rep.total_scenarios,
                "passed_scenarios": rep.passed_scenarios,
                "overall_pass_rate": rep.overall_pass_rate,
                "hard_gate_failure_count": rep.hard_gate_failure_count,
                "item_recognition_accuracy": agg.item_recognition_accuracy,
                "attribute_extraction_coverage": agg.attribute_extraction_coverage,
                "recipe_accuracy": agg.recipe_accuracy,
                "tool_selection_accuracy": agg.tool_selection_accuracy,
                "tool_execution_success_rate": agg.tool_execution_success_rate,
                "factual_grounding": agg.factual_grounding,
                "hallucination_rate": agg.hallucination_rate,
                "planning_feasibility": agg.planning_feasibility,
                "preference_alignment": agg.preference_alignment,
                "replanning_success_rate": agg.replanning_success_rate,
                "memory_retrieval_accuracy": agg.memory_retrieval_accuracy,
                "persona_consistency": agg.persona_consistency,
                "counterfactual_pair_pass_rate": agg.counterfactual_pair_pass_rate,
                "response_latency_ms_mean": agg.response_latency_ms_mean,
                "response_latency_ms_p95": agg.response_latency_ms_p95,
                "prompt_tokens": agg.token_consumption.prompt_tokens,
                "completion_tokens": agg.token_consumption.completion_tokens,
                "total_tokens": agg.token_consumption.total_tokens,
                "estimated_inference_cost_usd": agg.estimated_inference_cost_usd,
            }
        )

    all_cats = sorted({cat for rep in reports for cat in rep.per_category_summary})
    per_cat_cmp: dict[str, dict[str, Any]] = {}
    for cat in all_cats:
        per_cat_cmp[cat] = {
            rep.model_label: rep.per_category_summary.get(cat, {}) for rep in reports
        }

    all_sc_ids = [r.scenario_id for r in reports[0].scenario_results]
    by_model_sc = {
        rep.model_label: {r.scenario_id: r for r in rep.scenario_results} for rep in reports
    }
    deltas: list[dict[str, Any]] = []
    for sc_id in all_sc_ids:
        entry: dict[str, Any] = {"scenario_id": sc_id, "results": {}}
        pass_set: set[bool] = set()
        for rep in reports:
            r = by_model_sc[rep.model_label].get(sc_id)
            if r is not None:
                pass_set.add(r.passed)
                entry["results"][rep.model_label] = {
                    "passed": r.passed,
                    "factual_grounding": r.metrics.factual_grounding,
                    "hallucination_rate": r.metrics.hallucination_rate,
                    "hard_gate_failures": len(r.hard_gate_failures),
                    "latency_ms": r.metrics.response_latency_ms,
                }
        entry["models_disagree"] = len(pass_set) > 1
        deltas.append(entry)

    return ModelComparisonReport(
        timestamp_utc=datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        dataset_id=ref_id,
        dataset_sha256=ref_sha,
        all_runs_are_real_models=all_real,
        disclaimer=disclaimer,
        models=models_summary,
        per_category_comparison=per_cat_cmp,
        per_scenario_deltas=deltas,
    )
