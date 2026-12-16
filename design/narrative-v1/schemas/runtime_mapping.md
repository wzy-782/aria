# Runtime Contract Mapping & Authority Boundary (`runtime_mapping.md`)

- **Narrative Schema Version**: `1.0.0` (with backward-compatible `v1.0.1`–`v1.0.3` refinements under `design/narrative-v1/schemas/`)
- **Target Existing Runtime Contracts**:
  - `1.0.0`–`1.2.0-additive`: `contracts/README.md`, `contracts/VALIDATION_CONTRACT.md`, `contracts/LIVE_BENCHMARK_CONTRACT.md`, `backend/aria/shared/{schemas,config,ports}.py`, `mod/src/main/java/com/aria/companion/protocol/AriaProtocolModels.java`
  - `1.3.0-java-j1`: `docs/j1_contract.md`, `docs/java_migration_plan.md`, `contracts/fixtures/j1_offline_item_qa.json`, `mod/src/main/java/com/aria/companion/`
- **Machine-Readable Companion**: [`adapter_mapping.json`](adapter_mapping.json)
- **Status**: Updated Runtime-Aligned Specification (read-only mapping of current Python/Java codebases + pure-Java J2–J7 roadmap; zero runtime files modified).

---

## 1. Hard Authority Boundary: Local Game Authority vs. Permitted LLM Phrasing

Every field in `narrative-v1` declares a `source_of_truth` (`authority`, `epistemic_layer`, `persistence_store`, and invariant `llm_may_mutate_state: false`). The runtime enforces a strict two-zone split:

### Zone A — Deterministic Local Game Authority (Java NeoForge + Deterministic Python Reference State Machine)
Runs 100% locally with **zero cloud dependency** and **zero per-tick inference**:
1. **Save & World Identity**: `AriaWorldData.saveId` (`Overworld SavedData`, key `aria_world_identity`) and `SessionContext` (`session_id`, `save_id`, `player_uuid`) scope every memory, quest flag, reward claim, difficulty mode, and death record so two saves on the same modpack never cross-contaminate.
2. **Pure-Java J1 Mode Routing & Fail-Closed Guard**: `NativeRuntimeMode` (`JAVA_LIVE`, `JAVA_OFFLINE_TEST`, `LEGACY_PYTHON_HTTP`) parsed by `AriaConfig.fromEnvironment()` (`aria.runtime.mode` / `ARIA_RUNTIME_MODE`). In `v1.3.0-java-j1`, `JAVA_LIVE` is strictly fail-closed (`NativeTurnException("live_provider_not_configured")`) and never invokes `OfflineTestModelProvider` or fabricates replies; `J1` never reads `ARIA_LLM_API_KEY` or `.env`. Ordinary `GameEvent`s never invoke `NativeTurnRuntimePort` or `NativeModelProvider`.
3. **Difficulty, Downed Timers & Permanent Death**: Per-save `casual | adventure | hardcore`, pause-safe server-tick rescue windows, rescue interruption, permanent death irreversibility (`permanently_dead` has zero outgoing transitions), duplicate death packet deduplication, and fault-vs-risk recovery (`mort.fault.*`).
4. **Equipment Custody & Idempotent Rewards**: `transfer_custody` and `grant_reward_once` enforce exactly-once semantics via persistent `idempotency_key` ledgers; reloading or replaying a recap (`grant_on_recap: false`) never duplicates items.
5. **Movement & Combat AI**: Only the 4 allowlisted actions (`NONE`, `FOLLOW`, `STAY`, `LOOK_AT_PLAYER` in `AllowedActionType.java` & `schemas.py`), validated for explicit player intent via `ActionAllowlist.java` / `has_explicit_movement_intent()`. Local `PathfinderMob` goals handle combat, danger avoidance, stuck detection, and camp routines.
6. **Quest Graph, Relationship & Privacy Enforcement**: All 30 `Predicate` ops and 19 `EffectOp` ops evaluate deterministically. `WitnessScope` filtering (`pair_private`, `companion_private`, `player_only`, `author_only`) strips private records BEFORE any shared prompt is built.
7. **Turn-Taking, Mute, Cancellation, Staleness & Budget Caps**: `InitiativeGate`, `silent_mode`, `CancellationRequest`, `CancellationToken`, `JavaTurnRuntime` `sessionEpoch` + `AriaBridgeService` staleness checks drop late or muted replies deterministically. `BudgetController` / `BudgetedProvider` (`contracts/LIVE_BENCHMARK_CONTRACT.md` `v1.2.0-additive`) enforce `HARD_LIMIT_USD = 10.00` and `OPERATIONAL_CEILING_USD = 9.00` fail-closed via `UsageStats` reconciliation.

