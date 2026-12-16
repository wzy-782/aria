# Aria A · 动态冒险规划与目标记忆 — 集成与稳定化审查报告 (`REVIEW.md`)

- **审查对象**: `a-planning/first-playable`（从 `3f11c3a` 合并最新 `origin/main @ 2cbd5d2a1504c7cd352d44733e516e369791502c` 并完成稳定化修复）
- **审查结论**: **通过稳定化与集成审查（Ready for PR Review；合并 `main` 前附带 Team B `BUG-ME-001` 与 Team D `S1–S5` 评审两项明确外部前置条件）**

---

## 1. 跨组兼容性审查（Teams B–H @ `origin/main 2cbd5d2a`）

| 协作团队 | `origin/main` 合入状态 | 兼容性审查结果 |
|---|---|---|
| **Team B (`b-compatibility/machine-evidence`)** | 已合入 (`2cbd5d2a`) | **兼容（已补 2 项 Team A 衔接修复）**：① 扩展 `PlanningIntentClassifier.isDirectFactualPassthrough` 保护 `MACHINE_PROCESSING`/`CRAFTING_RECIPE`/`RECIPE_DIAGNOSIS`/`PROCESS_HEATING`/`OUTPUT_PROBABILITY` 不被 J4 抢占；② `LivePlanningSnapshotBuilder` + `PlanningEvidenceAnalyzer` + `RouteCandidateEngine` 透传并汉化 Team B 新增 `default_cfg:`/`runtime_cfg:`/`runtime_cfg_override:`/`next_check:*` 元数据；`CreateMachineEvidenceTest` (5/5)、`MekanismMachineEvidenceTest` (5/5)、`ModRecipeInterpretersTest` (16/16) 全过。严格未触碰 Team B 既有 `BUG-ME-001`（`DefaultTurnEvidenceProvider.java`）。 |
| **Team C (`c-letters`) & Team E (`e-art`)** | 已合入 (`434cb75`, `898436f`) | **兼容**：纯文稿/美术原型，无 Java 代码冲突；三旅伴标识（`aria`/`ember`/`lyra`）一致。 |
| **Team D (`d-acceptance`)** | 已合入 (`e873a7a`) | **导出契约已对齐（`1.0.0-run`）**：`DPlanningEvalExportTest.java` 直接输出 `CONTRACT.md` `v1.0.0` 全部 11 项 `manifest.json` 字段与 24 ZH / 10 EN，`acceptance_runner.py evaluate` 实现 `0` intake 错误、`0` `ZH_EN_*` 错误（`10/10 EXACT_MATCH`）、`0` Critical Gate 错误、`0` 非 `CONTRACT-ISSUE-01` 机械错误。未修改 `reports/d-acceptance/**` 或 `reports/d-planning/**`。 |
| **Team F (`f-search`)** | **未合入 `origin/main`** | 确认当前 `origin/main` 无 `reports/f-search/` 目录。 |
| **Team G (`g-companion`)** | 报告与未应用补丁已合入 (`c78c826`) | **兼容**：补丁 `0001-companion-safe-landing-and-gametests.patch` 仅涉及 `AriaCompanionEntity` 安全落点，与 Team A 文件零重叠。 |
| **Team H (`h-benchmark`)** | 报告与基准已合入 (`78785e1`) | **兼容**：纯离线基准报告，无生产代码改动；H 组指出 `DefaultTurnEvidenceProvider` 大标签扫描与主线程采集开销属于既有 J3 共享层性能议题。 |

---

## 2. 完整生产规划生命周期与 8 项边界审查

逐段复核 `McRegistrationHooks` → `AriaBridgeService` → `AdventurePlanningService` → `LivePlanningSnapshotBuilder` → `FilePlanningMemoryStore` → `JavaTurnRuntime` → `OpenAiCompatibleCloudProvider` → `PlanningOutputVerifier`：

1. **提问 → 意图识别 → 本地取证 → 生成路线 → 有界上下文入模 → 输出校验**：全部接线到位，单轮上下文硬上限 `12,288 B`、`<= 3` 路线、`PlanningOutputVerifier` 强校验引用白名单与 `action.type = "NONE"`。
2. **未经显式选择绝不落盘**：`PlanPersistenceGuard` + `GoalLifecycleEvaluator` 强制首轮 `PROPOSE_ONLY`（`persistedGoalId == null`），含糊确认或越界编号退回 `CLARIFY_ONLY`。
3. **存档重载持久保留 & 跨档/跨玩家隔离**：`FilePlanningMemoryStore` 按 `(saveId, playerUuid)` SHA-256 原子写盘（`FileChannel.force(true)` + `ATOMIC_MOVE`），损坏文件隔离恢复，临时会话候选重启清空。
4. **后续提问重新评估进度**：支持中英文复评信号（`hasGoalReevalSignal` 补齐英文 `"old plan"` / `"stick to"`），且不静默覆盖既有已确认目标。
5. **已取消目标绝不静默回归（本轮修复闭环）**：新增 `CANCEL_GOAL` 意图与全链路处理，显式取消（`"取消当前目标"` / `"cancel my current goal"`）走本地 `0` 云端路径持久化为 `REJECTED`，跨重启与后续泛问不再恢复。
6. **非规划对话兼容 & 零被动付费推理**：J1/J2/J3/J3.1/J3.2-T1 与 Team B 机器证据直通路径 `237/237` + `26/26` 全过；开箱、读档、移动、收信、等待、记忆读写与纯本地选定/暂停/取消均触发 `0` 次云端 HTTP 请求。
7. **8 项重点边界核验**：
   - *过期库存 / 不可用材料*：未开已验证箱子时 `countedAccessible == null`；移出未重开不双算；AE2/RS 保留 `UNKNOWN` 不塌缩为 `0`。
   - *未知机器条件*：严格分离六态可行性，透传 Team B `default_cfg:`/`runtime_cfg:`/`next_check:*` 同时保持未证实放置/供电机器不可标为 `VERIFIED_CURRENT`。
   - *隐藏进度 / 玩家偏好假设*：`HIDDEN` 进度剥离、`unknown_marker` 诚实声明；忽略游玩时长遥测不臆测厌恶工业；本轮修复 `BUG-QA-01` 确保显式反工厂/拒绝机器偏好严格排除工业路线。
   - *取消/超时/迟到结果与异常模型响应*：`JavaTurnRuntime.commitPlanningMutationAfterSuccess` 加固 `!shutdown.get() && !isStaleForSession(turn)` 竞态门禁；`OpenAiCompatibleCloudProvider` + `PlanningOutputVerifier` 针对畸形 JSON、伪造引用、串角、内部 token、指令注入安全退回 Java 已证实内容。

