# 05_p2b_inventory_query_index — Pure-Java Synthetic (S / M / L) Before vs. After Measurement

- **Baseline**: `main` `50ca491` (`reports/h-benchmark/raw/main-50ca491/bench/{small,medium,large}/`)
- **Candidate**: `4eb345b+P2b(working-tree)` (`-Xms512m -Xmx2g -XX:+UseG1GC`)
- **small**: `warm=62/62 PASS`, `cold=62/62 PASS`, `output_diffs=0`, `distinct_cold_pids=True` (`[2011537, 2011600, 2011662, 2011724, 2011786]`), `regressions(>10%)=7` (`material(>0.1ms)=1`)
- **medium**: `warm=62/62 PASS`, `cold=62/62 PASS`, `output_diffs=0`, `distinct_cold_pids=True` (`[2011990, 2012063, 2012134, 2012207, 2012278]`), `regressions(>10%)=13` (`material(>0.1ms)=2`)
- **large**: `warm=62/62 PASS`, `cold=62/62 PASS`, `output_diffs=0`, `distinct_cold_pids=True` (`[2012543, 2012655, 2012769, 2012878, 2013007]`), `regressions(>10%)=12` (`material(>0.1ms)=1`)

## 1. GC-Settled Retained Heap vs. Transient Peak (MiB)

| Tier | Base Cold Retained (Med, N=5) | Opt Cold Retained (Med, N=5) | Delta | Opt Cold Raw (MiB) | Base Warm Retained (Med, N=3) | Opt Warm Retained (Med, N=3) | Delta | Warm Peak After (base -> opt MiB) |
|---|---:|---:|---:|---|---:|---:|---:|---|
| `small` | 4.861 | 2.000 | -58.86% | `[2.0, 2.001, 2.001, 2.0, 2.0]` | 4.861 | 2.001 | -58.84% | 477.1 -> 466.1 |
| `medium` | 21.314 | 9.138 | -57.13% | `[9.138, 9.138, 9.138, 9.138, 9.138]` | 21.312 | 9.134 | -57.14% | 515.0 -> 830.0 |
| `large` | 41.812 | 16.893 | -59.60% | `[16.893, 16.906, 16.889, 16.845, 16.931]` | 41.812 | 16.876 | -59.64% | 798.0 -> 701.0 |

## 2. Large Tier Headline Warm Comparison (Base `50ca491` vs Candidate)