### Zone B — Permitted LLM Phrasing Only (Opt-In Cloud Provider via `ProviderPort` / J2+ `NativeModelProvider`)
The model is treated as an **untrusted phrasing and synthesis layer**, never a state authority:
- **Allowed**: Natural Simplified Chinese dialogue phrasing within `character/BEHAVIOR.md` discipline (routine default **1–3 sentences, `<= 260` chars, single paragraph without lists**; **`1. 2. 3.` numbered steps ONLY when `detail_requested=true`**; `overhead_bubble <= 48` chars single line via `OverheadBubbleState.MAX_BUBBLE_CHARS = 48`), for one locally-selected companion (`single_speaker_llm`), one single batched response for 2–3 companions sharing mutually shareable facts (`batched_group_llm`), isolated 1-on-1 private phrasing (`private_scene_llm`), grounded summaries naming concrete items/accessories/slots/durability from `WorldSnapshot` (`equipment.accessories`, `components`), `SQLiteMemoryStore`, and read-only tools (`query_recipes`, `search_registry`, `inspect_item`, `inspect_target`; never call `query_guides` when `planning.mcp_connected=false`, never guess 3×3 grids when tools omit placement), non-binding `GoalChangeProposal` (`target_status: "proposed"` only), and validated slot fills for `dyn.tpl.*` templates.
- **Strictly Prohibited**: Direct writes to quest/relationship/mortality state; shell, code, file, URL, or `/command` execution; triggering movement without explicit player intent; injecting `author_only` or `pair_private` facts into group banter; inventing unrecorded save history from `LORE.md` or background bibles; leaking chain-of-thought, JSON field names, `UsageStats` telemetry, or raw English errors in dialogue.
- **Mandatory Offline Parity**: Every required quest node and dialogue record carries authored Simplified Chinese `offline_lines` / `fallback` (`offline_safe: true`) so `RuntimeMode.OFFLINE_FALLBACK` (and J1 explicit `OfflineTestModelProvider` `[离线测试模式]` test mode) keeps behavior honest without fabricating live cloud intelligence.

---

## 2. Field-by-Field Mapping from Current Python & Java Contracts

