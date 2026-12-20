# Wave 4A — Track 1: Durable Shared Memory, Attribution Provenance & Turn Rollback Handoff

## 1. Branch & Baseline
- **Branch**: `w4/durable-memory-and-continuity`
- **Base (`origin/main`)**: `ecddfda48addd01aa2eac79b323c0c19e6e1a1be` (tree `d6141c5f9ebc95a8ae2dad1d75575f293f7e8fc1`)
- **Platform**: Minecraft `1.21.1`, NeoForge `21.1.268`, Java `21.0.13.1+2-LTS`
- **GameTest Fixture**: 15 fixture JARs (22 loaded mods; `mod/.gametest_mods` unstaged/untracked)

## 2. Summary of Production Changes
1. **Durable, Scoped Shared Memory (`memory/`, `protocol/`)**:
   - Added `MemoryAttribution`, `SharedMemoryEntry`, `MemoryUpdateProposal`, and `SharedMemoryPort` (with zero-I/O `SharedMemoryPort.NONE`).
   - Added pure-Java 21 `FileSharedMemoryStore` (plus `inMemory()` and `underPlanningMemoryDir(Path)` storing under `shared_memory/`), `SharedMemoryCodec` (`schema_version = 1`, `MAX_FILE_BYTES = 524,288`, strict raw `save_id`/`player_uuid`/`companion_id` matching without folding unknown IDs to `aria`, negative `witnessed_respawn_count` rejected), `SharedMemoryPrivacyFilter`, and `SharedMemoryExtractor`.
   - Enforces deterministic SHA-256 filenames per `(saveId, playerUuid, companionId)`, fail-closed blank-scope checks, atomic temp-file + `force(true)` + move writes, `.corrupt-<ts>` quarantine, bounded storage (`<= 128` entries, `<= 240` summary chars, `<= 120` cue chars, `<= 128` pre-departure item IDs), zero disk writes (and no directory creation) when empty/idle/PII-filtered, and file deletion when all durable state is withdrawn, completed, or rolled back.
   - `SharedMemoryPrivacyFilter` inspects full text before truncation and rejects secrets/API keys (via `SecretRedactor` + extra key-prefix patterns), prompt injection, raw JSON, `<think>` tags, filesystem paths, and bilingual real-life/PII details (real-life framing, email, phone/last-digits, ID/finance, medical, address/school/workplace, 8+ digit runs after coordinate scrubbing). Exact coordinate triples, world seeds, and UUIDs are scrubbed before storage.
   - Wired in `McRegistrationHooks`: `createBridgeService` auto-wires `FileSharedMemoryStore` in native Java mode only when `planningProvider.memoryPort()` is a disk-backed `FilePlanningMemoryStore`; `getOrCreateBridgeService()` and `registerCommon()` share the singleton `getOrCreateSharedMemoryStore()`. Bare `new AriaBridgeService(...)` remains `SharedMemoryPort.NONE`.

2. **Agreed Conversational Plans & Bounded Recall**:
   - `CloudReplyParser` parses optional bounded `memory_updates` (`<= 4`; `add_plan`, `withdraw_plan`, `complete_plan`, `add_reported`), rejects entries attempting to forge `WITNESSED_JOINTLY` (recording non-action guard note `memory_update_forged_attribution_ignored`), redacts/screens summary and cue (rejecting the whole entry on PII in cue), and omits `CompanionReplyResponse.memoryUpdates` (transient) on planning, external-doc/external-retrieval, rejected-action, injection, and tool-request turns.
   - `SharedMemoryExtractor` handles general bilingual (ZH/EN, zero scenario tokens) two-turn proposal + confirmation (ephemeral in-memory pending proposal with 2-turn TTL across both ordinary and planning turns), explicit single-turn commitments, hedged/idle-wish zero-write, withdrawal (guarding `算了` against compounds such as `计算了` and negated `取消`/`cancel`), replacement correction, and explicit outing/plan completion (without removing plans on prerequisite completion).
   - Recalls up to `6` entries (`<= 2,048` UTF-8 bytes) via English token/light-stem and CJK bigram overlap plus completion/open-next and respawn cues; serialized as root `userContext.recalled_memories` only when non-empty (no internal `id`, coordinates scrubbed).

