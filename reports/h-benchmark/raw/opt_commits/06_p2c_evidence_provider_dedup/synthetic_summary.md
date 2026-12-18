# 06_p2c_evidence_provider_dedup — Pure-Java Synthetic (S / M / L) Before vs. After Measurement

- **Baseline**: `main` `50ca491` (`reports/h-benchmark/raw/main-50ca491/bench/{small,medium,large}/`)
- **Candidate**: `86eaee7+P2c(working-tree)` (`-Xms512m -Xmx2g -XX:+UseG1GC`)
- **small**: `warm=62/62 PASS`, `cold=62/62 PASS`, `output_diffs=0`, `distinct_cold_pids=True` (`[2019759, 2019839, 2019904, 2019964, 2020026]`), `regressions(>10%)=11` (`material(>0.1ms)=2`)
- **medium**: `warm=62/62 PASS`, `cold=62/62 PASS`, `output_diffs=0`, `distinct_cold_pids=True` (`[2020223, 2020295, 2020368, 2020441, 2020512]`), `regressions(>10%)=10` (`material(>0.1ms)=2`)
- **large**: `warm=62/62 PASS`, `cold=62/62 PASS`, `output_diffs=0`, `distinct_cold_pids=True` (`[2020778, 2020888, 2021003, 2021120, 2021235]`), `regressions(>10%)=8` (`material(>0.1ms)=0`)

## 1. GC-Settled Retained Heap vs. Transient Peak (MiB)

| Tier | Base Cold Retained (Med, N=5) | Opt Cold Retained (Med, N=5) | Delta | Opt Cold Raw (MiB) | Base Warm Retained (Med, N=3) | Opt Warm Retained (Med, N=3) | Delta | Warm Peak After (base -> opt MiB) |
|---|---:|---:|---:|---|---:|---:|---:|---|
| `small` | 4.861 | 2.000 | -58.86% | `[2.0, 2.0, 2.0, 2.0, 2.0]` | 4.861 | 2.001 | -58.84% | 477.1 -> 481.5 |
| `medium` | 21.314 | 9.138 | -57.13% | `[9.138, 9.138, 9.139, 9.138, 9.138]` | 21.312 | 9.134 | -57.14% | 515.0 -> 835.1 |
| `large` | 41.812 | 16.904 | -59.57% | `[16.932, 16.904, 16.893, 16.847, 16.919]` | 41.812 | 16.876 | -59.64% | 798.0 -> 1064.3 |

## 2. Large Tier Headline Warm Comparison (Base `50ca491` vs Candidate)

