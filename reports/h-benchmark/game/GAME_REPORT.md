# Aria H-Benchmark — Real Isolated NeoForge 1.21.1 GameTest Performance & Runtime Report (`GAME`)

- **Role**: `game` (Isolated Real NeoForge `1.21.1` `GameTestServer` Measurement & Clean-Instance Guide)
- **Authoritative Baseline Commit**: `30363f3fce92d64a106391eed2f660282293e095` (**ZERO** modifications to `mod/src/main/**` or `/home/wangziyi_google_com/aria/`)
- **Execution Mode**: Real headless Minecraft `1.21.1` + NeoForge `21.1.268` `runGameTestServer` (`--no-daemon`) with **22 real loaded mods** (`2,749` registered items, `708` tags, `4,947` recipes: `2,867` `SUPPORTED` / `31` `PARTIAL` / `2,049` `UNSUPPORTED`).
- **Historical Disclaimer**: Baseline `reports/gametest/j3_gametest_metrics.json` (`193 ms` capture / `68 ms` build / `29.654 ms` 3-query) is a single-shot historical record — **NOT** a target, **NOT** a P95, and **NOT** reused as this round's measurement.
- **Statistical Discipline**: All `N=3` metrics (3 baseline runs, 3 cold-in-probe samples, 3 datapack load/removal runs, 3 primary session-switch/invalidation runs) are reported as **explicit raw per-run values with `P95 = N/A (low-N raw only)`**. Pooled summary statistics (`min / P50 / mean / P95 / max`) are reported **only** where pooled warm sample count `N >= 15` (`N=15`, `N=18`, `N=60`), computed by linear interpolation over sorted raw samples from `output/game/raw_probe_runs/probe_run{1..3}.json`.

---

## 1. Test Environment & Exact Reproducible Commands

| Parameter | Observed Value |
|---|---|
| Host OS / Kernel | Linux `6.8.0-1015-gcp` (`x86_64`, Ubuntu 22.04 KVM) |
| CPU | AMD EPYC 9B14, `180` logical CPUs (`2` sockets × `90` cores) |
| System RAM | `1.4 TiB` total (`~1.3 TiB` available) |
| JDK / JVM | Eclipse Adoptium OpenJDK `21.0.13.1+2-LTS` (`-Xmx4G`, G1GC: `G1 Young Generation`, `G1 Concurrent GC`, `G1 Old Generation`) |
| Compiler (`javac`) | `21.0.13.1+2-LTS (Eclipse Temurin)` (Gradle `8.14.2`, ModDevGradle `2.0.91`) |
| Minecraft / NeoForge | `1.21.1` / `21.1.268` |
| Isolated Repo | `/home/wangziyi_google_com/H-Benchmark/scratch/game_repo` (`HEAD = 30363f3fce92d64a106391eed2f660282293e095`) |
| Production Source Diff (`mod/src/main/**`) | Empty (`0` files changed) |

### Exact Commands Executed

1. **Unmodified Baseline Runs (3 clean runs, zero file edits in `scratch/game_repo`)**:
   ```bash
   cd /home/wangziyi_google_com/H-Benchmark/scratch/game_repo/mod
   env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 \
     ./gradlew runGameTestServer --no-daemon
   ```
   Curated outputs saved in:
   - `output/game/raw_baseline_runs/run1/{j3_gametest_metrics.json,gametest_report.json,stdout_timing_lines.txt}` (`j3_gametest_metrics.json` SHA-256 `b164f4fad72e0ecd...`)
   - `output/game/raw_baseline_runs/run2/{j3_gametest_metrics.json,gametest_report.json,stdout_timing_lines.txt}` (SHA-256 `dafac7afdd82b1fb...`)
   - `output/game/raw_baseline_runs/run3/{j3_gametest_metrics.json,gametest_report.json,stdout_timing_lines.txt}` (SHA-256 `5ef7b684638b0787...`)

