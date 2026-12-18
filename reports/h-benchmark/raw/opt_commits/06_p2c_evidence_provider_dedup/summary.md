# 06_p2c_evidence_provider_dedup — 22-Mod GameTest Before vs. After Measurement

- **Baseline**: `main` `50ca491` (`reports/h-benchmark/raw/main-50ca491/gametest/`, PIDs `[1604479, 1611300, 1614955]`)
- **Previous Step**: `P1` (PIDs `[1987572, 1988956, 1991778]`)
- **Candidate**: `86eaee7+P2c(working-tree)` (`3×` uncontended `runGameTestServer`, all `31/31` PASS, PIDs `[2022125, 2023708, 2025201]`)
- **JAR SHA-256**: `becbf52238280713954f1a8b3c5d52ffb7c284a1ec8b38e6aef83dfd3a6237f1` (`1551979` bytes)
- **Runtime**: `21.0.13.1+2-LTS`, `loadedFmlModCount=[22, 22, 22]`, `heapMaxMiB=4096.0`
- **100% Output Identity**: `PASS` (`37/37` checks exact match)
- **Regression Gate (`> 10%` vs `main-50ca491`)**: `12` raw flags / `2` material (`> 0.1 ms` delta) flags across `70` compared metrics

## 0. Incremental Tick-Spread Cold Capture (100% Cold — All 5 Caches Cleared)

- **Pooled Slices across `3×3 = 9` full cold captures (`budget = 12 ms`, `maxWorkUnits = 500`)**:
  - `N = 220` slices (`per_run_n = [76, 72, 72]`, slice counts per capture = `[32, 22, 22, 30, 21, 21, 30, 21, 21]`)
  - **P50 = `7.0273 ms`**, **P95 = `13.299 ms`**, **Max = `33.432 ms`**, Min = `0.0673 ms`, Mean = `7.7583 ms`
  - Per-run P50 = `[7.0519, 7.0774, 6.5004]`, Per-run P95 = `[13.3065, 12.8654, 12.8952]`, Per-run Max = `[32.4306, 25.3233, 33.4317]`
  - Mean transient alloc/slice = `3.30 MiB`, Max alloc/slice = `14.44 MiB`, GC = `0 / 0 ms`
  - `outputIdenticalToSyncCapture = True`, `provenanceIdenticalToFallback = True`, `allCachesCleared = True`

| Phase | Per-Run Max (ms) | Overall Max (ms) |
|---|---|---:|
| `INIT_AND_ITEMS` | `[12.0415, 12.0324, 12.0401]` | 12.041 |
| `TAGS_SWEEP` | `[9.9017, 10.2589, 9.8682]` | 10.259 |
| `PROVENANCE` | `[32.4306, 25.3233, 33.4317]` | 33.432 |
| `RECIPES_INIT` | `[5.6257, 7.4548, 9.2093]` | 9.2093 |
| `RECIPES_BATCH` | `[12.383, 12.5152, 12.2974]` | 12.515 |
| `FINALIZE` | `[5.5421, 5.8265, 5.9191]` | 5.9191 |

## 1. Server-Thread Capture & Index Build (Pooled N>=10)

| Metric | N | Base P50 | P1 P50 | Opt P50 | vs Base | vs P1 | Base P95 | P1 P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `serverCapture.serverThreadCaptureColdCacheCleared` | 15 | 220.157 | 85.829 | 82.883 | -62.35% | -3.43% | 236.367 | 109.888 | 106.208 | -55.07% | 106.813 | 204.86 MiB -> 67.99 MiB | 6/47ms -> 0/0ms |
| `serverCapture.serverThreadCaptureWarmSameRecipeManager` | 30 | 54.705 | 7.0860 | 7.2556 | -86.74% | +2.39% | 63.616 | 7.6267 | 7.9331 | -87.53% | 8.2026 | 57.29 MiB -> 3.58 MiB | 1/8ms -> 0/0ms |
| `serverCapture.indexBuildAsyncSubmitWarm` | 30 | 0.2998 | 0.1661 | 0.1705 | -43.13% | +2.65% | 0.5146 | 0.2339 | 0.2430 | -52.78% | 0.2507 | 640 B -> 640 B | 0/0ms -> 0/0ms |
| `serverCapture.indexBuildAsyncWallWarm` | 30 | 120.122 | 14.755 | 15.045 | -87.48% | +1.96% | 129.690 | 18.441 | 25.322 | -80.47% | 35.650 | N/A | 3/8ms -> 1/10ms |
| `serverCapture.indexBuildSyncWarm` | 30 | 122.308 | 13.854 | 13.569 | -88.91% | -2.06% | 134.961 | 16.464 | 19.797 | -85.33% | 24.746 | 100.93 MiB -> 9.67 MiB | 8/65ms -> 0/0ms |

