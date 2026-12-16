# J3.1 Hardening & Coverage Audit — Independent QA Verification Record

- **Batch / Contract**: `J3.1` (`v1.5.1-java-j3.1`, hardening of [docs/j3_contract.md](file:///home/wangziyi_google_com/aria/docs/j3_contract.md) §6)
- **Integrated Fixes Verified**:
  - **`P1-001` (TOOLS)**: [DefaultTurnEvidenceProvider.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/tools/DefaultTurnEvidenceProvider.java) — per-recipe connected-component bipartite Dinic max-flow allocation (`DinicMaxFlow`) over coalesced physical supply buckets (carried, verified accessible storage, historical storage separately; never double-counting shared physical items across overlapping ingredient groups or depleting alternative recipes).
  - **`P1-002` (TOOLS / INVENTORY / Protocol)**: [ModpackKnowledgePort.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/protocol/ModpackKnowledgePort.java#L26-L50), [LocalModpackKnowledgeService.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/tools/LocalModpackKnowledgeService.java#L623-L648), `DefaultTurnEvidenceProvider` (`resolveCompleteTagMembership`), and [SaveScopedInventoryService.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/inventory/SaveScopedInventoryService.java) — unbounded complete local tag evaluation (`>64` and `>128`), distinguishing verified empty tags (`0`) from unresolved (`null` / `UNKNOWN`) and incomplete (`INCOMPLETE`) tags while preserving bounded model-facing lists (`<= 128`).
  - **`P2-001` (INVENTORY / TOOLS / Providers)**: `SaveScopedInventoryService.inspectInventory` & `inspectInventoryForItems` (`projectContainer`), `DefaultTurnEvidenceProvider` (`inspectInventoryForItems` + `projectContainerToAllowedItems`), and [OpenAiCompatibleCloudProvider.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/providers/OpenAiCompatibleCloudProvider.java#L1454-L1523) (`collectAllowedContainerStackIds` / `serializeContainer`) — stack-level container projection without mutating cached `InventoryScopeStore` entries, preserving `CHEST_CONTENTS` full bounded contents.
  - **`P2-002` (Lead / TOOLS)**: `LocalModpackKnowledgeService` & `McRegistrationHooks.AsyncIndexingKnowledgePort` — generation-aware async reload freshness (`requestedGeneration > publishedGeneration` -> `INCOMPLETE`, never `VERIFIED_CURRENT`) and non-blocking `invalidate("server_stopping")` preventing stale pre-shutdown republish.
- **Role / Independence**: QA (`qa-j31` — authored only [J3_1BlackBoxAndRegressionTest.java](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3_1BlackBoxAndRegressionTest.java), [qa/j3_1_verification.md](file:///home/wangziyi_google_com/aria/qa/j3_1_verification.md), and [reports/j3_1_recipe_coverage.md](file:///home/wangziyi_google_com/aria/reports/j3_1_recipe_coverage.md); zero edits to production code, `STATUS.md`, `docs/*`, or `design/narrative-v1`; `ARIA_LLM_API_KEY` explicitly unset across all runs; port `8765` verified closed; ephemeral `127.0.0.1` HTTP mocks only).
- **Verification Date**: `2026-12-16`
- **Final Verdict**: **APPROVED** — **6/6** `J3_1BlackBoxAndRegressionTest` pass post-fix (after reproducing **4/6** pre-fix failures in Stage A), **225/225** JUnit 5 tests pass (`0` failed, `0` skipped), **11/11** real NeoForge `1.21.1` `@GameTest`s pass in `4.891 s` with `0` `RuntimeDistCleaner` errors, production JAR (`583,066` B) passes bytecode/isolation audit, and **4,947**-recipe coverage audit completes without mutating classification. Ready for **J3.2 / J4**.

---

## 1. Findings Disposition & Root Cause Verification

| ID | Status | Confirmed / Rejected & Root Cause | Stage A (Before Fix) Evidence | Stage B (After Fix) Evidence |
|---|---|---|---|---|
| **`P1-001`** | **CONFIRMED & FIXED** | Confirmed: `DefaultTurnEvidenceProvider.computeGroupedShortfall` previously summed inventory independently per grouped ingredient, double-counting shared physical stacks across overlapping `#tag` / exact / component-variant ingredients in a single recipe. Fixed via per-recipe connected-component bipartite `DinicMaxFlow` over coalesced physical supply buckets. | `p1_001_overlappingTagAndExactRecipeNeverDoubleCounts4OakPlanks`: `#planks x4 + oak_planks x4` with `4 oak_planks` reported `sumCarried=8, sumMissing=0` (expected `4, 4`). Component overlap (`1 strong_healing`), `36` repeated stacks (`72` vs `36`), and `alt_shield_a` (`0` vs `4`) also failed. | Both `p1_001_*` tests PASS (`0.013s`, `0.008s`); `OverlappingIngredientAllocatorTest` `9/9` PASS. Shared `4 oak_planks` yields `missing=4`; `4 oak + 4 birch` yields `0`; greedy trap, component overlap, `36` stacks, `UNKNOWN`, and independent alternative recipes all match exact invariants. |
| **`P1-002`** | **CONFIRMED & FIXED** | Confirmed: `DefaultTurnEvidenceProvider.resolveItemCount` and `computeAndAttachShortfalls` called `knowledgePort.resolveTagMembers(..., 64)` (capped at `64` / `128`), and empty tags mapped to `Map.of()` causing `SaveScopedInventoryService.buildTagCountRow` to emit `unresolved_tag`. Fixed via unbounded `resolveCompleteTagMembership` + `Set.of()` vs `null` distinction. | `p1_002_syntheticLargeTagsExactCountsShortfallsAndEmptyVsUnresolvedTags` failed all 12 assertions: `#65/#129/#256/#1000` `ITEM_COUNT` returned `0` (expected `5`), `#129/#256/#1000` `MATERIAL_SHORTFALL` returned `carried=0, missing=5`, and `#test:empty_tag` returned `null` (`unresolved_tag`). | `p1_002_*` PASS (`0.112s`); `DefaultTurnEvidenceProviderTest` `5/5` & `SaveScopedInventoryServiceTest` `22/22` PASS; live GameTest `c:dyed` (`192` members, tail `minecraft:yellow_wool`) PASS while display cap remains `128`. |
| **`P2-001`** | **CONFIRMED & FIXED** | Confirmed: `SaveScopedInventoryService.inspectInventory` attached unprojected `ObservedContainerRecord` stacks and `OpenAiCompatibleCloudProvider.serializeContainer` wrote all stacks onto the wire. Fixed via non-mutating stack projection (`projectContainer` / `inspectInventoryForItems`, `DefaultTurnEvidenceProvider.projectContainerToAllowedItems`, and `OpenAiCompatibleCloudProvider.serializeContainer` concrete-ID wire filter). | `p2_001_endToEndSerializedHttpOmitsUnrelatedChestContentsAndPreservesChestContentsQuery` failed with `diamond`, `"Secret Diary"`, `written_book`, `zinc_ingot`, and `"Zinc Ingot"` all serialized in HTTP JSON body for `"How many iron ingots do I have?"`. | `p2_001_*` PASS (`0.118s`): live mixed chest, historical mixed chest, and direct provider defense-in-depth emit **zero** unrelated stacks while preserving `canonical_key`, `status`, `observed_at_ms`, total `32`, and full `CHEST_CONTENTS` immediately afterward. Live GameTest mixed chest HTTP check PASS. |
| **`P2-002`** | **ALREADY LANDED & VERIFIED** | Coordinator landed generation-aware async index freshness (`requestedGeneration`, `publishedGeneration`, `invalidationEpoch`) before J3.1 worker dispatch. | `p2_002_asyncIndexReloadStalenessAndServerStoppingNonRepublish` PASSED in Stage A (`0.032s`). | `p2_002_*` PASS (`0.041s`) + `AsyncIndexLifecycleTest` `4/4` PASS. Confirmed `requested > published` -> `INCOMPLETE` (never `VERIFIED_CURRENT`), superseded Gen 2 cannot overwrite pending Gen 3, and `server_stopping` prevents late republish. |
| **`OBS-J3-003`** *(Coverage Audit)* | **CONFIRMED (NON-BLOCKING FOR J3.1)** | `RuntimeRegistryAndRecipeCapture.java:535` treats `recipe.isSpecial()` identically to `CustomRecipe`, dropping **`1,917`** modded machine recipes (`mekanism`, `create`, `farmersdelight:cutting`) straight to `UNSUPPORTED` even though **`603`** expose standard `getIngredients()` + `getResultItem()`. Deferred to **J3.2** per J3.1 scope lock. | N/A | Documented with full `4,947`-recipe / `121`-bucket breakdown in [reports/j3_1_recipe_coverage.md](file:///home/wangziyi_google_com/aria/reports/j3_1_recipe_coverage.md). |

---

## 2. Before-vs-After Black-Box Reproduction & Measured Benchmarks

### 2.1 `J3_1BlackBoxAndRegressionTest` Stage A vs. Stage B

| Test Method | Stage A (Before Fix) | Stage B (After Fix) | Stage B Time (s) |
|---|---:|---:|---:|
| `p1_001_overlappingTagAndExactRecipeNeverDoubleCounts4OakPlanks` | **FAIL** (`2` assertions: `carried=8!=4`, `missing=0!=4`) | **PASS** | `0.013` |
| `p1_001_overlappingGreedyFailComponentVariantsLargeStacksUnknownAndAlternativeRecipes` | **FAIL** (`6` assertions: component overlap, `36` stacks, alt recipe A) | **PASS** | `0.008` |
| `p1_002_syntheticLargeTagsExactCountsShortfallsAndEmptyVsUnresolvedTags` | **FAIL** (`12` assertions: `#65/#129/#256/#1000` + empty tag) | **PASS** | `0.112` |
| `p2_001_endToEndSerializedHttpOmitsUnrelatedChestContentsAndPreservesChestContentsQuery` | **FAIL** (`5` assertions: `diamond`, `Secret Diary`, `written_book`, `zinc_ingot`, `Zinc Ingot` leaked) | **PASS** | `0.118` |
| `p2_002_asyncIndexReloadStalenessAndServerStoppingNonRepublish` | **PASS** *(P2-002 pre-landed on `inherit`)* | **PASS** | `0.041` |
| `benchmark_j3_1IndexQueryInventoryMaxFlowAndPayloadBytes` | **PASS** | **PASS** | `4.342` |
| **Total** | **2/6 passed, 4/6 failed** | **6/6 passed (`0` failed, `0` skipped)** | **`4.635`** |

### 2.2 All 5 Required Performance & Payload Metrics (Synthetic `3,006` Items / `5,000` Recipes / `1,000`-Member Tag / `100` Mixed Chests = `2,700` Stacks + `36` Carried Stacks)

| Measured Dimension (`[QA_J3_1_BENCHMARK]`, 20 warm-up + 100 timed runs) | Stage A Baseline | Stage B Post-Fix | Delta / Assessment |
|---|---:|---:|---|
| 1. Index construction (`indexBuildMs`) | `101 ms` | **`90 ms`** | Within target (`< 5,000 ms`) |
| 2. Query latency (`inspectItem` + `findRecipes` + `findItemUses` + `resolveCompleteTagMembership("#bench:tag_1000")`) | P50 `14,666 µs` / P95 `19,417 µs` | **P50 `14,630 µs` / P95 `20,221 µs`** | `< 21 ms` P95 with full `1,000`-member tag resolution |
| 3. Inventory aggregation (`countItems("#bench:tag_1000", "iron_ingot")` + `inspectInventoryForItems`) | P50 `1,219 µs` / P95 `2,329 µs` | **P50 `748 µs` (`0.75 ms`) / P95 `1,252 µs` (`1.25 ms`)** | **-38.6% P50 / -46.2% P95** (stack projection trims irrelevant payload construction) |
| 4. Overlapping max-flow allocation (`DefaultTurnEvidenceProvider.resolveEvidence` on overlapping `benchmod:overlap_target` across `36` stacks) | P50 `16,585 µs` / P95 `21,334 µs` *(uncoordinated baseline)* | **P50 `17,018 µs` (`17.0 ms`) / P95 `22,617 µs` (`22.6 ms`)** | Exact Dinic max-flow adds `< 0.5 ms` P50 overhead |
| 5. Evidence & wire JSON payload size (`overlapBundle` / `itemCountBundle` / `outboundHttpBytes`) | `2,794` B / `19,815` B / `13,281` B | **`2,802` B / `3,163` B / `4,369` B** | **`itemCountBundle` -84.0%**; **`outboundHttpBytes` -67.1%** (`6.7%` of `65,536` B cap) |

**Real L3 NeoForge GameTest Metrics (`reports/gametest/j3_gametest_metrics.json`, 22 mods / 2,749 items / 708 tags / 4,947 recipes)**:
- Registry/recipe capture (`captureDurationMs`): **`206 ms`**
- Off-thread index build (`indexBuildDurationMs`): **`69 ms`**
- Sample 3-query sequence (`sampleThreeQueryTotalMicros`): **`29,354 µs` (`29.35 ms`)**
- Server-thread turn capture (`serverThreadCaptureMicros`): **`432 µs` (`0.432 ms`)**
- Full E2E mock HTTP turn (`fullTurnLatencyMs`): **`38 ms`**
- E2E outbound HTTP request bytes (`outboundHttpRequestBytes`): **`13,584` B** (`20.7%` of `65,536` B limit)

---

## 3. Clean Post-Fix Verification Log (All Commands Run by QA After Final Code Integration)

| # | Command (All `ARIA_LLM_API_KEY` unset, JDK `21.0.13.1+2-LTS`, Gradle `8.14.2`) | Scope | Result | Exact Observed Output |
|---|---|---|---|---|
| 1 | `cd mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --tests "com.aria.companion.qa.J3_1BlackBoxAndRegressionTest" --rerun-tasks --console=plain --no-daemon` | J3.1 QA L2 Black-Box + Benchmark | **PASS** (`BUILD SUCCESSFUL in 20s`) | **6/6 passed** (`0 failed, 0 skipped`, `4.635s`). |
| 2 | `cd mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --console=plain --no-daemon` | Full L1 + L2 Suite (J1 + J2 + J3 + J3.1) | **PASS** (`BUILD SUCCESSFUL in 33s`) | **225/225 passed** across **27 test classes** (`0 failed, 0 skipped`, `18.542s` XML sum). Port `8765` verified closed (`ss -tln`). |
| 3 | `cd mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew runGameTestServer --console=plain --no-daemon` | L3 Real MC `1.21.1` + NeoForge `21.1.268` GameTests | **PASS** (`BUILD SUCCESSFUL in 24s`) | **11/11 `@GameTest` passed in `4.891 s`** (`22` mods, `2,749` items, `708` tags, `4,947` recipes; datapack reload `gen 2 -> 3 -> 4`; `c:dyed` `192`-member live tail tag + mixed chest HTTP redaction; `0` `RuntimeDistCleaner` / `LocalPlayer` / `[Server thread/ERROR]` log hits). |
| 4 | `cd mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew jar --no-daemon` + `javap -v` / ZIP / SHA-256 scan | Production JAR & Isolation Audit | **PASS** (`BUILD SUCCESSFUL in 4s`) | `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`: **`583,066` bytes**, SHA-256 `b905aa21ec1ff0e1726486c6a08b6482f954667470a4e4efcc597da7c5baed86`, `220` entries (`202` files: `197` classes all Java 21 `major=65` + `5` resources), `0` gametest/third-party/secret hits, `0` client refs in `174` common classes, `0` MC/NeoForge/`java.net.http` refs in `tools` & `inventory`. |

### Exact JUnit 5 Per-Class Breakdown (`225/225` Passed Across `27` Classes)

| Test Class | Scope | Tests | Failed | Skipped | Time (s) |
|---|---|---:|---:|---:|---:|
| `com.aria.companion.qa.J3_1BlackBoxAndRegressionTest` | New J3.1 (QA L2) | 6 | 0 | 0 | 4.524 |
| `com.aria.companion.tools.OverlappingIngredientAllocatorTest` | New J3.1 (TOOLS L1) | 9 | 0 | 0 | 0.020 |
| `com.aria.companion.tools.AsyncIndexLifecycleTest` | New J3.1 P2-002 (TOOLS L1) | 4 | 0 | 0 | 0.004 |
| `com.aria.companion.tools.DefaultTurnEvidenceProviderTest` | Updated J3.1 (TOOLS L1) | 5 | 0 | 0 | 0.043 |
| `com.aria.companion.tools.LocalModpackKnowledgeServiceTest` | Updated J3.1 (TOOLS L1) | 7 | 0 | 0 | 0.036 |
| `com.aria.companion.inventory.SaveScopedInventoryServiceTest` | Updated J3.1 (INVENTORY L1) | 22 | 0 | 0 | 0.024 |
| `com.aria.companion.game.RuntimeRegistryAndRecipeCaptureTest` | Updated J3.1 (MC L1) | 7 | 0 | 0 | 0.105 |
| `com.aria.companion.game.TurnContextAndContainerCaptureTest` | Updated J3.1 (MC L1) | 7 | 0 | 0 | 0.012 |
| `com.aria.companion.providers.OpenAiCompatibleCloudProviderTest` | Updated J3.1 (Lead L1) | 13 | 0 | 0 | 2.186 |
| `com.aria.companion.qa.J3ModpackAndVisibilityBlackBoxTest` | Preserved J3 (QA L2) | 26 | 0 | 0 | 2.169 |
| `com.aria.companion.qa.J2CloudIntegrationBlackBoxTest` | Preserved J2 (QA L2) | 21 | 0 | 0 | 6.257 |
| `com.aria.companion.qa.J1NativeJavaBlackBoxTest` | Preserved J1 (QA L2) | 7 | 0 | 0 | 1.243 |
| `com.aria.companion.tools.DefaultInformationVisibilityPolicyTest` | Preserved J3 (TOOLS L1) | 3 | 0 | 0 | 0.003 |
| `com.aria.companion.protocol.ProtocolContractTest` | Updated J3.1 (Lead L1) | 7 | 0 | 0 | 0.006 |
| `com.aria.companion.bridge.AriaBridgeServiceNativeTest` | Preserved J1-J3 (BE L1) | 8 | 0 | 0 | 0.505 |
| `com.aria.companion.bridge.AriaBridgeServiceTest` | Preserved Legacy HTTP | 6 | 0 | 0 | 1.093 |
| `com.aria.companion.bridge.AriaHttpClientTest` | Preserved Legacy HTTP | 3 | 0 | 0 | 0.023 |
| `com.aria.companion.runtime.JavaTurnRuntimeTest` | Preserved J1/J2 (BE L1) | 14 | 0 | 0 | 0.166 |
| `com.aria.companion.providers.OfflineTestModelProviderTest` | Preserved J1-J3 (Lead L1) | 8 | 0 | 0 | 0.006 |
| `com.aria.companion.providers.CloudConfigManagerTest` | Preserved Phase0/J2 | 3 | 0 | 0 | 0.059 |
| `com.aria.companion.providers.SessionCredentialStoreTest` | Preserved Phase0/J2 | 3 | 0 | 0 | 0.003 |
| `com.aria.companion.providers.SecretRedactorTest` | Preserved J2 | 3 | 0 | 0 | 0.001 |
| `com.aria.companion.client.dialogue.DialogueViewStateTest` | Preserved J1/J2 (UX L1) | 11 | 0 | 0 | 0.011 |
| `com.aria.companion.client.dialogue.SettingsViewStateTest` | Preserved J2 (UX L1) | 8 | 0 | 0 | 0.012 |
| `com.aria.companion.game.MainHandCaptureTest` | Preserved J1 (MC L1) | 5 | 0 | 0 | 0.003 |
| `com.aria.companion.fidelity.SnapshotCaptureFidelityTest` | Preserved Snapshot | 5 | 0 | 0 | 0.019 |
| `com.aria.companion.game.AriaWorldDataAndGuardTest` | Preserved WorldData | 4 | 0 | 0 | 0.009 |
| **Total** | **`27` test classes** | **225** | **0** | **0** | **18.542** |

---

## 4. Remaining Compatibility Gaps & J3.2 / J4 Readiness

1. **Modded Machine Recipe Extraction (`OBS-J3-003` — [reports/j3_1_recipe_coverage.md](file:///home/wangziyi_google_com/aria/reports/j3_1_recipe_coverage.md))**:
   - `2,049 / 4,947` (`41.42%`) recipes remain `UNSUPPORTED`, of which `1,917` are modded machine recipes whose `Recipe.isSpecial() == true` flag caused `RuntimeRegistryAndRecipeCapture.java:535` to skip `getResultItem(registries)` and `getIngredients()`. Promoting standard-ingredient modded machines to `PARTIAL` is a clean **J3.2** generic integration candidate (`+603` immediate `PARTIAL` recipes), while Mekanism fluids/gases/chemicals, Create rollable chance/fluid/sequenced assembly, Farmer's Delight cutting tools, and Apotheosis infusion/salvaging require dedicated mod adapters.
2. **Provider Wire Filter `#Tag` Boundary**:
   - `OpenAiCompatibleCloudProvider.collectAllowedContainerStackIds` delegates tag-member filtering to `DefaultTurnEvidenceProvider` / `SaveScopedInventoryService` whenever a bundle carries `#tag` targets (since the provider has no tag registry index). End-to-end tag-projected chest queries remain filtered upstream.
3. **Unverified External / Client / Storage Scope**:
   - Real paid cloud LLM quality & latency, Windows 11 interactive OpenGL client GUI / Chinese IME (`Dist.CLIENT` + `McInsight`), and live AE2 / Refined Storage modpack JARs remain unverified in this headless Linux offline environment.
4. **Carried Non-Blocking Observations**: `OBS-J2-001` (legacy milestone tags in fallback UI strings) and `OBS-J3-002` (parallel `machine_specific:` / `machine_specific_mechanics:` keys).

**Final QA Verdict**: **APPROVED** — All `J3.1` hardening contracts (`P1-001`, `P1-002`, `P2-001`, `P2-002`) pass independent adversarial black-box, unit, real NeoForge GameTest, performance, and JAR isolation checks; `design/narrative-v1`, `STATUS.md`, and `docs/*` are untouched by QA. Ready for **J3.2 / J4**.
