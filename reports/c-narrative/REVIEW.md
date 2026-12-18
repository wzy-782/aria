# Aria C-Narrative v2 — 综合审稿报告、三段最佳样稿与定案台账（`REVIEW.md`）

## 运行时人格注入独立审校（Wave 3 · `c-narrative/runtime-personality-injection`）

- **审校范围与角色**：`coordinator`（`golden/*.request.json`、`HANDOFF.md`、`REVIEW.md`）、`persona-dev`（[`CompanionPersonaPrompt.java`](../../mod/src/main/java/com/aria/companion/providers/CompanionPersonaPrompt.java)）、`canon-qa-reviewer`（[`CompanionPersonaPromptTest.java`](../../mod/src/test/java/com/aria/companion/providers/CompanionPersonaPromptTest.java) 与独立复审签字）。
- **正文设定与红线核查（`canon-qa-reviewer` 审签 `PASS`，0 阻断 / 0 需修订）**：
  1. **契约与静态隔离**：保留 `static String identityOpeningLine(PlanningCompanionId)`（`null` 回退 `ARIA`），三角色均以 `"你是 Minecraft 冒险旅伴 <displayName>，"` 开头；仅使用静态 Java 常量，零 `net.minecraft.client.*` 导入、零运行时 I/O、零 `ARIA_LLM_API_KEY`/`.env` 字样。
  2. **三角色尺寸与预算**：`ARIA` **1,371 bytes**（475 字符 / 402 汉字）、`EMBER` **1,393 bytes**（483 字符 / 408 汉字）、`LYRA` **1,446 bytes**（500 字符 / 428 汉字），全部严格小于 `1,600` UTF-8 字节上限。
  3. **三层边界、v1 清零与风格护栏**：仅采用 Layer-1 人格与 `situations.md`（配方困惑、资料矛盾、风险后配合各 3 条原句标注仅作口吻参考）；拦截全部跨旅伴中英文名称、Layer-3 `author_only` 秘密词、总局/测绘局机构术语、v1 废弃词及 `Amber`/`Lira` 误拼、星号/括号舞台动作、客服/动漫腔，并明示游戏事实与本地配方优先于角色演绎、风险仅提醒一次后顺畅配合、支持随玩家语言自然切换。
  4. **Golden 与所有权核验**：`golden/*.response.json`（12 份）零改动；12 份 `.request.json` 逐字节结构比对证实仅替换 `messages[0].content` 开头旅伴人格前缀（`Aria 151→1371B`、`Ember 152→1393B`、`Lyra 151→1446B`），`model`/`max_tokens`/`messages[1]` 与安全规则后缀完全一致；`CloudPromptAssembler.java` 等其他团队文件零越界改动。
  5. **未验证声明**：上述通过均为静态代码/正则审校、回环 HTTP 集成与本地 GameTest 结果；**未经真实云端大模型实测前，无法验证实际模型对人物口吻区分度与反 AI 腔指令的真实遵循质量**。

---

## 早期批次存档（`c-narrative/v2-samples` · 已合入基线）

- **协调统筹**：`coordinator`（整合 `canon`、`voice`、`letters` 与独立审查员 `reviewer` 经 Wave 1 → Wave 2 → Wave 3 三轮证据）
- **独立根目录**：`/home/wangziyi_google_com/C-Narrative/`
- **仓库基线**：`wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095`（只读克隆位于 `scratch/repo/`；远端分支 `c-narrative/v2-samples` 基于 `origin/main` @ `99b617d671b6fc3a4cbd31bc10644af860eacd73`；未改写会话 A 的 `/home/wangziyi_google_com/aria` 工作树）
- **输入状态**：已全文通读 `input/Aria-Module-00..06.md`（无 `input/B1/` 目录，故依 `Module 5.10` 制作本批可试读样稿）；只读对照 `scratch/repo/design/narrative-v1/` 与 `character/`、`skills/`

---

## 一、审查范围（Scope）

