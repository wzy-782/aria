# Aria H-Benchmark — Wall-Clock Harness & GameTest Probe Guide (`reports/h-benchmark/bench/`)

Pure-Java 21 real-class benchmark suite and live 22-mod NeoForge `1.21.1` GameTest performance probe measuring unmodified Aria mod logic (`com.aria.companion.*`) across both synthetic deterministic scale tiers (`h-benchmark-fixture-v1`) and a real headless modpack server.

> **Disclaimer**: The synthetic fixtures (`pilot.json`, `small.json.gz`, `medium.json.gz`, `large.json.gz`) are **synthetic deterministic benchmark inputs** designed to stress Aria's indexing, tag-resolution, shortfall, inventory-aggregation, evidence, planning, visibility-filtering, and serialization paths at controlled scales (`1.6k` to `30k` items, `1.5k` to `60k` recipes, `16` to `512` canonical containers). They do **not** represent real modpack compatibility or Minecraft server-thread tick behavior — use `HBenchmarkMainPerfGameTests.java` (Section 3) for live 22-mod NeoForge `1.21.1` measurements.

---

## 1. Files in This Directory

- `AriaPerfBenchmark.java` (`h-benchmark-java-harness-v2`) — Pure-Java 21 benchmark runner compiled into an isolated scratch build directory (never into `reports/`) against the target Aria mod JAR + Gson `2.10.1` + SLF4J API `2.0.13`.
- `bench_cli.py` — Pure Python 3 standard-library orchestrator, statistical aggregator (`linear_r7` percentiles, low-N raw-only guard, GC, retained-heap & PID verification), strict commit comparator (`--compare --strict-compare`), and dependency-free `--self-test`.
- `run_bench.sh` — One-command wrapper that unsets `ARIA_LLM_API_KEY`, compiles `AriaPerfBenchmark.java` into `${TMPDIR:-/tmp}/aria_hbench_classes` by default, auto-detects the repo commit SHA, and routes `--self-test` / `--compare` with zero Java/JAR/Gradle dependencies.
- `pilot_run/` & `results/{small,medium,large}/` — Archived Wave-1 (`30363f3`) baseline outputs; Wave-2 (`main` `50ca491` and per-commit optimization series) archives live under `reports/h-benchmark/raw/main-50ca491/` and `reports/h-benchmark/raw/opt_commits/`.

---

## 2. One-Command Pure-Java Wall-Clock Runner (`run_bench.sh`)

Run all commands below from the repository root.

### 2.1 Dependency-Free Self-Test (Zero Java / JAR / Gradle Required)
Validates `linear_r7` percentile/IQR/stddev math, `ns -> us -> ms` conversions, low-N raw-only policy (`N < 10 -> p95: null`), GC attribution, GC-settled `retained_heap` aggregation, correctness-before-timing guards, distinct cold-PID and non-zero warm-warmup enforcement, `h-benchmark-fixture-v1` schema validation, and `--compare` status transitions:

```bash
env -i PATH="/usr/bin:/bin" reports/h-benchmark/bench/run_bench.sh --self-test
```

### 2.2 Run a Full Cold + Warm Tier Benchmark (Pinned JVM Flags)
First build the target Aria JAR (`cd mod && env -u ARIA_LLM_API_KEY ./gradlew jar --no-daemon`), then run any tier (`pilot`, `small`, `medium`, `large`) with the pinned Wave-2 JVM flags `-Xms512m -Xmx2g -XX:+UseG1GC`:

```bash
env -u ARIA_LLM_API_KEY reports/h-benchmark/bench/run_bench.sh \
  --tier large \
  --jar mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar \
  --fixture reports/h-benchmark/datasets/large.json.gz \
  --out-dir /tmp/aria_hbench_out/large \
  --jvm-args "-Xms512m -Xmx2g -XX:+UseG1GC"
```

