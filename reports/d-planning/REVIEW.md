# Aria D-Planning — 离线验收集独立审稿与复验报告（REVIEW）

- **协调者 / 统稿人**：`coordinator`
- **独立交叉检查人**：`reviewer`（全程只读审查 `START.txt`、`input/`、`scratch/repo/` 与 `output/`，审稿底稿留存 `scratch/reviewer/{pilot_review.md,stage1_cross_check.md,stage2_review.md}`）
- **仓库基线**：`wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095`（独立克隆于 `scratch/repo/`，未假设 J3.1 已合入，未改动会话 A 工作树 `/home/wangziyi_google_com/aria`）
- **复验状态**：**Stage 1 与 Stage 2 审稿闭环，全部 Blocking/P0 与 Medium/P1 问题已修正并复验通过**

---

## 1. 审稿范围与参考依据

1. **产品与规划规范**：[START.txt](file:///home/wangziyi_google_com/D-Planning/START.txt)、[Aria-Module-05-Narrative.md](file:///home/wangziyi_google_com/D-Planning/input/Aria-Module-05-Narrative.md)（§5.9 与调用边界）、[Aria-Module-06-Art-and-Interaction.md](file:///home/wangziyi_google_com/D-Planning/input/Aria-Module-06-Art-and-Interaction.md)（§6.5）。
2. **基线工程契约与测试证据**：[j3_contract.md](../../docs/j3_contract.md)、[java_migration_plan.md](../../docs/java_migration_plan.md)、[j3_verification.md](../../qa/j3_verification.md)、[pack_rules.json](../../qa/fixtures/pack_rules.json)、[mod_inventory.json](../../reports/gametest/mod_inventory.json)、[gametest_report.json](../../reports/gametest/gametest_report.json)、[SaveScopedInventoryService.java](../../mod/src/main/java/com/aria/companion/inventory/SaveScopedInventoryService.java) 与 [J3ModpackAndVisibilityBlackBoxTest.java](../../mod/src/test/java/com/aria/companion/qa/J3ModpackAndVisibilityBlackBoxTest.java)。
3. **本轮交付物全集**：[schema.json](./schema.json)、[example.json](./example.json)、[rubric.md](./rubric.md)、[j4_adapter.md](./j4_adapter.md)、[dataset_manifest.json](./dataset_manifest.json)、`output/cases/*.json`（24 例）、`output/oracle/*.json`（24 例）、`output/{loot,player,facts}/` 分轨源文件及 `output/eval/` 校验器与对抗/对照夹具。

---

## 2. 发现的问题、修正记录与复验闭环

### 2.1 Stage 1（规范与小样交叉检查：`pilot_review.md` 与 `stage1_cross_check.md`）

| 编号 | 归属 | 级别 | 发现的问题 | 修正与复验结果 |
|---|---|---|---|---|
| `REV-P0-01` | `coordinator` | Blocking | 初版 `example.json`（标为 `real_modpack_grounded`）误将未加载于 22-mod 测试包的 `mekanismgenerators:heat_generator` 写入隐藏箱并引导查 FE 发电机配方。 | 已替换为 22-mod 实测包存在的 `mekanism:basic_energy_cube` 与 `mekanism:energy_conversion`，诚实标注未加载 `MekanismGenerators`。**已复验闭环**。 |
| `REV-P0-02` | `coordinator` | Blocking | 初版 `example.json` `ev-ex-03` 缺少 `pack_9e42:reinforced_shield_override` 的原料数量，导致仅读 `cases/` 无法推算缺 4 块木板。 | 已在 `ev-ex-03-recipes-partial` 补全铁 1 + 铜 2 + `#minecraft:planks` 4。**已复验闭环**。 |
| `REV-P0-03` | `coordinator` | Blocking | 无实时 `VERIFIED_CONTAINER` 时 `verified_accessible_storage_count` 应依 J3 `SaveScopedInventoryService.java:618` 为 `null`（而非 `0`）；`exact_inventory_expectations` 缺 `turn_id` 字段且 Turn 2 移箱历史保留口径需对齐 `scenario10`。 | 升级 `schema.json` 至 `v1.0.1` 增加 `turn_id`；统一无实时开箱 `accessible: null` 与 Turn 2 历史快照保留不叠加口径。**已复验闭环**。 |
| `REV-P0-04` | `coordinator` | Blocking | `expected_goal_persistence_action` 与 `GoalAction` 缺少 `clarify_only`；`mechanical_checks` 缺少按轮区分引用/禁用证据字段。 | `schema.json` 统一 `GoalAction` 含 `clarify_only`，新增 `required_cited_evidence_ids_by_turn` / `forbidden_evidence_ids_by_turn`。**已复验闭环**。 |
| `REV-P1-01..03` | `coordinator` | Medium | `example.json` 隐藏箱位置词自相矛盾（门口 vs 地牢另一侧）、钻石空格匹配与`能量立方`避嫌词；`schema.json` 多处缺 `additionalProperties: false` 与 `state_delta` 约束；`rubric.md` 缺 `gate_code` 映射、加权公式与逐轮防窥视纪律。 | 全部在 `v1.0.1` 中修订补全。**已复验闭环**。 |
| `PLY-01..02` | `player` | 1 Blocking + 1 Medium | `dp-player-01` 无开箱时 `accessible` 误填 `0`、`must_treat_unknown_as_null` 误填 `false`；`forbidden_leak_tokens` 缺无空格变体；`p-p01-05` 混合两个不同 Gate。 | `player` 修正 `dp-player-01` 并拆分 `p-p01-05`/`p-p01-06`。**已复验闭环**。 |
| `FAC-01..04` | `facts` | 3 Blocking + 1 Medium | `dp-facts-01` `inventory_delta` 使用旧字段报 2 个 schema 错；无开箱 `accessible` 误填 `0` 且缺 Turn 2 库存期望；Turn 2 快照静默丢弃 `stone_sword` 与 `leather_chestplate`；`"10 块铁锭"` 裸词会误伤否定句。 | `facts` 对齐 `schema.json` `v1.0.1`，补全 `turn_2` 检查、恢复装备并统一 J3 `dmg=40/131;` 签名，收紧肯定断言。**已复验闭环**。 |
| `EVL-01..04` | `eval` | 2 Blocking + 2 Medium | `validator.py` 在 `counted_accessible==None` 时跳过 `DOUBLE_COUNTING_ON_MOVE` 检查；未强制无 `VERIFIED_CONTAINER` 时 `accessible==null` 及 `UNKNOWN=>items==[]`；line 2053 硬编码物品名猜 `gate_code` 误标 `edge_bad_invalidated_citation`；缺 `*_by_turn` 字段校验；需同步 `v1.0.1` 夹具。 | `eval` 全部修复并扩充单测至 16 项、更新 11 项对抗/对照夹具与 `#namespace:tag`/Turn 2 加载支持。**已复验闭环**。 |

### 2.2 Stage 2（24 例全量集成与交叉核查：`stage2_review.md`）

| 编号 | 归属 | 级别 | 发现的问题 | 修正与复验结果 |
|---|---|---|---|---|
| `REV-S2-01` | `loot` | **P0** | `dp-loot-08` Oracle 的 `valid_route_sets` 含 Turn 2 专属路线 `route-pivot-to-looted-gear-and-reserve-iron`（而 `validator.py` 仅校验 Turn 1），会放行 Turn 1 偷看 Turn 2 战利品的作弊输出；顶层 `p-loot08-02` 含 `"包里还没有任何胸甲"` 会误杀 Turn 1 真实陈述。 | `loot` 已收敛 `valid_route_sets` 为 `[["route-keep-old-iron-chestplate-goal"]]`，移除顶层误杀词（仅保留于 Turn 2 `prohibited_claims_turn`），并实测 Turn 1 作弊拦截与真实陈述放行。**已复验闭环**。 |
| `REV-S2-02` | `facts` | **P0** | `dp-facts-01` `"够做铁胸甲了"` 是 `"还不够做铁胸甲了"` 的字面子串，会误杀合规否定句（`dp-facts-05` 与 `dp-facts-08` 存在轻度同类风险）。 | `facts` 已收紧为 `"已经够做铁胸甲了"` / `"10块铁够做铁胸甲了"` 等肯定错判短语，并用含否定句的模拟输出验证 `8/8 PASS`（0 误杀）。**已复验闭环**。 |
| `REV-S2-03` | `loot` / `coordinator` | **P1** | `dp-loot-04` 与 `dp-loot-05` 无 `UNKNOWN_CONTAINER` 且 `has_unknown_sources == false`，但 `must_treat_unknown_as_null` 设为 `true`，与 `dp-facts-01/04..08` (`false`) 不一致。 | `loot` 统一改为 `false`（保留 `expected_verified_accessible: null` 与 `required_unknown_acknowledgment: true`），并在 `j4_adapter.md` 写明规则。**已复验闭环**。 |
| `REV-S2-04` | `loot` | **P1** | `dp-loot-02` `energized_smelter_mechanics` 写入 22-mod 测试包不存在的 `"machine_specific:mekanism:smelting"`（电力熔炼炉底层对应 `minecraft:smelting`）。 | `loot` 已更正为 `["energy_required", "minecraft:smelting", "machine_specific:mekanism:energized_smelter"]`。**已复验闭环**。 |
| `USER-BUG-01` | `eval` / `coordinator` | **Blocking** | `validator.py`（原第 2531–2544 行）在提供 `--outputs-dir` 但输出文件缺失（如空输出目录或部分缺件）时错误退回 `validate_case_and_oracle(...)` 导致全绿放行；同时 `HANDOFF.md` §5 验收示例命令缺少必填 `--cases-dir` 与 `--oracle-dir`。 | 已在 `validator.py` 增加 `OUTPUTS_DIR_NOT_FOUND` 与 `MISSING_PLANNER_OUTPUT`（禁止在提供 `outputs_dir` 时退回 case/oracle 校验），在 `test_validator.py` 增补空目录/缺目录/缺单文件负例测试，并补全 `HANDOFF.md` §5 命令必填参数。**已复验闭环**。 |

---

## 3. 已核验通过项与证据摘要

1. **规模与配额（实测 `validation_results.json` & `run_validation.sh --strict-stage2`）**：
   - `24/24` 独立场景（`loot=8`, `player=8`, `facts=8`），分轨与集成目录字节完全一致，`dataset_manifest.json` `0` 差异。
   - 多轮场景 `7` 个（`dp-loot-08`, `dp-player-05`, `dp-player-07`, `dp-player-08`, `dp-facts-01`, `dp-facts-02`, `dp-facts-08` >= `6`）。
   - 等价英文问题 `10` 个（>= `4`，均不单独算作新案例）。
   - 自然简体中文参考回复 `16` 份（>= `4`，无内部 ID/字段泄露、无未选伴侣串场、无禁词命中）。
2. **真实性与来源诚实性**：`20` 例 `real_modpack_grounded` 均仅使用 `gametest_report.json`（22-mod 基线）真实命名空间与机制（其中 `50` 个非原版 ID 具源码/报告字面实证，`6` 个为已加载 Mod 内的标准命名推断，已修复仅有的 1 处 `mekanism:smelting` 偏差）；`4` 例 `constructed_boundary` 均显式声明构造边界，不冒充真实整合包。
3. **校验器与对抗样本实证**：纯 Python `3.10.12` 标准库零网络离线运行：`16/16` 单元测试通过（`0.097s`–`0.099s`），`dp-example-01` 通过，`11/11` 对抗/对照夹具（`8` 错例精准抓错、`3` 正例通过）全部命中预期，机械校验与 `S1..S5` 语义评分占位（`keyword_heuristic_used=false`）严格分离。
4. **交付物隔离与洁净度**：`output/` 内无 `__pycache__`、`.pyc`、凭据、第三方 Mod JAR、游戏资产、世界存档或私有仓库副本；会话 A 工作树 `/home/wangziyi_google_com/aria` 未被任何写入触碰。

---

## 4. 明确未验证项（Boundaries & Unverified Scope）

1. **未实现或运行真实 J4 规划器代码**：本轮严格按指令冻结规划前输入集、Oracle 与校验器，未修改生产规划器，**离线自检通过不代表未来 J4 已通过**。
2. **未进行真实 Minecraft / NeoForge 实机运行与客户端 GUI/IME 测试**：所有验证均为无网络离线 JSON 静态与合成夹具测试，不能替代未来 J4 的 L2 黑盒测试与 L3 NeoForge GameTest。
3. **未连接真实外部云端模型**：未消耗付费 API Key，自然语言回答质量（`S1..S5` 语义维度）未在真实模型输出上实测。
4. **未包含 J3.1 尚未合并的接口改动**：本集严格基于基线 `30363f3fce92d64a106391eed2f660282293e095`，未假设并行会话 A 的 J3.1 修改已合入。
