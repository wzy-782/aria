# Aria Team A — Bounded Planning Tools & Cross-Team Integration Contracts

- **Branch**: `a-planning/ai-driven-planning`
- **Runtime Target**: Pure Java 21, Minecraft `1.21.1` / NeoForge `21.1.268` (zero mandatory Python/Node/local service, zero HTTP scraping or credential storage in Team A)
- **Owning Package**: `com.aria.companion.planning.tools` (`PlanningToolRegistry`, `DefaultPlanningToolExecutor`)
- **Frozen Protocol SPIs**: `com.aria.companion.protocol.*` (`PlanningToolExecutorPort`, `PlanningToolRequest`, `PlanningToolResult`, `ExternalKnowledgeRetrievalPort`, `ExternalDocumentEvidence`, `ExternalKnowledgeLookupPort`, `ExplorationObservationPort`, `ModpackKnowledgePort`, `InventoryAwarenessPort`, `InformationVisibilityPolicy`)

---

## 1. Bounded Read-Only Planning Tool Catalog (`PlanningToolRegistry`)

Team A exposes **exactly 11 reviewed, strictly read-only tools** during multi-round AI planning (`PlanningToolRegistry.allToolNames()`). No arbitrary shell, filesystem, URL-fetch, or Minecraft command-execution tool exists in the catalog; any unregistered tool name is rejected deterministically with `statusCode = "UNKNOWN_TOOL"`.

| # | Tool Name | Category | Backing Port(s) | Primary Purpose & Safety Invariants |
|---|---|---|---|---|
| 1 | `inspect_target` | Local | `TurnGameContextCapture`, `KnowledgeEvidenceBundle`, `ModpackKnowledgePort` | Inspects crosshair `PerceivedObjectSnapshot` (registry ID, mod ownership, tags, block states, interaction hint, entity state). **Zero coordinates exposed** even if `targetBlockX/Y/Z` exist on capture. |
| 2 | `inspect_held_item` | Local | `TurnGameContextCapture`, `ModpackKnowledgePort` | Inspects main-hand item (`PRESENT` / `EMPTY` / `UNKNOWN`), durability, enchantments, safe component summary, tags, and mod ownership. Never collapses `UNKNOWN` to empty. |
| 3 | `identify_mod` | Local | `ModpackKnowledgePort` (`resolveObjectOwnership`, `findInstalledMod`, `listInstalledMods`) | Resolves `CONFIRMED` / `INFERRED` / `AMBIGUOUS` / `UNKNOWN` ownership or returns a bounded list (max 24) of installed mods. Never upgrades `INFERRED`/`AMBIGUOUS` to `CONFIRMED` or fabricates versions. |
| 4 | `query_inventory` | Local | `InventoryAwarenessPort` (`countItems`, `inspectInventoryForItems`, `inspectInventory`), `ModpackKnowledgePort` (`resolveCompleteTagMembership`) | Queries specific item IDs or `#tags` (max 6 targets per call; refuses blank full-backpack dumps). Preserves strict 4-way separation (`verifiedCarried`, `verifiedAccessibleStorage`, `historicalObservedStorage`, `unknown`), enforces stack-level projection, and blocks unopened loot containers and unrelated container stacks. |
| 5 | `query_recipe` | Local | `ModpackKnowledgePort` (`findRecipes`, `getRecipeInputsSummary`, `getRecipeOutputsSummary`, `inspectItem`) | Queries active runtime recipes honoring datapack/modpack overrides and removals (`LOCAL_RUNTIME_WINS`). Preserves `SUPPORTED` / `PARTIAL` / `UNSUPPORTED` honesty and process metadata. |
| 6 | `query_item_uses` | Local | `ModpackKnowledgePort` (`findItemUses`) | Discovers active recipes consuming an item or `#tag` as ingredient/catalyst, tagging cross-mod usages where recipe namespace differs from source item namespace. |
| 7 | `query_observations` | Local | Team B `ExplorationObservationPort` (`getVisibleObservations`), `InformationVisibilityPolicy` | Queries save/player-isolated public exploration observations (`BIOME_VISITED`, `STRUCTURE_OBSERVED`, `LANDMARK_OBSERVED`, `ENTITY_ENCOUNTERED`, `BLOCK_OBSERVED`, `ITEM_OBSERVED`). **Zero coordinates**, public-only defense-in-depth filtering, preserves `COMPLETED_UNKNOWN` on structures/landmarks. |
| 8 | `find_cross_mod_links` | Local | `ModpackKnowledgePort` (`inspectItem`, `resolveCompleteTagMembership`, `findItemUses`) | Discovers cross-mod ingredient and `#tag` links across distinct mod namespaces (e.g., `mod_a:item` -> `#c:shared_tag` -> `mod_b:recipe` and cross-mod tag peers `mod_b:peer_item`) without mod-specific Java logic. |
| 9 | `lookup_mod_documentation` | External | Team B `ExternalKnowledgeLookupPort` + Team F `ExternalKnowledgeRetrievalPort` (`LOOKUP_MOD_DOCUMENTATION`) | Looks up external mod/object documentation using a privacy-scrubbed `ExternalKnowledgeLookupDescriptor` and version hints. Untrusted reference only; `LOCAL_RUNTIME_WINS`. |
| 10 | `search_gameplay_knowledge` | External | Team B `ExternalKnowledgeLookupPort` + Team F `ExternalKnowledgeRetrievalPort` (`SEARCH_GAMEPLAY_KNOWLEDGE`) | Privacy-scrubbed gameplay knowledge query for unfamiliar mechanics. Untrusted reference only; `LOCAL_RUNTIME_WINS`. |
| 11 | `retrieve_public_guide` | External | Team B `ExternalKnowledgeLookupPort` + Team F `ExternalKnowledgeRetrievalPort` (`RETRIEVE_PUBLIC_GUIDE`) | Privacy-scrubbed public progression/mechanic guide lookup. Flags `versionMismatchPossible` if doc MC/mod version differs from live runtime. |

