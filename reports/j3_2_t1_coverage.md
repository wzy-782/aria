# Aria J3.2-T1 Before-and-After Recipe Coverage Report

- **Target / Branch**: `J3.2-T1` on local branch `b-compatibility/j3.2-t1` (based on `main @ 99b617d` + research `a6359b9`).
- **Environment**: Minecraft `1.21.1`, NeoForge `21.1.268`, Temurin JDK `21.0.13.1+2-LTS`, `22` loaded mods in `runGameTestServer` (including Create `6.0.10`, Mekanism `10.7.19`, Farmer's Delight `1.3.4`, Apotheosis `8.9.0`, Apothic Enchanting `1.6.4`, Apothic Spawners `1.4.0`, Artifacts `13.2.5`, JEI `19.76.1.484`, Patchouli `1.21.1-93`, McInsight `0.1.0-beta.5`, Curios `9.6.1`).
- **Machine-Readable Artifacts**:
  - Pre-change per-recipe J3.1 baseline: [j3_1_per_recipe_baseline.json](file:///home/wangziyi_google_com/aria/reports/gametest/j3_1_per_recipe_baseline.json)
  - Post-change per-recipe J3.2-T1 snapshot: [j3_2_t1_per_recipe_after.json](file:///home/wangziyi_google_com/aria/reports/gametest/j3_2_t1_per_recipe_after.json)
  - Exact per-recipe diff & full bucket breakdowns: [j3_2_t1_coverage.json](file:///home/wangziyi_google_com/aria/reports/j3_2_t1_coverage.json)

> **Policy Note**: `SUPPORTED` and `PARTIAL` are NEVER combined into a single "supported" metric. All newly extracted modded machine recipes remain explicitly classified as **`PARTIAL`** because machine placement, rotational SU/RPM, FE/t power, Blaze burner fuel, multiblock state, tool durability, and fluid/chemical tank storage remain unverified (`UNKNOWN`).

---

## 1. Exact Summary & Per-Recipe State Transitions (`4,947` Loaded Recipes)

| Classification | J3.1 Baseline | J3.2-T1 After | Net Change |
|---|---:|---:|---:|
| **`SUPPORTED`** | **2,867** (57.95%) | **2,867** (57.95%) | `0` |
| **`PARTIAL`** | **31** (0.63%) | **1,946** (39.34%) | **`+1,915`** |
| **`UNSUPPORTED`** | **2,049** (41.42%) | **134** (2.71%) | **`-1,915`** |
| **Total Loaded Recipes** | **4,947** | **4,947** | `0` |

*Registered entities in baseline & post-change captures*: `2,749` registered items, `708` registry-bound item tags (`LocalModpackKnowledgeService` reports `709` indexed tags due to one recipe-tag entry).

### 1.1 Exact Per-Recipe Transition Matrix (`4,947` -> `4,947`)

| Transition Category | Count | Notes |
|---|---:|---|
| **`UNSUPPORTED -> PARTIAL`** | **1,915** | `1,260` Mekanism + `550` Create (`538` `create:*` + `12` `farmersdelight:integration/create/*`) + `105` Farmer's Delight `cutting` |
| **`UNSUPPORTED -> SUPPORTED`** | **0** | Strict guarantee: modded machine recipes are never promoted to `SUPPORTED` |
| **`PARTIAL -> SUPPORTED`** | **0** | Existing `28` `farmersdelight:cooking` and `3` `apotheosis` custom-ingredient crafting recipes remain `PARTIAL` |
| **`SUPPORTED -> PARTIAL`** | **0** | Zero regressions |
| **`SUPPORTED -> UNSUPPORTED`** | **0** | Zero regressions |
| **`PARTIAL -> UNSUPPORTED`** | **0** | Zero regressions |
| **Newly discovered recipes** | **0** | Same deterministic 22-modpack registry snapshot |
| **Removed recipes** | **0** | Same deterministic 22-modpack registry snapshot |
| **Unchanged `SUPPORTED`** | **2,867** | Standard vanilla `crafting`, `smelting`, `blasting`, `smoking`, `campfire_cooking`, `stonecutting`, `smithing_transform` |
| **Unchanged `PARTIAL`** | **31** | `28` `farmersdelight:cooking` (heat/process enriched) + `3` `apotheosis` `minecraft:crafting` (`GemIngredient`/`SpawnEggIngredient`) |
| **Unchanged `UNSUPPORTED`** | **134** | Dynamic special/trim/smithing recipes (`45`), `mekanism:energy_conversion` Joule-only recipes (`2`), and opaque unverified Apotheosis/Apothic serializers (`87`) |

*(Check sum: `1,915 + 2,867 + 31 + 134 = 4,947`.)*

---

## 2. Breakdowns

### 2.1 By Mod Namespace (`modNamespace` of `recipeId`)

| Namespace | Total | Before (`S / P / U`) | After (`S / P / U`) | `UNSUPPORTED -> PARTIAL` | Remaining `UNSUPPORTED` Notes |
|---|---:|---|---|---:|---|
| `minecraft` | 1,291 | `1,259 / 0 / 32` | `1,259 / 0 / 32` | 0 | `18` `smithing_trim` + `14` special dynamic `crafting` |
| `create` | 1,553 | `1,013 / 0 / 540` | `1,013 / 538 / 2` | **538** | `2` `CustomRecipe` (`toolbox_dyeing`, `item_copying`) |
| `mekanism` | 1,590 | `325 / 0 / 1,265` | `325 / 1,260 / 5` | **1,260** | `3` `CustomRecipe` (`bin_extract`, `bin_insert`, `clear_configuration`) + `2` `energy_conversion` (Joules) |
| `farmersdelight` | 316 | `169 / 28 / 119` | `169 / 145 / 2` | **117** | `105` `farmersdelight:cutting` + `12` FD Create-compat (`8` milling, `3` mixing, `1` filling); `2` `CustomRecipe` (`food_serving`, `wheat_dough_from_water`) |
| `apotheosis` | 135 | `58 / 3 / 74` | `58 / 3 / 74` | 0 | `6` `minecraft:smithing` (`isSpecial=true`) + `68` opaque (`salvaging`, `spawner_modifier`, `reforging`, `gem_cutting`, `infusion`) |
| `apothic_enchanting` | 59 | `40 / 0 / 19` | `40 / 0 / 19` | 0 | `19` opaque `apothic_enchanting:infusion` / `keep_nbt_infusion` |
| `artifacts` | 3 | `3 / 0 / 0` | `3 / 0 / 0` | 0 | — |

### 2.2 Newly Recovered `UNSUPPORTED -> PARTIAL` Categories (`1,915` Recipes Across `43` Buckets)

Full serialized data in [j3_2_t1_coverage.json](file:///home/wangziyi_google_com/aria/reports/j3_2_t1_coverage.json); summary by recipe type (`recipeType == serializer` for all `43` changed buckets):

- **Create (`550` recipes = `538` `create:*` + `12` `farmersdelight:integration/create/*`)**:
  - `create:deploying` (`167`), `create:cutting` (`143`), `create:crushing` (`67`), `create:milling` (`55` = `47` `create` + `8` `farmersdelight`), `create:splashing` (`37`), `create:haunting` (`21`), `create:mixing` (`14` = `11` `create` + `3` `farmersdelight`), `create:filling` (`12` = `11` `create` + `1` `farmersdelight`), `create:item_application` (`8`), `create:pressing` (`8`), `create:compacting` (`7`), `create:mechanical_crafting` (`4`), `create:emptying` (`3`), `create:sequenced_assembly` (`3`), `create:sandpaper_polishing` (`1`).
- **Mekanism (`1,260` recipes)**:
  - `mekanism:crushing` (`200`), `mekanism:pigment_extracting` (`178`), `mekanism:painting` (`176`), `mekanism:enriching` (`169`), `mekanism:sawing` (`136`), `mekanism:injecting` (`91`), `mekanism:combining` (`82`), `mekanism:metallurgic_infusing` (`30`), `mekanism:purifying` (`28`), `mekanism:oxidizing` (`25`), `mekanism:chemical_conversion` (`24`), `mekanism:dissolution` (`23`), `mekanism:nucleosynthesizing` (`21`), `mekanism:rotary` (`17`), `mekanism:pigment_mixing` (`16`), `mekanism:reaction` (`14`), `mekanism:crystallizing` (`10`), `mekanism:washing` (`7`), `mekanism:chemical_infusing` (`4`), `mekanism:centrifuging` (`2`), `mekanism:compressing` (`2`), `mekanism:evaporating` (`2`), `mekanism:separating` (`2`), `mekanism:activating` (`1`).
  - *(Note: `mekanism:smelting` has `0` dedicated entries in the 22-modpack because Mekanism's Energized Smelter reuses vanilla `minecraft:smelting`, while `MekanismRecipeInterpreter` also supports `mekanism:smelting` when added by datapacks.)*
- **Farmer's Delight (`105` recipes)**:
  - `farmersdelight:cutting` (`105`; `farmersdelight:cooking` (`28`) stayed `PARTIAL` and gained structured `heatRequirement=HEAT_SOURCE_REQUIRED`, `processingTimeTicks`, `container` / crafting remaining item handling, and unknown placement requirements).

### 2.3 Remaining `UNSUPPORTED` Recipes (`134` Recipes) by Primary Reason

| Reason / Serializer Group | Count | Why Kept `UNSUPPORTED` |
|---|---:|---|
| `opaque_unverified_serializer` (`apotheosis` & `apothic_*`) | 87 | `apotheosis:salvaging` (28), `apothic_spawners:spawner_modifier` (26), `apothic_enchanting:infusion` (20), `apotheosis:gem_cutting` (5), `apotheosis:reforging` (5), `keep_nbt_infusion` (2), `potion_charm_infusion` (1) — custom world/NBT/enchant/tier schemas intentionally excluded per J3.2-T1 scope |
| `dynamic_special_crafting` (Vanilla + Mod `CustomRecipe` / `MapExtending` / `smithing`) | 27 | `13` vanilla `crafting_special_*` + `1` `crafting_decorated_pot` + `7` mod `CustomRecipe` (`create:toolbox_dyeing`, `create:item_copying`, `farmersdelight:dough`, `farmersdelight:food_serving`, `mekanism:bin_extract`, `bin_insert`, `clear_configuration`) + **`6` Apotheosis `minecraft:smithing` dynamic modifiers** (`sigil_add_sockets`, `malice`, `socketing`, `supremacy`, `unnaming`, `widthdrawal`) |
| `dynamic_armor_trim_output` | 18 | Vanilla `minecraft:smithing_trim` (`SmithingTrimRecipe`) — output depends dynamically on armor item + trim pattern/material |
| `machine_specific:mekanism:energy_conversion` | 2 | Converts redstone/items to raw Joules (FE energy only, `RESOURCE_DYNAMIC`, zero item/fluid/chemical output) |

*(Reason occurrence totals before vs after in [j3_2_t1_coverage.json](file:///home/wangziyi_google_com/aria/reports/j3_2_t1_coverage.json): before had `2,026` `dynamic_or_empty_output` & `1,944` `dynamic_special_crafting` tags; after removes false `dynamic_special_crafting` from all `1,915` recovered recipes.)*

---

## 3. Manual Spot Inspection of Real Extracted Samples

All samples inspected directly in [j3_2_t1_per_recipe_after.json](file:///home/wangziyi_google_com/aria/reports/gametest/j3_2_t1_per_recipe_after.json):

1. **`create:mixing/brass_ingot`** (`PARTIAL`, `ser=create:mixing`):
   - `processMetadata`: `CODEC_JSON`, `heatRequirement="HEATED"`, `knownRequirements=["heat:HEATED"]`, `unknownRequirements=["kinetic_rpm_su_not_verified", "basin_placement_and_mixer_or_press_unverified", "blaze_burner_fuel_and_placement_unverified", "player_machine_ownership_unknown"]`.
   - `inputs`: `#c:ingots/copper` x1 (`TAG`, `CONSUMABLE`), `#c:ingots/zinc` x1 (`TAG`, `CONSUMABLE`).
   - `outputs`: `create:brass_ingot` x2 (`ITEM`, `GUARANTEED`, `1.0`).
2. **`create:crushing/raw_copper`** (`PARTIAL`, `ser=create:crushing`):
   - `processingTimeTicks=400`.
   - `outputs`: `create:crushed_raw_copper` x1 (`GUARANTEED`), `create:experience_nugget` x1 (`chance=0.75`, `probabilityKind="CHANCE"`).
3. **`create:filling/blaze_cake`** (`PARTIAL`, `ser=create:filling`):
   - `inputs`: `create:blaze_cake_base` x1 (`ITEM`), `minecraft:lava` `250 mb` (`FLUID`).
   - `outputs`: `create:blaze_cake` x1 (`ITEM`, `GUARANTEED`).
4. **`create:deploying/chiseled_copper_from_deoxidising`** (`PARTIAL`, `ser=create:deploying`):
   - Preserves `keep_held_item` as `role="CATALYST"` vs `CONSUMABLE`.
5. **`create:sequenced_assembly/precision_mechanism`** (`PARTIAL`, `ser=create:sequenced_assembly`):
   - `stageCount=3`, `loops=5`, `knownRequirements=["sequenced_loops:5", "transitional_item:create:incomplete_precision_mechanism", "weighted_probabilistic_outputs"]`.
   - Consumable inputs scaled by `loops`: `#c:plates/gold` x1, `create:cogwheel` x5, `create:large_cogwheel` x5, `#c:nuggets/iron` x5 (slot-0 transitional item stripped).
   - Normalized weighted outputs: `create:precision_mechanism` (`0.8`, `WEIGHTED_RESULT`) + 8 scrap outputs summing cleanly to `1.0`.
6. **`mekanism:metallurgic_infusing/alloy/infused`** (`PARTIAL`, `ser=mekanism:metallurgic_infusing`):
   - `processingTimeTicks=200`, `perTickConsumption=false`, `knownRequirements=["base_energy_j_per_tick:50", "processing_ticks:200"]`.
   - `inputs`: `#c:ingots/copper` x1 (`TAG`, `item`), `#mekanism:redstone` `10 mb` (`KIND_CHEMICAL`, never misclassified as `FLUID`).
   - `outputs`: `mekanism:alloy_infused` x1 (`GUARANTEED`).
7. **`mekanism:reaction/wood_gasification/logs`** (`PARTIAL`, `ser=mekanism:reaction`):
   - `inputs`: `#minecraft:logs` x4 (`TAG`), `#minecraft:water` `400 mb` (`KIND_FLUID`), `mekanism:oxygen` `400 mb` (`KIND_CHEMICAL`).
   - `outputs`: `mekanism:dust_charcoal` x1 (`ITEM`), `mekanism:hydrogen` `400 mb` (`RESOURCE_CHEMICAL`).
8. **`mekanism:rotary/brine`** (`PARTIAL`, `ser=mekanism:rotary`):
   - Cleanly separates `FLUID` `#c:brine` (`1 mb`) & `CHEMICAL` `mekanism:brine` (`1 mb`) inputs/outputs despite sharing the same ID `mekanism:brine`.
9. **`mekanism:sawing/button`** (`PARTIAL`, `ser=mekanism:sawing`):
   - `outputs`: `mekanism:sawdust` x1 (`GUARANTEED`) + `mekanism:sawdust` x1 (`chance=0.25`, `CHANCE`).
10. **`farmersdelight:cutting/acacia_log`** (`PARTIAL`, `ser=farmersdelight:cutting`):
    - `inputs`: `minecraft:acacia_log` x1 (`CONSUMABLE`) + `#minecraft:axes` x1 (`TOOL`, recovered past `item_ability` compound).
    - `outputs`: `minecraft:stripped_acacia_log` x1 + `farmersdelight:tree_bark` x1 (`GUARANTEED`).
11. **`apotheosis:book`** (`SUPPORTED`, `minecraft:crafting_shapeless`):
    - Output DataComponents preserved: `patchouli:guide_book` `components={"custom_component_keys": ["patchouli:book"]}`.

---

## 4. Explicit Remaining Compatibility Gaps & Next Milestone

1. **JEI-Only Synthetic / Pseudorecipe Mechanics (Not in `RecipeManager`)**: Mekanism `FissionReactor`, `ThermoelectricBoiler`, and `SPS` (`antimatter` conversion) exist as JEI categories rather than `RecipeManager` entries and remain unindexed (`J3.2-T2` candidate if needed).
2. **Apotheosis & Apothic Custom Mod Mechanics (`87` recipes)**: `apotheosis:salvaging`, `apotheosis:reforging`, `apotheosis:gem_cutting`, `apothic_spawners:spawner_modifier`, `apothic_enchanting:infusion` / `keep_nbt_infusion` remain `UNSUPPORTED` until audited individually against source bytecode (`J3.2-T3` / optional adapter batch).
3. **Runtime Machine, World, Fluid/Chemical Tank, & Modded Storage Awareness**: Fluids/chemicals, tank levels, Blaze burner states, kinetic network RPM/SU, FE buffers, multiblock assembly, and AE2/Refined Storage networks remain explicitly `UNKNOWN` in J3.2-T1.
4. **KubeJS / CraftTweaker Live Pack Integration**: Reload timing aligns with NeoForge datapack reload/tag sync (`TagsUpdatedEvent` + `OnDatapackSyncEvent`); KubeJS/CraftTweaker mod JARs are not yet in `mod/.gametest_mods/`.
5. **Recommended Next Milestone**: **`J3.2-T2` / `J4`** — Proceed either to selective optional-viewer/Apotheosis/script-reload follow-up (`J3.2-T2`) OR advance to **Batch `J4` — Dynamic Adventure Planning** while strictly respecting the J3.2-T1 machine `PARTIAL` and world-precondition `UNKNOWN` boundaries.
