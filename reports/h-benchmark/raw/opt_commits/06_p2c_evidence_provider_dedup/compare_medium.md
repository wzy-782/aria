# Aria H-Benchmark Comparison (`50ca4915a064ae6b47c52970953cfa0ef8d6304c` vs `86eaee7+P2c`, tier `medium`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 879.970 | 322.752 | -557.219 | -63.3% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 29.476 | 20.740 | -8.736 | -29.6% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 1.998 | 0.387 | -1.611 | -80.6% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 2.534 | 1.487 | -1.046 | -41.3% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 6.773 | 0.375 | -6.397 | -94.5% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 7.653 | 0.497 | -7.157 | -93.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 1.741 | 0.814 | -0.927 | -53.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.112 | 0.145 | +0.033 | +29.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.240 | 0.262 | +0.022 | +9.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.112 | 0.131 | +0.019 | +16.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.108 | 0.115 | +0.007 | +6.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.236 | 0.321 | +0.085 | +35.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 1.289 | 0.986 | -0.303 | -23.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 19.829 | 0.173 | -19.656 | -99.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 4.930 | 0.252 | -4.678 | -94.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 6.075 | 0.471 | -5.604 | -92.2% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.211 | 0.369 | +0.157 | +74.4% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.024 | 0.053 | +0.029 | +123.9% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 4.452 | 1.612 | -2.839 | -63.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 20.406 | 16.601 | -3.806 | -18.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 7.581 | 1.307 | -6.274 | -82.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 11.894 | 1.985 | -9.909 | -83.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 11.406 | 1.676 | -9.730 | -85.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 11.130 | 1.731 | -9.400 | -84.5% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 12.404 | 1.147 | -11.258 | -90.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 7.616 | 2.339 | -5.277 | -69.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 4.499 | 0.398 | -4.101 | -91.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 3.218 | 2.987 | -0.231 | -7.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 11.242 | 5.427 | -5.814 | -51.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 3.139 | 0.411 | -2.728 | -86.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 5.832 | 0.418 | -5.414 | -92.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 2.654 | 0.286 | -2.367 | -89.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 2.776 | 0.301 | -2.474 | -89.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 2.479 | 0.281 | -2.198 | -88.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 2.660 | 0.406 | -2.254 | -84.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 3.930 | 0.574 | -3.355 | -85.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.637 | 0.628 | -0.009 | -1.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.416 | 0.380 | -0.036 | -8.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.539 | 0.470 | -0.069 | -12.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 1.818 | 1.488 | -0.330 | -18.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.680 | 0.865 | +0.185 | +27.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.689 | 0.835 | +0.145 | +21.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.829 | 0.740 | -0.089 | -10.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 1.869 | 2.050 | +0.181 | +9.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.108 | 0.101 | -0.007 | -6.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.120 | 0.109 | -0.011 | -9.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 4.535 | 0.400 | -4.136 | -91.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 3.944 | 3.843 | -0.101 | -2.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 76.774 | 40.605 | -36.169 | -47.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.847 | 2.103 | +0.256 | +13.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.465 | 0.246 | -0.218 | -47.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.830 | 0.936 | +0.106 | +12.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 3.080 | 1.230 | -1.850 | -60.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 3.877 | 0.865 | -3.012 | -77.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 2.026 | 2.008 | -0.018 | -0.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.055 | 0.051 | -0.005 | -8.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.608 | 1.245 | -0.364 | -22.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.389 | 0.395 | +0.006 | +1.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.792 | 0.576 | -0.216 | -27.3% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.239 | 0.274 | +0.036 | +15.0% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 63.802 | 62.917 | -0.885 | -1.4% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 725.992 | 169.519 | -556.472 | -76.6% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 615.078 | 142.964 | -472.114 | -76.8% | 679.461 | 176.895 | `PASS` -> `PASS` |
| `reload_index` | 605.850 | 140.565 | -465.285 | -76.8% | 621.224 | 142.697 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.124 | 0.011 | -0.113 | -91.1% | 0.151 | 0.022 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.004 | 0.006 | +0.002 | +54.6% | 0.021 | 0.018 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.005 | 0.006 | +0.001 | +9.9% | 0.020 | 0.044 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.007 | 0.007 | +0.000 | +6.2% | 0.008 | 0.014 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.010 | 0.010 | -0.000 | -1.4% | 0.024 | 0.023 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.034 | 0.032 | -0.001 | -4.0% | 0.056 | 0.061 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.111 | 0.027 | -0.084 | -75.9% | 0.164 | 0.050 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 5.905 | 0.021 | -5.884 | -99.6% | 6.414 | 0.040 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 2.759 | 0.022 | -2.736 | -99.2% | 2.822 | 0.043 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 1.195 | 0.047 | -1.148 | -96.1% | 1.409 | 0.107 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.008 | 0.007 | -0.001 | -11.8% | 0.014 | 0.014 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.005 | -0.000 | -7.4% | 0.006 | 0.010 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 3.178 | 0.063 | -3.115 | -98.0% | 3.852 | 0.119 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 1.531 | 0.229 | -1.302 | -85.0% | 1.678 | 0.400 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 1.701 | 0.187 | -1.514 | -89.0% | 1.825 | 0.296 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 7.418 | 0.294 | -7.124 | -96.0% | 9.305 | 0.489 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 7.053 | 0.274 | -6.779 | -96.1% | 10.784 | 0.450 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 7.020 | 0.472 | -6.548 | -93.3% | 7.118 | 0.505 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 8.065 | 0.565 | -7.500 | -93.0% | 8.462 | 0.731 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 1.708 | 0.303 | -1.405 | -82.2% | 1.805 | 0.454 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 1.378 | 0.119 | -1.259 | -91.3% | 2.469 | 0.182 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 2.510 | 0.384 | -2.126 | -84.7% | 2.721 | 0.512 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.108 | 0.009 | -0.100 | -91.9% | 0.128 | 0.017 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.578 | 0.044 | -0.534 | -92.3% | 0.642 | 0.090 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 1.080 | 0.048 | -1.032 | -95.5% | 1.103 | 0.167 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 1.133 | 0.007 | -1.126 | -99.4% | 1.373 | 0.020 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.303 | 0.481 | +0.177 | +58.4% | 0.399 | 0.556 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 2.737 | 0.482 | -2.255 | -82.4% | 3.408 | 0.616 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.752 | 0.096 | -0.656 | -87.3% | 0.780 | 0.112 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 1.528 | 0.115 | -1.413 | -92.4% | 1.630 | 0.144 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.709 | 0.074 | -0.635 | -89.5% | 0.731 | 0.100 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.907 | 0.069 | -0.837 | -92.4% | 0.957 | 0.094 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.928 | 0.078 | -0.850 | -91.6% | 0.950 | 0.100 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 1.015 | 0.103 | -0.912 | -89.8% | 1.047 | 0.126 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 2.354 | 0.167 | -2.187 | -92.9% | 2.377 | 0.189 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.060 | 0.061 | +0.001 | +1.2% | 0.084 | 0.080 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.052 | 0.050 | -0.002 | -4.3% | 0.074 | 0.066 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.069 | 0.070 | +0.001 | +1.5% | 0.107 | 0.106 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.338 | 0.278 | -0.060 | -17.7% | 0.463 | 0.404 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.187 | 0.204 | +0.017 | +9.0% | 0.237 | 0.236 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.252 | 0.275 | +0.023 | +9.2% | 0.280 | 0.342 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.244 | 0.194 | -0.050 | -20.6% | 0.291 | 0.222 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.397 | 0.358 | -0.039 | -9.7% | 0.550 | 0.672 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.027 | 0.026 | -0.002 | -5.9% | 0.041 | 0.031 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.029 | 0.028 | -0.001 | -2.9% | 0.037 | 0.041 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 1.483 | 0.087 | -1.396 | -94.1% | 1.557 | 0.112 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.027 | 0.026 | -0.001 | -2.8% | 0.043 | 0.039 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 22.309 | 3.907 | -18.402 | -82.5% | 24.379 | 4.841 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.036 | 0.035 | -0.001 | -4.1% | 0.060 | 0.054 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.019 | 0.015 | -0.004 | -22.1% | 0.037 | 0.031 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.030 | 0.028 | -0.002 | -6.5% | 0.060 | 0.056 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.666 | 0.059 | -0.608 | -91.2% | 0.723 | 0.079 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 2.173 | 0.114 | -2.059 | -94.8% | 2.191 | 0.131 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.021 | 0.019 | -0.001 | -6.7% | 0.034 | 0.049 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | +0.000 | +0.6% | 0.003 | 0.004 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.071 | 0.047 | -0.024 | -33.3% | 0.093 | 0.066 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.036 | 0.036 | +0.001 | +1.5% | 0.064 | 0.064 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.154 | 0.126 | -0.028 | -18.0% | 0.226 | 0.200 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.043 | 0.044 | +0.001 | +2.9% | 0.056 | 0.055 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.963 | 6.934 | -0.029 | -0.4% | 7.086 | 7.074 | `PASS` -> `PASS` |

