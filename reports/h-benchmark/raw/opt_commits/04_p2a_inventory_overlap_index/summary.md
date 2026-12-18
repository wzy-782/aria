# 04_p2a_inventory_overlap_index — Pure-Java Synthetic (S / M / L) Before vs. After Measurement

- **Baseline**: `main` `50ca491` (`reports/h-benchmark/raw/main-50ca491/bench/{small,medium,large}/`)
- **Candidate**: `fdd9d6c+P2a(working-tree)` (`-Xms512m -Xmx2g -XX:+UseG1GC`)
- **small**: `warm=62/62 PASS`, `cold=62/62 PASS`, `output_diffs=0`, `distinct_cold_pids=True` (`[1998065, 1998128, 1998190, 1998263, 1998326]`), `regressions(>10%)=16` (`material(>0.1ms)=3`)
- **medium**: `warm=62/62 PASS`, `cold=62/62 PASS`, `output_diffs=0`, `distinct_cold_pids=True` (`[1998539, 1998610, 1998684, 1998752, 1998827]`), `regressions(>10%)=21` (`material(>0.1ms)=7`)
- **large**: `warm=62/62 PASS`, `cold=62/62 PASS`, `output_diffs=0`, `distinct_cold_pids=True` (`[1999103, 1999219, 1999336, 1999448, 1999559]`), `regressions(>10%)=18` (`material(>0.1ms)=5`)

## 1. GC-Settled Retained Heap vs. Transient Peak (MiB)

| Tier | Base Cold Retained (Med, N=5) | Opt Cold Retained (Med, N=5) | Delta | Opt Cold Raw (MiB) | Base Warm Retained (Med, N=3) | Opt Warm Retained (Med, N=3) | Delta | Warm Peak After (base -> opt MiB) |
|---|---:|---:|---:|---|---:|---:|---:|---|
| `small` | 4.861 | 2.000 | -58.86% | `[2.0, 2.001, 2.001, 2.0, 2.0]` | 4.861 | 2.001 | -58.84% | 477.1 -> 412.3 |
| `medium` | 21.314 | 9.138 | -57.13% | `[9.138, 9.138, 9.138, 9.138, 9.138]` | 21.312 | 9.134 | -57.14% | 515.0 -> 731.4 |
| `large` | 41.812 | 16.905 | -59.57% | `[16.903, 16.903, 16.931, 16.932, 16.905]` | 41.812 | 16.836 | -59.73% | 798.0 -> 668.0 |

## 2. Large Tier Headline Warm Comparison (Base `50ca491` vs Candidate)

