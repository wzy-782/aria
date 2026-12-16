# TOOLS Role Handoff Report — Pure-Java Modpack Knowledge, Visibility & Turn Evidence (J3)

- **Role**: TOOLS (Native Java game knowledge, visibility & evidence engineer)
- **Contract revision**: `v1.5.0-java-j3` (`docs/j3_contract.md`, `ModpackKnowledgePort`, `InformationVisibilityPolicy`, `TurnEvidenceProvider`)
- **Date**: 2026-12-16

---

## 1. Changed Paths (Exclusive TOOLS Scope Only)

### Production Code (`mod/src/main/java/com/aria/companion/tools/`)
- `mod/src/main/java/com/aria/companion/tools/KnowledgeTextNormalizer.java` — Package-private pure-Java normalization, EN + CJK n-gram tokenization, untrusted single-line sanitization (stripping `§` codes & bidi/unsafe control characters), item-match scoring, and structural component-requirement matching.
- `mod/src/main/java/com/aria/companion/tools/LocalModpackKnowledgeService.java` — Public implementation of `ModpackKnowledgePort`. Builds thread-safe inverted indexes (`itemsById`, `itemsByNamespace`, `itemsByPath`, `tokenToItemIds`, `tagToItems`, `itemToTags`, `outputItemToRecipeIds`, `outputTokenToRecipeIds`, `inputItemToRecipeIds`, `inputTagToRecipeIds`) from `RuntimeKnowledgeCapture` with atomic snapshot swaps, off-thread async builder (`updateFromCaptureAsync`), generation checks, reload invalidation (`invalidate`), datapack override prioritization (`overridesVanilla` > `datapackModifiedOrAdded` > `RecipeSupportLevel`), tag resolution, component-sensitive alternative ranking, and honest downgrading/reporting of unsupported modded machines & custom ingredients.
- `mod/src/main/java/com/aria/companion/tools/DefaultInformationVisibilityPolicy.java` — Public implementation of `InformationVisibilityPolicy`. Enforces `PUBLIC` / `HIDDEN` / `UNKNOWN` classification for progression entries and container access, defaults undeterminable visibility to `UNKNOWN`, and filters `KnowledgeEvidenceBundle` prior to LLM context construction (stripping hidden progression, hidden rewards, secret unlock conditions, unexplored structures, and unopened loot containers).
- `mod/src/main/java/com/aria/companion/tools/QuestionAnalysis.java` — Package-private structured intent and subject extraction record (`HELD_ITEM`, `ITEM_USES`, `CRAFTING_RECIPE`, `MATERIAL_SHORTFALL`, `ITEM_COUNT`, `CHEST_CONTENTS`, `GENERAL_MODPACK`).
- `mod/src/main/java/com/aria/companion/tools/QuestionAnalyzer.java` — Package-private deterministic EN + ZH question classifier and item/tag subject extractor.
- `mod/src/main/java/com/aria/companion/tools/DefaultTurnEvidenceProvider.java` — Public implementation of `TurnEvidenceProvider`. Wires `ModpackKnowledgePort` + `InventoryAwarenessPort` + `InformationVisibilityPolicy` + optional progression supplier; computes recipe shortfalls and container summaries deterministically in Java; strictly honors `KnowledgeEvidenceBundle` bounds; preserves `VERIFIED_CURRENT` vs `HISTORICAL_OBSERVATION` vs `INCOMPLETE` vs `UNKNOWN` (`null` never collapses to `0`).

### JUnit 5 Tests (`mod/src/test/java/com/aria/companion/tools/`)
- `mod/src/test/java/com/aria/companion/tools/LocalModpackKnowledgeServiceTest.java` (6 tests)
- `mod/src/test/java/com/aria/companion/tools/DefaultInformationVisibilityPolicyTest.java` (3 tests)
- `mod/src/test/java/com/aria/companion/tools/DefaultTurnEvidenceProviderTest.java` (4 tests)

### Documentation
- `docs/integrations.md` — Added Section 7 documenting J3 pure-Java local modpack knowledge, visibility boundaries, and non-scope limits while preserving Sections 1–6 (McInsightMCP & Astra audit).
- `reports/TOOLS.md` — Updated with J3 handoff and preserved historical J0/v1.0.0 section below.

No shared files (`protocol/*`, `game/*`, `bridge/*`, `inventory/*`, `providers/*`, `qa/*`, `STATUS.md`, `gametest/*`, `mod/build.gradle`) were modified.

---

## 2. Exact Commands Run & Outcomes

