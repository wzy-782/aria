# 01_p0a_single_pass_capture — 22-Mod GameTest Before vs. After Measurement

- **Baseline**: `main` `50ca491` (`reports/h-benchmark/raw/main-50ca491/gametest/`, PIDs `[1604479, 1611300, 1614955]`)
- **Candidate**: `a8563c12+P0a(working-tree)` (`3×` uncontended `runGameTestServer`, all `31/31` PASS, PIDs `[1797723, 1799148, 1800557]`)
- **JAR SHA-256**: `9fb3ee8b93b020e8312678bc459cdef4b0bc86a97948b22881ba443f2c2973a1` (`1448641` bytes)
- **Runtime**: `21.0.13.1+2-LTS`, `loadedFmlModCount=[22, 22, 22]`, `heapMaxMiB=4096.0`
- **100% Output Identity**: `PASS` (`30/30` checks exact match)
- **Regression Gate (`> 10%`)**: `13` raw flags / `5` material (`> 0.1 ms` delta) flags across `70` compared metrics

## 1. Server-Thread Capture & Index Build (Pooled N>=10)

| Metric | N (base/opt) | Base P50 (ms) | Opt P50 (ms) | P50 Delta | Base P95 (ms) | Opt P95 (ms) | P95 Delta | Opt Max (ms) | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `serverCapture.serverThreadCaptureColdCacheCleared` | 15/15 | 220.157 | 72.506 | -67.07% | 236.367 | 98.114 | -58.49% | 100.624 | 204.86 MiB -> 67.78 MiB | 6/47ms -> 2/47ms |
| `serverCapture.serverThreadCaptureWarmSameRecipeManager` | 30/30 | 54.705 | 24.931 | -54.43% | 63.616 | 26.286 | -58.68% | 26.647 | 57.29 MiB -> 25.41 MiB | 1/8ms -> 0/0ms |
| `serverCapture.indexBuildAsyncSubmitWarm` | 30/30 | 0.2998 | 0.3242 | +8.14% | 0.5146 | 0.4452 | -13.49% | 0.6573 | 640 B -> 640 B | 0/0ms -> 0/0ms |
| `serverCapture.indexBuildAsyncWallWarm` | 30/30 | 120.122 | 119.405 | -0.60% | 129.690 | 136.294 | +5.09% | 145.831 | N/A | 3/8ms -> 6/42ms |
| `serverCapture.indexBuildSyncWarm` | 30/30 | 122.308 | 119.872 | -1.99% | 134.961 | 132.085 | -2.13% | 140.851 | 100.93 MiB -> 100.93 MiB | 8/65ms -> 4/18ms |

## 2. Cold Capture Sub-Phase Decomposition (Pooled N=15)

| Metric | N (base/opt) | Base P50 (ms) | Opt P50 (ms) | P50 Delta | Base P95 (ms) | Opt P95 (ms) | P95 Delta | Opt Max (ms) | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `subphase.itemsAndTagsMs` | 15/15 | 20.111 | 3.0150 | -85.01% | 25.264 | 3.3701 | -86.66% | 3.4100 | N/A | N/A |
| `subphase.provenanceListOnlyMs` | 15/15 | 15.765 | 15.386 | -2.40% | 17.295 | 33.320 | +92.66% | 48.761 | N/A | N/A |
| `subphase.itemsTagsAndProvenanceMs` | 15/15 | 45.709 | 19.414 | -57.53% | 52.397 | 29.658 | -43.40% | 40.915 | N/A | N/A |
| `subphase.derivedProvenanceDeltaMs` | 15/15 | 25.913 | 16.137 | -37.73% | 32.136 | 26.733 | -16.81% | 38.081 | N/A | N/A |
| `subphase.derivedRecipeExtractionColdMissDeltaMs` | 15/15 | 164.328 | 43.522 | -73.52% | 174.630 | 49.531 | -71.64% | 51.966 | N/A | N/A |
| `subphase.derivedRecipeExtractionWarmHitDeltaMs` | 15/15 | 10.165 | 5.9870 | -41.10% | 21.489 | 9.6974 | -54.87% | 10.354 | N/A | N/A |
| `subphase.fullCaptureColdCacheMissMs` | 15/15 | 210.380 | 63.951 | -69.60% | 220.330 | 71.418 | -67.59% | 71.695 | N/A | N/A |
| `subphase.fullCaptureWarmCacheHitMs` | 15/15 | 55.877 | 25.872 | -53.70% | 68.102 | 28.883 | -57.59% | 30.083 | N/A | N/A |

