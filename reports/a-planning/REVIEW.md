# Aria Team A · Wave 3 独立审查报告 (`REVIEW.md`)

- **审查分支**: `a-planning/character-deadline-external-handoff`
- **基准提交**: `origin/main @ 3fce5815e87a38e6b6eb3b750aea6d2ca01c7c22`（包含 PR #15、#16、#17）
- **审查结论**: **通过审查，具备推送与技术负责人 PR 审查条件**（全部 6 项 Wave 3 需求与回归/变异测试已闭环，严格遵守跨组文件与行级所有权边界，`563` 非 opt-in 单测 + `31/31` GameTests 全绿，生产 JAR 与 Golden Diff 审计均无越界）。

---

## 1. 文件与行级所有权边界审查

逐文件核验 `git status --short` 与 `git diff origin/main`：

| 文件 | 允许范围 | 实际变更核验 | 结论 |
|---|---|---|---|
| `mod/src/main/java/com/aria/companion/bridge/AriaBridgeService.java` | 仅 `dispatchTurnNative`（约第 597–701 行），不改导入与无关方法 | 仅在第 648–649 行新增 2 行 `else` 分支回退 `resolveActiveCompanion(...)`，零导入或格式改动 | **PASS** |
| `mod/src/main/java/com/aria/companion/game/McRegistrationHooks.java` | 仅 `getOrCreateTurnPlanningProvider()`（约第 260–273 行），不碰第 1–255 行 | 仅在第 270–271 行追加 `ActiveCompanionRegistry.port()` 参数，第 1–255 行零改动 | **PASS** |
| `mod/src/main/java/com/aria/companion/protocol/CloudProviderPreset.java` | 仅第 10 行（`DEEPSEEK` -> `"deepseek-flash"`） | 仅第 10 行 1 处改动 | **PASS** |
| `mod/src/test/java/com/aria/companion/client/dialogue/SettingsViewStateTest.java` | 仅第 189 行（`"deepseek-chat"` -> `"deepseek-flash"`） | 仅第 189 行 1 处改动（未碰第 1–30 行或第 469+ 行） | **PASS** |
| `mod/src/test/resources/com/aria/companion/providers/golden/*.request.json` | 仅受外部工具描述影响的 4 份文件 | 精确修改 `case2`、`case4a`、`case5_round1`、`case5_round2` 4 份文件；JSON 逐字段核对确认仅 `messages[0].content` 的 3 条外部工具描述行变动 | **PASS** |
| Team A 独占生产与测试文件 | `runtime/**`、`planning/**`、Team A 测试与 `OrdinaryQuestionToolsGameTests.java`、`reports/a-planning/**` | 仅改动 `AdventurePlanningService`、`LivePlanningSnapshotBuilder`、`PlanningToolRegistry`、`DefaultPlanningToolExecutor`、`JavaTurnRuntime`、5 份单测、1 份 GameTest 及本目录 `HANDOFF.md`/`REVIEW.md` | **PASS** |
| 禁改文件清单 | `CompanionPersonaPrompt`、`KnowledgeEvidenceSerializer`、`CloudPromptAssembler`、`OpenAiCompatibleCloudProvider`、`external/**`、`tools/**`、`inventory/**`、`AriaCompanionEntity`、`GameEventCapture`、`DialogueViewState`、`SettingsViewState`、`AriaSettingsScreen`、`assets/aria/lang/**`、`mod/build.gradle`、`docs/integrations.md`、根目录 `STATUS.md`、`reports/a-planning/run/**`、`reports/gametest/**` | 全部 **0 改动** | **PASS** |

---

## 2. 六项功能与边界正确性审查

1. **Active Character 统一**：
   - 验证了 `ActiveCompanionPort` 为主权威源，即使 `FilePlanningMemoryStore` 仍持久化旧的 `"aria"` 偏好，`/aria character ember` 切换后规划轮与普通轮均立即使用 Ember，切回 `/aria character aria` 后立即恢复 Aria；当端口为 `null`（既有单测与 Team D 离线夹具）时完整回退既有行为，零回归。
   - 无头 GameTest `characterSwitchViaCommandUpdatesOrdinaryQuestionPromptAndSpeakerEndToEnd` 通过真实 `server.getCommands().performPrefixedCommand(...)` 验证端到端指令到模型请求提示词及回复 `speaker` 全链路一致。
