# Aria Team H — Wave 2 独立审校与终验记录 (`reports/h-benchmark/REVIEW.md`)

- **审查范围**：Aria Team H Wave 2（`main` 基线重测 + 6 项数据驱动性能优化 + 1 项独立正确性修复 + Step 3 确定性工作量计数回归测试 + 合并最新 `origin/main` 后终验）
- **独立审查角色**：`qa-reviewer`（全程未修改任何 `mod/src/main/**` 生产文件）
- **工作分支**：`h-benchmark/main-baseline-optimization`
- **基线与合并锚点**：
  - Wave 2 实测基线起点：`50ca4915a064ae6b47c52970953cfa0ef8d6304c`
  - 已合并最新 `origin/main`：`3fce5815e87a38e6b6eb3b750aea6d2ca01c7c22`（合并提交 `2d5e74da`，无 rebase，**`0` 冲突**）
- **最终审校结论**：**APPROVED / PASS**（自动化基准与交付物审计 **`9/9 PASS`（`0 FAIL, 0 WARN`）**；规则/边界/JAR 审计 **`4/4 PASS`**；Step 3 独立克隆回退验证 **`7/7 VERIFIED`**；另向主编标出 [`HANDOFF.md`](HANDOFF.md) §3.2 若干引用中间步骤数字的精度同步项，见 §6）

---

## 1. 范围边界、`GameEventCapture.java` 守则、提交顺序与产物 JAR 审计

基于纯 Python 3 规则检查脚本（内置正/反自检全通过）与 `git` / `javap -v` 对**合并后净差异（`origin/main..HEAD --no-merges`）**及**合并前提交链（`50ca4915..071f116b`）**双向独立核验，全部 **`4/4 PASS`**（`0` 违规）：

| 审计维度 | 结论 | 独立实测证据 |
|---|---|---|
| 1. 文件归属与卫生 (`ownership_boundaries`) | **PASS** | 相对 `origin/main`（`3fce5815`）净变更 `283` 项（含 `raw/` 归档），其中生产代码严格限定在 **`13` 个 owned 文件**；`ModpackKnowledgePort.java` 变更 **`0` 行**；`planning/**`、`runtime/**`、`providers/**`、`memory/**`、`bridge/**`、`client/**`、`protocol/**`、`AriaCompanionEntity`、`AriaWorldData`、`McRegistrationHooks`、`SnapshotCapture`、`GenericObjectPerceptionCapture`、`ExplorationObservationRecorder`、`InstalledModCatalogService`、`mod/build.gradle`、根目录 `STATUS.md` 均 **`0` 修改**；`reports/gametest/**`、`reports/a-planning/run/**`、`mod/.gametest_mods/` 均 **`0` 提交**；主工作区及其他并行会话工作区零写入。 |
| 2. `GameEventCapture.java` 严格规则 (`game_event_capture_rules`) | **PASS** | 相对 `origin/main`（`3fce5815`）与 `50ca4915` 均为 **`0` 行 `import` 修改或重排**（`63/63` 条 `import` 顺序逐行一致）；仅修改允许的知识采集相关方法与 `onServerTickPost`（`captureAndDispatchKnowledge`、`onDatapackSync`、`onServerStarted`、`onServerTickPost`、`recaptureKnowledgeAsync`）并新增 5 个 `private` 状态字段与 3 个 `private` 辅助方法；与 Team G PR #16 合并零冲突。 |
| 3. 提交顺序纪律 (`commit_history_order`) | **PASS** | `#1 a8563c12`（[`main-50ca491-baseline.md`](main-50ca491-baseline.md) + 原始基线数据）严格先于首个触碰 `mod/src/main/**` 的提交 `#2 92e2e80a`（`P0a`）；随后依次为 `#3 3d65b399`（`P0b`）、`#4 fdd9d6cc`（`P1`）、`#5 4eb345bf`（`P2a`）、`#6 86eaee73`（`P2b`）、`#7 43508fb1`（`P2c`）、`#8 ca394b53`（独立正确性修复 Gap 4b）、`#9 071f116b`（Step 3 计数测试与文档）、`#10 2d5e74da`（合并 `origin/main`）。 |
| 4. 产物 JAR 字节码与包隔离 (`jar_audit`) | **PASS** | 审计合并后 `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`（SHA-256 `efd451839e42c4c293f2a509ad52d12d8362039cddc2b51cd3ab096712b91056`）：**`436/436`** 个 `.class` 文件头与 `javap -v` 均为 Java 21（`major=65`）；**`409/409`** 个 common 类中 **`0` 处** `client` 引用；**`0`** 个测试/GameTest/基准类；**`0`** 个第三方 Mod JAR 或凭据泄漏。 |

