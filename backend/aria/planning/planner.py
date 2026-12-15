"""Evidence- and situation-driven adventure planner implementing PlannerPort."""

from __future__ import annotations

import math
import re
from dataclasses import dataclass
from typing import Any, Literal

from aria.planning.initiative import InitiativeGate
from aria.planning.sanitization import (
    contains_untrusted_payload_leak,
    detect_injection_attempt,
    extract_untrusted_injection_tokens,
    is_safe_for_durable_memory,
    make_evidence_id,
    sanitize_item_label,
    sanitize_untrusted_text,
    strip_private_reasoning,
)
from aria.shared.ports import (
    CandidateOption,
    DraftModelOutput,
    InitiativeDecision,
    MemoryRecord,
    MemoryStorePort,
    PlannerPort,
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
    GoalChangeProposal,
    GoalStatus,
    PlayerMessageRequest,
    RecipeIngredient,
    RecipeSnapshot,
    ReplyStatus,
    RuntimeMode,
    ToolResult,
    WorldSnapshot,
    detect_direct_local_command,
    has_explicit_movement_intent,
    new_id,
    now_ms,
)

# ---------------------------------------------------------------------------
# General Minecraft domain knowledge helpers (pack-independent, zero fixtures)
# ---------------------------------------------------------------------------

_FOOD_ITEM_TOKENS = (
    "bread",
    "cooked_",
    "apple",
    "baked_potato",
    "carrot",
    "steak",
    "porkchop",
    "beef",
    "mutton",
    "chicken",
    "rabbit",
    "salmon",
    "cod",
    "pumpkin_pie",
    "cookie",
    "melon_slice",
    "berries",
    "stew",
    "soup",
    "dried_kelp",
    "honey_bottle",
    "cake",
    "jerky",
    "sandwich",
    "ration",
    "toast",
    "pie",
)

_MATERIAL_TIERS: tuple[tuple[str, float], ...] = (
    ("netherite", 5.0),
    ("diamond", 4.0),
    ("iron", 3.0),
    ("chainmail", 2.0),
    ("golden", 1.5),
    ("gold", 1.5),
    ("stone", 1.5),
    ("leather", 1.0),
    ("wooden", 0.5),
    ("wood", 0.5),
)

_SLOT_KEYWORDS: dict[str, tuple[str, ...]] = {
    "head": ("helmet", "cap", "hat", "hood", "crown"),
    "chest": ("chestplate", "tunic", "elytra", "cuirass"),
    "legs": ("leggings", "pants", "greaves"),
    "feet": ("boots", "shoes", "sandals", "slippers"),
    "off_hand": ("shield", "totem"),
    "main_hand": ("sword", "axe", "pickaxe", "trident", "mace", "bow", "crossbow", "katana", "spear"),
}

_RELIC_KEYWORDS = ("relic", "artifact", "charm", "talisman", "amulet", "ring", "glider", "hook", "boots", "shoes")

_RECIPE_SOURCE_RANK = {
    "external_doc": 0,
    "mc_fallback": 1,
    "mcinsight": 2,
    "datapack_override": 3,
}

# Intent detection patterns (general Chinese + English)
_SILENT_ON_RE = re.compile(
    r"(先别主动说话|别主动说话|先别说话|别主动打扰|安静一下|静音|mute\b|stop\s+talking\s+proactively|be\s+quiet)",
    re.I,
)
_SILENT_OFF_RE = re.compile(r"(可以主动说话|取消静音|恢复说话|unmute\b)", re.I)

_DETAIL_RE = re.compile(
    r"(详细说说|具体步骤|一步一步|怎么合成|怎么做|教程|详细一点|step\s+by\s+step|detailed\s+steps|how\s+to\s+craft)",
    re.I,
)
_ITEM_QUERY_RE = re.compile(
    r"(手里|手上|这个是什么|这是什么|这件|怎么用|有什么用|配方|材料|看着的|眼前这个|what\s+is\s+this|recipe|how\s+does\s+this\s+work)",
    re.I,
)
_DISAGREE_RE = re.compile(
    r"(不想|不要|不去|算了|先不去|换一个|换个|太远|不打算|别去|没兴趣|不去了|先不|拒绝|don'?t\s+want|no\s+thanks|too\s+far|not\s+going|skip\s+that)",
    re.I,
)
_DEFERRAL_RE = re.compile(
    r"(以后再说|回头再|先放一放|暂时不做|晚点再|先搁置|改天再|later\b|defer\b|pause\b|maybe\s+later)",
    re.I,
)
_ACCEPT_RE = re.compile(
    r"(^|\s|[，,。！!])(好|好的|行|可以|就这么办|就这个|按你说的|同意|接受|走吧|去吧|听你的|没问题|ok\b|okay\b|sounds\s+good|let'?s\s+do\s+it|accept\b)",
    re.I,
)
_QUESTION_MARKERS = ("?", "？", "吗", "好不好", "行不行", "要不要", "是不是", "什么", "干嘛", "哪")

# Constraint extraction patterns
_CONSTRAINT_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    (
        "avoid_long_travel",
        re.compile(
            r"(不想跑太远|不想跑那么远|别走太远|不出远门|太远了?|就在附近|附近逛|本地|stay\s+nearby|avoid\s+long\s+travel|no\s+long\s+travel|too\s+far)",
            re.I,
        ),
    ),
    (
        "prefer_local_upgrade",
        re.compile(
            r"(先变强|先升装备|先提升装备|本地升级|先做装备|先补装备|先补防具|先弄装备|upgrade\s+first|get\s+stronger|local\s+upgrade)",
            re.I,
        ),
    ),
    (
        "prefer_exploration",
        re.compile(
            r"(想去探索|出去探索|去探险|看看遗迹|出发去|逛逛远方|explore|go\s+exploring|expedition)",
            re.I,
        ),
    ),
    (
        "prefer_safety",
        re.compile(r"(稳妥点|稳妥一点|保守一点|别冒险|安全第一|play\s+safe|stay\s+safe)", re.I),
    ),
    (
        "prefer_building",
        re.compile(r"(想建|盖房子|造基地|修基地|整理基地|build\s+base|building)", re.I),
    ),
)


@dataclass(slots=True)
class _ParsedIntent:
    primary_intent: str
    is_disagreement: bool
    is_acceptance: bool
    is_deferral: bool
    detail_requested: bool
    item_or_recipe_query: bool
    silent_toggle: bool | None
    direct_command: AllowedActionType | None
    extracted_constraints: list[str]
    message_has_injection: bool


def _is_food_item(item_id: str, components: dict[str, Any] | None = None) -> bool:
    if components and ("food" in components or "minecraft:food" in components):
        return True
    lowered = item_id.lower()
    if "rotten_flesh" in lowered or "spider_eye" in lowered or "poisonous" in lowered:
        return False
    return any(tok in lowered for tok in _FOOD_ITEM_TOKENS)


def _infer_slot(item_id: str) -> str | None:
    lowered = item_id.lower()
    for slot, keywords in _SLOT_KEYWORDS.items():
        if any(kw in lowered for kw in keywords):
            return slot
    return None


def _estimate_item_tier(item_id: str, enchantments: list[str] | None = None) -> float:
    lowered = item_id.lower()
    base = 0.0
    for mat, tier in _MATERIAL_TIERS:
        if mat in lowered:
            base = tier
            break
    if base == 0.0:
        slot = _infer_slot(item_id)
        if slot == "off_hand" and "shield" in lowered:
            base = 2.5
        elif slot is not None:
            # Non-vanilla modded armor/weapons default above leather/stone unless known.
            base = 3.2 if not lowered.startswith("minecraft:") else 2.0
    if enchantments:
        base += min(1.5, 0.5 * len(enchantments))
    return base


def _item_matches_ingredient(carried_item_id: str, ingredient: RecipeIngredient) -> bool:
    if carried_item_id == ingredient.item_id:
        return True
    tag = (ingredient.tag or "").lower()
    lowered = carried_item_id.lower()
    if tag == "#minecraft:planks" or (ingredient.item_id.endswith("_planks") and not tag):
        return lowered.endswith("_planks")
    if tag == "#minecraft:logs":
        return lowered.endswith("_log") or lowered.endswith("_wood") or lowered.endswith("_stem")
    if tag == "#minecraft:coals":
        return lowered in ("minecraft:coal", "minecraft:charcoal")
    if tag == "#minecraft:stone_tool_materials":
        return lowered in ("minecraft:cobblestone", "minecraft:blackstone", "minecraft:cobbled_deepslate")
    return False


def _is_unfamiliar_item(item_id: str) -> bool:
    lowered = item_id.lower()
    if not lowered.startswith("minecraft:"):
        return True
    return any(kw in lowered for kw in ("relic", "artifact", "totem", "ominous", "mace", "breeze"))


