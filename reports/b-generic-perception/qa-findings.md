# Team B Generic Perception Independent QA Findings

- **Role / Agent**: `qa-perception`
- **Branch**: `b-compatibility/generic-perception`
- **Exclusive QA Artifacts**:
  - [GenericPerceptionBlackBoxTest.java](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/GenericPerceptionBlackBoxTest.java)
  - [qa-findings.md](file:///home/wangziyi_google_com/aria/reports/b-generic-perception/qa-findings.md)
  - [REVIEW.md](file:///home/wangziyi_google_com/aria/reports/b-generic-perception/REVIEW.md) *(Issued: Final Independent QA Sign-Off)*
- **Boundary Compliance**: Zero edits to `mod/src/main/**`, existing tests (`MachineEvidenceBlackBoxTest.java`, `J3_2_T1BlackBoxAndRegressionTest.java`, etc.), or `STATUS.md`. All executions use `env -u ARIA_LLM_API_KEY`, JDK `21.0.13.1+2-LTS`, and local `127.0.0.1` `HttpServer` mocks.

---

## Stage 1 Status: Core Black-Box Harness Built & Verified (20/20 PASS)

### 1. Stage 1 Command & Result
```bash
cd /home/wangziyi_google_com/aria/mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --tests "com.aria.companion.qa.GenericPerceptionBlackBoxTest" --rerun-tasks --console=plain --no-daemon
```
- **Observed Result**: `BUILD SUCCESSFUL in 17s` — `GenericPerceptionBlackBoxTest`: **20 tests run, 20 passed, 0 failed, 0 errors, 0 skipped** (`0.768s` suite execution).
- **Important Stage 1 Scope Note**: Stage 1 validates the frozen `com.aria.companion.protocol.*` contracts, `DefaultInformationVisibilityPolicy`, synthetic unseen-mod fixtures (`arcane_wilds:*`, `eldritch_fauna:*`, `twilight_shard:*`, `ore_core:*`, `qa_gp:*`), and the currently wired `RuntimeRegistryAndRecipeCapture -> LocalModpackKnowledgeService -> DefaultTurnEvidenceProvider -> AriaBridgeService -> OpenAiCompatibleCloudProvider -> 127.0.0.1 HttpServer` pipeline. Round 2 wiring across `OpenAiCompatibleCloudProvider` (wire serialization of `perceived_objects`, `external_lookup_descriptors`, `exploration_observations`), `DefaultTurnEvidenceProvider` (`ObjectTargetingResolver`, `InstalledModCatalogService`, `DefaultExternalKnowledgeLookupService`, `SaveScopedExplorationService`), `LocalModpackKnowledgeService`, `SnapshotCapture`, and `GameEventCapture` is queued for **Stage 2** once `@coordinator` announces Round 2 integration complete.

### 2. Stage 1 Contract Observations (Non-Trivial Behavior Checked)
1. **Unseen-Mod Recipe Classification (`test10` / `test20`)**: Under `RecipeFilterPolicy.classifyFinalSupport`, a non-vanilla recipe (`arcane_wilds:ritual_infusion`) whose inputs/outputs are readable and `isSpecial == false` is classified as `PARTIAL` (never `SUPPORTED`, retaining `machine_specific:arcane_wilds:ritual_infusion` in `unsupported_mechanics`), whereas non-vanilla `isSpecial == true` (`arcane_wilds:opaque_special`) or `CustomRecipe` (`eldritch_fauna:altar_summon`) is classified as `UNSUPPORTED`.
2. **URL Sanitization Trailing-Format Normalization vs Split-URL Rejection (`test16`)**: `InstalledModMetadata.sanitizePublicHttpUrl` runs `sanitizeInline` first, which strips trailing `\n§c` formatting codes from an otherwise valid `https://...` URL, while rejecting embedded newlines (`https://evil.example.org/split\nhttps://injected.example.org` -> space -> rejected), spaces, `file://`, `javascript:`, `data:`, `ftp://`, `user:pass@`, and `token=`/`api_key=`/`apikey=`/`secret=`/`password=` query parameters.

### 3. Stage 1 Scenario Coverage Matrix (`GenericPerceptionBlackBoxTest`)

| Test | Scenario Focus | Stage 1 Verification Summary | Status |
|---|---|---|---|
| `test01` | Vanilla / Modded / Synthetic Unseen Item Perception | `InstalledModMetadata`, `ModOwnershipResolution.confirmed`, `PerceivedObjectSnapshot` tag/tooltip/stack bounds, `§` stripping, `withPossession`, E2E held-item wire JSON | **PASS** |
| `test02` | Block Perception & Unloaded Chunk Target | `PerceivedObjectKind.BLOCK`, `blockStateProperties` 16-entry cap, `blockEntityTypeId`, `PerceivedObjectSnapshot.unknown("chunk_unloaded")`, `MACHINE_PROCESSING` wire check | **PASS** |
| `test03` | Living vs Non-Living Entity Perception & Health Bounds | `eldritch_fauna:void_stalker` health/maxHealth vs `minecraft:minecart` `NaN`/`0.0`/negative health clamped to `null`, entity `TurnGameContextCapture` wire check | **PASS** |
| `test04` | Entity Aggression State Machine | Distinguishes `HOSTILE_TYPE_NOT_CURRENTLY_AGGRESSIVE` vs `CURRENTLY_AGGRESSIVE`, `NEUTRAL_CALM` vs `ANGRY_NEUTRAL`, `TAMED_OR_ALLY`, `PASSIVE` | **PASS** |
| `test05` | Missing Mod Metadata Degradation | `metadataPresent=false` (`ABSENT`), `INFERRED` leaves `modVersion` & `declaredUrls` empty, `null` confirmed degrades to `UNKNOWN`, 8-arg `RuntimeKnowledgeCapture` compat | **PASS** |
| `test06` | Ambiguous Ownership & Multi-Namespace Metadata | `ModOwnershipResolution.ambiguous` (`CONFIDENCE == AMBIGUOUS`, empty `modId`, bounded candidates), 16-namespace cap, bare `ModpackKnowledgePort` defaults | **PASS** |
| `test07` | Same Display Name Collision Across Mods | `arcane_wilds:aether_crystal` vs `eldritch_fauna:aether_crystal` ("Aether Crystal") preserved in `matched_items`; explicit namespace query isolates single recipe | **PASS** |
| `test08` | EN Empty Target vs Held Item vs Crosshair Ambiguity | `EMPTY` vs `UNKNOWN` main hand, dual `heldItemPerception` + `targetedObjectPerception` retention, explicit main-hand wire resolution | **PASS** |
| `test09` | ZH Empty Target vs Held Item vs Crosshair Ambiguity | ZH `"这是什么？"` empty hand, `"我手里这个东西有什么用？"` usage wire resolution, `"这台机器能处理什么？"` target block wire resolution | **PASS** |
| `test10` | Unknown & Opaque Modded Recipes | `PARTIAL` vs `UNSUPPORTED` separation (`arcane_wilds:ritual_infusion` vs `arcane_wilds:opaque_special` vs `eldritch_fauna:altar_summon`), `freshness != VERIFIED_CURRENT` | **PASS** |
| `test11` | Hidden Progression & Unopened Loot Isolation | `HIDDEN`/`UNKNOWN`/forged-`PUBLIC` progression & `unopened_loot_chest` stacks (`minecraft:nether_star`) stripped before HTTP wire | **PASS** |
| `test12` | Cross-Save Exploration & Inventory Isolation | `save-alpha` vs `save-beta` isolation across `ExplorationObservationPort` contract store and `SaveScopedInventoryService` | **PASS** |
| `test13` | Cross-Player Isolation, Visibility & Zero Coordinates | `player-alice` vs `player-bob` same-save isolation, `VisibilityLevel.HIDDEN` filtered from bundle/policy, zero `(x, y, z)` fields on `ExplorationObservation` | **PASS** |
| `test14` | Exploration Deduplication, Recency & Eviction | Deduplication increments `observationCount`, `recencyCategory`, `lastObservedAtMs >= firstObservedAtMs`, `<= 256` bounded eviction keeping `VISITED`, `MAX_EXPLORATION_OBSERVATIONS == 8` | **PASS** |
| `test15` | Team F Lookup Descriptor Privacy Scrubbing | Redacts `/home/...`, `C:\Users\...`, `Bearer sk-...`, `sk-live-...`, `file://`, forces `urlsUntrusted=true`, normalizes invalid enums | **PASS** |
| `test16` | Team F Malicious / Credential / Malformed URL Rejection | Rejects `file://`, `javascript:`, `data:`, `ftp://`, `user:pass@`, `token=`/`api_key=`/`secret=`/`password=`, space/split-newline URLs across metadata & Team F descriptors | **PASS** |
| `test17` | Untrusted Prompt Injection Guard & Wire Caps | Flattens `\n` & `§` in held display name & player message, keeps `untrusted_data_notice`, `action.type == "NONE"`, no secret leak, `<= 18,432 B` evidence cap | **PASS** |
| `test18` | Create Regression (`brass_ingot`, `crushing/raw_copper`) | Verifies x2 output, `HEATED`, omitted `processing_time_ticks`, `default_cfg:`, `CHANCE` `0.75` on wire | **PASS** |
| `test19` | Mekanism Regression (`alloy/infused`) & `P2-002` Reload | Verifies x1 output, `per_tick_consumption=false`, `default_cfg:`, `null` chemical shortfall, `Gen 2` blocks stale `Gen 1` | **PASS** |
| `test20` | Multi-Turn Mixed Pack E2E Wire Replay | Replay across synthetic `arcane_wilds` shortfall, `PARTIAL` ritual, `UNSUPPORTED` opaque ritual, Create, and Mekanism in one session | **PASS** |

---

## Stage 2 Status: Round 2 End-to-End Integration & Full Suite Verified (351/351 PASS)

### 1. Stage 2 Full-Suite Command & Result
```bash
cd /home/wangziyi_google_com/aria/mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --console=plain --no-daemon
```
- **Observed Result (`task-335`)**: `BUILD SUCCESSFUL in 34s` (`12 actionable tasks: 12 executed`), JDK `21.0.13.1+2-LTS`, exit code `0`.
- **JUnit XML Summary (`mod/build/test-results/test/TEST-*.xml`, 39 classes)**:
  - **Total**: **351 tests, 0 failures, 0 errors, 0 skipped** (`17.701s` aggregate test time).
  - **New / Updated Team B Classes**:
    - `com.aria.companion.qa.GenericPerceptionBlackBoxTest`: **20/20 PASS** (`0.819s`) — Round 2 integrated E2E black-box suite (`DefaultTurnEvidenceProvider` 6-arg constructor, `ObjectTargetingResolver`, `InstalledModCatalogService`, `InstalledModMetadataCapture`, `DefaultExternalKnowledgeLookupService`, `GenericObjectPerceptionCapture`, `SaveScopedExplorationService`, `AriaExplorationSavedData`, `LocalModpackKnowledgeService`, `AriaBridgeService`, `OpenAiCompatibleCloudProvider`, `127.0.0.1` Mock `HttpServer`).
    - `com.aria.companion.tools.ObjectTargetingResolverTest`: **6/6 PASS** (`0.004s`)
    - `com.aria.companion.tools.InstalledModAndLookupDescriptorTest`: **4/4 PASS** (`0.010s`)
    - `com.aria.companion.tools.ProcessHeatingRegressionTest`: **4/4 PASS** (`0.010s`)
    - `com.aria.companion.game.ObjectPerceptionTest`: **7/7 PASS** (`0.073s`)
    - `com.aria.companion.inventory.SaveScopedExplorationServiceTest`: **8/8 PASS** (`0.104s`)
  - **Regression Checks (Unchanged)**:
    - `com.aria.companion.qa.MachineEvidenceBlackBoxTest`: **6/6 PASS** (`0.617s`)
    - `com.aria.companion.qa.J1NativeJavaBlackBoxTest`: **7/7 PASS** (`1.236s`)
    - `com.aria.companion.qa.J2CloudIntegrationBlackBoxTest`: **21/21 PASS** (`6.253s`)
    - `com.aria.companion.qa.J3ModpackAndVisibilityBlackBoxTest`: **26/26 PASS** (`1.708s`)
    - `com.aria.companion.qa.J3_1BlackBoxAndRegressionTest`: **6/6 PASS** (`1.312s`)
    - `com.aria.companion.qa.J3_2_T1BlackBoxAndRegressionTest`: **27/27 PASS** (`0.963s`)
    - All remaining 27 existing unit/runtime/provider test classes: **209/209 PASS** (complete 39-class count = `351/351`).

### 2. Stage 2 Production Defect Caught & Verified Fixed
- **`BUG-GP-001` (`ObjectTargetingResolver.hasEntityBehaviorCue`) — FIXED & VERIFIED**:
  - **Symptom Caught by `GenericPerceptionBlackBoxTest.test04`**: Asking `"Is this creature attacking me?"` with a targeted `eldritch_fauna:void_stalker` (`HOSTILE_TYPE_NOT_CURRENTLY_AGGRESSIVE`) fell through `hasEntityBehaviorCue` because `"creature"` appeared between `"is this"` and `"attacking"`, causing `ObjectTargetingResolver` to return `TargetingIntent.NON_TARGETING` and omit entity aggression state from `KnowledgeEvidenceBundle` / `context_notices`.
  - **Fix Applied (`@object-perception`, board `#92`)**: Updated `ObjectTargetingResolver.hasEntityBehaviorCue` ([ObjectTargetingResolver.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/tools/ObjectTargetingResolver.java#L700-L718)) with `EN_ENTITY_BEHAVIOR_PATTERN` / `ZH_ENTITY_BEHAVIOR_PATTERN` and entity/deictic + aggression-keyword matching.
  - **Re-verification**: Confirmed fixed in `ObjectTargetingResolverTest` (`6/6`), `GenericPerceptionBlackBoxTest.test04` (`20/20`), and full `351/351` `--rerun-tasks`.

### 3. Stage 2 E2E Coverage Expansion & Boundary Observations
1. **Integrated Round 2 E2E Methods (`GenericPerceptionBlackBoxTest.java`)**:
   - `test01`–`test20` all migrated from isolated Stage 1 harness stubs to wired Round 2 production services: `test08` covers `HAND_ONLY`, `AMBIGUOUS_HAND_AND_SIGHT`, `EMPTY` target, and `TARGET_KIND_MISMATCH` (`INCOMPLETE` freshness with mismatched candidate notice); `test09` verifies Chinese targeting disambiguation; `test10` directly exercises `BUG-ME-001` regression (`resolveProcessHeating` `UNKNOWN` / mixed-heat safety) alongside unknown/opaque synthetic recipes; `test12`–`test14` exercise `SaveScopedExplorationService` + `AriaExplorationSavedData` cross-save/cross-player/dedup/eviction/zero-coordinate boundaries; `test15`–`test16` test `InstalledModCatalogService` + `DefaultExternalKnowledgeLookupService`; `test20` runs an end-to-end multi-turn session combining exploration, lookup descriptors, synthetic `arcane_wilds`, Create, and Mekanism.
2. **HTTP Wire Serialization Boundary (Verified)**:
   - `OpenAiCompatibleCloudProvider` omits empty `resolved_subject_id` from `knowledge_evidence` JSON, keeps `context_notices` capped (`<= 6` notices, `<= 140` chars), and does not serialize top-level `perceived_objects`, `external_lookup_descriptors`, or `exploration_observations` JSON arrays on the cloud wire (typed fields are exposed on Java `KnowledgeEvidenceBundle` and surfaced to the prompt via `context_notices`).
3. **Documentation Accuracy Finding (`BUG-DOC-001`) — FIXED & VERIFIED**:
   - [knowledge-lookup-contract.md](file:///home/wangziyi_google_com/aria/reports/b-generic-perception/knowledge-lookup-contract.md#L11) previously stated `MAX_PERCEIVED_OBJECTS = 8`; `@coordinator` updated it to `MAX_PERCEIVED_OBJECTS = 4`, matching [KnowledgeEvidenceBundle.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/protocol/KnowledgeEvidenceBundle.java#L46).
   - Non-blocking cosmetic typo noted in [remaining-limitations.md](file:///home/wangziyi_google_com/aria/reports/b-generic-perception/remaining-limitations.md#L20): `"Out-of-BandWire"` (missing space; no functional impact).
4. **Live `runGameTestServer` Log & Shared Hygiene Verified**:
   - [latest.log](file:///home/wangziyi_google_com/aria/mod/run-gametest/logs/latest.log#L171-L176) (`16Dec2026 20:50:45`) records `[+++++++++++++++++]` and `All 17 required tests passed :)` in `6.137 s`, matching the `17` `@GameTest` methods (`6` `AriaItemRegistry` + `5` `J3` + `2` `J3_2_T1` + `4` `BGenericPerceptionGameTests`: `b01`–`b04`). Shared `reports/gametest/*` files were verified clean/unmodified via `git status --short`.

---

## Stage 2 Final Audit Checks (Completed After `@coordinator` Sign-Off)
1. **Static Isolation Audit**: `0` forbidden `net.minecraft.*`, `net.neoforged.*`, `com.mojang.*`, or third-party mod imports in pure-Java packages (`protocol`, `tools`, `inventory`, `providers`, `runtime`, `bridge`, `fidelity`); `0` third-party mod imports in `mod/src/main/**`; `0` client (`net.minecraft.client.*`) imports across all Team B added/modified `game/` server classes (only pre-existing `AriaCompanionClientRenderer.java` and `McClientHooks.java` import `net.minecraft.client.*` outside `client/`).
2. **JAR & `javap -v` Bytecode Audit**: [aria-neoforge-1.21.1-0.1.0.jar](file:///home/wangziyi_google_com/aria/mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar) (`886,899` bytes, SHA-256 `e8349eb1d228e41a16fc86e9811f9768a1a6a6cc2f3ba935b0d41520e4e30615`, `286` entries) contains `0` test/GameTest class leaks, only `neoforge` (`[21.1.0,)`) and `minecraft` (`[1.21.1, 1.22)`) dependencies in `META-INF/neoforge.mods.toml`, and Java 21 (`major version: 65`, `minor version: 0`) bytecode across inspected Team B main classes.
3. **Runtime & Boundary Hygiene**: `ss -tln` confirms legacy port `8765` is not listening; `git status --short` / `git diff --name-only` confirms zero edits to existing tests, `STATUS.md`, `OpenAiCompatibleCloudProvider.java`, or `reports/gametest/*`.
4. **Final Review**: Issued [REVIEW.md](file:///home/wangziyi_google_com/aria/reports/b-generic-perception/REVIEW.md).
