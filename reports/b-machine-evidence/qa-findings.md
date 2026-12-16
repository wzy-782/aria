# B-Group Machine Evidence Independent QA Findings

- **Role / Agent**: `qa-evidence`
- **Branch**: `b-compatibility/machine-evidence`
- **Exclusive QA Artifacts**:
  - [MachineEvidenceBlackBoxTest.java](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/MachineEvidenceBlackBoxTest.java)
  - [qa-findings.md](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/qa-findings.md)
- **Boundary Compliance**: Zero edits to `mod/src/main/**`, existing tests (`J3_2_T1BlackBoxAndRegressionTest.java`, `ModRecipeInterpretersTest.java`, etc.), `reports/gametest/*`, or `STATUS.md`. All runs used `env -u ARIA_LLM_API_KEY`, Java `21.0.13.1+2-LTS`, and local `127.0.0.1` mock HTTP (`HttpServer`); legacy port `8765` remained closed (`PORT_8765_CLOSED`).
- **Overall QA Disposition (Current Snapshot)**: **CONDITIONAL / OPEN DEFECT (`BUG-ME-001`) + CONTRACT GAPS (`GAP-ME-001..003`)** — 301 / 302 JUnit tests pass across 33 classes (including 296/296 existing & interpreter tests and 5/6 `MachineEvidenceBlackBoxTest` scenarios); 1 test (`test02`) legitimately fails on an observed production bug in `DefaultTurnEvidenceProvider.resolveProcessHeating` where `heat_requirement="UNKNOWN"` is reported in `context_notices` as `NONE`.

---

## 1. Executed Commands & Results (Re-verified After Final `ModMachineConfigProbe.java` Fix)

1. **Full JUnit Suite (All 33 Test Classes, Post-`ModMachineConfigProbe.java` `IMekanismConfig.isLoaded()` Fix)**:
   ```bash
   cd /home/wangziyi_google_com/aria/mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --console=plain --no-daemon
   ```
   - Result: **`33` test classes, `302` tests run, `301` passed, `1` failed (`MachineEvidenceBlackBoxTest.test02` line 569 — active `BUG-ME-001` defect catcher), `0` errors, `0` skipped**.
   - Key passing suites verified after the final `ModMachineConfigProbe.java` edit:
     - `MachineEvidenceBlackBoxTest`: `5/6` passed (`test01`, `test03`, `test04`, `test05`, `test06` passed; `test02` failed at `:569` on `BUG-ME-001`)
     - `CreateMachineEvidenceTest`: `5/5` passed
     - `MekanismMachineEvidenceTest`: `5/5` passed
     - `ModRecipeInterpretersTest`: `16/16` passed
     - `RecipeFilterAndCodecExtractorTest`: `10/10` passed
     - `RuntimeRegistryAndRecipeCaptureTest`: `10/10` passed
     - `J3_2_T1BlackBoxAndRegressionTest`: `27/27` passed
2. **Static Isolation, JAR Bytecode & Legacy Port Check**:
   - `grep` over `protocol/`, `game/`, `tools/`, `inventory/`, `providers/`, `runtime/`, `bridge/`: zero compile-time third-party (`com.simibubi`, `mekanism.`, `vectorwing.`) imports (`ModMachineConfigProbe` uses reflective `Class.forName` inside `try/catch`); zero `net.minecraft.client.*` imports outside `McClientHooks.java` and `AriaCompanionClientRenderer.java`.
   - `javap -v` on `ModMachineConfigProbe.class`, `MachineRuleConfigSnapshot.class`, `CreateRecipeInterpreter.class`, and `MekanismRecipeInterpreter.class` extracted from `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` (`727,582` B, SHA-256 `663ee378c5e736d746e7aca677f57124528b52630f5a8f41360a3aa8c8811396`, `248` entries / `223` classes): `119` `CONSTANT_Class` entries, **`0`** direct third-party or client class references; `META-INF/neoforge.mods.toml` declares only `neoforge` and `minecraft`.
   - `127.0.0.1:8765`: `PORT_8765_CLOSED`.

---

## 2. Observed Bug (`BUG-ME-001`)

