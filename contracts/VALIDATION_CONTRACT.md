# Aria Automated Validation & Testing Contract (v1.1.0-additive)

All schema additions are strictly backward-compatible with contract `v1.0.0` (optional fields with safe defaults; `schema_version` remains `"1.0.0"`).

## 1. Exclusive File Ownership (Swarm Concurrency Guard)

| Owner | Exclusive Paths | Prohibited Edits |
|---|---|---|
| **Coordinator** | `contracts/`, `backend/aria/shared/`, `mod/src/main/java/com/aria/companion/protocol/`, `STATUS.md`, `README.md`, `TESTING.md`, `scripts/run_tests.*`, `.gitignore` | Worker test/implementation paths unless resolving cross-module conflicts after review |
| **`@core`** | `backend/aria/runtime/loop.py`, `backend/aria/tools/snapshot_fallback.py`, `backend/aria/tools/registry.py`, `backend/aria/tools/mcinsight_adapter.py`, `mod/src/main/java/com/aria/companion/game/SnapshotCapture.java`, `backend/tests/fidelity/`, `mod/src/test/java/com/aria/companion/fidelity/`, `reports/core_fidelity.md` | `mod/build.gradle`, `eval/`, `qa/verification/`, `STATUS.md` |
| **`@gametest`** | `mod/build.gradle`, `mod/gradle.properties`, `mod/src/gametest/`, `mod/src/main/java/com/aria/companion/gametest/`, `scripts/setup_gametest_mods.py`, `reports/gametest/` | `backend/aria/`, `SnapshotCapture.java` (coordinate changes with `@core` via board!), `eval/`, `STATUS.md` |
| **`@evaluation`** | `eval/`, `reports/evaluation/` | `backend/aria/`, `mod/`, `qa/verification/`, `STATUS.md` |
| **`@verifier`** | `qa/verification/`, `reports/verification/` | NEVER edits production features of `@core`, `@gametest`, or `@evaluation` |

**Gradle Build Serialization Rule**:
- `@gametest` owns `mod/build.gradle` and runs `./gradlew runGameTestServer` / `./gradlew test`.
- `@core` should coordinate on the swarm board before invoking `./gradlew` (or pass `--project-cache-dir` / compile read-only) so two workers never contend on `mod/build/` or Gradle locks simultaneously.
- Always invoke Gradle with `JAVA_HOME=$PWD/.tools/jdk-21` (Temurin JDK 21.0.13.1+2) and verify `javac` release 21.

## 2. Canonical Item Component & Outbound Context Contract

### 2.1 `EquipmentSummary.accessories` (Additive)
- `EquipmentSummary.accessories: list[ItemStackSummary]` (Java `List<ItemStackSummary> accessories`, default empty list, max 32).
- Populated from Curios accessory slots via safe optional integration when Curios is loaded; each item sets `components["curio_slot"] = "<slot_id>"`. When Curios is not installed, `accessories` is `[]` and `WorldSnapshot.unknown_fields` includes `"curios_not_installed"` (or `"curios_unavailable"` on reflection failure).

### 2.2 Canonical Safe Bounded `ItemStackSummary.components` Keys
Do NOT serialize arbitrary unbounded NBT. Extract only compact, gameplay-relevant, sanitized fields:
- `attribute_modifiers`: `list[{attribute: str, amount: float, operation: str, slot: str}]` (max 16)
- `potion`: `{potion_id: str, effects: list[{effect_id: str, amplifier: int, duration_ticks: int}]}`
- `food`: `{nutrition: int, saturation: float, effects: list[str]}`
- `unbreakable`: `bool`
- `rarity`: `str` (`"common" | "uncommon" | "rare" | "epic"`)
- `has_custom_name`: `bool`
- `lore`: `list[str]` (sanitized, max 6 lines, max 100 chars each)
- `custom_effects`: `list[str]` (max 12; e.g. suspicious stew, ominous bottle, tipped arrow, modded effect summaries)
- `container_summary`: `{occupied_slots: int, total_items: int, sample_items: list[str]}` (for shulker boxes/bundles, max 8 sample item IDs)
- `curio_slot`: `str` (when equipped in a Curios slot)
- `custom_component_keys`: `list[str]` (sorted bounded list up to 16 of non-vanilla `DataComponentType` ResourceLocations)
- `custom_data_keys`: `list[str]` (sorted bounded list up to 12 of keys inside `minecraft:custom_data`, values NOT dumped)
- `untrusted_book`: `bool` (book body NEVER copied directly into prompt)
- `components_omitted_count`: `int` (set > 0 when additional components existed beyond safe cap)

