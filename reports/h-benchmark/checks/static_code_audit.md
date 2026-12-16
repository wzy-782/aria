# Baseline `30363f3` Static Source Audit (Independent Review)

- **Audited Commit**: `30363f3fce92d64a106391eed2f660282293e095` (verified via `git -C /home/wangziyi_google_com/H-Benchmark/scratch/repo rev-parse HEAD`, clean working tree)
- **Audited Source Root**: `/home/wangziyi_google_com/H-Benchmark/scratch/repo/mod/src/main/java/com/aria/companion/`
- **Auditor Role**: `review` (independent static source verification; zero production code modified)
- **Evidence Basis**: Direct inspection of baseline Java source files only. No runtime timings are estimated or claimed in this static audit.

---

## 1. Zero Model Calls on Ordinary Game Events (`JAVA_LIVE` / `JAVA_OFFLINE_TEST`)

### 1.1 Exhaustive Outbound Model / HTTP Call Sites in Native Java Modes
A repository-wide search across `com.aria.companion.*` confirms that in native Java modes (`NativeRuntimeMode.JAVA_LIVE` — the default at `AriaConfig.java:18` — and `NativeRuntimeMode.JAVA_OFFLINE_TEST`), **all** outbound cloud HTTP requests originate from a single call site:
- `OpenAiCompatibleCloudProvider.executeChatCompletionAsync` -> `httpClient.sendAsync(...)` (`providers/OpenAiCompatibleCloudProvider.java:420`), which has only **two** callers:
  1. `OpenAiCompatibleCloudProvider.generateReply(...)` (`providers/OpenAiCompatibleCloudProvider.java:229-303`)
     - Invoked solely by `JavaTurnRuntime.executeTurn(...)` (`runtime/JavaTurnRuntime.java:304`)
     - <- `JavaTurnRuntime.submitTurn(...)` (`runtime/JavaTurnRuntime.java:196`)
     - <- `AriaBridgeService.dispatchTurnNative(...)` (`bridge/AriaBridgeService.java:591`)
     - <- `AriaBridgeService.sendMessageNative(...)` (`bridge/AriaBridgeService.java:468`)
     - <- `AriaBridgeService.sendMessage(...)` (`bridge/AriaBridgeService.java:261-293`), which short-circuits direct local movement commands (`FOLLOW`/`STAY`/`LOOK_AT_PLAYER`) via `deliverLocalDirectReply(...)` BEFORE `sendMessageNative` (`bridge/AriaBridgeService.java:287-291`)
     - <- `DialogueViewState.submitDraft(...)` (`client/dialogue/DialogueViewState.java:233`, explicit player dialogue submission only).
  2. `OpenAiCompatibleCloudProvider.testConnectionAsync(...)` (`providers/OpenAiCompatibleCloudProvider.java:309-387`)
     - Invoked solely by `CloudConfigManager.testConnectionAsync(...)` (`providers/CloudConfigManager.java:256-261`)
     - <- `McRegistrationHooks.BridgeSyncingCloudConfigPort.testConnectionAsync(...)` (`game/McRegistrationHooks.java:266-269`)
     - <- `SettingsViewState.testConnection(...)` (`client/dialogue/SettingsViewState.java:487, 536`, explicit user click in Settings UI only).

Construction of `CloudConfigManager` and `OpenAiCompatibleCloudProvider` loads local JSON only (`providers/CloudConfigManager.java:83-91, 299-327`) with zero startup health probes.

### 1.2 Listener-by-Listener Static Verification (`GameEventCapture.java`)
All 14 event listeners registered by `GameEventCapture.register(IEventBus)` (`game/GameEventCapture.java:186-201`) were audited:

