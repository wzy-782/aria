# 《来自星图协会的邀请》序章完整设计圣经（`PROLOGUE_DESIGN.md`）

- **文档版本**：`1.0.0`（对应 `narrative-v1`）
- **主责角色**：`@prologue-designer`
- **任务域 ID**：`quest.prologue`（节点前缀：`pro.node.*`、`pro.puzzle.*`、`pro.ending.*`）
- **配对机器数据**：[prologue_quests.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/prologue/prologue_quests.json)
- **上位规范与引用**：[CANON.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/CANON.md)、[LORE_BIBLE.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/world/LORE_BIBLE.md)、[world_lore.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/world/world_lore.json)、[quest_node.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/quest_node.schema.json)、[id_manifest.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/id_manifest.json)

---

## 一、序章定位、核心铁律与节奏规划

### 1. 设计目标与硬性边界
《来自星图协会的邀请》是一段**随时可跳过、随时可暂缓、耗时约 10–20 分钟**的可游玩开篇引子，负责在不打断沙盒自由度的前提下完成六件事：
1. 自然建立世界观基调（大断层第 74 年 / 复漂纪第 8 年、星图协会「验物三律」与「画图不替人走路」）。
2. 让玩家在正式挑选首位同伴之前，先通过共鸣晶石或离线书信分别结识**艾莉娅（`char.aria`）**、**艾姆柏（`char.ember`）**、**莉拉（`char.lyra`）**。
3. 围绕同一个具体异常——**「三重错频回波」**，提供三条独立解谜路线、混搭/中途改道、提前持有目标直通、暂缓离场、零分跳过直选与回顾复盘（Recap）。
4. 每条路线各自教会玩家一项**立即可用的真实同伴交互习惯**，而非空泛播片。
5. 以**机会归一化算法（Opportunity-Normalized Matching）**给出透明推荐与平局解释，绝不惩罚出生点运气，并始终保留**显式自由终选权**。
6. 为三位同伴各自奉上一场完整的**「初夜营地」正戏**，同时安排未选中的两位保持有机在场（初夜书信/晶石问候、各自外勤去向与后续渐进式入队）。

### 2. 零依赖与认知安全铁律
- **零模组 / 零群系 / 零稀有掉落 / 零永久地形破坏**：全部节点声明 `requires_third_party_mod: false`、`requires_specific_biome: false`；固定观测哨仅使用原版常见方块原型；若哨所缺失、遭苦力怕/TNT 毁损、地形不兼容或处于已游玩百日的旧存档，**便携式测绘信标（`prop.portable_survey_beacon`）+ 共鸣联络晶石（`prop.resonance_crystal`）**可在任意 3×3 安全平地无缝替代。
- **开放玩家身份**：全篇统一使用自然第二人称「你」，不假设玩家的姓名、性别、出身、过往或情感取向。
- **四层认知严格隔离**：
  - 序章仅接触 `public_canon`（`world.doc.society_invitation_draft`、`world.doc.azimuth_ring_rubbing`〔原始未判读拓片〕、`world.lore.observation_post_network`、`world.lore.ordinary_livelihoods`、`world.lore.taboos_field_etiquette`）与 `save_observed`（本档实测偏角、齿轮脉冲、磨浅细槽拓印）。**（`CRIT-002` 修订：`360/13` 几何推演与 `world.doc.surveyor_compass_errata` 勘误表刮痕页脚反转严格留给世界主线第 1 章 `quest.world.ch01_thirteenth_notch`，序章只呈现异常与原始拓片！）**
  - **严禁提前剧透任何 `author_only` 真相**：绝不泄露柯林私改河谷图（`world.secret.aria_father_redaction`）、灰炉镇偷接下界暗管（`world.secret.ember_hometown_conduit`）、莉拉旧纬纪第十三记星官身份（`world.secret.lyra_thirteenth_observer`）、自书星图休眠协议（`world.secret.atlas_blindspot_failsafe`）或大断层截断真相（`world.secret.rift_true_cause`）。
- **离线与静默等价**：所有主干与分支均配有完整简体中文 `offline_lines`（`cost_class: offline_authored_only` 或 `local_zero_cost`），零云端推理也可完整体验；玩家可随时选择「保持沉默」或静音文字模式。
- **奖励幂等铁律**：序章完成信物——星图协会四角金星扣（`prop.society_star_clasp`）与序章观测图鉴条目绑定唯一 `idempotency_key: "pro_completion_society_token_v1"` 且 `grant_on_recap: false`；无论跳过后回顾、完成后复盘、还是领奖后重载存档，**绝不重复发放奖励或刷取关系分**。

### 3. 10–20 分钟节奏控制表（Pacing Budget）

| 阶段 | 对应节点 | 标准单线耗时 | 混搭全探耗时 | 跳过直选耗时 | 老档/提前持有目标耗时 | 核心体验节拍 |
|---|---|---:|---:|---:|---:|---|
| 1. 拆信与入口判定 | `pro.node.invitation` / `pro.node.late_save_courier` | 1–2 分钟 | 1–2 分钟 | 0.5 分钟 | 1–2 分钟 | 收到蜡封邀约函；清晰得知「可跳过 / 可暂缓 / 可便携展开」 |
| 2. 赴哨或支起便携信标 | `pro.node.portable_camp_fallback`（按需）+ `pro.node.crystal_contact` | 2–3 分钟 | 2–3 分钟 | 跳过 | 1–2 分钟 | 发现三重错频回波；透过共鸣晶石或折页纸条初识三位同伴 |
| 3. 核心解谜与交互教学 | `pro.puzzle.{aria_survey_marks, ember_mechanism_repair, lyra_rune_star, mixed_triangulation}` | 5–8 分钟 | 9–11 分钟 | 跳过 | 0–3 分钟（`pre_completion` 直通或自愿补看） | 亲手操作、验证实证线索、学会 1 项同伴交互；可随时中途改道或离场 |
| 4. 三方汇合与自由终选 | `pro.node.reconverge_select` / `pro.node.direct_selection` | 2–3 分钟 | 2–3 分钟 | 1 分钟 | 1–2 分钟 | 机会归一化匹配结果与透明平局说明；100% 自由拍板首位同伴 |
| 5. 初夜营地与书信交接 | `pro.ending.first_evening_{aria,ember,lyra}` / `pro.ending.skipped_direct` | 3–4 分钟 | 3–4 分钟 | 0.5 分钟 | 2–3 分钟 | 篝火、热茶/熏肉、视觉道具锚定、未选二人的初夜来信，平稳接入第 1 章 |
| **合计** | **全序章闭环** | **13–20 分钟** | **17–23 分钟** | **~2 分钟** | **5–12 分钟** | **张弛有度，零催促，随停随续** |

---

## 二、场地设计：边境异常观测哨与便携水晶信标兜底

### 1. 原型站点：边境异常观测哨（13×13 方块平面示意图）

固定观测哨采用**通用原版木石结构原型**（云杉/橡木立柱、圆石/深板岩矮墙、营火、桶、红石灯、拉杆、讲台、铜块），不依赖任何特定生物群系或第三方模组。若在新档初始区域周边 120 格内的平坦可通行地块发现适合点位，则生成一处小型半敞开式木石观测台；若地貌不适合（如海洋、深崖、浮岛或旧存档已探索区块），**直接自动转入便携兜底**，绝不强行推平玩家地形。

```text
                       北 (N · 测绘眺望口 · 视准方向)
            0   1   2   3   4   5   6   7   8   9  10  11  12
          +---+---+---+---+---+---+---+---+---+---+---+---+---+
       0  | . | . | [S1]  | . | . | . | [S2]  | . | . | [S3]  |  <-- 外围三根木石测绘标杆（路线A）
       1  | . | # | # | # | = | = | = | = | = | # | # | # | . |
       2  | . | # | . | [A:测绘桌与罗盘台]  | . | . | ! | # | . |  ! = 东侧松动石板（藏红墨残角）
       3  | . | # | . | . | . | . | . | . | . | . | . | # | . |
       4  | . | = | [B:齿轮]  | . | . | . | . | [C:晶柱]  | = |
       5  | . | = | [中继器]  | . | (火)  | . | [十三槽盘] | = |  (火) = 中央冷灶+防风灯架+热茶壶
       6  | . | = | [备件箱]  | . | [桌]  | . | [拓片架]  | = |  [桌] = 共鸣晶石底座+公共日志
       7  | . | # | . | . | . | . | . | . | . | . | . | # | . |
       8  | . | # | [K] | . | . | . | . | . | . | [M] | # | . |  [K] = 干柴盐罐/补给桶  [M] = 空铜牌木柱
       9  | . | # | # | # | # | . | . | . | # | # | # | # | . |
      10  | . | . | . | . | [P] | . | . | . | . | . | . | . | . |  [P] = 门口蜡封邮驿铜匣
      11  | . | . | . | . | . | v | v | v | . | . | . | . | . |
      12  | . | . | . | . | . | [南侧安全撤离小径 · 退路标记] |
          +---+---+---+---+---+---+---+---+---+---+---+---+---+
                                   南 (S)

图例：
  #  木石承重柱/矮墙      =  半高敞开木栏/采光窗（保障视野与防怪物偷袭视线）
  [S1/S2/S3] 测绘视准标杆  !  松动地砖（用木杖轻点检查，呼应荒野禁忌）
  [A] 测绘桌（路线A·艾莉娅） [B] 齿轮中继器与备件箱（路线B·艾姆柏） [C] 刻痕晶柱与星盘（路线C·莉拉）
  (火) 中央冷灶（按礼数留有两块干火石与一小撮盐） [M] 无名空铜牌规程牌（world.doc.field_post_memorial_tag）
  [P] 门口邮驿铜匣（存放邀请函与离线折页手记）
```

### 2. 结构化空间与互动锚点清单

