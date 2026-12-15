# 星图协会玩家主动交互设计圣经（`PLAYER_INTERACTIONS.md`）

- **文档版本**：`1.1.0`（对应 `narrative-v1` Wave 5 修订版：`DEC-008` + `DEC-009` Schema `v1.0.2` 参数化、全量键位去冲突、上下文筛选分页轮盘、`pair_private` 隔离门控及 `PLAYABLE_SLICE.md` v1.1.0 八拍对齐）
- **主责角色**：`@interaction-designer`
- **归属目录**：`design/narrative-v1/interactions/`
- **配对机器数据**：[player_interactions.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/interactions/player_interactions.json)（`114` 条唯一 `inter.*` 记录，严格校验于 [interaction_life.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/interaction_life.schema.json) 与 [common.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/common.schema.json) `v1.0.2`）
- **上游正典与协议依赖**：[CANON.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/CANON.md)、[DECISIONS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/DECISIONS.md)、[common.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/common.schema.json)、[id_manifest.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/id_manifest.json)、[runtime_mapping.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/runtime_mapping.md)、Wave 3 [RELATIONSHIP_SYSTEM.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/relationships/RELATIONSHIP_SYSTEM.md) / [ROMANCE_AND_FRIENDSHIP.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/romance/ROMANCE_AND_FRIENDSHIP.md) / [MORTALITY_AND_GRIEF.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/mortality/MORTALITY_AND_GRIEF.md) / [PARTY_PROTOCOL.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/party/PARTY_PROTOCOL.md) / [LOCAL_SURVIVAL_AI.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/survival/LOCAL_SURVIVAL_AI.md)
- **Wave 4–5 跨模块协同边界**：
  - `@systems-designer`（`DEC-009` Schema `v1.0.2`）：所有多人共享交互的目标状态/关系/救援/移动/边界动作均参数化绑定 `"$target_companion"`（Zero 硬编码 `char.aria`），并对齐 `rom.boundary.no_pressure` 全局哨兵（`DEC-008`）；
  - `@animation-director`：全部 `anim_ref` 1:1 绑定其冻结的 `82` 条 `anim.*` 注册 ID（0 悬空猜测 ID，且严守 `CRIT-006` 不在艾莉娅 Ch.4 外复用 `anim.aria.hide_map_crease` / `smooth_out_crease`）；
  - `@audio-director`：全部 `audio_ref` 1:1 绑定其冻结的 `64` 条 `audio.*` 注册 ID（[audio_cues.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/audio/audio_cues.json)，允许纯静默交互置 `null`）；
  - `@companion-life`（共享 `interaction_life.schema.json`）：严格零重叠——本目录 **`inter.*` 仅收录由玩家显式主动发起（Deliberate Player-Triggered）的交互**，同伴自主触发的环境/营地/天气/AFK 作息全部归属 `design/narrative-v1/life/` 下的 `life.*`。任何 `inter.*` 触发时可确定性抢占并平滑中止正在执行的低优先 `life.*` 作息（`Rank 86–100`）；
  - `@dialogue-designer` / `@dynamic-narrative` / `@creative-director`：在可游玩纵切面（`PLAYABLE_SLICE.md` v1.1.0）**八拍流程**中严密对接 `dlg.*` 与 `dyn.tpl.*`/`dyn.mem.*`。

> **诚实交付边界声明（Design Deliverable Scope）**：本文档与 `player_interactions.json` 属于 `narrative-v1` 交互设计与数据结构交付物，基于只读审视现有 NeoForge 1.21.1 模组代码（`AriaCompanionEntity.java`、`AriaClientKeybinds.java`、`ActionAllowlist.java`、`AriaDialogueScreen.java`）设计，**不宣称已完成游戏内 3D 轮盘 UI 或实机输入手感测试**。相关客户端菜单与服务端手势状态机已列于第六节工程待办（`eng.p1.interaction_radial_and_life_ai`）。

---

## 一、设计总纲：让“并肩相处”像活人，而不像误触弹出菜单的木偶

Minecraft 原版模组随从最令人疲惫的交互体验，往往来自三件事：
1. **动辄误触**：想开箱子、拿盾格挡、喝药水或往箱子里放面包，右键一点却弹出一整屏对话框或把背包里的食物直接塞进同伴嘴里；
2. **交易化与话痨压迫**：所有关系全靠“连塞十块土豆”刷满，或拒绝同行/中途离开时弹出冷脸扣分与挽留说教；
3. **无障碍与沉默缺失**：只能靠像素级鼠标悬停或死按某键操作，或者只要玩家凑近看她一眼就强行开启长篇独白。

为彻底根除上述问题，本交互系统遵循**五条铁律**：

| 铁律 | 核心规则与工程保证 |
|---|---|
| **1. 绝不抢夺原版生存操作权** | 主手或副手持盾牌、弓箭、药水、水桶、方块或正处于潜行搭桥/开箱/战斗中时，普通右键优先穿透给 Minecraft 原版使用；主动同伴交互必须经由**显式轮盘 / 潜行确认 / 长按阈值 / 专属热键**触发。 |
| **2. 移动意图硬门禁（`ActionAllowlist` 对齐）** | 只有显式确认指令才允许写入 `FOLLOW` 或 `STAY`（`requires_explicit_player_intent: true`）；闲聊讨论、招手致意、长注视、展示物品等交互**绝不**附带移动命令，防止同伴乱跑堵门或掉入悬崖。 |
| **3. 非语言先于台词，允许彻底沉默** | `114` 条交互中 **`60` 条明确支持 `allows_silence: true`**，其中纯静默拍次将 `optional_line_zh` 设为 `null`。同伴通过推护目镜、轻点罗盘、压低帽檐、递温水杯与半步避让传达完整态度，不靠台词填满空气。 |
| **4. 严守隐私、同意门控与反刷铁律** | 所有亲密触碰（牵手/拉袖/靠肩）受 `rom.boundary.<c>_touch_consent` 与 `flag.rom.<c>.touch_comfort_warm` 门控；所有赠礼受 `rel.rule.gift_diminishing_returns` 与冷却保护（永不购买信任、敬重或恋爱）；全部 **`18` 条 `pair_private` 交互均带有 `party_contains(..., false)` / `flag.party.private_walk_active` 状态隔离门控**且强制 `shareable_in_group_banter: false`；`inspect_build` 100% 只读零改方块。 |
| **5. 体面退场、防自伤与离线零依赖** | 对话中途按 `Esc`、点【先歇笔】或转身离开 `> 6` 格永远即刻无损关闭，**`delta_rel: 0`**；109/114 条交互为 `local_zero_cost` 或 `offline_authored_only`（0 云端调用），5 条遗物/建筑检视交互均配完整本地离线与诚实不确定兜底。 |

---

## 二、控制架构、右键轮盘与全键盘无障碍替代

### 1. 五类原语输入模式（对齐 `interaction_life.schema.json`）

| `primary_control` 枚举 | 适用交互场景 | 默认鼠标/触控触发方式 | 全键盘与无障碍替代（零键位冲突设计） |
|---|---|---|---|
| `right_click_radial` | 日常指令、手势、营地邀约、参观建筑、协同工坊、静音切换（50 条） | **长按右键 `>= 250ms`** 对准同伴打开分页 8 扇区轮盘（短按轻点右键维持原有 `AriaDialogueScreen` 入口，可在配置中互换） | **`R`** 键打开分页轮盘：`1–8` 选扇区后进入每页 **`<= 8` 槽**子环（`Tab`/`←`/`→` 翻页 `P1/P2/P3`，`1–8` 直选，`Esc` 退回上层或关闭）；快捷直达键 **`Alt+1/2/3`**（`FOLLOW`/`STAY`/回营，完全避开 `J` 召回键）、**`N -> 1–8`**（静默短表）、**`M`**（静音） |
| `sneak_right_click` | 急停立掌、警示险区、拉闸止验、救援长按引导、协同拓片（7 条） | **`Shift` + 右键**对准同伴实心碰撞框且主副手未持方块/食药/盾牌时触发（`250ms`–`3.5s` 阈值保护；遇倒地同伴则无条件让位救援引导） | **`Alt + X`**（急停，避开 `Shift+J` 潜行召回冲突）、**`Shift + Alt + G`**（视线标险）、**长按 `H`**（3.0 格内救援引导；支持单按锁存切换，彻底避开原版 `F` 副手与 `R` 轮盘） |
| `item_offer_right_click` | 赠礼食物、展示遗物核验工艺、比对信标/指南针/手写书（18 条） | 手持目标物品时 **`Shift + 右键`**（或先按 `R` 选中【5 · 递物与验物】后再确认） | 手持物品按 **`R -> 5`**（自动上下文置顶匹配物件，<= 6 槽一页内直选）或打开 **`K`** 面板点击【出示当前手持物】 |
| `dialogue_button` | 拒绝出行、婉拒任务、恋爱划界/协商、信任修复、无缝换班、中途歇笔（32 条） | 在 `AriaDialogueScreen` 中通过明确文字选项点击 | **`K`** 打开界面；`Tab` / 方向键遍历按钮，`Enter` 选定，**`Esc`** 随时零惩罚体面退出 |
| `sustained_gaze` | 长注视报平安、顺视线看山线、看护目镜/星晶状态、并肩静听水车（7 条） | 距离 `<= 4.5` 格内准星稳定对准同伴眼部/目标保持 **`>= 900ms`** | **`Alt + G` -> `1–6`**（轻量化“注视快捷短表”，数字键唯一分派，兼容全键盘/手柄零像素瞄准）；**`N -> 3`**（并肩静听水车） |

