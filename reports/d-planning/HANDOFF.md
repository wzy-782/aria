# Aria D-Planning — J4 动态冒险规划离线验收集交接文档（HANDOFF）

## 1. 基线与工作区隔离说明

- **仓库与基线版本**：`wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095`（独立只读克隆位于 `.`，已检出精确提交）。
- **独立根目录**：`/home/wangziyi_google_com/D-Planning/`（`input/` 只读，交付物全部位于 `output/`，审稿与工作草稿位于 `scratch/`）。
- **会话隔离声明**：全程未触碰、未切换、未修改并行会话 A 的工作树 `/home/wangziyi_google_com/aria` 及其任何 `STATUS.md`、构建文件或正式资产；未假设 J3.1 已合并；未使用付费 Key、未推送、未安装到真实游戏实例。
- **成员执行实况**：通过 Swarm 登记 5 名 Worker（`loot`、`player`、`facts`、`eval`、`reviewer`）并完成「冻结规范 → Stage 1 小样交叉检查与修正 → Stage 2 全量集成 → 独立复审闭环」两轮验收。

---

## 2. 交付物文件清单（均位于 `output/`）

| 路径 | 用途与内容 |
|---|---|
| [output/schema.json](./schema.json) | 冻结 `v1.0.1` JSON Schema（严格分离 `CaseInput`、`CaseOracle`、`PlannerOutput`、`ExampleBundle`，对齐 J3 `null` 库存口径与多轮校验字段） |
| [output/example.json](./example.json) | 冻结最小完整对照样（`dp-example-01`，仅作文档对照，不混入 `cases/`） |
| [output/rubric.md](./rubric.md) | 评分规则 `v1.0.1`（7 项硬性一票否决门禁 `G-FAB`/`G-LEAK`/`G-DBL`/`G-GOAL`/`G-CLOUD`/`G-FACT`/`G-PREF` + 5 项加权语义评分 `S1..S5` + 多轮逐轮投喂规则） |
| [output/cases/](./cases) (`24` 个 `.json`) | 集成后的待测规划器输入集（`dp-loot-01..08`、`dp-player-01..08`、`dp-facts-01..08`；零隐藏真值与 Oracle 字段泄露） |
| [output/oracle/](./oracle) (`24` 个 `.json`) | 集成后的评测侧真值与判据（含隐藏真值、禁用泄露词、候选路线、必要判断、可接受替代、禁止结论、立即可验证一步、多轮预期变化、机械检查项与 `16` 份自然中文参考回复） |
| [output/dataset_manifest.json](./dataset_manifest.json) | 全集 24 例元数据目录（主题、来源类型、伴侣分布、多轮/英文等价/中文参考回复标记） |
| [output/loot/](./loot)、[output/player/](./player)、[output/facts/](./facts) | 三轨作者各自维护的 `cases/` 与 `oracle/`（与集成目录逐字节一致） |
| [output/eval/](./eval) | 纯 Python 3.10 标准库无网络离线校验器（`validator.py`、`test_validator.py`、`run_validation.sh`、`README.md` 与 `fixtures/` 下 8 份故意错例 + 3 份正例） |
| [output/validation_results.json](./validation_results.json) 与 [output/validation_results.md](./validation_results.md) | 全量校验实测结果报告 |
| [output/j4_adapter.md](./j4_adapter.md) | 未来接入 J4 纯 Java 规划器（`planning.*` / `memory.*`）的字段映射、逐轮防窥视运行流程与边界说明 |
| [output/REVIEW.md](./REVIEW.md) | 独立审稿与问题闭环全记录 |

---

## 3. 实际执行的验证命令及结果

> 环境：离线 Linux，Python `3.10.12`（零第三方 pip 包，零网络请求，设置 `PYTHONDONTWRITEBYTECODE=1` 无缓存生成）。

1. **生成集成校验 JSON 报告**：
   ```bash
   PYTHONDONTWRITEBYTECODE=1 python3 reports/d-planning/eval/validator.py \
     --schema reports/d-planning/schema.json \
     --out-json reports/d-planning/validation_results.json \
     validate-dataset \
     --cases-dir reports/d-planning/cases \
     --oracle-dir reports/d-planning/oracle \
     --expected-case-count 24 --min-multiturn 6 --min-en-equiv 4 --min-ref-reply 4
   ```
   - **实测结果**：退出码 `0`；`[PASS] Dataset: paired=24, passed=24, failed=0, multiturn=7, en_equiv=10, ref_zh=16`（`Tracks={'facts': 8, 'loot': 8, 'player': 8}`，`SourceTypes={'constructed_boundary': 4, 'real_modpack_grounded': 20}`，`dataset_error_count=0`，24/24 用例 `errors=0, warnings=0`）。
