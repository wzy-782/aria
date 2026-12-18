# Aria Upstream Integrations & Capability Audit

- **Last verified**: 2026-12-18 (Wave 2 external retrieval added; legacy Python sections last verified 2026-12-15, J3 section 2026-12-16)
- **Contract revision**: `v1.0.0`
- **Owner**: TOOLS

This document records verified upstream versions, URLs, licenses, tool schemas, fallback boundaries, and explicit unknowns. It strictly separates **Documented** (primary source code/docs), **Observed** (executed on this host), **Simulated** (isolated test doubles/subprocesses), and **Unknown / Not Live-Verified** behavior.

---

## 1. Integration Inventory

| Integration | Version / Pin | Primary URL | License | Runtime Requirements | Status in Aria |
|---|---|---|---|---|---|
| **McInsightMCP** (`mcinsight-mcp-server`) | `0.1.0-beta.5` (pinned) | https://github.com/minetake01/McInsightMCP | **MIT** (verified in repo `LICENSE` & `mcp-server/package.json`) | Node.js `>=22.12`; Minecraft `1.21.1` (Java 21), standalone NeoForge mod | **Adopted (optional runtime knowledge)** over stdio JSON-RPC 2.0 with MC snapshot fallback |
| **Astra Companion** (by `lu4ik_`) | Unpinned (CurseForge listing) | https://www.curseforge.com/minecraft/mc-mods/astra-companion | **Unverified / Unknown** from public search | NeoForge `1.21.1` | **Not adopted** — native NeoForge companion entity recommended (see Section 3) |
| **External Documentation Sites (Legacy Python Draft)** | N/A (HTTPS read-only) | `minecraft.wiki`, `zh.minecraft.wiki`, `www.mcmod.cn`, `docs.neoforged.net` | Site-specific terms | Outbound HTTPS; **disabled by default** | **Superseded in Java mod by Wave 2 Route B (§8)** — `www.mcmod.cn` permanently denylisted from auto-fetch (manual link only) |
| **Wave 2 Pure-Java External Official Docs (`route_b_official_docs`)** | Pure JDK 21 (zero extra deps / zero extra API keys) | `api.modrinth.com`, `api.github.com`, `raw.githubusercontent.com`, `github.com`, `minecraft.wiki`, `zh.minecraft.wiki`, verified mod official doc sites | Site/project-specific (Modrinth ToS local metadata only; CC BY-NC-SA 3.0 / per-repo licenses) | Outbound HTTPS:443 with socket DNS pinning, `robots.txt`, privacy guard; **default enabled in game (`DEFAULT_ENABLED=true`), disabled in tests/GameTests** | **Adopted (Wave 2, §8)** — live toggle in Settings (`aria-external-knowledge.json`), strict fail-closed security & `LOCAL_RUNTIME_WINS` |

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

---

## 8. Wave 2 Production External Knowledge Retrieval (`RouteBExternalKnowledgeService`)

- **Check Date**: `2026-12-18`
- **Backend ID**: `route_b_official_docs` (`com.aria.companion.external.RouteBExternalKnowledgeService`)
- **Execution Mode**: Pure Java 21 inside the NeoForge `1.21.1` mod (`com.aria.companion.external.*`), zero third-party Maven/Gradle dependencies beyond JDK 21 stdlib + Gson + SLF4J, zero extra API keys, zero `net.minecraft.client.*` imports, and **zero startup I/O** (all cache/HTTP/orchestrator instances are lazily created on first enabled `retrieve()` call).

### 8.1 Configuration Precedence, Live Toggle & Security Boundaries

- **Toggle Resolution Order** (`ExternalKnowledgeSettings`, highest priority first):
  1. JVM system property `aria.externalKnowledge.enabled` (forced `false` inside `mod/build.gradle` for `tasks.withType(Test)` and `runs.gameTestServer` so automated tests never touch the public internet).
  2. Environment variable `ARIA_EXTERNAL_KNOWLEDGE_ENABLED`.
  3. Player preference persisted atomically in `<configDir>/aria-external-knowledge.json` (separate from `aria-cloud.json`; toggled live in `AriaSettingsScreen` under **"联网查阅官方文档"** without restart).
  4. Default constant `ExternalKnowledgeSettings.DEFAULT_ENABLED = true`.
