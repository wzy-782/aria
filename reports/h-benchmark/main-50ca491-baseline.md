# Aria Team H Wave 2 — Current `main` Performance Baseline (`main-50ca491-baseline.md`)

- **权威基线提交（Pinned `origin/main` Commit）**：`50ca4915a064ae6b47c52970953cfa0ef8d6304c`（Minecraft `1.21.1` / NeoForge `21.1.268`，纯 Java 21，**未修改任何 `mod/src/main/**` 生产代码**）
- **基线产物校验**：`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`（`1,418,278` 字节，SHA-256 `fd81aced0d8d4707380c1ac6f0a093f47a059f846fc6a7b13dadef4b8d044aa9`）
- **基线功能复现前提**：未修改 `50ca491` 单元测试 `509 / 509` 通过（`53` 类，`0` 失败），原生 GameTest `26 / 26` 通过，叠加性能探针后 `31 / 31` 连续 `3/3` 次全通过。
- **合成输入与真实实机严格区分**：`reports/h-benchmark/datasets/` 下的 `pilot / small / medium / large` 是**固定种子的确定性合成性能夹具**（与 Wave 1 逐字节相同），用于压力测试 Aria 纯 Java 索引、标签解析、缺口计算、容器聚合、规划器与序列化路径，**绝不代表真实 Mod 兼容性或实机大型整合包帧率/TPS**；真实 Minecraft 运行时数据来自 22-Mod 无头 NeoForge `1.21.1` `GameTestServer`（3 次独立 JVM 运行）。
- **统计与零估算纪律**：所有数值均直接源自 [`reports/h-benchmark/raw/main-50ca491/`](raw/main-50ca491/INDEX.json) 归档原始样本，**零静态估算**；仅在 `N >= 10` 时按 `linear_r7` 报告 P50/P95；所有 `N < 10` 指标一律完整列出原始样本并标注 `P95 = N/A (raw only)`；严格区分**GC 稳定常驻堆（Retained Heap）**、**单次瞬态分配（Transient Allocation）**与**GC 停顿开销**。

---

## 1. 测试环境、JVM 参数与原始证据归档索引

| 维度 | 纯 Java 合成压力基准（`raw/main-50ca491/bench/`） | 22-Mod 真实 NeoForge GameTest（`raw/main-50ca491/gametest/`） |
|---|---|---|
| 操作系统 / 内核 | Linux `6.8.0-1015-gcp`（Ubuntu 22.04 KVM，`x86_64`） | 同左 |
| CPU / 物理内存 | AMD EPYC 9B14（`180` 逻辑线程），`1,451,341.3 MiB` RAM | 同左 |
| JDK / 编译器 | Eclipse Adoptium OpenJDK `21.0.13.1+2-LTS` | 同左（Gradle `8.14.2`，`--no-daemon`，无并发争用） |
| JVM 启动参数 | 4 档严格固定：`-Xms512m -Xmx2g -XX:+UseG1GC` | `-Xmx4G`（G1GC，沿用基线 `mod/build.gradle`） |
| 运行类路径 / 模组 | 未修改 `50ca491` JAR + Gson `2.10.1` + SLF4J `2.0.13` | Minecraft `1.21.1` + NeoForge `21.1.268` + `22` 真实 Mod（`2,749` 物品 / `708` 捕获标签 / `4,947` 配方：`2,867 S / 1,946 P / 134 U`） |
| 计时边界 | 单调时钟 `System.nanoTime()`；夹具解压/解析/对象构造、GC 读数与正确性断言全部位于 `[t0, t1]` 之外 | `System.nanoTime()` + `ThreadMXBean.getCurrentThreadAllocatedBytes()`；正确性断言位于计时外 |
| 进程隔离与样本策略 | 每档 `5` 个独立 OS JVM 冷启（`warmup=0, N=5`，`20/20` 唯一 PID，`p95=null`）+ `1` 个独立预热 JVM（`N=10..100`） | `3` 个独立 OS JVM（PID `[1604479, 1611300, 1614955]`）；跨次低样本指标（`N=3/9`）仅报原值，每运行内重复采样跨 3 次合并（`N=15/30/75/90/180`）同时报告单次与合并 P50/P95 |
| 原始归档清单 | [`reports/h-benchmark/raw/main-50ca491/INDEX.json`](raw/main-50ca491/INDEX.json)（`46` 文件，`10,040,241` 字节，全量 SHA-256 校验） | 同左（含 `probe_run{1,2,3}.json` 与 `j3_gametest_metrics_run{1,2,3}.json`） |

### 合成夹具规模与校验（`reports/h-benchmark/datasets/manifest.json`，与 Wave 1 逐字节一致）

| 档位 | 文件 | Seed | SHA-256（前 16 位） | 物品数 | 配方数（`S / P / U`） | 标签数 | 唯一容器（+重复观测） | 堆叠总数 | `tag_1000` / `tag_256` 配方数 |
|---|---|---:|---|---:|---|---:|---|---:|---|
| `pilot` | `pilot.json` | `202612160` | `1f6f67771d4107c8` | `1,600` | `1,500`（`1,105 / 283 / 112`） | `60` | `16 (+4 = 20)` | `350` | `5 / 10` |
| `small` | `small.json.gz` | `202612161` | `739894f6edcc1e9a` | `3,000` | `5,000`（`3,625 / 983 / 392`） | `720` | `32 (+8 = 40)` | `810` | `10 / 20` |
| `medium` | `medium.json.gz` | `202612162` | `09597817836e9465` | `12,000` | `25,000`（`18,053 / 4,963 / 1,984`） | `2,000` | `128 (+16 = 144)` | `3,402` | `40 / 80` |
| `large` | `large.json.gz` | `202612163` | `78410b6da7890825` | `30,000` | `60,000`（`43,309 / 11,923 / 4,768`） | `4,000` | `512 (+32 = 544)` | `14,252` | `100 / 200` |

---

## 2. (a) 服务端主线程实测（22-Mod 真实 NeoForge `1.21.1` GameTestServer）

3 次独立、无并发争用的 `runGameTestServer --no-daemon` 运行（PID `1604479`, `1611300`, `1614955`）全部 `31 / 31` 通过（单次总耗时 `40–41 s`）。

### 2.1 世界加载与 `/reload` 注册表/配方采集（`RuntimeRegistryAndRecipeCapture` & `GameEventCapture`）