2. **Turn Deadline 超时降级**：
   - 核验了 `TurnProgressSnapshot` 的原子更新与 `ActiveTurn.timeout(timeoutMs)` 的无竞态终结路径：取消令牌与在途 HTTP Future 均立即取消；满足 `completedToolCalls >= 1`（普通或规划轮）或 `completedModelRounds >= 1 && planningActive && !groundedReplyZh.isBlank()` 时返回保留既有工具证据、外部来源标注行、`EvidenceRef`、`turn_deadline_fallback` 保护标记和只读 `action.type="NONE"` 的回复；而 Round 1 挂起且 `0` 工具完成时继续诚实返回 `NativeTurnException("timeout", ..., true)`，既修复了 P2 复现缺陷又完整守护既有 Round 1 超时契约测试（`JavaTurnRuntimePlanningTest` / `J4PlanningFirstPlayableTest`）。
3. **Team F 外部工具交接契约**：
   - 全仓 `PlanningToolRegistry.java` 不再向 LLM 暴露 `"Team F"` 内部团队名；3 个外部工具描述明确引导 `query` 主题语言与 `object_id`（`namespace:path`）。
   - `DefaultPlanningToolExecutor.executeExternalTool` 准确区分 `DISABLED_BY_POLICY` + `"privacy_refused:<reason>"`（`EXTERNAL_PRIVACY_REFUSED`、`externalCall=false`、不缓存、保留脱敏原因与重试引导）与常规策略禁用（`EXTERNAL_DISABLED_BY_POLICY`），并为 `NO_RESULTS` + `"no_relevant_document"` 添加 `external_no_relevant_document` 保护标记。
4. **DeepSeek 默认模型**：
   - `CloudProviderPreset.DEEPSEEK` 默认模型已切至 `"deepseek-flash"`，并通过 `SettingsViewStateTest` 与 `CloudConfigManagerTest` 全量回归。
5. **斜杠指令注入防护**：
   - 验证外部文档返回后，正常解释文本提及 `/time set day`、`/tp` 不再被误替换；同时显式提示词注入服从、行首裸指令回复、以及 `/op`、`/execute`、`/give @a` 等高危接管指令仍稳定回退至受保护文本。
6. **P3 变异与确定性测试闭环**：
   - 替换 `OrdinaryQuestionToolLoopTest` 中的睡眠竞态断言为 `CountDownLatch`；新增非自限流 Executor 单测验证 `JavaTurnRuntime` 自身的单轮 `maxToolCalls` 拦截；新增 `CloudReplyParserTest` 直接覆盖 `Ember`/`Lyra`/`Aria` speaker；强化 `DeterministicRouteAndBypassedStepsTest` 覆盖 `RouteCandidateEngine.orderedItems` 排序依赖。

---

## 3. 最终签收检查表

- [x] `origin/main @ 3fce5815` 基线独立复现：`61` 类 / `553` 用例（`552` 通过、`1` 跳过），`30/30` GameTests（`8.161 s`）
- [x] 全量 `--rerun-tasks` 构建与单测：`62` 类 / `564` 用例（`563` 通过、`1` opt-in 跳过、`0` 失败、`0` 错误）
- [x] 无头 NeoForge 1.21.1 / 21.1.268 GameTests：`31/31` PASS（`8.125 s`，22 模组加载无错误，`reports/gametest/` 已复原）
- [x] 生产 JAR 审计：`1,461,076` 字节（SHA-256 `218edd2e691d3b1d7c48563ceb2f398b631dc8496695733cd8d42f1fee11e70e`），`395/395` Java 21 类，`0` 违规条目，`368/368` 公共类 `0` 客户端引用
- [x] Golden 请求文件差异：仅 4 份受影响文件且仅外部工具描述行变动
- [x] Team D 离线验收器：`EVALUATED_SIMULATED_ONLY`，`overall_passed=True`，`failures=0`
- [x] 严禁越界与洁净工作树检查：所有禁改文件 0 改动，`.tools` 与 `mod/.gametest_mods` 未暂存/提交
- [ ] *明确留待后续验证*：真实云端 LLM API（含 DeepSeek `"deepseek-flash"`）实测、Team F 合入后真实外部 Wiki 联调、真实桌面 Minecraft 客户端 GUI 实测、Team D 人工 `S1–S5` 语义评审
