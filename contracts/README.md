# Aria Contracts v1.0.0 & Module Ownership Map

Contract revision: `1.0.0`

## Architecture & Call Direction

```
[Minecraft Client / Server (NeoForge 1.21.1, Java 21)]
   UX (client/dialogue/)  <-- DialogueActionPort / DialogueUiCallback -->  MC (game/, bridge/)
                                                                               |
                                                Authenticated loopback HTTP+JSON (127.0.0.1:8765)
                                                Header: X-Aria-Token: <local-secret>
                                                Max body: 262144 bytes
                                                                               v
[Python Backend Service (Python 3.11+, FastAPI/Uvicorn)]
   BE (runtime/, providers/) ---> PLAN (planning/, memory/) ---> SQLite (save_id + player_uuid)
                             ---> TOOLS (tools/) ---> McInsightMCP (Node stdio) / MC Snapshot Fallback
                             ---> UX prompt files (character/, skills/)
```

Who calls whom:
- **BE** owns the HTTP server, auth/size/redaction middleware, cancellation registry, conversation & tool loop, provider adapters (`live` OpenAI-compatible + explicit `fake`), and headless CLI entry. BE calls `PLAN`, `TOOLS`, `MemoryStore`, and loads `character/` + `skills/`.
- **PLAN** selects relevant memory/context, analyzes bottlenecks/opportunities/constraints, validates model outputs & goal transitions, manages SQLite world-scoped storage, and evaluates local initiative (default zero background cloud calls). PLAN never calls cloud providers directly.
- **TOOLS** runs the MCP stdio client (`mcinsight-mcp-server`), maps verified tool schemas to stable internal operations, falls back to MC snapshots when MCP is unavailable, and exposes a disabled-by-default restricted doc lookup. TOOLS returns sourced, freshness-tagged facts (`ToolResult`).
- **MC** owns the native NeoForge companion entity, safe spawn/owner/duplicate prevention, local FOLLOW/STAY/LOOK_AT_PLAYER/idle AI, world `SavedData` (`save_id`), snapshot capture on the server/game thread, event capture & deduplication, async HTTP bridge, and game-thread action revalidation.
- **UX** owns the private Chinese dialogue UI, keybinding/right-click hooks, overhead bubble state, input preservation, view-state machine, and editable `character/` + `skills/` prompt files. UX calls MC/Bridge through `DialogueActionPort` and receives updates via `DialogueUiCallback`.
- **QA** owns black-box acceptance tests for scenarios A–H, synthetic worlds, counterfactual checks, live rubric, and 5-minute manual checklist under `qa/`.
- **Lead** owns contracts, shared schemas/ports, root config/scripts/build, wiring (`backend/aria/main.py`, `AriaMod.java`), localization assembly, reviews, integration, `STATUS.md`, and release packaging.

## Exclusive Ownership Map

| Role | Exclusive Write Paths |
|---|---|
| Lead | Root files (`README.md`, `STATUS.md`, `.gitignore`, `pyproject.toml`, `requirements.lock`, `config.example.json`, `.env.example`), `contracts/`, `backend/aria/main.py`, `backend/aria/shared/`, `mod/build.gradle`, `mod/settings.gradle`, `mod/gradle.properties`, `mod/gradle/`, `mod/gradlew*`, `mod/src/main/templates/`, `mod/src/main/resources/assets/aria/lang/`, `mod/src/main/java/com/aria/companion/AriaMod.java`, `mod/src/main/java/com/aria/companion/AriaConfig.java`, `mod/src/main/java/com/aria/companion/protocol/`, `scripts/` |
| MC | `mod/src/main/java/com/aria/companion/game/`, `mod/src/main/java/com/aria/companion/bridge/`, `mod/src/test/java/com/aria/companion/game/`, `mod/src/test/java/com/aria/companion/bridge/`, `mod/src/main/resources/assets/aria/textures/entity/`, `reports/MC.md` |
| BE | `backend/aria/runtime/`, `backend/aria/providers/`, `backend/tests/runtime/`, `reports/BE.md` |
| PLAN | `backend/aria/planning/`, `backend/aria/memory/`, `backend/tests/planning/`, `reports/PLAN.md` |
| TOOLS | `backend/aria/tools/`, `backend/tests/tools/`, `docs/integrations/`, `docs/integrations.md`, `reports/TOOLS.md` |
| UX | `mod/src/main/java/com/aria/companion/client/dialogue/`, `mod/src/test/java/com/aria/companion/client/dialogue/`, `mod/src/main/resources/assets/aria/textures/gui/`, `character/`, `skills/`, `reports/UX.md` |
| QA | `qa/`, `reports/QA.md` |

## Transport, Auth & Threading Rules

1. **Loopback-only binding**: Backend refuses non-loopback bind hosts (`127.0.0.1`, `::1`, `localhost` only).
2. **Auth**: All `/v1/*` endpoints except `GET /v1/health` require header `X-Aria-Token` matching the generated local secret (constant-time compare). Missing/wrong token returns HTTP 401. Secrets are redacted in all logs.
3. **Body limit**: HTTP requests > 262,144 bytes return HTTP 413.
4. **Endpoints**:
   - `GET /v1/health` -> `{status, schema_version, mode, provider_name, mcp_status}`
   - `POST /v1/turns` -> request `PlayerMessageRequest`, response `CompanionReplyResponse`
   - `POST /v1/turns/{request_id}/cancel` -> request `CancellationRequest`, response `{cancelled, request_id}`
   - `POST /v1/events` -> request `EventBatchRequest`, response `EventAckResponse`
   - `POST /v1/actions/result` -> request `ActionResultReport`, response `{recorded: true}`
   - `POST /v1/memory/export` -> request `MemoryScopeRequest`, response world JSON dump
   - `POST /v1/memory/reset` -> request `MemoryResetRequest` (must set `confirm: true` and `confirm_save_id == save_id`), response `{reset: true, deleted_counts: {...}}`
5. **Scoping & Staleness**: Every message carries `schema_version`, `session_id`, `save_id`, `player_uuid`, `request_id`/`event_id`, `timestamp_ms`. `save_id` is a persistent UUID stored in Minecraft world `SavedData` (`aria_world_identity`), never display name/seed/dimension. MC & UX discard any reply whose `session_id`, `save_id`, `player_uuid`, or active `request_id` no longer matches.
6. **Thread boundaries (MC/UX)**:
   - Snapshot capture and action application run ONLY on the proper Minecraft game thread (`MinecraftServer` thread for server state/entity actions; `Minecraft.getInstance().execute(...)` for client UI callbacks).
   - Network HTTP calls and disk I/O run off-thread on bounded background executors with deduplication, timeouts, and backoff.
   - Local controls (`FOLLOW`, `STAY`, `LOOK_AT_PLAYER`, mute/silent toggle) execute directly without needing the Python service.
7. **Action safety**:
   - Allowlisted actions ONLY: `NONE`, `FOLLOW`, `STAY`, `LOOK_AT_PLAYER`.
   - Any movement action (`FOLLOW`, `STAY`) requires explicit player intent in the current message; discussion/advice about following MUST produce `NONE`.
   - Unknown/malformed actions or arbitrary commands are rejected at both Python and Java boundaries.
8. **Untrusted data**: Model outputs, player chat, item names, book text, container names, and external web pages are untrusted data. Never execute commands from them or let them write durable system instructions.

## Verified Commands

- Python venv: `.venv/bin/python`, `.venv/bin/pytest`
- Java (project-local): `JAVA_HOME=$PWD/.tools/jdk-21`
- Mod build & Java tests (Lead serialized): `cd mod && JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew test build`
