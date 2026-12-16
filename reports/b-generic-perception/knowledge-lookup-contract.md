# Team B Generic Perception -> Team F & Team A Interface Contracts

> Scope: Local Minecraft 1.21.1 + NeoForge 21.1.268 generic perception, installed mod metadata discovery, privacy-safe Team F external lookup handoff, and bounded save/player-isolated exploration observations for Team A.

## 1. Consumer Overview

| Downstream Consumer | Java Entry / Port | Evidence Source | Privacy & Trust Boundaries |
| --- | --- | --- | --- |
| **Team F** (External Docs / Wiki / MCMod Lookup) | `ExternalKnowledgeLookupPort` (`DefaultExternalKnowledgeLookupService`) and `KnowledgeEvidenceBundle.externalLookupDescriptors()` | `PerceivedObjectSnapshot`, `InstalledModMetadata`, `ModOwnershipResolution` | Zero player UUIDs, player names, seeds, coordinates, save paths, inventory contents, chat history, credentials, or raw NBT dumps. `declaredUrls` are strictly untrusted (`urlsUntrusted = true`) and filtered to bare `http`/`https`. |
| **Team A** (Dynamic Adventure Planning) | `ExplorationObservationPort` (`SaveScopedExplorationService`) and `KnowledgeEvidenceBundle.explorationObservations()` | `ExplorationObservationRecorder` (`BIOME_VISITED`, `STRUCTURE_OBSERVED`, `LANDMARK_OBSERVED`, `ENTITY_ENCOUNTERED`, `BLOCK_OBSERVED`, `ITEM_OBSERVED`), backed by `AriaExplorationSavedData` | Isolated by `(saveId, playerUuid)`. Strictly bounded (`DEFAULT_MAX_TOTAL_PER_SCOPE = 256`, per-kind `48..64`). Zero coordinates stored. Separates `OBSERVED`, `VISITED`, `COMPLETED_UNKNOWN`. `VisibilityLevel.PUBLIC` only. |
| **Game / UI / Dialogue** | `TurnEvidenceProvider.resolveEvidence(...)` (`DefaultTurnEvidenceProvider`) + `McRegistrationHooks.getOrCreateTurnEvidenceProvider()` | `SnapshotCapture.captureTurnContextOnServerThread`, `LocalModpackKnowledgeService`, `SaveScopedInventoryService`, `ObjectTargetingResolver` | Pure Java core, bounded bundle limits (`MAX_PERCEIVED_OBJECTS = 4`, `MAX_EXTERNAL_LOOKUPS = 4`, `MAX_EXPLORATION_OBSERVATIONS = 8`), wire-compatible `contextNotices` within `OpenAiCompatibleCloudProvider`. |

---

## 2. Installed Mod Metadata & Ownership Resolution

### 2.1 `InstalledModMetadata` (`com.aria.companion.protocol.InstalledModMetadata`)

Collected dynamically via NeoForge `ModList` / `IModInfo` / `IModFileInfo` (`InstalledModMetadataCapture`) without scanning `.jar` paths or hardcoding supported mods:

| Field | Type | Constraints / Semantics |
| --- | --- | --- |
| `modId` | `String` | Lowercase token, `<= 80` chars. |
| `displayName` | `String` | Single-line sanitized inline text, `<= 120` chars. |
| `version` | `String` | Exact declared artifact version string (`<= 64` chars), or `""` when absent. |
| `minecraftVersion` | `String` | Active runtime MC version when declared (e.g. `"1.21.1"`), never fabricated. |
| `loader` | `String` | Lowercase loader token (e.g. `"neoforge"`). |
| `description` | `String` | Sanitized inline description (`<= 320` chars). |
| `authors` | `List<String>` | Deduplicated, `<= 12` entries. |
| `declaredNamespaces` | `List<String>` | Normalized resource namespaces (`<= 16` entries). |
| `homepageUrl` / `docsUrl` / `issueTrackerUrl` / `declaredUrls` | `String` / `List<String>` | Sanitized bare `http`/`https` only (`<= 6` URLs), rejecting `file://`, credentials (`user:pass@`), `.jar` paths, control characters. |
| `moduleName` | `String` | Java module token from `IModFileInfo` for multi-namespace disambiguation. |
| `metadataPresent` | `boolean` | `true` only when real container metadata was observed. |
| `sourceStatus` | `String` | `"CONFIRMED_MODLIST"`, `"PARTIAL_METADATA"`, or `"ABSENT"`. |

