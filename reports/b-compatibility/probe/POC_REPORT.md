# Aria B-Compatibility — Standalone Path A Java PoC Report (`POC_REPORT.md`)

- **Author**: `probe`
- **Approved Path**: **Path A** — Common-safe `RecipeManager` + `isSpecial()`/`CustomRecipe` gate fix + `Recipe.CODEC.encodeStart(...)` structured schema extraction + soft zero-hard-dep `OptionalModAdapter` fallback + `ResourceManager` reload provenance
- **Baseline**: `30363f3fce92d64a106391eed2f660282293e095` (`Minecraft 1.21.1`, `NeoForge 21.1.268`, `Java 21`, `v1.5.0-java-j3`)
- **Standalone Project**: `/home/wangziyi_google_com/B-Compatibility/scratch/probe/`
- **Deliverables**: `/home/wangziyi_google_com/B-Compatibility/output/probe/` (this report + `poc_src/` + `poc_outputs/`)

---

## 1. Evidence Classification & Explicit Offline Boundary

| Scope | Classification | What Actually Ran vs What Requires J3.2 Live Run |
|---|---|---|
| **Java 21 Compilation & JUnit 5 Execution against Real MC `1.21.1` / NeoForge `21.1.268` Classes** | **Observed** | Compiled and ran `PathARecipeProbe` against real `net.minecraft.server.Bootstrap`, `BuiltInRegistries`, `RegistryAccess`, `RecipeManager`, `Recipe.CODEC`, `SizedIngredient`, `Ingredient`, `ArmorDyeRecipe`, `ShapedRecipe`, and `FileToIdConverter` via Temurin JDK `21.0.13.1` + `junit-platform-launcher:1.10.3`. |
| **Optional Mod JAR Class Detection (`create-1.21.1-6.0.10.jar`, `Mekanism-1.21.1-10.7.19.85.jar`)** | **Observed** | Executed `OptionalModAdapter.detectAvailability(...)` across an isolated child `URLClassLoader` loading the real read-only mod JARs (`createPresent=true`, `mekanismPresent=true`) vs an empty `URLClassLoader` (`false/false`, zero `NoClassDefFoundError`). |
| **Create & Mekanism `RecipeSerializer` & `ResourceManager` Provenance** | **Simulated (Offline Fixture)** | Because standalone `javac`/`junit` does not launch FML `@Mod` mod-loading, `ProbeTestFixtures` registers offline schema `RecipeSerializer`s matching the exact verified codecs (`ProcessingRecipeParams` & `MekanismRecipeSerializer.itemChemicalToItem`), loads verbatim JSON fixtures from `create-1.21.1-6.0.10.jar` and `Mekanism-1.21.1-10.7.19.85.jar` via `RecipeManager.fromJson(...)`, and uses `StubResourceManager` for `Gen 1 -> Gen 2` reload stacks. |
| **Live 22-Mod NeoForge `runGameTestServer` & GUI `Dist.CLIENT` (`JEI`/`EMI`/`REI`/KubeJS)** | **Not Live-Verified** | Not executed in standalone `scratch/probe/`; minimal verification steps and failure signals are specified in §6 below without fabricating live runs. |

---

## 2. Exact Reproducible Command & Observed Output

```bash
bash /home/wangziyi_google_com/B-Compatibility/scratch/probe/build.sh
```

- **Isolation compliance**: Zero writes to `/home/wangziyi_google_com/aria/`, `~/.gradle/`, or `/home/wangziyi_google_com/B-Compatibility/scratch/repo/`. Classpath resolves read-only JARs from `/home/wangziyi_google_com/.gradle/caches/` (`compiledWithNeoForge_125e5c2dd1b450928afdb22cda3d202603115aa6_output.jar`, `stripServer_b03b69831685df4e7cd18a88e7f006587d0b8d99_resourcesOutput.jar`, `48` `minecraft-dependencies:1.21.1` + `27` `neoforge:21.1.268` JARs excluding `junit-fml`, and JUnit `5.10.3` / `1.10.3`).
- **Observed Result (`exit 0`, `2895 ms`)**:
  - `mainProbeSourcesContainZeroClientImports` — **PASS** (0 `net.minecraft.client.*` references in `src/main/java/com/aria/probe/*.java`)
  - `extractsBrassIngotRawCopperMekanismAlloyAndPreservesCustomDynamicAcrossReload` — **PASS**
  - `verifiesOptionalDependencyPresentVsMissingWithoutNoClassDefFoundError` — **PASS**
  - Summary: `2 containers found, 2 successful | 3 tests found, 3 started, 3 successful, 0 failed, 0 skipped`