| Event Listener | Source Location | Action in Native Java Mode (`JAVA_LIVE` / `JAVA_OFFLINE_TEST`) | Model / HTTP Calls |
|---|---|---|---|
| `ServerStartedEvent` -> `onServerStarted` | `game/GameEventCapture.java:203-209` | Attaches `LiveGameThreadBridge`, captures local registries/recipes, dispatches to `AsyncIndexingKnowledgePort.updateFromCapture` -> `LocalModpackKnowledgeService.updateFromCaptureAsync` (`game/McRegistrationHooks.java:75, 378-380`). | **0** |
| `ServerStoppingEvent` -> `onServerStopping` | `game/GameEventCapture.java:211-252` | Calls `invPort.onSessionEnded`, `knowledgePort.invalidate("server_stopping")`, `bridgeService.onSessionEnded()` (`bridge/AriaBridgeService.java:215-224`: cancels active turn, notifies native runtime `onSessionChanged(null)`, updates UI state). | **0** |
| `OnDatapackSyncEvent` -> `onDatapackSync` | `game/GameEventCapture.java:254-275` | Skips per-player login sync once initialized (`L261-266`); deduplicates same-tick `TagsUpdatedEvent` (`L269-273`); otherwise runs local `captureAndDispatchKnowledge`. | **0** |
| `TagsUpdatedEvent` -> `onTagsUpdated` | `game/GameEventCapture.java:277-304` | Acts only on `SERVER_DATA_LOAD`; runs local `captureAndDispatchKnowledge` or invalidates `modpackKnowledgePort`. | **0** |
| `PlayerLoggedInEvent` -> `onPlayerLoggedIn` | `game/GameEventCapture.java:354-384` | Registers `SessionContext`, calls `bridgeService.onSessionStarted(session)`. In native mode (`bridge/AriaBridgeService.java:204-209`), notifies native runtime & UI and returns **before** `probeHealthAsync()` (`probeHealthAsync` also returns early at `L230-235` in native mode). | **0** |
| `PlayerLoggedOutEvent` -> `onPlayerLoggedOut` | `game/GameEventCapture.java:386-408` | Clears per-player caches, calls `invPort.onSessionEnded` and `bridgeService.onSessionEnded()`. | **0** |
| `PlayerChangedDimensionEvent` -> `onPlayerChangedDimension` | `game/GameEventCapture.java:410-440` | Enqueue guarded by `if (!bridgeService.isNativeJavaMode())` (`L422-432`); updates local recent changes & companion follow recall. | **0** |
| `ItemEntityPickupEvent.Post` -> `onItemPickupPost` | `game/GameEventCapture.java:442-473` | Enqueue guarded by `if (!bridgeService.isNativeJavaMode())` (`L460-471`); records local recent change string only. | **0** |
| `LivingDeathEvent` -> `onLivingDeath` | `game/GameEventCapture.java:475-523` | Enqueue guarded by `if (!bridgeService.isNativeJavaMode())` (`L505-521`); records local recent change string only. | **0** |
| `PlayerContainerEvent.Open` / `.Close` -> `onContainerOpen` / `onContainerClose` | `game/GameEventCapture.java:525-531, 626-736` | Captures merchant trades or open/closed container via `SnapshotCapture.captureOpenContainerOnServerThread`, calls `invPort.recordContainerObservation` (+ `recordUnsupportedStorage` if applicable), updates bounded local map (`MAX_OBSERVED_CONTAINERS=16`, `L76`). | **0** |
| `BlockEvent.BreakEvent` -> `onBlockBreak` | `game/GameEventCapture.java:533-624` | Removes matching single/double entries from local cache and calls `invPort.invalidateContainerAt(...)`. | **0** |
| `ServerTickEvent.Post` -> `onServerTickPost` | `game/GameEventCapture.java:782-790` | Immediate early return when `bridgeService.isNativeJavaMode()` (`L783-785`). `AriaBridgeService.flushEventsAsync()` also immediately returns when `nativeRuntime != null` (`bridge/AriaBridgeService.java:399-402`). | **0** |
| `RegisterCommandsEvent` -> `/aria ...` | `game/GameEventCapture.java:792-923` | Local companion/world/mute/status commands. `/aria follow` and `/aria stay` call `bridgeService.issueLocalControl(...)` (`bridge/AriaBridgeService.java:337-353`). | **0** |

