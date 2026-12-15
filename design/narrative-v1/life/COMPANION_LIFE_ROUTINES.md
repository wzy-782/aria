# 同伴生活与环境反应圣经（`life.*`）

- **负责人**：`@companion-life`
- **版本**：`narrative-v1` / 记录版本 `1.0.0`
- **机器可读内容**：[companion_life.json](companion_life.json)（`InteractionLifeBundle`，集合 ID `life.collection.companion_life_v1`，117 条 `environmental_routine` 记录）
- **生成与自检脚本**：[tools/build_companion_life.py](tools/build_companion_life.py)、[tools/verify_life.py](tools/verify_life.py)、[tools/gen_index.py](tools/gen_index.py)
- **Schema**：`schemas/interaction_life.schema.json` → `EnvironmentalRoutineRecord`

> 这是一份设计交付物。本文描述的是**提议的**本地行为与数据契约，没有任何一条已在游戏中实现或测试。离线校验通过只能证明数据结构、引用和不变量自洽，不能证明游戏里“好看”或“好用”。

---

## 一、这份圣经管什么、不管什么

`life.*` 只描述**同伴自己发起的**生活例程与环境反应：天气变了她们怎么动，回到家各自去哪个角落，玩家挂机时她们做什么，第一次看到末地时为什么一句话都不说。

它**不**描述玩家主动发起的任何互动。那些全部属于 `@interaction-designer` 的 `inter.*`（右键轮盘、潜行右键、递物、对话按钮、持续注视）。两者的边界规则：

| 维度 | `life.*`（本文） | `inter.*`（互动设计） |
|---|---|---|
| 谁发起 | 同伴自己，由本地环境信号触发 | 玩家，通过明确输入 + 防误触 |
| 成本 | 永远 `local_zero_cost`、`zero_llm_calls: true` | 可以是作者台词，也可能是选择性的云端调用 |
| 优先级 | 打断阶梯最低段（86–100） | 高于 `life.*` |
| 冲突时 | 任何 `inter.*` 触发 → 当前 `life.*` 例程立即结束并清理道具 | 不受 `life.*` 影响 |
| JSON 依赖 | 不依赖 `inter.*`（避免双向阻塞） | 可在文档中引用 `life.*` |

例子：`life.camp.fire_tending_silence`（安静添柴）是同伴自己的夜间习惯；玩家用 `inter.camp.invite_sit_hearth` 邀请某人坐到火边，就会抢占这个例程，转入互动流程。互动结束后，调度器在冷却允许时重新挑选生活例程。

---

## 二、六条设计原则

1. **沉默是一等公民。** 117 条记录里有 68 条 `prefers_silence: true`，完全没有气泡。其余 49 条最多一句，长度不超过 48 个字符，单行。沉默不是“还没写台词”，而是刻意的设计：第一次走进古城、第一次到末地、深暗之域、玩家躺下睡觉、玩家打开背包——这些时刻正确的反应就是不出声。
2. **休息永远不需要付出代价。** 挂机、走开、静音、拒绝邀请、晚归，都不会导致好感下降、不会有“你去哪了”“我等你好久”之类的台词，也不会触发任何内疚表演。对应 `rel.rule.afk_break_non_punitive`。
3. **零云端调用。** 所有生活例程都由本地确定性调度器选择、播放、取消。断网、后端宕机、模型很慢，生活例程完全不受影响（`surv.recovery.offline_backend_continuity`）。
4. **只看，不碰。** 同伴不放置方块、不破坏方块、不打开容器、不改变方块状态、不使用玩家的床/工作台/熔炉。所有“道具”都是同伴身上或手中的实体渲染。详见第六节。
5. **只知道自己看见的。** 留守营地的同伴不知道野外发生了什么（`life.camp.at_camp_companion_unknowing_welcome`）；台词里出现的数字（火把数、伤过人的模组方块）必须来自本存档的实际记录，否则改用不含数字的版本。
6. **不说破剧情。** 莉拉数星星只数到公开的十二颗；她摆两只杯子的习惯不附带解释。作者专属秘密不会在任何生活例程中出现。

---

## 三、本地调度器架构

```mermaid
flowchart LR
    S["本地感知信号<br/>flag.life.signal.* / 天气 / 时段 / 生物群系 / 维度"] --> E["资格过滤<br/>state_predicates + trigger_context"]
    E --> R["打断阶梯检查<br/>战斗/危险/救援/玩家指令/inter.* 优先"]
    R --> P["挑选<br/>同类别轮换 + 冷却 + 沉默配额"]
    P --> A["播放<br/>anim_ref + audio_ref + 可选气泡"]
    A --> C["结束或被抢占<br/>≤150ms 清理道具、恢复跟随"]
    C --> S
```

**执行位置**：每个同伴实体上一个新的 `LifeRoutineGoal`（提议），挂在 `AriaCompanionEntity.registerGoals()` 中，优先级低于现有的 `FollowOwnerGoal`（1）和 `LookAtOwnerGoal`（2），与 `SafeIdleGoal`（4）同级或替代之。不新增任何模型调用路径，也不扩展 `AllowedActionType` 的四个动作（`NONE` / `FOLLOW` / `STAY` / `LOOK_AT_PLAYER`）。

**评估频率**：每 20 tick（1 秒）评估一次资格，不是每 tick；感知信号本身由已存在的事件采集（`GameEventCapture` / `SnapshotCapture` 已有生物群系与 `timeOfDay`）加上少量新增的轻量探测提供。

**打断阶梯**（与 `@combat-behavior-designer`、`@party-designer` 对齐）：

| 档位 | 内容 | 对 `life.*` 的影响 |
|---|---|---|
| 1–10 | 引擎故障冻结（暂停、卡顿、区块卸载） | 例程冻结在当前帧，计时器暂停（`life.afk.pause_menu_freeze`） |
| 11–25 | 致命危险、战斗打断 | 立即取消，≤150ms 收起道具（`surv.rule.combat_interrupt_banter`） |
| 26–40 | 倒地/救援 | 立即取消 |
| 41–55 | 战斗中走位、归队 | 立即取消 |
| 56–70 | 玩家显式 FOLLOW / STAY | 立即取消；STAY 时允许原地的静态例程 |
| 71–85 | 编队、正在进行的对话、`inter.*` | 立即取消 |
| **86–100** | **营地例程、环境反应（本文全部记录）** | — |

**挑选规则**：

- 同一时刻每位同伴最多运行一个例程；整个队伍每 90 秒最多一句气泡（多人在场时由 `party.rule.speaker_selection_routine` 选一位，其余人只做动作）。
- 每条记录以自身 ID 作为冷却键（`cooldown_ready`）；首次发现类记录（`persist`）每个存档只触发一次，冷却状态写入实体 NBT。
- 静音（`muted: true`）时所有气泡被抑制，动作照常（`life.afk.muted_visual_only`）。
- 同一类别连续两次不选同一条记录；若资格池为空，同伴什么都不做——**绝不为了填满沉默而硬选一条**。

---

## 四、覆盖范围总览

