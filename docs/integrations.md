# Aria Upstream Integrations & Capability Audit

- **Last verified**: 2026-12-21 (Wave 6 §10 only; 2026-12-18 Wave 2 external retrieval added; legacy Python sections last verified 2026-12-15, J3 section 2026-12-16)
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

- **Last Updated / Checked**: `2026-12-18` (Wave 2 Fix Round)
- **Backend ID**: `route_b_official_docs` (`com.aria.companion.external.RouteBExternalKnowledgeService`)
- **Execution Mode**: Pure Java 21 inside the NeoForge `1.21.1` mod (`com.aria.companion.external.*`), zero third-party Maven/Gradle dependencies beyond JDK 21 stdlib + Gson + SLF4J, zero extra API keys, zero `net.minecraft.client.*` / `com.aria.companion.client.*` imports, and **zero startup I/O** (cache/HTTP/orchestrator instances are lazily created on the first enabled `retrieve()` call).
- **MediaWiki Transport Decision (B2e)**: The untested MediaWiki `api.php` TextExtracts path was **deleted**. Aria fetches **direct article HTML pages only** using each site's own article path prefix (`/w/<Title>` for `minecraft.wiki`/`zh.minecraft.wiki` and `/w/...` URLs; `/wiki/<Title>` for `/wiki/...` URLs), up to `3` title candidates per site, strictly respecting `robots.txt`.

### 8.1 Configuration Precedence, Live Toggle, Extraction & Security Boundaries

- **Toggle Resolution Order** (`ExternalKnowledgeSettings`, highest priority first):
  1. JVM system property `aria.externalKnowledge.enabled` (forced `false` inside `mod/build.gradle` for `tasks.withType(Test)` and `runs.gameTestServer` so automated tests never touch the public internet). Unrecognized non-blank values (e.g. `disabled`) fail closed to **OFF**.
  2. Environment variable `ARIA_EXTERNAL_KNOWLEDGE_ENABLED` (unrecognized non-blank values fail closed to **OFF**).
  3. Player preference persisted atomically in `<configDir>/aria-external-knowledge.json` (separate from `aria-cloud.json`; toggled live in `AriaSettingsScreen` under **"联网查阅官方文档"** without restart). Non-boolean `"enabled"` values (e.g. `"enabled": "false"`) fail closed to **OFF**; missing or syntactically invalid JSON falls back to `DEFAULT_ENABLED`.
  4. Default constant `ExternalKnowledgeSettings.DEFAULT_ENABLED = true`.
- **Network & Transport Guardrails** (`UrlSecurityPolicy`, `PinnedTlsHttpTransport`, `RobotsTxtPolicy`, `SafeExternalHttpClient`):
  - **Protocol & DNS Pinning**: HTTPS port `443` only, no embedded URL credentials, IP literals refused (IPv4/IPv6/decimal/octal/hex/shorthand/IPv4-mapped IPv6), pre-flight DNS resolution runs on a deadline- and cancellation-bounded helper thread (`min(3,000 ms, remainingMs)`) and fails closed if any resolved address is private, loopback, RFC1918, link-local, CGNAT (`100.64.0.0/10`), IPv6 ULA (`fc00::/7`), cloud metadata (`169.254.169.254`, `169.254.170.2`, `fd00:ec2::254`), unspecified, multicast, broadcast, reserved, TEST-NET, or transition tunnel. `PinnedTlsHttpTransport` connects via `new Socket(Proxy.NO_PROXY)` directly to `InetSocketAddress(pinnedAddress, 443)` with TLS SNI, standard HTTPS hostname verification (`setEndpointIdentificationAlgorithm("HTTPS")`), and default JVM CA trust store (zero secondary DNS lookup), UTF-8 percent-encoding any non-ASCII request target characters.
  - **Size Limits (B1)**:
    - **HTML, XHTML, Markdown, and plain text** (`text/html`, `application/xhtml+xml`, `text/markdown`, `text/x-markdown`, `text/plain`): read at most **`1,048,576` B (`1 MiB`) after decompression** (`UrlSecurityPolicy.MAX_TEXT_RESPONSE_BYTES`). At the limit, `PinnedTlsHttpTransport` stops reading immediately, closes the socket, trims any split trailing multi-byte UTF-8/UTF-16 character, and returns the complete characters read so far (`OK`, not an error).
    - **JSON (`application/json`, `application/*+json`) and `robots.txt`**: strict **`262,144` B (`256 KiB`)** cap (`UrlSecurityPolicy.MAX_RESPONSE_BYTES`); exceeding it returns `BODY_TOO_LARGE` (`ERROR`).
  - **Timeouts, Budgets & Politeness**:
    - `6,000 ms` total `retrieve` deadline; **every single HTTP request capped at `3,000 ms`** with a `DeadlineEnforcingInputStream` across headers, fixed/chunked/EOF bodies, and streaming `GZIPInputStream` so slow byte drippers cannot outlive their deadline; **at most `10` wire HTTP requests per `retrieve` call** (including `robots.txt` and redirects).
    - Manual redirects capped at `2` hops (each hop re-validated; 3rd -> `REDIRECT_LIMIT`); `robots.txt` enforced on all non-fixed-API hosts (RFC 9309 specific-group precedence including versioned UA tokens like `aria-companion/0.1.0`, percent-decoded unreserved path matching, cached `24h` verbatim); `250 ms` minimum per-host request interval; bounded per-host cooldown & pace maps (`<= 256` entries); **0 retries** on rate limits or bot challenges:
      - HTTP `429` and HTTP `503` (when not a bot challenge and `Retry-After` is present): honour `Retry-After` up to **`3,600 s`** (`RATE_LIMITED` + per-host cooldown).
      - GitHub primary rate limit (`403` or `429` with `x-ratelimit-remaining: 0`): `RATE_LIMITED` with cooldown until `x-ratelimit-reset` (capped at **`3,600 s`**).
      - Bot-challenge pages (`403`/`503` Cloudflare/CAPTCHA markers or `cf-mitigated: challenge`): `BLOCKED_BOT_CHALLENGE` + `120 s` cooldown, zero retries, zero bypass.
    - Zero credential headers (`Authorization`, `Cookie`, `Proxy-Authorization`, `X-Api-Key`, `X-Aria-Token` stripped) and stable, project-identifying, player-anonymous `User-Agent` (never modified to evade any `robots.txt` rule):
      ```text
      wzy-782/aria-companion/0.1.0 (Minecraft 1.21.1 NeoForge; https://github.com/wzy-782/aria)
      ```
- **Bounded Extraction & Relevance (`TextAndHtmlExtractor`, `PassageSelector`, `SourceDiscoveryOrchestrator`)**:
  - Single-pass `O(n)` hand-written HTML, Markdown, and plain-text scanners (zero whole-document regexes); `<script>`/`<style>` end only at their own closing tag; skips hidden elements (`hidden`, `aria-hidden="true"`, `display:none`); decodes HTML entities once without post-decode stripping so displayed angle brackets stay intact; extracts main content only (`id="mw-content-text"` > `<main>`/`role="main"`/`<article>` > `<body>`) while skipping chrome/MediaWiki/doc-generator elements (`nav`, `header`, `footer`, `aside`, `form`, `infobox`, `navbox`, `noexcerpt`, `navigation-not-searchable`, `toc`, `mw-editsection`, `mw-jump-link`, `hatnote`, `reference`, `reflist`, `catlinks`, `printfooter`).
  - Strict subject/content-word relevance filter drops off-topic pages and suppresses landing/index pages alongside dedicated subject pages, returning `NO_RESULTS` (`no_relevant_document`) when nothing matches; bare-subject queries start with the article's first paragraph; unbiased `PassageSelector` ranks strictly by query, subject, and generic page structure (no mod/item vocabulary lists).
