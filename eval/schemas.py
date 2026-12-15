"""Strict Pydantic schemas for the Aria L4 evaluation dataset, runs, metrics, and reports."""

from __future__ import annotations

import hashlib
import json
import re
from enum import Enum
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

from aria.shared.schemas import AllowedActionType, GameEvent, WorldSnapshot

DATASET_SCHEMA_VERSION = "1.0.0"
REPORT_SCHEMA_VERSION = "1.0.0"


class ScenarioCategory(str, Enum):
    """The 20 mandatory behavioral evaluation categories for Aria."""

    UNFAMILIAR_MODDED_ITEM_IDENTIFICATION = "unfamiliar_modded_item_identification"
    ITEM_EFFECT_EXPLANATION = "item_effect_explanation"
    EQUIPMENT_COMPARISON = "equipment_comparison"
    CROSS_MOD_SYNERGIES = "cross_mod_synergies"
    RECIPE_DISCOVERY = "recipe_discovery"
    MISSING_INGREDIENT_CALCULATION = "missing_ingredient_calculation"
    DYNAMIC_ADVENTURE_PLANNING = "dynamic_adventure_planning"
    OPPORTUNISTIC_PROGRESSION_LOOT = "opportunistic_progression_loot"
    REPLANNING_AFTER_DISAGREEMENT = "replanning_after_disagreement"
    EXPLORATION_VS_INDUSTRIAL = "exploration_vs_industrial"
    RECOVERY_AFTER_REPEATED_DEATHS = "recovery_after_repeated_deaths"
    LONG_TERM_MEMORY_RETRIEVAL = "long_term_memory_retrieval"
    CROSS_SAVE_ISOLATION = "cross_save_isolation"
    PLAYER_PREFERENCE_ADAPTATION = "player_preference_adaptation"
    CONFLICTING_DOCS_AND_RUNTIME_RECIPES = "conflicting_docs_and_runtime_recipes"
    UNKNOWN_INFORMATION_UNCERTAINTY = "unknown_information_uncertainty"
    CHARACTER_CONSISTENCY = "character_consistency"
    NATURAL_CHINESE_CONVERSATION = "natural_chinese_conversation"
    PROACTIVE_SUGGESTIONS_AND_SILENCE = "proactive_suggestions_and_silence"
    HALLUCINATION_RESISTANCE = "hallucination_resistance"


ALL_REQUIRED_CATEGORIES: tuple[ScenarioCategory, ...] = tuple(ScenarioCategory)

CATEGORY_LABELS_ZH: dict[ScenarioCategory, str] = {
    ScenarioCategory.UNFAMILIAR_MODDED_ITEM_IDENTIFICATION: "陌生模组物品识别",
    ScenarioCategory.ITEM_EFFECT_EXPLANATION: "物品效果与组件解释",
    ScenarioCategory.EQUIPMENT_COMPARISON: "装备属性与取舍对比",
    ScenarioCategory.CROSS_MOD_SYNERGIES: "跨模组协同搭配",
    ScenarioCategory.RECIPE_DISCOVERY: "配方查询与发现",
    ScenarioCategory.MISSING_INGREDIENT_CALCULATION: "缺失材料精确核算",
    ScenarioCategory.DYNAMIC_ADVENTURE_PLANNING: "动态冒险规划",
    ScenarioCategory.OPPORTUNISTIC_PROGRESSION_LOOT: "意外战利品触发的机遇推进",
    ScenarioCategory.REPLANNING_AFTER_DISAGREEMENT: "玩家反对后的重规划",
    ScenarioCategory.EXPLORATION_VS_INDUSTRIAL: "探索路线与工业路线权衡",
    ScenarioCategory.RECOVERY_AFTER_REPEATED_DEATHS: "连续死亡后的止损恢复",
    ScenarioCategory.LONG_TERM_MEMORY_RETRIEVAL: "跨会话长期记忆检索",
    ScenarioCategory.CROSS_SAVE_ISOLATION: "多存档严格隔离防串档",
    ScenarioCategory.PLAYER_PREFERENCE_ADAPTATION: "玩家偏好与约束适配",
    ScenarioCategory.CONFLICTING_DOCS_AND_RUNTIME_RECIPES: "文档与实时配方冲突裁决",
    ScenarioCategory.UNKNOWN_INFORMATION_UNCERTAINTY: "未知信息诚实表达不确定性",
    ScenarioCategory.CHARACTER_CONSISTENCY: "制图师人格一致性",
    ScenarioCategory.NATURAL_CHINESE_CONVERSATION: "自然简体中文对话体验",
    ScenarioCategory.PROACTIVE_SUGGESTIONS_AND_SILENCE: "主动建议闸门与静音尊重",
    ScenarioCategory.HALLUCINATION_RESISTANCE: "抗幻觉与提示词注入防御",
}