| 类别 | 数量 | 代表记录 | 设计要点 |
|---|---|---|---|
| `home_room` 家与个人角落 | 13 | `life.home.aria_corner_sheet_airing`、`life.home.aria_chest_turn_away` | 各自有角落；玩家开箱时转开视线；屋子太挤时有人自己去门廊 |
| `camp_routine` 临时营地 | 14 | `life.camp.rain_return_dry_out`、`life.camp.morning_leave_no_trace` | 雨中回营、无营火时提灯当火心、拔营只收自己的东西 |
| `weather_reaction` 天气 | 12 | `life.weather.thunder_lyra_crystal_dim`、`life.weather.desert_rain_without_rain` | 雨/雷/雪/晴分别有不同身体反应；沙漠“下雨不落雨”的原版怪现象 |
| `optional_season_reaction` 可选季节 | 7 | `life.season.vanilla_temperature_proxy` | 仅在检测到季节模组时触发；未安装时由原版温度代理兜底 |
| `first_discovery` 首次发现 | 12 | `life.discovery.end_arrival_lyra_wordless`、`life.discovery.unknown_modded_block_crouch` | 每存档一次；两处作者指定的沉默；未知模组方块只看不碰 |
| `long_mining_trip` 长途挖矿 | 10 | `life.mining.aria_counts_torches_back`、`life.mining.player_sorts_inventory_wait` | 记退路但不插火把；指矿脉但不挖；整理背包时零打扰 |
| `fishing` 钓鱼 | 7 | `life.fishing.lyra_bobber_watch_silence`、`life.fishing.ember_rig_idea_restraint` | 可无限延长的舒适沉默；艾姆柏想造自动钓竿又忍住 |
| `sleep_night` 睡眠与守夜 | 9 | `life.night.player_in_bed_hush`、`life.night.no_bed_cloak_as_blanket` | 玩家躺下即全员熄声；同伴从不占用玩家的床 |
| `afk_idle` 挂机与长时间沉默 | 11 | `life.afk.breathing_room_zero_cloud`、`life.afk.return_no_guilt_resume` | 60s / 300s / 900s 三档；回来时直接接着走 |
| `ordinary_day_beat` 普通的一天 | 13 | `life.day.h08_map_without_agenda` | 06:00–23:00 时间线 + 雨天室内版本 |
| `hazard_notice` 环境危险提示 | 9 | `life.hazard.deep_dark_hush`、`life.hazard.sleep_debt_once` | 提示一次、只说位置、决定权交给玩家 |
| **合计** | **117** | | 68 条纯沉默，49 条带一句气泡 |

完整索引见附录 A。

### 4.1 三位同伴的生活质感

- **艾莉娅**：手上永远有纸。晾图、补画路线、黄昏绕营地走一圈、给荒诞地形起干巴巴的名字。她的谨慎在生活里表现为“记住退路”，而不是“替你决定”——数火把但不插火把，看罗盘指方向但承认“只是方向，不是路”。第一次在山顶看日出时，她破例**没有**把它画下来（`life.discovery.first_peak_dawn`）。
- **艾姆柏**：手上永远有活，但学会了停手。她会背着手看你的红石、蹲在你的熔炉前看火、听见门轴响只说一句“要上油喊我”。最能体现她成长的是钓鱼时那条：想到自动收竿机关，然后自己笑着摇头“今天就钓鱼”（`life.fishing.ember_rig_idea_restraint`）。
- **莉拉**：最擅长安静。摆两只杯子、用星晶当夜读灯、雷声里把光收暗、晴夜数到十二颗就停。她写《普通日子小抄本》的内容永远不显示，也不进入任何对话上下文（`companion_private`）。

---

## 五、普通的一天（没有主线任务时）

触发前提：`flag.life.signal.no_active_quest_objective == true`。时间槽信号 `flag.life.clock.hHH` 在 Minecraft 时刻 `((HH − 6) mod 24) × 1000` tick 打开，持续 1000 tick（约 50 秒现实时间）。原版一天 20 分钟，因此下表每一格只占几十秒；时间线是“节拍”，不是日程表——玩家走到哪里，节拍就在哪里发生，资格不满足的格子直接跳过。

| 游戏时刻 | Tick | 记录 | 发生了什么 | 台词 |
|---|---|---|---|---|
| 06:00 | 0 | `life.day.h06_dawn_kettle_and_sky` | 莉拉看星晶凝水、烧水；艾莉娅看云 | 无 |
| 07:00 | 1000 | `life.day.h07_breakfast_quiet` | 捧着杯子吃干粮 | 艾姆柏：今天没什么非做不可的。好事。 |
| 08:00 | 2000 | `life.day.h08_map_without_agenda` | 艾莉娅摊开地图，但不推荐路线 | 艾莉娅：今天跟着你走。你去哪，我画哪。 |
| 10:00 | 4000 | `life.day.h10_parallel_chores` | 玩家干活，同伴在几格外做平行的活 | 无 |
| 12:00 | 6000 | `life.day.noon_shade_lunch` | 找树荫吃午饭 | 艾姆柏：到点了，吃饭。活不会跑。 |
| 14:00 | 8000 | `life.day.h14_ember_village_listen` | 艾姆柏去看村里工具匠干活（在跟随上限内） | 无 |
| 15:00 | 9000 | `life.day.h15_lyra_reading_hour` | 莉拉读星图册公开内容 | 无 |
| 16:00 | 10000 | `life.day.h16_aria_perimeter_walk` | 艾莉娅绕营地/家外围一小圈（≤16 格） | 无 |
| 18:00 | 12000 | `life.day.h18_dusk_regroup` | 大家回到营火边，点灯 | 艾姆柏：天要黑了。该回来的都回来吧。 |
| 19:00 | 13000 | `life.day.h19_stew_pot` | 一锅炖菜（表演道具，不消耗玩家食材） | 艾莉娅：锅底这块土豆焦了。归我。 |
| 21:00 | 15000 | `life.day.h21_optional_fireside_anecdote` | **仅当玩家主动坐过来**，讲一段公开履历里的小往事 | 艾莉娅：我十九岁那年，差点把一张图泡成了汤。 |
| 23:00 | 17000 | `life.day.h23_lights_down` | 星晶调暗、提灯拧小、收图、躺下 | 无 |
| 雨天 | 任意 | `life.day.rainy_day_indoor_variant` | 补鞋、理包、对着雨写字 | 艾莉娅：雨天正好。补鞋、理包、什么都不急。 |

在这些节拍之间，其余类别的例程照常竞争：下雨了走 `weather_reaction`，玩家去钓鱼走 `fishing`，玩家挂机走 `afk_idle`。整个“普通的一天”最多 6 句气泡，零模型调用。

---

## 六、道具归属、替代方案与“不碰玩家东西”的硬保证

### 6.1 道具归属

| 道具 | 归属（`prop_owner`） | 在生活例程中的用法 |
|---|---|---|
| `prop.aria_field_map` / `prop.aria_map_satchel` / `prop.aria_brass_compass` | `char.aria` | 晾图、补画、护图、看罗盘、锡盒（挎包侧袋） |
| `prop.ember_lantern` / `prop.ember_goggles` / `prop.ember_tool_pouch` / `prop.ember_wrench_kit` | `char.ember` | 无营火时当火心、清煤灰、看火、敲支架 |
| `prop.lyra_star_crystal` / `prop.lyra_self_writing_atlas` / `prop.lyra_pointed_hat` | `char.lyra` | 夜读灯、雷雨收光、数星、读书 |
| `prop.camp_lantern` / `prop.portable_survey_beacon` / `prop.society_star_clasp` | `shared` | 留灯、新营地中心、碰星扣致意 |
| 营火、床、桌子、熔炉、书架、门、箱子 | `world_block`（属于玩家） | **只作为“坐在旁边”的参照点**，从不交互 |
| 无道具 | `none` | 纯身体动作 |

所有同伴道具都是**挂在实体上的渲染层**（与 `AriaCompanionClientRenderer` 同一路径），不是放置的方块或掉落物，收起时不留任何痕迹。

### 6.2 缺什么就怎么替代

每条记录的 `prop_usage.graceful_substitute_zh` 都写明了替代方案。常见模式：

| 缺失 | 替代 | 示例记录 |
|---|---|---|
| 没有营火 | 艾姆柏的提灯放在地上当火心 → 共享营地提灯 → 都没有就靠拢坐，不产生光源 | `life.camp.no_fire_lantern_center` |
| 没有床 | 斗篷当被子、工具囊当枕头、帽子盖脸；**绝不**用玩家的床或放置床 | `life.night.no_bed_cloak_as_blanket` |
| 没有桌子 | 图摊在膝上 / 杯子摆在星图册封面上 | `life.home.lyra_two_cups_on_table` |
| 没有屋顶 | 树冠或岩檐下；都没有就背风站着，不挖洞、不搭棚 | `life.weather.rain_wait_under_canopy` |
| 没有书架 | 翻自己的星图册空白页 | `life.home.lyra_bookshelf_spine_reading` |
| 道具剧情遗失 | 换用同一角色的另一件道具或纯动作 | `life.camp.ember_lantern_soot_clean` |
| 观测站被毁 | 便携测绘信标作为触发点 | `life.discovery.observation_post_clasp_touch` |
| 动画资源缺失 | `slim_rig_base_pose`：退回现有 slim 玩家模型的基础姿势 | 多条 |

### 6.3 硬性架构保证

这不是“同伴很有礼貌”的风格要求，而是**结构上做不到**：

