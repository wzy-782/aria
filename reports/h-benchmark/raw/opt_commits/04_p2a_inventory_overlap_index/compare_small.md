# Aria H-Benchmark Comparison (`50ca4915a064ae6b47c52970953cfa0ef8d6304c` vs `fdd9d6c+P2a`, tier `small`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 264.398 | 111.926 | -152.472 | -57.7% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 19.895 | 17.663 | -2.232 | -11.2% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.782 | 0.862 | +0.080 | +10.3% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.106 | 0.814 | -0.293 | -26.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 2.173 | 2.303 | +0.130 | +6.0% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 3.547 | 3.457 | -0.090 | -2.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 1.381 | 0.802 | -0.579 | -41.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.120 | 0.173 | +0.053 | +43.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.267 | 0.270 | +0.003 | +1.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.106 | 0.145 | +0.039 | +36.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.120 | 0.129 | +0.009 | +7.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.276 | 0.311 | +0.034 | +12.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.937 | 0.975 | +0.038 | +4.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 15.076 | 0.064 | -15.012 | -99.6% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 5.460 | 0.115 | -5.345 | -97.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 2.035 | 0.276 | -1.759 | -86.4% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.259 | 0.230 | -0.029 | -11.2% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.027 | 0.035 | +0.008 | +30.2% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 4.923 | 1.619 | -3.304 | -67.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 17.956 | 17.799 | -0.157 | -0.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 4.251 | 3.431 | -0.820 | -19.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 11.749 | 3.227 | -8.522 | -72.5% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 11.144 | 2.364 | -8.780 | -78.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 10.814 | 1.832 | -8.982 | -83.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 11.108 | 3.774 | -7.334 | -66.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 4.945 | 3.792 | -1.153 | -23.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 1.861 | 1.898 | +0.038 | +2.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 3.573 | 2.926 | -0.646 | -18.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 5.833 | 2.594 | -3.239 | -55.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 1.383 | 1.388 | +0.005 | +0.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 2.222 | 1.936 | -0.286 | -12.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 1.259 | 1.022 | -0.237 | -18.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 1.333 | 1.056 | -0.277 | -20.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 1.266 | 1.006 | -0.260 | -20.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 1.041 | 1.117 | +0.077 | +7.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 1.826 | 1.967 | +0.141 | +7.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.848 | 0.674 | -0.174 | -20.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.594 | 0.358 | -0.236 | -39.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.673 | 0.479 | -0.194 | -28.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 2.146 | 1.687 | -0.459 | -21.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.765 | 0.923 | +0.158 | +20.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.700 | 0.911 | +0.211 | +30.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.796 | 0.975 | +0.178 | +22.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.710 | 1.113 | +0.403 | +56.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.107 | 0.110 | +0.002 | +2.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.118 | 0.116 | -0.002 | -1.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 2.252 | 2.281 | +0.029 | +1.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 4.402 | 3.857 | -0.546 | -12.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 76.229 | 42.081 | -34.148 | -44.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.961 | 1.782 | -0.180 | -9.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.252 | 0.232 | -0.020 | -7.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.817 | 1.011 | +0.194 | +23.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 1.985 | 2.303 | +0.317 | +16.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 2.535 | 2.238 | -0.296 | -11.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 2.048 | 1.910 | -0.139 | -6.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.060 | 0.048 | -0.012 | -20.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.716 | 1.333 | -0.383 | -22.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.444 | 0.422 | -0.022 | -4.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.710 | 0.625 | -0.085 | -12.0% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.230 | 0.393 | +0.163 | +71.1% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 66.637 | 63.258 | -3.379 | -5.1% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 176.224 | 70.844 | -105.380 | -59.8% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 141.859 | 24.857 | -117.002 | -82.5% | 163.155 | 33.897 | `PASS` -> `PASS` |
| `reload_index` | 124.989 | 22.634 | -102.355 | -81.9% | 141.133 | 30.021 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.037 | 0.010 | -0.026 | -71.7% | 0.060 | 0.025 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.004 | 0.005 | +0.002 | +44.2% | 0.024 | 0.023 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.004 | 0.005 | +0.000 | +6.5% | 0.006 | 0.019 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.007 | 0.007 | +0.000 | +3.6% | 0.030 | 0.021 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.009 | 0.009 | -0.000 | -2.9% | 0.010 | 0.011 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.035 | 0.033 | -0.002 | -5.2% | 0.039 | 0.038 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.040 | 0.018 | -0.021 | -53.7% | 0.079 | 0.034 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 3.870 | 0.004 | -3.866 | -99.9% | 4.100 | 0.012 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 2.828 | 0.007 | -2.821 | -99.8% | 2.863 | 0.009 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.363 | 0.049 | -0.313 | -86.4% | 0.438 | 0.068 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.008 | 0.007 | -0.002 | -18.5% | 0.011 | 0.021 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.005 | -0.000 | -4.1% | 0.011 | 0.009 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 2.970 | 0.063 | -2.907 | -97.9% | 3.432 | 0.134 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 0.538 | 0.497 | -0.042 | -7.8% | 0.708 | 0.627 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 0.548 | 0.827 | +0.278 | +50.8% | 0.730 | 0.979 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 6.479 | 0.666 | -5.812 | -89.7% | 6.570 | 0.728 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 6.413 | 0.676 | -5.737 | -89.5% | 6.750 | 0.740 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 6.430 | 0.705 | -5.724 | -89.0% | 6.607 | 0.732 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 6.746 | 1.254 | -5.492 | -81.4% | 7.354 | 1.578 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 0.503 | 0.549 | +0.046 | +9.1% | 0.576 | 0.636 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 0.594 | 0.633 | +0.039 | +6.5% | 0.679 | 0.726 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 0.301 | 0.161 | -0.139 | -46.3% | 0.399 | 0.309 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.034 | 0.034 | +0.001 | +2.2% | 0.048 | 0.045 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.349 | 0.336 | -0.013 | -3.6% | 0.368 | 0.357 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 0.230 | 0.260 | +0.031 | +13.4% | 0.313 | 0.340 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 0.269 | 0.282 | +0.013 | +4.7% | 0.541 | 0.554 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.266 | 0.489 | +0.223 | +84.1% | 0.369 | 0.566 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 0.714 | 0.231 | -0.482 | -67.6% | 0.878 | 0.346 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.288 | 0.234 | -0.054 | -18.9% | 0.331 | 0.260 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 0.499 | 0.417 | -0.083 | -16.5% | 0.517 | 0.462 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.242 | 0.197 | -0.044 | -18.4% | 0.287 | 0.219 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.260 | 0.276 | +0.016 | +6.3% | 0.329 | 0.298 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.253 | 0.309 | +0.056 | +22.0% | 0.283 | 0.330 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 0.308 | 0.379 | +0.071 | +23.1% | 0.329 | 0.404 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 0.887 | 1.106 | +0.219 | +24.7% | 0.908 | 1.130 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.062 | 0.058 | -0.005 | -7.5% | 0.082 | 0.080 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.053 | 0.049 | -0.004 | -7.0% | 0.076 | 0.074 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.075 | 0.069 | -0.006 | -8.2% | 0.113 | 0.110 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.279 | 0.254 | -0.026 | -9.3% | 0.346 | 0.320 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.192 | 0.187 | -0.005 | -2.5% | 0.217 | 0.241 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.248 | 0.244 | -0.004 | -1.5% | 0.296 | 0.306 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.178 | 0.175 | -0.003 | -1.6% | 0.213 | 0.213 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.166 | 0.193 | +0.027 | +16.3% | 0.202 | 0.240 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.026 | 0.026 | +0.000 | +0.9% | 0.034 | 0.040 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.027 | 0.027 | +0.000 | +0.0% | 0.043 | 0.045 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 0.388 | 0.404 | +0.016 | +4.1% | 0.465 | 0.483 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.026 | 0.026 | -0.000 | -0.1% | 0.060 | 0.060 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 21.300 | 4.253 | -17.047 | -80.0% | 24.392 | 5.202 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.037 | 0.033 | -0.004 | -10.5% | 0.070 | 0.069 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.018 | 0.019 | +0.001 | +4.6% | 0.039 | 0.042 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.024 | 0.024 | -0.000 | -1.3% | 0.036 | 0.032 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.199 | 0.197 | -0.003 | -1.4% | 0.229 | 0.229 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 1.099 | 0.912 | -0.187 | -17.0% | 1.137 | 0.967 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.021 | 0.018 | -0.003 | -12.0% | 0.036 | 0.032 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | -0.000 | -3.6% | 0.004 | 0.003 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.049 | 0.047 | -0.002 | -4.2% | 0.066 | 0.075 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.034 | 0.041 | +0.007 | +21.6% | 0.052 | 0.076 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.111 | 0.127 | +0.017 | +14.9% | 0.175 | 0.213 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.048 | 0.048 | +0.001 | +1.2% | 0.065 | 0.068 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.940 | 6.945 | +0.006 | +0.1% | 7.767 | 7.097 | `PASS` -> `PASS` |

