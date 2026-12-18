# Aria H-Benchmark Summary — Tier `large`

- **Commit SHA**: `fdd9d6c+P2a`
- **JAR SHA-256**: `3c0f4211bc7da7f9272ff42632f0ccb99294638dcfe5343e3584a01f24590172`
- **Fixture SHA-256**: `78410b6da7890825febb44cc58ffbb9df67d864f3344b2659558d3fcc8a7ada0` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[1999103, 1999219, 1999336, 1999448, 1999559]` (distinct=`True`), warm JVM PID=`1999675`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13711` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10422` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 603.111 | 614.253 | N/A (raw only, N=5) | 644.986 | 622.805 | 5 (42 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 25.931 | 27.795 | N/A (raw only, N=5) | 34.016 | 29.347 | 2 (12 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 6.190 | 7.153 | N/A (raw only, N=5) | 7.279 | 6.931 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 4.826 | 5.193 | N/A (raw only, N=5) | 7.232 | 5.609 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 16.680 | 17.146 | N/A (raw only, N=5) | 17.845 | 17.253 | 3 (3 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 20.006 | 20.978 | N/A (raw only, N=5) | 24.192 | 21.583 | 1 (2 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 0.779 | 0.878 | N/A (raw only, N=5) | 0.987 | 0.877 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.151 | 0.183 | N/A (raw only, N=5) | 0.199 | 0.178 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.305 | 0.314 | N/A (raw only, N=5) | 0.399 | 0.329 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.090 | 0.094 | N/A (raw only, N=5) | 0.105 | 0.096 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.089 | 0.095 | N/A (raw only, N=5) | 0.107 | 0.096 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.230 | 0.247 | N/A (raw only, N=5) | 0.313 | 0.264 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 0.997 | 1.075 | N/A (raw only, N=5) | 1.185 | 1.084 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 0.257 | 0.265 | N/A (raw only, N=5) | 0.286 | 0.271 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 0.627 | 0.697 | N/A (raw only, N=5) | 0.914 | 0.721 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 0.494 | 0.520 | N/A (raw only, N=5) | 1.843 | 0.922 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.200 | 0.220 | N/A (raw only, N=5) | 0.249 | 0.223 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.030 | 0.032 | N/A (raw only, N=5) | 0.036 | 0.033 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 1.600 | 1.633 | N/A (raw only, N=5) | 1.802 | 1.661 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 25.210 | 27.069 | N/A (raw only, N=5) | 28.133 | 26.792 | 1 (1 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 18.897 | 20.207 | N/A (raw only, N=5) | 20.846 | 20.096 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 9.502 | 10.200 | N/A (raw only, N=5) | 10.575 | 10.107 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 8.814 | 8.925 | N/A (raw only, N=5) | 9.398 | 9.072 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 8.517 | 10.103 | N/A (raw only, N=5) | 10.258 | 9.788 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 10.702 | 11.908 | N/A (raw only, N=5) | 12.177 | 11.725 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 11.295 | 14.354 | N/A (raw only, N=5) | 14.668 | 13.777 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 12.946 | 13.286 | N/A (raw only, N=5) | 19.498 | 14.506 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 3.691 | 3.941 | N/A (raw only, N=5) | 5.292 | 4.132 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 11.283 | 11.740 | N/A (raw only, N=5) | 16.705 | 13.354 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 9.933 | 10.599 | N/A (raw only, N=5) | 15.608 | 11.545 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 12.260 | 12.729 | N/A (raw only, N=5) | 20.194 | 14.428 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 3.694 | 3.732 | N/A (raw only, N=5) | 9.871 | 5.116 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 4.952 | 5.058 | N/A (raw only, N=5) | 9.880 | 6.096 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 4.821 | 4.969 | N/A (raw only, N=5) | 9.640 | 5.943 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 4.859 | 5.122 | N/A (raw only, N=5) | 5.390 | 5.083 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 9.450 | 9.743 | N/A (raw only, N=5) | 10.120 | 9.726 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.524 | 0.682 | N/A (raw only, N=5) | 0.703 | 0.625 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.192 | 0.361 | N/A (raw only, N=5) | 0.388 | 0.306 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.272 | 0.449 | N/A (raw only, N=5) | 0.469 | 0.392 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 1.467 | 1.875 | N/A (raw only, N=5) | 1.930 | 1.761 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.780 | 0.828 | N/A (raw only, N=5) | 0.963 | 0.859 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.831 | 0.838 | N/A (raw only, N=5) | 0.868 | 0.847 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 1.114 | 1.161 | N/A (raw only, N=5) | 1.411 | 1.203 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 4.428 | 4.453 | N/A (raw only, N=5) | 4.667 | 4.522 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.110 | 0.113 | N/A (raw only, N=5) | 0.143 | 0.122 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.118 | 0.139 | N/A (raw only, N=5) | 0.151 | 0.135 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 10.855 | 11.960 | N/A (raw only, N=5) | 12.698 | 11.721 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.843 | 3.942 | N/A (raw only, N=5) | 4.033 | 3.938 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 48.861 | 49.663 | N/A (raw only, N=5) | 50.074 | 49.519 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.654 | 1.775 | N/A (raw only, N=5) | 2.132 | 1.855 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.211 | 0.230 | N/A (raw only, N=5) | 0.239 | 0.227 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.891 | 0.961 | N/A (raw only, N=5) | 1.022 | 0.952 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 6.720 | 6.940 | N/A (raw only, N=5) | 7.402 | 7.038 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 10.204 | 10.567 | N/A (raw only, N=5) | 10.876 | 10.577 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.916 | 1.949 | N/A (raw only, N=5) | 2.119 | 1.987 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.048 | 0.048 | N/A (raw only, N=5) | 0.058 | 0.051 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.204 | 1.308 | N/A (raw only, N=5) | 1.337 | 1.284 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.386 | 0.415 | N/A (raw only, N=5) | 0.432 | 0.412 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.602 | 0.650 | N/A (raw only, N=5) | 0.677 | 0.647 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.242 | 0.272 | N/A (raw only, N=5) | 0.291 | 0.271 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 60.742 | 61.983 | N/A (raw only, N=5) | 66.102 | 62.590 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 357.173 | 368.918 | N/A (raw only, N=5) | 389.606 | 369.783 | 5 (25 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[603.111, 607.216, 614.253, 644.986, 644.458]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[32.900, 26.091, 25.931, 27.795, 34.016]` ms
- `inventory_aggregation.count_concrete` (N=5): `[7.212, 7.153, 6.190, 7.279, 6.821]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[5.715, 7.232, 4.826, 5.193, 5.079]` ms
- `inventory_aggregation.inspect_full` (N=5): `[16.791, 17.801, 16.680, 17.845, 17.146]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[20.698, 20.978, 24.192, 22.041, 20.006]` ms
- `item_lookup.exact_id` (N=5): `[0.779, 0.788, 0.878, 0.955, 0.987]` ms
- `item_lookup.display_name` (N=5): `[0.165, 0.199, 0.183, 0.193, 0.151]` ms
- `item_lookup.tag_65` (N=5): `[0.320, 0.305, 0.314, 0.307, 0.399]` ms
- `item_lookup.tag_129` (N=5): `[0.091, 0.090, 0.101, 0.105, 0.094]` ms
- `item_lookup.tag_256` (N=5): `[0.102, 0.090, 0.107, 0.095, 0.089]` ms
- `item_lookup.tag_1000` (N=5): `[0.286, 0.230, 0.313, 0.244, 0.247]` ms
- `item_uses.iron_ingot` (N=5): `[0.997, 1.053, 1.185, 1.075, 1.107]` ms
- `item_uses.t1000_item_000` (N=5): `[0.262, 0.285, 0.286, 0.257, 0.265]` ms
- `item_uses.t256_item_000` (N=5): `[0.914, 0.734, 0.697, 0.632, 0.627]` ms
- `item_uses.tag_1000` (N=5): `[0.494, 0.510, 0.520, 1.843, 1.243]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.200, 0.202, 0.243, 0.220, 0.249]` ms
- `find_recipes.shield` (N=5): `[0.030, 0.032, 0.033, 0.031, 0.036]` ms
- `find_recipes.out_tag_1000` (N=5): `[1.802, 1.613, 1.633, 1.600, 1.658]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[25.210, 27.069, 28.133, 27.134, 26.415]` ms
- `material_shortfall.shield` (N=5): `[20.207, 20.846, 20.523, 18.897, 20.008]` ms
- `material_shortfall.tag_65` (N=5): `[9.718, 10.538, 10.200, 9.502, 10.575]` ms
- `material_shortfall.tag_129` (N=5): `[8.925, 9.398, 9.377, 8.814, 8.844]` ms
- `material_shortfall.tag_256` (N=5): `[10.103, 8.517, 10.258, 9.917, 10.144]` ms
- `material_shortfall.tag_1000` (N=5): `[11.908, 10.702, 12.177, 11.812, 12.026]` ms
- `material_shortfall.overlap_alloy` (N=5): `[14.354, 11.295, 14.668, 14.144, 14.424]` ms
- `material_shortfall.carried_unknown` (N=5): `[13.248, 19.498, 13.553, 12.946, 13.286]` ms
- `evidence_generation.held_item` (N=5): `[3.691, 5.292, 3.726, 3.941, 4.012]` ms
- `evidence_generation.item_uses` (N=5): `[11.283, 16.705, 11.740, 15.504, 11.540]` ms
- `evidence_generation.crafting_recipe` (N=5): `[9.933, 15.608, 10.599, 10.429, 11.158]` ms
- `evidence_generation.material_shortfall` (N=5): `[12.729, 20.194, 14.649, 12.309, 12.260]` ms
- `evidence_generation.item_count` (N=5): `[3.732, 9.871, 4.554, 3.730, 3.694]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[4.962, 9.880, 5.627, 5.058, 4.952]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[4.958, 9.640, 5.326, 4.969, 4.821]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[5.123, 4.859, 5.390, 5.122, 4.918]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[9.803, 9.450, 10.120, 9.743, 9.513]` ms
- `evidence_generation.chest_contents` (N=5): `[0.529, 0.688, 0.682, 0.703, 0.524]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.192, 0.361, 0.373, 0.388, 0.215]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.307, 0.469, 0.449, 0.465, 0.272]` ms
- `evidence_generation.identify_held_mod` (N=5): `[1.613, 1.875, 1.922, 1.930, 1.467]` ms
- `evidence_generation.targeted_block` (N=5): `[0.780, 0.907, 0.963, 0.814, 0.828]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.838, 0.863, 0.831, 0.834, 0.868]` ms
- `evidence_generation.exploration` (N=5): `[1.114, 1.411, 1.196, 1.161, 1.133]` ms
- `evidence_generation.machine_processing` (N=5): `[4.428, 4.433, 4.667, 4.453, 4.628]` ms
- `evidence_generation.process_heating` (N=5): `[0.110, 0.143, 0.133, 0.112, 0.113]` ms
- `evidence_generation.output_probability` (N=5): `[0.139, 0.126, 0.141, 0.151, 0.118]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[10.999, 12.091, 12.698, 11.960, 10.855]` ms
- `planning.prepare_turn_passthrough` (N=5): `[3.843, 3.894, 3.942, 3.976, 4.033]` ms
- `planning.prepare_turn_open_ended` (N=5): `[48.861, 49.097, 49.901, 50.074, 49.663]` ms
- `planning_tool.inspect_target` (N=5): `[1.775, 1.739, 1.654, 1.976, 2.132]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.211, 0.230, 0.239, 0.225, 0.230]` ms
- `planning_tool.identify_mod` (N=5): `[0.891, 0.919, 0.965, 0.961, 1.022]` ms
- `planning_tool.query_inventory` (N=5): `[6.720, 7.402, 7.324, 6.940, 6.803]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[10.567, 10.864, 10.876, 10.372, 10.204]` ms
- `planning_tool.query_recipe` (N=5): `[1.949, 2.019, 1.916, 1.929, 2.119]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.048, 0.051, 0.048, 0.048, 0.058]` ms
- `planning_tool.query_item_uses` (N=5): `[1.308, 1.204, 1.239, 1.337, 1.333]` ms
- `planning_tool.query_observations` (N=5): `[0.421, 0.405, 0.386, 0.415, 0.432]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.655, 0.650, 0.602, 0.677, 0.650]` ms
- `serialization_size.gson_bundle` (N=5): `[0.291, 0.272, 0.242, 0.271, 0.281]` ms
- `serialization_size.openai_http_loopback` (N=5): `[60.816, 60.742, 61.983, 63.308, 66.102]` ms
- `reload_index` (N=5): `[372.190, 389.606, 357.173, 368.918, 361.027]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 10 | 2 | 336.775 | 399.517 | 485.077 | 527.483 | 401.792 | 5 (66 ms) | `PASS` |
| `reload_index` | 10 | 2 | 301.212 | 313.795 | 346.274 | 350.807 | 319.205 | 10 (80 ms) | `PASS` |
| `item_lookup.exact_id` | 40 | 25 | 0.010 | 0.012 | 0.031 | 0.079 | 0.016 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 40 | 25 | 0.006 | 0.006 | 0.023 | 0.059 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 40 | 25 | 0.012 | 0.014 | 0.031 | 0.046 | 0.016 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 40 | 25 | 0.009 | 0.022 | 0.065 | 0.238 | 0.030 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 40 | 25 | 0.011 | 0.011 | 0.034 | 0.050 | 0.015 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 40 | 25 | 0.037 | 0.039 | 0.065 | 0.068 | 0.042 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 40 | 25 | 0.033 | 0.036 | 0.095 | 0.138 | 0.044 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 40 | 25 | 0.047 | 0.050 | 0.086 | 0.166 | 0.057 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 40 | 25 | 0.046 | 0.047 | 0.064 | 0.070 | 0.050 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 15 | 3 | 0.095 | 0.219 | 0.237 | 0.239 | 0.190 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 40 | 25 | 0.008 | 0.009 | 0.030 | 0.063 | 0.013 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 40 | 25 | 0.005 | 0.006 | 0.022 | 0.129 | 0.012 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 40 | 25 | 0.066 | 0.068 | 0.094 | 0.131 | 0.073 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 40 | 25 | 3.010 | 3.309 | 7.792 | 19.446 | 4.206 | 1 (6 ms) | `PASS` |
| `material_shortfall.shield` | 40 | 25 | 6.159 | 6.351 | 6.874 | 16.064 | 6.613 | 1 (8 ms) | `PASS` |
| `material_shortfall.tag_65` | 12 | 3 | 3.962 | 4.061 | 4.161 | 4.173 | 4.065 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 12 | 3 | 3.884 | 3.970 | 4.105 | 4.134 | 3.983 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 12 | 3 | 3.996 | 4.199 | 4.354 | 4.368 | 4.187 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 12 | 3 | 8.610 | 8.632 | 8.823 | 8.922 | 8.670 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 40 | 25 | 6.539 | 6.690 | 6.967 | 9.422 | 6.796 | 1 (2 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 40 | 25 | 4.889 | 5.455 | 7.013 | 13.174 | 5.727 | 1 (6 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 15 | 3 | 0.629 | 0.972 | 1.713 | 1.725 | 1.080 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 40 | 25 | 0.498 | 0.510 | 0.531 | 0.661 | 0.515 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 40 | 25 | 1.720 | 1.737 | 1.816 | 1.871 | 1.750 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 40 | 25 | 4.769 | 4.857 | 5.241 | 7.816 | 4.989 | 1 (2 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 40 | 25 | 3.843 | 3.944 | 5.003 | 9.985 | 4.208 | 1 (5 ms) | `PASS` |
| `evidence_generation.held_item` | 40 | 25 | 0.422 | 0.510 | 0.773 | 0.869 | 0.576 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 40 | 25 | 1.042 | 1.123 | 1.218 | 1.275 | 1.123 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 40 | 25 | 2.746 | 2.865 | 2.967 | 2.976 | 2.862 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 40 | 25 | 6.120 | 6.220 | 6.425 | 9.219 | 6.303 | 1 (2 ms) | `PASS` |
| `evidence_generation.item_count` | 40 | 25 | 2.652 | 2.708 | 3.856 | 8.867 | 2.928 | 1 (5 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 12 | 3 | 3.603 | 3.658 | 3.701 | 3.704 | 3.660 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 12 | 3 | 3.692 | 3.772 | 3.850 | 3.857 | 3.773 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 12 | 3 | 3.793 | 3.843 | 3.942 | 3.954 | 3.852 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 12 | 3 | 8.313 | 8.385 | 8.462 | 8.489 | 8.382 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 40 | 25 | 0.062 | 0.067 | 0.093 | 0.107 | 0.072 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 40 | 25 | 0.051 | 0.056 | 0.081 | 0.286 | 0.065 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 40 | 25 | 0.075 | 0.083 | 0.108 | 0.303 | 0.091 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 40 | 25 | 0.431 | 0.461 | 0.599 | 0.682 | 0.483 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 40 | 25 | 0.199 | 0.221 | 0.322 | 0.332 | 0.233 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 40 | 25 | 0.254 | 0.300 | 0.325 | 0.339 | 0.300 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 40 | 25 | 0.355 | 0.378 | 0.450 | 0.537 | 0.391 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 40 | 25 | 0.805 | 0.835 | 0.923 | 0.954 | 0.845 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 40 | 25 | 0.027 | 0.029 | 0.055 | 2.514 | 0.096 | 1 (2 ms) | `PASS` |
| `evidence_generation.output_probability` | 40 | 25 | 0.037 | 0.040 | 0.053 | 0.059 | 0.041 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 40 | 25 | 5.895 | 6.126 | 6.332 | 9.891 | 6.200 | 1 (2 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 40 | 25 | 0.028 | 0.030 | 0.044 | 0.063 | 0.033 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 15 | 3 | 9.273 | 9.923 | 12.938 | 14.258 | 10.462 | 1 (4 ms) | `PASS` |
| `planning_tool.inspect_target` | 40 | 25 | 0.032 | 0.037 | 0.064 | 0.171 | 0.043 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 40 | 25 | 0.019 | 0.020 | 0.051 | 0.100 | 0.026 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 40 | 25 | 0.025 | 0.032 | 0.053 | 0.061 | 0.033 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 40 | 25 | 2.585 | 2.688 | 2.838 | 3.003 | 2.705 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 15 | 3 | 8.326 | 8.421 | 12.154 | 12.168 | 9.024 | 3 (5 ms) | `PASS` |
| `planning_tool.query_recipe` | 40 | 25 | 0.018 | 0.021 | 0.036 | 0.076 | 0.024 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 40 | 25 | 0.002 | 0.002 | 0.010 | 0.027 | 0.004 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 40 | 25 | 0.051 | 0.054 | 0.088 | 0.324 | 0.066 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 40 | 25 | 0.036 | 0.040 | 0.055 | 0.069 | 0.042 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 15 | 3 | 0.095 | 0.127 | 0.214 | 0.286 | 0.141 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 15 | 3 | 0.051 | 0.059 | 0.076 | 0.091 | 0.062 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 15 | 3 | 5.877 | 6.962 | 7.755 | 7.880 | 6.726 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=30000, recipes=60000, tags=4000)
- **Cold Fresh JVMs (N=5)**: median=`16.905 MiB` (`17725800` B), range=`[16.903, 16.932] MiB`, raw=`[16.903, 16.903, 16.931, 16.932, 16.905]` MiB
- **Warm JVM Trials (N=3)**: median=`16.836 MiB` (`17653656` B), range=`[16.824, 16.876] MiB`, raw=`[16.836, 16.824, 16.876]` MiB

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

