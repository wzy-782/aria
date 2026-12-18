# Aria H-Benchmark Comparison (`3d65b39+P1` vs `fdd9d6c+P2a`, tier `medium`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 318.811 | 311.359 | -7.452 | -2.3% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 29.284 | 20.612 | -8.672 | -29.6% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 2.058 | 2.023 | -0.036 | -1.7% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.833 | 1.660 | -0.174 | -9.5% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 6.570 | 6.354 | -0.215 | -3.3% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 7.761 | 7.695 | -0.067 | -0.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.802 | 0.775 | -0.027 | -3.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.165 | 0.149 | -0.015 | -9.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.247 | 0.279 | +0.032 | +13.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.108 | 0.123 | +0.014 | +13.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.115 | 0.116 | +0.001 | +0.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.270 | 0.243 | -0.026 | -9.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.863 | 0.974 | +0.111 | +12.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.155 | 0.153 | -0.003 | -1.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.246 | 0.248 | +0.002 | +1.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.455 | 1.058 | +0.603 | +132.5% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.226 | 0.223 | -0.003 | -1.4% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.034 | 0.031 | -0.002 | -7.0% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 1.541 | 1.557 | +0.017 | +1.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 19.575 | 20.134 | +0.559 | +2.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 7.234 | 7.118 | -0.116 | -1.6% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 4.335 | 4.268 | -0.067 | -1.5% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 3.706 | 3.809 | +0.102 | +2.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 3.137 | 3.174 | +0.037 | +1.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 5.720 | 5.697 | -0.024 | -0.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 7.111 | 5.996 | -1.115 | -15.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 4.648 | 4.758 | +0.109 | +2.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 3.364 | 2.954 | -0.410 | -12.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 6.411 | 5.577 | -0.833 | -13.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 4.025 | 2.826 | -1.198 | -29.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 6.029 | 4.500 | -1.529 | -25.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 2.937 | 1.996 | -0.941 | -32.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 3.476 | 2.611 | -0.865 | -24.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 2.504 | 2.323 | -0.182 | -7.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 2.612 | 2.346 | -0.266 | -10.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 3.727 | 3.726 | -0.001 | -0.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.632 | 0.586 | -0.046 | -7.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.445 | 0.352 | -0.092 | -20.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.518 | 0.436 | -0.082 | -15.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 1.913 | 1.680 | -0.232 | -12.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.818 | 0.837 | +0.019 | +2.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.806 | 0.860 | +0.054 | +6.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 1.029 | 1.034 | +0.005 | +0.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 1.977 | 2.035 | +0.057 | +2.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.109 | 0.110 | +0.001 | +1.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.121 | 0.122 | +0.001 | +1.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 5.382 | 4.201 | -1.181 | -21.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 4.009 | 3.999 | -0.011 | -0.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 44.816 | 44.276 | -0.539 | -1.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.781 | 1.763 | -0.018 | -1.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.254 | 0.248 | -0.006 | -2.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.949 | 0.934 | -0.015 | -1.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 4.387 | 4.285 | -0.102 | -2.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 4.880 | 4.498 | -0.382 | -7.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 2.076 | 2.080 | +0.003 | +0.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.049 | 0.051 | +0.002 | +3.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.177 | 1.220 | +0.042 | +3.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.383 | 0.393 | +0.010 | +2.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.546 | 0.569 | +0.022 | +4.1% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.248 | 0.258 | +0.010 | +4.2% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 66.247 | 64.922 | -1.326 | -2.0% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 172.857 | 173.871 | +1.014 | +0.6% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 145.058 | 151.056 | +5.998 | +4.1% | 161.928 | 173.039 | `PASS` -> `PASS` |
| `reload_index` | 144.064 | 141.165 | -2.899 | -2.0% | 150.348 | 156.416 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.011 | 0.011 | -0.000 | -2.6% | 0.023 | 0.026 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.006 | 0.006 | -0.000 | -1.9% | 0.016 | 0.016 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.007 | 0.006 | -0.001 | -12.8% | 0.022 | 0.036 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.007 | 0.007 | -0.000 | -0.5% | 0.013 | 0.020 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.010 | 0.010 | -0.000 | -1.6% | 0.022 | 0.037 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.033 | 0.033 | -0.000 | -0.1% | 0.057 | 0.057 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.027 | 0.028 | +0.001 | +2.1% | 0.042 | 0.046 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.014 | 0.012 | -0.002 | -11.2% | 0.040 | 0.039 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.021 | 0.022 | +0.001 | +5.2% | 0.042 | 0.062 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.051 | 0.047 | -0.005 | -9.4% | 0.182 | 0.056 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.008 | 0.008 | -0.000 | -0.8% | 0.018 | 0.017 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.005 | -0.000 | -2.4% | 0.017 | 0.020 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 0.064 | 0.063 | -0.001 | -1.1% | 0.111 | 0.089 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 1.623 | 1.257 | -0.366 | -22.6% | 1.791 | 1.728 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 1.747 | 1.702 | -0.045 | -2.6% | 1.866 | 1.848 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 1.385 | 1.334 | -0.051 | -3.7% | 1.489 | 1.379 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 1.382 | 1.366 | -0.015 | -1.1% | 1.472 | 1.464 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 1.433 | 1.397 | -0.037 | -2.6% | 1.517 | 1.517 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 2.592 | 2.495 | -0.097 | -3.8% | 3.061 | 2.801 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 1.848 | 2.199 | +0.351 | +19.0% | 2.017 | 2.430 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 2.290 | 2.562 | +0.271 | +11.8% | 2.748 | 2.809 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 2.462 | 0.350 | -2.112 | -85.8% | 2.745 | 0.602 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.145 | 0.119 | -0.026 | -17.9% | 0.162 | 0.152 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.592 | 0.529 | -0.063 | -10.6% | 0.674 | 0.587 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 1.078 | 1.100 | +0.022 | +2.0% | 1.144 | 1.367 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 1.180 | 1.188 | +0.008 | +0.7% | 1.425 | 1.450 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.293 | 0.523 | +0.230 | +78.3% | 0.374 | 0.594 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 0.552 | 0.526 | -0.026 | -4.7% | 0.632 | 0.663 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.791 | 0.737 | -0.054 | -6.8% | 1.010 | 0.768 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 1.611 | 1.559 | -0.052 | -3.2% | 1.655 | 1.614 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.789 | 0.689 | -0.100 | -12.7% | 1.595 | 0.750 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.973 | 0.939 | -0.033 | -3.4% | 1.005 | 1.040 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 1.022 | 0.977 | -0.045 | -4.4% | 1.049 | 1.006 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 1.083 | 1.688 | +0.605 | +55.9% | 1.119 | 3.111 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 2.662 | 2.829 | +0.167 | +6.3% | 2.729 | 3.189 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.062 | 0.061 | -0.001 | -1.2% | 0.080 | 0.084 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.053 | 0.051 | -0.002 | -4.0% | 0.068 | 0.068 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.072 | 0.071 | -0.001 | -1.7% | 0.109 | 0.120 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.349 | 0.315 | -0.033 | -9.6% | 0.456 | 0.444 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.207 | 0.206 | -0.001 | -0.5% | 0.234 | 0.235 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.274 | 0.248 | -0.025 | -9.3% | 0.308 | 0.332 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.277 | 0.235 | -0.041 | -14.9% | 0.341 | 0.284 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.356 | 0.356 | -0.000 | -0.0% | 0.528 | 0.544 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.029 | 0.028 | -0.000 | -1.2% | 0.042 | 0.038 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.031 | 0.030 | -0.001 | -3.2% | 0.038 | 0.037 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 1.591 | 1.537 | -0.055 | -3.4% | 1.632 | 1.771 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.026 | 0.027 | +0.001 | +2.2% | 0.034 | 0.035 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 5.051 | 5.306 | +0.255 | +5.1% | 6.189 | 7.756 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.036 | 0.041 | +0.005 | +13.7% | 0.059 | 0.061 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.017 | 0.022 | +0.005 | +29.0% | 0.036 | 0.035 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.031 | 0.038 | +0.007 | +24.4% | 0.065 | 0.072 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.710 | 0.655 | -0.055 | -7.8% | 0.739 | 0.716 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 2.441 | 2.348 | -0.093 | -3.8% | 2.469 | 2.388 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.018 | 0.018 | -0.000 | -1.9% | 0.040 | 0.033 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | +0.000 | +6.6% | 0.003 | 0.003 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.043 | 0.043 | +0.000 | +0.5% | 0.060 | 0.058 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.036 | 0.036 | -0.001 | -2.2% | 0.068 | 0.056 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.113 | 0.113 | +0.001 | +0.8% | 0.191 | 0.185 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.045 | 0.046 | +0.001 | +1.6% | 0.061 | 0.061 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.907 | 6.938 | +0.031 | +0.5% | 7.008 | 7.063 | `PASS` -> `PASS` |

