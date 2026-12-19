# Wave 3A Track 1 (Team A + Team C) — Living Dialogue Brain & Shared Wave 3 Contracts (`HANDOFF.md`)

- **Branch**: `a-c/living-dialogue-brain` (targeted recheck commit on top of `28dadf15ebd1cf8e38ef42b501baa6f72bebcc6c`; prior `992c00171c9c57da23e03e1c54e0467b4dd14c13`)
- **Baseline (`origin/main`)**: `efb9333fa5a2c6736ea4c4ee786d8d6b9224cfb9` (verified unchanged; `origin/e-g/living-animation-and-voice` @ `3edfd46` has zero file overlap)
- **Isolated Worktree**: `/home/wangziyi_google_com/W3A-Track1/repo` (`/home/wangziyi_google_com/aria`, root `STATUS.md`, `README.md`, `TESTING.md`, `mod/build.gradle`, `bridge/`, `client/`, `game/`, `planning/`, `resources/assets/`, `CompanionPersonaPrompt.java`, `qa/` tests, and all `providers/golden/*` files untouched in this round)
- **Toolchain**: Eclipse Adoptium OpenJDK `21.0.13.1+2-LTS`, Gradle `8.14.2`, Minecraft `1.21.1` / NeoForge `21.1.268` (zero paid/external API calls; `ARIA_LLM_API_KEY`, `ARIA_UPDATE_GOLDENS`, `ARIA_EXTERNAL_LIVE_SMOKE`, `OPENAI_API_KEY`, `DEEPSEEK_API_KEY` all unset)

---

## 1. Targeted Recheck Round (on top of `28dadf15`) — Before / After

Phase A added 14 focused reproduction tests (using only `28dadf15` APIs, real `JavaTurnRuntime` + `OpenAiCompatibleCloudProvider`, and the `127.0.0.1` HTTP fixture) and ran them against untouched `28dadf15` production code: **51 tests, 38 passed (37 existing + 1 already-holding guard), 13 failed** (exit 1). Phase B added the smallest production fixes plus 13 new-API/edge-case tests (+27 `@Test` methods total).

