# Aria H-Benchmark Summary — Tier `small`

- **Commit SHA**: `fdd9d6c+P2a`
- **JAR SHA-256**: `3c0f4211bc7da7f9272ff42632f0ccb99294638dcfe5343e3584a01f24590172`
- **Fixture SHA-256**: `739894f6edcc1e9ade8eb6617470b58246aee6b5664a0d9665a74e8c71d5a31f` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[1998065, 1998128, 1998190, 1998263, 1998326]` (distinct=`True`), warm JVM PID=`1998388`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13689` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10409` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 109.801 | 111.926 | N/A (raw only, N=5) | 130.890 | 116.027 | 5 (26 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 17.392 | 17.663 | N/A (raw only, N=5) | 18.309 | 17.858 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 0.803 | 0.862 | N/A (raw only, N=5) | 0.885 | 0.845 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 0.763 | 0.814 | N/A (raw only, N=5) | 0.965 | 0.840 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 2.216 | 2.303 | N/A (raw only, N=5) | 2.389 | 2.302 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 3.251 | 3.457 | N/A (raw only, N=5) | 3.896 | 3.502 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 0.730 | 0.802 | N/A (raw only, N=5) | 0.875 | 0.799 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.166 | 0.173 | N/A (raw only, N=5) | 0.193 | 0.177 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.267 | 0.270 | N/A (raw only, N=5) | 0.289 | 0.275 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.120 | 0.145 | N/A (raw only, N=5) | 0.168 | 0.143 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.111 | 0.129 | N/A (raw only, N=5) | 0.140 | 0.126 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.256 | 0.311 | N/A (raw only, N=5) | 0.361 | 0.304 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 0.850 | 0.975 | N/A (raw only, N=5) | 1.093 | 0.963 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 0.055 | 0.064 | N/A (raw only, N=5) | 0.109 | 0.071 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 0.110 | 0.115 | N/A (raw only, N=5) | 0.148 | 0.123 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 0.267 | 0.276 | N/A (raw only, N=5) | 0.307 | 0.283 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.209 | 0.230 | N/A (raw only, N=5) | 0.266 | 0.231 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.034 | 0.035 | N/A (raw only, N=5) | 0.038 | 0.036 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 1.535 | 1.619 | N/A (raw only, N=5) | 1.744 | 1.637 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 17.547 | 17.799 | N/A (raw only, N=5) | 19.013 | 18.081 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 3.291 | 3.431 | N/A (raw only, N=5) | 3.585 | 3.433 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 3.004 | 3.227 | N/A (raw only, N=5) | 3.499 | 3.236 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 2.326 | 2.364 | N/A (raw only, N=5) | 2.469 | 2.378 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 1.806 | 1.832 | N/A (raw only, N=5) | 1.862 | 1.836 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 2.516 | 3.774 | N/A (raw only, N=5) | 3.924 | 3.541 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 3.749 | 3.792 | N/A (raw only, N=5) | 3.997 | 3.821 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 1.864 | 1.898 | N/A (raw only, N=5) | 1.920 | 1.895 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 2.778 | 2.926 | N/A (raw only, N=5) | 3.189 | 2.938 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 1.991 | 2.594 | N/A (raw only, N=5) | 2.709 | 2.496 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 1.322 | 1.388 | N/A (raw only, N=5) | 1.487 | 1.399 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 1.878 | 1.936 | N/A (raw only, N=5) | 2.011 | 1.945 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 0.971 | 1.022 | N/A (raw only, N=5) | 1.060 | 1.021 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 1.046 | 1.056 | N/A (raw only, N=5) | 1.086 | 1.062 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 0.972 | 1.006 | N/A (raw only, N=5) | 1.048 | 1.006 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 1.072 | 1.117 | N/A (raw only, N=5) | 1.136 | 1.106 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 1.897 | 1.967 | N/A (raw only, N=5) | 2.017 | 1.970 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.617 | 0.674 | N/A (raw only, N=5) | 0.690 | 0.661 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.349 | 0.358 | N/A (raw only, N=5) | 0.383 | 0.364 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.457 | 0.479 | N/A (raw only, N=5) | 0.506 | 0.480 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 1.659 | 1.687 | N/A (raw only, N=5) | 1.732 | 1.687 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.897 | 0.923 | N/A (raw only, N=5) | 0.965 | 0.928 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.885 | 0.911 | N/A (raw only, N=5) | 0.950 | 0.913 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 0.921 | 0.975 | N/A (raw only, N=5) | 1.026 | 0.975 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 1.080 | 1.113 | N/A (raw only, N=5) | 1.195 | 1.131 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.108 | 0.110 | N/A (raw only, N=5) | 0.116 | 0.111 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.109 | 0.116 | N/A (raw only, N=5) | 0.123 | 0.116 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 1.893 | 2.281 | N/A (raw only, N=5) | 2.464 | 2.188 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.801 | 3.857 | N/A (raw only, N=5) | 4.226 | 3.939 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 40.902 | 42.081 | N/A (raw only, N=5) | 42.922 | 41.981 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.771 | 1.782 | N/A (raw only, N=5) | 1.969 | 1.817 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.220 | 0.232 | N/A (raw only, N=5) | 0.273 | 0.242 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.898 | 1.011 | N/A (raw only, N=5) | 1.056 | 0.999 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 2.091 | 2.303 | N/A (raw only, N=5) | 2.383 | 2.260 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 2.157 | 2.238 | N/A (raw only, N=5) | 2.556 | 2.293 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.881 | 1.910 | N/A (raw only, N=5) | 1.974 | 1.924 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.043 | 0.048 | N/A (raw only, N=5) | 0.052 | 0.048 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.176 | 1.333 | N/A (raw only, N=5) | 1.367 | 1.282 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.388 | 0.422 | N/A (raw only, N=5) | 0.433 | 0.415 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.531 | 0.625 | N/A (raw only, N=5) | 0.715 | 0.628 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.203 | 0.393 | N/A (raw only, N=5) | 0.418 | 0.334 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 61.995 | 63.258 | N/A (raw only, N=5) | 69.752 | 64.641 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 60.545 | 70.844 | N/A (raw only, N=5) | 86.121 | 70.802 | 5 (21 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[130.890, 117.079, 109.801, 110.438, 111.926]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[18.309, 17.663, 17.392, 18.297, 17.629]` ms
- `inventory_aggregation.count_concrete` (N=5): `[0.867, 0.885, 0.805, 0.862, 0.803]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[0.965, 0.796, 0.862, 0.814, 0.763]` ms
- `inventory_aggregation.inspect_full` (N=5): `[2.389, 2.303, 2.328, 2.216, 2.275]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[3.896, 3.625, 3.281, 3.251, 3.457]` ms
- `item_lookup.exact_id` (N=5): `[0.875, 0.842, 0.744, 0.802, 0.730]` ms
- `item_lookup.display_name` (N=5): `[0.193, 0.186, 0.166, 0.167, 0.173]` ms
- `item_lookup.tag_65` (N=5): `[0.280, 0.270, 0.267, 0.289, 0.269]` ms
- `item_lookup.tag_129` (N=5): `[0.120, 0.155, 0.145, 0.128, 0.168]` ms
- `item_lookup.tag_256` (N=5): `[0.140, 0.140, 0.112, 0.129, 0.111]` ms
- `item_lookup.tag_1000` (N=5): `[0.361, 0.319, 0.256, 0.276, 0.311]` ms
- `item_uses.iron_ingot` (N=5): `[1.093, 0.923, 0.850, 0.977, 0.975]` ms
- `item_uses.t1000_item_000` (N=5): `[0.109, 0.064, 0.055, 0.066, 0.063]` ms
- `item_uses.t256_item_000` (N=5): `[0.115, 0.132, 0.148, 0.111, 0.110]` ms
- `item_uses.tag_1000` (N=5): `[0.307, 0.286, 0.276, 0.267, 0.276]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.241, 0.209, 0.209, 0.266, 0.230]` ms
- `find_recipes.shield` (N=5): `[0.036, 0.035, 0.038, 0.034, 0.034]` ms
- `find_recipes.out_tag_1000` (N=5): `[1.744, 1.619, 1.570, 1.715, 1.535]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[19.013, 17.547, 17.799, 18.260, 17.784]` ms
- `material_shortfall.shield` (N=5): `[3.585, 3.431, 3.416, 3.443, 3.291]` ms
- `material_shortfall.tag_65` (N=5): `[3.499, 3.227, 3.004, 3.229, 3.223]` ms
- `material_shortfall.tag_129` (N=5): `[2.469, 2.390, 2.364, 2.339, 2.326]` ms
- `material_shortfall.tag_256` (N=5): `[1.858, 1.822, 1.832, 1.862, 1.806]` ms
- `material_shortfall.tag_1000` (N=5): `[3.924, 3.790, 3.700, 2.516, 3.774]` ms
- `material_shortfall.overlap_alloy` (N=5): `[3.997, 3.774, 3.749, 3.794, 3.792]` ms
- `material_shortfall.carried_unknown` (N=5): `[1.916, 1.898, 1.920, 1.864, 1.877]` ms
- `evidence_generation.held_item` (N=5): `[3.189, 2.978, 2.817, 2.926, 2.778]` ms
- `evidence_generation.item_uses` (N=5): `[2.685, 2.709, 1.991, 2.594, 2.503]` ms
- `evidence_generation.crafting_recipe` (N=5): `[1.487, 1.388, 1.322, 1.373, 1.423]` ms
- `evidence_generation.material_shortfall` (N=5): `[1.971, 2.011, 1.930, 1.936, 1.878]` ms
- `evidence_generation.item_count` (N=5): `[1.022, 1.041, 1.060, 1.013, 0.971]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[1.071, 1.086, 1.049, 1.056, 1.046]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[1.048, 1.031, 0.972, 0.973, 1.006]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[1.072, 1.117, 1.122, 1.136, 1.080]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[2.017, 2.012, 1.957, 1.897, 1.967]` ms
- `evidence_generation.chest_contents` (N=5): `[0.682, 0.690, 0.644, 0.674, 0.617]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.354, 0.378, 0.349, 0.358, 0.383]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.506, 0.486, 0.479, 0.457, 0.472]` ms
- `evidence_generation.identify_held_mod` (N=5): `[1.687, 1.732, 1.659, 1.695, 1.663]` ms
- `evidence_generation.targeted_block` (N=5): `[0.965, 0.914, 0.941, 0.897, 0.923]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.930, 0.888, 0.911, 0.885, 0.950]` ms
- `evidence_generation.exploration` (N=5): `[1.001, 0.951, 0.921, 1.026, 0.975]` ms
- `evidence_generation.machine_processing` (N=5): `[1.195, 1.113, 1.159, 1.106, 1.080]` ms
- `evidence_generation.process_heating` (N=5): `[0.112, 0.110, 0.116, 0.109, 0.108]` ms
- `evidence_generation.output_probability` (N=5): `[0.116, 0.119, 0.109, 0.113, 0.123]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[2.464, 1.932, 2.281, 2.371, 1.893]` ms
- `planning.prepare_turn_passthrough` (N=5): `[4.226, 3.804, 3.857, 4.007, 3.801]` ms
- `planning.prepare_turn_open_ended` (N=5): `[42.922, 41.828, 40.902, 42.170, 42.081]` ms
- `planning_tool.inspect_target` (N=5): `[1.969, 1.785, 1.777, 1.771, 1.782]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.262, 0.220, 0.223, 0.273, 0.232]` ms
- `planning_tool.identify_mod` (N=5): `[1.011, 0.995, 0.898, 1.056, 1.037]` ms
- `planning_tool.query_inventory` (N=5): `[2.303, 2.091, 2.212, 2.383, 2.311]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[2.556, 2.157, 2.238, 2.276, 2.237]` ms
- `planning_tool.query_recipe` (N=5): `[1.970, 1.974, 1.885, 1.910, 1.881]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.049, 0.043, 0.046, 0.052, 0.048]` ms
- `planning_tool.query_item_uses` (N=5): `[1.333, 1.176, 1.180, 1.367, 1.355]` ms
- `planning_tool.query_observations` (N=5): `[0.407, 0.433, 0.388, 0.424, 0.422]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.607, 0.715, 0.664, 0.531, 0.625]` ms
- `serialization_size.gson_bundle` (N=5): `[0.237, 0.418, 0.416, 0.393, 0.203]` ms
- `serialization_size.openai_http_loopback` (N=5): `[69.752, 65.030, 63.258, 61.995, 63.170]` ms
- `reload_index` (N=5): `[86.121, 70.844, 62.512, 60.545, 73.990]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 15 | 3 | 23.912 | 24.857 | 33.897 | 40.209 | 26.583 | 1 (2 ms) | `PASS` |
| `reload_index` | 15 | 3 | 22.002 | 22.634 | 30.021 | 31.177 | 24.004 | 1 (2 ms) | `PASS` |
| `item_lookup.exact_id` | 100 | 50 | 0.008 | 0.010 | 0.025 | 0.037 | 0.012 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 100 | 50 | 0.004 | 0.005 | 0.023 | 0.280 | 0.010 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 100 | 50 | 0.005 | 0.005 | 0.019 | 0.073 | 0.007 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 100 | 50 | 0.006 | 0.007 | 0.021 | 0.046 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 100 | 50 | 0.009 | 0.009 | 0.011 | 0.029 | 0.010 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 100 | 50 | 0.033 | 0.033 | 0.038 | 0.045 | 0.034 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 100 | 50 | 0.016 | 0.018 | 0.034 | 0.118 | 0.022 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 100 | 50 | 0.004 | 0.004 | 0.012 | 0.058 | 0.006 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 100 | 50 | 0.007 | 0.007 | 0.009 | 0.022 | 0.007 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 30 | 5 | 0.044 | 0.049 | 0.068 | 0.077 | 0.051 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 100 | 50 | 0.006 | 0.007 | 0.021 | 0.067 | 0.009 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 100 | 50 | 0.005 | 0.005 | 0.009 | 0.063 | 0.006 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 100 | 50 | 0.061 | 0.063 | 0.134 | 0.167 | 0.071 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 100 | 50 | 0.424 | 0.497 | 0.627 | 0.822 | 0.517 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 100 | 50 | 0.506 | 0.827 | 0.979 | 1.053 | 0.784 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 20 | 5 | 0.643 | 0.666 | 0.728 | 0.735 | 0.672 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 20 | 5 | 0.646 | 0.676 | 0.740 | 0.745 | 0.679 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 20 | 5 | 0.681 | 0.705 | 0.732 | 0.733 | 0.707 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 20 | 5 | 1.208 | 1.254 | 1.578 | 1.643 | 1.293 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 100 | 50 | 0.505 | 0.549 | 0.636 | 0.715 | 0.561 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 100 | 50 | 0.602 | 0.633 | 0.726 | 0.827 | 0.644 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 30 | 5 | 0.129 | 0.161 | 0.309 | 0.439 | 0.178 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 100 | 50 | 0.032 | 0.034 | 0.045 | 0.072 | 0.036 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 100 | 50 | 0.318 | 0.336 | 0.357 | 0.391 | 0.336 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 100 | 50 | 0.226 | 0.260 | 0.340 | 0.489 | 0.271 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 100 | 50 | 0.262 | 0.282 | 0.554 | 0.609 | 0.331 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 100 | 50 | 0.203 | 0.489 | 0.566 | 0.731 | 0.472 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 100 | 50 | 0.213 | 0.231 | 0.346 | 0.888 | 0.255 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 100 | 50 | 0.221 | 0.234 | 0.260 | 0.288 | 0.236 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 100 | 50 | 0.386 | 0.417 | 0.462 | 3.482 | 0.450 | 1 (3 ms) | `PASS` |
| `evidence_generation.item_count` | 100 | 50 | 0.182 | 0.197 | 0.219 | 0.252 | 0.201 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 20 | 5 | 0.257 | 0.276 | 0.298 | 0.304 | 0.279 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 20 | 5 | 0.286 | 0.309 | 0.330 | 0.348 | 0.309 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 20 | 5 | 0.359 | 0.379 | 0.404 | 0.406 | 0.379 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 20 | 5 | 1.090 | 1.106 | 1.130 | 1.145 | 1.109 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 100 | 50 | 0.055 | 0.058 | 0.080 | 0.135 | 0.062 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 100 | 50 | 0.047 | 0.049 | 0.074 | 0.143 | 0.054 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 100 | 50 | 0.063 | 0.069 | 0.110 | 0.210 | 0.077 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 100 | 50 | 0.228 | 0.254 | 0.320 | 0.485 | 0.262 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 100 | 50 | 0.176 | 0.187 | 0.241 | 0.267 | 0.193 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 100 | 50 | 0.201 | 0.244 | 0.306 | 0.461 | 0.251 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 100 | 50 | 0.163 | 0.175 | 0.213 | 0.471 | 0.183 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 100 | 50 | 0.129 | 0.193 | 0.240 | 0.283 | 0.181 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 100 | 50 | 0.024 | 0.026 | 0.040 | 0.088 | 0.028 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 100 | 50 | 0.025 | 0.027 | 0.045 | 0.063 | 0.030 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 100 | 50 | 0.367 | 0.404 | 0.483 | 0.497 | 0.416 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 100 | 50 | 0.023 | 0.026 | 0.060 | 0.520 | 0.038 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 30 | 5 | 3.879 | 4.253 | 5.202 | 5.641 | 4.399 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 100 | 50 | 0.028 | 0.033 | 0.069 | 0.204 | 0.041 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 100 | 50 | 0.016 | 0.019 | 0.042 | 0.153 | 0.024 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 100 | 50 | 0.022 | 0.024 | 0.032 | 0.086 | 0.025 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 100 | 50 | 0.183 | 0.197 | 0.229 | 0.298 | 0.202 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 30 | 5 | 0.869 | 0.912 | 0.967 | 1.012 | 0.920 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 100 | 50 | 0.017 | 0.018 | 0.032 | 0.146 | 0.022 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 100 | 50 | 0.002 | 0.002 | 0.003 | 0.027 | 0.002 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 100 | 50 | 0.044 | 0.047 | 0.075 | 0.125 | 0.052 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 100 | 50 | 0.034 | 0.041 | 0.076 | 13.013 | 0.184 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 30 | 5 | 0.092 | 0.127 | 0.213 | 0.243 | 0.133 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 30 | 5 | 0.042 | 0.048 | 0.068 | 0.077 | 0.051 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | 5 | 5.915 | 6.945 | 7.097 | 7.741 | 6.850 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=3000, recipes=5000, tags=720)
- **Cold Fresh JVMs (N=5)**: median=`2.000 MiB` (`2097248` B), range=`[2.000, 2.001] MiB`, raw=`[2.0, 2.001, 2.001, 2.0, 2.0]` MiB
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

