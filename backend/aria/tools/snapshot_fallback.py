"""MC snapshot fallback tools and authoritative knowledge precedence / conflict resolution."""

from __future__ import annotations

import re
from typing import Any

from aria.shared.schemas import (
    EvidenceRef,
    EvidenceSource,
    RecipeSnapshot,
    ToolResult,
    WorldSnapshot,
    new_id,
    now_ms,
)
from aria.tools.external_docs import sanitize_nested_strings, sanitize_untrusted_text

_RAW_BOOK_COMPONENT_KEYS = frozenset(
    {
        "written_book_content",
        "writable_book_content",
        "pages",
        "book_text",
    }
)
_BLOCKED_FREE_TEXT_KEYS = frozenset({"raw_text", "command", "run_command"})
_QUERY_SEP_RE = re.compile(r"[\s_\-/:.,'\"()\[\]{}]+")


def _normalize_lookup_text(text: str) -> str:
    """Normalize case and separator punctuation (spaces/underscores/hyphens/colons) for registry matching."""
    return _QUERY_SEP_RE.sub(" ", text.strip().lower()).strip()


def _lookup_tokens(norm_text: str) -> list[str]:
    return [tok for tok in norm_text.split(" ") if tok]


def _matches_normalized_query(
    needle_raw: str,
    needle_norm: str,
    needle_tokens: list[str],
    *haystacks: str,
) -> bool:
    """Match raw substring, normalized space/underscore/hyphen/case substring, or multi-token containment."""
    if not needle_raw:
        return True
    combined_norm_parts: list[str] = []
    for hay in haystacks:
        if not hay:
            continue
        hay_low = hay.lower()
        if needle_raw in hay_low:
            return True
        hay_norm = _normalize_lookup_text(hay)
        if needle_norm and needle_norm in hay_norm:
            return True
        if hay_norm:
            combined_norm_parts.append(hay_norm)
    if len(needle_tokens) >= 2 and combined_norm_parts:
        combined_hay = " ".join(combined_norm_parts)
        hay_tokens = set(_lookup_tokens(combined_hay))
        if all(tok in hay_tokens or tok in combined_hay for tok in needle_tokens):
            return True
    return False

PRECEDENCE_ORDER: tuple[str, ...] = (
    "mcinsight_override",
    "mcinsight_live",
    "snapshot_override",
    "snapshot_local",
    "in_game_guide",
    "external_doc",
)

SOURCE_PRECEDENCE: dict[str, int] = {
    "mcinsight_override": 450,
    "datapack_override": 450,
    "mcinsight": 400,
    "mcinsight_live": 400,
    "snapshot_override": 350,
    "mc_fallback": 300,
    "snapshot": 300,
    "snapshot_local": 300,
    "in_game_guide": 200,
    "external_doc": 100,
    "wiki": 100,
}


def recipe_precedence_score(recipe: dict[str, Any]) -> int:
    """Compute authority score for a normalized recipe record. Higher always wins."""
    raw_source = str(recipe.get("source") or "external_doc").strip().lower()
    overrides = bool(recipe.get("overrides_vanilla", False))

    if raw_source in ("mcinsight", "mcinsight_live"):
        return SOURCE_PRECEDENCE["mcinsight_override"] if overrides else SOURCE_PRECEDENCE["mcinsight"]
    if raw_source == "datapack_override":
        if recipe.get("origin") == "snapshot":
            return SOURCE_PRECEDENCE["snapshot_override"]
        return SOURCE_PRECEDENCE["mcinsight_override"]
    if raw_source in ("mc_fallback", "snapshot", "snapshot_local"):
        return SOURCE_PRECEDENCE["snapshot_override"] if overrides else SOURCE_PRECEDENCE["mc_fallback"]
    if raw_source in ("guide", "in_game_guide"):
        return SOURCE_PRECEDENCE["in_game_guide"]
    return SOURCE_PRECEDENCE.get(raw_source, SOURCE_PRECEDENCE["external_doc"])


def resolve_recipe_precedence(recipes: list[dict[str, Any]]) -> dict[str, Any]:
    """Resolve conflicting recipes by precedence: live runtime overrides > snapshot > guides > external wiki.

    A stale external wiki or vanilla default can never override a live datapack/KubeJS/runtime recipe.
    """
    grouped: dict[str, list[dict[str, Any]]] = {}
    for entry in recipes:
        key = str(entry.get("output_item_id") or entry.get("recipe_id") or "unknown").strip().lower()
        grouped.setdefault(key, []).append(dict(entry))

    authoritative: list[dict[str, Any]] = []
    superseded: list[dict[str, Any]] = []
    conflicts: list[dict[str, Any]] = []

    for output_key, candidates in grouped.items():
        scored = [(recipe_precedence_score(c), c) for c in candidates]
        best_score = max(score for score, _ in scored)
        winners = [c for score, c in scored if score == best_score]
        losers = [(score, c) for score, c in scored if score < best_score]

        # Deduplicate identical recipe_ids among winners while preserving order.
        seen_ids: set[str] = set()
        for winner in winners:
            rid = str(winner.get("recipe_id") or "")
            if rid and rid in seen_ids:
                continue
            if rid:
                seen_ids.add(rid)
            winner["precedence_score"] = best_score
            authoritative.append(winner)

        for loser_score, loser in losers:
            loser["precedence_score"] = loser_score
            loser["superseded_by_score"] = best_score
            superseded.append(loser)
            conflicts.append(
                {
                    "output_item_id": output_key,
                    "kept_source": winners[0].get("source"),
                    "kept_recipe_id": winners[0].get("recipe_id"),
                    "kept_score": best_score,
                    "discarded_source": loser.get("source"),
                    "discarded_recipe_id": loser.get("recipe_id"),
                    "discarded_score": loser_score,
                    "reason": (
                        f"Discarded lower-precedence recipe from {loser.get('source')!r} "
                        f"in favor of higher-precedence {winners[0].get('source')!r}"
                    ),
                }
            )

    return {
        "authoritative_recipes": authoritative,
        "superseded_recipes": superseded,
        "conflicts": conflicts,
        "precedence_order": list(PRECEDENCE_ORDER),
    }