| Operation | N | Base P50 (ms) | Opt P50 (ms) | P50 Delta | Speedup | Base P95 (ms) | Opt P95 (ms) | P95 Delta | Opt Max (ms) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 10 | 1510.663 | 360.830 | -76.11% | 4.19x | 1529.803 | 457.769 | -70.08% | 463.540 | 60/559ms -> 5/62ms |
| `reload_index` | 10 | 1512.256 | 323.374 | -78.62% | 4.68x | 1530.749 | 340.077 | -77.78% | 342.244 | 60/598ms -> 6/62ms |
| `item_lookup.exact_id` | 40 | 0.2004 | 0.0115 | -94.24% | 17.36x | 0.3477 | 0.0243 | -93.00% | 0.0424 | 0/0ms -> 0/0ms |
| `item_uses.iron_ingot` | 40 | 0.2416 | 0.0358 | -85.16% | 6.74x | 0.2954 | 0.0537 | -81.83% | 0.0828 | 0/0ms -> 0/0ms |
| `item_uses.t1000_item_000` | 40 | 12.579 | 0.0497 | -99.60% | 253.03x | 13.004 | 0.1136 | -99.13% | 0.2292 | 1/11ms -> 0/0ms |
| `item_uses.t256_item_000` | 40 | 3.1370 | 0.0480 | -98.47% | 65.34x | 3.3699 | 0.0610 | -98.19% | 0.0786 | 1/1ms -> 0/0ms |
| `item_uses.tag_1000` | 15 | 1.5946 | 0.2247 | -85.91% | 7.10x | 3.1256 | 0.2460 | -92.13% | 0.2475 | 0/0ms -> 0/0ms |
| `find_recipes.out_tag_1000` | 40 | 3.5103 | 0.0656 | -98.13% | 53.52x | 3.7039 | 0.0827 | -97.77% | 0.1408 | 1/2ms -> 0/0ms |
| `find_recipes.shield` | 40 | 0.0054 | 0.0057 | +5.42% | 0.95x | 0.0087 | 0.0166 | +91.60% | 0.0724 | 0/0ms -> 0/0ms |
| `material_shortfall.shield` | 40 | 6.9047 | 0.2291 | -96.68% | 30.14x | 8.2247 | 0.3783 | -95.40% | 0.4203 | 0/0ms -> 0/0ms |
| `material_shortfall.tag_65` | 12 | 10.799 | 0.4131 | -96.17% | 26.14x | 10.934 | 0.5016 | -95.41% | 0.5362 | 0/0ms -> 0/0ms |
| `material_shortfall.tag_129` | 12 | 10.591 | 0.2785 | -97.37% | 38.03x | 12.737 | 0.3436 | -97.30% | 0.3574 | 1/4ms -> 0/0ms |
| `material_shortfall.tag_256` | 12 | 10.606 | 0.2901 | -97.26% | 36.56x | 10.641 | 0.3627 | -96.59% | 0.3935 | 0/0ms -> 0/0ms |
| `material_shortfall.tag_1000` | 12 | 14.223 | 0.3674 | -97.42% | 38.71x | 18.029 | 0.4814 | -97.33% | 0.4948 | 2/5ms -> 0/0ms |
| `material_shortfall.overlap_alloy` | 40 | 6.5683 | 0.3777 | -94.25% | 17.39x | 6.8171 | 0.5244 | -92.31% | 0.6127 | 1/1ms -> 0/0ms |
| `evidence_generation.item_uses` | 40 | 10.307 | 0.9687 | -90.60% | 10.64x | 11.336 | 1.0625 | -90.63% | 1.1229 | 3/5ms -> 0/0ms |
| `evidence_generation.item_count_tag_1000` | 12 | 8.1808 | 0.1277 | -98.44% | 64.04x | 8.2130 | 0.1855 | -97.74% | 0.2206 | 0/0ms -> 0/0ms |
| `evidence_generation.material_shortfall` | 40 | 6.0771 | 0.1249 | -97.95% | 48.67x | 6.2101 | 0.1766 | -97.16% | 0.2135 | 0/0ms -> 0/0ms |
| `evidence_generation.recipe_diagnosis` | 40 | 6.0872 | 0.0973 | -98.40% | 62.53x | 6.9766 | 0.1237 | -98.23% | 0.1411 | 2/4ms -> 0/0ms |
| `inventory_aggregation.ingest_containers` | 15 | 40.261 | 0.9519 | -97.64% | 42.29x | 44.653 | 1.3967 | -96.87% | 1.4076 | 4/10ms -> 0/0ms |
| `inventory_aggregation.inspect_full` | 40 | 5.0577 | 0.1368 | -97.29% | 36.97x | 5.8507 | 0.1717 | -97.07% | 0.1926 | 1/3ms -> 0/0ms |
| `inventory_aggregation.inspect_filtered` | 40 | 3.9054 | 0.0070 | -99.82% | 555.54x | 4.0386 | 0.0189 | -99.53% | 0.0259 | 1/4ms -> 0/0ms |
| `planning.prepare_turn_passthrough` | 40 | 0.0273 | 0.0266 | -2.78% | 1.03x | 0.0506 | 0.0402 | -20.48% | 0.0711 | 0/0ms -> 0/0ms |
| `planning.prepare_turn_open_ended` | 15 | 31.860 | 5.2008 | -83.68% | 6.13x | 35.082 | 6.1773 | -82.39% | 6.3594 | 2/7ms -> 0/0ms |
| `planning_tool.query_inventory` | 40 | 2.6817 | 0.0823 | -96.93% | 32.59x | 2.9935 | 0.1208 | -95.96% | 0.1492 | 1/2ms -> 0/0ms |
| `planning_tool.query_inventory_tag_1000` | 15 | 8.1995 | 0.2006 | -97.55% | 40.88x | 8.4140 | 0.2539 | -96.98% | 0.2717 | 1/1ms -> 0/0ms |
| `planning_tool.query_item_uses` | 40 | 0.1263 | 0.0584 | -53.75% | 2.16x | 0.1588 | 0.0755 | -52.45% | 0.1146 | 0/0ms -> 0/0ms |
| `planning_tool.find_cross_mod_links` | 15 | 0.2731 | 0.1478 | -45.88% | 1.85x | 0.3284 | 0.1866 | -43.17% | 0.2186 | 0/0ms -> 0/0ms |

## 3. Cold Fresh-JVM Comparison on Large Tier (N=5 Raw, P95 = N/A)