- **Network & Transport Guardrails** (`UrlSecurityPolicy`, `PinnedTlsHttpTransport`, `RobotsTxtPolicy`, `SafeExternalHttpClient`):
  - **Protocol & DNS Pinning**: HTTPS port `443` only, no embedded URL credentials, IP literals refused (IPv4/IPv6/decimal/octal/hex/shorthand/IPv4-mapped IPv6), pre-flight DNS resolution fails closed if any resolved address is private, loopback, RFC1918, link-local, CGNAT (`100.64.0.0/10`), IPv6 ULA (`fc00::/7`), cloud metadata (`169.254.169.254`, `169.254.170.2`, `fd00:ec2::254`), unspecified, multicast, broadcast, reserved, TEST-NET, or transition tunnel. `PinnedTlsHttpTransport` connects via `new Socket(Proxy.NO_PROXY)` directly to `InetSocketAddress(pinnedAddress, 443)` with TLS SNI + HTTPS endpoint identification (zero secondary DNS lookup).
  - **Bounds & Politeness**: Manual redirects capped at `2` hops (each hop re-validated; 3rd -> `REDIRECT_LIMIT`), `robots.txt` enforced on all non-fixed-API hosts (cached `24h`), `250 ms` minimum per-host request interval, `262,144 B` (`256 KiB`) wire & decompressed gzip response cap, Content-Type allowlist (`application/json`, `application/*+json`, `text/html`, `application/xhtml+xml`, `text/plain`, `text/markdown`, `text/x-markdown`), `6,000 ms` total retrieval deadline with cooperative `CancellationToken`, **0 retries** on HTTP `429` (`RATE_LIMITED` + `Retry-After` cooldown) or bot challenges (`403`/`503` challenge markers -> `BLOCKED_BOT_CHALLENGE` + cooldown), zero credential headers (`Authorization`, `Cookie`, `Proxy-Authorization`, `X-Api-Key` stripped), and project-identifying player-anonymous `User-Agent`:
    ```text
    wzy-782/aria-companion/0.1.0 (Minecraft 1.21.1 NeoForge; https://github.com/wzy-782/aria)
    ```
- **Outbound Privacy Guard & Local Cache** (`OutboundPrivacyGuard`, `ExternalKnowledgeDiskCache`):
  - Refuses outbound requests with `DISABLED_BY_POLICY` (`0` network calls) if the query contains UUIDs, coordinates, filesystem paths, IP addresses, key-like tokens, or player names.
  - Bounded disk cache outside world saves at `<gameDir>/.aria_runtime/external_knowledge_cache` (LRU `<= 256` entries AND `<= 10 MiB`; stores clean extracted text and public metadata only — never raw HTML, cookies, credentials, or player/world data; TTLs: pages `48h`, mod identities `7d`, negative entries `15m`, `robots.txt` `24h`).
  - All returned `ExternalDocumentEvidence` records enforce `untrusted = true`, `excerpt <= 800` chars, and `LOCAL_RUNTIME_WINS` precedence in `DefaultPlanningToolExecutor`.

### 8.2 Wave 2 External Services Inventory