| Operation | N | Base P50 (ms) | Opt P50 (ms) | P50 Delta | Speedup | Base P95 (ms) | Opt P95 (ms) | P95 Delta | Opt Max (ms) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 10 | 1510.663 | 327.489 | -78.32% | 4.61x | 1529.803 | 346.049 | -77.38% | 347.384 | 60/559ms -> 5/60ms |
| `reload_index` | 10 | 1512.256 | 313.051 | -79.30% | 4.83x | 1530.749 | 328.517 | -78.54% | 331.771 | 60/598ms -> 4/43ms |
| `item_lookup.exact_id` | 40 | 0.2004 | 0.0113 | -94.36% | 17.74x | 0.3477 | 0.0285 | -91.79% | 0.0482 | 0/0ms -> 0/0ms |
| `item_uses.iron_ingot` | 40 | 0.2416 | 0.0362 | -85.00% | 6.67x | 0.2954 | 0.0524 | -82.26% | 0.1036 | 0/0ms -> 0/0ms |
| `item_uses.t1000_item_000` | 40 | 12.579 | 0.0508 | -99.60% | 247.38x | 13.004 | 0.1119 | -99.14% | 0.1852 | 1/11ms -> 0/0ms |
| `item_uses.t256_item_000` | 40 | 3.1370 | 0.0484 | -98.46% | 64.84x | 3.3699 | 0.0650 | -98.07% | 0.0669 | 1/1ms -> 0/0ms |
| `item_uses.tag_1000` | 15 | 1.5946 | 0.2212 | -86.13% | 7.21x | 3.1256 | 0.2433 | -92.21% | 0.2467 | 0/0ms -> 0/0ms |
| `find_recipes.out_tag_1000` | 40 | 3.5103 | 0.0798 | -97.73% | 43.97x | 3.7039 | 0.1044 | -97.18% | 0.1341 | 1/2ms -> 0/0ms |
| `find_recipes.shield` | 40 | 0.0054 | 0.0063 | +15.17% | 0.87x | 0.0087 | 0.0329 | +278.17% | 0.0813 | 0/0ms -> 0/0ms |
| `material_shortfall.shield` | 40 | 6.9047 | 0.2558 | -96.29% | 26.99x | 8.2247 | 0.3931 | -95.22% | 0.4782 | 0/0ms -> 0/0ms |
| `material_shortfall.tag_65` | 12 | 10.799 | 0.3326 | -96.92% | 32.47x | 10.934 | 0.4916 | -95.50% | 0.5383 | 0/0ms -> 0/0ms |
| `material_shortfall.tag_129` | 12 | 10.591 | 0.2917 | -97.25% | 36.31x | 12.737 | 0.3618 | -97.16% | 0.3797 | 1/4ms -> 0/0ms |
| `material_shortfall.tag_256` | 12 | 10.606 | 0.3212 | -96.97% | 33.02x | 10.641 | 0.3916 | -96.32% | 0.4029 | 0/0ms -> 0/0ms |
| `material_shortfall.tag_1000` | 12 | 14.223 | 0.3873 | -97.28% | 36.72x | 18.029 | 0.4925 | -97.27% | 0.5207 | 2/5ms -> 0/0ms |
| `material_shortfall.overlap_alloy` | 40 | 6.5683 | 0.4070 | -93.80% | 16.14x | 6.8171 | 0.5270 | -92.27% | 0.7476 | 1/1ms -> 0/0ms |
| `evidence_generation.item_uses` | 40 | 10.307 | 0.9623 | -90.66% | 10.71x | 11.336 | 1.0449 | -90.78% | 1.1425 | 3/5ms -> 0/0ms |
| `evidence_generation.item_count_tag_1000` | 12 | 8.1808 | 0.2769 | -96.62% | 29.55x | 8.2130 | 0.2852 | -96.53% | 0.2871 | 0/0ms -> 0/0ms |
| `evidence_generation.material_shortfall` | 40 | 6.0771 | 0.1383 | -97.72% | 43.93x | 6.2101 | 0.1917 | -96.91% | 0.2252 | 0/0ms -> 0/0ms |
| `evidence_generation.recipe_diagnosis` | 40 | 6.0872 | 0.1190 | -98.05% | 51.17x | 6.9766 | 0.1435 | -97.94% | 0.1556 | 2/4ms -> 0/0ms |
| `inventory_aggregation.ingest_containers` | 15 | 40.261 | 0.8606 | -97.86% | 46.78x | 44.653 | 1.4182 | -96.82% | 1.4281 | 4/10ms -> 0/0ms |
| `inventory_aggregation.inspect_full` | 40 | 5.0577 | 0.1300 | -97.43% | 38.90x | 5.8507 | 0.1557 | -97.34% | 0.1867 | 1/3ms -> 0/0ms |
| `inventory_aggregation.inspect_filtered` | 40 | 3.9054 | 0.0074 | -99.81% | 525.63x | 4.0386 | 0.0308 | -99.24% | 0.0597 | 1/4ms -> 0/0ms |
| `planning.prepare_turn_passthrough` | 40 | 0.0273 | 0.0329 | +20.39% | 0.83x | 0.0506 | 0.0472 | -6.84% | 0.0550 | 0/0ms -> 0/0ms |
| `planning.prepare_turn_open_ended` | 15 | 31.860 | 4.9480 | -84.47% | 6.44x | 35.082 | 5.9067 | -83.16% | 6.5146 | 2/7ms -> 0/0ms |
| `planning_tool.query_inventory` | 40 | 2.6817 | 0.0761 | -97.16% | 35.26x | 2.9935 | 0.1310 | -95.62% | 0.1775 | 1/2ms -> 0/0ms |
| `planning_tool.query_inventory_tag_1000` | 15 | 8.1995 | 0.1232 | -98.50% | 66.53x | 8.4140 | 0.2083 | -97.52% | 0.2918 | 1/1ms -> 0/0ms |
| `planning_tool.query_item_uses` | 40 | 0.1263 | 0.0568 | -55.00% | 2.22x | 0.1588 | 0.0945 | -40.47% | 0.2387 | 0/0ms -> 0/0ms |
| `planning_tool.find_cross_mod_links` | 15 | 0.2731 | 0.1488 | -45.50% | 1.83x | 0.3284 | 0.1821 | -44.56% | 0.1845 | 0/0ms -> 0/0ms |