| Operation | Base Raw (ms) | Opt Raw (ms) | Base Med | Opt Med | Delta | GC (base -> opt) |
|---|---|---|---:|---:|---:|---|
| `index_build` | `[2019.4934, 1886.4975, 2049.6226, 2326.2557, 1914.0758]` | `[736.8954, 774.7216, 574.332, 710.5175, 605.9482]` | 2019.493 | 710.518 | -64.82% | 40/330ms -> 6/48ms |
| `reload_index` | `[1611.1426, 1658.3646, 1752.531, 1871.5673, 1682.1163]` | `[460.4222, 395.6261, 388.7761, 397.1685, 386.218]` | 1682.116 | 395.626 | -76.48% | 35/372ms -> 4/15ms |
| `item_uses.t1000_item_000` | `[33.3751, 33.2236, 31.1081, 32.6288, 31.5071]` | `[0.3626, 0.3079, 0.3091, 0.317, 0.3236]` | 32.629 | 0.3170 | -99.03% | 0/0ms -> 0/0ms |
| `find_recipes.out_tag_1000` | `[4.7521, 5.0378, 4.5037, 4.6632, 4.5765]` | `[1.7629, 1.6111, 1.6899, 1.6523, 1.6366]` | 4.6632 | 1.6523 | -64.57% | 0/0ms -> 0/0ms |
| `material_shortfall.tag_1000` | `[17.7911, 18.6198, 18.2608, 17.4426, 22.326]` | `[1.158, 1.3101, 1.1499, 1.2284, 1.1094]` | 18.261 | 1.1580 | -93.66% | 0/0ms -> 0/0ms |
| `evidence_generation.item_uses` | `[23.2757, 24.5702, 23.2116, 25.0882, 21.7512]` | `[21.2186, 8.7581, 6.3577, 7.1712, 11.4475]` | 23.276 | 8.7581 | -62.37% | 0/0ms -> 0/0ms |
| `evidence_generation.item_count_tag_1000` | `[11.2732, 11.4265, 11.183, 11.2989, 11.6891]` | `[0.602, 0.4943, 0.4974, 0.5296, 0.5699]` | 11.299 | 0.5296 | -95.31% | 0/0ms -> 0/0ms |
| `inventory_aggregation.ingest_containers` | `[102.5775, 80.6385, 112.9893, 116.9592, 115.7]` | `[28.5778, 25.2009, 27.3279, 26.7583, 28.4694]` | 112.989 | 27.328 | -75.81% | 4/78ms -> 0/0ms |
| `planning.prepare_turn_open_ended` | `[78.3058, 82.6835, 75.1885, 80.9882, 77.7692]` | `[42.0905, 38.7052, 40.4077, 40.2596, 41.9074]` | 78.306 | 40.408 | -48.40% | 0/0ms -> 0/0ms |

## 4. S / M / L Warm Scaling Summary (Selected Key Ops)

