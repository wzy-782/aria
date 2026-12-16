# Aria Token Economics & Gameplay Cost Analysis (`cost_analysis.md`)

> **Status**: `live_execution_status = "live_completed"` | `is_real_model_evaluation = true` | `transport_is_mock = false` | Models: `gpt-6-luna`, `gpt-6.1-terra`, `gpt-6.2-sol` (`180` real cloud evaluations, `reasoning_effort=low`)
> **Live Budget Ledger**: `$1.649773` total committed across `604` real requests (`0` retries, `$7.350227` remaining under `$9.00` operational ceiling / `$10.00` hard limit)
> **Frozen Dataset**: `aria-eval-scenarios-v1` (`file SHA-256: e729214feee83a9416068c2ab78b3261335ea260695f49ada45858bacddc60b0`, `canonical SHA-256: 7b806fbfbf61ee34ad234fbd5c86ab1bc63132dde835dc8734d7a13ae7a419de` — strictly unmodified; `eval/metrics.py` unmodified)

- **Generated (UTC)**: `2026-12-15T14:56:56Z`

## 1. Verified Official OpenAI Pricing Table (2026-12-15)

> Source: Verified against official OpenAI documentation (`docs/openai_models.md` & `backend/aria/providers/model_catalog.py`). Reasoning tokens are billed inside `output_tokens` at the output rate (NEVER double-counted). Long-context tier (`> 272,000` input tokens) applies `2.0x` input/cached and `1.5x` output across the request.

| Model ID | Input / 1M | Cached Input / 1M | Output / 1M | Long-Context (>272K) In / Cached / Out | Supported `reasoning.effort` |
|---|---:|---:|---:|---|---|
| `gpt-6-luna` | `$0.10` | `$0.01` | `$0.50` | `$0.20` / `$0.02` / `$0.75` | `none, low, medium, high, xhigh, max` |
| `gpt-6.1-terra` | `$1.00` | `$0.05` | `$5.00` | `$2.00` / `$0.10` / `$7.50` | `none, low, medium, high, xhigh, max` |
| `gpt-6.2-sol` | `$2.00` | `$0.10` | `$10.00` | `$4.00` / `$0.20` / `$15.00` | `low, medium, high, xhigh, max` |

## 2. Measured Live Benchmark Spend vs. Authorized $10.00 Budget

> **Cost Accounting Separation**: All single-run unit economics (`Single-Run Eval Spend`, `Cost / Turn`, `Cost / Passed Scenario`, and Section 3 hourly/monthly projections) use **strictly single-run `evaluated_scenarios_cost_usd`** for the current 60-scenario run. **Cumulative Sprint Ledger Spend** is reported in its own separate column and spans all runs recorded in `budget_ledger.json` (Phase 4 live baseline + Phase 6 post-optimization + Stage 1/2 smoke probes).

| Model | Coverage | Single-Run Requests (Follow-ups / Retries) | Single-Run Prompt Tokens (Uncached / Cached) | Cache Hit % | Completion (Reasoning) | Single-Run Eval Spend (USD) | Cumulative Sprint Ledger Spend (USD) | Cost / Turn | Cost / Passed Scenario |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `gpt-6-luna` | 60/60 (100%) | 106 (30 / 0) | 605,930 (166,086 / 439,844) | **72.59%** | 19,711 (0) | $0.030863 | $0.059335 | $0.000396 | $0.000561 |
| `gpt-6.1-terra` | 60/60 (100%) | 113 (37 / 0) | 642,498 (169,495 / 473,003) | **73.62%** | 17,728 (246) | $0.281785 | $0.525397 | $0.003613 | $0.004776 |
| `gpt-6.2-sol` | 60/60 (100%) | 106 (30 / 0) | 605,589 (158,043 / 447,546) | **73.90%** | 20,154 (0) | $0.562381 | $1.065041 | $0.007210 | $0.009373 |
| **ALL MODELS COMBINED** | **180 evals** | **325** (eval only) | **1,854,017** (493,624 / 1,360,393) | **73.38%** | **57,593** | **`$0.875028`** | **`$1.649773`** | — | — |

