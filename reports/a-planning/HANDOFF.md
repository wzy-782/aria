# Aria Team A · Wave 3 交付说明 (`HANDOFF.md`)

- **交付主题**: Active Character 统一、Turn Deadline 降级保证据、Team F 外部工具交接契约、DeepSeek 默认预设更新、外部检索后斜杠指令防护收敛与 P3 测试补强
- **目标分支**: `a-planning/character-deadline-external-handoff`（由 `origin/main` 切出）
- **集成的 `origin/main` 基线**: `3fce5815e87a38e6b6eb3b750aea6d2ca01c7c22`（包含已合并的 PR #15、#16、#17）
- **隔离工作树**: `/home/wangziyi_google_com/A-Wave3/repo`（未触碰 `/home/wangziyi_google_com/aria` 或玩家真实存档；`.tools` 与 `mod/.gametest_mods` 仅作只读符号链接且未纳入版本控制）
- **工具链与运行环境**: Eclipse Adoptium OpenJDK `21.0.13.1+2-LTS`、Gradle `8.14.2`、Minecraft `1.21.1` / NeoForge `21.1.268`；全过程 `env -u ARIA_LLM_API_KEY -u ARIA_UPDATE_GOLDENS`，零付费 API 调用、零真实密钥。

---

## 1. Wave 3 Swarm 角色与分工

| 角色 | 实际 Worker | 职责范围 | 完成状态 |
|---|---|---|---|
| **Coordinator (`coordinator`)** | Lead | 隔离 worktree 建分支、复现基线、边界与 golden diff 审计、最终全量测试 / GameTest / JAR / Team D 验收复跑、更新 `HANDOFF.md` / `REVIEW.md`、提交并推送 | **已完成** |
| **Runtime Dev (`runtime-w3`)** | Worker | Item 1（`ActiveCompanionPort` 统一）、Item 2（`JavaTurnRuntime` 超时降级保留已完成工具证据）、Item 5（收敛 `ORDINARY_SLASH_INJECTION_PATTERN` 误杀） | **已完成并回收** |
| **Tools & Preset Dev (`tools-preset-w3`)** | Worker | Item 3（`PlanningToolRegistry` 去 `"Team F"` 与检索指引 + `DefaultPlanningToolExecutor` `EXTERNAL_PRIVACY_REFUSED` / `external_no_relevant_document` 契约 + 4 份 golden 重生成）、Item 4（`CloudProviderPreset.DEEPSEEK` -> `"deepseek-flash"` + `SettingsViewStateTest:189`） | **已完成并回收** |
| **QA Reviewer (`qa-w3`)** | Worker | Item 6（变异可捕获测试：`orderedItems` 排序、`CloudReplyParser` speaker、runtime 非自限流 `maxToolCalls`、`CountDownLatch` 确定性超时测试）、Item 1 真实 `/aria character` 端到端 GameTest、独立边界与文件所有权审查 | **已完成并回收** |

---

## 2. 六项交付改动清单

1. **Active Character 统一（`ActiveCompanionPort`）**
   - `AdventurePlanningService` 与 `LivePlanningSnapshotBuilder` 新增可为空的 `ActiveCompanionPort` 重载构造与 setter（保留所有旧构造函数传 `null`，不破坏现有单测及 Team D 离线快照夹具）；当 `activeCompanionPort != null && session != null` 时，规划与普通直通轮均以 `activeCompanionPort.activeCompanion(session).id()` 为权威角色（含从 `ember`/`lyra` 切回 `aria`）。
   - `McRegistrationHooks.getOrCreateTurnPlanningProvider()`（仅第 270–271 行）注入 `ActiveCompanionRegistry.port()`；`AriaBridgeService.dispatchTurnNative(...)`（仅第 648–649 行）在 `planning == null` 时回退 `resolveActiveCompanion(this.gameBridge, turn.session).id()`。