---

## 3. Observed Structured Extraction Results (`poc_outputs/poc_capture_gen1.json` & `poc_capture_fluid_mixing.json`)

| Recipe ID | `isSpecial()` / `getIngredients()` | Support & Path | Inputs (`count/amount`, `unit`, alternatives) | Outputs (`count/amount`, `chance`, `unit`) | Mechanics | Source | `missingFields` (Explicit Machine/Schema Gaps) |
|---|---|---|---|---|---|---|---|
| **`create:mixing/brass_ingot`** *(Primary Sample)* | `isSpecial() == true`, `getIngredients()` non-empty | `PARTIAL` (`recipe_codec`) | `#c:ingots/copper` x1 `[minecraft:copper_ingot]`; `#c:ingots/zinc` x1 `[create:zinc_ingot]` | `create:brass_ingot` x2 (`chance=1.0`) | `heat_requirement: "heated"` | `mod:mod/create` | `machine_kinetic_rpm_minimum`, `machine_stress_su_impact`, `machine_placement_basin_below_processor` |
| **`create:crushing/raw_copper`** *(Chance Output)* | `isSpecial() == true`, `getIngredients()` non-empty | `PARTIAL` (`recipe_codec`) | `#c:raw_materials/copper` x1 `[minecraft:raw_copper]` | `create:crushed_raw_copper` x1 (`chance=1.0`); `create:experience_nugget` x1 (`chance=0.75`) | `processing_time: 400` | `mod:mod/create` | `machine_kinetic_rpm_minimum`, `machine_stress_su_impact` |
| **`create:mixing/lava_from_cobble`** *(Fluid-Only Output)* | `isSpecial() == true`, `getResultItem() == EMPTY` | `PARTIAL` (`recipe_codec`) | `#c:cobblestones` x1 `[minecraft:cobblestone]` | `FLUID` `minecraft:lava` `50 mB` (`chance=1.0`) | `heat_requirement: "superheated"` | `mod:mod/create` | `machine_kinetic_rpm_minimum`, `machine_stress_su_impact`, `machine_placement_basin_below_processor` |
| **`mekanism:metallurgic_infusing/alloy/infused`** *(Secondary Sample)* | `isSpecial() == true`, **`getIngredients()` EMPTY** | `PARTIAL` (`recipe_codec`) | `#c:ingots/copper` x1 (`item`) `[minecraft:copper_ingot]`; `#mekanism:redstone` `10 chemical_mb` (`CHEMICAL`) | `mekanism:alloy_infused` x1 (`chance=1.0`) | `per_tick_usage: false` | `mod:mod/mekanism` | `machine_energy_fe_per_tick`, `machine_side_config` |
| **`minecraft:armor_dye`** *(Dynamic `CustomRecipe`)* | `instanceof CustomRecipe` | `UNSUPPORTED` (`custom_dynamic_gated`) | `[]` | `DYNAMIC` (`dynamicOrEmpty=true`) | `{}` (`dynamic_special_crafting`) | `minecraft_recipe_manager` | `dynamic_runtime_output` |
| **`minecraft:shield`** *(Vanilla)* | `isSpecial() == false` | `SUPPORTED` (`recipe_codec`) | `#minecraft:planks` x6 `[oak_planks, birch_planks]` | `minecraft:shield` x1 (`chance=1.0`) | `{}` | `vanilla` | `[]` |

**Fluid-Ingredient Schema Normalization (`create:mixing/tea` pattern)**: Also verified `CodecRecipeSchemaExtractor.extractFromEncodedJson(...)` parses NeoForge `SizedFluidIngredient` JSON entries `{"type": "neoforge:single", "amount": 250, "fluid": "minecraft:water"}` and `{"type": "neoforge:tag", "amount": 250, "tag": "c:milk"}` as `FLUID` (`250 mB`), without misclassifying `"neoforge:tag"` as an item tag (`amount` distinguishes fluid ingredients from item `SizedIngredient` `count`).

---

