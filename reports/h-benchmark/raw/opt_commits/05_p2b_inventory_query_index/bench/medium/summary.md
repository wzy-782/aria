# Aria H-Benchmark Summary — Tier `medium`

- **Commit SHA**: `4eb345b+P2b`
- **JAR SHA-256**: `046427f0122645e7101053c3f72bcb7da5257f32d4a4b28d942cac8d73b61a72`
- **Fixture SHA-256**: `09597817836e946559a91e5cef9c7a53d6d548f4fcc8bffbe33ecede12604739` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[2011990, 2012063, 2012134, 2012207, 2012278]` (distinct=`True`), warm JVM PID=`2012365`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13668` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10387` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 308.121 | 321.153 | N/A (raw only, N=5) | 337.387 | 321.986 | 5 (36 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 20.251 | 21.043 | N/A (raw only, N=5) | 21.110 | 20.854 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 0.375 | 0.397 | N/A (raw only, N=5) | 0.462 | 0.402 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 1.361 | 1.495 | N/A (raw only, N=5) | 1.609 | 1.481 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 0.348 | 0.392 | N/A (raw only, N=5) | 0.404 | 0.382 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 0.468 | 0.503 | N/A (raw only, N=5) | 0.573 | 0.512 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 0.780 | 0.855 | N/A (raw only, N=5) | 0.937 | 0.862 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.134 | 0.155 | N/A (raw only, N=5) | 0.163 | 0.150 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.223 | 0.252 | N/A (raw only, N=5) | 0.281 | 0.253 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.119 | 0.151 | N/A (raw only, N=5) | 0.329 | 0.175 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.099 | 0.113 | N/A (raw only, N=5) | 0.128 | 0.114 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.244 | 0.295 | N/A (raw only, N=5) | 0.334 | 0.293 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 0.920 | 1.028 | N/A (raw only, N=5) | 1.654 | 1.128 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 0.160 | 0.193 | N/A (raw only, N=5) | 0.389 | 0.247 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 0.229 | 0.260 | N/A (raw only, N=5) | 0.299 | 0.263 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 0.432 | 0.485 | N/A (raw only, N=5) | 1.694 | 0.717 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.240 | 0.306 | N/A (raw only, N=5) | 0.335 | 0.290 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.032 | 0.036 | N/A (raw only, N=5) | 0.054 | 0.040 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 1.495 | 1.615 | N/A (raw only, N=5) | 1.714 | 1.601 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 16.298 | 16.451 | N/A (raw only, N=5) | 16.649 | 16.462 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 1.269 | 1.291 | N/A (raw only, N=5) | 1.457 | 1.339 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 1.764 | 1.905 | N/A (raw only, N=5) | 2.006 | 1.886 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 1.708 | 1.742 | N/A (raw only, N=5) | 1.941 | 1.801 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 1.303 | 1.697 | N/A (raw only, N=5) | 1.768 | 1.568 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 1.120 | 1.212 | N/A (raw only, N=5) | 1.490 | 1.288 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 2.204 | 2.258 | N/A (raw only, N=5) | 2.502 | 2.326 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 0.395 | 0.413 | N/A (raw only, N=5) | 0.471 | 0.423 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 2.657 | 3.060 | N/A (raw only, N=5) | 3.101 | 2.913 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 5.435 | 5.466 | N/A (raw only, N=5) | 6.575 | 5.715 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 0.380 | 0.398 | N/A (raw only, N=5) | 0.466 | 0.407 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 0.483 | 0.506 | N/A (raw only, N=5) | 0.530 | 0.510 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 0.263 | 0.284 | N/A (raw only, N=5) | 0.344 | 0.294 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 0.408 | 0.499 | N/A (raw only, N=5) | 0.554 | 0.476 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 0.293 | 0.330 | N/A (raw only, N=5) | 0.532 | 0.395 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 0.272 | 0.302 | N/A (raw only, N=5) | 0.738 | 0.462 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 0.560 | 0.588 | N/A (raw only, N=5) | 2.333 | 1.263 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.607 | 0.625 | N/A (raw only, N=5) | 0.729 | 0.643 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.356 | 0.425 | N/A (raw only, N=5) | 0.480 | 0.420 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.436 | 0.463 | N/A (raw only, N=5) | 0.483 | 0.460 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 1.461 | 1.478 | N/A (raw only, N=5) | 1.530 | 1.487 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.837 | 0.867 | N/A (raw only, N=5) | 0.895 | 0.865 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.846 | 0.857 | N/A (raw only, N=5) | 0.875 | 0.859 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 0.718 | 0.761 | N/A (raw only, N=5) | 0.800 | 0.761 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 2.042 | 2.092 | N/A (raw only, N=5) | 2.184 | 2.101 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.099 | 0.104 | N/A (raw only, N=5) | 0.129 | 0.112 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.109 | 0.112 | N/A (raw only, N=5) | 0.116 | 0.112 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 0.478 | 0.495 | N/A (raw only, N=5) | 0.524 | 0.495 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.982 | 3.996 | N/A (raw only, N=5) | 4.205 | 4.035 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 39.997 | 40.531 | N/A (raw only, N=5) | 41.075 | 40.625 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.845 | 1.984 | N/A (raw only, N=5) | 2.493 | 2.053 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.223 | 0.234 | N/A (raw only, N=5) | 0.391 | 0.289 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.856 | 0.946 | N/A (raw only, N=5) | 1.274 | 0.980 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 1.207 | 1.257 | N/A (raw only, N=5) | 1.449 | 1.293 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 0.844 | 0.874 | N/A (raw only, N=5) | 0.896 | 0.870 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.904 | 2.085 | N/A (raw only, N=5) | 7.691 | 3.168 | 1 (5 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.046 | 0.052 | N/A (raw only, N=5) | 0.066 | 0.054 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.301 | 1.333 | N/A (raw only, N=5) | 1.372 | 1.333 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.383 | 0.406 | N/A (raw only, N=5) | 0.419 | 0.402 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.567 | 0.587 | N/A (raw only, N=5) | 0.673 | 0.606 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.267 | 0.273 | N/A (raw only, N=5) | 0.285 | 0.274 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 62.038 | 63.736 | N/A (raw only, N=5) | 69.114 | 64.353 | 1 (5 ms) | `PASS` |
| `reload_index` | 5 | 0 | 166.872 | 169.492 | N/A (raw only, N=5) | 232.835 | 182.352 | 0 (0 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[337.387, 308.121, 316.480, 321.153, 326.790]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[20.251, 21.101, 21.043, 20.762, 21.110]` ms
- `inventory_aggregation.count_concrete` (N=5): `[0.397, 0.376, 0.399, 0.375, 0.462]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[1.395, 1.361, 1.546, 1.609, 1.495]` ms
- `inventory_aggregation.inspect_full` (N=5): `[0.396, 0.370, 0.404, 0.392, 0.348]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[0.468, 0.532, 0.573, 0.503, 0.487]` ms
- `item_lookup.exact_id` (N=5): `[0.808, 0.855, 0.780, 0.931, 0.937]` ms
- `item_lookup.display_name` (N=5): `[0.155, 0.163, 0.134, 0.159, 0.141]` ms
- `item_lookup.tag_65` (N=5): `[0.252, 0.269, 0.223, 0.281, 0.240]` ms
- `item_lookup.tag_129` (N=5): `[0.329, 0.151, 0.120, 0.119, 0.159]` ms
- `item_lookup.tag_256` (N=5): `[0.099, 0.122, 0.128, 0.108, 0.113]` ms
- `item_lookup.tag_1000` (N=5): `[0.244, 0.290, 0.295, 0.302, 0.334]` ms
- `item_uses.iron_ingot` (N=5): `[1.654, 1.028, 0.920, 1.005, 1.032]` ms
- `item_uses.t1000_item_000` (N=5): `[0.389, 0.193, 0.160, 0.322, 0.170]` ms
- `item_uses.t256_item_000` (N=5): `[0.260, 0.229, 0.269, 0.299, 0.256]` ms
- `item_uses.tag_1000` (N=5): `[1.694, 0.491, 0.432, 0.484, 0.485]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.335, 0.240, 0.306, 0.261, 0.308]` ms
- `find_recipes.shield` (N=5): `[0.043, 0.036, 0.032, 0.033, 0.054]` ms
- `find_recipes.out_tag_1000` (N=5): `[1.495, 1.546, 1.615, 1.714, 1.636]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[16.451, 16.419, 16.298, 16.649, 16.496]` ms
- `material_shortfall.shield` (N=5): `[1.403, 1.457, 1.291, 1.269, 1.277]` ms
- `material_shortfall.tag_65` (N=5): `[2.006, 1.905, 1.968, 1.789, 1.764]` ms
- `material_shortfall.tag_129` (N=5): `[1.941, 1.742, 1.725, 1.889, 1.708]` ms
- `material_shortfall.tag_256` (N=5): `[1.717, 1.768, 1.697, 1.303, 1.355]` ms
- `material_shortfall.tag_1000` (N=5): `[1.212, 1.120, 1.168, 1.490, 1.448]` ms
- `material_shortfall.overlap_alloy` (N=5): `[2.204, 2.440, 2.258, 2.502, 2.228]` ms
- `material_shortfall.carried_unknown` (N=5): `[0.409, 0.413, 0.395, 0.471, 0.428]` ms
- `evidence_generation.held_item` (N=5): `[3.060, 2.684, 3.101, 2.657, 3.065]` ms
- `evidence_generation.item_uses` (N=5): `[6.575, 5.653, 5.445, 5.466, 5.435]` ms
- `evidence_generation.crafting_recipe` (N=5): `[0.466, 0.405, 0.380, 0.387, 0.398]` ms
- `evidence_generation.material_shortfall` (N=5): `[0.530, 0.524, 0.506, 0.483, 0.506]` ms
- `evidence_generation.item_count` (N=5): `[0.344, 0.266, 0.263, 0.312, 0.284]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[0.408, 0.505, 0.414, 0.554, 0.499]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[0.313, 0.330, 0.293, 0.505, 0.532]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[0.293, 0.302, 0.272, 0.706, 0.738]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[0.588, 0.569, 0.560, 2.333, 2.262]` ms
- `evidence_generation.chest_contents` (N=5): `[0.640, 0.625, 0.613, 0.729, 0.607]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.440, 0.425, 0.401, 0.480, 0.356]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.464, 0.483, 0.463, 0.436, 0.452]` ms
- `evidence_generation.identify_held_mod` (N=5): `[1.530, 1.493, 1.478, 1.473, 1.461]` ms
- `evidence_generation.targeted_block` (N=5): `[0.867, 0.837, 0.870, 0.895, 0.858]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.846, 0.875, 0.856, 0.857, 0.864]` ms
- `evidence_generation.exploration` (N=5): `[0.718, 0.761, 0.800, 0.772, 0.753]` ms
- `evidence_generation.machine_processing` (N=5): `[2.184, 2.048, 2.042, 2.092, 2.136]` ms
- `evidence_generation.process_heating` (N=5): `[0.126, 0.099, 0.129, 0.104, 0.101]` ms
- `evidence_generation.output_probability` (N=5): `[0.115, 0.110, 0.109, 0.112, 0.116]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[0.524, 0.496, 0.495, 0.482, 0.478]` ms
- `planning.prepare_turn_passthrough` (N=5): `[4.205, 3.994, 3.996, 3.982, 3.999]` ms
- `planning.prepare_turn_open_ended` (N=5): `[41.075, 40.531, 40.461, 39.997, 41.063]` ms
- `planning_tool.inspect_target` (N=5): `[1.984, 2.090, 1.845, 2.493, 1.854]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.234, 0.230, 0.223, 0.391, 0.369]` ms
- `planning_tool.identify_mod` (N=5): `[0.856, 1.274, 0.946, 0.862, 0.961]` ms
- `planning_tool.query_inventory` (N=5): `[1.449, 1.257, 1.207, 1.327, 1.227]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[0.844, 0.852, 0.885, 0.896, 0.874]` ms
- `planning_tool.query_recipe` (N=5): `[7.691, 2.035, 1.904, 2.126, 2.085]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.052, 0.048, 0.060, 0.046, 0.066]` ms
- `planning_tool.query_item_uses` (N=5): `[1.321, 1.301, 1.372, 1.338, 1.333]` ms
- `planning_tool.query_observations` (N=5): `[0.419, 0.406, 0.408, 0.383, 0.394]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.582, 0.587, 0.567, 0.673, 0.619]` ms
- `serialization_size.gson_bundle` (N=5): `[0.270, 0.285, 0.267, 0.273, 0.277]` ms
- `serialization_size.openai_http_loopback` (N=5): `[62.660, 69.114, 64.215, 62.038, 63.736]` ms
- `reload_index` (N=5): `[232.835, 173.641, 169.492, 166.872, 168.920]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 12 | 2 | 136.508 | 145.815 | 166.810 | 171.053 | 149.903 | 2 (16 ms) | `PASS` |
| `reload_index` | 12 | 2 | 138.379 | 141.019 | 162.448 | 182.086 | 144.934 | 6 (25 ms) | `PASS` |
| `item_lookup.exact_id` | 60 | 35 | 0.010 | 0.011 | 0.027 | 0.039 | 0.013 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 60 | 35 | 0.005 | 0.006 | 0.022 | 0.050 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 60 | 35 | 0.005 | 0.006 | 0.028 | 0.277 | 0.014 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 60 | 35 | 0.007 | 0.007 | 0.015 | 0.026 | 0.008 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 60 | 35 | 0.010 | 0.010 | 0.024 | 0.072 | 0.013 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 60 | 35 | 0.032 | 0.033 | 0.057 | 0.072 | 0.036 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 60 | 35 | 0.025 | 0.028 | 0.048 | 0.153 | 0.033 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 60 | 35 | 0.011 | 0.013 | 0.034 | 0.095 | 0.019 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 60 | 35 | 0.020 | 0.022 | 0.058 | 0.269 | 0.030 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 25 | 5 | 0.039 | 0.047 | 0.064 | 0.117 | 0.051 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 60 | 35 | 0.007 | 0.007 | 0.026 | 0.081 | 0.011 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 60 | 35 | 0.005 | 0.005 | 0.018 | 0.024 | 0.006 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 60 | 35 | 0.060 | 0.062 | 0.088 | 0.231 | 0.070 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 60 | 35 | 0.181 | 0.244 | 0.365 | 0.563 | 0.254 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 60 | 35 | 0.169 | 0.211 | 0.370 | 0.547 | 0.231 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 15 | 4 | 0.265 | 0.344 | 0.506 | 0.632 | 0.361 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 15 | 4 | 0.421 | 0.448 | 0.456 | 0.459 | 0.441 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 15 | 4 | 0.430 | 0.448 | 0.481 | 0.517 | 0.452 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 15 | 4 | 0.498 | 0.558 | 0.771 | 0.797 | 0.596 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 60 | 35 | 0.268 | 0.311 | 0.433 | 0.615 | 0.328 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 60 | 35 | 0.113 | 0.124 | 0.207 | 0.253 | 0.136 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 25 | 5 | 0.318 | 0.386 | 0.514 | 0.557 | 0.401 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 60 | 35 | 0.008 | 0.009 | 0.022 | 0.093 | 0.012 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 60 | 35 | 0.041 | 0.043 | 0.108 | 0.126 | 0.054 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 60 | 35 | 0.041 | 0.052 | 0.155 | 0.408 | 0.081 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 60 | 35 | 0.007 | 0.007 | 0.025 | 0.027 | 0.009 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 60 | 35 | 0.248 | 0.487 | 0.582 | 0.608 | 0.448 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 60 | 35 | 0.450 | 0.482 | 0.625 | 0.760 | 0.505 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 60 | 35 | 0.100 | 0.104 | 0.126 | 0.163 | 0.109 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 60 | 35 | 0.125 | 0.133 | 0.164 | 0.384 | 0.142 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 60 | 35 | 0.074 | 0.079 | 0.102 | 0.125 | 0.083 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 15 | 4 | 0.069 | 0.076 | 0.099 | 0.102 | 0.081 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 15 | 4 | 0.079 | 0.082 | 0.087 | 0.088 | 0.083 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 15 | 4 | 0.105 | 0.111 | 0.127 | 0.129 | 0.112 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 15 | 4 | 0.260 | 0.272 | 0.292 | 0.316 | 0.275 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 60 | 35 | 0.058 | 0.063 | 0.091 | 0.096 | 0.066 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 60 | 35 | 0.050 | 0.052 | 0.066 | 0.084 | 0.054 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 60 | 35 | 0.065 | 0.079 | 0.131 | 12.030 | 0.285 | 1 (11 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 60 | 35 | 0.258 | 0.292 | 0.400 | 0.591 | 0.308 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 60 | 35 | 0.190 | 0.205 | 0.260 | 0.312 | 0.212 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 60 | 35 | 0.219 | 0.298 | 0.339 | 0.351 | 0.297 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 60 | 35 | 0.183 | 0.199 | 0.233 | 0.439 | 0.207 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 60 | 35 | 0.358 | 0.384 | 0.681 | 0.716 | 0.425 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 60 | 35 | 0.025 | 0.026 | 0.032 | 0.052 | 0.027 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 60 | 35 | 0.026 | 0.028 | 0.035 | 0.044 | 0.029 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 60 | 35 | 0.091 | 0.096 | 0.128 | 0.153 | 0.102 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 60 | 35 | 0.025 | 0.026 | 0.040 | 0.076 | 0.028 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 25 | 5 | 3.474 | 4.081 | 4.654 | 5.063 | 4.121 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 60 | 35 | 0.029 | 0.115 | 0.149 | 0.177 | 0.085 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 60 | 35 | 0.015 | 0.016 | 0.034 | 0.042 | 0.019 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 60 | 35 | 0.026 | 0.030 | 0.058 | 0.076 | 0.034 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 60 | 35 | 0.060 | 0.065 | 0.085 | 0.161 | 0.071 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 25 | 5 | 0.151 | 0.156 | 0.176 | 0.182 | 0.160 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 60 | 35 | 0.020 | 0.023 | 0.039 | 0.065 | 0.026 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 60 | 35 | 0.002 | 0.002 | 0.006 | 0.019 | 0.003 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 60 | 35 | 0.047 | 0.052 | 0.068 | 0.124 | 0.055 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 60 | 35 | 0.034 | 0.038 | 0.069 | 0.097 | 0.043 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 25 | 5 | 0.099 | 0.120 | 0.226 | 0.356 | 0.141 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 25 | 5 | 0.051 | 0.058 | 0.073 | 0.080 | 0.059 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | 5 | 5.555 | 6.962 | 7.052 | 7.125 | 6.642 | 0 (0 ms) | `PASS` |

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

