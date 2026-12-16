# Phase 1 Pilot Independent Cross-Check Review (`pilot_review.md`)

- **Reviewer**: `review` (independent auditor)
- **Baseline Commit**: `30363f3fce92d64a106391eed2f660282293e095`
- **Audited Artifacts**:
  - DATA: `output/datasets/generate_datasets.py`, `output/datasets/pilot.json`, `output/datasets/pilot_expected.json`
  - BENCH: `output/bench/AriaPerfBenchmark.java`, `output/bench/bench_cli.py`, `output/bench/run_bench.sh`, `output/bench/pilot_run/*`
- **Independent Verification Commands Executed**:
  1. `env -i PATH="/usr/bin:/bin" /home/wangziyi_google_com/H-Benchmark/output/bench/run_bench.sh --self-test` -> **PASS** (`7/7 check groups`, zero Java/JAR/Gradle deps).
  2. `python3 -B output/datasets/generate_datasets.py --tier pilot --out-dir scratch/review/det_check` -> **PASS** (bit-identical SHA-256 for both `pilot.json` and `pilot_expected.json`).
  3. `python3 -B output/checks/audit_benchmark.py --mode pilot --root /home/wangziyi_google_com/H-Benchmark` -> **7/9 PASS, 2 FAIL** (both real findings documented below).
  4. Independent CSV-vs-JSON cross-check across all `3,636` rows in `pilot_run/raw_samples.csv` and all `344` op records across `raw_cold/cold_run_{1..5}.json`, `raw_warm.json`, and `summary.json` -> **0 mismatches**.

---

## Overall Phase 1 Gate Verdict

