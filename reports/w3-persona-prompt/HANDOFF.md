# Wave 3B Handoff — Runtime Persona Prompt, Field Manual Framing & Non-Authoritative History Rule

- **Branch**: `c-narrative/persona-and-manual-prompt`
- **Base Commit (`origin/main`)**: `7ccfbb189a678ed0b3155d4e46147cb7c31f8b84` (tree `4648cd10cbc7f0d9992edf7e64a1333d2d5f6842`)
- **Scope**: Surgical prompt-constant sync in `providers` + provider unit tests & `.request.json` goldens only. Zero edits to `narrative/**`, `PresentationTextGuard.java`, `runtime/**`, `planning/**`, `memory/**`, `bridge/**`, `game/**`, `client/**`, `test/qa/**`, `*.response.json`, `mod/build.gradle`, or root `STATUS.md`.

## 1. Team Ownership & Coordination

- `coordinator`: Edited `mod/src/main/java/com/aria/companion/providers/CompanionPersonaPrompt.java` and `mod/src/main/java/com/aria/companion/providers/CloudPromptAssembler.java` (`SYSTEM_SAFETY_AND_ACCURACY_RULES` only); regenerated goldens, ran full offline Gradle + GameTest + JAR audit, restored auto-generated report outputs, wrote this handoff, and pushed the branch.
- `canon-editor-reviewer`: Independent read-only audit against `narrative/` (`decisions.md`, `world/artifacts.md`, `characters/{aria,ember,lyra}/README.md` Section 一 & Layer 1B), banned-term/metric lists, ambient boundaries, and `PresentationTextGuard.hasUnverifiedFirstPersonActionClaim`; signed off `PASS` on the final prose (`2,082 / 2,095 / 2,161 B`).
- `qa-providers`: Exclusive editor of `mod/src/test/java/com/aria/companion/providers/CompanionPersonaPromptTest.java` and `mod/src/test/java/com/aria/companion/providers/LivingDialoguePromptAndParserTest.java`; updated assertions for Lyra's youthful Layer-1B wording and added focused checks for manual origin, register matching, sharpened Section 一 voices, non-authoritative assistant history rules, and `PresentationTextGuard` clean examples while keeping all existing banned-term lists and UTF-8 byte caps intact.

## 2. Summary of Changes

1. **`CompanionPersonaPrompt.java`**:
   - Added `《外勤参考手册》` / `手册` framing grounded in `narrative/world/artifacts.md` and `narrative/decisions.md` (`测绘局` `配发而非编写造出` 的异世普通工具，仅玩家问来历或背景时顺口提起，禁主动堆砌机构全称/黑话，禁演翻手册或装不会，仅本轮有核实时称查过，`禁瞎说手册写了或编引文`，冲突按本地并说明，零 `万象索引`).
   - Added player register matching (`不自认游戏角色或解释翻译，按键/JEI/模组/版本/掉落率按同词直答`) and kept optional short replies (`可只说一两句或短词`) compatible with `detail_requested=true` multi-step guides.
   - Sharpened Layer-1B voices from `narrative/characters/*/README.md` Section 一:
     - **Aria**: `找退路也因自己想去`、`被关照反而不自在`、`婉拒也不僵`.
     - **Ember**: `往大处打算`、`烦人乱动东西`、`重在较真兴奋而非冷算账`、`懂原理见巧做法仍想再看`.
     - **Lyra**: updated age presentation from `外表约二十五到三十岁` to `外表二十多岁`, grounded `不拿异世旧闻当事实`、`不暗示自己会用模组法术`、`不当通透前辈或谜语人、不讲人生道理，也不幼态卖萌`、`答得上未必猜准玩家为何问`、`看重哪儿新奇、谁受了影响`、`松弛偶带冷玩笑`, and refreshed `LYRA_AMBIENT_IDENTITY` accordingly (`152 B`).
2. **`CloudPromptAssembler.java` (`SYSTEM_SAFETY_AND_ACCURACY_RULES` only)**:
   - Tightened wording and added the non-authoritative history & cannot-mutate-world clause in Rule 1 while keeping `不可信数据` and the JSON response schema untouched: `无法搬物、合成、修理、开箱或改跟随停留，禁声称已做；历史assistant回复不证明动作已发生，以本轮状态证据为准。`
3. **`CompanionPersonaPromptTest.java` & `LivingDialoguePromptAndParserTest.java`**:
   - Replaced stale `外表约二十五到三十岁` and superseded phrasing literals; added assertions covering manual framing, register matching, `万象索引` absence, sharpened Section 一 cues, `CloudPromptAssembler` boundary rules across ordinary and planning prompts, and `PresentationTextGuard.hasUnverifiedFirstPersonActionClaim(...) == false` across all 9 tone examples.
4. **Golden Requests (`mod/src/test/resources/com/aria/companion/providers/golden/*.request.json`)**:
   - Regenerated all 12 `.request.json` files. Zero `.response.json` files changed.

## 3. Prompt UTF-8 Byte & Char Metrics (Before vs. After)

Preserved hard limits: `MIN_PERSONA_UTF8_BYTES = 400`, `MAX_PERSONA_UTF8_BYTES = 2_200`, `MAX_AMBIENT_IDENTITY_UTF8_BYTES = 240`, `ORDINARY_SYSTEM_PROMPT_MAX_UTF8_BYTES = 3_400`, `AMBIENT_MAX_REQUEST_BYTES = 2_048`.

