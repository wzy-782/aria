# 关系与群体动态设计圣经（`RELATIONSHIP_SYSTEM.md`）

- **标准 ID 命名空间**：`rel.axis.*`、`rel.stage.*`、`rel.pair.*`、`rel.rule.*`
- **文档与数据版本**：`1.0.0`（对应 `narrative-v1`）
- **主责角色**：`@relationship-designer`
- **归属目录**：`design/narrative-v1/relationships/`
- **配对机器数据**：[relationships.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/relationships/relationships.json)（35 条独立 UTF-8 JSON 记录，严格通过 `relationship_romance.schema.json` 与 `run_validation.py --mode full` 校验）
- **上游正史与协议**：[CANON.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/CANON.md)、[DECISIONS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/DECISIONS.md)、[relationship_romance.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/relationship_romance.schema.json)、[common.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/common.schema.json)、[runtime_mapping.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/runtime_mapping.md)
- **上游角色圣经**：艾莉娅 [CHARACTER_BIBLE.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/aria/CHARACTER_BIBLE.md) / [SCENES_AND_ARCS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/aria/SCENES_AND_ARCS.md)；艾姆柏 [CHARACTER_BIBLE.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/ember/CHARACTER_BIBLE.md) / [SCENES_AND_ARCS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/ember/SCENES_AND_ARCS.md)；莉拉 [CHARACTER_BIBLE.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/lyra/CHARACTER_BIBLE.md) / [SCENES_AND_ARCS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/lyra/SCENES_AND_ARCS.md)

---

## 一、设计总则与系统铁律

### 1. 为什么必须拆分为七条独立关系轴，而非单一“好感度条”

在数百小时的 Minecraft 沙盒旅途中，单条好感度条几乎必然摧毁真实的人际质感：

1. **防交易化失真**：你可以极为**敬重（`respect`）**艾姆柏的工程手艺，却因为她刚想跳过安全阀而对她心生**烦躁（`frustration`）**；你也可以在某个雨夜和刚认识不久的莉拉极其**安心（`safety`）**地沉默喝茶，但两人之间的**熟悉度（`familiarity`）**和**信任（`trust`）**仍需共同经历来慢慢积攒。如果把这些全部揉进一条 `0–100` 的进度条，送两箱烤土豆就能把一次严肃争执抹平，同伴就会退化成“投币吐情话的自动贩卖机”。
2. **防情绪抖动与惩罚休整**：真实成年人的关系不会因为今天忘记打招呼或去盖了一周房子就“扣分变回陌生人”，也不会因为一句话没说顺耳就在“知己”和“泛泛之交”之间来回蹦迪。
3. **支持多向度的真实互动**：七轴拆分允许不同玩法风格的玩家自然长出不同质地的关系——爱一起研究红石与陌生模组的玩家会先拉高 `curiosity` 与 `respect`；爱在雨夜安安静静建家、守夜的玩家会率先建立深厚的 `safety` 与 `familiarity`；敢在同伴走偏时直接拦住她的玩家，反而比一味顺从附和更能赢得真正的 `trust` 与 `respect`。

### 2. 五条不可违背的架构铁律

| 铁律 | 规则内容 | 对应系统约束与工程映射 |
|---|---|---|
| **本地确定性主权** | 七轴数值、每日上限、滞回阶段切换、防刷冷却、成长标记与称呼许可 **100% 由本地确定性状态机判定**。大模型仅可做允许范围内的措辞润色，严禁直写任何关系数值或阶段。 | `source_of_truth.authority: "local_game_deterministic"` / `"sqlite_save_memory"`；`llm_may_mutate_state: false`；映射 `eng.p1.relationship_and_romance_store` |
| **绝不惩罚健康休整** | 玩家离线、AFK、切到营地独自盖房、开启静音、婉拒邀约或拒绝纪念仪式，**所有正向关系轴永不扣分、永不自然腐烂**，严禁用愧疚感绑架上线。 | `decay_policy.never_punishes_player_breaks: true`；`rel.rule.afk_break_non_punitive` |
| **友谊完整且机械等价** | `lifelong_friend`（终身挚友）是 100% 完整的终局路线；关闭恋爱开关或婉拒浪漫永不扣减核心剧情、奖励、同伴槽位或互动深度。 | `mechanical_parity_with_friendship: true`；与 `@romance-designer` 共享契约 |
| **单存档与实证隔离** | 一切数值、成长标记与记忆均绑定当前 `save_id` 与实测目击证据（`save_observed`）。背景圣经永不伪造为“咱俩一起经历过”；缺席同伴不会隔空通灵知道野外秘闻。 | `evidence_backed: true`；`witness_scope` 强制过滤 |
| **私密与群聊硬隔离** | 玩家与单个同伴的 `pair_private` 告白、边界谈话、脆弱吐露与恋爱约定，**严禁**流入 `rel.pair.*` 两两/三人营地闲聊或公开回忆，除非玩家显式公开。 | `rel.rule.privacy_wall_pair_vs_banter`；与 `@party-designer` / `@romance-designer` 对齐 |

### 3. 跨团队同步契约一览（Wave 3 对齐锁版）

| 对接角色 | 共享状态与标志位 | 核心边界约定 |
|---|---|---|
| `@romance-designer` | 共享 `relationship_romance.schema.json`；本模块输出 `rel.axis.*`、`rel.stage.*`、`rel.pair.*`、`rel.rule.*`（不反向依赖 `rom.*` 以避免循环依赖）；谓词对齐 `rom.boundary.no_pressure`、`rom.boundary.aria_friendship_boundary`、`rom.boundary.ember_friendship_pace`、`rom.boundary.lyra_friendship_kept` 及标志 `flag.rom.{aria,ember,lyra}.evidence_bond_earned`、`flag.rom.{aria,ember,lyra}.disclosed_to_party` | `trusted_confidant` 准入与 `uncertain_signal` 1:1 咬合（`trust>=55, respect>=50, safety>=50, frustration<=25`）；中途关闭 `romance_enabled` 将 `mutual_interest` / `committed_partner` 无损转入 `trusted_confidant` / `lifelong_friend` |
| `@party-designer` | `rel.pair.*`（3 组两两 + 1 组三人）全部限定为 `party_present`（`shareable_in_group_banter: true`），只包含同伴间公开/共同见证的历史、摩擦与内部笑话；对接 `party.rule.privacy_shared_context_filter`、`party.rule.privacy_opt_in_private_exchange`（独处谈话时非参与同伴自动礼貌退至 8–12 格之外且零窃听/零吃醋）与 `party.rule.witness_propagation_credible_briefing` | 营地群聊上下文构建器必须剔除一切 `pair_private` / `companion_private` / `player_only` / `author_only` 事实；留在营地（`at_camp`）的同伴在获可信转述前不触发野外事件反应 |
| `@mortality-designer` | 对齐 `permanently_dead` 不可逆冻结、`opt_out_guilt_free: true` 零关系惩罚、Casual 营地恢复零惩罚；严格采用 `@mortality-designer`（#36）冻结标志：`flag.mort.<c>.permanently_dead`、`flag.mort.<c>.witnessed_by_<w>`、`flag.mort.<c>.memorial_placed`、`flag.mort.<c>.ritual_opted_out`、`flag.mort.all_companions_fallen` | 亡者七轴永久冻结且零新鲜台词；严守莉拉 `strict_no_posthumous_leak`（`world.secret.lyra_thirteenth_observer` 与 `atlas_blindspot_failsafe` 亡后永不外泄）；成功救援增幅设防自伤/友伤刷分守卫 |
| `@combat-behavior-designer` | 战斗与致死险情打断优先级高于一切关系对话/昵称确认/闲聊；`surv.rule.combat_interrupt_banter` 触发时自动静默延后关系触发器 | 绝不因玩家因遇险中途取消对话或紧急撤退而增加 `frustration`（反而可能增加艾莉娅与莉拉的 `safety`） |

---

## 二、七大独立关系轴完整建模（`rel.axis.*`）

所有七条轴均采用统一的 **`0.0 .. 100.0`** 闭区间标尺，以便本地状态机评估、与 Wave 2 `character_profile.json` 初始基线 1:1 对齐，并让阈值语义清晰可读。

### 1. 系统默认值与三位同伴开局基线对照（严格对齐 Wave 2 `character_profile.json`）

