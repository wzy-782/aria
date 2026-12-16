# Aria B-Compatibility — Phase 1 Probe Path Proposal (`PILOT_path_proposal.md`)

- **Author**: `probe`
- **Target Baseline**: `30363f3fce92d64a106391eed2f660282293e095` (Minecraft `1.21.1`, NeoForge `21.1.268`, Java `21`, J3 Contract `v1.5.0-java-j3`)
- **Status**: **PILOT READY FOR COORDINATOR REVIEW** (Phase 2 standalone PoC build in `scratch/probe/` awaits `@coordinator` path confirmation)
- **Frozen Primary Sample**: `create:mixing/brass_ingot` (`create` `6.0.10`)
- **Frozen Secondary Comparison Sample**: `mekanism:metallurgic_infusing/alloy/infused` (`mekanism` `10.7.19.85`)

---

## 1. Local Toolchain, Dependencies & Offline Build Inventory (Read-Only Verified)

All checks below were performed read-only without modifying `/home/wangziyi_google_com/aria/`, `~/.gradle`, or `/home/wangziyi_google_com/B-Compatibility/scratch/repo/`:

| Component | Verified Location & Version | Status & Offline Build Implication |
|---|---|---|
| **JDK 21** | `/home/wangziyi_google_com/aria/.tools/jdk-21` (`Temurin 21.0.13.1+2-LTS`, `javac 21.0.13.1`, `javap`) | **Ready**. Supports full Java 21 compilation & bytecode inspection. |
| **Modpack JARs (15 JARs)** | `/home/wangziyi_google_com/aria/mod/.gametest_mods/` (`create-1.21.1-6.0.10.jar`, `Mekanism-1.21.1-10.7.19.85.jar`, `jei-1.21.1-neoforge-19.76.1.484.jar`, `mcinsight-neoforge-1.21.1-0.1.0-beta.5.jar`, `FarmersDelight-1.21.1-1.3.4.jar`, `Apotheosis-1.21.1-8.9.0.jar`, `Patchouli-1.21.1-93-NEOFORGE.jar`, etc. — yielding `22` loaded mods in `gametest_report.json` alongside `minecraft`, `neoforge`, `aria`, `aria_gametest`, and `3` Jar-in-Jar libs) | **Ready (read-only)**. Bytecode and embedded `data/<modid>/recipe/*.json` assets are directly inspectable. |
| **NeoForge / MC Compiled JAR** | `/home/wangziyi_google_com/.gradle/caches/neoformruntime/intermediate_results/compiledWithNeoForge_125e5c2dd1b450928afdb22cda3d202603115aa6_output.jar` (built against `neoforge-21.1.268-universal.jar`) | **Ready (read-only)**. Contains compiled MC `1.21.1` + NeoForge `21.1.268` classes (`Recipe`, `RecipeManager`, `RecipeHolder`, `SizedIngredient`, `SizedFluidIngredient`, `BuiltInRegistries`, `Bootstrap`). |
| **MC & NeoForge Runtime Libraries** | `/home/wangziyi_google_com/.gradle/caches/modules-2/files-2.1/` (`48/48` `minecraft-dependencies:1.21.1` JARs; `27/28` `neoforge:21.1.268` deps — the 1 non-JAR is `neoform` `.zip`; `datafixerupper:8.0.16`, `gson:2.10.1`, `guava:32.1.2-jre`, `fastutil:8.5.12`, `log4j:2.22.1`, `slf4j-api:2.0.13`) | **Ready (read-only)**. Sufficient to boot `SharedConstants.tryDetectVersion(); Bootstrap.bootStrap();` and execute `RecipeManager` + `Codec`/`RegistryOps` in pure Java without Gradle network access. |
| **Gradle & JUnit 5** | Gradle `8.14.2` (`wrapper/dists/gradle-8.14.2-bin`), `net.neoforged:moddev-gradle:2.0.91`, `net.neoforged.fancymodloader:junit-fml:4.0.45`, `junit-jupiter:5.10.3`, `junit-platform-{commons,engine,launcher}:1.10.3` (no `junit-platform-console-standalone` JAR cached) | **Important isolation constraint**: Using an empty `GRADLE_USER_HOME` at `scratch/probe/.gradle` isolates Gradle from `~/.gradle/caches/`, so ModDevGradle offline resolution would fail unless caches were duplicated. By contrast, a **standalone `javac` + `java` harness** invoking `junit-platform-launcher` directly against the read-only cached JARs writes zero files to `~/.gradle`, compiles in seconds, and runs real NeoForge/MC classes. |
| **Full FML Mod-Loading / GUI Client** | Not runnable in standalone `scratch/probe/` without `runGameTestServer` or live MC client | **Explicit offline boundary**: In bare `Bootstrap.bootStrap()` unit tests, third-party `@Mod` entrypoints (`Create`, `Mekanism`) do not auto-register serializers into `BuiltInRegistries.RECIPE_SERIALIZER`. Standalone PoC can test real `RecipeManager`, `Recipe.CODEC`, `SizedIngredient`, `ProcessingRecipe` / `MekanismRecipe` schemas via in-test serializers/offline fixtures and optional-class presence/absence toggles, while **not** claiming live multi-mod FML or GUI client execution. |

