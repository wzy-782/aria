# Aria H-Benchmark Summary — Tier `small`

- **Commit SHA**: `30363f3fce92d64a106391eed2f660282293e095`
- **JAR SHA-256**: `61b98f20035018728119a461e74a849bb01781a9bf0841c9b9b6c5ab0bcc9f81`
- **Fixture SHA-256**: `739894f6edcc1e9ade8eb6617470b58246aee6b5664a0d9665a74e8c71d5a31f` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[821855, 821919, 821990, 822076, 822137]` (distinct=`True`), warm JVM PID=`822215`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> serialization_size -> reload_index -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. zero_model_calls_guard runs strictly LAST after reload_index and is reported as a top-level functional guard rather than a latency table row.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`8504` B (ITEM_COUNT), max OpenAI HTTP body=`9389` B (MATERIAL_SHORTFALL) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 217.294 | 232.956 | N/A (raw only, N=5) | 239.628 | 231.248 | 15 (62 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 20.582 | 21.417 | N/A (raw only, N=5) | 21.669 | 21.209 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 0.817 | 0.897 | N/A (raw only, N=5) | 0.932 | 0.889 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 1.045 | 1.206 | N/A (raw only, N=5) | 1.474 | 1.222 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 2.129 | 2.267 | N/A (raw only, N=5) | 2.587 | 2.308 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 4.374 | 4.547 | N/A (raw only, N=5) | 4.832 | 4.599 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 4.342 | 4.515 | N/A (raw only, N=5) | 4.586 | 4.484 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.120 | 0.147 | N/A (raw only, N=5) | 0.161 | 0.143 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.707 | 0.829 | N/A (raw only, N=5) | 0.839 | 0.807 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.072 | 0.084 | N/A (raw only, N=5) | 0.138 | 0.092 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.106 | 0.116 | N/A (raw only, N=5) | 0.141 | 0.119 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.290 | 0.303 | N/A (raw only, N=5) | 0.313 | 0.302 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 2.611 | 2.714 | N/A (raw only, N=5) | 2.805 | 2.708 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 11.934 | 12.422 | N/A (raw only, N=5) | 12.790 | 12.386 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 7.338 | 7.884 | N/A (raw only, N=5) | 8.660 | 7.945 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 1.995 | 2.069 | N/A (raw only, N=5) | 2.194 | 2.070 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.250 | 0.260 | N/A (raw only, N=5) | 0.299 | 0.271 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.085 | 0.094 | N/A (raw only, N=5) | 0.104 | 0.093 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 5.078 | 5.405 | N/A (raw only, N=5) | 5.675 | 5.401 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 11.631 | 11.953 | N/A (raw only, N=5) | 12.120 | 11.915 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 9.524 | 9.706 | N/A (raw only, N=5) | 13.743 | 10.593 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 39.878 | 42.692 | N/A (raw only, N=5) | 43.229 | 42.182 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_129` | 5 | 0 | 41.917 | 45.131 | N/A (raw only, N=5) | 45.428 | 44.556 | 5 (19 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_256` | 5 | 0 | 39.732 | 42.386 | N/A (raw only, N=5) | 43.434 | 42.038 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_1000` | 5 | 0 | 33.023 | 34.706 | N/A (raw only, N=5) | 35.444 | 34.431 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 10.820 | 11.534 | N/A (raw only, N=5) | 11.663 | 11.323 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.carried_unknown` | 5 | 0 | 3.868 | 4.030 | N/A (raw only, N=5) | 4.119 | 4.005 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 1.638 | 1.754 | N/A (raw only, N=5) | 1.812 | 1.727 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 2.598 | 2.704 | N/A (raw only, N=5) | 3.426 | 2.848 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 0.352 | 0.370 | N/A (raw only, N=5) | 0.572 | 0.409 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 7.441 | 8.892 | N/A (raw only, N=5) | 9.106 | 8.624 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 2.828 | 3.150 | N/A (raw only, N=5) | 3.195 | 3.087 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 82.816 | 123.136 | N/A (raw only, N=5) | 129.305 | 116.913 | 1 (4 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 70.591 | 82.744 | N/A (raw only, N=5) | 83.795 | 80.029 | 4 (12 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 61.000 | 62.597 | N/A (raw only, N=5) | 64.352 | 62.693 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 60.957 | 61.507 | N/A (raw only, N=5) | 74.328 | 64.432 | 1 (4 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.701 | 0.963 | N/A (raw only, N=5) | 1.563 | 0.993 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.216 | 0.301 | N/A (raw only, N=5) | 0.319 | 0.275 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.350 | 0.379 | N/A (raw only, N=5) | 0.515 | 0.402 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.431 | 0.448 | N/A (raw only, N=5) | 0.463 | 0.446 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 68.456 | 70.902 | N/A (raw only, N=5) | 74.682 | 71.262 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 137.149 | 141.963 | N/A (raw only, N=5) | 148.191 | 142.029 | 4 (24 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[231.668, 234.695, 239.628, 232.956, 217.294]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[21.449, 21.417, 21.669, 20.582, 20.927]` ms
- `inventory_aggregation.count_concrete` (N=5): `[0.874, 0.897, 0.926, 0.932, 0.817]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[1.206, 1.176, 1.474, 1.045, 1.210]` ms
- `inventory_aggregation.inspect_full` (N=5): `[2.403, 2.129, 2.587, 2.267, 2.153]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[4.374, 4.476, 4.547, 4.832, 4.766]` ms
- `item_lookup.exact_id` (N=5): `[4.515, 4.586, 4.554, 4.342, 4.420]` ms
- `item_lookup.display_name` (N=5): `[0.136, 0.120, 0.147, 0.161, 0.149]` ms
- `item_lookup.tag_65` (N=5): `[0.836, 0.823, 0.707, 0.839, 0.829]` ms
- `item_lookup.tag_129` (N=5): `[0.138, 0.084, 0.075, 0.072, 0.090]` ms
- `item_lookup.tag_256` (N=5): `[0.141, 0.123, 0.106, 0.107, 0.116]` ms
- `item_lookup.tag_1000` (N=5): `[0.313, 0.295, 0.307, 0.303, 0.290]` ms
- `item_uses.iron_ingot` (N=5): `[2.771, 2.638, 2.714, 2.611, 2.805]` ms
- `item_uses.t1000_item_000` (N=5): `[12.193, 12.590, 12.422, 12.790, 11.934]` ms
- `item_uses.t256_item_000` (N=5): `[8.153, 7.884, 7.688, 8.660, 7.338]` ms
- `item_uses.tag_1000` (N=5): `[2.194, 2.005, 1.995, 2.069, 2.088]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.260, 0.250, 0.285, 0.299, 0.259]` ms
- `find_recipes.shield` (N=5): `[0.088, 0.097, 0.085, 0.104, 0.094]` ms
- `find_recipes.out_tag_1000` (N=5): `[5.329, 5.518, 5.405, 5.675, 5.078]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[12.120, 11.859, 12.011, 11.631, 11.953]` ms
- `material_shortfall.shield` (N=5): `[9.654, 13.743, 9.706, 10.336, 9.524]` ms
- `material_shortfall.tag_65` (N=5): `[42.794, 42.692, 43.229, 39.878, 42.318]` ms
- `material_shortfall.tag_129` (N=5): `[41.917, 45.131, 45.295, 45.008, 45.428]` ms
- `material_shortfall.tag_256` (N=5): `[41.770, 42.869, 42.386, 43.434, 39.732]` ms
- `material_shortfall.tag_1000` (N=5): `[34.879, 34.706, 35.444, 33.023, 34.102]` ms
- `material_shortfall.overlap_alloy` (N=5): `[11.534, 11.540, 11.663, 10.820, 11.057]` ms
- `material_shortfall.carried_unknown` (N=5): `[3.868, 4.030, 4.045, 4.119, 3.963]` ms
- `evidence_generation.held_item` (N=5): `[1.651, 1.780, 1.754, 1.638, 1.812]` ms
- `evidence_generation.item_uses` (N=5): `[2.841, 2.704, 2.598, 3.426, 2.672]` ms
- `evidence_generation.crafting_recipe` (N=5): `[0.352, 0.572, 0.370, 0.384, 0.366]` ms
- `evidence_generation.material_shortfall` (N=5): `[8.892, 8.963, 9.106, 7.441, 8.717]` ms
- `evidence_generation.item_count` (N=5): `[2.828, 3.183, 3.195, 3.150, 3.079]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[82.816, 121.117, 128.193, 129.305, 123.136]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[82.744, 79.291, 70.591, 83.795, 83.723]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[62.597, 61.478, 64.352, 64.039, 61.000]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[61.356, 61.507, 74.328, 64.009, 60.957]` ms
- `evidence_generation.chest_contents` (N=5): `[0.701, 1.563, 0.994, 0.963, 0.746]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.216, 0.301, 0.302, 0.319, 0.236]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.356, 0.411, 0.379, 0.515, 0.350]` ms
- `serialization_size.gson_bundle` (N=5): `[0.431, 0.463, 0.451, 0.448, 0.438]` ms
- `serialization_size.openai_http_loopback` (N=5): `[71.700, 74.682, 68.456, 70.572, 70.902]` ms
- `reload_index` (N=5): `[137.149, 141.963, 143.559, 139.282, 148.191]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 15 | 3 | 98.875 | 102.483 | 116.667 | 123.110 | 104.595 | 6 (35 ms) | `PASS` |
| `reload_index` | 15 | 3 | 98.768 | 99.316 | 104.880 | 105.938 | 100.955 | 6 (35 ms) | `PASS` |
| `item_lookup.exact_id` | 100 | 50 | 0.570 | 0.589 | 0.619 | 0.810 | 0.592 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 100 | 50 | 0.003 | 0.004 | 0.024 | 0.080 | 0.007 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 100 | 50 | 0.004 | 0.005 | 0.017 | 0.050 | 0.007 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 100 | 50 | 0.005 | 0.006 | 0.022 | 0.218 | 0.010 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 100 | 50 | 0.009 | 0.009 | 0.010 | 0.021 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 100 | 50 | 0.032 | 0.033 | 0.052 | 0.085 | 0.036 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 100 | 50 | 0.587 | 0.742 | 0.935 | 0.955 | 0.735 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 100 | 50 | 3.765 | 3.849 | 3.942 | 7.291 | 3.921 | 2 (6 ms) | `PASS` |
| `item_uses.t256_item_000` | 100 | 50 | 3.767 | 3.818 | 3.893 | 6.820 | 3.880 | 2 (5 ms) | `PASS` |
| `item_uses.tag_1000` | 30 | 5 | 0.306 | 0.362 | 0.414 | 0.493 | 0.355 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 100 | 50 | 0.021 | 0.022 | 0.026 | 0.040 | 0.023 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 100 | 50 | 0.016 | 0.016 | 0.028 | 0.217 | 0.021 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 100 | 50 | 2.963 | 2.995 | 3.060 | 5.681 | 3.031 | 1 (2 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 100 | 50 | 0.166 | 0.205 | 0.290 | 0.556 | 0.219 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 100 | 50 | 2.463 | 2.587 | 3.142 | 5.593 | 2.714 | 2 (5 ms) | `PASS` |
| `material_shortfall.tag_65` | 20 | 5 | 18.312 | 18.511 | 21.366 | 21.727 | 18.987 | 3 (8 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_129` | 20 | 5 | 18.277 | 18.413 | 20.171 | 20.887 | 18.676 | 2 (4 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_256` | 20 | 5 | 18.269 | 18.349 | 19.974 | 20.121 | 18.525 | 2 (3 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_1000` | 20 | 5 | 18.296 | 18.365 | 19.960 | 20.064 | 18.551 | 2 (3 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.overlap_alloy` | 100 | 50 | 8.009 | 8.057 | 8.257 | 9.398 | 8.120 | 5 (6 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.carried_unknown` | 100 | 50 | 1.853 | 1.937 | 2.054 | 3.333 | 1.958 | 1 (1 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 30 | 5 | 0.257 | 0.293 | 0.379 | 0.432 | 0.302 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 100 | 50 | 0.030 | 0.032 | 0.043 | 0.153 | 0.035 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 100 | 50 | 0.230 | 0.246 | 0.264 | 0.278 | 0.245 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 100 | 50 | 0.236 | 0.252 | 0.290 | 0.520 | 0.258 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 100 | 50 | 0.770 | 0.791 | 0.856 | 2.503 | 0.816 | 1 (2 ms) | `PASS` |
| `evidence_generation.held_item` | 100 | 50 | 0.122 | 0.153 | 0.284 | 0.347 | 0.169 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 100 | 50 | 1.235 | 1.268 | 1.336 | 2.731 | 1.295 | 1 (1 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 100 | 50 | 0.089 | 0.093 | 0.116 | 0.136 | 0.096 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 100 | 50 | 3.183 | 3.228 | 3.263 | 4.690 | 3.245 | 1 (1 ms) | `PASS` |
| `evidence_generation.item_count` | 100 | 50 | 1.665 | 1.690 | 1.713 | 3.081 | 1.707 | 1 (1 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 20 | 5 | 65.407 | 65.594 | 67.107 | 67.431 | 66.091 | 7 (9 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_129` | 20 | 5 | 65.487 | 65.647 | 67.018 | 67.029 | 66.048 | 7 (8 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_256` | 20 | 5 | 65.429 | 65.551 | 66.592 | 66.674 | 65.866 | 7 (6 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_1000` | 20 | 5 | 65.469 | 65.610 | 66.712 | 66.727 | 65.923 | 7 (6 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.chest_contents` | 100 | 50 | 0.047 | 0.051 | 0.076 | 0.122 | 0.056 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 100 | 50 | 0.040 | 0.044 | 0.061 | 0.075 | 0.047 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 100 | 50 | 0.055 | 0.058 | 0.086 | 0.242 | 0.064 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 30 | 5 | 0.060 | 0.067 | 0.381 | 0.410 | 0.120 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | 5 | 5.837 | 6.961 | 7.080 | 7.128 | 6.852 | 0 (0 ms) | `PASS` |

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