| 区域坐标 | 功能锚点 | 绑定道具 / 文献 | 环境叙事细节与安全设计 |
|---|---|---|---|
| `(3..7, 2)` & `(2/6/10, 0)` | 北侧测绘桌与三脚标杆（路线 A） | `prop.aria_field_map`（参考图样）、`prop.aria_brass_compass`、东侧松动砖下褪色红墨残角 | 桌角压着一块磨圆的河卵石，防止风吹跑草图；东侧 `(10, 2)` 石板微翘，踩上去前用工具轻点会发出空响，避免无预警陷阱感。 |
| `(2..3, 4..6)` | 西侧齿轮中继器与备件箱（路线 B） | 原版红石灯/拉杆/铜块原型、灰炉镇铭牌托盘、备件箱内置免费铜片/煤炭/铁丝 | 持续发出有节奏的异常声光脉冲（`哒—哒—停—跳闪`），配套文字状态提示，不依赖听觉；备件箱确保玩家两手空空也能修好。 |
| `(9..10, 4..6)` | 东侧刻痕晶柱与星象圆盘（路线 C） | `prop.resonance_crystal`、`world.doc.azimuth_ring_rubbing`（原始未判读拓片） | 圆盘中央立着一根铜制日晷圭针：白天看日影直边、夜晚看星光折射，**全天候可解，绝不强迫等待天黑**。 |
| `(6, 5..6)` | 中央冷灶、营地桌与共鸣晶石座 | `prop.camp_lantern`、`prop.resonance_crystal` | 桌边贴着协会公用记录页，冷灶旁留着两块干火石与一小撮盐（呼应 `world.lore.taboos_field_etiquette`）。 |
| `(10, 8)` | 灶侧无名空铜牌木柱 | `world.doc.field_post_memorial_tag` | 极自然地埋下星图协会的哀悼礼数与「绝不冒用亡者呼号、不泄私密」的世界观基石，不强行说教。 |
| `(5..7, 11..12)` | 南侧安全撤离小径 | 路标石堆与白色粉笔箭头 | 视野开阔、无遮挡怪物死角，随时转身即可无负罪感离开或暂缓任务。 |

### 3. 便携水晶信标营地兜底（Portable Relay Crystal Camp Fallback）

> **道具注册映射说明**：世界观中通称为**「便携水晶信标（Portable Relay Crystal）」**的整套外勤兜底器具，在冻结的 `id_manifest.json` 中对应两个已注册的物理道具 ID：
> - **`prop.portable_survey_beacon`**：便携式测绘信标（折叠三脚架、视准尺、手摇铜簧微中继器与炭拓板）
> - **`prop.resonance_crystal`**：星图协会共鸣联络晶石（三方远距通话与局部回波捕捉器）
> 配套随信件交付 **`prop.society_invitation_letter`**（星图协会火漆邀请函）。

#### 五类无缝触发场景与零破坏展开规则
1. **`destroyed_station`（站点损毁）**：观测哨被苦力怕炸塌、被雷火焚毁、或玩家顺手拆走木料。系统检测到哨所核心锚点缺失后，自动弹出中性提示并激活 `pro.node.portable_camp_fallback`（置位 `flag.pro.portable_fallback_used = true`），背包/营地箱立即可用便携信标继续全部流程。
2. **`missing_structure`（结构未生成）**：世界种子或自定义地形未生成观测哨，首次打开工作台/箱子或进入第一个黄昏时，由拾缝商队代投的蜡封铜筒静静出现在玩家身旁或行囊中。
3. **`incompatible_biome`（特殊地形/空岛/深海）**：玩家出生在浮空岛、雪山绝壁、海洋小礁或第三方模组异界群系，直接在脚下任意 3×3 安全方块上展开便携信标即可。
4. **`old_save_retroactive`（旧存档中途接入）**：玩家已游玩数十/上百天（`days_elapsed >= 7` 或 `world.old_save_late_entry == true`，进入后置位 `flag.pro.old_save_late_entry = true`），不生成任何破坏老建筑的强制结构，直接走 `pro.node.late_save_courier` 老手来信路径，在自家营地桌或安全空地支起信标。
5. **`portable_preferred`（玩家主动选择便携模式）**：即使观测哨完好无损，懒得跑路的玩家也可在读信后直接选择「就地支起便携信标勘验」。

```text
       便携水晶信标营地（3×3 临时折叠阵，零地形破坏，收回无残留）
         +-------------+-------------+-------------+
         | [折叠视准尺] | [共鸣联络晶石] | [炭拓铜环片] |
         |  (等价路线A) | (三方联络/总控)|  (等价路线C) |
         +-------------+-------------+-------------+
         |             | [手摇铜簧线圈] |             |
         |   安全站位   |  (等价路线B) |   撤离/收起  |
         +-------------+-------------+-------------+
```

---

## 三、完整邀请函原文与三方水晶/书信初遇

### 1. 《星图协会外勤协作邀约函》全文（关联 `world.doc.society_invitation_draft`）

#### A. 标准版（新世界 / 正常开局，`pro.node.invitation`）

> **致在断层带独行的旅人：**
>
> 展信安好。我们不知道你从哪片群系走来，也不知道你顺手使铁镐、红石、法杖还是别的什么稀奇家伙——在星图协会里，这些都不必先填表交代，也不必急着决定要不要入册。
>
> 过去八年，大断层留下的地脉缝隙又开始极缓慢地错动，折光台管这阵子叫「复漂纪」。三天前，你附近那座边境观测哨连续传回三组互相打架的读数：罗盘北偏得离谱，中继器每跳两拍就卡死，连刻在石盘底下的方位环都冒出了和协会旧表对不上的浅槽——随后整座哨所便断了音讯。
>
> 随信装了一枚**星图协会共鸣联络晶石**和一套**便携式测绘信标**。如果你顺路，请帮我们去那处观测哨看一眼；要是哨所早塌了、被怪物炸散了，或者你根本懒得跋涉，就在自家门口挑块三格见方的平地支起便携信标，照样能截到同一段异常回波。
>
> 协会外勤部的三位调查员——**艾莉娅**、**艾姆柏**和**莉拉**——已经在晶石里留了各自频段（若你不爱开语音或正离线独行，信封夹层里也有她们手写的折页纸条）。你可以只按其中一人的路子试，也可以混着来、做到一半换法子，甚至现在就把信折起来，先去盖房子、挖矿、种麦子，或者**干脆跳过勘验直接挑一位顺眼的同行者**。
>
> 星图协会写在扉页的第三条老规矩：**画图不替人走路**。路况我们摊在桌上，怎么走、跟谁走、什么时候走，全凭你。
>
> ——折光台外勤调度处  
> *（信脚压有四芒金星暗红火漆；附《十二经星简图》一页）*

#### B. 旧存档老手适配版（`days_elapsed >= 7` / `world.old_save_late_entry == true`，`pro.node.late_save_courier`）

> **致在这片断层带早已站稳脚跟的同行者：**
>
> 拾缝商队的信使说，这片地界的路灯、仓库和营火早就不是荒野模样了——看来你在这里已经走过很远的路。先说清楚，星图协会绝不是来把你当见习新人招揽，也不是要在你修好的地盘旁边硬塞一座碍眼的旧木棚。
>
> 只是近来复漂微震扫过你所在的区块，我们原本记录在案的一处观测频段出现了奇怪的三重错频回波。与其派人盲闯，不如拿这份情报来与经验老到的本地旅人做场坦诚的互换：随函附上一套**便携式测绘信标**与**共鸣联络晶石**，在你的工作台旁、院子里，或任意一块安全空地上支起来就能直接验看，**绝不改动你一砖一瓦**。
>
> 若你手头正忙，把铜筒收进箱子即可；若你想跳过基础勘验、直接和艾莉娅、艾姆柏、莉拉三位外勤顾问碰头挑一位同行，这封信背后就印着直连回执。期待能与你互通一份诚实的地图。
>
> ——折光台外勤调度处（拾缝商队代投）

---

### 2. 共同异常问题与三位同伴的初次接洽（`pro.node.crystal_contact`）

玩家抵达观测哨或展开便携信标后，空气中响起极轻的金属嗡鸣，桌面晶石浮起三道互不抢话的微弱频段指示灯（琥珀、暖橙、青蓝）。**玩家每点击/听取一段，均由单一角色轮流发言（或离线直接阅读三张风格迥异的折页纸条），绝不三路并发刷屏**：

- **共同异常现象（`save_observed` 实测陈述）**：
  1. 测绘标杆的影子与标准黄铜罗盘总是固执地错开约 **27.7 度**；
  2. 传讯齿轮中继器反复发出「哒—哒—卡死—闪红」的过载节奏；
  3. 晶柱底座黄铜圆环上，除了常规的十二道经星刻度，竟还有一道被匆忙锉平的第十三道细槽。

- **频段一 · 艾莉娅（`char.aria` · 琥珀光 / 工整蓝黑墨水折页）**
  > *（纸张翻动声，夹着一声极轻的罗盘合盖脆响）*
  > 「收到了？太好了，我这边杂音刚小一点。先别急着把脸凑近中继器——我叫艾莉娅，负责东境制图。你先顺着南边看一眼，退路通不通？再拿手边的木棍或镐柄轻敲一下脚边翘起来的砖，别硬踩。」
  > 「等确认站得稳了，帮我瞧瞧北边的三根标杆。刚才传回来的罗盘偏角一直卡在二十七度多，这数怪得很，不像普通矿脉磁偏。要是你顺手画下安全线把标杆重新对一遍，我能帮你把这片地的真实误差标出来——当然，嫌标杆麻烦的话，先去听另外两位怎么说也行。」

- **频段二 · 艾姆柏（`char.ember` · 暖橙光 / 沾着一点煤灰指印的牛皮纸条）**
  > *（清脆的扳手敲玻璃声，语速轻快）*
  > 「喂喂——听得清吗？我是艾姆柏！哎呀，光是听你那头中继器‘咔哒、咔哒、嘎嘣’的动静，我后槽牙就跟着发酸。那绝对不是闹鬼，是里面的铜簧片受了潮又卡死在红石棘爪上，越通电越拧巴。」
  > 「千万别图省事直接拿稿子砸啊，铜片崩出来划手挺疼的。先找侧面的小泄压杆把劲儿放掉，再慢慢拨回两拍稳态。要是缺个小铜垫片或红石屑，旁边备件箱里我去年让商队塞过一包破烂——纯普通铁铜煤屑，什么稀罕料都不用。修顺了，咱们顺便拿它教你怎么验那些来路不明的新奇机关！」

- **频段三 · 莉拉（`char.lyra` · 青蓝光 / 字迹清秀、页角留着一小片星象草图）**
  > *（极轻的书页合拢声，语调从容）*
  > 「打扰了，我是莉拉。刚听艾莉娅报出二十七点七度……这个数我有点眼熟，但我先不猜。你如果走到东侧那根刻痕晶柱旁，大概会发现圆环上多出一道被磨浅的怪槽。」
  > 「先别急着替它下结论。拿块炭把环面原样拓下来收好，照着偏角把回波稳住就行——白天看铜针的日影，夜里看星光，什么时候来都可以；至于它到底怎么来的，等咱们回头进了营地再慢慢算。哦，我那本爱自己写字的星图册刚翻到这页就晕了墨，看来眼前这点怪事，还是得先亲手留底。」

