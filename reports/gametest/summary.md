# Aria Real Minecraft GameTest Validation Summary

- **Execution Mode**: `real_minecraft_gametest` (real NeoForge GameTestServer, zero synthetic fixture counts mixed in)
- **Timestamp (UTC)**: `2026-12-16T05:43:06.106813974Z`
- **Minecraft / NeoForge**: `1.21.1` / `21.1.268`
- **Runtime JVM**: `21.0.13.1 (Eclipse Adoptium)`
- **Compiler (`javac`)**: `21.0.13.1+2-LTS (Eclipse Temurin)`
- **Loaded Mods**: `22`
- **Total Registered Items (`BuiltInRegistries.ITEM`)**: `2749`

## 1. Headline Metrics & Explicit Denominators

| Metric | Numerator / Denominator | Coverage |
|---|---|---|
| Item Recognition (ID + Display Name + Count) | `2748 / 2748` | `100.00%` |
| Durability Extraction (Damageable Items) | `90 / 90` | `100.00%` |
| Attribute Modifier Extraction | `97 / 97` | `100.00%` |
| Food Component Extraction | `126 / 126` | `100.00%` |
| Non-Vanilla DataComponent Key Detection | `188 / 188` | `100.00%` |
| Recipe Lookup Resolution (Output + Extractable Ingredients) | `2053 / 2219` | `92.52%` |
| Modded Machine Recipe Output Items | `879` | N/A |
| Serialization Round-Trip Failures | `0` | N/A |
| Unsupported / Empty Items (`minecraft:air` etc.) | `1` | N/A |
| Failed Items | `0` | N/A |

## 2. Per-Mod Item Breakdown (Actually Loaded in GameTestServer)

| Mod Namespace | Registered | Tested OK | Unsupported | Failed | Recognition | Durability | Attributes | Food | Recipes (Modded Machine) | Ser Failures |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `apotheosis` | 49 | 49 | 0 | 0 | 100.00% (49/49) | N/A (0/0) | N/A (0/0) | N/A (0/0) | 32 (4) | 0 |
| `apothic_enchanting` | 52 | 52 | 0 | 0 | 100.00% (52/52) | 100.00% (2/2) | N/A (0/0) | N/A (0/0) | 39 (12) | 0 |
| `artifacts` | 49 | 49 | 0 | 0 | 100.00% (49/49) | N/A (0/0) | N/A (0/0) | 100.00% (3/3) | 1 (0) | 0 |
| `create` | 699 | 699 | 0 | 0 | 100.00% (699/699) | 100.00% (13/13) | 100.00% (11/11) | 100.00% (5/5) | 626 (97) | 0 |
| `farmersdelight` | 185 | 185 | 0 | 0 | 100.00% (185/185) | 100.00% (6/6) | 100.00% (6/6) | 100.00% (77/77) | 164 (53) | 0 |
| `mekanism` | 381 | 381 | 0 | 0 | 100.00% (381/381) | 100.00% (1/1) | 100.00% (17/17) | N/A (0/0) | 277 (89) | 0 |
| `minecraft` | 1333 | 1332 | 1 | 0 | 100.00% (1332/1332) | 100.00% (68/68) | 100.00% (63/63) | 100.00% (41/41) | 913 (624) | 0 |
| `patchouli` | 1 | 1 | 0 | 0 | 100.00% (1/1) | N/A (0/0) | N/A (0/0) | N/A (0/0) | 1 (0) | 0 |

## 3. Loaded Mods Inventory