- **Outbound Privacy Guard (`OutboundPrivacyGuard`, `OnlinePlayerNameRegistry`)**:
  - Refuses outbound requests with `DISABLED_BY_POLICY` / `privacy_refused:<reason>` (`0` network calls) for secret tokens, UUIDs, filesystem paths, IPv4/IPv6 addresses (exempting version hint fields such as `1.21.1-10.7.19.65`), coordinates (three consecutive numbers separated by spaces, commas, or slashes with or without sign/decimals; single thousands-formatted numbers like `4,000,000` are allowed), explicit player prefixes, and **currently online player names**.
  - **Online Player Names Implementation**: `OnlinePlayerNameRegistry` (in `com.aria.companion.external`) maintains a thread-safe set of currently online player names populated via `@EventBusSubscriber` handlers for NeoForge `PlayerEvent.PlayerLoggedInEvent`, `PlayerEvent.PlayerLoggedOutEvent`, and `ServerStoppedEvent` (wired into `RouteBExternalKnowledgeService`). Whole-word case-insensitive query matches against online player names are refused UNLESS the word is part of the request's public fields (`modId`, `modName`, `displayName`, `registryId`). **Honest verification note**: the `@EventBusSubscriber` runtime wiring cannot be unit-tested (only `OnlinePlayerNameRegistry` registration/unregistration and `OutboundPrivacyGuard` matching/exemption are unit-tested).
- **Local Disk Cache (`ExternalKnowledgeDiskCache`)**:
  - Bounded disk cache outside world saves at `<gameDir>/.aria_runtime/external_knowledge_cache` (LRU `<= 256` entries AND `<= 10 MiB`; flat SHA-256 JSON files; deletes corrupt/unreadable entries on read and orphan `*.json` files not listed in `index.json` on first init; never rewrites `index.json` on ordinary reads; never logs absolute filesystem paths).
  - Stores already-extracted clean text, clean same-site navigation links (`PAGE_LINKS`, ensuring cached landing pages follow identical links), public metadata, and verbatim `robots.txt` rules (no raw fetched HTML markup stored, no second stripping pass). Pages are keyed strictly under the exact fetched URL (never page-declared `rel=canonical`); partial/failed/deadline-hit/budget-hit results are never cached; query-cache entries expire no later than the constituent cached pages they were built from.
  - All returned `ExternalDocumentEvidence` records enforce `untrusted = true`, `excerpt <= 2,400` chars (raised from `800` in Wave 7; see §11), `title <= 160` chars, and `LOCAL_RUNTIME_WINS` precedence in `DefaultPlanningToolExecutor`.

### 8.2 Wave 2 External Services Inventory & Observed `robots.txt` Rules