Per Lead parallel-edit rules, `./gradlew` was **not** invoked concurrently while other workers were editing `mod/src/`. Instead, all `protocol/*`, `tools/*`, and `test/tools/*` sources were compiled directly with the project-local JDK 21 `javac --release 21` against the Gradle-cached `gson-2.10.1.jar` and JUnit Jupiter `5.10.3` JARs into a scratch directory outside `mod/build/`, and executed via `JUnitRunner`:

1. **Java 21 Compilation (`--release 21 -encoding UTF-8`)**:
   - Command: `.tools/jdk-21/bin/javac --release 21 -encoding UTF-8 -cp "$CP" -d "$SCRATCH/classes" mod/src/main/java/com/aria/companion/protocol/*.java mod/src/main/java/com/aria/companion/tools/*.java mod/src/test/java/com/aria/companion/tools/*.java "$SCRATCH/JUnitRunner.java"`
   - Outcome: Exit `0` (0 errors).
2. **JUnit 5 Test Execution (`com.aria.companion.tools`)**:
   - Command: `(cd mod && ../.tools/jdk-21/bin/java -cp "$SCRATCH/classes:$CP" JUnitRunner)`
   - Outcome: **13/13 tests passed in 283 ms** (`0` failed, `0` skipped, `0` aborted):
     - `LocalModpackKnowledgeServiceTest` (`6/6`): pure-Java zero `net.minecraft.*`/`net.neoforged.*`/HTTP boundary check; EN/ZH/ID/namespace/tag inverted index lookup; datapack recipe override prioritization, removal, reload invalidation, and stale-generation ignore; honest downgrading & reporting of modded fluid/gas/energy/multiblock/machine mechanics and custom ingredients; component-sensitive alternative ordering; concurrent readers during async generation rebuilds.
     - `DefaultInformationVisibilityPolicyTest` (`3/3`): progression `PUBLIC`/`HIDDEN`/`UNKNOWN` classification and flag checks; container access classification (unopened loot, unauthorized, unloaded chunk, undeterminable); pre-model `KnowledgeEvidenceBundle` stripping of hidden quests, leaky/unopened loot containers, and strict adherence to `MAX_*` caps.
     - `DefaultTurnEvidenceProviderTest` (`4/4`): all 6 representative EN & ZH question families (`What am I holding?`/`我在拿什么？`, `What is this item used for?`/`这个有什么用？`, `How do I craft ...?`/`怎么做...？`, `What materials am I missing?`/`做盾牌还差什么材料？`, `How many ... do I have?`/`我有多少个...？`, `What useful items are in this chest?`/`这个箱子里有什么有用的东西？`); bounded evidence with 100+ extra items; unopened loot chest restriction & `UNKNOWN` shortfall preservation (`null` never becomes `0`); live open double-chest vs historical chest vs unloaded chunk separation + graceful degradation on throwing progression supplier; component-sensitive potion shortfall matching.
3. **DEF-J3-001 Fix & Gradle Targeted Regression Verification**:
   - **Defect (`DEF-J3-001`)**: `inspectItem("#minecraft:planks", 8)` and `findRecipes("#minecraft:planks", ...)` fell through into `queryTokens` (`"minecraft"`, `"planks"`), pulling unrelated `minecraft:*` items.
   - **Fix**: Updated `LocalModpackKnowledgeService.findMatchingItems` (`normId.startsWith("#")` restricts candidates strictly to `snap.tagToItems` without token fallback), `LocalModpackKnowledgeService.collectCandidateRecipeIdsForOutput` (returns early on `#tag` lookups), and `KnowledgeTextNormalizer.scoreItemMatch` (returns `item.tags().contains(qTag) ? 850 : 0` when `!qTag.isEmpty()`), plus regression assertions in `LocalModpackKnowledgeServiceTest`.
   - **Command**: `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew test --tests "com.aria.companion.tools.*" --tests "com.aria.companion.qa.J3ModpackAndVisibilityBlackBoxTest.scenario01_itemLookupByIdNamespacePathTokensAndTags" --no-daemon`
   - **Outcome**: `BUILD SUCCESSFUL in 9s`; **13/13** `com.aria.companion.tools.*` tests passed (`LocalModpackKnowledgeServiceTest` 6/6, `DefaultInformationVisibilityPolicyTest` 3/3, `DefaultTurnEvidenceProviderTest` 4/4) and **1/1** `J3ModpackAndVisibilityBlackBoxTest.scenario01_itemLookupByIdNamespacePathTokensAndTags` passed (`0` failed, `0` skipped).

