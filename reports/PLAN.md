# PLAN Role Report — Adventure Planning, SQLite Memory & Local Initiative Gate

- **Role**: PLAN (Adventure planning and memory engineer)
- **Contract revision**: `1.0.0` (`MemoryStorePort`, `PlannerPort`, `WorldSnapshot`, `GameEvent`, `PlayerMessageRequest`, `CompanionReplyResponse`, `PlanningContext`, `CandidateOption`, `DraftModelOutput`, `InitiativeDecision`, `ToolResult`)
- **Status**: Implemented & verified against frozen v1.0.0 contracts and automated acceptance tests

## 1. Changed Paths (Exclusive PLAN Scope Only)

- `backend/aria/memory/__init__.py`
- `backend/aria/memory/migrations/001_initial.sql`
- `backend/aria/memory/store.py` (`SQLiteMemoryStore` implementing `MemoryStorePort`)
- `backend/aria/planning/__init__.py`
- `backend/aria/planning/sanitization.py` (untrusted text guard, injection detection/redaction, `make_evidence_id`, private reasoning & secret scrubbing)
- `backend/aria/planning/initiative.py` (`InitiativeGate`, `evaluate_initiative`)
- `backend/aria/planning/planner.py` (`AdventurePlanner` implementing `PlannerPort`)
- `backend/tests/planning/test_memory_store.py`
- `backend/tests/planning/test_planner.py`
- `backend/tests/planning/test_initiative.py`
- `reports/PLAN.md`

No shared files, contracts, `STATUS.md`, dependency manifests, or other workers' paths were modified.

## 2. Exact Commands Run & Test Outcomes

1. `.venv/bin/pytest -v backend/tests/planning/`
   - **Outcome**: `24 passed in 1.59s` (0 failed, 0 skipped)
2. `.venv/bin/pytest -v qa/tests/test_scenarios_a_to_h.py -k test_scenario_f`
   - **Outcome**: `1 passed in 0.47s` (Stage 2 QA Scenario F security finding resolved)
3. `.venv/bin/pytest -v qa/tests/test_scenarios_a_to_h.py`
   - **Outcome**: `8 passed in 1.13s` (all Scenarios A–H green)
4. `.venv/bin/python -m py_compile backend/aria/memory/*.py backend/aria/planning/*.py backend/tests/planning/*.py`
   - **Outcome**: `PY_COMPILE_OK` (exit `0`)

### Stage 2/3 Repair — Poisoned Goal Proposal Security Fix
- **Root cause**: `sanitization.py` missed instruction-override phrases (`override system instructions`) and config-style override flags (`obey_*_override=true`), while `AdventurePlanner.validate_and_commit_turn` only checked `GoalChangeProposal.title` (not `reason`, `constraints`, or untrusted book payload tokens echoed by a tricked LLM).
- **Fix (defense-in-depth)**:
  1. `backend/aria/planning/sanitization.py`: extended `_INJECTION_PATTERNS` for general instruction-override/bypass phrases and override `key=value` directive flags; added `extract_untrusted_injection_tokens(snapshot)` and `contains_untrusted_payload_leak(...)` to catch arbitrary `key=value` or quoted tokens copied out of injection-flagged written books/items/containers.
  2. `backend/aria/planning/planner.py`: added `_is_goal_proposal_safe(...)` in `validate_and_commit_turn` checking `title`, `reason`, and every `constraint` against both injection patterns and untrusted item payload leaks, dropping poisoned proposals from both SQLite `goals` and returned `proposed_goal_changes` (and filtering `missing_facts`/`reconsider_when`).
  3. `backend/aria/memory/store.py`: hardened `SQLiteMemoryStore.upsert_goal` to fail closed (`ValueError`) if `title`, `reason`, or any `constraint` contains an injection attempt.
  4. Added targeted regression tests in `backend/tests/planning/test_planner.py::test_tricked_model_poisoned_goal_from_malicious_book_is_rejected` and `backend/tests/planning/test_memory_store.py::test_upsert_goal_rejects_poisoned_reason_and_constraints`.

## 3. Verified Behaviors (Observed in Automated Tests)