| 测量项（均在 `Server thread` 同步执行） | 样本数 `N` | Min (ms) | P50 (ms) | P95 (ms) | Max (ms) | 瞬态线程分配 / GC | 关键机制与观察 |
|---|---:|---:|---:|---:|---:|---|---|
| **世界加载 / 缓存清空冷采集**（每次运行首样本） | `3` | `221.764` | `224.020` | **N/A (raw only, N=3)** | `230.227` | `204.86 MiB/次`（`N=15` 均值） | 原值：`[221.764, 224.020, 230.227]` ms（模拟世界启动 0% 缓存命中） |
| **冷采集（缓存清空，3 运行合并）** | `15` (`3×5`) | `207.651` | **`220.157`** | **`236.367`** | `239.791` | **`204.86 MiB/次`**；`6 GC / 47 ms` | 单次运行原值(N=5)：Run1 `[221.8, 239.8, 218.8, 209.1, 207.7]`；Run2 `[224.0, 234.9, 219.7, 220.2, 231.4]`；Run3 `[230.2, 219.9, 225.0, 210.1, 209.8]`；**达 50 ms tick 上限的 `4.7×`** |
| └─ 子阶段：物品 + 标签扫描 (`itemsAndTags`) | `15` | `18.749` | `20.111` | `25.264` | `33.693` | — | 遍历 `2,749` 物品、`708` 标签（`~9.6%`） |
| └─ 子阶段：配方包来源扫描 (`provenanceDelta`) | `15` | `11.684` | `25.913` | `32.136` | `40.798` | — | `listMatchingResourceStacks` `6,118` JSON（单列表 `15.765 ms` P50，来源分类增量 `25.913 ms`，`~12.3%`） |
| └─ 子阶段：冷配方提取 (`coldRecipeExtractDelta`) | `15` | `154.224` | **`164.328`** | **`174.630`** | `175.359` | — | **占冷采集总量 `78.1%`**（`4,947` 配方无缓存提取 + Codec JSON + 模组解释器 + 反射探测） |
| **真实 `/reload`（加载数据包覆盖 `shield`）`TagsUpdatedEvent` 括号** | `3` | `328.579` | `331.730` | **N/A (raw only, N=3)** | `335.930` | 总重载 `10–11 GC / 58–65 ms` | 原值：`[331.730, 335.930, 328.579]` ms（总 `reloadResources` `[1645.0, 1655.2, 1545.9]` ms）；**`recipeObjectIdentityChangedAcrossReload = true`（3/3）——100% 击穿 `RECIPE_RECORD_CACHE` 与 `MEMO_CACHE`！** `OnDatapackSyncEvent` 成功去重（`[5.89, 5.79, 4.88]` ms） |
| **真实 `/reload`（移除数据包回滚）`TagsUpdatedEvent` 括号** | `3` | `281.094` | `296.387` | **N/A (raw only, N=3)** | `306.341` | 总重载 `5–10 GC / 37–62 ms` | 原值：`[281.094, 296.387, 306.341]` ms（总 `reloadResources` `[1313.3, 1370.1, 1401.7]` ms）；同样 `100%` 缓存失效，`OnDatapackSyncEvent` 去重（`[3.59, 4.48, 5.31]` ms） |
| **同 `RecipeManager` 预热重复采集（缓存命中）** | `30` (`3×10`) | `52.386` | **`54.705`** | **`63.616`** | `66.539` | **`57.29 MiB/次`**；`1 GC / 8 ms` | 即使 `RECIPE_RECORD_CACHE` 100% 命中（配方提取增量仅 `10.165 ms` P50），物品+标签(`20.1 ms`)+来源扫描(`25.9 ms`)+查表合计仍达 **`63.6 ms` P95（仍超 `50 ms` 上限！）** |
| *参考：原有 `J3 runtimeAudit.captureDurationMs`* | `3` | `62.0` | `63.0` | **N/A (raw only, N=3)** | `65.0` | — | 原值：`[63, 65, 62]` ms（注：因在启动后复用同一 `RecipeManager` 命中缓存，**绝不可**代表世界加载或真实 `/reload` 耗时！） |

> **关键发现（缓存实证）**：`RuntimeRegistryAndRecipeCapture.RECIPE_RECORD_CACHE`（`L88, L1163`）与 `BoundedRecipeCodecExtractor.MEMO_CACHE`（`L69, L137`）均按 `Recipe<?>` 对象引用身份（`ref == recipe`）键控。真实 `/reload` 会重建 `RecipeManager` 及全部 `Recipe<?>` 实例（`shieldRecipeIdentityHashBefore != shieldRecipeIdentityHashAfter`，`6/6` 次为真），导致 `/reload` 在 `Server thread` 上承受 **`281–336 ms`（5.6×–6.7× 单 tick 上限）**的完整卡顿！此外，`cacheClearAudit` 实证 `MEMO_CACHE` 在 22-Mod 环境下就已触及 `8,192` 上限。

### 2.2 每轮对话主线程上下文采集（`SnapshotCapture.captureTurnContextOnServerThread` / `captureTurnContextAsync`）

场景：玩家手持模组物品 `artifacts:umbrella` + 36 格背包 + 装备/Curios 探测 + 准星瞄准模组方块 `farmersdelight:cooking_pot`（或实体）+ 当前群系 + 探索记录器回写。

| 测量项（22-Mod `Server thread`，3 运行合并） | 样本数 `N` | Min (ms) | P50 (ms) | P95 (ms) | Max (ms) | 单次线程分配（均值 / Max） | GC（次 / ms） | 相对 `10 ms` P95 目标 |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| `captureTurnContextOnServerThread`（准星模组方块） | `90` (`3×30`) | `0.2879` | **`0.5283`** | **`1.2652`** | `2.5800` | `170.5 KB / 171.0 KB` | `0 / 0` | **PASS**（余量 `7.9×`） |
| `captureTurnContextOnServerThread`（准星实体） | `90` (`3×30`) | `0.2260` | **`0.3397`** | **`0.5783`** | `0.9283` | `160.2 KB / 160.8 KB` | `0 / 0` | **PASS**（余量 `17.3×`） |
| `captureTurnContextAsync`（含主线程提交往返） | `90` (`3×30`) | `0.3612` | **`0.5777`** | **`1.2824`** | `2.1457` | — | `0 / 0` | **PASS**（余量 `7.8×`） |

### 2.3 稳态每 Tick 与普通交互事件钩子开销（`GameEventCapture` & `ExplorationObservationRecorder`）

场景：玩家在已加载区块中持续移动（单次测试跨越 `6` 个不同区块），覆盖非第 20 tick、第 20 tick、破坏方块、拾取物品、开关容器及探索观察记录器各钩子。

| 钩子名称（22-Mod `Server thread`，3 运行合并） | 样本数 `N` | Min (ms) | P50 (ms) | P95 (ms) | Max (ms) | 单次线程分配（均值 / P95 / Max） | GC（次 / ms） | 相对 `1 ms` P95 目标 |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| `ServerTickEvent.Post`（非第 20 静默 tick） | `180` (`3×60`) | `0.0001` | **`0.0002`** | **`0.0006`** | `0.0318` | **`0 B / 0 B / 0 B`** | `0 / 0` | **PASS**（零分配） |
| `ServerTickEvent.Post`（第 20 探索检测 tick） | `180` (`3×60`) | `0.0001` | **`0.0004`** | **`0.0013`** | `0.1098` | `56 B / 56 B / 56 B` | `0 / 0` | **PASS** |
| `ExplorationObservationRecorder`（非第 20 tick 早退） | `180` (`3×60`) | `0.0001` | `0.0001` | `0.0002` | `0.0021` | `0 B / 0 B / 0 B` | `0 / 0` | **PASS**（零分配） |
| `ExplorationObservationRecorder`（第 20 tick 跨 6 区块移动） | `180` (`3×60`) | `0.0052` | **`0.0062`** | **`0.0173`** | `0.0867` | `530 B / 635 B / 688 B` | `0 / 0` | **PASS**（余量 `57.8×`） |
| `BlockEvent.BreakEvent` | `180` (`3×60`) | `0.0027` | `0.0048` | **`0.0162`** | `0.0977` | `797 B / 800 B / 800 B` | `0 / 0` | **PASS** |
| `ItemEntityPickupEvent.Post` | `180` (`3×60`) | `0.0019` | `0.0212` | **`0.0587`** | `0.2107` | `9.8 KB / 13.2 KB / 13.4 KB` | `0 / 0` | **PASS** |
| `PlayerContainerEvent.Open` | `180` (`3×60`) | `0.0397` | `0.0495` | **`0.1032`** | `0.3360` | `22.6 KB / 22.6 KB / 22.6 KB` | `0 / 0` | **PASS** |
| `PlayerContainerEvent.Close` | `180` (`3×60`) | `0.0396` | `0.0508` | **`0.1064`** | `0.2927` | `22.6 KB / 22.6 KB / 22.6 KB` | `0 / 0` | **PASS** |
| `ExplorationObservationRecorder.recordItemPickup` | `180` (`3×60`) | `0.0005` | `0.0099` | `0.0276` | `0.0942` | `6.1 KB / 8.3 KB / 8.3 KB` | `0 / 0` | **PASS** |
| `ExplorationObservationRecorder.recordEntityEncounter` | `180` (`3×60`) | `0.0060` | `0.0083` | `0.0117` | `0.0486` | `7.5 KB / 7.5 KB / 7.5 KB` | `0 / 0` | **PASS** |
| `ExplorationObservationRecorder.recordTurnContextPerception` | `180` (`3×60`) | `0.0144` | `0.0204` | `0.0624` | `0.3405` | `11.4 KB / 11.4 KB / 11.4 KB` | `0 / 0` | **PASS** |
| **普通游戏事件零模型调用护栏 (`zeroModelCallsGuard`)** | `3` | — | — | — | — | 显式正对照 `5,132 B <= 65,536 B` | — | **3/3 PASS**（普通事件 `http_hits = 0`，显式提问 `= 1`） |

