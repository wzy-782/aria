# Aria H-Benchmark — 交接简报 (`output/HANDOFF.md`)

## 1. 基线与隔离说明

- **基线提交**：`30363f3fce92d64a106391eed2f660282293e095`（Minecraft `1.21.1` / NeoForge `21.1.268`，纯 Java 21，未假设 J3.1 已合并，未修改任何生产代码 `mod/src/main/**`）。
- **独立根目录**：`/home/wangziyi_google_com/H-Benchmark/`（因启动前未预置 `H-Benchmark/START.txt`，参照同级 `B–G` 会话目录惯例在独立目录执行；全部构建、克隆与临时运行仅位于 `scratch/`，交付物仅写入 `output/`）。
- **工作树隔离**：全程未修改、重置或切换 `/home/wangziyi_google_com/aria`（会话 A 工作树）及任何共享 `STATUS.md`、正式构建文件或真实游戏存档。独立审计确认 `output/` 中零凭据、零 `.env`、零第三方 Mod JAR、零游戏资产、零缓存、零世界存档、零私有仓库副本。
- **历史单次值声明**：基线 `reports/gametest/j3_gametest_metrics.json` 中的 `193 ms` 采集、`68 ms` 索引与 `29.654 ms` 三次查询仅作历史单次参考，未作为本轮目标、P95 或实测值。

---

## 2. 交付文件清单（`/home/wangziyi_google_com/H-Benchmark/output/`）

