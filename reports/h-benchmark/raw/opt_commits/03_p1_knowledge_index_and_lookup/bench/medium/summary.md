# Aria H-Benchmark Summary — Tier `medium`

- **Commit SHA**: `3d65b39+P1`
- **JAR SHA-256**: `514f766b3df77b6421b71134bd9ab58bc9b3e312b398bd2c60bfc6094ce57d8a`
- **Fixture SHA-256**: `09597817836e946559a91e5cef9c7a53d6d548f4fcc8bffbe33ecede12604739` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[1984219, 1984291, 1984378, 1984453, 1984523]` (distinct=`True`), warm JVM PID=`1984598`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13668` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10387` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 311.682 | 318.811 | N/A (raw only, N=5) | 324.435 | 317.605 | 5 (36 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 28.870 | 29.284 | N/A (raw only, N=5) | 29.524 | 29.289 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 2.024 | 2.058 | N/A (raw only, N=5) | 2.103 | 2.067 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 1.650 | 1.833 | N/A (raw only, N=5) | 2.940 | 2.019 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 6.348 | 6.570 | N/A (raw only, N=5) | 6.735 | 6.550 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 7.584 | 7.761 | N/A (raw only, N=5) | 8.097 | 7.787 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 0.773 | 0.802 | N/A (raw only, N=5) | 0.880 | 0.812 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.159 | 0.165 | N/A (raw only, N=5) | 0.169 | 0.163 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.216 | 0.247 | N/A (raw only, N=5) | 0.323 | 0.263 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.088 | 0.108 | N/A (raw only, N=5) | 0.149 | 0.116 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.104 | 0.115 | N/A (raw only, N=5) | 0.118 | 0.113 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.228 | 0.270 | N/A (raw only, N=5) | 0.299 | 0.266 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 0.841 | 0.863 | N/A (raw only, N=5) | 1.010 | 0.894 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 0.129 | 0.155 | N/A (raw only, N=5) | 0.193 | 0.154 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 0.233 | 0.246 | N/A (raw only, N=5) | 0.369 | 0.274 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 0.435 | 0.455 | N/A (raw only, N=5) | 1.441 | 0.739 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.210 | 0.226 | N/A (raw only, N=5) | 0.261 | 0.228 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.031 | 0.034 | N/A (raw only, N=5) | 0.049 | 0.037 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 1.511 | 1.541 | N/A (raw only, N=5) | 1.658 | 1.578 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 19.498 | 19.575 | N/A (raw only, N=5) | 20.286 | 19.740 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 6.859 | 7.234 | N/A (raw only, N=5) | 7.287 | 7.109 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 4.267 | 4.335 | N/A (raw only, N=5) | 4.565 | 4.392 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 3.660 | 3.706 | N/A (raw only, N=5) | 3.878 | 3.731 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 2.962 | 3.137 | N/A (raw only, N=5) | 3.303 | 3.141 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 5.527 | 5.720 | N/A (raw only, N=5) | 6.771 | 5.882 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 6.795 | 7.111 | N/A (raw only, N=5) | 7.398 | 7.117 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 4.627 | 4.648 | N/A (raw only, N=5) | 4.859 | 4.685 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 3.312 | 3.364 | N/A (raw only, N=5) | 3.410 | 3.363 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 4.532 | 6.411 | N/A (raw only, N=5) | 6.593 | 5.709 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 3.882 | 4.025 | N/A (raw only, N=5) | 4.111 | 3.999 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 5.917 | 6.029 | N/A (raw only, N=5) | 6.294 | 6.100 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 2.913 | 2.937 | N/A (raw only, N=5) | 3.173 | 2.999 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 3.324 | 3.476 | N/A (raw only, N=5) | 3.690 | 3.500 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 2.328 | 2.504 | N/A (raw only, N=5) | 3.505 | 2.827 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 2.404 | 2.612 | N/A (raw only, N=5) | 7.632 | 3.687 | 1 (4 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 3.601 | 3.727 | N/A (raw only, N=5) | 5.343 | 4.095 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.613 | 0.632 | N/A (raw only, N=5) | 5.160 | 1.583 | 1 (4 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.377 | 0.445 | N/A (raw only, N=5) | 0.665 | 0.472 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.500 | 0.518 | N/A (raw only, N=5) | 0.674 | 0.546 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 1.850 | 1.913 | N/A (raw only, N=5) | 2.264 | 1.971 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.741 | 0.818 | N/A (raw only, N=5) | 0.834 | 0.794 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.764 | 0.806 | N/A (raw only, N=5) | 0.839 | 0.806 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 1.019 | 1.029 | N/A (raw only, N=5) | 1.202 | 1.066 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 1.940 | 1.977 | N/A (raw only, N=5) | 2.101 | 2.000 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.106 | 0.109 | N/A (raw only, N=5) | 0.119 | 0.111 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.109 | 0.121 | N/A (raw only, N=5) | 0.141 | 0.123 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 4.294 | 5.382 | N/A (raw only, N=5) | 5.675 | 5.059 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.851 | 4.009 | N/A (raw only, N=5) | 4.114 | 3.999 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 44.015 | 44.816 | N/A (raw only, N=5) | 45.763 | 44.853 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.763 | 1.781 | N/A (raw only, N=5) | 2.252 | 1.883 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.219 | 0.254 | N/A (raw only, N=5) | 0.288 | 0.257 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.862 | 0.949 | N/A (raw only, N=5) | 1.065 | 0.955 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 4.351 | 4.387 | N/A (raw only, N=5) | 4.391 | 4.375 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 4.439 | 4.880 | N/A (raw only, N=5) | 4.944 | 4.781 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 2.051 | 2.076 | N/A (raw only, N=5) | 2.545 | 2.175 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.045 | 0.049 | N/A (raw only, N=5) | 0.342 | 0.109 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.139 | 1.177 | N/A (raw only, N=5) | 1.227 | 1.188 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.378 | 0.383 | N/A (raw only, N=5) | 0.421 | 0.391 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.522 | 0.546 | N/A (raw only, N=5) | 0.586 | 0.550 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.224 | 0.248 | N/A (raw only, N=5) | 0.279 | 0.252 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 62.817 | 66.247 | N/A (raw only, N=5) | 67.438 | 65.891 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 168.930 | 172.857 | N/A (raw only, N=5) | 174.906 | 172.577 | 0 (0 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[314.251, 311.682, 324.435, 318.811, 318.844]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[28.870, 29.284, 29.524, 29.494, 29.271]` ms
- `inventory_aggregation.count_concrete` (N=5): `[2.058, 2.095, 2.103, 2.024, 2.055]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[2.940, 1.833, 1.650, 1.754, 1.918]` ms
- `inventory_aggregation.inspect_full` (N=5): `[6.348, 6.635, 6.460, 6.735, 6.570]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[7.584, 8.097, 7.648, 7.761, 7.844]` ms
- `item_lookup.exact_id` (N=5): `[0.773, 0.831, 0.880, 0.776, 0.802]` ms
- `item_lookup.display_name` (N=5): `[0.169, 0.159, 0.165, 0.165, 0.159]` ms
- `item_lookup.tag_65` (N=5): `[0.247, 0.323, 0.303, 0.228, 0.216]` ms
- `item_lookup.tag_129` (N=5): `[0.108, 0.149, 0.088, 0.135, 0.101]` ms
- `item_lookup.tag_256` (N=5): `[0.104, 0.117, 0.114, 0.118, 0.115]` ms
- `item_lookup.tag_1000` (N=5): `[0.228, 0.299, 0.285, 0.248, 0.270]` ms
- `item_uses.iron_ingot` (N=5): `[0.862, 1.010, 0.895, 0.863, 0.841]` ms
- `item_uses.t1000_item_000` (N=5): `[0.193, 0.161, 0.129, 0.155, 0.132]` ms
- `item_uses.t256_item_000` (N=5): `[0.235, 0.288, 0.233, 0.246, 0.369]` ms
- `item_uses.tag_1000` (N=5): `[0.454, 0.907, 0.435, 0.455, 1.441]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.261, 0.226, 0.210, 0.235, 0.210]` ms
- `find_recipes.shield` (N=5): `[0.042, 0.049, 0.031, 0.031, 0.034]` ms
- `find_recipes.out_tag_1000` (N=5): `[1.540, 1.658, 1.639, 1.511, 1.541]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[19.569, 20.286, 19.575, 19.770, 19.498]` ms
- `material_shortfall.shield` (N=5): `[7.241, 7.287, 6.924, 6.859, 7.234]` ms
- `material_shortfall.tag_65` (N=5): `[4.493, 4.565, 4.298, 4.267, 4.335]` ms
- `material_shortfall.tag_129` (N=5): `[3.660, 3.662, 3.706, 3.750, 3.878]` ms
- `material_shortfall.tag_256` (N=5): `[3.303, 2.962, 3.137, 3.209, 3.097]` ms
- `material_shortfall.tag_1000` (N=5): `[5.720, 6.771, 5.643, 5.527, 5.747]` ms
- `material_shortfall.overlap_alloy` (N=5): `[7.111, 7.398, 6.795, 6.941, 7.340]` ms
- `material_shortfall.carried_unknown` (N=5): `[4.627, 4.648, 4.635, 4.656, 4.859]` ms
- `evidence_generation.held_item` (N=5): `[3.364, 3.323, 3.410, 3.407, 3.312]` ms
- `evidence_generation.item_uses` (N=5): `[6.593, 4.572, 6.437, 6.411, 4.532]` ms
- `evidence_generation.crafting_recipe` (N=5): `[4.026, 3.882, 4.025, 3.952, 4.111]` ms
- `evidence_generation.material_shortfall` (N=5): `[6.273, 5.917, 5.989, 6.029, 6.294]` ms
- `evidence_generation.item_count` (N=5): `[3.173, 2.937, 2.913, 2.920, 3.054]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[3.476, 3.470, 3.538, 3.324, 3.690]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[3.505, 2.328, 2.504, 3.357, 2.444]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[3.373, 2.414, 2.404, 7.632, 2.612]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[4.158, 3.643, 3.601, 5.343, 3.727]` ms
- `evidence_generation.chest_contents` (N=5): `[0.631, 5.160, 0.632, 0.879, 0.613]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.420, 0.456, 0.445, 0.665, 0.377]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.506, 0.532, 0.518, 0.674, 0.500]` ms
- `evidence_generation.identify_held_mod` (N=5): `[1.913, 1.957, 1.850, 2.264, 1.869]` ms
- `evidence_generation.targeted_block` (N=5): `[0.832, 0.741, 0.818, 0.834, 0.747]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.824, 0.806, 0.800, 0.839, 0.764]` ms
- `evidence_generation.exploration` (N=5): `[1.024, 1.058, 1.202, 1.019, 1.029]` ms
- `evidence_generation.machine_processing` (N=5): `[2.006, 1.940, 2.101, 1.976, 1.977]` ms
- `evidence_generation.process_heating` (N=5): `[0.113, 0.108, 0.119, 0.109, 0.106]` ms
- `evidence_generation.output_probability` (N=5): `[0.121, 0.109, 0.125, 0.118, 0.141]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[5.565, 4.294, 4.381, 5.382, 5.675]` ms
- `planning.prepare_turn_passthrough` (N=5): `[3.851, 4.114, 4.090, 3.930, 4.009]` ms
- `planning.prepare_turn_open_ended` (N=5): `[45.636, 44.816, 45.763, 44.037, 44.015]` ms
- `planning_tool.inspect_target` (N=5): `[1.781, 2.252, 1.778, 1.841, 1.763]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.285, 0.254, 0.288, 0.238, 0.219]` ms
- `planning_tool.identify_mod` (N=5): `[0.949, 0.862, 1.065, 0.950, 0.949]` ms
- `planning_tool.query_inventory` (N=5): `[4.388, 4.391, 4.356, 4.351, 4.387]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[4.944, 4.756, 4.439, 4.885, 4.880]` ms
- `planning_tool.query_recipe` (N=5): `[2.545, 2.051, 2.140, 2.064, 2.076]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.061, 0.342, 0.049, 0.047, 0.045]` ms
- `planning_tool.query_item_uses` (N=5): `[1.175, 1.177, 1.227, 1.222, 1.139]` ms
- `planning_tool.query_observations` (N=5): `[0.392, 0.378, 0.421, 0.383, 0.381]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.539, 0.546, 0.558, 0.586, 0.522]` ms
- `serialization_size.gson_bundle` (N=5): `[0.279, 0.270, 0.239, 0.248, 0.224]` ms
- `serialization_size.openai_http_loopback` (N=5): `[67.438, 66.247, 62.817, 66.071, 66.879]` ms
- `reload_index` (N=5): `[168.930, 174.319, 171.875, 174.906, 172.857]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 12 | 2 | 139.555 | 145.058 | 161.928 | 177.175 | 147.401 | 3 (21 ms) | `PASS` |
| `reload_index` | 12 | 2 | 139.321 | 144.064 | 150.348 | 151.374 | 144.195 | 3 (18 ms) | `PASS` |
| `item_lookup.exact_id` | 60 | 35 | 0.010 | 0.011 | 0.023 | 0.029 | 0.013 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 60 | 35 | 0.005 | 0.006 | 0.016 | 0.065 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 60 | 35 | 0.005 | 0.007 | 0.022 | 0.086 | 0.012 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 60 | 35 | 0.007 | 0.007 | 0.013 | 0.019 | 0.008 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 60 | 35 | 0.010 | 0.010 | 0.022 | 0.059 | 0.012 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 60 | 35 | 0.032 | 0.033 | 0.057 | 0.073 | 0.036 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 60 | 35 | 0.024 | 0.027 | 0.042 | 0.072 | 0.029 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 60 | 35 | 0.011 | 0.014 | 0.040 | 0.093 | 0.019 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 60 | 35 | 0.019 | 0.021 | 0.042 | 0.076 | 0.025 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 25 | 5 | 0.041 | 0.051 | 0.182 | 0.183 | 0.096 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 60 | 35 | 0.007 | 0.008 | 0.018 | 0.023 | 0.009 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 60 | 35 | 0.005 | 0.005 | 0.017 | 0.054 | 0.007 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 60 | 35 | 0.062 | 0.064 | 0.111 | 0.208 | 0.073 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 60 | 35 | 1.520 | 1.623 | 1.791 | 9.086 | 1.763 | 1 (7 ms) | `PASS` |
| `material_shortfall.shield` | 60 | 35 | 1.649 | 1.747 | 1.866 | 1.890 | 1.753 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 15 | 4 | 1.354 | 1.385 | 1.489 | 1.576 | 1.398 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 15 | 4 | 1.341 | 1.382 | 1.472 | 1.519 | 1.392 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 15 | 4 | 1.381 | 1.433 | 1.517 | 1.524 | 1.443 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 15 | 4 | 2.559 | 2.592 | 3.061 | 3.093 | 2.664 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 60 | 35 | 1.769 | 1.848 | 2.017 | 10.267 | 2.002 | 1 (8 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 60 | 35 | 2.013 | 2.290 | 2.748 | 2.792 | 2.295 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 25 | 5 | 2.424 | 2.462 | 2.745 | 2.854 | 2.492 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 60 | 35 | 0.139 | 0.145 | 0.162 | 0.187 | 0.148 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 60 | 35 | 0.576 | 0.592 | 0.674 | 0.779 | 0.601 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 60 | 35 | 1.050 | 1.078 | 1.144 | 7.766 | 1.198 | 1 (6 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 60 | 35 | 1.115 | 1.180 | 1.425 | 1.479 | 1.225 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 60 | 35 | 0.263 | 0.293 | 0.374 | 0.409 | 0.308 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 60 | 35 | 0.508 | 0.552 | 0.632 | 0.746 | 0.564 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 60 | 35 | 0.735 | 0.791 | 1.010 | 1.030 | 0.876 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 60 | 35 | 1.554 | 1.611 | 1.655 | 1.671 | 1.612 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 60 | 35 | 0.664 | 0.789 | 1.595 | 4.574 | 1.058 | 1 (3 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 15 | 4 | 0.958 | 0.973 | 1.005 | 1.015 | 0.977 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 15 | 4 | 1.006 | 1.022 | 1.049 | 1.057 | 1.024 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 15 | 4 | 1.068 | 1.083 | 1.119 | 1.130 | 1.089 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 15 | 4 | 2.633 | 2.662 | 2.729 | 2.826 | 2.670 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 60 | 35 | 0.058 | 0.062 | 0.080 | 0.083 | 0.064 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 60 | 35 | 0.051 | 0.053 | 0.068 | 0.098 | 0.056 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 60 | 35 | 0.064 | 0.072 | 0.109 | 0.202 | 0.079 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 60 | 35 | 0.326 | 0.349 | 0.456 | 0.596 | 0.363 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 60 | 35 | 0.194 | 0.207 | 0.234 | 0.288 | 0.213 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 60 | 35 | 0.240 | 0.274 | 0.308 | 0.324 | 0.278 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 60 | 35 | 0.256 | 0.277 | 0.341 | 0.406 | 0.283 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 60 | 35 | 0.332 | 0.356 | 0.528 | 0.567 | 0.380 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 60 | 35 | 0.027 | 0.029 | 0.042 | 0.049 | 0.031 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 60 | 35 | 0.030 | 0.031 | 0.038 | 0.051 | 0.032 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 60 | 35 | 1.543 | 1.591 | 1.632 | 1.651 | 1.590 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 60 | 35 | 0.025 | 0.026 | 0.034 | 0.058 | 0.028 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 25 | 5 | 4.591 | 5.051 | 6.189 | 9.312 | 5.325 | 1 (4 ms) | `PASS` |
| `planning_tool.inspect_target` | 60 | 35 | 0.032 | 0.036 | 0.059 | 0.601 | 0.049 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 60 | 35 | 0.015 | 0.017 | 0.036 | 0.051 | 0.019 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 60 | 35 | 0.025 | 0.031 | 0.065 | 0.189 | 0.037 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 60 | 35 | 0.663 | 0.710 | 0.739 | 1.058 | 0.716 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 25 | 5 | 2.413 | 2.441 | 2.469 | 2.495 | 2.441 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 60 | 35 | 0.016 | 0.018 | 0.040 | 0.078 | 0.023 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 60 | 35 | 0.002 | 0.002 | 0.003 | 0.022 | 0.002 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 60 | 35 | 0.038 | 0.043 | 0.060 | 0.117 | 0.046 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 60 | 35 | 0.033 | 0.036 | 0.068 | 0.104 | 0.042 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 25 | 5 | 0.083 | 0.113 | 0.191 | 0.201 | 0.120 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 25 | 5 | 0.041 | 0.045 | 0.061 | 0.075 | 0.048 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | 5 | 5.948 | 6.907 | 7.008 | 7.041 | 6.704 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=12000, recipes=25000, tags=2000)
- **Cold Fresh JVMs (N=5)**: median=`9.138 MiB` (`9582176` B), range=`[9.138, 9.138] MiB`, raw=`[9.138, 9.138, 9.138, 9.138, 9.138]` MiB
- **Warm JVM Trials (N=3)**: median=`9.134 MiB` (`9577672` B), range=`[9.134, 9.169] MiB`, raw=`[9.169, 9.134, 9.134]` MiB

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

