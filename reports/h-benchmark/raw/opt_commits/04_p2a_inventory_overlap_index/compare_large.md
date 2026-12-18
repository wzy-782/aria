# Aria H-Benchmark Comparison (`50ca4915a064ae6b47c52970953cfa0ef8d6304c` vs `fdd9d6c+P2a`, tier `large`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 2019.493 | 614.253 | -1405.240 | -69.6% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 112.989 | 27.795 | -85.194 | -75.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 5.822 | 7.153 | +1.331 | +22.9% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 6.463 | 5.193 | -1.269 | -19.6% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 15.567 | 17.146 | +1.579 | +10.1% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 21.007 | 20.978 | -0.029 | -0.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 2.255 | 0.878 | -1.377 | -61.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.118 | 0.183 | +0.065 | +54.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.234 | 0.314 | +0.080 | +34.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.111 | 0.094 | -0.017 | -15.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.101 | 0.095 | -0.005 | -5.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.252 | 0.247 | -0.005 | -2.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 1.671 | 1.075 | -0.596 | -35.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 32.629 | 0.265 | -32.364 | -99.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 5.204 | 0.697 | -4.507 | -86.6% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 11.320 | 0.520 | -10.800 | -95.4% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.195 | 0.220 | +0.024 | +12.5% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.026 | 0.032 | +0.007 | +26.9% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 4.663 | 1.633 | -3.031 | -65.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 27.001 | 27.069 | +0.068 | +0.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 19.340 | 20.207 | +0.867 | +4.5% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 19.575 | 10.200 | -9.375 | -47.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 17.572 | 8.925 | -8.646 | -49.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 16.105 | 10.103 | -6.002 | -37.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 18.261 | 11.908 | -6.353 | -34.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 12.814 | 14.354 | +1.541 | +12.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 13.056 | 13.286 | +0.230 | +1.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 4.860 | 3.941 | -0.919 | -18.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 23.276 | 11.740 | -11.536 | -49.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 9.098 | 10.599 | +1.501 | +16.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 14.818 | 12.729 | -2.089 | -14.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 6.215 | 3.732 | -2.483 | -39.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 6.811 | 5.058 | -1.752 | -25.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 6.746 | 4.969 | -1.777 | -26.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 6.845 | 5.122 | -1.723 | -25.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 11.299 | 9.743 | -1.556 | -13.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.745 | 0.682 | -0.063 | -8.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.409 | 0.361 | -0.049 | -11.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.536 | 0.449 | -0.087 | -16.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 2.374 | 1.875 | -0.499 | -21.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.730 | 0.828 | +0.098 | +13.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.709 | 0.838 | +0.128 | +18.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 1.434 | 1.161 | -0.273 | -19.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 3.860 | 4.453 | +0.592 | +15.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.109 | 0.113 | +0.004 | +3.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.117 | 0.139 | +0.021 | +18.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 11.564 | 11.960 | +0.396 | +3.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 4.164 | 3.942 | -0.222 | -5.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 78.306 | 49.663 | -28.643 | -36.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.840 | 1.775 | -0.065 | -3.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.244 | 0.230 | -0.014 | -5.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.939 | 0.961 | +0.022 | +2.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 11.824 | 6.940 | -4.884 | -41.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 12.880 | 10.567 | -2.313 | -18.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 1.986 | 1.949 | -0.037 | -1.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.063 | 0.048 | -0.015 | -23.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.858 | 1.308 | -0.550 | -29.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.418 | 0.415 | -0.003 | -0.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 1.038 | 0.650 | -0.388 | -37.4% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.271 | 0.272 | +0.001 | +0.3% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 66.267 | 61.983 | -4.283 | -6.5% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 1682.116 | 368.918 | -1313.198 | -78.1% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 1510.663 | 399.517 | -1111.146 | -73.6% | 1529.803 | 485.077 | `PASS` -> `PASS` |
| `reload_index` | 1512.256 | 313.795 | -1198.461 | -79.2% | 1530.749 | 346.274 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.200 | 0.012 | -0.189 | -94.2% | 0.348 | 0.031 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.004 | 0.006 | +0.002 | +57.0% | 0.016 | 0.023 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.006 | 0.014 | +0.008 | +135.2% | 0.031 | 0.031 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.009 | 0.022 | +0.013 | +144.7% | 0.023 | 0.065 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.010 | 0.011 | +0.001 | +9.8% | 0.011 | 0.034 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.036 | 0.039 | +0.003 | +8.2% | 0.049 | 0.065 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.242 | 0.036 | -0.206 | -85.1% | 0.295 | 0.095 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 12.579 | 0.050 | -12.530 | -99.6% | 13.004 | 0.086 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 3.137 | 0.047 | -3.090 | -98.5% | 3.370 | 0.064 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 1.595 | 0.219 | -1.375 | -86.3% | 3.126 | 0.237 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.009 | 0.009 | -0.000 | -0.4% | 0.020 | 0.030 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.006 | +0.001 | +10.8% | 0.009 | 0.022 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 3.510 | 0.068 | -3.442 | -98.1% | 3.704 | 0.094 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 3.243 | 3.309 | +0.066 | +2.0% | 3.431 | 7.792 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 6.905 | 6.351 | -0.553 | -8.0% | 8.225 | 6.874 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 10.799 | 4.061 | -6.738 | -62.4% | 10.934 | 4.161 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 10.591 | 3.970 | -6.621 | -62.5% | 12.737 | 4.105 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 10.606 | 4.199 | -6.407 | -60.4% | 10.641 | 4.354 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 14.223 | 8.632 | -5.591 | -39.3% | 18.029 | 8.823 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 6.568 | 6.690 | +0.122 | +1.9% | 6.817 | 6.967 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 5.113 | 5.455 | +0.342 | +6.7% | 5.404 | 7.013 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 40.261 | 0.972 | -39.290 | -97.6% | 44.653 | 1.713 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.501 | 0.510 | +0.009 | +1.8% | 0.516 | 0.531 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.865 | 1.737 | -0.129 | -6.9% | 1.951 | 1.816 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 5.058 | 4.857 | -0.200 | -4.0% | 5.851 | 5.241 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 3.905 | 3.944 | +0.038 | +1.0% | 4.039 | 5.003 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.552 | 0.510 | -0.042 | -7.6% | 0.686 | 0.773 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 10.307 | 1.123 | -9.183 | -89.1% | 11.337 | 1.218 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 2.883 | 2.865 | -0.018 | -0.6% | 3.968 | 2.967 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 6.077 | 6.220 | +0.142 | +2.3% | 6.210 | 6.425 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 2.906 | 2.708 | -0.198 | -6.8% | 2.959 | 3.856 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 3.667 | 3.658 | -0.009 | -0.3% | 3.704 | 3.701 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 3.744 | 3.772 | +0.027 | +0.7% | 5.061 | 3.850 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 3.870 | 3.843 | -0.027 | -0.7% | 3.937 | 3.942 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 8.181 | 8.385 | +0.204 | +2.5% | 8.213 | 8.462 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.067 | 0.067 | -0.000 | -0.2% | 0.090 | 0.093 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.055 | 0.056 | +0.001 | +2.2% | 0.078 | 0.081 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.085 | 0.083 | -0.002 | -1.9% | 0.111 | 0.108 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.573 | 0.461 | -0.112 | -19.5% | 0.732 | 0.599 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.212 | 0.221 | +0.009 | +4.1% | 0.285 | 0.322 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.273 | 0.300 | +0.027 | +9.7% | 0.307 | 0.325 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.459 | 0.378 | -0.082 | -17.8% | 0.525 | 0.450 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.956 | 0.835 | -0.122 | -12.7% | 1.016 | 0.923 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.029 | 0.029 | +0.000 | +0.4% | 0.047 | 0.055 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.031 | 0.040 | +0.009 | +28.8% | 0.043 | 0.053 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 6.087 | 6.126 | +0.039 | +0.6% | 6.977 | 6.332 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.027 | 0.030 | +0.002 | +8.5% | 0.051 | 0.044 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 31.860 | 9.923 | -21.937 | -68.9% | 35.082 | 12.938 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.036 | 0.037 | +0.000 | +1.0% | 0.056 | 0.064 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.023 | 0.020 | -0.002 | -10.4% | 0.065 | 0.051 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.030 | 0.032 | +0.002 | +6.5% | 0.043 | 0.053 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 2.682 | 2.688 | +0.006 | +0.2% | 2.993 | 2.838 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 8.199 | 8.421 | +0.222 | +2.7% | 8.414 | 12.154 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.024 | 0.021 | -0.002 | -10.4% | 0.042 | 0.036 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | +0.000 | +1.8% | 0.011 | 0.010 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.126 | 0.054 | -0.073 | -57.4% | 0.159 | 0.088 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.040 | 0.040 | +0.001 | +1.8% | 0.055 | 0.055 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.273 | 0.127 | -0.146 | -53.4% | 0.328 | 0.214 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.054 | 0.059 | +0.005 | +9.1% | 0.075 | 0.076 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.914 | 6.962 | +0.047 | +0.7% | 7.291 | 7.755 | `PASS` -> `PASS` |