## 4. Optional Dependency Present vs Missing & Codec-Failure Matrix (`poc_outputs/poc_optional_dep_matrix.json`)

| Test Scenario | `create:mixing/brass_ingot` | `create:crushing/raw_copper` | `mekanism:metallurgic_infusing/alloy/infused` |
|---|---|---|---|
| **URLClassLoader without Mod JARs** | `createPresent = false` (no exception) | `createPresent = false` | `mekanismPresent = false` (no exception) |
| **URLClassLoader with Real Mod JARs** | `createPresent = true` (`ProcessingRecipe` detected) | `createPresent = true` | `mekanismPresent = true` (`ItemStackChemicalToObjectRecipe` detected) |
| **Codec disabled + `OptionalModAdapter` PRESENT** (`gen=10`) | `PARTIAL` (`optional_mod_adapter:create`): 2 tag inputs, `brass_ingot x2`, `heat_requirement="heated"` | `PARTIAL` (`optional_mod_adapter:create`): both outputs incl. `chance=0.75`, `processing_time=400` | `PARTIAL` (`optional_mod_adapter:mekanism`): `SizedIngredient` count `1`, `#mekanism:redstone` `10 chemical_mb`, `alloy_infused x1`, `per_tick_usage=false` |
| **Codec disabled + `OptionalModAdapter` MISSING** (`gen=11`) | `PARTIAL` (`standard_recipe_fallback`): 2 item inputs + `brass_ingot x2`; `missingFields` adds `recipe_codec_disabled`, `optional_mod_adapter_unavailable:create`, `heat_requirement`, `secondary_chance_outputs`, `fluid_ingredients_or_results` | `PARTIAL` (`standard_recipe_fallback`): only primary `crushed_raw_copper x1`; `missingFields` explicitly flags `secondary_chance_outputs` | **`UNSUPPORTED`** (`standard_recipe_fallback`): `alloy_infused x1`, `inputs=[]`; `missingFields` explicitly flags `optional_mod_adapter_unavailable:mekanism`, `chemical_input`, `per_tick_usage`, `inputs_unextractable` |
| **Real `Recipe.CODEC` `DataResult.error(...)` + Adapter MISSING** (`gen=12`) | N/A | N/A | **`UNSUPPORTED`** (`standard_recipe_fallback`): zero crash, `missingFields` includes `recipe_codec_unavailable_or_failed`, `optional_mod_adapter_unavailable:mekanism`, `inputs_unextractable`, `chemical_input`, `per_tick_usage` |

---

## 5. Reload & Datapack Provenance Verification (`poc_capture_gen1.json` -> `poc_capture_gen2_reload.json`)

| Recipe ID | `Gen 1` (Startup) | `Gen 2` (After Datapack Reload `file/aria_compat_pack`) |
|---|---|---|
| **`create:mixing/brass_ingot`** | `source="mod:mod/create"`, `datapackModifiedOrAdded=false`, `count=2`, `heat_requirement="heated"` | `source="datapack:file/aria_compat_pack"`, `datapackModifiedOrAdded=true`, **`count=4`**, **`heat_requirement="superheated"`** |
| **`minecraft:shield`** | `source="vanilla"`, `datapackModifiedOrAdded=false`, `overridesVanilla=false`, `#minecraft:planks x6` | `source="datapack:file/aria_compat_pack"`, `datapackModifiedOrAdded=true`, **`overridesVanilla=true`**, `minecraft:diamond x1` |
| **`minecraft:bread`** | `source="vanilla"`, `SUPPORTED` | **Removed (`null`)** — stale recipe completely disappears |
| **`custompack:copper_transmute`** | Absent | **Added** (`SUPPORTED`, `source="datapack:file/aria_compat_pack"`, `datapackModifiedOrAdded=true`) |

---

## 6. Minimal Live Verification Steps & Failure Signals (For J3.2 Integration)

Because live 22-mod FML `GameTestServer` and GUI `Dist.CLIENT` were not run in standalone `scratch/probe/`, J3.2 integration into `RuntimeRegistryAndRecipeCapture` must verify:

