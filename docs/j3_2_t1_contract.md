# Aria J3.2-T1 Contract — Native Recipe Compatibility Expansion & Knowledge Integration (`v1.5.2-java-j3.2-t1`)

- **Status**: **FROZEN FOR J3.2-T1** (extends [docs/j3_contract.md](file:///home/wangziyi_google_com/aria/docs/j3_contract.md) `v1.5.1-java-j3.1` backward-compatibly).
- **Selected Architecture (Path A)**: Native MC 1.21.1 + NeoForge 21.1.268 `RecipeManager` + corrected `isSpecial()` filtering + registry-aware `Recipe.CODEC` bounded structured extraction + zero mandatory third-party mod dependencies.
- **Applies To**: Branch `b-compatibility/j3.2-t1` (Coordinator + Workers `codec`, `machines-t1`, `integration`, `qa`).

---

## 1. Non-Negotiable Scope & Preservation Guarantees

1. **Zero Mandatory Third-Party Mod Dependencies**: `mod/build.gradle` and `neoforge.mods.toml` MUST NOT require Create, Mekanism, Farmer's Delight, JEI, EMI, REI, or McInsight at compile time or runtime.
2. **Preserve All J1 / J2 / J3 / J3.1 Fixes**:
   - `P1-001` (`DinicMaxFlow` overlapping item allocation over consumable physical inventory pools — never double-count items).
   - `P1-002` (`resolveCompleteTagMembership` unbounded local tag resolution; resolved empty tag vs unresolved/incomplete tag; 128 model display cap & 4096 non-tag cap).
   - `P2-001` (stack-level `inspectInventoryForItems` + `serializeContainer` wire projection omitting unrelated chest contents).
   - `P2-002` (generation-fenced async indexing `requestedGeneration > publishedGeneration -> INCOMPLETE`, clean `server_stopping` invalidation).
   - Strict `PRESENT` / `EMPTY` / `UNKNOWN`, historical chest isolation, save/player isolation, hidden progression & unopened loot container filtering, loopback binding, zero background cloud calls.
3. **Six-Concept Separation (Phase 6)**:
   The knowledge system MUST NEVER conflate or infer later conditions solely from earlier ones:
   1. Recipe structure is known (`supportLevel` + `processMetadata`).
   2. Required ingredients are known (`inputs`, distinguishing consumable items vs tools/catalysts vs fluids vs chemicals vs custom unsupported).
   3. Required processing conditions are known (`heatRequirement`, `processingTimeTicks`, `perTickConsumption`, `stageCount`/`loops`, `knownRequirements`, explicit `unknownRequirements`).
   4. Player currently possesses physical items (`shortfalls` / `relevantItemCounts` for verified consumable item stacks; fluid/chemical tanks and machine energy remain `UNKNOWN`).
   5. Player currently owns a usable machine (**always `UNKNOWN`** in J3.2-T1 — world/machine inventory & multiblock scanning belongs to future milestones).
   6. Player can actually execute the recipe (**never inferred `true` from structure + items** for machine/process recipes).

---

## 2. Backward-Compatible Protocol Additions (`com.aria.companion.protocol.*`)

### 2.1 `RecipeIngredientSpec`
Original 8-argument constructor remains valid (defaults `exactAmount=max(1,count)`, `unit="item"`, `ingredientRole="CONSUMABLE"`, `perTickUsage=false`).
Added fields & constants:
- `kind`: preserves `ITEM`, `TAG`, `ALTERNATIVES`, `EMPTY`, `CUSTOM_UNSUPPORTED`; adds **`FLUID`**, **`CHEMICAL`**.
- `long exactAmount`: un-clamped quantity (`1..1_000_000_000`) for fluids/chemicals (`> 999 mB` never truncated to `999`).
- `String unit`: `"item"` or `"mb"`.
- `String ingredientRole`: `"CONSUMABLE"` (default), **`"CATALYST"`** (kept unconsumed item/mold e.g. Create Deploying `keep_held_item`), **`"TOOL"`** (non-consumed tool e.g. FD Cutting Board `#c:tools/knife`).
- `boolean perTickUsage`: `true` when fluid/chemical consumption rate is per tick (`Mekanism` `per_tick_usage`), `false` when per-operation or non-applicable.

### 2.2 `RecipeOutputSpec`
Original 5-argument constructor remains valid (defaults `resourceKind=dynamic?"DYNAMIC":"ITEM"`, `amount=dynamic?0:count`, `unit=dynamic?"":"item"`, `chance=dynamic?0:1.0`, `probabilityKind=dynamic?"UNKNOWN":"GUARANTEED"`).
Added fields & constants:
- `String resourceKind`: `ITEM`, **`FLUID`**, **`CHEMICAL`**, `DYNAMIC`.
- `long amount`: exact output count or mB (`1..1_000_000_000`).
- `String unit`: `"item"`, `"mb"`, or `""`.
- `double chance`: `[0.0, 1.0]` probability or normalized weight.
- `String probabilityKind`: `GUARANTEED` (`chance >= 0.9999`), **`CHANCE`** (independent per-roll output), **`WEIGHTED_RESULT`** (normalized mutually exclusive pool e.g. Create `sequenced_assembly` `weight / sum(weights)`), `UNKNOWN`.

### 2.3 `RecipeStageSpec` & `RecipeProcessMetadata`
Attached to `RecipeRecord` (`serializerId`, `processMetadata`; original 11-argument `RecipeRecord` constructor preserved).
- `RecipeStageSpec`: `(stepIndex, stepType, transitionalItemId, inputs, heatRequirement, processingTimeTicks, stageNotes)` capped at 16 stages / 8 inputs per stage.
- `RecipeProcessMetadata`: `(extractionMethod, machineCategory, processingTimeTicks, heatRequirement, perTickConsumption, stageCount, loops, stages, knownRequirements, unknownRequirements)`.
  - `heatRequirement`: `""`, `"NONE"`, `"HEATED"`, `"SUPERHEATED"`, `"HEAT_SOURCE_REQUIRED"`.
  - Multi-stage recipes (`SequencedAssemblyRecipe`) MUST NOT be flattened into 1 crafting step: preserve `loops`, `stageCount`, ordered `stages`, and `transitionalItemId`.

---

## 3. Classification & Disambiguation Rules

1. **`isSpecial()` Filtering Policy (`RecipeFilterPolicy`)**:
   - `UNSUPPORTED`: `CustomRecipe`, `SmithingTrimRecipe`, `isVanillaType && recipe.isSpecial()` (protects `minecraft:crafting_special_*`, `minecraft:crafting_special_mapextending`, AND all 6 `apotheosis` `minecraft:smithing` NBT-mutating recipes), dynamic/null/empty-output recipes with no valid item/fluid/chemical outputs, or unverified opaque custom serializers (e.g. `apotheosis:*`, `apothic_*:*` unless deterministically verified).
   - `PARTIAL`: All verified modded machine recipes (`create:*`, `mekanism:*`, `farmersdelight:cutting`, `farmersdelight:cooking`, plus `minecraft:crafting` recipes with enumerable partial inputs/`custom_ingredient:*` caveats). Modded machine recipes MUST remain `PARTIAL` (never `SUPPORTED`) whenever machine placement, rotational SU/RPM, FE/t rate, side config, multiblock state, burner fuel, or durability remains unverified.
   - `SUPPORTED`: Only deterministic vanilla `crafting` / `smelting` / `blasting` / `smoking` / `campfire_cooking` / `stonecutting` / `smithing_transform` with complete item inputs and deterministic output.
   - `PARTIAL` and `SUPPORTED` MUST NEVER be merged in metrics or coverage reports.

2. **Fluid vs. Chemical Disambiguation & No-`toString()` Rule**:
   - NEVER classify a stack as `FLUID` merely because JSON has `"amount"` and `"id"` fields (fixes PoC bug).
   - Use serializer/recipe-type/field-name context:
     - Chemical fields/serializers: `chemical_input`, `left_chemical_input`, `right_chemical_input`, `chemical_output`, `left_chemical_output`, `right_chemical_output`, `chemical`, Mekanism `metallurgic_infusing` / `injecting` / `purifying` / `compressing` / `chemical_conversion` / `oxidizing` / `dissolution` / `washing` / `crystallizing` / `chemical_infusing` / `rotary` (`chemical_input`/`chemical_output`) / `activating` / `centrifuging` / `reaction` (`gas_input`/`chemical_input`/`chemical_output`) / `pigment_*` / `painting` / `nucleosynthesizing`.
     - Fluid fields/serializers: Create `fluid` / `fluid_tag` / `fluid_ingredient` inside `ingredients` / `results` (`fluid_stack` / `id`+`amount` in Create fluid entries), Mekanism `fluid_input` (`dissolution`? No — dissolution has `fluid_input`? Wait: `washing`, `reaction`, `rotary` `fluid_input`/`fluid_output`, `evaporating`, `separating` `fluid_input` -> `left_chemical_output` + `right_chemical_output`!).
   - NEVER rely on `Ingredient.toString()` or `ChemicalStackIngredient.toString()` as authoritative structured data.

3. **DataComponents, Bounds & Failure Isolation**:
   - Preserve output & input `DataComponents` (via runtime `ItemStack` `SnapshotCapture.summarizeStackComponentsForRecipe` supplemented by Codec JSON `components` when present).
   - Bound recursion depth (`<= 12`), JSON collection scans (`<= 256` entries), alternatives (`<= 128` tags / `<= 4096` exact), stages (`<= 16`), serialized payload size (`OpenAiCompatibleCloudProvider.MAX_KNOWLEDGE_EVIDENCE_BYTES = 18432 B`), and per-recipe exception isolation (one failing recipe never aborts `RuntimeRegistryAndRecipeCapture`).

---

## 4. Frozen Java SPI & Worker Ownership

| Role | Exclusive Files | Consumes |
|---|---|---|
| **Lead** | `protocol/*`, `docs/*`, `providers/*`, `McRegistrationHooks.java`, `mod/src/gametest/*`, `STATUS.md`, `reports/*` | All |
| **`codec`** | `game/recipe/RecipeFilterPolicy.java`, `game/recipe/BoundedRecipeCodecExtractor.java`, `test/.../game/recipe/RecipeFilterAndCodecExtractorTest.java` | `protocol/*`, `EncodedRecipeEnvelope`, `InterpretedRecipeSchema` |
| **`machines-t1`** | `game/recipe/mods/{CreateRecipeInterpreter,MekanismRecipeInterpreter,FarmersDelightRecipeInterpreter,ModRecipeInterpreters}.java`, `test/.../mods/ModRecipeInterpretersTest.java` | `protocol/*`, `EncodedRecipeEnvelope`, `InterpretedRecipeSchema`, `ModRecipeSchemaInterpreter`, `BoundedRecipeCodecExtractor` helpers |
| **`integration`** | `game/RuntimeRegistryAndRecipeCapture.java`, `tools/{LocalModpackKnowledgeService,DefaultTurnEvidenceProvider,QuestionAnalyzer,QuestionAnalysis}.java`, existing L1 test files in those two packages | `RecipeFilterPolicy`, `BoundedRecipeCodecExtractor`, `ModRecipeInterpreters`, `protocol/*` |
| **`qa`** | `test/.../qa/J3_2_T1BlackBoxAndRegressionTest.java`, `qa/j3_2_t1_verification.md` | Public APIs & runtime/provider boundaries only (ZERO edits to `mod/src/main/**`) |

Workers MUST NOT edit files outside their assigned scope and MUST NOT spawn child agents.
