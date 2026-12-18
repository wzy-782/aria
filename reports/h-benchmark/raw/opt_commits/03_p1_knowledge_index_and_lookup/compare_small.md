# Aria H-Benchmark Comparison (`50ca4915a064ae6b47c52970953cfa0ef8d6304c` vs `3d65b39+P1`, tier `small`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 264.398 | 112.482 | -151.916 | -57.5% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 19.895 | 18.145 | -1.750 | -8.8% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.782 | 0.804 | +0.022 | +2.8% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.106 | 0.803 | -0.304 | -27.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 2.173 | 2.338 | +0.166 | +7.6% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 3.547 | 3.240 | -0.307 | -8.6% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 1.381 | 0.725 | -0.657 | -47.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.120 | 0.187 | +0.067 | +55.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.267 | 0.216 | -0.051 | -19.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.106 | 0.122 | +0.016 | +14.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.120 | 0.124 | +0.005 | +3.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.276 | 0.276 | +0.000 | +0.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.937 | 0.758 | -0.179 | -19.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 15.076 | 0.058 | -15.018 | -99.6% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 5.460 | 0.104 | -5.356 | -98.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 2.035 | 0.281 | -1.754 | -86.2% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.259 | 0.221 | -0.038 | -14.5% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.027 | 0.037 | +0.010 | +37.0% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 4.923 | 1.628 | -3.295 | -66.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 17.956 | 17.325 | -0.631 | -3.5% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 4.251 | 3.479 | -0.772 | -18.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 11.749 | 2.922 | -8.826 | -75.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 11.144 | 2.410 | -8.734 | -78.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 10.814 | 1.856 | -8.958 | -82.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 11.108 | 3.769 | -7.339 | -66.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 4.945 | 4.837 | -0.108 | -2.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 1.861 | 1.824 | -0.036 | -2.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 3.573 | 2.896 | -0.676 | -18.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 5.833 | 2.582 | -3.251 | -55.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 1.383 | 1.605 | +0.222 | +16.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 2.222 | 2.378 | +0.156 | +7.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 1.259 | 1.280 | +0.021 | +1.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 1.333 | 1.392 | +0.059 | +4.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 1.266 | 1.367 | +0.101 | +8.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 1.041 | 1.492 | +0.451 | +43.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 1.826 | 2.312 | +0.485 | +26.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.848 | 0.816 | -0.031 | -3.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.594 | 0.550 | -0.043 | -7.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.673 | 0.668 | -0.005 | -0.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 2.146 | 2.303 | +0.157 | +7.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.765 | 0.790 | +0.025 | +3.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.700 | 0.823 | +0.123 | +17.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.796 | 0.952 | +0.156 | +19.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.710 | 1.020 | +0.310 | +43.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.107 | 0.112 | +0.005 | +4.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.118 | 0.118 | -0.000 | -0.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 2.252 | 2.193 | -0.058 | -2.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 4.402 | 3.887 | -0.515 | -11.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 76.229 | 41.428 | -34.801 | -45.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.961 | 1.860 | -0.101 | -5.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.252 | 0.234 | -0.018 | -7.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.817 | 0.898 | +0.081 | +9.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 1.985 | 2.196 | +0.211 | +10.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 2.535 | 2.214 | -0.321 | -12.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 2.048 | 1.914 | -0.135 | -6.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.060 | 0.065 | +0.005 | +8.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.716 | 1.215 | -0.501 | -29.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.444 | 0.390 | -0.054 | -12.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.710 | 0.540 | -0.170 | -24.0% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.230 | 0.300 | +0.071 | +30.7% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 66.637 | 65.334 | -1.304 | -2.0% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 176.224 | 67.111 | -109.112 | -61.9% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 141.859 | 25.289 | -116.570 | -82.2% | 163.155 | 31.764 | `PASS` -> `PASS` |
| `reload_index` | 124.989 | 22.432 | -102.557 | -82.1% | 141.133 | 23.616 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.037 | 0.010 | -0.027 | -73.7% | 0.060 | 0.020 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.004 | 0.006 | +0.002 | +46.8% | 0.024 | 0.022 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.004 | 0.005 | +0.001 | +13.2% | 0.006 | 0.018 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.007 | 0.007 | +0.000 | +4.7% | 0.030 | 0.020 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.009 | 0.009 | -0.000 | -4.9% | 0.010 | 0.010 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.035 | 0.033 | -0.002 | -6.1% | 0.039 | 0.035 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.040 | 0.018 | -0.021 | -53.8% | 0.079 | 0.030 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 3.870 | 0.004 | -3.866 | -99.9% | 4.100 | 0.013 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 2.828 | 0.007 | -2.821 | -99.8% | 2.863 | 0.010 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.363 | 0.046 | -0.316 | -87.2% | 0.438 | 0.063 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.008 | 0.007 | -0.002 | -20.4% | 0.011 | 0.017 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.005 | -0.001 | -11.2% | 0.011 | 0.007 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 2.970 | 0.063 | -2.907 | -97.9% | 3.432 | 0.141 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 0.538 | 0.517 | -0.021 | -3.9% | 0.708 | 0.716 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 0.548 | 0.835 | +0.287 | +52.3% | 0.730 | 1.041 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 6.479 | 0.673 | -5.806 | -89.6% | 6.570 | 0.721 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 6.413 | 0.670 | -5.743 | -89.5% | 6.750 | 0.718 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 6.430 | 0.713 | -5.717 | -88.9% | 6.607 | 0.752 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 6.746 | 1.234 | -5.512 | -81.7% | 7.354 | 1.614 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 0.503 | 0.556 | +0.053 | +10.5% | 0.576 | 0.629 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 0.594 | 0.624 | +0.029 | +4.9% | 0.679 | 0.694 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 0.301 | 0.308 | +0.007 | +2.4% | 0.399 | 0.406 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.034 | 0.100 | +0.067 | +198.7% | 0.048 | 0.170 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.349 | 0.333 | -0.016 | -4.7% | 0.368 | 0.357 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 0.230 | 0.250 | +0.020 | +8.9% | 0.313 | 0.327 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 0.269 | 0.280 | +0.011 | +3.9% | 0.541 | 0.559 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.266 | 0.249 | -0.017 | -6.3% | 0.369 | 0.330 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 0.714 | 0.246 | -0.468 | -65.5% | 0.878 | 0.402 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.288 | 0.275 | -0.013 | -4.3% | 0.331 | 0.330 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 0.499 | 0.434 | -0.065 | -13.1% | 0.517 | 0.462 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.242 | 0.210 | -0.031 | -12.9% | 0.287 | 0.244 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.260 | 0.289 | +0.029 | +11.2% | 0.329 | 0.314 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.253 | 0.310 | +0.057 | +22.4% | 0.283 | 0.346 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 0.308 | 0.380 | +0.072 | +23.5% | 0.329 | 0.399 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 0.887 | 1.126 | +0.239 | +27.0% | 0.908 | 1.162 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.062 | 0.060 | -0.003 | -4.3% | 0.082 | 0.085 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.053 | 0.052 | -0.000 | -0.9% | 0.076 | 0.078 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.075 | 0.072 | -0.003 | -4.1% | 0.113 | 0.114 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.279 | 0.284 | +0.004 | +1.6% | 0.346 | 0.351 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.192 | 0.190 | -0.002 | -0.8% | 0.217 | 0.247 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.248 | 0.245 | -0.002 | -1.0% | 0.296 | 0.300 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.178 | 0.189 | +0.011 | +6.2% | 0.213 | 0.235 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.166 | 0.195 | +0.029 | +17.8% | 0.202 | 0.228 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.026 | 0.026 | -0.000 | -0.6% | 0.034 | 0.043 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.027 | 0.027 | -0.000 | -0.0% | 0.043 | 0.036 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 0.388 | 0.420 | +0.032 | +8.4% | 0.465 | 0.501 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.026 | 0.026 | +0.000 | +0.9% | 0.060 | 0.059 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 21.300 | 4.207 | -17.093 | -80.2% | 24.392 | 4.999 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.037 | 0.034 | -0.003 | -8.6% | 0.070 | 0.069 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.018 | 0.018 | -0.000 | -0.7% | 0.039 | 0.049 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.024 | 0.024 | -0.000 | -1.1% | 0.036 | 0.036 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.199 | 0.210 | +0.011 | +5.3% | 0.229 | 0.264 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 1.099 | 0.934 | -0.165 | -15.0% | 1.137 | 1.728 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.021 | 0.018 | -0.003 | -15.7% | 0.036 | 0.033 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | -0.000 | -5.8% | 0.004 | 0.003 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.049 | 0.042 | -0.007 | -14.8% | 0.066 | 0.056 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.034 | 0.035 | +0.001 | +3.8% | 0.052 | 0.067 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.111 | 0.114 | +0.003 | +2.6% | 0.175 | 0.174 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.048 | 0.046 | -0.001 | -3.0% | 0.065 | 0.057 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.940 | 6.907 | -0.033 | -0.5% | 7.767 | 7.063 | `PASS` -> `PASS` |