| Service | Base URL | Endpoints Used | Auth & Role | Rate Limits | License, Terms & Observed `robots.txt` | Official Doc URL & Check Date | Classification |
|---|---|---|---|---|---|---|---|
| **Modrinth API v2** | `https://api.modrinth.com` | `GET /v2/project/{id\|slug}`<br>`GET /v2/search` | **None** (public read-only; custom `User-Agent` required). **Metadata identity & official link discovery ONLY (`wiki_url`, `source_url`, `issues_url`); Modrinth `body`/`description` and `modrinth.com` HTML pages are NEVER returned as documents.** Confirmed ONLY when name/id matches AND (`loader`+`mcVersion` both match OR same code-host `owner/repo`), rejecting repo conflicts and community hosts. | **Documented**: `300 req/min` per IP (`X-Ratelimit-Limit`, `X-Ratelimit-Remaining`, `X-Ratelimit-Reset`). Aria adds `>= 250 ms` spacing, `7d` identity cache, and `0` retries on `429`. | Modrinth API License & Terms of Use (prohibits AI/ML training on Modrinth content — honored by keeping Modrinth strictly local metadata-only); fixed API host skips `/robots.txt`. | `https://docs.modrinth.com/api/`<br>`https://docs.modrinth.com/api/operations/getproject/`<br>`https://modrinth.com/legal/terms`<br>Checked: `2026-12-18` | **Documented** + **Observed** (`200 OK` / `404`, §8.5) + **Simulated** |
| **GitHub Public Author Docs & Wikis** | `https://api.github.com`<br>`https://raw.githubusercontent.com`<br>`https://github.com` | `GET /repos/{owner}/{repo}/readme[?ref=...]` (`Accept: application/vnd.github.raw+json`)<br>`GET /repos/{owner}/{repo}/contents/docs[?ref=...]` (listing & `404` cached)<br>`GET /{owner}/{repo}/{ref}/...` (raw; validated percent-encoded segments, whole-word subject match only)<br>`GET /{owner}/{repo}/wiki[/{page}]` (HTML; governed by `github.com/robots.txt`) | **None** (public repositories only; `User-Agent` mandatory on `api.github.com`). Scoped to declared/Modrinth-confirmed repositories; cached README served even when `api.github.com` is rate-limited or unreachable. | **Documented**: unauthenticated `api.github.com` REST = `60 req/hr` per IP (`403`/`429` with `x-ratelimit-remaining: 0` + `x-ratelimit-reset` handled as `RATE_LIMITED` cooldown up to `3,600 s`).<br>**Assumed / Unknown**: exact anti-abuse ceilings on `raw.githubusercontent.com` and GitHub Wiki HTML. | GitHub Terms of Service & Acceptable Use Policies; repositories retain their own licenses (e.g., MIT, LGPL-3.0, CC BY-NC-SA 4.0). **Observed `github.com/robots.txt` (`2026-12-18`, `30,190` chars)**: permits public `/<owner>/<repo>/wiki` pages under `User-agent: *` while listing named AI bots (`GPTBot`, `ClaudeBot`, `PerplexityBot`, etc.) separately. Never bundled in JAR; `<= 2,400`-char excerpt (raised from `800` in Wave 7; see §11) + URL attribution only. | `https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api`<br>`https://docs.github.com/en/rest/using-the-rest-api/getting-started-with-the-rest-api`<br>`https://docs.github.com/en/site-policy/github-terms/github-terms-of-service`<br>Checked: `2026-12-18` | **Documented** + **Observed** (`200 OK` README/docs/wiki, `404`, `robots.txt`, §8.5) + **Assumed** (raw/wiki limits) + **Simulated** |
| **Official Minecraft Wiki (EN & ZH)** | `https://minecraft.wiki`<br>`https://zh.minecraft.wiki` | `GET /robots.txt` (checked first, cached `24h` verbatim)<br>`GET /w/<Encoded_Title>` (**direct article HTML pages only**; `api.php` path deleted per B2e; max `3` title candidates per site) | **None** (public read-only). Chinese queries try `zh.minecraft.wiki` first with fallback to `minecraft.wiki`; non-Chinese queries use `minecraft.wiki`. NEVER bypasses `robots.txt` or alters `User-Agent`. | **Documented etiquette**: descriptive `User-Agent`, sequential requests, `Accept-Encoding: gzip`, honor `Retry-After`.<br>**Assumed / Unknown**: exact Weird Gloop per-IP rate ceiling & Cloudflare trigger thresholds. Aria enforces `>= 250 ms` spacing, `48h` cache, and `0` retries on `429`/`503`/challenges. | Community prose under **CC BY-NC-SA 3.0** (`https://meta.weirdgloop.org/w/Meta:Copyrights`); Mojang Studios / Microsoft retains Minecraft IP; hosted by Weird Gloop.<br>**Observed `robots.txt` (`2026-12-18`, EN `4,150` B / ZH `4,536` B)**: `User-Agent: *` disallows `/*api.php`, `/*rest_v1/`, `/*rest.php/`, `/*?action=`, `/*?search=`, `/w/File:`, `/w/Special:`, `/w/User:`, `/w/Bucket:`, and **permits** `/w/<Article_Title>`. **IMPORTANT OPERATOR NOTICE FOR PUBLIC RELEASE**: both `minecraft.wiki/robots.txt` and `zh.minecraft.wiki/robots.txt` include a `### AI bots ###` section disallowing `/` for 28 named AI bots (`GPTBot`, `CCBot`, `Google-Extended`, `ClaudeBot`, `Claude-SearchBot`, `OAI-SearchBot`, `PerplexityBot`, `Bytespider`, `meta-externalagent`, `Applebot`, etc.). Aria fetches one article page per explicit player question under the general `*` rules, caches it locally (`48h`), and never changes its `User-Agent` to evade rules; **the project owner should request explicit approval from the Minecraft Wiki / Weird Gloop operators before public release.** | `https://minecraft.wiki/w/Minecraft_Wiki:Copyrights`<br>`https://zh.minecraft.wiki/w/Minecraft_Wiki:%E8%91%97%E4%BD%9C%E6%9D%83`<br>`https://meta.weirdgloop.org/w/Meta:Copyrights`<br>`https://weirdgloop.org/`<br>Checked: `2026-12-18` | **Documented** + **Observed** (`200 OK` `/w/Redstone_Comparator` `664,968 B` & ZH `702,358 B`, `robots.txt`, §8.5) + **Assumed** (rate/Cloudflare thresholds) + **Simulated** |
| **Generic Official Mod Wikis & Documentation Sites** *(mod-declared or Modrinth-confirmed HTTPS hosts)* | Mod-specific HTTPS (`443`) hosts (e.g., `wiki.aidancbrady.com`, `wiki.createmod.net`, `docs.neoforged.net`, `guide.appliedenergistics.org`, `*.github.io`, `*.readthedocs.io`, `*.gitbook.io`) | `GET /robots.txt` (cached `24h` verbatim)<br>MediaWiki-style sites: direct article HTML pages under site's own path prefix (`/wiki/<Title>` or `/w/<Title>`, max `3` candidates; `api.php` deleted)<br>Generic doc sites: declared HTTPS page + at most `1` whole-word-matching same-site link follow (no query strings, no non-article namespaces) | **None** (public HTTPS:443 only; zero per-mod hardcoding; pre-filters denylisted/non-HTTPS/`.json` declared URLs; unified multi-tenant `UrlSecurityPolicy.isSameSite` prevents cross-tenant hops on `wiki.gg`, `miraheze.org`, `github.io`, `readthedocs.io`, `gitbook.io`, `blogspot.com`, `wordpress.com`, `s3.amazonaws.com`/`amazonaws.com`, etc.). | **Assumed / Unknown**: per-site numeric rate limits vary by host. Aria obeys `robots.txt` (RFC 9309), enforces `>= 250 ms` spacing, max `2` redirects, `1 MiB` text cut-off, `48h` cache, max `10` requests/retrieve, and `0` retries on `429`/`503`/bot challenges. | Site/project-specific (unknown third-party wiki prose treated conservatively as copyrighted/ARR). **Observed `wiki.aidancbrady.com/robots.txt` (`2026-12-18`, `1,277` B)**: `User-agent: *` explicitly declares `Allow: /wiki/`, `Disallow: /w/api.php`, `Disallow: /w/rest.php`, `Disallow: /wiki/Special:`. **Observed `wiki.createmod.net` (`2026-12-18`)**: `/robots.txt` `404`, `/wiki/Mechanical_Press` `404`, landing page is a JS SPA (`18,471` B) -> dropped cleanly by B3 relevance gate (`NO_RESULTS`). | `https://www.rfc-editor.org/rfc/rfc9309`<br>`https://docs.neoforged.net/docs/1.21.1/`<br>Checked: `2026-12-18` | **Documented** (RFC 9309) + **Observed** (`wiki.aidancbrady.com` `200 OK` `180,057 B` + `robots.txt`, `wiki.createmod.net` SPA, §8.5) + **Assumed** (other site limits/licenses) + **Simulated** |

### 8.3 Permanently Denylisted & Non-Auto-Fetched Hosts

Enforced fail-closed in `UrlSecurityPolicy.isDenylistedHost` (exact host + all subdomains) and pre-filtered from `descriptor.declaredUrls()` before candidate execution (D4):

- **No Public API / Anti-Bot / Non-Redistributable Key Platforms**: `mcmod.cn` (no official public API, anti-bot barriers — manual player reference only; supersedes legacy Python §4.3 draft), `curseforge.com` (requires non-redistributable `x-api-key` and prohibits scraping).
- **Scraping-Prohibited or High-Noise Community Sites**: `fandom.com`, `wikia.com` (Fandom Terms of Use prohibit automated scraping + abandoned forks), `reddit.com`, `redd.it`, `bilibili.com`, `b23.tv`, `tieba.baidu.com`, `baidu.com`, `discord.gg`, `discord.com`.
- **General Search Engines & Paid Search APIs (Out of Route B Scope)**: `google.com`, `bing.com`, `duckduckgo.com`, `yahoo.com`, `yandex.com`, `yandex.ru`, `brave.com`, `tavily.com`, `exa.ai`, `serper.dev`, `sogou.com`, `so.com`, `perplexity.ai`.
- **Shorteners & Unofficial Mod Repost Mirrors**: `bit.ly`, `tinyurl.com`, `t.co`, `9minecraft.net`.
- **Metadata-Only Exclusion**: `modrinth.com` / `www.modrinth.com` / `api.modrinth.com` are excluded from `SourceDiscoveryOrchestrator` document fetch candidates so `mods.toml` `displayURL` links never fetch rendered Modrinth project HTML `body`/`description`.

### 8.4 Wave 2 Evidence Classification Summary

