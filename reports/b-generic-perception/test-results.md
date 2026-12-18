# Team B — Generic Perception Verification & Test Results

> Environment: Minecraft `1.21.1`, NeoForge `21.1.268`, Temurin JDK `21.0.13.1+2-LTS`, pure Java runtime (`env -u ARIA_LLM_API_KEY`, zero live cloud API keys or paid credentials).

---

## Wave 3 Addition (`b-compatibility/perception-wire-serialization`, off `origin/main @ 3fce5815`)

- **Command (Unit + Build + Headless 22-Mod GameTestServer, `--rerun-tasks`)**:
  ```bash
  cd /home/wangziyi_google_com/B-Wave3/repo/mod && flock -x /home/wangziyi_google_com/B-Wave3/repo/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 ./gradlew verifyJavaToolchain test build runGameTestServer --rerun-tasks --console=plain --no-daemon
  ```
- **Baseline Reproduced Before Wave 3 Edits**: `61` classes, `553` JUnit tests (`552` passed, `0` failed, `0` errors, `1` skipped: `DPlanningLiveModelEvalExportTest.exportLiveModelDPlanningRunIfOptedIn`), `30/30` GameTests (`8.222 s`).
- **Post-Wave-3 Full JUnit Suite (`63` classes, `24.989 s`)**: **`571` total tests — `570` passed, `0` failures, `0` errors, `1` opt-in live-model skipped (`DPlanningLiveModelEvalExportTest.exportLiveModelDPlanningRunIfOptedIn()`)**:
  - `KnowledgeEvidenceSerializerTest` (NEW): `11/11` passed (`0` failures, `0` skipped)
  - `Wave3PerceptionWireSerializationTest` (NEW, loopback `127.0.0.1` Mock HTTP): `7/7` passed (`0` failures, `0` skipped)
  - `OpenAiCompatibleCloudProviderGoldenTest`: `10/10` passed (only `case1_ordinary_rich_knowledge.request.json`, `case5_tool_round1_requests.request.json`, `case5_tool_round2_proposed_routes.request.json` updated strictly inside `knowledge_evidence`; `0` `.response.json` changes)
  - `OpenAiCompatibleCloudProviderTest`: `19/19` passed
  - `GenericPerceptionBlackBoxTest`: `20/20` passed
  - `ObjectPerceptionTest`: `8/8` passed; `ObjectTargetingResolverTest`: `6/6` passed