3. **Attribution Provenance, Departure/Reunion, Exploration & Witnessed Respawn**:
   - Hard invariant: `SharedMemoryEntry` clamps `WITNESSED_JOINTLY` to `PLAYER_REPORTED` for every kind except `WITNESSED_RESPAWN`, and `MemoryUpdateProposal` has no attribution field.
   - Departure/reunion tracking snapshots carried/held item IDs when entering `STAY` (or on `GameEventCapture` `executeStay`, `applyCompanionActionOnServerThread(..., STAY)`, `true -> false` `TOO_FAR`/`WRONG_DIMENSION` tick transition, and cross-dimension `WRONG_DIMENSION`), persisted across restart. On reunion, unfamiliar held items (excluding only `ITEM_OBSERVED` witnessed jointly by the same companion strictly before `departedAtMs`) surface as `UNSEEN` and clear `activeDeparture` on `FOLLOW` commit.
   - Unseen player-reported incidents surface as `PLAYER_REPORTED` on the current turn and persist on commit; suppressed on `FOLLOW` turns with a recent jointly witnessed encounter (unless explicit solo-return framing) or witness-confirmation questions.
   - `ExplorationObservation` adds trailing `attribution` (default `NONE`) and normalized sorted `witnessedCompanionId` (default `""`), preserving the 12-arg constructor, plus `withAttribution`, `wasWitnessedBy`, `forCompanion`, and `mergeWitnessedCompanionIds`. Persisted/loaded backward-compatibly in `AriaExplorationSavedData` (plus `importAllScopes`/`exportAllScopes`), tagged via `CompanionPresencePolicy` in `ExplorationObservationRecorder` (keeping `aria:aria_companion` exclusion intact), merged without downgrade or cross-companion leak in `SaveScopedExplorationService`, projected in `JavaTurnRuntime` and `KnowledgeEvidenceSerializer` (emitting `attribution` when non-`NONE`, keeping `COMPLETED_UNKNOWN`), and attached by `DefaultTurnEvidenceProvider` on general bilingual seen-place/ruin/battle/encounter cues (no bare `"site"`).
   - `GameEventCapture` tracks pending witnessed deaths in `onLivingDeath` (`!event.isCanceled()`, `CompanionPresencePolicy.evaluate`) and increments durable `witnessed_respawn_count` + replaces a single compact `WITNESSED_JOINTLY` `WITNESSED_RESPAWN` entry in `onPlayerRespawn` (`!event.isEndConquered()`), with zero passive LLM calls. Exposed as root `userContext.witnessed_respawn_count` only when `> 0`.

4. **Monotonic World Clock, `companionMode` & Prompt Guidance**:
   - `TurnGameContextCapture` adds trailing `gameTimeTicks` (default `-1L`), `companionMode` (default `""`), `worldDay()`, and `withWorldClockAndMode(...)`, preserving 16/19/23-arg constructors and `withPerceptions`/`withLocationContext`.
   - `SnapshotCapture` populates `gameTimeTicks` from `level.getGameTime()` (not `getDayTime()`) and `companionMode` from `AriaWorldData.getCompanionMode`. `CloudPromptAssembler` emits root `userContext.game_time` only when `gameTimeTicks >= 0` (omitting `world_day` to avoid rounding mismatch).
   - `CloudPromptAssembler` appends concise rule 7 covering `recalled_memories`, attribution boundaries, `witnessed_respawn_count`, and optional `memory_updates` (ordinary turns only), and trims trailing `recalled_memories` in `trimPerceptionFieldsToByteCap` if over `MAX_REQUEST_BYTES`.
   - Ordinary system prompt UTF-8 sizes (cap `11,000 B` unchanged): `aria = 10,224 B`, `ember = 10,352 B`, `lyra = 10,390 B`.
   - Regenerated 12 `golden/*.request.json` files via `ARIA_UPDATE_GOLDENS=true`; verified programmatically that only `messages[0].content` changed and `0` `*.response.json` files changed.