| Operation | Small P50 / P95 (ms) | Medium P50 / P95 (ms) | Large P50 / P95 (ms) | Large/Small P50 Ratio (base -> opt) |
|---|---:|---:|---:|---|
| `index_build` | 28.465 / 32.123 | 142.964 / 176.895 | 360.830 / 457.769 | 10.6x -> 12.7x |
| `reload_index` | 24.478 / 27.166 | 140.565 / 142.697 | 323.374 / 340.077 | 12.1x -> 13.2x |
| `item_lookup.exact_id` | 0.0103 / 0.0268 | 0.0110 / 0.0218 | 0.0115 / 0.0243 | 5.5x -> 1.1x |
| `item_uses.iron_ingot` | 0.0188 / 0.0324 | 0.0268 / 0.0499 | 0.0358 / 0.0537 | 6.1x -> 1.9x |
| `item_uses.t1000_item_000` | 0.0044 / 0.0139 | 0.0208 / 0.0404 | 0.0497 / 0.1136 | 3.3x -> 11.3x |
| `item_uses.t256_item_000` | 0.0070 / 0.0127 | 0.0224 / 0.0433 | 0.0480 / 0.0610 | 1.1x -> 6.9x |
| `item_uses.tag_1000` | 0.0494 / 0.0589 | 0.0467 / 0.1068 | 0.2247 / 0.2460 | 4.4x -> 4.5x |
| `find_recipes.out_tag_1000` | 0.0643 / 0.1325 | 0.0635 / 0.1190 | 0.0656 / 0.0827 | 1.2x -> 1.0x |
| `find_recipes.shield` | 0.0050 / 0.0117 | 0.0049 / 0.0096 | 0.0057 / 0.0166 | 1.0x -> 1.1x |
| `material_shortfall.shield` | 0.1737 / 0.3528 | 0.1870 / 0.2960 | 0.2291 / 0.3783 | 12.6x -> 1.3x |
| `material_shortfall.tag_65` | 0.2791 / 0.3912 | 0.2940 / 0.4894 | 0.4131 / 0.5016 | 1.7x -> 1.5x |
| `material_shortfall.tag_129` | 0.4327 / 0.5229 | 0.2740 / 0.4498 | 0.2785 / 0.3436 | 1.7x -> 0.6x |
| `material_shortfall.tag_256` | 0.4530 / 0.4649 | 0.4717 / 0.5050 | 0.2901 / 0.3627 | 1.6x -> 0.6x |
| `material_shortfall.tag_1000` | 0.6718 / 0.9474 | 0.5645 / 0.7309 | 0.3674 / 0.4814 | 2.1x -> 0.5x |
| `material_shortfall.overlap_alloy` | 0.1907 / 0.2547 | 0.3034 / 0.4538 | 0.3777 / 0.5244 | 13.1x -> 2.0x |
| `evidence_generation.item_uses` | 0.2487 / 0.3708 | 0.4821 / 0.6161 | 0.9687 / 1.0625 | 14.4x -> 3.9x |
| `evidence_generation.item_count_tag_1000` | 0.3299 / 0.3546 | 0.1673 / 0.1892 | 0.1277 / 0.1855 | 9.2x -> 0.4x |
| `evidence_generation.material_shortfall` | 0.1154 / 0.1403 | 0.1154 / 0.1435 | 0.1249 / 0.1766 | 12.2x -> 1.1x |
| `evidence_generation.recipe_diagnosis` | 0.0866 / 0.1074 | 0.0873 / 0.1115 | 0.0973 / 0.1237 | 15.7x -> 1.1x |
| `inventory_aggregation.ingest_containers` | 0.1746 / 0.4510 | 0.3844 / 0.5122 | 0.9519 / 1.3967 | 133.8x -> 5.5x |
| `inventory_aggregation.inspect_full` | 0.0434 / 0.1377 | 0.0482 / 0.1665 | 0.1368 / 0.1717 | 22.0x -> 3.2x |
| `inventory_aggregation.inspect_filtered` | 0.0075 / 0.0162 | 0.0070 / 0.0199 | 0.0070 / 0.0189 | 14.5x -> 0.9x |
| `planning.prepare_turn_passthrough` | 0.0263 / 0.0639 | 0.0259 / 0.0394 | 0.0266 / 0.0402 | 1.0x -> 1.0x |
| `planning.prepare_turn_open_ended` | 4.0430 / 4.8144 | 3.9067 / 4.8407 | 5.2008 / 6.1773 | 1.5x -> 1.3x |
| `planning_tool.query_inventory` | 0.0617 / 0.0841 | 0.0587 / 0.0792 | 0.0823 / 0.1208 | 13.4x -> 1.3x |
| `planning_tool.query_inventory_tag_1000` | 0.2410 / 0.2606 | 0.1138 / 0.1312 | 0.2006 / 0.2539 | 7.5x -> 0.8x |
| `planning_tool.query_item_uses` | 0.0431 / 0.0564 | 0.0474 / 0.0660 | 0.0584 / 0.0755 | 2.6x -> 1.4x |
| `planning_tool.find_cross_mod_links` | 0.1226 / 0.1755 | 0.1262 / 0.2005 | 0.1478 / 0.1866 | 2.5x -> 1.2x |

## 5. Regression Check Across All 62 Ops x 3 Tiers (`> 10%` on P50 or P95)

### Tier `small` (`11` raw flags / `2` material `> 0.1 ms` flags)

| Operation | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---:|---:|---:|---:|---:|---:|
| `item_lookup.display_name` | 0.0038 | 0.0062 | +64.42% (0.0024 ms) | 0.0238 | 0.0256 | +7.46% (0.0018 ms) |
| `item_lookup.tag_65` | 0.0044 | 0.0050 | +12.15% (0.0005 ms) | 0.0059 | 0.0204 | +243.50% (0.0145 ms) |
| `find_recipes.iron_pickaxe` | 0.0083 | 0.0071 | -15.22% (-0.0013 ms) | 0.0105 | 0.0146 | +38.63% (0.0041 ms) |
| `inventory_aggregation.ingest_containers` | 0.3008 | 0.1746 | -41.96% (-0.1262 ms) | 0.3987 | 0.4510 | +13.11% (0.0523 ms) |
| `evidence_generation.held_item` | 0.2655 | 0.2422 | -8.76% (-0.0233 ms) | 0.3693 | 0.5810 | +57.34% (0.2118 ms) |
| `evidence_generation.exploration` | 0.1779 | 0.1685 | -5.30% (-0.0094 ms) | 0.2128 | 0.2490 | +17.01% (0.0362 ms) |
| `evidence_generation.process_heating` | 0.0260 | 0.0236 | -9.40% (-0.0024 ms) | 0.0339 | 0.0401 | +18.12% (0.0061 ms) |
| `planning_tool.inspect_held_item` | 0.0182 | 0.0187 | +2.52% (0.0005 ms) | 0.0386 | 0.0463 | +20.14% (0.0078 ms) |
| `planning_tool.query_recipe` | 0.0209 | 0.0195 | -6.40% (-0.0013 ms) | 0.0356 | 0.0393 | +10.45% (0.0037 ms) |
| `planning_tool.query_observations` | 0.0336 | 0.0358 | +6.42% (0.0022 ms) | 0.0517 | 0.0736 | +42.38% (0.0219 ms) |
| `planning_tool.find_cross_mod_links` | 0.1107 | 0.1226 | +10.70% (0.0118 ms) | 0.1749 | 0.1755 | +0.32% (0.0006 ms) |

