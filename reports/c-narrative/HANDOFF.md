# Aria C-Narrative v2 — 交接文档（`HANDOFF.md`）

## 一、基线与隔离边界

- **工作根目录**：`/home/wangziyi_google_com/C-Narrative/`（`input/` 全程只读；全部正式交付物写入 `output/`；开发脚本与冻结契约存于 `scratch/`）。
- **输入素材核查**：已全文读取 `input/Aria-Module-00-Worldbuilding.md` 至 `Aria-Module-06-Art-and-Interaction.md`；目录下无 `input/B1/` 已有正文，故依 `Module 5.10` 与任务要求新制 11 份可试读样稿及对应人格卡/台词。
- **对照仓库基线**：`wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095`（独立克隆并只读检出于 `/home/wangziyi_google_com/C-Narrative/scratch/repo/`，未修改仓库任何文件）。
- **并发与工作树隔离**：原工程工作区 `/home/wangziyi_google_com/aria` 正由会话 A 修复 `J3.1`，本会话全程零修改其工作树、共享 `STATUS.md`、构建配置及正式资产，且**未假设 `J3.1` 已合并**。
- **工程与发布约束**：基线为 `1.21.1 NeoForge` 纯 Java 发布（玩家无需 Python/Node/后台服务）；未推送、未发布、未使用任何付费 Key、未修改全局环境或真实游戏存档。
- **团队与执行模式**：原生活跃 Swarm 看板（`Aria C-Narrative v2`），成员 `coordinator`（主编）、`canon`、`voice`、`letters`、`reviewer`，互斥目录并行 + Wave 1 最小样例门禁交叉检查 + Wave 2 全量审校与复验闭环。

---

## 二、交付文件清单（Deliverables Inventory）