2. **Test-Only Timing / Reload / Stale-Window / Session-Switch / Zero-Call Probe (3 clean runs)**:
   - Added **only** `scratch/game_repo/mod/src/gametest/java/com/aria/companion/gametest/HBenchmarkPerfProbeGameTests.java` (verbatim reproducible copy at `output/game/HBenchmarkPerfProbeGameTests.java`, SHA-256 `cef67f8b5571fedc0a567737f903ba9d9dc42c7123071e67580390f3907b0505`).
   - Executed 3 separate fresh-JVM runs (`i = 1, 2, 3`):
     ```bash
     cd /home/wangziyi_google_com/H-Benchmark/scratch/game_repo/mod
     env -u ARIA_LLM_API_KEY \
       JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 \
       ARIA_HBENCH_PROBE_OUT=/home/wangziyi_google_com/H-Benchmark/scratch/game/probe_run${i}.json \
       ARIA_HBENCH_RUN_LABEL=probe_run${i} \
       ARIA_HBENCH_COMMIT_SHA=30363f3fce92d64a106391eed2f660282293e095 \
       ./gradlew runGameTestServer --no-daemon
     ```
   - Curated JSONs + stdout timing extracts saved in:
     - `output/game/raw_probe_runs/probe_run1.json` (SHA-256 `e0b078076490fb66...`) & `probe_run1_stdout_lines.txt`
     - `output/game/raw_probe_runs/probe_run2.json` (SHA-256 `271c8dc202ca8833...`) & `probe_run2_stdout_lines.txt`
     - `output/game/raw_probe_runs/probe_run3.json` (SHA-256 `4f14a6c2a484b42b...`) & `probe_run3_stdout_lines.txt`

---

## 2. Unmodified Baseline `runGameTestServer` Results (`30363f3`, `N=3` Raw Values)

All 3 unmodified runs passed **10 / 10 required GameTests** with identical registry/recipe counts (`22` mods, `2,749` items, `708` tags, `4,947` recipes: `2,867` SUPPORTED / `31` PARTIAL / `2,049` UNSUPPORTED, `outboundHttpRequestBytes = 13,584 B`).

| Metric | Run 1 | Run 2 | Run 3 | P95 | Notes |
|---|---:|---:|---:|---|---|
| Suite wall time (10 tests) | `4.542 s` | `4.394 s` | `4.337 s` | `N/A (N=3)` | Total Gradle build: `28s / 23s / 23s` |
| `runtimeAudit.captureDurationMs` | `224 ms` | `207 ms` | `205 ms` | `N/A (N=3)` | Runs on `Server thread` inside `defaultBatch` |
| `runtimeAudit.indexBuildDurationMs` | `130 ms` | `66 ms` | `69 ms` | `N/A (N=3)` | `2.0×` swing (`130` vs `66 ms`) from cold JIT / GC / concurrent `defaultBatch` tests |
| `runtimeAudit.sampleThreeQueryTotalMicros` | `34,015 µs` (`34.015 ms`) | `46,322 µs` (`46.322 ms`) | `30,748 µs` (`30.748 ms`) | `N/A (N=3)` | `inspectItem` + `findRecipes` + `findItemUses` combined |
| `e2eTurn.serverThreadCaptureMicros` | `739 µs` | `591 µs` | `613 µs` | `N/A (N=3)` | `SnapshotCapture.captureTurnContextOnServerThread` (`< 1 ms`) |
| `e2eTurn.fullTurnLatencyMs` | `93 ms` | `79 ms` | `75 ms` | `N/A (N=3)` | Includes loopback `127.0.0.1` mock HTTP + evidence assembly |
| `e2eTurn.outboundHttpRequestBytes` | `13,584 B` | `13,584 B` | `13,584 B` | Constant | Strictly `<= 65,536 B` cap |
| Datapack reload generation sequence | `2 -> 3 -> 4` | `2 -> 3 -> 4` | `2 -> 3 -> 4` | Invariant | `gen=1` is pre-`ServerStartedEvent` `TagsUpdatedEvent` invalidation; `gen=2` is boot capture |

**Key Takeaway from Unmodified Baseline Runs**: Even on identical hardware and identical commit `30363f3`, single-shot `j3_gametest_metrics.json` numbers vary substantially across runs (`indexBuildDurationMs`: `66–130 ms`; `3-query`: `30.7–46.3 ms`). Single-shot baseline numbers must not be treated as stable P50/P95 figures.

---

## 3. Probe 2(a): Server-Thread Capture vs Off-Thread Async Index Build Split

