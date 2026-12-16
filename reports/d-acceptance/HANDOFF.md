# Aria D · J4 离线验收工具与盲测集交接文档（HANDOFF）

- **日期**: 2026-12-16
- **独立仓库目录**: `/home/wangziyi_google_com/D-Planning/repo`
- **本地分支**: `d-planning/acceptance-runner`
- **审定基线 Commit**: `23b7233785b08634a4c9d08700b73827f14efa40`（`origin/main`）
- **当前规划器验收状态**: `planner_status = "NOT_EVALUATED"`（A 会话尚未交付真实 `run/` 导出，本轮仅完成离线验收工具、盲测题、正反例夹具与评分体系搭建与自检）

---

## 1. Swarm 实际角色与独占写入边界

| 角色 | 独占变更路径 | 职责与交付 |
|---|---|---|
| **`coordinator`（主控）** | `reports/d-acceptance/{CONTRACT.md,README.md,results.json,REVIEW.md,HANDOFF.md}` | 冻结 `CONTRACT.md`、复验原 `run_validation.sh --strict-stage2`、跨 Worker 联调审稿、修复 4 条盲测 `en_equiv` 元数据不一致、出具 `results.json` 与交接文档 |
| **`runner`** | `reports/d-acceptance/runner/{acceptance_runner.py,test_acceptance_runner.py,README.md}` | 纯 Python 3.10+ 标准库 CLI（`self-check` / `evaluate --run-dir`），严格目录与清单元数据校核、调用只读 `validator.py`、临时构建 EN 10 题子集、ZH/EN 结构一致性比对、`CONTRACT-ISSUE-01` 队列分类、四层状态封顶 |
| **`redteam`** | `reports/d-acceptance/adversarial/{blind_cases/,blind_oracle/,fixtures/,test_adversarial.py,README.md}` | 新增 6 例物理隔离盲测题（`dp-blind-01..06`，覆盖重叠 Tag 池、>128 截断尾部材料、`PARTIAL` 无电/无热源六概念分离、历史箱移入背包不重计、一次性消耗品 vs `CATALYST`/`TOOL`、跨档隔离与 Turn-2 拒绝）与 15 项控制夹具（1 正例 `positive_sim_run` + 14 负例 `neg_01`..`neg_14`） |
| **`review`** | `reports/d-acceptance/scoring/{scorecard_template.json,scorecard_template.md,error_taxonomy.json,comparison_report_template.md,scoring_helper.py,test_scoring.py,README.md}` | 冻结 24+6 零预填 S1–S5 评分模板、案例级错误分类表、四层隔离对照报告模板与 `scoring_helper.py` 强制校验器 |

> **隔离遵守确认**：未修改 `reports/d-planning/`、`docs/`、`mod/`、`STATUS.md`、E–H 目录、`/home/wangziyi_google_com/aria` 或 A 的工作树；未 push、未建 PR、未合并、未使用付费 API。

---

## 2. 实跑复现命令与观测结果

以下命令均在 `/home/wangziyi_google_com/D-Planning/repo` 下以 `PYTHONDONTWRITEBYTECODE=1` 实测通过（仓库内 `0` 个 `__pycache__`/`.pyc` 残留）：

1. **原 D 阶段严格基线校验**:
   ```bash
   bash reports/d-planning/eval/run_validation.sh --strict-stage2
   ```
   - **实测结果**：Exit `0`（单元测试 `16/16 OK`、`dp-example-01` PASS、`11/11` 对照夹具 PASS、`loot 8/8`、`player 8/8`、`facts 8/8`、集成 `24/24` PASS）。
2. **新增 6 例盲测集原校验器直检**:
   ```bash
   PYTHONDONTWRITEBYTECODE=1 python3 reports/d-planning/eval/validator.py validate-dataset \
     --cases-dir reports/d-acceptance/adversarial/blind_cases \
     --oracle-dir reports/d-acceptance/adversarial/blind_oracle \
     --expected-case-count 6
   ```
   - **实测结果**：Exit `0`（`paired=6, passed=6, failed=0, multiturn=2, en_equiv=6, ref_zh=6`，`0` errors，`0` warnings）。
3. **三组纯标准库单元测试**:
   - `runner/test_acceptance_runner.py`：`Ran 10 tests in 4.020s — OK`
   - `adversarial/test_adversarial.py`：`Ran 5 tests in 4.047s — OK`
   - `scoring/test_scoring.py`：`Ran 17 tests in 0.120s — OK`
4. **评分模板零预填检查**:
   - `scoring_helper.py validate-template reports/d-acceptance/scoring/scorecard_template.json`：`[PASS] validate-template: cases=30 (frozen_24=24, blind_6=6), errors=0`（且脚本核对 30 题 `en_equiv`/`multiturn` 元数据 `TOTAL_MISMATCHES: 0`）。
