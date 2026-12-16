# Aria Narrative Swarm — Decision Log (`DECISIONS.md`)

Records architectural, canonical, and cross-team design decisions with alternatives, rationale, affected IDs, and reversibility.

---

### DEC-001: Coordinator Identity Mapping & Native Swarm Topology
- **Status**: Accepted (Wave 0)
- **Context**: `narrative-swarm/RUNBOOK.md` designates `@creative-director` as coordinator and 22 named specialists as workers. The Antigravity native `/swarm` board assigns `coordinator` as the lead roster handle.
- **Decision**: Map `@creative-director` <-> `coordinator` on the native swarm board. Use exact role names from `narrative-swarm/roles/*.md` for all 22 workers (every name satisfies `<= 24` chars and `[a-z0-9_-]`), running in `workspace: "inherit"` with strictly disjoint output directories under `design/narrative-v1/`.
- **Alternatives Considered**: Branching 22 git worktrees (unnecessary merge friction since directories are 100% disjoint and workers need to read Wave 1–3 artifacts live).
- **Affected IDs**: All `design/narrative-v1/**`.
- **Reversibility**: Process convention; fully documented in `STATUS.md`.

### DEC-002: Design-Only Isolation & Zero Runtime Mutation
- **Status**: Accepted (Wave 0)
- **Context**: Existing repository contains a verified NeoForge 1.21.1 mod, Python backend, and 210 passing engineering checks (`STATUS.md`). `START.md` and `RUNBOOK.md` mandate keeping runtime code and existing player data untouched.
- **Decision**: Place 100% of narrative design outputs (bibles, schemas, JSON content, editable prompt drafts, offline validator, reviews, handoff) under `design/narrative-v1/`. Treat `character/`, `skills/`, `contracts/`, `backend/`, and `mod/` as read-only reference inputs; map design fields to existing Python/Java contracts in `design/narrative-v1/schemas/runtime_mapping.md` and `adapter_mapping.json`.
- **Affected IDs**: `schemas/runtime_mapping.md`, `HANDOFF.md`.
- **Reversibility**: Fully reversible; engineering integrates from `design/narrative-v1/` in a future coding sprint.

### DEC-003: Zero-Dependency Offline Validator Architecture
- **Status**: Accepted (Wave 0)
- **Context**: Project `.venv/bin/python` (Python 3.12.13) includes `pydantic 2.14.4` and `pytest 9.2.0` but not `jsonschema`. Adding external packages or calling paid APIs is forbidden.
- **Decision**: Implement `design/narrative-v1/validation/run_validation.py` using Python 3.12 standard library (with a built-in Draft 2020-12 JSON Schema validator supporting `$ref`, `$defs`, `allOf`/`anyOf`/`oneOf`, `if`/`then`/`else`, `type`, `enum`, `const`, numeric/string/array/object constraints, plus graph traversal, state machine verification, idempotency checks, privacy leakage checks, and unique inventory auditing). Single command: `.venv/bin/python design/narrative-v1/validation/run_validation.py`.
- **Alternatives Considered**: Installing `jsonschema` via pip (rejected — would alter pinned `.venv` and require network).
- **Affected IDs**: `design/narrative-v1/schemas/*.schema.json`, `design/narrative-v1/validation/*`.
- **Reversibility**: Easy to swap in `jsonschema` if later added to dependencies while preserving standard Draft 2020-12 schema files.