1. **正史迁移审计（`output/canon/`）**：
   - [migration.csv](canon/migration.csv)：79 条实核记录（严格 6 列 UTF-8 CSV：`隔离` 38、`改写` 38、`保留` 3），覆盖 `scratch/repo/` 下 24 个目录及全部 8 大重点审查项，并已同步 Wave 3 用户定案。
   - [unexamined.md](canon/unexamined.md) 与 [AUDIT_SUMMARY.md](canon/AUDIT_SUMMARY.md)：明确区分全文通读、局部抽检与尚未展开的旧库文件清单，未批量重写旧库。
2. **角色人格卡与共同情境（`output/voice/`）**：
   - [aria_card.md](voice/aria_card.md)、[ember_card.md](voice/ember_card.md)、[lyra_card.md](voice/lyra_card.md)：严格分离 `公开事实`（再分选角界面 vs 入队后日常）、`当前可知`（`VERIFIED_CURRENT` / `HISTORICAL_OBSERVATION` / `UNKNOWN` 及玩家/旅伴各自已知）与 `作者保留信息`，并纳入分场景对白字数表与去三段式规范。
   - [situations.md](voice/situations.md)、[blind_samples.md](voice/blind_samples.md)、[blind_key.md](voice/blind_key.md)（及 Wave 1 小样）：Wave 3 重制 6 个共同情境 × 3 位旅伴（共 18 条，去除了固定三段式与门窗房屋预设）与全量匿名盲测集。
3. **11 份可试读正文与索引（`output/letters/` & `output/v2-index.json`）**：
   - [oscar_retirement.md](letters/oscar_retirement.md)（`v2.oscar.01..05`）、[ember_letters.md](letters/ember_letters.md)（`v2.ember.01..03`，Wave 3 同步精简短评与追问口语）、[independent_curios.md](letters/independent_curios.md)（`v2.curio.01..03`）。
   - [v2-index.json](v2-index.json)：仅索引上述 11 篇，记录 `id`、`file`、`anchor`、`audience`、`series`、`order`、`requires_received`、`source_sections`，且禁止将已读或回复设为投递前置。
4. **独立审校与离线校验（`output/checks/` & `scratch/`）**：
   - [REVIEW_RULES.md](checks/REVIEW_RULES.md)、[wave1_review.md](checks/wave1_review.md)、[wave2_blind_review.md](checks/wave2_blind_review.md)、[wave2_checks.md](checks/wave2_checks.md)、[wave3_review.md](checks/wave3_review.md)。
   - `scratch/validate_v2.py` 与对抗测试脚本 `scratch/test_validator.py`。

---

## 二、验证证据（Evidence）

1. **三轮交叉检查与独立盲读闭环**：
   - **Wave 1 最小样例门禁**：`voice`（Aria 卡 + 3 条匿名小样）、`letters`（`v2.oscar.01`、`v2.ember.01`、`v2.curio.01`）、`canon`（16 条种子 CSV）先行交叉检查。盲读 **3/3 命中**，修复 `W1-VOICE-01`（P1）、`W1-VOICE-02`（P2）、`W1-CANON-01`（P1）及 `W1-CANON-02`（P2）后放行 Wave 2。
   - **Wave 2 全量边界与出处复核**：18 句盲读 **18/18（100%）**；11 篇正文与 `v2-index.json` 全过 **未选旅伴、跳读、漏看短评、乱序、未来来信（四重时间）、搬家与设备重建、谁写/谁收/为何能看到及出处核对** 7 大边界；79 条 `旧路径` 与条目 ID 在 `scratch/repo/` 实核 **79/79 存在**；`W2-VOICE-01`、`W2-CANON-01`、`W2-INDEX-01` 及 `oscar_retirement.md` L209 润色全部复验 `CLOSED`。
   - **Wave 3 用户定案修订与复验（`wave3_review.md`）**：
     - `reviewer` 在开匙前先行盲读重制后的 18 句短台词，随后核对 `blind_key.md` 命中 **18/18（100%）**，并诚实记录情境① `#B04/#B09` 与情境② `#B03/#B16` 在去标签短句下的自然重合。
     - `situations.md` 与 `blind_samples.md` **18/18 逐字一致**，实测字数：情境⑤ `15 / 20 / 10` 字（完全去除房屋门窗预设）、情境② `16 / 16 / 22` 字（Lyra 精确用指定句）、情境③④ `24–33` 字、情境⑥ `21–23` 字、情境① `36–37` 字，彻底消除固定三段式 AI 腔。
     - `ember_letters.md` 3 处可选短评（`27–35` 字）与追问口语（`41–61` 字）已去除三段式；`v2.oscar.02` 已加注留白定稿说明；`canon/`（`隔离` 38 / `改写` 38 / `保留` 3）已同步永久死亡保留、关系离队取消、`Aria-Trio.png` 视觉方向及字数新规。
