# Aria B 组：机器运行条件与配方证据补全交接报告（`HANDOFF.md`）

- **任务目标**：围绕两份代表性机器配方（`create:mixing/brass_ingot` 与 `mekanism:metallurgic_infusing/alloy/infused`），补全「已证实配方/规则事实」与「默认配置/运行时配置推断」及「现场未知 (`UNKNOWN`) + 玩家下一步检查建议」，不虚构或盲目刷高 `SUPPORTED` 覆盖率，不修改共享协议、Provider、构建脚本、根 `STATUS.md` 与 `reports/gametest/*`。
- **代码仓库与本地分支**：`/home/wangziyi_google_com/aria` 独立分支 `b-compatibility/machine-evidence`（基于已核验 `origin/main @ 23b7233785b08634a4c9d08700b73827f14efa40`）。

---

## 1. 实际成员分工与文件所有权

| Swarm 成员 | 负责角色 | 独占交付路径 |
|---|---|---|
| `coordinator` | 主控协调、共享配置探针、真机 `GameTestServer` 与文档汇总 | [MachineRuleConfigSnapshot.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/game/recipe/mods/MachineRuleConfigSnapshot.java)、[ModMachineConfigProbe.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/game/recipe/mods/ModMachineConfigProbe.java)、`reports/b-machine-evidence/{frozen-samples.json,sample-evidence.json,coverage-diff-4947.json,evidence-diff.md,interface-requests.md,HANDOFF.md,gametest-run/*}` |
| `create` | Create `6.0.10` 字节码核对、规则/配置/下一步检查细化与单测 | [CreateRecipeInterpreter.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/game/recipe/mods/CreateRecipeInterpreter.java)、[CreateMachineEvidenceTest.java](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/game/recipe/mods/CreateMachineEvidenceTest.java) |
| `mek` | Mekanism `10.7.19` 字节码核对、配置换算/化学路径细化与单测 | [MekanismRecipeInterpreter.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/game/recipe/mods/MekanismRecipeInterpreter.java)、[MekanismMachineEvidenceTest.java](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/game/recipe/mods/MekanismMachineEvidenceTest.java) |
| `qa-evidence` | 独立 L2 黑盒/Mock HTTP 线包验证与独立 `REVIEW.md` 审稿（零生产编辑） | [MachineEvidenceBlackBoxTest.java](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/MachineEvidenceBlackBoxTest.java)、[qa-findings.md](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/qa-findings.md)、[REVIEW.md](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/REVIEW.md) |

---

## 2. 改动文件与 `git status --short` 实录

```text
 M mod/src/main/java/com/aria/companion/game/recipe/mods/CreateRecipeInterpreter.java
 M mod/src/main/java/com/aria/companion/game/recipe/mods/MekanismRecipeInterpreter.java
?? mod/src/main/java/com/aria/companion/game/recipe/mods/MachineRuleConfigSnapshot.java
?? mod/src/main/java/com/aria/companion/game/recipe/mods/ModMachineConfigProbe.java
?? mod/src/test/java/com/aria/companion/game/recipe/mods/CreateMachineEvidenceTest.java
?? mod/src/test/java/com/aria/companion/game/recipe/mods/MekanismMachineEvidenceTest.java
?? mod/src/test/java/com/aria/companion/qa/MachineEvidenceBlackBoxTest.java
?? reports/b-machine-evidence/
```

**边界隔离核实**：`planning/`、`memory/`、`providers/`、`tools/`、`protocol/`、`mod/build.gradle`、`STATUS.md`、`reports/gametest/*`（真机运行自动覆写后已拷贝所需成果并执行 `git checkout -- reports/gametest/` 还原）及主入口零改动；未改动 E–H 工作区、未 push、未提 PR、未合并。

---

## 3. 复现命令与实际验证结果（严格分层）

> **验证环境**：Minecraft `1.21.1` / NeoForge `21.1.268` / Temurin JDK `21.0.13.1+2-LTS` / 全程 `env -u ARIA_LLM_API_KEY`，无付费 Key 或真实云端 API 调用。

