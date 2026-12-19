# Wave 3A Track 1 (Team A + Team C) — Living Dialogue Brain & Shared Wave 3 Contracts (`HANDOFF.md`)

- **Branch**: `a-c/living-dialogue-brain` (review-fix commit on top of `992c00171c9c57da23e03e1c54e0467b4dd14c13`)
- **Baseline (`origin/main`)**: `efb9333fa5a2c6736ea4c4ee786d8d6b9224cfb9` (verified unchanged)
- **Isolated Worktree**: `/home/wangziyi_google_com/W3A-Track1/repo` (`/home/wangziyi_google_com/aria`, root `STATUS.md`, `README.md`, `TESTING.md`, `mod/build.gradle`, `client/`, `game/`, `bridge/`, and `resources/assets/` untouched)
- **Toolchain**: Eclipse Adoptium OpenJDK `21.0.13.1+2-LTS`, Gradle `8.14.2`, Minecraft `1.21.1` / NeoForge `21.1.268` (`env -u ARIA_LLM_API_KEY -u ARIA_UPDATE_GOLDENS -u ARIA_EXTERNAL_LIVE_SMOKE`, zero paid/external API calls)

---

## 1. Review-Fix Round Summary (on top of `992c0017`)

| Role | Scope | Status |
|---|---|---|
| **Coordinator** | Additive `protocol/` fixes (items 4, 12, 14, 17), 3 post-QA one-line edge-case fixes, final verification & JAR/golden audit, `HANDOFF.md`, commit & push | Done |
| **`runtime-fix`** | `ConversationHistoryStore`, `AmbientReactionRateLimiter`, `JavaTurnRuntime`, `PlanningOutputVerifier` (items 2-store, 3, 4, 5, 7, 8, 9, 12-runtime, 13, 17) | Done & retired |
| **`canon-prompt-fix`** | `CompanionPersonaPrompt`, `CloudPromptAssembler`, `CloudReplyParser`, `OpenAiCompatibleCloudProvider`, `CloudTextSanitizer`, `CompanionPersonaPromptTest`, 12 golden `*.request.json` (items 1, 2-assembler, 4-assembler, 6, 10, 11, 12-parser/prompt, 15, 16-rules, 17-sanitizer) | Done & retired |
| **`qa-fix`** | `Wave3DialogueContractsTest`, `CompanionPersonaPromptTest`, `LivingDialoguePromptAndParserTest`, `PlanningOutputVerifierTest`, `MultiTurnAndAmbientRuntimeTest` (item 16), independent diff/ownership review, full verification | Done & retired |

### P1 Fixes
1. **v2 Layer-1B canon (`CompanionPersonaPrompt.java`, `CompanionPersonaPromptTest.java`)**:
   - Replaced all superseded `design/narrative-v1/` origins, mottos, props, and foods (including `单界实证` in `LYRA_AMBIENT_IDENTITY`) with natural prose grounded strictly in `reports/c-narrative/voice/{aria,ember,lyra}_card.md` Section 1B and `reports/c-narrative/canon/AUDIT_SUMMARY.md` (~1700-era separate-world hometown; Aria 27 / 19–26–27 postings; Ember 24 / first posting / precision mechanical repair workshop family with parents & younger brother; Lyra looks ~25–30 / field research into magic & local customs, no built-in mod spells).
   - Separated `SELECTION_SCREEN_1A_ONLY_TERMS` (`测绘局`, `局里`, `弟弟`) from strictly banned Layer-3A/3B secrets (including `地理测绘、远地勘察及特别事务总局`, `远地勘察`, `特别事务`, `总局`, `小六岁`, `学徒`, and all existing Layer-3 and `V1_AND_SECRET_BANNED_TERMS`). `弟弟` is allowed only in Ember's 1B prompt; all 1A-only terms remain banned from `ambientIdentityLine`. Prompt instructs the model to mention `测绘局`/`局里` only casually when asked and never dump full bureau names or institutional jargon unprompted.
   - Raised `MAX_PERSONA_UTF8_BYTES` to `2_200`, changed `禁舞台动作` to `对话禁舞台动作`, and kept zero cross-companion leakage (EN/id/ZH) on both `identityOpeningLine` and `ambientIdentityLine`.
   - Exact UTF-8 byte counts:
     - **Aria**: persona `1,947 B` (691 chars), ambient `149 B`, ordinary plain system `3,090 B`, planning local/ext `8,171 B` / `9,167 B`.
     - **Ember**: persona `2,098 B` (738 chars), ambient `144 B`, ordinary plain system `3,241 B`, planning local/ext `8,323 B` / `9,319 B`.
     - **Lyra**: persona `2,053 B` (721 chars), ambient `140 B`, ordinary plain system `3,196 B`, planning local/ext `8,277 B` / `9,273 B`.