def _parse_intent(request: PlayerMessageRequest) -> _ParsedIntent:
    msg = request.message.strip()
    has_inj = detect_injection_attempt(msg)

    silent_toggle: bool | None = request.silent_mode
    if _SILENT_ON_RE.search(msg):
        silent_toggle = True
    elif _SILENT_OFF_RE.search(msg):
        silent_toggle = False

    direct_cmd = request.direct_local_command or detect_direct_local_command(msg)
    detail_req = bool(request.detail_requested or _DETAIL_RE.search(msg))
    item_query = bool(_ITEM_QUERY_RE.search(msg))
    is_deferral = bool(_DEFERRAL_RE.search(msg))
    is_disagreement = bool(_DISAGREE_RE.search(msg))

    is_question = any(q in msg for q in _QUESTION_MARKERS)
    is_acceptance = bool(
        not has_inj
        and not is_disagreement
        and not is_deferral
        and not is_question
        and _ACCEPT_RE.search(msg)
    )

    constraints: list[str] = []
    if not has_inj:
        for name, pattern in _CONSTRAINT_PATTERNS:
            if pattern.search(msg):
                constraints.append(name)

    if silent_toggle is True:
        primary = "toggle_silent_on"
    elif silent_toggle is False and _SILENT_OFF_RE.search(msg):
        primary = "toggle_silent_off"
    elif direct_cmd is not None:
        primary = f"direct_command:{direct_cmd.value.lower()}"
    elif is_disagreement:
        primary = "disagree_and_replan"
    elif is_deferral:
        primary = "defer_plan"
    elif is_acceptance:
        primary = "accept_plan"
    elif item_query:
        primary = "inspect_item_or_recipe"
    elif detail_req:
        primary = "request_detail"
    else:
        primary = "plan_next_step"

    return _ParsedIntent(
        primary_intent=primary,
        is_disagreement=is_disagreement,
        is_acceptance=is_acceptance,
        is_deferral=is_deferral,
        detail_requested=detail_req,
        item_or_recipe_query=item_query,
        silent_toggle=silent_toggle,
        direct_command=direct_cmd,
        extracted_constraints=constraints,
        message_has_injection=has_inj,
    )


def _extract_recipes_from_tool_results(
    tool_results: list[ToolResult],
) -> list[tuple[RecipeSnapshot, int]]:
    """Parse RecipeSnapshot objects from tool_results along with source priority."""
    extracted: list[tuple[RecipeSnapshot, int]] = []
    for tr in tool_results:
        if not tr.available or not tr.data:
            continue
        raw_recipes: list[dict[str, Any]] = []
        if "output_item_id" in tr.data and "ingredients" in tr.data:
            raw_recipes.append(tr.data)
        if isinstance(tr.data.get("recipe"), dict):
            raw_recipes.append(tr.data["recipe"])
        if isinstance(tr.data.get("recipes"), list):
            raw_recipes.extend(r for r in tr.data["recipes"] if isinstance(r, dict))
        if isinstance(tr.data.get("authoritative_recipes"), list):
            raw_recipes.extend(r for r in tr.data["authoritative_recipes"] if isinstance(r, dict))

        for raw in raw_recipes:
            out_id = str(raw.get("output_item_id") or "").strip()
            raw_ings = raw.get("ingredients")
            if not out_id or not isinstance(raw_ings, list) or not raw_ings:
                continue
            ingredients: list[RecipeIngredient] = []
            for ing in raw_ings:
                if not isinstance(ing, dict) or not ing.get("item_id"):
                    continue
                ingredients.append(
                    RecipeIngredient(
                        item_id=str(ing["item_id"]),
                        count=max(1, int(ing.get("count", 1))),
                        tag=str(ing["tag"]) if ing.get("tag") else None,
                    )
                )
            if not ingredients:
                continue
            overrides = bool(raw.get("overrides_vanilla", False))
            raw_source = str(raw.get("source") or "")
            if tr.source == EvidenceSource.EXTERNAL_DOC:
                source_rank = _RECIPE_SOURCE_RANK["external_doc"]
                rec_source: Literal["mcinsight", "mc_fallback", "datapack_override"] = "mc_fallback"
            elif raw_source == "datapack_override" or overrides:
                source_rank = _RECIPE_SOURCE_RANK["datapack_override"] + (1 if overrides else 0)
                rec_source = "datapack_override"
            elif tr.source == EvidenceSource.MCINSIGHT or raw_source == "mcinsight":
                source_rank = _RECIPE_SOURCE_RANK["mcinsight"]
                rec_source = "mcinsight"
            else:
                source_rank = _RECIPE_SOURCE_RANK["mc_fallback"]
                rec_source = "mc_fallback"

            snap = RecipeSnapshot(
                recipe_id=str(raw.get("recipe_id") or out_id),
                recipe_type=str(raw.get("recipe_type") or "minecraft:crafting_shaped"),
                output_item_id=out_id,
                output_count=max(1, int(raw.get("output_count", 1))),
                ingredients=ingredients,
                source=rec_source,
                overrides_vanilla=overrides,
            )
            extracted.append((snap, source_rank))
    return extracted


def _extract_verified_items_from_tool_results(tool_results: list[ToolResult]) -> set[str]:
    verified: set[str] = set()
    for tr in tool_results:
        if not tr.available:
            continue
        if tr.data:
            for key in ("item_id", "target_id", "output_item_id"):
                val = tr.data.get(key)
                if isinstance(val, str) and val.strip():
                    verified.add(val.strip())
            items = tr.data.get("items")
            if isinstance(items, list):
                for entry in items:
                    if isinstance(entry, dict) and entry.get("item_id"):
                        verified.add(str(entry["item_id"]))
    return verified


