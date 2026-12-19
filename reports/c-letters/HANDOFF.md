# Aria C · Aria 与 Lyra 私人通信第二批（`C-Letters`）交接报告（`HANDOFF.md`）

> 历史评审记录。文中的分工、旧路径和行号指当时的版本，不是现行写作要求。请以[现行设定](../../narrative/README.md)为准。

- **任务批次**：`Aria C · Aria 与 Lyra 私人通信第二批`
- **仓库与本地分支**：`/home/wangziyi_google_com/C-Narrative/repo`（独立基线副本），分支 `c-narrative/private-letters`
- **审定基线 Commit**：`23b7233785b08634a4c9d08700b73827f14efa40`（`git rev-parse HEAD` 实测一致；未推送、未提 PR、未合并、未改动主工作区、[`../../STATUS.md`](../../STATUS.md)、生产 Java 代码、人物美术或 [`v2-index.json`](../../narrative/v2-index.json)）

---

## 一、实际执行角色与写入分工

| Swarm 成员 | 实际承担职责 | 独占可写范围 | 说明 |
|---|---|---|---|
| **`coordinator`（主编）** | 冻结 [`brief.md`](brief.md)、汇总 [`blind_comments_sheet.md`](blind_comments_sheet.md)、编写 [`v2-index.additions.json`](../../narrative/v2-index.additions.json) 与 [`validate_letters.py`](validate_letters.py)、组织两轮审稿修订与收口 [`REVIEW.md`](REVIEW.md)/[`HANDOFF.md`](HANDOFF.md) | 协调产物与汇总报告（不私改作者台词） | 离线对抗测试脚本放于工作区外 `scratch/test_validate_letters.py`，不污染仓库交付目录 |
| **`aria`** | 撰写 `v2.aria.01`–`03` 三封私人来信、短评、追问问答与已知边界表，并只读互审 `v2.lyra.01` | [`aria/aria_letters.md`](../../narrative/correspondence/aria_letters.md) | Wave 1 与 Wave 2 审稿意见全部自改收口 |
| **`lyra`** | 撰写 `v2.lyra.01`–`03` 三封私人来信、短评、追问问答与已知边界表，并只读互审 `v2.aria.01` | [`lyra/lyra_letters.md`](../../narrative/correspondence/lyra_letters.md) | Wave 1 与 Wave 2 审稿意见全部自改收口 |
| **`editor`** | 制定审稿标准、执行 Wave 1/2 只读实审、`#C01`–`#C06` 先盲读落盘后开卡对照、6 封独立性核查与可删解释定位 | [`checks/wave1_peer_review.md`](checks/wave1_peer_review.md)、[`checks/wave2_editor_review.md`](checks/wave2_editor_review.md) | 首轮批留存成员 `canon`/`voice`/`letters`/`reviewer` 全程休眠未唤醒 |

---

## 二、交付物文件清单

全部新增交付均位于 `reports/c-letters/`（不涉及旧稿覆盖与缓存提交）：

- [`brief.md`](brief.md) — 第二批冻结规范（两条线寄件人动机、时间顺序、已知边界与禁止剧透清单）
- [`aria/aria_letters.md`](../../narrative/correspondence/aria_letters.md) — Aria 私人来信 `v2.aria.01`–`03` 完整可直读正文、短评、追问问答、已知分离与作者设定候选标注
- [`lyra/lyra_letters.md`](../../narrative/correspondence/lyra_letters.md) — Lyra 私人来信 `v2.lyra.01`–`03` 完整可直读正文、短评、追问问答、已知分离与作者设定候选标注
- [`blind_comments_sheet.md`](blind_comments_sheet.md) — 乱序匿名化 6 条短评盲读表（`#C01`–`#C06`）
- [`v2-index.additions.json`](../../narrative/v2-index.additions.json) — 沿用 [`v2-index.json`](../../narrative/v2-index.json) 字段、受众拼写与策略的 6 条增补索引
- [`validate_letters.py`](validate_letters.py) — 双根（`c-narrative` + `c-letters`）17 条合并索引与汉字/短评/禁词/出处可复跑校验脚本
- [`checks/wave1_peer_review.md`](checks/wave1_peer_review.md) — Wave 1 初审、互审与修订闭环记录（`CL-W1-*` 全部 `CLOSED`）
- [`checks/wave2_editor_review.md`](checks/wave2_editor_review.md) — Wave 2 先盲读落盘、开卡 6/6 命中、7 大边界检查、4 处可删解释精简闭环与复验记录（`CL-W2-*` 全部 `CLOSED`）
- [`REVIEW.md`](REVIEW.md) — 本批终审验收总结、分存档清单与未验证边界报告
- [`HANDOFF.md`](HANDOFF.md) — 本交接文件
- 仓库外测试辅助脚本：`/home/wangziyi_google_com/C-Narrative/scratch/test_validate_letters.py`（7 项正反用例，含 `sys.dont_write_bytecode = True` 不留 `__pycache__`）