2. **Strictly alternating `messages[]` roles (`ConversationHistoryStore.java`, `CloudPromptAssembler.java`)**:
   - `recordExchange` requires `maxEntries >= 2` and both `userEntry` and `assistantEntry` non-null/non-empty; `appendEntry` drops leading orphan `ROLE_ASSISTANT` entries after eviction; `recordAmbient` skips `isBlank()` entries (e.g. `"§a\u3000"`).
   - `CloudPromptAssembler` always emits `[system, (user, assistant)*, user]`. `ROLE_AMBIENT` entries (prefixed `"[刚才的见闻] "`) fold into the next surviving historical `user` message; consecutive same-role entries merge with `\n`; leading `assistant` and trailing unpaired `user` entries are dropped (preserving any carried ambient cues); remaining trailing ambient entries are placed in `userContext.recent_ambient_notes` (`JsonArray`, omitted when empty) so `messages[last].content` stays valid JSON. `trimOldestHistoryToByteCap` removes `messages[1]` plus any newly-leading `assistant`, then drops oldest `recent_ambient_notes`.
3. **Per-companion isolation on `/aria character` switch (`ConversationHistoryStore.java`, `JavaTurnRuntime.java`)**:
   - History, recent ambient notices, `sessionMoods`, and `pendingObservations` are keyed by `(SessionContext, normalizedCompanionId)` via `PlanningCompanionId.fromId(...).id()`, with `activeCompanionBySession` (default `aria`) backing `peekPendingObservation(session)`, `currentMood(session)`, `recordPendingObservation(session, obs)`, and `conversationHistory(session)`. `onSessionChanged` clears all four for other sessions. `AmbientReactionRateLimiter` stays shared across companions.
4. **Local-only ambient `targetId` & coordinates without double UI callbacks (`AmbientReactionRequest.java`, `PendingCompanionObservation.java`, `JavaTurnRuntime.java`, `CloudPromptAssembler.java`)**:
   - Added 5 optional local-only trailing fields (`targetId`, `targetPosX`, `targetPosY`, `targetPosZ`, `hasTargetPos`) to `AmbientReactionRequest`, kept the 11-arg constructor and `withRecentNotices` (preserving target fields), and added `AmbientReactionRequest.withTarget(String, double, double, double)` and `PendingCompanionObservation.withTargetId(String)`.
   - `buildAmbientUserContextObject` strictly omits `targetId`, `targetPos*`, and `hasTargetPos`. `JavaTurnRuntime` copies them once into `PendingCompanionObservation`, and `recordPendingObservation` skips `onAmbientObservation` when replacing an existing entry with the same non-empty `observationId`.
5. **Post-LLM `narration` safety (`PlanningOutputVerifier.java`, `JavaTurnRuntime.java`)**:
   - `PlanningOutputVerifier.verify` clamps `actionAppliedVerified = false`, clears `narration = null` and resets `mood = "calm"`, `gesture = "none"`, `moodExplicit = false` on `fallbackTriggered` and `dialogueLeaksRejectedSafetyContent`; otherwise redacts before/after stripping `§x` and non-whitespace ISO controls, rejects on `detectBubbleViolations` or rejected-route safety leaks, and truncates to `<= 36` chars.
   - `JavaTurnRuntime.enforceOrdinaryTurnPostGuards` clamps `actionAppliedVerified = false` on all read-only ordinary paths (plus `validateAndComplete` when `action` is null/`NONE`), and on external-doc turns checks `hasOrdinaryPromptInjectionCompliance` on both `dialogue` and `narration`, falling back and clearing `narration`/`mood`/`gesture`/`moodExplicit` if either triggers.