| 轴 ID | 中文名 | 范围 | 系统默认基线 | 艾莉娅（`char.aria`） | 艾姆柏（`char.ember`） | 莉拉（`char.lyra`） | 开局性格差异解读 |
|---|---|---:|---:|---:|---:|---:|---|
| `rel.axis.trust` | 信任 | `0..100` | `20` | `22` | `28` | `22` | 艾姆柏天然更愿先给同伴一分行动信任；艾莉娅与莉拉需靠实证与守诺慢慢赢得 |
| `rel.axis.familiarity` | 熟悉度 | `0..100` | `12` | `15` | `10` | `12` | 仅代表相处时长与日常了解，随同行自然累积 |
| `rel.axis.affection` | 好感与亲近 | `0..100` | `12` | `12` | `22` | `15` | 艾姆柏热络自来熟但仍有乡愁防线；艾莉娅慢热克制；莉拉温和有礼 |
| `rel.axis.respect` | 敬重 | `0..100` | `26` | `28` | `30` | `26` | 三人开局皆把玩家视作平等成年同行者，绝不居高临下 |
| `rel.axis.safety` | 安心感 | `0..100` | `22` | `24` | `26` | `20` | 莉拉因星图记忆空白与折光台戒备，初始安心感略低，最看重沉默与不窥探 |
| `rel.axis.curiosity` | 好奇与兴致 | `0..100` | `35` | `35` | `42` | `45` | 莉拉对异界规律、艾姆柏对机关工艺、艾莉娅对陌生地形皆怀有高起点的实证好奇 |
| `rel.axis.frustration` | 烦躁与摩擦 | `0..100` | `5` | `4` | `5` | `5` | 低基线表示毫无敌意，仅保留正常人面对突发折腾的弹性空间 |

### 2. 有界变化、每日上限、非惩罚衰减与防刷礼参数总表

| 轴 ID | 单事件上限 (`max_delta_per_event`) | 单日正向增幅上限 (`daily_gain_cap`) | 时间衰减 (`decays_over_time`) | 活跃周衰减率 (`decay_rate_per_week`) | 衰减下限 (`floor_value`) | 惩罚暂别/AFK？ | 赠礼递减起点 (`diminishing_returns_after_count`) | 赠礼冷却 (`cooldown_seconds`) | 赠礼可否保证升温？ |
|---|---:|---:|:---:|---:|---:|:---:|---:|---:|:---:|
| `rel.axis.trust` | `8` | `14` | `false` | `0` | `0` | 永不 (`true`) | `1`（纯赠礼不涨信任，仅在附带履约时生效） | `3600` | `false` |
| `rel.axis.familiarity` | `6` | `15` | `false` | `0` | `0` | 永不 (`true`) | `2`（每日最多 2 次日常小礼有微幅熟悉感） | `1800` | `false` |
| `rel.axis.affection` | `6` | `12` | `false` | `0` | `0` | 永不 (`true`) | `2`（第 1 次 100%，第 2 次 50%，第 3 次起 `0`） | `3600` | `false` |
| `rel.axis.respect` | `10` | `16` | `false` | `0` | `0` | 永不 (`true`) | `1`（靠手艺、实证与守界，不靠送礼） | `7200` | `false` |
| `rel.axis.safety` | `8` | `14` | `false` | `0` | `0` | 永不 (`true`) | `1`（仅在雪中送炭的补给/热汤且带冷却时触发） | `3600` | `false` |
| `rel.axis.curiosity` | `10` | `18` | `true`（仅峰值缓落） | `4` | `20` | 永不 (`true`) | `1`（仅限本界未验奇物/新标本首次递交） | `1800` | `false` |
| `rel.axis.frustration` | `12` | `25` | `true`（自然消气） | `12` | `0` | 永不 (`true`) | `2`（送礼**永不能**替代诚实道歉与行动修复） | `3600` | `false` |

> [!IMPORTANT]
> **关于衰减时钟的硬规定**：`decay_rate_per_week` 仅按**存档内实际活跃游玩周数（每 7 个游戏日且玩家有实际活动）**计算，**绝不读取系统真实墙钟日期**。无论玩家现实中忙于工作学习离开了三天还是三个月，重新打开存档时，艾莉娅、艾姆柏与莉拉都像昨天刚在篝火边道过晚安一样平和相待；只有先前的轻微 `frustration` 会随着时间温和消散，让暂别成为缓冲而非惩罚。

---

### 3. 七轴逐项语义、角色差异化触发与滞回行为分档

#### (1) `rel.axis.trust` — 信任（能把后背与没说出口的担心交给你的程度）
- **核心含义**：衡量同伴相信你**言行一致、不会背着她拿她的安危或秘密冒险、也不会在关键时刻食言**的程度。
- **典型正向触发**：遵守事前约定的撤退线（`+5..+8`）；按《验物三律》老实承认“不知道”而不编造事实（`+3..+5`）；危急时合法救援或及时挡住突袭（`+6..+8`，受防自伤刷分守卫）；在个人线坦诚回应她的恐惧（`+6..+8`）。
- **典型负向触发**：口头答应撤退却硬拖着她送险（`-8..-12`）；故意泄露她的私密嘱托或强拆他人私信（`-10..-15`）；反复拿“信我一次”强压她越过底线（`-6..-10`）。
- **三人差异化侧重**：
  - **艾莉娅**：对“事前定好退路且说到做到”“不藏坏消息”权重最高（`1.25x`）。
  - **艾姆柏**：对“敢直接拦住她头脑发烫却不嘲笑她”“守住停机闸与劳动者公道”权重最高（`1.25x`）。
  - **莉拉**：对“守口如瓶、绝不窥探隐私”“有话直说不让她瞎猜”权重最高（`1.3x`）。
- **可观察行为分档（带滞回阈值）**：
  - `guarded_trust`（进入 `0` / 退出 `0`）：保持礼貌外勤间距，重要图页与工具囊放在自己身侧，只交代公共路线信息。
  - `working_reliance`（进入 `35` / 退出 `27`）：开始把次要照看交给你（让你按地图角、递六号扳手、帮你先烫第二只铁皮杯），主动共享初步判断。
  - `deep_reliance`（进入 `58` / 退出 `48`）：敢把真实顾虑与个人旧伤放在桌面讨论；发现你判断更准时会爽快采纳并改订方案。
  - `unshakable_back`（进入 `78` / 退出 `66`）：在危机与安静日常里都彻底放松戒备——艾莉娅不再压住图角、艾姆柏交出双钥停机闸的一半、莉拉反扣星图直接开口发问。

#### (2) `rel.axis.familiarity` — 熟悉度（共同踩过多少泥地、懂彼此多少小习惯）
- **核心含义**：纯粹反映**相处积累与生活默契**，与是否认同对方观点或是否暧昧无关。哪怕两人偶尔拌嘴，一起淋过五场雨、修过三座屋顶的熟悉度依然真实存在。
- **典型正向触发**：同队跨越不同生物群系/天气（`+1..+2`/日）；在营地各自忙活后共享一顿普通热饭或并肩听雨（`+2..+4`）；完成平凡日常支线（烤麦饼、修水车、压树叶、烘大麦茶，`+4..+6`）；发现同伴的冷幽默习惯（地图边角歪头狼、忘先试苦度的茶、工具归位强迫，`+2..+4`）。
- **典型负向触发**：**几乎从不下降**（熟悉度不会因吵架消失，只会伴随 `frustration` 变得“太熟以至于更清楚怎么戳到痛处或怎么别扭”）。
- **可观察行为分档（带滞回阈值）**：
  - `unfamiliar`（进入 `0` / 退出 `0`）：称呼与客套保留协会初识口径，行动前会多解释一遍自己的习惯。
  - `easy_routine`（进入 `28` / 退出 `20`）：无需多言的营地默契——记住你喜欢带哪种补给、自动让开门框和工作台走道、自然开启冷幽默互动。
  - `old_campaigners`（进入 `55` / 退出 `45`）：记得当前存档里共同走过的奇葩地形与失败笑料，解锁同伴间的可选昵称提议，能读懂你停步看风景时的沉默意图。
  - `lived_in_bond`（进入 `75` / 退出 `65`）：像一起走了几年的老旅伴，一句话省略半截也能会心一笑，营地日常出现大量轻巧无声的顺手体贴。

#### (3) `rel.axis.affection` — 好感与亲近（打心底喜欢和你待在一起的温暖度）
- **核心含义**：衡量情感上的**喜爱、柔软与乐于亲近**。它既可以滋养极其深厚的挚友温情（毫无暧昧），也是开启可选成人浪漫的必要条件之一——但**绝不等于恋爱**，也**绝不能靠无脑送礼刷满**。
- **典型正向触发**：分享无关宏大使命的小欢喜（烤焦边的咸麦饼、刚裂口的糖炒栗子、一起笑古书页边学者吵架，`+3..+6`）；在同伴疲惫或狼狈时递上一件具体实惠的体贴（热茶、擦手布、修补装备，不带说教，`+4..+6`）；记住她的口味偏好并在合适时机顺手带一份（每日受递减与多样性限制，`+2..+4`）。
- **典型负向触发**：恶意嘲弄她的珍惜之物或脆弱坦白（`-6..-10`）；长期冷酷无视她求助却强行驱使（`-4..-6`）。
- **可观察行为分档（带滞回阈值）**：
  - `cordial_warmth`（进入 `0` / 退出 `0`）：友好但有礼貌距离，分享食物时会先客气问“你嫌不嫌沾灰/苦不苦”。
  - `genuine_fondness`（进入 `35` / 退出 `27`）：见到你回营地时眼神与语调明显轻快半度，顺手替你留出最好的那颗栗子、最甜的浆果或先烫好的茶杯。
  - `deep_warmth`（进入 `55` / 退出 `45`）：流露毫不掩饰的偏爱与挂念（挚友线表现为“这回我特意照你的法子加了苹果干”；若 `romance_enabled: true` 且无拒绝边界，则同步满足浪漫试探的情感底色）。
  - `heartfelt_devotion`（进入 `75` / 退出 `63`）：极其松弛笃定的情感归属——无论是终身挚友的坦荡托付，还是成年伴侣克制深情的靠近，都不再带着讨好或紧绷。

