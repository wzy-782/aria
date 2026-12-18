# Aria H-Benchmark Summary — Tier `small`

- **Commit SHA**: `86eaee7+P2c`
- **JAR SHA-256**: `becbf52238280713954f1a8b3c5d52ffb7c284a1ec8b38e6aef83dfd3a6237f1`
- **Fixture SHA-256**: `739894f6edcc1e9ade8eb6617470b58246aee6b5664a0d9665a74e8c71d5a31f` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[2019759, 2019839, 2019904, 2019964, 2020026]` (distinct=`True`), warm JVM PID=`2020091`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13689` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10409` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 109.307 | 111.612 | N/A (raw only, N=5) | 120.514 | 112.985 | 5 (22 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 17.108 | 17.302 | N/A (raw only, N=5) | 18.002 | 17.470 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 0.339 | 0.382 | N/A (raw only, N=5) | 0.408 | 0.376 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 1.442 | 1.461 | N/A (raw only, N=5) | 1.519 | 1.472 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 0.338 | 0.348 | N/A (raw only, N=5) | 0.445 | 0.371 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 0.466 | 0.490 | N/A (raw only, N=5) | 0.511 | 0.489 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 0.793 | 0.928 | N/A (raw only, N=5) | 1.047 | 0.924 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.145 | 0.165 | N/A (raw only, N=5) | 0.202 | 0.171 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.232 | 0.255 | N/A (raw only, N=5) | 0.290 | 0.256 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.112 | 0.143 | N/A (raw only, N=5) | 0.155 | 0.136 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.108 | 0.110 | N/A (raw only, N=5) | 0.145 | 0.117 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.253 | 0.289 | N/A (raw only, N=5) | 0.307 | 0.285 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 0.720 | 0.927 | N/A (raw only, N=5) | 0.974 | 0.895 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 0.058 | 0.072 | N/A (raw only, N=5) | 0.094 | 0.075 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 0.103 | 0.116 | N/A (raw only, N=5) | 0.147 | 0.120 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 0.275 | 0.290 | N/A (raw only, N=5) | 0.319 | 0.296 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.322 | 0.355 | N/A (raw only, N=5) | 0.401 | 0.356 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.035 | 0.036 | N/A (raw only, N=5) | 0.056 | 0.040 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 1.643 | 1.670 | N/A (raw only, N=5) | 1.761 | 1.689 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 15.422 | 16.292 | N/A (raw only, N=5) | 16.813 | 16.181 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 1.318 | 1.339 | N/A (raw only, N=5) | 1.407 | 1.349 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 1.917 | 1.945 | N/A (raw only, N=5) | 2.047 | 1.966 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 1.522 | 1.840 | N/A (raw only, N=5) | 2.053 | 1.820 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 1.015 | 1.223 | N/A (raw only, N=5) | 1.680 | 1.362 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 1.297 | 1.334 | N/A (raw only, N=5) | 2.583 | 1.590 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 1.985 | 2.055 | N/A (raw only, N=5) | 2.123 | 2.060 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 0.377 | 0.404 | N/A (raw only, N=5) | 0.422 | 0.402 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 2.449 | 2.746 | N/A (raw only, N=5) | 2.871 | 2.710 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 2.330 | 2.402 | N/A (raw only, N=5) | 2.452 | 2.402 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 0.381 | 0.398 | N/A (raw only, N=5) | 0.408 | 0.397 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 0.376 | 0.386 | N/A (raw only, N=5) | 0.403 | 0.390 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 0.269 | 0.282 | N/A (raw only, N=5) | 0.312 | 0.286 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 0.309 | 0.317 | N/A (raw only, N=5) | 0.333 | 0.321 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 0.284 | 0.323 | N/A (raw only, N=5) | 0.393 | 0.334 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 0.283 | 0.306 | N/A (raw only, N=5) | 0.368 | 0.317 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 0.679 | 0.716 | N/A (raw only, N=5) | 0.730 | 0.710 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.610 | 0.632 | N/A (raw only, N=5) | 0.666 | 0.636 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.379 | 0.386 | N/A (raw only, N=5) | 0.442 | 0.397 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.467 | 0.502 | N/A (raw only, N=5) | 0.556 | 0.507 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 1.475 | 1.538 | N/A (raw only, N=5) | 1.564 | 1.524 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.870 | 0.946 | N/A (raw only, N=5) | 1.004 | 0.939 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.894 | 0.898 | N/A (raw only, N=5) | 0.917 | 0.904 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 0.804 | 0.832 | N/A (raw only, N=5) | 0.909 | 0.852 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 0.997 | 1.039 | N/A (raw only, N=5) | 1.117 | 1.052 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.104 | 0.111 | N/A (raw only, N=5) | 0.122 | 0.112 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.110 | 0.113 | N/A (raw only, N=5) | 0.132 | 0.117 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 0.413 | 0.439 | N/A (raw only, N=5) | 0.463 | 0.439 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.725 | 3.778 | N/A (raw only, N=5) | 3.857 | 3.789 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 39.112 | 39.648 | N/A (raw only, N=5) | 40.088 | 39.630 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.799 | 1.890 | N/A (raw only, N=5) | 2.296 | 1.998 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.230 | 0.267 | N/A (raw only, N=5) | 0.278 | 0.259 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.964 | 0.979 | N/A (raw only, N=5) | 1.032 | 0.988 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 1.326 | 1.336 | N/A (raw only, N=5) | 1.354 | 1.339 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 1.047 | 1.081 | N/A (raw only, N=5) | 1.136 | 1.086 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.995 | 2.071 | N/A (raw only, N=5) | 2.232 | 2.080 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.047 | 0.051 | N/A (raw only, N=5) | 0.056 | 0.052 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.151 | 1.206 | N/A (raw only, N=5) | 1.389 | 1.227 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.362 | 0.388 | N/A (raw only, N=5) | 0.425 | 0.389 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.554 | 0.562 | N/A (raw only, N=5) | 0.664 | 0.584 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.195 | 0.206 | N/A (raw only, N=5) | 0.244 | 0.217 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 65.011 | 67.086 | N/A (raw only, N=5) | 69.109 | 67.352 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 64.307 | 67.028 | N/A (raw only, N=5) | 70.297 | 67.268 | 5 (19 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[109.307, 111.612, 111.336, 120.514, 112.156]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[17.108, 17.163, 17.302, 17.776, 18.002]` ms
- `inventory_aggregation.count_concrete` (N=5): `[0.408, 0.366, 0.339, 0.382, 0.386]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[1.461, 1.442, 1.442, 1.519, 1.498]` ms
- `inventory_aggregation.inspect_full` (N=5): `[0.338, 0.348, 0.445, 0.379, 0.344]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[0.466, 0.497, 0.483, 0.511, 0.490]` ms
- `item_lookup.exact_id` (N=5): `[0.914, 0.940, 0.928, 1.047, 0.793]` ms
- `item_lookup.display_name` (N=5): `[0.165, 0.145, 0.202, 0.187, 0.157]` ms
- `item_lookup.tag_65` (N=5): `[0.255, 0.248, 0.256, 0.232, 0.290]` ms
- `item_lookup.tag_129` (N=5): `[0.155, 0.115, 0.112, 0.143, 0.155]` ms
- `item_lookup.tag_256` (N=5): `[0.110, 0.109, 0.108, 0.145, 0.112]` ms
- `item_lookup.tag_1000` (N=5): `[0.298, 0.280, 0.253, 0.307, 0.289]` ms
- `item_uses.iron_ingot` (N=5): `[0.927, 0.883, 0.720, 0.969, 0.974]` ms
- `item_uses.t1000_item_000` (N=5): `[0.084, 0.072, 0.058, 0.066, 0.094]` ms
- `item_uses.t256_item_000` (N=5): `[0.147, 0.116, 0.103, 0.113, 0.122]` ms
- `item_uses.tag_1000` (N=5): `[0.282, 0.317, 0.290, 0.319, 0.275]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.342, 0.401, 0.322, 0.360, 0.355]` ms
- `find_recipes.shield` (N=5): `[0.036, 0.035, 0.038, 0.056, 0.035]` ms
- `find_recipes.out_tag_1000` (N=5): `[1.670, 1.667, 1.643, 1.761, 1.704]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[16.813, 16.410, 15.422, 15.967, 16.292]` ms
- `material_shortfall.shield` (N=5): `[1.364, 1.320, 1.407, 1.339, 1.318]` ms
- `material_shortfall.tag_65` (N=5): `[1.945, 1.917, 1.931, 2.047, 1.989]` ms
- `material_shortfall.tag_129` (N=5): `[1.840, 1.978, 1.707, 2.053, 1.522]` ms
- `material_shortfall.tag_256` (N=5): `[1.679, 1.015, 1.211, 1.680, 1.223]` ms
- `material_shortfall.tag_1000` (N=5): `[1.333, 2.583, 1.297, 1.334, 1.401]` ms
- `material_shortfall.overlap_alloy` (N=5): `[2.109, 2.123, 2.028, 1.985, 2.055]` ms
- `material_shortfall.carried_unknown` (N=5): `[0.407, 0.377, 0.422, 0.398, 0.404]` ms
- `evidence_generation.held_item` (N=5): `[2.871, 2.746, 2.449, 2.712, 2.772]` ms
- `evidence_generation.item_uses` (N=5): `[2.391, 2.330, 2.402, 2.433, 2.452]` ms
- `evidence_generation.crafting_recipe` (N=5): `[0.398, 0.381, 0.408, 0.390, 0.407]` ms
- `evidence_generation.material_shortfall` (N=5): `[0.386, 0.376, 0.399, 0.385, 0.403]` ms
- `evidence_generation.item_count` (N=5): `[0.275, 0.269, 0.293, 0.312, 0.282]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[0.333, 0.327, 0.317, 0.309, 0.317]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[0.367, 0.284, 0.323, 0.302, 0.393]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[0.325, 0.300, 0.368, 0.306, 0.283]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[0.700, 0.679, 0.723, 0.730, 0.716]` ms
- `evidence_generation.chest_contents` (N=5): `[0.622, 0.666, 0.610, 0.632, 0.649]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.382, 0.379, 0.396, 0.442, 0.386]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.502, 0.472, 0.536, 0.556, 0.467]` ms
- `evidence_generation.identify_held_mod` (N=5): `[1.564, 1.493, 1.475, 1.538, 1.548]` ms
- `evidence_generation.targeted_block` (N=5): `[1.004, 0.870, 0.902, 0.972, 0.946]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.897, 0.898, 0.894, 0.917, 0.913]` ms
- `evidence_generation.exploration` (N=5): `[0.832, 0.813, 0.804, 0.902, 0.909]` ms
- `evidence_generation.machine_processing` (N=5): `[1.101, 1.008, 0.997, 1.117, 1.039]` ms
- `evidence_generation.process_heating` (N=5): `[0.122, 0.106, 0.111, 0.116, 0.104]` ms
- `evidence_generation.output_probability` (N=5): `[0.119, 0.111, 0.113, 0.132, 0.110]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[0.425, 0.413, 0.439, 0.457, 0.463]` ms
- `planning.prepare_turn_passthrough` (N=5): `[3.809, 3.775, 3.778, 3.857, 3.725]` ms
- `planning.prepare_turn_open_ended` (N=5): `[40.088, 39.648, 39.500, 39.802, 39.112]` ms
- `planning_tool.inspect_target` (N=5): `[2.296, 2.164, 1.799, 1.890, 1.839]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.230, 0.278, 0.267, 0.249, 0.270]` ms
- `planning_tool.identify_mod` (N=5): `[0.964, 0.974, 0.979, 0.991, 1.032]` ms
- `planning_tool.query_inventory` (N=5): `[1.346, 1.354, 1.331, 1.326, 1.336]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[1.069, 1.047, 1.081, 1.136, 1.095]` ms
- `planning_tool.query_recipe` (N=5): `[2.232, 2.071, 1.995, 2.010, 2.093]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.056, 0.048, 0.047, 0.051, 0.056]` ms
- `planning_tool.query_item_uses` (N=5): `[1.151, 1.389, 1.225, 1.206, 1.162]` ms
- `planning_tool.query_observations` (N=5): `[0.362, 0.425, 0.388, 0.378, 0.393]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.561, 0.581, 0.554, 0.562, 0.664]` ms
- `serialization_size.gson_bundle` (N=5): `[0.206, 0.244, 0.195, 0.236, 0.203]` ms
- `serialization_size.openai_http_loopback` (N=5): `[68.938, 69.109, 67.086, 66.614, 65.011]` ms
- `reload_index` (N=5): `[64.307, 68.499, 70.297, 66.207, 67.028]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 15 | 3 | 24.140 | 28.465 | 32.123 | 32.690 | 28.105 | 1 (2 ms) | `PASS` |
| `reload_index` | 15 | 3 | 21.335 | 24.478 | 27.166 | 27.874 | 24.635 | 1 (2 ms) | `PASS` |
| `item_lookup.exact_id` | 100 | 50 | 0.009 | 0.010 | 0.027 | 0.047 | 0.012 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 100 | 50 | 0.005 | 0.006 | 0.026 | 0.093 | 0.010 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 100 | 50 | 0.005 | 0.005 | 0.020 | 0.133 | 0.008 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 100 | 50 | 0.006 | 0.007 | 0.020 | 0.040 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 100 | 50 | 0.009 | 0.009 | 0.011 | 0.023 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 100 | 50 | 0.033 | 0.034 | 0.037 | 0.048 | 0.034 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 100 | 50 | 0.016 | 0.019 | 0.032 | 0.095 | 0.021 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 100 | 50 | 0.004 | 0.004 | 0.014 | 0.069 | 0.007 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 100 | 50 | 0.007 | 0.007 | 0.013 | 0.051 | 0.008 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 30 | 5 | 0.043 | 0.049 | 0.059 | 0.062 | 0.050 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 100 | 50 | 0.006 | 0.007 | 0.015 | 0.048 | 0.009 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 100 | 50 | 0.004 | 0.005 | 0.012 | 0.031 | 0.006 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 100 | 50 | 0.062 | 0.064 | 0.132 | 0.247 | 0.073 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 100 | 50 | 0.154 | 0.213 | 0.340 | 0.650 | 0.234 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 100 | 50 | 0.152 | 0.174 | 0.353 | 0.785 | 0.204 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 20 | 5 | 0.252 | 0.279 | 0.391 | 0.396 | 0.301 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 20 | 5 | 0.262 | 0.433 | 0.523 | 0.557 | 0.391 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 20 | 5 | 0.430 | 0.453 | 0.465 | 0.472 | 0.451 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 20 | 5 | 0.613 | 0.672 | 0.947 | 1.048 | 0.719 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 100 | 50 | 0.167 | 0.191 | 0.255 | 0.373 | 0.201 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 100 | 50 | 0.103 | 0.108 | 0.134 | 0.205 | 0.113 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 30 | 5 | 0.122 | 0.175 | 0.451 | 0.694 | 0.206 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 100 | 50 | 0.009 | 0.010 | 0.016 | 0.131 | 0.012 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 100 | 50 | 0.091 | 0.096 | 0.147 | 0.181 | 0.103 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 100 | 50 | 0.038 | 0.043 | 0.138 | 0.437 | 0.054 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 100 | 50 | 0.006 | 0.007 | 0.016 | 0.079 | 0.009 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 100 | 50 | 0.195 | 0.242 | 0.581 | 0.637 | 0.337 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 100 | 50 | 0.221 | 0.249 | 0.371 | 0.708 | 0.272 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 100 | 50 | 0.092 | 0.097 | 0.120 | 0.132 | 0.101 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 100 | 50 | 0.109 | 0.115 | 0.140 | 0.158 | 0.120 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 100 | 50 | 0.065 | 0.069 | 0.088 | 0.127 | 0.073 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 20 | 5 | 0.065 | 0.072 | 0.098 | 0.098 | 0.076 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 20 | 5 | 0.075 | 0.078 | 0.098 | 0.108 | 0.081 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 20 | 5 | 0.097 | 0.101 | 0.120 | 0.120 | 0.105 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 20 | 5 | 0.317 | 0.330 | 0.355 | 0.356 | 0.333 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 100 | 50 | 0.056 | 0.060 | 0.084 | 0.146 | 0.065 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 100 | 50 | 0.049 | 0.051 | 0.077 | 0.134 | 0.055 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 100 | 50 | 0.064 | 0.072 | 0.108 | 0.398 | 0.082 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 100 | 50 | 0.223 | 0.259 | 0.324 | 0.477 | 0.265 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 100 | 50 | 0.175 | 0.185 | 0.221 | 0.285 | 0.192 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 100 | 50 | 0.208 | 0.228 | 0.291 | 0.411 | 0.237 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 100 | 50 | 0.151 | 0.169 | 0.249 | 0.813 | 0.184 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 100 | 50 | 0.122 | 0.156 | 0.194 | 0.247 | 0.154 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 100 | 50 | 0.022 | 0.024 | 0.040 | 0.048 | 0.026 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 100 | 50 | 0.023 | 0.024 | 0.043 | 4.226 | 0.069 | 1 (4 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 100 | 50 | 0.082 | 0.087 | 0.107 | 0.130 | 0.090 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 100 | 50 | 0.023 | 0.026 | 0.064 | 0.321 | 0.037 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 30 | 5 | 3.603 | 4.043 | 4.814 | 5.102 | 4.149 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_target` | 100 | 50 | 0.025 | 0.033 | 0.064 | 0.244 | 0.039 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 100 | 50 | 0.015 | 0.019 | 0.046 | 0.125 | 0.024 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 100 | 50 | 0.022 | 0.023 | 0.040 | 0.298 | 0.029 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 100 | 50 | 0.055 | 0.062 | 0.084 | 0.285 | 0.067 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 30 | 5 | 0.231 | 0.241 | 0.261 | 0.269 | 0.244 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 100 | 50 | 0.018 | 0.020 | 0.039 | 0.098 | 0.022 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 100 | 50 | 0.002 | 0.002 | 0.003 | 0.024 | 0.002 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 100 | 50 | 0.040 | 0.043 | 0.056 | 0.250 | 0.048 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 100 | 50 | 0.030 | 0.036 | 0.074 | 0.408 | 0.044 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 30 | 5 | 0.093 | 0.123 | 0.175 | 0.198 | 0.125 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 30 | 5 | 0.043 | 0.050 | 0.071 | 0.096 | 0.054 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | 5 | 5.944 | 6.944 | 7.971 | 8.097 | 6.897 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=3000, recipes=5000, tags=720)
- **Cold Fresh JVMs (N=5)**: median=`2.000 MiB` (`2097056` B), range=`[2.000, 2.000] MiB`, raw=`[2.0, 2.0, 2.0, 2.0, 2.0]` MiB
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