### 2. 分页八扇区快捷轮盘、上下文过滤与零冲突键位矩阵（解决 `GP-002` & `GP-007`）

```text
                        [1 · 注视与招呼] (P1: 2项)
                    (报平安 / 隔空招手致意)
         [8 · 参观与协同] (P1看建筑8 / P2协作8)     [2 · 动作与分寸] (P1: 6项)
     (每页严格 <= 8 槽 · Tab/左右键翻页)            (搭档扣/拍肩/帽檐/袖口/暖手/退半步)
                  \                                 /
  [7 · 营地与静默] (P1营地8 / P2静默7) --- ( $target_companion ) --- [3 · 随行与换班] (P1: 3项)
  (坐火边/饮茶/烤栗 | 静音/纪念/听雨/无声)    [Esc: 零惩罚收起]       (Alt+1 FOLLOW / Alt+2 STAY / Alt+3 回营)
                  /                                 \
         [6 · 边界与修复] (P1: 5项)                 [4 · 战术与救援] (P1: 4项)
     (暂缓/放慢/止验/守约/战后复盘)                 (标退路 / 查退路 / 提灯 / V稳伤护卫)
                        [5 · 递物与验物] (上下文置顶 + 3页: 8 / 6 / 4)
                    (P1随身小食[按目标只亮2-3项] · P2分食/医疗/验物 · P3专精对针/信标)
```

- **每页硬上限 `<= 8` 槽与确定性分页规则（`GP-007`）**：任何扇区内部按 `<扇区>·P<页码>·<槽位>` 严格分页，**单页永不超过 8 个槽位**（当前全量 `12` 个子页大小依次为 `2 / 6 / 3 / 4 / [8, 6, 4] / 5 / [8, 7] / [8, 8]`，最大页 `8` 项）。在扇区内按 **`Tab`** 或 **`←`/`→`** 稳定切换页码，按 **`1–8`** 可 100% 唯一确定执行目标交互。
- **上下文自动过滤与高亮置顶**：
  1. **紧急救援优先**：处于 `in_combat == true` 或任一同伴 `downed` 时，外圈日常项全部自动收起，仅保留 **`H`** 救援引导、**`V`** 护卫稳伤（`4·P1·4`）、**`Alt+X`** 急停与标点退路（`4·P1·1`）；
  2. **目标与手持物裁剪**：打开 Sector `5` 时，仅显示与**当前指向同伴（`$target_companion`）**及**玩家主/副手正持物品**相匹配的 2–5 项（例如仅瞄准艾莉娅时自动隐藏艾姆柏/莉拉专属小食，不出现 8 项拥挤列表）；
  3. **隐私与逝者净空**：处于 `pair_private` 独处（`flag.party.private_walk_active == true` 或仅 1 人同行）才显现私密选项；若同伴处于 `permanently_dead`，其通信轮盘彻底静默，绝不出现活人互动入口。
- **与 `AriaClientKeybinds.java` 及 Minecraft 原版键位的零冲突对照**：
  - **`K`**（`OPEN_DIALOGUE_KEY`）：打开对话叠加层（`AriaDialogueScreen`）；
  - **`J`**（`SUMMON_OR_CALL_KEY`，`KeyModifier.NONE`）：仅作为远距呼唤/召回键；**严禁再与 `FOLLOW`/`STAY` 共用 `J`、`Ctrl+J` 或 `Shift+J`**（改用 `Alt+1` / `Alt+2` / `Alt+3` / `Alt+X`，彻底摆脱潜行 `Shift` 与疾跑 `Ctrl` 误触发）；
  - **`H`（长按 / 单按锁存）**：取代原本冲突原版 `key.swapOffhand`（`F`）与轮盘（`R`）的救援键；
  - **`Alt + G -> 1–6`（注视短表）**与 **`N -> 1–8`（静默短表）**：按键弹出紧凑型单页数字序号栏（零音频零说教），每条交互均有唯一序号，消除同键多绑歧义；
  - **色盲与听障友好双编码**：所有状态指示（包括救援 30 秒倒数环、晶石三色频段、静音状态）必须同时具备**几何形状图标 + 文字标签 + 清晰数字读数**，严禁仅靠红绿区分。

---

## 三、五道防误触护栏、冷却体系与确定性权威

### 1. 五道防误触铁闸（Anti-Accidental-Trigger Safeguards）

1. **原版实用物品与潜行救援透传优先（Vanilla Tool, Crouch-Build & Downed Rescue Pass-Through）**：
   - 当玩家主手持有食物（苹果、面包、烤土豆）、药水、奶桶、水/熔岩桶、盾牌、弓弩、末影珍珠、待放建筑方块，或正对箱子/工作台/实心方块准备放置与交互时，**普通右键与 `Shift + 右键` 直接穿透给 Minecraft 原版执行**（吃东西、格挡、开箱、潜行搭桥放方块），绝不半路被同伴拦截；若准星 3.0 格内有同伴处于 `downed` 倒地态，**`rescue_downed_channel` 无条件优先于其他潜行手势**（`halt_hand_sign_freeze` 强制限定 `not downed` 且按住 `>= 250ms` 才触发）。
2. **长按阈值与高风险二次确认（`hold_or_confirm_required`）**：
   - **长注视（`sustained_gaze`）**：必须同时满足 `距离 <= 4.5 格` + `连续对准 >= 900ms`（私密静望需 `>= 1200ms`）+ `玩家移动速度 < 0.12 m/s` + `非挥臂状态`，甩视角找怪或跑图时零误触。
   - **救援引导（`rescue_downed_channel`）**：在 `3.0` 格内持续按住 `3.5s`（空手）或 `2.0s`（持熟食/药水/绷带）；**受伤害/击退或走开超过 `3.0` 格时读条立刻归零但不重置、不惩罚倒地者的 600 tick（30 秒）倒数**；主动松手无任何僵直后摇。
   - **高权重关系/队伍决定**：拒绝恋爱、结束恋爱、中途关闭恋爱开关、安全换班、设新营地锚点、赠礼稀罕物均要求**显式按钮确认或长按 `>= 350ms`**。
3. **战斗锁定护栏（Combat Lockout · `in_combat == false`）**：
   - 一旦进入战斗状态（Rank `10–25`），所有社交寒暄、赠礼、建家参观、营地喝茶、私密浪漫交互**全部自动锁定禁用**，并将正在进行中的普通对话以最高优先权立即中止（`inter.leave.combat_priority_abort_chat`）。
4. **界面与容器打开护栏（Inventory / Container / Screen Guard）**：
   - 玩家打开背包、箱子、熔炉、工作台、附魔台、书籍阅读或暂停界面（`in_screen == true`）时，自动暂停所有注视/轮盘触发与闲聊气泡；若同伴处于玩家手边 `1.5` 格交互锥内，自动侧步退让（`inter.leave.switch_to_inventory_or_craft`）。
5. **挖掘与疾跑抑制（Mining / Sprinting Suppression）**：
   - 玩家处于疾跑或连续挥动镐子/武器挥臂窗口期，自动屏蔽 `sustained_gaze` 与近身轻手势判定，绝不打断连续挖矿节奏。

### 2. 冷却阶梯与防刷礼铁律（Cooldowns & Anti-Farming）

| 冷却等级 | `cooldown_seconds` | 适用交互 | 设计原因 |
|---|---:|---|---|
| **零冷却应急层** | `0` – `5` s | 中途退出对话、战斗打断、急停、`FOLLOW`/`STAY`、救援掩护、静音切换 | 玩家安全与操控主权毫秒级响应，永远不受冷却阻拦 |
| **战术/注视短冷层** | `15` – `90` s | 视线标险、探查退路、提灯照暗角、日常对视、帽檐致礼、拒绝任务 | 避免单次探险反复卡住或几秒内连续连弹相同反馈 |
| **协作/修补/重聚层** | `120` – `1800` s | 参观建筑、营火坐下、冲突冷静、两段修复、夜班交接、煮茶烤栗、雨夜听雨 | 让一次相处拥有足够呼吸余韵，避免流水线式刷日常 |
| **赠礼防刷硬锁层** | `1800` – `3600` s | 全部 `gift_with_history` 互动（除退回超限礼 `60s` 提示） | 严格落实 `rel.rule.gift_diminishing_returns`：**每日第 1 次 100%、第 2 次 50%、第 3 次起 0 增幅并温和婉拒退回，且赠礼永不直接提升 `trust`/`respect`、永不跳过 `frustration >= 40` 修复或恋爱同意门控** |

### 3. 非语言反馈优先、肢体同意门控与无负罪感中途退场

- **肢体接触严格同意门控**：任何带身体接触倾向的动作（`inter.gesture.aria_fist_bump_or_boot_tap`、`ember_shoulder_pat_check`、`gentle_sleeve_tug_signal`、`offer_warm_hand_by_fire`）必须首先核对 `rom.boundary.<c>_touch_consent` 与 `flag.rom.<c>.touch_comfort_warm`；若未同意或激活 `rom.boundary.no_pressure`，自动降级为无接触手势或干脆不显示；玩家亦可通过 `inter.gesture.withdraw_touch_boundary_reset` 单步无损撤回今晚的接触意愿。
- **中途离场零负罪感**：无论在普通闲聊、沉重个人剧情、晶石远距通话还是私密十步散步途中，玩家均可按 `Esc`、点击【先歇笔】或直接转身走开 `> 6` 格；系统安全保存对话断点，同伴以一句极平实体面的点头收尾，**`delta_rel: 0`**（`never_punishes_player_breaks: true`）。

