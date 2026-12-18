# Aria H-Benchmark Comparison (`fdd9d6c+P2a` vs `4eb345b+P2b`, tier `small`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 111.926 | 112.606 | +0.680 | +0.6% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 17.663 | 18.033 | +0.369 | +2.1% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.862 | 0.453 | -0.409 | -47.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.814 | 1.558 | +0.745 | +91.5% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 2.303 | 0.336 | -1.967 | -85.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 3.457 | 0.483 | -2.974 | -86.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.802 | 0.904 | +0.102 | +12.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.173 | 0.157 | -0.016 | -9.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.270 | 0.272 | +0.002 | +0.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.145 | 0.156 | +0.011 | +7.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.129 | 0.114 | -0.015 | -11.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.311 | 0.294 | -0.016 | -5.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.975 | 0.914 | -0.061 | -6.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.064 | 0.062 | -0.002 | -2.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.115 | 0.123 | +0.008 | +7.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.276 | 0.283 | +0.007 | +2.4% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.230 | 0.232 | +0.003 | +1.2% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.035 | 0.038 | +0.003 | +9.5% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 1.619 | 1.641 | +0.022 | +1.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 17.799 | 16.693 | -1.106 | -6.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 3.431 | 1.404 | -2.027 | -59.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 3.227 | 1.968 | -1.259 | -39.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 2.364 | 1.792 | -0.572 | -24.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 1.832 | 1.235 | -0.597 | -32.6% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 3.774 | 1.403 | -2.371 | -62.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 3.792 | 2.177 | -1.615 | -42.6% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 1.898 | 0.459 | -1.440 | -75.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 2.926 | 2.884 | -0.043 | -1.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 2.594 | 2.354 | -0.240 | -9.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 1.388 | 0.404 | -0.984 | -70.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 1.936 | 0.484 | -1.452 | -75.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 1.022 | 0.298 | -0.724 | -70.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 1.056 | 0.349 | -0.707 | -66.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 1.006 | 0.293 | -0.713 | -70.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 1.117 | 0.284 | -0.834 | -74.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 1.967 | 0.734 | -1.233 | -62.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.674 | 0.620 | -0.055 | -8.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.358 | 0.386 | +0.027 | +7.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.479 | 0.476 | -0.002 | -0.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 1.687 | 1.542 | -0.144 | -8.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.923 | 0.920 | -0.003 | -0.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.911 | 0.887 | -0.024 | -2.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.975 | 0.818 | -0.157 | -16.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 1.113 | 1.028 | -0.086 | -7.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.110 | 0.104 | -0.005 | -4.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.116 | 0.116 | +0.001 | +0.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 2.281 | 0.528 | -1.753 | -76.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 3.857 | 3.998 | +0.141 | +3.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 42.081 | 39.733 | -2.348 | -5.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.782 | 1.921 | +0.139 | +7.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.232 | 0.256 | +0.024 | +10.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 1.011 | 0.966 | -0.045 | -4.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 2.303 | 1.271 | -1.032 | -44.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 2.238 | 1.059 | -1.179 | -52.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 1.910 | 1.956 | +0.047 | +2.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.048 | 0.053 | +0.005 | +10.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.333 | 1.312 | -0.022 | -1.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.422 | 0.411 | -0.012 | -2.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.625 | 0.608 | -0.017 | -2.8% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.393 | 0.233 | -0.160 | -40.7% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 63.258 | 65.419 | +2.160 | +3.4% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 70.844 | 65.307 | -5.537 | -7.8% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 24.857 | 26.079 | +1.222 | +4.9% | 33.897 | 32.364 | `PASS` -> `PASS` |
| `reload_index` | 22.634 | 22.961 | +0.327 | +1.4% | 30.021 | 24.775 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.010 | 0.009 | -0.001 | -8.9% | 0.025 | 0.021 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.005 | 0.005 | -0.000 | -1.6% | 0.023 | 0.024 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.005 | 0.005 | +0.000 | +10.1% | 0.019 | 0.019 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.007 | 0.007 | +0.000 | +0.9% | 0.021 | 0.020 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.009 | 0.009 | +0.000 | +0.4% | 0.011 | 0.010 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.033 | 0.034 | +0.001 | +1.6% | 0.038 | 0.037 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.018 | 0.019 | +0.000 | +2.7% | 0.034 | 0.036 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.004 | 0.004 | +0.000 | +0.1% | 0.012 | 0.014 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.007 | 0.007 | +0.000 | +3.0% | 0.009 | 0.008 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.049 | 0.050 | +0.000 | +0.2% | 0.068 | 0.064 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.007 | 0.007 | -0.000 | -0.7% | 0.021 | 0.020 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.005 | -0.000 | -6.1% | 0.009 | 0.008 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 0.063 | 0.063 | -0.001 | -1.2% | 0.134 | 0.137 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 0.497 | 0.219 | -0.278 | -56.0% | 0.627 | 0.393 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 0.827 | 0.196 | -0.631 | -76.3% | 0.979 | 0.357 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 0.666 | 0.448 | -0.219 | -32.8% | 0.728 | 0.463 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 0.676 | 0.454 | -0.221 | -32.7% | 0.740 | 0.481 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 0.705 | 0.460 | -0.245 | -34.8% | 0.732 | 0.479 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 1.254 | 0.675 | -0.579 | -46.2% | 1.578 | 1.035 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 0.549 | 0.209 | -0.340 | -62.0% | 0.636 | 0.271 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 0.633 | 0.115 | -0.519 | -81.9% | 0.726 | 0.136 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 0.161 | 0.173 | +0.012 | +7.2% | 0.309 | 0.350 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.034 | 0.010 | -0.025 | -71.5% | 0.045 | 0.021 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.336 | 0.095 | -0.241 | -71.6% | 0.357 | 0.127 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 0.260 | 0.042 | -0.218 | -83.8% | 0.340 | 0.092 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 0.282 | 0.013 | -0.269 | -95.3% | 0.554 | 0.028 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.489 | 0.474 | -0.015 | -3.1% | 0.566 | 0.592 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 0.231 | 0.243 | +0.012 | +5.0% | 0.346 | 0.361 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.234 | 0.107 | -0.126 | -54.1% | 0.260 | 0.131 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 0.417 | 0.134 | -0.283 | -67.9% | 0.462 | 0.167 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.197 | 0.075 | -0.122 | -61.9% | 0.219 | 0.096 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.276 | 0.058 | -0.218 | -79.0% | 0.298 | 0.084 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.309 | 0.061 | -0.248 | -80.3% | 0.330 | 0.077 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 0.379 | 0.070 | -0.309 | -81.6% | 0.404 | 0.096 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 1.106 | 0.286 | -0.820 | -74.1% | 1.130 | 0.343 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.058 | 0.058 | +0.000 | +0.5% | 0.080 | 0.083 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.049 | 0.048 | -0.001 | -1.1% | 0.074 | 0.077 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.069 | 0.068 | -0.001 | -1.2% | 0.110 | 0.115 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.254 | 0.254 | +0.001 | +0.2% | 0.320 | 0.334 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.187 | 0.185 | -0.003 | -1.5% | 0.241 | 0.226 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.244 | 0.225 | -0.019 | -7.9% | 0.306 | 0.311 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.175 | 0.169 | -0.006 | -3.3% | 0.213 | 0.222 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.193 | 0.160 | -0.032 | -16.8% | 0.240 | 0.222 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.026 | 0.026 | -0.001 | -1.9% | 0.040 | 0.047 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.027 | 0.026 | -0.001 | -3.8% | 0.045 | 0.038 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 0.404 | 0.094 | -0.310 | -76.7% | 0.483 | 0.119 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.026 | 0.027 | +0.001 | +2.7% | 0.060 | 0.058 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 4.253 | 4.050 | -0.203 | -4.8% | 5.202 | 4.810 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.033 | 0.032 | -0.001 | -3.2% | 0.069 | 0.066 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.019 | 0.019 | -0.000 | -2.6% | 0.042 | 0.037 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.024 | 0.022 | -0.002 | -7.3% | 0.032 | 0.040 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.197 | 0.057 | -0.139 | -70.8% | 0.229 | 0.075 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 0.912 | 0.258 | -0.655 | -71.7% | 0.967 | 0.280 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.018 | 0.020 | +0.001 | +6.7% | 0.032 | 0.037 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | +0.000 | +0.6% | 0.003 | 0.004 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.047 | 0.045 | -0.002 | -4.8% | 0.075 | 0.067 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.041 | 0.036 | -0.005 | -12.8% | 0.076 | 0.072 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.127 | 0.118 | -0.009 | -7.1% | 0.213 | 0.179 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.048 | 0.047 | -0.002 | -3.4% | 0.068 | 0.059 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.945 | 6.960 | +0.014 | +0.2% | 7.097 | 7.979 | `PASS` -> `PASS` |