---

## 3. (b) 非主线程逐问题证据解析（`DefaultTurnEvidenceProvider.resolveEvidence`）

### 3.1 22-Mod 真实 GameTest 夹具（后台工作线程 `aria-hbench-offthread-worker`，`offThreadVerified = true`）

| 问题类型（22-Mod 真实数据，3 运行合并） | 样本数 `N` | Min (ms) | P50 (ms) | P95 (ms) | Max (ms) | 均值线程分配 | GC（次 / ms） | 说明 |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| `identify_held_item`（`artifacts:umbrella`） | `75` (`3×25`) | `0.3414` | `0.4083` | `0.6000` | `0.9723` | `68.0 KB` | `1 / 1` | 手持模组物品识别 |
| `identify_held_mod`（归属模组查询） | `75` | `0.3190` | `0.3787` | `0.4887` | `0.5615` | `77.6 KB` | `0 / 0` | 22-Mod 目录归属确认 |
| `crafting_recipe`（原版合成配方） | `75` | `0.2196` | `0.2921` | `0.4148` | `0.5162` | `59.9 KB` | `0 / 0` | 合成配方 + 缺口 |
| `crafting_recipe_modded`（`farmersdelight:cutting_board`） | `75` | `0.1884` | `0.2382` | `0.3568` | `0.5723` | `60.8 KB` | `0 / 0` | 模组物品配方 |
| `item_uses`（原料用途查询） | `75` | `0.5827` | `0.6565` | `0.8933` | `1.2143` | `338.7 KB` | `0 / 0` | 反向用途查询 |
| `item_count_concrete`（具体物品计数） | `75` | `0.1858` | `0.2341` | `0.3651` | `0.4710` | `123.8 KB` | `0 / 0` | 随身 + 容器聚合 |
| `item_count_tag_planks`（`#minecraft:planks`） | `75` | `0.0878` | `0.1031` | `0.1384` | `0.1527` | `36.7 KB` | `0 / 0` | 常见标签计数 |
| `item_count_tag_large`（`#c:dyed`，`192` 成员） | `75` | `0.1153` | `0.1305` | `0.1850` | `0.3192` | `94.4 KB` | `0 / 0` | 尾部携带 `minecraft:yellow_wool` 准确计数 |
| `material_shortfall`（材料缺口） | `75` | `0.1890` | `0.2242` | `0.3327` | `0.6061` | `81.9 KB` | `0 / 0` | 随身/容器缺口计算 |
| `targeted_modded_block`（`farmersdelight:cooking_pot`） | `75` | `1.2330` | **`1.2847`** | **`1.3570`** | `1.3954` | **`1.03 MB`** | `0 / 0` | 22-Mod 证据解析最重项（含机器配方+感知） |
| `targeted_entity`（准星实体识别） | `75` | `0.2815` | `0.2995` | `0.3518` | `0.5112` | `49.8 KB` | `0 / 0` | 实体感知与攻击态 |
| `exploration`（已探索群系/结构） | `75` | `0.2058` | `0.2323` | `0.2677` | `0.2963` | `68.0 KB` | `0 / 0` | `SaveScopedExplorationService` |
| `chest_contents`（箱子内容查询） | `75` | `0.0554` | `0.0594` | `0.0773` | `0.0868` | `16.9 KB` | `0 / 0` | 已观测容器查询 |
| `recipe_diagnosis`（配方诊断） | `75` | `0.1472` | `0.1775` | `0.2538` | `0.3324` | `69.8 KB` | `0 / 0` | 缺口 + 运行态未知标注 |

*(注：原有 `J3 runtimeAudit.sampleThreeQueryTotalMicros` 在 3 次运行中为 `[478, 486, 404]` µs，即 `0.40–0.49 ms`，仅代表原有 3 个轻量查询，不能替代上述 14 类完整覆盖。)*

### 3.2 合成夹具 S / M / L 预热稳态延迟（ms）与跨档扩展倍率（`-Xms512m -Xmx2g -XX:+UseG1GC`）