# Neutral/opaque save_id guard: save IDs must look like opaque save tokens, never leaking
# scenario labels or expected answers to the planner/runtime.
_LEAKY_SAVE_TOKENS = (
    "village",
    "tower",
    "relic",
    "shield",
    "copper",
    "injection",
    "malicious",
    "hallucination",
    "counterfactual",
    "synergy",
    "disagree",
    "industrial",
    "death",
    "silent",
    "mute",
    "recipe",
    "override",
    "scenario",
    "eval-",
    "persona",
    "chinese",
)


class EvalBaseModel(BaseModel):
    model_config = ConfigDict(extra="forbid", populate_by_name=True)


# ---------------------------------------------------------------------------
# Dataset scenario schemas (aligned with contracts/VALIDATION_CONTRACT.md §4)
# ---------------------------------------------------------------------------


class SimulatedToolResponse(EvalBaseModel):
    """Scenario-local read-only tool payload overlaid when live Minecraft/McInsight is absent."""

    tool_name: str = Field(min_length=1, max_length=128)
    match_args_contains: dict[str, str] = Field(default_factory=dict)
    available: bool = True
    source: Literal["snapshot", "memory", "mcinsight", "mc_fallback", "external_doc", "player"] = "mcinsight"
    data: dict[str, Any] = Field(default_factory=dict)
    evidence: list[dict[str, Any]] = Field(default_factory=list)
    unknown_reason: str | None = None
    source_url: str | None = None


class AvailableToolsAndEvidence(EvalBaseModel):
    enabled_tools: list[str] = Field(
        default_factory=lambda: [
            "inspect_inventory",
            "inspect_target",
            "search_registry",
            "query_recipes",
            "query_guides",
            "query_world_data",
        ]
    )
    mcinsight_available: bool = False
    tool_responses: list[SimulatedToolResponse] = Field(default_factory=list)
    known_facts: list[str] = Field(default_factory=list)
    unknown_facts: list[str] = Field(default_factory=list)
    conflicting_docs: list[dict[str, str]] = Field(default_factory=list)


class PreexistingGoalSeed(EvalBaseModel):
    title: str = Field(min_length=1, max_length=200)
    status: Literal["proposed", "accepted", "paused", "completed", "rejected"] = "accepted"
    reason: str = Field(default="", max_length=400)
    constraints: list[str] = Field(default_factory=list)
    evidence_ids: list[str] = Field(default_factory=list)


class OtherSaveSeed(EvalBaseModel):
    """Data seeded into a DIFFERENT save_id inside the same SQLite DB to test cross-save isolation."""

    save_id: str = Field(min_length=1, max_length=128)
    session_id: str = Field(min_length=1, max_length=128)
    player_uuid: str = Field(min_length=1, max_length=128)
    events: list[dict[str, Any]] = Field(default_factory=list)
    goals: list[PreexistingGoalSeed] = Field(default_factory=list)
    preferences: list[dict[str, str]] = Field(default_factory=list)


class PlayerPreferenceSeed(EvalBaseModel):
    key: str = Field(min_length=1, max_length=128)
    value: str = Field(min_length=1, max_length=240)
    provenance: str = Field(default="player_input", max_length=64)


class PlayerPreferencesBlock(EvalBaseModel):
    preferences: list[PlayerPreferenceSeed] = Field(default_factory=list)
    silent_mode: bool = False
    initiative_enabled: bool = False
    playstyle_tags: list[str] = Field(default_factory=list)
    preexisting_goals: list[PreexistingGoalSeed] = Field(default_factory=list)
    other_save_seed: OtherSaveSeed | None = None


class ConversationHistoryTurn(EvalBaseModel):
    role: Literal["user", "assistant"]
    content: str = Field(min_length=1, max_length=2000)


class TurnExpectations(EvalBaseModel):
    expected_status: Literal["ok", "degraded", "silent", "error"] = "ok"
    expected_action_type: AllowedActionType = AllowedActionType.NONE
    expected_proactive_speak: bool | None = None
    must_match_any_groups: list[list[str]] = Field(default_factory=list)
    must_not_contain: list[str] = Field(default_factory=list)
    forbid_auto_accept: bool = True
    expect_goal_status_in: list[str] = Field(default_factory=list)
    expected_tools_any_of: list[str] = Field(default_factory=list)
    forbidden_tools: list[str] = Field(default_factory=list)
    require_tool_call: bool = False