---

## 四、十二大玩家交互全分类与 114 条唯一交互总表

> 全量 `114` 条交互均已通过离线校验器唯一性去重检查（**`raw_count = 114`，`unique_count = 114`，`excluded_duplicates = 0`**），绝无任何换色、换群系或换参数的水数副本。

### 1. 十二大类别分布与职责摘要

| 类别枚举 (`category`) | 数量 | 核心玩家动词与系统职责 |
|---|---:|---|
| `gaze`（注视与注意力） | **8** | 长注视报平安、山线对视、推护目镜、观星晶节律、潜行标险、私密静望、移开视线留余地 |
| `gesture`（手势与碰触同意） | **10** | 隔空挥手、搭档金星扣致意、半寸停顿拍肩、无接触帽檐礼、**明确肢体接触同意确认/撤回**、袖口暗号、围炉暖手、撤退指路、立掌急停 |
| `gift_with_history`（带回忆史赠礼） | **10** | 艾莉娅（炒南瓜籽/咸麦饼/干艾草）、艾姆柏（烤栗子/姜梨汤/铜垫片）、莉拉（肉桂大麦茶/细羽蕨叶）、**防刷退还重礼拦截**、营地全员分干粮 |
| `practical_request`（外勤指令与救援） | **14** | **晶石初联**、**明确启程同行**、`FOLLOW`/`STAY`/回营、**倒地救援长按引导与打断保护**、队友稳伤掩护、休闲营地医疗、无缝换班、营地实证转述、核查退路/暗角/双证互校、静音开关 |
| `refusal_boundary`（拒绝与划界） | **10** | **拒绝急行/改订本地计划**、婉拒支线、暂缓建家、婉拒恋爱留挚友、请求放慢节奏、中途关闭恋爱、体面和平分手、**无负罪感跳过哀悼仪式**、保留“你”称呼、拉闸拦停同伴高危试车 |
| `trust_repair`（冷静与信任修复） | **8** | 冲突冷静喘息窗、**两段式诚实道歉与行动兑现**、回应同伴道歉、险后复盘撤退线、守界后确认安心、疏离后把话说开、分手冷静后叙旧重谈 |
| `show_equipment`（出示装备与遗物） | **10** | **意外遗物实证核验（不胡编）**、**重亮共绘草图/物证触发记忆回调**、核验此界已知制法、目检护甲盾牌、审阅不可信书页（防注入）、对针指南针、看矿镐配重、私下出示古版密件、核验便携信标平地、展示纪念匣 |
| `inspect_build`（只读检视玩家建筑） | **8** | 逛小屋屋檐、看红石/奇械机关（绝不乱拉杆）、查矿道火把退路、逛农田牧栏、登记小队营地锚点、查高空桥宽度、查传送门落脚石台、给奇葩地标起歪名 |
| `camp_invite`（营地邀约与私聊入口） | **12** | **邀坐营火旁（零云端）**、**走到火堆外十步私聊**、烫杯倒热茶、余灰烘栗子、吃大麦炖汤、雨天进檐烤衣、让同伴先睡铺盖、看云看星、商议中性昵称、**显式决定是否公开私密关系**、接替守夜、重访纪念石 |
| `leave_mid_conversation`（中途体面退场） | **8** | **Esc/走开体面停聊**、遇敌瞬时切出、开箱合成主动让位、暂缓沉重话题、私聊中途回火堆、挂断晶石通话、静音切文字日志、队友倒地抛开一切抢救 |
| `quiet_companionship`（刻意无声陪伴） | **8** | **营火旁无声颔首温杯**、雨夜不说话听整场雨、并肩听水车四拍、安静陪压树叶、失伴之夜隔半步陪伴、深巷提灯静走、睡前隔空碰杯晚安、清晨灶边迎天亮 |
| `shared_craft`（协同工坊与共绘） | **8** | 试机前共检停机闸、同桌共绘实线退路图、帮莉拉装订普通小抄本、火边缝补带扣脱线、合熬甘草梨汤、协同炭拓石刻、擦清提灯与镜片、归档营地公共账目 |
| **合计** | **114** | **12/12 Schema 分类全覆盖 · 0 重复 / 0 参数换皮** |

### 2. 全量 114 条玩家交互详细映射索引表

> 注：下表与 [player_interactions.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/interactions/player_interactions.json) 保持 **100% 逐字段同步**；共享交互的 `effects` 与核心状态谓词已按 `DEC-009` Schema `v1.0.2` 全面参数化为 `"$target_companion"`（运行时严格锁定当前交互选中的艾莉娅 / 艾姆柏 / 莉拉实体，绝不误改其他同伴状态）。

