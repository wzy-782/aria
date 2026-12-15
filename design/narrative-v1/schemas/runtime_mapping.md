# Runtime Contract Mapping & Authority Boundary (`runtime_mapping.md`)

- **Narrative Schema Version**: `1.0.0` (`design/narrative-v1/schemas/`)
- **Target Existing Runtime Contract**: `1.0.0` (`contracts/README.md`, `contracts/VALIDATION_CONTRACT.md`, `backend/aria/shared/schemas.py`, `mod/src/main/java/com/aria/companion/protocol/AriaProtocolModels.java`)
- **Machine-Readable Companion**: [`adapter_mapping.json`](adapter_mapping.json)
- **Status**: Frozen Wave 1 Design Specification (read-only analysis of current codebase; zero runtime files modified).

---

## 1. Hard Authority Boundary: Local Game Authority vs. Permitted LLM Phrasing

Every field in `narrative-v1` declares a `source_of_truth` (`authority`, `epistemic_layer`, `persistence_store`, and invariant `llm_may_mutate_state: false`). The runtime enforces a strict two-zone split:

### Zone A — Deterministic Local Game Authority (Java NeoForge + Deterministic Python State Machine)
Runs 100% locally with **zero cloud dependency** and **zero per-tick inference**:
1. **Save & World Identity**: `AriaWorldData.saveId` (`Overworld SavedData`, key `aria_world_identity`) scopes every memory, quest flag, reward claim, difficulty mode, and death record so two saves on the same modpack never cross-contaminate.
2. **Difficulty, Downed Timers & Permanent Death**: Per-save `casual | adventure | hardcore`, pause-safe server-tick rescue windows, rescue interruption, permanent death irreversibility (`permanently_dead` has zero outgoing transitions), duplicate death packet deduplication, and fault-vs-risk recovery (`mort.fault.*`).
3. **Equipment Custody & Idempotent Rewards**: `transfer_custody` and `grant_reward_once` enforce exactly-once semantics via persistent `idempotency_key` ledgers; reloading or replaying a recap (`grant_on_recap: false`) never duplicates items.
4. **Movement & Combat AI**: Only the 4 allowlisted actions (`NONE`, `FOLLOW`, `STAY`, `LOOK_AT_PLAYER` in `AllowedActionType.java` & `schemas.py`), validated for explicit player intent via `ActionAllowlist.java` / `has_explicit_movement_intent()`. Local `PathfinderMob` goals handle combat, danger avoidance, stuck detection, and camp routines.
5. **Quest Graph, Relationship & Privacy Enforcement**: All 30 `Predicate` ops and 19 `EffectOp` ops evaluate deterministically. `WitnessScope` filtering (`pair_private`, `companion_private`, `player_only`, `author_only`) strips private records BEFORE any shared prompt is built.
6. **Turn-Taking, Mute, Cancellation & Staleness**: `InitiativeGate`, `silent_mode`, `CancellationRequest`, and `session_id`/`save_id`/`request_id` matching drop stale or muted replies deterministically.

### Zone B — Permitted LLM Phrasing Only (Opt-In Cloud Provider via `ProviderPort`)
The model is treated as an **untrusted phrasing and synthesis layer**, never a state authority:
- **Allowed**: Natural Simplified Chinese dialogue phrasing for one locally-selected companion (`single_speaker_llm`), one single batched response for 2–3 companions sharing mutually shareable facts (`batched_group_llm`), isolated 1-on-1 private phrasing (`private_scene_llm`), grounded summaries of verified `WorldSnapshot` / `SQLiteMemoryStore` / `AriaToolRegistry` facts (`tool_assisted_llm`), non-binding `GoalChangeProposal` (`target_status: "proposed"` only), and validated slot fills for `dyn.tpl.*` templates.
- **Strictly Prohibited**: Direct writes to quest/relationship/mortality state; shell, code, file, URL, or `/command` execution; triggering movement without explicit player intent; injecting `author_only` or `pair_private` facts into group banter; inventing unrecorded save history from `LORE.md` or background bibles.
- **Mandatory Offline Parity**: Every required quest node and dialogue record carries authored Simplified Chinese `offline_lines` / `fallback` (`offline_safe: true`) so `RuntimeMode.OFFLINE_FALLBACK` completes the entire game cleanly.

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
| `CompanionReplyResponse.{status, speaker, dialogue, overhead_bubble, evidence, missing_facts, reconsider_when, mode}` | `dialogue_event.{speaker, is_silence, line_zh, overhead_bubble_zh}`, `ReplyStatus.SILENT`, `RuntimeMode.OFFLINE_FALLBACK` | **Needs `CompanionId` speaker, `batched_lines[]`, `anim_ref`, `audio_ref`** | `llm_phrasing_only` |
| `PlayerMessageRequest.silent_mode` + `InitiativeGate` (`backend/aria/planning/initiative.py`) | `Predicate.muted`, `audio_cue.respects_mute_toggle`, `party_rule.zero_per_tick_inference` | **Direct 1:1** | `local_game_deterministic` |
| `SQLiteMemoryStore` + `MemoryRecord` (`ports.py`) | `MemoryCallbackRecord.{factual_provenance, interpretation}`, `WitnessScope` | **Needs SQLite additive columns (`epistemic_layer`, `witness_scope_json`) + interpretation table** | `sqlite_save_memory` |
| `character/{SOUL,BEHAVIOR,LORE}.md` + `prompt_loader.py` | `CharacterProfile.prompt_asset_refs` (per-companion editable UTF-8 files) | **Needs per-companion dirs (`aria/`, `ember/`, `lyra/`)** | `authored_static_canon` |
| `AriaCompanionClientRenderer` (`PlayerModel(ModelLayers.PLAYER_SLIM, true)`) | `AnimationRecord.{rig_assumptions, slim_reuse_vs_custom, low_cost_fallback}` | **Base slim rig exists; custom prop layers additive** | `local_game_deterministic` |

---

## 3. Call Budget Contract & Assumptions (Design Envelope — Not Measured Performance)

> **Honesty note**: The budgets below are **deterministic architectural caps** enforced by `CostClass` and `party_protocol.schema.json`, NOT empirical latency/FPS benchmarks.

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
