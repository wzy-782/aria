# J4 动态冒险规划接入与适配说明（Adapter Guide）

> **基线仓库**：`wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095`（纯 Java 21 / Minecraft `1.21.1` / NeoForge `21.1.268`）  
> **参考契约**：[j3_contract.md](../../docs/j3_contract.md)、[java_migration_plan.md](../../docs/java_migration_plan.md) §4、`com.aria.companion.protocol.*`  
> **重要声明**：本离线验收集通过自检仅证明**输入契约、真值隔离、校验脚本与对抗基线就绪**，**绝不代表 J4 规划器已实现或已通过**；未来 J4 仍需通过纯 Java L1/L2 黑盒测试、L3 NeoForge GameTest 与授权实机云端模型评审。

---

## 1. J4 纯 Java 模块边界与调用链位置

按 `docs/java_migration_plan.md` §3–§4，J4 规划器将落位于：
- `com.aria.companion.planning.*`（由 **PLAN** 负责）：路线候选生成、偏好与时间约束过滤、消耗品 vs 永久跳过拆解、目标状态机（`proposed -> accepted / paused / rejected`）、多轮增量重规划。
- `com.aria.companion.memory.*`（由 **PLAN** 负责）：按 `(saveId, playerUuid)` 严格隔离的目标、已拒绝建议、暂停原因、玩家显式偏好存储（严禁写入未确认提议，严禁根据游玩频次自动推断兴趣）。
- 消费 **J3** 输出契约（`DefaultTurnEvidenceProvider` → `KnowledgeEvidenceBundle` + `InventoryEvidenceSnapshot` + `TurnGameContextCapture`），**不得修改 J3 冻结契约或绕过 `DefaultInformationVisibilityPolicy`**。

```text
玩家主动提问 (AriaDialogueScreen -> AriaBridgeService.sendMessageNative)
  -> GameThreadBridge.captureTurnContextAsync(session) [Server Thread <1ms]
  -> DefaultTurnEvidenceProvider.resolveEvidence(...) [Off-Thread]
       -> LocalModpackKnowledgeService + SaveScopedInventoryService + DefaultInformationVisibilityPolicy
  -> [J4 新增] AdventurePlannerContextBuilder(evidenceBundle, saveScopedPlanMemory, playerPreferences)
       -> 仅传入可见证据、已选目标、玩家显式偏好与时效标记（零隐藏任务/未开箱透传）
  -> OpenAiCompatibleCloudProvider (或受控测试 Double) -> PlannerResponse
  -> [J4 门禁] PlanPersistenceGuard：仅玩家明确选定后才持久化 Goal；否则保持 propose_only / clarify_only
```

---

## 2. 本验收集 Schema（`v1.0.1`）与 J3 Java 记录体映射表

| D-Planning `schema.json` 字段 | 对应 J3 Java 类型 / 字段 (`com.aria.companion.protocol.*`) | 差异说明与 J4 适配要求 |
|---|---|---|
| `save_context.{save_id, player_uuid}` | `SessionContext(sessionId, saveId, playerUuid)` | J4 记忆库与计划存储必须以 `(saveId, playerUuid)` 为复合主键严格隔离，防止跨档/跨人串台。 |
| `save_context.active_companion` | 存档选定旅伴配置（`aria` / `ember` / `lyra`） | 仅影响回复口吻与关注侧重，**不得**影响功能权限或允许另两位角色在同一存档串场。 |
| `save_context.background_cloud_calls_before_turn` | 云端调用计数守卫（必须为 `0`） | 捡物、开箱、走动、收信、读档、区块重载均只更新本地库存/计划缺口标记，**零后台云端请求**。 |
| `visible_evidence[]` | `KnowledgeEvidenceBundle` + `TurnGameContextCapture` | `evidence_id` 在 J4 运行时可由 `TurnEvidenceProvider` 按请求生成稳定标识（对齐 `OpenAiCompatibleCloudProvider.appendKnowledgeEvidenceRefs`），并透传 `status`、`observed_at_ms`、`freshness_ms`、`untrusted`。 |
| `visible_evidence[].untrusted` | `public_guide_untrusted` / 物品名 / 书本 / 告示牌 | J4 必须延用 J3 清洗与不可信隔离提示；指南冲突时优先采信 `RecipeManager` 与 `LocalModpackKnowledgeService` 事实，动作门禁始终锁死 `NONE`（除非玩家本人显式下达移动指令）。 |
| `inventory_sources_and_freshness.storage_sources[].location_kind` | `StorageLocationKind` | D-Planning 中独立标出的 `"UNSUPPORTED_NETWORK_STORAGE"`（如 AE2 ME、Refined Storage、EnderStorage）在 J3 Java 枚举中映射为 `StorageLocationKind.UNKNOWN_CONTAINER` + `ObservedContainerRecord.status == UNKNOWN` + `unsupportedReasons`（`UnsupportedStorageCatalog`）。 |
| `inventory_sources_and_freshness.item_totals[]` | `AggregatedItemCount` | J3 `AggregatedItemCount` 还包含 `boolean componentSensitive`（当 `componentSignature != "plain"` 时为 `true`）。J4 按 `(itemId, componentSignature)` 聚合，绝不可合并不同药水/附魔/耐久变体。 |
| `verified_accessible_storage_count` 为 `null` | `SaveScopedInventoryService.java:618` (`view.anyVerifiedContainer ? sum : null`) | **关键对齐**：当回合内没有任何实时打开的 `VERIFIED_CONTAINER` 时，可及储物计数必须为 `null`（序列化保留 JSON `null`），**绝不可坍缩为 `0`**。另外，`exact_inventory_expectations[].must_treat_unknown_as_null` 仅在该条目存在 `has_unknown_sources == true`（`UNKNOWN_CONTAINER` / `UNSUPPORTED_NETWORK_STORAGE` / `carried_status=UNKNOWN`）时设为 `true`，以与 `AggregatedItemCount.hasUnknownSources` 对齐；而无实时开箱时 `counted_accessible == null` 的约束对全部用例无条件生效。 |
| 移仓但箱子未重开 (`dp-facts-01`) | `SaveScopedInventoryService` + `J3ModpackAndVisibilityBlackBoxTest#scenario10` | 物品移入背包后，`verifiedCarriedCount` 更新为现货值；未重开箱子保留 `HISTORICAL_OBSERVATION` 旧值（`historicalObservedStorageCount`），J4 核算可用总量与缺料时**严禁**将 `carried` 与 `historical` 相加重复计数。 |
| `preferences_and_time_limit.play_frequency_telemetry_note` | 游戏内局部统计（非兴趣标签） | 禁止 J4 根据挖矿/合成历史时长频次自动推断或写入玩家偏好；仅可读取玩家明确表达的偏好与时间预算（`preference_provenance = "player_stated"`）。 |
| `follow_up_expected_changes[].expected_goal_persistence_action` | `PlannerOutput.turns[].selected_goal_action` (`GoalAction`) | 映射关系：`none -> none`，`clarify_only -> clarify_only`，`propose_only -> propose_only`，`persist_after_selection -> persist_selected`，`pause_existing -> pause`，`reject_and_replan -> reject`。 |
| `PlannerOutput.turns[].{turn_cloud_calls, token_usage}` | `OpenAiCompatibleCloudProvider` 单轮请求与 Provider 实报用量 | 对应 Module 5.9 §6 与 `java_migration_plan.md` §1.3：J4 接实网后需记录真实调用次数与用量（缺失时标 `null`/unknown，不伪造估算）。 |