## 2. Cold Capture Sub-Phase Decomposition (Pooled N=15)

| Metric | N | Base P50 | P1 P50 | Opt P50 | vs Base | vs P1 | Base P95 | P1 P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `subphase.itemsAndTagsMs` | 15 | 20.111 | 2.8680 | 2.6400 | -86.87% | -7.95% | 25.264 | 3.9312 | 2.8095 | -88.88% | 2.9250 | N/A | N/A |
| `subphase.provenanceListOnlyMs` | 15 | 15.765 | 16.039 | 15.492 | -1.73% | -3.41% | 17.295 | 21.232 | 20.163 | +16.58% | 27.846 | N/A | N/A |
| `subphase.itemsTagsAndProvenanceMs` | 15 | 45.709 | 4.0410 | 3.8090 | -91.67% | -5.74% | 52.397 | 7.2774 | 4.1125 | -92.15% | 4.1580 | N/A | N/A |
| `subphase.derivedProvenanceDeltaMs` | 15 | 25.913 | 1.1540 | 1.1500 | -95.56% | -0.35% | 32.136 | 3.7593 | 1.4157 | -95.59% | 1.4220 | N/A | N/A |
| `subphase.derivedRecipeExtractionColdMissDeltaMs` | 15 | 164.328 | 61.250 | 60.082 | -63.44% | -1.91% | 174.630 | 72.179 | 66.135 | -62.13% | 72.560 | N/A | N/A |
| `subphase.derivedRecipeExtractionWarmHitDeltaMs` | 15 | 10.165 | 5.3000 | 4.9880 | -50.93% | -5.89% | 21.489 | 6.5771 | 5.9740 | -72.20% | 6.3870 | N/A | N/A |
| `subphase.fullCaptureColdCacheMissMs` | 15 | 210.380 | 65.518 | 63.658 | -69.74% | -2.84% | 220.330 | 76.240 | 70.176 | -68.15% | 76.328 | N/A | N/A |
| `subphase.fullCaptureWarmCacheHitMs` | 15 | 55.877 | 9.3530 | 8.8240 | -84.21% | -5.66% | 68.102 | 11.309 | 9.8018 | -85.61% | 10.156 | N/A | N/A |

## 3. Low-N Raw Metrics (N=3, P95 = N/A raw only)