Executed in dedicated sequential batch `hbench_1_capture_split` (all 4 probe batches run sequentially in isolated batches; all 3 probe runs passed **14 / 14 required GameTests**).
- **JVM Warmth Disclosure**: Before `hbench_1_capture_split` begins, `GameTestServer` has already run `ServerStartedEvent` boot capture (`gen=2`), `defaultBatch` tests, and `hbench_4_zero_calls` (`eventCaptureKnowledgeGenAtStart = 5` in all 3 runs). Iteration `0` (`first_in_probe`) is the first fresh-service cycle in the probe; iterations `1..5` are 5 warm cycles (`N=15` pooled across 3 runs).
- **Timing Boundaries**: All durations measured with `System.nanoTime()`. Correctness assertions (`capture.complete()`, item/tag/recipe counts, `indexReady()`, query assertions) execute **after** stopping the timer and **before** recording metrics.

### 3.1 Full Capture & Off-Thread Build Split

| Metric | Probe Run 1 | Probe Run 2 | Probe Run 3 | Pooled Summary (`N >= 15` only) |
|---|---|---|---|---|
| **Server-thread capture — `first_in_probe` (`N=3`)** | `196.160 ms` (`GC=0/0ms`, `+177.95 MB`) | `219.014 ms` (`GC=1/8ms`) | `208.097 ms` (`GC=2/15ms`) | `N/A (N=3 raw only)` |
| **Server-thread capture — 5 warm cycles (`ms`)** | `[208.784*, 188.405, 192.719*, 183.637, 183.125]` | `[195.679, 194.468, 201.114*, 193.912, 193.420]` | `[182.401, 178.690, 185.917*, 181.459, 179.119]` | `N=15`: min `178.690`, P50 **`188.405`**, mean `189.523`, P95 **`203.415`**, max `208.784` ms |
| **Async submit cost on `Server thread` (`µs`)** | `[246.92, 313.71, 260.47, 321.60, 269.73, 259.01]` | `[266.92, 295.57, 273.25, 256.57, 280.56, 279.47]` | `[270.58, 236.06, 261.86, 214.20, 328.79, 307.60]` | `N=18`: min `214.20`, P50 **`270.16`**, mean `274.60`, P95 **`322.68`**, max `328.79` µs (`~0.27 ms`) |
| **Off-thread async build wall — `first_in_probe` (`N=3`)** | `71.553 ms` (reported `59 ms`, `+52.85 MB`) | `78.342 ms` (reported `62 ms`, `+52.79 MB`) | `66.940 ms` (reported `54 ms`, `GC=1/1ms`, `+53.10 MB`) | `N/A (N=3 raw only)` |
| **Off-thread async build wall — 5 warm cycles (`ms`)** | `[70.336, 72.822, 70.054, 71.775*, 70.352]` | `[76.522, 81.647, 73.100, 78.751, 82.633]` | `[67.127, 69.346, 63.630, 67.638, 67.047]` | `N=15`: min `63.630`, P50 **`70.352`**, mean `72.185`, P95 **`81.943`**, max `82.633` ms |
| **`LocalModpackKnowledgeService.lastBuildDurationMs` (5 warm)** | `[56, 58, 57, 59, 58]` | `[62, 65, 57, 63, 66]` | `[56, 56, 52, 56, 55]` | `N=15`: min `52`, P50 **`57`**, mean `58.4`, P95 **`65.3`**, max `66` ms |
| **3 verification queries (`brass_hand` + `shield` + `iron_ingot` uses, 5 warm)** | `[19.678, 20.560, 18.674, 18.114, 19.833]` | `[22.852, 23.036, 20.530, 22.736, 22.176]` | `[19.683, 21.813, 23.207, 19.274, 19.151]` | `N=15`: min `18.114`, P50 **`20.530`**, mean `20.754`, P95 **`23.087`**, max `23.207` ms |

*\*Asterisk marks iterations where a G1 Young GC occurred inside the timed window (Run 1 warm iter 0: `2 GCs / 12 ms` -> `208.784 ms`; Run 1 warm iter 2: `1 GC / 4 ms`; Run 2 warm iter 2: `1 GC / 7 ms`; Run 3 warm iter 2: `1 GC / 7 ms`; Run 1 build warm iter 3: `1 GC / 6 ms`).*

