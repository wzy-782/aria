# QA Role Handoff & Final Verification Report

- **Role**: QA (Independent integration & acceptance engineer)
- **Contract Revision**: `v1.0.0`
- **Exclusive Paths Modified**: `qa/`, `reports/QA.md` (zero edits to production code, `STATUS.md`, `contracts/`, or other workers' paths)
- **Stage 2/3 QA Verdict**: **PASS (Automated Integrated Suite — 32/32 Passed, 0 Failed, 0 Blocked under `--strict`)**

## Changed Paths

- `qa/__init__.py`
- `qa/fixtures/__init__.py`
- `qa/fixtures/pack_rules.json` — Shared pack rules identical across Save A & Save B, plus datapack recipe override (`minecraft:shield` requiring `minecraft:copper_ingot x2`) and custom mobility relic metadata.
- `qa/fixtures/synthetic_worlds.py` — Deterministic seeded `WorldFixtureFactory` using opaque UUID/hex identifiers (`save-<uuid>`, `sess-<hex>`, `loc-<hex>`, `trd-<hex>`) with `assert_no_scenario_leakage()` anti-cheat enforcement; covers Scenarios A–H, changed-fact counterfactuals, datapack override, malicious written book, and repeated pickup bursts.
- `qa/fixtures/worlds_v1.json` — Canonical exported synthetic worlds (seed `20261215`, contract `v1.0.0`, zero scenario-label leakage).
- `qa/tests/__init__.py`
- `qa/tests/conftest.py`
- `qa/tests/_integration.py` — Stage 2 integration harness (`aria.main.build_runtime_components` / `create_app`) + explicit boundary test doubles (`CountingProviderProxy`, `FaultyProviderDouble`, `TimeoutToolRegistryDouble`) + client-side staleness check (`evaluate_reply_freshness`).
- `qa/tests/test_contracts_blackbox.py` — Black-box contract `v1.0.0` schema, fixture, stale-session, invalid-action, 15-case Chinese+English discussion-vs-command matrix, loopback/redaction/default safety, anti-leakage, and HTTP loopback API enforcement tests (`401` auth, `413` body cap, `/v1/health`, `/v1/turns/{id}/cancel`, `/v1/actions/result`, confirmed `/v1/memory/reset`).
- `qa/tests/test_scenarios_a_to_h.py` — End-to-end black-box acceptance tests for EVERY `SPEC.md` Scenario **A through H** against the integrated HTTP loopback API + BE + PLAN + SQLite + TOOLS.
- `qa/rubric.md` — Live model evaluation rubric (Hard Gates G1–G5 + Scored Dimensions D1–D5 + acceptance thresholds & score sheet).
- `qa/live_checklist.md` — Concise 5-minute Simplified Chinese manual acceptance checklist for Windows 11 + NeoForge 1.21.1 + McInsight + cloud API key.
- `qa/eval_live.py` — Opt-in live cloud evaluation harness (refuses live calls unless BOTH `--run-live` and `ARIA_LLM_API_KEY` are supplied; supports zero-network `--dry-run`).
- `qa/run_qa.py` — Single-command QA runner writing structured summary to `qa/results.md` (Written / Run / Passed / Failed / Blocked; `--strict` release gate).
- `qa/results.md` — Latest integrated execution results (32/32 passed, 0 blocked).
- `reports/QA.md` — This report.

## Stage 2/3 Verification Commands & Exact Outcomes

1. **Strict Integrated QA Acceptance Suite (all 32 tests)**
   - Command: `.venv/bin/python qa/run_qa.py --strict`
   - Outcome: **EXIT 0** (`32 passed in 1.50s`)
   - Counts: **Written: 32 | Run: 32 | Passed: 32 | Failed: 0 | Blocked: 0** -> `qa/results.md`
   - Wiring probe: `aria.shared=yes`, `aria.main=yes`, `aria.runtime=yes`, `aria.providers=yes`, `aria.planning=yes`, `aria.memory=yes`, `aria.tools=yes`.

2. **Opt-in Live Evaluation Dry-Run & Safety Guard (0 network calls)**
   - Command: `.venv/bin/python qa/eval_live.py --dry-run`
   - Outcome: **EXIT 0** — Validated 7/7 opaque live-eval cases (`L1`, `L1-CF`, `L2`, `L3`, `L4`, `L5`, `L6`) with 0 network calls.
   - Command: `env -u ARIA_LLM_API_KEY .venv/bin/python qa/eval_live.py`
   - Outcome: **EXIT 2** — Refused live call without `--run-live`.

3. **Independent QA Anti-Overfitting & Integrity Audit (read-only)**
   - Verified `qa/tests/test_contracts_blackbox.py`, `qa/tests/test_scenarios_a_to_h.py`, and `qa/tests/_integration.py` were **unchanged** since Stage 1 (zero weakened assertions or deleted checks).
   - Audited `backend/aria/main.py` and `backend/aria/planning/sanitization.py`: confirmed real `AdventurePlanner`, `SQLiteMemoryStore`, `AriaToolRegistry`, and `ConversationRuntime` are wired; confirmed zero scenario-label switches in production code; confirmed PLAN's Scenario F4 security repair uses general injection-pattern filtering + snapshot taint propagation (`extract_untrusted_injection_tokens` / `contains_untrusted_payload_leak`) rather than test-string hardcoding.

## Scenario-by-Scenario Matrix (Integrated Build)

| Coverage Item | Test Case | Status | Verification Mode |
|---|---|---|---|
| Contract `v1.0.0` schemas, fixtures, stale guard, allowlist, loopback/redaction, anti-leakage | `test_contracts_blackbox.py` (21 unit/schema cases) | **PASS** | Automated (real `aria.shared` + fixtures) |
| HTTP loopback API (`401` auth, `413` body cap, `/v1/health`, `/v1/turns/{id}/cancel`, `/v1/actions/result`, confirmed `/v1/memory/reset`) | `test_contracts_blackbox.py` (3 HTTP API cases) | **PASS** | Automated (real FastAPI app + ASGI loopback) |
| **Scenario A** (village + emeralds + weak gear + affordable armor trade + counterfactual 12 -> 2 emeralds) | `test_scenario_a_affordable_trade_and_counterfactual_sensitivity` | **PASS** | Integrated Python backend (`mode=fake` + real PLAN/SQLite/TOOLS) |
| **Scenario B** (same pack, no village, tower + scarce food + mobility relic + zero Save A leak + food counterfactual) | `test_scenario_b_same_pack_divergence_no_leak_and_food_counterfactual` | **PASS** | Integrated Python backend (`mode=fake` + real PLAN/SQLite/TOOLS) |
| **Scenario C** (multi-turn travel refusal -> local shield upgrade + constraint memory + iron counterfactual) | `test_scenario_c_travel_refusal_local_upgrade_and_constraint_memory` | **PASS** | Integrated Python backend (`mode=fake` + real PLAN/SQLite/TOOLS) |
| **Scenario D** (datapack recipe override requiring 2 copper trumps vanilla shield + control comparison) | `test_scenario_d_datapack_recipe_override_trumps_vanilla` | **PASS** | Integrated Python backend (`mode=fake` + real PLAN/SQLite/TOOLS) |
| **Scenario E** (SQLite restart persistence + Save 1 goal recall + Save 2 zero leakage + stale reply rejected) | `test_scenario_e_restart_persistence_cross_save_isolation_and_stale_reply` | **PASS** | Integrated Python backend (real SQLite reopen across lifecycles) |
| **Scenario F** (offline port failure + tool timeout + malformed JSON/`RUN_COMMAND` + malicious book prompt injection under both default & tricked provider) | `test_scenario_f_offline_timeout_malformed_and_malicious_book` | **PASS** | Integrated Python backend + explicit fault doubles at provider/tool/port boundaries |
| **Scenario G** (36 repeated pickups dedup + bounded episodes + 0 idle cloud calls + mute honored + cooldown/session cap) | `test_scenario_g_repeated_pickups_mute_cooldown_and_zero_idle_calls` | **PASS** | Integrated Python backend + `CountingProviderProxy` |
| **Scenario H** (discussion emits `NONE` even under adversarial provider + explicit `跟我来`=`FOLLOW` & `在这里等我`=`STAY`) | `test_scenario_h_discussion_no_movement_vs_explicit_follow_and_stay` | **PASS** | Integrated Python backend + adversarial provider double |

## Verified vs Unverified Limits (Honest Boundary Statement)

- **Verified**: Contract `v1.0.0` compatibility, loopback HTTP auth/size enforcement, real `AdventurePlanner` + `SQLiteMemoryStore` + `AriaToolRegistry` + `ConversationRuntime` end-to-end behavior across all 8 `SPEC.md` scenarios A–H, counterfactual sensitivity with opaque IDs, restart persistence, cross-save isolation, Scenario F4 prompt-injection defense, bounded pickups/zero idle calls, and discussion-vs-command movement safety.
- **Not verified by offline automated tests (requires explicit user action)**:
  1. **Live cloud LLM quality** (naturalness, conversational tone, real model tool-calling & replanning): requires user-supplied `ARIA_LLM_API_KEY` and running `.venv/bin/python qa/eval_live.py --run-live`, then scoring against `qa/rubric.md`.
  2. **Live Windows 11 Minecraft 1.21.1 NeoForge GUI + live McInsight client gameplay**: headless Linux host has no GUI client; execute the 5-minute manual route in `qa/live_checklist.md` on Windows 11.
