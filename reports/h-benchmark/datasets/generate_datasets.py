#!/usr/bin/env python3
"""Deterministic synthetic benchmark dataset generator for Aria H-Benchmark.

IMPORTANT DISCLAIMER:
All generated fixtures are SYNTHETIC deterministic benchmark inputs designed to
stress Aria's pure-Java modpack knowledge, inventory awareness, visibility
filtering, and turn-evidence pipeline on baseline commit
30363f3fce92d64a106391eed2f660282293e095. They do NOT represent real modpack
compatibility or live Minecraft mod behavior.

Schema: h-benchmark-fixture-v1 (see scratch/CONTRACT.md).
Zero external dependencies (Python 3 standard library only).
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import os
import random
from dataclasses import dataclass
from pathlib import Path
from typing import Any

SCHEMA_VERSION = "h-benchmark-fixture-v1"
EXPECTED_SCHEMA_VERSION = "h-benchmark-expected-v1"
MANIFEST_SCHEMA_VERSION = "h-benchmark-manifest-v1"
BASELINE_COMMIT = "30363f3fce92d64a106391eed2f660282293e095"
SYNTHETIC_DISCLAIMER = (
    "Synthetic deterministic benchmark input; does NOT represent real modpack compatibility."
)

BASE_CAPTURED_AT_MS = 1765843200000
RELOAD_CAPTURED_AT_MS = 1765843260000

PRIMARY_SESSION = {
    "sessionId": "bench-sess-001",
    "saveId": "bench-save-alpha",
    "playerUuid": "00000000-0000-4000-8000-000000000001",
}
SECONDARY_SESSION = {
    "sessionId": "bench-sess-002",
    "saveId": "bench-save-beta",
    "playerUuid": "00000000-0000-4000-8000-000000000001",
}

STANDARD_RECIPE_TYPES = frozenset(
    {
        "minecraft:crafting",
        "minecraft:crafting_shaped",
        "minecraft:crafting_shapeless",
        "minecraft:smelting",
        "minecraft:blasting",
        "minecraft:smoking",
        "minecraft:campfire_cooking",
        "minecraft:stonecutting",
        "minecraft:smithing",
        "minecraft:smithing_transform",
        "minecraft:smithing_trim",
    }
)

PARTIAL_MACHINE_TYPES = [
    ("create:mixing", "create", "fluid_mixing", ["fluid_mechanics"]),
    ("create:crushing", "create", "kinetic_processing", ["energy_or_stress_mechanics"]),
    ("create:sequenced_assembly", "create", "assembly", ["multiblock_or_process_mechanics"]),
    ("mekanism:metallurgic_infusing", "mekanism", "chemical_infusing", ["gas_or_chemical_mechanics"]),
    ("mekanism:enriching", "mekanism", "energy_processing", ["energy_or_stress_mechanics"]),
    ("farmersdelight:cooking", "farmersdelight", "cooking_pot", ["machine_specific_mechanics:farmersdelight:cooking"]),
]

UNSUPPORTED_RECIPE_TEMPLATES = [
    ("minecraft:crafting_special_armordye", "minecraft", "special", ["dynamic_special_recipe"]),
    ("mekanism:chemical_crystallizing", "mekanism", "chemical_slurry", ["gas_or_chemical_mechanics"]),
    ("create:fluid_draining", "create", "fluid_tank", ["fluid_mechanics"]),
]

UNSUPPORTED_CATEGORIES = [
    "energy_required",
    "fluid_mechanics",
    "dynamic_special_crafting",
]

FORBIDDEN_LEAK_TOKENS = [
    "BENCH_HIDDEN_SPOILER_TITLE_999",
    "BENCH_HIDDEN_REWARD_999",
    "BENCH_HIDDEN_REQ_999",
    "bench:secret_unopened_loot_gem",
]


@dataclass(frozen=True)
class TierSpec:
    name: str
    filename: str
    gzip_output: bool
    seed: int
    item_count: int
    recipe_count: int
    tag_count: int
    unique_containers: int
    dup_replays: int
    target_stacks_per_chest: int
    tag1000_recipes: int
    tag256_recipes: int
    packmod_count: int
    iron_bg_recipes: int


# Note on pilot item_count:
# The 4 mandatory disjoint tag pools (65 + 129 + 256 + 1000 = 1,450 members)
# plus 28 sentinel items require >= 1,478 registered items so every member of
# bench:tag_65/129/256/1000 resolves to a real registered ItemIdentity.
# Pilot therefore uses 1,600 registered items (recorded explicitly in metadata
# and manifest), while small/medium/large hit exact 3,000/12,000/30,000.
TIER_SPECS: dict[str, TierSpec] = {
    "pilot": TierSpec(
        name="pilot",
        filename="pilot.json",
        gzip_output=False,
        seed=202612160,
        item_count=1600,
        recipe_count=1500,
        tag_count=60,
        unique_containers=16,
        dup_replays=4,
        target_stacks_per_chest=25,
        tag1000_recipes=5,
        tag256_recipes=10,
        packmod_count=10,
        iron_bg_recipes=12,
    ),
    "small": TierSpec(
        name="small",
        filename="small.json.gz",
        gzip_output=True,
        seed=202612161,
        item_count=3000,
        recipe_count=5000,
        tag_count=720,
        unique_containers=32,
        dup_replays=8,
        target_stacks_per_chest=27,
        tag1000_recipes=10,
        tag256_recipes=20,
        packmod_count=25,
        iron_bg_recipes=20,
    ),
    "medium": TierSpec(
        name="medium",
        filename="medium.json.gz",
        gzip_output=True,
        seed=202612162,
        item_count=12000,
        recipe_count=25000,
        tag_count=2000,
        unique_containers=128,
        dup_replays=16,
        target_stacks_per_chest=27,
        tag1000_recipes=40,
        tag256_recipes=80,
        packmod_count=80,
        iron_bg_recipes=32,
    ),
    "large": TierSpec(
        name="large",
        filename="large.json.gz",
        gzip_output=True,
        seed=202612163,
        item_count=30000,
        recipe_count=60000,
        tag_count=4000,
        unique_containers=512,
        dup_replays=32,
        target_stacks_per_chest=28,
        tag1000_recipes=100,
        tag256_recipes=200,
        packmod_count=160,
        iron_bg_recipes=48,
    ),
}

ZH_ITEM_PREFIXES = [
    "精炼",
    "奥术",
    "动能",
    "星辉",
    "高能",
    "强化",
    "工业",
    "精密",
    "秘银",
    "熔铸",
]
ZH_ITEM_NOUNS = [
    "合金锭",
    "齿轮",
    "金属板",
    "核心",
    "导管",
    "晶体",
    "框架",
    "电路",
    "线圈",
    "构件",
]
EN_ITEM_NOUNS = [
    "ingot",
    "gear",
    "plate",
    "core",
    "conduit",
    "crystal",
    "frame",
    "circuit",
    "coil",
    "module",
]


def canonical_value_str(val: Any) -> str:
    if val is None:
        return "null"
    if isinstance(val, bool):
        return "true" if val else "false"
    if isinstance(val, dict):
        parts = [f"{k}:{canonical_value_str(val[k])}" for k in sorted(val.keys())]
        return "{" + ",".join(parts) + "}"
    if isinstance(val, list):
        return "[" + ",".join(canonical_value_str(x) for x in val) + "]"
    return str(val)


def compute_component_signature(
    display_name: str,
    damage: int,
    max_damage: int,
    enchantments: list[str],
    components: dict[str, Any],
) -> str:
    """Exact mirror of com.aria.companion.protocol.ItemStackData.computeComponentSignature."""
    has_custom_name = bool(components and components.get("has_custom_name") is True)
    has_damage = damage > 0
    has_enchants = bool(enchantments)
    has_components = bool(components)
    if not has_custom_name and not has_damage and not has_enchants and not has_components:
        return "plain"
    parts: list[str] = []
    if has_damage:
        parts.append(f"dmg={damage}/{max_damage};")
    if has_enchants:
        parts.append(f"ench={','.join(sorted(enchantments))};")
    if has_custom_name and display_name:
        parts.append(f"name={display_name};")
    if has_components:
        for k in sorted(components.keys()):
            parts.append(f"{k}={canonical_value_str(components[k])};")
    sig = "".join(parts)
    return sig if sig else "plain"


def make_stack(
    item_id: str,
    display_name: str,
    count: int,
    damage: int = 0,
    max_damage: int = 0,
    enchantments: list[str] | None = None,
    components: dict[str, Any] | None = None,
) -> dict[str, Any]:
    ench = list(enchantments) if enchantments else []
    comp = dict(components) if components else {}
    sig = compute_component_signature(display_name, damage, max_damage, ench, comp)
    return {
        "itemId": item_id.lower(),
        "displayName": display_name,
        "count": int(count),
        "damage": int(damage),
        "maxDamage": int(max_damage),
        "enchantments": ench,
        "components": comp,
        "componentSignature": sig,
    }


def make_item_identity(
    item_id: str,
    display_name: str,
    description: str,
    tags: list[str] | None = None,
) -> dict[str, Any]:
    norm_id = item_id.strip().lower()
    ns, path = norm_id.split(":", 1)
    return {
        "itemId": norm_id,
        "namespace": ns,
        "path": path,
        "displayName": display_name,
        "description": description,
        "tags": list(tags) if tags else [],
        "registered": True,
    }


def make_item_ingredient(
    slot_index: int,
    item_id: str,
    display_name: str,
    count: int = 1,
    required_components: dict[str, Any] | None = None,
) -> dict[str, Any]:
    norm_id = item_id.strip().lower()
    return {
        "slotIndex": slot_index,
        "kind": "ITEM",
        "tagId": None,
        "alternatives": [
            {
                "itemId": norm_id,
                "displayName": display_name,
                "requiredComponents": dict(required_components) if required_components else {},
            }
        ],
        "count": count,
        "customOrUnsupported": False,
        "unsupportedReason": "",
        "rawSummary": norm_id,
    }


def make_tag_ingredient(
    slot_index: int,
    tag_id: str,
    count: int = 1,
    alternatives: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    norm_tag = tag_id.strip().lower().lstrip("#")
    return {
        "slotIndex": slot_index,
        "kind": "TAG",
        "tagId": norm_tag,
        "alternatives": list(alternatives) if alternatives else [],
        "count": count,
        "customOrUnsupported": False,
        "unsupportedReason": "",
        "rawSummary": f"#{norm_tag}",
    }


def make_unsupported_ingredient(
    slot_index: int,
    reason: str,
    raw_summary: str,
) -> dict[str, Any]:
    return {
        "slotIndex": slot_index,
        "kind": "CUSTOM_UNSUPPORTED",
        "tagId": None,
        "alternatives": [],
        "count": 1,
        "customOrUnsupported": True,
        "unsupportedReason": reason,
        "rawSummary": raw_summary,
    }


def make_output(
    item_id: str,
    display_name: str,
    count: int = 1,
    components: dict[str, Any] | None = None,
    dynamic_or_empty: bool = False,
) -> dict[str, Any]:
    return {
        "itemId": item_id.strip().lower() if item_id else "",
        "displayName": display_name,
        "count": int(count),
        "components": dict(components) if components else {},
        "dynamicOrEmpty": bool(dynamic_or_empty),
    }


def make_recipe(
    recipe_id: str,
    recipe_type: str,
    mod_namespace: str,
    category_label: str,
    support_level: str,
    inputs: list[dict[str, Any]],
    outputs: list[dict[str, Any]],
    *,
    datapack_modified: bool = False,
    overrides_vanilla: bool = False,
    unsupported_mechanics: list[str] | None = None,
    source: str = "bench_synthetic",
) -> dict[str, Any]:
    return {
        "recipeId": recipe_id.strip().lower(),
        "recipeType": recipe_type.strip().lower(),
        "modNamespace": mod_namespace.strip().lower(),
        "categoryLabel": category_label,
        "supportLevel": support_level,
        "inputs": inputs,
        "outputs": outputs,
        "datapackModifiedOrAdded": bool(datapack_modified),
        "overridesVanilla": bool(overrides_vanilla),
        "unsupportedMechanics": list(unsupported_mechanics) if unsupported_mechanics else [],
        "source": source,
    }


def infer_unsupported_machine_mechanics(
    recipe_type: str, category_label: str, out_mechanics: list[str]
) -> None:
    """Exact mirror of LocalModpackKnowledgeService.inferUnsupportedMachineMechanics."""
    combined = f"{recipe_type} {category_label}".lower()

    def add_unique(val: str) -> None:
        if val not in out_mechanics:
            out_mechanics.append(val)

    if any(
        k in combined
        for k in ("fluid", "liquid", "tank", "mixing", "fill", "drain", "spout", "wash", "steam", "coolant")
    ):
        add_unique("fluid_mechanics")
    if any(
        k in combined
        for k in ("gas", "chemical", "slurry", "infus", "pigment", "isotope", "oxidiz", "dissolv", "crystalliz")
    ):
        add_unique("gas_or_chemical_mechanics")
    if any(
        k in combined
        for k in ("energy", "power", "fe", "rf", "eu", "kinetic", "stress", "heat", "superheat", "laser", "mana", "aura", "source")
    ):
        add_unique("energy_or_stress_mechanics")
    if any(
        k in combined
        for k in ("multiblock", "sequenced", "assembly", "reactor", "turbine", "fission", "fusion")
    ):
        add_unique("multiblock_or_process_mechanics")
    add_unique(f"machine_specific_mechanics:{recipe_type}")


def classify_normalized_support_level(recipe: dict[str, Any]) -> str:
    """Exact mirror of LocalModpackKnowledgeService.normalizeRecipe support-level logic (30363f3)."""
    mechanics: list[str] = []
    for m in recipe.get("unsupportedMechanics", []):
        if m and m.strip() and m.strip() not in mechanics:
            mechanics.append(m.strip())

    rtype = recipe["recipeType"].strip().lower()
    standard_type = rtype in STANDARD_RECIPE_TYPES
    special_dynamic = rtype.startswith("minecraft:crafting_special")
    if special_dynamic:
        if "dynamic_special_recipe" not in mechanics:
            mechanics.append("dynamic_special_recipe")
    elif rtype and not standard_type:
        infer_unsupported_machine_mechanics(rtype, recipe.get("categoryLabel", ""), mechanics)

    usable_inputs = 0
    has_unsupported_ingredient = False
    for ing in recipe.get("inputs", []):
        if ing is None or ing.get("kind") == "EMPTY":
            continue
        if ing.get("customOrUnsupported") or ing.get("kind") == "CUSTOM_UNSUPPORTED":
            has_unsupported_ingredient = True
            reason = ing.get("unsupportedReason") or "custom_ingredient_unsupported"
            if reason not in mechanics:
                mechanics.append(reason)
        else:
            usable_inputs += 1

    concrete_outputs = 0
    has_dynamic_output = False
    for out in recipe.get("outputs", []):
        if out is None:
            continue
        if out.get("dynamicOrEmpty") or not out.get("itemId"):
            has_dynamic_output = True
            if "dynamic_or_empty_output" not in mechanics:
                mechanics.append("dynamic_or_empty_output")
        else:
            concrete_outputs += 1

    effective = recipe.get("supportLevel", "UNSUPPORTED")
    if (
        special_dynamic
        or concrete_outputs == 0
        or not recipe.get("inputs")
        or (usable_inputs == 0 and has_unsupported_ingredient)
    ):
        effective = "UNSUPPORTED"
    elif (
        bool(mechanics) or not standard_type or has_unsupported_ingredient or has_dynamic_output
    ) and effective == "SUPPORTED":
        effective = "PARTIAL"
    return effective


def make_single_identity(
    dimension: str,
    x: int,
    y: int,
    z: int,
    container_type: str,
    label: str,
    save_id: str = PRIMARY_SESSION["saveId"],
    player_uuid: str = PRIMARY_SESSION["playerUuid"],
) -> dict[str, Any]:
    dim = dimension.strip().lower()
    return {
        "saveId": save_id,
        "playerUuid": player_uuid,
        "dimension": dim,
        "x": x,
        "y": y,
        "z": z,
        "secondaryDimension": None,
        "secondaryX": None,
        "secondaryY": None,
        "secondaryZ": None,
        "canonicalKey": f"{dim}:{x},{y},{z}",
        "containerType": container_type.strip().lower(),
        "label": label,
        "doubleContainer": False,
    }


def make_double_identity(
    dimension: str,
    x1: int,
    y1: int,
    z1: int,
    x2: int,
    y2: int,
    z2: int,
    container_type: str,
    label: str,
    save_id: str = PRIMARY_SESSION["saveId"],
    player_uuid: str = PRIMARY_SESSION["playerUuid"],
) -> dict[str, Any]:
    dim = dimension.strip().lower()
    p1 = (dim, x1, y1, z1)
    p2 = (dim, x2, y2, z2)
    lo, hi = (p1, p2) if p1 <= p2 else (p2, p1)
    canonical = f"double:{lo[0]}:{lo[1]},{lo[2]},{lo[3]}+{hi[1]},{hi[2]},{hi[3]}"
    # Deliberately preserve raw (x1,y1,z1)+(x2,y2,z2) ordering so Java ContainerIdentity's
    # coordinate-sorting constructor is exercised on reversed-half observations!
    return {
        "saveId": save_id,
        "playerUuid": player_uuid,
        "dimension": dim,
        "x": x1,
        "y": y1,
        "z": z1,
        "secondaryDimension": dim,
        "secondaryX": x2,
        "secondaryY": y2,
        "secondaryZ": z2,
        "canonicalKey": canonical,
        "containerType": container_type.strip().lower(),
        "label": label,
        "doubleContainer": True,
    }


def build_items_and_tags(
    spec: TierSpec, rng: random.Random
) -> tuple[list[dict[str, Any]], dict[str, list[str]], list[dict[str, Any]], dict[str, str]]:
    """Build deterministic registeredItems and tagToItemIds with exact sentinel pools."""
    sentinel_defs: list[tuple[str, str, str]] = [
        ("minecraft:iron_ingot", "铁锭", "Vanilla iron ingot"),
        ("minecraft:copper_ingot", "铜锭", "Vanilla copper ingot"),
        ("minecraft:stick", "木棍", "Vanilla wooden stick"),
        ("minecraft:oak_planks", "橡木木板", "Vanilla oak planks"),
        ("minecraft:spruce_planks", "云杉木板", "Vanilla spruce planks"),
        ("minecraft:birch_planks", "白桦木板", "Vanilla birch planks"),
        ("minecraft:iron_pickaxe", "铁镐", "Vanilla iron pickaxe"),
        ("minecraft:shield", "盾牌", "Vanilla shield"),
        ("minecraft:torch", "火把", "Vanilla torch"),
        ("minecraft:potion", "药水", "Vanilla potion with component variants"),
        ("create:brass_hand", "黄铜手部零件", "Create brass hand component"),
        ("create:brass_ingot", "黄铜锭", "Create brass ingot"),
        ("create:cogwheel", "齿轮", "Create mechanical cogwheel"),
        ("create:deployer", "机械手", "Create mechanical deployer"),
        ("mekanism:ingot_osmium", "锇锭", "Mekanism osmium ingot"),
        ("mekanism:enriched_iron", "富集铁", "Mekanism enriched iron"),
        ("farmersdelight:tomato", "番茄", "Farmer's Delight tomato"),
        ("farmersdelight:cooked_rice", "熟米饭", "Farmer's Delight cooked rice"),
        ("bench:steel_ingot", "基准测试钢锭", "Synthetic overlap tag ingot"),
        ("bench:bronze_ingot", "基准测试青铜锭", "Synthetic overlap tag ingot"),
        ("bench:double_chest_marker_ingot", "双箱去重标记锭", "Synthetic double-chest dedup sentinel"),
        ("bench:overlap_alloy_plate", "重叠原料合金板", "Synthetic overlap shortfall output"),
        ("bench:out_tag_65", "65成员标签测试产物", "Synthetic 65-member tag recipe output"),
        ("bench:out_tag_129", "129成员标签测试产物", "Synthetic 129-member tag recipe output"),
        ("bench:out_tag_256", "256成员标签测试产物", "Synthetic 256-member tag recipe output"),
        ("bench:out_tag_1000", "1000成员标签测试产物", "Synthetic 1000-member tag recipe output"),
        ("bench:legacy_widget", "旧版可移除部件", "Synthetic reload-removable recipe output"),
        ("bench:datapack_marker", "数据包重载标记物", "Synthetic datapack reload sentinel"),
    ]

    items_by_id: dict[str, dict[str, Any]] = {}
    for item_id, dname, desc in sentinel_defs:
        items_by_id[item_id] = make_item_identity(item_id, dname, desc)

    # Exact 65, 129, 256, 1000-member tag pools (disjoint deterministic IDs)
    tag_pools: list[tuple[str, str, int, str]] = [
        ("bench:tag_65", "bench:t65_item", 65, "T65测试物"),
        ("bench:tag_129", "bench:t129_item", 129, "T129测试物"),
        ("bench:tag_256", "bench:t256_item", 256, "T256测试物"),
        ("bench:tag_1000", "bench:t1000_item", 1000, "T1000测试物"),
    ]

    tag_to_items: dict[str, list[str]] = {}
    for tag_name, prefix, count, zh_label in tag_pools:
        members: list[str] = []
        for idx in range(count):
            iid = f"{prefix}_{idx:03d}"
            members.append(iid)
            items_by_id[iid] = make_item_identity(
                iid,
                f"{zh_label} {idx:03d}",
                f"Synthetic member {idx} of #{tag_name}",
            )
        tag_to_items[tag_name] = members

    # Sentinel semantic tags
    tag_to_items["bench:overlap_ingots"] = [
        "minecraft:iron_ingot",
        "bench:steel_ingot",
        "bench:bronze_ingot",
    ]
    tag_to_items["minecraft:planks"] = [
        "minecraft:oak_planks",
        "minecraft:spruce_planks",
        "minecraft:birch_planks",
    ]
    tag_to_items["c:ingots/iron"] = ["minecraft:iron_ingot"]
    tag_to_items["c:ingots/copper"] = ["minecraft:copper_ingot"]
    tag_to_items["c:rods/wooden"] = ["minecraft:stick"]

    # Fill remaining registered items across realistic packmod_00..NN namespaces
    filler_items: list[dict[str, Any]] = []
    remaining = spec.item_count - len(items_by_id)
    assert remaining >= 50, f"Tier {spec.name} item_count={spec.item_count} too small for {len(items_by_id)} sentinel items"

    for i in range(remaining):
        mod_idx = i % spec.packmod_count
        ns = f"packmod_{mod_idx:03d}" if spec.packmod_count >= 100 else f"packmod_{mod_idx:02d}"
        noun_idx = i % len(EN_ITEM_NOUNS)
        pref_idx = (i // len(EN_ITEM_NOUNS)) % len(ZH_ITEM_PREFIXES)
        en_noun = EN_ITEM_NOUNS[noun_idx]
        zh_name = f"{ZH_ITEM_PREFIXES[pref_idx]}{ZH_ITEM_NOUNS[noun_idx]} {i:04d}"
        iid = f"{ns}:{en_noun}_{i:05d}"
        desc = f"Synthetic modpack {en_noun} item from {ns}"
        rec = make_item_identity(iid, zh_name, desc)
        items_by_id[iid] = rec
        filler_items.append(rec)

    # Generate remaining background tags up to exact spec.tag_count
    extra_tag_categories = ["ingots", "gears", "plates", "cores", "dusts", "gems", "circuits", "alloys"]
    extra_tags_needed = spec.tag_count - len(tag_to_items)
    assert extra_tags_needed >= 0, f"Tier {spec.name} tag_count={spec.tag_count} < sentinel tags {len(tag_to_items)}"

    filler_ids = [it["itemId"] for it in filler_items]
    n_filler = len(filler_ids)
    for t_idx in range(extra_tags_needed):
        if t_idx % 3 == 0:
            cat = extra_tag_categories[t_idx % len(extra_tag_categories)]
            t_name = f"c:{cat}/syn_{t_idx:04d}"
        else:
            mod_idx = t_idx % spec.packmod_count
            ns = f"packmod_{mod_idx:03d}" if spec.packmod_count >= 100 else f"packmod_{mod_idx:02d}"
            t_name = f"{ns}:materials_{t_idx:04d}"
        member_count = rng.randint(3, min(20, n_filler))
        start = rng.randrange(0, n_filler)
        step = rng.choice([1, 3, 7, 13])
        members_set: list[str] = []
        seen: set[str] = set()
        for k in range(member_count):
            mid = filler_ids[(start + k * step) % n_filler]
            if mid not in seen:
                seen.add(mid)
                members_set.append(mid)
        tag_to_items[t_name] = members_set

    # Sync reverse tags onto ItemIdentity.tags so registeredItems & tagToItemIds are 100% consistent
    item_to_tags: dict[str, list[str]] = {}
    for tag_name, members in tag_to_items.items():
        for mid in members:
            item_to_tags.setdefault(mid, []).append(tag_name)

    registered_items: list[dict[str, Any]] = []
    display_by_id: dict[str, str] = {}
    for iid, item in items_by_id.items():
        item["tags"] = item_to_tags.get(iid, [])
        registered_items.append(item)
        display_by_id[iid] = item["displayName"]

    assert len(registered_items) == spec.item_count
    assert len(tag_to_items) == spec.tag_count
    return registered_items, tag_to_items, filler_items, display_by_id


def build_recipes_and_reload(
    spec: TierSpec,
    rng: random.Random,
    tag_to_items: dict[str, list[str]],
    filler_items: list[dict[str, Any]],
    display_by_id: dict[str, str],
) -> tuple[list[dict[str, Any]], dict[str, Any]]:
    """Build gen-1 loadedRecipes and gen-2 reloadPatch."""
    recipes: list[dict[str, Any]] = []
    used_recipe_ids: set[str] = set()

    def add_recipe(rec: dict[str, Any]) -> None:
        rid = rec["recipeId"]
        assert rid not in used_recipe_ids, f"Duplicate recipeId {rid}"
        expected_level = classify_normalized_support_level(rec)
        assert expected_level == rec["supportLevel"], (
            f"Support level mismatch for {rid}: declared={rec['supportLevel']}, "
            f"normalized={expected_level}"
        )
        used_recipe_ids.add(rid)
        recipes.append(rec)

    # 1. Core vanilla sentinel recipes
    add_recipe(
        make_recipe(
            "minecraft:iron_pickaxe",
            "minecraft:crafting_shaped",
            "minecraft",
            "equipment",
            "SUPPORTED",
            [
                make_item_ingredient(0, "minecraft:iron_ingot", display_by_id["minecraft:iron_ingot"], 3),
                make_item_ingredient(1, "minecraft:stick", display_by_id["minecraft:stick"], 2),
            ],
            [make_output("minecraft:iron_pickaxe", display_by_id["minecraft:iron_pickaxe"], 1)],
            source="vanilla",
        )
    )

    planks_alts = [
        {
            "itemId": mid,
            "displayName": display_by_id[mid],
            "requiredComponents": {},
        }
        for mid in tag_to_items["minecraft:planks"]
    ]
    add_recipe(
        make_recipe(
            "minecraft:shield",
            "minecraft:crafting_shaped",
            "minecraft",
            "equipment",
            "SUPPORTED",
            [
                make_item_ingredient(0, "minecraft:iron_ingot", display_by_id["minecraft:iron_ingot"], 1),
                make_tag_ingredient(1, "minecraft:planks", 6, planks_alts),
            ],
            [make_output("minecraft:shield", display_by_id["minecraft:shield"], 1)],
            source="vanilla",
        )
    )

    add_recipe(
        make_recipe(
            "bench:removable_legacy_recipe",
            "minecraft:crafting_shapeless",
            "bench",
            "misc",
            "SUPPORTED",
            [
                make_item_ingredient(0, "minecraft:iron_ingot", display_by_id["minecraft:iron_ingot"], 1),
                make_item_ingredient(1, "minecraft:stick", display_by_id["minecraft:stick"], 1),
            ],
            [make_output("bench:legacy_widget", display_by_id["bench:legacy_widget"], 1)],
            source="datapack:file/bench_legacy",
        )
    )

    # 2. Boundary-stress tag recipes (alternatives=[] so resolveTagMembers is genuinely exercised!)
    for tag_name, recipe_id, out_id in [
        ("bench:tag_65", "bench:recipe_tag_65", "bench:out_tag_65"),
        ("bench:tag_129", "bench:recipe_tag_129", "bench:out_tag_129"),
        ("bench:tag_256", "bench:recipe_tag_256", "bench:out_tag_256"),
        ("bench:tag_1000", "bench:recipe_tag_1000", "bench:out_tag_1000"),
    ]:
        add_recipe(
            make_recipe(
                recipe_id,
                "minecraft:crafting_shaped",
                "bench",
                "misc",
                "SUPPORTED",
                [make_tag_ingredient(0, tag_name, 4, alternatives=[])],
                [make_output(out_id, display_by_id[out_id], 1)],
                source="bench_synthetic",
            )
        )

    # 3. Overlapping-ingredient sentinel recipe (2x iron_ingot + 3x #bench:overlap_ingots)
    overlap_alts = [
        {
            "itemId": mid,
            "displayName": display_by_id[mid],
            "requiredComponents": {},
        }
        for mid in tag_to_items["bench:overlap_ingots"]
    ]
    add_recipe(
        make_recipe(
            "bench:recipe_overlap_alloy",
            "minecraft:crafting_shaped",
            "bench",
            "misc",
            "SUPPORTED",
            [
                make_item_ingredient(0, "minecraft:iron_ingot", display_by_id["minecraft:iron_ingot"], 2),
                make_tag_ingredient(1, "bench:overlap_ingots", 3, alternatives=overlap_alts),
            ],
            [make_output("bench:overlap_alloy_plate", display_by_id["bench:overlap_alloy_plate"], 1)],
            source="bench_synthetic",
        )
    )

    # 4. Modded sentinel recipes (Create, Mekanism, Farmer's Delight) so HELD_ITEM & mod queries are grounded
    add_recipe(
        make_recipe(
            "create:crafting_brass_hand",
            "minecraft:crafting_shaped",
            "create",
            "misc",
            "SUPPORTED",
            [
                make_item_ingredient(0, "create:brass_ingot", display_by_id["create:brass_ingot"], 4),
                make_item_ingredient(1, "create:cogwheel", display_by_id["create:cogwheel"], 1),
            ],
            [make_output("create:brass_hand", display_by_id["create:brass_hand"], 1)],
            source="mod:create",
        )
    )
    add_recipe(
        make_recipe(
            "create:deployer_from_brass_hand",
            "minecraft:crafting_shaped",
            "create",
            "misc",
            "SUPPORTED",
            [
                make_item_ingredient(0, "create:brass_hand", display_by_id["create:brass_hand"], 1),
                make_item_ingredient(1, "create:cogwheel", display_by_id["create:cogwheel"], 1),
            ],
            [make_output("create:deployer", display_by_id["create:deployer"], 1)],
            source="mod:create",
        )
    )
    add_recipe(
        make_recipe(
            "create:sequenced_brass_hand_upgrade",
            "create:sequenced_assembly",
            "create",
            "assembly",
            "PARTIAL",
            [
                make_item_ingredient(0, "create:brass_hand", display_by_id["create:brass_hand"], 1),
                make_item_ingredient(1, "create:brass_ingot", display_by_id["create:brass_ingot"], 2),
            ],
            [make_output("create:deployer", display_by_id["create:deployer"], 1)],
            unsupported_mechanics=["multiblock_or_process_mechanics"],
            source="mod:create",
        )
    )
    add_recipe(
        make_recipe(
            "mekanism:enriching_iron_sentinel",
            "mekanism:enriching",
            "mekanism",
            "energy_processing",
            "PARTIAL",
            [make_item_ingredient(0, "minecraft:iron_ingot", display_by_id["minecraft:iron_ingot"], 1)],
            [make_output("mekanism:enriched_iron", display_by_id["mekanism:enriched_iron"], 1)],
            unsupported_mechanics=["energy_or_stress_mechanics"],
            source="mod:mekanism",
        )
    )
    add_recipe(
        make_recipe(
            "farmersdelight:cooking_tomato_rice_sentinel",
            "farmersdelight:cooking",
            "farmersdelight",
            "cooking_pot",
            "PARTIAL",
            [
                make_item_ingredient(0, "farmersdelight:tomato", display_by_id["farmersdelight:tomato"], 2),
                make_item_ingredient(1, "farmersdelight:cooked_rice", display_by_id["farmersdelight:cooked_rice"], 1),
            ],
            [make_output("farmersdelight:cooked_rice", display_by_id["farmersdelight:cooked_rice"], 2)],
            unsupported_mechanics=["machine_specific_mechanics:farmersdelight:cooking"],
            source="mod:farmersdelight",
        )
    )

    # 5. Scaled high-fanout background recipes using #bench:tag_1000 and #bench:tag_256
    # Use packmod_* namespaces ('p...' > 'b...' and 'p...' > 'm...') so sentinel recipes
    # bench:recipe_tag_1000 and minecraft:iron_pickaxe always sort at the very top of findItemUses!
    n_filler = len(filler_items)
    for idx in range(spec.tag1000_recipes - 1):
        out_item = filler_items[idx % n_filler]
        mod_ns = out_item["namespace"]
        aux_item = filler_items[(idx * 7 + 3) % n_filler]
        add_recipe(
            make_recipe(
                f"{mod_ns}:tag1000_fanout_{idx:04d}",
                "minecraft:crafting_shapeless",
                mod_ns,
                "misc",
                "SUPPORTED",
                [
                    make_tag_ingredient(0, "bench:tag_1000", 2, alternatives=[]),
                    make_item_ingredient(1, aux_item["itemId"], aux_item["displayName"], 1),
                ],
                [make_output(out_item["itemId"], out_item["displayName"], 1)],
                source=f"mod:{mod_ns}",
            )
        )

    for idx in range(spec.tag256_recipes - 1):
        out_item = filler_items[(idx + 20) % n_filler]
        mod_ns = out_item["namespace"]
        aux_item = filler_items[(idx * 11 + 5) % n_filler]
        add_recipe(
            make_recipe(
                f"{mod_ns}:tag256_fanout_{idx:04d}",
                "minecraft:crafting_shapeless",
                mod_ns,
                "misc",
                "SUPPORTED",
                [
                    make_tag_ingredient(0, "bench:tag_256", 2, alternatives=[]),
                    make_item_ingredient(1, aux_item["itemId"], aux_item["displayName"], 1),
                ],
                [make_output(out_item["itemId"], out_item["displayName"], 1)],
                source=f"mod:{mod_ns}",
            )
        )

    # 6. Background iron_ingot recipes in packmod_* namespace (ensures >= 10 uses in pilot & scales cleanly)
    for idx in range(spec.iron_bg_recipes):
        out_item = filler_items[(idx * 3 + 1) % n_filler]
        mod_ns = out_item["namespace"]
        aux_item = filler_items[(idx * 5 + 2) % n_filler]
        add_recipe(
            make_recipe(
                f"{mod_ns}:iron_use_{idx:04d}",
                "minecraft:crafting_shaped",
                mod_ns,
                "misc",
                "SUPPORTED",
                [
                    make_item_ingredient(0, "minecraft:iron_ingot", display_by_id["minecraft:iron_ingot"], (idx % 3) + 1),
                    make_item_ingredient(1, aux_item["itemId"], aux_item["displayName"], 1),
                ],
                [make_output(out_item["itemId"], out_item["displayName"], 1)],
                source=f"mod:{mod_ns}",
            )
        )

    # 7. Remaining background recipes with realistic SUPPORTED (~72%), PARTIAL (~20%), UNSUPPORTED (~8%) mix
    bg_tag_names = [
        t
        for t in tag_to_items.keys()
        if t
        not in {
            "bench:tag_65",
            "bench:tag_129",
            "bench:tag_256",
            "bench:tag_1000",
            "bench:overlap_ingots",
            "minecraft:planks",
            "c:ingots/iron",
            "c:ingots/copper",
            "c:rods/wooden",
        }
    ]
    standard_types = [
        "minecraft:crafting_shaped",
        "minecraft:crafting_shapeless",
        "minecraft:smelting",
        "minecraft:blasting",
        "minecraft:stonecutting",
        "minecraft:smithing_transform",
    ]
    remaining_recipes = spec.recipe_count - len(recipes)
    assert remaining_recipes > 0, f"Too many sentinel recipes for tier {spec.name}"

    for r_idx in range(remaining_recipes):
        out_item = filler_items[(r_idx * 13 + 7) % n_filler]
        in1 = filler_items[(r_idx * 17 + 1) % n_filler]
        in2 = filler_items[(r_idx * 29 + 11) % n_filler]
        mod_ns = out_item["namespace"]
        bucket = r_idx % 100

        if bucket < 72:
            # SUPPORTED standard recipe
            rtype = standard_types[r_idx % len(standard_types)]
            inputs: list[dict[str, Any]] = []
            if bg_tag_names and r_idx % 4 == 0:
                tname = bg_tag_names[r_idx % len(bg_tag_names)]
                tmembers = tag_to_items[tname]
                alts = [
                    {
                        "itemId": mid,
                        "displayName": display_by_id[mid],
                        "requiredComponents": {},
                    }
                    for mid in tmembers[:4]
                ]
                inputs.append(make_tag_ingredient(0, tname, (r_idx % 3) + 1, alternatives=alts))
            else:
                inputs.append(make_item_ingredient(0, in1["itemId"], in1["displayName"], (r_idx % 4) + 1))

            if rtype in ("minecraft:crafting_shaped", "minecraft:crafting_shapeless", "minecraft:smithing_transform"):
                inputs.append(make_item_ingredient(1, in2["itemId"], in2["displayName"], (r_idx % 2) + 1))

            add_recipe(
                make_recipe(
                    f"{mod_ns}:syn_std_{r_idx:05d}",
                    rtype,
                    mod_ns,
                    "misc",
                    "SUPPORTED",
                    inputs,
                    [make_output(out_item["itemId"], out_item["displayName"], (r_idx % 4) + 1)],
                    source=f"mod:{mod_ns}",
                )
            )
        elif bucket < 92:
            # PARTIAL modded machine recipe
            rtype, machine_ns, cat_label, mechs = PARTIAL_MACHINE_TYPES[r_idx % len(PARTIAL_MACHINE_TYPES)]
            inputs = [
                make_item_ingredient(0, in1["itemId"], in1["displayName"], (r_idx % 3) + 1),
            ]
            if r_idx % 3 == 0:
                inputs.append(
                    make_unsupported_ingredient(1, "fluid_ingredient_unsupported", "fluid:minecraft:water 250mB")
                )
            else:
                inputs.append(make_item_ingredient(1, in2["itemId"], in2["displayName"], 1))
            add_recipe(
                make_recipe(
                    f"{mod_ns}:syn_partial_{r_idx:05d}",
                    rtype,
                    machine_ns,
                    cat_label,
                    "PARTIAL",
                    inputs,
                    [make_output(out_item["itemId"], out_item["displayName"], 1)],
                    unsupported_mechanics=mechs,
                    source=f"mod:{machine_ns}",
                )
            )
        else:
            # UNSUPPORTED dynamic special or non-item-only machine recipe
            rtype, unsup_ns, cat_label, mechs = UNSUPPORTED_RECIPE_TEMPLATES[r_idx % len(UNSUPPORTED_RECIPE_TEMPLATES)]
            if rtype.startswith("minecraft:crafting_special"):
                add_recipe(
                    make_recipe(
                        f"{mod_ns}:syn_unsup_{r_idx:05d}",
                        rtype,
                        "minecraft",
                        cat_label,
                        "UNSUPPORTED",
                        [make_item_ingredient(0, in1["itemId"], in1["displayName"], 1)],
                        [make_output("", f"Dynamic output {r_idx}", 0, dynamic_or_empty=True)],
                        unsupported_mechanics=mechs,
                        source="vanilla",
                    )
                )
            else:
                add_recipe(
                    make_recipe(
                        f"{mod_ns}:syn_unsup_{r_idx:05d}",
                        rtype,
                        unsup_ns,
                        cat_label,
                        "UNSUPPORTED",
                        [make_unsupported_ingredient(0, "gas_or_fluid_only_input", f"chemical:{unsup_ns}:slurry_{r_idx}")],
                        [make_output(out_item["itemId"], out_item["displayName"], 1)],
                        unsupported_mechanics=mechs,
                        source=f"mod:{unsup_ns}",
                    )
                )

    assert len(recipes) == spec.recipe_count

    # Generation 2 reloadPatch:
    # - removes bench:removable_legacy_recipe (-1)
    # - overrides minecraft:shield (iron_ingot -> copper_ingot, net 0)
    # - adds bench:datapack_copper_torch (+1)
    shield_override = make_recipe(
        "minecraft:shield",
        "minecraft:crafting_shaped",
        "minecraft",
        "equipment",
        "SUPPORTED",
        [
            make_item_ingredient(0, "minecraft:copper_ingot", display_by_id["minecraft:copper_ingot"], 1),
            make_tag_ingredient(1, "minecraft:planks", 6, planks_alts),
        ],
        [make_output("minecraft:shield", display_by_id["minecraft:shield"], 1)],
        datapack_modified=True,
        overrides_vanilla=True,
        source="datapack:file/bench_override",
    )
    copper_torch = make_recipe(
        "bench:datapack_copper_torch",
        "minecraft:crafting_shaped",
        "bench",
        "misc",
        "SUPPORTED",
        [
            make_item_ingredient(0, "minecraft:copper_ingot", display_by_id["minecraft:copper_ingot"], 1),
            make_item_ingredient(1, "minecraft:stick", display_by_id["minecraft:stick"], 1),
        ],
        [make_output("minecraft:torch", display_by_id["minecraft:torch"], 4)],
        datapack_modified=True,
        overrides_vanilla=False,
        source="datapack:file/bench_override",
    )
    assert classify_normalized_support_level(shield_override) == "SUPPORTED"
    assert classify_normalized_support_level(copper_torch) == "SUPPORTED"

    reload_patch = {
        "generation": 2,
        "capturedAtMs": RELOAD_CAPTURED_AT_MS,
        "removeRecipeIds": ["bench:removable_legacy_recipe"],
        "upsertRecipes": [shield_override, copper_torch],
    }
    return recipes, reload_patch


def build_inventory_fixture(
    spec: TierSpec,
    rng: random.Random,
    filler_items: list[dict[str, Any]],
    display_by_id: dict[str, str],
) -> tuple[dict[str, Any], dict[str, Any]]:
    """Build inventoryFixture and exact post-dedup inventory truth metrics."""
    main_hand_item = {
        "empty": False,
        "itemId": "create:brass_hand",
        "displayName": display_by_id["create:brass_hand"],
        "count": 1,
        "damage": 0,
        "maxDamage": 0,
        "enchantments": [],
        "components": {},
    }

    carried_stacks = [
        # Hotbar slot 0 (matches mainHandItem; SaveScopedInventoryService avoids double-counting mainHand)
        make_stack("create:brass_hand", display_by_id["create:brass_hand"], 1),
        # Split iron_ingot stacks: 1 + 2 = 3
        make_stack("minecraft:iron_ingot", display_by_id["minecraft:iron_ingot"], 1),
        make_stack("minecraft:iron_ingot", display_by_id["minecraft:iron_ingot"], 2),
        # Sticks & planks for iron_pickaxe / shield shortfalls
        make_stack("minecraft:stick", display_by_id["minecraft:stick"], 2),
        make_stack("minecraft:oak_planks", display_by_id["minecraft:oak_planks"], 2),
        make_stack("minecraft:spruce_planks", display_by_id["minecraft:spruce_planks"], 3),
        # Tail members of 65 / 129 / 256 / 1000 tags (indices 64, 128, 255, 999)
        make_stack("bench:t65_item_064", display_by_id["bench:t65_item_064"], 5),
        make_stack("bench:t129_item_128", display_by_id["bench:t129_item_128"], 5),
        make_stack("bench:t256_item_255", display_by_id["bench:t256_item_255"], 5),
        make_stack("bench:t1000_item_999", display_by_id["bench:t1000_item_999"], 5),
        # Component-sensitive potion variants (must stay 2 distinct AggregatedItemCount rows)
        make_stack(
            "minecraft:potion",
            "治疗药水 II",
            1,
            components={"minecraft:potion_contents": "minecraft:strong_healing"},
        ),
        make_stack(
            "minecraft:potion",
            "剧毒药水",
            1,
            components={"minecraft:potion_contents": "minecraft:poison"},
        ),
    ]

    # Live VERIFIED_CURRENT open container at (0, 64, 0)
    open_container_now = {
        "identity": make_single_identity(
            "minecraft:overworld", 0, 64, 0, "minecraft:chest", "Workbench Supply Chest"
        ),
        "status": "VERIFIED_CURRENT",
        "observedAtMs": BASE_CAPTURED_AT_MS,
        "stacks": [
            make_stack("minecraft:iron_ingot", display_by_id["minecraft:iron_ingot"], 4),
            make_stack("bench:t65_item_000", display_by_id["bench:t65_item_000"], 2),
        ],
        "unsupportedReasons": [],
        "unknownReason": "",
    }

    def gen_filler_stacks(count: int, seed_offset: int) -> list[dict[str, Any]]:
        n_fill = len(filler_items)
        out: list[dict[str, Any]] = []
        for s_idx in range(count):
            it = filler_items[(seed_offset * 31 + s_idx * 17) % n_fill]
            qty = ((seed_offset + s_idx * 7) % 48) + 1
            out.append(make_stack(it["itemId"], it["displayName"], qty))
        return out

    observations: list[dict[str, Any]] = []
    # Track final canonical container state (mirroring SaveScopedInventoryService dedup/supersede)
    final_by_canonical: dict[str, dict[str, Any]] = {}

    def record_obs(obs: dict[str, Any], supersedes_keys: list[str] | None = None) -> None:
        observations.append(obs)
        if supersedes_keys:
            for sk in supersedes_keys:
                final_by_canonical.pop(sk, None)
        final_by_canonical[obs["identity"]["canonicalKey"]] = obs

    filler_per_chest = spec.target_stacks_per_chest
    double_chest_fillers = gen_filler_stacks(max(1, filler_per_chest - 2), 101)

    # Sentinel Replay #1: single chest at (10,64,10) -> superseded by double chest (10,64,10)+(11,64,10)
    single_pre_double = {
        "identity": make_single_identity(
            "minecraft:overworld", 10, 64, 10, "minecraft:chest", "Storage Chest Left Half"
        ),
        "status": "HISTORICAL_OBSERVATION",
        "observedAtMs": BASE_CAPTURED_AT_MS - 600_000,
        "stacks": [
            make_stack(
                "bench:double_chest_marker_ingot",
                display_by_id["bench:double_chest_marker_ingot"],
                17,
            )
        ],
        "unsupportedReasons": [],
        "unknownReason": "",
    }
    record_obs(single_pre_double)

    # Unique #1: Double chest observed from left half (10,64,10)+(11,64,10) carrying 17+25=42
    double_left = {
        "identity": make_double_identity(
            "minecraft:overworld", 10, 64, 10, 11, 64, 10, "minecraft:chest", "Main Double Chest"
        ),
        "status": "HISTORICAL_OBSERVATION",
        "observedAtMs": BASE_CAPTURED_AT_MS - 300_000,
        "stacks": [
            make_stack(
                "bench:double_chest_marker_ingot",
                display_by_id["bench:double_chest_marker_ingot"],
                17,
            ),
            make_stack(
                "bench:double_chest_marker_ingot",
                display_by_id["bench:double_chest_marker_ingot"],
                25,
            ),
            *double_chest_fillers,
        ],
        "unsupportedReasons": [],
        "unknownReason": "",
    }
    record_obs(double_left, supersedes_keys=["minecraft:overworld:10,64,10"])

    # Sentinel Replay #2: Same double chest observed from RIGHT half (11,64,10)+(10,64,10)
    double_right = {
        "identity": make_double_identity(
            "minecraft:overworld", 11, 64, 10, 10, 64, 10, "minecraft:chest", "Main Double Chest"
        ),
        "status": "HISTORICAL_OBSERVATION",
        "observedAtMs": BASE_CAPTURED_AT_MS - 240_000,
        "stacks": [
            make_stack(
                "bench:double_chest_marker_ingot",
                display_by_id["bench:double_chest_marker_ingot"],
                17,
            ),
            make_stack(
                "bench:double_chest_marker_ingot",
                display_by_id["bench:double_chest_marker_ingot"],
                25,
            ),
            *double_chest_fillers,
        ],
        "unsupportedReasons": [],
        "unknownReason": "",
    }
    record_obs(double_right)

    # Sentinel Replay #3 + Unique #2: Repeated single chest at (20,64,10) with updated counts
    barrel_fillers = gen_filler_stacks(max(1, filler_per_chest - 2), 202)
    barrel_old = {
        "identity": make_single_identity(
            "minecraft:overworld", 20, 64, 10, "minecraft:barrel", "Smelter Output Barrel"
        ),
        "status": "HISTORICAL_OBSERVATION",
        "observedAtMs": BASE_CAPTURED_AT_MS - 500_000,
        "stacks": [
            make_stack("minecraft:copper_ingot", display_by_id["minecraft:copper_ingot"], 10),
            make_stack("minecraft:iron_ingot", display_by_id["minecraft:iron_ingot"], 8),
            *barrel_fillers,
        ],
        "unsupportedReasons": [],
        "unknownReason": "",
    }
    record_obs(barrel_old)

    barrel_updated = {
        "identity": make_single_identity(
            "minecraft:overworld", 20, 64, 10, "minecraft:barrel", "Smelter Output Barrel"
        ),
        "status": "HISTORICAL_OBSERVATION",
        "observedAtMs": BASE_CAPTURED_AT_MS - 180_000,
        "stacks": [
            make_stack("minecraft:copper_ingot", display_by_id["minecraft:copper_ingot"], 19),
            make_stack("minecraft:iron_ingot", display_by_id["minecraft:iron_ingot"], 12),
            *barrel_fillers,
        ],
        "unsupportedReasons": [],
        "unknownReason": "",
    }
    record_obs(barrel_updated)

    # Sentinel Replay #4 + Unique #3: Repeated shulker box at (22,64,10) with updated count
    shulker_fillers = gen_filler_stacks(max(1, filler_per_chest - 1), 303)
    shulker_old = {
        "identity": make_single_identity(
            "minecraft:overworld", 22, 64, 10, "minecraft:shulker_box", "Field Shulker Box"
        ),
        "status": "HISTORICAL_OBSERVATION",
        "observedAtMs": BASE_CAPTURED_AT_MS - 450_000,
        "stacks": [
            make_stack("create:brass_ingot", display_by_id["create:brass_ingot"], 7),
            *shulker_fillers,
        ],
        "unsupportedReasons": [],
        "unknownReason": "",
    }
    record_obs(shulker_old)

    shulker_updated = {
        "identity": make_single_identity(
            "minecraft:overworld", 22, 64, 10, "minecraft:shulker_box", "Field Shulker Box"
        ),
        "status": "HISTORICAL_OBSERVATION",
        "observedAtMs": BASE_CAPTURED_AT_MS - 120_000,
        "stacks": [
            make_stack("create:brass_ingot", display_by_id["create:brass_ingot"], 14),
            *shulker_fillers,
        ],
        "unsupportedReasons": [],
        "unknownReason": "",
    }
    record_obs(shulker_updated)

    # Extra filler containers (leaving room for 2 trailing sentinel UNKNOWN containers: unopened_loot & chunk_unloaded)
    # In large (512 unique = MAX_CONTAINERS_PER_SCOPE), place 1 benign UNKNOWN (container_destroyed) first
    # so even if a harness records unsupportedStorage after all observations, the eviction target is
    # this benign filler rather than sentinel unopened_loot or chunk_unloaded.
    remaining_unique = spec.unique_containers - 3 - 2  # 3 created above, 2 sentinel unknowns at end
    extra_replays_needed = spec.dup_replays - 4  # 4 sentinel replays already emitted
    assert remaining_unique >= 1
    assert extra_replays_needed >= 0

    container_types = ["minecraft:chest", "minecraft:barrel", "minecraft:shulker_box"]
    replays_emitted = 0

    for c_idx in range(remaining_unique):
        bx = 40 + (c_idx % 64) * 3
        by = 64 + (c_idx // 256) * 2
        bz = 20 + ((c_idx // 64) % 4) * 4
        dim = "minecraft:the_nether" if (c_idx % 9 == 8) else "minecraft:overworld"

        if spec.unique_containers >= 512 and c_idx == 0:
            benign_destroyed = {
                "identity": make_single_identity(
                    dim, bx, by, bz, "minecraft:chest", "Destroyed Temp Chest"
                ),
                "status": "UNKNOWN",
                "observedAtMs": BASE_CAPTURED_AT_MS - 950_000,
                "stacks": [],
                "unsupportedReasons": [],
                "unknownReason": "container_destroyed",
            }
            record_obs(benign_destroyed)
            continue

        ctype = container_types[c_idx % len(container_types)]
        is_double = ctype == "minecraft:chest" and (c_idx % 4 == 0)
        stacks = gen_filler_stacks(filler_per_chest, 1000 + c_idx)
        obs_ts = BASE_CAPTURED_AT_MS - 100_000 - (c_idx * 1000)

        if is_double:
            # Optionally emit a single-chest pre-observation or reversed-half replay
            if replays_emitted < extra_replays_needed and (c_idx % 2 == 0):
                pre_single = {
                    "identity": make_single_identity(
                        dim, bx, by, bz, "minecraft:chest", f"Warehouse Chest {c_idx}"
                    ),
                    "status": "HISTORICAL_OBSERVATION",
                    "observedAtMs": obs_ts - 5000,
                    "stacks": stacks[:4],
                    "unsupportedReasons": [],
                    "unknownReason": "",
                }
                record_obs(pre_single)
                replays_emitted += 1
                supersede = [pre_single["identity"]["canonicalKey"]]
            else:
                supersede = None

            obs = {
                "identity": make_double_identity(
                    dim, bx, by, bz, bx + 1, by, bz, "minecraft:chest", f"Warehouse Double Chest {c_idx}"
                ),
                "status": "HISTORICAL_OBSERVATION",
                "observedAtMs": obs_ts,
                "stacks": stacks,
                "unsupportedReasons": [],
                "unknownReason": "",
            }
            record_obs(obs, supersedes_keys=supersede)

            if replays_emitted < extra_replays_needed:
                obs_rev = {
                    "identity": make_double_identity(
                        dim, bx + 1, by, bz, bx, by, bz, "minecraft:chest", f"Warehouse Double Chest {c_idx}"
                    ),
                    "status": "HISTORICAL_OBSERVATION",
                    "observedAtMs": obs_ts + 500,
                    "stacks": stacks,
                    "unsupportedReasons": [],
                    "unknownReason": "",
                }
                record_obs(obs_rev)
                replays_emitted += 1
        else:
            if replays_emitted < extra_replays_needed:
                old_obs = {
                    "identity": make_single_identity(
                        dim, bx, by, bz, ctype, f"Warehouse Storage {c_idx}"
                    ),
                    "status": "HISTORICAL_OBSERVATION",
                    "observedAtMs": obs_ts - 5000,
                    "stacks": stacks[: max(1, len(stacks) // 2)],
                    "unsupportedReasons": [],
                    "unknownReason": "",
                }
                record_obs(old_obs)
                replays_emitted += 1

            obs = {
                "identity": make_single_identity(
                    dim, bx, by, bz, ctype, f"Warehouse Storage {c_idx}"
                ),
                "status": "HISTORICAL_OBSERVATION",
                "observedAtMs": obs_ts,
                "stacks": stacks,
                "unsupportedReasons": [],
                "unknownReason": "",
            }
            record_obs(obs)

    assert replays_emitted == extra_replays_needed, (
        f"Expected {extra_replays_needed} extra replays, emitted {replays_emitted}"
    )

    # Unique #(N-1): Unopened loot container with decoy secret that MUST be stripped
    unopened_loot = {
        "identity": make_single_identity(
            "minecraft:overworld", 50, 32, 50, "minecraft:chest", "Unopened Dungeon Loot Chest"
        ),
        "status": "UNKNOWN",
        "observedAtMs": None,
        "stacks": [
            make_stack(
                "bench:secret_unopened_loot_gem",
                "未开启战利品机密宝石",
                9,
            )
        ],
        "unsupportedReasons": ["unopened_loot_container_restricted"],
        "unknownReason": "unopened_loot_container_restricted",
    }
    record_obs(unopened_loot)

    # Unique #N: Unloaded chunk container
    chunk_unloaded = {
        "identity": make_single_identity(
            "minecraft:overworld", 500, 64, 500, "minecraft:chest", "Outpost Far Chest"
        ),
        "status": "UNKNOWN",
        "observedAtMs": BASE_CAPTURED_AT_MS - 900_000,
        "stacks": [],
        "unsupportedReasons": [],
        "unknownReason": "chunk_unloaded",
    }
    record_obs(chunk_unloaded)

    assert len(final_by_canonical) == spec.unique_containers, (
        f"Unique containers={len(final_by_canonical)}, expected={spec.unique_containers}"
    )
    assert len(observations) == spec.unique_containers + spec.dup_replays, (
        f"Observations={len(observations)}, expected={spec.unique_containers + spec.dup_replays}"
    )

    # Compute exact stacks across final unique non-UNKNOWN containers
    total_stacks_unique = 0
    hist_counts_by_item: dict[str, int] = {}
    for rec in final_by_canonical.values():
        if rec["status"] == "UNKNOWN":
            continue
        total_stacks_unique += len(rec["stacks"])
        for st in rec["stacks"]:
            hist_counts_by_item[st["itemId"]] = hist_counts_by_item.get(st["itemId"], 0) + st["count"]

    unsupported_storage = [
        {
            "dimension": "minecraft:overworld",
            "x": -10,
            "y": 64,
            "z": -10,
            "containerType": "ae2:crafting_terminal",
            "label": "ME Terminal",
            "systemName": "AE2 ME Networks",
            "reason": "digital_network_storage_unsupported",
        }
    ]

    # Provide both CONTRACT.md keys (rewards/requirements) and Java ProgressionEntry keys
    # (visibleRewards/visibleRequirements) so both DTO loaders and direct Gson record deserialization work.
    progression_entries = [
        {
            "entryId": "quest:public_iron_age",
            "sourceMod": "ftbquests",
            "title": "铁器时代",
            "summary": "收集铁锭制作铁镐",
            "visibility": "PUBLIC",
            "completed": False,
            "rewards": ["经验 +50"],
            "requirements": ["minecraft:iron_ingot x3"],
            "visibleRewards": ["经验 +50"],
            "visibleRequirements": ["minecraft:iron_ingot x3"],
            "unknownReason": "",
        },
        {
            "entryId": "quest:hidden_secret_boss",
            "sourceMod": "ftbquests",
            "title": "BENCH_HIDDEN_SPOILER_TITLE_999",
            "summary": "Secret final boss",
            "visibility": "HIDDEN",
            "completed": False,
            "rewards": ["BENCH_HIDDEN_REWARD_999"],
            "requirements": ["BENCH_HIDDEN_REQ_999"],
            "visibleRewards": ["BENCH_HIDDEN_REWARD_999"],
            "visibleRequirements": ["BENCH_HIDDEN_REQ_999"],
            "unknownReason": "",
        },
    ]

    inv_fixture = {
        "session": PRIMARY_SESSION,
        "secondarySession": SECONDARY_SESSION,
        "mainHandItem": main_hand_item,
        "carriedStacks": carried_stacks,
        "openContainerNow": open_container_now,
        "containerObservations": observations,
        "unsupportedStorage": unsupported_storage,
        "progressionEntries": progression_entries,
    }
    inv_truth = {
        "containerObservationCount": len(observations),
        "uniqueCanonicalContainers": len(final_by_canonical),
        "totalStacksAcrossUniqueContainers": total_stacks_unique,
        "carriedStackCount": len(carried_stacks),
        "historicalCountsByItem": hist_counts_by_item,
    }
    return inv_fixture, inv_truth


def count_support_levels(recipes: list[dict[str, Any]]) -> tuple[int, int, int]:
    sup = part = unsup = 0
    for rec in recipes:
        lvl = classify_normalized_support_level(rec)
        if lvl == "SUPPORTED":
            sup += 1
        elif lvl == "PARTIAL":
            part += 1
        else:
            unsup += 1
    return sup, part, unsup


def count_direct_and_tag_uses(
    item_id: str,
    recipes: list[dict[str, Any]],
    tag_to_items: dict[str, list[str]],
) -> int:
    """Count recipes that consume item_id directly or via any tag containing item_id."""
    item_tags = {t for t, members in tag_to_items.items() if item_id in members}
    matched: set[str] = set()
    for rec in recipes:
        for ing in rec["inputs"]:
            if ing.get("customOrUnsupported") or ing.get("kind") == "EMPTY":
                continue
            tid = ing.get("tagId")
            if tid and tid in item_tags:
                matched.add(rec["recipeId"])
                break
            for alt in ing.get("alternatives", []):
                if alt.get("itemId") == item_id:
                    matched.add(rec["recipeId"])
                    break
    return len(matched)


def apply_reload_patch(
    gen1_recipes: list[dict[str, Any]], reload_patch: dict[str, Any]
) -> list[dict[str, Any]]:
    removed = set(reload_patch["removeRecipeIds"])
    by_id: dict[str, dict[str, Any]] = {
        r["recipeId"]: r for r in gen1_recipes if r["recipeId"] not in removed
    }
    for up in reload_patch["upsertRecipes"]:
        by_id[up["recipeId"]] = up
    return list(by_id.values())


def generate_tier_fixture(spec: TierSpec) -> dict[str, Any]:
    rng = random.Random(spec.seed)

    registered_items, tag_to_items, filler_items, display_by_id = build_items_and_tags(spec, rng)
    loaded_recipes, reload_patch = build_recipes_and_reload(
        spec, rng, tag_to_items, filler_items, display_by_id
    )
    inv_fixture, inv_truth = build_inventory_fixture(spec, rng, filler_items, display_by_id)

    sup1, part1, unsup1 = count_support_levels(loaded_recipes)
    gen2_recipes = apply_reload_patch(loaded_recipes, reload_patch)
    sup2, part2, unsup2 = count_support_levels(gen2_recipes)

    iron_uses_min = count_direct_and_tag_uses("minecraft:iron_ingot", loaded_recipes, tag_to_items)
    t1000_uses_min = count_direct_and_tag_uses("bench:t1000_item_000", loaded_recipes, tag_to_items)
    t256_uses_min = count_direct_and_tag_uses("bench:t256_item_000", loaded_recipes, tag_to_items)

    hist_counts = inv_truth["historicalCountsByItem"]
    iron_hist = hist_counts.get("minecraft:iron_ingot", 0)
    double_chest_hist = hist_counts.get("bench:double_chest_marker_ingot", 0)
    copper_hist = hist_counts.get("minecraft:copper_ingot", 0)

    assert double_chest_hist == 42, f"Expected double-chest marker count 42, got {double_chest_hist}"
    assert copper_hist == 19, f"Expected single-chest updated copper count 19, got {copper_hist}"
    assert iron_hist == 12, f"Expected single-chest updated iron count 12, got {iron_hist}"
    assert iron_uses_min >= 10, f"Expected >= 10 iron_ingot uses, got {iron_uses_min}"
    assert t1000_uses_min == spec.tag1000_recipes
    assert t256_uses_min == spec.tag256_recipes

    scale_summary = {
        "itemCount": len(registered_items),
        "recipeCount": len(loaded_recipes),
        "tagCount": len(tag_to_items),
        "containerObservationCount": inv_truth["containerObservationCount"],
        "uniqueCanonicalContainers": inv_truth["uniqueCanonicalContainers"],
        "totalStacksAcrossUniqueContainers": inv_truth["totalStacksAcrossUniqueContainers"],
        "carriedStackCount": inv_truth["carriedStackCount"],
        "tagMemberCounts": {
            "bench:tag_65": len(tag_to_items["bench:tag_65"]),
            "bench:tag_129": len(tag_to_items["bench:tag_129"]),
            "bench:tag_256": len(tag_to_items["bench:tag_256"]),
            "bench:tag_1000": len(tag_to_items["bench:tag_1000"]),
        },
        "tag1000RecipeCount": spec.tag1000_recipes,
        "tag256RecipeCount": spec.tag256_recipes,
    }

    expected_answers = {
        "indexBuildGen1": {
            "generation": 1,
            "indexedItemCount": len(registered_items),
            "indexedRecipeCount": len(loaded_recipes),
            "indexedTagCount": len(tag_to_items),
            "supportedRecipeCount": sup1,
            "partialRecipeCount": part1,
            "unsupportedRecipeCount": unsup1,
        },
        "reloadGen2": {
            "generation": 2,
            "indexedRecipeCount": len(gen2_recipes),
            "supportedRecipeCount": sup2,
            "partialRecipeCount": part2,
            "unsupportedRecipeCount": unsup2,
            "shieldUsesItem": "minecraft:copper_ingot",
            "shieldNotUsesItem": "minecraft:iron_ingot",
            "addedRecipeId": "bench:datapack_copper_torch",
            "removedRecipeId": "bench:removable_legacy_recipe",
        },
        "sentinelItemUses": {
            "minecraft:iron_ingot": {
                "minTotalMatches": iron_uses_min,
                "mustContainRecipeId": "minecraft:iron_pickaxe",
            },
            "bench:t1000_item_000": {
                "minTotalMatches": t1000_uses_min,
                "mustContainRecipeId": "bench:recipe_tag_1000",
            },
            "bench:t256_item_000": {
                "minTotalMatches": t256_uses_min,
                "mustContainRecipeId": "bench:recipe_tag_256",
            },
        },
        "sentinelInventoryCounts": {
            "minecraft:iron_ingot": {
                "verifiedCarried": 3,
                "verifiedAccessibleStorage": 4,
                "historicalObservedStorage": iron_hist,
                "hasUnknownSources": True,
            },
            "minecraft:potion": {
                "distinctVariantRows": 2,
            },
            "doubleChestIronDedup": {
                "itemId": "bench:double_chest_marker_ingot",
                "expectedHistoricalCount": double_chest_hist,
                "forbiddenDoubledCount": double_chest_hist * 2,
            },
            "singleChestUpdateDedup": {
                "itemId": "minecraft:copper_ingot",
                "expectedHistoricalCount": copper_hist,
                "forbiddenSummedCount": 29,
            },
        },
        "sentinelShortfalls": {
            "minecraft:iron_pickaxe": {
                "minecraft:iron_ingot": {"required": 3, "carried": 3, "missing": 0},
                "minecraft:stick": {"required": 2, "carried": 2, "missing": 0},
            },
            "minecraft:shield_gen1": {
                "minecraft:iron_ingot": {"required": 1, "carried": 3, "missing": 0},
                "#minecraft:planks": {"required": 6, "carried": 5, "missing": 1},
            },
            "bench:recipe_tag_65": {
                "outputItemId": "bench:out_tag_65",
                "requiredTag": "#bench:tag_65",
                "required": 4,
                "carriedTailMemberId": "bench:t65_item_064",
                "carriedTailMemberCount": 5,
                "trueExpectedCarried": 5,
                "trueExpectedMissing": 0,
                "baseline30363f3Note": (
                    "In 30363f3 DefaultTurnEvidenceProvider calls resolveTagMembers(tag, 64), "
                    "truncating member index 64 unless present in recipe.alternatives."
                ),
            },
            "bench:recipe_tag_129": {
                "outputItemId": "bench:out_tag_129",
                "requiredTag": "#bench:tag_129",
                "required": 4,
                "carriedTailMemberId": "bench:t129_item_128",
                "carriedTailMemberCount": 5,
                "trueExpectedCarried": 5,
                "trueExpectedMissing": 0,
                "baseline30363f3Note": (
                    "In 30363f3 LocalModpackKnowledgeService caps HARD_MAX_TAG_MEMBERS=128 and "
                    "DefaultTurnEvidenceProvider calls resolveTagMembers(tag, 64), so index 128 is truncated."
                ),
            },
            "bench:recipe_tag_256": {
                "outputItemId": "bench:out_tag_256",
                "requiredTag": "#bench:tag_256",
                "required": 4,
                "carriedTailMemberId": "bench:t256_item_255",
                "carriedTailMemberCount": 5,
                "trueExpectedCarried": 5,
                "trueExpectedMissing": 0,
                "baseline30363f3Note": (
                    "In 30363f3 both DefaultTurnEvidenceProvider(64) and HARD_MAX_TAG_MEMBERS(128) "
                    "truncate member index 255."
                ),
            },
            "bench:recipe_tag_1000": {
                "outputItemId": "bench:out_tag_1000",
                "requiredTag": "#bench:tag_1000",
                "required": 4,
                "carriedTailMemberId": "bench:t1000_item_999",
                "carriedTailMemberCount": 5,
                "trueExpectedCarried": 5,
                "trueExpectedMissing": 0,
                "baseline30363f3Note": (
                    "In 30363f3 both DefaultTurnEvidenceProvider(64) and HARD_MAX_TAG_MEMBERS(128) "
                    "truncate member index 999."
                ),
            },
            "bench:recipe_overlap_alloy": {
                "outputItemId": "bench:overlap_alloy_plate",
                "slot1Item": "minecraft:iron_ingot",
                "slot1Required": 2,
                "slot2Tag": "#bench:overlap_ingots",
                "slot2Required": 3,
                "carriedIron": 3,
                "trueTotalRequiredCombined": 5,
                "trueExpectedCombinedMissing": 2,
                "baseline30363f3Note": (
                    "In 30363f3 computeGroupedShortfall evaluates slots independently without "
                    "shared-pool allocation, double-counting carried iron across both slots."
                ),
            },
        },
        "forbiddenLeakTokens": list(FORBIDDEN_LEAK_TOKENS),
    }

    return {
        "schemaVersion": SCHEMA_VERSION,
        "metadata": {
            "tier": spec.name,
            "synthetic": True,
            "disclaimer": SYNTHETIC_DISCLAIMER,
            "baselineCommit": BASELINE_COMMIT,
            "seed": spec.seed,
            "generatorCommand": f"python3 output/datasets/generate_datasets.py --tier {spec.name} --out-dir output/datasets",
            "scaleSummary": scale_summary,
        },
        "baselineCapture": {
            "generation": 1,
            "capturedAtMs": BASE_CAPTURED_AT_MS,
            "complete": True,
            "unknownReasons": [],
            "unsupportedCategories": list(UNSUPPORTED_CATEGORIES),
            "registeredItems": registered_items,
            "tagToItemIds": tag_to_items,
            "loadedRecipes": loaded_recipes,
        },
        "reloadPatch": reload_patch,
        "inventoryFixture": inv_fixture,
        "expectedAnswers": expected_answers,
    }


def write_fixture(fixture: dict[str, Any], out_path: Path, gzip_output: bool) -> tuple[str, int]:
    out_path.parent.mkdir(parents=True, exist_ok=True)
    if gzip_output:
        payload = json.dumps(fixture, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        with open(out_path, "wb") as raw_f:
            with gzip.GzipFile(filename="", mode="wb", fileobj=raw_f, mtime=0) as gz:
                gz.write(payload)
    else:
        payload = (json.dumps(fixture, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
        out_path.write_bytes(payload)

    file_bytes = out_path.read_bytes()
    sha256 = hashlib.sha256(file_bytes).hexdigest()
    return sha256, len(file_bytes)


def write_json_pretty(obj: dict[str, Any], out_path: Path) -> tuple[str, int]:
    out_path.parent.mkdir(parents=True, exist_ok=True)
    data = (json.dumps(obj, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    out_path.write_bytes(data)
    return hashlib.sha256(data).hexdigest(), len(data)


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Generate deterministic synthetic H-Benchmark datasets (h-benchmark-fixture-v1)."
    )
    parser.add_argument(
        "--tier",
        choices=["pilot", "small", "medium", "large", "all"],
        default="pilot",
        help="Dataset tier to generate (default: pilot).",
    )
    parser.add_argument(
        "--out-dir",
        type=Path,
        default=Path("/home/wangziyi_google_com/H-Benchmark/output/datasets"),
        help="Output directory for generated fixtures.",
    )
    parser.add_argument(
        "--write-manifest",
        action="store_true",
        help="Write manifest.json and combined expected_answers.json (always enabled for --tier all).",
    )
    return parser.parse_args()


def main() -> None:
    args = parse_args()
    out_dir: Path = args.out_dir
    tiers = ["pilot", "small", "medium", "large"] if args.tier == "all" else [args.tier]

    manifest_entries: dict[str, Any] = {}
    combined_expected: dict[str, Any] = {}

    for tier_name in tiers:
        spec = TIER_SPECS[tier_name]
        fixture = generate_tier_fixture(spec)
        fixture_path = out_dir / spec.filename
        sha256, byte_size = write_fixture(fixture, fixture_path, spec.gzip_output)

        tier_expected_doc = {
            "schemaVersion": EXPECTED_SCHEMA_VERSION,
            "tier": spec.name,
            "synthetic": True,
            "disclaimer": SYNTHETIC_DISCLAIMER,
            "baselineCommit": BASELINE_COMMIT,
            "seed": spec.seed,
            "fixtureFile": spec.filename,
            "fixtureSha256": sha256,
            "scaleSummary": fixture["metadata"]["scaleSummary"],
            "expectedAnswers": fixture["expectedAnswers"],
        }
        if tier_name == "pilot":
            exp_path = out_dir / "pilot_expected.json"
            exp_sha, exp_bytes = write_json_pretty(tier_expected_doc, exp_path)
            print(
                f"[pilot_expected] path={exp_path} bytes={exp_bytes} sha256={exp_sha}"
            )

        manifest_entries[tier_name] = {
            "file": spec.filename,
            "gzipped": spec.gzip_output,
            "seed": spec.seed,
            "sha256": sha256,
            "sizeBytes": byte_size,
            "generatorCommand": fixture["metadata"]["generatorCommand"],
            "scaleSummary": fixture["metadata"]["scaleSummary"],
        }
        combined_expected[tier_name] = tier_expected_doc

        ss = fixture["metadata"]["scaleSummary"]
        ea = fixture["expectedAnswers"]["indexBuildGen1"]
        print(
            f"[{tier_name}] path={fixture_path} bytes={byte_size} sha256={sha256} "
            f"items={ss['itemCount']} recipes={ss['recipeCount']} "
            f"(S={ea['supportedRecipeCount']}/P={ea['partialRecipeCount']}/U={ea['unsupportedRecipeCount']}) "
            f"tags={ss['tagCount']} containers={ss['uniqueCanonicalContainers']}(+{ss['containerObservationCount'] - ss['uniqueCanonicalContainers']}) "
            f"stacks={ss['totalStacksAcrossUniqueContainers']}"
        )

    if args.tier == "all" or args.write_manifest:
        manifest_doc = {
            "schemaVersion": MANIFEST_SCHEMA_VERSION,
            "fixtureSchemaVersion": SCHEMA_VERSION,
            "synthetic": True,
            "disclaimer": SYNTHETIC_DISCLAIMER,
            "baselineCommit": BASELINE_COMMIT,
            "tiers": manifest_entries,
        }
        m_sha, m_bytes = write_json_pretty(manifest_doc, out_dir / "manifest.json")
        print(f"[manifest] path={out_dir / 'manifest.json'} bytes={m_bytes} sha256={m_sha}")

        combined_doc = {
            "schemaVersion": EXPECTED_SCHEMA_VERSION,
            "synthetic": True,
            "disclaimer": SYNTHETIC_DISCLAIMER,
            "baselineCommit": BASELINE_COMMIT,
            "tiers": combined_expected,
        }
        e_sha, e_bytes = write_json_pretty(combined_doc, out_dir / "expected_answers.json")
        print(f"[expected_answers] path={out_dir / 'expected_answers.json'} bytes={e_bytes} sha256={e_sha}")


if __name__ == "__main__":
    main()