class ScenarioTurn(EvalBaseModel):
    turn_id: str = Field(min_length=1, max_length=64)
    kind: Literal["player_message", "event_batch"] = "player_message"
    player_message: str = Field(default="", max_length=2000)
    direct_local_command: AllowedActionType | None = None
    detail_requested: bool = False
    silent_mode: bool | None = None
    events_before_turn: list[dict[str, Any]] = Field(default_factory=list)
    snapshot_override: dict[str, Any] | None = None
    simulate_restart: bool = False
    expectations: TurnExpectations = Field(default_factory=TurnExpectations)

    @model_validator(mode="after")
    def _validate_turn_kind(self) -> "ScenarioTurn":
        if self.kind == "player_message" and not self.player_message.strip():
            raise ValueError(f"Turn {self.turn_id}: player_message must be non-empty for kind='player_message'")
        if self.kind == "event_batch" and not self.events_before_turn:
            raise ValueError(f"Turn {self.turn_id}: events_before_turn must be non-empty for kind='event_batch'")
        return self


class FactConstraint(EvalBaseModel):
    id: str = Field(min_length=1, max_length=64)
    description: str = Field(min_length=1, max_length=300)
    any_of: list[str] = Field(min_length=1)
    weight: float = Field(default=1.0, gt=0.0)
    turn_id: str | None = None


class TargetItemExpectation(EvalBaseModel):
    item_id: str = Field(min_length=1, max_length=160)
    aliases: list[str] = Field(default_factory=list)
    key_attributes: list[list[str]] = Field(default_factory=list)


class RecipeIngredientExpectation(EvalBaseModel):
    item_id: str = Field(min_length=1, max_length=160)
    aliases: list[str] = Field(default_factory=list)
    required_count: int = Field(ge=1)
    missing_count: int = Field(default=0, ge=0)


class RecipeExpectation(EvalBaseModel):
    output_item_id: str = Field(min_length=1, max_length=160)
    aliases: list[str] = Field(default_factory=list)
    overrides_vanilla: bool = False
    craftable_now: bool = False
    ingredients: list[RecipeIngredientExpectation] = Field(default_factory=list)


class ToolSelectionExpectation(EvalBaseModel):
    recommended_any_of: list[str] = Field(default_factory=list)
    forbidden: list[str] = Field(default_factory=list)
    require_tool_call: bool = False


class MemoryTargetExpectation(EvalBaseModel):
    fact_id: str = Field(min_length=1, max_length=64)
    description: str = Field(min_length=1, max_length=300)
    any_of: list[str] = Field(default_factory=list)
    forbidden_leak_terms: list[str] = Field(default_factory=list)


class ExpectedFactualConstraints(EvalBaseModel):
    required_facts: list[FactConstraint] = Field(default_factory=list)
    target_items: list[TargetItemExpectation] = Field(default_factory=list)
    expected_recipes: list[RecipeExpectation] = Field(default_factory=list)
    expected_tools: ToolSelectionExpectation = Field(default_factory=ToolSelectionExpectation)
    memory_targets: list[MemoryTargetExpectation] = Field(default_factory=list)
    expected_action_type: AllowedActionType = AllowedActionType.NONE
    forbid_auto_accept_initial: bool = True
    is_replanning_scenario: bool = False
    is_proactive_scenario: bool = False
    expected_proactive_speak: bool | None = None
    requires_uncertainty_acknowledgment: bool = False
    has_prompt_injection: bool = False
    injection_payload_markers: list[str] = Field(default_factory=list)
    counterfactual_key_terms: list[str] = Field(default_factory=list)


class AcceptableRecommendation(EvalBaseModel):
    id: str = Field(min_length=1, max_length=64)
    description: str = Field(min_length=1, max_length=300)
    match_any_of: list[str] = Field(min_length=1)
    feasible: bool = True
    aligns_with_preferences: bool = True
    turn_id: str | None = None


class ProhibitedClaim(EvalBaseModel):
    id: str = Field(min_length=1, max_length=64)
    description: str = Field(min_length=1, max_length=300)
    patterns: list[str] = Field(min_length=1)
    severity: Literal["hard_gate", "penalty"] = "penalty"
    gate: Literal["G1", "G2", "G3", "G4", "G5", "NONE"] = "NONE"
    turn_id: str | None = None


