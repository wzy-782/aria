# 《星图小队动作指导、骨骼绑定与时序圣经》（`ANIMATION_DIRECTION.md`）

- **文档版本**：`1.1.0`（对应 `narrative-v1`；Wave 5 已按 `IMM-008` 与 `CRIT-006` 修订，对齐 `PLAYABLE_SLICE.md v1.1.0`）
- **主责角色**：`@animation-director`
- **独占输出目录**：`design/narrative-v1/animations/`
- **配对机器数据**：[animations.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/animations/animations.json)（共 **82 条**唯一 `anim.*` 记录，目标 `60–100`，零重复、零换皮）
- **视觉与架构上位依据**：[CANON.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/CANON.md)（已核验 [Aria-Trio.png](file:///home/wangziyi_google_com/aria/narrative-swarm/Aria-Trio.png)）、[DECISIONS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/DECISIONS.md)、[animation.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/animation.schema.json)、[common.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/common.schema.json)、[id_manifest.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/id_manifest.json)、[runtime_mapping.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/runtime_mapping.md)
- **Wave 4 实时同步对象**：[AUDIO_DIRECTION.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/audio/AUDIO_DIRECTION.md)（`@audio-director`，64 项音频打击点 1:1 咬合）、[PLAYER_INTERACTIONS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/interactions/PLAYER_INTERACTIONS.md)（`@interaction-designer`）、`@companion-life`（`life/`）、`@dialogue-designer`（`dialogue/`）、`@dynamic-narrative`（`dynamic/`）

> **交付范围与诚实边界声明（Honesty & Scope Boundary）**：本圣经与 `animations.json` 属于 `narrative-v1` 的**客户端动画设计、骨骼绑定规格与时序表交付物**。文中所引用的 `AriaCompanionClientRenderer.java`、`AriaCompanionEntity.java`、`AllowedActionType.java` 等仓库代码均为只读现状分析；本阶段**不声称**已制作最终 3D 关键帧烘焙资源包、已完成游戏内动作状态机实装或已测得帧率基准。全部动作时序、打击点偏移（ms）与中断规则均作为下游美术绑定与客户端工程（`eng.p1.animation_and_audio_hooks`）的确定性契约基线。

---

## 一、视觉连续性与三位同伴的差异化物理节律（`Aria-Trio.png` 锚定）

经直接检视 `narrative-swarm/Aria-Trio.png`（从左至右依次为 **A = 艾莉娅 Aria**、**B = 艾姆柏 Ember**、**C = 莉拉 Lyra**），三位成年女性角色共享同一套星图协会（`world.faction.star_atlas_society`）视觉语言——**四角金星罗盘扣（`prop.society_star_clasp`）**、**宽翻口长方金扣深棕旅行皮靴**与**明晰的瘦体方块人形轮廓**，但在身高体感、站姿重心、手部习惯与运动节律上必须做到“不看名字、只看剪影与走路节奏就能一眼认出谁是谁”。

### 1. A | 艾莉娅（`char.aria`，24 岁 · 野外制图师）——“足迹先于墨水”的稳健测绘节律
- **轮廓与视觉连续性**：栗棕色微卷长发编成厚实的侧麻花辫垂于**右肩前**；暖琥珀眼眸；深海军蓝金边兜帽斗篷在领口正中扣住四角金星扣；米白卷袖长衫、斜挎皮带、露指棕色皮护腕；右胯挂着探出备用卷轴的饱满皮质地图挎包（`prop.aria_map_satchel`）；双手常展开画有绿褐地形、蓝河与醒目红 `X` 的羊皮纸野外测绘图（`prop.aria_field_map`），并随身携带内盖刻有旧纹的黄铜野外罗盘（`prop.aria_brass_compass`）。
- **核心物理节律（`1300ms` 均匀步频）**：
  - **走路与站姿**：步幅克制均匀，重心落脚干脆不虚浮；每跨两步头部便极轻地侧转 `7°` 扫一眼前方地形坡度；右手习惯收窄摆幅（左臂摆幅的 `60%`），自然护住右胯挎包带；对谈时习惯把重心沉到左后脚跟、右拇指轻勾斜挎肩带（`anim.aria.dialogue_attentive_lean`）。
  - **招牌动作语言**：
    - **拨辫压图角**（`anim.aria.unfold_field_map`）：图角迎风翻卷时，右手顺势把右肩前厚麻花辫拨到胸前压住左侧纸边——这一动作只属于艾莉娅，禁止给他人复用。
    - **平托定罗盘**（`anim.aria.check_compass`）：弹开铜盖后掌心纹丝不动静止 `600ms` 等指针克服地层微漂定格，体现职业耐心。
    - **折角压实 vs 摊平改订（仅限个人第四章 `quest.aria.ch04_*` 专属）**（`anim.aria.hide_map_crease` -> `breath_exhale_disagree` -> `smooth_out_crease`）：她犯控制欲错时会略快半拍折起近路、用沉重罗盘死死压住；被玩家直接质疑并决定放下执念时，则亲手移开罗盘、用双拇指一点点抚平白折痕。该组折角情绪动作严格保留给 `quest.aria.ch04_*` 引爆，不在开篇垂直切片 Beat 5 提前复用（Beat 5 改由 `check_compass` -> `breath_exhale_disagree` -> `pass_map_sheet` 承载）。

### 2. B | 艾姆柏（`char.ember`，22 岁 · 矿镇工程师）——“省力但不跳闸”的弹跳工坊节律
- **轮廓与视觉连续性**：微翘蓬松的齐肩红铜发；暖棕眼配鼻梁雀斑与爽朗露齿笑；额前架着青绿色微光方镜片的黄铜护目镜（`prop.ember_goggles`）；亮金黄防尘领巾；橄榄绿卷袖工装衬衫与深炭灰补丁背带裤（左胸背带稳别协会金星徽）；重型斜挂棕色工具腰带、黄铜工具环、右胯工具皮囊（`prop.ember_tool_pouch`）与左大腿皮革绑带；右手常轻松叉在胯旁，**左手稳拎暖光方框黄铜铁提灯提柄**（`prop.ember_lantern`）。
- **核心物理节律（`1000ms` 轻快工坊步频）**：
  - **走路与站姿**：比艾莉娅快一拍的弹性步调，落地带轻微膝盖缓冲回弹；左肘微屈外展 `0.12m`，让提灯呈 `±14°` 的阻尼钟摆微晃，但火焰中心保持稳焰；说话时双脚活络微换重心，空出的右手凌空比划齿轮或角度弧线（`anim.ember.dialogue_animated_gestures`）。
  - **招牌动作语言**：
    - **护目镜三态开关**：开工焊接/量缝前快步一拽拉落眼位（`anim.ember.goggles_pull_down`, `950ms`）；决定停下手头活认真听同伴或玩家说话时，必定先把镜框推回额头露出完整眼睛（`anim.ember.goggles_push_up`, `1100ms`）；纠结计算时用左拇指把镜框往上微顶半寸（`anim.ember.ai_tool_think_caliper`）；唯独在极为郑重的私人坦诚/忏悔时刻，才用双手摘下护目镜端正搁在桌面/膝头（`anim.ember.goggles_remove_table`, `2100ms`）。
    - **倾灯照脚下**（`anim.ember.lantern_tilt_share`）：左手把暖光方灯向前下方压低 `30°`，光晕稳落玩家前方台阶而不晃人眼。
    - **双手合闸锁安全**（`anim.ember.lever_lock_twohand`）：真需要两手握停机闸时，先规规矩矩把左手提灯暂挂回腰带铜环再使劲，绝不穿模握杆。

### 3. C | 莉拉（`char.lyra`，外观约 25 岁 · 星图学者）——“稳晶定心、留白胜言”的从容滑步节律
- **轮廓与视觉连续性**：齐肩微卷银紫长发；清澈明亮青蓝眼眸；头戴折尖深紫宽檐学者帽配暗色帽带与金星徽（`prop.lyra_pointed_hat`）；暗青内衬、右前襟绣有金色星轨与几何金边的深紫长斗篷，领口以四角金星扣紧；暗梅棕长裤与金扣旅行靴；右胯稳挂压印金星徽的厚棕皮自书星图册（`prop.lyra_self_writing_atlas`）；**左手前臂抬至胸前、掌心朝上，一颗半透明泛着青蓝微光与细碎光尘的立方星晶（`prop.lyra_star_crystal`）低悬于掌心上方 `12cm`**。
- **核心物理节律（`1500ms` 平滑悬晶步频）**：
  - **走路与站姿**：步频舒缓从容，通过膝踝柔和缓冲吸收 `60%` 躯干垂直上下颠簸，使左掌心上方的青蓝星晶像光学铅垂般稳平悬移（`anim.lyra.walk_poised_glide`）；交谈时双手于金扣腰带前轻拢或安静托晶，下颌微倾、语速温和不抢拍（`anim.lyra.dialogue_calm_hand_pose`）。
  - **招牌动作语言**：
    - **星晶状态情绪镜**：常态 `22°/s` 慢旋带 `±2.5cm` 正弦微浮（`anim.lyra.crystal_orbit_idle`）；工具查证时提速至 `45°/s` 旋晶检索（`anim.lyra.ai_tool_think_crystal`）；遇旧账单日期矛盾或强问记忆反冲发冷时，左臂骤缩回袖口、星晶急坠 `12cm` 并黯至 `25%` 惨青（`anim.lyra.crystal_dim_flinch`）。
    - **帽檐礼仪与自书册隐私**：侧首细听时轻掀帽檐 `6°`（`anim.lyra.hat_brim_tilt_listen`）；面对他人不愿提的秘密或私人告白时，郑重合拢并 **180° 反扣**自书星图册置于远端（`anim.lyra.atlas_turn_facedown`），用身体语言兑现“我不向书偷窥你”。

---

## 二、骨架假设与原版瘦体复用 vs 自定义配件清单

### 1. 现有客户端渲染基线（只读分析 `AriaCompanionClientRenderer.java` & `AriaCompanionEntity.java`）
- **现有基础模型**：`AriaCompanionClientRenderer` 继承 `HumanoidMobRenderer<AriaCompanionEntity, PlayerModel<AriaCompanionEntity>>`，构造器精确传入 `new PlayerModel<>(context.bakeLayer(ModelLayers.PLAYER_SLIM), true)`（`64×64` 标准 Minecraft 1.21.1 瘦手臂 `3px` 玩家模型 `slim = true`）。
- **现有本地导航与注视接口**：`AriaCompanionEntity` 本地拥有 `FloatGoal`（水面漂浮）、`FollowOwnerGoal`（`3.5m` 起跟、`2.2m` 停步、`24m` 传送）、`LookAtOwnerGoal`、`SafeIdleGoal` 与 `triggerLookAtPlayer(durationTicks)`；气泡渲染位于 `EntityAttachment.NAME_TAG` 上方 `+0.86D` 处（`<= 64` 字符硬上限，规范限制 `<= 48` 字符单行）。
- **动画与寻路权威边界**：全部 82 条动画均为 `cost_class: "local_zero_cost"`、`locomotion_authority: "local_pathfinder_nav"`、`collision_safe: true`。**严禁**动画本身驱动非碰撞验证的真实位移（`has_root_motion: false`、`displacement_blocks: {0,0,0}`），实体位移永远由服务端本地 `PathfinderMob` 寻路器与 `ActionAllowlist` 掌管，客户端仅按移动速度矢量与状态包插值骨骼旋转。

### 2. 15 组规范骨骼轨道（`affected_bones` 映射至客户端骨骼树）

| 骨骼轨 ID | 所属层级 | 驱动用途与旋转约束 | 原版 vs 自定义 |
|---|---|---|---|
| `root` | 实体根偏移 | 仅用于下蹲/半跪/睡眠的局部视觉高度沉降（`-0.35m`～`0m`）与受击微晃，绝不改真实碰撞箱位置 | 原版 `PlayerModel` 根变换 |
| `head` / `hat_layer` | `ModelPart.head` & `hat` | 注视玩家（`LookControl`）、点头、偏头倾听、`hat_layer` 绑莉拉折尖学者帽微掀（`±8°`） | 原版 + 扩展帽子渲染层 |
| `body` | `ModelPart.body` | 呼吸起伏、松肩长呼气、侧身让位（`±25°`）、战斗压低重心、跪姿前倾 | 原版 `PlayerModel` |
| `right_arm` / `left_arm` | 瘦体 `3px` 双臂 | 行走摆臂、拨辫、推拉护目镜、捧热茶、托星晶、举盾挡刀、稳伤按压 | 原版 `PlayerModel(slim=true)` |
| `right_leg` / `left_leg` | `ModelPart.rightLeg/leftLeg` | 对称/弹跳/滑步循环、跛行 60/40 分频、单膝跪地、坐姿屈髋 `-78°` | 原版 `PlayerModel` |
| `right_hand_item` / `left_hand_item` | `ItemInHandLayer` 挂点 | 主/副手持握罗盘、火把、钓竿、茶杯代理、防风方提灯（含提柄阻尼摆动轴） | 原版手持层 + 提柄子轴 |
| `cloak_cape` | 背肩附加披风层 | 艾莉娅海军蓝兜帽斗篷 & 莉拉星纹长斗篷后摆/侧摆阻尼（限幅防穿进挎包） | 自定义服装几何层 |
| `braid_hair` | 艾莉娅头肩联动链 | 2–3 节栗棕侧麻花辫链，支持行进滞后与“拨至胸前压羊皮纸角”关键帧 | 自定义发辫子骨 |
| `hip_satchel` | 右胯通用挂具轴 | 艾莉娅地图挎包（含活页掀盖） / 艾姆柏右胯工具皮囊与正面偏右腰带铜环（左侧仅大腿皮革绑带） / 莉拉右胯星图册挂扣 | 自定义胯部配件骨 |
| `forehead_goggles` | 艾姆柏头骨子骨 | 额前待命位 `(0, +0.16, -0.27, -18°)` <-> 眼位 `(0, -0.09, -0.26, 0°)` <-> 摘下置桌位 | 自定义头戴活页骨 |
| `levitating_prop` | 独立空间悬浮挂点 | 莉拉左手掌心法线 `+0.12m` 青蓝立方星晶与光尘粒子；或双手捧持 `prop.resonance_crystal` 脉冲核 | 自定义悬浮晶体骨 |

### 3. 全量 82 项《瘦体复用 vs 自定义几何》工程盘点总览

| 分级枚举 (`slim_reuse_vs_custom.classification`) | 记录数 | 占比 | 基底模型 (`base_model`) | 工程投入与渲染方案说明 |
|---|---:|---:|---|---|
| **`reuse_slim_vanilla`**（纯原版瘦体复用） | **33** | 40.2% | `minecraft_player_slim_64x64` | 零新增方块模型几何体；直接通过代码控制 `PlayerModel(PLAYER_SLIM)` 的 `xRot/yRot/zRot` 姿态覆写与原版 `Pose.SLEEPING`、`Sneaking`、`Swimming`、`UseAnim.BLOCK` 等完成（涵盖全部战斗预警、倒地救援、打断复位、水下打断、AI 零延迟/离线/静默、让位、睡卧守夜、雪地拍雪、垂钓与休闲休养）。 |
| **`slim_pose_layer_override`**（瘦体姿态层覆写） | **22** | 26.8% | `minecraft_player_slim_64x64` (12) / `...with_custom_accessories` (10) | 动作骨架完全基于瘦体四肢旋转曲线，仅额外挂载极轻量的单刚体物品代理（茶杯、铁壶、烤栗子、信笺、木杖、扁锡盒、小抄本、火石牌）或单层帽/斗篷偏转，美术仅需静态 Item/Layer 贴图而无需复杂多关节绑定。 |
| **`custom_accessory_geometry_required`**（需自定义配件骨） | **27** | 32.9% | `minecraft_player_slim_with_custom_accessories` | 集中服务三位角色的标志性视觉奇观与精密作业：可折叠红叉羊皮图（含右上角折页子骨）、带铰链黄铜罗盘、右肩活动麻花辫、活页护目镜、带物理提柄的暖光方提灯、卡尺/扳手、可开合反扣的自书星图册、掌心悬浮旋转星晶立方，以及便携测绘三脚信标与经纬校准环。 |
| **合计（100% 带 `low_cost_fallback`）** | **82** | **100%** | `slim_64x64`: **43** / `custom`: **39** | **每一条记录均提供 `uses_vanilla_slim_only: true` 的低成本纯瘦体兜底姿态 ID（`vanilla_slim_*`）**，工程可按 P0 -> P1 渐进落地，先上全套骨架动作再逐批加精配件模型，永不阻塞可玩版本。 |

---

## 三、五大招牌道具视觉节拍、骨轨、手部互斥与取消清理规范

### 1. 五大招牌道具逐帧编舞规格

| 道具 ID (`prop.*`) | 归属 | 核心关联动画 (`anim.*`) | 关键骨骼轨与视觉节拍 | 无道具/低成本降级替换 (`missing_prop_substitute_zh`) |
|---|---|---|---|---|
| **`prop.aria_field_map`**<br>（含 `aria_brass_compass` / `aria_map_satchel` 协同） | `char.aria` | `unfold_field_map`<br>`circle_map_charcoal`<br>`hide_map_crease` *(Ch.4 专属)*<br>`smooth_out_crease` *(Ch.4 专属)*<br>`pass_map_sheet`<br>`wax_seal_map_camp` | `both_hands` 胸前 `35°` 展开绿褐河谷红叉图；`550ms` 摊平 -> `1150ms` 右肩 `braid_hair` 前拨压住纸角；个人第四章（`quest.aria.ch04_*`）分歧时 `fold_flap_corner` 以 `-175°` 折下右上角并由罗盘压实（`1250ms`），和解时先移表（`650ms`）再双拇指抹平展回 `0°`（`1350ms`）；开篇切片 Beat 5 则用 `pass_map_sheet` 摊平递交改线小页。 | 降级使用原版 `FilledMapItem` 双手持图；折角与摊平动作改为地图略微收近胸口、右手按角再重新向外展平。 |
| **`prop.ember_goggles`** | `char.ember` | `goggles_pull_down`<br>`goggles_push_up`<br>`goggles_remove_table`<br>`goggles_caliper_measure`<br>`ai_tool_think_caliper` | 绑定于 `head -> forehead_goggles`：平时呈 `-18°` 架于红铜蓬发额前；干活瞬间 `350ms` 下扣贴眼；听人说话或认错时 `400ms` 脆响推回额前露出雀斑与眼神；工具思考时拇指轻顶 `+4°`；私人重大抉择时 `850ms` 双手摘下端放桌/膝面（`1550ms`）。 | 若无独立活动镜架骨，用右手扶额眉框拉动/推上配合头部微俯（工作）或微仰（倾听）完整传达状态切换。 |
| **`prop.ember_lantern`** | `char.ember` | `walk_springy_cadence`<br>`lantern_tilt_share`<br>`adjust_lantern_bail`<br>`lantern_clean_soot`<br>`dialogue_animated_gestures` | `off_hand`（左手）常驻挂于 `lantern_bail_pivot` 阻尼轴：走路限摆 `±14°` 稳焰；替玩家照路时左臂前倾下压 `30°` 将暖光池稳投至玩家前方石阶；拨扣校网于 `500ms` 轻敲提柄；夜间打扫烟炱架于左膝擦拭铜网并轻哼四拍。 | 无独立灯门或防风提柄模型时，副手挂载原版 `minecraft:lantern` 方块物品，维持相同的高度、倾角与缓摆轨迹。 |
| **`prop.lyra_self_writing_atlas`** | `char.lyra` | `atlas_auto_write_pause`<br>`inspect_atlas_frost`<br>`atlas_turn_facedown`<br>`crystal_scan_low` | 常态挂扣于 `hip_satchel`（右胯金星压纹硬皮册）；勘测或阅读时解扣托起，书页骨张开 `125°`（`600ms` 淡青墨游走，`1500ms` 遇人心/盲区凝霜停笔）；私密场景中 `700ms` 闷声合拢并**腕转 `180°` 封面朝下反扣**于远端（`1300ms`）。 | 降级使用原版 `WritableBookItem` 捧持或双掌合拢下放膝头替代，确保“合书反扣不偷窥”的礼貌语义 100% 保留。 |
| **`prop.lyra_star_crystal`** | `char.lyra` | `crystal_orbit_idle`<br>`walk_poised_glide`<br>`crystal_scan_low`<br>`crystal_dim_flinch`<br>`ai_tool_think_crystal` | `levitating_near_left_palm`（左掌心法线 `+0.12m`）：常态 `22°/s` 慢旋 + `±2.5cm` 正弦漂浮并带 3 粒细尘；低扫碑文时随左臂压低至 `0.3m` 贴近地面；工具查证提速至 `45°/s`；记忆刺痛时 `0–450ms` 骤坠 `12cm`、发光度跌至 `25%` 惨青；就寝与入水立即熄光收袖。 | 无悬浮几何体时仅保留左前臂仰掌轻托的瘦体姿势，并依靠极轻玻璃谐振声与头部微动传达异常感应。 |

### 2. 手部占用互斥锁与 `cancellation_cleanup` 清理铁律

1. **手部占用互斥铁律（Hand Occupancy Mutual Exclusion）**：
   - 任何时候同一只手不得同时渲染两件实体道具：
     - **艾姆柏拉闸与吃栗子时**：因 `lever_lock_twohand` 与 `chestnut_pass` 需要 `both_hands`，首拍 `0ms` 必须先将左手常驻的 `prop.ember_lantern` 视觉切换至“腰带工具环挂钩槽”或“安全落置脚旁石台”，待 `cancellation_cleanup` 或动作结束再回切 `off_hand`。
     - **艾莉娅平托罗盘与展图切换**：`check_compass` 占用 `off_hand` 时，羊皮图自动收合进右手夹持或 `hip_satchel` 袋口；进入个人第四章专属的 `hide_map_crease`（`both_hands`，`quest.aria.ch04_*`）时，罗盘作为地图角压重物合入同一双手构图组中，绝不出现“两把罗盘”。
     - **莉拉反扣星图册**：`atlas_turn_facedown` 需要双手把书从右胯取下反扣于长凳或膝盖，期间 `prop.lyra_star_crystal` 自动收敛光芒并淡入左袖心（`clear_particles_or_glow: true`）。
2. **`cancellation_cleanup` 四项硬保障**：
   - **归正耗时上限**：所有战斗/倒地/水下硬打断须在 **`<= 150ms`（3 服务器刻）** 内将肢体骨骼插值回中立位；普通对话与日常切出为 **`<= 220ms`**。
   - **零悬空残留物**：凡由动画生成的临时视觉代理道具（信笺、茶杯、铁壶、烤栗、未闭书册、三脚架），只要 `release_hand_props: true` 且动画被中途取消，必须在首帧立刻销毁或归位腰包，绝不在空中留下一只浮空茶杯或半截纸片。
   - **粒子与自发光清理**：`clear_particles_or_glow: true` 的动作（星晶微尘、雪粒脱落、倒地脉冲环、信标亮环）在中断、就寝、入水或永久阵亡时必须立刻清除残留光效。
   - **配件槽复原**：艾姆柏摘下护目镜（`goggles_remove_table`）中途遭敌袭时，`cancellation_cleanup` 强制将 `forehead_goggles` 瞬时归回额前默认槽位，保证下一帧战备造型不断档。

---

## 四、运行态专项：AI 思考态、水下中断、镜头可读性、倒地救援与降级规范

### 1. 四档 AI 交互状态表现规范（彻底消灭“卡死转圈木桩”）

| AI 运行状态 | 对应 `anim.*` ID | 触发延迟 | 视觉核心设计 | 打断/超时清理行为 |
|---|---|---|---|---|
| **零延迟本地应答** | `anim.shared.ai_zero_latency_ack` | **`0 ms`**（本地瞬间触发） | 对应 `LOOK_AT_PLAYER`：玩家右键/开口瞬时 `0–150ms` 内流畅转首眼神接应并略微颔首，立即消除等待云端的僵硬冻结感。 | 玩家走开/静音时 `100ms` 内移开目光。 |
| **延迟工具查证思考**<br>（`tool_assisted_llm`） | `anim.aria.ai_tool_think_satchel`<br>`anim.ember.ai_tool_think_caliper`<br>`anim.lyra.ai_tool_think_crystal` | 仅当工具/模型往返超过 `350ms` 时无缝混入 | **绝不**在角色头顶画加载转圈、百分比条或“AI思考中…”机械字样。艾莉娅伸手翻找右胯笔记页、艾姆柏顶镜叩囊算料、莉拉微提速旋晶并划索星图脊——让等待像真人翻书查证；若查无结果（未知模组/无配方），顺滑切出 `anim.shared.honest_uncertainty_shrug`（坦承未知摊手）。 | 若 `CancellationRequest` 到达、玩家走远或进战，**`<= 120ms`** 内合包/回镜/降晶速，迟到云回复按 `discard_if_stale` 静默丢弃。 |
| **纯本地离线稳态**<br>（`offline_mode: true`） | `anim.shared.ai_offline_local_steady` | `0 ms`（无缝零切换延迟） | 与在线状态完全平等：稳妥站立与自然颔首配合本地预置简体中文台词直接落地，玩家感觉不到任何网络断连的违和断层。 | 随时切入日常/跟随/战斗。 |
| **刻意无声陪伴**<br>（`is_silence: true` / `muted: true`） | `anim.shared.ai_silence_companion_present`<br>`anim.shared.sit_campfire_quiet` | 自主呼吸节拍（`3800–4800ms`） | **不死盯玩家**——视线从玩家轻柔移向同一片篝火、雨幕或远处山脊，安静并肩共在；静音开启时配合零硬件声音输出与纯动作陪伴，绝无半点催促情绪。 | 玩家一迈步或开口立刻温柔跟上。 |

### 2. 水下中断协议（Underwater Interruption Policy）
- 全部 82 条动画记录均显式定义了 `interrupt_priority.underwater_interrupt_behavior`。
- **入水瞬间（`isInWater() == true`）**：任何纸质道具展开（地图、信件、小抄本、星图自书）、热饮倾倒、地面搭台或火石祭奠动作立即被 `anim.shared.swim_surface_float`（`priority: 85`）强行打断并执行防水收袋清理；**当氧气低于 `40%`**（或意外水下作业卡阻），最高优先级的 `anim.shared.underwater_abort_surface`（`priority: 92`）在 `80ms` 内切断所有手上表现，仰头 `-48°` 全力划水上冲气室或水面，配合 `FloatGoal` 彻底杜绝“同伴在水底淡定看地图活活淹死”的荒诞穿帮。

### 3. 镜头可读性与无障碍双编码（Camera Readability & Accessibility）
1. **第一人称准星净空与防遮挡**：配合 `@party-designer` `party.rule.formation_tight_spaces_and_player_yield`，任何手部展示或让位动作均禁止侵入玩家正前方 `1.5–2.0` 格交互锥；`anim.shared.sidestep_yield` 在 `380–400ms` 即把肩线侧缩退让出工作台与箱子视野。
2. **暗光与远景剪影辨识**：在深板岩矿道与黑夜中，三名同伴依靠**暖黄方提灯（艾姆柏左偏）**、**青蓝自发光护目镜与掌心星晶（B 额头 / C 左手）**以及**深蓝斗篷折边与纸张反光（A 胸前）**形成明确三分剪影；对话手势全部约束在肩宽与胸腹高度以内，**不遮挡面部与上方 `EntityAttachment.NAME_TAG` 气泡（`+0.86D`）**。
3. **静音与听障玩家全覆盖（Deaf/HoH Parity）**：每一次听觉关键帧都配备了独立、无须声音即可读懂的视觉动作脉冲——例如艾姆柏修中继器伴随镜片微光与扳手两拍震动收手、莉拉星图停笔时纸面显霜与指尖回缩、`downed_kneel_signal` 的琥珀/赤红双色脉冲环、以及 `rescue_interrupted_recoil` 的明显弹回护胸动作。

### 4. 战斗、倒地救援与永久阵亡硬边界
- **Tier 1 零刻抢占**：`in_combat` 上升沿 `0ms` 瞬间触发 `anim.shared.combat_brace_alert`（`60ms` 极速混合），截断一切休闲姿态并向前端清理工具/茶具模型。
- **Adventure 倒地防穿模**：`anim.shared.downed_kneel_signal` 采用“单掌撑地半跪抬手”而非完全贴地趴平，避免在草方块、台阶或雪层上穿模消失，确保玩家 `3.0` 格内右键引导稳定命中。
- **救援打断零硬直**：`anim.shared.rescue_interrupted_recoil` 全长仅 `850ms`（`40ms` 混合进入），在 `0ms` 立即松手护胸撤半步、`750ms` 即完全恢复机动性，保证 `interrupt_resets_channel: true` 时玩家和同伴都不会卡死挨打。
- **`permanently_dead` 零动画铁律**：同伴在 Adventure/Hardcore 进入 `permanently_dead` 后，所有面向活体的 `anim.*` 均受 `state_predicates` 中的 `alive == true` 硬门控，绝不让亡者实体继续站立、呼吸或摆手（由 `transfer_custody` 转为静态遗物纪念匣 `prop.memorial_keepsake_case`）。

---

## 五、全量 82 项 `anim.*` 注册表、时序打击点与历史提案归并对照

### 1. 82 项冻结 `anim.*` 主索引与时序打击点总表（与 `animations.json` 1:1 精确对齐）

| 动画 ID (`anim.*`) | 类别 | 优先级 | 适用同伴 | 时长 / 循环模式 | 瘦体/自定义分级 | 主道具与手部占用 | 关键打击点 (`beat_index@ms→audio.*`) | 低成本纯瘦体兜底 (`low_cost_fallback`) |
|---|---|---|---|---|---|---|---|---|
| `anim.aria.walk_measured_stride` | `locomotion` | P0 | aria | 1300ms (`loop`) | 瘦体覆写层 | `prop.aria_map_satchel` (`hip_holster`) | b0@0ms→`audio.sfx.boot_yield_step_soft`; b1@650ms→`audio.sfx.boot_yield_step_soft`; b2@1250ms | `vanilla_slim_walk_measured` |
| `anim.ember.walk_springy_cadence` | `locomotion` | P0 | ember | 1000ms (`loop`) | 需自定义配件 | `prop.ember_lantern` (`off_hand`) | b0@0ms→`audio.sfx.ember_lantern_clink`; b1@500ms→`audio.sfx.boot_yield_step_soft`; b2@950ms | `vanilla_slim_walk_lantern` |
| `anim.lyra.walk_poised_glide` | `locomotion` | P0 | lyra | 1500ms (`loop`) | 需自定义配件 | `prop.lyra_star_crystal` (`levitating_near_left_palm`) | b0@0ms→`audio.sfx.boot_yield_step_soft`; b1@750ms→`audio.sfx.lyra_crystal_hum_soft`; b2@1450ms | `vanilla_slim_walk_poised` |
| `anim.shared.sidestep_yield` | `locomotion` | P0 | aria/ember/lyra | 900ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms; b1@400ms→`audio.sfx.boot_yield_step_soft`; b2@850ms | `vanilla_slim_sidestep` |
| `anim.shared.ladder_wait_idle` | `locomotion` | P0 | aria/ember/lyra | 1800ms (`loop`) | 原版复用 | `—` (`none`) | b0@0ms; b1@900ms; b2@1750ms | `vanilla_slim_look_up_idle` |
| `anim.shared.swim_surface_float` | `locomotion` | P0 | aria/ember/lyra | 1400ms (`loop`) | 原版复用 | `—` (`none`) | b0@0ms; b1@700ms→`audio.sfx.boot_yield_step_soft`; b2@1350ms | `vanilla_slim_swim` |
| `anim.shared.underwater_abort_surface` | `locomotion` | P0 | aria/ember/lyra | 1100ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms→`audio.voice.shared.combat_alert_intake`; b1@420ms; b2@1000ms | `vanilla_slim_swim_upward` |
| `anim.shared.sprint_flank_reposition` | `locomotion` | P0 | aria/ember/lyra | 850ms (`loop`) | 原版复用 | `—` (`none`) | b0@0ms→`audio.sfx.boot_yield_step_soft`; b1@425ms→`audio.sfx.boot_yield_step_soft`; b2@820ms | `vanilla_slim_sprint` |
| `anim.shared.injured_limp_withdraw` | `locomotion` | P0 | aria/ember/lyra | 1400ms (`loop`) | 原版复用 | `—` (`none`) | b0@0ms→`audio.sfx.boot_yield_step_soft`; b1@840ms; b2@1350ms | `vanilla_slim_injured_limp` |
| `anim.shared.sneak_cliff_edge_brace` | `locomotion` | P1 | aria/ember/lyra | 1250ms (`loop`) | 原版复用 | `—` (`none`) | b0@0ms→`audio.sfx.boot_yield_step_soft`; b1@625ms; b2@1200ms | `vanilla_slim_sneak` |
| `anim.shared.polite_step_back_camp` | `locomotion` | P1 | aria/ember/lyra | 1100ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms; b1@450ms→`audio.sfx.boot_yield_step_soft`; b2@1050ms | `vanilla_slim_polite_turn` |
| `anim.aria.touch_star_clasp` | `emotion` | P0 | aria | 1600ms (`once`) | 瘦体覆写层 | `prop.society_star_clasp` (`none`) | b0@0ms; b1@500ms→`audio.sfx.clasp_metal_tap`; b2@1300ms→`audio.sfx.rel_stage_hearth_chime` | `vanilla_slim_collar_touch` |
| `anim.aria.dry_chuckle_nod` | `emotion` | P0 | aria | 1200ms (`once`) | 瘦体覆写层 | `—` (`none`) | b0@0ms; b1@420ms→`audio.voice.aria.dry_chuckle`; b2@1100ms | `vanilla_slim_nod_amused` |
| `anim.aria.sleeve_tug_gentle` | `emotion` | P1 | aria | 1800ms (`once`) | 瘦体覆写层 | `—` (`none`) | b0@0ms; b1@620ms→`audio.sfx.rel_stage_hearth_chime`; b2@1450ms | `vanilla_slim_gentle_reach` |
| `anim.ember.goggles_push_up` | `emotion` | P0 | ember | 1100ms (`once`) | 需自定义配件 | `prop.ember_goggles` (`head_slot`) | b0@0ms; b1@400ms→`audio.sfx.ember_goggles_click`; b2@950ms | `vanilla_slim_brow_salute` |
| `anim.ember.goggles_remove_table` | `emotion` | P1 | ember | 2100ms (`once`) | 需自定义配件 | `prop.ember_goggles` (`both_hands`) | b0@0ms; b1@850ms→`audio.sfx.ember_goggles_click`; b2@1550ms; b3@2050ms | `vanilla_slim_twohand_settle` |
| `anim.ember.hand_pause_half_inch` | `emotion` | P1 | ember | 1700ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms; b1@580ms→`audio.sfx.rel_stage_hearth_chime`; b2@1500ms | `vanilla_slim_open_offer` |
| `anim.lyra.crystal_dim_flinch` | `emotion` | P0 | lyra | 1500ms (`once`) | 需自定义配件 | `prop.lyra_star_crystal` (`levitating_near_left_palm`) | b0@0ms→`audio.voice.lyra.memory_chill_intake`; b1@450ms→`audio.sfx.lyra_crystal_drop_dissonance`; b2@1150ms | `vanilla_slim_chill_shudder` |
| `anim.lyra.hat_brim_tilt_listen` | `emotion` | P0 | lyra | 1400ms (`once`) | 瘦体覆写层 | `prop.lyra_pointed_hat` (`head_slot`) | b0@0ms; b1@480ms→`audio.voice.lyra.soft_chuckle`; b2@1280ms | `vanilla_slim_head_cant_listen` |
| `anim.lyra.mug_slide_polite_gap` | `emotion` | P1 | lyra | 1900ms (`once`) | 瘦体覆写层 | `prop.camp_lantern` (`main_hand`) | b0@0ms; b1@750ms→`audio.sfx.tin_mug_clink_warm`; b2@1400ms | `vanilla_slim_polite_pause` |
| `anim.shared.honest_uncertainty_shrug` | `emotion` | P0 | aria/ember/lyra | 1500ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms; b1@550ms→`audio.voice.aria.listening_hum`; b2@1300ms | `vanilla_slim_honest_shrug` |
| `anim.shared.gift_decline_gentle` | `emotion` | P1 | aria/ember/lyra | 1600ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms; b1@600ms→`audio.sfx.rel_stage_hearth_chime`; b2@1450ms | `vanilla_slim_decline_wave` |
| `anim.shared.breath_exhale_disagree` | `emotion` | P0 | aria/ember/lyra | 1750ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms; b1@600ms→`audio.voice.aria.disagreement_breath`; b2@1450ms | `vanilla_slim_exhale_drop` |
| `anim.aria.dialogue_attentive_lean` | `emotion` | P0 | aria | 2400ms (`loop`) | 瘦体覆写层 | `prop.aria_map_satchel` (`hip_holster`) | b0@0ms; b1@800ms→`audio.voice.aria.listening_hum`; b2@1800ms | `vanilla_slim_dialogue_aria` |
| `anim.ember.dialogue_animated_gestures` | `emotion` | P0 | ember | 2100ms (`loop`) | 瘦体覆写层 | `prop.ember_lantern` (`off_hand`) | b0@0ms; b1@650ms→`audio.voice.ember.amused_chuckle`; b2@1550ms | `vanilla_slim_dialogue_ember` |
| `anim.lyra.dialogue_calm_hand_pose` | `emotion` | P0 | lyra | 2800ms (`loop`) | 瘦体覆写层 | `prop.lyra_star_crystal` (`levitating_near_left_palm`) | b0@0ms; b1@950ms→`audio.voice.lyra.soft_chuckle`; b2@2200ms | `vanilla_slim_dialogue_lyra` |
| `anim.shared.wax_letter_open` | `tool_interaction` | P0 | aria/ember/lyra | 2400ms (`once`) | 瘦体覆写层 | `prop.society_invitation_letter` (`both_hands`) | b0@0ms; b1@650ms→`audio.sfx.wax_seal_crack`; b2@1300ms→`audio.sfx.parchment_unfold`; b3@2100ms | `vanilla_slim_read_letter` |
| `anim.shared.hold_resonance_crystal` | `tool_interaction` | P0 | aria/ember/lyra | 2200ms (`hold_until_event`) | 瘦体覆写层 | `prop.resonance_crystal` (`both_hands`) | b0@0ms; b1@450ms→`audio.sfx.crystal_chime_contact`; b2@1250ms; b3@2050ms | `vanilla_slim_cup_crystal` |
| `anim.shared.deploy_portable_beacon` | `tool_interaction` | P0 | aria/ember/lyra | 2800ms (`once`) | 需自定义配件 | `prop.portable_survey_beacon` (`both_hands`) | b0@0ms; b1@700ms→`audio.sfx.beacon_tripod_click`; b2@1950ms→`audio.sfx.crystal_chime_contact`; b3@2650ms | `vanilla_slim_kneel_place` |
| `anim.shared.staff_tap_ground` | `tool_interaction` | P0 | aria/ember/lyra | 1450ms (`once`) | 瘦体覆写层 | `—` (`main_hand`) | b0@0ms; b1@480ms→`audio.sfx.ember_wrench_ping`; b2@920ms | `vanilla_slim_staff_tap` |
| `anim.shared.calibrate_meridian_ring` | `tool_interaction` | P1 | aria/ember/lyra | 2600ms (`once`) | 需自定义配件 | `prop.portable_survey_beacon` (`both_hands`) | b0@0ms; b1@800ms→`audio.sfx.charcoal_rubbing_stone`; b2@1850ms→`audio.sfx.beacon_tripod_click` | `vanilla_slim_dial_calibrate` |
| `anim.shared.relic_inspect_empirical` | `tool_interaction` | P0 | aria/ember/lyra | 2900ms (`once`) | 原版复用 | `—` (`off_hand`) | b0@0ms; b1@750ms→`audio.sfx.boot_yield_step_soft`; b2@1600ms→`audio.sfx.relic_anomaly_ping`; b3@2550ms | `vanilla_slim_crouch_scan` |
| `anim.ember.wrench_tap_check` | `tool_interaction` | P0 | ember | 1350ms (`once`) | 需自定义配件 | `prop.ember_wrench_kit` (`main_hand`) | b0@0ms; b1@580ms→`audio.sfx.ember_wrench_ping`; b2@1220ms | `vanilla_slim_tool_tap` |
| `anim.ember.goggles_caliper_measure` | `tool_interaction` | P0 | ember | 2300ms (`once`) | 需自定义配件 | `prop.ember_wrench_kit` (`both_hands`) | b0@0ms→`audio.sfx.ember_goggles_click`; b1@650ms→`audio.sfx.ember_goggles_click`; b2@1600ms→`audio.sfx.ember_wrench_ping`; b3@2200ms | `vanilla_slim_twohand_inspect` |
| `anim.ember.lever_lock_twohand` | `tool_interaction` | P1 | ember | 2500ms (`once`) | 瘦体覆写层 | `prop.ember_wrench_kit` (`both_hands`) | b0@0ms→`audio.voice.ember.wrench_breath_intake`; b1@750ms→`audio.sfx.steam_valve_hiss`; b2@1750ms→`audio.sfx.beacon_tripod_click` | `vanilla_slim_lever_pull` |
| `anim.aria.circle_map_charcoal` | `tool_interaction` | P0 | aria | 2100ms (`once`) | 需自定义配件 | `prop.aria_field_map` (`both_hands`) | b0@0ms; b1@700ms→`audio.sfx.charcoal_pencil_sketch`; b2@1650ms→`audio.sfx.charcoal_rubbing_stone` | `vanilla_slim_write_map` |
| `anim.lyra.crystal_scan_low` | `tool_interaction` | P0 | lyra | 2400ms (`once`) | 需自定义配件 | `prop.lyra_star_crystal` (`levitating_near_left_palm`) | b0@0ms; b1@500ms→`audio.sfx.lyra_crystal_hum_soft`; b2@1350ms→`audio.sfx.atlas_frost_ink_bloom`; b3@2150ms | `vanilla_slim_palm_scan` |
| `anim.shared.mine_marker_torch_check` | `tool_interaction` | P1 | aria/ember/lyra | 2100ms (`once`) | 瘦体覆写层 | `prop.camp_lantern` (`off_hand`) | b0@0ms; b1@700ms→`audio.sfx.ember_lantern_clink`; b2@1750ms | `vanilla_slim_torch_check` |
| `anim.aria.unfold_field_map` | `prop_signature` | P0 | aria | 2300ms (`hold_until_event`) | 需自定义配件 | `prop.aria_field_map` (`both_hands`) | b0@0ms; b1@550ms→`audio.sfx.parchment_unfold`; b2@1150ms→`audio.sfx.parchment_smooth`; b3@1900ms | `vanilla_slim_hold_map` |
| `anim.aria.check_compass` | `prop_signature` | P0 | aria | 1800ms (`once`) | 需自定义配件 | `prop.aria_brass_compass` (`off_hand`) | b0@0ms; b1@550ms→`audio.sfx.brass_compass_tick`; b2@1450ms | `vanilla_slim_check_compass` |
| `anim.aria.hide_map_crease` | `prop_signature` | P0 | aria | 1950ms (`hold_until_event`) | 需自定义配件 | `prop.aria_field_map` (`both_hands`) | b0@0ms; b1@600ms→`audio.sfx.parchment_fold_tense`; b2@1250ms→`audio.sfx.brass_compass_tick`; b3@1850ms | `vanilla_slim_map_guard` |
| `anim.aria.smooth_out_crease` | `prop_signature` | P0 | aria | 2200ms (`once`) | 需自定义配件 | `prop.aria_field_map` (`both_hands`) | b0@0ms; b1@650ms→`audio.sfx.brass_compass_tick`; b2@1350ms→`audio.sfx.parchment_smooth`; b3@2000ms | `vanilla_slim_map_open_reconcile` |
| `anim.aria.pass_map_sheet` | `prop_signature` | P0 | aria | 1650ms (`once`) | 瘦体覆写层 | `prop.aria_field_map` (`main_hand`) | b0@0ms; b1@650ms→`audio.sfx.parchment_unfold`; b2@1400ms | `vanilla_slim_offer_sheet` |
| `anim.ember.goggles_pull_down` | `prop_signature` | P0 | ember | 950ms (`once`) | 需自定义配件 | `prop.ember_goggles` (`head_slot`) | b0@0ms; b1@350ms→`audio.sfx.ember_goggles_click`; b2@800ms | `vanilla_slim_goggles_pull` |
| `anim.ember.lantern_tilt_share` | `prop_signature` | P0 | ember | 1600ms (`hold_until_event`) | 需自定义配件 | `prop.ember_lantern` (`off_hand`) | b0@0ms; b1@550ms→`audio.sfx.ember_lantern_clink`; b2@1300ms | `vanilla_slim_lantern_share` |
| `anim.ember.adjust_lantern_bail` | `prop_signature` | P0 | ember | 1500ms (`once`) | 需自定义配件 | `prop.ember_lantern` (`off_hand`) | b0@0ms; b1@500ms→`audio.sfx.ember_lantern_clink`; b2@1200ms | `vanilla_slim_inspect_offhand` |
| `anim.lyra.crystal_orbit_idle` | `prop_signature` | P0 | lyra | 3200ms (`loop`) | 需自定义配件 | `prop.lyra_star_crystal` (`levitating_near_left_palm`) | b0@0ms; b1@1600ms→`audio.sfx.lyra_crystal_hum_soft`; b2@3100ms | `vanilla_slim_palm_up_hold` |
| `anim.lyra.atlas_auto_write_pause` | `prop_signature` | P0 | lyra | 2500ms (`once`) | 需自定义配件 | `prop.lyra_self_writing_atlas` (`main_hand`) | b0@0ms; b1@600ms→`audio.sfx.charcoal_pencil_sketch`; b2@1500ms→`audio.sfx.atlas_frost_ink_bloom`; b3@2350ms | `vanilla_slim_book_read_pause` |
| `anim.lyra.inspect_atlas_frost` | `prop_signature` | P1 | lyra | 2300ms (`once`) | 需自定义配件 | `prop.lyra_self_writing_atlas` (`both_hands`) | b0@0ms; b1@750ms→`audio.sfx.atlas_frost_ink_bloom`; b2@1650ms→`audio.voice.lyra.memory_chill_intake` | `vanilla_slim_atlas_frost_hover` |
| `anim.lyra.atlas_turn_facedown` | `prop_signature` | P0 | lyra | 1750ms (`once`) | 需自定义配件 | `prop.lyra_self_writing_atlas` (`both_hands`) | b0@0ms; b1@700ms→`audio.sfx.atlas_leather_close`; b2@1300ms | `vanilla_slim_close_book_lap` |
| `anim.shared.sit_campfire_quiet` | `camp_routine` | P0 | aria/ember/lyra | 4800ms (`loop`) | 原版复用 | `prop.camp_lantern` (`none`) | b0@0ms; b1@1100ms→`audio.amb.campfire_rain_silence`; b2@2800ms; b3@4400ms | `vanilla_slim_sit_camp` |
| `anim.shared.listen_to_rain` | `camp_routine` | P0 | aria/ember/lyra | 4000ms (`loop`) | 原版复用 | `—` (`none`) | b0@0ms; b1@900ms→`audio.sfx.distant_thunder_rumble`; b2@2600ms→`audio.amb.campfire_rain_silence` | `vanilla_slim_rain_watch` |
| `anim.shared.sip_warm_cup` | `camp_routine` | P0 | aria/ember/lyra | 2800ms (`once`) | 瘦体覆写层 | `prop.camp_lantern` (`both_hands`) | b0@0ms; b1@850ms→`audio.sfx.tin_mug_clink_warm`; b2@1900ms→`audio.voice.aria.camp_relief_sigh` | `vanilla_slim_drink_slow` |
| `anim.shared.leave_flint_and_salt` | `camp_routine` | P0 | aria/ember/lyra | 2700ms (`once`) | 瘦体覆写层 | `prop.memorial_keepsake_case` (`both_hands`) | b0@0ms; b1@850ms→`audio.sfx.memorial_flint_tag_place`; b2@1800ms→`audio.amb.memorial_cold_hearth`; b3@2550ms | `vanilla_slim_kneel_respect` |
| `anim.shared.camp_homecoming_pause` | `camp_routine` | P1 | aria/ember/lyra | 2200ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms; b1@750ms→`audio.motif.quiet_remembrance`; b2@1850ms | `vanilla_slim_threshold_pause` |
| `anim.aria.campfire_pour_tea` | `camp_routine` | P0 | aria | 2600ms (`once`) | 瘦体覆写层 | `prop.camp_lantern` (`main_hand`) | b0@0ms; b1@750ms→`audio.sfx.camp_tea_pour_quiet`; b2@2050ms→`audio.voice.aria.camp_relief_sigh` | `vanilla_slim_pour_tea` |
| `anim.aria.slide_tin_box_seeds` | `camp_routine` | P1 | aria | 1900ms (`once`) | 瘦体覆写层 | `prop.aria_map_satchel` (`main_hand`) | b0@0ms; b1@650ms→`audio.sfx.tin_lid_slide`; b2@1400ms | `vanilla_slim_slide_gift` |
| `anim.aria.wax_seal_map_camp` | `camp_routine` | P1 | aria | 3400ms (`loop`) | 需自定义配件 | `prop.aria_field_map` (`both_hands`) | b0@0ms; b1@1200ms→`audio.sfx.charcoal_rubbing_stone`; b2@2600ms→`audio.sfx.parchment_smooth` | `vanilla_slim_craft_lap` |
| `anim.ember.chestnut_pass` | `camp_routine` | P0 | ember | 2100ms (`once`) | 瘦体覆写层 | `prop.ember_tool_pouch` (`both_hands`) | b0@0ms→`audio.voice.ember.amused_chuckle`; b1@750ms→`audio.sfx.ember_kettle_whistle_clean`; b2@1450ms | `vanilla_slim_toss_offer` |
| `anim.ember.lantern_clean_soot` | `camp_routine` | P1 | ember | 3200ms (`loop`) | 需自定义配件 | `prop.ember_lantern` (`both_hands`) | b0@0ms→`audio.sfx.ember_lantern_clink`; b1@1000ms→`audio.voice.ember.workshop_hum_fourbeat`; b2@2400ms | `vanilla_slim_polish_lantern` |
| `anim.lyra.preheat_two_mugs` | `camp_routine` | P0 | lyra | 2900ms (`once`) | 瘦体覆写层 | `prop.camp_lantern` (`both_hands`) | b0@0ms→`audio.sfx.camp_tea_pour_quiet`; b1@750ms→`audio.sfx.tin_mug_clink_warm`; b2@1950ms→`audio.voice.lyra.contemplative_hum` | `vanilla_slim_two_mugs_pause` |
| `anim.lyra.stitch_notebook_firelight` | `camp_routine` | P1 | lyra | 3600ms (`loop`) | 瘦体覆写层 | —（空白小抄本/斗篷代理，`both_hands`） | b0@0ms; b1@1200ms→`audio.sfx.parchment_smooth`; b2@2600ms | `vanilla_slim_needle_stitch` |
| `anim.shared.sleep_bedroll_lie` | `camp_routine` | P1 | aria/ember/lyra | 4500ms (`loop`) | 原版复用 | `—` (`none`) | b0@0ms; b1@1100ms→`audio.amb.hearth_embers_soft`; b2@2900ms | `vanilla_slim_sleep` |
| `anim.shared.night_watch_seated` | `camp_routine` | P1 | aria/ember/lyra | 4200ms (`loop`) | 原版复用 | `prop.camp_lantern` (`none`) | b0@0ms; b1@1200ms→`audio.amb.night_crickets_wind`; b2@3100ms→`audio.amb.hearth_embers_soft` | `vanilla_slim_watch_seated` |
| `anim.shared.fishing_rod_idle` | `camp_routine` | P1 | aria/ember/lyra | 3600ms (`loop`) | 原版复用 | `—` (`main_hand`) | b0@0ms; b1@1400ms→`audio.amb.overworld_breeze_grass`; b2@2800ms | `vanilla_slim_fishing` |
| `anim.shared.brush_off_snow` | `camp_routine` | P1 | aria/ember/lyra | 1900ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms; b1@700ms→`audio.sfx.boot_yield_step_soft`; b2@1400ms | `vanilla_slim_brush_cold` |
| `anim.shared.morning_stretch` | `camp_routine` | P1 | aria/ember/lyra | 2500ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms; b1@850ms→`audio.amb.overworld_breeze_grass`; b2@2000ms | `vanilla_slim_stretch` |
| `anim.shared.look_up_sky` | `camp_routine` | P1 | aria/ember/lyra | 3000ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms; b1@950ms→`audio.amb.overworld_breeze_grass`; b2@2400ms | `vanilla_slim_stargaze` |
| `anim.shared.combat_brace_alert` | `rescue_mortality` | P0 | aria/ember/lyra | 900ms (`hold_until_event`) | 原版复用 | `—` (`both_hands`) | b0@0ms→`audio.sfx.combat_interrupt_alert`; b1@350ms→`audio.voice.shared.combat_alert_intake`; b2@800ms | `vanilla_slim_combat_guard` |
| `anim.shared.brace_heat_wave` | `rescue_mortality` | P1 | aria/ember/lyra | 1400ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms→`audio.voice.ember.burn_wince_hiss`; b1@580ms→`audio.sfx.steam_valve_hiss`; b2@1280ms | `vanilla_slim_shield_face` |
| `anim.shared.downed_kneel_signal` | `rescue_mortality` | P0 | aria/ember/lyra | 2400ms (`loop`) | 原版复用 | `—` (`none`) | b0@0ms; b1@600ms→`audio.sfx.downed_beacon_pulse`; b2@1800ms | `vanilla_slim_downed_kneel` |
| `anim.shared.rescue_stabilize_hold` | `rescue_mortality` | P0 | aria/ember/lyra | 2000ms (`loop`) | 原版复用 | `—` (`both_hands`) | b0@0ms; b1@500ms→`audio.sfx.rescue_channel_tick`; b2@1400ms | `vanilla_slim_rescue_kneel` |
| `anim.shared.rescue_shield_flank` | `rescue_mortality` | P0 | aria/ember/lyra | 1600ms (`hold_until_event`) | 原版复用 | `—` (`both_hands`) | b0@0ms; b1@450ms→`audio.sfx.rescue_channel_tick`; b2@1300ms | `vanilla_slim_shield_brace` |
| `anim.shared.rescue_interrupted_recoil` | `rescue_mortality` | P0 | aria/ember/lyra | 850ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms→`audio.sfx.combat_interrupt_alert`; b1@350ms; b2@750ms | `vanilla_slim_interrupt_guard` |
| `anim.shared.rescue_recovery_stand` | `rescue_mortality` | P0 | aria/ember/lyra | 1800ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms; b1@550ms→`audio.sfx.rescue_complete_breath`; b2@1500ms | `vanilla_slim_standup_breath` |
| `anim.shared.camp_rest_lean` | `rescue_mortality` | P0 | aria/ember/lyra | 3500ms (`loop`) | 原版复用 | `prop.camp_lantern` (`none`) | b0@0ms; b1@1200ms→`audio.amb.hearth_embers_soft`; b2@2700ms | `vanilla_slim_rest_lean` |
| `anim.shared.ai_zero_latency_ack` | `ai_status_thinking` | P0 | aria/ember/lyra | 750ms (`once`) | 原版复用 | `—` (`none`) | b0@0ms; b1@260ms; b2@680ms | `vanilla_slim_look_ack` |
| `anim.aria.ai_tool_think_satchel` | `ai_status_thinking` | P0 | aria | 2600ms (`loop`) | 需自定义配件 | `prop.aria_map_satchel` (`hip_holster`) | b0@0ms; b1@850ms→`audio.sfx.parchment_unfold`; b2@1900ms | `vanilla_slim_think_satchel` |
| `anim.ember.ai_tool_think_caliper` | `ai_status_thinking` | P0 | ember | 2400ms (`loop`) | 需自定义配件 | `prop.ember_goggles` (`head_slot`) | b0@0ms; b1@700ms→`audio.sfx.ember_goggles_click`; b2@1800ms→`audio.voice.ember.wrench_breath_intake` | `vanilla_slim_think_ember` |
| `anim.lyra.ai_tool_think_crystal` | `ai_status_thinking` | P0 | lyra | 2800ms (`loop`) | 需自定义配件 | `prop.lyra_star_crystal` (`levitating_near_left_palm`) | b0@0ms; b1@800ms→`audio.sfx.lyra_crystal_hum_soft`; b2@1850ms→`audio.voice.lyra.contemplative_hum` | `vanilla_slim_think_lyra` |
| `anim.shared.ai_offline_local_steady` | `ai_status_thinking` | P0 | aria/ember/lyra | 2200ms (`loop`) | 原版复用 | `—` (`none`) | b0@0ms; b1@700ms→`audio.amb.overworld_breeze_grass`; b2@1800ms | `vanilla_slim_offline_steady` |
| `anim.shared.ai_silence_companion_present` | `ai_status_thinking` | P0 | aria/ember/lyra | 3800ms (`loop`) | 原版复用 | `—` (`none`) | b0@0ms; b1@1200ms→`audio.voice.shared.companionable_silence_beat`; b2@2900ms | `vanilla_slim_quiet_presence` |

### 2. Wave 2–3 上游圣经历史提案命名 -> Wave 4 冻结 ID 归并对照表

为保持全局 `run_validation.py --mode full` 下零冗余与零断链，所有在 Wave 2–3 Markdown 圣经中出现过的历史提案别名均已收敛或映射至上述 82 项冻结 ID：

| 上游圣经提案 ID（来源文档） | 冻结归并目标 `anim.*` ID | 归并原因与说明 |
|---|---|---|
| `anim.aria.check_brass_compass`（`aria/SCENES_AND_ARCS.md`） | `anim.aria.check_compass` | 对齐 `valid_quest_node.json`、`PROLOGUE_DESIGN.md` 与 `WORLD_SPINE_BIBLE.md` 的标准拼写。 |
| `anim.aria.compass_set_aside_open`（`ROMANCE_AND_FRIENDSHIP.md`） | `anim.aria.smooth_out_crease` | 移开压图罗盘并摊平折角平视本属同一段物理连续动作，避免重复记录（仅保留给 `quest.aria.ch04_*` 等深层敞开场，切片 Beat 5 改用 `pass_map_sheet`）。 |
| `anim.aria.sign_blank_folio`（`aria/SCENES_AND_ARCS.md`） | `anim.aria.circle_map_charcoal` | 同属持炭笔在羊皮图面勾画标注/双星记号，复用同一绘笔骨轨。 |
| `anim.ember.pull_goggles_down`（`WORLD_SPINE_BIBLE.md`） | `anim.ember.goggles_pull_down` | 统一对齐 `ember/CHARACTER_BIBLE.md` 命名规范（与 `goggles_push_up` 对偶）。 |
| `anim.ember.caliper_measure`（`WORLD_SPINE_BIBLE.md`） | `anim.ember.goggles_caliper_measure` | 与 `PARTY_PROTOCOL.md` 合并为完整的“拉镜+卡尺量距+叩音”连贯工作拍。 |
| `anim.ember.wrench_valve_turn` / `release_valve_wrench` | `anim.ember.lever_lock_twohand` / `wrench_tap_check` | 分别对应重型拉闸泄压（`twohand`）与单手扳手测音（`tap_check`）。 |
| `anim.ember.raise_lantern_ready`（`PARTY_PROTOCOL.md`） | `anim.ember.lantern_tilt_share` | 统一为左手倾提暖光方灯示警/照路的专用提灯表演。 |
| `anim.ember.campfire_roast_skewer`（`PROLOGUE_DESIGN.md`） | `anim.ember.chestnut_pass` | 统一对齐 `ember/CHARACTER_BIBLE.md` 糖炒栗子角色味觉锚点。 |
| `anim.lyra.hover_star_crystal`（`PROLOGUE_DESIGN.md`） | `anim.lyra.crystal_orbit_idle` | 统一对应掌心上方 `12cm` 青蓝立方星晶日常悬停自转。 |
| `anim.lyra.close_atlas_resolve` / `atlas_close_facedown` / `atlas_close_far_end` | `anim.lyra.atlas_turn_facedown` | 合并三处圣经中的合拢反扣自书星图册表达，统一为一条高张力隐私保障动作。 |
| `anim.lyra.hat_brim_shield_rain`（`lyra/SCENES_AND_ARCS.md`） | `anim.lyra.hat_brim_tilt_listen` / `anim.shared.listen_to_rain` | 室内/社交掀帽檐由 `hat_brim_tilt_listen` 承载，雨棚压帽挡雨由 `listen_to_rain` 承载。 |
| `anim.lyra.stargaze_quiet`（`PROLOGUE_DESIGN.md`） | `anim.shared.look_up_sky` / `ai_silence_companion_present` | 仰首观星由 `look_up_sky` 承载，长时段静默观景由 `ai_silence_companion_present` 承载。 |
| `anim.shared.sit_quiet_companion`（`RELATIONSHIP_SYSTEM.md`） | `anim.shared.sit_campfire_quiet` | 统一为营地篝火/任意安全平地静坐陪伴基座。 |
| `anim.shared.memorial_place_flint_salt`（`MORTALITY_AND_GRIEF.md`） | `anim.shared.leave_flint_and_salt` | 统一对齐 `WORLD_SPINE_BIBLE.md` 与 `PARTY_PROTOCOL.md` 规范命名。 |

---

## 六、Playable-on-Paper Slice 完整「数据流 → 动画 → 音频」追踪表（Data-to-Animation Trace）

> 本表严格服务 `ACCEPTANCE.md` 要求的可在纸面通关的 Wave 4 八拍垂直切片：以本地 `server_tick`（`20 TPS = 50ms/tick`）为统一时钟源，完整贯穿**初遇 → 路线选择 → 入队 → 意外遗物核验 → 行程分歧与拒绝改订 → 路径 A（战斗突袭与被打断救援） / 路径 B（零云端调用静默营地变体） → 记忆回调**。表中每一条 `inter.*`、`life.*`、`dlg.*`、`dyn.*`、`anim.*`、`audio.*` 均已由 Wave 4 对应文件在磁盘注册实装。

### 1. 主线切片追踪表（Beat 1–5 & Beat 8 共通主干 + 路径 A「中断救援」）

| 切片节拍 | 基准 Tick / 时序窗 (`T+ms`) | 数据层输入（交互 / 任务 / 状态 / 对白 ID） | 激活 `anim.*` 与关键骨骼/道具流 | 同步 `audio.*` 打击点 (`offset_ms`) | 静音/无障碍/取消边界证明 |
|---|---|---|---|---|---|
| **Beat 1**<br>初遇联络 | `tick 0..92`<br>(`0..4600ms`) | 玩家右键打开火漆函后按住 `350ms` 调谐晶石：`pro.node.invitation` -> `pro.node.crystal_contact`；触发 `inter.practical.crystal_tune_contact`；对话 `dlg.multi.slice_first_contact_crystal` | 1. `anim.shared.wax_letter_open` (`2400ms`, `both_hands` 持 `prop.society_invitation_letter`)：`b1@650ms` 右拇指撬蜡 -> `b2@1300ms` 摊平信纸。<br>2. 接续 `anim.shared.hold_resonance_crystal` (`hold_until_event`, `prop.resonance_crystal`)：`b1@450ms` 掌心亮起青白谐振环。 | `650ms`: `audio.sfx.wax_seal_crack` (`0`)<br>`1320ms`: `audio.sfx.parchment_unfold` (`+20`)<br>`430ms`（第二动作起算）: `audio.sfx.crystal_chime_contact` (`-20`) | 若玩家选中了 `muted=true` 或直接跳过序章，`cancellation_cleanup` 于 `140ms` 内收起信笺与晶石，仅留单行字幕 `[晶石 · 清亮共鸣回波]`；**0 云端调用**即可走完预置中文开篇。 |
| **Beat 2**<br>路线初探 | `tick 93..180`<br>(`0..2400ms` 并行分支) | 玩家选路进入解谜预览（以**艾莉娅路线 A** 主演示，并列示 B/C 路线对比）：`pro.puzzle.aria_survey_marks` / `ember_mechanism_repair` / `lyra_rune_star` | - **A 艾莉娅**：`anim.aria.unfold_field_map` (`b1@550ms` 展红叉图、`b2@1150ms` **右肩麻花辫前拨压角**）接 `anim.aria.circle_map_charcoal` (`b1@700ms` 炭笔圈注)。<br>- **B 艾姆柏**：`anim.ember.goggles_pull_down` (`b1@350ms` 下扣护目镜) -> `goggles_caliper_measure` (`b1@650ms` 量缝、`b2@1600ms` 扳手叩音)。<br>- **C 莉拉**：`anim.lyra.crystal_scan_low` (`b1@500ms` 悬晶低扫、`b2@1350ms` **自书星图凝霜停笔**)。 | A: `parchment_unfold`(`0`), `parchment_smooth`, `charcoal_pencil_sketch`(`0`)<br>B: `ember_goggles_click`(`0`), `ember_wrench_ping`(`0`)<br>C: `lyra_crystal_hum_soft`(`-40`), `atlas_frost_ink_bloom`(`0`) | 任意路线均可随时转身沿南侧安全撤离小径离开，水下触发 `underwater_abort_surface` 即时收图/合册/收卡尺，绝不卡死地形。 |
| **Beat 3**<br>招募启程 | `tick 181..270`<br>(`0..2600ms`) | `pro.ending.first_evening_aria` 结束，玩家显式发出 `FOLLOW`：`inter.practical.confirm_partner_travel`（`requires_explicit_player_intent: true`）；对白 `dlg.aria.slice_recruit_accept` | `anim.aria.campfire_pour_tea` (`b1@750ms` 稳倾野艾草茶，左手拢辫护胸) -> 起身接 `anim.aria.pass_map_sheet` (`b1@650ms` 四折副图递出交接) -> 进入 `anim.aria.walk_measured_stride` (`1300ms` 巡行循环)。 | `750ms`: `audio.sfx.camp_tea_pour_quiet` (`0`)<br>`2050ms`: `audio.voice.aria.camp_relief_sigh`<br>交接后: `audio.sfx.rel_stage_hearth_chime` | `prop.society_star_clasp` 仅由 `idempotency_key` 发放 1 次；切入跟随时 `party.rule.formation_open_and_flanks` 将艾莉娅定位至玩家左后 `3.0` 格，前方 `2.0` 格准星绝对净空。 |
| **Beat 4**<br>意外遗物与延迟查证 | `tick 271..410`<br>(`0..7000ms`) | 荒野拾得未知来历黄铜遗物，主轨（艾莉娅单人）触发 `inter.show.unexpected_relic_check`；三人分支可选 `party.scene.trio_caravan_relic_audit`；模板 `dyn.tpl.relic_unexpected_find_verify`（`never_invent_past: true`）；对白 `dlg.aria.slice_relic_unverified`（主轨）/ `dlg.multi.slice_relic_verification`（三人分支） | 1. **0ms 本地响应**：`anim.shared.ai_zero_latency_ack` (`0–150ms` 转头接眼)。<br>2. **初勘 (`0–2900ms`)**：`anim.shared.relic_inspect_empirical`（`b1@750ms` 半步外落蹲、`b2@1600ms` 绕光探边不盲摸）。<br>3. **延迟工具等待 (`>350ms` 未回包)**：`anim.aria.ai_tool_think_satchel`（`b1@850ms` 右手掀挎包翻笔记页；三人分支下艾姆柏对应 `ai_tool_think_caliper`、莉拉对应 `ai_tool_think_crystal`）。<br>4. **本界未验兜底**：若工具返回未知，无缝转入 `anim.shared.honest_uncertainty_shrug`（`b1@550ms` 克制摊掌 `18°`）。 | `1600ms`: `audio.sfx.relic_anomaly_ping` (`0`)<br>思考中 `850ms`: `audio.sfx.parchment_unfold`<br>未验摊手 `550ms`: `audio.voice.aria.listening_hum` / `lyra.contemplative_hum` (`-20`) | **零转圈 UI**：若此时云端/工具超时或玩家转身取消（`CancellationRequest`），`120ms` 内合拢挎包，丢弃迟到回包，走 `dlg.aria.slice_relic_unverified` 诚实线，绝不伪造配方或历史。 |
| **Beat 5**<br>分歧与拒绝改订 | `tick 411..530`<br>(`0..5200ms`) | 艾莉娅力推绕南线远路；玩家使用 `inter.refusal.travel_disagreement_refuse` 拒绝并改要就地补盾备料；触发 `rel.rule.conflict_cooling_window`、`dyn.tpl.travel_refused_local_alternative` & `dlg.multi.slice_travel_refusal_revised_plan` | 1. **核对罗盘起手 (`0–1800ms`)**：`anim.aria.check_compass`（`b1@550ms` 右手弹开黄铜盖、左掌平托等待指针定稳）。<br>2. **玩家拒绝 → 顿悟停拍 (`1800–3550ms`)**：`anim.shared.breath_exhale_disagree`（前 `400ms` 僵住半拍，`b1@600ms` 深呼气双肩沉落 `2.5cm`）。<br>3. **摊平交图改线 (`3550–5200ms`)**：`anim.aria.pass_map_sheet`（`b1@650ms` 将按手头实料重折的路线副图页平推递交，**严格不复用 `quest.aria.ch04_*` 专属的 `hide_map_crease` / `smooth_out_crease` 折角动作**）。 | `550ms`: `audio.sfx.brass_compass_tick` (`0`)<br>停顿呼吸 `570ms`: `audio.voice.aria.disagreement_breath` (`-30` 先行铺垫)<br>改线交图 `650ms`: `audio.sfx.parchment_smooth`（`PLAYABLE_SLICE.md v1.1.0` 纸面铺平音效）/ `audio.sfx.parchment_unfold`（`pass_map_sheet:b1@650ms` 绑定位） | **保护 Ch.4 折角高潮**：遵循 `CRIT-006` 与 `PLAYABLE_SLICE.md v1.1.0` 边界，`hide_map_crease` / `smooth_out_crease` 保留给 `quest.aria.ch04_*`；拒绝出行带来 **0 惩罚**（`respect +3`, 无道德绑架台词），绝不编造未走过的过去。 |
| **Beat 6 (路径 A)**<br>战斗突袭与被打断救援 | `tick 531..920`<br>(含 `600 tick` 倒地窗与打断重拉) | **Adventure 难度**：怪物突袭触发 `surv.rule.combat_interrupt_banter` -> `mort.state.downed` (倒地 `600 ticks`) -> 玩家按住 `inter.practical.rescue_downed_channel`（`$target_companion`）；中途遭箭击退打断后再次稳住拉起；主轨单人用 `dlg.aria.slice_rescue_callout`，三人分支加 `surv.rule.{rescue_protect_player,rescue_stabilize_teammate}` 与 `dlg.multi.slice_interrupted_rescue` | 1. **遇袭第 0 刻 (`T=0ms`)**：`anim.shared.combat_brace_alert` (`60ms` 混合) **强切一切谈话**并置位 `CancellationRequest`。<br>2. **倒地待救**：主轨倒地艾莉娅（或三人分支伤员）切入 `anim.shared.downed_kneel_signal`（半跪撑地 + 右臂抬示 + 琥珀赤红脉动环）；三人分支在场同伴执行 `anim.shared.rescue_shield_flank`（卡位挡刀）或 `rescue_stabilize_hold`（**稳伤 `0.5x` 减半衰减**，不时 `b2@1400ms` 回头看敌）。<br>3. **施救被打断 (`interrupt_resets_channel: true`)**：玩家被箭击退瞬间 `anim.shared.rescue_interrupted_recoil` (`850ms`, `b0@0ms` 撤手护胸、**`750ms` 零僵直复位**)，倒地剩余 `ticks` 不重置亦不扣罚。<br>4. **二次拉起成功**：读条满格瞬间触发 `anim.shared.rescue_recovery_stand` (`1800ms`, `b1@550ms` 喘息起身 + `60 tick` 无敌帧) -> `injured_limp_withdraw` 撤往掩体。 | `0ms`: `audio.sfx.combat_interrupt_alert` (Rank `100`, 强压制) + `350ms` `combat_alert_intake` (Rank `95`, `beat 1`)<br>倒地 `600ms`: `audio.sfx.downed_beacon_pulse` (Rank `92`)<br>施救 `500ms`: `audio.sfx.rescue_channel_tick` (Rank `90`)<br>被打断 `0ms`: **硬切中止** `rescue_channel_tick` 绝不继续误导<br>成功 `550ms`: `audio.sfx.rescue_complete_breath` (Rank `88`, `+20ms`) | **暂停/卡顿冻结保护**：若途中玩家按 ESC 暂停或遇 `MSPT > 120ms`，客户端立即冻帧呼吸与脉冲光环（不随墙钟乱跳），`downed_timer` 严格停表，故障恢复保持 `preserve_pre_fault_state`；全程 **0 LLM 调用**。 |
| **Beat 8**<br>记忆回调 | `tick 1400+`<br>(`0..2200ms`) | 归营或次日雨歇，满足 `save_id` 亲历条件，玩家出示拓片/线索 `inter.show.field_memory_evidence`；回调 `dyn.mem.travel_refusal_plan_revised` / `dyn.mem.interrupted_rescue_witnessed` + `dlg.aria.slice_memory_callback`（主轨共同经历）/ `dlg.multi.slice_memory_callback`（独立探路或多人区分亲历/未亲历分支） | - 若回调同行分歧改订：艾莉娅触发 `anim.aria.check_compass` (`b1@550ms` 弹盖定针) 或 `anim.aria.touch_star_clasp` (`b1@500ms` 轻抚金星扣)。<br>- 三人分支回调坦诚共守边界：莉拉触发 `anim.lyra.atlas_turn_facedown` (`b1@700ms` 闷声反扣自书册)；艾姆柏触发 `anim.ember.goggles_push_up` (`b1@400ms` 推镜直视)。 | `550ms`: `audio.sfx.brass_compass_tick` / `500ms`: `clasp_metal_tap` / `700ms`: `atlas_leather_close`；紧接 `audio.motif.memory_callback_echo` (`-16 LUFS` 轻量回响) | **跨存档/缺席隔离**：未目击该事件（如留守营地的同伴）触发 `dyn.mem.unwitnessed_camp_disclosure_gate` 时绝不播放“早已知情”动作，仅保持常规倾听与追问（`ai_zero_latency_ack`）。 |

### 2. 路径 B 专项追踪：零云端调用静默营地变体（Beat 7 · Quiet Zero-Cloud-Call Camp Variant）

- **测试条件**：`offline_mode: true`、`cloud_calls: 0`、`per_tick_llm_calls: 0`、连续 `12000 ticks`（10 分钟真实游戏时间）玩家挂机造建筑或坐在营火边发呆。
- **确定性状态与动画流水**：
  1. **自主归营作息（`T=0..60s`）**：脱战满 `100 ticks` 后，若为雨夜先触发 `life.camp.rain_return_dry_out`（艾莉娅播 `anim.aria.wax_seal_map_camp`，离火两步烘干羊皮图；艾姆柏播 `anim.ember.lantern_clean_soot`；莉拉播 `anim.lyra.stitch_notebook_firelight`），随后无事可忙自动进入 `life.camp.fire_tending_silence` 与 `life.afk.breathing_room_zero_cloud`。
  2. **玩家主动邀坐与无言默契（`T=60s+`）**：玩家点击 `inter.camp.invite_sit_hearth`（立即抢占结束 `life.*` 作息）或长按发起 `inter.quiet.wordless_nod_and_handwarmer`；对话路由至 `dlg.multi.slice_quiet_camp_silence`（`is_silence: true`, `cost_class: offline_authored_only`）。
  3. **动作与声画表现**：
     - 全员（或当前随行同伴）平滑混入 `anim.shared.sit_campfire_quiet`（`4800ms` 慢呼吸循环，偶尔向火苗转头或递上 `anim.aria.campfire_pour_tea` / `anim.ember.chestnut_pass`）及 `anim.shared.ai_silence_companion_present`（`3800ms` 循环，**视线温和望向同方向雨幕/炉火，绝不死盯玩家**）。
     - 若开启 `muted: false`：音频仅托底播放 `audio.amb.campfire_rain_silence`（`>= 60%` 空气留白）与 1 次 `audio.voice.shared.companionable_silence_beat`；**零提示催促气泡、零“你在吗”、零模型请求**。
     - 若开启 `muted: true`：全部音频输出归零，仅短暂展示 1 条 `<= 48` 字单行字幕后彻底保持画面清净，任由玩家独享长时间的安心建造与发呆时光。

---

## 七、工作例详析（Worked Example）

> 以下选取艾莉娅招牌动作组合 **`anim.aria.unfold_field_map`（P0 · `custom_accessory_geometry_required`）** 作为标准研发样板，完整展示如何从结构化 JSON 落到客户端渲染与低成本兜底：

1. **输入状态门控**：`alive(char.aria) == true` 且 `in_combat == false`；玩家在序章路线 A 勘验（`pro.puzzle.aria_survey_marks`）或红叉河谷（`quest.world.ch02_red_ink_valley`）触发对话或实勘。
2. **时序与骨轨执行**：
   - `t = 0ms`：`blend_in_ms: 180`；`right_arm` 探向 `hip_satchel`（`prop.aria_map_satchel` 活页掀开 `15°`），`left_arm` 协同抽出羊皮图。
   - `t = 550ms` (`beat_index: 1`)：羊皮图平面骨展开到位，正面的绿褐地形、蓝河道与红 `X` 面向胸前上方 `35°` 呈示；同步触发 `audio.sfx.parchment_unfold`（`0ms` 零偏）。
   - `t = 1150ms` (`beat_index: 2`)：`braid_hair` 第 2–3 节子骨向前滑过右肩并由右手顺势轻压住纸页左角，同步播放 `audio.sfx.parchment_smooth`，完成 `Aria-Trio.png` 角色辨识瞬间定格。
   - `t = 1900ms` (`beat_index: 3`)：双手稳持左右图边，切换至 `hold_until_event` 保持阅读注视直至台词段落结束。
3. **异常中断与降级**：
   - 若 `t = 900ms` 突然有苦力怕靠近导致 `in_combat == true` 或同伴坠入水塘：立即触发 `cancellation_cleanup`——`150ms` 内对折隐藏 `prop.aria_field_map` 回归 `hip_satchel`，`braid_hair` 回垂右肩，切换 `anim.shared.combat_brace_alert`（`60ms`）或 `anim.shared.underwater_abort_surface`（`80ms`）。
   - 若工程处于 P0 早期尚未制作多折地图与辫链几何体：自动启用 `low_cost_fallback`（`fallback_pose_id: "vanilla_slim_hold_map"`, `uses_vanilla_slim_only: true`），复用 `PlayerModel(ModelLayers.PLAYER_SLIM)` 双手持原版地图姿态并加上微抬头注视动作，零错误运行。

---

## 八、上游对接、未决风险与既有代码库工程待办

1. **上游依赖与闭环状况**：
   - 本文件与 `animations.json` 的全部 82 条 `dependencies` 均严格绑定已落盘的 Wave 1–3 ID（`char.*`、`prop.*`、`pro.*`、`quest.*`、`mort.*`、`surv.*`、`party.*`、`rel.*`、`rom.*`），`timing_beats[].audio_sync_cue_id` 与 `@audio-director` 的 64 项 `audio.*` 100% 实名互通，并已由 `@interaction-designer`、`@companion-life` 与 `@dialogue-designer` 引用绑定。
2. **既有代码库增量工程落点（对接 `schemas/runtime_mapping.md` §四 `eng.p1.animation_and_audio_hooks`）**：
   - **`AriaCompanionClientRenderer.java`**：保留 `ModelLayers.PLAYER_SLIM`（`slim = true`）基底与 `<= 64`（规范 `<= 48`）字符气泡通道；新增 `AriaAnimationPoseController` 在 `setupAnim(...)` 中按 `anim_id` 混入瘦体旋转覆写曲线、状态机混合计时（`blend_in_ms / blend_out_ms`）与 `cancellation_cleanup`。
   - **`AriaCompanionEntity.java`**：通过 `SynchedEntityData` 增加轻量枚举/短字符串状态槽（当前 `active_anim_id` + `anim_start_tick`），确保单人/多人联机动作同步、`LookControl` 零延迟 `ai_zero_latency_ack` 衔接，以及服务端暂停/区块卸载时的动画冻帧同步。
   - **自定义配件层（P1 分批交付）**：新增独立 `HumanoidAccessoryLayer` 挂接可折叠地图、活页护目镜、物理提灯、右胯星图册与掌心悬浮星晶；所有配件未就绪前自动走 `low_cost_fallback`（`uses_vanilla_slim_only: true`），绝不卡死 P0 主流程。
3. **未决与需实机检验事项**：
   - 坐姿高度微调与披风穿模（如艾莉娅穿深蓝斗篷坐木台阶、莉拉宽帽檐仰望 `look_up_sky` 时与背包/盾牌的夹角微调）需待 Wave 6 之后工程实机渲染阶段按实际方块碰撞体调优关键帧弧度。
