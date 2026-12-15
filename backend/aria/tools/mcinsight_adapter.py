"""Adapter mapping verified McInsightMCP (0.1.0-beta.5) runtime tools to Aria internal operations."""

from __future__ import annotations

from collections import Counter
from typing import Any

from aria.shared.schemas import (
    EvidenceRef,
    EvidenceSource,
    ToolResult,
    new_id,
)
from aria.tools.external_docs import sanitize_nested_strings, sanitize_untrusted_text
from aria.tools.mcp_client import StdioMcpClient

# Verified against minetake01/McInsightMCP (mcp-server@0.1.0-beta.5, src/tools/*.ts).
VERIFIED_MCINSIGHT_TOOLS: tuple[str, ...] = (
    "mc_status",
    "mc_player_state",
    "mc_observe_world",
    "mc_search_registry",
    "mc_inspect",
    "mc_query_item_flow",
    "mc_query_recipes",
    "mc_query_world_data",
    "mc_query_advancements",
    "mc_render_recipe",
    "mc_guides",
    "mc_inspect_code",
)

# Exact per-kind allowlist from McInsightMCP mcp-server/src/tools/mechanicsTools.ts (WORLD_DATA_PARAMS).
_WORLDGEN_BASE_PARAMS: tuple[str, ...] = ("query", "modId", "searchContent", "limit", "offset")
_WORLD_DATA_ALLOWED_PARAMS: dict[str, tuple[str, ...]] = {
    "worldgen_summary": (),
    "placed_feature": _WORLDGEN_BASE_PARAMS,
    "configured_feature": _WORLDGEN_BASE_PARAMS,
    "biome": (*_WORLDGEN_BASE_PARAMS, "minTemp", "maxTemp"),
    "structure": _WORLDGEN_BASE_PARAMS,
    "structure_set": _WORLDGEN_BASE_PARAMS,
    "level_stem": _WORLDGEN_BASE_PARAMS,
    "dimension_type": _WORLDGEN_BASE_PARAMS,
    "biome_modifier": _WORLDGEN_BASE_PARAMS,
    "loot": ("query", "item", "modId", "includeModifiers", "limit", "offset"),
    "trades": ("query", "item", "modId", "profession", "limit", "offset"),
    "datamaps": ("query", "item", "registry", "modId", "limit", "offset"),
}

_RESOURCE_LOCATION_CHARS = set("abcdefghijklmnopqrstuvwxyz0123456789_.-:/#")


def _looks_like_resource_location(value: str) -> bool:
    clean = value.strip()
    if ":" not in clean:
        return False
    return all(ch in _RESOURCE_LOCATION_CHARS for ch in clean.lower())


def _extract_ingredients_from_raw_json(raw_json: Any) -> list[dict[str, Any]]:
    """Parse standard vanilla/datapack shaped or shapeless crafting JSON into ingredient counts."""
    if not isinstance(raw_json, dict):
        return []

    counts: Counter[tuple[str, str | None]] = Counter()

    # Shaped crafting: pattern + key
    pattern = raw_json.get("pattern")
    key_map = raw_json.get("key")
    if isinstance(pattern, list) and isinstance(key_map, dict):
        symbol_counts: Counter[str] = Counter()
        for row in pattern:
            if isinstance(row, str):
                for ch in row:
                    if ch != " ":
                        symbol_counts[ch] += 1
        for sym, cnt in symbol_counts.items():
            entry = key_map.get(sym)
            item_id, tag = _parse_ingredient_spec(entry)
            if item_id:
                counts[(item_id, tag)] += cnt

    # Shapeless or generic ingredients array
    ingredients = raw_json.get("ingredients")
    if isinstance(ingredients, list):
        for entry in ingredients:
            item_id, tag = _parse_ingredient_spec(entry)
            if item_id:
                req = int(entry.get("count", 1)) if isinstance(entry, dict) else 1
                counts[(item_id, tag)] += max(1, req)

    # Single ingredient (smelting, stonecutting, etc.)
    single = raw_json.get("ingredient")
    if single is not None:
        item_id, tag = _parse_ingredient_spec(single)
        if item_id:
            counts[(item_id, tag)] += 1

    return [
        {"item_id": item_id, "count": cnt, "tag": tag}
        for (item_id, tag), cnt in counts.items()
    ]


