"""Frozen v1.0.0 contract schemas shared across BE, PLAN, TOOLS, QA, and MC/UX."""

from __future__ import annotations

import re
import time
import uuid
from enum import Enum
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

SCHEMA_VERSION = "1.0.0"
MAX_REQUEST_BYTES = 262_144


def now_ms() -> int:
    return int(time.time() * 1000)


def new_id() -> str:
    return str(uuid.uuid4())


class AllowedActionType(str, Enum):
    NONE = "NONE"
    FOLLOW = "FOLLOW"
    STAY = "STAY"
    LOOK_AT_PLAYER = "LOOK_AT_PLAYER"


class ActionOutcome(str, Enum):
    APPLIED = "applied"
    REJECTED_INVALID = "rejected_invalid"
    REJECTED_STALE = "rejected_stale"
    REJECTED_UNAUTHORIZED = "rejected_unauthorized"
    FAILED_UNAVAILABLE = "failed_unavailable"


class GoalStatus(str, Enum):
    PROPOSED = "proposed"
    ACCEPTED = "accepted"
    PAUSED = "paused"
    COMPLETED = "completed"
    REJECTED = "rejected"


class EventType(str, Enum):
    PICKUP = "pickup"
    DEATH = "death"
    LOCATION_BOOKMARK = "location_bookmark"
    PLAYER_GOAL = "player_goal"
    DISCOVERY = "discovery"
    MACHINE_PLACED = "machine_placed"
    ADVANCEMENT = "advancement"
    TRADE_OBSERVED = "trade_observed"
    CONTAINER_OBSERVED = "container_observed"
    RESOURCE_LOSS = "resource_loss"
    DIMENSION_CHANGE = "dimension_change"
    COMPANION_CONTROL = "companion_control"


class EventImportance(str, Enum):
    LOW = "low"
    MEDIUM = "medium"
    HIGH = "high"


class EvidenceSource(str, Enum):
    SNAPSHOT = "snapshot"
    MEMORY = "memory"
    MCINSIGHT = "mcinsight"
    MC_FALLBACK = "mc_fallback"
    EXTERNAL_DOC = "external_doc"
    PLAYER = "player"


class ReplyStatus(str, Enum):
    OK = "ok"
    CANCELLED = "cancelled"
    DEGRADED = "degraded"
    ERROR = "error"
    SILENT = "silent"


class RuntimeMode(str, Enum):
    LIVE = "live"
    FAKE = "fake"
    OFFLINE_FALLBACK = "offline_fallback"


class AriaBaseModel(BaseModel):
    model_config = ConfigDict(extra="forbid", populate_by_name=True)


class Position3D(AriaBaseModel):
    x: float
    y: float
    z: float


class ItemStackSummary(AriaBaseModel):
    item_id: str = Field(min_length=1, max_length=160)
    display_name: str = Field(default="", max_length=200)
    count: int = Field(ge=0, le=999_999)
    damage: int = Field(default=0, ge=0)
    max_damage: int = Field(default=0, ge=0)
    enchantments: list[str] = Field(default_factory=list, max_length=32)
    components: dict[str, Any] = Field(default_factory=dict)


class TargetSummary(AriaBaseModel):
    kind: Literal["block", "entity", "none"] = "none"
    id: str = Field(default="", max_length=160)
    display_name: str = Field(default="", max_length=200)
    position: Position3D | None = None
    extra: dict[str, Any] = Field(default_factory=dict)


class PlayerStateSummary(AriaBaseModel):
    health: float = Field(default=20.0, ge=0.0)
    max_health: float = Field(default=20.0, gt=0.0)
    food_level: int = Field(default=20, ge=0, le=20)
    saturation: float = Field(default=5.0, ge=0.0)
    xp_level: int = Field(default=0, ge=0)
    in_combat: bool = False
    in_screen: bool = False
    active_effects: list[str] = Field(default_factory=list, max_length=32)


class EquipmentSummary(AriaBaseModel):
    main_hand: ItemStackSummary | None = None
    off_hand: ItemStackSummary | None = None
    head: ItemStackSummary | None = None
    chest: ItemStackSummary | None = None
    legs: ItemStackSummary | None = None
    feet: ItemStackSummary | None = None
    accessories: list[ItemStackSummary] = Field(default_factory=list, max_length=32)


class NearbySummary(AriaBaseModel):
    hostiles_nearby: bool = False
    nearby_entities: list[str] = Field(default_factory=list, max_length=64)
    nearby_blocks_of_interest: list[str] = Field(default_factory=list, max_length=64)
    companion_present: bool = False
    companion_mode: Literal["follow", "stay", "idle", "absent"] = "absent"
    companion_distance: float | None = Field(default=None, ge=0.0)


