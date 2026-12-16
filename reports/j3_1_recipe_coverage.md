# J3.1 22-Modpack Real Recipe Coverage & Unsupported Breakdown Audit

- **Audit Scope / Run Date**: `2026-12-16` (`MC 1.21.1` / `NeoForge 21.1.268`, headless `runGameTestServer` with `22` loaded mods)
- **Primary Evidence Sources**:
  - [j3_recipe_coverage.json](file:///home/wangziyi_google_com/aria/reports/gametest/j3_recipe_coverage.json) (`RuntimeRegistryAndRecipeCapture.captureRecipeCoverageReport`)
  - [j3_gametest_metrics.json](file:///home/wangziyi_google_com/aria/reports/gametest/j3_gametest_metrics.json) (`J3ModpackAndVisibilityGameTests`)
  - [gametest_report.json](file:///home/wangziyi_google_com/aria/reports/gametest/gametest_report.json) & [summary.md](file:///home/wangziyi_google_com/aria/reports/gametest/summary.md) (`AriaItemRegistryGameTests`)
  - [RuntimeRegistryAndRecipeCapture.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/game/RuntimeRegistryAndRecipeCapture.java#L517-L665)
- **J3.1 Policy Guard**: Strictly read-only audit; **zero** mod adapter expansion or recipe classification changes were applied in J3.1.

---

## 1. Headline Pack Telemetry (`2,749` Items / `708` Tags / `4,947` Recipes)

| Metric | Value | Share / Detail |
|---|---:|---|
| Registered Items (`BuiltInRegistries.ITEM`) | `2,749` | `2,748` non-air tested OK (`100.00%` recognition, `0` serialization failures) |
| Indexed Item Tags | `708` | Largest observed tag in pack: `c:dyed` (`192` members) |
| Loaded Recipes (`RecipeManager`) | `4,947` | Across `54` `RecipeType`s (`7` vanilla + `47` modded) and `121` `(namespace, type, serializer, supportLevel, isSpecial, isCustomRecipe, primaryReason)` buckets |
| `RuntimeRegistryAndRecipeCapture` `SUPPORTED` | `2,867` | `57.95%` (`37` buckets) |
| `RuntimeRegistryAndRecipeCapture` `PARTIAL` | `31` | `0.63%` (`3` buckets) |
| `RuntimeRegistryAndRecipeCapture` `UNSUPPORTED` | `2,049` | `41.42%` (`81` buckets) |
| Direct `RecipeManager` Probe: Item Output (`!getResultItem().isEmpty()`) | `4,401` | `88.96%` (`2,219` distinct producible items; `879` via modded machines) |
| Direct `RecipeManager` Probe: Standard `getIngredients()` + Item Output | `3,501` | `70.77%` (`2,053 / 2,219 = 92.52%` item-level recipe resolution) |
| Direct `RecipeManager` Probe: Modded Custom Inputs Only (Item Output, Empty `getIngredients()`) | `900` | `18.19%` |
| Direct `RecipeManager` Probe: Dynamic / Non-Item Output (`getResultItem().isEmpty()`) | `546` | `11.04%` |

---

## 2. Summary by Mod Namespace & Support Level

| Mod Namespace | Total Recipes | `SUPPORTED` | `PARTIAL` | `UNSUPPORTED` | `SUPPORTED` % | Primary Non-Supported Mechanics |
|---|---:|---:|---:|---:|---:|---|
| `mekanism` | `1,590` | `325` | `0` | `1,265` | `20.44%` | `isSpecial=true` (`1,262` machine recipes: gas/slurry/pigment/energy/fluid) + `3` `CustomRecipe` (`bin_*`, `clear_configuration`) |
| `create` | `1,553` | `1,013` | `0` | `540` | `65.23%` | `isSpecial=true` (`538` machine recipes: kinetic, rollable chance outputs, fluids, sequenced assembly) + `2` `CustomRecipe` |
| `minecraft` | `1,291` | `1,259` | `0` | `32` | `97.52%` | `18` `smithing_trim` + `13` `CustomRecipe` crafting specials + `1` `crafting_special_mapextending` |
| `farmersdelight` | `316` | `169` | `28` | `119` | `53.48%` | `28` `PARTIAL` `cooking`; `105` `cutting` (`isSpecial=true`) + `12` Create-compat (`isSpecial=true`) + `2` `CustomRecipe` |
| `apotheosis` | `135` | `58` | `3` | `74` | `42.96%` | `64` dynamic non-item outputs (`salvaging`, `spawner_modifier`, `gem_cutting`, `reforging`) + `6` `smithing` specials + `4` `infusion` + `3` `PARTIAL` (`GemIngredient` / `SpawnEggIngredient`) |
| `apothic_enchanting` | `59` | `40` | `0` | `19` | `67.80%` | `19` `apothic_enchanting:infusion` (`custom_machine_inputs_unextractable`, altar stats) |
| `artifacts` | `3` | `3` | `0` | `0` | `100.00%` | None |
| **Total** | **`4,947`** | **`2,867`** | **`31`** | **`2,049`** | **`57.95%`** | — |

---

## 3. Root Cause Analysis of the `2,049` `UNSUPPORTED` & `31` `PARTIAL` Recipes

Comparing `j3_recipe_coverage.json` against [RuntimeRegistryAndRecipeCapture.java#L535-L649](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/game/RuntimeRegistryAndRecipeCapture.java#L535-L649) and `AriaItemRegistryGameTests.indexAllRecipes` (`gametest_report.json`) pinpoints **five exact causes** for all `2,049` `UNSUPPORTED` recipes:

| Group | Count | `isSpecial` | `isCustomRecipe` | Mechanism / Root Cause | Honest Assessment |
|---|---:|---|---|---|---:|
| **A. Modded machine `RecipeType`s flagged `isSpecial() == true`** (`mekanism:*`, `create:*`, `farmersdelight:cutting`, FD->Create compat) | **`1,917`** | `true` | `false` | `RuntimeRegistryAndRecipeCapture.java:535` treats `recipe.isSpecial()` identically to `CustomRecipe` (`isSpecialOrDynamic`), skipping `getResultItem(registries)` and forcing `UNSUPPORTED` (`dynamic_special_crafting`). In MC 1.21.1, modded machines override `Recipe.isSpecial()` to `true` solely to exclude machine recipes from the vanilla crafting recipe book. Cross-checking `3,501` standard-ingredient recipes in `RecipeManager` against `2,867 + 31 = 2,898` currently extracted recipes proves **`603`** modded machine recipes already expose standard `getIngredients()` + `getResultItem()`! | **Generic integration candidate** (`PARTIAL` with side-channel notes; **do not** mark `SUPPORTED`) |
| **B. Genuine `CustomRecipe` + vanilla `crafting_special_mapextending`** (`13` vanilla crafting specials, `2` Create, `2` FD, `3` Mekanism, `1` `map_extending`) | **`21`** | `true` | `20` `true` / `1` `false` | Runtime NBT/state-dependent crafting (`armor_dye`, `firework_rocket`, `tipped_arrow`, `decorated_pot`, `toolbox_dyeing`, `bin_extract`, etc.) with no static item recipe. | **Correctly `UNSUPPORTED`** |
| **C. Apotheosis dynamic smithing modifiers** (`add_sockets`, `malice`, `socketing`, `supremacy`, `unnaming`, `withdrawal`) | **`6`** | `true` | `false` | `minecraft:smithing` recipes mutating affix/socket/rarity NBT dynamically on existing gear. | **Correctly `UNSUPPORTED`** |
| **D. Vanilla `minecraft:smithing_trim`** | **`18`** | `false` | `false` | `SmithingTrimRecipe` applies dynamic trim pattern/material metadata rather than producing a fixed new item (`dynamic_armor_trim_output`). | **Correctly `UNSUPPORTED`** |
| **E. Non-`isSpecial` modded altar / dynamic-output recipes** (`apotheosis:salvaging` `28`, `apothic_spawners:spawner_modifier` `26`, `apothic_enchanting:infusion` `23`, `apotheosis:gem_cutting` `5`, `apotheosis:reforging` `5`) | **`87`** | `false` | `false` | `64` return empty `getResultItem()` (`dynamic_or_non_item_output`: loot salvaging, spawner/gem NBT upgrades); `23` (`apothic_enchanting:infusion`) expose no vanilla `getIngredients()` (`custom_machine_inputs_unextractable`) and require Eterna/Quarcana/Rectification altar levels. | **Dedicated mod adapter** needed (or remain `UNSUPPORTED` for non-item NBT mutations) |

**`PARTIAL` Breakdown (`31` recipes)**:
- `28` `farmersdelight:cooking` (`isSpecial=false`): standard `getIngredients()` + `getResultItem()` extracted; marked `PARTIAL` with `heat_required` and `machine_specific:farmersdelight:cooking` (container/bowl semantics not modeled as full crafting table).
- `3` `apotheosis` `minecraft:crafting` (`minecraft:crafting_shaped`): `2` use `GemIngredient` (`custom_ingredient:GemIngredient`), `1` uses `SpawnEggIngredient` (`custom_ingredient:SpawnEggIngredient`); enumerable item alternatives extracted while flagging custom predicate caveats.

---

## 4. Complete Breakdown of All `84` Non-`SUPPORTED` Buckets (`31` `PARTIAL` + `2,049` `UNSUPPORTED`)

<details>
<summary>Full 84-bucket table from <code>reports/gametest/j3_recipe_coverage.json</code> (sum = 31 PARTIAL + 2,049 UNSUPPORTED = 2,080)</summary>

| Support | Namespace | RecipeType | RecipeSerializer | `isSpecial` | `isCustom` | Primary Reason | Count | Sample Recipe IDs |
|---|---|---|---|---|---|---|---:|---|
| `PARTIAL` | `farmersdelight` | `farmersdelight:cooking` | `farmersdelight:cooking` | `false` | `false` | `machine_specific:farmersdelight:cooking` | 28 | `farmersdelight:cooking/apple_cider`, `farmersdelight:cooking/baked_cod_stew` |
| `PARTIAL` | `apotheosis` | `minecraft:crafting` | `minecraft:crafting_shaped` | `false` | `false` | `custom_ingredient:GemIngredient` | 2 | `apotheosis:pinnacle_spawner_upgrade_rune`, `apotheosis:raven_enchanting_table` |
| `PARTIAL` | `apotheosis` | `minecraft:crafting` | `minecraft:crafting_shaped` | `false` | `false` | `custom_ingredient:SpawnEggIngredient` | 1 | `apotheosis:ascent_spawner_upgrade_rune` |
| `UNSUPPORTED` | `mekanism` | `mekanism:crushing` | `mekanism:crushing` | `true` | `false` | `dynamic_special_crafting` | 200 | `mekanism:crushing/andesite/from_polished`, `mekanism:crushing/andesite/slab_from_polished_slab` |
| `UNSUPPORTED` | `mekanism` | `mekanism:pigment_extracting` | `mekanism:pigment_extracting` | `true` | `false` | `dynamic_special_crafting` | 178 | `mekanism:pigment_extracting/banner/black`, `mekanism:pigment_extracting/banner/blue` |
| `UNSUPPORTED` | `mekanism` | `mekanism:painting` | `mekanism:painting` | `true` | `false` | `dynamic_special_crafting` | 176 | `mekanism:painting/banner/black`, `mekanism:painting/banner/blue` |
| `UNSUPPORTED` | `mekanism` | `mekanism:enriching` | `mekanism:enriching` | `true` | `false` | `dynamic_special_crafting` | 169 | `mekanism:enriching/charcoal`, `mekanism:enriching/charcoal_dust` |
| `UNSUPPORTED` | `create` | `create:deploying` | `create:deploying` | `true` | `false` | `dynamic_special_crafting` | 167 | `create:deploying/chiseled_copper_from_deoxidising`, `create:deploying/chiseled_copper_from_removing_wax` |
| `UNSUPPORTED` | `create` | `create:cutting` | `create:cutting` | `true` | `false` | `dynamic_special_crafting` | 143 | `create:cutting/andesite_alloy`, `create:cutting/bamboo_planks` |
| `UNSUPPORTED` | `mekanism` | `mekanism:sawing` | `mekanism:sawing` | `true` | `false` | `dynamic_special_crafting` | 136 | `mekanism:compat/farmersdelight/sawing/chicken_cuts`, `mekanism:compat/farmersdelight/sawing/cod_slice` |
| `UNSUPPORTED` | `farmersdelight` | `farmersdelight:cutting` | `farmersdelight:cutting` | `true` | `false` | `dynamic_special_crafting` | 105 | `farmersdelight:cutting/acacia_log`, `farmersdelight:cutting/acacia_wood` |
| `UNSUPPORTED` | `mekanism` | `mekanism:injecting` | `mekanism:injecting` | `true` | `false` | `dynamic_special_crafting` | 91 | `mekanism:injecting/brick_to_clay_ball`, `mekanism:injecting/concrete/black` |
| `UNSUPPORTED` | `mekanism` | `mekanism:combining` | `mekanism:combining` | `true` | `false` | `dynamic_special_crafting` | 82 | `mekanism:combining/dye/black_to_light_gray`, `mekanism:combining/dye/cyan` |
| `UNSUPPORTED` | `create` | `create:crushing` | `create:crushing` | `true` | `false` | `dynamic_special_crafting` | 67 | `create:crushing/amethyst_block`, `create:crushing/amethyst_cluster` |
| `UNSUPPORTED` | `create` | `create:milling` | `create:milling` | `true` | `false` | `dynamic_special_crafting` | 47 | `create:milling/allium`, `create:milling/andesite` |
| `UNSUPPORTED` | `create` | `create:splashing` | `create:splashing` | `true` | `false` | `dynamic_special_crafting` | 37 | `create:splashing/crushed_raw_copper`, `create:splashing/crushed_raw_gold` |
| `UNSUPPORTED` | `mekanism` | `mekanism:metallurgic_infusing` | `mekanism:metallurgic_infusing` | `true` | `false` | `dynamic_special_crafting` | 30 | `mekanism:control_circuit/basic`, `mekanism:control_circuit/infused_advanced` |
| `UNSUPPORTED` | `apotheosis` | `apotheosis:salvaging` | `apotheosis:salvaging` | `false` | `false` | `dynamic_or_non_item_output` | 28 | `apotheosis:salvaging/affix_item/common`, `apotheosis:salvaging/affix_item/epic` |
| `UNSUPPORTED` | `mekanism` | `mekanism:purifying` | `mekanism:purifying` | `true` | `false` | `dynamic_special_crafting` | 28 | `mekanism:processing/copper/clump/from_ore`, `mekanism:processing/copper/clump/from_raw_block` |
| `UNSUPPORTED` | `apotheosis` | `apothic_spawners:spawner_modifier` | `apothic_spawners:spawner_modifier` | `false` | `false` | `dynamic_or_non_item_output` | 26 | `apotheosis:spawner_modifiers/_inverse/burning`, `apotheosis:spawner_modifiers/_inverse/echoing` |
| `UNSUPPORTED` | `mekanism` | `mekanism:oxidizing` | `mekanism:oxidizing` | `true` | `false` | `dynamic_special_crafting` | 25 | `mekanism:oxidizing/bio/from_bio_fuel`, `mekanism:oxidizing/bio/from_bio_fuel_block` |
| `UNSUPPORTED` | `mekanism` | `mekanism:chemical_conversion` | `mekanism:chemical_conversion` | `true` | `false` | `dynamic_special_crafting` | 24 | `mekanism:chemical_conversion/bio/from_bio_fuel`, `mekanism:chemical_conversion/bio/from_bio_fuel_block` |
| `UNSUPPORTED` | `mekanism` | `mekanism:dissolution` | `mekanism:dissolution` | `true` | `false` | `dynamic_special_crafting` | 23 | `mekanism:processing/copper/slurry/dirty/from_ore`, `mekanism:processing/copper/slurry/dirty/from_raw_block` |
| `UNSUPPORTED` | `create` | `create:haunting` | `create:haunting` | `true` | `false` | `dynamic_special_crafting` | 21 | `create:haunting/blackstone`, `create:haunting/compat/farmersdelight/rotten_tomato` |
| `UNSUPPORTED` | `mekanism` | `mekanism:nucleosynthesizing` | `mekanism:nucleosynthesizing` | `true` | `false` | `dynamic_special_crafting` | 21 | `mekanism:nucleosynthesizing/chorus_flower`, `mekanism:nucleosynthesizing/crossbow` |
| `UNSUPPORTED` | `apothic_enchanting` | `apothic_enchanting:infusion` | `apothic_enchanting:infusion` | `false` | `false` | `machine_specific:apothic_enchanting:infusion` | 18 | `apothic_enchanting:infusion/budding_amethyst`, `apothic_enchanting:infusion/carrot` |
| `UNSUPPORTED` | `minecraft` | `minecraft:smithing` | `minecraft:smithing_trim` | `false` | `false` | `dynamic_armor_trim_output` | 18 | `minecraft:bolt_armor_trim_smithing_template_smithing_trim`, `minecraft:coast_armor_trim_smithing_template_smithing_trim` |
| `UNSUPPORTED` | `mekanism` | `mekanism:rotary` | `mekanism:rotary` | `true` | `false` | `dynamic_special_crafting` | 17 | `mekanism:rotary/brine`, `mekanism:rotary/chlorine` |
| `UNSUPPORTED` | `mekanism` | `mekanism:pigment_mixing` | `mekanism:pigment_mixing` | `true` | `false` | `dynamic_special_crafting` | 16 | `mekanism:pigment_mixing/aqua_yellow_to_lime`, `mekanism:pigment_mixing/black_red_to_dark_red` |
| `UNSUPPORTED` | `mekanism` | `mekanism:reaction` | `mekanism:reaction` | `true` | `false` | `dynamic_special_crafting` | 14 | `mekanism:processing/lategame/plutonium_pellet/from_reaction`, `mekanism:processing/lategame/polonium_pellet/from_reaction` |
| `UNSUPPORTED` | `create` | `create:filling` | `create:filling` | `true` | `false` | `dynamic_special_crafting` | 11 | `create:filling/blaze_cake`, `create:filling/builders_tea` |
| `UNSUPPORTED` | `create` | `create:mixing` | `create:mixing` | `true` | `false` | `dynamic_special_crafting` | 11 | `create:mixing/andesite_alloy`, `create:mixing/andesite_alloy_from_zinc` |
| `UNSUPPORTED` | `mekanism` | `mekanism:crystallizing` | `mekanism:crystallizing` | `true` | `false` | `dynamic_special_crafting` | 10 | `mekanism:crystallizing/lithium`, `mekanism:crystallizing/salt` |
| `UNSUPPORTED` | `create` | `create:item_application` | `create:item_application` | `true` | `false` | `dynamic_special_crafting` | 8 | `create:item_application/andesite_casing_from_log`, `create:item_application/andesite_casing_from_wood` |
| `UNSUPPORTED` | `create` | `create:pressing` | `create:pressing` | `true` | `false` | `dynamic_special_crafting` | 8 | `create:pressing/brass_ingot`, `create:pressing/cardboard` |
| `UNSUPPORTED` | `farmersdelight` | `create:milling` | `create:milling` | `true` | `false` | `dynamic_special_crafting` | 8 | `farmersdelight:integration/create/milling/rice_panicle`, `farmersdelight:integration/create/milling/wild_beetroots` |
| `UNSUPPORTED` | `create` | `create:compacting` | `create:compacting` | `true` | `false` | `dynamic_special_crafting` | 7 | `create:compacting/andesite_from_flint`, `create:compacting/blaze_cake` |
| `UNSUPPORTED` | `mekanism` | `mekanism:washing` | `mekanism:washing` | `true` | `false` | `dynamic_special_crafting` | 7 | `mekanism:processing/copper/slurry/clean`, `mekanism:processing/gold/slurry/clean` |
| `UNSUPPORTED` | `apotheosis` | `apotheosis:gem_cutting` | `apotheosis:purity_upgrade` | `false` | `false` | `dynamic_or_non_item_output` | 5 | `apotheosis:gem_cutting/chipped`, `apotheosis:gem_cutting/cracked` |
| `UNSUPPORTED` | `apotheosis` | `apotheosis:reforging` | `apotheosis:reforging` | `false` | `false` | `dynamic_or_non_item_output` | 5 | `apotheosis:reforging/common`, `apotheosis:reforging/epic` |
| `UNSUPPORTED` | `create` | `create:mechanical_crafting` | `create:mechanical_crafting` | `true` | `false` | `dynamic_special_crafting` | 4 | `create:mechanical_crafting/crushing_wheel`, `create:mechanical_crafting/extendo_grip` |
| `UNSUPPORTED` | `mekanism` | `mekanism:chemical_infusing` | `mekanism:chemical_infusing` | `true` | `false` | `dynamic_special_crafting` | 4 | `mekanism:chemical_infusing/hydrogen_chloride`, `mekanism:chemical_infusing/sulfur_trioxide` |
| `UNSUPPORTED` | `create` | `create:emptying` | `create:emptying` | `true` | `false` | `dynamic_special_crafting` | 3 | `create:emptying/builders_tea`, `create:emptying/compat/farmersdelight/milk_bottle` |
| `UNSUPPORTED` | `create` | `create:sequenced_assembly` | `create:sequenced_assembly` | `true` | `false` | `dynamic_special_crafting` | 3 | `create:sequenced_assembly/precision_mechanism`, `create:sequenced_assembly/sturdy_sheet` |
| `UNSUPPORTED` | `farmersdelight` | `create:mixing` | `create:mixing` | `true` | `false` | `dynamic_special_crafting` | 3 | `farmersdelight:integration/create/mixing/cabbage_slice_from_mixing`, `farmersdelight:integration/create/mixing/pie_crust_from_mixing` |
| `UNSUPPORTED` | `apotheosis` | `apothic_enchanting:infusion` | `apothic_enchanting:infusion` | `false` | `false` | `machine_specific:apothic_enchanting:infusion` | 2 | `apotheosis:god_fused_pearl`, `apotheosis:infused_spawner_rune` |
| `UNSUPPORTED` | `mekanism` | `mekanism:centrifuging` | `mekanism:centrifuging` | `true` | `false` | `dynamic_special_crafting` | 2 | `mekanism:processing/lategame/plutonium`, `mekanism:processing/uranium/fissile_fuel` |
| `UNSUPPORTED` | `mekanism` | `mekanism:compressing` | `mekanism:compressing` | `true` | `false` | `dynamic_special_crafting` | 2 | `mekanism:processing/refined_glowstone/ingot/from_dust`, `mekanism:processing/refined_obsidian/ingot/from_dust` |
| `UNSUPPORTED` | `mekanism` | `mekanism:energy_conversion` | `mekanism:energy_conversion` | `true` | `false` | `dynamic_special_crafting` | 2 | `mekanism:energy_conversion/redstone`, `mekanism:energy_conversion/redstone_block` |
| `UNSUPPORTED` | `mekanism` | `mekanism:evaporating` | `mekanism:evaporating` | `true` | `false` | `dynamic_special_crafting` | 2 | `mekanism:evaporating/brine`, `mekanism:evaporating/lithium` |
| `UNSUPPORTED` | `mekanism` | `mekanism:separating` | `mekanism:separating` | `true` | `false` | `dynamic_special_crafting` | 2 | `mekanism:separator/brine`, `mekanism:separator/water` |
| `UNSUPPORTED` | `apotheosis` | `apothic_enchanting:infusion` | `apotheosis:potion_charm_infusion` | `false` | `false` | `machine_specific:apothic_enchanting:infusion` | 1 | `apotheosis:infusion/potion_charm` |
| `UNSUPPORTED` | `apotheosis` | `apothic_enchanting:infusion` | `apothic_enchanting:keep_nbt_infusion` | `false` | `false` | `machine_specific:apothic_enchanting:infusion` | 1 | `apotheosis:infusion/ender_gem_case` |
| `UNSUPPORTED` | `apotheosis` | `minecraft:smithing` | `apotheosis:add_sockets` | `true` | `false` | `dynamic_special_crafting` | 1 | `apotheosis:sigil_add_sockets` |
| `UNSUPPORTED` | `apotheosis` | `minecraft:smithing` | `apotheosis:malice` | `true` | `false` | `dynamic_special_crafting` | 1 | `apotheosis:malice` |
| `UNSUPPORTED` | `apotheosis` | `minecraft:smithing` | `apotheosis:socketing` | `true` | `false` | `dynamic_special_crafting` | 1 | `apotheosis:socketing` |
| `UNSUPPORTED` | `apotheosis` | `minecraft:smithing` | `apotheosis:supremacy` | `true` | `false` | `dynamic_special_crafting` | 1 | `apotheosis:supremacy` |
| `UNSUPPORTED` | `apotheosis` | `minecraft:smithing` | `apotheosis:unnaming` | `true` | `false` | `dynamic_special_crafting` | 1 | `apotheosis:unnaming` |
| `UNSUPPORTED` | `apotheosis` | `minecraft:smithing` | `apotheosis:withdrawal` | `true` | `false` | `dynamic_special_crafting` | 1 | `apotheosis:widthdrawal` |
| `UNSUPPORTED` | `apothic_enchanting` | `apothic_enchanting:infusion` | `apothic_enchanting:keep_nbt_infusion` | `false` | `false` | `machine_specific:apothic_enchanting:infusion` | 1 | `apothic_enchanting:infusion/ender_library` |
| `UNSUPPORTED` | `create` | `create:sandpaper_polishing` | `create:sandpaper_polishing` | `true` | `false` | `dynamic_special_crafting` | 1 | `create:sandpaper_polishing/rose_quartz` |
| `UNSUPPORTED` | `create` | `minecraft:crafting` | `create:item_copying` | `true` | `true` | `dynamic_special_crafting` | 1 | `create:crafting/curiosities/item_copying` |
| `UNSUPPORTED` | `create` | `minecraft:crafting` | `create:toolbox_dyeing` | `true` | `true` | `dynamic_special_crafting` | 1 | `create:crafting/curiosities/toolbox_dyeing` |
| `UNSUPPORTED` | `farmersdelight` | `create:filling` | `create:filling` | `true` | `false` | `dynamic_special_crafting` | 1 | `farmersdelight:integration/create/filling/chocolate_pie` |
| `UNSUPPORTED` | `farmersdelight` | `minecraft:crafting` | `farmersdelight:dough` | `true` | `true` | `dynamic_special_crafting` | 1 | `farmersdelight:wheat_dough_from_water` |
| `UNSUPPORTED` | `farmersdelight` | `minecraft:crafting` | `farmersdelight:food_serving` | `true` | `true` | `dynamic_special_crafting` | 1 | `farmersdelight:food_serving` |
| `UNSUPPORTED` | `mekanism` | `mekanism:activating` | `mekanism:activating` | `true` | `false` | `dynamic_special_crafting` | 1 | `mekanism:processing/lategame/polonium` |
| `UNSUPPORTED` | `mekanism` | `minecraft:crafting` | `mekanism:bin_extract` | `true` | `true` | `dynamic_special_crafting` | 1 | `mekanism:bin_extract` |
| `UNSUPPORTED` | `mekanism` | `minecraft:crafting` | `mekanism:bin_insert` | `true` | `true` | `dynamic_special_crafting` | 1 | `mekanism:bin_insert` |
| `UNSUPPORTED` | `mekanism` | `minecraft:crafting` | `mekanism:clear_configuration` | `true` | `true` | `dynamic_special_crafting` | 1 | `mekanism:clear_configuration` |
| `UNSUPPORTED` | `minecraft` | `minecraft:crafting` | `minecraft:crafting_decorated_pot` | `true` | `true` | `dynamic_special_crafting` | 1 | `minecraft:decorated_pot` |
| `UNSUPPORTED` | `minecraft` | `minecraft:crafting` | `minecraft:crafting_special_armordye` | `true` | `true` | `dynamic_special_crafting` | 1 | `minecraft:armor_dye` |
| `UNSUPPORTED` | `minecraft` | `minecraft:crafting` | `minecraft:crafting_special_bannerduplicate` | `true` | `true` | `dynamic_special_crafting` | 1 | `minecraft:banner_duplicate` |
| `UNSUPPORTED` | `minecraft` | `minecraft:crafting` | `minecraft:crafting_special_bookcloning` | `true` | `true` | `dynamic_special_crafting` | 1 | `minecraft:book_cloning` |
| `UNSUPPORTED` | `minecraft` | `minecraft:crafting` | `minecraft:crafting_special_firework_rocket` | `true` | `true` | `dynamic_special_crafting` | 1 | `minecraft:firework_rocket` |
| `UNSUPPORTED` | `minecraft` | `minecraft:crafting` | `minecraft:crafting_special_firework_star` | `true` | `true` | `dynamic_special_crafting` | 1 | `minecraft:firework_star` |
| `UNSUPPORTED` | `minecraft` | `minecraft:crafting` | `minecraft:crafting_special_firework_star_fade` | `true` | `true` | `dynamic_special_crafting` | 1 | `minecraft:firework_star_fade` |
| `UNSUPPORTED` | `minecraft` | `minecraft:crafting` | `minecraft:crafting_special_mapcloning` | `true` | `true` | `dynamic_special_crafting` | 1 | `minecraft:map_cloning` |
| `UNSUPPORTED` | `minecraft` | `minecraft:crafting` | `minecraft:crafting_special_mapextending` | `true` | `false` | `dynamic_special_crafting` | 1 | `minecraft:map_extending` |
| `UNSUPPORTED` | `minecraft` | `minecraft:crafting` | `minecraft:crafting_special_repairitem` | `true` | `true` | `dynamic_special_crafting` | 1 | `minecraft:repair_item` |
| `UNSUPPORTED` | `minecraft` | `minecraft:crafting` | `minecraft:crafting_special_shielddecoration` | `true` | `true` | `dynamic_special_crafting` | 1 | `minecraft:shield_decoration` |
| `UNSUPPORTED` | `minecraft` | `minecraft:crafting` | `minecraft:crafting_special_shulkerboxcoloring` | `true` | `true` | `dynamic_special_crafting` | 1 | `minecraft:shulker_box_coloring` |
| `UNSUPPORTED` | `minecraft` | `minecraft:crafting` | `minecraft:crafting_special_suspiciousstew` | `true` | `true` | `dynamic_special_crafting` | 1 | `minecraft:suspicious_stew` |
| `UNSUPPORTED` | `minecraft` | `minecraft:crafting` | `minecraft:crafting_special_tippedarrow` | `true` | `true` | `dynamic_special_crafting` | 1 | `minecraft:tipped_arrow` |

</details>

*(All `37` `SUPPORTED` buckets sum to `2,867` recipes across `minecraft:crafting` (`2,036`), `minecraft:stonecutting` (`577`), `minecraft:smelting` (`119`), `minecraft:blasting` (`54`), `minecraft:smithing` (`43`, incl. `27` `apotheosis:sized_upgrade_recipe`), `minecraft:smoking` (`20`), and `minecraft:campfire_cooking` (`18`).)*

---

## 5. Generic Integrations vs. Dedicated Mod Adapters (Post-J3.1 Roadmap Input)

### 5.1 Candidate Generic Integrations (Serializer-Safe, Zero Mod-Specific Dependencies)
1. **Non-vanilla `RecipeType` `isSpecial()` Guard Adjustment** (`RuntimeRegistryAndRecipeCapture.java:535`):
   - Only treat `recipe instanceof CustomRecipe` or vanilla `minecraft:*` `isSpecial()` (`27` recipes total) as automatically dynamic/unextractable.
   - For non-vanilla `RecipeType`s (`!isVanillaType && !(recipe instanceof CustomRecipe)`), invoke `recipe.getResultItem(registries)` and `recipe.getIngredients()` normally while preserving the non-vanilla `PARTIAL` / `unsupported_mechanics` discipline (`machine_specific:<type>`, `fluid_mechanics`, `gas_or_chemical_mechanics`, `kinetic_energy`, `energy_required`, `chance_based_output`, `tool_action_required`, `heat_required`, `multiblock`).
   - **Verified Yield in Current 22-Mod Pack**: Promotes up to **`603`** modded machine recipes that already expose standard `getIngredients()` + non-empty `getResultItem()` directly into `PARTIAL` (increasing extractable `SUPPORTED + PARTIAL` recipe coverage from `58.58%` to **`70.77%`**, matching `3,501 / 4,947`), and surfaces output item metadata + explicit non-item input boundaries for up to `877` additional `custom_machine_inputs_unextractable` modded recipes (`4,401` item-output recipes total minus `2,898` already extracted minus `23` already counted in `apothic_enchanting`).
2. **Telemetry Key Unification (`OBS-J3-002`)**:
   - Align `machine_specific:<type>` (`RuntimeRegistryAndRecipeCapture`) and `machine_specific_mechanics:<type>` (`LocalModpackKnowledgeService`) under a single prefix to avoid duplicate category counters in `KnowledgeMetrics.unsupportedCategoryCounts`.

### 5.2 Dedicated Mod Adapters Required (Not Generic `getIngredients()`/`getResultItem()`)
1. **Mekanism (`1,265` `UNSUPPORTED` across `18` machine `RecipeType`s)**:
   - Requires Mekanism recipe interfaces / codecs for `ChemicalStack`, `FluidStack`, `Slurry`, `Pigment`, `Infusion`, and multi-output reactions (`mekanism:dissolution`, `mekanism:reaction`, `mekanism:chemical_infusing`, `mekanism:rotary`, `mekanism:crystallizing`, `mekanism:separating`, `mekanism:metallurgic_infusing`), plus explicit `energy_required` reporting.
2. **Create (`540` `UNSUPPORTED` across `13` machine `RecipeType`s)**:
   - Requires `ProcessingRecipe` / `SequencedAssemblyRecipe` / `MechanicalCraftingRecipe` adapters for `SizedFluidIngredient`, `ProcessingOutput` chance weights (`175` recipes already detected via `getRollableResults`), multi-step sequenced loops (`create:sequenced_assembly`), `kinetic_energy`, and `heat_required`.
3. **Farmer's Delight (`105` `farmersdelight:cutting` + `12` Create compat)**:
   - `farmersdelight:cutting` exposes item input via `getIngredients()` (generic-extractable as `PARTIAL`), while exact tool matching (`getTool()` e.g. knives/axes) and secondary rollable drops (`chance_based_output`) need a `CuttingBoardRecipe` adapter for complete fidelity.
4. **Apotheosis / Apothic Enchanting / Apothic Spawners (`93` `UNSUPPORTED`)**:
   - `apothic_enchanting:infusion` (`23`) requires reading enchanting altar requirements (Eterna / Quarcana / Rectification) and custom input fields beyond `getIngredients()`.
   - `apotheosis:salvaging` (`28`), `apothic_spawners:spawner_modifier` (`26`), `gem_cutting` (`5`), `reforging` (`5`), and dynamic smithing affixes (`6`) transform item rarity/NBT dynamically rather than producing static item recipes.