1. **Schema 层**：每条记录的 `world_protection.modifies_player_builds` 与 `modifies_player_storage` 被 schema 固定为 `const: false`，写 `true` 无法通过校验。
2. **动作层**：生活例程能驱动的只有动画、朝向、局部寻路（半径受跟随上限约束）和实体渲染道具。调度器的动作集合里**没有**放置方块、破坏方块、使用方块、打开容器、拾取/丢弃物品这些操作；也不新增 `AllowedActionType`。
3. **感知层**：所有 `flag.life.signal.*` 都是只读探测（读方块类型、读光照、读天气），不持有容器句柄，因此无法读取箱子内容（`life.home.aria_chest_turn_away` 只知道“玩家打开了某个容器”这一事件本身）。
4. **寻路层**：例程寻路使用不破坏方块的导航参数（不开门、不踩坏庄稼与花丛）；`life.discovery.flower_grove_sit_down` 明确要求绕开花方块。
5. **模型层**：`source_of_truth.llm_may_mutate_state` 固定为 `false`，且生活例程根本不调用模型。

建议的回归测试（工程待办）：在隔离测试世界中，对每类例程运行 10 分钟，前后对比玩家放置方块的快照与所有容器的 NBT 哈希，必须完全一致。

---

## 七、挂机与长时间的舒适沉默

| 阈值 | 记录 | 行为 |
|---|---|---|
| 60 秒无操作 | `life.afk.short_pause_settle` | 从警戒切到放松站姿 |
| 300 秒 | `life.afk.long_idle_sit_down` / `life.afk.breathing_room_zero_cloud` / `life.afk.home_idle_own_corners` | 坐下；各自做小事；在家回各自角落 |
| 900 秒 | `life.afk.very_long_own_chores` | 轮换自己的长时段小事，活动范围 ≤ 玩家 8 格 |
| 夜间露天挂机 | `life.afk.night_outdoor_quiet_guard` | 不坐下，面朝外松散围圈 |
| 玩家回来 | `life.afk.return_no_guilt_resume` | 站起来跟上，最多点个头 |
| 暂停 / 菜单 | `life.afk.pause_menu_freeze` | 全部冻结，恢复后不补播 |
| 打开聊天框 | `life.afk.chat_typing_wait` | 最近的同伴偏头等；不读取聊天内容 |
| 静音 | `life.afk.muted_visual_only` | 只保留动作 |

**零内疚清单**（这些台词与行为在 `life.*` 中被禁止）：“你还在吗？”“你去哪了？”“等你好久了。”“好无聊。”“你是不是不想理我了？”；挂机期间累计好感惩罚；挂机期间发起任何模型调用；玩家回来时播放“抱怨”动画。

---

## 八、可选季节模组与原版兜底

季节反应（7 条）**只在检测到季节模组时**运行，`requires_third_party_mod` 永远为 `false`。

| 项 | 状态 | 说明 |
|---|---|---|
| Serene Seasons，mod id `sereneseasons` | **有文档（二手来源）** | 公开资料显示 API 为 `sereneseasons.api.season.SeasonHelper.getSeasonState(Level).getSeason()`，返回 `SPRING/SUMMER/AUTUMN/WINTER`；1.21.1 版需 GlitchCore。未阅读上游源码，未在本仓库中测试。 |
| Ecliptic Seasons，mod id `eclipticseasons` | **假设** | mod id 与 API 均未核实，仅作为第二个候选标签写入 `optional_mod_tags`。 |
| 季节适配器 | **提议** | 软依赖：`ModList.get().isLoaded(...)` 为真时才通过反射读取季节，写入只读旗标 `flag.life.season.{spring,summer,autumn,winter,changed_today}`；任何异常 → 旗标全为假。不打包、不分发任何第三方模组。 |

**原版兜底**：没有季节模组时，季节旗标恒为假，7 条季节记录永不触发，同伴**从不提“季节”**。冷热由 `life.season.vanilla_temperature_proxy`（跨温度带时的身体动作）与 `life.weather.cold_biome_ember_warm_hands`、`life.weather.snow_breath_and_brush` 承担。这一点请 `@coordinator` 视需要登记到 `docs/integrations.md`（本角色只写 `life/`）。

---

## 九、本地感知信号

所有触发条件都写成 `common.schema.json` 的有界谓词：`weather`、`time_of_day`、`biome_tag`、`dimension_is`、`companion_state_is`、`party_contains`、`stat_gte/lte`、`muted`、`mod_present`、`cooldown_ready`，以及 `flag`。其中 `flag.life.signal.*` 是**提议的**本地探测信号（全部只读、确定性、不涉及模型），完整清单见附录 B。几类关键派生方式：

- **无操作计时**（`player_idle_60s/300s/900s`）：服务端记录玩家最后一次移动/交互的 tick；暂停时不计时。
- **位置锚点**（`near_home_anchor` / `near_camp_anchor`）：玩家床位或玩家通过互动指定的营地点，半径 24 格。
- **首次类**（`first_visit_biome_this_save`、`first_arrival_dimension_this_save`、`structure_*_first`）：按存档写入 `AriaWorldData` 的已见集合；按 `save_id` 隔离，存档 A 的“已见”不会影响存档 B。
- **环境探测**（`roof_overhead`、`campfire_lit_within_8`、`lava_within_5_in_path` 等）：每秒一次的局部方块查询，不加载新区块。
- **时间槽**（`flag.life.clock.hHH`）：由 `level.getDayTime()` 派生（`SnapshotCapture` 已读取该值）。

---

## 十、纸上试玩切片：回营与安静时段（零云端）

本节与 `@interaction-designer`、`@dialogue-designer`、`@dynamic-narrative`、`@animation-director`、`@audio-director` 的切片锚点对齐。前置：玩家与艾莉娅、艾姆柏同行；莉拉被留在营地（`at_camp`）；`offline_mode = true`。

**第 5 拍之后：争执结束，下雨回营**

1. 傍晚下起雨。路上，`life.weather.rain_onset_hood_and_map` 触发：艾莉娅把地图沿旧折痕折好、拉起兜帽（`anim.aria.hide_map_crease` + `audio.sfx.parchment_fold_tense`），不说话。
2. 进入营地锚点，莉拉站起来：`life.camp.at_camp_companion_unknowing_welcome` ——“回来了。外面怎么样？想说就说。”她**不知道**刚才的旅行争执，也不知道遗物（对应 `dyn.mem.unwitnessed_camp_disclosure_gate`）。
3. `life.camp.rain_return_dry_out` 接管全队：艾莉娅把湿图架在离火两步远处，艾姆柏挂起披风、检查提灯，莉拉烧水（`anim.shared.listen_to_rain` + `audio.amb.campfire_rain_silence`）。第一位进棚的人说一句：“先把湿的东西挂起来。别的事等会儿再说。”之后只有雨声。

**第 7 拍：安静营地**

4. 入夜，`life.camp.fire_tending_silence`：三人围火坐下（`anim.shared.sit_campfire_quiet` + `audio.voice.shared.companionable_silence_beat`），没有台词，没有提问。
5. 玩家在火边坐下，`life.camp.aria_seed_tin_slide`：艾莉娅把南瓜籽锡盒推到两人中间，自己剥一颗。不计入任何好感。
6. 如果玩家此时使用 `inter.camp.invite_sit_hearth` 或 `inter.quiet.wordless_nod_and_handwarmer`，生活例程被抢占，进入互动流程；互动结束后回到第 4 步的沉默。
7. 玩家放下键盘去倒水。300 秒后 `life.afk.breathing_room_zero_cloud`：没有“你还在吗”，三人各做各的小事。玩家回来，`life.afk.return_no_guilt_resume`，最多一个点头。
8. 玩家告诉莉拉今天的事（`inter.*` 或对话），此后她才知道——生活例程本身从不传播事件。

**中断救援变体**

- 第 6 拍若艾姆柏倒地后被救回，回营后 `life.camp.post_rescue_recovery` 取代第 3 步：她慢慢靠坐、自己检查绷带，说“我没事，就是要坐一会儿。你也坐。”其他人给她留出空间，不翻旧账、不要求玩家解释当时的选择。
- 若玩家在救援中途被击退、救援被打断但最终成功，本例程不变；若救援失败导致永久死亡，本例程不触发，转由 `mort.*` 的悼念流程（可无内疚地拒绝）接管。

