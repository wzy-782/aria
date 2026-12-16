# Aria H-Benchmark — Java Query-Path Harness (`output/bench/`)

Pure-Java 21 real-class benchmark suite measuring unmodified Aria mod logic (`com.aria.companion.*`) across synthetic deterministic fixtures (`h-benchmark-fixture-v1`).

> **Disclaimer**: All fixtures (`pilot.json`, `small.json.gz`, `medium.json.gz`, `large.json.gz`) are **synthetic deterministic benchmark inputs**. They stress Aria's indexing, tag-resolution, shortfall, inventory-aggregation, visibility-filtering, and serialization paths at controlled scales, and do **not** represent real modpack compatibility or Minecraft GUI/tick behavior (see `output/game/` for real NeoForge `1.21.1` GameTest runs and clean-instance modpack verification steps).

---

## 1. Files in This Directory

- `AriaPerfBenchmark.java` — Pure-Java 21 benchmark runner compiled into `scratch/bench/classes/` (never into `output/`) against the target unmodified Aria JAR + Gson `2.10.1` + SLF4J API `2.0.13`.
- `bench_cli.py` — Pure Python 3 standard-library orchestrator, statistical aggregator (`linear_r7` percentiles, low-N raw-only guard, GC & PID verification), commit comparator (`--compare`), and dependency-free `--self-test`.
- `run_bench.sh` — One-click wrapper unsetting `ARIA_LLM_API_KEY`, defaulting verified JDK 21 / Gson / SLF4J paths, and routing `--self-test` / `--compare` with zero Java/JAR/Gradle dependencies.
- `pilot_run/` — Frozen Phase 1 pilot verification run (`pilot.json`, baseline `30363f3`).
- `results/{small,medium,large}/` — Full Phase 2 baseline `30363f3` runs under identical `-Xms512m -Xmx2g -XX:+UseG1GC` flags.

---

## 2. One-Click Usage

### 2.1 Dependency-Free Self-Test (Zero Java / JAR / Gradle Required)
Validates percentile/IQR/stddev math, `ns -> us -> ms` unit conversions, low-N raw-only policy (`N < 10 -> p95: null`), GC attribution, correctness-before-timing guards, distinct cold-PID and non-zero warm-warmup enforcement, `h-benchmark-fixture-v1` schema validation, and `--compare` transitions:

```bash
env -i PATH="/usr/bin:/bin" /home/wangziyi_google_com/H-Benchmark/output/bench/run_bench.sh --self-test
```

### 2.2 Run a Full Cold + Warm Tier Benchmark
```bash
/home/wangziyi_google_com/H-Benchmark/output/bench/run_bench.sh \
  --tier small \
  --jar /home/wangziyi_google_com/H-Benchmark/scratch/repo/mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar \
  --fixture /home/wangziyi_google_com/H-Benchmark/output/datasets/small.json.gz \
  --out-dir /home/wangziyi_google_com/H-Benchmark/output/bench/results/small \
  --jvm-args "-Xms512m -Xmx2g -XX:+UseG1GC"
```

Replace `small` with `pilot` (`pilot.json`), `medium` (`medium.json.gz`), or `large` (`large.json.gz`).

### 2.3 Same-Env / Same-Input / Same-Harness Commit Comparison (e.g., `30363f3` vs J3.1)
1. Compile the candidate commit JAR in an isolated scratch clone (never modifying `/home/wangziyi_google_com/aria/`).
2. Run `run_bench.sh` against the **identical** `--fixture`, `--jvm-args`, and host:
   ```bash
   /home/wangziyi_google_com/H-Benchmark/output/bench/run_bench.sh \
     --tier large \
     --jar /path/to/candidate-aria.jar \
     --commit <candidate_sha> \
     --fixture /home/wangziyi_google_com/H-Benchmark/output/datasets/large.json.gz \
     --out-dir /path/to/candidate_results/large \
     --jvm-args "-Xms512m -Xmx2g -XX:+UseG1GC"
   ```
3. Compare with `--strict-compare` (verifies matching tier, fixture SHA-256, JVM flags, JDK runtime version, and host CPU, and surfaces `BASELINE_GAP_OBSERVED -> PASS` transitions):
   ```bash
   /home/wangziyi_google_com/H-Benchmark/output/bench/run_bench.sh \
     --compare \
     /home/wangziyi_google_com/H-Benchmark/output/bench/results/large \
     /path/to/candidate_results/large \
     --strict-compare \
     --out /path/to/compare_large.md
   ```

---

## 3. Methodology & Guardrails

