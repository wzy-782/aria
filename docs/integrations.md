# Aria Upstream Integrations & Capability Audit

- **Last verified**: 2026-12-15
- **Contract revision**: `v1.0.0`
- **Owner**: TOOLS

This document records verified upstream versions, URLs, licenses, tool schemas, fallback boundaries, and explicit unknowns. It strictly separates **Documented** (primary source code/docs), **Observed** (executed on this host), **Simulated** (isolated test doubles/subprocesses), and **Unknown / Not Live-Verified** behavior.

---

## 1. Integration Inventory

| Integration | Version / Pin | Primary URL | License | Runtime Requirements | Status in Aria |
|---|---|---|---|---|---|
| **McInsightMCP** (`mcinsight-mcp-server`) | `0.1.0-beta.5` (pinned) | https://github.com/minetake01/McInsightMCP | **MIT** (verified in repo `LICENSE` & `mcp-server/package.json`) | Node.js `>=22.12`; Minecraft `1.21.1` (Java 21), standalone NeoForge mod | **Adopted (optional runtime knowledge)** over stdio JSON-RPC 2.0 with MC snapshot fallback |
| **Astra Companion** (by `lu4ik_`) | Unpinned (CurseForge listing) | https://www.curseforge.com/minecraft/mc-mods/astra-companion | **Unverified / Unknown** from public search | NeoForge `1.21.1` | **Not adopted** — native NeoForge companion entity recommended (see Section 3) |
| **External Documentation Sites** | N/A (HTTPS read-only) | `minecraft.wiki`, `zh.minecraft.wiki`, `www.mcmod.cn`, `docs.neoforged.net` | Site-specific terms | Outbound HTTPS; **disabled by default** | **Opt-in only** (`external_lookup_enabled=False`) with strict domain/SSRF/privacy guards |

---

## 2. McInsightMCP (`mcinsight-mcp-server@0.1.0-beta.5`)

### 2.1 Verified Upstream Architecture & Protocol Details

Verified directly against primary source files in `minetake01/McInsightMCP` (`main`, `mcp-server/package.json`, `mcp-server/src/index.ts`, `mcp-server/src/server.ts`, `mcp-server/src/transports/stdio.ts`, `mcp-server/src/tools/*.ts`, `mcp-server/src/api/types.ts`, `mcp-server/src/api/result.ts`, `docs/ARCHITECTURE.md`):

- **Package & binaries**: npm package `mcinsight-mcp-server@0.1.0-beta.5`, binaries `mcinsight-mcp-server` and `mcinsight-mcp`.
- **Node.js engine**: `"node": ">=22.12"` (observed on this host: Node `v24.22.1`, npx `11.19.1`).
- **Stdio launch command (pinned)**:
  ```text
  npx -y mcinsight-mcp-server@0.1.0-beta.5 --stdio
  ```
- **Supported CLI flags / environment variables**:
  - `--stdio` (default transport in Aria), `--http`, `--port <port>` (`MCP_PORT`, default `3876`)
  - `--mc-url <url>` (`MCINSIGHT_URL`) — overrides auto-discovery on `127.0.0.1:25580-25599`
  - `--token <token>` (`MCINSIGHT_TOKEN`) — matches optional `authToken` in `config/mcinsight.json`
  - `--mods-dir <path>` (`MCINSIGHT_MODS_DIR`), `--game-dir <path>` (`MCINSIGHT_GAME_DIR`), `--tools-dir <path>` (`MCINSIGHT_TOOLS_DIR`)
- **MCP protocol**: Server metadata declares MCP `2026-07-28`; during our observed stdio handshake against `mcinsight-mcp-server@0.1.0-beta.5`, `initialize` negotiated `protocolVersion: "2025-11-25"` and `serverInfo: {"name": "mcinsight", "version": "0.1.0-beta.5"}`.
- **Wire invariants**:
  - Every tool is read-only (`annotations.readOnlyHint: true`) and never mutates the world or executes Minecraft commands.
  - Every tool wraps its response in `toolResult` (`mcp-server/src/tools/result.ts`): one MCP text block containing JSON `{ok: true, ...}` on success, or `{ok: false, code, error}` with `isError: true` on failure.
  - Composite endpoints return `PartialData` (`{partial: true, missing: [{part, code, error}]}`) instead of silently omitting unreadable server parts.
  - Endpoints strictly reject undeclared parameters (`INVALID_PARAMETER`):
    - `mc_inspect` rejects `limit`/`offset` unless `target` is a `#tag`.
    - `mc_query_world_data` rejects parameters not applicable to the chosen `kind` (`WORLD_DATA_PARAMS` in `mechanicsTools.ts`).
  - `item` arguments require exact ResourceLocations (e.g. `minecraft:iron_ingot`) or `#tag` (e.g. `#minecraft:planks`); display names must be resolved via `mc_search_registry` first.