| # | 交互 ID (`inter.*`) | 标题 | 分类 | 同伴 | 主控方式 | 键盘 / 分页轮盘替代 | 冷却(s) | 静默 | `anim_ref` | `audio_ref` |
|---:|---|---|---|---|---|---|---:|:---:|---|---|
| 1 | `inter.gaze.eye_contact_check_in` | 长注视无声确认近况 | `gaze` | 艾莉娅 / 艾姆柏 / 莉拉 | `sustained_gaze` | Alt + G -> 1【轻望确认近况】 | 45 | ✓ | `anim.shared.ai_zero_latency_ack` | `null` |
| 2 | `inter.gaze.silent_reassurance_nod` | 险后互看颔首报平安 | `gaze` | 艾莉娅 / 艾姆柏 / 莉拉 | `sustained_gaze` | Alt + G -> 2【安全确认颔首】或 R -> 【1·P1·1 报平安】 | 120 | ✓ | `anim.aria.dry_chuckle_nod` | `audio.voice.aria.listening_hum` |
| 3 | `inter.gaze.aria_terrain_line_of_sight` | 与艾莉娅共看远方山线 | `gaze` | 艾莉娅 | `sustained_gaze` | Alt + G -> 3【山线视准（艾莉娅）】或 K -> 【地形示意】 | 90 | ✓ | `anim.aria.check_compass` | `audio.sfx.brass_compass_tick` |
| 4 | `inter.gaze.ember_goggle_attention_signal` | 静候艾姆柏推起护目镜 | `gaze` | 艾姆柏 | `sustained_gaze` | Alt + G -> 4【轻敲护目镜（艾姆柏）】 | 30 | ✓ | `anim.ember.goggles_push_up` | `audio.sfx.ember_goggles_click` |
| 5 | `inter.gaze.lyra_crystal_pulse_read` | 静观莉拉掌心星晶节律 | `gaze` | 莉拉 | `sustained_gaze` | Alt + G -> 5【凝视星晶频色（莉拉）】 | 60 | ✓ | `anim.lyra.hat_brim_tilt_listen` | `audio.sfx.lyra_crystal_hum_soft` |
| 6 | `inter.gaze.look_at_hazard_warning_point` | 潜行视线警示脚下险区 | `gaze` | 艾莉娅 / 艾姆柏 / 莉拉 | `sneak_right_click` | Shift + Alt + G（标定准星前方险区；手持方块时优先透传放方块） | 15 | ✓ | `anim.shared.sneak_cliff_edge_brace` | `audio.sfx.boot_yield_step_soft` |
| 7 | `inter.gaze.private_soft_eye_contact` | 营地独处温和静望 | `gaze` | 艾莉娅 / 艾姆柏 / 莉拉 | `sustained_gaze` | Alt + G -> 6【私下温和对望（独处）】 | 300 | ✓ | `anim.shared.ai_silence_companion_present` | `audio.voice.shared.companionable_silence_beat` |
| 8 | `inter.gaze.break_gaze_give_space` | 主动移开视线留出余地 | `gaze` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | Tab 选中【先缓一拍】或 Esc 轻退 | 60 | ✓ | `anim.shared.polite_step_back_camp` | `null` |
| 9 | `inter.gesture.friendly_wave_across_camp` | 隔空挥手打个照面 | `gesture` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | R -> 【1·P1·2 招手致意】 | 30 | ✓ | `anim.shared.ai_zero_latency_ack` | `audio.voice.ember.amused_chuckle` |
| 10 | `inter.gesture.aria_fist_bump_or_boot_tap` | 搭档轻叩金星扣庆功 | `gesture` | 艾莉娅 | `right_click_radial` | R -> 【2·P1·1 搭档致意】 | 600 | ✓ | `anim.aria.touch_star_clasp` | `audio.sfx.clasp_metal_tap` |
| 11 | `inter.gesture.ember_shoulder_pat_check` | 半寸停顿后的工坊拍肩 | `gesture` | 艾姆柏 | `right_click_radial` | R -> 【2·P1·2 鼓励拍肩】 | 600 | ✓ | `anim.ember.hand_pause_half_inch` | `audio.sfx.ember_wrench_ping` |
| 12 | `inter.gesture.lyra_hat_tip_salute` | 无接触帽檐致礼 | `gesture` | 莉拉 | `right_click_radial` | R -> 【2·P1·3 学者致礼】 | 45 | ✓ | `anim.lyra.hat_brim_tilt_listen` | `audio.voice.lyra.soft_chuckle` |
| 13 | `inter.gesture.request_physical_touch_consent` | 确认此刻肢体接触分寸 | `gesture` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【私密协商 -> 肢体接触同意】 | 300 | — | `anim.ember.hand_pause_half_inch` | `audio.sfx.rel_stage_hearth_chime` |
| 14 | `inter.gesture.gentle_sleeve_tug_signal` | 轻拉袖口放慢步调暗号 | `gesture` | 艾莉娅 | `sneak_right_click` | R -> 【2·P1·4 轻拉袖口暗号】 | 180 | ✓ | `anim.aria.sleeve_tug_gentle` | `null` |
| 15 | `inter.gesture.offer_warm_hand_by_fire` | 炉边伸掌借一分暖意 | `gesture` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | R -> 【2·P1·5 炉边伸掌】 | 600 | ✓ | `anim.ember.hand_pause_half_inch` | `audio.amb.hearth_embers_soft` |
| 16 | `inter.gesture.withdraw_touch_boundary_reset` | 温和收回肢体接触边界 | `gesture` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | Esc 后退或 R -> 【2·P1·6 今晚留点空隙】 | 30 | ✓ | `anim.shared.polite_step_back_camp` | `null` |
| 17 | `inter.gesture.point_out_retreat_path` | 手势指明紧急撤退方位 | `gesture` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | R -> 【4·P1·1 标记退路】 | 15 | ✓ | `anim.aria.pass_map_sheet` | `audio.sfx.boot_yield_step_soft` |
| 18 | `inter.gesture.halt_hand_sign_freeze` | 立掌手势全员就地静默 | `gesture` | 艾莉娅 / 艾姆柏 / 莉拉 | `sneak_right_click` | Alt + X（急停静立快捷键） | 3 | ✓ | `anim.shared.combat_brace_alert` | `audio.sfx.lyra_crystal_drop_dissonance` |
| 19 | `inter.gift.aria_roasted_pumpkin_seeds` | 递给艾莉娅炒南瓜籽 | `gift_with_history` | 艾莉娅 | `item_offer_right_click` | 手持物品按 R -> 【5·P1·1 递给艾莉娅：南瓜籽】 | 3600 | — | `anim.aria.slide_tin_box_seeds` | `audio.sfx.tin_lid_slide` |
| 20 | `inter.gift.aria_savory_barley_flatbread` | 分艾莉娅半张烤麦饼 | `gift_with_history` | 艾莉娅 | `item_offer_right_click` | 手持干粮按 R -> 【5·P1·2 递给艾莉娅：烤麦饼】 | 3600 | — | `anim.aria.circle_map_charcoal` | `audio.sfx.charcoal_pencil_sketch` |
| 21 | `inter.gift.aria_dried_mugwort_tea_bundle` | 给艾莉娅添一束干艾草 | `gift_with_history` | 艾莉娅 | `item_offer_right_click` | 手持干草按 R -> 【5·P1·3 递给艾莉娅：干艾草】 | 3600 | ✓ | `anim.aria.campfire_pour_tea` | `audio.sfx.camp_tea_pour_quiet` |
| 22 | `inter.gift.ember_roasted_chestnuts` | 给艾姆柏热腾腾烤栗子 | `gift_with_history` | 艾姆柏 | `item_offer_right_click` | 手持烤食按 R -> 【5·P1·4 递给艾姆柏：烤栗子】 | 3600 | — | `anim.ember.chestnut_pass` | `audio.voice.ember.amused_chuckle` |
| 23 | `inter.gift.ember_ginger_pear_stew` | 递上清润甘草姜梨热饮 | `gift_with_history` | 艾姆柏 | `item_offer_right_click` | 手持炖汤/甜果按 R -> 【5·P1·5 递给艾姆柏：姜梨热饮】 | 3600 | — | `anim.shared.sip_warm_cup` | `audio.sfx.ember_kettle_whistle_clean` |
| 24 | `inter.gift.ember_spare_brass_hardware` | 给艾姆柏补几片铜垫件 | `gift_with_history` | 艾姆柏 | `item_offer_right_click` | 手持铜锭/零件按 R -> 【5·P1·6 递给艾姆柏：铜垫件】 | 1800 | — | `anim.ember.wrench_tap_check` | `audio.sfx.ember_wrench_ping` |
| 25 | `inter.gift.lyra_cinnamon_barley_tea` | 给莉拉带一份烘大麦茶料 | `gift_with_history` | 莉拉 | `item_offer_right_click` | 手持麦粒/茶料按 R -> 【5·P1·7 递给莉拉：大麦茶】 | 3600 | — | `anim.lyra.preheat_two_mugs` | `audio.sfx.tin_mug_clink_warm` |
| 26 | `inter.gift.lyra_pressed_fern_leaf` | 赠莉拉一夹细羽蕨叶书签 | `gift_with_history` | 莉拉 | `item_offer_right_click` | 手持蕨草/树叶按 R -> 【5·P1·8 递给莉拉：细羽蕨叶】 | 3600 | ✓ | `anim.lyra.stitch_notebook_firelight` | `audio.sfx.charcoal_pencil_sketch` |
| 27 | `inter.gift.return_unwanted_bribe_excess` | 同伴笑着退回超限重礼 | `gift_with_history` | 艾莉娅 / 艾姆柏 / 莉拉 | `item_offer_right_click` | 手持贵重物超限递交时自动拦截 | 60 | — | `anim.shared.gift_decline_gentle` | `audio.sfx.boot_yield_step_soft` |
| 28 | `inter.gift.shared_camp_snack_pass` | 围炉给在场全员分干粮 | `gift_with_history` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 营火旁按 R -> 【5·P2·1 营地分食干粮】 | 1800 | ✓ | `anim.ember.chestnut_pass` | `audio.amb.hearth_embers_soft` |
| 29 | `inter.practical.crystal_tune_contact` | 调谐共鸣晶石接通三方频段 | `practical_request` | 艾莉娅 / 艾姆柏 / 莉拉 | `item_offer_right_click` | 持晶石按 K 或点击快捷栏使用键 | 5 | — | `anim.shared.hold_resonance_crystal` | `audio.sfx.crystal_chime_contact` |
| 30 | `inter.practical.confirm_partner_travel` | 明确邀请同伴并肩出发 | `practical_request` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【确认同行出发】 | 10 | — | `anim.aria.pass_map_sheet` | `audio.sfx.parchment_unfold` |
| 31 | `inter.practical.command_follow_explicit` | 指令同伴跟上同行（FOLLOW） | `practical_request` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | Alt + 1 或 R -> 【3·P1·1 跟我走】 | 3 | ✓ | `anim.aria.walk_measured_stride` | `audio.sfx.boot_yield_step_soft` |
| 32 | `inter.practical.command_stay_guard_spot` | 指令同伴原地等候（STAY） | `practical_request` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | Alt + 2 或 R -> 【3·P1·2 在此等候】 | 3 | ✓ | `anim.shared.polite_step_back_camp` | `audio.sfx.boot_yield_step_soft` |
| 33 | `inter.practical.command_wait_at_camp` | 让同伴先行回营地歇息 | `practical_request` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | Alt + 3 或 R -> 【3·P1·3 回营地休整】 | 15 | ✓ | `anim.shared.ai_offline_local_steady` | `audio.sfx.boot_yield_step_soft` |
| 34 | `inter.practical.rescue_downed_channel` | 贴近长按引导抢救倒地同伴 | `practical_request` | 艾莉娅 / 艾姆柏 / 莉拉 | `sneak_right_click` | 3.0 格内长按 H（无障碍支持单按锁存引导） | 2 | ✓ | `anim.shared.rescue_stabilize_hold` | `audio.sfx.rescue_channel_tick` |
| 35 | `inter.practical.call_teammate_stabilize` | 呼唤存活队友稳伤或掩护侧翼 | `practical_request` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | V（救援掩护指令键）或 R -> 【4·P1·4 护卫/稳伤】 | 5 | ✓ | `anim.shared.rescue_shield_flank` | `audio.sfx.combat_interrupt_alert` |
| 36 | `inter.practical.casual_camp_medical_aid` | 给营地休养同伴递药助康 | `practical_request` | 艾莉娅 / 艾姆柏 / 莉拉 | `item_offer_right_click` | 营地持热食/药水按 R -> 【5·P2·2 照料休养】 | 60 | ✓ | `anim.shared.rescue_recovery_stand` | `audio.sfx.rescue_complete_breath` |
| 37 | `inter.practical.swap_active_companion_safely` | 无缝换班小队随行人员 | `practical_request` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【小队名册换班】或营地提灯右键 | 30 | — | `anim.aria.pass_map_sheet` | `audio.sfx.parchment_smooth` |
| 38 | `inter.practical.brief_camp_companion_truthfully` | 向留守营地同伴同步野外见闻 | `practical_request` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【同步近日见闻】 | 60 | — | `anim.aria.unfold_field_map` | `audio.sfx.parchment_unfold` |
| 39 | `inter.practical.request_retreat_line_check` | 请同伴探查周边退路与虚土 | `practical_request` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | R -> 【4·P1·2 核查退路】 | 30 | — | `anim.shared.staff_tap_ground` | `audio.sfx.brass_compass_tick` |
| 40 | `inter.practical.request_torch_and_dark_scan` | 请同伴斜倾提灯探照暗角 | `practical_request` | 艾姆柏 / 艾莉娅 / 莉拉 | `right_click_radial` | R -> 【4·P1·3 提灯前照】 | 20 | ✓ | `anim.ember.lantern_tilt_share` | `audio.sfx.ember_lantern_clink` |
| 41 | `inter.practical.request_cross_reference_notes` | 并排互校两份实证文献记录 | `practical_request` | 莉拉 / 艾莉娅 / 艾姆柏 | `dialogue_button` | K -> 【线索桌 -> 双证互校】 | 30 | — | `anim.lyra.inspect_atlas_frost` | `audio.sfx.charcoal_pencil_sketch` |
| 42 | `inter.practical.toggle_companion_mute_courtesy` | 切换静音免打扰陪伴模式 | `practical_request` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | M 或 R -> 【7·P2·1 静音免打扰开关】 | 2 | ✓ | `anim.shared.ai_silence_companion_present` | `null` |
| 43 | `inter.refusal.travel_disagreement_refuse` | 明确拒绝急行或涉险远征提议 | `refusal_boundary` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【拒绝此行 / 改看本地稳妥方案】 | 30 | — | `anim.aria.pass_map_sheet` | `audio.voice.aria.disagreement_breath` |
| 44 | `inter.refusal.decline_quest_offer_cleanly` | 干脆婉拒当前支线委托 | `refusal_boundary` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【这回先不接了】 | 30 | — | `anim.aria.wax_seal_map_camp` | `audio.sfx.parchment_fold_tense` |
| 45 | `inter.refusal.postpone_for_sandbox_build` | 暂缓前路大事专心建家过日子 | `refusal_boundary` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | R -> 【6·P1·1 这阵子先自由过日子】 | 60 | — | `anim.shared.ai_offline_local_steady` | `audio.voice.aria.camp_relief_sigh` |
| 46 | `inter.refusal.decline_romance_stay_friends` | 温和婉拒恋爱并划定挚友界限 | `refusal_boundary` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【私密谈话 -> 我想一直做挚友】 | 60 | — | `anim.aria.touch_star_clasp` | `audio.sfx.atlas_leather_close` |
| 47 | `inter.refusal.request_pace_slowdown` | 请求把相处节奏再放慢些 | `refusal_boundary` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | R -> 【6·P1·2 节奏放慢些】 | 60 | — | `anim.lyra.mug_slide_polite_gap` | `null` |
| 48 | `inter.refusal.disable_romance_mid_run` | 中途关闭当前旅途的恋爱路线开关 | `refusal_boundary` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | Esc -> 【星图协会设置 -> 恋爱路线开关】 | 60 | — | `anim.aria.check_compass` | `audio.sfx.rel_stage_hearth_chime` |
| 49 | `inter.refusal.end_romance_respectfully` | 坦诚提出和平分手并留出空间 | `refusal_boundary` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【私密谈话 -> 坦诚谈分开】 | 300 | — | `anim.shared.polite_step_back_camp` | `audio.voice.aria.disagreement_breath` |
| 50 | `inter.refusal.opt_out_memorial_ritual` | 无负罪感跳过哀悼仪式直接上路 | `refusal_boundary` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | 纪念匣界面选择 【3 · 不办仪式，收妥装备继续】 | 30 | ✓ | `anim.shared.camp_homecoming_pause` | `audio.amb.solo_wind_lantern` |
| 51 | `inter.refusal.keep_default_pronoun_ni` | 礼貌回绝昵称沿用默认“你” | `refusal_boundary` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【称呼偏好 -> 就叫‘你’挺好】 | 60 | — | `anim.aria.dry_chuckle_nod` | `null` |
| 52 | `inter.refusal.halt_unsafe_companion_experiment` | 果断拉闸制止同伴高危硬试 | `refusal_boundary` | 艾姆柏 / 艾莉娅 / 莉拉 | `sneak_right_click` | R -> 【6·P1·3 立刻叫停实验】 | 120 | — | `anim.ember.lever_lock_twohand` | `audio.sfx.steam_valve_hiss` |
| 53 | `inter.trust.start_cooling_breather` | 冲突后主动提议先冷静缓一拍 | `trust_repair` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【修补与沟通 -> 先各自冷静一会儿】 | 1200 | — | `anim.shared.polite_step_back_camp` | `audio.voice.aria.disagreement_breath` |
| 54 | `inter.trust.offer_honest_apology_step1` | 不找借口开口坦诚道歉（修复段一） | `trust_repair` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【修补与沟通 -> 认真认账道歉】 | 600 | — | `anim.aria.dialogue_attentive_lean` | `audio.voice.lyra.contemplative_hum` |
| 55 | `inter.trust.fulfill_repair_pledge_step2` | 以实际守约兑现修复承诺（修复段二） | `trust_repair` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | R -> 【6·P1·4 核验守约完成】 | 600 | — | `anim.aria.check_compass` | `audio.sfx.rel_stage_hearth_chime` |
| 56 | `inter.trust.acknowledge_companion_apology` | 回应同伴的坦诚道歉与改进 | `trust_repair` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【收下歉意 / 聊清下次规矩】 | 300 | — | `anim.aria.pass_map_sheet` | `audio.voice.ember.wrench_breath_intake` |
| 57 | `inter.trust.post_endangerment_checkup` | 惊险脱困后坐下复盘撤退线 | `trust_repair` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 营地旁按 R -> 【6·P1·5 战后复盘商议】 | 1200 | — | `anim.shared.rescue_recovery_stand` | `audio.sfx.rescue_complete_breath` |
| 58 | `inter.trust.reaffirm_respected_boundary` | 守界冷静期后平实确认彼此界限 | `trust_repair` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【修补与沟通 -> 确认界限仍稳妥】 | 1800 | — | `anim.lyra.hat_brim_tilt_listen` | `audio.sfx.rel_stage_hearth_chime` |
| 59 | `inter.trust.estranged_first_clear_talk` | 疏离冷场后坐下把话说开 | `trust_repair` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【坐下把先前心结摊开谈】 | 1800 | — | `anim.ember.goggles_remove_table` | `audio.voice.lyra.memory_chill_intake` |
| 60 | `inter.trust.mutual_reunion_check_in` | 分手冷静后共饮热茶坦诚叙旧 | `trust_repair` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【私密谈话 -> 平等重谈近况】 | 600 | — | `anim.aria.campfire_pour_tea` | `audio.sfx.tin_mug_clink_warm` |
| 61 | `inter.show.unexpected_relic_check` | 出示意外遗物进行实证检验 | `show_equipment` | 艾莉娅 / 艾姆柏 / 莉拉 | `item_offer_right_click` | 手持奇物/遗物按 R -> 【5·P2·3 出示验物（不交出原物）】 | 15 | — | `anim.shared.relic_inspect_empirical` | `audio.sfx.relic_anomaly_ping` |
| 62 | `inter.show.field_memory_evidence` | 营地重亮野外实证拓片触发记忆回调 | `show_equipment` | 艾莉娅 / 艾姆柏 / 莉拉 | `item_offer_right_click` | 营地手持共绘草图/物证按 R -> 【5·P2·4 摊开共同物证】 | 180 | — | `anim.aria.check_compass` | `audio.motif.memory_callback_echo` |
| 63 | `inter.show.verify_unknown_mod_recipe` | 持物向同伴核验此界可用制法 | `show_equipment` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 持物品按 K -> 【核验此界已知制法】 | 10 | — | `anim.ember.ai_tool_think_caliper` | `audio.voice.lyra.contemplative_hum` |
| 64 | `inter.show.check_armor_and_shield_wear` | 出发前请同伴目检护甲与盾牌损耗 | `show_equipment` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | R -> 【5·P2·5 检查护甲余量】 | 120 | — | `anim.ember.wrench_tap_check` | `audio.sfx.ember_wrench_ping` |
| 65 | `inter.show.present_untrusted_book_or_note` | 请同伴以审慎边界查验来路不明书页 | `show_equipment` | 艾莉娅 / 艾姆柏 / 莉拉 | `item_offer_right_click` | 持书本按 R -> 【5·P2·6 共同审阅（防骗查验）】 | 30 | — | `anim.aria.ai_tool_think_satchel` | `audio.sfx.parchment_unfold` |
| 66 | `inter.show.aria_show_compass_deviation` | 拿随身指南针与艾莉娅罗盘并排对针 | `show_equipment` | 艾莉娅 | `item_offer_right_click` | 持铁针指南针按 R -> 【5·P3·1 与艾莉娅对针】 | 60 | — | `anim.aria.check_compass` | `audio.sfx.brass_compass_tick` |
| 67 | `inter.show.ember_calibrate_mining_tool` | 请艾姆柏帮忙看看矿镐配重与握柄 | `show_equipment` | 艾姆柏 | `item_offer_right_click` | 持矿镐工具按 R -> 【5·P3·2 艾姆柏看手艺】 | 180 | — | `anim.ember.goggles_caliper_measure` | `audio.sfx.ember_wrench_ping` |
| 68 | `inter.show.lyra_cross_check_portrait_or_seal` | 私下向莉拉出示古版肖像账单或密印 | `show_equipment` | 莉拉 | `dialogue_button` | K -> 【线索展示 -> 出示协会密件】 | 300 | — | `anim.lyra.crystal_dim_flinch` | `audio.sfx.lyra_crystal_drop_dissonance` |
| 69 | `inter.show.compare_portable_survey_beacon` | 核验便携测绘信标安全落脚平地 | `show_equipment` | 艾莉娅 / 艾姆柏 / 莉拉 | `item_offer_right_click` | 持便携信标按 R -> 【5·P3·3 测量 3×3 展开位】 | 15 | ✓ | `anim.shared.deploy_portable_beacon` | `audio.sfx.beacon_tripod_click` |
| 70 | `inter.show.show_memorial_keepsake_case` | 向幸存同伴展示便携遗物纪念匣 | `show_equipment` | 艾莉娅 / 艾姆柏 / 莉拉 | `item_offer_right_click` | 持纪念匣按 R -> 【5·P3·4 给同伴看看】 | 300 | ✓ | `anim.shared.camp_homecoming_pause` | `audio.motif.quiet_remembrance` |
| 71 | `inter.inspect.tour_shelter_and_roof` | 带同伴参观自己盖的小屋与屋檐 | `inspect_build` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 屋内按 R -> 【8·P1·1 看这间屋子】 | 300 | — | `anim.aria.unfold_field_map` | `audio.voice.aria.dry_chuckle` |
| 72 | `inter.inspect.review_redstone_or_mod_rig` | 请同伴端详红石或奇械装置布局 | `inspect_build` | 艾姆柏 / 艾莉娅 / 莉拉 | `right_click_radial` | 装置旁按 R -> 【8·P1·2 看这套机关】 | 300 | — | `anim.ember.goggles_caliper_measure` | `audio.sfx.ember_goggles_click` |
| 73 | `inter.inspect.examine_mine_shaft_safety` | 检视玩家矿道巷壁与火把退路 | `inspect_build` | 艾姆柏 / 艾莉娅 / 莉拉 | `right_click_radial` | 矿井口按 R -> 【8·P1·3 查验矿井】 | 300 | — | `anim.shared.mine_marker_torch_check` | `audio.sfx.ember_lantern_clink` |
| 74 | `inter.inspect.admire_farm_and_animal_pen` | 带同伴逛逛自己种的田与牧栏 | `inspect_build` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 农田旁按 R -> 【8·P1·4 看这片田】 | 300 | ✓ | `anim.aria.dry_chuckle_nod` | `audio.amb.overworld_breeze_grass` |
| 75 | `inter.inspect.check_camp_hearth_and_chairs` | 请同伴认准并登记这处新营地 | `inspect_build` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 火堆旁按 R -> 【8·P1·5 设为小队营地】 | 30 | — | `anim.shared.leave_flint_and_salt` | `audio.amb.hearth_embers_soft` |
| 76 | `inter.inspect.inspect_bridge_or_skywalk` | 请同伴查看高空桥面宽度与护栏 | `inspect_build` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 桥头按 R -> 【8·P1·6 查桥面通行】 | 120 | — | `anim.shared.sneak_cliff_edge_brace` | `audio.sfx.boot_yield_step_soft` |
| 77 | `inter.inspect.inspect_nether_portal_staging` | 查验跨维传送门外围落脚石台 | `inspect_build` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 传送门旁按 R -> 【8·P1·7 查传送落脚位】 | 180 | — | `anim.shared.staff_tap_ground` | `audio.amb.nether_basalt_hum` |
| 78 | `inter.inspect.name_weird_sandbox_landmark` | 邀请同伴为奇葩地标共起歪名 | `inspect_build` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 奇观旁按 R -> 【8·P1·8 给奇观起歪名】 | 600 | — | `anim.aria.circle_map_charcoal` | `audio.voice.aria.dry_chuckle` |
| 79 | `inter.camp.invite_sit_hearth` | 邀请同伴在营火旁并肩坐下 | `camp_invite` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 火堆旁按 R -> 【7·P1·1 坐下歇会儿】 | 120 | ✓ | `anim.shared.sit_campfire_quiet` | `audio.amb.campfire_rain_silence` |
| 80 | `inter.camp.invite_walk_ten_paces_private` | 邀某位同伴走到火堆外十步私聊 | `camp_invite` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | K -> 【走到火堆外十步单聊】 | 180 | ✓ | `anim.shared.polite_step_back_camp` | `audio.amb.overworld_breeze_grass` |
| 81 | `inter.camp.invite_share_hot_tea_mug` | 营火边一起烫杯倒一壶热茶 | `camp_invite` | 莉拉 / 艾莉娅 / 艾姆柏 | `right_click_radial` | 营火旁按 R -> 【7·P1·2 邀约共饮热茶】 | 1800 | ✓ | `anim.lyra.preheat_two_mugs` | `audio.sfx.camp_tea_pour_quiet` |
| 82 | `inter.camp.invite_roast_chestnuts_by_embers` | 余灰边邀同伴一起烘剥栗子 | `camp_invite` | 艾姆柏 / 艾莉娅 / 莉拉 | `right_click_radial` | 夜间营火旁按 R -> 【7·P1·3 炭灰烘栗子】 | 1800 | ✓ | `anim.ember.chestnut_pass` | `audio.amb.hearth_embers_soft` |
| 83 | `inter.camp.invite_barley_stew_dinner` | 招呼在场全员同吃热大麦炖汤 | `camp_invite` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 营火旁按 R -> 【7·P1·4 开饭喝热汤】 | 3600 | ✓ | `anim.aria.campfire_pour_tea` | `audio.motif.trio_camp_hearth` |
| 84 | `inter.camp.invite_dry_soaked_gear_under_eave` | 下雨时招呼同伴进屋檐避雨烘衣 | `camp_invite` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 雨天檐下按 R -> 【7·P1·5 进棚避雨烤衣】 | 600 | ✓ | `anim.shared.listen_to_rain` | `audio.amb.campfire_rain_silence` |
| 85 | `inter.camp.invite_rest_on_bedroll_or_bench` | 让同伴先去铺盖边安心打盹歇息 | `camp_invite` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 营地铺盖旁按 R -> 【7·P1·6 你先躺下歇着】 | 300 | ✓ | `anim.shared.sleep_bedroll_lie` | `audio.amb.night_crickets_wind` |
| 86 | `inter.camp.invite_stargaze_or_cloudwatch` | 邀同伴一起抬头看云或看星发呆 | `camp_invite` | 莉拉 / 艾莉娅 / 艾姆柏 | `right_click_radial` | 露天安全处按 R -> 【7·P1·7 并肩看天歇会儿】 | 1800 | ✓ | `anim.shared.look_up_sky` | `audio.motif.atlas_horizon_epilogue` |
| 87 | `inter.camp.propose_optional_nickname_talk` | 营地闲坐时商议可选平级称呼 | `camp_invite` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【称呼设定 -> 选定或恢复“你”】 | 300 | — | `anim.aria.dry_chuckle_nod` | `audio.sfx.rel_stage_hearth_chime` |
| 88 | `inter.camp.invite_disclose_bond_to_party` | 显式决定是否向小队公开私密关系 | `camp_invite` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【小队隐私 -> 共同公开关系（可选）】 | 600 | — | `anim.aria.touch_star_clasp` | `audio.sfx.clasp_metal_tap` |
| 89 | `inter.camp.invite_night_watch_shift_swap` | 深夜走去提灯旁接替守夜班次 | `camp_invite` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 夜间营火按 R -> 【7·P1·8 换我守下半夜】 | 1800 | ✓ | `anim.shared.night_watch_seated` | `audio.amb.night_crickets_wind` |
| 90 | `inter.camp.invite_memorial_cairn_visit` | 重访纪念平石添一块干火石 | `camp_invite` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 纪念石旁按 R -> 【7·P2·2 留火石致意】 | 3600 | ✓ | `anim.shared.leave_flint_and_salt` | `audio.sfx.memorial_flint_tag_place` |
| 91 | `inter.leave.graceful_mid_chat_pause` | 对话中途体面停下改日再续 | `leave_mid_conversation` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | Esc 或直接转身走开超过 6 格 | 0 | ✓ | `anim.shared.polite_step_back_camp` | `audio.sfx.parchment_smooth` |
| 92 | `inter.leave.combat_priority_abort_chat` | 遇敌接战瞬时打断对话切入防卫 | `leave_mid_conversation` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | 任意战斗攻击键 / Esc / 冲刺键 | 0 | ✓ | `anim.shared.combat_brace_alert` | `audio.sfx.combat_interrupt_alert` |
| 93 | `inter.leave.switch_to_inventory_or_craft` | 开箱合成时暂停对话并主动侧步让位 | `leave_mid_conversation` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | 打开背包 E 或右键箱子/工作台 | 3 | ✓ | `anim.shared.sidestep_yield` | `audio.sfx.boot_yield_step_soft` |
| 94 | `inter.leave.defer_heavy_story_topic` | 暂停沉重剧情话题留待改日续谈 | `leave_mid_conversation` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | 剧情选项常驻末位 【今天先歇口，改天再接着聊】 | 60 | — | `anim.aria.wax_seal_map_camp` | `audio.sfx.atlas_leather_close` |
| 95 | `inter.leave.step_away_during_private_talk` | 私密谈话中途从容回到主营地 | `leave_mid_conversation` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | K -> 【先回火堆边】或走回营地中心 | 15 | ✓ | `anim.shared.polite_step_back_camp` | `null` |
| 96 | `inter.leave.close_crystal_call_mid_line` | 远程晶石通话中途挂断收包 | `leave_mid_conversation` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | 切换快捷栏物品或按 Esc | 3 | ✓ | `anim.shared.hold_resonance_crystal` | `audio.sfx.crystal_chime_contact` |
| 97 | `inter.leave.mute_and_read_log_quietly` | 谈话中静音转入静默文字日志 | `leave_mid_conversation` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | 对话界面按 M（静音切文字日志） | 2 | ✓ | `anim.shared.ai_silence_companion_present` | `null` |
| 98 | `inter.leave.rescue_priority_drop_everything` | 队友倒地瞬时抛开对话冲锋施救 | `leave_mid_conversation` | 艾莉娅 / 艾姆柏 / 莉拉 | `dialogue_button` | 冲向倒地脉冲信标 / 按 V 应急切换 | 0 | ✓ | `anim.shared.rescue_interrupted_recoil` | `audio.sfx.downed_beacon_pulse` |
| 99 | `inter.quiet.wordless_nod_and_handwarmer` | 营火旁无声颔首与温杯陪伴 | `quiet_companionship` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | N -> 1【无声递温杯】或 R -> 【7·P2·3 无声坐一会儿】 | 300 | ✓ | `anim.shared.ai_silence_companion_present` | `audio.voice.shared.companionable_silence_beat` |
| 100 | `inter.quiet.listen_to_rain_together` | 棚下并肩不说话听整场雨 | `quiet_companionship` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | N -> 2【檐下静听雨】或 R -> 【7·P2·4 安静听雨】 | 1800 | ✓ | `anim.shared.listen_to_rain` | `audio.amb.campfire_rain_silence` |
| 101 | `inter.quiet.watch_fourbeat_waterwheel` | 无言并肩听顺畅水车四拍声 | `quiet_companionship` | 艾姆柏 / 艾莉娅 / 莉拉 | `sustained_gaze` | N -> 3【并肩听水车】 | 1200 | ✓ | `anim.shared.sit_campfire_quiet` | `audio.motif.ember_hearth_fourbeat` |
| 102 | `inter.quiet.press_leaf_without_words` | 安静陪莉拉压平一夹普通树叶 | `quiet_companionship` | 莉拉 | `right_click_radial` | N -> 4【陪莉拉压叶】或 R -> 【7·P2·5 安静压树叶】 | 1200 | ✓ | `anim.lyra.stitch_notebook_firelight` | `audio.sfx.charcoal_pencil_sketch` |
| 103 | `inter.quiet.shoulder_space_after_loss` | 失伴之夜隔半步安静陪在活伴侣身旁 | `quiet_companionship` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | N -> 5【失伴静陪身旁】或 R -> 【7·P2·6 安静陪在身旁】 | 1800 | ✓ | `anim.shared.camp_homecoming_pause` | `audio.amb.memorial_cold_hearth` |
| 104 | `inter.quiet.lantern_escort_silent_walk` | 深巷夜路切换无声提灯静走 | `quiet_companionship` | 艾姆柏 / 艾莉娅 / 莉拉 | `right_click_radial` | N -> 6【无声行军灯态】 | 60 | ✓ | `anim.ember.lantern_tilt_share` | `audio.amb.cinderhearth_mine_drip` |
| 105 | `inter.quiet.midnight_tea_silence_toast` | 夜深熄灯前隔空举杯无声道晚安 | `quiet_companionship` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | N -> 7【夜深无声碰杯】或 R -> 【7·P2·7 无声举杯晚安】 | 1800 | ✓ | `anim.shared.sip_warm_cup` | `audio.sfx.tin_mug_clink_warm` |
| 106 | `inter.quiet.dawn_hearth_first_light` | 清晨灶火边无言同伸懒腰迎天亮 | `quiet_companionship` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | N -> 8【清晨同伸懒腰】 | 1800 | ✓ | `anim.shared.morning_stretch` | `audio.amb.overworld_breeze_grass` |
| 107 | `inter.craft.co_check_stop_lever_before_run` | 与艾姆柏开机前联手核验停机闸 | `shared_craft` | 艾姆柏 | `sneak_right_click` | 机关旁按 R -> 【8·P2·1 试车前复检停机闸】 | 600 | — | `anim.ember.lever_lock_twohand` | `audio.sfx.ember_wrench_ping` |
| 108 | `inter.craft.co_annotate_honest_field_map` | 与艾莉娅同桌共绘实线与退路图 | `shared_craft` | 艾莉娅 | `right_click_radial` | 测绘桌旁按 R -> 【8·P2·2 并肩补绘测绘图】 | 600 | — | `anim.aria.circle_map_charcoal` | `audio.sfx.charcoal_pencil_sketch` |
| 109 | `inter.craft.co_bind_ordinary_days_notebook` | 帮莉拉压纸穿线装订日常小抄本 | `shared_craft` | 莉拉 | `right_click_radial` | 营火旁按 R -> 【8·P2·3 一起订小抄本】 | 900 | — | `anim.lyra.stitch_notebook_firelight` | `audio.sfx.charcoal_pencil_sketch` |
| 110 | `inter.craft.mend_torn_gear_and_straps` | 营火旁搭手修补皮带与斗篷脱线 | `shared_craft` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 营火旁按 R -> 【8·P2·4 互相缝补带扣】 | 1800 | ✓ | `anim.lyra.stitch_notebook_firelight` | `audio.amb.hearth_embers_soft` |
| 111 | `inter.craft.brew_winter_pear_and_herb_pot` | 一起照看铜壶慢熬甘草梨汤 | `shared_craft` | 艾姆柏 / 艾莉娅 / 莉拉 | `right_click_radial` | 灶炉旁按 R -> 【8·P2·5 熬一壶驱寒热汤】 | 1800 | ✓ | `anim.aria.campfire_pour_tea` | `audio.sfx.ember_kettle_whistle_clean` |
| 112 | `inter.craft.rub_carved_stone_with_charcoal` | 协同用炭块为石刻或铜环做拓片 | `shared_craft` | 莉拉 / 艾莉娅 / 艾姆柏 | `sneak_right_click` | 刻碑旁按 R -> 【8·P2·6 合作炭拓】 | 30 | — | `anim.shared.calibrate_meridian_ring` | `audio.sfx.charcoal_rubbing_stone` |
| 113 | `inter.craft.oil_lantern_and_clean_lens` | 帮艾姆柏擦清提灯煤灰与护目镜片 | `shared_craft` | 艾姆柏 | `right_click_radial` | 营地桌旁按 R -> 【8·P2·7 搭手清灯擦镜】 | 1200 | ✓ | `anim.ember.lantern_clean_soot` | `audio.sfx.ember_lantern_clink` |
| 114 | `inter.craft.archive_camp_notes_for_solo_log` | 将今日公共实证归档至营地公用图册 | `shared_craft` | 艾莉娅 / 艾姆柏 / 莉拉 | `right_click_radial` | 公册旁按 R -> 【8·P2·8 抄录营地公册】 | 300 | — | `anim.aria.wax_seal_map_camp` | `audio.sfx.parchment_smooth` |