### 1.3 Subtle Mode & Queue Observations (Static Findings)
1. **Minor queue-enqueue hygiene in native mode**: `AriaBridgeService.issueLocalControl(...)` (`bridge/AriaBridgeService.java:351`) unconditionally calls `enqueueCompanionControlEvent(session, action)` -> `enqueueEvent(evt)` (`L1213-1230`) even when `nativeRuntime != null`. Because `flushEventsAsync()` returns immediately in native mode (`L400`) and `EventCoalescer` is bounded at `MAX_QUEUE_SIZE = 128` (`bridge/EventCoalescer.java:17`), this triggers **0** HTTP/model calls and cannot leak unbounded memory, though it does unnecessary coalescer work in native mode.
2. **Legacy sidecar mode distinction**: Only when explicitly configured to `NativeRuntimeMode.LEGACY_PYTHON_HTTP` (`AriaConfig.java:59-60`) does `AriaBridgeService` send loopback HTTP requests on `onPlayerLoggedIn` (`probeHealthAsync` -> `fetchHealth`, `L212, L240`) and every 20 ticks (`flushEventsAsync` -> `httpClient.postEvents`, `GameEventCapture.java:786-789`, `AriaBridgeService.java:433`). This is strictly inactive in default native Java modes.
3. **Runtime verification still required**: Static proof confirms code paths; runtime verification (`httpHits == 0` against a live loopback counting `HttpServer` in both `bench` and `game` suites) must independently verify zero outbound calls during execution.

---

## 2. Baseline `30363f3` Known Limits, Functional Gaps & Performance-Relevant Code Paths

### 2.1 `LocalModpackKnowledgeService.java` (Inverted Index Build & Query Engine)
File: `tools/LocalModpackKnowledgeService.java`

| Item | Exact Lines | Verified Code Behavior & Algorithmic / Functional Impact |
|---|---|---|
| Hard result/tag caps | `L46-49`, `L357-358`, `L415`, `L428-429`, `L443-444` | `HARD_MAX_ITEM_RESULTS = 64`, `HARD_MAX_RECIPE_RESULTS = 64`, `HARD_MAX_USAGE_RESULTS = 64`, `HARD_MAX_TAG_MEMBERS = 128`. `resolveTagMembers(tagId, maxMembers)` clamps to `min(maxMembers, 128)` (`L443-444`), so members at index `>= 128` (e.g., 129/256/1000-member tags) are truncated at resolution time. Note: `frozenTagToItems` inside `IndexSnapshot` (`L551-554`) retains all members without truncation. |
| Eager tag-to-item expansion in `buildSnapshot` | `L593-610`, `L639` | For every recipe and every tag ingredient (`ing.tagId()`), `L599-602` expands ALL members of `frozenTagToItems.get(tagId)` into `inputItemToRecipeIds`, duplicating recipe IDs across up to `|recipes_using_tag| × |tag_members|` `LinkedHashSet` entries and freezing copies via `freezeSetMap` (`L639`, `L1143-1149`). Simultaneously, `inputTagToRecipeIds` (`L598`) already stores `tag -> recipeIds`, and `addUsagesForItemId` (`L963-975`) traverses `itemToTags -> inputTagToRecipeIds` at query time, making the eager expansion both a build-time CPU/heap amplifier and redundant with the tag index. |
| Tokenization fanout during `buildSnapshot` | `L512-516`, `L588-590`, `L647-661`, `tools/KnowledgeTextNormalizer.java:77-99, 166-178` | `indexItemTokens` indexes every item's ID, display name, and every tag on the item (including CJK 1/2/3-grams) into `tokenToItemIds`; `L588-590` indexes every recipe output's tokens into `outputTokenToRecipeIds`. High-frequency tokens (namespaces like `minecraft`/`bench`, prefixes like `t1000`/`item`) produce very large posting lists. |
| No exact-ID fast path + namespace/token fanout in `findMatchingItems` | `L772-832`, `tools/KnowledgeTextNormalizer.java:105-127, 230-293` | Even when `snap.itemsById.containsKey(normId)` hits directly (`L790-792`), `findMatchingItems` unconditionally executes `queryTokens(rawQuery)` (`L800-805`) — splitting `minecraft:iron_ingot` into `["minecraft", "iron", "ingot"]` or `bench:t1000_item_000` into `["bench", "t1000", "item", "000"]`. Every item sharing the namespace or common token enters `candidateIds`, is scored via `scoreItemMatch` (`L813`), and sorted (`L819-825`). Under `scoreItemMatch` (`KnowledgeTextNormalizer.java:282-284`), matching `>= 50%` of query tokens scores `320 + hits > 0`, so querying `bench:t1000_item_000` matches all 1,000 `bench:t1000_item_*` items! |
| Cascading fanout in `findItemUses` and `findRecipes` | `L834-880` (`L857`), `L899-940` (`L926-929`), `L942-993` | Both `collectCandidateRecipeIdsForOutput` (`L857`) and `collectCandidateUsages` (`L926-929`) unconditionally call `findMatchingItems(snap, rawQuery)` even after an exact item ID hit (`L839`, `L923`). In `findItemUses`, `addUsagesForItemId` is then called for **every** fuzzy-matched item (iterating `inputItemToRecipeIds`, calling `determineRoleForItem` per recipe, and iterating `itemToTags -> inputTagToRecipeIds`). For `#tag` queries (`L903-920`), `findItemUses` iterates all tag members (`L911-918`) and unions `inputItemToRecipeIds`. |
| Async reload stale-result window & ms truncation | `L86-90`, `L101-134`, `L620`, `game/McRegistrationHooks.java:75, 370-380` | `AsyncIndexingKnowledgePort` delegates server-thread captures to single daemon thread `"aria-knowledge-indexer"` via `updateFromCaptureAsync`. `snapshotRef` is swapped atomically ONLY after `buildSnapshot` finishes (`L112`), without pre-invalidating — meaning queries arriving during the async rebuild window observe the previous generation's recipes (an observable stale-result window). Also `lastBuildDurationMs` (`L620`) truncates to integer milliseconds via `TimeUnit.NANOSECONDS.toMillis`, reporting `0` for sub-ms builds. |

