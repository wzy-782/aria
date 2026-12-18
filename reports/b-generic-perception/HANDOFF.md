# Team B — Generic Minecraft Perception & Mod Compatibility Handoff (`HANDOFF.md`)

- **Current Branch (Wave 3)**: `b-compatibility/perception-wire-serialization` (branched cleanly from `origin/main @ 3fce5815e87a38e6b6eb3b750aea6d2ca01c7c22`)
- **Prior Branch (Wave 2)**: `b-compatibility/generic-perception` (already merged to `origin/main`)
- **Target Baseline / Runtime**: Pure Java 21 (`21.0.13.1+2-LTS`), Minecraft `1.21.1`, NeoForge `21.1.268` (zero required Python/Node/external server runtime; zero mandatory third-party mod dependencies).

---

## 0. Wave 3 Wire Serialization Summary (`b-compatibility/perception-wire-serialization`)

### 0.1 Wave 3 Swarm Role Assignments & Disjoint Ownership
| Member | Exclusive Scope & Deliverables |
| --- | --- |
| `coordinator` | Isolated clone setup (`/home/wangziyi_google_com/B-Wave3/repo`), frozen wire schema contract, golden request regeneration & diff audit (`case1_ordinary_rich_knowledge.request.json`, `case5_tool_round1_requests.request.json`, `case5_tool_round2_proposed_routes.request.json`), full build/test/GameTest/JAR verification, updated [HANDOFF.md](./HANDOFF.md), [knowledge-lookup-contract.md](./knowledge-lookup-contract.md), [test-results.md](./test-results.md), [capability-matrix.md](./capability-matrix.md), [remaining-limitations.md](./remaining-limitations.md) |
| `serializer-dev` | `mod/src/main/java/com/aria/companion/providers/KnowledgeEvidenceSerializer.java` — full, compact, and minimal structured serialization for `perceived_objects`, `exploration_observations`, `external_lookup_descriptors`, defense-in-depth `obs.isPublic()` filter, deterministic `recency_category`, and progressive shrink fallback guaranteeing `<= 18,432` UTF-8 B |
| `unseen-mod-qa` | `mod/src/test/java/com/aria/companion/providers/KnowledgeEvidenceSerializerTest.java` (`11/11`), `mod/src/test/java/com/aria/companion/qa/Wave3PerceptionWireSerializationTest.java` (`7/7` E2E loopback Mock HTTP), and `BGenericPerceptionGameTests.b06Wave3RealModdedPerceptionAndCreatureWireSerialization` (real 22-mod live capture -> cloud wire) |
| `reviewer` | Independent read-only audit of scope, ownership boundaries, privacy/visibility guards, golden diff, and [REVIEW.md](./REVIEW.md) |

### 0.2 What Wave 3 Implemented & Connected in Production
- **`perceived_objects` (`KnowledgeEvidenceSerializer.serializePerceivedObjects`)**:
  - Full (`<=4`) / Compact (`<=2`) emit `object_kind`, `registry_id`, `namespace`, `display_name`, `ownership_confidence`, `mod_id`, `mod_display_name` (when distinct from `mod_id`), `mod_version`, `candidate_mod_ids` (`<=4`), `tags` (`<=8` / `<=4`), `stack_count` (`>0`), `durability_damage` & `durability_max` (`>0`), `tooltip_summaries` (`<=4` / `<=2`) + `tooltips_untrusted: true` (when non-empty), `block_state_properties` (`<=8` / `<=4`), `block_entity_type_id`, `interaction_hint`, finite `health` / `max_health`, `behavior_or_aggression_state`, `possession_status` / `possessed_total_count`, and `unknown_fields` (`<=6` / `<=3`), omitting null/empty/default keys.
  - Minimal (`budget_trimmed: true`, `<=2`) retains concise target identity, `behavior_or_aggression_state`, `health`/`max_health`, `interaction_hint`, and `unknown_fields` (`<=3`), prioritized ahead of secondary arrays during progressive byte-cap shrinking (`trimMinimalToByteCap`) so target perception survives oversized payloads within `MAX_KNOWLEDGE_EVIDENCE_BYTES` (`18,432` UTF-8 bytes).