Replace `large` / `large.json.gz` with:
- `pilot` (`reports/h-benchmark/datasets/pilot.json`)
- `small` (`reports/h-benchmark/datasets/small.json.gz`)
- `medium` (`reports/h-benchmark/datasets/medium.json.gz`)

Optional portability overrides if JDK 21, Gson `2.10.1`, or SLF4J API `2.0.13` are located elsewhere on your host:
- `--java-home "$JAVA_HOME"`
- `--gson-jar /path/to/gson-2.10.1.jar`
- `--slf4j-jar /path/to/slf4j-api-2.0.13.jar`
- `--build-dir /tmp/aria_hbench_classes` (defaults to `${TMPDIR:-/tmp}/aria_hbench_classes` so `.class` files never pollute the working tree)
- `--commit <sha>` (auto-detected via `git rev-parse HEAD` if omitted)

### 2.3 Before/After Strict Commit Comparison (`--strict-compare`)
Compare any two run directories produced on the same machine, fixture, and JVM flags (`--strict-compare` exits non-zero if tier, fixture SHA-256, JVM flags, JDK runtime version, or host CPU differ, and surfaces `BASELINE_GAP_OBSERVED <-> PASS` transitions plus retained-heap deltas):

```bash
reports/h-benchmark/bench/run_bench.sh \
  --compare \
  reports/h-benchmark/raw/main-50ca491/bench/large \
  reports/h-benchmark/raw/opt_commits/06_p2c_evidence_provider_dedup/bench/large \
  --strict-compare \
  --out /tmp/aria_hbench_compare_large.md
```

---

## 3. Live 22-Mod NeoForge `1.21.1` GameTest Performance Probe

`mod/src/gametest/java/com/aria/companion/gametest/HBenchmarkMainPerfGameTests.java` (`@GameTestHolder(AriaGameTestMod.MOD_ID)`, `@PrefixGameTestTemplate(false)`) runs 5 ordered probe batches alongside the 26 functional GameTests (`31` total) inside the headless 22-mod NeoForge `1.21.1` `GameTestServer`.

### 3.1 One-Command Execution
```bash
cd mod
env -u ARIA_LLM_API_KEY \
  ARIA_HBENCH_PROBE_OUT=/tmp/aria_hbench_main_probe.json \
  ./gradlew runGameTestServer --no-daemon
```

- Ensure `JAVA_HOME` points to JDK 21 if it is not already your default Java runtime.
- When `ARIA_HBENCH_PROBE_OUT` is unset, the probe defaults to `${java.io.tmpdir}/aria_hbench_main_probe.json` so ordinary `./gradlew runGameTestServer` never writes benchmark files into the repository.
- After running GameTests locally, discard test-rewritten report directories before staging commits:
  ```bash
  git checkout -- reports/gametest reports/a-planning/run
  ```

