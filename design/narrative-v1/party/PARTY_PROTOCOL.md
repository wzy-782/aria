# 星图小队协议、换班编队与群聊架构圣经（`PARTY_PROTOCOL.md`）

- **文档版本**：`1.0.0`（对应 `narrative-v1`）
- **主责角色**：`@party-designer`
- **适用目录**：`design/narrative-v1/party/`
- **配对机器数据**：[party_protocol.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/party/party_protocol.json)
- **核心 ID 域**：`party.unlock.*`（4 条）、`party.rule.*`（14 条）、`party.scene.*`（10 条），共 **28 条唯一记录**
- **上位规范与跨波次依赖**：[CANON.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/CANON.md)、[DECISIONS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/DECISIONS.md)、[party_protocol.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/party_protocol.schema.json)、[common.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/common.schema.json)、[id_manifest.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/id_manifest.json)、[runtime_mapping.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/runtime_mapping.md)

> **设计声明（Honesty & Scope Boundary）**：本圣经与配对 JSON 为 `narrative-v1` 的系统设计与剧本交付物，所有调用预算与状态机规则均为**确定性架构约束与离线可验证模型**，不声称已经完成 NeoForge 1.21.1 实机寻路或云端延迟实测。现有仓库代码（`AriaWorldData.java`、`InitiativeGate`、`schemas.py` 等）仅作只读契约映射参考。

---

## 一、总纲与五条不可违背的铁律

在数百小时的方块沙盒游玩里，三位成年同伴——**艾莉娅（`char.aria`）**、**艾姆柏（`char.ember`）**、**莉拉（`char.lyra`）**——绝不该沦为堵在门口的三尊木桩、一开口就三倍烧钱的复读机，或者背地里互泄隐私的八卦喇叭。整套小队协议围绕五条铁律建立：

1. **渐进式扩容与零强迫同行**：从序章后的 **1 名现役同伴**起步，让玩家先从容熟悉第一位同行者，再于中期自然解锁第 2、第 3 个随行编制；任何时候都可以带 **0 / 1 / 2 / 3** 名存活同伴出门，把暂不随行的同伴留在营地过她们自己的生活，**零惩罚、零酸话、零愧疚感**。
2. **一问一答、绝不默认三倍推理**：面对普通玩家提问，由**本地确定性发言人选择器**选出 **1 位**存活且在场的同伴回答（`max_llm_calls_per_turn <= 1`）；群聊拌嘴使用**单次打包请求（`batched_group_llm`）**；移动、编队、营地作息、战斗回避、倒地计时与静默保护全部 **100% 本地零推理（`local_zero_cost`、`zero_per_tick_inference: true`）**。
3. **一套共享世界状态，三本独立目击记忆**：同一存档（`save_id`）内的天气、地形、事件共享于 `WorldSnapshot`，但**谁在场谁记得，缺席者必须经由可信途径才知情**。任何 `pair_private`（私密告白/边界/独处交谈）、`companion_private`、`player_only`、`author_only` 事实与未目击事件，在构造群聊上下文之前即被确定性过滤器剔除，**绝不渗入公共闲聊**。
4. **沉默优先与危险立即让位**：长段舒适的沉默是一等体验；战斗、地形致命险境、倒地救援永远以最高优先级立刻静默并取消一切闲聊与在途云端回复；静音模式（`muted` / `silent_mode`）与离线模式（`offline_mode`）下全程可凭预置中文台词与日志顺畅通关。
5. **亡者永久静默与全 8 存活子集完备**：一旦同伴在冒险/极限难度进入 `permanently_dead`，其通信频段立刻永久静默（`0` 新鲜台词、`0` LLM 调用），严守莉拉 `strict_no_posthumous_leak` 隐私底线；所有规则、任务交接与营地逻辑完整覆盖从 `trio` 到 `solo`（`[]` 零存活）的全部 **8 种存活同伴子集**。

---

## 二、渐进式小队解锁、无缝换班与营地独立作息

### 1. 渐进式解锁阶梯（`0 -> 1 -> 2 -> 3`，对应 `party.unlock.*`）

小队随行上限同时受**已解锁编制 `unlocked_cap`** 与**当前存活且已招募同伴数 `living_recruited_count`** 约束，实际生效上限恒为：
$$\text{EffectiveActiveCap} = \min(\text{unlocked\_cap},\; \text{living\_recruited\_count})$$
同时系统**允许玩家主动少带人**（例如已解锁 3 人位，仍可只带 1 人或独自出门）。

| 阶段 ID | `active_follower_cap` | 优先级 | 解锁谓词（双轨：主线触发 **或** 纯沙盒自然里程碑，不绑死主线） | 未上场存活同伴去向 | 零存活（`[]`）降级策略 |
|---|---:|---|---|---|---|
| `party.unlock.slot0_solo_baseline` | `0` | `P0` | 开局未选伴、`flag.pro.partner_solo_deferred == true`，或 `survivor_count == 0`（`flag.mort.all_companions_fallen`） | 序章暂缓时三人均在 `correspondence_only`；若全员阵亡则仅留便携信标与纪念匣 | 切换为 `solo_journal_fallback`（`0` LLM 调用），六步实体物证链与 `quest.world.ending.solo_cartographer` 全程可通关 |
| `party.unlock.slot1_initial_partner` | `1` | `P0` | `any(flag.pro.completed == true, flag.pro.skipped == true)` 且至少 `1` 位同伴存活并招募 | 其余 `2` 位存活同伴处于 `correspondence_only`，于各自外勤区段寄送简短非催促平安信与线索补充 | 若首位同伴阵亡而其余二人存活，玩家可通过共鸣晶石（`prop.resonance_crystal`）联系尚存同伴接续，或保持独行 |
| `party.unlock.slot2_camp_rotation` | `2` | `P0` | `any(quest_state(quest.world.ch02_red_ink_valley, completed), quest_state(quest.world.ch03_cinderhearth_tremor, completed), flag(flag.party.second_companion_met, true), all(stat_gte(player, days_elapsed, 10), stat_gte(player, survivor_count, 2)))` | 解锁**营地名册（`at_camp`）**与无缝换班；未出行的第 3 人仍在 `correspondence_only` 或 `at_camp` 独立作息 | 若存活降至 `1` 人则上限自动收缩为 `1`；降至 `0` 人自动回落 `slot0_solo_baseline`，绝不软锁或复活亡者 |
| `party.unlock.slot3_full_trio` | `3` | `P1` | `any(quest_state(quest.world.ch04_sealer_audit, completed), flag(flag.party.all_three_converged, true), all(stat_gte(player, days_elapsed, 24), stat_gte(player, survivor_count, 3)))` | 支持 0 / 1 / 2 / 3 任意组合随行；留守营地者按各自作息独立活动 | 动态收缩为 `min(3, survivor_count)`；任何一人或多人永久阵亡后，余者自动适配对应双人/单人/独行协议 |

> **为什么设置“主线 OR 纯沙盒天数”双轨解锁？**  
> 遵守 `BRIEF.md` 与 `WORLD_SPINE_BIBLE.md` 的沙盒自由原则：如果玩家完成序章后先种了二十天小麦、造了一座大农场再想起找其余同伴，双轨解锁确保只需通过共鸣晶石或商队会面即可自然开启 2 人与 3 人小队，不被强迫先打完世界第 2–4 章。

---

### 2. 无缝换班与任务中途切换（`party.rule.mid_quest_swap_continuity`）

玩家可以在以下三种安全情境下随时切换现役随行者（`active_follower <-> at_camp`）：
1. **营地当面交接**：在营地防风提灯（`prop.camp_lantern`）、篝火或玩家重生床半径 `16` 格内直接对同伴或营地名册牌切换；
2. **野外安全区晶石换班**：在非战斗、非致命险境区域使用星图协会共鸣联络晶石（`prop.resonance_crystal`）预约交班（离队者给出简短自然告辞后就近返营，接班者在安全视线外合理入场，绝不凭空砸进岩浆或悬崖边）；
3. **小队名册面板（键盘/轮盘均可操作）**：直接勾选当前出战组合（`0..EffectiveActiveCap` 人）。

#### 中途换班五项状态完整性保证（对齐 Suite 2 `s2_mid_quest_swap`）
1. **任务归属存档而非单一实体**：所有 `quest_states`、已到达的 `checkpoints`（`save_safe_on_reload: true`）、已发现文献（`discovered_docs`）、背包物证（`item_tags`）与 `claimed_rewards`（幂等奖励账本）**100% 绑定 `save_id` 与玩家**，绝不因中途把艾莉娅换成艾姆柏而丢失检查点、重置目标或重复发奖。
2. **世界主线无缝承接**：如在 `quest.world.ch02_red_ink_valley` 中途将 `char.aria` 换为 `char.ember`，已测量的空响读数与检查点原地保留，艾姆柏上岗后仅读取 `world_public` 与已交接的 `party_present` 任务简报（不会神奇得知她没目击过的私密对话），继续完成剩余目标。
3. **个人线体面暂挂与续接**：若玩家在某位同伴的个人章推进途中把该同伴换回营地，该个人章自动停靠在最近的 `save_safe_on_reload` 检查点并转入轻量待续状态（`postponed` / `paused_ready`），**0 信任扣减、0 烦躁增长、0 怨言台词**；下次把她重新编入小队即可原位续接；若该同伴在冒险/极限难度永久阵亡，则立即交由 Wave 2 定义的 `cast_replacements`（零泄密）收束。
4. **倒地防作弊锁（对齐 `@mortality-designer` #34）**：当任意同伴处于 `downed`（冒险难度 30 秒 / 600 tick 救援窗口）或当前 `in_combat == true` 时，**禁止通过名册换班将其“传送回营地”来逃避合法救援或战斗风险**。系统给出清晰本地提示：「现在周围不安全 / 同伴正在等待救援，暂时无法交接换班。」
5. **休养与阵亡自动腾位**：在休闲难度（`casual`）进入 `recovering_at_camp` 的同伴会自动释放一个现役槽位，玩家可顺畅换另一位存活同伴同行或独自继续，休养完毕后自由召回；进入 `permanently_dead` 的同伴立刻从现役与营地名册永久移出，仅在纪念记录中保留非活体条目。

---

### 3. 召回集结、营地名册与独立营地作息（`party.rule.regrouping_and_camp_roster`）