#### 便携信标营地双轨接洽台词（`IMM-004` 修订：当 `flag.pro.portable_fallback_used == true` 时启用，绝不虚构固定哨所石板/东侧石盘）
- **艾莉娅（`dlg.pro.contact_portable_aria`）**：「便携信标接上了？挺好，省得折腾你的老地盘。我是艾莉娅——先拿脚尖试一下三脚架下那块地实不实，顺手看清撤回营地屋里的退路，再把折叠视准尺拉出来对一遍那二十七点七度的怪偏角。」
- **艾姆柏（`dlg.pro.contact_portable_ember`）**：「喂喂，我是艾姆柏！便携信标自带的那颗手摇铜簧微线圈听着也在咔哒跳拍——千万别硬掰摇柄啊，先把侧边小铜销拔松泄掉劲儿，再从底盒摸片备用铜垫稳住两拍就行。」
- **莉拉（`dlg.pro.contact_portable_lyra`）**：「打扰了，我是莉拉。二十七点七度……这个数我有点眼熟，但我先不猜。便携信标夹层里那片样本铜环上也有一道磨浅的怪槽，先拿随附炭笔拓下来收好，转正棱镜针稳住回波——至于它的来历，等回头进营地再细算。」

> **设计校验（反刻板印象与不抢戏承诺）**：三人的发言围绕**同一个物理异常**展开（27.7° 偏角、两拍跳顿、边缘发亮的磨浅细槽），彼此互有呼应、毫无阵营式互呛，且严格守住 `CRIT-002` 节奏——序章只亮异常、收原始拓片，不提前抢跑世界主线第 1 章的 `360/13` 与勘误表反转。

### 3. 提前完成目标识别（Opt-In Pre-Completion Recognition · `GP-006` 修订）
若玩家在抵达观测哨或支起便携信标之前，背包中**已经持有**异频测绘棱镜/方位环拓片（`has_item_tag: "aria:survey_prism", min_count: 1` 或 `discovered_doc: "world.doc.azimuth_ring_rubbing"`）：
- **绝不强制跳过三方初遇或谜题**：在 `pro.node.invitation`、`pro.node.late_save_courier` 与 `pro.node.crystal_contact` 上，向玩家显式展示一条**自主直通选项**（`use_preheld_prism_shortcut` / `use_preheld_prism_old_save` / `submit_preheld_prism_direct`），只有在玩家主动选择（或开启 `flag.pro.pre_completion_opt_in == true`）时才直达 `pro.node.reconverge_select`，并同步补齐 `flag.pro.met_trio_remote = true`、`flag.pro.pre_completed_detected = true`（若在单个谜题内启用自动直通，亦同步写入对应 `flag.pro.route_*_done` 与完整路线机会分）。
- **自主直通确认台词（离线内置）**：
  > 「三道频段同时亮了一下——你手头这份现成的实测底片正好压住了错频回波，省得再重做一遍，直接来挑同行伙伴吧；当然，要是还想逛逛观测哨里另外两处机关，也随时可以留步。」

---

## 四、三条核心谜题路线、混搭改道、分级提示与教学交互

### 路线 A：测绘标杆校准（Survey Marks -> 艾莉娅 `char.aria`）
- **节点 ID**：`pro.puzzle.aria_survey_marks`（`record_kind: puzzle_node`）
- **教授的具体同伴交互**：**「安全留步与退路核验（`STAY` / `FOLLOW` 明确指令 + 地形风险排查）」**
  - 玩家在解谜中亲手练习：请同伴（此处由艾莉娅远程口令引导，进入初夜后即可实操）在安全砖上**停留观测（`STAY`）**、确认逃生退路、再发出**同行跟进（`FOLLOW`）**指令，建立「显式玩家意图驱动移动」的直觉。
- **物理步骤与可观测世界变化**：
  1. **检视退路**：确认南侧撤离小径无遮挡，给路标石堆补上一道显眼标记。
  2. **木杖点砖**：用任意工具或空手轻点东侧 `(10, 2)` 翘起的石板（不硬踩），石板发出闷响下沉半格——露出下方压着的一张**暗藏线索**。
  3. **三杆视准校准**：依次微调北侧三根标杆 `[S1]/[S2]/[S3]`，使三者影子与黄铜罗盘指针稳定收束在实测偏角 `27.7°`，测绘桌上的羊皮纸随即自动绘出一条清晰的虚线安全道。
- **暗藏线索（`CRIT-013` 修订：具体琐碎的实地备忘，摒弃说教格言，零 `author_only` 剧透）**：
  - 松动石板下（或便携三脚架铜夹内）压着半片防水羊皮旧备忘：*「东境三号哨北坡积水，九月修过一次桩基；东侧那块角砖底下有半尺鼠洞，重脚会塌。红墨改过的旧页压在折光台三号柜，别拿错成春季那版。」*（仅作 `save_observed` 现场物证，遥遥埋下艾莉娅个人线与世界主线第 2 章的伏笔，**不提及柯林姓名，不泄露删图真相**。）
- **三级渐进无剧透提示（`GP-010` + `CRIT-012` 修订：已直接写入 `prologue_quests.json` `offline_lines`，含跨同伴提示打破 1:1 刻板绑定）**：
  - *提示 1（30s · 艾莉娅 `dlg.pro.hint_aria_t1_30s`）*：「先别急着对最远那道刻度——把脚边那处松动的地方点实、标好退路，视线自然就稳了。」
  - *提示 2（60s · **艾姆柏跨同伴插话** `dlg.pro.hint_aria_t2_60s`）*：「艾莉娅光顾着盯视线呢——标杆底座（或便携三脚架）那颗翼形铜螺丝松了半扣，先拧紧半圈它就不晃，省得你对三遍！」
  - *提示 3（120s · 艾莉娅 `dlg.pro.hint_aria_t3_120s`）*：「要是嫌草木挡视线，直接按一下无障碍方位读数尺：按「退路 -> 地基试探 -> 27.7° 确认」点一次就能校稳。」
- **便携营地适配（`IMM-004`）**：`dlg.pro.puzzle_aria_portable_intro` 仅引导试探脚下地基、确认撤回营地屋退路并校准折叠视准尺，绝不虚构固定哨所石板或木杆；且解谜阶段不触发尚未生成实体的 `LOOK_AT_PLAYER` 动作（`GP-006`）。
- **无障碍替代方案（`complete_survey_accessible`）**：提供纯文字罗盘读数面板（`北偏东 27.7° · 三点共线校验`），单键确认完成，无任何视角精瞄或限时门槛，所得分值与记忆记录与标准解完全等价。
- **中途改道与离场（`GP-006` 修订）**：任何步骤中均可选择「改用综合联调（跳转 `pro.puzzle.mixed_triangulation`，仅记录 `flag.pro.started_route_aria = true`，**绝不注入 `1.5` 折半扣分**）」或「暂缓/直接去自由选伴（跳转 `pro.node.direct_selection`）」。

---

### 路线 B：齿轮中继器检修（Mechanism Repair -> 艾姆柏 `char.ember`）
- **节点 ID**：`pro.puzzle.ember_mechanism_repair`（`record_kind: puzzle_node`）
- **教授的具体同伴交互**：**「实证检修与陌生机制/配方核验」**
  - 玩家学会把一件不熟悉的装置或物品拿给同伴「现场检验」：检查输入条件、验证当前存档里是否真有可用材料/配方；遇到当前世界不存在的模组配方或离线未验证物品时，同伴会坦诚说「本档未实测」，绝不瞎编。
- **物理步骤与可观测世界变化**：
  1. **停机泄压（工程纪律，拒绝廉价爆炸梗）**：先拉下中继器左侧的黄铜泄压杆，听见一声轻快的「哧——」放气声，红石灯由急促乱闪转为静止暗橙。
  2. **查验弹簧与托盘**：打开中继器面板，清理受潮卡死的铜簧片，从备件箱里取一枚免费普通铜垫片（或使用背包里任意 1 块原版铁粒/红石粉/煤炭，零模组零稀缺件）垫平棘爪；托盘底面露出**暗藏线索**。
  3. **两拍稳态校准**：将调频齿轮拨至「两拍稳态（`哒—空—哒—空`）」，重新合上供电杆；中继器亮起稳定暖黄光，三方通话杂音彻底消失。
- **暗藏线索（`CRIT-013` 修订：真实工坊血肉细节，摒弃格言，零 `author_only` 剧透）**：
  - 检修托盘底面压着一枚被油污磨亮的铁牌，印着**「灰炉镇三号炉坊 · 制式件」**，旁边被人用锥子刻了一行极细的小字：*「三号限流阀别拆——上回拆了，老周右手两根指头到现在弯不过来。」*（自然锚定灰炉镇与工伤教训，**绝不提前剧透铁砧理事会裁员或下界暗管秘密**。）
- **三级渐进无剧透提示（`GP-010` + `CRIT-012` 修订：写入 `prologue_quests.json` `offline_lines`）**：
  - *提示 1（30s · 艾姆柏 `dlg.pro.hint_ember_t1_30s`）*：「先别急着拧中间的齿轮，绷太紧容易弹手——左手边那根泄压杆（或侧边小铜销）先放下来再说。」
  - *提示 2（60s · **莉拉跨同伴插话** `dlg.pro.hint_ember_t2_60s`）*：「你先别急着换弹簧，静下来数数它每次卡死前跳了几拍——比寻常十二拍多一拍，把限位针往后退一格看看。」
  - *提示 3（120s · 艾姆柏 `dlg.pro.hint_ember_t3_120s`）*：「按这三下走：先泄压 -> 底盒拿铜片垫平簧片 -> 打开文字节拍面板一键合闸到两拍稳态，手绝不脏。」
- **便携营地适配（`IMM-004`）**：`dlg.pro.puzzle_ember_portable_intro` 仅针对便携三脚架中轴的手摇铜簧微线圈、侧边铜销与底盒备用铜垫，绝不虚构西侧固定齿轮箱。
- **无障碍替代方案（`complete_repair_accessible`）**：静音/听障友好模式——把音频节奏完整映射为屏幕文字状态条（`[紧绷过载] -> [已安全泄压] -> [簧片就位] -> [两拍稳态: ● ○ ● ○]`），零听音门槛、零反应速度要求。
- **中途改道与离场（`GP-006` 修订）**：可随时转入 `pro.puzzle.mixed_triangulation`（仅记 `flag.pro.started_route_ember = true`，无折半扣分）或无负罪感离开至 `pro.node.direct_selection`。