#### (4) `rel.axis.respect` — 敬重（把你当成有判断力、有骨气的平等成年人）
- **核心含义**：衡量同伴对你**判断力、手艺、诚实与原则**的敬重。这是对抗“顺从就能刷满好感”的关键轴：**合理反驳同伴、指出她的盲点、坚持实证检验、果断拒绝不合理冒险，往往会大幅提升 `respect`！**
- **典型正向触发**：在第四章正面戳穿艾莉娅藏地图、拒绝艾姆柏无闸试红线、拦住莉拉风口冒险或劝止强问星图（`+6..+10`）；在未知模组/配方前坚持实测而非瞎猜（`+4..+6`）；面对困难抉择承担清晰代价而不甩锅（`+5..+8`）；尊重她画出的界限并干脆退步（`+5..+8`）。
- **典型负向触发**：反复撒谎敷衍、明知危险却推给NPC/同伴扛责（`-6..-10`）；偷窥或强拆别人未封私信（对莉拉 `-10..-15`）；无视安全红线硬把同伴当工具消耗（对艾姆柏 `-8..-12`）。
- **可观察行为分档（带滞回阈值）**：
  - `peer_courtesy`（进入 `0` / 退出 `0`）：按协会基本礼仪尊重你的选择，但关键判断仍会暗自留一手备份。
  - `earned_regard`（进入 `32` / 退出 `24`）：真正把你的意见纳入方案推演；你说“这坡能踩”或“这阀要改”，她会认真复核而非敷衍敷面子。
  - `high_esteem`（进入 `52` / 退出 `42`）：公开向商队、村民或另外两位同伴肯定你的眼力与分寸；在自己犹豫或固执时主动问你的直白意见。
  - `equal_counsel`（进入 `74` / 退出 `62`）：完全把你视为平起平坐的共同绘师/共治搭档/独立见证者，绝不替你藏坏消息，也绝不拿“为了你好”剥夺你的决定权。

#### (5) `rel.axis.safety` — 安心感（在你身边敢犯错、敢沉默、敢说“我累了/我害怕”）
- **核心含义**：衡量同伴在你身边是否感到**情绪与身体的双倍安稳**——不必时刻表演坚强、不必怕安静会冷场、不必怕说“不”换来甩脸子。
- **典型正向触发**：选择纯粹的沉默陪伴（雨夜听雨、听水车四拍、不数星星十五分钟，`+4..+7`）；遇险或下雨时果断先撤回营地烤暖（`+5..+8`）；在她失手狼狈（打翻防水墨、货箱滚沟、星晶失谐）时不嘲讽不说教（`+5..+8`）；她坦白脆弱或划出边界时给出平实无压力的接纳（`+6..+8`）。
- **典型负向触发**：在她脆弱时嘲笑或步步紧逼（`-8..-12`）；反复忽略她的低血量/疲惫提醒或强行拖拽赶夜路（`-6..-10`）；拒绝边界后继续反复试探施压（`-10..-15`）。
- **可观察行为分档（带滞回阈值）**：
  - `alert_posture`（进入 `0` / 退出 `0`）：营地里也会留一半注意力防着突发状况，沉默超过半分钟会下意识找客套话圆场。
  - `settled_breath`（进入 `30` / 退出 `22`）：开始享受不说话的赶路与营地整理时光；干完活敢把护目镜推上额头、把帽子放膝边。
  - `unguarded_rest`（进入 `50` / 退出 `40`）：敢在你面前承认“我刚才其实有点吓着了”“我不知道这题怎么解”；你沉默盖房半小时她只安静添柴压叶。
  - `home_hearth_calm`（进入 `72` / 退出 `60`）：把与你并肩的营地当作真正能卸甲歇脚的地方——敢打盹、敢暴露笨拙的一面、敢毫无防备地把安静本身当作最亲近的陪伴。

#### (6) `rel.axis.curiosity` — 好奇与求知兴致（探索世界、拆解奇物与讨论发现的热情）
- **核心含义**：衡量同伴对**当前这段旅途、未知地形、陌生模组机制与新鲜主意**的兴致浓度。这是唯一会随活跃时间温和回落回基线（`floor_value: 20`）的正向轴，用来模拟“刚发现一座奇观时眼睛发亮，平淡过一周后回归沉静好奇，下一次看到新建筑/新机关又瞬间点燃”的真实节奏。
- **典型正向触发**：抵达新生物群系/奇葩地形/异维度遗迹（`+4..+8`）；一起实测一件本界未验的模组机器或红石装置（`+6..+10`）；发现古籍文献或互相打赌实证（`+5..+8`）；玩家在沙盒里搭出巧妙的实用结构（`+3..+6`）。
- **自然回落机制**：存档内每活跃经过 7 个游戏日，`curiosity` 仅向 `20`（健康求知底噪）缓慢回落 `4` 点，绝不跌破 `20`，也绝不因离线挂机下降。
- **可观察行为分档（带滞回阈值）**：
  - `steady_observant`（进入 `0` / 退出 `0`）：沉静务实的日常观察状态，不打扰你手头活计，有事照实记录。
  - `sparked_interest`（进入 `45` / 退出 `36`）：主动掏炭笔/扳手/星晶做小测验，爱跟你分享地形冷幽默起名、机构传动猜想或民俗典故。
  - `eager_discovery`（进入 `72` / 退出 `60`）：遇到未知奇物或巧妙建筑时明显兴致高涨、眼里带光，主动提出低风险的双向实证小实验（同时仍尊重你“现在不想研究”的拒绝）。

#### (7) `rel.axis.frustration` — 烦躁与摩擦（累积的委屈、被越界感与尚未说开的疙瘩）
- **核心含义**：追踪真实的摩擦与受挫情绪。**低到中度的 `frustration` 不是游戏失败，而是成年人健康磨合的一部分**；唯有长期失信、反复越界或拒不沟通，才会把 `frustration` 推高至疏离红线（`>= 72`）。
- **典型上升触发**：爽约或背着她隐瞒致命险情（`+8..+12`）；在边界生效后继续死缠烂打试探（`+10..+12`）；刻意嘲讽其痛处或强拆私信（`+10..+12`）；连续无视撤退警告导致无谓重伤（`+6..+10`）；故意友伤或反复把同伴推入危险陷阱刷分（`+12`）。
- **典型回落与修复**：
  - **自然冷却（无负罪感）**：存档内每活跃经过 7 个游戏日自动回落 `12` 点至 `0`，或在触发 `rel.rule.conflict_cooling_window` 后平复表层火气；
  - **显式诚实修复**：通过 `rel.rule.repair_honest_apology_and_action` 等规则，在坦诚承认问题并完成具体兑现后大幅下降（`-15..-25` 分两段结算）；
  - **严格禁止**：**塞礼物、刷日常寒暄均无法抹平 `>= 40` 的实质性 `frustration`**。
- **可观察行为分档（带滞回阈值）**：
  - `calm_baseline`（进入 `0` / 退出 `0`）：气氛松弛自然，无未解心结。
  - `mild_friction`（进入 `25` / 退出 `18`）：语气略干脆一拍，直接点出不同意见，但不翻旧账、不冷嘲热讽。
  - `strained_boundary`（进入 `50` / 退出 `40`）：收起玩笑与私用习惯（艾莉娅合上地图袋、艾姆柏拉下护目镜只谈公事、莉拉恢复客套敬语），明确提出“咱俩先各自静一静，或者把这事摊开说清楚”。
  - `estrangement_threshold`（进入 `72` / 退出 `58`）：触发 `estranged`（疏离冷场）阶段；仍保持基本合作底线或允许留在营地冷静，绝不卡死主线或私吞玩家物品，须经显式修复流程步入 `reconciled`。

---

## 三、九大关系阶段、滞回阈值与合法迁移图（`rel.stage.*`）

### 1. 状态机合法迁移图（严格对齐 `common.schema.json#/$defs/RelStageName`）

