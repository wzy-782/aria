# Aria Narrative-v1 Offline Validation Report (`PASS`)

- **Timestamp (UTC)**: `2026-12-16T06:08:21Z`
- **Command**: `.venv/bin/python design/narrative-v1/validation/run_validation.py --mode full`
- **Mode**: `full` (requested: `full`)
- **Exit Code**: `0`
- **Python**: `3.12.13` (stdlib only, zero external packages)

## 1. Gate Summary

| Gate | Status | Details |
|---|---|---|
| Schema Integrity (Draft 2020-12) | PASS | 12 schemas checked, 0 error(s) |
| Schema Valid/Invalid Examples | PASS | 2 example(s) verified |
| Production Content Schema Validation | PASS | 27 file(s) checked, 0 error(s) |
| Production Graph/State/Safety/Privacy | PASS | 1417 record(s), 0 error(s), 0 warning(s), 0 deferred cross-wave ref(s) |
| Positive Mini-Corpus Graph/State Fixture | PASS | 8 record(s), 0 error(s) |
| Deliberately Broken Negative Fixtures | PASS | 21/21 defect fixture(s) caught |
| Executable Acceptance Suites (1-6) | PASS | 75/75 deterministic cases passed |

## 1b. Wave 5 Cross-Domain Deep Audit Summary

| Cross-Domain Audit | Status | Metrics |
|---|---|---|
| Per-Companion Dialogue Quality | PASS | aria=179(sil:12,——:3/170), ember=181(sil:10,——:5/172), lyra=182(sil:11,——:6/173); clichés=0, bubble_violations=0, em_dash_violations=0 |
| Animations <-> Audio Hit-Point Sync | PASS | 82 anims, 64 cues, 115 fwd / 87 rev links, 0 error(s) |
| Interactions <-> Life Separation | PASS | 114 inter, 117 life, overlap=0, 0 error(s) |
| Dynamic Zero-Mod & Epistemic Provenance | PASS | 52 templates, 52 memory callbacks, 0 error(s) |
| PLAYABLE_SLICE.md ID & Beat Sync | PASS | 109 expanded IDs (0 missing), 27 beat timestamps verified |
| Prologue 360/13 & 360/12 Spoiler Guard | PASS | 16 prologue node(s) checked, 0 error(s) |
| Player-Facing Fourth-Wall Jargon Guard | PASS | 3309 field(s) checked, 0 error(s) |
| Canonical Grief Opt-Out Cross-Module Parity | PASS | deprecated=0, mort=6, dlg=16(multi=True), dyn=7, 0 error(s) |
| Adapter Mapping (v1.3.0-java-j1 & v1.2.0) | PASS | target=1.3.0-java-j1, J1=5/5, v1.2.0=1/1, 0 error(s) |
| Companion Prompts Author-Only Secret Guard | PASS | 9 file(s) checked (0 missing), 0 error(s) |
| Companion PromptLoader 8000-Char Budget Guard | PASS | aria=7492/8000, ember=7521/8000, lyra=7993/8000 (4 skills, 0 truncated), 0 error(s) |

## 2. Production Defects Found

- None (`0` schema integrity errors, `0` production schema errors, `0` production graph/state/safety/privacy errors).

## 3. Negative Fixture Proof Matrix