5. **验收总入口 `self-check`（输出 `reports/d-acceptance/results.json`）**:
   ```bash
   PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
     self-check --out-json reports/d-acceptance/results.json
   ```
   - **实测结果**：Exit `0`，`planner_status="NOT_EVALUATED"`，`overall_passed=True`，`verification_layers={"structural_pass": null, "simulated_reasoning": false, "real_model": false, "human_scoring": false}`，`failures=0`，其中 `adversarial_fixtures` **15/15 全部命中预期**。
6. **独立空目录与正例/未知命令专项复核**:
   - 空目录 `/tmp/aria_d_empty_run_verify` 执行 `evaluate`：**Exit `1`**，输出 `planner_status=EVALUATED_FAIL` 与 `EMPTY_RUN_DIR`（随后已清理临时目录）。
   - `evaluate --run-dir reports/d-acceptance/adversarial/fixtures/positive_sim_run`：**Exit `0`**，`planner_status=EVALUATED_SIMULATED_ONLY`（`simulated_reasoning=true, real_model=false, human_scoring=false`，严格封顶不得标为 `EVALUATED_PASS`）。
   - 未知子命令 `acceptance_runner.py invalid-mode`：**Exit `2`**（非零失败）。

---

## 3. 发现的契约问题与验证层次严格区分

1. **契约问题清单（已写入 [CONTRACT.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/CONTRACT.md)）**:
   - `CONTRACT-ISSUE-01`：`0/24` `CaseInput` 暴露全部 `oracle.candidate_routes[].route_id`（且 `dp-facts-02`/`dp-facts-08`/`dp-player-08` Turn 2 引用了 Turn 1 未暴露的路线别名）。保持输入零泄题与 `validator.py` 只读 fail-closed；若候选输出无任何 Gate 错误而仅因自定义 `route_id` 字符串不匹配失败（如 `neg_13`），`runner` 在报错的同时自动登记到 `contract_issue_01_review_queue` 转人工等效路线裁定。
   - `CONTRACT-ISSUE-02`：精确 10 题 EN 等价题（多轮 EN 3 题 100% 覆盖 Turn 2 英文）；`PlannerOutput` `additionalProperties: false` 且锁定 `reply_zh`，EN 验收使用 `TemporaryDirectory` 临时替换问题文本，跨语言比对仅检结构/证据/库存/目标状态一致，拒绝逐字比对。
   - `CONTRACT-ISSUE-03`：运行导出采用 `run/manifest.json`（`run_record_version="1.0.0-run"`），与旧夹具版本严格区分，拒绝未知 `execution_mode`/`planner_mode` 及伪装实时模型。
   - `CONTRACT-ISSUE-04`：对齐 `J3.1` (`P1-001`/`P1-002`/`P2-01`/`P2-02`) 与 `J3.2-T1` 六概念分离；注意原 `schema.json` `track` 仅允许 `loot/player/facts/example`（盲测用例使用合法 `track` 搭配 `dp-blind-01..06` ID）。
2. **已验证与未验证严格边界**:
   - **已完成**：文档与契约对齐、静态代码与目录隔离审查、全部自动化单元测试、离线盲测/负例/正例模拟控制夹具（`positive_sim_run` 仅证明工具不恒失败，不代表 J4 推理通过）。
   - **未验证（禁止宣称通过）**：真实云端模型推理（未调用付费 Key）、A 会话实际生产规划器导出（`NOT_EVALUATED`）、人工 S1–S5 语义评分、Minecraft `1.21.1` + NeoForge 实机联动。

---

## 4. 当前工作区 `git status --short`

（交付前在 `/home/wangziyi_google_com/D-Planning/repo` 复查应仅见 `?? reports/d-acceptance/`，具体实测输出见本轮最终回复。）

---

## 5. 下一次接收 A 交付 `run/` 的最小操作步骤

1. 先核实收到的 `run/` 来源与 `manifest.json`（`1.0.0-run`、分支/commit 来源、模型是否为真实云端或离线模拟）。
2. 运行结构与跨语言验收：
   ```bash
   PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
     evaluate --run-dir <path/to/run> --out-json reports/d-acceptance/results_candidate.json
   ```
3. 若出现纯 `CONTRACT-ISSUE-01` 队列或 EN 等价路线分歧，复制 `scoring/scorecard_template.json` 由人工完成 S1–S5 与等效路线裁定后，再用 `--scorecard <filled.json>` 复核，未获真实模型 + 人工评分双通过前严禁宣称 J4 整体验收通过。