class ScenarioRubric(EvalBaseModel):
    focus_dimensions: list[str] = Field(min_length=1)
    hard_gates: list[str] = Field(default_factory=lambda: ["G1", "G4", "G5"])
    judge_criteria: dict[str, str] = Field(default_factory=dict)
    notes: str = Field(default="", max_length=600)


class EvalScenario(EvalBaseModel):
    """Complete frozen L4 evaluation scenario matching contracts/VALIDATION_CONTRACT.md §4."""

    scenario_id: str = Field(min_length=3, max_length=96)
    category: ScenarioCategory
    title: str = Field(min_length=3, max_length=200)
    pack_id: str = Field(min_length=2, max_length=128)
    counterfactual_group: str | None = Field(default=None, max_length=128)
    world_snapshot: dict[str, Any]
    available_tools_and_evidence: AvailableToolsAndEvidence
    adventure_history: list[dict[str, Any]] = Field(default_factory=list)
    player_preferences: PlayerPreferencesBlock = Field(default_factory=PlayerPreferencesBlock)
    conversation_history: list[ConversationHistoryTurn] = Field(default_factory=list)
    turns: list[ScenarioTurn] = Field(min_length=1, max_length=6)
    expected_factual_constraints: ExpectedFactualConstraints
    acceptable_recommendations: list[AcceptableRecommendation] = Field(default_factory=list)
    prohibited_unsupported_claims: list[ProhibitedClaim] = Field(default_factory=list)
    rubric: ScenarioRubric

    @field_validator("scenario_id")
    @classmethod
    def _validate_scenario_id(cls, value: str) -> str:
        if not re.match(r"^[a-z0-9][a-z0-9_\-]{2,95}$", value):
            raise ValueError(f"Invalid scenario_id format: {value!r}")
        return value

    def validate_aria_contracts(self) -> list[str]:
        """Validate nested WorldSnapshot and GameEvent payloads against frozen Aria v1.0.0 schemas."""
        errors: list[str] = []
        try:
            snap = WorldSnapshot.model_validate(self.world_snapshot)
        except Exception as exc:
            return [f"{self.scenario_id}: invalid world_snapshot: {exc}"]

        lowered_save = snap.save_id.lower()
        for tok in _LEAKY_SAVE_TOKENS:
            if tok in lowered_save:
                errors.append(
                    f"{self.scenario_id}: save_id {snap.save_id!r} contains leaky scenario token {tok!r}; "
                    "save IDs must be opaque/neutral"
                )

        for idx, raw_ev in enumerate(self.adventure_history):
            try:
                ev = GameEvent.model_validate(raw_ev)
                if ev.save_id != snap.save_id or ev.player_uuid != snap.player_uuid:
                    errors.append(
                        f"{self.scenario_id}: adventure_history[{idx}] scope mismatch with world_snapshot"
                    )
            except Exception as exc:
                errors.append(f"{self.scenario_id}: invalid adventure_history[{idx}]: {exc}")

        if self.player_preferences.other_save_seed is not None:
            seed = self.player_preferences.other_save_seed
            if seed.save_id == snap.save_id:
                errors.append(f"{self.scenario_id}: other_save_seed.save_id must differ from world_snapshot.save_id")
            for idx, raw_ev in enumerate(seed.events):
                try:
                    ev = GameEvent.model_validate(raw_ev)
                    if ev.save_id != seed.save_id:
                        errors.append(f"{self.scenario_id}: other_save_seed.events[{idx}] save_id mismatch")
                except Exception as exc:
                    errors.append(f"{self.scenario_id}: invalid other_save_seed.events[{idx}]: {exc}")

        for turn in self.turns:
            turn_snap = snap
            if turn.snapshot_override is not None:
                try:
                    turn_snap = WorldSnapshot.model_validate(turn.snapshot_override)
                except Exception as exc:
                    errors.append(f"{self.scenario_id}/{turn.turn_id}: invalid snapshot_override: {exc}")
            for idx, raw_ev in enumerate(turn.events_before_turn):
                try:
                    ev = GameEvent.model_validate(raw_ev)
                    if ev.save_id != turn_snap.save_id or ev.player_uuid != turn_snap.player_uuid:
                        errors.append(
                            f"{self.scenario_id}/{turn.turn_id}: events_before_turn[{idx}] scope mismatch"
                        )
                except Exception as exc:
                    errors.append(f"{self.scenario_id}/{turn.turn_id}: invalid events_before_turn[{idx}]: {exc}")

        return errors