**Critical Server-Thread Allocation Finding**:
- On every GC-free server-thread capture (`2,749` items + `708` tags + `4,947` recipes), `RuntimeRegistryAndRecipeCapture.captureOnServerThread` allocates **`~176–178 MB` of transient heap** ON THE SERVER THREAD (`heapDeltaBytes` across all 10 GC-free warm captures = `176.0–177.0 MB`), triggering G1 Young GC roughly every 2–3 captures (`4–15 ms` pauses).
- Off-thread `LocalModpackKnowledgeService.updateFromCaptureAsync` genuinely executes on daemon thread `aria-knowledge-indexer` (`offThreadIndexerDaemonVerified = true` on all `18/18` cycles), keeps server-thread submission overhead tiny (`~270 µs`), allocates **`~53 MB` per rebuild**, and takes **`~57 ms` inside `buildSnapshot`** (`~70 ms` wall clock including `CompletableFuture` / executor wakeup + snapshot handoff).

### 3.2 Server-Thread Capture Sub-Phase Decomposition (Separate Unmodified Calls, `N=15` Warm)

Measured via separate unmodified calls to `RuntimeRegistryAndRecipeCapture.captureFrom(...)` and `FileToIdConverter.json("recipe").listMatchingResourceStacks(...)` (`6,118` recipe JSON resources across 22 mods):

| Sub-Phase (`N=15`, 5 warm × 3 runs) | Min (ms) | P50 (ms) | Mean (ms) | P95 (ms) | Max (ms) | Share of Full Capture (P50 basis) |
|---|---:|---:|---:|---:|---:|---:|
| `itemsAndTagsOnly` (`captureFrom(null, registries, null, gen)`) | `19.565` | **`22.170`** | `22.013` | `23.918` | `24.378` | `~11.9%` |
| `provenanceResourceListOnly` (`FileToIdConverter.listMatchingResourceStacks`, `6,118` files) | `15.252` | **`17.014`** | `16.998` | `19.209` | `22.182` | `~9.1%` |
| `itemsTagsAndProvenanceCombined` (`captureFrom(null, registries, resourceManager, gen)`) | `45.236` | **`49.051`** | `49.227` | `53.232` | `57.580` | `~26.2%` |
| `derivedProvenanceDeltaMs` (`combined - itemsAndTagsOnly`, separate-call delta) | `24.542` | **`26.847`** | `27.214` | `30.263` | `35.101` | `~14.4%` |
| **`derivedRecipeExtractionDeltaMs`** (`fullRef - combined`, separate-call delta) | `127.619` | **`135.625`** | `137.413` | `150.527` | `158.020` | **`~72.6%`** |
| `fullCaptureReference` (`captureOnServerThread(server, gen)`) | `173.804` | **`186.876`** | `186.640` | `201.090` | `207.071` | `100.0%` |

**Concrete Bottleneck Evidence**: **~73% (`~135.6 ms` P50) of the entire `Server thread` capture hitch** is spent inside Step 3 (`extractRecipeRecord` over `4,947` recipes: per-recipe ingredient extraction, reflection/codec inspection, component summarization, and `~176 MB` transient allocation). Item/tag capture is `~22.2 ms` (`~12%`) and ResourceManager provenance scanning (`6,118` files) is `~26.8 ms` (`~14%`).

---

## 4. Probe 2(b): Datapack Reload Hitch & Stale-Result Window (`N=3` Raw Values)

Performed real temporary datapack load (`file/aria_hbench_probe_pack`: overrides vanilla `minecraft:shield` to consume `minecraft:copper_ingot` + adds `aria_hbench:probe_recipe`) and removal (restores vanilla `minecraft:iron_ingot` shield + removes `aria_hbench:probe_recipe`) via `server.reloadResources(...)`, observing the production `McRegistrationHooks.getOrCreateKnowledgeService()` and `GameEventCapture`.

### 4.1 Datapack Load (`minecraft:shield` copper override + `aria_hbench:probe_recipe`, `gen 5 -> 6`)

