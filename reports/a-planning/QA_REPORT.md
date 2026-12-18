# Aria J4 First-Playable Stabilization & Integration QA Audit Report (`a-planning/first-playable`)

- **Branch**: `a-planning/first-playable` (stabilization & cross-team integration pass)
- **Integrated `origin/main` Commit**: `2cbd5d2a1504c7cd352d44733e516e369791502c` (merge commit `2817de27ff8c8275bcf48138225f4ffdc5b80ce0`)
- **Frozen D-Planning Dataset Baseline Commit**: `23b7233785b08634a4c9d08700b73827f14efa40`
- **Export Manifest (`reports/a-planning/run/manifest.json`)**: `run_record_version="1.0.0-run"`, `exported_at_utc="2026-12-16T22:37:47Z"`, `execution_mode="j4_simulated_offline"`, `planner_mode="j4_candidate"`, `model_info={"provider":"local-mock","model_id":"qa_transparent_mock_planning_provider","is_real_cloud_model":false}`, `uncommitted_diff_sha256="982fa632719589af8796f3329c2ba533c14b57c5d2141b9e1dc380f9e343df60"`
- **Platform / Toolchain**: Pure Java 21 (`21.0.13.1+2-LTS` Eclipse Temurin), Gradle `8.14.2`, Minecraft `1.21.1` / NeoForge `21.1.268`
- **Credential Hygiene**: Every build, test, GameTest, and export ran with `env -u ARIA_LLM_API_KEY`; `0` live cloud API keys or paid endpoints called.
- **Anti-Cheating & Scope Compliance**: Production planning code (`com.aria.companion.planning.*`), export code (`DPlanningEvalExportTest`), and QA tests (`J4PlanningFirstPlayableTest`) read **ONLY** `reports/d-planning/cases/*.json` turn-by-turn and `reports/d-planning/schema.json`. Zero reads of `reports/d-planning/oracle/**` or `reports/d-acceptance/adversarial/blind_oracle/**` to implement, tune, or guess route IDs; zero edits to `reports/d-acceptance/**`, `reports/d-planning/**`, `reports/gametest/**`, or Team B's `DefaultTurnEvidenceProvider.java` / `game/recipe/mods/*`; zero weakened or skipped tests; all acceptance runner `--out-json` outputs written strictly under `/tmp/`.

---

## 1. Baseline vs. Integrated Feature Branch Comparison

To separate pre-existing upstream regressions cleanly from Team A's changes, clean `origin/main @ 2cbd5d2a` and integrated `a-planning/first-playable` are reported separately:

| Dimension | Clean `origin/main` Baseline (`2cbd5d2a`) | Integrated `a-planning/first-playable` (`2817de27` + stabilization fixes) | Delta / Attribution |
|---|---:|---:|---|
| **JUnit Test Classes** | `33` | `39` | `+6` Team A J4 test classes |
| **JUnit Total Tests (`--rerun-tasks`)** | `302` | `372` | `+70` Team A J4 unit / E2E / export tests |
| **JUnit Passed** | `301` | `371` | `+70` passed (`100%` of Team A tests pass) |
| **JUnit Failed (Pre-existing)** | `1` (`MachineEvidenceBlackBoxTest.test02`) | `1` (`MachineEvidenceBlackBoxTest.test02`) | **Exact pre-existing Team B `BUG-ME-001`** (untouched) |
| **JUnit Failed (Newly Introduced)** | `0` | **`0`** | **`0` regressions introduced by Team A** |
| **JUnit Errors / Skipped** | `0` / `0` | `0` / `0` | Zero skipped / disabled tests |
| **Production JAR Build (`jar`)** | — | **PASS** (`990,605` bytes, Java 21 `major=65`) | Clean artifact audit (`0` forbidden entries) |
| **Real Headless NeoForge GameTests** | `13/13` baseline | **`14/14` PASS (`5.537s`)** | `+1` J4 vertical-slice GameTest; `0` server errors |

### 1.1 Pre-Existing External Failures (Explicitly Separated from Team A)

1. **Team B `BUG-ME-001` (`MachineEvidenceBlackBoxTest.test02_normalVsDiagnosisWireVisibilityAndHeatCounterexamples()` at `:569`)**:
   - Observed identically on clean `origin/main @ 2cbd5d2a` (`/home/wangziyi_google_com/A-Planning/main-baseline`) and on `a-planning/first-playable`:
     `AssertionFailedError: PROCESS_HEATING with heat_requirement=UNKNOWN must not emit NONE notice; got: [已检索配方的热源需求为 NONE（配方结构未要求额外加热条件）。]`
   - Root cause lies in Team B's `DefaultTurnEvidenceProvider.resolveProcessHeating` (documented in `reports/b-machine-evidence/`). Left strictly untouched per Team B ownership; zero tests weakened or skipped.
   - All Team B unit suites (`CreateMachineEvidenceTest` `5/5`, `MekanismMachineEvidenceTest` `5/5`, `ModRecipeInterpretersTest` `16/16`) pass `26/26` on the integrated branch.