| 路径 | 归属 | 大小 / 规模 | 职责与状态 |
|---|---|---|---|
| [output/v2-index.json](v2-index.json) | `coordinator` | 7,243 B（仅索引 11 篇） | 收录 `v2.oscar.01..05`、`v2.ember.01..03`、`v2.curio.01..03` 全部 8 项必含字段；禁止将已读/回复设为投递前置 |
| [output/REVIEW.md](REVIEW.md) | `coordinator` | 审稿总报告 | 含审查范围、Wave 1/2 证据、全部失败与修订闭环记录、**三段最佳样稿**、**争议清单**、未定事项与未验证边界 |
| [output/HANDOFF.md](HANDOFF.md) | `coordinator` | 本交接文档 | 基线、文件清单、实测命令与结果、关键发现、待决事项与下次最小步骤 |
| [output/canon/migration.csv](canon/migration.csv) | `canon` | 36,831 B（79 条记录） | 严格 6 列 UTF-8 CSV（`隔离` 39 / `改写` 35 / `保留` 5），覆盖 24 个目录及 8 大审查重点 |
| [output/canon/unexamined.md](canon/unexamined.md) | `canon` | 9,988 B | 诚实记录本轮已查范围与尚未逐条展开的旧库文件清单 |
| [output/canon/AUDIT_SUMMARY.md](canon/AUDIT_SUMMARY.md) | `canon` | 6,728 B | 10 类核心冲突裁决要点摘要 |
| [output/voice/aria_card.md](voice/aria_card.md) | `voice` | 12,884 B | Aria 短人格卡（严格三层分离，选角禁机构/秘密） |
| [output/voice/ember_card.md](voice/ember_card.md) | `voice` | 12,877 B | Ember 短人格卡（对齐 `Module 1.3` 作坊家庭，无 v1 矿镇设定） |
| [output/voice/lyra_card.md](voice/lyra_card.md) | `voice` | 12,900 B | Lyra 短人格卡（对齐 `Module 1.4` 正常人类履历与变化留白，不指向第 417 号物品） |
| [output/voice/situations.md](voice/situations.md) | `voice` | 6,366 B | 6 个共同情境 × 3 位旅伴（共 18 条）面向玩家纯口语台词 |
| [output/voice/blind_samples.md](voice/blind_samples.md) | `voice` | 5,322 B | Wave 2 全量 18 句匿名盲测包（`#B01`–`#B18`） |
| [output/voice/blind_key.md](voice/blind_key.md) | `voice` | 6,633 B | Wave 2 盲测独立答案与句法依据 |
| [output/voice/wave1_blind_sample.md](voice/wave1_blind_sample.md) | `voice` | 1,694 B | Wave 1 盲测小样（`#S1`–`#S3`） |
| [output/voice/wave1_blind_key.md](voice/wave1_blind_key.md) | `voice` | 3,506 B | Wave 1 盲测答案 |
| [output/letters/oscar_retirement.md](letters/oscar_retirement.md) | `letters` | 23,434 B | 《奥斯卡的退休》5 份连贯材料（`v2.oscar.01..05`） |
| [output/letters/ember_letters.md](letters/ember_letters.md) | `letters` | 22,054 B | Ember 3 封家书（`v2.ember.01..03`，每封含短评、追问与已知分离） |
| [output/letters/independent_curios.md](letters/independent_curios.md) | `letters` | 11,682 B | 3 则独立藏品（`v2.curio.01..03`，其中 `01` 明确毫无危险） |
| [output/checks/REVIEW_RULES.md](checks/REVIEW_RULES.md) | `reviewer` | 18,601 B | 审稿优先级、盲读纪律、7 大边界检查定义与缺陷分级 |
| [output/checks/wave1_review.md](checks/wave1_review.md) | `reviewer` | 21,195 B | Wave 1 盲读记录（`3/3`）与交叉复验结论 |
| [output/checks/wave2_blind_review.md](checks/wave2_blind_review.md) | `reviewer` | 14,969 B | Wave 2 18 句盲读记录（`18/18`，附非真人研究声明）与人格卡审查 |
| [output/checks/wave2_checks.md](checks/wave2_checks.md) | `reviewer` | 12,214 B | Wave 2 全量 7 大边界、79 条旧库出处实核及闭环复验台账 |
| `scratch/STAGE0_FREEZE.md` | `coordinator` | 冻结契约（非交付目录） | Stage 0 看板分工、优先级裁决与接口冻结 |
| `scratch/validate_v2.py` | `coordinator` | 离线校验脚本（非交付目录） | 校验 11 篇唯一 ID、锚点、受众、无环前置、出处与 CSV 合规性 |
| `scratch/test_validator.py` | `coordinator` | 对抗自测脚本（非交付目录） | 验证 7 类故意注入错误均可被 `validate_v2.py` 拦截 |

*(核验声明：`output/` 内无任何凭据、第三方 Mod、游戏资产、缓存、世界存档或私有仓库副本。)*

---

## 三、实际命令及结果（Executed Commands & Results）

> **注意**：以下仅证明静态文本结构、索引一致性、引用真实性与脚本反例拦截通过；**不构成** Minecraft 实机运行或真人玩家体验证明。

1. **基线版本核验**：
   ```bash
   git -C /home/wangziyi_google_com/C-Narrative/scratch/repo rev-parse HEAD
   ```
   - **实测输出**：`30363f3fce92d64a106391eed2f660282293e095`（退出码 `0`）。
2. **全量产物离线静态校验**（最终编辑完成后实跑）：
   ```bash
   python3 /home/wangziyi_google_com/C-Narrative/scratch/validate_v2.py
   ```
   - **实测输出**：`PASS: 0 errors, 0 warning(s)`（退出码 `0`；初跑曾于 Wave 2 捕获 `blind_samples.md` 导语反引号与 `migration.csv` 缺「人物」关键字 2 项错误，修复后归零）。
3. **离线校验器对抗破坏自测**（于 `scratch/tmp_validator_tests` 孤立副本运行并清理）：
   ```bash
   python3 /home/wangziyi_google_com/C-Narrative/scratch/test_validator.py
   ```
   - **实测输出**：`ALL 7 ADVERSARIAL TESTS CAUGHT AS EXPECTED`（退出码 `0`；`duplicate_id`、`cycle_prereq`、`forbidden_requires_read`、`audience_cross_dep`、`missing_anchor`、`broken_source_section`、`v1_term_leak` 均以退出码 `1` 拦截）。
