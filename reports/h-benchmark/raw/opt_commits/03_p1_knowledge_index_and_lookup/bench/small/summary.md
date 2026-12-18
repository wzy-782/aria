# Aria H-Benchmark Summary — Tier `small`

- **Commit SHA**: `3d65b39+P1`
- **JAR SHA-256**: `514f766b3df77b6421b71134bd9ab58bc9b3e312b398bd2c60bfc6094ce57d8a`
- **Fixture SHA-256**: `739894f6edcc1e9ade8eb6617470b58246aee6b5664a0d9665a74e8c71d5a31f` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[1983786, 1983845, 1983909, 1983971, 1984032]` (distinct=`True`), warm JVM PID=`1984093`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13689` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10409` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 110.415 | 112.482 | N/A (raw only, N=5) | 122.310 | 114.278 | 5 (22 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 17.984 | 18.145 | N/A (raw only, N=5) | 18.813 | 18.235 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 0.794 | 0.804 | N/A (raw only, N=5) | 0.830 | 0.807 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 0.732 | 0.803 | N/A (raw only, N=5) | 0.821 | 0.789 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 2.131 | 2.338 | N/A (raw only, N=5) | 2.424 | 2.301 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 3.166 | 3.240 | N/A (raw only, N=5) | 3.558 | 3.338 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 0.658 | 0.725 | N/A (raw only, N=5) | 0.803 | 0.724 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.163 | 0.187 | N/A (raw only, N=5) | 0.251 | 0.195 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.201 | 0.216 | N/A (raw only, N=5) | 0.281 | 0.228 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.096 | 0.122 | N/A (raw only, N=5) | 0.142 | 0.121 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.110 | 0.124 | N/A (raw only, N=5) | 0.146 | 0.126 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.250 | 0.276 | N/A (raw only, N=5) | 0.290 | 0.275 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 0.718 | 0.758 | N/A (raw only, N=5) | 0.856 | 0.772 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 0.057 | 0.058 | N/A (raw only, N=5) | 0.079 | 0.062 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 0.098 | 0.104 | N/A (raw only, N=5) | 0.114 | 0.104 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 0.268 | 0.281 | N/A (raw only, N=5) | 0.294 | 0.281 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.220 | 0.221 | N/A (raw only, N=5) | 0.240 | 0.226 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.035 | 0.037 | N/A (raw only, N=5) | 0.039 | 0.037 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 1.584 | 1.628 | N/A (raw only, N=5) | 1.679 | 1.629 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 16.969 | 17.325 | N/A (raw only, N=5) | 17.844 | 17.386 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 3.377 | 3.479 | N/A (raw only, N=5) | 3.796 | 3.538 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 2.904 | 2.922 | N/A (raw only, N=5) | 3.137 | 2.975 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 2.311 | 2.410 | N/A (raw only, N=5) | 2.598 | 2.432 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 1.839 | 1.856 | N/A (raw only, N=5) | 1.996 | 1.901 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 2.483 | 3.769 | N/A (raw only, N=5) | 3.794 | 3.265 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 4.526 | 4.837 | N/A (raw only, N=5) | 4.913 | 4.735 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 1.797 | 1.824 | N/A (raw only, N=5) | 1.863 | 1.824 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 2.771 | 2.896 | N/A (raw only, N=5) | 3.044 | 2.900 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 2.540 | 2.582 | N/A (raw only, N=5) | 2.744 | 2.607 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 1.593 | 1.605 | N/A (raw only, N=5) | 1.668 | 1.624 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 2.347 | 2.378 | N/A (raw only, N=5) | 2.467 | 2.388 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 1.276 | 1.280 | N/A (raw only, N=5) | 1.329 | 1.293 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 1.365 | 1.392 | N/A (raw only, N=5) | 1.438 | 1.395 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 1.321 | 1.367 | N/A (raw only, N=5) | 1.442 | 1.373 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 1.412 | 1.492 | N/A (raw only, N=5) | 1.557 | 1.479 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 2.168 | 2.312 | N/A (raw only, N=5) | 2.370 | 2.268 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.798 | 0.816 | N/A (raw only, N=5) | 0.853 | 0.821 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.538 | 0.550 | N/A (raw only, N=5) | 0.576 | 0.553 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.654 | 0.668 | N/A (raw only, N=5) | 0.721 | 0.684 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 2.229 | 2.303 | N/A (raw only, N=5) | 2.336 | 2.283 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.767 | 0.790 | N/A (raw only, N=5) | 0.878 | 0.807 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.755 | 0.823 | N/A (raw only, N=5) | 0.862 | 0.817 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 0.904 | 0.952 | N/A (raw only, N=5) | 0.971 | 0.944 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 0.984 | 1.020 | N/A (raw only, N=5) | 1.039 | 1.014 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.107 | 0.112 | N/A (raw only, N=5) | 0.129 | 0.117 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.107 | 0.118 | N/A (raw only, N=5) | 0.121 | 0.115 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 1.935 | 2.193 | N/A (raw only, N=5) | 2.318 | 2.167 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.823 | 3.887 | N/A (raw only, N=5) | 4.075 | 3.918 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 41.257 | 41.428 | N/A (raw only, N=5) | 42.301 | 41.554 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.801 | 1.860 | N/A (raw only, N=5) | 1.945 | 1.880 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.227 | 0.234 | N/A (raw only, N=5) | 0.269 | 0.239 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.818 | 0.898 | N/A (raw only, N=5) | 1.001 | 0.919 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 2.078 | 2.196 | N/A (raw only, N=5) | 2.299 | 2.202 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 2.140 | 2.214 | N/A (raw only, N=5) | 2.335 | 2.233 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.867 | 1.914 | N/A (raw only, N=5) | 1.970 | 1.923 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.048 | 0.065 | N/A (raw only, N=5) | 0.069 | 0.059 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.160 | 1.215 | N/A (raw only, N=5) | 1.436 | 1.251 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.365 | 0.390 | N/A (raw only, N=5) | 0.395 | 0.384 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.499 | 0.540 | N/A (raw only, N=5) | 0.550 | 0.535 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.218 | 0.300 | N/A (raw only, N=5) | 0.481 | 0.310 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 61.861 | 65.334 | N/A (raw only, N=5) | 68.746 | 65.538 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 64.376 | 67.111 | N/A (raw only, N=5) | 72.391 | 67.722 | 5 (19 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[122.310, 114.834, 110.415, 111.350, 112.482]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[18.176, 17.984, 18.145, 18.813, 18.060]` ms
- `inventory_aggregation.count_concrete` (N=5): `[0.804, 0.808, 0.797, 0.794, 0.830]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[0.779, 0.821, 0.732, 0.803, 0.811]` ms
- `inventory_aggregation.inspect_full` (N=5): `[2.246, 2.424, 2.363, 2.338, 2.131]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[3.166, 3.503, 3.558, 3.240, 3.221]` ms
- `item_lookup.exact_id` (N=5): `[0.746, 0.803, 0.725, 0.687, 0.658]` ms
- `item_lookup.display_name` (N=5): `[0.208, 0.251, 0.163, 0.187, 0.164]` ms
- `item_lookup.tag_65` (N=5): `[0.216, 0.281, 0.231, 0.208, 0.201]` ms
- `item_lookup.tag_129` (N=5): `[0.117, 0.122, 0.142, 0.096, 0.127]` ms
- `item_lookup.tag_256` (N=5): `[0.124, 0.110, 0.124, 0.146, 0.129]` ms
- `item_lookup.tag_1000` (N=5): `[0.290, 0.274, 0.285, 0.276, 0.250]` ms
- `item_uses.iron_ingot` (N=5): `[0.758, 0.785, 0.741, 0.718, 0.856]` ms
- `item_uses.t1000_item_000` (N=5): `[0.057, 0.059, 0.079, 0.058, 0.057]` ms
- `item_uses.t256_item_000` (N=5): `[0.114, 0.104, 0.102, 0.105, 0.098]` ms
- `item_uses.tag_1000` (N=5): `[0.268, 0.290, 0.294, 0.271, 0.281]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.228, 0.240, 0.220, 0.220, 0.221]` ms
- `find_recipes.shield` (N=5): `[0.039, 0.037, 0.037, 0.035, 0.035]` ms
- `find_recipes.out_tag_1000` (N=5): `[1.584, 1.628, 1.679, 1.585, 1.671]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[16.969, 17.325, 17.305, 17.484, 17.844]` ms
- `material_shortfall.shield` (N=5): `[3.465, 3.796, 3.479, 3.574, 3.377]` ms
- `material_shortfall.tag_65` (N=5): `[3.003, 3.137, 2.922, 2.904, 2.907]` ms
- `material_shortfall.tag_129` (N=5): `[2.410, 2.456, 2.311, 2.384, 2.598]` ms
- `material_shortfall.tag_256` (N=5): `[1.996, 1.856, 1.839, 1.849, 1.965]` ms
- `material_shortfall.tag_1000` (N=5): `[3.774, 2.503, 3.794, 3.769, 2.483]` ms
- `material_shortfall.overlap_alloy` (N=5): `[4.913, 4.837, 4.526, 4.854, 4.543]` ms
- `material_shortfall.carried_unknown` (N=5): `[1.863, 1.824, 1.809, 1.797, 1.825]` ms
- `evidence_generation.held_item` (N=5): `[2.896, 2.854, 2.937, 2.771, 3.044]` ms
- `evidence_generation.item_uses` (N=5): `[2.582, 2.744, 2.606, 2.566, 2.540]` ms
- `evidence_generation.crafting_recipe` (N=5): `[1.668, 1.605, 1.594, 1.659, 1.593]` ms
- `evidence_generation.material_shortfall` (N=5): `[2.378, 2.467, 2.379, 2.369, 2.347]` ms
- `evidence_generation.item_count` (N=5): `[1.299, 1.329, 1.280, 1.279, 1.276]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[1.392, 1.385, 1.395, 1.438, 1.365]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[1.367, 1.331, 1.442, 1.403, 1.321]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[1.557, 1.495, 1.492, 1.412, 1.442]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[2.370, 2.177, 2.312, 2.168, 2.313]` ms
- `evidence_generation.chest_contents` (N=5): `[0.812, 0.853, 0.825, 0.798, 0.816]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.576, 0.561, 0.550, 0.538, 0.540]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.721, 0.712, 0.665, 0.654, 0.668]` ms
- `evidence_generation.identify_held_mod` (N=5): `[2.312, 2.229, 2.303, 2.237, 2.336]` ms
- `evidence_generation.targeted_block` (N=5): `[0.790, 0.817, 0.767, 0.780, 0.878]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.823, 0.793, 0.862, 0.755, 0.852]` ms
- `evidence_generation.exploration` (N=5): `[0.955, 0.971, 0.952, 0.938, 0.904]` ms
- `evidence_generation.machine_processing` (N=5): `[0.984, 1.039, 1.029, 0.998, 1.020]` ms
- `evidence_generation.process_heating` (N=5): `[0.112, 0.129, 0.108, 0.107, 0.129]` ms
- `evidence_generation.output_probability` (N=5): `[0.118, 0.119, 0.109, 0.107, 0.121]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[1.935, 2.318, 2.210, 2.193, 2.179]` ms
- `planning.prepare_turn_passthrough` (N=5): `[3.859, 4.075, 3.823, 3.887, 3.945]` ms
- `planning.prepare_turn_open_ended` (N=5): `[41.480, 41.257, 41.303, 41.428, 42.301]` ms
- `planning_tool.inspect_target` (N=5): `[1.938, 1.856, 1.945, 1.860, 1.801]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.227, 0.234, 0.228, 0.269, 0.235]` ms
- `planning_tool.identify_mod` (N=5): `[0.898, 0.983, 1.001, 0.818, 0.893]` ms
- `planning_tool.query_inventory` (N=5): `[2.299, 2.196, 2.240, 2.196, 2.078]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[2.335, 2.214, 2.173, 2.140, 2.300]` ms
- `planning_tool.query_recipe` (N=5): `[1.867, 1.970, 1.955, 1.914, 1.909]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.065, 0.069, 0.049, 0.065, 0.048]` ms
- `planning_tool.query_item_uses` (N=5): `[1.160, 1.436, 1.215, 1.283, 1.161]` ms
- `planning_tool.query_observations` (N=5): `[0.365, 0.391, 0.390, 0.395, 0.382]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.499, 0.540, 0.538, 0.549, 0.550]` ms
- `serialization_size.gson_bundle` (N=5): `[0.218, 0.328, 0.224, 0.481, 0.300]` ms
- `serialization_size.openai_http_loopback` (N=5): `[63.415, 68.335, 65.334, 68.746, 61.861]` ms
- `reload_index` (N=5): `[64.376, 69.156, 72.391, 65.575, 67.111]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 15 | 3 | 24.687 | 25.289 | 31.764 | 32.260 | 26.671 | 1 (2 ms) | `PASS` |
| `reload_index` | 15 | 3 | 21.987 | 22.432 | 23.616 | 25.720 | 22.603 | 1 (2 ms) | `PASS` |
| `item_lookup.exact_id` | 100 | 50 | 0.008 | 0.010 | 0.020 | 0.101 | 0.012 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 100 | 50 | 0.004 | 0.006 | 0.022 | 0.105 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 100 | 50 | 0.005 | 0.005 | 0.018 | 0.077 | 0.008 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 100 | 50 | 0.006 | 0.007 | 0.020 | 0.061 | 0.010 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 100 | 50 | 0.009 | 0.009 | 0.010 | 0.026 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 100 | 50 | 0.032 | 0.033 | 0.035 | 0.048 | 0.034 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 100 | 50 | 0.016 | 0.018 | 0.030 | 0.064 | 0.020 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 100 | 50 | 0.004 | 0.004 | 0.013 | 0.063 | 0.006 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 100 | 50 | 0.007 | 0.007 | 0.010 | 0.044 | 0.008 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 30 | 5 | 0.040 | 0.046 | 0.063 | 0.064 | 0.048 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 100 | 50 | 0.006 | 0.007 | 0.017 | 0.046 | 0.008 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 100 | 50 | 0.004 | 0.005 | 0.007 | 0.034 | 0.005 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 100 | 50 | 0.062 | 0.063 | 0.141 | 0.186 | 0.072 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 100 | 50 | 0.427 | 0.517 | 0.716 | 0.847 | 0.540 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 100 | 50 | 0.498 | 0.835 | 1.041 | 1.485 | 0.777 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 20 | 5 | 0.635 | 0.673 | 0.721 | 0.722 | 0.676 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 20 | 5 | 0.640 | 0.670 | 0.718 | 0.770 | 0.675 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 20 | 5 | 0.680 | 0.713 | 0.752 | 0.842 | 0.717 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 20 | 5 | 1.201 | 1.234 | 1.614 | 1.642 | 1.279 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 100 | 50 | 0.496 | 0.556 | 0.629 | 0.691 | 0.565 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 100 | 50 | 0.574 | 0.624 | 0.694 | 0.743 | 0.629 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 30 | 5 | 0.265 | 0.308 | 0.406 | 0.457 | 0.312 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 100 | 50 | 0.092 | 0.100 | 0.170 | 0.229 | 0.117 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 100 | 50 | 0.320 | 0.333 | 0.357 | 0.372 | 0.335 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 100 | 50 | 0.223 | 0.250 | 0.327 | 0.733 | 0.264 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 100 | 50 | 0.265 | 0.280 | 0.559 | 0.595 | 0.317 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 100 | 50 | 0.219 | 0.249 | 0.330 | 0.465 | 0.259 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 100 | 50 | 0.230 | 0.246 | 0.402 | 0.531 | 0.269 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 100 | 50 | 0.235 | 0.275 | 0.330 | 3.617 | 0.312 | 1 (4 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 100 | 50 | 0.408 | 0.434 | 0.462 | 0.498 | 0.436 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 100 | 50 | 0.196 | 0.210 | 0.244 | 0.269 | 0.214 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 20 | 5 | 0.265 | 0.289 | 0.314 | 0.340 | 0.289 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 20 | 5 | 0.289 | 0.310 | 0.346 | 0.355 | 0.314 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 20 | 5 | 0.362 | 0.380 | 0.399 | 0.399 | 0.382 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 20 | 5 | 1.109 | 1.126 | 1.162 | 1.167 | 1.131 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 100 | 50 | 0.057 | 0.060 | 0.085 | 0.135 | 0.064 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 100 | 50 | 0.049 | 0.052 | 0.078 | 0.134 | 0.056 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 100 | 50 | 0.063 | 0.072 | 0.114 | 0.265 | 0.080 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 100 | 50 | 0.249 | 0.284 | 0.351 | 0.561 | 0.291 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 100 | 50 | 0.180 | 0.190 | 0.247 | 0.306 | 0.199 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 100 | 50 | 0.209 | 0.245 | 0.300 | 0.404 | 0.247 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 100 | 50 | 0.176 | 0.189 | 0.235 | 0.268 | 0.196 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 100 | 50 | 0.132 | 0.195 | 0.228 | 0.303 | 0.183 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 100 | 50 | 0.024 | 0.026 | 0.043 | 0.083 | 0.029 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 100 | 50 | 0.026 | 0.027 | 0.036 | 0.054 | 0.029 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 100 | 50 | 0.381 | 0.420 | 0.501 | 3.432 | 0.459 | 1 (2 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 100 | 50 | 0.024 | 0.026 | 0.059 | 0.329 | 0.036 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 30 | 5 | 3.833 | 4.207 | 4.999 | 5.177 | 4.330 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 100 | 50 | 0.026 | 0.034 | 0.069 | 0.179 | 0.040 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 100 | 50 | 0.015 | 0.018 | 0.049 | 0.091 | 0.023 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 100 | 50 | 0.022 | 0.024 | 0.036 | 0.055 | 0.026 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 100 | 50 | 0.196 | 0.210 | 0.264 | 0.294 | 0.217 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 30 | 5 | 0.888 | 0.934 | 1.728 | 12.329 | 1.357 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 100 | 50 | 0.016 | 0.018 | 0.033 | 0.070 | 0.020 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 100 | 50 | 0.002 | 0.002 | 0.003 | 0.026 | 0.002 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 100 | 50 | 0.039 | 0.042 | 0.056 | 0.118 | 0.045 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 100 | 50 | 0.031 | 0.035 | 0.067 | 0.341 | 0.041 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 30 | 5 | 0.091 | 0.114 | 0.174 | 0.187 | 0.122 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 30 | 5 | 0.040 | 0.046 | 0.057 | 0.074 | 0.047 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | 5 | 5.901 | 6.907 | 7.063 | 7.630 | 6.547 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=3000, recipes=5000, tags=720)
- **Cold Fresh JVMs (N=5)**: median=`2.000 MiB` (`2097248` B), range=`[2.000, 2.001] MiB`, raw=`[2.001, 2.0, 2.0, 2.0, 2.0]` MiB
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