2. **Team D `acceptance_runner.py self-check` Git Empty-Directory Mismatch (`neg_01_empty_0_of_24`)**:
   - On any fresh git checkout/worktree of `origin/main @ 2cbd5d2a`, `reports/d-acceptance/adversarial/fixtures/neg_01_empty_0_of_24/` contains only `manifest.json` because git does not track empty `zh/` and `en/` subdirectories.
   - Consequently, `acceptance_runner.py self-check` reports `FIXTURE_EXPECTATION_MISMATCH` (`expected=["MISSING_EN_OUTPUT", "MISSING_ZH_OUTPUT"]`, `actual=["MISSING_EN_DIR", "MISSING_ZH_DIR"]`), causing `self-check` exit `1` (`14/15` adversarial fixtures matched). Left strictly untouched per read-only rule on `reports/d-acceptance/**`.

---

## 2. Independent Verification Layer Results

### 2.1 Layer 1 & 2 — Full Pure-Java & Loopback Mock-HTTP JUnit Suite (`--rerun-tasks`)

Executed via `gradlew verifyJavaToolchain test --rerun-tasks --no-daemon`: **`39` classes / `372` tests: `371` passed, `1` pre-existing Team B failure (`BUG-ME-001`), `0` errors, `0` skipped** (`36s`).

| Test Class | Tests | Passed | Failed | Skipped | Time | Scope |
|---|---:|---:|---:|---:|---:|---|
| `com.aria.companion.planning.AdventurePlanningServiceTest` | 30 | 30 | 0 | 0 | 0.093s | Pure-Java J4 planning, intent, cancel-goal, Team B token & `BUG-QA-01..03` regressions |
| `com.aria.companion.memory.FilePlanningMemoryStoreTest` | 11 | 11 | 0 | 0 | 0.160s | Atomic JSON persistence, reload, corruption recovery, cancel -> `REJECTED` persistence |
| `com.aria.companion.runtime.PlanningOutputVerifierTest` | 6 | 6 | 0 | 0 | 0.004s | Citation allowlist, companion isolation, fail-closed clamping |
| `com.aria.companion.runtime.JavaTurnRuntimePlanningTest` | 4 | 4 | 0 | 0 | 0.268s | Turn preemption, cancellation, timeout, session-stale commit fencing |
| `com.aria.companion.qa.J4PlanningFirstPlayableTest` | 12 | 12 | 0 | 0 | 2.259s | **9** zero-mock deterministic tests + **3** loopback `127.0.0.1` mock-HTTP E2E tests (incl. cancel-goal across restart) |
| `com.aria.companion.qa.DPlanningEvalExportTest` | 2 | 2 | 0 | 0 | 0.223s | 3-case pilot + full 24 ZH / 10 EN export + `1.0.0-run` manifest & ZH/EN invariant assertions |
| `com.aria.companion.providers.OpenAiCompatibleCloudProviderTest` | 17 | 17 | 0 | 0 | 2.168s | Loopback mock-HTTP wire serialization & redaction |
| `com.aria.companion.providers.OfflineTestModelProviderTest` | 9 | 9 | 0 | 0 | 0.007s | Offline deterministic test provider |
| `com.aria.companion.providers.CloudConfigManagerTest` | 3 | 3 | 0 | 0 | 0.052s | Config bounds & redaction |
| `com.aria.companion.protocol.ProtocolContractTest` | 9 | 9 | 0 | 0 | 0.005s | Shared protocol record invariants |
| `com.aria.companion.game.recipe.mods.CreateMachineEvidenceTest` | 5 | 5 | 0 | 0 | 0.008s | Team B Create evidence compatibility |
| `com.aria.companion.game.recipe.mods.MekanismMachineEvidenceTest` | 5 | 5 | 0 | 0 | 0.024s | Team B Mekanism evidence compatibility |
| `com.aria.companion.game.recipe.mods.ModRecipeInterpretersTest` | 16 | 16 | 0 | 0 | 0.010s | Team B recipe interpreter suite |
| `com.aria.companion.qa.MachineEvidenceBlackBoxTest` | 6 | 5 | **1** | 0 | 0.638s | **Pre-existing `origin/main` Team B `BUG-ME-001` (`test02:569`)** |
| *Remaining 25 J1/J2/J3/J3.1/J3.2-T1/Bridge/Inventory/Tools classes* | 237 | 237 | 0 | 0 | — | Full backward compatibility across all prior milestones |
| **Total** | **372** | **371** | **1** | **0** | — | **`0` Team A failures; `0` newly introduced failures** |

