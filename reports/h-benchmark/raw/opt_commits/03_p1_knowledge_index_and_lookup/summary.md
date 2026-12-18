# 03_p1_knowledge_index_and_lookup — 22-Mod GameTest Before vs. After Measurement

- **Baseline**: `main` `50ca491` (`reports/h-benchmark/raw/main-50ca491/gametest/`, PIDs `[1604479, 1611300, 1614955]`)
- **Previous Step**: `P0b` (PIDs `[1956126, 1957606, 1959080]`)
- **Candidate**: `3d65b39+P1-final(working-tree)` (`3×` uncontended `runGameTestServer`, all `31/31` PASS, PIDs `[1987572, 1988956, 1991778]`)
- **JAR SHA-256**: `514f766b3df77b6421b71134bd9ab58bc9b3e312b398bd2c60bfc6094ce57d8a` (`1502559` bytes)
- **Runtime**: `21.0.13.1+2-LTS`, `loadedFmlModCount=[22, 22, 22]`, `heapMaxMiB=4096.0`
- **100% Output Identity**: `PASS` (`37/37` checks exact match)
- **Regression Gate (`> 10%` vs `main-50ca491`)**: `14` raw flags / `1` material (`> 0.1 ms` delta) flags across `70` compared metrics

## 0. Incremental Tick-Spread Cold Capture (100% Cold — All 5 Caches Cleared)

- **Pooled Slices across `3×3 = 9` full cold captures (`budget = 12 ms`, `maxWorkUnits = 500`)**:
  - `N = 216` slices (`per_run_n = [71, 73, 72]`, slice counts per capture = `[29, 21, 21, 31, 21, 21, 29, 22, 21]`)
  - **P50 = `6.4902 ms`**, **P95 = `15.161 ms`**, **Max = `34.947 ms`**, Min = `0.4650 ms`, Mean = `7.8081 ms`
  - Per-run P50 = `[6.6887, 6.6634, 6.2638]`, Per-run P95 = `[15.8803, 14.4223, 13.239]`, Per-run Max = `[34.9466, 34.4522, 33.1784]`
  - Mean transient alloc/slice = `3.34 MiB`, Max alloc/slice = `19.06 MiB`, GC = `0 / 0 ms`
  - `outputIdenticalToSyncCapture = True`, `provenanceIdenticalToFallback = True`, `allCachesCleared = True`

| Phase | Per-Run Max (ms) | Overall Max (ms) |
|---|---|---:|
| `INIT_AND_ITEMS` | `[12.0198, 12.0243, 12.0964]` | 12.096 |
| `TAGS_SWEEP` | `[9.4799, 10.3009, 9.2942]` | 10.301 |
| `PROVENANCE` | `[34.9466, 34.4522, 33.1784]` | 34.947 |
| `RECIPES_INIT` | `[7.582, 6.1261, 5.7136]` | 7.5820 |
| `RECIPES_BATCH` | `[12.351, 13.0045, 12.3757]` | 13.005 |
| `FINALIZE` | `[5.9256, 4.9369, 5.0332]` | 5.9256 |

## 1. Server-Thread Capture & Index Build (Pooled N>=10)

| Metric | N | Base P50 | P0b P50 | Opt P50 | vs Base | vs P0b | Base P95 | P0b P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `serverCapture.serverThreadCaptureColdCacheCleared` | 15 | 220.157 | 81.631 | 85.829 | -61.01% | +5.14% | 236.367 | 104.237 | 109.888 | -53.51% | 114.920 | 204.86 MiB -> 68.00 MiB | 6/47ms -> 0/0ms |
| `serverCapture.serverThreadCaptureWarmSameRecipeManager` | 30 | 54.705 | 7.1298 | 7.0860 | -87.05% | -0.61% | 63.616 | 8.0714 | 7.6267 | -88.01% | 8.9853 | 57.29 MiB -> 3.58 MiB | 1/8ms -> 0/0ms |
| `serverCapture.indexBuildAsyncSubmitWarm` | 30 | 0.2998 | 0.3183 | 0.1661 | -44.60% | -47.82% | 0.5146 | 0.4605 | 0.2339 | -54.55% | 0.2742 | 640 B -> 640 B | 0/0ms -> 0/0ms |
| `serverCapture.indexBuildAsyncWallWarm` | 30 | 120.122 | 121.248 | 14.755 | -87.72% | -87.83% | 129.690 | 128.863 | 18.441 | -85.78% | 18.790 | N/A | 3/8ms -> 0/0ms |
| `serverCapture.indexBuildSyncWarm` | 30 | 122.308 | 122.672 | 13.854 | -88.67% | -88.71% | 134.961 | 138.193 | 16.464 | -87.80% | 21.918 | 100.93 MiB -> 9.67 MiB | 8/65ms -> 0/0ms |

