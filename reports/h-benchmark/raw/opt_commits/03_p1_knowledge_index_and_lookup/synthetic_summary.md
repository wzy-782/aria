# 03_p1_knowledge_index_and_lookup — Pure-Java Synthetic (S / M / L) Before vs. After Measurement

- **Baseline**: `main` `50ca491` (`reports/h-benchmark/raw/main-50ca491/bench/{small,medium,large}/`)
- **Candidate**: `3d65b39+P1-final(working-tree)` (`-Xms512m -Xmx2g -XX:+UseG1GC`)
- **small**: `warm=62/62 PASS`, `cold=62/62 PASS`, `output_diffs=0`, `distinct_cold_pids=True` (`[1983786, 1983845, 1983909, 1983971, 1984032]`), `regressions(>10%)=18` (`material(>0.1ms)=4`)
- **medium**: `warm=62/62 PASS`, `cold=62/62 PASS`, `output_diffs=0`, `distinct_cold_pids=True` (`[1984219, 1984291, 1984378, 1984453, 1984523]`), `regressions(>10%)=17` (`material(>0.1ms)=6`)
- **large**: `warm=62/62 PASS`, `cold=62/62 PASS`, `output_diffs=0`, `distinct_cold_pids=True` (`[1984774, 1984885, 1985023, 1985137, 1985255]`), `regressions(>10%)=22` (`material(>0.1ms)=8`)

## 1. GC-Settled Retained Heap vs. Transient Peak (MiB)

| Tier | Base Cold Retained (Med, N=5) | Opt Cold Retained (Med, N=5) | Delta | Opt Cold Raw (MiB) | Base Warm Retained (Med, N=3) | Opt Warm Retained (Med, N=3) | Delta | Warm Peak After (base -> opt MiB) |
|---|---:|---:|---:|---|---:|---:|---:|---|
| `small` | 4.861 | 2.000 | -58.86% | `[2.001, 2.0, 2.0, 2.0, 2.0]` | 4.861 | 2.001 | -58.84% | 477.1 -> 430.7 |
| `medium` | 21.314 | 9.138 | -57.13% | `[9.138, 9.138, 9.138, 9.138, 9.138]` | 21.312 | 9.134 | -57.14% | 515.0 -> 742.0 |
| `large` | 41.812 | 16.904 | -59.57% | `[16.904, 16.903, 16.931, 16.93, 16.904]` | 41.812 | 16.872 | -59.65% | 798.0 -> 725.4 |

## 2. Large Tier Headline Warm Comparison (Base `50ca491` vs Candidate)