| Area | Before (`28dadf15` reproduction) | After (this commit) |
|---|---|---|
| **1. Pending observation retention** | `pendingObservationSurvivesUnrelatedTurnWithinTtlAndOmitsCoords` FAILED: after `"怎么合成铁镐？"`, `peekPendingObservation` was empty and `"刚才你发现什么了？"` dropped `pending_observation` (`testpack:altar`, `"石台"`, direction, and fact). | `pending_observation` carries `observation_id`, `freshness: "past_observation"`, and `observed_at_ms` (no coordinates) with a conditional system rule (`PENDING_OBSERVATION_SYSTEM_RULE`, 551 UTF-8 bytes, reverted if trimmed at 65 KB). Retained with original `createdAtMs`/`expiresAtMs` across unrelated ordinary, planning, and `pinned_target` turns, unacknowledged/plain-text replies, timeouts, non-`ok`, errors, and fallbacks. Cleared only on an `ok`, non-fallback reply whose `addressed_observation_id` matches the non-empty supplied `observation_id` and stored `(observationId, createdAtMs, expiresAtMs)`, or on TTL expiry, supersession, or session clear. |
| **2. Presentation text & action boundary** | 6 new tests FAILED across runtime, parser, and planning verifier: unsafe narrations (`"Ember 已经停止跟随"`, `"Ember 有些好奇"`, `"Aria 已经停止跟随"`, `"Aria 感到担心，已不再跟随"`, `"ev-1 VERIFIED_CURRENT"`, ZH names, raw JSON, action assertions), bad `overheadBubble`, spoofed `speaker`, and wrong-companion/action ambient notices (incl. `"[Ember] ..."` / `"【艾姆柏】..."`) passed through. | Shared `PresentationTextGuard` + canonical `PlanningCompanionId.displayNameZh()` (`艾莉娅`, `艾姆柏`, `莉拉`) enforce think-tag, raw-JSON, EN/ZH crossover (with bounded masking of known in-world object display names), internal ID/status token, prompt-injection, and conservative ZH/EN action-assertion checks (pre- and post-truncation). Applied to ordinary turns (tools on/off, docs on/off), planning turns, and ambient notices. Bad `narration`/`overheadBubble` are suppressed to `null` while keeping safe `dialogue` (and preserving full fallback on external-doc narration injection via `narrationInjectionDetected`). Invalid ambient notices return `error` with nothing stored, no mood/gesture change, no UI callback, no retry, and spent permit retained. `speaker` is locked to the trusted active companion; `actionAppliedVerified` is unconditionally `false` in `JavaTurnRuntime`. |
| **3. Late turn after save switch / logout** | 2 new tests FAILED: late `SESSION_A` turn after `A -> B` made 1 HTTP call and recreated `A` history and `HAPPY` mood; post-logout `A`/`B` made 2 extra calls; late local-planning turn wrote 1 memory mutation. | `submitTurn` checks `shutdown` and `isSessionRejected` under `sessionStateLock` before fast-path/provider checks and before `inFlight.put` (returning an immediately cancelled handle with `NativeTurnException("cancelled", ...)` and never evicting a colliding active `requestId`). Added `sessionSwitchEpoch` to block `A -> B -> A` and `A -> null -> A` races while keeping never-bound runtimes and same-session `A -> A` intact. Re-checked before dispatch, completion, state mutation, and `commitPlanningMutationAfterSuccess` (skips `applyGuardedMutation` when stale/shutdown). |
| **4. Active companion (`ActiveCompanionPort`)** | `unboundLocalPlanningTurnForEmberUpdatesTrackedActiveCompanion` FAILED (unbound local planning left tracked companion on `aria`); no `setActiveCompanionPort` existed on `NativeTurnRuntimePort`. | Added `default void setActiveCompanionPort(ActiveCompanionPort port) {}` on `NativeTurnRuntimePort`, implemented on `JavaTurnRuntime` (queried outside `sessionStateLock`; `null` return maps to `ARIA`; thrown error logs and falls back). Governs `currentMood`, `peekPendingObservation`, `recordPendingObservation`, `conversationHistory`, callback delivery, and blank-`companionId` ordinary turns (ahead of `planningMemoryPort`). Unbound fallback also updates on local-planning turns. Old in-flight work stays scoped to its own companion key and never notifies or overwrites the new companion; the shared rate limiter is never reset. |
| **5. Presentation cues & ambient `moodExplicit`** | 2 new tests FAILED: `finalizeDeadlineOrBudgetReached` kept discarded `narration = "Aria 有些开心"` on blank tool-only replies; ambient absent/invalid/non-primitive/plain-text moods overwrote `WORRIED` with `CALM`. (`replyAndAmbientParsersIgnoreWireActionAppliedVerifiedAndNonPrimitiveCues` already PASSED on `28dadf15` and remains as a guard.) | `finalizeDeadlineOrBudgetReached` (when `blankDialogueBefore`) clears `narration`, `mood` (`"calm"`), `gesture` (`"none"`), `moodExplicit` (`false`), `addressedObservationId` (`null`), and replaces `overheadBubble` with `groundedBubbleZh` (when non-blank on planning) or a derived short bubble; `buildDeadlineFallbackReply` resets the same fields plus `actionAppliedVerified = false`. `AmbientReactionResult` adds trailing `boolean moodExplicit` (source-compatible 6-arg ctor and 5-arg `ok` delegate with `mood != null`; 6-arg `ok` accepts explicit flag; forced `false` when `mood == null`, status != `ok`, or `systemNotice` is empty). Non-explicit ambient moods preserve `sessionMoods`, suppress `onMoodChanged`, and store the preserved mood on `PendingCompanionObservation`; explicit `"calm"` transitions and notifies. |

### Intentional Test Fixture Adjustments (zero assertions weakened)
1. `MultiTurnAndAmbientRuntimeTest.ambientObservationAnchorsFollowUpConsumesOnceAndEvictsExpiredObservations` (orig. line 272): follow-up mock JSON now echoes `addressed_observation_id` from `pending_observation.observation_id` to match the explicit-acknowledgment contract.
2. `MultiTurnAndAmbientRuntimeTest.sameSessionCharacterSwitchIsolatesStateWhileSharingRateLimiter` (orig. line 605): Ember's follow-up mock JSON now echoes `addressed_observation_id`.
3. `LivingDialoguePromptAndParserTest.ambientWorstCasePayloadsStayWithin2048BytesAndProviderGuardsCap` (orig. line 1036): sets an Ember-matching mock notice for `worstCaseAmbient("ember", filler)` (previously used the default Aria notice, now rejected as companion crossover).