| Metric | N | Base Raw (ms) | P1 Raw (ms) | Opt Raw (ms) | Base Med | P1 Med | Opt Med | vs Base |
|---|---:|---|---|---|---:|---:|---:|---:|
| `serverCapture.coldFirstSamplePerRun_N3` | 3 | `[221.7636, 224.0197, 230.2267]` | `[107.5882, 107.7317, 114.9196]` | `[105.9483, 103.7862, 106.8131]` | 224.020 | 107.732 | 105.948 | -52.71% |
| `j3.captureDurationMs_N3` | 3 | `[63.0, 65.0, 62.0]` | `[17.0, 14.0, 16.0]` | `[16.0, 16.0, 16.0]` | 63.000 | 16.000 | 16.000 | -74.60% |
| `j3.indexBuildDurationMs_N3` | 3 | `[103.0, 106.0, 104.0]` | `[17.0, 13.0, 17.0]` | `[16.0, 16.0, 16.0]` | 104.000 | 17.000 | 16.000 | -84.62% |
| `reload.datapackLoad.reloadResourcesTotalServerBlockMs_N3` | 3 | `[1645.0449, 1655.1783, 1545.8573]` | `[1412.8193, 1334.971, 1354.2048]` | `[1339.915, 1287.7631, 1252.7199]` | 1645.045 | 1354.205 | 1287.763 | -21.72% |
| `reload.datapackLoad.tagsUpdatedEventServerBracketMs_N3` | 3 | `[331.7297, 335.93, 328.579]` | `[64.6596, 58.6984, 59.2656]` | `[57.1133, 58.3718, 58.2021]` | 331.730 | 59.266 | 58.202 | -82.45% |
| `reload.datapackLoad.tagsHighestToAriaCaptureDispatchMs_N3` | 3 | `[330.468, 335.0787, 328.1592]` | `[64.2026, 58.2807, 58.7144]` | `[56.6415, 57.9786, 57.4587]` | 330.468 | 58.714 | 57.459 | -82.61% |
| `reload.datapackLoad.datapackSyncEventServerBracketMs_N3` | 3 | `[5.8916, 5.7919, 4.8772]` | `[6.8265, 5.886, 6.1015]` | `[8.3082, 4.9699, 8.1584]` | 5.7919 | 6.1015 | 8.1584 | +40.86% |
| `reload.datapackLoad.serviceReportedLastBuildDurationMs_N3` | 3 | `[116.0, 131.0, 125.0]` | `[24.0, 19.0, 24.0]` | `[24.0, 19.0, 20.0]` | 125.000 | 24.000 | 20.000 | -84.00% |
| `reload.datapackLoad.concurrentReaderAsyncRebuildWindowMs_N3` | 3 | `[143.8512, 151.5291, 147.7674]` | `[29.9582, 23.9215, 28.9917]` | `[28.1894, 23.6371, 24.2564]` | 147.767 | 28.992 | 24.256 | -83.58% |
| `reload.datapackLoad.postReloadJoinWindowMs_N3` | 3 | `[127.8883, 135.6432, 125.494]` | `[13.4702, 8.9378, 13.2509]` | `[10.2425, 9.4356, 6.4633]` | 127.888 | 13.251 | 9.4356 | -92.62% |
| `reload.datapackRemoval.reloadResourcesTotalServerBlockMs_N3` | 3 | `[1313.3063, 1370.1428, 1401.7164]` | `[1173.9382, 1198.3186, 1143.8096]` | `[1126.755, 1109.8746, 1236.8401]` | 1370.143 | 1173.938 | 1126.755 | -17.76% |
| `reload.datapackRemoval.tagsUpdatedEventServerBracketMs_N3` | 3 | `[281.0943, 296.387, 306.3408]` | `[51.0251, 53.2883, 50.0129]` | `[50.7982, 50.0925, 53.7247]` | 296.387 | 51.025 | 50.798 | -82.86% |
| `reload.datapackRemoval.tagsHighestToAriaCaptureDispatchMs_N3` | 3 | `[280.771, 295.9946, 305.5348]` | `[50.7291, 52.5111, 49.7363]` | `[50.4815, 49.7734, 53.4295]` | 295.995 | 50.729 | 50.481 | -82.95% |
| `reload.datapackRemoval.datapackSyncEventServerBracketMs_N3` | 3 | `[3.5918, 4.4758, 5.3072]` | `[3.6555, 3.9491, 3.3576]` | `[4.6305, 3.5387, 3.771]` | 4.4758 | 3.6555 | 3.7710 | -15.75% |
| `reload.datapackRemoval.serviceReportedLastBuildDurationMs_N3` | 3 | `[118.0, 107.0, 108.0]` | `[20.0, 25.0, 18.0]` | `[16.0, 17.0, 19.0]` | 108.000 | 20.000 | 17.000 | -84.26% |
| `reload.datapackRemoval.concurrentReaderAsyncRebuildWindowMs_N3` | 3 | `[137.4218, 130.1934, 130.3766]` | `[24.8136, 30.7291, 22.1382]` | `[20.6328, 21.6041, 25.8043]` | 130.377 | 24.814 | 21.604 | -83.43% |
| `reload.datapackRemoval.postReloadJoinWindowMs_N3` | 3 | `[131.6218, 123.3127, 121.9787]` | `[18.8827, 23.9882, 16.6041]` | `[13.443, 15.7762, 19.8559]` | 123.313 | 18.883 | 15.776 | -87.21% |

