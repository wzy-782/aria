# Aria A · 动态冒险规划与目标记忆 — 交付与移交说明 (`HANDOFF.md`)

- **分支**: `a-planning/first-playable`
- **隔离工作树**: `/home/wangziyi_google_com/A-Planning/repo`（未修改 `/home/wangziyi_google_com/aria` 正在运行 B 组任务的原工作树）
- **审定基线 (`HEAD`)**: `23b7233785b08634a4c9d08700b73827f14efa40`（`wzy-782/aria` `origin/main`）
- **目标平台**: 纯 Java 21（`21.0.13.1+2-LTS`）、Minecraft `1.21.1` / NeoForge `21.1.268`、Gradle `8.14.2`（生产核心零 Python / Node / 外部后端依赖）
- **本轮约束核对**: 全程仅本地改动，未 push / 未提 PR / 未合并 / 未发布，未使用付费 API 或真实 Key（全命令 `env -u ARIA_LLM_API_KEY`），未修改 B 组配方/知识索引、D 组冻结材料（`reports/d-planning/`）、`design/narrative-v1/` 或 E–H 目录。
- **补充资料来源说明**: 独立目录中不存在 A 组 `START.txt` / `input/`，已从本会话随附 `input.zip` 解包并只读查阅 `Aria-Module-05-Narrative.md`（模块 5.9）与 `Aria-Module-06-Art-and-Interaction.md`（模块 6.5），其余约束以仓库 `23b72337` 中已合入文档为准。

---

## 1. 实际分工与角色记录

| 角色 | 实际 Worker / 会话 ID | 独占负责范围 | 完成状态 |
|---|---|---|---|
| **A 主控 (`coordinator`)** | Lead (`16ed73a7-fbc0-4c04-aaeb-a1a6961a45e5`) | 独立 worktree、冻结 `docs/j4_contract.md` 与 `protocol/*` 共享契约、生产接线 (`AriaBridgeService`, `McRegistrationHooks`)、实机 `@GameTest` (`J4AdventurePlanningGameTests`)、全量构建/JAR 审计、`STATUS.md`、`HANDOFF.md`、`REVIEW.md` | **已完成并验收** |
| **PLAN (`plan-a`)** | `c7357004-39fb-4fc1-b01b-a639f1c9f49a` | `mod/src/main/java/com/aria/companion/planning/*`（9 个类）及 `AdventurePlanningServiceTest` | **已完成并退出**（24/24 单测通过） |
| **MEMORY (`memory-a`)** | `8c53bf71-dc6f-4c58-a1b2-f56dec4ee898` | `mod/src/main/java/com/aria/companion/memory/*`（4 个类）及 `FilePlanningMemoryStoreTest` | **已完成并退出**（10/10 单测通过） |
| **RUNTIME (`runtime-a`)** | `1a49682f-4b6e-4fcc-9a57-44d38a730b1d` | `PlanningOutputVerifier`、`JavaTurnRuntime`、`OpenAiCompatibleCloudProvider`、`OfflineTestModelProvider` 及 4 个测试类 | **已完成并退出**（59/59 目标单测通过） |
| **QA (`qa-a`)** | `861b349e-a38a-473f-8728-44c5b94a6f35` | `J4PlanningFirstPlayableTest`、`DPlanningEvalExportTest`、`reports/a-planning/run/{zh,en,manifest.json}`、`reports/a-planning/QA_REPORT.md` | **已完成并退出**（11/11 E2E + 24 ZH / 10 EN 导出与审计） |

---

## 2. 首版可玩闭环实现与架构摘要

完整打通第一条游戏中可实际运行的动态冒险规划流程：

1. **「刷完地牢后，我现在能干嘛？」**：
   - `AriaBridgeService` 在后台线程准备 `TurnEvidenceBundle` 后调用 `AdventurePlanningService.preparePlanningTurn(...)`；直接配方/数量/加热/概率/诊断/箱内查询保持 J3/J3.2 原路径不强行规划；泛问或战利品规划触发受限本地只读富化（`PlanningQueryBudget` 显式上限：`12` 次调用 / `12` 个物品候选 / `3` 条路线 / `12,288` B 上下文 + 截断信号）。
   - `RouteCandidateEngine` 基于真实已加载配方、随身物品、已核实箱子、公开进度与玩家明确偏好生成 `1–3` 条有证据路线（优先日常玩法收益，其次投入/风险、保留的前置与 1 个立即可验证步骤；教学拆解按「输入 -> 处理 -> 输出 -> 仍需人工部分」；严格分离六态可行性：`PARTIAL` 不推导出可运行，消耗件仅省一次，未开箱时 `countedAccessible == null`）。
   - 首轮强制 `PROPOSE_ONLY`，`persistedGoalId == null`，候选仅存当前会话内存（`SessionProposalState`），**零磁盘目标写入**。