#### A. 集结与重聚阶梯（与 `@combat-behavior-designer` #31 精确同步）
- **常规紧跟与自然重聚距离**（严格对齐 `surv.profile.*`）：
  - **艾莉娅（`char.aria`）**：常规重聚半径 `14` 格（偏爱保持退路视线与高处视野）；
  - **艾姆柏（`char.ember`）**：常规重聚半径 `18` 格（检查矿脉/红石或补位包抄时允许略远前探，随即回撤）；
  - **莉拉（`char.lyra`）**：常规重聚半径 `16` 格（保持中后段清晰视野，避免挤占前排）。
- **显式指令召回**：玩家通过快捷指令、对话或轮盘发出明确 `FOLLOW` 意图（遵守 `ActionAllowlist.java` 的 `requires_explicit_player_intent: true`）或轻响便携信标哨声时，所有 `active_follower` 在非致命阻挡下立即向玩家安全落脚点集结。
- **技术故障兜底移交**：当同行同伴落后超过 `28` 格、连续振荡卡死超过阈值、或穿越传送门（主世界/下界/末地）到达不安全落点时，小队协议立即把控制权移交 `@combat-behavior-designer` 的 `surv.recovery.*`（如 `surv.recovery.pathfinding_failure`、`surv.recovery.portal_transit_safety`、`surv.recovery.void_pathing_rescue`）执行安全着陆回传（半径 `3` 格内实心非危险方块），**绝不造成非玩家风险的不公死亡**。

#### B. 营地锚点与未出战同伴的独立作息（`local_zero_cost` · 严守只读方块铁律）
留守营地（`at_camp` / `recovering_at_camp`）的存活同伴自动绑定在玩家指定的**营地防风提灯（`prop.camp_lantern`）、篝火、重生床或便携信标周边 `16` 格安全半径**内，严格按本地时间与天气轮换独立作息——**绝不杵在原地死盯玩家，也绝不破坏、放置玩家方块或擅动玩家箱子里的任何物品**：

| 同伴 | 晴朗白天营地作息 | 雨天 / 雷暴棚下作息 | 傍晚与夜间营地作息 | 使用的注册道具（对齐 `CANON.md`） |
|---|---|---|---|---|
| **艾莉娅（`char.aria`）** | 在桌面/矮石边核对罗盘偏角、给羊皮草图重打蜂蜡、检查营地周边退路与水文排水沟 | 退入屋檐/避雨棚把潮湿草图摊在离火堆两步处慢烘、剥炒南瓜籽、静看雨帘 | 整理皮质地图挎包、磨蓝黑防水墨、烧一壶野艾草茶，睡前按协会礼数码齐干柴与两块火石 | `prop.aria_field_map`, `prop.aria_map_satchel`, `prop.aria_brass_compass`, `prop.camp_lantern` |
| **艾姆柏（`char.ember`）** | 拆洗防风提灯铜丝网、给附近木门轴（只做视觉动作不改方块状态）模拟点油、核对工具囊里的扳手与垫片 | 缩在屋檐下拿炭笔在废纸角画折叠小推车草图、检查靴底皮缝与护目镜石英镀层 | 在炭火余温边慢烘裂口糖炒栗子、替众人修补提灯提柄与皮带扣，火旺时安静烤暖手背 | `prop.ember_lantern`, `prop.ember_goggles`, `prop.ember_tool_pouch`, `prop.ember_wrench_kit` |
| **莉拉（`char.lyra`）** | 在石阶或木凳上摊开**普通空白压叶夹**（绝非自书星图）压银桦叶与蕨叶、静看附近动物与云层 | 压低宽檐深紫尖顶帽替笔记挡潮、拿针线补斗篷下摆脱线的金星线、烫热旧铁皮茶杯泡肉桂大麦茶 | 把掌心青蓝星晶立方调至柔和暖青微光（若玩家就寝则彻底收起以免晃眼）、安静观星或手写日常小抄 | `prop.lyra_pointed_hat`, `prop.lyra_self_writing_atlas`, `prop.lyra_star_crystal`, `prop.camp_lantern` |

---

## 三、空间编队与防堵路规范（Formation Spacing & Anti-Blocking）

Minecraft 原版随从最让人烦躁的体验，永远是“挖矿时挡准星、开门时卡门口、爬梯子把人挤摔死、下矿井把玩家推进岩浆”。本协议由以下两条本地零推理规则彻底根治：
- `party.rule.formation_open_and_flanks`（开阔地与战斗侧翼交接）
- `party.rule.formation_tight_spaces_and_player_yield`（窄道、门洞、梯子、水域/船只与玩家绝对优先让位）

### 1. 开阔地错位阵型（1 / 2 / 3 人动态跟随，严禁挡住玩家视线与前向移动矢量）

所有跟随目标点均以**玩家面向矢量 $\vec{f}$ 的后半球（$110^\circ\text{–}250^\circ$）**为锚点动态旋转，确保任何同行者都不站在玩家正前方准星扇区内：

```text
  [开阔地 3 人错位扇形阵]                     [宽 <= 2 格矿道 / 窄桥单列纵队]

            ^ 玩家朝向 (f)                                ^ 玩家朝向 (f)
            |                                           # | #
        [ 玩家 P ]   <-- 前方 2.0m 绝对净空锥            # P #  <-- 玩家绝对优先通道
       /    |     \                                     # . #  (间距 2.0 格)
    3.0m   4.2m   3.4m                                  # A #  1号位 (2.0m)
    /       |       \                                   # . #  (间距 2.0 格)
 [艾莉娅]   |     [艾姆柏]                               # E #  2号位 (4.0m)
 (左后测绘) |     (右后提灯)                             # . #  (间距 2.0 格)
         [莉拉]                                         # L #  3号位 (6.0m)
        (后中/外翼)                                      # | #
  * 同伴间距 >= 2.2 格，零互相挤压                         * 零实体推挤，绝不把玩家顶下悬崖/岩浆
```

- **1 人随行**：玩家左后或右后 $135^\circ$ 方位，距离 **`2.8–3.5` 格**。
- **2 人随行**：不对称八字错位（左后 `3.0` 格 + 右后 `3.5` 格），两位同伴之间保持 **`>= 2.2` 格**净距。
- **3 人随行**：三点错落扇形——艾莉娅左后 `3.0` 格（高视野看退路）、艾姆柏右后 `3.4` 格（左手提灯柔光恰好斜照侧翼不晃眼）、莉拉正后偏外 `4.2` 格（居中看全局）；缺编时由在场者按序补入前两个槽位。
- **战斗侧翼即时交接**：一旦 `in_combat == true`，开阔地编队立即让位于 `@combat-behavior-designer` 的 `surv.profile.{aria,ember,lyra}` 战术站位（艾姆柏偏前近中距、艾莉娅侧翼掩护与退路守望、莉拉中后距规避与预警），避免编队寻路与战斗 AI 打架拉扯。

### 2. 特殊地形、门洞、梯子、水域与防堵路细则

| 场景类别 | 触发几何条件 | 确定性本地处理规则（`local_zero_cost`） | 防堵路 / 安全保证 |
|---|---|---|---|
| **玩家优先让位锥（Player-Priority Yield）** | 同伴进入玩家前向 `2.0` 格准星锥，或与玩家正在交互的工作台/箱子/熔炉/床/门相距 `< 1.5` 格 | 同伴立即向垂直于玩家移动方向的侧后方退让 `1.5` 格，并在玩家持续朝其行走超过 `0.4s`（8 ticks）时临时关闭实体碰撞推挤 | 彻底杜绝堵箱子、挡挖矿准星、卡住玩家睡觉或开门 |
| **门洞与窄门口（Doorways）** | 检测到门方块、活板门或 `1×2` / `2×2` 建筑开口 | 门洞半径 `1.5` 格设为“不可驻留区（No-Park Zone）”：同伴要么干脆穿门后在门内 `2.5` 格散开，要么停在门外 `2.0` 格侧边等候，绝不站在门槛正中发呆 | 玩家进出小屋、关门防怪永不被队友卡住 |
| **梯子与垂直竖井（Ladders & Shafts）** | 检测到可攀爬梯子/藤蔓列 | **单梯单人队列**：同一竖直梯列同时只允许 `1` 名实体（玩家优先，其次 `1` 名同伴）攀爬；其余同伴在井口/井底外 `1.5` 格安全平台上排队，等前人离开井口再上 | 绝不在梯子上碰撞把玩家挤落摔死 |
| **狭窄矿道与悬崖独木桥（Narrow Mines / Bridges）** | 左右实心墙或悬崖跌落距 `<= 2` 格 | 自动把扇形阵折叠为**单列错步纵队**（依次落后 `2.0` / `4.0` / `6.0` 格）；靠近熔岩、深谷边沿时自动强制向实心内侧靠边 `0.3` 格并禁止超车 | 防止多同伴并排卡死、实体挤压窒息或把玩家推入熔岩 |
| **涉水、过河与船只（Water & Boats）** | 玩家涉水、游泳或登船 | 浅水/短河（`<= 24` 格）同伴保持浮水跟游，与玩家维持 `2.5` 格侧后距不压船头；若玩家驾驶原版双人船且副座空闲，允许至多 `1` 名最近同伴在玩家未锁座时顺路同乘，**绝不抢舵、绝不撞卡船体**；其余同伴或在深水跨越超过 `24` 格无岸落脚时，待玩家登岸后自动在安全岸边 `3` 格内重聚 | 防止同伴在海洋中无限耗氧溺亡或挤翻船只 |
| **营地私谈礼貌退让（Opt-In Private Yield）** | 玩家主动发起 1 对 1 私密交谈 | 见第四节 4：非参与同伴自然退至 `8–12` 格外的篝火/工凳处做各自营地作息 | 物理空间与信息记忆双重隔离 |

```text
  [门洞 1.5m 不可驻留区]                [营地自愿 1 对 1 私谈空间礼让]

      屋内                                  主篝火区 (艾姆柏修提灯 / 莉拉压叶)
   +---  ---+                                  [E]   (火)   [L]
   |   .    |  <- 穿过后停于 >=2.5m                  |
   |  [门]  |  <- 禁止任何同伴驻停                  |  8~12 格自然空间礼让
   +---  ---+                                      |  (不偷听、无酸意、零嫉妒)
     /    \                                        v
   [A]    [E] <- 门外 >=2.0m 侧边让开       [ 玩家 P ] <-> [ 艾莉娅 A ]  (篝火外十步)
                                            witness_scope = pair_private
```