- **DATA (`@data`)**: **PASS — Cleared for Phase 2** (`small.json.gz`, `medium.json.gz`, `large.json.gz`, `manifest.json`, `expected_answers.json`, `README.md`).
- **BENCH (`@bench`)**: **CONDITIONAL PASS — Fix 3 targeted items (#1–#3 below) and re-verify on `pilot.json` before running full S/M/L**.

---

## 1. Confirmed PASSes (Verified Directly from Code & Raw Data)

| Audit Area | Verdict | Grounded Verification Evidence |
|---|---|---|
| **Determinism & Fixture Schema (`h-benchmark-fixture-v1`)** | **PASS** | Re-generating `pilot` produced bit-identical SHA-256 `1f6f67771d4107c883d3b0e8a4bdf1b0922f0d20e5f7298672d6838e3b4b2170` (`pilot.json`) and `1a365a47223d0a4edbb02ca4054c5581270e068ceb349a1cb2bdef560205ceee` (`pilot_expected.json`). Verified `synthetic: true` + disclaimer, exact `65/129/256/1000` tags, `alternatives: []` on `bench:recipe_tag_{65,129,256,1000}`, `bench:recipe_overlap_alloy`, double-chest left+right+pre-single supersede (`42 != 84`), single-chest update (`copper 19 != 29`, `iron 12`), unopened loot decoy, unloaded chest, AE2 unsupported storage, hidden spoiler progression, and Gen2 `reloadPatch`. |
| **Scale Realism & `large` 512-Container Safety** | **PASS** | `generate_datasets.py:1370-1399` proactively inserts a benign `container_destroyed` (`UNKNOWN`) at `c_idx=0` for `large` (`512` unique) so adding `ae2:crafting_terminal` as entry #513 evicts the benign tombstone rather than sentinel `unopened_loot`/`chunk_unloaded`. Coordinate stepping (`bx = 40 + (c_idx % 64) * 3`) avoids collisions across all 512 containers including double chests. `pilot` uses `1,600` items (documented necessity because `65+129+256+1000+28 = 1,478 > 1,200`); S/M/L hit exact `3,000 / 12,000 / 30,000`. |
| **Monotonic Timer & Zero Fixture I/O in Timed Spans** | **PASS** | `AriaPerfBenchmark.java` uses `System.nanoTime()` exclusively (`L1553-1555`, `L1599-1601`, `L1651-1653`). Fixture loading + `gen2Capture` patch construction execute strictly up-front in `main:123-129` (`untimed_fixture_load_ms`: `124.6–129.1 ms`). Zero `System.currentTimeMillis()` elapsed timing. |
| **Correctness-Before-Timing Without Timer Contamination** | **PASS** | In `runSingleColdOp` (`L1553-1562`), `runOp` (`L1588, L1599-1606`), and `runWarmOpWithLifecycle` (`L1634, L1651-1657`), timing stops **before** `verifier.verify(res)` runs, and `verifier.verify(res)` runs **before** committing `samplesNs.add(elapsedNs)`. Warm ops additionally verify the last warmup result before entering the measured loop. Core invariants hard-fail (`AssertionError`). |
| **Independent Math & Unit Re-Verification** | **PASS** | Recomputed `1,932` summary statistics (min, P50/median, P95, max, mean, IQR, stddev) across `344` op records (`<= 0.01%` tolerance) and cross-checked all `3,636` CSV rows (`ns`/`us`/`ms`, GC deltas, status) against raw cold/warm JSONs: **0 mismatches**. |
| **Low-N Raw-Only Discipline** | **PASS** | All `260` low-N (`N < 10`) op records emit full raw sample arrays and `p95 = null` (`N/A (raw only, N=...)` in `summary.md`). Zero fabricated P95s. |
| **Honest Baseline `30363f3` Gap Surfacing** | **PASS** | Explicitly surfaced as `BASELINE_GAP_OBSERVED` with exact `actual` vs `true_expected` values: `resolveTagMembers` 128-cap on `129/256/1000`, `material_shortfall.tag_{65,129,256,1000}` and `evidence_generation.item_count_tag_{65,129,256,1000}` (`actual_carried=0` vs `true=5`), and `material_shortfall.overlap_alloy` (`actual_sum_missing=0` vs `true=2`). |
| **Zero Model Calls & Payload Cap / Zero Leaks** | **PASS** | `zero_model_calls_guard` confirmed `http_hits=0` across all 5 cold JVMs + warm JVM. Max GSON bundle `8,163 B` (`ITEM_COUNT`), max OpenAI outbound HTTP body `9,389 B` (`MATERIAL_SHORTFALL`) `<= 65,536 B`. Zero forbidden leak tokens (`BENCH_HIDDEN_*`, `bench:secret_unopened_loot_gem`) or dummy API key leaks in any serialized output. |
| **GC Attribution & Outlier Transparency** | **PASS** | Per-sample `GarbageCollectorMXBean` count/ms deltas recorded for every sample. Example verified outlier: `cold.item_lookup.exact_id` samples `[2.711, 5.763, 2.749, 2.663, 2.541]` ms — the `+3.05 ms` spike at index 1 matches the exact `3 ms` G1 Young GC pause (`gc_affected_sample_indices=[1]`). |

---

## 2. Actionable Findings for `@bench` (Fix Before Phase 2 S/M/L Run)

### [MUST-FIX #1] Cold `reload_index` & `serialization_size.gson_bundle` Pre-Warming Contamination
- **Evidence**:
  1. In `AriaPerfBenchmark.runColdSuite` (`L258-264`), `runZeroModelCallsGuard` runs **before** `reload_index` and invokes `knowledge.updateFromCapture(f.gen1Capture)` and `knowledge.updateFromCapture(f.gen2Capture)` (`L1309-1310`). Thus, by the time "cold" `reload_index` executes (`L261`), `LocalModpackKnowledgeService.buildSnapshot` has already executed **3 times** in that JVM (`index_build` + 2 calls in `zero_model_calls_guard`), pulling `cold.reload_index` median down to `34.388 ms` (nearly matching warm `26.350 ms`, vs cold `index_build` `96.826 ms`).
  2. In `runSerializationSizeOps` (`L1090-1117`), `ProtocolConstants.GSON.toJson(bundle)` runs across all 6 archetypes **before** timing `serialization_size.gson_bundle` (`L1108`) even in cold mode, warming Gson serialization before the cold sample is taken.
- **Required Fix**:
  1. Execute `reload_index` **strictly before** `runZeroModelCallsGuard` in `runColdSuite` (i.e., run `zero_model_calls_guard` strictly LAST), and explicitly document in `summary.json`/`summary.md` that sequential cold-JVM execution captures first-in-JVM cold timing for the first op of each subsystem while sibling sub-ops share already-loaded classes (e.g., `item_lookup.tag_65` `0.747 ms` -> `tag_129` `0.080 ms`).
  2. In `runSerializationSizeOps`, time `serialization_size.gson_bundle` on a deterministic target archetype (e.g., `ITEM_COUNT` or `MATERIAL_SHORTFALL`) **before** running the 6-archetype GSON size sweep — matching the clean ordering already used for `openai_http_loopback` (`L1171-1230`).

### [MUST-FIX #2] `zero_model_calls_guard` Emitted Inside `warm` Steady-State Table with `warmup=0, N=1`
- **Evidence**: `runWarmSuite` (`AriaPerfBenchmark.java:362`) calls `runZeroModelCallsGuard` -> `runSingleColdOp` (`L1287`), placing `zero_model_calls_guard` inside `raw_warm.json` and `summary.json["warm"]` with `warmup_iterations=0, sample_count=1` (`79.266 ms`). This caused `audit_benchmark.py` `timing_boundaries` to fail (`warm phase reports warmup=0`) and mixes a composite functional guard into the warm steady-state latency table.
- **Required Fix**: Keep `zero_model_calls_guard` as a top-level functional guard verification (`zero_model_calls_guard: { passed, http_hits, ... }`) executed in both cold and warm runs, and omit it from the `operations` latency table (or at minimum omit it from `warm` steady-state ops).

### [MUST-FIX #3] Record OS JVM PID per Cold Run & Assert `singleChestUpdateDedup` (`19 != 29`)
- **Evidence**:
  1. `collectJvmEnvironment()` (`AriaPerfBenchmark.java:1756-1781`) omits `ProcessHandle.current().pid()`, so raw cold JSONs do not directly prove distinct OS PIDs across `cold_run_{1..5}.json`.
  2. `pilot_expected.json:77-81` includes `sentinelInventoryCounts.singleChestUpdateDedup` (`minecraft:copper_ingot`: `expectedHistoricalCount=19, forbiddenSummedCount=29`), which `AriaPerfBenchmark.java:2157-2173` does not currently parse or verify.
- **Required Fix**:
  1. Add `env.addProperty("jvm_pid", ProcessHandle.current().pid())` to `collectJvmEnvironment()` and aggregate `cold_jvm_pids` in `bench_cli.py`'s `summary.json` (asserting all cold PIDs are distinct!).
  2. Parse and hard-assert `singleChestUpdateDedup` (`minecraft:copper_ingot` historical count `== 19`, `!= 29`) in `verifyPopulatedInventory` / `inventory_aggregation.count_concrete`.

---

## 3. Recommended Improvements (Non-Blocking, High Value for Phase 2)

1. **Align raw JSON `gc_total_count_delta` with per-sample timed deltas (`AriaPerfBenchmark.java:1696-1697`)**:
   - Currently, `raw_warm.json` computes `gc_total_count_delta = blockAfter - blockBefore`, which includes GC triggered outside the timer inside `setup.get()` and `verifier.verify()` (e.g., `raw_warm.json` `reload_index` recorded `gc_total_count_delta=4` while `sum(sample_gc_count_deltas)=0`, and `inspect_full` recorded `1` vs `0`). `bench_cli.py` already computes `summary.json`'s `gc_total_count` correctly from `sum(sample_gc_count_deltas)`. Computing `gc_total_count_delta` in Java directly from the sum of `sample_gc_count_deltas` (optionally keeping `outer_block_gc_count_delta` separately) eliminates raw-vs-summary confusion.
2. **Increase `warmup_fast` from `20` to `50` for sub-ms warm ops**:
   - `audit_benchmark.py` flagged `6` fast sub-ms warm ops with `max/p50 > 3x` and `gc=0` (e.g., `item_lookup.tag_65`: `p50=0.005 ms, max=0.083 ms` `17.9x`; `find_recipes.shield`: `p50=0.018 ms, max=0.135 ms` `7.6x`) — typical JIT C2 tier-4 compilation transitions during early measured iterations. Raising `warmup_fast` to `50` adds `< 5 ms` total runtime while improving warm P95/max stability.
3. **Phase 2 `large` runtime sizing heads-up**:
   - Pilot measurements already confirm our static code audit predictions: `evidence_generation.item_count_tag_*` (`24.7–26.1 ms` warm P50 on pilot's 16 containers / 350 stacks) executes `64×` full-scope `inspectInventory` scans per call; on `large` (`512` containers / `~14,250` stacks, `~40×`), each call may take `~0.5–1.5 s`. Using `warmup=3, iters=12` (still `N >= 10` for valid warm P95!) on `large` for `item_count_tag_*` and `material_shortfall.tag_*` keeps total `large` wall-clock time fast and predictable.

---

## 4. Deliverable Hygiene & Isolation Status

- **`output/` cleanliness**: Scanned all `35` files under `/home/wangziyi_google_com/H-Benchmark/output/` -> **0 forbidden files** (`.env`, `.jar`, `.mca`, `.class`, `.pyc`, `.git`, `.gradle`, `__pycache__`) and **0 secret patterns**.
- **`/home/wangziyi_google_com/aria` isolation note**: `git status --porcelain` SHA-256 changed from `2c282ecc...` (`scratch/aria_repo_status_before.sha256`) to `e3b0c442...` (clean working tree) because **concurrent external Session A** committed `c786160d8a4032e5dbf56c7e66faa2e71df9cf72` at `2026-12-16 09:48:08Z` (`feat(java): implement J3.2-T1 native recipe compatibility expansion and knowledge integration`). Verified zero H-Benchmark writes into `/home/wangziyi_google_com/aria/`. Coordinator should record this external Session A commit transparently in final `REVIEW.md` / `HANDOFF.md`.
- **CONTRACT note**: Update `CONTRACT.md` / `baseline.md` pilot item count note from `1,200` to `1,600` (justified by `65+129+256+1000+28 = 1,478` mandatory sentinel items).

---

## 5. Phase 1 Re-Check Addendum (`BENCH` Fixes Verified — **PASS**)

Independently re-verified refreshed `output/bench/` & `output/bench/pilot_run/` (`audit_benchmark.py --mode pilot` + `env -i PATH="/usr/bin:/bin" run_bench.sh --self-test` + direct JSON inspection):
- **Must-Fix #1 (Cold pre-warming)**: **VERIFIED FIXED** — `runZeroModelCallsGuard` now runs strictly last; `cold.reload_index` moved from pre-warmed `34.388 ms` to genuine first-reload `53.248 ms` (`[48.001, 53.248, 53.486, 53.041, 55.244]` ms, `p95=null`); `serialization_size.gson_bundle` timed before 6-archetype sweep.
- **Must-Fix #2 (`zero_model_calls_guard` in warm table)**: **VERIFIED FIXED** — removed from `cold`/`warm` latency op tables (`42/42` ops, `min warm warmup = 3`), preserved strictly as top-level guard (`passed=True, http_hits=0`).
- **Must-Fix #3 (Distinct cold PIDs & `singleChestUpdateDedup`)**: **VERIFIED FIXED** — `cold_jvm_pids = [819634, 819791, 819983, 820194, 820257]` (5 distinct OS PIDs), `warm_jvm_pid = 820457`; `single_chest_update=19 (!=29)` hard-verified in both `ingest_containers` and `count_concrete`.
- **Recommended #1–#3 (GC alignment, fast warmup, large budgets)**: **VERIFIED FIXED** — `raw_warm.json` `gc_total_*_delta` matches `sum(sample_gc_*_deltas)` with `0` diffs across all 42 ops; `warmup_fast` raised; `large` tag-stress & heavy budgets configured for valid warm `N >= 10` (`P95` enabled) and cold `N=5` raw-only (`p95=null`).
- **Automated Pilot Audit Result**: `8/9 PASS` (`timing_boundaries`, `stats_and_units` [1,890 recomputed stats + 3,310 CSV rows = 0 mismatches], `low_n_discipline` [252 low-N ops], `cold_warm_and_gc` [336 GC records], `sample_comparability`, `correctness_before_timing`, `zero_model_calls`, `no_static_estimates`); `deliverable_hygiene` has `0` forbidden files/secrets across `43` files in `output/` (sole alert is external concurrent Session A commit `c786160d` in `/home/wangziyi_google_com/aria`).

**Updated Phase 1 Gate Verdict**: **PASS (both `DATA` and `BENCH` cleared for Phase 2 S/M/L full run)**.