| Service | Base URL | Endpoints Used | Auth & Role | Rate Limits | License & Terms | Official Doc URL & Check Date | Classification |
|---|---|---|---|---|---|---|---|
| **Modrinth API v2** | `https://api.modrinth.com` | `GET /v2/project/{id\|slug}`<br>`GET /v2/search` | **None** (public read-only; custom `User-Agent` required). **Metadata identity & official link discovery ONLY (`wiki_url`, `source_url`, `issues_url`); Modrinth `body`/`description` and `modrinth.com` HTML pages are NEVER returned as documents or forwarded to cloud LLMs.** | **Documented**: `300 req/min` per IP (`X-Ratelimit-Limit`, `X-Ratelimit-Remaining`, `X-Ratelimit-Reset`). Aria adds `>= 250 ms` per-host spacing, `7d` identity cache, and `0` retries on `429`. | Modrinth API License & Terms of Use (explicitly prohibits AI/ML training on Modrinth content — honored by keeping Modrinth strictly local metadata-only); individual mods retain creator licenses. | `https://docs.modrinth.com/api/`<br>`https://docs.modrinth.com/api/operations/getproject/`<br>`https://modrinth.com/legal/terms`<br>Checked: `2026-12-18` | **Documented** + **Observed** (`200 OK` live smoke, §8.5) + **Simulated** |
| **GitHub Public Author Docs** | `https://api.github.com`<br>`https://raw.githubusercontent.com`<br>`https://github.com` | `GET /repos/{owner}/{repo}/readme` (`Accept: application/vnd.github.raw+json`)<br>`GET /repos/{owner}/{repo}/contents/docs`<br>`GET /{owner}/{repo}/{ref}/README.md` & `docs/*` (raw)<br>`GET /{owner}/{repo}/wiki` | **None** (public repositories only; `User-Agent` mandatory on `api.github.com`). Scoped to declared/confirmed mod source repositories. | **Documented**: unauthenticated `api.github.com` REST = `60 req/hr` per IP (`X-RateLimit-*`; conditional `304` free).<br>**Assumed / Unknown**: exact anti-abuse ceilings on `raw.githubusercontent.com` and GitHub Wiki HTML. Aria enforces `>= 250 ms` spacing, `48h` cache, and `0` retries on `429`. | GitHub Terms of Service & Acceptable Use Policies; each repository retains its own license (e.g., MIT, LGPL-3.0, CC BY-NC-SA 4.0). Never bundled in Aria JAR; bounded excerpt (`<= 800` chars) + source URL attribution only. | `https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api`<br>`https://docs.github.com/en/rest/using-the-rest-api/getting-started-with-the-rest-api`<br>`https://docs.github.com/en/site-policy/github-terms/github-terms-of-service`<br>Checked: `2026-12-18` | **Documented** + **Observed** (`/readme` `200 OK`, raw `404`, §8.5) + **Assumed** (raw/wiki limits) + **Simulated** |
| **Official Minecraft Wiki (EN & ZH)** | `https://minecraft.wiki`<br>`https://zh.minecraft.wiki` | `GET /robots.txt` (checked first, cached `24h`)<br>`GET /api.php` (MediaWiki Action API when permitted by `robots.txt`)<br>`GET /w/<Encoded_Title>` (strictly robots-compliant HTML fallback via `GenericHtmlDocAdapter` when `/api.php` returns `BLOCKED_ROBOTS`) | **None** (public read-only). Chinese queries try `zh.minecraft.wiki` first with fallback to `minecraft.wiki`; English queries use `minecraft.wiki`. NEVER bypasses `robots.txt`. | **Documented etiquette**: descriptive `User-Agent`, sequential requests, `Accept-Encoding: gzip`, honor `Retry-After`.<br>**Observed (`2026-12-18`)**: `minecraft.wiki/robots.txt` explicitly disallows `/*api.php`, `/*rest.php/`, `/*rest_v1/`, and `/*?action=` under `User-Agent: *` while permitting `/w/<Article_Title>`.<br>**Assumed / Unknown**: exact Weird Gloop per-IP req/min ceiling & Cloudflare trigger thresholds on `/w/` HTML. Aria NEVER bypasses Cloudflare/CAPTCHA/JS challenges and cools down immediately on `403`/`429`/`503`. | Community prose documented under **CC BY-NC-SA 3.0**; Mojang Studios / Microsoft retains Minecraft game IP; hosted by Weird Gloop. Never bundled in Aria JAR; ephemeral excerpt (`<= 800` chars) + URL attribution only. | `https://www.mediawiki.org/wiki/API:Etiquette`<br>`https://minecraft.wiki/w/Minecraft_Wiki:Copyrights`<br>`https://zh.minecraft.wiki/w/Minecraft_Wiki:%E8%91%97%E4%BD%9C%E6%9D%83`<br>`https://weirdgloop.org/`<br>Checked: `2026-12-18` | **Documented** + **Observed** (`robots.txt` `Disallow: /*api.php`, §8.5) + **Assumed** (rate/Cloudflare thresholds on `/w/`) + **Simulated** |
| **Generic Official Mod Documentation & MediaWiki Sites** *(mod-declared or Modrinth-confirmed hosts)* | Mod-specific HTTPS (`443`) hosts (e.g., `docs.neoforged.net`, `wiki.aidancbrady.com`, `wiki.createmod.net`, `guide.appliedenergistics.org`, `*.github.io`, `*.readthedocs.io`, `*.gitbook.io`) | `GET /robots.txt` (cached `24h`)<br>`GET /w/api.php` or `GET /api.php` (MediaWiki sites; falls back to declared HTML URL via `GenericHtmlDocAdapter` if non-MediaWiki or `/api.php` returns `BLOCKED_ROBOTS`)<br>`GET` declared doc URL (+ at most `1` same-site link follow matching query/title/path) | **None** (public HTTPS:443 only; zero per-mod hardcoding; multi-tenant `isSameSite` prevents cross-wiki hops on `wiki.gg`, `miraheze.org`, `github.io`, `readthedocs.io`, `gitbook.io`, etc.). | **Assumed / Unknown**: per-site numeric rate limits vary by host. Aria obeys `robots.txt` (RFC 9309), enforces `>= 250 ms` per-host interval, max `2` redirects, `256 KiB` body cap, `48h` page cache, and `0` retries on `429`/bot challenges. | Site/project-specific (e.g., `docs.neoforged.net` MIT docs; `wiki.createmod.net` CC BY-NC-SA 4.0; `guide.appliedenergistics.org` LGPL-3.0+; unknown third-party wiki prose treated conservatively as copyrighted/ARR). Never bundled in Aria JAR; bounded clean-text excerpt (`<= 800` chars) + canonical URL only. | `https://www.rfc-editor.org/rfc/rfc9309`<br>`https://www.mediawiki.org/wiki/API:Main_page`<br>`https://docs.neoforged.net/docs/1.21.1/`<br>Checked: `2026-12-18` | **Documented** (RFC 9309 & MediaWiki API) + **Assumed** (per-site limits & unverified wiki prose licenses) + **Simulated** (loopback tests) |