## 2. Cold Capture Sub-Phase Decomposition (Pooled N=15)

| Metric | N | Base P50 | P0b P50 | Opt P50 | vs Base | vs P0b | Base P95 | P0b P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `subphase.itemsAndTagsMs` | 15 | 20.111 | 2.7360 | 2.8680 | -85.74% | +4.82% | 25.264 | 3.9343 | 3.9312 | -84.44% | 3.9480 | N/A | N/A |
| `subphase.provenanceListOnlyMs` | 15 | 15.765 | 15.655 | 16.039 | +1.74% | +2.45% | 17.295 | 17.330 | 21.232 | +22.76% | 29.323 | N/A | N/A |
| `subphase.itemsTagsAndProvenanceMs` | 15 | 45.709 | 3.8660 | 4.0410 | -91.16% | +4.53% | 52.397 | 10.774 | 7.2774 | -86.11% | 9.9990 | N/A | N/A |
| `subphase.derivedProvenanceDeltaMs` | 15 | 25.913 | 1.0550 | 1.1540 | -95.55% | +9.38% | 32.136 | 7.8058 | 3.7593 | -88.30% | 7.2950 | N/A | N/A |
| `subphase.derivedRecipeExtractionColdMissDeltaMs` | 15 | 164.328 | 61.367 | 61.250 | -62.73% | -0.19% | 174.630 | 75.217 | 72.179 | -58.67% | 79.025 | N/A | N/A |
| `subphase.derivedRecipeExtractionWarmHitDeltaMs` | 15 | 10.165 | 5.6650 | 5.3000 | -47.86% | -6.44% | 21.489 | 7.5487 | 6.5771 | -69.39% | 6.6870 | N/A | N/A |
| `subphase.fullCaptureColdCacheMissMs` | 15 | 210.380 | 66.106 | 65.518 | -68.86% | -0.89% | 220.330 | 79.576 | 76.240 | -65.40% | 83.249 | N/A | N/A |
| `subphase.fullCaptureWarmCacheHitMs` | 15 | 55.877 | 9.4370 | 9.3530 | -83.26% | -0.89% | 68.102 | 11.987 | 11.309 | -83.39% | 11.622 | N/A | N/A |

## 3. Low-N Raw Metrics (N=3, P95 = N/A raw only)