---

### 路线 C：方位环炭拓与星位稳频（Rune & Star Observation -> 莉拉 `char.lyra`）
- **节点 ID**：`pro.puzzle.lyra_rune_star`（`record_kind: puzzle_node`）
- **教授的具体同伴交互**：**「原始物证留底与舒适沉默」**
  - 玩家学会在面对来历不明的异常刻痕时，先原样拓印留底、暂不急着编结论，同时体会到在日光/星光下**选择「先不说话，安静看一会儿」**同样被系统珍视，而非必须选话多的选项。
- **物理步骤与可观测世界变化（`CRIT-002` 修订：只给异常与未判读拓片，不抢跑世界第 1 章的 `360/13` 与勘误表反转）**：
  1. **炭拓黄铜环**：用炭笔与粗麻纸（拓片架或便携信标夹层自备，零消耗）原样拓下晶柱底座（或便携铜环样本）上多出的磨浅细槽，获得尚未判读的原始炭拓片（`flag.pro.clue_azimuth_rubbing_taken = true` / `world.doc.azimuth_ring_rubbing`）。
  2. **观察微痕**：细看拓片可见那道浅槽边缘发亮、不像自然风化——莉拉提醒「先别急着猜，折好带在身上，进了营地翻出折光台旧册再细算」（由世界主线第 1 章 `quest.world.ch01_thirteenth_notch` 完整揭晓 `360/13` 几何关系与协会勘误表刮痕页脚，并为走过路线 C 的玩家播放专属承接台词）。
  3. **全天候稳频（白天/夜晚均有效）**：
     - *白天*：旋转石盘中央的铜制日晷圭针（或便携折叠棱镜针），顺着日影直边补齐 `2.3°` 实测差角至 `27.7°`；
     - *夜晚*：转动棱镜对准北天星光折射边。
     晶柱停止刺耳回鸣，转为柔和的青蓝色稳态微光。
- **三级渐进无剧透提示（`GP-010` + `CRIT-012` 修订：写入 `prologue_quests.json` `offline_lines`）**：
  - *提示 1（30s · 莉拉 `dlg.pro.hint_lyra_t1_30s`）*：「炭笔别按太重，顺着铜环外沿轻轻扫两下，那道被磨浅的细槽就会自己浮出来。」
  - *提示 2（60s · **艾莉娅跨同伴插话** `dlg.pro.hint_lyra_t2_60s`）*：「日影别盯着最尖那头看，尖会发虚；顺着影子的直边往圆盘刻线上靠，误差立马小一半。」
  - *提示 3（120s · 莉拉 `dlg.pro.hint_lyra_t3_120s`）*：「把角度交给我报数也成：点一下高对比度面板里的「补齐 2.3° 差角」，拓片会自动夹进你的日志，不用自己数刻度。」
- **便携营地适配（`IMM-004`）**：`dlg.pro.puzzle_lyra_portable_intro` 仅使用便携样本铜环片与折叠棱镜针，绝不虚构东侧固定石盘。
- **无障碍替代方案（`complete_rune_accessible`）**：全高对比度角度读数面板（`常规标准格 30.0° vs 未索引异常槽 ~27.7°，差值 2.3°`），绝不依赖辨色能力，绝不依赖夜间天色，且不提前泄露 Ch.1 的十三等分推演。
- **中途改道与离场（`GP-006` 修订）**：可随时转入 `pro.puzzle.mixed_triangulation`（仅记 `flag.pro.started_route_lyra = true`，无折半扣分）或离开至 `pro.node.direct_selection`。

---

### 路线 D：混搭联调与中途改道（Mixed / Combined Route，`pro.puzzle.mixed_triangulation`）
- 玩家可以从 `pro.node.crystal_contact` 直接选择「合并联调」或「安静观察总览（`observe_quietly_before_acting`）」，也可以在做完路线 A/B/C 的一半后中途改道汇入本节点。
- 提供 4 种清晰组合（`combine_all_three` 三方合校、`combine_aria_ember`、`combine_aria_lyra`、`combine_ember_lyra`）**以及 3 个无损切回纯粹单一工位的出口（`pivot_to_pure_aria` / `pivot_to_pure_ember` / `pivot_to_pure_lyra`，解决 `GP-006` 安静观察后无法切回单线的问题）**。
- **便携营地适配（`IMM-004`）**：`dlg.pro.puzzle_mixed_portable_intro` 在 `flag.pro.portable_fallback_used == true` 时仅引导三脚架上的折叠视准尺、手摇铜簧微线圈与样本铜环片三者合校，绝不虚构固定哨所砖石。
- **三级渐进无剧透提示（`prologue_quests.json` `offline_lines`）**：
  - *提示 1（30s · 艾莉娅 `dlg.pro.hint_mixed_t1_30s`）*：「三处工位不必一口气全包——挑顺手的两处合校，或者随时切回单一工位慢慢做都成。」
  - *提示 2（60s · 艾姆柏 `dlg.pro.hint_mixed_t2_60s`）*：「要是打算一块儿联调，先拉泄压杆让杂音消掉，再对标线和拓片，手边清静得多！」
  - *提示 3（120s · 莉拉 `dlg.pro.hint_mixed_t3_120s`）*：「想一次看全就直接选「三方合校」，或者挑下面任意一位的单一工位，选伴的自由一直都在你手里。」
- **可观测世界变化**：观测哨（或便携三脚架）三道色光收束成一枚温和的纯白星芒，晶石里触发一次**单批次三人简短互校**（离线 authored 对白；云端启用时严格归类为单次 `batched_group_llm`，绝不三倍推理）：
  - 艾莉娅：「退路和 27.7° 偏角稳住了。」
  - 艾姆柏：「两拍脉冲也顺溜了，没再顶簧片。」
  - 莉拉：「铜环拓片也留清了——看来这三处毛病，是同一次复漂微震留在不同器物上的切面。」

---

## 五、机会归一化匹配算法、平局规则与演算示例

### 1. 算法目标与反出生点运气偏差（Zero Spawn-Luck Penalty）
在沙盒方块世界里，玩家开局所处地形千差万别：有人出生在铁矿裸露的山谷，有人出生在空旷海岛或已建成的百日老档，有人站点被毁只能走便携信标。因此匹配系统**绝不使用原始累计总分**，而必须采用与 `design/narrative-v1/validation/scenario_runner.py` 严格一致的**机会归一化模型**：

1. **双轨输入信号（Choices + Observed Actions）**：
   - **显式选择信号（Choices）**：来自序章解谜完成与关键对白选项（经由确定性 `add_prologue_score` 写入 `prologue_points[c]` 与 `prologue_opportunities[c]`）。
   - **环境观察行为（Observed Actions，仅统计当前存档实际出现过的机会）**：
     - *艾莉娅关联观察机会*：查看退路/放置路标火把、轻探险地、避开鲁莽跌落（每类环境机会仅当对应情境在本次序章真实触发时才计入分母 `AvailableOpportunities`）。
     - *艾姆柏关联观察机会*：检查红石/熔炉/机械组件、修理工具、整理补给箱（零模组要求，原版基础交互即可触发；未接触则不计入分母，绝不扣分）。
     - *莉拉关联观察机会*：留存原始炭拓片、查看星象刻度、停下脚步选择「保持沉默」观景（昼夜皆可，不偏袒夜猫子玩家）。

2. **归一化公式（Deterministic Local Authority）**：
   $$\text{NormalizedScore}(c) = \begin{cases} \text{round}\!\left(\dfrac{\text{EarnedPoints}(c)}{\text{AvailableOpportunities}(c)},\; 4\right), & \text{if } \text{AvailableOpportunities}(c) > 0 \\[8pt] 0.0, & \text{if } \text{AvailableOpportunities}(c) = 0 \end{cases}$$
   - 令 $S_{\max} = \max_{c \in \{\text{aria},\text{ember},\text{lyra}\}} \text{NormalizedScore}(c)$。
   - **零分判定**：若 $S_{\max} = 0.0$（例如直接跳过序章或零分直选），输出 `is_tie = false`、`recommended = null`，三位同伴名片以完全中性的等权状态呈现。
   - **平局判定**：若有多于一位同伴满足 $S_{\max} > 0$ 且 $|S_{\max} - \text{NormalizedScore}(c)| \le \varepsilon$（其中校验器精确等值判定 $\varepsilon = 0$，游戏内近似并列提示带 $\varepsilon = 0.05$），输出 `is_tie = true`，`tied_companions` 完整列出所有并列者，**严禁暗箱掷骰隐藏平局**！

3. **透明展示顺位（绝非暗箱裁决）**：
   - 当 `is_tie = true` 时，界面主标题直接写明：「**你的手法在两位/三位顾问之间势均力敌**」，并行亮出所有平局同伴卡片。
   - 若界面需要一个确定性的默认光标落点，按以下完全公开的次序排列并加注*「仅作展示顺位，不代表更优推荐」*：
     1. 直接完成核心谜题数量较多者；
     2. 最近一次玩家主动点选的路线对应同伴；
     3. 固定名录序（`char.aria` -> `char.ember` -> `char.lyra`）。

4. **显式自由终选（Explicit Free Final Selection）**：
   - 无论推荐结果指向谁、是否平局、或是否为 0 分，玩家在 `pro.node.reconverge_select` / `pro.node.direct_selection` 中**永远可以点击任意一位同伴（或选择暂缓独行）**。
   - 否决推荐**零好感惩罚、零奖励缩水**，被选中的同伴只会笑着接住玩家的选择（例如测绘路线完成后却改选艾姆柏：「哈，刚陪艾莉娅量完地形，结果挑了我这把扳手？行啊，路上稳当活儿有你盯着，机关活儿交给我！」）。

### 2. 三组完整演算示例（Worked Tie & Zero-Point Examples）

#### 示例 1：机会数不等的 2 人精确平局（对齐 `scenario_runner.py::s1_tie_normalized`）
- **情景**：玩家在受损观测哨使用便携信标，期间触发了 **2 次**测绘类机会（每次得 `+1.0` 分，共 `2.0` 分）、仅触发了 **1 次**机械检修机会（得 `+1.0` 分，共 `1.0` 分），未触碰铭文工位（`0` 次机会、`0.0` 分）。
- **演算**：
  - `char.aria`: `2.0 / 2 = 1.0000`
  - `char.ember`: `1.0 / 1 = 1.0000`
  - `char.lyra`: `0.0`（0 次机会，不惩罚）