### 8.3 Permanently Denylisted & Non-Auto-Fetched Hosts

Enforced fail-closed in `UrlSecurityPolicy.isDenylistedHost` (exact host + all subdomains):

- **No Public API / Anti-Bot / Non-Redistributable Key Platforms**: `mcmod.cn` (no official public API, anti-bot barriers — manual player reference only; supersedes legacy Python §4.3 draft), `curseforge.com` (requires non-redistributable `x-api-key` and prohibits scraping).
- **Scraping-Prohibited or High-Noise Community Sites**: `fandom.com`, `wikia.com` (Fandom Terms of Use explicitly prohibit automated scraping + abandoned forks), `reddit.com`, `redd.it`, `bilibili.com`, `b23.tv`, `tieba.baidu.com`, `baidu.com`, `discord.gg`, `discord.com`.
- **General Search Engines & Paid Search APIs (Out of Route B Scope)**: `google.com`, `bing.com`, `duckduckgo.com`, `yahoo.com`, `yandex.com`, `yandex.ru`, `brave.com`, `tavily.com`, `exa.ai`, `serper.dev`, `sogou.com`, `so.com`, `perplexity.ai`.
- **Shorteners & Unofficial Mod Repost Mirrors**: `bit.ly`, `tinyurl.com`, `t.co`, `9minecraft.net`.
- **Metadata-Only Exclusion**: `modrinth.com` / `www.modrinth.com` / `api.modrinth.com` are excluded from `SourceDiscoveryOrchestrator` document fetch candidates so `mods.toml` `displayURL` links never fetch rendered Modrinth project HTML `body`/`description`.

### 8.4 Wave 2 Evidence Classification Summary