### Tier `medium` (`10` raw flags / `2` material `> 0.1 ms` flags)

| Operation | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---:|---:|---:|---:|---:|---:|
| `item_lookup.display_name` | 0.0040 | 0.0062 | +54.56% (0.0022 ms) | 0.0213 | 0.0178 | -16.47% (-0.0035 ms) |
| `item_lookup.tag_65` | 0.0051 | 0.0056 | +9.90% (0.0005 ms) | 0.0195 | 0.0445 | +127.72% (0.0249 ms) |
| `item_lookup.tag_129` | 0.0069 | 0.0073 | +6.19% (0.0004 ms) | 0.0083 | 0.0136 | +64.85% (0.0054 ms) |
| `find_recipes.shield` | 0.0053 | 0.0049 | -7.43% (-0.0004 ms) | 0.0064 | 0.0096 | +48.66% (0.0031 ms) |
| `evidence_generation.held_item` | 0.3034 | 0.4805 | +58.37% (0.1771 ms) | 0.3991 | 0.5559 | +39.30% (0.1568 ms) |
| `evidence_generation.targeted_entity` | 0.2520 | 0.2752 | +9.17% (0.0231 ms) | 0.2804 | 0.3424 | +22.10% (0.062 ms) |
| `evidence_generation.machine_processing` | 0.3965 | 0.3580 | -9.72% (-0.0385 ms) | 0.5505 | 0.6720 | +22.06% (0.1215 ms) |
| `evidence_generation.output_probability` | 0.0285 | 0.0277 | -2.93% (-0.0008 ms) | 0.0370 | 0.0412 | +11.37% (0.0042 ms) |
| `planning_tool.query_recipe` | 0.0209 | 0.0195 | -6.74% (-0.0014 ms) | 0.0339 | 0.0486 | +43.24% (0.0147 ms) |
| `planning_tool.query_recipe_cached_hit` | 0.0018 | 0.0018 | +0.55% (0.0 ms) | 0.0026 | 0.0038 | +46.45% (0.0012 ms) |

### Tier `large` (`8` raw flags / `0` material `> 0.1 ms` flags)

| Operation | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---:|---:|---:|---:|---:|---:|
| `item_lookup.display_name` | 0.0040 | 0.0069 | +71.62% (0.0029 ms) | 0.0158 | 0.0219 | +38.51% (0.0061 ms) |
| `item_lookup.tag_65` | 0.0057 | 0.0133 | +132.11% (0.0076 ms) | 0.0308 | 0.0310 | +0.64% (0.0002 ms) |
| `item_lookup.tag_129` | 0.0090 | 0.0215 | +139.33% (0.0125 ms) | 0.0229 | 0.0350 | +52.66% (0.0121 ms) |
| `item_lookup.tag_256` | 0.0101 | 0.0100 | -0.59% (-0.0001 ms) | 0.0108 | 0.0186 | +72.74% (0.0078 ms) |
| `find_recipes.iron_pickaxe` | 0.0087 | 0.0086 | -1.55% (-0.0001 ms) | 0.0198 | 0.0222 | +12.46% (0.0025 ms) |
| `find_recipes.shield` | 0.0054 | 0.0057 | +5.42% (0.0003 ms) | 0.0087 | 0.0166 | +91.60% (0.008 ms) |
| `evidence_generation.held_item` | 0.5523 | 0.5357 | -3.01% (-0.0166 ms) | 0.6856 | 0.7762 | +13.21% (0.0906 ms) |
| `planning_tool.query_recipe` | 0.0236 | 0.0248 | +5.22% (0.0012 ms) | 0.0423 | 0.0480 | +13.47% (0.0057 ms) |
