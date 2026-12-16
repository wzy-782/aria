# Aria C-Narrative v2 — 交接文档（`HANDOFF.md`）

## 一、基线与隔离边界

- **工作根目录**：`/home/wangziyi_google_com/C-Narrative/`（`input/` 全程只读；全部正式交付物写入 `output/`；开发脚本与冻结契约存于 `scratch/`）。
- **输入素材核查**：已全文读取 `input/Aria-Module-00-Worldbuilding.md` 至 `Aria-Module-06-Art-and-Interaction.md`；目录下无 `input/B1/` 已有正文，故依 `Module 5.10` 新制 11 份可试读样稿及对应人格卡/台词，并完成了 **Wave 3 用户拍板定案修订**。
- **对照仓库基线与推送分支**：
  - 审计基线：`wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095`（只读独立克隆于 `scratch/repo/`）；
  - 远端归档分支：`c-narrative/v2-samples`（基于 `origin/main` @ `99b617d671b6fc3a4cbd31bc10644af860eacd73` 于 `scratch/push_repo/` 独立推送至 `reports/c-narrative/`）；
  - 全程零改动会话 A 工作区 `/home/wangziyi_google_com/aria`、`main` 分支、共享 `STATUS.md`、构建配置及 `design/narrative-v1/`。
- **工程约束**：基线为 `1.21.1 NeoForge` 纯 Java 发布；未使用付费 Key、未修改全局环境或真实游戏存档。
- **团队与执行模式**：原生活跃 Swarm 看板（`Aria C-Narrative v2`），成员 `coordinator`、`canon`、`voice`、`letters`、`reviewer`，已完成 Wave 1（最小样例交叉检查）、Wave 2（全量 11 篇与 79 条审计）及 Wave 3（用户 6 项定案修订与复验）。

---

## 二、交付文件清单（Deliverables Inventory）

| 路径 | 归属 | 职责与当前状态 |
|---|---|---|
| [output/v2-index.json](v2-index.json) | `coordinator` | 仅索引 11 篇材料（`v2.oscar.01..05`、`v2.ember.01..03`、`v2.curio.01..03`），严禁以已读/回复为投递前置 |
| [output/REVIEW.md](REVIEW.md) | `coordinator` | 三轮审校证据、缺陷闭环、三段最佳样稿（含 Wave 3 极简对白示例）、用户定案台账、未定事项与未验证边界 |
| [output/HANDOFF.md](HANDOFF.md) | `coordinator` | 本交接文档（Wave 3 终版） |
| [output/canon/migration.csv](canon/migration.csv) | `canon` | 79 条严格 6 列 UTF-8 CSV（`隔离` 38 / `改写` 38 / `保留` 3），已同步保留永久死亡、取消关系离队/被动加成/自主生产、`Aria-Trio.png` 视觉方向与对白字数新规 |
| [output/canon/unexamined.md](canon/unexamined.md) | `canon` | 诚实记录本轮已查范围与尚未逐条展开的旧库文件清单 |
| [output/canon/AUDIT_SUMMARY.md](canon/AUDIT_SUMMARY.md) | `canon` | 核心冲突与用户定案裁决摘要 |
| [output/voice/aria_card.md](voice/aria_card.md) | `voice` | Aria 短人格卡（Wave 3：取消被动加成与关系离队、保留永久死亡、`Aria-Trio.png` 基线+6.2 候选、分场景字数表） |
| [output/voice/ember_card.md](voice/ember_card.md) | `voice` | Ember 短人格卡（同上，对齐 `Module 1.3` 作坊家庭） |
| [output/voice/lyra_card.md](voice/lyra_card.md) | `voice` | Lyra 短人格卡（同上，对齐 `Module 1.4` 人类履历变化留白且不指向第 417 号物品） |
| [output/voice/situations.md](voice/situations.md) | `voice` | Wave 3 重制 6 个共同情境×3 人台词（10–37 字自然口语，破除三段式、情境⑤零房屋门窗预设、情境② Lyra 使用指定句） |
| [output/voice/blind_samples.md](voice/blind_samples.md) | `voice` | Wave 3 重洗牌 18 句匿名盲测包（`#B01`–`#B18`） |
| [output/voice/blind_key.md](voice/blind_key.md) | `voice` | Wave 3 盲测答案与句法依据 |
| [output/voice/wave1_blind_sample.md](voice/wave1_blind_sample.md) / [wave1_blind_key.md](voice/wave1_blind_key.md) | `voice` | Wave 1 盲测小样与答案留档 |
| [output/letters/oscar_retirement.md](letters/oscar_retirement.md) | `letters` | 《奥斯卡的退休》5 份材料（`v2.oscar.02` 已正式定稿保留旧橡木凳留白） |
| [output/letters/ember_letters.md](letters/ember_letters.md) | `letters` | Ember 3 封家书（Wave 3 已精简短评至 27–35 字、追问回答至 41–61 字，消除三段式并保持已知边界完整） |
| [output/letters/independent_curios.md](letters/independent_curios.md) | `letters` | 3 则独立藏品（`v2.curio.01` 明确毫无危险） |
| [output/checks/REVIEW_RULES.md](checks/REVIEW_RULES.md) | `reviewer` | 审校规则（已纳入 Wave 3 字数规范、去三段式与用户 6 项定案） |
| [output/checks/wave1_review.md](checks/wave1_review.md) / [wave2_blind_review.md](checks/wave2_blind_review.md) / [wave2_checks.md](checks/wave2_checks.md) / [wave3_review.md](checks/wave3_review.md) | `reviewer` | Wave 1/2/3 三轮盲读与 7 大边界/出处实核档案（`P0=0`、未闭环 `P1=0`） |
| `scratch/STAGE0_FREEZE.md` / `scratch/validate_v2.py` / `scratch/test_validator.py` | `coordinator` | 冻结契约、离线校验器与 7 类反例对抗脚本（仅存于 `scratch/`） |

