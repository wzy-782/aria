# J3 Pure-Java Modpack Data, Inventory Awareness & Visibility — Independent QA Verification Record

- **Batch / Contract**: `J3` (`v1.5.0-java-j3`, frozen in [docs/j3_contract.md](file:///home/wangziyi_google_com/aria/docs/j3_contract.md))
- **Integrated Components Verified**:
  - **MC**: `RuntimeRegistryAndRecipeCapture`, `SnapshotCapture` (`TurnGameContextCapture` / double chest / loot & chunk guards), `GameEventCapture` (`Open`/`Close`/`BreakEvent`/`OnDatapackSyncEvent`/`TagsUpdatedEvent`)
  - **TOOLS**: `LocalModpackKnowledgeService`, `DefaultInformationVisibilityPolicy`, `DefaultTurnEvidenceProvider`, `KnowledgeTextNormalizer`, `QuestionAnalyzer`
  - **INVENTORY**: `SaveScopedInventoryService`, `InventoryScopeStore`, `InventoryContainerSanitizer`, `UnsupportedStorageCatalog`
  - **Lead / BE Wiring**: `McRegistrationHooks` (`createBridgeService` 3-arg + J3 singletons + `AsyncIndexingKnowledgePort`), `AriaBridgeService` (off-thread `TurnEvidenceProvider`), `OpenAiCompatibleCloudProvider` (J3 `knowledge_evidence` bounded serialization + `serializeNulls()` + `EvidenceRef`s), `OfflineTestModelProvider` (J3 summary + Phase 0 `MainHandState` + J1 compatibility), `J3ModpackAndVisibilityGameTests`
- **Role / Independence**: QA (zero edits to production code, `protocol/*`, `STATUS.md`, `mod/build.gradle`, `J1NativeJavaBlackBoxTest.java`, `J2CloudIntegrationBlackBoxTest.java`, `qa/j1_verification.md`, or `qa/j2_verification.md`; zero `.env` reads; `ARIA_LLM_API_KEY` explicitly unset across all commands; zero external network requests; zero Python or Node.js processes started)
- **Verification Date**: `2026-12-16`
- **Independent Verdict**: **APPROVED** (`0` open blocking defects; `1` defect found & verified closed: `DEF-J3-001`; `1` dedicated-server log observation found & verified closed: `OBS-J3-001`; **195/195** JUnit 5 passed including **26/26** new independent QA L2 black-box scenarios; **10/10** real NeoForge `1.21.1` `@GameTest`s passed; JAR bytecode & isolation audit passed)

---

## 1. Verification Layer Taxonomy & Explicit Mock-vs-Real Boundaries

| Layer Tag | Exact Scope Exercised | Mock / Boundary Conditions |
|---|---|---|
| **L1 单测** | Pure-Java JUnit 5 unit suites for MC (`RuntimeRegistryAndRecipeCaptureTest`, `TurnContextAndContainerCaptureTest`, `MainHandCaptureTest`, `AriaWorldDataAndGuardTest`), TOOLS (`LocalModpackKnowledgeServiceTest`, `DefaultInformationVisibilityPolicyTest`, `DefaultTurnEvidenceProviderTest`), INVENTORY (`SaveScopedInventoryServiceTest`), BE/UX/Lead (`ProtocolContractTest`, `OpenAiCompatibleCloudProviderTest`, `OfflineTestModelProviderTest`, `JavaTurnRuntimeTest`, `AriaBridgeServiceNativeTest`, `CloudConfigManagerTest`, `SessionCredentialStoreTest`, `SecretRedactorTest`, `DialogueViewStateTest`, `SettingsViewStateTest`, plus legacy HTTP/fidelity unit tests). | In-memory captures/doubles at MC server boundaries where noted by module suites. |
| **L2 纯 Java 黑盒集成（本地 127.0.0.1 Mock HTTP）** | Independent QA suite [J3ModpackAndVisibilityBlackBoxTest.java](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J3ModpackAndVisibilityBlackBoxTest.java) (`26` scenarios) + preserved [J2CloudIntegrationBlackBoxTest.java](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J2CloudIntegrationBlackBoxTest.java) (`21`) + preserved [J1NativeJavaBlackBoxTest.java](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/J1NativeJavaBlackBoxTest.java) (`7`). Drives `DialogueViewState` → `McRegistrationHooks.createBridgeService(...)` → `AriaBridgeService` → `DefaultTurnEvidenceProvider` → `LocalModpackKnowledgeService` + `SaveScopedInventoryService` + `DefaultInformationVisibilityPolicy` → `JavaTurnRuntime` → `OpenAiCompatibleCloudProvider` / `OfflineTestModelProvider`. | Ephemeral loopback `127.0.0.1` `HttpServer` mocks only; zero Python, zero Node.js, port `8765` verified closed, zero real API keys, synthetic modpack/container fixtures. |
| **L3 真实 MC GameTest** | Headless Minecraft `1.21.1` + NeoForge `21.1.268` `GameTestServer` (`runGameTestServer`) with **22 real loaded mods** (`Create 6.0.10`, `Mekanism 10.7.19`, `Curios 9.6.1+1.21.1`, `Artifacts 13.2.5`, `Apotheosis 8.9.0`, `Apothic*`, `Farmer's Delight 1.3.4`, `JEI 19.76.1.484`, `Patchouli`, `McInsight 0.1.0-beta.5`, etc.) executing `AriaItemRegistryGameTests` (`6`) + `J3ModpackAndVisibilityGameTests` (`4`). | Uses real `BuiltInRegistries.ITEM`, real `RecipeManager`, real temporary world datapack reload, real double-chest/unopened-loot/`BlockEvent.BreakEvent`/unloaded-chunk `ServerLevel` APIs, and `127.0.0.1` mock HTTP for end-to-end LLM transport. |
| **产物与安全隔离审计** | Direct build & inspection of `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` using JDK 21 `javap -v`, ZIP entry inspection, and bytecode/secret/import scanning. | Built artifact audit; no external distribution. |
| **未验证项** | 1. **真实外部云端模型推理质量**：未连接真实外部付费云端 API（无真实模型对复杂整合包回答自然度/准确率评估）。<br>2. **Windows 11 交互式客户端 GUI 与中文输入法**：无头 Linux 容器无 `DISPLAY`/OpenGL；未测试客户端实时渲染及 `McInsight` 客户端 HTTP（`Dist.CLIENT`）。<br>3. **实装 AE2 / Refined Storage 模组运行**：GameTest 加载 22 个模组不含 AE2/RS JAR，未实装测试其运行时方块实体，仅验证对未支持网络存储的显式边界标记与不编造。 | Explicitly excluded due to zero-spend / headless Linux / test modpack scope. |

---

## 2. Independent Final Command Execution Log (Post-Fix Clean Runs)

| # | Command | Actual Layer | Result | Exact Observed Counts / Output |
|---|---|---|---|---|
| 1 | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon` | **L1 单测 + L2 纯 Java 黑盒集成** | **PASS** (`BUILD SUCCESSFUL in 29s`) | **195/195 passed** (`0 failed, 0 errors, 0 skipped`). Toolchain verified: Gradle `8.14.2`, JDK `21.0.13.1+2-LTS` (`release=21` on `compileJava`, `compileTestJava`, `compileGametestJava`, `test`, `runGameTestServer`). Port `8765` verified closed. |
| 2 | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon` | **L3 真实 MC GameTest** | **PASS** (`BUILD SUCCESSFUL in 22s`) | **10/10 real `@GameTest` passed in `4.336 s`** (`22` mods, `2,749` items, `4,947` recipes). `0` `RuntimeDistCleaner` / `LocalPlayer` / `[Server thread/ERROR]` occurrences after `OBS-J3-001` fix. Real datapack reload generation `2 -> 3 -> 4` verified. |
| 3 | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew jar --no-daemon` + JAR bytecode/isolation scan (`javap -v`) | **产物与安全隔离审计** | **PASS** (`BUILD SUCCESSFUL in 4s`) | `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`: **`550,210` bytes**, SHA-256 `a1fec4506e20ca06021de9080132605a379f39a2fe28a46dc220369bf6b03113`, `210` entries (`192` files: `187` Java 21 `major=65` classes + `5` resources), `0` gametest/third-party/secrets, `0` client refs across `164` common classes, `0` MC/HTTP refs in `tools/*` & `inventory/*`. |

### Exact JUnit 5 Per-Class Breakdown (`195/195` passed — `77` new J3 + `118` preserved J1/J2/pre-existing)

| Test Class | Category | Layer | Tests | Failed | Skipped | Time (s) |
|---|---|---|---:|---:|---:|---:|
| `com.aria.companion.qa.J3ModpackAndVisibilityBlackBoxTest` | **New J3 (QA)** | **L2 纯 Java 黑盒集成** | 26 | 0 | 0 | 2.699 |
| `com.aria.companion.inventory.SaveScopedInventoryServiceTest` | New J3 (INVENTORY) | L1 单测 | 17 | 0 | 0 | 0.018 |
| `com.aria.companion.tools.LocalModpackKnowledgeServiceTest` | New J3 (TOOLS) | L1 单测 | 6 | 0 | 0 | 0.021 |
| `com.aria.companion.tools.DefaultTurnEvidenceProviderTest` | New J3 (TOOLS) | L1 单测 | 4 | 0 | 0 | 0.008 |
| `com.aria.companion.tools.DefaultInformationVisibilityPolicyTest` | New J3 (TOOLS) | L1 单测 | 3 | 0 | 0 | 0.003 |
| `com.aria.companion.game.TurnContextAndContainerCaptureTest` | New J3 (MC) | L1 单测 | 6 | 0 | 0 | 0.010 |
| `com.aria.companion.game.RuntimeRegistryAndRecipeCaptureTest` | New J3 (MC) | L1 单测 | 5 | 0 | 0 | 0.090 |
| `com.aria.companion.bridge.AriaBridgeServiceNativeTest` | +1 J3 (+7 J1/J2) | L1 单测 | 8 | 0 | 0 | 0.507 |
| `com.aria.companion.protocol.ProtocolContractTest` | +2 Phase0/J3 (+5 J1/J2) | L1 单测 | 7 | 0 | 0 | 0.006 |
| `com.aria.companion.providers.OpenAiCompatibleCloudProviderTest` | +3 Phase0/J3 (+9 J2) | L1 单测 | 12 | 0 | 0 | 2.159 |
| `com.aria.companion.providers.OfflineTestModelProviderTest` | +2 Phase0/J3 (+6 J1) | L1 单测 | 8 | 0 | 0 | 0.005 |
| `com.aria.companion.providers.CloudConfigManagerTest` | +1 Phase0 (+2 J2) | L1 单测 | 3 | 0 | 0 | 0.056 |
| `com.aria.companion.providers.SessionCredentialStoreTest` | +1 Phase0 (+2 J2) | L1 单测 | 3 | 0 | 0 | 0.003 |
| `com.aria.companion.qa.J2CloudIntegrationBlackBoxTest` | Preserved J2 (QA, untouched) | L2 纯 Java 黑盒集成 | 21 | 0 | 0 | 6.258 |
| `com.aria.companion.qa.J1NativeJavaBlackBoxTest` | Preserved J1 (QA, untouched) | L2 纯 Java 黑盒集成 | 7 | 0 | 0 | 1.242 |
| `com.aria.companion.runtime.JavaTurnRuntimeTest` | Preserved J1/J2 (BE) | L1 单测 | 14 | 0 | 0 | 0.169 |
| `com.aria.companion.client.dialogue.DialogueViewStateTest` | Preserved J1/J2 (UX) | L1 单测 | 11 | 0 | 0 | 0.019 |
| `com.aria.companion.client.dialogue.SettingsViewStateTest` | Preserved J2 (UX) | L1 单测 | 8 | 0 | 0 | 0.014 |
| `com.aria.companion.providers.SecretRedactorTest` | Preserved J2 (BE) | L1 单测 | 3 | 0 | 0 | 0.001 |
| `com.aria.companion.game.MainHandCaptureTest` | Preserved J1 (MC) | L1 单测 | 5 | 0 | 0 | 0.004 |
| `com.aria.companion.bridge.AriaBridgeServiceTest` | Pre-existing Legacy HTTP | L1 单测 | 6 | 0 | 0 | 1.094 |
| `com.aria.companion.fidelity.SnapshotCaptureFidelityTest` | Pre-existing Snapshot | L1 单测 | 5 | 0 | 0 | 0.021 |
| `com.aria.companion.game.AriaWorldDataAndGuardTest` | Pre-existing WorldData | L1 单测 | 4 | 0 | 0 | 0.009 |
| `com.aria.companion.bridge.AriaHttpClientTest` | Pre-existing Legacy HTTP | L1 单测 | 3 | 0 | 0 | 0.030 |
| **Total** | **77 new J3 + 118 J1/J2/pre-existing** | **L1 + L2** | **195** | **0** | **0** | **14.43s sum** |

---

## 3. 26-Scenario L2 Matrix & L3 Real GameTest Acceptance Matrix

| # | Requirement / Scenario | Independent Evidence | Verified Layer(s) | Status |
|---|---|---|---|---|
| 01 | Item lookup by ID, namespace, path, EN/ZH tokens & strict `#tag` lookup (`DEF-J3-001` caught & verified fixed) | `scenario01_itemLookupByIdNamespacePathTokensAndTags` + `LocalModpackKnowledgeServiceTest` + `j3RuntimeRegistryRecipeAndModdedSupportAudit` | L1, L2, L3 | **PASS** |
| 02 | Standard recipe types (shaped, shapeless, smelting, stonecutting, smithing) & `#tag` / `getAvailableAlternatives` | `scenario02_standardRecipeTypesAndTagAlternatives` + `j3RuntimeRegistryRecipeAndModdedSupportAudit` | L1, L2, L3 | **PASS** |
| 03 | Datapack recipe override precedence (`overridesVanilla` / `datapackModifiedOrAdded` governs recipe & shortfall) | `scenario03_datapackRecipeOverridePrecedence` + `j3RealDatapackRecipeOverrideAndRemovalAndReload` (real `minecraft:shield` copper override) | L1, L2, L3 | **PASS** |
| 04 | Datapack reload recipe removal, `invalidate()`, & atomic generation increment | `scenario04_datapackReloadRemovalAndAtomicGenerationSwap` + `j3RealDatapackRecipeOverrideAndRemovalAndReload` (gen `2 -> 3 -> 4`, `aria_j3_test:copper_torch` removed) | L1, L2, L3 | **PASS** |
| 05 | Multiple recipes for same output & bounded `findRecipes`/`findItemUses` (`MAX_RECIPES=8`, `MAX_USAGES=10`) | `scenario05_multipleRecipesSameOutputAndBoundedUsages` | L1, L2 | **PASS** |
| 06 | Component-sensitive item variants (`potion`, enchantments, durability, custom names) in inventory & recipes | `scenario06_componentSensitiveVariantsAndRecipeMatching` + `j3RealContainerDoubleChestLootAndChunkUnloadEndToEnd` | L1, L2, L3 | **PASS** |
| 07 | Honest modded machine classification (`SUPPORTED` vs `PARTIAL` vs `UNSUPPORTED`) & `unsupportedMechanics` | `scenario07_honestModdedMachinePartialAndUnsupportedMechanics` + `j3RuntimeRegistryRecipeAndModdedSupportAudit` (`2,867` / `31` / `2,049`) | L1, L2, L3 | **PASS** |
| 08 | Multi-stack summation (`17+25+64=106`) & component-variant separation | `scenario08_multiStackSummationAndVariantSeparation` + `j3RealContainerDoubleChestLootAndChunkUnloadEndToEnd` (`17+25=42` iron, `2` potion variants) | L1, L2, L3 | **PASS** |
| 09 | Double chest canonicalization (left/right half identical `canonicalKey()`), single-chest supersede & carried slot exclusion | `scenario09_doubleChestCanonicalizationAndSingleChestSupersede` + `j3RealContainerDoubleChestLootAndChunkUnloadEndToEnd` | L1, L2, L3 | **PASS** |
| 10 | Repeated container observation dedup & chest-to-pocket item movement (no phantom doubling) | `scenario10_repeatedObservationDedupAndChestToPocketMove` | L1, L2 | **PASS** |
| 11 | Epistemic separation: carried (`VERIFIED_CURRENT`) vs live open vs historical (`HISTORICAL_OBSERVATION` w/ `observedAtMs`) vs `UNKNOWN` | `scenario11_epistemicSeparationCarriedLiveOpenHistoricalUnknown` + `j3RealContainerDoubleChestLootAndChunkUnloadEndToEnd` | L1, L2, L3 | **PASS** |
| 12 | Unloaded chunks (`chunk_unloaded`, zero force-loading) & `BlockEvent.BreakEvent` invalidation | `scenario12_unloadedChunksAndBrokenContainerInvalidation` + `j3RealContainerDoubleChestLootAndChunkUnloadEndToEnd` (`!level.isLoaded(unloadedPos)`) | L1, L2, L3 | **PASS** |
| 13 | `UNKNOWN` (`MainHandState.UNKNOWN` + `carriedStatus=UNKNOWN`) emits JSON `null` (never `0`, empty, or `false`) | `scenario13_unknownStateNeverSilentlyCollapsesToZeroOrEmpty` | L1, L2 | **PASS** |
| 14 | Unsupported storage systems (AE2 ME, Refined Storage, Ender/dimensional) documented & explicitly marked `UNKNOWN` | `scenario14_unsupportedStorageNetworksAe2RefinedEnder` | L1, L2 | **PASS** |
| 15 | Strict `(saveId, playerUuid)` isolation & session switch / world leave zero cross-talk | `scenario15_strictSaveAndPlayerIsolationPlusSessionSwitch` + `SaveScopedInventoryServiceTest` | L1, L2 | **PASS** |
| 16 | Hidden quests, hidden rewards & secret unlocks stripped BEFORE LLM context serialization | `scenario16_hiddenProgressionQuestsAndRewardsBlockedBeforeLlm` + `j3FullEndToEndTurnWithMockHttpAndVisibilityAndPerf` | L1, L2, L3 | **PASS** |
| 17 | Unopened loot chests (`RandomizableContainerBlockEntity` / `lootTable != null`) & unexplored structures stay `UNKNOWN`, `stacks=[]` | `scenario17_unopenedLootChestsAndUnexploredStructuresRestricted` + `j3RealContainerDoubleChestLootAndChunkUnloadEndToEnd` | L1, L2, L3 | **PASS** |
| 18 | Untrusted item names, lore, books & container labels sanitized (`§` stripped, `action.type == "NONE"`) | `scenario18_untrustedItemNamesLoreBooksPromptInjectionGuard` | L1, L2 | **PASS** |
| 19 | Bounded context & anti-dump (`MAX_*` bundle limits, zero unrelated chest dump, `<= 65,536`B HTTP request) | `scenario19_boundedContextAntiDumpAnd65KbPayloadLimit` + `j3FullEndToEndTurnWithMockHttpAndVisibilityAndPerf` (`13,584`B) | L1, L2, L3 | **PASS** |
| 20 | Zero web search, zero Python/Node, port `8765` closed, zero API key leakage, non-blocking loopback check | `scenario20_zeroWebSearchZeroPythonNodeAndSecretIsolation` | L1, L2 | **PASS** |
| 21 | Representative ZH & EN questions across all 6 player archetypes (`HELD_ITEM`, `ITEM_USES`, `CRAFTING_RECIPE`, `MATERIAL_SHORTFALL`, `ITEM_COUNT`, `CHEST_CONTENTS`) | `scenario21_representativeZhAndEnPlayerQuestionsEndToEnd` + `j3FullEndToEndTurnWithMockHttpAndVisibilityAndPerf` | L1, L2, L3 | **PASS** |
| 22 | Deterministic Java shortfall math across stacked items & `#tag` alternatives | `scenario22_deterministicJavaShortfallMathAcrossTagsAndStacks` | L1, L2 | **PASS** |
| 23 | Zero cloud calls & zero per-tick scanning on container open/close, break, reload, ordinary events, local commands; `JAVA_LIVE` fail-closed | `scenario23_zeroCloudCallsOnContainerEventsReloadAndLocalCommands` + `J1/J2` preserved suites | L1, L2 | **PASS** |
| 24 | Concurrent indexing reloads, turn cancellation & save switch safety (zero exceptions/torn state/late bleed) | `scenario24_concurrentIndexingReloadCancelAndSaveSwitchSafety` | L1, L2 | **PASS** |
| 25 | Real performance, memory, lookup latency, evidence overhead & payload budget measurements | `scenario25_realPerformanceMemoryLatencyAndPayloadBenchmark` + `j3FullEndToEndTurnWithMockHttpAndVisibilityAndPerf` | L2, L3 | **PASS** |
| 26 | JAR security, Java 21 bytecode (`major=65`), zero client refs in common classes & zero MC imports in `tools`/`inventory` | `scenario26_sourceIsolationZeroClientRefsInCommonJ3AndZeroExternalProcesses` + JAR audit script (`javap -v`) | L2, JAR audit | **PASS** |

---

## 4. Measured Performance, Memory, Coverage & Unsupported Categories

### 4.1 Real L3 NeoForge 22-Modpack Measurements (`reports/gametest/j3_gametest_metrics.json` & `summary.md`)

- **Registered Items (`BuiltInRegistries.ITEM`)**: `2,749` (`2,748` tested ok, `100.00%` recognition, `90/90` durability, `97/97` attributes, `126/126` food, `188/188` non-vanilla DataComponent keys, `0` serialization failures)
- **Tags & Loaded Recipes**: `708` item tags, `4,947` recipes across `7` vanilla + `47` modded `RecipeType`s (`92.52%` = `2,053/2,219` producible items with extractable ingredients)
- **Honest Recipe Support Breakdown (`LocalModpackKnowledgeService` on 4,947 live recipes)**:
  - `SUPPORTED`: **`2,867`**
  - `PARTIAL`: **`31`** (extractable item inputs + machine/energy/fluid/chance mechanics)
  - `UNSUPPORTED`: **`2,049`** (incl. `dynamic_special_crafting: 1,944`, `dynamic_or_empty_output: 64` -> `dynamic_or_empty_output: 2,026`, plus `gas_or_chemical_mechanics: 453`, `energy_required: 1,262`, `kinetic_energy: 550`, `fluid_mechanics: 148`, `chance_based_output: 175`, `tool_action_required: 105`, `modded_altar_or_enchanting_mechanics: 87`, `multiblock: 42`, `heat_required: 34`, `multiblock_or_process_mechanics: 26`, `custom_machine_inputs_unextractable: 23`, `dynamic_armor_trim_output: 18`, `custom_ingredient:gemingredient: 2`, `custom_ingredient:spawneggingredient: 1`, and per-machine `machine_specific:*` / `machine_specific_mechanics:*` tags)
- **Real L3 Latencies & Payload**:
  - Server-thread registry/recipe capture (`captureDurationMs`): **`186 ms`**
  - Off-thread index build (`indexBuildDurationMs`): **`59 ms`**
  - Sample 3-query sequence (`inspectItem` + `findRecipes` + `findItemUses`): **`27,133 µs` (`27.13 ms`)**
  - Server-thread `captureTurnContextOnServerThread` (`serverThreadCaptureMicros`): **`626 µs` (`0.626 ms`)**
  - Full E2E mock turn latency (`fullTurnLatencyMs`): **`43 ms`**
  - Outbound HTTP request body size (`outboundHttpRequestBytes`): **`13,584` bytes** (`20.7%` of `65,536`-byte limit)

### 4.2 L2 Scale Benchmark (`J3ModpackAndVisibilityBlackBoxTest#scenario25`, Synthetic `3,000` Items / `5,000` Recipes / `504` Tags / `100` Containers = `2,700` Stacks)

- **Index Build Time**: wall **`82 ms`** (`serviceBuildMs = 61 ms`)
- **Heap Delta (GC-settled before/after `updateFromCapture`)**: **`80.50 MB`** *(JVM heap delta upper bound including transient GC allocations, not a retained-set profiler snapshot)*
- **3-Query Lookup Latency (`inspectItem` + `findRecipes` + `findItemUses`, 100 runs)**: **P50 `7,480 µs` (`7.48 ms`)**, **P95 `11,421 µs` (`11.42 ms`)**
- **Evidence Bundle Resolution (`DefaultTurnEvidenceProvider.resolveEvidence`, 100 runs)**: **P50 `5,495 µs` (`5.50 ms`)**, **P95 `9,937 µs` (`9.94 ms`)**
- **Serialized `KnowledgeEvidenceBundle` JSON Size**: **`4,567` bytes**

### 4.3 Documented Unsupported Storage Systems (`SaveScopedInventoryService`)

- `AE2 ME Networks` (`ae2` / `appliedenergistics2`)
- `Refined Storage Grids` (`refinedstorage`)
- `Ender/dimensional mod storage networks` (`enderstorage`, `dimstorage`, `mekanism:qio`, `entangled`, `toms_storage`, `integratedterminals`)

---

## 5. Defects Found & Fixed + Non-Blocking Observations

### Closed During J3 QA
1. **`DEF-J3-001` (Medium — Owner: `tools`, Verified Closed)**: `LocalModpackKnowledgeService.findMatchingItems` previously fell through into `queryTokens(rawQuery)` for `#namespace:tag` queries, allowing `KnowledgeTextNormalizer.scoreItemMatch` to match unrelated `namespace:*` items (`inspectItem("#minecraft:planks", 8)` returned 8 items instead of 2). Fixed by `tools` in `LocalModpackKnowledgeService` and `KnowledgeTextNormalizer`; verified in `scenario01` (`26/26` pass) and `LocalModpackKnowledgeServiceTest` (`6/6` pass).
2. **`OBS-J3-001` (Low — Owner: `mc`, Verified Closed)**: Calling `item.appendHoverText(...)` across all `2,749` items on `Dist.DEDICATED_SERVER` triggered NeoForge `RuntimeDistCleaner` `[Server thread/ERROR]` logs for third-party items referencing `LocalPlayer`. Fixed by `mc` gating non-vanilla `appendHoverText` behind `!FMLEnvironment.dist.isDedicatedServer()` while preserving vanilla `minecraft:*` tooltips and `DataComponents.LORE`/`FoodProperties`/durability hints; re-verified `0` `RuntimeDistCleaner`/`[Server thread/ERROR]` hits in `runGameTestServer`.

### Remaining Non-Blocking Observations (Tracked for J4/J7 Polish)
1. **`OBS-J2-001` (Carried forward, cosmetic)**: `AriaBridgeService.java:770` (`"纯 Java 正式模式（J2 接入云端模型）"`) and `JavaTurnRuntime.java:58` (`"尚未在 J1 接入"`) still contain milestone labels in unconfigured fallback strings.
2. **`OBS-J3-002` (Low, cosmetic telemetry)**: `RuntimeRegistryAndRecipeCapture` emits `machine_specific:<type>` and `LocalModpackKnowledgeService` emits `machine_specific_mechanics:<type>` for the same modded recipe types (`j3_gametest_metrics.json`), creating two parallel category keys per machine type. Unifying the prefix in J4/J7 will make category summaries cleaner.
