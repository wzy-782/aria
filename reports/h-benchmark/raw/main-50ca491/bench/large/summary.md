# Aria H-Benchmark Summary — Tier `large`

- **Commit SHA**: `50ca4915a064ae6b47c52970953cfa0ef8d6304c`
- **JAR SHA-256**: `fd81aced0d8d4707380c1ac6f0a093f47a059f846fc6a7b13dadef4b8d044aa9`
- **Fixture SHA-256**: `78410b6da7890825febb44cc58ffbb9df67d864f3344b2659558d3fcc8a7ada0` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[1627778, 1630417, 1632135, 1634139, 1634955]` (distinct=`True`), warm JVM PID=`1635459`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13711` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10422` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 1886.498 | 2019.493 | N/A (raw only, N=5) | 2326.256 | 2039.189 | 40 (330 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 80.638 | 112.989 | N/A (raw only, N=5) | 116.959 | 105.773 | 4 (78 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 5.567 | 5.822 | N/A (raw only, N=5) | 6.877 | 6.145 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 6.359 | 6.463 | N/A (raw only, N=5) | 7.352 | 6.641 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 14.998 | 15.567 | N/A (raw only, N=5) | 17.086 | 15.786 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 20.612 | 21.007 | N/A (raw only, N=5) | 21.720 | 21.173 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 2.083 | 2.255 | N/A (raw only, N=5) | 2.544 | 2.296 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.099 | 0.118 | N/A (raw only, N=5) | 0.418 | 0.175 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.221 | 0.234 | N/A (raw only, N=5) | 0.306 | 0.245 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.103 | 0.111 | N/A (raw only, N=5) | 0.166 | 0.127 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.093 | 0.101 | N/A (raw only, N=5) | 0.117 | 0.102 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.234 | 0.252 | N/A (raw only, N=5) | 0.377 | 0.272 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 1.607 | 1.671 | N/A (raw only, N=5) | 2.121 | 1.753 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 31.108 | 32.629 | N/A (raw only, N=5) | 33.375 | 32.369 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 5.017 | 5.204 | N/A (raw only, N=5) | 5.379 | 5.205 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 11.214 | 11.320 | N/A (raw only, N=5) | 11.739 | 11.404 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.189 | 0.195 | N/A (raw only, N=5) | 0.229 | 0.207 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.024 | 0.026 | N/A (raw only, N=5) | 0.027 | 0.026 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 4.504 | 4.663 | N/A (raw only, N=5) | 5.038 | 4.707 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 25.461 | 27.001 | N/A (raw only, N=5) | 28.366 | 26.974 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 18.407 | 19.340 | N/A (raw only, N=5) | 43.010 | 23.971 | 1 (17 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 17.402 | 19.575 | N/A (raw only, N=5) | 20.604 | 19.094 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 17.269 | 17.572 | N/A (raw only, N=5) | 17.896 | 17.554 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 15.543 | 16.105 | N/A (raw only, N=5) | 18.302 | 16.442 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 17.443 | 18.261 | N/A (raw only, N=5) | 22.326 | 18.888 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 12.412 | 12.814 | N/A (raw only, N=5) | 13.505 | 12.913 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 12.898 | 13.056 | N/A (raw only, N=5) | 15.024 | 13.430 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 4.117 | 4.860 | N/A (raw only, N=5) | 4.980 | 4.715 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 21.751 | 23.276 | N/A (raw only, N=5) | 25.088 | 23.579 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 7.199 | 9.098 | N/A (raw only, N=5) | 10.993 | 9.133 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 11.888 | 14.818 | N/A (raw only, N=5) | 15.875 | 14.017 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 5.956 | 6.215 | N/A (raw only, N=5) | 6.251 | 6.140 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 6.453 | 6.811 | N/A (raw only, N=5) | 6.830 | 6.705 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 6.466 | 6.746 | N/A (raw only, N=5) | 6.878 | 6.687 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 6.492 | 6.845 | N/A (raw only, N=5) | 6.976 | 6.748 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 11.183 | 11.299 | N/A (raw only, N=5) | 11.689 | 11.374 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.675 | 0.745 | N/A (raw only, N=5) | 0.764 | 0.728 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.386 | 0.409 | N/A (raw only, N=5) | 0.592 | 0.453 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.494 | 0.536 | N/A (raw only, N=5) | 0.556 | 0.529 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 2.269 | 2.374 | N/A (raw only, N=5) | 2.423 | 2.366 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.667 | 0.730 | N/A (raw only, N=5) | 0.816 | 0.739 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.679 | 0.709 | N/A (raw only, N=5) | 0.783 | 0.717 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 1.350 | 1.434 | N/A (raw only, N=5) | 1.455 | 1.421 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 3.397 | 3.860 | N/A (raw only, N=5) | 4.535 | 3.907 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.104 | 0.109 | N/A (raw only, N=5) | 0.113 | 0.109 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.107 | 0.117 | N/A (raw only, N=5) | 0.125 | 0.116 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 10.995 | 11.564 | N/A (raw only, N=5) | 12.788 | 11.645 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.895 | 4.164 | N/A (raw only, N=5) | 4.498 | 4.152 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 75.189 | 78.306 | N/A (raw only, N=5) | 82.684 | 78.987 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.678 | 1.840 | N/A (raw only, N=5) | 2.051 | 1.880 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.202 | 0.244 | N/A (raw only, N=5) | 0.280 | 0.241 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.794 | 0.939 | N/A (raw only, N=5) | 0.987 | 0.893 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 11.230 | 11.824 | N/A (raw only, N=5) | 13.820 | 12.133 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 11.629 | 12.880 | N/A (raw only, N=5) | 13.342 | 12.769 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.914 | 1.986 | N/A (raw only, N=5) | 2.182 | 2.013 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.052 | 0.063 | N/A (raw only, N=5) | 0.082 | 0.065 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.801 | 1.858 | N/A (raw only, N=5) | 2.370 | 1.949 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.403 | 0.418 | N/A (raw only, N=5) | 0.428 | 0.417 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.998 | 1.038 | N/A (raw only, N=5) | 1.084 | 1.036 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.256 | 0.271 | N/A (raw only, N=5) | 0.372 | 0.287 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 61.542 | 66.267 | N/A (raw only, N=5) | 68.642 | 65.533 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 1611.143 | 1682.116 | N/A (raw only, N=5) | 1871.567 | 1715.144 | 35 (372 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[2019.493, 1886.498, 2049.623, 2326.256, 1914.076]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[102.578, 80.638, 112.989, 116.959, 115.700]` ms
- `inventory_aggregation.count_concrete` (N=5): `[5.697, 5.567, 5.822, 6.760, 6.877]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[6.359, 6.463, 6.448, 6.583, 7.352]` ms
- `inventory_aggregation.inspect_full` (N=5): `[15.349, 15.931, 14.998, 15.567, 17.086]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[21.007, 20.818, 20.612, 21.720, 21.708]` ms
- `item_lookup.exact_id` (N=5): `[2.255, 2.544, 2.241, 2.358, 2.083]` ms
- `item_lookup.display_name` (N=5): `[0.118, 0.418, 0.099, 0.119, 0.118]` ms
- `item_lookup.tag_65` (N=5): `[0.221, 0.234, 0.234, 0.306, 0.228]` ms
- `item_lookup.tag_129` (N=5): `[0.103, 0.111, 0.107, 0.166, 0.147]` ms
- `item_lookup.tag_256` (N=5): `[0.093, 0.105, 0.101, 0.117, 0.094]` ms
- `item_lookup.tag_1000` (N=5): `[0.234, 0.240, 0.252, 0.377, 0.259]` ms
- `item_uses.iron_ingot` (N=5): `[1.671, 1.607, 1.653, 2.121, 1.710]` ms
- `item_uses.t1000_item_000` (N=5): `[33.375, 33.224, 31.108, 32.629, 31.507]` ms
- `item_uses.t256_item_000` (N=5): `[5.204, 5.277, 5.148, 5.379, 5.017]` ms
- `item_uses.tag_1000` (N=5): `[11.296, 11.449, 11.214, 11.739, 11.320]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.229, 0.195, 0.189, 0.225, 0.195]` ms
- `find_recipes.shield` (N=5): `[0.024, 0.026, 0.026, 0.027, 0.026]` ms
- `find_recipes.out_tag_1000` (N=5): `[4.752, 5.038, 4.504, 4.663, 4.576]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[25.461, 27.001, 26.410, 28.366, 27.631]` ms
- `material_shortfall.shield` (N=5): `[19.221, 43.010, 19.340, 19.875, 18.407]` ms
- `material_shortfall.tag_65` (N=5): `[19.633, 20.604, 17.402, 19.575, 18.259]` ms
- `material_shortfall.tag_129` (N=5): `[17.572, 17.269, 17.459, 17.573, 17.896]` ms
- `material_shortfall.tag_256` (N=5): `[15.543, 16.002, 16.257, 16.105, 18.302]` ms
- `material_shortfall.tag_1000` (N=5): `[17.791, 18.620, 18.261, 17.443, 22.326]` ms
- `material_shortfall.overlap_alloy` (N=5): `[12.412, 12.814, 13.505, 13.113, 12.719]` ms
- `material_shortfall.carried_unknown` (N=5): `[13.056, 13.122, 15.024, 12.898, 13.051]` ms
- `evidence_generation.held_item` (N=5): `[4.962, 4.117, 4.658, 4.980, 4.860]` ms
- `evidence_generation.item_uses` (N=5): `[23.276, 24.570, 23.212, 25.088, 21.751]` ms
- `evidence_generation.crafting_recipe` (N=5): `[7.199, 7.429, 10.948, 10.993, 9.098]` ms
- `evidence_generation.material_shortfall` (N=5): `[12.223, 11.888, 15.282, 15.875, 14.818]` ms
- `evidence_generation.item_count` (N=5): `[6.226, 6.215, 5.956, 6.054, 6.251]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[6.830, 6.828, 6.453, 6.605, 6.811]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[6.878, 6.750, 6.466, 6.596, 6.746]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[6.884, 6.845, 6.492, 6.543, 6.976]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[11.273, 11.426, 11.183, 11.299, 11.689]` ms
- `evidence_generation.chest_contents` (N=5): `[0.675, 0.745, 0.703, 0.756, 0.764]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.403, 0.386, 0.473, 0.409, 0.592]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.536, 0.548, 0.494, 0.556, 0.510]` ms
- `evidence_generation.identify_held_mod` (N=5): `[2.269, 2.364, 2.374, 2.401, 2.423]` ms
- `evidence_generation.targeted_block` (N=5): `[0.667, 0.722, 0.730, 0.762, 0.816]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.730, 0.783, 0.679, 0.683, 0.709]` ms
- `evidence_generation.exploration` (N=5): `[1.434, 1.446, 1.418, 1.455, 1.350]` ms
- `evidence_generation.machine_processing` (N=5): `[3.590, 3.397, 4.151, 4.535, 3.860]` ms
- `evidence_generation.process_heating` (N=5): `[0.104, 0.113, 0.108, 0.110, 0.109]` ms
- `evidence_generation.output_probability` (N=5): `[0.125, 0.107, 0.121, 0.108, 0.117]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[11.564, 11.728, 10.995, 11.149, 12.788]` ms
- `planning.prepare_turn_passthrough` (N=5): `[3.895, 3.983, 4.164, 4.498, 4.219]` ms
- `planning.prepare_turn_open_ended` (N=5): `[78.306, 82.684, 75.189, 80.988, 77.769]` ms
- `planning_tool.inspect_target` (N=5): `[1.678, 2.051, 1.801, 2.029, 1.840]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.202, 0.244, 0.280, 0.268, 0.214]` ms
- `planning_tool.identify_mod` (N=5): `[0.952, 0.794, 0.795, 0.939, 0.987]` ms
- `planning_tool.query_inventory` (N=5): `[11.230, 11.824, 13.820, 11.716, 12.076]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[13.186, 12.809, 11.629, 12.880, 13.342]` ms
- `planning_tool.query_recipe` (N=5): `[1.914, 1.927, 1.986, 2.058, 2.182]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.052, 0.054, 0.063, 0.075, 0.082]` ms
- `planning_tool.query_item_uses` (N=5): `[1.858, 2.370, 1.801, 1.881, 1.837]` ms
- `planning_tool.query_observations` (N=5): `[0.416, 0.428, 0.403, 0.422, 0.418]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.998, 1.048, 1.038, 1.084, 1.013]` ms
- `serialization_size.gson_bundle` (N=5): `[0.275, 0.262, 0.256, 0.372, 0.271]` ms
- `serialization_size.openai_http_loopback` (N=5): `[61.542, 68.642, 62.653, 68.559, 66.267]` ms
- `reload_index` (N=5): `[1611.143, 1658.365, 1752.531, 1871.567, 1682.116]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 10 | 2 | 1475.521 | 1510.663 | 1529.803 | 1532.728 | 1508.473 | 60 (559 ms) | `PASS` |
| `reload_index` | 10 | 2 | 1467.730 | 1512.256 | 1530.749 | 1537.315 | 1507.041 | 60 (598 ms) | `PASS` |
| `item_lookup.exact_id` | 40 | 25 | 0.164 | 0.200 | 0.348 | 0.376 | 0.221 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 40 | 25 | 0.004 | 0.004 | 0.016 | 0.017 | 0.005 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 40 | 25 | 0.005 | 0.006 | 0.031 | 0.047 | 0.010 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 40 | 25 | 0.008 | 0.009 | 0.023 | 0.088 | 0.014 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 40 | 25 | 0.010 | 0.010 | 0.011 | 0.011 | 0.010 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 40 | 25 | 0.035 | 0.036 | 0.049 | 0.059 | 0.038 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 40 | 25 | 0.214 | 0.242 | 0.295 | 0.339 | 0.244 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 40 | 25 | 12.520 | 12.579 | 13.004 | 24.422 | 12.931 | 1 (11 ms) | `PASS` |
| `item_uses.t256_item_000` | 40 | 25 | 3.116 | 3.137 | 3.370 | 3.978 | 3.176 | 1 (1 ms) | `PASS` |
| `item_uses.tag_1000` | 15 | 3 | 1.544 | 1.595 | 3.126 | 3.139 | 2.088 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 40 | 25 | 0.008 | 0.009 | 0.020 | 0.067 | 0.011 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 40 | 25 | 0.005 | 0.005 | 0.009 | 0.014 | 0.006 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 40 | 25 | 3.226 | 3.510 | 3.704 | 5.699 | 3.597 | 1 (2 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 40 | 25 | 3.107 | 3.243 | 3.431 | 3.663 | 3.260 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 40 | 25 | 6.084 | 6.905 | 8.225 | 8.337 | 7.110 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 12 | 3 | 10.391 | 10.799 | 10.934 | 10.950 | 10.727 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 12 | 3 | 10.533 | 10.591 | 12.737 | 15.209 | 10.989 | 1 (4 ms) | `PASS` |
| `material_shortfall.tag_256` | 12 | 3 | 10.572 | 10.606 | 10.641 | 10.646 | 10.612 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 12 | 3 | 14.143 | 14.223 | 18.029 | 18.255 | 14.853 | 2 (5 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 40 | 25 | 6.305 | 6.568 | 6.817 | 9.174 | 6.635 | 1 (1 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 40 | 25 | 4.926 | 5.113 | 5.404 | 12.296 | 5.285 | 1 (6 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 15 | 3 | 39.437 | 40.261 | 44.653 | 45.482 | 40.966 | 4 (10 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 40 | 25 | 0.486 | 0.501 | 0.516 | 0.563 | 0.501 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 40 | 25 | 1.841 | 1.865 | 1.951 | 1.978 | 1.873 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 40 | 25 | 4.917 | 5.058 | 5.851 | 8.193 | 5.199 | 1 (3 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 40 | 25 | 3.852 | 3.905 | 4.039 | 9.111 | 4.065 | 1 (4 ms) | `PASS` |
| `evidence_generation.held_item` | 40 | 25 | 0.496 | 0.552 | 0.686 | 0.765 | 0.569 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 40 | 25 | 9.910 | 10.307 | 11.337 | 14.473 | 10.527 | 3 (5 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 40 | 25 | 2.795 | 2.883 | 3.968 | 3.981 | 3.219 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 40 | 25 | 5.845 | 6.077 | 6.210 | 6.363 | 6.080 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 40 | 25 | 2.840 | 2.906 | 2.959 | 2.993 | 2.902 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 12 | 3 | 3.605 | 3.667 | 3.704 | 3.710 | 3.659 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 12 | 3 | 3.679 | 3.744 | 5.061 | 6.519 | 3.989 | 1 (2 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 12 | 3 | 3.806 | 3.870 | 3.937 | 3.953 | 3.865 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 12 | 3 | 8.119 | 8.181 | 8.213 | 8.218 | 8.180 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 40 | 25 | 0.064 | 0.067 | 0.090 | 0.094 | 0.071 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 40 | 25 | 0.052 | 0.055 | 0.078 | 0.305 | 0.063 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 40 | 25 | 0.078 | 0.085 | 0.111 | 0.211 | 0.091 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 40 | 25 | 0.537 | 0.573 | 0.732 | 5.264 | 0.704 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 40 | 25 | 0.200 | 0.212 | 0.285 | 0.384 | 0.226 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 40 | 25 | 0.248 | 0.273 | 0.307 | 0.333 | 0.274 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 40 | 25 | 0.427 | 0.459 | 0.525 | 0.558 | 0.467 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 40 | 25 | 0.924 | 0.956 | 1.016 | 1.073 | 0.962 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 40 | 25 | 0.027 | 0.029 | 0.047 | 0.064 | 0.032 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 40 | 25 | 0.029 | 0.031 | 0.043 | 0.055 | 0.033 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 40 | 25 | 5.997 | 6.087 | 6.977 | 9.590 | 6.267 | 2 (4 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 40 | 25 | 0.025 | 0.027 | 0.051 | 0.100 | 0.034 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 15 | 3 | 31.427 | 31.860 | 35.082 | 37.303 | 32.639 | 2 (7 ms) | `PASS` |
| `planning_tool.inspect_target` | 40 | 25 | 0.033 | 0.036 | 0.056 | 0.175 | 0.042 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 40 | 25 | 0.021 | 0.023 | 0.065 | 0.155 | 0.031 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 40 | 25 | 0.027 | 0.030 | 0.043 | 0.051 | 0.032 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 40 | 25 | 2.629 | 2.682 | 2.993 | 5.707 | 2.784 | 1 (2 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 15 | 3 | 8.111 | 8.199 | 8.414 | 8.539 | 8.226 | 1 (1 ms) | `PASS` |
| `planning_tool.query_recipe` | 40 | 25 | 0.022 | 0.024 | 0.042 | 0.075 | 0.028 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 40 | 25 | 0.002 | 0.002 | 0.011 | 0.023 | 0.003 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 40 | 25 | 0.114 | 0.126 | 0.159 | 0.200 | 0.132 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 40 | 25 | 0.037 | 0.040 | 0.055 | 0.068 | 0.043 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 15 | 3 | 0.246 | 0.273 | 0.328 | 0.379 | 0.282 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 15 | 3 | 0.046 | 0.054 | 0.075 | 0.077 | 0.057 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 15 | 3 | 5.911 | 6.914 | 7.291 | 7.877 | 6.730 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=30000, recipes=60000, tags=4000)
- **Cold Fresh JVMs (N=5)**: median=`41.812 MiB` (`43843048` B), range=`[41.812, 41.924] MiB`, raw=`[41.924, 41.87, 41.812, 41.812, 41.812]` MiB
- **Warm JVM Trials (N=3)**: median=`41.812 MiB` (`43843568` B), range=`[41.812, 41.881] MiB`, raw=`[41.881, 41.812, 41.812]` MiB

## Boundary & Functional Gap Observations

- `resolveTagMembers_65`: status=`PASS` — `{"tag": "bench:tag_65", "true_member_count": 65, "resolveTagMembers_requested": 65, "resolveTagMembers_returned": 65, "resolveCompleteTagMembership_resolved": true, "resolveCompleteTagMembership_complete": true, "resolveCompleteTagMembership_returned": 65, "status": "PASS", "note": "resolveTagMembers returned all 65 members; resolveCompleteTagMembership returned 65"}`
- `resolveCompleteTagMembership_65`: status=`PASS` — `{"tag": "bench:tag_65", "true_member_count": 65, "resolved": true, "complete": true, "returned_count": 65, "status": "PASS"}`
- `resolveTagMembers_129`: status=`BASELINE_GAP_OBSERVED` — `{"tag": "bench:tag_129", "true_member_count": 129, "resolveTagMembers_requested": 129, "resolveTagMembers_returned": 128, "resolveCompleteTagMembership_resolved": true, "resolveCompleteTagMembership_complete": true, "resolveCompleteTagMembership_returned": 129, "status": "BASELINE_GAP_OBSERVED", "note": "LocalModpackKnowledgeService.resolveTagMembers capped at 128 (HARD_MAX_TAG_MEMBERS=128) for 129-member tag; resolveCompleteTagMembership returned 129 (complete=true)"}`
- `resolveCompleteTagMembership_129`: status=`PASS` — `{"tag": "bench:tag_129", "true_member_count": 129, "resolved": true, "complete": true, "returned_count": 129, "status": "PASS"}`
- `resolveTagMembers_256`: status=`BASELINE_GAP_OBSERVED` — `{"tag": "bench:tag_256", "true_member_count": 256, "resolveTagMembers_requested": 256, "resolveTagMembers_returned": 128, "resolveCompleteTagMembership_resolved": true, "resolveCompleteTagMembership_complete": true, "resolveCompleteTagMembership_returned": 256, "status": "BASELINE_GAP_OBSERVED", "note": "LocalModpackKnowledgeService.resolveTagMembers capped at 128 (HARD_MAX_TAG_MEMBERS=128) for 256-member tag; resolveCompleteTagMembership returned 256 (complete=true)"}`
- `resolveCompleteTagMembership_256`: status=`PASS` — `{"tag": "bench:tag_256", "true_member_count": 256, "resolved": true, "complete": true, "returned_count": 256, "status": "PASS"}`
- `resolveTagMembers_1000`: status=`BASELINE_GAP_OBSERVED` — `{"tag": "bench:tag_1000", "true_member_count": 1000, "resolveTagMembers_requested": 1000, "resolveTagMembers_returned": 128, "resolveCompleteTagMembership_resolved": true, "resolveCompleteTagMembership_complete": true, "resolveCompleteTagMembership_returned": 1000, "status": "BASELINE_GAP_OBSERVED", "note": "LocalModpackKnowledgeService.resolveTagMembers capped at 128 (HARD_MAX_TAG_MEMBERS=128) for 1000-member tag; resolveCompleteTagMembership returned 1000 (complete=true)"}`
- `resolveCompleteTagMembership_1000`: status=`PASS` — `{"tag": "bench:tag_1000", "true_member_count": 1000, "resolved": true, "complete": true, "returned_count": 1000, "status": "PASS"}`
- `material_shortfall.tag_65`: status=`PASS` — `{"recipe_id": "bench:recipe_tag_65", "output_item": "bench:out_tag_65", "required_tag": "#bench:tag_65", "required_count": 4, "true_expected_carried": 5, "true_expected_missing": 0, "actual_carried": 5, "actual_missing": 0, "actual_accessible": 2, "status": "PASS"}`
- `material_shortfall.tag_129`: status=`PASS` — `{"recipe_id": "bench:recipe_tag_129", "output_item": "bench:out_tag_129", "required_tag": "#bench:tag_129", "required_count": 4, "true_expected_carried": 5, "true_expected_missing": 0, "actual_carried": 5, "actual_missing": 0, "actual_accessible": 0, "status": "PASS"}`
- `material_shortfall.tag_256`: status=`PASS` — `{"recipe_id": "bench:recipe_tag_256", "output_item": "bench:out_tag_256", "required_tag": "#bench:tag_256", "required_count": 4, "true_expected_carried": 5, "true_expected_missing": 0, "actual_carried": 5, "actual_missing": 0, "actual_accessible": 0, "status": "PASS"}`
- `material_shortfall.tag_1000`: status=`PASS` — `{"recipe_id": "bench:recipe_tag_1000", "output_item": "bench:out_tag_1000", "required_tag": "#bench:tag_1000", "required_count": 4, "true_expected_carried": 5, "true_expected_missing": 0, "actual_carried": 5, "actual_missing": 0, "actual_accessible": 0, "status": "PASS"}`
- `material_shortfall.overlap_alloy`: status=`PASS` — `{"recipe_id": "bench:recipe_overlap_alloy", "output_item": "bench:overlap_alloy_plate", "slot1_key": "minecraft:iron_ingot", "slot1_required": 2, "slot1_actual_carried": 2, "slot1_actual_missing": 0, "slot2_key": "#bench:overlap_ingots", "slot2_required": 3, "slot2_actual_carried": 1, "slot2_actual_missing": 2, "carried_iron_pool": 3, "true_combined_required": 5, "true_expected_combined_missing": 2, "actual_sum_missing": 2, "status": "PASS"}`
- `evidence_generation.item_count_tag_65`: status=`PASS` — `{"tag": "#bench:tag_65", "true_expected_carried": 5, "actual_carried": 5, "actual_accessible": 2, "actual_historical": 0, "status": "PASS"}`
- `evidence_generation.item_count_tag_129`: status=`PASS` — `{"tag": "#bench:tag_129", "true_expected_carried": 5, "actual_carried": 5, "actual_accessible": 0, "actual_historical": 0, "status": "PASS"}`
- `evidence_generation.item_count_tag_256`: status=`PASS` — `{"tag": "#bench:tag_256", "true_expected_carried": 5, "actual_carried": 5, "actual_accessible": 0, "actual_historical": 0, "status": "PASS"}`
- `evidence_generation.item_count_tag_1000`: status=`PASS` — `{"tag": "#bench:tag_1000", "true_expected_carried": 5, "actual_carried": 5, "actual_accessible": 0, "actual_historical": 0, "status": "PASS"}`

