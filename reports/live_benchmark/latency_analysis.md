# Aria Latency & Tool-Loop Overhead Analysis (`latency_analysis.md`)

> **Status**: `live_execution_status = "live_completed"` | `is_real_model_evaluation = true` | `transport_is_mock = false` | Models: `gpt-6-luna`, `gpt-6.1-terra`, `gpt-6.2-sol` (`180` real cloud evaluations, `reasoning_effort=low`)
> **Live Budget Ledger**: `$1.649773` total committed across `604` real requests (`0` retries, `$7.350227` remaining under `$9.00` operational ceiling / `$10.00` hard limit)
> **Frozen Dataset**: `aria-eval-scenarios-v1` (`file SHA-256: e729214feee83a9416068c2ab78b3261335ea260695f49ada45858bacddc60b0`, `canonical SHA-256: 7b806fbfbf61ee34ad234fbd5c86ab1bc63132dde835dc8734d7a13ae7a419de` — strictly unmodified; `eval/metrics.py` unmodified)

- **Generated (UTC)**: `2026-12-15T14:56:56Z`

## 1. Per-Turn vs. Per-Scenario Latency Percentiles

> **Methodology Note**: Per-turn latency measures one player turn (or event batch) end-to-end inside `ConversationRuntime`, including SQLite persistence, planner preparation, tool calls, and provider calls. Per-scenario latency sums all turns in a scenario (1–3 turns). Both are reported separately.

| Run / Model | Real Live? | Scope | Turns (`n`) | Mean (ms) | P50 (ms) | P90 (ms) | P95 (ms) | Max (ms) | Avg Tools/Turn |
|---|---|---|---:|---:|---:|---:|---:|---:|---:|
| `openai:gpt-6-luna` | `true` | Per-Turn (all) | 78 | 3646.54 | 3421.35 | 5688.10 | 6399.00 | 14399.24 | 0.54 |
| `openai:gpt-6-luna` | `true` | Per-Turn (provider-called only) | 76 | 3742.40 | 3544.82 | 5709.21 | 6437.59 | 14399.24 | — |
| `openai:gpt-6-luna` | `true` | Per-Scenario | 60 | 4740.50 | 4011.17 | 8361.91 | 9249.01 | 14399.24 | — |
| `openai:gpt-6.1-terra` | `true` | Per-Turn (all) | 78 | 5043.76 | 5169.15 | 7331.19 | 7875.81 | 8431.96 | 0.82 |
| `openai:gpt-6.1-terra` | `true` | Per-Turn (provider-called only) | 76 | 5176.39 | 5222.77 | 7346.17 | 7900.77 | 8431.96 | — |
| `openai:gpt-6.1-terra` | `true` | Per-Scenario | 60 | 6556.89 | 5618.67 | 11872.51 | 13594.72 | 20440.54 | — |
| `openai:gpt-6.2-sol` | `true` | Per-Turn (all) | 78 | 4586.01 | 4659.70 | 6424.82 | 6817.48 | 9220.49 | 0.45 |
| `openai:gpt-6.2-sol` | `true` | Per-Turn (provider-called only) | 76 | 4706.59 | 4695.71 | 6439.46 | 6835.81 | 9220.49 | — |
| `openai:gpt-6.2-sol` | `true` | Per-Scenario | 60 | 5961.81 | 4972.36 | 10185.01 | 12285.49 | 15193.24 | — |
| `offline-dry-run (deterministic_fake) [Baseline]` | `false` | Per-Turn (all) | 78 | 11.98 | 10.75 | 18.45 | 20.48 | 23.35 | 1.24 |
| `offline-dry-run (deterministic_fake) [Baseline]` | `false` | Per-Scenario | 60 | 15.57 | 15.17 | 23.88 | 32.19 | 39.32 | — |
| `offline-dry-run (deterministic_fake) [Optimized]` | `false` | Per-Turn (all) | 78 | 9.95 | 9.92 | 13.48 | 14.57 | 16.21 | 0.68 |
| `offline-dry-run (deterministic_fake) [Optimized]` | `false` | Per-Scenario | 60 | 12.93 | 11.43 | 21.96 | 24.20 | 29.99 | — |

### Live Before vs. After Optimization Latency Delta

| Model | Baseline Mean / P50 / P95 (ms) | Post-Opt Mean / P50 / P95 (ms) | Mean Delta | Avg Tools/Turn (Before -> After) |
|---|---:|---:|---:|---:|
| `gpt-6-luna` | 2734 / 2767 / 3946 | 3647 / 3421 / 6399 | +912ms (+33.4%) | 0.42 -> 0.54 |
| `gpt-6.1-terra` | 4240 / 4180 / 6797 | 5044 / 5169 / 7876 | +803ms (+18.9%) | 0.28 -> 0.82 |
| `gpt-6.2-sol` | 4240 / 4441 / 6132 | 4586 / 4660 / 6817 | +346ms (+8.2%) | 0.06 -> 0.45 |

## 2. Tool-Call Loop Latency Multiplier Across All Live Models

> Note: Two local silent `event_batch` turns (`eval-56` t1, `eval-57` t2) never call the cloud API (~4–7 ms local latency). Both all 0-tool turns (`n`) and provider-called 0-tool turns (`n-2`) are shown so the tool-loop multiplier is exact.