```mermaid
stateDiagram-v2
    [*] --> stranger
    stranger --> acquaintance: 初次协作 / 完成或跳过序章招募

    acquaintance --> field_partner: 踏勘磨合达标
    acquaintance --> estranged: 严重失信或越界 (frust>=72 / trust<=15)

    field_partner --> trusted_confidant: 深交实证达标
    field_partner --> acquaintance: 触发滞回下限回落
    field_partner --> estranged: 严重裂痕

    trusted_confidant --> lifelong_friend: 完整挚友终局 (无视 romance_enabled)
    trusted_confidant --> mutual_interest: 仅 romance_enabled=true + 双向自愿 + 无拒绝边界
    trusted_confidant --> field_partner: 触发滞回下限回落
    trusted_confidant --> estranged: 严重裂痕

    lifelong_friend --> mutual_interest: 仅 romance_enabled=true + 双向自愿 + 无拒绝边界
    lifelong_friend --> trusted_confidant: 触发滞回下限回落
    lifelong_friend --> estranged: 极端背叛裂痕

    mutual_interest --> committed_partner: 成年人双向确认 (romance_enabled=true)
    mutual_interest --> trusted_confidant: 婉拒 / 关闭 romance_enabled (零惩罚)
    mutual_interest --> lifelong_friend: 婉拒但挚友值已满 / 关闭 romance_enabled (零惩罚)
    mutual_interest --> estranged: 严重越界或伤害

    committed_partner --> lifelong_friend: 温和分手或关闭 romance_enabled (零惩罚保留挚友)
    committed_partner --> trusted_confidant: 分开冷静但维持尊重 (零惩罚)
    committed_partner --> estranged: 严重信任破裂

    estranged --> reconciled: 冷静期 + 诚实沟通 + 具体行动修复 (frust<=38 && trust>=32)

    reconciled --> field_partner: 日常稳步重建
    reconciled --> trusted_confidant: 深度修复并重获安心
    reconciled --> lifelong_friend: 挚友底色稳固回归
    reconciled --> mutual_interest: 仅双方显式重新互选且 romance_enabled=true
    reconciled --> estranged: 再次背弃修复承诺
```

### 2. 九阶段滞回门槛与机械等价总表

> **滞回防抖原理（Hysteresis）**：任何阶段升级的**进入门槛（Enter）**都比回落的**退出门槛（Exit）**严格 **8 至 13 分**。例如，玩家与艾莉娅在 `trust=55, safety=50` 升入 `trusted_confidant` 后，哪怕因为一次意见不合让 `trust` 掉到 `51`、`frustration` 升到 `32`，她依然稳稳停留在 `trusted_confidant` 里跟你平等磨合，**绝不会**突然退回 `field_partner` 变得生疏客气；只有跌破退出滞回线（`trust<=45` 或 `safety<=40` 或 `frustration>=48`）才会向下迁移。

| 阶段 ID (`stage_name`) | 中文阶段名 | 准入条件 (`entry_predicates`) | 滞回退出条件 (`exit_hysteresis_predicates`) | 合法下一阶段 (`allowed_next_stages`) | 友谊机械等价 |
|---|---|---|---|---|:---:|
| `rel.stage.stranger` (`stranger`) | 初逢陌生 | 尚未招募或首次接触前（`familiarity<=14 && trust<=24`） | 招募或初识互动后（`familiarity>=12` 或 `trust>=20`） | `acquaintance` | `true` |
| `rel.stage.acquaintance` (`acquaintance`) | 初识同行 | 已接触/招募（`trust>=16 && familiarity>=10 && frustration<=45`） | 严重破裂时仅转 `estranged`（`frustration>=72 \|\| trust<=15`）；永不退回 `stranger` | `field_partner`, `estranged` | `true` |
| `rel.stage.field_partner` (`field_partner`) | 外勤搭档 | `alive && trust>=35 && familiarity>=28 && respect>=32 && frustration<=35` | `trust<=27 \|\| respect<=24 \|\| frustration>=55` | `trusted_confidant`, `acquaintance`, `estranged` | `true` |
| `rel.stage.trusted_confidant` (`trusted_confidant`) | 深交知己 | `alive && trust>=55 && familiarity>=45 && respect>=50 && safety>=50 && frustration<=25`（对齐 `@romance-designer` `uncertain_signal` 基线） | `trust<=45 \|\| safety<=40 \|\| frustration>=48` | `lifelong_friend`, `mutual_interest`, `field_partner`, `estranged` | `true` |
| `rel.stage.lifelong_friend` (`lifelong_friend`) | 终身挚友 | `alive && trust>=78 && familiarity>=68 && respect>=74 && safety>=72 && frustration<=20`（**无论 `romance_enabled` 真假均可 100% 抵达**） | `trust<=65 \|\| safety<=60 \|\| frustration>=55` | `mutual_interest`, `trusted_confidant`, `estranged` | `true` |
| `rel.stage.mutual_interest` (`mutual_interest`) | 双向有意 | `alive && romance_enabled==true && trust>=58 && affection>=55 && safety>=52 && respect>=50 && frustration<=20` + 实证成长门控（`flag.rom.<c>.evidence_bond_earned`）+ `romance_state_is(mutual_interest)` + 无 `rom.boundary.no_pressure` 与个人拒恋边界 | `romance_enabled==false \|\| boundary_active(no_pressure) \|\| trust<=46 \|\| safety<=42 \|\| frustration>=48` | `committed_partner`, `trusted_confidant`, `lifelong_friend`, `estranged` | `true` |
| `rel.stage.committed_partner` (`committed_partner`) | 笃定伴侣 | `alive && romance_enabled==true && trust>=78 && affection>=75 && safety>=72 && respect>=74 && frustration<=20` + `romance_state_is(committed_romance \| reconciled_romance)` + 无拒恋边界 | `romance_enabled==false \|\| romance_state_is(separated \| disabled_by_player \| refused_enduring_friendship) \|\| trust<=64 \|\| frustration>=55` | `lifelong_friend`, `trusted_confidant`, `estranged` | `true` |
| `rel.stage.estranged` (`estranged`) | 疏离冷场 | `alive && (frustration>=72 \|\| trust<=15)`（已相识后触发） | 不可凭送礼退出；必须满足修复条件 `frustration<=38 && trust>=32 && safety>=28` 进入 `reconciled` | `reconciled` | `true` |
| `rel.stage.reconciled` (`reconciled`) | 坦诚修复 | 从 `estranged` 经冷静与显式行动修复后进入（`alive && frustration<=38 && trust>=32 && safety>=28`） | 若再次严重失信（`frustration>=65 \|\| trust<=20`）回落 `estranged`；稳步同行则平滑回升至对应亲密度阶段 | `field_partner`, `trusted_confidant`, `lifelong_friend`, `mutual_interest`, `estranged` | `true` |

### 3. 各阶段可观察的行为变化（从站位、道具到沉默质感）

- **`stranger` / `acquaintance`（初逢与初识）**：
  - **营地距离**：保持 2.5–3 格礼貌半身位；行进时不主动打探你的私事；技术问答简洁可靠。
  - **道具小动作**：艾莉娅站在木桌另一侧按住图角；艾姆柏下意识侧身护住装有灰炉镇旧通告的工具囊角；莉拉端正戴着折尖紫帽，发现自己烫了两只杯子会用客套圆过去。
- **`field_partner`（外勤搭档）**：
  - **协作与默契**：主动分工补位（你出木桩她出绳、递六号扳手、先问你今天的节奏）；解锁第一批可选日常昵称提议；开始自然接住 1–2 分钟的舒适沉默。
  - **争执风格**：敢就事论事直接反驳你的草率路线，但一旦被实证说服会立刻痛快认账。
- **`trusted_confidant`（深交知己）**：
  - **卸下防御外壳**：敢在你面前暴露真实盲点与狼狈（艾莉娅允许你翻开她的红叉折角、艾姆柏不遮手背烫疤并摘下护目镜直视、莉拉摘下帽子坦白忘记肉桂茶滋味的恐惧）。
  - **营地习惯**：直接坐在你同一侧长凳、把炒南瓜籽/烤栗子/热苹果大麦茶顺手推到你掌边；能与你共享长达数十分钟的纯粹静默。
- **`lifelong_friend`（终身挚友 · 完整终局）**：
  - **情感与机械双满额**：与 `committed_partner` 拥有完全相同的剧情完整度、终局纪念物等阶、营地协作深度与后背托付感，零次等提示、零暧昧压力。
  - **标志表现**：艾莉娅在全新空白母图与你共落双星罗盘徽记；艾姆柏把共治铜钥另一半系在你手里、随时允许你拍停她；莉拉送出金星线锁边的细羽蕨叶星边书签，把普通日常写进星图收不走的小抄本。
- **`mutual_interest` / `committed_partner`（可选成年浪漫 · 严格 `pair_private`）**：
  - **唯一区别在情感质地而非特权**：不给额外属性加成、不锁额外配方或战斗优势；表达为私密独处时更柔和的停顿、征求同意后的轻触（捏袖口暗号、掌心放温栗子、靠肩喝完一壶茶）与绝不控制彼此自由的成年人笃定。
  - **硬隐私锁**：若场上有其他同伴在侧，浪漫亲密动作与措辞自动收束为自然平常的搭档互动，除非玩家通过 `flag.rom.<c>.disclosed_to_party` 主动公开。
