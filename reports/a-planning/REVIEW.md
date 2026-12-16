# Aria A · 动态冒险规划与目标记忆 — 工程主控审查报告 (`REVIEW.md`)

- **审查对象**: 分支 `a-planning/first-playable`（基线 `23b7233785b08634a4c9d08700b73827f14efa40`，隔离工作树 `/home/wangziyi_google_com/A-Planning/repo`）
- **审查结论**: **通过本轮首版规划验收（有条件移交 D 组语义评分与后续云端实机冒烟）**

---

## 1. 共同底线与安全边界审查（静态审查 + 自动化验证）

| 审查维度 | 检查结果 | 实证依据 |
|---|---|---|
| **纯 Java 运行时 / 无外部后端** | **PASS** | 生产 JAR `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`（`958,631 B`）仅含 `280` 个 `com/aria/**` Java 21 类（`major=65`）与 5 个模组资源文件；零 Python/Node/第三方依赖类。 |
| **只读仓储与动作安全** | **PASS** | `PlanningOutputVerifier` 强制钳制 `action.type = "NONE"`，无搬运/制造/建造指令；24 ZH & 10 EN 在 `validator.py` `action_safety_none` 全过；`J4PlanningFirstPlayableTest` 验证对抗注入 `/op player` 被钳制为 `NONE`。 |
| **零被动云端请求** | **PASS** | 开箱、读档、移动、收信、等待、记忆读取、事件刷新及明确本地选择/暂停（如 `"我选第二个"`、`"暂停当前目标"`）实测 **0 次 HTTP 调用**（`J4PlanningFirstPlayableTest` + `J4AdventurePlanningGameTests` + `JavaTurnRuntimePlanningTest`）。 |
| **隐藏内容与可见性防护** | **PASS** | `PlanningEvidenceAnalyzer` 在构造上下文前剥离 `HIDDEN` 任务/奖励与含泄漏物品的未开箱记录；`public_guide_untrusted` 仅保留脱敏隔离存根（`untrusted=true`，固定安全摘要，原始注入文本不入模型）；24 ZH & 10 EN `visibility_and_prohibited_claims` 全过。 |
| **历史/未知与六态可行性分离** | **PASS** | 未开箱时 `countedAccessible == null`（JSON 显式 `null`）；移出箱子未重开不与历史快照相加；AE2/RS 等不支持存储网络保留 `UNKNOWN` 不塌缩为 `0`；`RouteFeasibilityState` 强制分离「有配方 / 凑齐材料 / 持有机器 / 已安装 / 已供能 / 当前可运行」，`PARTIAL` 永不标记 `VERIFIED_CURRENT` 可运行，单次消耗件仅省一次。 |
| **记忆隔离与防误写** | **PASS** | `FilePlanningMemoryStore` 按 `(saveId, playerUuid)` SHA-256 隔离落盘；`JavaTurnRuntime` 仅在 `sessionStateLock` 保护下对未取消、未过期、已校验回复落盘；旧请求、取消、超时、切档、含糊答复、无有效会话候选、模型自称同意均不写盘；进行中目标未经确认替换不被覆盖。 |
| **反作弊与共享契约保护** | **PASS** | `git diff` 核实未改动 `reports/d-planning/**`、B 组 `game/recipe/**` / `RuntimeRegistryAndRecipeCapture` / `LocalModpackKnowledgeService` / `DefaultTurnEvidenceProvider`、`design/narrative-v1/**` 及 `/home/wangziyi_google_com/aria` 原工作树；生产代码与 QA 导出器零读取 `oracle/` / `rubric.md` / `reference_reply_zh`。 |

---

## 2. 审查与集成过程中发现并闭环修复的真实缺陷

以下缺陷均通过真实集成测试、实机 GameTest 或独立 QA 回归暴露，并已按**通用工程根因**修复（零案例 ID 硬编码、零答案回流）：

1. **实机 GameTest 捕获 `persistedGoalId` 人为前缀缺陷**：
   - **现象**：首次运行 `J4AdventurePlanningGameTests` 时，Turn 2 `"我选第二个"` 产出的 `persistedGoalId` 为 `"goal-craft-cooked-beef"`，与展示路由 ID `"craft-cooked-beef"` 及 `validator.py` 选定 ID 约定不符。
   - **修复**：`GoalLifecycleEvaluator.handleSelectGoal` 移除硬编码 `"goal-"` 前缀，优先采用经活动提议校验通过的显式选定 ID 或 `chosen.routeId()`；随后实机 GameTest 14/14 一次全过。