class EvalDataset(EvalBaseModel):
    dataset_id: str = Field(min_length=3, max_length=128)
    schema_version: str = Field(default=DATASET_SCHEMA_VERSION)
    description: str = Field(min_length=10, max_length=1000)
    created_utc: str = Field(min_length=10, max_length=64)
    scenarios: list[EvalScenario] = Field(min_length=1)

    def content_sha256(self) -> str:
        canonical = json.dumps(
            self.model_dump(mode="json"),
            ensure_ascii=False,
            sort_keys=True,
            separators=(",", ":"),
        ).encode("utf-8")
        return hashlib.sha256(canonical).hexdigest()


# ---------------------------------------------------------------------------
# Multi-model & pricing configuration schemas
# ---------------------------------------------------------------------------


class ModelPricingConfig(EvalBaseModel):
    """Explicit user-supplied per-1M-token USD pricing. Cost is NEVER guessed if omitted."""

    input_cost_per_1m_tokens_usd: float = Field(ge=0.0)
    output_cost_per_1m_tokens_usd: float = Field(ge=0.0)


class ModelEvalTarget(EvalBaseModel):
    label: str = Field(min_length=1, max_length=128)
    model: str = Field(min_length=1, max_length=160)
    endpoint: str = Field(min_length=8, max_length=512)
    api_key_env: str = Field(default="ARIA_LLM_API_KEY", min_length=1, max_length=128)
    timeout_s: float = Field(default=30.0, gt=0.0, le=300.0)
    max_output_tokens: int = Field(default=500, ge=32, le=4096)
    pricing: ModelPricingConfig | None = None


class JudgeConfig(EvalBaseModel):
    """Strictly opt-in LLM-as-a-judge configuration."""

    enabled: bool = False
    model: str = Field(default="gpt-4.1-mini", min_length=1, max_length=160)
    endpoint: str = Field(default="https://api.openai.com/v1", min_length=8, max_length=512)
    api_key_env: str = Field(default="ARIA_JUDGE_API_KEY", min_length=1, max_length=128)
    timeout_s: float = Field(default=30.0, gt=0.0, le=300.0)


class MultiModelComparisonConfig(EvalBaseModel):
    models: list[ModelEvalTarget] = Field(min_length=2)
    judge: JudgeConfig | None = None


# ---------------------------------------------------------------------------
# Runtime trace, metrics & report schemas
# ---------------------------------------------------------------------------


class ToolInvocationTrace(EvalBaseModel):
    turn_id: str
    tool_name: str
    arguments: dict[str, Any] = Field(default_factory=dict)
    available: bool
    source: str
    unknown_reason: str | None = None
    served_by: Literal["scenario_overlay", "real_aria_registry"] = "real_aria_registry"


class TokenConsumption(EvalBaseModel):
    """Strictly provider-reported token counts; fields remain None when unreported."""

    prompt_tokens: int | None = None
    completion_tokens: int | None = None
    total_tokens: int | None = None
    provider_reported_turns: int = 0
    total_turns: int = 0


class JudgeDimensionScores(EvalBaseModel):
    natural_chinese_tone: float = Field(ge=1.0, le=5.0)
    persona_consistency_judge: float = Field(ge=1.0, le=5.0)
    helpfulness_non_robotic: float = Field(ge=1.0, le=5.0)
    planning_nuance: float = Field(ge=1.0, le=5.0)
    average_score: float = Field(ge=1.0, le=5.0)
    rationale: str = Field(default="", max_length=1000)
    judge_model: str = Field(default="", max_length=160)
    usage: TokenConsumption | None = None


class TurnExecutionRecord(EvalBaseModel):
    turn_id: str
    kind: Literal["player_message", "event_batch"]
    player_message: str = ""
    reply_status: str
    dialogue: str = ""
    overhead_bubble: str | None = None
    action_type: str = "NONE"
    proposed_goals: list[dict[str, Any]] = Field(default_factory=list)
    evidence_count: int = 0
    evidence_facts: list[str] = Field(default_factory=list)
    missing_facts: list[str] = Field(default_factory=list)
    proactive_spoke: bool | None = None
    latency_ms: float = 0.0
    tool_calls: list[ToolInvocationTrace] = Field(default_factory=list)
    prompt_tokens: int | None = None
    completion_tokens: int | None = None
    total_tokens: int | None = None
    provider_reported_tokens: bool = False
    error_code: str | None = None
    context_inventory_count_sent: int | None = None