| Metric | Probe Run 1 | Probe Run 2 | Probe Run 3 | P95 |
|---|---:|---:|---:|---|
| `server.reloadResources` total server-thread block | `1,286.080 ms` (`GC=6/33ms`) | `1,231.675 ms` (`GC=2/16ms`) | `1,215.069 ms` (`GC=2/14ms`) | `N/A (N=3)` |
| `TagsUpdatedEvent` server-thread bracket (`HIGHEST -> LOWEST`) | `214.608 ms` | `223.923 ms` | `209.292 ms` | `N/A (N=3)` |
| `TagsUpdatedEvent(HIGHEST) -> Aria capture dispatch` | `206.535 ms` | `214.898 ms` | `201.619 ms` | `N/A (N=3)` |
| `OnDatapackSyncEvent` bracket (`HIGHEST -> LOWEST`) | `3.834 ms` | `4.007 ms` | `3.242 ms` | `N/A (N=3)` |
| `GameEventCapture` capture invocations per reload | `1` (dedup OK) | `1` (dedup OK) | `1` (dedup OK) | Invariant |
| `LocalModpackKnowledgeService.lastBuildDurationMs` | `78 ms` | `58 ms` | `64 ms` | `N/A (N=3)` |
| Stale old `iron_ingot` shield at capture dispatch instant? | **`true`** (`gen=5`) | **`true`** (`gen=5`) | **`true`** (`gen=5`) | `3/3` |
| **Concurrent reader stale-result window** (from dispatch -> swap) | **`106.311 ms`** (`11` stale polls) | **`81.353 ms`** (`10` stale polls) | **`85.137 ms`** (`9` stale polls) | `N/A (N=3)` |
| Old `iron_ingot` shield returned during concurrent async build? | **`true`** | **`true`** | **`true`** | `3/3` |
| **Post-`reloadResources.join()` stale-result window** | **`88.038 ms`** (`9` stale polls) | **`66.599 ms`** (`9` stale polls) | **`69.152 ms`** (`8` stale polls) | `N/A (N=3)` |
| First poll AFTER `reloadResources` returned old `iron_ingot` shield? | **`true`** (`gen=5`) | **`true`** (`gen=5`) | **`true`** (`gen=5`) | `3/3` |
| Post-swap verification (`copper_ingot` shield, `overridesVanilla=true`, `aria_hbench:probe_recipe` present) | `PASS` | `PASS` | `PASS` | `3/3` |

### 4.2 Datapack Removal Rollback (`gen 6 -> 7`)

| Metric | Probe Run 1 | Probe Run 2 | Probe Run 3 | P95 |
|---|---:|---:|---:|---|
| `server.reloadResources` total server-thread block | `1,270.735 ms` (`GC=4/30ms`) | `1,279.337 ms` (`GC=2/15ms`) | `1,172.616 ms` (`GC=2/16ms`) | `N/A (N=3)` |
| `TagsUpdatedEvent` server-thread bracket (`HIGHEST -> LOWEST`) | `209.977 ms` | `225.450 ms` | `211.185 ms` | `N/A (N=3)` |
| `TagsUpdatedEvent(HIGHEST) -> Aria capture dispatch` | `202.541 ms` | `217.042 ms` | `203.547 ms` | `N/A (N=3)` |
| `OnDatapackSyncEvent` bracket (`HIGHEST -> LOWEST`) | `2.819 ms` | `3.327 ms` | `2.804 ms` | `N/A (N=3)` |
| `GameEventCapture` capture invocations per reload | `1` (dedup OK) | `1` (dedup OK) | `1` (dedup OK) | Invariant |
| `LocalModpackKnowledgeService.lastBuildDurationMs` | `58 ms` | `57 ms` | `56 ms` | `N/A (N=3)` |
| **Concurrent reader stale-result window** (from dispatch -> swap) | **`82.056 ms`** (`12` stale polls) | **`79.294 ms`** (`11` stale polls) | **`80.851 ms`** (`11` stale polls) | `N/A (N=3)` |
| Old `copper_ingot` shield returned during rollback rebuild? | **`true`** | **`true`** | **`true`** | `3/3` |
| **Post-`reloadResources.join()` stale-result window** | **`68.277 ms`** (`10` stale polls) | **`65.570 ms`** (`10` stale polls) | **`69.076 ms`** (`10` stale polls) | `N/A (N=3)` |
| First poll AFTER `reloadResources` returned old `copper_ingot` shield? | **`true`** (`gen=6`) | **`true`** (`gen=6`) | **`true`** (`gen=6`) | `3/3` |
| Post-swap verification (`iron_ingot` restored, `aria_hbench:probe_recipe` gone) | `PASS` | `PASS` | `PASS` | `3/3` |