| Behavior / Claim | Classification | Evidence Basis |
|---|---|---|
| Modrinth v2 endpoints, `300 req/min` limit, custom `User-Agent` requirement, AI/ML training restriction; GitHub REST `60 req/hr` unauthenticated limit, `403`/`429` `x-ratelimit-remaining: 0` + `x-ratelimit-reset` rule; Minecraft Wiki CC BY-NC-SA 3.0; RFC 9309 `robots.txt` | **Documented** | Upstream official documentation & terms checked `2026-12-16` and `2026-12-18` (URLs in §8.2 and `reports/f-search/sources/source-audit.md`). |
| Undocumented rate limits on `raw.githubusercontent.com`, GitHub Wiki HTML, Weird Gloop Cloudflare challenge thresholds, and arbitrary third-party mod wiki prose licenses | **Assumed / Unknown** | Not published as fixed public guarantees; mitigated fail-closed via `robots.txt`, `>= 250 ms` rate spacing, `0` retries on `429`/`503`/bot challenges, `<= 2,400`-char excerpts (raised from `800` in Wave 7; see §11), and URL attribution. |
| Bounded `O(n)` HTML/MD/text extraction (A1–A3), `>= 600 KB` MediaWiki fixture, 1 MiB text truncation vs 256 KiB JSON/`robots.txt` (B1), direct article pages & relevance gate (B2–B8), cache consistency/integrity (C1–C7), DNS/dripper/10-req-budget/429/503/GitHub cooldown/TLS hostname & CA checks (D1–D5), privacy guards & player-name matching/exemption (E1–E2), `P3` fixes, and `DefaultPlanningToolExecutor` integration | **Simulated** | Automated offline JUnit 5 suite against isolated loopback / injected transport test doubles (`73` classes, `713` total: `711` passed, `2` opt-in skipped, `0` failed after merging `origin/main` `c998cc1`) plus `32/32` NeoForge GameTests (`runGameTestServer`, `8.170 s`). Automated tests run with `-Daria.externalKnowledge.enabled=false` and do **not** prove live internet reachability, live Minecraft GUI interaction, `@EventBusSubscriber` event firing, or live cloud model execution. |
| Live host reachability, real HTTP status codes, decompressed page sizes (`664,968 B` EN / `702,358 B` ZH), `robots.txt` directives (`minecraft.wiki`, `zh.minecraft.wiki`, `wiki.aidancbrady.com`, `github.com`), real-site passage quality (`4a–4e`), and `0`-request cache replay (`4f`) | **Observed (see §8.5)** | Executed once on `2026-12-18` (`07:03:51Z`–`07:03:57Z`) by `qa-reviewer` via `ExternalKnowledgeLiveSmokeTest#liveAcceptanceSuite4aThrough4f` using production `RouteBExternalKnowledgeService` + `PinnedTlsHttpTransport` + `DnsResolver.SYSTEM` (`28` wire requests Pass 1, `0` wire requests Pass 2, `<= 7`/host, `0` 429s, `0` challenges). Full log committed at `reports/f-search/live-acceptance-log.md`. |
| NeoForge `@EventBusSubscriber` login/logout firing (`OnlinePlayerNameRegistry`), real Minecraft `1.21.1` GUI client rendering/toggle click, and live cloud LLM tool-calling turns | **Not Verified** | Event wiring cannot be unit-tested; headless Linux sandbox has no GUI client; strictly `0` paid API keys or cloud model calls executed. |

### 8.5 Live Acceptance Run Results (`OBSERVED_LIVE_ACCEPTANCE`, `4a–4f`)

- **Status**: `OBSERVED — 100% PASS on Run #1 of 3` (`2026-12-18T07:03:51Z` – `2026-12-18T07:03:57Z`, executed by `qa-reviewer`; full 28-request wire log, excerpts, and cached `robots.txt` dump committed in `reports/f-search/live-acceptance-log.md`).
- **Opt-In Reproducible Command** (skipped by default in `./gradlew test` because `mod/build.gradle` sets `aria.externalKnowledge.enabled=false`):
  ```bash
  cd mod && env -u ARIA_LLM_API_KEY \
    JAVA_HOME="$PWD/../.tools/jdk-21" \
    JAVA_TOOL_OPTIONS="-Daria.externalKnowledge.liveSmoke=true" \
    ./gradlew test --tests '*ExternalKnowledgeLiveSmokeTest' --rerun --no-daemon --info
  ```

| Case | Operation & Input (MC `1.21.1`, `neoforge`) | Observed Outcome | Wire Latency & Size | Returned Source & Excerpt Verification |
|---|---|---|---|---|
| **4a** | `SEARCH_GAMEPLAY_KNOWLEDGE` — `"redstone comparator"` (no descriptor) | `OK` (`fromCache=false`) | `517 ms`; `664,968 B` HTML (`200 OK`) | `https://minecraft.wiki/w/Redstone_Comparator` — `718`-char lead excerpt containing `"signal"`, `0` `{`, `0` `"Jump to"`. |
| **4b** | `SEARCH_GAMEPLAY_KNOWLEDGE` — `"红石比较器"` (no descriptor) | `OK` (`fromCache=false`) | `516 ms`; `702,358 B` HTML (`200 OK`) | `https://zh.minecraft.wiki/w/%E7%BA%A2%E7%9F%B3%E6%AF%94%E8%BE%83%E5%99%A8` — `743`-char excerpt starting with `"红石比较器..."`. |
| **4c** | `LOOKUP_MOD_DOCUMENTATION` — `"Digital Miner how to use"` (`mekanism:digital_miner`, `Mekanism 10.7.19`, declared `aidancbrady.com/mekanism/` & GitHub issues) | `OK` (`fromCache=false`) | `2,321 ms`; `180,057 B` HTML (`200 OK`) | `https://wiki.aidancbrady.com/wiki/Digital_Miner` — `560`-char `Usage:` excerpt containing `"Digital Miner"`. Skipped `docs/Development.md` (`0` hits). |
| **4d** | `LOOKUP_MOD_DOCUMENTATION` — `"Cooking Pot how to cook"` (`farmersdelight:cooking_pot`, `Farmer's Delight 1.3.4`, declared `github.com/vectorwing/FarmersDelight` & issues) | `OK` (`fromCache=false`) | `1,765 ms`; `213,953 B` HTML (`200 OK`) | `https://github.com/vectorwing/FarmersDelight/wiki/Cooking-Pot` — `477`-char `Cooking:` excerpt containing `"Cooking Pot"`. |
| **4e** | `LOOKUP_MOD_DOCUMENTATION` — `"Mechanical Press usage"` (`create:mechanical_press`, `Create 6.0.10`, declared CurseForge & GitHub issues) | `NO_RESULTS` (`no_relevant_document`) | `1,488 ms` (`0` hits to `curseforge.com`) | Honest `NO_RESULTS`: `curseforge.com` pre-filtered; `wiki.createmod.net/wiki/Mechanical_Press` `404`; JS SPA landing / README / wiki landing dropped by B3 relevance gate. |
| **4f** | Immediate replay of `4a–4e` | Identical (`OK`×4, `NO_RESULTS`×1; all `fromCache=true`) | `0 ms` each; **`0` wire requests** | Identical titles, URLs, `docId`s, and excerpts for all 5 cases (`pass2Delta = 0`). |