- **结果**：$S_{\max} = 1.0000$，`is_tie = true`，`tied_companions = ["char.aria", "char.ember"]`。
- **界面透明文案**：
  > 「在刚才实际出现的观测机会里，你处理退路标杆（2/2 项一致）与稳住中继器（1/1 项一致）的契合度完全持平——我们不会因为某类机关少露了一面就压低她的评价。艾莉娅和艾姆柏都很合你的拍，莉拉也随时乐意同行，最终挑谁完全由你决定。」

#### 示例 2：混搭全探路线的 3 人满平局（`pro.puzzle.mixed_triangulation -> combine_all_three`）
- **情景**：玩家把测绘、检修、铭文三步全部联调完成，三人各自获得 `delta = +2.0`、`opportunities = 1`（或各 2 次机会各得 2.0 分）。
- **演算**：
  - `char.aria`: `2.0 / 1 = 2.0000`
  - `char.ember`: `2.0 / 1 = 2.0000`
  - `char.lyra`: `2.0 / 1 = 2.0000`
- **结果**：$S_{\max} = 2.0000$，`is_tie = true`，`tied_companions = ["char.aria", "char.ember", "char.lyra"]`。
- **界面透明文案**：
  > 「你把测绘、检修和星位拓片串成了一整套法子，三位顾问对你的顺手程度完全打平。这大概正是折光台最喜欢的外勤风格——现在，把这枚金星扣交给最想先一起扎第一晚营地的人吧。」

#### 示例 3：零分跳过 / 直接选伴（`pro.node.direct_selection` -> `pro.ending.skipped_direct`）
- **情景**：老玩家或二周目玩家在读完信后直接点击「跳过序章，直接选伴」，全程 `EarnedPoints = 0`，`AvailableOpportunities = 0`。
- **演算**：`char.aria = 0.0`、`char.ember = 0.0`、`char.lyra = 0.0` -> `is_tie = false`、`recommended = null`。
- **界面透明文案**：
  > 「你跳过了观测哨基础勘验，协会不作任何偏好猜测。三位同伴都在附近候命，挑谁同行都不会错过主线或核心奖励；日后想看序章经过，随时可在营地日志里翻开回顾。」

---

## 六、三位同伴完整「初夜营地」正戏（First Evening Scenes）

> 所有外貌、服饰与随身道具严格对齐 `Aria-Trio.png` 与 `CANON.md` 第一节；每场正戏都包含物理地点、标志道具、关系张力、生活烟火气、舒适留白（沉默选项）与体面离场出口。

---

### 初夜 A · 艾莉娅（`char.aria`）：《虚线营地与艾草茶》
- **对应节点**：`pro.ending.first_evening_aria`
- **场景与道具**：暮色微蓝的避风岩坡或安全营地，篝火上架着小铁壶，水里浮着晒干的野艾草叶，石头边摊着一包炒南瓜籽（`world.lore.ordinary_livelihoods`）。艾莉娅把栗色长发编成厚实的侧辫搭在右肩，深蓝兜帽斗篷领口别着四角金星扣（`prop.society_star_clasp`），右胯皮地图包（`prop.aria_map_satchel`）里露出一截备用卷轴。她膝头展开那张画着蜿蜒河谷与醒目红叉的羊皮测绘图（`prop.aria_field_map`），左手压着一枚温润的黄铜罗盘（`prop.aria_brass_compass`）。
- **完整正戏脚本**：

> **旁白**：火舌舔着铁壶底，发出一阵轻轻的咕嘟声。艾莉娅没有先开口寒暄，而是借着火光，拿炭笔在羊皮图空白页角画了个小小的正方形，又一笔一笔把四条边描成断续的虚线。
>
> **艾莉娅**：*（眼皮抬起来，琥珀色眼睛映着一点橘色火光，带点克制的冷幽默）*  
> 「别误会，不是嫌你选的这块营地不好。协会第一律嘛——没住满三晚、没看过一场夜雨往哪边排水的地方，一概不许画实线。等过两天确认这儿不漏风也不刷怪，我再给你把这圈方框描实。」
>
> *（她顺手把一只烤得微温的粗陶杯推到你手边，又把炒南瓜籽往中间挪了两寸。）*
>
> **艾莉娅**：  
> 「艾草茶有点苦，不过跑了一天夜风灌进领口，喝这个比冷水强。说真的，白天的观测哨……*（若是测绘路线）*你先敲地砖再动标杆那一下，让我差点以为折光台哪位老测绘师换了身衣服来抽考我。*（若是其他路线或跨推荐选择）*虽然你白天的路子和我平时习惯的不大一样，但把事情做稳的人，不管手里拿罗盘还是拿扳手，走夜路都不会让人心里打鼓。」
>
> **艾莉娅**：*（手指在皮地图包侧袋摸出两张折得方方正正的纸条，放在膝边石板上）*  
> 「对了，临出门前另外两位托信使捎了话。艾姆柏把她的共鸣频段抄得龙飞凤舞，还塞了张常用修补清单；莉拉字写得齐整，说她过阵子整理完旧拓片会再联络我们。她们各自忙着自己的区段，不会因为你先选了我跟我闹别扭——再说，星图协会的外勤路长着呢，迟早会在前头碰上。」
>
> **艾莉娅**：*（顿了一拍，声音轻下来，合上黄铜罗盘盖发出「咔」的一声）*  
> 「不过丑话说在前头。我这个人记路记得死，有时候一紧张就会管得太细，连你跨过一条水沟都要念叨两句。要是哪天我又犯了老毛病、替你操不该操的心——你直接打断我，别客气。画图的人管画图，路怎么走，还是你说了算。」
>
> **玩家可选回应**：
> 1. **「那就一言为定——你管画准退路，我管提醒你别绷太紧。」**  
>    - **艾莉娅**：*（嘴角终于弯出一点实在的笑意）*「听起来倒像是笔挺划算的合伙买卖。来，趁茶还热，把明天往哪边走先粗粗看一眼——不想看的话，明早再说也行。」
> 2. **「我其实更想知道，你那张图上画红叉的地方是哪儿。」**  
>    - **艾莉娅**：*（手指不自觉在羊皮纸河谷拐角停了一瞬，随即平静地把图折回一半，守住前期分寸）*「……是一段还没画完的旧河谷线。我家里以前跑这行的，留了半截草图。现在提它还太早，等咱们把眼前这片断层摸熟了、你也有空听长故事的时候，我再慢慢讲给你。」
> 3. **「先不说话，端起艾草茶陪着火堆发会儿呆。」（舒适沉默选项 `is_silence_choice: true`）**  
>    - **动作与氛围**：*（无台词；艾莉娅微不可察地点了点头，不再找话题。她往火堆里添了一块干橡木，拿袖口擦干净黄铜罗盘玻璃面，安静地陪你听了一阵晚风掠过树梢的声音。）*
>
> **体面退场**：你随时可以收起地图、起夜巡营或直接入睡，艾莉娅会稳稳守住营火，清晨再照常启程。

---

### 初夜 B · 艾姆柏（`char.ember`）：《修好的灯柄与盐渍熏肉》
- **对应节点**：`pro.ending.first_evening_ember`
- **场景与道具**：营火旁两块拼起来的平石头充当临时工凳，炭火边架着两串滋滋冒油的盐渍熏羊串和烤干苹果圈。艾姆柏蓬松略翘的铜红色短发沾着一点白天的木屑，额头上顶着青绿色方镜片的黄铜护目镜（`prop.ember_goggles`），明黄色围巾松松系在领口，深炭色补丁背带工装左胸别着星图协会四角金星扣（`prop.society_star_clasp`）。她左手边放着那盏散发暖光的方框黄铜铁提灯（`prop.ember_lantern`），正从右胯工具皮囊（`prop.ember_tool_pouch`）里抽出一把小扳手（`prop.ember_wrench_kit`）把微弯的提灯提柄一点点校直。
- **完整正戏脚本**：

> **旁白**：小扳手咬住铜环，「嘎吱」一声轻响，歪掉的灯柄顺顺当当地归了位。艾姆柏把提灯拎起来晃了晃，确认火苗稳稳当当不偏不斜，才咧嘴露出带雀斑的得意笑容。
>
> **艾姆柏**：  
> 「搞定！你看，省力活儿讲究的是找准受力点，不是谁胳膊粗谁赢。来，别光看着，这串熏肉再烤两呼吸就要焦边了——给你，拿宽的那头，别烫手。」
>
> *（她递过烤串，目光扫过你的指节，笑意稍微收稳了些，顺手从工具袋夹层摸出一块洗得干干净净的细麻布条抛过来。）*
>
> **艾姆柏**：  
> 「白天拧铁件、敲石头的时候没觉得吧？夜里风一吹，虎口磨红的地方最容易裂口子。拿块布裹一裹，抹点烤油也行。我老家灰炉镇的老师傅总爱吹什么‘手上起老茧才算好工匠’，我才不信那套——造机器、做工具，本来就是为了让人少挨几下累、晚上能好好把腰伸直歇会儿，对不对？」
>
> *（她伸手在营地木桩上钉了一枚自己现弯的小铜夹，把艾莉娅折好的手绘区域草图和莉拉寄来的星表便签一左一右夹在防风位置。）*
>
> **艾姆柏**：  
> 「看，咱们的‘移动信箱’也给你装好了。艾莉娅刚才托晶石说她去东边复测河谷了，还特地叮嘱我‘别第一晚就把营地拆了改自动化’——喂，我哪有那么不靠谱！莉拉也留了频段，说咱们要是捡到什么古怪零件、拿不准是旧纪元遗物还是哪块漂流层的稀奇玩意儿，随时可以发给她对照旧册。」
>
> **艾姆柏**：*（把护目镜往额头上推了推，眼神认真起来，却不沉重）*  
> 「其实我也清楚自己的毛病。有时候手痒见着好点子就想一口气冲到底，脑子里光顾着转齿轮，忘了问旁边的人累不累、愿不愿意跟着冒这趟险。以后咱俩搭伙，你可别惯着我——我要是头脑一热想干什么没留退路的活儿，你就直接拉停机闸。听你的。」
>
> **玩家可选回应**：
> 1. **「停机闸交给我，不过今晚先不修东西，吃饱了早点歇着。」**  
>    - **艾姆柏**：*（哈哈笑出声，把扳手插回腰带皮环）*「成交！你这人说话比灰炉镇那群监工中听多了。干杯——虽然手里只有热水壶和烤肉串！」
> 2. **「你老家灰炉镇……听起来是个很有故事的地方。」**  
>    - **艾姆柏**：*（拨弄炭火的树枝停顿了一秒，暖褐色的眼里闪过一点复杂的亮光，随即爽朗耸肩）*「又吵、又呛煤烟、冬天烤栗子特别香的地方。等咱们以后路过深板岩矿带，要是你顺路，我带你去看看那座‘不熄灯塔’——不过别急，先把眼前这片荒野摸顺手再说。」
> 3. **「点点头接过烤串，和她一起听着提灯灯芯轻微的噼啪声安静吃完。」（舒适沉默选项 `is_silence_choice: true`）**  
>    - **动作与氛围**：*（无台词；艾姆柏完全没有觉得冷场，把黄铜提灯拧暗半格避免晃眼，盘腿坐在石块上慢慢啃着干苹果圈，偶尔抬头看一眼火星飘进夜空。）*
>
> **体面退场**：营地防风提灯稳稳亮着，你随时可以整理行囊、起身夜探或休息，艾姆柏绝不催促。