def _parse_ingredient_spec(entry: Any) -> tuple[str | None, str | None]:
    if isinstance(entry, str):
        if entry.startswith("#"):
            return entry, entry
        return entry, None
    if isinstance(entry, list) and entry:
        return _parse_ingredient_spec(entry[0])
    if isinstance(entry, dict):
        if isinstance(entry.get("item_id"), str):
            return entry["item_id"], entry.get("tag")
        if isinstance(entry.get("item"), str):
            return entry["item"], None
        if isinstance(entry.get("id"), str):
            return entry["id"], None
        if isinstance(entry.get("tag"), str):
            tag = entry["tag"]
            tagged = tag if tag.startswith("#") else f"#{tag}"
            return tagged, tagged
    return None, None


def _normalize_vanilla_recipe(row: dict[str, Any]) -> dict[str, Any]:
    recipe_id = str(row.get("recipeId") or row.get("recipe_id") or "unknown")
    recipe_type = str(row.get("recipeType") or row.get("recipe_type") or "minecraft:crafting_shaped")
    mod_id = str(row.get("modId") or row.get("mod_id") or (recipe_id.split(":", 1)[0] if ":" in recipe_id else "minecraft"))

    result_preview = row.get("resultPreview") if isinstance(row.get("resultPreview"), dict) else {}
    raw_json = row.get("rawJson") if isinstance(row.get("rawJson"), dict) else {}
    raw_result = raw_json.get("result") if isinstance(raw_json.get("result"), dict) else {}

    output_item_id = str(
        row.get("output_item_id")
        or result_preview.get("id")
        or raw_result.get("id")
        or raw_result.get("item")
        or ""
    )
    output_count = int(
        row.get("output_count")
        or result_preview.get("count")
        or raw_result.get("count")
        or 1
    )

    ingredients: list[dict[str, Any]] = []
    if isinstance(row.get("ingredients"), list):
        for ing in row["ingredients"]:
            if isinstance(ing, dict) and ing.get("item_id"):
                ingredients.append(
                    {
                        "item_id": str(ing["item_id"]),
                        "count": max(1, int(ing.get("count") or 1)),
                        "tag": ing.get("tag"),
                    }
                )
    if not ingredients and raw_json:
        ingredients = _extract_ingredients_from_raw_json(raw_json)

    overrides_vanilla = bool(
        row.get("overrides_vanilla")
        or row.get("overridesVanilla")
        or row.get("datapackOverride")
        or "kubejs" in recipe_id.lower()
        or mod_id.lower() == "kubejs"
    )
    return {
        "recipe_id": recipe_id,
        "recipe_type": recipe_type,
        "mod_id": mod_id,
        "output_item_id": output_item_id or recipe_id,
        "output_count": max(1, output_count),
        "ingredients": ingredients,
        "source": "mcinsight",
        "origin": "mcinsight_vanilla",
        "overrides_vanilla": overrides_vanilla,
    }


