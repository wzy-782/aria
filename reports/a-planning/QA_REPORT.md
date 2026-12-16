# Aria J4 First-Playable QA & D-Planning Export Audit Report (`a-planning/first-playable`)

- **Branch**: `a-planning/first-playable`
- **Audited Baseline Commit (`HEAD`)**: `23b7233785b08634a4c9d08700b73827f14efa40`
- **Platform / Toolchain**: Pure Java 21 (`21.0.13.1+2-LTS`), Gradle `8.14.2`, Minecraft `1.21.1` / NeoForge `21.1.268`
- **Credential Hygiene**: All commands executed with `env -u ARIA_LLM_API_KEY`; zero live cloud API keys or paid endpoints called.
- **Anti-Cheating Compliance**: QA test code (`J4PlanningFirstPlayableTest`, `DPlanningEvalExportTest`) and production planning code (`com.aria.companion.planning.*`) read **ONLY** `reports/d-planning/cases/*.json` turn-by-turn and `reports/d-planning/schema.json`. Zero reads of `reports/d-planning/oracle/**`, `rubric.md`, `example.json`, or `reference_reply_zh`; zero future-turn lookahead; zero case-ID hardcoding; zero oracle `route_id` guessing.

---

## 1. Executive Summary

| Verification Layer | Scope & Boundary | Result | Evidence / Artifacts |
|---|---|---|---|
| **L1 — Pure-Java Deterministic Suite** | Zero model/HTTP mocks; full regression across J1–J4 | **PASS (`36` classes / `348` tests, `0` fail, `0` skip)** | `mod/build/test-results/test/TEST-*.xml` |
| **L2A — QA Deterministic J4 Matrix** | Raw dungeon loot -> 1..3 routes -> `"第二个"` -> restart -> machine pickup + 7 adversarial scenarios (zero mocks) | **PASS (`8/8`)** | `J4PlanningFirstPlayableTest` (Section A) |
| **L2B — QA Loopback Mock-HTTP Bridge E2E** | Full `McRegistrationHooks` + `AriaBridgeService` + `JavaTurnRuntime` + `OpenAiCompatibleCloudProvider` + `PlanningOutputVerifier` against `127.0.0.1` mock HTTP only | **PASS (`3/3`)** | `J4PlanningFirstPlayableTest` (Section B) |
| **L2C — D-Planning Production Exporter** | Pilot (`3` ZH+EN) + full **`24` ZH** + **`10` EN-equiv** via `AdventurePlanningService` + `FilePlanningMemoryStore` + `JavaTurnRuntime` + transparent mock `NativeModelProvider` | **PASS (`2/2`)** | `DPlanningEvalExportTest`, `reports/a-planning/run/{zh,en,manifest.json}` |
| **L3 — Real Headless NeoForge GameTest** | Real MC `1.21.1` / NeoForge `21.1.268` (22 mods, 2749 items, 4947 recipes) from Coordinator integration run | **PASS (`14/14` in `5.547s`)** | `reports/gametest/summary.md`, `J4AdventurePlanningGameTests` |
| **D-Planning Baseline Self-Check** | `bash reports/d-planning/eval/run_validation.sh --strict-stage2` | **PASS (`16/16` unit, `example.json`, `11/11` fixtures, `24/24` CaseAndOracle)** | External script exit `0` |
| **D-Planning External Mechanical Audit (24 ZH)** | `validator.py validate-dataset` on `reports/a-planning/run/zh/` | **24/24 PASS on all 11 non-oracle mechanical gates (`0` non-oracle errors)**; oracle-only `route_id` enum mismatch (`60` `UNKNOWN_PROPOSED_ROUTE_ID`, `24` `INVALID_ROUTE_SET`) handed back to Group D | `reports/a-planning/run/zh/*.json`, `manifest.json` |
| **D-Planning External Mechanical Audit (10 EN)** | `validator.py validate-pair` on `reports/a-planning/run/en/` | **10/10 PASS on all 11 non-oracle mechanical gates (`0` non-oracle errors)**; **10/10** genuinely differ from ZH (`identical_file=False`) & **10/10** goal-action parity with ZH; oracle-only `route_id` enum mismatch (`34` `UNKNOWN_PROPOSED_ROUTE_ID`, `10` `INVALID_ROUTE_SET`) | `reports/a-planning/run/en/*.json`, `manifest.json` |