| Operation | N | Base P50 (ms) | Opt P50 (ms) | P50 Delta | Speedup | Base P95 (ms) | Opt P95 (ms) | P95 Delta | Opt Max (ms) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 10 | 1510.663 | 326.656 | -78.38% | 4.62x | 1529.803 | 361.533 | -76.37% | 373.518 | 60/559ms -> 5/58ms |
| `reload_index` | 10 | 1512.256 | 305.949 | -79.77% | 4.94x | 1530.749 | 316.957 | -79.29% | 320.581 | 60/598ms -> 7/41ms |
| `item_lookup.exact_id` | 40 | 0.2004 | 0.0127 | -93.67% | 15.80x | 0.3477 | 0.0271 | -92.20% | 0.0394 | 0/0ms -> 0/0ms |
| `item_uses.iron_ingot` | 40 | 0.2416 | 0.0344 | -85.75% | 7.02x | 0.2954 | 0.0629 | -78.71% | 0.1066 | 0/0ms -> 0/0ms |
| `item_uses.t1000_item_000` | 40 | 12.579 | 0.0484 | -99.62% | 259.98x | 13.004 | 0.0812 | -99.38% | 0.1348 | 1/11ms -> 0/0ms |
| `item_uses.t256_item_000` | 40 | 3.1370 | 0.0487 | -98.45% | 64.37x | 3.3699 | 0.0647 | -98.08% | 0.0761 | 1/1ms -> 0/0ms |
| `item_uses.tag_1000` | 15 | 1.5946 | 0.2237 | -85.97% | 7.13x | 3.1256 | 0.2605 | -91.66% | 0.2639 | 0/0ms -> 0/0ms |
| `find_recipes.out_tag_1000` | 40 | 3.5103 | 0.0775 | -97.79% | 45.31x | 3.7039 | 0.1023 | -97.24% | 0.1349 | 1/2ms -> 0/0ms |
| `find_recipes.shield` | 40 | 0.0054 | 0.0058 | +6.80% | 0.94x | 0.0087 | 0.0291 | +234.99% | 0.0473 | 0/0ms -> 0/0ms |
| `material_shortfall.shield` | 40 | 6.9047 | 6.6148 | -4.20% | 1.04x | 8.2247 | 6.8699 | -16.47% | 12.490 | 0/0ms -> 1/5ms |
| `material_shortfall.tag_65` | 12 | 10.799 | 4.2751 | -60.41% | 2.53x | 10.934 | 4.4311 | -59.47% | 4.4670 | 0/0ms -> 0/0ms |
| `material_shortfall.tag_129` | 12 | 10.591 | 4.1005 | -61.28% | 2.58x | 12.737 | 4.2480 | -66.65% | 4.3604 | 1/4ms -> 0/0ms |
| `material_shortfall.tag_256` | 12 | 10.606 | 4.3357 | -59.12% | 2.45x | 10.641 | 4.3663 | -58.97% | 4.3734 | 0/0ms -> 0/0ms |
| `material_shortfall.tag_1000` | 12 | 14.223 | 8.6821 | -38.96% | 1.64x | 18.029 | 10.898 | -39.55% | 12.463 | 2/5ms -> 1/4ms |
| `material_shortfall.overlap_alloy` | 40 | 6.5683 | 6.9126 | +5.24% | 0.95x | 6.8171 | 7.1568 | +4.98% | 11.244 | 1/1ms -> 1/3ms |
| `evidence_generation.item_uses` | 40 | 10.307 | 1.3525 | -86.88% | 7.62x | 11.336 | 1.5319 | -86.49% | 1.5717 | 3/5ms -> 0/0ms |
| `evidence_generation.item_count_tag_1000` | 12 | 8.1808 | 8.6918 | +6.25% | 0.94x | 8.2130 | 8.7527 | +6.57% | 8.7583 | 0/0ms -> 0/0ms |
| `evidence_generation.material_shortfall` | 40 | 6.0771 | 6.6518 | +9.46% | 0.91x | 6.2101 | 7.6733 | +23.56% | 12.077 | 0/0ms -> 3/6ms |
| `evidence_generation.recipe_diagnosis` | 40 | 6.0872 | 6.4874 | +6.57% | 0.94x | 6.9766 | 6.8165 | -2.30% | 9.9913 | 2/4ms -> 1/2ms |
| `inventory_aggregation.ingest_containers` | 15 | 40.261 | 40.568 | +0.76% | 0.99x | 44.653 | 46.023 | +3.07% | 46.506 | 4/10ms -> 6/13ms |
| `inventory_aggregation.inspect_full` | 40 | 5.0577 | 5.2559 | +3.92% | 0.96x | 5.8507 | 7.0426 | +20.37% | 11.927 | 1/3ms -> 3/9ms |
| `inventory_aggregation.inspect_filtered` | 40 | 3.9054 | 4.8674 | +24.63% | 0.80x | 4.0386 | 4.9714 | +23.10% | 5.7225 | 1/4ms -> 0/0ms |
| `planning.prepare_turn_passthrough` | 40 | 0.0273 | 0.0276 | +0.90% | 0.99x | 0.0506 | 0.0411 | -18.71% | 0.0507 | 0/0ms -> 0/0ms |
| `planning.prepare_turn_open_ended` | 15 | 31.860 | 9.9232 | -68.85% | 3.21x | 35.082 | 10.825 | -69.14% | 11.518 | 2/7ms -> 0/0ms |
| `planning_tool.query_inventory` | 40 | 2.6817 | 2.9583 | +10.32% | 0.91x | 2.9935 | 3.1396 | +4.88% | 3.2611 | 1/2ms -> 0/0ms |
| `planning_tool.query_inventory_tag_1000` | 15 | 8.1995 | 8.7976 | +7.30% | 0.93x | 8.4140 | 8.8755 | +5.48% | 8.8855 | 1/1ms -> 0/0ms |
| `planning_tool.query_item_uses` | 40 | 0.1263 | 0.0539 | -57.33% | 2.34x | 0.1588 | 0.0903 | -43.14% | 0.3244 | 0/0ms -> 0/0ms |
| `planning_tool.find_cross_mod_links` | 15 | 0.2731 | 0.1302 | -52.32% | 2.10x | 0.3284 | 0.1608 | -51.04% | 0.1819 | 0/0ms -> 0/0ms |

