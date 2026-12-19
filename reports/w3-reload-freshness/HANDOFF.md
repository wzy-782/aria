# Wave 3 Handoff — Pre-Dispatch Reload Freshness (Team H, Gap 4a)

- **Branch / Base**: `h-benchmark/pre-dispatch-reload-freshness` from `origin/main` `9ab52bcc3a4366ea6175269cf7a400a836480fb5` (PR #26, verified ancestor, 0 ahead at start). Worktree: `/home/wangziyi_google_com/H-Benchmark/scratch/w3_repo`.
- **Target**: MC 1.21.1, NeoForge 21.1.268, Java 21 (Temurin `21.0.13.1+2-LTS`), Gradle 8.14.2, pure Java, no new deps. Zero overlap on the 4 edited main files with `origin/a-c/living-dialogue-brain` (`363e882`), `origin/g-companion/pending-feedback-damage-cap` (`a018657`), or `origin/f-search/production-retrieval` (`4745068`).

## 1. Race, Trigger Points, and Production Change (`+58/-3`, 0 import changes)

`AriaBridgeService.dispatchTurnNative` resolves evidence off-thread against `LocalModpackKnowledgeService`. On `9ab52bc`, `GameEventCapture` bumped `knowledgeGeneration` and captured on the server thread before `dispatchKnowledgeCapture` called `AsyncIndexingKnowledgePort.updateFromCapture` -> `updateFromCaptureAsync`. Until dispatch, `requestedGeneration == publishedGeneration`, exposing old recipe R1 as `VERIFIED_CURRENT`. Existing methods could not represent this: `invalidate` discards healthy R1 (`UNKNOWN`), and `updateFromCapture(empty)` schedules an async task that also sets `unready`.

- `ModpackKnowledgePort.java` (`+9/-0`): additive `default void markReloadPending(long nextGeneration) {}` (no-op for the 4 existing test impls).
- `McRegistrationHooks.java` (`+5/-0`): `AsyncIndexingKnowledgePort` forwards `markReloadPending` synchronously to `delegate`.
- `LocalModpackKnowledgeService.java` (`+31/-3`): `markReloadPending` skips `<= 0L`, then under `stateLock` skips `shuttingDown` or `<= requestedGeneration` / `<= publishedGeneration`, else sets `requestedGeneration` (reusing `effectiveFreshness` and `resolveCompleteTagMembership`: healthy R1 stays `INCOMPLETE` with `index_rebuilding_pending_gen_<N>`; `unready` stays `UNKNOWN`). `invalidatedPendingGeneration` (init `-1L`, under `stateLock`) records `requestedGeneration` in `invalidate()` when `req > pub`, and `updateFromCapture*` rejects `<= invalidatedPendingGeneration` (blocks late pre-stop pending captures; keeps `cap(0)` and steady same-gen replay). `RejectedExecutionException` re-checks `!shuttingDown && expectedEpoch == invalidationEpoch && gen >= requestedGeneration` under `stateLock` so a rejected stale task cannot block a newer pending gen or overwrite `service_shutdown`.
- `GameEventCapture.java` (`+13/-0`): private `markKnowledgeReloadPending(nextGen)` (null-safe, catches `Throwable`, logs `WARN`) runs right after `activeCaptureGeneration = nextGen` and before capture in `captureAndDispatchKnowledge` (L346: `TagsUpdatedEvent`, global `OnDatapackSyncEvent`) and `startIncrementalCaptureSession` (L384: `onServerStarted`, lazy-init `onDatapackSync`, `recaptureKnowledgeAsync`). Unchanged (no pending mark): per-player login sync when `latestKnowledgeCapture != null || activeCaptureSession != null`, same-tick coalesced `OnDatapackSyncEvent`, non-`SERVER_DATA_LOAD` tags, `onServerStopping` (invalidates only), `handleServerTagsReload` null/off-thread, and `register()` (`NORMAL` priority).

## 2. Before / After Evidence, Counters, and Overhead

`W3ReloadFreshnessGameTests.java` (byte-identical before/after, SHA-256 `1a08dc6636e358b40dd8f69eb340f15298bfe028fc9b8921e2ce298770748d71`) wraps the live `AsyncIndexingKnowledgePort` via a non-blocking `Proxy` on `GameEventCapture.modpackKnowledgePort` (no replay build; restored in `finally`). `w3_reload_01` polls `minecraft:shield` (R1 iron <-> R2 copper) from two off-thread readers during `server.reloadResources`, bracketing each query with volatile boundary flags without blocking capture. `w3_reload_02` reads off-thread after slice 1 of `recaptureKnowledgeAsync()` and drains via `onEachTick`. Single-run 22-mod counts (VC = `VERIFIED_CURRENT` old, INC = `INCOMPLETE` old retained):

| Probe / Interval | Before (`9ab52bc`, FAIL) | After (PASS) |
| --- | --- | --- |
| `w3_reload_01` load (`4->5`) `pending` / `dispatch` | `0` / `1` | `1` (`seq=1`) / `1` (`seq=2`), coalesced |
| load `findRecipes` `sub3a` / `sub3b` / `sub4` | `39,143` VC / `0` / `9,014` INC | `56` VC+`1` INC / `18,581` INC (`0` VC) / `15,104` INC |
| load `resolveEvidence` `sub3a` / `sub3b` / `sub4` | `2,464` VC / `0` / `743` INC | `3` VC+`1` INC / `1,528` INC (`0` VC) / `1,179` INC |
| rollback (`5->6`) `findRecipes` `sub3a` / `sub3b` / `sub4` | `37,851` VC / `0` / `21,389` INC | `43` VC+`1` INC / `40,913` INC (`0` VC) / `24,101` INC |
| rollback `resolveEvidence` `sub3a` / `sub3b` / `sub4` | `2,494` VC / `0` / `1,402` INC | `2` VC / `2,616` INC (`0` VC) / `1,596` INC |
| `w3_reload_02` `midF1` (`3`) & `midF2` (`4`, supersedes `3`) | `req/pub=2/2`, VC, `pending=0` | `3/2` then `4/2`, INC, `pending=1` then `2` |
| `w3_reload_02` `postDrain` / `loginSync` (settled, active) | `dispatch=1 [4]`, `177` ticks / `0` | `pending=2 [3,4]`, `dispatch=1 [4]`, `158` ticks / `0` |

- **Work counts (identical, `HBENCH_MAIN_04`/`01`)**: `ariaCaptureInvocationCount=1`; load `hits=4589, stores=0, configProbes=2, tagScans=14, tagHits=38, packsSanitized=24`; removal `hits=4590, packsSanitized=23` (rest same); incremental cold capture `3` runs, `21` slices, `7,759` work units, `4,947` recipes, `outputIdentical=true`.
- **Overhead (single-run, not a benchmark)**: `markReloadPending` is `O(1)`, allocation-free; `Proxy`-wrapped `pendingSelfNs` (includes `Method.invoke`) was `388,190` (first), `23,050`, `46,980`, and `33,180 ns`. `w3_reload_01` `ariaOwnCaptureNs`: load `40.64 -> 49.63 ms`, rollback `35.37 -> 45.06 ms` (noise). `HBENCH_MAIN_04` `ariaOwnCaptureServerThread`: load `49.70 -> 30.78 ms`, removal `48.48 -> 34.63 ms` (warmer after `w3_reload_*`; `repro_before` `loadTagsBracketMs` `54.67` vs `46.28 ms` after, not a claimed speedup). Quiet `serverTickEventPost` P95: `0.0002 ms` before and after.

## 3. Tests, Negative Controls, and Verification

- `T/tools/W3ReloadFreshnessServiceTest.java` (11 `@Test`, barriers, 0 sleeps/wall-clock): all 5 `DataFreshness` APIs (incl. blank/null), `resolveCompleteTagMembership`, `DefaultTurnEvidenceProvider` (output + exact-ID `CRAFTING_RECIPE`/`PROCESS_HEATING`), `0` builds on `markReloadPending`, paused R2, no-ops (`0`, `-1`, `Long.MIN_VALUE`, `1`, `2`), superseded `cap(2)` (success/empty/throw) + late rejection, current empty/throw -> `UNKNOWN` -> recovery, unready startup, `cap(0)` & steady replay, `invalidate` blocking late `cap(2)`/`empty(2)` then world-2 `cap(4)`, `RejectedExecutionException` races (`markReloadPending(3)`, `shutdown()`, non-raced control), post-`shutdown()` no-op.
- `T/game/W3ReloadFreshnessCaptureTest.java` (10 `@Test`, real-constructor `StubMinecraftServer`, no `Unsafe`, 0 sleeps/wall-clock): `AsyncIndexingKnowledgePort` forwarding, default no-op, throwing `markReloadPending` swallowed, `pending -> getResourceManager -> update` order + capture-exception `UNKNOWN` & recovery, incremental supersession (incremental & sync), `onServerStopping` + `0` pending for `stopGen` + late rejection + `onServerStarted`, same-tick coalescing vs new tick/manager/off-thread, `CLIENT_PACKET_RECEIVED` ignored, null/off-thread `handleServerTagsReload`, null-server `recaptureKnowledgeAsync`.
- `GT/W3ReloadFreshnessGameTests.java` (2 `@GameTest`, batches `w3_reload_01`, `w3_reload_02`): real 22-mod `/reload`, multi-tick `recaptureKnowledgeAsync()`, and `FakePlayer` login-sync negative controls.

Fixture: 15/15 copied JARs (0 symlinks) in gitignored `mod/.gametest_mods/` matched `reports/gametest/mod_inventory.json` (size + SHA-256); 22 loaded FML mods. The 6 generated report files (`reports/a-planning/run/manifest.json` + 5 under `reports/gametest/`) were restored; logs/probes stayed in `/home/wangziyi_google_com/H-Benchmark/scratch/w3/`.

```bash
cd /home/wangziyi_google_com/H-Benchmark/scratch/w3_repo
unset ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_EXTERNAL_LIVE_SMOKE ARIA_UPDATE_GOLDENS OPENAI_API_KEY DEEPSEEK_API_KEY
export JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21
export ARIA_HBENCH_PROBE_OUT=/home/wangziyi_google_com/H-Benchmark/scratch/w3/after_probe.json
cd mod && ./gradlew verifyJavaToolchain test build --no-daemon --no-build-cache --offline && ./gradlew runGameTestServer --no-daemon --no-build-cache --offline
```

- **Unit (JUnit)**: baseline `81` suites, `769` passed + `2` skipped; focused (`W3Reload*`, reload-freshness, `LocalModpackKnowledgeServiceTest`, `TurnContextAndContainerCaptureTest`, `perf.*`) `10` suites, `52/52`; full `83` suites, `790` passed + `2` skipped (exit 0, `58s`; delta `+11` service, `+10` capture). Opt-in skips: `ExternalKnowledgeLiveSmokeTest#liveAcceptanceSuite4aThrough4f(Path)`, `DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn()`.
- **Simulated loopback**: `HBENCH_MAIN_05` (`passiveHits=0`, `positiveControlHits=1`, `10222` bytes), `ARIA_J2_GAMETEST` (`hits=1`), `ARIA_J1_GAMETEST` passed.
- **Headless NeoForge**: baseline `46/46` (`13.71 s`); pre-fix repro `46/48` (`w3_reload_01`/`02` failed, `16.42 s`, exit 1); post-fix `48/48` (`16.58 s`, Gradle `35s`, exit 0; delta `+2`).
- **JAR audit** (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`, `1,947,074` bytes, SHA-256 `baf201071a06607ca89b28bc0f51a74e4b12512b9a02c78218080236532b6961`): `570` entries, `537` classes all major `65` (Java 21); `0` test/GameTest/benchmark classes; `0` nested JARs; `0` secret-pattern hits (4 filename hits: `CredentialStorePort`, `CredentialStorageMode`, `SecretRedactor`, `SessionCredentialStore`); `0` unintended common-side client refs (only untouched `AriaClientMod`, `McClientHooks`, `AriaCompanionClientRenderer`).
- **Graphical client / live model / live web**: **not run** (`DISPLAY` unset, no keys, `liveSmoke` unset).

## 4. Limits and Remaining Integration Work

- **Residual windows**: `sub1` (before `this.resources` swap; R1 still live) and `sub2` (`TagsUpdatedEvent` `HIGHEST` to Aria's `NORMAL` listener: `15.47` / `15.61 ms`, `14,386` / `17,943` `findRecipes` VC reads) remain open; `HBENCH_MAIN_04`'s `preDispatchWindow` stays `true` because it spans `sub1`+`sub2`. `sub3a` (`incrementAndGet` to `markReloadPending` return, widened by `Proxy` reflection) occurs strictly before `captureOnServerThread`.
- **Untouched edges**: mid-capture `setModpackKnowledgePort` replay (sole caller `McRegistrationHooks.java:98` runs before `register`); `getRecipeManager()`/`getTickCount()` outside `try` (`GameEventCapture.java:355-356`, fail-closed `INCOMPLETE`); `!isRunning()` in `advanceActiveCaptureSlice` stays `INCOMPLETE` until `onServerStopping`; `updateFromCapture(null)` skips `shuttingDown`; unchanged startup-only `latestKnowledgeCapture == null && activeCaptureSession != null` login-sync sub-branch (L298) not separately exercised; invalidated pending/rejected `gen` recovers on `gen + 1`; 200–400 mod packs unmeasured.
- **Out-of-scope callers (Team A, also during async rebuild)**: `DefaultPlanningToolExecutor.java:2637` keys its `15_000 ms` `localCache` on `currentGeneration()` instead of `requestedGeneration()` (misses downgrade at L2981–2993); `ClaimVerificationEngine.java:693-695,1894` checks `indexReady()` without `freshness()`; `ExternalDocumentSanitizer.java:537`, `LivePlanningSnapshotBuilder.java:458`, and `CrossModSynergyDiscovery.java:465` ignore `freshness()`/`requestedGeneration()`.
- **Track 4 surface**: `GameEventCapture.java` (`+13/-0`, 3 hunks) and `McRegistrationHooks.java` (`+5/-0`, `AsyncIndexingKnowledgePort` only). New `ModpackKnowledgePort` wrappers must forward `markReloadPending`.