| Metric | N | Base Raw (ms) | P0b Raw (ms) | Opt Raw (ms) | Base Med | P0b Med | Opt Med | vs Base |
|---|---:|---|---|---|---:|---:|---:|---:|
| `serverCapture.coldFirstSamplePerRun_N3` | 3 | `[221.7636, 224.0197, 230.2267]` | `[106.0916, 103.3157, 103.4429]` | `[107.5882, 107.7317, 114.9196]` | 224.020 | 103.443 | 107.732 | -51.91% |
| `j3.captureDurationMs_N3` | 3 | `[63.0, 65.0, 62.0]` | `[14.0, 13.0, 16.0]` | `[17.0, 14.0, 16.0]` | 63.000 | 14.000 | 16.000 | -74.60% |
| `j3.indexBuildDurationMs_N3` | 3 | `[103.0, 106.0, 104.0]` | `[101.0, 100.0, 106.0]` | `[17.0, 13.0, 17.0]` | 104.000 | 101.000 | 17.000 | -83.65% |
| `reload.datapackLoad.reloadResourcesTotalServerBlockMs_N3` | 3 | `[1645.0449, 1655.1783, 1545.8573]` | `[1326.4395, 1338.2572, 1390.2551]` | `[1412.8193, 1334.971, 1354.2048]` | 1645.045 | 1338.257 | 1354.205 | -17.68% |
| `reload.datapackLoad.tagsUpdatedEventServerBracketMs_N3` | 3 | `[331.7297, 335.93, 328.579]` | `[67.0266, 61.3299, 62.2437]` | `[64.6596, 58.6984, 59.2656]` | 331.730 | 62.244 | 59.266 | -82.13% |
| `reload.datapackLoad.tagsHighestToAriaCaptureDispatchMs_N3` | 3 | `[330.468, 335.0787, 328.1592]` | `[66.2212, 60.5408, 61.6253]` | `[64.2026, 58.2807, 58.7144]` | 330.468 | 61.625 | 58.714 | -82.23% |
| `reload.datapackLoad.datapackSyncEventServerBracketMs_N3` | 3 | `[5.8916, 5.7919, 4.8772]` | `[6.4768, 6.0848, 5.2503]` | `[6.8265, 5.886, 6.1015]` | 5.7919 | 6.0848 | 6.1015 | +5.35% |
| `reload.datapackLoad.serviceReportedLastBuildDurationMs_N3` | 3 | `[116.0, 131.0, 125.0]` | `[119.0, 128.0, 113.0]` | `[24.0, 19.0, 24.0]` | 125.000 | 119.000 | 24.000 | -80.80% |
| `reload.datapackLoad.concurrentReaderAsyncRebuildWindowMs_N3` | 3 | `[143.8512, 151.5291, 147.7674]` | `[145.256, 146.731, 139.7402]` | `[29.9582, 23.9215, 28.9917]` | 147.767 | 145.256 | 28.992 | -80.38% |
| `reload.datapackLoad.postReloadJoinWindowMs_N3` | 3 | `[127.8883, 135.6432, 125.494]` | `[127.5663, 130.5152, 125.134]` | `[13.4702, 8.9378, 13.2509]` | 127.888 | 127.566 | 13.251 | -89.64% |
| `reload.datapackRemoval.reloadResourcesTotalServerBlockMs_N3` | 3 | `[1313.3063, 1370.1428, 1401.7164]` | `[1091.715, 1257.0408, 1125.3088]` | `[1173.9382, 1198.3186, 1143.8096]` | 1370.143 | 1125.309 | 1173.938 | -14.32% |
| `reload.datapackRemoval.tagsUpdatedEventServerBracketMs_N3` | 3 | `[281.0943, 296.387, 306.3408]` | `[48.1759, 55.2739, 49.3719]` | `[51.0251, 53.2883, 50.0129]` | 296.387 | 49.372 | 51.025 | -82.78% |
| `reload.datapackRemoval.tagsHighestToAriaCaptureDispatchMs_N3` | 3 | `[280.771, 295.9946, 305.5348]` | `[47.8711, 54.9236, 49.0667]` | `[50.7291, 52.5111, 49.7363]` | 295.995 | 49.067 | 50.729 | -82.86% |
| `reload.datapackRemoval.datapackSyncEventServerBracketMs_N3` | 3 | `[3.5918, 4.4758, 5.3072]` | `[3.517, 3.2891, 3.5802]` | `[3.6555, 3.9491, 3.3576]` | 4.4758 | 3.5170 | 3.6555 | -18.33% |
| `reload.datapackRemoval.serviceReportedLastBuildDurationMs_N3` | 3 | `[118.0, 107.0, 108.0]` | `[115.0, 102.0, 105.0]` | `[20.0, 25.0, 18.0]` | 108.000 | 105.000 | 20.000 | -81.48% |
| `reload.datapackRemoval.concurrentReaderAsyncRebuildWindowMs_N3` | 3 | `[137.4218, 130.1934, 130.3766]` | `[136.8751, 121.2291, 135.3384]` | `[24.8136, 30.7291, 22.1382]` | 130.377 | 135.338 | 24.814 | -80.97% |
| `reload.datapackRemoval.postReloadJoinWindowMs_N3` | 3 | `[131.6218, 123.3127, 121.9787]` | `[131.337, 115.6084, 129.6673]` | `[18.8827, 23.9882, 16.6041]` | 123.313 | 129.667 | 18.883 | -84.69% |