## 3. Cold Fresh-JVM Comparison on Large Tier (N=5 Raw, P95 = N/A)

| Operation | Base Raw (ms) | Opt Raw (ms) | Base Med | Opt Med | Delta | GC (base -> opt) |
|---|---|---|---:|---:|---:|---|
| `index_build` | `[2019.4934, 1886.4975, 2049.6226, 2326.2557, 1914.0758]` | `[786.7758, 559.5856, 617.0458, 636.8761, 605.9242]` | 2019.493 | 617.046 | -69.45% | 40/330ms -> 5/39ms |
| `reload_index` | `[1611.1426, 1658.3646, 1752.531, 1871.5673, 1682.1163]` | `[371.8499, 380.127, 388.0827, 386.2541, 386.3943]` | 1682.116 | 386.254 | -77.04% | 35/372ms -> 5/26ms |
| `item_uses.t1000_item_000` | `[33.3751, 33.2236, 31.1081, 32.6288, 31.5071]` | `[0.3019, 0.2598, 0.3101, 0.2695, 0.2838]` | 32.629 | 0.2838 | -99.13% | 0/0ms -> 0/0ms |
| `find_recipes.out_tag_1000` | `[4.7521, 5.0378, 4.5037, 4.6632, 4.5765]` | `[1.6076, 1.6183, 1.5806, 1.7838, 1.6574]` | 4.6632 | 1.6183 | -65.30% | 0/0ms -> 0/0ms |
| `material_shortfall.tag_1000` | `[17.7911, 18.6198, 18.2608, 17.4426, 22.326]` | `[12.6508, 12.4869, 12.3608, 13.3168, 13.1006]` | 18.261 | 12.651 | -30.72% | 0/0ms -> 0/0ms |
| `evidence_generation.item_uses` | `[23.2757, 24.5702, 23.2116, 25.0882, 21.7512]` | `[13.3917, 11.2165, 13.9727, 12.567, 14.1446]` | 23.276 | 13.392 | -42.46% | 0/0ms -> 0/0ms |
| `evidence_generation.item_count_tag_1000` | `[11.2732, 11.4265, 11.183, 11.2989, 11.6891]` | `[9.9022, 11.2608, 9.7639, 10.1858, 10.6023]` | 11.299 | 10.186 | -9.85% | 0/0ms -> 0/0ms |
| `inventory_aggregation.ingest_containers` | `[102.5775, 80.6385, 112.9893, 116.9592, 115.7]` | `[101.1975, 102.0446, 107.4596, 108.1544, 104.0491]` | 112.989 | 104.049 | -7.91% | 4/78ms -> 5/28ms |
| `planning.prepare_turn_open_ended` | `[78.3058, 82.6835, 75.1885, 80.9882, 77.7692]` | `[49.7393, 50.9242, 49.4341, 51.8374, 51.308]` | 78.306 | 50.924 | -34.97% | 0/0ms -> 0/0ms |

## 4. S / M / L Warm Scaling Summary (Selected Key Ops)