| Repo Contract (Python `backend/aria/shared/` & Java `com.aria.companion`) | `narrative-v1` Schema Target | Fit Status | Authority |
|---|---|---|---|
| `WorldSnapshot.save_id` / `AriaWorldData.saveId` | Save isolation scope for all `save_observed` facts, flags, idempotency keys, difficulty | **Direct 1:1** | `world_saved_data` |
| `session_id`, `player_uuid`, `request_id`, `CancellationRequest` | `dialogue_event.interruption_policy.late_reply_policy` (`discard_if_stale`), `response_window.cancelable` | **Direct 1:1** | `local_game_deterministic` |
| `WorldSnapshot.{dimension, biome, time_of_day, is_day, position, game_tick}` | `Predicate.{dimension_is, biome_tag, time_of_day}` | **Partial (adapt ticks -> window; add `weather`, `loaded_mods`)** | `local_game_deterministic` |
| `PlayerStateSummary.{health, max_health, food_level, in_combat, in_screen, active_effects}` | `Predicate.{stat_gte/lte(player, health_pct), in_combat}`, combat interrupt triggers | **Direct 1:1** | `local_game_deterministic` |
| `WorldSnapshot.{equipment, inventory, observed_containers, observed_trades, available_local_recipes}` + `EquipmentSummary.accessories` + `ItemStackSummary.components` | `Predicate.has_item_tag`, `quest_node.pre_completion`, `dynamic_memory.required_evidence_slots`, untrusted book fence | **Direct 1:1** | `mcinsight_or_snapshot_tool` |
| `NearbySummary.{companion_present, companion_mode, companion_distance}` + `AriaCompanionMode` + `AriaWorldData.ownerToCompanion` | `Predicate.{party_contains, companion_state_is}`, `animation.allowed_states` | **Needs multi-companion array (`party_roster[]`)** | `local_game_deterministic` |
| `AllowedActionType` (`NONE`, `FOLLOW`, `STAY`, `LOOK_AT_PLAYER`) + `ActionAllowlist.java` + `has_explicit_movement_intent()` | `EffectOp.trigger_local_action` (`requires_explicit_player_intent: true` for `FOLLOW`/`STAY`) | **Direct 1:1** | `local_game_deterministic` |
| `GameEvent.{event_id, dedup_key, event_type, summary, provenance, payload, importance, untrusted}` | `dynamic_memory.factual_provenance`, `mort_state.dedup_death_event_guard`, quest triggers | **Needs additive `companion_id`, `witnesses[]`, narrative/mortality `EventType`s** | `local_game_deterministic` |
| `CompanionReplyResponse.{status, speaker, dialogue, overhead_bubble, evidence, missing_facts, reconsider_when, mode}` + `PlayerMessageRequest.detail_requested` | `dialogue_event.{speaker, is_silence, line_zh, overhead_bubble_zh}`, `ReplyStatus.SILENT`, `RuntimeMode.OFFLINE_FALLBACK` | **Needs `CompanionId` speaker, `batched_lines[]`, `anim_ref`, `audio_ref`; enforces `<=260` default / `overhead_bubble<=48`** | `llm_phrasing_only` |
| `PlayerMessageRequest.silent_mode` + `InitiativeGate` (`backend/aria/planning/initiative.py`) | `Predicate.muted`, `audio_cue.respects_mute_toggle`, `party_rule.zero_per_tick_inference` | **Direct 1:1** | `local_game_deterministic` |
| `SQLiteMemoryStore` + `MemoryRecord` (`ports.py`) | `MemoryCallbackRecord.{factual_provenance, interpretation}`, `WitnessScope` | **Needs SQLite additive columns (`epistemic_layer`, `witness_scope_json`) + interpretation table** | `sqlite_save_memory` |
| `character/{SOUL,BEHAVIOR,LORE}.md` + `prompt_loader.py` | `CharacterProfile.prompt_asset_refs` (per-companion editable UTF-8 files) | **Needs sync with `character/BEHAVIOR.md` across `aria/`, `ember/`, `lyra/`** | `authored_static_canon` |
| `AriaCompanionClientRenderer` (`PlayerModel(ModelLayers.PLAYER_SLIM, true)`) | `AnimationRecord.{rig_assumptions, slim_reuse_vs_custom, low_cost_fallback}` | **Base slim rig exists; custom prop layers additive** | `local_game_deterministic` |

### 2.1 Pure-Java J0–J1 Contracts (`v1.3.0-java-j1`, `docs/j1_contract.md`)

