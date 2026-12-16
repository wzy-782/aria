# Aria C-Narrative v2 — Wave 2 全量边界与出处审查报告（`wave2_checks.md`）

- **审查员**: `reviewer`
- **审稿依据**: `/home/wangziyi_google_com/C-Narrative/output/checks/REVIEW_RULES.md`
- **审稿范围**:
  1. `output/letters/` 全部 11 篇可直读正文（`oscar_retirement.md` `v2.oscar.01..05`、`ember_letters.md` `v2.ember.01..03`、`independent_curios.md` `v2.curio.01..03`）
  2. `output/v2-index.json` 及离线校验脚本 `/home/wangziyi_google_com/C-Narrative/scratch/validate_v2.py` 实跑核验
  3. `output/canon/` 全量审计交付物（`migration.csv` 79 条、`unexamined.md`、`AUDIT_SUMMARY.md`）
  4. `output/voice/` 补充核验见 `/home/wangziyi_google_com/C-Narrative/output/checks/wave2_blind_review.md`

---

## 一、`letters/` 11 篇全量与 `output/v2-index.json` 7 大边界核查

### 1. 逐项边界检查结论

| 边界检查项 | 核查对象 | 实读核对结果 | 判定 |
|---|---|---|---|
| **1. 未选旅伴** | `oscar_retirement.md` (`01..05`), `independent_curios.md` (`01..03`), `ember_letters.md` (`01..03`), `v2-index.json` | 奥斯卡 5 篇与独立藏品 3 篇均为 `audience: "shared"`，全文未点名或依赖 Aria/Ember/Lyra 任一人，且 `v2.curio.03` 明确与 Lyra 保持硬隔离；Ember 3 封家书均为 `audience: "ember"`，零 Aria/Lyra 交叉；`v2-index.json` 无跨旅伴依赖。 | **通过** |
| **2. 跳读** | 全部 11 篇 & `v2-index.json` | `v2-index.json` 明示 `player_read_or_reply_required_for_delivery: false`、`skippable_without_penalty: true`，全部条目仅含 `requires_received`（无 `read`/`replied` 前置）。逐篇检查 `v2.oscar.02..05` 与 `v2.ember.02..03` 开头：每一篇均自然交代了必要前情（如 `02` 交代奥斯卡退休延期缘由、`03` 交代西蒙调回被驳、`04` 交代三日静置由来、`05` 交代交接与刻刀告别；`ember.02` 重提寻找钢钻前情、`ember.03` 重提大工场仿制与弟弟学徒身份），跳过任意前信或全程不读信均成立且无任何任务惩罚/实物奖励。 | **通过** |
| **3. 漏看短评** | `ember_letters.md` (`v2.ember.01..03`) | 三封家书每封均附 1 句「艾姆柏可选短评」与 1 条「玩家追问示例」；实核发现三处追问均直接针对**信件正文**发问（`01` 问是否拿钢钻、`02` 问弟弟领工钱与考学院、`03` 问弟弟不去学院与添置车铣机），从未预设玩家读过或记住短评内容，漏看短评后正文与后续来信完全自洽。 | **通过** |
| **4. 乱序** | 全部 11 篇 & `v2-index.json` | `v2.curio.01..03` 的 `requires_received` 均为空数组 `[]` 且互相独立；奥斯卡线、Ember 家书线、独立藏品线之间完全无交叉前置；同一系列内收到多封后逆序翻看亦不出现逻辑撕裂。 | **通过** |
| **5. 未来来信** | 全部 11 篇 | 11 篇均逐一列明**事情发生、写信/记录、发出、收到**四重时间轴且收到时间严格晚于发出时间；`v2.ember.01`（正文及追问）未剧透 `02` 的“皮围裙内袋”，`v2.ember.02` 未剧透 `03` 的“正式拒绝考学院与买二手车铣机”，`v2.ember.03` 仍把“暗改毕业设计”与“弟弟从未答应合伙”严锁在未知栏中；寄件人（母亲/西蒙/玛莎/保管处）均仅使用可信通道已有事实。 | **通过** |
| **6. 搬家与设备重建** | 全部 11 篇 & `v2-index.json` | 11 篇的投递前提与收到时间均明确写明：远地通信接收器拆除、搬迁或重装后已收存档不丢失、不重发、不推时间线，且不依赖特定房屋/建筑存在，未绑定单台实体状态。 | **通过** |
| **7. 谁写/谁收/为何能看到 + 出处核对** | 全部 11 篇 & `v2-index.json` | 11 篇均显式标注写信/记录人、收信/阅读对象及旅伴收存文书柜的合理理由（常规工作抄件/私人来信共享/防误报或警戒简录），`ember_letters.md` 3 封均附「玩家已知 vs 旅伴已知」分离表。全部引用路径均指向真实存在的 `input/Aria-Module-00/01/05` 章节（`source_sections` 已脚本与人工双重校验全部存在），无直接复制 `scratch/repo/design/narrative-v1/` 原文。 | **通过** |