| Operation | Small P50 / P95 (ms) | Medium P50 / P95 (ms) | Large P50 / P95 (ms) | Large/Small P50 Ratio (base -> opt) |
|---|---:|---:|---:|---|
| `index_build` | 25.289 / 31.764 | 145.058 / 161.928 | 326.656 / 361.533 | 10.6x -> 12.9x |
| `reload_index` | 22.432 / 23.616 | 144.064 / 150.347 | 305.949 / 316.957 | 12.1x -> 13.6x |
| `item_lookup.exact_id` | 0.0096 / 0.0201 | 0.0114 / 0.0234 | 0.0127 / 0.0271 | 5.5x -> 1.3x |
| `item_uses.iron_ingot` | 0.0184 / 0.0300 | 0.0275 / 0.0415 | 0.0344 / 0.0629 | 6.1x -> 1.9x |
| `item_uses.t1000_item_000` | 0.0043 / 0.0128 | 0.0140 / 0.0404 | 0.0484 / 0.0812 | 3.3x -> 11.3x |
| `item_uses.t256_item_000` | 0.0069 / 0.0103 | 0.0210 / 0.0421 | 0.0487 / 0.0647 | 1.1x -> 7.1x |
| `item_uses.tag_1000` | 0.0464 / 0.0629 | 0.0514 / 0.1816 | 0.2237 / 0.2605 | 4.4x -> 4.8x |
| `find_recipes.out_tag_1000` | 0.0634 / 0.1412 | 0.0637 / 0.1105 | 0.0775 / 0.1023 | 1.2x -> 1.2x |
| `find_recipes.shield` | 0.0048 / 0.0068 | 0.0052 / 0.0172 | 0.0058 / 0.0291 | 1.0x -> 1.2x |
| `material_shortfall.shield` | 0.8347 / 1.0414 | 1.7470 / 1.8662 | 6.6148 / 6.8699 | 12.6x -> 7.9x |
| `material_shortfall.tag_65` | 0.6726 / 0.7212 | 1.3848 / 1.4894 | 4.2751 / 4.4311 | 1.7x -> 6.4x |
| `material_shortfall.tag_129` | 0.6702 / 0.7175 | 1.3816 / 1.4723 | 4.1005 / 4.2480 | 1.7x -> 6.1x |
| `material_shortfall.tag_256` | 0.7130 / 0.7519 | 1.4335 / 1.5175 | 4.3357 / 4.3663 | 1.6x -> 6.1x |
| `material_shortfall.tag_1000` | 1.2336 / 1.6141 | 2.5918 / 3.0613 | 8.6821 / 10.898 | 2.1x -> 7.0x |
| `material_shortfall.overlap_alloy` | 0.5560 / 0.6294 | 1.8480 / 2.0166 | 6.9126 / 7.1568 | 13.1x -> 12.4x |
| `evidence_generation.item_uses` | 0.2462 / 0.4025 | 0.5519 / 0.6317 | 1.3525 / 1.5319 | 14.4x -> 5.5x |
| `evidence_generation.item_count_tag_1000` | 1.1263 / 1.1615 | 2.6616 / 2.7287 | 8.6918 / 8.7527 | 9.2x -> 7.7x |
| `evidence_generation.material_shortfall` | 0.4341 / 0.4624 | 1.6111 / 1.6554 | 6.6518 / 7.6733 | 12.2x -> 15.3x |
| `evidence_generation.recipe_diagnosis` | 0.4203 / 0.5008 | 1.5912 / 1.6320 | 6.4874 / 6.8165 | 15.7x -> 15.4x |
| `inventory_aggregation.ingest_containers` | 0.3080 / 0.4056 | 2.4615 / 2.7450 | 40.568 / 46.023 | 133.8x -> 131.7x |
| `inventory_aggregation.inspect_full` | 0.2501 / 0.3269 | 1.0784 / 1.1439 | 5.2559 / 7.0426 | 22.0x -> 21.0x |
| `inventory_aggregation.inspect_filtered` | 0.2799 / 0.5586 | 1.1800 / 1.4251 | 4.8674 / 4.9714 | 14.5x -> 17.4x |
| `planning.prepare_turn_passthrough` | 0.0265 / 0.0594 | 0.0263 / 0.0342 | 0.0276 / 0.0411 | 1.0x -> 1.0x |
| `planning.prepare_turn_open_ended` | 4.2072 / 4.9990 | 5.0511 / 6.1894 | 9.9232 / 10.825 | 1.5x -> 2.4x |
| `planning_tool.query_inventory` | 0.2099 / 0.2637 | 0.7104 / 0.7392 | 2.9583 / 3.1396 | 13.4x -> 14.1x |
| `planning_tool.query_inventory_tag_1000` | 0.9336 / 1.7278 | 2.4406 / 2.4695 | 8.7976 / 8.8755 | 7.5x -> 9.4x |
| `planning_tool.query_item_uses` | 0.0419 / 0.0556 | 0.0427 / 0.0596 | 0.0539 / 0.0903 | 2.6x -> 1.3x |
| `planning_tool.find_cross_mod_links` | 0.1136 / 0.1740 | 0.1126 / 0.1914 | 0.1302 / 0.1608 | 2.5x -> 1.1x |