### P2 & P3 Fixes
6. **Strict `<= 2,048 B` ambient payload cap**: `buildAmbientReactionPayload` drops `recent_notices`, then shrinks/drops `fact_summary`, `target_display_name`, `time_of_day`, `relative_direction`, `dimension`, `event_category` (and `player_health_ratio` if needed) down to `0` (verified `<= 2,048 B` across CJK/`"`/`\`/emoji × 128-char ASCII/`"`/`\`/CJK `modelId`). `OpenAiCompatibleCloudProvider.generateAmbientReaction` now checks `CloudPromptAssembler.AMBIENT_MAX_REQUEST_BYTES`.
7. **Stale-session rejection**: When `sessionEpoch > 0`, `submitAmbientReaction` (returns `error`, 0 calls, no permit) and `recordPendingObservation` (no-op) reject sessions not equal to `lastChangedSession`. Staleness, shutdown, and active-companion match are re-checked before invoking `onMoodChanged` / `onAmbientObservation` outside `sessionStateLock`.
8. **Hardened `AmbientReactionRateLimiter`**: Replaced the per-session map with a single instance-level rolling window (process-wide across `onSessionChanged` and companions; `McRegistrationHooks` holds one `JavaTurnRuntime` per process; non-static so unit tests stay isolated). `clockMs.getAsLong()` is read inside `synchronized (lock)`. `submitAmbientReaction` atomically rejects `!inFlightAmbient.isEmpty()` (`skipped_rate_limited`) alongside permit acquisition under `sessionStateLock`. `setAmbientRateLimiter` and `setClockMs` are now package-private; unused `Permit.commit()`, `AmbientReactionRateLimiter.clearAll()`/`clearExcept()`, and `ConversationHistoryStore.clearAll()` were removed.
9. **Mid-flight mute suppression**: `ActiveAmbient` tracks `dispatchedToProvider` under `sessionStateLock`. `setSilentMode(true)` cancels in-flight ambient calls with `skipped_muted` (keeping permits once dispatched; releasing only pre-dispatch). Completion re-checks `silentMode` under lock, suppresses storage/callbacks, and keeps spent permits. `recordPendingObservation` suppresses UI callbacks while muted.
10. **Ambient JSON/fence rejection**: `CloudReplyParser.parseAmbientReactionResponse` rejects leading `{`, `[`, ```` ``` ```` (after stripping known robotic prefixes and also after stripping `*`/`{`/`}`, so `"*[REDACTED]*"` and `"{[REDACTED]}"` are rejected while `[系统提示] ...` and redaction-produced `[REDACTED]` remain valid) and raw `"key":` syntax (`"[^"]{1,64}"\s*:`), and uses `candidate` on the plain-text branch.
11. **Redaction order & 36-char cap**: `sanitizeNarration` and `sanitizeAmbientNotice` redact delimiter-split known `apiKey` spans, run `SecretRedactor.redact` before and after stripping `§x`/control chars/`*`/`{`/`}` (with no 512-char pre-redaction clip), and truncate last (`36` / `72`). `toCompanionReplyResponse` re-runs `sanitizeNarration` and sets `actionAppliedVerified = false`.
12. **Explicit `mood` tracking (`moodExplicit`)**: Added `public transient boolean moodExplicit;` on `AriaProtocolModels.CompanionReplyResponse` and `CompanionMood.tryFromId(String)`. `CloudReplyParser` keeps `response.mood = "calm"` by default for DTO compatibility and sets `moodExplicit = true` **only** when the model returns a string recognized by `CompanionMood.tryFromId(...)`. `JavaTurnRuntime` updates `sessionMoods` **only** when `!isTimeoutFallback && verifiedReply.moodExplicit` and `tryFromId` succeeds (custom/mock providers that want to change session mood must set `reply.moodExplicit = true`). `buildPlanningSystemPrompt` now mentions optional `narration/mood/gesture`.
13. **Preserve `pendingObservation` on fallback/non-`ok` turns**: `recordTurnOutcomeAfterSuccess` ignores non-`ok` statuses (`silent`/`cancelled`/`error`), skips consuming `pendingObservation` on all fallback replies, and skips recording history and applying mood on timeout fallbacks (`DEADLINE_APPROACHING_GUARD_NOTE` / `DEADLINE_FALLBACK_GUARD_NOTE`); `ActiveTurn.timeout` does not call `recordTurnOutcomeAfterSuccess`. Expired caller-supplied `request.pendingObservation()` is dropped without substituting a stored observation.
14. **`NativeTurnRuntimePort.setUiCallback`**: Added `default void setUiCallback(DialogueUiCallback callback) {}` (implemented with `@Override` in `JavaTurnRuntime`).
15. **Perception-field trimming under 65 KB**: After trimming history and `recent_ambient_notes` (and before `enforceOrdinaryToolContextByteCap` on ordinary tool turns), `CloudPromptAssembler` drops trailing `nearby_entities_in_view`, compacts/drops `pending_observation`, and shrinks/drops `pinned_target.summary_hint` on both ordinary and planning turns.
16. **Safety wording & tests**: Restored `实体/观察`, `或确认没有`, and `或泄露隐藏任务/奖励` in `SYSTEM_SAFETY_AND_ACCURACY_RULES`. Updated/expanded the 5 test classes under `protocol/`, `providers/`, and `runtime/` (+19 tests over `992c0017`, covering every Item 16 case) and refreshed the 12 golden `*.request.json` files (`0` `*.response.json` and `0` `qa/` edits in this round).
17. **P3 cleanup**: Scheduled `Math.min(10_000L, resolveTimeoutMs())` timeout on `ActiveAmbient`; cleared session state in `shutdown()`; guarded trailing lone high surrogates on truncation in `ConversationHistoryEntry`, `InstalledModMetadata`, `CloudTextSanitizer`, `JavaTurnRuntime`, and `PlanningOutputVerifier`; filtered blanks before slicing last 4 in `AmbientReactionRequest.boundNotices`; removed duplicate sanitizers in `AmbientReactionResult`, `AmbientReactionRequest`, `PendingCompanionObservation`, and `ConversationHistoryStore`.