| Operation | N | Base P50 (ms) | Opt P50 (ms) | P50 Delta | Speedup | Base P95 (ms) | Opt P95 (ms) | P95 Delta | Opt Max (ms) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` | 10 | 1510.663 | 399.517 | -73.55% | 3.78x | 1529.803 | 485.077 | -68.29% | 527.483 | 60/559ms -> 5/66ms |
| `reload_index` | 10 | 1512.256 | 313.795 | -79.25% | 4.82x | 1530.749 | 346.274 | -77.38% | 350.807 | 60/598ms -> 10/80ms |
| `item_lookup.exact_id` | 40 | 0.2004 | 0.0116 | -94.22% | 17.30x | 0.3477 | 0.0307 | -91.17% | 0.0794 | 0/0ms -> 0/0ms |
| `item_uses.iron_ingot` | 40 | 0.2416 | 0.0360 | -85.12% | 6.72x | 0.2954 | 0.0946 | -67.98% | 0.1377 | 0/0ms -> 0/0ms |
| `item_uses.t1000_item_000` | 40 | 12.579 | 0.0496 | -99.61% | 253.46x | 13.004 | 0.0858 | -99.34% | 0.1655 | 1/11ms -> 0/0ms |
| `item_uses.t256_item_000` | 40 | 3.1370 | 0.0473 | -98.49% | 66.33x | 3.3699 | 0.0642 | -98.10% | 0.0697 | 1/1ms -> 0/0ms |
| `item_uses.tag_1000` | 15 | 1.5946 | 0.2193 | -86.25% | 7.27x | 3.1256 | 0.2366 | -92.43% | 0.2389 | 0/0ms -> 0/0ms |
| `find_recipes.out_tag_1000` | 40 | 3.5103 | 0.0680 | -98.06% | 51.62x | 3.7039 | 0.0944 | -97.45% | 0.1307 | 1/2ms -> 0/0ms |
| `find_recipes.shield` | 40 | 0.0054 | 0.0060 | +10.85% | 0.90x | 0.0087 | 0.0216 | +148.12% | 0.1288 | 0/0ms -> 0/0ms |
| `material_shortfall.shield` | 40 | 6.9047 | 6.3512 | -8.02% | 1.09x | 8.2247 | 6.8743 | -16.42% | 16.064 | 0/0ms -> 1/8ms |
| `material_shortfall.tag_65` | 12 | 10.799 | 4.0608 | -62.40% | 2.66x | 10.934 | 4.1608 | -61.95% | 4.1735 | 0/0ms -> 0/0ms |
| `material_shortfall.tag_129` | 12 | 10.591 | 3.9701 | -62.51% | 2.67x | 12.737 | 4.1046 | -67.78% | 4.1335 | 1/4ms -> 0/0ms |
| `material_shortfall.tag_256` | 12 | 10.606 | 4.1993 | -60.41% | 2.53x | 10.641 | 4.3535 | -59.09% | 4.3677 | 0/0ms -> 0/0ms |
| `material_shortfall.tag_1000` | 12 | 14.223 | 8.6323 | -39.31% | 1.65x | 18.029 | 8.8235 | -51.06% | 8.9222 | 2/5ms -> 0/0ms |
| `material_shortfall.overlap_alloy` | 40 | 6.5683 | 6.6900 | +1.85% | 0.98x | 6.8171 | 6.9668 | +2.20% | 9.4217 | 1/1ms -> 1/2ms |
| `evidence_generation.item_uses` | 40 | 10.307 | 1.1231 | -89.10% | 9.18x | 11.336 | 1.2177 | -89.26% | 1.2751 | 3/5ms -> 0/0ms |
| `evidence_generation.item_count_tag_1000` | 12 | 8.1808 | 8.3850 | +2.50% | 0.98x | 8.2130 | 8.4621 | +3.03% | 8.4885 | 0/0ms -> 0/0ms |
| `evidence_generation.material_shortfall` | 40 | 6.0771 | 6.2196 | +2.34% | 0.98x | 6.2101 | 6.4249 | +3.46% | 9.2193 | 0/0ms -> 1/2ms |
| `evidence_generation.recipe_diagnosis` | 40 | 6.0872 | 6.1261 | +0.64% | 0.99x | 6.9766 | 6.3317 | -9.24% | 9.8907 | 2/4ms -> 1/2ms |
| `inventory_aggregation.ingest_containers` | 15 | 40.261 | 0.9715 | -97.59% | 41.44x | 44.653 | 1.7132 | -96.16% | 1.7248 | 4/10ms -> 0/0ms |
| `inventory_aggregation.inspect_full` | 40 | 5.0577 | 4.8573 | -3.96% | 1.04x | 5.8507 | 5.2411 | -10.42% | 7.8157 | 1/3ms -> 1/2ms |
| `inventory_aggregation.inspect_filtered` | 40 | 3.9054 | 3.9438 | +0.98% | 0.99x | 4.0386 | 5.0027 | +23.87% | 9.9848 | 1/4ms -> 1/5ms |
| `planning.prepare_turn_passthrough` | 40 | 0.0273 | 0.0297 | +8.52% | 0.92x | 0.0506 | 0.0437 | -13.66% | 0.0630 | 0/0ms -> 0/0ms |
| `planning.prepare_turn_open_ended` | 15 | 31.860 | 9.9229 | -68.85% | 3.21x | 35.082 | 12.938 | -63.12% | 14.258 | 2/7ms -> 1/4ms |
| `planning_tool.query_inventory` | 40 | 2.6817 | 2.6878 | +0.23% | 1.00x | 2.9935 | 2.8380 | -5.19% | 3.0031 | 1/2ms -> 0/0ms |
| `planning_tool.query_inventory_tag_1000` | 15 | 8.1995 | 8.4214 | +2.71% | 0.97x | 8.4140 | 12.154 | +44.45% | 12.168 | 1/1ms -> 3/5ms |
| `planning_tool.query_item_uses` | 40 | 0.1263 | 0.0538 | -57.41% | 2.35x | 0.1588 | 0.0884 | -44.30% | 0.3243 | 0/0ms -> 0/0ms |
| `planning_tool.find_cross_mod_links` | 15 | 0.2731 | 0.1272 | -53.43% | 2.15x | 0.3284 | 0.2144 | -34.72% | 0.2864 | 0/0ms -> 0/0ms |

## 3. Cold Fresh-JVM Comparison on Large Tier (N=5 Raw, P95 = N/A)

| Operation | Base Raw (ms) | Opt Raw (ms) | Base Med | Opt Med | Delta | GC (base -> opt) |
|---|---|---|---:|---:|---:|---|
| `index_build` | `[2019.4934, 1886.4975, 2049.6226, 2326.2557, 1914.0758]` | `[603.1109, 607.2165, 614.2533, 644.9865, 644.4576]` | 2019.493 | 614.253 | -69.58% | 40/330ms -> 5/42ms |
| `reload_index` | `[1611.1426, 1658.3646, 1752.531, 1871.5673, 1682.1163]` | `[372.1903, 389.6059, 357.1731, 368.9179, 361.0272]` | 1682.116 | 368.918 | -78.07% | 35/372ms -> 5/25ms |
| `item_uses.t1000_item_000` | `[33.3751, 33.2236, 31.1081, 32.6288, 31.5071]` | `[0.2623, 0.2846, 0.2861, 0.2574, 0.265]` | 32.629 | 0.2650 | -99.19% | 0/0ms -> 0/0ms |
| `find_recipes.out_tag_1000` | `[4.7521, 5.0378, 4.5037, 4.6632, 4.5765]` | `[1.8016, 1.6134, 1.6326, 1.6001, 1.6583]` | 4.6632 | 1.6326 | -64.99% | 0/0ms -> 0/0ms |
| `material_shortfall.tag_1000` | `[17.7911, 18.6198, 18.2608, 17.4426, 22.326]` | `[11.9077, 10.7024, 12.1769, 11.812, 12.0261]` | 18.261 | 11.908 | -34.79% | 0/0ms -> 0/0ms |
| `evidence_generation.item_uses` | `[23.2757, 24.5702, 23.2116, 25.0882, 21.7512]` | `[11.2827, 16.7046, 11.74, 15.5043, 11.5399]` | 23.276 | 11.740 | -49.56% | 0/0ms -> 0/0ms |
| `evidence_generation.item_count_tag_1000` | `[11.2732, 11.4265, 11.183, 11.2989, 11.6891]` | `[9.8032, 9.4502, 10.1201, 9.7434, 9.5127]` | 11.299 | 9.7434 | -13.77% | 0/0ms -> 0/0ms |
| `inventory_aggregation.ingest_containers` | `[102.5775, 80.6385, 112.9893, 116.9592, 115.7]` | `[32.9001, 26.091, 25.9313, 27.7951, 34.0159]` | 112.989 | 27.795 | -75.40% | 4/78ms -> 2/12ms |
| `planning.prepare_turn_open_ended` | `[78.3058, 82.6835, 75.1885, 80.9882, 77.7692]` | `[48.8614, 49.0973, 49.9005, 50.0743, 49.6629]` | 78.306 | 49.663 | -36.58% | 0/0ms -> 0/0ms |

## 4. S / M / L Warm Scaling Summary (Selected Key Ops)

| Operation | Small P50 / P95 (ms) | Medium P50 / P95 (ms) | Large P50 / P95 (ms) | Large/Small P50 Ratio (base -> opt) |
|---|---:|---:|---:|---|
| `index_build` | 24.857 / 33.897 | 151.056 / 173.039 | 399.517 / 485.077 | 10.6x -> 16.1x |
| `reload_index` | 22.634 / 30.021 | 141.165 / 156.416 | 313.795 / 346.274 | 12.1x -> 13.9x |
| `item_lookup.exact_id` | 0.0104 / 0.0250 | 0.0111 / 0.0264 | 0.0116 / 0.0307 | 5.5x -> 1.1x |
| `item_uses.iron_ingot` | 0.0184 / 0.0342 | 0.0280 / 0.0461 | 0.0360 / 0.0946 | 6.1x -> 2.0x |
| `item_uses.t1000_item_000` | 0.0044 / 0.0117 | 0.0124 / 0.0394 | 0.0496 / 0.0858 | 3.3x -> 11.3x |
| `item_uses.t256_item_000` | 0.0069 / 0.0093 | 0.0221 / 0.0620 | 0.0473 / 0.0642 | 1.1x -> 6.9x |
| `item_uses.tag_1000` | 0.0494 / 0.0683 | 0.0466 / 0.0564 | 0.2193 / 0.2366 | 4.4x -> 4.4x |
| `find_recipes.out_tag_1000` | 0.0633 / 0.1341 | 0.0630 / 0.0893 | 0.0680 / 0.0944 | 1.2x -> 1.1x |
| `find_recipes.shield` | 0.0052 / 0.0093 | 0.0051 / 0.0202 | 0.0060 / 0.0216 | 1.0x -> 1.2x |
| `material_shortfall.shield` | 0.8265 / 0.9792 | 1.7018 / 1.8482 | 6.3512 / 6.8743 | 12.6x -> 7.7x |
| `material_shortfall.tag_65` | 0.6663 / 0.7277 | 1.3337 / 1.3785 | 4.0608 / 4.1608 | 1.7x -> 6.1x |
| `material_shortfall.tag_129` | 0.6755 / 0.7402 | 1.3663 / 1.4639 | 3.9701 / 4.1046 | 1.7x -> 5.9x |
| `material_shortfall.tag_256` | 0.7055 / 0.7316 | 1.3966 / 1.5174 | 4.1993 / 4.3535 | 1.6x -> 6.0x |
| `material_shortfall.tag_1000` | 1.2536 / 1.5780 | 2.4945 / 2.8009 | 8.6323 / 8.8235 | 2.1x -> 6.9x |
| `material_shortfall.overlap_alloy` | 0.5491 / 0.6365 | 2.1988 / 2.4299 | 6.6900 / 6.9668 | 13.1x -> 12.2x |
| `evidence_generation.item_uses` | 0.2315 / 0.3462 | 0.5262 / 0.6634 | 1.1231 / 1.2177 | 14.4x -> 4.9x |
| `evidence_generation.item_count_tag_1000` | 1.1058 / 1.1302 | 2.8290 / 3.1893 | 8.3850 / 8.4621 | 9.2x -> 7.6x |
| `evidence_generation.material_shortfall` | 0.4168 / 0.4616 | 1.5590 / 1.6139 | 6.2196 / 6.4249 | 12.2x -> 14.9x |
| `evidence_generation.recipe_diagnosis` | 0.4038 / 0.4829 | 1.5366 / 1.7712 | 6.1261 / 6.3317 | 15.7x -> 15.2x |
| `inventory_aggregation.ingest_containers` | 0.1615 / 0.3087 | 0.3497 / 0.6017 | 0.9715 / 1.7132 | 133.8x -> 6.0x |
| `inventory_aggregation.inspect_full` | 0.2604 / 0.3400 | 1.1003 / 1.3673 | 4.8573 / 5.2411 | 22.0x -> 18.7x |
| `inventory_aggregation.inspect_filtered` | 0.2821 / 0.5535 | 1.1885 / 1.4497 | 3.9438 / 5.0027 | 14.5x -> 14.0x |
| `planning.prepare_turn_passthrough` | 0.0262 / 0.0597 | 0.0268 / 0.0348 | 0.0297 / 0.0437 | 1.0x -> 1.1x |
| `planning.prepare_turn_open_ended` | 4.2527 / 5.2018 | 5.3063 / 7.7557 | 9.9229 / 12.938 | 1.5x -> 2.3x |
| `planning_tool.query_inventory` | 0.1966 / 0.2285 | 0.6553 / 0.7165 | 2.6878 / 2.8380 | 13.4x -> 13.7x |
| `planning_tool.query_inventory_tag_1000` | 0.9123 / 0.9666 | 2.3479 / 2.3879 | 8.4214 / 12.154 | 7.5x -> 9.2x |
| `planning_tool.query_item_uses` | 0.0471 / 0.0750 | 0.0430 / 0.0585 | 0.0538 / 0.0884 | 2.6x -> 1.1x |
| `planning_tool.find_cross_mod_links` | 0.1273 / 0.2132 | 0.1135 / 0.1848 | 0.1272 / 0.2144 | 2.5x -> 1.0x |

## 5. Regression Check Across All 62 Ops x 3 Tiers (`> 10%` on P50 or P95)

### Tier `small` (`16` raw flags / `3` material `> 0.1 ms` flags)

| Operation | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---:|---:|---:|---:|---:|---:|
| `item_lookup.display_name` | 0.0038 | 0.0054 | +44.18% (0.0017 ms) | 0.0238 | 0.0231 | -2.67% (-0.0006 ms) |
| `item_lookup.tag_65` | 0.0044 | 0.0047 | +6.52% (0.0003 ms) | 0.0059 | 0.0187 | +215.68% (0.0128 ms) |
| `find_recipes.iron_pickaxe` | 0.0083 | 0.0068 | -18.45% (-0.0015 ms) | 0.0105 | 0.0210 | +99.72% (0.0105 ms) |
| `material_shortfall.shield` | 0.5481 | 0.8265 | +50.80% (0.2784 ms) | 0.7296 | 0.9792 | +34.22% (0.2496 ms) |
| `material_shortfall.overlap_alloy` | 0.5031 | 0.5491 | +9.14% (0.046 ms) | 0.5758 | 0.6365 | +10.55% (0.0607 ms) |
| `inventory_aggregation.inspect_full` | 0.2297 | 0.2604 | +13.35% (0.0307 ms) | 0.3127 | 0.3400 | +8.73% (0.0273 ms) |
| `evidence_generation.held_item` | 0.2655 | 0.4889 | +84.13% (0.2234 ms) | 0.3693 | 0.5659 | +53.25% (0.1966 ms) |
| `evidence_generation.item_count_tag_129` | 0.2531 | 0.3088 | +21.99% (0.0557 ms) | 0.2829 | 0.3300 | +16.67% (0.0471 ms) |
| `evidence_generation.item_count_tag_256` | 0.3076 | 0.3786 | +23.07% (0.071 ms) | 0.3294 | 0.4043 | +22.77% (0.075 ms) |
| `evidence_generation.item_count_tag_1000` | 0.8869 | 1.1058 | +24.68% (0.2189 ms) | 0.9076 | 1.1302 | +24.53% (0.2227 ms) |
| `evidence_generation.targeted_block` | 0.1920 | 0.1873 | -2.45% (-0.0047 ms) | 0.2165 | 0.2413 | +11.46% (0.0248 ms) |
| `evidence_generation.machine_processing` | 0.1656 | 0.1926 | +16.29% (0.027 ms) | 0.2020 | 0.2405 | +19.06% (0.0385 ms) |
| `evidence_generation.process_heating` | 0.0260 | 0.0262 | +0.92% (0.0002 ms) | 0.0339 | 0.0397 | +17.04% (0.0058 ms) |
| `planning_tool.query_item_uses` | 0.0492 | 0.0471 | -4.17% (-0.0021 ms) | 0.0659 | 0.0750 | +13.73% (0.0091 ms) |
| `planning_tool.query_observations` | 0.0336 | 0.0409 | +21.65% (0.0073 ms) | 0.0517 | 0.0761 | +47.16% (0.0244 ms) |
| `planning_tool.find_cross_mod_links` | 0.1107 | 0.1273 | +14.95% (0.0165 ms) | 0.1749 | 0.2132 | +21.92% (0.0383 ms) |

### Tier `medium` (`21` raw flags / `7` material `> 0.1 ms` flags)

| Operation | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---:|---:|---:|---:|---:|---:|
| `item_lookup.display_name` | 0.0040 | 0.0060 | +50.19% (0.002 ms) | 0.0213 | 0.0158 | -25.91% (-0.0055 ms) |
| `item_lookup.tag_65` | 0.0051 | 0.0059 | +15.20% (0.0008 ms) | 0.0195 | 0.0359 | +83.77% (0.0164 ms) |
| `item_lookup.tag_129` | 0.0069 | 0.0073 | +6.05% (0.0004 ms) | 0.0083 | 0.0203 | +145.95% (0.012 ms) |
| `item_lookup.tag_256` | 0.0102 | 0.0099 | -3.19% (-0.0003 ms) | 0.0238 | 0.0369 | +54.61% (0.013 ms) |
| `find_recipes.iron_pickaxe` | 0.0082 | 0.0076 | -7.35% (-0.0006 ms) | 0.0142 | 0.0171 | +20.34% (0.0029 ms) |
| `find_recipes.shield` | 0.0053 | 0.0051 | -4.70% (-0.0003 ms) | 0.0064 | 0.0202 | +212.85% (0.0137 ms) |
| `material_shortfall.overlap_alloy` | 1.7083 | 2.1988 | +28.71% (0.4905 ms) | 1.8054 | 2.4299 | +34.59% (0.6245 ms) |
| `material_shortfall.carried_unknown` | 1.3779 | 2.5615 | +85.90% (1.1836 ms) | 2.4694 | 2.8091 | +13.76% (0.3397 ms) |
| `inventory_aggregation.count_concrete` | 0.1085 | 0.1187 | +9.47% (0.0103 ms) | 0.1284 | 0.1519 | +18.31% (0.0235 ms) |
| `inventory_aggregation.inspect_full` | 1.0797 | 1.1003 | +1.91% (0.0206 ms) | 1.1027 | 1.3673 | +23.99% (0.2646 ms) |
| `evidence_generation.held_item` | 0.3034 | 0.5233 | +72.47% (0.2199 ms) | 0.3991 | 0.5944 | +48.95% (0.1953 ms) |
| `evidence_generation.item_count_tag_256` | 1.0154 | 1.6884 | +66.27% (0.6729 ms) | 1.0473 | 3.1107 | +197.00% (2.0633 ms) |
| `evidence_generation.item_count_tag_1000` | 2.3545 | 2.8290 | +20.15% (0.4745 ms) | 2.3773 | 3.1893 | +34.16% (0.812 ms) |
| `evidence_generation.chest_contents_historical_double` | 0.0687 | 0.0710 | +3.35% (0.0023 ms) | 0.1069 | 0.1198 | +12.14% (0.013 ms) |
| `evidence_generation.targeted_block` | 0.1871 | 0.2059 | +10.01% (0.0187 ms) | 0.2371 | 0.2349 | -0.95% (-0.0022 ms) |
| `evidence_generation.targeted_entity` | 0.2520 | 0.2484 | -1.44% (-0.0036 ms) | 0.2804 | 0.3318 | +18.34% (0.0514 ms) |
| `evidence_generation.recipe_diagnosis` | 1.4830 | 1.5366 | +3.61% (0.0536 ms) | 1.5571 | 1.7712 | +13.75% (0.2142 ms) |
| `planning_tool.inspect_target` | 0.0362 | 0.0411 | +13.42% (0.0049 ms) | 0.0603 | 0.0609 | +1.14% (0.0007 ms) |
| `planning_tool.inspect_held_item` | 0.0188 | 0.0215 | +14.54% (0.0027 ms) | 0.0375 | 0.0350 | -6.53% (-0.0024 ms) |
| `planning_tool.identify_mod` | 0.0300 | 0.0383 | +27.57% (0.0083 ms) | 0.0605 | 0.0720 | +19.11% (0.0116 ms) |
| `planning_tool.query_recipe_cached_hit` | 0.0018 | 0.0019 | +2.21% (0.0 ms) | 0.0026 | 0.0034 | +30.43% (0.0008 ms) |

### Tier `large` (`18` raw flags / `5` material `> 0.1 ms` flags)

| Operation | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---:|---:|---:|---:|---:|---:|
| `item_lookup.display_name` | 0.0040 | 0.0063 | +57.00% (0.0023 ms) | 0.0158 | 0.0229 | +44.67% (0.0071 ms) |
| `item_lookup.tag_65` | 0.0057 | 0.0135 | +135.16% (0.0078 ms) | 0.0308 | 0.0314 | +2.06% (0.0006 ms) |
| `item_lookup.tag_129` | 0.0090 | 0.0220 | +144.74% (0.013 ms) | 0.0229 | 0.0649 | +183.30% (0.042 ms) |
| `item_lookup.tag_256` | 0.0101 | 0.0111 | +9.82% (0.001 ms) | 0.0108 | 0.0336 | +212.72% (0.0229 ms) |
| `item_lookup.tag_1000` | 0.0359 | 0.0388 | +8.16% (0.0029 ms) | 0.0493 | 0.0652 | +32.30% (0.0159 ms) |
| `find_recipes.iron_pickaxe` | 0.0087 | 0.0087 | -0.40% (-0.0 ms) | 0.0198 | 0.0302 | +52.72% (0.0104 ms) |
| `find_recipes.shield` | 0.0054 | 0.0060 | +10.85% (0.0006 ms) | 0.0087 | 0.0216 | +148.12% (0.0129 ms) |
| `material_shortfall.iron_pickaxe` | 3.2435 | 3.3090 | +2.02% (0.0655 ms) | 3.4306 | 7.7919 | +127.13% (4.3614 ms) |
| `material_shortfall.carried_unknown` | 5.1129 | 5.4549 | +6.69% (0.342 ms) | 5.4035 | 7.0131 | +29.79% (1.6096 ms) |
| `inventory_aggregation.inspect_filtered` | 3.9054 | 3.9438 | +0.98% (0.0384 ms) | 4.0386 | 5.0027 | +23.87% (0.9641 ms) |
| `evidence_generation.held_item` | 0.5523 | 0.5103 | -7.61% (-0.0421 ms) | 0.6856 | 0.7729 | +12.73% (0.0873 ms) |
| `evidence_generation.item_count` | 2.9058 | 2.7081 | -6.80% (-0.1977 ms) | 2.9595 | 3.8562 | +30.30% (0.8968 ms) |
| `evidence_generation.targeted_block` | 0.2121 | 0.2209 | +4.14% (0.0088 ms) | 0.2852 | 0.3215 | +12.71% (0.0363 ms) |
| `evidence_generation.process_heating` | 0.0290 | 0.0291 | +0.43% (0.0001 ms) | 0.0466 | 0.0550 | +18.04% (0.0084 ms) |
| `evidence_generation.output_probability` | 0.0307 | 0.0395 | +28.80% (0.0088 ms) | 0.0434 | 0.0534 | +23.11% (0.01 ms) |
| `planning_tool.inspect_target` | 0.0362 | 0.0365 | +1.01% (0.0004 ms) | 0.0559 | 0.0639 | +14.42% (0.0081 ms) |
| `planning_tool.identify_mod` | 0.0297 | 0.0316 | +6.54% (0.0019 ms) | 0.0431 | 0.0525 | +21.81% (0.0094 ms) |
| `planning_tool.query_inventory_tag_1000` | 8.1995 | 8.4214 | +2.71% (0.2219 ms) | 8.4140 | 12.154 | +44.45% (3.7402 ms) |