---

## 2. 独立基准与交付物 9 维审计（`audit_benchmark.py --wave 2 --mode full`）

执行命令：`python3 reports/h-benchmark/checks/audit_benchmark.py --wave 2 --mode full --root reports/h-benchmark`
结果：**`PASS`（`PASS=9, WARN=0, FAIL=0`）**

| 审计维度 | 结论 | 核心核验证据 |
|---|---|---|
| 1. `timing_boundaries` | **PASS** | `AriaPerfBenchmark.java` 使用 `System.nanoTime()`，计时封装内无夹具读取 I/O；冷启 `20/20` 独立 OS PID；`run_bench.sh --self-test` 在 `env -i PATH="/usr/bin:/bin"` 环境下 `7/7 PASS`。 |
| 2. `stats_and_units` | **PASS** | 独立重算 `main-50ca491` 全部 4 档合成 JSON/CSV、3 轮 22-Mod GameTest 嵌套序列及 `main-50ca491-baseline.md` 全量表（含 GameTest 4 位小数半 ULP 容差 `5.1e-5 ms`），`0` 偏差。 |
| 3. `low_n_discipline` | **PASS** | 所有低样本（`N < 10`，含冷启 `N=5` 与 `/reload` `N=3`）均保留完整原值数组且 `p95 = null` / `N/A`，`0` 例伪造 P95。 |
| 4. `cold_warm_and_gc` | **PASS** | 冷/热进程严格分离；记录逐样本 GC 增量及 GC 稳定常驻堆（`retained_heap`，`3× System.gc()` 前后差值）。 |
| 5. `sample_comparability` | **PASS** | 锁定基线提交 `50ca4915a064ae6b47c52970953cfa0ef8d6304c`、基线 JAR SHA-256 `fd81aced0d8d...`、固定 JVM 参数 `-Xms512m -Xmx2g -XX:+UseG1GC`；[`raw/main-50ca491/INDEX.json`](raw/main-50ca491/INDEX.json) **`46/46`** 文件（`10,040,241` 字节）逐字节 SHA-256 校验通过。 |
| 6. `correctness_before_timing` | **PASS** | 覆盖全部 `34` 项 Wave-2 必测问题/缺口/规划操作与 `496` 条基线操作记录；验证 `50ca491` 已修缺口（`tag_65/129/256/1000`、`overlap_alloy`）全通过且 `0` 隐藏任务词元泄漏。 |
| 7. `zero_model_calls` | **PASS** | 静态源码审计（[`checks/static_code_audit.md`](checks/static_code_audit.md)）+ 全部合成冷/热 JVM `http_hits == 0` + 全部 22-Mod GameTest 探针运行 `httpHitsOnOrdinaryGameEvents == 0`（显式提问正对照 `1`）。 |
| 8. `no_static_estimates` | **PASS** | 全量扫描 `reports/h-benchmark/` 下全部 Markdown 报告：`0` 占位符、`0` 静态估算替代实测、`0` 低样本伪造 P95。 |
| 9. `deliverable_hygiene` | **PASS** | 全量扫描 `reports/h-benchmark/` 全部产物：`0` 凭据/API Key、`0` 第三方 Mod JAR、`0` 绝对本地路径或游戏存档残留。 |

---

## 3. 结果等价性与实测性能核验（严格区分 22-Mod 实机与合成数据）

### 3.1 22-Mod 真实 NeoForge `1.21.1` GameTestServer（`raw/opt_commits/06_p2c_evidence_provider_dedup/`）

