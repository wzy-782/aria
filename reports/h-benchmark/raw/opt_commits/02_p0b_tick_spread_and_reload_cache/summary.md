# 02_p0b_tick_spread_and_reload_cache — 22-Mod GameTest Before vs. After Measurement

- **Baseline**: `main` `50ca491` (`reports/h-benchmark/raw/main-50ca491/gametest/`, PIDs `[1604479, 1611300, 1614955]`)
- **Previous Step**: `P0a` (PIDs `[1797723, 1799148, 1800557]`)
- **Candidate**: `92e2e80+P0b(working-tree)` (`3×` uncontended `runGameTestServer`, all `31/31` PASS, PIDs `[1956126, 1957606, 1959080]`)
- **JAR SHA-256**: `45bc5afb4cde1a1508d34f70b0eb995a203e0191f5808ae47e4de6d7c94714b3` (`1487977` bytes)
- **Runtime**: `21.0.13.1+2-LTS`, `loadedFmlModCount=[22, 22, 22]`, `heapMaxMiB=4096.0`
- **100% Output Identity**: `PASS` (`37/37` checks exact match)
- **Regression Gate (`> 10%` vs `main-50ca491`)**: `6` raw flags / `0` material (`> 0.1 ms` delta) flags across `70` compared metrics

## 0. Incremental Tick-Spread Cold Capture (100% Cold — All 5 Caches Cleared)

- **Pooled Slices across `3×3 = 9` full cold captures (`budget = 12 ms`, `maxWorkUnits = 500`)**:
  - `N = 209` slices (`per_run_n = [72, 63, 74]`, slice counts per capture = `[30, 21, 21, 21, 21, 21, 30, 23, 21]`)
  - **P50 = `5.5982 ms`**, **P95 = `12.221 ms`**, **Max = `29.994 ms`**, Min = `0.0961 ms`, Mean = `6.6095 ms`
  - Per-run P50 = `[6.5398, 3.2874, 6.6522]`, Per-run P95 = `[15.9432, 8.853, 13.3893]`, Per-run Max = `[29.9936, 12.7226, 26.202]`
  - Mean transient alloc/slice = `3.45 MiB`, Max alloc/slice = `19.07 MiB`, GC = `0 / 0 ms`
  - `outputIdenticalToSyncCapture = True`, `provenanceIdenticalToFallback = True`, `allCachesCleared = True`

| Phase | Per-Run Max (ms) | Overall Max (ms) |
|---|---|---:|
| `INIT_AND_ITEMS` | `[12.028, 9.0802, 12.0237]` | 12.028 |
| `TAGS_SWEEP` | `[9.9847, 4.5325, 11.2122]` | 11.212 |
| `PROVENANCE` | `[29.9936, 12.7226, 26.202]` | 29.994 |
| `RECIPES_INIT` | `[6.5445, 3.9029, 5.7815]` | 6.5445 |
| `RECIPES_BATCH` | `[12.1835, 6.8087, 12.1678]` | 12.184 |
| `FINALIZE` | `[5.6126, 3.2605, 5.9165]` | 5.9165 |

## 1. Server-Thread Capture & Index Build (Pooled N>=10)

| Metric | N | Base P50 | P0a P50 | Opt P50 | vs Base | vs P0a | Base P95 | P0a P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `serverCapture.serverThreadCaptureColdCacheCleared` | 15 | 220.157 | 72.506 | 81.631 | -62.92% | +12.58% | 236.367 | 98.114 | 104.237 | -55.90% | 106.092 | 204.86 MiB -> 67.94 MiB | 6/47ms -> 0/0ms |
| `serverCapture.serverThreadCaptureWarmSameRecipeManager` | 30 | 54.705 | 24.931 | 7.1298 | -86.97% | -71.40% | 63.616 | 26.286 | 8.0714 | -87.31% | 8.5672 | 57.29 MiB -> 3.58 MiB | 1/8ms -> 0/0ms |
| `serverCapture.indexBuildAsyncSubmitWarm` | 30 | 0.2998 | 0.3242 | 0.3183 | +6.17% | -1.82% | 0.5146 | 0.4452 | 0.4605 | -10.51% | 0.7405 | 640 B -> 640 B | 0/0ms -> 0/0ms |
| `serverCapture.indexBuildAsyncWallWarm` | 30 | 120.122 | 119.405 | 121.248 | +0.94% | +1.54% | 129.690 | 136.294 | 128.863 | -0.64% | 129.964 | N/A | 3/8ms -> 1/0ms |
| `serverCapture.indexBuildSyncWarm` | 30 | 122.308 | 119.872 | 122.672 | +0.30% | +2.34% | 134.961 | 132.085 | 138.193 | +2.39% | 143.418 | 100.93 MiB -> 100.93 MiB | 8/65ms -> 9/95ms |