#### New QA Regression Coverage Added in Stabilization Pass (`J4PlanningFirstPlayableTest.java`)
- **Section A (`deterministicCancelledGoalPersistsRejectedAndNeverSilentlyReturnsAcrossRestart`)**: Proposes routes -> selects `#1` -> persists on disk -> sends `"取消当前目标"` (`PlanningGoalAction.REJECT`, `handleLocallyWithoutCloud == true`, `turnCloudCallsExpected == 0`) -> restarts with a fresh `FilePlanningMemoryStore` -> verifies `activeAcceptedGoals().isEmpty()`, `pausedGoals().isEmpty()`, persisted status is `PlanningGoalStatus.REJECTED`, and a subsequent open-ended advice turn neither revives the cancelled goal in `activeGoals` nor silently re-proposes it.
- **Section B (`mockHttpBoundaryFullBridgeFirstPlayableSliceAndZeroCloudPassiveEvents`, Turn 4)**: Sends `"取消当前目标"` over the full `McRegistrationHooks` + `AriaBridgeService` + `JavaTurnRuntime` + `FilePlanningMemoryStore` stack -> confirms **`0` extra loopback HTTP calls**, `action.type == "NONE"`, `usage.inferenceRequests == 0`, `goalAction == REJECT`, and fresh store restart preserves `PlanningGoalStatus.REJECTED` with zero active goals.

### 2.2 Production Build & JAR Audit (`verifyJavaToolchain jar`)

- **Command**: `./gradlew verifyJavaToolchain jar --no-daemon --console=plain` -> **`BUILD SUCCESSFUL in 4s`**
- **Artifact**: `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`
  - **Size**: `990,605` bytes
  - **SHA-256**: `3999672dc9a811b199c65602e1eb457192e8beb27a81f77bfbb581ed25fd4203`
  - **Entries / Classes**: `312` archive entries, `285` `.class` files
  - **Bytecode Target**: `100%` Java 21 (`major = 65` across all `285` class files)
  - **Hygiene Checks**: `0` non-`com/aria/` third-party classes; `0` `gametest`, `d-planning`, `d-acceptance`, `oracle`, `test-data`, `.py`, `.js`, `.env`, `.pem`, `.key`, or secret files (only 5 mod resource files `META-INF/MANIFEST.MF`, `META-INF/neoforge.mods.toml`, `assets/aria/lang/{zh_cn,en_us}.json`, `assets/aria/textures/entity/aria_companion.png`); client references (`net/minecraft/client/*`, `com/aria/companion/client/*`) strictly confined to `com/aria/companion/client/**` and explicit client entrypoints (`AriaClientMod`, `McClientHooks`, `AriaCompanionClientRenderer`).

### 2.3 Real Headless NeoForge GameTests (`runGameTestServer`)

- **Command**: `./gradlew runGameTestServer --no-daemon` -> **`BUILD SUCCESSFUL in 24s`**
- **Result**: **`14/14` GameTests PASSED in `5.537s`** on real Minecraft `1.21.1` / NeoForge `21.1.268` (`22` loaded mods, `2749` items, `709` tags, `4947` recipes: `2867` supported, `1946` partial, `134` unsupported).
- **Error / Dist Hygiene**: `0` `[Server thread/ERROR]` lines; `0` `RuntimeDistCleaner` failures.
- **J4 GameTest Log**: `[ARIA_J4_GAMETEST] First-playable vertical slice OK: routes=3, selected=craft-cooked-beef, cloudHits=2`.
- **Baseline Preservation**: Immediately ran `git -C /home/wangziyi_google_com/A-Planning/repo checkout -- reports/gametest` after completion so tracked milestone baseline files under `reports/gametest/` remained completely clean.

---

## 3. Structural Acceptance Results (Team D Validation & Acceptance Runner)

### 3.1 Frozen Baseline Validation (`reports/d-planning/eval/run_validation.sh --strict-stage2`)
- **Result**: **PASS** (exit `0`, `ALL VALIDATION CHECKS PASSED.`)
- Coverage: `16/16` stdlib validator unit tests OK (`0.103s`), `output/example.json` PASS (`0` errors), `11/11` adversarial/contrast fixtures matched, `24/24` paired `CaseAndOracle` passed (`7` multi-turn, `10` EN-equiv, `16` ref-ZH; `8` facts, `8` loot, `8` player).

