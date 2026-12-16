# J3 Frozen Shared Contract — Modpack Data, Inventory Awareness & Visibility (`v1.5.0-java-j3`)

- **Owner**: Lead Coordinator (`com.aria.companion.protocol.*`, `AriaConfig`, `McRegistrationHooks`, `AriaBridgeService` wiring, `OpenAiCompatibleCloudProvider` context integration, `mod/src/gametest/`)
- **Compatibility**: Strictly additive to `v1.3.0-java-j1` and `v1.4.0-java-j2`. Existing J1/J2 tests and `LEGACY_PYTHON_HTTP` remain backward-compatible.
- **Goal**: Enable pure-Java modpack item/recipe understanding, save-scoped & player-scoped inventory awareness, and strict information visibility filtering with **zero Python, zero Node.js, zero external MCP daemon, zero background cloud calls, and zero hidden-progression/spoiler leaks**.

---

## 1. Phase 0 Fixes Frozen into `v1.5.0-java-j3`

1. **`MainHandState` (`PRESENT`, `EMPTY`, `UNKNOWN`)**:
   - `MainHandCaptureResult` and `NativeTurnRequest` carry explicit `MainHandState`.
   - Capture failures (`server_unavailable`, `player_offline`, `session_stale`, `snapshot_null`, `main_hand_capture_error`) always map to `MainHandState.UNKNOWN` (never `EMPTY`).
   - `OpenAiCompatibleCloudProvider` and `OfflineTestModelProvider` preserve `PRESENT` / `EMPTY` / `UNKNOWN` through prompt context JSON and `EvidenceRef` (`verified=false` when `UNKNOWN`).
2. **Credential-Revision & Opaque Identity (`SessionCredentialStore` / `CloudConfigManager`)**:
   - `SessionCredentialStore` maintains a monotonic `activeRevision` and per-instance random-salted SHA-256 `opaqueKeyDigest` in memory only (never persisted or exposed).
   - `CloudConfigManager.testConnectionAsync` binds test results to `(endpointBindingKey|modelId, testedCredentialRevision)` so tests using unsaved or stale credentials never overwrite the status of unrelated saved credentials.
3. **Non-Blocking Loopback Host Validation (`CloudProviderConfig.isLoopbackHost` & `AriaConfig.isLoopback`)**:
   - Completely removes `InetAddress.getByName` blocking DNS calls from UI validation.
   - Permits `http://` strictly for syntactically validated loopback literals (`localhost`, strict decimal IPv4 `127.0.0.0/8`, strict IPv6 `::1` / `0:0:0:0:0:0:0:1`), rejecting obfuscated octal/integer literals and unresolvable hostnames instantaneously.

---

## 2. Frozen J3 Shared Data Contracts (`com.aria.companion.protocol`)

Every J3 query must distinguish `EvidenceStatus`:
- `VERIFIED_CURRENT` — directly captured from current live game state / active loaded registries.
- `HISTORICAL_OBSERVATION` — previously observed container/snapshot with explicit `observedAtMs` timestamp.
- `INCOMPLETE` — bounded/truncated or partial machine/component support with explicit reasons.
- `UNKNOWN` — unavailable, unloaded chunk, destroyed/replaced, restricted, or undeterminable; **unknown must never silently become `0`, empty, `false`, or "unavailable-in-game"**.

### 2.1 Freshness, Completeness & Item/Recipe Models
- `EvidenceStatus`, `DataFreshness(status, Long observedAtMs, Long freshnessMs, source, unknownReason)`, `CompletenessInfo(complete, totalCount, returnedCount, truncated, omittedReasons, unsupportedCategories)`
- `ItemIdentity(itemId, namespace, path, displayName, description, tags, registered)`
- `ItemStackData(itemId, displayName, count, damage, maxDamage, enchantments, components, componentSignature)` — deterministic `componentSignature` distinguishes component-sensitive variants (potions, damage, enchantments, custom names, custom components) while collapsing identical stacks.
- `IngredientAlternative(itemId, displayName, requiredComponents)`
- `RecipeIngredientSpec(slotIndex, kind, tagId, alternatives, count, customOrUnsupported, unsupportedReason, rawSummary)`
- `RecipeOutputSpec(itemId, displayName, count, components, dynamicOrEmpty)`
- `RecipeSupportLevel` (`SUPPORTED`, `PARTIAL`, `UNSUPPORTED`)
- `RecipeRecord(recipeId, recipeType, modNamespace, categoryLabel, supportLevel, inputs, outputs, datapackModifiedOrAdded, overridesVanilla, unsupportedMechanics, source)`
- `ItemUsageEntry(recipeId, recipeType, modNamespace, supportLevel, roleInRecipe, outputs, unsupportedMechanics)`
- `RuntimeKnowledgeCapture(generation, capturedAtMs, registeredItems, tagToItemIds, loadedRecipes, unsupportedCategories, complete, unknownReasons)`