### 6.1 Headless `Dist.DEDICATED_SERVER` (`runGameTestServer` with 22 Mods)
1. **Run**: `./gradlew :runGameTestServer` inside the Aria mod workspace with `create-1.21.1-6.0.10.jar` and `Mekanism-1.21.1-10.7.19.85.jar` loaded.
2. **Minimum Pass Assertions**:
   - `create:mixing/brass_ingot` resolves to `PARTIAL` (no longer `UNSUPPORTED` / `dynamic_special_crafting`), with `#c:ingots/copper`, `#c:ingots/zinc`, `create:brass_ingot x2`, and `heat_requirement="heated"`.
   - `mekanism:metallurgic_infusing/alloy/infused` resolves to `PARTIAL` with `#c:ingots/copper x1`, chemical `#mekanism:redstone` `10`, `mekanism:alloy_infused x1`, `per_tick_usage=false`.
   - `create:crushing/raw_copper` keeps both `create:crushed_raw_copper` (`1.0`) and `create:experience_nugget` (`0.75`).
   - All `minecraft:crafting_special_*` (`CustomRecipe`) and `SmithingTrimRecipe` remain `UNSUPPORTED`.
   - Zero `RuntimeDistCleaner` `[Server thread/ERROR]` logs.
3. **Failure Signals**:
   - `Recipe.CODEC.encodeStart(...)` returning `DataResult.error` on any `ProcessingRecipe` / `MekanismRecipe` / `SequencedAssemblyRecipe` -> inspect error message and route through `OptionalModAdapter`.
   - `mekanism:*` recipes dropping to `UNSUPPORTED` with `custom_machine_inputs_unextractable` -> indicates `Recipe.CODEC` or `item_input` schema failed.
   - `FluidStack` / `SizedFluidIngredient` entries missing `amount` or misclassified as item tags.
   - `ClassNotFoundException` / `RuntimeDistCleaner` mentioning `net.minecraft.client.*`.

### 6.2 Live Singleplayer Client (`Dist.CLIENT` + `/reload`)
1. **Minimal Client Operation**: Launch NeoForge `1.21.1` client world with `Create` + `Mekanism`, open Aria chat after world load (`ServerStartedEvent`), ask Aria how to make `create:brass_ingot` and `mekanism:alloy_infused`, then drop a test datapack overriding `create:mixing/brass_ingot` and run `/reload` (triggers `TagsUpdatedEvent` + `OnDatapackSyncEvent`), and re-query.
2. **Failure Signals**:
   - Old `count=2` / `"heated"` brass recipe still returned after `/reload` (stale generation not invalidated or `LocalModpackKnowledgeService` async swap missed).
   - Client/integrated-server thread stall > `1ms` on turn capture or > `250ms` during capture/index rebuild.
   - Any non-`SUPPORTED` recipe presented to the player as fully craftable in a normal crafting table without mentioning Blaze Burner / Mechanical Mixer / Metallurgic Infuser requirements.

---

## 7. Deliverable File Inventory

- **Report**: [POC_REPORT.md](POC_REPORT.md)
- **Pilot Path Proposal**: [PILOT_path_proposal.md](PILOT_path_proposal.md)
- **PoC Java Sources (`output/probe/poc_src/`)**:
  - [ProbeModels.java](poc_src/main/java/com/aria/probe/ProbeModels.java)
  - [OptionalModAdapter.java](poc_src/main/java/com/aria/probe/OptionalModAdapter.java)
  - [CodecRecipeSchemaExtractor.java](poc_src/main/java/com/aria/probe/CodecRecipeSchemaExtractor.java)
  - [PathARecipeProbe.java](poc_src/main/java/com/aria/probe/PathARecipeProbe.java)
  - [ProbeJUnitRunner.java](poc_src/test/java/com/aria/probe/ProbeJUnitRunner.java)
  - [ProbeTestFixtures.java](poc_src/test/java/com/aria/probe/ProbeTestFixtures.java)
  - [PathARecipeProbeTest.java](poc_src/test/java/com/aria/probe/PathARecipeProbeTest.java)
  - [build.sh](poc_src/build.sh) & [README.md](poc_src/README.md)
- **Generated PoC JSON Outputs (`output/probe/poc_outputs/`)**:
  - [poc_capture_gen1.json](poc_outputs/poc_capture_gen1.json)
  - [poc_capture_gen2_reload.json](poc_outputs/poc_capture_gen2_reload.json)
  - [poc_capture_fluid_mixing.json](poc_outputs/poc_capture_fluid_mixing.json)
  - [poc_optional_dep_matrix.json](poc_outputs/poc_optional_dep_matrix.json)