## 2. Cold Capture Sub-Phase Decomposition (Pooled N=15)

| Metric | N | Base P50 | P0a P50 | Opt P50 | vs Base | vs P0a | Base P95 | P0a P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `subphase.itemsAndTagsMs` | 15 | 20.111 | 3.0150 | 2.7360 | -86.40% | -9.25% | 25.264 | 3.3701 | 3.9343 | -84.43% | 3.9980 | N/A | N/A |
| `subphase.provenanceListOnlyMs` | 15 | 15.765 | 15.386 | 15.655 | -0.70% | +1.75% | 17.295 | 33.320 | 17.330 | +0.20% | 17.875 | N/A | N/A |
| `subphase.itemsTagsAndProvenanceMs` | 15 | 45.709 | 19.414 | 3.8660 | -91.54% | -80.09% | 52.397 | 29.658 | 10.774 | -79.44% | 25.422 | N/A | N/A |
| `subphase.derivedProvenanceDeltaMs` | 15 | 25.913 | 16.137 | 1.0550 | -95.93% | -93.46% | 32.136 | 26.733 | 7.8058 | -75.71% | 22.846 | N/A | N/A |
| `subphase.derivedRecipeExtractionColdMissDeltaMs` | 15 | 164.328 | 43.522 | 61.367 | -62.66% | +41.00% | 174.630 | 49.531 | 75.217 | -56.93% | 76.506 | N/A | N/A |
| `subphase.derivedRecipeExtractionWarmHitDeltaMs` | 15 | 10.165 | 5.9870 | 5.6650 | -44.27% | -5.38% | 21.489 | 9.6974 | 7.5487 | -64.87% | 8.3180 | N/A | N/A |
| `subphase.fullCaptureColdCacheMissMs` | 15 | 210.380 | 63.951 | 66.106 | -68.58% | +3.37% | 220.330 | 71.418 | 79.576 | -63.88% | 80.543 | N/A | N/A |
| `subphase.fullCaptureWarmCacheHitMs` | 15 | 55.877 | 25.872 | 9.4370 | -83.11% | -63.52% | 68.102 | 28.883 | 11.987 | -82.40% | 12.620 | N/A | N/A |

## 3. Low-N Raw Metrics (N=3, P95 = N/A raw only)

