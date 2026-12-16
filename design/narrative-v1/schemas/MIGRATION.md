# Narrative Schema Migration Policy (`MIGRATION.md`)

- **Current Frozen Narrative Schema Version**: `1.0.0` (with additive `v1.0.1`–`v1.0.3` refinements; all 12 `*.schema.json` contracts remain 100% backward-compatible with `1.0.0`)
- **Aligned Runtime Contracts**: `v1.0.0` (`contracts/README.md`), `v1.1.0-additive` (`contracts/VALIDATION_CONTRACT.md`), `v1.2.0-additive` (`contracts/LIVE_BENCHMARK_CONTRACT.md` & `character/BEHAVIOR.md`), `v1.3.0-java-j1` (`docs/j1_contract.md` & `docs/java_migration_plan.md`)
- **Owner**: `@systems-designer`
- **Scope**: All JSON Schemas under `design/narrative-v1/schemas/` and all machine-readable content bundles under `design/narrative-v1/`.

---

## 1. Versioning Rules (`MAJOR.MINOR.PATCH`)

1. **Patch (`1.0.x`) — Documentation & Bugfix Only**:
   - Clarifying `description` text, fixing regex typos that rejected valid canonical IDs, or relaxing false-positive string length caps.
   - Never adds new required fields, never removes enum values, never changes existing ID semantics.
   - Content records stay `"version": "1.0.0"`.

2. **Minor (`1.x.0`) — Strictly Additive, Backward-Compatible**:
   - May add **optional** fields with safe defaults.
   - May add new enum values to open domain categories (e.g., new `mood_tags`, new `category`, new safe declarative `Predicate` or `EffectOp` variants) provided runtime adapters ignore or fall back cleanly on unknown non-critical tags.
   - May add new ID prefixes to `id_manifest.json` without changing existing prefixes.
   - Must preserve 100% compatibility with existing `1.0.0` content JSON files and with the existing Python/Java wire contract (`schema_version.startswith("1.")` in `backend/aria/shared/schemas.py`).

3. **Major (`2.0.0`) — Breaking Structural Changes**:
   - Required whenever renaming/removing a required field, narrowing an existing enum, changing predicate/effect semantics, or altering `WitnessScope` / `SourceOfTruth` invariants.
   - Must ship with a deterministic Python migration script (`migrate_v1_to_v2.py`), updated negative/positive fixtures, and dual-version read support during transition.

---

## 2. Save-Data Migration & Backward Compatibility Guarantees

When a player upgrades a Minecraft save across schema versions (or installs `narrative-v1` onto an existing pre-narrative save):

1. **Old Saves (Pre-`narrative-v1` Worlds)**:
   - Existing `AriaWorldData` (`save_id`, Aria UUID, bookmarks) is preserved untouched.
   - Missing narrative state initializes cleanly: `difficulty_mode` prompts the player once before commitment (defaulting safely until confirmed), `romance_enabled` defaults to player choice without auto-opting in, and prologue supports `supports_late_save_entry: true` + portable `location_substitutes` (invitation letter / portable beacon) without regenerating chunks.
2. **Idempotency Preservation (`grant_reward_once`, `transfer_custody`)**:
   - Claimed `idempotency_key` entries persist forever per `save_id`. Schema upgrades NEVER clear claimed reward ledgers or re-grant rewards on reload/recap.
3. **Mortality Irreversibility Preservation**:
   - Any companion recorded as `permanently_dead` in v1.0.0 remains `permanently_dead` across all future migrations. No migration may silently resurrect a fallen companion or re-enable live dialogue for a dead speaker.
4. **Boundary & Privacy Preservation**:
   - Active consent boundaries (`rom.boundary.*`), global romance disable flags, and `pair_private` / `companion_private` `witness_scope` tags survive upgrades verbatim and are never downgraded to `world_public`.
5. **Memory Provenance Preservation**:
   - Existing `SQLiteMemoryStore` rows without an explicit `epistemic_layer` default on read to `save_observed` if `provenance` is in `{"game_event", "player_input", "observed_container", "observed_trade", "mcinsight"}`, and to `witness_scope.scope = "pair_private"` (Aria + player) so legacy single-Aria private conversations never leak into multi-companion group banter after upgrading.

---

## 3. Stable ID Deprecation & Rename Policy

- **Never reuse an ID**: Once an ID is published in `1.0.0`, it permanently identifies that concept.
- **Deprecating an ID** (in `1.x.0`):
  1. Mark the record or manifest entry with a deprecation note and keep it readable for at least one full minor cycle.
  2. Add an entry to an additive `deprecated_aliases` map in `id_manifest.json` (`"old.id": "new.id"`) so save checkpoints and cross-references resolve cleanly without broken links.
  3. Never silently delete a `quest_id`, `checkpoint_id`, `reward_claim_id`, or `secret_id` referenced by saved games.

---

## 4. Mandatory Verification Gate Before Any Version Bump