| Pure-Java Symbol (`com.aria.companion.*`) | Role & Semantics | Narrative / Authority Mapping |
|---|---|---|
| `protocol.NativeRuntimeMode` (`JAVA_LIVE`, `JAVA_OFFLINE_TEST`, `LEGACY_PYTHON_HTTP`) | Selects pure-Java live (J1 fail-closed), explicit pure-Java offline test, or preserved legacy Python loopback bridge via `aria.runtime.mode` / `ARIA_RUNTIME_MODE` | Maps to `Predicate.offline_mode` / `CostClass`; `JAVA_LIVE` guarantees `live_provider_not_configured` error instead of silent fake fallback |
| `AriaConfig` (`com.aria.companion.AriaConfig`) | Holds `runtimeMode`, `requestTimeoutMs` (`28_000` default), loopback settings for `LEGACY_PYTHON_HTTP`; J1 never reads `ARIA_LLM_API_KEY` or `.env` | Enforces local config isolation (`client_config`), zero leaked secrets (`character/BEHAVIOR.md` rule 5) |
| `protocol.HeldItemSnapshot` | Deeply immutable Java record (`empty`, `itemId`, `displayName`, `count`, `damage`, `maxDamage`, `enchantments`, `components`); `emptyHand()`, `fromSummary(...)`, `toItemStackSummary()` | Thread-safe server-thread capture feeding concrete item/durability naming (`character/BEHAVIOR.md` rule 1) and `has_item_tag` |
| `protocol.MainHandCaptureResult` | Immutable record `(mainHandItem, dimension, capturedAtMs, unknownFields)` returned by `GameThreadBridge.captureMainHandAsync(SessionContext)` (`LiveGameThreadBridge` -> `SnapshotCapture.captureMainHandOnServerThread`) | Atomic `save_observed` server-thread capture; non-empty `unknownFields` triggers explicit Chinese uncertainty statement |
| `protocol.NativeTurnRequest` | Immutable turn input `(requestId, session, playerMessage, detailRequested, mainHandItem, capturedAtMs, dimension, unknownFields)` | Carries `detailRequested` (`true` -> `1. 2. 3.` steps) and `SessionContext` for stale-session isolation |
| `protocol.NativeTurnRuntimePort` (+ `NativeTurnHandle`, `CancellationToken`, `NativeTurnException`) | Async BE runtime port (`mode`, `submitTurn`, `cancel`, `onSessionChanged`, `shutdown`); error codes: `live_provider_not_configured`, `timeout`, `cancelled`, `provider_error`, `runtime_busy`, `runtime_stopped` | Invoked strictly on explicit player message; ordinary `GameEventCapture` events trigger **0** runtime/provider calls (`party_rule.zero_per_tick_inference`) |
| `protocol.NativeModelProvider` | Model-boundary SPI (`providerId`, `modeTag`, `isTestProvider`, `generateReply(request, cancellationToken)`) | Sole J1 mock boundary; J2+ plugs real cloud providers without altering MC/UX ports |
| `runtime.JavaTurnRuntime` | Implements `NativeTurnRuntimePort` with 2-thread daemon `ThreadPoolExecutor` (queue 16), timeout scheduler, `sessionEpoch` cancellation, response identity validation, and late-reply suppression | Enforces `dialogue_event.interruption_policy.late_reply_policy = discard_if_stale` and `JAVA_LIVE` fail-closed safety |
| `providers.OfflineTestModelProvider` | Explicit `java_offline_test` provider (`isTestProvider() == true`); prefixes `[离线测试模式]`, grounds strictly in `HeldItemSnapshot`, sets `AllowedActionType.NONE`, `usage.providerReported = false`, `usage.inferenceRequests = 0` | Offline fixture reference in `contracts/fixtures/j1_offline_item_qa.json`; explicitly non-LLM test mode (never disguised as live reasoning) |

### 2.2 Live Benchmark Telemetry & Provider Config (`contracts/LIVE_BENCHMARK_CONTRACT.md` `v1.2.0-additive`)