### Files Changed in This Review-Fix Commit (35 files vs `992c0017`)
- `protocol/` (8): `AmbientReactionRequest.java`, `AmbientReactionResult.java`, `AriaProtocolModels.java`, `CompanionMood.java`, `ConversationHistoryEntry.java`, `InstalledModMetadata.java`, `NativeTurnRuntimePort.java`, `PendingCompanionObservation.java`
- `providers/` (5): `CloudPromptAssembler.java`, `CloudReplyParser.java`, `CloudTextSanitizer.java`, `CompanionPersonaPrompt.java`, `OpenAiCompatibleCloudProvider.java`
- `runtime/` (4): `AmbientReactionRateLimiter.java`, `ConversationHistoryStore.java`, `JavaTurnRuntime.java`, `PlanningOutputVerifier.java`
- `test/java/` (5): `protocol/Wave3DialogueContractsTest.java`, `providers/CompanionPersonaPromptTest.java`, `providers/LivingDialoguePromptAndParserTest.java`, `runtime/MultiTurnAndAmbientRuntimeTest.java`, `runtime/PlanningOutputVerifierTest.java`
- `test/resources/.../golden/` (12): all 12 `*.request.json` (only `messages[0].content` changed; 0 `*.response.json` changed)
- `reports/` (1): `reports/w3-dialogue-brain/HANDOFF.md`

*(From `992c0017` vs `origin/main`, the branch also retains the 7 new protocol records/enums, 2 new runtime classes, `OfflineTestModelProvider` override, 3 new test suites, 12 `.response.json` golden updates, and the 7 lead-approved `qa/` mock-harness compatibility edits.)*

---

## 2. Shared Contracts & Required Wiring Notes for Wave 3B (Tracks 3 & 4)

- **Threading & callback forwarding (MANDATORY)**:
  - `DialogueUiCallback.onAmbientObservation(PendingCompanionObservation)` and `DialogueUiCallback.onMoodChanged(CompanionMood, String)` invoked by `JavaTurnRuntime` **execute off the client thread** (on runtime worker / HTTP threads).
  - Wave 3B **must** override and forward both new default methods in **`McRegistrationHooks.wrapUiCallback`** and **`UxClientHooks.ClientThreadUiCallback`** (marshaling onto the Minecraft client thread), otherwise both silently hit the no-op interface defaults.
  - Wave 3B **must** forward `setSilentMode(boolean)` and `setUiCallback(DialogueUiCallback)` from `AriaBridgeService` onto `NativeTurnRuntimePort`, and forward/set `CompanionReplyResponse.actionAppliedVerified` when a local/verified action actually applies (all read-only cloud/planning/ordinary paths clamp it to `false`).
- **UI (Track 3)**:
  - Read optional `reply.narration` (nullable grey speakerless line, `<= 36` chars), `CompanionMood.fromId(reply.mood)` (check `reply.moodExplicit` if distinguishing an explicit `"calm"` from an omitted/defaulted mood), `CompanionGesture.fromId(reply.gesture)`, and `reply.actionAppliedVerified`.
  - Send pinned crosshair target at dialogue-open via `DialogueActionPort.sendMessage(text, detailRequested, pinnedTarget)`.