### 2. 篇目质量与文风专项核验

- **`oscar_retirement.md`（`v2.oscar.01..05`）**: 5 篇均有明确局内工作/行政用途（清点协查 → 顺延与双名核销 → 随袋表册与图版修订说明 → 归库三日静置规程 → 正式交接与借物签账提醒），含生活细节（东厢膳堂喝热大麦汤学认木材、玛莎女儿入学、露西娅轮休喝半杯麦酒、黄杨木柄刻刀），`02` 的旧橡木凳保留 `Module 5.2` 线索但克制收于平实协查，未强行怪谈化。
- **`ember_letters.md`（`v2.ember.01..03`）**: 贴近 1700 年前后工匠作坊质感（黄铜相框、车床木夹具、硬木炭、铜框老花镜、脚踏带传动车铣机），母亲家常口吻自然真实，家人自主转型决定呼应 `Module 1.3` / `5.3`。
- **`independent_curios.md`（`v2.curio.01..03`）**: `v2.curio.01`（灰苔纤维锅垫）明确标注**毫无危险**；`v2.curio.02`（灰杉木钉盒）与 `v2.curio.03`（九级松木短梯）均严守**材质 → 功能/现象 → 限制 → 保管与流转 → 附记**结构，克制短小、无反转说教、无向玩家解释世界观，且 `03` 完全独立于 Lyra。
- **索引与正文禁用词检查**: 11 篇正文与 `v2-index.json` 均使用「地理测绘、远地勘察及特别事务总局」与「测绘局/局里」，零「星图协会」「皇家/王立」残留，`<a id="v2-..."></a>` 锚点 11/11 精确匹配，`requires_received` 无环。

---

## 二、`canon/` Wave 2 审查与旧库出处核对

### 1. 规模、结构与统计核实

- **实查文件**: `/home/wangziyi_google_com/C-Narrative/output/canon/migration.csv`（80 行：1 行表头 + 79 条数据）、`unexamined.md`（58 行）、`AUDIT_SUMMARY.md`（36 行）。
- **枚举与统计核对**: 经脚本与人工核对，`migration.csv` 严格 6 列 UTF-8，无空单元格、无重复 `(旧路径, 条目 ID)`，`隔离` 39 条全填 `ISOLATED`，`改写` 35 条、`保留` 5 条（合计 79 条），与 `unexamined.md` 和 `AUDIT_SUMMARY.md` 统计完全一致；`unexamined.md` 诚实区分了“全文通读/关键实检/仅确认目录/完全未打开”的边界。

### 2. 仓库原文件实核抽检（直接打开 `scratch/repo/` 原文对照）

- **全量路径与条目存在性核查**: 经逐行验证，79 条记录的 `旧路径` 在 `scratch/repo/` 下 **79/79 全部存在**，对应 JSON `id` 或 Markdown 标题/符号（共 79 处）**全部存在于目标文件中**。
- **语义与引述逐条抽验结果**:
  - **世界/序章/个人线/多人线**（`world.*`, `pro.*`, `char.*`, `prompts/*`, `party.*`, `quest.world.*`）：实读确认 `world.era.second_drift`（大断层74年/复漂纪8年）、`pro.node.direct_selection`、`pro.ending.first_evening_aria`（含四角金星扣与未选同伴次日来信）、`party.rule.batched_banter_single_call`（`batched_group_llm`）、`quest.world.ending.trio_complete` 等引述无误。
  - **关系/恋爱/死亡/交互**（`rel.*`, `rom.*`, `mort.*`, `inter.*`）：实读确认 `rel.axis.affection`、`rel.pair.aria_ember`、`rom.scene.aria.consent_touch`、`mort.mode.hardcore` / `mort.mode.adventure` / `mort.memorial.aria_compass_cairn`、`inter.gesture.ember_shoulder_pat_check` 等引述无误。
  - **动态/生活/对白/动画/音效/生存/Schema/Skills**（`dyn.*`, `life.*`, `dlg.*`, `anim.*`, `audio.*`, `surv.*`, `schemas/*`, `character/*`, `skills/*`）：实读 `life.afk.breathing_room_zero_cloud`、`life.fishing.ember_rig_idea_restraint`、`anim.shared.sidestep_yield`、`CompanionLifecycleState`（`common.schema.json` L186–198 含 `correspondence_only`/`departed`/`permanently_dead`）、`runtime_mapping.md`（L47 `InitiativeGate`）及 `backend/aria/planning/initiative.py`、`character/{SOUL,LORE,BEHAVIOR}.md`、`skills/{equipment,exploration,progression,survival}.md` 全部原文，5 条 `保留` 记录均不含禁词、多人假设或主动推理违规，且 `skills/{equipment,progression}.md` 确切标记需剥离 `McInsightMCP`/`MCP` 外部服务描述以对齐纯 Java 约束。

