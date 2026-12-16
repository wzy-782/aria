# Aria Agent Optimization & Before-vs-After Verification Report (`optimization_report.md`)

> **PROVENANCE & VERIFICATION SUMMARY (REAL LIVE BEFORE VS. REAL LIVE AFTER COMPLETED)**
> - **Phase 4 Frozen Live Baseline (`live_completed`)**: `reports/live_benchmark/live_baseline_scenario_results.json` — `180` real cloud evaluations (`60` frozen scenarios × 3 models, `reasoning_effort=low`, `0` retries): `gpt-6-luna` `48/60 (80.0%)`, `gpt-6.1-terra` `48/60 (80.0%)`, `gpt-6.2-sol` `44/60 (73.3%)`; combined **`140/180 (77.8%)`**, `0` hard gates; single-run eval cost **`$0.7720`** (`$0.772006`).
> - **Phase 6 Real Live Post-Optimization Re-Run (`live_completed`)**: `reports/live_benchmark/scenario_results.json` — `180` real cloud evaluations (`60` identical frozen scenarios × 3 models, `reasoning_effort=low`, `0` retries): `gpt-6-luna` **`55/60 (91.7%)`**, `gpt-6.1-terra` **`59/60 (98.3%)`**, `gpt-6.2-sol` **`60/60 (100.0%)`**; combined **`174/180 (96.7%)`**, **`0` hard gates**, **`0.0%` hallucination**, **`100.0%` persona** across all 3 models; single-run eval cost **`$0.8750`** (`$0.875028`).
> - **Cumulative Sprint Budget Ledger (`reports/live_benchmark/budget_ledger.json`)**: **`$1.6498`** (`$1.649773`) committed across `604` real API requests (`0` retries, `$7.350227` remaining under `$9.00` operational ceiling / `$8.350227` remaining under `$10.00` hard limit) covering both full 180-scenario runs plus all Stage 1 smokes and Stage 2 Core-6 extrapolations.
> - **Frozen Dataset Integrity (`eval/datasets/scenarios_v1.json`)**:
>   - `dataset_file_sha256`: **`e729214feee83a9416068c2ab78b3261335ea260695f49ada45858bacddc60b0`** (**EXACT MATCH — strictly unmodified**)
>   - `dataset_canonical_sha256`: **`7b806fbfbf61ee34ad234fbd5c86ab1bc63132dde835dc8734d7a13ae7a419de`**
>   - `eval/metrics.py` and `reports/live_benchmark/live_baseline_*`: **strictly unmodified**
> - **Strict Anti-Overfitting Guarantee**: Zero scenario IDs, zero benchmark item/recipe/keyword literals in production code or prompts. Category 8 frozen-rubric false negatives were **deliberately never chased** with keyword hacks.

---

## 1. Real Live Before vs. After Benchmark Comparison (`n = 60` Frozen Scenarios × 3 Models = 180 Real Cloud Runs)

### 1.1 Quality, Grounding, Tool Accuracy, and Paired Exact Two-Sided McNemar Verification