5. **Turn Rollback, Wave 3C Fixes & Cross-Track Guard**:
   - Added `NativeTurnRuntimePort.rollbackTurn(SessionContext, String)` (default no-op), `ConversationHistoryStore` revisioned `recordExchangeWithUndo`/`rollbackExchange`, and a bounded (16-entry) undo buffer in `JavaTurnRuntime` reverting history, mood (guarded by per-scope mood revision), unexpired `pendingObservation` consumption, and durable shared-memory writes (including late stale-session drops after `onSessionChanged` without resurrecting cleared in-memory state or pending proposals). Invoked by `AriaBridgeService` on all completed native reply drop paths (mid-turn separation, companion switch, dimension mismatch, stale session, timeout/cancel, and `turnDispatchSeq` supersession) before UI completion/error notifications.
   - Fixed `AriaBridgeService.handleNativeLifecycleTimeout` race by moving `activeTurn.compareAndSet(turn, null)` ahead of `turn.timedOut.compareAndSet(false, true)`, adding `activeTurn.get() != turn` at the post-capture check, and removing the 6 unreachable post-claim `turn.timedOut.get()` checks.
   - Wrapped `JavaTurnRuntime`'s `providerFuture.whenComplete` body in `try/catch (Throwable t)` delegating to `handleProviderFailure` (guarded against re-throwing).
   - Added `SnapshotCapture.isAriaOwnedMenu` in `captureOpenContainerOnServerThread` (right after vanilla menu exclusions) to skip menus whose registered `MenuType` key namespace equals `ProtocolConstants.MOD_ID`, catching `UnsupportedOperationException` and returning `null` (no reference to `CompanionEquipmentMenu`).

## 3. Test & Harness Changes
- **Updated (only allowed QA file)**: `mod/src/test/java/com/aria/companion/qa/W3ContinuityProductionHarness.java` — (1) monotonic `gameTimeTicks` advancing by `deltaDays * 24_000L` only when `!spec.clockCommandOnly()` + `companionMode` via `withWorldClockAndMode`; (2) `WITNESSED_JOINTLY` + `companion.id()` on `FOLLOW` `jointObservationIds`; (3) real `AriaExplorationSavedData` `save`/`load` + `NbtIo.write`/`NbtIo.read` to `rootDir.resolve("exploration.nbt")` (outside `memoryDir`) across `restartRuntime()`, setting `worldObservationReloadSupported` true only when NBT reload ran cleanly. All scorers, models, catalogs, acceptance tests, and `cases/`/`oracle/` JSONs remain untouched.
- **Added unit tests (25 tests across 7 files)**:
  - `memory/Wave4SharedMemoryStoreTest.java` (8)
  - `bridge/Wave4BridgeRollbackAndTimeoutRaceTest.java` (5)
  - `providers/Wave4MemoryPromptAndParserTest.java` (4)
  - `runtime/Wave4TurnRollbackAndGuardTest.java` (3)
  - `inventory/Wave4ExplorationAttributionTest.java` (2)
  - `game/Wave4SnapshotAndSavedDataTest.java` (2)
  - `tools/Wave4ExplorationEvidenceCuesTest.java` (1)
- **Added GameTests (4 tests)**: `gametest/Wave4MemoryAndContinuityGameTests.java` (`wave4_01`–`wave4_04`).

## 4. Verification Results (Post-Final Edit)
- **Toolchain & Full JUnit + Build** (`./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --rerun-tasks --max-workers=4`, exit `0`):
  - `112` suites, `1,175` total: **`1,172` passed**, `3` skipped (opt-in `ExternalKnowledgeLiveSmokeTest`, `DPlanningLiveModelEvalExportTest`, `W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn`), `0` failures, `0` errors.
  - Note: during `--rerun-tasks`, NeoFormRuntime's `:downloadAssets` step logged fetching asset index `17.json` into the standard Gradle cache despite `--offline`.
- **Cold-World NeoForge GameTest** (`rm -rf run-gametest/world run-gametest/config/aria-preferences.json` + `./gradlew runGameTestServer --offline --no-daemon --no-build-cache --max-workers=4`, exit `0`, 22 loaded mods):
  - **`73/73` required GameTests passed in `19.90 s`** (including `wave4_01`–`wave4_04`).
  - `[HBENCH_MAIN_05] OK: passiveHits=0, positiveControlHits=1, bodyBytes=18039`
  - `[HBENCH_MAIN_02] OK: turnBlockP95=0.4049ms, tickMovingP95=0.018ms, breakP95=0.0052ms, containerOpenP95=0.1032ms`