## 3. Low-N Raw Metrics (N=3, P95 = N/A raw only)

| Metric | N | Base Raw (ms) | Opt Raw (ms) | Base Median | Opt Median | Median Delta |
|---|---:|---|---|---:|---:|---:|
| `serverCapture.coldFirstSamplePerRun_N3` | 3 | `[221.7636, 224.0197, 230.2267]` | `[100.6245, 77.1209, 80.7721]` | 224.020 | 80.772 | -63.94% |
| `j3.captureDurationMs_N3` | 3 | `[63.0, 65.0, 62.0]` | `[26.0, 30.0, 27.0]` | 63.000 | 27.000 | -57.14% |
| `j3.indexBuildDurationMs_N3` | 3 | `[103.0, 106.0, 104.0]` | `[100.0, 108.0, 105.0]` | 104.000 | 105.000 | +0.96% |
| `reload.datapackLoad.reloadResourcesTotalServerBlockMs_N3` | 3 | `[1645.0449, 1655.1783, 1545.8573]` | `[1376.1246, 1391.5786, 1365.0437]` | 1645.045 | 1376.125 | -16.35% |
| `reload.datapackLoad.tagsUpdatedEventServerBracketMs_N3` | 3 | `[331.7297, 335.93, 328.579]` | `[149.5626, 162.9359, 174.6172]` | 331.730 | 162.936 | -50.88% |
| `reload.datapackLoad.tagsHighestToAriaCaptureDispatchMs_N3` | 3 | `[330.468, 335.0787, 328.1592]` | `[148.4111, 161.8892, 173.6652]` | 330.468 | 161.889 | -51.01% |
| `reload.datapackLoad.datapackSyncEventServerBracketMs_N3` | 3 | `[5.8916, 5.7919, 4.8772]` | `[6.0325, 5.6876, 5.0442]` | 5.7919 | 5.6876 | -1.80% |
| `reload.datapackLoad.serviceReportedLastBuildDurationMs_N3` | 3 | `[116.0, 131.0, 125.0]` | `[123.0, 124.0, 118.0]` | 125.000 | 123.000 | -1.60% |
| `reload.datapackLoad.concurrentReaderAsyncRebuildWindowMs_N3` | 3 | `[143.8512, 151.5291, 147.7674]` | `[141.3725, 144.5604, 149.4412]` | 147.767 | 144.560 | -2.17% |
| `reload.datapackLoad.postReloadJoinWindowMs_N3` | 3 | `[127.8883, 135.6432, 125.494]` | `[124.3714, 126.938, 133.4017]` | 127.888 | 126.938 | -0.74% |
| `reload.datapackRemoval.reloadResourcesTotalServerBlockMs_N3` | 3 | `[1313.3063, 1370.1428, 1401.7164]` | `[1143.6206, 1306.213, 1245.833]` | 1370.143 | 1245.833 | -9.07% |
| `reload.datapackRemoval.tagsUpdatedEventServerBracketMs_N3` | 3 | `[281.0943, 296.387, 306.3408]` | `[112.5687, 132.6788, 123.7992]` | 296.387 | 123.799 | -58.23% |
| `reload.datapackRemoval.tagsHighestToAriaCaptureDispatchMs_N3` | 3 | `[280.771, 295.9946, 305.5348]` | `[112.251, 132.2641, 123.462]` | 295.995 | 123.462 | -58.29% |
| `reload.datapackRemoval.datapackSyncEventServerBracketMs_N3` | 3 | `[3.5918, 4.4758, 5.3072]` | `[3.5614, 4.0725, 3.3416]` | 4.4758 | 3.5614 | -20.43% |
| `reload.datapackRemoval.serviceReportedLastBuildDurationMs_N3` | 3 | `[118.0, 107.0, 108.0]` | `[118.0, 116.0, 111.0]` | 108.000 | 116.000 | +7.41% |
| `reload.datapackRemoval.concurrentReaderAsyncRebuildWindowMs_N3` | 3 | `[137.4218, 130.1934, 130.3766]` | `[136.3229, 145.7881, 133.7697]` | 130.377 | 136.323 | +4.56% |
| `reload.datapackRemoval.postReloadJoinWindowMs_N3` | 3 | `[131.6218, 123.3127, 121.9787]` | `[130.5288, 138.9931, 128.0639]` | 123.313 | 130.529 | +5.85% |