def carried_inventory_counts(snapshot: WorldSnapshot | None) -> dict[str, int]:
    """Sum carried player inventory counts ONLY (never includes observed containers)."""
    counts: dict[str, int] = {}
    if snapshot is None:
        return counts
    for stack in snapshot.inventory:
        counts[stack.item_id] = counts.get(stack.item_id, 0) + stack.count
    return counts


def _count_matching_carried(
    carried: dict[str, int],
    item_id: str,
    tag: str | None = None,
) -> tuple[int, bool]:
    """Return (have_count, used_tag_heuristic) against carried inventory only."""
    exact = carried.get(item_id, 0)
    if exact > 0 or not tag:
        return exact, False

    norm_tag = tag.strip().lower()
    if norm_tag in ("#minecraft:planks", "minecraft:planks"):
        total = sum(cnt for cid, cnt in carried.items() if cid.endswith("_planks"))
        return total, total > 0
    if norm_tag in ("#minecraft:logs", "minecraft:logs"):
        total = sum(cnt for cid, cnt in carried.items() if cid.endswith("_log") or cid.endswith("_stem"))
        return total, total > 0
    return 0, False


def annotate_recipe_with_inventory(
    recipe: dict[str, Any],
    snapshot: WorldSnapshot | None,
) -> dict[str, Any]:
    """Attach carried-inventory availability and missing ingredient counts to a recipe."""
    annotated = dict(recipe)
    if snapshot is None:
        return annotated

    carried = carried_inventory_counts(snapshot)
    missing_list: list[dict[str, Any]] = []
    checked_ingredients: list[dict[str, Any]] = []

    for ing in recipe.get("ingredients") or []:
        if not isinstance(ing, dict):
            continue
        ing_id = str(ing.get("item_id") or "")
        req_count = max(1, int(ing.get("count") or 1))
        tag = ing.get("tag")
        have, used_tag = _count_matching_carried(carried, ing_id, str(tag) if tag else None)
        shortfall = max(0, req_count - have)
        entry = {
            "item_id": ing_id,
            "count": req_count,
            "tag": tag,
            "have_carried": have,
            "missing_carried": shortfall,
        }
        if used_tag:
            entry["tag_match_assumed"] = True
        checked_ingredients.append(entry)
        if shortfall > 0:
            missing_list.append(
                {
                    "item_id": ing_id,
                    "required": req_count,
                    "have_carried": have,
                    "missing": shortfall,
                }
            )

    annotated["ingredients"] = checked_ingredients
    annotated["missing_ingredients"] = missing_list
    annotated["craftable_with_carried"] = len(missing_list) == 0 and len(checked_ingredients) > 0
    return annotated


def normalize_snapshot_recipe(recipe: RecipeSnapshot) -> dict[str, Any]:
    return {
        "recipe_id": recipe.recipe_id,
        "recipe_type": recipe.recipe_type,
        "output_item_id": recipe.output_item_id,
        "output_count": recipe.output_count,
        "ingredients": [
            {"item_id": ing.item_id, "count": ing.count, "tag": ing.tag}
            for ing in recipe.ingredients
        ],
        "source": recipe.source,
        "origin": "snapshot",
        "overrides_vanilla": recipe.overrides_vanilla or recipe.source == "datapack_override",
    }


def _snapshot_freshness_ms(snapshot: WorldSnapshot) -> int:
    return max(0, now_ms() - snapshot.captured_at_ms)


def _sanitize_components_dict(components: dict[str, Any] | None) -> tuple[dict[str, Any], bool]:
    """Sanitize item components recursively, blocking raw book bodies and neutralizing injections."""
    if not components:
        return {}, False
    out: dict[str, Any] = {}
    injection_detected = False
    omitted = 0
    raw_omitted = components.get("components_omitted_count")
    if isinstance(raw_omitted, int) and not isinstance(raw_omitted, bool) and raw_omitted > 0:
        omitted += raw_omitted

    for raw_k, raw_v in components.items():
        key = sanitize_untrusted_text(str(raw_k), max_chars=64).text
        key_lower = key.lower()
        if key == "components_omitted_count":
            continue
        if key_lower in _RAW_BOOK_COMPONENT_KEYS:
            _, hits = sanitize_nested_strings(raw_v, max_chars=200)
            if hits:
                injection_detected = True
            out["untrusted_book"] = True
            continue
        if key_lower in _BLOCKED_FREE_TEXT_KEYS:
            _, hits = sanitize_nested_strings(raw_v, max_chars=200)
            if hits:
                injection_detected = True
            omitted += 1
            continue
        if len(out) >= 24:
            omitted += 1
            continue
        if key == "lore" and isinstance(raw_v, list):
            lines: list[str] = []
            for line in raw_v[:6]:
                res = sanitize_untrusted_text(str(line), max_chars=100)
                if res.injection_detected:
                    injection_detected = True
                if res.text:
                    lines.append(res.text)
            if len(raw_v) > 6:
                omitted += len(raw_v) - 6
            if lines:
                out["lore"] = lines
            continue
        sanitized_val, hits = sanitize_nested_strings(raw_v, max_chars=200)
        if hits:
            injection_detected = True
        out[key] = sanitized_val

    if omitted > 0:
        out["components_omitted_count"] = omitted
    return out, injection_detected