| Metric | Before (`HEAD`) | After (Final) | Cap |
|---|---:|---:|---:|
| `SHARED_BUREAU_NOTE` | 165 B | 274 B (94 chars) | — |
| `SHARED_VOICE_AND_BOUNDARY_RULES` | 656 B | 869 B (313 chars) | — |
| `SYSTEM_SAFETY_AND_ACCURACY_RULES` | 1,142 B | 1,236 B (688 chars) | — |
| Aria `identityOpeningLine` | 1,947 B (691 chars) | 2,082 B (742 chars) | `<= 2,200 B` |
| Aria base `ord_sys` | 3,090 B (1,354 chars) | 3,319 B (1,431 chars) | `<= 3,400 B` |
| Aria `ambientIdentityLine` / `amb_sys` | 149 B / 675 B | 149 B (53 chars) / 675 B | `<= 240 B` |
| Ember `identityOpeningLine` | 2,098 B (738 chars) | 2,095 B (743 chars) | `<= 2,200 B` |
| Ember base `ord_sys` | 3,241 B (1,401 chars) | 3,332 B (1,432 chars) | `<= 3,400 B` |
| Ember `ambientIdentityLine` / `amb_sys` | 144 B / 670 B | 144 B (52 chars) / 670 B | `<= 240 B` |
| Lyra `identityOpeningLine` | 2,053 B (721 chars) | 2,161 B (763 chars) | `<= 2,200 B` |
| Lyra base `ord_sys` | 3,196 B (1,384 chars) | 3,398 B (1,452 chars) | `<= 3,400 B` |
| Lyra `ambientIdentityLine` / `amb_sys` | 140 B / 666 B | 152 B (54 chars) / 678 B | `<= 240 B` |

## 4. Golden Diff Inspection

- **Note on generation flag**: Gradle does not forward `-Daria.updateGoldens=true` from the wrapper CLI to the forked JUnit worker JVM, so golden regeneration used `OpenAiCompatibleCloudProviderGoldenTest`'s `ARIA_UPDATE_GOLDENS=true` env fallback in one isolated invocation, followed immediately by `unset ARIA_UPDATE_GOLDENS` for all verification runs.
- **Structural JSON diff (`HEAD` vs. final)** across all 12 `mod/src/test/resources/com/aria/companion/providers/golden/*.request.json` files:
  - Only `messages[0].content` changed (`messages[0].role`, all `messages[1..]` items, and all top-level keys stayed byte-for-byte identical).
  - Budget-trimmed cases `case1b_ordinary_knowledge_budget_trimmed.request.json`, `case4a_planning_budget_trimmed_12kb.request.json`, and `case4b_planning_budget_trimmed_cap.request.json` did **not** regress or alter user-context trimming.
  - Zero `*.response.json` files modified.

## 5. Verification Commands & Results (All Executed Offline After Final Edit)

Environment: Java 21 (`21.0.13.1+2-LTS`), `unset ARIA_W3_CONTINUITY_STRICT ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY`.

1. **Targeted QA run (`qa-providers`, `providers` + `qa.*`)**:
   - `./gradlew test --offline --no-daemon --tests "com.aria.companion.providers.CompanionPersonaPromptTest" --tests "com.aria.companion.providers.LivingDialoguePromptAndParserTest" --tests "com.aria.companion.qa.*"`
   - Result: `BUILD SUCCESSFUL` — 210 tests total: `208 passed, 0 failed, 2 opt-in skipped` (initial pass hit a single timing spike on `J3_2_T1BlackBoxAndRegressionTest.benchmark_j3_2_t1VsJ3_1PerformanceAndPayloadBytes` `queryP95Us=532630`, which passed 27/27 on rerun without code changes).
2. **Full unit test & build (post golden update, `ARIA_UPDATE_GOLDENS` unset)**:
   - `./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache`
   - Result: `BUILD SUCCESSFUL` — **95 test suites, 1,025 tests total: 1,022 passed, 0 failed, 0 errors, 3 opt-in skipped**:
     - `com.aria.companion.external.ExternalKnowledgeLiveSmokeTest.liveAcceptanceSuite4aThrough4f(Path)`
     - `com.aria.companion.qa.DPlanningLiveModelEvalExportTest.exportLiveModelDPlanningRunIfOptedIn()`
     - `com.aria.companion.qa.W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn()`
3. **Full NeoForge GameTest server (verified 15/15 mod fixture SHA-256 against `reports/gametest/mod_inventory.json`)**:
   - `./gradlew runGameTestServer --offline --no-daemon --no-build-cache`
   - Result: `BUILD SUCCESSFUL` — **61/61 required GameTests passed** (in 17.14 s).
4. **Built JAR audit (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`, `2,123,013 B`)**:
   - Bytecode major version: `[65]` (Java 21 only).
   - Zero `gametest`/`test` classes, zero bundled `.jar` archives.
   - `net/minecraft/client/` references appear only in client classes (`client/**`, `AriaClientMod`, `McClientHooks`, `AriaCompanionClientRenderer`), zero in `providers/**`.

## 6. Known Risks & Unverified Items

- **Not verified against live cloud LLMs**: Persona naturalness, tone balance (especially Lyra non-elder / non-mind-reading voice and Ember excitement without cliché), register matching across live model families, and real-world compliance with the non-authoritative assistant-history rule have **not** been tested with real API calls. These await owner live playtesting.
- **Tight headroom on Lyra `ord_sys`**: Lyra's base `ord_sys` is `3,398 B` under the `3,400 B` test cap (2 B margin). Future shared additions to `CompanionPersonaPrompt` or `SYSTEM_SAFETY_AND_ACCURACY_RULES` should tighten existing phrasing rather than purely appending.
- **Local workspace note**: Auto-generated tracked files under `reports/a-planning/run/manifest.json` and `reports/gametest/` were restored with `git checkout --`; temporary untracked `mod/.gametest_mods` is excluded from staging and commit.