## 4. Real `/reload` Invariants & GC/Heap Delta (N=3 Raw)

- **datapackLoad**:
  - `recipeObjectIdentityChangedAcrossReload`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `reloadGcCountDelta`: base=`[11.0, 11.0, 10.0]`, opt=`[11.0, 11.0, 13.0]`; `reloadGcTimeMsDelta`: base=`[63.0, 65.0, 58.0]`, opt=`[66.0, 59.0, 79.0]`
  - `reloadHeapUsedDeltaMiB`: base=`[230.645, 532.006, -196.912]`, opt=`[403.872, 262.171, -130.937]`
  - `oldShieldReturnedAsVerifiedCurrentBeforeDispatch`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `firstFreshnessDuringRebuild` (opt): `['INCOMPLETE', 'INCOMPLETE', 'INCOMPLETE']` / `['index_rebuilding_pending_gen_3', 'index_rebuilding_pending_gen_3', 'index_rebuilding_pending_gen_3']`
- **datapackRemoval**:
  - `recipeObjectIdentityChangedAcrossReload`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `reloadGcCountDelta`: base=`[5.0, 5.0, 10.0]`, opt=`[4.0, 7.0, 4.0]`; `reloadGcTimeMsDelta`: base=`[38.0, 37.0, 62.0]`, opt=`[29.0, 47.0, 35.0]`
  - `reloadHeapUsedDeltaMiB`: base=`[-75.077, 19.388, -212.394]`, opt=`[305.581, -70.36, 179.222]`
  - `oldShieldReturnedAsVerifiedCurrentBeforeDispatch`: base=`[True, True, True]`, opt=`[True, True, True]`
  - `firstFreshnessDuringRebuild` (opt): `['INCOMPLETE', 'INCOMPLETE', 'INCOMPLETE']` / `['index_rebuilding_pending_gen_4', 'index_rebuilding_pending_gen_4', 'index_rebuilding_pending_gen_4']`

## 5. 22-Mod GC-Settled Retained Heap (N=9 Raw Trials, P95 = N/A)

- Baseline (`50ca491`): median `3.240 MiB`, per-run medians `[3.239, 3.241, 3.24]`, raw `[3.241, 3.239, 3.239, 3.251, 3.241, 3.241, 3.24, 3.24, 3.24]`
- Candidate (`a8563c12+P0a(working-tree)`): median `3.241 MiB`, per-run medians `[3.241, 3.241, 3.241]`, raw `[3.241, 3.218, 3.241, 3.241, 3.241, 3.243, 3.241, 3.241, 3.238]`

## 6. Per-Turn Capture (22-Mod)

| Metric | N (base/opt) | Base P50 (ms) | Opt P50 (ms) | P50 Delta | Base P95 (ms) | Opt P95 (ms) | P95 Delta | Opt Max (ms) | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `turnContext.turnContext_moddedBlock` | 90/90 | 0.5283 | 0.6004 | +13.65% | 1.2652 | 1.8314 | +44.75% | 4.3143 | 166.5 KiB -> 167.2 KiB | 0/0ms -> 0/0ms |
| `turnContext.turnContext_entity` | 90/90 | 0.3397 | 0.3656 | +7.62% | 0.5783 | 0.5834 | +0.88% | 0.6515 | 156.4 KiB -> 157.0 KiB | 0/0ms -> 0/0ms |
| `turnContext.turnContext_asyncBridgeRoundTrip` | 90/90 | 0.5777 | 0.5683 | -1.63% | 1.2824 | 1.4196 | +10.70% | 2.7254 | N/A | 0/0ms -> 0/0ms |