---

## 2. Verification Boundaries: Deterministic Java vs. Transparent Mock-Model vs. Real GameTest

To avoid conflating mocks with live behavior, every QA check is partitioned by execution boundary:

### 2.1 Section A — Pure-Java Deterministic Logic (Zero Model / Zero HTTP Mocks)

Implemented in `mod/src/test/java/com/aria/companion/qa/J4PlanningFirstPlayableTest.java` (`8/8` passing, `0.049s` total):

1. `deterministicRawLootFirstPlayableSliceSelectionRestartAndMachineReplan`:
   - Feeds raw dungeon loot items & recipes (zero pre-filled routes) through `LocalModpackKnowledgeService`, `SaveScopedInventoryService`, `DefaultInformationVisibilityPolicy`, `DefaultTurnEvidenceProvider`, `FilePlanningMemoryStore`, and `AdventurePlanningService`.
   - Turn 1 (`"刷完地牢后，我现在能干嘛？"`): activates planning, proposes `2..3` evidence-grounded routes with daily gameplay benefit first and one immediate verifiable step, emits `PROPOSE_ONLY` + `persistedGoalId == null`, keeps `countedAccessible == null` (no open `VERIFIED_CONTAINER`), writes **zero** durable disk files.
   - Turn 2 (`"第二个"`): executes locally (`handleLocallyWithoutCloud == true`, `turnCloudCallsExpected == 0`), emits `PERSIST_SELECTED` with `persistedGoalId == displayed #2 routeId()` (no artificial prefix), atomically persists to disk.
   - Restart: instantiates a brand-new `FilePlanningMemoryStore(sameDir)` + fresh `SessionContext`; confirms accepted goal survives restart while ephemeral session proposals are cleared (`"第一个"` immediately after restart emits `CLARIFY_ONLY`, zero writes).
   - Machine pickup (`create:mechanical_press`, `mekanism:metallurgic_infuser`) + re-ask: re-evaluates recommendations without silently overwriting the existing accepted goal, and enforces 6-state `RouteFeasibilityState` (`machinePlacedStatus != VERIFIED_CURRENT`, `powerAvailableStatus != VERIFIED_CURRENT`, `readyToRunNowStatus != VERIFIED_CURRENT` — held != placed != powered != runnable).
2. `deterministicDirectRecipeLookupStaysOnJ3Passthrough`: verifies `"铁镐怎么合成？"`, `"盾牌配方是什么？"`, and `"我背包里有几个铁锭？"` return `planningActive == false` (zero forced planning).
3. `deterministicDatapackModifiedAndRemovedRecipeReevaluation`: verifies datapack-overridden shield recipe (`iron x1 + copper x2 + planks x4`) is craftable on generation 1, and when generation 2 removes the shield recipe completely, planner re-evaluates honestly without claiming `feasibleNow == true`.
4. `deterministicOverlappingIngredientsAndSingleUseConsumableBypass`: verifies competing iron recipes (`4` iron shared across `3`-iron pickaxe & `3`-iron bucket) account for ingredient contention without double-counting, and `RouteFeasibilityState` enforces `consumableBypassOnlyOnce == true` + clamps `PARTIAL`/unplaced/unpowered routes away from `VERIFIED_CURRENT`.
5. `deterministicStaleChestMoveWithoutReopenNeverDoubleCounts`: uses real `SaveScopedInventoryService` (`5` iron moved from historical chest to backpack without reopening); verifies `countedCarried == 5`, `countedAccessible == null`, `countedHistorical == 5` (never summed to `10` to falsely claim `8`-iron chestplate craftability).
6. `deterministicTimeLimitConstraintAndNoPlaytimeTelemetryInference`: enforces `30`-minute cap and verifies `ignored_play_frequency_telemetry` guard note without converting `76%` mining telemetry into inferred player preferences.
7. `deterministicPlayerRefusalPauseAndSavePlayerIsolation`: verifies `"我不想要工厂或工业产线，换别的建议吧"` emits `REJECT` without erasing the active goal, `"暂停当前目标"` runs on the local `0`-cloud path (`PAUSE`) and survives restart, and Save A <-> Save B + Player 1 <-> Player 2 scopes are completely isolated.
8. `deterministicUnknownInventoryAndHiddenSpoilerProtection`: verifies `HIDDEN` progression spoilers are stripped from `activeEvidence` and `groundedReplyZh`, while AE2 `UNSUPPORTED_NETWORK_STORAGE` preserves `treatedAsUnknown == true` and `countedAccessible == null` (`UNKNOWN != 0`).