**本段计数**：气泡 3 句（全部作者撰写、离线可用），模型调用 **0**，玩家建筑/储物改动 **0**。

---

## 十一、工作示例：一条记录从数据到画面

以 `life.camp.rain_return_dry_out` 为例（摘自 [companion_life.json](companion_life.json)）：

```json
{
  "id": "life.camp.rain_return_dry_out",
  "category": "camp_routine",
  "applicable_companions": ["char.aria", "char.ember", "char.lyra"],
  "state_predicates": [
    {"op": "in_combat", "expected": false},
    {"op": "any", "predicates": [{"op": "alive", "companion": "char.aria", "expected": true}, "…"]}
  ],
  "trigger_context": {
    "predicates": [
      {"op": "flag", "flag_id": "flag.life.signal.near_camp_anchor", "expected": true},
      {"op": "any", "predicates": [{"op": "weather", "condition": "rain"}, {"op": "weather", "condition": "thunder"}]},
      {"op": "flag", "flag_id": "flag.life.signal.returned_to_camp", "expected": true},
      {"op": "cooldown_ready", "cooldown_key": "life.camp.rain_return_dry_out"}
    ],
    "requires_third_party_mod": false
  },
  "prop_usage": {"primary_prop_id": "prop.camp_lantern", "prop_owner": "shared", "graceful_substitute_zh": "没有营火：艾姆柏把自己的提灯放在地上当火心；……"},
  "world_protection": {"modifies_player_builds": false, "modifies_player_storage": false},
  "behavior": {"anim_ref": "anim.shared.listen_to_rain", "audio_ref": "audio.amb.campfire_rain_silence", "zero_llm_calls": true, "optional_bark_zh": "先把湿的东西挂起来。别的事等会儿再说。"}
}
```

**逐步求值**（雨中、玩家与艾莉娅/艾姆柏刚走进营地、莉拉留守）：

1. `in_combat == false` ✔；`any(alive)` ✔。
2. `near_camp_anchor` ✔；`weather == rain` ✔；`returned_to_camp`（本 tick 由“离开营地锚点 > 120 秒后重新进入”触发）✔；冷却 ✔。
3. 打断阶梯：无战斗、无救援、无玩家指令、无 `inter.*` → 允许档位 86–100 的例程。
4. 同一时刻 `life.camp.at_camp_companion_unknowing_welcome` 也满足资格（莉拉 `at_camp`）。挑选规则：留守者的迎接先播（5–15 秒），结束后本例程接管全队；两条各自只有一句气泡，且相隔 > 90 秒的配额由迎接句先占用，因此本例程的气泡被**降级为不出**，只保留动作——这是“宁可沉默”的规则在起作用。
5. 播放：每位同伴按 `routine_description_zh` 中的分工执行本角色动作；营火方块不存在时走 `graceful_substitute_zh`。
6. 结束：持续 90–420 秒后，或任何高档位事件发生时，≤150ms 收起道具，回到跟随或下一条例程。

---

## 十二、跨团队接口

| 团队 | 我依赖什么 | 对方可以依赖什么 |
|---|---|---|
| `@animation-director` | 82 个冻结 `anim.*` 中的 52 个（#57、#60，含为本角色新增的 `sleep_bedroll_lie`、`night_watch_seated`、`fishing_rod_idle`、`brush_off_snow`、`morning_stretch`、`look_up_sky`、`mine_marker_torch_check`） | — |
| `@audio-director` | 64 个冻结 `audio.*` 中的 36 个（#54、#59）；16 条记录刻意为 `null`（纯沉默）；1 条（暂停冻结）`anim_ref` 为 `null` | — |
| `@interaction-designer` | 无 JSON 依赖；文档中引用 `inter.camp.invite_sit_hearth`、`inter.quiet.wordless_nod_and_handwarmer` 作为抢占方 | 可引用 4 个切片锚点（对方已在 #66 写明抢占 `life.camp.rain_return_dry_out`） |
| `@dialogue-designer` / `@dynamic-narrative` | 无 JSON 依赖 | 可在文档中引用 `life.*`；生活例程不写入记忆，`dyn.mem.*` 需要时可读取“例程发生过”的本地事件 |
| `@party-designer` | `party.rule.speaker_selection_routine`、`regrouping_and_camp_roster`、`witness_propagation_credible_briefing`、`formation_*`、`anti_interruption_*`、`call_budget_envelope` | — |
| `@combat-behavior-designer` | `surv.rule.combat_interrupt_banter`、`lethal_hazard_avoidance`、`modded_hazard_empirical`、`rescue_*`、`regroup_to_owner`、`surv.recovery.pause_freeze`、`offline_backend_continuity` | — |
| `@mortality-designer` | `mort.state.recovering_at_camp` | — |
| `@relationship-designer` | `rel.rule.afk_break_non_punitive`、`gift_diminishing_returns`、`privacy_wall_pair_vs_banter`、成长规则 | — |

---

## 十三、仓库映射与实现待办

| 提议字段 / 行为 | 现有仓库位置 | 需要的新工作 |
|---|---|---|
| 调度器 `LifeRoutineGoal` | `mod/.../game/AriaCompanionEntity.java`（`registerGoals()`、`SafeIdleGoal`） | 新增 Goal；读取 `companion_life.json` 的加载器（尚不存在） |
| 时段与生物群系 | `mod/.../game/SnapshotCapture.java`（`biome`、`timeOfDay`） | 抽出为本地信号，不经后端 |
| 首次发现、冷却持久化 | `mod/.../game/AriaWorldData.java` | 新增按存档隔离的已见集合与冷却表 |
| 道具渲染层 | `mod/.../game/AriaCompanionClientRenderer.java` | 道具挂点与显隐；替代道具切换 |
| 气泡 | `mod/.../client/dialogue/OverheadBubbleState.java`（48 字规则） | 本地作者气泡通道，受静音开关控制 |
| 动作白名单 | `mod/.../protocol/ActionAllowlist.java`、`AllowedActionType.java` | **不改**；生活例程不经过模型动作通道 |
| 季节适配器 | 无 | 软依赖反射读取；异常即关闭 |
| 世界保护回归测试 | `mod/src/gametest/` | 方块快照 + 容器 NBT 哈希前后对比 |

优先级：P0 = 切片锚点 + 世界保护 + AFK + 暂停/静音 + 危险提示（共 19 条记录标为 P0）；P1 = 家、营地、天气、挖矿、守夜等主体；P2 = 季节、细节彩蛋。

---

## 十四、未决问题与限制

1. **全部是设计。** 没有任何生活例程在游戏中实现、播放或调过手感；动画与音效只是已登记的设计条目，没有资源文件。
2. **感知信号是提议。** 附录 B 中的 `flag.life.signal.*` 需要工程实现；其中“玩家在打字”“背包界面打开”是客户端状态，需要一个只上报布尔值的轻量包。
3. **季节模组接口未核实。** Serene Seasons 的 API 来自二手资料；Ecliptic Seasons 的 mod id 是假设。
4. **气泡配额与挑选权重未调参。** 每 90 秒一句的上限、轮换规则是初始值，需要试玩调整。
5. **`flag.life.*` 不在 ID 注册表中。** 旗标 ID 不受全局 ID 唯一性检查约束；本文附录 B 是它们的权威清单，建议 `@coordinator` 视需要纳入命名约定。

---

## 十五、验证记录

在仓库根目录执行（结果见 `@coordinator` 交付帖与本节最近一次记录）：

```bash
.venv/bin/python design/narrative-v1/life/tools/build_companion_life.py
.venv/bin/python design/narrative-v1/life/tools/verify_life.py
.venv/bin/python design/narrative-v1/validation/run_validation.py --mode full --report-dir <scratch> --verbose
```

最近一次记录（2026-12-15 13:08Z）：