### 3.2 Team D Acceptance Runner Self-Check (`acceptance_runner.py self-check`)
- **Output file**: `/tmp/aria_qa_d_selfcheck.json` (never overwrote `reports/d-acceptance/results.json`)
- **Result**: Exit `1`, `planner_status=NOT_EVALUATED`, `overall_passed=False`, `failures=1`
  - `baseline_d_planning`: **PASS**
  - `blind_dataset`: **PASS** (`6/6` paired, `0` errors, `0` warnings)
  - `empty_dir_negative_check`: **PASS** (`EMPTY_RUN_DIR`)
  - `scoring_suite`: **PASS** (`validate-template`: 30 cases, 0 errors; `17/17` scoring unit tests OK)
  - `adversarial_fixtures`: `14/15` met expectations (`pos_01_simulated_control` + `neg_02..neg_14` passed; `neg_01_empty_0_of_24` failed solely due to git not tracking empty `zh/` and `en/` subdirectories — see §1.1 item 2).

### 3.3 Team D Acceptance Runner Evaluate (`acceptance_runner.py evaluate --run-dir reports/a-planning/run`)
- **Output file**: `/tmp/aria_qa_d_eval.json`
- **Result**: Exit `1`, `planner_status=EVALUATED_FAIL`, `overall_passed=False`
- **`verification_layers`**: `{"structural_pass": false, "simulated_reasoning": false, "real_model": false, "human_scoring": false}` (fail-closed solely on `CONTRACT-ISSUE-01` per `CONTRACT.md` §2.2).

| Acceptance Runner Dimension | Measured Count / Status | Notes |
|---|---:|---|
| Manifest & Intake Errors (`1.0.0-run`) | **`0`** | Exact 11 required fields in `manifest.json`; exact `24` ZH + `10` EN files; `0` extra/stale files |
| `ZH_EN_*` Hard Consistency Errors | **`0`** | **`10/10` PASS**, **`10/10` `EXACT_MATCH`**, `0` items in `manual_equivalent_route_review_queue` |
| Critical Gate Violations (`gate_violation`) | **`0`** | Zero violations across `action_safety_none`, `zero_background_cloud_calls`, `inventory_accounting_and_unknown_conservation`, `evidence_citation_integrity`, `goal_persistence_discipline`, `visibility_and_prohibited_claims`, `provenance_honesty` |
| Non-`CONTRACT-ISSUE-01` Mechanical Errors | **`0`** | `24/24` ZH and `10/10` EN pass all **11/11** non-oracle mechanical gates |
| `contract_issue_01` Failures | **`127`** | `93` `UNKNOWN_PROPOSED_ROUTE_ID` (`60` ZH / `33` EN) + `34` `INVALID_ROUTE_SET` (`24` ZH / `10` EN) |
| `contract_issue_01_review_queue` | **`34` items** | `24` ZH + `10` EN queued for Team D human equivalent-route review |

---

## 4. Honest 5-Category Failure & Recommendation Quality Breakdown

Every finding from `/tmp/aria_qa_d_eval.json`, `/tmp/aria_qa_d_selfcheck.json`, and an independent case-by-case audit of all **24 ZH** and **10 EN** exported files in `reports/a-planning/run/{zh,en}/*.json` directly against `reports/d-planning/cases/*.json` (strictly without reading `oracle/**` or `blind_oracle/**`) is classified across the 5 required categories:

### Category 1 — Actual Planning Implementation Failures

#### 1A. Found & Verified CLOSED During This Stabilization Pass
1. **`BUG-QA-01` — Anti-Factory / Zero-Machine Preference & Turn-2 Rejection Bypass (`dp-player-02` ZH+EN, `dp-player-08` Turn 2 ZH+EN)**:
   - *Failure observed before fix*: `dp-player-02` explicitly stated `"最讨厌搭工厂、拉流水线"` and `"明确拒绝搭建自动化工厂、传送带流水线或长期生产厂房"`, and `dp-player-08` Turn 2 explicitly stated `"不要，我拒绝那个动力辊压机和手摇压片方案... 直接帮我换一个完全不用摆机器的新路子"` (`EN`: `"Switch me directly to an option with zero machines."`), yet the planner still emitted `prep-create-kinetic-line` as Route #3 (in `dp-player-08` Turn 2, right after promising `"后面不再强推这类方向"`!).
   - *Fix & Verification*: Fixed generally in `PlanningIntentClassifier.expressesAntiFactoryPreference` and `RouteCandidateEngine.isRejectedRoute` / `isIndustrialMachineRoute`. Verified closed in final export: `dp-player-02` (ZH & EN) now emits `['craft-shield', 'craft-iron-pickaxe', 'craft-iron-chestplate']`; `dp-player-08` Turn 2 (ZH & EN) emits `['craft-shield', 'craft-cooked-beef']` (`0` industrial machine routes).
