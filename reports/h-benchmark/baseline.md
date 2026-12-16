# Aria H-Benchmark — 大型整合包性能与回归基线 (`baseline.md`)

- **权威基线提交（Pinned Baseline Commit）**：`30363f3fce92d64a106391eed2f660282293e095`（Minecraft `1.21.1` / NeoForge `21.1.268`，纯 Java 21，未修改任何 `mod/src/main/**` 生产代码）
- **基线产物校验**：`aria-neoforge-1.21.1-0.1.0.jar`（在隔离目录 `scratch/repo` 构建，SHA-256 `61b98f20035018728119a461e74a849bb01781a9bf0841c9b9b6c5ab0bcc9f81`）
- **基线范围声明**：本轮仅对指定基线 `30363f3fce92d64a106391eed2f660282293e095` 执行完整实测（未假设 J3.1 已合并；本地 git 历史中虽已存在后续提交 `99b617d`，按本轮隔离与基线冻结规则未混跑，并在第 7 节提供同环境/同输入/同测法的一键 J3.1 对照方法）。
- **历史单次数据免责声明**：仓库基线 `reports/gametest/j3_gametest_metrics.json` 中的 `193 ms` 采集、`68 ms` 索引构建与 `29.654 ms`（`29,654 µs`）三次查询仅是历史单次记录，**不是**性能目标、**不是** P95、也**不是**本轮实测值。
- **合成输入与真实实机严格区分**：`output/datasets/` 下的 `pilot / small / medium / large` 是**固定种子的确定性合成性能夹具**，仅用于压力测试 Aria 纯 Java 索引、标签解析、缺口计算、容器聚合、可见性过滤与序列化路径，**绝不代表真实 Mod 兼容性或实机大型整合包帧率/TPS 表现**；真实 Minecraft 运行时证据来自独立 22-Mod 无头 NeoForge GameTest（`output/game/`），真实 200–400 Mod 大包与桌面客户端 GUI/中文输入法保留为待测项。

---

## 1. 测试环境、JVM 参数与原始证据索引