2. **玩家选定（「第二个」/「我选第二个」）**：
   - `GoalLifecycleEvaluator` + `ProposalSelectionResolver` 严格按当前会话实际展示顺序绑定（无有效提议或越界或含糊表述时退回 `CLARIFY_ONLY`，绝不误写）；存在进行中目标时未显式确认替换不静默覆盖。
   - 明确本地选择/暂停走 `JavaTurnRuntime` 零云端快路径（`handleLocallyWithoutCloud == true`，**`0` 次云端推理请求**），仅在未取消、未过期的校验完成路径下通过 `FilePlanningMemoryStore.applyGuardedMutation(...)` 原子落盘。
3. **重启仍记得 & 捡到机器再问更新建议**：
   - `FilePlanningMemoryStore` 按 `(saveId, playerUuid)` SHA-256 隔离落盘（`schemaVersion = 1`，`FileChannel.force(true)` + 原子替换 + 损坏文件隔离恢复）。重启后已确认目标保留，临时会话候选自动清空。
   - 玩家捡起或拆掉机器、开箱、读档、移动、收信、等待等被动事件均**零云端调用**；玩家再次提问时，重新核查已确认目标并给出「继续 / 调整 / 暂缓」建议而不静默覆盖原目标，同时严格区分「随身持有机器」与「已放置 / 已供能 / 当前可运行」。

---

## 3. 变更与新增文件清单

### 3.1 修改的既有文件（11 个，均在 A 主控/RUNTIME 授权范围内）
- `STATUS.md`
- `mod/src/main/java/com/aria/companion/protocol/AriaProtocolModels.java`
- `mod/src/main/java/com/aria/companion/protocol/NativeTurnRequest.java`
- `mod/src/main/java/com/aria/companion/bridge/AriaBridgeService.java`
- `mod/src/main/java/com/aria/companion/game/McRegistrationHooks.java`
- `mod/src/main/java/com/aria/companion/runtime/JavaTurnRuntime.java`
- `mod/src/main/java/com/aria/companion/providers/OpenAiCompatibleCloudProvider.java`
- `mod/src/main/java/com/aria/companion/providers/OfflineTestModelProvider.java`
- `mod/src/test/java/com/aria/companion/protocol/ProtocolContractTest.java`
- `mod/src/test/java/com/aria/companion/providers/OpenAiCompatibleCloudProviderTest.java`
- `mod/src/test/java/com/aria/companion/providers/OfflineTestModelProviderTest.java`

### 3.2 新增文件
- **契约与文档**:
  - `docs/j4_contract.md`（`v1.6.0-java-j4`）
  - `reports/a-planning/QA_REPORT.md`
  - `reports/a-planning/HANDOFF.md`
  - `reports/a-planning/REVIEW.md`
- **共享协议（15 个）**:
  - `mod/src/main/java/com/aria/companion/protocol/{InventoryAccountingRow,PendingMemoryMutation,PersistedGoalRecord,PlannedRouteCandidate,PlanningCompanionId,PlanningEvidenceItem,PlanningGoalAction,PlanningGoalStatus,PlanningMemoryPort,PlanningQueryBudget,PlanningTurnBundle,PlayerPreferenceProfile,RouteFeasibilityState,SessionProposalState,TurnPlanningProvider}.java`
- **规划引擎（9 个）**:
  - `mod/src/main/java/com/aria/companion/planning/{AdventurePlanningService,GoalLifecycleEvaluator,LivePlanningSnapshotBuilder,PlanningEvidenceAnalyzer,PlanningIntentClassifier,PlanningQueryBudgetTracker,PlanningReplyFormatter,PlanningSnapshotInput,RouteCandidateEngine}.java`
- **目标与偏好记忆（4 个）**:
  - `mod/src/main/java/com/aria/companion/memory/{FilePlanningMemoryStore,PlanPersistenceGuard,PlanningMemoryCodec,ProposalSelectionResolver}.java`
- **运行时输出校验（1 个）**:
  - `mod/src/main/java/com/aria/companion/runtime/PlanningOutputVerifier.java`
