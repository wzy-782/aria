# Aria H-Benchmark Summary — Tier `medium`

- **Commit SHA**: `50ca4915a064ae6b47c52970953cfa0ef8d6304c`
- **JAR SHA-256**: `fd81aced0d8d4707380c1ac6f0a093f47a059f846fc6a7b13dadef4b8d044aa9`
- **Fixture SHA-256**: `09597817836e946559a91e5cef9c7a53d6d548f4fcc8bffbe33ecede12604739` (synthetic=True)
- **Disclaimer**: Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.
- **Host**: Linux 6.8.0-1015-gcp (x86_64), CPU=AMD EPYC 9B14 (180 threads), RAM=1451341.3 MiB
- **JDK**: Eclipse Adoptium 21.0.13.1+2-LTS | JVM args: `-Xms512m -Xmx2g -XX:+UseG1GC`
- **JVM Process Isolation**: `5` distinct cold JVM PIDs `[1622892, 1623006, 1623089, 1623189, 1623275]` (distinct=`True`), warm JVM PID=`1623534`
- **Cold JVM Subsystem Order**: `index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes -> material_shortfall -> evidence_generation -> planning -> planning_tools -> serialization_size -> reload_index -> retained_heap -> zero_model_calls_guard (last, guard-only)`
- **Cold Mode Note**: Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within one cold JVM measures first-ever cold invocation for the leading op of each subsystem (index_build, ingest_containers, item_lookup, planning, planning_tools, reload_index, openai_http_loopback); sibling sub-ops share classes loaded by earlier ops in the same subsystem. retained_heap measures GC-settled JVM heap delta of a live LocalModpackKnowledgeService after shutting down prior instances. zero_model_calls_guard runs strictly LAST and is reported as a top-level functional guard.
- **Zero-Model-Calls Guard**: passed=`True`, http_hits=`0` (functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)
- **Payload Size Guard**: max GSON bundle=`13668` B (MACHINE_PROCESSING), max OpenAI HTTP body=`10387` B (MACHINE_PROCESSING) <= `65536` B, zero_hidden_leaks=`True`