### Execution Bounds, Deduplication & Cancellation (`DefaultPlanningToolExecutor`)

- **Default Loop Bounds (`PlanningLoopConfig.defaults()`)**:
  - `maxModelRounds = 3` (clamped `1..5`)
  - `maxToolCalls = 6` (clamped `0..12`) -> enforces `TOOL_BUDGET_EXCEEDED` once `toolCallsUsedSoFar >= effectiveMaxTools`
  - `maxExternalRetrievals = 2` (clamped `0..4`) -> enforces `EXTERNAL_RETRIEVAL_BUDGET_EXCEEDED` once `externalRetrievalsUsedSoFar >= effectiveMaxExternal`
  - `maxEvidenceItems = 32` (clamped `8..48`)
  - `maxContextBytes = 16,384` (clamped `4,096..32,768`)
  - Effective caps take `Math.min(executorConfig, contextConfig)` so stricter limits at either layer always win.
- **Cooperative Cancellation**: `CancellationToken.isCancelled()` is checked **before** dispatch and **after** local/external execution; mid-flight cancellations discard outputs without caching and return `CANCELLED`.
- **Bounded Deduplication Caches**:
  - Local cache: bounded LRU (`64` entries, `15s` TTL), keyed by `(toolName, normalizedSortedArgs, sessionScope, knowledgeGeneration, relevantCaptureFingerprint)`.
  - External cache: bounded LRU (`64` entries, `5m` TTL), keyed by `(operationKind, normalizedSanitizedQuery, modId, modVersion, minecraftVersion, backendId)`. Only caches `OK` and `NO_RESULTS` outcomes (never `ERROR`, `UNAVAILABLE`, or `CANCELLED`). Cache hits return `externalCall = false` with guard notes `deduplicated_cache_hit` + `external_cache_hit`.

---

## 2. Team B Integration Contract (Wired & Verified)