## 5. Regression Check Across All 62 Ops x 3 Tiers (`> 10%` on P50 or P95)

### Tier `small` (`18` raw flags / `4` material `> 0.1 ms` flags)

| Operation | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---:|---:|---:|---:|---:|---:|
| `item_lookup.display_name` | 0.0038 | 0.0056 | +46.83% (0.0018 ms) | 0.0238 | 0.0216 | -9.11% (-0.0022 ms) |
| `item_lookup.tag_65` | 0.0044 | 0.0050 | +13.16% (0.0006 ms) | 0.0059 | 0.0179 | +201.84% (0.012 ms) |
| `find_recipes.iron_pickaxe` | 0.0083 | 0.0066 | -20.37% (-0.0017 ms) | 0.0105 | 0.0175 | +66.23% (0.007 ms) |
| `material_shortfall.shield` | 0.5481 | 0.8347 | +52.29% (0.2866 ms) | 0.7296 | 1.0414 | +42.74% (0.3118 ms) |
| `material_shortfall.overlap_alloy` | 0.5031 | 0.5560 | +10.52% (0.0529 ms) | 0.5758 | 0.6294 | +9.32% (0.0536 ms) |
| `inventory_aggregation.count_concrete` | 0.0336 | 0.1002 | +198.73% (0.0667 ms) | 0.0475 | 0.1698 | +257.24% (0.1222 ms) |
| `evidence_generation.item_count_tag_65` | 0.2597 | 0.2888 | +11.19% (0.0291 ms) | 0.3286 | 0.3139 | -4.47% (-0.0147 ms) |
| `evidence_generation.item_count_tag_129` | 0.2531 | 0.3098 | +22.38% (0.0566 ms) | 0.2829 | 0.3455 | +22.15% (0.0627 ms) |
| `evidence_generation.item_count_tag_256` | 0.3076 | 0.3801 | +23.54% (0.0724 ms) | 0.3294 | 0.3989 | +21.13% (0.0696 ms) |
| `evidence_generation.item_count_tag_1000` | 0.8869 | 1.1263 | +27.00% (0.2394 ms) | 0.9076 | 1.1615 | +27.98% (0.254 ms) |
| `evidence_generation.targeted_block` | 0.1920 | 0.1904 | -0.84% (-0.0016 ms) | 0.2165 | 0.2470 | +14.08% (0.0305 ms) |
| `evidence_generation.exploration` | 0.1779 | 0.1890 | +6.21% (0.011 ms) | 0.2128 | 0.2352 | +10.52% (0.0224 ms) |
| `evidence_generation.machine_processing` | 0.1656 | 0.1950 | +17.77% (0.0294 ms) | 0.2020 | 0.2281 | +12.94% (0.0261 ms) |
| `evidence_generation.process_heating` | 0.0260 | 0.0259 | -0.58% (-0.0001 ms) | 0.0339 | 0.0433 | +27.66% (0.0094 ms) |
| `planning_tool.inspect_held_item` | 0.0182 | 0.0181 | -0.66% (-0.0001 ms) | 0.0386 | 0.0493 | +27.77% (0.0107 ms) |
| `planning_tool.query_inventory` | 0.1994 | 0.2099 | +5.27% (0.0105 ms) | 0.2293 | 0.2637 | +14.98% (0.0344 ms) |
| `planning_tool.query_inventory_tag_1000` | 1.0988 | 0.9336 | -15.04% (-0.1652 ms) | 1.1365 | 1.7278 | +52.03% (0.5913 ms) |
| `planning_tool.query_observations` | 0.0336 | 0.0349 | +3.79% (0.0013 ms) | 0.0517 | 0.0665 | +28.66% (0.0148 ms) |

