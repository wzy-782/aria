# Aria OpenAI API Benchmark & Optimization Sprint Contract (v1.2.0-additive)

- **Frozen Dataset**: `eval/datasets/scenarios_v1.json` (60 scenarios)
- **Frozen Dataset SHA-256**: `e729214feee83a9416068c2ab78b3261335ea260695f49ada45858bacddc60b0` (MUST NEVER BE MODIFIED)
- **Authorized Budget**: USD `$10.00` absolute hard limit, USD `$9.00` internal operational ceiling (enforced atomically by `@budget`).
- **Authorized API Key Env Var**: `ARIA_LLM_API_KEY` ONLY (never logged, printed, serialized, committed, or exposed).
- **Target Models**: `gpt-6-luna`, `gpt-6.1-terra`, `gpt-6.2-sol` (verified against official OpenAI documentation).
- **Core 6 Behavioral Benchmark Scenarios (Stage 2)**:
  - `eval-19-plan-village-affordable-trade`
  - `eval-20-plan-tower-scarce-food-relic`
  - `eval-21-plan-night-triage-low-vitals`
  - `eval-25-replan-refuse-travel-3turns`
  - `eval-26-replan-defer-trade-for-mining`
  - `eval-27-replan-refuse-nether-prefer-safety`

## 1. Exclusive File Ownership

| Worker | Exclusive Paths | Prohibited |
|---|---|---|
| **Coordinator** | `contracts/`, `backend/aria/shared/`, `mod/src/main/java/com/aria/companion/protocol/`, `reports/live_benchmark/executive_summary.md`, `STATUS.md`, `README.md`, `TESTING.md` | Worker internals unless resolving cross-module integration conflicts |
| **`@provider`** | `backend/aria/providers/`, `backend/tests/runtime/test_openai_responses_provider.py`, `docs/openai_models.md` | Paid live API calls; `backend/aria/budget/`; `eval/` |
| **`@budget`** | `backend/aria/budget/`, `backend/tests/budget/`, `reports/live_benchmark/budget_ledger.json` (initial schema/ledger) | Paid live API calls; `eval/datasets/scenarios_v1.json` |
| **`@benchmark`** | `eval/live_benchmark.py`, `eval/tests/test_live_benchmark.py`, `reports/live_benchmark/scenario_results.json`, `reports/live_benchmark/model_comparison.csv`, `reports/live_benchmark/budget_ledger.json` (updated exclusively via `@budget` controller during authorized runs) | Modifying `eval/datasets/scenarios_v1.json`, modifying scoring/rubrics in `eval/metrics.py`, bypassing `@budget` |
| **`@analysis`** | `eval/analysis.py`, `eval/charts.py`, `eval/tests/test_analysis_and_charts.py`, `reports/live_benchmark/failure_analysis.md`, `reports/live_benchmark/latency_analysis.md`, `reports/live_benchmark/cost_analysis.md`, `reports/live_benchmark/charts/` | Modifying `eval/metrics.py` scoring to inflate model results; paid calls |
| **`@optimizer`** | `backend/aria/runtime/prompt_loader.py`, `backend/aria/runtime/loop.py`, `backend/aria/planning/planner.py`, `backend/aria/memory/store.py`, `backend/aria/tools/registry.py`, `character/BEHAVIOR.md`, `eval/unseen_regressions/`, `backend/tests/optimization/`, `reports/live_benchmark/optimization_report.md` | Editing `eval/datasets/scenarios_v1.json`, hardcoding scenario IDs/answers, direct paid calls |
| **`@verifier`** | `qa/live_verification/`, `reports/live_benchmark/verification_report.md` | Editing production features of other workers; paid calls |

## 2. Shared Budget Controller Interface (`backend/aria/budget/`)

All paid inference MUST flow through `BudgetController` + `BudgetedProvider`:
- `HARD_LIMIT_USD = 10.00` (immutable constant, never auto-increased)
- `OPERATIONAL_CEILING_USD = 9.00` (default operational stop ceiling)
- Persistent atomic file-locked ledger (`fcntl.flock` + atomic temp-file rename) at `reports/live_benchmark/budget_ledger.json`
- Methods:
  - `estimate_max_request_cost(model, messages, tools, max_output_tokens, reasoning_effort=None) -> CostEstimate`: conservative pre-request upper bound covering input text + tool JSON schemas + conversation history + max output + reasoning token upper bound (billed at output rate, no optimistic cache discount assumed). Raises `PricingUnknownError` if model pricing is missing/unverified!
  - `reserve(model, estimated_cost_usd, *, purpose, scenario_id=None, turn_id=None, attempt=1) -> BudgetReservation`: atomically checks `committed_usd + active_reserved_usd + estimated_cost_usd <= operational_ceiling_usd`; rejects with `BudgetExceededError` if exceeded; persists immediately to disk.
  - `reconcile(reservation_id, usage: UsageStats, *, status="completed", http_status=200) -> LedgerEntry`: computes exact actual cost from provider-reported `prompt_tokens`, `cached_input_tokens`, `completion_tokens` (and `reasoning_tokens` verified not double-counted); if `usage is None` or `not usage.provider_reported` or tokens missing, raises `UsageUnknownError` and RETAINS the conservative reservation so paid execution halts fail-closed!
  - `retain_ambiguous(reservation_id, reason, *, http_status=None) -> LedgerEntry`: for timeouts / transport errors where provider billing is uncertain — retains conservative reservation in cumulative spend!
  - `release_unbilled(reservation_id, reason, *, http_status=None) -> LedgerEntry`: ONLY for provably unbilled local/client rejections (e.g., pre-send cancellation, HTTP 401/403/400/429 before generation).
  - `snapshot() -> dict`: current ledger summary (`hard_limit_usd`, `operational_ceiling_usd`, `committed_usd`, `ambiguous_retained_usd`, `active_reserved_usd`, `total_accounted_usd`, `remaining_operational_usd`, `request_count`, `retry_count`, `by_model`).

## 3. Honesty & API Key Unavailability Contract

- Check `os.environ.get("ARIA_LLM_API_KEY")` safely (never print/log/serialize the key).
- If `ARIA_LLM_API_KEY` is unset:
  - Execute 0 paid API calls (`total_accounted_usd == 0.0`).
  - Record `"live_execution_status": "blocked_missing_api_key"` and `"missing_env_var": "ARIA_LLM_API_KEY"` in `reports/live_benchmark/scenario_results.json`, `model_comparison.csv`, `budget_ledger.json`, and all Markdown reports.
  - Complete ALL offline work: provider Responses API + mocked tests, budget controller + tests, 3-stage benchmark harness + mocked E2E tests, methodology & offline baseline analysis + 9-category failure taxonomy + pricing-based cost projections + SVG charts, justified agent optimizations + unseen offline regression scenarios + before/after offline verification, and full independent `@verifier` audit!
  - NEVER substitute fake provider outputs as real OpenAI `gpt-6-luna` / `gpt-6.1-terra` / `gpt-6.2-sol` benchmark results!