### Factual Observation on Reload Hitch & Stale-Result Window

1. **Deduplication Works**: `GameEventCapture.onDatapackSync` cleanly skipped duplicate capture on all `6/6` reloads (`ariaCaptureInvocationCount == 1`, `OnDatapackSyncEvent` bracket `2.8–4.0 ms`), avoiding a 2× server-thread spike.
2. **Server-Thread Capture Share**: On this 22-mod server, Aria's synchronous `RuntimeRegistryAndRecipeCapture` on `TagsUpdatedEvent` adds **`~202–217 ms`** to the server thread (**`~16–17%`** of the `~1.17–1.29 s` total reload block). Note: `TagsUpdatedEvent(HIGHEST) -> Aria capture dispatch` includes any other mod listeners running at `HIGHEST..NORMAL` before Aria, though Section 3.1 independently confirmed Aria's isolated `captureOnServerThread` is `178.7–208.8 ms` (`P50 = 188.4 ms`), proving Aria itself accounts for almost all of that `~205 ms` bracket.
3. **Confirmed Stale-Result Window (`6/6` reloads)**: Because `AsyncIndexingKnowledgePort.updateFromCapture` submits `LocalModpackKnowledgeService.updateFromCaptureAsync` WITHOUT calling `invalidate()` first, AND `TagsUpdatedEvent` fires only `~12–18 ms` before `server.reloadResources` completes, **`LocalModpackKnowledgeService` consistently serves old-generation recipes for `79.3–106.3 ms` after capture dispatch (`65.6–88.0 ms` AFTER `server.reloadResources` returns)**! During that window, `findRecipes("minecraft:shield")` returns the stale pre-reload recipe (`iron_ingot` during override load; `copper_ingot` during removal rollback) with `EvidenceStatus.VERIFIED_CURRENT` from the previous snapshot generation until the atomic `AtomicReference<IndexSnapshot>` swap lands. Once the swap lands, the new recipes are immediately consistent and complete.

---

## 5. Probe 2(c): Session / World Switch Cleanup & Invalidation

| Check / Metric | Probe Run 1 | Probe Run 2 | Probe Run 3 | Pooled / Status |
|---|---:|---:|---:|---|
| `SaveScopedInventoryService.onSessionEnded(saveA)` (`66` containers: `4` open verified + `60` historical + `2` unknown) | `18.92 µs` | `21.12 µs` | `17.15 µs` | `N/A (N=3 raw only)` |
| Warm `onSessionEnded` micro-loop (`64` containers, `20` iters/run) | min `9.04`, med `10.365`, max `20.59` µs | min `9.83`, med `11.095`, max `24.66` µs | min `8.57`, med `9.610`, max `77.63` µs | `N=60`: min `8.57`, P50 **`10.365`**, mean `12.022`, P95 **`15.735`**, max `77.630` µs |
| Verified open containers downgraded to `HISTORICAL_OBSERVATION` | `true` (`40` diamonds) | `true` (`40` diamonds) | `true` (`40` diamonds) | `PASS (3/3)` |
| Zero cross-save bleed (`Save A <-> Save B`, containers + items + unsupported systems) | `true` | `true` | `true` | `PASS (3/3)` |
| `LocalModpackKnowledgeService.invalidate("hbench_world_switch")` latency | `17.14 µs` | `14.51 µs` | `15.54 µs` | `N/A (N=3 raw only)` |
| `indexReady` immediately after `invalidate(...)` | `false` | `false` | `false` | `PASS (3/3)` |
| `findRecipes` / `inspectItem` / `findItemUses` after `invalidate(...)` | `UNKNOWN` (`0` results) | `UNKNOWN` (`0` results) | `UNKNOWN` (`0` results) | `PASS (3/3)` — zero stale recipes |
| `resolveTagMembers` after `invalidate(...)` | `0` items | `0` items | `0` items | `PASS (3/3)` |
| Stale generation (`499 < 500`) rejected after `invalidate(...)` | `true` | `true` | `true` | `PASS (3/3)` |
| Clean recovery on next generation (`501`) via `updateFromCaptureAsync` | `true` | `true` | `true` | `PASS (3/3)` |

