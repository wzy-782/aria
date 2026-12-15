"""Explicit deterministic offline fake provider for development and tests.

Selected ONLY when config.mode == "fake". Never impersonates live cloud inference
and never switches on scenario names; drives real tool calls and grounds output
solely in the structured context, memory, snapshot, and tool results supplied.
"""

from __future__ import annotations

import asyncio
import json
import re
from typing import Any, Literal

from aria.providers.openai_compatible import ProviderCancelledError
from aria.shared.ports import ProviderMessage, ProviderResponse, ProviderToolCall
from aria.shared.schemas import (
    AllowedActionType,
    GoalStatus,
    ToolSpec,
    detect_direct_local_command,
)

CONTEXT_START_MARKER = "<<<ARIA_CONTEXT_JSON>>>"
CONTEXT_END_MARKER = "<<<END_ARIA_CONTEXT_JSON>>>"

_RECIPE_HINT_RE = re.compile(r"(合成|配方|怎么做|做个|做一把|造|补齐|盾|craft|recipe)", re.IGNORECASE)
_ITEM_HINT_RE = re.compile(r"(手里|拿着|这个|物品|装备|遗物|饰品|是什么|干嘛用|item|held)", re.IGNORECASE)


def _extract_context(messages: list[ProviderMessage]) -> dict[str, Any]:
    for msg in reversed(messages):
        if msg.role != "user":
            continue
        start = msg.content.find(CONTEXT_START_MARKER)
        end = msg.content.find(CONTEXT_END_MARKER)
        if start != -1 and end != -1 and end > start:
            raw = msg.content[start + len(CONTEXT_START_MARKER) : end].strip()
            try:
                parsed = json.loads(raw)
                if isinstance(parsed, dict):
                    return parsed
            except json.JSONDecodeError:
                pass
    return {}


def _extract_tool_history(messages: list[ProviderMessage]) -> tuple[set[str], list[dict[str, Any]]]:
    called_names: set[str] = set()
    results: list[dict[str, Any]] = []
    for msg in messages:
        if msg.role == "assistant" and msg.tool_calls:
            for tc in msg.tool_calls:
                func = tc.get("function") if isinstance(tc, dict) else None
                if isinstance(func, dict) and isinstance(func.get("name"), str):
                    called_names.add(func["name"])
        elif msg.role == "tool":
            if msg.name:
                called_names.add(msg.name)
            try:
                parsed = json.loads(msg.content)
                if isinstance(parsed, dict):
                    results.append(parsed)
            except json.JSONDecodeError:
                results.append({"tool_name": msg.name or "unknown", "raw": msg.content})
    return called_names, results


def _inventory_counts(snapshot: dict[str, Any]) -> dict[str, int]:
    counts: dict[str, int] = {}
    for item in snapshot.get("inventory") or []:
        if not isinstance(item, dict):
            continue
        item_id = str(item.get("item_id") or "")
        count = int(item.get("count") or 0)
        if item_id:
            counts[item_id] = counts.get(item_id, 0) + count
    return counts


def _pick_target_item_id(context: dict[str, Any]) -> str:
    snapshot = context.get("snapshot") or {}
    planning = context.get("planning") or {}
    message = str(context.get("player_message") or "")

    # 1. Explicit item_id mentioned directly in message (e.g., minecraft:shield or mod:item)
    match = re.search(r"\b([a-z0-9_]+:[a-z0-9_./-]+)\b", message)
    if match:
        return match.group(1)

    # 2. Target block/entity
    target = snapshot.get("target") or {}
    if isinstance(target, dict) and target.get("kind") in ("block", "entity") and target.get("id"):
        return str(target["id"])

    # 3. Main-hand / off-hand held item
    equipment = snapshot.get("equipment") or {}
    for slot in ("main_hand", "off_hand"):
        held = equipment.get(slot)
        if isinstance(held, dict) and held.get("item_id"):
            # If the message asks about recipes and local recipes exist, prefer recipe output
            if not _RECIPE_HINT_RE.search(message):
                return str(held["item_id"])

    # 4. Local recipes available in snapshot
    recipes = snapshot.get("available_local_recipes") or []
    for rec in recipes:
        if isinstance(rec, dict) and rec.get("output_item_id"):
            return str(rec["output_item_id"])

    # 5. Missing facts or recommended option clues
    rec_opt = planning.get("recommended_option") or {}
    if isinstance(rec_opt, dict):
        text = f"{rec_opt.get('title', '')} {rec_opt.get('summary', '')}"
        m2 = re.search(r"\b([a-z0-9_]+:[a-z0-9_./-]+)\b", text)
        if m2:
            return m2.group(1)

    # 6. First held or inventory item
    main_hand = equipment.get("main_hand")
    if isinstance(main_hand, dict) and main_hand.get("item_id"):
        return str(main_hand["item_id"])
    inv = snapshot.get("inventory") or []
    if inv and isinstance(inv[0], dict) and inv[0].get("item_id"):
        return str(inv[0]["item_id"])
    return "minecraft:shield"