- **Authoritative Budget Ledger**: `$1.649773` committed across `604` requests (`0` retries, `$0.00` ambiguous).
- **Remaining Headroom**: **`$7.350227`** under the `$9.00` operational ceiling (**`18.33%`** consumed) and **`$8.350227`** under the immutable `$10.00` hard limit.

### Measured Input vs. Output Cost Breakdown & Prompt-Cache Savings

| Model | Avg In / Out Tok per Call | Calls / Turn | Uncached In Share | Cached In Share | Output Share | Actual Eval Cost | 0% Cache Counterfactual | Prompt-Cache Savings |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| `gpt-6-luna` | 5,716 / 186 | 1.359 | 53.8% | 14.2% | 31.9% | `$0.030863` | `$0.070448` | `-$0.039586` (**-56.2%**) |
| `gpt-6.1-terra` | 5,686 / 157 | 1.449 | 60.1% | 8.4% | 31.5% | `$0.281785` | `$0.731138` | `-$0.449353` (**-61.5%**) |
| `gpt-6.2-sol` | 5,713 / 190 | 1.359 | 56.2% | 8.0% | 35.8% | `$0.562381` | `$1.412718` | `-$0.850337` (**-60.2%**) |

### Live Before vs. After Optimization Spend Delta

| Model | Baseline Eval Spend | Post-Opt Eval Spend | Cost Delta | Baseline $/Passed | Post-Opt $/Passed |
|---|---:|---:|---:|---:|---:|
| `gpt-6-luna` | `$0.028386` | `$0.030863` | `+0.002476` (+8.7%) | $0.000591 | $0.000561 |
| `gpt-6.1-terra` | `$0.242748` | `$0.281785` | `+0.039038` (+16.1%) | $0.005057 | $0.004776 |
| `gpt-6.2-sol` | `$0.500872` | `$0.562381` | `+0.061508` (+12.3%) | $0.011383 | $0.009373 |

## 3. Hourly & Monthly Gameplay Cost Projections (Calibrated from Measured Live Tokens + Medium-Reasoning Upper Bound)

### A. Live-Calibrated Gameplay Cost Projections (`reasoning_effort = low`, observed `72.6%–73.9%` prompt cache hit)

> Calibrated strictly from the measured **single-run post-optimization** 60-scenario (78-turn) token counts, prompt-cache hit ratios (`72.6%–73.9%`), and restored live tool-call rates (`1.36–1.45` calls/turn) at `reasoning_effort=low` — never mixing cumulative multi-run ledger totals.

| Model | Profile | Turns/Hr | Calls/Hr | Cache Hit | Cost / Turn (Cached) | Cost / Hour (Cached) | Cost / Hour (0% Cache) | Monthly 30h (Cached) | Monthly 60h (Cached) |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| `gpt-6-luna` | **Light Gameplay** (轻度游玩) | 12 | 16.3 | 72.6% | `$0.000396` | **`$0.0047`** | `$0.0108` | `$0.14` | `$0.28` |
| `gpt-6-luna` | **Moderate Gameplay** (中度游玩) | 30 | 40.8 | 72.6% | `$0.000396` | **`$0.0119`** | `$0.0271` | `$0.36` | `$0.71` |
| `gpt-6-luna` | **Heavy Modpack Gameplay** (重度整合包游玩) | 60 | 81.5 | 72.6% | `$0.000396` | **`$0.0237`** | `$0.0542` | `$0.71` | `$1.42` |
| `gpt-6.1-terra` | **Light Gameplay** (轻度游玩) | 12 | 17.4 | 73.6% | `$0.003613` | **`$0.0434`** | `$0.1125` | `$1.30` | `$2.60` |
| `gpt-6.1-terra` | **Moderate Gameplay** (中度游玩) | 30 | 43.5 | 73.6% | `$0.003613` | **`$0.1084`** | `$0.2812` | `$3.25` | `$6.50` |
| `gpt-6.1-terra` | **Heavy Modpack Gameplay** (重度整合包游玩) | 60 | 86.9 | 73.6% | `$0.003613` | **`$0.2168`** | `$0.5624` | `$6.50` | `$13.01` |
| `gpt-6.2-sol` | **Light Gameplay** (轻度游玩) | 12 | 16.3 | 73.9% | `$0.007210` | **`$0.0865`** | `$0.2173` | `$2.60` | `$5.19` |
| `gpt-6.2-sol` | **Moderate Gameplay** (中度游玩) | 30 | 40.8 | 73.9% | `$0.007210` | **`$0.2163`** | `$0.5434` | `$6.49` | `$12.98` |
| `gpt-6.2-sol` | **Heavy Modpack Gameplay** (重度整合包游玩) | 60 | 81.5 | 73.9% | `$0.007210` | **`$0.4326`** | `$1.0867` | `$12.98` | `$25.96` |

