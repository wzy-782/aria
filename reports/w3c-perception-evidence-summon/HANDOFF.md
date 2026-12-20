# Wave 3C — Perception, Location Evidence, Bridge Verification & Companion Summon Handoff

## 1. Branch & Baseline
- **Branch**: `b-g/wave3c-perception-evidence-summon`
- **Base (`origin/main`)**: `d8cbd1d164293a3a007dc0beeb96976848104242`
- **Fixture Inventory**: 22 loaded mods (15 fixture JAR SHA-256 hashes verified against `reports/gametest/mod_inventory.json`)

## 2. Summary of Production Changes
1. **Subject Extraction & Held-Item Fallback (`5.1`)**:
   - `mod/src/main/java/com/aria/companion/tools/QuestionAnalysis.java`: Added `boolean hasHandAnchor` while preserving the backward-compatible 4-arg constructor.
   - `mod/src/main/java/com/aria/companion/tools/QuestionAnalyzer.java`: Updated `probeKnownItemOrSingular` (`matchesRegisteredItem`) to return `""` instead of `candidate` when `knowledgePort != null` finds no quality registered match; added generic Chinese item nouns/deictics (without compound `这/那+通用名词` prefixes that would chop real item names like `工具台` or `物品展示框`) and `HELD_ITEM` matching (`我拿的是啥`, `我拿着啥`, `手里拿的啥`, removing bare `拿什么`/`拿啥`); isolated multi-clause `hasHandAnchor` prompts so strong explicit subjects override `mainHand`; added shared `isLocationPlaceQuestion` and moved `isTypedItemQueryKind` before sub-phrase probing (sub-phrase threshold `>= 850`).
   - `mod/src/main/java/com/aria/companion/tools/ObjectTargetingResolver.java` & `DefaultTurnEvidenceProvider.java`: Reused shared `QuestionAnalyzer.isLocationPlaceQuestion` covering `"这个地方是什么"`, `"what is this place"`, `"这个生物群系是什么"`, etc.; neutralized `"生物群系"` before creature cue matching; removed bare `"拿什么"` in `ObjectTargetingResolver`; updated `DefaultTurnEvidenceProvider` L1534–1563 notices to replace `"准星"`/`"前方"` and add `nearby_entities_in_view` guidance on nearby-entity vs block mismatch; filtered `resolveItemCount`'s `matchedItems` by `selectCountTargetIds`; softened the missing-recipe notice and added `!indexReady()` notices.

2. **Current Location vs Historical Exploration & `FIRE_RESISTANT` (`5.2`)**:
   - `mod/src/main/java/com/aria/companion/protocol/TurnGameContextCapture.java`: Added optional trailing fields `currentBiomeDisplayName`, `currentStructureNames` (max 3, deduplicated, zero coordinates), `timeOfDay`, and `weather`, plus `withLocationContext(...)`, preserving all existing 16-arg and 19-arg constructors and `withPerceptions(...)`.
   - `mod/src/main/java/com/aria/companion/game/ExplorationObservationRecorder.java`: Extracted `LoadedStructureInfo` and `detectOccupiedStructuresAtLoadedPos(...)` reusing `checkStructurePresenceInLoadedStarts` (`structureHasPieceAt`, loaded chunks only, zero wall-hack).
   - `mod/src/main/java/com/aria/companion/game/SnapshotCapture.java`: Populated localized biome display name (reusing `ExplorationObservationRecorder.resolveLocalizedFallback`), occupied structures, `timeOfDay`, and `weather`; moved `DataComponents.FIRE_RESISTANT` out of `custom_effects` into `item_fire_immune` (`item_immune_to_fire_and_lava (dropped item only, not wearer Fire Resistance effect)`).
   - `mod/src/main/java/com/aria/companion/game/GenericObjectPerceptionCapture.java`: Updated tooltip `FIRE_RESISTANT` label to `item_immune_to_fire_and_lava (dropped item only, not wearer effect)`.
   - `mod/src/main/java/com/aria/companion/tools/DefaultTurnEvidenceProvider.java`: Emits single compact `当前所在：...` notice without coordinates, removed `GENERAL_MODPACK && NON_TARGETING` fallback in `shouldAttachExplorationObservations`, and excluded `ITEM_OBSERVED` from place summary notices.

