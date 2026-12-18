# Aria H-Benchmark Summary — Tier `medium`

- **Commit SHA**: `fdd9d6c+P2a`
- **JAR SHA-256**: `3c0f4211bc7da7f9272ff42632f0ccb99294638dcfe5343e3584a01f24590172`
- **Fixture SHA-256**: `09597817836e946559a91e5cef9c7a53d6d548f4fcc8bffbe33ecede12604739` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[1998539, 1998610, 1998684, 1998752, 1998827]` (distinct=`True`), warm JVM PID=`1998902`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13668` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10387` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 306.234 | 311.359 | N/A (raw only, N=5) | 332.540 | 316.908 | 5 (37 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 19.773 | 20.612 | N/A (raw only, N=5) | 21.318 | 20.633 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 1.961 | 2.023 | N/A (raw only, N=5) | 2.454 | 2.096 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 1.610 | 1.660 | N/A (raw only, N=5) | 2.797 | 2.042 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 6.247 | 6.354 | N/A (raw only, N=5) | 6.568 | 6.413 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 7.417 | 7.695 | N/A (raw only, N=5) | 7.890 | 7.658 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 0.757 | 0.775 | N/A (raw only, N=5) | 0.931 | 0.812 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.140 | 0.149 | N/A (raw only, N=5) | 0.194 | 0.157 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.252 | 0.279 | N/A (raw only, N=5) | 0.293 | 0.278 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.097 | 0.123 | N/A (raw only, N=5) | 0.140 | 0.117 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.103 | 0.116 | N/A (raw only, N=5) | 0.120 | 0.113 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.241 | 0.243 | N/A (raw only, N=5) | 0.645 | 0.328 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 0.855 | 0.974 | N/A (raw only, N=5) | 1.265 | 1.018 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 0.135 | 0.153 | N/A (raw only, N=5) | 0.219 | 0.165 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 0.226 | 0.248 | N/A (raw only, N=5) | 0.256 | 0.244 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 0.487 | 1.058 | N/A (raw only, N=5) | 1.479 | 0.958 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.208 | 0.223 | N/A (raw only, N=5) | 0.285 | 0.232 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.030 | 0.031 | N/A (raw only, N=5) | 0.048 | 0.034 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 1.517 | 1.557 | N/A (raw only, N=5) | 1.733 | 1.588 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 18.820 | 20.134 | N/A (raw only, N=5) | 20.521 | 19.815 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 6.798 | 7.118 | N/A (raw only, N=5) | 7.511 | 7.122 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 4.195 | 4.268 | N/A (raw only, N=5) | 4.688 | 4.334 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 3.501 | 3.809 | N/A (raw only, N=5) | 4.063 | 3.787 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 3.026 | 3.174 | N/A (raw only, N=5) | 3.251 | 3.160 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 5.388 | 5.697 | N/A (raw only, N=5) | 5.775 | 5.605 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 5.881 | 5.996 | N/A (raw only, N=5) | 6.487 | 6.108 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 4.552 | 4.758 | N/A (raw only, N=5) | 4.841 | 4.715 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 2.915 | 2.954 | N/A (raw only, N=5) | 2.991 | 2.955 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 4.351 | 5.577 | N/A (raw only, N=5) | 6.031 | 5.434 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 2.632 | 2.826 | N/A (raw only, N=5) | 2.931 | 2.809 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 4.274 | 4.500 | N/A (raw only, N=5) | 4.984 | 4.565 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 1.862 | 1.996 | N/A (raw only, N=5) | 2.185 | 2.009 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 2.575 | 2.611 | N/A (raw only, N=5) | 2.631 | 2.610 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 2.204 | 2.323 | N/A (raw only, N=5) | 2.504 | 2.351 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 2.221 | 2.346 | N/A (raw only, N=5) | 2.556 | 2.361 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 3.550 | 3.726 | N/A (raw only, N=5) | 3.981 | 3.746 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.568 | 0.586 | N/A (raw only, N=5) | 0.729 | 0.615 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.343 | 0.352 | N/A (raw only, N=5) | 0.398 | 0.359 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.434 | 0.436 | N/A (raw only, N=5) | 0.460 | 0.443 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 1.620 | 1.680 | N/A (raw only, N=5) | 1.693 | 1.668 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.816 | 0.837 | N/A (raw only, N=5) | 0.935 | 0.860 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.836 | 0.860 | N/A (raw only, N=5) | 5.505 | 1.791 | 1 (4 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 0.982 | 1.034 | N/A (raw only, N=5) | 1.376 | 1.093 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 1.994 | 2.035 | N/A (raw only, N=5) | 2.188 | 2.077 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.104 | 0.110 | N/A (raw only, N=5) | 0.121 | 0.111 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.107 | 0.122 | N/A (raw only, N=5) | 0.140 | 0.122 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 3.882 | 4.201 | N/A (raw only, N=5) | 9.177 | 5.180 | 1 (4 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.907 | 3.999 | N/A (raw only, N=5) | 9.124 | 5.024 | 1 (3 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 42.338 | 44.276 | N/A (raw only, N=5) | 50.939 | 45.541 | 1 (4 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.739 | 1.763 | N/A (raw only, N=5) | 1.803 | 1.766 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.227 | 0.248 | N/A (raw only, N=5) | 0.259 | 0.246 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.836 | 0.934 | N/A (raw only, N=5) | 1.090 | 0.942 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 4.095 | 4.285 | N/A (raw only, N=5) | 4.724 | 4.376 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 4.381 | 4.498 | N/A (raw only, N=5) | 4.782 | 4.570 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.925 | 2.080 | N/A (raw only, N=5) | 2.191 | 2.046 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.048 | 0.051 | N/A (raw only, N=5) | 0.069 | 0.056 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.178 | 1.220 | N/A (raw only, N=5) | 1.259 | 1.219 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.384 | 0.393 | N/A (raw only, N=5) | 0.445 | 0.403 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.556 | 0.569 | N/A (raw only, N=5) | 0.640 | 0.581 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.213 | 0.258 | N/A (raw only, N=5) | 0.297 | 0.254 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 62.246 | 64.922 | N/A (raw only, N=5) | 69.805 | 65.774 | 0 (0 ms) | `PASS` |
| `reload_index` | 5 | 0 | 168.151 | 173.871 | N/A (raw only, N=5) | 179.177 | 174.180 | 0 (0 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[306.234, 327.775, 306.634, 332.540, 311.359]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[19.773, 21.119, 20.341, 21.318, 20.612]` ms
- `inventory_aggregation.count_concrete` (N=5): `[2.454, 1.961, 2.025, 2.018, 2.023]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[1.624, 1.660, 1.610, 2.797, 2.521]` ms
- `inventory_aggregation.inspect_full` (N=5): `[6.354, 6.562, 6.247, 6.336, 6.568]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[7.588, 7.890, 7.417, 7.695, 7.699]` ms
- `item_lookup.exact_id` (N=5): `[0.775, 0.757, 0.758, 0.838, 0.931]` ms
- `item_lookup.display_name` (N=5): `[0.160, 0.149, 0.143, 0.140, 0.194]` ms
- `item_lookup.tag_65` (N=5): `[0.293, 0.252, 0.279, 0.276, 0.291]` ms
- `item_lookup.tag_129` (N=5): `[0.097, 0.123, 0.125, 0.140, 0.101]` ms
- `item_lookup.tag_256` (N=5): `[0.110, 0.116, 0.117, 0.103, 0.120]` ms
- `item_lookup.tag_1000` (N=5): `[0.243, 0.645, 0.270, 0.242, 0.241]` ms
- `item_uses.iron_ingot` (N=5): `[1.265, 1.059, 0.855, 0.934, 0.974]` ms
- `item_uses.t1000_item_000` (N=5): `[0.145, 0.219, 0.153, 0.135, 0.173]` ms
- `item_uses.t256_item_000` (N=5): `[0.248, 0.256, 0.250, 0.226, 0.240]` ms
- `item_uses.tag_1000` (N=5): `[1.058, 1.479, 0.487, 1.273, 0.496]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.235, 0.223, 0.208, 0.211, 0.285]` ms
- `find_recipes.shield` (N=5): `[0.048, 0.031, 0.030, 0.032, 0.031]` ms
- `find_recipes.out_tag_1000` (N=5): `[1.594, 1.733, 1.557, 1.539, 1.517]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[18.820, 20.521, 19.124, 20.475, 20.134]` ms
- `material_shortfall.shield` (N=5): `[6.798, 7.511, 6.941, 7.243, 7.118]` ms
- `material_shortfall.tag_65` (N=5): `[4.195, 4.313, 4.207, 4.688, 4.268]` ms
- `material_shortfall.tag_129` (N=5): `[4.063, 3.833, 3.728, 3.809, 3.501]` ms
- `material_shortfall.tag_256` (N=5): `[3.251, 3.210, 3.026, 3.174, 3.141]` ms
- `material_shortfall.tag_1000` (N=5): `[5.775, 5.734, 5.388, 5.697, 5.434]` ms
- `material_shortfall.overlap_alloy` (N=5): `[5.996, 6.487, 5.923, 6.253, 5.881]` ms
- `material_shortfall.carried_unknown` (N=5): `[4.841, 4.832, 4.552, 4.758, 4.590]` ms
- `evidence_generation.held_item` (N=5): `[2.954, 2.946, 2.969, 2.991, 2.915]` ms
- `evidence_generation.item_uses` (N=5): `[4.351, 5.577, 5.558, 6.031, 5.650]` ms
- `evidence_generation.crafting_recipe` (N=5): `[2.632, 2.867, 2.931, 2.826, 2.790]` ms
- `evidence_generation.material_shortfall` (N=5): `[4.500, 4.984, 4.385, 4.684, 4.274]` ms
- `evidence_generation.item_count` (N=5): `[1.996, 2.185, 1.891, 2.111, 1.862]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[2.631, 2.624, 2.575, 2.611, 2.608]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[2.323, 2.504, 2.204, 2.498, 2.228]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[2.375, 2.556, 2.305, 2.346, 2.221]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[3.726, 3.981, 3.550, 3.834, 3.637]` ms
- `evidence_generation.chest_contents` (N=5): `[0.577, 0.614, 0.568, 0.729, 0.586]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.352, 0.343, 0.398, 0.356, 0.345]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.436, 0.434, 0.451, 0.435, 0.460]` ms
- `evidence_generation.identify_held_mod` (N=5): `[1.682, 1.620, 1.693, 1.680, 1.664]` ms
- `evidence_generation.targeted_block` (N=5): `[0.816, 0.878, 0.833, 0.935, 0.837]` ms
- `evidence_generation.targeted_entity` (N=5): `[5.505, 0.860, 0.836, 0.910, 0.844]` ms
- `evidence_generation.exploration` (N=5): `[1.376, 0.982, 1.034, 0.995, 1.077]` ms
- `evidence_generation.machine_processing` (N=5): `[2.188, 2.166, 2.035, 1.994, 2.005]` ms
- `evidence_generation.process_heating` (N=5): `[0.118, 0.104, 0.104, 0.110, 0.121]` ms
- `evidence_generation.output_probability` (N=5): `[0.140, 0.122, 0.107, 0.113, 0.128]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[4.590, 4.050, 9.177, 4.201, 3.882]` ms
- `planning.prepare_turn_passthrough` (N=5): `[3.999, 4.178, 3.912, 3.907, 9.124]` ms
- `planning.prepare_turn_open_ended` (N=5): `[42.338, 50.939, 44.024, 44.276, 46.129]` ms
- `planning_tool.inspect_target` (N=5): `[1.763, 1.739, 1.803, 1.781, 1.745]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.245, 0.248, 0.259, 0.252, 0.227]` ms
- `planning_tool.identify_mod` (N=5): `[0.934, 0.836, 0.973, 1.090, 0.877]` ms
- `planning_tool.query_inventory` (N=5): `[4.575, 4.201, 4.095, 4.285, 4.724]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[4.448, 4.782, 4.381, 4.498, 4.743]` ms
- `planning_tool.query_recipe` (N=5): `[1.925, 2.090, 1.943, 2.191, 2.080]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.049, 0.048, 0.064, 0.051, 0.069]` ms
- `planning_tool.query_item_uses` (N=5): `[1.221, 1.178, 1.219, 1.259, 1.220]` ms
- `planning_tool.query_observations` (N=5): `[0.407, 0.384, 0.384, 0.445, 0.393]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.557, 0.556, 0.584, 0.569, 0.640]` ms
- `serialization_size.gson_bundle` (N=5): `[0.258, 0.277, 0.222, 0.297, 0.213]` ms
- `serialization_size.openai_http_loopback` (N=5): `[64.922, 63.076, 68.822, 69.805, 62.246]` ms
- `reload_index` (N=5): `[173.871, 173.646, 168.151, 176.054, 179.177]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 12 | 2 | 143.448 | 151.056 | 173.039 | 175.944 | 154.351 | 1 (8 ms) | `PASS` |
| `reload_index` | 12 | 2 | 133.712 | 141.165 | 156.416 | 159.036 | 144.484 | 2 (13 ms) | `PASS` |
| `item_lookup.exact_id` | 60 | 35 | 0.010 | 0.011 | 0.026 | 0.084 | 0.014 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 60 | 35 | 0.005 | 0.006 | 0.016 | 0.021 | 0.008 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 60 | 35 | 0.005 | 0.006 | 0.036 | 0.126 | 0.011 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 60 | 35 | 0.007 | 0.007 | 0.020 | 0.080 | 0.009 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 60 | 35 | 0.009 | 0.010 | 0.037 | 0.079 | 0.014 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 60 | 35 | 0.032 | 0.033 | 0.057 | 0.072 | 0.036 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 60 | 35 | 0.024 | 0.028 | 0.046 | 0.080 | 0.030 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 60 | 35 | 0.011 | 0.012 | 0.039 | 0.094 | 0.020 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 60 | 35 | 0.020 | 0.022 | 0.062 | 0.068 | 0.026 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 25 | 5 | 0.040 | 0.047 | 0.056 | 0.059 | 0.047 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 60 | 35 | 0.007 | 0.008 | 0.017 | 0.025 | 0.008 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 60 | 35 | 0.005 | 0.005 | 0.020 | 0.022 | 0.007 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 60 | 35 | 0.061 | 0.063 | 0.089 | 0.238 | 0.070 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 60 | 35 | 1.159 | 1.257 | 1.728 | 1.954 | 1.378 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 60 | 35 | 1.585 | 1.702 | 1.848 | 1.915 | 1.721 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 15 | 4 | 1.307 | 1.334 | 1.379 | 1.427 | 1.338 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 15 | 4 | 1.325 | 1.366 | 1.464 | 1.492 | 1.381 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 15 | 4 | 1.368 | 1.397 | 1.517 | 1.545 | 1.419 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 15 | 4 | 2.439 | 2.495 | 2.801 | 2.898 | 2.540 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 60 | 35 | 2.122 | 2.199 | 2.430 | 11.850 | 2.386 | 1 (9 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 60 | 35 | 1.373 | 2.562 | 2.809 | 3.079 | 2.419 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 25 | 5 | 0.309 | 0.350 | 0.602 | 0.783 | 0.385 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 60 | 35 | 0.114 | 0.119 | 0.152 | 0.187 | 0.124 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 60 | 35 | 0.512 | 0.529 | 0.587 | 0.667 | 0.536 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 60 | 35 | 0.989 | 1.100 | 1.367 | 8.060 | 1.234 | 1 (7 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 60 | 35 | 1.126 | 1.188 | 1.450 | 1.627 | 1.239 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 60 | 35 | 0.287 | 0.523 | 0.594 | 0.668 | 0.488 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 60 | 35 | 0.483 | 0.526 | 0.663 | 0.785 | 0.548 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 60 | 35 | 0.687 | 0.737 | 0.768 | 0.781 | 0.734 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 60 | 35 | 1.493 | 1.559 | 1.614 | 1.719 | 1.561 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 60 | 35 | 0.634 | 0.689 | 0.750 | 0.775 | 0.688 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 15 | 4 | 0.909 | 0.939 | 1.040 | 1.169 | 0.955 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 15 | 4 | 0.958 | 0.977 | 1.006 | 1.012 | 0.981 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 15 | 4 | 1.096 | 1.688 | 3.111 | 5.055 | 1.886 | 1 (3 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 15 | 4 | 2.541 | 2.829 | 3.189 | 3.209 | 2.824 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 60 | 35 | 0.058 | 0.061 | 0.084 | 0.097 | 0.064 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 60 | 35 | 0.049 | 0.051 | 0.068 | 0.084 | 0.054 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 60 | 35 | 0.064 | 0.071 | 0.120 | 0.206 | 0.079 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 60 | 35 | 0.280 | 0.315 | 0.444 | 0.527 | 0.329 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 60 | 35 | 0.198 | 0.206 | 0.235 | 0.291 | 0.213 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 60 | 35 | 0.224 | 0.248 | 0.332 | 0.364 | 0.267 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 60 | 35 | 0.218 | 0.235 | 0.284 | 0.371 | 0.243 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 60 | 35 | 0.328 | 0.356 | 0.544 | 0.603 | 0.387 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 60 | 35 | 0.026 | 0.028 | 0.038 | 0.047 | 0.030 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 60 | 35 | 0.029 | 0.030 | 0.037 | 0.049 | 0.031 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 60 | 35 | 1.493 | 1.537 | 1.771 | 1.788 | 1.574 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 60 | 35 | 0.026 | 0.027 | 0.035 | 0.077 | 0.029 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 25 | 5 | 4.673 | 5.306 | 7.756 | 12.172 | 5.670 | 1 (5 ms) | `PASS` |
| `planning_tool.inspect_target` | 60 | 35 | 0.037 | 0.041 | 0.061 | 0.184 | 0.046 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 60 | 35 | 0.019 | 0.022 | 0.035 | 0.050 | 0.025 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 60 | 35 | 0.027 | 0.038 | 0.072 | 0.143 | 0.043 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 60 | 35 | 0.603 | 0.655 | 0.716 | 0.747 | 0.659 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 25 | 5 | 2.319 | 2.348 | 2.388 | 2.468 | 2.355 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 60 | 35 | 0.016 | 0.018 | 0.033 | 0.086 | 0.022 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 60 | 35 | 0.002 | 0.002 | 0.003 | 0.023 | 0.003 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 60 | 35 | 0.038 | 0.043 | 0.058 | 0.114 | 0.046 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 60 | 35 | 0.033 | 0.036 | 0.056 | 0.076 | 0.039 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 25 | 5 | 0.086 | 0.113 | 0.185 | 0.224 | 0.121 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 25 | 5 | 0.042 | 0.046 | 0.061 | 0.073 | 0.048 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | 5 | 5.926 | 6.938 | 7.063 | 7.156 | 6.802 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=12000, recipes=25000, tags=2000)
- **Cold Fresh JVMs (N=5)**: median=`9.138 MiB` (`9582240` B), range=`[9.138, 9.138] MiB`, raw=`[9.138, 9.138, 9.138, 9.138, 9.138]` MiB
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