class ObservedContainer(AriaBaseModel):
    container_id: str = Field(min_length=1, max_length=128)
    label: str = Field(default="", max_length=200)
    dimension: str = Field(default="minecraft:overworld", max_length=128)
    position: Position3D | None = None
    items: list[ItemStackSummary] = Field(default_factory=list, max_length=128)
    observed_at_ms: int = Field(default_factory=now_ms)
    provenance: Literal["observed_container"] = "observed_container"


class ObservedTrade(AriaBaseModel):
    trade_id: str = Field(default_factory=new_id, max_length=128)
    villager_profession: str = Field(min_length=1, max_length=128)
    location_label: str = Field(default="", max_length=200)
    inputs: list[ItemStackSummary] = Field(min_length=1, max_length=4)
    output: ItemStackSummary
    uses: int = Field(default=0, ge=0)
    max_uses: int = Field(default=12, ge=0)
    observed_at_ms: int = Field(default_factory=now_ms)
    provenance: Literal["observed_trade"] = "observed_trade"


class RecipeIngredient(AriaBaseModel):
    item_id: str = Field(min_length=1, max_length=160)
    count: int = Field(ge=1, le=999)
    tag: str | None = Field(default=None, max_length=160)


class RecipeSnapshot(AriaBaseModel):
    recipe_id: str = Field(min_length=1, max_length=200)
    recipe_type: str = Field(default="minecraft:crafting_shaped", max_length=160)
    output_item_id: str = Field(min_length=1, max_length=160)
    output_count: int = Field(default=1, ge=1)
    ingredients: list[RecipeIngredient] = Field(default_factory=list, max_length=32)
    source: Literal["mcinsight", "mc_fallback", "datapack_override"] = "mc_fallback"
    overrides_vanilla: bool = False


class WorldSnapshot(AriaBaseModel):
    schema_version: str = Field(default=SCHEMA_VERSION)
    snapshot_id: str = Field(default_factory=new_id, min_length=1, max_length=128)
    session_id: str = Field(min_length=1, max_length=128)
    save_id: str = Field(min_length=1, max_length=128)
    player_uuid: str = Field(min_length=1, max_length=128)
    captured_at_ms: int = Field(default_factory=now_ms, ge=0)
    game_tick: int = Field(default=0, ge=0)
    dimension: str = Field(default="minecraft:overworld", min_length=1, max_length=128)
    biome: str = Field(default="unknown", max_length=128)
    time_of_day: int = Field(default=1000, ge=0)
    is_day: bool = True
    position: Position3D = Field(default_factory=lambda: Position3D(x=0.0, y=64.0, z=0.0))
    player_state: PlayerStateSummary = Field(default_factory=PlayerStateSummary)
    equipment: EquipmentSummary = Field(default_factory=EquipmentSummary)
    inventory: list[ItemStackSummary] = Field(default_factory=list, max_length=128)
    target: TargetSummary = Field(default_factory=TargetSummary)
    nearby_summary: NearbySummary = Field(default_factory=NearbySummary)
    observed_containers: list[ObservedContainer] = Field(default_factory=list, max_length=32)
    observed_trades: list[ObservedTrade] = Field(default_factory=list, max_length=64)
    available_local_recipes: list[RecipeSnapshot] = Field(default_factory=list, max_length=64)
    recent_changes: list[str] = Field(default_factory=list, max_length=32)
    unknown_fields: list[str] = Field(default_factory=list, max_length=32)

    @field_validator("schema_version")
    @classmethod
    def check_schema_version(cls, value: str) -> str:
        if not value.startswith("1."):
            raise ValueError(f"Unsupported schema_version: {value}")
        return value


class GameEvent(AriaBaseModel):
    schema_version: str = Field(default=SCHEMA_VERSION)
    event_id: str = Field(default_factory=new_id, min_length=1, max_length=128)
    dedup_key: str = Field(min_length=1, max_length=256)
    session_id: str = Field(min_length=1, max_length=128)
    save_id: str = Field(min_length=1, max_length=128)
    player_uuid: str = Field(min_length=1, max_length=128)
    timestamp_ms: int = Field(default_factory=now_ms, ge=0)
    dimension: str = Field(default="minecraft:overworld", max_length=128)
    position: Position3D | None = None
    event_type: EventType
    summary: str = Field(min_length=1, max_length=512)
    provenance: Literal["game_event", "player_input", "mcinsight", "unknown"] = "game_event"
    payload: dict[str, Any] = Field(default_factory=dict)
    importance: EventImportance = EventImportance.MEDIUM
    untrusted: bool = True