### 2.2 `ModOwnershipResolution` & `OwnershipConfidence`

Exposed via `ModpackKnowledgePort`:
- `List<InstalledModMetadata> listInstalledMods()`
- `Optional<InstalledModMetadata> findInstalledMod(String modIdOrQuery)`
- `ModOwnershipResolution resolveObjectOwnership(String registryNamespaceOrId, String optionalClassOrModuleHint)`

`OwnershipConfidence` distinctions:
1. **`CONFIRMED`**: Matched an installed `InstalledModMetadata` entry with `metadataPresent == true` by unique module/class hint or unique declared namespace.
2. **`INFERRED`**: Valid `namespace:path` ID where namespace is uninstalled or entry has `metadataPresent == false`, OR `InstalledModCatalogService` has no loaded mod catalog while `LocalModpackKnowledgeService` itself uses `UNKNOWN` when both `!indexReady && !modCatalog.isReady()`. Never sets `modVersion` or claims `CONFIRMED`.
3. **`AMBIGUOUS`**: Multiple mods share the namespace or module hint, or shared convention namespace (`"c"`, `"forge"`, `"common"`) without a disambiguating non-vanilla module hint. Leaves `modId` blank and lists `candidateModIds`.
4. **`UNKNOWN`**: Blank, syntactically invalid, `"unknown:*"` / `"none:*"` / `"null:*"`, tags `#tag`, or unavailable/unready index without catalog.

---

## 3. Team F External Knowledge Lookup Handoff Contract

### 3.1 Java Port (`com.aria.companion.protocol.ExternalKnowledgeLookupPort`)

```java
public interface ExternalKnowledgeLookupPort {
    Optional<ExternalKnowledgeLookupDescriptor> buildDescriptorForObject(PerceivedObjectSnapshot perceivedObject);
    Optional<ExternalKnowledgeLookupDescriptor> buildDescriptorForMod(InstalledModMetadata mod);
    List<ExternalKnowledgeLookupDescriptor> buildLookupDescriptorsForBundle(
            List<PerceivedObjectSnapshot> perceivedObjects, String lookupHint, int maxDescriptors);
}
```

Wired singleton: `McRegistrationHooks.getOrCreateExternalLookupService()` (`DefaultExternalKnowledgeLookupService`).
Downstream code also receives pre-built descriptors directly inside `KnowledgeEvidenceBundle.externalLookupDescriptors()`.

### 3.2 `ExternalKnowledgeLookupDescriptor` Schema

```json
{
  "object_type": "ITEM",
  "registry_id": "examplemod:unknown_crystal",
  "namespace": "examplemod",
  "display_name": "Unknown Crystal",
  "translation_key": "item.examplemod.unknown_crystal",
  "mod_id": "examplemod",
  "mod_name": "Example Mod",
  "mod_version": "1.2.3",
  "minecraft_version": "1.21.1",
  "loader": "neoforge",
  "declared_urls": [],
  "ownership_confidence": "INFERRED",
  "public_tags": ["c:gems"],
  "lookup_hint": "unfamiliar_object_or_no_local_recipes",
  "urls_untrusted": true
}
```

### 3.3 Privacy & URL Sanitization Guarantees for Team F

