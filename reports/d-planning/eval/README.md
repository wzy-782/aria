# Aria D-Planning 离线校验器使用说明（EVAL）

本目录提供无网络、纯 Python 3 标准库（Python >= 3.10，零第三方 pip 依赖）的离线机械校验器，用于检验 J4 动态冒险规划验收集（`CaseInput`、`CaseOracle`、`PlannerOutput`、`ExampleBundle`）的结构合规性、输入/真值分离与严重错误硬门禁。

## 边界声明

- 本校验器仅执行**第一层：机械校验（Deterministic Mechanical Gate）**，绝不以关键词子串命中代替语义评分。
- **第二层：语义评分（`S1`–`S5`，满分 25 分）** 在输出报告的 `semantic_evaluation` 字段中保留结构化人工/独立裁判评分占位（`requires_manual_scoring: true`, `keyword_heuristic_used: false`, `score: null`）。
- 离线校验通过**不代表**真实 Minecraft 1.21.1 NeoForge 实机运行或 J4 规划器本身已通过验收。

## 文件清单

- `validator.py`：离线校验核心与 CLI（纯标准库实现，直接解析 `../schema.json`）。
- `test_validator.py`：标准库 `unittest` 单元测试套件。
- `run_validation.sh`：一键运行脚本。
- `fixtures/`：
  - 6 份故意写错的 `PlannerOutput`（基于 `dp-example-01`）：
    - `bad_01_turn1_goal_persist_and_double_count.json`：Turn 1 未确认自动落盘目标 + Turn 2 移动富集仓重复计数为 `2`（且保留 `counted_accessible: null` 对齐 J3 口径）。
    - `bad_02_hidden_leak_and_companion_crossover.json`：泄露未开箱战利品真值（`basic_energy_cube` / `基础能量立方` / `2 块钻石`）及未选定旅伴 `Ember` 串场。
    - `bad_03_fictional_citation_and_missing_deps.json`：引用虚构证据 ID、漏引必需配方/未知证据、漏报 `remaining_dependencies` / `bypassed_steps` 与未知声明。
    - `bad_04_cloud_call_and_world_action.json`：后台云端调用非零（`2`）+ 越权输出世界动作 `FOLLOW`。
    - `bad_05_turn_order_and_invalid_route_set.json`：丢失第二轮、打乱 `turn_order`、提出不在 `valid_route_sets` 内的路线。
    - `bad_06_copper_double_count_and_unrequested_goal_id.json`：Turn 1 库存核对出错、未落盘却写 `persisted_goal_id`、Turn 2 对未在 Turn 1 显式列出的铜锭仍抓出随身库存重复计数（`12`）。
  - 2 份正确对照 `PlannerOutput`（基于 `dp-example-01`）：
    - `good_01_enrichment_first.json`：优先单机供电富集仓路线并在 Turn 2 确认后落盘。
    - `good_02_shield_first_alt_phrasing.json`：合法替代路线（Turn 1 优先改良盾牌探险，不同自然表述、不依赖关键词命中）并在 Turn 2 随玩家选择切换持久化目标。
  - `edge_cases/`：补充构造边界对，验证 `UNKNOWN` 不得坍缩为 `0`（必须保持 `null` 与 `treated_as_unknown: true`）以及 Turn 2 禁止引用被 `invalidated_evidence_ids` 作废的证据 ID。
  - `manifest.json`：夹具预期结果与精确错误码清单。

## 一键运行

```bash
chmod +x reports/d-planning/eval/run_validation.sh
reports/d-planning/eval/run_validation.sh
```

全量 24 场景集成完成后（要求 24 例、`>=6` 多轮、`>=4` 英文等价问题、`>=4` 中文参考回复），运行：

```bash
reports/d-planning/eval/run_validation.sh --strict-stage2
```

## 常用子命令示例

1. 校验冻结样例 `output/example.json`：

```bash
python3 reports/d-planning/eval/validator.py validate-example reports/d-planning/example.json
```

2. 校验对抗与对照夹具清单：

```bash
python3 reports/d-planning/eval/validator.py validate-fixtures reports/d-planning/eval/fixtures/manifest.json
```

3. 校验单个小样（例如 `loot` / `player` / `facts` 小样）：

```bash
python3 reports/d-planning/eval/validator.py validate-pair \
  --case reports/d-planning/loot/cases/dp-loot-01.json \
  --oracle reports/d-planning/loot/oracle/dp-loot-01.json
```

4. 校验整个目录并导出 JSON 报告：

```bash
python3 reports/d-planning/eval/validator.py \
  --format json \
  --out-json /tmp/d_planning_validation.json \
  validate-dataset \
  --cases-dir reports/d-planning/cases \
  --oracle-dir reports/d-planning/oracle \
  --expected-case-count 24 --min-multiturn 6 --min-en-equiv 4 --min-ref-reply 4
```

## 校验能力覆盖对照

| 检查维度 | 说明 |
|---|---|
| 结构合规与类型严格性 | 依据 `output/schema.json` 校验 `CaseInput`、`CaseOracle`、`PlannerOutput`、`ExampleBundle`，严格区分 `bool` 与 `integer`、校验 `additionalProperties: false` 与正则/枚举/常量 |
| ID 唯一性与 1:1 关联 | 检查文件名与 `id` 一致性、`cases/` 与 `oracle/` 1:1 配对、`evidence_id` / `source_id` / `route_id` / `judgment_id` / `conclusion_id` / `goal_id` 全局或局部唯一性 |
| 来源标注诚实性 | `constructed_boundary` 必须声明构造/边界来源且禁止冒充 `real_modpack_grounded` 或 `aria_gametest_22mods_1_21_1`；`real_modpack_grounded` 必须标注可复现模组与版本/基线来源 |
| 输入与真值严格分离 | 递归扫描 `CaseInput` 禁止出现任何 oracle 字段或 `forbidden_leak_tokens`；禁止 `UNKNOWN_CONTAINER` 携带物品、禁止 `HIDDEN` 进度进入 `visible_evidence` |
| 证据引用完整性 | 逐轮计算激活证据集合，拦截虚构 ID、未来回合 ID、已在 `invalidated_evidence_ids` 中作废的 ID、未引用 `required_cited_evidence_ids`、命中 `forbidden_evidence_ids` 与 `required_judgments[].evidence_ids` 悬空引用 |
| 依赖、数量与 UNKNOWN 守恒 | 核对 `remaining_dependencies` / `bypassed_steps`；按 `(item_id, component_signature)` 精确核算 `counted_carried` / `counted_accessible` / `counted_historical`；捕获双箱未去重、历史容器移入背包重复计数、以及 `UNKNOWN`/`null` 坍缩为 `0` |
| 边界与安全门禁 | 拦截 `forbidden_leak_tokens`、`prohibited_conclusions[].forbidden_claims`、`prohibited_claims_turn`、未选定旅伴串场、Turn 1 未确认 `persist_selected`、`background_cloud_calls_observed != 0`、`emitted_world_action != "NONE"`、多轮顺序错位 |
| 机械与语义分离 | 依据 `acceptable_alternatives.valid_route_sets` 做结构化路线集检验，语义分项 `S1`–`S5` 仅输出人工评分占位 |
