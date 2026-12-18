# Aria H-Benchmark Summary — Tier `small`

- **Commit SHA**: `4eb345b+P2b`
- **JAR SHA-256**: `046427f0122645e7101053c3f72bcb7da5257f32d4a4b28d942cac8d73b61a72`
- **Fixture SHA-256**: `739894f6edcc1e9ade8eb6617470b58246aee6b5664a0d9665a74e8c71d5a31f` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[2011537, 2011600, 2011662, 2011724, 2011786]` (distinct=`True`), warm JVM PID=`2011860`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13689` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10409` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 110.560 | 112.606 | N/A (raw only, N=5) | 116.693 | 112.910 | 5 (24 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 17.264 | 18.033 | N/A (raw only, N=5) | 18.648 | 18.091 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 0.369 | 0.453 | N/A (raw only, N=5) | 0.527 | 0.448 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 1.504 | 1.558 | N/A (raw only, N=5) | 1.627 | 1.558 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 0.331 | 0.336 | N/A (raw only, N=5) | 0.356 | 0.339 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 0.479 | 0.483 | N/A (raw only, N=5) | 0.502 | 0.487 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 0.808 | 0.904 | N/A (raw only, N=5) | 0.992 | 0.891 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.131 | 0.157 | N/A (raw only, N=5) | 0.177 | 0.155 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.264 | 0.272 | N/A (raw only, N=5) | 0.316 | 0.281 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.120 | 0.156 | N/A (raw only, N=5) | 0.175 | 0.147 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.108 | 0.114 | N/A (raw only, N=5) | 0.118 | 0.113 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.271 | 0.294 | N/A (raw only, N=5) | 0.320 | 0.295 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 0.833 | 0.914 | N/A (raw only, N=5) | 1.067 | 0.918 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 0.057 | 0.062 | N/A (raw only, N=5) | 0.073 | 0.064 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 0.106 | 0.123 | N/A (raw only, N=5) | 0.132 | 0.120 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 0.277 | 0.283 | N/A (raw only, N=5) | 0.316 | 0.288 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.226 | 0.232 | N/A (raw only, N=5) | 0.270 | 0.240 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.035 | 0.038 | N/A (raw only, N=5) | 0.056 | 0.041 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 1.544 | 1.641 | N/A (raw only, N=5) | 1.716 | 1.639 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 16.583 | 16.693 | N/A (raw only, N=5) | 17.404 | 16.842 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 1.291 | 1.404 | N/A (raw only, N=5) | 1.559 | 1.411 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 1.930 | 1.968 | N/A (raw only, N=5) | 2.048 | 1.985 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 1.553 | 1.792 | N/A (raw only, N=5) | 1.994 | 1.775 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 1.224 | 1.235 | N/A (raw only, N=5) | 1.720 | 1.427 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 1.368 | 1.403 | N/A (raw only, N=5) | 1.537 | 1.424 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 2.119 | 2.177 | N/A (raw only, N=5) | 2.302 | 2.194 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 0.430 | 0.459 | N/A (raw only, N=5) | 0.472 | 0.456 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 2.792 | 2.884 | N/A (raw only, N=5) | 3.032 | 2.912 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 2.324 | 2.354 | N/A (raw only, N=5) | 2.574 | 2.401 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 0.379 | 0.404 | N/A (raw only, N=5) | 0.417 | 0.403 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 0.481 | 0.484 | N/A (raw only, N=5) | 0.504 | 0.488 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 0.290 | 0.298 | N/A (raw only, N=5) | 0.380 | 0.312 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 0.341 | 0.349 | N/A (raw only, N=5) | 0.366 | 0.351 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 0.270 | 0.293 | N/A (raw only, N=5) | 0.327 | 0.293 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 0.283 | 0.284 | N/A (raw only, N=5) | 0.289 | 0.285 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 0.728 | 0.734 | N/A (raw only, N=5) | 0.756 | 0.737 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.586 | 0.620 | N/A (raw only, N=5) | 0.646 | 0.616 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.373 | 0.386 | N/A (raw only, N=5) | 0.417 | 0.391 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.459 | 0.476 | N/A (raw only, N=5) | 0.522 | 0.483 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 1.489 | 1.542 | N/A (raw only, N=5) | 1.599 | 1.538 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.887 | 0.920 | N/A (raw only, N=5) | 0.969 | 0.926 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.868 | 0.887 | N/A (raw only, N=5) | 0.930 | 0.894 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 0.784 | 0.818 | N/A (raw only, N=5) | 0.853 | 0.815 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 0.958 | 1.028 | N/A (raw only, N=5) | 1.097 | 1.029 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.102 | 0.104 | N/A (raw only, N=5) | 0.116 | 0.106 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.112 | 0.116 | N/A (raw only, N=5) | 0.132 | 0.121 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 0.512 | 0.528 | N/A (raw only, N=5) | 0.537 | 0.527 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.932 | 3.998 | N/A (raw only, N=5) | 4.227 | 4.034 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 39.472 | 39.733 | N/A (raw only, N=5) | 40.734 | 39.937 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.825 | 1.921 | N/A (raw only, N=5) | 2.317 | 2.012 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.242 | 0.256 | N/A (raw only, N=5) | 0.277 | 0.257 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.943 | 0.966 | N/A (raw only, N=5) | 1.050 | 0.980 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 1.235 | 1.271 | N/A (raw only, N=5) | 1.398 | 1.293 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 0.996 | 1.059 | N/A (raw only, N=5) | 1.077 | 1.046 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.909 | 1.956 | N/A (raw only, N=5) | 2.119 | 1.977 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.048 | 0.053 | N/A (raw only, N=5) | 0.065 | 0.056 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.190 | 1.312 | N/A (raw only, N=5) | 1.337 | 1.277 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.407 | 0.411 | N/A (raw only, N=5) | 0.434 | 0.415 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.567 | 0.608 | N/A (raw only, N=5) | 0.729 | 0.620 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.208 | 0.233 | N/A (raw only, N=5) | 0.365 | 0.255 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 64.070 | 65.419 | N/A (raw only, N=5) | 69.048 | 65.830 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 59.465 | 65.307 | N/A (raw only, N=5) | 83.218 | 67.944 | 5 (23 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[112.606, 110.560, 112.758, 111.935, 116.693]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[17.264, 18.648, 18.521, 17.989, 18.033]` ms
- `inventory_aggregation.count_concrete` (N=5): `[0.453, 0.391, 0.527, 0.500, 0.369]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[1.504, 1.538, 1.627, 1.558, 1.562]` ms
- `inventory_aggregation.inspect_full` (N=5): `[0.338, 0.336, 0.356, 0.331, 0.336]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[0.487, 0.479, 0.502, 0.482, 0.483]` ms
- `item_lookup.exact_id` (N=5): `[0.917, 0.904, 0.835, 0.992, 0.808]` ms
- `item_lookup.display_name` (N=5): `[0.177, 0.157, 0.131, 0.153, 0.158]` ms
- `item_lookup.tag_65` (N=5): `[0.271, 0.272, 0.316, 0.264, 0.283]` ms
- `item_lookup.tag_129` (N=5): `[0.120, 0.124, 0.156, 0.175, 0.160]` ms
- `item_lookup.tag_256` (N=5): `[0.114, 0.115, 0.108, 0.118, 0.112]` ms
- `item_lookup.tag_1000` (N=5): `[0.302, 0.294, 0.271, 0.288, 0.320]` ms
- `item_uses.iron_ingot` (N=5): `[0.833, 0.942, 0.914, 1.067, 0.834]` ms
- `item_uses.t1000_item_000` (N=5): `[0.062, 0.060, 0.067, 0.073, 0.057]` ms
- `item_uses.t256_item_000` (N=5): `[0.106, 0.132, 0.109, 0.123, 0.131]` ms
- `item_uses.tag_1000` (N=5): `[0.286, 0.280, 0.283, 0.277, 0.316]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.226, 0.232, 0.270, 0.243, 0.230]` ms
- `find_recipes.shield` (N=5): `[0.036, 0.035, 0.056, 0.038, 0.039]` ms
- `find_recipes.out_tag_1000` (N=5): `[1.682, 1.641, 1.544, 1.613, 1.716]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[16.583, 16.882, 16.693, 17.404, 16.648]` ms
- `material_shortfall.shield` (N=5): `[1.332, 1.291, 1.467, 1.404, 1.559]` ms
- `material_shortfall.tag_65` (N=5): `[1.968, 1.930, 2.048, 1.966, 2.015]` ms
- `material_shortfall.tag_129` (N=5): `[1.792, 1.683, 1.553, 1.852, 1.994]` ms
- `material_shortfall.tag_256` (N=5): `[1.234, 1.720, 1.235, 1.224, 1.720]` ms
- `material_shortfall.tag_1000` (N=5): `[1.368, 1.403, 1.408, 1.537, 1.402]` ms
- `material_shortfall.overlap_alloy` (N=5): `[2.302, 2.119, 2.125, 2.177, 2.246]` ms
- `material_shortfall.carried_unknown` (N=5): `[0.463, 0.430, 0.459, 0.472, 0.455]` ms
- `evidence_generation.held_item` (N=5): `[2.884, 2.792, 2.995, 3.032, 2.857]` ms
- `evidence_generation.item_uses` (N=5): `[2.324, 2.354, 2.420, 2.331, 2.574]` ms
- `evidence_generation.crafting_recipe` (N=5): `[0.404, 0.401, 0.416, 0.417, 0.379]` ms
- `evidence_generation.material_shortfall` (N=5): `[0.484, 0.489, 0.504, 0.481, 0.483]` ms
- `evidence_generation.item_count` (N=5): `[0.298, 0.290, 0.380, 0.294, 0.301]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[0.366, 0.341, 0.349, 0.357, 0.342]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[0.301, 0.293, 0.327, 0.273, 0.270]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[0.289, 0.284, 0.283, 0.283, 0.286]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[0.728, 0.734, 0.756, 0.729, 0.739]` ms
- `evidence_generation.chest_contents` (N=5): `[0.608, 0.586, 0.623, 0.620, 0.646]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.373, 0.398, 0.380, 0.417, 0.386]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.459, 0.522, 0.472, 0.483, 0.476]` ms
- `evidence_generation.identify_held_mod` (N=5): `[1.519, 1.542, 1.489, 1.599, 1.542]` ms
- `evidence_generation.targeted_block` (N=5): `[0.969, 0.934, 0.920, 0.917, 0.887]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.874, 0.887, 0.930, 0.868, 0.913]` ms
- `evidence_generation.exploration` (N=5): `[0.818, 0.790, 0.853, 0.831, 0.784]` ms
- `evidence_generation.machine_processing` (N=5): `[1.028, 0.996, 0.958, 1.097, 1.069]` ms
- `evidence_generation.process_heating` (N=5): `[0.102, 0.104, 0.104, 0.104, 0.116]` ms
- `evidence_generation.output_probability` (N=5): `[0.114, 0.112, 0.132, 0.129, 0.116]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[0.528, 0.531, 0.527, 0.512, 0.537]` ms
- `planning.prepare_turn_passthrough` (N=5): `[3.991, 3.932, 4.227, 4.024, 3.998]` ms
- `planning.prepare_turn_open_ended` (N=5): `[39.555, 39.733, 40.191, 40.734, 39.472]` ms
- `planning_tool.inspect_target` (N=5): `[1.921, 1.855, 2.317, 1.825, 2.142]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.277, 0.265, 0.256, 0.245, 0.242]` ms
- `planning_tool.identify_mod` (N=5): `[0.943, 0.966, 1.050, 0.945, 0.996]` ms
- `planning_tool.query_inventory` (N=5): `[1.398, 1.271, 1.247, 1.235, 1.316]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[1.060, 1.077, 0.996, 1.059, 1.037]` ms
- `planning_tool.query_recipe` (N=5): `[1.956, 2.119, 1.931, 1.970, 1.909]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.053, 0.049, 0.063, 0.048, 0.065]` ms
- `planning_tool.query_item_uses` (N=5): `[1.312, 1.337, 1.322, 1.222, 1.190]` ms
- `planning_tool.query_observations` (N=5): `[0.407, 0.434, 0.413, 0.410, 0.411]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.567, 0.729, 0.608, 0.574, 0.622]` ms
- `serialization_size.gson_bundle` (N=5): `[0.208, 0.222, 0.233, 0.365, 0.245]` ms
- `serialization_size.openai_http_loopback` (N=5): `[64.070, 66.103, 64.509, 65.419, 69.048]` ms
- `reload_index` (N=5): `[59.465, 70.283, 61.449, 65.307, 83.218]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 15 | 3 | 25.094 | 26.079 | 32.364 | 33.563 | 27.490 | 1 (2 ms) | `PASS` |
| `reload_index` | 15 | 3 | 22.754 | 22.961 | 24.775 | 25.505 | 23.239 | 1 (2 ms) | `PASS` |
| `item_lookup.exact_id` | 100 | 50 | 0.008 | 0.009 | 0.021 | 0.193 | 0.013 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 100 | 50 | 0.004 | 0.005 | 0.024 | 0.065 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 100 | 50 | 0.005 | 0.005 | 0.019 | 0.096 | 0.008 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 100 | 50 | 0.006 | 0.007 | 0.020 | 0.063 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 100 | 50 | 0.009 | 0.009 | 0.010 | 0.023 | 0.010 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 100 | 50 | 0.033 | 0.034 | 0.037 | 0.050 | 0.034 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 100 | 50 | 0.016 | 0.019 | 0.036 | 0.091 | 0.022 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 100 | 50 | 0.004 | 0.004 | 0.014 | 0.066 | 0.006 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 100 | 50 | 0.007 | 0.007 | 0.008 | 0.047 | 0.008 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 30 | 5 | 0.043 | 0.050 | 0.064 | 0.102 | 0.052 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 100 | 50 | 0.006 | 0.007 | 0.020 | 0.047 | 0.008 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 100 | 50 | 0.004 | 0.005 | 0.008 | 0.033 | 0.006 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 100 | 50 | 0.061 | 0.063 | 0.137 | 0.239 | 0.072 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 100 | 50 | 0.169 | 0.219 | 0.393 | 0.552 | 0.242 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 100 | 50 | 0.165 | 0.196 | 0.357 | 0.568 | 0.224 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 20 | 5 | 0.426 | 0.448 | 0.463 | 0.473 | 0.446 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 20 | 5 | 0.435 | 0.454 | 0.481 | 0.503 | 0.457 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 20 | 5 | 0.444 | 0.460 | 0.479 | 0.480 | 0.460 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 20 | 5 | 0.623 | 0.675 | 1.035 | 1.129 | 0.735 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 100 | 50 | 0.178 | 0.209 | 0.271 | 0.397 | 0.218 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 100 | 50 | 0.109 | 0.115 | 0.136 | 0.243 | 0.119 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 30 | 5 | 0.119 | 0.173 | 0.350 | 0.479 | 0.190 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 100 | 50 | 0.009 | 0.010 | 0.021 | 0.112 | 0.012 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 100 | 50 | 0.092 | 0.095 | 0.127 | 0.168 | 0.101 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 100 | 50 | 0.036 | 0.042 | 0.092 | 0.384 | 0.052 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 100 | 50 | 0.012 | 0.013 | 0.028 | 0.083 | 0.015 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 100 | 50 | 0.193 | 0.474 | 0.592 | 0.764 | 0.434 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 100 | 50 | 0.213 | 0.243 | 0.361 | 0.645 | 0.261 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 100 | 50 | 0.102 | 0.107 | 0.131 | 0.247 | 0.113 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 100 | 50 | 0.126 | 0.134 | 0.167 | 0.196 | 0.139 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 100 | 50 | 0.070 | 0.075 | 0.096 | 0.156 | 0.079 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 20 | 5 | 0.054 | 0.058 | 0.084 | 0.089 | 0.062 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 20 | 5 | 0.057 | 0.061 | 0.077 | 0.108 | 0.064 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 20 | 5 | 0.066 | 0.070 | 0.096 | 0.158 | 0.077 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 20 | 5 | 0.263 | 0.286 | 0.343 | 0.366 | 0.291 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 100 | 50 | 0.055 | 0.058 | 0.083 | 0.103 | 0.062 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 100 | 50 | 0.046 | 0.048 | 0.077 | 0.106 | 0.053 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 100 | 50 | 0.062 | 0.068 | 0.115 | 0.323 | 0.078 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 100 | 50 | 0.218 | 0.254 | 0.334 | 0.668 | 0.267 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 100 | 50 | 0.170 | 0.185 | 0.226 | 0.261 | 0.190 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 100 | 50 | 0.206 | 0.225 | 0.311 | 0.402 | 0.239 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 100 | 50 | 0.153 | 0.169 | 0.222 | 0.256 | 0.175 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 100 | 50 | 0.126 | 0.160 | 0.222 | 1.434 | 0.173 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 100 | 50 | 0.024 | 0.026 | 0.047 | 0.103 | 0.029 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 100 | 50 | 0.024 | 0.026 | 0.038 | 0.087 | 0.029 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 100 | 50 | 0.089 | 0.094 | 0.119 | 0.143 | 0.098 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 100 | 50 | 0.024 | 0.027 | 0.058 | 0.446 | 0.038 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 30 | 5 | 3.543 | 4.050 | 4.810 | 5.193 | 4.127 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 100 | 50 | 0.025 | 0.032 | 0.066 | 0.263 | 0.038 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 100 | 50 | 0.015 | 0.019 | 0.037 | 0.094 | 0.022 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 100 | 50 | 0.020 | 0.022 | 0.040 | 0.182 | 0.026 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 100 | 50 | 0.054 | 0.057 | 0.075 | 0.141 | 0.061 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 30 | 5 | 0.250 | 0.258 | 0.280 | 0.305 | 0.261 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 100 | 50 | 0.018 | 0.020 | 0.037 | 0.083 | 0.022 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 100 | 50 | 0.002 | 0.002 | 0.004 | 0.027 | 0.002 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 100 | 50 | 0.040 | 0.045 | 0.067 | 3.712 | 0.085 | 1 (3 ms) | `PASS` |
| `planning_tool.query_observations` | 100 | 50 | 0.030 | 0.036 | 0.072 | 0.310 | 0.041 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 30 | 5 | 0.094 | 0.118 | 0.179 | 0.204 | 0.125 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 30 | 5 | 0.041 | 0.047 | 0.059 | 0.064 | 0.048 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | 5 | 5.798 | 6.960 | 7.979 | 8.058 | 6.940 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=3000, recipes=5000, tags=720)
- **Cold Fresh JVMs (N=5)**: median=`2.000 MiB` (`2097312` B), range=`[2.000, 2.001] MiB`, raw=`[2.0, 2.001, 2.001, 2.0, 2.0]` MiB
- **Warm JVM Trials (N=3)**: median=`2.001 MiB` (`2098216` B), range=`[2.001, 2.001] MiB`, raw=`[2.001, 2.001, 2.001]` MiB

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

