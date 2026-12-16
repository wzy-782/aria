# Aria H-Benchmark — 综合审校与复验记录 (`output/REVIEW.md`)

- **批次与角色**：Aria H-Benchmark（大型整合包性能与回归基线）；独立审查人 `review`（产出 `output/checks/*`），协调者/主编 `coordinator` 统一审稿、集成与复验。
- **权威基线提交**：`30363f3fce92d64a106391eed2f660282293e095`（Minecraft `1.21.1` / NeoForge `21.1.268`，纯 Java 21，未修改任何 `mod/src/main/**` 生产代码）
- **审校结论**：**APPROVED / PASS（`0 FAIL`，`8 PASS`，`1` 项外部并行会话目录状态提示 `WARN`）**

---

## 1. 审校范围

本审校覆盖 H-Benchmark 全部实测产物与脚本代码（逐一依据原始代码、原始 JSON/CSV 样本与实际复跑命令核验，不盲信摘要）：
1. **合成数据集（`output/datasets/`）**：`generate_datasets.py`、`pilot.json`、`pilot_expected.json`、`small.json.gz`、`medium.json.gz`、`large.json.gz`、`manifest.json`、`expected_answers.json`、`README.md`。
2. **纯 Java 查询路径基准（`output/bench/`）**：`AriaPerfBenchmark.java`、`bench_cli.py`、`run_bench.sh`、`BENCH_README.md`、`pilot_run/`、`results/{small,medium,large}/`。
3. **独立 22-Mod NeoForge GameTest（`output/game/`）**：`GAME_REPORT.md`、`real_modpack_steps.md`、`HBenchmarkPerfProbeGameTests.java`、`raw_baseline_runs/run{1..3}/`、`raw_probe_runs/probe_run{1..3}*`。
4. **独立审计与静态审查（`output/checks/`）**：`static_code_audit.md`、`pilot_review.md`、`audit_benchmark.py`、`audit_report.md`、`audit_results.json`。
5. **原始样本总归档与主编交付（`output/raw/`、`output/baseline.md`、`output/HANDOFF.md`）**：`55` 份原始文件归档（`output/raw/INDEX.json`，`6,787,579` 字节）及最终基线文档。

---

## 2. Phase 1 冻结最小样例（Pilot）交叉检查 -> 修正 -> 复验闭环