---

### 初夜 C · 莉拉（`char.lyra`）：《十二颗星下的空白页》
- **对应节点**：`pro.ending.first_evening_lyra`
- **场景与道具**：视野开阔的干爽坡地或营地木棚下，头顶夜空清澈，十二颗定位主星排布分明（若遇雨夜，则在避雨篷下听雨）。莉拉一头微卷的银紫色齐肩发垂在深紫绣金星长斗篷两侧，折尖深紫学者尖顶帽（`prop.lyra_pointed_hat`）放在膝侧石块上，领口别着四角金星扣（`prop.society_star_clasp`）。那本压印金星徽的厚实棕色皮面自书星图册（`prop.lyra_self_writing_atlas`）摊开在膝头，一枚半透明青蓝色星晶立方（`prop.lyra_star_crystal`）在她左手掌心上方两寸处静静悬浮，洒下柔和的碎光，照亮旁边一只温热的大麦茶杯。
- **完整正戏脚本**：

> **旁白**：自书星图册的书页无风自动翻过半页，蓝黑墨迹工工整整记下了白天的观测时间与 `27.7°` 偏角——写到「与新同行者扎营」这一行时，笔锋忽然像犹豫了似的，墨点停在纸边，留下大片干净的空白。
>
> **莉拉**：*（青蓝色的眼睛弯起一点不动声色的笑意，把大麦茶轻轻推近你半掌）*  
> 「你看，它又偷懒了。不少人听说我带着一本会自己记事的星图册，总以为它无所不知，甚至能算明天下不下雨、哪条岔路藏着宝藏。其实真用起来才知道，它挑剔得很——地层晃了半寸它记得比谁都快，可今晚这壶大麦茶炒得香不香、我们接下来想聊什么，它一个字也写不出来。」
>
> *（她轻轻合上半边书页，托着掌心悬浮的青蓝星晶立方，碎光映在她的指尖。）*
>
> **莉拉**：  
> 「不过我倒挺庆幸它写不出来。如果连同行的人心里在想什么、明天愿不愿意一起赶路，都能被一本旧书提前写定，那走这趟远路还有什么意思呢？白天的观测点……*（若是炭拓路线）*你一眼看出那道磨浅的槽边缘发亮、却不急着替它编个理由，比折光台不少急着下定论的书记官清醒多了。*（若是其他路线或跨推荐选择）*你用自己的步调解开那段错频回波的样子很有意思——知识从来不只长在书页里，也长在脚底和指节上。」
>
> *（她从斗篷内袋取出两枚叠放整齐的协会外勤信笺，轻轻压在营地石桌一角。）*
>
> **莉拉**：  
> 「出发前艾莉娅和艾姆柏都发了平安讯。艾莉娅寄来一份邻近河谷的简易水文草图，提醒我们雨后避开红泥坡；艾姆柏附了一张‘绝不会把灯油洒进包里’的收纳草图，还顺嘴调侃让我晚上别光顾着看星星忘了盖毯子。她们都在各自的路线上走着，晶石频段一直通着，哪天路过同一片山谷，大家正好凑一顿热锅。」
>
> **莉拉**：*（微微侧头看向你，坦诚而克制）*  
> 「有一件事我想先征求你的规矩。我好奇心重，看见不寻常的石头、旧碑或怪机关，有时会忍不住盯着看太久、问得太细。如果哪天你只是想静静走一段路，或者有些私事不打算讲给任何人听——直接告诉我，或者干脆不搭话就行。我不替你翻你不想翻开的页。」
>
> **玩家可选回应**：
> 1. **「这个约定很公平——有意思的东西咱们一起琢磨，累了就一起闭嘴吹风。」**  
>    - **莉拉**：*（轻笑一声，把尖顶帽扣回膝头按稳）*「那可再合拍不过了。明天的路不急着画死，先把这杯大麦茶喝完吧。」
> 2. **「你刚才说星图册有时会停笔——除了现在，它还漏记过什么吗？」**  
>    - **莉拉**：*（目光在书脊的金星压纹上轻轻落了半秒，语调依然平和诚实，严守前期边界）*「漏记过不少早年的年份，偶尔还会把同一天写成两个日期。我也正在慢慢核对它的脾气——等以后撞见真正对不上号的旧石碑，咱们一起拆开看看。」
> 3. **「什么也不问，仰起头陪她安静数一会儿夜空里清清楚楚的十二颗星。」（舒适沉默选项 `is_silence_choice: true`）**  
>    - **动作与氛围**：*（无台词；莉拉收拢左手指尖，让星晶立方的微光再暗下三分，免得抢了星光。你们谁也没有说话，只有夜虫在远处草丛里断断续续地鸣叫，空白书页安安静静地摊在暖灯边。）*
>
> **体面退场**：你随时可以收灯安歇或继续手头建造，莉拉不会用任何任务提示催促你。

---

### 未选中二人的「初夜在场」短讯与渐进式入队路线图

无论玩家选定谁作为首位现役同行者（`active_follower`，初始小队规模 = `1`），另外两位立刻转入 **`correspondence_only`** 状态，并在第一晚通过共鸣晶石或营地邮匣送来**毫无酸意、毫无负罪感、展现各自独立生活**的简短问候：

- **若艾莉娅未被首发选中（致玩家与现役同伴）**：
  > *「听说你已经定好搭档启程了，挺好的——有人照应着，走夜路稳当得多。我这边正往东境河谷旧标段挪，顺手把这一带近三年的水位变化抄在背面了。晶石频段一直开着，要是遇到标尺对不上的断崖，随时呼我。」——艾莉娅*
- **若艾姆柏未被首发选中（致玩家与现役同伴）**：
  > *「哈哈，祝你们头一晚营火烧得旺旺的！我先回灰炉镇外围帮老工坊修几组供热中继阀，顺便给你们攒点耐烧的干引火绒。背面画了个简易防风灯罩折法，下回在路口撞见，咱俩再比划新点子！」——艾姆柏*
- **若莉拉未被首发选中（致玩家与现役同伴）**：
  > *「刚收到调度回执，知道你已经踏上第一段路了。我打算先在折光台与邻近废墟间核对几批古怪的旧铜环拓片，免得它们又被悄悄塞进积灰的柜底。祝今晚无风、星位清朗；路上若遇着来路不明的碑文，抄两行发我就好。」——莉拉*

**渐进式小队解锁节奏（对接 `@quest-designer` 与 Wave 3 `@party-designer`）**：
1. **序章结束 -> 世界第 1 章（`quest.world.ch01_thirteenth_notch`）**：初始小队为 `1` 人（首发同伴）+ `2` 人远距书信往来（或玩家主动选择独行推迟招募，则 `3` 人均处于 `correspondence_only`），充分保留单人陪伴的呼吸感与低推理成本。
2. **世界第 2–3 章（`quest.world.ch02_red_ink_valley` / `quest.world.ch03_cinderhearth_tremor`）**：在河谷勘测与灰炉镇微震事件中，自然与第 2 位同伴实地重逢，解锁切换同行与营地轮换。
3. **世界第 3–4 章（`quest.world.ch04_sealer_audit` 前后）**：第 3 位同伴在观测网络调查中自然汇合，正式解锁 3 人完整小队编制（任意 1–3 人出战 + 营地日常轮班），且若任意同伴在冒险/极限模式中不幸永久阵亡，主线与其余成员均可持续推进绝不卡死。

---

## 七、完整状态转移表与 Wave 2 / Wave 4 交接契约

### 1. 序章确定性状态机转移表（16 个唯一 `QuestNode`）

