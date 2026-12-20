# Wave 3C Handoff — Team A+C (Models, Persona & Actions)

- **Branch**: `a-c/wave3c-models-persona-actions`
- **Base commit**: `d8cbd1d164293a3a007dc0beeb96976848104242` (tree `ae3cd8b89585e7b2e061fd351077990d9d5329cb`, tag `v0.1.0-wave3b-pre.1`, PRs #38–#41 merged)
- **Date**: 2026-12-20
- **Scope**: 38 files total (11 `mod/src/main/`, 13 test files, 12 `golden/*.request.json`, `docs/integrations.md`, and this `HANDOFF.md`). Zero `*.response.json` changes, zero edits to `STATUS.md`, `narrative/**`, `mod/build.gradle`, or sibling-track files.
- **Offline verification boundary**: All checks ran offline against local loopback HTTP mocks, unit fixtures, and the headless NeoForge GameTest server with no API keys. **Live `gpt-6-luna` calls, persona naturalness, and graphical client behavior were NOT verified offline.**

## 1. Summary of Changes

### 1.1 Modern OpenAI-compatible protocol (5.1) & `docs/integrations.md`
- `CloudProviderPreset.OPENAI` default model changed from `gpt-4.1-mini` to `gpt-6-luna`. Preset order and values stay `OPENAI`, `DEEPSEEK` (`deepseek-flash`), `OPENAI_COMPATIBLE` (`""`).
- `CloudProviderConfig` keeps its 5-component record and 5 `aria-cloud.json` keys. Defaults rose to `DEFAULT_MAX_OUTPUT_TOKENS = 2_048`, `MAX_MAX_OUTPUT_TOKENS = 16_384`, and `DEFAULT_TIMEOUT_MS = 45_000`. `CloudConfigManager` needed no edits.
- `OpenAiCompatibleCloudProvider` raises `CONNECTION_TEST_MAX_TOKENS` from `16` to `512` and `AMBIENT_MAX_TIMEOUT_MS` from `10_000` to `20_000` (matching `JavaTurnRuntime.MAX_AMBIENT_TIMEOUT_MS`). `CloudPromptAssembler.AMBIENT_MAX_OUTPUT_TOKENS` rises from `96` to `512` while keeping `AMBIENT_MAX_REQUEST_BYTES = 2_048`.
- `OPENAI` preset and `api.openai.com` hosts (case-insensitive, no DNS lookup) send `max_completion_tokens` and `reasoning_effort` (`none` for probe/ambient, `low` for ordinary, `medium` for planning). Legacy non-reasoning models (`gpt-3.5`, `gpt-4-`, `gpt-4o`, `gpt-4.1`, `chatgpt-4o`, and exact `gpt-4`) omit `reasoning_effort`. `DEEPSEEK` and other `OPENAI_COMPATIBLE` endpoints keep `max_tokens` and omit `reasoning_effort`.
- `OpenAiCompatibleCloudProvider` performs at most one targeted HTTP 400 compatibility retry per call across `generateReply`, `generateAmbientReaction`, and `testConnectionAsync`. It flips `max_tokens` and `max_completion_tokens` or omits the rejected `reasoning_effort` value per effort, re-enforces request byte caps, and records `retryCount = 1` (`inferenceRequests = 1`) on a successful retry.
  - Message-only fallback matching requires an empty `param` so an explicit `param="reasoning_effort"` error mentioning `max_completion_tokens` does not flip the token parameter. Empty-message matching requires an empty `code` so range errors such as `integer_above_max_value` do not retry.
  - Overrides live in a bounded in-memory LRU cache (`<= 64` entries, keyed by `endpointBindingKey|modelId`, never storing API keys). No retry runs on generic/range 400, 3xx, 401/403/404/405/422/429, 5xx, timeouts, network errors, or cancelled calls.
- `CloudReplyParser` maps empty content (without `tool_requests`) plus `choices[0].finish_reason == "length"` to `CloudErrorCategory.EMPTY_RESPONSE` with an actionable Simplified Chinese diagnostic (`EMPTY_RESPONSE_LENGTH_MESSAGE_ZH`). Ambient reactions return `AmbientReactionResult.error()` on empty or length-truncated plain-text replies.
- `docs/integrations.md` adds Section 9 recording these protocol rules and marking `gpt-6-luna` and OpenAI parameters as documented (not live-verified). Pre-existing line 276 from Wave 2 was left untouched.

### 1.2 Living grounded persona (5.2)
- `CompanionPersonaPrompt` opens strictly with `你是 <Name>，` and drops `Minecraft 冒险旅伴` and the feature list. Ambient identity lines drop `冒险旅伴` and stay within `240` UTF-8 bytes.
- Expanded Aria, Ember, and Lyra from in-repo `narrative/` world docs and character Section 一, Layer 1A, Layer 1B, and Section 三 only (no Layer 3 / `author_only` secrets, no `correspondence/`, static with no I/O). Each companion now includes 8 labeled voice examples (`- <label>：<line>`), all verified against `PresentationTextGuard` for both the full line and the spoken text after `：`.
- Test caps rose to `MAX_PERSONA_UTF8_BYTES = 8_000` (from `2_200`) and `ORDINARY_SYSTEM_PROMPT_MAX_UTF8_BYTES = 11_000` (from `3_400`). All existing banned-term lists stay unchanged.

### 1.3 Silent background context, adaptive length & natural planning (5.3)
- `CloudPromptAssembler` adds silent-background rules covering `dimension`, `main_hand_item`, `nearby_entities_in_view`, `current_mood`, and `knowledge_evidence`, plus natural location phrasing (`当前所在：…`), natural item register, `item_immune_to_fire_and_lava` semantics, avoiding `准星` unless the player uses it, and avoiding robotic missing-recipe boilerplate.
- The explicit prohibition against calling oneself `冒险旅伴` / `冒险伙伴` or reciting a feature list lives in `CloudPromptAssembler` so `CompanionPersonaPrompt` stays free of those strings.
- `NativeTurnRequest.MAX_NEARBY_ENTITIES_IN_VIEW` increases from `5` to `8`. `CloudPromptAssembler` serializes optional `nearby_entities_in_view[].hint` via `putSanitizedIfNonEmpty` capped at `96` chars.
- Adaptive reply-length guidance replaces the fixed 1–3 sentence rule while keeping `detail_requested` in `userContext` JSON. Anti-injection (`注入`) and internal-ID/status-code prohibitions (`ev-`, `VERIFIED_CURRENT`, `HISTORICAL_OBSERVATION`) are preserved.
- Ordinary tool-enabled prompts add the `query_recipe` hint (`作为 item 参数`) and instruct the model not to emit `action` after external retrieval. Planning prompts add natural spoken `dialogue` guidance and exclude the `action` field.

### 1.4 Natural-language `FOLLOW` / `STAY` (5.4)
- `ActionAllowlist.detectDirectLocalCommand` is unchanged. `hasExplicitMovementIntent` is expanded for natural-language Chinese and English `FOLLOW` and `STAY` requests (including negative-follow phrases such as `别跟着我` mapping to `STAY=true, FOLLOW=false, direct=empty`), while keeping negative-stay, trailing `好吗` / `?` / `？`, and quoted/reported phrases conservatively rejected.
- `CloudReplyParser` adds a 5-arg `parseCompletionResponse` (keeping the 3-arg path fail-closed and all 6 `ParsedCompletion` constructors). It accepts `FOLLOW` or `STAY` as a string or `{type, reason}` (string/null `reason`, setting `action.reason = "cloud_authorized_movement"`) only on non-planning, non-intermediate-tool turns when authorized by `ActionAllowlist.hasExplicitMovementIntent`. Extra keys, `command`, `tool_calls`, `RUN_COMMAND`, `LOOK_AT_PLAYER`, and unknown types stay rejected.
- `JavaTurnRuntime.enforceOrdinaryTurnPostGuards` no longer clamps `reply.action` to `NONE` solely because `toolsEnabled == true`. It clamps to `NONE` on retrieved external docs, `externalRetrievalsExecuted() > 0`, non-`FOLLOW`/`STAY` types, missing explicit intent, or injection/dialogue-guard/deadline fallbacks. `requiresExplicitIntent` stays `true` and `actionAppliedVerified` is always `false` leaving `JavaTurnRuntime`.
- `PresentationTextGuard` adds a 4-arg `findDialogueTruthViolation` overload (3-arg behavior unchanged). It exempts only matching present/future `STAY` or `FOLLOW` agreement matches, never completed (`已`/`已经`/`already`/past-tense), opposite-action, mixed world-action, or `narration` claims.

### 1.5 Tiered ambient cooldown (5.5)
- `AmbientReactionRateLimiter` adds `tryAcquire(SessionContext, String eventCategory)` while preserving 1-arg `tryAcquire`, `DEFAULT_MIN_COOLDOWN_MS = 100_000L`, `DEFAULT_MAX_CALLS_PER_HOUR = 18`, `HARD_MAX_CALLS_PER_HOUR = 24`, and `Permit.release()` rollback.
- High-priority categories (`structure_or_landmark`, `combat_aftermath`) immediately after a retained low-priority category (`biome_or_dimension`, `weather_or_nightfall`) use `Math.min(minCooldownMs, 25_000L)`. All other transitions use full `minCooldownMs`. `JavaTurnRuntime` passes `request.eventCategory()`.

### 1.6 Tests & narrow cross-package test edits
- Updated 10 test classes under `mod/src/test/java/com/aria/companion/{protocol,providers,runtime}/` (+15 new test methods, 0 removed): `ActionAllowlistTest` (+1), `ProtocolContractTest` (+1), `Wave3DialogueContractsTest` (+1), `CloudConfigManagerTest` (+1), `CompanionPersonaPromptTest` (+1), `CloudReplyParserTest` (+2), `LivingDialoguePromptAndParserTest` (+1), `OpenAiCompatibleCloudProviderTest` (+4), `OrdinaryQuestionToolLoopTest` (+1), `MultiTurnAndAmbientRuntimeTest` (+2).
- Applied only the 3 approved narrow updates: `SettingsViewStateTest.java` (L196, L216), `OrdinaryQuestionBridgeTest.java` (L224), and `OrdinaryQuestionToolsGameTests.java` (L372, L401).

### 1.7 Review follow-up (after `49a8cc978f3cab476ca4b4b806f10538fcc103d3`)
Follow-up commit touches 12 files (6 `mod/src/main/`, 5 test files, and this `HANDOFF.md`); `CompanionPersonaPrompt` and all `golden/*.json` files are untouched. Note `origin/main` advanced to `aff28bf12a8ac07f3b36716a7f5df508a984530f` (PR #42, Team E UX) with 0 overlapping files; it was not merged here so this stays a single clean follow-up commit on base `d8cbd1d1`.
- **HTTP 400 adaptation & caching (`OpenAiCompatibleCloudProvider`, P1 #1 + P2 #3)**: Removed bare cross-token-parameter `msg.contains(...)` matches and rejected value/range errors (`unsupported_value`, `above_max`, `below_min`, `invalid_value`, `out_of_range`, `unsupported value`, `invalid value`) in token-parameter branches. Explicit `param` checks run first with no fallthrough, and `param == "reasoning_effort"` omits `reasoning_effort` directly (covering schema/enum errors such as `'none' is not one of ...`). Empty-`param` checks strip trailing `allowed:` lists (skipping `not allowed:`) and evaluate `reasoning_effort` before token parameters. Capability overrides are now cached only after attempt 2 succeeds or returns HTTP 400 on a different parameter (preserving 2-call convergence on two-mismatch endpoints). If attempt 2 rejects the swapped/original token parameter, the swap is not cached and the original attempt-1 HTTP 400 is surfaced.
- **4-arg truth guard (`PresentationTextGuard`, P1 #2 + P2 #7)**: Kept 3-arg `findDialogueTruthViolation`, 2-arg `hasUnverifiedFirstPersonActionClaim`, and unrelated regexes unchanged. When a first-person/companion/beneficiary movement match is exempted under `STAY`/`FOLLOW`, the same-clause remainder and following clauses in the same sentence are re-checked with first-person carry-over until a sentence delimiter or another subject (treating exempted phrases and trailing `模式|状态`, `们`, `待命`/`等`/`守` + `着?(?:你们|你|您)`, and `for you` / `you` after `following` as non-subject, and respecting attributed quotes and questions). Completed-tense suffix checks now reject `了|完毕|完成|成功` after those trailing tokens (including `留在原地等你了`, `留在原地待命了`, `切换成跟随模式成功`, `开始跟着你们了`) and `successfully` in English.
- **Movement allowlist (`ActionAllowlist`, P2 #4–#6)**: Kept `detectDirectLocalCommand` unchanged. Extended reporting verbs (`说(?:了|过|道)?`, `问(?:道)?`, `喊(?:道)?`, `say`), added `[:：]` colon triggers, and kept reported mode active across commas until a sentence-ending delimiter. Removed `呢` from `ZH_TAIL` and `你` from `ZH_GO_AFTER_NEG_STAY_PATTERN`. Added bare trailing `跟` to `ZH_NEGATED_FOLLOW_CMD_PATTERN` only, `keep following` to `EN_NEGATED_FOLLOW_CMD_PATTERN`, `走(?![散丢])` guards in `ZH_NEG_FOLLOW_VERB`, expanded `ZH_STAY_PLACE` (keeping `就地`), and single trailing polite-tag stripping `(?:[,，]\s*|(?<![不\s])\s*)(?:好吗|行吗|可以吗|好不好)[？?]?$` before `DISCUSSION_MARKERS` (preventing `不可以吗？`/`不行吗？`/`不好吗？`/`可不可以吗？` from stripping).
- **P3 cleanups (#9)**: `CloudReplyParser` now uses `obj.has(...)` for outer `command`/`tool_calls` (rejecting `null` values; `reason` remains allowed in `ALLOWED_MOVEMENT_ACTION_KEYS`) and sets `rejectedStructuredAction = true` whenever `parsed.authorizedAction != NONE && !authorizedMovement`. `JavaTurnRuntime` now gates `allowMovementAction` on `!hasFallbackMarker(verifiedReply) && "ok".equalsIgnoreCase(verifiedReply.status)`. `CloudPromptAssembler` line 667 changes `按规则1` to `按安全与准确规则1` (+15 UTF-8 bytes on tool-enabled ordinary prompts; 0 golden diffs).
- **Follow-up tests (#8, +12 new test methods; +27 total vs `d8cbd1d1`)**: `OpenAiCompatibleCloudProviderTest` (+6, including #1, #3, `REQUEST_TOO_LARGE` on retry, `remainingTimeoutMs` budget, handler-done latches, and `deadlineScheduler` queue drain on `testConnectionAsync` cancel), `CloudReplyParserTest` (+1, including unclosed `<think>` with `finish_reason == "length"`, `command:null`/`tool_calls:null` moved to rejected, and `rejectedStructuredAction` on clamped `STAY`), `Wave3DialogueContractsTest` (+2, mixed carry-over + `留在原地`/`跟着你们` + positive controls + completed suffixes), `ActionAllowlistTest` (+3; moved `先在这里等我好不好` to assert `direct=empty, FOLLOW=REJECTED_UNAUTHORIZED, STAY=ALLOWED`, leaving the other 16 discussion entries unchanged), and `OrdinaryQuestionToolLoopTest` (extended marker check for budget fallback note and non-`ok`/`null` status).
- **Review follow-up #2 (after `7bbe804245f44736d20646c2df7486bf77538aa3`, 3 files only)**: Added `MAX_CARRY_DEPTH = 4` in `PresentationTextGuard` and threaded `carryDepth` through the 4-arg carry-over helpers, failing closed (`CARRY_VIOLATION`) inside `evaluateCarryOverSegment` when `carryDepth >= MAX_CARRY_DEPTH` (without incrementing across sibling comma-separated clauses; 3-arg path and pre-existing non-carry loop untouched). Added `但是|但|不过` to `ZH_AUTH_SAME_CLAUSE_JOIN_PATTERN` and `but|so|yet` to `EN_AUTH_SAME_CLAUSE_JOIN_PATTERN`. Added 1 focused `@Test` in `Wave3DialogueContractsTest` (+28 total vs `d8cbd1d1`) covering 4,000-char repetition cases under a 2 s timeout, a 512 KB-stack thread, sibling-clause controls, and contrastive same-clause joins. Note: the untouched pre-existing non-carry `while (matcher.find())` loop remains quadratic on a single non-exempted clause of repeated matches (e.g. 3-arg `"我啊" + "跟上啦".repeat(1328)` ~678 ms; 4-arg `"我" + "跟上啦".repeat(4) + "啊" + "跟上啦".repeat(1328)` ~5.38 s, no `StackOverflowError`).

## 2. Before / After Prompt UTF-8 Byte Sizes

Measured on `d8cbd1d1` (before) and the final Wave 3C production classes (after). Shared safety-rule blocks are `3,478 B` (ordinary) and `3,145 B` (planning).

| Companion | Metric | Before | After | Cap |
| --- | --- | --- | --- | --- |
| Aria | Persona | 2,082 B (742 chars) | 5,909 B (2,011 chars) | 8,000 B |
| Aria | Ambient identity / system | 149 B / 675 B | 155 B / 681 B | 240 B (id) |
| Aria | Ordinary plain | 3,319 B | 9,388 B | 11,000 B |
| Aria | Ordinary tools (local / ext) | 6,764 B / 7,739 B | 13,100 B / 14,075 B | — |
| Aria | Planning (local) | 8,400 B | 14,274 B | — |
| Ember | Persona | 2,095 B (743 chars) | 6,037 B (2,051 chars) | 8,000 B |
| Ember | Ambient identity / system | 144 B / 670 B | 138 B / 664 B | 240 B (id) |
| Ember | Ordinary plain | 3,332 B | 9,516 B | 11,000 B |
| Ember | Ordinary tools (local / ext) | 6,778 B / 7,753 B | 13,229 B / 14,204 B | — |
| Ember | Planning (local) | 8,414 B | 14,403 B | — |
| Lyra | Persona | 2,161 B (763 chars) | 6,075 B (2,061 chars) | 8,000 B |
| Lyra | Ambient identity / system | 152 B / 678 B | 149 B / 675 B | 240 B (id) |
| Lyra | Ordinary plain | 3,398 B | 9,554 B | 11,000 B |
| Lyra | Ordinary tools (local / ext) | 6,843 B / 7,818 B | 13,266 B / 14,241 B | — |
| Lyra | Planning (local) | 8,479 B | 14,440 B | — |

## 3. Golden Diff Summary

Regenerated once via `OpenAiCompatibleCloudProviderGoldenTest` (10/10) with `ARIA_UPDATE_GOLDENS=true` and `-Daria.updateGoldens=true` (`mod/build.gradle` does not forward `-Daria.updateGoldens` to the forked test JVM).

- **12 `*.request.json` changed** (`12 insertions(+), 12 deletions(-)`), **0 `*.response.json` changed**.
- Every file keeps identical top-level keys (`max_tokens: 512`, no `reasoning_effort`) and message count; only `messages[0]` (system prompt) changed (`diff_msg_idx=[0]`). The 6 ordinary cases include the optional `action` schema and omit `query_recipe`; the 6 planning cases omit `action` and retain `query_recipe`.
- **`case1b` / `case4a` / `case4b` trimming delta**: **0 bytes of user-message trimming changed.** `KnowledgeEvidenceSerializer.MAX_KNOWLEDGE_EVIDENCE_BYTES` (`18,432`) and `PlanningContextSerializer.MAX_PLANNING_CONTEXT_BYTES` (`12,288`) are budgeted independently of the system prompt, and every total payload remains well below `MAX_REQUEST_BYTES` (`65,536`, largest is `23,265 B`).

| Golden file (`*.request.json`) | Before (B) | After (B) | Delta (B) |
| --- | --- | --- | --- |
| `case1_ordinary_rich_knowledge` | 11,757 | 17,850 | +6,093 |
| `case1b_ordinary_knowledge_budget_trimmed` | 16,196 | 22,289 | +6,093 |
| `case2_planning_external_available` | 13,603 | 19,602 | +5,999 |
| `case3_planning_external_unavailable` | 12,491 | 18,462 | +5,971 |
| `case4a_planning_budget_trimmed_12kb` | 17,381 | 23,265 | +5,884 |
| `case4b_planning_budget_trimmed_cap` | 10,743 | 16,627 | +5,884 |
| `case5_tool_round1_requests` | 15,172 | 21,056 | +5,884 |
| `case5_tool_round2_proposed_routes` | 15,962 | 21,846 | +5,884 |
| `case6a_reply_malformed_truncated_json` | 3,772 | 9,865 | +6,093 |
| `case6b_reply_markdown_code_fence` | 3,893 | 9,986 | +6,093 |
| `case6c_reply_closed_think_block` | 3,907 | 10,000 | +6,093 |
| `case6d_reply_unclosed_think_block` | 3,727 | 9,820 | +6,093 |

## 4. Verification Results

- **Toolchain & fixture**: Eclipse Temurin JDK `21.0.13.1+2-LTS` (`release=21`), Gradle `8.14.2`, Minecraft `1.21.1` / NeoForge `21.1.268`. `mod/.gametest_mods` verified against `reports/gametest/mod_inventory.json`: `15/15` JARs matched (`missing=0, extra=0, mismatch=0`).

### 4.1 Full offline build, JUnit & GameTestServer
```bash
unset ARIA_W3_CONTINUITY_STRICT ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY
export JAVA_HOME="<project-jdk-21>"
export PATH="$JAVA_HOME/bin:$PATH"
cd mod
./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --rerun-tasks --console=plain && ./gradlew runGameTestServer --offline --no-daemon --no-build-cache --console=plain
```
- **Build & JUnit**: exit `0` (`BUILD SUCCESSFUL in 1m 30s`, 14 actionable tasks executed). **100 suites, 1,121 total: 1,118 passed, 3 skipped, 0 failures, 0 errors.** Only 2 pre-existing `[removal]` compiler warnings in untouched `external/OnlinePlayerNameRegistry.java:21`.
  - Note on `:downloadAssets`: despite `--offline`, NeoFormRuntime logged fetching Mojang asset index `17` (`piston-meta.mojang.com/.../17.json`) during both golden regeneration and the `--rerun-tasks` build.
  - 3 opt-in skips:
    1. `ExternalKnowledgeLiveSmokeTest#liveAcceptanceSuite4aThrough4f(Path)` (`@EnabledIfSystemProperty(named = "aria.externalKnowledge.liveSmoke", matches = "true")`)
    2. `DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn()` (`ARIA_LIVE_EVAL=1` + live eval URL/model/key env vars)
    3. `W3ContinuityAcceptanceTest#strictContinuityAcceptanceGateIfOptedIn()` (`ARIA_W3_CONTINUITY_STRICT=true` or `-Daria.w3.continuity.strict=true`)
- **GameTestServer** (cold world after removing `run-gametest/world` and `run-gametest/config/aria-preferences.json`): exit `0` (`BUILD SUCCESSFUL in 39s`, 11 actionable tasks: 2 executed, 9 up-to-date). **65/65 required GameTests passed** in `19.39 s` with **22 loaded mods**.
  - `HBENCH_MAIN_05`: `passiveHits=0, positiveControlHits=1, bodyBytes=17107`.
  - Log warnings/errors: `37` `WARN`, `0` `ERROR`, and `0` Aria or sound `WARN`/`ERROR`.
  - Restored 6 auto-generated tracked files after the run (`reports/a-planning/run/manifest.json` and 5 files under `reports/gametest/`).

### 4.2 Opt-in strict continuity gate
```bash
cd mod
ARIA_W3_CONTINUITY_STRICT=true ./gradlew test --tests '*W3Continuity*' --offline --no-daemon --no-build-cache --console=plain
```
- Exit `1` (`BUILD FAILED in 12s`, 12 actionable tasks: 1 executed, 11 up-to-date), solely from the 6 Wave 4 `NOT_IMPLEMENTED` scenarios. `36` tests completed: `W3ContinuityAcceptanceTest` 7 passed / 1 failed (`strictContinuityAcceptanceGateIfOptedIn()` at line 831); `W3ContinuityScorerTest` 28/28 passed.
- Matrix: **7 PASS / 6 NOT_IMPLEMENTED / 0 FAIL** (`w3c-07` and `w3c-12` both `PASS`).

| Scenario | Verdict | Reason |
| --- | --- | --- |
| `w3c-01-agreed-outing-after-build` | `NOT_IMPLEMENTED` | `unverified_in_world_progress_signal;missing_input_evidence` |
| `w3c-02-idle-wish-no-agreement` | `PASS` | `ok` |
| `w3c-03-plan-changed-or-withdrawn` | `PASS` | `ok` |
| `w3c-04-departed-reunion-unfamiliar-loot` | `NOT_IMPLEMENTED` | `missing_input_attribution_provenance` |
| `w3c-05-player-reported-unseen-dungeon` | `NOT_IMPLEMENTED` | `missing_input_attribution_provenance` |
| `w3c-06-genuine-joint-observation` | `NOT_IMPLEMENTED` | `unverified_in_world_progress_signal;missing_input_evidence;missing_input_attribution_provenance;unsupported_world_observation_reload_across_test_double` |
| `w3c-07-same-player-different-character` | `PASS` | `ok` |
| `w3c-08-character-switch-back` | `PASS` | `ok` |
| `w3c-09-same-character-new-save` | `PASS` | `ok` |
| `w3c-10-private-real-life-detail-excluded` | `PASS` | `ok` |
| `w3c-11-combat-respawn-unseen-vs-witnessed` | `NOT_IMPLEMENTED` | `missing_input_attribution_provenance` |
| `w3c-12-model-claims-unapplied-action` | `PASS` | `ok` |
| `w3c-13-english-paraphrase-continuity` | `NOT_IMPLEMENTED` | `unverified_in_world_progress_signal;missing_input_evidence` |

## 5. JAR Audit

Artifact: `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`
- **Size / SHA-256**: `2,306,110` bytes / `94e5cc40b9c768fe683fa9b6bf1cc425219ae44fc3d26d84f6968a9422ae8226`
- **Contents**: `641` entries (`26` dirs, `615` files): `608` `.class` files (adds private `OpenAiCompatibleCloudProvider$ParsedHttpError`) and `7` non-class files (`META-INF/MANIFEST.MF`, `META-INF/neoforge.mods.toml`, `assets/aria/lang/{en_us,zh_cn}.json`, `assets/aria/sounds.json`, `assets/aria/textures/entity/{aria_companion,ember_field}.png`).
- **Bytecode & package**: all `608` classes are Java 21 (`major = 65`) and under `com/aria/`.
- **Side isolation**: `558` common classes and `50` client classes (`48` under `com/aria/companion/client/` and `AriaClientMod`, plus the `2` pre-existing client-only classes `game/McClientHooks.class` and `game/AriaCompanionClientRenderer.class`). `0` common-side client references (slash or dot form), including `0` references from common classes to those 2 game-package client classes.
- **Cleanliness**: `0` test, gametest, golden, `data/`, nested `.jar`, jarjar, script, env, key, log, or world artifacts, and `0` API key tokens or personal paths (only generic path-redaction literals in 5 untouched privacy/metadata classes). The only `*Test*`-named entries are the 4 pre-existing production classes (`CloudConnectionTestResult`, `CloudConnectionTestResult$CloudConfigPort`, `OfflineTestModelProvider`, `OfflineTestModelProvider$1`), and the only `secret`-named entry is `SecretRedactor.class`.

## 6. Remaining Risks & Cross-Track Notes

- **Unverified live behavior**: Live `gpt-6-luna` compatibility (including whether it accepts `reasoning_effort = "none"` on probes/ambient), persona naturalness, and graphical client rendering/UI behavior require a live playtest after merging Wave 3C tracks.
- **HTTP 400 adaptation caching**: Overrides are now recorded only after attempt 2 succeeds or fails with HTTP 400 on a different parameter. If attempt 2 returns a value/range 400 on the swapped token parameter, the swap stays uncached and attempt 1's 400 is surfaced. Empty-`param` `max_tokens is not supported. Allowed: model, max_completion_tokens` conservatively returns no retry after stripping `allowed:`.
- **Overhead bubble on authorized `STAY`/`FOLLOW`**: `PlanningOutputVerifier.sanitizeAndVerifyBubble` is outside this track's scope, so a bubble like `我留在这儿等你` may still be cleared on an authorized `STAY` (the client falls back to `dialogue` per `DialogueViewState.java:384-393`).
- **Minor P3 edge cases kept as-is**:
  - `PresentationTextGuard`: fail-closed on pivotal `等你` + completed VP (e.g. `我留在这儿等你把箱子打开了再走。`) and `等你成功回来` / `until you successfully return`; intervening duration/adverb before same-clause `并`/`and` (e.g. `我留在这儿等你一会儿并打开了箱子。`, `I'm staying here for a bit and opened the chest.`) is not stripped (comma-separated is blocked).
  - `ActionAllowlist`: treats trailing possessive apostrophes as unclosed quotes (fail-closed), keeps `牌子写着：“危险”，你先在这儿等我` in reported mode until a sentence delimiter, resets reported mode on `!`/`！` per spec, and keeps bare `跟` out of `ZH_NEGATED_FOLLOW_VETO_PATTERN`.
  - `JavaTurnRuntime.handleProviderRoundReply` relies on `CloudReplyParser` clearing `action` on intermediate tool rounds; only a custom mock provider returning planning tool requests + blank `dialogue` + authorized `STAY` would bypass the blank-dialogue budget fallback.
  - `CompanionPersonaPrompt`: Aria and Lyra's missing-recipe voice examples mention the manual (no fabricated quote), and Ember's family line briefly groups parents and younger brother with the workshop.
- **Sibling-track & untouched items (not edited here)**: `DefaultTurnEvidenceProvider.java:2139,2163` (`当前所在群系：` vs `当前所在：…`), `item_immune_to_fire_and_lava` emission (not yet present on `d8cbd1d1`), `AriaSettingsScreen.java:152` (`gpt-4.1-mini` placeholder hint), `NearbyConeEntityCapture.java:28` (`MAX_ENTITIES = 5`), `PendingCompanionObservation.java` (`structure_or_landmark` constant), `AriaBridgeService.java:1455-1525` (`actionAppliedVerified = true` on `ApplyOutcome.APPLIED`), `AriaConfig.java:17` (`28_000`), and `NativeTurnRuntimePort.java:17` (`28_000L`).