- **Ambient Observer & Bridge (Track 4)**:
  - Submit generic real-world events via `NativeTurnRuntimePort.submitAmbientReaction(request.withTarget(targetId, x, y, z))` so `targetId` and coordinates are populated once into `PendingCompanionObservation` (never sent on ambient wire JSON) with a single `onAmbientObservation` callback. Calling `recordPendingObservation` with the same non-empty `observationId` updates the stored record without re-firing the callback.
  - Populate `NativeTurnRequest.withPinnedTarget(...)` and `withNearbyEntitiesInView(...)` (up to 5 valid `PerceivedObjectSnapshot`s) inside `AriaBridgeService`.
  - Note: `AmbientReactionRateLimiter` is shared across sessions and companions (`100s` cooldown, `18/hr` default, `24/hr` hard cap) and is not reset on `onSessionChanged`. `setAmbientRateLimiter` and `setClockMs` are package-private (test-only).

---

## 3. Verification Commands & Actual Results

Executed in `/home/wangziyi_google_com/W3A-Track1/repo` with `JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21` and `ARIA_LLM_API_KEY`, `ARIA_UPDATE_GOLDENS`, `ARIA_EXTERNAL_LIVE_SMOKE` unset:

1. **Full JUnit + Toolchain + Build**:
   ```bash
   cd mod && env -u ARIA_LLM_API_KEY -u ARIA_UPDATE_GOLDENS -u ARIA_EXTERNAL_LIVE_SMOKE ./gradlew verifyJavaToolchain test build --no-daemon
   ```
   - **PASS** (`BUILD SUCCESSFUL in 1m 3s`): **`82` suites, `782` tests (`780` passed, `2` skipped, `0` failures, `0` errors)** (up from `763` on `992c0017` and `746` on `origin/main`).
   - Skipped (existing opt-in live tests only): `ExternalKnowledgeLiveSmokeTest#liveAcceptanceSuite4aThrough4f(Path)`, `DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn()`.
2. **Headless NeoForge GameTests**:
   ```bash
   cd mod && env -u ARIA_LLM_API_KEY -u ARIA_UPDATE_GOLDENS -u ARIA_EXTERNAL_LIVE_SMOKE ./gradlew runGameTestServer --no-daemon
   ```
   - **PASS** (`BUILD SUCCESSFUL in 33s`): **`39/39` required tests passed in `14.22 s`** (22-mod pack; `HBENCH_MAIN_05`: `passiveHits=0, positiveControlHits=1, bodyBytes=10514`). Auto-rewritten `reports/a-planning/run/` and `reports/gametest/` were restored with `git checkout --`.
3. **Production JAR & Golden Audit (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`)**:
   - **PASS**: `1,952,429` bytes, SHA-256 `400d8bcbda5614c0bf281935cccceee19b631906ff0b43bd37f6b0e4da084fa7`, `568` entries, `536/536` Java 21 classes (`major=65`), `0` non-`com/aria/` classes, `0` test/gametest/golden/script/secret files, `509/509` common classes with `0` `net/minecraft/client/` references.
   - **PASS**: 12 golden `*.request.json` files changed vs `992c0017`, strictly in `messages[0].content`; `0` `*.response.json` changed.

---

## 4. Unverified Boundaries & Minor Residual Notes

- **Live cloud LLM & desktop GUI**: Not executed (`ARIA_LLM_API_KEY` unset; loopback HTTP mocks and headless GameTest server only). Live OpenAI/DeepSeek v2 Layer-1B voice quality, prompt-token impact of the slightly larger ordinary system prompt (`3,090–3,241 B` vs `2,703 B` on `main`), and interactive client UI remain for owner playtesting after Wave 3B wiring.
- **Unlisted delimiter-split `sk-` tokens**: Known `apiKey` values (including `sk-w3-*...`) and `sk-*`/`sk-{}`/`sk-§a`/`sk-\u0007` are fully redacted. Because `SecretRedactor.redact` runs both before and after stripping delimiters, an *unlisted* `sk-` token split after `>= 3` chars (e.g. `sk-abc*secret123` when `apiKey` is null/different) has its prefix consumed as `[REDACTED]`, leaving `secret123`.
- **Non-truncated lone surrogates**: `PlanningOutputVerifier.truncate` strips trailing lone high surrogates only when truncating (`text.length() > maxLen`).