## 7. Steady Per-Tick & Event Hooks (22-Mod)

| Metric | N (base/opt) | Base P50 (ms) | Opt P50 (ms) | P50 Delta | Base P95 (ms) | Opt P95 (ms) | P95 Delta | Opt Max (ms) | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `hook.serverTickEventPost_quietNon20th` | 180/180 | 0.0002 | 0.0002 | 0.00% | 0.0006 | 0.0006 | 0.00% | 0.1701 | 0 B -> 0 B | 0/0ms -> 0/0ms |
| `hook.serverTickEventPost_20thTick` | 180/180 | 0.0004 | 0.0003 | -25.00% | 0.0013 | 0.0006 | -53.85% | 0.0139 | 56 B -> 56 B | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_tickQuietNon20th` | 180/180 | 0.0001 | 0.0001 | 0.00% | 0.0002 | 0.0003 | +50.00% | 0.0023 | 0 B -> 0 B | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_tick20thMovingBlocksAndChunks` | 180/180 | 0.0062 | 0.0063 | +1.61% | 0.0173 | 0.0177 | +2.31% | 0.0833 | 530 B -> 523 B | 0/0ms -> 0/0ms |
| `hook.blockEvent_breakEvent` | 180/180 | 0.0048 | 0.0034 | -29.17% | 0.0162 | 0.0146 | -9.88% | 0.4972 | 797 B -> 797 B | 0/0ms -> 0/0ms |
| `hook.itemEntityPickupEvent_post` | 180/180 | 0.0212 | 0.0196 | -7.55% | 0.0587 | 0.0402 | -31.52% | 0.3412 | 9.6 KiB -> 9.6 KiB | 0/0ms -> 0/0ms |
| `hook.playerContainerEvent_open` | 180/180 | 0.0495 | 0.0503 | +1.62% | 0.1032 | 0.1373 | +33.04% | 0.3891 | 22.1 KiB -> 22.1 KiB | 0/0ms -> 0/0ms |
| `hook.playerContainerEvent_close` | 180/180 | 0.0508 | 0.0517 | +1.77% | 0.1064 | 0.1140 | +7.14% | 0.1838 | 22.1 KiB -> 22.1 KiB | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_recordItemPickup` | 180/180 | 0.0099 | 0.0098 | -1.01% | 0.0276 | 0.0314 | +13.77% | 0.5361 | 6.0 KiB -> 6.0 KiB | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_recordEntityEncounter` | 180/180 | 0.0083 | 0.0081 | -2.41% | 0.0117 | 0.0123 | +5.13% | 0.0704 | 7.4 KiB -> 7.4 KiB | 0/0ms -> 0/0ms |
| `hook.explorationRecorder_recordTurnContextPerception` | 180/180 | 0.0204 | 0.0192 | -5.88% | 0.0624 | 0.0514 | -17.63% | 0.5374 | 11.2 KiB -> 11.2 KiB | 0/0ms -> 0/0ms |

## 8. Off-Thread Per-Question Evidence (22-Mod)