| Metric | N | Base Raw (ms) | P0a Raw (ms) | Opt Raw (ms) | Base Med | P0a Med | Opt Med | vs Base |
|---|---:|---|---|---|---:|---:|---:|---:|
| `serverCapture.coldFirstSamplePerRun_N3` | 3 | `[221.7636, 224.0197, 230.2267]` | `[100.6245, 77.1209, 80.7721]` | `[106.0916, 103.3157, 103.4429]` | 224.020 | 80.772 | 103.443 | -53.82% |
| `j3.captureDurationMs_N3` | 3 | `[63.0, 65.0, 62.0]` | `[26.0, 30.0, 27.0]` | `[14.0, 13.0, 16.0]` | 63.000 | 27.000 | 14.000 | -77.78% |
| `j3.indexBuildDurationMs_N3` | 3 | `[103.0, 106.0, 104.0]` | `[100.0, 108.0, 105.0]` | `[101.0, 100.0, 106.0]` | 104.000 | 105.000 | 101.000 | -2.88% |
| `reload.datapackLoad.reloadResourcesTotalServerBlockMs_N3` | 3 | `[1645.0449, 1655.1783, 1545.8573]` | `[1376.1246, 1391.5786, 1365.0437]` | `[1326.4395, 1338.2572, 1390.2551]` | 1645.045 | 1376.125 | 1338.257 | -18.65% |
| `reload.datapackLoad.tagsUpdatedEventServerBracketMs_N3` | 3 | `[331.7297, 335.93, 328.579]` | `[149.5626, 162.9359, 174.6172]` | `[67.0266, 61.3299, 62.2437]` | 331.730 | 162.936 | 62.244 | -81.24% |
| `reload.datapackLoad.tagsHighestToAriaCaptureDispatchMs_N3` | 3 | `[330.468, 335.0787, 328.1592]` | `[148.4111, 161.8892, 173.6652]` | `[66.2212, 60.5408, 61.6253]` | 330.468 | 161.889 | 61.625 | -81.35% |
| `reload.datapackLoad.datapackSyncEventServerBracketMs_N3` | 3 | `[5.8916, 5.7919, 4.8772]` | `[6.0325, 5.6876, 5.0442]` | `[6.4768, 6.0848, 5.2503]` | 5.7919 | 5.6876 | 6.0848 | +5.06% |
| `reload.datapackLoad.serviceReportedLastBuildDurationMs_N3` | 3 | `[116.0, 131.0, 125.0]` | `[123.0, 124.0, 118.0]` | `[119.0, 128.0, 113.0]` | 125.000 | 123.000 | 119.000 | -4.80% |
| `reload.datapackLoad.concurrentReaderAsyncRebuildWindowMs_N3` | 3 | `[143.8512, 151.5291, 147.7674]` | `[141.3725, 144.5604, 149.4412]` | `[145.256, 146.731, 139.7402]` | 147.767 | 144.560 | 145.256 | -1.70% |
| `reload.datapackLoad.postReloadJoinWindowMs_N3` | 3 | `[127.8883, 135.6432, 125.494]` | `[124.3714, 126.938, 133.4017]` | `[127.5663, 130.5152, 125.134]` | 127.888 | 126.938 | 127.566 | -0.25% |
| `reload.datapackRemoval.reloadResourcesTotalServerBlockMs_N3` | 3 | `[1313.3063, 1370.1428, 1401.7164]` | `[1143.6206, 1306.213, 1245.833]` | `[1091.715, 1257.0408, 1125.3088]` | 1370.143 | 1245.833 | 1125.309 | -17.87% |
| `reload.datapackRemoval.tagsUpdatedEventServerBracketMs_N3` | 3 | `[281.0943, 296.387, 306.3408]` | `[112.5687, 132.6788, 123.7992]` | `[48.1759, 55.2739, 49.3719]` | 296.387 | 123.799 | 49.372 | -83.34% |
| `reload.datapackRemoval.tagsHighestToAriaCaptureDispatchMs_N3` | 3 | `[280.771, 295.9946, 305.5348]` | `[112.251, 132.2641, 123.462]` | `[47.8711, 54.9236, 49.0667]` | 295.995 | 123.462 | 49.067 | -83.42% |
| `reload.datapackRemoval.datapackSyncEventServerBracketMs_N3` | 3 | `[3.5918, 4.4758, 5.3072]` | `[3.5614, 4.0725, 3.3416]` | `[3.517, 3.2891, 3.5802]` | 4.4758 | 3.5614 | 3.5170 | -21.42% |
| `reload.datapackRemoval.serviceReportedLastBuildDurationMs_N3` | 3 | `[118.0, 107.0, 108.0]` | `[118.0, 116.0, 111.0]` | `[115.0, 102.0, 105.0]` | 108.000 | 116.000 | 105.000 | -2.78% |
| `reload.datapackRemoval.concurrentReaderAsyncRebuildWindowMs_N3` | 3 | `[137.4218, 130.1934, 130.3766]` | `[136.3229, 145.7881, 133.7697]` | `[136.8751, 121.2291, 135.3384]` | 130.377 | 136.323 | 135.338 | +3.81% |
| `reload.datapackRemoval.postReloadJoinWindowMs_N3` | 3 | `[131.6218, 123.3127, 121.9787]` | `[130.5288, 138.9931, 128.0639]` | `[131.337, 115.6084, 129.6673]` | 123.313 | 130.529 | 129.667 | +5.15% |

## 4. Real `/reload` Aria Breakdown, Cache Work Stats & GC/Heap Delta (N=3 Raw)

