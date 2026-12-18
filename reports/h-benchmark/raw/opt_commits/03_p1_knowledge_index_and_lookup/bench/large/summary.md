# Aria H-Benchmark Summary — Tier `large`

- **Commit SHA**: `3d65b39+P1`
- **JAR SHA-256**: `514f766b3df77b6421b71134bd9ab58bc9b3e312b398bd2c60bfc6094ce57d8a`
- **Fixture SHA-256**: `78410b6da7890825febb44cc58ffbb9df67d864f3344b2659558d3fcc8a7ada0` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[1984774, 1984885, 1985023, 1985137, 1985255]` (distinct=`True`), warm JVM PID=`1985371`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13711` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10422` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 559.586 | 617.046 | N/A (raw only, N=5) | 786.776 | 641.241 | 5 (39 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 101.198 | 104.049 | N/A (raw only, N=5) | 108.154 | 104.581 | 5 (28 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 6.701 | 6.962 | N/A (raw only, N=5) | 7.591 | 7.069 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 5.344 | 5.547 | N/A (raw only, N=5) | 6.451 | 5.672 | 1 (1 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 17.106 | 18.522 | N/A (raw only, N=5) | 18.606 | 18.041 | 2 (2 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 21.169 | 21.796 | N/A (raw only, N=5) | 22.878 | 21.809 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 0.741 | 0.823 | N/A (raw only, N=5) | 0.883 | 0.813 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.151 | 0.159 | N/A (raw only, N=5) | 0.186 | 0.167 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.228 | 0.248 | N/A (raw only, N=5) | 0.292 | 0.251 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.091 | 0.104 | N/A (raw only, N=5) | 0.132 | 0.108 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.094 | 0.098 | N/A (raw only, N=5) | 0.112 | 0.100 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.234 | 0.248 | N/A (raw only, N=5) | 0.254 | 0.246 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 0.862 | 0.940 | N/A (raw only, N=5) | 0.997 | 0.933 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 0.260 | 0.284 | N/A (raw only, N=5) | 0.310 | 0.285 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 0.557 | 0.574 | N/A (raw only, N=5) | 0.601 | 0.578 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 0.475 | 0.494 | N/A (raw only, N=5) | 1.442 | 0.732 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.209 | 0.219 | N/A (raw only, N=5) | 0.255 | 0.223 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.031 | 0.036 | N/A (raw only, N=5) | 0.048 | 0.038 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 1.581 | 1.618 | N/A (raw only, N=5) | 1.784 | 1.650 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 24.624 | 25.300 | N/A (raw only, N=5) | 27.054 | 25.755 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 19.647 | 21.750 | N/A (raw only, N=5) | 22.881 | 21.390 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 9.993 | 11.015 | N/A (raw only, N=5) | 11.215 | 10.657 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 9.153 | 9.988 | N/A (raw only, N=5) | 10.119 | 9.770 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 9.052 | 10.225 | N/A (raw only, N=5) | 11.435 | 10.174 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 12.361 | 12.651 | N/A (raw only, N=5) | 13.317 | 12.783 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 15.623 | 16.653 | N/A (raw only, N=5) | 17.508 | 16.551 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 13.956 | 14.266 | N/A (raw only, N=5) | 14.786 | 14.284 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 3.929 | 4.282 | N/A (raw only, N=5) | 4.321 | 4.199 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 11.216 | 13.392 | N/A (raw only, N=5) | 14.145 | 13.058 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 11.069 | 13.722 | N/A (raw only, N=5) | 15.260 | 13.285 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 13.894 | 17.352 | N/A (raw only, N=5) | 19.516 | 16.895 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 5.069 | 6.080 | N/A (raw only, N=5) | 10.029 | 6.676 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 5.397 | 5.880 | N/A (raw only, N=5) | 7.041 | 6.070 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 5.407 | 5.607 | N/A (raw only, N=5) | 6.789 | 5.865 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 5.367 | 5.648 | N/A (raw only, N=5) | 7.037 | 5.978 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 9.764 | 10.186 | N/A (raw only, N=5) | 11.261 | 10.343 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.491 | 0.515 | N/A (raw only, N=5) | 0.736 | 0.560 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.206 | 0.213 | N/A (raw only, N=5) | 0.425 | 0.254 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.317 | 0.336 | N/A (raw only, N=5) | 0.454 | 0.362 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 1.478 | 1.612 | N/A (raw only, N=5) | 2.167 | 1.688 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.719 | 0.756 | N/A (raw only, N=5) | 0.781 | 0.755 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.750 | 0.787 | N/A (raw only, N=5) | 0.817 | 0.782 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 1.231 | 1.279 | N/A (raw only, N=5) | 1.328 | 1.283 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 3.955 | 4.530 | N/A (raw only, N=5) | 4.651 | 4.428 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.107 | 0.111 | N/A (raw only, N=5) | 0.116 | 0.112 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.115 | 0.164 | N/A (raw only, N=5) | 0.176 | 0.148 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 12.518 | 13.871 | N/A (raw only, N=5) | 14.283 | 13.521 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.936 | 3.956 | N/A (raw only, N=5) | 4.113 | 3.991 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 49.434 | 50.924 | N/A (raw only, N=5) | 51.837 | 50.649 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.687 | 1.816 | N/A (raw only, N=5) | 2.104 | 1.869 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.225 | 0.229 | N/A (raw only, N=5) | 0.235 | 0.229 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.776 | 0.883 | N/A (raw only, N=5) | 0.925 | 0.862 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 7.970 | 8.167 | N/A (raw only, N=5) | 9.024 | 8.313 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 10.475 | 11.364 | N/A (raw only, N=5) | 11.686 | 11.295 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.964 | 2.038 | N/A (raw only, N=5) | 2.089 | 2.027 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.046 | 0.048 | N/A (raw only, N=5) | 0.051 | 0.048 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.196 | 1.236 | N/A (raw only, N=5) | 1.261 | 1.235 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.406 | 0.410 | N/A (raw only, N=5) | 0.424 | 0.413 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.580 | 0.592 | N/A (raw only, N=5) | 0.661 | 0.610 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.246 | 0.268 | N/A (raw only, N=5) | 0.301 | 0.269 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 61.941 | 63.819 | N/A (raw only, N=5) | 67.010 | 64.218 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 371.850 | 386.254 | N/A (raw only, N=5) | 388.083 | 382.542 | 5 (26 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[786.776, 559.586, 617.046, 636.876, 605.924]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[101.198, 102.045, 107.460, 108.154, 104.049]` ms
- `inventory_aggregation.count_concrete` (N=5): `[7.591, 6.861, 6.962, 7.231, 6.701]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[5.435, 6.451, 5.583, 5.344, 5.547]` ms
- `inventory_aggregation.inspect_full` (N=5): `[18.576, 17.394, 17.106, 18.522, 18.606]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[21.830, 21.169, 21.796, 21.373, 22.878]` ms
- `item_lookup.exact_id` (N=5): `[0.741, 0.883, 0.835, 0.781, 0.823]` ms
- `item_lookup.display_name` (N=5): `[0.151, 0.184, 0.157, 0.159, 0.186]` ms
- `item_lookup.tag_65` (N=5): `[0.292, 0.248, 0.228, 0.228, 0.259]` ms
- `item_lookup.tag_129` (N=5): `[0.104, 0.091, 0.092, 0.120, 0.132]` ms
- `item_lookup.tag_256` (N=5): `[0.095, 0.101, 0.094, 0.112, 0.098]` ms
- `item_lookup.tag_1000` (N=5): `[0.248, 0.245, 0.254, 0.252, 0.234]` ms
- `item_uses.iron_ingot` (N=5): `[0.940, 0.862, 0.896, 0.969, 0.997]` ms
- `item_uses.t1000_item_000` (N=5): `[0.302, 0.260, 0.310, 0.270, 0.284]` ms
- `item_uses.t256_item_000` (N=5): `[0.557, 0.601, 0.574, 0.595, 0.561]` ms
- `item_uses.tag_1000` (N=5): `[0.494, 0.475, 0.757, 0.493, 1.442]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.219, 0.255, 0.209, 0.211, 0.221]` ms
- `find_recipes.shield` (N=5): `[0.036, 0.031, 0.043, 0.048, 0.034]` ms
- `find_recipes.out_tag_1000` (N=5): `[1.608, 1.618, 1.581, 1.784, 1.657]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[24.624, 25.161, 25.300, 27.054, 26.634]` ms
- `material_shortfall.shield` (N=5): `[20.317, 19.647, 21.750, 22.881, 22.356]` ms
- `material_shortfall.tag_65` (N=5): `[11.015, 10.004, 9.993, 11.215, 11.058]` ms
- `material_shortfall.tag_129` (N=5): `[9.988, 9.153, 9.496, 10.093, 10.119]` ms
- `material_shortfall.tag_256` (N=5): `[9.313, 10.225, 9.052, 11.435, 10.844]` ms
- `material_shortfall.tag_1000` (N=5): `[12.651, 12.487, 12.361, 13.317, 13.101]` ms
- `material_shortfall.overlap_alloy` (N=5): `[16.653, 15.623, 15.961, 17.012, 17.508]` ms
- `material_shortfall.carried_unknown` (N=5): `[14.324, 14.090, 13.956, 14.266, 14.786]` ms
- `evidence_generation.held_item` (N=5): `[4.294, 3.929, 4.321, 4.282, 4.168]` ms
- `evidence_generation.item_uses` (N=5): `[13.392, 11.216, 13.973, 12.567, 14.145]` ms
- `evidence_generation.crafting_recipe` (N=5): `[12.185, 11.069, 15.260, 14.188, 13.722]` ms
- `evidence_generation.material_shortfall` (N=5): `[18.969, 13.894, 19.516, 14.744, 17.352]` ms
- `evidence_generation.item_count` (N=5): `[6.080, 5.788, 10.029, 6.416, 5.069]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[5.397, 7.041, 5.880, 5.705, 6.328]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[5.407, 6.789, 5.412, 5.607, 6.111]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[5.571, 7.037, 5.367, 5.648, 6.270]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[9.902, 11.261, 9.764, 10.186, 10.602]` ms
- `evidence_generation.chest_contents` (N=5): `[0.556, 0.736, 0.491, 0.504, 0.515]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.206, 0.425, 0.219, 0.207, 0.213]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.317, 0.454, 0.322, 0.379, 0.336]` ms
- `evidence_generation.identify_held_mod` (N=5): `[1.478, 2.167, 1.534, 1.612, 1.650]` ms
- `evidence_generation.targeted_block` (N=5): `[0.741, 0.781, 0.719, 0.780, 0.756]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.761, 0.817, 0.750, 0.794, 0.787]` ms
- `evidence_generation.exploration` (N=5): `[1.253, 1.231, 1.279, 1.328, 1.323]` ms
- `evidence_generation.machine_processing` (N=5): `[4.442, 3.955, 4.530, 4.563, 4.651]` ms
- `evidence_generation.process_heating` (N=5): `[0.111, 0.107, 0.110, 0.113, 0.116]` ms
- `evidence_generation.output_probability` (N=5): `[0.115, 0.117, 0.176, 0.168, 0.164]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[13.871, 12.843, 12.518, 14.090, 14.283]` ms
- `planning.prepare_turn_passthrough` (N=5): `[3.950, 3.999, 3.956, 4.113, 3.936]` ms
- `planning.prepare_turn_open_ended` (N=5): `[49.739, 50.924, 49.434, 51.837, 51.308]` ms
- `planning_tool.inspect_target` (N=5): `[2.012, 2.104, 1.816, 1.726, 1.687]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.235, 0.230, 0.225, 0.229, 0.228]` ms
- `planning_tool.identify_mod` (N=5): `[0.885, 0.883, 0.776, 0.925, 0.840]` ms
- `planning_tool.query_inventory` (N=5): `[8.167, 7.970, 8.113, 9.024, 8.290]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[11.321, 11.364, 10.475, 11.631, 11.686]` ms
- `planning_tool.query_recipe` (N=5): `[2.089, 2.056, 1.964, 2.038, 1.990]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.050, 0.046, 0.046, 0.048, 0.051]` ms
- `planning_tool.query_item_uses` (N=5): `[1.196, 1.236, 1.261, 1.248, 1.233]` ms
- `planning_tool.query_observations` (N=5): `[0.424, 0.416, 0.410, 0.406, 0.408]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.580, 0.592, 0.661, 0.632, 0.585]` ms
- `serialization_size.gson_bundle` (N=5): `[0.268, 0.246, 0.301, 0.250, 0.280]` ms
- `serialization_size.openai_http_loopback` (N=5): `[61.941, 62.627, 65.695, 63.819, 67.010]` ms
- `reload_index` (N=5): `[371.850, 380.127, 388.083, 386.254, 386.394]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 10 | 2 | 309.613 | 326.656 | 361.533 | 373.518 | 332.056 | 5 (58 ms) | `PASS` |
| `reload_index` | 10 | 2 | 299.793 | 305.949 | 316.957 | 320.581 | 307.326 | 7 (41 ms) | `PASS` |
| `item_lookup.exact_id` | 40 | 25 | 0.011 | 0.013 | 0.027 | 0.039 | 0.015 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 40 | 25 | 0.007 | 0.008 | 0.015 | 0.041 | 0.010 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 40 | 25 | 0.012 | 0.013 | 0.029 | 0.099 | 0.016 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 40 | 25 | 0.020 | 0.021 | 0.033 | 0.042 | 0.023 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 40 | 25 | 0.010 | 0.010 | 0.016 | 0.036 | 0.012 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 40 | 25 | 0.034 | 0.035 | 0.056 | 0.074 | 0.038 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 40 | 25 | 0.032 | 0.034 | 0.063 | 0.107 | 0.040 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 40 | 25 | 0.046 | 0.048 | 0.081 | 0.135 | 0.054 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 40 | 25 | 0.044 | 0.049 | 0.065 | 0.076 | 0.051 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 15 | 3 | 0.083 | 0.224 | 0.261 | 0.264 | 0.178 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 40 | 25 | 0.008 | 0.009 | 0.020 | 0.039 | 0.010 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 40 | 25 | 0.005 | 0.006 | 0.029 | 0.047 | 0.009 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 40 | 25 | 0.066 | 0.077 | 0.102 | 0.135 | 0.081 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 40 | 25 | 3.113 | 3.542 | 7.145 | 8.238 | 4.222 | 1 (3 ms) | `PASS` |
| `material_shortfall.shield` | 40 | 25 | 6.443 | 6.615 | 6.870 | 12.490 | 6.772 | 1 (5 ms) | `PASS` |
| `material_shortfall.tag_65` | 12 | 3 | 4.228 | 4.275 | 4.431 | 4.467 | 4.297 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 12 | 3 | 4.035 | 4.101 | 4.248 | 4.360 | 4.111 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 12 | 3 | 4.292 | 4.336 | 4.366 | 4.373 | 4.334 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 12 | 3 | 8.601 | 8.682 | 10.898 | 12.463 | 9.077 | 1 (4 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 40 | 25 | 6.706 | 6.913 | 7.157 | 11.244 | 7.042 | 1 (3 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 40 | 25 | 5.091 | 5.315 | 5.653 | 12.387 | 5.543 | 1 (7 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 15 | 3 | 39.302 | 40.568 | 46.023 | 46.506 | 41.530 | 6 (13 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 40 | 25 | 0.613 | 0.630 | 0.642 | 0.697 | 0.631 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 40 | 25 | 1.838 | 1.857 | 1.931 | 1.973 | 1.864 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 40 | 25 | 5.173 | 5.256 | 7.043 | 11.927 | 5.543 | 3 (9 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 40 | 25 | 4.044 | 4.867 | 4.971 | 5.722 | 4.560 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 40 | 25 | 0.540 | 0.589 | 0.633 | 0.656 | 0.591 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 40 | 25 | 1.166 | 1.353 | 1.532 | 1.572 | 1.346 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 40 | 25 | 3.109 | 3.177 | 4.194 | 4.499 | 3.281 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 40 | 25 | 6.565 | 6.652 | 7.673 | 12.077 | 6.887 | 3 (6 ms) | `PASS` |
| `evidence_generation.item_count` | 40 | 25 | 2.880 | 2.945 | 2.996 | 6.322 | 3.032 | 1 (3 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 12 | 3 | 3.837 | 3.879 | 3.950 | 3.958 | 3.890 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 12 | 3 | 3.977 | 4.014 | 4.072 | 4.083 | 4.023 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 12 | 3 | 4.093 | 4.134 | 5.572 | 7.286 | 4.392 | 1 (3 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 12 | 3 | 8.647 | 8.692 | 8.753 | 8.758 | 8.688 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 40 | 25 | 0.062 | 0.066 | 0.084 | 0.097 | 0.070 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 40 | 25 | 0.052 | 0.055 | 0.083 | 0.291 | 0.064 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 40 | 25 | 0.080 | 0.085 | 0.108 | 0.227 | 0.092 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 40 | 25 | 0.583 | 0.614 | 0.736 | 0.856 | 0.631 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 40 | 25 | 0.211 | 0.237 | 0.307 | 0.389 | 0.247 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 40 | 25 | 0.242 | 0.268 | 0.303 | 0.325 | 0.268 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 40 | 25 | 0.507 | 0.533 | 0.610 | 0.703 | 0.549 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 40 | 25 | 0.803 | 0.853 | 0.922 | 1.051 | 0.862 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 40 | 25 | 0.028 | 0.029 | 0.042 | 0.054 | 0.031 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 40 | 25 | 0.029 | 0.032 | 0.051 | 0.070 | 0.034 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 40 | 25 | 6.407 | 6.487 | 6.816 | 9.991 | 6.650 | 1 (2 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 40 | 25 | 0.027 | 0.028 | 0.041 | 0.051 | 0.031 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 15 | 3 | 9.202 | 9.923 | 10.825 | 11.518 | 9.994 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 40 | 25 | 0.032 | 0.035 | 0.069 | 0.170 | 0.043 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 40 | 25 | 0.017 | 0.019 | 0.057 | 0.210 | 0.029 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 40 | 25 | 0.025 | 0.026 | 0.049 | 0.056 | 0.029 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 40 | 25 | 2.845 | 2.958 | 3.140 | 3.261 | 2.970 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 15 | 3 | 8.750 | 8.798 | 8.875 | 8.886 | 8.802 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 40 | 25 | 0.018 | 0.020 | 0.031 | 0.039 | 0.022 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 40 | 25 | 0.002 | 0.002 | 0.022 | 0.045 | 0.005 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 40 | 25 | 0.050 | 0.054 | 0.090 | 0.324 | 0.066 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 40 | 25 | 0.036 | 0.039 | 0.064 | 0.075 | 0.044 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 15 | 3 | 0.113 | 0.130 | 0.161 | 0.182 | 0.133 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 15 | 3 | 0.059 | 0.064 | 0.091 | 0.101 | 0.069 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 15 | 3 | 5.816 | 6.944 | 7.299 | 7.883 | 6.864 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=30000, recipes=60000, tags=4000)
- **Cold Fresh JVMs (N=5)**: median=`16.904 MiB` (`17725480` B), range=`[16.903, 16.931] MiB`, raw=`[16.904, 16.903, 16.931, 16.93, 16.904]` MiB
- **Warm JVM Trials (N=3)**: median=`16.872 MiB` (`17691384` B), range=`[16.836, 16.876] MiB`, raw=`[16.836, 16.872, 16.876]` MiB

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

