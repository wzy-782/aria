# Wave 3A Track 1 (Team A + Team C) — Living Dialogue Brain & Shared Wave 3 Contracts (`HANDOFF.md`)

- **Branch**: `a-c/living-dialogue-brain`
- **Baseline (`origin/main`)**: `efb9333fa5a2c6736ea4c4ee786d8d6b9224cfb9`
- **Isolated Worktree**: `/home/wangziyi_google_com/W3A-Track1/repo` (`/home/wangziyi_google_com/aria`, root `STATUS.md`, `README.md`, `TESTING.md`, `mod/build.gradle`, `client/`, `game/`, `bridge/`, and `resources/assets/` untouched)
- **Toolchain**: Eclipse Adoptium OpenJDK `21.0.13.1+2-LTS`, Gradle `8.14.2`, Minecraft `1.21.1` / NeoForge `21.1.268` (`env -u ARIA_LLM_API_KEY -u ARIA_UPDATE_GOLDENS -u ARIA_EXTERNAL_LIVE_SMOKE`, zero paid/external API calls)

---

## 1. Swarm Organization & Summary of Changes

| Role | Scope | Status |
|---|---|---|
| **Coordinator** | Isolated worktree, baseline reproduction, frozen additive `protocol/` contracts, adversarial diff & JAR audit, `HANDOFF.md`, final verification & push | Done |
| **`runtime-brain`** | `ConversationHistoryStore`, `AmbientReactionRateLimiter`, `JavaTurnRuntime` multi-turn history & ambient reaction orchestration | Done & retired |
| **`narrative-prompts`** | `CompanionPersonaPrompt` canon lore/anti-Google voice, `CloudPromptAssembler` multi-turn `messages[]` & ambient payload, `CloudReplyParser` (`narration`/`mood`/`gesture`/ambient), `OpenAiCompatibleCloudProvider.generateAmbientReaction`, `OfflineTestModelProvider` | Done & retired |
| **`qa-brain`** | New `protocol`/`providers`/`runtime` test suites (+17 tests), golden snapshot refresh, surgical `qa/` mock-harness compatibility fixes, full JUnit + GameTest run | Done & retired |

### Changed & Added Files
- **New `protocol/` types (7)**:
  - `mod/src/main/java/com/aria/companion/protocol/CompanionMood.java`
  - `mod/src/main/java/com/aria/companion/protocol/CompanionGesture.java`
  - `mod/src/main/java/com/aria/companion/protocol/ConversationHistoryEntry.java`
  - `mod/src/main/java/com/aria/companion/protocol/PendingCompanionObservation.java`
  - `mod/src/main/java/com/aria/companion/protocol/PinnedCrosshairTarget.java`
  - `mod/src/main/java/com/aria/companion/protocol/AmbientReactionRequest.java`
  - `mod/src/main/java/com/aria/companion/protocol/AmbientReactionResult.java`
- **Backward-compatible `protocol/` updates (6)**:
  - `AriaProtocolModels.java` (`CompanionReplyResponse`: nullable `narration`, `mood`, `gesture`, `transient boolean actionAppliedVerified`)
  - `NativeTurnRequest.java` (`conversationHistory` max 16, `currentMood`, `pendingObservation`, `pinnedTarget`, `nearbyEntitiesInView` max 5, all existing constructors preserved)
  - `NativeModelProvider.java` (default `generateAmbientReaction`)
  - `NativeTurnRuntimePort.java` (default `submitAmbientReaction`, `recordPendingObservation`, `peekPendingObservation`, `currentMood`, `setSilentMode`, `isSilentMode`)
  - `DialogueActionPort.java` (default `sendMessage(text, detail, pinnedTarget)`, `getCurrentMood`, `getPendingObservation`, `isCompanionBusyInCombat`)
  - `DialogueUiCallback.java` (default `onAmbientObservation`, `onMoodChanged`)