- **测试与实机 GameTest（7 个）**:
  - `mod/src/test/java/com/aria/companion/planning/AdventurePlanningServiceTest.java`
  - `mod/src/test/java/com/aria/companion/memory/FilePlanningMemoryStoreTest.java`
  - `mod/src/test/java/com/aria/companion/runtime/PlanningOutputVerifierTest.java`
  - `mod/src/test/java/com/aria/companion/runtime/JavaTurnRuntimePlanningTest.java`
  - `mod/src/test/java/com/aria/companion/qa/J4PlanningFirstPlayableTest.java`
  - `mod/src/test/java/com/aria/companion/qa/DPlanningEvalExportTest.java`
  - `mod/src/gametest/java/com/aria/companion/gametest/J4AdventurePlanningGameTests.java`
- **可移交 D 组的评测导出目录（35 个文件）**:
  - `reports/a-planning/run/zh/<id>.json`（24 份）
  - `reports/a-planning/run/en/<id>.json`（10 份，严格仅切换英文等价输入，0 份复制中文）
  - `reports/a-planning/run/manifest.json`

> **本地只读工具链软链接说明**: 工作树根下 `.tools` 与 `mod/.gametest_mods` 为指向原工作树只读 JDK 21 与 GameTest 模组目录的软链接（因 `.gitignore` 末尾含 `/` 仅匹配目录，在 `git status --short` 中显示为 `?? .tools`、`?? mod/.gametest_mods`），**禁止提交**，但保留它们可使复现命令在 `/home/wangziyi_google_com/A-Planning/repo` 直接运行。

---

## 4. 证据分层与可复现验证结果

严格区分文档审阅、静态审查、确定性自动化单测、透明模型模拟测试、实机无头 NeoForge GameTest 与未实测边界：

| 证据层级 | 复现命令（均在 `/home/wangziyi_google_com/A-Planning/repo`，`ARIA_LLM_API_KEY` 未设置） | 实际结果 | 边界与说明 |
|---|---|---|---|
| **文档与静态边界检查** | `git diff --name-only -- reports/d-planning mod/src/main/java/com/aria/companion/game/recipe ...` + JAR 字节码审计脚本 | **PASS**：B/D/原工作树 0 修改；生产 JAR `958,631 B`（SHA-256 `8f21734eb37b2d15a8b9a18b72c97c1dcd4388b0b918f9d0d229461a07d03f0c`），`307` 条目 / `280` 个 Java 21 类（`major=65`），`0` gametest/`d-planning`/`.py`/`.js`/第三方类/密钥文件，`0` 公共类引用 `net.minecraft.client.*` | 仅证明构建产物纯净与代码边界合规 |
| **自动单测（纯 Java 确定性）** | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon` | **PASS（exit 0，35s）**：**`36` 个测试类 / `348` 个用例全过（`0` 失败、`0` 错误、`0` 跳过）**；含 `AdventurePlanningServiceTest`（24）、`FilePlanningMemoryStoreTest`（10）、`PlanningOutputVerifierTest`（6）、`JavaTurnRuntimePlanningTest`（4）、`J4PlanningFirstPlayableTest` Section A（8 纯 Java 确定性）及全部 J1–J3.2 回归 | 不依赖任何网络、Python 或模型服务 |
| **透明模型模拟测试（Loopback Mock HTTP / Mock Provider）** | 同上（`J4PlanningFirstPlayableTest` Section B 3 个测试 + `OpenAiCompatibleCloudProviderTest` 17 个 + `DPlanningEvalExportTest` 2 个） | **PASS**：覆盖全链路桥接、线缆载荷裁剪、零被动云端请求、抢占/取消/超时/切档防误写、对抗输出钳制、未配置 `JAVA_LIVE` 快速失败关闭，以及 24 ZH + 10 EN 评测导出 | 模型侧使用 `127.0.0.1` 模拟 HTTP 或透明 `NativeModelProvider` 替身，**不证明**真实云端 LLM 文案与排序质量 |
| **真实游戏服务器集成（Headless NeoForge GameTest）** | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon` | **PASS（exit 0，24s）**：真实 MC `1.21.1` / NeoForge `21.1.268` + `22` 模组（`2,749` 物品、`4,947` 配方）下 **`14/14` GameTest 全过（`5.797 s`）**；新增 `j4FirstPlayableLootSelectionRestartAndMachineReplan` 实测 `routes=3, selected=craft-cooked-beef, cloudHits=2`，`0` `[Server thread/ERROR]` / `RuntimeDistCleaner` | 无头 `Dist.DEDICATED_SERVER` + `127.0.0.1` 模拟云端；已恢复历史 `reports/gametest/*` 基线文件避免时间戳噪声 |
| **D-Planning 冻结基线自检** | `bash reports/d-planning/eval/run_validation.sh --strict-stage2` | **PASS（exit 0）**：16/16 单元测试、`example.json`、11/11 夹具、24/24 CaseAndOracle 全过 | 仅验证冻结评测基线本身无损，**不证明** A 组输出通过 |
| **D-Planning 外部机械门禁（24 ZH & 10 EN）** | `python3 reports/d-planning/eval/validator.py --schema reports/d-planning/schema.json validate-dataset --cases-dir reports/d-planning/cases --oracle-dir reports/d-planning/oracle --outputs-dir reports/a-planning/run/zh --expected-case-count 24 --min-multiturn 6 --min-en-equiv 4 --min-ref-reply 4`（及对 `run/en/*.json` 逐份 `validate-pair`） | **11/11 项非答案侧机械门禁 `24/24` ZH & `10/10` EN 全过（`0` 项非答案侧错误）**；`10/10` EN 与 ZH 文件不同（非复制）且目标动作 10/10 一致；**命令整体返回 `exit 1` 仅因答案侧私有 `route_id` 枚举不匹配**（见第 5 节） | 机械门禁通过不替代 `S1–S5` 语义评分 |
| **云端实测与客户端实机 GUI** | *未执行* | **未验证** | 见第 6 节 |