| 操作（纯 Java 真实生产路径，不含规划器） | Small `N` | Small P50 / P95 / Max (ms) | Medium P50 / P95 / Max (ms) | Large `N` | Large P50 / P95 / Max (ms) | L/S P50 倍率 | Large 预热 GC（次 / ms） | 状态 |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| **`evidence_generation.held_item`** | 100 | `0.266 / 0.369 / 0.607` | `0.303 / 0.399 / 0.466` | 40 | `0.552 / 0.686 / 0.765` | `2.1×` | `0 / 0` | `PASS` |
| **`evidence_generation.identify_held_mod`** | 100 | `0.279 / 0.346 / 0.540` | `0.338 / 0.463 / 0.488` | 40 | `0.573 / 0.732 / 5.264` | `2.1×` | `0 / 0` | `PASS` |
| **`evidence_generation.crafting_recipe`** | 100 | `0.288 / 0.331 / 0.459` | `0.752 / 0.780 / 0.960` | 40 | `2.883 / 3.968 / 3.981` | `10.0×` | `0 / 0` | `PASS` |
| **`evidence_generation.item_uses`** | 100 | `0.714 / 0.878 / 1.081` | `2.737 / 3.408 / 7.497` | 40 | **`10.307 / 11.337 / 14.473`** | **`14.4×`** | `3 / 5` | `PASS` |
| **`evidence_generation.material_shortfall`** | 100 | `0.499 / 0.517 / 0.559` | `1.528 / 1.630 / 6.081` | 40 | `6.077 / 6.210 / 6.363` | `12.2×` | `0 / 0` | `PASS` |
| **`evidence_generation.item_count`**（`iron_ingot`） | 100 | `0.242 / 0.287 / 4.194` | `0.709 / 0.731 / 0.742` | 40 | `2.906 / 2.959 / 2.993` | `12.0×` | `0 / 0` | `PASS` |
| **`evidence_generation.item_count_tag_65`** | 20 | `0.260 / 0.329 / 0.336` | `0.907 / 0.957 / 0.968` | 12 | `3.667 / 3.704 / 3.710` | `14.1×` | `0 / 0` | `PASS` |
| **`evidence_generation.item_count_tag_129`** | 20 | `0.253 / 0.283 / 0.287` | `0.928 / 0.950 / 0.958` | 12 | `3.744 / 5.061 / 6.519` | `14.8×` | `1 / 2` | `PASS` |
| **`evidence_generation.item_count_tag_256`** | 20 | `0.308 / 0.329 / 0.331` | `1.015 / 1.047 / 1.051` | 12 | `3.870 / 3.937 / 3.953` | `12.6×` | `0 / 0` | `PASS` |
| **`evidence_generation.item_count_tag_1000`** | 20 | `0.887 / 0.908 / 0.917` | `2.354 / 2.377 / 2.382` | 12 | **`8.181 / 8.213 / 8.218`** | `9.2×` | `0 / 0` | `PASS` |
| **`evidence_generation.targeted_block`** | 100 | `0.192 / 0.217 / 0.242` | `0.187 / 0.237 / 0.254` | 40 | `0.212 / 0.285 / 0.384` | `1.1×` | `0 / 0` | `PASS` |
| **`evidence_generation.targeted_entity`** | 100 | `0.248 / 0.296 / 0.405` | `0.252 / 0.280 / 0.288` | 40 | `0.273 / 0.307 / 0.333` | `1.1×` | `0 / 0` | `PASS` |
| **`evidence_generation.exploration`** | 100 | `0.178 / 0.213 / 0.305` | `0.244 / 0.291 / 0.375` | 40 | `0.459 / 0.525 / 0.558` | `2.6×` | `0 / 0` | `PASS` |
| **`evidence_generation.chest_contents`** | 100 | `0.062 / 0.082 / 0.138` | `0.060 / 0.084 / 0.146` | 40 | `0.067 / 0.090 / 0.094` | `1.1×` | `0 / 0` | `PASS` |
| **`evidence_generation.chest_contents_unopened_loot`** | 100 | `0.053 / 0.076 / 0.138` | `0.052 / 0.074 / 0.105` | 40 | `0.055 / 0.078 / 0.305` | `1.0×` | `0 / 0` | `PASS` |
| **`evidence_generation.chest_contents_historical_double`** | 100 | `0.075 / 0.113 / 0.326` | `0.069 / 0.107 / 0.193` | 40 | `0.085 / 0.111 / 0.211` | `1.1×` | `0 / 0` | `PASS` |
| **`evidence_generation.machine_processing`** | 100 | `0.166 / 0.202 / 0.274` | `0.397 / 0.550 / 0.587` | 40 | `0.956 / 1.016 / 1.073` | `5.8×` | `0 / 0` | `PASS` |
| **`evidence_generation.process_heating`** | 100 | `0.026 / 0.034 / 0.085` | `0.027 / 0.041 / 0.058` | 40 | `0.029 / 0.047 / 0.064` | `1.1×` | `0 / 0` | `PASS` |
| **`evidence_generation.output_probability`** | 100 | `0.027 / 0.043 / 0.084` | `0.029 / 0.037 / 0.053` | 40 | `0.031 / 0.043 / 0.055` | `1.1×` | `0 / 0` | `PASS` |
| **`evidence_generation.recipe_diagnosis`** | 100 | `0.388 / 0.465 / 0.478` | `1.483 / 1.557 / 1.578` | 40 | **`6.087 / 6.977 / 9.590`** | **`15.7×`** | `2 / 4` | `PASS` |
| **`material_shortfall.iron_pickaxe`** | 100 | `0.538 / 0.708 / 0.857` | `1.531 / 1.678 / 1.773` | 40 | `3.243 / 3.431 / 3.663` | `6.0×` | `0 / 0` | `PASS` |
| **`material_shortfall.shield`** | 100 | `0.548 / 0.730 / 0.841` | `1.701 / 1.825 / 1.970` | 40 | `6.905 / 8.225 / 8.337` | `12.6×` | `0 / 0` | `PASS` |
| **`material_shortfall.tag_65`** | 20 | `6.479 / 6.570 / 6.628` | `7.418 / 9.305 / 13.056` | 12 | **`10.799 / 10.934 / 10.950`** | `1.7×` | `0 / 0` | `PASS` |
| **`material_shortfall.tag_129`** | 20 | `6.413 / 6.750 / 7.107` | `7.053 / 10.784 / 12.020` | 12 | **`10.591 / 12.737 / 15.209`** | `1.7×` | `1 / 4` | `PASS` |
| **`material_shortfall.tag_256`** | 20 | `6.430 / 6.607 / 9.144` | `7.020 / 7.118 / 7.216` | 12 | **`10.606 / 10.641 / 10.646`** | `1.6×` | `0 / 0` | `PASS` |
| **`material_shortfall.tag_1000`** | 20 | `6.746 / 7.354 / 9.446` | `8.065 / 8.462 / 8.823` | 12 | **`14.223 / 18.029 / 18.255`** | `2.1×` | `2 / 5` | `PASS` |
| **`material_shortfall.overlap_alloy`** | 100 | `0.503 / 0.576 / 0.630` | `1.708 / 1.805 / 7.218` | 40 | `6.568 / 6.817 / 9.174` | `13.1×` | `1 / 1` | `PASS` |
| **`material_shortfall.carried_unknown`** | 100 | `0.594 / 0.679 / 0.739` | `1.378 / 2.469 / 2.513` | 40 | `5.113 / 5.404 / 12.296` | `8.6×` | `1 / 6` | `PASS` |
| `item_lookup.exact_id` (`minecraft:iron_ingot`) | 100 | `0.037 / 0.060 / 0.256` | `0.124 / 0.151 / 0.277` | 40 | `0.200 / 0.348 / 0.376` | `5.5×` | `0 / 0` | `PASS` |
| `item_lookup.display_name` (`铁镐`) | 100 | `0.004 / 0.024 / 0.084` | `0.004 / 0.021 / 0.229` | 40 | `0.004 / 0.016 / 0.017` | `1.1×` | `0 / 0` | `PASS` |
| `item_lookup.tag_{65,129,256,1000}` | 100 | `0.004–0.035 / 0.006–0.039` | `0.005–0.034 / 0.008–0.056` | 40 | `0.006–0.036 / 0.011–0.049` | `1.0–1.3×` | `0 / 0` | `PASS` |
| `item_uses.iron_ingot` | 100 | `0.040 / 0.079 / 0.402` | `0.111 / 0.164 / 0.383` | 40 | `0.242 / 0.295 / 0.339` | `6.1×` | `0 / 0` | `PASS` |
| `item_uses.t1000_item_000` | 100 | `3.870 / 4.100 / 7.553` | `5.905 / 6.414 / 10.412` | 40 | **`12.579 / 13.004 / 24.422`** | `3.3×` | `1 / 11` | `PASS` |
| `item_uses.t256_item_000` | 100 | `2.828 / 2.863 / 5.644` | `2.759 / 2.822 / 7.022` | 40 | `3.137 / 3.370 / 3.978` | `1.1×` | `1 / 1` | `PASS` |
| `item_uses.tag_1000` (`#bench:tag_1000`) | 30 | `0.363 / 0.438 / 0.514` | `1.195 / 1.409 / 1.430` | 15 | `1.595 / 3.126 / 3.139` | `4.4×` | `0 / 0` | `PASS` |
| `find_recipes.iron_pickaxe` / `shield` | 100 | `0.008/0.011` / `0.005/0.011` | `0.008/0.014` / `0.005/0.006` | 40 | `0.009/0.020` / `0.005/0.009` | `1.0×` | `0 / 0` | `PASS` |
| `find_recipes.out_tag_1000` | 100 | `2.970 / 3.432 / 5.826` | `3.178 / 3.852 / 7.559` | 40 | `3.510 / 3.704 / 5.699` | `1.2×` | `1 / 2` | `PASS` |
| **`inventory_aggregation.ingest_containers`** | 30 | `0.301 / 0.399 / 0.468` | `2.510 / 2.721 / 3.063` | 15 | **`40.261 / 44.653 / 45.482`** | **`133.9×`** | `4 / 10` (`1.63%`) | `PASS` |
| `inventory_aggregation.count_concrete` / `count_tag_1000` | 100 | `0.034/0.048` / `0.349/0.368` | `0.108/0.128` / `0.578/0.642` | 40 | `0.501/0.516` / `1.865/1.951` | `14.9×` / `5.3×` | `0 / 0` | `PASS` |
| **`inventory_aggregation.inspect_full`** | 100 | `0.230 / 0.313 / 0.452` | `1.080 / 1.103 / 6.604` | 40 | **`5.058 / 5.851 / 8.193`** | **`22.0×`** | `1 / 3` | `PASS` |
| **`inventory_aggregation.inspect_filtered`** | 100 | `0.269 / 0.541 / 0.604` | `1.133 / 1.373 / 1.491` | 40 | **`3.905 / 4.039 / 9.111`** | **`14.5×`** | `1 / 4` | `PASS` |
| `serialization_size.gson_bundle` | 30 | `0.048 / 0.065 / 0.077` | `0.043 / 0.056 / 0.069` | 15 | `0.054 / 0.075 / 0.077` | `1.1×` | `0 / 0` | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | `6.940 / 7.767 / 7.939` | `6.963 / 7.086 / 7.299` | 15 | `6.914 / 7.291 / 7.877` | `1.0×` | `0 / 0` | `PASS` |