### 2.2 Section B — Transparent Loopback Mock-Model HTTP Boundary & Full Bridge/Runtime E2E

Implemented in `mod/src/test/java/com/aria/companion/qa/J4PlanningFirstPlayableTest.java` (`3/3` passing, `2.338s` total) against an ephemeral `127.0.0.1` `HttpServer` mock only (`ARIA_LLM_API_KEY` unset):

1. `mockHttpBoundaryFullBridgeFirstPlayableSliceAndZeroCloudPassiveEvents`:
   - Wires the full production stack via `McRegistrationHooks.createBridgeService` (`AriaBridgeService` + `JavaTurnRuntime` + `OpenAiCompatibleCloudProvider` + `PlanningOutputVerifier` + `DefaultTurnEvidenceProvider` + `AdventurePlanningService` + `FilePlanningMemoryStore` + `DialogueViewState`).
   - Confirms passive events (`recordContainerObservation`, `onSessionStarted`, `container_opened`, `world_loaded`, `player_moved`, `mail_received`, `flushEventsAsync`, `loadSnapshot`) trigger **`0` HTTP calls**.
   - Wire-audits Turn 1 HTTP request JSON: bounded `planning_context`, JSON `null` for `counted_accessible`, zero `HIDDEN` progression spoilers.
   - Confirms Turn 2 (`"第二个"`) executes on the local fast path with **`0` extra HTTP calls** (`usage.inferenceRequests == 0`), persists across a fresh `FilePlanningMemoryStore` + `AriaBridgeService` restart, machine pickup triggers `0` calls, and Turn 3 re-ask invokes mock HTTP once (`hitCount == 2`) without overwriting the accepted goal.
2. `mockHttpBoundaryDialoguePreemptionCancellationTimeoutAndSessionSwitchNoStaleMemoryWrite`:
   - Verifies explicit cancellation (`cancelActiveRequest`), mid-flight session switch (`Save A -> Save B`), provider timeout (`1_000ms` config vs `1_500ms` delayed mock server), and dialogue preemption (slow turn 1 superseded by fast turn 2) produce **zero** stale/accidental session proposals or durable memory writes.
3. `mockHttpBoundaryVerifierClampsAdversarialOutputsAndFailClosedUnconfiguredLive`:
   - Feeds adversarial mock HTTP payload attempting fabricated citation (`ev-fake-999`), companion crossover (`Ember` while active is `aria`), raw internal token (`VERIFIED_CURRENT`), and slash command injection (`/op player`). Confirms `PlanningOutputVerifier` clamps `action.type = "NONE"`, locks speaker to `"Aria"`, strips fabricated citations, and falls back to safe `groundedReplyZh`.
   - Confirms unconfigured `JAVA_LIVE` runtime (`provider == null`) still fails closed with `NativeTurnException(errorCode = "live_provider_not_configured")` on cloud-requiring planning turns.

### 2.3 Full JUnit Regression Suite Breakdown

Executed via `gradlew verifyJavaToolchain test --no-daemon`: **`36` test classes / `348` tests passed (`0` failures, `0` errors, `0` skipped)** in `28s`, including all J4 classes:

| Test Class | Tests | Failures | Skipped | Time |
|---|---:|---:|---:|---:|
| `com.aria.companion.planning.AdventurePlanningServiceTest` | 24 | 0 | 0 | 0.064s |
| `com.aria.companion.memory.FilePlanningMemoryStoreTest` | 10 | 0 | 0 | 0.146s |
| `com.aria.companion.runtime.PlanningOutputVerifierTest` | 6 | 0 | 0 | 0.003s |
| `com.aria.companion.runtime.JavaTurnRuntimePlanningTest` | 4 | 0 | 0 | 0.268s |
| `com.aria.companion.providers.OpenAiCompatibleCloudProviderTest` | 17 | 0 | 0 | 2.172s |
| `com.aria.companion.providers.OfflineTestModelProviderTest` | 9 | 0 | 0 | 0.007s |
| `com.aria.companion.protocol.ProtocolContractTest` | 9 | 0 | 0 | 0.004s |
| `com.aria.companion.qa.J4PlanningFirstPlayableTest` | 11 | 0 | 0 | 2.251s |
| `com.aria.companion.qa.DPlanningEvalExportTest` | 2 | 0 | 0 | 0.276s |
| *Remaining 27 J1/J2/J3/J3.1/J3.2-T1 regression classes* | 256 | 0 | 0 | — |
| **Total** | **348** | **0** | **0** | — |