*(Prior Wave 2 initial smoke on `2026-12-18T02:00:30Z` additionally observed `api.modrinth.com/v2/project/mekanism` `200 OK` (`x-ratelimit-limit: 300`), `api.github.com/repos/mekanism/Mekanism/readme` `200 OK` (`x-ratelimit-limit: 60`), `raw.githubusercontent.com/mekanism/Mekanism/1.21.1/README.md` `404`, and `minecraft.wiki/api.php` `BLOCKED_ROBOTS`.)*

### 8.6 Complete `RetrievalResponse.detailMessage` Value Reference

Stable cross-team contract values consumed by Team A's `DefaultPlanningToolExecutor` (PR #20) are highlighted in **bold**:

| Emitter | `RetrievalStatus` | `detailMessage` | Meaning / Trigger |
|---|---|---|---|
| `RouteBExternalKnowledgeService` | `CANCELLED` | `"cancelled"` | Cooperative `CancellationToken` cancelled before, during, or on exception. |
| `RouteBExternalKnowledgeService` | `DISABLED_BY_POLICY` | `"disabled_by_policy"` | External retrieval switch (`ExternalKnowledgeSettings`) is OFF. |
| `RouteBExternalKnowledgeService` | `DISABLED_BY_POLICY` | **`"privacy_refused:<reason>"`** | `OutboundPrivacyGuard` blocked outbound request; `<reason>` is one of `secret_token`, `uuid`, `coordinates`, `file_path`, `ip_address`, `player_name`, or fallback `unknown`. Mapped by Team A to `EXTERNAL_PRIVACY_REFUSED`. |
| `RouteBExternalKnowledgeService` | `ERROR` | `"null_request"` | Caller passed `null` `RetrievalRequest`. |
| `RouteBExternalKnowledgeService` | `ERROR` | `"retriever_exception:<SimpleClassName>"` | Unexpected `RuntimeException` escaped retriever. |
| `RouteBExternalKnowledgeService` | `UNAVAILABLE` | `"empty_retriever_response"` | Retriever returned `null`. |
| `RouteBExternalKnowledgeService` | `NO_RESULTS` | `"no_non_empty_documents"` | Retriever returned `OK` but every document had an empty excerpt. |
| `SourceDiscoveryOrchestrator` | `OK` | `""` | One or more B3-relevant documents returned (`fromCache == (wireRequests == 0)`). |
| `SourceDiscoveryOrchestrator` | `CANCELLED` | `"cancelled"` | Cancelled before/between steps or `FetchOutcome.Status.CANCELLED`. |
| `SourceDiscoveryOrchestrator` | `ERROR` | `"null_request"` | `request == null`. |
| `SourceDiscoveryOrchestrator` | `NO_RESULTS` | `"empty_query"` | Blank `sanitizedQuery` and no descriptor subject. |
| `SourceDiscoveryOrchestrator` | `NO_RESULTS` | **`"no_relevant_document"`** | Sources completed with zero B3-relevant documents (negative-cached `15m` when no partial failure occurred). Mapped by Team A to `external_no_relevant_document`. |
| `SourceDiscoveryOrchestrator` | `NO_RESULTS` | `"request_budget_exceeded"` | Zero relevant documents collected when the `10`-request per-`retrieve` budget was exhausted (never negative-cached). |
| `SourceDiscoveryOrchestrator` | `ERROR` | `"timeout"` | `6,000 ms` retrieval deadline or `3,000 ms` per-request deadline exceeded with zero collected documents. |
| `SourceDiscoveryOrchestrator` | `UNAVAILABLE` | `"rate_limited"` | `FetchOutcome.Status.RATE_LIMITED` (`429`, `503 Retry-After`, or GitHub `x-ratelimit-remaining: 0`). |
| `SourceDiscoveryOrchestrator` | `UNAVAILABLE` | `"offline"` | `FetchOutcome.Status.OFFLINE_OR_IO` (DNS failure, socket I/O error, TLS handshake/hostname/CA rejection). |
| `SourceDiscoveryOrchestrator` | `DISABLED_BY_POLICY` | `"blocked:bot_challenge"` | `FetchOutcome.Status.BLOCKED_BOT_CHALLENGE` (Cloudflare/CAPTCHA challenge; cooldown active, `0` retries). |
| `SourceDiscoveryOrchestrator` | `DISABLED_BY_POLICY` | `"blocked:robots_disallow"` | `FetchOutcome.Status.BLOCKED_ROBOTS` (disallowed by host's `robots.txt`). |
| `SourceDiscoveryOrchestrator` | `DISABLED_BY_POLICY` | `"blocked:url_policy"` | `FetchOutcome.Status.BLOCKED_POLICY` (unsafe scheme/port/userinfo/IP literal/denylisted host/private DNS IP/malformed redirect). |
| `SourceDiscoveryOrchestrator` | `ERROR` | `"body_too_large"` | `FetchOutcome.Status.BODY_TOO_LARGE` (JSON or `robots.txt` exceeded `262,144` B, or headers too large). |
| `SourceDiscoveryOrchestrator` | `ERROR` | `"bad_content_type"` | `FetchOutcome.Status.BAD_CONTENT_TYPE` (missing or disallowed media type). |
| `SourceDiscoveryOrchestrator` | `ERROR` | `"redirect_limit"` | `FetchOutcome.Status.REDIRECT_LIMIT` (more than `2` redirect hops). |
| `SourceDiscoveryOrchestrator` | `ERROR` | `"http_error"` / `"http_error:<detail>"` | `FetchOutcome.Status.HTTP_ERROR` (other non-2xx HTTP status; `<detail>` trimmed `<= 64` chars). |

## 9. Wave 3C OpenAI-Compatible Chat Completions Protocol Update

- **Endpoint & Default Preset**: `POST {baseUrl}/chat/completions` (`https://api.openai.com/v1` for `CloudProviderPreset.OPENAI`). `OPENAI` default `modelId` is updated from `gpt-4.1-mini` to `gpt-6-luna`; `DEEPSEEK` (`deepseek-flash`) and `OPENAI_COMPATIBLE` (`""`) remain unchanged. `CloudProviderConfig` retains its 5-component record and 5 `aria-cloud.json` keys with raised defaults: `DEFAULT_MAX_OUTPUT_TOKENS = 2,048`, `MAX_MAX_OUTPUT_TOKENS = 16,384`, `DEFAULT_TIMEOUT_MS = 45,000` (plus `CONNECTION_TEST_MAX_TOKENS = 512`, `AMBIENT_MAX_OUTPUT_TOKENS = 512` within the `2,048`-byte ambient request cap, and ambient timeout cap `20,000 ms`).
- **Token-Limit & Reasoning Parameters**:
  - `max_completion_tokens` is sent by default when `providerPreset == OPENAI` or the parsed `baseUrl` host is `api.openai.com` (case-insensitive, no DNS lookup). `DEEPSEEK` and other `OPENAI_COMPATIBLE` endpoints continue sending `max_tokens` by default.
  - `reasoning_effort` is sent only for `OPENAI` / `api.openai.com`, omitted for legacy non-reasoning prefixes (`gpt-3.5`, `gpt-4-`, `gpt-4o`, `gpt-4.1`, `chatgpt-4o`, and exact `gpt-4`), and set to `"none"` (connection probe and ambient reaction), `"low"` (ordinary dialogue), or `"medium"` (planning) for all other OpenAI models without a model allowlist.
  - **Single HTTP 400 Compatibility Retry**: `OpenAiCompatibleCloudProvider` keeps a bounded in-memory LRU cache (`<= 64` entries, keyed by `endpointBindingKey|modelId`, never storing API keys; caching token-parameter preference and omitted `reasoning_effort` values per effort) and retries at most once per call only on HTTP `400` responses that explicitly reject `max_tokens`, `max_completion_tokens`, or `reasoning_effort` (re-enforcing request byte caps and recording `retryCount = 1` on a successful adapted retry, with `inferenceRequests = 1`). No retry occurs on generic `400`, `401`, `403`, `404`, `405`, `422`, `429`, `5xx`, redirects, timeouts, network errors, or cancelled calls. When an explicit unsupported-parameter HTTP `400` triggers a token-parameter swap and the retry returns a value/range HTTP `400` on the swapped parameter (for example `integer_above_max_value`), the swap is cached and the retry's value/range error is surfaced, while other retry rejections of the swapped or original token parameter stay uncached and surface the initial error.
  - **Truncation Diagnostic**: Empty/blank completion content (with no `tool_requests`) paired with `choices[0].finish_reason == "length"` maps to `CloudErrorCategory.EMPTY_RESPONSE` with an actionable Simplified Chinese message prompting the player to raise the output limit in Settings (ambient reactions return `AmbientReactionResult.error()`).
- **Evidence Classification (`2026-12-20`)**:
  - OpenAI Chat Completions `max_completion_tokens`, `reasoning_effort`, `finish_reason == "length"`, and `gpt-6-luna` default model ID: **Documented** (reference: `https://platform.openai.com/docs/api-reference/chat/create`; **not live-verified in this offline run** — zero real API keys or live cloud calls were executed; the prior HTTP `400` on `gpt-6-luna` with `max_tokens` came from the owner's `v0.1.0-wave3b-pre.1` playtest report, and whether a given OpenAI model accepts `reasoning_effort = "none"` is handled defensively by the single HTTP `400` omission retry).
  - Payload selection, single-retry HTTP `400` adaptation, LRU caching, and `finish_reason == "length"` handling: **Simulated** via offline JUnit 5 loopback HTTP tests.


## 10. Wave 6 — installed reference material and identity (2026-12-21)

- **Observed in pinned source:** [NeoForge 21.1.268](https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.268/) for Minecraft Java 1.21.1, LGPL v2.1 per its mod manifest. `ResourcePackLoader` uses `mod/<id>[,<id>…]` with `KnownPack("neoforge", id, version)`. The patched `Pack` constructor in the resolved sources changes the source of children of `mod_resources`, even though the initial source is `PackSource.DEFAULT`. The client reload listener indexes only namespaced mod resources, not player books, chat or arbitrary files. Public excerpts are untrusted context, not evidence of a local recipe or permission to act.
- **Observed in a disposable test:** Alex's Mobs [1.22.9, Forge 1.20.1](https://github.com/AlexModGuy/AlexsMobs/blob/09755dade2cfbdf14839e026d3af446f9d3ff843/build.gradle) ([manifest: GNU LGPL](https://github.com/AlexModGuy/AlexsMobs/blob/09755dade2cfbdf14839e026d3af446f9d3ff843/src/main/resources/META-INF/mods.toml)). The upstream [Chinese and English language files](https://github.com/AlexModGuy/AlexsMobs/tree/09755dade2cfbdf14839e026d3af446f9d3ff843/src/main/resources/assets/alexsmobs/lang) and [public creature article](https://github.com/AlexModGuy/AlexsMobs/blob/09755dade2cfbdf14839e026d3af446f9d3ff843/src/main/resources/assets/alexsmobs/book/animal_dictionary/zh_cn/devils_hole_pupfish.txt) were mounted as test resources in a simulated pack, not a running port. `alexsmobs:pupfish_locator` resolved to `Strange Fish Finder` and an excerpt from another article containing the Chinese item name, fish, wave and chunk. Verified in the serialized first model request. The specific 1.21.1 port and its contents remain unknown.
- **Documented, not live:** Dragon Mounts Remastered [1.8.0-pre, 1.21.1, PolyForm Noncommercial 1.0.0](https://github.com/Wyrmheart-Team/Dragon_Mounts_Remastered/blob/a8f8c2774a86e5aa61a4f6287751e80d060a55bd/gradle.properties) uses [a translatable type name for breed/variant](https://github.com/Wyrmheart-Team/Dragon_Mounts_Remastered/blob/a8f8c2774a86e5aa61a4f6287751e80d060a55bd/src/main/java/dmr/DragonMounts/server/entity/TameableDragonEntity.java). For unnamed entities the game adapter accepts a bounded type-scoped translation key, not player name tags. `dmr:dragon` alone cannot prove breed, abilities or disposition. It is not evidence for a different dragon mod.
- **Simulated:** versioned loader compatibility, Modrinth project resolution and documentation pages used injected responses. The existing §8 network policy applies. No commercial inference, public network requests by the tested mod, third-party mod distribution or third-party guide data in Aria assets. No new runtime dependency.

## 11. Wave 7 — Native Tool-Calling Agent, Local Inspection & Retrieval Quality (2026-12-21)

- **OpenAI-Compatible Native Tool Calling & Budgets (Documented; Simulated offline)**:
  - Reference: `https://platform.openai.com/docs/api-reference/chat/create` (not live-verified in this run; zero real API keys or live cloud calls executed).
  - `OpenAiCompatibleCloudProvider` sends `tools` (20 local tools, or 23 when external retrieval is enabled) with `tool_choice: "auto"` on active rounds, and `tool_choice: "none"` on `finalRound` when prior native rounds are replayed (`allowNativeToolCalls = false` so dropped calls never execute). Ordered `assistant(tool_calls)` and 1:1 `role: "tool"` (`tool_call_id`, `content`) messages are replayed with `integer`/`boolean` argument types restored and duplicate `tool_call_id`s deduplicated across rounds; `continuation_hint` merges into `userContext` when the last message is already `role: "user"` to avoid consecutive `user` messages.
  - The single HTTP `400` compatibility retry (extending §9) also covers explicit rejections of `tools`, `tools[...]`, `tools.*`, and `tool_choice`, falling back to explicit JSON `tool_requests` and caching `nativeToolsSupported = false` in the bounded 64-entry in-memory LRU cache (including two-parameter `400` sequences across turns). A `finalRound` value error on `tool_choice: "none"` triggers a single fallback retry without persisting `nativeToolsSupported = false`. On turn requests where `reasoning_effort: "none"` is rejected/omitted and `"low"` is not omitted, the provider falls back to `"low"` rather than omitting it (connection probe and ambient reactions still omit `"none"`).
  - `CloudProviderConfig` keeps its 5-component record and raises defaults from §9 to `DEFAULT_MAX_OUTPUT_TOKENS = 8,192` (max `16,384`) and `DEFAULT_TIMEOUT_MS = 90,000` (max `120,000`); existing `config/aria-cloud.json` files are not overwritten. `MAX_REQUEST_BYTES = 196,608`, `MAX_RESPONSE_BYTES = 262,144`. Planning `reasoning_effort` scales from `"medium"` to `"low"` when `maxOutputTokens <= 2,048`, and `JavaTurnRuntime` performs at most one bounded recovery call on `finish_reason == "length"` (including on the final synthesis round when time budget remains).
- **Adaptive Stateless OpenAI Responses API (`pre.2`, Owner-reported trigger; Documented/Observed schema; Simulated offline)**:
  - **Trigger (Owner-reported from `v0.1.0-wave7-pre.1` live playtest, 2026-12-21)**: `gpt-6-luna` returned HTTP `400` on `POST /v1/chat/completions` when combining function `tools` with `reasoning_effort` (`Function tools with reasoning_effort are not supported for gpt-6-luna in /v1/chat/completions. To use function tools, use /v1/responses or set reasoning_effort to 'none'`). Omitting `reasoning_effort` on retry still fails because the server defaults to a non-`none` effort.
  - **Upstream schema reference (Documented / Observed in source, checked `2026-12-21`)**: `https://platform.openai.com/docs/api-reference/responses` and [`openai/openai-python`](https://github.com/openai/openai-python) commit `f8be693bd1fc2c8e4f2e2e8d4270f7b26f93ccb8` (`Apache-2.0`): `ResponseCreateParamsBase` (`model`, `store`, `include`, `input`, `instructions`, `max_output_tokens`, `reasoning`, `tool_choice`, `tools`), `ResponseIncludable` (`"reasoning.encrypted_content"`), `FunctionToolParam` (flattened `type`/`name`/`description`/`parameters` with explicit `strict: false` because Aria's 23 tool schemas omit optional keys from `required`), `EasyInputMessageParam`, `FunctionCallOutput`, and output/input parity for `ResponseReasoningItem` (`id`, `summary`, `encrypted_content`), `ResponseOutputMessage` (`id`, `content`, `role`, `status`, optional `phase: "commentary" | "final_answer"`), and `ResponseFunctionToolCall` (`call_id`, `name`, `arguments`, optional `id`/`status`).
  - **Adaptive routing & fallback (Simulated offline via loopback HTTP; zero model-name hardcoding; still at most 1 retry per call)**:
    - When `POST {baseUrl}/chat/completions` returns an HTTP `400` combining `tools` and `reasoning_effort` (checked before generic `param` branches, ignoring trailing `Allowed`/`Supported` parameter lists), OpenAI-native endpoints (`CloudProviderPreset.OPENAI` or host `api.openai.com`) whose error mentions `v1/responses` retry once on stateless `POST {baseUrl}/responses` with `store: false`, preserving `reasoning.effort` (`low`/`medium`) and native tools, and cache `useResponsesApi = true` per `endpointBindingKey|modelId` (including on HTTP `200` `finish_reason == "length"`). `include: ["reasoning.encrypted_content"]` is sent only when tools are present, `tool_choice != "none"`, and `reasoning.effort` is non-empty and not `"none"`. `CloudPromptAssembler` reserves `256` bytes of `MAX_REQUEST_BYTES` headroom for the `/responses` envelope.
    - Non-OpenAI `OPENAI_COMPATIBLE` endpoints (or OpenAI-native endpoints after `/responses` is marked unavailable) retry once on `/chat/completions` with `reasoning_effort: "none"` when the error offers `'none'` and `"none"` was not already sent or omitted; otherwise (or once `"none"` is rejected on a subsequent turn) they fall back to `useNativeTools = false` (explicit JSON `tool_requests`).
    - On a `/responses` probe, HTTP `400` for `reasoning.effort`, value/range `max_output_tokens`, or ephemeral `tool_choice: "none"` keeps `useResponsesApi = true`; prompt/context `400` codes (`context_length_exceeded`, `invalid_prompt`, `content_policy_violation`) do not lock out `/responses`; other `400`s (including unsupported `max_output_tokens`) and `404`/`405` record `useResponsesApi = false` (plus `toolsRequireReasoningNone = true` when `'none'` was offered) for subsequent turns without a 3rd attempt. On cached `/responses`, prompt/context `400`s and `max_output_tokens` range errors are not retried, `404`/`405` downgrades without retrying (when `'none'` fallback applies), and other `400`s retry once on `/chat/completions` with `reasoning_effort: "none"` when offered.
    - `OpenAiResponsesCodec` translates responses back through `CloudReplyParser`: `failed`, `cancelled`, `in_progress`, and `queued` statuses throw `PROVIDER_ERROR` (redacted); `phase: "commentary"` text is kept separate from `final_answer` text (used only when no non-commentary text exists) while still replaying verbatim; `incomplete`/`in_progress` (and incomplete blank-argument) `function_call` items become empty-name stubs so `CloudReplyParser` skips execution while still blocking `action`/`memory_updates` and setting `NOTE_DROPPED_NATIVE_TOOL_CALLS` on `finalRound`.
    - **In-memory replay cache & trimming**: `responsesOutputCache` is a bounded LRU of `24` completed tool-call rounds (`<= 131,072` bytes / `128 KiB` per round), keyed by `endpointBindingKey|modelId`, a per-instance 32-byte `SecureRandom`-salted SHA-256 prefix of the API key (reusing `SessionCredentialStore.computeSaltedDigest`), `requestId`, and exact validated `call_id`s (rejecting padded/NUL/mismatched/redacted IDs, `putIfAbsent`). It is cleared (with a generation counter blocking late in-flight writes) on `shutdown()`, `CloudConfigManager.clearConfiguration()` (which also clears `capabilityCache`), and `saveConfiguration()` whenever credentials change. When a `/responses` payload exceeds `MAX_REQUEST_BYTES`, the codec first replaces the oldest verbatim round with a synthetic fallback (omitting both `rs_*` and `fc_*` `id` to avoid orphan pairing), then shrinks `function_call_output` (`2,000` / `600` chars), then drops the oldest round atomically (removing `tools`/`tool_choice` if all rounds are dropped under `tool_choice: "none"`).
    - **Scope & unverified boundary**: `testConnectionAsync` and `generateAmbientReaction` send tool-free requests on `/chat/completions`; strictly Responses-only models that reject even tool-free `/chat/completions` are deferred. Live OpenAI `/v1/responses` behavior (including `gpt-6-luna` `store: false` `encrypted_content` replay) was **not** live-verified in this offline run.
- **OW2 ASM 9.10.1 (Observed in pinned NeoForge 21.1.268 classpath & POM; zero new `build.gradle` dependency)**:
  - `org.ow2.asm:asm:9.10.1` — [OW2 ASM](https://asm.ow2.io/), license [BSD-3-Clause](https://asm.ow2.io/license.html), already provided strictly by NeoForge `21.1.268` on compile and runtime classpaths (not shaded or bundled into Aria's JAR).
  - Used by `ModBytecodeSummarizer` (`ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG`, non-executing, `<= 256 KiB` per `.class`, bounded method/constant/output caps, `Type.METHOD`-safe) strictly inside the owning installed mod's `SecureJar` root (`aria`, `minecraft`, `neoforge`, `java`, `fml`, and JDK/LWJGL/Netty/Minecraft/NeoForge class prefixes excluded).
  - **Observed in `securejarhandler-3.0.8`**: `UnionFileSystem` drops `LinkOption.NOFOLLOW_LINKS`, so `NeoForgeModInspectionService` inspects `SecureJar.getPrimaryPath()` (returning non-symlink default-filesystem directories directly, unwrapping Jar-in-Jar `UnionFileSystem` chains up to depth 8 for regular files, and returning `null` for symlinks). Secondary paths of a mixed `(jar, dir)` `SecureJar` cannot be enumerated because `UnionFileSystem.getBasePaths()` is package-private in a non-opened JPMS module.
  - **Observed in NeoForge `21.1.268` runtime**: `ModFile.findResource()` with zero arguments throws `IllegalArgumentException`; `ItemStack.getAttributeModifiers()` fires `ItemAttributeModifierEvent` (so `inspectItemMechanics` reads `DataComponents.ATTRIBUTE_MODIFIERS` with fallback to `item.getDefaultAttributeModifiers(stack)`); `Ingredient.getItems()` populates an unguarded non-volatile cache and yields `minecraft:barrier` for empty tags (so standard ingredients iterate `Ingredient.getValues()` with copied stacks and skip empty-tag placeholders); modded `item.appendHoverText` is never called off-thread (only `minecraft` namespace plus `DataComponents.LORE`).
- **Fixed-File Modpack Identity Detection (Documented formats; Simulated via unit tests)**:
  - `ModpackCatalogCapture` reads only three allowlisted relative files under the game directory with symlink and `toRealPath()` containment checks (never arbitrary paths, saves, or credentials): `config/bcc-common.toml` (Better Compatibility Checker, `<= 64 KiB`), `modrinth.index.json` (Modrinth pack index, `<= 512 KiB`, streamed with Gson `JsonReader` + `skipValue()`), and `manifest.json` (CurseForge pack manifest, `<= 512 KiB`, streamed). Cached per normalized game directory (max 16 entries) and resolved off the server thread during incremental async indexing.
- **External Retrieval Updates (Simulated offline; §8.3 denylists, `robots.txt`, SSRF/DNS-pinning, and privacy guards unchanged)**:
  - `ExternalDocumentEvidence.MAX_EXCERPT_CHARS` is raised from `800` to `2,400`, packing up to 6 relevant passages while preserving line breaks for multi-paragraph prose and `cell1 | cell2` HTML tables through `DefaultPlanningToolExecutor` and `ExternalDocumentSanitizer`.
  - `TextAndHtmlExtractor` extracts GitHub Wiki `id="wiki-body"` in amortized `O(n)` time. `GitHubSourceAdapter` ranks wiki links with Minecraft version preference, follows up to `2` `/wiki/<Page>` subpages, skips caching stub HTML, and falls back to `https://raw.githubusercontent.com/wiki/{owner}/{repo}/{page}.md` only when wiki HTML is empty or a stub (preserving non-generic HTML/slug titles for `versionMismatchPossible` checks). `MOD`-level descriptors no longer treat generic READMEs as specific-object matches or fetch `contents/docs` on empty queries; query-cache hits re-check `PassageSelector.isDocumentRelevant`.
  - GitHub `src/` tree crawling was intentionally skipped because local `search_mod_data` and `inspect_mod_behavior` inspect the exact installed 1.21.1 mod JARs with zero network calls and zero unauthenticated GitHub `60 req/hr` quota use.
- **Disposable Offline Real-Asset Probe (Observed on `45d8ed9`; zero third-party assets committed or bundled)**:
  - Mounted 5 pinned GameTest fixture JARs (see `reports/gametest/mod_inventory.json` for SHA-256 digests) plus pinned upstream samples in a temporary directory deleted immediately after the run (`1,096` total indexed articles in `1,579 ms`):
    - [Apotheosis](https://modrinth.com/mod/apotheosis) `1.21.1-8.9.0` (`LicenseRef-All-Rights-Reserved`): `334` (`patchouli` `109` en / `107` zh, `lang_info` `60` en / `58` zh; `Eterna` = `4`, `augmenting` = `5`).
    - [Create](https://modrinth.com/mod/create) `6.0.10+mc1.21.1` (`LicenseRef-Create-Mod-License`): `475` (`lang_info` `238` en / `237` zh; `mixer` = `2`).
    - [Farmer's Delight](https://modrinth.com/mod/farmers-delight) `1.21.1-1.3.4` (`MIT`): `69` (`lang_info` `35` en / `34` zh; `knife` = `2`, `dough` = `2`, `skillet` = `0` because its prose lives only in skipped `advancements.*`/`subtitles.*`).
    - [Artifacts](https://modrinth.com/mod/artifacts) `13.2.5` (`MIT`): `40` (`lang_info` `20` en / `20` zh; `umbrella` = `2`, `lookup("artifacts:umbrella", "ITEM")` = `true`, title `雨伞`).
    - [Mekanism](https://modrinth.com/mod/mekanism) `10.7.19.85` (`MIT`): `88` (`lang_info` `44` en / `44` zh; `enrichment` = `4`, `digital miner` = `8`).
    - Alex's Mobs `1.22.9` (Forge `1.20.1`, GNU LGPL, commit `09755dade2cfbdf14839e026d3af446f9d3ff843`, same repo as §10; `en_us`/`zh_cn` lang plus `devils_hole_pupfish.txt`, `underminer.txt`, `crow.txt`): `90` (`manual` `3` en / `3` zh, `lang_info` `42` en / `42` zh). `pupfish_locator` (`261` chars), `ghostly_pickaxe` (`486` chars, `9` and `幻翼膜`; `underminer` `1,436` en / `492` zh), and `crow` (`1,395` en / `363` zh, pumpkin seeds, hay bale, and item frame in both locales; `search("crow")` = `2`, `search("乌鸦")` = `2`) all matched. The 1.21.1 port's exact files remain unverified.
    - Dragon Mounts Remastered `1.8.0-pre` (`1.21.1`, PolyForm Noncommercial 1.0.0, commit `a8f8c2774a86e5aa61a4f6287751e80d060a55bd`, `src/main/resources/data/dmr/dmr/breeds/{aether,fire,ice,nether,water}.json`): `5/5` found via `searchModData` and read verbatim via `readModData` (`799`, `896`, `594`, `829`, `905` chars; `redacted=false`; `aether.json` has no `immunities` key upstream).
- **Windows IME & Live Client (Documented / Unverified)**:
  - `AriaDialogueScreen` key-dispatch ordering was audited against NeoForge `21.1.268` `ChatScreen` and updated so `EditBox` (on `ESC`) and `super.keyPressed` run before `ENTER`/`PAGEUP`/`PAGEDOWN`. Windows exclusive fullscreen (`F11`) hides the native OS IME candidate window over LWJGL 3 OpenGL (same as vanilla `ChatScreen`); interactive IME and live `gpt-6-luna` / public-web calls were not run on this headless Linux host.