- **datapackLoad**:
  - `ariaOwnCaptureServerThread` (N=3 raw, P95=N/A): **`[44.9523, 43.2239, 46.216]` ms** (median **`44.952 ms`**, max `46.216 ms`)
  - Derived non-Aria listeners inside `tagsUpdatedEventServerBracket` (N=3 raw): `[22.0743, 18.106, 16.0277]` ms (median `18.106 ms`)
  - `ariaReloadCaptureWorkStats` (3 runs): `[{'immutablePackCacheHits': 4632, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 24}, {'immutablePackCacheHits': 4632, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 24}, {'immutablePackCacheHits': 4632, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 24}]`
  - `recipeObjectIdentityChangedAcrossReload`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `reloadGcCountDelta`: base=`[11.0, 11.0, 10.0]`, opt=`[8.0, 15.0, 9.0]`; `reloadGcTimeMsDelta`: base=`[63.0, 65.0, 58.0]`, opt=`[48.0, 79.0, 56.0]`
  - `reloadHeapUsedDeltaMiB`: base=`[230.645, 532.006, -196.912]`, opt=`[161.073, 71.603, -2.697]`
  - `oldShieldReturnedAsVerifiedCurrentBeforeDispatch`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `firstFreshnessDuringRebuild` (opt): `['INCOMPLETE', 'INCOMPLETE', 'INCOMPLETE']` / `['index_rebuilding_pending_gen_3', 'index_rebuilding_pending_gen_3', 'index_rebuilding_pending_gen_3']`
- **datapackRemoval**:
  - `ariaOwnCaptureServerThread` (N=3 raw, P95=N/A): **`[32.6373, 36.1516, 32.9942]` ms** (median **`32.994 ms`**, max `36.152 ms`)
  - Derived non-Aria listeners inside `tagsUpdatedEventServerBracket` (N=3 raw): `[15.5386, 19.1223, 16.3777]` ms (median `16.378 ms`)
  - `ariaReloadCaptureWorkStats` (3 runs): `[{'immutablePackCacheHits': 4633, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 23}, {'immutablePackCacheHits': 4633, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 23}, {'immutablePackCacheHits': 4633, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 23}]`
  - `recipeObjectIdentityChangedAcrossReload`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `reloadGcCountDelta`: base=`[5.0, 5.0, 10.0]`, opt=`[4.0, 7.0, 4.0]`; `reloadGcTimeMsDelta`: base=`[38.0, 37.0, 62.0]`, opt=`[33.0, 50.0, 31.0]`
  - `reloadHeapUsedDeltaMiB`: base=`[-75.077, 19.388, -212.394]`, opt=`[115.992, 86.3, 91.992]`
  - `oldShieldReturnedAsVerifiedCurrentBeforeDispatch`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `firstFreshnessDuringRebuild` (opt): `['INCOMPLETE', 'INCOMPLETE', 'INCOMPLETE']` / `['index_rebuilding_pending_gen_4', 'index_rebuilding_pending_gen_4', 'index_rebuilding_pending_gen_4']`

## 5. 22-Mod GC-Settled Retained Heap (N=9 Raw Trials, P95 = N/A)

- Baseline (`50ca491`): median `3.240 MiB`, per-run medians `[3.239, 3.241, 3.24]`, raw `[3.241, 3.239, 3.239, 3.251, 3.241, 3.241, 3.24, 3.24, 3.24]`
- Candidate (`92e2e80+P0b(working-tree)`): median `3.241 MiB`, per-run medians `[3.241, 3.241, 3.241]`, raw `[3.241, 3.241, 3.241, 3.241, 3.241, 3.243, 3.241, 3.218, 3.241]`

## 6. Per-Turn Capture (22-Mod)

| Metric | N | Base P50 | P0a P50 | Opt P50 | vs Base | vs P0a | Base P95 | P0a P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `turnContext.turnContext_moddedBlock` | 90 | 0.5283 | 0.6004 | 0.5681 | +7.53% | -5.38% | 1.2652 | 1.8314 | 0.9089 | -28.16% | 1.7047 | 166.5 KiB -> 166.5 KiB | 0/0ms -> 0/0ms |
| `turnContext.turnContext_entity` | 90 | 0.3397 | 0.3656 | 0.3258 | -4.09% | -10.89% | 0.5783 | 0.5834 | 0.4916 | -14.99% | 0.6947 | 156.4 KiB -> 156.2 KiB | 0/0ms -> 0/0ms |
| `turnContext.turnContext_asyncBridgeRoundTrip` | 90 | 0.5777 | 0.5683 | 0.5349 | -7.41% | -5.88% | 1.2824 | 1.4196 | 1.1076 | -13.63% | 1.4829 | N/A | 0/0ms -> 0/0ms |