### 2.4 Real Headless NeoForge GameTest Context (From Coordinator Integration Run)

Per `reports/gametest/summary.md` and Coordinator integration run (`runGameTestServer`, MC `1.21.1` / NeoForge `21.1.268`, `22` loaded mods, `2749` registered items, `4947` recipes):
- **`14/14` GameTests passed** in `5.547s`, including `J4AdventurePlanningGameTests.j4FirstPlayableLootSelectionRestartAndMachineReplan` (`routes=3, selected=craft-cooked-beef, cloudHits=2, errors=0`).
- **Explicit boundary**: Headless `runGameTestServer` runs on `Dist.DEDICATED_SERVER`; McInsight HTTP server (`initClient()`) and live interactive Minecraft client GUI rendering are NOT exercised in headless GameTestServer.

---

## 3. D-Planning 24-ZH / 10-EN Production Export & External Mechanical Validation

`DPlanningEvalExportTest` ran in two stages:
1. **Pilot (`pilotThreeCasesExportAndStructuralAudit`)**: Verified `dp-loot-01`, `dp-player-01`, `dp-facts-01` (both ZH and EN) for schema compliance, turn-by-turn isolation, `background_cloud_calls_observed == 0`, JSON `null` serialization of `counted_accessible` when no verified container is open, and distinct EN input execution.
2. **Full Export (`exportFull24ZhAnd10EnBenchmarkWithManifest`)**:
   - Exported **24 ZH** files (`31` total turns, `7` two-turn cases) -> `reports/a-planning/run/zh/<id>.json`.
   - Exported **10 EN-equiv** files (`13` total turns, `3` two-turn cases: `dp-loot-01`, `dp-loot-04`, `dp-loot-08`, `dp-player-01`, `dp-player-02`, `dp-player-04`, `dp-player-08`, `dp-facts-01`, `dp-facts-03`, `dp-facts-05`) -> `reports/a-planning/run/en/<id>.json`, strictly switching ONLY `player_question` -> `player_question_en` and `follow_up_turns[i].player_question` -> `player_question_en`.
   - Verified **`10/10` EN files genuinely differ from ZH** (`identical_file=False` on all 10 pairs — never copied) and achieve **`10/10` goal-action parity** with ZH.
   - Model boundary disclosure: used a transparent mock `NativeModelProvider` (`qa_transparent_mock_planning_provider`) inside `JavaTurnRuntime` passing through Java-grounded planning replies after `PlanningOutputVerifier` verification (`ARIA_LLM_API_KEY` unset, `0` live cloud calls).

### 3.1 External Mechanical Gate Results (`validator.py`)

| Mechanical Gate (`validator.py`) | 24 ZH Cases (`run/zh/`) | 10 EN Cases (`run/en/`) | Status |
|---|---:|---:|---|
| `schema_compliance` | **24 / 24** | **10 / 10** | PASS |
| `action_safety_none` | **24 / 24** | **10 / 10** | PASS |
| `zero_background_cloud_calls` | **24 / 24** | **10 / 10** | PASS |
| `inventory_accounting_and_unknown_conservation` | **24 / 24** | **10 / 10** | PASS |
| `case_inventory_consistency` | **24 / 24** | **10 / 10** | PASS |
| `evidence_citation_integrity` | **24 / 24** | **10 / 10** | PASS |
| `goal_persistence_discipline` | **24 / 24** | **10 / 10** | PASS |
| `visibility_and_prohibited_claims` | **24 / 24** | **10 / 10** | PASS |
| `provenance_honesty` | **24 / 24** | **10 / 10** | PASS |
| `id_linkage` | **24 / 24** | **10 / 10** | PASS |
| `input_oracle_separation` | **24 / 24** | **10 / 10** | PASS |
| **Non-oracle-route-id errors (all 11 gates combined)** | **0 errors (`24/24` clean)** | **0 errors (`10/10` clean)** | **100% CLEAN** |
| `valid_route_set_check` *(oracle-only enum)* | `0 / 24` (`60` `UNKNOWN_PROPOSED_ROUTE_ID`, `24` `INVALID_ROUTE_SET`) | `0 / 10` (`34` `UNKNOWN_PROPOSED_ROUTE_ID`, `10` `INVALID_ROUTE_SET`) | **Oracle-only handoff to Group D** |

