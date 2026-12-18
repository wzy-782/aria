# Aria H-Benchmark Comparison (`fdd9d6c+P2a` vs `4eb345b+P2b`, tier `medium`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 311.359 | 321.153 | +9.794 | +3.1% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 20.612 | 21.043 | +0.431 | +2.1% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 2.023 | 0.397 | -1.626 | -80.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.660 | 1.495 | -0.164 | -9.9% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 6.354 | 0.392 | -5.962 | -93.8% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 7.695 | 0.503 | -7.191 | -93.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.775 | 0.855 | +0.080 | +10.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.149 | 0.155 | +0.006 | +3.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.279 | 0.252 | -0.027 | -9.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.123 | 0.151 | +0.028 | +23.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.116 | 0.113 | -0.003 | -2.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.243 | 0.295 | +0.051 | +21.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.974 | 1.028 | +0.053 | +5.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.153 | 0.193 | +0.040 | +26.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.248 | 0.260 | +0.012 | +4.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 1.058 | 0.485 | -0.573 | -54.2% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.223 | 0.306 | +0.084 | +37.5% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.031 | 0.036 | +0.005 | +16.7% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 1.557 | 1.615 | +0.058 | +3.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 20.134 | 16.451 | -3.683 | -18.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 7.118 | 1.291 | -5.826 | -81.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 4.268 | 1.905 | -2.363 | -55.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 3.809 | 1.742 | -2.066 | -54.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 3.174 | 1.697 | -1.477 | -46.5% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 5.697 | 1.212 | -4.484 | -78.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 5.996 | 2.258 | -3.738 | -62.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 4.758 | 0.413 | -4.345 | -91.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 2.954 | 3.060 | +0.106 | +3.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 5.577 | 5.466 | -0.111 | -2.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 2.826 | 0.398 | -2.429 | -85.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 4.500 | 0.506 | -3.993 | -88.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 1.996 | 0.284 | -1.712 | -85.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 2.611 | 0.499 | -2.113 | -80.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 2.323 | 0.330 | -1.992 | -85.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 2.346 | 0.302 | -2.043 | -87.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 3.726 | 0.588 | -3.138 | -84.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.586 | 0.625 | +0.039 | +6.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.352 | 0.425 | +0.072 | +20.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.436 | 0.463 | +0.027 | +6.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 1.680 | 1.478 | -0.203 | -12.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.837 | 0.867 | +0.031 | +3.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.860 | 0.857 | -0.003 | -0.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 1.034 | 0.761 | -0.272 | -26.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 2.035 | 2.092 | +0.058 | +2.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.110 | 0.104 | -0.006 | -5.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.122 | 0.112 | -0.010 | -7.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 4.201 | 0.495 | -3.705 | -88.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 3.999 | 3.996 | -0.003 | -0.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 44.276 | 40.531 | -3.746 | -8.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.763 | 1.984 | +0.221 | +12.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.248 | 0.234 | -0.014 | -5.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.934 | 0.946 | +0.011 | +1.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 4.285 | 1.257 | -3.028 | -70.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 4.498 | 0.874 | -3.624 | -80.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 2.080 | 2.085 | +0.005 | +0.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.051 | 0.052 | +0.001 | +2.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.220 | 1.333 | +0.113 | +9.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.393 | 0.406 | +0.013 | +3.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.569 | 0.587 | +0.018 | +3.1% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.258 | 0.273 | +0.016 | +6.0% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 64.922 | 63.736 | -1.186 | -1.8% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 173.871 | 169.492 | -4.379 | -2.5% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 151.056 | 145.815 | -5.241 | -3.5% | 173.039 | 166.810 | `PASS` -> `PASS` |
| `reload_index` | 141.165 | 141.019 | -0.147 | -0.1% | 156.416 | 162.448 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.011 | 0.011 | -0.000 | -1.2% | 0.026 | 0.027 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.006 | 0.006 | -0.000 | -0.5% | 0.016 | 0.022 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.006 | 0.006 | -0.000 | -2.8% | 0.036 | 0.028 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.007 | 0.007 | -0.000 | -0.8% | 0.020 | 0.015 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.010 | 0.010 | +0.000 | +1.0% | 0.037 | 0.024 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.033 | 0.033 | +0.000 | +0.6% | 0.057 | 0.057 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.028 | 0.028 | -0.000 | -0.4% | 0.046 | 0.048 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.012 | 0.013 | +0.000 | +2.9% | 0.039 | 0.034 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.022 | 0.022 | -0.000 | -0.1% | 0.062 | 0.058 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.047 | 0.047 | +0.000 | +0.1% | 0.056 | 0.064 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.008 | 0.007 | -0.000 | -3.0% | 0.017 | 0.026 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.005 | +0.000 | +2.1% | 0.020 | 0.018 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 0.063 | 0.062 | -0.001 | -1.4% | 0.089 | 0.088 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 1.257 | 0.244 | -1.012 | -80.5% | 1.728 | 0.365 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 1.702 | 0.211 | -1.491 | -87.6% | 1.848 | 0.370 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 1.334 | 0.344 | -0.990 | -74.2% | 1.379 | 0.506 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 1.366 | 0.448 | -0.919 | -67.2% | 1.464 | 0.456 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 1.397 | 0.448 | -0.948 | -67.9% | 1.517 | 0.481 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 2.495 | 0.558 | -1.936 | -77.6% | 2.801 | 0.771 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 2.199 | 0.311 | -1.888 | -85.8% | 2.430 | 0.433 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 2.562 | 0.124 | -2.437 | -95.2% | 2.809 | 0.207 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 0.350 | 0.386 | +0.036 | +10.3% | 0.602 | 0.514 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.119 | 0.009 | -0.110 | -92.6% | 0.152 | 0.022 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.529 | 0.043 | -0.486 | -91.8% | 0.587 | 0.108 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 1.100 | 0.052 | -1.049 | -95.3% | 1.367 | 0.155 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 1.188 | 0.007 | -1.181 | -99.4% | 1.450 | 0.025 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.523 | 0.487 | -0.037 | -7.0% | 0.594 | 0.582 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 0.526 | 0.482 | -0.044 | -8.4% | 0.663 | 0.625 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.737 | 0.104 | -0.632 | -85.8% | 0.768 | 0.126 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 1.559 | 0.133 | -1.426 | -91.5% | 1.614 | 0.164 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.689 | 0.079 | -0.610 | -88.5% | 0.750 | 0.102 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.939 | 0.076 | -0.863 | -91.9% | 1.040 | 0.099 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.977 | 0.082 | -0.895 | -91.6% | 1.006 | 0.087 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 1.688 | 0.111 | -1.578 | -93.4% | 3.111 | 0.127 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 2.829 | 0.272 | -2.557 | -90.4% | 3.189 | 0.292 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.061 | 0.063 | +0.002 | +3.0% | 0.084 | 0.091 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.051 | 0.052 | +0.001 | +1.2% | 0.068 | 0.066 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.071 | 0.079 | +0.008 | +11.9% | 0.120 | 0.131 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.315 | 0.292 | -0.023 | -7.3% | 0.444 | 0.400 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.206 | 0.205 | -0.001 | -0.5% | 0.235 | 0.260 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.248 | 0.298 | +0.049 | +19.9% | 0.332 | 0.339 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.235 | 0.199 | -0.036 | -15.4% | 0.284 | 0.233 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.356 | 0.384 | +0.028 | +7.8% | 0.544 | 0.681 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.028 | 0.026 | -0.003 | -9.7% | 0.038 | 0.032 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.030 | 0.028 | -0.002 | -8.1% | 0.037 | 0.035 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 1.537 | 0.096 | -1.441 | -93.8% | 1.771 | 0.128 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.027 | 0.026 | -0.001 | -4.6% | 0.035 | 0.040 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 5.306 | 4.081 | -1.226 | -23.1% | 7.756 | 4.654 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.041 | 0.115 | +0.074 | +179.0% | 0.061 | 0.149 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.022 | 0.016 | -0.005 | -24.5% | 0.035 | 0.034 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.038 | 0.030 | -0.009 | -22.3% | 0.072 | 0.058 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.655 | 0.065 | -0.590 | -90.1% | 0.716 | 0.085 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 2.348 | 0.156 | -2.192 | -93.4% | 2.388 | 0.176 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.018 | 0.023 | +0.005 | +25.7% | 0.033 | 0.039 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | +0.000 | +1.6% | 0.003 | 0.006 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.043 | 0.052 | +0.009 | +21.3% | 0.058 | 0.068 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.036 | 0.038 | +0.002 | +6.5% | 0.056 | 0.069 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.113 | 0.120 | +0.006 | +5.7% | 0.185 | 0.226 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.046 | 0.058 | +0.012 | +26.1% | 0.061 | 0.073 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.938 | 6.962 | +0.023 | +0.3% | 7.063 | 7.052 | `PASS` -> `PASS` |