### 2.3 Compact Outbound Context & Completeness Guarantee (`backend/aria/runtime/loop.py`)
1. **No silent 24-item truncation**: Full player inventory (at least 36+ distinct items, up to 64 compact entries in normal budget) MUST appear in the initial outbound model context using compact item representations (omitting null/default/empty fields like `damage: 0`, `enchantments: []`, `components: {}` while PRESERVING non-empty `components`, `enchantments`, `damage/max_damage`, `display_name`, `item_id`, `count`).
2. **Distinguish identical registry IDs with different components**: Two stacks with identical `item_id` (e.g. two `minecraft:potion` or two modded gems/swords) MUST remain distinct entries with their differentiating compact components intact.
3. **Explicit incompleteness metadata**: Whenever `max_context_chars` forces trimming of inventory, containers, trades, or components, the outbound context MUST include an explicit `completeness` block:
   ```json
   {
     "inventory_total": 48,
     "inventory_shown": 36,
     "inventory_truncated": true,
     "containers_total": 10,
     "containers_shown": 4,
     "truncated_sections": ["inventory", "observed_containers"],
     "inspection_hint": "Call inspect_inventory or inspect_item for omitted items/components."
   }
   ```
4. **On-demand inspection tool**: Add `inspect_item` to `AriaToolRegistry` (read-only, filters carried inventory, equipment, accessories, and observed containers by `item_id`, `display_name`, `slot`, or `index` and returns full sanitized components + explicit completeness/source status).

## 3. L3 GameTest Machine-Readable Report Contract (`reports/gametest/`)

Files:
- `reports/gametest/gametest_report.json`
- `reports/gametest/gametest_report.csv`
- `reports/gametest/summary.md`

Required top-level JSON fields:
- `execution_mode`: `"real_minecraft_gametest"` (NEVER mix synthetic fixture counts into this!)
- `minecraft_version`, `neoforge_version`, `java_version`, `javac_version`, `timestamp_utc`
- `loaded_mods`: list of `{mod_id, name, version, license, source}` actually loaded in the GameTest JVM
- `unavailable_or_skipped_mods`: list of `{mod_id, reason}` for any requested mod not loaded
- `mcinsight_status`: `{available, verified_in_gametest, detail}`
- `denominators`: explicit definition of every metric denominator (`registered_items_total`, `applicable_durability_items`, `applicable_attribute_items`, `applicable_recipe_items`, etc.)
- `summary`: `{total_registered_items, successfully_tested_items, unsupported_items, failed_item_ids, recognition_coverage, attribute_coverage, recipe_coverage, serialization_failures, failure_categories}`
- `per_mod_breakdown`: map from `mod_id` -> per-mod metrics using the same fields

## 4. L4 Behavioral Evaluation Contract (`eval/` & `reports/evaluation/`)

Files:
- `eval/datasets/scenarios_v1.json` (>= 50 diverse scenarios across all 20 required categories, including multi-turn & counterfactual pairs sharing identical pack rules)
- `reports/evaluation/eval_report.json`, `reports/evaluation/eval_report.csv`, `reports/evaluation/summary.md`

Required dataset scenario fields:
`scenario_id`, `category`, `title`, `pack_id`, `counterfactual_group`, `world_snapshot`, `available_tools_and_evidence`, `adventure_history`, `player_preferences`, `conversation_history`, `turns`, `expected_factual_constraints`, `acceptable_recommendations`, `prohibited_unsupported_claims`, `rubric`.

Required honesty invariant:
- Never invoke paid APIs without explicit opt-in (`--live` + API key).
- Reports generated with `--dry-run` or fake/mock providers MUST set `"is_real_model_evaluation": false`, `"evaluation_mode": "offline_dry_run"`, and NEVER present mock outputs as real LLM intelligence benchmarks.