| Repo Contract Field (`schemas.py`, `config.py`, `AriaProtocolModels.java`) | Semantics & Billing Rules | Narrative-v1 Alignment |
|---|---|---|
| `UsageStats.cached_input_tokens` (`Integer cachedInputTokens`) | Subset of `prompt_tokens` / `input_tokens` billed at cached discount (`docs/openai_models.md` §1.1) | Budget observability; never alters narrative state or leaks into dialogue |
| `UsageStats.reasoning_tokens` (`Integer reasoningTokens`) | Subset already included inside `completion_tokens` / `output_tokens` — logged for observability, **never double-counted** in cost | Private chain-of-thought (`reasoning.summary`) is never requested/exposed (`character/BEHAVIOR.md` rule 5) |
| `UsageStats.inference_requests` (`int inferenceRequests`) | Number of model inference calls executed during turn | Audited against `CostClass.max_llm_calls_per_trigger` (`0` for `local_zero_cost` / `offline_authored_only` / `OfflineTestModelProvider`; `<= 1` for single/batched/private; `<= 2` nominal for `tool_assisted_llm`) |
| `UsageStats.retry_count` (`int retryCount`) | Transport/transient retries before completion/error | Distinguishes transient retries from logical turn triggers in `BudgetController` ledger |
| `UsageStats.estimated_cost_usd` (`Double estimatedCostUsd`) | Reconciled USD spend via `ModelSpec.compute_cost_usd` / `BudgetController.reconcile` (`$10.00` hard limit / `$9.00` operational ceiling; fail-closed if `!provider_reported` or unknown pricing) | Prevents runaway retries/loops; missing `ARIA_LLM_API_KEY` reports `blocked_missing_api_key` honestly with `$0.00` spend |
| `AriaConfig.provider_api_style` (`"auto"` \| `"responses"` \| `"chat_completions"`) | Selects OpenAI Responses API (`POST /v1/responses`, preferred for `gpt-6-*`) vs Chat Completions (`POST /v1/chat/completions`) | Transport adapter config (`client_config`); orthogonal to narrative schemas |
| `AriaConfig.provider_reasoning_effort` (`"none"` \| `"low"` \| `"medium"` \| `"high"` \| `"xhigh"` \| `"max"` \| `null`) | Controls reasoning budget (`gpt-6.2-sol` rejects `"none"`; `temperature`/`top_p` omitted unless `"none"`) | Must preserve enough `max_output_tokens` headroom for valid structured Chinese JSON without truncating dialogue |

### 2.3 Updated `character/BEHAVIOR.md` Constraints & Narrative Alignment

| `character/BEHAVIOR.md` Rule | Runtime Enforcement | `narrative-v1` Schema & Prompt Alignment |
|---|---|---|
| **Default Reply Cap (`<= 260` chars)** (Rule 8) | Routine replies stay **1–3 sentences, `<= 260` Chinese chars**, single paragraph without bullet/numbered lists; direct chat must reply briefly (no silent ignore) | `dialogue_event.schema.json` sets `line_zh.maxLength: 600` as a structural ceiling (for authored multi-beat / detailed lines), while character `prompts/BEHAVIOR.md` and `dialogue/*_lines.json` enforce `<= 260` chars for routine lines |
| **`detail_requested=true` -> `1. 2. 3.` Steps** (Rule 8) | Emit `1. 2. 3.` numbered steps **only** when `PlayerMessageRequest.detail_requested` / `NativeTurnRequest.detailRequested` is `true` (or player explicitly asks for steps); never guess 3×3 crafting grid layouts when tools omit placement | Both `backend/aria/runtime/prompt_loader.py` and `design/narrative-v1/characters/{aria,ember,lyra}/prompts/BEHAVIOR.md` must gate numbered lists strictly on explicit detail requests and forbid guessed 3×3 grids |
| **`overhead_bubble <= 48` chars** (Rule 8) | `OverheadBubbleState.MAX_BUBBLE_CHARS = 48` (recommended 10–24 chars, single line, no newlines/formatting); `AriaCompanionClientRenderer` enforces 64-char final render safety cap | Matches `dialogue_event.schema.json` (`overhead_bubble_zh`: `maxLength: 48`, `pattern: ^[^\r\n]*$`) and `id_manifest.json` `overhead_bubble_constraints` 1:1 |
| **Concrete Item Naming & Unknowns** (Rules 1–3) | Answer item/accessory/potion/durability questions directly from `snapshot` (`equipment.accessories`, `components`) and `memory` without blindly copying `planning.recommended_option`; name concrete items (plus key attributes/slots/durability) instead of vague `"这是…"`; explicitly state uncertainty in Chinese `dialogue` when `snapshot.unknown_fields` is non-empty; separate carried stock from `observed_containers` | Required across `characters/{aria,ember,lyra}/prompts/BEHAVIOR.md` (`save_observed` epistemic fence; zero hallucinated chest stock or recipes) |
| **Read-Only Tool Gating** (Rule 9) | `query_recipes` for recipes/missing ingredients/overrides; `search_registry`/`inspect_item`/`inspect_target` for unknown modded items/targets; **never call `query_guides` when `planning.mcp_connected=false`** (`loop.py` strips it); keep casual chat/planning tool-light; all tools `read_only = true` | Sync `characters/{aria,ember,lyra}/prompts/BEHAVIOR.md` with these read-only tool boundaries while preserving zero internal field/JSON/ID leakage into visible dialogue |
| **PromptLoader System Budget (`<= 8,000` chars)** (`prompt_loader.py:138-160`, `loop.py:1735`) | `PromptLoader.build_system_prompt(max_chars=8000)` assembles `[SOUL]` + `[LORE]` + `[BEHAVIOR]` + `[SITUATIONAL SKILLS]` + `OUTPUT_AND_SAFETY_POLICY`, truncating the middle above `8,000` chars to preserve `OUTPUT_AND_SAFETY_POLICY` | Each companion's `characters/{aria,ember,lyra}/prompts/{SOUL,LORE,BEHAVIOR}.md` plus all 4 situational skills (`exploration`, `equipment`, `survival`, `progression`) MUST remain `< 8,000` chars (`truncated=False`) so exemplars and skills are never sliced off |