2. **一键全量严格回归**：
   ```bash
   bash reports/d-planning/eval/run_validation.sh --strict-stage2
   ```
   - **实测结果**：退出码 `0`（`ALL VALIDATION CHECKS PASSED.`）：
     - `[1/4]` `unittest`：`Ran 16 tests in 0.097s`（`OK`）
     - `[2/4]` `validate-example`：`[PASS] ExampleBundle :: dp-example-01 (errors=0, warnings=0)`
     - `[3/4]` `validate-fixtures`：`[PASS] Fixtures: 11/11 matched expectations`（8 错例全抓、`3` 正例全过）
     - `[4/4]` 分轨（`loot 8/8`、`player 8/8`、`facts 8/8`）及集成（`24/24`）全部 `PASS`
3. **洁净度与隔离核查**：
   - `output/` 共 `123` 个文件（含本 `HANDOFF.md` 与 `REVIEW.md`），仅限 `.json` / `.md` / `.py` / `.sh`；无 `__pycache__`、无凭据、无第三方 Mod、无游戏资产、无存档、无仓库副本；会话 A 的 `git status` 未被任何本会话操作改动。

---

## 4. 关键发现与待决事项

1. **关键技术对齐发现**：
   - **无实时开箱必须为 `null`**：按 J3 `SaveScopedInventoryService.java:618`，只要回合内没有正在打开的 `VERIFIED_CONTAINER`，`verified_accessible_storage_count` 必须保持 `null`（不能塌缩成 `0`），已在全部 24 例与 `validator.py` 中强制落实。
   - **移仓保留历史快照但严禁累加**：依 J3 `scenario10`，物品从箱子移入背包但未重开箱子时，历史快照数值保留而绝不能与随身现货叠加（已在 `dp-facts-01`、`example.json` 与 `validator.py` 增量逻辑对齐）。
   - **22-Mod 实测包边界诚实**：基线测试包仅加载基础 `mekanism`（无 `MekanismGenerators` 且无 `mekanism:smelting`），相关案例已诚实反映电源缺口与底层 `minecraft:smelting`。
   - **多轮防作弊与否定句保护**：在终审中及时发现了跨回合 `valid_route_sets` 放行 Turn 2 路线与中文否定句字面子串误伤的风险并完成收紧。
2. **待决事项与未验证边界**：
   - **未实施 J4 生产规划器**：本集仅冻结离线评测基线，**评测集自检通过不代表 J4 已实现或已通过**。
   - **需待会话 A 完成 J3.1 合入后再开启 J4**：J4 开发前需以合并 J3.1 后的最新主线接口为准核对 `ModpackKnowledgePort` / `InventoryAwarenessPort`。
   - **真实 MC 客户端 GUI/IME 与真实云端 LLM 语义质量**：仍待未来 J4 接入后的 L2/L3 与受控实测验证。

---

## 5. 下次最小可执行步骤

1. 等待或确认会话 A 的 **J3.1** 修复已合并且主仓库通过基准构建后，在主工程规划实现分支中依据 [output/j4_adapter.md](./j4_adapter.md) 设计 `com.aria.companion.planning.*` 与 `memory.*` 的 Java 契约。
2. 先编写纯 Java 测试适配器读取 [output/cases/](./cases) 逐轮投喂 J4 候选实现并导出 `PlannerOutput` JSON，再用以下命令执行首轮回归与规划器输出验收：
   ```bash
   bash reports/d-planning/eval/run_validation.sh --strict-stage2
   PYTHONDONTWRITEBYTECODE=1 python3 reports/d-planning/eval/validator.py \
     --schema reports/d-planning/schema.json \
     validate-dataset \
     --cases-dir reports/d-planning/cases \
     --oracle-dir reports/d-planning/oracle \
     --outputs-dir <run_outputs_dir> \
     --expected-case-count 24 --min-multiturn 6 --min-en-equiv 4 --min-ref-reply 4
   ```
   确认机械门禁 100% 通过后再进入 `rubric.md` §3 语义评分与 NeoForge GameTest 集成验证。
