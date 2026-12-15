"""MC snapshot fallback tools and authoritative knowledge precedence / conflict resolution."""

from __future__ import annotations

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
from aria.tools.external_docs import sanitize_untrusted_text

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


def _sanitize_stack_dict(stack: Any) -> dict[str, Any]:
    display = sanitize_untrusted_text(getattr(stack, "display_name", "") or "", max_chars=200)
    return {
        "item_id": stack.item_id,
        "display_name": display.text,
        "count": stack.count,
        "damage": stack.damage,
        "max_damage": stack.max_damage,
        "enchantments": list(stack.enchantments),
        "components": dict(stack.components),
        "injection_detected": display.injection_detected,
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

        equipment = {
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

        target_data = {
            "kind": snapshot.target.kind,
            "id": snapshot.target.id,
            "display_name": clean_target_name.text,
            "position": snapshot.target.position.model_dump() if snapshot.target.position else None,
            "extra": dict(snapshot.target.extra),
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
        mod_filter = mod_id.strip().lower() if mod_id else None

        candidates: dict[str, dict[str, Any]] = {}

        def _add(entry_id: str, display_name: str, entry_kind: str, origin: str) -> None:
            if not entry_id:
                return
            namespace = entry_id.split(":", 1)[0] if ":" in entry_id else "minecraft"
            if mod_filter and namespace.lower() != mod_filter:
                return
            clean_name = sanitize_untrusted_text(display_name, max_chars=200).text
            if needle and needle not in entry_id.lower() and needle not in clean_name.lower():
                return
            if entry_id not in candidates:
                candidates[entry_id] = {
                    "id": entry_id,
                    "mod_id": namespace,
                    "display_name": clean_name,
                    "kind": entry_kind,
                    "origin": origin,
                }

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

        results = [
            row
            for row in candidates.values()
            if kind in ("all", "any", "") or row["kind"] == kind
        ][: max(1, min(limit, 100))]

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

        matched_candidates: list[dict[str, Any]] = []
        if snapshot is not None:
            for rec in snapshot.available_local_recipes:
                norm = normalize_snapshot_recipe(rec)
                if self._recipe_matches(norm, needle=needle, role=role, mod_filter=mod_filter):
                    matched_candidates.append(norm)

        for ext in extra_candidates or []:
            if self._recipe_matches(ext, needle=needle, role=role, mod_filter=mod_filter):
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

        if role == "output":
            return needle == out_id or needle in out_id or needle == rec_id
        if role == "input":
            return any(needle == iid or needle in iid for iid in ing_ids)
        return (
            needle == out_id
            or needle in out_id
            or needle == rec_id
            or any(needle == iid or needle in iid for iid in ing_ids)
        )
