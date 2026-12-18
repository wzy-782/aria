# Aria H-Benchmark Comparison (`50ca4915a064ae6b47c52970953cfa0ef8d6304c` vs `4eb345b+P2b`, tier `medium`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 879.970 | 321.153 | -558.818 | -63.5% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 29.476 | 21.043 | -8.433 | -28.6% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 1.998 | 0.397 | -1.601 | -80.1% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 2.534 | 1.495 | -1.038 | -41.0% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 6.773 | 0.392 | -6.380 | -94.2% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 7.653 | 0.503 | -7.150 | -93.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 1.741 | 0.855 | -0.886 | -50.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.112 | 0.155 | +0.043 | +38.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.240 | 0.252 | +0.012 | +4.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.112 | 0.151 | +0.039 | +34.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.108 | 0.113 | +0.005 | +4.6% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.236 | 0.295 | +0.059 | +24.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 1.289 | 1.028 | -0.262 | -20.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 19.829 | 0.193 | -19.636 | -99.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 4.930 | 0.260 | -4.669 | -94.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 6.075 | 0.485 | -5.590 | -92.0% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.211 | 0.306 | +0.095 | +44.9% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.024 | 0.036 | +0.013 | +53.1% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 4.452 | 1.615 | -2.837 | -63.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 20.406 | 16.451 | -3.956 | -19.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 7.581 | 1.291 | -6.290 | -83.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 11.894 | 1.905 | -9.989 | -84.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 11.406 | 1.742 | -9.664 | -84.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 11.130 | 1.697 | -9.433 | -84.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 12.404 | 1.212 | -11.192 | -90.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 7.616 | 2.258 | -5.359 | -70.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 4.499 | 0.413 | -4.086 | -90.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 3.218 | 3.060 | -0.158 | -4.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 11.242 | 5.466 | -5.776 | -51.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 3.139 | 0.398 | -2.741 | -87.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 5.832 | 0.506 | -5.325 | -91.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 2.654 | 0.284 | -2.370 | -89.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 2.776 | 0.499 | -2.277 | -82.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 2.479 | 0.330 | -2.149 | -86.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 2.660 | 0.302 | -2.358 | -88.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 3.930 | 0.588 | -3.341 | -85.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.637 | 0.625 | -0.012 | -1.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.416 | 0.425 | +0.008 | +2.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.539 | 0.463 | -0.075 | -14.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 1.818 | 1.478 | -0.341 | -18.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.680 | 0.867 | +0.188 | +27.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.689 | 0.857 | +0.168 | +24.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.829 | 0.761 | -0.068 | -8.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 1.869 | 2.092 | +0.223 | +11.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.108 | 0.104 | -0.004 | -3.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.120 | 0.112 | -0.008 | -6.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 4.535 | 0.495 | -4.040 | -89.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 3.944 | 3.996 | +0.052 | +1.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 76.774 | 40.531 | -36.243 | -47.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.847 | 1.984 | +0.138 | +7.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.465 | 0.234 | -0.231 | -49.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.830 | 0.946 | +0.115 | +13.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 3.080 | 1.257 | -1.824 | -59.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 3.877 | 0.874 | -3.003 | -77.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 2.026 | 2.085 | +0.059 | +2.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.055 | 0.052 | -0.003 | -6.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.608 | 1.333 | -0.275 | -17.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.389 | 0.406 | +0.017 | +4.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.792 | 0.587 | -0.206 | -26.0% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.239 | 0.273 | +0.035 | +14.6% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 63.802 | 63.736 | -0.066 | -0.1% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 725.992 | 169.492 | -556.499 | -76.7% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 615.078 | 145.815 | -469.263 | -76.3% | 679.461 | 166.810 | `PASS` -> `PASS` |
| `reload_index` | 605.850 | 141.019 | -464.831 | -76.7% | 621.224 | 162.448 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.124 | 0.011 | -0.113 | -91.2% | 0.151 | 0.027 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.004 | 0.006 | +0.002 | +49.4% | 0.021 | 0.022 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.005 | 0.006 | +0.001 | +12.0% | 0.020 | 0.028 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.007 | 0.007 | +0.000 | +5.2% | 0.008 | 0.015 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.010 | 0.010 | -0.000 | -2.3% | 0.024 | 0.024 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.034 | 0.033 | -0.001 | -2.9% | 0.056 | 0.057 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.111 | 0.028 | -0.083 | -74.9% | 0.164 | 0.048 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 5.905 | 0.013 | -5.892 | -99.8% | 6.414 | 0.034 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 2.759 | 0.022 | -2.737 | -99.2% | 2.822 | 0.058 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 1.195 | 0.047 | -1.148 | -96.1% | 1.409 | 0.064 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.008 | 0.007 | -0.001 | -10.1% | 0.014 | 0.026 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.005 | -0.000 | -2.7% | 0.006 | 0.018 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 3.178 | 0.062 | -3.116 | -98.0% | 3.852 | 0.088 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 1.531 | 0.244 | -1.286 | -84.0% | 1.678 | 0.365 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 1.701 | 0.211 | -1.490 | -87.6% | 1.825 | 0.370 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 7.418 | 0.344 | -7.075 | -95.4% | 9.305 | 0.506 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 7.053 | 0.448 | -6.605 | -93.7% | 10.784 | 0.456 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 7.020 | 0.448 | -6.572 | -93.6% | 7.118 | 0.481 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 8.065 | 0.558 | -7.507 | -93.1% | 8.462 | 0.771 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 1.708 | 0.311 | -1.397 | -81.8% | 1.805 | 0.433 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 1.378 | 0.124 | -1.254 | -91.0% | 2.469 | 0.207 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 2.510 | 0.386 | -2.125 | -84.6% | 2.721 | 0.514 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.108 | 0.009 | -0.100 | -91.9% | 0.128 | 0.022 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.578 | 0.043 | -0.535 | -92.5% | 0.642 | 0.108 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 1.080 | 0.052 | -1.028 | -95.2% | 1.103 | 0.155 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 1.133 | 0.007 | -1.126 | -99.4% | 1.373 | 0.025 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.303 | 0.487 | +0.183 | +60.4% | 0.399 | 0.582 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 2.737 | 0.482 | -2.255 | -82.4% | 3.408 | 0.625 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.752 | 0.104 | -0.648 | -86.1% | 0.780 | 0.126 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 1.528 | 0.133 | -1.396 | -91.3% | 1.630 | 0.164 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.709 | 0.079 | -0.630 | -88.9% | 0.731 | 0.102 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.907 | 0.076 | -0.831 | -91.6% | 0.957 | 0.099 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.928 | 0.082 | -0.846 | -91.2% | 0.950 | 0.087 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 1.015 | 0.111 | -0.905 | -89.1% | 1.047 | 0.127 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 2.354 | 0.272 | -2.083 | -88.5% | 2.377 | 0.292 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.060 | 0.063 | +0.002 | +3.7% | 0.084 | 0.091 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.052 | 0.052 | -0.000 | -0.4% | 0.074 | 0.066 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.069 | 0.079 | +0.011 | +15.6% | 0.107 | 0.131 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.338 | 0.292 | -0.046 | -13.6% | 0.463 | 0.400 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.187 | 0.205 | +0.018 | +9.5% | 0.237 | 0.260 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.252 | 0.298 | +0.046 | +18.2% | 0.280 | 0.339 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.244 | 0.199 | -0.045 | -18.3% | 0.291 | 0.233 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.397 | 0.384 | -0.013 | -3.3% | 0.550 | 0.681 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.027 | 0.026 | -0.002 | -5.7% | 0.041 | 0.032 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.029 | 0.028 | -0.001 | -2.9% | 0.037 | 0.035 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 1.483 | 0.096 | -1.387 | -93.5% | 1.557 | 0.128 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.027 | 0.026 | -0.001 | -3.9% | 0.043 | 0.040 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 22.309 | 4.081 | -18.228 | -81.7% | 24.379 | 4.654 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.036 | 0.115 | +0.078 | +216.5% | 0.060 | 0.149 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.019 | 0.016 | -0.003 | -13.5% | 0.037 | 0.034 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.030 | 0.030 | -0.000 | -0.8% | 0.060 | 0.058 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.666 | 0.065 | -0.601 | -90.3% | 0.723 | 0.085 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 2.173 | 0.156 | -2.017 | -92.8% | 2.191 | 0.176 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.021 | 0.023 | +0.002 | +8.2% | 0.034 | 0.039 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | +0.000 | +3.9% | 0.003 | 0.006 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.071 | 0.052 | -0.019 | -26.6% | 0.093 | 0.068 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.036 | 0.038 | +0.002 | +6.0% | 0.064 | 0.069 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.154 | 0.120 | -0.034 | -22.1% | 0.226 | 0.226 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.043 | 0.058 | +0.015 | +35.0% | 0.056 | 0.073 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.963 | 6.962 | -0.001 | -0.0% | 7.086 | 7.052 | `PASS` -> `PASS` |