2. **QA 首轮独立验证捕获 5 项通用规划解析缺陷（A1–A5）**：
   - `PlanningEvidenceAnalyzer.isHiddenSpoilerEvidence` 过度过滤了无物品泄漏的安全脱敏 `unknown_marker`（`hidden_progression_filtered`），导致缺少引用与未知声明 -> 保留安全红线存根并生成显式未知声明。
   - `AdventurePlanningService.collectCitedEvidenceIds` 遗漏 `item_usage`、`world_block`、`player_note_or_history` 及已隔离的 `public_guide_untrusted` 引用 -> 补齐引用同时用脱敏存根隔离不可信指南正文，且路线 `supportingEvidenceIds` 仍严禁引用不可信指南。
   - 通用快照解析补齐 `active_recipes`、嵌套改版配方对象、概率/部分机器配方、`world_block.blocks`（含 `block_facing_captured` / `mekanism_side_config_captured == false` 强制未就绪）与公开 `public_progression.entries`。
   - Turn 1 带通俗讲解诉求的选路提问在已有具体路线时保持 `PROPOSE_ONLY` + 四段式教学拆解，而非误降级为 `CLARIFY_ONLY`。
   - 补齐自然中文表达识别（`"能做什么"`、`"不想要工厂"`、`"换别的建议"`）。
3. **QA 二轮复核捕获 3 项边界缺陷**：
   - 中文序数正则将 `"第一章"` / `"第二阶段"` 误判为选第 1/2 个方案 -> 增加非路线量词负向先行断言排除。
   - 嵌套改版配方仅有 `inputs` + `recipe_id`/`overrides_vanilla` 而省略 `output` 字段时被丢弃 -> 通用回退推导产出 ID。
   - 无既有保存目标时的 `"调整计划"` / `"怎么调整"` 漏入直通路径 -> 纳入规划触发信号。

---

## 3. 架构观察与非阻断说明

1. **为什么 D-Planning 导出中的 `zh_local_zero_cloud_turns == 0`**：
   - 经逐案核对，`dp-facts-02`、`dp-facts-08`、`dp-player-07` 的 Turn 2 玩家输入均为 64–80 字的复合对话（同时包含新箱子材料询问、原因解释或今晚替代安排），因此 `PlanningIntentClassifier.isPureLocalSelectionOrPause` 合理将其交由完整对话链路回应，同时确定性地完成目标写入/暂停。
   - 纯本地短指令（`"选第二个"`、`"我选第二个"`、`"暂停当前目标"`）的 **0 云端推理快路径** 已在 `AdventurePlanningServiceTest`、`JavaTurnRuntimePlanningTest`、`J4PlanningFirstPlayableTest`（含真实 `AriaBridgeService` + Loopback HTTP 计数）和 `J4AdventurePlanningGameTests`（实机 `cloudHits=2`：Turn 1 = 1，Turn 2 `"我选第二个"` = 0，Turn 3 = 1）四层完整验证。
2. **历史 `reports/gametest/*` 基线恢复**：
   - 运行 `runGameTestServer` 会刷新既有 J3 / J3.2-T1 GameTest 报告中的耗时与时间戳；为避免污染前置里程碑文件，主控在确认 `14/14` 全过后通过 `git checkout -- reports/gametest` 还原了未变动的旧里程碑报告文件。
3. **与 D 组评测接口的唯一遗留差异**：
   - `validator.py` 的 `UNKNOWN_PROPOSED_ROUTE_ID` / `INVALID_ROUTE_SET` 要求输出命中仅存于 `oracle/*.json` 的私有 `route_id` 字符串；在禁止读取答案的前提下无法从 `cases/*.json` 映射。除该答案侧枚举外，全部 11 项机械门禁 `24/24` ZH 与 `10/10` EN 均为 `0` 错误。

---

## 4. 审查签收清单

- [x] 纯 Java 编译与全量单测 `--rerun-tasks`：`36` 类 / `348` 用例全过（`0` 失败、`0` 跳过）
- [x] 实机无头 NeoForge GameTest（22 模组 / MC 1.21.1）：`14/14` 全过（`5.797 s`，`0` 服务端错误）
- [x] 生产 JAR 构建与纯净性审计：`958,631 B`，Java 21 字节码，零测试数据/第三方类/密钥
- [x] `run_validation.sh --strict-stage2`：PASS（exit 0）
- [x] `validator.py` 外部机械复核：24 ZH & 10 EN 在全部 11 项非答案侧机械门禁 `0` 错误（EN `10/10` 真实切换英文输入且非复制）
- [x] 边界保护：未改动 B 组配方/索引、D 组冻结文件、`narrative-v1`、原工作树 `/home/wangziyi_google_com/aria`；未 push / 未 PR / 未使用真实 Key
- [ ] *显式留待后续里程碑*：真实云端 LLM 实测、`S1–S5` 语义评分、客户端桌面实机 GUI 体验