- **`exploration_observations` (`serializeExplorationObservations`)**:
  - Defense-in-depth `obs != null && obs.isPublic()` filtering prior to capping (`8` full / `4` compact / `2` minimal), adding `biome_id`, `observation_count` (`>1`), deterministic `recency_category` from `bundle.dataFreshness().observedAtMs()` (omitted when null or `"UNKNOWN"`, zero wall-clock calls), and `note` (`"completion_unknown"`), with zero coordinates or raw epoch timestamps.
- **`external_lookup_descriptors` (`serializeExternalLookupDescriptors`)**:
  - Full mode only (`<=4`; omitted in compact/minimal): adds `namespace`, `mod_name`, `ownership_confidence`, `lookup_hint`, and `public_tags` (`<=6`) while keeping `urls_untrusted: true` and strictly never serializing `declared_urls`.
- **Golden Fixture Scope (`OpenAiCompatibleCloudProviderGoldenTest`)**:
  - `ARIA_UPDATE_GOLDENS=true` regenerated only `case1_ordinary_rich_knowledge.request.json` (wire `knowledge_evidence` `6,949` B), `case5_tool_round1_requests.request.json` (`1,390` B), and `case5_tool_round2_proposed_routes.request.json` (`1,390` B), with zero `.response.json`, system-prompt, or non-`knowledge_evidence` changes. (`case1b` had no `perceived_objects`/`exploration_observations`/`external_lookup_descriptors` and remained byte-for-byte unchanged.)

### 0.3 Read-Only Observations in Team H's Frozen Scope (`tools/**`, `game/**` — Untouched)
Per Wave 3 concurrency boundaries, Team B did **not** modify `tools/**` or `game/*Capture.java`; two upstream capture/routing gaps discovered while writing Wave 3 QA tests are logged here for follow-up:
1. **ZH Entity Danger Phrasing (`ObjectTargetingResolver.java:130, 637, 707`)**: `hasEntityBehaviorCue` currently matches `"敌意|敌对|主动攻击|攻击|发怒|生气|驯服"` (e.g., `"这个生物有敌意吗？"` / `"这个生物会攻击我吗？"`), whereas `"这个生物危险吗？"` alone does not trigger `hasEntityBehaviorCue` and falls through `QuestionAnalyzer`.
2. **Item Possession Enrichment (`DefaultTurnEvidenceProvider.java:1532, 1599`)**: `PerceivedObjectSnapshot.possessionStatus` from live `SnapshotCapture` stays `UNKNOWN` when passed into `KnowledgeEvidenceBundle.perceivedObjects()` (carried counts are still present in `relevant_item_counts`, while `withPossession(...)` is not currently invoked during evidence assembly).

### 0.4 Wave 3 Reproduction Commands & Verified Counts
1. **Full Build, Unit Tests & 22-Mod Headless GameTestServer (`--rerun-tasks`, `env -u ARIA_LLM_API_KEY`)**:
   ```bash
   cd /home/wangziyi_google_com/B-Wave3/repo/mod && flock -x /home/wangziyi_google_com/B-Wave3/repo/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 ./gradlew verifyJavaToolchain test build runGameTestServer --rerun-tasks --console=plain --no-daemon
   ```
   - **JUnit**: `63` classes, `571` total tests — **`570` passed, `0` failures, `0` errors, `1` skipped** (`DPlanningLiveModelEvalExportTest.exportLiveModelDPlanningRunIfOptedIn()`, opt-in live-model eval). Includes `KnowledgeEvidenceSerializerTest` (`11/11`), `Wave3PerceptionWireSerializationTest` (`7/7`), `OpenAiCompatibleCloudProviderGoldenTest` (`10/10`), `OpenAiCompatibleCloudProviderTest` (`19/19`), and `GenericPerceptionBlackBoxTest` (`20/20`).
   - **Headless 22-Mod `GameTestServer`**: **`31/31` GameTests PASS in `8.012 s`** (including `BGenericPerceptionGameTests.b06Wave3RealModdedPerceptionAndCreatureWireSerialization`); restored `reports/gametest/` and `reports/a-planning/run/` cleanly afterward.
   - **JAR Audit**: `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` (`1,459,275` bytes, `426` entries, SHA-256 `6562f708c82e846afaea8647a45c44dd7fa2b6bbf7f1357bef78a47cfa520c29`); all `395` `com/aria/companion/*.class` files verified Java 21 (`major version: 65`); zero test/GameTest/third-party mod classes; same `net.minecraft.client.*` references as `origin/main`.
