# INVENTORY Role Report — J3 Save-Scoped & Player-Scoped Inventory Awareness (`v1.5.0-java-j3`)

- **Role**: INVENTORY (`com.aria.companion.inventory.*`)
- **Contract revision**: `v1.5.0-java-j3` (`docs/j3_contract.md`, plus Coordinator contract rulings `#7` & `#10`)
- **Status**: Implemented & verified via standalone JDK 21 JUnit 5 execution (`16/16` passing with `-Xlint:all -Werror`; zero `./gradlew` invocation while sibling workers write in parallel)

---

## 1. Changed / Added Files (Exclusive INVENTORY Scope Only)

- `mod/src/main/java/com/aria/companion/inventory/UnsupportedStorageCatalog.java` (new)
- `mod/src/main/java/com/aria/companion/inventory/InventoryContainerSanitizer.java` (new)
- `mod/src/main/java/com/aria/companion/inventory/InventoryScopeStore.java` (new)
- `mod/src/main/java/com/aria/companion/inventory/SaveScopedInventoryService.java` (new, implements `InventoryAwarenessPort`)
- `mod/src/test/java/com/aria/companion/inventory/SaveScopedInventoryServiceTest.java` (new, 16 JUnit 5 tests covering all 15+ inventory requirements)
- `reports/INVENTORY.md` (new)

Zero files outside the exclusive INVENTORY scope (`protocol/*`, `game/*`, `bridge/*`, `tools/*`, `providers/*`, `qa/*`, `STATUS.md`, `gametest/*`) were modified.

---

## 2. Implemented Architecture & Invariants

1. **Pure Java 21, Zero Minecraft / Network / Mutation**:
   - Zero `net.minecraft.*`, `net.neoforged.*`, `java.net.*`, or `HttpClient` imports/usages across `com.aria.companion.inventory.*`.
   - Strictly read-only: never moves, sorts, withdraws, deposits, or mutates items or world state; all returned snapshots and lists are immutable.
2. **Strict `(saveId, playerUuid)` Isolation (`InventoryScopeStore`)**:
   - Every container observation, invalidation (`invalidateContainerAt`), chunk-unload marker (`markContainerUnloaded`), unsupported storage record (`recordUnsupportedStorage`), and query (`inspectContainer`, `inspectInventory`, `countItems`) is keyed by `(saveId, playerUuid)`.
   - Blank/null scope inputs fail closed (`UNKNOWN` + `"missing_session_scope"`).
   - Mismatched `saveId` or `playerUuid` between `SessionContext` and `ObservedContainerRecord` / `ContainerIdentity` / `TurnGameContextCapture.openContainerNow()` / `containerFilterOrNull` is rejected cleanly with zero cross-save or cross-player leakage.
3. **Variant-Accurate Aggregation (`SaveScopedInventoryService`)**:
   - Aggregates equivalent stacks by `(itemId, componentSignature)` while keeping component-sensitive variants (potions, enchantments, damage/durability, custom names via `has_custom_name`, custom mod components) strictly distinct.
4. **Container Deduplication, Double-Chest Canonicalization & Overlap Superseding**:
   - Deduplicates repeated container observations by `ContainerIdentity.canonicalKey()`.
   - Double chests opened from either half resolve to one canonical key (`double:dim:minX,minY,minZ+maxX,maxY,maxZ`).
   - Observing a double chest supersedes any previously stored single-chest entries whose block coordinates overlap either half (and vice versa if a double chest is split/replaced by a single chest), guaranteeing no block coordinate is ever double-counted.
   - `inspectContainer` and `inspectInventory(containerFilterOrNull)` match single-half coordinates against overlapping stored double chests.
5. **Overlapping Inventory View & `mainHand` Anti-Double-Counting**:
   - Per Coordinator ruling `#10`, `TurnGameContextCapture.carriedInventory()` holds all 36 `Inventory.items` slots (including the active `mainHand` hotbar slot), while `offHandItem()` and `equipmentAndAccessories()` (armor + Curios) are disjoint.
   - `SaveScopedInventoryService` displays `mainHand` in `InventoryEvidenceSnapshot.carriedEquipmentAndHands()` alongside offhand/equipment/accessories, while computing `verifiedCarriedCount` strictly over `carriedInventory + offHandItem + equipmentAndAccessories` (never re-adding `mainHand` on top of `carriedInventory`).
   - `InventoryContainerSanitizer.filterValidContainerStacks` strips empty/air stacks and any stack marked with player-inventory slot provenance (`player_inventory`, `is_player_slot`, `carried_slot`, or `slot_source`/`slot_origin`/`slot_owner`/`container_slot_owner` = `player_inventory`/`player`/`carried`/`carried_inventory`).