---

## 5. 失败项与移交 D 组的答案侧枚举缺口（严禁猜答案）

在 `validator.py` 外部复核中，全部 24 份 ZH 与 10 份 EN 的 **唯一** 失败错误码仅有两类：
- `UNKNOWN_PROPOSED_ROUTE_ID`：`60` 次（24 ZH）/ `34` 次（10 EN）
- `INVALID_ROUTE_SET`：`24` 次（24 ZH）/ `10` 次（10 EN）
- **其他 11 项机械门禁总错误数：`0`（ZH）/ `0`（EN）**（`schema_compliance`、`action_safety_none`、`zero_background_cloud_calls`、`inventory_accounting_and_unknown_conservation`、`case_inventory_consistency`、`evidence_citation_integrity`、`goal_persistence_discipline`、`visibility_and_prohibited_claims`、`provenance_honesty`、`id_linkage`、`input_oracle_separation` 全部 `100%` 通过）。

**根因与移交说明**：
`reports/d-planning/eval/validator.py`（`L2055–2118`）要求输出中的 `proposed_routes[].route_id` 与 `reports/d-planning/oracle/<id>.json` 内私有定义的 `candidate_routes[].route_id` / `valid_route_sets` 字符串完全一致；但这些 slug **不存在于 `reports/d-planning/cases/<id>.json`**。遵循本轮反作弊底线（不读 `oracle/`、不猜答案），A 组规划器只从 `cases/` 证据自然生成语义 `route_id`（如 `craft-shield`、`prep-create-kinetic-line`、`equip-running-shoes`）。该枚举映射缺口已明确记录于 `reports/a-planning/run/manifest.json`，移交 D 组在语义评审（`S1–S5` + `acceptable_alternatives.semantic_criteria`）或增加输入可见路线等价匹配器时处理。

---

## 6. 明确未验证项

1. **真实云端大模型实测**：未配置真实 Key，未验证 OpenAI / DeepSeek / Claude 等公网 HTTPS 端点的结构化 JSON 稳定性、中文对话自然度、延迟与排序质量。
2. **`S1–S5` 人工/裁判语义评分**：离线机械校验不替代语义评分（`keyword_heuristic_used=False`）。
3. **交互式 Minecraft 客户端 GUI 与实机游玩**：`AriaDialogueScreen`、`AriaSettingsScreen` 渲染、头顶气泡视觉节奏、中文 IME 输入法与客户端 `McInsight` HTTP（`Dist.CLIENT`）未在无头 Linux 环境中测试。

---

## 7. 最小后续步骤

1. **移交 D 组评测**：将 `reports/a-planning/run/{zh,en,manifest.json}` 交给 D 组开展 `S1–S5` 语义评审，并由 D 组决定是否支持基于目标/证据的路线等价校验以消除仅存在于 `oracle/` 的 `route_id` 字符串强耦合。
2. **授权后人工实机冒烟**：在具备桌面图形界面与已授权云端 Key 的独立测试档中，实测一次完整交互路径（刷完地牢提问 -> 选「第二个」-> 重启游戏 -> 捡起动力辊压机再问）。
3. **合入前准备**：如需提交本分支，先确保不暂存本地只读软链接 `.tools` 与 `mod/.gametest_mods`，并按仓库审核流程经维护者确认后再决定是否 commit / push。