---

## 三、实际命令及结果（Executed Commands & Results）

> **注意**：以下命令验证静态结构、索引引用、字数/防回归门禁与对抗反例拦截；**不代表** Minecraft 实机或真人用户测试通过。

1. **基线版本核验**：
   `git -C /home/wangziyi_google_com/C-Narrative/scratch/repo rev-parse HEAD` → `30363f3fce92d64a106391eed2f660282293e095`（退出码 `0`）。
2. **全量产物离线静态校验（Wave 3 最终编辑后实跑）**：
   `python3 /home/wangziyi_google_com/C-Narrative/scratch/validate_v2.py` → `PASS: 0 errors, 0 warning(s)`（退出码 `0`）。
3. **对抗破坏自测（Wave 3 最终编辑后实跑）**：
   `python3 /home/wangziyi_google_com/C-Narrative/scratch/test_validator.py` → `ALL 7 ADVERSARIAL TESTS CAUGHT AS EXPECTED`（退出码 `0`）。
4. **对白精简字数与 CSV 统计实核**：
   - `situations.md` 18 条实测字数：情境① `36/37/36`、情境② `16/16/22`、情境③ `31/25/33`、情境④ `24/28/27`、情境⑤ `15/20/10`、情境⑥ `21/23/21`，且与 `blind_samples.md` `18/18` 逐字一致；
   - `canon/migration.csv`：`79` 条（`隔离` `38`、`改写` `38`、`保留` `3`）。
5. **分支与主工作树隔离核验**：
   `/home/wangziyi_google_com/aria` 全程保持干净 `main` @ `99b617d671b6fc3a4cbd31bc10644af860eacd73`。

---

## 四、关键发现与 Wave 3 改进

1. **短句与破除三段式显著降低“AI 作文感”**：Wave 2 全套台词多为 60–115 字三段式表达；Wave 3 按用户新规（打招呼/简单回应 `2–15` 字、日常随口 `5–20` 字、普通闲聊 `15–50` 字，允许一句话/一词且不硬塞完整人设）重制后，既保留了核心关注点差异，又消除了游戏内啰嗦感与房屋门窗预设。
2. **明确分离“永久死亡机制保留”与“关系系统不干预正常游戏”**：已在 `canon/` 与 `voice/` 全部修正此前把硬核永久死亡整条隔离的偏差，确立「保留永久死亡/恋爱/关系与情绪表达，仅取消关系恶化离队与功能干预、取消 3 项被动数值加成与自主生产/取物」。
3. **旧库不可全局替换复用**：`星图协会`、`大断层`、`灰炉镇`、`折光台`、`十三颗星`、`柯林`、`老耿` 等均属 v1 废弃或虚构设定，必须依 `migration.csv` 隔离或重写。

---

## 五、下次最小步骤（Next Minimal Runnable Step）

1. **查看并同步远端分支 `c-narrative/v2-samples` 最新提交**：已把 Wave 3 全部定案修订推送至 `origin/c-narrative/v2-samples`（`reports/c-narrative/`）。
2. **扩写或落地接入**：
   - 若继续叙事生产：可按已定稿的 Wave 3 对白字数表与三层人格卡，扩写 Aria / Lyra 私人通信或第二批独立藏品，并用 `output/voice/blind_samples.md` 做真人小范围试读；
   - 若准备工程对接：在后续 `J4`/`J6` 阶段把三张人格卡的分场景字数表与 `v2-index.json`（含 `requires_received` 无环投递与搬家防重发规则）接入 Java 提示词与文书柜模块。
