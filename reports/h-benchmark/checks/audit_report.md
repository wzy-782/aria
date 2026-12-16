# Independent Benchmark Audit Report (`mode=full`)

- **Timestamp (UTC)**: `2026-12-16T10:19:08.742834+00:00`
- **Audited Root**: `/home/wangziyi_google_com/H-Benchmark`
- **Overall Verdict**: **WARN** (PASS=8, WARN=1, FAIL=0)

## Summary Table

| Check | Status | Summary |
|---|---|---|
| `timing_boundaries` | **PASS** | 0 failures, 0 warnings across harness & 41 result JSON(s) |
| `stats_and_units` | **PASS** | 0 mismatches; 7908 stat checks across 1344 ops |
| `low_n_discipline` | **PASS** | 0 fake-P95 violations across 1008 low-N ops |
| `cold_warm_and_gc` | **PASS** | phases=['cold', 'warm'], gc_records=1344, outliers_analyzed=60 |
| `sample_comparability` | **PASS** | 0 failures, 0 warnings; 4 fixture(s) pinned |
| `correctness_before_timing` | **PASS** | 0 failures, 0 warnings; 1344 ops verified, gaps=['overlap', 'tag_1000', 'tag_129', 'tag_256', 'tag_65'] |
| `zero_model_calls` | **PASS** | static=True, bench_runtime_0call=True, game_runtime_0call=True |
| `no_static_estimates` | **PASS** | 0 issues across 11 report(s) |
| `deliverable_hygiene` | **WARN** | 0 fails, 1 warnings across 132 files; aria_untouched=external_session_change_zero_hbench_files |

## Detailed Findings

### `timing_boundaries` — **PASS**
- Verified System.nanoTime() usage in AriaPerfBenchmark.java (8 occurrences)
- Ignored diagnostic untimed fixture-load timer (loadStartNs -> fixtureLoadDurationNs)
- Verified 3 timed benchmark System.nanoTime() spans contain zero fixture file/gzip I/O calls
- Verified warmup separation logic present in AriaPerfBenchmark.java
- Verified --self-test entrypoint in run_bench.sh
- Verified fresh-JVM cold-run orchestration in runner scripts
- Verified distinct fresh-JVM PIDs across 8 cold sample group(s)

### `stats_and_units` — **PASS**
- Independently recomputed 7908 summary statistic values across 1344 operations (tolerance <= 0.01%), 419 byte-size checks, 20510 CSV rows

### `low_n_discipline` — **PASS**
- Inspected 1008 low-N (<10) operation series across 41 JSON file(s)