| Mod ID | Name | Version | License | Source |
|---|---|---|---|---|
| `apotheosis` | Apotheosis | `8.9.0` | `LicenseRef-All-Rights-Reserved` | `modrinth` |
| `apothic_attributes` | Apothic Attributes | `2.11.0` | `LicenseRef-All-Rights-Reserved` | `modrinth` |
| `apothic_enchanting` | Apothic Enchanting | `1.6.4` | `LicenseRef-All-Rights-Reserved` | `modrinth` |
| `apothic_spawners` | Apothic Spawners | `1.4.0` | `LicenseRef-All-Rights-Reserved` | `modrinth` |
| `aria` | Aria Companion | `0.1.0` | `MIT` | `aria_local` |
| `aria_gametest` | Aria GameTest Suite (Dev Only) | `0.1.0` | `MIT` | `aria_local` |
| `artifacts` | Artifacts | `13.2.5` | `MIT` | `modrinth` |
| `cloth_config` | Cloth Config v15 API | `15.0.166` | `LGPL-3.0-only` | `modrinth` |
| `create` | Create | `6.0.10` | `LicenseRef-Create-Mod-License` | `modrinth` |
| `curios` | Curios API | `9.6.1+1.21.1` | `LGPL-3.0-or-later` | `modrinth` |
| `expandability` | ExpandAbility | `12.0.0` | `MIT` | `jar_in_jar_dependency` |
| `farmersdelight` | Farmer's Delight | `1.3.4` | `MIT` | `modrinth` |
| `flywheel` | Flywheel | `1.0.6` | `MIT` | `jar_in_jar_dependency` |
| `jei` | Just Enough Items | `19.76.1.484` | `MIT` | `modrinth` |
| `mcinsight` | McInsight | `0.1.0-beta.5` | `MIT` | `github_release` |
| `mekanism` | Mekanism | `10.7.19` | `MIT` | `modrinth` |
| `mezz_config` | MezzConfig | `0.7.4` | `MIT` | `modrinth` |
| `minecraft` | Minecraft | `1.21.1` | `Mojang EULA` | `neoforge_builtin` |
| `neoforge` | NeoForge | `21.1.268` | `LGPL-2.1` | `neoforge_builtin` |
| `patchouli` | Patchouli | `1.21.1-93-NEOFORGE` | `CC-BY-NC-SA-3.0` | `modrinth` |
| `placebo` | Placebo | `9.9.4` | `MIT` | `modrinth` |
| `ponder` | Ponder | `1.0.82+mc1.21.1` | `MIT` | `jar_in_jar_dependency` |

## 4. Unavailable or Skipped Mods

None — all requested compatible mods loaded cleanly inside headless `runGameTestServer`.

## 5. McInsight Status (Honest Boundary)

- **Mod Loaded**: `true` (version `0.1.0-beta.5`)
- **Live MCP HTTP Verified in Headless GameTest**: `false`
- **Detail**: McInsight mod v0.1.0-beta.5 loaded cleanly in NeoForge GameTestServer (Dist.DEDICATED_SERVER, server sync initialized), but upstream McInsightCommon only starts InsightHttpServer (127.0.0.1:25580-25599) in initClient() on Dist.CLIENT. Live McInsight HTTP/MCP queries therefore remain unverified in headless GameTestServer.

## 6. Recipe Engine & Modded Machine Coverage

- **Total Recipes Registered**: `4947`
- **Recipes with Item Output**: `4401`
- **Recipes with Standard Extractable Item Ingredients**: `3501`
- **Modded Custom-Input-Only Recipes (e.g. Mekanism/Create fluid/chemical inputs)**: `900`
- **Dynamic / Non-Item Output Recipes**: `546`
- **Vanilla RecipeTypes**: `7` | **Modded Machine RecipeTypes**: `47`
- **Distinct Producible Items (Any RecipeType)**: `2219` (of which `879` via modded machine recipes)

## 7. Scenario & Integration Checks

- **special_components**: `{   "sword_enchantments_ok": true,   "stored_enchantments_ok": true,   "chinese_utf8_roundtrip_ok": true,   "unbreakable_ok": true,   "has_custom_name_ok": true,   "lore_ok": true,   "custom_attribute_modifiers_ok": true,   "custom_data_keys_safe_no_raw_dump": true,   "identical_id_different_potions_distinct": true,   "shulker_container_summary_ok": true,   "untrusted_book_body_isolated": true,   "modded_item_probes": {     "create:wrench": true,     "create:mechanical_press": true,     "mekanism:atomic_disassembler": true,     "mekanism:metallurgic_infuser": true,     "farmersdelight:iron_knife": true,     "farmersdelight:beef_stew": true,     "apotheosis:gem": true,     "artifacts:running_shoes": true   },   "null_and_empty_stack_safe": true,   "all_passed": true }`
- **full_36_slot_snapshot_and_curios**: `{   "curios_mod_loaded": true,   "curios_equipped_in_test": {     "head": "artifacts:anglers_hat",     "belt": "artifacts:antidote_vessel",     "feet": "artifacts:aqua_dashers"   },   "inventory_entries_captured": 36,   "potion_entries_captured": 2,   "accessories_captured_count": 3,   "accessories_captured_ids": [     "artifacts:anglers_hat@head",     "artifacts:antidote_vessel@belt",     "artifacts:aqua_dashers@feet"   ],   "unknown_fields": [],   "local_fallback_recipes_count": 64,   "local_fallback_has_shield": true,   "snapshot_json_bytes": 31257,   "within_max_request_bytes": true,   "snapshot_roundtrip_ok": true,   "all_passed": true }`

## 8. Failure & Unsupported Categories

- `modded_custom_input_only_recipe`: 166
- `empty_or_air_item`: 1
