# Aria H-Benchmark Summary — Tier `small`

- **Commit SHA**: `50ca4915a064ae6b47c52970953cfa0ef8d6304c`
- **JAR SHA-256**: `fd81aced0d8d4707380c1ac6f0a093f47a059f846fc6a7b13dadef4b8d044aa9`
- **Fixture SHA-256**: `739894f6edcc1e9ade8eb6617470b58246aee6b5664a0d9665a74e8c71d5a31f` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[1621164, 1621888, 1622011, 1622090, 1622215]` (distinct=`True`), warm JVM PID=`1622474`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13689` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10409` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 256.396 | 264.398 | N/A (raw only, N=5) | 273.420 | 265.350 | 15 (62 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 18.409 | 19.895 | N/A (raw only, N=5) | 20.231 | 19.504 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 0.736 | 0.782 | N/A (raw only, N=5) | 0.838 | 0.788 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 0.960 | 1.106 | N/A (raw only, N=5) | 1.191 | 1.083 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 1.744 | 2.173 | N/A (raw only, N=5) | 2.237 | 2.104 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 3.353 | 3.547 | N/A (raw only, N=5) | 3.746 | 3.560 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 1.336 | 1.381 | N/A (raw only, N=5) | 1.429 | 1.384 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.106 | 0.120 | N/A (raw only, N=5) | 0.177 | 0.131 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.234 | 0.267 | N/A (raw only, N=5) | 0.382 | 0.284 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.081 | 0.106 | N/A (raw only, N=5) | 0.124 | 0.105 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.106 | 0.120 | N/A (raw only, N=5) | 0.139 | 0.119 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.253 | 0.276 | N/A (raw only, N=5) | 0.286 | 0.275 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 0.897 | 0.937 | N/A (raw only, N=5) | 0.976 | 0.937 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 14.673 | 15.076 | N/A (raw only, N=5) | 16.611 | 15.524 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 5.361 | 5.460 | N/A (raw only, N=5) | 8.892 | 6.182 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 1.767 | 2.035 | N/A (raw only, N=5) | 2.157 | 2.008 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.236 | 0.259 | N/A (raw only, N=5) | 0.269 | 0.258 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.025 | 0.027 | N/A (raw only, N=5) | 0.040 | 0.029 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 4.766 | 4.923 | N/A (raw only, N=5) | 5.875 | 5.135 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 17.472 | 17.956 | N/A (raw only, N=5) | 18.682 | 17.989 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 4.083 | 4.251 | N/A (raw only, N=5) | 4.410 | 4.235 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 11.200 | 11.749 | N/A (raw only, N=5) | 12.128 | 11.685 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 10.597 | 11.144 | N/A (raw only, N=5) | 11.176 | 10.965 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 10.310 | 10.814 | N/A (raw only, N=5) | 11.042 | 10.711 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 10.882 | 11.108 | N/A (raw only, N=5) | 11.292 | 11.084 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 4.808 | 4.945 | N/A (raw only, N=5) | 5.406 | 5.028 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 1.743 | 1.861 | N/A (raw only, N=5) | 2.193 | 1.960 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 3.158 | 3.573 | N/A (raw only, N=5) | 3.739 | 3.512 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 5.190 | 5.833 | N/A (raw only, N=5) | 10.253 | 6.602 | 1 (4 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 1.370 | 1.383 | N/A (raw only, N=5) | 1.484 | 1.416 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 2.086 | 2.222 | N/A (raw only, N=5) | 6.503 | 3.055 | 1 (4 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 1.197 | 1.259 | N/A (raw only, N=5) | 1.283 | 1.245 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 1.252 | 1.333 | N/A (raw only, N=5) | 4.851 | 2.036 | 1 (3 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 1.006 | 1.266 | N/A (raw only, N=5) | 1.410 | 1.221 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 1.039 | 1.041 | N/A (raw only, N=5) | 1.292 | 1.127 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 1.722 | 1.826 | N/A (raw only, N=5) | 2.032 | 1.847 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.831 | 0.848 | N/A (raw only, N=5) | 0.918 | 0.868 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.554 | 0.594 | N/A (raw only, N=5) | 0.618 | 0.587 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.667 | 0.673 | N/A (raw only, N=5) | 0.697 | 0.679 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 2.055 | 2.146 | N/A (raw only, N=5) | 2.173 | 2.131 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.699 | 0.765 | N/A (raw only, N=5) | 0.812 | 0.763 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.662 | 0.700 | N/A (raw only, N=5) | 0.735 | 0.699 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 0.736 | 0.796 | N/A (raw only, N=5) | 0.804 | 0.777 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 0.702 | 0.710 | N/A (raw only, N=5) | 1.114 | 0.857 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.105 | 0.107 | N/A (raw only, N=5) | 0.126 | 0.112 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.114 | 0.118 | N/A (raw only, N=5) | 0.139 | 0.123 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 1.902 | 2.252 | N/A (raw only, N=5) | 2.313 | 2.153 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 4.036 | 4.402 | N/A (raw only, N=5) | 4.746 | 4.338 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 67.120 | 76.229 | N/A (raw only, N=5) | 77.785 | 74.391 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.833 | 1.961 | N/A (raw only, N=5) | 2.060 | 1.949 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.234 | 0.252 | N/A (raw only, N=5) | 0.648 | 0.335 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.784 | 0.817 | N/A (raw only, N=5) | 1.094 | 0.911 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 1.923 | 1.985 | N/A (raw only, N=5) | 2.075 | 1.985 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 2.059 | 2.535 | N/A (raw only, N=5) | 3.478 | 2.566 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.968 | 2.048 | N/A (raw only, N=5) | 2.658 | 2.185 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.056 | 0.060 | N/A (raw only, N=5) | 0.082 | 0.063 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.359 | 1.716 | N/A (raw only, N=5) | 1.970 | 1.682 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.422 | 0.444 | N/A (raw only, N=5) | 0.461 | 0.441 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.644 | 0.710 | N/A (raw only, N=5) | 0.967 | 0.748 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.211 | 0.230 | N/A (raw only, N=5) | 0.289 | 0.243 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 61.730 | 66.637 | N/A (raw only, N=5) | 67.152 | 65.441 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 171.209 | 176.224 | N/A (raw only, N=5) | 182.674 | 175.686 | 0 (0 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[273.420, 256.396, 264.398, 263.216, 269.320]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[18.409, 18.954, 19.895, 20.030, 20.231]` ms
- `inventory_aggregation.count_concrete` (N=5): `[0.736, 0.750, 0.782, 0.838, 0.834]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[1.106, 0.960, 1.140, 1.191, 1.019]` ms
- `inventory_aggregation.inspect_full` (N=5): `[2.237, 1.744, 2.173, 2.141, 2.224]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[3.746, 3.353, 3.714, 3.440, 3.547]` ms
- `item_lookup.exact_id` (N=5): `[1.336, 1.351, 1.381, 1.421, 1.429]` ms
- `item_lookup.display_name` (N=5): `[0.120, 0.106, 0.177, 0.111, 0.140]` ms
- `item_lookup.tag_65` (N=5): `[0.234, 0.267, 0.288, 0.382, 0.247]` ms
- `item_lookup.tag_129` (N=5): `[0.104, 0.111, 0.081, 0.124, 0.106]` ms
- `item_lookup.tag_256` (N=5): `[0.120, 0.124, 0.108, 0.106, 0.139]` ms
- `item_lookup.tag_1000` (N=5): `[0.286, 0.283, 0.276, 0.276, 0.253]` ms
- `item_uses.iron_ingot` (N=5): `[0.897, 0.916, 0.976, 0.960, 0.937]` ms
- `item_uses.t1000_item_000` (N=5): `[16.370, 14.888, 16.611, 14.673, 15.076]` ms
- `item_uses.t256_item_000` (N=5): `[5.802, 5.460, 8.892, 5.397, 5.361]` ms
- `item_uses.tag_1000` (N=5): `[2.008, 2.035, 2.157, 2.073, 1.767]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.236, 0.259, 0.269, 0.257, 0.268]` ms
- `find_recipes.shield` (N=5): `[0.027, 0.025, 0.027, 0.026, 0.040]` ms
- `find_recipes.out_tag_1000` (N=5): `[5.344, 4.923, 5.875, 4.766, 4.769]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[17.472, 17.838, 17.956, 17.997, 18.682]` ms
- `material_shortfall.shield` (N=5): `[4.251, 4.410, 4.083, 4.113, 4.317]` ms
- `material_shortfall.tag_65` (N=5): `[11.749, 11.761, 12.128, 11.587, 11.200]` ms
- `material_shortfall.tag_129` (N=5): `[11.144, 10.739, 11.176, 11.170, 10.597]` ms
- `material_shortfall.tag_256` (N=5): `[10.814, 10.455, 10.936, 11.042, 10.310]` ms
- `material_shortfall.tag_1000` (N=5): `[11.292, 11.108, 10.992, 11.146, 10.882]` ms
- `material_shortfall.overlap_alloy` (N=5): `[4.808, 4.928, 4.945, 5.406, 5.052]` ms
- `material_shortfall.carried_unknown` (N=5): `[1.743, 2.193, 1.831, 1.861, 2.172]` ms
- `evidence_generation.held_item` (N=5): `[3.573, 3.158, 3.739, 3.716, 3.375]` ms
- `evidence_generation.item_uses` (N=5): `[6.109, 5.190, 5.627, 5.833, 10.253]` ms
- `evidence_generation.crafting_recipe` (N=5): `[1.378, 1.465, 1.370, 1.383, 1.484]` ms
- `evidence_generation.material_shortfall` (N=5): `[2.086, 2.378, 2.087, 6.503, 2.222]` ms
- `evidence_generation.item_count` (N=5): `[1.259, 1.264, 1.220, 1.197, 1.283]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[1.252, 4.851, 1.330, 1.333, 1.413]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[1.006, 1.410, 1.266, 1.275, 1.151]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[1.039, 1.224, 1.039, 1.292, 1.041]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[1.798, 1.860, 1.722, 2.032, 1.826]` ms
- `evidence_generation.chest_contents` (N=5): `[0.848, 0.831, 0.895, 0.918, 0.848]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.618, 0.594, 0.570, 0.600, 0.554]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.668, 0.667, 0.690, 0.697, 0.673]` ms
- `evidence_generation.identify_held_mod` (N=5): `[2.055, 2.147, 2.146, 2.173, 2.133]` ms
- `evidence_generation.targeted_block` (N=5): `[0.699, 0.746, 0.793, 0.765, 0.812]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.716, 0.684, 0.735, 0.662, 0.700]` ms
- `evidence_generation.exploration` (N=5): `[0.804, 0.800, 0.736, 0.747, 0.796]` ms
- `evidence_generation.machine_processing` (N=5): `[0.708, 0.710, 1.051, 0.702, 1.114]` ms
- `evidence_generation.process_heating` (N=5): `[0.107, 0.116, 0.107, 0.105, 0.126]` ms
- `evidence_generation.output_probability` (N=5): `[0.118, 0.139, 0.114, 0.125, 0.117]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[2.313, 1.994, 2.252, 2.306, 1.902]` ms
- `planning.prepare_turn_passthrough` (N=5): `[4.036, 4.468, 4.746, 4.036, 4.402]` ms
- `planning.prepare_turn_open_ended` (N=5): `[67.120, 77.785, 73.079, 76.229, 77.741]` ms
- `planning_tool.inspect_target` (N=5): `[1.988, 1.903, 2.060, 1.833, 1.961]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.234, 0.251, 0.648, 0.252, 0.290]` ms
- `planning_tool.identify_mod` (N=5): `[0.784, 1.062, 0.798, 1.094, 0.817]` ms
- `planning_tool.query_inventory` (N=5): `[1.923, 1.952, 1.990, 2.075, 1.985]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[2.535, 2.612, 2.059, 3.478, 2.145]` ms
- `planning_tool.query_recipe` (N=5): `[2.017, 1.968, 2.233, 2.048, 2.658]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.082, 0.060, 0.060, 0.058, 0.056]` ms
- `planning_tool.query_item_uses` (N=5): `[1.970, 1.359, 1.535, 1.716, 1.829]` ms
- `planning_tool.query_observations` (N=5): `[0.426, 0.461, 0.453, 0.422, 0.444]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.967, 0.644, 0.754, 0.666, 0.710]` ms
- `serialization_size.gson_bundle` (N=5): `[0.257, 0.211, 0.230, 0.227, 0.289]` ms
- `serialization_size.openai_http_loopback` (N=5): `[64.854, 61.730, 67.152, 66.637, 66.832]` ms
- `reload_index` (N=5): `[176.834, 176.224, 182.674, 171.209, 171.492]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 15 | 3 | 124.787 | 141.859 | 163.155 | 165.018 | 145.145 | 5 (30 ms) | `PASS` |
| `reload_index` | 15 | 3 | 121.445 | 124.989 | 141.133 | 141.421 | 128.083 | 6 (32 ms) | `PASS` |
| `item_lookup.exact_id` | 100 | 50 | 0.017 | 0.037 | 0.060 | 0.256 | 0.041 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 100 | 50 | 0.003 | 0.004 | 0.024 | 0.084 | 0.007 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 100 | 50 | 0.004 | 0.004 | 0.006 | 0.043 | 0.006 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 100 | 50 | 0.006 | 0.007 | 0.030 | 0.187 | 0.011 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 100 | 50 | 0.009 | 0.009 | 0.010 | 0.014 | 0.010 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 100 | 50 | 0.034 | 0.035 | 0.039 | 0.054 | 0.036 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 100 | 50 | 0.033 | 0.040 | 0.079 | 0.402 | 0.051 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 100 | 50 | 3.828 | 3.870 | 4.100 | 7.553 | 3.942 | 1 (3 ms) | `PASS` |
| `item_uses.t256_item_000` | 100 | 50 | 2.798 | 2.828 | 2.863 | 5.644 | 2.885 | 1 (2 ms) | `PASS` |
| `item_uses.tag_1000` | 30 | 5 | 0.312 | 0.363 | 0.438 | 0.514 | 0.368 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 100 | 50 | 0.008 | 0.008 | 0.011 | 0.025 | 0.009 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 100 | 50 | 0.005 | 0.005 | 0.011 | 0.064 | 0.007 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 100 | 50 | 2.869 | 2.970 | 3.432 | 5.826 | 3.029 | 1 (3 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 100 | 50 | 0.427 | 0.538 | 0.708 | 0.857 | 0.555 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 100 | 50 | 0.485 | 0.548 | 0.730 | 0.841 | 0.571 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 20 | 5 | 6.414 | 6.479 | 6.570 | 6.628 | 6.488 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 20 | 5 | 6.392 | 6.413 | 6.750 | 7.107 | 6.475 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 20 | 5 | 6.395 | 6.430 | 6.607 | 9.144 | 6.564 | 1 (3 ms) | `PASS` |
| `material_shortfall.tag_1000` | 20 | 5 | 6.706 | 6.746 | 7.354 | 9.446 | 6.928 | 1 (2 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 100 | 50 | 0.449 | 0.503 | 0.576 | 0.630 | 0.509 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 100 | 50 | 0.552 | 0.594 | 0.679 | 0.739 | 0.606 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 30 | 5 | 0.262 | 0.301 | 0.399 | 0.468 | 0.313 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 100 | 50 | 0.031 | 0.034 | 0.048 | 0.079 | 0.035 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 100 | 50 | 0.330 | 0.349 | 0.368 | 0.383 | 0.349 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 100 | 50 | 0.201 | 0.230 | 0.313 | 0.452 | 0.248 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 100 | 50 | 0.255 | 0.269 | 0.541 | 0.604 | 0.307 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 100 | 50 | 0.234 | 0.266 | 0.369 | 0.607 | 0.277 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 100 | 50 | 0.679 | 0.714 | 0.878 | 1.081 | 0.737 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 100 | 50 | 0.251 | 0.288 | 0.331 | 0.459 | 0.289 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 100 | 50 | 0.468 | 0.499 | 0.517 | 0.559 | 0.497 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 100 | 50 | 0.193 | 0.242 | 0.287 | 4.194 | 0.281 | 1 (3 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 20 | 5 | 0.230 | 0.260 | 0.329 | 0.336 | 0.266 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 20 | 5 | 0.242 | 0.253 | 0.283 | 0.287 | 0.257 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 20 | 5 | 0.288 | 0.308 | 0.329 | 0.331 | 0.308 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 20 | 5 | 0.874 | 0.887 | 0.908 | 0.917 | 0.890 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 100 | 50 | 0.059 | 0.062 | 0.082 | 0.138 | 0.066 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 100 | 50 | 0.050 | 0.053 | 0.076 | 0.138 | 0.057 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 100 | 50 | 0.064 | 0.075 | 0.113 | 0.326 | 0.082 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 100 | 50 | 0.256 | 0.279 | 0.346 | 0.540 | 0.288 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 100 | 50 | 0.182 | 0.192 | 0.217 | 0.242 | 0.196 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 100 | 50 | 0.207 | 0.248 | 0.296 | 0.405 | 0.252 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 100 | 50 | 0.161 | 0.178 | 0.213 | 0.305 | 0.182 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 100 | 50 | 0.132 | 0.166 | 0.202 | 0.274 | 0.163 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 100 | 50 | 0.024 | 0.026 | 0.034 | 0.085 | 0.028 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 100 | 50 | 0.026 | 0.027 | 0.043 | 0.084 | 0.030 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 100 | 50 | 0.350 | 0.388 | 0.465 | 0.478 | 0.398 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 100 | 50 | 0.024 | 0.026 | 0.060 | 0.305 | 0.035 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 30 | 5 | 20.753 | 21.300 | 24.392 | 25.518 | 21.754 | 3 (10 ms) | `PASS` |
| `planning_tool.inspect_target` | 100 | 50 | 0.027 | 0.037 | 0.070 | 0.146 | 0.041 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 100 | 50 | 0.016 | 0.018 | 0.039 | 0.074 | 0.022 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 100 | 50 | 0.023 | 0.024 | 0.036 | 0.049 | 0.026 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 100 | 50 | 0.185 | 0.199 | 0.229 | 0.251 | 0.203 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 30 | 5 | 1.081 | 1.099 | 1.137 | 1.159 | 1.103 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 100 | 50 | 0.019 | 0.021 | 0.036 | 0.082 | 0.024 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 100 | 50 | 0.002 | 0.002 | 0.004 | 0.069 | 0.003 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 100 | 50 | 0.047 | 0.049 | 0.066 | 0.126 | 0.053 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 100 | 50 | 0.030 | 0.034 | 0.052 | 0.309 | 0.039 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 30 | 5 | 0.088 | 0.111 | 0.175 | 0.195 | 0.116 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 30 | 5 | 0.040 | 0.048 | 0.065 | 0.077 | 0.050 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | 5 | 5.860 | 6.940 | 7.767 | 7.939 | 6.900 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=3000, recipes=5000, tags=720)
- **Cold Fresh JVMs (N=5)**: median=`4.861 MiB` (`5097256` B), range=`[4.861, 4.861] MiB`, raw=`[4.861, 4.861, 4.861, 4.861, 4.861]` MiB
- **Warm JVM Trials (N=3)**: median=`4.861 MiB` (`5097200` B), range=`[4.861, 4.861] MiB`, raw=`[4.861, 4.861, 4.861]` MiB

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