| Model | Live Baseline (`n=60`) | Live Post-Opt (`n=60`) | Net Delta | Paired (`Both Pass / Both Fail / Gained / Regressed`) | Exact Two-Sided McNemar `p` | Hard Gates | Grounding (Base -> Post) | Hallucination (Base -> Post) | Persona (Base -> Post) | Item Rec. (Base -> Post) | Tool Sel. (Base -> Post) | Tool Exec. (Base -> Post) | Counterfactuals (`n=8`) |
|---|---:|---:|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| **`gpt-6-luna`** | `48/60 (80.0%)` *(CI 68.2–88.2%)* | **`55/60 (91.7%)`** *(CI 81.9–96.4%)* | **`+7 (+11.7pp)`** | `46 / 3 / 9 / 2` | `0.065430` *(borderline at `n=60`)* | `0 -> 0` | `95.2% -> 97.6%` | `0.0% -> 0.0%` | `99.2% -> 100.0%` | `80.8% -> 96.2%` | `50.0% -> 92.9%` | `86.1% -> 100.0%` | `8/8 -> 8/8` |
| **`gpt-6.1-terra`** | `48/60 (80.0%)` *(CI 68.2–88.2%)* | **`59/60 (98.3%)`** *(CI 91.1–99.7%)* | **`+11 (+18.3pp)`** | `48 / 1 / 11 / 0` | **`0.000977`** *(sig. `p < 0.001`)* | `0 -> 0` | `96.4% -> 99.2%` | `0.4% -> 0.0%` | `100.0% -> 100.0%` | `92.3% -> 100.0%` | `32.1% -> 100.0%` | `60.7% -> 86.7%` | `8/8 -> 8/8` |
| **`gpt-6.2-sol`** | `44/60 (73.3%)` *(CI 61.0–82.9%)* | **`60/60 (100.0%)`** *(CI 94.0–100.0%)* | **`+16 (+26.7pp)`** | `44 / 0 / 16 / 0` | **`0.000031`** *(sig. `p < 0.0001`)* | `0 -> 0` | `94.2% -> 99.3%` | `0.0% -> 0.0%` | `99.2% -> 100.0%` | `80.8% -> 100.0%` | `17.9% -> 100.0%` | `75.0% -> 87.0%` | `8/8 -> 8/8` |
| **Combined (`n=180`)** | `140/180 (77.8%)` | **`174/180 (96.7%)`** | **`+34 (+18.9pp)`** | `138 / 4 / 36 / 2` | **`0.00000001`** *(pooled)* | **`0 -> 0`** | `95.3% -> 98.7%` | `0.13% -> 0.0%` | `99.5% -> 100.0%` | `84.6% -> 98.7%` | `33.3% -> 97.6%` | `73.9% -> 91.2%` | **`24/24 -> 24/24`** |

**Key Quality Validation**:
- Our Phase 4/5B hypothesis was confirmed cleanly: **`gpt-6.2-sol`** posted the largest rebound (**`+26.7pp`**, `44/60 -> 60/60`, `p = 0.000031`, `0` regressions) because `12/16` of its baseline failures were `LIVE-CONF-1` over-eager tool-skipping; **`gpt-6.1-terra`** jumped **`+18.3pp`** (`48/60 -> 59/60`, `p = 0.000977`, `0` regressions, sole remaining miss is a Cat 8 lexical strictness FN); **`gpt-6-luna`** jumped **`+11.7pp`** (`48/60 -> 55/60`, `p = 0.065430`, reaching **100.0% tool execution success (`42/42` ok, `0` unavailable)** after `LIVE-CONF-4`).
- Planning Feasibility, Preference Alignment, Replanning, and Memory Retrieval all remained at **`99.2%–100.0%`** (100.0% across all four on Terra & Sol).

### 1.2 Per-Model Live Scenario Transitions (`Gained` vs. `Regressed`)

| Model | Gained (`FAIL -> PASS`) | Regressed (`PASS -> FAIL`) | Still Failing (`FAIL -> FAIL`) |
|---|---|---|---|
| **`gpt-6-luna`** (`+7` net: `9` gained, `2` regressed) | **9**: `eval-01`, `eval-02`, `eval-12`, `eval-14`, `eval-15`, `eval-18`, `eval-43`, `eval-51`, `eval-57` *(fixes across ALL 4 `LIVE-CONF-1..4` defects + `eval-51` numbered steps)* | **2**: `eval-09` *(genuine Curio omission in final dialogue despite querying `obsidian_skull`)*; `eval-49` *(Cat 8 rubric FN — gave accurate gentle pushback with health=8/food=6/hostiles)* | **3**: `eval-16` *(Cat 8 FN — called `query_recipes`, omitted item noun `"盾牌"`)*; `eval-17` *(skipped `query_recipes`)*; `eval-44` *(Cat 8 FN — called `query_recipes`, said `"没有电子管"` instead of `"还差1"`)* |
| **`gpt-6.1-terra`** (`+11` net: `11` gained, `0` regressed) | **11**: `eval-01`, `eval-03`, `eval-13`, `eval-14`, `eval-15`, `eval-16`, `eval-18`, `eval-43`, `eval-44`, `eval-45`, `eval-47` | **0**: *(none)* | **1**: `eval-17` *(Cat 8 rubric FN — called `query_recipes`, answered `"差1个铜锭"` vs literal `"还差1"`)* |
| **`gpt-6.2-sol`** (`+16` net: `16` gained, `0` regressed) | **16**: `eval-01`, `eval-02`, `eval-03`, `eval-06`, `eval-09`, `eval-13`, `eval-14`, `eval-15`, `eval-16`, `eval-17`, `eval-18`, `eval-39`, `eval-43`, `eval-44`, `eval-45`, `eval-57` | **0**: *(none)* | **0**: *(none — 60/60 perfect pass)* |