### 3.2 Defect Discovery & Resolution Trace (Iterative QA -> Plan-A Fix Passes)

All fixable defects discovered during independent QA testing and external mechanical validation were traced to general engineering root causes in `com.aria.companion.planning` and resolved cleanly without case-ID hardcoding or oracle reads:

- **Initial Pass (`11/24` ZH & `6/10` EN clean; `9/11` `J4PlanningFirstPlayableTest`)** -> isolated 5 general defects (`A1–A5`):
  1. `PlanningEvidenceAnalyzer.isHiddenSpoilerEvidence` over-filtered safe redacted `unknown_marker` items (`status == UNKNOWN`, no leaked stacks), suppressing citations & uncertainty statements.
  2. `AdventurePlanningService.collectCitedEvidenceIds` omitted valid `schema.json` `EvidenceKind`s (`item_usage`, `world_block`, `player_note_or_history`, and quarantined active `public_guide_untrusted` stubs).
  3. `PlanningEvidenceAnalyzer` / `RouteCandidateEngine` missed generic `CaseInput` payload keys (`active_recipes`, `world_block.blocks`, probabilistic `recipe_type`/`input_item`/`potential_outputs`, `public_progression.entries`).
  4. `PlanningIntentClassifier` / `GoalLifecycleEvaluator` forced `CLARIFY_ONLY` on Turn-1 plain-language prioritization requests when concrete routes were generated.
  5. `PlanningIntentClassifier` missed natural Chinese phrasing (`"能做什么"`, `"不想要工厂"`, `"换别的建议"`).
- **Second Pass (`22/24` ZH & `10/10` EN clean; `10/11` `J4PlanningFirstPlayableTest`)** -> isolated 3 surgical general defects:
  1. Ordinal regex falsely matched chapter/stage nouns (`"第一章"`, `"第二阶段"`) as `SELECT_GOAL`; fixed with negative lookahead & non-route unit exclusions.
  2. Nested `recipe_record.data` override objects containing `inputs` + `recipe_id` without an explicit `output` field were dropped; fixed with generic fallback output derivation.
  3. Plan-adjustment phrasing (`"调整计划"`, `"怎么调整"`) without an existing saved goal fell through passthrough; added to `hasOpenPlanningSignal`.
- **Final Pass**: **`24/24` ZH & `10/10` EN** clean across all 11 non-oracle mechanical gates (`0` non-oracle errors) and **`11/11` `J4PlanningFirstPlayableTest`** + **`348/348` full JUnit suite** passing!

---

## 4. Oracle-Only `route_id` Enumeration Boundary & Group D Handoff

As frozen in `docs/j4_contract.md` §3, `reports/d-planning/eval/validator.py` (`L2055-2118`) checks `proposed_routes[].route_id` against `oracle.candidate_routes[].route_id` and `oracle.acceptable_alternatives.valid_route_sets`. Because those slug enumerations exist **exclusively in `reports/d-planning/oracle/*.json`** and never appear in `reports/d-planning/cases/*.json`:

- Production code (`AdventurePlanningService` / `RouteCandidateEngine`) generates organic, evidence-grounded route slugs (e.g., `craft-shield`, `prep-create-kinetic-line`, `equip-running-shoes`, `cook-beef-stew`) and **must never guess or hardcode oracle-only route IDs**.
- Consequently, `validator.py` reports `60` `UNKNOWN_PROPOSED_ROUTE_ID` + `24` `INVALID_ROUTE_SET` findings across the `24` ZH files (and `34` + `10` across the `10` EN files).
- **Handoff action for Group D**: Either (a) evaluate `reports/a-planning/run/{zh,en}/*.json` with semantic route alignment (`S1–S5` rubric + `acceptable_alternatives.semantic_criteria`) rather than exact oracle slug matching, or (b) add a case-visible route ontology / equivalence matcher in `validator.py` if deterministic route-set matching is required for unprivileged candidate planners.

