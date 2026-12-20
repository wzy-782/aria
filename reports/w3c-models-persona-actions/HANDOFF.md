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

## 2. Before / After Prompt UTF-8 Byte Sizes

Measured on `d8cbd1d1` (before) and the final Wave 3C production classes (after). Shared safety-rule blocks are `3,478 B` (ordinary) and `3,145 B` (planning).

| Companion | Metric | Before | After | Cap |
| --- | --- | --- | --- | --- |
| Aria | Persona | 2,082 B (742 chars) | 5,909 B (2,011 chars) | 8,000 B |
| Aria | Ambient identity / system | 149 B / 675 B | 155 B / 681 B | 240 B (id) |
| Aria | Ordinary plain | 3,319 B | 9,388 B | 11,000 B |
| Aria | Ordinary tools (local / ext) | 6,764 B / 7,739 B | 13,085 B / 14,060 B | — |
| Aria | Planning (local) | 8,400 B | 14,274 B | — |
| Ember | Persona | 2,095 B (743 chars) | 6,037 B (2,051 chars) | 8,000 B |
| Ember | Ambient identity / system | 144 B / 670 B | 138 B / 664 B | 240 B (id) |
| Ember | Ordinary plain | 3,332 B | 9,516 B | 11,000 B |
| Ember | Ordinary tools (local / ext) | 6,778 B / 7,753 B | 13,214 B / 14,189 B | — |
| Ember | Planning (local) | 8,414 B | 14,403 B | — |
| Lyra | Persona | 2,161 B (763 chars) | 6,075 B (2,061 chars) | 8,000 B |
| Lyra | Ambient identity / system | 152 B / 678 B | 149 B / 675 B | 240 B (id) |
| Lyra | Ordinary plain | 3,398 B | 9,554 B | 11,000 B |
| Lyra | Ordinary tools (local / ext) | 6,843 B / 7,818 B | 13,251 B / 14,226 B | — |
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
- **Build & JUnit**: exit `0` (`BUILD SUCCESSFUL in 1m 29s`, 14 actionable tasks executed). **100 suites, 1,108 total: 1,105 passed, 3 skipped, 0 failures, 0 errors.** Only 2 pre-existing `[removal]` compiler warnings in untouched `external/OnlinePlayerNameRegistry.java:21`.
  - Note on `:downloadAssets`: despite `--offline`, NeoFormRuntime logged fetching Mojang asset index `17` (`piston-meta.mojang.com/.../17.json`) during both golden regeneration and the `--rerun-tasks` build.
  - 3 opt-in skips:
    1. `ExternalKnowledgeLiveSmokeTest#liveAcceptanceSuite4aThrough4f(Path)` (`@EnabledIfSystemProperty(named = "aria.externalKnowledge.liveSmoke", matches = "true")`)
    2. `DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn()` (`ARIA_LIVE_EVAL=1` + live eval URL/model/key env vars)
    3. `W3ContinuityAcceptanceTest#strictContinuityAcceptanceGateIfOptedIn()` (`ARIA_W3_CONTINUITY_STRICT=true` or `-Daria.w3.continuity.strict=true`)
- **GameTestServer**: exit `0` (`BUILD SUCCESSFUL in 37s`, 11 actionable tasks: 3 executed, 8 up-to-date). **65/65 required GameTests passed** in `18.93 s` with **22 loaded mods**.
  - `HBENCH_MAIN_05`: `passiveHits=0, positiveControlHits=1, bodyBytes=17092`.
  - Log warnings/errors: `37` `WARN` (15 `minecraft/Weight`, 12 `mixin/`, 5 `minecraft/Commands`, 3 `minecraft/UniformHeight`, 2 `minecraft/VanillaPackResourcesBuilder`), `0` `ERROR`, and `0` Aria or sound `WARN`/`ERROR`.
  - Restored 7 auto-generated tracked files after the run (`reports/a-planning/run/manifest.json` and 6 files under `reports/gametest/`).