### Scope & Files Changed (15 files vs `28dadf15`: 14 modified, 1 new)
- `protocol/` (4 modified, 1 new): `AmbientReactionResult.java`, `AriaProtocolModels.java`, `NativeTurnRuntimePort.java`, `PlanningCompanionId.java`, `PresentationTextGuard.java` (new)
- `providers/` (3 modified): `CloudPromptAssembler.java`, `CloudReplyParser.java`, `OpenAiCompatibleCloudProvider.java` (coordinator-approved 1-line edit at line 305 passing `java.util.List.of(request.targetDisplayName())` to `parseAmbientReactionResponse` so real ambient object names such as `Ember Lantern` or `茉莉拉面` are not overblocked at the parser boundary)
- `runtime/` (2 modified): `JavaTurnRuntime.java`, `PlanningOutputVerifier.java` (`ConversationHistoryStore.java` untouched; `PlanningOutputVerifier.truncate` also now strips trailing lone high surrogates when `text.length() <= maxLen`)
- `test/java/` (4 modified): `protocol/Wave3DialogueContractsTest.java` (10 -> 13), `providers/LivingDialoguePromptAndParserTest.java` (9 -> 15), `runtime/MultiTurnAndAmbientRuntimeTest.java` (16 -> 32), `runtime/PlanningOutputVerifierTest.java` (12 -> 14)
- `reports/` (1 modified): `reports/w3-dialogue-brain/HANDOFF.md`
- `providers/golden/`: **0** files changed (base system prompts unchanged at `3,090–3,241 B`; `PENDING_OBSERVATION_SYSTEM_RULE` is emitted only when `pending_observation` is present; new `CompanionReplyResponse` fields `addressedObservationId` and `narrationInjectionDetected` are `transient`; `CloudReplyParser.toCompanionReplyResponse` keeps `overheadBubble` untouched to preserve `case6a`, while `JavaTurnRuntime` and `PlanningOutputVerifier` guard `overheadBubble` before delivery).

*(Retained from `992c0017` and `28dadf15`: v2 Layer-1B canon in `CompanionPersonaPrompt.java` [Aria 1,947 B, Ember 2,098 B, Lyra 2,053 B], strictly alternating `[system, (user, assistant)*, user]` messages, `<= 2,048 B` ambient / `<= 65,536 B` ordinary payload caps, 10 s ambient timeout, mid-flight mute cancellation, and the 7 lead-approved `qa/` mock-harness edits.)*

---

## 2. Final Semantics & Required Wiring for Wave 3B (Tracks 3 & 4)

- **Mandatory runtime wiring (Track 4)**:
  - Bind `runtime.setActiveCompanionPort(ActiveCompanionRegistry.port())` at startup so `currentMood`, `peekPendingObservation`, `recordPendingObservation`, `conversationHistory`, and callback gating reflect the active companion before any model call.
  - Forward `setSilentMode(boolean)` and `setUiCallback(DialogueUiCallback)` from `AriaBridgeService` onto `NativeTurnRuntimePort`.
  - Override and marshal `DialogueUiCallback.onAmbientObservation(PendingCompanionObservation)` and `DialogueUiCallback.onMoodChanged(CompanionMood, String)` onto the client thread in both `McRegistrationHooks.wrapUiCallback` and `UxClientHooks.ClientThreadUiCallback` (runtime invokes them off the client thread).
  - Always pass the explicit active `companionId` on `AmbientReactionRequest` (its compact constructor normalizes blank/null to `"aria"`). Note that `NativeTurnRequest.resolvedCompanionId()` still prefers `planningContext.companionId()` on non-active passthrough bundles.
  - Submit ambient events with `request.withTarget(targetId, x, y, z)` so local-only `targetId` and coordinates are stored once without appearing on ambient wire JSON (and coordinates never appear on follow-up wire JSON). Calling `recordPendingObservation` with the same non-empty `observationId` updates without re-firing `onAmbientObservation`; keep `createdAtMs`/`expiresAtMs` (as `withTargetPos`/`withTargetId` do) if an in-flight acknowledgment should still match it.
  - Only Java/bridge may set `CompanionReplyResponse.actionAppliedVerified = true` after an action is actually `APPLIED` (and emit real action receipts). Every model/runtime reply leaves it `false`.
  - Late `submitTurn` calls for a non-active session after `onSessionChanged` return an immediately cancelled handle (`isCancelled() == true`, `NativeTurnException` code `"cancelled"`, reason `session_changed` or `session_ended`).
  - `AmbientReactionRateLimiter` remains a single instance-level rolling window (`100 s` cooldown, `18/hr` default, `24/hr` hard cap) shared across companions and session switches.