### 3.3 合成夹具冷启动原始样本（`N=5` 独立 OS JVM，`P95 = N/A (raw only)`）与体积/安全护栏

| 关键操作 | Small 5 次冷启原值 (ms) + GC | Medium 5 次冷启原值 (ms) + GC | Large 5 次冷启原值 (ms) + GC |
|---|---|---|---|
| `inventory_aggregation.ingest_containers` | `[18.409, 18.954, 19.895, 20.030, 20.231]` (`0 GC`) | `[29.476, 29.592, 29.005, 28.763, 35.858]` (`0 GC`) | `[102.578, 80.638, 112.989, 116.959, 115.700]` (`4 GC / 78 ms`, `14.75%`) |
| `inventory_aggregation.inspect_full` | `[2.237, 1.744, 2.173, 2.141, 2.224]` (`0 GC`) | `[6.811, 6.790, 6.773, 6.706, 6.547]` (`0 GC`) | `[15.349, 15.931, 14.998, 15.567, 17.086]` (`0 GC`) |
| `inventory_aggregation.inspect_filtered` | `[3.746, 3.353, 3.714, 3.440, 3.547]` (`0 GC`) | `[7.574, 7.886, 7.638, 7.653, 7.686]` (`0 GC`) | `[21.007, 20.818, 20.612, 21.720, 21.708]` (`0 GC`) |
| `item_uses.t1000_item_000` | `[16.370, 14.888, 16.611, 14.673, 15.076]` (`0 GC`) | `[21.033, 19.604, 19.829, 19.623, 19.968]` (`0 GC`) | `[33.375, 33.224, 31.108, 32.629, 31.507]` (`0 GC`) |
| `material_shortfall.tag_1000` | `[11.292, 11.108, 10.992, 11.146, 10.882]` (`0 GC`) | `[12.404, 12.238, 15.230, 15.388, 12.385]` (`0 GC`) | `[17.791, 18.620, 18.261, 17.443, 22.326]` (`0 GC`) |
| `material_shortfall.overlap_alloy` | `[4.808, 4.928, 4.945, 5.406, 5.052]` (`0 GC`) | `[7.623, 7.673, 7.324, 7.221, 7.616]` (`0 GC`) | `[12.412, 12.814, 13.505, 13.113, 12.719]` (`0 GC`) |
| `evidence_generation.item_count_tag_1000` | `[1.798, 1.860, 1.722, 2.032, 1.826]` (`0 GC`) | `[4.172, 4.514, 3.930, 3.330, 3.816]` (`0 GC`) | `[11.273, 11.426, 11.183, 11.299, 11.689]` (`0 GC`) |
| `evidence_generation.material_shortfall` | `[2.086, 2.378, 2.087, 6.503, 2.222]` (`1 GC / 4 ms`) | `[5.156, 6.290, 5.621, 5.832, 6.408]` (`0 GC`) | `[12.223, 11.888, 15.282, 15.875, 14.818]` (`0 GC`) |
| `serialization_size.openai_http_loopback` | `[64.854, 61.730, 67.152, 66.637, 66.832]` (`0 GC`) | `[64.406, 63.802, 60.564, 70.420, 62.193]` (`1 GC / 7 ms`) | `[61.542, 68.642, 62.653, 68.559, 66.267]` (`0 GC`) |

- **体积与防泄漏护栏（4 档全通过）**：最大 `KnowledgeEvidenceBundle` GSON 体积 `13,668–13,711 B`（`MACHINE_PROCESSING`），最大出站 OpenAI HTTP 请求体 `10,387–10,422 B`（占 `65,536 B` 上限的 `15.9%`），`zero_hidden_leaks_verified = true`（`4/4` 档），`zero_model_calls_guard` 全部 `http_hits = 0`（`4/4` 档冷+热全通过）。

---

## 4. (c) 非主线程规划与 8 个本地工具实测（MEASURE ONLY — 严禁修改 `planning/**`）

> 本节仅用于定位 Team A `planning/**` 及其下游调用的真实开销；**Wave 2 绝不编辑 `planning/**`**。对下游 owned 服务（`SaveScopedInventoryService` / `LocalModpackKnowledgeService`）的优化将自然惠及规划器与工具延迟。