Before incrementing `schema_version` or modifying any `*.schema.json` file:
1. Update `design/narrative-v1/schemas/id_manifest.json` and `design/narrative-v1/DECISIONS.md` (via `@creative-director`).
2. Run `.venv/bin/python design/narrative-v1/validation/run_validation.py --mode full` (or `--mode foundation` for Wave 1 schema/foundation checks) and verify:
   - Zero schema errors across the entire production corpus;
   - All positive examples (`schemas/examples/valid_quest_node.json`, `validation/fixtures/positive/*`) pass;
   - All negative examples (`schemas/examples/invalid_quest_node.json`, `validation/fixtures/negative/*`) fail with the exact expected defect diagnostics.
3. Post the diff summary and affected consumer roles on the swarm board before downstream authors adopt the new fields.

---

## 5. Changelog (`1.0.x` Additive Refinements)

### `1.0.1` (`DEC-008` — Global No-Pressure Boundary Support)
- **File**: `design/narrative-v1/schemas/relationship_romance.schema.json` (`$defs.RomBoundaryRecord`)
- **Change**:
  - Widened `RomBoundaryRecord.properties.companion_id` from `CompanionId` only to `anyOf: [CompanionId, { "const": "all_companions" }]`.
  - Added `"no_repeated_pressure"` to `RomBoundaryRecord.properties.boundary_kind.enum`.
- **Rationale**: Allows registering the canonical cross-companion Suite-3 refusal sentinel `rom.boundary.no_pressure` (`companion_id: "all_companions"`, `boundary_kind: "no_repeated_pressure"`, `no_guilt_enforcement: true`, `witness_scope.scope: "pair_private"`, `shareable_in_group_banter: false`) alongside the 18 companion-scoped `rom.boundary.{aria,ember,lyra}_*` records.
- **Backward Compatibility**: 100% additive; collection `schema_version` remains `"1.0.0"`, all existing `"version": "1.0.0"` records validate unchanged, and all 17 negative fixtures remain rejected.

### `1.0.2` (`DEC-009` — Parameterized Shared Interaction Targets & Mortality Guard/Recovery Extensions)
- **Files**:
  - `design/narrative-v1/schemas/common.schema.json`:
    - Added `$defs.CompanionOrTargetRef` (`anyOf: [CompanionId, { "const": "$target_companion" }]`).
    - Bound `companion` fields across `Predicate` (`party_contains`, `alive`, `companion_state_is`, `rel_stage_is`, `romance_state_is`, `boundary_active`) and `EffectOp` (`delta_rel`, `set_rel_stage`, `set_romance_state`, `set_companion_state`, `unlock_companion`, `set_boundary`, `spawn_memorial`, `trigger_local_action`, `add_prologue_score`, plus `transfer_custody.from_companion`) to `CompanionOrTargetRef`, and added `"$target_companion"` to `stat_gte.target` / `stat_lte.target` so shared `inter.*` records parameterize the active interacted companion instead of hardcoding `char.aria` (`GP-001`).
  - `design/narrative-v1/schemas/mortality_survival.schema.json`:
    - Widened `MortFaultRecord.expected_state_after_recovery` to `anyOf: [CompanionLifecycleState, { "const": "preserve_pre_fault_state" }]` (`GP-003`).
    - Added optional `combat_switch_locked` (`boolean`) to `MortModeRecord` and optional `diminishing_returns_ticks` (`integer[]`, `minItems: 1`) to `MortStateRecord.rescue_rules` (`GP-008`).
- **Backward Compatibility**: 100% additive; collection `schema_version` remains `"1.0.0"`, all existing 27 production JSON files and 17 negative fixtures remain unchanged and valid/caught respectively.

### `1.0.3` (Cross-Module Grief Opt-Out Standardization & Runtime Alignment `v1.0.0–v1.3.0-java-j1`)
- **Files**:
  - `design/narrative-v1/schemas/id_manifest.json`:
    - Registered `canonical_cross_module_flags` establishing `flag.mort.grief_callbacks_opted_out` as the single canonical grief-callback opt-out flag shared across `mortality/`, `dialogue/`, and `dynamic/`.
    - Registered `deprecated_aliases` mapping `"flag.dyn.pref.grief_callbacks_opted_out": "flag.mort.grief_callbacks_opted_out"` (plus `deprecated_alias_details`) per Section 3 deprecation policy, alongside companion ritual opt-out (`flag.mort.<c>.ritual_opted_out` <-> `flag.mort.target_ritual_opted_out`) and death-disclosure (`flag.disclosure.mort_<dead>_death.to_<self>` <-> `flag.disclosure.companion_permanent_death_confirmed.to_<self>`) alignment notes.
    - Updated `localization_rules` with `character/BEHAVIOR.md` rule 8 (`OverheadBubbleState.MAX_BUBBLE_CHARS = 48` and `<= 260`-char default reply discipline vs `line_zh.maxLength: 600` structural schema ceiling).
  - `design/narrative-v1/schemas/runtime_mapping.md` & `design/narrative-v1/schemas/adapter_mapping.json`:
    - Explicitly mapped `v1.3.0-java-j1` pure-Java types (`NativeRuntimeMode`, `HeldItemSnapshot`, `MainHandCaptureResult`, `NativeTurnRequest`, `NativeTurnRuntimePort`, `NativeModelProvider`, `JavaTurnRuntime`, `OfflineTestModelProvider`, `AriaConfig`), `J2–J7` pure-Java package roadmap (`runtime/`, `providers/`, `tools/`, `planning/`, `memory/`, `client/dialogue/`), `v1.2.0-additive` `UsageStats` & provider telemetry (`cached_input_tokens`, `reasoning_tokens`, `inference_requests`, `retry_count`, `estimated_cost_usd`, `provider_api_style`, `provider_reasoning_effort`), and updated `character/BEHAVIOR.md` reply/tool constraints.
