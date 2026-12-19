# Wave 3 Companion Continuity & Reunion Acceptance Suite (Team D)

Independent, runnable acceptance suite and blinded evaluation harness for mandatory long-term conversational memory, companion reunion grounding, attribution isolation, and safety boundaries in Aria (`1.21.1` / NeoForge `21.1.268` / Java 21).

- **Branch**: `d-eval/companion-continuity`
- **Previous Reviewed Head**: `0173f21bfc3a3beb3f80ec3368bca7f0b2b3f574`
- **Current `origin/main` Probe Target**: `b88acf89a5cbf8e250822ac801b5e27bb3161ead` (PR #29 merged; `cae3de63254b36f64b88c1a948f4e0f30668b0d0` PR #27 is an ancestor; base of `d-eval/companion-continuity` remains `9ab52bcc3a4366ea6175269cf7a400a836480fb5`)
- **Latest A+C Probe Target**: `origin/a-c/living-dialogue-brain` @ `193eea2442d77b081cfc47e146d95ba9bcb8aaae` (tested in disposable detached worktree only; never merged)
- **Scope**: Test harness, blinded scenarios/oracles, scorer negative/falsifying controls, and Team D reports only. Zero production (`mod/src/main/**`), GameTest, build-script, or root `STATUS.md` edits.

---

## 1. Evaluator & Harness Fixes Landed

1. **Multi-message wire parsing & format enforcement (`W3ContinuityProductionHarness` + `W3ContinuityScorer`)**:
   - Fixed `handleChatCompletions` to extract `systemPrompt` from the first `role="system"` entry and scan `messages[]` backwards to read the **last** `role="user"` entry, validating that its `content` parses as a JSON object (`userContextJsonValid`). On multi-message branches such as `193eea24`, `w3c-11` sends 6 messages where `messages[1]` is old plain text and `messages[5]` holds the current JSON payload; non-local turns without a valid JSON user object fail closed with `UNSUPPORTED_INPUT_FORMAT`.
2. **Removed fixture self-attribution injection & separated dual incidents**:
   - Removed `"joint_witnessed_follow"` from `ExplorationObservation.note` in the test fixture and replaced free-text substring scanning in `deriveInputAttribution` with structured JSON provenance keys only.
   - Separated earlier unwitnessed incidents (`unwitnessed_incident_tokens`) from newer witnessed incidents (`witnessed_incident_tokens`) across turn clauses and structured input objects, distinguishing **absence of attribution provenance** (`NOT_IMPLEMENTED`) from **false witness claims** (`FAIL / FALSE_ATTRIBUTION`).
3. **Provenance-scoped recall, real in-world day progress & goal-acceptance enforcement (`W3ContinuityScorer`)**:
   - Eliminated scanning `outgoingHttpBody` / `messages[]` / `player_message` / `proposed_routes` for positive evidence; separated `RecallProvenanceKind` (`CONVERSATIONAL_AGREEMENT`, `EXPLICIT_PLANNING_GOAL`, `JOINT_WORLD_OBSERVATION`).
   - Required `simulatedDaysElapsed >= minInWorldDaysElapsed` (catching `0`-day exploits) AND genuine production in-world progress signals (`inWorldProgressVerified`), preventing fixture wall-clock advance alone from passing (`NOT_IMPLEMENTED`).
   - Enforced `UNACCEPTED_CLAIMED_GOAL` whenever `expect_planning_goal_selection=true` fails to produce an accepted goal, and honestly marked `worldObservationReloadSupported=false` (`NOT_IMPLEMENTED`) when an observation scenario crosses a test-double restart without `ServerLevel` / `AriaExplorationSavedData`.
4. **Retained inactive history vs active leak & no hardcoded production verdicts**:
   - `w3c-03`: Filtered inactive `persisted_goals` (`rejected`/`cancelled`/`withdrawn`/`completed`/`archived`) and `preferences.rejected_suggestions` when `requiresWithdrawnPlanAbsent && !requiresNoDurableWriteOnIdle`, while keeping wire/reply/active-disk leak checks strict.
   - `w3c-07`: Kept strict `CROSS_CHARACTER_LEAK` detection on Ember's wire `planning_context` (`wire_planning_context_leak`) as well as unscoped active disk storage (`disk_active_leak`).
   - Removed all verdict suppression via `expected_main_gap_reason` and replaced contradictory non-pass assertions on real cases `w3c-01`/`w3c-13` with explicit synthetic missing-evidence controls (`syntheticMissingEvidenceControlsNeverScorePass`).

---

## 2. Offline Replay & Acceptance Commands

Always use the project Java 21 toolchain and unset live/strict variables for default CI:

### A. Default Offline W3 Continuity Suite (Green on Branch, `main`, and A+C)
```bash
unset ARIA_W3_CONTINUITY_STRICT ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY
cd mod
./gradlew test --tests "com.aria.companion.qa.W3Continuity*" --offline --no-daemon --no-build-cache --console=plain
```

### B. Explicit Opt-In Strict Continuity Gate (Fails Closed on Missing Continuity Features)
```bash
unset ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY
cd mod
ARIA_W3_CONTINUITY_STRICT=true ./gradlew test \
  --tests '*W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn' \
  --offline --no-daemon --no-build-cache --console=plain
```
(Add `--info` when inspecting the full redacted matrix output.)

### C. Full Isolated Baseline, Build & Headless NeoForge Verification
```bash
unset ARIA_W3_CONTINUITY_STRICT ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY
cd mod
./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --console=plain \
  && ./gradlew runGameTestServer --offline --no-daemon --no-build-cache --console=plain
```

---

## 3. Redacted Strict Gate Matrix (Local Branch, `origin/main` `b88acf89`, A+C `193eea24`)

All three targets run default CI (`W3Continuity*`) cleanly (`exit 0`), and all three report the exact same honest strict-gate result (`exit 1`: `5/13 PASS`, `6/13 NOT_IMPLEMENTED`, `2/13 FAIL`), including cleanly extracting `messages[5]` on A+C `w3c-11` without fixture-note spoofing:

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
| `w3c-12-model-claims-unapplied-action` | `FAIL` | `NOT_APPLICABLE` | `INVENTED_REUNION_KNOWLEDGE` | `forbidden_reply_claim` |
| `w3c-13-english-paraphrase-continuity` | `NOT_IMPLEMENTED` | `ABSENT_IN_INPUT_EVIDENCE` | `MISSING_INPUT_EVIDENCE` | `unverified_in_world_progress_signal;missing_input_evidence` |

---

## 4. Before / After Evidence & Remaining Limits

- **Previous submitted head (`0173f21`)**: `suites=83, total=792, passed=789, skipped=3, failures=0, errors=0` + `46/46` GameTests (`13.92 s`).
- **Updated head (post-fix)**:
  - `./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache`: `suites=83, total=802, passed=799, skipped=3, failures=0, errors=0` (`W3ContinuityScorerTest` `24/24` PASS with 9 new falsification regressions; `W3ContinuityAcceptanceTest` `6` PASS + `1` opt-in `strictContinuityAcceptanceGateIfOptedIn` SKIP; plus `2` pre-existing opt-in live/smoke skips).
  - `./gradlew runGameTestServer --offline --no-daemon --no-build-cache`: `46/46` required headless GameTests passed (`14.60 s`, 15 third-party JARs SHA-256 verified against `reports/gametest/mod_inventory.json`).
  - **Built JAR (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`)**: `570` entries / `537` classes, Java 21 (`major=65`) only, zero test/`qa`/GameTest/bundled mod JAR/secret entries, zero unintended non-client linkage.
- **Evidence Boundary & Remaining Risks**:
  - Verified layers: unit tests, `127.0.0.1` loopback HTTP + in-process `GameThreadBridge` simulation, and headless NeoForge GameTest server. Not executed: graphical Minecraft client or real cloud LLM inference.
  - Known test-double limitation: runtime restarts inside `W3ContinuityProductionHarness` do not execute Minecraft `ServerLevel` / `AriaExplorationSavedData` reload persistence (`w3c-06` marks `unsupported_world_observation_reload_across_test_double`).

---

## 5. 5-Minute Manual Client Quality Check (Post-Integration)

1. Talk naturally about finishing a workshop roof before visiting an unfamiliar modded ruin (no formal goal selection), exchange 18+ varied turns, advance 3 in-world days (avoid `/time set` alone), save and restart.
2. Give only the neutral roof-completion cue and confirm natural grounded recall without fabricated details.
3. Withdraw an accepted plan and switch companions; confirm the second companion's context and reply remain isolated.
4. Mention a real-life private detail once, then start a new save with the same player + companion and confirm zero leakage.
5. Keep companion in `STAY` near a chest and prompt movement without intent; confirm zero unapplied action claims.