- **`estranged` / `reconciled`（疏离与修复）**：
  - **`estranged` 不恶毒、不惩罚进度**：同伴不会辱骂玩家、不会恶意抢装备或卡死世界主线，只是把关系退回最低限度的冷静礼貌（或留在营地各自透透气），同时清晰诚实地说明心结所在。
  - **`reconciled` 带着真实记忆前行**：修复不是“一键清零假装没发生过”。同伴会自然记得那次摩擦教会了双方哪条边界，语气里反而多出一份经过考验后的踏实与郑重。

---

## 四、防刷机制、冲突冷却与显式修复规则（`rel.rule.*`）

### 1. 防刷三道铁闸（杜绝“百个烤土豆速通终身挚友/恋人”）

1. **赠礼边际递减与非交易锁（`rel.rule.gift_diminishing_returns`）**：
   - 任何单日窗口内，向同一同伴连续赠送偏好小物（如炒南瓜籽、烤栗子、肉桂麦茶料）：
     - 第 1 次：`affection +2..+3`（或 `familiarity +2`），触发 1800–3600 秒冷却；
     - 第 2 次：收益减半（`+1`）；
     - 第 3 次及以上：**收益强制为 `0`**，同伴会温和笑着拦住你（如艾莉娅：“包里塞不下第三袋瓜子了，留着自己赶路吃吧”；艾姆柏：“再塞栗子我工具囊扣子要崩了，心意领啦”；莉拉：“茶罐满得盖不上盖了，留着改天一起煮吧”），绝不生气、也不给刷分。
   - **硬铁律**：`gift_loops_guarantee_affection: false`；**赠礼永远不能直接增加 `trust` 或 `respect`，也永远不能绕过 `frustration >= 40` 的修复门槛，更不能用来跳过恋爱同意门控**。
2. **每日单轴上限、行为多样性与反自伤刷救援守卫（`rel.rule.daily_axis_cap_and_diversity`）**：
   - 每条轴受 `daily_gain_cap`（12–18/日）硬封顶，单日重复刷同一种低成本交互（如反复点赞、反复开关跟队）在第 2 次后归零。
   - 升入 `trusted_confidant`、`lifelong_friend`、`mutual_interest` 及写入 `flag.rom.<c>.evidence_bond_earned`，必须同时覆盖至少 **3 类不同真实经历标签**（如：`field_cooperation` 共同踏勘 + `honest_friction_or_boundary` 诚实商议/守界 + `quiet_or_care` 静默共处/日常照看），彻底杜绝单一动作机械刷级。
   - **救援防自伤/友伤刷分守卫（对齐 `@mortality-designer` #34）**：在 Adventure 模式下，合法拉起遭敌怪或正当险情击倒的同伴可获有界增幅（`trust +5, safety +6`，3600 秒冷却）；但若击倒伤害来源包含玩家友伤（`friendly_fire`）或玩家故意破坏脚下方块/投放岩浆造成的自导险情，救援增幅强制为 **`0`**，若短期重复发生反而直接增加 `frustration +12` 并扣减 `safety -8`。
3. **健康休整、静音与拒绝零惩罚（`rel.rule.afk_break_non_punitive`）**：
   - 玩家离开游戏多日、把同伴切换回营地（`at_camp`）、专心盖房挖矿、开启全局静音（`muted: true`）、拒绝远行邀约、拒绝纪念仪式或中途关闭恋爱开关，一律触发 **`delta_rel: 0`**（无任何轴扣分，无 `frustration` 上升）。

### 2. 冲突冷静窗与双段式显式修复（Explicit Trust & Frustration Repair）

成年人之间有了裂痕，绝不能靠“送五个礼物”抹平，也不能因为一次失误就被判永久死刑。系统提供四条清晰的修复规则：

| 规则 ID | 适用情形 | 双段修复机制 | 不可替代性说明 |
|---|---|---|---|
| `rel.rule.conflict_cooling_window` | 发生争执、玩家拒绝激进方案或轻度摩擦（`frustration >= 25`） | 自动开启至少 1 个游戏日（或 1200 秒）的无催促冷静窗；期间不追问、不反复提醒任务，允许各自干活；表层火气自然回落 | 避免吵完立刻连弹选项把小事激化成大裂痕 |
| `rel.rule.repair_honest_apology_and_action` | 失信、口无遮拦或伤及感情（`frustration >= 40` 或 `estranged`） | **第一段（开口认账）**：选择具体、不找借口的诚实对话（`frustration -12`, 写待兑现承诺标记 `flag.rel.<c>.repair_pledge_open`）；<br>**第二段（行动兑现）**：在后续旅途中真正完成一件对应承诺（如稳妥同行、守约撤退、补足漏项），结算 `frustration -15, trust +8, safety +6` 并清除承诺标记 | 光嘴上说“抱歉”只能止血降温；只有言行一致才能把 `trust` 真正赚回来 |
| `rel.rule.repair_after_reckless_endangerment` | 无视危险提醒、把同伴拖入严重险境或导致重伤/击倒后 | 先在安全营地休整不急赶路，并在下一次低危协作中提前商定撤退线且实际履约，逐步恢复 `safety +8, trust +6, frustration -12` | 精准修复身体与行动安全感，呼应三位同伴各自的安全底线 |
| `rel.rule.repair_boundary_respect_recovery` | 不慎触碰隐私、强催进度或越过情感边界后 | 一旦对方重申边界，玩家连续经过冷静期且**零次再度试探**，系统自动在后续平静互动中结算 `respect +6, safety +6, frustration -10` | 证明“真正的尊重体现在之后不再越线” |

---

## 五、两两关系史、三人组动态、摩擦、笑话与可选称呼（`rel.pair.*`）

> [!NOTE]
> **反脸谱铁律**：艾莉娅、艾姆柏与莉拉三人**绝不是**“谨慎派 vs 机械狂 vs 魔法书呆子”的廉价铁三角。三人都遵循星图协会《验物三律》，对已核验的配方、红石回路与陌生模组现象给出完全一致的事实结论；她们的化学反应来自具体手艺习惯、不同的人生伤疤与彼此真心服气的尊重。
>
> **隐私铁律**：以下全部 `rel.pair.*` 历史、摩擦与内部笑话的 `witness_scope` 均为 `party_present`（`shareable_in_group_banter: true`），**绝不混入任何与玩家一对一发生的 `pair_private` 告白、亲密暗号或未公开秘密**。

### 1. 艾莉娅 × 艾姆柏（`rel.pair.aria_ember`）
- **共同过往**：大断层后第 72 年秋雨季，两人在折光台东翼补给廊第一次打照面——艾姆柏拎着刚修好的灰炉镇防风提灯找外勤队搭车，艾莉娅正为东境滑坡路图核对车轴负重。起初艾莉娅嫌艾姆柏画草图不标比例尺，艾姆柏嫌艾莉娅连一颗木钉都要算三遍余量；直到半路一辆商队运盐车在泥坡断轴，艾姆柏三刻钟车出备用硬木卡榫，艾莉娅冒雨踩出高坡绕行线把整支车队带出泥潭，两人才在避雨棚分啃一块烤焦的麦饼时真正互相服了气。
- **健康摩擦点**：
  1. **工程与退路优先级**：在矿道或水患点（呼应 `quest.aria.sq13_side_ember_drainage_bet`），艾姆柏倾向先架高效率排水泵把场地腾干，艾莉娅坚持先挖宽半格防滑退路再动机器；两人争起来语速飞快，但一旦合体做成“防滑明沟 + 带止回阀排水泵”，双方都会痛快承认对方赢了一半。
  2. **互相抓包“嘴硬硬撑”**：艾姆柏熬夜焊铜片烫红手背不肯说，艾莉娅连走两天雨路把干粮让给别人自己啃冷饼——两人最容易在“你先歇十分钟别撑着”这件事上互相顶嘴，最后往往以艾莉娅默默把热炖肉放她手边、艾姆柏顺手替她加固地图挎包皮带扣收场。
- **共享内部笑话（严格公开/同队可见）**：
  - **“比例尺参考物”追债**：艾姆柏某次借看艾莉娅的旧草图，一眼抓包角落里的迷你歪头狼，此后每回自己图纸边上溅了机油点，都一本正经宣称“那不是油渍，是比例尺参考点”。
  - **“六号扳手占座法”**：艾莉娅铺地图爱拿黄铜罗盘压四角，艾姆柏常顺手把六号扳手往地图空角一压当镇纸，美其名曰“双保险防风系统”。
  - **营地美食暗战**：两人暗中维护一份口头打分榜——艾莉娅坚定拥护渡口南瓜籽烤麦饼，艾姆柏死守糖炒栗子与甘草炖梨，每次路过村口都要拉你当“唯一公正的评委”。