### 3.1 静态审查与字节码核验
- **第三方模组字节码源核验**：
  - Create (`mod/.gametest_mods/create-1.21.1-6.0.10.jar`)：`$JAVA_HOME/bin/javap -cp mod/.gametest_mods/create-1.21.1-6.0.10.jar -p -c ...MechanicalMixerBlock ...BasinOperatingBlockEntity ...CKinetics` -> 核实 `SpeedLevel.MEDIUM` (`mediumSpeed=30.0f` RPM)、`CStress.setImpact(4.0)`（120 SU @ 30 RPM）、`getBasin() = worldPosition.below(2)`、`MechanicalMixerBlock.canSurvive()` 禁止 `below(1)` 为工作盆、`BasinBlockEntity.getHeatLevelOf() = below(1)`、`HeatCondition.testBlazeBurner()`、`SpoutBlockEntity.FILLING_TIME = 20`。
  - Mekanism (`mod/.gametest_mods/Mekanism-1.21.1-10.7.19.85.jar`)：`$JAVA_HOME/bin/javap -cp mod/.gametest_mods/Mekanism-1.21.1-10.7.19.85.jar -p -v ...TileEntityMetallurgicInfuser ...GeneralConfig ...UsageConfig ...IMekanismConfig` -> 核实 `BASE_TICKS_REQUIRED=200`（仅 0 升级基准；配方 JSON 无 `duration`）、`MAX_INFUSE=1000L`、`UsageConfig.metallurgicInfuser=50L`、`GeneralConfig.forgeConversionRate=2.5d`、`FE = J / rate` (`20 FE/t`)、`TileEntityElectrolyticSeparator` `2*H2_fuel*multiplier` 耗能、`IMekanismConfig.isLoaded()`。
- **可选依赖隔离与 JAR 检查**：
  - `./gradlew verifyJavaToolchain jar --no-daemon` -> `BUILD SUCCESSFUL`，产出 `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`（`727,582` 字节 / `710.5 KiB`，SHA-256 `663ee378c5e736d746e7aca677f57124528b52630f5a8f41360a3aa8c8811396`）；
  - `javap -v` 检查上述 `jar` 中 4 个新增/修改核心类（119 条 `CONSTANT_Class`）：`ZERO_DIRECT_MOD_CLASS_REFS_VERIFIED`（0 条对 Create/Mekanism/FD/`net.minecraft.client` 直接类引用）；`neoforge.mods.toml` 仅要求 `neoforge` 与 `minecraft`。

### 3.2 自动化单测与本地 Mock HTTP 黑盒（JUnit `--rerun-tasks`，最终代码状态）
- 执行命令：
  ```bash
  cd /home/wangziyi_google_com/aria/mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --console=plain --no-daemon
  ```
- **实测结果**：**`33` 类、`302` 项测试：`301` 通过、`1` 失败、`0` 错误、`0` 跳过**。
  - 修改前基线：`286 tests, 0 failures, 0 errors, 0 skipped`。
  - 重点通过套件：
    - `CreateMachineEvidenceTest`：**`5/5` 通过**
    - `MekanismMachineEvidenceTest`：**`5/5` 通过**
    - `ModRecipeInterpretersTest`：**`16/16` 通过**
    - `J3_2_T1BlackBoxAndRegressionTest`：**`27/27` 通过**
    - `RuntimeRegistryAndRecipeCaptureTest`：**`10/10` 通过**
    - `RecipeFilterAndCodecExtractorTest`：**`10/10` 通过**
    - `MachineEvidenceBlackBoxTest`（经本地 `127.0.0.1` Mock `HttpServer` 抓包真实 JSON 请求）：**`5/6` 通过**（`test01`, `test03`, `test04`, `test05`, `test06` 全通过），**`1/6` 失败（`test02` 第 `569` 行）**。
