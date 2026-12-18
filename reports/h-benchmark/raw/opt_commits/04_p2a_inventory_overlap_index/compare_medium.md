# Aria H-Benchmark Comparison (`50ca4915a064ae6b47c52970953cfa0ef8d6304c` vs `fdd9d6c+P2a`, tier `medium`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 879.970 | 311.359 | -568.612 | -64.6% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 29.476 | 20.612 | -8.864 | -30.1% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 1.998 | 2.023 | +0.025 | +1.2% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 2.534 | 1.660 | -0.874 | -34.5% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 6.773 | 6.354 | -0.418 | -6.2% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 7.653 | 7.695 | +0.041 | +0.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 1.741 | 0.775 | -0.966 | -55.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.112 | 0.149 | +0.037 | +33.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.240 | 0.279 | +0.039 | +16.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.112 | 0.123 | +0.011 | +9.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.108 | 0.116 | +0.008 | +7.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.236 | 0.243 | +0.007 | +3.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 1.289 | 0.974 | -0.315 | -24.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 19.829 | 0.153 | -19.677 | -99.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 4.930 | 0.248 | -4.681 | -95.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 6.075 | 1.058 | -5.017 | -82.6% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.211 | 0.223 | +0.011 | +5.4% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.024 | 0.031 | +0.007 | +31.2% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 4.452 | 1.557 | -2.894 | -65.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 20.406 | 20.134 | -0.273 | -1.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 7.581 | 7.118 | -0.463 | -6.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 11.894 | 4.268 | -7.626 | -64.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 11.406 | 3.809 | -7.598 | -66.6% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 11.130 | 3.174 | -7.956 | -71.5% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 12.404 | 5.697 | -6.707 | -54.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 7.616 | 5.996 | -1.621 | -21.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 4.499 | 4.758 | +0.259 | +5.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 3.218 | 2.954 | -0.265 | -8.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 11.242 | 5.577 | -5.664 | -50.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 3.139 | 2.826 | -0.312 | -10.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 5.832 | 4.500 | -1.332 | -22.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 2.654 | 1.996 | -0.658 | -24.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 2.776 | 2.611 | -0.164 | -5.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 2.479 | 2.323 | -0.157 | -6.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 2.660 | 2.346 | -0.314 | -11.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 3.930 | 3.726 | -0.203 | -5.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.637 | 0.586 | -0.051 | -8.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.416 | 0.352 | -0.064 | -15.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.539 | 0.436 | -0.102 | -19.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 1.818 | 1.680 | -0.138 | -7.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.680 | 0.837 | +0.157 | +23.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.689 | 0.860 | +0.171 | +24.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.829 | 1.034 | +0.205 | +24.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 1.869 | 2.035 | +0.166 | +8.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.108 | 0.110 | +0.002 | +1.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.120 | 0.122 | +0.002 | +1.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 4.535 | 4.201 | -0.335 | -7.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 3.944 | 3.999 | +0.054 | +1.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 76.774 | 44.276 | -32.498 | -42.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.847 | 1.763 | -0.083 | -4.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.465 | 0.248 | -0.216 | -46.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.830 | 0.934 | +0.104 | +12.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 3.080 | 4.285 | +1.204 | +39.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 3.877 | 4.498 | +0.621 | +16.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 2.026 | 2.080 | +0.054 | +2.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.055 | 0.051 | -0.005 | -8.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.608 | 1.220 | -0.389 | -24.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.389 | 0.393 | +0.004 | +1.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.792 | 0.569 | -0.223 | -28.2% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.239 | 0.258 | +0.019 | +8.1% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 63.802 | 64.922 | +1.120 | +1.8% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 725.992 | 173.871 | -552.120 | -76.1% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 615.078 | 151.056 | -464.022 | -75.4% | 679.461 | 173.039 | `PASS` -> `PASS` |
| `reload_index` | 605.850 | 141.165 | -464.685 | -76.7% | 621.224 | 156.416 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.124 | 0.011 | -0.113 | -91.0% | 0.151 | 0.026 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.004 | 0.006 | +0.002 | +50.2% | 0.021 | 0.016 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.005 | 0.006 | +0.001 | +15.2% | 0.020 | 0.036 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.007 | 0.007 | +0.000 | +6.0% | 0.008 | 0.020 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.010 | 0.010 | -0.000 | -3.2% | 0.024 | 0.037 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.034 | 0.033 | -0.001 | -3.5% | 0.056 | 0.057 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.111 | 0.028 | -0.083 | -74.8% | 0.164 | 0.046 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 5.905 | 0.012 | -5.893 | -99.8% | 6.414 | 0.039 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 2.759 | 0.022 | -2.737 | -99.2% | 2.822 | 0.062 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 1.195 | 0.047 | -1.148 | -96.1% | 1.409 | 0.056 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.008 | 0.008 | -0.001 | -7.4% | 0.014 | 0.017 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.005 | -0.000 | -4.7% | 0.006 | 0.020 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 3.178 | 0.063 | -3.115 | -98.0% | 3.852 | 0.089 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 1.531 | 1.257 | -0.274 | -17.9% | 1.678 | 1.728 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 1.701 | 1.702 | +0.001 | +0.0% | 1.825 | 1.848 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 7.418 | 1.334 | -6.085 | -82.0% | 9.305 | 1.379 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 7.053 | 1.366 | -5.686 | -80.6% | 10.784 | 1.464 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 7.020 | 1.397 | -5.623 | -80.1% | 7.118 | 1.517 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 8.065 | 2.495 | -5.570 | -69.1% | 8.462 | 2.801 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 1.708 | 2.199 | +0.491 | +28.7% | 1.805 | 2.430 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 1.378 | 2.562 | +1.184 | +85.9% | 2.469 | 2.809 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 2.510 | 0.350 | -2.161 | -86.1% | 2.721 | 0.602 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.108 | 0.119 | +0.010 | +9.5% | 0.128 | 0.152 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.578 | 0.529 | -0.049 | -8.5% | 0.642 | 0.587 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 1.080 | 1.100 | +0.021 | +1.9% | 1.103 | 1.367 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 1.133 | 1.188 | +0.055 | +4.9% | 1.373 | 1.450 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.303 | 0.523 | +0.220 | +72.5% | 0.399 | 0.594 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 2.737 | 0.526 | -2.211 | -80.8% | 3.408 | 0.663 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.752 | 0.737 | -0.015 | -2.0% | 0.780 | 0.768 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 1.528 | 1.559 | +0.031 | +2.0% | 1.630 | 1.614 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.709 | 0.689 | -0.020 | -2.9% | 0.731 | 0.750 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.907 | 0.939 | +0.033 | +3.6% | 0.957 | 1.040 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.928 | 0.977 | +0.049 | +5.3% | 0.950 | 1.006 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 1.015 | 1.688 | +0.673 | +66.3% | 1.047 | 3.111 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 2.354 | 2.829 | +0.474 | +20.2% | 2.377 | 3.189 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.060 | 0.061 | +0.000 | +0.7% | 0.084 | 0.084 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.052 | 0.051 | -0.001 | -1.5% | 0.074 | 0.068 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.069 | 0.071 | +0.002 | +3.3% | 0.107 | 0.120 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.338 | 0.315 | -0.023 | -6.8% | 0.463 | 0.444 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.187 | 0.206 | +0.019 | +10.0% | 0.237 | 0.235 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.252 | 0.248 | -0.004 | -1.4% | 0.280 | 0.332 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.244 | 0.235 | -0.008 | -3.4% | 0.291 | 0.284 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.397 | 0.356 | -0.041 | -10.3% | 0.550 | 0.544 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.027 | 0.028 | +0.001 | +4.4% | 0.041 | 0.038 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.029 | 0.030 | +0.002 | +5.6% | 0.037 | 0.037 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 1.483 | 1.537 | +0.054 | +3.6% | 1.557 | 1.771 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.027 | 0.027 | +0.000 | +0.7% | 0.043 | 0.035 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 22.309 | 5.306 | -17.003 | -76.2% | 24.379 | 7.756 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.036 | 0.041 | +0.005 | +13.4% | 0.060 | 0.061 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.019 | 0.022 | +0.003 | +14.5% | 0.037 | 0.035 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.030 | 0.038 | +0.008 | +27.6% | 0.060 | 0.072 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.666 | 0.655 | -0.011 | -1.6% | 0.723 | 0.716 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 2.173 | 2.348 | +0.175 | +8.1% | 2.191 | 2.388 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.021 | 0.018 | -0.003 | -13.9% | 0.034 | 0.033 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | +0.000 | +2.2% | 0.003 | 0.003 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.071 | 0.043 | -0.028 | -39.5% | 0.093 | 0.058 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.036 | 0.036 | -0.000 | -0.4% | 0.064 | 0.056 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.154 | 0.113 | -0.040 | -26.3% | 0.226 | 0.185 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.043 | 0.046 | +0.003 | +7.1% | 0.056 | 0.061 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.963 | 6.938 | -0.024 | -0.3% | 7.086 | 7.063 | `PASS` -> `PASS` |