| 源节点 ID | 节点类型 | 入口/触发条件 | 玩家选择或事件 | 确定性 EffectOps | 目标节点 ID | 重载/幂等安全说明 |
|---|---|---|---|---|---|---|
| `pro.node.invitation` | `chapter_root`（入口根 1，`in_degree=0`） | 新档互斥开局：`flag.pro.completed==false` 且 `not(any(world.old_save_late_entry, days_elapsed>=7))` | `enter_observation_post` / `use_portable_camp` / `skip_to_direct_select` / `use_preheld_prism_shortcut`（自主直通） / `postpone` / `reject` | `advance_quest(active)` 或 `set_flag(flag.pro.portable_fallback_used)` 或自主置位 `met_trio_remote`+`pre_completed_detected`+`pre_completion_opt_in` | `pro.node.crystal_contact` / `pro.node.portable_camp_fallback` / `pro.node.direct_selection` / `pro.node.reconverge_select` / `null` | `pro.cp.invitation`；与 `late_save_courier` 严格互斥（`GP-005`），先期物证绝不强跳（`GP-006`） |
| `pro.node.late_save_courier` | `scene_node`（入口根 2，`in_degree=0`） | 老档互斥入口：`flag.pro.completed==false` 且 `any(world.old_save_late_entry, days_elapsed>=7)` | `deploy_portable_old_save` / `visit_post_old_save` / `skip_prologue_old_save` / `use_preheld_prism_old_save`（自主直通） | `set_flag(flag.pro.old_save_late_entry)` + `advance_quest(active)`（或自主直通） | `pro.node.portable_camp_fallback` / `pro.node.crystal_contact` / `pro.node.direct_selection` / `pro.node.reconverge_select` | `pro.cp.late_save`；零强制区块生成，不破坏既有玩家建筑，与 `invitation` 零重叠 |
| `pro.node.portable_camp_fallback` | `scene_node` | 哨所缺失/损毁/不兼容地形/老档/便携偏好 | `activate_portable_relay` / `skip_from_portable_camp` | `set_flag(flag.pro.portable_fallback_used)` + `record_memory(save_observed)` | `pro.node.crystal_contact` / `pro.node.direct_selection` | `pro.cp.portable_camp`；随时收回零地形残留，下游全部对白同步切换为便携措辞（`IMM-004`） |
| `pro.node.crystal_contact` | `scene_node` | 抵达哨所或便携信标就绪 | `choose_route_{aria,ember,lyra,mixed}` / `observe_quietly_before_acting` / `walk_away_to_direct_select` / `submit_preheld_prism_direct`（自主直通） | 置位 `flag.pro.met_trio_remote`；自动 `pre_completion` 仅在 `flag.pro.pre_completion_opt_in==true` 时触发 | `pro.puzzle.{aria_survey_marks, ember_mechanism_repair, lyra_rune_star, mixed_triangulation}` / `pro.node.direct_selection` / `pro.node.reconverge_select` | `pro.cp.crystal_contact`；固定哨与便携营地双轨台词，零 Ch.1 剧透（`CRIT-002`） |
| `pro.puzzle.aria_survey_marks` | `puzzle_node` | 从 `crystal_contact` 或 `mixed_triangulation` 选路线 A | `complete_survey_careful` / `complete_survey_accessible` / `switch_to_mixed_midway` / `walk_away_mid_survey` | `add_prologue_score(char.aria, +3, survey_station)`；中途改道仅设 `flag.pro.started_route_aria`（无 `1.5` 扣分）；无未生成实体动作 | `pro.node.reconverge_select` / `pro.puzzle.mixed_triangulation` / `pro.node.direct_selection` | `pro.cp.puzzle_aria`；内置 30s/60s（艾姆柏跨同伴）/120s 三级提示（`GP-010`/`CRIT-012`） |
| `pro.puzzle.ember_mechanism_repair` | `puzzle_node` | 从 `crystal_contact` 或 `mixed_triangulation` 选路线 B | `complete_repair_methodical` / `complete_repair_accessible` / `switch_to_mixed_midway` / `walk_away_mid_repair` | `add_prologue_score(char.ember, +3, repair_station)`；中途改道仅设 `flag.pro.started_route_ember`（无 `1.5` 扣分） | `pro.node.reconverge_select` / `pro.puzzle.mixed_triangulation` / `pro.node.direct_selection` | `pro.cp.puzzle_ember`；内置 30s/60s（莉拉跨同伴）/120s 三级提示，老周手指铭牌细节（`CRIT-013`） |
| `pro.puzzle.lyra_rune_star` | `puzzle_node` | 从 `crystal_contact` 或 `mixed_triangulation` 选路线 C | `complete_rune_rubbing` / `complete_rune_accessible` / `switch_to_mixed_midway` / `walk_away_mid_rune` | `add_prologue_score(char.lyra, +3, rune_station)`；`flag.pro.clue_azimuth_rubbing_taken=true`（未判读拓片）；无 `1.5` 扣分 | `pro.node.reconverge_select` / `pro.puzzle.mixed_triangulation` / `pro.node.direct_selection` | `pro.cp.puzzle_lyra`；内置 30s/60s（艾莉娅跨同伴）/120s 三级提示，零 `360/13` 剧透（`CRIT-002`） |
| `pro.puzzle.mixed_triangulation` | `puzzle_node` | 直接混搭、安静观察或单线中途改道 | `combine_{all_three,aria_ember,aria_lyra,ember_lyra}` / `pivot_to_pure_{aria,ember,lyra}` / `walk_away_from_mixed` | 写入等权 `add_prologue_score(+2)` 或无损切回任意单一纯路线 | `pro.node.reconverge_select` / `pro.puzzle.{aria,ember,lyra}_*` / `pro.node.direct_selection` | `pro.cp.puzzle_mixed`；支持自由切回纯路线（`GP-006`），内置三级跨同伴提示与便携提示 |
| `pro.node.reconverge_select` | `branch_node` | 任一谜题完成或自主先期直通 | `select_{aria,ember,lyra}` / `defer_partner_solo` | `unlock_companion(selected, active_follower)` + 另两人 `correspondence_only`；设 `flag.pro.partner_chosen` + `flag.pro.partner_*` + `flag.<c>.recruited`；**保持 `quest.prologue = active` 至初夜结算（`GP-005`）** | `pro.ending.first_evening_{aria,ember,lyra}` / `pro.ending.skipped_direct` | `pro.cp.reconverge`；绝不提前标 `completed` 防止暂缓初夜丢信物；纯世界观名帖文案（`IMM-006`） |
| `pro.node.direct_selection` | `branch_node` | 零分跳过 / 中途离场直选 | `direct_pick_{aria,ember,lyra}` / `direct_solo_start` / `rejection` | 选伴置位 `flag.pro.skipped` + `flag.pro.partner_chosen` + `flag.pro.partner_*`；**拒绝/暂缓均稳定保持 `skipped_recap_available` 不覆盖（`GP-005`）** | `pro.ending.skipped_direct` / `null` | `pro.cp.direct_select`；0 分自由选伴，零惩罚，解锁随时回顾 |
| `pro.ending.first_evening_aria` | `ending_node`（终局 1） | 选定艾莉娅 | `confirm_first_evening_aria` / `ask_aria_about_red_x` / `sit_quietly_with_aria` / `rejection` | `set_flag(flag.pro.first_evening_done)` + **`set_flag(flag.pro.completed)` + `advance_quest(completed)`** + `grant_reward_once(pro_completion_society_token_v1)` | `null`（接驳 World Ch.1 & Aria Ch.1） | `pro.cp.ending_aria`；`grant_on_recap: false`；暂缓初夜时不丢信物，完成或婉拒才结算完成态（`GP-005`） |
| `pro.ending.first_evening_ember` | `ending_node`（终局 2） | 选定艾姆柏 | `confirm_first_evening_ember` / `ask_ember_about_cinderhearth` / `eat_quietly_with_ember` / `rejection` | `set_flag(flag.pro.first_evening_done)` + **`set_flag(flag.pro.completed)` + `advance_quest(completed)`** + `grant_reward_once(pro_completion_society_token_v1)` | `null`（接驳 World Ch.1 & Ember Ch.1） | `pro.cp.ending_ember`；`grant_on_recap: false`；暂缓初夜时不丢信物，存档重载不重复发奖 |
| `pro.ending.first_evening_lyra` | `ending_node`（终局 3） | 选定莉拉 | `confirm_first_evening_lyra` / `ask_lyra_about_atlas_blank` / `count_stars_quietly_lyra` / `rejection` | `set_flag(flag.pro.first_evening_done)` + **`set_flag(flag.pro.completed)` + `advance_quest(completed)`** + `grant_reward_once(pro_completion_society_token_v1)` | `null`（接驳 World Ch.1 & Lyra Ch.1） | `pro.cp.ending_lyra`；`grant_on_recap: false`；暂缓初夜时不丢信物，存档重载不重复发奖 |
| `pro.ending.skipped_direct` | `ending_node`（终局 4） | 跳过序章直选或暂缓独行 | `confirm_quick_departure` / `rejection` | `set_flag(flag.pro.completed)` + `grant_reward_once(pro_completion_society_token_v1)`（保证跳过不损失信物，且同 Key 防重领） | `null`（接驳 World Ch.1 & 对应个人 Ch.1） | `pro.cp.ending_skipped`；`grant_on_recap: false`；保持 `skipped_recap_available` 允许日后无奖回顾 |
| `pro.node.recap_entry` | `recap_node`（入口根 3，`in_degree=0`） | `quest_state(completed)` 或 `quest_state(skipped_recap_available)` | `recap_{survey,repair,rune,mixed}_route` / `recap_all_routes_sequence` | 置位 `flag.pro.recap_active=true` 与 **`flag.pro.recap_viewed=true`**（`GP-010` 修复反向完成谓词）；绝不调用 `advance_quest(active)`、零发奖 | `pro.ending.recap_complete` | `pro.cp.recap_entry`；支持单线重温与连贯补看全部三条路线，不破坏已完成状态 |
| `pro.ending.recap_complete` | `ending_node`（终局 5） | 结束回顾复盘 | `close_recap_journal` | `clear_flag(flag.pro.recap_active)`（保留 `flag.pro.recap_viewed=true`）；`idempotent_rewards: []`（零奖励） | `null`（返回日常营地） | `pro.cp.recap_complete`；完全零重复奖励、零关系刷分 |

### 2. Wave 2 跨角色与主线交接契约（已与 #14/#15/#17/#18 对齐）

| 下游接驳目标 | 所属角色 | 消费的序章退出状态/Flag | 说明 |
|---|---|---|---|
| `quest.world.ch01_thirteenth_notch` | `@quest-designer` | `flag.pro.completed == true` OR `flag.pro.skipped == true` OR `discovered_doc("world.doc.azimuth_ring_rubbing")` | 无论完整通关、跳过直选还是老档提前发现拓片，世界主线第 1 章均无缝开启。 |
| `quest.aria.ch01_unfinished_riverbank` | `@aria-writer` | `flag.pro.completed == true` + `alive(char.aria)` + (`flag.pro.partner_aria` / `flag.aria.recruited`)；可选回调 `flag.pro.route_survey_done` | 若首发选艾莉娅，初夜后即可接续河谷旧线；若首发选他人，艾莉娅保持 `correspondence_only` 直至实地汇合。 |
| `quest.ember.ch01_borrowed_lantern` | `@ember-writer` | `flag.pro.completed == true` + `alive(char.ember)` + (`flag.pro.partner_ember` / `flag.ember.recruited`)；可选回调 `flag.pro.route_repair_done` | 兼容首发同行与后期营地/书信招募。 |
| `quest.lyra.ch01_frost_ink_margin` | `@lyra-writer` | `flag.pro.completed == true` + `alive(char.lyra)` + (`flag.pro.partner_lyra` / `flag.lyra.recruited`)；可选回调 `flag.pro.route_rune_done` | 兼容首发同行与后期书信招募；严守 `author_only` 与亡后不泄密底线。 |

### 3. Wave 4 已注册动画与音频衔接钩子清单（对齐 `animations.json` / `audio_cues.json`）

> 为保障在 `strict_refs=True` 离线校验下保持向后兼容与零风险，`prologue_quests.json` 中暂时保持 `anim_refs: []`、`audio_refs: []`、`anim_ref: null`、`audio_ref: null`（遵循 `DEC-006`）；工程与切片集成阶段可按以下已注册 Wave 4 资产对照表直接回填绑定：