## 7. Steady Per-Tick & Event Hooks (22-Mod)

| Metric | N | Base P50 | P0a P50 | Opt P50 | vs Base | vs P0a | Base P95 | P0a P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `hook.serverTickEventPost_quietNon20th` | 180 | 0.0002 | 0.0002 | 0.0001 | -50.00% | -50.00% | 0.0006 | 0.0006 | 0.0002 | -66.67% | 0.0092 | 0 B -> 0 B | 0/0ms -> 0/0ms |
| `hook.serverTickEventPost_20thTick` | 180 | 0.0004 | 0.0003 | 0.0001 | -75.00% | -66.67% | 0.0013 | 0.0006 | 0.0003 | -76.92% | 0.0019 | 56 B -> 56 B | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_tickQuietNon20th` | 180 | 0.0001 | 0.0001 | 0.0001 | 0.00% | 0.00% | 0.0002 | 0.0003 | 0.0002 | 0.00% | 0.0073 | 0 B -> 0 B | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_tick20thMovingBlocksAndChunks` | 180 | 0.0062 | 0.0063 | 0.0063 | +1.61% | 0.00% | 0.0173 | 0.0177 | 0.0160 | -7.51% | 0.0641 | 530 B -> 527 B | 0/0ms -> 0/0ms |
| `hook.blockEvent_breakEvent` | 180 | 0.0048 | 0.0034 | 0.0033 | -31.25% | -2.94% | 0.0162 | 0.0146 | 0.0160 | -1.23% | 0.7418 | 797 B -> 797 B | 0/0ms -> 0/0ms |
| `hook.itemEntityPickupEvent_post` | 180 | 0.0212 | 0.0196 | 0.0188 | -11.32% | -4.08% | 0.0587 | 0.0402 | 0.0342 | -41.74% | 0.0570 | 9.6 KiB -> 9.6 KiB | 0/0ms -> 0/0ms |
| `hook.playerContainerEvent_open` | 180 | 0.0495 | 0.0503 | 0.0507 | +2.42% | +0.80% | 0.1032 | 0.1373 | 0.1162 | +12.60% | 0.4664 | 22.1 KiB -> 22.0 KiB | 0/0ms -> 0/0ms |
| `hook.playerContainerEvent_close` | 180 | 0.0508 | 0.0517 | 0.0515 | +1.38% | -0.39% | 0.1064 | 0.1140 | 0.1095 | +2.91% | 0.3346 | 22.1 KiB -> 22.0 KiB | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_recordItemPickup` | 180 | 0.0099 | 0.0098 | 0.0100 | +1.01% | +2.04% | 0.0276 | 0.0314 | 0.0274 | -0.72% | 0.5090 | 6.0 KiB -> 6.0 KiB | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_recordEntityEncounter` | 180 | 0.0083 | 0.0081 | 0.0079 | -4.82% | -2.47% | 0.0117 | 0.0123 | 0.0120 | +2.56% | 0.0492 | 7.4 KiB -> 7.4 KiB | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_recordTurnContextPerception` | 180 | 0.0204 | 0.0192 | 0.0194 | -4.90% | +1.04% | 0.0624 | 0.0514 | 0.0359 | -42.47% | 0.2590 | 11.2 KiB -> 11.2 KiB | 0/0ms -> 0/0ms |

## 8. Off-Thread Per-Question Evidence (22-Mod)

| Metric | N | Base P50 | P0a P50 | Opt P50 | vs Base | vs P0a | Base P95 | P0a P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `ev22.identify_held_item` | 75 | 0.4083 | 0.3975 | 0.4031 | -1.27% | +1.41% | 0.6000 | 0.5668 | 0.5454 | -9.10% | 0.6864 | 66.4 KiB -> 66.4 KiB | 1/1ms -> 0/0ms |
| `ev22.identify_held_mod` | 75 | 0.3787 | 0.3808 | 0.3743 | -1.16% | -1.71% | 0.4887 | 0.4992 | 0.5452 | +11.56% | 0.6885 | 75.8 KiB -> 75.8 KiB | 0/0ms -> 0/0ms |
| `ev22.crafting_recipe` | 75 | 0.2921 | 0.2945 | 0.2904 | -0.58% | -1.39% | 0.4148 | 0.4272 | 0.4191 | +1.04% | 0.4831 | 58.5 KiB -> 58.5 KiB | 0/0ms -> 0/0ms |
| `ev22.crafting_recipe_modded` | 75 | 0.2382 | 0.2485 | 0.2497 | +4.83% | +0.48% | 0.3568 | 0.3556 | 0.3587 | +0.53% | 0.5878 | 59.4 KiB -> 59.4 KiB | 0/0ms -> 0/0ms |
| `ev22.item_uses` | 75 | 0.6565 | 0.6550 | 0.6568 | +0.05% | +0.27% | 0.8933 | 1.0757 | 0.9357 | +4.75% | 1.3875 | 330.7 KiB -> 330.7 KiB | 0/0ms -> 0/0ms |
| `ev22.item_count_concrete` | 75 | 0.2341 | 0.2576 | 0.2455 | +4.87% | -4.70% | 0.3651 | 0.4612 | 0.4333 | +18.68% | 0.6735 | 120.9 KiB -> 120.6 KiB | 0/0ms -> 0/0ms |
| `ev22.item_count_tag_planks` | 75 | 0.1031 | 0.1075 | 0.1052 | +2.04% | -2.14% | 0.1384 | 0.1782 | 0.1460 | +5.49% | 0.2493 | 35.8 KiB -> 35.8 KiB | 0/0ms -> 0/0ms |
| `ev22.item_count_tag_large` | 75 | 0.1305 | 0.1340 | 0.1313 | +0.61% | -2.01% | 0.1850 | 0.1811 | 0.1813 | -2.00% | 0.2284 | 92.2 KiB -> 92.2 KiB | 0/0ms -> 0/0ms |
| `ev22.material_shortfall` | 75 | 0.2242 | 0.2212 | 0.2190 | -2.32% | -0.99% | 0.3327 | 0.4491 | 0.3934 | +18.24% | 0.5681 | 79.9 KiB -> 79.9 KiB | 0/0ms -> 0/0ms |
| `ev22.targeted_modded_block` | 75 | 1.2847 | 1.2960 | 1.2932 | +0.66% | -0.22% | 1.3570 | 1.3845 | 1.3497 | -0.54% | 1.3877 | 1006.7 KiB -> 1006.7 KiB | 0/0ms -> 0/0ms |
| `ev22.targeted_entity` | 75 | 0.2995 | 0.2970 | 0.2993 | -0.07% | +0.77% | 0.3518 | 0.3538 | 0.3695 | +5.03% | 0.5061 | 48.7 KiB -> 48.7 KiB | 0/0ms -> 0/0ms |
| `ev22.exploration` | 75 | 0.2323 | 0.2329 | 0.2371 | +2.07% | +1.80% | 0.2677 | 0.2690 | 0.2793 | +4.33% | 0.3415 | 66.4 KiB -> 66.4 KiB | 0/0ms -> 0/0ms |
| `ev22.chest_contents` | 75 | 0.0594 | 0.0604 | 0.0588 | -1.01% | -2.65% | 0.0773 | 0.0765 | 0.0757 | -2.07% | 0.0804 | 16.5 KiB -> 16.5 KiB | 0/0ms -> 0/0ms |
| `ev22.recipe_diagnosis` | 75 | 0.1775 | 0.1760 | 0.1746 | -1.63% | -0.80% | 0.2538 | 0.3472 | 0.2896 | +14.11% | 0.3445 | 68.2 KiB -> 68.2 KiB | 0/0ms -> 0/0ms |

## 9. Measure-Only Planning & 8 Local Tools (22-Mod)

| Metric | N | Base P50 | P0a P50 | Opt P50 | vs Base | vs P0a | Base P95 | P0a P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `plan22.prepare_turn_passthrough` | 75 | 0.0359 | 0.0366 | 0.0365 | +1.67% | -0.27% | 0.0459 | 0.0567 | 0.0511 | +11.33% | 0.0664 | 5.6 KiB -> 5.6 KiB | 0/0ms -> 0/0ms |
| `plan22.prepare_turn_open_ended` | 75 | 3.4863 | 3.3568 | 3.4350 | -1.47% | +2.33% | 4.3455 | 3.9430 | 4.2792 | -1.53% | 14.427 | 3.42 MiB -> 3.41 MiB | 1/9ms -> 2/9ms |
| `tool22.inspect_target` | 75 | 0.0439 | 0.0452 | 0.0450 | +2.51% | -0.44% | 0.0689 | 0.0683 | 0.0705 | +2.32% | 0.0873 | 14.2 KiB -> 14.2 KiB | 0/0ms -> 0/0ms |
| `tool22.inspect_held_item` | 75 | 0.0276 | 0.0282 | 0.0279 | +1.09% | -1.06% | 0.0634 | 0.0600 | 0.0581 | -8.36% | 0.0815 | 18.2 KiB -> 18.2 KiB | 0/0ms -> 0/0ms |
| `tool22.identify_mod` | 75 | 0.0467 | 0.0463 | 0.0454 | -2.78% | -1.94% | 0.0690 | 0.0624 | 0.0723 | +4.78% | 0.1039 | 12.1 KiB -> 12.1 KiB | 0/0ms -> 0/0ms |
| `tool22.query_inventory` | 75 | 0.0806 | 0.0813 | 0.0809 | +0.37% | -0.49% | 0.1292 | 0.1268 | 0.1156 | -10.53% | 0.1331 | 49.8 KiB -> 49.8 KiB | 0/0ms -> 0/0ms |
| `tool22.query_inventory_tag_large` | 75 | 0.1108 | 0.1103 | 0.1130 | +1.99% | +2.45% | 0.1503 | 0.1529 | 0.1414 | -5.92% | 0.3148 | 94.6 KiB -> 94.6 KiB | 0/0ms -> 0/0ms |
| `tool22.query_recipe` | 75 | 0.0247 | 0.0241 | 0.0241 | -2.43% | 0.00% | 0.0312 | 0.0330 | 0.0319 | +2.24% | 0.0712 | 12.1 KiB -> 12.1 KiB | 0/0ms -> 0/0ms |
| `tool22.query_recipe_cached_hit` | 75 | 0.0039 | 0.0037 | 0.0037 | -5.13% | 0.00% | 0.0051 | 0.0050 | 0.0056 | +9.80% | 0.0201 | 1.3 KiB -> 1.3 KiB | 0/0ms -> 0/0ms |
| `tool22.query_item_uses` | 75 | 0.1791 | 0.1797 | 0.1810 | +1.06% | +0.72% | 0.2587 | 0.2616 | 0.2495 | -3.56% | 0.5086 | 138.4 KiB -> 138.2 KiB | 0/0ms -> 0/0ms |
| `tool22.query_observations` | 75 | 0.0867 | 0.0905 | 0.0869 | +0.23% | -3.98% | 0.1804 | 0.2220 | 0.1455 | -19.35% | 0.3707 | 45.9 KiB -> 45.9 KiB | 0/0ms -> 0/0ms |
| `tool22.find_cross_mod_links` | 75 | 0.8604 | 0.8536 | 0.8477 | -1.48% | -0.69% | 0.9349 | 0.9364 | 0.9635 | +3.06% | 1.0645 | 490.6 KiB -> 490.1 KiB | 0/0ms -> 0/0ms |

## 10. Regression Check (`> 10%` on P50 or P95 vs `main-50ca491`)

| Metric | Category | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---|---:|---:|---:|---:|---:|---:|
| `hook.playerContainerEvent_open` | `steady_hooks` | 0.0495 | 0.0507 | +2.42% (0.0012 ms) | 0.1032 | 0.1162 | +12.60% (0.013 ms) |
| `ev22.identify_held_mod` | `offthread_evidence` | 0.3787 | 0.3743 | -1.16% (-0.0044 ms) | 0.4887 | 0.5452 | +11.56% (0.0565 ms) |
| `ev22.item_count_concrete` | `offthread_evidence` | 0.2341 | 0.2455 | +4.87% (0.0114 ms) | 0.3651 | 0.4333 | +18.68% (0.0682 ms) |
| `ev22.material_shortfall` | `offthread_evidence` | 0.2242 | 0.2190 | -2.32% (-0.0052 ms) | 0.3327 | 0.3934 | +18.24% (0.0607 ms) |
| `ev22.recipe_diagnosis` | `offthread_evidence` | 0.1775 | 0.1746 | -1.63% (-0.0029 ms) | 0.2538 | 0.2896 | +14.11% (0.0358 ms) |
| `plan22.prepare_turn_passthrough` | `planning_measure_only` | 0.0359 | 0.0365 | +1.67% (0.0006 ms) | 0.0459 | 0.0511 | +11.33% (0.0052 ms) |

## 11. Diagnostic Notes (Target #1 Sign-Off & Regression Triage)

- **Step 2 Target #1 (`<= 50 ms` P95 single server-thread task on 22 mods) — PASS across all server-thread paths**:
  - **Cold boot / tick-spread capture** (`incrementalTickSpreadColdCapture`, 100% cold with all 5 caches cleared including `itemMetaCache`, `3×3 = 9` captures, `N = 209` slices): **P50 `5.598 ms` / P95 `12.221 ms` / Max `29.994 ms`**, `3.45 MiB/slice`, `0 GC / 0 ms`, `outputIdenticalToSyncCapture = true`, `provenanceIdenticalToFallback = true`.
  - **Warm same-`RecipeManager` repeat** (`N = 30`): **P50 `7.130 ms` (`-86.97%`) / P95 `8.071 ms` (`-87.31%`)**, transient alloc **`57.29 MiB -> 3.58 MiB` (`-93.75%`)**, `0 GC`.
  - **Real `/reload` (`N = 3` raw, `P95 = N/A`)**:
    - `datapackLoad` `ariaOwnCaptureServerThread`: **`[44.952, 43.224, 46.216]` ms** (median `44.952 ms`, max `46.216 ms`, all 3/3 `< 50 ms`; `4,632` immutable-pack cache hits); `tagsUpdatedEventServerBracket` fell from `[331.730, 335.930, 328.579]` ms (`50ca491`) to `[67.027, 61.330, 62.244]` ms (`-81.24%`), of which `[22.074, 18.106, 16.028]` ms is non-Aria listeners in the same `TagsUpdatedEvent` bracket.
    - `datapackRemoval` `ariaOwnCaptureServerThread`: **`[32.637, 36.152, 32.994]` ms** (median `32.994 ms`, max `36.152 ms`, all 3/3 `< 50 ms`; `4,633` immutable-pack cache hits); `tagsUpdatedEventServerBracket` fell from `[281.094, 296.387, 306.341]` ms to `[48.176, 55.274, 49.372]` ms (`-83.34%`).
- **Note on synchronous `serverThreadCaptureColdCacheCleared` (`P0a -> P0b`)**:
  - Still **`-62.92%` P50 (`220.157 -> 81.631 ms`)** and **`-55.90%` P95 (`236.367 -> 104.237 ms`)** vs `main-50ca491` with `0 GC` (vs `6/47 ms`). The `+9.1 ms` delta vs `P0a` (`72.506 -> 81.631 ms`) reflects recording consulted tags and populating `4,633` immutable-pack recipe cache entries plus `24` immutable-pack provenance entries on a forced 100%-cold synchronous capture (now cleared on every cold iteration in `clearRecipeCachesForColdMeasurement`), while production cold boot and `recaptureKnowledgeAsync` run tick-spread (`P95 = 12.221 ms`) and `/reload` benefits from the populated immutable-pack cache (`44.95 / 32.99 ms`).
- **Zero material regressions (`0` flags `> 0.1 ms`)**:
  - All 6 raw `> 10%` P95 flags are `< 0.07 ms` absolute (`0.0052` to `0.0682 ms`) on untouched paths with identical byte-for-byte allocations and flat/improved P50s.
  - `hook.serverTickEventPost_quietNon20th` remains `0 B` alloc (`0.0001 ms` P50 / `0.0002 ms` P95); `turnContext_moddedBlock` P95 is `0.9089 ms` (`-28.16%` vs `50ca491`); 22-mod GC-settled retained heap (`N = 9` raw) is unchanged (`3.240 -> 3.241 MiB`).

