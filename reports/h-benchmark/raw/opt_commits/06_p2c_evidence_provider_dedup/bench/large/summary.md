# Aria H-Benchmark Summary — Tier `large`

- **Commit SHA**: `86eaee7+P2c`
- **JAR SHA-256**: `becbf52238280713954f1a8b3c5d52ffb7c284a1ec8b38e6aef83dfd3a6237f1`
- **Fixture SHA-256**: `78410b6da7890825febb44cc58ffbb9df67d864f3344b2659558d3fcc8a7ada0` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[2020778, 2020888, 2021003, 2021120, 2021235]` (distinct=`True`), warm JVM PID=`2021366`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13711` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10422` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 574.332 | 710.518 | N/A (raw only, N=5) | 774.722 | 680.483 | 6 (48 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 25.201 | 27.328 | N/A (raw only, N=5) | 28.578 | 27.267 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 0.501 | 0.679 | N/A (raw only, N=5) | 0.746 | 0.650 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 1.501 | 1.528 | N/A (raw only, N=5) | 1.572 | 1.528 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 0.423 | 0.492 | N/A (raw only, N=5) | 1.064 | 0.603 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 0.530 | 0.591 | N/A (raw only, N=5) | 1.108 | 0.685 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 0.770 | 0.877 | N/A (raw only, N=5) | 0.957 | 0.872 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.125 | 0.160 | N/A (raw only, N=5) | 0.184 | 0.157 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.234 | 0.262 | N/A (raw only, N=5) | 0.292 | 0.267 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.112 | 0.122 | N/A (raw only, N=5) | 0.137 | 0.121 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.098 | 0.103 | N/A (raw only, N=5) | 0.148 | 0.110 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.245 | 0.259 | N/A (raw only, N=5) | 0.627 | 0.329 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 0.903 | 1.087 | N/A (raw only, N=5) | 1.111 | 1.053 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 0.308 | 0.317 | N/A (raw only, N=5) | 0.363 | 0.324 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 0.750 | 0.767 | N/A (raw only, N=5) | 0.817 | 0.773 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 0.508 | 0.517 | N/A (raw only, N=5) | 6.593 | 1.875 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.343 | 0.385 | N/A (raw only, N=5) | 0.420 | 0.379 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.033 | 0.044 | N/A (raw only, N=5) | 0.048 | 0.042 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 1.611 | 1.652 | N/A (raw only, N=5) | 1.763 | 1.671 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 15.279 | 17.015 | N/A (raw only, N=5) | 17.445 | 16.708 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 1.203 | 1.322 | N/A (raw only, N=5) | 1.500 | 1.326 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 1.891 | 1.965 | N/A (raw only, N=5) | 2.142 | 1.986 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 1.602 | 1.710 | N/A (raw only, N=5) | 1.879 | 1.724 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 1.176 | 1.651 | N/A (raw only, N=5) | 1.676 | 1.470 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 1.109 | 1.158 | N/A (raw only, N=5) | 1.310 | 1.191 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 2.240 | 3.697 | N/A (raw only, N=5) | 3.785 | 3.413 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 0.359 | 0.385 | N/A (raw only, N=5) | 0.402 | 0.381 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 2.898 | 3.051 | N/A (raw only, N=5) | 3.228 | 3.052 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 6.358 | 8.758 | N/A (raw only, N=5) | 21.219 | 10.991 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 0.392 | 0.441 | N/A (raw only, N=5) | 0.656 | 0.503 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 0.411 | 0.436 | N/A (raw only, N=5) | 0.563 | 0.475 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 0.253 | 0.281 | N/A (raw only, N=5) | 0.360 | 0.302 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 0.302 | 0.319 | N/A (raw only, N=5) | 0.354 | 0.322 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 0.236 | 0.261 | N/A (raw only, N=5) | 0.298 | 0.263 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 0.267 | 0.285 | N/A (raw only, N=5) | 0.287 | 0.282 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 0.494 | 0.530 | N/A (raw only, N=5) | 0.602 | 0.539 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.584 | 0.621 | N/A (raw only, N=5) | 0.725 | 0.645 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.351 | 0.372 | N/A (raw only, N=5) | 0.389 | 0.370 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.483 | 0.491 | N/A (raw only, N=5) | 0.540 | 0.499 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 1.516 | 1.802 | N/A (raw only, N=5) | 1.891 | 1.749 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.874 | 0.928 | N/A (raw only, N=5) | 0.993 | 0.933 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.801 | 0.839 | N/A (raw only, N=5) | 0.885 | 0.840 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 0.736 | 0.788 | N/A (raw only, N=5) | 0.852 | 0.798 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 3.584 | 3.791 | N/A (raw only, N=5) | 4.327 | 3.853 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.099 | 0.111 | N/A (raw only, N=5) | 0.133 | 0.117 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.105 | 0.114 | N/A (raw only, N=5) | 0.130 | 0.116 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 0.392 | 0.416 | N/A (raw only, N=5) | 0.471 | 0.431 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.714 | 3.852 | N/A (raw only, N=5) | 3.900 | 3.814 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 38.705 | 40.408 | N/A (raw only, N=5) | 42.090 | 40.674 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.863 | 1.938 | N/A (raw only, N=5) | 2.149 | 1.954 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.229 | 0.260 | N/A (raw only, N=5) | 0.267 | 0.252 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.886 | 0.973 | N/A (raw only, N=5) | 1.004 | 0.965 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 1.312 | 1.401 | N/A (raw only, N=5) | 1.798 | 1.475 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 0.794 | 0.835 | N/A (raw only, N=5) | 0.860 | 0.829 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.991 | 2.012 | N/A (raw only, N=5) | 2.441 | 2.120 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.047 | 0.054 | N/A (raw only, N=5) | 0.055 | 0.052 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.256 | 1.360 | N/A (raw only, N=5) | 1.453 | 1.353 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.365 | 0.391 | N/A (raw only, N=5) | 0.539 | 0.418 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.588 | 0.697 | N/A (raw only, N=5) | 1.887 | 0.929 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.261 | 0.298 | N/A (raw only, N=5) | 0.628 | 0.357 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 62.537 | 66.102 | N/A (raw only, N=5) | 67.744 | 65.339 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 386.218 | 395.626 | N/A (raw only, N=5) | 460.422 | 405.642 | 4 (15 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[736.895, 774.722, 574.332, 710.518, 605.948]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[28.578, 25.201, 27.328, 26.758, 28.469]` ms
- `inventory_aggregation.count_concrete` (N=5): `[0.704, 0.620, 0.501, 0.679, 0.746]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[1.528, 1.501, 1.572, 1.507, 1.531]` ms
- `inventory_aggregation.inspect_full` (N=5): `[0.556, 0.483, 0.423, 1.064, 0.492]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[1.108, 0.540, 0.530, 0.591, 0.656]` ms
- `item_lookup.exact_id` (N=5): `[0.917, 0.770, 0.839, 0.957, 0.877]` ms
- `item_lookup.display_name` (N=5): `[0.184, 0.149, 0.125, 0.166, 0.160]` ms
- `item_lookup.tag_65` (N=5): `[0.287, 0.234, 0.257, 0.292, 0.262]` ms
- `item_lookup.tag_129` (N=5): `[0.137, 0.112, 0.123, 0.122, 0.113]` ms
- `item_lookup.tag_256` (N=5): `[0.148, 0.103, 0.104, 0.099, 0.098]` ms
- `item_lookup.tag_1000` (N=5): `[0.627, 0.260, 0.245, 0.259, 0.253]` ms
- `item_uses.iron_ingot` (N=5): `[1.111, 0.903, 1.067, 1.087, 1.095]` ms
- `item_uses.t1000_item_000` (N=5): `[0.363, 0.308, 0.309, 0.317, 0.324]` ms
- `item_uses.t256_item_000` (N=5): `[0.762, 0.750, 0.767, 0.817, 0.771]` ms
- `item_uses.tag_1000` (N=5): `[6.593, 0.516, 0.508, 1.238, 0.517]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.420, 0.343, 0.397, 0.349, 0.385]` ms
- `find_recipes.shield` (N=5): `[0.044, 0.045, 0.041, 0.033, 0.048]` ms
- `find_recipes.out_tag_1000` (N=5): `[1.763, 1.611, 1.690, 1.652, 1.637]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[17.445, 15.279, 17.358, 17.015, 16.445]` ms
- `material_shortfall.shield` (N=5): `[1.322, 1.203, 1.500, 1.343, 1.261]` ms
- `material_shortfall.tag_65` (N=5): `[2.142, 1.891, 1.911, 1.965, 2.019]` ms
- `material_shortfall.tag_129` (N=5): `[1.602, 1.647, 1.710, 1.785, 1.879]` ms
- `material_shortfall.tag_256` (N=5): `[1.195, 1.176, 1.651, 1.676, 1.651]` ms
- `material_shortfall.tag_1000` (N=5): `[1.158, 1.310, 1.150, 1.228, 1.109]` ms
- `material_shortfall.overlap_alloy` (N=5): `[3.785, 2.240, 3.611, 3.697, 3.731]` ms
- `material_shortfall.carried_unknown` (N=5): `[0.399, 0.402, 0.363, 0.385, 0.359]` ms
- `evidence_generation.held_item` (N=5): `[3.051, 2.931, 2.898, 3.150, 3.228]` ms
- `evidence_generation.item_uses` (N=5): `[21.219, 8.758, 6.358, 7.171, 11.448]` ms
- `evidence_generation.crafting_recipe` (N=5): `[0.656, 0.420, 0.441, 0.392, 0.606]` ms
- `evidence_generation.material_shortfall` (N=5): `[0.553, 0.436, 0.411, 0.412, 0.563]` ms
- `evidence_generation.item_count` (N=5): `[0.360, 0.281, 0.253, 0.281, 0.334]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[0.324, 0.319, 0.302, 0.312, 0.354]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[0.272, 0.298, 0.247, 0.261, 0.236]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[0.285, 0.267, 0.285, 0.287, 0.286]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[0.602, 0.494, 0.497, 0.530, 0.570]` ms
- `evidence_generation.chest_contents` (N=5): `[0.698, 0.584, 0.594, 0.621, 0.725]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.364, 0.372, 0.389, 0.351, 0.377]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.485, 0.540, 0.497, 0.491, 0.483]` ms
- `evidence_generation.identify_held_mod` (N=5): `[1.891, 1.655, 1.802, 1.516, 1.878]` ms
- `evidence_generation.targeted_block` (N=5): `[0.966, 0.904, 0.993, 0.874, 0.928]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.850, 0.822, 0.801, 0.885, 0.839]` ms
- `evidence_generation.exploration` (N=5): `[0.852, 0.782, 0.788, 0.736, 0.829]` ms
- `evidence_generation.machine_processing` (N=5): `[4.327, 3.712, 3.584, 3.791, 3.853]` ms
- `evidence_generation.process_heating` (N=5): `[0.130, 0.111, 0.099, 0.133, 0.109]` ms
- `evidence_generation.output_probability` (N=5): `[0.107, 0.130, 0.105, 0.122, 0.114]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[0.471, 0.414, 0.392, 0.416, 0.463]` ms
- `planning.prepare_turn_passthrough` (N=5): `[3.900, 3.741, 3.714, 3.863, 3.852]` ms
- `planning.prepare_turn_open_ended` (N=5): `[42.090, 38.705, 40.408, 40.260, 41.907]` ms
- `planning_tool.inspect_target` (N=5): `[1.884, 1.863, 2.149, 1.938, 1.939]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.267, 0.229, 0.263, 0.243, 0.260]` ms
- `planning_tool.identify_mod` (N=5): `[0.999, 0.973, 1.004, 0.886, 0.964]` ms
- `planning_tool.query_inventory` (N=5): `[1.401, 1.312, 1.528, 1.335, 1.798]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[0.860, 0.818, 0.838, 0.794, 0.835]` ms
- `planning_tool.query_recipe` (N=5): `[1.991, 2.152, 2.441, 2.002, 2.012]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.052, 0.055, 0.047, 0.054, 0.054]` ms
- `planning_tool.query_item_uses` (N=5): `[1.360, 1.317, 1.256, 1.376, 1.453]` ms
- `planning_tool.query_observations` (N=5): `[0.539, 0.409, 0.365, 0.388, 0.391]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[1.887, 0.588, 0.697, 0.875, 0.598]` ms
- `serialization_size.gson_bundle` (N=5): `[0.628, 0.275, 0.261, 0.298, 0.322]` ms
- `serialization_size.openai_http_loopback` (N=5): `[67.744, 62.537, 67.538, 62.771, 66.102]` ms
- `reload_index` (N=5): `[460.422, 395.626, 388.776, 397.168, 386.218]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 10 | 2 | 331.934 | 360.830 | 457.769 | 463.540 | 384.665 | 5 (62 ms) | `PASS` |
| `reload_index` | 10 | 2 | 302.417 | 323.374 | 340.077 | 342.244 | 320.745 | 6 (62 ms) | `PASS` |
| `item_lookup.exact_id` | 40 | 25 | 0.010 | 0.012 | 0.024 | 0.042 | 0.014 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 40 | 25 | 0.006 | 0.007 | 0.022 | 0.073 | 0.011 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 40 | 25 | 0.012 | 0.013 | 0.031 | 0.037 | 0.016 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 40 | 25 | 0.020 | 0.021 | 0.035 | 0.042 | 0.024 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 40 | 25 | 0.010 | 0.010 | 0.019 | 0.037 | 0.012 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 40 | 25 | 0.033 | 0.034 | 0.050 | 0.062 | 0.037 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 40 | 25 | 0.034 | 0.036 | 0.054 | 0.083 | 0.040 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 40 | 25 | 0.027 | 0.050 | 0.114 | 0.229 | 0.061 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 40 | 25 | 0.045 | 0.048 | 0.061 | 0.079 | 0.050 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 15 | 3 | 0.091 | 0.225 | 0.246 | 0.247 | 0.192 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 40 | 25 | 0.008 | 0.009 | 0.022 | 0.045 | 0.011 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 40 | 25 | 0.005 | 0.006 | 0.017 | 0.072 | 0.009 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 40 | 25 | 0.064 | 0.066 | 0.083 | 0.141 | 0.069 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 40 | 25 | 0.195 | 0.230 | 0.378 | 0.556 | 0.257 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 40 | 25 | 0.190 | 0.229 | 0.378 | 0.420 | 0.246 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 12 | 3 | 0.327 | 0.413 | 0.502 | 0.536 | 0.423 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 12 | 3 | 0.251 | 0.278 | 0.344 | 0.357 | 0.291 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 12 | 3 | 0.259 | 0.290 | 0.363 | 0.393 | 0.298 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 12 | 3 | 0.327 | 0.367 | 0.481 | 0.495 | 0.384 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 40 | 25 | 0.310 | 0.378 | 0.524 | 0.613 | 0.405 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 40 | 25 | 0.114 | 0.133 | 0.209 | 0.346 | 0.148 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 15 | 3 | 0.617 | 0.952 | 1.397 | 1.408 | 1.008 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 40 | 25 | 0.008 | 0.009 | 0.023 | 0.088 | 0.012 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 40 | 25 | 0.042 | 0.043 | 0.102 | 0.132 | 0.055 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 40 | 25 | 0.127 | 0.137 | 0.172 | 0.193 | 0.142 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 40 | 25 | 0.007 | 0.007 | 0.019 | 0.026 | 0.009 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 40 | 25 | 0.297 | 0.536 | 0.776 | 0.947 | 0.504 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 40 | 25 | 0.893 | 0.969 | 1.063 | 1.123 | 0.970 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 40 | 25 | 0.095 | 0.108 | 0.138 | 0.243 | 0.114 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 40 | 25 | 0.113 | 0.125 | 0.177 | 0.213 | 0.135 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 40 | 25 | 0.068 | 0.073 | 0.096 | 0.149 | 0.078 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 12 | 3 | 0.057 | 0.060 | 0.090 | 0.091 | 0.065 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 12 | 3 | 0.057 | 0.062 | 0.088 | 0.091 | 0.067 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 12 | 3 | 0.065 | 0.068 | 0.086 | 0.086 | 0.072 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 12 | 3 | 0.114 | 0.128 | 0.185 | 0.221 | 0.139 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 40 | 25 | 0.060 | 0.065 | 0.099 | 0.167 | 0.073 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 40 | 25 | 0.051 | 0.054 | 0.070 | 0.080 | 0.057 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 40 | 25 | 0.076 | 0.087 | 0.116 | 0.188 | 0.092 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 40 | 25 | 0.263 | 0.300 | 0.389 | 0.495 | 0.313 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 40 | 25 | 0.210 | 0.232 | 0.293 | 0.305 | 0.239 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 40 | 25 | 0.242 | 0.280 | 0.309 | 0.334 | 0.281 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 40 | 25 | 0.194 | 0.211 | 0.277 | 0.321 | 0.220 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 40 | 25 | 0.822 | 0.882 | 0.936 | 0.992 | 0.883 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 40 | 25 | 0.025 | 0.027 | 0.033 | 0.045 | 0.029 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 40 | 25 | 0.028 | 0.030 | 0.035 | 0.043 | 0.031 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 40 | 25 | 0.092 | 0.097 | 0.124 | 0.141 | 0.102 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 40 | 25 | 0.026 | 0.027 | 0.040 | 0.071 | 0.030 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 15 | 3 | 4.105 | 5.201 | 6.177 | 6.359 | 5.210 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 40 | 25 | 0.031 | 0.035 | 0.052 | 0.074 | 0.038 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 40 | 25 | 0.020 | 0.022 | 0.063 | 0.199 | 0.033 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 40 | 25 | 0.025 | 0.028 | 0.042 | 0.044 | 0.030 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 40 | 25 | 0.064 | 0.082 | 0.121 | 0.149 | 0.085 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 15 | 3 | 0.192 | 0.201 | 0.254 | 0.272 | 0.208 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 40 | 25 | 0.022 | 0.025 | 0.048 | 0.104 | 0.030 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 40 | 25 | 0.002 | 0.002 | 0.003 | 0.020 | 0.002 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 40 | 25 | 0.053 | 0.058 | 0.075 | 0.115 | 0.061 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 40 | 25 | 0.038 | 0.041 | 0.061 | 0.068 | 0.043 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 15 | 3 | 0.115 | 0.148 | 0.187 | 0.219 | 0.153 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 15 | 3 | 0.049 | 0.054 | 0.074 | 0.081 | 0.056 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 15 | 3 | 5.848 | 6.928 | 7.238 | 7.668 | 6.726 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=30000, recipes=60000, tags=4000)
- **Cold Fresh JVMs (N=5)**: median=`16.904 MiB` (`17725480` B), range=`[16.847, 16.932] MiB`, raw=`[16.932, 16.904, 16.893, 16.847, 16.919]` MiB
- **Warm JVM Trials (N=3)**: median=`16.876 MiB` (`17695800` B), range=`[16.836, 16.876] MiB`, raw=`[16.836, 16.876, 16.876]` MiB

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

