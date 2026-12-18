# Aria H-Benchmark Comparison (`50ca4915a064ae6b47c52970953cfa0ef8d6304c` vs `4eb345b+P2b`, tier `small`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 264.398 | 112.606 | -151.792 | -57.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 19.895 | 18.033 | -1.862 | -9.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.782 | 0.453 | -0.329 | -42.0% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.106 | 1.558 | +0.452 | +40.9% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 2.173 | 0.336 | -1.836 | -84.5% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 3.547 | 0.483 | -3.064 | -86.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 1.381 | 0.904 | -0.477 | -34.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.120 | 0.157 | +0.036 | +30.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.267 | 0.272 | +0.005 | +2.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.106 | 0.156 | +0.050 | +46.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.120 | 0.114 | -0.006 | -4.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.276 | 0.294 | +0.018 | +6.6% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.937 | 0.914 | -0.023 | -2.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 15.076 | 0.062 | -15.013 | -99.6% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 5.460 | 0.123 | -5.337 | -97.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 2.035 | 0.283 | -1.752 | -86.1% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.259 | 0.232 | -0.026 | -10.2% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.027 | 0.038 | +0.011 | +42.6% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 4.923 | 1.641 | -3.282 | -66.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 17.956 | 16.693 | -1.263 | -7.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 4.251 | 1.404 | -2.847 | -67.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 11.749 | 1.968 | -9.781 | -83.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 11.144 | 1.792 | -9.352 | -83.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 10.814 | 1.235 | -9.579 | -88.6% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 11.108 | 1.403 | -9.705 | -87.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 4.945 | 2.177 | -2.768 | -56.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 1.861 | 0.459 | -1.402 | -75.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 3.573 | 2.884 | -0.689 | -19.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 5.833 | 2.354 | -3.479 | -59.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 1.383 | 0.404 | -0.979 | -70.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 2.222 | 0.484 | -1.738 | -78.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 1.259 | 0.298 | -0.961 | -76.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 1.333 | 0.349 | -0.984 | -73.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 1.266 | 0.293 | -0.973 | -76.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 1.041 | 0.284 | -0.757 | -72.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 1.826 | 0.734 | -1.092 | -59.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.848 | 0.620 | -0.228 | -26.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.594 | 0.386 | -0.208 | -35.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.673 | 0.476 | -0.197 | -29.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 2.146 | 1.542 | -0.604 | -28.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.765 | 0.920 | +0.155 | +20.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.700 | 0.887 | +0.186 | +26.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.796 | 0.818 | +0.022 | +2.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.710 | 1.028 | +0.318 | +44.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.107 | 0.104 | -0.003 | -2.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.118 | 0.116 | -0.002 | -1.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 2.252 | 0.528 | -1.724 | -76.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 4.402 | 3.998 | -0.405 | -9.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 76.229 | 39.733 | -36.496 | -47.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.961 | 1.921 | -0.041 | -2.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.252 | 0.256 | +0.004 | +1.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.817 | 0.966 | +0.149 | +18.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 1.985 | 1.271 | -0.714 | -36.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 2.535 | 1.059 | -1.476 | -58.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 2.048 | 1.956 | -0.092 | -4.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.060 | 0.053 | -0.007 | -12.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.716 | 1.312 | -0.404 | -23.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.444 | 0.411 | -0.033 | -7.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.710 | 0.608 | -0.103 | -14.4% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.230 | 0.233 | +0.004 | +1.6% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 66.637 | 65.419 | -1.219 | -1.8% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 176.224 | 65.307 | -110.917 | -62.9% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 141.859 | 26.079 | -115.780 | -81.6% | 163.155 | 32.364 | `PASS` -> `PASS` |
| `reload_index` | 124.989 | 22.961 | -102.028 | -81.6% | 141.133 | 24.775 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.037 | 0.009 | -0.027 | -74.2% | 0.060 | 0.021 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.004 | 0.005 | +0.002 | +41.9% | 0.024 | 0.024 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.004 | 0.005 | +0.001 | +17.3% | 0.006 | 0.019 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.007 | 0.007 | +0.000 | +4.6% | 0.030 | 0.020 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.009 | 0.009 | -0.000 | -2.5% | 0.010 | 0.010 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.035 | 0.034 | -0.001 | -3.7% | 0.039 | 0.037 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.040 | 0.019 | -0.021 | -52.5% | 0.079 | 0.036 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 3.870 | 0.004 | -3.866 | -99.9% | 4.100 | 0.014 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 2.828 | 0.007 | -2.821 | -99.7% | 2.863 | 0.008 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.363 | 0.050 | -0.313 | -86.4% | 0.438 | 0.064 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.008 | 0.007 | -0.002 | -19.0% | 0.011 | 0.020 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.005 | -0.001 | -9.9% | 0.011 | 0.008 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 2.970 | 0.063 | -2.907 | -97.9% | 3.432 | 0.137 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 0.538 | 0.219 | -0.320 | -59.4% | 0.708 | 0.393 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 0.548 | 0.196 | -0.352 | -64.3% | 0.730 | 0.357 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 6.479 | 0.448 | -6.031 | -93.1% | 6.570 | 0.463 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 6.413 | 0.454 | -5.959 | -92.9% | 6.750 | 0.481 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 6.430 | 0.460 | -5.970 | -92.8% | 6.607 | 0.479 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 6.746 | 0.675 | -6.071 | -90.0% | 7.354 | 1.035 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 0.503 | 0.209 | -0.294 | -58.5% | 0.576 | 0.271 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 0.594 | 0.115 | -0.480 | -80.7% | 0.679 | 0.136 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 0.301 | 0.173 | -0.128 | -42.4% | 0.399 | 0.350 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.034 | 0.010 | -0.024 | -70.9% | 0.048 | 0.021 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.349 | 0.095 | -0.253 | -72.6% | 0.368 | 0.127 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 0.230 | 0.042 | -0.188 | -81.6% | 0.313 | 0.092 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 0.269 | 0.013 | -0.256 | -95.1% | 0.541 | 0.028 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.266 | 0.474 | +0.208 | +78.4% | 0.369 | 0.592 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 0.714 | 0.243 | -0.471 | -66.0% | 0.878 | 0.361 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.288 | 0.107 | -0.181 | -62.8% | 0.331 | 0.131 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 0.499 | 0.134 | -0.366 | -73.2% | 0.517 | 0.167 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.242 | 0.075 | -0.166 | -68.9% | 0.287 | 0.096 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.260 | 0.058 | -0.202 | -77.7% | 0.329 | 0.084 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.253 | 0.061 | -0.192 | -76.0% | 0.283 | 0.077 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 0.308 | 0.070 | -0.238 | -77.4% | 0.329 | 0.096 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 0.887 | 0.286 | -0.601 | -67.8% | 0.908 | 0.343 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.062 | 0.058 | -0.004 | -7.1% | 0.082 | 0.083 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.053 | 0.048 | -0.004 | -8.0% | 0.076 | 0.077 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.075 | 0.068 | -0.007 | -9.3% | 0.113 | 0.115 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.279 | 0.254 | -0.025 | -9.1% | 0.346 | 0.334 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.192 | 0.185 | -0.007 | -3.9% | 0.217 | 0.226 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.248 | 0.225 | -0.023 | -9.3% | 0.296 | 0.311 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.178 | 0.169 | -0.009 | -4.8% | 0.213 | 0.222 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.166 | 0.160 | -0.005 | -3.2% | 0.202 | 0.222 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.026 | 0.026 | -0.000 | -1.0% | 0.034 | 0.047 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.027 | 0.026 | -0.001 | -3.8% | 0.043 | 0.038 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 0.388 | 0.094 | -0.294 | -75.7% | 0.465 | 0.119 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.026 | 0.027 | +0.001 | +2.5% | 0.060 | 0.058 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 21.300 | 4.050 | -17.250 | -81.0% | 24.392 | 4.810 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.037 | 0.032 | -0.005 | -13.3% | 0.070 | 0.066 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.018 | 0.019 | +0.000 | +1.9% | 0.039 | 0.037 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.024 | 0.022 | -0.002 | -8.5% | 0.036 | 0.040 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.199 | 0.057 | -0.142 | -71.2% | 0.229 | 0.075 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 1.099 | 0.258 | -0.841 | -76.5% | 1.137 | 0.280 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.021 | 0.020 | -0.001 | -6.1% | 0.036 | 0.037 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | -0.000 | -3.1% | 0.004 | 0.004 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.049 | 0.045 | -0.004 | -8.8% | 0.066 | 0.067 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.034 | 0.036 | +0.002 | +6.0% | 0.052 | 0.072 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.111 | 0.118 | +0.008 | +6.8% | 0.175 | 0.179 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.048 | 0.047 | -0.001 | -2.2% | 0.065 | 0.059 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.940 | 6.960 | +0.020 | +0.3% | 7.767 | 7.979 | `PASS` -> `PASS` |