- **结果完全一致**：`output_identity` 在 `01_p0a`（`30/30`）、`02_p0b`（`37/37`）、`03_p1`（`37/37`）与 `06_p2c`（**`37/37`**）全部 `all_identical = true`（物品 `2,749`、标签 `709`、配方 `4,947` 及所有问题答案完全一致）；全部 `3×` 轮 `httpHitsOnOrdinaryGameEvents == 0`。
- **核心硬目标实测复核（`06_p2c` 3× 合并 vs `50ca491` 3× 基线）**：
  - **全清缓存冷分帧采集**（`N = 220` 切片，预算 `12 ms / 500` 工作单元，`0 GC`）：P50 **`7.027 ms`**、P95 **`13.299 ms`**、Max **`33.432 ms`**（对比 `50ca491` 同步冷采集 P50 `220.157 ms` / P95 `236.367 ms`，单帧 P95 达 `<= 50 ms` 目标且留 `3.76×` 余量）。
  - **暖重复采集**（`N = 30`，`0 GC`）：P50 `54.705 -> 7.256 ms`（`-86.7%`）、P95 `63.616 -> 7.933 ms`（`-87.5%`）、分配 `57.29 -> 3.58 MiB`。
  - **真实 `/reload` Aria 主线程采集**（`N = 3` 原值，`P95 = N/A`，`6/6 < 50 ms`）：数据包加载 **`[41.306, 41.704, 40.416]` ms**（中位数 `41.306 ms`），移除 **`[34.149, 34.253, 38.260]` ms**（中位数 `34.253 ms`）；`TagsUpdatedEvent` 总括号中位数分别降 `-82.45%` 与 `-82.86%`；跨重载不可变包缓存命中 `4,632 / 4,633` 条且 `recipeObjectIdentityChangedAcrossReload == true`。
  - **每轮对话主线程采集**（`N = 90`，`0 GC`）：模组方块 P95 `1.265 -> 1.013 ms`、实体 P95 `0.605 ms`、异步桥 P95 `1.263 ms`（均远 `< 10 ms` 目标）。
  - **稳态每 tick 与事件钩子**（`N = 180`，`0 GC`）：静默空闲 tick P95 **`0.0005 ms`（`0 B` 分配）**、第 20 移动 tick P95 `0.0193 ms`、破坏/拾取/开箱/关箱 P95 `0.027–0.156 ms`（均远 `< 1 ms` 目标）。
  - **后台索引与常驻堆（22-Mod）**：异步索引 P50 `120.122 -> 15.045 ms`（`-87.5%`）、同步构建分配 `100.93 -> 9.67 MiB`（`-90.4%`）、GC 稳定常驻堆 `3.240 -> 1.257 MiB`（`-61.2%`，`N = 9` 原始试次）、`/reload` 后 `INCOMPLETE` 重建窗口 `147.767 -> 24.256 ms`（`join()` 后 `127.888 -> 9.436 ms`）。

### 3.2 合成压力夹具 `small / medium / large`（`raw/opt_commits/06_p2c_evidence_provider_dedup/`，绝不代表真实 Mod 兼容性）