| 规划入口 / 本地工具（`DefaultPlanningToolExecutor`） | 22-Mod GameTest 预热 (`N=75`) P50 / P95 / Max (ms) + 分配 | Small 预热 P50 / P95 (ms) | Medium 预热 P50 / P95 (ms) | Large 预热 (`N`) P50 / P95 / Max (ms) | L/S P50 倍率 | 下游归属分析 |
|---|---|---:|---:|---:|---:|---|
| **`planning.prepare_turn_passthrough`**（直通事实问句） | `0.0359 / 0.0459 / 0.0759` (`5.7 KB`) | `0.026 / 0.060` | `0.027 / 0.043` | `0.027 / 0.051 / 0.100` (`N=40`) | `1.0×` | 极快（仅内存快照+意图直通判断） |
| **`planning.prepare_turn_open_ended`**（开放式规划） | **`3.4863 / 4.3455 / 14.1283`** (`3.58 MB`, `1 GC/9 ms`) | `21.300 / 24.392` | `22.309 / 24.379` | **`31.860 / 35.082 / 37.303`** (`N=15`, `2 GC/7 ms`) | `1.5×` | 冷启 Large `[75.2..82.7]` ms；含 Team A 快照/路由分析 + 下游全量 `SaveScopedInventoryService.inspectInventory` (`~5.1 ms`) 与知识库查询 |
| `1. inspect_target`（未缓存） | `0.0439 / 0.0689 / 0.4086` (`14.6 KB`) | `0.037 / 0.070` | `0.036 / 0.060` | `0.036 / 0.056 / 0.175` (`N=40`) | `1.0×` | 常数级 |
| `2. inspect_held_item`（未缓存） | `0.0276 / 0.0634 / 0.1074` (`18.7 KB`) | `0.018 / 0.039` | `0.019 / 0.037` | `0.023 / 0.065 / 0.155` (`N=40`) | `1.2×` | 常数级 |
| `3. identify_mod`（未缓存） | `0.0467 / 0.0690 / 0.0890` (`12.4 KB`) | `0.024 / 0.036` | `0.030 / 0.060` | `0.030 / 0.043 / 0.051` (`N=40`) | `1.2×` | `InstalledModCatalogService` O(1) 命中 |
| `4a. query_inventory`（具体物品，未缓存） | `0.0806 / 0.1292 / 0.1424` (`51.0 KB`) | `0.199 / 0.229` | `0.666 / 0.723` | **`2.682 / 2.993 / 5.707`** (`N=40`) | **`13.4×`** | 每次触发 `countItems` + `inspectInventoryForItems` 全量堆叠聚合（owned `inventory/**`） |
| `4b. query_inventory_tag_large / tag_1000`（未缓存） | `0.1108 / 0.1503 / 0.2300` (`96.9 KB`) | `1.099 / 1.137` | `2.173 / 2.191` | **`8.199 / 8.414 / 8.539`** (`N=15`) | **`7.5×`** | 同上 + 1000 成员集合两次拷贝（owned `inventory/**`） |
| `5a. query_recipe`（未缓存） | `0.0247 / 0.0312 / 0.0529` (`12.4 KB`) | `0.021 / 0.036` | `0.021 / 0.034` | `0.024 / 0.042 / 0.075` (`N=40`) | `1.1×` | 极快 |
| `5b. query_recipe_cached_hit`（15s LRU 命中） | **`0.0039 / 0.0051 / 0.0227`** (`1.3 KB`) | `0.002 / 0.004` | `0.002 / 0.003` | **`0.002 / 0.011 / 0.023`** (`N=40`) | `1.3×` | 较未缓存快 `~6–12×` |
| `6. query_item_uses`（未缓存） | `0.1791 / 0.2587 / 0.3628` (`141.7 KB`) | `0.049 / 0.066` | `0.071 / 0.093` | `0.126 / 0.159 / 0.200` (`N=40`) | `2.6×` | 下游 `LocalModpackKnowledgeService.findItemUses` |
| `7. query_observations`（未缓存） | `0.0867 / 0.1804 / 0.3819` (`47.0 KB`) | `0.034 / 0.052` | `0.036 / 0.064` | `0.040 / 0.055 / 0.068` (`N=40`) | `1.2×` | `SaveScopedExplorationService` |
| `8. find_cross_mod_links`（未缓存） | **`0.8604 / 0.9349 / 0.9875`** (`502.3 KB`) | `0.111 / 0.175` | `0.154 / 0.226` | `0.273 / 0.328 / 0.379` (`N=15`) | `2.5×` | 22-Mod 最重工具（多标签展开 + 多次 `findItemUses`） |

---

## 5. (d) 索引构建时间、常驻堆（Retained Heap）与重载旧结果窗口

### 5.1 索引构建与重载构建耗时（`LocalModpackKnowledgeService.buildSnapshot`）

| 档位 / 夹具 | 规模（物品 / 标签 / 配方） | 冷启动原值 (`N=3` 或 `N=5`, `P95 = N/A`) + GC | 预热稳态 `N` | 预热 P50 / P95 / Max (ms) | 预热 GC（次 / ms / 占墙钟比） |
|---|---|---|---:|---:|---:|
| **22-Mod 真实 GameTest**（`indexBuildAsyncWall`） | `2,749 / 709 / 4,947` | 首轮 `[127.325, 147.513, 120.609]` ms（提交 `[0.344, 0.434, 0.638]` ms） | `30` (`3×10`) | **`120.122 / 129.690 / 136.999`**（提交 P95 `0.515 ms`） | `3 / 8 ms`（同期 `syncWarm` 分配 `100.93 MiB/次`，P95 `134.961 ms`） |
| `pilot`（合成）`index_build` / `reload_index` | `1,600 / 60 / 1,500` | `[107.8..110.1]` / `[55.9..63.9]` ms (`N=5`) | `15` | `35.982 / 43.064` / `31.374 / 35.613` | `2 / 7 ms` / `3 / 8 ms` |
| `small`（合成）`index_build` | `3,000 / 720 / 5,000` | `[273.420, 256.396, 264.398, 263.216, 269.320]` (`15 GC/62 ms`) | `15` | `141.859 / 163.155 / 165.018` | `11 / 46 ms` |
| `small`（合成）`reload_index` | `3,000 / 720 / 5,000` | `[176.834, 176.224, 182.674, 171.209, 171.492]` (`0 GC`) | `15` | `124.989 / 141.133 / 141.421` | `12 / 43 ms` |
| `medium`（合成）`index_build` | `12,000 / 2,000 / 25,000` | `[833.810, 945.840, 814.234, 879.970, 895.101]` (`20 GC/182 ms`) | `12` | `615.078 / 679.461 / 719.056` | `35 / 267 ms` |
| `medium`（合成）`reload_index` | `12,000 / 2,000 / 25,000` | `[731.426, 711.020, 708.587, 757.548, 725.992]` (`9 GC/120 ms`) | `12` | `605.850 / 621.224 / 623.329` | `35 / 257 ms` |
| **`large`（合成）`index_build`** | `30,000 / 4,000 / 60,000` | `[2019.493, 1886.498, 2049.623, 2326.256, 1914.076]` (`40 GC/330 ms`, `3.24%`) | `10` | **`1,510.663 / 1,529.803 / 1,532.728`** | **`60 / 559 ms` (`3.71%`)** |
| **`large`（合成）`reload_index`** | `30,000 / 4,000 / 60,000` | `[1611.143, 1658.365, 1752.531, 1871.567, 1682.116]` (`35 GC/372 ms`, `4.34%`) | `10` | **`1,512.256 / 1,530.749 / 1,537.315`** | **`60 / 598 ms` (`3.97%`)** |

### 5.2 常驻堆（GC-Settled Retained Heap）vs. 瞬态分配与堆峰值（严格分离）

测法：在构造并持有存活 `LocalModpackKnowledgeService(gen1Capture)` 引用前后各执行 `3× (System.gc() + 20 ms sleep)`，记录稳定堆差值（均报告原始样本，`N < 10` 不造假 P95）；并与单次瞬态分配 / JVM 峰值堆严格分列。