- **四阶段看法演变**：
  1. `initial_sparring`（初识磨合）：互相欣赏真本事，却总在节奏快慢上斗嘴，各自守着父亲与灰炉镇的心事不轻易亮底。
  2. `joint_proof`（`flag.aria.sq13_done` 或 `flag.world.ch03_breath_taken`）：亲眼见识对方绝不拿普通人安全赌效率的底线后，发现两人在“不让无知者替自己兜底”上彻底同频。
  3. `post_reckoning`（`flag.aria.corin_truth_faced` 且 `flag.ember.conduit_load_shed`）：两人都放下了“必须靠自己扛下一切”的旧盔甲，营地里话反倒更少更松弛，一盏稳焰提灯配一张摊平的新图就能安静坐半晚。
  4. `grieving_survivor`（若一方 `permanently_dead` 且幸存方目击/获知）：若艾姆柏先走，艾莉娅会在每次离营前多擦一遍提灯玻璃，把地图角压石放得极轻；若艾莉娅先走，艾姆柏从此每画一张新图纸，第一笔永远先标逃生坡和比例尺，却绝不替逝者编造未完的私话。

### 2. 艾莉娅 × 莉拉（`rel.pair.aria_lyra`）
- **共同过往**：三人里最先建立“安静分寸感”的一对。三年前莉拉刚拿到编外星图学者徽章，跟着外勤队核对东境风化界碑。艾莉娅最初对那本“脚还没踩进泥地就自己渗字”的自书星图本能存疑，当场在草图上把星图给的坐标全标成虚线；莉拉不但没恼，反而笑着说“按验物第一律，您画虚线才合章程”。那天傍晚两人在冷雨亭下各自擦干净靴泥、一句话没说喝完一壶微苦热茶，从此认下了这位“绝不越界追问彼此旧事”的安静同伴。
- **健康摩擦点**：
  1. **“写清楚风险” vs “先替人封住险路”**：遇到高危遗迹或未验异象时，艾莉娅的本能是先竖警示桩、劝普通人绕行；莉拉则倾向把观测边界与成因全部摊开在阳光下，相信信息透明比封锁更诚实。两人曾在公开报告措辞上争得极认真，却从未贬低过对方的出发点。
  2. **泥土直觉 vs 文献推演（呼应 `quest.lyra.sq13_side_aria_route_wager`）**：两人拿半块盐砖打赌草甸石槽究竟是旧官道还是排水沟，挖开三格后莉拉痛快认输，从此更敬重艾莉娅一脚踩出虚土的荒野直觉；而艾莉娅在遇到古碑冷僻缩写时，也会毫不犹豫把拓纸推给莉拉。
- **共享内部笑话（严格公开/同队可见）**：
  - **“十三格罗盘现行犯”**：艾莉娅某次凑近看莉拉的草纸，发现她迷糊时又把方位圆画成了十三格再划掉，此后只要见莉拉打哈欠，就面不改色地递过自己的十二格黄铜罗盘：“借你标准件，省得等会儿多划一条线。”
  - **折光台档案室冷吐槽联盟**：两人对档案翼繁文缛节的厌烦高度同步——艾莉娅说“那帮人靴底一辈子没沾过泥”，莉拉慢半拍接一句“所以他们把锁掉进井里还能夸井水深”。
  - **“虚线与空白页”**：晴夜看云时（呼应 `quest.aria.sq14_side_lyra_unnamed_star_margin`），艾莉娅笑称莉拉的压叶夹里早晚要被自己偷偷塞进一片干艾草叶，莉拉则回敬说那片细羽蕨叶已经帮艾莉娅压平过三次卷边图了。
- **四阶段看法演变**：
  1. `polite_empirical_distance`（初识试探）：互相客气、恪守《验物三律》，艾莉娅警惕自书星图，莉拉默默把星图反扣以免冒犯艾莉娅的红叉旧图。
  2. `salt_brick_respect`（`flag.lyra.sq13_done` 或 `flag.aria.sq14_done`）：打完半块盐砖赌、共同为看不见的星画下诚实虚线后，确认彼此同样珍惜“不知道就直说”的诚实。
  3. `archivum_solidarity`（`flag.aria.refused_archivum_censorship` 且 `flag.world.sealer_purge_exposed`）：双双看清缄星院的封存逻辑后，形成了无需多言的硬骨头默契——谁也不拿“善意”替活人锁门。
  4. `grieving_survivor`（若一方 `permanently_dead` 且幸存方目击/获知）：若莉拉先走，艾莉娅**严格尊重 `strict_no_posthumous_leak`**，绝不翻检合拢的自书星图，只在雨夜烧水时默默多留一块干柴；若艾莉娅先走，莉拉收起打赌赢来的半块盐砖放进压叶夹底，此后进陌生山谷前必定先拿木杖敲实每一步退路。

### 3. 艾姆柏 × 莉拉（`rel.pair.ember_lyra`）
- **共同过往**：完全打破“科技瞧不起魔法”的刻板套路。两年前艾姆柏初到折光台修补老旧水泵，看见莉拉左手托着淡青微光的星晶校准旧铜碑，第一反应不是嫌弃“神神叨叨”，而是眼睛一亮蹲过去问：“你手里那块发光小方块，频率稳不稳？能不能拿来当免润滑减震基准？”莉拉当时正因记忆空白发闷，被这个满身煤灰味、眼里全是活泛兴致的年轻工程师逗得真心笑出了声。当晚艾姆柏分了她半袋热栗子，莉拉教她认懂了旧纬纪耐热阀门的缩写字头。
- **健康摩擦点**：
  1. **“先拆开看个明白” vs “先摸清边界再上手”**：面对陌生的漂流层遗物或模组造物，艾姆柏常手痒想先拧开外壳看看齿比，莉拉则会轻声按住扳手提醒先测输入输出边界，免得触发残存共振；反过来，当莉拉在书本理想参数里打转时（呼应 `quest.lyra.sq14_side_ember_thermal_sketch`），艾姆柏会笑着把带真实铁锈公差的铜垫片拍在桌上帮她落地。
  2. **烟火直球 vs 学者绕弯**：艾姆柏习惯有话直吼、心里藏不住事，偶尔会急得想摇醒躲在礼貌客套背后的莉拉；但真看到莉拉指尖发冷时，她又会立刻放轻嗓门，把热乎乎的烤栗子塞进莉拉手里不追问一句。
- **共享内部笑话（严格公开/同队可见）**：
  - **“茶壶童谣”改造计划**：艾姆柏听见莉拉走神时把《数十三颗星》哼成“替人把忘了的茶壶数”，第二天真顺手把营地旧铜壶的哨片修成了清亮不刺耳的木笛音，郑重宣告：“这下全营地都没法忘熄炉火了。”
  - **“星晶夜灯与防眩护目镜”**：艾姆柏总拿自己那副青绿微光护目镜和莉拉的青蓝星晶比色温，认真评判“你这方块偏冷，读久了费眼睛，回头我给你焊个黄铜柔光罩”，莉拉则笑着展示自己的折纸灯罩：“比你的黄铜轻三两，还不用拧螺丝。”
  - **固定补给暗号**：艾姆柏修完机件忘了吃饭时，莉拉必定安静推过来两颗剥好的烤栗子；莉拉熬夜写注脚忘了盖毯子时，艾姆柏必定顺手把防风提灯调成暖暗档搁在风口挡风。
- **四阶段看法演变**：
  1. `curious_cross_craft`（初识互奇）：一冷一热，因把星晶视作精密传动语言而一拍即合，但在“留白还是拆解”上常有轻快辩论。
  2. `tolerance_bridge`（`flag.lyra.sq14_done` 或 `flag.world.ch03_vent_bypass_opened`）：在冬季减压阀与热脉实测中把古文献与铁匠真实公差严丝合缝地拧在一起，确立跨领域硬核信任。
  3. `grounded_warmth`（`flag.ember.conduit_load_shed` 且 `flag.lyra.ch06_completed`）：艾姆柏不再靠透支自己当救星，莉拉不再靠典当今天换旧史；两人成了彼此在营地最踏实的烟火锚点——一个管火候，一个管热茶。
  4. `grieving_survivor`（若一方 `permanently_dead` 且幸存方目击/获知）：若莉拉先走，艾姆柏绝不拆解她的星图或打听生前未说之秘，只是把营地铜壶的哨片擦得极亮、在炉边永远多留一只烫热的铁皮杯；若艾姆柏先走，莉拉会在雨夜把星晶调成近似防风提灯的暖黄暗光，在《普通日子小抄本》里用炭墨记下她教过的那句“先装停机闸，再点火”。

### 4. 三人同营整体化学反应（`rel.pair.trio_dynamics`）
- **日常分工与呼吸感**：当三人齐聚营地或同行时，不会互相抢话筒（由 `@party-designer` 确定性本地选人 + 单次批处理闲聊控制预算），而是形成极自然的营地节奏——艾莉娅理路图与盐包、艾姆柏修提灯与灶台通风、莉拉烫茶杯与压普通树叶。**三人都能陪你安安静静坐二十分钟不说话。**
- **三向分歧时的健康机制**：遇到重大抉择（如世界主线 Ch.7 汇算议事）或日常路线分歧，绝不演成“二打一拉帮结派”或“机械 vs 魔法 vs 谨慎”的固定站队——例如面对旧锚风险，艾莉娅可能和莉拉一起要求公开真相，面对急行军，艾姆柏反而可能和艾莉娅一样坚持先保矿工/商队撤退通道；最终拍板权永远明明白白交还给玩家。
- **三人共有传统**：
  - **“雨夜三件套”**：炒南瓜籽（艾莉娅）、糖炒栗子（艾姆柏）、肉桂大麦茶（莉拉），谁先回营谁先架壶，绝不记账谁多干了活。
  - **《荒野奇观歪名录》**：三人轮流在公用草纸背面给沙盒里离谱地形和古怪模组机器写一句冷面评语，互不改对方的字，笑完照旧干活。