### DEC-004: Visual Continuity Lock from `narrative-swarm/Aria-Trio.png`
- **Status**: Accepted (Wave 0)
- **Context**: `Aria-Trio.png` is present and inspected directly by `@creative-director`.
- **Decision**: Lock all visual props and silhouettes in `CANON.md` Section 1 to match `Aria-Trio.png` exactly (including the shared four-pointed golden compass-star clasp/badge, Aria's red-X river parchment map & rolled scroll satchel, Ember's glowing teal-lens forehead goggles & warm left-hand lantern, Lyra's constellation-stitched violet cloak, star-embossed hip atlas & levitating cyan cube crystal).
- **Affected IDs**: `prop.*`, `char.*`, `anim.*`, `audio.*`.
- **Reversibility**: Locked per approved visual reference.

### DEC-005: Bounded Declarative Predicate & Effect DSL (No Arbitrary Code)
- **Status**: Accepted (Wave 1 frozen by `@systems-designer`)
- **Context**: `ACCEPTANCE.md` prohibits arbitrary code, shell commands, or direct LLM writes to game state.
- **Decision**: All quest/dialogue/relationship/mortality conditions use a declarative AST (`30` predicate ops in `common.schema.json`) and bounded deterministic effect ops (`19` effect ops), verified offline by `graph_and_state.py`.
- **Affected IDs**: `schemas/common.schema.json` and all content JSON files.
- **Reversibility**: Versioned in schema `1.0.0`.

### DEC-006: Wave 2 Cross-Team Handoff Flag & Deferral Alignment
- **Status**: Accepted (Wave 2 verified)
- **Context**: Five concurrent Wave 2 authors needed unified prologue-to-world/personal handoff flags, portable beacon prop mappings, and `strict_refs=True` validation hygiene before Wave 4 animation/audio IDs exist.
- **Decision**:
  1. Standardize prologue exit flags on `flag.pro.{completed,skipped,partner_aria,partner_ember,partner_lyra,partner_solo_deferred,route_survey_done,route_repair_done,route_rune_done,route_mixed_done}` plus `flag.{aria,ember,lyra}.recruited`.
  2. Map the in-world "便携水晶信标 (Portable Relay Crystal)" consistently to frozen props `prop.portable_survey_beacon` + `prop.resonance_crystal`.
  3. Enforce `strict_no_posthumous_leak` for `world.secret.lyra_thirteenth_observer` and `atlas_blindspot_failsafe` across both Lyra's personal chapters and World Spine Ch.6–8 endings.
  4. Keep Wave 4 `anim_refs`/`audio_refs` empty/null in Wave 2–3 JSON while recording proposed hooks in Markdown, then bind registered IDs once Wave 4 freezes (keeping `run_validation.py --mode full` at 0 broken refs at every milestone).
- **Affected IDs**: `pro.*`, `quest.world.*`, `quest.aria.*`, `quest.ember.*`, `quest.lyra.*`.
- **Reversibility**: Fully traceable; Wave 4/5 can bind `anim.*`/`audio.*` IDs cleanly.

### DEC-007: Wave 4 Quota-Aware Model Balancing
- **Status**: Accepted (Wave 4 dispatch)
- **Context**: At Wave 3 completion (`12:50Z`), `gemini-4-neon-xhigh` reached 18% remaining quota (resets `13:10Z`), while `hydrogen-l-tf-xhigh` (Gemini 4 Hydrogen XHigh) and `opus-5.5-high` (Claude Opus 5.5 High) each had 99% independent quota remaining.
- **Decision**: Pin Wave 4 structured-heavy workers (`animation-director`, `audio-director`, `interaction-designer`) to `hydrogen-l-tf-xhigh` and prose-heavy workers (`companion-life`, `dialogue-designer`, `dynamic-narrative`) to `opus-5.5-high`, keeping all Wave 1–3 workers intact and reserving `gemini-4-neon-xhigh` quota for coordinator orchestration until its `13:10Z` reset.
- **Affected IDs**: Wave 4 worker assignments (`STATUS.md`).
- **Reversibility**: Any waiting worker can be switched via `swarm{action:"model"}` without losing conversation history.

### DEC-008: Register Canonical Global Refusal Sentinel `rom.boundary.no_pressure`
- **Status**: Accepted (Wave 5 QA triage on `#76`)
- **Context**: `@narrative-qa`'s Wave 5 strict `boundary_id` cross-reference audit caught 75 dangling references to `rom.boundary.no_pressure` across `romance_routes.json` (60), `relationships.json` (12), and `player_interactions.json` (3), because `RomBoundaryRecord.companion_id` only permitted a single companion ID while `pos_suite3_romance.json` and Wave 3/4 systems used `rom.boundary.no_pressure` as a shared zero-pressure sentinel alongside the 18 companion-scoped boundaries.
- **Decision**: Widen `RomBoundaryRecord.companion_id` in `schemas/relationship_romance.schema.json` to allow `"all_companions"` (additive backward-compatible schema refinement) and register `rom.boundary.no_pressure` as a canonical global boundary record in `romance/romance_routes.json` (`no_guilt_enforcement: true`, `pair_private`, `shareable_in_group_banter: false`).
- **Alternatives Considered**: Replacing all 75 occurrences with per-companion refusal boundary IDs (would diverge from `pos_suite3_romance.json` and duplicate multi-companion predicate boilerplate).
- **Affected IDs**: `schemas/relationship_romance.schema.json`, `rom.boundary.no_pressure`, `relationships.json`, `player_interactions.json`.
- **Reversibility**: Additive schema enum widening; zero breaking changes.

### DEC-009: Wave 5 Consolidated Review Triage & Schema `v1.0.2` Refinements
- **Status**: Accepted (Wave 5 triage across `GP-001..012`, `CRIT-001..021`, `IMM-001..010`)
- **Context**: Independent reviews by `@gameplay-reviewer` (12 findings), `@creative-critic` (21 findings), and `@immersion-reviewer` (10 findings) surfaced real cross-domain bugs, visual/canon inconsistencies, and literary/gameplay improvements requiring coordinated resolution without churn.
- **Decision**:
  1. **Schema `v1.0.2` additive updates** (`@systems-designer` + `@narrative-qa`):
     - Allow `"$target_companion"` alongside `CompanionId` in `common.schema.json` `EffectOp` & `Predicate` `companion` fields (`GP-001`, preventing 53 shared `inter.*` records from hardcoding `char.aria`).
     - Widen `MortFaultRecord.expected_state_after_recovery` in `mortality_survival.schema.json` to accept `"preserve_pre_fault_state"` (`GP-003`), add optional `combat_switch_locked` (`boolean`) to `MortModeRecord`, and optional `diminishing_returns_ticks` (`integer[]`) to `MortStateRecord.rescue_rules` (`GP-008`).
  2. **Canonical Lore & Visual Locks**:
     - Rename Ember's Pit-3 father from `老巴伦 (Barren)` to **`老耿（Geng）`** across `characters/ember/` to eliminate collision with canonical East-Sector Elder `老巴伦` (`IMM-005`).
     - Describe the 84-year-old copperplate portrait clasp as `近似四芒星纹` (`CRIT-016`) rather than an anachronistic Society emblem.
     - Align `折光台` English gloss uniformly to `(Refraction Terrace)` (`IMM-010`).
     - Lock Lyra's attire description to `Aria-Trio.png` (rolled/elbow-length cream tunic sleeves with bare forearms; golden star badge on the right-front hat band; star crystal strictly levitating over LEFT palm) (`IMM-008`).
     - Unify cross-dimension portal arrival & void safety buffer to **`100 ticks`** across `mortality/` and `survival/` (`GP-008`).
  3. **Narrative Anti-Duplication Splits**:
     - `CRIT-001`: World Ch.6 (`quest.world.xover_lyra_thirteenth_mirror`) reveals ONLY the signature + `"先别问我"` (`flag.world.lyra_signature_seen`); the flyleaf/failsafe/decision live exclusively in `quest.lyra.ch07_windless_mirror_tally`.
     - `CRIT-002`: Prologue (`pro.puzzle.lyra_rune_star` / `crystal_contact`) shows ONLY the anomalous 13th notch without spoiling `360/13` math or errata footnotes; World Ch.1 owns the full reveal + route-C callback.
     - `CRIT-006`: Reserve `anim.aria.hide_map_crease` / `smooth_out_crease` strictly for Aria Ch.4 (`quest.aria.ch04_*`); use `anim.aria.check_compass` + `anim.shared.breath_exhale_disagree` + `anim.aria.pass_map_sheet` in Slice Beat 5; add `quest.aria.ch04_alt_vindicated` + non-accusatory refusal option.
- **Affected IDs**: All Wave 5 revision targets listed in `STATUS.md` and board dispatches `#85–#87`.
- **Reversibility**: Fully versioned and audited by post-revision retests.

### DEC-010: Resume Audit, Pure-Java `J1` / `v1.2.0` Alignment & Residual Closure (`2026-12-16`)
- **Status**: Accepted & Verified (Wave 7 Resume Audit)
- **Context**: Following the initial `narrative-v1` release (`cb66a25`), the repository introduced `docs/j1_contract.md` (`v1.3.0-java-j1`), `docs/java_migration_plan.md` (`J0–J7`), `contracts/LIVE_BENCHMARK_CONTRACT.md` (`v1.2.0-additive`), and updated `character/BEHAVIOR.md` discipline (`<=260` char default, `detail_requested=true` step gating, `overhead_bubble<=48`, read-only tool gating), while `HANDOFF.md` §6 also carried 4 unresolved minor residuals (`360/13` math in prologue fallback, `"本存档"` meta-jargon in mortality strings, `flag.mort.grief_callbacks_opted_out` vs `flag.dyn.pref.grief_callbacks_opted_out` split, and Ember's `48/181` em-dash frequency). During independent review, `@creative-critic` (`CRIT-024`), `@immersion-reviewer` (`IMM-011`), and `@gameplay-reviewer` (`GP-013`) additionally caught Aria's expanded `prompts/` overflowing `PromptLoader.build_system_prompt(max_chars=8000)` (`10,957` raw chars, truncating Examples 2–7 and all 4 situational skills).
- **Decision**:
  1. **Contract & Prompt Alignment (`manifest_revision: "1.0.3"`)**: Keep all 12 JSON Schemas (`1.0.0`–`1.0.2`) and all `1,417` unique IDs intact; update `schemas/{runtime_mapping.md,adapter_mapping.json,MIGRATION.md,id_manifest.json}` to map `v1.3.0-java-j1` (`NativeRuntimeMode`, `HeldItemSnapshot`, `MainHandCaptureResult`, `NativeTurnRequest`, `NativeTurnRuntimePort`, `NativeModelProvider`, `JavaTurnRuntime`, `OfflineTestModelProvider`, `AriaConfig`), `J2–J7` pure-Java packages, `v1.2.0` `UsageStats`, and `PromptLoader` `<= 8,000`-char budget (`truncated=False`). Align `characters/{aria,ember,lyra}/prompts/{SOUL,LORE,BEHAVIOR}.md` while fitting cleanly under `8,000` chars with all 4 skills (`aria=7,492`, `ember=7,521`, `lyra=7,993`).
  2. **Canonical Flag & Residual Closure**: Standardize `flag.mort.grief_callbacks_opted_out` as the sole canonical grief opt-out flag across `mortality/`, `dialogue/`, and `dynamic/` (marking `flag.dyn.pref.grief_callbacks_opted_out` as `deprecated_alias` in `id_manifest.json` with `0` remaining occurrences in production JSONs); remove all `360/13` & `360/12` math spoilers from `prologue_quests.json`; scrub `"本存档"`/`"本档"`/`"重读存档"` from all player-facing JSON fields; rewrite `dialogue/src/ember_src.py` and rebuild `ember_lines.json` (`——` reduced from `48/181` = `26.5%` to `5/181` = `2.8%`).
  3. **Automated Validator Guardrails**: Upgrade `validation/{graph_and_state.py,scenario_runner.py,run_validation.py}` with `neg_18`..`neg_21` (`21/21` negative fixtures caught) and `7` new `suite_7` live corpus assertions (`75/75` acceptance cases passing), covering prologue spoilers, fourth-wall jargon, canonical grief opt-out parity, `<=10%` dialogue em-dash threshold, `adapter_mapping.json` J1/`v1.2.0` coverage, prompt `author_only` secret isolation, and `PromptLoader` `< 8,000` char budget.
- **Affected IDs**: `schemas/*`, `prologue/*`, `mortality/*`, `dynamic/*`, `dialogue/*`, `characters/{aria,ember,lyra}/*`, `validation/*`.
- **Reversibility**: Fully additive to existing `narrative-v1` deliverables; zero runtime files or player data modified.