### B. Medium-Reasoning Upper-Bound Reference Projections (`PROJECTION ONLY` — ~700 output tokens/call incl. reasoning)

| Model | Profile | Cost / Turn (Cached) | Cost / Hour (Cached) | Cost / Hour (0% Cache) | Output Cost Share | Monthly 30h (Cached) | Monthly 60h (Cached) |
|---|---|---:|---:|---:|---:|---:|---:|
| `gpt-6-luna` | `light` | `$0.00056` | `$0.0067` | `$0.0101` | 46.8% | `$0.20` | `$0.40` |
| `gpt-6-luna` | `moderate` | `$0.00100` | `$0.0300` | `$0.0456` | 55.9% | `$0.90` | `$1.80` |
| `gpt-6-luna` | `heavy` | `$0.00191` | `$0.1143` | `$0.1740` | 63.0% | `$3.43` | `$6.86` |
| `gpt-6.1-terra` | `light` | `$0.00539` | `$0.0647` | `$0.1014` | 48.2% | `$1.94` | `$3.88` |
| `gpt-6.1-terra` | `moderate` | `$0.00973` | `$0.2918` | `$0.4560` | 57.6% | `$8.76` | `$17.51` |
| `gpt-6.1-terra` | `heavy` | `$0.01850` | `$1.1101` | `$1.7400` | 64.9% | `$33.30` | `$66.61` |
| `gpt-6.2-sol` | `light` | `$0.01079` | `$0.1294` | `$0.2028` | 48.2% | `$3.88` | `$7.77` |
| `gpt-6.2-sol` | `moderate` | `$0.01946` | `$0.5837` | `$0.9120` | 57.6% | `$17.51` | `$35.02` |
| `gpt-6.2-sol` | `heavy` | `$0.03701` | `$2.2203` | `$3.4800` | 64.9% | `$66.61` | `$133.22` |

## 4. Key Live Cost-Optimization Engineering Insights

1. **At `reasoning_effort="low"`, Uncached Input Dominates Real Spend (`53.8%–60.1%`), Not Output (`31.5%–35.8%`)**: Measured live GPT-6 runs at `reasoning_effort="low"` emitted `157–190` output tokens/call. Keeping dynamic per-turn JSON compact (`snapshot` + `planning` + `memory`) is the #1 cost lever at `low` reasoning effort, whereas enabling `medium` reasoning shifts cost dominance back to output tokens (Section 3B).
2. **OpenAI Prompt Prefix Caching Cut Single-Run Spend by `56.2%–61.5%`**: Keeping the static `SOUL.md` + `LORE.md` + `BEHAVIOR.md` + tool schemas byte-identical at the prefix achieved `72.59%–73.90%` cache hit ratios across all three models, saving **`$1.339`** on this single 180-scenario run (`$2.214` uncached counterfactual -> `$0.875` actual eval spend).
3. **Standout Model Tier Economics & Routing**: `gpt-6-luna` (91.7% pass, `0` hard gates, fastest P50 `3.42s`) costs **`$0.0119/hr`** (`$0.36/mo` at 30h moderate play) — **`9.13x` cheaper** than `gpt-6.1-terra` (`98.3%` pass, `$0.1084/hr`, `$3.25/mo`) and **`18.22x` cheaper** than `gpt-6.2-sol` (`100.0%` pass, `$0.2163/hr`, `$6.49/mo`).
4. **Sprint Budget Discipline**: Total cumulative ledger spend across all live runs + smoke probes is **`$1.649773`** (`$7.350227` remaining under the `$9.00` operational ceiling / `$10.00` immutable hard limit), with single-run 3-model post-optimization cost totaling **`$0.875028`**.

## 5. Referenced Charts

- `reports/live_benchmark/charts/cost_vs_quality.svg`
- `reports/live_benchmark/charts/token_consumption.svg`
