# Aria H-Benchmark Summary — Tier `pilot`

- **Commit SHA**: `50ca4915a064ae6b47c52970953cfa0ef8d6304c`
- **JAR SHA-256**: `fd81aced0d8d4707380c1ac6f0a093f47a059f846fc6a7b13dadef4b8d044aa9`
- **Fixture SHA-256**: `1f6f67771d4107c883d3b0e8a4bdf1b0922f0d20e5f7298672d6838e3b4b2170` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[1619626, 1619763, 1619875, 1620055, 1620204]` (distinct=`True`), warm JVM PID=`1620314`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13671` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10387` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 106.921 | 110.670 | N/A (raw only, N=5) | 112.542 | 110.043 | 5 (16 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 16.030 | 16.223 | N/A (raw only, N=5) | 16.958 | 16.369 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 0.457 | 0.480 | N/A (raw only, N=5) | 0.502 | 0.481 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 0.787 | 0.964 | N/A (raw only, N=5) | 0.976 | 0.924 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 0.623 | 0.669 | N/A (raw only, N=5) | 0.711 | 0.666 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 2.141 | 2.175 | N/A (raw only, N=5) | 2.279 | 2.193 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 1.300 | 1.390 | N/A (raw only, N=5) | 1.549 | 1.426 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.096 | 0.104 | N/A (raw only, N=5) | 0.108 | 0.103 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.232 | 0.254 | N/A (raw only, N=5) | 0.274 | 0.254 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.078 | 0.095 | N/A (raw only, N=5) | 0.163 | 0.104 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.115 | 0.123 | N/A (raw only, N=5) | 0.134 | 0.125 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.295 | 0.331 | N/A (raw only, N=5) | 0.342 | 0.325 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 0.712 | 0.752 | N/A (raw only, N=5) | 0.865 | 0.763 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 18.724 | 18.809 | N/A (raw only, N=5) | 21.130 | 19.254 | 5 (17 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 5.666 | 6.304 | N/A (raw only, N=5) | 8.714 | 6.594 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 0.986 | 1.228 | N/A (raw only, N=5) | 1.283 | 1.154 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.200 | 0.230 | N/A (raw only, N=5) | 0.270 | 0.230 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.025 | 0.030 | N/A (raw only, N=5) | 0.033 | 0.029 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 5.292 | 5.846 | N/A (raw only, N=5) | 8.023 | 6.141 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 15.752 | 16.319 | N/A (raw only, N=5) | 16.752 | 16.307 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 2.157 | 2.191 | N/A (raw only, N=5) | 2.396 | 2.259 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 10.282 | 10.784 | N/A (raw only, N=5) | 12.786 | 11.128 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 9.248 | 9.552 | N/A (raw only, N=5) | 10.613 | 9.652 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 9.262 | 9.382 | N/A (raw only, N=5) | 10.186 | 9.502 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 9.772 | 9.828 | N/A (raw only, N=5) | 10.455 | 9.949 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 3.744 | 3.858 | N/A (raw only, N=5) | 3.871 | 3.820 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 1.004 | 1.014 | N/A (raw only, N=5) | 1.022 | 1.014 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 3.051 | 3.220 | N/A (raw only, N=5) | 3.486 | 3.241 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 2.212 | 2.320 | N/A (raw only, N=5) | 2.680 | 2.372 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 0.745 | 0.751 | N/A (raw only, N=5) | 0.830 | 0.769 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 1.039 | 1.156 | N/A (raw only, N=5) | 1.189 | 1.123 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 0.514 | 0.560 | N/A (raw only, N=5) | 0.676 | 0.590 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 0.624 | 0.636 | N/A (raw only, N=5) | 0.649 | 0.636 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 0.533 | 0.548 | N/A (raw only, N=5) | 0.892 | 0.613 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 0.573 | 0.592 | N/A (raw only, N=5) | 0.750 | 0.621 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 1.294 | 1.310 | N/A (raw only, N=5) | 1.661 | 1.395 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.628 | 0.804 | N/A (raw only, N=5) | 0.971 | 0.776 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.403 | 0.573 | N/A (raw only, N=5) | 0.626 | 0.524 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.542 | 0.672 | N/A (raw only, N=5) | 0.710 | 0.633 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 1.838 | 2.186 | N/A (raw only, N=5) | 2.345 | 2.110 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.635 | 0.678 | N/A (raw only, N=5) | 0.694 | 0.674 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.632 | 0.647 | N/A (raw only, N=5) | 0.732 | 0.664 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 0.721 | 0.749 | N/A (raw only, N=5) | 0.801 | 0.750 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 0.547 | 0.563 | N/A (raw only, N=5) | 0.624 | 0.578 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.104 | 0.105 | N/A (raw only, N=5) | 0.121 | 0.108 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.113 | 0.115 | N/A (raw only, N=5) | 0.133 | 0.118 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 0.982 | 1.019 | N/A (raw only, N=5) | 1.088 | 1.025 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.946 | 4.103 | N/A (raw only, N=5) | 4.128 | 4.069 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 72.262 | 74.241 | N/A (raw only, N=5) | 75.511 | 74.002 | 4 (16 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.734 | 1.765 | N/A (raw only, N=5) | 1.884 | 1.791 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.223 | 0.236 | N/A (raw only, N=5) | 0.309 | 0.261 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.858 | 0.888 | N/A (raw only, N=5) | 0.931 | 0.892 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 1.508 | 1.611 | N/A (raw only, N=5) | 2.159 | 1.720 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 1.442 | 1.515 | N/A (raw only, N=5) | 1.685 | 1.526 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.862 | 2.009 | N/A (raw only, N=5) | 2.133 | 1.996 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.052 | 0.052 | N/A (raw only, N=5) | 0.056 | 0.053 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.251 | 1.332 | N/A (raw only, N=5) | 1.467 | 1.347 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.410 | 0.441 | N/A (raw only, N=5) | 0.492 | 0.442 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.631 | 0.675 | N/A (raw only, N=5) | 0.710 | 0.669 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.211 | 0.291 | N/A (raw only, N=5) | 0.334 | 0.283 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 58.360 | 61.075 | N/A (raw only, N=5) | 67.389 | 61.840 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 53.113 | 53.610 | N/A (raw only, N=5) | 62.268 | 55.592 | 0 (0 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[112.542, 106.921, 110.670, 107.864, 112.220]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[16.223, 16.958, 16.221, 16.030, 16.414]` ms
- `inventory_aggregation.count_concrete` (N=5): `[0.502, 0.457, 0.480, 0.470, 0.494]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[0.976, 0.922, 0.964, 0.787, 0.971]` ms
- `inventory_aggregation.inspect_full` (N=5): `[0.669, 0.711, 0.656, 0.623, 0.671]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[2.141, 2.158, 2.279, 2.175, 2.211]` ms
- `item_lookup.exact_id` (N=5): `[1.388, 1.549, 1.503, 1.300, 1.390]` ms
- `item_lookup.display_name` (N=5): `[0.104, 0.096, 0.106, 0.108, 0.103]` ms
- `item_lookup.tag_65` (N=5): `[0.260, 0.254, 0.232, 0.250, 0.274]` ms
- `item_lookup.tag_129` (N=5): `[0.090, 0.078, 0.163, 0.095, 0.097]` ms
- `item_lookup.tag_256` (N=5): `[0.134, 0.119, 0.115, 0.123, 0.134]` ms
- `item_lookup.tag_1000` (N=5): `[0.333, 0.295, 0.326, 0.331, 0.342]` ms
- `item_uses.iron_ingot` (N=5): `[0.712, 0.865, 0.728, 0.752, 0.756]` ms
- `item_uses.t1000_item_000` (N=5): `[18.875, 21.130, 18.724, 18.809, 18.735]` ms
- `item_uses.t256_item_000` (N=5): `[5.666, 8.714, 5.943, 6.342, 6.304]` ms
- `item_uses.tag_1000` (N=5): `[1.246, 1.026, 1.228, 1.283, 0.986]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.270, 0.230, 0.212, 0.200, 0.236]` ms
- `find_recipes.shield` (N=5): `[0.030, 0.030, 0.025, 0.033, 0.025]` ms
- `find_recipes.out_tag_1000` (N=5): `[5.292, 8.023, 5.459, 6.084, 5.846]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[16.700, 16.752, 15.752, 16.015, 16.319]` ms
- `material_shortfall.shield` (N=5): `[2.396, 2.367, 2.157, 2.185, 2.191]` ms
- `material_shortfall.tag_65` (N=5): `[10.784, 12.786, 10.351, 11.439, 10.282]` ms
- `material_shortfall.tag_129` (N=5): `[9.265, 10.613, 9.584, 9.552, 9.248]` ms
- `material_shortfall.tag_256` (N=5): `[9.382, 10.186, 9.388, 9.262, 9.290]` ms
- `material_shortfall.tag_1000` (N=5): `[9.828, 10.455, 9.884, 9.805, 9.772]` ms
- `material_shortfall.overlap_alloy` (N=5): `[3.870, 3.758, 3.744, 3.871, 3.858]` ms
- `material_shortfall.carried_unknown` (N=5): `[1.014, 1.022, 1.020, 1.011, 1.004]` ms
- `evidence_generation.held_item` (N=5): `[3.220, 3.486, 3.051, 3.199, 3.252]` ms
- `evidence_generation.item_uses` (N=5): `[2.365, 2.680, 2.212, 2.286, 2.320]` ms
- `evidence_generation.crafting_recipe` (N=5): `[0.745, 0.746, 0.751, 0.775, 0.830]` ms
- `evidence_generation.material_shortfall` (N=5): `[1.164, 1.039, 1.189, 1.156, 1.067]` ms
- `evidence_generation.item_count` (N=5): `[0.553, 0.514, 0.560, 0.676, 0.645]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[0.644, 0.629, 0.649, 0.636, 0.624]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[0.533, 0.534, 0.556, 0.548, 0.892]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[0.589, 0.601, 0.592, 0.573, 0.750]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[1.310, 1.407, 1.305, 1.294, 1.661]` ms
- `evidence_generation.chest_contents` (N=5): `[0.804, 0.827, 0.628, 0.652, 0.971]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.626, 0.573, 0.433, 0.403, 0.585]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.672, 0.710, 0.547, 0.542, 0.697]` ms
- `evidence_generation.identify_held_mod` (N=5): `[2.186, 2.345, 1.838, 1.912, 2.272]` ms
- `evidence_generation.targeted_block` (N=5): `[0.675, 0.635, 0.678, 0.686, 0.694]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.632, 0.732, 0.640, 0.669, 0.647]` ms
- `evidence_generation.exploration` (N=5): `[0.721, 0.729, 0.749, 0.801, 0.753]` ms
- `evidence_generation.machine_processing` (N=5): `[0.592, 0.562, 0.624, 0.547, 0.563]` ms
- `evidence_generation.process_heating` (N=5): `[0.121, 0.105, 0.107, 0.104, 0.104]` ms
- `evidence_generation.output_probability` (N=5): `[0.113, 0.115, 0.116, 0.133, 0.115]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[1.027, 1.088, 1.011, 0.982, 1.019]` ms
- `planning.prepare_turn_passthrough` (N=5): `[3.946, 4.112, 4.054, 4.128, 4.103]` ms
- `planning.prepare_turn_open_ended` (N=5): `[74.241, 72.262, 73.174, 74.823, 75.511]` ms
- `planning_tool.inspect_target` (N=5): `[1.750, 1.765, 1.822, 1.734, 1.884]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.306, 0.223, 0.236, 0.231, 0.309]` ms
- `planning_tool.identify_mod` (N=5): `[0.918, 0.858, 0.888, 0.865, 0.931]` ms
- `planning_tool.query_inventory` (N=5): `[1.807, 1.515, 2.159, 1.611, 1.508]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[1.515, 1.529, 1.460, 1.442, 1.685]` ms
- `planning_tool.query_recipe` (N=5): `[1.959, 2.133, 2.016, 2.009, 1.862]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.052, 0.056, 0.052, 0.055, 0.052]` ms
- `planning_tool.query_item_uses` (N=5): `[1.251, 1.467, 1.308, 1.377, 1.332]` ms
- `planning_tool.query_observations` (N=5): `[0.441, 0.411, 0.410, 0.492, 0.456]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.675, 0.631, 0.710, 0.691, 0.635]` ms
- `serialization_size.gson_bundle` (N=5): `[0.211, 0.270, 0.291, 0.307, 0.334]` ms
- `serialization_size.openai_http_loopback` (N=5): `[67.389, 61.075, 58.375, 58.360, 64.005]` ms
- `reload_index` (N=5): `[53.113, 53.610, 62.268, 53.223, 55.746]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 15 | 3 | 32.611 | 35.458 | 44.877 | 45.364 | 37.016 | 2 (6 ms) | `PASS` |
| `reload_index` | 15 | 3 | 30.824 | 31.113 | 35.191 | 36.064 | 31.943 | 3 (9 ms) | `PASS` |
| `item_lookup.exact_id` | 100 | 50 | 0.017 | 0.018 | 0.032 | 0.055 | 0.020 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 100 | 50 | 0.003 | 0.004 | 0.013 | 0.170 | 0.007 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 100 | 50 | 0.005 | 0.005 | 0.008 | 0.030 | 0.006 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 100 | 50 | 0.006 | 0.006 | 0.008 | 0.022 | 0.007 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 100 | 50 | 0.010 | 0.010 | 0.012 | 0.025 | 0.011 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 100 | 50 | 0.045 | 0.046 | 0.057 | 0.060 | 0.047 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 100 | 50 | 0.024 | 0.026 | 0.051 | 0.122 | 0.031 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 100 | 50 | 3.363 | 3.399 | 3.736 | 6.257 | 3.539 | 2 (5 ms) | `PASS` |
| `item_uses.t256_item_000` | 100 | 50 | 2.815 | 2.854 | 2.878 | 5.889 | 2.907 | 2 (5 ms) | `PASS` |
| `item_uses.tag_1000` | 30 | 5 | 0.197 | 0.200 | 0.218 | 0.261 | 0.205 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 100 | 50 | 0.008 | 0.008 | 0.010 | 0.057 | 0.009 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 100 | 50 | 0.005 | 0.005 | 0.009 | 0.056 | 0.006 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 100 | 50 | 2.878 | 2.904 | 2.927 | 4.729 | 2.938 | 2 (3 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 100 | 50 | 0.268 | 0.335 | 0.435 | 0.627 | 0.343 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 100 | 50 | 0.274 | 0.436 | 0.536 | 0.809 | 0.418 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 20 | 5 | 6.168 | 6.376 | 6.841 | 8.565 | 6.511 | 1 (2 ms) | `PASS` |
| `material_shortfall.tag_129` | 20 | 5 | 6.308 | 6.351 | 6.567 | 8.147 | 6.452 | 1 (2 ms) | `PASS` |
| `material_shortfall.tag_256` | 20 | 5 | 6.317 | 6.346 | 6.480 | 8.052 | 6.434 | 1 (1 ms) | `PASS` |
| `material_shortfall.tag_1000` | 20 | 5 | 6.493 | 6.590 | 7.085 | 8.299 | 6.728 | 1 (2 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 100 | 50 | 0.269 | 0.299 | 0.347 | 0.403 | 0.304 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 100 | 50 | 0.278 | 0.294 | 0.321 | 0.347 | 0.298 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 30 | 5 | 0.124 | 0.135 | 0.212 | 0.253 | 0.149 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 100 | 50 | 0.045 | 0.048 | 0.062 | 0.095 | 0.050 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 100 | 50 | 0.297 | 0.321 | 0.343 | 0.374 | 0.321 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 100 | 50 | 0.055 | 0.109 | 0.160 | 0.210 | 0.104 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 100 | 50 | 0.163 | 0.235 | 0.343 | 0.800 | 0.241 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 100 | 50 | 0.227 | 0.254 | 0.324 | 0.592 | 0.265 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 100 | 50 | 0.345 | 0.418 | 0.517 | 0.813 | 0.427 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 100 | 50 | 0.154 | 0.167 | 0.201 | 0.223 | 0.171 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 100 | 50 | 0.207 | 0.216 | 0.271 | 0.295 | 0.224 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 100 | 50 | 0.110 | 0.117 | 0.144 | 0.320 | 0.123 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 20 | 5 | 0.123 | 0.141 | 0.201 | 0.256 | 0.151 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 20 | 5 | 0.138 | 0.142 | 0.166 | 0.169 | 0.145 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 20 | 5 | 0.181 | 0.189 | 0.214 | 0.218 | 0.194 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 20 | 5 | 0.689 | 0.713 | 0.733 | 0.734 | 0.715 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 100 | 50 | 0.059 | 0.062 | 0.087 | 0.119 | 0.066 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 100 | 50 | 0.049 | 0.051 | 0.074 | 0.138 | 0.055 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 100 | 50 | 0.066 | 0.077 | 0.106 | 0.230 | 0.082 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 100 | 50 | 0.245 | 0.269 | 0.315 | 0.400 | 0.276 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 100 | 50 | 0.185 | 0.195 | 0.218 | 0.288 | 0.199 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 100 | 50 | 0.203 | 0.249 | 0.294 | 0.585 | 0.250 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 100 | 50 | 0.161 | 0.172 | 0.207 | 0.257 | 0.177 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 100 | 50 | 0.098 | 0.111 | 0.135 | 0.233 | 0.114 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 100 | 50 | 0.024 | 0.025 | 0.040 | 0.102 | 0.027 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 100 | 50 | 0.025 | 0.027 | 0.046 | 0.074 | 0.029 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 100 | 50 | 0.186 | 0.195 | 0.226 | 2.623 | 0.224 | 1 (2 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 100 | 50 | 0.024 | 0.026 | 0.061 | 0.281 | 0.036 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 30 | 5 | 20.087 | 20.722 | 23.101 | 23.921 | 20.979 | 4 (9 ms) | `PASS` |
| `planning_tool.inspect_target` | 100 | 50 | 0.025 | 0.033 | 0.064 | 0.178 | 0.039 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 100 | 50 | 0.015 | 0.018 | 0.041 | 0.156 | 0.022 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 100 | 50 | 0.022 | 0.023 | 0.038 | 0.055 | 0.025 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 100 | 50 | 0.107 | 0.115 | 0.137 | 0.170 | 0.118 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 30 | 5 | 0.662 | 0.686 | 0.718 | 0.747 | 0.691 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 100 | 50 | 0.019 | 0.020 | 0.035 | 0.087 | 0.023 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 100 | 50 | 0.002 | 0.002 | 0.003 | 0.023 | 0.002 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 100 | 50 | 0.043 | 0.046 | 0.067 | 0.122 | 0.050 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 100 | 50 | 0.028 | 0.033 | 0.055 | 0.260 | 0.039 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 30 | 5 | 0.095 | 0.110 | 0.174 | 0.191 | 0.120 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 30 | 5 | 0.041 | 0.045 | 0.066 | 0.080 | 0.048 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | 5 | 5.559 | 6.014 | 7.360 | 10.375 | 6.559 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=1600, recipes=1500, tags=60)
- **Cold Fresh JVMs (N=5)**: median=`1.614 MiB` (`1692440` B), range=`[1.614, 1.614] MiB`, raw=`[1.614, 1.614, 1.614, 1.614, 1.614]` MiB
- **Warm JVM Trials (N=3)**: median=`1.614 MiB` (`1692384` B), range=`[1.614, 1.614] MiB`, raw=`[1.614, 1.614, 1.614]` MiB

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