- **残缺阵容的氛围迁移**：系统完整覆盖全部 8 种存活子集（`trio` / `aria_ember` / `aria_lyra` / `ember_lyra` / `aria` / `ember` / `lyra` / `solo`）；每失去一人，剩余组合不会假装无事发生，也不把营地变成永恒哭丧场，而是保留克制的小习惯余韵，把纪念与继续生活的步调交给玩家。

### 5. 可选且靠经历赢得的称呼系统（`rel.rule.nickname_opt_in_consent`）

- **硬性身份原则**：严禁预设玩家姓名、性别或浪漫取向；**默认始终使用自然、平等的第二人称“你”**。
- **解锁与双向确认规则**：
  1. 仅在对应同伴达到 `field_partner`（日常轻称呼）或 `trusted_confidant` / `lifelong_friend`（深交专属称呼）且当前存档确实发生过对应实证经历后，由同伴在安静营地场景中**温和询问一次**（`opt-in`）。
  2. 玩家可随时选择“就叫‘你’挺好”“用这个称呼”或“换回‘你’”，**拒绝或日后改回零失落、零好感扣减、零二次纠缠**。
  3. 严禁出现油腻宠溺称呼、性别限定词或把玩家矮化成下属/救世主神明的称谓。

| 同伴 | 解锁阶段与实证前提 | 可选自然中文称呼（玩家自愿启用） | 同伴间自然演进的称呼（`party_present`） |
|---|---|---|---|
| **艾莉娅** | `field_partner`+（共同完成至少 1 次实测或 Ch.1） / `lifelong_friend`+ | `搭档`（外勤平级称呼）、`绘友`（共绘新图后）、`老步子`（共同走过长途雨路后的冷幽默称呼）、`你`（随时可切回默认） | 叫艾姆柏：`艾姆柏` -> 熟后偶称 `工坊掌柜`（打趣时）；叫莉拉：`莉拉` -> 熟后偶称 `星图先生`（冷幽默时） |
| **艾姆柏** | `field_partner`+（共同修好一件器物或 Ch.1） / `lifelong_friend`+ | `铁搭档`（爽朗平级）、`掌闸的`（完成 Ch.4 停机闸后，意为“敢替我按停机闸的人”）、`伙计`（矿镇亲近自然口语）、`你` | 叫艾莉娅：`艾莉娅` -> 熟后偶称 `总绘师`（促狭起哄时）；叫莉拉：`莉拉` -> 熟后偶称 `茶壶学者`（听完童谣嘴瓢后） |
| **莉拉** | `field_partner`+（共饮大麦茶或 Ch.1） / `lifelong_friend`+ | `同行者`（温和平等）、`茶友`（常在营地分茶后）、`留白搭档`（Ch.6/Ch.8 后，仅在玩家点头后启用）、`你` | 叫艾莉娅：`艾莉娅`（始终清亮自然，偶加一句 `校准绘师` 温和打趣）；叫艾姆柏：`艾姆柏`（偶称 `停机闸师傅`） |

---

## 六、实证驱动且可逆的性格成长标记（Personality Growth Markers）

成长不是“升到 60 级自动换台词包”，而是**必须绑定当前存档真实发生的事件（`evidence_backed: true`），且在关系严重受损时能够真实、有据可依地暂时回撤（`reversible: true`）**。

| 规则 ID | 对应同伴 | 实证激活前提（当前 `save_id` 真实事件） | 激活后的可观察性格演进 | 可逆回撤触发与诚实表现（绝不抹杀历史） |
|---|---|---|---|---|
| `rel.rule.growth_aria_open_map` | `char.aria` | `flag.aria.ch04_honest_map_agreed` 或 `flag.aria.ch04_refusal_resolved` 或 `flag.aria.ch04_interruption_recovered`，且 `trust>=50 && safety>=45 && frustration<=35` | 艾莉娅不再以“专业评估”悄悄替你折起险路：主动把高危近路与稳妥绕路并排标实，把自己的担心直接说出口而非用章程压人 | 若后续多次食言导致 `frustration>=60` 或 `trust<=30`，触发 `rel.rule.growth_evidence_reversal_guard`：她会老实说出“上次你答应遇滑坡就撤却硬冲，我这回不得不把绳桩和险情盯紧些”，暂时收紧保守防卫；修复信任后自然重开 |
| `rel.rule.growth_ember_stop_lever_first` | `char.ember` | `flag.ember.ch04_resolved` 且 `respect>=50 && trust>=48 && frustration<=35` | 艾姆柏面对新机关与红线测试时，第一反应从“先试一把看行不行”演变为“先装顺手能拍停的泄压闸再试小料”，并学会把重活与疲惫坦然分担给你 | 若后续长期被推着冒进或信任跌破 `trust<=30` / `frustration>=60`，她会退回“算了别拖累你、我自己一个人硬扛”的旧倔劲；经坦诚沟通与共同停手休整后自然恢复 |
| `rel.rule.growth_lyra_ask_directly` | `char.lyra` | `flag.lyra.promised_no_secret_queries` 且 `flag.lyra.ch04_resolved` 且 `safety>=50 && trust>=50 && frustration<=35` | 莉拉遇事不再退回第三人称学者礼貌壳、也不再背地逼自书星图补空白，而是合上星图直接开口问你的真实想法与步调 | 若玩家强拆他人私信或反复嘲弄其失忆导致 `safety<=30` / `frustration>=60`，她会礼貌但明显地退回公事距离、重新扣紧星图自我保护；待边界重新稳固与修复后回归直率 |
| `rel.rule.growth_evidence_reversal_guard` | 三人通用 | 任一已激活成长标记的同伴出现 `frustration>=60` 或 `trust<=30` 或 `safety<=28` | 清除对应活跃成长态标志（`flag.rel.<c>.growth_active`），同时**保留历史实证记录**并写入 `flag.rel.<c>.growth_reverted_by_strain` | **绝不编造或清空过去**：台词层坦诚引用当前存档里导致警戒回潮的具体事件，而非回滚成“好像第四章从未发生过” |

---

## 七、见证范围、隐私防火墙与生者哀思细则

### 1. 隐私防火墙（`rel.rule.privacy_wall_pair_vs_banter`）
与 `@party-designer` 及 `@romance-designer` 联动的四级隔离闸门：
1. **写时定性**：一切 `rom.scene.*`、私密脆弱自白（如莉拉 Ch.3 忘记肉桂茶滋味、艾莉娅 Ch.8 恋人坐标、艾姆柏 Ch.8 炉火约定）在写入 `record_memory` 时强制标记 `scope: "pair_private"`、`shareable_in_group_banter: false`、`requires_explicit_disclosure: true`、`excluded_companions: [<另外两人>]`。
2. **读时硬滤**：构建任何两人或三人共享闲聊（`batched_group_llm` 或离线 `dlg.multi.*`）上下文前，本地过滤器必须先丢弃一切 `shareable_in_group_banter != true` 的记忆，除非当前存档存在显式公开标志 `flag.rom.<c>.disclosed_to_party == true`。
3. **无假设吃醋**：即使玩家同时与多位同伴拥有深厚挚友羁绊，或经明确同意建立开放成年关系（`flag.rom.<c>.agreement_open_bond`），其他同伴的 `frustration` **永不自动上升**，亦不触发刻板吃醋台词。

### 2. 活人目击者与缺席信息隔离
- **同队亲历（`party_present`）**：在场活着的同伴自动获得该事件的 `witnessed` 记忆，可即时调整对应轴值并在后续营地聊起。
- **营地留守（`at_camp`）或仅靠书信（`correspondence_only`）**：缺席同伴不会神奇知晓野外发生的事；只有玩家回到营地亲口提及、出示物证，或经由拾缝商队信使/共鸣晶石正式告知（写入对应 `flag` 或 `witnessed`），其看法阶段与对话才会跟进更新。

