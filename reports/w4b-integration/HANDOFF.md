# Wave 4B Track 1 (`4B-1`) Handoff

- **Branch:** `w4b/companion-integration-and-memory-cmds`
- **Base commit:** `335a4888842e6aba68d5d7aea721bcb0f678a671` (tree `a599deddd20b0dc9a9a84f9219e80c79de762c0c`)
- **Target:** Minecraft 1.21.1, NeoForge 21.1.268, Java 21 (Eclipse Temurin 21.0.13.1+2-LTS)

## Summary of Changes

1. **Silent-background `companion_equipment` awareness (zero system-prompt bytes)**
   - Added `TurnGameContextCapture.CompanionEquipmentEntry` (sanitized, clamped, capped at 6, filtering null/blank/`minecraft:air`) and trailing `companionEquipment` field while keeping 16-, 19-, 23-, and 25-arg constructors. Updated `withPerceptions`, `withLocationContext`, and `withWorldClockAndMode` to preserve it, and added `withCompanionEquipment`.
   - `SnapshotCapture.captureTurnContextOnServerThread` reads the active companion's 6 slots in O(1) from the loaded live entity (matching owner and active character), falling back to `AriaWorldData.getCompanionEquipment`. Display names pass through `SharedMemoryPrivacyFilter.redactAndScrubDisplayName` (which rejects non-standard/obfuscating `§`-hidden secrets, then runs `normalizeForInspection` -> `SecretRedactor.redact` -> `scrubCoordinatesAndSeeds` -> `SecretRedactor.redact` so split and UUID-shaped keys cannot leak their tail) and inline sanitization, falling back to `itemId` when empty.
   - `CloudPromptAssembler` emits `companion_equipment` on root `userContext` only when non-empty (also calling `redactAndScrubDisplayName` with `itemId` fallback, `untrusted: true`, optional `count` when `> 1`, optional `durability_remaining`/`max_damage` when `maxDamage > 0`) and trims trailing entries (removing the key when empty) in `trimPerceptionFieldsToByteCap`. `messages[0]` and all golden files are untouched (`lyra` ordinary + pending observation rule stays `10,942 B` of `11,000 B`).

2. **`/aria memory` and `/aria equipment` commands**
   - Added `clearScope(SessionContext, String)` (default `false`) on `SharedMemoryPort` and `PlanningMemoryPort`.
   - `FileSharedMemoryStore.clearScope` fails closed on invalid scope, deletes/clears durable state, clears `activeDepartureCache` and matching `pendingProposals`, bumps `scopeRevisions`, and records `clearedAtRevisions` so stale pre-clear `rollbackTurn` tokens cannot restore snapshots, `removedEntries`, `prevDeparture`, or pending proposals (while post-clear rollbacks, including pending-proposal-only tokens, still work).
   - `FilePlanningMemoryStore.clearScope` clears preferences, persisted goals, and matching `sessionProposals`, and preserves the shared `(saveId, playerUuid)` `homeOrNull` by rewriting `aria`'s file when present (deleting the file when `homeOrNull == null`). On disk, non-`aria` scopes are deleted directly without quarantining; `aria` is read directly without `loadDurableLocked` so non-regular paths and `IOException`s return `false` without quarantining or dropping shared `home`, while empty/oversized/corrupt JSON files are deleted without leaving `.corrupt-*` files.
   - Added `ScopedMemoryExporter` writing atomic, pretty-printed UTF-8 JSON (`schema_version: 1`, `aria-memory-<companionId>-<8hex(sha256(saveId))>-<yyyyMMdd-HHmmss-SSS>.json`, verified under `exportDir`, temp cleanup in `finally`). Every string value is passed through `SecretRedactor.redact` before JSON serialization, then validated with `JsonParser.parseString`. Home coordinates, ephemeral proposals, chat logs, and other scopes are omitted.
   - Wired `planningMemoryPort` and `memoryExportDir` (`<gameDir>/.aria_runtime/exports`) in `McRegistrationHooks.registerCommon` (null-safe on bare `GameEventCapture`). Registered player-only `/aria memory` (`status`, `export` printing only `.aria_runtime/exports/<filename>`, `reset` no-op prompt, `reset confirm` which cancels an active in-flight request when `bridgeService.getActiveSession()` matches `session` before clearing) and `/aria equipment` (delegating to `AriaCompanionEntity.openEquipmentMenuFor`).

