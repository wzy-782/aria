# Aria QA Execution Results

- **Timestamp (UTC)**: 2026-12-15 14:27:12Z
- **Contract Revision**: `v1.0.0`
- **Command**: `.venv/bin/pytest -v qa/tests`
- **Pytest Exit Code**: `0`

## Summary Counts

| Metric | Count | Notes |
|---|---:|---|
| **Written** | 32 | Total test cases collected under `qa/tests/` |
| **Run** | 32 | Executed assertions (`Passed + Failed`) |
| **Passed** | 32 | Verified passing assertions |
| **Failed** | 0 | Failures or runtime errors |
| **Blocked** | 0 | Blocked on unwired Stage 2 modules or unavailable boundary (never counted as Passed) |
| **Skipped (Other)** | 0 | Non-blocked skips |

## Backend Integration Wiring Probe

| Module | Available |
|---|---|
| `aria.shared` | yes |
| `aria.main` | yes |
| `aria.runtime` | yes |
| `aria.providers` | yes |
| `aria.planning` | yes |
| `aria.memory` | yes |
| `aria.tools` | yes |

## Results by Test Module

| Module | Written | Run | Passed | Failed | Blocked |
|---|---:|---:|---:|---:|---:|
| `qa.tests.test_contracts_blackbox` | 24 | 24 | 24 | 0 | 0 |
| `qa.tests.test_scenarios_a_to_h` | 8 | 8 | 8 | 0 | 0 |

## Verification Boundary Reminder

- Automated tests in `qa/tests/` verify contract schemas, security invariants, synthetic worlds, and (once wired) the real integrated Python backend using deterministic fake/injected boundaries.
- Live cloud LLM quality requires opt-in execution of `qa/eval_live.py --run-live` with `ARIA_LLM_API_KEY` and scoring via `qa/rubric.md`.
- Live Minecraft 1.21.1 NeoForge GUI gameplay requires manual verification on Windows 11 via `qa/live_checklist.md`.