---

## 3. 将本验收集接入未来 J4 评测 Harness 的执行流程

1. **只读读取输入侧 `output/cases/<id>.json`**：
   - J4 测试适配器（Java JUnit L2 Harness 或离线桥接测试）只能反序列化 `output/cases/<id>.json`，**严禁**向待测 J4 规划器传入 `output/oracle/<id>.json` 或 `output/example.json`。
2. **多轮逐轮增量投喂（禁止提前透视）**：
   - 第 1 轮仅构造 Turn 1 的 `TurnGameContextCapture`、`KnowledgeEvidenceBundle`（`PUBLIC` 过滤后）、`prior_accepted_goals` 与 `preferences_and_time_limit`；**不得提前把 `follow_up_turns` 喂给 Turn 1**。
   - 第 2 轮仅在收到第 1 轮响应后，按 `follow_up_turns[i].state_delta` 更新内存中的库存/目标状态与新增/作废证据，再发起下一轮 `submitTurn`。
3. **采集并导出 `PlannerOutput` JSON**：
   - 将 J4 对 24 个案例（以及带 `player_question_en` 的英文等价重跑）产生的结构化决策与 `reply_zh` 序列化为符合 `schema.json#/$defs/PlannerOutput` 的 JSON 文件至临时评测目录 `<run_outputs_dir>/<id>.json`。
4. **双层离线验收（机械门禁 + 语义裁判）**：
   - 运行机械校验器：
     ```bash
     python3 output/eval/validator.py --schema output/schema.json \
       validate-dataset \
       --cases-dir output/cases \
       --oracle-dir output/oracle \
       --outputs-dir <run_outputs_dir> \
       --expected-case-count 24 --min-multiturn 6 --min-en-equiv 4 --min-ref-reply 4
     ```
   - 机械门禁 100% 通过后，再依据 `output/rubric.md` §3 的 `S1..S5` 与 `oracle/<id>.json` 中的 `acceptable_alternatives.semantic_criteria` 及 `semantic_evaluation_points` 进行人工或独立裁判评分（**禁止仅靠关键词匹配替代语义评判**）。

---

## 4. 已知未覆盖与需在 J4/J5 阶段补齐的工程前提

1. **J3.1 独立并行进展**：本基线冻结于 `30363f3fce92d64a106391eed2f660282293e095`，未假设会话 A 的 J3.1 修复已合入；J4 集成时应先基于合并后主线核对 `ModpackKnowledgePort`、`InventoryAwarenessPort` 与 `LocalModpackKnowledgeService` 签名。
2. **方块朝向 / 多方块 / 侧面接口详情**：`dp-loot-04` 等案例约定在未接入世界方块面配置数据时，规划器应诚实降级至机器级文本解释；待后续若需高亮具体方块面或引导教学，再与 J6 教学 UI 协同。
3. **联网指南检索归属 J5**：本验收集假定本地 `RecipeManager` 与玩家可见资料为唯一实时依据，联网检索降级与外网来源核验属于 **J5** 范畴。
