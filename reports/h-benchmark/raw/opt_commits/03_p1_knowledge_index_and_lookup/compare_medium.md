# Aria H-Benchmark Comparison (`50ca4915a064ae6b47c52970953cfa0ef8d6304c` vs `3d65b39+P1`, tier `medium`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 879.970 | 318.811 | -561.159 | -63.8% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 29.476 | 29.284 | -0.192 | -0.7% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 1.998 | 2.058 | +0.061 | +3.0% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 2.534 | 1.833 | -0.700 | -27.6% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 6.773 | 6.570 | -0.203 | -3.0% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 7.653 | 7.761 | +0.108 | +1.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 1.741 | 0.802 | -0.939 | -53.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.112 | 0.165 | +0.053 | +46.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.240 | 0.247 | +0.006 | +2.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.112 | 0.108 | -0.004 | -3.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.108 | 0.115 | +0.007 | +6.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.236 | 0.270 | +0.033 | +14.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 1.289 | 0.863 | -0.426 | -33.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 19.829 | 0.155 | -19.674 | -99.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 4.930 | 0.246 | -4.684 | -95.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 6.075 | 0.455 | -5.620 | -92.5% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.211 | 0.226 | +0.015 | +6.9% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.024 | 0.034 | +0.010 | +41.2% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 4.452 | 1.541 | -2.911 | -65.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 20.406 | 19.575 | -0.832 | -4.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 7.581 | 7.234 | -0.348 | -4.6% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 11.894 | 4.335 | -7.559 | -63.6% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 11.406 | 3.706 | -7.700 | -67.5% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 11.130 | 3.137 | -7.993 | -71.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 12.404 | 5.720 | -6.684 | -53.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 7.616 | 7.111 | -0.506 | -6.6% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 4.499 | 4.648 | +0.149 | +3.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 3.218 | 3.364 | +0.145 | +4.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 11.242 | 6.411 | -4.831 | -43.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 3.139 | 4.025 | +0.886 | +28.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 5.832 | 6.029 | +0.197 | +3.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 2.654 | 2.937 | +0.283 | +10.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 2.776 | 3.476 | +0.700 | +25.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 2.479 | 2.504 | +0.025 | +1.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 2.660 | 2.612 | -0.048 | -1.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 3.930 | 3.727 | -0.202 | -5.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.637 | 0.632 | -0.005 | -0.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.416 | 0.445 | +0.028 | +6.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.539 | 0.518 | -0.020 | -3.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 1.818 | 1.913 | +0.094 | +5.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.680 | 0.818 | +0.138 | +20.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.689 | 0.806 | +0.117 | +16.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.829 | 1.029 | +0.200 | +24.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 1.869 | 1.977 | +0.109 | +5.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.108 | 0.109 | +0.000 | +0.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.120 | 0.121 | +0.000 | +0.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 4.535 | 5.382 | +0.846 | +18.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 3.944 | 4.009 | +0.065 | +1.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 76.774 | 44.816 | -31.958 | -41.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.847 | 1.781 | -0.065 | -3.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.465 | 0.254 | -0.210 | -45.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.830 | 0.949 | +0.119 | +14.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 3.080 | 4.387 | +1.306 | +42.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 3.877 | 4.880 | +1.003 | +25.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 2.026 | 2.076 | +0.050 | +2.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.055 | 0.049 | -0.006 | -11.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.608 | 1.177 | -0.431 | -26.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.389 | 0.383 | -0.006 | -1.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.792 | 0.546 | -0.246 | -31.0% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.239 | 0.248 | +0.009 | +3.8% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 63.802 | 66.247 | +2.446 | +3.8% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 725.992 | 172.857 | -553.134 | -76.2% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 615.078 | 145.058 | -470.020 | -76.4% | 679.461 | 161.928 | `PASS` -> `PASS` |
| `reload_index` | 605.850 | 144.064 | -461.786 | -76.2% | 621.224 | 150.348 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.124 | 0.011 | -0.113 | -90.8% | 0.151 | 0.023 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.004 | 0.006 | +0.002 | +53.1% | 0.021 | 0.016 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.005 | 0.007 | +0.002 | +32.2% | 0.020 | 0.022 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.007 | 0.007 | +0.000 | +6.6% | 0.008 | 0.013 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.010 | 0.010 | -0.000 | -1.6% | 0.024 | 0.022 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.034 | 0.033 | -0.001 | -3.4% | 0.056 | 0.057 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.111 | 0.027 | -0.084 | -75.3% | 0.164 | 0.042 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 5.905 | 0.014 | -5.891 | -99.8% | 6.414 | 0.040 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 2.759 | 0.021 | -2.738 | -99.2% | 2.822 | 0.042 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 1.195 | 0.051 | -1.144 | -95.7% | 1.409 | 0.182 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.008 | 0.008 | -0.001 | -6.6% | 0.014 | 0.018 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.005 | -0.000 | -2.4% | 0.006 | 0.017 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 3.178 | 0.064 | -3.115 | -98.0% | 3.852 | 0.111 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 1.531 | 1.623 | +0.093 | +6.0% | 1.678 | 1.791 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 1.701 | 1.747 | +0.046 | +2.7% | 1.825 | 1.866 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 7.418 | 1.385 | -6.033 | -81.3% | 9.305 | 1.489 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 7.053 | 1.382 | -5.671 | -80.4% | 10.784 | 1.472 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 7.020 | 1.433 | -5.587 | -79.6% | 7.118 | 1.517 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 8.065 | 2.592 | -5.473 | -67.9% | 8.462 | 3.061 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 1.708 | 1.848 | +0.140 | +8.2% | 1.805 | 2.017 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 1.378 | 2.290 | +0.912 | +66.2% | 2.469 | 2.748 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 2.510 | 2.462 | -0.049 | -1.9% | 2.721 | 2.745 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.108 | 0.145 | +0.036 | +33.3% | 0.128 | 0.162 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.578 | 0.592 | +0.013 | +2.3% | 0.642 | 0.674 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 1.080 | 1.078 | -0.001 | -0.1% | 1.103 | 1.144 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 1.133 | 1.180 | +0.047 | +4.1% | 1.373 | 1.425 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.303 | 0.293 | -0.010 | -3.3% | 0.399 | 0.374 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 2.737 | 0.552 | -2.185 | -79.8% | 3.408 | 0.632 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.752 | 0.791 | +0.039 | +5.2% | 0.780 | 1.010 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 1.528 | 1.611 | +0.083 | +5.4% | 1.630 | 1.655 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.709 | 0.789 | +0.080 | +11.3% | 0.731 | 1.595 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.907 | 0.973 | +0.066 | +7.3% | 0.957 | 1.005 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.928 | 1.022 | +0.094 | +10.1% | 0.950 | 1.049 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 1.015 | 1.083 | +0.068 | +6.7% | 1.047 | 1.119 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 2.354 | 2.662 | +0.307 | +13.0% | 2.377 | 2.729 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.060 | 0.062 | +0.001 | +2.0% | 0.084 | 0.080 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.052 | 0.053 | +0.001 | +2.6% | 0.074 | 0.068 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.069 | 0.072 | +0.004 | +5.1% | 0.107 | 0.109 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.338 | 0.349 | +0.011 | +3.1% | 0.463 | 0.456 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.187 | 0.207 | +0.020 | +10.6% | 0.237 | 0.234 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.252 | 0.274 | +0.022 | +8.7% | 0.280 | 0.308 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.244 | 0.277 | +0.033 | +13.5% | 0.291 | 0.341 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.397 | 0.356 | -0.041 | -10.3% | 0.550 | 0.528 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.027 | 0.029 | +0.002 | +5.7% | 0.041 | 0.042 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.029 | 0.031 | +0.003 | +9.0% | 0.037 | 0.038 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 1.483 | 1.591 | +0.108 | +7.3% | 1.557 | 1.632 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.027 | 0.026 | -0.000 | -1.5% | 0.043 | 0.034 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 22.309 | 5.051 | -17.258 | -77.4% | 24.379 | 6.189 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.036 | 0.036 | -0.000 | -0.2% | 0.060 | 0.059 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.019 | 0.017 | -0.002 | -11.2% | 0.037 | 0.036 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.030 | 0.031 | +0.001 | +2.6% | 0.060 | 0.065 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.666 | 0.710 | +0.044 | +6.6% | 0.723 | 0.739 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 2.173 | 2.441 | +0.268 | +12.3% | 2.191 | 2.469 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.021 | 0.018 | -0.003 | -12.2% | 0.034 | 0.040 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | -0.000 | -4.1% | 0.003 | 0.003 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.071 | 0.043 | -0.028 | -39.8% | 0.093 | 0.060 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.036 | 0.036 | +0.001 | +1.8% | 0.064 | 0.068 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.154 | 0.113 | -0.041 | -26.8% | 0.226 | 0.191 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.043 | 0.045 | +0.002 | +5.5% | 0.056 | 0.061 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.963 | 6.907 | -0.056 | -0.8% | 7.086 | 7.008 | `PASS` -> `PASS` |