| 档位 / 夹具 | **索引常驻堆 Retained Heap（冷启 / 独立运行原值，MiB）** | **索引常驻堆 Retained Heap（预热 JVM 原值，MiB）** | 瞬态分配 / 运行期峰值已用堆（非常驻！） |
|---|---|---|---|
| **22-Mod 真实 GameTest** | `N=9`（3 运行 × 3 试，每运行中位 `[3.239, 3.241, 3.240]`）：`[3.241, 3.239, 3.239, 3.251, 3.241, 3.241, 3.240, 3.240, 3.240]` MiB（中位 **`3.240 MiB`**，`3,397,880 B`） | 同左（GameTest 进程内） | 单次冷采集线程瞬态分配 **`204.86 MiB`**；单次同步建索引线程瞬态分配 **`100.93 MiB`** |
| `pilot`（`1.6k / 1.5k`） | `N=5`：`[1.614, 1.614, 1.614, 1.614, 1.614]` MiB（中位 **`1.614 MiB`**） | `N=3`：`[1.614, 1.614, 1.614]` MiB | 峰值已用堆：冷 `118.8 MiB` / 热 `304.8 MiB`（上限 `2,048 MiB`） |
| `small`（`3k / 5k`） | `N=5`：`[4.861, 4.861, 4.861, 4.861, 4.861]` MiB（中位 **`4.861 MiB`**） | `N=3`：`[4.861, 4.861, 4.861]` MiB | 峰值已用堆：冷 `281.0 MiB` / 热 `491.1 MiB` |
| `medium`（`12k / 25k`） | `N=5`：`[21.347, 21.311, 21.311, 21.314, 21.350]` MiB（中位 **`21.314 MiB`**） | `N=3`：`[21.312, 21.312, 21.312]` MiB | 峰值已用堆：冷 `659.0 MiB` / 热 `521.5 MiB` |
| **`large`（`30k / 60k`）** | `N=5`：`[41.924, 41.870, 41.812, 41.812, 41.812]` MiB（中位 **`41.812 MiB`**，`43,843,048 B`） | `N=3`：`[41.881, 41.812, 41.812]` MiB（中位 **`41.812 MiB`**） | 峰值已用堆：冷 **`887.4 MiB`** / 热 **`832.6 MiB`**（`-Xmx2g`） |

### 5.3 真实 22-Mod `/reload` 旧结果窗口剖析（`N=3` 原值，加载与移除共 `6/6` 次复现）

| 观测阶段与指标（实测覆盖 `minecraft:shield` 铁锭→铜锭及回滚） | 数据包加载重载（`gen 2 -> 3`，3 次原值） | 数据包移除重载（`gen 3 -> 4`，3 次原值） | 观测到的代数与 `DataFreshness` 状态 |
|---|---|---|---|
| **总 `reloadResources` 阻塞** | `[1645.045, 1655.178, 1545.857]` ms | `[1313.306, 1370.143, 1401.716]` ms | — |
| **窗口 A：派发前主线程重载+采集期**（含 Aria `TagsUpdatedEvent` `[331.7, 335.9, 328.6]` / `[281.1, 296.4, 306.3]` ms） | `oldShieldReturnedAsVerifiedCurrentBeforeDispatch = true`（`3/3`，`476k–525k` 次并发读） | `oldShieldReturnedAsVerifiedCurrentBeforeDispatch = true`（`3/3`，`479k–509k` 次并发读） | `requestedGeneration` 尚未递增，旧铁盾仍以 **`VERIFIED_CURRENT`** 返回！ |
| **窗口 B：派发后后台异步重建期**（`aria-knowledge-indexer`） | **`[143.851, 151.529, 147.767]` ms**（`24.8k–27.0k` 次并发读） | **`[137.422, 130.193, 130.377]` ms**（`47.3k–49.6k` 次并发读） | `currentGen=2, publishedGen=2, requestedGen=3`（移除 `3/3/4`）；仍返回旧配方，但状态正确降级为 **`INCOMPLETE`**（`index_rebuilding_pending_gen_3/4`），`oldShieldReturnedAsVerifiedCurrentDuringAsyncBuild = false`（`6/6`） |
| **窗口 C：`reloadResources.join()` 返回后残留窗口** | **`[127.888, 135.643, 125.494]` ms**（`20.1k–21.7k` 次并发读） | **`[131.622, 123.313, 121.979]` ms**（`39.2k–40.9k` 次并发读） | 均晚于 `reloadResources.join()` 完成（相对偏移 `+127.2..+137.2 ms` / `+122.1..+131.7 ms`），仍返回旧配方并标 `INCOMPLETE` |

---

## 6. Wave-1 遗留 4 项正确性缺口在 `50ca491` 上的实测复核

| # | Wave-1 (`30363f3`) 缺口 | `50ca491` 实测结论 | 精确观测证据（22-Mod + S/M/L 4 档一致） |
|---:|---|---|---|
| 1 | **`DefaultTurnEvidenceProvider` 64 成员标签截断** | **已修复 (`PASS`)** | 改用 `resolveCompleteTagMembership` 后，`#bench:tag_{65,129,256,1000}` 计数与缺口全部 `actual_carried = 5, actual_missing = 0`（匹配真值 `5 / 0`）；22-Mod 真实 `#c:dyed`（`192` 成员）尾部物品 `minecraft:yellow_wool` 亦准确计入。 |
| 2 | **`LocalModpackKnowledgeService` / `RuntimeRegistryAndRecipeCapture` 128 成员标签截断** | **计数/缺口路径已修复；展示 API 仍保留 128 上限（`SPLIT`）** | `resolveCompleteTagMembership` 对 `129/256/1000` 合成标签及 22-Mod `#c:dyed(192)` 均返回完整无截断集合（`PASS`）；但 `resolveTagMembers`（`HARD_MAX_TAG_MEMBERS=128`）仍对 `129/256/1000` 与 `#c:dyed(192)` 截断至 `128`（`BASELINE_GAP_OBSERVED`），且 `BoundedRecipeCodecExtractor.MAX_TAG_DISPLAY_ALTERNATIVES=128` 仍存在。 |
| 3 | **重叠原料双计（`bench:recipe_overlap_alloy`）** | **已修复 (`PASS`)** | 随身 `3x minecraft:iron_ingot` 对应需求 `2x iron_ingot` + `3x #bench:overlap_ingots`，`50ca491` 经 Dinic 最大流分配实得 `slot1: carried=2, missing=0`、`slot2: carried=1, missing=2`，合计缺失 `2`（精确匹配真值 `2`）。 |
| 4 | **重载后旧结果窗口** | **部分缓解（异步期诚实标 `INCOMPLETE`），未消除** | 异步重建期（`130–152 ms`，`reloadResources.join()` 后残留 `122–136 ms`）不再误报 `VERIFIED_CURRENT`，改标 `INCOMPLETE (index_rebuilding_pending_gen_*)` 但仍返回旧配方；且存在两处未降级 `VERIFIED_CURRENT` 缺口：(4a) 主线程采集完成派发前（含 `281–336 ms` Aria `TagsUpdatedEvent` 期），并发读仍以 `VERIFIED_CURRENT` 读到旧配方（`6/6` 次实测复现）；(4b) 静态核查显示 `DefaultTurnEvidenceProvider` 调用 `svc.findRecipeById(...)`（`L301-308`, `L546-555`）后直接 `acc.markVerified(...)`，未检查 `requestedGeneration() > publishedGeneration()`。 |

---