def _build_tool_args(spec: ToolSpec, context: dict[str, Any]) -> dict[str, Any]:
    schema = spec.parameters_schema or {}
    props = schema.get("properties") if isinstance(schema, dict) else None
    if not isinstance(props, dict) or not props:
        return {}

    item_id = _pick_target_item_id(context)
    snapshot = context.get("snapshot") or {}
    target = snapshot.get("target") or {}
    args: dict[str, Any] = {}

    for key in props:
        lower = key.lower()
        if lower in ("item_id", "item", "output_item_id", "target_item", "id"):
            args[key] = item_id
        elif lower in ("recipe_id", "recipe"):
            recipes = snapshot.get("available_local_recipes") or []
            args[key] = (
                str(recipes[0]["recipe_id"])
                if recipes and isinstance(recipes[0], dict) and recipes[0].get("recipe_id")
                else item_id
            )
        elif lower in ("block_id", "block"):
            args[key] = str(target.get("id") or item_id)
        elif lower in ("query", "keyword", "term"):
            args[key] = item_id
        elif lower == "dimension":
            args[key] = str(snapshot.get("dimension") or "minecraft:overworld")
    return args


def _select_tools_to_call(
    tools: list[ToolSpec],
    context: dict[str, Any],
    already_called: set[str],
) -> list[ProviderToolCall]:
    if not tools:
        return []
    available = {t.name: t for t in tools}
    planning = context.get("planning") or {}
    message = str(context.get("player_message") or "")

    # Never issue tools for direct local movement commands.
    if detect_direct_local_command(message) is not None:
        return []

    chosen_names: list[str] = []
    for name in planning.get("recommended_tools") or []:
        if isinstance(name, str) and name in available and name not in already_called and name not in chosen_names:
            chosen_names.append(name)

    if not chosen_names and not already_called:
        wants_recipe = bool(_RECIPE_HINT_RE.search(message))
        wants_item = bool(_ITEM_HINT_RE.search(message))
        if wants_recipe:
            for name in available:
                if "recipe" in name.lower():
                    chosen_names.append(name)
                    break
        elif wants_item:
            for name in available:
                if any(tok in name.lower() for tok in ("item", "inspect", "target", "inventory")):
                    chosen_names.append(name)
                    break

    calls: list[ProviderToolCall] = []
    for idx, name in enumerate(chosen_names[:2]):
        spec = available[name]
        calls.append(
            ProviderToolCall(
                call_id=f"fake_call_{len(already_called) + idx + 1}",
                name=name,
                arguments=_build_tool_args(spec, context),
            )
        )
    return calls