- **Optional auto-detected modpack integrations** (documented upstream):
  - Recipe viewers: JEI, REI, EMI (`1.21.1`)
  - Guides & quests: Patchouli, GuideME, FTB Quests, Oracle Index, mod lang files
  - Built-in custom recipe parsers: Create (`sequenced_assembly`), AE2 (`inscriber`), Ars Nouveau (`imbuement`, `enchanting_apparatus`), plus raw JSON retention for all modded recipes

### 2.2 Complete Verified Tool Catalog & Aria Operation Mapping

All **12** tools below were both verified in upstream `mcp-server/src/tools/*.ts` (**Documented**) and returned verbatim by `tools/list` from the real `mcinsight-mcp-server@0.1.0-beta.5` Node process (**Observed**):

| Upstream MCP Tool | Source File | Verified Input Parameters | Aria Internal Operation | Snapshot Fallback When Offline |
|---|---|---|---|---|
| `mc_status` | `worldStateTools.ts` | `includeMods`, `modFilter`, `includeMetrics` | `McInsightAdapter.check_status` (probe/health) | `AriaToolRegistry.status()` reports MCP unavailable |
| `mc_player_state` | `worldStateTools.ts` | `{}` (none) | `inspect_inventory` | `SnapshotFallbackTools.inspect_inventory` (carried vs observed chests separated) |
| `mc_observe_world` | `worldStateTools.ts` | `mode` (`looking_at`\|`area`), `maxDistance`, `includeFluids`, `radius`, `filter` | `inspect_target` | `SnapshotFallbackTools.inspect_target` (targeted block/entity + held item + nearby summary) |
| `mc_search_registry` | `registryTools.ts` | `kind`, `query`, `modId`, `limit`, `offset` | `search_registry` | `SnapshotFallbackTools.search_registry` (`scope="snapshot_only"`, `incomplete=True`) |
| `mc_inspect` | `registryTools.ts` | `target` (req), `kind`, `limit`* (tags only), `offset`* (tags only) | `search_registry` (`inspect_exact=True`) | `SnapshotFallbackTools.search_registry` (`incomplete=True`) |
| `mc_query_recipes` | `mechanicsTools.ts` | `listTypes`, `item`, `role`, `type`, `modId`, `action`, `source`, `includeRaw`, `limit`, `offset` | `query_recipes` | `SnapshotFallbackTools.query_recipes` (`available_local_recipes` + carried shortfall) |
| `mc_guides` | `guideTools.ts` | `action` (`search`\|`list`\|`read`, req), `query`, `guideId`, `source`, `modId`, `lang`, `includeAllLang`, `limit`, `offset` | `query_guides` (sanitized & untrusted) | Explicit `available=False` + `unknown_reason` |
| `mc_query_world_data` | `mechanicsTools.ts` | `kind` (req: `worldgen_summary`, `placed_feature`, `configured_feature`, `biome`, `structure`, `structure_set`, `level_stem`, `dimension_type`, `biome_modifier`, `loot`, `trades`, `datamaps`), plus strict per-`kind` filters | `query_world_data` | `kind="trades"` -> `snapshot.observed_trades`; all other kinds -> explicit `available=False` + `unknown_reason` |
| `mc_query_item_flow` | `mechanicsTools.ts` | `item` (req), `direction` (`obtain`\|`use`\|`both`), `sources`, `includeRaw`, `limit` | Discovered (not exposed directly to LLM in v1 to keep tool surface small & predictable) | N/A |
| `mc_query_advancements` | `mechanicsTools.ts` | `query`, `modId`, `status`, `includeRecipes`, `limit`, `offset` | Discovered (reserved for future advancement planning) | N/A |
| `mc_render_recipe` | `recipeImageTools.ts` | `item`, `recipeId`, `role`, `type`, `source`, `limit`, `offset` | Discovered (not used in text-only v1 dialogue) | N/A |
| `mc_inspect_code` | `codeTools.ts` | `action` (`trace_id`\|`search`\|`read_resource`\|`decompile`\|`reflect`), `query`, `className`, `modIdOrJar`, ... | Discovered (intentionally NOT exposed to Aria LLM in v1 — avoids heavy decompilation / local JAR inspection by model) | N/A |

---

## 3. Astra Companion Capability & Risk Audit

- **Mod page**: https://www.curseforge.com/minecraft/mc-mods/astra-companion
- **Author**: `lu4ik_`
- **Target loader / version**: NeoForge `1.21.1`

