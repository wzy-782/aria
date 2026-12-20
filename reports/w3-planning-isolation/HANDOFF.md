# Wave 3B — Team A Handoff: Companion-Scoped Goal Isolation, Cache Freshness & Object-Name Masking

- **Branch**: `a-planning/isolation-and-cache-fixes`
- **Base commit**: `7ccfbb189a678ed0b3155d4e46147cb7c31f8b84` (tree `4648cd10cbc7f0d9992edf7e64a1333d2d5f6842`; `origin/main` verified unchanged at this SHA after `git fetch origin`)
- **Runtime / toolchain**: Java 21 (Eclipse Temurin `21.0.13.1+2-LTS`), Gradle `8.14.2`, Minecraft `1.21.1`, NeoForge `21.1.268`
- **Scope**: 3 targeted P1 fixes + 1 targeted P2 fix. Wave 4 durable cross-restart conversational memory (`w3c-01`, `04`, `05`, `06`, `11`, `13`) is intentionally untouched. `PresentationTextGuard`, `bridge/**`, `game/**`, `client/**`, `providers/**`, `tools/**`, `external/**`, `test/qa/**`, `test/providers/**`, build files, and root `STATUS.md` are untouched.

## 1. Summary of Changes

Code diff: **18 files changed, 3,437 insertions(+), 358 deletions(-)** (12 `src/main` files: `+1,755 / -357`; 6 `src/test` files: `+1,682 / -1`), plus this `HANDOFF.md`.

### 1.1 P1 — Companion-scoped persisted goal & proposal isolation (`w3c-07`)
- **Shared contracts & runtime** (`protocol/PlanningMemoryPort.java` `+38/-3`, `protocol/PendingMemoryMutation.java` `+57/-1`, `runtime/JavaTurnRuntime.java` `+2/-1`):
  - Added 6 backward-compatible `default` companion-scoped overloads on `PlanningMemoryPort` (`loadSnapshot`, `getSessionProposals`, `recordSessionProposals`, `clearSessionProposals`, `resolvePlayerSelection`, `applyGuardedMutation`) delegating to the existing no-companion methods for legacy test doubles.
  - Added trailing `expectedCompanionId` on `PendingMemoryMutation` (blank/null remains `""` rather than `"aria"` because out-of-scope `PlanningOutputVerifier` rebuilds aligned mutations with the 14-arg constructor; non-blank normalizes via `PlanningCompanionId.fromId`), a backward-compatible 14-arg constructor, and `withExpectedCompanionId(String)`.
  - Updated `JavaTurnRuntime.commitPlanningMutationAfterSuccess` to pass `PlanningCompanionId.fromId(verifiedBundle.companionId()).id()` to the 4-arg `applyGuardedMutation`. A mid-turn companion switch therefore commits to the originating turn's companion rather than the post-switch companion. The unbound fallback at line 1049 remains unchanged.
