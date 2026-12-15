"""Independent baseline regression proof tests for the two known Aria data-fidelity bugs.

These tests are executed BEFORE @core's fixes (expected to FAIL, proving real bug reproduction)
and re-executed AFTER @core's fixes (expected to PASS against real production code).
"""

from __future__ import annotations

import asyncio
from pathlib import Path

from aria.shared.schemas import ItemStackSummary, PlayerMessageRequest

from .conftest import (
    REPO_ROOT,
    CapturingProvider,
    build_isolated_runtime,
    extract_context_json,
    make_unseen_snapshot,
)


def test_regression_36_distinct_inventory_items_not_silently_truncated_to_24(tmp_path: Path) -> None:
    """Bug 1: 36 distinct inventory items must NOT truncate silently to 24 in outbound LLM context."""
    items = [
        ItemStackSummary(
            item_id=f"zephyria:astral_shard_{idx:02d}",
            display_name=f"星澜碎片 #{idx:02d}",
            count=(idx % 8) + 1,
        )
        for idx in range(36)
    ]
    snap = make_unseen_snapshot(inventory=items)
    provider = CapturingProvider()
    comps = build_isolated_runtime(tmp_path, provider=provider, max_context_chars=18_000)

    try:
        req = PlayerMessageRequest(
            session_id=snap.session_id,
            save_id=snap.save_id,
            player_uuid=snap.player_uuid,
            message="看看我包里都有哪些材料？",
            snapshot=snap,
        )
        reply = asyncio.run(comps.runtime.handle_turn(req))
        assert reply.status.value == "ok"
        assert len(provider.captured_calls) == 1

        ctx = extract_context_json(provider.captured_calls[0]["messages"])
        outbound_inv = ctx["snapshot"]["inventory"]
        outbound_ids = [entry["item_id"] for entry in outbound_inv]

        assert len(outbound_inv) == 36, (
            f"Expected all 36 distinct inventory items in initial outbound context, got {len(outbound_inv)} "
            f"(classic 24-item truncation bug in loop.py!)"
        )
        expected_ids = [f"zephyria:astral_shard_{idx:02d}" for idx in range(36)]
        assert outbound_ids == expected_ids
    finally:
        asyncio.run(comps.shutdown())


def test_regression_inventory_components_preserved_and_identical_ids_distinguished(tmp_path: Path) -> None:
    """Bug 2 (Python): inventory components must NOT be stripped; identical item_ids with differing components must stay distinct."""
    items = [
        ItemStackSummary(
            item_id="minecraft:potion",
            display_name="治疗药水",
            count=1,
            components={
                "potion": {
                    "potion_id": "minecraft:strong_healing",
                    "effects": [{"effect_id": "minecraft:instant_health", "amplifier": 1, "duration_ticks": 1}],
                }
            },
        ),
        ItemStackSummary(
            item_id="minecraft:potion",
            display_name="剧毒药水",
            count=1,
            components={
                "potion": {
                    "potion_id": "minecraft:long_poison",
                    "effects": [{"effect_id": "minecraft:poison", "amplifier": 0, "duration_ticks": 1800}],
                }
            },
        ),
        ItemStackSummary(
            item_id="runeforge:aether_gem",
            display_name="以太宝石",
            count=1,
            components={
                "rarity": "epic",
                "attribute_modifiers": [
                    {
                        "attribute": "minecraft:generic.attack_damage",
                        "amount": 4.5,
                        "operation": "add_value",
                        "slot": "mainhand",
                    }
                ],
                "custom_data_keys": ["rune_tier", "attunement"],
            },
        ),
        ItemStackSummary(
            item_id="runeforge:aether_gem",
            display_name="以太宝石",
            count=1,
            components={
                "rarity": "rare",
                "attribute_modifiers": [
                    {
                        "attribute": "minecraft:generic.movement_speed",
                        "amount": 0.15,
                        "operation": "add_multiplied_base",
                        "slot": "feet",
                    }
                ],
                "custom_data_keys": ["rune_tier", "wind_charge"],
            },
        ),
    ]
    snap = make_unseen_snapshot(inventory=items)
    provider = CapturingProvider()
    comps = build_isolated_runtime(tmp_path, provider=provider, max_context_chars=18_000)

    try:
        req = PlayerMessageRequest(
            session_id=snap.session_id,
            save_id=snap.save_id,
            player_uuid=snap.player_uuid,
            message="这两瓶药水和两颗以太宝石各有什么区别？",
            snapshot=snap,
        )
        reply = asyncio.run(comps.runtime.handle_turn(req))
        assert reply.status.value == "ok"
        ctx = extract_context_json(provider.captured_calls[0]["messages"])
        outbound_inv = ctx["snapshot"]["inventory"]

        potions = [it for it in outbound_inv if it["item_id"] == "minecraft:potion"]
        assert len(potions) == 2, f"Expected 2 distinct minecraft:potion entries, got {len(potions)}"
        potion_ids = {
            (it.get("components") or {}).get("potion", {}).get("potion_id")
            for it in potions
        }
        assert potion_ids == {"minecraft:strong_healing", "minecraft:long_poison"}, (
            f"Inventory potion components stripped or conflated: {potions}"
        )

        gems = [it for it in outbound_inv if it["item_id"] == "runeforge:aether_gem"]
        assert len(gems) == 2, f"Expected 2 distinct runeforge:aether_gem entries, got {len(gems)}"
        gem_rarities = {(it.get("components") or {}).get("rarity") for it in gems}
        assert gem_rarities == {"epic", "rare"}, f"Modded gem components stripped or conflated: {gems}"
        gem_attrs = {
            ((it.get("components") or {}).get("attribute_modifiers") or [{}])[0].get("attribute")
            for it in gems
        }
        assert gem_attrs == {"minecraft:generic.attack_damage", "minecraft:generic.movement_speed"}
    finally:
        asyncio.run(comps.shutdown())


def test_regression_snapshot_capture_java_extracts_canonical_components() -> None:
    """Bug 2 (Java): SnapshotCapture.java must extract canonical bounded components beyond enchantments/custom_name/book."""
    java_path = REPO_ROOT / "mod" / "src" / "main" / "java" / "com" / "aria" / "companion" / "game" / "SnapshotCapture.java"
    src = java_path.read_text(encoding="utf-8")

    required_component_tokens = [
        "POTION_CONTENTS",
        "ATTRIBUTE_MODIFIERS",
        "FOOD",
        "UNBREAKABLE",
        "RARITY",
        "LORE",
        "CUSTOM_DATA",
        "custom_component_keys",
        "custom_data_keys",
        "container_summary",
        "accessories",
        "curios_not_installed",
    ]
    missing = [tok for tok in required_component_tokens if tok not in src]
    assert not missing, (
        f"SnapshotCapture.java is missing canonical component/Curios extraction tokens: {missing}"
    )