### `BUG-ME-001`: `DefaultTurnEvidenceProvider.resolveProcessHeating` misreports `heat_requirement="UNKNOWN"` as `NONE` in `context_notices`
- **Reproduced in**: `MachineEvidenceBlackBoxTest.test02_normalVsDiagnosisWireVisibilityAndHeatCounterexamples()` (`MachineEvidenceBlackBoxTest.java:569`).
- **Observed HTTP Wire Evidence (`QA_WIRE_AUDIT`)**:
  - Query: `"Does qa_machine_evidence:generic_malformed_heat require heating?"`
  - `recipes[0].process_metadata`:
    `{"extraction_method":"CODEC_JSON","machine_category":"generic_heated","heat_requirement":"UNKNOWN","unknown_requirements":["machine_placement_and_runtime_state","unrecognized_heat_requirement"]}`
  - `context_notices` actually sent over HTTP:
    `["已检索配方的热源需求为 NONE（配方结构未要求额外加热条件）。"]`
- **Root Cause** ([DefaultTurnEvidenceProvider.java#L341-L380](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/tools/DefaultTurnEvidenceProvider.java#L341-L380)):
  - `RuntimeRegistryAndRecipeCapture.extractSanitizedHeatRequirement` normalizes unrecognized `heat_requirement` values to `"UNKNOWN"` and adds `"unrecognized_heat_requirement"` to `unknownRequirements` with `extractionMethod="CODEC_JSON"`.
  - `DefaultTurnEvidenceProvider.resolveProcessHeating` only sets `anyUnknownHeat = true` for `METHOD_FALLBACK_MIXED`, `METHOD_UNSUPPORTED_SCHEMA`, or `meta.unknownRequirements().contains("heat_requirement")`. It neither checks `"UNKNOWN".equals(meta.heatRequirement())` nor `"unrecognized_heat_requirement"`, so it falls through to the `NONE` notice branch.
- **Suggested Coordinator Action**: Update `resolveProcessHeating` in `DefaultTurnEvidenceProvider.java` to also set `anyUnknownHeat = true` when `"UNKNOWN".equalsIgnoreCase(meta.heatRequirement())` or `meta.unknownRequirements().contains("unrecognized_heat_requirement")`.

---

## 3. Observed Wire JSON Contract Gaps (`CRAFTING_RECIPE` vs `RECIPE_DIAGNOSIS`)

The following payloads were captured directly by the local `127.0.0.1` `HttpServer` from `OpenAiCompatibleCloudProvider`:

### A. `create:mixing/brass_ingot`
1. **Normal QA (`CRAFTING_RECIPE`, `"How do I make create:brass_ingot?"`)**:
   - `recipes[0].process_metadata`:
     ```json
     {"extraction_method":"CODEC_JSON","machine_category":"create:mixing","heat_requirement":"HEATED","per_tick_consumption":false,"known_requirements":["heat:HEATED","default_cfg:min_rpm>=30,stress=4su/rpm(min_120su)","rule:heated=kindled_burner_1_below_basin","rule:mixer_2_above_basin(1_air_gap)","recipe:duration_varies_with_rpm"],"unknown_requirements":["kinetic_rpm_su_not_verified","blaze_burner_fuel_and_placement_unverified","next_check:verify_speed>=30rpm_and_su>=120","next_check:mixer_2_above_basin(1gap),kindled_1_below","next_check:basin_slot_tank_space_no_fluid_conflict","player_machine_ownership_unknown"]}
     ```
     (`processing_time_ticks` omitted / `null`).
   - `context_notices`:
     - `"热源条件：HEATED（实时热源/燃料状态为 UNKNOWN）。"`
     - `"机器归属、供电/转速(RPM/SU)、放置拓扑与槽位状态为 UNKNOWN，不能仅凭配方判定可执行。"`
2. **Diagnosis QA (`RECIPE_DIAGNOSIS`, `"Why might create:mixing/brass_ingot not work?"`)**:
   - `recipes[0].process_metadata`: identical 5 `known_requirements` and 6 `unknown_requirements` (all `<= 80` chars, `<= 6` entries).
   - `context_notices`:
     - `"热源条件：HEATED（实时热源/燃料状态为 UNKNOWN）。"`
     - `"Phase6诊断：配方结构与消耗品已校验；机器归属、可执行性与运行时条件（kinetic_rpm_su_not_verified, blaze_burner_fuel_and_placement_unverified, next_check:verify_speed>=30rp…"` *(truncated mid-token at 140 chars)*

### B. `mekanism:metallurgic_infusing/alloy/infused`
1. **Normal QA (`CRAFTING_RECIPE`, `"How do I make mekanism:alloy_infused?"`)**:
   - `recipes[0].process_metadata`:
     ```json
     {"extraction_method":"CODEC_JSON","machine_category":"mekanism:metallurgic_infusing","heat_requirement":"NONE","per_tick_consumption":false,"known_requirements":["default_cfg:pre_upgrade=50J/t(20FE/t,rate=2.5)","recipe:per_tick_chem=false","dual_chem_path:extra_slot_convert_or_infusion_tank"],"unknown_requirements":["fe_energy_supply_and_speed_energy_upgrades_unverified","next_check:infusion_tank_purity_or_dump_conflict","side_config_and_auto_eject_unverified","next_check:side_config_input_extra_output_faces","player_machine_ownership_unknown"]}
     ```
     (`processing_time_ticks` omitted / `null`; no hardcoded `200`).
   - `context_notices`:
     - `"机器归属、供电/转速(RPM/SU)、放置拓扑与槽位状态为 UNKNOWN，不能仅凭配方判定可执行。"`
2. **Diagnosis QA (`RECIPE_DIAGNOSIS`, `"Why might mekanism:metallurgic_infusing/alloy/infused not work?"`)**:
   - `recipes[0].process_metadata`: identical 3 `known_requirements` and 5 `unknown_requirements`.
   - `context_notices`:
     - `"Phase6诊断：配方结构与消耗品已校验；机器归属、可执行性与运行时条件（fe_energy_supply_and_speed_energy_upgrades_unverified, next_check:infusion_tank_purity_or_dump_conflic…"` *(truncated mid-token at 140 chars)*

### C. Contract Gaps to Record in `interface-requests.md`
1. **`GAP-ME-001` (`CRAFTING_RECIPE` / `MACHINE_PROCESSING` `context_notices` sparsity)**:
   - When `includeFullDiagnosis == false` ([DefaultTurnEvidenceProvider.java#L826-L828](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/tools/DefaultTurnEvidenceProvider.java#L826-L828)), `context_notices` never surfaces `known_requirements` (`default_cfg:` / `runtime_cfg:` / `runtime_cfg_override:` / placement rules / `per_tick_chem=false`) or granular `next_check:*` items; it only emits the generic `"机器归属、供电/转速(RPM/SU)..."` notice (even on Mekanism FE machines). Models relying only on `context_notices` instead of reading `recipes[].process_metadata` miss machine-specific rules and next checks.
2. **`GAP-ME-002` (`RECIPE_DIAGNOSIS` 140-char `context_notices` mid-token truncation)**:
   - `DefaultTurnEvidenceProvider` joins all `meta.unknownRequirements()` into a single `"Phase6诊断：..."` string, which exceeds `OpenAiCompatibleCloudProvider.java:1240`'s `140`-char limit per notice (`addStringArrayIfNonEmpty(..., 6, 140)`). On the wire, the tail `next_check:*` items (`mixer_2_above_basin(1gap)`, `basin_slot_tank_space_no_fluid_conflict`, `side_config_input_extra_output_faces`, `player_machine_ownership_unknown`) are truncated away from `context_notices` (though preserved in `recipes[].process_metadata.unknown_requirements`). Moreover, `known_requirements` is still omitted from `RECIPE_DIAGNOSIS` `context_notices`.
3. **`GAP-ME-003` (`RecipeProcessMetadata` field packing & `resolveCraftingOrShortfall` recipe-ID lookup order)**:
   - `RecipeProcessMetadata` has no dedicated `defaultConfigRequirements`, `runtimeConfigRequirements`, or `nextChecks` fields; all provenance prefixes (`default_cfg:`, `runtime_cfg:`, `runtime_cfg_override:`, `rule:`, `recipe:`) and `next_check:*` items share the `6 x 80` char slots of `known_requirements` and `unknown_requirements` (`create:mixing/brass_ingot` already uses `5/6` known and `6/6` unknown).
   - In `DefaultTurnEvidenceProvider.resolveCraftingOrShortfall`, `lookupAndResolvePrimarySubject` runs before `svc.findRecipeById(...)`, unlike `resolveRecipesForProcessQuestion`, which checks `findRecipeById` first.

---

## 4. Scenario Verification Coverage Matrix (`MachineEvidenceBlackBoxTest`)

| Scenario | Verified Behavior on HTTP Wire (`OpenAiCompatibleCloudProvider` -> `MockLlmServer`) | Status |
|---|---|---|
| `test01`: Satisfied vs Missing Zinc/Redstone vs Overlapping `DinicMaxFlow` (`P1-001`) | Satisfied consumables keep `freshness.status != VERIFIED_CURRENT`; `alloy_infused` chemical `#mekanism:redstone` keeps `missing_from_carried=null`, `has_unknown_storage=true`, `note="chemical_tank_unknown:10 mb"`; missing zinc reports `missing_from_carried=1`; `redstone/from_dust` reports `missing_from_carried=1` & `from_enriched` outputs `80 mB`; overlapping `#c:ingots/copper` + `minecraft:copper_ingot` with 1 ingot yields `carried=1, missing=1` (no double-count). | **PASS** |
| `test02`: Normal vs Diagnosis Wire Audit & Heating Counterexamples | Verified `CRAFTING_RECIPE` vs `RECIPE_DIAGNOSIS` vs `MACHINE_PROCESSING` vs `PROCESS_HEATING` (`HEATED`, `SUPERHEATED`, `NONE`, `HEAT_SOURCE_REQUIRED`, `injecting` `per_tick_consumption=true`, Create malformed heat rejection). **Caught `BUG-ME-001`** on generic malformed `heat_requirement="UNKNOWN"` emitting `NONE` notice. | **FAIL (`BUG-ME-001`)** |
| `test03`: Output Counts, DataComponents, Probabilities | `brass_ingot` x2 vs `alloy_infused` x1 (`GUARANTEED`); `crushing/raw_copper` `400t` + `CHANCE` `0.75` (`experience_nugget`); `precision_mechanism` `WEIGHTED_RESULT` `0.80` (`stage_count=3`, `loops=5`); `DataComponentIngredient` rejects Poison potion (`missing=1`) and preserves `components` on wire JSON. | **PASS** |
| `test04`: Catalyst/Tool Non-Depletion, Fluid vs Chemical, Dynamic Specials | `create:deploying` `keep_held_item=true` emits `CATALYST`; `tool_and_consumable_axe` keeps `TOOL` out of Dinic (`tool_not_consumed`); `mekanism:rotary/brine` & `dissolution` keep `FLUID` vs `CHEMICAL` isolated (`1500 mB` / `1000 mB`, zero `toString()` leak); `armor_dye`, `map_extending`, `wild_armor_trim`, `apothic_qa:mystic_altar` remain `UNSUPPORTED`. | **PASS** |
| `test05`: Missing Optional Mods, `P2-002` Async Reload, `P1-002` Big Tags, `P2-001` Isolation | Verified Create/Mekanism/FD classes absent (`ClassNotFoundException`); Create-only/Mekanism-only partial captures degrade to `PARTIAL`; in-flight async rebuild returns `INCOMPLETE`, Gen 2 never overwrites Gen 3, datapack override (`SUPERHEATED`, x4) & bread removal reflect immediately; `server_stopping` invalidation `<200ms`; 300-member `#qa_machine_evidence:big_ingots` tail #299 matched (`missing=0`); empty tag (`0`) vs unresolved tag (`null`, `has_unknown_sources=true`); historical chest (`HISTORICAL_OBSERVATION`), unopened/unauthorized container + `HIDDEN`/`UNKNOWN` progression never leak; mixed chest stack projection strips `diamond` & `Private Notes`. | **PASS** |
| `test06`: Config Provenance (`default_cfg:` vs `runtime_cfg:` vs `runtime_cfg_override:`) | End-to-end wire verification of `MachineRuleConfigSnapshot` defaults (`default_cfg:`), runtime matching defaults (`runtime_cfg:`), and overrides (`runtime_cfg_override:min_rpm>=45,stress=8su/rpm(min_360su)`, `next_check:verify_speed>=45rpm_and_su>=360`, `runtime_cfg_override:pre_upgrade=150J/t(30FE/t,rate=5)`) within `<= 6` / `<= 80` char bounds; verified `create:pressing` does not inherit Mixer `>=30rpm` / Basin rules. | **PASS** |