class PlayerMessageRequest(AriaBaseModel):
    schema_version: str = Field(default=SCHEMA_VERSION)
    request_id: str = Field(default_factory=new_id, min_length=1, max_length=128)
    session_id: str = Field(min_length=1, max_length=128)
    save_id: str = Field(min_length=1, max_length=128)
    player_uuid: str = Field(min_length=1, max_length=128)
    timestamp_ms: int = Field(default_factory=now_ms, ge=0)
    message: str = Field(min_length=1, max_length=2000)
    snapshot: WorldSnapshot
    direct_local_command: AllowedActionType | None = None
    silent_mode: bool | None = None
    detail_requested: bool = False

    @field_validator("schema_version")
    @classmethod
    def check_schema_version(cls, value: str) -> str:
        if not value.startswith("1."):
            raise ValueError(f"Unsupported schema_version: {value}")
        return value


class AllowedAction(AriaBaseModel):
    action_id: str = Field(default_factory=new_id, min_length=1, max_length=128)
    type: AllowedActionType = AllowedActionType.NONE
    requires_explicit_intent: bool = True
    reason: str = Field(default="", max_length=240)


class GoalChangeProposal(AriaBaseModel):
    goal_id: str = Field(default_factory=new_id, min_length=1, max_length=128)
    title: str = Field(min_length=1, max_length=200)
    target_status: GoalStatus = GoalStatus.PROPOSED
    reason: str = Field(default="", max_length=400)
    constraints: list[str] = Field(default_factory=list, max_length=16)
    evidence_ids: list[str] = Field(default_factory=list, max_length=16)


class EvidenceRef(AriaBaseModel):
    evidence_id: str = Field(min_length=1, max_length=128)
    source: EvidenceSource
    fact: str = Field(min_length=1, max_length=400)
    freshness_ms: int | None = Field(default=None, ge=0)
    verified: bool = True
    source_url: str | None = Field(default=None, max_length=512)


class UsageStats(AriaBaseModel):
    prompt_tokens: int | None = Field(default=None, ge=0)
    completion_tokens: int | None = Field(default=None, ge=0)
    total_tokens: int | None = Field(default=None, ge=0)
    cached_input_tokens: int | None = Field(default=None, ge=0)
    reasoning_tokens: int | None = Field(default=None, ge=0)
    tool_calls: int = Field(default=0, ge=0)
    inference_requests: int = Field(default=0, ge=0)
    retry_count: int = Field(default=0, ge=0)
    estimated_cost_usd: float | None = Field(default=None, ge=0.0)
    provider_reported: bool = False


class CompanionReplyResponse(AriaBaseModel):
    schema_version: str = Field(default=SCHEMA_VERSION)
    request_id: str = Field(min_length=1, max_length=128)
    session_id: str = Field(min_length=1, max_length=128)
    save_id: str = Field(min_length=1, max_length=128)
    player_uuid: str = Field(min_length=1, max_length=128)
    timestamp_ms: int = Field(default_factory=now_ms, ge=0)
    status: ReplyStatus = ReplyStatus.OK
    speaker: str = Field(default="Aria", max_length=64)
    dialogue: str = Field(default="", max_length=4000)
    overhead_bubble: str | None = Field(default=None, max_length=64)
    action: AllowedAction = Field(default_factory=lambda: AllowedAction(type=AllowedActionType.NONE))
    proposed_goal_changes: list[GoalChangeProposal] = Field(default_factory=list, max_length=8)
    evidence: list[EvidenceRef] = Field(default_factory=list, max_length=32)
    missing_facts: list[str] = Field(default_factory=list, max_length=16)
    reconsider_when: list[str] = Field(default_factory=list, max_length=16)
    mode: RuntimeMode = RuntimeMode.FAKE
    usage: UsageStats | None = None
    error_code: str | None = Field(default=None, max_length=64)
    error_message: str | None = Field(default=None, max_length=400)


class ActionResultReport(AriaBaseModel):
    schema_version: str = Field(default=SCHEMA_VERSION)
    action_id: str = Field(min_length=1, max_length=128)
    request_id: str = Field(min_length=1, max_length=128)
    session_id: str = Field(min_length=1, max_length=128)
    save_id: str = Field(min_length=1, max_length=128)
    player_uuid: str = Field(min_length=1, max_length=128)
    timestamp_ms: int = Field(default_factory=now_ms, ge=0)
    action_type: AllowedActionType
    outcome: ActionOutcome
    detail: str = Field(default="", max_length=400)


class CancellationRequest(AriaBaseModel):
    schema_version: str = Field(default=SCHEMA_VERSION)
    request_id: str = Field(min_length=1, max_length=128)
    session_id: str = Field(min_length=1, max_length=128)
    save_id: str = Field(min_length=1, max_length=128)
    player_uuid: str = Field(min_length=1, max_length=128)
    timestamp_ms: int = Field(default_factory=now_ms, ge=0)
    reason: str = Field(default="player_cancelled", max_length=200)