3. **One-time first-join hint & lang parity**
   - `GameEventCapture.onPlayerLoggedIn` sends `message.aria.first_join_hint` when `summonOrRecall` finds a safe spot and `message.aria.first_join_no_safe_spot` otherwise (only while `companionUuid` is empty; subsequent logins stay silent).
   - Added 8 new keys to `zh_cn.json` and `en_us.json` (129 -> 137 keys) with exact key, order, and `%s` placeholder parity and no forbidden terms.

4. **Exact-match local silent-mode commands**
   - Added `ActionAllowlist.detectDirectSilentModeCommand` (trim, strip at most one trailing `。`/`！`/`!`, matching `"先别主动说话"` -> `true` and `"可以主动说话了"` -> `false`). `detectDirectLocalCommand` and `AllowedActionType` are unchanged.
   - Wired in `DialogueViewState.submitDraft` (before `pending`/offline checks; returns `LOCAL_CONTROL_UNAVAILABLE` with draft preserved when `port == null`; reuses `toggleSilentMode` wording) and `AriaBridgeService.sendMessageInternal` (when `!bypassDirectLocal`, handled **before** `cancelTurnInternal` and `turnDispatchSeq.incrementAndGet()` so an in-flight turn is not cancelled; local `CompanionReplyResponse` with `status="ok"`, `mode="local_command"`, `action.type="NONE"`, zero LLM/turn/cancel HTTP calls).

5. **Authorized pending `FOLLOW`/`STAY` overhead bubble**
   - Added lead-approved additive `PresentationTextGuard.hasUnsupportedActionAssertion(String, AllowedActionType)` (1-arg delegates with `NONE`; all existing regexes, `detectViolations`, `findDialogueTruthViolation`, and 1-arg behavior are unchanged). Only `ZH_COMPANION_CONTROL_PATTERN` and `EN_ACTION_ASSERTION_PATTERN` receive `authorizedPendingAction`; third-person clause prefixes (`他|她|它|旅伴`, `he|she|it|they`) fail closed, and exempted matches are capped at `MAX_CARRY_DEPTH` (`4`) per call (failing closed on the 5th match to avoid `O(N^2)` scanning).
   - Added package-private 4-arg `PlanningOutputVerifier.sanitizeAndVerifyBubble` (3-arg delegates with `NONE`), rejecting when either `hasUnsupportedActionAssertion(text, authorizedPendingAction)` is `true` or `findDialogueTruthViolation(text, activeCompanion, null, authorizedPendingAction) != null`. `narration` and `ambientNotice` remain blocked.
   - `JavaTurnRuntime` passes `authorizedPendingAction` only when `!promptInjectionFallback && !dialogueGuardFallback`, and appends non-blank `companionEquipment` display names to a copy of `allowedObjectNames` (capped at 64) so companion-worn items like `"Ember Sword"` are not flagged as crossover.
   - `AriaBridgeService` clears movement-claiming `reply.overheadBubble` (via `hasUnsupportedActionAssertion`) in `finishUnappliedReplyAction` and when `!"ok".equalsIgnoreCase(reply.status)` for `FOLLOW`/`STAY`, while preserving benign bubbles and `APPLIED` bubbles.