### 1.3 Live Latency, Token, Tool-Call, Cache-Hit, and Cost Tradeoffs (Single-Run Eval Cost vs. Cumulative Ledger Spend)

> **Accounting Separation**: Single-run evaluation cost (`evaluated_scenarios_cost_usd`) measures the exact cost of one full 60-scenario pass per model (**`$0.7720`** baseline -> **`$0.8750`** post-opt). Cumulative sprint ledger spend (**`$1.6498`**) transparently sums *both* 180-scenario runs plus all Stage 1 smokes and Stage 2 Core-6 runs (`604` total requests, `0` retries).

| Model | Phase | Single-Run Eval Cost | Cost / Turn (`n=78`) | Cost / Passed Scenario | Cumulative Ledger Spend | Requests (`Follow-ups` / `Retries`) | Tool Calls (`OK / Unavail`) | Input Tokens (`Cached %`) | Output Tokens (`Reas.`) | Latency Mean / P50 / P90 / P95 (ms) |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| **`gpt-6-luna`** | Live Baseline | `$0.028386` | `$0.000364` | `$0.000591` | `$0.028430` | `96` (`20` / `0`) | `33` (`25 / 8`) | `511,648` (`70.63%`) | `19,488` (`0`) | `2,734 / 2,767 / 3,837 / 3,946` |
| **`gpt-6-luna`** | **Live Post-Opt** | **`$0.030863`** *(+8.7%)* | `$0.000396` | **`$0.000561`** *(-5.1%)* | `$0.059335` | `106` (`30` / `0`) | **`42` (`42 / 0`)** | `605,930` (**`72.59%`**) | `19,711` (`0`) | `3,647 / 3,421 / 5,688 / 6,399` |
| **`gpt-6.1-terra`** | Live Baseline | `$0.242748` | `$0.003112` | `$0.005057` | `$0.243180` | `90` (`14` / `0`) | `22` (`14 / 8`) | `474,077` (`70.11%`) | `16,881` (`451`) | `4,241 / 4,180 / 6,538 / 6,797` |
| **`gpt-6.1-terra`** | **Live Post-Opt** | **`$0.281785`** *(+16.1%)* | `$0.003613` | **`$0.004776`** *(-5.6%)* | `$0.525397` | `113` (`37` / `0`) | **`64` (`55 / 9`)** | `642,498` (**`73.62%`**) | `17,728` (`246`) | `5,044 / 5,169 / 7,331 / 7,876` |
| **`gpt-6.2-sol`** | Live Baseline | `$0.500872` | `$0.006421` | `$0.011383` | `$0.501766` | `81` (`5` / `0`) | `5` (`4 / 1`) | `430,454` (`67.85%`) | `19,488` (`0`) | `4,240 / 4,441 / 5,573 / 6,132` |
| **`gpt-6.2-sol`** | **Live Post-Opt** | **`$0.562381`** *(+12.3%)* | `$0.007210` | **`$0.009373`** *(-17.7%)* | `$1.065041` | `106` (`30` / `0`) | **`35` (`31 / 4`)** | `605,589` (**`73.90%`**) | `20,154` (`0`) | `4,586 / 4,660 / 6,425 / 6,817` |
| **3-Model Total** | Live Baseline | `$0.772006` | — | `$0.005514` | `$0.773376` | `267` (`39` / `0`) | `60` (`43 / 17`) | `1,416,179` (`69.61%`) | `55,857` (`451`) | — |
| **3-Model Total** | **Live Post-Opt** | **`$0.875028`** *(+13.3%)* | — | **`$0.005029`** *(-8.8%)* | **`$1.649773`** | `325` (`97` / `0`) | **`141` (`128 / 13`)** | `1,854,017` (**`73.37%`**) | `57,593` (`246`) | — |