class CancellationResponse(AriaBaseModel):
    schema_version: str = Field(default=SCHEMA_VERSION)
    request_id: str
    cancelled: bool


class EventBatchRequest(AriaBaseModel):
    schema_version: str = Field(default=SCHEMA_VERSION)
    session_id: str = Field(min_length=1, max_length=128)
    save_id: str = Field(min_length=1, max_length=128)
    player_uuid: str = Field(min_length=1, max_length=128)
    events: list[GameEvent] = Field(min_length=1, max_length=64)
    snapshot: WorldSnapshot | None = None


class EventAckResponse(AriaBaseModel):
    schema_version: str = Field(default=SCHEMA_VERSION)
    accepted_event_ids: list[str] = Field(default_factory=list)
    deduplicated_event_ids: list[str] = Field(default_factory=list)
    proactive_reply: CompanionReplyResponse | None = None


class MemoryScopeRequest(AriaBaseModel):
    schema_version: str = Field(default=SCHEMA_VERSION)
    save_id: str = Field(min_length=1, max_length=128)
    player_uuid: str = Field(min_length=1, max_length=128)


class MemoryResetRequest(AriaBaseModel):
    schema_version: str = Field(default=SCHEMA_VERSION)
    save_id: str = Field(min_length=1, max_length=128)
    player_uuid: str = Field(min_length=1, max_length=128)
    confirm: bool = False
    confirm_save_id: str = Field(default="", max_length=128)


class ErrorResponse(AriaBaseModel):
    schema_version: str = Field(default=SCHEMA_VERSION)
    request_id: str = Field(default="")
    error_code: str = Field(min_length=1, max_length=64)
    message: str = Field(min_length=1, max_length=400)
    retryable: bool = False
    timestamp_ms: int = Field(default_factory=now_ms)


class ToolSpec(AriaBaseModel):
    name: str = Field(min_length=1, max_length=128)
    description: str = Field(min_length=1, max_length=600)
    parameters_schema: dict[str, Any] = Field(default_factory=dict)
    read_only: bool = True
    requires_live_game: bool = False


class ToolResult(AriaBaseModel):
    tool_name: str = Field(min_length=1, max_length=128)
    available: bool = True
    source: EvidenceSource = EvidenceSource.MCINSIGHT
    freshness_ms: int | None = None
    data: dict[str, Any] = Field(default_factory=dict)
    evidence: list[EvidenceRef] = Field(default_factory=list)
    unknown_reason: str | None = None
    source_url: str | None = None
    untrusted: bool = True


_EXPLICIT_FOLLOW_PATTERNS = [
    re.compile(r"^\s*(跟我来|跟我走|跟着我|过来跟我走|follow\s+me|come\s+with\s+me)\s*[!！。.]?\s*$", re.IGNORECASE),
    re.compile(r"(现在|立刻|马上)(跟我来|跟我走|跟着我)", re.IGNORECASE),
]

_EXPLICIT_STAY_PATTERNS = [
    re.compile(r"^\s*(在这里等我|在这等我|留在这里|待在这里|别动|站这里|stay\s+here|wait\s+here)\s*[!！。.]?\s*$", re.IGNORECASE),
    re.compile(r"(先|就)(在这里等我|在这等我|留在这里|待在这里)", re.IGNORECASE),
]

_DISCUSSION_ONLY_MARKERS = (
    "要不要",
    "是不是",
    "还是",
    "如果",
    "讨论",
    "觉得",
    "应该",
    "行不行",
    "好不好",
    "吗",
    "？",
    "?",
    "should ",
    "what if",
    "would ",
)


def detect_direct_local_command(message: str) -> AllowedActionType | None:
    """Detect unambiguous direct player movement commands; never trigger on discussion."""
    text = message.strip()
    if not text:
        return None
    lowered = text.lower()
    if any(marker in text or marker in lowered for marker in _DISCUSSION_ONLY_MARKERS):
        return None
    for pat in _EXPLICIT_FOLLOW_PATTERNS:
        if pat.search(text):
            return AllowedActionType.FOLLOW
    for pat in _EXPLICIT_STAY_PATTERNS:
        if pat.search(text):
            return AllowedActionType.STAY
    return None


def has_explicit_movement_intent(message: str, action_type: AllowedActionType) -> bool:
    """Validate that a movement action matches explicit player intent in the message."""
    if action_type in (AllowedActionType.NONE, AllowedActionType.LOOK_AT_PLAYER):
        return True
    detected = detect_direct_local_command(message)
    return detected == action_type