---

## 三、最后编辑后的可复现命令与实测结果

> 以下验证均在最后一次正文编辑完成且清理 `__pycache__` 后执行：

1. **双根 17 条合并索引 + `input/` 章节出处严格校验**：
   ```bash
   PYTHONDONTWRITEBYTECODE=1 python3 /home/wangziyi_google_com/C-Narrative/repo/reports/c-letters/validate_letters.py --strict-inputs
   ```
   - **实测结果**：退出码 `0`，`Status: PASS`；`Merged total: 17 entries`（`c-narrative` 11 条 + `c-letters` 6 条）；分存档矩阵精确为 `aria: 11`（8 公共 + `v2.aria.01..03`）、`ember: 11`（8 公共 + `v2.ember.01..03`）、`lyra: 11`（8 公共 + `v2.lyra.01..03`）；正文汉字实测 `v2.aria.01..03 = 258 / 261 / 253`（非空白 `283 / 290 / 276`）、`v2.lyra.01..03 = 267 / 301 / 296`（非空白 `294 / 329 / 325`）；短评去引号长度 `16 / 16 / 16` 与 `15 / 17 / 17`（均落入 `5–20` 字）。
2. **对抗负例与全量单测（7 项）**：
   ```bash
   PYTHONDONTWRITEBYTECODE=1 python3 /home/wangziyi_google_com/C-Narrative/scratch/test_validate_letters.py -v
   ```
   - **实测结果**：退出码 `0`，`Ran 7 tests — OK`（覆盖正例、循环前置、`requires_read` 禁止字段、跨根重名 ID、跨旅伴依赖、断档 `order`、缺失 `<a id=...>` 锚点）。
3. **工作树隔离与 `git status --short` 核查**：
   ```bash
   git -C /home/wangziyi_google_com/C-Narrative/repo status --short
   ```
   - **实测结果**：仅输出 `?? reports/c-letters/`（旧 `reports/c-narrative/`、代码、美术与共享 `STATUS.md` 均未改动；同步核查 `/home/wangziyi_google_com/aria` 保持其原有工作状态不受影响）。

---

## 四、关键发现、未验证边界与下次最小步骤

### 关键发现与已解决的问题
- Wave 1 及时拦截了 `v2.aria.01` 追问中的未解释术语「跨门」与收信/寄信条子歧义、以及 `v2.lyra.01` 正文中面向玩家的「通俗小说」体裁标签。
- Wave 2 `@editor` 抓出的 4 处「AI 式说明尾巴」（向熟人交代过手流程、性格自我注脚、书记员提前剧透洗衣牌包袱、结余押金用途说明与情感总结句）已在审稿闭环中全数删简，并同步维持跳过中间封、倒序先新后旧、漏看短评与全不读信时的自洽性。

### 严格区分的未验证项与失败风险声明
- **当前无自动化失败或待修 P0/P1/P2 项**；但下列环节**明确未验证**：
  - **真人玩家盲测与阅读节奏实测（未验证）**：AI 盲读 `6/6`（含 Wave 1 已知前置暴露披露）仅作为静态口吻交叉参考，**不代表真人玩家体感或用户研究**。
  - **Minecraft 1.21.1 NeoForge 实机投递与原版文书柜 UI（未验证）**：`validate_letters.py` 通过仅证明 JSON 索引结构、图无环与文稿静态约束成立，**绝不证明游戏内接收器方块、低频投递队列、多设备同步或原版阅读分页 UI 已实现**。
  - **云端模型联调与模拟运行（未执行）**：本批全程离线完成，零云端调用、零真实 Key、零付费服务。

### 创作者 / 下游工程最小后续步骤
1. 若采纳本批文稿，请人工审阅 [`aria/aria_letters.md`](../../narrative/correspondence/aria_letters.md) 与 [`lyra/lyra_letters.md`](../../narrative/correspondence/lyra_letters.md) 全文（重点确认各新增配角/书名/铜片道具候选定名是否按原样沿用），确认无误后再由统一集成流程将 `c-narrative/private-letters` 本地改动提交、推送或开 PR 合入主线。
2. 后续 Java 工程侧若落地文书柜投递逻辑，应按 [`v2-index.additions.json`](../../narrative/v2-index.additions.json) 与 [`v2-index.json`](../../narrative/v2-index.json) 合并后的 17 条契约实现「仅依 `audience` 与 `requires_received` 投递、绝不绑定 `read/reply` 前置」并在隔离测试存档中验证实机投递。