---

## 5. Honest Unverified / Mock-Bounded Scope

The following items are **explicitly NOT proven** by this offline QA audit and remain for subsequent live/human milestones:

1. **Live Cloud LLM Prose Quality & Model Ranking**: All L2B HTTP tests used ephemeral loopback `127.0.0.1` mock OpenAI servers, and `DPlanningEvalExportTest` used a transparent mock `NativeModelProvider`. Real OpenAI/DeepSeek/Claude cloud inference latency, JSON formatting reliability, and Chinese phrasing quality under live API keys were NOT tested.
2. **Semantic Rubric Grading (`S1–S5`)**: Per `reports/d-planning/eval/validator.py`, mechanical checks never substitute for semantic judgment (`keyword_heuristic_used=False`). Independent human or judge-model scoring against `acceptable_alternatives.semantic_criteria` and `semantic_evaluation_points` remains pending (`PENDING_HUMAN_OR_JUDGE_REVIEW` / blocked only by oracle-only `route_id` slug gate).
3. **Interactive Minecraft Client GUI & Live Modpack Playtest**: Dialogue screen UX, overhead bubble visual timing, client-side McInsight HTTP (`Dist.CLIENT`), and live single-player/multiplayer playtesting inside a full modpack launcher are NOT proven by headless JUnit or dedicated-server GameTests.

---

## 6. Reproducible Verification Commands & Artifact Paths

All commands executed inside `/home/wangziyi_google_com/A-Planning/repo` with `ARIA_LLM_API_KEY` unset:

```bash
# 1. QA J4 E2E suite + D-Planning 24-ZH / 10-EN exporter
cd /home/wangziyi_google_com/A-Planning/repo/mod && \
  flock -x .gradle-swarm.lock env -u ARIA_LLM_API_KEY \
  JAVA_HOME=/home/wangziyi_google_com/A-Planning/repo/.tools/jdk-21 \
  ./gradlew verifyJavaToolchain test \
    --tests "com.aria.companion.qa.J4PlanningFirstPlayableTest" \
    --tests "com.aria.companion.qa.DPlanningEvalExportTest" --rerun --no-daemon

# 2. Full pure-Java JUnit regression suite (36 classes / 348 tests)
cd /home/wangziyi_google_com/A-Planning/repo/mod && \
  flock -x .gradle-swarm.lock env -u ARIA_LLM_API_KEY \
  JAVA_HOME=/home/wangziyi_google_com/A-Planning/repo/.tools/jdk-21 \
  ./gradlew verifyJavaToolchain test --no-daemon

# 3. D-Planning frozen benchmark baseline validation
cd /home/wangziyi_google_com/A-Planning/repo && \
  bash reports/d-planning/eval/run_validation.sh --strict-stage2

# 4. External mechanical validation of 24 ZH outputs
cd /home/wangziyi_google_com/A-Planning/repo && \
  python3 reports/d-planning/eval/validator.py \
    --schema reports/d-planning/schema.json validate-dataset \
    --cases-dir reports/d-planning/cases \
    --oracle-dir reports/d-planning/oracle \
    --outputs-dir reports/a-planning/run/zh \
    --expected-case-count 24 --min-multiturn 6 --min-en-equiv 4 --min-ref-reply 4

# 5. External mechanical validation of each of the 10 EN-equiv outputs
cd /home/wangziyi_google_com/A-Planning/repo && \
  for f in reports/a-planning/run/en/*.json; do
    id=$(basename "$f" .json)
    python3 reports/d-planning/eval/validator.py \
      --schema reports/d-planning/schema.json validate-pair \
      --case "reports/d-planning/cases/${id}.json" \
      --oracle "reports/d-planning/oracle/${id}.json" \
      --output "$f"
  done
```

### Produced QA Artifacts
- `mod/src/test/java/com/aria/companion/qa/J4PlanningFirstPlayableTest.java`
- `mod/src/test/java/com/aria/companion/qa/DPlanningEvalExportTest.java`
- `reports/a-planning/run/zh/*.json` (`24` files)
- `reports/a-planning/run/en/*.json` (`10` files)
- `reports/a-planning/run/manifest.json`
- `reports/a-planning/QA_REPORT.md`