---

## 2. Root-Cause Diagnosis of Baseline `30363f3` (`RuntimeRegistryAndRecipeCapture`)

Inspection of `mod/src/main/java/com/aria/companion/game/RuntimeRegistryAndRecipeCapture.java`, `reports/gametest/j3_gametest_metrics.json`, `reports/gametest/gametest_report.json`, and mod JAR bytecode confirms why `create:mixing/brass_ingot` and `mekanism:metallurgic_infusing/alloy/infused` were marked `UNSUPPORTED`:

1. **Blanket `isSpecial()` skip (`RuntimeRegistryAndRecipeCapture.java#L534-L543`)**:
   ```java
   boolean isSpecialOrDynamic = recipe.isSpecial() || recipe instanceof CustomRecipe;
   ...
   if (isSpecialOrDynamic) {
       dynamicOutput = true;
       outputs.add(RecipeOutputSpec.dynamicOutput(recipeId));
   }
   ```
   In `j3_gametest_metrics.json`, `1,944` recipes carry `dynamic_special_crafting` (and `2,026` carry `dynamic_or_empty_output`). Yet in `gametest_report.json` (where `AriaItemRegistryGameTests.indexAllRecipes` calls `recipe.getResultItem(registries)` without skipping `isSpecial()`), **`4,401` of `4,947` recipes return a valid non-empty `ItemStack` output** (`3,501` with standard `getIngredients()` + `900` with modded custom inputs only, leaving only `546` genuinely dynamic/non-item outputs).
2. **Verified bytecode on Create `6.0.10` (`create-1.21.1-6.0.10.jar`)**:
   - `ProcessingRecipe.isSpecial()` returns constant `true` (`iconst_1; ireturn`) solely to hide Create machine recipes from the Vanilla Recipe Book.
   - `ProcessingRecipe.getResultItem(HolderLookup.Provider)` actually returns `getRollableResults().getFirst().getStack()` (for `create:mixing/brass_ingot`, `create:brass_ingot x2`).
   - `ProcessingRecipe.getIngredients()` returns `NonNullList<Ingredient>`, and `ProcessingRecipe` also exposes `getFluidIngredients()`, `getFluidResults()`, `getRollableResults()` (`ProcessingOutput` with `getChance()`), `getRequiredHeat()` (`HeatCondition.HEATED`), and `getProcessingDuration()`.
   - Furthermore, `ProcessingRecipe.codec(...)` + `ProcessingRecipeParams.codec(...)` define a bidirectional `RecordCodecBuilder` `MapCodec` (`ingredients` as `Either<SizedFluidIngredient, Ingredient>`, `results` as `Either<FluidStack, ProcessingOutput>`, `processing_time`, `heat_requirement`).
