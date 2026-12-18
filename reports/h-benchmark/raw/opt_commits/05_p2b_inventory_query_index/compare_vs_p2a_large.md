# Aria H-Benchmark Comparison (`fdd9d6c+P2a` vs `4eb345b+P2b`, tier `large`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 614.253 | 620.930 | +6.676 | +1.1% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 27.795 | 27.449 | -0.346 | -1.2% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 7.153 | 0.687 | -6.466 | -90.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 5.193 | 1.577 | -3.616 | -69.6% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 17.146 | 0.445 | -16.701 | -97.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 20.978 | 0.561 | -20.417 | -97.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.878 | 0.911 | +0.032 | +3.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.183 | 0.157 | -0.025 | -13.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.314 | 0.291 | -0.022 | -7.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.094 | 0.114 | +0.021 | +21.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.095 | 0.102 | +0.006 | +6.6% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.247 | 0.261 | +0.014 | +5.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 1.075 | 1.061 | -0.014 | -1.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.265 | 0.314 | +0.049 | +18.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.697 | 0.746 | +0.049 | +7.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.520 | 0.530 | +0.010 | +2.0% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.220 | 0.269 | +0.049 | +22.5% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.032 | 0.032 | -0.000 | -1.0% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 1.633 | 1.636 | +0.004 | +0.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 27.069 | 17.224 | -9.845 | -36.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 20.207 | 1.335 | -18.872 | -93.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 10.200 | 1.942 | -8.258 | -81.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 8.925 | 1.797 | -7.128 | -79.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 10.103 | 1.645 | -8.458 | -83.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 11.908 | 1.221 | -10.687 | -89.7% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 14.354 | 3.732 | -10.623 | -74.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 13.286 | 0.416 | -12.870 | -96.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 3.941 | 3.074 | -0.868 | -22.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 11.740 | 8.649 | -3.091 | -26.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 10.599 | 0.419 | -10.180 | -96.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 12.729 | 0.502 | -12.228 | -96.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 3.732 | 0.269 | -3.463 | -92.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 5.058 | 0.331 | -4.728 | -93.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 4.969 | 0.274 | -4.695 | -94.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 5.122 | 0.296 | -4.826 | -94.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 9.743 | 0.606 | -9.137 | -93.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.682 | 0.680 | -0.003 | -0.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.361 | 0.388 | +0.027 | +7.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.449 | 0.459 | +0.010 | +2.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 1.875 | 1.581 | -0.294 | -15.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.828 | 0.888 | +0.060 | +7.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.838 | 0.860 | +0.022 | +2.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 1.161 | 0.797 | -0.364 | -31.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 4.453 | 3.709 | -0.744 | -16.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.113 | 0.110 | -0.002 | -2.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.139 | 0.119 | -0.020 | -14.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 11.960 | 0.485 | -11.475 | -95.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 3.942 | 3.953 | +0.010 | +0.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 49.663 | 40.831 | -8.832 | -17.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.775 | 1.846 | +0.071 | +4.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.230 | 0.230 | -0.000 | -0.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.961 | 0.975 | +0.015 | +1.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 6.940 | 1.373 | -5.567 | -80.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 10.567 | 0.839 | -9.728 | -92.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 1.949 | 2.016 | +0.067 | +3.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.048 | 0.054 | +0.006 | +11.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.308 | 1.382 | +0.074 | +5.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.415 | 0.409 | -0.006 | -1.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.650 | 0.646 | -0.004 | -0.6% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.272 | 0.286 | +0.014 | +5.2% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 61.983 | 63.861 | +1.878 | +3.0% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 368.918 | 395.922 | +27.004 | +7.3% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 399.517 | 327.489 | -72.028 | -18.0% | 485.077 | 346.049 | `PASS` -> `PASS` |
| `reload_index` | 313.795 | 313.051 | -0.745 | -0.2% | 346.274 | 328.517 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.012 | 0.011 | -0.000 | -2.5% | 0.031 | 0.029 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.006 | 0.007 | +0.001 | +14.4% | 0.023 | 0.015 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.014 | 0.013 | -0.000 | -2.6% | 0.031 | 0.035 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.022 | 0.021 | -0.001 | -5.2% | 0.065 | 0.039 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.011 | 0.010 | -0.001 | -6.9% | 0.034 | 0.020 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.039 | 0.035 | -0.004 | -10.5% | 0.065 | 0.050 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.036 | 0.036 | +0.000 | +0.8% | 0.095 | 0.052 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.050 | 0.051 | +0.001 | +2.5% | 0.086 | 0.112 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.047 | 0.048 | +0.001 | +2.3% | 0.064 | 0.065 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.219 | 0.221 | +0.002 | +0.9% | 0.237 | 0.243 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.009 | 0.009 | -0.000 | -0.9% | 0.030 | 0.018 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.006 | 0.006 | +0.000 | +3.9% | 0.022 | 0.033 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 0.068 | 0.080 | +0.012 | +17.4% | 0.094 | 0.104 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 3.309 | 0.246 | -3.063 | -92.6% | 7.792 | 0.331 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 6.351 | 0.256 | -6.095 | -96.0% | 6.874 | 0.393 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 4.061 | 0.333 | -3.728 | -91.8% | 4.161 | 0.492 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 3.970 | 0.292 | -3.678 | -92.7% | 4.105 | 0.362 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 4.199 | 0.321 | -3.878 | -92.4% | 4.354 | 0.392 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 8.632 | 0.387 | -8.245 | -95.5% | 8.823 | 0.492 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 6.690 | 0.407 | -6.283 | -93.9% | 6.967 | 0.527 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 5.455 | 0.128 | -5.327 | -97.7% | 7.013 | 0.193 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 0.972 | 0.861 | -0.111 | -11.4% | 1.713 | 1.418 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.510 | 0.009 | -0.501 | -98.3% | 0.531 | 0.016 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.737 | 0.044 | -1.693 | -97.5% | 1.816 | 0.099 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 4.857 | 0.130 | -4.727 | -97.3% | 5.241 | 0.156 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 3.944 | 0.007 | -3.936 | -99.8% | 5.003 | 0.031 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.510 | 0.426 | -0.084 | -16.5% | 0.773 | 0.620 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 1.123 | 0.962 | -0.161 | -14.3% | 1.218 | 1.045 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 2.865 | 0.112 | -2.753 | -96.1% | 2.967 | 0.152 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 6.220 | 0.138 | -6.081 | -97.8% | 6.425 | 0.192 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 2.708 | 0.076 | -2.632 | -97.2% | 3.856 | 0.097 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 3.658 | 0.076 | -3.582 | -97.9% | 3.701 | 0.103 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 3.772 | 0.085 | -3.686 | -97.7% | 3.850 | 0.097 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 3.843 | 0.108 | -3.735 | -97.2% | 3.942 | 0.120 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 8.385 | 0.277 | -8.108 | -96.7% | 8.462 | 0.285 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.067 | 0.072 | +0.005 | +7.4% | 0.093 | 0.106 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.056 | 0.056 | +0.001 | +1.2% | 0.081 | 0.082 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.083 | 0.092 | +0.009 | +11.0% | 0.108 | 0.111 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.461 | 0.288 | -0.173 | -37.5% | 0.599 | 0.410 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.221 | 0.227 | +0.006 | +2.8% | 0.322 | 0.291 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.300 | 0.291 | -0.009 | -3.0% | 0.325 | 0.316 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.378 | 0.214 | -0.164 | -43.3% | 0.450 | 0.267 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.835 | 0.900 | +0.065 | +7.8% | 0.923 | 1.129 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.029 | 0.031 | +0.002 | +5.4% | 0.055 | 0.045 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.040 | 0.033 | -0.007 | -16.8% | 0.053 | 0.048 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 6.126 | 0.119 | -6.007 | -98.1% | 6.332 | 0.143 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.030 | 0.033 | +0.003 | +10.9% | 0.044 | 0.047 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 9.923 | 4.948 | -4.975 | -50.1% | 12.938 | 5.907 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.037 | 0.037 | +0.001 | +2.4% | 0.064 | 0.065 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.020 | 0.022 | +0.001 | +6.4% | 0.051 | 0.072 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.032 | 0.028 | -0.004 | -11.6% | 0.053 | 0.046 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 2.688 | 0.076 | -2.612 | -97.2% | 2.838 | 0.131 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 8.421 | 0.123 | -8.298 | -98.5% | 12.154 | 0.208 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.021 | 0.023 | +0.002 | +11.2% | 0.036 | 0.039 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | -0.000 | -20.5% | 0.010 | 0.008 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.054 | 0.057 | +0.003 | +5.7% | 0.088 | 0.095 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.040 | 0.041 | +0.001 | +2.3% | 0.055 | 0.072 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.127 | 0.149 | +0.022 | +17.0% | 0.214 | 0.182 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.059 | 0.057 | -0.002 | -4.1% | 0.076 | 0.078 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.962 | 6.890 | -0.071 | -1.0% | 7.755 | 7.001 | `PASS` -> `PASS` |