- **结果完全一致与零实质回归**：跨越 `03_p1`、`04_p2a`、`05_p2b`、`06_p2c` 全部 **`21` 份** `compare_*.json`，全部满足 `comparable = true`、`comparability_warnings = []`、`correctness_transitions = 0`，S/M/L **`62/62`** 冷+热操作 `0` 答案差异。在 `06_p2c` `large` 档中 **`0/62`** 项实质回归（`> 0.1 ms` 阈值；`8` 项微秒级 `> 10%` 抖动最大绝对增幅仅 `+0.0906 ms`）。
- **`06_p2c` `large` 档（`30k` 物品 / `60k` 配方 / `544` 容器 / `14,252` 堆叠）精确对照基线 `50ca491`**：
  - 本地证据解析最重项 `evidence_generation.item_uses`：P50 `10.307 -> 0.969 ms`（`10.64×`）、P95 `11.336 -> 1.063 ms`（远 `< 150 ms` 目标，余量 `141×`）；`material_shortfall.tag_1000` P50 `14.223 -> 0.367 ms`（`38.71×`）、P95 `18.029 -> 0.481 ms`。
  - `evidence_generation.item_count_tag_1000`：`8.181 / 8.213 -> 0.128 / 0.185 ms`（`64.04×`）；`evidence_generation.recipe_diagnosis`：`6.087 / 6.977 -> 0.097 / 0.124 ms`（`62.53×`）。
  - `inventory_aggregation.ingest_containers`：`40.261 / 44.653 -> 0.952 / 1.397 ms`（`42.29×`，L/S 倍率 `133.8× -> 5.5×`，`0 GC`）；`inspect_filtered`：`3.905 / 4.039 -> 0.0070 / 0.0189 ms`（`555.54×`）；`inspect_full`：`5.058 / 5.851 -> 0.137 / 0.172 ms`（`36.97×`）。
  - `item_uses.t1000_item_000`：`12.579 / 13.004 -> 0.050 / 0.114 ms`（`253.03×`）；`index_build`：`1,510.66 / 1,529.80 -> 360.83 / 457.77 ms`（`4.19×`，GC `60/559 ms -> 5/62 ms`）；`reload_index`：`1,512.26 / 1,530.75 -> 323.37 / 340.08 ms`（`4.68×`，GC `60/598 ms -> 6/62 ms`）。
  - GC 稳定常驻堆（`retained_heap`，`large` 冷启中位数 `N = 5`）：`41.812 -> 16.904 MiB`（`-59.57%`；`small` `4.861 -> 2.000 MiB`，`medium` `21.314 -> 9.138 MiB`）。
  - 只测不改的规划器下游收益：`planning.prepare_turn_open_ended` `31.860 / 35.082 -> 5.201 / 6.177 ms`（`6.13×`，`0 GC`）；`planning_tool.query_inventory_tag_1000` `8.200 / 8.414 -> 0.201 / 0.254 ms`（`40.88×`，`0 GC`）。

### 3.3 独立正确性修复与 Wave-1 遗留 4 项缺口核查

- **独立提交 `ca394b53`（Gap 4b）**：仅改 owned 文件 `DefaultTurnEvidenceProvider.java`（不改 `ModpackKnowledgePort` 接口），将 `findRecipeById` 在 `requestedGeneration() > publishedGeneration()` 异步重建期间从误报 `VERIFIED_CURRENT` 修正为 `INCOMPLETE (index_rebuilding_pending_gen_<N>)`，配套 3 项确定性门闩测试 `DefaultTurnEvidenceProviderReloadFreshnessTest`。
- **Wave 1 4 项缺口最终状态**：(1) 64 成员截断已于 `50ca491` 修复；(2) 128 成员截断在计数/缺口路径已于 `50ca491` 修复（展示接口保留 128 上限）；(3) 重叠原料双计已于 `50ca491` 通过 Dinic 最大流修复；(4) 重载旧结果窗口——异步重建期已缩短并修补 Gap 4b，主线程派发前窗口（Gap 4a，现压至 `40–48 ms`）因冻结 `ModpackKnowledgePort` 而诚实留档。

---

## 4. Step 3 确定性工作量计数回归测试与 7/7 独立回退必败证明

新增 [`mod/src/test/java/com/aria/companion/perf/`](../../mod/src/test/java/com/aria/companion/perf/) 下 5 个文件（`PerfReflectionSupport` + 4 个测试类 / **8 项 `@Test`**），经正则扫描确认 **`0` 处墙钟断言**（无 `nanoTime`、`currentTimeMillis`、`Instant.now`、`Duration.of`、`assertTimeout`）。

在独立临时克隆（验证完毕已彻底删除）中执行对照及全部 6 项逐一生产代码回退，全部 **`7/7 VERIFIED`**（零编译错误，全部为精确 JUnit `AssertionFailedError`）：