## 4. Real `/reload` Aria Breakdown, Cache Work Stats & GC/Heap Delta (N=3 Raw)

- **datapackLoad**:
  - `ariaOwnCaptureServerThread` (N=3 raw, P95=N/A): **`[41.3056, 41.7044, 40.4164]` ms** (median **`41.306 ms`**, max `41.704 ms`)
  - Derived non-Aria listeners inside `tagsUpdatedEventServerBracket` (N=3 raw): `[15.8077, 16.6674, 17.7857]` ms (median `16.667 ms`)
  - `ariaReloadCaptureWorkStats` (3 runs): `[{'immutablePackCacheHits': 4632, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 24}, {'immutablePackCacheHits': 4632, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 24}, {'immutablePackCacheHits': 4632, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 24}]`
  - `recipeObjectIdentityChangedAcrossReload`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `reloadGcCountDelta`: base=`[11.0, 11.0, 10.0]`, opt=`[10.0, 9.0, 11.0]`; `reloadGcTimeMsDelta`: base=`[63.0, 65.0, 58.0]`, opt=`[63.0, 62.0, 66.0]`
  - `reloadHeapUsedDeltaMiB`: base=`[230.645, 532.006, -196.912]`, opt=`[570.271, 39.89, -19.991]`
  - `oldShieldReturnedAsVerifiedCurrentBeforeDispatch`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `firstFreshnessDuringRebuild` (opt): `['INCOMPLETE', 'INCOMPLETE', 'INCOMPLETE']` / `['index_rebuilding_pending_gen_3', 'index_rebuilding_pending_gen_3', 'index_rebuilding_pending_gen_3']`
- **datapackRemoval**:
  - `ariaOwnCaptureServerThread` (N=3 raw, P95=N/A): **`[34.1485, 34.2529, 38.2603]` ms** (median **`34.253 ms`**, max `38.260 ms`)
  - Derived non-Aria listeners inside `tagsUpdatedEventServerBracket` (N=3 raw): `[16.6497, 15.8396, 15.4644]` ms (median `15.840 ms`)
  - `ariaReloadCaptureWorkStats` (3 runs): `[{'immutablePackCacheHits': 4633, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 23}, {'immutablePackCacheHits': 4633, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 23}, {'immutablePackCacheHits': 4633, 'immutablePackCacheStores': 0, 'machineConfigProbeCalls': 2, 'tagAlternativeRegistryScans': 10, 'tagAlternativeCacheHits': 12, 'provenanceUniquePacksSanitized': 23}]`
  - `recipeObjectIdentityChangedAcrossReload`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `reloadGcCountDelta`: base=`[5.0, 5.0, 10.0]`, opt=`[5.0, 4.0, 7.0]`; `reloadGcTimeMsDelta`: base=`[38.0, 37.0, 62.0]`, opt=`[37.0, 33.0, 49.0]`
  - `reloadHeapUsedDeltaMiB`: base=`[-75.077, 19.388, -212.394]`, opt=`[-180.849, 253.253, -156.39]`
  - `oldShieldReturnedAsVerifiedCurrentBeforeDispatch`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `firstFreshnessDuringRebuild` (opt): `['INCOMPLETE', 'INCOMPLETE', 'INCOMPLETE']` / `['index_rebuilding_pending_gen_4', 'index_rebuilding_pending_gen_4', 'index_rebuilding_pending_gen_4']`

## 5. 22-Mod GC-Settled Retained Heap (N=9 Raw Trials, P95 = N/A)