---

## 3. Public Constructors & APIs for Lead Wiring

1. **`LocalModpackKnowledgeService` (`implements ModpackKnowledgePort`)**:
   - `public LocalModpackKnowledgeService()`
   - `public LocalModpackKnowledgeService(RuntimeKnowledgeCapture initialCapture)`
   - Additional lifecycle/async helpers beyond `ModpackKnowledgePort`:
     - `public CompletableFuture<KnowledgeMetrics> updateFromCaptureAsync(RuntimeKnowledgeCapture capture)` — offloads inverted-index build onto a daemon `"aria-knowledge-indexer"` thread and atomically swaps snapshot.
     - `public void shutdown()` — stops the daemon indexer executor cleanly on server/mod shutdown.
2. **`DefaultInformationVisibilityPolicy` (`implements InformationVisibilityPolicy`)**:
   - `public DefaultInformationVisibilityPolicy()`
   - Additional helper: `public VisibilityLevel classifyProgressionFlags(boolean hiddenByMod, boolean secretUnlock, boolean unexploredStructure, boolean visibilityDeterminable)`
3. **`DefaultTurnEvidenceProvider` (`implements TurnEvidenceProvider`)**:
   - `public DefaultTurnEvidenceProvider(ModpackKnowledgePort knowledgePort, InventoryAwarenessPort inventoryPort, InformationVisibilityPolicy visibilityPolicy)`
   - `public DefaultTurnEvidenceProvider(ModpackKnowledgePort knowledgePort, InventoryAwarenessPort inventoryPort, InformationVisibilityPolicy visibilityPolicy, ProgressionSupplier progressionSupplier)` (where `DefaultTurnEvidenceProvider.ProgressionSupplier` is `(SessionContext session, String playerMessage, TurnGameContextCapture gameContext) -> List<ProgressionEntry>`)
   - `public static DefaultTurnEvidenceProvider withSessionProgression(ModpackKnowledgePort knowledgePort, InventoryAwarenessPort inventoryPort, InformationVisibilityPolicy visibilityPolicy, Function<SessionContext, List<ProgressionEntry>> sessionProgressionFn)`

---

## 4. Verified vs. Simulated / Limitations

- **Verified (Real Java 21 Code & JUnit 5)**:
  - Inverted indexing (ID, EN/ZH tokens, namespace, tags, outputs, inputs/tags), atomic generation rebuilds, datapack override prioritization, reload invalidation, modded machine honest partial/unsupported flagging, component-sensitive matching, visibility filtering, EN/ZH question resolution, and deterministic Java shortfall arithmetic against `ModpackKnowledgePort`, `InformationVisibilityPolicy`, and `TurnEvidenceProvider`.
- **Simulated / Integration Pending**:
  - `DefaultTurnEvidenceProviderTest` used an in-memory `StubInventoryService` implementing `InventoryAwarenessPort` (following Coordinator Ruling #10) while `inventory` implements `SaveScopedInventoryService` in parallel.
  - Full integrated `./gradlew test build` and live NeoForge `runGameTestServer` execution against real `RuntimeKnowledgeCapture`, real `SaveScopedInventoryService`, `AriaBridgeService`, and `OpenAiCompatibleCloudProvider` remain to be executed by Lead & QA.
- **Explicit Functional Limitations**:
  - Question subject extraction relies on deterministic EN/ZH regex wrappers + local index probing; highly conversational/ambiguous multi-clause sentences with no item mention fall back to held item or targeted block/entity.
  - Progression/quest visibility enforcement in `DefaultTurnEvidenceProvider` depends on an optional `ProgressionSupplier` wired by Lead/future mod adapters (no built-in FTB Quests/Patchouli reflection in `tools/`).

---

## 5. Legacy `v1.0.0` Python Tools Reference (Preserved)

- **Legacy Contract**: `v1.0.0` (`backend/aria/tools/{__init__,mcp_client,mcinsight_adapter,snapshot_fallback,external_docs,registry,probe}.py`, `backend/tests/tools/`).
- **Previous Outcome (2026-12-15)**: `.venv/bin/pytest -v backend/tests/tools/` (`21 passed in 1.66s`), `probe --simulated`, and `probe --live-mcp` against `mcinsight-mcp-server@0.1.0-beta.5` (MIT, 12/12 tools discovered). Preserved strictly as reference; zero Python/Node/MCP dependencies are used on the J3 pure-Java path.