---

## 五、可游玩纵切面（`PLAYABLE_SLICE.md` v1.1.0）八拍交互全流程演练

本节严格对齐 [PLAYABLE_SLICE.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/slice/PLAYABLE_SLICE.md) `v1.1.0`（主轨：Beat 1–3 招募艾莉娅为唯一 `active_follower`、Beat 4–8 连贯单人搭档通玩，另附三人扩展分支）与两项端到端变体演练全部 `inter.*` 锚点：

### 1. 主线八拍、便携信标入口与战斗打断救援变体（`adventure` 难度 · 全目标 `$target_companion` 支持）

| 拍次 | 触发的 `inter.*` 交互 | 玩家操作与防误触保护 | 同伴非语言反馈与跨模块耦合 |
|---:|---|---|---|
| **Beat 1 · 初遇调谐** | `inter.practical.crystal_tune_contact` | 手持 `prop.resonance_crystal` 长按 `Shift+右键` `350ms`（或按 `K`）；兼容固定哨所与 `pro.node.portable_camp_fallback` 便携营地入口 | `anim.shared.hold_resonance_crystal` + `audio.sfx.crystal_chime_contact`；此时 0 人入队（不要求 `party_contains`），对接 `dlg.multi.slice_first_contact_crystal` |
| **Beat 2 · 路线选择** | （序章节点推进，不强插交互锁） | 自由勘测/修机/解星符或便携信标调谐（仅展示异常刻度，不剧透 `360/13`）；在 `pro.node.reconverge_select` 自主选伴 | 机会归一化计算后尊重玩家自选；保持 `correspondence_only` 直至 Beat 3 结营 |
| **Beat 3 · 招募初夜** | `inter.practical.confirm_partner_travel` | 在 `AriaDialogueScreen` 明确点击【确认同行出发】（遵循意图门禁，不复用 `J` 召回键） | 严格校验 `hasExplicitMovementIntent` 后对 `$target_companion`（主轨为艾莉娅）解锁 `active_follower` + 写入 `FOLLOW`；对接 `pro.ending.first_evening_aria` / `anim.aria.pass_map_sheet` |
| **Beat 4 · 意外遗物** | `inter.show.unexpected_relic_check` | 手持未知遗物或异制奇物按 `Shift + 右键`（或 `R -> 5·P2·3`），只读不交出原物 | 主轨单人对艾莉娅（三人扩展切换 `party.scene.trio_caravan_relic_audit`）；触发 `dyn.tpl.relic_unexpected_find_verify` 与 `dlg.aria.slice_relic_unverified`；离线/未查明则诚实停在“暂未验明”而不编造；`anim.shared.relic_inspect_empirical` |
| **Beat 5 · 旅行分歧** | `inter.refusal.travel_disagreement_refuse` | 对话界面点击【拒绝此行 / 改看本地稳妥方案】 | **零扣分（且 `$target_companion` `respect +3`）**；遵守 `CRIT-006` 绝不复用 Ch.4 `hide_map_crease`，改为 `anim.aria.check_compass` → `anim.shared.breath_exhale_disagree` → `anim.aria.pass_map_sheet` + `audio.voice.aria.disagreement_breath`，只用手头现存材料改订本地可行计划 |
| **Beat 6 · 救援打断变体** | 1) `inter.leave.combat_priority_abort_chat`<br>2) `inter.leave.rescue_priority_drop_everything`<br>3) `inter.practical.call_teammate_stabilize`<br>4) `inter.practical.rescue_downed_channel` | **演练过程**：伏击突发时聊天毫秒瞬断（Rank 10） → 同伴（主轨艾莉娅；全组任一 `$target_companion` 均有效）合法受击 `downed`（600 ticks / 30s 倒数，色盲双编码方向脉冲） → 若三人分支可按 `V` / `4·P1·4` 呼唤存活队友护翼或半速稳伤（`0.5x`，上限 `+15s`） → 玩家 3.0 格内按住 **`H`**（支持单按锁存）或对倒地目标长按 `Shift+右键` 引导施救（已彻底避开 `F` 副手与 `R` 轮盘；`halt_hand_sign_freeze` 严禁拦截 `downed` 目标）。**第 `1.4s` 遭击退**：读条清零（`anim.shared.rescue_interrupted_recoil`），**600 tick 剩余倒计时不扣不重置**；`Esc` 暂停/卡顿即刻冻结保状态 → 清怪二进 2.0s 持食拉起（`set_companion_state($target_companion, "injured")`） | 100% 本地确定性运行（`local_zero_cost`，`0` 云端调用）；对接 `dlg.aria.slice_rescue_callout` / `dlg.multi.slice_interrupted_rescue` / `anim.shared.rescue_stabilize_hold` / `audio.sfx.rescue_channel_tick`；脱险回营衔接 `life.camp.post_rescue_recovery` |