## Cold Start (Fresh JVM per sample, 0 warmup)

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 5 | 0 | 814.234 | 879.970 | N/A (raw only, N=5) | 945.840 | 873.791 | 20 (182 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 5 | 0 | 28.763 | 29.476 | N/A (raw only, N=5) | 35.858 | 30.539 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 5 | 0 | 1.962 | 1.998 | N/A (raw only, N=5) | 2.076 | 2.009 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 5 | 0 | 2.414 | 2.534 | N/A (raw only, N=5) | 2.553 | 2.507 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 5 | 0 | 6.547 | 6.773 | N/A (raw only, N=5) | 6.811 | 6.725 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 5 | 0 | 7.574 | 7.653 | N/A (raw only, N=5) | 7.886 | 7.687 | 0 (0 ms) | `PASS` |
| `item_lookup.exact_id` | 5 | 0 | 1.710 | 1.741 | N/A (raw only, N=5) | 1.818 | 1.755 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 5 | 0 | 0.097 | 0.112 | N/A (raw only, N=5) | 0.121 | 0.109 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 5 | 0 | 0.223 | 0.240 | N/A (raw only, N=5) | 0.294 | 0.252 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 5 | 0 | 0.094 | 0.112 | N/A (raw only, N=5) | 0.136 | 0.111 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 5 | 0 | 0.098 | 0.108 | N/A (raw only, N=5) | 0.124 | 0.109 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 5 | 0 | 0.233 | 0.236 | N/A (raw only, N=5) | 0.271 | 0.246 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 5 | 0 | 1.150 | 1.289 | N/A (raw only, N=5) | 1.364 | 1.262 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 5 | 0 | 19.604 | 19.829 | N/A (raw only, N=5) | 21.033 | 20.011 | 0 (0 ms) | `PASS` |
| `item_uses.t256_item_000` | 5 | 0 | 4.763 | 4.930 | N/A (raw only, N=5) | 5.017 | 4.904 | 0 (0 ms) | `PASS` |
| `item_uses.tag_1000` | 5 | 0 | 5.978 | 6.075 | N/A (raw only, N=5) | 6.138 | 6.061 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 5 | 0 | 0.206 | 0.211 | N/A (raw only, N=5) | 0.252 | 0.225 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 5 | 0 | 0.023 | 0.024 | N/A (raw only, N=5) | 0.024 | 0.024 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 5 | 0 | 4.296 | 4.452 | N/A (raw only, N=5) | 4.515 | 4.430 | 0 (0 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 5 | 0 | 18.987 | 20.406 | N/A (raw only, N=5) | 21.676 | 20.455 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 5 | 0 | 7.228 | 7.581 | N/A (raw only, N=5) | 7.918 | 7.576 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 5 | 0 | 11.638 | 11.894 | N/A (raw only, N=5) | 11.904 | 11.826 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_129` | 5 | 0 | 11.100 | 11.406 | N/A (raw only, N=5) | 11.752 | 11.384 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_256` | 5 | 0 | 10.975 | 11.130 | N/A (raw only, N=5) | 11.362 | 11.162 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 5 | 0 | 12.238 | 12.404 | N/A (raw only, N=5) | 15.388 | 13.529 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 5 | 0 | 7.221 | 7.616 | N/A (raw only, N=5) | 7.673 | 7.491 | 0 (0 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 5 | 0 | 4.422 | 4.499 | N/A (raw only, N=5) | 5.222 | 4.640 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 5 | 0 | 3.199 | 3.218 | N/A (raw only, N=5) | 3.408 | 3.267 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 5 | 0 | 10.737 | 11.242 | N/A (raw only, N=5) | 11.462 | 11.191 | 0 (0 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 5 | 0 | 2.890 | 3.139 | N/A (raw only, N=5) | 3.295 | 3.079 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 5 | 0 | 5.156 | 5.832 | N/A (raw only, N=5) | 6.408 | 5.861 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count` | 5 | 0 | 2.373 | 2.654 | N/A (raw only, N=5) | 2.950 | 2.665 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 5 | 0 | 2.293 | 2.776 | N/A (raw only, N=5) | 3.343 | 2.851 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 5 | 0 | 1.873 | 2.479 | N/A (raw only, N=5) | 3.092 | 2.516 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 5 | 0 | 2.168 | 2.660 | N/A (raw only, N=5) | 3.155 | 2.672 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 5 | 0 | 3.330 | 3.930 | N/A (raw only, N=5) | 4.514 | 3.952 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 5 | 0 | 0.602 | 0.637 | N/A (raw only, N=5) | 0.729 | 0.648 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 5 | 0 | 0.386 | 0.416 | N/A (raw only, N=5) | 0.450 | 0.418 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 5 | 0 | 0.525 | 0.539 | N/A (raw only, N=5) | 0.567 | 0.542 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 5 | 0 | 1.811 | 1.818 | N/A (raw only, N=5) | 1.880 | 1.834 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 5 | 0 | 0.652 | 0.680 | N/A (raw only, N=5) | 1.004 | 0.739 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 5 | 0 | 0.671 | 0.689 | N/A (raw only, N=5) | 0.922 | 0.731 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 5 | 0 | 0.818 | 0.829 | N/A (raw only, N=5) | 0.900 | 0.848 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 5 | 0 | 1.853 | 1.869 | N/A (raw only, N=5) | 2.067 | 1.937 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 5 | 0 | 0.106 | 0.108 | N/A (raw only, N=5) | 0.110 | 0.108 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 5 | 0 | 0.117 | 0.120 | N/A (raw only, N=5) | 0.130 | 0.121 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 5 | 0 | 3.686 | 4.535 | N/A (raw only, N=5) | 4.659 | 4.292 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 5 | 0 | 3.871 | 3.944 | N/A (raw only, N=5) | 4.191 | 3.995 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 5 | 0 | 66.481 | 76.774 | N/A (raw only, N=5) | 96.524 | 79.521 | 4 (25 ms) | `PASS` |
| `planning_tool.inspect_target` | 5 | 0 | 1.709 | 1.847 | N/A (raw only, N=5) | 2.218 | 1.874 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 5 | 0 | 0.245 | 0.465 | N/A (raw only, N=5) | 0.703 | 0.474 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 5 | 0 | 0.808 | 0.830 | N/A (raw only, N=5) | 0.951 | 0.869 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 5 | 0 | 2.879 | 3.080 | N/A (raw only, N=5) | 3.239 | 3.088 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 5 | 0 | 3.807 | 3.877 | N/A (raw only, N=5) | 4.070 | 3.906 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 5 | 0 | 1.909 | 2.026 | N/A (raw only, N=5) | 2.180 | 2.038 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 5 | 0 | 0.053 | 0.055 | N/A (raw only, N=5) | 0.060 | 0.056 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 5 | 0 | 1.533 | 1.608 | N/A (raw only, N=5) | 1.933 | 1.677 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 5 | 0 | 0.383 | 0.389 | N/A (raw only, N=5) | 0.419 | 0.394 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 5 | 0 | 0.737 | 0.792 | N/A (raw only, N=5) | 0.845 | 0.797 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 5 | 0 | 0.210 | 0.239 | N/A (raw only, N=5) | 0.269 | 0.240 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 5 | 0 | 60.564 | 63.802 | N/A (raw only, N=5) | 70.420 | 64.277 | 1 (7 ms) | `PASS` |
| `reload_index` | 5 | 0 | 708.587 | 725.992 | N/A (raw only, N=5) | 757.548 | 726.915 | 9 (120 ms) | `PASS` |

### Raw Samples for Low-N Operations (`N < 10`, no fabricated P95)

- `index_build` (N=5): `[833.810, 945.840, 814.234, 879.970, 895.101]` ms
- `inventory_aggregation.ingest_containers` (N=5): `[29.476, 29.592, 29.005, 28.763, 35.858]` ms
- `inventory_aggregation.count_concrete` (N=5): `[1.978, 2.076, 2.029, 1.962, 1.998]` ms
- `inventory_aggregation.count_tag_1000` (N=5): `[2.534, 2.552, 2.553, 2.485, 2.414]` ms
- `inventory_aggregation.inspect_full` (N=5): `[6.811, 6.790, 6.773, 6.706, 6.547]` ms
- `inventory_aggregation.inspect_filtered` (N=5): `[7.574, 7.886, 7.638, 7.653, 7.686]` ms
- `item_lookup.exact_id` (N=5): `[1.719, 1.818, 1.787, 1.741, 1.710]` ms
- `item_lookup.display_name` (N=5): `[0.119, 0.121, 0.097, 0.112, 0.098]` ms
- `item_lookup.tag_65` (N=5): `[0.228, 0.240, 0.294, 0.273, 0.223]` ms
- `item_lookup.tag_129` (N=5): `[0.112, 0.113, 0.101, 0.136, 0.094]` ms
- `item_lookup.tag_256` (N=5): `[0.098, 0.112, 0.124, 0.108, 0.103]` ms
- `item_lookup.tag_1000` (N=5): `[0.271, 0.233, 0.236, 0.234, 0.256]` ms
- `item_uses.iron_ingot` (N=5): `[1.292, 1.289, 1.364, 1.150, 1.217]` ms
- `item_uses.t1000_item_000` (N=5): `[21.033, 19.604, 19.829, 19.623, 19.968]` ms
- `item_uses.t256_item_000` (N=5): `[4.930, 4.763, 5.017, 5.006, 4.805]` ms
- `item_uses.tag_1000` (N=5): `[6.127, 5.985, 6.138, 5.978, 6.075]` ms
- `find_recipes.iron_pickaxe` (N=5): `[0.252, 0.206, 0.246, 0.208, 0.211]` ms
- `find_recipes.shield` (N=5): `[0.024, 0.023, 0.024, 0.024, 0.024]` ms
- `find_recipes.out_tag_1000` (N=5): `[4.429, 4.296, 4.515, 4.452, 4.456]` ms
- `material_shortfall.iron_pickaxe` (N=5): `[20.406, 20.940, 20.266, 21.676, 18.987]` ms
- `material_shortfall.shield` (N=5): `[7.421, 7.734, 7.581, 7.918, 7.228]` ms
- `material_shortfall.tag_65` (N=5): `[11.903, 11.638, 11.894, 11.792, 11.904]` ms
- `material_shortfall.tag_129` (N=5): `[11.210, 11.100, 11.450, 11.406, 11.752]` ms
- `material_shortfall.tag_256` (N=5): `[10.975, 11.362, 11.128, 11.130, 11.212]` ms
- `material_shortfall.tag_1000` (N=5): `[12.404, 12.238, 15.230, 15.388, 12.385]` ms
- `material_shortfall.overlap_alloy` (N=5): `[7.623, 7.673, 7.324, 7.221, 7.616]` ms
- `material_shortfall.carried_unknown` (N=5): `[5.222, 4.480, 4.576, 4.422, 4.499]` ms
- `evidence_generation.held_item` (N=5): `[3.211, 3.300, 3.199, 3.408, 3.218]` ms
- `evidence_generation.item_uses` (N=5): `[10.737, 11.462, 11.150, 11.362, 11.242]` ms
- `evidence_generation.crafting_recipe` (N=5): `[2.905, 3.139, 2.890, 3.168, 3.295]` ms
- `evidence_generation.material_shortfall` (N=5): `[5.156, 6.290, 5.621, 5.832, 6.408]` ms
- `evidence_generation.item_count` (N=5): `[2.654, 2.950, 2.373, 2.904, 2.447]` ms
- `evidence_generation.item_count_tag_65` (N=5): `[3.100, 3.343, 2.776, 2.293, 2.740]` ms
- `evidence_generation.item_count_tag_129` (N=5): `[2.726, 3.092, 2.479, 1.873, 2.411]` ms
- `evidence_generation.item_count_tag_256` (N=5): `[2.823, 3.155, 2.660, 2.168, 2.553]` ms
- `evidence_generation.item_count_tag_1000` (N=5): `[4.172, 4.514, 3.930, 3.330, 3.816]` ms
- `evidence_generation.chest_contents` (N=5): `[0.602, 0.650, 0.729, 0.637, 0.620]` ms
- `evidence_generation.chest_contents_unopened_loot` (N=5): `[0.386, 0.416, 0.426, 0.450, 0.411]` ms
- `evidence_generation.chest_contents_historical_double` (N=5): `[0.567, 0.525, 0.539, 0.539, 0.540]` ms
- `evidence_generation.identify_held_mod` (N=5): `[1.811, 1.814, 1.880, 1.846, 1.818]` ms
- `evidence_generation.targeted_block` (N=5): `[0.680, 1.004, 0.652, 0.692, 0.670]` ms
- `evidence_generation.targeted_entity` (N=5): `[0.692, 0.689, 0.671, 0.922, 0.682]` ms
- `evidence_generation.exploration` (N=5): `[0.900, 0.818, 0.829, 0.823, 0.869]` ms
- `evidence_generation.machine_processing` (N=5): `[2.067, 1.869, 1.853, 1.862, 2.034]` ms
- `evidence_generation.process_heating` (N=5): `[0.108, 0.109, 0.110, 0.106, 0.107]` ms
- `evidence_generation.output_probability` (N=5): `[0.118, 0.120, 0.130, 0.121, 0.117]` ms
- `evidence_generation.recipe_diagnosis` (N=5): `[3.686, 4.591, 3.989, 4.535, 4.659]` ms
- `planning.prepare_turn_passthrough` (N=5): `[3.871, 3.931, 3.944, 4.191, 4.037]` ms
- `planning.prepare_turn_open_ended` (N=5): `[75.784, 96.524, 82.041, 66.481, 76.774]` ms
- `planning_tool.inspect_target` (N=5): `[1.847, 2.218, 1.709, 1.717, 1.877]` ms
- `planning_tool.inspect_held_item` (N=5): `[0.511, 0.703, 0.465, 0.449, 0.245]` ms
- `planning_tool.identify_mod` (N=5): `[0.828, 0.830, 0.808, 0.951, 0.927]` ms
- `planning_tool.query_inventory` (N=5): `[3.080, 3.015, 3.239, 2.879, 3.228]` ms
- `planning_tool.query_inventory_tag_1000` (N=5): `[3.807, 3.877, 3.853, 3.924, 4.070]` ms
- `planning_tool.query_recipe` (N=5): `[2.026, 2.180, 1.909, 1.910, 2.166]` ms
- `planning_tool.query_recipe_cached_hit` (N=5): `[0.055, 0.053, 0.053, 0.060, 0.058]` ms
- `planning_tool.query_item_uses` (N=5): `[1.771, 1.540, 1.533, 1.933, 1.608]` ms
- `planning_tool.query_observations` (N=5): `[0.419, 0.389, 0.383, 0.393, 0.387]` ms
- `planning_tool.find_cross_mod_links` (N=5): `[0.828, 0.792, 0.737, 0.782, 0.845]` ms
- `serialization_size.gson_bundle` (N=5): `[0.221, 0.210, 0.239, 0.261, 0.269]` ms
- `serialization_size.openai_http_loopback` (N=5): `[64.406, 63.802, 60.564, 70.420, 62.193]` ms
- `reload_index` (N=5): `[731.426, 711.020, 708.587, 757.548, 725.992]` ms

## Warmed Steady-State

| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 12 | 2 | 603.610 | 615.078 | 679.461 | 719.056 | 627.791 | 34 (347 ms) | `PASS` |
| `reload_index` | 12 | 2 | 594.565 | 605.850 | 621.224 | 623.329 | 607.201 | 47 (359 ms) | `PASS` |
| `item_lookup.exact_id` | 60 | 35 | 0.076 | 0.124 | 0.151 | 0.277 | 0.123 | 0 (0 ms) | `PASS` |
| `item_lookup.display_name` | 60 | 35 | 0.004 | 0.004 | 0.021 | 0.229 | 0.012 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_65` | 60 | 35 | 0.005 | 0.005 | 0.020 | 0.064 | 0.008 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_129` | 60 | 35 | 0.007 | 0.007 | 0.008 | 0.009 | 0.007 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_256` | 60 | 35 | 0.009 | 0.010 | 0.024 | 0.059 | 0.013 | 0 (0 ms) | `PASS` |
| `item_lookup.tag_1000` | 60 | 35 | 0.033 | 0.034 | 0.056 | 0.070 | 0.037 | 0 (0 ms) | `PASS` |
| `item_uses.iron_ingot` | 60 | 35 | 0.092 | 0.111 | 0.164 | 0.383 | 0.118 | 0 (0 ms) | `PASS` |
| `item_uses.t1000_item_000` | 60 | 35 | 5.828 | 5.905 | 6.414 | 10.412 | 6.096 | 3 (6 ms) | `PASS` |
| `item_uses.t256_item_000` | 60 | 35 | 2.727 | 2.759 | 2.822 | 7.022 | 2.837 | 1 (4 ms) | `PASS` |
| `item_uses.tag_1000` | 25 | 5 | 0.713 | 1.195 | 1.409 | 1.430 | 1.094 | 0 (0 ms) | `PASS` |
| `find_recipes.iron_pickaxe` | 60 | 35 | 0.008 | 0.008 | 0.014 | 0.023 | 0.009 | 0 (0 ms) | `PASS` |
| `find_recipes.shield` | 60 | 35 | 0.005 | 0.005 | 0.006 | 0.015 | 0.006 | 0 (0 ms) | `PASS` |
| `find_recipes.out_tag_1000` | 60 | 35 | 3.151 | 3.178 | 3.852 | 7.559 | 3.382 | 3 (6 ms) | `PASS` |
| `material_shortfall.iron_pickaxe` | 60 | 35 | 0.785 | 1.531 | 1.678 | 1.773 | 1.443 | 0 (0 ms) | `PASS` |
| `material_shortfall.shield` | 60 | 35 | 1.583 | 1.701 | 1.825 | 1.970 | 1.708 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_65` | 15 | 4 | 6.878 | 7.418 | 9.305 | 13.056 | 7.697 | 1 (5 ms) | `PASS` |
| `material_shortfall.tag_129` | 15 | 4 | 7.008 | 7.053 | 10.784 | 12.020 | 7.693 | 2 (6 ms) | `PASS` |
| `material_shortfall.tag_256` | 15 | 4 | 6.973 | 7.020 | 7.118 | 7.216 | 7.035 | 0 (0 ms) | `PASS` |
| `material_shortfall.tag_1000` | 15 | 4 | 8.028 | 8.065 | 8.462 | 8.823 | 8.132 | 0 (0 ms) | `PASS` |
| `material_shortfall.overlap_alloy` | 60 | 35 | 1.620 | 1.708 | 1.805 | 7.218 | 1.807 | 1 (5 ms) | `PASS` |
| `material_shortfall.carried_unknown` | 60 | 35 | 1.201 | 1.378 | 2.469 | 2.513 | 1.772 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.ingest_containers` | 25 | 5 | 2.423 | 2.510 | 2.721 | 3.063 | 2.560 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_concrete` | 60 | 35 | 0.106 | 0.108 | 0.128 | 0.168 | 0.112 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.count_tag_1000` | 60 | 35 | 0.564 | 0.578 | 0.642 | 0.678 | 0.585 | 0 (0 ms) | `PASS` |
| `inventory_aggregation.inspect_full` | 60 | 35 | 1.042 | 1.080 | 1.103 | 6.604 | 1.169 | 1 (6 ms) | `PASS` |
| `inventory_aggregation.inspect_filtered` | 60 | 35 | 1.038 | 1.133 | 1.373 | 1.491 | 1.156 | 0 (0 ms) | `PASS` |
| `evidence_generation.held_item` | 60 | 35 | 0.265 | 0.303 | 0.399 | 0.466 | 0.314 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_uses` | 60 | 35 | 2.608 | 2.737 | 3.408 | 7.497 | 2.886 | 2 (5 ms) | `PASS` |
| `evidence_generation.crafting_recipe` | 60 | 35 | 0.704 | 0.752 | 0.780 | 0.960 | 0.756 | 0 (0 ms) | `PASS` |
| `evidence_generation.material_shortfall` | 60 | 35 | 1.483 | 1.528 | 1.630 | 6.081 | 1.613 | 1 (4 ms) | `PASS` |
| `evidence_generation.item_count` | 60 | 35 | 0.651 | 0.709 | 0.731 | 0.742 | 0.706 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_65` | 15 | 4 | 0.886 | 0.907 | 0.957 | 0.968 | 0.912 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_129` | 15 | 4 | 0.914 | 0.928 | 0.950 | 0.958 | 0.930 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_256` | 15 | 4 | 0.993 | 1.015 | 1.047 | 1.051 | 1.022 | 0 (0 ms) | `PASS` |
| `evidence_generation.item_count_tag_1000` | 15 | 4 | 2.329 | 2.354 | 2.377 | 2.382 | 2.356 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents` | 60 | 35 | 0.058 | 0.060 | 0.084 | 0.146 | 0.065 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 60 | 35 | 0.051 | 0.052 | 0.074 | 0.105 | 0.054 | 0 (0 ms) | `PASS` |
| `evidence_generation.chest_contents_historical_double` | 60 | 35 | 0.063 | 0.069 | 0.107 | 0.193 | 0.077 | 0 (0 ms) | `PASS` |
| `evidence_generation.identify_held_mod` | 60 | 35 | 0.309 | 0.338 | 0.463 | 0.488 | 0.349 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_block` | 60 | 35 | 0.178 | 0.187 | 0.237 | 0.254 | 0.194 | 0 (0 ms) | `PASS` |
| `evidence_generation.targeted_entity` | 60 | 35 | 0.227 | 0.252 | 0.280 | 0.288 | 0.248 | 0 (0 ms) | `PASS` |
| `evidence_generation.exploration` | 60 | 35 | 0.225 | 0.244 | 0.291 | 0.375 | 0.250 | 0 (0 ms) | `PASS` |
| `evidence_generation.machine_processing` | 60 | 35 | 0.358 | 0.397 | 0.550 | 0.587 | 0.417 | 0 (0 ms) | `PASS` |
| `evidence_generation.process_heating` | 60 | 35 | 0.025 | 0.027 | 0.041 | 0.058 | 0.029 | 0 (0 ms) | `PASS` |
| `evidence_generation.output_probability` | 60 | 35 | 0.027 | 0.029 | 0.037 | 0.053 | 0.030 | 0 (0 ms) | `PASS` |
| `evidence_generation.recipe_diagnosis` | 60 | 35 | 1.437 | 1.483 | 1.557 | 1.578 | 1.490 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_passthrough` | 60 | 35 | 0.025 | 0.027 | 0.043 | 0.057 | 0.030 | 0 (0 ms) | `PASS` |
| `planning.prepare_turn_open_ended` | 25 | 5 | 21.487 | 22.309 | 24.379 | 27.034 | 22.551 | 5 (8 ms) | `PASS` |
| `planning_tool.inspect_target` | 60 | 35 | 0.031 | 0.036 | 0.060 | 0.118 | 0.041 | 0 (0 ms) | `PASS` |
| `planning_tool.inspect_held_item` | 60 | 35 | 0.016 | 0.019 | 0.037 | 0.147 | 0.023 | 0 (0 ms) | `PASS` |
| `planning_tool.identify_mod` | 60 | 35 | 0.025 | 0.030 | 0.060 | 0.098 | 0.036 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory` | 60 | 35 | 0.623 | 0.666 | 0.723 | 0.787 | 0.670 | 0 (0 ms) | `PASS` |
| `planning_tool.query_inventory_tag_1000` | 25 | 5 | 2.150 | 2.173 | 2.191 | 2.201 | 2.173 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe` | 60 | 35 | 0.018 | 0.021 | 0.034 | 0.044 | 0.023 | 0 (0 ms) | `PASS` |
| `planning_tool.query_recipe_cached_hit` | 60 | 35 | 0.002 | 0.002 | 0.003 | 0.023 | 0.002 | 0 (0 ms) | `PASS` |
| `planning_tool.query_item_uses` | 60 | 35 | 0.066 | 0.071 | 0.093 | 0.147 | 0.075 | 0 (0 ms) | `PASS` |
| `planning_tool.query_observations` | 60 | 35 | 0.031 | 0.036 | 0.064 | 0.100 | 0.040 | 0 (0 ms) | `PASS` |
| `planning_tool.find_cross_mod_links` | 25 | 5 | 0.126 | 0.154 | 0.226 | 0.267 | 0.160 | 0 (0 ms) | `PASS` |
| `serialization_size.gson_bundle` | 25 | 5 | 0.040 | 0.043 | 0.056 | 0.069 | 0.045 | 0 (0 ms) | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | 5 | 6.547 | 6.963 | 7.086 | 7.299 | 6.951 | 0 (0 ms) | `PASS` |

## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)

- **Method**: `gc_settled_jvm_heap_delta (3x System.gc + 20ms sleep before and after building & retaining live LocalModpackKnowledgeService)`
- **Target**: `LocalModpackKnowledgeService(gen1Capture)` (items=12000, recipes=25000, tags=2000)
- **Cold Fresh JVMs (N=5)**: median=`21.314 MiB` (`22349136` B), range=`[21.311, 21.350] MiB`, raw=`[21.347, 21.311, 21.311, 21.314, 21.35]` MiB
- **Warm JVM Trials (N=3)**: median=`21.312 MiB` (`22347128` B), range=`[21.312, 21.312] MiB`, raw=`[21.312, 21.312, 21.312]` MiB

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