- **失败项精确记录（主动暴露、不隐藏）**：
  - `BUG-ME-001`：`DefaultTurnEvidenceProvider.resolveProcessHeating`（受限共享 Provider 类 [DefaultTurnEvidenceProvider.java#L341-L380](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/tools/DefaultTurnEvidenceProvider.java#L341-L380)）未检查 `heat_requirement="UNKNOWN"` 与 `"unrecognized_heat_requirement"`，导致通用非 Create/Mekanism 测试配方在 `context_notices` 中被误报告为 `NONE`。B 组因权限边界未修改该共享文件，已将完整抓包证据与 4 行修复补丁写入 [interface-requests.md](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/interface-requests.md) §1。

### 3.3 真实游戏服务端（22 模组 `runGameTestServer`）
- 执行命令：
  ```bash
  cd /home/wangziyi_google_com/aria/mod && flock -x /home/wangziyi_google_com/aria/mod/.gradle-swarm.lock env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain runGameTestServer --no-daemon
  ```
- **实测结果**：`BUILD SUCCESSFUL in 26s`，NeoForge `GameTestServer` 报告 **`13 GAME TESTS COMPLETE IN 5.362 s / All 13 required tests passed :)`**；导出报告与指标归档至 `reports/b-machine-evidence/gametest-run/`。
- **4,947 配方实测前后差集**：
  - 支持级别完全保持 **`2,867 SUPPORTED / 1,946 PARTIAL / 134 UNSUPPORTED`**（零伪提升、零回退）；
  - `1,809` 条机器配方（`550` Create + `1,259` Mekanism）`processMetadata` 已按三层 provenance 升级并经实时服务器配置探针在 `brass_ingot`、`alloy/infused` 与 `separator/water` 中验证命中 **`runtime_cfg:`**（且在缺载/未加载配置环境回归为 **`default_cfg:`**，配置覆写回归为 **`runtime_cfg_override:`**）；
  - `mekanism:separator/brine` 与 `mekanism:separator/water` 补正缺失的 `energy_required`；
  - 性能实测无回归：`coldCaptureDurationMs` `68->62 ms`、`warmCachedCaptureDurationMs` `67->60 ms`、`indexBuildDurationMs` `119->109 ms`、`j32ThreeQueriesMicros` `482->409 us`、`fullBrassTurnLatencyMs` 稳定 `53.0 ms`。

### 3.4 尚未验证项（诚实声明）
1. **桌面 GUI 客户端与客户端渲染**：未在带 OpenGL 显示的交互客户端内实测 `AriaSettingsScreen`、`McClientHooks` 与仅客户端启用的 `McInsight` HTTP 端口。
2. **真实外部云端大模型 API**：未传入或消耗付费 API Key（仅以本地 `127.0.0.1` Mock HTTP 检验实际出站 JSON 载荷与模型可见字段）。
3. **无模组纯原版 `runGameTestServer` 单独启动**：因不得擅改 `.gametest_mods/` 或构建文件，纯原版缺模组行为已由生产 JAR 字节码常量池零第三方类引用、`neoforge.mods.toml` 与无 Create/Mekanism 的 L1/L2 测试实测覆盖。

---

## 4. 关键发现与跨组建议摘要

1. **原实现混淆默认配置与配方事实**：修复了 Mekanism 将硬编码 `200 ticks` 放入 `processingTimeTicks` 与 `base_energy_j_per_tick:50` 当作配方已知常量的问题；Create 将搅拌器 `>=30 RPM` / `below(2)` / `below(1)` 热源与压块机等 `SpeedLevel.NONE` 机器解耦。
2. **线上 6×80 截断与 `context_notices` 稀疏（`GAP-ME-001..003`）**：已通过精选每条 `<= 80` 字符与 `<= 6` 条顺序化规则保住 `recipes[].process_metadata` 零截断；同时在 [interface-requests.md](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/interface-requests.md) 提出 `DefaultTurnEvidenceProvider` 拆短通知修复 `BUG-ME-001`、以及协议层独立 `actionableNextChecks` / 来源分类接口原型草案。
3. **剩余 `134` 条 `UNSUPPORTED` 中下一步最值得接入的唯一类别**：`apothic_enchanting:infusion`（`20–23` 条），具备固定输入输出与 `eterna`/`quanta`/`arcana` 上下限条件；其余 `apotheosis:salvaging`（RNG）、`spawner_modifier`（实体 NBT 修改）、`smithing_trim`/动态特殊合成、`gem_cutting`/`reforging` 与 `energy_conversion` 应继续保留为 `UNSUPPORTED` 或动态 `UNKNOWN`。

---

## 5. 最小后续步骤

1. **由共享路径/Provider Owner 评估合入 [interface-requests.md](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/interface-requests.md)**：首先合入 `BUG-ME-001` 在 `DefaultTurnEvidenceProvider.resolveProcessHeating` 的 `UNKNOWN` 热源判断，随后跑通 `MachineEvidenceBlackBoxTest.test02`（预计全量 JUnit 转为 `302/302` 全绿）。
2. **合入审查通过后再按独立任务卡推进**：评估是否采纳 `GAP-ME-001..003` 中的结构化 `next_checks` 与拆分 `context_notices` 优化，以及单独开启 `apothic_enchanting:infusion` 兼容卡片。