3. **360° Nearby Entities, 20-Block Sight Reach & Nearby Targeting (`5.3`)**:
   - `mod/src/main/java/com/aria/companion/game/NearbyConeEntityCapture.java`: Expanded to 360° visible capture (`MAX_ENTITIES = 8`, `MAX_DISTANCE_BLOCKS = 20.0D`) sorted nearest-first then `entityId`, preserving loaded-chunk, block-LOS, invisible/spectator/exclusion, and per-entity occlusion checks, and populating `interactionHint` (`<= 96` chars, relative 8-way direction + rounded distance + safe vanilla color/variant without coordinates/UUIDs, reporting `"白色"` for sheared sheep).
   - `mod/src/main/java/com/aria/companion/game/GameEventCapture.java`: Captures `nearbyEntities` whenever `!entity` crosshair target and no pin and `!chunk_unloaded` (including `companion_self_excluded` and `block` hits).
   - `mod/src/main/java/com/aria/companion/game/SnapshotCapture.java` & `GenericObjectPerceptionCapture.java`: Raised `TARGET_REACH_BLOCKS` from `6.0D` to `20.0D`.
   - `mod/src/main/java/com/aria/companion/tools/ObjectTargetingResolver.java`: Distinguished nearby-entity queries (`旁边`, `附近`, `周围`, etc.) from direct sight, directing nearby questions cleanly to `nearby_entities_in_view` and removing `"准星"` wording from resolver notices.

4. **Structure/Spawner Ambient Triggers & Persistent `silentMode` (`5.4`)**:
   - `mod/src/main/java/com/aria/companion/game/AmbientObservationTracker.java` & `GameEventCapture.java`: Added `CATEGORY_STRUCTURE_OR_LANDMARK = "structure_or_landmark"`, `recordLoginBaselineStructures` (wired across login, dimension change, and respawn), `observeStructureEntryTracked`, periodic 3x3 loaded-chunk `BlockEntity` `onVisibleSpawnerTickTracked` (`<= 12.0D` + `COLLIDER` LOS, cooldown/hourly pre-check before chunk/BE iteration, `MAX_SPAWNER_LOS_CHECKS = 16` cap, zero block-break scanning overhead), `SpawnerBlock`/`TrialSpawnerBlock` interact/break support, session dedup (`struct|...`, `spawner|...`), and rollback on skipped emissions. Removed unused `AmbientReactionRequest` import in `GameEventCapture.java`.
   - `mod/src/main/java/com/aria/companion/bridge/SilentModeSettings.java` (new), `AriaBridgeService.java`, & `McRegistrationHooks.java`: Added atomic `<configDir>/aria-preferences.json` persistence (`{"silent_mode": true|false}`, default `false`, zero constructor/static I/O, returns `null` outside FML without creating `./config/`, zero client imports) wired only in `McRegistrationHooks.getOrCreateBridgeService()` while bare `AriaBridgeService` instances remain in-memory `false` with zero disk I/O.

5. **Verified Reply Action Delivery (`5.5`)**:
   - `mod/src/main/java/com/aria/companion/bridge/AriaBridgeService.java`: Executes authorized model-proposed `FOLLOW`, `STAY`, and `LOOK_AT_PLAYER` actions on the server thread before `onMoodChanged` / `applyCompanionCuesOnServerThread` / `onReplyReceived` / bubbles; claims single-delivery atomically at the top of the server-thread task before execution so safety timeouts never race with state mutation, guards against superseded turns (`turnDispatchSeq`), re-checks companion presence & dimension on the server thread for native turns, separates timeout vs `FAILED_UNAVAILABLE` player notices, and sets `reply.actionAppliedVerified = true` strictly on `ApplyOutcome.APPLIED`.

6. **Far-Teleport Visibility, Explicit Summon Landing & `/aria status` (`5.6`)**:
   - `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java`: Overrode `lerpTo` to snap immediately (`setPos`, `setRot`, `setOldPosAndRot()`, `super.lerpTo(..., 0)`) when jump `> 8` blocks (`distanceToSqr > 64.0D`) without client imports; added `stopRiding()` before teleport in `summonOrRecall` and `relocateSurvivingCompanion`; preserved `persistedMode` on `summonOrRecall`; kept `buildSafeLandingOffsets` / `findSafePositionNearSafe` for passive relocation and added `buildExplicitSummonOffsets` / `findSafeSummonPositionNear` preferring on-screen front-flank spots (`cosAngle` in `[0.60, 0.90]`) verified via non-chunk-loading `GenericObjectPerceptionCapture.clipLoadedBlocksOnly`.
   - `mod/src/main/java/com/aria/companion/game/GameEventCapture.java`: Added rounded companion coordinates and distance (or dimension) to local `/aria status` output when present.

## 3. Test Changes
- **Updated**:
  - `mod/src/test/java/com/aria/companion/game/ObjectPerceptionTest.java`: Loaded chunk `(1, 0)` during steps 1–3 and unloaded before step 4 for 20-block reach.
  - `mod/src/test/java/com/aria/companion/game/Wave3BPerceptionAndAmbientGameUnitTest.java`: Updated nearby entity unit test to 360° / `20.0D` / `MAX_ENTITIES == 8` / `interactionHint` / per-entity occlusion.
  - `mod/src/gametest/java/com/aria/companion/gametest/Wave3BAmbientPresenceAndConeGameTests.java`: Updated `wave3b_05` GameTest to 360° / `20.0D` / `MAX_ENTITIES == 8` / `interactionHint`.
  - `mod/src/gametest/java/com/aria/companion/gametest/AriaCompanionBehaviorGameTests.java`: Approved 1-line assertion update at line 301 in `g02SafeLandingBoundariesAndUnloadedChunkSafety` (`actualDx > 0 && actualDz != 0` for front-flank `summonOrRecall` priority; `findSafePositionNearSafe` tests untouched).
  - `mod/src/test/java/com/aria/companion/tools/Wave3BPinnedEvidenceTest.java`: Updated line 596 assertion to `"当前视线近距射线"`.