---

## 三、`scratch/validate_v2.py` 实跑结果与 Wave 2 缺陷总台账

### 1. 实跑校验脚本观察（修订前）

运行命令：`python3 /home/wangziyi_google_com/C-Narrative/scratch/validate_v2.py`  
观察输出（退出码 `1`）：
```
ERROR: output/voice/blind_samples.md: expected 18 unique anonymized items (#B01..#B18), found 20
ERROR: migration.csv missing coverage of mandatory topic '人物'
FAILED: 2 error(s), 0 warning(s)
```

### 2. Wave 2 缺陷登记与闭环追踪表

| 缺陷编号 | 级别 | 责任人 | 目标位置 | 问题描述与实测依据 | 修复建议 | 状态 |
|---|---|---|---|---|---|---|
| **`W2-VOICE-01`** | **需修订（P1）** | `@voice`（并请 `@coordinator` 知悉脚本） | `output/voice/blind_samples.md` L5 | 导语写了带反引号的 `` `#B01`–`#B18` ``，被 `validate_v2.py` 第 312 行全局正则一起计入导致实跑报错 `found 20`（去重后实际确为 18 条）。 | 移除 `blind_samples.md` 第 5 行导语反引号（改为 `仅标注 B01–B18` 或不加反引号），不改动 18 条台词正文；同时建议 `@coordinator` 让 `validate_v2.py` 仅扫描 `---` 之后正文。 | `CLOSED` |
| **`W2-CANON-01`** | **需修订（P1）** | `@canon` | `output/canon/migration.csv`（如第 6、19–21 行） | 全表虽已详审旧人物年龄/NPC/外貌差异，但用词为「旧非旅伴NPC」「角色年龄」「旧档案」，未包含 `START.txt` 与 `validate_v2.py` 第 376 行强检的关键字「`人物`」（如「旧人物名」），导致离线校验脚本退出码 `1`。 | 在第 6 行或第 19–21 行的 `理由` 栏自然补充「旧人物名」精准表述（例如「旧人物名与非旅伴NPC谱系」或「旧人物名、年龄与外貌冲突」），即可同时对齐 `START.txt` 原文与校验脚本。 | `CLOSED` |
| **`W2-INDEX-01`** | **非阻断建议（P2）** | `@coordinator` | `scratch/validate_v2.py` L312 | `validate_voice` 对 `blind_samples.md` 的编号正则匹配应在 `bt.split("---", 1)[-1]`（分隔符后正文）上执行，避免导语示例编号干扰计数。 | 在 `validate_v2.py` 中先切分 `body` 再统计 `flat_tags`。 | `CLOSED` |

---

## 四、Wave 2 闭环复验记录与终验结论（全部修订后实读实测）

1. **`W2-VOICE-01`（P1）→ `CLOSED`**：重新只读 `output/voice/blind_samples.md` 全文（L1–26），确认第 5 行已改为 `仅标注 B01–B18（表格首列以对应编号区分）`，18 条台词正文零改动。
2. **`W2-CANON-01`（P1）→ `CLOSED`**：重新只读 `output/canon/migration.csv`（L6 等），确认第 6 行 `理由` 已改为「旧人物名与非旅伴NPC谱系（第98行 Key Non-Companion NPCs……）」，其余 78 行与统计（79 条、`隔离` 39 / `改写` 35 / `保留` 5）保持完整。
3. **`W2-INDEX-01`（P2）→ `CLOSED`**：重新只读 `scratch/validate_v2.py` 第 312–319 行，确认已收紧为仅匹配表格行（`^\|` 起始的 `` `#Bxx` `` 列）与正文区域。
4. **`letters` 协同细节复验（`#21` / `#24`）**：重新只读 `output/letters/oscar_retirement.md` 第 200–217 行，确认第 209 行 `v2.oscar.05` 正文「两桶晾干的备补松木板」已修订为「两垛晾干的备补松木板」，锚点与其余 10 篇保持完好。
5. **最终实跑离线校验**：在全部最后一次编辑完成后重新执行：
   `python3 /home/wangziyi_google_com/C-Narrative/scratch/validate_v2.py`
   观察输出（退出码 `0`）：`PASS: 0 errors, 0 warning(s)`。

**最终审查门禁结论**：`canon/`、`voice/`、`letters/` 与 `v2-index.json` **全部通过 Wave 2 终验（P0 = 0，未闭环 P1 = 0，P2 均已闭环）**；提醒本组全部评审均属静态与盲读文本核验（不构成真人用户研究或 Minecraft 实机运行证明）。建议 `@coordinator` 收口并产出 `output/REVIEW.md` 与 `output/HANDOFF.md`。