## 3. Cold Fresh-JVM Comparison on Large Tier (N=5 Raw, P95 = N/A)

| Operation | Base Raw (ms) | Opt Raw (ms) | Base Med | Opt Med | Delta | GC (base -> opt) |
|---|---|---|---:|---:|---:|---|
| `index_build` | `[2019.4934, 1886.4975, 2049.6226, 2326.2557, 1914.0758]` | `[655.4269, 640.4603, 616.5925, 582.5344, 620.9298]` | 2019.493 | 620.930 | -69.25% | 40/330ms -> 6/47ms |
| `reload_index` | `[1611.1426, 1658.3646, 1752.531, 1871.5673, 1682.1163]` | `[399.0632, 362.5848, 418.5169, 375.4211, 395.9215]` | 1682.116 | 395.921 | -76.46% | 35/372ms -> 4/16ms |
| `item_uses.t1000_item_000` | `[33.3751, 33.2236, 31.1081, 32.6288, 31.5071]` | `[0.3032, 0.2974, 0.3138, 0.321, 1.468]` | 32.629 | 0.3138 | -99.04% | 0/0ms -> 1/1ms |
| `find_recipes.out_tag_1000` | `[4.7521, 5.0378, 4.5037, 4.6632, 4.5765]` | `[1.6365, 1.6303, 1.7813, 1.7531, 1.5611]` | 4.6632 | 1.6365 | -64.91% | 0/0ms -> 0/0ms |
| `material_shortfall.tag_1000` | `[17.7911, 18.6198, 18.2608, 17.4426, 22.326]` | `[1.2339, 1.5571, 1.2209, 1.0978, 1.1613]` | 18.261 | 1.2209 | -93.31% | 0/0ms -> 0/0ms |
| `evidence_generation.item_uses` | `[23.2757, 24.5702, 23.2116, 25.0882, 21.7512]` | `[7.7461, 8.6492, 11.862, 8.4634, 13.5279]` | 23.276 | 8.6492 | -62.84% | 0/0ms -> 0/0ms |
| `evidence_generation.item_count_tag_1000` | `[11.2732, 11.4265, 11.183, 11.2989, 11.6891]` | `[0.5923, 2.3287, 0.6064, 0.5681, 0.6078]` | 11.299 | 0.6064 | -94.63% | 0/0ms -> 0/0ms |
| `inventory_aggregation.ingest_containers` | `[102.5775, 80.6385, 112.9893, 116.9592, 115.7]` | `[27.4495, 27.0835, 35.0136, 25.4862, 27.8285]` | 112.989 | 27.450 | -75.71% | 4/78ms -> 1/7ms |
| `planning.prepare_turn_open_ended` | `[78.3058, 82.6835, 75.1885, 80.9882, 77.7692]` | `[41.8617, 40.8254, 40.8317, 40.831, 40.5618]` | 78.306 | 40.831 | -47.86% | 0/0ms -> 0/0ms |

## 4. S / M / L Warm Scaling Summary (Selected Key Ops)