6. **Epistemic Separation (Carried vs. Verified Accessible vs. Historical vs. Unknown)**:
   - **Carried**: Read only from `TurnGameContextCapture` when `carriedStatus == EvidenceStatus.VERIFIED_CURRENT`. Whenever `gameContext == null` or `carriedStatus != VERIFIED_CURRENT`, `snapshot.carriedStatus()` is `EvidenceStatus.UNKNOWN`, carried lists are empty, and `verifiedCarriedCount` remains `null` (never collapsing to `0`).
   - **Verified Accessible Storage**: Live open container (`gameContext.openContainerNow()`) or active `VERIFIED_CURRENT` container observation; `onSessionEnded(session)` downgrades any stored `VERIFIED_CURRENT` containers in that `(saveId, playerUuid)` scope to `HISTORICAL_OBSERVATION` so live-open claims never survive disconnect.
   - **Historical Observations**: Closed previously-opened containers (`HISTORICAL_OBSERVATION` with `observedAtMs`) are accumulated solely into `historicalObservedStorageCount` and **never** counted in `verifiedCarriedCount`, `verifiedAccessibleStorageCount`, or `AggregatedItemCount.verifiedTotalAvailableNow()`.
   - **Anti-Duplication on Item Movement**: Live `openContainerNow()` supersedes any overlapping historical observation in query results; closed updates replace the prior snapshot for `canonicalKey`; and historical closed chests never inflate `verifiedTotalAvailableNow()`.
7. **Invalidation, Chunk Unload & Loot/Visibility Blocking**:
   - `invalidateContainerAt(saveId, playerUuid, dim, x, y, z, reason)` transitions any stored single or double container occupying `(dim, x, y, z)` in that `(saveId, playerUuid)` scope (dimension-isolated) to `EvidenceStatus.UNKNOWN` with `stacks = []` and `unknownReason = reason` (defaulting to `"container_destroyed"`). Breaking unobserved blocks is a safe no-op.
   - `markContainerUnloaded(saveId, playerUuid, identity)` marks the container `UNKNOWN` with `"chunk_unloaded"` and `stacks = []` (preserving `lastObservedAtMs` metadata only), ensuring unloaded storage is never treated as confirmed empty (`0`).
   - Unopened hidden loot containers (`unopened_loot_container_restricted`, `loot_table`, etc.), unauthorized containers, and `InformationVisibilityPolicy.classifyContainerAccess(...) == HIDDEN/UNKNOWN` entries are enforced to `EvidenceStatus.UNKNOWN` with `stacks = []` and `observedAtMs = null`.
8. **Tag-Aware `countItems` & Bounded `inspectInventory`**:
   - Normalizes both `targetItemIdsOrTags` and `tagMembers` keys via `ItemIdentity.normalizeTagId` (supporting both `#ns:tag` and `ns:tag`).
   - Tag queries return one combined `AggregatedItemCount` row (`itemId = "#" + normalizedTag`, `componentSignature = "tag"`, `componentSensitive = false`); concrete item IDs return per-variant `AggregatedItemCount` rows.
   - Zero-match queries return explicit `AggregatedItemCount` placeholder rows preserving `null` vs `0` and `hasUnknownSources` / `unknownReasons` honestly (and unresolved `#tag` queries report `null` counts + `hasUnknownSources = true` + `"unresolved_tag:#..."`).

---

## 3. Documented Unsupported Storage Systems & Excluded Features

The following storage systems are **intentionally unsupported** in J3 and explicitly documented in both `UnsupportedStorageCatalog.DOCUMENTED_UNSUPPORTED_SYSTEMS` (`SaveScopedInventoryService.documentedUnsupportedStorageSystems()`) and `InventoryEvidenceSnapshot.unsupportedSystems()` when encountered or recorded:

1. **AE2 ME Networks** (`ae2`, `appliedenergistics2`: ME Drives, ME Chests, ME Terminals, Crafting/Pattern Access Terminals, ME Interfaces, Quantum/Wireless ME networks):
   - Digital AE2 cell storage and autocrafting networks cannot be reliably enumerated via standard single-block container menus and are marked `EvidenceStatus.UNKNOWN` (`stacks = []`).
2. **Refined Storage Grids** (`refinedstorage`: Grids, Controllers, Disk Drives, External Storage, Disk Manipulators):
   - Digital RS storage networks and external-storage buses are outside standard slot capture and are marked `EvidenceStatus.UNKNOWN` (`stacks = []`).
3. **Ender / Dimensional Mod Storage Networks** (`enderstorage`, `dimstorage`, `mekanism:qio`, `entangled`, `toms_storage`, `integratedterminals`):
   - Cross-dimensional frequency-linked or digital QIO/networked storage cannot be safely tied to a single physical block snapshot and are marked `EvidenceStatus.UNKNOWN` (`stacks = []`).
   - *Note on Vanilla `minecraft:ender_chest`*: A vanilla Ender Chest is readable only while actively open as `openContainerNow()` (`VERIFIED_CURRENT`), and cannot be assumed fresh across distinct world locations when closed.

