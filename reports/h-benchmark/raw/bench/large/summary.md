# Aria H-Benchmark Summary — Tier `large`

- **Commit SHA**: `30363f3fce92d64a106391eed2f660282293e095`
- **JAR SHA-256**: `61b98f20035018728119a461e74a849bb01781a9bf0841c9b9b6c5ab0bcc9f81`
- **Fixture SHA-256**: `78410b6da7890825febb44cc58ffbb9df67d864f3344b2659558d3fcc8a7ada0` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[829364, 829621, 829973, 830189, 830446]` (distinct=`True`), warm JVM PID=`830591`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> serialization_size -> reload_index -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. zero_model_calls_guard runs strictly LAST after reload_index and is reported as a top-level functional guard rather than a latency table row.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`8702` B (ITEM_COUNT), max OpenAI HTTP body=`9389` B (MATERIAL_SHORTFALL) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 1568.376 | 1609.506 | N/A (raw only, N=5) | 1647.824 | 1612.454 | 42 (333 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 81.707 | 84.482 | N/A (raw only, N=5) | 89.586 | 84.754 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 5.890 | 6.040 | N/A (raw only, N=5) | 6.802 | 6.166 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 6.700 | 7.062 | N/A (raw only, N=5) | 7.376 | 7.071 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 15.700 | 16.043 | N/A (raw only, N=5) | 16.678 | 16.087 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 29.657 | 30.545 | N/A (raw only, N=5) | 53.339 | 34.877 | 1 (14 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 17.005 | 17.732 | N/A (raw only, N=5) | 20.961 | 18.170 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.119 | 0.144 | N/A (raw only, N=5) | 0.171 | 0.144 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.771 | 0.790 | N/A (raw only, N=5) | 0.833 | 0.799 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.067 | 0.072 | N/A (raw only, N=5) | 0.078 | 0.072 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.107 | 0.124 | N/A (raw only, N=5) | 0.168 | 0.131 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.242 | 0.267 | N/A (raw only, N=5) | 0.277 | 0.263 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 13.910 | 14.192 | N/A (raw only, N=5) | 32.657 | 17.929 | 1 (13 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 28.818 | 31.538 | N/A (raw only, N=5) | 43.522 | 32.893 | 1 (13 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 21.784 | 23.353 | N/A (raw only, N=5) | 36.200 | 25.848 | 1 (12 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 9.980 | 10.460 | N/A (raw only, N=5) | 11.311 | 10.576 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.274 | 0.361 | N/A (raw only, N=5) | 0.595 | 0.397 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.083 | 0.099 | N/A (raw only, N=5) | 0.316 | 0.137 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 5.044 | 5.878 | N/A (raw only, N=5) | 20.760 | 8.763 | 1 (14 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 13.215 | 13.342 | N/A (raw only, N=5) | 13.402 | 13.317 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 84.624 | 89.607 | N/A (raw only, N=5) | 93.164 | 88.742 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 335.861 | 344.529 | N/A (raw only, N=5) | 351.481 | 344.896 | 5 (59 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_129` | 5 | 0 | 301.178 | 308.225 | N/A (raw only, N=5) | 319.125 | 309.040 | 5 (35 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_256` | 5 | 0 | 278.873 | 281.229 | N/A (raw only, N=5) | 296.104 | 284.199 | 5 (7 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_1000` | 5 | 0 | 274.460 | 278.768 | N/A (raw only, N=5) | 297.041 | 281.252 | 1 (2 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 30.628 | 31.318 | N/A (raw only, N=5) | 33.138 | 31.686 | 0 (0 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.carried_unknown` | 5 | 0 | 54.372 | 55.275 | N/A (raw only, N=5) | 56.799 | 55.495 | 3 (6 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 2.711 | 2.788 | N/A (raw only, N=5) | 2.860 | 2.795 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 25.857 | 33.264 | N/A (raw only, N=5) | 54.772 | 36.552 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 1.120 | 1.189 | N/A (raw only, N=5) | 1.337 | 1.213 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 59.766 | 61.721 | N/A (raw only, N=5) | 92.358 | 68.085 | 1 (2 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 30.202 | 33.438 | N/A (raw only, N=5) | 39.852 | 33.706 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 1049.538 | 1079.245 | N/A (raw only, N=5) | 1116.653 | 1078.670 | 15 (23 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 1047.407 | 1080.161 | N/A (raw only, N=5) | 1111.428 | 1076.236 | 12 (23 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 1045.781 | 1073.555 | N/A (raw only, N=5) | 1111.842 | 1072.931 | 14 (22 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 1042.440 | 1073.235 | N/A (raw only, N=5) | 1108.775 | 1069.881 | 15 (22 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.976 | 1.054 | N/A (raw only, N=5) | 1.157 | 1.068 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.240 | 0.270 | N/A (raw only, N=5) | 0.308 | 0.273 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.350 | 0.368 | N/A (raw only, N=5) | 0.400 | 0.370 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.487 | 0.506 | N/A (raw only, N=5) | 0.518 | 0.505 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 67.051 | 67.640 | N/A (raw only, N=5) | 69.464 | 67.994 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 1240.780 | 1278.017 | N/A (raw only, N=5) | 1378.964 | 1303.254 | 9 (141 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[1639.636, 1609.506, 1596.930, 1647.824, 1568.376]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[84.482, 81.707, 82.910, 89.586, 85.087]` ms
- `inventory_aggregation.count_concrete` (N=5): `[6.014, 6.083, 5.890, 6.802, 6.040]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[6.700, 7.062, 6.946, 7.271, 7.376]` ms
- `inventory_aggregation.inspect_full` (N=5): `[16.678, 15.971, 15.700, 16.043, 16.045]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[29.657, 53.339, 29.793, 31.051, 30.545]` ms
- `item_lookup.exact_id` (N=5): `[17.999, 20.961, 17.151, 17.005, 17.732]` ms
- `item_lookup.display_name` (N=5): `[0.141, 0.171, 0.119, 0.144, 0.148]` ms
- `item_lookup.tag_65` (N=5): `[0.782, 0.790, 0.771, 0.816, 0.833]` ms
- `item_lookup.tag_129` (N=5): `[0.078, 0.072, 0.067, 0.071, 0.072]` ms
- `item_lookup.tag_256` (N=5): `[0.124, 0.136, 0.122, 0.107, 0.168]` ms
- `item_lookup.tag_1000` (N=5): `[0.262, 0.267, 0.242, 0.277, 0.269]` ms
- `item_uses.iron_ingot` (N=5): `[13.910, 14.804, 32.657, 14.192, 14.085]` ms
- `item_uses.t1000_item_000` (N=5): `[43.522, 28.906, 31.538, 31.682, 28.818]` ms
- `item_uses.t256_item_000` (N=5): `[22.547, 21.784, 25.355, 23.353, 36.200]` ms
- `item_uses.tag_1000` (N=5): `[11.311, 10.460, 9.980, 10.316, 10.814]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.472, 0.274, 0.281, 0.595, 0.361]` ms
- `find_recipes.shield` (N=5): `[0.090, 0.099, 0.083, 0.316, 0.099]` ms
- `find_recipes.out_tag_1000` (N=5): `[5.878, 5.044, 5.523, 20.760, 6.609]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[13.215, 13.347, 13.279, 13.342, 13.402]` ms
- `material_shortfall.shield` (N=5): `[90.001, 84.624, 86.313, 93.164, 89.607]` ms
- `material_shortfall.tag_65` (N=5): `[335.861, 351.481, 348.980, 344.529, 343.628]` ms
- `material_shortfall.tag_129` (N=5): `[301.178, 319.125, 308.225, 313.767, 302.903]` ms
- `material_shortfall.tag_256` (N=5): `[281.229, 296.104, 281.109, 283.681, 278.873]` ms
- `material_shortfall.tag_1000` (N=5): `[275.426, 297.041, 280.567, 278.768, 274.460]` ms
- `material_shortfall.overlap_alloy` (N=5): `[30.628, 31.120, 33.138, 32.227, 31.318]` ms
- `material_shortfall.carried_unknown` (N=5): `[55.275, 55.868, 56.799, 54.372, 55.161]` ms
- `evidence_generation.held_item` (N=5): `[2.788, 2.711, 2.757, 2.858, 2.860]` ms
- `evidence_generation.item_uses` (N=5): `[25.857, 33.217, 33.264, 35.649, 54.772]` ms
- `evidence_generation.crafting_recipe` (N=5): `[1.120, 1.174, 1.337, 1.189, 1.248]` ms
- `evidence_generation.material_shortfall` (N=5): `[65.405, 61.177, 92.358, 59.766, 61.721]` ms
- `evidence_generation.item_count` (N=5): `[33.438, 31.048, 39.852, 33.990, 30.202]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[1060.872, 1087.043, 1079.245, 1049.538, 1116.653]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[1059.060, 1083.126, 1080.161, 1047.407, 1111.428]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[1053.762, 1079.717, 1073.555, 1045.781, 1111.842]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[1048.782, 1076.172, 1073.235, 1042.440, 1108.775]` ms
- `evidence_generation.chest_contents` (N=5): `[1.047, 0.976, 1.054, 1.157, 1.109]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.255, 0.240, 0.293, 0.270, 0.308]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.350, 0.400, 0.368, 0.353, 0.378]` ms
- `serialization_size.gson_bundle` (N=5): `[0.487, 0.503, 0.518, 0.506, 0.513]` ms
- `serialization_size.openai_http_loopback` (N=5): `[67.640, 67.051, 67.342, 68.471, 69.464]` ms
- `reload_index` (N=5): `[1240.780, 1378.964, 1278.017, 1256.381, 1362.128]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 10 | 2 | 1168.612 | 1200.828 | 1237.331 | 1256.084 | 1201.843 | 49 (510 ms) | `PASS` |
| `reload_index` | 10 | 2 | 1207.681 | 1221.248 | 1238.686 | 1240.981 | 1223.078 | 43 (434 ms) | `PASS` |
| `item_lookup.exact_id` | 40 | 25 | 7.089 | 7.263 | 9.265 | 11.290 | 7.682 | 2 (6 ms) | `PASS` |
| `item_lookup.display_name` | 40 | 25 | 0.005 | 0.005 | 0.012 | 0.048 | 0.007 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 40 | 25 | 0.009 | 0.012 | 0.065 | 0.109 | 0.021 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 40 | 25 | 0.008 | 0.008 | 0.043 | 0.246 | 0.018 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 40 | 25 | 0.009 | 0.010 | 0.012 | 0.023 | 0.011 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 40 | 25 | 0.033 | 0.034 | 0.052 | 0.090 | 0.038 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 40 | 25 | 7.228 | 7.284 | 7.460 | 11.391 | 7.411 | 1 (4 ms) | `PASS` |
| `item_uses.t1000_item_000` | 40 | 25 | 13.235 | 13.423 | 13.652 | 20.821 | 13.641 | 1 (7 ms) | `PASS` |
| `item_uses.t256_item_000` | 40 | 25 | 13.468 | 13.579 | 15.302 | 18.370 | 13.903 | 3 (7 ms) | `PASS` |
| `item_uses.tag_1000` | 15 | 3 | 1.623 | 2.916 | 2.984 | 3.042 | 2.845 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 40 | 25 | 0.021 | 0.022 | 0.028 | 0.038 | 0.023 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 40 | 25 | 0.017 | 0.018 | 0.030 | 0.042 | 0.020 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 40 | 25 | 3.096 | 3.121 | 3.214 | 7.409 | 3.238 | 1 (3 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 40 | 25 | 0.952 | 0.983 | 1.057 | 1.218 | 0.993 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 40 | 25 | 39.614 | 39.895 | 45.517 | 50.508 | 41.146 | 11 (33 ms) | `PASS` |
| `material_shortfall.tag_65` | 12 | 3 | 220.912 | 226.839 | 229.753 | 231.462 | 226.029 | 26 (51 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_129` | 12 | 3 | 227.026 | 228.565 | 231.892 | 232.242 | 228.940 | 30 (49 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_256` | 12 | 3 | 220.649 | 225.895 | 228.167 | 229.542 | 225.520 | 30 (47 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_1000` | 12 | 3 | 220.439 | 224.563 | 228.423 | 228.891 | 224.488 | 30 (42 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.overlap_alloy` | 40 | 25 | 23.532 | 23.712 | 26.353 | 28.670 | 24.134 | 9 (11 ms) | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.carried_unknown` | 40 | 25 | 25.935 | 26.149 | 29.698 | 31.529 | 26.894 | 16 (18 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 15 | 3 | 42.418 | 43.103 | 44.111 | 44.240 | 43.211 | 30 (24 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 40 | 25 | 0.468 | 0.485 | 0.549 | 0.574 | 0.489 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 40 | 25 | 1.579 | 1.602 | 1.628 | 1.659 | 1.604 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 40 | 25 | 4.928 | 5.237 | 6.656 | 6.829 | 5.416 | 6 (4 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 40 | 25 | 12.711 | 13.025 | 14.516 | 14.645 | 13.136 | 3 (5 ms) | `PASS` |
| `evidence_generation.held_item` | 40 | 25 | 0.370 | 0.417 | 0.618 | 0.654 | 0.464 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 40 | 25 | 17.406 | 17.536 | 17.807 | 19.186 | 17.612 | 2 (3 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 40 | 25 | 0.386 | 0.402 | 0.424 | 0.427 | 0.403 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 40 | 25 | 53.896 | 54.269 | 56.261 | 56.369 | 54.631 | 8 (11 ms) | `PASS` |
| `evidence_generation.item_count` | 40 | 25 | 27.746 | 27.935 | 29.363 | 29.541 | 28.105 | 4 (5 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 12 | 3 | 1143.746 | 1147.258 | 1150.500 | 1151.617 | 1147.255 | 49 (53 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_129` | 12 | 3 | 1144.390 | 1146.729 | 1152.200 | 1154.862 | 1147.443 | 50 (49 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_256` | 12 | 3 | 1141.357 | 1145.880 | 1148.673 | 1149.666 | 1145.839 | 49 (46 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_1000` | 12 | 3 | 1140.213 | 1145.079 | 1149.303 | 1151.544 | 1145.393 | 50 (47 ms) | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.chest_contents` | 40 | 25 | 0.054 | 0.070 | 0.136 | 0.178 | 0.087 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 40 | 25 | 0.045 | 0.049 | 0.080 | 0.295 | 0.060 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 40 | 25 | 0.068 | 0.073 | 0.114 | 0.145 | 0.082 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 15 | 3 | 0.063 | 0.110 | 0.368 | 0.369 | 0.200 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 15 | 3 | 5.930 | 6.883 | 7.024 | 7.044 | 6.657 | 0 (0 ms) | `PASS` |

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