| 路径 | 职责归属 | 内容说明 |
|---|---|---|
| [`output/baseline.md`](file:///home/wangziyi_google_com/H-Benchmark/output/baseline.md) | 主编 (`coordinator`) | 完整性能基线报告（冷/热全量指标、22-Mod GameTest 拆解、Top 3 真实瓶颈与证据、硬上限/波动范围/建议阈值三分表、一键复跑命令、J3.1 同环境对照方法）。 |
| [`output/REVIEW.md`](file:///home/wangziyi_google_com/H-Benchmark/output/REVIEW.md) | 主编 (`coordinator`) | 综合审校记录（Phase 1 最小样例交叉检查缺陷与闭环复验、Phase 2 精度纠偏、9 维全量审计结果、未验证边界）。 |
| [`output/HANDOFF.md`](file:///home/wangziyi_google_com/H-Benchmark/output/HANDOFF.md) | 主编 (`coordinator`) | 本交接简报。 |
| [`output/raw/INDEX.json`](file:///home/wangziyi_google_com/H-Benchmark/output/raw/INDEX.json) | 主编 (`coordinator`) | 全部 `55` 份原始实测样本归档（`6,787,579` 字节，含 `bench/{pilot,small,medium,large}` 与 `game/{baseline_runs,probe_runs}`，逐字节 SHA-256 校验通过）。 |
| [`output/datasets/`](file:///home/wangziyi_google_com/H-Benchmark/output/datasets/README.md) | `data` | 固定种子生成器 `generate_datasets.py`、`pilot.json`、`small.json.gz`、`medium.json.gz`、`large.json.gz`、`manifest.json`、`expected_answers.json`、`pilot_expected.json`、`README.md`（明确标注合成输入不代表真实 Mod 兼容性）。 |
| [`output/bench/`](file:///home/wangziyi_google_com/H-Benchmark/output/bench/BENCH_README.md) | `bench` | 纯 Java 21 基准 `AriaPerfBenchmark.java`、`bench_cli.py`、一键入口 `run_bench.sh`（支持无依赖 `--self-test` 与 `--compare --strict-compare`）、`BENCH_README.md`、`pilot_run/`、`results/{small,medium,large}/`。 |
| [`output/game/`](file:///home/wangziyi_google_com/H-Benchmark/output/game/GAME_REPORT.md) | `game` | 独立 22-Mod NeoForge GameTest 报告 `GAME_REPORT.md`、测试专用探针源码 `HBenchmarkPerfProbeGameTests.java`、干净实例 200–400 Mod 实机步骤 [`real_modpack_steps.md`](file:///home/wangziyi_google_com/H-Benchmark/output/game/real_modpack_steps.md)、`raw_baseline_runs/`、`raw_probe_runs/`。 |
| [`output/checks/`](file:///home/wangziyi_google_com/H-Benchmark/output/checks/audit_report.md) | `review` | 独立审计脚本 `audit_benchmark.py`（自检 11/11 通过）、静态源码与零调用审查 `static_code_audit.md`、Phase 1 审查 `pilot_review.md`、全量审计 `audit_report.md` 与 `audit_results.json`。 |

---

## 3. 实际执行命令与结果

| 阶段 | 实际执行命令（均在隔离环境、`env -u ARIA_LLM_API_KEY`） | 实测结果 |
|---|---|---|
| 基线构建 | `cd scratch/repo/mod && JAVA_HOME=.../jdk-21 ./gradlew verifyJavaToolchain jar --no-daemon` | **PASS**（6s，JDK `21.0.13.1+2-LTS`，产出 `aria-neoforge-1.21.1-0.1.0.jar` SHA-256 `61b98f20...`） |
| 夹具生成与确定性校验 | `python3 output/datasets/generate_datasets.py --tier all --out-dir output/datasets` + 独立重生成 `pilot` / `small` / `medium` 对比 SHA-256 + Java 直检 4 档 | **PASS**（`pilot` 1.6k/1.5k、`small` 3k/5k、`medium` 12k/25k、`large` 30k/60k，逐字节确定性一致） |
| 无依赖自检 | `env -i PATH="/usr/bin:/bin" output/bench/run_bench.sh --self-test` | **PASS**（`7/7` 校验组通过，零 Java/JAR/Gradle 依赖） |
| 纯 Java 4 档冷/热基准 | `output/bench/run_bench.sh --tier {pilot,small,medium,large} --jvm-args "-Xms512m -Xmx2g -XX:+UseG1GC"` | **PASS**（每档 5 独立冷启 OS JVM + 1 预热 JVM，共 20/20 唯一冷启 PID；42 项操作全部先验正确性再计时；`http_hits=0`；`--strict-compare` 正/反校验通过） |
| 独立 22-Mod GameTest 基线（3 轮） | `cd scratch/game_repo/mod && ./gradlew runGameTestServer --no-daemon`（零文件改动，×3） | **PASS**（3/3 轮 `10/10` GameTest 通过：`captureDurationMs [224,207,205]` ms、`indexBuildDurationMs [130,66,69]` ms、`3-query [34.0,46.3,30.7]` ms） |
| 独立 22-Mod GameTest 探针（3 轮） | 同上，仅在 `scratch/game_repo/mod/src/gametest/` 加入 `HBenchmarkPerfProbeGameTests.java`（×3） | **PASS**（3/3 轮 `14/14` GameTest 通过；拆解主线程采集 vs 后台构建、实证重载旧结果窗口与切档清理、3/3 验证普通事件 `0` 模型调用） |
| 独立全量审计 | `python3 -B output/checks/audit_benchmark.py --self-test` 与 `--mode full --root /home/wangziyi_google_com/H-Benchmark` | **PASS**（自检 `11/11 PASS`；全量 `8 PASS, 1 外部会话 WARN, 0 FAIL`，重算 `7,908` 统计项与 `20,510` 行 CSV 误差为 `0`） |

---

## 4. 关键发现

1. **瓶颈 #1 — 标签查询与缺口计算的 `O(K × C × S)` 全量容器重复扫描（最严重查询瓶颈）**：
   - `DefaultTurnEvidenceProvider.attachContainersForItems` 对最多 `64` 个标签成员逐一调用全量 `inspectInventory`（每次执行全堆叠聚合与正则过滤）。
   - `evidence_generation.item_count_tag_{65..1000}` 在 Large（`512` 容器 / `14,252` 堆叠）达到 **`1,145.1–1,147.3 ms` 预热 P50（P95 `1,148.7–1,152.2 ms`，`17.5×` S→L）**；`material_shortfall.tag_{65..1000}` 达 **`224.6–228.6 ms` P50**。
2. **瓶颈 #2 — `Server thread` 同步采集卡顿 + 后台标签展开构建与重载旧结果窗口**：
   - 真实 22-Mod GameTest：`RuntimeRegistryAndRecipeCapture.captureOnServerThread` 阻塞 `Server thread` **P50 `188.405 ms` / P95 `203.415 ms`**（已超 `3.7×` 单 tick 50 ms 预算），每次无 GC 采集（`N=12`）分配 **`176.00–177.95 MiB`** 瞬态堆，其中 **`72.6%`（`135.625 ms`）** 耗在 `extractRecipeRecord`。
   - 合成 Large（`30k` 物品 / `60k` 配方）：`LocalModpackKnowledgeService.buildSnapshot` 因冗余的标签成员笛卡尔展开与集合拷贝，冷启 `index_build` 中位 **`1,609.5 ms`**（原值 `1,568.4–1,647.8 ms`）、预热 **P50 `1,200.8 ms` / P95 `1,237.3 ms`**（GC 占墙钟 `4.24%`，冷启堆峰值 `989.1 MiB`）。
   - 真实 22-Mod 数据包重载 `6/6` 实证存在 **旧结果窗口**：派发至切换 `79.3–106.3 ms`，且在 `server.reloadResources.join()` 返回后仍持续 **`65.6–88.0 ms`** 返回旧配方。
3. **瓶颈 #3 — 精确 ID 命名空间分词扇出与 `O(C²)` 容器写入**：
   - `findMatchingItems` 缺少精确 ID 快速路径，`item_lookup.exact_id` 从 Small `0.589 ms` 退化 **`12.3×`** 至 Large **`7.263 ms` P50（P95 `9.265 ms`）**，`item_uses.t1000_item_000` 达 **`13.423 ms` P50**。
   - `InventoryScopeStore.removeOverlappingEntriesLocked` 线性重叠扫描 + 正则导致 `ingest_containers` 随观测数增加 `13.6×`（`40 -> 544`）而延迟暴涨 **`147.3×`**（`0.293 -> 43.103 ms` P50）。
4. **正确性边界缺口与安全护栏**：
   - 明确记录 5 项基线 `30363f3` 缺口（`BASELINE_GAP_OBSERVED`）：`resolveTagMembers` 128 截断、`resolveItemCount` / `computeAndAttachShortfalls` 64 截断致 65/129/256/1000 尾成员漏计、`bench:recipe_overlap_alloy` 重叠原料重复计入，以及重载旧结果窗口。
   - 安全与体积护栏全过：出站 HTTP 载荷最大 `9,389 B`（合成）/ `13,584 B`（22-Mod GameTest），远低于 `65,536 B` 上限；`0` 隐藏任务/未开战利品泄漏；普通游戏事件模型调用严格为 **`0`**。

---

## 5. 待决事项与未验证项

- **未实测项（不得以合成或无头结果替代）**：
  1. 真实 200–400 Mod 大型整合包在干净隔离实例中的实机主线程采集卡顿、Spark MSPT 与 `/reload` 旧结果窗口。
  2. 桌面客户端 OpenGL GUI 渲染帧率与中文输入法（IME）交互。
  3. AE2 / Refined Storage / KubeJS / FTB Quests 实装模组运行时验证。
  4. 真实付费云端模型端到端延迟与回答质量评估。
- **待跑对照**：本轮按基线锁定规则仅实测 `30363f3`；J3.1（如本地已提交的 `99b617d`）待在同环境独立克隆中按对照方法跑齐 A/B 对比。

---

## 6. 下次最小可执行步骤

二选一（互不干扰，均在隔离目录执行）：

1. **执行 J3.1 同环境 / 同输入 / 同测法 A/B 对照**（验证 5 项 `BASELINE_GAP_OBSERVED -> PASS` 且无性能退化）：
   按 [`output/baseline.md`](file:///home/wangziyi_google_com/H-Benchmark/output/baseline.md) 第 7 节，在 `scratch/repo_j3_1` 隔离克隆目标 J3.1 提交（如 `99b617d`），构建 JAR 后运行 `output/bench/run_bench.sh --tier {small,medium,large}`，再执行 `output/bench/run_bench.sh --compare ... --strict-compare`。
2. **执行真实 200–400 Mod 大型整合包实机采样**：
   按 [`output/game/real_modpack_steps.md`](file:///home/wangziyi_google_com/H-Benchmark/output/game/real_modpack_steps.md) 在干净独立测试实例（不触碰主存档与现有整合包）配合 Spark 与 `-Xlog:gc*` 采集真实大包主线程采集与 `/reload` 数据。