| Operation | Small P50 / P95 (ms) | Medium P50 / P95 (ms) | Large P50 / P95 (ms) | Large/Small P50 Ratio (base -> opt) |
|---|---:|---:|---:|---|
| `index_build` | 26.079 / 32.364 | 145.815 / 166.810 | 327.489 / 346.049 | 10.6x -> 12.6x |
| `reload_index` | 22.961 / 24.775 | 141.019 / 162.448 | 313.051 / 328.517 | 12.1x -> 13.6x |
| `item_lookup.exact_id` | 0.0094 / 0.0215 | 0.0110 / 0.0274 | 0.0113 / 0.0285 | 5.5x -> 1.2x |
| `item_uses.iron_ingot` | 0.0189 / 0.0362 | 0.0279 / 0.0477 | 0.0362 / 0.0524 | 6.1x -> 1.9x |
| `item_uses.t1000_item_000` | 0.0044 / 0.0140 | 0.0128 / 0.0344 | 0.0508 / 0.1119 | 3.3x -> 11.5x |
| `item_uses.t256_item_000` | 0.0071 / 0.0084 | 0.0221 / 0.0578 | 0.0484 / 0.0650 | 1.1x -> 6.8x |
| `item_uses.tag_1000` | 0.0495 / 0.0641 | 0.0466 / 0.0640 | 0.2212 / 0.2433 | 4.4x -> 4.5x |
| `find_recipes.out_tag_1000` | 0.0626 / 0.1371 | 0.0622 / 0.0877 | 0.0798 / 0.1044 | 1.2x -> 1.3x |
| `find_recipes.shield` | 0.0049 / 0.0084 | 0.0052 / 0.0177 | 0.0063 / 0.0329 | 1.0x -> 1.3x |
| `material_shortfall.shield` | 0.1958 / 0.3573 | 0.2113 / 0.3702 | 0.2558 / 0.3931 | 12.6x -> 1.3x |
| `material_shortfall.tag_65` | 0.4477 / 0.4632 | 0.3438 / 0.5056 | 0.3326 / 0.4916 | 1.7x -> 0.7x |
| `material_shortfall.tag_129` | 0.4544 / 0.4811 | 0.4477 / 0.4563 | 0.2917 / 0.3618 | 1.7x -> 0.6x |
| `material_shortfall.tag_256` | 0.4603 / 0.4794 | 0.4482 / 0.4812 | 0.3212 / 0.3916 | 1.6x -> 0.7x |
| `material_shortfall.tag_1000` | 0.6748 / 1.0345 | 0.5584 / 0.7712 | 0.3873 / 0.4925 | 2.1x -> 0.6x |
| `material_shortfall.overlap_alloy` | 0.2088 / 0.2711 | 0.3112 / 0.4334 | 0.4070 / 0.5270 | 13.1x -> 1.9x |
| `evidence_generation.item_uses` | 0.2430 / 0.3607 | 0.4820 / 0.6245 | 0.9623 / 1.0449 | 14.4x -> 4.0x |
| `evidence_generation.item_count_tag_1000` | 0.2860 / 0.3433 | 0.2716 / 0.2916 | 0.2769 / 0.2852 | 9.2x -> 1.0x |
| `evidence_generation.material_shortfall` | 0.1337 / 0.1667 | 0.1327 / 0.1638 | 0.1383 / 0.1917 | 12.2x -> 1.0x |
| `evidence_generation.recipe_diagnosis` | 0.0941 / 0.1190 | 0.0957 / 0.1283 | 0.1190 / 0.1435 | 15.7x -> 1.3x |
| `inventory_aggregation.ingest_containers` | 0.1731 / 0.3496 | 0.3857 / 0.5144 | 0.8606 / 1.4182 | 133.8x -> 5.0x |
| `inventory_aggregation.inspect_full` | 0.0422 / 0.0923 | 0.0518 / 0.1552 | 0.1300 / 0.1557 | 22.0x -> 3.1x |
| `inventory_aggregation.inspect_filtered` | 0.0131 / 0.0279 | 0.0072 / 0.0245 | 0.0074 / 0.0308 | 14.5x -> 0.6x |
| `planning.prepare_turn_passthrough` | 0.0269 / 0.0583 | 0.0256 / 0.0404 | 0.0329 / 0.0472 | 1.0x -> 1.2x |
| `planning.prepare_turn_open_ended` | 4.0501 / 4.8099 | 4.0807 / 4.6540 | 4.9480 / 5.9067 | 1.5x -> 1.2x |
| `planning_tool.query_inventory` | 0.0574 / 0.0748 | 0.0648 / 0.0847 | 0.0761 / 0.1310 | 13.4x -> 1.3x |
| `planning_tool.query_inventory_tag_1000` | 0.2577 / 0.2796 | 0.1558 / 0.1761 | 0.1232 / 0.2083 | 7.5x -> 0.5x |
| `planning_tool.query_item_uses` | 0.0448 / 0.0669 | 0.0521 / 0.0681 | 0.0568 / 0.0945 | 2.6x -> 1.3x |
| `planning_tool.find_cross_mod_links` | 0.1182 / 0.1787 | 0.1199 / 0.2261 | 0.1488 / 0.1821 | 2.5x -> 1.3x |