| Behavior / Claim | Classification | Evidence Basis |
|---|---|---|
| Modrinth v2 endpoints, `300 req/min` limit, custom `User-Agent` requirement, AI/ML training restriction; GitHub REST `60 req/hr` unauthenticated limit & `304` free conditional rule; MediaWiki Action API (`list=search`, `prop=extracts`, `redirects=1`) & etiquette; Minecraft Wiki CC BY-NC-SA 3.0 & Weird Gloop Cloudflare posture; RFC 9309 `robots.txt` | **Documented** | Upstream official documentation & terms audited on `2026-12-16` and re-checked `2026-12-18` (URLs in §8.2 and `reports/f-search/sources/source-audit.md`). |
| Exact undocumented rate limits on `raw.githubusercontent.com`, GitHub Wiki HTML, Weird Gloop Cloudflare challenge behavior on live `/w/<Article_Title>` HTML fetches, and third-party mod wiki prose licenses (`wiki.aidancbrady.com`, arbitrary mod hosts) | **Assumed / Unknown** | Not published as fixed public guarantees and not live-probed for `/w/` HTML; mitigated fail-closed via `robots.txt`, `>= 250 ms` rate spacing, `0` retries on `429`/bot challenges, `<= 800` char excerpts, and URL attribution. |
| End-to-end Route B security/SSRF/DNS-pinning, redirect cap, body cap, gzip-bomb cut-off, `robots.txt`, `429` cooldown, bot-challenge blocking, privacy guard refusal, Modrinth `body` exclusion, disk cache eviction, cancellation/timeout, live settings toggle, and `DefaultPlanningToolExecutor` integration | **Simulated** | Automated JUnit 5 tests against isolated loopback / injected transport test doubles (`mod/src/test/java/com/aria/companion/external/**` and `SettingsViewStateTest.java`; full suite `59` classes, `609` passed, `1` opt-in live smoke skipped, `0` failed) plus `26/26` NeoForge GameTests (`runGameTestServer`). Automated tests run with `-Daria.externalKnowledge.enabled=false` and do **not** prove live internet reachability, live Minecraft GUI interaction, or live cloud model execution. |
| Live host reachability, real HTTP status codes, rate-limit headers, `robots.txt` directives, and Cloudflare posture for `api.modrinth.com`, GitHub, and `minecraft.wiki` | **Observed (see §8.5)** | Executed once on `2026-12-18` (`02:00:30Z`–`02:01:02Z`) by `qa-reviewer` using production `SafeExternalHttpClient` + `PinnedTlsHttpTransport` (`<= 3` requests per host, `0` retries, `0` anti-bot bypass). |

### 8.5 Live Smoke Check Results (`OBSERVED_LIVE_SMOKE`)