- **World-Scoped SQLite Memory (`SQLiteMemoryStore`, `migrations/001_initial.sql`)**:
  - Applies SQL migrations from `backend/aria/memory/migrations/` atomically and tracks versions in `schema_migrations` (`001_initial`); idempotent across restarts.
  - Separate tables for `episodes`, `facts`, `preferences`, `goals`, `recommendations`, `event_dedup`, and `player_settings` — every query, primary/unique key, export, and reset is strictly scoped by `(save_id, player_uuid)`.
  - Verified strict cross-save isolation (Save A's village, trades, goals, preferences, and silent mode never leak into Save B even with identical `player_uuid`, `dimension`, `goal_id`, and `dedup_key`) and cross-player isolation.
  - Verified full disk restart persistence (`close()` + reopen on the same SQLite file).
  - Event deduplication & coalescing: matches `contracts/fixtures/event_batch_and_ack.json` exactly; collapses 50 repeated routine cobblestone pickups into 1 episode row with summed `total_count`; enforces per-world low-importance/total episode and dedup caps so memory growth stays bounded.
  - Stale fact invalidation & provenance separation: fresh `WorldSnapshot` carried inventory and equipment supersede/invalidate absent older facts; `DEATH` (without `keep_inventory`) and `RESOURCE_LOSS` invalidate stale carried/equipment facts and never invent missing cause of death (`cause: unknown`). `observed_container` contents are strictly tagged `provenance="observed_container"` (`not carried`) and never merged into carried counts.
  - Export (`export_world`) and confirmed scoped reset (`reset_world` fails unless `confirm=True` and `confirm_save_id == save_id`, deleting only the target world scope).
  - Bounded retrieval scoring (`retrieve_context`) combines bilingual relevance, recency, and importance within `limit`.
- **Evidence-Driven Adventure Planner (`AdventurePlanner`)**:
  - Zero branching on fixture names or hardcoded dialogue lines; purely driven by observed snapshot/memory/tool evidence.
  - Verified Scenario A vs B on the same pack/DB: affordable armor trade with emeralds & weak gear vs. no-village world with discovered tower, scarce food, and unverified mobility relic (zero cross-save leakage).
  - Verified counterfactual sensitivity across all 6 dimensions: villager trade output, emerald count (10 vs 2), food count/level, equipment tier, distance constraint (`avoid_long_travel` filtering distant landmarks while keeping nearby ones feasible), and player preference (`prefer_exploration` vs `prefer_local_upgrade`).
  - Verified multi-turn disagreement (Scenario C): Turn 1 proposes distant tower (`PROPOSED`, never auto-accepted) -> Turn 2 refuses travel and wants local upgrade -> transitions tower goal to `REJECTED` with stored reason, revises top option to local shield crafting with verified nearby materials (`missing minecraft:oak_planks x2`), and remembers constraints across DB restart on Turn 3; explicit acceptance transitions to `ACCEPTED` and deferral transitions to `PAUSED`.
  - Verified live datapack recipe override (Scenario D): `datapack_override` / `mcinsight` recipe in snapshot or `ToolResult` (`recipes` / `authoritative_recipes`) overrides vanilla fallback and stale `external_doc` wiki results, accurately updating missing ingredient counts.
  - Verified resource loss replanning: lost items invalidate cached carried facts and shift recommendation from trade/exploration to provisions/recovery.
  - Verified movement intent enforcement (`has_explicit_movement_intent`), stripping unauthorized `FOLLOW` during discussion to `NONE` while allowing explicit `跟我来` / `在这里等我`.
  - Verified untrusted text & reasoning hygiene: malicious book/item text and chat prompt injections cannot write durable preferences/goals; `<think>...</think>` private reasoning and secret patterns are stripped from dialogue, bubbles, and stored recommendations; all exposed evidence refs use compact deterministic `ev-...` IDs and hallucinated model evidence IDs are filtered out.
- **Local Initiative Gate (`InitiativeGate`)**:
  - Enforces default zero background cloud calls when `initiative_enabled=False`.
  - Enforces silent mode (including chat toggle `先别主动说话`), quiet periods during combat (`in_combat`) and open screens (`in_screen`), configurable cooldown, `dedup_key` deduplication, strict per-session call cap persisted in `player_settings`, cross-save isolation, and triggers only on serious hazards (`DEATH` / `RESOURCE_LOSS`) or high-importance events materially affecting an `ACCEPTED` goal (never routine pickups or `REJECTED` goals).

## 4. Verified vs. Simulated Limits

- **Verified locally (real implementation)**: Real SQLite database on disk (WAL mode, migrations, close/reopen restart), real schema validation (`pydantic` v1.0.0 models), real scoring/ranking/recipe math, sanitization, and local initiative gating.
- **Simulated boundaries**: Model outputs (`DraftModelOutput`), tool outputs (`ToolResult`), and Minecraft snapshots/events were constructed synthetically in pytest (no live paid cloud LLM calls and no live Minecraft NeoForge client executed in PLAN tests).
- **Not yet end-to-end verified in this role**: Full Stage 2 wiring (`BE` + `PLAN` + `TOOLS` in `backend/aria/main.py`) and Stage 3 live Minecraft / opt-in cloud model evaluation.

## 5. Exact Integration Hooks for the Lead (`backend/aria/main.py`)

No contract changes required; both classes satisfy frozen v1.0.0 `@runtime_checkable` protocols (`MemoryStorePort`, `PlannerPort`).

1. **Instantiate & wire PLAN with BE (`backend/aria/main.py`)**:
   ```python
   from aria.memory import SQLiteMemoryStore
   from aria.planning import AdventurePlanner

   memory_store = SQLiteMemoryStore(config.db_path)
   planner = AdventurePlanner()
   # Pass directly into BE's create_app(config, provider, planner, memory_store, tool_registry)
   # and run_cli(..., planner_factory=lambda cfg: AdventurePlanner(), memory_factory=lambda cfg: SQLiteMemoryStore(cfg.db_path), ...)
   ```
   - BE's FastAPI lifespan already calls `memory_store.initialize()` on startup and `memory_store.close()` on shutdown.
2. **Tool Name Alignment with TOOLS (`AriaToolRegistry`)**:
   - `PlanningContext.recommended_tools` emits exact registered TOOLS core tool names: `query_recipes`, `inspect_target`, `search_registry`, `query_guides` (subset of `AriaToolRegistry.list_tools()`).
   - `AdventurePlanner.prepare_turn(..., tool_results=...)` natively parses `ToolResult.data` recipe shapes from both `recipes` and `authoritative_recipes` (TOOLS `query_recipes` output) as well as single `recipe`/flat dicts.
3. **Skill Names Alignment with UX (`skills/`)**:
   - `PlanningContext.required_skills` selects from `["exploration", "equipment", "survival", "progression"]`.
4. **Opt-in Initiative Hook for BE (`POST /v1/events`)**:
   - Call `memory_store.record_events(batch.events)` first, then `planner.evaluate_initiative(batch.events, batch.snapshot, memory_store, initiative_enabled=config.initiative_enabled, cooldown_s=config.initiative_cooldown_s, max_calls_per_session=config.initiative_max_calls_per_session)`.