### 2.4 Cross-Module Canonical Flags & Event-Bus Normalization (`id_manifest.json`)

| Canonical Flag (`id_manifest.json`) | Deprecated / Parameterized Aliases | Producers & Consumers |
|---|---|---|
| `flag.mort.grief_callbacks_opted_out` (`boolean`, default `false`, per `save_id`) | `flag.dyn.pref.grief_callbacks_opted_out` (`deprecated_alias` -> `flag.mort.grief_callbacks_opted_out`) | **Producer**: `mort.memorial.*` player grief opt-out toggle; **Consumers**: `dialogue/*_lines.json`, `dialogue/multi_turn_scenes.json`, `dynamic/memory_callbacks.json` |
| `flag.mort.{aria,ember,lyra}.ritual_opted_out` (`boolean`, default `false`, per `save_id`) | `flag.mort.target_ritual_opted_out` (`$target_companion` binding in `inter.refusal.opt_out_memorial_ritual`) | **Producers**: `mort.memorial.*`, `inter.refusal.opt_out_memorial_ritual`; **Consumers**: `dialogue/*_lines.json`, `dynamic/{dynamic_templates,memory_callbacks}.json`, `relationships/relationships.json` |
| `flag.disclosure.mort_<dead>_death.to_<self>` (`boolean`, default `false`, per `save_id`) | Cross-synced with `flag.disclosure.companion_permanent_death_confirmed.to_<self>` (`dynamic/memory_callbacks.json`) | Runtime event bus sets both disclosure flags atomically when an absent surviving companion is credibly informed of `<dead>`'s permanent death |

---

## 3. Call Budget Contract & Assumptions (Design Envelope — Not Measured Performance)

> **Honesty note**: The budgets below are **deterministic architectural caps** enforced by `CostClass`, `party_protocol.schema.json`, and `UsageStats.inference_requests` tracking, NOT empirical latency/FPS benchmarks. J1 `OfflineTestModelProvider` (`java_offline_test`) always records `inference_requests = 0` and `provider_reported = false`.