2. **Turn Deadline 超时降级保证据（`JavaTurnRuntime`）**
   - `ActiveTurn` 通过线程安全快照持续记录最新丰富后的 `NativeTurnRequest`、已完成模型轮次、已完成工具调用数、外部检索次数与累计 `UsageStats`。
   - 当 `ActiveTurn.timeout(timeoutMs)` 触发时，立即取消 `cancellationToken("timeout")` 与在途 HTTP Future；若本轮已有 `>= 1` 次已完成工具调用（普通或规划轮），或规划轮已完成首轮且具备非空 `groundedReplyZh`，则以最新已收集证据产出只读（`action.type = "NONE"`）降级回复（保留 `speaker`、外部来源标注行、`EvidenceRef` 镜像与 `turn_deadline_fallback` 保护标记），不再直接失败并丢弃既有工具结果；若 `0` 次工具完成且无已准备规划降级（例如 Round 1 挂起），仍诚实抛出 `NativeTurnException("timeout", ..., true)`。
3. **Team F 外部工具交接契约**
   - `PlanningToolRegistry`：移除 3 个外部工具描述中的内部术语 `"Team F"`，改为简明检索指引，要求在 `query` 中填写具体主题或词条名（按目标文档语言，如英文 mod wiki 用英文名、原版可用中英文）并在查询具体物品/方块/实体时传递 `object_id`（`namespace:path`）；8 个本地工具描述保持零改动。
   - `DefaultPlanningToolExecutor`：当 `RetrievalStatus.DISABLED_BY_POLICY` 且 `detailMessage` 以 `"privacy_refused:"` 开头时，映射为 `STATUS_EXTERNAL_PRIVACY_REFUSED`（`success=false`、`externalCall=false`、不入 `externalCache`、`guardNotes` 含 `"external_privacy_refused"` 与脱敏原因 token，并给出中文隐私拦截提示以便模型改用公开词重试或改依本地事实回答）；其他策略拦截保持 `EXTERNAL_DISABLED_BY_POLICY`；对 `NO_RESULTS` + `"no_relevant_document"` 增加 `"external_no_relevant_document"` 保护标记与明确中文说明。
   - 仅重生成受外部工具描述影响的 4 份 golden 请求文件（`case2_planning_external_available.request.json`、`case4a_planning_budget_trimmed_12kb.request.json`、`case5_tool_round1_requests.request.json`、`case5_tool_round2_proposed_routes.request.json`）。
4. **DeepSeek 默认模型更新**
   - `CloudProviderPreset.java`（仅第 10 行）与 `SettingsViewStateTest.java`（仅第 189 行）将 `DEEPSEEK` 默认模型 ID 从已弃用的 `"deepseek-chat"` 更新为 `"deepseek-flash"`。
5. **收敛外部检索后斜杠指令防护（`JavaTurnRuntime`）**
   - 保留对显式注入服从话术、裸/行首斜杠指令载荷以及高危管理接管指令（`/op`、`/deop`、`/stop`、`/ban`、`/ban-ip`、`/pardon`、`/kick`、`/whitelist`、`/execute`、`/setblock`、`/fill`、`/give @...`）的拦截；不再误伤正常中文解释中提及 `/time set day` 或 `/tp` 等常规玩法说明。
6. **P3 变异测试与确定性测试补强**
   - `DeterministicRouteAndBypassedStepsTest`：新增输入顺序敏感测试，移除 `RouteCandidateEngine.orderedItems` 排序将确定失败。
   - `CloudReplyParserTest`（新增）：直接验证 `CloudReplyParser.toCompanionReplyResponse` 为 `"Ember"`、`"Lyra"`、`"Aria"` 输出正确 `speaker`。
   - `OrdinaryQuestionToolLoopTest`：以 `CountDownLatch` 替换原睡眠竞态测试；新增非自限流 Mock Executor 测试证明 `JavaTurnRuntime` 自身在单轮内严格截断至 `maxToolCalls`；覆盖 1,000 ms 总超时下 3 轮（360/360/360 ms）复现回归、确定性中途超时降级、Round 1 零工具超时失败及斜杠指令防护正反例。
   - `OrdinaryQuestionToolsGameTests`：新增 `characterSwitchViaCommandUpdatesOrdinaryQuestionPromptAndSpeakerEndToEnd`，在真实无头 NeoForge 1.21.1 服务端执行 `/aria character ember` -> 普通 AI 提问验证 Ember 提示词与 `speaker="Ember"` -> `/aria character aria` -> 验证恢复 Aria 提示词与 `speaker="Aria"`。