2. **离线脚本与对抗反例实跑证据（最终编辑后实测）**：
   - `python3 /home/wangziyi_google_com/C-Narrative/scratch/validate_v2.py` → 退出码 `0`，输出 `PASS: 0 errors, 0 warning(s)`（含 Wave 3 分情境字数上限与废弃长句防回归检查）。
   - `python3 /home/wangziyi_google_com/C-Narrative/scratch/test_validator.py` → 退出码 `0`，输出 `ALL 7 ADVERSARIAL TESTS CAUGHT AS EXPECTED`（拦截重复 ID、前置成环、`requires_read`、跨受众依赖、断锚点、虚构 `source_sections`、正文渗入「星图协会」）。

---

## 三、初筛失败与缺陷闭环记录（Failures & Fixes）

| 缺陷编号 | 级别 | 初查失败现象（实测依据） | 修复与复验闭环结果 |
|---|---|---|---|
| `W1-VOICE-01` | P1 | `aria_card.md` 曾写「拿‘补给不足’当理由遮掩真实顾虑」，有捏造游戏事实风险。 | 已删除并限定「绝不捏造当前补给数量、工具结果或机制事实」，`CLOSED`。 |
| `W1-VOICE-02` | P2 | `aria_card.md` 曾将面包店/养狗渐进线索混入入队初期常识。 | 已统一收拢至 `3B` 按 `Module 4.6` 渐进揭示，`CLOSED`。 |
| `W1-CANON-01` | P1 | `life.home.aria_chest_turn_away` 原标 `保留`，但原 JSON 含群聊字段与复数人称。 | 已改为 `改写` 并注明剥离群聊字段与复数表述，`CLOSED`。 |
| `W1-CANON-02` | P2 | 两处 Markdown 条目 ID 标题写法不够精确。 | 已按原文件精确标题+行号修正，`CLOSED`。 |
| `W2-VOICE-01` | P1 | `blind_samples.md` 导语反引号曾致 `validate_v2.py` 初跑误计 20 条（`exit=1`）。 | 已移除导语反引号，重跑校验通过，`CLOSED`。 |
| `W2-CANON-01` | P1 | `migration.csv` 曾缺 `人物` 关键词触发初跑校验报错（`exit=1`）。 | 已在 `L6` 理由补入「旧人物名」，重跑通过，`CLOSED`。 |
| `W2-INDEX-01` / 润色 | P2 | `validate_v2.py` 编号正则过宽；`v2.oscar.05` 误写「两桶松木板」。 | 正则收紧至表格行；「两桶」改为「两垛」，`CLOSED`。 |
| `W3-VOICE-01` | P2 | `lyra_card.md` L124 禁词「尖顶帽」与 L49 概念图「弯尖学者帽」可在美术协作时加注区分。 | 非阻断建议，已记录在案（`OPEN / P2`）。 |

---

## 四、三段最佳样稿（Three Best Sample Excerpts）

### 样稿一（机关文书与小人物温度）：`v2.oscar.01`（第三仓库交接清点备忘与奥斯卡朱笔短批）
> **入选理由**：贴近 1700 年前后测绘局事务文体，借「报废三脚架换腿再用」「核桃木工具匣莫充公」「口头借铜规不签字」立住人物形象与普通职场温度，零说教、零怪谈、跳读独立。

