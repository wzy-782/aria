# Aria H-Benchmark Comparison (`50ca4915a064ae6b47c52970953cfa0ef8d6304c` vs `4eb345b+P2b`, tier `large`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 2019.493 | 620.930 | -1398.564 | -69.3% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 112.989 | 27.449 | -85.540 | -75.7% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 5.822 | 0.687 | -5.135 | -88.2% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 6.463 | 1.577 | -4.886 | -75.6% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 15.567 | 0.445 | -15.122 | -97.1% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 21.007 | 0.561 | -20.446 | -97.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 2.255 | 0.911 | -1.345 | -59.6% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.118 | 0.157 | +0.039 | +33.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.234 | 0.291 | +0.057 | +24.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.111 | 0.114 | +0.003 | +3.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.101 | 0.102 | +0.001 | +0.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.252 | 0.261 | +0.009 | +3.6% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 1.671 | 1.061 | -0.610 | -36.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 32.629 | 0.314 | -32.315 | -99.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 5.204 | 0.746 | -4.458 | -85.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 11.320 | 0.530 | -10.790 | -95.3% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.195 | 0.269 | +0.074 | +37.8% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.026 | 0.032 | +0.007 | +25.6% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 4.663 | 1.636 | -3.027 | -64.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 27.001 | 17.224 | -9.777 | -36.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 19.340 | 1.335 | -18.005 | -93.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 19.575 | 1.942 | -17.633 | -90.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 17.572 | 1.797 | -15.775 | -89.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 16.105 | 1.645 | -14.460 | -89.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 18.261 | 1.221 | -17.040 | -93.3% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 12.814 | 3.732 | -9.082 | -70.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 13.056 | 0.416 | -12.640 | -96.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 4.860 | 3.074 | -1.786 | -36.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 23.276 | 8.649 | -14.626 | -62.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 9.098 | 0.419 | -8.679 | -95.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 14.818 | 0.502 | -14.317 | -96.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 6.215 | 0.269 | -5.946 | -95.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 6.811 | 0.331 | -6.480 | -95.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 6.746 | 0.274 | -6.472 | -95.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 6.845 | 0.296 | -6.549 | -95.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 11.299 | 0.606 | -10.693 | -94.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.745 | 0.680 | -0.065 | -8.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.409 | 0.388 | -0.021 | -5.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.536 | 0.459 | -0.077 | -14.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 2.374 | 1.581 | -0.793 | -33.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.730 | 0.888 | +0.157 | +21.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.709 | 0.860 | +0.150 | +21.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 1.434 | 0.797 | -0.637 | -44.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 3.860 | 3.709 | -0.152 | -3.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.109 | 0.110 | +0.001 | +1.1% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.117 | 0.119 | +0.002 | +1.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 11.564 | 0.485 | -11.080 | -95.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 4.164 | 3.953 | -0.212 | -5.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 78.306 | 40.831 | -37.475 | -47.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.840 | 1.846 | +0.006 | +0.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.244 | 0.230 | -0.014 | -5.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.939 | 0.975 | +0.036 | +3.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 11.824 | 1.373 | -10.451 | -88.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 12.880 | 0.839 | -12.041 | -93.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 1.986 | 2.016 | +0.030 | +1.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.063 | 0.054 | -0.009 | -14.9% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.858 | 1.382 | -0.477 | -25.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.418 | 0.409 | -0.010 | -2.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 1.038 | 0.646 | -0.391 | -37.7% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.271 | 0.286 | +0.015 | +5.5% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 66.267 | 63.861 | -2.406 | -3.6% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 1682.116 | 395.922 | -1286.195 | -76.5% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 1510.663 | 327.489 | -1183.174 | -78.3% | 1529.803 | 346.049 | `PASS` -> `PASS` |
| `reload_index` | 1512.256 | 313.051 | -1199.206 | -79.3% | 1530.749 | 328.517 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.200 | 0.011 | -0.189 | -94.4% | 0.348 | 0.029 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.004 | 0.007 | +0.003 | +79.6% | 0.016 | 0.015 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.006 | 0.013 | +0.007 | +129.0% | 0.031 | 0.035 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.009 | 0.021 | +0.012 | +132.0% | 0.023 | 0.039 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.010 | 0.010 | +0.000 | +2.2% | 0.011 | 0.020 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.036 | 0.035 | -0.001 | -3.2% | 0.049 | 0.050 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.242 | 0.036 | -0.205 | -85.0% | 0.295 | 0.052 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 12.579 | 0.051 | -12.528 | -99.6% | 13.004 | 0.112 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 3.137 | 0.048 | -3.089 | -98.5% | 3.370 | 0.065 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 1.595 | 0.221 | -1.373 | -86.1% | 3.126 | 0.243 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.009 | 0.009 | -0.000 | -1.3% | 0.020 | 0.018 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.006 | +0.001 | +15.2% | 0.009 | 0.033 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 3.510 | 0.080 | -3.430 | -97.7% | 3.704 | 0.104 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 3.243 | 0.246 | -2.998 | -92.4% | 3.431 | 0.331 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 6.905 | 0.256 | -6.649 | -96.3% | 8.225 | 0.393 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 10.799 | 0.333 | -10.466 | -96.9% | 10.934 | 0.492 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 10.591 | 0.292 | -10.299 | -97.2% | 12.737 | 0.362 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 10.606 | 0.321 | -10.285 | -97.0% | 10.641 | 0.392 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 14.223 | 0.387 | -13.836 | -97.3% | 18.029 | 0.492 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 6.568 | 0.407 | -6.161 | -93.8% | 6.817 | 0.527 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 5.113 | 0.128 | -4.985 | -97.5% | 5.404 | 0.193 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 40.261 | 0.861 | -39.401 | -97.9% | 44.653 | 1.418 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.501 | 0.009 | -0.492 | -98.3% | 0.516 | 0.016 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.865 | 0.044 | -1.822 | -97.7% | 1.951 | 0.099 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 5.058 | 0.130 | -4.928 | -97.4% | 5.851 | 0.156 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 3.905 | 0.007 | -3.898 | -99.8% | 4.039 | 0.031 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.552 | 0.426 | -0.126 | -22.9% | 0.686 | 0.620 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 10.307 | 0.962 | -9.344 | -90.7% | 11.337 | 1.045 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 2.883 | 0.112 | -2.771 | -96.1% | 3.968 | 0.152 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 6.077 | 0.138 | -5.939 | -97.7% | 6.210 | 0.192 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 2.906 | 0.076 | -2.830 | -97.4% | 2.959 | 0.097 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 3.667 | 0.076 | -3.591 | -97.9% | 3.704 | 0.103 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 3.744 | 0.085 | -3.659 | -97.7% | 5.061 | 0.097 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 3.870 | 0.108 | -3.762 | -97.2% | 3.937 | 0.120 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 8.181 | 0.277 | -7.904 | -96.6% | 8.213 | 0.285 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.067 | 0.072 | +0.005 | +7.1% | 0.090 | 0.106 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.055 | 0.056 | +0.002 | +3.4% | 0.078 | 0.082 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.085 | 0.092 | +0.008 | +8.9% | 0.111 | 0.111 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.573 | 0.288 | -0.285 | -49.7% | 0.732 | 0.410 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.212 | 0.227 | +0.015 | +7.1% | 0.285 | 0.291 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.273 | 0.291 | +0.017 | +6.4% | 0.307 | 0.316 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.459 | 0.214 | -0.245 | -53.4% | 0.525 | 0.267 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.956 | 0.900 | -0.057 | -5.9% | 1.016 | 1.129 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.029 | 0.031 | +0.002 | +5.9% | 0.047 | 0.045 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.031 | 0.033 | +0.002 | +7.1% | 0.043 | 0.048 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 6.087 | 0.119 | -5.968 | -98.0% | 6.977 | 0.143 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.027 | 0.033 | +0.006 | +20.4% | 0.051 | 0.047 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 31.860 | 4.948 | -26.912 | -84.5% | 35.082 | 5.907 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.036 | 0.037 | +0.001 | +3.5% | 0.056 | 0.065 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.023 | 0.022 | -0.001 | -4.7% | 0.065 | 0.072 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.030 | 0.028 | -0.002 | -5.8% | 0.043 | 0.046 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 2.682 | 0.076 | -2.606 | -97.2% | 2.993 | 0.131 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 8.199 | 0.123 | -8.076 | -98.5% | 8.414 | 0.208 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.024 | 0.023 | -0.000 | -0.4% | 0.042 | 0.039 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | -0.000 | -19.1% | 0.011 | 0.008 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.126 | 0.057 | -0.069 | -55.0% | 0.159 | 0.095 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.040 | 0.041 | +0.002 | +4.1% | 0.055 | 0.072 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.273 | 0.149 | -0.124 | -45.5% | 0.328 | 0.182 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.054 | 0.057 | +0.002 | +4.6% | 0.075 | 0.078 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.914 | 6.890 | -0.024 | -0.3% | 7.291 | 7.001 | `PASS` -> `PASS` |