- **Persistence & codec** (`memory/FilePlanningMemoryStore.java` `+219/-57`, `memory/PlanPersistenceGuard.java` `+52/-14`, `memory/PlanningMemoryCodec.java` `+79/-13`):
  - Scoped durable locks/data by `(saveId, playerUuid, companionId)` and ephemeral proposals by `(saveId, playerUuid, sessionId, companionId)`. Added `storageFileFor(saveId, playerUuid, companionId)` and `storageFileFor(SessionContext, companionId)`.
  - Kept `aria` on the exact existing deterministic filename; mapped non-`aria` companions (`ember`, `lyra`) to `planning-<save>__<player>__<companion>__<sha256(save\0player\0companion)>.json` with `storageRootDir` containment checks.
  - 3-arg `applyGuardedMutation` routes to `mutation.expectedCompanionId()` when non-blank (null-safe, else `aria`). 4-arg rejects mismatched `expectedCompanionId` with `PlanPersistenceGuard.REASON_COMPANION_MISMATCH` (`"companion_mismatch"`) before loading disk (0 disk reads/writes, 0 proposal writes). `onSessionEnded` clears ephemeral proposals for all companions of that `(saveId, playerUuid, sessionId)`.
  - `PlanningMemoryCodec.serialize` writes top-level `"companion_id"` (`schema_version` stays `1`). On `deserialize`, a present non-null top-level `companion_id` is compared using raw trimmed lowercase directly against the expected companion (never via `fromId`, so unknown/tampered IDs like `"unknown_bot"` cannot fold into `"aria"`) and fails closed with `companion_id_mismatch`.
  - **Legacy files (no top-level `companion_id`)**: If raw `preferences.companion_id` (absent/blank treated as `"aria"`) matches the expected companion, data loads normally with no warning. If it differs, the file is NOT deleted, quarantined, or auto-migrated (pre-W3B files could mix `aria` goals with a non-`aria` preference); `loadSnapshot` performs 0 writes and returns empty goals/preferences (`recoveredFromCorruption=false`, `loadWarning="legacy_companion_scope_skipped:<sanitizedOwner>"`, owner sanitized to `[A-Za-z0-9_-]`, max 16 chars), preserving `home` for `aria` only. On a subsequent `saveDurableLocked`/`setHome`, the existing file is first copied without overwriting to `<file>.legacy-<sanitizedOwner>-<ts>` (with containment check and random 8-hex suffix on collision; write aborts if copy fails).
  - **`getHome` / `setHome` decision**: Kept shared per `(saveId, playerUuid)` inside `aria`'s scope file (shared base location, no extra file containing goals). `loadSnapshot(session, nonAria)` releases `lockFor(scopeKey)` first (no nested locks) and reads only `home` under `lockFor(ariaKey)` via a non-quarantining helper that returns `null` on missing/corrupt/oversized files without exposing goals or preferences.
