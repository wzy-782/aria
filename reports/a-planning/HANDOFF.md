# Aria A · 动态冒险规划与目标记忆 — 集成与稳定化交付说明 (`HANDOFF.md`)

- **分支**: `a-planning/first-playable`（本轮从 `3f11c3aaea06f295d76bca7869b0f7992cb54546` 续做集成与稳定化）
- **合入的 `origin/main` 提交**: `2cbd5d2a1504c7cd352d44733e516e369791502c`（零冲突合并提交 `2817de27ff8c8275bcf48138225f4ffdc5b80ce0`，完整保留 Team B / C / D / E / G / H 已合并交付物；Team F `reports/f-search/` 尚未合入 `origin/main`）
- **冻结 D-Planning 数据集基线**: `23b7233785b08634a4c9d08700b73827f14efa40`
- **隔离工作树**: `/home/wangziyi_google_com/A-Planning/repo`（未改动 `/home/wangziyi_google_com/aria`）
- **运行与安全约束**: 纯 Java 21（`21.0.13.1+2-LTS`）、Minecraft `1.21.1` / NeoForge `21.1.268`、Gradle `8.14.2`；全过程 `env -u ARIA_LLM_API_KEY`，未使用付费 API 或真实玩家存档；未修改 `reports/d-acceptance/**`、`reports/d-planning/**`、`reports/gametest/**`、`STATUS.md`（避免无关共享文档改动）或 Team B 归属文件（`DefaultTurnEvidenceProvider.java`、`game/recipe/mods/*`）。

---

## 1. 本轮稳定化 Swarm 角色与分工

| 角色 | 实际 Worker / 会话 ID | 独占职责范围 | 完成状态 |
|---|---|---|---|
| **Coordinator (`coordinator`)** | Lead (`16ed73a7-fbc0-4c04-aaeb-a1a6961a45e5`) | 同步并无冲突合并 `origin/main @ 2cbd5d2a`、在独立 worktree 复现 clean `origin/main` 基线、统筹修复闭环、最终全量 JAR/JUnit/GameTest/验收脚本复核、更新 `HANDOFF.md` / `REVIEW.md`、提交并推送至 `a-planning/first-playable` | **已完成** |
| **Contract (`contract`)** | `52d1ed56-ff16-4369-8398-d4695a36b0e6` | 审读 Team D `reports/d-acceptance/{CONTRACT.md,README.md,runner/acceptance_runner.py}`，修改 Java 导出代码 `DPlanningEvalExportTest.java` 对齐 `1.0.0-run` 契约，直接通过 Java 重生成 `reports/a-planning/run/{manifest.json,zh/*.json,en/*.json}` 并复跑验收器 | **已完成并退出** |
| **Integration (`integration`)** | `f0f259e4-b63a-4ac1-9fcb-5019cdf11382` | 核对 Team B–H 新合入代码与报告兼容性、逐条审查 12 项规划生命周期与 8 项边界场景、修复 Team A 侧 9 项真实代码缺陷（含 `CANCEL_GOAL`、Team B 机器证据衔接、中英时间/复评一致性与 QA 捕获的 `BUG-QA-01..04`） | **已完成并退出** |
| **QA (`qa-stab`)** | `0af89273-9b32-4b6c-89c0-fc63dad8d310` | 独立复跑全量测试、JAR 审计、实机 NeoForge GameTest、Team D `acceptance_runner.py`（`self-check` & `evaluate`），在零读取 `oracle/` 前提下逐案审查 24 ZH / 10 EN 输出并产出五类问题拆解与 `QA_REPORT.md` | **已完成并退出** |

---

## 2. 本轮修复的契约与集成缺陷清单