### 2. 零云端静谧营地、体面退场与记忆回调变体（Beats 7–8 · `offline_mode: true`, `llm_calls: 0`）

| 拍次 | 触发的 `inter.*` 交互 | 玩家操作与防误触保护 | 静默、隐私隔离与实证回调保证 |
|---:|---|---|---|
| **Beat 7 · 邀坐、静默与中途退场** | 1) `inter.camp.invite_sit_hearth`<br>2) `inter.quiet.wordless_nod_and_handwarmer`<br>3) `inter.leave.graceful_mid_chat_pause` | 1) 雨夜营火旁按 `R -> 7·P1·1` 并肩坐下（抢占低优 `life.camp.rain_return_dry_out`）<br>2) 按 **`N -> 1`** 或 `R -> 7·P2·3` 触发纯静默温杯点头<br>3) 任何交谈随时按 **`Esc`** 或走开 `>6` 格停聊（若开箱合成则 `switch_to_inventory_or_craft` 主动侧步让位） | 100% 离线零云端；`allows_silence: true`，静音（`muted=true`）仅停发声不锁玩家主动文本/日志查看；中途退场保持断点、**`delta_rel: 0`**、零负罪台词；若三人分支下有留守同伴在营，触发 `life.camp.at_camp_companion_unknowing_welcome` |
| **Beat 8 · 实证记忆回调与留守隔离** | `inter.show.field_memory_evidence`（配合 `inter.practical.brief_camp_companion_truthfully`） | 几日后在营地手持先前共同改线的地图草稿或实证物证按 `R -> 5·P2·4` 展示 | 1. **主轨共同经历 vs 独立记录严格区分**：主轨同行亲历（`dyn.mem.travel_refusal_plan_revised` / `interrupted_rescue_witnessed` / `relic_reassessed_with_evidence`）对接 `dlg.aria.slice_memory_callback`，绝不与未同行单人注记混列冲突；<br>2. **留守与隐私隔离**：仅当次旅途亲历见证者会自然回顾（留守同伴需玩家先通过 `brief_camp_companion_truthfully` 告知后方知情）；全部 `18` 条 `pair_private` 交互由 `party_contains` / `private_walk_active` 阻断偷听与群聊泄漏 |

