# Wave 3C — Perception, Location Evidence, Bridge Verification & Companion Summon Handoff

## 1. Branch & Baseline
- **Branch**: `b-g/wave3c-perception-evidence-summon`
- **Base (`origin/main`)**: `d8cbd1d164293a3a007dc0beeb96976848104242`
- **Fixture Inventory**: 22 loaded mods (15 fixture JAR SHA-256 hashes verified against `reports/gametest/mod_inventory.json`)

## 2. Summary of Production Changes
1. **Subject Extraction & Held-Item Fallback (`5.1`)**:
   - `mod/src/main/java/com/aria/companion/tools/QuestionAnalysis.java`: Added `boolean hasHandAnchor` while preserving the backward-compatible 4-arg constructor.
   - `mod/src/main/java/com/aria/companion/tools/QuestionAnalyzer.java`: Updated `probeKnownItemOrSingular` (`matchesRegisteredItem`) to return `""` instead of `candidate` when `knowledgePort != null` finds no quality registered match; added generic Chinese item nouns/deictics (`物品`, `装备`, `防具`, `武器`, `工具`, `道具`, `物件`, `玩意`, `衣服`, `这件`, `这把`, `这套`, `是啥`, `啥`) and `HELD_ITEM` matching (`我拿的是啥`, `我拿着啥`, `手里拿的啥`); isolated multi-clause `hasHandAnchor` prompts so strong explicit subjects override `mainHand` while generic hand-anchored nouns fall back cleanly.
   - `mod/src/main/java/com/aria/companion/tools/DefaultTurnEvidenceProvider.java`: Added `hasHandAnchor` resolution in `resolveSubjectQuery` / `resolveSubjectQueryQuiet`, stopped blind `mainHand`/`targetId` fallback on non-deictic or location/nearby `GENERAL_MODPACK` queries, filtered `resolveItemCount`'s `matchedItems` by `selectCountTargetIds`, softened the missing-recipe notice, and added `!indexReady()` notices.

2. **Current Location vs Historical Exploration & `FIRE_RESISTANT` (`5.2`)**:
   - `mod/src/main/java/com/aria/companion/protocol/TurnGameContextCapture.java`: Added optional trailing fields `currentBiomeDisplayName`, `currentStructureNames` (max 3, deduplicated, zero coordinates), `timeOfDay`, and `weather`, plus `withLocationContext(...)`, preserving all existing 16-arg and 19-arg constructors and `withPerceptions(...)`.
   - `mod/src/main/java/com/aria/companion/game/ExplorationObservationRecorder.java`: Extracted `LoadedStructureInfo` and `detectOccupiedStructuresAtLoadedPos(...)` reusing `checkStructurePresenceInLoadedStarts` (`structureHasPieceAt`, loaded chunks only, zero wall-hack).
   - `mod/src/main/java/com/aria/companion/game/SnapshotCapture.java`: Populated localized biome display name, occupied structures, `timeOfDay`, and `weather`; moved `DataComponents.FIRE_RESISTANT` out of `custom_effects` into `item_fire_immune` (`item_immune_to_fire_and_lava (dropped item only, not wearer Fire Resistance effect)`).
   - `mod/src/main/java/com/aria/companion/game/GenericObjectPerceptionCapture.java`: Updated tooltip `FIRE_RESISTANT` label to `item_immune_to_fire_and_lava (dropped item only, not wearer effect)`.
   - `mod/src/main/java/com/aria/companion/tools/DefaultTurnEvidenceProvider.java`: Emits single compact `当前所在：...` notice without coordinates, removed `GENERAL_MODPACK && NON_TARGETING` fallback in `shouldAttachExplorationObservations`, and excluded `ITEM_OBSERVED` from place summary notices.