**Status**: **Wired & Verified in Pure Java** (Team B PR #10 merged on `origin/main @ 8de35b958ad7bbf936426f1842ce06e7b7536b90`).

Team A consumes Team B's read-only Java ports directly without duplicating perception capture, mod scanning, or exploration storage:

| Team B Contract / Singleton | Consumed By Team A | Verified Guarantees Preserved |
|---|---|---|
| `ModpackKnowledgePort` (`LocalModpackKnowledgeService`) | `inspect_target`, `inspect_held_item`, `identify_mod`, `query_inventory`, `query_recipe`, `query_item_uses`, `find_cross_mod_links`, `DefaultPlanningToolExecutor` version hints | Dynamic NeoForge `ModList` metadata without disk `.jar` scanning; strict `OwnershipConfidence` (`CONFIRMED` / `INFERRED` / `AMBIGUOUS` / `UNKNOWN`); generation-fenced datapack reload updates; complete tag membership via `resolveCompleteTagMembership`; `SUPPORTED` / `PARTIAL` / `UNSUPPORTED` recipe honesty. |
| `InventoryAwarenessPort` (`SaveScopedInventoryService`) | `query_inventory` | Strict `(saveId, playerUuid)` isolation; carried vs. verified accessible vs. historical vs. unknown separation (`null` never collapses to `0`); stack-level container projection via `inspectInventoryForItems`; unopened loot containers masked (`stacks=[]`, `UNKNOWN`). |
| `ExplorationObservationPort` (`SaveScopedExplorationService` / `AriaExplorationSavedData`) | `query_observations` | Strict `(saveId, playerUuid)` isolation; zero `BlockPos`/chunk/player coordinates stored or returned; `OBSERVED` / `VISITED` / `COMPLETED_UNKNOWN` separation (never claims visited structures are cleared/looted); `VisibilityLevel.PUBLIC` only. |
| `ExternalKnowledgeLookupPort` (`DefaultExternalKnowledgeLookupService`) | `lookup_mod_documentation`, `search_gameplay_knowledge`, `retrieve_public_guide` | Emits privacy-scrubbed `ExternalKnowledgeLookupDescriptor` with `urlsUntrusted = true`, bare `http`/`https` URLs only, player entity display names normalized to `"Player"`, and zero UUIDs/coords/seeds/paths/secrets/NBT dumps. |
| `InformationVisibilityPolicy` (`DefaultInformationVisibilityPolicy`) | `query_observations`, `query_inventory` (defense-in-depth filtering) | Unknown visibility defaults conservatively to non-exposure; strips `HIDDEN` / `UNKNOWN` progression and restricted/unopened loot containers even if an alternate port supplies raw records. |

---

## 3. Team F Integration Contract (Replaceable External Retrieval SPI)

**Status**: **SPI Frozen & Verified with Test Double; Production Backend Unconnected (`ExternalKnowledgeRetrievalPort.UNAVAILABLE`)** (Team F's research branch `f-search/j5-web-search-feasibility` is not yet merged to `main`).

Team A strictly **does NOT** implement web scraping, HTTP search clients, Wiki/Modrinth crawlers, or search-provider credential management. All external retrieval is isolated behind one minimal replaceable Java interface.

### 3.1 Java SPI (`com.aria.companion.protocol.ExternalKnowledgeRetrievalPort`)

```java
public interface ExternalKnowledgeRetrievalPort {
    boolean isAvailable();
    String backendId();
    RetrievalResponse retrieve(RetrievalRequest request, CancellationToken cancellationToken);
}
```

### 3.2 Exact Outbound Handoff Payload (`RetrievalRequest`)

Constructed by `DefaultPlanningToolExecutor` **only** after budget checks, availability checks, Team B descriptor construction, and strict privacy scrubbing:

| Field | Type | Bounds / Privacy Guarantees |
|---|---|---|
| `operationKind` | `OperationKind` | `LOOKUP_MOD_DOCUMENTATION`, `SEARCH_GAMEPLAY_KNOWLEDGE`, or `RETRIEVE_PUBLIC_GUIDE` |
| `sanitizedQuery` | `String` | Trimmed, single-line, `<= 160` chars, actively scrubbed before leaving Team A |
| `lookupDescriptorOrNull` | `ExternalKnowledgeLookupDescriptor` | Optional Team B descriptor (`urlsUntrusted = true`, bare `http`/`https` only, zero private fields) |
| `installedModVersionHint` | `String` | Exact installed mod version from `ModpackKnowledgePort` (blank if absent; never fabricated) |
| `minecraftVersionHint` | `String` | Active runtime Minecraft version (e.g., `"1.21.1"`, blank if absent; never fabricated) |
| `maxDocuments` | `int` | Clamped to `1..3` (`RetrievalRequest.MAX_DOCUMENTS_CAP = 3`) |

### 3.3 Mandatory Pre-Outbound Privacy Rules (Enforced by Team A Before Calling Team F)

Before invoking `externalRetrievalPort.retrieve(...)`, `DefaultPlanningToolExecutor.scrubExternalQuery(...)` strips:
1. **Session & Player Identifiers**: Standard and compact UUIDs (`8-4-4-4-12` / 32-hex), exact `session.playerUuid()`, `session.saveId()`, `session.sessionId()`, `player:` / `username:` / `玩家:` key-value pairs, and observed `minecraft:player` entity usernames.
2. **Coordinates & Seeds**: `x=..., y=..., z=...`, 2D `x=..., z=...`, `(x, y, z)` / `[x, y, z]` tuples, labeled triples (`at`/`pos`/`coords`/`坐标`), bare comma triples, and `seed=...` / `world_seed=...` / `世界种子:...`.
3. **Filesystem Paths & Credentials**: `file://`, `jar:`, Windows drive paths (`C:\...`), POSIX paths (`/home/...`, `/Users/...`, `/tmp/...`, etc.), `saves/...`, `.minecraft/...`, `*.jar`/`*.dat`, API keys (`sk-...`, `AIza...`, `ghp_...`, `xox...`), `Bearer`/`Basic` tokens, and `api_key`/`token`/`secret`/`password`/`authorization` assignments.
4. **Inventory, Container & World Snapshot Dumps**: Balanced SNBT/JSON dumps containing NBT/inventory markers (`id:`, `Count:`, `tag:`, `components:`, `inventory:`, `carried:`, `containers:`), `inventory:` / `backpack:` / `world_snapshot:` clauses, and multi-item count lists (`namespace:item x64, ...`).

**Hard Reject-on-Empty Rule**: If scrubbing removes all content and no clean descriptor fallback exists, Team A rejects locally with `INVALID_EXTERNAL_QUERY` and performs **zero** calls to Team F. Team A NEVER passes full inventories, world snapshots, save IDs, or player UUIDs in `RetrievalRequest`.

### 3.4 Expected Inbound Response (`RetrievalResponse` & `ExternalDocumentEvidence`)

Team F implementations return `RetrievalResponse(status, documents, detailMessage, fromCache)` where `status` is one of `OK`, `NO_RESULTS`, `UNAVAILABLE`, `DISABLED_BY_POLICY`, `CANCELLED`, or `ERROR`.

On every returned `ExternalDocumentEvidence`:
- `ExternalDocumentEvidence` canonical constructor unconditionally forces `untrusted = true`, bounds `excerpt <= 800` chars, and restricts `sourceUrl` to bare `http`/`https` without embedded credentials.
- `DefaultPlanningToolExecutor.sanitizeExternalDocument(...)` applies self-contained prompt-injection scrubbing (English & Chinese instruction overrides, system/role markers, Minecraft slash commands, shell/action hijacking, secret exfiltration, `<script>` tags, markdown image exfiltration), setting `sanitizedInjectionStripped = true` whenever directives are stripped.
- `DefaultPlanningToolExecutor` compares returned `modVersion` and `minecraftVersion` against runtime version hints and sets `versionMismatchPossible = true` whenever they disagree.
- Downstream admission validation (`RouteProposalAdmissionValidator` / `ExternalDocumentSanitizer`) applies a second defense-in-depth sanitization pass and enforces **`LOCAL_RUNTIME_WINS`** so external documentation can NEVER override live local modpack recipes, removed recipes, or verified inventory counts.

### 3.5 Unconnected Production Status, Fail-Closed Fallback & Drop-In Wiring

- **Production Default**: When `DefaultPlanningToolExecutor` receives `externalRetrievalPort == null` (the current default until Team F integrates), it binds `ExternalKnowledgeRetrievalPort.UNAVAILABLE` (`backendId = "unconnected_team_f_stub"`, `isAvailable() == false`).
- **Behavior When Disconnected**:
  - `isExternalRetrievalAvailable()` returns `false`.
  - `availableToolNames()` advertises only the 8 local tools (and `PlanningToolRegistry.buildCompactPromptSchema(false)` omits external tools from the prompt).
  - Any direct invocation of tools 9–11 returns `PlanningToolResult(success = false, externalCall = false, statusCode = "EXTERNAL_SERVICE_UNAVAILABLE", addedExternalDocs = List.of(), ...)` with a clear Chinese fallback message instructing the planner to rely solely on verified local facts without fabricating documentation.
- **Test Double Isolation**: `FakeExternalKnowledgeRetrievalPort` lives strictly under `mod/src/test/java/com/aria/companion/planning/tools/` and is NEVER included in `src/main` or the production JAR.
- **Future Team F Production Wiring**: Once Team F's HTTP/Wiki/Modrinth adapter merges to `main`, wiring requires only passing Team F's `ExternalKnowledgeRetrievalPort` implementation into `DefaultPlanningToolExecutor` (e.g., via `McRegistrationHooks`) — zero changes to Team A's planning loop, registry, privacy scrubber, or claim verifier.

---

## 4. Team D Compatibility Contract (`1.0.0-run`)

**Status**: **Additive-Only & Backward-Compatible** (zero edits to `reports/d-acceptance/**` or `reports/d-planning/**`; zero reads of `oracle/**` or `blind_oracle/**`).

| Team D Contract Surface (`reports/d-acceptance/CONTRACT.md`) | Team A Compatibility Guarantee |
|---|---|
| `run/manifest.json` (`run_record_version == "1.0.0-run"`) | Unchanged. `DPlanningEvalExportTest` continues to emit `execution_mode = "j4_simulated_offline"`, `planner_mode = "j4_candidate"`, `model_info.is_real_cloud_model = false`, exact 24 sorted `zh_cases`, and exact 10 sorted `en_cases`. |
| `PlannerOutput` (`schema_version == "1.0.0"`, `additionalProperties: false`, `reply_zh` required) | Unchanged. All new AI-planning fields on `PlanningTurnBundle`, `PlannedRouteCandidate`, and `PersistedGoalRecord` are strictly additive Java fields with legacy delegating constructors; offline `PlannerOutput` JSON export schema remains strictly valid under `reports/d-planning/schema.json`. |
| Offline & Anti-Cheating Invariants | Offline Team D exports run with `ARIA_LLM_API_KEY` unset and `ExternalKnowledgeRetrievalPort.UNAVAILABLE` (zero cloud calls, zero external retrieval calls, zero oracle access). |
| Fact & Safety Gates (`J3.1` + `J3.2-T1`) | All tool implementations preserve physical pool conservation, complete tag membership (`resolveCompleteTagMembership`), stack-level container projection, generation-fenced index freshness, `SUPPORTED`/`PARTIAL`/`UNSUPPORTED` honesty, unopened loot isolation, and zero-coordinate exploration observations. |

---

## 5. Wave 2 Ordinary-Turn Tool Loop, Provider Split Ownership & Verification Boundaries

### 5.1 Provider Split Ownership (`a-planning/provider-split` @ `38ebf855`)
`OpenAiCompatibleCloudProvider.java` has been split behaviour-preservingly into 7 focused classes in `com.aria.companion.providers`:
- **Team A**: `OpenAiCompatibleCloudProvider.java`, `CloudReplyParser.java`, `CloudPromptAssembler.java`, `PlanningContextSerializer.java`, `CloudTextSanitizer.java`
- **Team B**: `KnowledgeEvidenceSerializer.java` (zero dependencies on Team A serializers/assembler; untouched in Phase 2)
- **Team C**: `CompanionPersonaPrompt.java` (`identityOpeningLine(PlanningCompanionId)`; untouched in Phase 2)

### 5.2 Ordinary-Turn Tool Loop Contract (`a-planning/tools-for-questions`)
- **State Carrier**: `com.aria.companion.protocol.TurnToolContext` + additive `companionId` / `toolContext` fields on `NativeTurnRequest` (all legacy constructors preserved).
- **Unified Loop**: `JavaTurnRuntime` runs the exact same bounded tool loop (`PlanningLoopConfig`: `3` model rounds, `6` tool calls, `2` external retrievals) and single per-turn deadline (`AriaConfig.DEFAULT_REQUEST_TIMEOUT_MS = 28_000 ms`) for both planning and ordinary typed questions. Direct local commands, local planning fast paths, and passive/proactive events remain strictly at `0` cloud calls and `0` tool calls.
- **External Source Attribution**: Whenever `>0` `ExternalDocumentEvidence` records are retrieved on either an ordinary or planning turn, Java appends one short Simplified Chinese attribution line (`参考来源（外部资料，未经本地验证）：《Title》（host）`) and mirrors unverified `EvidenceRef`s (`verified = false`); zero lines appended when zero external docs were retrieved.
- **Byte Budgets**: Outbound ordinary tool turns stay within `MAX_REQUEST_BYTES = 65,536` by trimming oldest tool results first (`tool_context_trimmed_oldest_first`). Measured representative ordinary-turn payloads: Round 1 = `6,539 B`, Round 2 = `7,840 B`, Round 3 = `8,636 B` (live 22-mod GameTest: Round 1 = `8,978 B`, Round 2 = `11,378 B`).
- **Team G Boundary (`AriaBridgeService`)**: Only 2 lines added inside `dispatchTurnNative(...)` (zero import or formatting changes; zero overlap with `sendMessage`, `issueLocalControl`, `deliverLocalDirectReply`, or `applyDirectLocalActionAsync`).

### 5.3 Verification Boundary Disclosure (Automated vs. Real Client vs. Real Cloud Model)

| Integration / Capability | Evidence Classification | Notes |
|---|---|---|
| Team B ports (`LocalModpackKnowledgeService`, `SaveScopedInventoryService`, `SaveScopedExplorationService`, `DefaultExternalKnowledgeLookupService`, `DefaultInformationVisibilityPolicy`) | **Verified by Automated Tests + Headless NeoForge GameTests** | Exercised in `58` JUnit suites (`541` passed, `1` opt-in skipped) and `27/27` real headless NeoForge 1.21.1 GameTests (`OrdinaryQuestionToolsGameTests` performs live 1-tool-round ordinary query over 22 mods). |
| Team A tool registry, unified ordinary + planning bounded loop, single per-turn deadline, outbound privacy scrubbing, oldest-first byte trimming, external source attribution, prompt-injection defense | **Verified by Automated Tests (Loopback Mock) + Headless GameTests** | Verified with `env -u ARIA_LLM_API_KEY`; exact Round 1/2/3 byte counts measured against ephemeral `127.0.0.1` HTTP server. |
| Team F external retrieval (`ExternalKnowledgeRetrievalPort`) | **Frozen SPI + Simulated Test Double Only** | `ExternalKnowledgeRetrievalPort`, `ExternalDocumentEvidence`, and `ExternalKnowledgeLookupDescriptor` untouched in Wave 2; production defaults fail-closed to `UNAVAILABLE` until Team F registers its adapter via `McRegistrationHooks`. |
| Real interactive Minecraft client GUI & Real cloud LLM (`j4_live_model`) | **Explicitly Unverified** | No LWJGL GUI window launched; no live paid API calls made (`DPlanningLiveModelEvalExportTest` opt-in guard, caps, and zero-key-leak verified against loopback mock only). |