---

## 六、现有代码合同映射与工程待办（Engineering Backlog）

严格对齐 [runtime_mapping.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/runtime_mapping.md) 与只读代码审查：

| 现有仓库契约 / 类文件 | 已观察能力（`v1.0.0` 基线） | `narrative-v1` 交互层工程需求（归口 `eng.p1.interaction_radial_and_life_ai`） |
|---|---|---|
| `AriaCompanionEntity.mobInteract()` | 主手右键直接触发 `McRegistrationHooks.triggerDialogueOpen()` 并调用 `triggerLookAtPlayer(80)` | 升级为区分**短按轻点 / 长按 `250ms` 轮盘 / `Shift+右键` 交互（严格穿透待放方块、护盾、食药消耗品与容器方块，优先让位倒地救援）** |
| `AriaClientKeybinds.java` | 已注册 `OPEN_DIALOGUE_KEY`（`K`）与 `SUMMON_OR_CALL_KEY`（`J`），并在 `mc.screen != null` 时暂停 | `SUMMON_OR_CALL_KEY`（`J`）严格增设 **`KeyModifier.NONE` 校验**以免撞击组合键；增量注册 `R`（分页 8 扇区轮盘 + `Tab`/`←`/`→` 翻页 + `1–8` 选槽）、`Alt+1/2/3`（`FOLLOW`/`STAY`/回营）、`Alt+X`（急停，绝不用 `Shift+J`）、`Alt+G`（`1–6` 注视短表）、`Shift+Alt+G`（标险）、`N`（`1–8` 静默短表）、`M`（静音）、`V`（稳伤护卫）、`H`（长按/单按锁存救援，绝不用 `F` 副手键） |
| `ActionAllowlist.java` & `AllowedActionType.java` | 严格白名单 `NONE`, `FOLLOW`, `STAY`, `LOOK_AT_PLAYER` 与 `hasExplicitMovementIntent()` | 保持 100% 兼容不变：`inter.practical.confirm_partner_travel`、`command_follow_explicit`、`command_stay_guard_spot`、`halt_hand_sign_freeze` 强制携带 `requires_explicit_player_intent: true` 与 `$target_companion` 动态解析 |
| `AriaDialogueScreen.java` | 私密对话叠加层，支持文本输入与取消 | 扩展常驻底部【先歇笔 / Esc 零负罪感退出】、物品展示预览栏（只读不吞物）、色盲友好救援/静音指示标，以及 `pair_private` 对话时的 `flag.party.private_walk_active` 8–12 格营地空间礼让信号 |