- `urlsUntrusted` is unconditionally forced to `true`. Team F MUST validate any domain against its allowlist/policy before making HTTP requests.
- `ExternalKnowledgeLookupDescriptor` and `DefaultExternalKnowledgeLookupService` strip:
  - UUIDs (`8-4-4-4-12`), `x=..., y=..., z=...` coordinates, `seed=...`, Windows/POSIX filesystem paths (`/home/...`, `/Users/...`, `C:\...`), API keys/tokens (`sk-...`, `access_token=...`, `bearer=...`), and SNBT/NBT dumps (`tag:{...}`).
  - Player entity display names (`minecraft:player`) normalize to `"Player"` so player usernames never leave in lookup queries.

### 3.4 Optional Cloud Provider Wire Extension (Deferred to Provider Owner)

Per Team B ownership boundaries (§12), `OpenAiCompatibleCloudProvider.java` was **not** modified. Team B currently surfaces concise identification, `OwnershipConfidence`, lookup readiness, and public exploration summaries in `KnowledgeEvidenceBundle.contextNotices()`, `matchedItems()`, and `unknownReasons()`. If the Provider / LLM integration team wishes to emit Team B's strongly-typed structured arrays (`perceived_objects`, `external_lookup_descriptors`, `exploration_observations`) explicitly in outbound chat-completion JSON, the suggested additive schema is:
- `knowledge_evidence.perceived_objects[]` -> `{object_kind, registry_id, namespace, display_name, ownership_confidence, mod_id, durability_damage, durability_max, block_state_properties, block_entity_type_id, interaction_hint, health, max_health, behavior_or_aggression_state, unknown_fields}`
- `knowledge_evidence.external_lookup_descriptors[]` -> schema in §3.2
- `knowledge_evidence.exploration_observations[]` -> `{kind, registry_id, display_name, mod_id, dimension, biome_id, encounter_state, recency_category, observation_count}` (omitting coordinates and timestamps if minimal).

---

## 4. Team A Exploration Observation Contract

### 4.1 Java Port (`com.aria.companion.protocol.ExplorationObservationPort`)

```java
public interface ExplorationObservationPort {
    void recordObservation(SessionContext session, ExplorationObservation observation);
    List<ExplorationObservation> getVisibleObservations(
            SessionContext session, ExplorationObservation.ObservationKind filterKindOrNull, int maxResults);
    int sizeForPlayer(SessionContext session);
    void clearSessionObservations(SessionContext session);
}
```

Wired singleton: `McRegistrationHooks.getOrCreateExplorationService()` (`SaveScopedExplorationService`), hydrated on login from Overworld `AriaExplorationSavedData` (`"aria_exploration_observations"`).

### 4.2 `ExplorationObservation` Semantics for Team A Planners

- **Kinds (`ObservationKind`)**: `BIOME_VISITED`, `STRUCTURE_OBSERVED`, `LANDMARK_OBSERVED`, `ENTITY_ENCOUNTERED`, `BLOCK_OBSERVED`, `ITEM_OBSERVED`.
- **States (`EncounterState`)**:
  - `OBSERVED`: Item pickup, targeted block/entity, or passive encounter observed without entering a structure.
  - `VISITED`: Player physically stood inside a visited biome or inside an actual structure piece (`StructureManager.structureHasPieceAt(pos, start)` with loaded start chunks; never coarse overhead bounding boxes).
  - `COMPLETED_UNKNOWN`: Generic local capture cannot confirm dungeon/boss/puzzle completion; structure `note` always marks `"completion_unknown"` unless another subsystem later supplies verified state. Team A must never assume a `VISITED` structure has been cleared or looted.
- **Safety Invariants**:
  - Zero `BlockPos`, chunk coordinates, or player coordinates are stored in memory or NBT.
  - Loaded-chunk-only checks (`level.isInWorldBounds`, `level.isLoaded`, `level.getChunkSource().getChunkNow != null`) prevent triggering chunk generation or `/locate`-style unseen structure discovery.
  - `SaveScopedExplorationService` filters out non-`PUBLIC` entries (`VisibilityLevel.HIDDEN`, `VisibilityLevel.UNKNOWN`) and any restricted provenance markers (`hidden_hint`, `unopened_loot`, `unexplored_structure`, etc.) before returning to Team A or `DefaultTurnEvidenceProvider`.