### 2.2 `DefaultTurnEvidenceProvider.java` & `QuestionAnalyzer.java` (Turn Evidence & Shortfall)
Files: `tools/DefaultTurnEvidenceProvider.java`, `tools/QuestionAnalyzer.java`, `protocol/KnowledgeEvidenceBundle.java`

| Item | Exact Lines | Verified Code Behavior & Algorithmic / Functional Impact |
|---|---|---|
| Hardcoded 64-member tag truncation in `resolveItemCount` & `computeAndAttachShortfalls` | `tools/DefaultTurnEvidenceProvider.java:269`, `L468`, `L894` | `resolveItemCount` (`L269`) calls `knowledgePort.resolveTagMembers(normTag, 64)` with no `alternatives` fallback — truncating any tag member at index `>= 64` (e.g., `bench:t65_item_064`, `t129_item_128`, `t256_item_255`, `t1000_item_999`). `computeAndAttachShortfalls` (`L468`) likewise calls `resolveTagMembers(ing.tagId, 64)` and unions only with `ing.alternatives` (which is empty when `alternatives: []` and capped at 128 on live capture). `attachContainersHoldingShortfallMaterials` (`L894`) further caps to `8` tag members. |
| Independent shortfall evaluation (shared-pool double counting) | `tools/DefaultTurnEvidenceProvider.java:459-540`, `L542-620`, `L746-793` | `groupRecipeInputs` keeps concrete item slots (`minecraft:iron_ingot`) and overlapping tag slots (`#bench:overlap_ingots`, which contains `minecraft:iron_ingot`) in separate `GroupedIngredient` buckets. `computeAndAttachShortfalls` evaluates `computeGroupedShortfall` independently for each bucket against the same unconsumed `counts` list (`L528-537`), double-counting shared carried stacks across overlapping requirements. |
| Repeated full-inventory scan inside `attachContainersForItems` loop | `tools/DefaultTurnEvidenceProvider.java:274`, `L290`, `L859-884`, `L900` | Loops over each `itemId` in `itemIds` (up to **64** items for a `#tag` count query at `L274`), calling `inventoryPort.inspectInventory(session, ctx, itemId, null, 4, 8)` until `acc.relevantContainers.size() >= 4`. Because `SaveScopedInventoryService.inspectInventory` copies all scope containers and aggregates **every stack in every container** before applying `itemFilter` (see §2.3), a single `#tag` query with `< 4` matching containers triggers up to `64` full-scope container snapshots & stack aggregations. |
| Duplicate `inspectItem` lookups via `QuestionAnalyzer` | `tools/DefaultTurnEvidenceProvider.java:123, 278, 422`, `tools/QuestionAnalyzer.java:126, 141, 157-172` | `QuestionAnalyzer.analyze` probes `knowledgePort.inspectItem` (up to 3 times for plural stripping + n-gram probes) for non-explicit-ID queries, and `DefaultTurnEvidenceProvider` then calls `inspectItem` again during subject resolution. |
| Bundle & shortfall caps | `tools/DefaultTurnEvidenceProvider.java:60`, `protocol/KnowledgeEvidenceBundle.java:36-42` | `MAX_RECIPES_FOR_SHORTFALL = 2`; `KnowledgeEvidenceBundle` hard-caps `matchedItems=8`, `recipes=8`, `usages=10`, `shortfalls=16`, `relevantItemCounts=12`, `relevantContainers=4`, `publicProgression=6`. |

