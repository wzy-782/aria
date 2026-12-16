# Aria H-Benchmark Summary — Tier `pilot`

- **Commit SHA**: `30363f3fce92d64a106391eed2f660282293e095`
- **JAR SHA-256**: `61b98f20035018728119a461e74a849bb01781a9bf0841c9b9b6c5ab0bcc9f81`
- **Fixture SHA-256**: `1f6f67771d4107c883d3b0e8a4bdf1b0922f0d20e5f7298672d6838e3b4b2170` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[819634, 819791, 819983, 820194, 820257]` (distinct=`True`), warm JVM PID=`820457`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> serialization_size -> reload_index -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. zero_model_calls_guard runs strictly LAST after reload_index and is reported as a top-level functional guard rather than a latency table row.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`8163` B (ITEM_COUNT), max OpenAI HTTP body=`9389` B (MATERIAL_SHORTFALL) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 93.563 | 96.579 | N/A (raw only, N=5) | 99.195 | 96.640 | 5 (15 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 16.150 | 16.331 | N/A (raw only, N=5) | 16.618 | 16.396 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 0.508 | 0.540 | N/A (raw only, N=5) | 0.751 | 0.575 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 0.875 | 0.960 | N/A (raw only, N=5) | 1.018 | 0.953 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 0.580 | 0.641 | N/A (raw only, N=5) | 0.726 | 0.648 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 2.045 | 2.235 | N/A (raw only, N=5) | 2.389 | 2.201 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 2.452 | 2.584 | N/A (raw only, N=5) | 2.782 | 2.614 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.089 | 0.095 | N/A (raw only, N=5) | 0.106 | 0.095 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.642 | 0.734 | N/A (raw only, N=5) | 0.822 | 0.727 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.075 | 0.093 | N/A (raw only, N=5) | 0.115 | 0.097 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.106 | 0.127 | N/A (raw only, N=5) | 0.172 | 0.134 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.310 | 0.327 | N/A (raw only, N=5) | 0.386 | 0.340 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 0.998 | 1.031 | N/A (raw only, N=5) | 4.561 | 1.738 | 1 (3 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 12.519 | 14.348 | N/A (raw only, N=5) | 15.104 | 13.972 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 7.388 | 9.603 | N/A (raw only, N=5) | 9.956 | 8.831 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 0.950 | 1.209 | N/A (raw only, N=5) | 1.221 | 1.157 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.238 | 0.257 | N/A (raw only, N=5) | 0.303 | 0.269 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.096 | 0.117 | N/A (raw only, N=5) | 0.143 | 0.116 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 5.196 | 7.379 | N/A (raw only, N=5) | 7.542 | 6.553 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 10.945 | 11.018 | N/A (raw only, N=5) | 11.806 | 11.263 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 5.339 | 5.820 | N/A (raw only, N=5) | 6.375 | 5.798 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 23.174 | 24.119 | N/A (raw only, N=5) | 25.047 | 24.213 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_129` | 5 | 0 | 18.853 | 19.943 | N/A (raw only, N=5) | 20.405 | 19.807 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_256` | 5 | 0 | 19.282 | 19.431 | N/A (raw only, N=5) | 19.733 | 19.489 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_1000` | 5 | 0 | 19.202 | 19.433 | N/A (raw only, N=5) | 19.520 | 19.404 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 10.496 | 10.595 | N/A (raw only, N=5) | 10.759 | 10.621 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.carried_unknown` | 5 | 0 | 1.568 | 1.588 | N/A (raw only, N=5) | 1.981 | 1.692 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 1.806 | 1.824 | N/A (raw only, N=5) | 2.046 | 1.868 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 0.914 | 0.930 | N/A (raw only, N=5) | 1.235 | 1.009 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 0.400 | 0.449 | N/A (raw only, N=5) | 0.485 | 0.443 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 3.355 | 3.663 | N/A (raw only, N=5) | 4.150 | 3.680 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 1.175 | 1.215 | N/A (raw only, N=5) | 1.321 | 1.248 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 34.520 | 35.000 | N/A (raw only, N=5) | 43.501 | 38.025 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 30.297 | 30.652 | N/A (raw only, N=5) | 33.673 | 31.660 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 24.849 | 25.401 | N/A (raw only, N=5) | 28.806 | 26.554 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 23.964 | 26.110 | N/A (raw only, N=5) | 27.765 | 26.256 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.812 | 0.869 | N/A (raw only, N=5) | 0.890 | 0.861 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.245 | 0.255 | N/A (raw only, N=5) | 0.267 | 0.255 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.354 | 0.368 | N/A (raw only, N=5) | 0.368 | 0.364 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.450 | 0.458 | N/A (raw only, N=5) | 0.467 | 0.459 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 62.679 | 63.311 | N/A (raw only, N=5) | 64.834 | 63.488 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 48.001 | 53.248 | N/A (raw only, N=5) | 55.244 | 52.604 | 0 (0 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[99.195, 95.064, 96.579, 93.563, 98.797]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[16.577, 16.618, 16.150, 16.331, 16.304]` ms
- `inventory_aggregation.count_concrete` (N=5): `[0.540, 0.508, 0.751, 0.528, 0.545]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[0.910, 0.875, 0.960, 1.002, 1.018]` ms
- `inventory_aggregation.inspect_full` (N=5): `[0.641, 0.580, 0.726, 0.701, 0.594]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[2.235, 2.389, 2.092, 2.045, 2.243]` ms
- `item_lookup.exact_id` (N=5): `[2.452, 2.579, 2.584, 2.782, 2.674]` ms
- `item_lookup.display_name` (N=5): `[0.106, 0.095, 0.089, 0.095, 0.091]` ms
- `item_lookup.tag_65` (N=5): `[0.691, 0.642, 0.734, 0.746, 0.822]` ms
- `item_lookup.tag_129` (N=5): `[0.112, 0.075, 0.087, 0.115, 0.093]` ms
- `item_lookup.tag_256` (N=5): `[0.172, 0.106, 0.124, 0.143, 0.127]` ms
- `item_lookup.tag_1000` (N=5): `[0.357, 0.327, 0.320, 0.310, 0.386]` ms
- `item_uses.iron_ingot` (N=5): `[1.071, 4.561, 0.998, 1.026, 1.031]` ms
- `item_uses.t1000_item_000` (N=5): `[12.519, 15.104, 14.348, 14.421, 13.468]` ms
- `item_uses.t256_item_000` (N=5): `[7.388, 9.956, 9.647, 9.603, 7.560]` ms
- `item_uses.tag_1000` (N=5): `[1.221, 1.188, 0.950, 1.209, 1.217]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.238, 0.303, 0.253, 0.294, 0.257]` ms
- `find_recipes.shield` (N=5): `[0.143, 0.096, 0.123, 0.117, 0.100]` ms
- `find_recipes.out_tag_1000` (N=5): `[5.196, 7.441, 7.542, 7.379, 5.208]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[11.016, 11.018, 11.533, 10.945, 11.806]` ms
- `material_shortfall.shield` (N=5): `[6.375, 5.380, 5.820, 5.339, 6.076]` ms
- `material_shortfall.tag_65` (N=5): `[24.883, 24.119, 23.846, 23.174, 25.047]` ms
- `material_shortfall.tag_129` (N=5): `[19.468, 18.853, 19.943, 20.405, 20.365]` ms
- `material_shortfall.tag_256` (N=5): `[19.282, 19.411, 19.733, 19.586, 19.431]` ms
- `material_shortfall.tag_1000` (N=5): `[19.405, 19.202, 19.459, 19.520, 19.433]` ms
- `material_shortfall.overlap_alloy` (N=5): `[10.701, 10.595, 10.496, 10.556, 10.759]` ms
- `material_shortfall.carried_unknown` (N=5): `[1.751, 1.981, 1.570, 1.588, 1.568]` ms
- `evidence_generation.held_item` (N=5): `[2.046, 1.806, 1.824, 1.821, 1.843]` ms
- `evidence_generation.item_uses` (N=5): `[0.930, 0.914, 0.924, 1.045, 1.235]` ms
- `evidence_generation.crafting_recipe` (N=5): `[0.429, 0.452, 0.485, 0.449, 0.400]` ms
- `evidence_generation.material_shortfall` (N=5): `[3.355, 4.150, 3.663, 3.815, 3.419]` ms
- `evidence_generation.item_count` (N=5): `[1.319, 1.321, 1.175, 1.215, 1.208]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[42.572, 43.501, 34.520, 34.533, 35.000]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[33.673, 33.218, 30.652, 30.456, 30.297]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[28.806, 28.425, 25.287, 25.401, 24.849]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[27.765, 27.434, 26.110, 26.006, 23.964]` ms
- `evidence_generation.chest_contents` (N=5): `[0.869, 0.890, 0.812, 0.858, 0.875]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.261, 0.245, 0.267, 0.245, 0.255]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.363, 0.368, 0.368, 0.354, 0.368]` ms
- `serialization_size.gson_bundle` (N=5): `[0.450, 0.467, 0.464, 0.453, 0.458]` ms
- `serialization_size.openai_http_loopback` (N=5): `[63.318, 63.298, 62.679, 64.834, 63.311]` ms
- `reload_index` (N=5): `[48.001, 53.248, 53.486, 53.041, 55.244]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 15 | 3 | 27.521 | 33.000 | 41.729 | 41.848 | 33.618 | 1 (4 ms) | `PASS` |
| `reload_index` | 15 | 3 | 27.028 | 27.251 | 28.251 | 28.563 | 27.382 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 100 | 50 | 0.070 | 0.076 | 0.108 | 0.200 | 0.081 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 100 | 50 | 0.003 | 0.004 | 0.014 | 0.033 | 0.005 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 100 | 50 | 0.005 | 0.005 | 0.009 | 0.094 | 0.007 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 100 | 50 | 0.007 | 0.007 | 0.018 | 0.039 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 100 | 50 | 0.009 | 0.009 | 0.010 | 0.021 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 100 | 50 | 0.038 | 0.039 | 0.055 | 0.086 | 0.041 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 100 | 50 | 0.105 | 0.115 | 0.136 | 0.208 | 0.119 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 100 | 50 | 3.438 | 3.483 | 3.657 | 5.471 | 3.536 | 2 (4 ms) | `PASS` |
| `item_uses.t256_item_000` | 100 | 50 | 3.387 | 3.415 | 3.475 | 5.844 | 3.467 | 2 (4 ms) | `PASS` |
| `item_uses.tag_1000` | 30 | 5 | 0.168 | 0.171 | 0.231 | 0.263 | 0.180 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 100 | 50 | 0.021 | 0.022 | 0.026 | 0.037 | 0.023 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 100 | 50 | 0.016 | 0.016 | 0.026 | 0.082 | 0.018 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 100 | 50 | 2.992 | 3.019 | 3.076 | 4.651 | 3.042 | 1 (1 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 100 | 50 | 0.145 | 0.184 | 0.252 | 0.502 | 0.190 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 100 | 50 | 1.011 | 1.093 | 1.238 | 1.419 | 1.101 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 20 | 5 | 9.925 | 10.042 | 11.546 | 11.748 | 10.273 | 1 (2 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_129` | 20 | 5 | 9.967 | 10.037 | 10.195 | 11.817 | 10.125 | 1 (2 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_256` | 20 | 5 | 9.949 | 10.001 | 10.205 | 11.771 | 10.100 | 1 (2 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_1000` | 20 | 5 | 9.928 | 9.987 | 10.210 | 11.910 | 10.090 | 1 (1 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.overlap_alloy` | 100 | 50 | 6.975 | 7.009 | 7.060 | 8.455 | 7.066 | 4 (5 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.carried_unknown` | 100 | 50 | 0.629 | 0.653 | 1.060 | 2.390 | 0.734 | 1 (1 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 30 | 5 | 0.121 | 0.130 | 0.191 | 0.239 | 0.143 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 100 | 50 | 0.045 | 0.048 | 0.065 | 0.126 | 0.052 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 100 | 50 | 0.197 | 0.213 | 0.229 | 0.242 | 0.213 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 100 | 50 | 0.053 | 0.063 | 0.114 | 0.151 | 0.073 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 100 | 50 | 0.217 | 0.224 | 0.240 | 1.696 | 0.241 | 1 (1 ms) | `PASS` |
| `evidence_generation.held_item` | 100 | 50 | 0.124 | 0.150 | 0.207 | 0.234 | 0.157 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 100 | 50 | 0.219 | 0.228 | 0.253 | 0.320 | 0.233 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 100 | 50 | 0.095 | 0.101 | 0.120 | 0.139 | 0.103 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 100 | 50 | 1.029 | 1.045 | 1.096 | 2.629 | 1.068 | 1 (2 ms) | `PASS` |
| `evidence_generation.item_count` | 100 | 50 | 0.406 | 0.426 | 0.466 | 0.669 | 0.430 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 20 | 5 | 19.269 | 19.445 | 20.650 | 20.665 | 19.550 | 2 (2 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_129` | 20 | 5 | 19.234 | 19.310 | 20.491 | 20.522 | 19.432 | 2 (2 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_256` | 20 | 5 | 19.308 | 19.439 | 20.601 | 20.612 | 19.545 | 2 (2 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_1000` | 20 | 5 | 19.280 | 19.344 | 20.525 | 20.582 | 19.465 | 2 (3 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.chest_contents` | 100 | 50 | 0.050 | 0.054 | 0.079 | 0.106 | 0.058 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 100 | 50 | 0.040 | 0.044 | 0.062 | 0.105 | 0.047 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 100 | 50 | 0.055 | 0.059 | 0.076 | 0.216 | 0.063 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 30 | 5 | 0.060 | 0.066 | 0.367 | 0.378 | 0.116 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | 5 | 5.975 | 6.949 | 7.061 | 7.093 | 6.857 | 0 (0 ms) | `PASS` |

## Boundary & Functional Gap Observations

- `resolveTagMembers_65`: status=`PASS` — `{"tag": "bench:tag_65", "true_member_count": 65, "resolveTagMembers_requested": 65, "resolveTagMembers_returned": 65, "status": "PASS"}`
- `resolveTagMembers_129`: status=`BASELINE_GAP_OBSERVED` — `{"tag": "bench:tag_129", "true_member_count": 129, "resolveTagMembers_requested": 129, "resolveTagMembers_returned": 128, "status": "BASELINE_GAP_OBSERVED", "note": "LocalModpackKnowledgeService.resolveTagMembers capped at 128 (HARD_MAX_TAG_MEMBERS=128) for 129-member tag"}`
- `resolveTagMembers_256`: status=`BASELINE_GAP_OBSERVED` — `{"tag": "bench:tag_256", "true_member_count": 256, "resolveTagMembers_requested": 256, "resolveTagMembers_returned": 128, "status": "BASELINE_GAP_OBSERVED", "note": "LocalModpackKnowledgeService.resolveTagMembers capped at 128 (HARD_MAX_TAG_MEMBERS=128) for 256-member tag"}`
- `resolveTagMembers_1000`: status=`BASELINE_GAP_OBSERVED` — `{"tag": "bench:tag_1000", "true_member_count": 1000, "resolveTagMembers_requested": 1000, "resolveTagMembers_returned": 128, "status": "BASELINE_GAP_OBSERVED", "note": "LocalModpackKnowledgeService.resolveTagMembers capped at 128 (HARD_MAX_TAG_MEMBERS=128) for 1000-member tag"}`
- `material_shortfall.tag_65`: status=`BASELINE_GAP_OBSERVED` — `{"recipe_id": "bench:recipe_tag_65", "output_item": "bench:out_tag_65", "required_tag": "#bench:tag_65", "required_count": 4, "true_expected_carried": 5, "true_expected_missing": 0, "actual_carried": 0, "actual_missing": 4, "actual_accessible": 2, "status": "BASELINE_GAP_OBSERVED", "gap_reason": "Tail tag member truncated by resolveTagMembers cap (DefaultTurnEvidenceProvider=64 / LocalModpackKnowledgeService=128)"}`
- `material_shortfall.tag_129`: status=`BASELINE_GAP_OBSERVED` — `{"recipe_id": "bench:recipe_tag_129", "output_item": "bench:out_tag_129", "required_tag": "#bench:tag_129", "required_count": 4, "true_expected_carried": 5, "true_expected_missing": 0, "actual_carried": 0, "actual_missing": 4, "actual_accessible": 0, "status": "BASELINE_GAP_OBSERVED", "gap_reason": "Tail tag member truncated by resolveTagMembers cap (DefaultTurnEvidenceProvider=64 / LocalModpackKnowledgeService=128)"}`
- `material_shortfall.tag_256`: status=`BASELINE_GAP_OBSERVED` — `{"recipe_id": "bench:recipe_tag_256", "output_item": "bench:out_tag_256", "required_tag": "#bench:tag_256", "required_count": 4, "true_expected_carried": 5, "true_expected_missing": 0, "actual_carried": 0, "actual_missing": 4, "actual_accessible": 0, "status": "BASELINE_GAP_OBSERVED", "gap_reason": "Tail tag member truncated by resolveTagMembers cap (DefaultTurnEvidenceProvider=64 / LocalModpackKnowledgeService=128)"}`
- `material_shortfall.tag_1000`: status=`BASELINE_GAP_OBSERVED` — `{"recipe_id": "bench:recipe_tag_1000", "output_item": "bench:out_tag_1000", "required_tag": "#bench:tag_1000", "required_count": 4, "true_expected_carried": 5, "true_expected_missing": 0, "actual_carried": 0, "actual_missing": 4, "actual_accessible": 0, "status": "BASELINE_GAP_OBSERVED", "gap_reason": "Tail tag member truncated by resolveTagMembers cap (DefaultTurnEvidenceProvider=64 / LocalModpackKnowledgeService=128)"}`
- `material_shortfall.overlap_alloy`: status=`BASELINE_GAP_OBSERVED` — `{"recipe_id": "bench:recipe_overlap_alloy", "output_item": "bench:overlap_alloy_plate", "slot1_key": "minecraft:iron_ingot", "slot1_required": 2, "slot1_actual_carried": 3, "slot1_actual_missing": 0, "slot2_key": "#bench:overlap_ingots", "slot2_required": 3, "slot2_actual_carried": 3, "slot2_actual_missing": 0, "carried_iron_pool": 3, "true_combined_required": 5, "true_expected_combined_missing": 2, "actual_sum_missing": 0, "status": "BASELINE_GAP_OBSERVED", "gap_reason": "Independent slot evaluation double-counted carried minecraft:iron_ingot across concrete & #bench:overlap_ingots slots"}`
- `evidence_generation.item_count_tag_65`: status=`BASELINE_GAP_OBSERVED` — `{"tag": "#bench:tag_65", "true_expected_carried": 5, "actual_carried": 0, "actual_accessible": 2, "actual_historical": 0, "status": "BASELINE_GAP_OBSERVED", "gap_reason": "DefaultTurnEvidenceProvider.resolveItemCount calls resolveTagMembers(normTag, 64), truncating tail member"}`
- `evidence_generation.item_count_tag_129`: status=`BASELINE_GAP_OBSERVED` — `{"tag": "#bench:tag_129", "true_expected_carried": 5, "actual_carried": 0, "actual_accessible": 0, "actual_historical": 0, "status": "BASELINE_GAP_OBSERVED", "gap_reason": "DefaultTurnEvidenceProvider.resolveItemCount calls resolveTagMembers(normTag, 64), truncating tail member"}`
- `evidence_generation.item_count_tag_256`: status=`BASELINE_GAP_OBSERVED` — `{"tag": "#bench:tag_256", "true_expected_carried": 5, "actual_carried": 0, "actual_accessible": 0, "actual_historical": 0, "status": "BASELINE_GAP_OBSERVED", "gap_reason": "DefaultTurnEvidenceProvider.resolveItemCount calls resolveTagMembers(normTag, 64), truncating tail member"}`
- `evidence_generation.item_count_tag_1000`: status=`BASELINE_GAP_OBSERVED` — `{"tag": "#bench:tag_1000", "true_expected_carried": 5, "actual_carried": 0, "actual_accessible": 0, "actual_historical": 0, "status": "BASELINE_GAP_OBSERVED", "gap_reason": "DefaultTurnEvidenceProvider.resolveItemCount calls resolveTagMembers(normTag, 64), truncating tail member"}`

