# Aria H-Benchmark Summary — Tier `medium`

- **Commit SHA**: `86eaee7+P2c`
- **JAR SHA-256**: `becbf52238280713954f1a8b3c5d52ffb7c284a1ec8b38e6aef83dfd3a6237f1`
- **Fixture SHA-256**: `09597817836e946559a91e5cef9c7a53d6d548f4fcc8bffbe33ecede12604739` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[2020223, 2020295, 2020368, 2020441, 2020512]` (distinct=`True`), warm JVM PID=`2020586`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13668` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10387` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 316.339 | 322.752 | N/A (raw only, N=5) | 339.520 | 324.003 | 5 (38 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 20.300 | 20.740 | N/A (raw only, N=5) | 23.103 | 21.158 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 0.371 | 0.387 | N/A (raw only, N=5) | 0.420 | 0.388 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 1.389 | 1.487 | N/A (raw only, N=5) | 1.533 | 1.471 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 0.358 | 0.375 | N/A (raw only, N=5) | 0.386 | 0.374 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 0.490 | 0.497 | N/A (raw only, N=5) | 0.569 | 0.515 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 0.758 | 0.814 | N/A (raw only, N=5) | 0.927 | 0.823 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.122 | 0.145 | N/A (raw only, N=5) | 0.162 | 0.144 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.238 | 0.262 | N/A (raw only, N=5) | 0.319 | 0.273 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.126 | 0.131 | N/A (raw only, N=5) | 0.144 | 0.132 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.109 | 0.115 | N/A (raw only, N=5) | 0.126 | 0.118 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.303 | 0.321 | N/A (raw only, N=5) | 0.528 | 0.359 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 0.859 | 0.986 | N/A (raw only, N=5) | 1.062 | 0.972 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 0.149 | 0.173 | N/A (raw only, N=5) | 0.452 | 0.227 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 0.239 | 0.252 | N/A (raw only, N=5) | 0.264 | 0.252 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 0.440 | 0.471 | N/A (raw only, N=5) | 1.927 | 0.759 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.353 | 0.369 | N/A (raw only, N=5) | 0.410 | 0.379 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.034 | 0.053 | N/A (raw only, N=5) | 0.066 | 0.053 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 1.550 | 1.612 | N/A (raw only, N=5) | 1.703 | 1.632 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 15.998 | 16.601 | N/A (raw only, N=5) | 16.637 | 16.400 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 1.255 | 1.307 | N/A (raw only, N=5) | 1.379 | 1.309 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 1.797 | 1.985 | N/A (raw only, N=5) | 2.118 | 1.956 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 1.438 | 1.676 | N/A (raw only, N=5) | 1.716 | 1.606 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 1.296 | 1.731 | N/A (raw only, N=5) | 1.751 | 1.563 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 1.109 | 1.147 | N/A (raw only, N=5) | 1.405 | 1.206 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 2.149 | 2.339 | N/A (raw only, N=5) | 2.431 | 2.295 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 0.375 | 0.398 | N/A (raw only, N=5) | 0.414 | 0.398 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 2.721 | 2.987 | N/A (raw only, N=5) | 3.196 | 2.994 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 5.376 | 5.427 | N/A (raw only, N=5) | 6.401 | 5.617 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 0.378 | 0.411 | N/A (raw only, N=5) | 0.481 | 0.419 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 0.383 | 0.418 | N/A (raw only, N=5) | 0.490 | 0.434 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 0.278 | 0.286 | N/A (raw only, N=5) | 0.303 | 0.288 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 0.282 | 0.301 | N/A (raw only, N=5) | 0.434 | 0.332 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 0.254 | 0.281 | N/A (raw only, N=5) | 0.489 | 0.318 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 0.358 | 0.406 | N/A (raw only, N=5) | 0.806 | 0.481 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 0.569 | 0.574 | N/A (raw only, N=5) | 2.346 | 0.945 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.601 | 0.628 | N/A (raw only, N=5) | 0.648 | 0.628 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.356 | 0.380 | N/A (raw only, N=5) | 0.436 | 0.389 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.457 | 0.470 | N/A (raw only, N=5) | 0.485 | 0.471 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 1.477 | 1.488 | N/A (raw only, N=5) | 1.527 | 1.498 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.826 | 0.865 | N/A (raw only, N=5) | 0.883 | 0.863 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.826 | 0.835 | N/A (raw only, N=5) | 0.837 | 0.834 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 0.700 | 0.740 | N/A (raw only, N=5) | 0.808 | 0.754 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 2.009 | 2.050 | N/A (raw only, N=5) | 2.144 | 2.068 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.099 | 0.101 | N/A (raw only, N=5) | 0.111 | 0.103 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.105 | 0.109 | N/A (raw only, N=5) | 0.130 | 0.112 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 0.394 | 0.400 | N/A (raw only, N=5) | 0.406 | 0.399 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.663 | 3.843 | N/A (raw only, N=5) | 3.864 | 3.794 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 40.004 | 40.605 | N/A (raw only, N=5) | 41.125 | 40.569 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.880 | 2.103 | N/A (raw only, N=5) | 2.432 | 2.117 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.230 | 0.246 | N/A (raw only, N=5) | 0.451 | 0.287 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.848 | 0.936 | N/A (raw only, N=5) | 1.046 | 0.936 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 1.206 | 1.230 | N/A (raw only, N=5) | 1.262 | 1.233 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 0.838 | 0.865 | N/A (raw only, N=5) | 0.873 | 0.858 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.857 | 2.008 | N/A (raw only, N=5) | 2.192 | 2.015 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.045 | 0.051 | N/A (raw only, N=5) | 0.056 | 0.051 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.184 | 1.245 | N/A (raw only, N=5) | 1.482 | 1.288 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.379 | 0.395 | N/A (raw only, N=5) | 0.404 | 0.393 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.563 | 0.576 | N/A (raw only, N=5) | 0.781 | 0.637 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.268 | 0.274 | N/A (raw only, N=5) | 0.345 | 0.290 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 62.045 | 62.917 | N/A (raw only, N=5) | 65.452 | 63.462 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 167.335 | 169.519 | N/A (raw only, N=5) | 175.892 | 170.949 | 0 (0 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[316.339, 339.520, 316.775, 324.628, 322.752]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[20.597, 23.103, 21.049, 20.740, 20.300]` ms
- `inventory_aggregation.count_concrete` (N=5): `[0.390, 0.420, 0.373, 0.387, 0.371]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[1.389, 1.504, 1.533, 1.442, 1.487]` ms
- `inventory_aggregation.inspect_full` (N=5): `[0.358, 0.378, 0.386, 0.375, 0.375]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[0.492, 0.528, 0.497, 0.569, 0.490]` ms
- `item_lookup.exact_id` (N=5): `[0.843, 0.814, 0.927, 0.758, 0.773]` ms
- `item_lookup.display_name` (N=5): `[0.162, 0.141, 0.145, 0.147, 0.122]` ms
- `item_lookup.tag_65` (N=5): `[0.238, 0.255, 0.288, 0.319, 0.262]` ms
- `item_lookup.tag_129` (N=5): `[0.144, 0.129, 0.126, 0.132, 0.131]` ms
- `item_lookup.tag_256` (N=5): `[0.126, 0.114, 0.125, 0.109, 0.115]` ms
- `item_lookup.tag_1000` (N=5): `[0.315, 0.528, 0.321, 0.328, 0.303]` ms
- `item_uses.iron_ingot` (N=5): `[1.048, 0.903, 1.062, 0.859, 0.986]` ms
- `item_uses.t1000_item_000` (N=5): `[0.190, 0.452, 0.170, 0.149, 0.173]` ms
- `item_uses.t256_item_000` (N=5): `[0.239, 0.252, 0.264, 0.248, 0.256]` ms
- `item_uses.tag_1000` (N=5): `[0.440, 1.927, 0.465, 0.494, 0.471]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.410, 0.363, 0.353, 0.403, 0.369]` ms
- `find_recipes.shield` (N=5): `[0.066, 0.063, 0.034, 0.053, 0.048]` ms
- `find_recipes.out_tag_1000` (N=5): `[1.550, 1.688, 1.703, 1.607, 1.612]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[15.998, 16.601, 16.605, 16.637, 16.162]` ms
- `material_shortfall.shield` (N=5): `[1.323, 1.255, 1.283, 1.379, 1.307]` ms
- `material_shortfall.tag_65` (N=5): `[1.985, 2.019, 2.118, 1.859, 1.797]` ms
- `material_shortfall.tag_129` (N=5): `[1.716, 1.676, 1.677, 1.438, 1.522]` ms
- `material_shortfall.tag_256` (N=5): `[1.731, 1.751, 1.731, 1.296, 1.304]` ms
- `material_shortfall.tag_1000` (N=5): `[1.109, 1.120, 1.147, 1.250, 1.405]` ms
- `material_shortfall.overlap_alloy` (N=5): `[2.165, 2.431, 2.339, 2.149, 2.393]` ms
- `material_shortfall.carried_unknown` (N=5): `[0.375, 0.414, 0.398, 0.398, 0.404]` ms
- `evidence_generation.held_item` (N=5): `[3.098, 3.196, 2.969, 2.987, 2.721]` ms
- `evidence_generation.item_uses` (N=5): `[5.376, 6.401, 5.426, 5.454, 5.427]` ms
- `evidence_generation.crafting_recipe` (N=5): `[0.481, 0.424, 0.411, 0.378, 0.403]` ms
- `evidence_generation.material_shortfall` (N=5): `[0.383, 0.418, 0.468, 0.490, 0.413]` ms
- `evidence_generation.item_count` (N=5): `[0.279, 0.278, 0.296, 0.286, 0.303]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[0.282, 0.352, 0.290, 0.301, 0.434]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[0.254, 0.279, 0.286, 0.281, 0.489]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[0.406, 0.450, 0.358, 0.384, 0.806]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[0.574, 0.574, 0.661, 0.569, 2.346]` ms
- `evidence_generation.chest_contents` (N=5): `[0.648, 0.643, 0.628, 0.622, 0.601]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.397, 0.377, 0.380, 0.436, 0.356]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.485, 0.476, 0.457, 0.470, 0.469]` ms
- `evidence_generation.identify_held_mod` (N=5): `[1.511, 1.527, 1.477, 1.485, 1.488]` ms
- `evidence_generation.targeted_block` (N=5): `[0.826, 0.879, 0.865, 0.862, 0.883]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.834, 0.835, 0.835, 0.826, 0.837]` ms
- `evidence_generation.exploration` (N=5): `[0.724, 0.808, 0.700, 0.740, 0.797]` ms
- `evidence_generation.machine_processing` (N=5): `[2.009, 2.050, 2.144, 2.042, 2.095]` ms
- `evidence_generation.process_heating` (N=5): `[0.099, 0.111, 0.099, 0.101, 0.104]` ms
- `evidence_generation.output_probability` (N=5): `[0.105, 0.107, 0.109, 0.130, 0.109]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[0.394, 0.400, 0.401, 0.396, 0.406]` ms
- `planning.prepare_turn_passthrough` (N=5): `[3.663, 3.843, 3.864, 3.856, 3.742]` ms
- `planning.prepare_turn_open_ended` (N=5): `[40.219, 40.605, 40.893, 41.125, 40.004]` ms
- `planning_tool.inspect_target` (N=5): `[1.880, 2.191, 2.432, 1.981, 2.103]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.267, 0.451, 0.246, 0.241, 0.230]` ms
- `planning_tool.identify_mod` (N=5): `[0.936, 0.848, 1.046, 0.968, 0.883]` ms
- `planning_tool.query_inventory` (N=5): `[1.230, 1.262, 1.249, 1.206, 1.216]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[0.869, 0.873, 0.865, 0.847, 0.838]` ms
- `planning_tool.query_recipe` (N=5): `[2.192, 1.949, 1.857, 2.008, 2.067]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.056, 0.049, 0.051, 0.055, 0.045]` ms
- `planning_tool.query_item_uses` (N=5): `[1.184, 1.245, 1.482, 1.244, 1.284]` ms
- `planning_tool.query_observations` (N=5): `[0.395, 0.379, 0.401, 0.388, 0.404]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.563, 0.697, 0.576, 0.568, 0.781]` ms
- `serialization_size.gson_bundle` (N=5): `[0.274, 0.270, 0.345, 0.268, 0.294]` ms
- `serialization_size.openai_http_loopback` (N=5): `[62.917, 62.045, 64.546, 62.347, 65.452]` ms
- `reload_index` (N=5): `[167.841, 175.892, 169.519, 174.159, 167.335]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 12 | 2 | 137.246 | 142.964 | 176.895 | 182.225 | 149.697 | 1 (8 ms) | `PASS` |
| `reload_index` | 12 | 2 | 136.812 | 140.565 | 142.697 | 144.547 | 140.225 | 3 (18 ms) | `PASS` |
| `item_lookup.exact_id` | 60 | 35 | 0.010 | 0.011 | 0.022 | 0.057 | 0.013 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 60 | 35 | 0.005 | 0.006 | 0.018 | 0.147 | 0.011 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 60 | 35 | 0.005 | 0.006 | 0.044 | 0.133 | 0.011 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 60 | 35 | 0.007 | 0.007 | 0.014 | 0.029 | 0.008 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 60 | 35 | 0.010 | 0.010 | 0.023 | 0.058 | 0.012 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 60 | 35 | 0.032 | 0.032 | 0.061 | 0.084 | 0.036 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 60 | 35 | 0.024 | 0.027 | 0.050 | 0.076 | 0.030 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 60 | 35 | 0.011 | 0.021 | 0.040 | 0.092 | 0.020 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 60 | 35 | 0.020 | 0.022 | 0.043 | 0.066 | 0.025 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 25 | 5 | 0.041 | 0.047 | 0.107 | 0.180 | 0.056 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 60 | 35 | 0.007 | 0.007 | 0.014 | 0.024 | 0.008 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 60 | 35 | 0.005 | 0.005 | 0.010 | 0.033 | 0.006 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 60 | 35 | 0.061 | 0.063 | 0.119 | 0.219 | 0.073 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 60 | 35 | 0.172 | 0.229 | 0.400 | 0.491 | 0.239 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 60 | 35 | 0.155 | 0.187 | 0.296 | 0.436 | 0.202 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 15 | 4 | 0.265 | 0.294 | 0.489 | 0.582 | 0.341 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 15 | 4 | 0.246 | 0.274 | 0.450 | 0.628 | 0.314 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 15 | 4 | 0.431 | 0.472 | 0.505 | 0.510 | 0.470 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 15 | 4 | 0.499 | 0.565 | 0.731 | 0.822 | 0.586 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 60 | 35 | 0.254 | 0.303 | 0.454 | 0.548 | 0.321 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 60 | 35 | 0.106 | 0.119 | 0.182 | 0.296 | 0.130 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 25 | 5 | 0.363 | 0.384 | 0.512 | 0.619 | 0.405 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 60 | 35 | 0.008 | 0.009 | 0.017 | 0.093 | 0.011 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 60 | 35 | 0.042 | 0.044 | 0.090 | 0.120 | 0.052 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 60 | 35 | 0.042 | 0.048 | 0.167 | 0.427 | 0.081 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 60 | 35 | 0.007 | 0.007 | 0.020 | 0.032 | 0.008 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 60 | 35 | 0.248 | 0.481 | 0.556 | 0.716 | 0.445 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 60 | 35 | 0.444 | 0.482 | 0.616 | 0.874 | 0.506 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 60 | 35 | 0.092 | 0.096 | 0.112 | 0.125 | 0.098 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 60 | 35 | 0.111 | 0.115 | 0.144 | 0.167 | 0.121 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 60 | 35 | 0.069 | 0.074 | 0.100 | 0.115 | 0.078 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 15 | 4 | 0.063 | 0.069 | 0.094 | 0.095 | 0.074 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 15 | 4 | 0.072 | 0.078 | 0.100 | 0.108 | 0.081 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 15 | 4 | 0.096 | 0.103 | 0.126 | 0.133 | 0.108 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 15 | 4 | 0.163 | 0.167 | 0.189 | 0.197 | 0.171 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 60 | 35 | 0.058 | 0.061 | 0.080 | 0.093 | 0.065 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 60 | 35 | 0.048 | 0.050 | 0.066 | 0.083 | 0.052 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 60 | 35 | 0.063 | 0.070 | 0.106 | 0.181 | 0.077 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 60 | 35 | 0.254 | 0.278 | 0.404 | 0.450 | 0.295 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 60 | 35 | 0.188 | 0.204 | 0.236 | 0.283 | 0.209 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 60 | 35 | 0.233 | 0.275 | 0.342 | 0.359 | 0.282 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 60 | 35 | 0.169 | 0.194 | 0.222 | 0.363 | 0.197 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 60 | 35 | 0.333 | 0.358 | 0.672 | 0.721 | 0.401 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 60 | 35 | 0.024 | 0.026 | 0.031 | 0.041 | 0.026 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 60 | 35 | 0.025 | 0.028 | 0.041 | 0.051 | 0.029 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 60 | 35 | 0.084 | 0.087 | 0.112 | 0.142 | 0.093 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 60 | 35 | 0.025 | 0.026 | 0.039 | 0.060 | 0.028 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 25 | 5 | 3.415 | 3.907 | 4.841 | 5.017 | 4.008 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 60 | 35 | 0.029 | 0.035 | 0.054 | 0.068 | 0.037 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 60 | 35 | 0.014 | 0.015 | 0.031 | 0.061 | 0.018 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 60 | 35 | 0.024 | 0.028 | 0.056 | 0.085 | 0.033 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 60 | 35 | 0.053 | 0.059 | 0.079 | 0.137 | 0.063 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 25 | 5 | 0.106 | 0.114 | 0.131 | 0.142 | 0.116 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 60 | 35 | 0.016 | 0.019 | 0.049 | 0.196 | 0.026 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 60 | 35 | 0.002 | 0.002 | 0.004 | 0.020 | 0.002 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 60 | 35 | 0.043 | 0.047 | 0.066 | 0.118 | 0.050 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 60 | 35 | 0.033 | 0.036 | 0.064 | 0.105 | 0.042 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 25 | 5 | 0.102 | 0.126 | 0.200 | 0.320 | 0.137 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 25 | 5 | 0.040 | 0.044 | 0.055 | 0.067 | 0.047 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | 5 | 5.976 | 6.934 | 7.074 | 7.292 | 6.797 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=12000, recipes=25000, tags=2000)
- **Cold Fresh JVMs (N=5)**: median=`9.138 MiB` (`9582240` B), range=`[9.138, 9.139] MiB`, raw=`[9.138, 9.138, 9.139, 9.138, 9.138]` MiB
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