def _summarize_recipe_gaps(
    tool_results: list[dict[str, Any]],
    inv_counts: dict[str, int],
) -> tuple[list[str], list[str]]:
    """Compute grounded recipe requirements and missing counts from live tool results."""
    notes: list[str] = []
    missing_items: list[str] = []
    for res in tool_results:
        if not res.get("available", False):
            continue
        data = res.get("data") or {}
        recipes: list[dict[str, Any]] = []
        if isinstance(data.get("recipes"), list):
            recipes.extend(r for r in data["recipes"] if isinstance(r, dict))
        elif isinstance(data.get("recipe"), dict):
            recipes.append(data["recipe"])
        elif isinstance(data.get("ingredients"), list):
            recipes.append(data)

        for rec in recipes[:2]:
            out_id = str(rec.get("output_item_id") or rec.get("recipe_id") or "")
            ings = rec.get("ingredients") or []
            if not isinstance(ings, list) or not ings:
                continue
            parts: list[str] = []
            shortfalls: list[str] = []
            for ing in ings:
                if not isinstance(ing, dict):
                    continue
                ing_id = str(ing.get("item_id") or "")
                try:
                    need = int(ing.get("count") or 1)
                except (TypeError, ValueError):
                    need = 1
                if not ing_id:
                    continue
                have = inv_counts.get(ing_id, 0)
                short_name = ing_id.split(":", 1)[-1]
                parts.append(f"{short_name}x{need}")
                if have < need:
                    shortfalls.append(f"{short_name}还差{need - have}个（身上有{have}个）")
                    missing_items.append(f"need {ing_id} x{need - have}")
            if parts:
                label = out_id.split(":", 1)[-1] if out_id else "该配方"
                override_tag = "（当前整合包配方）" if rec.get("overrides_vanilla") else ""
                if shortfalls:
                    notes.append(f"{label}{override_tag}需要{' + '.join(parts)}，目前{'，'.join(shortfalls)}。")
                else:
                    notes.append(f"{label}{override_tag}需要{' + '.join(parts)}，你身上材料已经齐了。")
    return notes, missing_items