## 7. Step 2 目标记分卡与数据驱动优化优先级排序

### 7.1 Step 2 目标记分卡（`50ca491` 基线实测 vs. 硬目标）

| Step 2 硬目标 | `50ca491` 基线实测最坏值 | 达标状态 | 差距 / 余量 |
|---|---|:---:|---|
| **1. 主线程任意单次 Aria 任务 `<= 50 ms` P95（22-Mod）** | 冷采集 P95 **`236.367 ms`**（`N=15`）；真实 `/reload` 原值 **`328.6–335.9 ms`**（`N=3`）；甚至缓存命中重复采集 P95 **`63.616 ms`**（`N=30`） | **FAIL** | **超标 `4.7×`（冷）/ `6.7×`（`/reload`）/ `1.27×`（暖重复）** — **Step 2 第一核心战役！** |
| **2. 每轮对话主线程采集 `< 10 ms` P95（22-Mod）** | `captureTurnContextOnServerThread` 模组方块 P95 **`1.265 ms`**；`captureTurnContextAsync` P95 **`1.282 ms`**（`N=90`） | **PASS** | 余量 `7.8×`（护栏：`SnapshotCapture`/`GenericObjectPerceptionCapture` 并非热点，**不应无故改动**） |
| **3. 稳态每 tick 钩子 `< 1 ms` P95 且无分配尖峰（22-Mod）** | 静默 tick P95 **`0.0006 ms`**（`0 B`）；第 20 移动 tick P95 **`0.0173 ms`**（`530 B`）；最高事件钩子 `Container.Close` P95 **`0.1064 ms`**（`N=180`） | **PASS** | 余量 `9.4×–57.8×`（护栏：`ExplorationObservationRecorder` 非热点不改；Step 2 分帧调度必须确保空闲 tick 保持 `0 B` 零退化！） |
| **4. `large` 档全问题类型本地证据解析 `< 150 ms` P95** | 最重 `material_shortfall.tag_1000` P95 **`18.029 ms`**；`evidence_generation.item_uses` P95 **`11.337 ms`**；`item_count_tag_1000` P95 **`8.213 ms`** | **PASS** | 余量 `8.3×`（但仍有显著可优化的 `O(C²)`、全量扫描与冗余索引扩展瓶颈，详见下表） |
| **5. 零回归 > `10%` & 结果 100% 字节/语义等价** | 本基线作为所有 Step 2 逐提交 `--strict-compare` 基准 | **BASELINE** | 每个优化提交均在同一主机、同夹具、同 `-Xms512m -Xmx2g -XX:+UseG1GC` 下回归校验 |

### 7.2 面向 Step 2 的数据驱动热点排序（严格限于己方所有权文件）

1. **P0（必须达标）— 主线程注册表与配方采集超标 `4.7×–6.7×`（`RuntimeRegistryAndRecipeCapture.java`, `game/recipe/**`, `GameEventCapture.java` 允许方法）**
   - **数据依据**：22-Mod 冷采集 P95 `236.367 ms`（`204.86 MiB` 瞬态分配，其中冷配方提取占 `78.1%` / `164.3 ms`，来源扫描 `25.9 ms`，物品+标签 `20.1 ms`）；真实 `/reload` `281–336 ms`（100% 缓存击穿）；同 `RecipeManager` 缓存命中仍达 `63.616 ms` P95。
   - **优化方向**：(a) 单次采集内部去重与零多余分配（提置每捕获一次的配置/标签缓存、复用反射与 `isComponentsPatchEmpty()` 等，压低总工作量与 `205 MiB` 瞬态分配）；(b) 在 `GameEventCapture.onServerTickPost` + `RuntimeRegistryAndRecipeCapture` 引入可中断、有时间/条目预算上限的分帧采集会话（保持 `captureOnServerThread`/`captureFrom` 向后兼容、不改动 `GameEventCapture` 任何 `import`，并安全兼容 `J3ModpackAndVisibilityGameTests` 同步等待语义），使**世界加载、暖重复与真实 `/reload` 的单次主线程任务 P95 全部压至 `<= 50 ms`**，且空闲 tick 保持 `0 B` 零退化。
2. **P1（最大后台构建与常驻内存收益，同步缩短重载旧结果窗口）— `LocalModpackKnowledgeService.buildSnapshot` 冗余标签笛卡尔展开与精确 ID 死扫描（`LocalModpackKnowledgeService.java`）**
   - **数据依据**：`large` 档 `index_build` 预热 P95 **`1,529.8 ms`**（冷启 `[1886..2326]` ms，`60 GC / 559 ms`）、`reload_index` P95 **`1,530.7 ms`**、常驻堆 **`41.812 MiB`**；22-Mod 异步构建 P95 **`129.7 ms`**（瞬态分配 `100.9 MiB`），直接造成真实 `/reload` 后 `122–136 ms` 的 `INCOMPLETE` 旧配方残留窗口；`item_uses.t1000_item_000` 达 `13.004 ms` P95、`evidence_generation.item_uses` 达 `11.337 ms` P95（`14.4×` L/S 退化）。
   - **优化方向**：移除 `indexIngredientIntoRecipeMaps` 中对 `inputItemToRecipeIds` 的冗余标签全成员展开（查询侧已走 `itemToTags -> inputTagToRecipeIds`）、合并重复标签存储、消除 `collectCandidateUsages:1582` 与 `findMatchingItems` 精确 `namespace:path` 死扫描，同时大幅降低构建延迟、常驻堆、重载旧结果窗口及用途查询延迟。
3. **P2（最严重二次方退化 + 下游全问题/规划工具加速）— `InventoryScopeStore` `O(C²)` 容器写入与 `SaveScopedInventoryService` 全量堆叠扫描（`inventory/**`, `DefaultTurnEvidenceProvider.java`）**
   - **数据依据**：`inventory_aggregation.ingest_containers` 随容器数暴涨 **`133.9×`**（Small `0.301 ms` -> Large **`44.653 ms` P95**，冷启 `80.6–117.0 ms`）；`inspect_full` `5.851 ms` P95（`22.0×`）与 `inspect_filtered` `4.039 ms` P95（`14.5×`）直接拖慢 `material_shortfall.tag_1000`（`18.029 ms` P95）、`evidence_generation.item_count_tag_1000`（`8.213 ms` P95）、`planning_tool.query_inventory_tag_1000`（`8.414 ms` P95）及 `planning.prepare_turn_open_ended`（`35.082 ms` P95）。
   - **优化方向**：在 `InventoryScopeStore` 建立 `O(1)` 方块坐标重叠索引并去掉正则坐标匹配；在 `SaveScopedInventoryService` 下推物品/标签过滤谓词并按需索引容器，避免每次 `inspectInventoryForItems` 遍历全部 14,252 堆叠；在 `DefaultTurnEvidenceProvider` 复用单次快照避免重复 `inspectInventoryForItems`。
4. **明确不触碰范围（条件所有权门禁）**：
   - `SnapshotCapture.java`（每轮采集 `1.265 ms` P95）、`GenericObjectPerceptionCapture.java`、`ExplorationObservationRecorder.java`（第 20 移动 tick `0.0173 ms` P95）均远低于目标线，不纳入热点优化（除非 `SnapshotCapture.summarizeStackComponentsForRecipe` 经实测证实对 236 ms 配方采集有显著贡献并获审批）。
   - `planning/**` 严格只测不改。