| 验证场景 | 回退范围 | 预期 PASS | 预期 FAIL | 实测结果与精确断言摘录 |
|---|---|---:|---:|---|
| `HEAD_UNREVERTED` | 无（未回退对照） | 8 | 0 | **VERIFIED**：`8/8 PASS` |
| `REVERT_P0b` | 仅回退 `3d65b399`（保留 `P0a` `92e2e80a`） | 1 (`p0a`) | 2 (`p0b*`) | **VERIFIED**：`p0a` PASS；`p0bIncrementalCapture...` 与 `p0bCrossReload...` 均 FAIL（缺失 `startIncrementalCaptureFrom` / `immutablePackCacheStores`） |
| `REVERT_P0a` | 回退 `92e2e80a` + 依赖 `3d65b399` | 0 | 3 | **VERIFIED**：`p0aSinglePassCapture...` FAIL（缺失 `lastCaptureWorkStats`），两项 `p0b*` 同步 FAIL |
| `REVERT_P1` | 仅回退 `fdd9d6cc` | 0 | 2 | **VERIFIED**：`p1IndexBuild...` FAIL（实测 `inputItemToRecipeIds` 膨胀至 **`50001` 条边** `> 5`）；`p1ExactAndTokenItemLookups...` FAIL |
| `REVERT_P2b` | 仅回退 `86eaee73`（保留 `P2a` `4eb345bf`） | 1 (`p2a`) | 1 (`p2b`) | **VERIFIED**：`p2a` PASS；`p2bInvertedIndex...` FAIL（缺失 `lastContainersScannedCount`） |
| `REVERT_P2a` | 回退 `4eb345bf` + 依赖 `86eaee73` | 0 | 2 | **VERIFIED**：`p2aContainerIngestion...` FAIL（缺失 `InventoryScopeStore.resetWorkCountersForTest`），`p2b` 同步 FAIL |
| `REVERT_P2c` | 仅回退 `43508fb1` | 0 | 1 | **VERIFIED**：`p2cShortfallDiagnosis...` FAIL（公共端口实测 `MATERIAL_SHORTFALL: called inspectInventoryForItems() 2 times (expected 1)`） |

---

## 5. 合并 `origin/main`（`3fce5815`）后终验汇总

| 终验门禁 | 实测结果 |
|---|---|
| 工具链 + 全量单测 + 构建 (`verifyJavaToolchain test build --rerun-tasks --no-daemon`) | **PASS** — `564` 单元测试 / `66` 测试类：`563` PASS、`0` FAIL、`0` ERROR、`1` SKIP（Team A 显式 opt-in 联网测试 `DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn`） |
| 22-Mod 真实 NeoForge GameTest (`runGameTestServer --no-daemon`) | **PASS** — **`35/35`** 全通过（耗时 `13.68 s`；已恢复 `reports/gametest` 与 `reports/a-planning/run`） |
| 压测框架无依赖自检 (`env -i PATH="/usr/bin:/bin" reports/h-benchmark/bench/run_bench.sh --self-test`) | **PASS** — **`7/7`** 校验组全通过 |
| 合并后 `pilot` 端到端纯 Java 复跑 | **PASS** — 冷 `62/62` + 热 `62/62` 全通过，`http_hits = 0`，`5/5` 独立冷启 PID |
| 合并后产物 JAR 审计 (`efd451839e...`) | **PASS** — `436/436` Java 21 `major=65`，`409` common 类 `0` client 引用，`0` 测试/基准类，`0` 凭据 |

---

## 6. 审查检出的精度同步项与明确未实测边界