| 维度 | 纯 Java 查询路径基准（`output/bench/`） | 独立 NeoForge GameTest（`output/game/`） |
|---|---|---|
| 操作系统 / 内核 | Linux `6.8.0-1015-gcp`（Ubuntu 22.04 KVM，`x86_64`） | 同左 |
| CPU / 内存 | AMD EPYC 9B14（`180` 逻辑核，2×90 核），`1.4 TiB` RAM（`1,451,341.3 MiB`） | 同左 |
| JDK / 编译器 | Eclipse Adoptium OpenJDK `21.0.13.1+2-LTS`（`Temurin`） | 同左（Gradle `8.14.2`，ModDevGradle `2.0.91`） |
| JVM 启动参数 | 4 档严格固定：`-Xms512m -Xmx2g -XX:+UseG1GC`（G1 Young/Concurrent/Old） | `-Xmx4G`（G1GC，沿用基线 `mod/build.gradle:93`） |
| 真实类路径 / 模组 | 未修改 `30363f3` JAR + Gson `2.10.1` + SLF4J `2.0.13`（零 Minecraft 运行时依赖） | Minecraft `1.21.1` + NeoForge `21.1.268` + 22 个真实 Mod（`2,749` 物品 / `708` 标签 / `4,947` 配方） |
| 计时边界 | 单调时钟 `System.nanoTime()`；夹具解压/JSON 解析/对象构造完全在计时前完成；每次计时结束后、写入样本前执行正确性断言 | `System.nanoTime()`；正确性断言在停表后、落盘前执行 |
| 冷/热样本与低样本策略 | 冷启动：`5` 个独立 OS JVM 进程（`warmup=0, N=5`），严守 `low_sample_raw_only=true, p95=null`；预热：独立 JVM 进程，分档显式预热后采样 `N=10..100`（`linear_r7` 百分位） | 未修改基线与重载探针 `N=3` 仅报原始 3 次值（`P95 = N/A`）；仅当合并预热样本 `N >= 15`（`N=15/18/60`）时报告 P50/P95 |
| 原始数据归档 | `output/raw/bench/{pilot,small,medium,large}/`（与 `output/bench/` 逐字节一致） | `output/raw/game/{baseline_runs,probe_runs}/`（与 `output/game/` 逐字节一致） |
| 归档总索引 | [`output/raw/INDEX.json`](file:///home/wangziyi_google_com/H-Benchmark/output/raw/INDEX.json)（`55` 文件，`6,787,579` 字节，全量 SHA-256 校验通过） | 同左 |

### 合成夹具规模与固定种子（`output/datasets/manifest.json`）

| 档位 | 文件 | Seed | 文件大小 (B) | SHA-256（前 16 位） | 物品数 | 配方数（`S / P / U`） | 标签数 | 唯一容器（+重复观测） | 堆叠总数 | `tag_1000` / `tag_256` 配方数 |
|---|---|---:|---:|---|---:|---|---:|---|---:|---|
| `pilot` | `pilot.json` | `202612160` | `2,995,951` | `1f6f67771d4107c8` | `1,600`* | `1,500`（`1,105/283/112`） | `60` | `16 (+4 = 20)` | `350` | `5 / 10` |
| `small` | `small.json.gz` | `202612161` | `393,264` | `739894f6edcc1e9a` | `3,000` | `5,000`（`3,625/983/392`） | `720` | `32 (+8 = 40)` | `810` | `10 / 20` |
| `medium` | `medium.json.gz` | `202612162` | `1,890,021` | `09597817836e9465` | `12,000` | `25,000`（`18,053/4,963/1,984`） | `2,000` | `128 (+16 = 144)` | `3,402` | `40 / 80` |
| `large` | `large.json.gz` | `202612163` | `4,800,890` | `78410b6da7890825` | `30,000` | `60,000`（`43,309/11,923/4,768`） | `4,000` | `512 (+32 = 544)` | `14,252` | `100 / 200` |

*\*注：`pilot` 包含 4 个互不相交的 `65/129/256/1000` 边界标签池（`1,450` 物品）及 `28` 个哨兵物品，故需 `1,600` 个已注册物品确保所有标签成员均可在注册表中解析；`small/medium/large` 精确匹配 `3,000 / 12,000 / 30,000` 物品。*

---

## 2. 纯 Java 查询路径基线实测（`30363f3`，冷/热分离）

所有 4 档均通过 `5` 个独立 OS 进程冷启动（20/20 唯一 PID）+ `1` 个独立预热进程完成。`large` 档在 `-Xms512m -Xmx2g -XX:+UseG1GC` 下实测堆峰值：`989.1 MiB`（冷启动 `evidence_generation.item_count_tag_129`）/ `815.8 MiB`（预热稳态 `item_uses.iron_ingot`），上限 `2,048 MiB`。

### 2.1 核心操作 S / M / L 预热稳态延迟（ms）与跨档扩展倍率

| 操作（真实 Java 生产路径） | Small 预热 `N` | Small P50 / P95 / Max (ms) | Medium P50 / P95 / Max (ms) | Large 预热 `N` | Large P50 / P95 / Max (ms) | L/S P50 倍率 | Large 预热 GC（次/总 ms） | 正确性状态 |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| `index_build` (`updateFromCapture` gen1) | 15 | `102.483 / 116.667 / 123.110` | `525.369 / 552.462 / 556.045` | 10 | **`1,200.828 / 1,237.331 / 1,256.084`** | `11.7×` | `49 / 510 ms` (`4.24%`) | `PASS` |
| `reload_index` (`updateFromCapture` gen2) | 15 | `99.316 / 104.880 / 105.938` | `540.371 / 562.324 / 567.044` | 10 | **`1,221.248 / 1,238.686 / 1,240.981`** | `12.3×` | `43 / 434 ms` (`3.56%`) | `PASS` |
| `item_lookup.exact_id` (`minecraft:iron_ingot`) | 100 | `0.589 / 0.619 / 0.810` | `2.812 / 3.304 / 10.556` | 40 | **`7.263 / 9.265 / 11.290`** | `12.3×` | `2 / 6 ms` | `PASS` |
| `item_lookup.display_name` (`铁镐`) | 100 | `0.004 / 0.024 / 0.080` | `0.004 / 0.007 / 0.041` | 40 | `0.005 / 0.012 / 0.048` | `1.4×` | `0 / 0 ms` | `PASS` |
| `item_lookup.tag_65` (`#bench:tag_65`) | 100 | `0.005 / 0.017 / 0.050` | `0.005 / 0.039 / 0.058` | 40 | `0.012 / 0.065 / 0.109` | `2.7×` | `0 / 0 ms` | `PASS` |
| `item_lookup.tag_1000` (`#bench:tag_1000`) | 100 | `0.033 / 0.052 / 0.085` | `0.032 / 0.034 / 0.043` | 40 | `0.034 / 0.052 / 0.090` | `1.0×` | `0 / 0 ms` | `PASS` |
| `item_uses.iron_ingot` | 100 | `0.742 / 0.935 / 0.955` | `2.824 / 3.183 / 5.487` | 40 | **`7.284 / 7.460 / 11.391`** | `9.8×` | `1 / 4 ms` | `PASS` |
| `item_uses.t1000_item_000` | 100 | `3.849 / 3.942 / 7.291` | `5.947 / 6.121 / 9.294` | 40 | **`13.423 / 13.652 / 20.821`** | `3.5×` | `1 / 7 ms` | `PASS` |
| `item_uses.t256_item_000` | 100 | `3.818 / 3.893 / 6.820` | `5.886 / 6.383 / 8.383` | 40 | **`13.579 / 15.302 / 18.370`** | `3.6×` | `1 / 5 ms` | `PASS` |
| `item_uses.tag_1000` (`#bench:tag_1000`) | 100 | `0.362 / 0.414 / 0.493` | `1.174 / 1.191 / 1.199` | 40 | `2.916 / 2.984 / 3.042` | `8.1×` | `0 / 0 ms` | `PASS` |
| `find_recipes.iron_pickaxe` | 100 | `0.022 / 0.026 / 0.040` | `0.025 / 0.032 / 0.059` | 40 | `0.022 / 0.028 / 0.038` | `1.0×` | `0 / 0 ms` | `PASS` |
| `find_recipes.out_tag_1000` | 100 | `2.995 / 3.060 / 5.681` | `3.231 / 3.303 / 6.623` | 40 | `3.121 / 3.214 / 7.409` | `1.0×` | `1 / 4 ms` | `PASS` |
| `material_shortfall.iron_pickaxe` | 30 | `0.205 / 0.290 / 0.556` | `0.358 / 0.447 / 0.483` | 15 | `0.983 / 1.057 / 1.218` | `4.8×` | `0 / 0 ms` | `PASS` |
| `material_shortfall.shield` | 30 | `2.587 / 3.142 / 5.593` | `9.804 / 12.161 / 13.221` | 15 | **`39.895 / 45.517 / 50.508`** | `15.4×` | `1 / 1 ms` | `PASS` |
| `material_shortfall.tag_65` | 20 | `18.511 / 21.366 / 21.727` | `59.261 / 64.701 / 64.737` | 12 | **`226.839 / 229.753 / 231.462`** | `12.3×` | `30 / 43 ms` | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_129` | 20 | `18.413 / 20.171 / 20.887` | `57.105 / 60.991 / 62.650` | 12 | **`228.565 / 231.892 / 232.242`** | `12.4×` | `30 / 43 ms` | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_256` | 20 | `18.349 / 19.974 / 20.121` | `56.906 / 61.462 / 61.474` | 12 | **`225.895 / 228.167 / 229.542`** | `12.3×` | `30 / 43 ms` | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.tag_1000` | 20 | `18.365 / 19.960 / 20.064` | `57.615 / 61.482 / 61.542` | 12 | **`224.563 / 228.423 / 228.891`** | `12.2×` | `30 / 42 ms` | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.overlap_alloy` | 20 | `8.057 / 8.257 / 9.398` | `13.119 / 14.521 / 14.543` | 12 | `23.712 / 26.353 / 28.670` | `2.9×` | `2 / 3 ms` | `BASELINE_GAP_OBSERVED` |
| `material_shortfall.carried_unknown` | 30 | `1.937 / 2.054 / 3.333` | `6.394 / 6.540 / 7.744` | 15 | `26.149 / 29.698 / 31.529` | `13.5×` | `1 / 1 ms` | `PASS` |
| `inventory_aggregation.ingest_containers` | 30 | `0.293 / 0.379 / 0.432` | `2.516 / 2.737 / 2.845` | 15 | **`43.103 / 44.111 / 44.240`** | **`147.3×`** | `30 / 24 ms` | `PASS` |
| `inventory_aggregation.count_concrete` | 100 | `0.032 / 0.043 / 0.153` | `0.114 / 0.132 / 0.185` | 40 | `0.485 / 0.549 / 0.574` | `15.0×` | `0 / 0 ms` | `PASS` |
| `inventory_aggregation.count_tag_1000` | 100 | `0.246 / 0.264 / 0.278` | `0.491 / 0.516 / 0.538` | 40 | `1.602 / 1.628 / 1.659` | `6.5×` | `0 / 0 ms` | `PASS` |
| `inventory_aggregation.inspect_full` | 30 | `0.252 / 0.290 / 0.520` | `1.106 / 1.336 / 1.523` | 15 | `5.237 / 6.656 / 6.829` | `20.7×` | `1 / 1 ms` | `PASS` |
| `inventory_aggregation.inspect_filtered` | 30 | `0.791 / 0.856 / 2.503` | `3.130 / 3.232 / 4.563` | 15 | **`13.025 / 14.516 / 14.645`** | `16.5×` | `1 / 2 ms` | `PASS` |
| `evidence_generation.held_item` | 30 | `0.153 / 0.284 / 0.347` | `0.258 / 0.298 / 0.411` | 15 | `0.417 / 0.618 / 0.654` | `2.7×` | `0 / 0 ms` | `PASS` |
| `evidence_generation.item_uses` | 30 | `1.268 / 1.336 / 2.731` | `5.876 / 5.943 / 7.362` | 15 | **`17.536 / 17.807 / 19.186`** | `13.8×` | `1 / 1 ms` | `PASS` |
| `evidence_generation.crafting_recipe` | 30 | `0.093 / 0.116 / 0.136` | `0.151 / 0.169 / 0.185` | 15 | `0.402 / 0.424 / 0.427` | `4.3×` | `0 / 0 ms` | `PASS` |
| `evidence_generation.material_shortfall` | 30 | `3.228 / 3.263 / 4.690` | `12.681 / 14.033 / 14.205` | 15 | **`54.269 / 56.261 / 56.369`** | `16.8×` | `2 / 2 ms` | `PASS` |
| `evidence_generation.item_count` (`iron_ingot`) | 30 | `1.690 / 1.713 / 3.081` | `7.324 / 7.496 / 8.704` | 15 | **`27.935 / 29.363 / 29.541`** | `16.5×` | `1 / 1 ms` | `PASS` |
| `evidence_generation.item_count_tag_65` | 20 | `65.594 / 67.107 / 67.431` | `266.501 / 268.095 / 268.185` | 12 | **`1,147.258 / 1,150.500 / 1,151.617`** | **`17.5×`** | `49 / 53 ms` | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_129` | 20 | `65.647 / 67.018 / 67.029` | `266.360 / 267.405 / 267.407` | 12 | **`1,146.729 / 1,152.200 / 1,154.862`** | **`17.5×`** | `50 / 48 ms` | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_256` | 20 | `65.551 / 66.592 / 66.674` | `266.313 / 267.289 / 267.333` | 12 | **`1,145.880 / 1,148.673 / 1,149.666`** | **`17.5×`** | `50 / 46 ms` | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.item_count_tag_1000` | 20 | `65.610 / 66.712 / 66.727` | `266.462 / 267.064 / 267.144` | 12 | **`1,145.079 / 1,149.303 / 1,151.544`** | **`17.5×`** | `50 / 47 ms` | `BASELINE_GAP_OBSERVED` |
| `evidence_generation.chest_contents` | 30 | `0.051 / 0.076 / 0.122` | `0.113 / 0.129 / 0.182` | 15 | `0.070 / 0.136 / 0.178` | `1.4×` | `0 / 0 ms` | `PASS` |
| `serialization_size.gson_bundle` | 30 | `0.067 / 0.381 / 0.410` | `0.066 / 0.375 / 0.396` | 15 | `0.110 / 0.368 / 0.369` | `1.6×` | `0 / 0 ms` | `PASS` |
| `serialization_size.openai_http_loopback` | 20 | `6.961 / 7.080 / 7.128` | `6.922 / 7.017 / 7.045` | 15 | `6.883 / 7.024 / 7.044` | `1.0×` | `0 / 0 ms` | `PASS` |

*(全部 42 项操作与 `pilot` 档详表见 `output/raw/bench/{pilot,small,medium,large}/summary.md` 与 `summary.json`。)*

### 2.2 冷启动原始样本（独立 OS JVM，`N=5`，仅报原值，`P95 = N/A`）

| 关键重操作 | Small 5 次冷启原值 (ms) + GC | Medium 5 次冷启原值 (ms) + GC | Large 5 次冷启原值 (ms) + GC |
|---|---|---|---|
| `index_build` | `[231.668, 234.695, 239.628, 232.956, 217.294]` (`15 GC / 62 ms`) | `[694.367, 751.610, 729.026, 687.704, 688.505]` (`15 GC / 140 ms`) | `[1639.636, 1609.506, 1596.930, 1647.824, 1568.376]` (`42 GC / 333 ms`, `4.13%`) |
| `reload_index` | `[137.149, 141.963, 143.559, 139.282, 148.191]` (`4 GC / 24 ms`) | `[586.496, 569.913, 853.440, 676.069, 598.419]` (`5 GC / 76 ms`) | `[1240.780, 1378.964, 1278.017, 1256.381, 1362.128]` (`9 GC / 141 ms`) |
| `inventory_aggregation.ingest_containers` | `[21.449, 21.417, 21.669, 20.582, 20.927]` (`0 GC`) | `[30.863, 30.883, 29.733, 29.885, 30.448]` (`0 GC`) | `[84.482, 81.707, 82.910, 89.586, 85.087]` (`0 GC`) |
| `evidence_generation.item_count_tag_1000` | `[61.356, 61.507, 74.328, 64.009, 60.957]` (`1 GC / 4 ms`) | `[267.066, 261.726, 265.570, 279.836, 262.053]` (`5 GC / 21 ms`) | `[1048.782, 1076.172, 1073.235, 1042.440, 1108.775]` (`15 GC / 22 ms`) |
| `material_shortfall.tag_1000` | `[34.879, 34.706, 35.444, 33.023, 34.102]` (`0 GC`) | `[77.405, 75.784, 83.079, 78.140, 77.615]` (`1 GC / 3 ms`) | `[275.426, 297.041, 280.567, 278.768, 274.460]` (`1 GC / 2 ms`) |
| `item_lookup.exact_id` | `[4.515, 4.586, 4.554, 4.342, 4.420]` (`0 GC`) | `[9.588, 9.637, 9.725, 11.200, 9.457]` (`0 GC`) | `[17.999, 20.961, 17.151, 17.005, 17.732]` (`0 GC`) |
| `item_uses.t1000_item_000` | `[12.193, 12.590, 12.422, 12.790, 11.934]` (`0 GC`) | `[16.108, 16.809, 16.769, 17.572, 18.495]` (`0 GC`) | `[43.522, 28.906, 31.538, 31.682, 28.818]` (`1 GC / 13 ms`) |
| `serialization_size.openai_http_loopback` | `[71.700, 74.682, 68.456, 70.572, 70.902]` (`0 GC`) | `[71.410, 71.634, 73.827, 77.176, 68.908]` (`0 GC`) | `[67.640, 67.051, 67.342, 68.471, 69.464]` (`0 GC`) |

### 2.3 序列化体积、防泄漏与零模型调用护栏实测

| 档位 | `KnowledgeEvidenceBundle` 最大 GSON 体积 (B) | 出站 OpenAI HTTP 请求最大体积 (B，6 类问题) | 上限占比 (`65,536 B`) | 隐藏任务/未开战利品泄漏 | 普通事件模型调用 (`http_hits`) |
|---|---:|---:|---:|---:|---:|
| `pilot` | `8,163` (`ITEM_COUNT`) | `9,389` (`MATERIAL_SHORTFALL`) | `14.3%` | `0` | `0`（5 冷 + 1 热） |
| `small` | `8,504` (`ITEM_COUNT`) | `9,389` (`MATERIAL_SHORTFALL`) | `14.3%` | `0` | `0`（5 冷 + 1 热） |
| `medium` | `8,505` (`ITEM_COUNT`) | `9,389` (`MATERIAL_SHORTFALL`) | `14.3%` | `0` | `0`（5 冷 + 1 热） |
| `large` | `8,702` (`ITEM_COUNT`) | `9,389` (`MATERIAL_SHORTFALL`) | `14.3%` | `0` | `0`（5 冷 + 1 热） |

---

## 3. 独立 22-Mod 真实 NeoForge `1.21.1` GameTest 实测（`output/game/`）

在独立克隆目录 `scratch/game_repo`（`30363f3`，`mod/src/main/**` 零修改）加载 22 个真实 Mod（`2,749` 物品 / `708` 标签 / `4,947` 配方：`2,867` SUPPORTED / `31` PARTIAL / `2,049` UNSUPPORTED）：

| 测量项 | 样本数 | 实测结果（`N=3` 仅报原值；`N >= 15` 报汇总） | 关键发现 |
|---|---:|---|---|
| 未修改基线 `captureDurationMs` | `N=3` | `[224, 207, 205]` ms（`P95 = N/A`） | 同步运行于 `Server thread` |
| 未修改基线 `indexBuildDurationMs` | `N=3` | `[130, 66, 69]` ms（`P95 = N/A`） | 存在 `2.0×` 单次波动，印证历史单次值不可作基线 |
| 未修改基线 `sampleThreeQueryTotalMicros` | `N=3` | `[34,015, 46,322, 30,748]` µs（`30.7–46.3 ms`） | 单次波动达 `1.5×` |
| 探针 2a：`captureOnServerThread`（主线程采集） | `first N=3` / `warm N=15` | 首轮 `[196.160, 219.014, 208.097]` ms；预热 min `178.690` / **P50 `188.405`** / **P95 `203.415`** / max `208.784` ms | 每次无 GC 采集（`N=12`）在 `Server thread` 分配 **`176.00–177.95 MiB`** 瞬态堆；子阶段分解（`N=15`）：物品+标签 `22.170 ms` (`11.9%`)、资源来源扫描 `26.847 ms` (`14.4%`)、**配方提取 `extractRecipeRecord` `135.625 ms` (`72.6%`)** |
| 探针 2a：`updateFromCaptureAsync`（后台构建） | `submit N=18` / `warm N=15` | 主线程提交 P50 `270.16` µs（P95 `322.68` µs）；后台构建墙钟 **P50 `70.352`** / **P95 `81.943`** ms（内部 `lastBuildDurationMs` P50 `57` / P95 `65.3` ms，无 GC 堆增量 `52.79–53.12 MiB`，`N=15`） | 确在守护线程 `aria-knowledge-indexer` 上异步执行（`18/18`） |
| 探针 2b：真实数据包重载卡顿与**旧结果窗口**（加载 `shield` 铜覆盖） | `N=3` | `reloadResources` 总耗时 `[1286.080, 1231.675, 1215.069]` ms；`TagsUpdatedEvent` 阻塞 `[214.608, 223.923, 209.292]` ms（Aria 占比 `~16–17%`，`OnDatapackSync` 成功去重 `1` 次）；**旧结果窗口**：派发至切换 `[106.311, 81.353, 85.137]` ms，**`reloadResources.join()` 返回后仍残留 `[88.038, 66.599, 69.152]` ms**（`8–9` 次轮询均读到旧铁盾） | `6/6` 加载与卸载重载均实证存在旧结果窗口（卸载窗口 `[82.056, 79.294, 80.851]` ms，返回后残留 `[68.277, 65.570, 69.076]` ms） |
| 探针 2c：切档清理与失效 | `N=3` / `warm N=60` | `onSessionEnded`（66 容器）`[18.92, 21.12, 17.15]` µs；64 容器预热 `N=60` P50 `10.365` / P95 `15.735` µs；`invalidate` `[17.14, 14.51, 15.54]` µs | `3/3` 验证 `VERIFIED_CURRENT -> HISTORICAL_OBSERVATION` 降级、Save A↔B 零串档、`invalidate` 后立即返回 `UNKNOWN` 零旧配方 |
| 探针 2d：普通游戏事件零模型调用 | `N=3` | 真实开关箱、`BreakEvent`、`FOLLOW`/`STAY`、真实重载、25 server ticks 后 `http_hits = 0`（`3/3`）；显式 `sendMessage` 正对照 `http_hits = 1`（`3/3`） | 静态审查 + 纯 Java 基准 + 真实 GameTest 三层闭环验证为 `0` |

---

## 4. 优先排序的三大真实瓶颈与源码/实测证据（含基线功能缺口）

### 瓶颈 #1（最高优先级 — 查询路径灾难性退化 + 正确性截断）：标签计数与缺口查询中的 `O(K × C × S)` 全量容器重复扫描
- **源码证据**：
  - `DefaultTurnEvidenceProvider.java:269, 468, 859-884`：`resolveItemCount("#tag")` 最多取 `64` 个成员后，在 `attachContainersForItems` 中对**每个成员逐一调用** `inventoryPort.inspectInventory(session, ctx, itemId, ...)` 直至凑满 4 个容器。
  - `SaveScopedInventoryService.java:233-267, 564-625, 868-910`：每次 `inspectInventory` 都会复制全部容器、对所有容器的全部堆叠调用 `accumulateVariants(view, null)`，并按堆叠执行 `TOKEN_SPLIT_RE` 正则分词（`large` 单次 `inspect_filtered = 13.025 ms`，是 `inspect_full = 5.237 ms` 的 `2.5×`）。
- **实测证据**：
  - `evidence_generation.item_count_tag_{65,129,256,1000}` 随堆叠线性放大 **`17.5×`**：Small `65.6 ms` → Medium `266.4 ms` → Large **`1,145.1–1,147.3 ms` P50（P95 `1,148.7–1,152.2 ms`）**，单次玩家提问耗时超过 **1.15 秒**（且 12 次迭代触发 `49–50` 次 Young GC）。
  - `material_shortfall.tag_{65..1000}` 在 Large 达到 **`224.6–228.6 ms` P50（P95 `228.2–231.9 ms`）**。
  - 叠加正确性缺口：尽管耗时 1.15 秒，基线仍因 `resolveTagMembers(..., 64)` 与 `HARD_MAX_TAG_MEMBERS = 128` 截断尾部成员，对 65/129/256/1000 成员标签全部误报 `carried=0, missing=4`（真实值 `carried=5, missing=0`）。

### 瓶颈 #2（主线程卡顿 + 重载旧结果窗口 + 索引构建堆分配）：`Server thread` 同步采集与后台全量标签展开构建
- **2a — 真实 Minecraft 主线程采集卡顿（`RuntimeRegistryAndRecipeCapture.java:83-174, 516-664, 1061-1116`）**：
  - 在 22-Mod 真实 `GameTestServer` 上，`captureOnServerThread` 同步阻塞 `Server thread` 达 **P50 `188.405 ms` / P95 `203.415 ms`**（已达单个 `50 ms` Minecraft tick 的 **`3.7×–4.1×`**），每次无 GC 采集在主线程分配 **`176.00–177.95 MiB`** 瞬态堆；其中 **`72.6%`（`135.625 ms`）** 耗在 `extractRecipeRecord`（逐配方未缓存反射探测 + Codec/组件摘要）。真实 200–400 Mod 大包下的实际主线程耗时保留为**待测项**。
- **2b — 后台索引构建/重载耗时与旧结果窗口（`LocalModpackKnowledgeService.java:593-610, 639` + `McRegistrationHooks.java:370-380`）**：
  - `buildSnapshot` 在 `L599-602` 将每个标签原料的所有成员**预先笛卡尔展开**写入 `inputItemToRecipeIds` 并经 `freezeSetMap` 二次拷贝——尽管查询侧 `addUsagesForItemId:963-975` 已通过 `itemToTags -> inputTagToRecipeIds` 查询标签用途，造成显著冗余构建与堆压力。
  - 实测 Large（`30k` 物品 / `60k` 配方 / `100` 个千成员标签配方）：`index_build` 冷启中位 **`1,609.5 ms`**（原值 `1,568.4–1,647.8 ms`）、预热 **P50 `1,200.8 ms` / P95 `1,237.3 ms`**（GC 占墙钟 `4.24%`，`510 ms / 12,018.4 ms`）；`reload_index` 冷启中位 **`1,278.0 ms`**、预热 **P50 `1,221.2 ms` / P95 `1,238.7 ms`**；冷启堆峰值 **`989.1 MiB`**。
  - 因 `AsyncIndexingKnowledgePort` 派发异步重建前未调用 `invalidate()`，真实 22-Mod 重载实测确认 `6/6` 次均出现 **`79.3–106.3 ms` 旧结果窗口**（`reloadResources.join()` 返回后仍残留 **`65.6–88.0 ms`**）；在 Large 级重载构建（`~1.22–1.38 s`）下，该窗口将放大至秒级。

### 瓶颈 #3（高频精确查询退化 + 二次方容器写入）：精确 ID 命名空间分词扇出与 `O(C²)` 容器重叠扫描
- **3a — 精确物品 ID 缺失快速路径（`LocalModpackKnowledgeService.java:772-832, 856-862, 922-929`）**：
  - 即使查询精确 `namespace:path`（如 `minecraft:iron_ingot`），`findMatchingItems` 仍无条件按 `queryTokens` 拆分命名空间与公共词，从 `tokenToItemIds` 拉取数千候选物品逐一执行 `KnowledgeTextNormalizer.scoreItemMatch` 正则归一化并排序，并级联拖慢 `findRecipes` 与 `findItemUses`。
  - 实测：`item_lookup.exact_id` 从 Small `0.589 ms` 退化 **`12.3×`** 至 Large **`7.263 ms` P50 / `9.265 ms` P95**（而具备快速路径的 `#bench:tag_1000` 仅 `0.034 ms`）；`item_uses.t1000_item_000` 达 **`13.423 ms` P50**，`evidence_generation.item_uses` 达 **`17.536 ms` P50**。
- **3b — `O(C²)` 容器入库重叠扫描（`InventoryScopeStore.java:38-40, 218-228` + `InventoryContainerSanitizer.java:208-244`）**：
  - 每次 `recordObservation` 在锁内遍历作用域全部已存容器并做双正则坐标匹配（512 容器约 `130,816` 次重叠判断）。
  - 实测：`inventory_aggregation.ingest_containers` 观测数仅增 `13.6×`（`40 -> 544`），预热 P50 却暴涨 **`147.3×`**（`0.293 ms` → `2.516 ms` → **`43.103 ms` P50 / `44.111 ms` P95**）。

### 基线 `30363f3` 显式暴露的功能正确性缺口（`BASELINE_GAP_OBSERVED`）
以下 5 项在 `pilot / small / medium / large` 四档均一致复现并被显式记录（未掩盖，供 J3.1 对照验证修复）：
1. `LocalModpackKnowledgeService.resolveTagMembers` 截断 129/256/1000 成员标签至 `128`（`HARD_MAX_TAG_MEMBERS=128`）。
2. `DefaultTurnEvidenceProvider.resolveItemCount("#bench:tag_{65,129,256,1000}")` 因 64 截断漏计尾部随身物品（实得 `carried=0`，真值 `5`）。
3. `DefaultTurnEvidenceProvider.computeAndAttachShortfalls` 对 `bench:recipe_tag_{65,129,256,1000}` 漏计尾部随身物品（实得 `carried=0, missing=4`，真值 `carried=5, missing=0`）。
4. `bench:recipe_overlap_alloy`（`2x iron_ingot` + `3x #bench:overlap_ingots`，随身仅 `3x iron_ingot`）独立槽位计算重复消耗同一份铁锭，误报合计缺失 `0`（真值组合缺失 `2`）。
5. 真实 22-Mod 重载后存在 `65.6–88.0 ms` 旧配方结果窗口（见 §3）。

### 明确保留的待测项（严禁以静态估算填充）
- **真实 200–400 Mod 大型整合包实机表现**：主线程采集耗时、`/reload` 卡顿、Spark MSPT、真实模组自定义配方反射开销及堆峰值（待在干净隔离实例按 [`output/game/real_modpack_steps.md`](file:///home/wangziyi_google_com/H-Benchmark/output/game/real_modpack_steps.md) 实测）。
- **Windows / 桌面客户端 GUI 与中文输入法**：OpenGL 渲染帧时间、对话/设置界面与中文 IME（无头 Linux 容器无 `DISPLAY`）。
- **AE2 / Refined Storage / KubeJS / FTB Quests 实装运行时**：22-Mod GameTest 未加载这些 Mod JAR。
- **真实外部云端模型端到端延迟与回答质量**：本轮严守零付费 API 调用与零外网请求。

---

## 5. 输出上限、实测波动范围与建议阈值（三者严格分列）

### 5.1 硬性输出上限与协议护栏（Hard Caps — 不可突破）

| 护栏项 | 硬性上限（基线 `30363f3` 源码定义） | 本轮实测最大值 | 安全余量 |
|---|---|---|---|
| 出站 OpenAI HTTP 请求体积 | `<= 65,536 B`（`OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES`） | 合成 S/M/L：`9,389 B`；22-Mod GameTest：`13,584 B` | 占用 `14.3%` / `20.7%` |
| `knowledge_evidence` 预算上限 | `<= 18,432 B`（超限自动降级 `compact`/`minimal`） | 合成 `KnowledgeEvidenceBundle` GSON 最大 `8,702 B` | 占用 `47.2%` |
| 证据束列表硬上限 | `matchedItems<=8`, `recipes<=8`, `usages<=10`, `shortfalls<=16`, `itemCounts<=12`, `containers<=4`, `publicProgression<=6` | 4 档全量满足，无全量转储 | `100%` 合规 |
| 单作用域容器缓存上限 | `<= 512` 容器 / 作用域（`InventoryScopeStore.MAX_CONTAINERS_PER_SCOPE`），单容器 `<= 512` 堆叠 | Large `512` 唯一容器稳态验证 | 触发有序淘汰 |
| 隐私与防泄密护栏 | `0` 隐藏任务/未开战利品/API Key 泄漏 | 4 档合成 + GameTest 全部 **`0`** | 零容忍硬门禁 |
| 普通游戏事件模型调用 | **`0`**（严禁主动/定时/事件触发模型推理） | 静态审查 + 24 个纯 Java JVM + 3 次 GameTest 全部 **`0`** | 零容忍硬门禁 |

### 5.2 实测波动范围（Observed Baseline Spread — 仅来自实测原始样本）

| 维度 / 代表操作 | 实测离散度（Min..Max / IQR / P95÷P50） | 波动归因（基于实测 GC 与样本追踪） |
|---|---|---|
| Large `index_build`（预热 `N=10`） | `1,165.4..1,256.1 ms`，IQR `25.80 ms`（`2.1%`），`P95/P50 = 1.03×` | 极稳；GC 占墙钟 `4.24%`（`49` 次 / `510 ms`）；冷启 `N=5` 范围 `1,568.4..1,647.8 ms`（`±2.5%`） |
| Large `reload_index`（预热 `N=10`） | `1,196.4..1,241.0 ms`，IQR `17.58 ms`（`1.4%`），`P95/P50 = 1.01×` | 稳态紧凑；冷启 `N=5` `1,240.8..1,379.0 ms`（`+11.1%` 尖峰对应 `9 GC / 141 ms`） |
| Large `item_count_tag_1000`（预热 `N=12`） | `1,142.3..1,151.5 ms`，IQR `2.25 ms`（`0.2%`），`P95/P50 = 1.004×` | 确定性 CPU 扫描瓶颈，几乎无噪声 |
| Large `item_lookup.exact_id`（预热 `N=40`） | `6.81..11.29 ms`，IQR `0.71 ms`（`9.8%`），`P95/P50 = 1.28×` | `max=11.29 ms` 由 `2` 次 Young GC（`6 ms`）引起 |
| 亚毫秒微操作（`display_name`, `tag_65/129`, `find_recipes.shield`） | P50 `0.004..0.034 ms`，个别 `max/P50` 达 `8×–37×`（但绝对值仍 `< 0.25 ms`） | 绝对值仅几十至两百微秒，属 OS 线程调度与 JVM C2 编译微抖动 |
| 22-Mod GameTest `captureOnServerThread`（预热 `N=15`） | `178.69..208.78 ms`（`P95/P50 = 1.08×`） | 标星尖峰均与 `4–12 ms` G1 Young GC 精确对应；未修改基线单次 `indexBuildDurationMs` 波动达 `2.0×`（`66..130 ms`） |

### 5.3 建议回归阈值与后续优化目标（Recommended Thresholds — 与上限、实测分开）

> **说明**：以下分为 **(A) 提交回归门禁（用于 J3.1 等正确性提交，防止性能倒退）** 与 **(B) 性能优化目标（用于后续专项优化里程碑）**，均仅在同环境、同输入、同测法下生效。

| 类别 | 指标 | (A) J3.1 回归防退化门禁（相对 `30363f3` 同环境实测） | (B) 后续性能优化建议目标（非当前基线值） |
|---|---|---|---|
| **功能与安全硬门禁** | 正确性 / 隐私 / 零调用 / 体积 | 0 新失败、`0` 泄漏、`0` 普通事件调用、`<= 65,536 B`；且 J3.1 应将 5 项 `BASELINE_GAP_OBSERVED` 转为 `PASS` | 同左（永久不变） |
| **大包索引与重载** | Large `index_build` / `reload_index` 预热 P95 | 无算法优化提交时不超过基线 `+15%`（约 `<= 1,425 ms`）；若移除标签冗余展开则预期显著下降 | `<= 500 ms`（后台）且主线程采集降到 `< 50 ms` 或分片离线化 |
| **常规单物品/配方查询** | Large `item_lookup.exact_id` / `find_recipes` / `item_uses` 预热 P95 | 不超过基线 `max(+15%, +2 ms)`（`exact_id <= 11.3 ms`，`item_uses <= 16 ms`） | 增加精确 ID 快速路径后：`exact_id < 1 ms`，`item_uses < 5 ms` |
| **容器聚合与写入** | Large `ingest_containers` / `count_concrete` 预热 P95 | 不超过基线 `max(+15%, +2 ms)`（`ingest <= 50.7 ms`） | 坐标索引替代 `O(C²)` 后：`544` 观测 `< 5 ms` |
| **标签统计与缺口（修复后观察项）** | Large `item_count_tag_{65..1000}` / `material_shortfall.tag_{65..1000}` | **注意**：若 J3.1 放开 64/128 成员截断但保留 `attachContainersForItems` 循环，耗时可能上升——必须在对照报告中显式检查此项，严禁放大至数秒级；目标是不高于基线或改为单次容器扫描 | 改为单次容器/堆叠扫描后：Large `item_count_tag_1000` `< 50 ms`、`material_shortfall.tag_1000` `< 50 ms` |
| **真实 22-Mod GameTest** | `captureOnServerThread` P50 / 重载旧结果窗口 | `captureOnServerThread`（`N=15`）不超过 `+15%`（`<= 217 ms`）；若 J3.1 修复旧结果窗口，需观测 `reloadResources.join()` 返回后旧配方轮询降为 `0`（或显式返回 `reloading / UNKNOWN`） | 22-Mod 主线程采集 `< 50 ms`（单 tick 预算内） |

---

## 6. 一键复跑说明

所有命令均在隔离目录执行，不触碰 `/home/wangziyi_google_com/aria`、不读取 `.env`、不发起外部网络请求：

```bash
# 1. 无 Java/JAR/Gradle 依赖的基准框架自检（7/7 校验组）
env -i PATH="/usr/bin:/bin" /home/wangziyi_google_com/H-Benchmark/output/bench/run_bench.sh --self-test

# 2. 复现全部 4 档确定性合成夹具并校验 SHA-256（纯 Python 3 stdlib）
python3 /home/wangziyi_google_com/H-Benchmark/output/datasets/generate_datasets.py \
  --tier all --out-dir /home/wangziyi_google_com/H-Benchmark/scratch/repro_datasets

# 3. 复跑纯 Java 基准（以 large 为例；替换 small / medium / pilot 同理）
/home/wangziyi_google_com/H-Benchmark/output/bench/run_bench.sh \
  --tier large \
  --jar /home/wangziyi_google_com/H-Benchmark/scratch/repo/mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar \
  --commit 30363f3fce92d64a106391eed2f660282293e095 \
  --fixture /home/wangziyi_google_com/H-Benchmark/output/datasets/large.json.gz \
  --out-dir /home/wangziyi_google_com/H-Benchmark/scratch/repro_bench/large \
  --jvm-args "-Xms512m -Xmx2g -XX:+UseG1GC"

# 4. 复跑独立 22-Mod NeoForge GameTest（在 scratch/game_repo 内）
cd /home/wangziyi_google_com/H-Benchmark/scratch/game_repo/mod && \
env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 \
  ./gradlew runGameTestServer --no-daemon

# 5. 复跑独立全量审计（9 大维度 + 7,908 项统计重算）
python3 -B /home/wangziyi_google_com/H-Benchmark/output/checks/audit_benchmark.py \
  --mode full --root /home/wangziyi_google_com/H-Benchmark \
  --json-out /home/wangziyi_google_com/H-Benchmark/scratch/repro_audit.json \
  --md-out /home/wangziyi_google_com/H-Benchmark/scratch/repro_audit.md
```

真实 200–400 Mod 大型整合包干净实例实机步骤见 [`output/game/real_modpack_steps.md`](file:///home/wangziyi_google_com/H-Benchmark/output/game/real_modpack_steps.md)。

---

## 7. J3.1 同环境 / 同输入 / 同测法对照方法

**严禁跨机器、跨 JVM 参数、跨夹具或跨测法直接比较两个提交的数字。** 对照基线 `30363f3` 与 J3.1（例如已合入 `main` 的提交 `99b617d` 或任意候选提交 `<J3_1_SHA>`）时，严格按以下步骤执行：

1. **隔离检出与构建候选提交（不碰基线与主工作树）**：
   ```bash
   git clone --no-hardlinks /home/wangziyi_google_com/aria /home/wangziyi_google_com/H-Benchmark/scratch/repo_j3_1
   git -C /home/wangziyi_google_com/H-Benchmark/scratch/repo_j3_1 checkout --detach <J3_1_SHA>
   cd /home/wangziyi_google_com/H-Benchmark/scratch/repo_j3_1/mod
   env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 ./gradlew verifyJavaToolchain jar --no-daemon
   ```
2. **使用完全相同的夹具、JVM 参数与空载主机顺序执行（推荐 A-B 交替顺序排除温控漂移）**：
   ```bash
   for tier in small medium large; do
     /home/wangziyi_google_com/H-Benchmark/output/bench/run_bench.sh \
       --tier "$tier" \
       --jar /home/wangziyi_google_com/H-Benchmark/scratch/repo_j3_1/mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar \
       --commit <J3_1_SHA> \
       --fixture "/home/wangziyi_google_com/H-Benchmark/output/datasets/${tier}.json.gz" \
       --out-dir "/home/wangziyi_google_com/H-Benchmark/scratch/j3_1_results/${tier}" \
       --jvm-args "-Xms512m -Xmx2g -XX:+UseG1GC"
   done
   ```
   *(若 J3.1 改变了某些公开记录构造器或方法签名导致 `AriaPerfBenchmark.java` 编译不兼容，须在隔离副本中先记录 API 变更并保持两提交共用完全相同的基准适配层，再重跑基线与候选，严禁拿旧脚本结果去对比改过测法的新结果。)*
3. **运行严格可比性门禁对比（`--strict-compare`）**：
   ```bash
   for tier in small medium large; do
     /home/wangziyi_google_com/H-Benchmark/output/bench/run_bench.sh \
       --compare \
       "/home/wangziyi_google_com/H-Benchmark/output/bench/results/${tier}" \
       "/home/wangziyi_google_com/H-Benchmark/scratch/j3_1_results/${tier}" \
       --strict-compare \
       --out "/home/wangziyi_google_com/H-Benchmark/scratch/j3_1_compare_${tier}.md"
   done
   ```
   `--strict-compare` 会强制校验 `tier`、`fixture_sha256`、`configured_jvm_args`、`java_runtime_version` 与 `cpu_model` 完全一致（任一不符直接非零退出），并自动输出：
   - 正确性状态跃迁表（重点核验 `tag_65/129/256/1000`、`resolveTagMembers`、`overlap_alloy` 是否由 `BASELINE_GAP_OBSERVED -> PASS`）；
   - 全部 42 项操作的冷启动原值对照与预热 P50 / P95 / Max 绝对差值与百分比变化；
   - GC 次数/耗时、出站载荷体积（`<= 65,536 B`）及 `zero_model_calls_guard`（`http_hits == 0`）对照。
4. **22-Mod 真实 GameTest 对照**：将相同的 `output/game/HBenchmarkPerfProbeGameTests.java` 放入隔离的 `scratch/repo_j3_1/mod/src/gametest/...`（零生产代码修改），拷贝同一批 15 个测试 Mod JAR 到 `scratch/repo_j3_1/mod/.gametest_mods/`，连续运行 3 次 `runGameTestServer --no-daemon`，逐项对比 `captureOnServerThread`、`updateFromCaptureAsync`、`reloadResources` 阻塞及**旧结果窗口持续时间**。
