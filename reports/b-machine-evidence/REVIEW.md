# B 组独立验收评审报告（`REVIEW.md`）

- **评审角色**：`qa-evidence`（独立 QA 与验收）
- **分支 / 基线**：`b-compatibility/machine-evidence` @ `23b7233785b08634a4c9d08700b73827f14efa40`
- **评审结论**：**ACCEPTABLE WITH TRACKED SHARED-SCOPE DEFECT (`BUG-ME-001`)**
  - 本组专属范围内的机器规则与证据补全（`CreateRecipeInterpreter`、`MekanismRecipeInterpreter`、`ModMachineConfigProbe`、`MachineRuleConfigSnapshot`）**全部通过独立代码、字节码、L1/L2 黑盒与 22 模组 4,947 配方实测校验**，零共享文件越权改动、零硬依赖泄漏、零回归；
  - 唯一红灯失败为受限共享路径 `DefaultTurnEvidenceProvider.resolveProcessHeating` 上的既有缺陷 `BUG-ME-001`（`MachineEvidenceBlackBoxTest.test02:569`，总单测 `301/302`），已在 `interface-requests.md` 正式立项申请修复，**严格保留真实失败状态而不以宽松断言掩盖**。

---

## 1. 交付物与全量 4,947 配方独立核对

| 审定对象 | 独立复核方式与结论 |
|---|---|
| [coverage-diff-4947.json](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/coverage-diff-4947.json) 与 [per_recipe_after.json](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/gametest-run/per_recipe_after.json) | 独立 Python 逐条比对基线 `reports/gametest/j3_2_t1_per_recipe_after.json` vs `gametest-run/per_recipe_after.json`：**`4,947 == 4,947`**，ID 集合 100% 一致；`SUPPORTED=2,867`、`PARTIAL=1,946`、`UNSUPPORTED=134`（零降级、零虚提为 `SUPPORTED`）；`inputs`/`outputs` 变更数 `0`；`processMetadata` 精准更新 **`1,809`** 条（38 类配方），与 `coverage-diff-4947.json` 完全吻合。 |
| [sample-evidence.json](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/sample-evidence.json) | 5 个对照样本（`create:mixing/brass_ingot`、`mekanism:metallurgic_infusing/alloy/infused`、`mekanism:separator/water`、`create:crushing/raw_copper`、`create:sequenced_assembly/precision_mechanism`）的 `after_live_22mod` 节点经校验与 `gametest-run/per_recipe_after.json` **100% 字节级一致**。其中 `brass_ingot` 与 `alloy/infused` 均输出 `runtime_cfg:` 且省略 `processingTimeTicks`（移除原先错误硬编码的 `200`）；`mekanism:separator/water` 与 `brine` 均补回 `energy_required` 并替换为 `runtime_cfg:pre_upgrade_energy=2*H2_fuel*1(rate=2.5)`。 |
| [evidence-diff.md](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/evidence-diff.md) | 冻结样本前后逐字段表、三层证据划分（已证实 / 按默认配置推断 / 还需检查）、字节码依据、性能对比（`coldCaptureDurationMs: 68->62`, `warmCachedCaptureDurationMs: 67->60`, `indexBuildDurationMs: 119->109`, `j32ThreeQueriesMicros: 482->409`, `fullBrassTurnLatencyMs: 53.0`, `outboundHttpRequestBytes: 9,149->9,433`）与 `apothic_enchanting:infusion` 下一优先建议均核实无虚报。<br>*文字勘误备注*：① §3 第 91 行草稿括号注记 `"(Mekanism 1,260 + Create 550 减除仅 9 条? ...)"` 的精确逐条账目已独立核清为：**`550` Create 类（`538` `create:*` + `12` `farmersdelight:create/*`）+ `1,259` `mekanism:*`（`1,262` 减去 `3` 条零耗能保持不变的 `evaporating/{brine,lithium}` 与 `activating/polonium`）= `1,809`**（含 `1,807` `PARTIAL` + `2` `UNSUPPORTED` `mekanism:energy_conversion`）；② §4 第 103 行 `711K` 对应实测 JAR 精确大小 **`727,582` B**（`710.5 KiB`）。 |
| [gametest-run/](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/gametest-run/gametest_report.json) | 独立检查 `gametest_report.json`（UTC `2026-12-16T10:28:57.484998850Z`）、`gametest_metrics.json`、`j3_gametest_metrics.json`、`summary.md`：`22` 模组、`2,749` 物品（`2,748/2,748` 识别、`0` 失败）、`4,947` 配方、`0` 抽取异常；`reports/gametest/` 共享目录经 `git status --short reports/gametest/` 核实无任何脏文件。（注：`13/13` `@GameTest` 通过计数来源于主控运行汇报，日志未留存于 `mod/run/logs/latest.log`。） |
| [interface-requests.md](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/interface-requests.md) | 准确覆盖 QA 实测抓包发现的全部 4 项跨组事项：`BUG-ME-001`（`resolveProcessHeating` 将 `UNKNOWN` 误报 `NONE`）、`GAP-ME-001`（常规/机器问答 `context_notices` 稀疏且对 Mekanism 也带 `(RPM/SU)`）、`GAP-ME-002`（`RECIPE_DIAGNOSIS` `context_notices` 触发 `140` 字符中词截断）、`GAP-ME-003`（`RecipeProcessMetadata` 来源与 `nextChecks` 独立字段及 `resolveCraftingOrShortfall` 配方 ID 匹配顺序）。 |

---