- **`providers/` updates (5)**:
  - `CompanionPersonaPrompt.java`: rich grounded canon profiles for Aria (`1,527 B`), Ember (`1,582 B`), Lyra (`1,593 B`) + explicit anti-Google / in-world conversational mechanics guidance + `ambientIdentityLine(...)`; zero cross-character, Layer-3, or v1 banned-term leakage.
  - `CloudPromptAssembler.java`: condensed safety/accuracy rules (ordinary system prompt shrank `2,703 B -> 2,623 B` for Aria; `<= 2,689 B` across all 3 companions), removed per-turn `untrusted_data_notice` from user JSON while keeping untrusted-data framing in `messages[0]`, added real alternating `messages[]` history (`ROLE_AMBIENT -> assistant "[刚才的见闻] ..."`), oldest-history-first 65 KB cap trimming, `current_mood` / `pinned_target` (no coords) / `nearby_entities_in_view` (<= 5) / `pending_observation` (no coords), and `buildAmbientReactionPayload` (`max_tokens <= 96`, strict `<= 2,048 B` cap).
  - `CloudReplyParser.java`: parses/sanitizes/bounds `narration` (<= 36 chars, `null` when absent), `mood` (default `calm`), `gesture` (default `none`), plus `parseAmbientReactionResponse` (<= 72 chars, robotic-prefix stripping, plain-text fallback, secret redaction).
  - `OpenAiCompatibleCloudProvider.java`: implements `generateAmbientReaction` (`max_tokens <= 96`, `retryCount = 0`, timeout `<= 10_000 ms`, `Redirect.NEVER`, 0-network `skipped_unconfigured` when unconfigured/missing key).
  - `OfflineTestModelProvider.java`: overrides `generateAmbientReaction` returning `skipped_offline` (0 network I/O).
- **`runtime/` updates (3)**:
  - `ConversationHistoryStore.java` (new): thread-safe session-scoped ring buffer (16 entries / 8 exchanges + 4 recent ambient notices), wiped on session change.
  - `AmbientReactionRateLimiter.java` (new): thread-safe per-session limiter (`100s` cooldown, `18/hr` rolling cap, hard cap `<= 24/hr`, injectable clock, rollback `Permit.release()` when downstream returns non-network `skipped_*`).
  - `JavaTurnRuntime.java`: multi-turn history/mood/unexpired-observation attachment for both ordinary & planning turns, exchange & mood recording, `observationId`-matched consumption on reply, full session isolation on `onSessionChanged`, and wallet-safe async `submitAmbientReaction` (0-call short-circuits for mute, offline, unconfigured, active player turn in flight, cooldown, and hourly cap).
- **Tests & Goldens**:
  - New: `protocol/Wave3DialogueContractsTest.java` (9 tests), `providers/LivingDialoguePromptAndParserTest.java` (4 tests), `runtime/MultiTurnAndAmbientRuntimeTest.java` (4 tests).
  - Refreshed golden snapshots: `mod/src/test/resources/com/aria/companion/providers/golden/*.{request,response}.json` (24 files; all 12 request system prompts shrank, all 12 responses gained only `narration: null`, `mood: "calm"`, `gesture: "none"`).
  - Surgical mock-harness compatibility updates (7 existing `qa/` test files): updated mock HTTP handlers from `messages.get(1)` to `messages.get(messages.size() - 1)` for multi-turn compatibility (`AiDrivenPlanningAcceptanceTest`, `GenericPerceptionBlackBoxTest`, `J2CloudIntegrationBlackBoxTest`, `J3ModpackAndVisibilityBlackBoxTest`, `J3_1BlackBoxAndRegressionTest`, `J3_2_T1BlackBoxAndRegressionTest`, `MachineEvidenceBlackBoxTest`) and shifted the 2 `untrusted_data_notice` assertions to check `不可信数据` in `messages[0]` system prompt without weakening any safety assertion.

---

## 2. Shared Contract Summary for Wave 3B (Tracks 3 & 4)

- **UI (Track 3)**:
  - Read optional `reply.narration` (nullable grey speakerless line, `<= 36` chars), `CompanionMood.fromId(reply.mood)`, `CompanionGesture.fromId(reply.gesture)`, and `reply.actionAppliedVerified`.
  - Send pinned crosshair target at dialogue-open via `DialogueActionPort.sendMessage(text, detailRequested, pinnedTarget)`.
  - Consume `DialogueUiCallback.onAmbientObservation(PendingCompanionObservation)` and `DialogueUiCallback.onMoodChanged(CompanionMood, String)`.