- **Status**: `OBSERVED` (`2026-12-18T02:00:30Z` – `2026-12-18T02:01:02Z`, executed by `qa-reviewer`)
- **Runner**: Real production `SafeExternalHttpClient.createProduction(cache)` + `PinnedTlsHttpTransport` + `DnsResolver.SYSTEM` (plus 1 read-only inspection of `https://minecraft.wiki/robots.txt` using Aria's exact `User-Agent`; strictly `<= 3` requests per host, `0` retries, `0` anti-bot/Cloudflare bypass).
- **Opt-In Reproducible Command** (skipped by default in `./gradlew test` because `mod/build.gradle` sets `aria.externalKnowledge.enabled=false` and intentionally does not forward `aria.externalKnowledge.liveSmoke` to normal test runs):
  ```bash
  cd mod && env -u ARIA_LLM_API_KEY \
    JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 \
    JAVA_TOOL_OPTIONS="-Daria.externalKnowledge.liveSmoke=true" \
    ./gradlew test --tests '*ExternalKnowledgeLiveSmokeTest' --rerun --no-daemon
  ```

| Service | Endpoint Probed | HTTP Status / Outcome | Observed Headers (`Content-Type` / `RateLimit` / `ETag` / `Server` / `Challenge`) | Body Bytes | Latency (ms) | Observed Response Shape & Notes | Observed Date (UTC) |
|---|---|---|---|---:|---:|---|---|
| **Modrinth API v2** | `GET https://api.modrinth.com/v2/project/mekanism` | `200 OK` (`FetchOutcome.Status.OK`) | `content-type: application/json`, `content-encoding: gzip`, `server: cloudflare`, `cf-ray: a6ba9308ae038bc3-IAD`, `x-ratelimit-limit: 300`, `x-ratelimit-remaining: 299`, `x-ratelimit-reset: 0` | `5,769` | `216` | JSON object containing `id`, `slug` (`mekanism`), `loaders`, `game_versions`, `wiki_url` (`https://wiki.aidancbrady.com/wiki/Main_Page`), `source_url` (`https://github.com/mekanism/Mekanism`), `issues_url` (`https://github.com/mekanism/Mekanism/issues`), plus `body`/`description` (ignored by Aria). Skipped `/robots.txt` as fixed API host. | `2026-12-18T02:00:30Z` |
| **GitHub REST API** | `GET https://api.github.com/repos/mekanism/Mekanism/readme` (`Accept: application/vnd.github.raw+json`) | `200 OK` (`FetchOutcome.Status.OK`) | `content-type: application/vnd.github.raw+json; charset=utf-8`, `server: github.com`, `etag: "dc1bb3ad5469b61081740e7df0bce2f573418bf8"`, `x-ratelimit-limit: 60`, `x-ratelimit-remaining: 59`, `x-ratelimit-used: 1`, `x-ratelimit-reset: 1797562830`, `x-ratelimit-resource: core` | `5,158` | `207` | Raw Markdown README returned directly under `application/vnd.github.raw+json` (accepted by `SafeExternalHttpClient`'s `application/*+json` allowlist). Skipped `/robots.txt` as fixed API host. | `2026-12-18T02:00:30Z` |
| **GitHub Raw** | `GET https://raw.githubusercontent.com/mekanism/Mekanism/1.21.1/README.md` | `404` (`FetchOutcome.Status.NOT_FOUND`) | _(not populated on `FetchOutcome.failure`)_ | `0` | `111` | Clean `404` because Mekanism's default branch is not literally named `1.21.1` (confirms `GitHubSourceAdapter`'s `/repos/{o}/{r}/readme` + `/contents/docs` strategy is more resilient than guessing branch names). | `2026-12-18T02:00:31Z` |
| **Minecraft Wiki (`minecraft.wiki`)** | `GET https://minecraft.wiki/api.php?action=query&list=search&srsearch=Redstone%20Comparator&srlimit=2&format=json&utf8=1` (pre-checked via `GET https://minecraft.wiki/robots.txt`) | `BLOCKED_ROBOTS` (`http=0` on `api.php`; `/robots.txt` returned `200 OK`) | `/robots.txt`: `content-type: text/plain; charset=utf-8`, `server: cloudflare`, `cf-cache-status: HIT`, `cf-ray: a6ba93cd69b36ff2-IAD`, `cache-control: max-age=300, must-revalidate, s-maxage=3600` (zero Cloudflare bot challenge) | `4,150` (`robots.txt`), `0` (`api.php`) | `145` | `https://minecraft.wiki/robots.txt` explicitly declares under `User-Agent: *`: `Disallow: /*api.php`, `Disallow: /*rest.php/`, `Disallow: /*rest_v1/`, `Disallow: /*?action=`. `SafeExternalHttpClient` + `RobotsTxtPolicy` cached `robots.txt` and blocked `/api.php` with `0` hits to `api.php` and `0` retries. Direct article HTML paths `/w/<Article_Title>` are **not** disallowed in `minecraft.wiki/robots.txt`. | `2026-12-18T02:00:31Z` (`02:01:02Z` `robots.txt` inspection) |

- **Key Live Smoke Takeaway & Robots-Compliant Fallback**:
  - `api.modrinth.com` and `api.github.com/repos/{o}/{r}/readme` succeeded cleanly over JDK 21 `PinnedTlsHttpTransport` (`200 OK`, gzip & raw Markdown, zero anti-bot challenge).
  - Because `minecraft.wiki/robots.txt` explicitly disallows `/*api.php`, Aria **never** bypasses `robots.txt` on `/api.php`. Instead, when `/api.php` returns `BLOCKED_ROBOTS`, `SourceDiscoveryOrchestrator` falls back cleanly via `GenericHtmlDocAdapter` to a robots-compliant canonical article HTML URL (`https://zh.minecraft.wiki/w/<Encoded_Title>` for CJK queries or `https://minecraft.wiki/w/<Encoded_Title>`, or the declared HTML URL on modded MediaWiki sites); if `/w/...` is also disallowed, returns `404`, or triggers a Cloudflare challenge, Aria degrades honestly (`DISABLED_BY_POLICY` / `NO_RESULTS`) without retrying or bypassing. Live `/w/<Article_Title>` HTML retrieval itself remains **Not Live-Probed** until explicitly verified in a future smoke check.