## 2. 边界隔离、字节码与安全保护核验

1. **文件所有权隔离**：`git status --short` 仅包含本组允许的新增/修改文件（`CreateRecipeInterpreter.java`、`MekanismRecipeInterpreter.java`、`MachineRuleConfigSnapshot.java`、`ModMachineConfigProbe.java`、`CreateMachineEvidenceTest.java`、`MekanismMachineEvidenceTest.java`、`MachineEvidenceBlackBoxTest.java`、`reports/b-machine-evidence/*`）；`protocol/`、`providers/`、`tools/`、`planning/`、`memory/`、`build.gradle`、`STATUS.md`、`reports/gametest/*`、`RuntimeRegistryAndRecipeCapture.java`、`ModRecipeInterpreters.java` 及全部既有测试均 **0 改动**。
2. **零新增第三方硬依赖与客户端隔离**：
   - 检查生产 JAR [aria-neoforge-1.21.1-0.1.0.jar](file:///home/wangziyi_google_com/aria/mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar)（`727,582` B，SHA-256 `663ee378c5e736d746e7aca677f57124528b52630f5a8f41360a3aa8c8811396`，`248` 条目 / `223` `.class` 文件，无 `gametest`/`.py` 泄漏）：
   - `javap -v` 检查 `ModMachineConfigProbe.class`、`MachineRuleConfigSnapshot.class`、`CreateRecipeInterpreter.class`、`MekanismRecipeInterpreter.class` 共 `119` 条 `CONSTANT_Class` 常量池引用：**`0` 条**对 `com/simibubi/*`、`mekanism/*`、`vectorwing/*` 或 `net/minecraft/client/*` 的直接类引用；`META-INF/neoforge.mods.toml` 仅声明 `neoforge` 与 `minecraft` 强依赖。
3. **零 `toString()` 猜测**：`grep` 核实 `CreateRecipeInterpreter.java`、`MekanismRecipeInterpreter.java`、`MachineRuleConfigSnapshot.java` 零 `toString(` 调用，`ModMachineConfigProbe.java` 仅含 `Long.toString(rounded)`；化学品与流体严格按字段/序列化器上下文分流。
4. **既有保护机制（全数在修复后 `--rerun-tasks` 中复测通过）**：
   - `P1-001` 重叠材料 `DinicMaxFlow` 不重复计数与 `TOOL`/`CATALYST` 非消耗隔离（`MachineEvidenceBlackBoxTest.test01`, `test04` + `OverlappingIngredientAllocatorTest`）；
   - `P1-002` 大 Tag 完整成员解析（300 成员尾部匹配 + 空 Tag vs 未解析 Tag 区分，`test05`）；
   - `P2-001` 历史箱子（`HISTORICAL_OBSERVATION`）、未打开战利品箱/未授权容器与 `HIDDEN`/`UNKNOWN` 进度零泄露及堆叠裁剪（`test05`）；
   - `P2-002` 异步索引重建代际栅栏（`INCOMPLETE` 拦截与 stale 拦截）、数据包热重载生效与 `server_stopping` 非阻塞失效（`test05`）；
   - 全程 `env -u ARIA_LLM_API_KEY`，仅连本地 `127.0.0.1` Mock HTTP，端口 `8765` 关闭（`PORT_8765_CLOSED`），零世界扫描循环与只读建议边界不变。

---

## 3. 修复后独立全量复测结果与如实保留缺陷/未验证边界

- **最终复测命令**（在 `ModMachineConfigProbe.java` `IMekanismConfig.isLoaded()` 修复之后执行）：
  ```bash
  cd /home/wangziyi_google_com/aria/mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --console=plain --no-daemon
  ```
- **实测结果**：`33` 个测试类、**`302`** 个测试用例：**`301` 通过、`1` 失败、`0` 错误、`0` 跳过**（详细抓包与逐类统计见 [qa-findings.md](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/qa-findings.md)）。
- **唯一红灯失败（如实保留，绝不放松断言掩盖）**：
  - `MachineEvidenceBlackBoxTest > test02_normalVsDiagnosisWireVisibilityAndHeatCounterexamples()` (`:569`) — **`BUG-ME-001`**：受限共享类 `DefaultTurnEvidenceProvider.resolveProcessHeating` 对通用配方 `heat_requirement="UNKNOWN"` + `"unrecognized_heat_requirement"`（`CODEC_JSON`）在 `context_notices` 中错误发出 `"已检索配方的热源需求为 NONE（配方结构未要求额外加热条件）。"`。已在 `interface-requests.md` §1 立项交由共享路径 Owner 处理。
- **诚实记录的未验证边界**：
  1. **桌面 GUI 客户端与实时输入法**：未运行交互式 Windows/Linux OpenGL 客户端窗口、`AriaSettingsScreen` 交互绘制及客户端 `Dist.CLIENT` 专属 `McInsight` HTTP 端口；
  2. **真实外部云端 LLM API Key 调用**：未配置或消耗真实付费云端凭证（`ARIA_LLM_API_KEY` 全程 unset，端到端网络验证仅覆盖本地 `127.0.0.1` Mock `HttpServer` 对真实序列化 JSON 请求载荷的检查）；
  3. **空 `.gametest_mods/` 纯原版启动实测**：未另起删除全部第三方模组 JAR 的独立 `runGameTestServer`；无模组降级由 `javap -v` 零第三方常量池引用、`neoforge.mods.toml`、以及无 Create/Mekanism classpath 的全套 JUnit L1/L2 `default_cfg:` 实测覆盖。
