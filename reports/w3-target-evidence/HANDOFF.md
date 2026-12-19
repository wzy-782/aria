# Team B Handoff — Truthful Targeting & Companion Self-Exclusion (`b-perception/clean-target-evidence`)

## 1. Metadata & Scope Boundaries

- **Team**: Team B (Coordinator + `perception-worker` + `target-qa`)
- **Repository**: `https://github.com/wzy-782/aria`
- **Isolated Workspace**: `/home/wangziyi_google_com/B-TargetEvidence/repo` (`/home/wangziyi_google_com/aria` and other teams' workspaces untouched)
- **Approved Base (`origin/main`)**: `9ab52bcc3a4366ea6175269cf7a400a836480fb5` (PR #26)
- **Branch**: `b-perception/clean-target-evidence`
- **Target Minecraft / Loader / JDK**: Minecraft `1.21.1` / NeoForge `21.1.268` / Java `21` (`21.0.13.1+2-LTS`)

### Strictly Allowlisted Files Modified / Added

Production (`mod/src/main/java/com/aria/companion/game/`):
- `TargetEntityExclusion.java` *(new shared game-only exclusion & ray-occlusion helper)*
- `SnapshotCapture.java`
- `GenericObjectPerceptionCapture.java`
- `ExplorationObservationRecorder.java`

Tests & Reports:
- `mod/src/test/java/com/aria/companion/game/W3TargetExclusionTest.java` *(new JUnit 5 suite, 4 tests)*
- `mod/src/gametest/java/com/aria/companion/gametest/W3TargetExclusionGameTests.java` *(new 22-mod headless NeoForge GameTest suite, 4 tests)*
- `reports/w3-target-evidence/HANDOFF.md` *(this report)*

Untouched per ownership boundary: `protocol/**`, `tools/**`, `inventory/**`, `providers/**`, `planning/**`, `runtime/**`, `bridge/**`, `client/**`, `AriaCompanionEntity.java`, `GameEventCapture.java`, `McRegistrationHooks.java`, `AriaExplorationSavedData.java`, existing test suites, `build.gradle`, root `STATUS.md`, and tracked generated `reports/gametest/` / `reports/a-planning/run/`.

---

## 2. Before / After Evidence & Root Causes Fixed

### 2.1 Pre-Edit PR #26 Baseline (`9ab52bc`)
- Full JUnit suite: `81` classes, `771` total tests — `769` passed, `0` failed, `0` errors, `2` opt-in skipped (`ExternalKnowledgeLiveSmokeTest.liveAcceptanceSuite4aThrough4f(Path)`, `DPlanningLiveModelEvalExportTest.exportLiveModelDPlanningRunIfOptedIn()`).
- Headless 22-mod `runGameTestServer` (15 third-party JARs in `mod/.gametest_mods/` verified against `reports/gametest/mod_inventory.json`): `46/46` required GameTests passed in `14.02 s`.

### 2.2 Stage 1 Failing Companion Test Reproduction (Before Production Edits)
- `W3TargetExclusionTest` against unmodified `9ab52bc`: **`2 tests completed, 2 failed`** (exit 1):
  - `companionAndPlayerAreExcludedFromDirectEntityPerception`: `AriaCompanionEntity` (`aria:companion`) returned `PerceivedObjectKind.ENTITY` (`aria:companion`) instead of `UNKNOWN`.
  - `companionAndPlayerAreExcludedFromCrosshairRaycast`: crosshair raycast onto `AriaCompanionEntity` returned `ENTITY` (`aria:companion`).
- Headless 22-mod `runGameTestServer` against unmodified `9ab52bc`: **`47 GAME TESTS COMPLETE IN 14.28 s -> 1 required tests failed`** (`w3_01...`, exit 1):
  - `AriaCompanionEntity` (`aria:companion`) and second `ServerPlayer` (`minecraft:player`) leaked into `GenericObjectPerceptionCapture.captureTargetedEntity`, `captureCrosshairTarget`, `SnapshotCapture.captureTurnContextOnServerThread`, legacy `WorldSnapshot.target`, `WorldSnapshot.nearbySummary.nearbyEntities`, `ExplorationObservationRecorder`, and `AriaExplorationSavedData`.

### 2.3 Root Causes & Production Fixes

1. **Identity-based companion & player exclusion (`TargetEntityExclusion`)**:
   - Excludes `AriaCompanionEntity` (covering all appearances `ARIA`, `EMBER`, `LYRA`), bound `AriaEntities.ARIA_COMPANION`, registry ID `"aria:companion"`, `Player` (including custom `Player` subclasses regardless of overridden `EntityType`), and `"minecraft:player"` (`companion_self_excluded` / `player_target_excluded`).
   - Never checks display names or custom names: mobs named `"Aria"` remain `ENTITY` (`minecraft:zombie`), items/blocks such as `"Ember Lantern"` remain valid, and unseen namespaces remain valid.
2. **Foreground occlusion, `dist == 0.0`, ambiguity & unloaded chunk boundary (`TargetEntityExclusion.resolveEntityAlongRay`, `SnapshotCapture`, `GenericObjectPerceptionCapture`)**:
   - Replaced `ProjectileUtil.getEntityHitResult` across all three game target raycast paths (`SnapshotCapture.captureTurnContextOnServerThread`, `SnapshotCapture.captureTarget`, `GenericObjectPerceptionCapture.captureCrosshairTarget`).
   - If an excluded companion or player is inside the nearest distance band (`[minDist, minDist + 0.05]`), the ray returns `EXCLUDED_COMPANION` (`companion_self_excluded`) or `EXCLUDED_PLAYER` (`player_target_excluded`) without falling through to a hidden zombie, block, or unopened loot container behind it.
   - Fixes vanilla `ProjectileUtil`'s `d0 == 0.0` overwrite bug when `eyePos` lies inside an entity bounding box.
   - Two or more distinct non-excluded entities overlapping within `0.05` blocks return `AMBIGUOUS` (`target_ray_ambiguous`) deterministically instead of choosing arbitrarily by chunk iteration order.
   - `clipLoadedBlocksOnly` in both `SnapshotCapture` and `GenericObjectPerceptionCapture` now clips unloaded/out-of-bounds blocks via `new AABB(pos).clip(eyePos, endPos)` (stopping at the entry face rather than `endPos`/block center), and both `SnapshotCapture` target methods clamp `maxEntityDistSqr` when `hitUnloaded[0]` is set so entities behind unloaded boundaries are never exposed and `getChunk` is never invoked.
3. **Owner companion status & legacy `captureTarget` sanitization (`SnapshotCapture`)**:
   - `SnapshotCapture.captureNearbySummary` filters excluded companions/players from `nearby.nearbyEntities` while preserving intentional owner-specific `nearby.companionPresent`, `nearby.companionMode`, and `nearby.companionDistance`.
   - `SnapshotCapture.captureTarget` now uses canonical `entity.getType().getDescription().getString()` for entity display names (matching `captureTurnContextOnServerThread`).
4. **Observation recording & non-destructive legacy hydration (`ExplorationObservationRecorder`)**:
   - Replaced obsolete `"aria:aria_companion"` checks at lines `350`, `445`, and `638` across `recordEntityEncounter`, `recordTurnContextPerception`, `recordPerceivedObject`, and `emitObservation`.
   - Updated `hydratePlayerFromSavedData` (plus package-private `hydrateFilteredObservations`) to filter persisted `ENTITY_ENCOUNTERED` entries matching `"aria:companion"`, obsolete `"aria:aria_companion"`, and `"minecraft:player"` when hydrating `SaveScopedExplorationService` / `ExplorationObservationPort`, without modifying, migrating, or deleting `AriaExplorationSavedData` on disk.

---

## 3. Exact Verification Commands & Results (Post-Final-Edit)

All commands executed inside `/home/wangziyi_google_com/B-TargetEvidence/repo/mod` with Java 21 (`JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21`), all live-eval/API-key env vars unset (`ARIA_LIVE_EVAL`, `ARIA_LLM_API_KEY`, `ARIA_EXTERNAL_LIVE_SMOKE`, `ARIA_UPDATE_GOLDENS`, `OPENAI_API_KEY`, `DEEPSEEK_API_KEY`), and isolated fixture mods (`15/15` SHA-256 hashes matched against `reports/gametest/mod_inventory.json`).

1. **Full JUnit + Mod JAR Build**:
   ```bash
   unset ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_EXTERNAL_LIVE_SMOKE ARIA_UPDATE_GOLDENS OPENAI_API_KEY DEEPSEEK_API_KEY
   cd mod && JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 ./gradlew verifyJavaToolchain test build --no-daemon --no-build-cache --offline --console=plain
   ```
   - **Result**: `BUILD SUCCESSFUL` (`82` test classes, `775` total tests: **`773` passed**, `0` failed, `0` errors, `2` opt-in skipped: `ExternalKnowledgeLiveSmokeTest.liveAcceptanceSuite4aThrough4f(Path)`, `DPlanningLiveModelEvalExportTest.exportLiveModelDPlanningRunIfOptedIn()`).
   - `W3TargetExclusionTest`: **`4/4` passed** (`0` failures, `0` errors, `0` skipped).

2. **Full 22-Mod Headless NeoForge GameTest Server**:
   ```bash
   cd mod && JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 ./gradlew runGameTestServer --no-daemon --no-build-cache --offline --console=plain
   ```
   - **Result**: `BUILD SUCCESSFUL` (`50 GAME TESTS COMPLETE IN 13.72 s` -> **`50/50` passed**, including new `w3_01CompanionAppearancesAndPlayerExcludedAcrossCaptureAndNearby`, `w3_02OcclusionAmbiguityAndUnloadedChunkBoundary`, `w3_03TurnEvidenceWireSerializationAndHeldItemFallback` with `farmersdelight:iron_knife`, `w3_04ExplorationRecorderDedupNegativeControlsAndLegacySavedDataHydration`).

3. **Built JAR Audit (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`)**:
   - Size: `1,957,528` bytes; SHA-256: `a0559bae4735eb466b33c13828db9be3e34f4686b8b2495d5ad7bd73578771bb`; `575` entries / `542` `.class` files.
   - Bytecode versions (`javap -v`): `['major version: 65']` (100% Java 21).
   - Test/GameTest leaks: `0`; nested third-party JARs: `0`; secret/token patterns: `0`; `net.minecraft.client.` references in non-client classes: `0`.

---

## 4. Negative Controls & Verification Evidence Separation

- **Unit & Stub-Level (`W3TargetExclusionTest`, clearly synthetic fixtures)**:
  - Synthetic invented namespace entity `unseen_lore:astral_hound` verified with `INFERRED` ownership and valid `ENTITY` perception (evidence-boundary check only; NOT claimed as a real loaded mod test).
  - Synthetic custom `Player` subclass (`fake_mod:custom_player`), synthetic item `w3_test:ember_lantern`, custom-named `Zombie("Aria")` (still `minecraft:zombie`), eye-inside-companion (`dist == 0.0`), tie ambiguity (`0.02` offset in both iteration orders), unloaded chunk boundary (`chunkCallsBefore == chunkCallsAfter`), legacy `aria:aria_companion` hydration, and held-item fallback (`ObjectTargetingResolver` + `DefaultTurnEvidenceProvider`).
- **Simulated Loopback HTTP (`W3TargetExclusionGameTests.w3_03`)**:
  - `OpenAiCompatibleCloudProvider` against `127.0.0.1` mock server verified outbound JSON stays within byte caps, emits zero `perceived_objects` when empty-handed & companion-occluded, leaks zero `aria:companion` or hidden `minecraft:zombie`, and cleanly falls back to real held modded item `farmersdelight:iron_knife` for EN + ZH queries.
- **Headless 22-Mod NeoForge Server (`W3TargetExclusionGameTests.w3_01`–`w3_04`)**:
  - Verified live `AriaCompanionEntity` across `ARIA`/`EMBER`/`LYRA`, live second `ServerPlayer`, live companion blocking `Zombie` & unopened `SimpleDungeon` loot chest, `Zombie` before stone wall vs wall before `Zombie`, overlapping `Zombie` + `Skeleton` tie, real unloaded chunk boundary (`getChunkNow == null` before & after), real modded `artifacts:umbrella` / `farmersdelight:iron_knife` observation capture, dedup, and non-destructive `AriaExplorationSavedData` hydration of legacy `aria:aria_companion`.
- **Explicitly Unverified by This Batch**:
  - Interactive graphical Minecraft client rendering, real player crosshair HUD / frame pacing, and live remote cloud model inference.

---

## 5. Fixed Repros, Known Limits & Track 4 Reconciliation Notes

### Fixed on `b-perception/clean-target-evidence`
- Crosshair / direct / turn-context / legacy-snapshot exposure of `AriaCompanionEntity` (`aria:companion`, all 3 appearances) and `Player` / `Player` subclasses as targets or exploration discoveries.
- Foreground companion/player ray fall-through revealing hidden hostile mobs or unopened loot chests behind them (including `dist == 0.0` overlap).
- Arbitrary chunk-order winner on overlapping equal-distance entity rays (`<= 0.05` blocks) -> deterministic `target_ray_ambiguous`.
- Unbounded `endPos` fallback on unloaded chunk ray boundaries in `SnapshotCapture.clipLoadedBlocksOnly`.
- Obsolete `"aria:aria_companion"` string checks and un-filtered hydration of legacy persisted `aria:aria_companion` records in `ExplorationObservationRecorder`.

### Known Limits & Track 4 Reconciliation (Old-Pin A vs New-Target B)
1. **Track 4 Pin Protocol Reconciliation (A+C unmerged branch, last seen `363e8828`, NOT in `9ab52bc`)**:
   - Once A+C's immutable pin protocol merges into `main`, Track 4 should ensure Subject Pinning treats Team B's updated game-data source exclusions (`targetKind="none"`, `targetedObjectPerception=UNKNOWN("companion_self_excluded" | "player_target_excluded" | "target_ray_ambiguous")`) as non-pinnable and invalidates/does not re-bind prior pins onto excluded companion/player IDs or fall-through targets.
2. **Frozen Downstream Tools Scope (`tools/**`)**:
   - `ObjectTargetingResolver` and `DefaultTurnEvidenceProvider` were not modified per strict allowlist; existing deictic resolution (`"What is this?"`, `"这是什么？"`, `"What am I looking at?"`) and held-item fallback work cleanly on Team B's updated `TurnGameContextCapture`. Any separate query-analyzer extensions (such as standalone `"这个生物危险吗？"`) remain downstream outside Team B's allowlist.
3. **Ray Entity Pickability Semantics**:
   - `TargetEntityExclusion.resolveEntityAlongRay` evaluates non-spectator `isPickable()` entities identically to vanilla entity picking boundaries (`TARGET_REACH_BLOCKS = 6.0D`, `TIE_TOLERANCE_BLOCKS = 0.05D`), rather than scanning non-pickable/spectator entities.