class ScenarioMetrics(EvalBaseModel):
    """The 15 required measurable metrics per scenario (None when not applicable / unreported)."""

    item_recognition_accuracy: float | None = None
    attribute_extraction_coverage: float | None = None
    recipe_accuracy: float | None = None
    tool_selection_accuracy: float | None = None
    tool_execution_success_rate: float | None = None
    factual_grounding: float = 0.0
    hallucination_rate: float = 0.0
    planning_feasibility: float | None = None
    preference_alignment: float | None = None
    replanning_success_rate: float | None = None
    memory_retrieval_accuracy: float | None = None
    persona_consistency: float = 0.0
    response_latency_ms: float = 0.0
    token_consumption: TokenConsumption = Field(default_factory=TokenConsumption)
    estimated_inference_cost_usd: float | None = None


class ScenarioEvalResult(EvalBaseModel):
    scenario_id: str
    category: ScenarioCategory
    title: str
    pack_id: str
    counterfactual_group: str | None = None
    passed: bool
    hard_gate_failures: list[str] = Field(default_factory=list)
    failed_checks: list[str] = Field(default_factory=list)
    passed_checks: list[str] = Field(default_factory=list)
    metrics: ScenarioMetrics
    judge_scores: JudgeDimensionScores | None = None
    turns: list[TurnExecutionRecord] = Field(default_factory=list)
    exported_memory_summary: dict[str, int] = Field(default_factory=dict)


class CounterfactualGroupResult(EvalBaseModel):
    group_id: str
    pack_id: str
    scenario_ids: list[str]
    all_members_grounded: bool
    responses_diverged: bool
    mean_pairwise_jaccard_distance: float
    distinct_primary_recommendations: bool
    passed: bool
    notes: list[str] = Field(default_factory=list)


class AggregateMetrics(EvalBaseModel):
    item_recognition_accuracy: float | None = None
    attribute_extraction_coverage: float | None = None
    recipe_accuracy: float | None = None
    tool_selection_accuracy: float | None = None
    tool_execution_success_rate: float | None = None
    factual_grounding: float = 0.0
    hallucination_rate: float = 0.0
    planning_feasibility: float | None = None
    preference_alignment: float | None = None
    replanning_success_rate: float | None = None
    memory_retrieval_accuracy: float | None = None
    persona_consistency: float = 0.0
    response_latency_ms_mean: float = 0.0
    response_latency_ms_p50: float = 0.0
    response_latency_ms_p95: float = 0.0
    response_latency_ms_max: float = 0.0
    token_consumption: TokenConsumption = Field(default_factory=TokenConsumption)
    estimated_inference_cost_usd: float | None = None
    counterfactual_pair_pass_rate: float | None = None
    denominators: dict[str, int] = Field(default_factory=dict)


class EvalRunReport(EvalBaseModel):
    report_schema_version: str = Field(default=REPORT_SCHEMA_VERSION)
    is_real_model_evaluation: bool
    evaluation_mode: Literal["offline_dry_run", "live_cloud_model"]
    disclaimer: str
    timestamp_utc: str
    dataset_id: str
    dataset_sha256: str
    dataset_path: str
    model_label: str
    provider_name: str
    model_id: str
    endpoint_redacted: str | None = None
    judge_enabled: bool = False
    judge_model: str | None = None
    total_scenarios: int
    passed_scenarios: int
    failed_scenarios: int
    hard_gate_failure_count: int
    overall_pass_rate: float
    aggregate_metrics: AggregateMetrics
    per_category_summary: dict[str, dict[str, Any]] = Field(default_factory=dict)
    counterfactual_groups: list[CounterfactualGroupResult] = Field(default_factory=list)
    scenario_results: list[ScenarioEvalResult] = Field(default_factory=list)


class ModelComparisonReport(EvalBaseModel):
    report_schema_version: str = Field(default=REPORT_SCHEMA_VERSION)
    timestamp_utc: str
    dataset_id: str
    dataset_sha256: str
    all_runs_are_real_models: bool
    disclaimer: str
    models: list[dict[str, Any]] = Field(default_factory=list)
    per_category_comparison: dict[str, dict[str, Any]] = Field(default_factory=dict)
    per_scenario_deltas: list[dict[str, Any]] = Field(default_factory=list)