### `cold_warm_and_gc` — **PASS**
- Phases observed: ['cold', 'warm']; JVM flag records: 35; GC delta records: 1344
- Outlier in raw_warm.json:warm:item_lookup.display_name (max/p50=8.48x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:item_lookup.tag_65 (max/p50=19.68x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:item_lookup.tag_129 (max/p50=5.32x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:find_recipes.shield (max/p50=4.98x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:material_shortfall.carried_unknown (max/p50=3.66x, gc_count_delta=1, gc_time_ms_delta=1)
- Outlier in raw_warm.json:warm:inventory_aggregation.inspect_filtered (max/p50=7.58x, gc_count_delta=1, gc_time_ms_delta=1)
- Outlier in raw_warm.json:warm:evidence_generation.chest_contents_historical_double (max/p50=3.69x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:serialization_size.gson_bundle (max/p50=5.78x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:cold:item_uses.iron_ingot (max/p50=4.42x, gc_count_delta=1, gc_time_ms_delta=3)
- Outlier in summary.json:warm:item_lookup.display_name (max/p50=8.48x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:item_lookup.tag_65 (max/p50=19.68x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:item_lookup.tag_129 (max/p50=5.32x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:find_recipes.shield (max/p50=4.98x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:material_shortfall.carried_unknown (max/p50=3.66x, gc_count_delta=1, gc_time_ms_delta=1)
- Outlier in summary.json:warm:inventory_aggregation.inspect_filtered (max/p50=7.58x, gc_count_delta=1, gc_time_ms_delta=1)
- Outlier in summary.json:warm:evidence_generation.chest_contents_historical_double (max/p50=3.69x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:serialization_size.gson_bundle (max/p50=5.78x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:item_lookup.display_name (max/p50=9.42x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:item_lookup.tag_65 (max/p50=8.81x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:item_lookup.tag_129 (max/p50=29.32x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:evidence_generation.chest_contents_unopened_loot (max/p50=6.04x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:serialization_size.gson_bundle (max/p50=3.34x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:cold:find_recipes.shield (max/p50=3.20x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:cold:find_recipes.out_tag_1000 (max/p50=3.53x, gc_count_delta=1, gc_time_ms_delta=14)
- Outlier in summary.json:warm:item_lookup.display_name (max/p50=9.42x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:item_lookup.tag_65 (max/p50=8.81x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:item_lookup.tag_129 (max/p50=29.32x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:evidence_generation.chest_contents_unopened_loot (max/p50=6.04x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:serialization_size.gson_bundle (max/p50=3.34x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:item_lookup.exact_id (max/p50=3.75x, gc_count_delta=1, gc_time_ms_delta=7)
- Outlier in raw_warm.json:warm:item_lookup.display_name (max/p50=10.55x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:item_lookup.tag_65 (max/p50=10.62x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:item_lookup.tag_129 (max/p50=6.28x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:item_lookup.tag_256 (max/p50=5.47x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:evidence_generation.chest_contents_historical_double (max/p50=3.45x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:serialization_size.gson_bundle (max/p50=5.99x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:cold:evidence_generation.chest_contents (max/p50=3.15x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:item_lookup.exact_id (max/p50=3.75x, gc_count_delta=1, gc_time_ms_delta=7)
- Outlier in summary.json:warm:item_lookup.display_name (max/p50=10.55x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:item_lookup.tag_65 (max/p50=10.62x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:item_lookup.tag_129 (max/p50=6.28x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:item_lookup.tag_256 (max/p50=5.47x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:evidence_generation.chest_contents_historical_double (max/p50=3.45x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:serialization_size.gson_bundle (max/p50=5.99x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:item_lookup.display_name (max/p50=21.52x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:item_lookup.tag_65 (max/p50=10.86x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:item_lookup.tag_129 (max/p50=37.43x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:find_recipes.shield (max/p50=13.23x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:inventory_aggregation.count_concrete (max/p50=4.73x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:inventory_aggregation.inspect_filtered (max/p50=3.17x, gc_count_delta=1, gc_time_ms_delta=2)
- Outlier in raw_warm.json:warm:evidence_generation.chest_contents_historical_double (max/p50=4.18x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in raw_warm.json:warm:serialization_size.gson_bundle (max/p50=6.12x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:item_lookup.display_name (max/p50=21.52x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:item_lookup.tag_65 (max/p50=10.86x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:item_lookup.tag_129 (max/p50=37.43x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:find_recipes.shield (max/p50=13.23x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:inventory_aggregation.count_concrete (max/p50=4.73x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:inventory_aggregation.inspect_filtered (max/p50=3.17x, gc_count_delta=1, gc_time_ms_delta=2)
- Outlier in summary.json:warm:evidence_generation.chest_contents_historical_double (max/p50=4.18x, gc_count_delta=0, gc_time_ms_delta=0)
- Outlier in summary.json:warm:serialization_size.gson_bundle (max/p50=6.12x, gc_count_delta=0, gc_time_ms_delta=0)

### `sample_comparability` — **PASS**
- Fixture pilot.json: sha256=1f6f67771d41... (items=1600, recipes=1500, tags=60)
- Fixture small.json.gz: sha256=739894f6edcc... (items=3000, recipes=5000, tags=720)
- Fixture medium.json.gz: sha256=09597817836e... (items=12000, recipes=25000, tags=2000)
- Fixture large.json.gz: sha256=78410b6da789... (items=30000, recipes=60000, tags=4000)
- Pinned baseline bench commit(s): ['30363f3fce92d64a106391eed2f660282293e095']
- Pinned baseline Aria JAR SHA-256: ['61b98f20035018728119a461e74a849bb01781a9bf0841c9b9b6c5ab0bcc9f81']
- Pinned baseline bench JVM flags: [['-Xms512m', '-Xmx2g', '-XX:+UseG1GC']]
- Verified output/raw/INDEX.json canonical archive: 55 files, 6787579 bytes, 55/55 byte-for-byte source parity

### `correctness_before_timing` — **PASS**
- Verified correctness verification hooks & BASELINE_GAP_OBSERVED logic in AriaPerfBenchmark.java
- Baseline 30363f3 boundary gaps explicitly surfaced for sentinels: ['overlap', 'tag_1000', 'tag_129', 'tag_256', 'tag_65']
- Verified explicit correctness metadata on 1344 benchmark op record(s); 0 hidden-token leaks

### `zero_model_calls` — **PASS**
- Static 0-call source audit present: static_code_audit.md
- Verified 0-call runtime evidence: cold_run_1.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_2.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_3.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_4.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_5.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[0].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[1].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[2].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[3].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[4].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:warm_run_raw.zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_warm.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: summary.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_1.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_2.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_3.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_4.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_5.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[0].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[1].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[2].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[3].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[4].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:warm_run_raw.zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_warm.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: summary.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_1.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_2.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_3.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_4.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_5.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[0].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[1].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[2].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[3].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[4].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:warm_run_raw.zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_warm.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: summary.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_1.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_2.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_3.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_4.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: cold_run_5.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[0].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[1].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[2].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[3].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:cold_runs_raw[4].zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_samples.json:warm_run_raw.zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: raw_warm.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: summary.json:zero_model_calls_guard.http_hits == 0
- Verified 0-call runtime evidence: probe_run1.json:zeroModelCallsOnOrdinaryGameEvents.httpHitsDuringOrdinaryEvents == 0
- Verified 0-call runtime evidence: probe_run2.json:zeroModelCallsOnOrdinaryGameEvents.httpHitsDuringOrdinaryEvents == 0
- Verified 0-call runtime evidence: probe_run3.json:zeroModelCallsOnOrdinaryGameEvents.httpHitsDuringOrdinaryEvents == 0

### `no_static_estimates` — **PASS**
- Scanned 11 markdown report(s) for placeholders, estimated metrics, low-N P95, and historical misuse

### `deliverable_hygiene` — **WARN**
- /home/wangziyi_google_com/aria git status hash changed externally during run (expected=2c282eccba99a7a4..., actual=0e9bea48c80ff85d..., HEAD=23b7233785b08634a4c9d08700b73827f14efa40 2026-12-16 01:51:42 -0800 Merge pull request #3 from wzy-782/b-compatibility/j3.2-t1; untracked/changed=[' M mod/src/main/java/com/aria/companion/game/recipe/mods/CreateRecipeInterpreter.java', ' M mod/src/main/java/com/aria/companion/game/recipe/mods/MekanismRecipeInterpreter.java', '?? mod/src/main/java/com/aria/companion/game/recipe/mods/MachineRuleConfigSnapshot.java', '?? mod/src/main/java/com/aria/companion/game/recipe/mods/ModMachineConfigProbe.java', '?? mod/src/test/java/com/aria/companion/game/recipe/mods/CreateMachineEvidenceTest.java', '?? mod/src/test/java/com/aria/companion/qa/MachineEvidenceBlackBoxTest.java', '?? reports/b-machine-evidence/']); verified 0 H-Benchmark artifacts present in /home/wangziyi_google_com/aria
- Verified scratch/repo/mod/src/main/** has 0 edits vs 30363f3
- Verified scratch/game_repo/mod/src/main/** has 0 edits vs 30363f3
- Scanned 132 file(s) in /home/wangziyi_google_com/H-Benchmark/output


---

## Independent Auditor Deep Cross-Check Addendum (Phase 2 Full Deliverables)

Beyond the automated `audit_benchmark.py --mode full` suite (`PASS=8, WARN=1, FAIL=0`), the independent auditor directly verified the following items from raw files and command executions:

### 1. Datasets (`output/datasets/`) — **PASS**
- **Byte-for-byte determinism**:
  - `pilot.json` re-generated in Phase 1 -> exact SHA-256 match (`1f6f67771d41...`).
  - `small.json.gz` re-generated in Phase 2 via `generate_datasets.py --tier small --out-dir scratch/review/det_check_small` -> exact gzip-compressed SHA-256 match (`739894f6edcc1e9ade8eb6617470b58246aee6b5664a0d9665a74e8c71d5a31f`).
- **Schema, manifest & sentinels**: All 4 tiers (`pilot`, `small`, `medium`, `large`) match `manifest.json` exact byte lengths & SHA-256s; exact scale counts (`1,600 / 3,000 / 12,000 / 30,000` items; `1,500 / 5,000 / 25,000 / 60,000` recipes; `60 / 720 / 2,000 / 4,000` tags); all 4 boundary tags (`65 / 129 / 256 / 1000`) have tail items present in carried stacks (`count=5`) and sentinel recipes with `alternatives=[]` so `resolveTagMembers` is genuinely exercised.

### 2. Pure-Java Benchmark Suite (`output/bench/`) — **PASS (with 2 reporting-accuracy notes)**
- **4-tier comparability & isolation**:
  - Identical `commit_sha` (`30363f3fce92d64a106391eed2f660282293e095`), identical `jar_sha256` (`61b98f20035018728119a461e74a849bb01781a9bf0841c9b9b6c5ab0bcc9f81`), and identical configured & runtime JVM flags (`-Xms512m -Xmx2g -XX:+UseG1GC`) across all 4 tiers (`pilot`, `small`, `medium`, `large`).
  - `20 / 20` cold JVM processes (`5` distinct OS PIDs per tier, all distinct from `warm_jvm_pid`) verified directly from `raw_cold/cold_run_{1..5}.json`.
- **Table & CSV parity**:
  - Verified all **`336 / 336`** markdown rows (`84` rows × `4` tiers across `pilot_run/summary.md` and `results/{small,medium,large}/summary.md`) match `summary.json` to 3 decimal places, including `p95 = N/A (raw only, N=5)` on all cold rows and exact per-sample GC delta sums.
  - Verified `raw_samples.csv` row totals (`pilot=3,310`, `small=3,310`, `medium=2,129`, `large=1,506`) and all `7,908` recomputed summary statistics (`tolerance <= 0.01%`, `0` mismatches).
- **Harness CLI & `--compare` verification**:
  - `env -i PATH="/usr/bin:/bin" HOME=... run_bench.sh --self-test` -> **PASS (`7/7` check groups, zero Java/JAR/Gradle dependencies)**.
  - `run_bench.sh --compare` verified on `small` vs `medium` (non-strict flags `Comparable: False` with exact warnings) and `--strict-compare` verified positive (`small` vs `small` PASS) and negative (`small` vs `medium` properly rejected with non-zero exit).
- **Reporting-Accuracy Notes for Final Integration (`output/baseline.md` & `output/HANDOFF.md`)**:
  1. **GC Wall-Time Share Correction (Catching a 10× Decimal Slip in Board Post `#16`)**: Board message `#16` described `large` warm `index_build` GC time (`49` hits / `510 ms` across `N=10` builds = `51.0 ms/build`) as "`~42%` of wall time in GC". Independent recomputation from `results/large/summary.json` shows total measured wall time across `10` iterations is **`12,018.43 ms`** (`mean = 1,201.843 ms`), so `510 / 12,018.43` = **`4.24%` of wall time** (not `42%`!). Verified `42%` does **not** appear in `summary.md` or `BENCH_README.md`; final `baseline.md` / `HANDOFF.md` must cite **`4.24%`** (warm) and **`4.13%`** (cold: `333 ms / 8,062.27 ms`).
  2. **Large Peak Heap Precision Note**: `BENCH_README.md` line 80 states `peak large used heap ~940 MiB / 2048 MiB`. Exact measured peaks in `results/large/` raw JSONs are **`989.1 MiB`** (`1,037,107,240 B` at `cold:evidence_generation.item_count_tag_129`) and **`815.8 MiB`** in warm steady state (`warm:item_uses.iron_ingot`). Final reports should cite exact `989.1 MiB` (cold peak) / `815.8 MiB` (warm peak) of `2,048 MiB`.

### 3. Real NeoForge 1.21.1 GameTest (`output/game/`) — **PASS**
- Independently recomputed all `N=3` raw per-run values and all `N >= 15` pooled stats (`N=15`, `N=18`, `N=60`) in `GAME_REPORT.md` against `raw_baseline_runs/run{1..3}/j3_gametest_metrics.json` and `raw_probe_runs/probe_run{1..3}.json` -> **0 mismatches** (exact to 3 dp).
- Verified `httpHitsDuringOrdinaryEvents == 0` with positive control `httpHitsAfterPositiveControlExplicitTurn == 1` across `3/3` probe runs.
- Verified `scratch/game_repo/mod/src/main/**` has **0 edits** vs `30363f3` (only test-only `HBenchmarkPerfProbeGameTests.java` under `mod/src/gametest/`).
- Verified `real_modpack_steps.md` is strictly clean-instance, contains zero fabricated real-modpack numbers, and honestly discloses `30363f3` logging limitations.

### 4. Canonical Raw Archive (`output/raw/`) — **PASS**
- `INDEX.json` lists **`55` files** totaling **`6,787,579` bytes**: `0` missing files, `0` unindexed files, `55/55` exact byte-length & SHA-256 matches vs disk, and **`55/55` byte-for-byte SHA-256 parity** against canonical sources in `output/bench/` and `output/game/`.

### 5. Deliverable & Repository Hygiene — **PASS (with External Session A Disclosure)**
- Scanned `132` files in `/home/wangziyi_google_com/H-Benchmark/output/`: **0** secrets/API keys/credentials, **0** `.env`, **0** third-party mod `.jar`s or `.class`/`.pyc`/`__pycache__`, **0** `.mca`/world saves, **0** `.git`/`.gradle` directories.
- Verified `scratch/repo/mod/src/main/**` and `scratch/game_repo/mod/src/main/**` have **0 edits** vs baseline `30363f3`.
- `/home/wangziyi_google_com/aria` contains **0 H-Benchmark artifacts**; its `git status --porcelain` hash changed solely due to concurrent external Session A activity (`HEAD` moved to `23b7233`, `b-compatibility/j3.2-t1`, with unrelated `CreateRecipeInterpreter.java`, `MekanismRecipeInterpreter.java`, `MachineRuleConfigSnapshot.java`, `ModMachineConfigProbe.java`, and `reports/b-machine-evidence/`).