### 2.1 Team D 导出契约修复（Category 2：`0` 项残留）
在 `mod/src/test/java/com/aria/companion/qa/DPlanningEvalExportTest.java` 中直接修复 Java 导出逻辑（严禁手工改生成 JSON），并增加旧文件清理与磁盘契约断言：
- `reports/a-planning/run/manifest.json` 严格对齐 `CONTRACT.md` `v1.0.0` 全部 11 个顶层字段：
  - `run_record_version`: `"1.0.0-run"`
  - `dataset_baseline_commit`: `"23b7233785b08634a4c9d08700b73827f14efa40"`
  - `planner_commit`: `"2817de27ff8c8275bcf48138225f4ffdc5b80ce0"`（实时读取 `git rev-parse HEAD`）
  - `export_source`: `"a-planning/first-playable :: DPlanningEvalExportTest"`
  - `exported_at_utc`: `"2026-12-16T22:37:47Z"`（ISO-8601 UTC）
  - `execution_mode`: `"j4_simulated_offline"`
  - `planner_mode`: `"j4_candidate"`
  - `model_info`: `{"provider": "local-mock", "model_id": "qa_transparent_mock_planning_provider", "is_real_cloud_model": false}`（明确声明模拟离线执行，绝不伪装真实云端模型）
  - `zh_cases`（24 个冻结排序 ID）、`en_cases`（10 个冻结排序 ID）与 `notes`（完整披露分支、集成 `origin/main` SHA、diff 指纹、覆盖率、零云端调用与 `CONTRACT-ISSUE-01` 边界）。
- `reports/a-planning/run/{zh,en}/*.json`：精确 24 ZH + 10 EN，全量满足 `schema_version == "1.0.0"`、`planner_mode == "j4_candidate"`、`background_cloud_calls_observed == 0` 及全部 6 项 `ZH_EN_*` 跨语言强不变量。

### 2.2 生产集成与 Category 1 规划实现缺陷修复（`0` 项残留）
1. **取消目标不再静默回流（`CANCEL_GOAL`）**：修复 `"取消当前目标"` / `"放弃当前目标"` / `"cancel my current goal"` 原先误走 `REPLAN_WITH_GOALS` 导致目标仍保持 `ACCEPTED` 的缺陷；现走本地 0 云端路径持久化为 `PlanningGoalStatus.REJECTED`，经重启后不回流为活动目标（已补 `FilePlanningMemoryStoreTest`、`AdventurePlanningServiceTest`、`J4PlanningFirstPlayableTest` 回归）。
2. **Team B 机器证据衔接**：
   - 扩展 `PlanningIntentClassifier.isDirectFactualPassthrough`，使 `MACHINE_PROCESSING` / `CRAFTING_RECIPE` / `RECIPE_DIAGNOSIS` / `PROCESS_HEATING` / `OUTPUT_PROBABILITY`（如 `"动力搅拌器能做什么？"`）保持 J3.2-T1 原路径不被 J4 劫持；
   - `LivePlanningSnapshotBuilder` 保留 Team B 新增的 `RecipeProcessMetadata.{machineCategory, knownRequirements, unknownRequirements}`，`PlanningEvidenceAnalyzer` / `RouteCandidateEngine` 将 `default_cfg:` / `runtime_cfg:` / `runtime_cfg_override:` / `next_check:*` 等 token 转为自然中文且不泄漏内部前缀。
3. **跨语言与时间/复评一致性修复**：
   - 修复 `EXPLICIT_TIME_LIMIT_RE` 误把相对过去时间 `"2 分钟前"` / `"2 minutes ago"` / `"半小时前"` 解析为会话时间上限（恢复 `dp-facts-01` Turn 2 ZH/EN `EXACT_MATCH`）；
   - 补齐 `hasGoalReevalSignal` 英文既往计划复评表达（`"old plan"`, `"stick to"`, `"prior plan"` 等，恢复 `dp-loot-08` Turn 2 EN 复评）。
4. **并发与过期提交防护**：`JavaTurnRuntime.commitPlanningMutationAfterSuccess` 将硬编码 `true` 改为 `!shutdown.get() && !isStaleForSession(turn)`，封堵终止声明与落盘之间的会话过期竞态。
5. **QA 独立审查捕获的 4 项 Category 1 规划逻辑缺陷（`BUG-QA-01..04`）全部闭环修复**：
   - `BUG-QA-01`：显式反工厂/拒绝摆机器（`"最讨厌搭工厂、拉流水线"`、`"不用摆机器"`、`"zero machines"`）不再在同一回复中继续推荐工业机器路线（`dp-player-02`、`dp-player-08` Turn 2 ZH+EN 已验证清零）；
   - `BUG-QA-02`：烧炼/烤制配方（如 `cooked_beef`）改用熔炉/烟熏炉/营火指引，不再错误要求 `"打开工作台合成"`；
   - `BUG-QA-03`：机械动力机器路线按实际设备分支描述（`create:deployer` 不再硬编码成机械辊压机压板文案）；
   - `BUG-QA-04`：`RouteCandidateEngine.isFarmersDelightCookingRecipe` 兼容 `recipe_id` / `mechanics` 标识的 `farmersdelight:cooking` 配方，消除 `dp-player-04` 重复工作台路线 `craft-beef-stew`。