### 2.2 Inventory & Container Models (Save-Scoped & Player-Scoped)
- `StorageLocationKind` (`CARRIED_HANDS_AND_EQUIPMENT`, `CARRIED_INVENTORY`, `VERIFIED_CONTAINER`, `HISTORICAL_CONTAINER`, `UNKNOWN_CONTAINER`)
- `ContainerIdentity` — deterministic canonical keys for single containers (`dim:x,y,z`) and double chests (`double:dim:minX,minY,minZ+maxX,maxY,maxZ` regardless of which half is opened), strictly scoped by `(saveId, playerUuid)`.
- `ObservedContainerRecord(identity, status, Long observedAtMs, stacks, unsupportedReasons, unknownReason)`
- `AggregatedItemCount(itemId, displayName, componentSignature, componentSensitive, Integer verifiedCarriedCount, Integer verifiedAccessibleStorageCount, Integer historicalObservedStorageCount, boolean hasUnknownSources, List<String> unknownReasons, Long latestObservedAtMs)`
- `InventoryEvidenceSnapshot(saveId, playerUuid, capturedAtMs, carriedStatus, carriedEquipmentAndHands, carriedInventory, containers, itemTotals, unknownReasons, unsupportedSystems)`
- `MaterialShortfallEntry` — deterministic Java shortfall computation where `missingFromCarried` remains `null` if `verifiedCarriedCount` is `null`.

### 2.3 Visibility & Turn Context Models
- `VisibilityLevel` (`PUBLIC`, `HIDDEN`, `UNKNOWN`)
- `ProgressionEntry` — defensively clears `title`, `summary`, `visibleRewards`, and `visibleRequirements` whenever `visibility != PUBLIC`.
- `InformationVisibilityPolicy` — port filtering progression, container access, and `KnowledgeEvidenceBundle` before LLM context construction.
- `KnowledgeEvidenceBundle` — strictly bounded, visibility-filtered, question-relevant evidence (`MAX_MATCHED_ITEMS=8`, `MAX_RECIPES=8`, `MAX_USAGES=10`, `MAX_SHORTFALLS=16`, `MAX_ITEM_COUNTS=12`, `MAX_RELEVANT_CONTAINERS=4`, `MAX_PUBLIC_PROGRESSION=6`).
- `TurnGameContextCapture` — server-thread immutable capture extending `MainHandCaptureResult` with offhand, equipment/accessories, carried inventory, target block/entity, target container identity, and currently open container snapshot.

---

## 3. Shared Ports & Exclusive J3 Ownership Map

| Role / Worker | Exclusive Write Scope | Consumes / Implements |
|---|---|---|
| **Lead (`coordinator`)** | `docs/`, `README.md`, `STATUS.md`, `com.aria.companion.protocol.*`, `AriaConfig`, `AriaMod`, `AriaClientMod`, `McRegistrationHooks`, `AriaBridgeService` J3 wiring, `OpenAiCompatibleCloudProvider` / `OfflineTestModelProvider` J3 context serialization, `mod/src/gametest/` | Freezes contracts, resolves integration, builds JAR, updates `STATUS.md` |
| **Worker `mc`** | `com.aria.companion.game.*` (excluding `McRegistrationHooks`), `com.aria.companion.bridge.GameThreadBridge`, matching tests in `mod/src/test/java/com/aria/companion/game/`, `reports/MC.md` | Captures live registered items, tags, `RecipeManager` recipes (incl. datapack overrides/removals), double-chest/container snapshots, break/reload invalidation on server thread without force-loading chunks or scanning every tick |
| **Worker `tools`** | `com.aria.companion.tools.*`, matching tests in `mod/src/test/java/com/aria/companion/tools/`, `docs/integrations.md`, `reports/TOOLS.md` | Implements `ModpackKnowledgePort`, `InformationVisibilityPolicy`, `TurnEvidenceProvider`, bounded local indexing with reload invalidation, honest unsupported fluid/gas/energy/multiblock reporting, zero web search |
| **Worker `inventory`** | `com.aria.companion.inventory.*`, matching tests in `mod/src/test/java/com/aria/companion/inventory/`, `reports/INVENTORY.md` | Implements `InventoryAwarenessPort`: stack aggregation, component-sensitive distinction, container & double-chest deduplication, carried vs verified vs historical vs unknown separation, save/player isolation, unopened loot restriction, unsupported storage docs |
| **Worker `qa`** | `qa/`, `mod/src/test/java/com/aria/companion/qa/`, `reports/QA.md` | Independent 26+ scenario black-box verification, serialized LLM context leak checks, real NeoForge GameTest & real mod verification, real performance measurements |