- **Post-Wave-3 Real 22-Mod Headless `GameTestServer`**:
  - **31/31 GameTests passed in `8.012 s`** (`All 31 required tests passed :)`, including new `BGenericPerceptionGameTests.b06Wave3RealModdedPerceptionAndCreatureWireSerialization` verifying Farmer's Delight / Artifacts items & cooking block, live aggressive `Zombie`, live angry `Wolf`, exploration landmark wire output without coords/timestamps/UUIDs, and `<= 18,432` B / `<= MAX_REQUEST_BYTES`).
  - Restored auto-updated `reports/gametest/` and `reports/a-planning/run/` cleanly via `git checkout --` after verification.
- **Wave 3 JAR Audit (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`)**:
  - `1,459,275` bytes, `426` entries, SHA-256 `6562f708c82e846afaea8647a45c44dd7fa2b6bbf7f1357bef78a47cfa520c29`.
  - `javap -v` confirms all `395` compiled `com/aria/companion/*.class` files use `major version: 65` (Java 21).
  - Zero test/GameTest classes (`LEAKS=[]`), zero third-party mod packages, same `net.minecraft.client.*` references as `origin/main` (zero client imports in `KnowledgeEvidenceSerializer.java`).

---

## Historical Wave 2 Archive (`b-compatibility/generic-perception`)

## 1. Unit Tests (Pure Java + NeoForge Registry Unit Harness)

Command run (with Gradle swarm lock and `--rerun-tasks`):
```bash
cd /home/wangziyi_google_com/aria/mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --console=plain --no-daemon
```
Observed post-final-edit full suite summary (`mod/build/test-results/test/TEST-*.xml`, 39 test classes): **352 tests, 0 failures, 0 errors, 0 skipped** (`17.711s` aggregate suite time).

| Suite / Class | Tests | Failures | Errors | Skipped | Focus |
| --- | ---: | ---: | ---: | ---: | --- |
| `ProcessHeatingRegressionTest` | 4 | 0 | 0 | 0 | `BUG-ME-001` conservative heating (`UNKNOWN`, unrecognized, `HEATED`, `SUPERHEATED`, mixed heat) |
| `InstalledModAndLookupDescriptorTest` | 4 | 0 | 0 | 0 | Pure-Java isolation (`tools/`), NeoForge `ModList` / fallback capture, multi-namespace & `c:*` ambiguity, Team F URL & privacy scrubbing |
| `ObjectPerceptionTest` | 8 | 0 | 0 | 0 | Vanilla & synthetic item/block/entity perception, unloaded-chunk guard, unopened loot guard, aggression state separation, canonical registry name enforcement vs anvil/name-tag custom names |
| `ObjectTargetingResolverTest` | 6 | 0 | 0 | 0 | EN/ZH `HAND_ONLY`, `SIGHT_ONLY`, `AMBIGUOUS_DEICTIC`, empty crosshair, kind mismatch, `BUG-GP-001` entity aggression phrasing, `HeldItemSnapshot` canonical name normalization |
| `SaveScopedExplorationServiceTest` | 8 | 0 | 0 | 0 | Pure-Java storage (`inventory/`), `(saveId, playerUuid)` isolation, dedup/recency, `<=256` bounded priority eviction, zero coords, SavedData NBT hydration |
| Remaining 27 existing unit/runtime/provider classes | 209 | 0 | 0 | 0 | Protocol, visibility policy, cloud provider, bridge runtime, codec/machine interpreters, inventory awareness |

---

## 2. Integration & Black-Box Tests (Local `127.0.0.1` Mock HTTP Server)

| Suite / Class | Tests | Failures | Errors | Skipped | Focus |
| --- | ---: | ---: | ---: | ---: | --- |
| `GenericPerceptionBlackBoxTest` | 20 | 0 | 0 | 0 | Full 20-scenario §11 Team B black-box matrix wired through `DefaultTurnEvidenceProvider`, `LocalModpackKnowledgeService`, `DefaultExternalKnowledgeLookupService`, `SaveScopedExplorationService`, `AriaBridgeService`, and loopback Mock HTTP |
| `MachineEvidenceBlackBoxTest` | 6 | 0 | 0 | 0 | `test02` (`BUG-ME-001`) fixed without modifying test assertions (`5/6 -> 6/6`), Create & Mekanism E2E wire checks |
| `J1NativeJavaBlackBoxTest` | 7 | 0 | 0 | 0 | J1 offline & loopback companion E2E regressions |
| `J2CloudIntegrationBlackBoxTest` | 21 | 0 | 0 | 0 | J2 OpenAI-compatible HTTP client & credential isolation regressions |
| `J3ModpackAndVisibilityBlackBoxTest` | 26 | 0 | 0 | 0 | J3 registry/recipe/inventory/progression/visibility regressions |
| `J3_1BlackBoxAndRegressionTest` | 6 | 0 | 0 | 0 | J3.1 P1-001, P1-002, P2-001, P2-002 regressions |
| `J3_2_T1BlackBoxAndRegressionTest` | 27 | 0 | 0 | 0 | J3.2-T1 codec, Create, Mekanism, Farmer's Delight regressions |

---

## 3. Real Modded Headless NeoForge GameTests (`runGameTestServer`)

Command run (`2026-12-16 22:38 UTC`, unified post-fix build + tests + GameTestServer + JAR):
```bash
cd /home/wangziyi_google_com/aria/mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain runGameTestServer test --rerun-tasks jar --console=plain --no-daemon
```
Observed result (`mod/run-gametest/logs/latest.log`):
- `BUILD SUCCESSFUL`: **18/18 GameTests passed in `6.634 s`** (`All 18 required tests passed :)`), `[++++++++++++++++++]`.
- Active 22-mod pack verified live: `Apotheosis 8.9.0`, `Apothic Attributes 2.11.0`, `Apothic Enchanting 1.6.4`, `Apothic Spawners 1.4.0`, `Aria Companion 0.1.0`, `Artifacts 13.2.5`, `Cloth Config 15.0.166`, `Create 6.0.10`, `Curios API 9.6.1+1.21.1`, `ExpandAbility 12.0.0`, `Farmer's Delight 1.3.4`, `Flywheel 1.0.6`, `Just Enough Items 19.76.1.484`, `McInsight 0.1.0-beta.5`, `Mekanism 10.7.19`, `MezzConfig 0.7.4`, `Minecraft 1.21.1`, `NeoForge 21.1.268`, `Patchouli 1.21.1-93-NEOFORGE`, `Placebo 9.9.4`, `Ponder 1.0.82+mc1.21.1` (+ dev-only `aria_gametest`).
- New live GameTests in `BGenericPerceptionGameTests`:
  - `b01LiveModDiscoveryAndRegistryCapture`: verified dynamic FML `ModList` capture (`>= 20` mods), static caching, zero path leaks, `CONFIRMED` (`artifacts`) vs `AMBIGUOUS` (`c:ingots`) vs `INFERRED` (`unseenpack:ether_shard`) ownership.
  - `b02RealVanillaAndUnadaptedModdedItemsBlocksAndUnopenedLoot`: verified damaged `minecraft:diamond_sword`, real unadapted `artifacts` / `patchouli` / `apotheosis` items (`CONFIRMED`), real `farmersdelight` / modded block state + entity capture, and unopened `minecraft:chests/simple_dungeon` loot chest restriction (`unopened_loot_container_restricted`).
  - `b03RealEntitiesNeutralCalmAngryHostileIdleAndAggressive`: verified live `Cow` (`PASSIVE`), `Wolf` (`NEUTRAL_CALM` -> `ANGRY_NEUTRAL` -> `TAMED_OR_ALLY`), `Zombie` (`HOSTILE_TYPE_NOT_CURRENTLY_AGGRESSIVE` -> `CURRENTLY_AGGRESSIVE`), live `artifacts:mimic`, and real `SnapshotCapture` crosshair raycast vs open air (`none`).
  - `b04LiveExplorationPersistenceCrossPlayerIsolationAndE2EMockHttp`: verified `AriaExplorationSavedData` NBT roundtrip without coordinates, cross-player isolation (`playerA` vs `playerB`), live `DefaultTurnEvidenceProvider` + `AriaBridgeService` + Mock HTTP wire delivery for ambiguous `"这是什么？"`, confirmed modded-block `"这个方块是哪个模组的？"`, empty `"What am I looking at?"`, and `"I remember seeing ruins earlier. What should I do next?"` with zero UUID leaks.
  - `b05CodeReviewNoUndergroundLeakAndIntraChunkExploration`: verified live `StructureStart` above-ground walking does not leak buried structures (`0` structures), same-chunk gap inside coarse `start.getBoundingBox()` yields `0` structures, same-chunk descent into an actual `StructurePiece` records `1 VISITED` structure, and anvil/name-tagged custom item/entity names (`Diamond Sword`, `artifacts` item, `Wolf`) stay canonical in `GenericObjectPerceptionCapture`, `ExplorationObservationRecorder`, and Team F `ExternalKnowledgeLookupDescriptor`s.
- Existing 13 GameTests (`J3_2_T1`, `MachineEvidence`, `J3_1`, `J3`, `J2`, `J1`, `AriaItemRegistry`) all passed (`recipes=4947`, `supported=2867`, `partial=1946`, `unsupported=134`, `coldCaptureMs=61`, `warmCaptureMs=59`, `buildMs=109`, `3queriesUs=553`).
- Shared report hygiene: `reports/gametest/*` generated by `runGameTestServer` was immediately restored via `git checkout -- reports/gametest/` so shared files remain unmodified on this branch.

---

## 4. Production JAR Build & Cleanliness Audit

```bash
cd /home/wangziyi_google_com/aria/mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain jar --console=plain --no-daemon
```
- Output artifact: `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` (`887,508` bytes, `286` entries, SHA-256 `d8a3e059a23e7f16216b747e7d5fd25c05264e762a9c812020a6088230692ae5`).
- Verified via `jar tf` + `META-INF/neoforge.mods.toml`: zero test/GameTest classes, zero bundled third-party mod JARs or third-party packages, only required `neoforge` (`[21.1.0,)`) and `minecraft` (`[1.21.1, 1.22)`) dependencies.
- Static client-import audit (`tools/`, `inventory/`, `protocol/`, server capture classes): zero `net.minecraft.client.*` imports.

---

## 5. Synthetic Fixtures vs Real Mods & Unverified Scope

- **Synthetic Fixtures (Explicitly Non-Real)**: Scenarios modeling unseen namespaces (`arcane_wilds`, `eldritch_fauna`, `twilight_shard`, `ore_core`, `ghost_stub`, `examplemod`, `shared_pack`), multi-mod namespace collisions, missing metadata (`metadataPresent=false`), hostile/angry synthetic mobs, and synthetic structures in `ObjectPerceptionTest`, `ObjectTargetingResolverTest`, `InstalledModAndLookupDescriptorTest`, `SaveScopedExplorationServiceTest`, and `GenericPerceptionBlackBoxTest` use deterministic synthetic fixtures and are **not** claimed as real third-party mod runtime tests.
- **Unverified in Headless Run**: Physical client GUI rendering, client screen tooltips, physical client localization pack resolution (`zh_cn` client resource packs vs server `en_us` defaults), client-side crosshair outline visuals, and real external cloud LLM responses.