### 2.3 `SaveScopedInventoryService.java`, `InventoryScopeStore.java` & `InventoryContainerSanitizer.java`
Files: `inventory/SaveScopedInventoryService.java`, `inventory/InventoryScopeStore.java`, `inventory/InventoryContainerSanitizer.java`

| Item | Exact Lines | Verified Code Behavior & Algorithmic / Functional Impact |
|---|---|---|
| Per-scope container cap | `inventory/InventoryScopeStore.java:26`, `L230-248` | `MAX_CONTAINERS_PER_SCOPE = 512`. At capacity, `enforceCapacityLocked` linearly scans `containersByCanonicalKey` for the oldest `UNKNOWN` tombstone, falling back to oldest entry. |
| Quadratic `O(C^2)` overlap scan + regex on container ingestion | `inventory/InventoryScopeStore.java:38-40, 218-228`, `inventory/InventoryContainerSanitizer.java:32-35, 208-244` | Every `recordObservation` (and `markUnloaded` / `recordUnsupportedStorage`) acquires `synchronized (state)` and runs `removeOverlappingEntriesLocked`, linearly iterating ALL stored containers in the scope and calling `identitiesOverlap`, which validates both keys via `SINGLE_COORD_KEY_PATTERN` / `DOUBLE_COORD_KEY_PATTERN` regexes (`L236-244`). Ingesting 512 containers executes ~130,816 overlap checks (~261,632 regex evaluations). |
| Linear scan on `invalidateAt` and non-exact `findContainer` | `inventory/InventoryScopeStore.java:72-88, 204-216` | `invalidateAt` scans all containers in scope under `synchronized (state)` checking `occupiesBlock`. `findOverlappingOrExactLocked` is `O(1)` for exact canonical keys but `O(C)` linear scan on miss (e.g., querying a single-chest coordinate superseded by a double chest). |
| Unfiltered full-scope aggregation inside `inspectInventory` | `inventory/SaveScopedInventoryService.java:233-267`, `L564-625`, `L868-910` | `inspectInventory` builds a full `EffectiveInventoryView` (`store.snapshotScope` copies up to 512 containers), calls `accumulateVariants(view, null)` (`L244`) aggregating **all stacks across all containers** before applying `ItemMatcher` (`L246-250`), runs `TOKEN_SPLIT_RE` regex per variant/stack (`L889-890, L908`), and then rescans container stacks in `containerHasMatch` (`L258-262`). |
| Per-target full-scope stack scan in `countItems` | `inventory/SaveScopedInventoryService.java:322-334`, `L564-606`, `L627-698` | `countItems` calls `buildEffectiveView` once (`L322`), then for **each** target calls `buildConcreteItemCountRows` -> `accumulateVariants(view, normItemId)` (`L702`) or `buildTagCountRow` (`L627-698`), each linearly scanning all carried stacks and all stacks of all `effectiveContainers`: `O(T × (carried + totalStacks))`. |
| Other service bounds | `inventory/SaveScopedInventoryService.java:45-46, 821-824`, `inventory/InventoryContainerSanitizer.java:26, 166-181` | `HARD_MAX_CONTAINERS = 64`, `HARD_MAX_ITEMS = 256`, `MAX_STACKS_PER_CONTAINER = 512`, `safeAdd` saturates at `999_999`. |