| 序章节点 | 已注册动画 Brief ID（Wave 4） | 已注册音效/主题乐 Cue ID（Wave 4） |
|---|---|---|
| `pro.node.invitation` / `late_save_courier` | `anim.shared.wax_letter_open` | `audio.sfx.wax_seal_crack`, `audio.sfx.parchment_unfold` |
| `pro.node.portable_camp_fallback` & `crystal_contact` | `anim.shared.deploy_portable_beacon`, `anim.shared.hold_resonance_crystal` | `audio.sfx.beacon_tripod_click`, `audio.sfx.crystal_chime_contact`, `audio.sfx.lyra_crystal_hum_soft` |
| `pro.puzzle.aria_survey_marks` & `first_evening_aria` | `anim.aria.unfold_field_map`, `anim.aria.check_compass`, `anim.aria.campfire_pour_tea`, `anim.shared.sit_campfire_quiet` | `audio.sfx.brass_compass_tick`, `audio.motif.aria_open_horizon`, `audio.amb.hearth_embers_soft`, `audio.amb.campfire_rain_silence` |
| `pro.puzzle.ember_mechanism_repair` & `first_evening_ember` | `anim.ember.wrench_tap_check`, `anim.ember.adjust_lantern_bail`, `anim.shared.sit_campfire_quiet` | `audio.sfx.steam_valve_hiss`, `audio.sfx.ember_wrench_ping`, `audio.sfx.ember_lantern_clink`, `audio.motif.ember_hearth_fourbeat` |
| `pro.puzzle.lyra_rune_star` & `first_evening_lyra` | `anim.shared.calibrate_meridian_ring`, `anim.lyra.crystal_orbit_idle`, `anim.lyra.atlas_auto_write_pause`, `anim.shared.sit_campfire_quiet` | `audio.sfx.charcoal_rubbing_stone`, `audio.sfx.lyra_crystal_hum_soft`, `audio.motif.lyra_thirteenth_margin`, `audio.amb.night_crickets_wind` |

---

## 八、三份截然不同的端到端游玩实录（3 Genuinely Different Playthroughs）

### 实录一：纯净原版新档 · 零第三方模组 · 纯测绘路线选择艾莉娅
- **初始环境**：新开纯原版世界（`present_mods = []`，第 1 天清晨，普通温带林地出生，观测哨正常生成于 65 格外的缓坡）。
- **步骤 1（开信）**：玩家采集第一批原木后在行囊里拆开 `prop.society_invitation_letter`（触发 `pro.node.invitation`），读完《星图协会外勤协作邀约函》，点击「前往异常观测哨」(`enter_observation_post`)，`quest.prologue` 转入 `active`。
- **步骤 2（三方初遇）**：抵达木石观测哨（`pro.node.crystal_contact`），依次点亮琥珀、暖橙、青蓝三枚晶石频段，听完艾莉娅、艾姆柏、莉拉对三重错频回波的各自判断。
- **步骤 3（纯测绘路线 + 交互教学）**：玩家偏好先摸清地形，选入 `pro.puzzle.aria_survey_marks`：
  - 先检查南侧退路小径并插下火把标记；
  - 用木镐轻点东侧松动石板，发现暗藏的防水红墨残角（`save_observed` 实测物证）；
  - 依次对齐北侧三根视准标杆，学会「明确退路标记 + 显式 `STAY`/`FOLLOW` 同行习惯」。
  - 确定性写入：`add_prologue_score(char.aria, +3, survey_station)`、`flag.pro.route_survey_done = true`。
- **步骤 4（汇合与自由终选）**：进入 `pro.node.reconverge_select`。归一化结果：`char.aria = 3.0000`、`char.ember = 0.0`、`char.lyra = 0.0`，`is_tie = false`，协会推荐艾莉娅并明示仍可自由改选。玩家确认选定艾莉娅（`select_aria`），触发 `unlock_companion(char.aria, active_follower)`，艾姆柏与莉拉转入 `correspondence_only`，设置 `flag.pro.partner_chosen = true`、`flag.pro.partner_aria = true`、`flag.aria.recruited = true`（`quest.prologue` 保持 `active` 至初夜结算，防止暂缓初夜丢失信物）。
- **步骤 5（初夜与接驳）**：进入 `pro.ending.first_evening_aria`《虚线营地与艾草茶》，玩家在篝火边喝着艾草茶、看艾莉娅把首夜营地画成虚线，最后选择「端起茶杯安静坐一会儿」（舒适沉默），正式置位 `flag.pro.completed = true`、`quest.prologue -> completed`，一次性领取信物 `prop.society_star_clasp`（`idempotency_key: pro_completion_society_token_v1`），并收到艾姆柏与莉拉留下的初夜平安便签。次日清晨，世界主线 `quest.world.ch01_thirteenth_notch` 与个人线 `quest.aria.ch01_unfinished_riverbank` 自然开启。

---

### 实录二：混搭中途改道 · 机会归一化精准平局 · 自由选定莉拉
- **初始环境**：普通世界，玩家开启了静音模式（`muted = true`）且全程离线（`offline_mode = true`），所有内容走离线 authored 文本与无障碍视觉状态条。
- **步骤 1–2**：玩家拆信并抵达观测哨（`pro.node.invitation -> pro.node.crystal_contact`），在静音模式下顺畅阅读三位顾问的折页手写纸条。
- **步骤 3（单线起手 + 无罚分中途改道联调）**：
  - 玩家先在西侧齿轮中继器动手检修（`pro.puzzle.ember_mechanism_repair`），使用无障碍视觉节拍条完成泄压与簧片检查，听到莉拉的 60 秒跨同伴提示后对东侧晶柱底座的磨浅细槽产生浓厚兴趣，点击「中途转入综合联调（`switch_to_mixed_midway`）」——仅写入 `flag.pro.started_route_ember = true`（绝不注入 `1.5` 折半扣分！）后跳转至 `pro.puzzle.mixed_triangulation`。
  - 在 `pro.puzzle.mixed_triangulation` 中选择「机关铭文联调（`combine_ember_lyra`）」：使用高对比度角度面板收妥原始炭拓片（`world.doc.azimuth_ring_rubbing`）并稳住 27.7° 回波（不提前揭晓 `360/13` 或勘误表反转）；分别写入艾姆柏与莉拉的均衡机会分，归一化分数精确持平：`char.ember = 2.0000` vs `char.lyra = 2.0000`（`is_tie = true`，绝无 `1.75` vs `2.00` 倒挂！）。
- **步骤 4（透明平局说明 + 自由选伴）**：在 `pro.node.reconverge_select` 中，参考名帖清晰并列写出艾姆柏与莉拉（不因为没做测绘路线而贬低艾莉娅）。玩家行使自由终选权，选定**莉拉（`select_lyra`）**。
- **步骤 5（初夜与接驳）**：进入 `pro.ending.first_evening_lyra`《十二颗星下的空白页》，莉拉坦然展示自书星图册面对人心与未来的留白，转交艾莉娅的河谷水文草图与艾姆柏的防风灯罩收纳图；玩家完成初夜结算 `quest.prologue -> completed` 并领取一次性金星扣信物，自然接驳 `quest.world.ch01_thirteenth_notch`（获得路线 C 拓片专属开场认可）与 `quest.lyra.ch01_frost_ink_margin`。

---

### 实录三：第 120 天旧存档 · 站点遭炸毁 · 自主先期直通 + 跳过/重载/回溯幂等双验
- **初始环境**：已游玩 120 天的资深老档（`days_elapsed = 120`，`world.old_save_late_entry = true`），周边区块早已建成家园；原本映射的观测哨点位在探索途中被苦力怕炸毁（`flag.pro.station_destroyed = true`）。因互斥谓词生效，仅 `pro.node.late_save_courier` 触发，`pro.node.invitation` 绝不重叠。
- **分支 A · 便携兜底 + 自主先期目标直通**：
  1. 玩家在自家工作台旁收到拾缝商队代投的蜡封铜筒，直接进入 `pro.node.late_save_courier`（老手适配措辞，零强制区块生成）。
  2. 检测到 `station_destroyed = true`，毫不卡关地滑入 `pro.node.portable_camp_fallback`（置位 `flag.pro.portable_fallback_used = true`），在院子平地上支起 3×3 临时折叠信标（`prop.portable_survey_beacon` + `prop.resonance_crystal`）。
  3. 进入 `pro.node.crystal_contact` 后，三位顾问全部使用**便携营地专属台词**（校准脚边三脚架/手摇铜簧微线圈/便携样本铜环，绝不虚构固定哨所石板）。玩家背包里恰好早已持有测绘棱镜（`has_item_tag("aria:survey_prism", 1)`），自主点击 `submit_preheld_prism_direct`（置位 `flag.pro.met_trio_remote = true`、`flag.pro.pre_completed_detected = true`、`flag.pro.pre_completion_opt_in = true`），免去重复步骤直达 `pro.node.reconverge_select`。
- **分支 B · 零分跳过直选 + 存档重载 + 回顾复盘（零重复发奖验证）**：
  1. 另一位同样在百日老档接入的玩家选择在 `pro.node.late_save_courier` 直接点击「略过基础勘验，自由挑伴（`skip_prologue_old_save`）」，以 **0 分**进入 `pro.node.direct_selection`（即使此时中途退出也保持 `skipped_recap_available` 一致态），零负罪感直接选定**艾姆柏（`direct_pick_ember`）**。
  2. 进入 `pro.ending.skipped_direct`：`quest.prologue` 保持 `skipped_recap_available`，确认启程后置位 `flag.pro.completed = true`，经由 `grant_reward_once`（`idempotency_key: "pro_completion_society_token_v1"`）一次性发放 `prop.society_star_clasp`（数量 `1`）。
  3. **存档重载测试**：玩家保存退出再读档重进，校验 `claimed_rewards` 仍严格只有 `1` 条记录，绝不重发第二枚金星扣。
  4. **营地回顾复盘（Recap）测试**：三天后玩家好奇序章原本的三个谜题长什么样，在营地日志里打开 `pro.node.recap_entry`（选择 `recap_all_routes_sequence` 置位 `flag.pro.recap_active = true` 与 `flag.pro.recap_viewed = true`，绝不将 `quest.prologue` 违法回退为 `active`），完整连贯重温了全部三条路线与跨同伴提示，最后经 `pro.ending.recap_complete` 清除 `flag.pro.recap_active` 退出——全程 `grant_on_recap: false`、`idempotent_rewards: []`，**0 重复奖励、0 额外关系刷分、现有同伴艾姆柏与世界主线进度毫发无损**。
