# Aria H-Benchmark Comparison (`3d65b39+P1` vs `fdd9d6c+P2a`, tier `large`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 617.046 | 614.253 | -2.793 | -0.5% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 104.049 | 27.795 | -76.254 | -73.3% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 6.962 | 7.153 | +0.190 | +2.7% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 5.547 | 5.193 | -0.353 | -6.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 18.522 | 17.146 | -1.377 | -7.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 21.796 | 20.978 | -0.818 | -3.8% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.823 | 0.878 | +0.055 | +6.7% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.159 | 0.183 | +0.024 | +15.0% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.248 | 0.314 | +0.066 | +26.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.104 | 0.094 | -0.010 | -9.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.098 | 0.095 | -0.002 | -2.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.248 | 0.247 | -0.001 | -0.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.940 | 1.075 | +0.135 | +14.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.284 | 0.265 | -0.019 | -6.6% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.574 | 0.697 | +0.123 | +21.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.494 | 0.520 | +0.026 | +5.2% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.219 | 0.220 | +0.001 | +0.3% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.036 | 0.032 | -0.003 | -9.4% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 1.618 | 1.633 | +0.014 | +0.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 25.300 | 27.069 | +1.769 | +7.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 21.750 | 20.207 | -1.543 | -7.1% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 11.015 | 10.200 | -0.815 | -7.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 9.988 | 8.925 | -1.063 | -10.6% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 10.225 | 10.103 | -0.122 | -1.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 12.651 | 11.908 | -0.743 | -5.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 16.653 | 14.354 | -2.298 | -13.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 14.266 | 13.286 | -0.980 | -6.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 4.282 | 3.941 | -0.340 | -7.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 13.392 | 11.740 | -1.652 | -12.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 13.722 | 10.599 | -3.123 | -22.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 17.352 | 12.729 | -4.623 | -26.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 6.080 | 3.732 | -2.347 | -38.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 5.880 | 5.058 | -0.821 | -14.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 5.607 | 4.969 | -0.638 | -11.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 5.648 | 5.122 | -0.525 | -9.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 10.186 | 9.743 | -0.442 | -4.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.515 | 0.682 | +0.167 | +32.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.213 | 0.361 | +0.148 | +69.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.336 | 0.449 | +0.113 | +33.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 1.612 | 1.875 | +0.263 | +16.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.756 | 0.828 | +0.072 | +9.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.787 | 0.838 | +0.051 | +6.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 1.279 | 1.161 | -0.118 | -9.2% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 4.530 | 4.453 | -0.077 | -1.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.111 | 0.113 | +0.002 | +1.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.164 | 0.139 | -0.026 | -15.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 13.871 | 11.960 | -1.910 | -13.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 3.956 | 3.942 | -0.014 | -0.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 50.924 | 49.663 | -1.261 | -2.5% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.816 | 1.775 | -0.041 | -2.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.229 | 0.230 | +0.001 | +0.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.883 | 0.961 | +0.077 | +8.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 8.167 | 6.940 | -1.227 | -15.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 11.364 | 10.567 | -0.797 | -7.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 2.038 | 1.949 | -0.089 | -4.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.048 | 0.048 | +0.001 | +1.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.236 | 1.308 | +0.072 | +5.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.410 | 0.415 | +0.005 | +1.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.592 | 0.650 | +0.058 | +9.9% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.268 | 0.272 | +0.004 | +1.6% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 63.819 | 61.983 | -1.836 | -2.9% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 386.254 | 368.918 | -17.336 | -4.5% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 326.656 | 399.517 | +72.862 | +22.3% | 361.533 | 485.077 | `PASS` -> `PASS` |
| `reload_index` | 305.949 | 313.795 | +7.846 | +2.6% | 316.957 | 346.274 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.013 | 0.012 | -0.001 | -8.7% | 0.027 | 0.031 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.008 | 0.006 | -0.001 | -16.5% | 0.015 | 0.023 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.013 | 0.014 | +0.001 | +7.8% | 0.029 | 0.031 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.021 | 0.022 | +0.001 | +7.0% | 0.033 | 0.065 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.010 | 0.011 | +0.001 | +11.5% | 0.016 | 0.034 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.035 | 0.039 | +0.004 | +10.9% | 0.056 | 0.065 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.034 | 0.036 | +0.002 | +4.4% | 0.063 | 0.095 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.048 | 0.050 | +0.001 | +2.6% | 0.081 | 0.086 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.049 | 0.047 | -0.001 | -3.0% | 0.065 | 0.064 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.224 | 0.219 | -0.004 | -2.0% | 0.261 | 0.237 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.009 | 0.009 | +0.000 | +1.1% | 0.020 | 0.030 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.006 | 0.006 | +0.000 | +3.8% | 0.029 | 0.022 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 0.077 | 0.068 | -0.009 | -12.2% | 0.102 | 0.094 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 3.542 | 3.309 | -0.233 | -6.6% | 7.145 | 7.792 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 6.615 | 6.351 | -0.264 | -4.0% | 6.870 | 6.874 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 4.275 | 4.061 | -0.214 | -5.0% | 4.431 | 4.161 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 4.101 | 3.970 | -0.130 | -3.2% | 4.248 | 4.105 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 4.336 | 4.199 | -0.136 | -3.1% | 4.366 | 4.354 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 8.682 | 8.632 | -0.050 | -0.6% | 10.898 | 8.823 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 6.913 | 6.690 | -0.223 | -3.2% | 7.157 | 6.967 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 5.315 | 5.455 | +0.140 | +2.6% | 5.653 | 7.013 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 40.568 | 0.972 | -39.596 | -97.6% | 46.023 | 1.713 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.630 | 0.510 | -0.120 | -19.1% | 0.642 | 0.531 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.857 | 1.737 | -0.120 | -6.5% | 1.931 | 1.816 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 5.256 | 4.857 | -0.399 | -7.6% | 7.043 | 5.241 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 4.867 | 3.944 | -0.924 | -19.0% | 4.971 | 5.003 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.589 | 0.510 | -0.079 | -13.4% | 0.633 | 0.773 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 1.353 | 1.123 | -0.229 | -17.0% | 1.532 | 1.218 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 3.177 | 2.865 | -0.312 | -9.8% | 4.194 | 2.967 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 6.652 | 6.220 | -0.432 | -6.5% | 7.673 | 6.425 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 2.945 | 2.708 | -0.237 | -8.0% | 2.996 | 3.856 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 3.879 | 3.658 | -0.222 | -5.7% | 3.950 | 3.701 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 4.014 | 3.772 | -0.242 | -6.0% | 4.072 | 3.850 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 4.134 | 3.843 | -0.290 | -7.0% | 5.572 | 3.942 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 8.692 | 8.385 | -0.307 | -3.5% | 8.753 | 8.462 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.066 | 0.067 | +0.001 | +1.1% | 0.084 | 0.093 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.055 | 0.056 | +0.001 | +1.0% | 0.083 | 0.081 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.085 | 0.083 | -0.002 | -2.7% | 0.108 | 0.108 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.614 | 0.461 | -0.153 | -24.9% | 0.736 | 0.599 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.237 | 0.221 | -0.017 | -7.0% | 0.307 | 0.322 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.268 | 0.300 | +0.032 | +12.0% | 0.303 | 0.325 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.533 | 0.378 | -0.155 | -29.1% | 0.610 | 0.450 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.853 | 0.835 | -0.019 | -2.2% | 0.922 | 0.923 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.029 | 0.029 | -0.000 | -1.1% | 0.042 | 0.055 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.032 | 0.040 | +0.008 | +24.2% | 0.051 | 0.053 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 6.487 | 6.126 | -0.361 | -5.6% | 6.816 | 6.332 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.028 | 0.030 | +0.002 | +7.6% | 0.041 | 0.044 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 9.923 | 9.923 | -0.000 | -0.0% | 10.825 | 12.938 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.035 | 0.037 | +0.001 | +4.2% | 0.069 | 0.064 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.019 | 0.020 | +0.002 | +8.3% | 0.057 | 0.051 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.026 | 0.032 | +0.005 | +20.2% | 0.049 | 0.053 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 2.958 | 2.688 | -0.271 | -9.1% | 3.140 | 2.838 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 8.798 | 8.421 | -0.376 | -4.3% | 8.875 | 12.154 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.020 | 0.021 | +0.001 | +5.8% | 0.031 | 0.036 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | +0.000 | +5.9% | 0.022 | 0.010 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.054 | 0.054 | -0.000 | -0.2% | 0.090 | 0.088 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.039 | 0.040 | +0.001 | +2.6% | 0.064 | 0.055 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.130 | 0.127 | -0.003 | -2.3% | 0.161 | 0.214 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.064 | 0.059 | -0.005 | -7.9% | 0.091 | 0.076 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.944 | 6.962 | +0.018 | +0.3% | 7.299 | 7.755 | `PASS` -> `PASS` |

