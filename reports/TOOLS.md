# TOOLS Role Handoff Report

- **Role**: TOOLS (Game knowledge & upstream integration engineer)
- **Contract revision**: `v1.0.0` (`ToolRegistryPort`, `ToolSpec`, `ToolResult`, `EvidenceRef`, `WorldSnapshot`, `AriaConfig`)
- **Date**: 2026-12-15

## 1. Changed Paths (Exclusive Scope Only)

- `backend/aria/tools/__init__.py`
- `backend/aria/tools/mcp_client.py` (`StdioMcpClient`, `McpToolDefinition`, `McpCallOutcome`, `validate_arguments_against_schema`)
- `backend/aria/tools/mcinsight_adapter.py` (`McInsightAdapter`, `VERIFIED_MCINSIGHT_TOOLS`, `extract_mcinsight_recipes`)
- `backend/aria/tools/snapshot_fallback.py` (`SnapshotFallbackTools`, `resolve_recipe_precedence`, `annotate_recipe_with_inventory`, `carried_inventory_counts`)
- `backend/aria/tools/external_docs.py` (`RestrictedExternalDocLookup`, `sanitize_untrusted_text`, `sanitize_nested_strings`, `detect_private_world_data`, `strip_private_world_data`, `validate_external_url`)
- `backend/aria/tools/registry.py` (`AriaToolRegistry` implementing `ToolRegistryPort`)
- `backend/aria/tools/probe.py` (CLI probe `--simulated` / `--live-mcp` + isolated simulated stdio MCP server)
- `backend/tests/tools/__init__.py`
- `backend/tests/tools/test_mcp_client.py`
- `backend/tests/tools/test_adapter_and_fallback.py`
- `backend/tests/tools/test_external_docs_and_probe.py`
- `docs/integrations.md`
- `reports/TOOLS.md`

No shared files, contracts, dependency files, or other workers' paths were modified.

## 2. Exact Commands Run & Outcomes

1. **Primary source inspection (read-only GitHub API/raw)**:
   - Verified `minetake01/McInsightMCP` (`main`): `mcp-server/package.json` (`mcinsight-mcp-server@0.1.0-beta.5`, MIT License, `node >= 22.12`), `LICENSE`, `README.md`, `docs/ARCHITECTURE.md`, `mcp-server/src/index.ts`, `server.ts`, `transports/stdio.ts`, `api/types.ts`, `api/result.ts`, `client/mcClient.ts`, `data/worldState.ts`, `e2e/mcp.mjs`, and all tool modules (`worldStateTools.ts`, `registryTools.ts`, `mechanicsTools.ts`, `guideTools.ts`, `codeTools.ts`, `recipeImageTools.ts`, `result.ts`, `helpers.ts`).
   - Verified Astra Companion (`https://www.curseforge.com/minecraft/mc-mods/astra-companion` by `lu4ik_`, NeoForge 1.21.1) public listing and documented explicit unknowns (external chat/reply injection, NPC ownership/control without competing LLM brain, source repo, redistributable license).
2. **Unit & component test suite**:
   - Command: `.venv/bin/pytest -v backend/tests/tools/`
   - Outcome: **21 passed in 1.66s** (0 failed, 0 skipped).
3. **Simulated stdio MCP capability probe**:
   - Command: `PYTHONPATH=backend .venv/bin/python -m aria.tools.probe --simulated`
   - Outcome: Exit `0`; `simulated_mcp_connected: true`, `live_game_verified: false`, all 4 checks (`mc_status_ok`, `query_recipes_ok`, `live_override_beats_stale_wiki`, `malicious_guide_neutralized`) passed; zero orphan processes.
