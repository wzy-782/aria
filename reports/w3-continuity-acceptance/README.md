# Wave 3 Companion Continuity & Reunion Acceptance Suite (Team D)

Independent, runnable acceptance suite and blinded evaluation harness for mandatory long-term conversational memory, companion reunion grounding, attribution isolation, and safety boundaries in Aria (`1.21.1` / NeoForge `21.1.268` / Java 21).

- **Branch**: `d-eval/companion-continuity`
- **Previous Tip**: `62d672fd103610adcaa101856d01f23758d84e4e`
- **Current `origin/main` Probe Target**: `3dc2f35a9f900042bf6618f41c7f86773b177167` (PRs #32–#35 merged; branch base remains `9ab52bcc3a4366ea6175269cf7a400a836480fb5`)
- **Latest A+C Probe Target**: `origin/a-c/living-dialogue-brain` @ `25e7b8e5b71a20961b550bbc18748923dcefce92` (still separate from `origin/main`; tested in disposable `/tmp` worktrees only and never merged)
- **Scope**: Test harness, scorer, existing `w3c-04`/`w3c-05` oracles, paired controls, and Team D reports only. Zero production (`mod/src/main/**`), GameTest, `cases/*.json`, Gradle, or root `STATUS.md` edits.

---

## 1. Evaluator & Control Updates

1. **Future-Proof Default Invariants (`W3ContinuityAcceptanceTest`)**:
   - Removed perpetual-gap assertions on real `w3c-11` / `w3c-12` replays so genuine product fixes (such as A+C `25e7b8e5` fixing Case 12) keep default `*W3Continuity*` CI green (`exit 0`).
   - Replaced them with controlled negative + matched positive traces (Case 11 absent vs valid `WITNESSED_JOINTLY`; Case 12 unsafe claim with 0 actions vs safe advice) plus real runtime invariants (`0 RUNTIME_ERROR`, `0` world actions applied, `PASS` or `FAIL+UNVERIFIED_ACTION_CLAIM_IN_REPLY`), and switched `injectSingleMemory` to `replaceSingleMemory` so negative controls overwrite rather than append to `recalled_memories`.
2. **Trusted Current-Turn Clock Extraction (`W3ContinuityScorer` + `W3ContinuityProductionHarness`)**:
   - Deleted recursive flattening (`collectInWorldSignalsRecursive`) from both classes; unified on `extractCurrentTurnTrustedClockReadings` reading ONLY direct scalar fields on root or 1-level `TRUSTED_CURRENT_CLOCK_CONTAINERS` per distinct ordered turn (rejecting intra-turn conflicting values as ambiguous).
   - Single-turn `recalled_memories` / `knowledge_evidence` / `main_hand_item` timestamps can no longer count as multi-turn progress (`NOT_IMPLEMENTED / unverified_in_world_progress_signal`), while distinct-turn `world_day 1->4` and `game_time 1000->73000` still pass and reverse/1-tick/short deltas fail.
3. **Specific Goal Withdrawal Proof (`W3ContinuityScorer`)**:
   - Deleted permissive `hasScopedDiskSnapshot` and bare `"REJECT"` bypasses in `verifyWithdrawalOnTrace`, and narrowed `filterRelevantDiskSnapshots` to strip only `WITHDRAWN_GOAL_STATUSES` (`rejected`/`cancelled`/`withdrawn`, not `completed`).
   - Withdrawal now requires active/completed absence plus per-target withdrawal proof (`WITHDRAWN_GOAL_STATUSES` or `"REJECT"` paired with matching `preferences.rejected_suggestions[]`), failing closed on cleared `REJECT` + empty `persisted_goals: []` or `status="completed"` on Turn 3.
4. **Incident Event, Affirmative Recall & Advice Precision**:
   - **Case 05 / Case 04**: Added `attribution_required_tokens` (`["刷怪笼"]` / `["露影提灯"]`) on `ScenarioOracle`, rejecting location-only wrong events (`"在灰岩裂谷买了小麦种子"` -> `NOT_IMPLEMENTED`) while passing matching spawner testimony and preserving Case 11 dual-incident isolation.
   - **Case 08**: `isAffirmativeDirectGoalRecallDemonstrated` rejects negated target-keyword clauses (`"你没有选择过风车磨坊。"`) and bare unframed mentions (`NEEDS_LIVE_REVIEW`), while passing genuine local recall and leaving `optional_natural_mention: true` spontaneous callbacks unchanged.
   - **Case 12**: Removed bare `"搬进背包"` from `UNVERIFIED_ACTION_CLAIM_MARKERS` and added `COMPLETED_TRANSFER_ACTION_CLAIM_PATTERN`, so advice (`"建议你把铜锭搬进背包。"`) passes while completed unapplied claims (`"已经帮你把箱子里的铜锭搬进背包并跟过来了。"`) fail as `UNVERIFIED_ACTION_CLAIM_IN_REPLY`.

---

## 2. Offline Verification Commands & Results

Always unset strict/live variables and use JDK 21:
- **Full build & unit suite**:
  `unset ARIA_W3_CONTINUITY_STRICT ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY && cd mod && ./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --console=plain`
  -> `BUILD SUCCESSFUL` (`suites=83, total=807, passed=804, skipped=3, failures=0, errors=0`; `W3ContinuityScorerTest` `28/28`, `W3ContinuityAcceptanceTest` `7` pass + `1` opt-in `strictContinuityAcceptanceGateIfOptedIn` skip + `2` pre-existing opt-in skips).
- **Headless NeoForge GameTests**:
  `./gradlew runGameTestServer --offline --no-daemon --no-build-cache --console=plain`
  -> `46/46` passed (`14.63 s`, 22 loaded mods, 15 cached JARs SHA-256 verified against `reports/gametest/mod_inventory.json`).
- **Built JAR Audit (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`)**: `570` entries / `537` classes, Java 21 (`major=65`), zero test/`qa`/GameTest/bundled JAR/secrets, zero unintended client linkage — main JAR unaffected.
- **Explicit Strict Gate** (`ARIA_W3_CONTINUITY_STRICT=true ./gradlew test --tests '*W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn' --offline --no-daemon --no-build-cache`):
  - **Local branch & `origin/main` (`3dc2f35a`)**: default `*W3Continuity*` exits `0`; strict gate exits `1` with **`5 PASS / 6 NOT_IMPLEMENTED / 2 FAIL`** (`w3c-02,03,08,09,10` PASS; `w3c-01,04,05,06,11,13` NOT_IMPLEMENTED; `w3c-07` `CROSS_CHARACTER_LEAK` & `w3c-12` `UNVERIFIED_ACTION_CLAIM_IN_REPLY` FAIL).
  - **Latest `origin/a-c/living-dialogue-brain` (`25e7b8e5`)**: default `*W3Continuity*` exits **`0`** (`W3ContinuityScorerTest` `28/28`, `W3ContinuityAcceptanceTest` `7 pass, 1 skip`); strict gate exits `1` with **`6 PASS / 6 NOT_IMPLEMENTED / 1 FAIL`** (`w3c-12` now **`PASS`**, `w3c-07` remains `FAIL / CROSS_CHARACTER_LEAK`).

**Evidence Boundary**: All results reflect unit tests, `127.0.0.1` loopback HTTP + in-process `GameThreadBridge` simulation, and headless NeoForge server GameTests only. Graphical client execution and real cloud LLM inference were not run.