**Excluded by Scope**:
- **Base-region detection is NOT implemented**: Saved homes/locations remain strictly `dimension + position` only (`AriaWorldData.LocationBookmark`), with no polygon/bounding-box base-region inference.

---

## 4. Lead Wiring Constructors & Public APIs

`com.aria.companion.inventory.SaveScopedInventoryService` implements `com.aria.companion.protocol.InventoryAwarenessPort`:

- **Default constructor (production wiring)**:
  ```java
  InventoryAwarenessPort inventoryService = new SaveScopedInventoryService();
  ```
- **Policy-aware constructor (recommended when wiring with `TOOLS`'s `DefaultInformationVisibilityPolicy`)**:
  ```java
  InformationVisibilityPolicy visibilityPolicy = new DefaultInformationVisibilityPolicy();
  InventoryAwarenessPort inventoryService = new SaveScopedInventoryService(visibilityPolicy);
  ```
- **Deterministic clock + policy constructor (testing)**:
  ```java
  InventoryAwarenessPort inventoryService = new SaveScopedInventoryService(clockMillis, visibilityPolicy);
  ```
- **Capability disclosure helper**:
  ```java
  List<String> unsupported = SaveScopedInventoryService.documentedUnsupportedStorageSystems();
  ```

**Expected `MC` -> `InventoryAwarenessPort` Hooks**:
1. On container open/close (`PlayerContainerEvent.Open` / `Close`): call `recordContainerObservation(session, observation)` (using `ContainerIdentity.doubleChest(...)` for double chests and `ObservedContainerRecord.unknown(..., "unopened_loot_container_restricted", ...)` for unopened `RandomizableContainerBlockEntity`).
2. On block break/replace (`BlockEvent.BreakEvent` / block entity removal): call `invalidateContainerAt(saveId, playerUuid, dim, x, y, z, "container_destroyed")`.
3. When targeting/querying an unloaded chunk (`!level.isLoaded(pos)`): call `markContainerUnloaded(saveId, playerUuid, identity)` (never force-load chunks).
4. When encountering AE2/RS/EnderStorage blocks: call `recordUnsupportedStorage(saveId, playerUuid, identity, systemName, reason)`.
5. On player logout / server stopping / save exit: call `onSessionEnded(session)`.

---

## 5. Exact Verification Commands & Observed Results

*Constraint obeyed*: Did **not** run `./gradlew` concurrently while sibling workers (`MC`, `TOOLS`, `QA`) edit/prepare inside `mod/`. Compiled and ran the full `com.aria.companion.inventory` unit suite directly against JDK 21 (`--release 21 -Xlint:all -Werror`) and cached JUnit 5.10.3 / Gson 2.10.1 jars into an external scratch directory:

```bash
.tools/jdk-21/bin/javac --release 21 -encoding UTF-8 -cp "$CP" -d "$OUT" \
    mod/src/main/java/com/aria/companion/protocol/*.java

.tools/jdk-21/bin/javac --release 21 -encoding UTF-8 -Xlint:all -Werror -cp "$OUT:$CP" -d "$OUT" \
    mod/src/main/java/com/aria/companion/inventory/*.java \
    mod/src/test/java/com/aria/companion/inventory/*.java \
    "$SCRATCH/RunJUnit.java"

.tools/jdk-21/bin/java -cp "$OUT:$CP" RunJUnit com.aria.companion.inventory.SaveScopedInventoryServiceTest
```

- **Observed Result**:
  - `javac --release 21 -Xlint:all -Werror`: **0 errors, 0 warnings** across all `com.aria.companion.inventory.*` production and test sources.
  - `SaveScopedInventoryServiceTest`: **16 / 16 tests passed** (`0` failures, `0` skipped, `103 ms`).

---

## 6. Limitations & Unverified Boundaries

1. **Integrated Gradle Suite & Real NeoForge GameTest**: Full `./gradlew verifyJavaToolchain test`, `DefaultTurnEvidenceProvider` end-to-end integration, and real Minecraft 1.21.1 `runGameTestServer` (`BlockEvent.BreakEvent`, double-chest `PlayerContainerEvent.Open/Close`, unopened `RandomizableContainerBlockEntity`, `!level.isLoaded(pos)`) remain to be executed by the Lead Coordinator once all J3 workers are integrated.
2. **In-Memory Scope Persistence**: `SaveScopedInventoryService` stores observations in-memory per JVM run (`onSessionEnded` downgrades `VERIFIED_CURRENT` to `HISTORICAL_OBSERVATION`); disk persistence across full JVM restarts belongs to `PLAN` (`J4`).