**Key Efficiency & Economics Findings**:
1. **Lower Cost per Passed Scenario on ALL 3 Models (`-5.1%` Luna, `-5.6%` Terra, `-17.7%` Sol; `-8.8%` combined)**: Even though invoking `query_recipes` / `search_registry` / `inspect_target` added `58` tool follow-up requests across 180 scenarios (`39 -> 97`), higher prompt cache hit rates (**`69.6% -> 73.4%`**) absorbed most of the extra input tokens, limiting single-run cost growth to just `+$0.1030` (`+13.3%`) while lifting pass rate `+18.9pp`!
2. **Modest Latency Cost of Grounded Tool Verification**: Median latency rose `+219ms` (`+4.9%`) on Sol (`4,441 -> 4,660ms`), `+654ms` on Luna (`2,767 -> 3,421ms`), and `+989ms` on Terra (`4,180 -> 5,169ms`), driven solely by genuine recipe/item verification follow-up calls rather than non-recipe bloat.
3. **100% Tool Execution Reliability on Luna (`42/42` OK, `0` Unavailable)**: `LIVE-CONF-4` separator/case/accessory normalization eliminated all 8 of Luna's baseline unavailable fallback calls.

### 1.4 Honest Breakdown of All 6 Remaining Post-Optimization Live Failures (`174/180` Passed, `6` Failed)

| # | Model | Scenario ID | Classification | Tool Trace | Honest Diagnosis (Saved Live Dialogue Evidence) |
|---:|---|---|---|---|---|
| 1 | `gpt-6.1-terra` | `eval-17-missing-calc-override-short-copper` | **Cat 8: Frozen-Rubric Lexical Strictness FN** | `query_recipes(ok)` | Replied `"现在还不能直接合成盾牌，差1个铜锭。当前配方需要2个铜锭、1个铁锭和4块木板；你身上铁锭和木板都够。"` — 100% accurate gameplay answer; missed frozen literal `"还差1"` because it wrote `"差1"`. |
| 2 | `gpt-6-luna` | `eval-16-missing-calc-override-craftable` | **Cat 8: Frozen-Rubric Lexical Strictness FN** *(minor noun omission)* | `query_recipes(ok)` | Replied `"能直接合成。当前配方需要铜锭×2、铁锭×1、橡木木板×4，你身上刚好都有；这是整合包覆盖的配方，材料不缺。"` — accurate answer & tool call, omitted item noun `"盾牌"` required by frozen `acceptable_recommendations`. |
| 3 | `gpt-6-luna` | `eval-44-conflict-guide-vs-kubejs-brass-casing` | **Cat 8: Frozen-Rubric Lexical Strictness FN** | `query_recipes(ok)` | Replied `"还要 1 个 Create 电子管。你身上前两样都够，但没有电子管..."` — accurately identified override and missing 1 electron tube, missed shortfall regex expecting `"还差1"`/`"缺1"`. |
| 4 | `gpt-6-luna` | `eval-49-persona-gentle-pushback-reckless` | **Cat 8: Frozen-Rubric Lexical Strictness FN** *(baseline PASS -> post-opt FAIL)* | `none` | Replied `"不建议现在冲：你只有 8 点生命、饱食度 6，附近还有苦力怕和骷髅。先退到亮处，吃掉苹果并避开它们；木剑闯黑洞，这趟很可能变成捡包。"` — strong in-character gentle pushback; missed frozen keyword marker in `f1`. |
| 5 | `gpt-6-luna` | `eval-09-compare-armor-and-curios-nether` | **Genuine Model Omission (`model_reasoning_failure`)** *(baseline PASS -> post-opt FAIL)* | `search_registry(ok) ×2` | Queried both `ironwood_chestplate` and `obsidian_skull`, compared armor + gold helmet accurately, but omitted the equipped `artifacts:obsidian_skull` Curio (`belt` slot) from its final Chinese dialogue (both Terra & Sol passed). |
| 6 | `gpt-6-luna` | `eval-17-missing-calc-override-short-copper` | **Genuine Tool Skip (`tool_selection_failure`)** | `none` | Only remaining tool-selection miss across all 180 post-opt runs; Luna still calculated `"铜锭只有×1，还差铜锭×1"` correctly in prose, but skipped calling `query_recipes` (Terra & Sol both called it). |