### 3.2 Measured Live 22-Mod Dimensions (5 Ordered Batches)
1. **`hbench_main_1_capture`**: Boot `ServerStartedEvent` capture audit, forced cold cache-cleared synchronous capture (`N=5`), cold tick-spread `IncrementalCaptureSession` across real ticks (`3×` full cold runs with all caches cleared, per-slice P50/P95/Max, per-phase Max, allocation/slice, and 100% output identity vs synchronous capture), warm same-`RecipeManager` repeat (`N=10`), sub-phase decomposition, async/sync off-thread index build (`N=10`), and 22-mod GC-settled retained heap (`3` fresh trials).
2. **`hbench_main_2_turn_tick`**: Per-turn server-thread context capture (`N=30` each: modded held item + modded block target, entity target, and async `GameThreadBridge` round-trip) and steady per-tick & event hooks (`N=60` each with byte-exact `ThreadMXBean` thread allocation deltas: `ServerTickEvent.Post` quiet & 20th ticks, `ExplorationObservationRecorder` quiet vs moving across loaded blocks & chunks, `BlockEvent.BreakEvent`, `ItemEntityPickupEvent.Post`, `PlayerContainerEvent.Open/Close`, and recorder perception hooks).
3. **`hbench_main_3_offthread`**: Off-thread (`!server.isSameThread()`) per-question `DefaultTurnEvidenceProvider.resolveEvidence` (`N=25`, 14 question types including `#c:dyed` 192-member large-tag tail counting, targeted modded block, targeted entity, exploration, chest contents, diagnosis) + measure-only `AdventurePlanningService.preparePlanningTurn` (passthrough & open-ended) and all 8 local tools of `DefaultPlanningToolExecutor` (uncached via `clearCaches()` outside timer + `query_recipe_cached_hit`, zero external calls).
4. **`hbench_main_4_reload`**: Real temporary datapack LOAD (`minecraft:shield` copper override + `aria_hbench:probe_recipe`) and REMOVAL rollback via `server.reloadResources(...)`, measuring `ariaOwnCaptureServerThread`, `tagsUpdatedEventServerBracket`, `datapackSyncEventServerBracket`, `Recipe<?>` object identity change across reloads, and pre-dispatch (`VERIFIED_CURRENT`) / async-rebuild (`INCOMPLETE` `index_rebuilding_pending_gen_*`) / post-join stale-answer windows.
5. **`hbench_main_5_zero_calls`**: Loopback `127.0.0.1` counting `HttpServer` verifying `0` outbound model HTTP calls across ordinary game events, ticks, reloads, and local `FOLLOW`/`STAY` controls, plus `1` hit on an explicit player-turn positive control (`<= 65,536` B, zero secret leaks).

---

## 4. Synthetic Suite Coverage (62 Operations + Retained Heap)

`AriaPerfBenchmark.java` exercises every Wave-2 pure-Java subsystem on unmodified fixtures:

- **Knowledge Indexing & Retained Heap**: `index_build`, `reload_index`, plus isolated GC-settled **retained heap** (`3× System.gc() + 20 ms` settling before & after building and strongly retaining a live `LocalModpackKnowledgeService(gen1Capture)` across `5` fresh cold JVMs and `3` warm trials — strictly separated from transient allocation).
- **Inventory Ingestion & Queries**: `inventory_aggregation.{ingest_containers,count_concrete,count_tag_1000,inspect_full,inspect_filtered}`.
- **Direct Knowledge Queries & Dynamic Boundary-Gap Re-Check**: `item_lookup.{exact_id,display_name,tag_65,tag_129,tag_256,tag_1000}`, `item_uses.*`, `find_recipes.*`, dynamically recording `PASS` vs `BASELINE_GAP_OBSERVED` for `resolveTagMembers` (128-cap display API) vs `resolveCompleteTagMembership` (unbounded counting API), `#bench:tag_{65,129,256,1000}` tail-member shortfalls & counts, and `bench:recipe_overlap_alloy` shared-pool allocation.
- **Full Per-Question Evidence (`DefaultTurnEvidenceProvider.resolveEvidence`)**: Wired with `SaveScopedExplorationService`, `DefaultExternalKnowledgeLookupService`, `InstalledModMetadata`, and `TurnGameContextCapture.withPerceptions`: `held_item`, `identify_held_mod`, `crafting_recipe`, `item_uses`, `item_count` (concrete + `#bench:tag_{65,129,256,1000}`), `material_shortfall` (concrete, `#tag_*`, `overlap_alloy`, `carried_unknown`), `targeted_block`, `targeted_entity`, `exploration`, `chest_contents` (live, unopened loot guard, historical double chest), `machine_processing`, `process_heating`, `output_probability`, and `recipe_diagnosis`.
- **Measure-Only Off-Thread Planning**: `AdventurePlanningService.preparePlanningTurn` (`prepare_turn_passthrough`, `prepare_turn_open_ended` using an in-memory `PlanningMemoryPort` stub and `ExternalKnowledgeRetrievalPort.UNAVAILABLE`) and all 8 local tools of `DefaultPlanningToolExecutor` (`inspect_target`, `inspect_held_item`, `identify_mod`, `query_inventory`, `query_inventory_tag_1000`, `query_recipe`, `query_item_uses`, `query_observations`, `find_cross_mod_links` uncached via `clearCaches()` outside timer, plus `query_recipe_cached_hit`).
- **Serialization, Loopback HTTP & Zero-Call Guard**: `serialization_size.{gson_bundle,openai_http_loopback}` verifying all archetypes stay `<= 65,536` bytes with zero forbidden leak tokens (`BENCH_HIDDEN_*`, `bench:secret_unopened_loot_gem`) and zero API key leaks, followed by top-level `zero_model_calls_guard` (`http_hits == 0`).

