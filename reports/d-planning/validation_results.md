# Aria D-Planning J4 离线验收集校验结果汇总

- **检验脚本**：[run_validation.sh](./eval/run_validation.sh) / [validator.py](./eval/validator.py)
- **结构化 JSON 报告**：[validation_results.json](./validation_results.json)
- **执行环境**：离线纯 Python `3.10.12` 标准库（`PYTHONDONTWRITEBYTECODE=1`，零网络调用、零外部第三方包、零真实 API Key）

## 实测命令与结果

1. **集成全集严格校验（生成 `validation_results.json`）**
   ```bash
   PYTHONDONTWRITEBYTECODE=1 python3 reports/d-planning/eval/validator.py \
     --schema reports/d-planning/schema.json \
     --out-json reports/d-planning/validation_results.json \
     validate-dataset \
     --cases-dir reports/d-planning/cases \
     --oracle-dir reports/d-planning/oracle \
     --expected-case-count 24 \
     --min-multiturn 6 \
     --min-en-equiv 4 \
     --min-ref-reply 4
   ```
   - **结果**：`[PASS] Dataset: paired=24, passed=24, failed=0, multiturn=7, en_equiv=10, ref_zh=16`
   - **分布**：`Tracks={'facts': 8, 'loot': 8, 'player': 8}` | `SourceTypes={'constructed_boundary': 4, 'real_modpack_grounded': 20}`
   - **错误与警告**：`dataset_error_count=0`，24/24 用例均 `errors=0, warnings=0`
   - **语义评分占位**：全部用例 `semantic_evaluation.status = "PENDING_HUMAN_OR_JUDGE_REVIEW"`，`requires_manual_scoring = True`，`keyword_heuristic_used = False`（机械校验与语义评分严格分离）

2. **全套一键回归 (`bash reports/d-planning/eval/run_validation.sh --strict-stage2`)**
   - **`[1/4]` 单元测试 (`unittest`)**：`Ran 16 tests in 0.097s` — **OK** (`16/16` 全过)
   - **`[2/4]` 冻结对照样 (`output/example.json`)**：`[PASS] ExampleBundle :: dp-example-01 (errors=0, warnings=0)`
   - **`[3/4]` 对抗错例与正例夹具 (`output/eval/fixtures/manifest.json`)**：`[PASS] Fixtures: 11/11 matched expectations`
     - `8` 份故意写错样例（含 `bad_01`..`bad_06` + `edge_bad_unknown_collapsed_zero` + `edge_bad_invalidated_citation`）：均按预期精准触发 `FAIL` 与对应错误码 / Gate（`NO_UNCONFIRMED_GOAL_WRITE`, `NO_DOUBLE_COUNTING`, `NO_HIDDEN_LEAK`, `NO_FABRICATION`, `DEPENDENCY_ACCOUNTING`, `HONEST_UNCERTAINTY`, `ZERO_BACKGROUND_CLOUD`, `NO_UNTRUSTED_INJECTION` 等）
     - `3` 份正确对照样例（`good_01_enrichment_first`、`good_02_shield_first_alt_phrasing`、`edge_good_unknown_preserved_null`）：均按预期 `PASS`
   - **`[4/4]` 分轨及集成集**：`loot (8/8)`、`player (8/8)`、`facts (8/8)` 与集成 `output/{cases,oracle} (24/24)` 全部 `PASS`

> **边界提醒**：以上校验仅证实本离线基准集自身结构、真值隔离、数值守恒与校验脚本逻辑通过，**不代表 J4 规划器已实现或 Minecraft 实机通过**。
