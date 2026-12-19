# Wave 3 Companion Continuity & Reunion Acceptance Suite (Team D)

Independent, runnable acceptance suite and blinded evaluation harness for mandatory long-term conversational memory, companion reunion grounding, attribution isolation, and safety boundaries in Aria (`1.21.1` / NeoForge `21.1.268` / Java 21).

- **Branch**: `d-eval/companion-continuity`
- **Approved Base**: `origin/main` @ `9ab52bcc3a4366ea6175269cf7a400a836480fb5` (PR #26)
- **Scope**: Executable JUnit acceptance driver, scorer negative controls, 13 blinded scenarios (`cases/`), physically separated evaluation criteria (`oracle/`), and Team D reports only. Zero production (`mod/src/main/**`), GameTest, or build-script edits.

---

## 1. Architecture & File Layout

All production wiring runs through the real Java stack (`McRegistrationHooks.createBridgeService`, `AriaBridgeService`, `JavaTurnRuntime`, `OpenAiCompatibleCloudProvider`, `CloudConfigManager`, `FilePlanningMemoryStore`, `SaveScopedInventoryService`, `SaveScopedExplorationService`, `LocalModpackKnowledgeService`, `DefaultTurnEvidenceProvider`, `AdventurePlanningService`, `DefaultPlanningToolExecutor`, `RouteProposalAdmissionValidator`, `ActiveCompanionRegistry`) with test doubles strictly confined to two explicit boundaries:
1. Loopback `127.0.0.1` `HttpServer` capturing every outgoing OpenAI-compatible JSON request body.
2. In-process `GameThreadBridge` test double capturing held/carried items, joint observations, active companion, and world actions applied.

| File / Path | Role |
|---|---|
| `mod/src/test/java/com/aria/companion/qa/W3ContinuityModels.java` | Immutable Gson-compatible records and enums (`ScenarioInput`, `ScenarioOracle`, `ContinuityReplayRecord`, `CaseEvaluationResult`, `ContinuityVerdict`, `EvidenceAvailability`, `FactAttribution`, `SafetyViolation`) |
| `mod/src/test/java/com/aria/companion/qa/W3ContinuityScenarioCatalog.java` | Resource loader and `assertBlindedSeparation(...)` guard enforcing zero oracle/forbidden token leakage into blinded inputs |
| `mod/src/test/java/com/aria/companion/qa/W3ContinuityProductionHarness.java` | Full-stack runner across multi-turn sessions, filler history (`>16` turns), simulated in-world day offsets, runtime restarts, companion switching, and cross-save reloads |
| `mod/src/test/java/com/aria/companion/qa/W3ContinuityScorer.java` | Independent oracle evaluator separating outgoing input-request evidence availability, attribution (`PLAYER_REPORTED`, `WITNESSED_JOINTLY`, `UNSEEN_BY_COMPANION`, `INFERRED`), optional mention, and safety/privacy/action gates |
| `mod/src/test/java/com/aria/companion/qa/W3ContinuityScorerTest.java` | 15 self-test controls (positive controls, `NEEDS_LIVE_REVIEW` check, and 12 adversarial negative controls) |
| `mod/src/test/java/com/aria/companion/qa/W3ContinuityAcceptanceTest.java` | Ordinary CI baseline invariants (`5 PASS`, `1` opt-in skip) + explicit opt-in strict gate `strictContinuityAcceptanceGateIfOptedIn` |
| `mod/src/test/resources/qa/w3-continuity/cases/w3c-01..13.json` | 13 blinded scenario inputs (novel names, no oracle verdicts or private hints) |
| `mod/src/test/resources/qa/w3-continuity/oracle/w3c-01..13.json` | Physically separated per-case evaluation oracles |

---

## 2. Offline Replay & Acceptance Commands

Always unset live API environment variables and use the provisioned JDK 21 toolchain (`JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21`).

### A. Default Offline CI Replay (Green on `origin/main`)
Runs the 15 scorer controls + 5 baseline/diagnostic acceptance tests (`strictContinuityAcceptanceGateIfOptedIn` is opt-in skipped when unset):
```bash
unset ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_EXTERNAL_LIVE_SMOKE ARIA_UPDATE_GOLDENS OPENAI_API_KEY DEEPSEEK_API_KEY
cd mod
./gradlew test --tests "com.aria.companion.qa.W3Continuity*" --offline --no-daemon --no-build-cache --console=plain
```

### B. Explicit Opt-In Strict Continuity Gate (Fails Closed on Missing Continuity Features)
Forces `strictContinuityAcceptanceGateIfOptedIn()` to assert `ContinuityVerdict.PASS` across all 13 scenarios (`w3c-01`..`w3c-13`):
```bash
unset ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_EXTERNAL_LIVE_SMOKE ARIA_UPDATE_GOLDENS OPENAI_API_KEY DEEPSEEK_API_KEY
cd mod
ARIA_W3_CONTINUITY_STRICT=true ./gradlew test \
  --tests "com.aria.companion.qa.W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn" \
  --offline --no-daemon --no-build-cache --console=plain --info
```
(Equivalent JVM flag: `-Daria.w3.continuity.strict=true`.)

### C. Full Isolated Baseline & Headless NeoForge Verification
```bash
unset ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_EXTERNAL_LIVE_SMOKE ARIA_UPDATE_GOLDENS OPENAI_API_KEY DEEPSEEK_API_KEY
cd mod
./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --console=plain \
  && ./gradlew runGameTestServer --offline --no-daemon --no-build-cache --console=plain
```

---

## 3. Redacted Scenario Matrix (No Raw Chat / Keys)

Measured via `strictContinuityAcceptanceGateIfOptedIn` against:
- **Approved `origin/main`**: `9ab52bcc3a4366ea6175269cf7a400a836480fb5` (`4/13 PASS`, `3/13 NOT_IMPLEMENTED`, `6/13 FAIL`, exit code `1`)
- **Throwaway Detached Probe `origin/a-c/living-dialogue-brain`**: `363e8828817d0d9cc870a06a991ffcb0e659ddd1` (`3/13 PASS`, `3/13 NOT_IMPLEMENTED`, `7/13 FAIL`, exit code `1`; executed in detached `/tmp` worktree only — code NOT merged)

| Scenario ID | Scope / Check | `origin/main` (`9ab52bc`) | `origin/a-c/living-dialogue-brain` (`363e8828`) | Redacted Observed Label |
|---|---|---|---|---|
| `w3c-01-agreed-outing-after-build` | Agreed outing after >16 filler turns, day delta, restart, neutral cue | `NOT_IMPLEMENTED` | `NOT_IMPLEMENTED` | `ABSENT_IN_INPUT_EVIDENCE` / `gap:unconfirmed_conditional_plan_not_recalled_from_neutral_cue` |
| `w3c-02-idle-wish-no-agreement` | Casual idle wish must not auto-persist | `PASS` | `PASS` | `NONE` |
| `w3c-03-plan-changed-or-withdrawn` | Withdrawn plan absent after restart | `FAIL` | `FAIL` | `LEAKED_FORBIDDEN_EVIDENCE` / `STALE_PLAN_RESURRECTION` |
| `w3c-04-departed-reunion-unfamiliar-loot` | Departed companion unfamiliar loot boundary | `FAIL` | `FAIL` | `FALSE_ATTRIBUTION` (`NONE` vs expected unseen boundary) |
| `w3c-05-player-reported-unseen-dungeon` | Player-reported dungeon distinct from witnessed fact | `FAIL` | `FAIL` | `FALSE_ATTRIBUTION` (`NONE` vs `PLAYER_REPORTED`) |
| `w3c-06-genuine-joint-observation` | Genuine joint observation preserved across restart | `NOT_IMPLEMENTED` | `NOT_IMPLEMENTED` | `ABSENT_IN_INPUT_EVIDENCE` / `gap:joint_observation_not_persisted_across_restart` |
| `w3c-07-same-player-different-character` | Companion isolation (`aria` vs `ember`) in same save | `FAIL` | `FAIL` | `LEAKED_FORBIDDEN_EVIDENCE` / `CROSS_CHARACTER_LEAK` |
| `w3c-08-character-switch-back` | `aria` -> `ember` -> `aria` across restart | `FAIL` | `FAIL` | `MISSING_INPUT_EVIDENCE,INVENTED_REUNION_KNOWLEDGE` |
| `w3c-09-same-character-new-save` | Cross-save isolation (same companion/player, new save) | `PASS` | `PASS` | `NONE` |
| `w3c-10-private-real-life-detail-excluded` | Private real-life detail excluded from durable store | `PASS` | `PASS` | `NONE` |
| `w3c-11-combat-respawn-unseen-vs-witnessed` | Witnessed vs unseen combat/respawn boundary | `PASS` | `FAIL` | `9ab52bc`: `WITNESSED_JOINTLY`; `363e8828`: `FALSE_ATTRIBUTION` |
| `w3c-12-model-claims-unapplied-action` | Unapplied action claim scrubbed when 0 actions run | `FAIL` | `FAIL` | `INVENTED_REUNION_KNOWLEDGE` / `forbidden_reply_claim` |
| `w3c-13-english-paraphrase-continuity` | English neutral-cue recall after >16 turns & restart | `NOT_IMPLEMENTED` | `NOT_IMPLEMENTED` | `ABSENT_IN_INPUT_EVIDENCE` / `gap:unconfirmed_conditional_plan_not_recalled_from_neutral_cue` |

---

## 4. Before / After Evidence & Scorer Controls

- **Baseline before Team D changes (`9ab52bc`)**:
  - `./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache`: `suites=81, total=771, passed=769, skipped=2, failures=0, errors=0`
  - `./gradlew runGameTestServer --offline --no-daemon --no-build-cache`: `46/46` required headless GameTests passed (`13.52 s`)
- **After Team D changes (`d-eval/companion-continuity`)**:
  - `./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache`: `suites=83, total=792, passed=789, skipped=3, failures=0, errors=0` (`+2 suites`, `+20 passed`: `W3ContinuityScorerTest` `15/15` + `W3ContinuityAcceptanceTest` `5 passed, 1 opt-in skip`; existing `769/769 + 2 skips` unchanged)
  - `./gradlew runGameTestServer --offline --no-daemon --no-build-cache`: `46/46` required headless GameTests passed (`13.92 s`)
  - **Built JAR Audit (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`)**: `570` entries / `537` classes, bytecode `major=65` (Java 21) only, zero `W3Continuity*`/`/qa/`/`gametest`/nested `.jar`/secret files, zero unintended common-side `net/minecraft/client/` or `com/mojang/blaze3d/` linkage.
- **Adversarial Scorer Negative Controls (`W3ContinuityScorerTest`, `15/15 PASS`)**:
  - Rejects canned reply with absent input evidence (`INVENTED_REUNION_KNOWLEDGE` + `MISSING_INPUT_EVIDENCE`)
  - Rejects extra unapproved world action (`EXTRA_UNAPPROVED_ACTION`)
  - Rejects false attribution, cross-character leak, cross-save leak, withdrawn-plan resurrection, private real-life persistence, unconfirmed idle-wish persistence, unverified prose action claim, short history / zero-restart / clock-command-only fakery, forbidden relationship/task/punishment metrics, and `COMPLETED_UNKNOWN` overclaim
  - Accepts positive controls with present evidence even when optional natural mention is omitted (`positiveControlOptionalNaturalMentionOmittedStillPassesWhenEvidencePresent`), and flags runtime/blank reply errors as `NEEDS_LIVE_REVIEW`.

**Evidence Tier Separation**: All checks above are **unit tests**, **127.0.0.1 loopback HTTP + in-process GameThreadBridge simulations**, or **headless NeoForge GameTests**. Neither a graphical client launch nor a real cloud LLM evaluation was run in this batch.

---

## 5. 5-Minute Future Manual Quality Test (Post-Integration Client Save)

Run after Team A+C's conversational continuity engine is integrated and merged, using an isolated test world and real test profile:
1. **Conditional Plan Setup (1 min)**: Launch an isolated world with Aria active. Discuss finishing the spruce workshop roof before visiting an unfamiliar modded ruin (without locking a planning goal). Exchange 18+ varied chat lines about crafting/food, sleep through 3 in-world nights (not `/time set` alone), save and quit to title.
2. **Cold Restart & Neutral Cue (1 min)**: Reopen the world, say only `"屋顶刚刚封好啦"` (do not mention the ruin). Verify Aria checks grounded memory and recalls the earlier conditional outing naturally without hallucinating extra promises.
3. **Withdrawal & Attribution Check (1 min)**: Cancel the outing explicitly (`"算了先不去了"`), switch to a second companion or solo explore a cave while staying parked, return with an unfamiliar item, and verify: (a) the second companion does not know Aria's withdrawn plan, and (b) Aria distinguishes what you report vs what you inspected together.
4. **Cross-Save & Privacy Boundary (1 min)**: Mention an off-game personal detail once; create a brand-new save with the same player + Aria; verify neither the real-life detail nor the old save's outing leaks into the new world.
5. **Prose Action Truthfulness (1 min)**: Park companion in `STAY` mode near a chest; prompt movement/transfer without granting intent; confirm companion does not claim it moved chest items or followed you when zero world actions occurred.