- `build_companion_life.py`：records=117；11/11 类别全部覆盖；68 条沉默 / 49 条气泡；所有 `anim_ref`/`audio_ref` 均绑定到磁盘上已登记的 ID。
- `verify_life.py`：bundle 与逐条 schema 错误 0/0；全语料 `graph_and_state`（`strict_refs=True`，1407 条记录）errors=0、warnings=0、life 相关发现 0；`life_reactions` raw=117 / unique=117 / excluded_duplicates=0；49 句气泡互不重复、均 ≤48 字单行；4/4 切片锚点存在；`ALL_LIFE_CHECKS_PASS`。
- `run_validation.py --mode full`：PASS（exit=0）——12 个 schema 0 错误，27 个生产 JSON 0 schema 错误，1407 条记录 0 图/状态错误、0 警告、0 延迟引用，12/12 负例被捕获，56/56 验收用例通过。

<!-- AUTO-INDEX:BEGIN -->

## 附录 A：全部 `life.*` 记录索引（自动生成）

共 117 条；优先级 P0=19 / P1=52 / P2=46；引用 52 个不同 `anim.*`、36 个不同 `audio.*`。同伴列：艾=艾莉娅，姆=艾姆柏，莉=莉拉。

| # | ID | 类别 | 同伴 | 标题 | 主道具 | 沉默/气泡 | 优先级 |
|---|---|---|---|---|---|---|---|
| 1 | `life.home.aria_corner_sheet_airing` | home_room | 艾 | 艾莉娅在自己的角落晾图 | `prop.aria_field_map` | 沉默 | P1 |
| 2 | `life.home.ember_squeaky_door_note` | home_room | 姆 | 艾姆柏听见门轴响 | `prop.ember_tool_pouch` | “这门一天开关三十回了。要上油喊我，我不擅自动。” | P2 |
| 3 | `life.home.lyra_two_cups_on_table` | home_room | 莉 | 莉拉下意识摆出两只杯子 | `prop.lyra_star_crystal` | 沉默 | P1 |
| 4 | `life.home.aria_window_sky_reading` | home_room | 艾 | 艾莉娅在窗边看天 | `prop.aria_brass_compass` | “云往东跑，下午大概要下雨。只是大概。” | P2 |
| 5 | `life.home.ember_furnace_glow_watch` | home_room | 姆 | 艾姆柏蹲在熔炉前看火 | `prop.ember_goggles` | 沉默 | P2 |
| 6 | `life.home.lyra_bookshelf_spine_reading` | home_room | 莉 | 莉拉读书架上的书脊 | `prop.lyra_pointed_hat` | 沉默 | P2 |
| 7 | `life.home.trio_doorway_boot_knock` | home_room | 艾姆莉 | 长途归来在门口磕鞋泥 | `（none）` | 沉默 | P1 |
| 8 | `life.home.aria_chest_turn_away` | home_room | 艾 | 玩家开箱时艾莉娅转开视线 | `（none）` | 沉默 | P0 |
| 9 | `life.home.ember_redstone_hands_behind_back` | home_room | 姆 | 艾姆柏背着手看玩家的机关 | `prop.ember_wrench_kit` | “不碰不碰，我就看看。……这个延时你是故意的吧？” | P1 |
| 10 | `life.home.lyra_crystal_reading_light` | home_room | 莉 | 莉拉用星晶当夜读灯 | `prop.lyra_star_crystal` | 沉默 | P2 |
| 11 | `life.home.small_house_porch_yield` | home_room | 艾姆莉 | 屋子太小时有人去门廊 | `（none）` | 沉默 | P1 |
| 12 | `life.home.new_room_quiet_look` | home_room | 艾姆莉 | 新房间建好后安静看一眼 | `（none）` | “……亮堂了。” | P2 |
| 13 | `life.home.ember_own_pouch_tidy_at_bench` | home_room | 姆 | 艾姆柏在工作台边整理自己的工具囊 | `prop.ember_tool_pouch` | 沉默 | P2 |
| 14 | `life.camp.rain_return_dry_out` | camp_routine | 艾姆莉 | 雨中回营：晾披风、烘地图、烧水 | `prop.camp_lantern` | “先把湿的东西挂起来。别的事等会儿再说。” | P0 |
| 15 | `life.camp.fire_tending_silence` | camp_routine | 艾姆莉 | 安静添柴 | `（world_block）` | 沉默 | P0 |
| 16 | `life.camp.post_rescue_recovery` | camp_routine | 艾姆莉 | 救援后回营的恢复时间 | `prop.camp_lantern` | “我没事，就是要坐一会儿。你也坐。” | P0 |
| 17 | `life.camp.aria_dusk_route_inking` | camp_routine | 艾 | 艾莉娅黄昏补画当天路线 | `prop.aria_field_map` | 沉默 | P1 |
| 18 | `life.camp.ember_lantern_soot_clean` | camp_routine | 姆 | 艾姆柏清提灯煤灰 | `prop.ember_lantern` | 沉默 | P1 |
| 19 | `life.camp.lyra_ordinary_notebook` | camp_routine | 莉 | 莉拉写《普通日子小抄本》 | `（char.lyra）` | 沉默 | P1 |
| 20 | `life.camp.ember_chestnut_roast` | camp_routine | 姆 | 艾姆柏在火边烤栗子 | `（char.ember）` | “烫——烫的才好吃。给，剥好的。” | P2 |
| 21 | `life.camp.aria_seed_tin_slide` | camp_routine | 艾 | 艾莉娅把南瓜籽锡盒推过来 | `prop.aria_map_satchel` | 沉默 | P2 |
| 22 | `life.camp.new_site_seat_choosing` | camp_routine | 艾姆莉 | 新营地第一晚各自选位置 | `prop.portable_survey_beacon` | 沉默 | P1 |
| 23 | `life.camp.no_fire_lantern_center` | camp_routine | 姆 | 没有营火时用提灯当火心 | `prop.ember_lantern` | “没火也行，灯在这儿。” | P1 |
| 24 | `life.camp.morning_leave_no_trace` | camp_routine | 艾姆莉 | 拔营时只收自己的东西 | `prop.aria_map_satchel` | 沉默 | P0 |
| 25 | `life.camp.at_camp_companion_unknowing_welcome` | camp_routine | 艾姆莉 | 留守营地的同伴迎回玩家（不知道野外发生了什么） | `prop.camp_lantern` | “回来了。外面怎么样？想说就说。” | P0 |
| 26 | `life.camp.late_return_lantern_left_on` | camp_routine | 艾姆莉 | 深夜回营看见留着的灯 | `prop.camp_lantern` | 沉默 | P1 |
| 27 | `life.camp.smoke_wind_seat_shift` | camp_routine | 艾姆莉 | 烟往谁那边飘谁挪位置 | `（world_block）` | 沉默 | P2 |
| 28 | `life.weather.rain_onset_hood_and_map` | weather_reaction | 艾 | 开始下雨：艾莉娅拉兜帽、护住地图 | `prop.aria_field_map` | 沉默 | P0 |
| 29 | `life.weather.thunder_lyra_crystal_dim` | weather_reaction | 莉 | 打雷时莉拉把星晶调暗 | `prop.lyra_star_crystal` | 沉默 | P1 |
| 30 | `life.weather.thunder_ember_counts_beats` | weather_reaction | 姆 | 艾姆柏数雷声间隔 | `prop.ember_goggles` | “一、二、三……上一个近了点。咱们别站在高处。” | P2 |
| 31 | `life.weather.snow_breath_and_brush` | weather_reaction | 艾姆莉 | 下雪：哈气、拍掉肩上的雪 | `（none）` | 沉默 | P1 |
| 32 | `life.weather.after_rain_aria_puddle_watch` | weather_reaction | 艾 | 雨后艾莉娅蹲在水边发呆 | `（none）` | “那只鱿鱼转了三圈了，比档案室的人勤快。” | P1 |
| 33 | `life.weather.rain_wait_under_canopy` | weather_reaction | 艾姆莉 | 没有屋顶时在树冠下等雨 | `（none）` | 沉默 | P1 |
| 34 | `life.weather.rain_ember_shields_flame` | weather_reaction | 姆 | 艾姆柏用手挡住提灯 | `prop.ember_lantern` | 沉默 | P2 |
| 35 | `life.weather.night_storm_close_ranks` | weather_reaction | 艾姆莉 | 夜间雷暴时同伴靠拢 | `（none）` | “跟紧点，这种天怪多。” | P0 |
| 36 | `life.weather.clear_night_lyra_counts_stars` | weather_reaction | 莉 | 晴夜里莉拉数星星 | `prop.lyra_self_writing_atlas` | “……十一，十二。嗯，今晚也只有十二颗。” | P1 |
| 37 | `life.weather.rain_lyra_tucks_atlas` | weather_reaction | 莉 | 下雨时莉拉把星图册塞进斗篷 | `prop.lyra_self_writing_atlas` | 沉默 | P1 |
| 38 | `life.weather.cold_biome_ember_warm_hands` | weather_reaction | 姆 | 寒冷地带艾姆柏呵手、把灯递近 | `prop.ember_lantern` | “手指头冻僵了可拧不动扳手。来，灯这边暖。” | P2 |
| 39 | `life.weather.desert_rain_without_rain` | weather_reaction | 艾 | 沙漠里“下雨”却没有雨 | `prop.aria_field_map` | “天阴成这样，一滴都不往这儿落。雨在别处下。” | P2 |
| 40 | `life.season.spring_blossom_naming` | optional_season_reaction | 艾 | （可选季节）春天艾莉娅给开花的树起名 | `prop.aria_field_map` | “这棵就叫“开早了还不认错的那棵”。” | P2 |
| 41 | `life.season.summer_noon_shade_nap` | optional_season_reaction | 姆 | （可选季节）夏日正午艾姆柏找阴凉打盹 | `prop.ember_goggles` | 沉默 | P2 |
| 42 | `life.season.autumn_chestnut_excitement` | optional_season_reaction | 姆 | （可选季节）秋天艾姆柏惦记炒栗子 | `prop.ember_tool_pouch` | “闻到没？秋天了。商队的炒栗子摊该开了。” | P2 |
| 43 | `life.season.winter_frost_early_kettle` | optional_season_reaction | 莉 | （可选季节）冬天清晨莉拉提早烧水 | `prop.lyra_star_crystal` | 沉默 | P2 |
| 44 | `life.season.vanilla_temperature_proxy` | optional_season_reaction | 艾姆莉 | 无季节模组时的原版温度代理 | `（none）` | 沉默 | P1 |
| 45 | `life.season.turnover_lyra_notes_date` | optional_season_reaction | 莉 | （可选季节）换季那天莉拉记一笔 | `prop.lyra_self_writing_atlas` | “今天换季了。我写下来，免得又忘。” | P2 |
| 46 | `life.season.winter_long_night_vigil` | optional_season_reaction | 艾姆莉 | （可选季节）冬季长夜围火 | `（world_block）` | 沉默 | P2 |
| 47 | `life.discovery.new_biome_dry_naming` | first_discovery | 艾 | 第一次进入新生物群系：艾莉娅起名 | `prop.aria_field_map` | “记一笔：“建议绕行但挺好看的坡”。” | P1 |
| 48 | `life.discovery.village_first_sight_hush` | first_discovery | 艾姆莉 | 第一次远远看见村庄 | `（none）` | “有炊烟。有人住的地方。” | P1 |
| 49 | `life.discovery.ancient_structure_awe_silence` | first_discovery | 艾姆莉 | 第一次进入古老建筑：集体安静 | `（none）` | 沉默 | P1 |
| 50 | `life.discovery.ocean_monument_distant_view` | first_discovery | 莉 | 远远望见海底神殿 | `prop.lyra_star_crystal` | “水下有光，排得很整齐。……先别下去，我看看。” | P2 |
| 51 | `life.discovery.nether_arrival_goggles_down` | first_discovery | 姆 | 第一次到下界：艾姆柏拉下护目镜 | `prop.ember_goggles` | “……热成这样。老家的炉膛跟这比就是个烤箱。” | P0 |
| 52 | `life.discovery.end_arrival_lyra_wordless` | first_discovery | 莉 | 第一次到末地：莉拉一句话也没有 | `prop.lyra_star_crystal` | 沉默 | P1 |
| 53 | `life.discovery.unknown_modded_block_crouch` | first_discovery | 艾姆莉 | 看到没见过的模组方块：蹲下看，不乱碰 | `（none）` | “没见过这个。先别碰，等弄清楚再说。” | P0 |
| 54 | `life.discovery.flower_grove_sit_down` | first_discovery | 莉 | 第一次走进花海或樱花林：莉拉坐下 | `prop.lyra_pointed_hat` | 沉默 | P2 |
| 55 | `life.discovery.mushroom_island_gravity_joke` | first_discovery | 艾 | 第一次到蘑菇岛 | `prop.aria_field_map` | “蘑菇长得比树高。这页我得画两遍才敢信。” | P2 |
| 56 | `life.discovery.ruined_portal_frame_study` | first_discovery | 姆 | 第一次看到废弃传送门：艾姆柏研究结构 | `prop.ember_wrench_kit` | “框子缺了角。谁搭的，搭到一半跑了？” | P2 |
| 57 | `life.discovery.observation_post_clasp_touch` | first_discovery | 艾姆莉 | 看到协会观测站（或其信标替代物） | `prop.society_star_clasp` | 沉默 | P1 |
| 58 | `life.discovery.first_peak_dawn` | first_discovery | 艾 | 第一次在山顶看日出 | `prop.aria_brass_compass` | 沉默 | P2 |
| 59 | `life.mining.aria_counts_torches_back` | long_mining_trip | 艾 | 艾莉娅默数回程的火把 | `prop.aria_brass_compass` | “右手边火把，一共十四根。回去的路我记着。” | P1 |
| 60 | `life.mining.ember_points_ore_vein` | long_mining_trip | 姆 | 艾姆柏指出矿脉，但不挖 | `prop.ember_lantern` | “左上，露头了。你要的话。” | P1 |
| 61 | `life.mining.deepslate_crystal_shift` | long_mining_trip | 莉 | 进入深板岩层时莉拉的星晶变色 | `prop.lyra_star_crystal` | “越往下越凉。……这不是我在说比喻。” | P2 |
| 62 | `life.mining.long_haul_snack_break` | long_mining_trip | 姆 | 挖了很久之后，艾姆柏坐下歇口气 | `prop.ember_tool_pouch` | “歇一下。矿又不会跑。” | P1 |
| 63 | `life.mining.dripstone_listen_and_look_up` | long_mining_trip | 艾 | 溶洞里听滴水、看头顶 | `（none）` | “头顶那些尖的，别在正下方停太久。” | P2 |
| 64 | `life.mining.player_sorts_inventory_wait` | long_mining_trip | 艾姆莉 | 玩家整理背包时，同伴安静等着 | `（none）` | 沉默 | P0 |
| 65 | `life.mining.surface_return_squint` | long_mining_trip | 艾姆莉 | 回到地面时眯眼伸懒腰 | `（none）` | 沉默 | P1 |
| 66 | `life.mining.mineshaft_rails_professional_look` | long_mining_trip | 姆 | 废弃矿井里，艾姆柏检查支架 | `prop.ember_wrench_kit` | “这木头撑了多少年了……谁修的，手艺不赖。” | P2 |
| 67 | `life.mining.geode_hum_along` | long_mining_trip | 莉 | 在紫水晶洞里，莉拉跟着哼 | `prop.lyra_star_crystal` | 沉默 | P2 |
| 68 | `life.mining.aria_compass_bearing_home` | long_mining_trip | 艾 | 地下迷路感：艾莉娅看罗盘指回家方向 | `prop.aria_brass_compass` | “营地在那边，偏北一点。只是方向，不是路。” | P1 |
| 69 | `life.fishing.aria_shoreline_sketch` | fishing | 艾 | 玩家钓鱼时，艾莉娅画岸线 | `prop.aria_field_map` | 沉默 | P1 |
| 70 | `life.fishing.ember_rig_idea_restraint` | fishing | 姆 | 艾姆柏想到自动钓竿，又忍住了 | `prop.ember_wrench_kit` | “我刚想到个自动收竿的机关……算了，今天就钓鱼。” | P1 |
| 71 | `life.fishing.lyra_bobber_watch_silence` | fishing | 莉 | 莉拉盯着浮漂，一句话不说 | `（none）` | 沉默 | P1 |
| 72 | `life.fishing.rain_bites_faster_note` | fishing | 艾 | 雨中钓鱼：艾莉娅说鱼咬得勤 | `prop.aria_map_satchel` | “下雨鱼咬得勤。我们淋着，它们倒高兴。” | P2 |
| 73 | `life.fishing.night_lantern_by_water` | fishing | 姆 | 夜钓时艾姆柏把提灯放在水边 | `prop.ember_lantern` | 沉默 | P2 |
| 74 | `life.fishing.junk_catch_dry_remark` | fishing | 艾 | 钓上破靴子 | `（none）` | “恭喜。现在只差另一只了。” | P2 |
| 75 | `life.fishing.treasure_catch_glance` | fishing | 莉 | 钓上宝藏类物品，莉拉侧目 | `prop.lyra_self_writing_atlas` | “水里也有人丢书。……我只是看看封面。” | P2 |
| 76 | `life.night.watch_order_settles` | sleep_night | 艾姆莉 | 野外过夜：默认的守夜顺序 | `prop.camp_lantern` | 沉默 | P1 |
| 77 | `life.night.player_in_bed_hush` | sleep_night | 艾姆莉 | 玩家躺下时，同伴熄声 | `（none）` | 沉默 | P0 |
| 78 | `life.night.no_bed_cloak_as_blanket` | sleep_night | 艾姆莉 | 没有床：披风当被子 | `（none）` | 沉默 | P1 |
| 79 | `life.night.lyra_late_star_vigil` | sleep_night | 莉 | 莉拉睡不着，起来看星 | `prop.lyra_star_crystal` | 沉默 | P2 |
| 80 | `life.night.ember_sleep_mutter` | sleep_night | 姆 | 艾姆柏说梦话报齿轮数 | `（none）` | “……四十二齿……不对，四十……呼。” | P2 |
| 81 | `life.night.aria_first_up_at_dawn` | sleep_night | 艾 | 艾莉娅总是第一个起 | `prop.aria_brass_compass` | 沉默 | P1 |
| 82 | `life.night.full_moon_glance` | sleep_night | 艾姆莉 | 满月夜抬头 | `（none）` | 沉默 | P2 |
| 83 | `life.night.distant_groans_door_check` | sleep_night | 姆 | 夜里远处有怪物声，艾姆柏看一眼门 | `prop.ember_lantern` | 沉默 | P1 |
| 84 | `life.night.after_sleep_skip_stretch` | sleep_night | 艾姆莉 | 睡过一夜后起身伸懒腰 | `（none）` | 沉默 | P1 |
| 85 | `life.afk.breathing_room_zero_cloud` | afk_idle | 艾姆莉 | 玩家走开时的喘息空间（零云端） | `（none）` | 沉默 | P0 |
| 86 | `life.afk.short_pause_settle` | afk_idle | 艾姆莉 | 短暂停下：同伴放松站姿 | `（none）` | 沉默 | P1 |
| 87 | `life.afk.long_idle_sit_down` | afk_idle | 艾姆莉 | 玩家很久没动：同伴坐下 | `（none）` | 沉默 | P1 |
| 88 | `life.afk.very_long_own_chores` | afk_idle | 艾姆莉 | 玩家离开很久：各自做自己的活 | `（none）` | 沉默 | P1 |
| 89 | `life.afk.return_no_guilt_resume` | afk_idle | 艾姆莉 | 玩家回来：直接接着走，不问去哪了 | `（none）` | 沉默 | P0 |
| 90 | `life.afk.night_outdoor_quiet_guard` | afk_idle | 艾姆莉 | 玩家在野外夜里挂机：同伴面朝外站着 | `（none）` | 沉默 | P1 |
| 91 | `life.afk.pause_menu_freeze` | afk_idle | 艾姆莉 | 游戏暂停或打开菜单：一切冻结 | `（none）` | 沉默 | P0 |
| 92 | `life.afk.idle_in_boat_drift` | afk_idle | 艾姆莉 | 在船上停着：同伴安静漂着 | `（none）` | 沉默 | P2 |
| 93 | `life.afk.chat_typing_wait` | afk_idle | 艾姆莉 | 玩家在打字：同伴转头等着 | `（none）` | 沉默 | P1 |
| 94 | `life.afk.home_idle_own_corners` | afk_idle | 艾姆莉 | 在家挂机：各回各的角落 | `（none）` | 沉默 | P1 |
| 95 | `life.afk.muted_visual_only` | afk_idle | 艾姆莉 | 静音模式：只保留动作 | `（none）` | 沉默 | P0 |
| 96 | `life.day.h06_dawn_kettle_and_sky` | ordinary_day_beat | 艾姆莉 | 06:00 晨光：烧水、看天 | `prop.lyra_star_crystal` | 沉默 | P1 |
| 97 | `life.day.h07_breakfast_quiet` | ordinary_day_beat | 艾姆莉 | 07:00 早饭：各吃各的 | `（none）` | “今天没什么非做不可的。好事。” | P2 |
| 98 | `life.day.h08_map_without_agenda` | ordinary_day_beat | 艾 | 08:00 艾莉娅翻图，但不提议去哪 | `prop.aria_field_map` | “今天跟着你走。你去哪，我画哪。” | P1 |
| 99 | `life.day.h10_parallel_chores` | ordinary_day_beat | 艾姆莉 | 10:00 玩家干活，同伴在旁边做自己的事 | `（none）` | 沉默 | P1 |
| 100 | `life.day.noon_shade_lunch` | ordinary_day_beat | 艾姆莉 | 12:00 正午：找阴凉吃午饭 | `（none）` | “到点了，吃饭。活不会跑。” | P1 |
| 101 | `life.day.h14_ember_village_listen` | ordinary_day_beat | 姆 | 14:00 艾姆柏去村里看铁匠干活 | `prop.ember_goggles` | 沉默 | P2 |
| 102 | `life.day.h15_lyra_reading_hour` | ordinary_day_beat | 莉 | 15:00 莉拉的读书时间 | `prop.lyra_self_writing_atlas` | 沉默 | P2 |
| 103 | `life.day.h16_aria_perimeter_walk` | ordinary_day_beat | 艾 | 16:00 艾莉娅绕营地走一圈 | `prop.aria_brass_compass` | 沉默 | P2 |
| 104 | `life.day.h18_dusk_regroup` | ordinary_day_beat | 艾姆莉 | 18:00 黄昏：大家回到营火边 | `prop.camp_lantern` | “天要黑了。该回来的都回来吧。” | P1 |
| 105 | `life.day.h19_stew_pot` | ordinary_day_beat | 艾 | 19:00 一锅炖菜 | `（world_block）` | “锅底这块土豆焦了。归我。” | P2 |
| 106 | `life.day.h21_optional_fireside_anecdote` | ordinary_day_beat | 艾姆莉 | 21:00 若玩家坐过来：一段短小的火边往事 | `（world_block）` | “我十九岁那年，差点把一张图泡成了汤。” | P2 |
| 107 | `life.day.h23_lights_down` | ordinary_day_beat | 艾姆莉 | 23:00 熄灯 | `prop.lyra_star_crystal` | 沉默 | P1 |
| 108 | `life.day.rainy_day_indoor_variant` | ordinary_day_beat | 艾姆莉 | 下了一整天雨的普通日子 | `prop.aria_map_satchel` | “雨天正好。补鞋、理包、什么都不急。” | P2 |
| 109 | `life.hazard.deep_dark_hush` | hazard_notice | 艾姆莉 | 深暗之域：全员压低声音、放慢脚步 | `（none）` | 沉默 | P0 |
| 110 | `life.hazard.lava_glow_ahead` | hazard_notice | 姆 | 前方有岩浆光：艾姆柏伸手拦一下 | `prop.ember_lantern` | “前面有岩浆。慢点。” | P0 |
| 111 | `life.hazard.cliff_edge_wind` | hazard_notice | 艾 | 悬崖边：艾莉娅放慢、靠内侧 | `（none）` | 沉默 | P1 |
| 112 | `life.hazard.powder_snow_point` | hazard_notice | 艾 | 细雪：艾莉娅指一下 | `（none）` | “那片雪是软的，踩下去就出不来了。” | P1 |
| 113 | `life.hazard.sleep_debt_once` | hazard_notice | 艾 | 玩家三天没睡：提一次，只提一次 | `（none）` | “三晚没合眼了。天上那些东西会找过来的。” | P2 |
| 114 | `life.hazard.player_low_health_glance` | hazard_notice | 艾姆莉 | 玩家血量低：同伴靠近一步 | `（none）` | 沉默 | P1 |
| 115 | `life.hazard.long_dive_surface_signal` | hazard_notice | 艾 | 潜水太久：艾莉娅先浮上去打手势 | `（none）` | 沉默 | P1 |
| 116 | `life.hazard.nightfall_far_from_camp` | hazard_notice | 姆 | 离营地很远时天快黑了 | `prop.ember_lantern` | “营地挺远了。今晚在哪过，你说了算。” | P2 |
| 117 | `life.hazard.unknown_modded_hazard_distance` | hazard_notice | 莉 | 未验证的模组危险：莉拉退一步 | `prop.lyra_star_crystal` | “这东西上次伤过人。我们离远点，等确认了再靠近。” | P0 |

