# Aria J3.2 Recipe & Modpack Compatibility — Architecture Decision (`DECISION.md`)

- **Session / Batch**: `B-Compatibility` (`J3.2` 前期调研与独立验证)
- **Coordinator**: Lead Coordinator (`coordinator`)
- **Frozen Baseline**: `wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095` (`Minecraft 1.21.1`, `NeoForge 21.1.268`, `Java 21`, `v1.5.0-java-j3`, pure-Java release)
- **Frozen Alignment Sample**:
  - **Primary**: `create:mixing/brass_ingot` (`create:mixing`, `Create 6.0.10`) — inputs: `#c:ingots/copper`, `#c:ingots/zinc`; output: `2x create:brass_ingot`; `heat_requirement: "heated"`; baseline `30363f3` status: **`UNSUPPORTED`**
  - **Secondary Comparison**: `mekanism:metallurgic_infusing/alloy/infused` (`mekanism:metallurgic_infusing`, `Mekanism 10.7.19.85`) — `item_input`: `#c:ingots/copper` x1; `chemical_input`: `#mekanism:redstone` x10 (`per_tick_usage: false`); output: `1x mekanism:alloy_infused`; baseline `30363f3` status: **`UNSUPPORTED`**

> [!IMPORTANT]
> **Coverage Accounting Rule**: Per `START.txt`, **only actual before/after test-run differences count as verified coverage gains**. In this research batch (where production Aria mod code was kept untouched), **verified PoC gain** is observed strictly on the standalone Path A test fixture (`0/4 -> 4/4` modded sample cases resolved as `PARTIAL`), while full 22-mod `4,947`-recipe `runGameTestServer` recovery (`up to +1,812` Create+Mekanism / `+1,917` w/ FD cutting) remains **`Not Live-Verified`** until J3.2 executes an actual before/after `runGameTestServer` diff.

---

## 1. Executive Summary & Preferred Choice (首选方案)

### 1.1 Preferred Architecture: **Path A — Common-Safe `RecipeManager` + `isSpecial()` Gate Fix + `Recipe.CODEC` Schema Extraction + Zero-Hard-Dep Soft Adapters**

1. **Why baseline `30363f3` failed `2,049 / 4,947` recipes (`41.4%`)**:
   - `RuntimeRegistryAndRecipeCapture.java:534` treated `recipe.isSpecial()` identically to `recipe instanceof CustomRecipe`, skipping `getResultItem()` and forcing `RecipeSupportLevel.UNSUPPORTED` (`dynamic_special_crafting: 1,944` tags).
   - Bytecode inspection confirms `Create 6.0.10` (`ProcessingRecipe`, `MechanicalCraftingRecipe`, `SequencedAssemblyRecipe` — `550` recipes), `Mekanism 10.7.19.85` (`MekanismRecipe` — `1,262` recipes), `Farmer's Delight 1.3.4` (`CuttingBoardRecipe` — `105` recipes), and `Apotheosis` special crafting recipes all override `isSpecial()` -> `true` **solely to hide from the Vanilla Recipe Book**, while remaining structurally inspectable.
   - Fixing `isSpecial()` alone is **insufficient**: `0 / 1,262` Mekanism recipes and `5 / 550` Create recipes (`3` `sequenced_assembly` + `2` fluid-only `compacting`) override `Recipe.getIngredients()`, `453 / 1,262` Mekanism and `5 / 550` Create recipes inherit `ItemStack.EMPTY` from `getResultItem()`, and `getResultItem()` drops secondary/chance outputs.