3. **Verified bytecode on Mekanism `10.7.19.85` (`Mekanism-1.21.1-10.7.19.85.jar`)**:
   - `MekanismRecipe.isSpecial()` returns constant `true` (`iconst_1; ireturn`).
   - `BasicItemStackChemicalToItemStackRecipe.getResultItem(HolderLookup.Provider)` returns `output.copy()` (`mekanism:alloy_infused x1`).
   - **Critical second gap**: `MekanismRecipe` does **not** override `Recipe.getIngredients()` (so `getIngredients()` returns empty `NonNullList`). Therefore, fixing `isSpecial()` alone recovers Mekanism's output item, **but** `RuntimeRegistryAndRecipeCapture` line 628 (`collapsedInputs.isEmpty()`) still drops it to `UNSUPPORTED` unless `item_input` (`ItemStackIngredient` wrapping NeoForge `SizedIngredient` with `count`) and `chemical_input` (`ChemicalStackIngredient` with `amount` + chemical/tag) are extracted.
   - `MekanismRecipeSerializer.itemChemicalToItem(...)` defines a bidirectional `RecordCodecBuilder` `MapCodec` encoding `item_input`, `chemical_input`, `output`, and `per_tick_usage` directly through `Recipe.CODEC`!
4. **Verified bytecode on Farmer's Delight `1.3.4` (`FarmersDelight-1.21.1-1.3.4.jar`)**:
   - `CuttingBoardRecipe.isSpecial()` returns `true` (`iconst_1; ireturn`, `105` recipes in `gametest_report.json`) while implementing normal `getResultItem` and `getIngredients()`. (`CookingPotRecipe` does **not** override `isSpecial()` and inherits `false` from `Recipe.isSpecial()`.)

---

## 3. Candidate Java PoC Path Comparison

### Path A (RECOMMENDED): Common-Safe `RecipeManager` + `isSpecial()` Fix + `Recipe.CODEC` / Structured Schema Extraction + Optional Mod/Viewer Adapters
- **How it works**:
  1. **True-Dynamic Gate Fix & Codec-First Extraction Order**: Replace `recipe.isSpecial() || recipe instanceof CustomRecipe` with checking true dynamic semantics (`recipe instanceof CustomRecipe` — including template-output subclasses like `FireworkRocketRecipe` — or `recipe instanceof SmithingTrimRecipe`). Non-`CustomRecipe` recipes with `isSpecial() == true` are probed via `Recipe.CODEC` / optional adapters **before** checking `getResultItem(registries).isEmpty()`, so fluid-only `ProcessingRecipe` outputs (where `getRollableResults()` is empty and `getResultItem()` returns `ItemStack.EMPTY`) are still captured cleanly rather than misclassified as `dynamic_or_empty_output`.
  2. **Primary Generic Live Extractor (`Recipe.CODEC.encodeStart`)**: On any live `RecipeHolder<?>` in `RecipeManager`, call `Recipe.CODEC.encodeStart(RegistryOps.create(JsonOps.INSTANCE, registries), recipe)`. Because this operates on the live in-memory `Recipe<?>` instance via its registered `RecipeSerializer.codec()`, it has **zero compile-time or hard runtime dependency** on Create or Mekanism, automatically reflects datapack overrides, NeoForge conditions, and KubeJS/CraftTweaker mutations, and yields canonical fields:
     - Create `ProcessingRecipe`: `ingredients` (`Ingredient` & `SizedFluidIngredient`), `results` (`ProcessingOutput` item/count/chance & `FluidStack`), `heat_requirement`, `processing_time`.
     - Mekanism `MekanismRecipe`: `item_input` (NeoForge `SizedIngredient` count + ingredient), `chemical_input` (`amount` + tag/chemical), `output` (`ItemStack` id + count), `per_tick_usage`.
  3. **Structured Normalization & Honest `missingFields` / `RecipeSupportLevel`**:
     - Resolve `TagKey<Item>` alternatives and stack counts (`SizedIngredient` count or repeated `Ingredient` slots; never silently flatten count `>1` to `1`).
     - Emit explicit `missingFields` / `unsupportedMechanics` whenever an expected schema aspect is absent, unencodable, or partial (e.g., if `Recipe.CODEC` fails for a decode-only third-party serializer, fall back to `getResultItem()` + `getIngredients()` + optional soft-reflected mod adapters, recording what remained unknown).
     - Preserve `RecipePackProvenance` (`vanilla`, `mod:...`, `datapack:...`) and generation invalidation on reload (`ServerStartedEvent`, `TagsUpdatedEvent`, `OnDatapackSyncEvent`).