- **Backward Compatibility**: 100% additive; all 12 `*.schema.json` files (`v1.0.0`–`v1.0.2`), all 1,417 unique record IDs, and all 17 negative fixtures remain untouched and valid/caught. Legacy predicates or save checkpoints reading `flag.dyn.pref.grief_callbacks_opted_out` resolve cleanly to `flag.mort.grief_callbacks_opted_out`.

---

## 6. Runtime Contract Evolution Compatibility (`v1.0.0` → `v1.2.0-additive` → `v1.3.0-java-j1` & `J2–J7`)

| Contract Revision | Key Additions & Behavioral Updates | Backward Compatibility with `v1.0.0` & `narrative-v1` |
|---|---|---|
| **`v1.0.0`** (`contracts/README.md`) | Core loopback HTTP DTOs (`WorldSnapshot`, `GameEvent`, `PlayerMessageRequest`, `CompanionReplyResponse`), 4 allowlisted actions (`NONE`, `FOLLOW`, `STAY`, `LOOK_AT_PLAYER`), `save_id` isolation, untrusted data fence | Baseline wire contract (`schema_version: "1.0.0"`). |
| **`v1.1.0-additive`** (`contracts/VALIDATION_CONTRACT.md`) | `EquipmentSummary.accessories`, bounded sanitized `ItemStackSummary.components`, outbound `completeness` truncation metadata, read-only `inspect_item` tool | Strictly optional/additive (`schema_version` remains `"1.0.0"`). Preserves all `v1.0.0` snapshots and `narrative-v1` `has_item_tag` / `required_evidence_slots`. |
| **`v1.2.0-additive`** (`contracts/LIVE_BENCHMARK_CONTRACT.md` & `character/BEHAVIOR.md`) | `UsageStats` (`cached_input_tokens`, `reasoning_tokens`, `inference_requests`, `retry_count`, `estimated_cost_usd`), `AriaConfig` (`provider_api_style`, `provider_reasoning_effort`), fail-closed `BudgetController` (`$10.00` hard / `$9.00` operational ceiling), `BEHAVIOR.md` (`<=260` default reply cap, `detail_requested=true -> 1. 2. 3.`, `overhead_bubble<=48`, concrete item/accessory naming, read-only tool gating / skip `query_guides` when `mcp_connected=false`) | All `UsageStats` additions default safely (`None` / `0` / `provider_reported=false`). `dialogue_event.schema.json` retains `line_zh.maxLength=600` & `overhead_bubble_zh.maxLength=48` unchanged; prompt drafts under `characters/*/prompts/BEHAVIOR.md` align cleanly without breaking JSON content schemas. |
| **`v1.3.0-java-j1`** (`docs/j1_contract.md`, `docs/java_migration_plan.md`) | Pure-Java offline held-item Q&A path (`NativeRuntimeMode`: `JAVA_LIVE` / `JAVA_OFFLINE_TEST` / `LEGACY_PYTHON_HTTP`, `HeldItemSnapshot`, `MainHandCaptureResult`, `NativeTurnRequest`, `NativeTurnRuntimePort`, `NativeModelProvider`, `JavaTurnRuntime`, `OfflineTestModelProvider`, `AriaConfig`); zero Python/Node/HTTP required on native path; `JAVA_LIVE` fail-closed (`live_provider_not_configured`); J1 never reads `ARIA_LLM_API_KEY` or `.env` | `LEGACY_PYTHON_HTTP` and all `AriaProtocolModels` v1.0.0–v1.2.0 DTOs remain 100% compatible. Ordinary `GameEvent`s incur 0 provider calls, matching `party_protocol.schema.json` `zero_per_tick_inference`. |
| **`J2–J7` Pure-Java Roadmap** (`mod/.../com/aria/companion/`) | Phased pure-Java migration across `providers/` & `runtime/` (J2 cloud HTTP + key safety), `tools/` (J3 modpack recipes/containers/spoilers, J5 on-demand lookup), `planning/` & `memory/` (J4 loot-based dynamic planning & isolated persistence), `client/dialogue/` (J2 key UI, J6 hybrid UI/recipe/target highlighting), and J7 release candidate | Preserves `save_id` + `player_uuid` isolation, `permanently_dead` irreversibility, `grant_reward_once` idempotency, `WitnessScope` privacy filters, and authored offline fallback parity across all future pure-Java milestones. |