---

## 四、群聊架构、发言人选择、防打断与隐私安全上下文构建器

### 1. 本地确定性发言人选择策略（`party.rule.speaker_selection_routine`）

当玩家在有 1–3 名同伴随行时提出**普通问题**（例如「这玩意儿怎么合成？」「前面峡谷还能过吗？」「今晚就在这儿扎营吧？」），**严禁把同一问题同时发给 3 个模型做三倍推理**。本地运行时在发起任何推理（或检索离线台词）之前，按以下 **6 级确定性漏斗**在 `0 ms` 级本地逻辑内选出**严格唯一的 `1` 位发言人**：

#### 步骤 0：存活与在场硬过滤（Eligibility Hard Filter）
先构造候选集 `Eligible`：仅保留同时满足以下条件的同伴：
- `companion_state != "permanently_dead"`（**死人绝对不可被选中**）
- `companion_state not in ("downed", "recovering_at_camp", "unrecruited", "departed")`
- 位于同一维度且距玩家 `<= 24` 格（若为远距晶石明确点名通话，允许 `correspondence_only` / `at_camp` 在显式点名通道内响应，但绝不自动混入现场默认回答）
- 若 `Eligible == []`（零存活或独行）：直接终止选择，返回 `speaker = null`、`mode = "solo_journal_fallback"`、`llm_calls = 0`（见 `party.rule.zero_survivor_solo_protocol`）。

#### 步骤 1–6：唯一发言人确定性顺位（`speaker_selection_priority`）
1. **`explicit_name_or_mention`（显式点名优先）**：玩家输入包含某位在场同伴的名字或已批准的 opt-in 昵称（如「艾姆柏，这齿轮……」「莉拉你看这块碑」）。命中即锁定该同伴。
2. **`direct_gaze_or_proximity_interaction`（准星注视或右键直连）**：玩家正右键交互某位同伴，或准星在 `5` 格内明确对准某位在场同伴。
3. **`active_personal_quest_lead`（当前激活个人线主责）**：若玩家正处于某位在场同伴的活跃个人章节或支线现场，优先由该任务主责同伴承接上下文。
4. **`domain_lens_match_on_tie`（议题视角平手切分——仅作切分，绝非知识垄断！）**：
   - 铁律：三位同伴对已验证的配方、原版/模组事实结论**完全一致**（任何一人被点名都能准确回答技术问题）。
   - 仅当玩家未点名、未注视特定同伴且无活跃个人任务时，按视角契合度做轻量切分：
     - 地形/退路/路线规划/水文/补给风险 -> 偏向 **艾莉娅（`char.aria`）**
     - 机械/红石/动力效率/工具维修/炉温工时 -> 偏向 **艾姆柏（`char.ember`）**
     - 铭文/古籍/星象/未知漂流层异常溯源/文献互校 -> 偏向 **莉拉（`char.lyra`）**
5. **`recent_conversational_partner_within_90s`（90 秒内对话连贯性）**：若玩家在过去 `90` 秒内刚与某位在场同伴聊过且本句属于自然追问，延续该发言人，避免聊天像乒乓球一样乱切人。
6. **`designated_active_lead_or_roster_order`（默认带队者与防垄断轮转）**：
   - 若以上皆平手，优先选择玩家指定的 `active_companion`（对应 `scenario_runner.py::handle_ordinary_question` 默认逻辑）；
   - 对于连续多轮无指向的闲聊式提问，在 `Eligible` 存活名册内使用轻量轮转权重，防止单人垄断全部存在感。

---

### 2. 单次打包群聊拌嘴与防打断轮次锁（`batched_banter_single_call` & `anti_interruption_turn_taking`）

#### A. 单次打包共享闲聊（`party.rule.batched_banter_single_call`）
当 `>= 2` 名存活同伴同场、处于非战斗与非静音状态、且共享闲聊冷却就绪（默认 `180,000 ms` = 3 分钟，给长段安静留足空间）时，系统可触发一次简短的 2–3 人共享闲聊：
- **离线模式 / 必填场景**：直接使用本协议与 Wave 4 预置的简体中文 `offline_lines`（`0` LLM 调用）。
- **可选云端润色模式**：严格发起 **1 次 `batched_group_llm` 请求**，以结构化数组 `batched_lines[]`（上限 2–3 句短轮次，头顶气泡每句严格 `<= 48` 字且无换行符，对齐 `AriaCompanionClientRenderer.java` 的 64 字硬渲染上限）一次性生成整段互答，再由本地客户端按 `1.8–2.6s` 自然错峰节拍依次播放。**严禁 2 路或 3 路并行调用模型。**

#### B. 全局防打断与优先权阶梯（1 = 最高，100 = 最低；与 `@combat-behavior-designer` #31 1:1 锁定）

| 优先段 | 规则来源 | 具体事件与行为 | 对话与云端请求处理 |
|---|---|---|---|
| **1–10** | `surv.recovery.*` / `mort.fault.*` | 引擎级故障保护（卡死回传、传送门落地保护、区块卸载、暂停冻结、高延迟保护） | 立即暂停一切语音/气泡播放；取消在途云端请求；不消耗冷却 |
| **11–25** | `surv.rule.combat_interrupt_banter`、`lethal_hazard_avoidance`、`health_retreat_hysteresis` | 进入战斗（`in_combat == true`）、苦力怕/熔岩/虚空预警、低血撤退 | **立即打断并静默一切群聊与闲聊**；发送 `CancellationRequest` 废弃未返云端包；仅保留极短本地确定性战术提示（`0` LLM 调用） |
| **26–40** | `surv.rule.downed_self_lockout`、`rescue_protect_player`、`rescue_stabilize_teammate` | 同伴倒地（`downed`）、玩家正在读条施救、存活同伴掩护/稳伤 | 屏蔽一切日常对话；倒地者禁止闲聊，施救过程零闲聊干扰 |
| **41–55** | `surv.rule.unreliable_terrain_step`、`regroup_to_owner` | 活跃战斗站位与脱队重聚 | 压低闲聊触发率，不发起云端群聊 |
| **56–70** | `surv.rule.explicit_command_resume` + `party.rule.anti_interruption_mute_and_cancel` | 玩家显式 `FOLLOW`/`STAY`、**静音开关（`muted` / `silent_mode`）**、取消/跳过键、打开背包/箱子/书本界面（`in_screen == true`） | 静音立即返回 `ReplyStatus.SILENT`（`0` LLM 调用）；`in_screen == true` 延迟非紧急闲聊，绝不在玩家看书或整理箱子时刷屏 |
| **71–85** | `party.rule.speaker_selection_routine`、`party.rule.formation_*` | 玩家主动提问（单一发言人）、主线/个人线关键对白、开阔地/窄道编队 | 抢占并温和终止任何正在排队的低优先级闲聊；**单发言人互斥锁**确保同一时刻绝无两人重音抢话 |
| **86–100** | `party.rule.batched_banter_single_call`、`party.rule.regrouping_and_camp_roster` | 营地独立作息、环境反应、共享群聊拌嘴、舒适沉默 | 严格受冷却门控（单句间隔 `>= 45s`，群聊间隔 `>= 180s`）；向以上一切更高优先级无条件让位 |

#### C. 慢模型、延迟回复与过期丢弃（对齐 `runtime_mapping.md` 与 Suite 6 `s6_slow_model_late_reply_discarded`）
- 每次可选云端调用均绑定 `(save_id, session_id, request_id, origin_scene_id)` 与默认 **`response_window_ms = 2500`**；
- 若云端耗时超过 `2500ms`，或返回前玩家已切场景、进入战斗、开启静音、发起新问题或取消，本地桥接层立即回退至对应**离线中文预置台词（`offline_authored_line`）**或体面沉默，并在迟到云端包抵达时凭 `request_id` / `origin_scene_id` **静默丢弃（`stale_reply_discarded: true`）**，保证零状态污染、零错乱接话。

---

### 3. 隐私安全共享上下文构建器（`party.rule.privacy_shared_context_filter` & `witness_propagation_credible_briefing`）

这是整套多人小队最关键的数据安全防线，直接对齐 `SQLiteMemoryStore`（`eng.p0.privacy_witness_filter`）、`@relationship-designer`（`rel.rule.privacy_wall_pair_vs_banter`）与 `@romance-designer`（#32）：

```mermaid
flowchart TD
    SNAP["共享世界状态 WorldSnapshot<br/>(save_id / 天气 / 时间 / 地形 / 公共任务目标)"] --> MERGE
    DB["SQLiteMemoryStore (按 save_id 严格隔离)<br/>所有 save_observed 记忆与秘密记录"] --> FILTER["本地确定性隐私与目击过滤器<br/>party.rule.privacy_shared_context_filter<br/>(0 LLM 调用 · 构包前强制执行)"]
    FILTER -->|"丢弃 scope in {pair_private, companion_private, player_only, author_only}<br/>丢弃 shareable_in_group_banter == false<br/>丢弃任一在场者不在 allowed_knowers 且未经显式告知的记忆<br/>丢弃亡者封存秘密 (strict_no_posthumous_leak)"| DROP["永久拦截 · 绝不进入共享 Prompt"]
    FILTER -->|"仅放行 world_public & 全员目击的 party_present<br/>或玩家显式解锁 flag.rom.<c>.disclosed_to_party"| MERGE["隐私安全共享上下文<br/>SharedSafeContext"]
    MERGE --> ROUTE{"本地路由决策"}
    ROUTE -->|"offline / muted / combat"| OFF["离线预置中文 / 静默 (0 LLM)"]
    ROUTE -->|"1人提问"| ONE["single_speaker_llm (<=1 Call)<br/>叠加该唯一发言人自己的私有目击"]
    ROUTE -->|"2-3人群聊"| BATCH["batched_group_llm (==1 Call)<br/>仅使用 SharedSafeContext，绝不读私密表"]
    ROUTE -->|"自愿 1 对 1 私谈"| PRIV["private_scene_llm (<=1 Call)<br/>隔离通道：仅玩家 + 目标同伴 pair_private"]
```