- **Ambient Observer & Bridge (Track 4)**:
  - Submit generic real-world events via `NativeTurnRuntimePort.submitAmbientReaction(AmbientReactionRequest)` (runtime automatically enforces mute, offline/unconfigured, active-turn deferral, `100s` cooldown, `18/hr` cap, `recentNotices`, observation storage, `"ambient"` history injection, and UI callbacks).
  - When exact world target coordinates are available for companion head-look, call `recordPendingObservation(session, obs.withTargetPos(x, y, z))` and wire `JavaTurnRuntime.setUiCallback(...)` + `setSilentMode(...)` from `AriaBridgeService`.
  - Populate `NativeTurnRequest.withPinnedTarget(...)` and `withNearbyEntitiesInView(...)` (up to 5 valid `PerceivedObjectSnapshot`s) inside `AriaBridgeService`.

---

## 3. Verification Commands & Actual Results

All runs executed in `/home/wangziyi_google_com/W3A-Track1/repo` with `env -u ARIA_LLM_API_KEY -u ARIA_UPDATE_GOLDENS -u ARIA_EXTERNAL_LIVE_SMOKE` and JDK `21.0.13.1+2-LTS`:

1. **Baseline on `origin/main` (`efb9333f`)**:
   - `79` JUnit suites / `746` tests (`744` passed, `2` opt-in live tests skipped, `0` failures, `0` errors).
2. **Full JUnit + Toolchain + Build**:
   ```bash
   cd mod && env -u ARIA_LLM_API_KEY -u ARIA_UPDATE_GOLDENS -u ARIA_EXTERNAL_LIVE_SMOKE JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 ./gradlew verifyJavaToolchain test build --no-daemon
   ```
   - **PASS**: **`82` suites / `763` tests (`761` passed, `2` opt-in live tests skipped, `0` failures, `0` errors)**.
   - Skipped (existing opt-in live tests only): `ExternalKnowledgeLiveSmokeTest#liveAcceptanceSuite4aThrough4f(Path)` and `DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn()`.
3. **Headless NeoForge GameTests**:
   ```bash
   cd mod && env -u ARIA_LLM_API_KEY -u ARIA_UPDATE_GOLDENS -u ARIA_EXTERNAL_LIVE_SMOKE JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 ./gradlew runGameTestServer --no-daemon
   ```
   - **PASS**: **`39/39` required NeoForge GameTests passed** (22-mod pack; `reports/gametest/` and `reports/a-planning/run/` restored cleanly).
4. **Production JAR Audit (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`)**:
   - **PASS**: `1,942,334` bytes, SHA-256 `2d2b914e176ec92c06086f3519044b41592e34fed31941025cbb69fec03123d4`, `536/536` Java 21 classes (`major=65`), `0` non-`com/aria/` classes, `0` test/gametest/golden/secret entries, `509/509` common classes with `0` `net/minecraft/client/` references.

---

## 4. Honest Unverified Boundaries & Caveats for Wave 3B

- **Live cloud LLM voice & tone quality**: Not tested against real OpenAI/DeepSeek endpoints (`ARIA_LLM_API_KEY` unset throughout). Actual conversational naturalness, anti-encyclopedia phrasing, backstory recall, and ambient notice subtlety require owner playtesting with a real key.
- **Wave 3B bridge/client/game wiring**: Per strict Track 1 ownership, `bridge/`, `client/`, and `game/` were not modified. Wave 3B Track 3/4 must wire `AriaBridgeService` to pass `pinnedTarget`, `nearbyEntitiesInView`, `setSilentMode`, `setUiCallback`, and `submitAmbientReaction`, and render `reply.narration` / `mood` / `gesture` in the client UI & entity renderer.
- **QA test harness note**: Seven pre-existing `mod/src/test/java/com/aria/companion/qa/*` mock HTTP servers previously indexed `messages.get(1)` assuming single-turn requests and have been updated to `messages.get(messages.size() - 1)` for multi-turn compatibility. Track 2 does not own those files.
