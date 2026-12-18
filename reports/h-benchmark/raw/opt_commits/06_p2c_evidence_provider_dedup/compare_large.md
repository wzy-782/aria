# Aria H-Benchmark Comparison (`50ca4915a064ae6b47c52970953cfa0ef8d6304c` vs `86eaee7+P2c`, tier `large`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 2019.493 | 710.518 | -1308.976 | -64.8% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 112.989 | 27.328 | -85.661 | -75.8% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 5.822 | 0.679 | -5.143 | -88.3% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 6.463 | 1.528 | -4.935 | -76.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 15.567 | 0.492 | -15.075 | -96.8% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 21.007 | 0.591 | -20.416 | -97.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 2.255 | 0.877 | -1.378 | -61.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.118 | 0.160 | +0.042 | +35.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.234 | 0.262 | +0.028 | +12.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.111 | 0.122 | +0.011 | +10.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.101 | 0.103 | +0.002 | +1.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.252 | 0.259 | +0.007 | +2.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 1.671 | 1.087 | -0.584 | -34.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 32.629 | 0.317 | -32.312 | -99.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 5.204 | 0.767 | -4.437 | -85.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 11.320 | 0.517 | -10.803 | -95.4% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.195 | 0.385 | +0.190 | +97.2% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.026 | 0.044 | +0.019 | +73.7% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 4.663 | 1.652 | -3.011 | -64.6% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 27.001 | 17.015 | -9.986 | -37.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 19.340 | 1.322 | -18.018 | -93.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 19.575 | 1.965 | -17.610 | -90.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 17.572 | 1.710 | -15.862 | -90.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 16.105 | 1.651 | -14.454 | -89.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 18.261 | 1.158 | -17.103 | -93.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 12.814 | 3.697 | -9.116 | -71.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 13.056 | 0.385 | -12.671 | -97.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 4.860 | 3.051 | -1.809 | -37.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 23.276 | 8.758 | -14.518 | -62.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 9.098 | 0.441 | -8.657 | -95.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 14.818 | 0.436 | -14.382 | -97.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 6.215 | 0.281 | -5.934 | -95.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 6.811 | 0.319 | -6.492 | -95.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 6.746 | 0.261 | -6.485 | -96.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 6.845 | 0.285 | -6.560 | -95.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 11.299 | 0.530 | -10.769 | -95.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.745 | 0.621 | -0.123 | -16.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.409 | 0.372 | -0.038 | -9.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.536 | 0.491 | -0.045 | -8.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 2.374 | 1.802 | -0.572 | -24.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.730 | 0.928 | +0.197 | +27.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.709 | 0.839 | +0.130 | +18.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 1.434 | 0.788 | -0.646 | -45.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 3.860 | 3.791 | -0.070 | -1.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.109 | 0.111 | +0.002 | +2.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.117 | 0.114 | -0.004 | -3.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 11.564 | 0.416 | -11.148 | -96.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 4.164 | 3.852 | -0.312 | -7.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 78.306 | 40.408 | -37.898 | -48.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.840 | 1.938 | +0.098 | +5.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.244 | 0.260 | +0.016 | +6.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.939 | 0.973 | +0.034 | +3.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 11.824 | 1.401 | -10.423 | -88.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 12.880 | 0.835 | -12.045 | -93.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 1.986 | 2.012 | +0.026 | +1.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.063 | 0.054 | -0.009 | -14.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.858 | 1.360 | -0.498 | -26.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.418 | 0.391 | -0.027 | -6.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 1.038 | 0.697 | -0.341 | -32.8% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.271 | 0.298 | +0.027 | +9.9% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 66.267 | 66.102 | -0.165 | -0.2% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 1682.116 | 395.626 | -1286.490 | -76.5% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 1510.663 | 360.830 | -1149.833 | -76.1% | 1529.803 | 457.769 | `PASS` -> `PASS` |
| `reload_index` | 1512.256 | 323.374 | -1188.882 | -78.6% | 1530.749 | 340.077 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.200 | 0.012 | -0.189 | -94.2% | 0.348 | 0.024 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.004 | 0.007 | +0.003 | +71.6% | 0.016 | 0.022 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.006 | 0.013 | +0.008 | +132.1% | 0.031 | 0.031 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.009 | 0.021 | +0.013 | +139.3% | 0.023 | 0.035 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.010 | 0.010 | -0.000 | -0.6% | 0.011 | 0.019 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.036 | 0.034 | -0.002 | -5.4% | 0.049 | 0.050 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.242 | 0.036 | -0.206 | -85.2% | 0.295 | 0.054 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 12.579 | 0.050 | -12.530 | -99.6% | 13.004 | 0.114 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 3.137 | 0.048 | -3.089 | -98.5% | 3.370 | 0.061 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 1.595 | 0.225 | -1.370 | -85.9% | 3.126 | 0.246 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.009 | 0.009 | -0.000 | -1.6% | 0.020 | 0.022 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.006 | +0.000 | +5.4% | 0.009 | 0.017 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 3.510 | 0.066 | -3.445 | -98.1% | 3.704 | 0.083 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 3.243 | 0.230 | -3.014 | -92.9% | 3.431 | 0.378 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 6.905 | 0.229 | -6.676 | -96.7% | 8.225 | 0.378 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 10.799 | 0.413 | -10.386 | -96.2% | 10.934 | 0.502 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 10.591 | 0.278 | -10.312 | -97.4% | 12.737 | 0.344 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 10.606 | 0.290 | -10.316 | -97.3% | 10.641 | 0.363 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 14.223 | 0.367 | -13.856 | -97.4% | 18.029 | 0.481 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 6.568 | 0.378 | -6.191 | -94.2% | 6.817 | 0.524 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 5.113 | 0.133 | -4.980 | -97.4% | 5.404 | 0.209 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 40.261 | 0.952 | -39.309 | -97.6% | 44.653 | 1.397 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.501 | 0.009 | -0.492 | -98.2% | 0.516 | 0.023 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.865 | 0.043 | -1.822 | -97.7% | 1.951 | 0.102 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 5.058 | 0.137 | -4.921 | -97.3% | 5.851 | 0.172 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 3.905 | 0.007 | -3.898 | -99.8% | 4.039 | 0.019 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.552 | 0.536 | -0.017 | -3.0% | 0.686 | 0.776 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 10.307 | 0.969 | -9.338 | -90.6% | 11.337 | 1.063 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 2.883 | 0.108 | -2.775 | -96.3% | 3.968 | 0.138 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 6.077 | 0.125 | -5.952 | -97.9% | 6.210 | 0.177 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 2.906 | 0.073 | -2.833 | -97.5% | 2.959 | 0.096 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 3.667 | 0.060 | -3.607 | -98.4% | 3.704 | 0.090 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 3.744 | 0.062 | -3.683 | -98.3% | 5.061 | 0.088 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 3.870 | 0.068 | -3.802 | -98.2% | 3.937 | 0.086 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 8.181 | 0.128 | -8.053 | -98.4% | 8.213 | 0.185 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.067 | 0.065 | -0.001 | -2.2% | 0.090 | 0.099 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.055 | 0.054 | -0.001 | -1.7% | 0.078 | 0.070 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.085 | 0.087 | +0.002 | +2.2% | 0.111 | 0.116 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.573 | 0.300 | -0.273 | -47.6% | 0.732 | 0.389 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.212 | 0.232 | +0.020 | +9.5% | 0.285 | 0.293 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.273 | 0.280 | +0.007 | +2.5% | 0.307 | 0.309 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.459 | 0.211 | -0.248 | -54.0% | 0.525 | 0.277 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.956 | 0.882 | -0.074 | -7.7% | 1.016 | 0.936 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.029 | 0.027 | -0.002 | -5.5% | 0.047 | 0.033 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.031 | 0.030 | -0.001 | -3.8% | 0.043 | 0.035 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 6.087 | 0.097 | -5.990 | -98.4% | 6.977 | 0.124 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.027 | 0.027 | -0.001 | -2.8% | 0.051 | 0.040 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 31.860 | 5.201 | -26.659 | -83.7% | 35.082 | 6.177 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.036 | 0.035 | -0.001 | -2.7% | 0.056 | 0.052 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.023 | 0.022 | -0.001 | -3.8% | 0.065 | 0.063 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.030 | 0.028 | -0.002 | -5.1% | 0.043 | 0.042 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 2.682 | 0.082 | -2.599 | -96.9% | 2.993 | 0.121 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 8.199 | 0.201 | -7.999 | -97.6% | 8.414 | 0.254 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.024 | 0.025 | +0.001 | +5.2% | 0.042 | 0.048 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | -0.000 | -19.1% | 0.011 | 0.003 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.126 | 0.058 | -0.068 | -53.7% | 0.159 | 0.075 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.040 | 0.041 | +0.001 | +3.7% | 0.055 | 0.061 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.273 | 0.148 | -0.125 | -45.9% | 0.328 | 0.187 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.054 | 0.054 | -0.000 | -0.6% | 0.075 | 0.074 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.914 | 6.928 | +0.013 | +0.2% | 7.291 | 7.238 | `PASS` -> `PASS` |