## 4. Real `/reload` Aria Breakdown, Cache Work Stats & GC/Heap Delta (N=3 Raw)

- **datapackLoad**:
  - `ariaOwnCaptureServerThread` (N=3 raw, P95=N/A): **`[48.3974, 41.781, 41.8426]` ms** (median **`41.843 ms`**, max `48.397 ms`)
  - Derived non-Aria listeners inside `tagsUpdatedEventServerBracket` (N=3 raw): `[16.2622, 16.9174, 17.423]` ms (median `16.917 ms`)
  - `ariaReloadCaptureWorkStats` (3 runs): `[{'immutablePackCacheHits': 4632, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 24}, {'immutablePackCacheHits': 4632, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 24}, {'immutablePackCacheHits': 4632, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 24}]`
  - `recipeObjectIdentityChangedAcrossReload`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `reloadGcCountDelta`: base=`[11.0, 11.0, 10.0]`, opt=`[9.0, 9.0, 10.0]`; `reloadGcTimeMsDelta`: base=`[63.0, 65.0, 58.0]`, opt=`[59.0, 52.0, 74.0]`
  - `reloadHeapUsedDeltaMiB`: base=`[230.645, 532.006, -196.912]`, opt=`[-100.023, 411.226, -99.157]`
  - `oldShieldReturnedAsVerifiedCurrentBeforeDispatch`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `firstFreshnessDuringRebuild` (opt): `['INCOMPLETE', 'INCOMPLETE', 'INCOMPLETE']` / `['index_rebuilding_pending_gen_3', 'index_rebuilding_pending_gen_3', 'index_rebuilding_pending_gen_3']`
- **datapackRemoval**:
  - `ariaOwnCaptureServerThread` (N=3 raw, P95=N/A): **`[33.7716, 36.0599, 33.3401]` ms** (median **`33.772 ms`**, max `36.060 ms`)
  - Derived non-Aria listeners inside `tagsUpdatedEventServerBracket` (N=3 raw): `[17.2535, 17.2284, 16.6728]` ms (median `17.228 ms`)
  - `ariaReloadCaptureWorkStats` (3 runs): `[{'immutablePackCacheHits': 4633, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 23}, {'immutablePackCacheHits': 4633, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 23}, {'immutablePackCacheHits': 4633, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 23}]`
  - `recipeObjectIdentityChangedAcrossReload`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `reloadGcCountDelta`: base=`[5.0, 5.0, 10.0]`, opt=`[4.0, 7.0, 4.0]`; `reloadGcTimeMsDelta`: base=`[38.0, 37.0, 62.0]`, opt=`[29.0, 42.0, 30.0]`
  - `reloadHeapUsedDeltaMiB`: base=`[-75.077, 19.388, -212.394]`, opt=`[450.855, 332.279, 320.537]`
  - `oldShieldReturnedAsVerifiedCurrentBeforeDispatch`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `firstFreshnessDuringRebuild` (opt): `['INCOMPLETE', 'INCOMPLETE', 'INCOMPLETE']` / `['index_rebuilding_pending_gen_4', 'index_rebuilding_pending_gen_4', 'index_rebuilding_pending_gen_4']`

## 5. 22-Mod GC-Settled Retained Heap (N=9 Raw Trials, P95 = N/A)

- Baseline (`50ca491`): median `3.240 MiB`, per-run medians `[3.239, 3.241, 3.24]`, raw `[3.241, 3.239, 3.239, 3.251, 3.241, 3.241, 3.24, 3.24, 3.24]`
- Candidate (`3d65b39+P1-final(working-tree)`): median `1.257 MiB`, per-run medians `[1.259, 1.257, 1.257]`, raw `[1.254, 1.259, 1.259, 1.259, 1.254, 1.257, 1.254, 1.259, 1.257]`

## 6. Per-Turn Capture (22-Mod)