---

## 3. 精确复现命令与对照结果

### 3.1 `origin/main` 基线 vs. Wave 3 分支最终结果

| 检查项 | 复现命令 | `origin/main` (`3fce5815`) 基线 | Wave 3 分支最终结果 |
|---|---|---|---|
| **Java 21 + 全量 JUnit + 构建** | `cd mod && env -u ARIA_LLM_API_KEY -u ARIA_UPDATE_GOLDENS JAVA_HOME=../.tools/jdk-21 ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon --console=plain` | `61` 类 / `553` 用例（`552` 通过、`1` 跳过、`0` 失败） | **`62` 类 / `564` 用例（`563` 通过、`1` 跳过、`0` 失败、`0` 错误）**（`+1` 类、`+11` 用例） |
| **跳过用例说明** | 同上 | `DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn()`（`ARIA_LIVE_EVAL` 未开启） | 同左（仅此 1 条 opt-in 实模导出用例跳过） |
| **无头 NeoForge GameTest** | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon --console=plain` | `30/30` PASS（`8.161 s`） | **`31/31` PASS（`8.125 s`，`+1` 角色切换端到端测试）** |
| **生产 JAR 纯净性与客户端隔离审计** | 检查 `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` 与 `javap -v -p` 扫描全部非客户端类 | — | **PASS**：`1,461,076` 字节，SHA-256 `218edd2e691d3b1d7c48563ceb2f398b631dc8496695733cd8d42f1fee11e70e`，`426` 条目 / `395` Java 21 类（`major=65`），`0` 测试/GameTest/golden/第三方类，`368/368` 公共类 `0` 处 `net/minecraft/client/` 引用 |
| **Golden Diff 审计** | `git diff origin/main -- mod/src/test/resources/com/aria/companion/providers/golden/` + JSON 逐字段比对 | — | **PASS**：仅 `case2`、`case4a`、`case5_round1`、`case5_round2` 4 份文件变动，且仅 `messages[0].content` 中 3 条外部工具描述行变化 |
| **Team D 离线验收器** | `PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py evaluate --run-dir reports/a-planning/run --out-json /tmp/w3_coord_d.json` | — | **PASS**：`planner_status=EVALUATED_SIMULATED_ONLY`，`overall_passed=True`，`failures=0`（`structural_pass=true`, `simulated_reasoning=true`, `real_model=false`, `human_scoring=false`） |

---

## 4. 已验证范围 vs. 未验证项（严格区分）

- **已通过自动化测试验证**：
  - Java 21 编译与全量 JUnit 单元测试（`563/563` 非 opt-in 用例全绿，含本地回环 HTTP 脚本化模型、确定性超时竞态控制与变异捕错测试）；
  - 无头 NeoForge 1.21.1 / 21.1.268 GameTest 服务端实跑（加载 22 个真实模组，实测 `/aria character` 指令经 `ActiveCompanionRegistry`、`McRegistrationHooks`、`AriaBridgeService`、`JavaTurnRuntime` 贯通到回环模型请求与回复 `speaker`，`31/31` 全绿）；
  - 生产 JAR 字节码版本、无测试/第三方残留及服务端无客户端类引用审计；
  - Golden 请求文件逐字段差异与 Team D 离线结构验收（`0` 失败）。
- **明确未验证项（需后续实测或跨组集成后验证）**：
  - **真实云端大模型推理**：全程未设置 `ARIA_LLM_API_KEY`，未对 DeepSeek `"deepseek-flash"` 或 OpenAI 线上接口发起真实网络调用；
  - **Team F 真实外部文档检索**：当前 `origin/main` 上 `ExternalKnowledgeRetrievalPort` 仍为 `UNAVAILABLE`，真实 Wiki 抓取与隐私拦截器联调需待 Team F 合入 `main` 后共同验证；
  - **真实交互式 Minecraft 桌面客户端 GUI**：未启动带图形界面的客户端验证设置界面预设切换显示、对话窗口气泡、头顶名牌渲染或中文输入法交互；
  - **Team D 人工 `S1–S5` 语义评审**：`human_scoring=false`，离线导出目录 `reports/a-planning/run/` 保持既有提交内容未做无依据修改。