class DeterministicFakeProvider:
    """Explicit offline fake provider (`mode="fake"`) driven strictly by prompt context & tool results."""

    @property
    def mode(self) -> Literal["live", "fake"]:
        return "fake"

    @property
    def provider_name(self) -> str:
        return "deterministic_fake"

    async def aclose(self) -> None:
        return None

    async def complete(
        self,
        messages: list[ProviderMessage],
        tools: list[ToolSpec],
        *,
        timeout_s: float,
        max_output_tokens: int,
        cancel_event: asyncio.Event | None = None,
    ) -> ProviderResponse:
        del timeout_s, max_output_tokens
        if cancel_event is not None and cancel_event.is_set():
            raise ProviderCancelledError()

        context = _extract_context(messages)
        called_names, tool_results = _extract_tool_history(messages)

        tool_calls = _select_tools_to_call(tools, context, called_names)
        if tool_calls:
            return ProviderResponse(
                content="",
                tool_calls=tool_calls,
                usage=None,
                raw_model="deterministic-fake",
                finish_reason="tool_calls",
            )

        payload = self._synthesize_draft(context, tool_results)
        return ProviderResponse(
            content=json.dumps(payload, ensure_ascii=False),
            tool_calls=[],
            usage=None,
            raw_model="deterministic-fake",
            finish_reason="stop",
        )

    def _synthesize_draft(
        self,
        context: dict[str, Any],
        tool_results: list[dict[str, Any]],
    ) -> dict[str, Any]:
        message = str(context.get("player_message") or "")
        snapshot = context.get("snapshot") or {}
        planning = context.get("planning") or {}
        memory = context.get("memory") or {}
        detail_requested = bool(context.get("detail_requested", False))
        initiative_topic = context.get("initiative_topic")

        # Collect grounded evidence IDs and unknown/missing facts.
        cited_ids: list[str] = []
        for ev in planning.get("evidence") or []:
            if isinstance(ev, dict) and ev.get("evidence_id"):
                eid = str(ev["evidence_id"])
                if eid not in cited_ids:
                    cited_ids.append(eid)

        missing_facts: list[str] = [
            str(m) for m in (planning.get("missing_facts") or []) if isinstance(m, str) and m.strip()
        ]
        unavailable_tools: list[str] = []
        tool_fact_snippets: list[str] = []

        for res in tool_results:
            tname = str(res.get("tool_name") or "tool")
            if not res.get("available", False):
                reason = str(res.get("unknown_reason") or "tool_unavailable")
                unavailable_tools.append(f"{tname}({reason})")
                note = f"{tname}: {reason}"
                if note not in missing_facts:
                    missing_facts.append(note)
                continue
            for ev in res.get("evidence") or []:
                if isinstance(ev, dict) and ev.get("evidence_id"):
                    eid = str(ev["evidence_id"])
                    if eid not in cited_ids:
                        cited_ids.append(eid)
                    if ev.get("fact"):
                        tool_fact_snippets.append(str(ev["fact"]))

        # 1. Explicit local movement command (never triggers on discussion).
        direct_cmd = detect_direct_local_command(message)
        if direct_cmd == AllowedActionType.FOLLOW:
            return {
                "dialogue": "好，我跟着你走，有岔路记得喊我。",
                "overhead_bubble": "跟着你走！",
                "action": {
                    "type": "FOLLOW",
                    "requires_explicit_intent": True,
                    "reason": "Player explicitly requested follow.",
                },
                "proposed_goal_changes": [],
                "cited_evidence_ids": cited_ids[:8],
                "missing_facts": missing_facts[:8],
                "reconsider_when": [],
                "choose_silence": False,
            }
        if direct_cmd == AllowedActionType.STAY:
            return {
                "dialogue": "行，我先在这里等你，收拾好了再叫我。",
                "overhead_bubble": "在这里等你",
                "action": {
                    "type": "STAY",
                    "requires_explicit_intent": True,
                    "reason": "Player explicitly requested stay.",
                },
                "proposed_goal_changes": [],
                "cited_evidence_ids": cited_ids[:8],
                "missing_facts": missing_facts[:8],
                "reconsider_when": [],
                "choose_silence": False,
            }

        # 2. Proactive initiative turn (can choose silence if nothing grounded).
        if initiative_topic:
            if not cited_ids and not tool_fact_snippets:
                return {
                    "dialogue": "",
                    "overhead_bubble": None,
                    "action": {"type": "NONE", "requires_explicit_intent": True, "reason": "Silent initiative."},
                    "proposed_goal_changes": [],
                    "cited_evidence_ids": [],
                    "missing_facts": missing_facts[:8],
                    "reconsider_when": [],
                    "choose_silence": True,
                }
            return {
                "dialogue": f"刚注意到新动静：{initiative_topic}。要顺手调整一下当前安排吗？",
                "overhead_bubble": "有新情况，要不要调整？",
                "action": {"type": "NONE", "requires_explicit_intent": True, "reason": "Initiative remark only."},
                "proposed_goal_changes": [],
                "cited_evidence_ids": cited_ids[:8],
                "missing_facts": missing_facts[:8],
                "reconsider_when": ["player dismisses alert"],
                "choose_silence": False,
            }

        # 3. Grounded planning / evidence synthesis.
        inv_counts = _inventory_counts(snapshot)
        recipe_notes, _ = _summarize_recipe_gaps(tool_results, inv_counts)

        rec_opt = planning.get("recommended_option")
        alt_opt = planning.get("alternative_option")
        constraints = [str(c) for c in (planning.get("active_constraints") or []) if c]
        is_disagreement = bool(planning.get("is_disagreement", False))
        is_acceptance = bool(planning.get("is_acceptance", False))
        is_deferral = bool(planning.get("is_deferral", False))

        sentences: list[str] = []
        proposed_goals: list[dict[str, Any]] = []
        reconsider_when: list[str] = []
        bubble = "来看看下一步怎么安排"

        if isinstance(rec_opt, dict) and rec_opt.get("title"):
            title = str(rec_opt["title"])
            summary = str(rec_opt.get("summary") or "")
            missing_pre = [str(x) for x in (rec_opt.get("missing_prerequisites") or []) if x]
            rec_ev_ids = [str(x) for x in (rec_opt.get("evidence_ids") or []) if x]
            for eid in rec_ev_ids:
                if eid not in cited_ids:
                    cited_ids.append(eid)
            reconsider_when.extend(str(x) for x in (rec_opt.get("reconsider_when") or []) if x)

            if is_disagreement:
                constraint_txt = f"按你说的（{'、'.join(constraints[:2])}），" if constraints else "换个思路，"
                sentences.append(f"{constraint_txt}那咱改走「{title}」：{summary or '这样更贴合现在手头的条件'}。")
                goal_status = GoalStatus.PROPOSED.value
            elif is_acceptance:
                sentences.append(f"好，那就定下先做「{title}」；{summary or '我先把这个目标记下来'}。")
                goal_status = GoalStatus.ACCEPTED.value
            elif is_deferral:
                sentences.append(f"明白，「{title}」先搁置着，等你方便了再捡起来。")
                goal_status = GoalStatus.PAUSED.value
            else:
                lead = f"看眼下这档的情况，建议先「{title}」"
                if summary:
                    lead += f"——{summary}"
                sentences.append(lead + "。")
                goal_status = GoalStatus.PROPOSED.value

            if recipe_notes:
                sentences.append(recipe_notes[0])
            elif missing_pre:
                sentences.append(f"还缺一点准备：{'、'.join(missing_pre[:3])}。")

            if isinstance(alt_opt, dict) and alt_opt.get("title") and not is_acceptance and not is_deferral:
                sentences.append(f"如果不想走这条，也可以考虑「{alt_opt['title']}」。")

            if detail_requested:
                steps = [f"1. 确认目标：{title}。"]
                if recipe_notes:
                    steps.append(f"2. 核对材料：{recipe_notes[0]}")
                elif missing_pre:
                    steps.append(f"2. 补齐前置：{'、'.join(missing_pre[:3])}。")
                else:
                    steps.append("2. 检查随身物资和状态后再动身。")
                steps.append("3. 完成后告诉我，我再结合新变化重算下一步。")
                sentences = steps

            proposed_goals.append(
                {
                    "title": title,
                    "target_status": goal_status,
                    "reason": summary or title,
                    "constraints": constraints[:6],
                    "evidence_ids": (rec_ev_ids or cited_ids)[:8],
                }
            )
            bubble = title[:24]
        elif recipe_notes:
            sentences.append(f"刚核对过当前配方：{recipe_notes[0]}")
            bubble = "已核对当前配方"
        else:
            # Ground directly in snapshot / trades / memory when no candidate was pre-scored.
            trades = snapshot.get("observed_trades") or []
            goals = memory.get("goals") or []
            if trades and isinstance(trades[0], dict):
                tr = trades[0]
                out_item = tr.get("output") or {}
                out_name = out_item.get("display_name") or out_item.get("item_id") or "装备"
                sentences.append(f"我记着附近有{tr.get('villager_profession', '村民')}的交易能换到{out_name}，可以优先去核对一下。")
                bubble = f"去看看{out_name}交易？"[:24]
            elif goals and isinstance(goals[0], dict):
                g_summary = str(goals[0].get("summary") or "")
                sentences.append(f"这档里还记着之前定下的目标：{g_summary}，要继续推进吗？")
                bubble = "继续之前的目标？"
            elif tool_fact_snippets:
                sentences.append(f"查到的情况是：{tool_fact_snippets[0]}。")
                bubble = "刚查到一条线索"
            else:
                food = (snapshot.get("player_state") or {}).get("food_level", 20)
                if isinstance(food, (int, float)) and food <= 10:
                    sentences.append("你现在饥饿值偏低，先补点口粮稳住状态再决定往哪探。")
                    bubble = "先补点吃的吧"
                else:
                    sentences.append("眼下周围线索还不算多，先看看手头装备和周边环境，你更想先探路还是先整备？")
                    bubble = "先探路还是先整备？"

        if unavailable_tools:
            sentences.append(f"不过部分实时查询暂时不可用（{', '.join(unavailable_tools[:2])}），未查到的细节我不瞎猜。")

        dialogue = "".join(sentences) if not detail_requested else "\n".join(sentences)
        if not reconsider_when:
            reconsider_when = ["player adds new constraint", "inventory or world evidence changes"]

        return {
            "dialogue": dialogue,
            "overhead_bubble": bubble[:64] if bubble else None,
            "action": {
                "type": "NONE",
                "requires_explicit_intent": True,
                "reason": "Advice/planning only; no explicit movement command.",
            },
            "proposed_goal_changes": proposed_goals,
            "cited_evidence_ids": cited_ids[:16],
            "missing_facts": missing_facts[:16],
            "reconsider_when": reconsider_when[:8],
            "choose_silence": False,
        }