### 3.1 Publicly Documented Facts (CurseForge Search)

- Autonomous AI survival companion mod for NeoForge `1.21.1`.
- Advertises a custom 3D animated companion model, built-in local/cloud LLM "brain", A* pathfinding and mining navigation, multi-mod autocrafting, Curios & Attributes GUI, and squad mechanics.

### 3.2 Explicit Unknowns & Unverified Capabilities

Per `SPEC.md` and `roles/TOOLS.md`, an HTTP LLM bridge alone does **not** prove external companion control or dialogue integration. None of the following required capabilities could be verified from public primary sources:

| Required Capability for Aria | Verification Status | Evidence / Risk |
|---|---|---|
| External chat input injection into Astra UI/dialogue | **UNKNOWN / UNVERIFIED** | No public documented external mod API or protocol verified. |
| External reply injection (displaying Aria's dialogue & overhead bubble cleanly) | **UNKNOWN / UNVERIFIED** | No verified reply-injection hook; risk of colliding with Astra's own chat output. |
| NPC ownership & exclusive movement control (`FOLLOW`/`STAY`/`LOOK_AT_PLAYER`) | **UNKNOWN / UNVERIFIED** | Astra runs its own autonomous LLM decision brain and mining/crafting loop; no verified mode to disable its brain cleanly while preserving controlled local movement. |
| Public source repository for security & stability review | **UNKNOWN / UNVERIFIED** | No official open-source repository verified from public search. |
| Redistributable license (MIT / LGPL / Apache-2.0, etc.) | **UNKNOWN / UNVERIFIED** | License not verified as redistributable or compatible with bundling; Aria must never redistribute third-party mods without verified rights. |

### 3.3 Architectural Decision (Recommended to Lead & MC)

**Do not depend on Astra Companion.** Build and ship Aria's minimal original NeoForge `1.21.1` companion entity using standard NeoForge/vanilla entity and navigation APIs (`FOLLOW`, `STAY`, `LOOK_AT_PLAYER`, safe idle, owner UUID binding, `SavedData` persistence, duplicate prevention). This eliminates a competing AI brain, unverified external APIs, and third-party license risk, and keeps local movement fully responsive even when the Python backend or cloud LLM is offline.

---

## 4. Knowledge Precedence, Conflict Resolution & Security Boundaries

### 4.1 Authoritative Knowledge Precedence (`resolve_recipe_precedence`)

When multiple knowledge sources describe the same item or recipe, Aria resolves conflicts strictly by authority score (highest wins):

1. **Live McInsight runtime override** (`mcinsight` with `overrides_vanilla=True` / `datapack_override` / KubeJS) — score `450`
2. **Live McInsight runtime data** (`mcinsight`) — score `400`
3. **MC Snapshot local override** (`mc_fallback` / `datapack_override` with `overrides_vanilla=True`) — score `350`
4. **MC Snapshot local recipe** (`mc_fallback` / `snapshot`) — score `300`
5. **In-game guidebooks** (Patchouli / GuideME / FTB Quests / Oracle Index via `mc_guides`) — score `200`
6. **Optional external documentation / wikis** (`external_doc`) — score `100`

**Invariant**: A stale external wiki (`100`) or un-overridden vanilla recipe (`300`) **never** overrides a live datapack/KubeJS runtime recipe (`400–450`). Superseded recipes are moved to `data["superseded_recipes"]` and recorded in `data["conflicts"]`.

### 4.2 Carried Inventory vs Observed Containers

- `carried_inventory` and `carried_counts` reflect **only** items currently carried by the player.
- `observed_containers` are returned separately with `carried=False`, `provenance="observed_container"`, and `observed_at_ms`.
- Recipe shortfall calculations (`missing_ingredients`, `craftable_with_carried`) and villager trade affordability checks use **carried inventory only**, never falsely assuming chest contents are in the player's pocket.

### 4.3 Untrusted Data & Restricted External Lookup

- All game text (guidebooks, Patchouli/FTB Quests snippets, item display names, container labels) and all external web pages are treated as **untrusted data** (`ToolResult.untrusted = True`).
- `sanitize_untrusted_text` strips HTML `<script>`/`<style>`/tags and Unicode bidi/control spoofing characters, and neutralizes English/Chinese prompt-injection and Minecraft/shell command payloads (`/give`, `/op`, `/execute`, `ignore previous instructions`, `忽略之前的指令`, `RUN_COMMAND`, etc.) with `[UNTRUSTED_INSTRUCTION_NEUTRALIZED]`.
- `RestrictedExternalDocLookup` is **disabled by default** (`external_lookup_enabled=False`) and omitted from `ToolRegistryPort.list_tools()` unless explicitly enabled. When enabled:
  - HTTPS-only, port 443 only, no embedded URL credentials, exact hostname match against `external_lookup_allowed_domains` (`minecraft.wiki`, `zh.minecraft.wiki`, `www.mcmod.cn`, `docs.neoforged.net`).
  - SSRF protection blocks direct IP literals, private/loopback/link-local/reserved DNS resolutions, and cross-domain redirects.
  - Private world/save data leakage guard blocks queries containing `save_id`, `session_id`, `player_uuid`, coordinates, world seeds, local filesystem paths, or active secrets before any outbound request is made.
  - External evidence always includes `source_url`, `untrusted=True`, and `EvidenceRef.verified=False`.

---

## 5. Evidence Classification Matrix (Documented vs Observed vs Simulated vs Unknown)

| Behavior / Claim | Classification | Evidence |
|---|---|---|
| McInsightMCP package version `0.1.0-beta.5`, MIT license, Node `>=22.12`, 12 tool names & schemas | **Documented + Observed** | Verified in upstream GitHub `mcp-server/src/tools/*.ts` + `LICENSE`, and observed live via `tools/list` on `npx -y mcinsight-mcp-server@0.1.0-beta.5 --stdio`. |
| Host Node.js `v24.22.1` and npx `11.19.1` launching real `mcinsight-mcp-server@0.1.0-beta.5` over stdio with clean shutdown | **Observed** | `PYTHONPATH=backend .venv/bin/python -m aria.tools.probe --live-mcp --json` succeeded (`mcp_server_connected: true`, 12/12 tools matched, 0 orphan processes). |
| `mc_status` returning structured `CONNECTION_ERROR` when Minecraft is not running | **Observed** | Returned by real `mcinsight-mcp-server@0.1.0-beta.5` on this headless Linux host (`127.0.0.1:25580-25599` closed). |
| Full MCP JSON-RPC 2.0 stdio round-trip (`mc_status`, `mc_player_state`, `mc_query_recipes`, `mc_guides`, `mc_query_world_data`), offline-mod fallback, recipe precedence, timeout/malformed handling, malicious book neutralization, external doc security guards | **Simulated** | Verified in `backend/tests/tools/` (21 pytest tests) and `probe --simulated` against an isolated Python stdio MCP subprocess & injected HTTP/DNS test doubles. |
| Live Minecraft `1.21.1` NeoForge client + live McInsight mod HTTP responses (recipes, JEI/EMI/REI viewers, Patchouli/FTB Quests, KubeJS overrides in a running world) | **Not Live-Verified** | Headless Linux host has no GUI Minecraft client (`DISPLAY` unset); must be verified on Windows 11 with a running NeoForge `1.21.1` + McInsight mod instance. |
| Astra Companion external chat/reply injection, NPC ownership API, and redistributable license | **Unknown / Unverified** | Public CurseForge search confirmed autonomous LLM companion features only; no verifiable API or redistributable license found. |

---

## 6. Reproducible Capability Probe Commands

Run from the repository root using the project-local virtual environment:

```bash
# 1. Deterministic simulated stdio MCP round-trip (does not require Minecraft or npm network)
PYTHONPATH=backend .venv/bin/python -m aria.tools.probe --simulated --json

# 2. Live probe against pinned mcinsight-mcp-server@0.1.0-beta.5 over stdio
#    Verifies Node >=22.12, MCP initialize + tools/list (12 tools), and checks if live Minecraft McInsight mod responds
PYTHONPATH=backend .venv/bin/python -m aria.tools.probe --live-mcp --timeout 25 --json
```

---

## 7. J3 Pure-Java Local Modpack Knowledge & Visibility (`v1.5.0-java-j3`)

- **Updated**: 2026-12-16
- **Contract revision**: `v1.5.0-java-j3` (`docs/j3_contract.md`)
- **Execution Mode**: Pure Java 21 inside the NeoForge mod (`com.aria.companion.tools.*`). Zero `net.minecraft.*` imports inside `tools/`, zero Python, zero Node.js, zero external MCP daemon, and zero network/internet search (J5 web lookup remains disabled/unimplemented in J3).

### 7.1 Local Knowledge Engine (`LocalModpackKnowledgeService` -> `ModpackKnowledgePort`)

- **Input**: Consumes immutable `RuntimeKnowledgeCapture` snapshots generated on the Minecraft server thread on startup and datapack reload.
- **Inverted Indexing & Concurrency**:
  - Builds immutable inverted indexes (`itemsById`, `itemsByNamespace`, `itemsByPath`, `tokenToItemIds` with EN + CJK n-gram tokenization, `tagToItems`, `outputItemToRecipeIds`, `outputTokenToRecipeIds`, `inputItemToRecipeIds`, `inputTagToRecipeIds`) off-thread (`updateFromCaptureAsync`) or deterministically (`updateFromCapture`) and performs lock-free atomic snapshot swaps (`AtomicReference`).
  - `invalidate(reason)` clears active readiness (`indexReady = false`) so stale pre-reload recipes are never served as `VERIFIED_CURRENT`; strictly older `generation` captures are ignored.
  - `KnowledgeMetrics` records real build duration (`lastBuildDurationMs`), item/tag/recipe counts, support-level counts, and `unsupportedCategoryCounts`.
- **Recipe Precedence & Honest Support Classification**:
  - Prioritizes `overridesVanilla` > `datapackModifiedOrAdded` > `RecipeSupportLevel` (`SUPPORTED` > `PARTIAL` > `UNSUPPORTED`) > `recipeId`.
  - Standard crafting/smelting/blasting/smoking/campfire cooking/stonecutting/smithing recipes with extractable item/tag inputs and concrete outputs are classified `SUPPORTED`.
  - Non-standard modded machine recipe types (e.g., Create mixing/assembly, Mekanism infusing/chemical machines, Thermal/AE2 machines) are **never** falsely reported as fully understood (`SUPPORTED`): even if upstream inputs/outputs are partially readable, they are downgraded to `PARTIAL` or `UNSUPPORTED` with explicit fluid, gas/chemical, energy/stress, multiblock/process, or machine-specific mechanic tags.
  - Custom unsupported ingredients (`RecipeIngredientSpec.customOrUnsupported()`) and dynamic/special outputs (`minecraft:crafting_special_*`, `dynamicOutput`) are surfaced explicitly.

### 7.2 Information Visibility & Spoiler Boundary (`DefaultInformationVisibilityPolicy`)

- **Progression & Quest Filtering**: Only `VisibilityLevel.PUBLIC` entries with valid public metadata pass into model context. `HIDDEN` progression/rewards/secret unlock conditions/unexplored structures are stripped prior to `KnowledgeEvidenceBundle` construction without leaking secret titles or existence. `UNKNOWN` or undeterminable visibility sets `hasUnknownVisibilityProgression = true` conservatively and never exposes hidden fields.
- **Container Access Policy**:
  - Unopened loot containers (`unopenedLootContainer == true`) and unauthorized storage (`playerAuthorized == false`) classify as `VisibilityLevel.HIDDEN` and are excluded from `relevantContainers` (stacks never exposed).
  - Unloaded chunks (`chunkLoaded == false`) and undeterminable visibility classify as `VisibilityLevel.UNKNOWN` (never collapsed to `0` or confirmed empty).

### 7.3 Bounded Question-Relevant Turn Evidence (`DefaultTurnEvidenceProvider`)

- Combines `ModpackKnowledgePort`, `InventoryAwarenessPort`, `InformationVisibilityPolicy`, and an optional progression supplier to resolve EN & ZH questions (`HELD_ITEM`, `ITEM_USES`, `CRAFTING_RECIPE`, `MATERIAL_SHORTFALL`, `ITEM_COUNT`, `CHEST_CONTENTS`, `GENERAL_MODPACK`).
- Enforces `KnowledgeEvidenceBundle` hard caps (`MAX_MATCHED_ITEMS=8`, `MAX_RECIPES=8`, `MAX_USAGES=10`, `MAX_SHORTFALLS=16`, `MAX_ITEM_COUNTS=12`, `MAX_RELEVANT_CONTAINERS=4`, `MAX_PUBLIC_PROGRESSION=6`) and never dumps full registries, recipe tables, or unrelated containers.
- Computes recipe shortfalls and tag-aggregated material counts deterministically in Java while preserving `VERIFIED_CURRENT` carried inventory vs. `VERIFIED_CURRENT` open storage vs. `HISTORICAL_OBSERVATION` (timestamped) vs. `INCOMPLETE` vs. `UNKNOWN` (`null` counts never silently collapse to `0`).
- **J3 Explicit Non-Scope / Limitations**:
  - In-game FTB Quests / Patchouli / Advancement visibility extraction hooks depend on Lead/mod-specific progression suppliers; without a bound progression supplier, progression list defaults to empty (no guessed quests).
  - Modded fluid/gas/energy/multiblock internal mechanics remain explicitly marked unsupported (`PARTIAL`/`UNSUPPORTED`) without external web/guide lookup (deferred to J5).