def _sanitize_stack_dict(stack: Any) -> dict[str, Any]:
    display = sanitize_untrusted_text(getattr(stack, "display_name", "") or "", max_chars=200)
    ench_list: list[str] = []
    ench_injection = False
    for raw_ench in list(getattr(stack, "enchantments", []) or [])[:32]:
        res = sanitize_untrusted_text(str(raw_ench), max_chars=100)
        if res.injection_detected:
            ench_injection = True
        if res.text:
            ench_list.append(res.text)
    clean_components, comp_injection = _sanitize_components_dict(getattr(stack, "components", None))
    return {
        "item_id": stack.item_id,
        "display_name": display.text,
        "count": stack.count,
        "damage": stack.damage,
        "max_damage": stack.max_damage,
        "enchantments": ench_list,
        "components": clean_components,
        "injection_detected": display.injection_detected or ench_injection or comp_injection,
    }


class SnapshotFallbackTools:
    """Read-only game inspection tools backed by the latest Minecraft WorldSnapshot."""

    def inspect_inventory(self, snapshot: WorldSnapshot | None) -> ToolResult:
        if snapshot is None:
            return ToolResult(
                tool_name="inspect_inventory",
                available=False,
                source=EvidenceSource.MC_FALLBACK,
                unknown_reason="No WorldSnapshot available and McInsight is offline",
                untrusted=True,
            )

        freshness = _snapshot_freshness_ms(snapshot)
        carried_items = [_sanitize_stack_dict(s) for s in snapshot.inventory]
        carried_counts = carried_inventory_counts(snapshot)

        equipment: dict[str, Any] = {
            slot: (_sanitize_stack_dict(val) if val is not None else None)
            for slot, val in (
                ("main_hand", snapshot.equipment.main_hand),
                ("off_hand", snapshot.equipment.off_hand),
                ("head", snapshot.equipment.head),
                ("chest", snapshot.equipment.chest),
                ("legs", snapshot.equipment.legs),
                ("feet", snapshot.equipment.feet),
            )
        }
        accessories = [_sanitize_stack_dict(acc) for acc in snapshot.equipment.accessories]
        equipment["accessories"] = accessories

        observed_containers = []
        for container in snapshot.observed_containers:
            clean_label = sanitize_untrusted_text(container.label, max_chars=200)
            observed_containers.append(
                {
                    "container_id": container.container_id,
                    "label": clean_label.text,
                    "dimension": container.dimension,
                    "position": container.position.model_dump() if container.position else None,
                    "observed_at_ms": container.observed_at_ms,
                    "provenance": "observed_container",
                    "carried": False,
                    "items": [_sanitize_stack_dict(item) for item in container.items],
                }
            )

        evidence: list[EvidenceRef] = []
        for item_id, count in sorted(carried_counts.items())[:12]:
            evidence.append(
                EvidenceRef(
                    evidence_id=f"ev-snap-inv-{new_id()[:8]}",
                    source=EvidenceSource.SNAPSHOT,
                    fact=f"carried {item_id} x{count}",
                    freshness_ms=freshness,
                    verified=True,
                )
            )
        for acc in accessories[:4]:
            curio_slot = acc.get("components", {}).get("curio_slot", "accessory")
            evidence.append(
                EvidenceRef(
                    evidence_id=f"ev-snap-acc-{new_id()[:8]}",
                    source=EvidenceSource.SNAPSHOT,
                    fact=f"equipped accessory ({curio_slot}) {acc['item_id']} x{acc['count']}"[:400],
                    freshness_ms=freshness,
                    verified=True,
                )
            )
        for container in observed_containers[:4]:
            item_summary = ", ".join(f"{it['item_id']} x{it['count']}" for it in container["items"][:4]) or "empty"
            evidence.append(
                EvidenceRef(
                    evidence_id=f"ev-snap-chest-{new_id()[:8]}",
                    source=EvidenceSource.SNAPSHOT,
                    fact=(
                        f"previously observed container {container['container_id']} "
                        f"(NOT carried): {item_summary}"
                    )[:400],
                    freshness_ms=freshness,
                    verified=True,
                )
            )

        curios_available = (
            "curios_not_installed" not in snapshot.unknown_fields
            and "curios_unavailable" not in snapshot.unknown_fields
        )
        return ToolResult(
            tool_name="inspect_inventory",
            available=True,
            source=EvidenceSource.SNAPSHOT,
            freshness_ms=freshness,
            data={
                "carried_inventory": carried_items,
                "carried_counts": carried_counts,
                "equipment": equipment,
                "player_state": snapshot.player_state.model_dump(),
                "observed_containers": observed_containers,
                "observed_containers_note": (
                    "Observed containers are historical chest observations, strictly distinct from carried_inventory."
                ),
                "dimension": snapshot.dimension,
                "unknown_fields": list(snapshot.unknown_fields),
                "completeness": {
                    "inventory_total": len(carried_items),
                    "inventory_shown": len(carried_items),
                    "inventory_truncated": False,
                    "accessories_total": len(accessories),
                    "containers_total": len(observed_containers),
                    "curios_available": curios_available,
                },
            },
            evidence=evidence,
            untrusted=True,
        )

    def inspect_item(
        self,
        snapshot: WorldSnapshot | None,
        *,
        item_id: str | None = None,
        display_name: str | None = None,
        slot: str | None = None,
        index: int | None = None,
        include_observed_containers: bool = True,
        limit: int = 16,
    ) -> ToolResult:
        """Inspect specific carried, equipped, accessory, or observed-container items with full sanitized components."""
        if snapshot is None:
            return ToolResult(
                tool_name="inspect_item",
                available=False,
                source=EvidenceSource.MC_FALLBACK,
                unknown_reason="No WorldSnapshot available to inspect item instances",
                untrusted=True,
            )

        freshness = _snapshot_freshness_ms(snapshot)
        norm_id = item_id.strip().lower() if item_id and item_id.strip() else None
        norm_name = display_name.strip().lower() if display_name and display_name.strip() else None
        norm_slot = slot.strip().lower() if slot and slot.strip() else None
        if norm_slot in ("any", "all"):
            norm_slot = None
        max_results = max(1, min(int(limit), 32))

        curios_available = (
            "curios_not_installed" not in snapshot.unknown_fields
            and "curios_unavailable" not in snapshot.unknown_fields
        )
        search_containers = include_observed_containers or norm_slot in (
            "observed_containers",
            "observed_container",
            "containers",
            "container",
        )

        # Build candidate records preserving provenance, carried vs observed distinction, and stack identity.
        candidates: list[dict[str, Any]] = []
        searched_scopes: list[str] = ["equipment", "accessories", "carried_inventory"]

        for eq_slot in ("main_hand", "off_hand", "head", "chest", "legs", "feet"):
            stack = getattr(snapshot.equipment, eq_slot, None)
            if stack is None:
                continue
            candidates.append(
                {
                    "provenance": "equipment",
                    "carried": True,
                    "slot": eq_slot,
                    "index": 0,
                    "raw_display_name": stack.display_name or "",
                    "item": _sanitize_stack_dict(stack),
                }
            )

        for acc_idx, acc in enumerate(snapshot.equipment.accessories):
            san = _sanitize_stack_dict(acc)
            curio_slot = str(san.get("components", {}).get("curio_slot") or "accessories")
            candidates.append(
                {
                    "provenance": "accessory",
                    "carried": True,
                    "slot": curio_slot,
                    "curio_slot": curio_slot,
                    "index": acc_idx,
                    "raw_display_name": acc.display_name or "",
                    "item": san,
                }
            )

        for inv_idx, stack in enumerate(snapshot.inventory):
            candidates.append(
                {
                    "provenance": "carried_inventory",
                    "carried": True,
                    "slot": "inventory",
                    "index": inv_idx,
                    "raw_display_name": stack.display_name or "",
                    "item": _sanitize_stack_dict(stack),
                }
            )

        if search_containers:
            searched_scopes.append("observed_containers")
            for container in snapshot.observed_containers:
                clean_label = sanitize_untrusted_text(container.label, max_chars=200).text
                for c_idx, stack in enumerate(container.items):
                    candidates.append(
                        {
                            "provenance": "observed_container",
                            "carried": False,
                            "slot": "observed_containers",
                            "container_id": container.container_id,
                            "container_label": clean_label,
                            "dimension": container.dimension,
                            "observed_at_ms": container.observed_at_ms,
                            "index": c_idx,
                            "raw_display_name": stack.display_name or "",
                            "item": _sanitize_stack_dict(stack),
                        }
                    )

        exact_matches: list[dict[str, Any]] = []
        partial_matches: list[dict[str, Any]] = []

        for entry in candidates:
            prov = entry["provenance"]
            entry_slot = str(entry["slot"]).lower()

            if norm_slot is not None:
                if norm_slot in ("main_hand", "off_hand", "head", "chest", "legs", "feet"):
                    if prov != "equipment" or entry_slot != norm_slot:
                        continue
                elif norm_slot == "equipment":
                    if prov not in ("equipment", "accessory"):
                        continue
                elif norm_slot in ("accessories", "accessory", "curios"):
                    if prov != "accessory":
                        continue
                elif norm_slot in ("inventory", "carried", "carried_inventory"):
                    if prov != "carried_inventory":
                        continue
                elif norm_slot in ("observed_containers", "observed_container", "containers", "container"):
                    if prov != "observed_container":
                        continue
                else:
                    # Allow querying a specific Curios slot name (e.g. "ring", "charm") or container_id.
                    curio_match = prov == "accessory" and entry_slot == norm_slot
                    container_match = (
                        prov == "observed_container"
                        and str(entry.get("container_id") or "").lower() == norm_slot
                    )
                    if not (curio_match or container_match):
                        continue

            if index is not None:
                # When no explicit slot is given, index addresses carried_inventory unambiguously.
                if norm_slot is None and prov != "carried_inventory":
                    continue
                if entry["index"] != index:
                    continue

            item_dict = entry["item"]
            cand_id = str(item_dict["item_id"]).lower()
            cand_name = str(item_dict["display_name"]).lower()
            raw_name = str(entry["raw_display_name"]).lower()

            id_exact = False
            if norm_id is not None:
                norm_id_clean = _normalize_lookup_text(norm_id)
                norm_id_tokens = _lookup_tokens(norm_id_clean)
                if cand_id == norm_id:
                    id_exact = True
                elif not _matches_normalized_query(norm_id, norm_id_clean, norm_id_tokens, cand_id, cand_name):
                    continue

            if norm_name is not None:
                norm_name_clean = _normalize_lookup_text(norm_name)
                norm_name_tokens = _lookup_tokens(norm_name_clean)
                if not _matches_normalized_query(
                    norm_name, norm_name_clean, norm_name_tokens, cand_name, raw_name, cand_id
                ):
                    continue

            cleaned_entry = {k: v for k, v in entry.items() if k != "raw_display_name"}
            if id_exact or norm_id is None:
                exact_matches.append(cleaned_entry)
            else:
                partial_matches.append(cleaned_entry)

        all_matches = exact_matches + partial_matches
        shown_matches = all_matches[:max_results]
        truncated = len(all_matches) > len(shown_matches)

        completeness = {
            "inventory_total": len(snapshot.inventory),
            "accessories_total": len(snapshot.equipment.accessories),
            "containers_total": len(snapshot.observed_containers),
            "curios_available": curios_available,
            "matches_total": len(all_matches),
            "matches_shown": len(shown_matches),
            "truncated": truncated,
        }
        query_meta = {
            "item_id": item_id,
            "display_name": display_name,
            "slot": slot,
            "index": index,
            "include_observed_containers": search_containers,
        }

        if not shown_matches:
            curio_note = (
                " (Curios accessories unavailable in snapshot)"
                if not curios_available
                else ""
            )
            return ToolResult(
                tool_name="inspect_item",
                available=False,
                source=EvidenceSource.SNAPSHOT,
                freshness_ms=freshness,
                unknown_reason=(
                    f"No matching item found in {', '.join(searched_scopes)} for query={query_meta!r}{curio_note}"
                ),
                data={
                    "matches": [],
                    "total_matches": 0,
                    "returned": 0,
                    "truncated": False,
                    "query": query_meta,
                    "searched_scopes": searched_scopes,
                    "unknown_fields": list(snapshot.unknown_fields),
                    "completeness": completeness,
                },
                untrusted=True,
            )

        evidence: list[EvidenceRef] = []
        for match in shown_matches[:8]:
            it = match["item"]
            prov = match["provenance"]
            if prov == "observed_container":
                loc = f"observed_container:{match.get('container_id')} (NOT carried)"
            elif prov == "accessory":
                loc = f"accessory:{match['slot']}"
            elif prov == "equipment":
                loc = f"equipment:{match['slot']}"
            else:
                loc = f"carried_inventory[{match['index']}]"
            comp_keys = sorted((it.get("components") or {}).keys())
            comp_note = f" components={','.join(comp_keys[:5])}" if comp_keys else ""
            evidence.append(
                EvidenceRef(
                    evidence_id=f"ev-snap-item-{new_id()[:8]}",
                    source=EvidenceSource.SNAPSHOT,
                    fact=f"{loc} {it['item_id']} x{it['count']}{comp_note}"[:400],
                    freshness_ms=freshness,
                    verified=True,
                )
            )

        return ToolResult(
            tool_name="inspect_item",
            available=True,
            source=EvidenceSource.SNAPSHOT,
            freshness_ms=freshness,
            data={
                "matches": shown_matches,
                "total_matches": len(all_matches),
                "returned": len(shown_matches),
                "truncated": truncated,
                "query": query_meta,
                "searched_scopes": searched_scopes,
                "unknown_fields": list(snapshot.unknown_fields),
                "completeness": completeness,
            },
            evidence=evidence,
            untrusted=True,
        )

    def inspect_target(self, snapshot: WorldSnapshot | None) -> ToolResult:
        if snapshot is None:
            return ToolResult(
                tool_name="inspect_target",
                available=False,
                source=EvidenceSource.MC_FALLBACK,
                unknown_reason="No WorldSnapshot available and McInsight is offline",
                untrusted=True,
            )

        freshness = _snapshot_freshness_ms(snapshot)
        clean_target_name = sanitize_untrusted_text(snapshot.target.display_name, max_chars=200)
        main_hand = (
            _sanitize_stack_dict(snapshot.equipment.main_hand)
            if snapshot.equipment.main_hand is not None
            else None
        )
        off_hand = (
            _sanitize_stack_dict(snapshot.equipment.off_hand)
            if snapshot.equipment.off_hand is not None
            else None
        )
        accessories = [_sanitize_stack_dict(acc) for acc in snapshot.equipment.accessories]
        sanitized_extra, _ = sanitize_nested_strings(dict(snapshot.target.extra), max_chars=200)

        target_data = {
            "kind": snapshot.target.kind,
            "id": snapshot.target.id,
            "display_name": clean_target_name.text,
            "position": snapshot.target.position.model_dump() if snapshot.target.position else None,
            "extra": sanitized_extra,
        }

        evidence: list[EvidenceRef] = []
        if snapshot.target.kind != "none" and snapshot.target.id:
            evidence.append(
                EvidenceRef(
                    evidence_id=f"ev-snap-tgt-{new_id()[:8]}",
                    source=EvidenceSource.SNAPSHOT,
                    fact=f"targeted {snapshot.target.kind} {snapshot.target.id}",
                    freshness_ms=freshness,
                    verified=True,
                )
            )
        if main_hand is not None:
            evidence.append(
                EvidenceRef(
                    evidence_id=f"ev-snap-hand-{new_id()[:8]}",
                    source=EvidenceSource.SNAPSHOT,
                    fact=f"held item {main_hand['item_id']} x{main_hand['count']}",
                    freshness_ms=freshness,
                    verified=True,
                )
            )

        return ToolResult(
            tool_name="inspect_target",
            available=True,
            source=EvidenceSource.SNAPSHOT,
            freshness_ms=freshness,
            data={
                "target": target_data,
                "held_item": main_hand,
                "off_hand": off_hand,
                "accessories": accessories,
                "nearby_summary": snapshot.nearby_summary.model_dump(),
                "position": snapshot.position.model_dump(),
                "dimension": snapshot.dimension,
                "biome": snapshot.biome,
                "is_day": snapshot.is_day,
                "time_of_day": snapshot.time_of_day,
            },
            evidence=evidence,
            untrusted=True,
        )

    def search_registry(
        self,
        snapshot: WorldSnapshot | None,
        *,
        query: str = "",
        kind: str = "item",
        mod_id: str | None = None,
        limit: int = 25,
    ) -> ToolResult:
        if snapshot is None:
            return ToolResult(
                tool_name="search_registry",
                available=False,
                source=EvidenceSource.MC_FALLBACK,
                unknown_reason="No WorldSnapshot available and McInsight registry search is offline",
                untrusted=True,
            )

        freshness = _snapshot_freshness_ms(snapshot)
        needle = query.strip().lower()
        needle_norm = _normalize_lookup_text(needle)
        needle_tokens = _lookup_tokens(needle_norm)
        mod_filter = mod_id.strip().lower() if mod_id else None

        candidates: dict[str, dict[str, Any]] = {}

        def _add(entry_id: str, display_name: str, entry_kind: str, origin: str) -> None:
            if not entry_id:
                return
            namespace = entry_id.split(":", 1)[0] if ":" in entry_id else "minecraft"
            if mod_filter and namespace.lower() != mod_filter:
                return
            clean_name = sanitize_untrusted_text(display_name, max_chars=200).text
            if needle and not _matches_normalized_query(
                needle, needle_norm, needle_tokens, entry_id, clean_name, namespace
            ):
                return
            if entry_id not in candidates:
                candidates[entry_id] = {
                    "id": entry_id,
                    "mod_id": namespace,
                    "display_name": clean_name,
                    "kind": entry_kind,
                    "origin": origin,
                }
            elif clean_name and not candidates[entry_id].get("display_name"):
                candidates[entry_id]["display_name"] = clean_name

        for stack in snapshot.inventory:
            _add(stack.item_id, stack.display_name, "item", "carried_inventory")
        for slot_val in (
            snapshot.equipment.main_hand,
            snapshot.equipment.off_hand,
            snapshot.equipment.head,
            snapshot.equipment.chest,
            snapshot.equipment.legs,
            snapshot.equipment.feet,
        ):
            if slot_val is not None:
                _add(slot_val.item_id, slot_val.display_name, "item", "equipment")
        for acc in snapshot.equipment.accessories:
            _add(acc.item_id, acc.display_name, "item", "accessory")
        for container in snapshot.observed_containers:
            for stack in container.items:
                _add(stack.item_id, stack.display_name, "item", "observed_container")
        for trade in snapshot.observed_trades:
            _add(trade.output.item_id, trade.output.display_name, "item", "observed_trade")
            for inp in trade.inputs:
                _add(inp.item_id, inp.display_name, "item", "observed_trade")
        for rec in snapshot.available_local_recipes:
            _add(rec.output_item_id, "", "item", "local_recipe")
            for ing in rec.ingredients:
                _add(ing.item_id, "", "item", "local_recipe")
        if snapshot.target.kind in ("block", "entity") and snapshot.target.id:
            _add(snapshot.target.id, snapshot.target.display_name, snapshot.target.kind, "target")
        for blk in snapshot.nearby_summary.nearby_blocks_of_interest:
            _add(blk, "", "block", "nearby")
        for ent in snapshot.nearby_summary.nearby_entities:
            _add(ent, "", "entity", "nearby")

        results = [
            row
            for row in candidates.values()
            if kind in ("all", "any", "") or row["kind"] == kind
        ]
        if not results and kind == "item":
            # Placed blocks in Minecraft generally have corresponding block items with the same ID.
            results = [row for row in candidates.values() if row["kind"] == "block"]
        results = results[: max(1, min(limit, 100))]

        if not results:
            return ToolResult(
                tool_name="search_registry",
                available=False,
                source=EvidenceSource.MC_FALLBACK,
                freshness_ms=freshness,
                unknown_reason=(
                    f"No matching {kind!r} entry for {query!r} in MC snapshot fallback; "
                    "full modded registry search requires McInsight"
                ),
                data={"results": [], "scope": "snapshot_only", "incomplete": True},
                untrusted=True,
            )

        evidence = [
            EvidenceRef(
                evidence_id=f"ev-snap-reg-{new_id()[:8]}",
                source=EvidenceSource.MC_FALLBACK,
                fact=f"snapshot registry match {row['id']} ({row['display_name'] or row['kind']})"[:400],
                freshness_ms=freshness,
                verified=True,
            )
            for row in results[:5]
        ]
        return ToolResult(
            tool_name="search_registry",
            available=True,
            source=EvidenceSource.MC_FALLBACK,
            freshness_ms=freshness,
            data={
                "results": results,
                "returned": len(results),
                "scope": "snapshot_only",
                "incomplete": True,
            },
            evidence=evidence,
            untrusted=True,
        )

    def query_recipes(
        self,
        snapshot: WorldSnapshot | None,
        *,
        item: str | None = None,
        role: str = "any",
        mod_id: str | None = None,
        extra_candidates: list[dict[str, Any]] | None = None,
    ) -> ToolResult:
        if snapshot is None and not extra_candidates:
            return ToolResult(
                tool_name="query_recipes",
                available=False,
                source=EvidenceSource.MC_FALLBACK,
                unknown_reason="No WorldSnapshot available and McInsight recipe lookup is offline",
                untrusted=True,
            )

        freshness = _snapshot_freshness_ms(snapshot) if snapshot is not None else None
        needle = item.strip().lower() if item else None
        mod_filter = mod_id.strip().lower() if mod_id else None

        # Collect display_name aliases from the current snapshot so localized item names can also match recipes.
        alias_ids: set[str] = set()
        if snapshot is not None and needle:
            n_norm = _normalize_lookup_text(needle)
            n_tokens = _lookup_tokens(n_norm)
            for stack in (
                list(snapshot.inventory)
                + [
                    s
                    for s in (
                        snapshot.equipment.main_hand,
                        snapshot.equipment.off_hand,
                        snapshot.equipment.head,
                        snapshot.equipment.chest,
                        snapshot.equipment.legs,
                        snapshot.equipment.feet,
                    )
                    if s is not None
                ]
                + list(snapshot.equipment.accessories)
                + [it for c in snapshot.observed_containers for it in c.items]
                + [t.output for t in snapshot.observed_trades]
                + [inp for t in snapshot.observed_trades for inp in t.inputs]
            ):
                if stack.display_name and _matches_normalized_query(needle, n_norm, n_tokens, stack.display_name):
                    alias_ids.add(stack.item_id.lower())
            if snapshot.target.id and snapshot.target.display_name:
                if _matches_normalized_query(needle, n_norm, n_tokens, snapshot.target.display_name):
                    alias_ids.add(snapshot.target.id.lower())

        matched_candidates: list[dict[str, Any]] = []
        if snapshot is not None:
            for rec in snapshot.available_local_recipes:
                norm = normalize_snapshot_recipe(rec)
                if self._recipe_matches(
                    norm, needle=needle, role=role, mod_filter=mod_filter, alias_ids=alias_ids
                ):
                    matched_candidates.append(norm)

        for ext in extra_candidates or []:
            if self._recipe_matches(
                ext, needle=needle, role=role, mod_filter=mod_filter, alias_ids=alias_ids
            ):
                matched_candidates.append(dict(ext))

        if not matched_candidates:
            return ToolResult(
                tool_name="query_recipes",
                available=False,
                source=EvidenceSource.MC_FALLBACK,
                freshness_ms=freshness,
                unknown_reason=(
                    f"Recipe for {item or mod_id or 'query'!r} not present in MC snapshot fallback; "
                    "live modded recipe inspection requires McInsight"
                ),
                data={"recipes": [], "conflicts": []},
                untrusted=True,
            )

        resolved = resolve_recipe_precedence(matched_candidates)
        annotated = [
            annotate_recipe_with_inventory(rec, snapshot)
            for rec in resolved["authoritative_recipes"]
        ]

        evidence: list[EvidenceRef] = []
        for rec in annotated[:6]:
            ing_text = ", ".join(
                f"{i['item_id']} x{i['count']}" for i in rec.get("ingredients", [])
            ) or "unknown ingredients"
            override_tag = " [datapack/pack override]" if rec.get("overrides_vanilla") else ""
            src_enum = (
                EvidenceSource.MCINSIGHT
                if rec.get("source") == "mcinsight"
                else EvidenceSource.EXTERNAL_DOC
                if rec.get("source") == "external_doc"
                else EvidenceSource.MC_FALLBACK
            )
            evidence.append(
                EvidenceRef(
                    evidence_id=f"ev-rec-{new_id()[:8]}",
                    source=src_enum,
                    fact=f"{rec['output_item_id']} ({rec['recipe_id']}){override_tag}: {ing_text}"[:400],
                    freshness_ms=freshness,
                    verified=src_enum != EvidenceSource.EXTERNAL_DOC,
                )
            )

        top_source = annotated[0].get("source") if annotated else "mc_fallback"
        result_source = (
            EvidenceSource.MCINSIGHT
            if top_source == "mcinsight"
            else EvidenceSource.EXTERNAL_DOC
            if top_source == "external_doc"
            else EvidenceSource.MC_FALLBACK
        )

        return ToolResult(
            tool_name="query_recipes",
            available=True,
            source=result_source,
            freshness_ms=freshness,
            data={
                "recipes": annotated,
                "superseded_recipes": resolved["superseded_recipes"],
                "conflicts": resolved["conflicts"],
                "precedence_order": resolved["precedence_order"],
                "returned": len(annotated),
            },
            evidence=evidence,
            untrusted=True,
        )

    def query_world_data(
        self,
        snapshot: WorldSnapshot | None,
        *,
        kind: str = "trades",
        item: str | None = None,
        profession: str | None = None,
        query: str | None = None,
    ) -> ToolResult:
        if snapshot is None:
            return ToolResult(
                tool_name="query_world_data",
                available=False,
                source=EvidenceSource.MC_FALLBACK,
                unknown_reason=f"No WorldSnapshot available and McInsight is offline for world data kind={kind!r}",
                untrusted=True,
            )

        freshness = _snapshot_freshness_ms(snapshot)
        if kind != "trades":
            return ToolResult(
                tool_name="query_world_data",
                available=False,
                source=EvidenceSource.MC_FALLBACK,
                freshness_ms=freshness,
                unknown_reason=(
                    f"World data kind={kind!r} (worldgen/loot/datamaps) is not available in MC snapshot fallback; "
                    "requires live McInsight mod"
                ),
                data={"kind": kind, "entries": []},
                untrusted=True,
            )

        carried = carried_inventory_counts(snapshot)
        item_needle = item.strip().lower() if item else None
        prof_needle = profession.strip().lower() if profession else None
        query_needle = query.strip().lower() if query else None

        trades_out: list[dict[str, Any]] = []
        for trade in snapshot.observed_trades:
            if prof_needle and prof_needle not in trade.villager_profession.lower():
                continue
            all_ids = [trade.output.item_id.lower()] + [inp.item_id.lower() for inp in trade.inputs]
            if item_needle and item_needle not in all_ids:
                continue
            clean_loc = sanitize_untrusted_text(trade.location_label, max_chars=200).text
            if query_needle and not (
                query_needle in trade.villager_profession.lower()
                or query_needle in clean_loc.lower()
                or any(query_needle in x for x in all_ids)
            ):
                continue

            affordable = all(carried.get(inp.item_id, 0) >= inp.count for inp in trade.inputs)
            trades_out.append(
                {
                    "trade_id": trade.trade_id,
                    "profession": trade.villager_profession,
                    "location_label": clean_loc,
                    "inputs": [_sanitize_stack_dict(inp) for inp in trade.inputs],
                    "output": _sanitize_stack_dict(trade.output),
                    "uses": trade.uses,
                    "max_uses": trade.max_uses,
                    "observed_at_ms": trade.observed_at_ms,
                    "provenance": "observed_trade",
                    "affordable_with_carried": affordable,
                }
            )

        if not trades_out:
            return ToolResult(
                tool_name="query_world_data",
                available=False,
                source=EvidenceSource.MC_FALLBACK,
                freshness_ms=freshness,
                unknown_reason="No matching observed villager trades in MC snapshot fallback",
                data={"kind": "trades", "trades": []},
                untrusted=True,
            )

        evidence = [
            EvidenceRef(
                evidence_id=f"ev-snap-trade-{new_id()[:8]}",
                source=EvidenceSource.SNAPSHOT,
                fact=(
                    f"observed {t['profession']} trade -> {t['output']['item_id']} x{t['output']['count']} "
                    f"(affordable={t['affordable_with_carried']})"
                )[:400],
                freshness_ms=freshness,
                verified=True,
            )
            for t in trades_out[:6]
        ]
        return ToolResult(
            tool_name="query_world_data",
            available=True,
            source=EvidenceSource.SNAPSHOT,
            freshness_ms=freshness,
            data={"kind": "trades", "trades": trades_out, "returned": len(trades_out)},
            evidence=evidence,
            untrusted=True,
        )

    def query_guides(self, snapshot: WorldSnapshot | None, *, query: str = "") -> ToolResult:
        freshness = _snapshot_freshness_ms(snapshot) if snapshot is not None else None
        return ToolResult(
            tool_name="query_guides",
            available=False,
            source=EvidenceSource.MC_FALLBACK,
            freshness_ms=freshness,
            unknown_reason=(
                "In-game mod guides/quests (Patchouli/GuideME/FTB Quests/Oracle) are unavailable "
                "in MC snapshot fallback; requires live McInsight mod"
            ),
            data={"query": query, "hits": []},
            untrusted=True,
        )

    @staticmethod
    def _recipe_matches(
        recipe: dict[str, Any],
        *,
        needle: str | None,
        role: str,
        mod_filter: str | None,
        alias_ids: set[str] | None = None,
    ) -> bool:
        out_id = str(recipe.get("output_item_id") or "").lower()
        rec_id = str(recipe.get("recipe_id") or "").lower()
        ing_ids = [
            str(ing.get("item_id") or "").lower()
            for ing in (recipe.get("ingredients") or [])
            if isinstance(ing, dict)
        ]

        if mod_filter:
            ns = out_id.split(":", 1)[0] if ":" in out_id else ""
            rec_ns = rec_id.split(":", 1)[0] if ":" in rec_id else ""
            if ns != mod_filter and rec_ns != mod_filter:
                return False

        if not needle:
            return True

        n_norm = _normalize_lookup_text(needle)
        n_tokens = _lookup_tokens(n_norm)
        aliases = alias_ids or set()

        def _hit(cand: str) -> bool:
            return (
                cand in aliases
                or _matches_normalized_query(needle, n_norm, n_tokens, cand)
            )

        if role == "output":
            return _hit(out_id) or _hit(rec_id)
        if role == "input":
            return any(_hit(iid) for iid in ing_ids)
        return _hit(out_id) or _hit(rec_id) or any(_hit(iid) for iid in ing_ids)