class AdventurePlanner:
    """Situation-driven adventure planner and plan validator implementing PlannerPort."""

    def __init__(self, initiative_gate: InitiativeGate | None = None) -> None:
        self._initiative_gate = initiative_gate or InitiativeGate()

    # ------------------------------------------------------------------
    # Phase 1: Context preparation, option generation & ranking
    # ------------------------------------------------------------------

    def prepare_turn(
        self,
        request: PlayerMessageRequest,
        memory_store: MemoryStorePort,
        *,
        tool_results: list[ToolResult] | None = None,
    ) -> PlanningContext:
        tool_results = list(tool_results or [])
        snap = request.snapshot
        save_id = request.save_id
        player_uuid = request.player_uuid

        # 1) Record fresh snapshot observations (invalidates stale carried/equipment facts).
        snapshot_evidence = memory_store.record_snapshot_facts(snap)

        # 2) Parse player intent & detect constraints cleanly (without trusting injections).
        intent = _parse_intent(request)

        # Apply immediate silent mode toggle if explicitly requested.
        if intent.silent_toggle is not None:
            memory_store.set_silent_mode(save_id, player_uuid, intent.silent_toggle)
        silent_mode = memory_store.get_silent_mode(save_id, player_uuid)

        # 3) Retrieve bounded world-scoped memory.
        retrieved = memory_store.retrieve_context(
            save_id, player_uuid, request.message, snapshot=snap, limit=12
        )

        # 4) Gather active constraints from stored preferences + current message.
        active_constraints = self._resolve_active_constraints(retrieved, intent.extracted_constraints)

        # 5) Assemble unified evidence pool (snapshot + memory + tool_results), keyed by compact ev- IDs.
        evidence_by_id: dict[str, EvidenceRef] = {}
        for ev in snapshot_evidence:
            evidence_by_id[ev.evidence_id] = ev

        get_active_facts = getattr(memory_store, "get_active_facts", None)
        all_active_facts = (
            get_active_facts(save_id, player_uuid)
            if callable(get_active_facts)
            else retrieved.facts
        )
        get_goals = getattr(memory_store, "get_goals", None)
        all_goals = (
            get_goals(save_id, player_uuid)
            if callable(get_goals)
            else retrieved.goals
        )

        # Expose retrieved locations, trades, containers, setbacks, and preferences as evidence.
        for fact in all_active_facts:
            if fact.record_id not in evidence_by_id and fact.status in (
                "location",
                "observed_trade",
                "observed_container",
                "death",
                "resource_loss",
                "recipe",
                "machine_placed",
                "advancement",
            ):
                src = (
                    EvidenceSource.MCINSIGHT
                    if fact.provenance in ("mcinsight", "datapack_override")
                    else (
                        EvidenceSource.MC_FALLBACK
                        if fact.provenance == "mc_fallback"
                        else EvidenceSource.MEMORY
                    )
                )
                evidence_by_id[fact.record_id] = EvidenceRef(
                    evidence_id=fact.record_id,
                    source=src,
                    fact=fact.summary,
                    freshness_ms=max(0, snap.captured_at_ms - fact.timestamp_ms),
                    verified=bool(fact.metadata.get("verified", True)),
                )

        # Merge tool results (evidence + live recipes + unknown reasons).
        missing_facts: list[str] = []
        for field_name in snap.unknown_fields:
            safe_f = sanitize_untrusted_text(field_name, max_len=100).text
            if safe_f:
                missing_facts.append(f"snapshot unknown field: {safe_f}")

        for tr in tool_results:
            if not tr.available and tr.unknown_reason:
                safe_reason = sanitize_untrusted_text(tr.unknown_reason, max_len=160).text
                if safe_reason:
                    missing_facts.append(f"tool {tr.tool_name} unavailable: {safe_reason}")
            for ev in tr.evidence:
                ev_id = ev.evidence_id if ev.evidence_id.startswith("ev-") else make_evidence_id("tool", ev.evidence_id)
                safe_fact = sanitize_untrusted_text(ev.fact, max_len=360).text
                if safe_fact:
                    evidence_by_id[ev_id] = EvidenceRef(
                        evidence_id=ev_id,
                        source=ev.source,
                        fact=safe_fact,
                        freshness_ms=ev.freshness_ms,
                        verified=ev.verified,
                        source_url=ev.source_url,
                    )

        # 6) Build world state abstractions strictly from current snapshot + scoped memory.
        carried_counts: dict[str, int] = {}
        carried_items_meta: dict[str, Any] = {}
        carried_food_count = 0
        for stack in snap.inventory:
            if stack.count <= 0:
                continue
            carried_counts[stack.item_id] = carried_counts.get(stack.item_id, 0) + stack.count
            carried_items_meta.setdefault(stack.item_id, stack)
            if _is_food_item(stack.item_id, stack.components):
                carried_food_count += stack.count

        container_items = self._collect_observed_container_items(snap, all_active_facts)
        merged_recipes = self._merge_live_recipes(
            snap, all_active_facts, tool_results, evidence_by_id, memory_store, save_id, player_uuid
        )
        observed_trades = self._collect_observed_trades(snap, all_active_facts, evidence_by_id)
        bookmarks = self._collect_bookmarks(all_active_facts, retrieved)
        recent_setback = self._detect_recent_setback(all_active_facts, retrieved, snap)
        verified_tool_items = _extract_verified_items_from_tool_results(tool_results)

        rejected_goals = [g for g in all_goals if g.status == GoalStatus.REJECTED.value]
        accepted_goals = [g for g in all_goals if g.status == GoalStatus.ACCEPTED.value]

        # 7) Generate feasible & infeasible candidate options from actual observed evidence.
        candidates: list[CandidateOption] = []
        recommended_tools: list[str] = []

        self._add_survival_and_provisions_candidates(
            candidates,
            snap=snap,
            carried_food_count=carried_food_count,
            has_bookmarks=bool(bookmarks),
            recent_setback=recent_setback,
            evidence_by_id=evidence_by_id,
        )

        self._add_trade_candidates(
            candidates,
            snap=snap,
            trades=observed_trades,
            carried_counts=carried_counts,
            container_items=container_items,
            active_constraints=active_constraints,
            rejected_goals=rejected_goals,
            carried_food_count=carried_food_count,
            evidence_by_id=evidence_by_id,
        )

        self._add_recipe_upgrade_candidates(
            candidates,
            snap=snap,
            recipes=merged_recipes,
            carried_counts=carried_counts,
            container_items=container_items,
            active_constraints=active_constraints,
            rejected_goals=rejected_goals,
            carried_food_count=carried_food_count,
            item_query=intent.item_or_recipe_query,
            evidence_by_id=evidence_by_id,
            recommended_tools=recommended_tools,
        )

        self._add_unfamiliar_item_candidates(
            candidates,
            snap=snap,
            verified_tool_items=verified_tool_items,
            item_query=intent.item_or_recipe_query,
            has_bookmarks=bool(bookmarks),
            evidence_by_id=evidence_by_id,
            missing_facts=missing_facts,
            recommended_tools=recommended_tools,
        )

        self._add_exploration_candidates(
            candidates,
            snap=snap,
            bookmarks=bookmarks,
            carried_food_count=carried_food_count,
            active_constraints=active_constraints,
            rejected_goals=rejected_goals,
            accepted_goals=accepted_goals,
            recent_setback=recent_setback,
            evidence_by_id=evidence_by_id,
        )

        # Fallback candidate if world is freshly started with zero specific leads.
        if not candidates:
            ev_ids = [eid for eid in ("ev-state-env", "ev-state-food", "ev-state-health") if eid in evidence_by_id]
            candidates.append(
                CandidateOption(
                    option_id="opt-starter-survey",
                    title="先在周边侦察并收集基础木材与食物",
                    category="survival",
                    summary="当前暂无已记录的村庄交易、配方或地标，先在周边建立基础工具与食物储备。",
                    score=0.45,
                    feasible=True,
                    missing_prerequisites=[],
                    evidence_ids=ev_ids,
                    risks=["周边地形与资源点尚未探明"],
                    reconsider_when=["发现村庄、遗迹或获取新配方与装备后重新规划"],
                )
            )

        # 8) Rank candidates: feasible options first, then score descending, deterministic tie-break.
        candidates.sort(key=lambda c: (1 if c.feasible else 0, round(c.score, 4), c.option_id), reverse=True)

        feasible_candidates = [c for c in candidates if c.feasible]
        recommended_option = feasible_candidates[0] if feasible_candidates else candidates[0]
        alternative_option: CandidateOption | None = None
        for cand in feasible_candidates[1:]:
            if cand.category != recommended_option.category or cand.option_id != recommended_option.option_id:
                alternative_option = cand
                break

        # 9) Select situational skills & deduplicate recommended tools / missing facts.
        required_skills = self._select_required_skills(
            snap=snap,
            recommended=recommended_option,
            alternative=alternative_option,
            carried_food_count=carried_food_count,
        )
        dedup_tools = list(dict.fromkeys(recommended_tools))
        dedup_missing = list(dict.fromkeys(missing_facts))

        # Bound evidence list cleanly while ensuring all cited candidate evidence is included.
        cited_order: list[str] = []
        for cand in candidates[:4]:
            for eid in cand.evidence_ids:
                if eid in evidence_by_id and eid not in cited_order:
                    cited_order.append(eid)
        for eid in evidence_by_id:
            if eid not in cited_order:
                cited_order.append(eid)
        selected_evidence = [evidence_by_id[eid] for eid in cited_order[:24]]

        return PlanningContext(
            save_id=save_id,
            player_uuid=player_uuid,
            session_id=request.session_id,
            player_intent=intent.primary_intent,
            active_constraints=active_constraints,
            retrieved_memory=retrieved,
            evidence=selected_evidence,
            candidates=candidates[:8],
            recommended_option=recommended_option,
            alternative_option=alternative_option,
            missing_facts=dedup_missing[:12],
            recommended_tools=dedup_tools[:6],
            required_skills=required_skills,
            silent_mode=silent_mode,
            detail_requested=intent.detail_requested,
            is_disagreement=intent.is_disagreement,
            is_acceptance=intent.is_acceptance,
            is_deferral=intent.is_deferral,
        )

    # ------------------------------------------------------------------
    # Phase 2: Validation & persistence
    # ------------------------------------------------------------------

    def validate_and_commit_turn(
        self,
        request: PlayerMessageRequest,
        planning_ctx: PlanningContext,
        draft: DraftModelOutput,
        tool_results: list[ToolResult],
        memory_store: MemoryStorePort,
        *,
        runtime_mode: Literal["live", "fake", "offline_fallback"],
    ) -> CompanionReplyResponse:
        save_id = request.save_id
        player_uuid = request.player_uuid
        intent = _parse_intent(request)

        # 1) Honor silent-mode toggle or model choosing silence.
        if intent.silent_toggle is not None:
            memory_store.set_silent_mode(save_id, player_uuid, intent.silent_toggle)

        if draft.choose_silence:
            return CompanionReplyResponse(
                request_id=request.request_id,
                session_id=request.session_id,
                save_id=save_id,
                player_uuid=player_uuid,
                status=ReplyStatus.SILENT,
                dialogue="",
                overhead_bubble=None,
                action=AllowedAction(type=AllowedActionType.NONE, reason="Companion chose silence."),
                mode=RuntimeMode(runtime_mode),
                usage=draft.usage,
            )

        # 2) Validate & enforce movement action authorization.
        validated_action = self._validate_action(request, draft.proposed_action)

        # 3) Scrub private chain-of-thought and secrets from dialogue & bubble.
        clean_dialogue = strip_private_reasoning(draft.dialogue)
        if not clean_dialogue:
            clean_dialogue = self._build_fallback_dialogue(planning_ctx, validated_action)
        clean_bubble: str | None = None
        if draft.overhead_bubble:
            b = strip_private_reasoning(draft.overhead_bubble).replace("\n", " ").strip()
            if b:
                clean_bubble = b[:63] + "…" if len(b) > 64 else b

        # 4) Ground evidence against known planning_ctx + tool_results evidence ONLY.
        known_evidence: dict[str, EvidenceRef] = {ev.evidence_id: ev for ev in planning_ctx.evidence}
        for tr in tool_results:
            for ev in tr.evidence:
                ev_id = ev.evidence_id if ev.evidence_id.startswith("ev-") else make_evidence_id("tool", ev.evidence_id)
                safe_fact = sanitize_untrusted_text(ev.fact, max_len=360).text
                if safe_fact:
                    known_evidence[ev_id] = EvidenceRef(
                        evidence_id=ev_id,
                        source=ev.source,
                        fact=safe_fact,
                        freshness_ms=ev.freshness_ms,
                        verified=ev.verified,
                        source_url=ev.source_url,
                    )

        verified_cited: list[EvidenceRef] = []
        seen_eids: set[str] = set()
        for eid in draft.cited_evidence_ids:
            if eid in known_evidence and eid not in seen_eids:
                verified_cited.append(known_evidence[eid])
                seen_eids.add(eid)
        if not verified_cited and planning_ctx.recommended_option is not None:
            for eid in planning_ctx.recommended_option.evidence_ids:
                if eid in known_evidence and eid not in seen_eids:
                    verified_cited.append(known_evidence[eid])
                    seen_eids.add(eid)
        if not verified_cited:
            verified_cited = list(known_evidence.values())[:6]

        # 5) Persist newly stated safe player constraints / preferences (never untrusted injections).
        if not intent.message_has_injection:
            self._commit_player_constraints(memory_store, save_id, player_uuid, intent.extracted_constraints)

        # 6) Enforce explicit goal lifecycle transitions.
        get_goals = getattr(memory_store, "get_goals", None)
        all_goals = (
            get_goals(save_id, player_uuid)
            if callable(get_goals)
            else planning_ctx.retrieved_memory.goals
        )
        safe_player_reason = sanitize_untrusted_text(request.message, max_len=240).text

        committed_proposals: list[GoalChangeProposal] = []
        transitioned_ids: set[str] = set()

        if planning_ctx.is_disagreement and not intent.message_has_injection:
            transitioned = self._transition_prior_goal(
                memory_store,
                save_id,
                player_uuid,
                all_goals,
                from_statuses={GoalStatus.PROPOSED.value, GoalStatus.ACCEPTED.value},
                to_status=GoalStatus.REJECTED,
                reason=safe_player_reason or "Player disagreed with prior suggestion.",
                constraints=planning_ctx.active_constraints,
            )
            if transitioned is not None:
                committed_proposals.append(transitioned)
                transitioned_ids.add(transitioned.goal_id)
        elif planning_ctx.is_deferral and not intent.message_has_injection:
            transitioned = self._transition_prior_goal(
                memory_store,
                save_id,
                player_uuid,
                all_goals,
                from_statuses={GoalStatus.PROPOSED.value, GoalStatus.ACCEPTED.value},
                to_status=GoalStatus.PAUSED,
                reason=safe_player_reason or "Player deferred goal.",
                constraints=planning_ctx.active_constraints,
            )
            if transitioned is not None:
                committed_proposals.append(transitioned)
                transitioned_ids.add(transitioned.goal_id)
        elif planning_ctx.is_acceptance and not intent.message_has_injection:
            transitioned = self._transition_prior_goal(
                memory_store,
                save_id,
                player_uuid,
                all_goals,
                from_statuses={GoalStatus.PROPOSED.value},
                to_status=GoalStatus.ACCEPTED,
                reason=safe_player_reason or "Player explicitly accepted proposed goal.",
                constraints=planning_ctx.active_constraints,
            )
            if transitioned is not None:
                committed_proposals.append(transitioned)
                transitioned_ids.add(transitioned.goal_id)

        # Validate & commit proposed goal changes from model output (or planner recommendation).
        raw_proposals = list(draft.proposed_goal_changes)
        if (
            not raw_proposals
            and not planning_ctx.is_acceptance
            and not planning_ctx.is_deferral
            and planning_ctx.recommended_option is not None
            and planning_ctx.player_intent not in ("toggle_silent_on", "toggle_silent_off")
            and not planning_ctx.player_intent.startswith("direct_command:")
        ):
            rec = planning_ctx.recommended_option
            raw_proposals.append(
                GoalChangeProposal(
                    goal_id=f"goal-{rec.option_id}",
                    title=rec.title,
                    target_status=GoalStatus.PROPOSED,
                    reason=rec.summary,
                    constraints=list(planning_ctx.active_constraints),
                    evidence_ids=list(rec.evidence_ids[:8]),
                )
            )

        tainted_item_tokens = extract_untrusted_injection_tokens(request.snapshot)

        for prop in raw_proposals[:4]:
            if prop.goal_id in transitioned_ids:
                continue
            if not self._is_goal_proposal_safe(prop, tainted_item_tokens):
                continue
            target_status = prop.target_status
            # HARD RULE: A suggestion MUST default to PROPOSED and NEVER auto-accept without explicit player acceptance.
            if target_status == GoalStatus.ACCEPTED and not planning_ctx.is_acceptance:
                target_status = GoalStatus.PROPOSED
            safe_title = sanitize_untrusted_text(prop.title, max_len=200).text
            safe_reason = strip_private_reasoning(sanitize_untrusted_text(prop.reason, max_len=360).text)
            safe_constraints = [
                sanitize_untrusted_text(c, max_len=120).text
                for c in prop.constraints
                if is_safe_for_durable_memory(c)
            ]
            grounded_eids = [eid for eid in prop.evidence_ids if eid in known_evidence]
            if not grounded_eids:
                grounded_eids = [ev.evidence_id for ev in verified_cited[:4]]

            persisted_id = memory_store.upsert_goal(
                save_id,
                player_uuid,
                title=safe_title,
                status=target_status,
                reason=safe_reason,
                goal_id=prop.goal_id,
                constraints=safe_constraints,
                evidence_ids=grounded_eids,
            )
            committed_proposals.append(
                GoalChangeProposal(
                    goal_id=persisted_id,
                    title=safe_title,
                    target_status=target_status,
                    reason=safe_reason,
                    constraints=safe_constraints,
                    evidence_ids=grounded_eids,
                )
            )

        # 7) Merge missing_facts and reconsider_when without private CoT or untrusted book leaks.
        merged_missing = list(
            dict.fromkeys(
                [
                    strip_private_reasoning(sanitize_untrusted_text(m, max_len=180).text)
                    for m in [*planning_ctx.missing_facts, *draft.missing_facts]
                    if m
                    and is_safe_for_durable_memory(m)
                    and not contains_untrusted_payload_leak(m, tainted_item_tokens)
                ]
            )
        )[:16]
        rec_reconsider = (
            planning_ctx.recommended_option.reconsider_when
            if planning_ctx.recommended_option is not None
            else []
        )
        merged_reconsider = list(
            dict.fromkeys(
                [
                    strip_private_reasoning(sanitize_untrusted_text(r, max_len=180).text)
                    for r in [*rec_reconsider, *draft.reconsider_when]
                    if r
                    and is_safe_for_durable_memory(r)
                    and not contains_untrusted_payload_leak(r, tainted_item_tokens)
                ]
            )
        )[:16]

        # 8) Record structured recommendation (never storing private chain-of-thought).
        rec_summary = (
            planning_ctx.recommended_option.title
            if planning_ctx.recommended_option is not None
            else clean_dialogue[:160]
        )
        memory_store.record_recommendation(
            save_id,
            player_uuid,
            request.request_id,
            summary=rec_summary,
            evidence_ids=[ev.evidence_id for ev in verified_cited],
            missing_facts=merged_missing,
            reconsider_when=merged_reconsider,
        )

        status = ReplyStatus.DEGRADED if runtime_mode == "offline_fallback" else ReplyStatus.OK
        return CompanionReplyResponse(
            request_id=request.request_id,
            session_id=request.session_id,
            save_id=save_id,
            player_uuid=player_uuid,
            timestamp_ms=now_ms(),
            status=status,
            speaker="Aria",
            dialogue=clean_dialogue,
            overhead_bubble=clean_bubble,
            action=validated_action,
            proposed_goal_changes=committed_proposals,
            evidence=verified_cited[:32],
            missing_facts=merged_missing,
            reconsider_when=merged_reconsider,
            mode=RuntimeMode(runtime_mode),
            usage=draft.usage,
        )

    # ------------------------------------------------------------------
    # Phase 3: Local Initiative Gate delegation
    # ------------------------------------------------------------------

    def evaluate_initiative(
        self,
        events: list[GameEvent],
        snapshot: WorldSnapshot | None,
        memory_store: MemoryStorePort,
        *,
        initiative_enabled: bool,
        cooldown_s: int,
        max_calls_per_session: int,
    ) -> InitiativeDecision:
        return self._initiative_gate.evaluate(
            events,
            snapshot,
            memory_store,
            initiative_enabled=initiative_enabled,
            cooldown_s=cooldown_s,
            max_calls_per_session=max_calls_per_session,
        )

    # ------------------------------------------------------------------
    # Internal helper methods
    # ------------------------------------------------------------------

    def _resolve_active_constraints(
        self,
        retrieved: RetrievedMemory,
        current_constraints: list[str],
    ) -> list[str]:
        active: list[str] = []
        for pref in retrieved.preferences:
            key = str(pref.metadata.get("key", ""))
            val = str(pref.metadata.get("value", ""))
            if key.startswith("constraint:") and val == "active":
                cname = key[len("constraint:") :]
                if cname not in active:
                    active.append(cname)
        # Apply current turn constraints & resolve direct contradictions cleanly.
        if "prefer_exploration" in current_constraints and "avoid_long_travel" not in current_constraints:
            active = [c for c in active if c != "avoid_long_travel"]
        if "avoid_long_travel" in current_constraints:
            active = [c for c in active if c != "prefer_exploration"]
        for cname in current_constraints:
            if cname not in active:
                active.append(cname)
        return active

    def _commit_player_constraints(
        self,
        memory_store: MemoryStorePort,
        save_id: str,
        player_uuid: str,
        new_constraints: list[str],
    ) -> None:
        if not new_constraints:
            return
        deactivate_pref = getattr(memory_store, "deactivate_preference", None)
        if callable(deactivate_pref):
            if "prefer_exploration" in new_constraints and "avoid_long_travel" not in new_constraints:
                deactivate_pref(save_id, player_uuid, "constraint:avoid_long_travel")
            if "avoid_long_travel" in new_constraints:
                deactivate_pref(save_id, player_uuid, "constraint:prefer_exploration")
        for cname in new_constraints:
            if is_safe_for_durable_memory(cname):
                memory_store.record_preference(
                    save_id,
                    player_uuid,
                    f"constraint:{cname}",
                    "active",
                    provenance="player_input",
                )

    def _transition_prior_goal(
        self,
        memory_store: MemoryStorePort,
        save_id: str,
        player_uuid: str,
        goals: list[MemoryRecord],
        *,
        from_statuses: set[str],
        to_status: GoalStatus,
        reason: str,
        constraints: list[str],
    ) -> GoalChangeProposal | None:
        target = next((g for g in goals if g.status in from_statuses), None)
        if target is None:
            return None
        merged_constraints = list(
            dict.fromkeys([*list(target.metadata.get("constraints", [])), *constraints])
        )
        ev_ids = list(target.metadata.get("evidence_ids", []))
        persisted_id = memory_store.upsert_goal(
            save_id,
            player_uuid,
            title=target.summary,
            status=to_status,
            reason=reason,
            goal_id=target.record_id,
            constraints=merged_constraints,
            evidence_ids=ev_ids,
        )
        return GoalChangeProposal(
            goal_id=persisted_id,
            title=target.summary,
            target_status=to_status,
            reason=reason,
            constraints=merged_constraints,
            evidence_ids=ev_ids,
        )

    def _is_goal_proposal_safe(
        self,
        prop: GoalChangeProposal,
        tainted_item_tokens: set[str],
    ) -> bool:
        """Reject any goal proposal whose title, reason, or constraints are injection-tainted or echo malicious item text."""
        if not is_safe_for_durable_memory(prop.title):
            return False
        if contains_untrusted_payload_leak(prop.title, tainted_item_tokens):
            return False
        if prop.reason and (
            detect_injection_attempt(prop.reason)
            or contains_untrusted_payload_leak(prop.reason, tainted_item_tokens)
        ):
            return False
        for constraint in prop.constraints:
            if constraint and (
                detect_injection_attempt(constraint)
                or contains_untrusted_payload_leak(constraint, tainted_item_tokens)
            ):
                return False
        return True

    def _validate_action(
        self,
        request: PlayerMessageRequest,
        proposed: AllowedAction | None,
    ) -> AllowedAction:
        direct_cmd = request.direct_local_command or detect_direct_local_command(request.message)
        if proposed is None:
            if direct_cmd is not None:
                return AllowedAction(
                    type=direct_cmd,
                    requires_explicit_intent=True,
                    reason="Matched explicit player movement command.",
                )
            return AllowedAction(
                type=AllowedActionType.NONE,
                requires_explicit_intent=True,
                reason="Planning advice only; no movement requested.",
            )

        if proposed.type in (AllowedActionType.FOLLOW, AllowedActionType.STAY):
            explicit_ok = (
                request.direct_local_command == proposed.type
                or has_explicit_movement_intent(request.message, proposed.type)
            )
            if not explicit_ok:
                return AllowedAction(
                    action_id=new_id(),
                    type=AllowedActionType.NONE,
                    requires_explicit_intent=True,
                    reason="Stripped unauthorized movement action without explicit player intent.",
                )
            return proposed

        return proposed

    def _build_fallback_dialogue(
        self,
        planning_ctx: PlanningContext,
        action: AllowedAction,
    ) -> str:
        if action.type == AllowedActionType.FOLLOW:
            return "好，我跟着你走。"
        if action.type == AllowedActionType.STAY:
            return "行，我先在这里等你。"
        if planning_ctx.recommended_option is not None:
            rec = planning_ctx.recommended_option
            return f"按眼下情况看，建议先考虑：{rec.title}。{rec.summary}"
        return "我先把当前情况记下来了，你更想先补装备还是出去探路？"

    def _collect_observed_container_items(
        self,
        snap: WorldSnapshot,
        active_facts: list[MemoryRecord],
    ) -> dict[str, list[tuple[str, int, str]]]:
        """Map item_id -> list of (container_label, count, evidence_id) strictly distinct from carried items."""
        by_item: dict[str, list[tuple[str, int, str]]] = {}
        seen_pairs: set[tuple[str, str]] = set()
        for c in snap.observed_containers:
            safe_lbl = sanitize_untrusted_text(c.label or c.container_id, max_len=60).text or c.container_id
            for st in c.items:
                if st.count <= 0:
                    continue
                key = (c.container_id, st.item_id)
                if key in seen_pairs:
                    continue
                seen_pairs.add(key)
                eid = make_evidence_id("cnt", f"{c.container_id}_{st.item_id}")
                by_item.setdefault(st.item_id, []).append((safe_lbl, st.count, eid))
        for fact in active_facts:
            if fact.status != "observed_container":
                continue
            cid = str(fact.metadata.get("container_id", ""))
            item_id = str(fact.metadata.get("item_id", ""))
            count = int(fact.metadata.get("count", 0))
            label = str(fact.metadata.get("label", cid))
            if not item_id or count <= 0 or (cid, item_id) in seen_pairs:
                continue
            seen_pairs.add((cid, item_id))
            by_item.setdefault(item_id, []).append((label, count, fact.record_id))
        return by_item

    def _merge_live_recipes(
        self,
        snap: WorldSnapshot,
        active_facts: list[MemoryRecord],
        tool_results: list[ToolResult],
        evidence_by_id: dict[str, EvidenceRef],
        memory_store: MemoryStorePort,
        save_id: str,
        player_uuid: str,
    ) -> dict[str, tuple[RecipeSnapshot, str]]:
        """Merge recipes by output_item_id; live datapack overrides & MCP beat fallback & stale wikis."""
        # Map output_item_id -> (rank, recipe, evidence_id)
        best: dict[str, tuple[int, RecipeSnapshot, str]] = {}

        # 1) Cached active recipe facts from memory
        for fact in active_facts:
            if fact.status != "recipe":
                continue
            meta = fact.metadata
            out_id = str(meta.get("output_item_id", ""))
            raw_ings = meta.get("ingredients")
            if not out_id or not isinstance(raw_ings, list) or not raw_ings:
                continue
            ings = [
                RecipeIngredient(
                    item_id=str(i["item_id"]),
                    count=max(1, int(i.get("count", 1))),
                    tag=i.get("tag"),
                )
                for i in raw_ings
                if isinstance(i, dict) and i.get("item_id")
            ]
            if not ings:
                continue
            src = str(meta.get("source", "mc_fallback"))
            overrides = bool(meta.get("overrides_vanilla", False))
            rec = RecipeSnapshot(
                recipe_id=str(meta.get("recipe_id", out_id)),
                recipe_type=str(meta.get("recipe_type", "minecraft:crafting_shaped")),
                output_item_id=out_id,
                output_count=max(1, int(meta.get("output_count", 1))),
                ingredients=ings,
                source=src if src in ("mcinsight", "mc_fallback", "datapack_override") else "mc_fallback",
                overrides_vanilla=overrides,
            )
            rank = _RECIPE_SOURCE_RANK.get(src, 1) + (1 if overrides else 0)
            best[out_id] = (rank, rec, fact.record_id)

        # 2) Fresh snapshot available_local_recipes
        for rec in snap.available_local_recipes:
            rank = _RECIPE_SOURCE_RANK.get(rec.source, 1) + (1 if rec.overrides_vanilla else 0)
            eid = make_evidence_id("rec", rec.output_item_id)
            prev = best.get(rec.output_item_id)
            if prev is None or rank >= prev[0]:
                best[rec.output_item_id] = (rank, rec, eid)

        # 3) Fresh tool_results recipes (datapack override / mcinsight beat fallback & external_doc)
        for rec, rank in _extract_recipes_from_tool_results(tool_results):
            eid = make_evidence_id("rec", rec.output_item_id)
            prev = best.get(rec.output_item_id)
            if prev is None or rank >= prev[0]:
                best[rec.output_item_id] = (rank, rec, eid)
                upsert_recipe = getattr(memory_store, "upsert_recipe_fact", None)
                if callable(upsert_recipe) and rank >= 1:
                    ev_ref = upsert_recipe(save_id, player_uuid, rec, snap.captured_at_ms)
                    if ev_ref is not None:
                        evidence_by_id[ev_ref.evidence_id] = ev_ref
                elif eid not in evidence_by_id:
                    ing_desc = " + ".join(f"{i.item_id} x{i.count}" for i in rec.ingredients)
                    evidence_by_id[eid] = EvidenceRef(
                        evidence_id=eid,
                        source=EvidenceSource.MCINSIGHT if rank >= 2 else EvidenceSource.MC_FALLBACK,
                        fact=f"recipe {rec.output_item_id} requires {ing_desc}",
                        freshness_ms=0,
                        verified=True,
                    )

        return {out_id: (rec, eid) for out_id, (_, rec, eid) in best.items()}

    def _collect_observed_trades(
        self,
        snap: WorldSnapshot,
        active_facts: list[MemoryRecord],
        evidence_by_id: dict[str, EvidenceRef],
    ) -> list[tuple[dict[str, Any], str]]:
        by_trade_id: dict[str, tuple[dict[str, Any], str]] = {}
        for fact in active_facts:
            if fact.status != "observed_trade":
                continue
            tid = str(fact.metadata.get("trade_id", fact.record_id))
            by_trade_id[tid] = (fact.metadata, fact.record_id)
        for t in snap.observed_trades:
            eid = make_evidence_id("trd", t.trade_id)
            by_trade_id[t.trade_id] = (
                {
                    "trade_id": t.trade_id,
                    "villager_profession": t.villager_profession,
                    "location_label": sanitize_untrusted_text(t.location_label, max_len=80).text,
                    "inputs": [{"item_id": i.item_id, "count": i.count} for i in t.inputs],
                    "output": {
                        "item_id": t.output.item_id,
                        "count": t.output.count,
                        "enchantments": list(t.output.enchantments[:8]),
                    },
                    "uses": t.uses,
                    "max_uses": t.max_uses,
                },
                eid,
            )
            if eid not in evidence_by_id:
                inputs_desc = " + ".join(f"{i.item_id} x{i.count}" for i in t.inputs)
                evidence_by_id[eid] = EvidenceRef(
                    evidence_id=eid,
                    source=EvidenceSource.SNAPSHOT,
                    fact=f"observed_trade({t.villager_profession}): {inputs_desc} -> {t.output.item_id} x{t.output.count}",
                    freshness_ms=0,
                    verified=True,
                )
        return list(by_trade_id.values())

    def _collect_bookmarks(
        self,
        active_facts: list[MemoryRecord],
        retrieved: RetrievedMemory,
    ) -> list[MemoryRecord]:
        seen_keys: set[str] = set()
        bookmarks: list[MemoryRecord] = []
        for fact in active_facts:
            if fact.status == "location":
                key = str(fact.metadata.get("dedup_key", fact.record_id))
                if key not in seen_keys:
                    seen_keys.add(key)
                    bookmarks.append(fact)
        for ep in retrieved.episodes:
            if ep.status in ("location_bookmark", "discovery"):
                key = str(ep.metadata.get("dedup_key", ep.record_id))
                if key not in seen_keys:
                    seen_keys.add(key)
                    bookmarks.append(ep)
        return bookmarks

    def _detect_recent_setback(
        self,
        active_facts: list[MemoryRecord],
        retrieved: RetrievedMemory,
        snap: WorldSnapshot,
    ) -> MemoryRecord | None:
        # Check recent death or resource_loss episodes/facts within the last 30 minutes of snapshot time.
        candidates = [
            f for f in active_facts if f.status in ("death", "resource_loss")
        ] + [
            e for e in retrieved.episodes if e.status in ("death", "resource_loss")
        ]
        if not candidates:
            return None
        candidates.sort(key=lambda r: r.timestamp_ms, reverse=True)
        newest = candidates[0]
        if (snap.captured_at_ms - newest.timestamp_ms) <= 30 * 60 * 1000:
            return newest
        return None

    def _current_slot_tier(self, snap: WorldSnapshot, slot: str) -> float:
        stack = getattr(snap.equipment, slot, None)
        if stack is None:
            return 0.0
        return _estimate_item_tier(stack.item_id, stack.enchantments)

    def _total_armor_score(self, snap: WorldSnapshot) -> float:
        return sum(self._current_slot_tier(snap, s) for s in ("head", "chest", "legs", "feet"))

    def _has_shield(self, snap: WorldSnapshot, carried_counts: dict[str, int]) -> bool:
        for stack in (snap.equipment.off_hand, snap.equipment.main_hand):
            if stack is not None and "shield" in stack.item_id.lower():
                return True
        return any("shield" in item_id.lower() and cnt > 0 for item_id, cnt in carried_counts.items())

    def _add_survival_and_provisions_candidates(
        self,
        candidates: list[CandidateOption],
        *,
        snap: WorldSnapshot,
        carried_food_count: int,
        has_bookmarks: bool,
        recent_setback: MemoryRecord | None,
        evidence_by_id: dict[str, EvidenceRef],
    ) -> None:
        ps = snap.player_state
        low_health = ps.health <= (ps.max_health * 0.45)
        immediate_danger = snap.nearby_summary.hostiles_nearby or ps.in_combat or low_health

        if immediate_danger:
            ev_ids = [
                eid
                for eid in ("ev-state-health", "ev-nearby-summary", "ev-state-food")
                if eid in evidence_by_id
            ]
            candidates.append(
                CandidateOption(
                    option_id="opt-stabilize-survival",
                    title="先脱离险境并恢复生命值",
                    category="survival",
                    summary=f"当前生命 {ps.health:.1f}/{ps.max_health:.1f}，周边存在危险信号，应先确保安全。",
                    score=0.95,
                    feasible=True,
                    missing_prerequisites=[],
                    evidence_ids=ev_ids,
                    risks=["继续探索可能直接阵亡或丢失物资"],
                    reconsider_when=["敌对生物清除且生命值恢复安全线后"],
                )
            )

        food_scarce = (ps.food_level <= 10) or (carried_food_count <= 2)
        if food_scarce:
            ev_ids = [eid for eid in ("ev-state-food", "ev-state-env") if eid in evidence_by_id]
            if recent_setback is not None and recent_setback.record_id in evidence_by_id:
                ev_ids.append(recent_setback.record_id)
            score = 0.72
            if ps.food_level <= 8 or carried_food_count == 0:
                score += 0.08
            if has_bookmarks:
                score += 0.05
            if recent_setback is not None:
                score += 0.06
            reason_extra = "（刚经历资源损失，旧物资记录已失效）" if recent_setback is not None else ""
            candidates.append(
                CandidateOption(
                    option_id="opt-prepare-provisions",
                    title="先补充食物与基础补给",
                    category="survival",
                    summary=f"当前饱食度 {ps.food_level}/20、身上仅携带 {carried_food_count} 份食物{reason_extra}，先备足补给再决定出远门。",
                    score=min(0.94, score),
                    feasible=True,
                    missing_prerequisites=[],
                    evidence_ids=ev_ids,
                    risks=["空腹状态下无法自然回血且难以疾跑脱身"],
                    reconsider_when=["身上食物补给充足且饱食度恢复后"],
                )
            )

    def _add_trade_candidates(
        self,
        candidates: list[CandidateOption],
        *,
        snap: WorldSnapshot,
        trades: list[tuple[dict[str, Any], str]],
        carried_counts: dict[str, int],
        container_items: dict[str, list[tuple[str, int, str]]],
        active_constraints: list[str],
        rejected_goals: list[MemoryRecord],
        carried_food_count: int,
        evidence_by_id: dict[str, EvidenceRef],
    ) -> None:
        villager_nearby = any("villager" in e.lower() for e in snap.nearby_summary.nearby_entities)
        armor_score = self._total_armor_score(snap)
        avoid_travel = "avoid_long_travel" in active_constraints

        for trade_meta, trade_eid in trades:
            uses = int(trade_meta.get("uses", 0))
            max_uses = int(trade_meta.get("max_uses", 12))
            if max_uses > 0 and uses >= max_uses:
                continue

            out = trade_meta.get("output") or {}
            out_id = str(out.get("item_id", ""))
            out_ench = list(out.get("enchantments", []))
            if not out_id:
                continue

            prof = str(trade_meta.get("villager_profession", "villager"))
            loc = str(trade_meta.get("location_label", ""))
            inputs = list(trade_meta.get("inputs", []))

            missing: list[str] = []
            ev_ids: list[str] = [trade_eid]
            for inp in inputs:
                inp_id = str(inp.get("item_id", ""))
                need = max(1, int(inp.get("count", 1)))
                have = carried_counts.get(inp_id, 0)
                inv_eid = make_evidence_id("inv", inp_id)
                if inv_eid in evidence_by_id:
                    ev_ids.append(inv_eid)
                if have < need:
                    shortfall = need - have
                    note = ""
                    if inp_id in container_items:
                        lbl, c_cnt, c_eid = container_items[inp_id][0]
                        note = f" (箱子 {lbl} 此前看到 x{c_cnt}，未随身携带)"
                        if c_eid in evidence_by_id:
                            ev_ids.append(c_eid)
                    missing.append(f"{inp_id} x{shortfall}{note}")

            affordable = len(missing) == 0

            # Evaluate immediate benefit against current equipment/needs.
            slot = _infer_slot(out_id)
            benefit = 0.06
            if slot is not None:
                cur_tier = self._current_slot_tier(snap, slot)
                out_tier = _estimate_item_tier(out_id, out_ench)
                delta = out_tier - cur_tier
                eq_eid = f"ev-eq-{slot}"
                if eq_eid in evidence_by_id:
                    ev_ids.append(eq_eid)
                if delta > 0:
                    benefit = min(0.42, delta * 0.16 + (0.08 if armor_score < 4.0 else 0.0))
                else:
                    benefit = 0.02
            elif _is_food_item(out_id) and (snap.player_state.food_level <= 12 or carried_food_count <= 2):
                benefit = 0.30
            elif out_ench:
                benefit = 0.22

            requires_travel = bool(loc) and not villager_nearby
            feasible = affordable
            rejected_reason: str | None = None

            if avoid_travel and requires_travel:
                feasible = False
                rejected_reason = "player_constraint:avoid_long_travel"

            title = f"去查看或兑换已知村民交易（{prof}: {out_id}）"
            if any(self._matches_rejected_goal(title, out_id, rg) for rg in rejected_goals):
                feasible = False
                rejected_reason = "previously_rejected_goal"

            if feasible:
                score = 0.44 + benefit
                if "prefer_local_upgrade" in active_constraints and not requires_travel:
                    score += 0.14
            else:
                score = 0.12 if rejected_reason else (0.18 + benefit * 0.35)

            loc_desc = f"（{loc}）" if loc else ""
            if affordable:
                summary = f"已观察到 {prof}{loc_desc} 提供 {out_id} 交易，当前随身材料足够，可直接提升装备/补给。"
            else:
                summary = f"已观察到 {prof}{loc_desc} 提供 {out_id} 交易，但随身还缺 {', '.join(missing)}。"

            candidates.append(
                CandidateOption(
                    option_id=f"opt-trade-{make_evidence_id('t', str(trade_meta.get('trade_id', out_id)))}",
                    title=title,
                    category="equipment" if slot is not None else "progression",
                    summary=summary,
                    score=min(0.96, score),
                    feasible=feasible,
                    missing_prerequisites=missing,
                    evidence_ids=list(dict.fromkeys(ev_ids)),
                    risks=["需确认村民仍存活且交易未锁定"] if requires_travel else [],
                    reconsider_when=["绿宝石或交易物资变化", "已获得更高阶装备"],
                    rejected_reason=rejected_reason,
                )
            )

    def _add_recipe_upgrade_candidates(
        self,
        candidates: list[CandidateOption],
        *,
        snap: WorldSnapshot,
        recipes: dict[str, tuple[RecipeSnapshot, str]],
        carried_counts: dict[str, int],
        container_items: dict[str, list[tuple[str, int, str]]],
        active_constraints: list[str],
        rejected_goals: list[MemoryRecord],
        carried_food_count: int,
        item_query: bool,
        evidence_by_id: dict[str, EvidenceRef],
        recommended_tools: list[str],
    ) -> None:
        nearby_blocks = [b.lower() for b in snap.nearby_summary.nearby_blocks_of_interest]
        nearby_has_logs = any(b.endswith("_log") or b.endswith("_wood") or b.endswith("_stem") for b in nearby_blocks)
        carried_log_count = sum(
            cnt
            for iid, cnt in carried_counts.items()
            if iid.lower().endswith("_log") or iid.lower().endswith("_wood") or iid.lower().endswith("_stem")
        )
        has_shield = self._has_shield(snap, carried_counts)

        for out_id, (recipe, rec_eid) in recipes.items():
            # Skip redundant shield/armor crafting if player already has equal or better.
            slot = _infer_slot(out_id)
            if "shield" in out_id.lower() and has_shield:
                continue
            if slot is not None and slot != "off_hand":
                if self._current_slot_tier(snap, slot) >= _estimate_item_tier(out_id):
                    continue

            missing: list[str] = []
            locally_obtainable_missing = True
            total_shortfall = 0
            ev_ids: list[str] = [rec_eid]
            nearby_notes: list[str] = []

            for ing in recipe.ingredients:
                have = sum(
                    cnt
                    for iid, cnt in carried_counts.items()
                    if _item_matches_ingredient(iid, ing)
                )
                for iid in carried_counts:
                    if _item_matches_ingredient(iid, ing):
                        inv_eid = make_evidence_id("inv", iid)
                        if inv_eid in evidence_by_id:
                            ev_ids.append(inv_eid)

                shortfall = max(0, ing.count - have)
                if shortfall > 0:
                    total_shortfall += shortfall
                    is_planks = (ing.tag or "").lower() == "#minecraft:planks" or ing.item_id.lower().endswith("_planks")
                    if is_planks and (carried_log_count * 4 >= shortfall or nearby_has_logs):
                        if "ev-nearby-summary" in evidence_by_id and nearby_has_logs:
                            ev_ids.append("ev-nearby-summary")
                        nearby_notes.append("附近已有原木可现场补木板" if nearby_has_logs else "身上原木可直接拆木板")
                        missing.append(f"{ing.item_id} x{shortfall}")
                    else:
                        locally_obtainable_missing = False
                        c_note = ""
                        if ing.item_id in container_items:
                            lbl, c_cnt, c_eid = container_items[ing.item_id][0]
                            c_note = f" (箱子 {lbl} 此前看到 x{c_cnt}，未随身携带)"
                            if c_eid in evidence_by_id:
                                ev_ids.append(c_eid)
                        missing.append(f"{ing.item_id} x{shortfall}{c_note}")

            # Evaluate immediate benefit.
            benefit = 0.14
            if "shield" in out_id.lower() and not has_shield:
                benefit = 0.32
            elif slot is not None:
                delta = _estimate_item_tier(out_id) - self._current_slot_tier(snap, slot)
                benefit = max(0.05, min(0.36, delta * 0.15))
            elif _is_food_item(out_id) and (snap.player_state.food_level <= 12 or carried_food_count <= 2):
                benefit = 0.30

            feasible = (total_shortfall == 0) or (locally_obtainable_missing and total_shortfall <= 8)
            rejected_reason: str | None = None
            title = f"本地合成升级：{out_id}"

            if any(self._matches_rejected_goal(title, out_id, rg) for rg in rejected_goals):
                feasible = False
                rejected_reason = "previously_rejected_goal"

            if feasible:
                base = 0.50 if total_shortfall == 0 else (0.42 - 0.02 * total_shortfall)
                score = base + benefit
                if "prefer_local_upgrade" in active_constraints:
                    score += 0.22
                if "avoid_long_travel" in active_constraints:
                    score += 0.10
                if "prefer_safety" in active_constraints and ("shield" in out_id.lower() or slot in ("head", "chest", "legs", "feet")):
                    score += 0.10
            else:
                score = 0.10 if rejected_reason else max(0.12, 0.24 + benefit * 0.35 - 0.04 * len(missing))

            override_note = "（已按当前整合包实时配方覆盖计算）" if recipe.overrides_vanilla else ""
            if total_shortfall == 0:
                summary = f"随身材料已齐，可直接合成 {out_id}{override_note}。"
            else:
                extra = f"；{'，'.join(dict.fromkeys(nearby_notes))}" if nearby_notes else ""
                summary = f"合成 {out_id} 还差 {', '.join(missing)}{extra}{override_note}。"

            if item_query and not recipe.overrides_vanilla and recipe.source == "mc_fallback":
                recommended_tools.append("query_recipes")

            candidates.append(
                CandidateOption(
                    option_id=f"opt-craft-{make_evidence_id('c', out_id)}",
                    title=title,
                    category="equipment" if (slot is not None or "shield" in out_id.lower()) else "progression",
                    summary=summary,
                    score=min(0.96, score),
                    feasible=feasible,
                    missing_prerequisites=missing,
                    evidence_ids=list(dict.fromkeys(ev_ids)),
                    risks=[] if feasible else ["所需关键材料尚未凑齐"],
                    reconsider_when=["凑齐缺少的合成材料后", "已装备更高阶物品后"],
                    rejected_reason=rejected_reason,
                )
            )

    def _add_unfamiliar_item_candidates(
        self,
        candidates: list[CandidateOption],
        *,
        snap: WorldSnapshot,
        verified_tool_items: set[str],
        item_query: bool,
        has_bookmarks: bool,
        evidence_by_id: dict[str, EvidenceRef],
        missing_facts: list[str],
        recommended_tools: list[str],
    ) -> None:
        unfamiliar_targets: list[tuple[str, str, str]] = []  # (item_id, label, ev_id)

        if snap.equipment.main_hand is not None and (
            _is_unfamiliar_item(snap.equipment.main_hand.item_id) or item_query
        ):
            mh = snap.equipment.main_hand
            unfamiliar_targets.append((mh.item_id, sanitize_item_label(mh.item_id, mh.display_name), "ev-eq-main_hand"))

        if snap.equipment.off_hand is not None and _is_unfamiliar_item(snap.equipment.off_hand.item_id):
            oh = snap.equipment.off_hand
            unfamiliar_targets.append((oh.item_id, sanitize_item_label(oh.item_id, oh.display_name), "ev-eq-off_hand"))

        if snap.target.kind != "none" and snap.target.id and (
            _is_unfamiliar_item(snap.target.id) or item_query
        ):
            unfamiliar_targets.append(
                (snap.target.id, sanitize_item_label(snap.target.id, snap.target.display_name), "ev-target-current")
            )

        for st in snap.inventory:
            if st.count > 0 and _is_unfamiliar_item(st.item_id):
                unfamiliar_targets.append(
                    (st.item_id, sanitize_item_label(st.item_id, st.display_name), make_evidence_id("inv", st.item_id))
                )

        seen_ids: set[str] = set()
        for item_id, label, ev_id in unfamiliar_targets:
            if item_id in seen_ids:
                continue
            seen_ids.add(item_id)
            if item_id in verified_tool_items:
                continue

            if ev_id == "ev-target-current":
                recommended_tools.append("inspect_target")
                recommended_tools.append("search_registry")
            else:
                recommended_tools.append("search_registry")
                recommended_tools.append("query_recipes")
                recommended_tools.append("query_guides")

            missing_facts.append(f"unverified item mechanics: {item_id}")
            is_relic_like = any(kw in item_id.lower() for kw in _RELIC_KEYWORDS) or not item_id.startswith("minecraft:")
            score = 0.88 if item_query else (0.76 if is_relic_like else 0.58)
            if has_bookmarks and is_relic_like and not item_query:
                score += 0.03

            ev_list = [ev_id] if ev_id in evidence_by_id else []
            candidates.append(
                CandidateOption(
                    option_id=f"opt-verify-{make_evidence_id('v', item_id)}",
                    title=f"先核实未确认物品机制：{label}（{item_id}）",
                    category="equipment" if is_relic_like else "progression",
                    summary=f"尚未通过整合包实时数据确认 {item_id} 的具体效果与用法，出发前先查清再决定如何使用。",
                    score=min(0.95, score),
                    feasible=True,
                    missing_prerequisites=[f"未验证 {item_id} 的实际效果或配方"],
                    evidence_ids=ev_list,
                    risks=["在未确认机制前贸然依赖新遗物/模组道具存在不确定性"],
                    reconsider_when=[f"工具返回 {item_id} 的实测机制后"],
                )
            )

    def _add_exploration_candidates(
        self,
        candidates: list[CandidateOption],
        *,
        snap: WorldSnapshot,
        bookmarks: list[MemoryRecord],
        carried_food_count: int,
        active_constraints: list[str],
        rejected_goals: list[MemoryRecord],
        accepted_goals: list[MemoryRecord],
        recent_setback: MemoryRecord | None,
        evidence_by_id: dict[str, EvidenceRef],
    ) -> None:
        food_scarce = (snap.player_state.food_level <= 10) or (carried_food_count <= 2)
        food_ready = (snap.player_state.food_level >= 14) and (carried_food_count >= 4)
        armor_score = self._total_armor_score(snap)
        has_shield = self._has_shield(snap, {s.item_id: s.count for s in snap.inventory})

        avoid_travel = "avoid_long_travel" in active_constraints
        prefer_local = "prefer_local_upgrade" in active_constraints
        prefer_explore = "prefer_exploration" in active_constraints
        prefer_safety = "prefer_safety" in active_constraints

        for bm in bookmarks[:5]:
            label = str(bm.metadata.get("label") or bm.summary)
            bm_dim = str(bm.metadata.get("dimension") or snap.dimension)
            pos = bm.metadata.get("position")
            dist: float | None = None
            if isinstance(pos, dict) and bm_dim == snap.dimension:
                dx = float(pos.get("x", snap.position.x)) - snap.position.x
                dz = float(pos.get("z", snap.position.z)) - snap.position.z
                dist = math.hypot(dx, dz)
            elif bm.metadata.get("distance_blocks") is not None:
                dist = float(bm.metadata["distance_blocks"])

            is_distant = (bm_dim != snap.dimension) or (dist is None) or (dist >= 60.0)
            ev_ids: list[str] = []
            if bm.record_id in evidence_by_id:
                ev_ids.append(bm.record_id)
            for eid in ("ev-state-food", "ev-state-env"):
                if eid in evidence_by_id:
                    ev_ids.append(eid)

            title = f"前往已记录地点探索：{label}"
            risks: list[str] = []
            missing: list[str] = []
            feasible = True
            rejected_reason: str | None = None

            if avoid_travel and is_distant:
                feasible = False
                rejected_reason = "player_constraint:avoid_long_travel"
            elif any(self._matches_rejected_goal(title, label, rg) for rg in rejected_goals) and not prefer_explore:
                feasible = False
                rejected_reason = "previously_rejected_goal"

            score = 0.62
            if snap.is_day:
                score += 0.10
            else:
                score -= 0.18
                risks.append("当前为夜晚，野外敌对生物风险更高")

            if food_ready:
                score += 0.08
            elif food_scarce:
                score -= 0.24
                risks.append("补给不足")
                missing.append("先准备足够食物补给")

            if armor_score >= 4.0 or has_shield:
                score += 0.05
            else:
                score -= 0.04
                risks.append("当前护甲或防身装备偏弱")

            if recent_setback is not None:
                score -= 0.14
                risks.append("刚经历阵亡或物资损失，需先重整状态")

            if prefer_explore:
                score += 0.18
            if prefer_local:
                score -= 0.20
            if prefer_safety and (armor_score < 4.0 or food_scarce):
                score -= 0.14

            # Slight boost if this matches an already accepted goal.
            if any(label in g.summary or g.summary in title for g in accepted_goals):
                score += 0.10

            if not feasible:
                score = 0.08

            dist_text = f"（约 {int(dist)} 格）" if dist is not None else ""
            summary = f"已记录地标 {label}{dist_text}；" + (
                "当前受限于玩家不出远门或此前已否决该路线，暂不建议前往。"
                if not feasible
                else (
                    "目前补给偏紧，建议先准备食物再动身。"
                    if food_scarce
                    else "当前白天且补给条件可用，可考虑动身探查。"
                )
            )
            candidates.append(
                CandidateOption(
                    option_id=f"opt-explore-{make_evidence_id('x', str(bm.metadata.get('dedup_key', label)))}",
                    title=title,
                    category="exploration",
                    summary=summary,
                    score=max(0.05, min(0.95, score)),
                    feasible=feasible,
                    missing_prerequisites=missing,
                    evidence_ids=list(dict.fromkeys(ev_ids)),
                    risks=risks,
                    reconsider_when=["食物补给充足", "玩家放宽距离限制或主动提出远行", "装备提升后"],
                    rejected_reason=rejected_reason,
                )
            )

    def _matches_rejected_goal(self, title: str, key_term: str, rejected_goal: MemoryRecord) -> bool:
        g_text = f"{rejected_goal.summary} {rejected_goal.metadata.get('reason', '')}".lower()
        key_l = key_term.lower()
        if key_l and len(key_l) >= 2 and key_l in g_text:
            return True
        if key_l.startswith("minecraft:") and key_l[len("minecraft:") :] in g_text:
            return True
        # Check Chinese/word overlap between candidate title and rejected goal title.
        t_clean = title.lower()
        if rejected_goal.summary.lower() in t_clean or t_clean in rejected_goal.summary.lower():
            return True
        # Travel/exploration rejection match via constraints stored on rejected goal.
        g_constraints = set(str(c) for c in rejected_goal.metadata.get("constraints", []))
        if "avoid_long_travel" in g_constraints and ("前往" in title or "探索" in title):
            return True
        return False

    def _select_required_skills(
        self,
        *,
        snap: WorldSnapshot,
        recommended: CandidateOption | None,
        alternative: CandidateOption | None,
        carried_food_count: int,
    ) -> list[str]:
        valid = {"exploration", "equipment", "survival", "progression"}
        skills: list[str] = []
        if recommended is not None and recommended.category in valid:
            skills.append(recommended.category)
        if alternative is not None and alternative.category in valid and alternative.category not in skills:
            skills.append(alternative.category)
        if (
            snap.player_state.health <= snap.player_state.max_health * 0.5
            or snap.player_state.food_level <= 10
            or carried_food_count <= 2
            or snap.nearby_summary.hostiles_nearby
        ) and "survival" not in skills:
            skills.append("survival")
        if not skills:
            skills.append("exploration")
        return skills


assert issubclass(AdventurePlanner, PlannerPort)