| Metric | N | Base P50 | P0b P50 | Opt P50 | vs Base | vs P0b | Base P95 | P0b P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `turnContext.turnContext_moddedBlock` | 90 | 0.5283 | 0.5681 | 0.5662 | +7.17% | -0.33% | 1.2652 | 0.9089 | 1.2153 | -3.94% | 2.1284 | 166.5 KiB -> 166.8 KiB | 0/0ms -> 0/0ms |
| `turnContext.turnContext_entity` | 90 | 0.3397 | 0.3258 | 0.3411 | +0.41% | +4.70% | 0.5783 | 0.4916 | 0.5937 | +2.66% | 0.8498 | 156.4 KiB -> 156.6 KiB | 0/0ms -> 0/0ms |
| `turnContext.turnContext_asyncBridgeRoundTrip` | 90 | 0.5777 | 0.5349 | 0.5668 | -1.89% | +5.96% | 1.2824 | 1.1076 | 1.2866 | +0.33% | 1.7002 | N/A | 0/0ms -> 0/0ms |

## 7. Steady Per-Tick & Event Hooks (22-Mod)

| Metric | N | Base P50 | P0b P50 | Opt P50 | vs Base | vs P0b | Base P95 | P0b P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `hook.serverTickEventPost_quietNon20th` | 180 | 0.0002 | 0.0001 | 0.0001 | -50.00% | 0.00% | 0.0006 | 0.0002 | 0.0003 | -50.00% | 0.0217 | 0 B -> 0 B | 0/0ms -> 0/0ms |
| `hook.serverTickEventPost_20thTick` | 180 | 0.0004 | 0.0001 | 0.0002 | -50.00% | +100.00% | 0.0013 | 0.0003 | 0.0005 | -61.54% | 0.0148 | 56 B -> 56 B | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_tickQuietNon20th` | 180 | 0.0001 | 0.0001 | 0.0001 | 0.00% | 0.00% | 0.0002 | 0.0002 | 0.0002 | 0.00% | 0.0110 | 0 B -> 0 B | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_tick20thMovingBlocksAndChunks` | 180 | 0.0062 | 0.0063 | 0.0064 | +3.23% | +1.59% | 0.0173 | 0.0160 | 0.0320 | +84.97% | 0.3713 | 530 B -> 521 B | 0/0ms -> 0/0ms |
| `hook.blockEvent_breakEvent` | 180 | 0.0048 | 0.0033 | 0.0049 | +2.08% | +48.48% | 0.0162 | 0.0160 | 0.0171 | +5.56% | 0.0924 | 797 B -> 795 B | 0/0ms -> 0/0ms |
| `hook.itemEntityPickupEvent_post` | 180 | 0.0212 | 0.0188 | 0.0171 | -19.34% | -9.04% | 0.0587 | 0.0342 | 0.0485 | -17.38% | 0.3958 | 9.6 KiB -> 9.6 KiB | 0/0ms -> 0/0ms |
| `hook.playerContainerEvent_open` | 180 | 0.0495 | 0.0507 | 0.0521 | +5.25% | +2.76% | 0.1032 | 0.1162 | 0.1245 | +20.64% | 0.4281 | 22.1 KiB -> 22.1 KiB | 0/0ms -> 0/0ms |
| `hook.playerContainerEvent_close` | 180 | 0.0508 | 0.0515 | 0.0509 | +0.20% | -1.17% | 0.1064 | 0.1095 | 0.1231 | +15.70% | 0.3582 | 22.1 KiB -> 22.1 KiB | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_recordItemPickup` | 180 | 0.0099 | 0.0100 | 0.0095 | -4.04% | -5.00% | 0.0276 | 0.0274 | 0.0344 | +24.64% | 0.2982 | 6.0 KiB -> 6.0 KiB | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_recordEntityEncounter` | 180 | 0.0083 | 0.0079 | 0.0076 | -8.43% | -3.80% | 0.0117 | 0.0120 | 0.0205 | +75.21% | 0.0393 | 7.4 KiB -> 7.4 KiB | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_recordTurnContextPerception` | 180 | 0.0204 | 0.0194 | 0.0187 | -8.33% | -3.61% | 0.0624 | 0.0359 | 0.0462 | -25.96% | 0.2412 | 11.2 KiB -> 11.1 KiB | 0/0ms -> 0/0ms |

## 8. Off-Thread Per-Question Evidence (22-Mod)

| Metric | N | Base P50 | P0b P50 | Opt P50 | vs Base | vs P0b | Base P95 | P0b P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `ev22.identify_held_item` | 75 | 0.4083 | 0.4031 | 0.4269 | +4.56% | +5.90% | 0.6000 | 0.5454 | 0.5762 | -3.97% | 0.8367 | 66.4 KiB -> 55.8 KiB | 1/1ms -> 0/0ms |
| `ev22.identify_held_mod` | 75 | 0.3787 | 0.3743 | 0.3922 | +3.56% | +4.78% | 0.4887 | 0.5452 | 0.5623 | +15.06% | 0.5979 | 75.8 KiB -> 65.1 KiB | 0/0ms -> 0/0ms |
| `ev22.crafting_recipe` | 75 | 0.2921 | 0.2904 | 0.2940 | +0.65% | +1.24% | 0.4148 | 0.4191 | 0.3974 | -4.19% | 0.7308 | 58.5 KiB -> 54.1 KiB | 0/0ms -> 0/0ms |
| `ev22.crafting_recipe_modded` | 75 | 0.2382 | 0.2497 | 0.2446 | +2.69% | -2.04% | 0.3568 | 0.3587 | 0.4013 | +12.47% | 0.8691 | 59.4 KiB -> 53.3 KiB | 0/0ms -> 0/0ms |
| `ev22.item_uses` | 75 | 0.6565 | 0.6568 | 0.3913 | -40.40% | -40.42% | 0.8933 | 0.9357 | 0.5659 | -36.65% | 0.9349 | 330.7 KiB -> 83.0 KiB | 0/0ms -> 0/0ms |
| `ev22.item_count_concrete` | 75 | 0.2341 | 0.2455 | 0.1616 | -30.97% | -34.18% | 0.3651 | 0.4333 | 0.3635 | -0.44% | 0.4844 | 120.9 KiB -> 43.0 KiB | 0/0ms -> 0/0ms |
| `ev22.item_count_tag_planks` | 75 | 0.1031 | 0.1052 | 0.1055 | +2.33% | +0.29% | 0.1384 | 0.1460 | 0.1640 | +18.50% | 0.1931 | 35.8 KiB -> 35.8 KiB | 0/0ms -> 0/0ms |
| `ev22.item_count_tag_large` | 75 | 0.1305 | 0.1313 | 0.1320 | +1.15% | +0.53% | 0.1850 | 0.1813 | 0.1808 | -2.27% | 0.2177 | 92.2 KiB -> 92.2 KiB | 0/0ms -> 0/0ms |
| `ev22.material_shortfall` | 75 | 0.2242 | 0.2190 | 0.2258 | +0.71% | +3.11% | 0.3327 | 0.3934 | 0.3762 | +13.07% | 0.6659 | 79.9 KiB -> 75.8 KiB | 0/0ms -> 0/0ms |
| `ev22.targeted_modded_block` | 75 | 1.2847 | 1.2932 | 0.6863 | -46.58% | -46.93% | 1.3570 | 1.3497 | 0.8006 | -41.00% | 0.9074 | 1006.7 KiB -> 158.0 KiB | 0/0ms -> 0/0ms |
| `ev22.targeted_entity` | 75 | 0.2995 | 0.2993 | 0.3164 | +5.64% | +5.71% | 0.3518 | 0.3695 | 0.3689 | +4.86% | 0.4199 | 48.7 KiB -> 54.0 KiB | 0/0ms -> 0/0ms |
| `ev22.exploration` | 75 | 0.2323 | 0.2371 | 0.2341 | +0.77% | -1.27% | 0.2677 | 0.2793 | 0.2991 | +11.73% | 0.3573 | 66.4 KiB -> 56.9 KiB | 0/0ms -> 0/0ms |
| `ev22.chest_contents` | 75 | 0.0594 | 0.0588 | 0.0586 | -1.35% | -0.34% | 0.0773 | 0.0757 | 0.0764 | -1.16% | 0.0876 | 16.5 KiB -> 16.5 KiB | 0/0ms -> 0/0ms |
| `ev22.recipe_diagnosis` | 75 | 0.1775 | 0.1746 | 0.1796 | +1.18% | +2.86% | 0.2538 | 0.2896 | 0.3006 | +18.44% | 0.3792 | 68.2 KiB -> 68.2 KiB | 0/0ms -> 0/0ms |

## 9. Measure-Only Planning & 8 Local Tools (22-Mod)

| Metric | N | Base P50 | P0b P50 | Opt P50 | vs Base | vs P0b | Base P95 | P0b P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `plan22.prepare_turn_passthrough` | 75 | 0.0359 | 0.0365 | 0.0368 | +2.51% | +0.82% | 0.0459 | 0.0511 | 0.0423 | -7.84% | 0.0729 | 5.6 KiB -> 5.6 KiB | 0/0ms -> 0/0ms |
| `plan22.prepare_turn_open_ended` | 75 | 3.4863 | 3.4350 | 2.3625 | -32.23% | -31.22% | 4.3455 | 4.2792 | 3.0388 | -30.07% | 3.4299 | 3.42 MiB -> 2.43 MiB | 1/9ms -> 0/0ms |
| `tool22.inspect_target` | 75 | 0.0439 | 0.0450 | 0.0442 | +0.68% | -1.78% | 0.0689 | 0.0705 | 0.0662 | -3.92% | 0.0847 | 14.2 KiB -> 14.2 KiB | 0/0ms -> 0/0ms |
| `tool22.inspect_held_item` | 75 | 0.0276 | 0.0279 | 0.0273 | -1.09% | -2.15% | 0.0634 | 0.0581 | 0.0580 | -8.52% | 0.0759 | 18.2 KiB -> 16.5 KiB | 0/0ms -> 0/0ms |
| `tool22.identify_mod` | 75 | 0.0467 | 0.0454 | 0.0458 | -1.93% | +0.88% | 0.0690 | 0.0723 | 0.0618 | -10.43% | 0.1202 | 12.1 KiB -> 12.1 KiB | 0/0ms -> 0/0ms |
| `tool22.query_inventory` | 75 | 0.0806 | 0.0809 | 0.0813 | +0.87% | +0.49% | 0.1292 | 0.1156 | 0.1280 | -0.93% | 0.1481 | 49.8 KiB -> 49.8 KiB | 0/0ms -> 0/0ms |
| `tool22.query_inventory_tag_large` | 75 | 0.1108 | 0.1130 | 0.1178 | +6.32% | +4.25% | 0.1503 | 0.1414 | 0.2462 | +63.81% | 0.6097 | 94.6 KiB -> 94.6 KiB | 0/0ms -> 0/0ms |
| `tool22.query_recipe` | 75 | 0.0247 | 0.0241 | 0.0231 | -6.48% | -4.15% | 0.0312 | 0.0319 | 0.0385 | +23.40% | 0.0434 | 12.1 KiB -> 9.5 KiB | 0/0ms -> 0/0ms |
| `tool22.query_recipe_cached_hit` | 75 | 0.0039 | 0.0037 | 0.0037 | -5.13% | 0.00% | 0.0051 | 0.0056 | 0.0053 | +3.92% | 0.0087 | 1.3 KiB -> 1.3 KiB | 0/0ms -> 0/0ms |
| `tool22.query_item_uses` | 75 | 0.1791 | 0.1810 | 0.0784 | -56.23% | -56.69% | 0.2587 | 0.2495 | 0.1112 | -57.02% | 0.1495 | 138.4 KiB -> 52.3 KiB | 0/0ms -> 0/0ms |
| `tool22.query_observations` | 75 | 0.0867 | 0.0869 | 0.0895 | +3.23% | +2.99% | 0.1804 | 0.1455 | 0.1443 | -20.01% | 0.3702 | 45.9 KiB -> 45.9 KiB | 0/0ms -> 0/0ms |
| `tool22.find_cross_mod_links` | 75 | 0.8604 | 0.8477 | 0.7308 | -15.06% | -13.79% | 0.9349 | 0.9635 | 0.8803 | -5.84% | 15.439 | 490.6 KiB -> 330.3 KiB | 0/0ms -> 1/13ms |

## 10. Regression Check (`> 10%` on P50 or P95 vs `main-50ca491`)

| Metric | Category | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---|---:|---:|---:|---:|---:|---:|
| `subphase.provenanceListOnlyMs` | `subphase` | 15.765 | 16.039 | +1.74% (0.274 ms) | 17.295 | 21.232 | +22.76% (3.9366 ms) |
| `hook.explorationRecorder_tick20thMovingBlocksAndChunks` | `steady_hooks` | 0.0062 | 0.0064 | +3.23% (0.0002 ms) | 0.0173 | 0.0320 | +84.97% (0.0147 ms) |
| `hook.playerContainerEvent_open` | `steady_hooks` | 0.0495 | 0.0521 | +5.25% (0.0026 ms) | 0.1032 | 0.1245 | +20.64% (0.0213 ms) |
| `hook.playerContainerEvent_close` | `steady_hooks` | 0.0508 | 0.0509 | +0.20% (0.0001 ms) | 0.1064 | 0.1231 | +15.70% (0.0167 ms) |
| `hook.explorationRecorder_recordItemPickup` | `steady_hooks` | 0.0099 | 0.0095 | -4.04% (-0.0004 ms) | 0.0276 | 0.0344 | +24.64% (0.0068 ms) |
| `hook.explorationRecorder_recordEntityEncounter` | `steady_hooks` | 0.0083 | 0.0076 | -8.43% (-0.0007 ms) | 0.0117 | 0.0205 | +75.21% (0.0088 ms) |
| `ev22.identify_held_mod` | `offthread_evidence` | 0.3787 | 0.3922 | +3.56% (0.0135 ms) | 0.4887 | 0.5623 | +15.06% (0.0736 ms) |
| `ev22.crafting_recipe_modded` | `offthread_evidence` | 0.2382 | 0.2446 | +2.69% (0.0064 ms) | 0.3568 | 0.4013 | +12.47% (0.0445 ms) |
| `ev22.item_count_tag_planks` | `offthread_evidence` | 0.1031 | 0.1055 | +2.33% (0.0024 ms) | 0.1384 | 0.1640 | +18.50% (0.0256 ms) |
| `ev22.material_shortfall` | `offthread_evidence` | 0.2242 | 0.2258 | +0.71% (0.0016 ms) | 0.3327 | 0.3762 | +13.07% (0.0435 ms) |
| `ev22.exploration` | `offthread_evidence` | 0.2323 | 0.2341 | +0.77% (0.0018 ms) | 0.2677 | 0.2991 | +11.73% (0.0314 ms) |
| `ev22.recipe_diagnosis` | `offthread_evidence` | 0.1775 | 0.1796 | +1.18% (0.0021 ms) | 0.2538 | 0.3006 | +18.44% (0.0468 ms) |
| `tool22.query_inventory_tag_large` | `planning_tools_measure_only` | 0.1108 | 0.1178 | +6.32% (0.007 ms) | 0.1503 | 0.2462 | +63.81% (0.0959 ms) |
| `tool22.query_recipe` | `planning_tools_measure_only` | 0.0247 | 0.0231 | -6.48% (-0.0016 ms) | 0.0312 | 0.0385 | +23.40% (0.0073 ms) |

## 11. Diagnostic Notes

- **Step 4 patch resolved all `P1` regressions on 22-mod**:
  - `ev22.targeted_modded_block` flipped from `+10.86%` P50 / `+13.62%` P95 (`1.424 / 1.542 ms`, `1.01 MiB` alloc) to **`-46.58%` P50 / `-41.00%` P95 (`0.6863 / 0.8006 ms`, `158.0 KiB` alloc, `-84.3%` alloc, `0 GC`)**.
  - Zero material (`> 0.1 ms`) regressions on any Aria-owned 22-mod metric; the single `> 0.1 ms` flag across all 70 metrics is vanilla `subphase.provenanceListOnlyMs` (`ResourceManager.listResources` P50 `+1.74%`, P95 `17.30 -> 21.23 ms`).
- **Pre-existing unrelated GameTest flake disclosure**: Two intermediate GameTest attempts hit an unrelated pre-existing combat timing flake in `companion_g05` (`g05friendlyfireandownerpotionprotectionwithhostilecapandbypass`: expected `36.0F`, got `34.0`; logs preserved in profiler scratch logs `gametest_attempt0_g05_flake.log` and `gametest_run3_attempt0_g05_flake.log`), while all 5 `HBENCH_MAIN` tests passed on every attempt. Three consecutive clean `31/31` PASS runs are archived in `gametest/probe_run1..3.json`.