3. **360° Nearby Entities, 20-Block Sight Reach & Nearby Targeting (`5.3`)**:
   - `mod/src/main/java/com/aria/companion/game/NearbyConeEntityCapture.java`: Expanded to 360° visible capture (`MAX_ENTITIES = 8`, `MAX_DISTANCE_BLOCKS = 20.0D`) sorted nearest-first then `entityId`, preserving loaded-chunk, block-LOS, invisible/spectator/exclusion, and per-entity occlusion checks, and populating `interactionHint` (`<= 96` chars, relative 8-way direction + rounded distance + safe vanilla color/variant without coordinates/UUIDs).
   - `mod/src/main/java/com/aria/companion/game/GameEventCapture.java`: Captures `nearbyEntities` whenever `!entity` crosshair target and no pin and `!chunk_unloaded` (including `companion_self_excluded` and `block` hits).
   - `mod/src/main/java/com/aria/companion/game/SnapshotCapture.java` & `GenericObjectPerceptionCapture.java`: Raised `TARGET_REACH_BLOCKS` from `6.0D` to `20.0D`.
   - `mod/src/main/java/com/aria/companion/tools/ObjectTargetingResolver.java`: Distinguished nearby-entity queries (`旁边`, `附近`, `周围`, etc.) from direct sight, directing nearby questions cleanly to `nearby_entities_in_view` and removing `"准星"` wording from resolver notices.

4. **Structure/Spawner Ambient Triggers & Persistent `silentMode` (`5.4`)**:
   - `mod/src/main/java/com/aria/companion/game/AmbientObservationTracker.java` & `GameEventCapture.java`: Added `CATEGORY_STRUCTURE_OR_LANDMARK = "structure_or_landmark"`, `recordLoginBaselineStructures` (wired across login, dimension change, and respawn), `observeStructureEntryTracked`, periodic 3x3 loaded-chunk `BlockEntity` `onVisibleSpawnerTickTracked` (`<= 12.0D` + `COLLIDER` LOS, zero block-break scanning overhead), `SpawnerBlock`/`TrialSpawnerBlock` interact/break support, session dedup (`struct|...`, `spawner|...`), and rollback on skipped emissions. Removed unused `AmbientReactionRequest` import in `GameEventCapture.java`.
   - `mod/src/main/java/com/aria/companion/bridge/SilentModeSettings.java` (new), `AriaBridgeService.java`, & `McRegistrationHooks.java`: Added atomic `<configDir>/aria-preferences.json` persistence (`{"silent_mode": true|false}`, default `false`, zero constructor/static I/O, zero client imports) wired only in `McRegistrationHooks.getOrCreateBridgeService()` while bare `AriaBridgeService` instances remain in-memory `false` with zero disk I/O.

5. **Verified Reply Action Delivery (`5.5`)**:
   - `mod/src/main/java/com/aria/companion/bridge/AriaBridgeService.java`: Executes authorized model-proposed `FOLLOW`, `STAY`, and `LOOK_AT_PLAYER` actions on the server thread before `onMoodChanged` / `applyCompanionCuesOnServerThread` / `onReplyReceived` / bubbles, setting `reply.actionAppliedVerified = true` strictly on `ApplyOutcome.APPLIED` and downgrading unapplied/stale/unauthorized actions to `NONE` with single-delivery guarantee.

6. **Far-Teleport Visibility, Explicit Summon Landing & `/aria status` (`5.6`)**:
   - `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java`: Overrode `lerpTo` to snap immediately (`setPos`, `setRot`, `setOldPosAndRot()`, `super.lerpTo(..., 0)`) when jump `> 8` blocks (`distanceToSqr > 64.0D`) without client imports; added `stopRiding()` before teleport in `summonOrRecall` and `relocateSurvivingCompanion`; preserved `persistedMode` on `summonOrRecall`; kept `buildSafeLandingOffsets` / `findSafePositionNearSafe` for passive relocation and added `buildExplicitSummonOffsets` / `findSafeSummonPositionNear` preferring LOS-clear front-flank spots first.
   - `mod/src/main/java/com/aria/companion/game/GameEventCapture.java`: Added rounded companion coordinates and distance (or dimension) to local `/aria status` output when present.