- **Strict W3 Continuity Gate** (`ARIA_W3_CONTINUITY_STRICT=true ./gradlew test --tests '*W3Continuity*' --offline --no-daemon --no-build-cache --max-workers=4`, exit `0`):
  - `W3ContinuityAcceptanceTest`: `8` passed (`0` skipped), **`13/13` scenarios `PASS`** (`w3c-01` through `w3c-13`, up from `7 PASS / 6 NOT_IMPLEMENTED` baseline).
  - `W3ContinuityScorerTest`: `28` passed (`0` skipped).
- **JAR Audit** (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`):
  - `2,443,472` bytes, `677` entries, `644` classes, `7` non-class files, all classfiles major version `65` (Java 21).
  - `0` common-side `net/minecraft/client` or `com/mojang/blaze3d` references outside the 4 allowed client classes/packages; `0` test/qa/gametest/golden/nested-JAR/credential entries.
- **Auto-generated tracked files restored**: `reports/a-planning/run/manifest.json` and `reports/gametest/*`.

## 5. Evidence Scope, Caveats & Risks
- Unit tests, loopback HTTP replay, and headless NeoForge GameTests do **not** prove live graphical-client behavior or live cloud LLM tone/adherence (including how a live model phrases `recalled_memories`, `witnessed_respawn_count` shock-to-routine progression, or optional `memory_updates`).
- Deterministic bilingual extraction and PII filtering are rule-based; unusual phrasings may rely on `memory_updates` or be conservatively skipped (unconfirmed single-turn proposals require an explicit commitment marker or a follow-up confirmation).
- `JavaTurnRuntime.rollbackTurn` covers history, mood, `pendingObservation`, and `FileSharedMemoryStore` (last 16 completed turns); it does not roll back formal `PlanningMemoryPort` goal mutations (unchanged, out of scope).
- `GameEventCapture.onPlayerRespawn` keeps the pre-existing `maybeDispatchLocationAmbient` call; in `wave4_04`, respawning in the same biome/location produced `0` passive HTTP calls, while respawning into a brand-new biome/dimension retains existing ambient-reaction behavior.
- Pre-existing `SaveScopedExplorationService.java` line 723 contains a path-filter literal unrelated to this diff (left untouched).

## 6. 简要中文交接
- 已在分支 `w4/durable-memory-and-continuity` 完成持久化共享记忆（按存档/玩家/角色隔离、零空写、PII/密钥/坐标过滤、损坏隔离）、中英文约定计划提取/撤回/更正/完成与有界召回、归因溯源（`WITNESSED_JOINTLY` / `PLAYER_REPORTED` / `UNSEEN`）、离开与重逢未目睹物品记录、亲眼目睹死亡重生计数（零被动 LLM 调用）、单调 `game_time` 与 `companionMode`、系统提示词规则 7（均 `<= 11,000 B`）、回合丢弃回滚、`turn.timedOut` 竞态修复、`whenComplete` 异常兜底及 `aria:` 菜单命名空间跳过。
- 实测结果：JUnit `1,172` 通过 / `3` 跳过（`112` 个套件）；冷世界 headless GameTest `73/73` 通过（`22` 个模组）；严格连续性门禁 `13/13` 场景 `PASS`（`W3ContinuityAcceptanceTest` 8 通过、`W3ContinuityScorerTest` 28 通过）；JAR 审计通过（`644` 个类均为 Java 21 major `65`，无公共侧客户端泄漏或多余条目）。
- 产物路径：`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`（未提交）、`reports/w4-durable-memory/HANDOFF.md`。
- 剩余人工事项：上述均为本地单测、回环回放与无头 GameTest，不代表真实图形客户端或真实云端大模型效果；合并后请由维护者在真实客户端配合真实模型抽测记忆自然回调、重生口吻以及与 T2 装备面板菜单的联动。