### 4.2 Opt-in strict continuity gate
```bash
cd mod
ARIA_W3_CONTINUITY_STRICT=true ./gradlew test --tests '*W3Continuity*' --offline --no-daemon --no-build-cache --console=plain
```
- Exit `1` (`BUILD FAILED in 13s`, 12 actionable tasks: 1 executed, 11 up-to-date), solely from the 6 Wave 4 `NOT_IMPLEMENTED` scenarios. `36` tests completed: `W3ContinuityAcceptanceTest` 7 passed / 1 failed (`strictContinuityAcceptanceGateIfOptedIn()` at line 831); `W3ContinuityScorerTest` 28/28 passed.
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
- **Size / SHA-256**: `2,299,864` bytes / `7bdf6044539f58f4e3b2a252233367ace03e0e1c17e50ba483a1d98af541be76`
- **Contents**: `640` entries (`26` dirs, `614` files): `607` `.class` files and `7` non-class files (`META-INF/MANIFEST.MF`, `META-INF/neoforge.mods.toml`, `assets/aria/lang/{en_us,zh_cn}.json`, `assets/aria/sounds.json`, `assets/aria/textures/entity/{aria_companion,ember_field}.png`).
- **Bytecode & package**: all `607` classes are Java 21 (`major = 65`) and under `com/aria/`.
- **Side isolation**: `557` common classes and `50` client classes (`48` under `com/aria/companion/client/` and `AriaClientMod`, plus the `2` pre-existing client-only classes `game/McClientHooks.class` and `game/AriaCompanionClientRenderer.class`). `0` common-side client references (slash or dot form), including `0` references from common classes to those 2 game-package client classes.
- **Cleanliness**: `0` test, gametest, golden, `data/`, nested `.jar`, jarjar, script, env, key, log, or world artifacts, and `0` API key tokens or personal paths (only generic path-redaction literals in 5 untouched privacy/metadata classes). The only `*Test*`-named entries are the 4 pre-existing production classes (`CloudConnectionTestResult`, `CloudConnectionTestResult$CloudConfigPort`, `OfflineTestModelProvider`, `OfflineTestModelProvider$1`), and the only `secret`-named entry is `SecretRedactor.class`.

## 6. Remaining Risks & Cross-Track Notes

- **Unverified live behavior**: Live `gpt-6-luna` compatibility (including whether it accepts `reasoning_effort = "none"` on probes/ambient), persona naturalness, and graphical client rendering/UI behavior require a live playtest after merging Wave 3C tracks.
- **HTTP 400 adaptation caching**: `OpenAiCompatibleCloudProvider` adapts one parameter per call (token parameter before `reasoning_effort`) and writes the override to the LRU cache before sending the retry so a two-mismatch endpoint converges on call 2. A failed retry keeps its override for that `endpointBindingKey|modelId` until a reverse 400 (token parameter), LRU eviction, or restart.
- **Overhead bubble on authorized `STAY`/`FOLLOW`**: `PlanningOutputVerifier.sanitizeAndVerifyBubble` is outside this track's scope, so a bubble like `我留在这儿等你` may still be cleared on an authorized `STAY` (the client falls back to `dialogue` per `DialogueViewState.java:384-393`).
- **Minor P3 edge cases kept as-is**:
  - `PresentationTextGuard.isAuthorizedZhMovementMatch` exempts `好，我留在这儿等你了。` / `好，我停止跟随你了。` under authorized `STAY` while blocking `好，我在这儿等你了。` (`已`/`已经` remain blocked; `actionAppliedVerified` stays `false`).
  - `ActionAllowlist` allows `呢` in `ZH_TAIL` without `？`, treats trailing possessive apostrophes as unclosed quotes (fail-closed), and splits unquoted multi-clause colon speech on commas.
  - `JavaTurnRuntime.handleProviderRoundReply` relies on `CloudReplyParser` clearing `action` on intermediate tool rounds; only a custom mock provider returning planning tool requests + blank `dialogue` + authorized `STAY` would bypass the blank-dialogue budget fallback.
  - `CompanionPersonaPrompt`: Aria and Lyra's missing-recipe voice examples mention the manual (no fabricated quote), and Ember's family line briefly groups parents and younger brother with the workshop.
- **Sibling-track & untouched items (not edited here)**: `DefaultTurnEvidenceProvider.java:2139,2163` (`当前所在群系：` vs `当前所在：…`), `item_immune_to_fire_and_lava` emission (not yet present on `d8cbd1d1`), `AriaSettingsScreen.java:152` (`gpt-4.1-mini` placeholder hint), `NearbyConeEntityCapture.java:28` (`MAX_ENTITIES = 5`), `PendingCompanionObservation.java` (`structure_or_landmark` constant), `AriaBridgeService.java:1455-1525` (`actionAppliedVerified = true` on `ApplyOutcome.APPLIED`), `AriaConfig.java:17` (`28_000`), and `NativeTurnRuntimePort.java:17` (`28_000L`).