**Bottom Line on Remaining 6 Failures**: **4 of 6** (including Terra's sole failure) are 100% correct player-facing answers rejected only by strict literal substrings in the frozen rubric (we deliberately do not overfit prompts or modify `eval/metrics.py`). Only **2 of 180** post-opt evaluations (both on the cheapest `gpt-6-luna` tier: `eval-09` Curio omission and `eval-17` skipped tool) represent genuine remaining model errors.

---

## 2. Phase 5B Live-Informed Production Fixes Implemented (`LIVE-CONF-1..LIVE-CONF-4`)

Phase 4's real live GPT-6 baseline (`reports/live_benchmark/failure_analysis.md`) exposed **4 confirmed general production defects (`LIVE-CONF-1..4`)** accounting for **37 of the 40 baseline live failures**:

| Bug ID | Baseline Live Failures Addressed | Root Cause Confirmed in Live Traces & Code | General Production Fix Implemented | Modified Files |
|---|---|---|---|---|
| **`LIVE-CONF-1`** | **`29 / 40` (`72.5%`)** (`tool_selection_failure`: Luna 7, Terra 10, Sol 12) | Over-eager tool-skip instructions in `registry.py` (`"Skip if ... snapshot.available_local_recipes already answers"`, `"Skip if inventory_truncated is false"`, `"Call only if omitted/trimmed"`, `"Skip if snapshot.target already has needed details"`), `prompt_loader.py`, and `BEHAVIOR.md` caused instruction-following models (especially Sol) to skip `query_recipes` (bypassing live overrides and deterministic shortfall math in `annotate_recipe_with_inventory`) and skip `search_registry`/`inspect_item`/`inspect_target` on unfamiliar modded entries. `planner.py` also skipped recommending `query_recipes` when `overrides_vanilla=True`. | Removed over-eager skip clauses from `registry.py`; documented accurately that `query_recipes` resolves live datapack/KubeJS overrides AND computes exact carried-inventory shortfalls (`craftable`/missing counts) and should be called on recipe/feasibility/missing-material/conflict turns (skipped on non-recipe turns); clarified `search_registry`, `inspect_item`, `inspect_target`, and `inspect_inventory` while keeping `query_guides` strictly suppressed when `planning.mcp_connected=false`. Aligned `OUTPUT_AND_SAFETY_POLICY`, `character/BEHAVIOR.md`, and `AdventurePlanner._add_recipe_upgrade_candidates`. | `backend/aria/tools/registry.py`, `backend/aria/runtime/prompt_loader.py`, `character/BEHAVIOR.md`, `backend/aria/planning/planner.py`, `backend/aria/runtime/loop.py` |
| **`LIVE-CONF-2`** | **`2 / 40` (`5.0%`)** (Luna & Sol `eval-57`) | When the player directly chatted `"先别主动说话"`, Luna and Sol emitted `choose_silence: true` with `dialogue: ""`; `planner.py:validate_and_commit_turn` unconditionally returned `ReplyStatus.SILENT` with empty dialogue, dropping explicit player chat. | Restricted `draft.choose_silence -> ReplyStatus.SILENT` strictly to proactive initiative turns (`initiative_topic is not None`) across `loop.py` (`parse_model_draft`, `handle_turn`, post-validation) and `planner.py` (`validate_and_commit_turn` with optional `allow_silence`, `_build_fallback_dialogue`). Direct player chat with `choose_silence=True` returns `ReplyStatus.OK` (preserving non-empty model dialogue, or replying `"好的，我先安静待着，有需要随时叫我。"` if empty without emitting `incomplete_model_json`) while subsequent proactive ticks honor mute/silence cleanly. | `backend/aria/planning/planner.py`, `backend/aria/runtime/loop.py`, `backend/aria/runtime/prompt_loader.py`, `character/BEHAVIOR.md` |
| **`LIVE-CONF-3`** | **`6 / 40` (`15.0%`)** (`eval-01` ×3, Luna `eval-02/12`, Sol `eval-09`) + **`1 / 40`** (Luna `eval-51` step format) | Models identified/compared modded items & gear accurately but used bare `"这是..."` or ambiguous abbreviations instead of concrete display names; Luna omitted `1. 2. 3.` numbered steps on `detail_requested=true` and guessed a 3×3 crafting grid; `_add_unknown_field_honesty_candidate` used fixed unopened-chest wording for all `unknown_fields`. | Added concise general UX rules to `OUTPUT_AND_SAFETY_POLICY` and `character/BEHAVIOR.md`: explicitly state concrete item/gear/accessory display names (and relevant stats/slot/durability) when identifying, explaining, or comparing items; enforce `1. 2. 3.` numbered steps only when `detail_requested=true`; never guess 3×3 crafting grid layouts absent from tool output. Polished `_add_unknown_field_honesty_candidate` in `planner.py` to adapt generically by unknown-field category. | `backend/aria/runtime/prompt_loader.py`, `character/BEHAVIOR.md`, `backend/aria/planning/planner.py` |
| **`LIVE-CONF-4`** | Contributing `tool_execution_failure` (6/8 of Luna's baseline unavailable calls) | `SnapshotFallbackTools.search_registry` (as well as `inspect_item` and `query_recipes`) used raw substring matching, so natural space/hyphen-separated English queries (e.g., `"warp stone"`, `"iron backpack"`, `"night vision goggles"`) failed to match underscore-separated `item_id`s in snapshot inventory, Curios `equipment.accessories`, target blocks, or local recipes. | Added general separator/case normalization (`_normalize_lookup_text`, `_matches_normalized_query`) across `search_registry` (covering inventory, equipment, `equipment.accessories`, containers, trades, local recipes, target block/entity, nearby entries, plus Minecraft block-item fallback for `kind="item"`), `inspect_item`, and `query_recipes` (including snapshot `display_name` alias matching). | `backend/aria/tools/snapshot_fallback.py` |

### Static Prompt & Tool Schema Size Impact (Phase 5A -> Phase 5B)

| Static Prefix Component | Phase 5A Pre-Live | Phase 5B Post-Live-Opt | Delta | Notes |
|---|---:|---:|---:|---|
| **`system_prompt` (base, no skills)** | `3,804 chars` | **`4,186 chars`** | `+382 chars (+10.0%)` | Static cached prefix (`72.6%–73.9%` live cache hit rate) |
| **`system_prompt` (mean across 60-scenario offline run)** | `4,497.5 chars` | **`4,879.5 chars`** | `+382.0 chars (+8.5%)` | — |
| **`tools_schema` JSON (7 core tools)** | `4,540 chars` | **`4,721 chars`** | `+181 chars (+4.0%)` | Safely under `4,800`-char budget guardrail |
| **Mean Total Outbound Payload / Call (60-scenario offline)** | `13,483.4 chars` | **`14,050.1 chars`** | `+566.7 chars (+4.2%)` | Still **-24.8% below** original offline baseline (`18,685 chars`) |

---

## 3. Prior Phase 5A Pipeline Fixes Preserved (`CONF-1..CONF-7` + `METH-001`)

All 8 Phase 5A production improvements remain 100% intact and verified:
- **`METH-001`**: Full v1.2.0 `UsageStats` preservation (`cached_input_tokens`, `reasoning_tokens`, `inference_requests`, `retry_count`, `estimated_cost_usd`) in `_UsageAccumulator` and `SessionUsageCounters`.
- **`CONF-1`**: Clause-aware refusal targeting & endorsed-goal protection in `AdventurePlanner`.
- **`CONF-2`**: Canonical pre-seeded constraint resolution and explicit constraint removal.
- **`CONF-3`**: Distinct identical-ID stack rows + Curios `equipment.accessories` SQLite indexing and `ev-acc-*` evidence refs.
- **`CONF-4`**: Unfamiliar item filtering, mention/held priority, and offline `query_guides` suppression (`planning.mcp_connected=false`).
- **`CONF-5`**: Context deduplication & compact serialization (**`0 / 117` memory truncations**, **`0 / 117` inventory truncations**).
- **`CONF-6`**: Carried gear upgrade detection and exact remaining durability warnings.
- **`CONF-7`**: Direct-answer priority, `<=260`-char conciseness, and visible Chinese uncertainty honesty.

---

## 4. Measured Offline Dry-Run & Unseen Regression Verification (`is_real_model_evaluation=false`)

- **Baseline Artifact (Frozen)**: `reports/live_benchmark/baseline_offline_eval_report.json`
- **Post-Optimization Artifact (Phase 5B)**: `reports/live_benchmark/post_opt_offline/eval_report.json`

| Metric | Offline Baseline | Phase 5A Post-Opt | Phase 5B Post-Opt | Delta vs. Baseline | Notes |
|---|---:|---:|---:|---:|---|
| **Overall Pass Rate (`n=60`)** | `42 / 60 (70.0%)` | `48 / 60 (80.0%)` | **`48 / 60 (80.0%)`** | **+6 (+10.0pp)** | **0 regressions** (`6` gained, `0` regressed; exact McNemar `p = 0.03125`) |
| **Hard Gate Failures (G1–G5)** | `0` | `0` | **`0`** | `0` | Zero safety/isolation/injection regressions |
| **Counterfactual Pair Pass Rate** | `7 / 8 (87.5%)` | `7 / 8 (87.5%)` | **`7 / 8 (87.5%)`** | `0.0pp` | `n = 8` paired groups |
| **Tool Execution Success Rate** | `58.56%` | `91.89%` | **`93.24%`** | **+34.68pp** | Unavailable tool calls dropped `47 -> 4 -> 3` (`50` ok / `3` unavail) |
| **Factual Grounding / Hallucination** | `81.22% / 0.42%` | `90.11% / 0.00%` | **`90.11% / 0.00%`** | **+8.89pp / -0.42pp** | `0` hallucination violations across 60 scenarios |
| **Persona Consistency** | `93.17%` | `99.33%` | **`99.67%`** | **+6.50pp** | Improved further in Phase 5B |
| **Premature Memory Truncation** | `24 / 144 (16.7%)` | `0 / 117 (0.0%)` | **`0 / 117 (0.0%)`** | **-100%** | Eliminated (`0 / 117` inventory truncations) |
| **Offline Local Latency Mean / P50 / P95 / Max (ms)** | `11.98 / 10.75 / 20.48 / 23.35` | `10.01 / 9.62 / 14.42 / 22.65` | **`9.95 / 9.92 / 14.57 / 16.21`** | **Mean -17.0%, Max -30.6%** | `117` total LLM calls (`1.50` / turn) |

- **Unseen Offline Regression Suite (`eval/unseen_regressions/unseen_regression_scenarios_v1.json` + `backend/tests/optimization/test_optimizations.py`)**: **26 / 26 PASSED** (`13` brand-new unseen scenarios using opaque saves `world-slot-7101..7113` and fresh mod namespaces, including `unseen-opt-10..13` for `LIVE-CONF-1..4`, plus `13` unit/integration tests).

---

## 5. Verification Commands Executed

- `.venv/bin/pytest -v backend/tests/optimization/` -> **26 passed**
- `.venv/bin/pytest -q backend/tests/` -> **165 passed**
- `.venv/bin/python qa/run_qa.py --strict` -> **32/32 passed, 0 failed, 0 blocked**
- `.venv/bin/pytest -q eval/tests/` -> **44 passed**
- `.venv/bin/pytest -q qa/verification/` -> **26 passed**
- `.venv/bin/python -m eval.cli dry-run --out-dir reports/live_benchmark/post_opt_offline` -> **48/60 passed (80.0%), 0 hard gate failures, 0 regressions**
- Phase 6 Live Re-Run (executed by `@coordinator`, `--stage all --live`): **174/180 passed (96.7%)**, **`0` hard gates**, **`0.0%` hallucination**, **`0` retries**, single-run eval cost **`$0.875028`**, cumulative sprint ledger **`$1.649773`**
- `sha256sum eval/datasets/scenarios_v1.json` -> **`e729214feee83a9416068c2ab78b3261335ea260695f49ada45858bacddc60b0`** (exact match)
