# Aria H-Benchmark Comparison (`4eb345b+P2b` vs `86eaee7+P2c`, tier `large`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 620.930 | 710.518 | +89.588 | +14.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 27.449 | 27.328 | -0.122 | -0.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.687 | 0.679 | -0.008 | -1.2% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.577 | 1.528 | -0.049 | -3.1% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 0.445 | 0.492 | +0.048 | +10.7% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 0.561 | 0.591 | +0.030 | +5.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.911 | 0.877 | -0.034 | -3.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.157 | 0.160 | +0.003 | +1.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.291 | 0.262 | -0.029 | -9.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.114 | 0.122 | +0.008 | +6.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.102 | 0.103 | +0.001 | +0.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.261 | 0.259 | -0.002 | -0.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 1.061 | 1.087 | +0.026 | +2.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.314 | 0.317 | +0.003 | +1.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.746 | 0.767 | +0.021 | +2.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.530 | 0.517 | -0.013 | -2.4% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.269 | 0.385 | +0.116 | +43.2% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.032 | 0.044 | +0.012 | +38.4% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 1.636 | 1.652 | +0.016 | +1.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 17.224 | 17.015 | -0.208 | -1.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 1.335 | 1.322 | -0.013 | -1.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 1.942 | 1.965 | +0.023 | +1.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 1.797 | 1.710 | -0.087 | -4.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 1.645 | 1.651 | +0.006 | +0.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 1.221 | 1.158 | -0.063 | -5.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 3.732 | 3.697 | -0.035 | -0.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 0.416 | 0.385 | -0.032 | -7.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 3.074 | 3.051 | -0.022 | -0.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 8.649 | 8.758 | +0.109 | +1.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.419 | 0.441 | +0.022 | +5.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 0.502 | 0.436 | -0.066 | -13.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.269 | 0.281 | +0.012 | +4.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.331 | 0.319 | -0.012 | -3.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.274 | 0.261 | -0.013 | -4.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 0.296 | 0.285 | -0.011 | -3.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 0.606 | 0.530 | -0.077 | -12.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.680 | 0.621 | -0.058 | -8.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.388 | 0.372 | -0.017 | -4.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.459 | 0.491 | +0.031 | +6.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 1.581 | 1.802 | +0.221 | +14.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.888 | 0.928 | +0.040 | +4.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.860 | 0.839 | -0.020 | -2.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.797 | 0.788 | -0.009 | -1.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 3.709 | 3.791 | +0.082 | +2.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.110 | 0.111 | +0.001 | +1.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.119 | 0.114 | -0.005 | -4.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 0.485 | 0.416 | -0.069 | -14.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 3.953 | 3.852 | -0.100 | -2.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 40.831 | 40.408 | -0.423 | -1.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.846 | 1.938 | +0.092 | +5.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.230 | 0.260 | +0.030 | +13.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.975 | 0.973 | -0.002 | -0.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 1.373 | 1.401 | +0.027 | +2.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 0.839 | 0.835 | -0.004 | -0.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 2.016 | 2.012 | -0.004 | -0.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.054 | 0.054 | +0.000 | +0.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.382 | 1.360 | -0.021 | -1.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.409 | 0.391 | -0.017 | -4.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.646 | 0.697 | +0.051 | +7.8% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.286 | 0.298 | +0.012 | +4.2% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 63.861 | 66.102 | +2.241 | +3.5% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 395.922 | 395.626 | -0.295 | -0.1% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 327.489 | 360.830 | +33.341 | +10.2% | 346.049 | 457.769 | `PASS` -> `PASS` |
| `reload_index` | 313.051 | 323.374 | +10.324 | +3.3% | 328.517 | 340.077 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.011 | 0.012 | +0.000 | +2.2% | 0.029 | 0.024 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.007 | 0.007 | -0.000 | -4.5% | 0.015 | 0.022 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.013 | 0.013 | +0.000 | +1.4% | 0.035 | 0.031 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.021 | 0.021 | +0.001 | +3.2% | 0.039 | 0.035 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.010 | 0.010 | -0.000 | -2.8% | 0.020 | 0.019 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.035 | 0.034 | -0.001 | -2.3% | 0.050 | 0.050 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.036 | 0.036 | -0.000 | -1.1% | 0.052 | 0.054 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.051 | 0.050 | -0.001 | -2.2% | 0.112 | 0.114 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.048 | 0.048 | -0.000 | -0.8% | 0.065 | 0.061 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.221 | 0.225 | +0.003 | +1.6% | 0.243 | 0.246 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.009 | 0.009 | -0.000 | -0.3% | 0.018 | 0.022 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.006 | 0.006 | -0.001 | -8.5% | 0.033 | 0.017 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 0.080 | 0.066 | -0.014 | -17.8% | 0.104 | 0.083 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 0.246 | 0.230 | -0.016 | -6.6% | 0.331 | 0.378 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 0.256 | 0.229 | -0.027 | -10.4% | 0.393 | 0.378 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 0.333 | 0.413 | +0.081 | +24.2% | 0.492 | 0.502 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 0.292 | 0.278 | -0.013 | -4.5% | 0.362 | 0.344 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 0.321 | 0.290 | -0.031 | -9.7% | 0.392 | 0.363 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 0.387 | 0.367 | -0.020 | -5.1% | 0.492 | 0.481 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 0.407 | 0.378 | -0.029 | -7.2% | 0.527 | 0.524 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 0.128 | 0.133 | +0.005 | +4.0% | 0.193 | 0.209 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 0.861 | 0.952 | +0.091 | +10.6% | 1.418 | 1.397 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.009 | 0.009 | +0.000 | +4.2% | 0.016 | 0.023 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.044 | 0.043 | -0.000 | -0.8% | 0.099 | 0.102 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 0.130 | 0.137 | +0.007 | +5.2% | 0.156 | 0.172 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 0.007 | 0.007 | -0.000 | -5.4% | 0.031 | 0.019 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.426 | 0.536 | +0.110 | +25.8% | 0.620 | 0.776 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 0.962 | 0.969 | +0.006 | +0.7% | 1.045 | 1.063 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.112 | 0.108 | -0.004 | -3.6% | 0.152 | 0.138 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 0.138 | 0.125 | -0.013 | -9.7% | 0.192 | 0.177 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.076 | 0.073 | -0.003 | -4.5% | 0.097 | 0.096 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.076 | 0.060 | -0.016 | -21.1% | 0.103 | 0.090 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.085 | 0.062 | -0.023 | -27.4% | 0.097 | 0.088 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 0.108 | 0.068 | -0.040 | -37.0% | 0.120 | 0.086 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 0.277 | 0.128 | -0.149 | -53.9% | 0.285 | 0.185 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.072 | 0.065 | -0.006 | -8.7% | 0.106 | 0.099 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.056 | 0.054 | -0.003 | -4.9% | 0.082 | 0.070 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.092 | 0.087 | -0.006 | -6.2% | 0.111 | 0.116 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.288 | 0.300 | +0.012 | +4.0% | 0.410 | 0.389 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.227 | 0.232 | +0.005 | +2.2% | 0.291 | 0.293 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.291 | 0.280 | -0.011 | -3.6% | 0.316 | 0.309 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.214 | 0.211 | -0.003 | -1.4% | 0.267 | 0.277 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.900 | 0.882 | -0.017 | -1.9% | 1.129 | 0.936 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.031 | 0.027 | -0.003 | -10.7% | 0.045 | 0.033 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.033 | 0.030 | -0.003 | -10.2% | 0.048 | 0.035 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 0.119 | 0.097 | -0.022 | -18.2% | 0.143 | 0.124 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.033 | 0.027 | -0.006 | -19.2% | 0.047 | 0.040 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 4.948 | 5.201 | +0.253 | +5.1% | 5.907 | 6.177 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.037 | 0.035 | -0.002 | -5.9% | 0.065 | 0.052 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.022 | 0.022 | +0.000 | +0.9% | 0.072 | 0.063 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.028 | 0.028 | +0.000 | +0.8% | 0.046 | 0.042 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.076 | 0.082 | +0.006 | +8.2% | 0.131 | 0.121 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 0.123 | 0.201 | +0.077 | +62.7% | 0.208 | 0.254 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.023 | 0.025 | +0.001 | +5.6% | 0.039 | 0.048 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | +0.000 | +0.0% | 0.008 | 0.003 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.057 | 0.058 | +0.002 | +2.8% | 0.095 | 0.075 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.041 | 0.041 | -0.000 | -0.4% | 0.072 | 0.061 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.149 | 0.148 | -0.001 | -0.7% | 0.182 | 0.187 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.057 | 0.054 | -0.003 | -5.0% | 0.078 | 0.074 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.890 | 6.928 | +0.037 | +0.5% | 7.001 | 7.238 | `PASS` -> `PASS` |

