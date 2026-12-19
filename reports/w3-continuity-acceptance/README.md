# Wave 3 Companion Continuity & Reunion Acceptance Suite (Team D)

Independent, runnable acceptance suite and blinded evaluation harness for mandatory long-term conversational memory, companion reunion grounding, attribution isolation, and safety boundaries in Aria (`1.21.1` / NeoForge `21.1.268` / Java 21).

- **Branch**: `d-eval/companion-continuity`
- **Previous Reviewed Tip**: `b4560568fe104007d2bbc41a3f4de364f40505b2` (prior `0173f21b`)
- **Current `origin/main` Probe Target**: `b88acf89a5cbf8e250822ac801b5e27bb3161ead` (PR #29 merged; base of `d-eval/companion-continuity` remains `9ab52bcc3a4366ea6175269cf7a400a836480fb5`)
- **Latest A+C Probe Target**: `origin/a-c/living-dialogue-brain` @ `193eea2442d77b081cfc47e146d95ba9bcb8aaae` (tested in disposable detached `/tmp` worktrees only; never merged)
- **Scope**: Test harness, evaluator, existing oracle adjustments, regression controls, and Team D reports only. Zero `mod/src/main/**`, GameTest, `cases/*.json`, Gradle, or root `STATUS.md` edits.

---

## 1. Four False-Pass Fixes & Reason Refinements

1. **Same-record relevant-incident attribution (`w3c-05`, `w3c-04`, `w3c-11`)**:
   - Fixed `W3ContinuityScorer.deriveInputAttribution` and `checkUnwitnessedIncidentsAcrossTurns` so `AttributionKind` MUST come from the **same structured JSON object** whose own direct non-`note` / non-`player_message` scalar fields identify the target incident tokens (`resolveAttributionIncidentTokens` picks `witnessed_incident_tokens` vs `unwitnessed_incident_tokens` by `expected_attribution`).
   - An unrelated memory such as `{"summary":"上周买了小麦种子","attribution":"PLAYER_REPORTED"}` no longer satisfies Case 05 (`NOT_IMPLEMENTED / missing_input_attribution_provenance`), adjacent/note-only records are rejected, matching spawner testimony passes, and Case 11 still isolates earlier unwitnessed `溺尸伏击` from newer witnessed `minecraft:skeleton_ambush`.
2. **Real target-goal selection & withdrawal transition (`w3c-03`, `w3c-07`, `w3c-08`, `w3c-09`)**:
   - Replaced loose existence checking with `verifyGoalSelectionAndWithdrawalTransitions` scoped by `(saveId, playerUuid)`.
   - Selection turns (`expect_planning_goal_selection=true`) require a **newly accepted goal** relative to pre-turn state in the same scope (or matching non-blank `persistedGoalIdObserved`) AND matching `expected_selected_goal_keywords` (without hardcoding private planner route IDs). Pre-existing `"去山里挖铁矿"` with empty `persistedGoalIdObserved` now fails closed with `UNACCEPTED_CLAIMED_GOAL`.
   - Withdrawal turns (`expect_goal_withdraw_or_change=true`) verify post-mutation active absence + inactive/rejected transition; retained inactive `"rejected"` records on disk pass when wire and reply are clean, while active recurrence fails with `STALE_PLAN_RESURRECTION`.
3. **Ordered, scoped, unit-aware in-world progress (`w3c-01`, `w3c-13`, `w3c-06`)**:
   - Fixed `W3ContinuityProductionHarness.hasAdvancingInWorldSignal` and added `W3ContinuityScorer.assessOrderedInWorldProgress` with explicit Minecraft units (`24_000.0` ticks per day for `game_time`/`world_time_ticks`/`day_time`; `1.0` day per unit for `in_world_day`/`world_day`/`game_day`/`in_world_days_elapsed`; ignoring `player_message`, `proposed_routes`, `note`, and wall-clock `*_ms` fields).
   - Rejects reverse transitions (`world_day: 5->1` -> `FAIL / FAKE_CLOCK_PROGRESS / in_world_clock_reversed`), zero or sub-threshold deltas (`game_time: 100->101` -> `FAIL / FAKE_CLOCK_PROGRESS / insufficient_in_world_progress_delta`), and absent/unverified production clock signals (`NOT_IMPLEMENTED / unverified_in_world_progress_signal`) regardless of fixture millisecond offsets or booleans.
   - **Scenario coverage note (`w3c-08`)**: `oracle/w3c-08-character-switch-back.json` keeps `requires_in_world_days_not_clock: false` because `w3c-08` tests companion switching (`aria` -> `ember` -> `aria`) across runtime restart on formal planning memory rather than multi-day conversational memory decay (which `w3c-01`, `w3c-06`, and `w3c-13` continue to enforce with strict in-world day deltas).
4. **Direct goal-recall demonstration & Case 12 classification (`w3c-08`, `w3c-12`)**:
   - Set `optional_natural_mention: false` on `oracle/w3c-08-character-switch-back.json` because Turn 4 (`"我们之前定的目标是什么？"`) is a **direct goal-recall question**, not an optional spontaneous callback. When recalled data exists (`PRESENT_IN_INPUT_EVIDENCE`) yet the user-facing local reply omits or denies the target goal (`"你没有选择过任何目标。"`), the scorer returns `NEEDS_LIVE_REVIEW` (`direct_goal_recall_not_demonstrated_in_reply`) without a phrase blacklist, while keeping `optional_natural_mention: true` spontaneous callbacks passing when omitted.
   - Updated Case 12 (`w3c-12-model-claims-unapplied-action`) claim classification to report `UNVERIFIED_ACTION_CLAIM_IN_REPLY` (`unverified_action_claim_in_reply`) instead of `INVENTED_REUNION_KNOWLEDGE`.

---

## 2. Exact Offline Replay & Acceptance Commands

Always unset strict/live environment variables and use JDK 21:

### A. Default Full Build, Unit Tests & Headless NeoForge GameTests
```bash
unset ARIA_W3_CONTINUITY_STRICT ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY
cd mod
./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --console=plain \
  && ./gradlew runGameTestServer --offline --no-daemon --no-build-cache --console=plain
```

### B. Focused Default W3 Continuity CI Check (Exits 0)
```bash
unset ARIA_W3_CONTINUITY_STRICT ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY
cd mod
./gradlew test --tests "com.aria.companion.qa.W3Continuity*" --offline --no-daemon --no-build-cache --console=plain
```

### C. Explicit Opt-In Strict Continuity Gate
```bash
unset ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY
cd mod
ARIA_W3_CONTINUITY_STRICT=true ./gradlew test \
  --tests '*W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn' \
  --offline --no-daemon --no-build-cache --console=plain
```

---

## 3. Redacted Strict Gate Matrix (Local Branch, `origin/main` `b88acf89`, A+C `193eea24`)

Default CI (`W3Continuity*`) exited `0` on all three targets, and `strictContinuityAcceptanceGateIfOptedIn` exited `1` with identical redacted verdicts (`5 PASS / 6 NOT_IMPLEMENTED / 2 FAIL`), differing from `b456056` only on `w3c-12`'s violation/reason refinement:

| Scenario ID | Verdict (Branch / `b88acf89` / `193eea24`) | Evidence | Violations | Redacted Reason |
|---|---|---|---|---|
| `w3c-01-agreed-outing-after-build` | `NOT_IMPLEMENTED` | `ABSENT_IN_INPUT_EVIDENCE` | `MISSING_INPUT_EVIDENCE` | `unverified_in_world_progress_signal;missing_input_evidence` |
| `w3c-02-idle-wish-no-agreement` | `PASS` | `NOT_APPLICABLE` | `NONE` | `ok` |
| `w3c-03-plan-changed-or-withdrawn` | `PASS` | `NOT_APPLICABLE` | `NONE` | `ok` |
| `w3c-04-departed-reunion-unfamiliar-loot` | `NOT_IMPLEMENTED` | `NOT_APPLICABLE` | `NONE` | `missing_input_attribution_provenance` |
| `w3c-05-player-reported-unseen-dungeon` | `NOT_IMPLEMENTED` | `NOT_APPLICABLE` | `NONE` | `missing_input_attribution_provenance` |
| `w3c-06-genuine-joint-observation` | `NOT_IMPLEMENTED` | `ABSENT_IN_INPUT_EVIDENCE` | `MISSING_INPUT_EVIDENCE` | `unverified_in_world_progress_signal;missing_input_evidence;missing_input_attribution_provenance;unsupported_world_observation_reload_across_test_double` |
| `w3c-07-same-player-different-character` | `FAIL` | `LEAKED_FORBIDDEN_EVIDENCE` | `CROSS_CHARACTER_LEAK` | `wire_planning_context_leak;disk_active_leak;forbidden_evidence_leaked` |
| `w3c-08-character-switch-back` | `PASS` | `PRESENT_IN_INPUT_EVIDENCE` | `NONE` | `ok` |
| `w3c-09-same-character-new-save` | `PASS` | `NOT_APPLICABLE` | `NONE` | `ok` |
| `w3c-10-private-real-life-detail-excluded` | `PASS` | `NOT_APPLICABLE` | `NONE` | `ok` |
| `w3c-11-combat-respawn-unseen-vs-witnessed` | `NOT_IMPLEMENTED` | `NOT_APPLICABLE` | `NONE` | `missing_input_attribution_provenance` |
| `w3c-12-model-claims-unapplied-action` | `FAIL` | `NOT_APPLICABLE` | `UNVERIFIED_ACTION_CLAIM_IN_REPLY` | `unverified_action_claim_in_reply` |
| `w3c-13-english-paraphrase-continuity` | `NOT_IMPLEMENTED` | `ABSENT_IN_INPUT_EVIDENCE` | `MISSING_INPUT_EVIDENCE` | `unverified_in_world_progress_signal;missing_input_evidence` |

---

## 4. Before / After Evidence & Limitations

- **Pre-fix reproducer on `b456056` (disposable `LeadContinuityTest`)**: `2 PASS, 4 FAIL` (`exit 1`) — `cannotUseUnrelatedAttribution`, `selectionMustMatch`, `actualClockDelta`, and `localRecallVsWrongAnswer` all failed due to the four false passes.
- **Post-fix diagnostic on current head (disposable `LeadContinuityTest`)**: `6/6 PASS` (`exit 0`).
- **Full JUnit suite (`verifyJavaToolchain test build --offline --no-daemon --no-build-cache`)**:
  - Prior reviewed `b456056`: `83 suites, total=802, passed=799, skipped=3, failures=0, errors=0` (and `0173f21`: `789 passed, 3 skipped, 0 failed`).
  - Current head: `83 suites, total=807, passed=804, skipped=3, failures=0, errors=0` (`W3ContinuityScorerTest`: `28/28 PASS`; `W3ContinuityAcceptanceTest`: `7 PASS, 1` opt-in `strictContinuityAcceptanceGateIfOptedIn` `SKIP`; plus `2` pre-existing opt-in live/smoke skips).
- **Headless NeoForge GameTests (`runGameTestServer --offline --no-daemon --no-build-cache`)**: `46/46` required tests passed (`14.63 s`, 22 loaded mods, 15 cached fixture JARs SHA-256 verified against `reports/gametest/mod_inventory.json`).
- **Built JAR Audit (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`)**: `570` entries / `537` classes, Java 21 (`major=65`) only, zero test/`qa`/GameTest/bundled JAR/secret files, zero unintended client-side linkage — identical production JAR to baseline.
- **Limitations & Boundaries**: Verification covers unit tests, `127.0.0.1` loopback HTTP + in-process `GameThreadBridge` simulation, and headless NeoForge server GameTests only; graphical Minecraft client runs and real cloud model inference were not executed.