6. **Wave 3C / 4A polish & `4B-2` helper**
   - `AriaBridgeService` now uses `NOTE_ACTION_SCHEDULE_FAILED` (`"（提示：服务端调度失败，本次动作指令未执行。）"`) when `runOnServerThread` throws.
   - Removed the redundant `Language.getInstance()` lookup and unused `Language` import in `SnapshotCapture.resolveLocalizedBiomeDisplayName`.
   - Extracted `GameEventCapture.switchCompanionCharacter(ServerPlayer, PlanningCompanionId)` (used by `executeCharacterSet`) and added `McRegistrationHooks.switchCompanionCharacter`.
   - Added `DialogueUiCallback.onCompanionModeChanged(AllowedActionType)`, forwarded in `McRegistrationHooks`, `AriaBridgeService`, and `UxClientHooks.ClientThreadUiCallback`, emitted from `AriaBridgeService.enqueueCompanionControlEvent` for `FOLLOW`/`STAY` on the active session (re-checking `activeSession` inside the `notifyUi` lambda), and applied to `DialogueViewState.lastVerifiedModeAction` without adding a chat entry.
   - Switched `FileSharedMemoryStore.wasJointlyObservedBeforeDeparture` to fail-closed `lastObservedAtMs() > 0L && lastObservedAtMs() < departedAtMs` (matching `ExplorationObservation`'s `lastObservedAtMs >= firstObservedAtMs` invariant), and snapshotted companion-witnessed `ITEM_OBSERVED` IDs (after carried items, capped at `MAX_KNOWN_ITEM_IDS`) in both `GameEventCapture.recordDepartureIfAbsentForPlayer` and `FileSharedMemoryStore.commitTurn`.
   - Applied the `SharedMemoryPrivacyFilter` (pre-truncation second scrub keeping collapsed output, optional axis-coord separator, `\u00A0`/`\u2007`/`\u202F` as spaces, `\u034F`/`\u180E` stripped) and `SharedMemoryExtractor` (`TRAILING_QUESTION_EN` `\b[^.?!]*+` after alternation so `"sound goods"` is not truncated) fixes.

## Lead-Approved Narrow Scope Additions & Existing-Test Edits

- `PresentationTextGuard.java`: additive `hasUnsupportedActionAssertion(String, AllowedActionType)` overload only (plus two private third-person prefix patterns and the `MAX_CARRY_DEPTH` exemption cap); no existing regex, `detectViolations`, `findDialogueTruthViolation`, or 1-arg behavior was altered.

- `Wave3CBridgeAndActionVerificationTest.java`: updated the throwing `runOnServerThread` expectation (step 6, lines 614 and 627–628) to assert `"服务端调度失败"` and reject `"同伴当前不在场"` (leaving line 608 and all other assertions untouched), and added `nativeFollowAppliedEndToEndAndScheduleFailureNote`.
- `Wave4SharedMemoryStoreTest.java`: changed `preDepartObs`'s `lastObservedAtMs` (lines 337–341) from `reunionMs` to `departMs - 1_000L` to match the fail-closed `lastObservedAtMs < departedAtMs` check (Option (b)); merged-row and departure-snapshot regressions live in `Wave4BMemoryAndFilterTest`.

## Verification (Offline / Headless Only)

All commands ran offline on JDK 21 with live-eval and API-key environment variables unset:

- `./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --rerun-tasks --max-workers=4`
  - `BUILD SUCCESSFUL` (14 actionable tasks executed).
  - JUnit XML: **121 suites, 1,226 tests, 0 failures, 0 errors, 3 skipped** (1,223 passed). Skipped: `ExternalKnowledgeLiveSmokeTest` (1), `DPlanningLiveModelEvalExportTest` (1), `W3ContinuityAcceptanceTest` (1, non-strict run).
  - System-prompt UTF-8 byte counts (ordinary / + pending observation rule): `aria` 10,224 / 10,776; `ember` 10,352 / 10,904; `lyra` 10,390 / 10,942.
  - Note: during `downloadAssets`, NeoFormRuntime logged fetching asset index 17 metadata from Mojang's cache URL; no LLM or paid API was called.
- Cold-world `./gradlew runGameTestServer --offline --no-daemon --no-build-cache --max-workers=4` (after removing `run-gametest/world` and `run-gametest/config/aria-preferences.json`, 22 loaded mods including the 15-JAR fixture in `mod/.gametest_mods/`)
  - `BUILD SUCCESSFUL`: **83/83 required GameTests passed** (21.37 s), including `wave4b_int_01`, `wave4b_int_02` (including partial-failure `/aria memory reset confirm`), and `wave4b_int_03` in `Wave4BIntegrationGameTests`.
- `ARIA_W3_CONTINUITY_STRICT=true ./gradlew test --tests '*W3Continuity*' --offline --no-daemon --no-build-cache --max-workers=4`
  - `BUILD SUCCESSFUL`: `W3ContinuityAcceptanceTest` **8/8** (all **13/13** strict scenarios `w3c-01`..`w3c-13` PASS, including `w3c-04`) and `W3ContinuityScorerTest` **28/28** (36/36 total, 0 skipped).
- **JAR audit** (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`, 2,516,524 bytes):
  - **660** `.class` files, all Java 21 major version 65, all under `com/aria/companion/`.
  - **8** non-class resources: `META-INF/MANIFEST.MF`, `META-INF/neoforge.mods.toml`, `assets/aria/lang/en_us.json`, `assets/aria/lang/zh_cn.json`, `assets/aria/sounds.json`, `assets/aria/textures/entity/{aria_companion,ember_field,lyra_companion}.png`.
  - **0** unexpected/gametest entries, **0** common-side client leaks, and **0** user/host-specific paths (the only path-prefix literals in the JAR are 5 pre-existing privacy-guard/redaction constants in untouched classes).
- Restored auto-generated tracked files (`reports/a-planning/run/manifest.json` and `reports/gametest/*`) prior to commit.

**Scope boundary:** All checks above are offline unit tests (with stubs/loopback HTTP) and headless NeoForge GameTests. They do **not** prove live graphical client rendering/input, live multiplayer/dedicated-server UX, or live cloud LLM behavior.

## Design Choices, Edge Cases & Caveats

- **Transient chat history on `/aria memory reset confirm`:** `ConversationHistoryStore` is outside this track's allowed files and only exposes `clearExcept(SessionContext)` (no per-companion clear). It is intentionally not cleared by `/aria memory reset confirm`; in-session transient chat history is not persisted and stays separate.
- **Departure snapshot when `GameEventCapture` did not fire:** `JavaTurnRuntime` passes `effectiveRequest.knowledgeEvidence().explorationObservations()` into `FileSharedMemoryStore.commitTurn`. If a departure is recorded solely via `commitTurn` (without `GameEventCapture.recordDepartureIfAbsentForPlayer`) and that slice is bounded or empty, an uncarried item previously witnessed by the same companion and later re-observed at reunion (`lastObservedAtMs >= departedAtMs`) can be conservatively flagged `UNSEEN_ITEM`.
- **Narrow post-claim reset window:** `/aria memory reset confirm` calls `bridgeService.cancelActiveRequest()` before clearing both stores when the active session matches. If a finishing turn has already passed `claimTerminalForSuccess` and is entering `commitPlanningMutationAfterSuccess`, that already-claimed commit can still race with `clearScope`.
- **Direct `CompanionEquipmentEntry` construction:** `protocol/` has zero imports from `memory/` or `providers/`, and `CompanionEquipmentEntry` runs `InstalledModMetadata.sanitizeInline` (which strips `§.` pairs, including `§s`/`§k`), matching `SharedMemoryEntry`. `SnapshotCapture` (the sole production caller) calls `SharedMemoryPrivacyFilter.redactAndScrubDisplayName` beforehand; any future direct caller constructing `CompanionEquipmentEntry` from raw text should do the same.
- **Third-person bubble prefix check:** The new `hasUnsupportedActionAssertion(String, AllowedActionType)` overload fails closed whenever a movement match's `clausePrefix` contains `他|她|它|旅伴` (ZH) or `he|she|it|they` (EN), so a bubble like `"其他...我留在这儿等你"` is conservatively dropped rather than risked.