## 3. Test Changes
- **Updated**:
  - `mod/src/test/java/com/aria/companion/game/ObjectPerceptionTest.java`: Loaded chunk `(1, 0)` during steps 1–3 and unloaded before step 4 for 20-block reach.
  - `mod/src/test/java/com/aria/companion/game/Wave3BPerceptionAndAmbientGameUnitTest.java`: Updated nearby entity unit test to 360° / `20.0D` / `MAX_ENTITIES == 8` / `interactionHint` / per-entity occlusion.
  - `mod/src/gametest/java/com/aria/companion/gametest/Wave3BAmbientPresenceAndConeGameTests.java`: Updated `wave3b_05` GameTest to 360° / `20.0D` / `MAX_ENTITIES == 8` / `interactionHint`.
  - `mod/src/gametest/java/com/aria/companion/gametest/AriaCompanionBehaviorGameTests.java`: Approved 1-line assertion update at line 301 in `g02SafeLandingBoundariesAndUnloadedChunkSafety` (`actualDx > 0` for front-flank `summonOrRecall` priority; `findSafePositionNearSafe` tests untouched).
- **Added**:
  - `mod/src/test/java/com/aria/companion/bridge/SilentModeSettingsTest.java` (4 tests)
  - `mod/src/test/java/com/aria/companion/bridge/Wave3CBridgeAndActionVerificationTest.java` (2 tests)
  - `mod/src/test/java/com/aria/companion/tools/Wave3CSubjectAndLocationEvidenceTest.java` (4 tests)
  - `mod/src/test/java/com/aria/companion/game/Wave3CPerceptionAndSummonUnitTest.java` (5 tests)
  - `mod/src/gametest/java/com/aria/companion/gametest/Wave3CPerceptionEvidenceSummonGameTests.java` (4 GameTests: `wave3c_01`–`wave3c_04`)

## 4. Verification Results (Offline Java 21, Post-Final Edit)
Command:
```bash
unset ARIA_W3_CONTINUITY_STRICT ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY
cd mod
rm -rf run-gametest/world
./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --rerun-tasks && ./gradlew runGameTestServer --offline --no-daemon --no-build-cache
```
- **Toolchain (`verifyJavaToolchain`)**: Passed (Java `21.0.13.1+2-LTS` for Gradle, javac, test, and `runGameTestServer`; NeoForge `21.1.268` / MC `1.21.1`).
- **JUnit (`test`)**: **1,105 passed, 3 skipped, 0 failures, 0 errors** across **104 suites** (skipped: `ExternalKnowledgeLiveSmokeTest.liveAcceptanceSuite4aThrough4f`, `DPlanningLiveModelEvalExportTest.exportLiveModelDPlanningRunIfOptedIn`, `W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn`).
- **Build & JAR Audit (`build`)**: `aria-neoforge-1.21.1-0.1.0.jar` (`2,305,490` bytes, `605` classes), all classfiles major version `65` (Java 21); zero test/gametest/nested-JAR/credential entries; zero common-side client references in all edited/added non-client classes (including `SilentModeSettings` and `AriaCompanionEntity`).
- **Cold-World NeoForge GameTest (`runGameTestServer`)**: **69/69 required GameTests passed in `19.35 s`** (`0` failures).
  - `[HBENCH_MAIN_05] OK: passiveHits=0, positiveControlHits=1, bodyBytes=10805`
  - `[HBENCH_MAIN_02] OK: turnBlockP95=0.4206ms, tickMovingP95=0.0145ms, breakP95=0.0077ms, containerOpenP95=0.0918ms`
  - `[ARIA_J3_2_T1_GAMETEST] Audit OK: recipes=4947 (supported=2867, partial=1946, unsupported=134)`

## 5. Evidence Scope & Remaining Follow-Ups
- **Automated unit & headless NeoForge GameTest**: Verified server-side `lerpTo` >8-block snap vs <=8-block smooth delegation semantics, `stopRiding()`, front-flank LOS landing, `SilentModeSettings` persistence, action verification, 360° nearby capture, structure/spawner ambient triggers, location context, and subject extraction locally/loopback without cloud API keys.
- **Pending owner manual verification**: Graphical-client visual rendering of the same-dimension far-teleport `lerpTo` snap fix and live cloud-model multi-turn responses/tone await owner graphical playtesting (not tested headless).
- **Retained existing contract**: `AriaCompanionEntity.summonOrRecall` preserves `persistedMode` on the companion (consistent with `AriaCompanionBehaviorGameTests`).
- **Standalone branch note**: `NativeTurnRequest.MAX_NEARBY_ENTITIES_IN_VIEW` stays at `5` on this standalone branch (owned by Team A+C); `NearbyConeEntityCapture.MAX_ENTITIES` is `8`.