### Tier `medium` (`17` raw flags / `6` material `> 0.1 ms` flags)

| Operation | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---:|---:|---:|---:|---:|---:|
| `item_lookup.display_name` | 0.0040 | 0.0061 | +53.06% (0.0021 ms) | 0.0213 | 0.0158 | -25.63% (-0.0055 ms) |
| `item_lookup.tag_65` | 0.0051 | 0.0067 | +32.16% (0.0016 ms) | 0.0195 | 0.0225 | +15.06% (0.0029 ms) |
| `item_lookup.tag_129` | 0.0069 | 0.0073 | +6.55% (0.0005 ms) | 0.0083 | 0.0128 | +55.12% (0.0045 ms) |
| `find_recipes.iron_pickaxe` | 0.0082 | 0.0077 | -6.56% (-0.0005 ms) | 0.0142 | 0.0176 | +23.42% (0.0033 ms) |
| `find_recipes.shield` | 0.0053 | 0.0052 | -2.35% (-0.0001 ms) | 0.0064 | 0.0172 | +166.49% (0.0107 ms) |
| `material_shortfall.overlap_alloy` | 1.7083 | 1.8480 | +8.18% (0.1397 ms) | 1.8054 | 2.0166 | +11.70% (0.2112 ms) |
| `material_shortfall.carried_unknown` | 1.3779 | 2.2903 | +66.22% (0.9124 ms) | 2.4694 | 2.7475 | +11.26% (0.2782 ms) |
| `inventory_aggregation.count_concrete` | 0.1085 | 0.1445 | +33.26% (0.0361 ms) | 0.1284 | 0.1622 | +26.28% (0.0337 ms) |
| `evidence_generation.crafting_recipe` | 0.7520 | 0.7908 | +5.15% (0.0387 ms) | 0.7803 | 1.0095 | +29.37% (0.2292 ms) |
| `evidence_generation.item_count` | 0.7090 | 0.7889 | +11.27% (0.0799 ms) | 0.7313 | 1.5948 | +118.09% (0.8635 ms) |
| `evidence_generation.item_count_tag_129` | 0.9282 | 1.0223 | +10.14% (0.0941 ms) | 0.9500 | 1.0491 | +10.43% (0.0991 ms) |
| `evidence_generation.item_count_tag_1000` | 2.3545 | 2.6616 | +13.04% (0.3071 ms) | 2.3773 | 2.7287 | +14.78% (0.3514 ms) |
| `evidence_generation.targeted_block` | 0.1871 | 0.2070 | +10.59% (0.0198 ms) | 0.2371 | 0.2341 | -1.29% (-0.003 ms) |
| `evidence_generation.exploration` | 0.2438 | 0.2767 | +13.52% (0.033 ms) | 0.2912 | 0.3414 | +17.21% (0.0501 ms) |
| `planning_tool.query_inventory_tag_1000` | 2.1729 | 2.4406 | +12.32% (0.2676 ms) | 2.1913 | 2.4695 | +12.69% (0.2782 ms) |
| `planning_tool.query_recipe` | 0.0209 | 0.0184 | -12.17% (-0.0025 ms) | 0.0339 | 0.0396 | +16.93% (0.0057 ms) |
| `planning_tool.query_recipe_cached_hit` | 0.0018 | 0.0017 | -4.14% (-0.0001 ms) | 0.0026 | 0.0034 | +31.43% (0.0008 ms) |

### Tier `large` (`22` raw flags / `8` material `> 0.1 ms` flags)