### 3.1 Strict Timing Boundaries
- Fixture decompression, JSON parsing, `RuntimeKnowledgeCapture` (Gen1 & Gen2 `reloadPatch`), container records, and `TurnGameContextCapture` construction happen **strictly before** any benchmark timer starts (logged separately as `untimed_fixture_load_ms`).
- All measured spans use monotonic `System.nanoTime()`.
- Every measured sample captures `GarbageCollectorMXBean` count and GC time (ms) deltas strictly outside the `[t0, t1]` span, plus heap used/total/max snapshots.

### 3.2 Cold Start vs. Warmed Steady-State
- **Cold phase**: spawns `5` independent OS JVM processes (`--mode cold`), each with `0` warmup iterations (`warmup_iterations=0`) and `1` measured sample per operation. Distinct OS PIDs (`ProcessHandle.current().pid()`) are recorded in `summary.json["cold_jvm_pids"]` and hard-asserted unique.
  - Sequential subsystem order inside each cold JVM: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> serialization_size -> reload_index -> zero_model_calls_guard (last, guard-only)`.
  - Leading operations of each subsystem measure pure cold class-load + first execution; sibling sub-ops share classes loaded by earlier ops in that subsystem.
  - Because `N = 5 < 10`, cold summaries emit full raw sample arrays and strictly set `low_sample_raw_only: true`, `p95_ns: null`, `p95_ms: null` (never fabricating interpolated P95).
- **Warm phase**: runs in a separate JVM (`warm_jvm_pid`) with explicit per-tier warmup excluded from measured samples:
  - `pilot` / `small`: heavy `3/15`, medium `5/30`, fast `50/100`, tag-stress `5/20`
  - `medium`: heavy `2/12`, medium `5/25`, fast `35/60`, tag-stress `4/15`
  - `large`: heavy `2/10`, medium `3/15`, fast `25/40`, tag-stress `3/12`
- **Pinned JVM flags (identical across pilot/small/medium/large)**: `-Xms512m -Xmx2g -XX:+UseG1GC` (measured `large` peak used heap: `989.1 MiB` cold / `815.8 MiB` warm out of `2,048 MiB` `-Xmx2g`).

### 3.3 Correctness-Before-Timing & Functional Guards
- Correctness assertions run strictly **after** stopping `System.nanoTime()` and **before** committing the timing sample (warm mode also validates the final warmup output before entering the measured loop).
- **Hard-fail invariants**: Gen1/Gen2 index counts, shield copper override + add/remove reload verification, double-chest dedup (`42 != 84`), single-chest update dedup (`19 != 29`), potion 2 distinct component variants, cross-save isolation, `carriedStatus=UNKNOWN -> null` (never `0`), unopened loot restriction, zero forbidden leak tokens (`BENCH_HIDDEN_*`, `bench:secret_unopened_loot_gem`), and outbound OpenAI HTTP request body `<= 65,536` bytes on loopback `127.0.0.1`.
- **Honest baseline gap surfacing**: known `30363f3` boundary gaps (`resolveTagMembers` 128-cap on 129/256/1000-member tags, `resolveItemCount` / `computeAndAttachShortfalls` 64-cap truncating tail tag members, and independent slot shortfall double-counting on `bench:recipe_overlap_alloy`) are evaluated explicitly and recorded as `BASELINE_GAP_OBSERVED` with exact `actual` vs `true_expected` numbers rather than masked.
- **Zero-Model-Calls Guard**: runs as a top-level functional guard in every cold and warm JVM (excluded from steady-state latency tables), wiring `AriaBridgeService` + `JavaTurnRuntime.forLiveCloud` + `OpenAiCompatibleCloudProvider` to a loopback `127.0.0.1` counting `HttpServer` and asserting `http_hits == 0` across container observations, invalidations, datapack reloads, passive `GameEvent`s, and `FOLLOW`/`STAY` local controls.

---

## 4. Output Artifacts per Run Directory

| File | Description |
|---|---|
| `summary.json` | Machine-readable statistics (`h-benchmark-summary-v1`), environment/JDK/PIDs, fixture & JAR SHA-256, GC summaries, payload byte sizes, zero-call guard, and boundary gap ledger. |
| `summary.md` | Human-readable cold + warm tables with explicit raw sample lists for low-N ops. |
| `raw_samples.json` | Full merged raw JSON (`h-benchmark-raw-merged-v1`) preserving untouched per-JVM outputs. |
| `raw_samples.csv` | Flat sample table (`tier,commit_sha,fixture_sha256,phase,op_name,sample_index,duration_ns,duration_us,duration_ms,gc_count_delta,gc_time_ms_delta,correctness_status`). |
| `raw_cold/cold_run_{1..N}.json` | Individual untouched raw JSON from each fresh cold JVM process. |
| `raw_warm.json` | Untouched raw JSON from the warm steady-state JVM process. |