| Metric | N (base/opt) | Base P50 (ms) | Opt P50 (ms) | P50 Delta | Base P95 (ms) | Opt P95 (ms) | P95 Delta | Opt Max (ms) | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `ev22.identify_held_item` | 75/75 | 0.4083 | 0.3975 | -2.65% | 0.6000 | 0.5668 | -5.53% | 0.7374 | 66.4 KiB -> 66.4 KiB | 1/1ms -> 0/0ms |
| `ev22.identify_held_mod` | 75/75 | 0.3787 | 0.3808 | +0.55% | 0.4887 | 0.4992 | +2.15% | 0.6512 | 75.8 KiB -> 75.8 KiB | 0/0ms -> 0/0ms |
| `ev22.crafting_recipe` | 75/75 | 0.2921 | 0.2945 | +0.82% | 0.4148 | 0.4272 | +2.99% | 0.7136 | 58.5 KiB -> 58.5 KiB | 0/0ms -> 0/0ms |
| `ev22.crafting_recipe_modded` | 75/75 | 0.2382 | 0.2485 | +4.32% | 0.3568 | 0.3556 | -0.34% | 0.4398 | 59.4 KiB -> 59.4 KiB | 0/0ms -> 0/0ms |
| `ev22.item_uses` | 75/75 | 0.6565 | 0.6550 | -0.23% | 0.8933 | 1.0757 | +20.42% | 15.390 | 330.7 KiB -> 330.7 KiB | 0/0ms -> 1/14ms |
| `ev22.item_count_concrete` | 75/75 | 0.2341 | 0.2576 | +10.04% | 0.3651 | 0.4612 | +26.32% | 0.5958 | 120.9 KiB -> 120.4 KiB | 0/0ms -> 0/0ms |
| `ev22.item_count_tag_planks` | 75/75 | 0.1031 | 0.1075 | +4.27% | 0.1384 | 0.1782 | +28.76% | 0.1986 | 35.8 KiB -> 35.8 KiB | 0/0ms -> 0/0ms |
| `ev22.item_count_tag_large` | 75/75 | 0.1305 | 0.1340 | +2.68% | 0.1850 | 0.1811 | -2.11% | 0.2168 | 92.2 KiB -> 92.2 KiB | 0/0ms -> 0/0ms |
| `ev22.material_shortfall` | 75/75 | 0.2242 | 0.2212 | -1.34% | 0.3327 | 0.4491 | +34.99% | 0.6529 | 79.9 KiB -> 79.9 KiB | 0/0ms -> 0/0ms |
| `ev22.targeted_modded_block` | 75/75 | 1.2847 | 1.2960 | +0.88% | 1.3570 | 1.3845 | +2.03% | 1.8101 | 1006.7 KiB -> 1006.7 KiB | 0/0ms -> 1/1ms |
| `ev22.targeted_entity` | 75/75 | 0.2995 | 0.2970 | -0.83% | 0.3518 | 0.3538 | +0.57% | 0.5060 | 48.7 KiB -> 48.7 KiB | 0/0ms -> 0/0ms |
| `ev22.exploration` | 75/75 | 0.2323 | 0.2329 | +0.26% | 0.2677 | 0.2690 | +0.49% | 0.3036 | 66.4 KiB -> 66.4 KiB | 0/0ms -> 0/0ms |
| `ev22.chest_contents` | 75/75 | 0.0594 | 0.0604 | +1.68% | 0.0773 | 0.0765 | -1.03% | 0.0994 | 16.5 KiB -> 16.5 KiB | 0/0ms -> 0/0ms |
| `ev22.recipe_diagnosis` | 75/75 | 0.1775 | 0.1760 | -0.85% | 0.2538 | 0.3472 | +36.80% | 0.4769 | 68.2 KiB -> 68.2 KiB | 0/0ms -> 0/0ms |

## 9. Measure-Only Planning & 8 Local Tools (22-Mod)