## 5. Regression Check Across All 62 Ops x 3 Tiers (`> 10%` on P50 or P95)

### Tier `small` (`7` raw flags / `1` material `> 0.1 ms` flags)

| Operation | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---:|---:|---:|---:|---:|---:|
| `item_lookup.display_name` | 0.0038 | 0.0054 | +41.93% (0.0016 ms) | 0.0238 | 0.0244 | +2.44% (0.0006 ms) |
| `item_lookup.tag_65` | 0.0044 | 0.0052 | +17.32% (0.0008 ms) | 0.0059 | 0.0188 | +216.05% (0.0128 ms) |
| `find_recipes.iron_pickaxe` | 0.0083 | 0.0068 | -18.99% (-0.0016 ms) | 0.0105 | 0.0195 | +85.77% (0.009 ms) |
| `evidence_generation.held_item` | 0.2655 | 0.4737 | +78.42% (0.2082 ms) | 0.3693 | 0.5916 | +60.21% (0.2223 ms) |
| `evidence_generation.machine_processing` | 0.1656 | 0.1603 | -3.22% (-0.0053 ms) | 0.2020 | 0.2222 | +10.01% (0.0202 ms) |
| `evidence_generation.process_heating` | 0.0260 | 0.0257 | -1.04% (-0.0003 ms) | 0.0339 | 0.0472 | +39.04% (0.0132 ms) |
| `planning_tool.query_observations` | 0.0336 | 0.0357 | +6.02% (0.002 ms) | 0.0517 | 0.0719 | +39.09% (0.0202 ms) |

### Tier `medium` (`13` raw flags / `2` material `> 0.1 ms` flags)