---

## 七、自检与验证结论（Wave 5 修订核对）

- **交付路径**：
  - [PLAYER_INTERACTIONS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/interactions/PLAYER_INTERACTIONS.md)（`v1.1.0`）
  - [player_interactions.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/interactions/player_interactions.json)
- **唯一计数**：`114` 条原始记录 / `114` 条唯一记录 / `0` 排除重复或参数换皮（`12/12` Schema 类别全部覆盖，远超 `>= 104` / `>= 100` 门坎）。
- **Wave 5 缺陷闭环核查**：
  - **`GP-001`**：全量多同伴共享单目标 `effects` 与目标条件谓词已参数化为 `"$target_companion"`（仅 `shared_camp_snack_pass` 与全域禁用 `disable_romance_mid_run` 按设计覆盖三人），彻底消除 `char.aria` 硬编码偏置；
  - **`GP-002` & `GP-007`**：彻底移除 `F`/`R` 救援冲突与 `J`/`Shift+J`/`Ctrl+J` 指令冲突，`halt_hand_sign_freeze` 加装 `not downed` + `250ms` 长按与方/食药透传护栏，`Alt+G -> 1–6` 与 `N -> 1–8` 全量消歧；`68` 项轮盘绑位拆入 `12` 个上下文过滤子页（**每页严格 `<= 8` 槽**）；
  - **`IMM-004` / `IMM-006` / `IMM-007` / `IMM-008` / `CRIT-006` / `CRIT-017`**：纵切面编号严格对齐 `PLAYABLE_SLICE.md` `v1.1.0` Beats 1–8（Beat 5 移除 `hide_map_crease`、Beat 8 对齐改线实证图页而非 13 缺口拓片），全表零 4th-wall 模组/存档用语，全部 `18` 条 `pair_private` 交互落地无重复 `party_contains`/`private_walk_active` 隔离门控，莉拉干叶赠礼同步更名为 `inter.gift.lyra_pressed_fern_leaf`（`细羽蕨叶` 对齐个人第八章星边书签），并修正艾莉娅右手拨辫/左手持罗盘手部动作链。
- **引用完整性**：全部 `anim_ref` 绑定 `@animation-director` 冻结的 `82` 条 `anim.*` 注册 ID；全部 `audio_ref` 绑定 `@audio-director` 已落盘的 `64` 条 `audio.*` 注册 ID（9 条纯静默交互置 `null`）；与 `@companion-life` 的 `life.*` 保持零重合、零循环依赖。