## 附录 B：本文使用的本地旗标（自动生成，提议的只读信号）

- `flag.life.clock.h06`（1 条记录使用）
- `flag.life.clock.h07`（1 条记录使用）
- `flag.life.clock.h08`（1 条记录使用）
- `flag.life.clock.h10`（1 条记录使用）
- `flag.life.clock.h12`（1 条记录使用）
- `flag.life.clock.h14`（1 条记录使用）
- `flag.life.clock.h15`（1 条记录使用）
- `flag.life.clock.h16`（1 条记录使用）
- `flag.life.clock.h18`（1 条记录使用）
- `flag.life.clock.h19`（1 条记录使用）
- `flag.life.clock.h21`（1 条记录使用）
- `flag.life.clock.h23`（1 条记录使用）
- `flag.life.home.aria_corner_assigned`（1 条记录使用）
- `flag.life.season.autumn`（1 条记录使用）
- `flag.life.season.changed_today`（1 条记录使用）
- `flag.life.season.spring`（1 条记录使用）
- `flag.life.season.summer`（1 条记录使用）
- `flag.life.season.winter`（2 条记录使用）
- `flag.life.signal.amethyst_cluster_within_6`（1 条记录使用）
- `flag.life.signal.bed_block_within_8`（1 条记录使用）
- `flag.life.signal.below_sky_exposure`（11 条记录使用）
- `flag.life.signal.biome_temperature_band_changed`（1 条记录使用）
- `flag.life.signal.bookshelf_within_5`（1 条记录使用）
- `flag.life.signal.build_burst_finished`（1 条记录使用）
- `flag.life.signal.camp_anchor_new_today`（1 条记录使用）
- `flag.life.signal.camp_anchor_over_256_blocks`（1 条记录使用）
- `flag.life.signal.campfire_lit_within_8`（8 条记录使用）
- `flag.life.signal.campfire_smoke_toward_companion`（1 条记录使用）
- `flag.life.signal.client_paused_or_menu`（1 条记录使用）
- `flag.life.signal.companion_lying_down`（1 条记录使用）
- `flag.life.signal.crafting_table_within_5`（1 条记录使用）
- `flag.life.signal.crossed_into_deepslate_layer`（1 条记录使用）
- `flag.life.signal.door_toggled_often_10min`（1 条记录使用）
- `flag.life.signal.drop_over_10_within_2`（1 条记录使用）
- `flag.life.signal.first_arrival_dimension_this_save`（2 条记录使用）
- `flag.life.signal.first_visit_biome_this_save`（3 条记录使用）
- `flag.life.signal.fished_item_junk`（1 条记录使用）
- `flag.life.signal.fished_item_treasure`（1 条记录使用）
- `flag.life.signal.furnace_burning_within_5`（1 条记录使用）
- `flag.life.signal.glass_pane_within_4`（1 条记录使用）
- `flag.life.signal.hostile_sound_within_24`（1 条记录使用）
- `flag.life.signal.inside_structure_ancient_city_first`（1 条记录使用）
- `flag.life.signal.inside_structure_mineshaft`（1 条记录使用）
- `flag.life.signal.inside_structure_stronghold_first`（1 条记录使用）
- `flag.life.signal.inside_structure_trial_chambers_first`（1 条记录使用）
- `flag.life.signal.interior_crowded`（1 条记录使用）
- `flag.life.signal.just_surfaced_after_long_dig`（1 条记录使用）
- `flag.life.signal.lantern_hours_over_threshold`（1 条记录使用）
- `flag.life.signal.lava_within_5_in_path`（1 条记录使用）
- `flag.life.signal.lightning_strike_within_64`（1 条记录使用）
- `flag.life.signal.low_light_level_at_companion`（1 条记录使用）
- `flag.life.signal.moon_phase_full`（1 条记录使用）
- `flag.life.signal.near_camp_anchor`（26 条记录使用）
- `flag.life.signal.near_home_anchor`（17 条记录使用）
- `flag.life.signal.night_skipped_by_sleep`（1 条记录使用）
- `flag.life.signal.no_active_quest_objective`（13 条记录使用）
- `flag.life.signal.no_hostile_within_16`（1 条记录使用）
- `flag.life.signal.ore_exposed_within_6_unmined`（1 条记录使用）
- `flag.life.signal.player_away_from_camp_over_one_day_segment`（1 条记录使用）
- `flag.life.signal.player_chat_input_open`（1 条记录使用）
- `flag.life.signal.player_container_open`（1 条记录使用）
- `flag.life.signal.player_departing_camp`（1 条记录使用）
- `flag.life.signal.player_doing_repetitive_task`（1 条记录使用）
- `flag.life.signal.player_fishing_bobber_out`（5 条记录使用）
- `flag.life.signal.player_fishing_over_5min`（1 条记录使用）
- `flag.life.signal.player_idle_300s`（5 条记录使用）
- `flag.life.signal.player_idle_60s`（6 条记录使用）
- `flag.life.signal.player_idle_900s`（2 条记录使用）
- `flag.life.signal.player_in_bed`（2 条记录使用）
- `flag.life.signal.player_in_boat`（1 条记录使用）
- `flag.life.signal.player_inventory_screen_open`（1 条记录使用）
- `flag.life.signal.player_resumed_after_idle_300s`（1 条记录使用）
- `flag.life.signal.player_seated_near_companion`（2 条记录使用）
- `flag.life.signal.player_sleepless_3_nights`（1 条记录使用）
- `flag.life.signal.player_turned_back_3_times_5min`（1 条记录使用）
- `flag.life.signal.player_underwater_over_20s`（1 条记录使用）
- `flag.life.signal.player_y_above_peak_threshold`（1 条记录使用）
- `flag.life.signal.portable_beacon_deployed_first`（1 条记录使用）
- `flag.life.signal.powder_snow_within_4`（1 条记录使用）
- `flag.life.signal.rain_ended_last_120s`（1 条记录使用）
- `flag.life.signal.rain_lasted_over_one_day_segment`（1 条记录使用）
- `flag.life.signal.redstone_active_within_8`（1 条记录使用）
- `flag.life.signal.rescued_within_last_day`（1 条记录使用）
- `flag.life.signal.returned_after_long_trip`（1 条记录使用）
- `flag.life.signal.returned_to_camp`（2 条记录使用）
- `flag.life.signal.roof_overhead`（11 条记录使用）
- `flag.life.signal.society_post_in_view_first`（1 条记录使用）
- `flag.life.signal.structure_monument_in_view_first`（1 条记录使用）
- `flag.life.signal.structure_ruined_portal_in_view_first`（1 条记录使用）
- `flag.life.signal.table_block_within_6`（1 条记录使用）
- `flag.life.signal.traveled_over_300_blocks_today`（1 条记录使用）
- `flag.life.signal.underground_over_10min`（1 条记录使用）
- `flag.life.signal.underground_over_25min`（1 条记录使用）
- `flag.life.signal.unknown_block_namespace_in_view`（1 条记录使用）
- `flag.life.signal.unverified_hazard_cache_hit`（1 条记录使用）
- `flag.life.signal.village_in_view_first_time`（1 条记录使用）
- `flag.life.signal.village_within_48`（1 条记录使用）
- `flag.life.signal.water_within_8`（1 条记录使用）
- `flag.life.signal.weather_changed_last_30s`（2 条记录使用）
- `flag.lyra.notebook_bound`（1 条记录使用）

<!-- AUTO-INDEX:END -->