def _normalize_viewer_recipe(viewer_name: str, row: dict[str, Any]) -> dict[str, Any]:
    recipe_id = str(row.get("recipeId") or f"{viewer_name}:{row.get('categoryUid', 'unknown')}")
    recipe_type = str(row.get("categoryUid") or "viewer:unknown")
    mod_id = str(row.get("modId") or (recipe_type.split(":", 1)[0] if ":" in recipe_type else "minecraft"))

    output_item_id = ""
    output_count = 1
    outputs = row.get("outputs")
    if isinstance(outputs, list) and outputs:
        first_out = outputs[0]
        if isinstance(first_out, dict):
            alts = first_out.get("alternatives") or first_out.get("sample") or []
            if isinstance(alts, list) and alts and isinstance(alts[0], dict):
                output_item_id = str(alts[0].get("id") or "")
                output_count = int(alts[0].get("amount") or first_out.get("count") or 1)

    ing_counts: Counter[tuple[str, str | None]] = Counter()
    for slot in row.get("inputs") or []:
        if not isinstance(slot, dict):
            continue
        tag = slot.get("tag")
        alts = slot.get("alternatives") or slot.get("sample") or []
        if isinstance(alts, list) and alts and isinstance(alts[0], dict) and alts[0].get("id"):
            item_id = str(alts[0]["id"])
            amt = max(1, int(alts[0].get("amount") or 1))
            ing_counts[(item_id, f"#{tag.lstrip('#')}" if isinstance(tag, str) else None)] += amt
        elif isinstance(tag, str) and tag:
            tagged = f"#{tag.lstrip('#')}"
            ing_counts[(tagged, tagged)] += 1

    ingredients = [
        {"item_id": item_id, "count": cnt, "tag": tag}
        for (item_id, tag), cnt in ing_counts.items()
    ]
    overrides_vanilla = bool(
        row.get("overrides_vanilla")
        or row.get("overridesVanilla")
        or "kubejs" in recipe_id.lower()
        or mod_id.lower() == "kubejs"
    )
    return {
        "recipe_id": recipe_id,
        "recipe_type": recipe_type,
        "mod_id": mod_id,
        "viewer": viewer_name,
        "output_item_id": output_item_id or recipe_id,
        "output_count": max(1, output_count),
        "ingredients": ingredients,
        "source": "mcinsight",
        "origin": f"mcinsight_viewer:{viewer_name}",
        "overrides_vanilla": overrides_vanilla,
    }


def extract_mcinsight_recipes(payload: dict[str, Any]) -> list[dict[str, Any]]:
    """Normalize McInsight mc_query_recipes response (`vanilla` + `viewers` + direct `recipes`)."""
    out: list[dict[str, Any]] = []
    vanilla = payload.get("vanilla")
    if isinstance(vanilla, dict) and isinstance(vanilla.get("recipes"), list):
        for row in vanilla["recipes"]:
            if isinstance(row, dict):
                out.append(_normalize_vanilla_recipe(row))

    viewers = payload.get("viewers")
    if isinstance(viewers, dict):
        for viewer_name, page in viewers.items():
            if isinstance(page, dict) and isinstance(page.get("recipes"), list):
                for row in page["recipes"]:
                    if isinstance(row, dict):
                        out.append(_normalize_viewer_recipe(str(viewer_name), row))

    if not out and isinstance(payload.get("recipes"), list):
        for row in payload["recipes"]:
            if isinstance(row, dict):
                out.append(_normalize_vanilla_recipe(row))

    return out