---

## 3. 本轮稳定化关闭的全部缺陷与五类问题复核

- **Category 1（规划实现缺陷 — `0` 项残留）**：
  - 集成审查关闭 5 项：`CANCEL_GOAL` 生命周期、Team B `MACHINE_PROCESSING` 直通与 `RecipeProcessMetadata` 透传、`"2 分钟前"` 相对过去时间误判、英文既往计划复评信号、`JavaTurnRuntime` 过期提交竞态。
  - QA 独立逐案审计关闭 4 项：`BUG-QA-01`（反工厂/拒机器绕过）、`BUG-QA-02`（烤肉/烧炼误导工作台）、`BUG-QA-03`（`create:deployer` 硬编码机械辊压机文案）、`BUG-QA-04`（`dp-player-04` `farmersdelight:cooking` 重复工作台路线）。
- **Category 2（导出与序列化缺陷 — `0` 项残留）**：Java 导出直接产出完整 `1.0.0-run` 清单与 24 ZH / 10 EN，`acceptance_runner.py` 零 intake/manifest/consistency 错误。
- **Category 3（评测契约差异 — 归属 Team D 评审）**：`CONTRACT-ISSUE-01`（127 条答案私有 `route_id` 不匹配）+ Team D `self-check` 在 git 干净检出下 `neg_01_empty_0_of_24` 空目录失败（未改动 Team D 任何文件）。
- **Category 4（语义等效路线待人工审 — 归属 Team D）**：`34` 项（24 ZH + 10 EN）进入 `contract_issue_01_review_queue`，11/11 非答案侧机械门禁与 10/10 中英结构完全匹配。
- **Category 5（离线规则模板真实推荐短板 — 诚实披露）**：见 [QA_REPORT.md](QA_REPORT.md) §4 Category 5（如 `dp-facts-06` 药水/精准采集口头反驳缺失、`dp-loot-08` T2 未识别新捡保护 I 胸甲、`dp-loot-03` 单次稀有件提醒不足、`dp-facts-03` 未做 4 铁双件组合、部分英文名未汉化与模拟模式中英 `reply_zh` 同文），留待下一代 AI 驱动规划架构迭代与真实云端模型验证。

---

## 4. 最终签收检查表

- [x] `origin/main @ 2cbd5d2a` 无冲突合入，保留全部 Team B–H 变更
- [x] Clean `origin/main` 基线独立复现：`33` 类 / `302` 用例（`301` 通过、`1` 既有 Team B `BUG-ME-001`）
- [x] 集成分支 `--rerun-tasks` 全量复核：`39` 类 / `372` 用例（`371` 通过、`1` 既有 Team B `BUG-ME-001`、`0` Team A 新增失败、`0` 跳过）
- [x] 生产 JAR 构建与纯净性审计：`990,605` 字节（SHA-256 `3999672dc9a811b199c65602e1eb457192e8beb27a81f77bfbb581ed25fd4203`），`285` Java 21 类，`0` 违规内容
- [x] 无头 NeoForge GameTest：`14/14` PASS（`5.537 s`，`0` 服务端错误，`reports/gametest` 已还原）
- [x] Team D `run_validation.sh --strict-stage2`：PASS（exit `0`）
- [x] Team D `acceptance_runner.py evaluate`：`0` intake、`0` `ZH_EN_*`（`10/10 EXACT_MATCH`）、`0` Critical Gate、`0` 非 `CONTRACT-ISSUE-01` 机械错误；`127` 条 `contract_issue_01` 完整入队（34 项）
- [x] 严禁越界核查：`reports/d-acceptance/**`、`reports/d-planning/**`、`DefaultTurnEvidenceProvider.java`、`game/recipe/mods/*`、`STATUS.md` 均 0 改动
- [ ] *外部前置 / 后续里程碑*：Team B 修复 `BUG-ME-001`、Team D `S1–S5` 人工语义评审、真实云端 LLM 与桌面客户端 GUI 实测