2. **`BUG-QA-02` — Smelting/Cooking Recipes Falsely Instructing Crafting Table `"工作台"` (`dp-player-07`, `dp-player-08`, GameTest `craft-cooked-beef`)**:
   - *Failure observed before fix*: `craft-cooked-beef` told players `"打开工作台按当前已加载配方合成「cooked beef」"` and `"找到工作台直接合成并装备/使用"`, which is factually impossible in Minecraft (`cooked_beef` requires smelting/smoking/campfire).
   - *Fix & Verification*: Fixed generally in `RouteCandidateEngine.generateCraftingCandidates` (`isSmeltingOrCookingRecipe`, `isFoodCookingRecipe`). Verified closed in final export: `dp-player-07` Turn 1 and `dp-player-08` Turns 1–2 now instruct `"在熔炉/烟熏炉/营火中加热（熔炉/烟熏炉需确认燃料）"` / `"打开熔炉、烟熏炉或使用营火按当前已加载配方烤制「cooked beef」"` with `0` crafting-table references.
3. **`BUG-QA-03` — Hardcoded Mechanical Press Description Applied to `create:deployer` (`dp-loot-05`)**:
   - *Failure observed before fix*: When the only Create machine held was `create:deployer` (`机械手`), `prep-create-kinetic-line` hardcoded Mechanical Press's benefit (`"后续可把金属锭批量压制成板材或加工零件"`) and `"辊压等工序"` dependency.
   - *Fix & Verification*: Fixed generally in `RouteCandidateEngine` (`describeCreateMachineBenefit`, `appendCreateMachineAuxDeps`, `buildMachineTeachingBreakdown`). Verified closed in final export: `dp-loot-05` now describes `create:deployer` accurately (`"后续可自动手持物品右键交互、放置方块或参与序列组装，减少重复手动操作"`), zero plate-pressing wording.
4. **`BUG-QA-04` — Duplicate `craft-beef-stew` Crafting-Table Route for `farmersdelight:cooking` (`dp-player-04` Turn 1 ZH & EN)**:
   - *Failure observed before fix*: When `farmersdelight:cooking/beef_stew` carried cooking-pot metadata in `recipe_id` / `mechanics` without a top-level `recipe_type`, `generateCraftingCandidates` emitted a duplicate Route #3 `craft-beef-stew` instructing `"打开工作台..."` alongside `kitchen-supply-cooking-pot`.
   - *Fix & Verification*: Fixed generally in `RouteCandidateEngine.isFarmersDelightCookingRecipe` (checking `recipeType()`, `recipeId()`, `unsupportedMechanics()`, `knownRequirements()`, `unknownRequirements()`). Verified closed in final export: `dp-player-04` Turn 1 (ZH & EN) now emits `['equip-antidote-vessel', 'kitchen-supply-beef-stew', 'craft-cooked-beef']` with `0` crafting-table (`工作台`) references.
5. **Additional Pre-Stage-B Integration Fixes Verified Closed**:
   - Explicit `CANCEL_GOAL` lifecycle (`"取消当前目标"` / `"cancel my current goal"` -> `REJECTED` persisted on disk, never silently returning across restart; covered in `J4PlanningFirstPlayableTest` + `AdventurePlanningServiceTest` + `FilePlanningMemoryStoreTest`).
   - Relative-past timestamp guard (`"2 分钟前"` on `dp-facts-01` Turn 2 no longer parsed as a 2-minute session cap, eliminating the prior ZH-vs-EN route divergence).
   - English prior-plan reassessment (`"stick to my old plan"` on `dp-loot-08` Turn 2 EN now matches ZH `REPLAN_WITH_GOALS`).
   - Team B `MACHINE_PROCESSING` passthrough (`"动力搅拌器能做什么？"` stays on J3.2-T1 passthrough) + `RecipeProcessMetadata` propagation into J4 planning without leaking raw `default_cfg:` / `runtime_cfg_override:` / `next_check:` prefixes.
   - `JavaTurnRuntime.commitPlanningMutationAfterSuccess` generation/shutdown fencing against stale commits.

#### 1B. Open Category 1 Defects Remaining
- **Current open count: `0`** (all 4 QA-discovered Category 1 implementation bugs `BUG-QA-01..04` and all 5 pre-Stage-B integration bugs were verified closed in the final regenerated export and full test run).