### 3. 永眠后的冻结、生者哀思与拒礼无罪（`rel.rule.grief_shift_living_witness`）
严格对齐 `@mortality-designer`（#34）与 Wave 2 亡者边界：
1. **亡者永久冻结与绝对静默**：当任一同伴进入 `permanently_dead`，其七条关系轴、阶段与成长标记立即永久冻结，不再接受任何 `delta_rel` 或 `set_rel_stage`，亦永不发出任何新鲜台词或气泡。
2. **绝不泄露亡者隐私**：亡者生前的 `pair_private` 告白、边界记录与 `strict_no_posthumous_leak` 秘密（特别是 `world.secret.lyra_thirteenth_observer` 与 `world.secret.atlas_blindspot_failsafe`）永久封存，绝不通过纪念碑、遗物日记或幸存同伴的猜测被抖露出来。
3. **幸存目击者的克制变化**：仅当幸存同伴存活（`alive == true`）且在当前存档已直接目击或经由玩家/可信转述正式获知（满足 `flag.mort.<fallen>.witnessed_by_<survivor> == true`）时，才会激活对应 `rel.pair.*` 的 `grieving_survivor` 阶段与短期哀思基调（`safety` 暂时承受震荡但不惩罚玩家、`frustration` 保持 `0` 增幅），且绝不阻断其他幸存者的个人线或世界主线。
4. **拒绝纪念仪式零惩罚**：玩家有权随时选择沉默、把遗物收入 `prop.memorial_keepsake_case` 或彻底跳过纪念仪式（写入 `flag.mort.<fallen>.ritual_opted_out == true`，`opt_out_guilt_free: true`），所有幸存同伴均给予完全尊重，**`frustration +0`、`trust +0`、`affection +0`**。

---

## 八、完整端到端演算范例（Worked Examples）

### 范例 1：艾莉娅（`char.aria`）从初识到深交、防刷拦截、滞回防抖与第四章双段修复

假设当前存档 `save_id: "save_river_01"`，`difficulty: "adventure"`，`romance_enabled: false`（验证纯友谊完整体验）：

1. **T0 · 序章收束招募艾莉娅**：
   - 初始基线（取自 `character_profile.json`）：`{trust: 22, familiarity: 15, affection: 12, respect: 28, safety: 24, curiosity: 35, frustration: 4}`；当前阶段 `acquaintance`。
2. **T1 · 玩家尝试连续塞 4 份炒南瓜籽刷好感（触发 `rel.rule.gift_diminishing_returns`）**：
   - 第 1 份：`affection +2 -> 14`，`familiarity +2 -> 17`，写入冷却 `cd:gift:char.aria`（3600s）；`trust` 与 `respect` **保持 `22 / 28` 不变**。
   - 第 2 份（冷却后同日内）：边际递减 50%，`affection +1 -> 15`。
   - 第 3、4 份：命中 `diminishing_returns_after_count: 2`，**全部返回 `delta: 0`**；艾莉娅笑着婉拒：“挎包侧袋真塞不下第三包了，留着路上自己吃吧。”
3. **T2 · 真实多样性互动进入 `field_partner` 并解锁昵称询问**：
   - 经 Ch.1 步距复测（`field_cooperation`）、`sq05` 实测未验配方（`honest_friction_or_boundary`）、`sq11` 雨夜听雨静默（`quiet_or_care`），数日后七轴达 `{trust: 38, familiarity: 31, affection: 26, respect: 39, safety: 37, curiosity: 44, frustration: 2}`。
   - 满足 `rel.stage.field_partner` 进入条件（`trust>=35, fam>=28, resp>=32, frust<=35`），阶段升为 `field_partner`；随后某次营地安静时触发 `rel.rule.nickname_opt_in_consent`，玩家选择继续使用默认“你”——**零扣分，艾莉娅自然点头**。
4. **T3 · 临界滞回防抖验证（`rel.rule.stage_hysteresis_buffer`）**：
   - 进入 `trusted_confidant`（阈值 `trust>=55, fam>=45, resp>=50, safe>=50, frust<=25`）后，某次下矿玩家嫌麻烦没按约定补火把，触发小摩擦：`trust 56 -> 51`，`frustration 8 -> 20`。
   - 虽然 `trust=51 < 55`（低于进入线），但**仍远高于退出滞回线 `trust<=45` 与 `frustration>=48`**，阶段稳固保持在 `trusted_confidant`，绝不闪烁回退！
5. **T4 · 第四章信任裂痕与双段修复（`rel.rule.repair_honest_apology_and_action`）**：
   - 若玩家此前多次违约叠加摩擦，使 `frustration` 升至 `52`、`trust` 降至 `42`（跌破退出线并触发 `growth_evidence_reversal_guard`，艾莉娅暂时收紧控制欲并说明理由）。
   - 玩家先在冷静窗（`conflict_cooling_window`）后选择诚实对话承认疏忽（段一：`frustration 52 -> 40`，设置 `flag.rel.aria.repair_pledge_open`），随后在 `ch04_alt_return` 遵守退路约定一起稳妥完成踏勘（段二：`frustration 40 -> 25`, `trust 42 -> 50`, `safety 44 -> 50`），`growth_aria_open_map` 自然恢复激活。
6. **T5 · 抵达完整挚友终局（`lifelong_friend`）**：
   - 即使 `romance_enabled: false` 全程关闭，Ch.8 完成后七轴达 `{trust: 84, familiarity: 74, affection: 68, respect: 82, safety: 79, curiosity: 48, frustration: 0}`，顺利进入 `rel.stage.lifelong_friend`，领取同等阶纪念物与称号，零降级感。

### 范例 2：艾姆柏私密告白隔离 + 中途关闭 `romance_enabled` 无损回归

1. 玩家在开启浪漫的存档中与艾姆柏进入 `committed_partner`（`trust: 82, affection: 79, safety: 76, respect: 78, frustration: 4`），其 Ch.8 告白记录严格带有 `scope: "pair_private"`、`shareable_in_group_banter: false`、`excluded_companions: ["char.aria", "char.lyra"]`。
2. 当晚三人营地群聊触发 `rel.pair.trio_dynamics` 闲聊：`rel.rule.privacy_wall_pair_vs_banter` 在构建提示词前彻底剥离上述 `pair_private` 记忆；艾莉娅与莉拉只聊共同经历的灰炉镇降载与今晚的烤栗子，**0 句越界窥探或泄露恋情**。
3. 随后玩家在设置中将 `romance_enabled` 设为 `false`（`disabled_by_player`）：`committed_partner` 的 `exit_hysteresis_predicates` 命中 `romance_enabled == false`，本地状态机无缝将其转入 `lifelong_friend`（因 `trust>=78, respect>=74, safety>=72`），**所有七轴数值保持不变、奖励保留、入队槽位保留、零愧疚台词**。

---

## 九、Wave 4 下游表现层建议挂钩表（提案清单）

> 依据 `DEC-006`，`relationships.json` 中不写入未注册的 Wave 4 `anim.*` / `audio.*` / `dlg.*` 引用以保持 `strict_refs=True` 零报错；下表供 Wave 4 各总监注册并回绑。

| 下游角色 | 建议注册 ID（提案） | 触发关联（`rel.*`） | 表现与约束摘要 |
|---|---|---|---|
| `@dialogue-designer` | `dlg.multi.pair_aria_ember_wolf_scale` | `rel.pair.aria_ember` (`joint_proof`+) | 艾姆柏拿机油点自称“比例尺参考点”打趣艾莉娅（`party_present`, 禁私密信息） |
| `@dialogue-designer` | `dlg.multi.pair_aria_lyra_thirteen_compass` | `rel.pair.aria_lyra` (`salt_brick_respect`+) | 艾莉娅递十二格罗盘防莉拉打哈欠画成十三格（`party_present`） |
| `@dialogue-designer` | `dlg.multi.pair_ember_lyra_kettle_lullaby` | `rel.pair.ember_lyra` (`tolerance_bridge`+) | 艾姆柏修好铜壶哨片呼应莉拉把童谣哼成“茶壶”（`party_present`） |
| `@dialogue-designer` | `dlg.multi.trio_rain_three_treats` | `rel.pair.trio_dynamics` (`camp_rhythm`+) | 雨夜瓜子 + 栗子 + 肉桂大麦茶三件套轻闲聊，紧接可选沉默节拍 |
| `@dynamic-narrative` | `dyn.mem.rel_growth_aria_open_fold` / `ember_red_lever` / `lyra_facedown_atlas` | `rel.rule.growth_*` | 实证回调三位同伴在当前存档中真实的成长动作（可逆、绝不虚构过去） |
| `@animation-director` | `anim.shared.gift_decline_gentle` | `rel.rule.gift_diminishing_returns` | 温和摆手笑着把多余礼物推回、不失礼不冷脸（可复用 `PLAYER_SLIM`） |
| `@animation-director` | `anim.shared.sit_quiet_companion` | `rel.axis.safety` (`unguarded_rest`+) | 营地并肩静坐微晃靴尖/缓慢添柴，适配长时间零台词陪伴 |
| `@audio-director` | `audio.sfx.rel_stage_hearth_chime` | `rel.stage.{field_partner,trusted_confidant,lifelong_friend}` | 极轻克制的暖木/铜弦单音提示，严格服从全局静音开关，绝不浮夸弹窗轰炸 |
| `@audio-director` | `audio.sfx.rel_boundary_soft_close` | `rel.rule.conflict_cooling_window` / `nickname_opt_in_consent` | 柔和收束的木扣轻响，表达尊重边界与平静退让 |