---

## 5. Methodology & Guardrails

### 5.1 Strict Timing & Statistical Discipline
- Fixture decompression, JSON parsing, `RuntimeKnowledgeCapture` construction, and `TurnGameContextCapture` setup happen strictly **before** any timer starts (`untimed_fixture_load_ms`).
- All measured spans use monotonic `System.nanoTime()`.
- Every sample records `GarbageCollectorMXBean` count and GC time (ms) deltas outside `[t0, t1]` plus heap usage snapshots.
- Percentiles use `linear_r7` interpolation; whenever `N < 10`, outputs set `low_sample_raw_only: true`, `p95_ns: null`, `p95_ms: null` and print the full raw sample list (never fabricating P95 from low-N samples).

### 5.2 Cold Start vs. Warmed Steady-State
- **Cold phase**: spawns `5` independent OS JVM processes (`--mode cold`, `warmup_iterations=0`, `1` measured sample per op) with hard-asserted unique OS PIDs in `summary.json["cold_jvm_pids"]`.
- **Warm phase**: runs in a separate JVM (`warm_jvm_pid`) with explicit per-tier warmups excluded from measured samples (`N >= 10` on every op so all warm P95 values are valid):
  - `pilot` / `small`: heavy `3/15`, medium `5/30`, fast `50/100`, tag-stress `5/20`
  - `medium`: heavy `2/12`, medium `5/25`, fast `35/60`, tag-stress `4/15`
  - `large`: heavy `2/10`, medium `3/15`, fast `25/40`, tag-stress `3/12`
- **Pinned JVM flags (identical across tiers)**: `-Xms512m -Xmx2g -XX:+UseG1GC`.

### 5.3 Correctness-Before-Timing
- Every correctness assertion runs strictly **after** stopping `System.nanoTime()` and **before** committing the timing sample (`verified_before_recording: true`).
- Hard-fail invariants include Gen1/Gen2 index counts, datapack shield override + add/remove reload verification, double-chest (`42 != 84`) and single-chest (`19 != 29`) dedup, potion component variants, cross-save isolation, `carriedStatus=UNKNOWN -> null`, unopened-loot restriction, zero forbidden leak tokens, and outbound HTTP payload `<= 65,536` bytes.

---

## 6. Output Artifacts per Run Directory

| File | Description |
|---|---|
| `summary.json` | Machine-readable statistics (`h-benchmark-summary-v1`), host/JDK/PIDs, fixture & JAR SHA-256, GC summaries, `retained_heap`, payload byte sizes, zero-call guard, and boundary gap ledger. |
| `summary.md` | Human-readable cold + warm tables, explicit raw sample lists for low-N ops, GC-settled retained heap summary, and boundary gap observations. |
| `raw_samples.json` | Full merged raw JSON (`h-benchmark-raw-merged-v1`) preserving untouched per-JVM outputs. |
| `raw_samples.csv` | Flat sample table (`tier,commit_sha,fixture_sha256,phase,op_name,sample_index,duration_ns,duration_us,duration_ms,gc_count_delta,gc_time_ms_delta,correctness_status`). |
| `raw_cold/cold_run_{1..N}.json` | Individual untouched raw JSON from each fresh cold JVM process. |
| `raw_warm.json` | Untouched raw JSON from the warm steady-state JVM process. |