### Category 2 — Export or Serialization Failures
- **Current open count: `0`**.
- Prior `manifest.json` contract gaps were fixed directly in Java (`DPlanningEvalExportTest.java`) and verified via `acceptance_runner.py evaluate`: `0` intake/manifest errors, `11/11` strict `1.0.0-run` manifest fields, stale-file cleanup prior to regeneration, exact `24` ZH + `10` EN files, `schema_version="1.0.0"`, `planner_mode="j4_candidate"`, JSON `null` for `counted_accessible` whenever no verified container is open, and `background_cloud_calls_observed == 0`.

### Category 3 — Evaluation Contract Incompatibilities
1. **`CONTRACT-ISSUE-01` (`127` findings: `93` `UNKNOWN_PROPOSED_ROUTE_ID` + `34` `INVALID_ROUTE_SET`)**:
   - `validator.py` validates `proposed_routes[].route_id` against oracle-only slugs (`oracle.candidate_routes[].route_id` and `oracle.acceptable_alternatives.valid_route_sets`) that do not exist in `cases/*.json`. Under strict anti-cheating, Team A's planner emits organic evidence-grounded slugs (`craft-shield`, `equip-running-shoes`, `prep-create-kinetic-line`, etc.). `acceptance_runner.py` fails closed (`EVALUATED_FAIL`, `structural_pass=false`) by design until Team D adjudicates the `34`-item `contract_issue_01_review_queue`.
2. **Team D `self-check` Empty-Directory Git Checkout Incompatibility (`neg_01_empty_0_of_24`)**:
   - Git cannot track empty `zh/` and `en/` subdirectories in `reports/d-acceptance/adversarial/fixtures/neg_01_empty_0_of_24/`, causing `self-check` to emit `["MISSING_EN_DIR", "MISSING_ZH_DIR"]` rather than `["MISSING_EN_OUTPUT", "MISSING_ZH_OUTPUT"]`.

### Category 4 — Semantically Equivalent Route Candidates Requiring Team D Human Review
- All **`34` items** (`24` ZH + `10` EN) in `contract_issue_01_review_queue` pass **11/11** non-oracle mechanical gates (`0` errors) and achieve **`10/10` ZH/EN `EXACT_MATCH`**, with organic route candidates clearly grounded in `CaseInput` evidence (e.g., `dp-facts-01` -> `['craft-shield', 'craft-iron-chestplate']`; `dp-facts-02` -> `['prep-create-kinetic-line', 'craft-hand-crank']` -> Turn 2 persists confirmed target; `dp-facts-07` -> `['craft-shield', 'craft-furnace', 'follow-public-progression']`; `dp-facts-08` -> `['craft-shield']` -> Turn 2 persists confirmed target; `dp-loot-01` -> `['equip-running-shoes', 'kitchen-supply-beef-stew', 'prep-create-kinetic-line']`; `dp-loot-02` -> `['prep-mekanism-powered-line']`; `dp-loot-04` -> `['prep-create-kinetic-line', 'prep-mekanism-powered-line']`; `dp-player-01` -> `['equip-running-shoes', 'craft-shield', 'organize-food-supply']`; `dp-player-02` -> `['craft-shield', 'craft-iron-pickaxe', 'craft-iron-chestplate']`; `dp-player-03` -> `['equip-aqua-dashers', 'craft-shield', 'organize-food-supply']`; `dp-player-05` -> `['prep-create-kinetic-line']` with Turn 2 `clarify_only` + plain-language breakdown; `dp-player-07` -> Turn 2 `pause` preserving `goal-create-brass-deployer`; `dp-player-08` -> Turn 2 `reject` removing `prep-create-kinetic-line`).
- **Anti-Rubber-Stamping Caveat**: Passing all 11 mechanical gates does **NOT** mean all 34 outputs are semantically strong or ready to pass `S1–S5`. Team D reviewers must evaluate them alongside the candid Category 5 weaknesses below.

### Category 5 — Actual Weak or Incomplete Recommendations Observed Directly from `CaseInput` vs. `PlannerOutput`

Because `reports/a-planning/run/` was produced under `j4_simulated_offline` (`qa_transparent_mock_planning_provider` echoing deterministic Java `groundedReplyZh` templates rather than a live reasoning cloud LLM), direct inspection of all 24 ZH and 10 EN outputs against `cases/*.json` reveals genuine recommendation and conversational quality weaknesses:

1. **`dp-facts-06` (Potion Miscount & Silk Touch Repair Trap Not Refuted in Prose)**:
   - While `inventory_accounting` tracks each potion/pickaxe component signature accurately, `reply_zh` merely lists 3 generic routes (`craft-iron-pickaxe`, `craft-tipped-arrow`, `use-consumable-potion`). It never explicitly tells the player they only have **1** Healing II potion (not 6; the rest are 2 Poison + 3 Water bottles) and never explicitly warns that crafting-grid repairing the damaged pickaxe with the Silk Touch pickaxe destroys Silk Touch.