| Metric | N (base/opt) | Base P50 (ms) | Opt P50 (ms) | P50 Delta | Base P95 (ms) | Opt P95 (ms) | P95 Delta | Opt Max (ms) | Alloc (base -> opt) | GC (base -> opt) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| `plan22.prepare_turn_passthrough` | 75/75 | 0.0359 | 0.0366 | +1.95% | 0.0459 | 0.0567 | +23.53% | 0.0668 | 5.6 KiB -> 5.6 KiB | 0/0ms -> 0/0ms |
| `plan22.prepare_turn_open_ended` | 75/75 | 3.4863 | 3.3568 | -3.71% | 4.3455 | 3.9430 | -9.26% | 4.1842 | 3.42 MiB -> 3.41 MiB | 1/9ms -> 0/0ms |
| `tool22.inspect_target` | 75/75 | 0.0439 | 0.0452 | +2.96% | 0.0689 | 0.0683 | -0.87% | 0.0874 | 14.2 KiB -> 14.2 KiB | 0/0ms -> 0/0ms |
| `tool22.inspect_held_item` | 75/75 | 0.0276 | 0.0282 | +2.17% | 0.0634 | 0.0600 | -5.36% | 0.1243 | 18.2 KiB -> 18.2 KiB | 0/0ms -> 0/0ms |
| `tool22.identify_mod` | 75/75 | 0.0467 | 0.0463 | -0.86% | 0.0690 | 0.0624 | -9.57% | 0.1506 | 12.1 KiB -> 12.1 KiB | 0/0ms -> 0/0ms |
| `tool22.query_inventory` | 75/75 | 0.0806 | 0.0813 | +0.87% | 0.1292 | 0.1268 | -1.86% | 0.1348 | 49.8 KiB -> 49.8 KiB | 0/0ms -> 0/0ms |
| `tool22.query_inventory_tag_large` | 75/75 | 0.1108 | 0.1103 | -0.45% | 0.1503 | 0.1529 | +1.73% | 0.3357 | 94.6 KiB -> 94.6 KiB | 0/0ms -> 0/0ms |
| `tool22.query_recipe` | 75/75 | 0.0247 | 0.0241 | -2.43% | 0.0312 | 0.0330 | +5.77% | 0.0461 | 12.1 KiB -> 12.1 KiB | 0/0ms -> 0/0ms |
| `tool22.query_recipe_cached_hit` | 75/75 | 0.0039 | 0.0037 | -5.13% | 0.0051 | 0.0050 | -1.96% | 0.0101 | 1.3 KiB -> 1.3 KiB | 0/0ms -> 0/0ms |
| `tool22.query_item_uses` | 75/75 | 0.1791 | 0.1797 | +0.34% | 0.2587 | 0.2616 | +1.12% | 0.2945 | 138.4 KiB -> 138.2 KiB | 0/0ms -> 0/0ms |
| `tool22.query_observations` | 75/75 | 0.0867 | 0.0905 | +4.38% | 0.1804 | 0.2220 | +23.06% | 0.4662 | 45.9 KiB -> 45.9 KiB | 0/0ms -> 0/0ms |
| `tool22.find_cross_mod_links` | 75/75 | 0.8604 | 0.8536 | -0.79% | 0.9349 | 0.9364 | +0.16% | 1.0294 | 490.6 KiB -> 490.1 KiB | 0/0ms -> 0/0ms |

## 10. Regression Check (`> 10%` on P50 or P95)

| Metric | Category | Base P50 | Opt P50 | P50 Delta | Base P95 | Opt P95 | P95 Delta |
|---|---|---:|---:|---:|---:|---:|---:|
| `subphase.provenanceListOnlyMs` | `subphase` | 15.765 | 15.386 | -2.40% (-0.379 ms) | 17.295 | 33.320 | +92.66% (16.0253 ms) |
| `turnContext.turnContext_moddedBlock` | `turn_context` | 0.5283 | 0.6004 | +13.65% (0.0721 ms) | 1.2652 | 1.8314 | +44.75% (0.5662 ms) |
| `turnContext.turnContext_asyncBridgeRoundTrip` | `turn_context` | 0.5777 | 0.5683 | -1.63% (-0.0094 ms) | 1.2824 | 1.4196 | +10.70% (0.1372 ms) |
| `hook.explorationRecorder_tickQuietNon20th` | `steady_hooks` | 0.0001 | 0.0001 | 0.00% (0.0 ms) | 0.0002 | 0.0003 | +50.00% (0.0001 ms) |
| `hook.playerContainerEvent_open` | `steady_hooks` | 0.0495 | 0.0503 | +1.62% (0.0008 ms) | 0.1032 | 0.1373 | +33.04% (0.0341 ms) |
| `hook.explorationRecorder_recordItemPickup` | `steady_hooks` | 0.0099 | 0.0098 | -1.01% (-0.0001 ms) | 0.0276 | 0.0314 | +13.77% (0.0038 ms) |
| `ev22.item_uses` | `offthread_evidence` | 0.6565 | 0.6550 | -0.23% (-0.0015 ms) | 0.8933 | 1.0757 | +20.42% (0.1824 ms) |
| `ev22.item_count_concrete` | `offthread_evidence` | 0.2341 | 0.2576 | +10.04% (0.0235 ms) | 0.3651 | 0.4612 | +26.32% (0.0961 ms) |
| `ev22.item_count_tag_planks` | `offthread_evidence` | 0.1031 | 0.1075 | +4.27% (0.0044 ms) | 0.1384 | 0.1782 | +28.76% (0.0398 ms) |
| `ev22.material_shortfall` | `offthread_evidence` | 0.2242 | 0.2212 | -1.34% (-0.003 ms) | 0.3327 | 0.4491 | +34.99% (0.1164 ms) |
| `ev22.recipe_diagnosis` | `offthread_evidence` | 0.1775 | 0.1760 | -0.85% (-0.0015 ms) | 0.2538 | 0.3472 | +36.80% (0.0934 ms) |
| `plan22.prepare_turn_passthrough` | `planning_measure_only` | 0.0359 | 0.0366 | +1.95% (0.0007 ms) | 0.0459 | 0.0567 | +23.53% (0.0108 ms) |
| `tool22.query_observations` | `planning_tools_measure_only` | 0.0867 | 0.0905 | +4.38% (0.0038 ms) | 0.1804 | 0.2220 | +23.06% (0.0416 ms) |

