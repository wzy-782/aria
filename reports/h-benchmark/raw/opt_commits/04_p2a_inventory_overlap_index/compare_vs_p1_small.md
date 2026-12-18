# Aria H-Benchmark Comparison (`3d65b39+P1` vs `fdd9d6c+P2a`, tier `small`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 112.482 | 111.926 | -0.556 | -0.5% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 18.145 | 17.663 | -0.482 | -2.7% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.804 | 0.862 | +0.058 | +7.3% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.803 | 0.814 | +0.011 | +1.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 2.338 | 2.303 | -0.035 | -1.5% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 3.240 | 3.457 | +0.217 | +6.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.725 | 0.802 | +0.078 | +10.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.187 | 0.173 | -0.014 | -7.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.216 | 0.270 | +0.055 | +25.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.122 | 0.145 | +0.023 | +18.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.124 | 0.129 | +0.005 | +3.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.276 | 0.311 | +0.034 | +12.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.758 | 0.975 | +0.217 | +28.6% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.058 | 0.064 | +0.006 | +10.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.104 | 0.115 | +0.011 | +10.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.281 | 0.276 | -0.004 | -1.6% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.221 | 0.230 | +0.009 | +3.9% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.037 | 0.035 | -0.002 | -5.0% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 1.628 | 1.619 | -0.009 | -0.5% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 17.325 | 17.799 | +0.474 | +2.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 3.479 | 3.431 | -0.048 | -1.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 2.922 | 3.227 | +0.304 | +10.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 2.410 | 2.364 | -0.046 | -1.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 1.856 | 1.832 | -0.024 | -1.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 3.769 | 3.774 | +0.005 | +0.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 4.837 | 3.792 | -1.046 | -21.6% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 1.824 | 1.898 | +0.074 | +4.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 2.896 | 2.926 | +0.030 | +1.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 2.582 | 2.594 | +0.012 | +0.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 1.605 | 1.388 | -0.217 | -13.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 2.378 | 1.936 | -0.442 | -18.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 1.280 | 1.022 | -0.257 | -20.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 1.392 | 1.056 | -0.336 | -24.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 1.367 | 1.006 | -0.361 | -26.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 1.492 | 1.117 | -0.374 | -25.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 2.312 | 1.967 | -0.345 | -14.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.816 | 0.674 | -0.142 | -17.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.550 | 0.358 | -0.192 | -34.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.668 | 0.479 | -0.189 | -28.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 2.303 | 1.687 | -0.616 | -26.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.790 | 0.923 | +0.133 | +16.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.823 | 0.911 | +0.088 | +10.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.952 | 0.975 | +0.023 | +2.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 1.020 | 1.113 | +0.093 | +9.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.112 | 0.110 | -0.003 | -2.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.118 | 0.116 | -0.002 | -1.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 2.193 | 2.281 | +0.088 | +4.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 3.887 | 3.857 | -0.030 | -0.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 41.428 | 42.081 | +0.654 | +1.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.860 | 1.782 | -0.078 | -4.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.234 | 0.232 | -0.002 | -0.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.898 | 1.011 | +0.113 | +12.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 2.196 | 2.303 | +0.107 | +4.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 2.214 | 2.238 | +0.025 | +1.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 1.914 | 1.910 | -0.004 | -0.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.065 | 0.048 | -0.017 | -26.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.215 | 1.333 | +0.118 | +9.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.390 | 0.422 | +0.032 | +8.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.540 | 0.625 | +0.085 | +15.8% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.300 | 0.393 | +0.093 | +30.9% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 65.334 | 63.258 | -2.075 | -3.2% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 67.111 | 70.844 | +3.732 | +5.6% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 25.289 | 24.857 | -0.432 | -1.7% | 31.764 | 33.897 | `PASS` -> `PASS` |
| `reload_index` | 22.432 | 22.634 | +0.202 | +0.9% | 23.616 | 30.021 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.010 | 0.010 | +0.001 | +7.5% | 0.020 | 0.025 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.006 | 0.005 | -0.000 | -1.8% | 0.022 | 0.023 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.005 | 0.005 | -0.000 | -5.9% | 0.018 | 0.019 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.007 | 0.007 | -0.000 | -1.1% | 0.020 | 0.021 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.009 | 0.009 | +0.000 | +2.2% | 0.010 | 0.011 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.033 | 0.033 | +0.000 | +0.9% | 0.035 | 0.038 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.018 | 0.018 | +0.000 | +0.0% | 0.030 | 0.034 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.004 | 0.004 | +0.000 | +3.6% | 0.013 | 0.012 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.007 | 0.007 | +0.000 | +0.4% | 0.010 | 0.009 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.046 | 0.049 | +0.003 | +6.4% | 0.063 | 0.068 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.007 | 0.007 | +0.000 | +2.4% | 0.017 | 0.021 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.005 | +0.000 | +8.0% | 0.007 | 0.009 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 0.063 | 0.063 | -0.000 | -0.1% | 0.141 | 0.134 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 0.517 | 0.497 | -0.021 | -4.0% | 0.716 | 0.627 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 0.835 | 0.827 | -0.008 | -1.0% | 1.041 | 0.979 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 0.673 | 0.666 | -0.006 | -0.9% | 0.721 | 0.728 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 0.670 | 0.676 | +0.005 | +0.8% | 0.718 | 0.740 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 0.713 | 0.705 | -0.007 | -1.1% | 0.752 | 0.732 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 1.234 | 1.254 | +0.020 | +1.6% | 1.614 | 1.578 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 0.556 | 0.549 | -0.007 | -1.2% | 0.629 | 0.636 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 0.624 | 0.633 | +0.010 | +1.5% | 0.694 | 0.726 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 0.308 | 0.161 | -0.147 | -47.6% | 0.406 | 0.309 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.100 | 0.034 | -0.066 | -65.8% | 0.170 | 0.045 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.333 | 0.336 | +0.004 | +1.1% | 0.357 | 0.357 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 0.250 | 0.260 | +0.010 | +4.1% | 0.327 | 0.340 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 0.280 | 0.282 | +0.002 | +0.8% | 0.559 | 0.554 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.249 | 0.489 | +0.240 | +96.6% | 0.330 | 0.566 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 0.246 | 0.231 | -0.015 | -6.0% | 0.402 | 0.346 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.275 | 0.234 | -0.042 | -15.2% | 0.330 | 0.260 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 0.434 | 0.417 | -0.017 | -4.0% | 0.462 | 0.462 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.210 | 0.197 | -0.013 | -6.3% | 0.244 | 0.219 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.289 | 0.276 | -0.013 | -4.4% | 0.314 | 0.298 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.310 | 0.309 | -0.001 | -0.3% | 0.346 | 0.330 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 0.380 | 0.379 | -0.001 | -0.4% | 0.399 | 0.404 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 1.126 | 1.106 | -0.021 | -1.8% | 1.162 | 1.130 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.060 | 0.058 | -0.002 | -3.4% | 0.085 | 0.080 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.052 | 0.049 | -0.003 | -6.1% | 0.078 | 0.074 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.072 | 0.069 | -0.003 | -4.3% | 0.114 | 0.110 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.284 | 0.254 | -0.030 | -10.7% | 0.351 | 0.320 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.190 | 0.187 | -0.003 | -1.6% | 0.247 | 0.241 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.245 | 0.244 | -0.001 | -0.6% | 0.300 | 0.306 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.189 | 0.175 | -0.014 | -7.3% | 0.235 | 0.213 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.195 | 0.193 | -0.002 | -1.3% | 0.228 | 0.240 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.026 | 0.026 | +0.000 | +1.5% | 0.043 | 0.040 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.027 | 0.027 | +0.000 | +0.0% | 0.036 | 0.045 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 0.420 | 0.404 | -0.016 | -3.9% | 0.501 | 0.483 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.026 | 0.026 | -0.000 | -1.0% | 0.059 | 0.060 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 4.207 | 4.253 | +0.045 | +1.1% | 4.999 | 5.202 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.034 | 0.033 | -0.001 | -2.1% | 0.069 | 0.069 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.018 | 0.019 | +0.001 | +5.3% | 0.049 | 0.042 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.024 | 0.024 | -0.000 | -0.2% | 0.036 | 0.032 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.210 | 0.197 | -0.013 | -6.3% | 0.264 | 0.229 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 0.934 | 0.912 | -0.021 | -2.3% | 1.728 | 0.967 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.018 | 0.018 | +0.001 | +4.4% | 0.033 | 0.032 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | +0.000 | +2.4% | 0.003 | 0.003 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.042 | 0.047 | +0.005 | +12.5% | 0.056 | 0.075 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.035 | 0.041 | +0.006 | +17.2% | 0.067 | 0.076 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.114 | 0.127 | +0.014 | +12.0% | 0.174 | 0.213 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.046 | 0.048 | +0.002 | +4.3% | 0.057 | 0.068 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.907 | 6.945 | +0.039 | +0.6% | 7.063 | 7.097 | `PASS` -> `PASS` |