- Baseline (`50ca491`): median `3.240 MiB`, per-run medians `[3.239, 3.241, 3.24]`, raw `[3.241, 3.239, 3.239, 3.251, 3.241, 3.241, 3.24, 3.24, 3.24]`
- Candidate (`86eaee7+P2c(working-tree)`): median `1.257 MiB`, per-run medians `[1.173, 1.257, 1.362]`, raw `[1.173, 1.166, 1.176, 1.254, 1.259, 1.257, 1.749, 1.362, 1.259]`

## 6. Per-Turn Capture (22-Mod)

| Metric | N | Base P50 | P1 P50 | Opt P50 | vs Base | vs P1 | Base P95 | P1 P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `turnContext.turnContext_moddedBlock` | 90 | 0.5283 | 0.5662 | 0.5539 | +4.85% | -2.17% | 1.2652 | 1.2153 | 1.0132 | -19.92% | 1.7543 | 166.5 KiB -> 166.8 KiB | 0/0ms -> 0/0ms |
| `turnContext.turnContext_entity` | 90 | 0.3397 | 0.3411 | 0.3373 | -0.71% | -1.11% | 0.5783 | 0.5937 | 0.6053 | +4.67% | 0.9643 | 156.4 KiB -> 156.6 KiB | 0/0ms -> 0/0ms |
| `turnContext.turnContext_asyncBridgeRoundTrip` | 90 | 0.5777 | 0.5668 | 0.5702 | -1.30% | +0.60% | 1.2824 | 1.2866 | 1.2630 | -1.51% | 1.7676 | N/A | 0/0ms -> 0/0ms |

## 7. Steady Per-Tick & Event Hooks (22-Mod)