| Scenario / Cost Class | Max LLM Calls per Trigger | Per-Tick LLM Calls | Context Filter | Offline / Slow-Model Fallback |
|---|---|---|---|---|
| Movement, survival AI, rescue timers, animations, audio, ambient `life.*` (`local_zero_cost`) | **0** | **0** | Local entity/world state only | Always local; unaffected by backend outage |
| Required quest scenes, memorials, world docs, silence (`offline_authored_only`) | **0** | **0** | Deterministic predicate evaluation | Authored Simplified Chinese `offline_lines` |
| Ordinary player question with 1–3 companions present (`single_speaker_llm`) | **1** (1 locally-selected speaker; never 3x) | **0** | Shared world state + selected speaker's allowed memories | Authored offline reply / honest summary if timeout or offline |
| Shared 2–3 companion banter (`batched_group_llm`) | **1** (single batched call returning structured turns) | **0** | Strictly `shareable_in_group_banter: true` records only | Authored `offline_lines` or graceful silence |
| Private 1-on-1 confession / boundary / secret scene (`private_scene_llm`) | **1** (isolated speaker) | **0** | Scoped to `pair_private` / `companion_private`; zero cross-leak | Authored private `offline_lines` |
| Uncertain item / modded recipe verification (`tool_assisted_llm`) | **<= 2** (tool call + final synthesis) | **0** | Read-only `AriaToolRegistry` / `McInsightMCP` + snapshot | Honest uncertainty line (`honest_uncertainty_line`), never fabricated recipe |

---

## 4. Prioritized Engineering Integration Backlog (Future Coding Sprint)

### P0 — First Playable Integration
1. **`eng.p0.multi_companion_registry` (MC / Java)**: Replace single `ownerToCompanion` map in `AriaWorldData` with `Map<UUID, Map<String, CompanionRecord>>` keyed by `char.aria`, `char.ember`, `char.lyra`; register 3 companion entity variants with duplicate prevention and lifecycle states.
2. **`eng.p0.narrative_state_engine` (MC + BE/PLAN)**: Build deterministic evaluator for `common.schema.json` `Predicate` (30 ops) and `EffectOp` (19 ops), persistent checkpoint table, and `grant_reward_once` idempotency store.
3. **`eng.p0.snapshot_and_event_v1_1` (Contracts)**: Add strictly backward-compatible optional fields (`schema_version` stays `"1.1.0"`): `WorldSnapshot.{weather, loaded_mods, party_roster, difficulty_mode, romance_enabled}` and `GameEvent.{companion_id, witnesses}` plus mortality/narrative `EventType` enum members.
4. **`eng.p0.mortality_and_rescue_ticks` (MC / Java)**: Local server-tick downed rescue timer (paused on server pause/chunk unload/disconnect), interruptible rescue channel, difficulty rules, fault-matrix safe recovery, duplicate death dedup, and exactly-once custody transfer.
5. **`eng.p0.privacy_witness_filter` (PLAN / Memory)**: SQLite migration adding `epistemic_layer` and `witness_scope_json` with mandatory query-time filtering so private secrets/confessions never enter shared prompts.
6. **`eng.p0.speaker_selector_and_offline_router` (BE + PLAN + UX)**: Local speaker selection, single-call batched banter envelope (`batched_lines[]`), and automatic fallback to authored `offline_lines` on offline/timeout/mute.

### P1 — Full Stories & Lived Experience
7. **`eng.p1.relationship_and_romance_store` (PLAN / Memory)**: 7-axis relationship table with hysteresis thresholds, daily anti-farming caps, consent boundaries, and mid-run romance toggle.
8. **`eng.p1.interaction_radial_and_life_ai` (MC + UX)**: Radial menu + keyboard alternatives with accidental-trigger guards, plus local zero-LLM camp/weather/idle goal scheduler with strict block/container immutability.
9. **`eng.p1.animation_and_audio_hooks` (MC Client)**: Pose-layer animation state machine over `ModelLayers.PLAYER_SLIM`, optional custom accessory render layers (map, goggles, lantern, hat, atlas, crystal) with vanilla `low_cost_fallback`, and mute-compliant audio + subtitle cue dispatcher.

### P2 — Extended Dynamic Variants
10. **`eng.p2.dynamic_template_slot_validator` (BE + PLAN)**: Deterministic slot validator enforcing `factual_provenance` vs `interpretation` separation and rejecting unverified/hallucinated past references in cloud phrasing.