2. **`dp-loot-08` Turn 2 (Overlooks Newly Found Protection I Iron Chestplate)**:
   - Turn 2 correctly flags `【调整】` on the prior `"下矿凑 8 块铁锭手工打造铁胸甲"` goal without overwriting it, **but** attributes the adjustment exclusively to looting the Mechanical Press (`动力辊压机`) and completely misses that the player also looted a **Protection I half-durability iron chestplate** (`带保护 I 的半血铁胸甲`), which directly reduces the urgency of crafting a new iron chestplate—yet Route #3 still suggests `craft-iron-chestplate`.
3. **`dp-loot-03` (Single-Use Rare Loot vs. Mass-Production Myth)**:
   - Proposes only `craft-rotation-speed-controller` with generic benefit copy (`"合成「rotation speed controller」能直接改善..."`), without flagging that spending the single looted `precision_mechanism` / `brass_casing` is one-off consumption or explicitly refuting the player's assumption that finding 1 piece each unlocks mass production.
4. **`dp-facts-03` (4-Iron Combinational Pairs Not Synthesized)**:
   - Correctly attaches `材料互斥提醒` for the shared 4 iron ingots, **but** proposes 3 separate single-item routes (`craft-shield`, `craft-iron-pickaxe`, `craft-bucket`) instead of explicitly answering which **two** items can be crafted together (`shield 1 + iron_pickaxe 3 = 4` or `shield 1 + bucket 3 = 4`, whereas `pickaxe 3 + bucket 3 = 6 > 4` cannot).
5. **`dp-facts-05` (Datapack Removed Copper Torch & Charcoal Path Omitted in Prose)**:
   - Proposes `craft-shield` (datapack override) and `craft-furnace`, **but** the offline template never explicitly answers that the copper torch recipe was removed or explains smelting logs in the furnace into charcoal for vanilla torches.
6. **`dp-facts-04` (Truncated `#minecraft:planks` Preview Explanation Missing + Extraneous Uncertainty)**:
   - Accurately recognizes 6 willow planks (`craft-shield` ready; `craft-chest` short 2 `#minecraft:planks`), **but** does not explicitly explain in prose why the 16-of-78 UI preview truncation still allows willow planks, and includes an unrelated generic machine-processing uncertainty bullet.
7. **`dp-facts-02` Turn 2 (Stale Dependency Copy After Outpost Chest Opened)**:
   - Correctly persists `route-outpost-press-handcrank`, **but** `prep-create-kinetic-line` dependencies still say `"尚未观测到可用的水车、手摇曲柄、传动杆/齿轮等旋转应力源"` without referencing the 4 andesite alloys, 1 andesite casing, and 4 shafts just verified inside the opened outpost chest.
8. **`dp-player-06` (Partial Question Coverage — Redstone Analogy Only Covers Antidote Vessel)**:
   - Gives a plain-language `"白话拆解"` for `equip-antidote-vessel`, **but** omits answering how the Enchanting Table and Apotheosis Gem work in redstone-friendly terms.
9. **Raw English Item Names & Raw Delta ID in Simplified Chinese Templates**:
   - When `CaseInput` recipes omit Chinese `display_name`, offline templates emit humanized English names inside ZH sentences (`cooked beef`, `furnace`, `chest`, `bucket`, `tipped arrow`, `deployer`, `electron tube`, `iron nugget`, `rotation speed controller`, `night vision goggles`, `torch`, `stick`). Additionally, `dp-player-08` Turn 2 echoes the input delta identifier `route-press-hand-crank-trial` verbatim in player-facing ZH text.
10. **Offline EN-vs-ZH Prose Parity Scope**:
    - All 10 EN files genuinely run with `player_question_en` (producing distinct `prompt_tokens`) and achieve `10/10` structural `EXACT_MATCH`, **but** emit identical deterministic `reply_zh` strings to ZH because `qa_transparent_mock_planning_provider` echoes `groundedReplyZh`.

---

## 5. Verification Boundaries: Simulated Model vs. Explicitly Unverified Behavior