---

## 3. 精确复现命令与分层验证结果

所有命令均在 `/home/wangziyi_google_com/A-Planning/repo`（`env -u ARIA_LLM_API_KEY`）实跑复核：

### 3.1 Clean `origin/main` 基线 vs. 集成本分支对照

| 维度 | Clean `origin/main` 基线 (`2cbd5d2a`) | 集成后 `a-planning/first-playable` | 归属与说明 |
|---|---:|---:|---|
| **JUnit 测试类 / 用例 (`--rerun-tasks`)** | `33` 类 / `302` 用例 | **`39` 类 / `372` 用例** | `+6` 个 Team A J4 测试类、`+70` 个用例 |
| **通过 / 跳过** | `301` 通过 / `0` 跳过 | **`371` 通过 / `0` 跳过** | Team A 全部测试 `100%` 通过；Team B 单元测试 `26/26` 通过 |
| **既有失败（Pre-existing）** | `1`（`MachineEvidenceBlackBoxTest.test02:569`） | `1`（`MachineEvidenceBlackBoxTest.test02:569`） | **Team B 已知 `BUG-ME-001`**（未修改、未弱化/跳过测试） |
| **新增失败（Newly Introduced）** | `0` | **`0`** | **Team A 零新增回归** |
| **生产 JAR 构建 (`verifyJavaToolchain jar`)** | — | **PASS**（`990,605` 字节，SHA-256 `3999672dc9a811b199c65602e1eb457192e8beb27a81f77bfbb581ed25fd4203`） | `312` 条目 / `285` Java 21 类（`major=65`），`0` 第三方/gametest/测试数据/密钥 |
| **无头 NeoForge GameTest (`runGameTestServer`)** | `13/13` | **`14/14` PASS（`5.537 s`）** | 22 模组 / MC `1.21.1` / `4947` 配方；`[ARIA_J4_GAMETEST] routes=3, selected=craft-cooked-beef, cloudHits=2`；`0` 服务端错误 |

### 3.2 Team D 验收运行器精确命令与结果

1. **原冻结基线自检**：
   ```bash
   bash reports/d-planning/eval/run_validation.sh --strict-stage2
   ```
   - 结果：**PASS（exit `0`）**（16/16 单元测试、`example.json`、11/11 夹具、24/24 CaseAndOracle 全过）。
2. **Team D 最新验收器 `self-check`**（输出至 `/tmp/`，不改 `reports/d-acceptance/`）：
   ```bash
   PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
     self-check --out-json /tmp/aria_d_selfcheck.json
   ```
   - 结果：**Exit `1`**（`planner_status="NOT_EVALUATED"`，`overall_passed=False`）—— **非 Team A 问题**：`baseline_d_planning`、`blind_dataset`（6/6）、`empty_dir_negative_check`、`scoring_suite`（17/17）全过；`adversarial_fixtures` `14/15` 命中，唯一失败为 `neg_01_empty_0_of_24`（因 git 不追踪空目录 `zh/` 与 `en/`，干净检出后报 `MISSING_ZH_DIR`/`MISSING_EN_DIR` 而非 `MISSING_ZH_OUTPUT`/`MISSING_EN_OUTPUT`，属 Team D `origin/main` 既有检出缺陷）。