### 6.1 `HANDOFF.md` §3.2 数值同步闭环（已于最终提交前对齐）
独立交叉核对 [`HANDOFF.md`](HANDOFF.md) §3.2 与最终归档 [`raw/opt_commits/06_p2c_evidence_provider_dedup/compare_large.json`](raw/opt_commits/06_p2c_evidence_provider_dedup/compare_large.json)（及 [`synthetic_summary.md`](raw/opt_commits/06_p2c_evidence_provider_dedup/synthetic_summary.md)）初稿时检出 8 处引用中间步 `03_p1`/`05_p2b` 的细微精度差异，**协调者已在最终提交前全部对齐至 `06_p2c` 归档精确值**：
1. `evidence.item_uses`：`0.969 / 1.063 ms`（`10.64×`，原写 `0.96 / 1.06` / `10.7×`）；
2. `inventory_aggregation.ingest_containers`：`0.952 / 1.397 ms`（`42.29×`，L/S `5.5×`，原引 `P2b` `0.861 / 1.418`）；
3. `inventory_aggregation.inspect_filtered`：`0.0070 / 0.0189 ms`（`555.54×`，原引 `P2b` `0.0074 / 0.0308`）；
4. `inventory_aggregation.inspect_full`：`0.137 / 0.172 ms`（`36.97×`，原引 `P2b` `0.130 / 0.156`）；
5. `item_uses.t1000_item_000`：`0.050 / 0.114 ms`（`253.03×`，原引 `P1` `0.048 / 0.075`）；
6. `index_build` / `reload_index`：`360.8 / 457.8 ms`（`4.19×`）与 `323.4 / 340.1 ms`（`4.68×`）（原引 `P1` `326.7 / 361.5` 与 `306.0 / 317.0`）；
7. `planning.prepare_turn_open_ended` P95：`6.18 ms`（原写 `5.91`）；`planning_tool.query_inventory_tag_1000`：`0.201 / 0.254 ms`（`40.88×`，原引 `P2b` `0.123 / 0.158`）；
8. `large` 回归门禁措辞建议写明 **`0/62` 实质（`> 0.1 ms`）回归**（另有 `8` 项微秒级 `> 10%` 噪声抖动，最大增幅 `+0.091 ms`）。

### 6.2 明确未实测项（严禁外推或视作实机已通过）
1. **真实 200–400 Mod 大型整合包实机测试**：本轮未安装、未分发、未实测真实大型整合包；真实大包的 `MultiPackResourceManager` 包扫描、总分帧 tick 数、客户端 FPS/Spark MSPT 与 `/reload` 表现须在干净独立实例按 [`game/real_modpack_steps.md`](game/real_modpack_steps.md) 实测。
2. **桌面客户端 OpenGL GUI 渲染与中文输入法（IME）**：无头 Linux 环境未实测客户端图形界面与输入法。
3. **AE2 / Refined Storage / KubeJS / FTB Quests 实装运行时**：22-Mod GameTest 未加载上述模组（且跨重载不可变包缓存假设第三方脚本/数据包不会在内存中伪装成 `mod:*` 原地篡改自定义 `Recipe<?>` 实例）。
4. **真实付费云端模型端到端延迟与回答质量**：全程 `env -u ARIA_LLM_API_KEY`，零外网模型请求、零付费凭据。

---

## 7. Wave 1 历史基线审校档案说明

Wave 1 原始基线（`30363f3fce92d64a106391eed2f660282293e095`）的全部实测报告、Phase 1 Pilot 闭环（`PILOT-01..04`）、静态代码审计与原始数据继续完整保留于 [`baseline.md`](baseline.md)、[`checks/static_code_audit.md`](checks/static_code_audit.md)、[`checks/pilot_review.md`](checks/pilot_review.md) 与 [`raw/INDEX.json`](raw/INDEX.json) 供历史溯源。

---

## 8. 主审缺陷修复轮复审记录（Lead Review Fix Round Addendum）

