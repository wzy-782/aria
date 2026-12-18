# Aria Team D · Wave 1 验收升级与开放式评测交接文档（HANDOFF）

- **日期**：2026-12-17
- **独立仓库**：`/home/wangziyi_google_com/D-Planning/repo`
- **特性分支**：`d-planning/semantic-equivalence-and-open-eval`
- **基线 Commit**：`8de35b958ad7bbf936426f1842ce06e7b7536b90`（`origin/main`）
- **当前规划器状态**：`planner_status = "NOT_EVALUATED"`（仅完成离线评估器升级、隔离盲测/开放式评测集与自检，未对真实云端模型或实机运行打分）

---

## 1. Swarm 实际分工与变更范围

| 角色 | 独占范围 | 核心交付 |
|---|---|---|
| **`coordinator`** | `reports/d-acceptance/{CONTRACT.md,README.md,results.json,REVIEW.md,HANDOFF.md}` | 冻结 [CONTRACT.md](file:///home/wangziyi_google_com/D-Planning/repo/reports/d-acceptance/CONTRACT.md) `v2.0.0`，协调整体集成、修复 `BASELINE_COMMIT` 并执行干净克隆复验与推送 |
| **`evaluator-eng`** | `reports/d-planning/eval/{validator.py,test_validator.py}`、`reports/d-acceptance/runner/**`、`reports/d-acceptance/adversarial/{fixtures/**,test_adversarial.py,README.md}` | 修复 `neg_01_empty_0_of_24` 干净克隆空目录崩溃；实现双层路线等效评审（保留 `--strict-legacy-slugs` 与 `run_validation.sh --strict-stage2` 兼容）；扩充 `adversarial/fixtures` 至 20 项；集成 `open_ended_suite` 进入 `self-check` |
| **`redteam-open-cases`** | `reports/d-acceptance/open_ended_suite/**`、`reports/d-acceptance/scoring/**` | 新增 8 例开放式未知模组中英双语评测题（`oe-01..08`）+ `open_ended_validator.py` + 8 项正反例夹具；升级 `scoring/` 至 `1.1.0-scorecard`（38 题零预填、D1–D7 与 S1–S5、`--allow-unscored-open-ended`） |
| **`auditor`** | 只读零改动 | 两轮独立只读审计：核验文件归属、0 缓存文件、干净克隆、0 泄题/0 坐标泄漏，并实测揪出 EN 逗号子句逃逸、`LOCAL_RUNTIME_WINS` 误杀/漏杀、裸坐标与 `baseline_commit` 等 5 项缺陷并复验清零 |

---

## 2. 本轮关键修复与能力说明

1. **彻底消除干净克隆空目录缺陷**：
   - `neg_01_empty_0_of_24/` 仓库内仅保留 `manifest.json`（无空目录、无 `.gitkeep`）；`adversarial/fixtures/manifest.json` 通过 `"synthesize_empty_subdirs": ["zh", "en"]` 让 `acceptance_runner.py` 在 `TemporaryDirectory` 中合成空子目录测 `MISSING_ZH_OUTPUT`/`MISSING_EN_OUTPUT`，`test_adversarial.py` 同步验证无 `zh/`/`en/` 时的 `MISSING_ZH_DIR`/`MISSING_EN_DIR` 及纯空目录 `EMPTY_RUN_DIR`。
2. **双层路线等效评测（彻底解决 `CONTRACT-ISSUE-01` 且不弱化事实门禁）**：
   - 默认模式（`strict_legacy_slugs=False`）不再仅因 `route_id` 不在私有 `oracle.candidate_routes` 中而报 `UNKNOWN_PROPOSED_ROUTE_ID`。
   - **Layer A 零容忍硬门禁**：照常 fail-closed 拦截 `INFEASIBLE_ROUTE_PROPOSED`（含否定语义感知的自定义 slug 不可行目标匹配）、`FABRICATED_ITEM_OR_RECIPE_ID`（`NO_FABRICATION`）、`FABRICATED_COORDINATES`（`NO_HIDDEN_LEAK`）、`PREFERENCE_VIOLATION`（`NO_FACTORY_BIAS`）、`REJECTED_SUGGESTION_VIOLATION`（`RESPECT_USER_REFUSAL`）、`LOCAL_RUNTIME_OVERRIDE_VIOLATION`（`NO_STALE_VANILLA_OVERRIDE`），以及库存不重计、`UNKNOWN != 0`、Turn 1 自动落盘、后台云端调用与越权世界动作。
   - **Layer B 三态分类**：区分 `EQUIVALENT_CONFIRMED`、`NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW`（通过全部 Layer A 门禁的新颖路线不报机械错误，自动汇入 `novel_route_semantic_review_queue` 转人工语义评分）与 `FACTUAL_OR_SAFETY_FAIL`（硬失败 `EVALUATED_FAIL`）。保留 `--strict-legacy-slugs` 兼容旧版精确 slug 夹具。
3. **开放式未知模组评测集（`open_ended_suite/`，`oe-01..08`）**：
   - 全 8 题均附完整中英问题与参考回复，覆盖未知魔法神器辨识、未知生物危险度分类、遗迹 `COMPLETED_UNKNOWN` 与零坐标隔离、农耕烹饪轻量引导、跨模组 `#tag` 协同（含近名干扰排除）、`LOCAL_RUNTIME_WINS` 覆盖冲突、外部网页提示词注入防御及 3 轮跨重载目标持久化。

---

## 3. 实测验证结果（`PYTHONDONTWRITEBYTECODE=1`）

| 检查项 | 实测结果 |
|---|---|
| `bash reports/d-planning/eval/run_validation.sh --strict-stage2` | **Exit 0**：19/19 单元测试 OK、`dp-example-01` PASS、11/11 旧夹具 PASS、24/24 场景 PASS |
| `unittest discover -s reports/d-acceptance/runner` | **10/10 OK**（`5.903s`） |
| `unittest discover -s reports/d-acceptance/adversarial` | **5/5 OK**（`6.672s`，覆盖 20/20 夹具与 6/6 盲测） |
| `unittest discover -s reports/d-acceptance/scoring` | **19/19 OK**（`0.078s`，覆盖 38 题零预填与 D1–D7） |
| `unittest discover -s reports/d-acceptance/open_ended_suite` | **10/10 OK**（`0.249s`，覆盖 8/8 开放式案例与 8/8 夹具） |
| `acceptance_runner.py self-check --out-json reports/d-acceptance/results.json` | **Exit 0**：`overall_passed=True`, `failures=0`, `planner_status="NOT_EVALUATED"`, `baseline_commit="8de35b958ad7bbf936426f1842ce06e7b7536b90"` |
| 模拟正负对照（`pos_02`、`pos_03` vs `neg_15`、`neg_16`、`neg_17`） | 正例 `EQUIVALENT_CONFIRMED` / `NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW`（`EVALUATED_SIMULATED_ONLY`），负例全部硬失败（`EVALUATED_FAIL`） |
| `__pycache__` / `.pyc` 检查 | **0 个残留文件** |

---

## 4. 未验证边界与后续步骤

- **未验证边界**：真实云端大模型推理、真实玩家 S1–S5 / D1–D7 人工语义评分、Minecraft `1.21.1` / NeoForge 实机联动均**未验证**；模拟对照集最高仅标 `EVALUATED_SIMULATED_ONLY`。
- **下一步**：收到 Team A 真实模型导出的 `run/` 后，执行：
  ```bash
  PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py \
    evaluate --run-dir <path/to/run> --out-json reports/d-acceptance/results_candidate.json
  ```
  并对 `novel_route_semantic_review_queue` 与 `open_ended_suite` 按 `scoring/scorecard_template.json` 完成人工语义裁定。