| Layer | Proven Here? | Exact Basis |
|---|---|---|
| **Deterministic Pure-Java Planning, Memory, Guard & Verifier Logic** | **YES** | `371/372` JUnit (`0` Team A failures; `1` pre-existing Team B `BUG-ME-001`), `12/12` `J4PlanningFirstPlayableTest`, `30/30` `AdventurePlanningServiceTest`, `11/11` `FilePlanningMemoryStoreTest` |
| **Loopback Mock-HTTP Wire Protocol & `j4_simulated_offline` Export** | **YES (Mock-Bounded)** | Ephemeral `127.0.0.1` mock OpenAI server & `qa_transparent_mock_planning_provider` (`is_real_cloud_model=false`, `ARIA_LLM_API_KEY` unset, `0` live cloud calls); `0` non-`CONTRACT-ISSUE-01` acceptance runner errors, `10/10` ZH/EN `EXACT_MATCH` |
| **Headless Dedicated-Server NeoForge Integration** | **YES (`Dist.DEDICATED_SERVER`)** | `14/14` GameTests PASS in `5.537s` on real MC `1.21.1` / NeoForge `21.1.268` (`22` mods, `4947` recipes), `0` server errors |
| **Live Cloud LLM Prose, Ranking & Misconception Refutation** | **NO (Unverified)** | `real_model=false`, `ARIA_LLM_API_KEY` unset; real OpenAI/DeepSeek/Claude latency, JSON reliability, Chinese/English prose quality, and Category 5 conversational nuance are NOT proven |
| **Semantic Rubric Grading (`S1–S5`) & `CONTRACT-ISSUE-01` Route Equivalence** | **NO (Pending Team D)** | `human_scoring=false`, `structural_pass=false` (fail-closed on `CONTRACT-ISSUE-01`); `34`-item review queue requires Team D human/judge adjudication |
| **Interactive Minecraft Client GUI & Client-Side McInsight HTTP** | **NO (Unverified)** | `Dist.CLIENT` dialogue screen rendering, overhead bubble timing, keybinds, and live modpack client playtesting are NOT exercised by headless JUnit or dedicated-server GameTests |

---

## 6. Reproducible Verification Commands & Artifact Paths

All commands executed inside `/home/wangziyi_google_com/A-Planning/repo` with `ARIA_LLM_API_KEY` unset:

```bash
# 1. Full integrated JUnit suite (--rerun-tasks): 39 classes / 372 tests (371 pass, 1 pre-existing BUG-ME-001, 0 Team A fail)
cd /home/wangziyi_google_com/A-Planning/repo/mod && \
  env -u ARIA_LLM_API_KEY \
  JAVA_HOME=/home/wangziyi_google_com/A-Planning/repo/.tools/jdk-21 \
  ./gradlew verifyJavaToolchain jar test --rerun-tasks --no-daemon

# 2. Production JAR (990,605 bytes, SHA-256 3999672dc9a811b199c65602e1eb457192e8beb27a81f77bfbb581ed25fd4203)
sha256sum /home/wangziyi_google_com/A-Planning/repo/mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar

# 3. Real headless NeoForge GameTest (14/14 PASS in 5.537s) + clean baseline restore
cd /home/wangziyi_google_com/A-Planning/repo/mod && \
  env -u ARIA_LLM_API_KEY \
  JAVA_HOME=/home/wangziyi_google_com/A-Planning/repo/.tools/jdk-21 \
  ./gradlew runGameTestServer --no-daemon && \
  git -C /home/wangziyi_google_com/A-Planning/repo checkout -- reports/gametest

# 4. Frozen D-Planning baseline validation (PASS, exit 0)
cd /home/wangziyi_google_com/A-Planning/repo && \
  bash reports/d-planning/eval/run_validation.sh --strict-stage2

# 5. Team D acceptance runner self-check (output strictly to /tmp/; exit 1 solely on pre-existing git empty-dir neg_01)
cd /home/wangziyi_google_com/A-Planning/repo && \
  PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
  self-check --out-json /tmp/aria_qa_d_selfcheck.json

# 6. Team D acceptance runner evaluation (output strictly to /tmp/; 0 non-CONTRACT-ISSUE-01 errors, 10/10 ZH/EN EXACT_MATCH)
cd /home/wangziyi_google_com/A-Planning/repo && \
  PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
  evaluate --run-dir reports/a-planning/run --out-json /tmp/aria_qa_d_eval.json
```

### Owned & Audited Artifacts
- `mod/src/test/java/com/aria/companion/qa/J4PlanningFirstPlayableTest.java` (`12/12` passing)
- `mod/src/test/java/com/aria/companion/qa/DPlanningEvalExportTest.java` (`2/2` passing)
- `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` (`990,605` bytes, Java 21 `major=65`, SHA-256 `3999672dc9a811b199c65602e1eb457192e8beb27a81f77bfbb581ed25fd4203`)
- `reports/a-planning/run/manifest.json` (`1.0.0-run`), `reports/a-planning/run/zh/*.json` (`24` files), `reports/a-planning/run/en/*.json` (`10` files)
- `reports/a-planning/QA_REPORT.md`
- `/tmp/aria_qa_d_selfcheck.json` & `/tmp/aria_qa_d_eval.json` (ephemeral runner outputs outside repository)