- **Pros**:
  - 100% common-safe (`Dist.DEDICATED_SERVER`, integrated server, headless `GameTestServer`); zero `net.minecraft.client.*` imports.
  - Pure Java 21, zero external service/Node/Python, zero third-party mod code copied.
  - Works even when JEI/EMI/REI/McInsight are uninstalled; optional viewer/mod adapters remain strictly additive.
- **Risks / Edge Cases**:
  - Some modded `RecipeSerializer`s might have decode-only or throwing `encodeStart` implementations, or multi-step/synthetic types (e.g., potion mixing, brewing, dynamic NBT upgrades). Handled cleanly by falling back to `getResultItem()`/`getIngredients()` + optional per-mod adapter + explicit `missingFields`.

### Path B (NOT RECOMMENDED AS PRIMARY): Client-Only JEI Runtime API (`IJeiRuntime` / `IRecipeManager` / `IRecipeLookup`)
- **How it works**: Register a `@JeiPlugin`, capture `IJeiRuntime` on `onRuntimeAvailable` / `onRuntimeUnavailable`, query `IRecipeManager.createRecipeLookup(RecipeType)` + `getRecipeIngredients(category, recipe)`.
- **Verified Blockers (`jei-1.21.1-neoforge-19.76.1.484.jar`)**:
  - `JustEnoughItems` constructor gates `JustEnoughItemsClientSafeRunner.registerClient()` behind `if (dist.isClient())`. `JustEnoughItemsClient` registers `RecipesUpdatedEvent` and `RegisterClientReloadListenersEvent` **only on client**.
  - **Completely unavailable** on `Dist.DEDICATED_SERVER` and headless `runGameTestServer` (violates Aria's server-thread capture contract in `GameEventCapture` / `RuntimeRegistryAndRecipeCapture`).
  - Fails completely when JEI is missing from a modpack.
  - JEI's `IRecipeCategory` / `IIngredientSupplier` exposes visual slot roles (`INPUT`, `OUTPUT`, `CATALYST`, `RENDER_ONLY`) for GUI rendering, losing non-slot semantics like `heat_requirement: "heated"` (`create:mixing/brass_ingot`) or `per_tick_usage: false` (`mekanism:metallurgic_infusing/alloy/infused`) unless unwrapping the underlying recipe object `T` anyway.
- **Role**: Useful only as an optional client-side supplement (audited by `@viewers`), never as the primary server/common extraction path.

### Path C (REJECTED): McInsight (`0.1.0-beta.5`) Java Bridge (HTTP Loopback or In-Process Call)
- **How it works**: Call McInsight's `InsightHttpServer` (`127.0.0.1:25580-25599`) or reflect into `net.minetake.mcinsight.recipe.RecipeCollector`.
- **Verified Blockers (`mcinsight-neoforge-1.21.1-0.1.0-beta.5.jar` & `gametest_report.json`)**:
  - `McInsightCommon.initClient()` starts `InsightHttpServer`; `initServer()` does **not** (`http_port_listening_on_dedicated_server: false` in `gametest_report.json`).
  - Adds a hard optional-mod dependency on McInsight (unavailable if player does not install McInsight) and cannot be copied/vendored into Aria without violating project non-copy rules.
  - Bytecode inspection of `RecipeEncoding.encode(...)` confirms McInsight's own server recipe path uses `Versioned.recipeCodec()` -> `Codec.encodeStart(...)` (`Recipe.CODEC`) — so Path A achieves the exact same live-codec extraction natively inside Aria with zero external mod dependency or client-only limitation.

### Comparison Matrix

| Criterion | **Path A: Common `RecipeManager` + `isSpecial()` Fix + `Recipe.CODEC` + Optional Adapters** | Path B: Client-Only JEI Runtime API | Path C: McInsight Java Bridge |
|---|---|---|---|
| **Runs on Dedicated Server & Headless GameTest** | **Yes** (100% common-safe) | **No** (`Dist.CLIENT` only) | **No** (HTTP server client-only; requires McInsight mod) |
| **Pure Java / Zero Hard Mod Deps** | **Yes** | No (requires JEI on client) | No (requires McInsight mod) |
| **`create:mixing/brass_ingot` Fields** | ID, tag inputs + counts, item output x2, `heat_requirement=heated`, `source` | Client slots/items only; `heat_requirement` not structured in JEI slot model | Uses `Recipe.CODEC` internally (same mechanism as Path A, behind mod dep) |
| **`mekanism:metallurgic_infusing/alloy/infused` Fields** | ID, `item_input` + count (`SizedIngredient`), `chemical_input` (`10` `#mekanism:redstone`), output x1, `per_tick_usage=false` | Client slots/ingredients only (`JEI` chemical ingredient helper); misses `per_tick_usage` | Uses `Recipe.CODEC` / viewer bridges behind mod dep |
| **Reload & Datapack Provenance** | Native (`RecipeManager` + `ResourceManager` generation swap) | Client `RecipesUpdatedEvent` only; loses server pack provenance | Own `GenerationalCache`, client/server split |
| **Missing Optional Dep Behavior** | **Graceful**: core MC `Recipe.CODEC` + `getResultItem`/`getIngredients` always work; optional adapters disabled cleanly with `missingFields` | **Total loss** if JEI absent or on server | **Total loss** if McInsight absent |
| **Maintenance Cost** | **Low** (one generic MC `Recipe.CODEC` + JSON schema normalizer + small optional adapters) | Medium-High (JEI version coupling + client-server sync) | High (external mod coupling + HTTP/reflection fragility) |

**Recommendation**: Adopt **Path A** as the primary PoC path.

---

## 4. Standalone PoC Project Layout in `/home/wangziyi_google_com/B-Compatibility/scratch/probe/`

```text
/home/wangziyi_google_com/B-Compatibility/scratch/probe/
├── build.sh                                  # Compiles & runs JUnit 5 tests using JDK 21 + read-only cached jars (zero writes to ~/.gradle or aria/)
├── README.md                                 # Reproducible commands & offline fixture boundary notes
├── fixtures/
│   ├── create_mixing_brass_ingot.json        # Exact copy of Create 6.0.10 data/create/recipe/mixing/brass_ingot.json
│   ├── create_crushing_raw_copper.json       # Loaded chance-output probe (75% experience_nugget; unconditional vs raw_nickel which is neoforge:not(tag_empty) filtered)
│   └── mekanism_metallurgic_alloy_infused.json # Exact copy of Mekanism 10.7.19 data/mekanism/recipe/metallurgic_infusing/alloy/infused.json
├── src/
│   ├── main/java/com/aria/probe/
│   │   ├── ProbeModels.java                  # ProbeRecipeResult (id, type, source, supportLevel, inputs, outputs, extraMechanics, missingFields)
│   │   ├── OptionalModAdapter.java           # Soft optional-dep adapter interface + reflective Create/Mekanism probe (cleanly disabled when absent)
│   │   ├── CodecRecipeSchemaExtractor.java   # Normalizes Recipe.CODEC JSON (ingredients, SizedIngredient counts, results+chance, fluid/chemical/heat/per_tick)
│   │   └── PathARecipeProbe.java             # Common-safe RecipeManager extractor (isSpecial() fix + Recipe.CODEC + fallback + ResourceManager provenance)
│   └── test/java/com/aria/probe/
│       ├── ProbeJUnitRunner.java             # Minimal main() invoking JUnit Platform Launcher (since junit-platform-console-standalone is not cached)
│       ├── ProbeTestFixtures.java            # Real MC Bootstrap.bootStrap(), RegistryAccess, RecipeManager, test/offline serializers, StubResourceManager
│       └── PathARecipeProbeTest.java         # Verifies all required assertions below
└── build/                                    # Compiled classes & machine-readable test/probe output JSON
```

### Verification Plan for Phase 2 (`PathARecipeProbeTest`)

1. **`create:mixing/brass_ingot` (Primary Sample)**:
   - Verifies non-`CustomRecipe` with `isSpecial() == true` is **not** discarded.
   - Outputs `id = "create:mixing/brass_ingot"`, inputs (`#c:ingots/copper` x1, `#c:ingots/zinc` x1 with resolved tag alternatives), outputs (`create:brass_ingot` x2), `heat_requirement = "heated"`, `source` (`mod:mod/create` / `datapack:...`), and explicit `missingFields` (e.g., `kinetic_rpm_or_su_unspecified_in_recipe_json` / empty if schema fields all captured vs machine metadata noted).
2. **`mekanism:metallurgic_infusing/alloy/infused` (Secondary Sample)**:
   - Verifies extraction even when `Recipe.getIngredients()` returns empty `NonNullList`.
   - Outputs `id = "mekanism:metallurgic_infusing/alloy/infused"`, `item_input` (`#c:ingots/copper` x1), `chemical_input` (`#mekanism:redstone` amount `10`), output (`mekanism:alloy_infused` x1), `per_tick_usage = false`, `source`, and explicit `missingFields`.
3. **Optional Dependency Present vs Missing**:
   - **Present**: Both `Recipe.CODEC` (with registered serializer) and `OptionalModAdapter` enabled -> full structured extraction (`PARTIAL` with exact ingredients, counts, outputs, mechanics, and only non-recipe machine gaps in `missingFields`).
   - **Missing / Fallback**: Simulate optional mod adapter absent + unencodable `RecipeSerializer` -> **zero crash / zero `NoClassDefFoundError`**, gracefully falls back to `getResultItem()` + `getIngredients()` and records exact `missingFields` (`["codec_unavailable_or_failed", "inputs_unextractable_without_codec_or_adapter"]` for Mekanism-like custom-input recipes, vs `["heat_requirement", "fluid_mechanics"]` for Create-like fallback).
4. **Genuine Dynamic Recipe Preservation**:
   - `minecraft:armor_dye` (`ArmorDyeRecipe instanceof CustomRecipe`) remains `UNSUPPORTED` with `dynamic_output = true` and `dynamic_special_crafting` (no false regression).
5. **Reload & Provenance Lifecycle (Gen 1 -> Gen 2)**:
   - Reloading `RecipeManager` + `ResourceManager` with a datapack override (`file/test_pack` changing `create:mixing/brass_ingot` output count or ingredients), a new recipe, and a removed recipe bumps generation, updates `source` to `datapack:file/test_pack`, and removes deleted recipes.

---

## 5. Questions / Confirmation Requested from `@coordinator`

1. **Path Confirmation**: Approve **Path A** (`RecipeManager` + `isSpecial()` fix + `Recipe.CODEC` structured extraction + optional zero-hard-dep adapters) as the PoC path to build and verify in `scratch/probe/`.
2. **Standalone Build Mechanism**: Confirm using `javac` + `junit-platform-launcher` in `scratch/probe/build.sh` against `/home/wangziyi_google_com/aria/.tools/jdk-21` and read-only cached NeoForge 1.21.1 / JUnit 5.10.3 JARs (avoiding writes to `~/.gradle` or duplicating multi-GB caches into `scratch/probe/.gradle`).
3. **Additional Secondary Check**: Confirm whether to also include `create:crushing/raw_copper` (unconditional in the 22-mod baseline, verifying `chance: 0.75` secondary output extraction, unlike condition-gated `create:crushing/raw_nickel`) as an extra test case alongside `create:mixing/brass_ingot` and `mekanism:metallurgic_infusing/alloy/infused`.
