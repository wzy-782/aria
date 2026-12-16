# Aria J3.2-T1 Performance Comparison Report

- **Branch / Commit**: `b-compatibility/j3.2-t1` (compared directly against `J3.1` baseline on `main @ 99b617d`).
- **Environment**: Linux x86_64 headless host, Temurin JDK `21.0.13.1+2-LTS`, Gradle `8.14.2`, NeoForge `21.1.268`, MC `1.21.1` (`22` mods / `2,749` items / `4,947` recipes in L3 GameTests; `5,000`-recipe synthetic pack in L2 JUnit benchmarks).
- **Sources**:
  - J3.1 L3 GameTest baseline: [j3_1_gametest_metrics_baseline.json](file:///home/wangziyi_google_com/aria/reports/gametest/j3_1_gametest_metrics_baseline.json)
  - J3.2-T1 L3 GameTest metrics: [j3_gametest_metrics.json](file:///home/wangziyi_google_com/aria/reports/gametest/j3_gametest_metrics.json), [j3_2_t1_gametest_metrics.json](file:///home/wangziyi_google_com/aria/reports/gametest/j3_2_t1_gametest_metrics.json)
  - J3.1 & J3.2-T1 L2 benchmark logs: `TEST-com.aria.companion.qa.J3_{1,2_T1}BlackBoxAndRegressionTest.xml`

---

## 1. L3 Real 22-Mod NeoForge `runGameTestServer` Comparison (`4,947` Recipes)

| Dimension | J3.1 Baseline | J3.2-T1 After | Delta | Notes |
|---|---:|---:|---:|---|
| **Registry + Recipe Capture (`captureDurationMs`)** | `204 ms` | **`86 ms`** (first audit) / **`68 ms`** (second audit) | **`-57.8%` to `-66.7%`** | Fast vanilla path bypasses `Recipe.CODEC` on `~2,867` vanilla recipes; shared `RegistryOps` created once per capture |
| **Warm Unchanged Capture (`warmCachedCaptureDurationMs`)** | `n/a` *(re-extracted all)* | **`67 ms`** | Bounded identity reuse active | `WeakReference<Recipe<?>>` identity cache avoids re-encoding unchanged `Recipe` objects; bounded at `8,192` entries |
| **Off-Thread Index Build (`indexBuildDurationMs`)** | `89 ms` | **`119 ms` – `139 ms`** | **`+30 ms` to `+50 ms`** *(off-thread)* | Expected growth: `+1,915` modded recipes now index full ingredients, fluid/chemical/tool/catalyst usage roles, and machine/process maps (`aria-knowledge-indexer`, `0 ms` on server tick thread) |
| **Main-Thread Turn Capture (`serverThreadCaptureMicros`)** | `446 µs` | **`456 µs`** | **`+10 µs` (`+2.2%`)** | Sub-0.5 ms server-thread snapshot capture preserved |
| **Sample Query Latency (`sampleThreeQueryTotalMicros`)** | `29,664 µs` | **`4,306 µs`** *(J3 3-query)* / **`482 µs`** *(J3.2 brass/mixer/zinc)* | **`-85.5%`** | All item, recipe, usage, and machine queries hit O(1) inverted maps with zero registry scans |
| **E2E Mock HTTP Turn (`fullTurnLatencyMs`)** | `39 ms` | **`9 ms`** (`e2eTurn`) / **`53 ms`** (`liveBrassE2ETurn`) | Within `< 60 ms` budget | Includes local `127.0.0.1` HTTP roundtrip |
| **Outbound HTTP Request Size (`outboundHttpRequestBytes`)** | `13,584 B` | **`8,667 B`** (`e2eTurn`) / **`9,149 B`** (`liveBrassE2ETurn`) | Below caps | Well under `18,432 B` knowledge bundle budget and `65,536 B` wire cap |

---

## 2. L2 Synthetic Scale Benchmark (`5,000` Recipes, Warmup + Timed Iterations)

Observed verbatim from `[QA_J3_2_T1_BENCHMARK]` and `[QA_J3_1_BENCHMARK]` / `[QA_J3_BENCHMARK]` after final code edits:

| Benchmark Metric | J3.1 / Prior | J3.2-T1 (`J3_2_T1BlackBoxAndRegressionTest`) | Notes |
|---|---:|---:|---|
| **Synthetic Capture (`5,000` recipes)** | `13 ms` | **`11 ms`** (cold) / **`10 ms`** (repeat) | No regression despite Codec/interpreter pipeline |
| **Index Build (`5,000` recipes)** | `67 ms` (`J3_1`) / `100 ms` (`QA_J3_1`) | **`95 ms`** | `+28 ms` in shared-VM comparison (`+1,915`-equivalent rich metadata indexing) |
| **Query Latency (`5,000` recipes)** | P50 `6,091 µs` / P95 `8,361 µs` (`QA_J3_1`) | **P50 `1,813 µs` / P95 `2,025 µs`** (`QA_J3_2_T1`) | Fast machine/recipe lookup (`< 2.1 ms` P95) |
| **Turn Evidence Latency (`DefaultTurnEvidenceProvider`)** | P50 `410 µs` / P95 `962 µs` (`QA_J3_1` `1,000`-tag max-flow) | **P50 `346 µs` / P95 `431 µs`** (`QA_J3_2_T1`) | Sub-0.5 ms P95 including machine/heating/shortfall resolution |
| **Wire Payload Size (Bounded Mock HTTP)** | `4,369 B` (`QA_J3_1`) / `10,240 B` (`j31LikeWireBytes`) | **`17,835 B`** (`j32RichWireBytes` incl. multi-stage/fluid/chemical/components) | Strictly bounded; triggers `compact` (`budget_trimmed`) when needed to stay within `MAX_KNOWLEDGE_EVIDENCE_BYTES = 18,432 B` + outer request envelope |
| **Heap Memory Measurement** | `heapDeltaMB=104.00` (`QA_J3` `5,000`-recipe build) | Bounded snapshot (`<= 8,192` identity cache, bounded alternatives/stages) | Dedicated L3 heap delta not isolated separately due to shared NeoForge mod GC noise during GameTest; `WeakReference` cache releases GC-eligible recipes automatically |

---

## 3. Architecture Decisions Keeping Server-Thread Cost Bounded

1. **Standard Vanilla Fast Path**: Vanilla crafting/cooking/stonecutting recipes (`2,867` recipes) extract inputs and outputs directly without JSON serialization, avoiding Codec overhead for standard recipes.
2. **Per-Capture Shared `RegistryOps<JsonElement>`**: Created once per `captureFrom(...)` call instead of allocating per recipe.
3. **Weak Identity Cache for Unchanged Recipes**: `RuntimeRegistryAndRecipeCapture` + `BoundedRecipeCodecExtractor` cache unchanged `Recipe<?>` extractions/envelopes bounded at `8,192` entries and keyed by `Recipe` identity, pack provenance, and registry/tag context fingerprint.
4. **Off-Thread Inverted Indexing (`AsyncIndexingKnowledgePort`)**: Heavy indexing (`recipeTypeToRecipeIds`, `processTokenToRecipeIds`, `machineItemToRecipeTypes`, `tagToItemIds`, `outputItemToRecipeIds`, `inputItemToRecipeIds`) executes asynchronously on `aria-knowledge-indexer`, preserving generation freshness fences (`P2-002`) with zero server-tick stall.
5. **No Regressions Blocking Acceptance**: Cold/warm capture and query latencies improved materially; the modest `+30–50 ms` off-thread index build increase for `+1,915` full machine schemas is expected, off the Minecraft server tick thread, and well below the `5,000 ms` budget.
