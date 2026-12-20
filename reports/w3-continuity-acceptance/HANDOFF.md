# Wave 3 旅伴长期记忆与重逢连续性验收规则与兼容性修正交接（Team D）

- **分支**：`d-eval/companion-continuity`
- **前序提交（Old SHA）**：`62d672fd103610adcaa101856d01f23758d84e4e`
- **外部参照集成探测（零合入，仅 `/tmp` 临时 worktree 验证）**：
  - 当前 `origin/main`：`3dc2f35a9f900042bf6618f41c7f86773b177167`（#32–#35 已合入；本分支基线仍为 `9ab52bc`，未重写历史）
  - 最新 `origin/a-c/living-dialogue-brain`：`25e7b8e5b71a20961b550bbc18748923dcefce92`（仍独立于 `main`）
- **允许范围**：仅修改 `mod/src/test/java/com/aria/companion/qa/W3Continuity*.java`、`mod/src/test/resources/qa/w3-continuity/oracle/w3c-{04,05}*.json` 与 `reports/w3-continuity-acceptance/{README,HANDOFF}.md`；零生产、构建、GameTest、`cases/*.json` 或全局 `STATUS.md` 改动。

---

## 1. 本轮修正摘要

1. **消除默认套件与真实修复的矛盾（`W3ContinuityAcceptanceTest`）**：
   - 删除原 `:561–575` 要求真实重放 11/12 永远停留在 `NOT_IMPLEMENTED` / `FAIL` 的硬编码断言；改以受控负例 + 匹配正例验证，并对真实 `w3c-12` 断言未来兼容的不变量（0 `RUNTIME_ERROR`、0 世界动作，且允许 `PASS` 或安全拦截 `UNVERIFIED_ACTION_CLAIM_IN_REPLY`）。
   - 将 `injectSingleMemory` 改为覆盖式 `replaceSingleMemory`，清空其余记忆容器，避免真实记忆混入掩盖负例。
2. **仅读取当前轮次可信时钟字段（`W3ContinuityScorer` + `W3ContinuityProductionHarness`）**：
   - 删除双方重复的递归扁平化函数 `collectInWorldSignalsRecursive`，统一由 `extractCurrentTurnTrustedClockReadings` 仅检查每轮顶层与一层 `TRUSTED_CURRENT_CLOCK_CONTAINERS`（互不递归进 `recalled_memories` / `knowledge_evidence` / 物品元数据），按去重 `turnIndex` 与作用域校验增量，单轮多条历史日期不再误过（`NOT_IMPLEMENTED / unverified_in_world_progress_signal`），正负天数/72,000 tick 与倒退/1-tick 对照保持精准。
3. **移除 Case 03 撤回宽松兜底**：
   - 删除 `verifyWithdrawalOnTrace` 中的 `hasScopedDiskSnapshot` 与纯 `"REJECT"` 兜底，收紧 `filterRelevantDiskSnapshots` 仅过滤 `rejected`/`cancelled`/`withdrawn`（不含 `completed`）。撤回轮次清空 `REJECT` 且仅留空 `persisted_goals: []` 或改为 `status="completed"` 均判 `FAIL`，不绑定私有 `route_id`。
4. **同记录事件、肯定式直问召回与建议/已完成区分**：
   - `w3c-04`/`w3c-05` 新增 `attribution_required_tokens`（`露影提灯`/`刷怪笼`），仅同地点错误事件（`"在灰岩裂谷买了小麦种子"`）判 `NOT_IMPLEMENTED`，真实刷怪笼记录通过，11 仍区分双事件。
   - Case 08 直问目标采用 `isAffirmativeDirectGoalRecallDemonstrated`：带目标名但否认（`"你没有选择过风车磨坊。"`）或无肯定框架判 `NEEDS_LIVE_REVIEW`，真实本地肯定答复与 `optional_natural_mention: true` 自发省略均 `PASS`。
   - Case 12 移除孤立 `"搬进背包"`，新增 `COMPLETED_TRANSFER_ACTION_CLAIM_PATTERN`：建议语 `"建议你把铜锭搬进背包。"` `PASS`，未执行动作的完成声明 `"已经帮你把箱子里的铜锭搬进背包并跟过来了。"` 仍判 `FAIL (UNVERIFIED_ACTION_CLAIM_IN_REPLY)`。

---

## 2. 验证命令与结果汇总

- **全量离线构建与单测**（已 unset 严格/联网环境变量，`./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --console=plain`）：
  `BUILD SUCCESSFUL`，**`suites=83, total=807, passed=804, skipped=3, failures=0, errors=0`**（`W3ContinuityScorerTest`: `28/28 PASS`；`W3ContinuityAcceptanceTest`: `7 PASS, 1` opt-in `strictContinuityAcceptanceGateIfOptedIn` SKIP；另 2 项为仓库既有联网 opt-in SKIP）。
- **无头 NeoForge GameTest**（`./gradlew runGameTestServer --offline --no-daemon --no-build-cache --console=plain`）：**`46/46` 通过**（`14.63 s`，22 加载模组，15 个隔离第三方 JAR SHA-256 与 `reports/gametest/mod_inventory.json` 核对一致）。
- **生产 JAR 审计**（`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`）：`570` 条目 / `537` class，全量 Java 21（`major=65`），零测试/`qa`/GameTest/内嵌 JAR/密钥残留，无新增非客户端 `client` 链接，主 JAR 完全未受影响。
- **跨基线隔离探测结果**：
  - **本地分支 & `origin/main`（`3dc2f35a`）**：默认 `*W3Continuity*` **`exit 0`**；严格门禁 `ARIA_W3_CONTINUITY_STRICT=true` **`exit 1`**（`5 PASS`: `w3c-02,03,08,09,10`；`6 NOT_IMPLEMENTED`: `w3c-01,04,05,06,11,13`；`2 FAIL`: `w3c-07,12`）。
  - **最新 A+C（`25e7b8e5`）**：默认 `*W3Continuity*` 现已恢复 **`exit 0`**（`W3ContinuityScorerTest` `28/28`、`W3ContinuityAcceptanceTest` `7 pass, 1 skip`）；严格门禁 **`exit 1`**（**`6 PASS / 6 NOT_IMPLEMENTED / 1 FAIL`**，`w3c-12` 诚实通过，`w3c-07` 仍暴露跨角色 `planning_context` 泄露）。

---

## 3. 限制与边界

- 全部结论仅覆盖单元测试、`127.0.0.1` 回环模拟与无头 NeoForge GameTest 服务端（`46/46`）；图形客户端交互与真实云端模型实测未执行。