4. **会话 A 工作树未受污染只读核验**：
   ```bash
   git -C /home/wangziyi_google_com/aria status --short
   ```
   - **实测输出**：仅列出会话 A 原有的 `docs/j3_contract.md`、`mod/` 改动与 3 个 J3.1 测试文件，本会话未在 `/home/wangziyi_google_com/aria` 增删或修改任何文件。

---

## 四、关键发现（Key Findings）

1. **`narrative-v1` 与 `Aria-Module-00..06.md` + 产品约束存在系统性断层，绝不可全局替换后复用**：
   - 实查 `input/Aria-Module-00..06.md` 证实：`星图协会`、`大断层`、`灰炉镇`、`折光台`、`十三颗星`、`柯林`、`老耿`、`铁砧理事会`、`缄星院` 等均为旧库 v1 自行扩展或已废弃占位设定。
   - 角色核心设定亦已重写：Aria 由 24 岁/寻父柯林改为 27 岁/托马斯与埃德温；Ember 由 22 岁矿工之女改为 24 岁机械作坊父母与学徒弟弟；Lyra 由「第十三记星官+自书星图」改为正常人类履历外派变化留白，旧第 417 号物品意象转交独立藏品体系。
   - 序章试用、多旅伴同队串场、强制任务链、玩家-旅伴直接肢体接触、人格拒令/好感离队、被动数值加成、自主建造生产及后台主动推理，均与 `START.txt` 和模块 2/5/6 定稿规则冲突，已在 `migration.csv` 中逐条隔离或改写。
2. **仅凭关注重点与句法节奏即可在去道具化条件下形成角色辨识度**：
   - 独立审查员在未看道具标签与角色名的前提下盲读 Wave 1（`3/3`）与 Wave 2（`18/18`）台词全部准确归类（Aria 关注利害代价与退路；Ember 关注工序瓶颈与劳动投入；Lyra 关注现象变化与无压时间感），同时标注了情境①/⑤/②在孤立单句下的轻度易混点（见 `REVIEW.md` 争议清单）。
3. **11 份文本在跨边界健壮性上成立**：
   - `v2.oscar.01..05`、`v2.ember.01..03`、`v2.curio.01..03` 均显式验证了四重时间轴、`requires_received` 仅限已收、跳过任意前封或漏看 Ember 短评仍自洽、以及设备拆建不丢档不重发。

---

## 五、待决事项（Pending Decisions）

详见 [REVIEW.md §五](REVIEW.md#L97-L127)：
1. 确认 `Module 3.7 / 3.8` 被动加成与自主生产在工程中的最终去留（当前按 `START.txt` 全面取消）。
2. 确认 `Module 1.8 / 4.8` 极端行为边界与「不影响正常指令执行」的实机交互口径。
3. 审定 `situations.md` 情境②（Lyra 喊停措辞）与情境⑤（第一次回家是否预设屋舍门窗）的实机兜底变体。
4. 审定 `v2.oscar.02` 旧橡木凳留白是否完全收敛为普通行政错漏，以及 `Module 6.1` vs `6.2` 角色美术最终方案。
5. 长期留白项（门与符号起源、时间换算、接收器配方/投递间隔、`Aria/Ember/Lyra` 个人线未决分支及 `unexamined.md` 其余旧库条目）按需后续立项处理，本轮不新增正式游戏数据契约。

---

## 六、下次最小步骤（Next Minimal Runnable Step）

1. **创作者审阅本批样稿与争议清单**：先打开 [output/REVIEW.md](REVIEW.md) 审阅第四节「三段最佳样稿」与第五节 5 条争议项，拍板情境⑤无屋舍兜底与 `Module 3.7/3.8` 最终口径。
2. **（若准备入库试用）真人小范围盲读与后续分批接入**：拿 [output/voice/blind_samples.md](voice/blind_samples.md) 请 1–2 位未看过设定集的真人试读验证情境①/⑤区分度；确认文风与 `v2-index.json` 结构无误后，再另开独立工程/内容任务对接到后续 Java 通信与接收器里程碑（不反向污染旧库或正在进行中的 `J3.1`）。
