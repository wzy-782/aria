# Aria H-Benchmark Comparison (`50ca4915a064ae6b47c52970953cfa0ef8d6304c` vs `3d65b39+P1`, tier `large`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 2019.493 | 617.046 | -1402.448 | -69.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 112.989 | 104.049 | -8.940 | -7.9% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 5.822 | 6.962 | +1.141 | +19.6% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 6.463 | 5.547 | -0.916 | -14.2% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 15.567 | 18.522 | +2.956 | +19.0% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 21.007 | 21.796 | +0.790 | +3.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 2.255 | 0.823 | -1.432 | -63.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.118 | 0.159 | +0.041 | +34.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.234 | 0.248 | +0.014 | +5.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.111 | 0.104 | -0.007 | -6.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.101 | 0.098 | -0.003 | -3.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.252 | 0.248 | -0.004 | -1.6% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 1.671 | 0.940 | -0.731 | -43.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 32.629 | 0.284 | -32.345 | -99.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 5.204 | 0.574 | -4.630 | -89.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 11.320 | 0.494 | -10.826 | -95.6% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.195 | 0.219 | +0.024 | +12.1% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.026 | 0.036 | +0.010 | +40.1% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 4.663 | 1.618 | -3.045 | -65.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 27.001 | 25.300 | -1.701 | -6.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 19.340 | 21.750 | +2.411 | +12.5% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 19.575 | 11.015 | -8.560 | -43.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 17.572 | 9.988 | -7.584 | -43.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 16.105 | 10.225 | -5.880 | -36.5% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 18.261 | 12.651 | -5.610 | -30.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 12.814 | 16.653 | +3.839 | +30.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 13.056 | 14.266 | +1.210 | +9.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 4.860 | 4.282 | -0.578 | -11.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 23.276 | 13.392 | -9.884 | -42.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 9.098 | 13.722 | +4.625 | +50.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 14.818 | 17.352 | +2.534 | +17.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 6.215 | 6.080 | -0.135 | -2.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 6.811 | 5.880 | -0.931 | -13.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 6.746 | 5.607 | -1.139 | -16.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 6.845 | 5.648 | -1.198 | -17.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 11.299 | 10.186 | -1.113 | -9.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.745 | 0.515 | -0.229 | -30.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.409 | 0.213 | -0.196 | -48.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.536 | 0.336 | -0.200 | -37.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 2.374 | 1.612 | -0.762 | -32.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.730 | 0.756 | +0.025 | +3.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.709 | 0.787 | +0.077 | +10.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 1.434 | 1.279 | -0.155 | -10.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 3.860 | 4.530 | +0.670 | +17.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.109 | 0.111 | +0.002 | +1.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.117 | 0.164 | +0.047 | +40.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 11.564 | 13.871 | +2.306 | +19.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 4.164 | 3.956 | -0.208 | -5.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 78.306 | 50.924 | -27.382 | -35.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.840 | 1.816 | -0.024 | -1.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.244 | 0.229 | -0.014 | -5.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.939 | 0.883 | -0.055 | -5.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 11.824 | 8.167 | -3.657 | -30.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 12.880 | 11.364 | -1.517 | -11.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 1.986 | 2.038 | +0.052 | +2.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.063 | 0.048 | -0.016 | -24.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.858 | 1.236 | -0.622 | -33.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.418 | 0.410 | -0.008 | -2.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 1.038 | 0.592 | -0.446 | -43.0% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.271 | 0.268 | -0.003 | -1.3% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 66.267 | 63.819 | -2.447 | -3.7% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 1682.116 | 386.254 | -1295.862 | -77.0% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 1510.663 | 326.656 | -1184.007 | -78.4% | 1529.803 | 361.533 | `PASS` -> `PASS` |
| `reload_index` | 1512.256 | 305.949 | -1206.307 | -79.8% | 1530.749 | 316.957 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.200 | 0.013 | -0.188 | -93.7% | 0.348 | 0.027 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.004 | 0.008 | +0.004 | +88.0% | 0.016 | 0.015 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.006 | 0.013 | +0.007 | +118.1% | 0.031 | 0.029 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.009 | 0.021 | +0.012 | +128.7% | 0.023 | 0.033 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.010 | 0.010 | -0.000 | -1.5% | 0.011 | 0.016 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.036 | 0.035 | -0.001 | -2.5% | 0.049 | 0.056 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.242 | 0.034 | -0.207 | -85.7% | 0.295 | 0.063 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 12.579 | 0.048 | -12.531 | -99.6% | 13.004 | 0.081 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 3.137 | 0.049 | -3.088 | -98.4% | 3.370 | 0.065 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 1.595 | 0.224 | -1.371 | -86.0% | 3.126 | 0.261 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.009 | 0.009 | -0.000 | -1.4% | 0.020 | 0.020 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.006 | +0.000 | +6.8% | 0.009 | 0.029 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 3.510 | 0.077 | -3.433 | -97.8% | 3.704 | 0.102 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 3.243 | 3.542 | +0.299 | +9.2% | 3.431 | 7.145 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 6.905 | 6.615 | -0.290 | -4.2% | 8.225 | 6.870 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 10.799 | 4.275 | -6.524 | -60.4% | 10.934 | 4.431 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 10.591 | 4.101 | -6.490 | -61.3% | 12.737 | 4.248 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 10.606 | 4.336 | -6.271 | -59.1% | 10.641 | 4.366 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 14.223 | 8.682 | -5.541 | -39.0% | 18.029 | 10.898 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 6.568 | 6.913 | +0.344 | +5.2% | 6.817 | 7.157 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 5.113 | 5.315 | +0.202 | +3.9% | 5.404 | 5.653 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 40.261 | 40.568 | +0.306 | +0.8% | 44.653 | 46.023 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.501 | 0.630 | +0.129 | +25.8% | 0.516 | 0.642 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.865 | 1.857 | -0.008 | -0.4% | 1.951 | 1.931 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 5.058 | 5.256 | +0.198 | +3.9% | 5.851 | 7.043 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 3.905 | 4.867 | +0.962 | +24.6% | 4.039 | 4.971 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.552 | 0.589 | +0.037 | +6.7% | 0.686 | 0.633 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 10.307 | 1.353 | -8.954 | -86.9% | 11.337 | 1.532 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 2.883 | 3.177 | +0.294 | +10.2% | 3.968 | 4.194 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 6.077 | 6.652 | +0.575 | +9.5% | 6.210 | 7.673 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 2.906 | 2.945 | +0.039 | +1.4% | 2.959 | 2.996 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 3.667 | 3.879 | +0.212 | +5.8% | 3.704 | 3.950 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 3.744 | 4.014 | +0.270 | +7.2% | 5.061 | 4.072 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 3.870 | 4.134 | +0.264 | +6.8% | 3.937 | 5.572 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 8.181 | 8.692 | +0.511 | +6.2% | 8.213 | 8.753 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.067 | 0.066 | -0.001 | -1.3% | 0.090 | 0.084 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.055 | 0.055 | +0.001 | +1.2% | 0.078 | 0.083 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.085 | 0.085 | +0.001 | +0.8% | 0.111 | 0.108 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.573 | 0.614 | +0.041 | +7.2% | 0.732 | 0.736 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.212 | 0.237 | +0.025 | +11.9% | 0.285 | 0.307 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.273 | 0.268 | -0.006 | -2.0% | 0.307 | 0.303 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.459 | 0.533 | +0.074 | +16.0% | 0.525 | 0.610 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.956 | 0.853 | -0.103 | -10.8% | 1.016 | 0.922 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.029 | 0.029 | +0.000 | +1.5% | 0.047 | 0.042 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.031 | 0.032 | +0.001 | +3.7% | 0.043 | 0.051 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 6.087 | 6.487 | +0.400 | +6.6% | 6.977 | 6.816 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.027 | 0.028 | +0.000 | +0.9% | 0.051 | 0.041 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 31.860 | 9.923 | -21.937 | -68.9% | 35.082 | 10.825 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.036 | 0.035 | -0.001 | -3.1% | 0.056 | 0.069 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.023 | 0.019 | -0.004 | -17.2% | 0.065 | 0.057 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.030 | 0.026 | -0.003 | -11.4% | 0.043 | 0.049 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 2.682 | 2.958 | +0.277 | +10.3% | 2.993 | 3.140 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 8.199 | 8.798 | +0.598 | +7.3% | 8.414 | 8.875 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.024 | 0.020 | -0.004 | -15.3% | 0.042 | 0.031 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | -0.000 | -3.9% | 0.011 | 0.022 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.126 | 0.054 | -0.072 | -57.3% | 0.159 | 0.090 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.040 | 0.039 | -0.000 | -0.8% | 0.055 | 0.064 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.273 | 0.130 | -0.143 | -52.3% | 0.328 | 0.161 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.054 | 0.064 | +0.010 | +18.4% | 0.075 | 0.091 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.914 | 6.944 | +0.030 | +0.4% | 7.291 | 7.299 | `PASS` -> `PASS` |