4. **Live Node MCP capability probe**:
   - Command: `PYTHONPATH=backend .venv/bin/python -m aria.tools.probe --live-mcp --timeout 25`
   - Outcome: Exit `0`; host Node `v24.22.1` (`>=22.12: True`) / npx `11.19.1`; launched real pinned `npx -y mcinsight-mcp-server@0.1.0-beta.5 --stdio`; MCP handshake succeeded (`protocol_version: "2025-11-25"`, `serverInfo: {"name": "mcinsight", "version": "0.1.0-beta.5"}`); discovered **12/12** verified tools (`verified_tools_missing: []`); `mc_status` cleanly returned `CONNECTION_ERROR` (no live Minecraft mod running on `127.0.0.1:25580-25599`); Node child shut down cleanly with zero orphan processes (`ps aux` verified).

## 3. Verified vs Observed vs Simulated Limits

- **Documented + Observed**: `mcinsight-mcp-server@0.1.0-beta.5` (MIT, Node `>=22.12`) stdio startup, JSON-RPC 2.0 `initialize` + `tools/list` matching all 12 verified tool names, graceful `CONNECTION_ERROR` when Minecraft is closed, clean child teardown.
- **Simulated**: Full `tools/call` round-trip (`mc_status`, `mc_player_state`, `mc_observe_world`, `mc_search_registry`, `mc_inspect`, `mc_query_recipes`, `mc_guides`, `mc_query_world_data`), offline-mod -> MC snapshot fallback, carried vs observed chest separation, live datapack/KubeJS recipe override beating stale wiki/vanilla recipes, timeout/malformed JSON cleanup, malicious book/HTML neutralization, and disabled-by-default external lookup domain/SSRF/private-data-leak guards.
- **Not Live-Verified (Host Limit)**: Actual running Minecraft `1.21.1` NeoForge client with McInsight mod loaded (`live_game_verified: false`; headless Linux host has no GUI). Live modpack queries (JEI/EMI/REI, Patchouli/FTB Quests, KubeJS) must be verified on Windows 11 with Minecraft running.
- **Unknown / Not Adopted**: Astra Companion external chat/reply injection API, NPC ownership API, and redistributable license remain unverified; native original NeoForge companion entity is recommended.

## 4. Exact Integration Hooks for Lead (`backend/aria/main.py` & Packaging)

1. **Instantiate & wire `ToolRegistryPort`**:
   ```python
   from aria.shared.config import AriaConfig
   from aria.tools import AriaToolRegistry

   config = AriaConfig.load()
   tool_registry = AriaToolRegistry(config=config)
   ```
2. **FastAPI lifespan / CLI lifecycle** (guarantees MCP subprocess startup & clean zero-orphan teardown):
   ```python
   await tool_registry.startup()   # Non-fatal if Node/McInsight unavailable; degrades cleanly to snapshot fallback
   ...
   await tool_registry.shutdown()  # Reaps MCP child process cleanly
   ```
3. **Health endpoint (`GET /v1/health`)**:
   - Pass `tool_registry.status()` into `mcp_status` (contains `mcp_enabled`, `mcp_connected`, `mcp_state`, `discovered_mcp_tools`, `fallback_ready`, `external_lookup`, `last_error`).
4. **BE turn loop**:
   - Pass `tool_registry` (satisfies `ToolRegistryPort`) to BE runtime.
   - `tool_registry.list_tools()` exposes 6 read-only core tools (`inspect_inventory`, `inspect_target`, `search_registry`, `query_recipes`, `query_guides`, `query_world_data`) plus `lookup_external_docs` **only** when `config.external_lookup_enabled=True`.
   - Call `await tool_registry.invoke(name, args, snapshot=request.snapshot, timeout_s=config.mcp_timeout_s)` -> returns validated `ToolResult` with `EvidenceRef` list and `untrusted=True`.
5. **Minor packaging note for Lead**:
   - Currently `.venv/bin/python -m aria.tools.probe` needs `PYTHONPATH=backend` because `aria-companion-backend` is not editable-installed in `.venv` (pytest works via `pyproject.toml` `pythonpath = ["backend", "."]`). Lead may optionally run `.venv/bin/pip install --no-deps -e .` (or set `PYTHONPATH=backend` in `scripts/`).