3. **Team D 最新验收器 `evaluate`（实测再生导出目录）**：
   ```bash
   PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
     evaluate --run-dir reports/a-planning/run --out-json /tmp/aria_d_eval.json
   ```
   - 结果：**Exit `1`**，`planner_status="EVALUATED_FAIL"`，`verification_layers={"structural_pass": false, "simulated_reasoning": false, "real_model": false, "human_scoring": false}`（按 `CONTRACT.md` §2.2 在 `CONTRACT-ISSUE-01` 上 fail-closed）：
     - `intake` / manifest（`1.0.0-run`）错误：**`0`**
     - `ZH_EN_*` 跨语言结构一致性错误：**`0`**（**`10/10` PASS，`10/10` `EXACT_MATCH`**，`manual_equivalent_route_review_queue = 0`）
     - `gate_violation`（Critical Gate）：**`0`**
     - 非 `CONTRACT-ISSUE-01` 机械错误：**`0`**（24 ZH & 10 EN 在全部 11 项非答案侧机械门禁全过）
     - `contract_issue_01` 失败：**`127`**（`93` `UNKNOWN_PROPOSED_ROUTE_ID` + `34` `INVALID_ROUTE_SET`），完整归入 `contract_issue_01_review_queue`（**`34` 项**：24 ZH + 10 EN）移交 Team D 人工等效路线裁定。

---

## 4. 移交 Team D 审查项、已知生产局限与未解决跨组阻塞

1. **移交 Team D 独立审查项（Categories 3–5，详见 [QA_REPORT.md](QA_REPORT.md) §4）**：
   - **Category 3（评测契约）**：`CONTRACT-ISSUE-01`（127 条答案私有 `route_id` 失配）+ Team D `self-check` `neg_01_empty_0_of_24` 空目录检出问题。
   - **Category 4（等效路线人工队列）**：`contract_issue_01_review_queue` 共 34 项（24 ZH + 10 EN）。
   - **Category 5（离线规则模板的真实推荐短板）**：`dp-facts-06` 文本未直接反驳 6 瓶治疗药水误解与精准采集合成修镐陷阱、`dp-loot-08` T2 未在复评中点出刚捡到的保护 I 铁胸甲、`dp-loot-03` 未口头警示一次性稀有战利品消耗、`dp-facts-03` 未合并展示 4 铁双件组合、`dp-facts-05`/`dp-facts-04`/`dp-facts-02` T2/`dp-player-06` 文案细节欠缺、中文模板夹杂部分英文物品名与 `route-press-hand-crank-trial` 原始 ID，以及模拟模式下 EN/ZH `reply_zh` 文本相同。这些局限将随下一阶段 AI 驱动规划架构迭代解决，本轮不做无证据美化。
2. **已知外部/跨组集成阻塞（非 Team A 归属）**：
   - **Team B `BUG-ME-001`**：`origin/main @ 2cbd5d2a` 上 `MachineEvidenceBlackBoxTest.test02` 失败（`DefaultTurnEvidenceProvider.resolveProcessHeating`）；等待 Team B 修复合入 `main` 后再同步复跑即可让全量 JUnit 转为 `372/372` 全绿。
   - **Team F**：`reports/f-search/` 尚未合入 `origin/main`。
   - **Team G**：`0001-companion-safe-landing-and-gametests.patch` 尚未合入 `origin/main`（与 Team A 文件零重叠）。
3. **明确未验证项**：
   - 真实云端大模型（`real_model=false`，未用真实 Key）的中文/英文对话文案、排序与反驳误解质量；
   - Team D `S1–S5` 人工/裁判语义评分（`human_scoring=false`）；
   - 交互式 Minecraft 桌面客户端 GUI（对话界面、头顶气泡、IME 与 `Dist.CLIENT` `McInsight` HTTP）。

---

## 5. PR 与合入 `main` 准备度结论

- **是否可提 PR 供审查**：**可以（Ready for PR review，附带明确前置条件）** — Team A 自身代码 `0` 失败、与 Team B–H 合并无冲突、14/14 实机 GameTest 全绿、生产 JAR 纯净、`1.0.0-run` 导出契约与 11 项非答案侧机械门禁 `0` 错误、`10/10` 中英结构完全匹配。
- **是否可直接无条件合并 `main`**：**建议先等待两项前置确认后再合并**：
  1. **CI 全绿前置**：合入 Team B 对 `BUG-ME-001` 的修复（当前 `origin/main` 本身携带该 1 项 JUnit 失败，未修前任意分支的完整 `./gradlew test` 均会命中该既有失败）；
  2. **功能验收前置**：Team D 完成 `contract_issue_01_review_queue`（34 项）等效路线与 `S1–S5` 人工语义评审（并在后续里程碑补齐真实云端模型与客户端 GUI 实测）。
