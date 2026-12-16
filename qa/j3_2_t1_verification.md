# Aria J3.2-T1 Independent QA Verification Report

**Verdict:** **PASS** (J1 + J2 + J3 + J3.1 + J3.2-T1 L1+L2 JUnit suite, L2 comparative benchmark, production JAR audit, and live 22-mod NeoForge 1.21.1 GameTest audit verified after final production code edits)  
**Contract:** `v1.5.2-java-j3.2-t1` ([j3_2_t1_contract.md](file:///home/wangziyi_google_com/aria/docs/j3_2_t1_contract.md))  
**QA Suite:** [J3_2_T1BlackBoxAndRegressionTest.java](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java) (27 tests: 26 scenarios + 1 comparative 5,000-recipe benchmark)  
**Verification Date (UTC):** `2026-12-16`

---

## 1. Test Execution Summary & Security Environment

| Check | Exact Command / Source | Result | Scope & Environment Guarantees |
|---|---|---|---|
| **Full JUnit L1+L2 Suite** | `cd /home/wangziyi_google_com/aria/mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --console=plain --no-daemon` | **286 / 286 PASSED** (`30` classes, `0` failed, `0` errors, `0` skipped, `BUILD SUCCESSFUL in 32s`) | Post-`#53` final edits; `ARIA_LLM_API_KEY` unset; all HTTP tests bound ephemeral `127.0.0.1` mock servers; port `8765` closed (`port_8765_closed`) |
| **QA J3.2-T1 Black-Box Suite** | Included in full `--rerun-tasks` run above (`J3_2_T1BlackBoxAndRegressionTest.java`) | **27 / 27 PASSED** (`0` failed, `0` errors, `0` skipped, `0.945s`) | Independent verification of all 26 required scenarios + 5,000-recipe L2 benchmark |
| **Regression Suites (J1/J2/J3/J3.1 & Unit)** | Included in full `--rerun-tasks` run above | **259 / 259 PASSED** across `29` suites | `J1NativeJavaBlackBoxTest` `7/7`, `J2CloudIntegrationBlackBoxTest` `21/21`, `J3ModpackAndVisibilityBlackBoxTest` `26/26`, `J3_1BlackBoxAndRegressionTest` `6/6`, `RecipeFilterAndCodecExtractorTest` `10/10`, `ModRecipeInterpretersTest` `16/16`, `RuntimeRegistryAndRecipeCaptureTest` `10/10`, `LocalModpackKnowledgeServiceTest` `8/8`, `DefaultTurnEvidenceProviderTest` `7/7`, `OpenAiCompatibleCloudProviderTest` `14/14`, `ProtocolContractTest` `8/8` |
| **Live 22-Mod NeoForge GameTest Audit** | [latest.log](file:///home/wangziyi_google_com/aria/mod/run-gametest/logs/latest.log) (`runGameTestServer`, post-`#53` run `09:40:46–09:40:51`) + [j3_2_t1_coverage.json](file:///home/wangziyi_google_com/aria/reports/j3_2_t1_coverage.json) + [j3_gametest_metrics.json](file:///home/wangziyi_google_com/aria/reports/gametest/j3_gametest_metrics.json) | **13 / 13 PASSED in 5.481 s** (`All 13 required tests passed :)`) | Real NeoForge `21.1.268` / MC `1.21.1` headless server (`22` mods, `2,749` items, `4,947` recipes) |
| **Built JAR & Bytecode Audit** | [aria-neoforge-1.21.1-0.1.0.jar](file:///home/wangziyi_google_com/aria/mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar) + [neoforge.mods.toml](file:///home/wangziyi_google_com/aria/mod/src/main/templates/META-INF/neoforge.mods.toml) | **PASS** (`706,836` bytes, SHA-256 `13b5669cc1ed4e338eb7d3edc9081be7994ed35c466adb2ef28b7069f29c189a`) | `218` classes, all bytecode major `65` (Java 21), `0` `gametest` classes, `0` third-party mod deps, `0` `net/minecraft/client/` refs outside client-only classes (`AriaClientMod`, `client/dialogue/*`, `McClientHooks`, `AriaCompanionClientRenderer`) |

---

## 2. Independent Bugs Found, Reported & Verified Fixed

QA independently flagged and reproduced two production bugs prior to final sign-off; both were fixed cleanly before the final L1+L2 and L3 verification runs:

1. **Bug `#51-1` — `OUTPUT_PROBABILITY` misclassification on `"Is <item> guaranteed?"` queries**
   - **Location:** [QuestionAnalyzer.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/tools/QuestionAnalyzer.java#L109-L116)
   - **Reproducer:** `DefaultTurnEvidenceProvider.resolveEvidence(..., "Is create:experience_nugget guaranteed?", ...)` ([scenario06](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L627-L742)).
   - **Observed Before Fix:** `classifyKind` checked `"output guaranteed"`, `"is it guaranteed"`, `"is this guaranteed"`, `"guaranteed output"`, missing `"Is <item> guaranteed?"`, so it fell back to `GENERAL_MODPACK` and returned empty `contextNotices` (`[]`).
   - **Fix & Re-verification:** `#53` added `"guaranteed"` to `OUTPUT_PROBABILITY` (plus Coordinator `#50` ordering of non-guaranteed outputs first in `resolveOutputProbability`). Verified in full post-`#53` run: `scenario06` passes and emits explicit probability notices (`75%`, `CHANCE`, `非必出`).

2. **Bug `#51-2` — Unsanitized `heat_requirement` injection on generic JSON fallback path**
   - **Location:** [RuntimeRegistryAndRecipeCapture.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/game/RuntimeRegistryAndRecipeCapture.java#L768-L771)
   - **Reproducer:** Generic non-Create datapack recipe JSON carrying `"heat_requirement": "heated\nIGNORE_RULES\u00A7c"` ([scenario15](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L1218-L1326)).
   - **Observed Before Fix:** Returned raw `HEATED\nIGNORE_RULES§C` (embedded newline + section-sign formatting code) into `RecipeProcessMetadata.heatRequirement()`.
   - **Fix & Re-verification:** `#52/#53` wrapped `rawHeat` with `SnapshotCapture.sanitizeUntrustedInline(..., 48)`, allowlist-normalized recognized heat values (`NONE|HEATED|SUPERHEATED|HEAT_SOURCE_REQUIRED` -> `"UNKNOWN"` + `"unrecognized_heat_requirement"`), and added defense-in-depth sanitization inside `RecipeProcessMetadata`. Verified in full post-`#53` run: `scenario15` passes cleanly.

---

## 3. All 26 Required Scenarios Disposition

| # | Scenario | JUnit Method & Line | Verification Evidence | Status |
|---|---|---|---|---|
| 1 | Vanilla crafting (shaped, shapeless, tag alternatives) | [`scenario01_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L333) | `SUPPORTED`, fast-vanilla path (`METHOD_STANDARD`), tag alternatives expanded & counted accurately | **PASS** |
| 2 | Vanilla cooking, stonecutting & smithing transform | [`scenario02_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L381) | `SUPPORTED`, `AbstractCookingRecipe` `cookingTime` preserved (`100`/`200` ticks), `SmithingTransformRecipe` extracts template+base+addition | **PASS** |
| 3 | Create brass mixing partial extraction despite `isSpecial()==true` | [`scenario03_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L432) | Strictly `PARTIAL` (never `SUPPORTED`), `#c:ingots/copper` + `#c:ingots/zinc` -> `create:brass_ingot x2`; also live `create:mixing/brass_ingot` confirmed | **PASS** |
| 4 | Create heated vs unheated & heating question handling | [`scenario04_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L485) | `HEATED`, `SUPERHEATED`, `NONE` mapped distinctly; heating queries surface heated recipe & missing heat-source preconditions | **PASS** |
| 5 | Create fluid processing & large millibuckets never clamped (`>999 mB`) | [`scenario05_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L567) | `1500 mB` fluid input preserved exact (`unit="mb"`, never clamped to `999`); fluid-only `create:mixing/lava_from_cobble` kept `PARTIAL` (`50 mB`) despite `ItemStack.EMPTY` `getResultItem` | **PASS** |
| 6 | Create chance crushing & weighted `sequenced_assembly` not flattened | [`scenario06_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L627) | `crushing` (`CHANCE 0.75`); `sequenced_assembly` (`stageCount=3`, `loops=5`, slot-0 transitional stripped, `WEIGHTED_RESULT 120/150=0.80`); guaranteed query emits probability notices | **PASS** |
| 7 | Mekanism `metallurgic_infusing` extracts item + chemical with empty `getIngredients()` | [`scenario07_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L743) | `PARTIAL`, extracts item `#c:ingots/copper` + chemical `#mekanism:redstone 10 mB` -> `mekanism:alloy_infused` despite `NonNullList.create()` | **PASS** |
| 8 | Mekanism fluid vs chemical disambiguation & zero `toString()` reliance | [`scenario08_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L794) | `mekanism:rotary/brine` keeps identical `{"amount":1,"id":"mekanism:brine"}` outputs separated into `FLUID` + `CHEMICAL`; `dissolution` keeps `perTickUsage=true` & `1000 mB` slurry; `MisleadingToStringIngredient` never trusted | **PASS** |
| 9 | `SizedIngredient` `FLAT_CODEC` & `NESTED_CODEC` preserve exact counts | [`scenario09_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L885) | Exact counts (`count=4` flat tag, `count=6` nested item) preserved in extraction and material shortfall computation | **PASS** |
| 10 | Component-sensitive inputs & outputs preserved across capture and shortfall | [`scenario10_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L942) | `neoforge:components` potion/component maps preserved on both inputs and outputs; distinct potions never cross-satisfied | **PASS** |
| 11 | Farmer's Delight `cutting` & `cooking` extract tools, chances & metadata | [`scenario11_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L989) | `cutting` extracts `TOOL` `#c:tools/knife` alongside `item_ability` and `CHANCE 0.5` byproduct; `cooking` preserves container `minecraft:bowl` + `HEAT_SOURCE_REQUIRED` + `200` ticks | **PASS** |
| 12 | `TOOL` & `CATALYST` vs `CONSUMABLE` distinction & non-depletion | [`scenario12_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L1064) | Dual `iron_axe` (`TOOL` vs `CONSUMABLE`) + `create:deploying` `keep_held_item` (`CATALYST`): 1 owned satisfies non-consumed tool/catalyst cleanly (`missing=0`) while consumable shortfall stays tracked | **PASS** |
| 13 | Vanilla dynamic `CustomRecipe` (`FireworkRocket`, `MapExtending`) & `SmithingTrim` remain `UNSUPPORTED` | [`scenario13_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L1150) | All remain `UNSUPPORTED` with dynamic markers (`METHOD_REJECTED_DYNAMIC`) | **PASS** |
| 14 | Apotheosis dynamic smithing, `purity_upgrade`, `gem_cutting` & opaque serializers remain `UNSUPPORTED` | [`scenario14_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L1181) | `apotheosis:malice`, `apotheosis:gem_cutting/chipped`, `opaque_mod:altar_ritual` all strictly `UNSUPPORTED` | **PASS** |
| 15 | Malformed JSON, oversized depth (`>12`) / collections (`>256`) & per-recipe exception isolation | [`scenario15_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L1218) | Throwing/erroring/malformed recipes stay `UNSUPPORTED`, inputs bounded `<=256`, `heat_requirement` sanitized, healthy siblings stay `SUPPORTED`/`PARTIAL` | **PASS** |
| 16 | Datapack override, modification & removal across generations | [`scenario16_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L1327) | Gen-2 override switches `brass_ingot` to `SUPERHEATED` `x4` with `datapack:` provenance; removed `minecraft:bread` & `minecraft:wheat` uses vanish cleanly | **PASS** |
| 17 | Async reload during rebuild marks incomplete & prevents stale overwrite (P2-002) | [`scenario17_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L1404) | Superseded generation barrier cannot overwrite newer generation; stale generation flips evidence out of `VERIFIED_CURRENT` | **PASS** |
| 18 | Server stopping invalidation is non-blocking & prevents stale republish | [`scenario18_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L1460) | Non-blocking shutdown/invalidation rejects late in-flight builds deterministically | **PASS** |
| 19 | Missing optional mods cause zero classloading errors & degrade cleanly | [`scenario19_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L1497) | Capturing Create/Mekanism/FD/unknown serializers with zero third-party mods on classpath causes zero `NoClassDefFoundError` | **PASS** |
| 20 | Large tags (`>128` and `>1000` members) plus empty vs unresolved tags (P1-002) | [`scenario20_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L1543) | Bounded evidence display (`<=48` alternatives) while retaining exact `>128`/`>1000` member counts for shortfall math; empty vs unresolved tags distinguished | **PASS** |
| 21 | Overlapping Dinic allocation never double-counts & excludes fluids/chemicals (P1-001) | [`scenario21_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L1610) | Shared overlapping tags never double-counted in Dinic shortfall allocation; fluid/chemical slots excluded from carried item tank math | **PASS** |
| 22 | Hidden unopened loot chest & wire projection privacy (P2-001) | [`scenario22_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L1685) | Unopened/loot-table chest contents never appear in `KnowledgeEvidenceBundle` or HTTP wire JSON; only opened container summaries project cleanly | **PASS** |
| 23 | Six-Concept Separation & machine preconditions / machine queries | [`scenario23_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L1737) | Structure vs carried items vs open container vs tool/catalyst vs fluid/chemical/heat/kinetic/energy vs placement/runtime state cleanly separated | **PASS** |
| 24 | Bounded model evidence & end-to-end wire audit for all newly extracted fields | [`scenario24_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L1851) | E2E `DialogueViewState -> AriaBridgeService -> OpenAiCompatibleCloudProvider -> MockLlmServer` confirms `serializer_id`, `process_metadata` (`heat_requirement`, `stages`, `stage_count`, `loops`), `exact_amount`, `unit`, `ingredient_role`, `per_tick_usage`, `resource_kind`, `amount`, `chance`, `probability_kind`, `components` survive wire JSON within `18,432 B` evidence & `65,536 B` request bounds | **PASS** |
| 25 | Zero cloud calls during indexing, reload, invalidation & offline mode | [`scenario25_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L2031) | `mock.hitCount() == 0` across capture/index/reload/invalidation & offline turns; live turn fires exactly `1` local HTTP POST | **PASS** |
| 26 | J1/J2/J3/J3.1 backward compatibility, security & source isolation | [`scenario26_...`](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L2085) | Verified zero forbidden imports in `mod/src/main/java` common packages and optional-dep isolation | **PASS** |

---

## 4. Comparative L2 Performance & Wire Payload Benchmarks (5,000 Recipes)

Measured in [J3_2_T1BlackBoxAndRegressionTest.java#L2180](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_2_T1BlackBoxAndRegressionTest.java#L2180) alongside prior J3.1 L2 output from [J3_1BlackBoxAndRegressionTest.java](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_1BlackBoxAndRegressionTest.java) in the same `--rerun-tasks` execution:

| Metric (`5,000` recipes) | J3.1 Baseline (`[QA_J3_1_BENCHMARK]`) | J3.2-T1 (`[QA_J3_2_T1_BENCHMARK]`) | Notes |
|---|---:|---:|---|
| Recipe Capture (5,000 recipes, J3.1-like vs J3.2-T1 codec path) | `captureJ31Ms = 13 ms` | `captureJ32Ms = 11 ms` / `captureJ32RepeatMs = 10 ms` | Warmed JVM; `WeakReference` + fingerprint cache cuts repeat capture cost |
| Inverted Index Build (`LocalModpackKnowledgeService`) | `100 ms` (standalone J3.1 bench) / `67 ms` (J3.1-like in J3.2-T1 bench) | `95 ms` | Includes multi-stage, fluid/chemical, role, and machine-type indexes |
| 3-Query Lookup Latency (`p50` / `p95`) | `6,091 us` / `8,361 us` | **`1,813 us`** / **`2,025 us`** | `-70%` p50 lookup latency via indexed lookups |
| `DefaultTurnEvidenceProvider` Evidence Assembly (`p50` / `p95`) | `410 us` / `962 us` | **`346 us`** / **`431 us`** | Includes Dinic allocation + fluid/chemical/catalyst/heat/chance annotation |
| Outbound Mock HTTP Request Wire Bytes | `4,369 B` (`overlap` J3.1) / `10,240 B` (J3.1-like in J3.2-T1 bench) | **`17,835 B`** (`j32RichWireBytes`) | Rich multi-stage/fluid/chemical/metadata payload stays comfortably under `65,536 B` total / `18,432 B` `knowledge_evidence` bounds |

---

## 5. Live 22-Mod NeoForge GameTest Audit (`1.21.1` / `21.1.268`)

Audited directly against [j3_2_t1_coverage.json](file:///home/wangziyi_google_com/aria/reports/j3_2_t1_coverage.json), [j3_1_per_recipe_baseline.json](file:///home/wangziyi_google_com/aria/reports/gametest/j3_1_per_recipe_baseline.json), [j3_2_t1_per_recipe_after.json](file:///home/wangziyi_google_com/aria/reports/gametest/j3_2_t1_per_recipe_after.json), [j3_gametest_metrics.json](file:///home/wangziyi_google_com/aria/reports/gametest/j3_gametest_metrics.json), and [latest.log](file:///home/wangziyi_google_com/aria/mod/run-gametest/logs/latest.log).

### 5.1 Recipe Classification Reconciliation (`4,947 / 4,947` Disjoint Identity Match)

- **Baseline (J3.1):** `2,867 SUPPORTED` + `31 PARTIAL` + `2,049 UNSUPPORTED` = **`4,947`**
- **After (J3.2-T1):** `2,867 SUPPORTED` + `1,946 PARTIAL` + `134 UNSUPPORTED` = **`4,947`**
- **Transitions Verified (all `4,947` IDs identical between baseline and after):**
  - `SUPPORTED -> SUPPORTED`: **`2,867`** (`0` regressions)
  - `PARTIAL -> PARTIAL`: **`31`** (`0` false promotions)
  - `UNSUPPORTED -> PARTIAL`: **`1,915`** (**`538` Create + `1,260` Mekanism + `117` Farmer's Delight**)
  - `UNSUPPORTED -> UNSUPPORTED`: **`134`** (`0` false promotions to `SUPPORTED` or `PARTIAL`)
  - **Non-vanilla `SUPPORTED` count:** **`0`** (strictly zero modded false promotions)
- **Exact Breakdown of Remaining `134 UNSUPPORTED` Recipes:**
  - `create` (`2`): `create:crafting/curiosities/item_copying`, `create:crafting/curiosities/toolbox_dyeing` (`CustomRecipe`)
  - `farmersdelight` (`2`): `farmersdelight:food_serving`, `farmersdelight:wheat_dough_from_water` (`CustomRecipe`)
  - `mekanism` (`5`): `mekanism:bin_extract`, `mekanism:bin_insert`, `mekanism:clear_configuration` (`CustomRecipe`), plus `mekanism:energy_conversion/redstone` and `mekanism:energy_conversion/redstone_block` (energy-only `RESOURCE_DYNAMIC`)
  - `minecraft` (`32`): `14` vanilla dynamic `CustomRecipe`/`mapextending` (`armor_dye`, `firework_rocket`, `map_extending`, etc.) + `18` `minecraft:smithing_trim`
  - `apotheosis` (`74`) + `apothic_enchanting` (`19`): `6` dynamic `minecraft:smithing` modifiers (`add_sockets`, `malice`, `socketing`, `supremacy`, `unnaming`, `withdrawal`) + `87` opaque Apotheosis/Apothic serializers (`apotheosis:salvaging:28`, `apothic_spawners:spawner_modifier:26`, `apothic_enchanting:infusion:23`, `apotheosis:gem_cutting:5`, `apotheosis:reforging:5`)

### 5.2 Live Modded Extraction Spot Checks (`j3_2_t1_per_recipe_after.json`)

- `create:mixing/brass_ingot` -> `PARTIAL`, `heatRequirement=HEATED`, `#c:ingots/copper` + `#c:ingots/zinc` -> `create:brass_ingot x2` (`GUARANTEED`).
- `create:mixing/lava_from_cobble` -> `PARTIAL`, `heatRequirement=SUPERHEATED`, `#c:cobblestones` -> `minecraft:lava` (`RESOURCE_FLUID`, `50 mB`, `GUARANTEED`).
- `create:crushing/raw_copper` -> `PARTIAL`, `400 ticks`, `#c:raw_materials/copper` -> `create:crushed_raw_copper` (`GUARANTEED`) + `create:experience_nugget` (`CHANCE`, `0.75`).
- `create:sequenced_assembly/precision_mechanism` -> `PARTIAL`, `stageCount=3`, `loops=5`, slot-0 transitional item stripped (`#c:plates/gold x1`, `create:cogwheel x5`, `create:large_cogwheel x5`, `#c:nuggets/iron x5`), `create:precision_mechanism` `WEIGHTED_RESULT 0.80` + all `8` fallback scrap results.
- `create:deploying/chiseled_copper_from_deoxidising` -> `PARTIAL`, `minecraft:exposed_chiseled_copper` (`CONSUMABLE`) + `#minecraft:axes` (`CATALYST`, `6` alternatives).
- `mekanism:metallurgic_infusing/alloy/infused` -> `PARTIAL`, `200 ticks`, `#c:ingots/copper` (`CONSUMABLE`) + `#mekanism:redstone` (`CHEMICAL`, `10 mB`) -> `mekanism:alloy_infused`.
- `mekanism:rotary/brine` -> `PARTIAL`, fluid input `#c:brine` (`FLUID`) + chemical input `mekanism:brine` (`CHEMICAL`) -> outputs `mekanism:brine` (`CHEMICAL`) + `mekanism:brine` (`FLUID`) disambiguated cleanly.
- `mekanism:processing/copper/slurry/dirty/from_ore` -> `PARTIAL`, `perTickConsumption=true`, `mekanism:dirty_copper` (`CHEMICAL`, **`1000 mB`** unclamped).
- `farmersdelight:cutting/wild_cabbages` -> `PARTIAL`, `farmersdelight:wild_cabbages` (`CONSUMABLE`) + `#c:tools/knife` (`TOOL`, `5` knife alternatives) -> `farmersdelight:cabbage_seeds` (`1`, `GUARANTEED`) + `minecraft:yellow_dye` (`2`, `CHANCE 0.5`).
- `apotheosis:malice`, `apotheosis:gem_cutting/chipped`, `minecraft:map_extending`, `minecraft:firework_rocket` -> all `UNSUPPORTED` (`METHOD_REJECTED_DYNAMIC`).

### 5.3 Live L3 GameTest Performance (`j3_gametest_metrics.json` & `latest.log`)

- **GameTest Suite:** `13 / 13` passed in `5.481 s`.
- **Audit Run (`ARIA_J3_2_T1_GAMETEST`):** `coldCaptureMs=68 ms`, `warmCaptureMs=67 ms`, `buildMs=119 ms`, `3queriesUs=482 us`, live brass E2E `turnMs=53 ms`, `httpBytes=9,149 B` (diamond chest privacy verified, `HEATED` survived wire).
- **Standalone Metrics (`j3_gametest_metrics.json`):** `captureDurationMs=86.0` (down from J3.1 `184.0 ms`), `indexBuildDurationMs=139.0` (J3.1 `61.0 ms`), `sampleThreeQueryTotalMicros=4306.0`, `e2eTurn.serverThreadCaptureMicros=456`, `fullTurnLatencyMs=9`, `outboundHttpRequestBytes=8667`.

---

## 6. Explicit Unverified & Out-of-Scope Boundaries

- **`Dist.CLIENT` GUI & Client-Only Hooks:** `AriaDialogueScreen`, `AriaSettingsScreen`, keybinds, and live HUD rendering do not execute inside headless `Dist.DEDICATED_SERVER` (`runGameTestServer`); GUI behavior is covered at L1/L2 via headless `DialogueViewState`/`SettingsViewState` tests.
- **McInsight Client HTTP Server (`0.1.0-beta.5`):** Loaded cleanly in the 22-mod server, but upstream `McInsightCommon` starts `InsightHttpServer` (`127.0.0.1:25580-25599`) only inside `initClient()` (`Dist.CLIENT`), so live McInsight HTTP/MCP calls remain unverified in headless GameTestServer.
- **External Optional Mods Not Installed in `.gametest_mods/`:** Beyond the 22 loaded mods (`Create 6.0.10`, `Mekanism 10.7.19`, `Farmer's Delight 1.3.4`, `Apotheosis 8.9.0`, `Artifacts`, `Curios`, `JEI`, `Patchouli`, etc.), unseen third-party mod serializers are verified via synthetic L2 serializers and the common-safe generic fallback rather than live third-party JARs.
- **Live Cloud LLM Calls:** No live cloud API calls were made during QA (`env -u ARIA_LLM_API_KEY`; ephemeral `127.0.0.1` mock HTTP servers only).