---

## 4. Service Ports & Integrated Data-Flow Architecture

```text
Minecraft Server Thread
  ├── ServerStartedEvent / OnDatapackSyncEvent / TagsUpdatedEvent
  │     └── GameEventCapture -> RuntimeRegistryAndRecipeCapture.captureFrom(...)
  │           -> AsyncIndexingKnowledgePort.updateFromCapture -> LocalModpackKnowledgeService.updateFromCaptureAsync(...) [aria-knowledge-indexer]
  ├── PlayerContainerEvent.Open/Close / BlockEvent.BreakEvent
  │     └── GameEventCapture -> SnapshotCapture.captureOpenContainerOnServerThread(...) / handleBlockBreakInvalidation(...)
  │           -> SaveScopedInventoryService (dedup double chests, exclude player slots, purge destroyed chests)
  └── Player turn: AriaBridgeService.sendMessageNative(...)
        -> GameThreadBridge.captureTurnContextAsync(session) [Server Thread: < 1 ms]
        -> AriaBridgeService backgroundExecutor [Off-Thread]
             -> DefaultTurnEvidenceProvider.resolveEvidence(session, msg, gameContext)
                  -> LocalModpackKnowledgeService + SaveScopedInventoryService + DefaultInformationVisibilityPolicy
             -> NativeTurnRequest.withKnowledgeEvidence(KnowledgeEvidenceBundle)
             -> OpenAiCompatibleCloudProvider (CONTEXT_GSON.serializeNulls(), <= 18,432 B bundle / <= 65,536 B total)
```

### Frozen Service Contracts & Rulings
1. **No Main-Hand/Carried Double Counting**: `TurnGameContextCapture.carriedInventory()` holds all 36 `Inventory.items` slots (including the active main-hand hotbar slot), while `offHandItem()` and `equipmentAndAccessories()` are disjoint. `InventoryAwarenessPort` sums `carriedInventory + offHandItem + equipmentAndAccessories` without adding `mainHand` a second time.
2. **Concrete Item ID vs. `#Tag` Aggregation (`countItems`)**: Concrete item ID targets return one `AggregatedItemCount` row per distinct `(itemId, componentSignature)` variant; normalized `#namespace:tag` targets return one combined tag row (`itemId = "#" + tag`, `componentSignature = "tag"`). When 0 stacks match, explicit placeholder rows preserve `null` (when carried/storage is `UNKNOWN`) vs. `0` (when `VERIFIED_CURRENT`), never collapsing unknown into `0`.
3. **Conservative Restriction & Unload Markers**: `SnapshotCapture` emits `unopened_loot_container_restricted` before calling any slot getters on `RandomizableContainer` with non-null `getLootTable()`, `chunk_unloaded` without force-loading (`level.isLoaded(pos)`), and `container_destroyed` on break. `InventoryContainerSanitizer` passes `unopenedLoot` directly (not negated) to `InformationVisibilityPolicy.classifyContainerAccess(playerAuthorized, unopenedLootContainer, chunkLoaded, determinable)`.
4. **Backward Cancellation & Outbound JSON Nulls**: `GameThreadBridge` default async wrappers propagate downstream `cancel(true)` upstream; `OpenAiCompatibleCloudProvider` uses `CONTEXT_GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create()` so explicit JSON `null` values in `shortfalls`, `relevant_item_counts`, `freshness`, and `relevant_containers` are preserved on the wire, and applies `budget_trimmed` downscaling above `18,432` UTF-8 bytes so the outbound request remains strictly within `MAX_REQUEST_BYTES` (`65,536`).
5. **Dedicated-Server Item Tooltip Guard**: `RuntimeRegistryAndRecipeCapture` skips non-vanilla (`!namespace.equals("minecraft")`) `Item.appendHoverText(...)` calls when `FMLEnvironment.dist.isDedicatedServer()`, preventing NeoForge `RuntimeDistCleaner` `LocalPlayer` `[Server thread/ERROR]` logs on third-party client-assuming items while retaining vanilla common-safe tooltips and `DataComponents.LORE` / `FoodProperties` / durability extraction.