- **UI & cue semantics (Track 3)**:
  - `reply.narration` (`<= 36` chars, nullable) and `reply.overheadBubble` (`<= 64` chars, nullable) are already guarded by `JavaTurnRuntime`; `PlanningOutputVerifier` exempts `VIOLATION_UNSUPPORTED_ACTION` solely for exact authoritative Java-authored `groundedBubbleZh` (and `"[离线测试模式] "`-prefixed) on local-only or `PERSIST_SELECTED`/`PAUSE`/`REJECT` planning turns.
  - Check `reply.moodExplicit` and `AmbientReactionResult.moodExplicit()` to distinguish an explicit `"calm"` from an omitted/invalid/defaulted `CALM`. On `PendingCompanionObservation`, `mood()` already holds the preserved effective session mood when an ambient reply omits/invalidates `mood`.
  - `AmbientReactionResult.ok` (5-arg) and 6-arg constructor treat non-null `mood` as explicit (when `isOk()`); use the 6-arg `ok(..., moodExplicit)` or 7-arg constructor to pass `moodExplicit = false` explicitly.

---

## 3. Verification Commands & Actual Results

Executed in one shell from `/home/wangziyi_google_com/W3A-Track1/repo` with `JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21`:

```bash
unset ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY
cd mod
./gradlew verifyJavaToolchain test build --no-daemon --no-build-cache --console=plain && ./gradlew runGameTestServer --no-daemon --no-build-cache --console=plain
```

- **Phase A red-phase (before fixes, `28dadf15`)**: targeted 3-class run — `51` tests (`38` passed, `13` failed, exit 1).
- **Phase C full JUnit + toolchain + build**: **PASS** (`BUILD SUCCESSFUL in 1m 6s`) — **`82` suites, `809` tests (`807` passed, `2` skipped, `0` failures, `0` errors)**.
  - Focused suites: `Wave3DialogueContractsTest` `13/13`, `LivingDialoguePromptAndParserTest` `15/15`, `MultiTurnAndAmbientRuntimeTest` `32/32`, `PlanningOutputVerifierTest` `14/14`, `OpenAiCompatibleCloudProviderGoldenTest` `10/10`, `CompanionPersonaPromptTest` `5/5`.
  - Skipped (established live opt-ins only): `ExternalKnowledgeLiveSmokeTest#liveAcceptanceSuite4aThrough4f(Path)`, `DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn()`.
- **Phase C headless NeoForge GameTests**: **PASS** (`BUILD SUCCESSFUL in 30s`) — **`39/39` required tests passed in `13.08 s`** (`HBENCH_MAIN_05`: `passiveHits=0, positiveControlHits=1, bodyBytes=10514`). Auto-generated `reports/a-planning/run/manifest.json` and `reports/gametest/*` were restored.
- **Production JAR audit (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`)**: **PASS** — `1,971,144` bytes, SHA-256 `e538dd834c2fe659a29fa1c5c3412076c90151cd1c7d0f0eb42cfccad0b9747d`, `570` entries, `538/538` Java 21 classes (`major=65`), `0` non-`com/aria/` classes, `0` test/gametest/golden/mod/jarjar/script/credential entries, `511/511` common classes with `0` `net/minecraft/client/` or `com/mojang/blaze3d/` references (`27` client-only classes).

---

## 4. Honest Live-Testing Limits & Residual Risks

- **No live cloud LLM or desktop GUI run**: All checks are L1 unit, L2 loopback HTTP (`127.0.0.1`) mock, and L3 headless NeoForge GameTest. Real-model compliance with `addressed_observation_id` (neither over-acknowledging unrelated turns nor omitting it on true follow-ups), naturalness of v2 Layer-1B voice, and interactive split-screen UI/ambient-observer behavior remain unverified until Wave 3B wiring and owner live playtesting.
- **Pattern-based presentation guard**: `PresentationTextGuard` uses conservative ZH/EN patterns rather than semantic verification; novel paraphrases or third-language action claims could slip past, and a few phrasing overlaps (e.g., `"站在原地"`) fail closed by suppressing optional narration/notice.
- **Minor residual edge cases**: `commitPlanningMutationAfterSuccess` runs `applyGuardedMutation` outside `sessionStateLock` to avoid holding the lock across disk I/O, leaving a narrow TOCTOU window if `onSessionChanged` races mid-write. Empty-ID `PendingCompanionObservation` entries cannot be cleared via `addressed_observation_id` and remain until TTL expiry, supersession, or session clear. Unlisted `sk-` tokens split after `>= 3` chars (when `apiKey` is null/different) can still leave their suffix after `[REDACTED]`.