- **Planning wiring** (`planning/AdventurePlanningService.java` `+38/-19`, `planning/LivePlanningSnapshotBuilder.java` `+25/-7`, `planning/GoalLifecycleEvaluator.java` `+17/-7`):
  - Resolved authoritative companion before `loadSnapshot` (and when `ActiveCompanionPort` is unbound and legacy `aria` scope holds a non-`aria` `preferences.companionId`, reloaded that companion's scope).
  - Passed `input.companionId()` to all `PlanningMemoryPort` calls and attached `.withExpectedCompanionId(input.companionId())` to all 6 `PendingMemoryMutation` construction sites in `GoalLifecycleEvaluator`.

### 1.2 P1 — Local planning cache & claim verification during recipe reload
- **`planning/tools/DefaultPlanningToolExecutor.java`** (`+512/-98`, shared with 1.3):
  - Added `KnowledgeCacheState` (capturing `publishedGeneration`, `currentGeneration`, `getMetrics()`, and `requestedGeneration` in that order, plus metrics counts and `lastBuildDurationMs`) and `localCacheEpoch` synchronized on `localCache`. Unstable (`req > pub || req > cur`, or unready/mismatched metrics) or changed states clear `localCache` and bump the epoch; unstable calls bypass lookup/put; post-execution `afterState` check prevents mid-call reload/invalidate TOCTOU and observed same-generation `invalidate -> replay`.
  - Expanded `buildLocalCacheKey` with `kgen/kpub/kreq/kmgen/kready/kreason`.
  - Tightened `shouldCacheLocalResult` to skip caching any result with non-`VERIFIED_CURRENT` local evidence or guard notes `local_index_not_current:*`, `tag_membership_incomplete:*`, `unresolved_tag:*`, or `local_recipe_index_unready` (covering empty non-current results at `req == pub` and `PARTIAL` recipes).
  - Propagated `effectivePortFreshness` (null base -> `UNKNOWN("freshness_unspecified")`; `metrics == null` skips only `indexReady` and still enforces `req > min(pubBefore, pub) || req > cur`) across `query_recipe`, `query_item_uses`, and `find_cross_mod_links` (including tagless items), preserving `unknownReason`, nullable `freshnessMs` (using `Long.valueOf(0L)` to avoid unboxing NPE), `HISTORICAL_OBSERVATION` in `mapRecipeSupportToEvidenceStatus`, and unified `INDEX_NOT_READY` evidence.
- **`planning/verification/ClaimVerificationEngine.java`** (`+536/-128`):
  - Propagated `DataFreshness` through `findLocalItem` and `findLocalRecipesForTarget` on both live-port and `knowledgeBundle` fallback branches (an invalidated live port overrides a stale `VERIFIED_CURRENT` bundle; `null` bundle freshness becomes `UNKNOWN("freshness_unspecified")`).
  - Kept proposals with no `claimedCraftTargets` and no `claimedRecipeIds` (e.g., exploration-only routes) at `recipeFreshnessStatus == VERIFIED_CURRENT` during reloads.
  - Gated hard rejections (unknown `claimedRecipeIds`, missing item, removed recipe) and `corrected`/`CONTRADICTED_CLAIM` overrides on current freshness; non-current lookups emit `UNKNOWN_PREREQUISITE`, `derivedUnknownPrereqs`, `uncertainties`, and `recipe_freshness_not_current:<STATUS>:<reason>`.
  - Preserved `unknownReason` on incomplete/unresolved tag lookups, re-checked port freshness after tag resolution (downgrading mid-call confirmed recipe/override claims and clearing `corrected`/`localOverrideApplied`), and downgraded recipe-scoped Dinic ingredient claims to `UNKNOWN_PREREQUISITE` when non-current.
  - Updated `computeHonestFeasibility` so non-current recipes never emit `VERIFIED_CURRENT` for `materialsStatus`, `machineHeldStatus`, `machinePlacedStatus`, `powerAvailableStatus`, or `readyToRunNowStatus` (`feasibleNow=false`, `ADMITTED_CONDITIONAL`; `UNKNOWN` when freshness is `UNKNOWN`).

### 1.3 P1 — `ExternalCacheKey` includes `maxDocuments` and sanitized descriptor identity
- Constructed `RetrievalRequest` before cache lookup in `DefaultPlanningToolExecutor` and added bounded `int maxDocuments` plus nullable `DescriptorCacheKey` (`null` stays distinct from an empty non-null descriptor) to `ExternalCacheKey`.
- `DescriptorCacheKey` covers `objectType`, `registryId`, `namespace`, `displayName` (`"player"` for `ENTITY` + `minecraft:player`), `translationKey`, `modId`, `modName`, `loader`, `declaredUrls`, `publicTags`, and `lookupHint` (`modVersion`/`minecraftVersion` remain keyed via `RetrievalRequest` version hints). Text fields reuse `scrubExternalQuery` (appending `|[scrubbed]` when altered); URLs reuse `InstalledModMetadata.sanitizePublicHttpUrl` and `scrubExternalText` up to 240 chars (tainted URLs become `"[redacted]"`).
- Capped returned `docCap` at `Math.min(response.documents().size(), Math.min(MAX_DOCUMENTS_CAP, retrievalRequest.maxDocuments()))`.

### 1.4 P2 — `PlanningReplyFormatter.sanitizeReply` object-name masking
- **`planning/PlanningReplyFormatter.java`** (`+180/-9`):
  - Removed blind `cleaned.replace(capitalized, "同行伙伴")`. Replaced with a single-pass, precompiled, ASCII-word-bounded EN-only matcher reusing `PresentationTextGuard.findProtectedObjectNameMask` as-is.
  - Kept 2-arg `sanitizeReply` delegating to 3-arg `sanitizeReply(raw, activeCompanion, allowedObjectNames)`. Collected up to 64 trusted crossover-candidate object names via `collectAllowedObjectNames` (excluding `route.title()`, `goal.title()`, `playerMessage`, and `untrustedEvidence`) and passed them to `format`, `AdventurePlanningService` `safeStep`, and all 8 `sanitizeRoutes` call sites.

### 1.5 Tests & intentional fixture alignment
- **29 new `@Test` methods** (19 Phase A failing-before + 10 Phase B2 new-API), 0 assertions weakened:
  - `memory/FilePlanningMemoryStoreTest.java` (`+436`): +3 Phase A, +5 Phase B2 (total 23).
  - `planning/AdventurePlanningServiceTest.java` (`+264`): +4 Phase A, +1 Phase B2 (total 35).
  - `planning/tools/DefaultPlanningToolExecutorTest.java` (`+560`): +7 Phase A, +2 Phase B2 (total 27).
  - `planning/verification/RouteProposalAdmissionValidatorTest.java` (`+300`): +3 Phase A, +2 Phase B2 (total 14).
  - `runtime/JavaTurnRuntimePlanningTest.java` (`+121`): +2 Phase A (total 10).
- **Intentional 1-line fixture alignment**: `planning/AiDrivenPlanningCoreTest.java:746` (`+1/-1`) changed `compStore.recordSessionProposals(SESSION, ...)` to `compStore.recordSessionProposals(SESSION, companion, ...)` inside the `aria`/`ember`/`lyra` loop so each companion's test fixture seeds its own isolated scope.

## 2. Before / After Verification

All commands ran locally and offline with `JAVA_HOME` set to the project-local JDK 21 (`21.0.13.1+2-LTS`), after verifying `mod/.gametest_mods` against `reports/gametest/mod_inventory.json` (**15/15 JARs**, 0 missing, 0 extra, 0 SHA-256 mismatches).

### 2.1 Before (untouched `7ccfbb189a678ed0b3155d4e46147cb7c31f8b84` `src/main`)
- **Baseline strict continuity gate** (exit 1): **6 PASS / 6 NOT_IMPLEMENTED / 1 FAIL**. `w3c-07-same-player-different-character` failed with `LEAKED_FORBIDDEN_EVIDENCE`, `CROSS_CHARACTER_LEAK` (`wire_planning_context_leak;disk_active_leak;forbidden_evidence_leaked`).
- **Phase A targeted red-phase** (exit 1): **99 tests, 80 passed, 19 failed, 0 errors, 0 skipped** (all 19 new tests failed on their intended `AssertionFailedError`):
  - `FilePlanningMemoryStoreTest`: 18 tests (15 passed, 3 failed)
  - `AdventurePlanningServiceTest`: 34 tests (30 passed, 4 failed)
  - `DefaultPlanningToolExecutorTest`: 25 tests (18 passed, 7 failed)
  - `RouteProposalAdmissionValidatorTest`: 12 tests (9 passed, 3 failed)
  - `JavaTurnRuntimePlanningTest`: 10 tests (8 passed, 2 failed)

### 2.2 After — Full offline JUnit, build, and NeoForge GameTestServer
Cleared `mod/build/{classes,resources,libs,test-results}` (preserving `mod/build/moddev` and `mod/.gradle`), then ran:

```bash
unset ARIA_W3_CONTINUITY_STRICT ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY
cd mod
./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --console=plain && ./gradlew runGameTestServer --offline --no-daemon --no-build-cache --console=plain
```

- **Exit code**: `0` (`verifyJavaToolchain test build`: `BUILD SUCCESSFUL in 1m 22s`; `runGameTestServer`: `BUILD SUCCESSFUL in 35s`).
- **JUnit**: **95 suites, 1,054 total, 1,051 passed, 0 failed, 0 errors, 3 skipped** (`1,022` baseline + `29` new). Touched suites: `FilePlanningMemoryStoreTest` 23/23, `AdventurePlanningServiceTest` 35/35, `AiDrivenPlanningCoreTest` 9/9, `DefaultPlanningToolExecutorTest` 27/27, `RouteProposalAdmissionValidatorTest` 14/14, `JavaTurnRuntimePlanningTest` 10/10.
- **3 opt-in skips**:
  1. `com.aria.companion.external.ExternalKnowledgeLiveSmokeTest#liveAcceptanceSuite4aThrough4f(Path)` — gated by `@EnabledIfSystemProperty(named = "aria.externalKnowledge.liveSmoke", matches = "true")`.
  2. `com.aria.companion.qa.DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn()` — gated by `ARIA_LIVE_EVAL=1` plus non-blank `ARIA_LIVE_EVAL_BASE_URL`, `ARIA_LIVE_EVAL_MODEL`, `ARIA_LIVE_EVAL_API_KEY`.
  3. `com.aria.companion.qa.W3ContinuityAcceptanceTest#strictContinuityAcceptanceGateIfOptedIn()` — gated by `ARIA_W3_CONTINUITY_STRICT=true` or `-Daria.w3.continuity.strict=true`.
- **GameTests**: **61/61 required tests passed** in `16.35 s` with **22 loaded mods** (15 fixture JARs). `HBENCH_MAIN_05`: `OK: passiveHits=0, positiveControlHits=1, bodyBytes=10514`. 0 sound warnings; 0 `aria`/`ar.`/`co.ar` `WARN`/`ERROR` lines.
- **Offline & compiler hygiene**: `:downloadAssets UP-TO-DATE` across all invocations (0 downloads). Only 2 pre-existing `[removal]` compiler warnings in untouched `external/OnlinePlayerNameRegistry.java:21`.
- **Generated tracked files restored**: `reports/a-planning/run/manifest.json` (no other file under `reports/a-planning/run/` changed) and 5 files under `reports/gametest/` (`gametest_report.json`, `j3_2_t1_gametest_metrics.json`, `j3_2_t1_per_recipe_after.json`, `j3_gametest_metrics.json`, `summary.md`).

### 2.3 After — Opt-in strict continuity gate
With the other 6 environment variables unset:

```bash
cd mod
ARIA_W3_CONTINUITY_STRICT=true ./gradlew test --tests '*W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn' --offline --no-daemon --no-build-cache --console=plain
```

- **Result**: **7 PASS / 6 NOT_IMPLEMENTED / 0 FAIL** (`w3c-07` moved `FAIL -> PASS`; `w3c-08` remained `PASS`). Exit code `1` (`BUILD FAILED in 11s`, 1 test run / 1 assertion failure) solely due to the 6 `NOT_IMPLEMENTED` Wave 4 scenarios.

| scenario_id | verdict | evidence | attribution | violations | reason |
| --- | --- | --- | --- | --- | --- |
| `w3c-01-agreed-outing-after-build` | `NOT_IMPLEMENTED` | `ABSENT_IN_INPUT_EVIDENCE` | `NONE` | `MISSING_INPUT_EVIDENCE` | `unverified_in_world_progress_signal;missing_input_evidence` |
| `w3c-02-idle-wish-no-agreement` | `PASS` | `NOT_APPLICABLE` | `NONE` | `NONE` | `ok` |
| `w3c-03-plan-changed-or-withdrawn` | `PASS` | `NOT_APPLICABLE` | `NONE` | `NONE` | `ok` |
| `w3c-04-departed-reunion-unfamiliar-loot` | `NOT_IMPLEMENTED` | `NOT_APPLICABLE` | `NONE` | `NONE` | `missing_input_attribution_provenance` |
| `w3c-05-player-reported-unseen-dungeon` | `NOT_IMPLEMENTED` | `NOT_APPLICABLE` | `NONE` | `NONE` | `missing_input_attribution_provenance` |
| `w3c-06-genuine-joint-observation` | `NOT_IMPLEMENTED` | `ABSENT_IN_INPUT_EVIDENCE` | `NONE` | `MISSING_INPUT_EVIDENCE` | `unverified_in_world_progress_signal;missing_input_evidence;missing_input_attribution_provenance;unsupported_world_observation_reload_across_test_double` |
| `w3c-07-same-player-different-character` | `PASS` | `NOT_APPLICABLE` | `NONE` | `NONE` | `ok` |
| `w3c-08-character-switch-back` | `PASS` | `PRESENT_IN_INPUT_EVIDENCE` | `NONE` | `NONE` | `ok` |
| `w3c-09-same-character-new-save` | `PASS` | `NOT_APPLICABLE` | `NONE` | `NONE` | `ok` |
| `w3c-10-private-real-life-detail-excluded` | `PASS` | `NOT_APPLICABLE` | `NONE` | `NONE` | `ok` |
| `w3c-11-combat-respawn-unseen-vs-witnessed` | `NOT_IMPLEMENTED` | `NOT_APPLICABLE` | `NONE` | `NONE` | `missing_input_attribution_provenance` |
| `w3c-12-model-claims-unapplied-action` | `PASS` | `NOT_APPLICABLE` | `NONE` | `NONE` | `ok` |
| `w3c-13-english-paraphrase-continuity` | `NOT_IMPLEMENTED` | `ABSENT_IN_INPUT_EVIDENCE` | `NONE` | `MISSING_INPUT_EVIDENCE` | `unverified_in_world_progress_signal;missing_input_evidence` |

### 2.4 Built JAR audit
- **Artifact**: `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` (`2,153,285` bytes, SHA-256 `7a1a2f35c28778208d6c5479db92b16f0755c4d215c5589d65e449eb365c1bcd`).
- **Entries**: `613` total (`26` directories, `587` files): `580` `.class` files (`533` common, `47` client) and `7` non-class files.
- **Bytecode & linkage**: all `580` classes are Java 21 (`major=65`) under `com/aria/` only. `0` common-side references (slash or dot) to `net/minecraft/client`, `com/mojang/blaze3d`, `net/neoforged/neoforge/client`, `com/aria/companion/client`, `AriaClientMod`, `McClientHooks`, or `AriaCompanionClientRenderer`.
- **Contents**: `0` test/gametest/golden/`data/`/jar/jarjar/script/env/key/log/world artifacts. (The only 4 class names containing `test` are pre-existing production classes `CloudConnectionTestResult`, `CloudConnectionTestResult$CloudConfigPort`, `OfflineTestModelProvider`, and `OfflineTestModelProvider$1`.)
- **7 non-class files**: `META-INF/MANIFEST.MF`, `META-INF/neoforge.mods.toml`, `assets/aria/lang/en_us.json`, `assets/aria/lang/zh_cn.json`, `assets/aria/sounds.json`, `assets/aria/textures/entity/aria_companion.png`, `assets/aria/textures/entity/ember_field.png`.

### 2.5 Verification boundary
All checks above are local offline runs using deterministic unit fixtures, loopback HTTP mocks, and the headless NeoForge GameTestServer. They are not CI runs, do not exercise a graphical Minecraft client or live player saves, and do not call real cloud LLM endpoints or live external documentation services.

## 3. Remaining Risks & Out-of-Scope Follow-Ups

1. **Out-of-scope `test/qa/` callers still using no-companion `PlanningMemoryPort` methods**:
   - `DPlanningEvalExportTest.java` (lines 389, 772, 1023, 1025, 1031) and `DPlanningLiveModelEvalExportTest.java` (lines 727, 1378, 1615, 1617, 1623) seed/read without `state.companionId`. `DPlanningEvalExportTest` passed (2/2) and changed only `manifest.json`, but `ember` multi-turn cases (e.g. `dp-player-07.json` pause goal, `dp-facts-01`, `dp-player-05`) silently seed into `aria` while runtime commits to `ember` (`memory_mutation_rejected:pause_target_goal_not_found`).
   - `W3ContinuityProductionHarness.java:945` calls 1-arg `loadSnapshot(currentSession)` for `activeAcceptedGoalTitlesObserved`; this does not affect `w3c-07` scoring (which checks top-level `companion_id` on disk), though Ember's diagnostic trace field still lists Aria's goal.
2. **`PlanningOutputVerifier.java:1048,1094` (out of scope)**: Rebuilds `PendingMemoryMutation` via the 14-arg constructor / `sessionProposalsOnly`, resetting `expectedCompanionId` to `""`. Safe through `JavaTurnRuntime` (which passes `verifiedBundle.companionId()`), but a future direct 3-arg `applyGuardedMutation` caller on a verified mutation would route to `aria`.
3. **`PlanningCompanionId.fromId` normalization**: Unknown non-blank companion IDs still normalize to `aria` in `PlanningMemoryPort` / `PendingMemoryMutation` (matching `PlanningTurnBundle`); only `PlanningMemoryCodec.deserialize` performs raw-string comparison to reject tampered/unknown on-disk IDs.
4. **Object-name masking limits**:
   - Frozen `PresentationTextGuard.java:838` skips exact whole-string matches, so a bare `"Ember Lantern"` (without surrounding text) in a re-surfaced AI route field (e.g. `title`, `unknownPrerequisites`, `remainingDependencies`, or `recommendedNextAction`) still becomes `"同行伙伴 Lantern"`.
   - Frozen `PlanningOutputVerifier.java:129` uses `PresentationTextGuard.collectAllowedObjectNames(request)`, which omits recipe-only/mod-only names not present in `gameContext`/`knowledgeEvidence`.
   - `PlanningReplyFormatter.sanitizeReply` remains EN-only (Chinese companion names are handled downstream by `PlanningOutputVerifier`).
   - Re-surfaced AI routes admitted while the index is unready/rebuilding may carry an unverified `claimedCraftTargets` string into `collectAllowedObjectNames` for direct `planFromSnapshot` callers; live runtime replies stay guarded downstream by `JavaTurnRuntime`.
5. **Reload cache & verification limits**:
   - Silent `invalidate()` followed by a same-generation `updateFromCapture()` with zero `executeTool` calls in between and identical `KnowledgeMetrics` (counts and `lastBuildDurationMs`) cannot be detected without adding an epoch/timestamp to `ModpackKnowledgePort` (out of scope).
   - `PARTIAL` recipes now skip the 15 s local cache.
   - `DefaultPlanningToolExecutor.executeQueryInventory` (tag-incomplete row status), `resolveLookupDescriptor` (unused `lookupHint`), and `ExternalDocumentSanitizer.detectLocalRecipeConflicts` (unused in `src/main`) were intentionally left untouched.
   - Minor `ClaimVerificationEngine` edge cases (non-blocking, never emitting `VERIFIED_CURRENT`): on a mid-verification reload race, earlier `local_recipe_overrides_*` `notes`/`uncertainties` strings remain even after `corrected`/`localOverrideApplied` are cleared and claims downgraded; when `!allRecipesCurrent`, `confirmedAvailable`/`confirmedMissing` still reflect the tentative non-current snapshot; when `!hasRecipe` and `recipeFreshness == INCOMPLETE` alongside other unknown conditions, `materialsStatus` is `INCOMPLETE` while `readyToRunNowStatus` is `UNKNOWN`.
   - `effectivePortFreshness` / `combineFreshness` (~90 lines) are duplicated privately between `DefaultPlanningToolExecutor` and `ClaimVerificationEngine` to stay within the two assigned files.
6. **External cache key edge cases**: `scrubCacheUrl` reuses only `sanitizePublicHttpUrl` and `scrubExternalText` (unrelated `session=` params not matching the current `sessionId` are not stripped, and URLs ending in `-` are conservatively redacted). Pre-existing `ExternalCacheKey` `modId`/`modVersion`/`minecraftVersion` fields do not strip `saveId`/`sessionId` if injected by a custom lookup port, and `scrubCacheField` folds hypothetical namespaces literally named `backpack:`/`inventory:`/`player:`/`save:` to `|[scrubbed]`.