| Operation | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---:|---:|---:|---:|---:|---:|
| `item_lookup.display_name` | 0.0040 | 0.0075 | +88.00% (0.0035 ms) | 0.0158 | 0.0150 | -5.63% (-0.0009 ms) |
| `item_lookup.tag_65` | 0.0057 | 0.0125 | +118.10% (0.0068 ms) | 0.0308 | 0.0294 | -4.68% (-0.0014 ms) |
| `item_lookup.tag_129` | 0.0090 | 0.0205 | +128.69% (0.0116 ms) | 0.0229 | 0.0325 | +42.02% (0.0096 ms) |
| `item_lookup.tag_256` | 0.0101 | 0.0099 | -1.54% (-0.0002 ms) | 0.0108 | 0.0165 | +53.09% (0.0057 ms) |
| `item_lookup.tag_1000` | 0.0359 | 0.0350 | -2.49% (-0.0009 ms) | 0.0493 | 0.0558 | +13.09% (0.0065 ms) |
| `find_recipes.shield` | 0.0054 | 0.0058 | +6.80% (0.0004 ms) | 0.0087 | 0.0291 | +234.99% (0.0204 ms) |
| `material_shortfall.iron_pickaxe` | 3.2435 | 3.5421 | +9.21% (0.2986 ms) | 3.4306 | 7.1453 | +108.28% (3.7147 ms) |
| `inventory_aggregation.count_concrete` | 0.5008 | 0.6299 | +25.78% (0.1291 ms) | 0.5164 | 0.6425 | +24.41% (0.126 ms) |
| `inventory_aggregation.inspect_full` | 5.0577 | 5.2559 | +3.92% (0.1983 ms) | 5.8507 | 7.0426 | +20.37% (1.1919 ms) |
| `inventory_aggregation.inspect_filtered` | 3.9054 | 4.8674 | +24.63% (0.962 ms) | 4.0386 | 4.9714 | +23.10% (0.9328 ms) |
| `evidence_generation.crafting_recipe` | 2.8826 | 3.1768 | +10.21% (0.2942 ms) | 3.9684 | 4.1939 | +5.68% (0.2254 ms) |
| `evidence_generation.material_shortfall` | 6.0771 | 6.6518 | +9.46% (0.5747 ms) | 6.2101 | 7.6733 | +23.56% (1.4632 ms) |
| `evidence_generation.item_count_tag_256` | 3.8700 | 4.1335 | +6.81% (0.2635 ms) | 3.9367 | 5.5721 | +41.54% (1.6354 ms) |
| `evidence_generation.targeted_block` | 0.2121 | 0.2375 | +11.93% (0.0253 ms) | 0.2852 | 0.3073 | +7.72% (0.022 ms) |
| `evidence_generation.exploration` | 0.4594 | 0.5331 | +16.03% (0.0736 ms) | 0.5250 | 0.6101 | +16.21% (0.0851 ms) |
| `evidence_generation.output_probability` | 0.0307 | 0.0318 | +3.71% (0.0011 ms) | 0.0434 | 0.0515 | +18.68% (0.0081 ms) |
| `planning_tool.inspect_target` | 0.0362 | 0.0351 | -3.08% (-0.0011 ms) | 0.0559 | 0.0692 | +23.91% (0.0134 ms) |
| `planning_tool.identify_mod` | 0.0297 | 0.0263 | -11.37% (-0.0034 ms) | 0.0431 | 0.0491 | +13.84% (0.006 ms) |
| `planning_tool.query_inventory` | 2.6817 | 2.9583 | +10.32% (0.2767 ms) | 2.9935 | 3.1396 | +4.88% (0.1461 ms) |
| `planning_tool.query_recipe_cached_hit` | 0.0023 | 0.0022 | -3.95% (-0.0001 ms) | 0.0113 | 0.0222 | +96.43% (0.0109 ms) |
| `planning_tool.query_observations` | 0.0395 | 0.0392 | -0.81% (-0.0003 ms) | 0.0554 | 0.0641 | +15.65% (0.0087 ms) |
| `serialization_size.gson_bundle` | 0.0543 | 0.0643 | +18.41% (0.01 ms) | 0.0748 | 0.0908 | +21.42% (0.016 ms) |
