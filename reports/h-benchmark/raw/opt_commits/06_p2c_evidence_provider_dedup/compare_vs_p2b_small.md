# Aria H-Benchmark Comparison (`4eb345b+P2b` vs `86eaee7+P2c`, tier `small`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 112.606 | 111.612 | -0.994 | -0.9% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 18.033 | 17.302 | -0.730 | -4.0% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.453 | 0.382 | -0.071 | -15.7% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.558 | 1.461 | -0.097 | -6.3% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 0.336 | 0.348 | +0.012 | +3.6% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 0.483 | 0.490 | +0.007 | +1.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.904 | 0.928 | +0.023 | +2.6% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.157 | 0.165 | +0.008 | +5.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.272 | 0.255 | -0.017 | -6.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.156 | 0.143 | -0.013 | -8.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.114 | 0.110 | -0.004 | -3.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.294 | 0.289 | -0.006 | -1.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.914 | 0.927 | +0.013 | +1.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.062 | 0.072 | +0.009 | +15.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.123 | 0.116 | -0.006 | -5.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.283 | 0.290 | +0.007 | +2.3% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.232 | 0.355 | +0.123 | +53.0% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.038 | 0.036 | -0.002 | -5.8% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 1.641 | 1.670 | +0.029 | +1.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 16.693 | 16.292 | -0.401 | -2.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 1.404 | 1.339 | -0.066 | -4.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 1.968 | 1.945 | -0.022 | -1.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 1.792 | 1.840 | +0.049 | +2.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 1.235 | 1.223 | -0.012 | -1.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 1.403 | 1.334 | -0.069 | -4.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 2.177 | 2.055 | -0.122 | -5.6% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 0.459 | 0.404 | -0.055 | -11.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 2.884 | 2.746 | -0.138 | -4.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 2.354 | 2.402 | +0.049 | +2.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.404 | 0.398 | -0.007 | -1.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 0.484 | 0.386 | -0.098 | -20.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.298 | 0.282 | -0.016 | -5.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.349 | 0.317 | -0.032 | -9.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.293 | 0.323 | +0.030 | +10.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 0.284 | 0.306 | +0.023 | +8.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 0.734 | 0.716 | -0.018 | -2.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.620 | 0.632 | +0.012 | +2.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.386 | 0.386 | +0.001 | +0.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.476 | 0.502 | +0.026 | +5.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 1.542 | 1.538 | -0.005 | -0.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.920 | 0.946 | +0.026 | +2.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.887 | 0.898 | +0.012 | +1.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.818 | 0.832 | +0.014 | +1.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 1.028 | 1.039 | +0.011 | +1.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.104 | 0.111 | +0.007 | +6.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.116 | 0.113 | -0.003 | -2.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 0.528 | 0.439 | -0.089 | -16.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 3.998 | 3.778 | -0.220 | -5.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 39.733 | 39.648 | -0.085 | -0.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.921 | 1.890 | -0.031 | -1.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.256 | 0.267 | +0.011 | +4.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.966 | 0.979 | +0.012 | +1.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 1.271 | 1.336 | +0.065 | +5.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 1.059 | 1.081 | +0.022 | +2.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 1.956 | 2.071 | +0.114 | +5.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.053 | 0.051 | -0.002 | -3.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.312 | 1.206 | -0.105 | -8.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.411 | 0.388 | -0.022 | -5.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.608 | 0.562 | -0.046 | -7.5% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.233 | 0.206 | -0.028 | -11.9% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 65.419 | 67.086 | +1.668 | +2.5% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 65.307 | 67.028 | +1.721 | +2.6% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 26.079 | 28.465 | +2.386 | +9.1% | 32.364 | 32.123 | `PASS` -> `PASS` |
| `reload_index` | 22.961 | 24.478 | +1.517 | +6.6% | 24.775 | 27.166 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.009 | 0.010 | +0.001 | +8.8% | 0.021 | 0.027 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.005 | 0.006 | +0.001 | +15.8% | 0.024 | 0.026 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.005 | 0.005 | -0.000 | -4.4% | 0.019 | 0.020 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.007 | 0.007 | -0.000 | -0.3% | 0.020 | 0.020 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.009 | 0.009 | -0.000 | -0.9% | 0.010 | 0.011 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.034 | 0.034 | -0.000 | -0.9% | 0.037 | 0.037 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.019 | 0.019 | -0.000 | -0.5% | 0.036 | 0.032 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.004 | 0.004 | +0.000 | +0.2% | 0.014 | 0.014 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.007 | 0.007 | -0.000 | -0.8% | 0.008 | 0.013 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.050 | 0.049 | -0.000 | -0.3% | 0.064 | 0.059 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.007 | 0.007 | +0.000 | +4.7% | 0.020 | 0.015 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.005 | +0.000 | +3.7% | 0.008 | 0.012 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 0.063 | 0.064 | +0.002 | +2.8% | 0.137 | 0.132 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 0.219 | 0.213 | -0.005 | -2.3% | 0.393 | 0.340 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 0.196 | 0.174 | -0.022 | -11.3% | 0.357 | 0.353 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 0.448 | 0.279 | -0.169 | -37.7% | 0.463 | 0.391 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 0.454 | 0.433 | -0.022 | -4.8% | 0.481 | 0.523 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 0.460 | 0.453 | -0.007 | -1.6% | 0.479 | 0.465 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 0.675 | 0.672 | -0.003 | -0.5% | 1.035 | 0.947 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 0.209 | 0.191 | -0.018 | -8.7% | 0.271 | 0.255 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 0.115 | 0.108 | -0.007 | -5.7% | 0.136 | 0.134 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 0.173 | 0.175 | +0.001 | +0.8% | 0.350 | 0.451 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.010 | 0.010 | +0.000 | +5.0% | 0.021 | 0.016 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.095 | 0.096 | +0.001 | +0.8% | 0.127 | 0.147 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 0.042 | 0.043 | +0.001 | +2.7% | 0.092 | 0.138 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 0.013 | 0.007 | -0.006 | -43.1% | 0.028 | 0.016 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.474 | 0.242 | -0.231 | -48.9% | 0.592 | 0.581 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 0.243 | 0.249 | +0.006 | +2.4% | 0.361 | 0.371 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.107 | 0.097 | -0.010 | -9.6% | 0.131 | 0.120 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 0.134 | 0.115 | -0.018 | -13.7% | 0.167 | 0.140 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.075 | 0.069 | -0.006 | -7.9% | 0.096 | 0.088 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.058 | 0.072 | +0.014 | +23.9% | 0.084 | 0.098 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.061 | 0.078 | +0.018 | +29.1% | 0.077 | 0.098 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 0.070 | 0.101 | +0.032 | +45.6% | 0.096 | 0.120 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 0.286 | 0.330 | +0.044 | +15.4% | 0.343 | 0.355 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.058 | 0.060 | +0.002 | +3.5% | 0.083 | 0.084 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.048 | 0.051 | +0.003 | +5.6% | 0.077 | 0.077 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.068 | 0.072 | +0.005 | +6.7% | 0.115 | 0.108 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.254 | 0.259 | +0.004 | +1.8% | 0.334 | 0.324 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.185 | 0.185 | +0.000 | +0.2% | 0.226 | 0.221 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.225 | 0.228 | +0.003 | +1.3% | 0.311 | 0.291 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.169 | 0.169 | -0.001 | -0.5% | 0.222 | 0.249 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.160 | 0.156 | -0.004 | -2.6% | 0.222 | 0.194 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.026 | 0.024 | -0.002 | -8.4% | 0.047 | 0.040 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.026 | 0.024 | -0.002 | -6.8% | 0.038 | 0.043 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 0.094 | 0.087 | -0.008 | -8.0% | 0.119 | 0.107 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.027 | 0.026 | -0.001 | -2.3% | 0.058 | 0.064 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 4.050 | 4.043 | -0.007 | -0.2% | 4.810 | 4.814 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.032 | 0.033 | +0.001 | +3.2% | 0.066 | 0.064 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.019 | 0.019 | +0.000 | +0.6% | 0.037 | 0.046 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.022 | 0.023 | +0.001 | +4.7% | 0.040 | 0.040 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.057 | 0.062 | +0.004 | +7.4% | 0.075 | 0.084 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 0.258 | 0.241 | -0.017 | -6.5% | 0.280 | 0.261 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.020 | 0.020 | -0.000 | -0.3% | 0.037 | 0.039 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | -0.000 | -4.6% | 0.004 | 0.003 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.045 | 0.043 | -0.002 | -3.9% | 0.067 | 0.056 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.036 | 0.036 | +0.000 | +0.4% | 0.072 | 0.074 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.118 | 0.123 | +0.004 | +3.7% | 0.179 | 0.175 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.047 | 0.050 | +0.004 | +7.7% | 0.059 | 0.071 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.960 | 6.944 | -0.016 | -0.2% | 7.979 | 7.971 | `PASS` -> `PASS` |