2. **How Path A solves it with minimal maintenance cost**:
   - **Step 1 (`Gate Fix`)**: Gate only genuinely dynamic recipes (`recipe instanceof CustomRecipe || recipe instanceof SmithingTrimRecipe`) before extraction, never `recipe.isSpecial()`.
   - **Step 2 (`Codec-First Common Extraction`)**: On every remaining `RecipeHolder<?>` on the server thread, invoke `Recipe.CODEC.encodeStart(RegistryOps.create(JsonOps.INSTANCE, registries), recipe)` **before** checking `getResultItem().isEmpty()`. Because Create `ProcessingRecipeParams` / `SequencedAssemblyRecipeSerializer`, Mekanism `MekanismRecipeSerializer` / `SawmillRecipeSerializer` / `RotaryRecipeSerializer`, and Farmer's Delight codecs all register bidirectional NeoForge `MapCodec`s, Aria obtains structured items, `SizedIngredient` counts, `SizedFluidIngredient` / `FluidStack` mB amounts, Mekanism unified `Chemical`s, `per_tick_usage`, `heat_requirement`, `processing_time`, `loops`/`sequence`, and `chance` outputs on **`Dist.DEDICATED_SERVER` and `Dist.CLIENT` with zero third-party compile dependencies**.
   - **Step 3 (`Soft OptionalModAdapter + Standard Fallback`)**: If `Recipe.CODEC` fails (`DataResult.error`) or is disabled, fall back via `Class.forName(..., false, loader)` reflective probes (`OptionalModAdapter`) and finally `getResultItem()` + `getIngredients()`, always emitting explicit `missingFields` and keeping all non-vanilla machine recipes `PARTIAL` (never falsely `SUPPORTED`) and all in-world unknowns (`RPM`, `SU`, `FE/t`, `SideConfig`, Blaze fuel, chunk/loot restrictions) `UNKNOWN`.
   - **Step 4 (`Optional Client-Only Viewer Supplement`, Deferred / Low Priority)**: Only if Aria later wants client-only synthetic virtual recipes (`IJeiBrewingRecipe`, `ConversionRecipe`, `BoilerRecipeViewerRecipe`) or client hide/blacklist state (`c:hidden_from_recipe_viewers`, `IEditModeConfig`), add a strictly optional `Dist.CLIENT`-only **JEI** (`19.76.1.484`) listener — never as primary recipe truth.

---

## 2. Candidate Evaluation Matrix (All Candidates Explicitly Scoped)

All candidates below are traced to primary files/bytecode in [viewers/](viewers/VIEWERS_SUMMARY.md), [machines/](machines/MACHINES_SUMMARY.md), [guides/](guides/GUIDES_SUMMARY.md), and [probe/](probe/POC_REPORT.md).