```markdown
> **地理测绘、远地勘察及特别事务总局**
> **后勤与物料司 · 第三仓库交接核对抄件（编号：仓交字·秋一）**
> **日期**：九月十四日（页边批注补于九月十五日）
>
> **二、首轮账实不符摘录**
> 1. 测绘三脚架两副（旧账记「两年前腿裂报废，待劈柴」）：现见完整立于东墙第四架，断裂处已换接风干白蜡木腿并重打铁箍，账册未见「报废复入账单」。
> ……
> 4. 库内木工台东侧另置核桃木小工具匣一只，内有木凿、墨斗及修箱小刨若干，总账全无记载。
>
> **【页边朱笔短批 · 奥斯卡·林德，九月十五日晨】**
> 小霍尔记账记得勤，就是总爱把旧凳腿也算进公库大账里。
> 第一条那两副三脚架，是我前年拿街南木料铺剩的边角白蜡木接的，比原先结实，没报修单是因为用不着领新料。第四条那个核桃木匣是我自己的家伙什，退休那天要带回新院子打窗框的，别给充了公。
> 至于那盒便携铜规，大概是前年秋里哪位外勤走得急，口头借走了，赶上外面大雪封道，当时说好回来再补签，转头就忘了。借东西不爱签字是局里老毛病，等新主事坐定就知道喽。
```
*全文见*：[oscar_retirement.md#v2-oscar-01](letters/oscar_retirement.md#L7-L54)

### 样稿二（家书生活感与精简口语追问）：`v2.ember.02`（皮围裙里的钻头、老花镜与头一份工钱）
> **入选理由**：只写春晒围裙摸出钻头、父亲嘴硬、配老花镜、弟弟发工钱扯披肩与外头工场仿制便宜卡尺；Wave 3 精简后的 1 句短评（27 字）与追问回答（47 字）干净去除了三段式 AI 腔，且严守「不看前封也读得懂、不剧透第 3 封」边界。

```markdown
> 致艾姆柏：
>
> 前些天我趁着晴天把作坊里积了一冬的皮围裙、油布全拆下来刷油晾晒。刚拎起你父亲那件磨得最硬的厚皮围裙想缝一道开线，摸着左下角内兜里硬邦邦硌着一根铁家伙，掏出来擦去煤灰一看，正是你临走时他天天翻找、一口咬定被你顺进工具袋的那根三槽细钢钻！原来不知哪回他赶着修测绘局的测距仪，自己顺手插进围裙暗兜里忘了。我没当面戳穿他，只趁夜里悄悄塞回台钳边第一格抽屉最里头。第二天清早他拉开抽屉摸着了，红着耳根清了两声嗓子，硬说是「大约开春化冻、木屉缝松了自己滑出来的」。你心里偷着乐就行，可千万别回信拆他的台。
> ……
> 你弟弟从这个月起不再只算包饭食的小学徒了，你父亲正式按工份给他发头一份工钱。这孩子领了钱头一遭舍不得全塞钱匣，先跑去布铺扯了一块厚灰羊毛披肩给我，剩下的全收进他自己的工具袋里，说要攒着添一把趁手的小平锉。只是他先前原还念着攒钱考书院的事，近来提起总支支吾吾往车间溜，倒似守着台钳比翻书还精神。

- **艾姆柏可选短评（1 句，27 字）**：
  > 「我妈这回替他留足了面子，换我早把那根钻头拍在台钳上了。」
- **玩家追问示例（47 字短答）**：
  - 问：「你弟弟现在都能独立上手领工钱了，你之前是不是还想攒钱送他去学院读书？」
  - 答：「原本是这么想过，家里以前攒点学费不容易。看他一提书院就往车间溜，等以后问清他自己乐意干啥再说吧。」
```
*全文见*：[ember_letters.md#v2-ember-02](letters/ember_letters.md#L71-L130)

### 样稿三（精简自然游戏对白对照）：`situations.md` 情境四 & 五（Wave 3 修订版）
> **入选理由**：彻底告别“先感想 → 再解释 → 最后补建议”的百字作文，落入 10–28 字自然单句/短句，允许不硬塞门窗建筑预设、不硬塞完整人设标签，直接可用于实机对话感校准。（独立藏品基准见 [v2.curio.01](letters/independent_curios.md#L7-L42) 与 [v2.curio.02](letters/independent_curios.md#L45-L78)。）

```markdown
### 情境四：无事闲聊（15–50 字，一句话自然收住）
- Aria（24 字）：难得没急事催着，突然坐下来歇着，反倒有点不习惯。
- Ember（28 字）：我真搁不住闲，才歇两分钟，眼睛就又去瞄边上歪着的杂物了。
- Lyra（27 字）：刚才看天上那朵云像只羊，一眨眼就散了。今天真适合偷懒。

### 情境五：第一次回家（5–20 字，零房屋/门窗预设）
- Aria（15 字）：以后就回这儿了？行，我记住了。
- Ember（20 字）：这儿啊。那我得想想，东西放哪儿比较顺手。
- Lyra（10 字）：原来这就是你说的家。
```
*全文见*：[situations.md](voice/situations.md)

---

## 五、Wave 3 用户已拍板定案与保留未定事项

### 1. 本轮已拍板定案（原 5 条争议全部清零）
1. **角色被动数值加成与自主生产/取物**：Aria +10% 移速、Ember -15% 耐久消耗、Lyra 每 15 秒回半心**正式全部取消**；自主生产与自主取物继续保持取消，仓储保持只读。
2. **关系恶化离队 vs 永久死亡**：**正式取消**因关系恶化永久离队，关系系统不得干预正常游戏功能；**保留**永久死亡、恋爱、关系变化与情绪表达。
3. **风险提醒与第一次回家台词**：Lyra 风险提醒定为「真要有什么不对劲的地方，我会提醒你的。走吧。」；第一次回家彻底去除房屋门窗预设，采用短句且不新增建筑识别系统。
4. **`v2.oscar.02` 旧橡木凳留白**：**正式保留现状**（既可能是行政疏漏，也可能是真发生过怪事），不强行坐实或改写成纯错漏。
5. **角色外观方案**：整体视觉方向继续沿用原三人概念图（`Aria-Trio.png`），`Module 6.2` 的颜色与服装作为候选方案交美术组试做后决定。
6. **分场景对白长度与去 AI 腔规范**：日常随口 `5–20` 字、打招呼/简单回应 `2–15` 字、普通闲聊 `15–50` 字、情感交流按情境、教学按需、书信档案不限；允许只说一句或一词，禁止固定三段式。

### 2. 仍保留未定事项与长期留白
- **世界观长期留白（`Module 0.10`）**：门的建造者、符号含义、无主记录来源、总局门数与高层归属、科学/魔法及世界起源问题。
- **工程与后续设定待决（`Module 0.2 / 0.6 / 5.8`）**：游戏日与故乡年份换算比例、接收器精确合成配方、投递周期与合刊机制；以及 `Aria` 托马斯互斥结局与妹妹候选、`Ember` 改画秘密披露时机、`Lyra` 外派变化 4 种留白假设。
- **旧库其余条目待查（`output/canon/unexamined.md`）**：`personal_chapters.json`（41 节点）、`side_quests.json`（50 节点）、`dialogue/*_lines.json`（566 句）等尚未批量展开，按后续迭代需要再决定清理范围。
- **非阻断小建议（`W3-VOICE-01`）**：`lyra_card.md` 禁用词「尖顶帽」与概念图「弯尖学者帽」在后续美术/文案协作时可加注仅禁旧版星晶符号联想。

---

## 六、未验证项（Unverified Boundaries）

> **诚实声明**：以下项目在本轮未执行，**绝不把静态审稿、AI 盲读或离线脚本通过当作实机或真人测试通过**。

1. **真人玩家盲测与实机阅读节奏**：Wave 1（`3/3`）、Wave 2（`18/18`）与 Wave 3（`18/18`）盲读均为 AI 独立审稿结果，**不能**替代真人玩家无先验盲测与实际游戏内节奏体验（特别是极简短句在真游玩语境中的辨识度与呼吸感）。
2. **Minecraft 1.21.1 NeoForge 实机运行与渲染**：未编译或运行 Java 模组代码；未实测原版 GUI 中文字宽分页（`Module 6.6`）、接收器/文书柜放置搬迁防重发持久化、以及实际游戏内事件与对白触发逻辑。
3. **云端 LLM 提示词遵循度实测**：未调用任何付费 LLM API，尚未在真实云端推理中验证分场景字数表与「禁止三段式」在多轮对话中的实际遵循率。
