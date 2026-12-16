# Aria H-Benchmark Summary — Tier `medium`

- **Commit SHA**: `30363f3fce92d64a106391eed2f660282293e095`
- **JAR SHA-256**: `61b98f20035018728119a461e74a849bb01781a9bf0841c9b9b6c5ab0bcc9f81`
- **Fixture SHA-256**: `09597817836e946559a91e5cef9c7a53d6d548f4fcc8bffbe33ecede12604739` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[823260, 823558, 824267, 826040, 826708]` (distinct=`True`), warm JVM PID=`827340`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> serialization_size -> reload_index -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. zero_model_calls_guard runs strictly LAST after reload_index and is reported as a top-level functional guard rather than a latency table row.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`8505` B (ITEM_COUNT), max OpenAI HTTP body=`9389` B (MATERIAL_SHORTFALL) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 687.704 | 694.367 | N/A (raw only, N=5) | 751.610 | 710.243 | 15 (140 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 29.733 | 30.448 | N/A (raw only, N=5) | 30.883 | 30.362 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 2.081 | 2.236 | N/A (raw only, N=5) | 2.445 | 2.248 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 2.478 | 2.609 | N/A (raw only, N=5) | 2.877 | 2.622 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 6.594 | 6.750 | N/A (raw only, N=5) | 6.858 | 6.720 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 10.305 | 10.510 | N/A (raw only, N=5) | 12.569 | 11.006 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 9.457 | 9.637 | N/A (raw only, N=5) | 11.200 | 9.921 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.126 | 0.140 | N/A (raw only, N=5) | 0.152 | 0.139 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.778 | 0.809 | N/A (raw only, N=5) | 0.834 | 0.811 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.067 | 0.070 | N/A (raw only, N=5) | 0.101 | 0.079 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.101 | 0.103 | N/A (raw only, N=5) | 0.169 | 0.119 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.253 | 0.259 | N/A (raw only, N=5) | 0.349 | 0.277 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 5.966 | 6.167 | N/A (raw only, N=5) | 7.002 | 6.343 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 16.108 | 16.809 | N/A (raw only, N=5) | 18.495 | 17.151 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 10.629 | 11.166 | N/A (raw only, N=5) | 11.661 | 11.076 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 5.402 | 5.412 | N/A (raw only, N=5) | 5.792 | 5.517 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.260 | 0.271 | N/A (raw only, N=5) | 0.279 | 0.270 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.082 | 0.085 | N/A (raw only, N=5) | 0.109 | 0.094 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 5.015 | 5.152 | N/A (raw only, N=5) | 5.345 | 5.178 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 12.379 | 13.306 | N/A (raw only, N=5) | 19.914 | 14.309 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 21.251 | 24.220 | N/A (raw only, N=5) | 25.460 | 23.467 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 126.741 | 130.183 | N/A (raw only, N=5) | 131.668 | 129.482 | 5 (39 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_129` | 5 | 0 | 78.769 | 79.702 | N/A (raw only, N=5) | 80.103 | 79.507 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_256` | 5 | 0 | 80.231 | 83.575 | N/A (raw only, N=5) | 84.298 | 82.769 | 4 (13 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_1000` | 5 | 0 | 75.784 | 77.615 | N/A (raw only, N=5) | 83.079 | 78.404 | 1 (3 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 18.430 | 19.035 | N/A (raw only, N=5) | 20.456 | 19.170 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.carried_unknown` | 5 | 0 | 14.762 | 15.031 | N/A (raw only, N=5) | 16.986 | 15.661 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 1.909 | 2.077 | N/A (raw only, N=5) | 2.485 | 2.187 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 9.999 | 10.499 | N/A (raw only, N=5) | 12.211 | 10.912 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 0.607 | 0.625 | N/A (raw only, N=5) | 1.204 | 0.849 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 26.569 | 27.448 | N/A (raw only, N=5) | 29.787 | 27.879 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 12.560 | 14.551 | N/A (raw only, N=5) | 14.806 | 13.843 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 281.829 | 284.426 | N/A (raw only, N=5) | 317.786 | 295.409 | 5 (21 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 262.103 | 268.422 | N/A (raw only, N=5) | 300.669 | 275.802 | 5 (20 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 261.211 | 267.645 | N/A (raw only, N=5) | 291.303 | 271.064 | 5 (20 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 261.726 | 265.570 | N/A (raw only, N=5) | 279.836 | 267.250 | 5 (21 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.735 | 0.856 | N/A (raw only, N=5) | 2.699 | 1.469 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.226 | 0.276 | N/A (raw only, N=5) | 0.400 | 0.309 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.357 | 0.398 | N/A (raw only, N=5) | 0.666 | 0.458 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.436 | 0.536 | N/A (raw only, N=5) | 0.584 | 0.511 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 68.908 | 71.634 | N/A (raw only, N=5) | 77.176 | 72.591 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 569.913 | 598.419 | N/A (raw only, N=5) | 853.440 | 656.867 | 5 (76 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[694.367, 751.610, 729.026, 687.704, 688.505]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[30.863, 30.883, 29.733, 29.885, 30.448]` ms
- `inventory_aggregation.count_concrete` (N=5): `[2.236, 2.365, 2.111, 2.081, 2.445]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[2.609, 2.656, 2.493, 2.877, 2.478]` ms
- `inventory_aggregation.inspect_full` (N=5): `[6.594, 6.774, 6.750, 6.858, 6.623]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[10.305, 10.510, 10.508, 12.569, 11.138]` ms
- `item_lookup.exact_id` (N=5): `[9.588, 9.637, 9.725, 11.200, 9.457]` ms
- `item_lookup.display_name` (N=5): `[0.152, 0.140, 0.131, 0.126, 0.145]` ms
- `item_lookup.tag_65` (N=5): `[0.809, 0.778, 0.803, 0.831, 0.834]` ms
- `item_lookup.tag_129` (N=5): `[0.068, 0.067, 0.070, 0.101, 0.091]` ms
- `item_lookup.tag_256` (N=5): `[0.103, 0.101, 0.122, 0.169, 0.103]` ms
- `item_lookup.tag_1000` (N=5): `[0.259, 0.263, 0.253, 0.349, 0.259]` ms
- `item_uses.iron_ingot` (N=5): `[6.167, 5.966, 6.425, 7.002, 6.156]` ms
- `item_uses.t1000_item_000` (N=5): `[16.108, 16.809, 16.769, 17.572, 18.495]` ms
- `item_uses.t256_item_000` (N=5): `[10.629, 11.661, 10.729, 11.193, 11.166]` ms
- `item_uses.tag_1000` (N=5): `[5.402, 5.408, 5.792, 5.569, 5.412]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.260, 0.271, 0.266, 0.272, 0.279]` ms
- `find_recipes.shield` (N=5): `[0.082, 0.085, 0.109, 0.107, 0.085]` ms
- `find_recipes.out_tag_1000` (N=5): `[5.152, 5.073, 5.015, 5.345, 5.303]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[12.379, 13.396, 19.914, 13.306, 12.548]` ms
- `material_shortfall.shield` (N=5): `[24.852, 24.220, 21.555, 21.251, 25.460]` ms
- `material_shortfall.tag_65` (N=5): `[131.668, 130.183, 126.741, 130.727, 128.090]` ms
- `material_shortfall.tag_129` (N=5): `[79.702, 79.156, 78.769, 79.806, 80.103]` ms
- `material_shortfall.tag_256` (N=5): `[83.708, 80.231, 83.575, 84.298, 82.031]` ms
- `material_shortfall.tag_1000` (N=5): `[77.405, 75.784, 83.079, 78.140, 77.615]` ms
- `material_shortfall.overlap_alloy` (N=5): `[19.156, 18.770, 20.456, 19.035, 18.430]` ms
- `material_shortfall.carried_unknown` (N=5): `[15.031, 14.787, 16.986, 16.738, 14.762]` ms
- `evidence_generation.held_item` (N=5): `[2.077, 1.985, 2.485, 2.477, 1.909]` ms
- `evidence_generation.item_uses` (N=5): `[10.499, 10.448, 12.211, 11.401, 9.999]` ms
- `evidence_generation.crafting_recipe` (N=5): `[0.623, 0.625, 1.204, 1.186, 0.607]` ms
- `evidence_generation.material_shortfall` (N=5): `[27.448, 26.569, 29.787, 28.438, 27.154]` ms
- `evidence_generation.item_count` (N=5): `[14.806, 14.692, 14.551, 12.560, 12.607]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[284.426, 281.829, 310.398, 317.786, 282.606]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[268.422, 262.103, 284.162, 300.669, 263.655]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[267.645, 261.211, 272.462, 291.303, 262.700]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[267.066, 261.726, 265.570, 279.836, 262.053]` ms
- `evidence_generation.chest_contents` (N=5): `[0.856, 0.771, 2.282, 2.699, 0.735]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.276, 0.266, 0.378, 0.400, 0.226]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.398, 0.367, 0.505, 0.666, 0.357]` ms
- `serialization_size.gson_bundle` (N=5): `[0.459, 0.536, 0.584, 0.538, 0.436]` ms
- `serialization_size.openai_http_loopback` (N=5): `[71.410, 71.634, 73.827, 77.176, 68.908]` ms
- `reload_index` (N=5): `[586.496, 569.913, 853.440, 676.069, 598.419]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 12 | 2 | 504.781 | 525.369 | 552.462 | 556.045 | 526.443 | 24 (284 ms) | `PASS` |
| `reload_index` | 12 | 2 | 517.668 | 540.371 | 562.324 | 567.044 | 541.286 | 43 (362 ms) | `PASS` |
| `item_lookup.exact_id` | 60 | 35 | 2.767 | 2.812 | 3.304 | 10.556 | 3.002 | 1 (7 ms) | `PASS` |
| `item_lookup.display_name` | 60 | 35 | 0.004 | 0.004 | 0.007 | 0.041 | 0.005 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 60 | 35 | 0.005 | 0.005 | 0.039 | 0.058 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 60 | 35 | 0.007 | 0.007 | 0.009 | 0.045 | 0.008 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 60 | 35 | 0.011 | 0.012 | 0.026 | 0.067 | 0.015 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 60 | 35 | 0.032 | 0.032 | 0.034 | 0.043 | 0.033 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 60 | 35 | 2.782 | 2.824 | 3.183 | 5.487 | 2.924 | 3 (4 ms) | `PASS` |
| `item_uses.t1000_item_000` | 60 | 35 | 5.890 | 5.947 | 6.121 | 9.294 | 6.014 | 1 (4 ms) | `PASS` |
| `item_uses.t256_item_000` | 60 | 35 | 5.852 | 5.886 | 6.383 | 8.383 | 6.016 | 4 (4 ms) | `PASS` |
| `item_uses.tag_1000` | 25 | 5 | 0.798 | 1.174 | 1.191 | 1.199 | 1.002 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 60 | 35 | 0.024 | 0.025 | 0.032 | 0.059 | 0.026 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 60 | 35 | 0.021 | 0.022 | 0.024 | 0.065 | 0.023 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 60 | 35 | 3.020 | 3.231 | 3.303 | 6.623 | 3.239 | 1 (3 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 60 | 35 | 0.328 | 0.358 | 0.447 | 0.483 | 0.369 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 60 | 35 | 9.702 | 9.804 | 12.161 | 13.221 | 10.089 | 7 (11 ms) | `PASS` |
| `material_shortfall.tag_65` | 15 | 4 | 58.590 | 59.261 | 64.701 | 64.737 | 60.547 | 10 (15 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_129` | 15 | 4 | 56.629 | 57.105 | 60.991 | 62.650 | 58.197 | 10 (14 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_256` | 15 | 4 | 56.641 | 56.906 | 61.462 | 61.474 | 57.888 | 9 (10 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_1000` | 15 | 4 | 56.886 | 57.615 | 61.482 | 61.542 | 58.120 | 10 (11 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.overlap_alloy` | 60 | 35 | 13.065 | 13.119 | 14.521 | 14.543 | 13.214 | 4 (5 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.carried_unknown` | 60 | 35 | 6.299 | 6.394 | 6.540 | 7.744 | 6.455 | 2 (2 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 25 | 5 | 2.424 | 2.516 | 2.737 | 2.845 | 2.565 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 60 | 35 | 0.109 | 0.114 | 0.132 | 0.185 | 0.117 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 60 | 35 | 0.478 | 0.491 | 0.516 | 0.538 | 0.493 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 60 | 35 | 1.056 | 1.106 | 1.336 | 1.523 | 1.139 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 60 | 35 | 3.099 | 3.130 | 3.232 | 4.563 | 3.184 | 2 (2 ms) | `PASS` |
| `evidence_generation.held_item` | 60 | 35 | 0.191 | 0.258 | 0.298 | 0.411 | 0.245 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 60 | 35 | 5.827 | 5.876 | 5.943 | 7.362 | 5.924 | 2 (2 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 60 | 35 | 0.145 | 0.151 | 0.169 | 0.185 | 0.154 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 60 | 35 | 12.569 | 12.681 | 14.033 | 14.205 | 12.772 | 4 (5 ms) | `PASS` |
| `evidence_generation.item_count` | 60 | 35 | 7.275 | 7.324 | 7.496 | 8.704 | 7.388 | 3 (4 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 15 | 4 | 265.545 | 266.501 | 268.095 | 268.185 | 266.697 | 21 (22 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_129` | 15 | 4 | 265.536 | 266.360 | 267.405 | 267.407 | 266.465 | 21 (17 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_256` | 15 | 4 | 265.171 | 266.313 | 267.289 | 267.333 | 266.291 | 21 (17 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_1000` | 15 | 4 | 265.458 | 266.462 | 267.064 | 267.144 | 266.337 | 22 (18 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.chest_contents` | 60 | 35 | 0.049 | 0.113 | 0.129 | 0.182 | 0.107 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 60 | 35 | 0.042 | 0.044 | 0.064 | 0.083 | 0.047 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 60 | 35 | 0.053 | 0.062 | 0.099 | 0.216 | 0.069 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 25 | 5 | 0.060 | 0.066 | 0.375 | 0.396 | 0.122 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | 5 | 5.665 | 6.922 | 7.017 | 7.045 | 6.594 | 0 (0 ms) | `PASS` |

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