---

## 5. Target J2–J7 Pure-Java Package Roadmap (`docs/java_migration_plan.md`)

All pure-Java mod packages live under `mod/src/main/java/com/aria/companion/` (with matching tests under `mod/src/test/java/com/aria/companion/`). Across `J1–J7`, the three companion personas (`char.aria`, `char.ember`, `char.lyra`) share the same underlying helper/tool/runtime logic—narrative affinity never gates utility.

| Target Package | Owner | Active Batches | J1 Baseline & Target J2–J7 Scope | `narrative-v1` & Backlog Linkage |
|---|---|---|---|---|
| `runtime/` (`com.aria.companion.runtime`) | BE | J1 *(complete)*, J2, J5 | **J1**: `JavaTurnRuntime` (bounded daemon workers, timeout scheduler, fail-closed `JAVA_LIVE`, `sessionEpoch` cancellation). **J2/J5**: cloud turn loop, retry/rate-limit handling, `UsageStats` accounting, bounded external lookup orchestration | `eng.p0.speaker_selector_and_offline_router`, `CostClass` caps, `interruption_policy` |
| `providers/` (`com.aria.companion.providers`) | BE | J1 *(complete)*, J2, J5 | **J1**: `OfflineTestModelProvider` (`java_offline_test`, `HeldItemSnapshot` grounded). **J2**: OpenAI Responses / Chat Completions HTTP providers, secret redaction, `provider_api_style` / `provider_reasoning_effort`, fail-closed missing-key handling | `UsageStats` (`v1.2.0-additive`), `BudgetController` rules, `FallbackSpec` |
| `tools/` (`com.aria.companion.tools`) | TOOLS | J3, J5 | **J3**: modpack recipe override queries, multi-stack container summing & dedup, historical vs. unknown inventory separation, hidden quest/spoiler filtering. **J5**: on-demand guide/web lookup with untrusted-page fence & budget exhaustion degradation | `character/BEHAVIOR.md` read-only tool gating (`query_recipes`, `search_registry`, `inspect_item`, `inspect_target`, `query_guides` gated on `mcp_connected`), `eng.p2.dynamic_template_slot_validator` |
| `planning/` (`com.aria.companion.planning`) | PLAN | J4 | **J4**: dynamic adventure planning proposing routes from loot, persisting plans only after explicit player selection, skipping verified machine steps while preserving energy dependencies | `eng.p0.narrative_state_engine`, `GoalChangeProposal` (`proposed` only), `dyn.tpl.*` |
| `memory/` (`com.aria.companion.memory`) | PLAN | J4 | **J4**: strictly isolated per-`save_id` & `player_uuid` persistence with zero restart/save-switch leakage | `eng.p0.privacy_witness_filter`, `eng.p1.relationship_and_romance_store`, `epistemic_layer` & `witness_scope` filters, `dyn.mem.*` |
| `client/dialogue/` (`com.aria.companion.client.dialogue`) | UX | J1 *(active)*, J2, J6 | **J1**: `AriaDialogueScreen`, `DialogueViewState`, `OverheadBubbleState` (`<= 48` chars), `UxClientHooks`, `AriaClientKeybinds`. **J2**: settings & secure client API key input UI (never saved in worlds/logs/modpack configs). **J6**: hybrid dialogue, recipe rendering, visible-target highlighting (no build projections; degrade to machine/text when block face unknown) | `eng.p1.interaction_radial_and_life_ai`, `eng.p1.animation_and_audio_hooks`, `character/BEHAVIOR.md` display & `detail_requested` UX |
| **Release Candidate Gate** (`AriaMod`, `AriaConfig`, `dist/`) | Lead + QA | J7 | Target latest official MC/NeoForge line if ready; clean instance + representative modpack verification, Chinese IME, zero Python/Node runtime deps, save safety, local release candidate JAR only | Full `narrative-v1` acceptance gates (`ACCEPTANCE.md` 1–6) |