#### 五条确定性过滤铁律（构包前强制执行）
1. **私密作用域硬拦截**：凡 `witness_scope.scope` 属于 `pair_private`、`companion_private`、`player_only`、`author_only`，或 `shareable_in_group_banter == false` 的记录，**无条件禁止进入 `batched_group_llm` 上下文**。
2. **显式披露例外门控（对齐 `@romance-designer` #32 & `@relationship-designer` #35）**：浪漫告白、关系约定（含双方同意的开放成年人关系 `flag.rom.<c>.agreement_open_bond`）、拒绝与分手边界（`rom.boundary.*`）默认全数锁定 `pair_private`，**除非玩家主动触发显式告知事件将 `flag.rom.<c>.disclosed_to_party` 置为 `true`**，否则绝不在群聊中提及、暗示或打趣。
3. **目击交集原则（Witness Intersection）**：对 2–3 人共享群聊，只放行**所有当前参与发言者均在 `allowed_knowers` 中**的 `save_observed` 记忆。如果某件事是玩家和艾莉娅在矿洞里共同经历的，当时留在营地的艾姆柏不会凭空接茬说“上次我们在矿洞……”。
4. **缺席者的可信知情路径（`party.rule.witness_propagation_credible_briefing`）**：营地留守或书信同伴只能通过三种可信途径得知自己未亲历的事实：
   - **玩家亲口告知**：玩家在营地交谈或共鸣晶石中主动点击「把刚查到的事告诉她」；
   - **活体共证交班简报**：换班时由另一位在场存活同伴转述标记为 `party_present` 且 `shareable_in_group_banter: true` 的公共任务进展（绝不替人转述 `pair_private` 心事或个人秘密）；
   - **营地公共物证/图册**：玩家把公开文献（`world.doc.*`）或修正图页钉在营地测绘桌上。
   - **特别对齐 `@mortality-designer` (#36)**：若同伴 A 在野外阵亡而同伴 B 当时留在营地，B 不会瞬间心灵感应得知噩耗——须待玩家归营告知或共鸣静默确认后才置位 `flag.mort.<a>.witnessed_by_<b>` / 营地知情状态。
5. **亡者秘密零泄露与单档隔离**：绝不跨 `save_id` 读取其他存档的实测记忆；一旦莉拉永久阵亡，`world.secret.lyra_thirteenth_observer` 与 `world.secret.atlas_blindspot_failsafe` 永久隔离，绝不经由群聊、纪念碑或存活同伴的猜测泄密。

#### 隐私过滤完整演算示例（Worked Privacy Trace — 对齐 Suite 2 `s2_private_confession_privacy`）
- **前提状态**：3 人全员存活且同在营地（`active_follower`: `char.aria`, `char.ember`, `char.lyra`）。
  - 记忆 M1（`dyn.mem.aria_private_confession`）：`scope: "pair_private"`，`allowed_knowers: ["player", "char.aria"]`，`excluded_companions: ["char.ember", "char.lyra"]`，`shareable_in_group_banter: false`（“艾莉娅在营地独处时向你坦白了关于失踪父亲手稿的私密心事”）。
  - 记忆 M2（`dyn.mem.shared_bridge_repair`）：`scope: "party_present"`，`allowed_knowers: ["player", "char.aria", "char.ember", "char.lyra"]`，`shareable_in_group_banter: true`（“三人一起修好了裂谷吊桥的绞盘”）。
- **触发事件**：当晚三人在营火旁触发一次 `batched_group_llm` 共享闲聊。
- **过滤器执行**：
  - 检查 M1：`scope == "pair_private"` 且 `shareable_in_group_banter == false` -> **剥离至 `excluded_private_memories`**；
  - 检查 M2：`scope == "party_present"` 且 `shareable_in_group_banter == true` 且全员在 `allowed_knowers` -> **放入 `included_memories`**；
- **实际入参上下文**：仅含 M2 与当前天气/营地状态；M1 的文本与摘要**连一个字节都不会送入云端或离线群聊模板**；最终仅消耗 **1 次** `batched_group_llm` 调用（离线则 **0 次**）。

---

### 4. 自愿 1 对 1 私密交流协议（`party.rule.privacy_opt_in_private_exchange`）

即使在 3 人满编旅途中，玩家依然随时可以与任意一位存活同伴进行体面、无压力、不尴尬的 1 对 1 私下对话（涵括个人线心事、浪漫试探、边界确立、拒绝、分手或单纯安静散步）：
1. **显式自愿入口**：在营地、避雨棚或安全野外休息点，通过对话选项「走到火堆外十步聊聊」或右键交互发起；玩家也可随时拒绝同伴的私聊邀约（`0` 好感惩罚）。
2. **自然空间退让（无偷听、无酸意、无默认嫉妒）**：私聊开启时，其余 1–2 名在场同伴立即执行本地 `local_zero_cost` 礼让位移，从容退至 `8–12` 格外的营火、工作台或溪边继续各自独立作息（修提灯、压树叶、校罗盘），绝不偷听，也绝不弹出「你们背着我说什么呢？」之类的吃醋台词（直接呼应 `@romance-designer` 的 `jealousy_assumed: false` 与 `exclusivity_assumed: false`）。
3. **写回隔离与安全退场**：私聊内产生的全部新记忆强制标记 `scope: "pair_private"`、`shareable_in_group_banter: false`、`requires_explicit_disclosure: true`；私聊支持随时中途结束或选择沉默共处，结束后自然走回主营地，小队关系与队伍编制丝毫不受损。

---

### 5. 架构调用预算表与显式假设（`party.rule.call_budget_envelope`）

> **诚实边界声明（Non-Measured Architectural Bounds）**：下表是 `narrative-v1` 在代码与协议层强制执行的**确定性推理次数上限**，并非实机压测得到的延迟或帧率基准。

| 交互类别 | `cost_class` | 单次触发最大 LLM 调用 | 每 Tick LLM 调用 | 唤醒发言人数 | 上下文过滤边界 | 离线 / 静音 / 慢模型（`>2500ms`）兜底 |
|---|---|---:|---:|---|---|---|
| 移动、编队、让位、战斗 AI、倒地计时、营地作息、动画、音效 | `local_zero_cost` | **0** | **0** | 0 | 仅本地实体与方块状态 | 100% 本地运行，与后端网络完全无关 |
| 主线/个人线必填节点、纪念仪式、独行日志、静默节拍 | `offline_authored_only` | **0** | **0** | 0–3（预置文本） | 确定性谓词求值 | 完整预置简体中文 `offline_lines` |
| 普通玩家提问（1–3 名同伴同场） | `single_speaker_llm` | **1**（严禁 3 倍并发） | **0** | 严格 **1** 人（本地确定性选中） | 共享世界状态 + 该唯一发言人合法目击记忆 | 离线中文模板回复或诚实摘要；静音返回 `SILENT` |
| 2–3 人共享群聊拌嘴 | `batched_group_llm` | **1**（单次打包 `batched_lines[]`） | **0** | 2–3 人（合于 1 包） | **仅** `shareable_in_group_banter == true` 且全员目击事实 | 离线预置多轮中文或体面沉默 |
| 自愿 1 对 1 私密交流（告白/边界/私密心事） | `private_scene_llm` | **1** | **0** | 严格 **1** 人 | 隔离至玩家 + 目标同伴 `pair_private` / `companion_private` | 离线预置私密剧本 `offline_lines` |
| 陌生模组物品/配方实证核验（含只读工具回查） | `tool_assisted_llm` | **<= 2**（1 调度 + 只读工具 + 1 综合） | **0** | 严格 **1** 人 | `WorldSnapshot` + 只读 `AriaToolRegistry` / `McInsightMCP` | `honest_uncertainty_line`（坦诚未验，绝不编造配方） |

#### 两小时普通三人沙盒游玩调用量估算模型（显式前提假设）
- **前提假设（非实测值）**：3 人满编出战；游戏时长 `2` 小时（`144,000` ticks，按 `20 TPS`）；开启云端可选润色且未静音；遵循 `InitiativeGate` 冷却与沉默美学——玩家平均每 `8` 分钟主动发问 `1` 次（共 `15` 次，其中 `3` 次涉及陌生模组配方工具核验）、每 `15` 分钟触发 `1` 次共享群聊（共 `8` 次）、全程进行 `2` 次自愿 1 对 1 营地私聊、全程发生 `4` 次战斗打断与大量安静建造/挖矿。
- **架构上界核算**：
  - `144,000` ticks 移动/编队/战斗/营地作息 = **`0` 次调用**；
  - `12` 次普通提问 × `1` = **`12` 次**（若天真三倍推理则为 `36` 次，直接节省 `66.7%`）；
  - `3` 次工具核验提问 × `<= 2` = **`<= 6` 次**；
  - `8` 次三人共享拌嘴 × `1` = **`8` 次**（若三路并行则为 `24` 次，节省 `66.7%`）；
  - `2` 次 1 对 1 私聊 × `1` = **`2` 次**；
  - **2 小时三人全满编总上界：`<= 28` 次云端调用（静音或离线模式恒为 `0` 次）**。

---

### 6. 亡者永久静默守卫、零存活（`[]`）协议与全 8 存活子集矩阵

#### A. 亡者永久静默守卫（`party.rule.dead_companion_silence_guard`）
一旦同伴 `c` 进入 `permanently_dead`（写入 `flag.mort.<c>.permanently_dead = true`）：
1. 立即从 `Eligible` 发言候选集与小队编制永久移除；
2. 禁止生成任何新鲜语音、气泡、群聊插话、环境反应或云端推理（`allowed: false`, `blocked_reason: "speaker_permanently_dead"`, `llm_calls: 0`）；
3. 仅允许读取显式标注为**生前档案介质**（`prewritten_letter`、`memorial_inscription`、`recorded_archive`）的既有记录，且 UI 明确标明日期与档案属性，绝不冒充亡者实时发话；
4. 严格尊重 `strict_no_posthumous_leak`：亡者未在生前公开的 `pair_private` 告白与莉拉底牌秘密永久封存。

#### B. 全部 8 种存活同伴子集运行总表（1:1 对齐 `pos_suite2_party_subsets.json` 与 `world_chapters.json`）

| 存活子集 (`PartySubsetTag`) | 存活成员 | 最大随行上限 | 常规问答发言路由 | 共享群聊资格 | 营地独立作息 | 对应世界主线终局节点 |
|---|---|---:|---|---|---|---|
| `solo` (`[]`) | 无（0 存活或暂缓独行） | `0` | `speaker = null` -> `solo_journal_fallback`（`0` LLM） | 关闭（`0` LLM） | 仅营地防风提灯、便携信标与可选纪念匣（可无愧拒绝仪式） | `quest.world.ending.solo_cartographer` |
| `aria` | `char.aria` | `1` | 唯一候选 `char.aria`（`<= 1` call） | 关闭（单人走 1 对 1 对话） | 艾莉娅独守营火/测绘桌；若曾失去队友，静默预留火石不替代发声 | `quest.world.ending.aria_only` |
| `ember` | `char.ember` | `1` | 唯一候选 `char.ember`（`<= 1` call） | 关闭 | 艾姆柏修整工坊提灯；若曾失去队友，默默补好灯罩不强装喧闹 | `quest.world.ending.ember_only` |
| `lyra` | `char.lyra` | `1` | 唯一候选 `char.lyra`（`<= 1` call） | 关闭 | 莉拉压叶泡茶、静坐陪伴；绝不借自书星图补写亡者心声 | `quest.world.ending.lyra_only` |
| `aria_ember` | `char.aria`, `char.ember` | `2` | 6 级漏斗选 1 人（`<= 1` call） | 双人单次打包（`<= 1` call） | 未出战者留营各自作息；若莉拉已故，绝不翻动星图追查其身世 | `quest.world.ending.aria_ember` |
| `aria_lyra` | `char.aria`, `char.lyra` | `2` | 6 级漏斗选 1 人（`<= 1` call） | 双人单次打包（`<= 1` call） | 未出战者留营各自作息；若艾姆柏已故，代护防风灯玻璃不冒用呼号 | `quest.world.ending.aria_lyra` |
| `ember_lyra` | `char.ember`, `char.lyra` | `2` | 6 级漏斗选 1 人（`<= 1` call） | 双人单次打包（`<= 1` call） | 未出战者留营各自作息；若艾莉娅已故，沿袭白石退路标而不替她续图 | `quest.world.ending.ember_lyra` |
| `trio` | `char.aria`, `char.ember`, `char.lyra` | `3` | 6 级漏斗选 1 人（`<= 1` call，绝不 3x） | 2–3 人单次打包（`<= 1` call） | 0–3 人自由编组，留守者各按昼夜天气作息，互不越界偷听私谈 | `quest.world.ending.trio_complete` |

---

## 五、完整简体中文双人、三人、换班、自愿私谈与独行剧本集（10 场 `party.scene.*`）

> **反刻板印象与真实余韵创作纪律**：以下每一场多人戏都具备**具体物理地点、已注册视觉道具（`prop.*`）、彼此独立的具体游玩目标、建立在真实权衡而非“谨慎 vs 机械 vs 魔法”贴标签上的健康分歧、允许分歧当场保留余温并在数日后通过实证结果回响（而非两句之内变出廉价双赢），以及体面无压力的退场/沉默出口**。

---

### 场景 1（双人 · 艾莉娅 + 艾姆柏）：《汛后涵闸：先保堤岸还是先保磨坊》
- **记录 ID**：`party.scene.pair_aria_ember_flooded_sluice`（`P0` · `allowed_party_subsets: ["aria_ember", "trio"]`）
- **地点与道具**：山溪下游的旧木石水磨涵闸（无固定结构时适配任意河岸/营地旁蓄水坎）；道具：`prop.aria_field_map`、`prop.aria_brass_compass`、`prop.ember_wrench_kit`、`prop.ember_lantern`。
- **各自独立游玩目标**：
  - **艾莉娅**：测量下游红泥河滩的淘空深度，确认放水泄洪前商队渡口石阶和退路标桩不会塌方。
  - **艾姆柏**：趁天黑前给卡死变形的磨坊木闸销卸压加固，保住下游村子这个月磨冬麦的水车轴。
- **无法当场凑双赢的真实分歧（留存余温 + 日后回调）**：艾莉娅**完全赞同必须保住磨坊水车**，艾姆柏也**承认下游泥岸发软**；但水势太急，现场既没有能两分钟糊住急流的现成石坎，也没有两头免费的选择。艾姆柏主张立刻松开两指宽的旁通插销保轴、在坝顶朝下喊话示警；艾莉娅干脆拒绝拿嗓门去赌水声里的下游安全——要么先花五分钟跑下去清场（硬扛车轴开裂风险），要么现在放水并老实认下下游风险，**两人当场谁也没说服谁**，把真实的代价权衡交到玩家手里。

> **【完整剧本】**  
> *(溪水浑黄，木闸门被上游冲下来的枯枝顶死，水车大轴发出沉闷的咯吱声。艾姆柏把护目镜推回额头，左手提灯挂在桩上，右手已经拎起开口扳手。)*  
> **艾姆柏**：「听见那声咯吱没？水车硬橡木轴顶多再扛半个时辰。我不用全开闸——把旁边泄水插销松开两指宽，水压一落，轴就保住了。我在这儿卡着量，你在坝顶朝下游喊两嗓子清场，村里磨坊这个月就不断麦面！」  
> **艾莉娅** *(半蹲在闸口下游，手里羊皮纸被溅上几滴泥点，黄铜罗盘压着纸角，语调平而硬)*：「水声这么大，四十步外拐弯石阶上根本听不见喊声。昨晚大雨把那排泥岸底脚淘空了半格，放两指宽的水下去，渡口立刻涨半尺。要是弯口真有人牵着骡子歇脚，喊破嗓子也来不及。」  
> **艾姆柏** *(下颌微绷，手里的扳手停在插销上方半寸，没立刻退让)*：「可咱俩要是现在慢吞吞跑下去绕一圈回来，这根老橡木轴半路崩了，下游三家村子这个月全得拿石臼手捣大麦。你那五分钟，拿的是磨坊的命在赌。」  
> **艾莉娅** *(站起身拍去膝上泥点，直视艾姆柏，不回避分歧)*：「那你现在拧扳手，拿的是弯口石阶底下可能站着的活人在赌。这事没有两全的便宜法子——先清渡口，轴可能裂；现在卸压，下头出岔子算咱俩的账。别让我替你的法子画保票。」  
> **艾姆柏** *(吐出一口短气，嘴角收紧，转头看你)*：「……行，这话我听清楚了，咱俩谁也别替谁签字。你决定：陪她先下去清渡口、我在这儿死盯着插销熬五分钟；还是帮我扶稳阀杆现在先卸压？」  
>
> **玩家可选介入（各有真实代价，不强行当场和解）**：
> 1. **「我陪艾莉娅先下去清渡口立桩，艾姆柏稳住手先别放。」**（置 `flag.party.sluice_cleared_bank_first`：艾姆柏咬着牙硬等足五分钟；水车轴保住了主体却崩出一道深裂纹，事后费了她整整两天打铁箍才补好——而下游弯口石阶的木桩上，**确实拴着一头走散的盐骡**。）
> 2. **「现在帮艾姆柏松插销保水车轴，艾莉娅往岸边跑着盯下头。」**（置 `flag.party.sluice_released_pin_first`：艾莉娅二话不说提灯踩着泥滩冲下去示警，靴筒灌满黄泥；水车轴完好保住、渡口无人受伤，但下游渡夫的木跳板被急流冲歪，盐队次日被迫绕行半里。）
> 3. **「两头赌注都太重，先楔住临时木塞记在图上，改天带齐木料再来。」**（置 `flag.party.sluice_deferred`：两人沉默各自收手，艾莉娅画下虚线，艾姆柏敲进临时硬木楔，分歧体面留白。）
> *(事后若玩家愿意，可选择与其中任意一人在河滩边单独聊两句，`private_opt_in_available: true`。)*
>
> **【日后营地回调钩子（`party_present` · 1–2 个游戏日后触发）】**  
> - *若选 1（`flag.party.sluice_cleared_bank_first`）*：艾姆柏擦着胳膊上的黑铁灰，难得带点服气的苦笑：「那截水车轴我打铁箍补了两晚，胳膊现在还酸。不过话说回来……下头木桩真拴着那头倔盐骡，要是按我当时的急性子先放水，冲下去我就赔不起了。」艾莉娅把一碗温水推过去，声音平淡却松弛：「铁箍打得比原木轴还结实。算扯平。」  
> - *若选 2（`flag.party.sluice_released_pin_first`）*：艾莉娅递给艾姆柏一截从渡口带回的干芦苇：「磨坊今天照常出白面了，算你估准了那根轴的劲儿。下头冲歪的跳板我替渡夫重钉好了——不过下回再抢工，别让我光靠两条腿去赌下头没人。」艾姆柏接过芦苇在指间转了一圈，认真点头：「记下了。」

---

### 场景 2（双人 · 艾莉娅 + 莉拉）：《里程碑上的两笔刻字》
- **记录 ID**：`party.scene.pair_aria_lyra_contradictory_milestone`（`P0` · `allowed_party_subsets: ["aria_lyra", "trio"]`）
- **地点与道具**：山路拐角两块风化苔藓里程碑之间；道具：`prop.aria_field_map`、`prop.aria_brass_compass`、`prop.lyra_self_writing_atlas`、`prop.lyra_star_crystal`。
- **各自独立游玩目标**：
  - **艾莉娅**：实步丈量两块路碑间的真实坡度、步距与排水沟，更新给商队传抄的实用路图。
  - **莉拉**：炭拓下层被新字覆盖的旧纬纪地界刻文，核对这段山路在初裂期是否发生过地层错移。
- **无法当场妥协的真实分歧（两份图各抄各的 + 商队实测回调）**：两人对“碑上写十里、实测只有七里半”的客观数字**百分百一致**。分歧在于**实用路图该追求雨夜一眼看清的清爽可读，还是必须附带旧碑塌缩的历史警示**。这一次艾莉娅**并不当场认错让步**——她有自己跑了四年骡队的实操坚持；莉拉也不强压对方改图，而是平静决定另抄一份带注脚的版本并排寄去渡口，**把评判留给真正走这段路的商队和接下来的天气**。

> **【完整剧本】**  
> *(艾莉娅收起卷尺，把实测步数抄在羊皮纸边；莉拉蹲在碑座背阴面，用炭纸拓出两行被苔藓遮住的旧刻字，左手星晶静静照着石面纹路。)*  
> **艾莉娅**：「步距复测三遍了：两碑之间实打实七里半，南坡第三道弯有暗水洼。官碑上那个‘十里’早作废了，我在给商队的抄本上直接写大字‘七里半’，省得拉盐车的按旧数算错脚程。」  
> **莉拉** *(把炭拓纸轻轻吹净，递到艾莉娅眼皮底下)*：「不是早年算错账。底下一层旧刻文写着‘北岔石桥三里’，可现在往前走只剩一道垂直方崖——大断层初裂那会儿，中间二里半山路整段塌进错层里了。路图上不把‘旧碑因塌缩作废、北岔已断’写清楚，大雾天有人看见旧碑刻着十里，还是可能顺着老路标往断崖拐。」  
> **艾莉娅** *(盯着拓片看了三秒，神色认真却没有退让)*：「莉拉，我跑过四年盐骡队。贴在渡口木板上的图就巴掌大，雨一淋全沾泥——你把历史前因塞满页脚，大字里程和南坡水洼就得缩成蚂蚁大，夜里挑着风灯根本看不清。旧碑错移我照实记进折光台档案卷，但给车夫贴板子的实用图，我坚持留清爽。」  
> **莉拉** *(收拢星晶，语气依然温和，却同样不肯松口)*：「我不替你改你的实用图，也没打算现在说服你。那我把‘实测七里半、旧碑塌缩作废、北岔原桥已断’这两行注脚另抄一张，和你的清爽版一并托给渡口乡老——让他们自己挑哪张钉在风灯底下。」  
> **艾莉娅** *(把防水墨笔盖旋紧，既没赌气也没讨好，干脆利落)*：「行。两张都送，看真正赶夜车的人认哪张。你要不要帮我们各带一份，还是先收进袋子回头再寄？」  
>
> **玩家可选介入与体面退场**：
> 1. **「两张都寄给渡口乡老会，让真正走夜路的人自己选。」**（置 `flag.party.milestone_both_copies_sent`：分歧原样保留，谁也没当场认输，各自把稿子压进防水筒。）
> 2. **「先只贴艾莉娅那张大字清爽版，旧碑拓片另外归档。」**（置 `flag.party.milestone_clean_sheet_only`：莉拉平静合上炭拓纸夹进普通笔记，不施压，但在心底留了个问号。）
> 3. **「天色不早了，先把两份草稿都夹进袋子，咱们安静走完这段山路。」**（舒适沉默，不催促，留待日后处理。）
>
> **【日后营地回调钩子（`party_present` · 3–5 个游戏日后由商队回信触发）】**  
> - *若选 1（`flag.party.milestone_both_copies_sent`）*：艾莉娅在篝火边拆开拾缝商队捎回的回执，默看两息，把纸条推到莉拉膝边：「渡口回信了——盐队用的是你那张有注脚的。起雾那天，头车看见旧碑写十里，多亏页脚那句北岔断崖，没往岔口拐。……行，这回算你的。」莉拉没趁机说教，只轻轻把纸条折好：「不过老渡夫后半句也夸了你的大字——下回我少写半行，你多留两指页脚，咱俩合写一张？」  
> - *若选 2（`flag.party.milestone_clean_sheet_only`）*：回信写着暴雨夜里车夫靠大字清爽图顺利绕开了南坡水洼，唯独一名新来的踏勘学徒对着旧碑多走了半里冤枉路。莉拉读完淡淡一笑：「雨夜里大字确实救命。这回是我低估了泥点糊纸的麻烦。」

---

### 场景 3（双人 · 艾姆柏 + 莉拉）：《冷窑里的铜丝与旧釉方》
- **记录 ID**：`party.scene.pair_ember_lyra_resonance_kiln`（`P0` · `allowed_party_subsets: ["ember_lyra", "trio"]`）
- **地点与道具**：村外荒坡旁一座停火的旧砖瓦窑（便携替代：营地普通熔炉与烟道）；道具：`prop.ember_goggles`、`prop.ember_wrench_kit`、`prop.lyra_pointed_hat`、`prop.lyra_star_crystal`。
- **各自独立游玩目标**：
  - **艾姆柏**：修好砖窑漏风倒烟的铁皮挡风板，让村里窑工别再每烧一窑白费半车柴还呛得直咳。
  - **莉拉**：刮取烟道内壁结出的青灰釉壳，验证附近漂流层新挖出的黏土在普通炉温下会不会释放刺鼻裂气。
- **无法当场一拍即合的真实分歧（各自坚持底线 + 日后实证回响）**：艾姆柏非常服气莉拉一眼看出釉壳异常的细心，莉拉也佩服艾姆柏三两下算清烟道压差的本事。但当艾姆柏提议用小陶盏露天烧五分钟看烟色时，**莉拉并没有立刻顺从妥协**——她指出某些漂流层灰釉在闷窑四五个时辰后才会慢速析出酸烟，五分钟小火根本测不出长烧隐患；艾姆柏也不肯眼睁睁看着窑工半个月搓出来的两百片湿瓦坯明天被暴雨泼烂。两人带着一点清冷的僵持各自把手头的保底活干完，把取舍和后续验证留到雨后。

> **【完整剧本】**  
> *(艾姆柏拉下护目镜，拿着钢锉把变形的挡风板卡槽修齐；莉拉压低深紫尖顶帽挡住落灰，用小铜匙小心刮下烟道里一片泛着淡青微光的玻璃釉渣。)*  
> **艾姆柏** *(推起护目镜拍掉手上的砖灰)*：「挡风板加两片黄铜胀缝垫片就顺溜了。院坝里那两百片湿瓦坯明天大雨一泼全得化回泥巴——我先把风帽拔高两尺，再抠指头大一块新泥放进小陶盏在露天上风口试烧五分钟。要是不冒怪烟，窑工今晚就能点窑抢收这批瓦！」  
> **莉拉** *(把釉渣摊在白纸上，星晶贴近半寸微弱一闪便熄灭，没有像往常那样顺势折中)*：「五分钟的露天小火能看出有没有明火炸裂，却测不出闷窑四五个时辰后，这层青灰釉会不会慢慢析出呛肺的酸烟。旧窑志里记过两种看着极老实的灰泥，前一个时辰都无色无味。艾姆柏，你要我现在点头说五分钟就能拍板开主窑，我点不下去。」  
> **艾姆柏** *(握着钢锉的手顿住，看了一眼铅灰色的低云，嗓音低下来却带着真倔)*：「翻三天旧书，万一书里压根没记过咱们这块地的泥呢？瓦坯淋烂了，村里漏雨的屋顶和窑工半个月的工钱，书架可赔不起。……行，你不愿签这个字，我不勉强你。我先把挡风板装牢、顺手替他们压油布，要不要烧这一窑，咱们把话摊明白让窑工和同行的人一起定。」  
> **莉拉** *(指尖轻轻按住装着釉样的纸包，神色平静却同样透着一点未消的紧绷)*：「好。我把样本封好带回营地查夜账，也不拦着窑工听你的测风结果——但我不替还没验证完的闷窑盖稳妥章。」  
>
> **玩家可选介入（分歧保留至事后，各有得失）**：
> 1. **「上风口试烧一小盏给窑工看数据，同时把莉拉的慢烟提醒一字不漏转告窑工。」**（置 `flag.party.kiln_crucible_tested`：小盏烧成无味青灰片，窑工据此决定拉高烟囱抢烧半窑；莉拉默然收起样本，分歧留在心底。）
> 2. **「先帮窑工把两百片瓦坯盖严防雨油布，等莉拉查清旧窑志再点火。」**（置 `flag.party.kiln_waited_for_check`：艾姆柏二话不说卷袖子搬砖压油布，嘴上没抱怨，但盯着越来越沉的雨云明显放不下心。）
> 3. **「样本收好、挡风板修完就行，咱不替村里拍板，先回营地歇会儿。」**（体面离场，把决定权完全留给当地窑工。）
>
> **【日后营地回调钩子（`party_present` · 2–3 个游戏日后雨停触发）】**  
> - *若选 1（`flag.party.kiln_crucible_tested`）*：艾姆柏敲了敲护目镜框，笑得有点不好意思：「窑工捎话了——半窑闷到第四个时辰，烟囱口确实冒出一股酸烟，幸亏咱把挡风板和风帽拔高了全抽到上风头散了，屋里没人呛着，瓦也烧成了。……行吧莉拉，下回闷窑前我老实听你翻完那半本旧窑志。」莉拉把一碟烤土豆推过去，语气温和：「要是没你那块挡风板，那两百片瓦坯昨晚早就化成泥了。我记在账上了。」  
> - *若选 2（`flag.party.kiln_waited_for_check`）*：莉拉安静地把两只热茶杯放在工凳边：「院角积水还是泡塌了二十片瓦坯，我托拾缝商队多捎了两筐干泥补给窑工。旧志查到了——那泥得先低温烘半个时辰排硫才稳。你当时急得有理，是我把雨势算宽了。」艾姆柏喝了口热茶摇摇头：「少二十片总比呛坏一屋子人强——下回天阴前咱俩手脚都再快半拍。」

---

### 场景 4（三人 · 全员存活）：《三盏灯下的雨夜改道》
- **记录 ID**：`party.scene.trio_camp_route_council`（`P0` · `allowed_party_subsets: ["trio"]` · `cost_class: "batched_group_llm"`）
- **地点与道具**：暴雨前的避风岩棚营地，棚下挂着防风营地提灯（`prop.camp_lantern`），木箱上摊着 `prop.aria_field_map`，一旁放着 `prop.ember_lantern` 与 `prop.lyra_self_writing_atlas`。
- **各自独立游玩目标**：
  - **艾莉娅**：核对绕过暴涨山谷的三条路线与干粮余量，避免困在无补给的烂泥坡。
  - **艾姆柏**：检查三盏提灯密封圈、靴底防滑扣与防潮引火绒，避免雨天赶路耗垮体力。
  - **莉拉**：核对大雾伴随的轻微罗盘颤动，确认只是短时过境微漂而非长期地脉变动。
- **真实的营地权衡（零自指元玩笑，两方均据理坚持）**：艾莉娅算着只剩两天半的干粮，主张趁黎明前雨歇那一两刻钟翻**高脊石道**赶往商队驿棚；艾姆柏摸着三双彻底湿透发硬的靴衬和护腕皮带，坚持**留棚慢烘整整一天**，免得硬赶路把鞋皮烘裂、脚后跟磨废；两人都有扎实理由且互不相让，莉拉核清罗盘微颤已停后，把两种代价如实摊开给玩家拍板。
- **隐私硬约束**：本场 `witness_scope: party_present`（`shareable_in_group_banter: true`），**绝不泄露**此前玩家与任何一人在 `pair_private` 中说过的私密告白或边界。

> **【完整剧本（单批次 3 人互答示范）】**  
> *(雨点噼里啪啦敲打木棚顶，铁锅里温着大麦萝卜汤。三盏灯的暖光与微青光柔和交叠在木箱上。)*  
> **艾莉娅** *(拿炭笔圈出地图北侧一条脊线)*：「刚听水声，谷底浅滩明早肯定过不去。趁黎明前有一两刻钟雨势变小，走北侧高脊石道能绕开烂泥，中午前就能摸到有屋檐的商队驿棚。」  
> **艾姆柏** *(正用油布擦一双沾满泥的皮靴，抬头直接拦话)*：「你摸摸咱们三双靴子的内衬——全潮透了，连护腕带子都发硬。明早顶着横风爬高脊，人没滑下去，膝盖和脚后跟先磨废一半。依我看，明天一整天哪儿也不去，棚下慢火把鞋皮烤透、提灯垫片全换新！」  
> **艾莉娅** *(没退步，手指点在干粮袋上)*：「鞋能靠火边烘半宿，可干粮袋里只剩两天半的口粮。在这儿白耗一天，后头要是再撞上塌方绕路，就得饿着肚子走山脊。」  
> **艾姆柏** *(同样寸步不让)*：「靠大火强烘半宿，湿牛皮一缩明天直接磨破皮！干粮紧我认——今晚把萝卜汤熬稠点省一顿，保住脚和提灯，后天赶路比跛着脚快两倍。」  
> **莉拉** *(把自书星图合上压在干木箱边，给每人添了半杯热茶)*：「罗盘刚才那点微颤已经停了，只是过境微漂雾气，天时上两头都站得住脚。一个押干粮够不够，一个押鞋子和人扛不扛得住——你明天打算趁早翻高脊、留棚里慢烘歇一天，还是今晚先不管明天、喝完汤听会儿雨？」  
>
> **玩家可选决策（全选项零负罪感，保留轻微余温）**：
> 1. **「听艾姆柏的，明天留营慢烘靴子、省顿口粮歇一天。」**（艾姆柏立刻去换提灯垫片，艾莉娅没发牢骚但默默重新清点了一遍干粮袋，次日早饭果真少切了半片咸麦饼。）
> 2. **「趁明早雨停走艾莉娅画的高脊线，今晚把鞋架在离火两步处慢烤。」**（艾姆柏啧了一声还是乖乖把三盏提灯换上厚防风垫片，叮嘱大家天亮前先涂一层护脚油；艾莉娅默默把热汤里多捞了两块土豆塞进她碗里。）
> 3. **「我这几天想先自己盖点东西/挖会儿矿，路线以后再说。」**（三人齐声松开较劲，各自收好地图和扳手，棚下气氛立刻暖回日常。）
> 4. **「先不商量明天，各自端碗热汤听一会儿雨吧。」**（舒适沉默退场，棚外雨声绵密，三人安静各自歇息。）

---

### 场景 5（三人 · 实证核验）：《商队货箱里的无名铁匣》
- **记录 ID**：`party.scene.trio_caravan_relic_audit`（`P1` · `allowed_party_subsets: ["trio"]` · `cost_class: "tool_assisted_llm"`）
- **地点与道具**：拾缝商队临时歇脚棚或玩家营地工作台；道具：`prop.portable_survey_beacon`、`prop.aria_brass_compass`、`prop.ember_goggles`、`prop.lyra_star_crystal`。
- **各自独立游玩目标**：
  - **艾莉娅**：查验货箱铅封、产地票与路线记录，辨明器物究竟来自已测绘旧址还是未知漂流层。
  - **艾姆柏**：在不盲目撬壳的前提下，实测铁匣焊缝、重心与热传导，判断内部有无受压储能件。
  - **莉拉**：以低功率星晶核验铁匣在当前存档物理规则下有无共振响应，严守“本界未验绝不瞎编”。
- **实证一致性原则（对齐 `BRIEF.md` & Suite 5）**：无论原版还是模组环境，三位同伴得出的**已验证事实结论 100% 相同**；健康分歧落在“面对一件实测无危险、但当前世界查无对应配方的未知器物，该贴签退回、留营做一次受控测试，还是封存转交折光台”。

> **【完整剧本】**  
> *(一只巴掌大的暗铜方匣摆在工作台正中，表面刻着两道不认识的细槽。艾姆柏戴着护目镜用游标卡尺量完厚度，莉拉拿星晶隔空轻扫，艾莉娅翻完商队递来的路线单。)*  
> **艾莉娅**：「票单和铅封都对得上——商队从漂流层边沿捡来的，不是哪个聚落丢的私产。表面无腐蚀、无渗液。」  
> **艾姆柏** *(推起护目镜)*：「焊缝是冷压封死的，内部空腔不超过三成，没热源也没上紧的发条。真拆不会炸，但我也认不出这是哪家工坊的活——咱们当前世界里没见过这种合金，手头查不到对应拆解或合成配方。」  
> **莉拉**：「星晶的反馈完全一致：它对外界刺激没有活跃响应，顶多是一块带微弱残留磁性的惰性部件。照《验物三律》，咱们目前能写进记录的只有一句——安全、来源明确、但具体用途在本界尚未验证。」  
> **艾姆柏** *(有点手痒却克制住了)*：「要不拿便携信标给它通一丁点低频红石脉冲试试？不撬壳，看看它到底有没有反应，不然白白还回去怪可惜的。」  
> **艾莉娅**：「我没拦着做低功率试测，但得先把木桌边上的火药和干草移远三格，且最多试一次——试不出就贴‘本界未验’标签，别拿猜测给商队乱估价。」  
> **莉拉**：「赞成。最怕的不是不知道它是什么，是怕我们替它编出个听上去很像真的故事。你打算直接封签归档，还是清出桌面做那一次低功率实测？」  
>
> **玩家可选决策**：受控低功率实测（记录 `save_observed` 实证条目，绝不编造不存在配方）/ 直接贴「本界未验」退还商队 / 暂存营地箱改日再看（全无压力）。

---

### 场景 6（中途换班 · 艾莉娅 -> 艾姆柏）：《半途交班：把测绘本和提灯递过去》
- **记录 ID**：`party.scene.mid_quest_camp_handover`（`P0` · `allowed_party_subsets: ["aria_ember", "trio"]` · 对应 Suite 2 `s2_mid_quest_swap`）
- **地点与道具**：野外安全歇脚石或营地防风提灯旁；道具：`prop.aria_field_map`、`prop.ember_lantern`、`prop.resonance_crystal`。
- **系统意义**：示范一次**零任务断点、零隐私泄露、零情绪绑架**的任务中途换班交接——艾莉娅仅把公开/共享的测绘检查点（`party_present`）交接给艾姆柏，绝不提及她与玩家独处过的 `pair_private` 心事；任务进度条与检查点毫发无损地由艾姆柏接手继续。

> **【完整剧本】**  
> *(任务推进至中途检查点，玩家在营地/安全处决定让艾莉娅回营休整、换艾姆柏接班同行。)*  
> **艾莉娅** *(顺手撕下一小页只标着公开路线与已插木桩坐标的蓝黑草图，压在艾姆柏面前的石块上)*：「前两段河滩的空响点都插了白石标，第三处石阶滑，绕南边那棵歪桦树走最省脚。任务线索的拓片都在你包里收着，检查点没断，接下去顺着三号桩往里看就行。」  
> **艾姆柏** *(接过草图往背带兜里一揣，拎起左手暖光提灯朝你眨眼)*：「交接清楚！你回去把湿透的袜子烤一烤，顺便帮我盯着灶上那锅干苹果别糊底。走吧，前头那些生锈机关归我替你盯梢！」  
> **艾莉娅** *(神态松弛，没有一丝被冷落的委屈)*：「行，你们路上稳着点。要是前面情况变了，用晶石喊我一声就行——我就在营地补图。」

---

### 场景 7–9（三段自愿 1 对 1 私密交流 · 各自独立，`pair_private` 零泄密示范）

#### 场景 7 · 艾莉娅：《篝火外十步：没画红叉的那一角》
- **记录 ID**：`party.scene.opt_in_private_aria_walk`（`P0` · `allowed_party_subsets: ["aria", "aria_ember", "aria_lyra", "trio"]` · `witness_scope: pair_private`, `shareable_in_group_banter: false`）
- **空间与隐私**：玩家主动邀艾莉娅走到营火外十步的山坡石墩（若艾姆柏/莉拉在营，两人自然留在主火塘修提灯/压树叶，相距 `10` 格零偷听）。
- **核心脚本**：
  > **艾莉娅** *(把羊皮图折到背面，指尖落在角落一格小小的手绘风灯上)*：「刚才人多的时候没好意思提——前两天过峡谷那回，你把我准备强行绕远的路线按下来、让我照实把险线画出来的时候，我嘴上倔了两句，其实晚上越想越踏实。我以前总怕自己松手就会有人出事，跟你走久了才慢慢信，把实话摊开，比替别人做主靠谱得多。……这话就在咱俩这儿说说，回去别拿去给艾姆柏当笑话讲啊。」  
  > *(玩家可自然回应、确认彼此信任、或选择「什么也不多说，递给她一颗炒南瓜籽一起吹会儿夜风」；所有记忆强制写为 `pair_private`，后续三人闲聊绝不泄密。)*

#### 场景 8 · 艾姆柏：《工凳上的半盏冷灯》
- **记录 ID**：`party.scene.opt_in_private_ember_bench`（`P0` · `allowed_party_subsets: ["ember", "aria_ember", "ember_lyra", "trio"]` · `witness_scope: pair_private`, `shareable_in_group_banter: false`）
- **空间与隐私**：玩家走到离主营火 `9` 格远的木工凳旁坐下，其余同伴自然退让不打扰。
- **核心脚本**：
  > **艾姆柏** *(把护目镜推到额头，少见地放慢了语速，把一颗刚剥好壳的温热烤栗子放进你掌心)*：「大伙儿都在的时候，我总习惯把话挑轻松的说——好像只要嗓门亮一点、扳手转快一点，灰炉镇那些沉甸甸的账就不会追上来似的。可就剩咱俩坐这儿的时候，我倒不想逞强了。谢谢你前阵子没惯着我乱推红线，也没笑话我画的图纸被人拿去压工资。有你盯着停机闸，我心里其实稳当得很。」  
  > *(玩家可温柔接住、坦诚交流，或安静陪她吃完烤栗子不追问；记忆强制写为 `pair_private`，绝不流入群聊。)*

#### 场景 9 · 莉拉：《反扣的星图与两只温杯》
- **记录 ID**：`party.scene.opt_in_private_lyra_tea`（`P0` · `allowed_party_subsets: ["lyra", "aria_lyra", "ember_lyra", "trio"]` · `witness_scope: pair_private`, `shareable_in_group_banter: false`）
- **空间与隐私**：营地边缘安静矮石阶，距主营地 `10` 格；莉拉先把右胯的自书星图册（`prop.lyra_self_writing_atlas`）**反扣在膝头**，表明绝不记录这段私人对话。
- **核心脚本**：
  > **莉拉** *(替你倒了半杯肉桂大麦茶，青蓝眼眸在暗淡星晶光里很清澈)*：「我把册子扣上了——今天聊什么，它一个字也不会记。其实有件事我一直想私下谢谢你：哪怕三个人凑在一起赶路、话赶话聊得再热闹，只要我偶尔安静下来或者不小心记岔了某件小事，你从来没有在大家面前追问我，也没替我圆场圆得让我难堪。……能安安心心留一点只属于自己的空白，又能放心地把这份安静分给你一半，对我来说很难得。」  
  > *(玩家可回应、或直接端起温茶陪她安静看三分钟夜空；记忆严格锁定 `pair_private` 并受 `strict_no_posthumous_leak` 永久保护。)*

---

### 场景 10（零存活 / 独行兜底 · `[]`）：《一盏防风灯与空铜牌》
- **记录 ID**：`party.scene.solo_zero_survivor_camp`（`P0` · `allowed_party_subsets: ["solo"]` · `required_companions: []` · `witness_scope: player_only` · `cost_class: "offline_authored_only"`）
- **地点与道具**：任意主世界高坡或林间营地；道具：`prop.camp_lantern`、`prop.portable_survey_beacon`、`prop.memorial_keepsake_case`。
- **绝对铁律**：`0` 亡者新鲜台词、`0` LLM 调用、`0` 亡后秘密泄露、`100%` 允许无负罪感跳过哀悼仪式、主线依然可凭便携信标与实体物证公平走完。

> **【完整剧本（旁白与环境声景，零亡者发声）】**  
> **环境**：夜风掠过草坡，防风营地提灯（`prop.camp_lantern`）在木桩上微微晃动，照亮摊在石板上的便携测绘信标（`prop.portable_survey_beacon`）与一册翻到空白页的野外日志。  
> **旁白**：共鸣联络晶石安静地卧在桌角，没有任何呼号亮起。冷灶边摆着一只合拢的便携遗物纪念匣（`prop.memorial_keepsake_case`），按星图协会的老规矩，没人要求你必须刻字、立碑或说出什么体面的告别。  
> **旁白**：你可以往冷灶边放两块干火石与一小撮盐，挂上一枚不写新字的无名空铜牌；也可以什么仪式都不办，合上匣子，只管烧开这壶水、核对便携信标里尚待解算的经纬读数。前方所有的路标、物证与终局依然为你完整敞开，而今晚的风只安静陪着你一个人。

---

## 六、跨波次接口对齐与工程映射清单

### 1. Wave 3 跨团队契约对齐总表（已于看板 #31–#37 同步）

| 协作者 | 对齐的核心记录 ID / 标志位 | 在本协议中的精确落地 |
|---|---|---|
| `@combat-behavior-designer` (#31) | `surv.profile.{aria,ember,lyra}`（重聚 `14/18/16m`）、`surv.rule.combat_interrupt_banter`、`surv.recovery.*`、`1–100` 优先权阶梯 | `party.rule.anti_interruption_turn_taking` 采用同一 `1–100` 阶梯；`formation_open_and_flanks` 在 `in_combat == true` 时立即让位于 `surv.profile.*`；脱队 `>28m` / 卡死 / 传送门安全移交 `surv.recovery.*` |
| `@mortality-designer` (#34, #36) | `mort.mode.{casual,adventure,hardcore}`、`mort.state.{downed,recovering_at_camp,permanently_dead}`、`flag.mort.<c>.permanently_dead`、`flag.mort.<c>.witnessed_by_<w>`、`flag.mort.<c>.ritual_opted_out`、`flag.mort.all_companions_fallen` | `mid_quest_swap_continuity` 严禁把 `downed` 同伴切回营地规避 600 tick 计时；`recovering_at_camp` 安全腾位；`dead_companion_silence_guard` 在 `permanently_dead` 后彻底阻断新鲜发言与 LLM 调用；`slot0_solo_baseline` 与 `solo_zero_survivor_camp` 无缝兜底零存活 |
| `@relationship-designer` (#33, #35) | `rel.pair.{aria_ember,aria_lyra,ember_lyra,trio_dynamics}`、`rel.rule.privacy_wall_pair_vs_banter`、`rel.rule.grief_shift_living_witness`、`rel.rule.afk_break_non_punitive` | `privacy_shared_context_filter` 保持伴侣/玩家私密墙与同伴间公共 `rel.pair.*` 默契严格隔离；留守营地或长时间独行零关系惩罚；缺席者仅凭可信告知更新哀悼/目击态 |
| `@romance-designer` (#32) | `rom.route.{aria,ember,lyra}`、`rom.boundary.no_pressure`、`flag.rom.<c>.disclosed_to_party`、`flag.rom.<c>.agreement_open_bond` | `privacy_opt_in_private_exchange` 提供 8–12 格空间礼让、零嫉妒与 `pair_private` 写锁；拒绝、分手或中途关闭 `romance_enabled: false` 绝不撤消小队编制、绝不打断进行中任务 |

### 2. 现有代码库只读契约映射与增量工程项（对齐 `runtime_mapping.md` & `adapter_mapping.json`）

| 现有仓库锚点（只读参考） | 当前状态 | 实现本协议所需增量工作 |
|---|---|---|
| `AriaWorldData.java` (`ownerToCompanion`) | 单同伴映射（仅 Aria） | 扩展为 `Map<UUID, Map<CompanionId, CompanionRosterEntry>>` 支持 3 实体编制、`unlocked_cap`、营地锚点与生命周期态（`eng.p0.multi_companion_registry`） |
| `WorldSnapshot` / `NearbySummary` (`schemas.py` & `AriaProtocolModels.java`) | 仅 `companion_present` / `companion_mode` | 增量扩展 `party_roster[]`（含各同伴 `state`、距离、位置与营地锚点）供本地发言人选择器读取（`eng.p0.snapshot_and_event_v1_1`） |
| `CompanionReplyResponse` (`schemas.py`) | 单 `speaker` 字符串 | 扩展 `speaker: CompanionId | null` 与可选 `batched_lines[]` 以承载 `batched_group_llm` 单包多轮台词（`eng.p0.speaker_selector_and_offline_router`） |
| `InitiativeGate` (`backend/aria/planning/initiative.py`) | 已具本地静音/冷却/上限门控 | 接入本协议 6 级发言人选择器与 `response_window_ms = 2500` 过期丢弃检查 |
| `SQLiteMemoryStore` (`backend/aria/memory/store.py`) | 已按 `(save_id, player_uuid)` 隔离 | 增量加入 `epistemic_layer` 与 `witness_scope_json` 列并在查询层强制过滤 `pair_private` / 未目击记录（`eng.p0.privacy_witness_filter`） |
| `ActionAllowlist.java` / `has_explicit_movement_intent()` | 仅允许 `NONE/FOLLOW/STAY/LOOK_AT_PLAYER` | 完整复用显式意图鉴权，小队召回与换班继续严守 `requires_explicit_player_intent: true` |

### 3. 给 Wave 4（动画 / 音频 / 对话库）的建议演出钩子表

> 为保持 Wave 3 在 `run_validation.py --mode full`（`strict_refs=True`）下 0 断链，以下 Wave 4 建议 ID 仅登记于本圣经供下游认领回绑，`party_protocol.json` 中不写入未注册的 Wave 4 引用。

| 小队场景 / 规则锚点 | 建议动画 ID（`@animation-director`） | 建议音效/音乐 ID（`@audio-director`） | 建议对话扩展（`@dialogue-designer`） |
|---|---|---|---|
| 门洞让位 / 窄道单列纵队 | `anim.shared.sidestep_yield`, `anim.shared.ladder_wait_idle` | `audio.sfx.boot_step_yield_soft` | 无须台词（动作即反馈，保持舒适沉默） |
| 营地换班交接（`mid_quest_camp_handover`） | `anim.aria.pass_map_sheet`, `anim.ember.raise_lantern_ready` | `audio.sfx.parchment_fold_pass`, `audio.sfx.lantern_bail_clink` | `dlg.multi.swap_handover_*`（各组合短交班句） |
| 自愿 1 对 1 私谈空间退让 | `anim.shared.polite_step_back_camp`, `anim.lyra.atlas_close_facedown` | `audio.sfx.book_close_muted`, `audio.amb.camp_distant_fire` | `dlg.aria.*` / `dlg.ember.*` / `dlg.lyra.*` 私密轻语 |
| 三人雨夜改道与商队验物 | `anim.aria.circle_map_charcoal`, `anim.ember.goggles_caliper_measure`, `anim.lyra.crystal_scan_low` | `audio.amb.shelter_rain_heavy`, `audio.sfx.caliper_click`, `audio.motif.trio_camp_hearth` | `dlg.multi.rain_council_*`, `dlg.multi.relic_audit_*` |
| 双人未决分歧日后回调（`CRIT-015`） | `anim.ember.wrench_tap_check`, `anim.aria.pass_map_sheet`, `anim.lyra.pour_warm_tea` | `audio.sfx.parchment_fold_pass`, `audio.amb.campfire_crackling` | 日后营地回调钩子：`flag.party.sluice_{cleared_bank_first,released_pin_first}`、`flag.party.milestone_{both_copies_sent,clean_sheet_only}`、`flag.party.kiln_{crucible_tested,waited_for_check}`（均属 `party_present` 共享目击记忆，供 `@dynamic-narrative` / 后续扩展消费） |
| 零存活独行营地（`solo_zero_survivor_camp`） | `anim.shared.leave_flint_and_salt` | `audio.amb.solo_wind_lantern`, `audio.sfx.flint_place_quiet` | 严禁生成亡者语音；仅纯环境与日志提示 |