### 2.4 `RuntimeRegistryAndRecipeCapture.java` (Server-Thread Capture Path)
File: `game/RuntimeRegistryAndRecipeCapture.java`

| Item | Exact Lines | Verified Code Behavior & Algorithmic / Functional Impact |
|---|---|---|
| Synchronous server-thread execution | `L83-94`, `game/GameEventCapture.java:207, 274, 287, 306-320` | `captureOnServerThread` runs directly on the Minecraft server tick thread on `ServerStartedEvent`, `TagsUpdatedEvent`, and `OnDatapackSyncEvent` reloads, blocking ticks until all items, tags, recipe JSON provenance stacks, and recipes are extracted. |
| Alternative cap during capture | `L79`, `L809`, `L890`, `L943` | `MAX_ALTERNATIVES_PER_INGREDIENT = 128` truncates extracted alternatives for tags/ingredients exceeding 128 items (e.g., 129/256/1000-member tags). |
| Per-item allocation & tooltip hooks | `L188-241`, `L285-374` | Allocates `new ItemStack(item)` per registered item (`L224`); invokes `item.appendHoverText` (`L304`, gated on `!dedicatedServer || "minecraft".equals(itemNamespace)` at `L372-374`). |
| Recipe provenance & uncached reflection | `L384-404`, `L681-719`, `L984-1016`, `L1018-1116` | Lists all `recipe` resource stacks via `FileToIdConverter` (`L390-391`); uses `Recipe.CODEC` round-trip for smithing recipes (`L687-693`); builds stringified `spec.alternatives()` map keys in `collapseIdenticalSpecs` (`L998`); invokes uncached `Class.getMethod(...)` reflection probes (`getFluidIngredients`, `getFluidResults`, `getRequiredHeat`, `getTool`, `getRollableResults`, `getChance`) on every non-vanilla recipe (`L1061-1116`). |

### 2.5 `OpenAiCompatibleCloudProvider.java` (Serialization & Outbound Payload Caps)
File: `providers/OpenAiCompatibleCloudProvider.java`

| Item | Exact Lines | Verified Code Behavior & Algorithmic / Functional Impact |
|---|---|---|
| Outbound request & response byte caps | `L100-101`, `L266-271`, `L510-517`, `L610` | `MAX_REQUEST_BYTES = 65_536` UTF-8 bytes (hard fail-closed `REQUEST_TOO_LARGE` before network send); `MAX_RESPONSE_BYTES = 131_072` UTF-8 bytes (bounded stream read). Contrast legacy sidecar limit `ProtocolConstants.MAX_REQUEST_BYTES = 262_144` (`protocol/ProtocolConstants.java:8`). |
| 3-tier evidence budget & multi-pass JSON serialization | `L110-115`, `L265-266`, `L1067-1072`, `L1144-1159` | `MAX_KNOWLEDGE_EVIDENCE_BYTES = 18_432`. `serializeBoundedKnowledgeEvidence` serializes `full` -> checks UTF-8 byte length -> falls back to `compact` (`budget_trimmed=true`) -> falls back to `minimal`. Note: `knowledge_evidence` is serialized to JSON bytes for budget checking (`L1146`), serialized again inside `user` context JSON string (`L1072`), and serialized/escaped a third time inside the outer OpenAI JSON envelope (`L266`). |
| Serializer caps & visibility defense-in-depth | `L107-111`, `L1474-1499`, `L1503-1531` | `MAX_CONTAINER_STACKS_INCLUDED = 27`, `MAX_ENCHANTMENTS_INCLUDED = 12`, `MAX_DIALOGUE_CHARS = 4_000`, `MAX_BUBBLE_CHARS = 64`. Strictly omits `stacks` for `UNKNOWN` containers (`L1475`) and drops non-`PUBLIC` progression entries (`L1510`). |