| Order | Candidate | Version / Pin | Primary URL / Path | Verified Classes / Methods | Evidence Level | Applicable Scope | Maintenance Cost | Verdict |
| :---: |---|---|---|---|---|---|---|---|
| **1** | **Common `RecipeManager` + `isSpecial()` Fix + `Recipe.CODEC` Normalizer (`Path A` Core)** | MC `1.21.1`, NeoForge `21.1.268` | [PathARecipeProbe.java](probe/poc_src/main/java/com/aria/probe/PathARecipeProbe.java) | `RecipeManager.getRecipes()`, `Recipe.CODEC.encodeStart(RegistryOps, recipe)`, `CustomRecipe`/`SmithingTrimRecipe` gate, `FileToIdConverter.json("recipe")` | **Observed** (standalone JDK 21 + real NeoForge `21.1.268` `RecipeManager`/`Recipe.CODEC` PoC PASS `3/3`); **Simulated** (offline Create/Mekanism serializers) | Common (`Dist.DEDICATED_SERVER` + Client), zero mod deps, reload-safe (`TagsUpdatedEvent`) | **Low** (~350 LOC pure Java, zero third-party compile deps) | **ADOPT FIRST (J3.2 Primary)** |
| **2** | **Zero-Hard-Dep `OptionalModAdapter` (Create `6.0.x` / Mekanism `10.7.x` Semantic Refinement)** | Create `6.0.10` / Mekanism `10.7.19` | [OptionalModAdapter.java](probe/poc_src/main/java/com/aria/probe/OptionalModAdapter.java) | `Class.forName(..., false, cl)`, `ProcessingRecipe.getRollableResults`/`getRequiredHeat`, `SequencedAssemblyRecipe` weight norm (`chance/sum`), `ItemStackChemicalToObjectRecipe`, `IRotate.SpeedLevel` | **Observed** (`javap` on `.gametest_mods/`, isolated `URLClassLoader` test PASS); **Not Live-Verified** (full FML GameTest) | Common/server semantic refinement (weight vs chance, step-0 transitional strip, codec-failure fallback, machine RPM/SU/FE hints) | **Low–Medium** (small reflective/optional tables; zero hard mod dep) | **ADOPT SECOND (Pair with #1)** |
| **3** | **JEI Optional Client Supplement** | `19.76.1.484` (`MIT`) | https://github.com/mezz/JustEnoughItems (`1.21.1`) | `@JeiPlugin`, `IModPlugin.onRuntimeAvailable`, `IRecipeManager.createRecipeLayoutDrawable` -> `IRecipeSlotsView`, `IIngredientHelper.getAmount`, `IIngredientVisibility` | **Documented + Observed** (JAR `javap` + live loaded in baseline `.gametest_mods/`); **Not Live-Verified** (client GUI) | `Dist.CLIENT`-only **supplement** for virtual recipes (anvil/brewing/Create `ConversionRecipe`/Mekanism `SPS`&`Boiler`) & client blacklist (`IEditModeConfig`, `c:hidden_from_recipe_viewers`) | **Medium** (`compileOnly` API, async client sync lag, `-1L` custom amount trap, chance tooltip-only) | **DEFER TO OPTIONAL CLIENT SUPPLEMENT** |
| **4** | **EMI Optional Client Supplement** | `1.1.24+1.21.1` (`MIT`) | https://github.com/emilyploszaj/emi (`1.21`) | `@EmiEntrypoint`, `EmiApi.getRecipeManager()`, `EmiRecipe.getInputs/Catalysts/Outputs`, `EmiIngredient.getAmount/getChance`, `EmiReloadManager.isLoaded()` | **Documented + Observed** (Maven `-sources.jar` + `JemiPlugin` bytecode + Mekanism/FD JARs); **Not Live-Verified** | `Dist.CLIENT`-only **secondary supplement** if user installs EMI (`ChemicalEmiStack` `10L`, native `FarmersDelight` chance); collapses 1-item tags & omits disabled recipes | **Medium** (`JemiPlugin` duplicates JEI work & drops `RENDER_ONLY`/`chance`) | **DEFER (Secondary to JEI)** |
| **5** | **Server `PlayerAdvancements` + Fail-Closed Progression Hooks** | MC `1.21.1` / NeoForge `21.1.268` | [GUIDES_SUMMARY.md](guides/GUIDES_SUMMARY.md) | `ServerPlayer.getAdvancements()`, `DefaultInformationVisibilityPolicy`, `OnDatapackSyncEvent` / `AdvancementProgressEvent` | **Documented + Observed** (baseline J3 `J3ModpackAndVisibilityGameTests`) | Authoritative common/server quest/advancement unlock gate (`!hidden || done`), decoupled from recipe `TagsUpdatedEvent` | **Low** (already wired in J3 contract) | **RETAIN AS PROGRESSION GATE** |
| **6** | **Patchouli / Modonomicon / FTB Quests Visibility-Gated Adapters** | Patchouli `93` (`CC-BY-NC-SA-3.0`), Modonomicon `1.110.0` (`MIT/CC-BY`), FTB Quests `2101.1.41` (`ARR`) | [PILOT_mcinsight_patchouli.md](guides/PILOT_mcinsight_patchouli.md), [modonomicon_ftbquests.md](guides/modonomicon_ftbquests.md) | Patchouli `BookEntry.isLocked`/`BookPage.isPageUnlocked` (client-only); Modonomicon `BookUnlockStateManager` (`SavedData`); FTB Quests `ServerQuestFile.getTeamData` + `Quest.isVisible`/`canStartTasks` | **Documented** (upstream sources) + **Observed** (`Patchouli` JAR); **Not Live-Verified** (Modonomicon/FTBQ runtime) | **Guides & Quests domains ONLY** (never recipe truth; zero code copy; fail-closed `UNKNOWN`/`HIDDEN` until synced & verified) | **High** (3 distinct mod APIs, strict `CC-BY-NC-SA` / `ARR` boundaries, client-vs-server sync) | **DEFER PAST J3.2 (Separate Guide/Quest Batch)** |
| **7** | **KubeJS / CraftTweaker Live-Script Interop** | KubeJS `2101.7.2` (`LGPL-3.0`), CraftTweaker `21.0` (`MIT`) | [scripts_reload_timing.md](guides/scripts_reload_timing.md) | No mod API import! Read live mutated `RecipeManager` + `BuiltInRegistries.ITEM` tags after `TagsUpdatedEvent(SERVER_DATA_LOAD)` on `/reload`; ignore `crafttweaker:scripts` if iterating `byType` | **Documented** (upstream source + NeoForge reload bytecode); **Not Live-Verified** (JARs absent) | Already covered **automatically** by Path A reading live `RecipeManager` on `/reload` (note `/kubejs reload server-scripts` & `/ct reload` do not re-apply recipes) | **Zero** (no script-mod dependency) | **COVERED BY PATH A (Zero Dep)** |
| **8** | **McInsight Java Bridge (`InsightHttpServer` / `InsightDispatcher`)** | `0.1.0-beta.5` (`MIT`) | https://github.com/minetake01/McInsightMCP (`v0.1.0-beta.5`) | `McInsightCommon.initClient` (`InsightHttpServer` `25580..25599`), `InsightDispatcher.dispatch`, `GuideIndex`, `AdvancementCollector`, `RecipeEncoding` | **Observed** (JAR `javap` + `gametest_report.json` §5) | Rejected: HTTP is `Dist.CLIENT`-only, unstable beta internal API, `GuideIndex`/`AdvancementCollector` leak hidden content, `RecipeEncoding` uses `Recipe.CODEC` which Path A calls directly | **High** (external mod coupling + spoiler leaks) | **REJECTED** |
| **9** | **REI Optional Client Supplement** | `16.0.799` (`MIT`) | https://github.com/shedaniel/RoughlyEnoughItems (`16.x-1.21`) | `@REIPluginClient`, `DisplayRegistry.getAll()`, `isDisplayVisible()`, `Display.getInputEntries()` | **Documented + Observed** (Maven `-sources.jar` + POM); **Not Live-Verified** | Rejected for 1.21.1 NeoForge: requires missing `architectury`, has **0 JEI bridge** on 1.21.1, **0 displays** for Create/Mekanism/FD/Apotheosis, no chance/catalyst model | **High** (Architectury dep + near-zero 1.21.1 NeoForge modded coverage) | **REJECTED / SKIP** |

---

## 3. Aligned Comparison on Primary Frozen Test Recipe (`create:mixing/brass_ingot`)

Ground truth (`create-1.21.1-6.0.10.jar:data/create/recipe/mixing/brass_ingot.json`): `#c:ingots/copper` + `#c:ingots/zinc` -> `2x create:brass_ingot`, `heat_requirement: "heated"`.

| Candidate | Extracts on `DEDICATED_SERVER`? | Preserves ID & Provenance? | Preserves Tag Inputs & Counts? | Preserves Output (`2x`) & Chance? | Preserves `heat_requirement="heated"`? | Honest Missing-Field / World Unknowns |
|---|---|---|---|---|---|---|
| **Baseline `30363f3`** (`RuntimeRegistryAndRecipeCapture`) | Yes | Yes (`create:mixing/brass_ingot`) | Parsed inputs, **discarded recipe** | **NO (`dynamicOutput=true`, `UNSUPPORTED`)** | Heuristic reflection only | Incorrectly flagged `dynamic_special_crafting` |
| **#1 Path A (`RecipeManager` + `Recipe.CODEC`)** | **Yes** (`POC_REPORT.md` Observed) | **Yes** (`mod:mod/create` / `datapack:...`) | **Yes** (`#c:ingots/copper` x1, `#c:ingots/zinc` x1 + tag members) | **Yes** (`create:brass_ingot` x2, `chance=1.0`; `0.75` on `raw_copper`) | **Yes** (`"heat_requirement": "heated"`) | Explicitly lists `machine_kinetic_rpm_minimum`, `machine_stress_su_impact`, `machine_placement_basin_below_processor` |
| **#3 JEI (`19.76.1.484`)** | **No (`Dist.CLIENT` only)** | Yes (`getRegistryName`) | `createRecipeLayoutDrawable` preserves 2 slots, `getTagKey()` uses registry-scan heuristic; `getRecipeIngredients` merges slots | `2x create:brass_ingot` (chance absent from API on stochastic recipes) | **No** (rendered via `MixingCategory.draw` pixels only; `blaze_burner` is `RENDER_ONLY`) | No structured heat/RPM/SU/placement; client-async lag |
| **#4 EMI (`1.1.24+1.21.1`)** | **No (`Dist.CLIENT` only)** | Wrapped `jei:/...` (needs JEI loaded) | Collapses `#c:ingots/zinc` to single item if pack has 1 zinc ingot (`EmiTags.tagIngredient`) | `2x create:brass_ingot` (`JemiRecipe` resets stochastic `chance` to `1.0f`) | **No** (`JemiRecipe` drops `RENDER_ONLY` `blaze_burner` and delegates `draw()`) | Absent completely if JEI is not installed |
| **#9 REI (`16.0.799`)** | **No (`Dist.CLIENT` only)** | **0 displays** | **0** | **0** | **0** | Create has no REI plugin and REI `16.0.799` has no JEI bridge |
| **#8 McInsight (`0.1.0-beta.5`)** | `InsightHttpServer` **No** (`DEDICATED_SERVER`); in-process `RecipeEncoding` wraps `Recipe.CODEC` | Requires McInsight mod | Same `Recipe.CODEC` | Same `Recipe.CODEC` | Same `Recipe.CODEC` | Unnecessary unstable beta dependency + unfiltered guide/advancement leaks |

*(Secondary sample `mekanism:metallurgic_infusing/alloy/infused` confirms the exact same separation: Path A recovers `item_input` `#c:ingots/copper` x1 (`SizedIngredient`), `chemical_input` `#mekanism:redstone` `10 chemical_mb`, `per_tick_usage=false`, and `1x mekanism:alloy_infused` on `DEDICATED_SERVER` even though `Recipe.getIngredients()` is empty, while JEI returns `-1L` from `ChemicalStackHelper.getAmount()`, EMI collapses single-item `#mekanism:redstone` tag identity, and REI returns `0` displays.)*

---

## 4. Rejection Reasons (淘汰原因) & Technical Risks

### 4.1 Explicit Rejection Reasons
1. **Viewer-Primary Architecture (JEI / EMI / REI)**: Rejected because all three keep recipe/display registries exclusively on `Dist.CLIENT` (zero data on `Dist.DEDICATED_SERVER` / headless `GameTestServer`), initialize asynchronously after login/network sync (racing `ServerStartedEvent`), and drop or UI-bake critical machine semantics (`heat_requirement`, `chance` in JEI/JEMI/REI, `per_tick_usage` in EMI `*200`, `-1L` chemical amounts in JEI).
2. **REI (`16.0.799`) even as Client Supplement**: Rejected because it requires `architectury` (absent from baseline), has no `1.21.1` JEI bridge, and yields `0%` coverage across Create, Mekanism, Farmer's Delight, and Apotheosis.
3. **McInsight (`0.1.0-beta.5`) Bridge / Code Reuse**: Rejected because `InsightHttpServer` is client-only, `GuideIndex`/`AdvancementCollector` have no player/team/secret unlock gating, `0.1.0-beta.5` declares zero API stability guarantees, and its recipe path simply wraps `Recipe.CODEC` — which Aria can call directly in ~150 lines of clean-room Java.
4. **Naive `isSpecial()`-Only Fix Without `Recipe.CODEC`**: Rejected because `0 / 1,262` Mekanism recipes implement `Recipe.getIngredients()`, `453 / 1,262` Mekanism and `5 / 550` Create recipes return `ItemStack.EMPTY` from `getResultItem()`, and `SequencedAssemblyRecipe` returns empty `getIngredients()` and drops step/loop/weight semantics.

### 4.2 Top Risks & Mitigations
1. **Risk: Decode-only or non-round-trippable `RecipeSerializer` throws or returns `DataResult.error` on `Recipe.CODEC.encodeStart(...)`**
   - *Mitigation*: Always wrap `Recipe.CODEC.encodeStart` in `try/catch` + `Optional`, fall back to `OptionalModAdapter` then `getResultItem()`/`getIngredients()`, and record `recipe_codec_unavailable_or_failed` in `missingFields` / `unsupportedMechanics` (verified in PoC `gen=12`).
2. **Risk: Misinterpreting `SequencedAssemblyRecipe` weighted `chance` (`120.0` out of `150.0`) or `Codec` `amount+id` `ChemicalStack` outputs (`mekanism:chemical_infusing`) as `FLUID`**
   - *Mitigation*: Normalize `create:sequenced_assembly` weights by `sum(results.chance)` and strip step-0 `transitional_item`; distinguish `FLUID` vs `CHEMICAL` output kinds by `recipeType` / JSON field name (`fluidResults` vs Mekanism `chemical_output`/`chemicalChemicalToChemical`), not solely `"amount" && "id"` (caught during Coordinator code review of `CodecRecipeSchemaExtractor.java:254`).
3. **Risk: Confusing static recipe availability with in-world machine readiness**
   - *Mitigation*: Every modded machine recipe stays `RecipeSupportLevel.PARTIAL` (never `SUPPORTED`); `DefaultTurnEvidenceProvider` & `DefaultInformationVisibilityPolicy` keep Blaze Burner fuel, Create RPM/SU, Mekanism `FE/t` / `SideConfig` / tank contents, unopened loot chests, and unverified quests strictly `UNKNOWN` / `HIDDEN`.
4. **Risk: Async stale-window on `/reload` + KubeJS/CraftTweaker non-`/reload` commands**
   - *Mitigation*: Call `knowledgeService.invalidate("reloading")` before `updateFromCaptureAsync` on `TagsUpdatedEvent` (eliminating brief stale `VERIFIED_CURRENT` reads); keep `recipeManager.getRecipes()` (`byName`) so `crafttweaker:scripts` `byType` markers are excluded; decouple progression/guide caches from `TagsUpdatedEvent`.

---

## 5. Recommended Implementation Sequence & First J3.2 Development Task Card

### Recommended Sequence (Minimal Maintenance Cost -> Highest Verified Impact)
1. **J3.2-T1 (First Card — Pure Common, Zero New Deps)**: Fix `RuntimeRegistryAndRecipeCapture` `isSpecial()` over-blocking (`CustomRecipe` / `SmithingTrimRecipe` gate only), integrate `Recipe.CODEC.encodeStart(RegistryOps, recipe)` extraction + `CodecRecipeSchemaExtractor` (handling `FLUID` vs `CHEMICAL` outputs, `SizedIngredient` counts, `chance`, `heat_requirement`, `processing_time`, `per_tick_usage`), update `LocalModpackKnowledgeService` to preserve `PARTIAL` with structured non-item I/O & `invalidate("reloading")` pre-swap, and run before/after `runGameTestServer` to measure exact real coverage delta on the 22-mod baseline.
2. **J3.2-T2 (Soft Optional Refinement)**: Add zero-hard-dep `OptionalModAdapter` + machine catalog annotations (`create` `SequencedAssembly` weight normalization & `IRotate` min RPM / `Basin` placement notes; `mekanism` `Sawmill` / `Reaction` / `UsageConfig` base J/t / `AttachedSideConfig` notes; clean up `OBS-J3-002` duplicate tag prefixes).
3. **J3.2-T3 (Only If Needed Post-T1/T2)**: Evaluate whether client-only `JEI` virtual-recipe supplement (anvil/brewing/Create conversion/Mekanism SPS/Boiler + `c:hidden_from_recipe_viewers`) warrants a separate client-optional task card.
4. **Deferred Beyond J3.2 (`J5` / Separate Visibility Batch)**: Patchouli / Modonomicon / FTB Quests visibility-gated guide/quest adapters.

### First Development Task Card: `J3.2-T1`
```yaml
Card ID: J3.2-T1
Title: Common-Safe Recipe.CODEC Extractor & isSpecial() Gate Fix in RuntimeRegistryAndRecipeCapture
Target Branch / Integration: Rebase on `main` @ `99b617d671b6fc3a4cbd31bc10644af860eacd73` (`v1.5.1-java-j3.1`, J3.1 merged)
Owner Scope:
  - mod/src/main/java/com/aria/companion/protocol/ (additive RecipeIngredientSpec/RecipeOutputSpec fluid/chemical/chance fields, strictly backward-compatible; preserve `ModpackKnowledgePort.TagMembershipResolution`, `requestedGeneration`, `publishedGeneration`, `InventoryAwarenessPort.inspectInventoryForItems`)
  - mod/src/main/java/com/aria/companion/game/RuntimeRegistryAndRecipeCapture.java (preserve J3.1 non-tag `4,096` cap, `"alternatives_truncated"`, and `captureRecipeCoverageReport`)
  - mod/src/main/java/com/aria/companion/tools/LocalModpackKnowledgeService.java (+ GameEventCapture / McRegistrationHooks; preserve J3.1 `P2-002` `requestedGeneration`/`publishedGeneration`/`invalidationEpoch` and `P1-001` `DinicMaxFlow` / `P1-002` in `DefaultTurnEvidenceProvider`)
  - mod/src/test/java/com/aria/companion/{game,tools,qa}/ & mod/src/gametest/
Forbidden:
  - Zero new compile/runtime mod dependencies in mod/build.gradle or neoforge.mods.toml
  - Zero net.minecraft.client.* imports in common capture or tools/*
  - Zero third-party mod code copied
  - Never promote modded machine recipes to RecipeSupportLevel.SUPPORTED
Required Changes:
  1. Replace `recipe.isSpecial() || recipe instanceof CustomRecipe` at RuntimeRegistryAndRecipeCapture.java:535 with `recipe instanceof CustomRecipe || recipe instanceof SmithingTrimRecipe`. (Note: verify Apotheosis `minecraft:smithing` dynamic modifiers `add_sockets`/`malice`/`socketing`/`supremacy`/`unnaming`/`withdrawal` stay `UNSUPPORTED` when `getResultItem()` is empty/dynamic or explicitly tagged.)
  2. Run `Recipe.CODEC.encodeStart(RegistryOps.create(JsonOps.INSTANCE, registries), recipe)` BEFORE checking `getResultItem().isEmpty()`, extracting item/tag/SizedIngredient counts, SizedFluidIngredient/FluidStack outputs, Mekanism ChemicalStack inputs/outputs (disambiguated by recipeType/field name), chance, heat_requirement, processing_time, per_tick_usage, and DataComponents.
  3. Fall back cleanly on `DataResult.error` / exception to `getResultItem()` + `getIngredients()`, emitting explicit unsupportedMechanics/missingFields without throwing.
  4. Preserve J3.1 `P2-002` `requestedGeneration`/`publishedGeneration`/`invalidationEpoch` (`INCOMPLETE` during reload) and optionally align `OBS-J3-002` (`machine_specific:*` vs `machine_specific_mechanics:*`) without breaking J3.1 `captureRecipeCoverageReport` buckets.
Acceptance Criteria (Before/After Actual Run Required):
  1. `./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon`: 100% JUnit 5 pass (all 225+ J3.1 tests + new Create/Mekanism/FD codec, reload invalidation, and fluid/chemical serialization tests).
  2. `./gradlew runGameTestServer --no-daemon` (22-mod baseline pack):
     - Record exact before (`99b617d`: 2,867 SUPPORTED / 31 PARTIAL / 2,049 UNSUPPORTED in `j3_recipe_coverage.json`) vs after diff; report ONLY observed run delta as new support rate.
     - `create:mixing/brass_ingot` == `PARTIAL` with `#c:ingots/copper`, `#c:ingots/zinc`, `create:brass_ingot x2`, `heat_requirement="heated"`.
     - `mekanism:metallurgic_infusing/alloy/infused` == `PARTIAL` with `#c:ingots/copper x1`, `#mekanism:redstone` `10`, `mekanism:alloy_infused x1`, `per_tick_usage=false`.
     - `create:crushing/raw_copper` preserves `create:experience_nugget` (`chance=0.75`).
     - `minecraft:armor_dye` (`CustomRecipe`), `minecraft:smithing_trim`, and Apotheosis dynamic smithing modifiers remain `UNSUPPORTED`.
     - `0` `RuntimeDistCleaner` `[Server thread/ERROR]` logs and `0` client references in `./gradlew jar` bytecode scan.
```

---

## 6. Post-Push Alignment with Session A `J3.1` (`99b617d`, `v1.5.1-java-j3.1`)

After `B-Compatibility` completed on baseline `30363f3`, Session A pushed `99b617d671b6fc3a4cbd31bc10644af860eacd73` (`feat(java): complete J3.1 correctness hardening and 22-mod recipe coverage audit`) onto `wzy-782/aria` `main`. Verified impacts on this decision:

1. **Classification Counts Unchanged (`2,867 / 31 / 2,049 = 4,947`)**: J3.1 (`qa/j3_1_verification.md`, `reports/j3_1_recipe_coverage.md`) remained a strictly read-only audit on recipe classification, leaving `0` live delta before J3.2.
2. **Exact Per-Bucket Attribution Confirmed (`reports/gametest/j3_recipe_coverage.json`, `121` serializer/type buckets)**:
   - **Group A (`1,917` `isSpecial() == true && !CustomRecipe`)**: `mekanism` (`1,262`) + `create` (`538`) + `farmersdelight:cutting` (`105`) + `farmersdelight` Create-compat (`12`: `8` `milling`, `3` `mixing`, `1` `filling`) — matching our `550 + 1,262 + 105 = 1,917` disjoint sum.
   - **Residual `132` `UNSUPPORTED`**: `21` `CustomRecipe`/`map_extending` (`Group B`) + `6` Apotheosis `minecraft:smithing` dynamic modifiers (`Group C`, `isSpecial() == true, !CustomRecipe`: `add_sockets`, `malice`, `socketing`, `supremacy`, `unnaming`, `withdrawal`) + `18` `minecraft:smithing_trim` (`Group D`) + `87` non-`isSpecial` Apotheosis/Apothic altar & spawner recipes (`Group E`: `64` empty `getResultItem()` + `23` `apothic_enchanting:infusion`).
   - **`31` `PARTIAL`**: Confirmed as `28` `farmersdelight:cooking` + `2` `apotheosis` `GemIngredient` + `1` `apotheosis` `SpawnEggIngredient`.
   - **Warning on `Group C` (`6` Apotheosis `minecraft:smithing`)**: Because `add_sockets`/`malice`/`socketing`/`supremacy`/`unnaming`/`withdrawal` register under `RecipeType.SMITHING` (`minecraft:smithing`), keeping `isVanillaType` gated or checking dynamic `getResultItem()` keeps them safely `UNSUPPORTED` rather than accidentally promoted.
3. **J3.1 Hardening Already Landed (Preserve in `J3.2-T1`)**:
   - **`P2-002` Async Reload Freshness**: `LocalModpackKnowledgeService` & `McRegistrationHooks.AsyncIndexingKnowledgePort` now expose `requestedGeneration`, `publishedGeneration`, and `invalidationEpoch` (returning `EvidenceStatus.INCOMPLETE` while rebuilding instead of stale `VERIFIED_CURRENT`).
   - **`P1-001` / `P1-002` / `P2-001`**: `DinicMaxFlow` overlapping ingredient allocation (`DefaultTurnEvidenceProvider`), `resolveCompleteTagMembership` + non-tag `4,096` alternative cap with `"alternatives_truncated"` (`RuntimeRegistryAndRecipeCapture`), and stack-level container projection (`SaveScopedInventoryService.inspectInventoryForItems`).
4. **Why `Path A` Still Supersedes J3.1's Generic-Only Note (`OBS-J3-003`)**:
   - `j3_1_recipe_coverage.md` §5.1 estimated only `~603` `PARTIAL` recipes from removing `isSpecial()` with vanilla `getIngredients() + getResultItem()`, assuming Create & Mekanism require dedicated mod dependencies/adapters.
   - Our verified **Path A** (`Recipe.CODEC.encodeStart` + zero-hard-dep fallback) solves both Create & Mekanism fluids, chemicals, `SizedIngredient` counts, chances, heat, and `per_tick_usage` inside the generic common extractor without adding mod dependencies.

