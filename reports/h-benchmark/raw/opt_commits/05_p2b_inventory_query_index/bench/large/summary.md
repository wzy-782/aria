# Aria H-Benchmark Summary — Tier `large`

- **Commit SHA**: `4eb345b+P2b`
- **JAR SHA-256**: `046427f0122645e7101053c3f72bcb7da5257f32d4a4b28d942cac8d73b61a72`
- **Fixture SHA-256**: `78410b6da7890825febb44cc58ffbb9df67d864f3344b2659558d3fcc8a7ada0` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[2012543, 2012655, 2012769, 2012878, 2013007]` (distinct=`True`), warm JVM PID=`2013123`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13711` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10422` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 582.534 | 620.930 | N/A (raw only, N=5) | 655.427 | 623.189 | 6 (47 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 25.486 | 27.449 | N/A (raw only, N=5) | 35.014 | 28.572 | 1 (7 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 0.462 | 0.687 | N/A (raw only, N=5) | 0.824 | 0.634 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 1.512 | 1.577 | N/A (raw only, N=5) | 1.682 | 1.586 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 0.385 | 0.445 | N/A (raw only, N=5) | 0.493 | 0.443 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 0.526 | 0.561 | N/A (raw only, N=5) | 1.012 | 0.639 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 0.850 | 0.911 | N/A (raw only, N=5) | 1.020 | 0.935 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.127 | 0.157 | N/A (raw only, N=5) | 0.180 | 0.158 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.257 | 0.291 | N/A (raw only, N=5) | 0.311 | 0.285 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.107 | 0.114 | N/A (raw only, N=5) | 0.132 | 0.116 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.090 | 0.102 | N/A (raw only, N=5) | 0.111 | 0.101 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.240 | 0.261 | N/A (raw only, N=5) | 0.305 | 0.264 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 1.022 | 1.061 | N/A (raw only, N=5) | 1.186 | 1.083 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 0.297 | 0.314 | N/A (raw only, N=5) | 1.468 | 0.541 | 1 (1 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 0.716 | 0.746 | N/A (raw only, N=5) | 0.840 | 0.759 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 0.504 | 0.530 | N/A (raw only, N=5) | 0.627 | 0.548 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.205 | 0.269 | N/A (raw only, N=5) | 0.291 | 0.257 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.030 | 0.032 | N/A (raw only, N=5) | 0.050 | 0.036 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 1.561 | 1.636 | N/A (raw only, N=5) | 1.781 | 1.672 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 16.638 | 17.224 | N/A (raw only, N=5) | 17.415 | 17.127 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 1.278 | 1.335 | N/A (raw only, N=5) | 1.374 | 1.327 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 1.785 | 1.942 | N/A (raw only, N=5) | 2.092 | 1.943 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 1.767 | 1.797 | N/A (raw only, N=5) | 1.999 | 1.864 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 1.300 | 1.645 | N/A (raw only, N=5) | 1.869 | 1.635 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 1.098 | 1.221 | N/A (raw only, N=5) | 1.557 | 1.254 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 2.403 | 3.732 | N/A (raw only, N=5) | 3.762 | 3.460 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 0.378 | 0.416 | N/A (raw only, N=5) | 0.422 | 0.406 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 2.856 | 3.074 | N/A (raw only, N=5) | 3.282 | 3.033 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 7.746 | 8.649 | N/A (raw only, N=5) | 13.528 | 10.050 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 0.384 | 0.419 | N/A (raw only, N=5) | 0.580 | 0.473 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 0.460 | 0.502 | N/A (raw only, N=5) | 0.565 | 0.501 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 0.246 | 0.269 | N/A (raw only, N=5) | 0.272 | 0.263 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 0.303 | 0.331 | N/A (raw only, N=5) | 0.435 | 0.347 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 0.230 | 0.274 | N/A (raw only, N=5) | 0.478 | 0.314 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 0.259 | 0.296 | N/A (raw only, N=5) | 0.696 | 0.378 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 0.568 | 0.606 | N/A (raw only, N=5) | 2.329 | 0.941 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.607 | 0.680 | N/A (raw only, N=5) | 0.863 | 0.701 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.354 | 0.388 | N/A (raw only, N=5) | 0.435 | 0.387 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.443 | 0.459 | N/A (raw only, N=5) | 0.487 | 0.463 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 1.492 | 1.581 | N/A (raw only, N=5) | 1.603 | 1.559 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.799 | 0.888 | N/A (raw only, N=5) | 0.919 | 0.877 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.850 | 0.860 | N/A (raw only, N=5) | 1.085 | 0.903 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 0.772 | 0.797 | N/A (raw only, N=5) | 0.809 | 0.794 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 3.523 | 3.709 | N/A (raw only, N=5) | 3.830 | 3.675 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.103 | 0.110 | N/A (raw only, N=5) | 0.127 | 0.114 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.109 | 0.119 | N/A (raw only, N=5) | 0.128 | 0.119 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 0.477 | 0.485 | N/A (raw only, N=5) | 0.535 | 0.495 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.790 | 3.953 | N/A (raw only, N=5) | 3.983 | 3.907 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 40.562 | 40.831 | N/A (raw only, N=5) | 41.862 | 40.982 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.804 | 1.846 | N/A (raw only, N=5) | 1.920 | 1.863 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.213 | 0.230 | N/A (raw only, N=5) | 0.283 | 0.243 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.904 | 0.975 | N/A (raw only, N=5) | 1.056 | 0.982 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 1.306 | 1.373 | N/A (raw only, N=5) | 1.449 | 1.371 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 0.790 | 0.839 | N/A (raw only, N=5) | 2.619 | 1.185 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.865 | 2.016 | N/A (raw only, N=5) | 2.455 | 2.089 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.050 | 0.054 | N/A (raw only, N=5) | 0.077 | 0.058 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.228 | 1.382 | N/A (raw only, N=5) | 1.583 | 1.369 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.402 | 0.409 | N/A (raw only, N=5) | 0.855 | 0.500 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.600 | 0.646 | N/A (raw only, N=5) | 0.688 | 0.642 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.255 | 0.286 | N/A (raw only, N=5) | 0.326 | 0.290 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 62.880 | 63.861 | N/A (raw only, N=5) | 67.131 | 64.651 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 362.585 | 395.922 | N/A (raw only, N=5) | 418.517 | 390.302 | 4 (16 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[655.427, 640.460, 616.592, 582.534, 620.930]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[27.449, 27.083, 35.014, 25.486, 27.829]` ms
- `inventory_aggregation.count_concrete` (N=5): `[0.462, 0.720, 0.687, 0.476, 0.824]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[1.577, 1.632, 1.512, 1.682, 1.528]` ms
- `inventory_aggregation.inspect_full` (N=5): `[0.405, 0.493, 0.486, 0.385, 0.445]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[0.562, 0.526, 0.561, 1.012, 0.531]` ms
- `item_lookup.exact_id` (N=5): `[0.850, 1.020, 0.911, 0.901, 0.992]` ms
- `item_lookup.display_name` (N=5): `[0.127, 0.180, 0.149, 0.177, 0.157]` ms
- `item_lookup.tag_65` (N=5): `[0.304, 0.260, 0.291, 0.257, 0.311]` ms
- `item_lookup.tag_129` (N=5): `[0.117, 0.107, 0.114, 0.132, 0.108]` ms
- `item_lookup.tag_256` (N=5): `[0.104, 0.102, 0.090, 0.111, 0.099]` ms
- `item_lookup.tag_1000` (N=5): `[0.269, 0.245, 0.240, 0.305, 0.261]` ms
- `item_uses.iron_ingot` (N=5): `[1.186, 1.033, 1.112, 1.061, 1.022]` ms
- `item_uses.t1000_item_000` (N=5): `[0.303, 0.297, 0.314, 0.321, 1.468]` ms
- `item_uses.t256_item_000` (N=5): `[0.753, 0.840, 0.741, 0.746, 0.716]` ms
- `item_uses.tag_1000` (N=5): `[0.530, 0.627, 0.525, 0.553, 0.504]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.291, 0.283, 0.205, 0.238, 0.269]` ms
- `find_recipes.shield` (N=5): `[0.050, 0.032, 0.038, 0.032, 0.030]` ms
- `find_recipes.out_tag_1000` (N=5): `[1.636, 1.630, 1.781, 1.753, 1.561]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[17.224, 17.415, 17.238, 16.638, 17.119]` ms
- `material_shortfall.shield` (N=5): `[1.278, 1.343, 1.335, 1.304, 1.374]` ms
- `material_shortfall.tag_65` (N=5): `[2.092, 1.785, 1.942, 2.011, 1.885]` ms
- `material_shortfall.tag_129` (N=5): `[1.797, 1.786, 1.767, 1.970, 1.999]` ms
- `material_shortfall.tag_256` (N=5): `[1.752, 1.300, 1.645, 1.611, 1.869]` ms
- `material_shortfall.tag_1000` (N=5): `[1.234, 1.557, 1.221, 1.098, 1.161]` ms
- `material_shortfall.overlap_alloy` (N=5): `[3.668, 2.403, 3.762, 3.735, 3.732]` ms
- `material_shortfall.carried_unknown` (N=5): `[0.378, 0.422, 0.417, 0.416, 0.394]` ms
- `evidence_generation.held_item` (N=5): `[3.093, 3.074, 3.282, 2.856, 2.860]` ms
- `evidence_generation.item_uses` (N=5): `[7.746, 8.649, 11.862, 8.463, 13.528]` ms
- `evidence_generation.crafting_recipe` (N=5): `[0.413, 0.419, 0.580, 0.384, 0.568]` ms
- `evidence_generation.material_shortfall` (N=5): `[0.471, 0.502, 0.507, 0.460, 0.565]` ms
- `evidence_generation.item_count` (N=5): `[0.258, 0.269, 0.270, 0.246, 0.272]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[0.331, 0.435, 0.339, 0.327, 0.303]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[0.314, 0.478, 0.272, 0.230, 0.274]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[0.296, 0.696, 0.352, 0.259, 0.286]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[0.592, 2.329, 0.606, 0.568, 0.608]` ms
- `evidence_generation.chest_contents` (N=5): `[0.630, 0.863, 0.725, 0.607, 0.680]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.435, 0.365, 0.388, 0.391, 0.354]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.487, 0.443, 0.459, 0.455, 0.472]` ms
- `evidence_generation.identify_held_mod` (N=5): `[1.603, 1.590, 1.530, 1.492, 1.581]` ms
- `evidence_generation.targeted_block` (N=5): `[0.888, 0.879, 0.901, 0.799, 0.919]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.856, 0.850, 1.085, 0.860, 0.866]` ms
- `evidence_generation.exploration` (N=5): `[0.772, 0.803, 0.797, 0.809, 0.787]` ms
- `evidence_generation.machine_processing` (N=5): `[3.748, 3.568, 3.830, 3.523, 3.709]` ms
- `evidence_generation.process_heating` (N=5): `[0.103, 0.127, 0.110, 0.103, 0.126]` ms
- `evidence_generation.output_probability` (N=5): `[0.109, 0.117, 0.119, 0.122, 0.128]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[0.497, 0.477, 0.485, 0.535, 0.480]` ms
- `planning.prepare_turn_passthrough` (N=5): `[3.983, 3.790, 3.834, 3.974, 3.953]` ms
- `planning.prepare_turn_open_ended` (N=5): `[41.862, 40.825, 40.832, 40.831, 40.562]` ms
- `planning_tool.inspect_target` (N=5): `[1.920, 1.846, 1.846, 1.900, 1.804]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.283, 0.230, 0.228, 0.261, 0.213]` ms
- `planning_tool.identify_mod` (N=5): `[1.056, 1.041, 0.936, 0.904, 0.975]` ms
- `planning_tool.query_inventory` (N=5): `[1.373, 1.449, 1.310, 1.419, 1.306]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[0.839, 2.619, 0.790, 0.845, 0.832]` ms
- `planning_tool.query_recipe` (N=5): `[2.455, 2.003, 2.016, 1.865, 2.107]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.051, 0.077, 0.050, 0.054, 0.055]` ms
- `planning_tool.query_item_uses` (N=5): `[1.237, 1.583, 1.418, 1.382, 1.228]` ms
- `planning_tool.query_observations` (N=5): `[0.406, 0.855, 0.430, 0.402, 0.409]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.600, 0.600, 0.688, 0.673, 0.646]` ms
- `serialization_size.gson_bundle` (N=5): `[0.260, 0.286, 0.326, 0.255, 0.321]` ms
- `serialization_size.openai_http_loopback` (N=5): `[67.131, 65.820, 63.566, 62.880, 63.861]` ms
- `reload_index` (N=5): `[399.063, 362.585, 418.517, 375.421, 395.922]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 10 | 2 | 317.016 | 327.489 | 346.049 | 347.384 | 329.866 | 5 (60 ms) | `PASS` |
| `reload_index` | 10 | 2 | 306.929 | 313.051 | 328.517 | 331.771 | 315.631 | 4 (43 ms) | `PASS` |
| `item_lookup.exact_id` | 40 | 25 | 0.009 | 0.011 | 0.029 | 0.048 | 0.014 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 40 | 25 | 0.006 | 0.007 | 0.015 | 0.048 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 40 | 25 | 0.012 | 0.013 | 0.035 | 0.091 | 0.019 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 40 | 25 | 0.008 | 0.021 | 0.039 | 0.066 | 0.023 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 40 | 25 | 0.010 | 0.010 | 0.020 | 0.023 | 0.012 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 40 | 25 | 0.034 | 0.035 | 0.050 | 0.061 | 0.038 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 40 | 25 | 0.034 | 0.036 | 0.052 | 0.104 | 0.041 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 40 | 25 | 0.027 | 0.051 | 0.112 | 0.185 | 0.061 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 40 | 25 | 0.045 | 0.048 | 0.065 | 0.067 | 0.050 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 15 | 3 | 0.085 | 0.221 | 0.243 | 0.247 | 0.181 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 40 | 25 | 0.008 | 0.009 | 0.018 | 0.023 | 0.010 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 40 | 25 | 0.005 | 0.006 | 0.033 | 0.081 | 0.011 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 40 | 25 | 0.067 | 0.080 | 0.104 | 0.134 | 0.082 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 40 | 25 | 0.208 | 0.246 | 0.331 | 0.452 | 0.262 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 40 | 25 | 0.209 | 0.256 | 0.393 | 0.478 | 0.276 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 12 | 3 | 0.271 | 0.333 | 0.492 | 0.538 | 0.358 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 12 | 3 | 0.264 | 0.292 | 0.362 | 0.380 | 0.303 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 12 | 3 | 0.279 | 0.321 | 0.392 | 0.403 | 0.323 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 12 | 3 | 0.342 | 0.387 | 0.492 | 0.521 | 0.400 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 40 | 25 | 0.332 | 0.407 | 0.527 | 0.748 | 0.422 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 40 | 25 | 0.115 | 0.128 | 0.193 | 0.336 | 0.143 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 15 | 3 | 0.610 | 0.861 | 1.418 | 1.428 | 0.991 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 40 | 25 | 0.008 | 0.009 | 0.016 | 0.091 | 0.011 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 40 | 25 | 0.042 | 0.044 | 0.099 | 0.127 | 0.054 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 40 | 25 | 0.124 | 0.130 | 0.156 | 0.187 | 0.136 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 40 | 25 | 0.006 | 0.007 | 0.031 | 0.060 | 0.012 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 40 | 25 | 0.274 | 0.426 | 0.620 | 0.665 | 0.452 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 40 | 25 | 0.889 | 0.962 | 1.045 | 1.142 | 0.965 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 40 | 25 | 0.104 | 0.112 | 0.152 | 0.213 | 0.119 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 40 | 25 | 0.129 | 0.138 | 0.192 | 0.225 | 0.148 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 40 | 25 | 0.071 | 0.076 | 0.097 | 0.127 | 0.079 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 12 | 3 | 0.070 | 0.076 | 0.103 | 0.107 | 0.081 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 12 | 3 | 0.080 | 0.085 | 0.097 | 0.105 | 0.087 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 12 | 3 | 0.106 | 0.108 | 0.120 | 0.127 | 0.111 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 12 | 3 | 0.264 | 0.277 | 0.285 | 0.287 | 0.275 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 40 | 25 | 0.065 | 0.072 | 0.106 | 0.112 | 0.076 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 40 | 25 | 0.054 | 0.056 | 0.082 | 0.085 | 0.061 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 40 | 25 | 0.083 | 0.092 | 0.111 | 0.196 | 0.096 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 40 | 25 | 0.261 | 0.288 | 0.410 | 0.551 | 0.312 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 40 | 25 | 0.212 | 0.227 | 0.291 | 0.367 | 0.238 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 40 | 25 | 0.238 | 0.291 | 0.316 | 0.338 | 0.289 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 40 | 25 | 0.195 | 0.214 | 0.267 | 0.336 | 0.222 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 40 | 25 | 0.825 | 0.900 | 1.129 | 5.282 | 1.048 | 1 (4 ms) | `PASS` |
| `evidence_generation.process_heating` | 40 | 25 | 0.026 | 0.031 | 0.045 | 0.054 | 0.032 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 40 | 25 | 0.029 | 0.033 | 0.048 | 0.063 | 0.035 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 40 | 25 | 0.101 | 0.119 | 0.143 | 0.156 | 0.120 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 40 | 25 | 0.028 | 0.033 | 0.047 | 0.055 | 0.034 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 15 | 3 | 4.159 | 4.948 | 5.907 | 6.515 | 5.108 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 40 | 25 | 0.033 | 0.037 | 0.065 | 0.107 | 0.042 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 40 | 25 | 0.020 | 0.022 | 0.072 | 0.134 | 0.031 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 40 | 25 | 0.026 | 0.028 | 0.046 | 0.071 | 0.031 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 40 | 25 | 0.060 | 0.076 | 0.131 | 0.177 | 0.082 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 15 | 3 | 0.111 | 0.123 | 0.208 | 0.292 | 0.137 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 40 | 25 | 0.021 | 0.023 | 0.039 | 0.075 | 0.027 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 40 | 25 | 0.002 | 0.002 | 0.008 | 0.282 | 0.009 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 40 | 25 | 0.052 | 0.057 | 0.095 | 0.239 | 0.067 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 40 | 25 | 0.038 | 0.041 | 0.072 | 0.082 | 0.046 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 15 | 3 | 0.120 | 0.149 | 0.182 | 0.185 | 0.154 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 15 | 3 | 0.050 | 0.057 | 0.078 | 0.083 | 0.059 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 15 | 3 | 5.760 | 6.890 | 7.001 | 7.015 | 6.532 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=30000, recipes=60000, tags=4000)
- **Cold Fresh JVMs (N=5)**: median=`16.893 MiB` (`17713872` B), range=`[16.845, 16.931] MiB`, raw=`[16.893, 16.906, 16.889, 16.845, 16.931]` MiB
- **Warm JVM Trials (N=3)**: median=`16.876 MiB` (`17696072` B), range=`[16.837, 16.876] MiB`, raw=`[16.837, 16.876, 16.876]` MiB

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