---

## 5. Remaining Compatibility Gaps & J4 Entry Point

- **Modded Recipe Mechanics (`PARTIAL` / `UNSUPPORTED`)**: Among `4,947` live loaded recipes across 22 mods (`Create`, `Mekanism`, `Apotheosis`, `Farmer's Delight`, `Curios`, `Artifacts`, etc.), `2,867` classify `SUPPORTED`, `31` `PARTIAL`, and `2,049` `UNSUPPORTED` (dynamic/special outputs, gas/chemical, FE/kinetic energy, fluids, chance outputs, altars/multiblocks). Aria explicitly reports unsupported mechanics instead of guessing; external/guide lookup stays deferred to **J5**.
- **Unsupported Modded Storage Networks**: `SaveScopedInventoryService` documents and refuses to fabricate contents for `AE2 ME Networks` (`ae2` / `appliedenergistics2`), `Refined Storage Grids` (`refinedstorage`), and dimensional/Ender mod storage (`enderstorage`, `dimstorage`, `mekanism:qio`, `entangled`, `toms_storage`, `integratedterminals`), marking them `UNKNOWN` until an explicit verified adapter is warranted.
- **Quest / Mod Progression Providers**: `DefaultInformationVisibilityPolicy` and `KnowledgeEvidenceBundle` enforce `PUBLIC`-only filtering and spoiler redaction; live mod-specific FTB Quests / Advancement extractors require explicit progression suppliers (defaulting conservatively to empty + `hasUnknownVisibilityProgression` when unknown).
- **Real External Verification**: External paid HTTPS LLM quality/latency, interactive Windows 11 OpenGL GUI / Chinese IME, and live AE2/RS modpack JARs were not tested in this headless offline J3 environment.
- **Next Runnable Step (`J4`)**: Dynamic Adventure Planning (`Lead`, `PLAN`, `TOOLS`, `QA` per [docs/java_migration_plan.md](docs/java_migration_plan.md) §4).

---

## 6. J3.1 Hardening Additions (`v1.5.1-java-j3.1`)

1. **`P1-001` Overlapping Ingredient Allocation (`DefaultTurnEvidenceProvider`)**:
   - Shortfall calculation per recipe uses disjoint-fast-path when ingredient domains do not overlap, and bounded exact integer maximum-flow allocation when groups overlap (tags, subsets, component-restricted variants), so no physical item is ever double-counted across ingredient groups in the same recipe.
   - Incomplete/unresolved tag memberships propagate explicit `unknown`/`incomplete` status rather than falsely reporting zero missing materials.
2. **`P1-002` Complete Local Tag Membership (`ModpackKnowledgePort.resolveCompleteTagMembership`)**:
   - Local counts, recipe shortfalls, and container item matching consume complete, un-truncated indexed tag membership (`Set<String>`), separating verified empty tags (`resolved=true, complete=true, totalMemberCount=0`) from unresolved (`resolved=false`) or incomplete/truncated (`complete=false`) sets, while model-facing alternative lists remain strictly bounded (`resolveTagMembers` / `KnowledgeEvidenceBundle.MAX_*`).
   - `RuntimeRegistryAndRecipeCapture` audits non-tag alternatives up to `4,096` entries and marks `customOrUnsupported` + `alternatives_truncated` if exceeded rather than silently dropping entries beyond `128`.
3. **`P2-001` Stack-Level Container Evidence Projection (`InventoryAwarenessPort.inspectInventoryForItems`)**:
   - Item/recipe/shortfall queries project matched containers down to matching `ItemStackData` entries only (without mutating `InventoryScopeStore`), preserving `status` (`VERIFIED_CURRENT`/`HISTORICAL_OBSERVATION`), `observedAtMs`, and `ContainerIdentity` while omitting unrelated stacks/custom names. Full bounded container summaries are retained exclusively for explicit `CHEST_CONTENTS` queries.
4. **`P2-002` Generation-Aware Async Index Freshness (`LocalModpackKnowledgeService` / `GameEventCapture` / `McRegistrationHooks`)**:
   - Tracks `requestedGeneration`, `publishedGeneration`, and invalidation `epoch` deterministically; datapack reload invalidates prior `VERIFIED_CURRENT` readiness while rebuilding, superseded async builds cannot publish over newer generations or world shutdown (`server_stopping`), and capture/build failures surface explicit `UNKNOWN` / `INCOMPLETE` evidence.