class McInsightAdapter:
    """Discovers McInsight MCP tools at runtime and exposes normalized Aria tool operations."""

    def __init__(self, client: StdioMcpClient) -> None:
        self.client = client

    async def startup(self, *, timeout_s: float | None = None) -> bool:
        return await self.client.startup(timeout_s=timeout_s)

    async def shutdown(self) -> None:
        await self.client.shutdown()

    def is_available(self) -> bool:
        return self.client.is_connected

    def has_tool(self, mcp_tool_name: str) -> bool:
        return self.client.is_connected and mcp_tool_name in self.client.discovered_tools

    def discovered_verified_tools(self) -> list[str]:
        discovered = set(self.client.discovered_tools.keys())
        return [name for name in VERIFIED_MCINSIGHT_TOOLS if name in discovered]

    def status(self) -> dict[str, Any]:
        raw = self.client.status()
        raw["verified_mcinsight_tools"] = self.discovered_verified_tools()
        return raw

    def _unavailable(self, aria_tool: str, reason: str, *, freshness_ms: int | None = None) -> ToolResult:
        return ToolResult(
            tool_name=aria_tool,
            available=False,
            source=EvidenceSource.MCINSIGHT,
            freshness_ms=freshness_ms,
            unknown_reason=reason,
            untrusted=True,
        )

    async def _call_discovered(
        self,
        aria_tool: str,
        mcp_tool: str,
        arguments: dict[str, Any],
        *,
        timeout_s: float | None = None,
    ) -> tuple[dict[str, Any] | None, int, ToolResult | None]:
        if not self.client.is_connected:
            return None, 0, self._unavailable(
                aria_tool,
                self.client.last_error or "McInsight MCP server is not connected",
            )
        if mcp_tool not in self.client.discovered_tools:
            return None, 0, self._unavailable(
                aria_tool,
                f"Required McInsight tool {mcp_tool!r} was not discovered at runtime",
            )

        outcome = await self.client.call_tool(mcp_tool, arguments, timeout_s=timeout_s)
        if not outcome.ok:
            code = outcome.error_code or "MCINSIGHT_ERROR"
            msg = outcome.error or "McInsight returned an error"
            return None, outcome.elapsed_ms, self._unavailable(
                aria_tool,
                f"McInsight {mcp_tool} failed [{code}]: {msg}",
                freshness_ms=outcome.elapsed_ms,
            )

        return outcome.data, outcome.elapsed_ms, None

    async def check_status(
        self,
        *,
        include_mods: bool = False,
        mod_filter: str | None = None,
        timeout_s: float | None = None,
    ) -> ToolResult:
        args: dict[str, Any] = {"includeMods": include_mods}
        if mod_filter:
            args["modFilter"] = mod_filter
        payload, elapsed_ms, err = await self._call_discovered(
            "check_status", "mc_status", args, timeout_s=timeout_s
        )
        if err is not None or payload is None:
            return err or self._unavailable("check_status", "McInsight status unavailable")

        sanitized, detected = sanitize_nested_strings(payload)
        ev = EvidenceRef(
            evidence_id=f"ev-mci-status-{new_id()[:8]}",
            source=EvidenceSource.MCINSIGHT,
            fact=(
                f"McInsight live status: mc={sanitized.get('minecraftVersion', 'unknown')}, "
                f"loader={sanitized.get('loader', 'unknown')}, worldLoaded={sanitized.get('worldLoaded')}"
            )[:400],
            freshness_ms=elapsed_ms,
            verified=True,
        )
        return ToolResult(
            tool_name="check_status",
            available=True,
            source=EvidenceSource.MCINSIGHT,
            freshness_ms=elapsed_ms,
            data={
                "status": sanitized,
                "sanitization": {"injection_detected": bool(detected), "neutralized_patterns": detected},
            },
            evidence=[ev],
            untrusted=True,
        )

    async def inspect_inventory(self, *, timeout_s: float | None = None) -> ToolResult:
        payload, elapsed_ms, err = await self._call_discovered(
            "inspect_inventory", "mc_player_state", {}, timeout_s=timeout_s
        )
        if err is not None or payload is None:
            return err or self._unavailable("inspect_inventory", "McInsight player state unavailable")

        sanitized, detected = sanitize_nested_strings(payload)
        inv = sanitized.get("inventory") if isinstance(sanitized.get("inventory"), list) else []
        carried_counts: dict[str, int] = {}
        for item in inv:
            if isinstance(item, dict):
                item_id = str(item.get("id") or item.get("item_id") or "")
                count = int(item.get("count") or 0)
                if item_id and count > 0:
                    carried_counts[item_id] = carried_counts.get(item_id, 0) + count

        equipment_raw = sanitized.get("equipment") if isinstance(sanitized.get("equipment"), dict) else {}
        if isinstance(sanitized.get("accessories"), list) and "accessories" not in equipment_raw:
            equipment_raw = {**equipment_raw, "accessories": sanitized["accessories"]}

        evidence = [
            EvidenceRef(
                evidence_id=f"ev-mci-inv-{new_id()[:8]}",
                source=EvidenceSource.MCINSIGHT,
                fact=f"live carried {item_id} x{count}",
                freshness_ms=elapsed_ms,
                verified=True,
            )
            for item_id, count in sorted(carried_counts.items())[:12]
        ]
        if not evidence:
            evidence.append(
                EvidenceRef(
                    evidence_id=f"ev-mci-inv-{new_id()[:8]}",
                    source=EvidenceSource.MCINSIGHT,
                    fact=f"live player state fetched (dimension={sanitized.get('dimension', 'unknown')})",
                    freshness_ms=elapsed_ms,
                    verified=True,
                )
            )

        out_data: dict[str, Any] = {
            "carried_inventory": inv,
            "carried_counts": carried_counts,
            "player_state": sanitized,
            "open_screen_slots": sanitized.get("openScreen") or sanitized.get("openScreenSlots"),
            "sanitization": {"injection_detected": bool(detected), "neutralized_patterns": detected},
        }
        if equipment_raw:
            out_data["equipment"] = equipment_raw

        return ToolResult(
            tool_name="inspect_inventory",
            available=True,
            source=EvidenceSource.MCINSIGHT,
            freshness_ms=elapsed_ms,
            data=out_data,
            evidence=evidence,
            untrusted=True,
        )

    async def inspect_target(
        self,
        *,
        mode: str = "looking_at",
        max_distance: float = 16.0,
        include_fluids: bool = False,
        radius: int = 8,
        block_filter: str | None = None,
        timeout_s: float | None = None,
    ) -> ToolResult:
        mcp_mode = "area" if mode == "area" else "looking_at"
        args: dict[str, Any] = {"mode": mcp_mode}
        if mcp_mode == "area":
            args["radius"] = max(1, int(radius))
            if block_filter:
                args["filter"] = block_filter
        else:
            args["maxDistance"] = max(1.0, float(max_distance))
            args["includeFluids"] = bool(include_fluids)

        payload, elapsed_ms, err = await self._call_discovered(
            "inspect_target", "mc_observe_world", args, timeout_s=timeout_s
        )
        if err is not None or payload is None:
            return err or self._unavailable("inspect_target", "McInsight target observation unavailable")

        sanitized, detected = sanitize_nested_strings(payload)
        target_id = str(
            sanitized.get("blockId")
            or sanitized.get("entityId")
            or (sanitized.get("target") or {}).get("id", "")
            if isinstance(sanitized.get("target"), dict)
            else sanitized.get("blockId") or sanitized.get("entityId") or ""
        )
        fact = (
            f"live observe_world ({mcp_mode}): target={target_id}"
            if target_id
            else f"live observe_world ({mcp_mode}) completed"
        )
        return ToolResult(
            tool_name="inspect_target",
            available=True,
            source=EvidenceSource.MCINSIGHT,
            freshness_ms=elapsed_ms,
            data={
                "mode": mcp_mode,
                "observation": sanitized,
                "partial": bool(sanitized.get("partial", False)),
                "missing": sanitized.get("missing") or [],
                "sanitization": {"injection_detected": bool(detected), "neutralized_patterns": detected},
            },
            evidence=[
                EvidenceRef(
                    evidence_id=f"ev-mci-tgt-{new_id()[:8]}",
                    source=EvidenceSource.MCINSIGHT,
                    fact=fact[:400],
                    freshness_ms=elapsed_ms,
                    verified=True,
                )
            ],
            untrusted=True,
        )

    async def search_registry(
        self,
        *,
        query: str = "",
        kind: str = "item",
        mod_id: str | None = None,
        limit: int = 20,
        offset: int = 0,
        inspect_exact: bool = False,
        timeout_s: float | None = None,
    ) -> ToolResult:
        clean_query = query.strip()
        if inspect_exact and _looks_like_resource_location(clean_query) and self.has_tool("mc_inspect"):
            inspect_args: dict[str, Any] = {"target": clean_query, "kind": "auto"}
            # Upstream invariant: mc_inspect rejects limit/offset for non-tag registry entries!
            if clean_query.startswith("#"):
                inspect_args["limit"] = max(1, int(limit))
                inspect_args["offset"] = max(0, int(offset))
            payload, elapsed_ms, err = await self._call_discovered(
                "search_registry", "mc_inspect", inspect_args, timeout_s=timeout_s
            )
            if err is not None or payload is None:
                return err or self._unavailable("search_registry", "McInsight registry inspect failed")
            sanitized, detected = sanitize_nested_strings(payload)
            return ToolResult(
                tool_name="search_registry",
                available=True,
                source=EvidenceSource.MCINSIGHT,
                freshness_ms=elapsed_ms,
                data={
                    "inspected": sanitized,
                    "results": [sanitized],
                    "returned": 1,
                    "sanitization": {"injection_detected": bool(detected), "neutralized_patterns": detected},
                },
                evidence=[
                    EvidenceRef(
                        evidence_id=f"ev-mci-reg-{new_id()[:8]}",
                        source=EvidenceSource.MCINSIGHT,
                        fact=f"live registry entry {sanitized.get('id', clean_query)} ({sanitized.get('displayName', '')})"[:400],
                        freshness_ms=elapsed_ms,
                        verified=True,
                    )
                ],
                untrusted=True,
            )

        args: dict[str, Any] = {
            "kind": kind or "item",
            "limit": max(1, min(int(limit), 100)),
            "offset": max(0, int(offset)),
        }
        if clean_query:
            args["query"] = clean_query
        if mod_id:
            args["modId"] = mod_id

        payload, elapsed_ms, err = await self._call_discovered(
            "search_registry", "mc_search_registry", args, timeout_s=timeout_s
        )
        if err is not None or payload is None:
            return err or self._unavailable("search_registry", "McInsight registry search unavailable")

        sanitized, detected = sanitize_nested_strings(payload)
        rows = sanitized.get("results") if isinstance(sanitized.get("results"), list) else []
        evidence = [
            EvidenceRef(
                evidence_id=f"ev-mci-reg-{new_id()[:8]}",
                source=EvidenceSource.MCINSIGHT,
                fact=f"live registry match {r.get('id')} ({r.get('displayName', '')})"[:400],
                freshness_ms=elapsed_ms,
                verified=True,
            )
            for r in rows[:6]
            if isinstance(r, dict) and r.get("id")
        ]
        return ToolResult(
            tool_name="search_registry",
            available=True,
            source=EvidenceSource.MCINSIGHT,
            freshness_ms=elapsed_ms,
            data={
                "results": rows,
                "returned": len(rows),
                "total": sanitized.get("total"),
                "has_more": bool(sanitized.get("hasMore", False)),
                "sanitization": {"injection_detected": bool(detected), "neutralized_patterns": detected},
            },
            evidence=evidence,
            untrusted=True,
        )

    async def query_recipes(
        self,
        *,
        item: str | None = None,
        role: str = "output",
        recipe_type: str | None = None,
        mod_id: str | None = None,
        source: str = "all",
        list_types: bool = False,
        limit: int = 20,
        offset: int = 0,
        timeout_s: float | None = None,
    ) -> ToolResult:
        resolved_item = item.strip() if item else None

        # Upstream rule: mc_query_recipes requires an exact ResourceLocation or #tag; resolve display names first.
        if resolved_item and not _looks_like_resource_location(resolved_item) and self.has_tool("mc_search_registry"):
            reg_res = await self.search_registry(query=resolved_item, kind="item", limit=5, timeout_s=timeout_s)
            if reg_res.available:
                rows = reg_res.data.get("results") or []
                if rows and isinstance(rows[0], dict) and rows[0].get("id"):
                    resolved_item = str(rows[0]["id"])

        args: dict[str, Any] = {
            "listTypes": bool(list_types),
            "role": role or "any",
            "source": source or "all",
            "limit": max(1, min(int(limit), 100)),
            "offset": max(0, int(offset)),
        }
        if resolved_item and not list_types:
            args["item"] = resolved_item
        if recipe_type:
            args["type"] = recipe_type
        if mod_id:
            args["modId"] = mod_id

        payload, elapsed_ms, err = await self._call_discovered(
            "query_recipes", "mc_query_recipes", args, timeout_s=timeout_s
        )
        if err is not None or payload is None:
            return err or self._unavailable("query_recipes", "McInsight recipe query unavailable")

        sanitized, detected = sanitize_nested_strings(payload)
        if list_types:
            return ToolResult(
                tool_name="query_recipes",
                available=True,
                source=EvidenceSource.MCINSIGHT,
                freshness_ms=elapsed_ms,
                data={
                    "list_types": True,
                    "recipe_types": sanitized.get("recipeTypes") or [],
                    "active_viewers": sanitized.get("activeViewers") or [],
                    "sanitization": {"injection_detected": bool(detected), "neutralized_patterns": detected},
                },
                evidence=[
                    EvidenceRef(
                        evidence_id=f"ev-mci-rectypes-{new_id()[:8]}",
                        source=EvidenceSource.MCINSIGHT,
                        fact=f"live recipe types discovered: {len(sanitized.get('recipeTypes') or [])}",
                        freshness_ms=elapsed_ms,
                        verified=True,
                    )
                ],
                untrusted=True,
            )

        recipes = extract_mcinsight_recipes(sanitized)
        evidence: list[EvidenceRef] = []
        for rec in recipes[:6]:
            ing_str = ", ".join(f"{i['item_id']} x{i['count']}" for i in rec.get("ingredients", [])) or "raw/custom"
            override_note = " [live override]" if rec.get("overrides_vanilla") else ""
            evidence.append(
                EvidenceRef(
                    evidence_id=f"ev-mci-rec-{new_id()[:8]}",
                    source=EvidenceSource.MCINSIGHT,
                    fact=f"live recipe {rec['output_item_id']} ({rec['recipe_id']}){override_note}: {ing_str}"[:400],
                    freshness_ms=elapsed_ms,
                    verified=True,
                )
            )

        return ToolResult(
            tool_name="query_recipes",
            available=True,
            source=EvidenceSource.MCINSIGHT,
            freshness_ms=elapsed_ms,
            data={
                "resolved_item": resolved_item,
                "recipes": recipes,
                "returned": len(recipes),
                "raw_payload_keys": sorted(sanitized.keys()),
                "sanitization": {"injection_detected": bool(detected), "neutralized_patterns": detected},
            },
            evidence=evidence,
            untrusted=True,
        )

    async def query_guides(
        self,
        *,
        action: str = "search",
        query: str | None = None,
        guide_id: str | None = None,
        source: str = "all",
        mod_id: str | None = None,
        lang: str | None = None,
        limit: int = 10,
        offset: int = 0,
        timeout_s: float | None = None,
    ) -> ToolResult:
        clean_action = action if action in ("search", "list", "read") else "search"
        args: dict[str, Any] = {"action": clean_action}
        if clean_action == "read":
            if not guide_id or not guide_id.strip():
                return self._unavailable("query_guides", "guide_id is required when action='read'")
            args["guideId"] = guide_id.strip()
        else:
            args["source"] = source or "all"
            args["limit"] = max(1, min(int(limit), 50))
            args["offset"] = max(0, int(offset))
            if mod_id:
                args["modId"] = mod_id
            if clean_action == "search":
                if not query or not query.strip():
                    return self._unavailable("query_guides", "query is required when action='search'")
                args["query"] = query.strip()
                if lang:
                    args["lang"] = lang

        payload, elapsed_ms, err = await self._call_discovered(
            "query_guides", "mc_guides", args, timeout_s=timeout_s
        )
        if err is not None or payload is None:
            return err or self._unavailable("query_guides", "McInsight guides query unavailable")

        # Always sanitize guide/book text aggressively against prompt injection!
        sanitized, detected = sanitize_nested_strings(payload, max_chars=2_400)
        if isinstance(sanitized.get("content"), str):
            res = sanitize_untrusted_text(sanitized["content"], max_chars=2_400)
            sanitized["content"] = res.text
            for pat in res.neutralized_patterns:
                if pat not in detected:
                    detected.append(pat)

        hits = sanitized.get("hits") or sanitized.get("guides") or []
        evidence: list[EvidenceRef] = []
        if clean_action == "read" and isinstance(sanitized.get("content"), str):
            evidence.append(
                EvidenceRef(
                    evidence_id=f"ev-mci-guide-{new_id()[:8]}",
                    source=EvidenceSource.MCINSIGHT,
                    fact=f"in-game guide {sanitized.get('id', guide_id)} (untrusted): {sanitized['content'][:280]}"[:400],
                    freshness_ms=elapsed_ms,
                    verified=True,
                )
            )
        elif isinstance(hits, list):
            for hit in hits[:5]:
                if isinstance(hit, dict):
                    snippet = str(hit.get("snippet") or hit.get("path") or "")
                    evidence.append(
                        EvidenceRef(
                            evidence_id=f"ev-mci-guide-{new_id()[:8]}",
                            source=EvidenceSource.MCINSIGHT,
                            fact=f"in-game guide {hit.get('source', 'guide')}:{hit.get('id', '')} — {snippet[:220]}"[:400],
                            freshness_ms=elapsed_ms,
                            verified=True,
                        )
                    )

        return ToolResult(
            tool_name="query_guides",
            available=True,
            source=EvidenceSource.MCINSIGHT,
            freshness_ms=elapsed_ms,
            data={
                "action": clean_action,
                "result": sanitized,
                "partial": bool(sanitized.get("partial", False)),
                "missing": sanitized.get("missing") or [],
                "sanitization": {"injection_detected": bool(detected), "neutralized_patterns": detected},
            },
            evidence=evidence,
            untrusted=True,
        )

    async def query_world_data(
        self,
        *,
        kind: str,
        query: str | None = None,
        item: str | None = None,
        mod_id: str | None = None,
        registry: str | None = None,
        profession: str | None = None,
        search_content: bool | None = None,
        min_temp: float | None = None,
        max_temp: float | None = None,
        include_modifiers: bool | None = None,
        include_raw: bool = False,
        limit: int | None = None,
        offset: int | None = None,
        timeout_s: float | None = None,
    ) -> ToolResult:
        if kind not in _WORLD_DATA_ALLOWED_PARAMS:
            return self._unavailable(
                "query_world_data",
                f"Unsupported world_data kind {kind!r}; expected one of {sorted(_WORLD_DATA_ALLOWED_PARAMS)}",
            )

        # Strictly send ONLY parameters accepted by McInsight for this kind (prevents INVALID_PARAMETER).
        candidate_args: dict[str, Any] = {
            "query": query,
            "item": item,
            "modId": mod_id,
            "registry": registry,
            "profession": profession,
            "searchContent": search_content,
            "minTemp": min_temp,
            "maxTemp": max_temp,
            "includeModifiers": include_modifiers,
            "limit": limit,
            "offset": offset,
        }
        allowed = set(_WORLD_DATA_ALLOWED_PARAMS[kind])
        args: dict[str, Any] = {"kind": kind}
        if include_raw:
            args["includeRaw"] = True
        for k, v in candidate_args.items():
            if v is not None and k in allowed:
                args[k] = v

        payload, elapsed_ms, err = await self._call_discovered(
            "query_world_data", "mc_query_world_data", args, timeout_s=timeout_s
        )
        if err is not None or payload is None:
            return err or self._unavailable("query_world_data", f"McInsight world data ({kind}) unavailable")

        sanitized, detected = sanitize_nested_strings(payload)
        rows = sanitized.get("trades") or sanitized.get("entries") or []
        count = len(rows) if isinstance(rows, list) else 0
        evidence = [
            EvidenceRef(
                evidence_id=f"ev-mci-wd-{new_id()[:8]}",
                source=EvidenceSource.MCINSIGHT,
                fact=f"live world_data kind={kind}: returned {count} entries",
                freshness_ms=elapsed_ms,
                verified=True,
            )
        ]
        return ToolResult(
            tool_name="query_world_data",
            available=True,
            source=EvidenceSource.MCINSIGHT,
            freshness_ms=elapsed_ms,
            data={
                "kind": kind,
                "result": sanitized,
                "returned": count,
                "sanitization": {"injection_detected": bool(detected), "neutralized_patterns": detected},
            },
            evidence=evidence,
            untrusted=True,
        )