- **Added**:
  - `mod/src/test/java/com/aria/companion/bridge/SilentModeSettingsTest.java` (4 tests)
  - `mod/src/test/java/com/aria/companion/bridge/Wave3CBridgeAndActionVerificationTest.java` (3 tests)
  - `mod/src/test/java/com/aria/companion/tools/Wave3CSubjectAndLocationEvidenceTest.java` (5 tests)
  - `mod/src/test/java/com/aria/companion/game/Wave3CPerceptionAndSummonUnitTest.java` (8 tests)
  - `mod/src/gametest/java/com/aria/companion/gametest/Wave3CPerceptionEvidenceSummonGameTests.java` (4 GameTests: `wave3c_01`–`wave3c_04`, forcing chunk rings + awaiting `isPositionEntityTicking` in `wave3c_02`)

## 4. Verification Results (Offline Java 21, Post-Final Edit)
Command:
```bash
unset ARIA_W3_CONTINUITY_STRICT ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY
cd mod
rm -rf run-gametest/world run-gametest/config/aria-preferences.json
./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --rerun-tasks && \
./gradlew runGameTestServer --offline --no-daemon --no-build-cache && \
rm -rf run-gametest/world run-gametest/config/aria-preferences.json && \
./gradlew runGameTestServer --offline --no-daemon --no-build-cache
```
- **Toolchain (`verifyJavaToolchain`)**: Passed (Java `21.0.13.1+2-LTS` for Gradle, javac, test, and `runGameTestServer`; NeoForge `21.1.268` / MC `1.21.1`).
- **JUnit (`test`)**: **1,110 passed, 3 skipped, 0 failures, 0 errors** across **104 suites** (skipped: `ExternalKnowledgeLiveSmokeTest.liveAcceptanceSuite4aThrough4f`, `DPlanningLiveModelEvalExportTest.exportLiveModelDPlanningRunIfOptedIn`, `W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn`).
- **Build & JAR Audit (`build`)**: `aria-neoforge-1.21.1-0.1.0.jar` (`2,306,798` bytes, `605` classes), all classfiles major version `65` (Java 21); zero test/gametest/nested-JAR/credential entries; zero common-side client references in all edited/added non-client classes (including `SilentModeSettings` and `AriaCompanionEntity`).
- **Cold-World NeoForge GameTest (`runGameTestServer`, 2 consecutive cold runs)**:
  - **Run #1**: **69/69 required GameTests passed in `19.30 s`** (`0` failures); `[HBENCH_MAIN_05] OK: passiveHits=0, positiveControlHits=1, bodyBytes=10805`; `[HBENCH_MAIN_02] OK: turnBlockP95=0.3822ms, tickMovingP95=0.007ms, breakP95=0.0094ms, containerOpenP95=0.1106ms`
  - **Run #2**: **69/69 required GameTests passed in `19.65 s`** (`0` failures); `[HBENCH_MAIN_05] OK: passiveHits=0, positiveControlHits=1, bodyBytes=10805`; `[HBENCH_MAIN_02] OK: turnBlockP95=0.3951ms, tickMovingP95=0.0111ms, breakP95=0.0077ms, containerOpenP95=0.1156ms`

## 5. Evidence Scope & Remaining Follow-Ups
- **Automated unit & headless NeoForge GameTest**: Verified server-side `lerpTo` >8-block snap vs <=8-block smooth delegation semantics, `stopRiding()`, front-flank LOS landing, `SilentModeSettings` persistence, action verification, 360° nearby capture, structure/spawner ambient triggers, location context, and subject extraction locally/loopback without cloud API keys.
- **Pending owner manual verification**: Graphical-client visual rendering of the same-dimension far-teleport `lerpTo` snap fix and live cloud-model multi-turn responses/tone await owner graphical playtesting (not tested headless).
- **Retained existing contract**: `AriaCompanionEntity.summonOrRecall` preserves `persistedMode` on the companion (consistent with `AriaCompanionBehaviorGameTests`).
- **Standalone branch note**: `NativeTurnRequest.MAX_NEARBY_ENTITIES_IN_VIEW` stays at `5` on this standalone branch (owned by Team A+C); `NearbyConeEntityCapture.MAX_ENTITIES` is `8`.