| Fixture | Validator | Expected Defect Code(s) | Caught? | Sample Detection |
|---|---|---|---|---|
| `neg_01_schema_error.json` | `schema_checker` | `const, oneOf, pattern, required` | CAUGHT | Expected exactly 1 oneOf branch match, matched 0 branches ([0]: Missing required property 'schema_version'; [1 |
| `neg_02_duplicate_id.json` | `graph_and_state` | `duplicate_id` | CAUGHT | Duplicate record ID 'world.doc.duplicate_letter': first defined at /home/wangziyi_google_com/aria/design/narra |
| `neg_03_broken_ref.json` | `graph_and_state` | `broken_ref` | CAUGHT | Broken cross-reference 'quest.world.nonexistent_chapter' from quest.world.broken_ref_node at $.records[0].depe |
| `neg_04_illegal_transition.json` | `graph_and_state` | `illegal_quest_transition, illegal_resurrection_transition, illegal_romance_when_disabled` | CAUGHT | Illegal companion resurrection transition 'permanently_dead' -> 'active_follower' (silent resurrection forbidd |
| `neg_05_unreachable_ending.json` | `graph_and_state` | `unreachable_ending` | CAUGHT | Declared ending node 'pro.ending.orphaned_secret_end' is unreachable from entry nodes ['pro.node.start'] |
| `neg_06_cyclic_softlock.json` | `graph_and_state` | `cyclic_softlock` | CAUGHT | Inescapable cyclic softlock detected across nodes ['quest.world.loop_a', 'quest.world.loop_b'] with no exit ed |
| `neg_07_missing_fallback.json` | `graph_and_state` | `missing_animation_fallback, missing_cast_fallback, missing_location_fallback, missing_offline_fallback` | CAUGHT | Quest node 'quest.world.no_fallbacks_node' is missing offline_lines / authored offline fallback |
| `neg_08_repeat_reward_exploit.json` | `graph_and_state` | `missing_reward_once_key, non_idempotent_reward_op, replay_reward_exploit` | CAUGHT | Record explicitly permits duplicate reward grants on replay |
| `neg_09_private_knowledge_leak.json` | `graph_and_state` | `posthumous_secret_leak, private_confession_banter_leak, private_scope_marked_shareable` | CAUGHT | Record 'dlg.aria.secret_confession' has private/author_only witness_scope='pair_private' with shareable_in_gro |
| `neg_10_dead_character_speech.json` | `graph_and_state` | `dead_speaker_allowed, dead_speaker_predicate` | CAUGHT | Fresh dialogue line 'dlg.lyra.zombie_fresh_line' for 'char.lyra' permits dead speaker |
| `neg_11_unsafe_shell_code_op.json` | `graph_and_state` | `direct_llm_state_mutation, forbidden_unsafe_key, forbidden_unsafe_op, unsafe_code_or_command_string` | CAUGHT | Forbidden unsafe key 'shell_command' in record 'quest.world.unsafe_code_injection' |
| `neg_12_cosmetic_duplicate_inventory.json` | `unique_inventory` | `cosmetic_parameter_swap_fingerprint_collision, explicit_cosmetic_or_variant_flag` | CAUGHT | Excluded 2 duplicate/cosmetic swap(s) out of 3 raw records |
| `neg_13_broken_anim_audio_sync.json` | `graph_and_state` | `audio_hit_point_beat_oob, broken_anim_to_audio_sync, broken_audio_to_anim_sync` | CAUGHT | Animation 'anim.shared.broken_sync_anim' beat 0 references nonexistent audio cue 'audio.sfx.nonexistent_click' |
| `neg_14_life_mutates_player_build.json` | `graph_and_state` | `inter_life_prefix_mismatch, life_mutates_player_builds, life_mutates_player_storage` | CAUGHT | Companion life routine 'life.home.illegal_build_edit' must set modifies_player_builds=false (got True) |
| `neg_15_dialogue_cliche_and_bubble.json` | `graph_and_state` | `banned_assistant_cliche, dead_speaker_allowed, overhead_bubble_violation` | CAUGHT | Fresh dialogue line 'dlg.aria.cliche_bubble_and_dead_override' for 'char.aria' permits dead speaker |
| `neg_16_dynamic_mod_gate_and_provenance.json` | `graph_and_state` | `dynamic_hard_mod_gate, dynamic_invents_unrecorded_details, dynamic_missing_absent_disclosure_guard, dynamic_non_save_observed_provenance, dynamic_requires_third_party_mod` | CAUGHT | Dynamic record 'dyn.tpl.illegal_mod_lockin' has hard third-party mod gate mod_present(expected=true) |
| `neg_17_slice_missing_id.md` | `slice_integrity` | `slice_beat_timestamp_mismatch, slice_missing_id` | CAUGHT | ID 'anim.fake.missing_pose' cited in neg_17_slice_missing_id.md does not exist in production JSON corpus |
| `neg_18_corpus_invariants_and_emdash.json` | `graph_and_state` | `deprecated_grief_opt_out_flag, dialogue_em_dash_overuse, missing_canonical_grief_opt_out_gate, missing_cross_module_grief_opt_out, player_facing_fourth_wall_jargon, prologue_math_spoiler_leak` | CAUGHT | Companion char.ember dialogue bank uses em-dash '——' in 3/6 (50.0%) line_zh entries, exceeding <=10% cadence t |
| `neg_19_adapter_mapping_missing_j1.json` | `adapter_mapping_coverage` | `adapter_mapping_missing_j1_symbols, adapter_mapping_missing_j1_version, adapter_mapping_missing_v12_symbols, adapter_mapping_missing_v12_version` | CAUGHT | adapter_mapping.json must declare target_runtime_contract_version='1.3.0-java-j1' and list it in backward_comp |
| `neg_20_prompt_author_only_secret_leak.md` | `prompt_secret_scan` | `prompt_author_only_secret_leak` | CAUGHT | Prompt neg_20_prompt_author_only_secret_leak.md leaks author_only secret (world_secret_id: 'world.secret.lyra_ |
| `neg_21_prompt_budget_overflow.md` | `prompt_budget_guard` | `prompt_budget_overflow` | CAUGHT | Prompt fixture neg_21_prompt_budget_overflow.md overflows PromptLoader(4 skills, max_chars=8000): raw=8838 cha |

## 4. Executable Acceptance Suites (ACCEPTANCE.md 1-6)

| Suite | Passed | Failed | Total |
|---|---:|---:|---:|
| `suite_1_prologue_and_idempotency` | 11 | 0 | 11 |
| `suite_2_party_subsets_privacy_and_dead_guard` | 11 | 0 | 11 |
| `suite_3_friendship_and_romance` | 8 | 0 | 8 |
| `suite_4_mortality_survival_and_faults` | 13 | 0 | 13 |
| `suite_5_epistemic_and_cross_save` | 6 | 0 | 6 |
| `suite_6_runtime_budget_and_offline` | 7 | 0 | 7 |
| `suite_7_live_production_traversal` | 19 | 0 | 19 |

## 5. Modeled Inference Call Budget Table (Non-Measured Architectural Bounds)

> **Disclaimer**: Call budget table values are deterministic architectural upper bounds under stated assumptions, NOT measured live inference telemetry.

| Interaction Class | Cost Class | Max Calls/Turn | Per-Tick Calls | Speakers | Offline Fallback |
|---|---|---:|---:|---|---|
| `ordinary_player_question` | `single_speaker_llm` | 1 | 0 | 1 | `offline_authored_line` |
| `shared_group_banter` | `batched_group_llm` | 1 | 0 | 2-3 (single batched call) | `offline_authored_line` |
| `private_companion_scene` | `private_scene_llm` | 1 | 0 | 1 | `offline_authored_line` |
| `explicit_tool_followup` | `tool_assisted_llm` | 2 | 0 | 1 | `honest_uncertainty_line` |
| `movement_combat_rescue_ambient` | `local_zero_cost` | 0 | 0 | 0 | `deterministic_local_action` |

## 6. Production Unique Inventory Audit

- **Total Raw Records**: `1417` | **Total Unique Records**: `1417` | **Excluded Duplicates/Cosmetic Swaps**: `0`

| Category | Raw | Unique | Excluded | Acceptance Target | Remaining Gap |
|---|---:|---:|---:|---:|---:|
| `animations` | 82 | 82 | 0 | 60 | 0 |
| `audio_cues` | 64 | 64 | 0 | 20 | 0 |
| `characters` | 3 | 3 | 0 | 3 | 0 |
| `dialogue_lines` | 566 | 566 | 0 | 450 | 0 |
| `dynamic_templates` | 52 | 52 | 0 | 50 | 0 |
| `interactions` | 114 | 114 | 0 | 100 | 0 |
| `life_reactions` | 117 | 117 | 0 | 100 | 0 |
| `memory_callbacks` | 52 | 52 | 0 | 50 | 0 |
| `mortality_rules` | 28 | 28 | 0 | - | 0 |
| `party_rules` | 28 | 28 | 0 | - | 0 |
| `personal_chapters` | 41 | 41 | 0 | 18 | 0 |
| `prologue_nodes` | 16 | 16 | 0 | 8 | 0 |
| `relationship_rules` | 35 | 35 | 0 | - | 0 |
| `romance_scenes` | 58 | 58 | 0 | - | 0 |
| `side_quests` | 50 | 50 | 0 | 45 | 0 |
| `survival_rules` | 26 | 26 | 0 | - | 0 |
| `world_chapters` | 26 | 26 | 0 | 6 | 0 |
| `world_documents` | 20 | 20 | 0 | 18 | 0 |
| `world_eras` | 5 | 5 | 0 | 3 | 0 |
| `world_factions` | 6 | 6 | 0 | 3 | 0 |
| `world_lore_entries` | 18 | 18 | 0 | 10 | 0 |
| `world_secrets` | 10 | 10 | 0 | 6 | 0 |

## 7. Explicit Coverage Limits & Uncovered States

### Automatically Verified
- Draft 2020-12 JSON Schema conformance & schema $ref / regex integrity
- Global duplicate ID detection & namespace compliance
- Intra-corpus cross-reference integrity (including boundary_id, anim_id, audio_sync_cue_id)
- Companion mortality, quest lifecycle, and romance/consent legal state transition invariants
- Quest/prologue directed graph reachability, ending reachability, and Tarjan SCC cyclic softlock detection
- Mandatory offline, location-substitute, cast-replacement, and low-cost animation fallback presence
- Reward idempotency on repeat/reload/recap and unsafe code/shell/direct-LLM-mutation rejection
- Dead-speaker fresh-line suppression, private-confession banter isolation, and epistemic layer separation
- Unique inventory counts excluding exact duplicates and cosmetic parameter swaps
- Deterministic state-traversal over all 6 ACCEPTANCE.md suites (56 modeled test cases)
- Wave 5 live production-corpus traversal directly over prologue_quests.json, world_chapters.json (all 8 party-subset endings 8x8 predicate matrix), personal_chapters.json (Ch.4 refusal/interruption/return convergence & Ch.8 equal-tier reward parity), side_quests.json, dead-Lyra zero posthumous leak checks, and closed post-review invariants + PromptLoader 8000-char budget guard (19 live traversal cases)
- Wave 5 cross-domain & post-review audits: per-companion dialogue unique counts (>=150/char, silence beats, <=10% em-dash cadence, banned cliché scan, <=48-char single-line bubbles), prologue 360/13 & 360/12 spoiler guard, player-facing fourth-wall jargon guard, canonical flag.mort.grief_callbacks_opted_out cross-module parity (incl. dlg.multi.silence_after_companion_loss), bidirectional animations<->audio_cues hit-point symmetry, interactions<->life separation & build/storage non-mutation, dynamic zero-mod & save_observed provenance, PLAYABLE_SLICE.md brace-expanded ID & beat-timestamp integrity, adapter_mapping.json v1.3.0-java-j1/v1.2.0 coverage, companion prompts author_only secret scan, and PromptLoader max_chars=8000 4-skill non-truncation budget guard

### NOT Covered / Requires Live Runtime or Subjective Review
- Real Minecraft / NeoForge 1.21.1 JVM runtime loading, world generation, entity pathfinding, and chunk-unload physics
- Actual 3D slim-rig animation geometry rendering, keyframe blending, and visual polish
- Real audio playback, voice acting cadence, and sound mixing
- Live LLM cloud latency, prose quality, character voice fidelity, and emotional pacing (requires human / subjective critic review + live runtime test)
- Third-party modpack compatibility beyond schema/empirical-rule verification