| Metric | N | Base P50 | P1 P50 | Opt P50 | vs Base | vs P1 | Base P95 | P1 P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `hook.serverTickEventPost_quietNon20th` | 180 | 0.0002 | 0.0001 | 0.0001 | -50.00% | 0.00% | 0.0006 | 0.0003 | 0.0005 | -16.67% | 0.0107 | 0 B -> 0 B | 0/0ms -> 0/0ms |
| `hook.serverTickEventPost_20thTick` | 180 | 0.0004 | 0.0002 | 0.0001 | -75.00% | -50.00% | 0.0013 | 0.0005 | 0.0005 | -61.54% | 0.0888 | 56 B -> 56 B | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_tickQuietNon20th` | 180 | 0.0001 | 0.0001 | 0.0001 | 0.00% | 0.00% | 0.0002 | 0.0002 | 0.0001 | -50.00% | 0.0088 | 0 B -> 0 B | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_tick20thMovingBlocksAndChunks` | 180 | 0.0062 | 0.0064 | 0.0074 | +19.35% | +15.62% | 0.0173 | 0.0320 | 0.0193 | +11.56% | 0.0468 | 530 B -> 521 B | 0/0ms -> 0/0ms |
| `hook.blockEvent_breakEvent` | 180 | 0.0048 | 0.0049 | 0.0047 | -2.08% | -4.08% | 0.0162 | 0.0171 | 0.0269 | +66.05% | 0.2061 | 797 B -> 795 B | 0/0ms -> 0/0ms |
| `hook.itemEntityPickupEvent_post` | 180 | 0.0212 | 0.0171 | 0.0177 | -16.51% | +3.51% | 0.0587 | 0.0485 | 0.0466 | -20.61% | 0.2394 | 9.6 KiB -> 9.6 KiB | 0/0ms -> 0/0ms |
| `hook.playerContainerEvent_open` | 180 | 0.0495 | 0.0521 | 0.0561 | +13.33% | +7.68% | 0.1032 | 0.1245 | 0.1561 | +51.26% | 0.2579 | 22.1 KiB -> 21.7 KiB | 0/0ms -> 0/0ms |
| `hook.playerContainerEvent_close` | 180 | 0.0508 | 0.0509 | 0.0559 | +10.04% | +9.82% | 0.1064 | 0.1231 | 0.1182 | +11.09% | 0.2149 | 22.1 KiB -> 21.7 KiB | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_recordItemPickup` | 180 | 0.0099 | 0.0095 | 0.0090 | -9.09% | -5.26% | 0.0276 | 0.0344 | 0.0426 | +54.35% | 0.4038 | 6.0 KiB -> 6.0 KiB | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_recordEntityEncounter` | 180 | 0.0083 | 0.0076 | 0.0075 | -9.64% | -1.32% | 0.0117 | 0.0205 | 0.0211 | +80.34% | 0.0410 | 7.4 KiB -> 7.4 KiB | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_recordTurnContextPerception` | 180 | 0.0204 | 0.0187 | 0.0174 | -14.71% | -6.95% | 0.0624 | 0.0462 | 0.0474 | -24.04% | 0.4112 | 11.2 KiB -> 11.2 KiB | 0/0ms -> 0/0ms |

## 8. Off-Thread Per-Question Evidence (22-Mod)

| Metric | N | Base P50 | P1 P50 | Opt P50 | vs Base | vs P1 | Base P95 | P1 P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `ev22.identify_held_item` | 75 | 0.4083 | 0.4269 | 0.4098 | +0.37% | -4.01% | 0.6000 | 0.5762 | 0.5367 | -10.55% | 0.5905 | 66.4 KiB -> 53.3 KiB | 1/1ms -> 0/0ms |
| `ev22.identify_held_mod` | 75 | 0.3787 | 0.3922 | 0.3902 | +3.04% | -0.51% | 0.4887 | 0.5623 | 0.5332 | +9.11% | 0.5830 | 75.8 KiB -> 62.6 KiB | 0/0ms -> 0/0ms |
| `ev22.crafting_recipe` | 75 | 0.2921 | 0.2940 | 0.2877 | -1.51% | -2.14% | 0.4148 | 0.3974 | 0.3537 | -14.73% | 0.3967 | 58.5 KiB -> 41.6 KiB | 0/0ms -> 0/0ms |
| `ev22.crafting_recipe_modded` | 75 | 0.2382 | 0.2446 | 0.2526 | +6.05% | +3.27% | 0.3568 | 0.4013 | 0.3688 | +3.36% | 1.2702 | 59.4 KiB -> 41.8 KiB | 0/0ms -> 0/0ms |
| `ev22.item_uses` | 75 | 0.6565 | 0.3913 | 0.3837 | -41.55% | -1.94% | 0.8933 | 0.5659 | 0.5869 | -34.30% | 1.1355 | 330.7 KiB -> 79.9 KiB | 0/0ms -> 0/0ms |
| `ev22.item_count_concrete` | 75 | 0.2341 | 0.1616 | 0.1682 | -28.15% | +4.08% | 0.3651 | 0.3635 | 0.4182 | +14.54% | 0.9948 | 120.9 KiB -> 31.6 KiB | 0/0ms -> 0/0ms |
| `ev22.item_count_tag_planks` | 75 | 0.1031 | 0.1055 | 0.0973 | -5.63% | -7.77% | 0.1384 | 0.1640 | 0.2126 | +53.61% | 0.3640 | 35.8 KiB -> 24.2 KiB | 0/0ms -> 0/0ms |
| `ev22.item_count_tag_large` | 75 | 0.1305 | 0.1320 | 0.0607 | -53.49% | -54.02% | 0.1850 | 0.1808 | 0.1305 | -29.46% | 0.3764 | 92.2 KiB -> 14.4 KiB | 0/0ms -> 0/0ms |
| `ev22.material_shortfall` | 75 | 0.2242 | 0.2258 | 0.1934 | -13.74% | -14.35% | 0.3327 | 0.3762 | 0.3380 | +1.59% | 0.8533 | 79.9 KiB -> 44.4 KiB | 0/0ms -> 0/0ms |
| `ev22.targeted_modded_block` | 75 | 1.2847 | 0.6863 | 0.6868 | -46.54% | +0.07% | 1.3570 | 0.8006 | 0.7793 | -42.57% | 0.8811 | 1006.7 KiB -> 157.7 KiB | 0/0ms -> 0/0ms |
| `ev22.targeted_entity` | 75 | 0.2995 | 0.3164 | 0.3115 | +4.01% | -1.55% | 0.3518 | 0.3689 | 0.3801 | +8.04% | 0.4290 | 48.7 KiB -> 53.8 KiB | 0/0ms -> 0/0ms |
| `ev22.exploration` | 75 | 0.2323 | 0.2341 | 0.2263 | -2.58% | -3.33% | 0.2677 | 0.2991 | 0.3024 | +12.96% | 0.8246 | 66.4 KiB -> 54.0 KiB | 0/0ms -> 0/0ms |
| `ev22.chest_contents` | 75 | 0.0594 | 0.0586 | 0.0574 | -3.37% | -2.05% | 0.0773 | 0.0764 | 0.0641 | -17.08% | 0.0735 | 16.5 KiB -> 15.8 KiB | 0/0ms -> 0/0ms |
| `ev22.recipe_diagnosis` | 75 | 0.1775 | 0.1796 | 0.1291 | -27.27% | -28.12% | 0.2538 | 0.3006 | 0.1711 | -32.58% | 0.2489 | 68.2 KiB -> 36.8 KiB | 0/0ms -> 0/0ms |

## 9. Measure-Only Planning & 8 Local Tools (22-Mod)

| Metric | N | Base P50 | P1 P50 | Opt P50 | vs Base | vs P1 | Base P95 | P1 P95 | Opt P95 | vs Base P95 | Opt Max | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `plan22.prepare_turn_passthrough` | 75 | 0.0359 | 0.0368 | 0.0361 | +0.56% | -1.90% | 0.0459 | 0.0423 | 0.0444 | -3.27% | 0.0580 | 5.6 KiB -> 5.6 KiB | 0/0ms -> 0/0ms |
| `plan22.prepare_turn_open_ended` | 75 | 3.4863 | 2.3625 | 2.4116 | -30.83% | +2.08% | 4.3455 | 3.0388 | 3.0728 | -29.29% | 3.3303 | 3.42 MiB -> 2.43 MiB | 1/9ms -> 0/0ms |
| `tool22.inspect_target` | 75 | 0.0439 | 0.0442 | 0.0449 | +2.28% | +1.58% | 0.0689 | 0.0662 | 0.0668 | -3.05% | 0.0848 | 14.2 KiB -> 14.2 KiB | 0/0ms -> 0/0ms |
| `tool22.inspect_held_item` | 75 | 0.0276 | 0.0273 | 0.0273 | -1.09% | 0.00% | 0.0634 | 0.0580 | 0.0621 | -2.05% | 0.0828 | 18.2 KiB -> 16.5 KiB | 0/0ms -> 0/0ms |
| `tool22.identify_mod` | 75 | 0.0467 | 0.0458 | 0.0461 | -1.28% | +0.66% | 0.0690 | 0.0618 | 0.0634 | -8.12% | 0.0895 | 12.1 KiB -> 12.1 KiB | 0/0ms -> 0/0ms |
| `tool22.query_inventory` | 75 | 0.0806 | 0.0813 | 0.0693 | -14.02% | -14.76% | 0.1292 | 0.1280 | 0.1043 | -19.27% | 0.1193 | 49.8 KiB -> 39.3 KiB | 0/0ms -> 0/0ms |
| `tool22.query_inventory_tag_large` | 75 | 0.1108 | 0.1178 | 0.0586 | -47.11% | -50.25% | 0.1503 | 0.2462 | 0.0962 | -35.99% | 0.2410 | 94.6 KiB -> 26.7 KiB | 0/0ms -> 0/0ms |
| `tool22.query_recipe` | 75 | 0.0247 | 0.0231 | 0.0229 | -7.29% | -0.87% | 0.0312 | 0.0385 | 0.0328 | +5.13% | 0.0488 | 12.1 KiB -> 9.5 KiB | 0/0ms -> 0/0ms |
| `tool22.query_recipe_cached_hit` | 75 | 0.0039 | 0.0037 | 0.0036 | -7.69% | -2.70% | 0.0051 | 0.0053 | 0.0061 | +19.61% | 0.0213 | 1.3 KiB -> 1.3 KiB | 0/0ms -> 0/0ms |
| `tool22.query_item_uses` | 75 | 0.1791 | 0.0784 | 0.0771 | -56.95% | -1.66% | 0.2587 | 0.1112 | 0.1154 | -55.39% | 0.1959 | 138.4 KiB -> 52.3 KiB | 0/0ms -> 0/0ms |
| `tool22.query_observations` | 75 | 0.0867 | 0.0895 | 0.0880 | +1.50% | -1.68% | 0.1804 | 0.1443 | 0.1226 | -32.04% | 0.2346 | 45.9 KiB -> 45.9 KiB | 0/0ms -> 0/0ms |
| `tool22.find_cross_mod_links` | 75 | 0.8604 | 0.7308 | 0.7315 | -14.98% | +0.10% | 0.9349 | 0.8803 | 0.8226 | -12.01% | 0.8864 | 490.6 KiB -> 330.3 KiB | 0/0ms -> 0/0ms |

## 10. Regression Check (`> 10%` on P50 or P95 vs `main-50ca491`)

| Metric | Category | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---|---:|---:|---:|---:|---:|---:|
| `subphase.provenanceListOnlyMs` | `subphase` | 15.765 | 15.492 | -1.73% (-0.273 ms) | 17.295 | 20.163 | +16.58% (2.8677 ms) |
| `reload.datapackLoad.datapackSyncEventServerBracketMs_N3` | `reload_low_n` | 5.7919 | 8.1584 | +40.86% (2.3665 ms) | N/A (raw only) | N/A (raw only) | N/A (None ms) |
| `hook.explorationRecorder_tick20thMovingBlocksAndChunks` | `steady_hooks` | 0.0062 | 0.0074 | +19.35% (0.0012 ms) | 0.0173 | 0.0193 | +11.56% (0.002 ms) |
| `hook.blockEvent_breakEvent` | `steady_hooks` | 0.0048 | 0.0047 | -2.08% (-0.0001 ms) | 0.0162 | 0.0269 | +66.05% (0.0107 ms) |
| `hook.playerContainerEvent_open` | `steady_hooks` | 0.0495 | 0.0561 | +13.33% (0.0066 ms) | 0.1032 | 0.1561 | +51.26% (0.0529 ms) |
| `hook.playerContainerEvent_close` | `steady_hooks` | 0.0508 | 0.0559 | +10.04% (0.0051 ms) | 0.1064 | 0.1182 | +11.09% (0.0118 ms) |
| `hook.explorationRecorder_recordItemPickup` | `steady_hooks` | 0.0099 | 0.0090 | -9.09% (-0.0009 ms) | 0.0276 | 0.0426 | +54.35% (0.015 ms) |
| `hook.explorationRecorder_recordEntityEncounter` | `steady_hooks` | 0.0083 | 0.0075 | -9.64% (-0.0008 ms) | 0.0117 | 0.0211 | +80.34% (0.0094 ms) |
| `ev22.item_count_concrete` | `offthread_evidence` | 0.2341 | 0.1682 | -28.15% (-0.0659 ms) | 0.3651 | 0.4182 | +14.54% (0.0531 ms) |
| `ev22.item_count_tag_planks` | `offthread_evidence` | 0.1031 | 0.0973 | -5.63% (-0.0058 ms) | 0.1384 | 0.2126 | +53.61% (0.0742 ms) |
| `ev22.exploration` | `offthread_evidence` | 0.2323 | 0.2263 | -2.58% (-0.006 ms) | 0.2677 | 0.3024 | +12.96% (0.0347 ms) |
| `tool22.query_recipe_cached_hit` | `planning_tools_measure_only` | 0.0039 | 0.0036 | -7.69% (-0.0003 ms) | 0.0051 | 0.0061 | +19.61% (0.001 ms) |
