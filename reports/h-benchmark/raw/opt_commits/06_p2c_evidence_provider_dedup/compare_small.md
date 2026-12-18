# Aria H-Benchmark Comparison (`50ca4915a064ae6b47c52970953cfa0ef8d6304c` vs `86eaee7+P2c`, tier `small`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 264.398 | 111.612 | -152.786 | -57.8% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 19.895 | 17.302 | -2.592 | -13.0% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.782 | 0.382 | -0.400 | -51.1% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.106 | 1.461 | +0.355 | +32.1% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 2.173 | 0.348 | -1.824 | -84.0% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 3.547 | 0.490 | -3.057 | -86.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 1.381 | 0.928 | -0.454 | -32.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.120 | 0.165 | +0.045 | +37.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.267 | 0.255 | -0.012 | -4.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.106 | 0.143 | +0.037 | +34.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.120 | 0.110 | -0.010 | -8.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.276 | 0.289 | +0.012 | +4.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.937 | 0.927 | -0.010 | -1.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 15.076 | 0.072 | -15.004 | -99.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 5.460 | 0.116 | -5.343 | -97.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 2.035 | 0.290 | -1.745 | -85.8% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.259 | 0.355 | +0.097 | +37.3% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.027 | 0.036 | +0.009 | +34.3% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 4.923 | 1.670 | -3.253 | -66.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 17.956 | 16.292 | -1.664 | -9.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 4.251 | 1.339 | -2.912 | -68.5% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 11.749 | 1.945 | -9.803 | -83.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 11.144 | 1.840 | -9.303 | -83.5% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 10.814 | 1.223 | -9.592 | -88.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 11.108 | 1.334 | -9.774 | -88.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 4.945 | 2.055 | -2.890 | -58.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 1.861 | 0.404 | -1.457 | -78.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 3.573 | 2.746 | -0.827 | -23.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 5.833 | 2.402 | -3.430 | -58.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 1.383 | 0.398 | -0.986 | -71.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 2.222 | 0.386 | -1.835 | -82.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 1.259 | 0.282 | -0.977 | -77.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 1.333 | 0.317 | -1.015 | -76.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 1.266 | 0.323 | -0.943 | -74.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 1.041 | 0.306 | -0.734 | -70.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 1.826 | 0.716 | -1.110 | -60.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.848 | 0.632 | -0.216 | -25.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.594 | 0.386 | -0.207 | -34.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.673 | 0.502 | -0.170 | -25.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 2.146 | 1.538 | -0.608 | -28.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.765 | 0.946 | +0.181 | +23.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.700 | 0.898 | +0.198 | +28.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.796 | 0.832 | +0.036 | +4.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.710 | 1.039 | +0.329 | +46.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.107 | 0.111 | +0.004 | +3.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.118 | 0.113 | -0.005 | -4.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 2.252 | 0.439 | -1.813 | -80.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 4.402 | 3.778 | -0.624 | -14.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 76.229 | 39.648 | -36.581 | -48.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.961 | 1.890 | -0.072 | -3.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.252 | 0.267 | +0.015 | +6.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.817 | 0.979 | +0.161 | +19.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 1.985 | 1.336 | -0.649 | -32.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 2.535 | 1.081 | -1.453 | -57.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 2.048 | 2.071 | +0.022 | +1.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.060 | 0.051 | -0.009 | -14.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.716 | 1.206 | -0.510 | -29.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.444 | 0.388 | -0.056 | -12.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.710 | 0.562 | -0.148 | -20.9% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.230 | 0.206 | -0.024 | -10.5% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 66.637 | 67.086 | +0.449 | +0.7% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 176.224 | 67.028 | -109.196 | -62.0% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 141.859 | 28.465 | -113.394 | -79.9% | 163.155 | 32.123 | `PASS` -> `PASS` |
| `reload_index` | 124.989 | 24.478 | -100.511 | -80.4% | 141.133 | 27.166 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.037 | 0.010 | -0.026 | -72.0% | 0.060 | 0.027 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.004 | 0.006 | +0.002 | +64.4% | 0.024 | 0.026 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.004 | 0.005 | +0.001 | +12.1% | 0.006 | 0.020 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.007 | 0.007 | +0.000 | +4.3% | 0.030 | 0.020 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.009 | 0.009 | -0.000 | -3.4% | 0.010 | 0.011 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.035 | 0.034 | -0.002 | -4.6% | 0.039 | 0.037 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.040 | 0.019 | -0.021 | -52.7% | 0.079 | 0.032 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 3.870 | 0.004 | -3.866 | -99.9% | 4.100 | 0.014 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 2.828 | 0.007 | -2.821 | -99.8% | 2.863 | 0.013 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.363 | 0.049 | -0.313 | -86.4% | 0.438 | 0.059 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.008 | 0.007 | -0.001 | -15.2% | 0.011 | 0.015 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.005 | -0.000 | -6.6% | 0.011 | 0.012 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 2.970 | 0.064 | -2.906 | -97.8% | 3.432 | 0.132 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 0.538 | 0.213 | -0.325 | -60.3% | 0.708 | 0.340 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 0.548 | 0.174 | -0.374 | -68.3% | 0.730 | 0.353 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 6.479 | 0.279 | -6.199 | -95.7% | 6.570 | 0.391 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 6.413 | 0.433 | -5.980 | -93.3% | 6.750 | 0.523 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 6.430 | 0.453 | -5.977 | -93.0% | 6.607 | 0.465 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 6.746 | 0.672 | -6.074 | -90.0% | 7.354 | 0.947 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 0.503 | 0.191 | -0.312 | -62.1% | 0.576 | 0.255 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 0.594 | 0.108 | -0.486 | -81.8% | 0.679 | 0.134 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 0.301 | 0.175 | -0.126 | -42.0% | 0.399 | 0.451 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.034 | 0.010 | -0.023 | -69.5% | 0.048 | 0.016 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.349 | 0.096 | -0.253 | -72.4% | 0.368 | 0.147 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 0.230 | 0.043 | -0.186 | -81.1% | 0.313 | 0.138 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 0.269 | 0.007 | -0.262 | -97.2% | 0.541 | 0.016 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.266 | 0.242 | -0.023 | -8.8% | 0.369 | 0.581 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 0.714 | 0.249 | -0.465 | -65.2% | 0.878 | 0.371 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.288 | 0.097 | -0.191 | -66.3% | 0.331 | 0.120 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 0.499 | 0.115 | -0.384 | -76.9% | 0.517 | 0.140 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.242 | 0.069 | -0.172 | -71.3% | 0.287 | 0.088 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.260 | 0.072 | -0.188 | -72.4% | 0.329 | 0.098 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.253 | 0.078 | -0.175 | -69.0% | 0.283 | 0.098 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 0.308 | 0.101 | -0.206 | -67.1% | 0.329 | 0.120 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 0.887 | 0.330 | -0.557 | -62.8% | 0.908 | 0.355 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.062 | 0.060 | -0.002 | -3.9% | 0.082 | 0.084 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.053 | 0.051 | -0.001 | -2.8% | 0.076 | 0.077 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.075 | 0.072 | -0.002 | -3.2% | 0.113 | 0.108 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.279 | 0.259 | -0.021 | -7.5% | 0.346 | 0.324 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.192 | 0.185 | -0.007 | -3.7% | 0.217 | 0.221 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.248 | 0.228 | -0.020 | -8.1% | 0.296 | 0.291 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.178 | 0.169 | -0.009 | -5.3% | 0.213 | 0.249 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.166 | 0.156 | -0.009 | -5.7% | 0.202 | 0.194 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.026 | 0.024 | -0.002 | -9.4% | 0.034 | 0.040 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.027 | 0.024 | -0.003 | -10.4% | 0.043 | 0.043 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 0.388 | 0.087 | -0.301 | -77.7% | 0.465 | 0.107 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.026 | 0.026 | +0.000 | +0.2% | 0.060 | 0.064 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 21.300 | 4.043 | -17.257 | -81.0% | 24.392 | 4.814 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.037 | 0.033 | -0.004 | -10.5% | 0.070 | 0.064 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.018 | 0.019 | +0.000 | +2.5% | 0.039 | 0.046 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.024 | 0.023 | -0.001 | -4.2% | 0.036 | 0.040 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.199 | 0.062 | -0.138 | -69.1% | 0.229 | 0.084 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 1.099 | 0.241 | -0.858 | -78.1% | 1.137 | 0.261 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.021 | 0.020 | -0.001 | -6.4% | 0.036 | 0.039 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | -0.000 | -7.5% | 0.004 | 0.003 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.049 | 0.043 | -0.006 | -12.4% | 0.066 | 0.056 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.034 | 0.036 | +0.002 | +6.4% | 0.052 | 0.074 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.111 | 0.123 | +0.012 | +10.7% | 0.175 | 0.175 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.048 | 0.050 | +0.003 | +5.3% | 0.065 | 0.071 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.940 | 6.944 | +0.004 | +0.1% | 7.767 | 7.971 | `PASS` -> `PASS` |