| Operation | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---:|---:|---:|---:|---:|---:|
| `item_lookup.display_name` | 0.0040 | 0.0060 | +49.44% (0.002 ms) | 0.0213 | 0.0217 | +2.16% (0.0005 ms) |
| `item_lookup.tag_65` | 0.0051 | 0.0057 | +11.96% (0.0006 ms) | 0.0195 | 0.0277 | +41.79% (0.0082 ms) |
| `item_lookup.tag_129` | 0.0069 | 0.0072 | +5.24% (0.0004 ms) | 0.0083 | 0.0146 | +76.96% (0.0063 ms) |
| `find_recipes.iron_pickaxe` | 0.0082 | 0.0074 | -10.15% (-0.0008 ms) | 0.0142 | 0.0259 | +82.27% (0.0117 ms) |
| `find_recipes.shield` | 0.0053 | 0.0052 | -2.73% (-0.0001 ms) | 0.0064 | 0.0177 | +174.21% (0.0112 ms) |
| `evidence_generation.held_item` | 0.3034 | 0.4867 | +60.40% (0.1833 ms) | 0.3991 | 0.5819 | +45.82% (0.1828 ms) |
| `evidence_generation.chest_contents_historical_double` | 0.0687 | 0.0794 | +15.65% (0.0107 ms) | 0.1069 | 0.1313 | +22.89% (0.0245 ms) |
| `evidence_generation.targeted_entity` | 0.2520 | 0.2979 | +18.19% (0.0458 ms) | 0.2804 | 0.3387 | +20.80% (0.0583 ms) |
| `evidence_generation.machine_processing` | 0.3965 | 0.3836 | -3.26% (-0.0129 ms) | 0.5505 | 0.6810 | +23.71% (0.1305 ms) |
| `planning_tool.inspect_target` | 0.0362 | 0.1146 | +216.47% (0.0784 ms) | 0.0603 | 0.1488 | +146.91% (0.0885 ms) |
| `planning_tool.query_recipe` | 0.0209 | 0.0226 | +8.25% (0.0017 ms) | 0.0339 | 0.0387 | +14.20% (0.0048 ms) |
| `planning_tool.query_recipe_cached_hit` | 0.0018 | 0.0019 | +3.87% (0.0001 ms) | 0.0026 | 0.0058 | +123.25% (0.0032 ms) |
| `serialization_size.gson_bundle` | 0.0431 | 0.0582 | +35.03% (0.0151 ms) | 0.0562 | 0.0732 | +30.15% (0.017 ms) |

### Tier `large` (`12` raw flags / `1` material `> 0.1 ms` flags)

| Operation | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---:|---:|---:|---:|---:|---:|
| `item_lookup.display_name` | 0.0040 | 0.0072 | +79.62% (0.0032 ms) | 0.0158 | 0.0147 | -6.97% (-0.0011 ms) |
| `item_lookup.tag_65` | 0.0057 | 0.0132 | +128.98% (0.0074 ms) | 0.0308 | 0.0354 | +15.04% (0.0046 ms) |
| `item_lookup.tag_129` | 0.0090 | 0.0208 | +131.98% (0.0118 ms) | 0.0229 | 0.0391 | +70.72% (0.0162 ms) |
| `item_lookup.tag_256` | 0.0101 | 0.0103 | +2.23% (0.0002 ms) | 0.0108 | 0.0197 | +83.30% (0.009 ms) |
| `find_recipes.shield` | 0.0054 | 0.0063 | +15.17% (0.0008 ms) | 0.0087 | 0.0329 | +278.17% (0.0242 ms) |
| `evidence_generation.chest_contents` | 0.0669 | 0.0717 | +7.15% (0.0048 ms) | 0.0899 | 0.1063 | +18.24% (0.0164 ms) |
| `evidence_generation.machine_processing` | 0.9563 | 0.8996 | -5.93% (-0.0567 ms) | 1.0158 | 1.1293 | +11.17% (0.1134 ms) |
| `evidence_generation.output_probability` | 0.0307 | 0.0329 | +7.12% (0.0022 ms) | 0.0434 | 0.0480 | +10.75% (0.0047 ms) |
| `planning.prepare_turn_passthrough` | 0.0273 | 0.0329 | +20.39% (0.0056 ms) | 0.0506 | 0.0472 | -6.84% (-0.0035 ms) |
| `planning_tool.inspect_target` | 0.0362 | 0.0374 | +3.47% (0.0013 ms) | 0.0559 | 0.0646 | +15.64% (0.0087 ms) |
| `planning_tool.inspect_held_item` | 0.0228 | 0.0217 | -4.65% (-0.0011 ms) | 0.0646 | 0.0716 | +10.92% (0.0071 ms) |
| `planning_tool.query_observations` | 0.0395 | 0.0412 | +4.14% (0.0016 ms) | 0.0554 | 0.0719 | +29.64% (0.0164 ms) |
