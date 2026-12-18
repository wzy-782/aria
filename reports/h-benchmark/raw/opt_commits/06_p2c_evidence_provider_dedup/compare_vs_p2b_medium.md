# Aria H-Benchmark Comparison (`4eb345b+P2b` vs `86eaee7+P2c`, tier `medium`)

- **Comparable (same env/input/JVM args)**: `True`

## Phase: `cold`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 321.153 | 322.752 | +1.599 | +0.5% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 21.043 | 20.740 | -0.303 | -1.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.397 | 0.387 | -0.010 | -2.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 1.495 | 1.487 | -0.008 | -0.5% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 0.392 | 0.375 | -0.017 | -4.4% | N/A | N/A | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 0.503 | 0.497 | -0.006 | -1.3% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.855 | 0.814 | -0.042 | -4.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.155 | 0.145 | -0.010 | -6.5% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.252 | 0.262 | +0.011 | +4.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.151 | 0.131 | -0.020 | -13.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.113 | 0.115 | +0.002 | +2.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.295 | 0.321 | +0.026 | +8.9% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 1.028 | 0.986 | -0.042 | -4.1% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.193 | 0.173 | -0.020 | -10.4% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.260 | 0.252 | -0.008 | -3.2% | N/A | N/A | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.485 | 0.471 | -0.014 | -2.8% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.306 | 0.369 | +0.062 | +20.4% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.036 | 0.053 | +0.017 | +46.2% | N/A | N/A | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 1.615 | 1.612 | -0.003 | -0.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 16.451 | 16.601 | +0.150 | +0.9% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.shield` | 1.291 | 1.307 | +0.016 | +1.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 1.905 | 1.985 | +0.080 | +4.2% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 1.742 | 1.676 | -0.066 | -3.8% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 1.697 | 1.731 | +0.034 | +2.0% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 1.212 | 1.147 | -0.066 | -5.4% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 2.258 | 2.339 | +0.081 | +3.6% | N/A | N/A | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 0.413 | 0.398 | -0.015 | -3.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 3.060 | 2.987 | -0.073 | -2.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 5.466 | 5.427 | -0.039 | -0.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.398 | 0.411 | +0.013 | +3.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 0.506 | 0.418 | -0.088 | -17.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.284 | 0.286 | +0.002 | +0.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.499 | 0.301 | -0.197 | -39.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.330 | 0.281 | -0.049 | -14.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 0.302 | 0.406 | +0.104 | +34.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 0.588 | 0.574 | -0.014 | -2.4% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.625 | 0.628 | +0.003 | +0.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.425 | 0.380 | -0.045 | -10.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.463 | 0.470 | +0.007 | +1.5% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 1.478 | 1.488 | +0.010 | +0.7% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.867 | 0.865 | -0.002 | -0.3% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.857 | 0.835 | -0.022 | -2.6% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.761 | 0.740 | -0.021 | -2.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 2.092 | 2.050 | -0.042 | -2.0% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.104 | 0.101 | -0.003 | -2.9% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.112 | 0.109 | -0.003 | -2.8% | N/A | N/A | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 0.495 | 0.400 | -0.096 | -19.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 3.996 | 3.843 | -0.152 | -3.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 40.531 | 40.605 | +0.074 | +0.2% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 1.984 | 2.103 | +0.118 | +6.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.234 | 0.246 | +0.012 | +5.3% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.946 | 0.936 | -0.010 | -1.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 1.257 | 1.230 | -0.027 | -2.1% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 0.874 | 0.865 | -0.009 | -1.0% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 2.085 | 2.008 | -0.077 | -3.7% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.052 | 0.051 | -0.001 | -2.4% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 1.333 | 1.245 | -0.088 | -6.6% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.406 | 0.395 | -0.011 | -2.8% | N/A | N/A | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.587 | 0.576 | -0.011 | -1.8% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.273 | 0.274 | +0.001 | +0.3% | N/A | N/A | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 63.736 | 62.917 | -0.819 | -1.3% | N/A | N/A | `PASS` -> `PASS` |
| `reload_index` | 169.492 | 169.519 | +0.027 | +0.0% | N/A | N/A | `PASS` -> `PASS` |

## Phase: `warm`

| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |
|---|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 145.815 | 142.964 | -2.850 | -2.0% | 166.810 | 176.895 | `PASS` -> `PASS` |
| `reload_index` | 141.019 | 140.565 | -0.454 | -0.3% | 162.448 | 142.697 | `PASS` -> `PASS` |
| `item_lookup.exact_id` | 0.011 | 0.011 | +0.000 | +0.5% | 0.027 | 0.022 | `PASS` -> `PASS` |
| `item_lookup.display_name` | 0.006 | 0.006 | +0.000 | +3.4% | 0.022 | 0.018 | `PASS` -> `PASS` |
| `item_lookup.tag_65` | 0.006 | 0.006 | -0.000 | -1.8% | 0.028 | 0.044 | `PASS` -> `PASS` |
| `item_lookup.tag_129` | 0.007 | 0.007 | +0.000 | +0.9% | 0.015 | 0.014 | `PASS` -> `PASS` |
| `item_lookup.tag_256` | 0.010 | 0.010 | +0.000 | +0.9% | 0.024 | 0.023 | `PASS` -> `PASS` |
| `item_lookup.tag_1000` | 0.033 | 0.032 | -0.000 | -1.1% | 0.057 | 0.061 | `PASS` -> `PASS` |
| `item_uses.iron_ingot` | 0.028 | 0.027 | -0.001 | -4.0% | 0.048 | 0.050 | `PASS` -> `PASS` |
| `item_uses.t1000_item_000` | 0.013 | 0.021 | +0.008 | +63.0% | 0.034 | 0.040 | `PASS` -> `PASS` |
| `item_uses.t256_item_000` | 0.022 | 0.022 | +0.000 | +1.4% | 0.058 | 0.043 | `PASS` -> `PASS` |
| `item_uses.tag_1000` | 0.047 | 0.047 | +0.000 | +0.2% | 0.064 | 0.107 | `PASS` -> `PASS` |
| `find_recipes.iron_pickaxe` | 0.007 | 0.007 | -0.000 | -1.8% | 0.026 | 0.014 | `PASS` -> `PASS` |
| `find_recipes.shield` | 0.005 | 0.005 | -0.000 | -4.8% | 0.018 | 0.010 | `PASS` -> `PASS` |
| `find_recipes.out_tag_1000` | 0.062 | 0.063 | +0.001 | +2.1% | 0.088 | 0.119 | `PASS` -> `PASS` |
| `material_shortfall.iron_pickaxe` | 0.244 | 0.229 | -0.015 | -6.3% | 0.365 | 0.400 | `PASS` -> `PASS` |
| `material_shortfall.shield` | 0.211 | 0.187 | -0.024 | -11.5% | 0.370 | 0.296 | `PASS` -> `PASS` |
| `material_shortfall.tag_65` | 0.344 | 0.294 | -0.050 | -14.5% | 0.506 | 0.489 | `PASS` -> `PASS` |
| `material_shortfall.tag_129` | 0.448 | 0.274 | -0.174 | -38.8% | 0.456 | 0.450 | `PASS` -> `PASS` |
| `material_shortfall.tag_256` | 0.448 | 0.472 | +0.023 | +5.2% | 0.481 | 0.505 | `PASS` -> `PASS` |
| `material_shortfall.tag_1000` | 0.558 | 0.565 | +0.006 | +1.1% | 0.771 | 0.731 | `PASS` -> `PASS` |
| `material_shortfall.overlap_alloy` | 0.311 | 0.303 | -0.008 | -2.5% | 0.433 | 0.454 | `PASS` -> `PASS` |
| `material_shortfall.carried_unknown` | 0.124 | 0.119 | -0.005 | -3.8% | 0.207 | 0.182 | `PASS` -> `PASS` |
| `inventory_aggregation.ingest_containers` | 0.386 | 0.384 | -0.001 | -0.3% | 0.514 | 0.512 | `PASS` -> `PASS` |
| `inventory_aggregation.count_concrete` | 0.009 | 0.009 | +0.000 | +0.2% | 0.022 | 0.017 | `PASS` -> `PASS` |
| `inventory_aggregation.count_tag_1000` | 0.043 | 0.044 | +0.001 | +2.4% | 0.108 | 0.090 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_full` | 0.052 | 0.048 | -0.004 | -6.9% | 0.155 | 0.167 | `PASS` -> `PASS` |
| `inventory_aggregation.inspect_filtered` | 0.007 | 0.007 | -0.000 | -2.4% | 0.025 | 0.020 | `PASS` -> `PASS` |
| `evidence_generation.held_item` | 0.487 | 0.481 | -0.006 | -1.3% | 0.582 | 0.556 | `PASS` -> `PASS` |
| `evidence_generation.item_uses` | 0.482 | 0.482 | +0.000 | +0.0% | 0.625 | 0.616 | `PASS` -> `PASS` |
| `evidence_generation.crafting_recipe` | 0.104 | 0.096 | -0.009 | -8.3% | 0.126 | 0.112 | `PASS` -> `PASS` |
| `evidence_generation.material_shortfall` | 0.133 | 0.115 | -0.017 | -13.0% | 0.164 | 0.144 | `PASS` -> `PASS` |
| `evidence_generation.item_count` | 0.079 | 0.074 | -0.005 | -6.1% | 0.102 | 0.100 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_65` | 0.076 | 0.069 | -0.007 | -8.8% | 0.099 | 0.094 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_129` | 0.082 | 0.078 | -0.004 | -5.1% | 0.087 | 0.100 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_256` | 0.111 | 0.103 | -0.007 | -6.5% | 0.127 | 0.126 | `PASS` -> `PASS` |
| `evidence_generation.item_count_tag_1000` | 0.272 | 0.167 | -0.104 | -38.4% | 0.292 | 0.189 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents` | 0.063 | 0.061 | -0.001 | -2.4% | 0.091 | 0.080 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_unopened_loot` | 0.052 | 0.050 | -0.002 | -4.0% | 0.066 | 0.066 | `PASS` -> `PASS` |
| `evidence_generation.chest_contents_historical_double` | 0.079 | 0.070 | -0.010 | -12.2% | 0.131 | 0.106 | `PASS` -> `PASS` |
| `evidence_generation.identify_held_mod` | 0.292 | 0.278 | -0.014 | -4.8% | 0.400 | 0.404 | `PASS` -> `PASS` |
| `evidence_generation.targeted_block` | 0.205 | 0.204 | -0.001 | -0.4% | 0.260 | 0.236 | `PASS` -> `PASS` |
| `evidence_generation.targeted_entity` | 0.298 | 0.275 | -0.023 | -7.6% | 0.339 | 0.342 | `PASS` -> `PASS` |
| `evidence_generation.exploration` | 0.199 | 0.194 | -0.006 | -2.8% | 0.233 | 0.222 | `PASS` -> `PASS` |
| `evidence_generation.machine_processing` | 0.384 | 0.358 | -0.026 | -6.7% | 0.681 | 0.672 | `PASS` -> `PASS` |
| `evidence_generation.process_heating` | 0.026 | 0.026 | -0.000 | -0.2% | 0.032 | 0.031 | `PASS` -> `PASS` |
| `evidence_generation.output_probability` | 0.028 | 0.028 | +0.000 | +0.0% | 0.035 | 0.041 | `PASS` -> `PASS` |
| `evidence_generation.recipe_diagnosis` | 0.096 | 0.087 | -0.008 | -8.8% | 0.128 | 0.112 | `PASS` -> `PASS` |
| `planning.prepare_turn_passthrough` | 0.026 | 0.026 | +0.000 | +1.2% | 0.040 | 0.039 | `PASS` -> `PASS` |
| `planning.prepare_turn_open_ended` | 4.081 | 3.907 | -0.174 | -4.3% | 4.654 | 4.841 | `PASS` -> `PASS` |
| `planning_tool.inspect_target` | 0.115 | 0.035 | -0.080 | -69.7% | 0.149 | 0.054 | `PASS` -> `PASS` |
| `planning_tool.inspect_held_item` | 0.016 | 0.015 | -0.002 | -10.0% | 0.034 | 0.031 | `PASS` -> `PASS` |
| `planning_tool.identify_mod` | 0.030 | 0.028 | -0.002 | -5.7% | 0.058 | 0.056 | `PASS` -> `PASS` |
| `planning_tool.query_inventory` | 0.065 | 0.059 | -0.006 | -9.4% | 0.085 | 0.079 | `PASS` -> `PASS` |
| `planning_tool.query_inventory_tag_1000` | 0.156 | 0.114 | -0.042 | -26.9% | 0.176 | 0.131 | `PASS` -> `PASS` |
| `planning_tool.query_recipe` | 0.023 | 0.019 | -0.003 | -13.9% | 0.039 | 0.049 | `PASS` -> `PASS` |
| `planning_tool.query_recipe_cached_hit` | 0.002 | 0.002 | -0.000 | -3.2% | 0.006 | 0.004 | `PASS` -> `PASS` |
| `planning_tool.query_item_uses` | 0.052 | 0.047 | -0.005 | -9.1% | 0.068 | 0.066 | `PASS` -> `PASS` |
| `planning_tool.query_observations` | 0.038 | 0.036 | -0.002 | -4.3% | 0.069 | 0.064 | `PASS` -> `PASS` |
| `planning_tool.find_cross_mod_links` | 0.120 | 0.126 | +0.006 | +5.3% | 0.226 | 0.200 | `PASS` -> `PASS` |
| `serialization_size.gson_bundle` | 0.058 | 0.044 | -0.014 | -23.8% | 0.073 | 0.055 | `PASS` -> `PASS` |
| `serialization_size.openai_http_loopback` | 6.962 | 6.934 | -0.028 | -0.4% | 7.052 | 7.074 | `PASS` -> `PASS` |