2. **Unverified Scope (Wave 3)**: Real external cloud LLM responses against production endpoints, and physical interactive client GUI rendering / localization resource packs remain unverified in offline headless execution.

---

## Wave 2 Foundation Archive (`b-compatibility/generic-perception`)

- **Historical Branch**: `b-compatibility/generic-perception` (branched from `origin/main @ 2cbd5d2`, already merged)
- **Target Baseline / Runtime**: Pure Java 21, Minecraft `1.21.1`, NeoForge `21.1.268` (zero required Python/Node/external server runtime; zero mandatory third-party mod dependencies).

---

## 1. Swarm Role Assignments & Ownership

| Member | Scope & Exclusive Ownership |
| --- | --- |
| `coordinator` | Protocol contracts (`protocol/*`), visibility projection (`DefaultInformationVisibilityPolicy`), runtime/knowledge/provider integration (`RuntimeRegistryAndRecipeCapture`, `LocalModpackKnowledgeService`, `SnapshotCapture`, `GameEventCapture`, `McRegistrationHooks`, `DefaultTurnEvidenceProvider`), live GameTests (`BGenericPerceptionGameTests`), JAR build & reports |
| `bugfix` | P0 `BUG-ME-001` fix (`DefaultTurnEvidenceProvider.resolveProcessHeating`), `ProcessHeatingRegressionTest` |
| `mod-discovery` | `InstalledModMetadataCapture`, `InstalledModCatalogService`, `DefaultExternalKnowledgeLookupService`, `InstalledModAndLookupDescriptorTest` |
| `object-perception` | `GenericObjectPerceptionCapture`, `ObjectTargetingResolver`, `BUG-GP-001` fix, `ObjectPerceptionTest`, `ObjectTargetingResolverTest` |
| `exploration` | `SaveScopedExplorationService`, `AriaExplorationSavedData`, `ExplorationObservationRecorder`, `SaveScopedExplorationServiceTest` |
| `qa-perception` | Independent black-box harness (`GenericPerceptionBlackBoxTest`), defect detection (`BUG-GP-001`, `BUG-DOC-001`), [qa-findings.md](file:///home/wangziyi_google_com/aria/reports/b-generic-perception/qa-findings.md), [REVIEW.md](file:///home/wangziyi_google_com/aria/reports/b-generic-perception/REVIEW.md) |

---

## 2. What Was Fixed

1. **`BUG-ME-001` (`DefaultTurnEvidenceProvider.resolveProcessHeating`)**:
   - Fixed conservative heat ranking so `"UNKNOWN"` or unrecognized non-empty `heatRequirement` values no longer collapse to `"NONE"` / confirmed unheated when recipes lack reliable heat confirmation.
   - `MachineEvidenceBlackBoxTest` moved from `5/6` to **`6/6` PASS** with zero edits to the test itself, alongside 4 new regression cases in `ProcessHeatingRegressionTest`.
2. **`BUG-GP-001` (`ObjectTargetingResolver.hasEntityBehaviorCue`)**:
   - Caught by `@qa-perception` during Stage 2 black-box testing when `"Is this creature attacking me?"` missed exact phrase matching because `"creature"` sat between `"is this"` and `"attacking"`.
   - Fixed cleanly with compiled EN/ZH entity-behavior regex patterns while keeping stat queries (`"怎么提高攻击力？"`, `"attack damage"`) excluded.
3. **Post-Push Code Review Fixes (Following `4e7a4b5` Review)**:
   - **P1 — Prevent Hidden/Underground Structure Leakage (`ExplorationObservationRecorder.checkStructurePresenceInLoadedStarts`)**: Removed coarse `StructureStart.getBoundingBox()`, `anyStartChunkUnloaded`, and `anyValidLoadedStart` fallbacks; now strictly requires loaded structure start chunks and `level.structureManager().structureHasPieceAt(pos, start)`, recording only `VISITED` with `"completion_unknown"` and returning no record when outside actual structure pieces (e.g., walking on terrain above a buried ruin).
   - **P2 — Intra-Chunk Exploration Tracking (`ExplorationObservationRecorder`)**: Added per-player `lastLocationKeyByPlayer` (`dimension|x,y,z`) throttling alongside `lastChunkKeyByPlayer` in `recordLocationOnServerThread` so vertical descent or entering a structure piece inside the same chunk still triggers observation checks; skipped spectator players in `recordCurrentPlayerArea`.
   - **P2 — Canonical Registry Display Names (`GenericObjectPerceptionCapture`, `ExplorationObservationRecorder`, `SnapshotCapture`, `ObjectTargetingResolver`, `DefaultTurnEvidenceProvider`)**: Replaced item `getHoverName()` and entity `getDisplayName()` with canonical registry names (`item.getDescription().getString()` and `entity.getType().getDescription().getString()`), replaced block `Nameable` custom text with a boolean `"has_custom_name"` hint, and resolved canonical registry names across `HeldItemSnapshot` / `matchedItems` before emitting `ExternalKnowledgeLookupDescriptor` entries to Team F.
   - *(Scope note: [REVIEW.md](file:///home/wangziyi_google_com/aria/reports/b-generic-perception/REVIEW.md) and [qa-findings.md](file:///home/wangziyi_google_com/aria/reports/b-generic-perception/qa-findings.md) preserve `@qa-perception`'s independent pre-review audit at the `4e7a4b5` (`351/351`, `17/17`) baseline; post-review fixes and expanded regression suites (`352/352`, `18/18`) were integrated and re-verified by `@coordinator`.)*

---

## 3. What Was Implemented & Connected to Production

### 3.1 Generic Object Perception (Items, Blocks, Entities & EN/ZH Targeting)
- **Live Server-Thread Capture** (`GenericObjectPerceptionCapture` wired into `SnapshotCapture.captureTurnContextOnServerThread`):
  - **Items**: registry ID, namespace, canonical registry display name (`item.getDescription().getString()`, excluding player anvil custom names), translation key, ownership resolution, item tags, stack count, durability (`durabilityDamage`, `durabilityMax`), server-safe tooltips (`Dist.DEDICATED_SERVER` third-party `appendHoverText` guard + bounded `DataComponents`), and player possession status.
  - **Blocks**: registry ID, namespace, display name, block tags, sorted `<=16` `BlockState` properties, `BlockEntityType` ID, public `interactionHint` (boolean `has_custom_name` marker instead of raw custom names), loaded-chunk bounds, and unopened `RandomizableContainer` loot restriction (`unopened_loot_container_restricted`, zero loot unpacking).
  - **Entities**: registry ID, namespace, canonical entity type display name (`entity.getType().getDescription().getString()`, excluding name-tag/username custom labels), entity tags, finite `health`/`maxHealth`, and observable aggression/behavior state distinguishing `HOSTILE_TYPE_NOT_CURRENTLY_AGGRESSIVE` from `CURRENTLY_AGGRESSIVE`, plus `NEUTRAL_CALM`, `ANGRY_NEUTRAL`, `TAMED_OR_ALLY`, `PASSIVE`, and `UNKNOWN`.
  - **Crosshair Targeting**: Single loaded-chunk raycast populates both legacy `targetKind`/`targetId` and `TurnGameContextCapture.targetedObjectPerception()`, returning `null` (`EMPTY_TARGET`) on empty sightlines without substituting nearby objects.
- **EN/ZH Disambiguation** (`ObjectTargetingResolver` wired into `DefaultTurnEvidenceProvider`):
  - Explicitly enforces `HAND_ONLY`, `SIGHT_ONLY`, `AMBIGUOUS_DEICTIC` (`AMBIGUOUS_HAND_AND_SIGHT` returning both candidates and clarification notice), `NO_SIGHT_TARGET`, `NO_HAND_OR_SIGHT_TARGET`, and `TARGET_KIND_MISMATCH`.

### 3.2 Generic Mod Discovery & Ownership Attribution
- `InstalledModMetadataCapture` dynamically reads NeoForge `ModList` / `IModInfo` / `IModFileInfo` with static caching and zero disk `.jar` scans or path leaks.
- `RuntimeRegistryAndRecipeCapture` includes `installedMods` in `RuntimeKnowledgeCapture`.
- `InstalledModCatalogService` + `LocalModpackKnowledgeService` + `McRegistrationHooks.AsyncIndexingKnowledgePort` expose `listInstalledMods()`, `findInstalledMod(...)`, and `resolveObjectOwnership(...)` distinguishing `CONFIRMED`, `INFERRED`, `AMBIGUOUS` (including `c:*` shared convention namespaces), and `UNKNOWN`.

### 3.3 Team F External Knowledge Lookup Handoff
- `ExternalKnowledgeLookupPort` (`DefaultExternalKnowledgeLookupService` wired into `McRegistrationHooks.getOrCreateExternalLookupService()` and `DefaultTurnEvidenceProvider`) builds `ExternalKnowledgeLookupDescriptor` entries attached to `KnowledgeEvidenceBundle.externalLookupDescriptors()`.
- Enforces `urlsUntrusted = true`, bare `http`/`https` URL validation, and active scrubbing of UUIDs, coordinates, seeds, filesystem paths, credentials, tokens, player names, and raw NBT.

### 3.4 Bounded Exploration Observations (Team A Input)
- `SaveScopedExplorationService` + `AriaExplorationSavedData` + `ExplorationObservationRecorder` wired into `GameEventCapture` (login hydration, logout cache cleanup, dimension change, item pickup, living death attacker encounter, throttled every-20-tick server check with `x,y,z` block-level dedup in both Java/non-Java modes, and turn context perception) and `McRegistrationHooks.getOrCreateExplorationService()`.
- Strictly isolated by `(saveId, playerUuid)`, deduplicated (`<=256` total with priority eviction), loaded-chunk-only, requires exact `structureHasPieceAt(pos, start)` containment for structure `VISITED` records, zero coordinates, public-visibility-filtered, and strictly separating `OBSERVED`, `VISITED`, and `COMPLETED_UNKNOWN`.

---

## 4. How Downstream Teams Consume Team B Data

### 4.1 Team A (Dynamic Adventure Planning)
1. **Direct Java Port**: Obtain `ExplorationObservationPort` via `McRegistrationHooks.getOrCreateExplorationService()` and query `getVisibleObservations(session, filterKindOrNull, maxResults)`.
2. **Per-Turn Evidence Bundle**: Inspect `KnowledgeEvidenceBundle.explorationObservations()` alongside `TurnGameContextCapture.currentBiomeId()`, `perceivedObjects()`, and `relevantItemCounts()`.
3. **Contract Rules**: Treat `EncounterState.VISITED` as "player stood inside/visited" with completion remaining `COMPLETED_UNKNOWN` unless another verified source confirms completion; zero coordinates are available on `ExplorationObservation`.

### 4.2 Team F (External Docs / Wiki / MCMod Retrieval)
1. **Per-Turn Evidence Bundle**: Read `KnowledgeEvidenceBundle.externalLookupDescriptors()` emitted automatically when players ask about unfamiliar modded items/blocks/entities, mod ownership, or missing/partial recipes.
2. **Direct Java Port**: Call `McRegistrationHooks.getOrCreateExternalLookupService()` (`ExternalKnowledgeLookupPort`) with any `PerceivedObjectSnapshot` or `InstalledModMetadata`.
3. **Safety Rules**: All `declaredUrls` are untrusted metadata (`urlsUntrusted == true`); validate domains/policies before external requests, and do not introduce credentials or PII.

---

## 5. Changed & Added Files Inventory

- **Protocol (`protocol/`)**: `OwnershipConfidence.java`, `PerceivedObjectKind.java`, `InstalledModMetadata.java`, `ModOwnershipResolution.java`, `PerceivedObjectSnapshot.java`, `ExternalKnowledgeLookupDescriptor.java`, `ExternalKnowledgeLookupPort.java`, `ExplorationObservation.java`, `ExplorationObservationPort.java`; updated `RuntimeKnowledgeCapture.java`, `TurnGameContextCapture.java`, `KnowledgeEvidenceBundle.java`, `ModpackKnowledgePort.java`.
- **Game / Server Capture (`game/`)**: `InstalledModMetadataCapture.java`, `GenericObjectPerceptionCapture.java`, `AriaExplorationSavedData.java`, `ExplorationObservationRecorder.java`; updated `RuntimeRegistryAndRecipeCapture.java`, `SnapshotCapture.java`, `GameEventCapture.java`, `McRegistrationHooks.java`.
- **Pure Java Logic (`tools/`, `inventory/`)**: `InstalledModCatalogService.java`, `DefaultExternalKnowledgeLookupService.java`, `ObjectTargetingResolver.java`, `SaveScopedExplorationService.java`; updated `DefaultInformationVisibilityPolicy.java`, `LocalModpackKnowledgeService.java`, `DefaultTurnEvidenceProvider.java`.
- **Tests & GameTests**: `ProcessHeatingRegressionTest.java`, `InstalledModAndLookupDescriptorTest.java`, `ObjectPerceptionTest.java`, `ObjectTargetingResolverTest.java`, `SaveScopedExplorationServiceTest.java`, `GenericPerceptionBlackBoxTest.java`, `BGenericPerceptionGameTests.java`.
- **Reports (`reports/b-generic-perception/`)**: `HANDOFF.md`, `REVIEW.md`, `capability-matrix.md`, `knowledge-lookup-contract.md`, `test-results.md`, `remaining-limitations.md`, `sample-evidence.json`, `qa-findings.md`.

---

## 6. Exact Reproduction Commands & Verified Scope

1. **Complete JUnit + Black-Box Regression Suite**:
   ```bash
   cd /home/wangziyi_google_com/aria/mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --console=plain --no-daemon
   ```
   -> Verified **39 classes, 352 tests: 0 failed, 0 errors, 0 skipped**.
2. **Headless 22-Mod NeoForge GameTestServer**:
   ```bash
   cd /home/wangziyi_google_com/aria/mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain runGameTestServer --console=plain --no-daemon
   ```
   -> Verified **18/18 GameTests PASS (`6.634s`)** against live Minecraft `1.21.1` / NeoForge `21.1.268` + `22` loaded mods (then restored shared `reports/gametest/*` cleanly via `git checkout -- reports/gametest/`).
3. **Production JAR Build**:
   ```bash
   cd /home/wangziyi_google_com/aria/mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain jar --console=plain --no-daemon
   ```
   -> Built `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` (`887,508` bytes, `286` entries, SHA-256 `d8a3e059a23e7f16216b747e7d5fd25c05264e762a9c812020a6088230692ae5`, zero forbidden dependencies/classes).

---

## 7. Known Unimplemented Items, Risks & Next Integration Steps

1. **Unimplemented by Boundary**: External web/Wiki/MCMod lookup execution (Team F), dynamic adventure planning (Team A), physical client GUI/tooltip rendering, and cloud provider wire JSON extension (`OpenAiCompatibleCloudProvider.java` untouched per §12).
2. **Remaining Risks**:
   - Arbitrary third-party modpacks outside the 22-mod fixture may register shared/ambiguous namespaces (`AMBIGUOUS`) or hide block-entity internals behind custom capabilities (`UNKNOWN`).
   - Physical client localized names / client-only `appendHoverText` tooltips require physical client verification.
3. **Recommended Next Steps**:
   - **Provider Owner**: Optional small wire update in `OpenAiCompatibleCloudProvider.java` per [knowledge-lookup-contract.md](file:///home/wangziyi_google_com/aria/reports/b-generic-perception/knowledge-lookup-contract.md) to emit structured `perceived_objects`, `external_lookup_descriptors`, and `exploration_observations` JSON arrays in addition to `context_notices`.
   - **Team F**: Wire `ExternalKnowledgeLookupPort` (`DefaultExternalKnowledgeLookupService`) into Wiki/MCMod/Web retrieval tools with strict domain allowlisting (`urlsUntrusted == true`).
   - **Team A**: Subscribe/read `ExplorationObservationPort` and `KnowledgeEvidenceBundle.explorationObservations()` for adventure recommendations while respecting `COMPLETED_UNKNOWN`.
   - **Physical Client QA**: Smoke-test localized names and crosshair targeting on a real graphical client.