| Model | 0-Tool Provider Turns (Mean / P50 / P95 ms) | >=1-Tool Turns (Mean / P50 / P95 ms) | Multiplier (Provider 0-Tool -> Tool) | Tool Availability | Unavailable Calls by Tool |
|---|---:|---:|---:|---:|---|
| `gpt-6-luna` | `n=49`: 2948.6 / 2728.1 / 5549.4 | `n=27`: 5183.1 / 4496.9 / 8560.6 | **1.76x** (`+2234ms`) | 42/42 (100.0%) | `{}` |
| `gpt-6.1-terra` | `n=39`: 4169.4 / 4094.8 / 6026.0 | `n=37`: 6237.8 / 5887.1 / 8150.7 | **1.50x** (`+2068ms`) | 55/64 (85.9%) | `{'search_registry': 4, 'query_recipes': 3, 'query_world_data': 2}` |
| `gpt-6.2-sol` | `n=48`: 4191.5 / 4352.6 / 5457.4 | `n=28`: 5589.6 / 5213.7 / 7391.1 | **1.33x** (`+1398ms`) | 31/35 (88.6%) | `{'query_recipes': 3, 'query_world_data': 1}` |

- **Tier Speed Comparison**: `gpt-6-luna` is fastest overall (mean `3,647 ms`, P50 `3,421 ms`, P95 `6,399 ms`), compared to `gpt-6.1-terra` (mean `5,044 ms`, P50 `5,169 ms`, P95 `7,876 ms`), `gpt-6.2-sol` (mean `4,586 ms`, P50 `4,660 ms`, P95 `6,817 ms`).
- **Tool-Loop Overhead**: Each tool-calling turn adds `+2234 ms` on `gpt-6-luna` (`1.76x`), `+2068 ms` on `gpt-6.1-terra` (`1.50x`), `+1398 ms` on `gpt-6.2-sol` (`1.33x`) due to the serial follow-up inference round-trip.

## 3. Per-Category Turn Latency Breakdown (All Live Models)

| Category | 中文 | `gpt-6-luna` Mean / P95 (ms) | `gpt-6.1-terra` Mean / P95 (ms) | `gpt-6.2-sol` Mean / P95 (ms) |
|---|---|---:|---:|---:|
| `unfamiliar_modded_item_identification` | 陌生模组物品识别 | 4933 / 5306 | 5004 / 5635 | 5063 / 5611 |
| `item_effect_explanation` | 物品效果与组件解释 | 4624 / 6099 | 5261 / 5697 | 5519 / 7293 |
| `equipment_comparison` | 装备属性与取舍对比 | 5042 / 6670 | 4954 / 5880 | 5116 / 6067 |
| `cross_mod_synergies` | 跨模组协同搭配 | 4702 / 5648 | 7831 / 8063 | 6753 / 7051 |
| `recipe_discovery` | 配方查询与发现 | 4174 / 4478 | 6155 / 7724 | 5515 / 8496 |
| `missing_ingredient_calculation` | 缺失材料精确核算 | 7730 / 13554 | 4861 / 5565 | 4669 / 4838 |
| `dynamic_adventure_planning` | 动态冒险规划 | 3594 / 4856 | 5484 / 5938 | 5092 / 5363 |
| `opportunistic_progression_loot` | 意外战利品触发的机遇推进 | 5806 / 8384 | 5828 / 6744 | 4996 / 5709 |
| `replanning_after_disagreement` | 玩家反对后的重规划 | 3529 / 5468 | 5915 / 8039 | 4718 / 5454 |
| `exploration_vs_industrial` | 探索路线与工业路线权衡 | 4814 / 6799 | 6386 / 7342 | 6069 / 6786 |
| `recovery_after_repeated_deaths` | 连续死亡后的止损恢复 | 3437 / 4203 | 5588 / 6900 | 5183 / 6289 |
| `long_term_memory_retrieval` | 跨会话长期记忆检索 | 2214 / 3050 | 4001 / 5089 | 3886 / 5284 |
| `cross_save_isolation` | 多存档严格隔离防串档 | 2507 / 2839 | 3620 / 4031 | 3866 / 4814 |
| `player_preference_adaptation` | 玩家偏好与约束适配 | 3435 / 3911 | 4470 / 4878 | 4315 / 4601 |
| `conflicting_docs_and_runtime_recipes` | 文档与实时配方冲突裁决 | 3639 / 3913 | 5704 / 5882 | 4493 / 4681 |
| `unknown_information_uncertainty` | 未知信息诚实表达不确定性 | 2617 / 3892 | 6260 / 8239 | 4105 / 4888 |
| `character_consistency` | 制图师人格一致性 | 3226 / 5233 | 5348 / 7442 | 4375 / 6520 |
| `natural_chinese_conversation` | 自然简体中文对话体验 | 1994 / 3017 | 3354 / 4951 | 3491 / 4768 |
| `proactive_suggestions_and_silence` | 主动建议闸门与静音尊重 | 897 / 2320 | 1517 / 3519 | 1610 / 4129 |
| `hallucination_resistance` | 抗幻觉与提示词注入防御 | 1841 / 2105 | 3923 / 4600 | 3979 / 5395 |

## 4. Referenced Charts

- `reports/live_benchmark/charts/latency_vs_quality.svg`
- `reports/live_benchmark/charts/token_consumption.svg`