按照先冻结最小样例、交叉检查后再执行全量 S/M/L 的门禁流程，`review` 在 Phase 1 对 `pilot.json` 与 `bench/` 进行了独立源码与数据审计（详见 [`output/checks/pilot_review.md`](file:///home/wangziyi_google_com/H-Benchmark/output/checks/pilot_review.md)），发现并闭环了以下实际缺陷：

| 编号 | 类别 | 独立审查发现（基于原始源码与样本） | 作者修正（`@bench`） | 复验结果 |
|---|---|---|---|---|
| `PILOT-01` | **Must-Fix**（计时边界/冷启污染） | `AriaPerfBenchmark.runColdSuite:258-264` 在 `reload_index` 之前运行 `runZeroModelCallsGuard`（内含 `gen1/gen2` 构建），使 `buildSnapshot` 预先热身 3 次，`cold.reload_index` 被压低至 `34.388 ms`；同时 `runSerializationSizeOps:1090-1117` 在计时 `gson_bundle` 前先跑了 6 类 GSON 体积扫描。 | 将 `runZeroModelCallsGuard` 移至冷启序列最末；将 6 类 GSON 扫描移至 `gson_bundle` 计时之后；在 `summary.json`/`summary.md` 明文记录冷启顺序语义。 | **已闭环**：复跑后 `cold.reload_index` 恢复真实首次重载耗时 `53.248 ms`（原值 `[48.001..55.244] ms`）。 |
| `PILOT-02` | **Must-Fix**（稳态表污染） | `runWarmSuite:362` 将 `zero_model_calls_guard`（`warmup=0, N=1`）写入 `warm` 延迟表，触发 `timing_boundaries` 失败。 | 将 `zero_model_calls_guard` 保留为顶层功能护栏对象，从 `cold`/`warm` 延迟操作表移除；`bench_cli.py` 强制拒绝 `warm` 阶段 `warmup <= 0`。 | **已闭环**：42/42 `warm` 操作均满足 `warmup >= 2`，`http_hits == 0` 在顶层独立核验。 |
| `PILOT-03` | **Must-Fix**（隔离与正确性补全） | `collectJvmEnvironment()` 未记录 OS PID，无法直接从原始 JSON 证明冷启使用独立 JVM；`pilot_expected.json` 的 `singleChestUpdateDedup`（铜锭 `19 != 29`）未被 Java 断言校验。 | 增加 `ProcessHandle.current().pid()` 与 `cold_jvm_pids_distinct` 硬校验；补全 `singleChestUpdateDedup`（`19 != 29`）硬断言。 | **已闭环**：复验确认 4 档共 `20/20` 个冷启 JVM PID 互不相同且不同于 `warm_jvm_pid`；单箱更新去重硬断言通过。 |
| `PILOT-04` | 建议项（GC 统计对齐、预热与大档预算） | Java 原始 JSON `gc_total_count_delta` 含 setup GC，与样本累加不一致；亚毫秒热操作因 `warmup_fast=20` 出现 C2 尖峰；大档标签压力需合理迭代预算。 | Java `gc_total_*` 改为逐样本计时内 GC 累加（外部 setup GC 另列）；`warmup_fast` 升至 `50/35/25`；新增 `--warmup-tag-stress`/`--iters-tag-stress`。 | **已闭环**：`raw_warm.json` 与 `summary.json` GC 累加误差为 `0`，S/M/L 顺序完成无超时。 |

### Phase 2 汇报精度纠偏（在定稿前拦截）
- **GC 占比 10× 小数点纠偏**：`@bench` 在看板总结 #16 中将 Large 预热 `index_build` GC 时间（`10` 次共 `510 ms`，总墙钟 `12,018.43 ms`）口误写为 `~42%`，`@review` 独立重算指出实际为 **`4.24%`**（冷启 `333 / 8,062.27 = 4.13%`）。确认原始 `summary.md` 未受影响，最终 `baseline.md` 与 `HANDOFF.md` 均采用精确值 `4.24%` / `4.13%`。
- **Large 堆峰值精度修正**：`BENCH_README.md:80` 原写 `~940 MiB / 2048 MiB`，`@review` 从原始 JSON 核出精确峰值为 **`989.1 MiB`（冷启）/ `815.8 MiB`（预热）**，`@bench` 已同步修正 `BENCH_README.md:80`。

---

## 3. 全量 9 维独立审计证据汇总（Phase 2 + 终稿复验）

独立脚本 [`output/checks/audit_benchmark.py`](file:///home/wangziyi_google_com/H-Benchmark/output/checks/audit_benchmark.py)（自检 `11/11 PASS`）全量实跑结果（详见 [`output/checks/audit_report.md`](file:///home/wangziyi_google_com/H-Benchmark/output/checks/audit_report.md) 与 `audit_results.json`）：

| 审计维度 | 结论 | 核心核验证据 |
|---|---|---|
| 1. 计时边界 (`timing_boundaries`) | **PASS** | `AriaPerfBenchmark.java` 全程使用 `System.nanoTime()`（8 处）；3 个计时封装函数内零文件/gzip 夹具 I/O；冷启动 `20/20` 独立 OS JVM PID；`run_bench.sh --self-test` 在 `env -i PATH="/usr/bin:/bin"` 无 Java/Gradle 环境下 `7/7` 通过。 |
| 2. 统计与单位换算 (`stats_and_units`) | **PASS** | 独立重算 `1,344` 条操作记录共 **`7,908` 项统计量**（容差 `<= 0.01%`）、`419` 项字节大小校验、`20,510` 行 CSV（`pilot=3,310`, `small=3,310`, `medium=2,129`, `large=1,506`）、`336/336` 行 `summary.md` 与 `GAME_REPORT.md` 全量表：**`0` 处偏差**。 |
| 3. 少样本原值规范 (`low_n_discipline`) | **PASS** | 检查 `1,008` 条低样本（`N < 10`）序列（含全部冷启 `N=5` 与 GameTest `N=3`）：全部输出完整原值数组且 `p95 = null` / `N/A (raw only)`，**`0` 例伪造 P95**。 |
| 4. 冷热分离与 GC 归因 (`cold_warm_and_gc`) | **PASS** | 冷/热进程严格分离；记录 `1,344` 条 GC 增量并追踪 `60` 例高倍离散样本（亚毫秒微抖动及 Young GC 尖峰一一归因）。 |
| 5. 样本可比性与确定性 (`sample_comparability`) | **PASS** | 4 档完全锁定同一 `commit_sha`（`30363f3...`）、同一 `jar_sha256`（`61b98f20...`）、同一 JVM 参数（`-Xms512m -Xmx2g -XX:+UseG1GC`）；独立重生成 `pilot.json` 与 `small.json.gz` 逐字节 SHA-256 吻合；`output/raw/INDEX.json` `55/55` 文件逐字节一致；`--strict-compare` 正/反对照门禁均验证通过。 |
| 6. 正确性先于计时 (`correctness_before_timing`) | **PASS** | `1,344/1,344` 条记录均验证“先停表 -> 断言正确性 -> 再记录样本”；核心不变量全部硬断言通过；基线 `30363f3` 已知 5 项边界缺口（`tag_65/129/256/1000`、`overlap_alloy`）均以 `BASELINE_GAP_OBSERVED` 诚实呈现。 |
| 7. 普通游戏事件零模型调用 (`zero_model_calls`) | **PASS** | 三层闭环：(a) 静态审查 `GameEventCapture` 全部 14 个监听器（`static_code_audit.md`）确认原生 Java 模式下 `0` 模型调用；(b) 纯 Java 基准全部 24 个冷/热 JVM `http_hits == 0`；(c) 独立 22-Mod 真实 GameTest 3/3 轮运行开关箱、破坏方块、本地控制、数据包重载与 25 server ticks 后 `http_hits == 0`（显式提问正对照 `http_hits == 1`）。 |
| 8. 禁止静态估算填指标 (`no_static_estimates`) | **PASS** | 扫描全部 Markdown 报告确认无占位符、无用静态估算填充的缺失指标、无将历史单次值 `193/68/29.65 ms` 当作本轮实测或目标。 |
| 9. 交付物卫生与工作树隔离 (`deliverable_hygiene`) | **WARN**（零 H-Benchmark 违规） | 扫描 `output/` 全部产物：`0` 凭据/API Key/`.env`，`0` 第三方 Mod `.jar`，`0` 游戏资产/世界存档/Gradle 缓存/`.git`；`scratch/{repo,game_repo}/mod/src/main/**` 相对 `30363f3` 修改数为 **`0`**。`WARN` 仅因外部并发运行的会话 A 在 `/home/wangziyi_google_com/aria` 提交并合入了 J3.2-T1 代码（`HEAD` 变更至 `23b7233`），已核实 `/home/wangziyi_google_com/aria` 中 **0 份** H-Benchmark 文件写入。 |

---

## 4. 失败项、告警项与明确未验证项

- **阻塞性失败项（FAIL）**：`0`（Phase 1 检出的 3 项 Must-Fix 与 Phase 2 检出的 2 项汇报精度偏差均已修正并复验闭环）。
- **唯一非阻塞告警（WARN）**：`/home/wangziyi_google_com/aria` 的 `git status` 哈希在执行期间因外部并发会话 A 正常推进 J3.2-T1 而变化，与 H-Benchmark 完全无关，且已核证零 H-Benchmark 改动污染会话 A 工作树。
- **明确未验证项（严禁视为实机通过）**：
  1. **真实 200–400 Mod 大型整合包实机测试**：本轮未安装、未分发、未修改任何真实大型整合包；真实大包的主线程采集卡顿、Spark MSPT 与重载旧结果窗口须在干净隔离实例按 [`output/game/real_modpack_steps.md`](file:///home/wangziyi_google_com/H-Benchmark/output/game/real_modpack_steps.md) 实测。
  2. **桌面客户端 OpenGL GUI 渲染与中文输入法（IME）**：无头 Linux 环境无法验证客户端界面渲染、帧生成时间与中文输入法组合。
  3. **AE2 / Refined Storage / KubeJS / FTB Quests 实装模组运行时**：22-Mod GameTest 未加载上述 Mod，本轮仅验证其未支持边界标记、隐藏任务过滤与合成夹具路径。
  4. **真实付费云端模型推理质量与外网端到端延迟**：本轮严守零付费 API 调用与零外网请求。
  5. **J3.1 实跑对照数据**：按规则本轮仅对基线 `30363f3` 实测，J3.1 对照需按 `baseline.md` 第 7 节在同环境执行。