## 11. Diagnostic Notes (Regression Triage & P0b Design Inputs)

- **Zero real regressions in `P0a`-touched code**: All 13 raw `> 10%` flags occur exclusively on paths untouched by `P0a`:
  - `subphase.provenanceListOnlyMs` measures vanilla `ResourceManager.listResources("recipe", ...)` directly; P50 improved `-2.40%` (`15.765 -> 15.386 ms`), with a single `48.76 ms` GC spike on Run 1 sample 2 driving P95.
  - `turnContext.turnContext_moddedBlock` exhibits identical per-run bimodal JIT tiering as baseline (opt Run 2 P50 `0.3358 ms` / P95 `0.4609 ms` vs baseline Run 3 `0.3434 / 0.4574 ms`; baseline Run 1 `0.6526 / 1.7543 ms` vs opt Run 1 `0.7444 / 1.9049 ms`; `0` GC; `166.5 -> 167.2 KiB` alloc; absolute P95 `1.83 ms` remains `5.5×` below the `< 10 ms` target).
  - `ev22.item_uses`, `ev22.material_shortfall`, `ev22.recipe_diagnosis`, `ev22.item_count_tag_planks`, and `tool22.query_observations` show identical byte-for-byte allocations (`330.7 KiB`, `79.9 KiB`, `68.2 KiB`, `35.8 KiB`, `45.9 KiB`), flat or improved P50s, and sub-`0.2 ms` P95 jitter (all `<= 1.08 ms` vs `< 150 ms` target; `ev22.item_uses` had `1/14 ms` single-sample GC on Run 2).
- **Why `P0b` (tick-budgeted incremental capture) is required next**:
  - `P0a` cuts warm same-`RecipeManager` capture P95 from `63.616 ms` to **`26.286 ms`** (passing `<= 50 ms` P95) and cuts cold cache-cleared capture P50 from `220.157 ms` to **`72.506 ms`** (`-67.07%`) and transient allocation from `204.86 MiB` to **`67.78 MiB`** (`-66.91%`).
  - However, single-pass cold capture P95 is still **`98.114 ms`** (`71.418 ms` warm-JIT in subphase loop: `3.015 ms` items+tags + `16.137 ms` provenance delta + `43.522 ms` cold recipe extract P50), and early-JVM real `/reload` `TagsUpdatedEvent` bracket (`N=3` raw) is **`[149.563, 162.936, 174.617]` ms** (load) and **`[112.569, 132.679, 123.799]` ms** (removal) — because `hbench_main_4_reload` executes early in the JVM lifecycle before C2 warmup and still executes full cold extraction synchronously inside `TagsUpdatedEvent`.
  - **Registries identity note**: `HBenchmarkMainPerfGameTests` records `recipeObjectIdentityChangedAcrossReload = true` (`6/6`) and does not emit a `registriesIdentityChangedAcrossReload` boolean; in MC 1.21.1 `MinecraftServer.registryAccess()` remains the same object across `reloadResources(...)` while `ReloadableServerResources` replaces `RecipeManager`, every `Recipe<?>` instance, and `ResourceManager`.