---

## 6. Probe 2(d): Zero Model Calls on Ordinary Game Events

Wired the live production `McRegistrationHooks.getOrCreateBridgeService()` + `McRegistrationHooks.getCloudConfigPort()` (`NativeRuntimeMode.JAVA_LIVE`) against an ephemeral loopback `127.0.0.1` counting `HttpServer` (with a valid non-secret loopback test token so any unintended model call would hit HTTP rather than short-circuiting on `missing_api_key`).

| Verification Item | Probe Run 1 | Probe Run 2 | Probe Run 3 |
|---|---:|---:|---:|
| Real `PlayerContainerEvent.Open` + `Close` recorded `16` iron ingots | `true` | `true` | `true` |
| Real `BlockEvent.BreakEvent` invalidated destroyed chest | `true` | `true` | `true` |
| Local controls `issueLocalControl(FOLLOW)` & `issueLocalControl(STAY)` | Executed | Executed | Executed |
| Real `server.reloadResources` (`TagsUpdatedEvent` + `OnDatapackSyncEvent`) | `reloadGenDelta = 1` | `reloadGenDelta = 1` | `reloadGenDelta = 1` |
| Real Minecraft server ticks elapsed (`> EVENT_FLUSH_INTERVAL_TICKS=20`) | `25 ticks` | `25 ticks` | `25 ticks` |
| **Outbound HTTP requests during ALL ordinary game events** | **`0`** | **`0`** | **`0`** |
| **Positive control** (1 explicit `bridge.sendMessage("怎么做铁镐？", false)`) | **`1`** (`POST /v1/chat/completions`) | **`1`** (`POST /v1/chat/completions`) | **`1`** (`POST /v1/chat/completions`) |

---

## 7. Explicit Unverified Boundaries (Honest Scope Statement)

These measurements prove behavior **only** inside a headless Linux NeoForge `1.21.1` `GameTestServer` with `22` loaded mods (`2,749` items, `708` tags, `4,947` recipes) and a loopback `127.0.0.1` mock OpenAI endpoint. The following remain **UNVERIFIED** here and require real desktop/instance testing per [`real_modpack_steps.md`](file:///home/wangziyi_google_com/H-Benchmark/output/game/real_modpack_steps.md):

1. **Real Large Modpacks (200–400 mods / 15,000–60,000+ recipes)**: Headless `GameTestServer` only ran 22 mods (`4,947` recipes). Server-thread capture (`~188 ms` & `~176 MB` transient heap at 4,947 recipes) and post-reload stale window (`~66–88 ms` at 4,947 recipes) have **not** been measured on a live 200–400 modpack; scaling on real packs must be measured with Spark + `-Xlog:gc*` on a clean isolated instance.
2. **Client GUI, OpenGL Rendering, Chinese IME & Frame Pacing**: `GameTestServer` is headless (`Dist.DEDICATED_SERVER`); `AriaDialogueScreen`, `AriaSettingsScreen`, Chinese IME candidate positioning, UI scaling, and client frame drops are unverified here.
3. **Live AE2 / Refined Storage / KubeJS / FTB Quests Runtime**: None of those mods were loaded in the 22-mod test set; only static/unit-level unsupported storage classification & synthetic fixture tests cover them so far.
4. **Live Paid Cloud LLM Latency & Answer Quality**: Zero external network or paid API calls were executed.

---

## 8. Deliverable Inventory (`output/game/`)

- `GAME_REPORT.md` — this report
- `real_modpack_steps.md` — clean isolated instance real large modpack (200–400 mods) verification guide (Simplified Chinese + exact JVM/GC/Spark commands & checklists)
- `HBenchmarkPerfProbeGameTests.java` — exact reproducible test-only probe source (`src/gametest/` only, zero production edits)
- `raw_baseline_runs/run{1..3}/{j3_gametest_metrics.json,gametest_report.json,stdout_timing_lines.txt}`
- `raw_probe_runs/probe_run{1..3}.json` & `probe_run{1..3}_stdout_lines.txt`