- **合并基线**：已无冲突合入最新 `origin/main`（`c998cc1a03e74fc49f5bd06590e69e192029f4d2`，合并提交 `a973cdef`，无 rebase）。
- **修改范围核验**：仅触碰授权的 5 个自有生产文件（`RuntimeRegistryAndRecipeCapture.java`、`GameEventCapture.java`、`InventoryScopeStore.java`、`InventoryContainerSanitizer.java`、`DefaultTurnEvidenceProvider.java`）及 3 个测试文件（新增 `CaptureLeadReviewRegressionTest.java`、更新 `SaveScopedInventoryServiceTest.java` 与 `DefaultTurnEvidenceProviderReloadFreshnessTest.java`），`GameEventCapture.java` 保持 **`0` 行 import 变更**，未触碰任何禁止目录，未新增多 MB `raw/` 归档，未提交 `reports/gametest/` 或 `reports/a-planning/run/`。
- **8 项新增确定性回归测试（`0` 处墙钟断言）全部通过**：
  1. `P1-1a`：`AbstractCookingRecipe.getCookingTime()` 变更（`200 -> 400`）使跨重载不可变包缓存失效并返回 `processingTimeTicks == 400`。
  2. `P1-1b`：`SmithingTransformRecipe` 绝不写入/命中 `IMMUTABLE_PACK_RECIPE_CACHE`，重载后立即反映变更。
  3. `P1-1c`：`kubejs` / `crafttweaker` 模组 ID 或非标准虚拟 `PackResources` 存在时禁用未校验缓存命中与写入（同时验证对 `mod/create`、`mod_data`、`create:dynamic_data` 零误报）；无脚本模组时，含物品原料或产物的非原版单包配方亦通过实时浅层签名捕获内存改写。
  4. `P1-2`：`GameEventCapture.onServerStopping` 立即取消在途多切片 `IncrementalCaptureSession`、完结 pending future 并同步 `activeCaptureGeneration == stopGen`。
  5. `P2-1`：`InventoryScopeStore.STORAGE_VARIANT_ORDER` 相等数量时优先保留 `"plain"` 变体（与 `SaveScopedInventoryService.ITEM_TOTAL_ORDER` 一致）。
  6. `P2-2`：`Language.inject` 切换语言（同 `RegistryAccess`）触发 `ItemMetaCache` 与 `RECIPE_RECORD_CACHE` 失效并更新物品/配方显示名。
  7. `P3-1`：`InventoryScopeStore.onSessionEnded` 降级 `VERIFIED_CURRENT` 后清理 `containersWithUnsupportedReasons`（不残留过时键）。
  8. `P3-2`：`DefaultTurnEvidenceProvider` 第 3 处 `findRecipeById(usage.recipeId())` 回退路径在异步重载启动时诚实标记 `INCOMPLETE (index_rebuilding_pending_gen_*)`。
- **行为变更与残余边界明示**：
  - **[P3-5] `LocalModpackKnowledgeService.collectCandidateUsages` 精确 ID 行为说明**：当查询为已注册的规范 `namespace:path` 物品 ID 时，不再追加子串兄弟物品（例如以该 ID 为前缀的其他物品）的用途条目；此为相对 `origin/main` 的有意精度提升，且全部 62 项合成测试与 37 项 GameTest 均一致通过。
  - **跨重载不可变包缓存残余边界**：若未加载已知脚本模组（`kubejs`/`crafttweaker`/`zenscript`/`morejs`）且不存在非标准虚拟资源包，某个未知模组却在内存中直接原地篡改**纯流体或纯自定义字段配方**（`getIngredients()` 为空且 `getResultItem()` 为空），则通用实时浅层签名无法覆盖该类自定义字段变更。
  - **未实测边界**：真实 200–400 Mod 大型整合包、实装 KubeJS / CraftTweaker / AE2 / RS / FTB Quests 运行时、桌面 OpenGL GUI/IME 及付费云端模型均仍未实测。
- **终验门禁结论（APPROVED / PASS）**：
  - `verifyJavaToolchain test build --rerun-tasks --no-build-cache --no-daemon`：**`606` 单测 / `71` 类：`605` PASS、`0` FAIL、`0` ERROR、`1` opt-in SKIP**。
  - `runGameTestServer --no-build-cache --no-daemon`：3/3 次 **`37/37` PASS**（`13.26–13.94 s`；冷分帧 P95 `[13.40, 10.52, 14.31]` ms；`/reload` Aria 主线程加载 `[45.04, 54.24, 45.38]` ms 中位 `45.38 ms`、移除 `[38.24, 33.81, 36.58]` ms 中位 `36.58 ms`）。
  - `run_bench.sh --self-test`：**`7/7` PASS**。
  - JAR 审计（`22f9eb011f408aa6...`）：**`439/439` Java 21 `major=65`，`409` common 类 `0` client 引用，`0` 测试/基准类，`GameEventCapture.java` `0` 行 import 修改**。
