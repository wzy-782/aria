# Aria 本地战斗、生存与故障恢复行为规格书（`LOCAL_SURVIVAL_AI.md`）

- **归属目录**：`design/narrative-v1/survival/`
- **负责人**：`@combat-behavior-designer`
- **关联数据文件**：[`survival_behavior.json`](survival_behavior.json)（严格校验于 `schemas/mortality_survival.schema.json`，版本 `1.0.0`）
- **协同契约**：`design/narrative-v1/mortality/`（`@mortality-designer`，共享 `mortality_survival.schema.json`）、`design/narrative-v1/party/`（`@party-designer`，编队与发言打断协议）
- **交付性质声明**：本文件为 **narrative-v1 叙事与行为设计规格书**，基于对当前仓库（NeoForge 1.21.1 `AriaCompanionEntity.java`、`AriaWorldData.java`、`ActionAllowlist.java`、`AriaBridgeService.java`）的只读分析编写，**不声称已实现实机战斗 AI、自定义动画或线上运行基准测试**；所有延迟与预算上限均为确定性架构约束。

---

## 一、核心架构原则与零云端不变式

### 1.1 100% 本地确定性权威（Zero-Cloud, Zero-Per-Tick LLM）

所有移动、寻路、地形险情评估、战斗交锋、血量撤退、救援护卫、跨维传送门保护、区块卸载挂起与故障脱困，全部在本地 Minecraft 服务端（NeoForge `ServerLevel`）的确定性 `server_tick` 循环内执行：

| 架构不变式 | 规格约束 | 对应 Schema / 契约字段 |
|---|---|---|
| **零云端依赖** | Python 后端离线、模型超时、网络断开或玩家关闭云端润色时，全部战斗与生存逻辑零降级运行 | `cloud_independent: true`, `fallback.offline_safe: true` |
| **零每刻推理** | 任何战斗、避险、寻路、倒地守护或常规移动刻（tick）严禁触发 LLM 请求（`0 calls/tick`） | `zero_per_tick_llm: true`, `cost_class: "local_zero_cost"` |
| **本地唯一状态权威** | 生命值、伤害归因、倒地计时、撤退状态、故障脱困与死亡判定均由本地确定性逻辑掌管，模型绝不可写入或干预 | `source_of_truth.authority: "local_game_deterministic"`, `llm_may_mutate_state: false` |
| **显式意图移动围栏** | `FOLLOW` / `STAY` 仍严格遵守 `ActionAllowlist.java` 与 `has_explicit_movement_intent()`；本地避险仅执行临时战术位移，危机解除后自动恢复玩家持久化的命令模式 | `AllowedActionType` (`NONE`, `FOLLOW`, `STAY`, `LOOK_AT_PLAYER`) |
| **单界实证模组兼容** | 绝不硬编码任何必装第三方模组 ID；对未知模组方块、流体、机械挤压与持续状态效果一律按当前存档（`save_id`）实测结果动态建立经验避险缓存 | `epistemic_layer: "save_observed"`, `modded_hazard_empirical` |
| **绝不静默复活** | 任何故障恢复、数据修复或跨维召回在执行前必须先核对 `companion_state != permanently_dead`；已永久阵亡同伴绝不重建实体或恢复行动 | `mort.state.permanently_dead`（`allowed_next_states: []`） |

### 1.2 从现有 v1.0.0 原型到 v1.1+ 的演进边界

通过只读检查现有 `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java`：
- **现有能力（v1.0.0 已观察）**：具备基础 `FloatGoal`、`FollowOwnerGoal`（3.5 格起跟、2.2 格停步、24 格传送）、`LookAtOwnerGoal`、`SafeIdleGoal`、`findSafePositionNear()` / `isSafeStandPos()` 安全落点扫描、以及基于 `AriaWorldData` 的单同伴去重守卫；当前 `hurt()` 临时豁免摔落/溺水/卡墙/仙人掌/甜浆果/挤压并将单次伤害封顶 `4.0F`。
- **v1.1+ 演进目标（本规格定义）**：
  1. 将单同伴 `ownerToCompanion` 扩展为按 `char.aria` / `char.ember` / `char.lyra` 索引的多同伴生存实体，各自加载专属 `SurvProfileRecord`。
  2. 将“一刀切环境免伤”升级为**技术故障免责 + 真实玩家风险分难度结算**：卡墙/挤压/寻路错步/传送门失步等技术事故由本地恢复器无损脱困；而真实战斗击杀、战斗击退入险或无视警告硬闯高危地形，则交由 `@mortality-designer` 的难度规则（`casual` / `adventure` / `hardcore`）确定性结算。
  3. 保留玩家友伤保护（`owner` 攻击默认免疫，防止混战误伤同伴触发非预期死亡）。

---

## 二、三位同伴的差异化战斗与生存配置（`surv.profile.*`）

三位成年同伴在共享同一套客观世界规则与安全底线的前提下，拥有鲜明且贴合职业经历的本地战斗与生存风格——**拒绝扁平化刻板印象**（艾莉娅不是胆小怕事，艾姆柏不是“爆炸狂人”或无脑送死，莉拉不是手无寸铁的脆皮书呆子）。

### 2.1 核心参数对比总览

| 维度 | `surv.profile.aria`（艾莉娅 · 野外制图师） | `surv.profile.ember`（艾姆柏 · 矿镇工程师） | `surv.profile.lyra`（莉拉 · 星图学者） |
|---|---|---|---|
| **战术定位** | 稳健控距、地形预警与侧翼盾护 | 前压抗压、近战击退与读条拆危 | 中远控场、远程火力压制与异常侦测 |
| **风险容忍度 (`risk_tolerance_0_to_1`)** | `0.38`（谨慎务实，先留退路再交手） | `0.68`（果断敢顶前排，但恪守停机红线） | `0.45`（冷静观察边界，不冲乱战亦不弃队） |
| **战术撤退血线 (`retreat_health_pct`)** | `0.40`（40% 撤退，滞回恢复线 `0.65`） | `0.28`（28% 强制撤退，滞回恢复线 `0.55`） | `0.35`（35% 撤退，滞回恢复线 `0.60`） |
| **首选交战距离（格）** | `4.0 – 8.0`（高地/侧翼牵制，备选近身盾挡） | `1.5 – 4.5`（近中程前压击退，提灯照暗角） | `6.0 – 12.0`（中远程精准点控，规避近身围殴） |
| **超距归队阈值 (`regroup_distance_blocks`)** | `14` 格（优先沿已验证路径稳妥汇合） | `18` 格（允许更宽侧翼绕行，失视 60 刻折返） | `16` 格（保持高视野视线，断视时主动靠拢） |
| **急救挡刀特例底线** | 队友倒地或玩家正在拉人时，可下探至 `22%` 血量继续举盾遮挡 | 队友倒地或玩家正在拉人时，可下探至 `18%` 血量继续前顶击退 | 队友倒地或玩家正在拉人时，可下探至 `25%` 血量坚持压制远程 |
| **绝对自保硬红线** | 任何时候绝不主动跳入岩浆、虚空或 `> 5` 格致死落差 | 绝不因逞强跳入岩浆/虚空或替他人硬吃必死自爆 | 绝不站桩硬吃持续毒云/凋零/未知模组持续掉血区 |

---

### 2.2 `surv.profile.aria` — 艾莉娅（Aria）：地形优先与盾护退路型

- **性格映射**：常年独行踏勘养成的习惯——开打前先扫一眼脚下落差与回撤路线；平时克制爱留余地，但若玩家正在救援读条或同伴倒地，她会毫不犹豫举盾站到最吃紧的缺口上断后。
- **交战与控距策略**：
  - 首选占据比目标高 `1–2` 格的稳固实心方块或玩家侧翼 `4–8` 格位置；优先拦截从侧后方包抄玩家或靠近玩家营地建筑/箱子的敌对生物。
  - 面对**苦力怕引信**（检测到 `swell > 0` 或距离 `<= 4.5` 格）：立即后撤至 `>= 7.5` 格并优先把苦力怕引离玩家、倒地同伴和已放置容器；若退路被堵且持盾，面向爆炸方向举盾吸收伤害并拒绝贴脸硬拼。
- **危险规避清单 (`danger_avoidance_tags`)**：
  - `lava`、`cliff_drop`、`void_edge`、`creeper_fuse`、`drowning`、`fall_damage`、`fire_spread`、`powder_snow`、`modded_hazard_empirical`、`unstable_falling_block`
  - **地形细节**：路径评估器对艾莉娅施加更高的悬崖边缘惩罚权重（距离 `>= 4` 格深渊边缘 `1.5` 格内代价 `+40`）；发现头顶悬空沙砾/滴水石锥或脚下细雪时自动绕行 `2` 格。
- **血量撤退、回血与举盾优先级**：
  1. `health_pct <= 0.40`（且无正在进行的紧急救援护卫）触发战术撤退：优先向玩家身后安全实心格或 `>= 6` 格外的掩体移动，撤退全程保持面向最近威胁侧身举盾。
  2. 抵达掩体且连续 `30 tick (1.5s)` 未受击后，执行自备干粮/回血补给（不消耗玩家箱子或未经授权的背包物品）；仅当血量恢复至 `>= 0.65`（滞回防抖 `25%` 带宽）后才重新投入正面交战。
  3. 仅携带低耐久护盾或未持盾时，提高闪避步频并优先寻找实体方块遮挡远程弹道。
- **双重救援优先级 (`rescue_priority_order`)**：
  1. `clear_immediate_lethal_hazard`：先排除施救点 `4.0` 格内的苦力怕引信、蔓延火焰/岩浆与贴脸高攻近战。
  2. `shield_player_rescuing`：检测到玩家进入救援引导（`player_rescuing == true`）时，立刻抢占玩家与最近威胁连线的中点（距玩家 `1.5–2.2` 格），举盾阻挡击退与弹道，确保救援读条不被打断。
  3. `stabilize_downed_teammate`：玩家尚未抵达倒地队友身边时，沿安全路径快速贴近倒地队友至 `<= 2.5` 格并持续稳定照看（与 `@mortality-designer` 对齐：在安全站位维持稳定期间使 Adventure 倒地倒计时衰减速率减半至 `0.5x`，单次倒地最多延长 `+300 tick / +15s`，但最终拉起仍须玩家在 `3` 格内完成 `3.5s` 普通引导或 `2.0s` 携带食物/药水/绷带引导）。
  4. `escort_injured_to_cover`：队友被救起转为 `injured` 后，主动伴随护送至安全掩体或营地方向 `6–10` 格。
  5. `regroup_with_player`：局势稳定后回到玩家侧后编队位。

---

### 2.3 `surv.profile.ember` — 艾姆柏（Ember）：前压击退与停机红线型

- **性格映射**：在灰炉镇矿井与机械间摸爬滚打练就的干脆利落——面对突袭敢先顶上去用击退替大家撑开作业空间，但她的核心底线是“机器可以报废，人绝不是耗材”，绝不为了逞强跳过保命停机红线。
- **交战与控距策略**：
  - 首选 `1.5–4.5` 格近中程交战，优先处理贴近玩家或冲向远程队友（如莉拉）的高攻近战敌怪（僵尸猪灵、卫道士、蜘蛛、劫掠兽等），利用重击击退与短步横移打断敌方连招。
  - 随身暖光提灯（`prop.ember_lantern`）在低光照矿洞提供本地近距视野参考（仅作为 AI 暗角威胁扫描加权，不擅自破坏或放置方块污染玩家建筑）。
  - 面对**苦力怕引信**：先打出一记短距击退拉开距离再后撤至 `>= 6.5` 格，绝不硬抗贴脸自爆。
- **危险规避清单 (`danger_avoidance_tags`)**：
  - `lava`、`void_edge`、`creeper_fuse`、`drowning`、`fall_damage`、`suffocation_crush`、`modded_hazard_empirical`、`kinetic_crush_hazard`、`high_voltage_or_heat_modded`
  - **工程与模组实证细节**：对挤压、活塞/动力旋转机械伤害、未知热力或高压模组方块特别敏感；只要在当前存档实测到非原版持续伤害或挤压扣血，立即将该方块/实体类型写入本存档经验危险缓存并外扩 `2.5` 格避让半径——“先拍停机闸，再看图纸”。
- **血量撤退、回血与举盾优先级**：
  1. `health_pct <= 0.28` 触发强制“停机撤离”：先对最近贴脸敌怪尝试一次短击退或侧滚拉开 `3` 格距离，随后沿无阻挡路线撤至玩家侧后或掩体后回血。
  2. 血量回升至 `>= 0.55`（滞回带宽 `27%`）后再重新压上；若护甲/临时缓冲耗尽且多敌围攻，自动把交战距离外推至 `3.5–5.0` 格转为游走拉扯。
  3. 玩家正在施救倒地队友时，若艾姆柏自身 `health_pct > 0.18`，允许临时延后撤退，专门卡在通道口挡刀防击退，直至读条结束或触及 `18%` 硬停机线。
- **双重救援优先级 (`rescue_priority_order`)**：
  1. `bodyblock_and_knockback_for_player_rescue`：玩家引导拉人期间，优先前顶击退任何试图闯入 `3.5` 格内打断玩家读条的近战威胁。
  2. `guard_downed_teammate_perimeter`：在倒地队友周边 `3.0` 格内主动建立防线、拉走贴脸仇恨，防止倒地现场被怪彻底堵死。
  3. `clear_immediate_lethal_hazard`：驱离靠近倒地点的苦力怕与敌方近战，避开岩浆/塌方区。
  4. `stabilize_downed_teammate`：玩家被远距缠住无法立刻接近时，切入倒地队友 `<= 2.5` 格内进行护卫与稳定照看（触发 `0.5x` 倒计时缓释，上限 `+300 tick`，仍由玩家完成 `3.5s/2.0s` 拉起）并给出清晰离线方位提示。
  5. `tactical_disengage_and_regroup`：掩护完成或触及停机血线后有序归队。

---

### 2.4 `surv.profile.lyra` — 莉拉（Lyra）：中远压制与异常边界预警型

- **性格映射**：习惯先看清规律与边界再出手的成年学者——战场上不惊慌、不挤进近战乱堆挡住玩家挥刀，而是站稳外围视线压制远程火力、监测毒云/凋零/异界模组异常并提前拉开安全距离。
- **交战与控距策略**：
  - 首选 `6.0–12.0` 格中远程站位，持续维持与目标的无遮挡视线；当敌怪逼近至 `< 4.0` 格时，优先执行后撤步拉开距离（利用实心地形绕桩，绝不背对悬崖盲目倒退）。
  - 优先锁定远程干扰源（骷髅、掠夺者、烈焰人、女巫、潜影贝、恶魂）与持续范围施法生物，降低玩家在狭道、跨桥或救援读条期间被打断的概率。
- **危险规避清单 (`danger_avoidance_tags`)**：
  - `lava`、`cliff_drop`、`void_edge`、`creeper_fuse`、`drowning`、`fall_damage`、`wither_or_magic_aoe`、`dragon_breath_or_cloud`、`modded_hazard_empirical`、`unstable_portal_frame`
  - **异常与模组实证细节**：监测滞留药水云、龙息、凋零玫瑰、未知模组粒子区域与异常持续状态效果；首次观察到未验证模组方块/流体造成减益或伤害时，立即在 `save_id` 经验缓存记录该来源、撤出 `4.0` 格安全边界，并可通过受冷却限制的离线短气泡提醒玩家“前方地表有未知灼蚀反应，建议先绕开测试”（静音开启时不出声）。
- **血量撤退、回血与掩体优先级**：
  1. `health_pct <= 0.35` 或同时承受中毒/凋零/燃烧等持续掉血状态且 `health_pct <= 0.50` 时，优先脱离范围伤害云雾 -> 寻找可遮挡远程弹道的实体柱/墙后 -> 执行本地回血与状态缓释。
  2. 血量回升至 `>= 0.60` 且脱离持续伤害区域后，重新回到 `6–12` 格支援位。
- **双重救援优先级 (`rescue_priority_order`)**：
  1. `suppress_ranged_interrupters`：玩家施救期间优先压制/吸引所有正在瞄准玩家的远程生物（箭矢、火球、潜影贝导弹），消除最常见的读条打断源。
  2. `stabilize_downed_teammate`：在安全站位贴近倒地队友 `<= 2.5` 格执行稳定护持（`0.5x` 倒计时缓释，上限 `+300 tick`，最终仍由玩家引导拉起），并优先将战线引离滞留毒云/火焰边缘。
  3. `shield_player_rescuing`：场内无远程威胁时，补位至施救侧翼形成视觉与身体掩护。
  4. `clear_immediate_lethal_hazard`：规避并引导小队远离爆炸物、悬崖与未知模组持续危害区。
  5. `regroup_with_player`：危机解除后回到玩家侧后 `4–6` 格支援编队位。

---

### 2.5 经验实证模组危害处理机制（Empirical Modded Hazard Cache）

为落实 `CANON.md` “绝不硬编码必装第三方模组、将未知机制视作需实证核验的观察现象”原则，本地生存 AI 内置一套轻量、零 LLM、按 `save_id` 隔离的**经验危险缓存（Empirical Hazard Cache）**：

1. **只读识别信号**：记录引起非友伤扣血或负面持续状态（`harmful` `MobEffect`）的来源键：`block_id`（脚下/接触方块）、`fluid_id`（接触流体）、`entity_type_id`（造成环境/挤压伤害的实体）、`damage_type_id`。
2. **首次实测触发（1-Strike Learning）**：当同伴因非原版预设清单中的方块/流体/装置连续 `>= 2` 次受击（或单次承受 `>= 15%` 最大生命值伤害）时：
   - 立即把该 `source_key` 写入当前存档的经验危险集合，设定避让半径 `2.5–4.0` 格与寻路节点惩罚权重 `+250`（等价于岩浆级禁行）。
   - 仅当前在场目击的同伴即时学会该条避险缓存；未在场同伴须等归队后由本地共享环境标记同步或亲自目击才生效，避免跨存档污染（不同 `save_id` 完全独立）。
3. **过期与验证刷新**：经验缓存支持存档级持久化；若玩家用方块覆盖/改造地形使接触检测不再触发伤害，同伴可正常通过覆盖后的安全实心层，绝不会误把玩家的正常装饰木板永久拉黑。
4. **严格不改地形**：同伴在规避原版或模组危险时，**绝不擅自破坏、挖掘或放置方块**改变玩家建筑或红石机关（与 `companion-life` 零未授权改图原则一致）。

---

## 三、严格中断优先级层次与打断协议（Rank 1–100）

采用与 Minecraft `GoalSelector` 一致的约定：**`priority_rank` 数值越小，优先级越高（`1` 为最高，`100` 为最低）**。同一 `server_tick` 内，高优先级层级立即抢占并挂起所有低优先级目标，无需等待对话、动画或云端请求自然结束。

### 3.1 七层确定性优先级总表

| 层级 | `priority_rank` 范围 | 代表规则 ID | 行为职责 | 被打断目标（`interrupts_categories`） |
|---|---|---|---|---|
| **Tier 0：引擎故障冻结与防呆** | `1 – 9` | `surv.recovery.*`（暂停/卸载/卡顿/传送门保护帧/虚空寻路纠偏） | 防止技术缺陷导致不公平掉血、超时或卡死 | 打断一切战斗、救援计时、移动、对话与日常 |
| **Tier 1：致命危险与战斗瞬时中断** | `10 – 25` | `surv.rule.combat_interrupt_banter` (10)<br>`surv.rule.lethal_hazard_avoidance` (12)<br>`surv.rule.modded_hazard_empirical` (15)<br>`surv.rule.health_retreat_hysteresis` (18) | 立即脱离岩浆/悬崖/虚空/溺水/苦力怕/实证模组危害；低血撤退回血；**即刻静音并取消/挂起闲聊与排队云端回复** | `dialogue_banter`, `ambient_routine`, `camp_idle`, `formation_spacing`, `follow_stay_idle`, `pending_cloud_reply` |
| **Tier 2：倒地锁定与紧急救援支援** | `26 – 40` | `surv.rule.downed_self_lockout` (26)<br>`surv.rule.rescue_protect_player` (28)<br>`surv.rule.rescue_stabilize_teammate` (32)<br>`surv.rule.portal_pad_safety` (36)<br>`surv.rule.stuck_oscillation_break` (38) | 自身倒地锁定行动；活同伴护卫施救中的玩家或守卫/稳定倒地队友；传送门与卡死即时纠偏 | `combat_roam`, `follow_stay_command`, `formation_spacing`, `dialogue_banter`, `ambient_routine`, `camp_idle` |
| **Tier 3：战术交战、地形步态与超距归队** | `41 – 55` | `surv.rule.unreliable_terrain_step` (42)<br>`surv.rule.regroup_to_owner` (50) | 常规协战、控距输出、易塌/移动地形落脚筛选、超出 `regroup_distance_blocks` 自动汇合 | `dialogue_banter`, `ambient_routine`, `camp_idle`, `look_at_player` |
| **Tier 4：玩家显式 `FOLLOW` / `STAY` 指令** | `56 – 70` | `surv.rule.explicit_command_resume` (60) | 执行并恢复经 `ActionAllowlist` 校验的玩家显式 `FOLLOW` 或 `STAY` 指令（`STAY` 下遇 Tier 1 致命险允许 `3–6` 格临时避险后返位） | `ambient_routine`, `camp_idle` |
| **Tier 5：编队间距与主动对话注视** | `71 – 85` | （与 `@party-designer` 编队规则协同；`LOOK_AT_PLAYER`） | 门洞/梯子/窄矿道礼让防卡位；安全时回应玩家主动交互并注视玩家 | `camp_idle`, `ambient_routine` |
| **Tier 6：营地日常、环境反应与共享闲聊** | `86 – 100` | （Wave 4 `life.*` / `dlg.multi.*`） | 长段舒适安静、营地打理、低频环境反应与共享闲聊；遇任何 Tier 0–3 事件瞬时让位 | 无（最低层） |

> **关键设计核对（满足 Brief 硬顺序）**：
> **`战斗/致命危险 (Tier 1)` > `倒地/紧急救援 (Tier 2)` > `玩家显式 FOLLOW/STAY 指令 (Tier 4)` > `对话/日常/环境闲聊 (Tier 5–6)`**。
> 仅引擎技术故障冻结（Tier 0）位于最顶层以保证公平性；任何危险都在 **0 tick 延迟**内直接压制对话与闲聊。

### 3.2 战斗/危险瞬时静音与云端回复取消协议

当 `in_combat == true` 或任一 Tier 1 规则触发时，本地桥接层与实体状态机同步执行以下 4 步（零 LLM 调用）：

1. **即时静音闲聊**：正在排队或播放的 `dlg.multi.*` 多人闲聊、`life.*` 环境感叹与非紧急普通对话气泡**立即中断并清空**（不留尴尬的“今晚吃什么”悬在头顶打怪）。
2. **取消在途云端请求**：向 `AriaBridgeService` 触发 `CancellationRequest(request_id)`；若云端慢回复仍晚到，因 `in_combat` 状态变更或 `request_id` 已取消，按 `late_reply_policy: "discard_if_stale"` 直接丢弃，绝不补刷过时台词。
3. **离线战术短提示（遵守静音开关）**：
   - 若 `muted == false` 且冷却就绪（同类危险提醒冷却 `>= 160 tick / 8s`，多人同危仅 1 名最相关同伴发声，绝不三人刷屏）：可弹出 `<= 24` 字的本地离线短气泡（例：艾莉娅“右边苦力怕，退三步！”、艾姆柏“先拉人，我顶着缺口！”、莉拉“小心头顶弓手，我压住它！”）。
   - 若 `muted == true`（静音模式）：严格保持文字与语音沉默，仅通过本地姿态、举盾与 HUD/小地图风险图标传达信息。
4. **脱战恢复滞回（Anti-Flap）**：所有可见威胁清除且玩家与全员同伴连续 `100 tick (5s)` 未受敌对伤害后，才把战斗中断锁解除；之前被打断的常规闲聊直接丢弃（不强行续讲五分钟前的笑话），关键剧情节点则按任务检查点安全待命。

### 3.3 与 `@party-designer` 的编队防卡位衔接

与 `design/narrative-v1/party/PARTY_PROTOCOL.md` 中冻结规则（`party.rule.anti_interruption_turn_taking`、`party.rule.formation_open_and_flanks`、`party.rule.formation_tight_spaces_and_player_yield`、`party.rule.mid_quest_swap_continuity`、`party.rule.regrouping_and_camp_roster`）一一对齐：
- **战斗瞬时接管**：一旦 `in_combat == true`，`party.rule.formation_open_and_flanks` 立刻交出移动控制权给 `surv.profile.*` 战术站位与 `surv.rule.*` 中断逻辑；同时禁止通过 `party.rule.mid_quest_swap_continuity` 在倒地读秒期间把 `downed` 同伴切回营地以绕过 Adventure 救援窗口。
- **开阔地形**：按活同伴数量动态分配扇形侧后站位（距玩家 `2.5–3.5` 格，彼此间距 `>= 1.8` 格），禁止站在玩家正前方 `1.5` 格准星掘进/放置扇区内。
- **狭窄空间（门洞、1–2 格宽矿道、桥面、梯子）**：本地空间探针检测到玩家左右可通行宽度 `<= 2` 格时，自动切换为**纵列礼让模式**：同伴退至玩家身后 `2.0–4.5` 格单列排开，关闭对玩家的碰撞推挤（避免把正在搭桥或潜行探边的玩家挤下虚空/岩浆）。
- **超距汇合与水域乘船**：入水立即触发 `FloatGoal` 保持水面呼吸，氧气 `< 40%` 优先游向最近气室或水面；常规超出同伴 `regroup_distance_blocks`（`14 / 18 / 16` 格）时主动寻路靠拢，若因乘船/滑翔翼或地形阻断导致距离超过 `28` 格硬阈值（或寻路卡死达 `60` tick），由 `party.rule.regrouping_and_camp_roster` 移交 `surv.recovery.pathfinding_failure` 待玩家踏上安全陆地后无伤安全汇聚。

---

## 四、故障恢复规格与“技术故障 vs 合法风险”判定矩阵

### 4.1 十一项本地确定性故障恢复规格（`surv.recovery.*`）

| 恢复记录 ID | 触发条件 (`fault_trigger`) | 检测阈值 (`detection_threshold_ticks`) | 本地确定性恢复动作 | 关联死亡故障 ID (`escalates_to_mortality_fault_id`) |
|---|---|---|---|---|
| `surv.recovery.pathfinding_failure` | 寻路器连续无法算出通往主人/目标的可达路径，或超出 `28` 格硬距离被阻断 | `60` tick (3s) | 降级为局部直线避障试探 20 刻；仍不可达且处于 `FOLLOW` 时，扫描玩家附近安全实心格执行无伤回归传送；若处于 `STAY` 则原地保持安全警戒不强行传送 | `mort.fault.pathfinding_stuck_hazard` |
| `surv.recovery.stuck_oscillation` | 意图移动状态下 40 刻净位移 `< 0.35` 格，或 80 刻内在相邻 2 格内折返 `>= 4` 次，或卡入实体方块窒息/挤压 | `40` tick (2s) | 清空路径缓存并把卡阻方块加入临时避让 200 刻；若卡墙窒息/实体挤压立即向最近安全空气格微移 `1–2` 格，满 `100` 刻仍卡死则安全传送至玩家身旁且不扣血 | `mort.fault.pathfinding_stuck_hazard` |
| `surv.recovery.unreliable_modded_terrain` | 脚下支撑塌陷（沙砾/细雪/刷落方块）、移动活塞/模组动态结构穿模，或未知模组方块引发非战斗异常卡顿/夹伤 | `10` tick (0.5s) | 立即中止该路径段、尝试跳跃/侧移至稳定实心方块，并将该方块/实体类型记入本存档 `save_id` 经验危险缓存；穿模或跌出动态载具时执行安全复位 | `mort.fault.unreliable_terrain_clip` |
| `surv.recovery.portal_transit_safety` | 玩家穿越主世界/下界/末地传送门或跨维传送 | `20` tick (1s) 同步窗口（含 `100` tick / 5s 落地保护） | 随行活同伴自动挂起进入跨维同步队列，抵达目标维后优先在传送门外围与玩家站位附近执行 `isSafeRecoveryPad` 扫描（屏蔽末地虚空与下界岩浆海）；未找到安全格则吸附至玩家已确认的实心脚下格并赋予 `100` tick（5s）落地防跌落/抗火保护 | `mort.fault.portal_transition_desync` |
| `surv.recovery.void_pathing_rescue` | 非战斗击退情形下（寻路失误、跨维加载落出末地黑曜石台、区块边缘穿底）实体进入虚空高度（`y < minBuildHeight - 2`） | `1` tick（即时拦截） | 立刻取消本次虚空伤害并将同伴无伤拉回主人最近一次记录的实心安全坐标（或当前维度安全站位），记录技术故障恢复日志，绝不触发 Hardcore 死亡 | `mort.fault.void_pathing_bug` |
| `surv.recovery.chunk_unload_suspend` | 同伴所在区块进入未加载/即将卸载状态（或超出服务端模拟距离） | `1` tick（即时冻结） | 立刻冻结该同伴全部 AI tick、环境伤害与 Adventure 倒地救援倒计时，将精确位置、血量、`companion_mode` 与 `downed_timer_ticks` 持久化到 `AriaWorldData`/NBT；区块重载或玩家召回时精确还原，零离线暗杀 | `mort.fault.chunk_unload_suspend` |
| `surv.recovery.pause_freeze` | 单人暂停菜单开启、集成服务器暂停或 `/tick freeze` 生效 | `1` tick（即时冻结） | 所有计时器（倒地窗口、撤退滞回、卡死判定、冷却）严格基于已推进的 `server_tick` 而非系统墙钟；暂停期间推进量为 `0`，解除暂停后从精确刻度续算 | `mort.fault.server_pause_freeze` |
| `surv.recovery.lag_spike_guard` | 单刻真实耗时 `> 250ms` 或连续 20 刻平均 MSPT `> 120ms` | `5` tick（快速介入） | 暂停卡死/震荡检测累积（防高延迟误传送）、屏蔽因 tick 跳帧放大的窒息/挤压补判、延长正在进行的救援读条防抖宽限 `20` tick、并把寻路重算频率限流至每同伴 `20` tick 一次防止进一步拖垮 TPS | `mort.fault.server_tick_lag_spike` |
| `surv.recovery.owner_disconnect_suspend` | 主人玩家断开连接、退出世界或切换维度离线 | `1` tick（即时休眠） | 立即将活着的随行同伴转入安全休眠态（停止仇恨吸引、冻结环境伤害与倒地倒计时、持久化营地/随行快照）；主人重连后按存档快照恢复，避免断线期间同伴在多人服被怪白打致死 | `mort.fault.player_disconnect_freeze` |
| `surv.recovery.corrupt_state_rebuild` | 实体坐标出现 `NaN`/无限值/超界、同一同伴出现重复实体 UUID、或 NBT 缺失损坏 | `1` tick（加载/自检拦截） | 先核验 `AriaWorldData` 中该同伴是否 `permanently_dead`（若已永久死亡，直接销毁异常残留实体，绝不静默复活）；若存活，则按 `resolveDuplicates` 保留唯一主实体并把损坏状态安全重建至营地或主人身旁安全格 | `mort.fault.corrupt_state_reconstruct` |
| `surv.recovery.offline_backend_continuity` | 本地 Python 后端不可达、心跳超时、云端模型返回错误或玩家切换离线模式 | `1` tick（无缝接管） | 本地战斗、避险、救援、故障恢复与离线短气泡 100% 持续运行零中断；清空超时的挂起云端请求且不阻塞主游戏线程；后端恢复重连后仅同步增量 `save_observed` 事件摘要 | `null`（纯本地连续性保障，不涉及死亡故障升级） |

### 4.2 增强型安全落点扫描算法（`isSafeRecoveryPad`）

在现有 `AriaCompanionEntity.findSafePositionNear` / `isSafeStandPos` 基础上，v1.1+ 故障脱困与跨维到达统一采用以下确定性校验：

```text
function isSafeRecoveryPad(level, pos, saveEmpiricalHazards):
  1. 边界与加载检查：
     - pos 必须在 level.minBuildHeight + 1 .. level.maxBuildHeight - 2 之间
     - pos 所在区块必须已完全加载（isLoaded）
  2. 支撑层检查（pos.below()）：
     - 顶面必须稳固（isFaceSturdy(UP)）
     - 不得为流体、岩浆块、营火、细雪、仙人掌、甜浆果、凋零玫瑰、或处于 saveEmpiricalHazards 黑名单中
     - 不得为悬空下落的沙砾/沙子/滴水石锥上方不稳定格
  3. 身体占位检查（pos 与 pos.above()）：
     - 两格碰撞箱均为空且无流体（既非水也非岩浆）
     - 两格内无火焰、毒云、龙息或 saveEmpiricalHazards 标记的持续伤害区
  4. 周边跌落防护（仅跨维传送门与虚空脱困强制启用）：
     - 至少 2 个水平相邻方向存在同高度或落差 <= 2 格的实心支撑（避免把同伴刷在 1x1 悬崖尖刺上）
     - 末地维额外校验：优先选在黑曜石出生台内部或距已知陆地边缘 >= 1 格处
  5. 兜底回退：
     - 扫描半径 1..5 格（按主人朝向背面 -> 侧翼 -> 四向螺旋）全部失败时：
       a) 若主人当前正站在实心安全格（onGround && !inLava && !inVoid），允许重叠吸附至主人脚下安全格并关闭 40 tick 碰撞推挤；
       b) 若主人本身正在空中飞行/跳岩浆/悬空搭桥，则把同伴暂挂于跨维/恢复缓冲队列（无敌且不消耗倒地计时），待主人踏上实心安全格的下一刻立即落地。
```

### 4.3 发往 `@mortality-designer` 的边界判定交接清单（Technical Fault vs Legitimate Risk）

为确保 `survival/` 与 `mortality/` 两侧对“该无损脱困还是该进入死亡/倒地结算”**零歧义、零扯皮**，本地伤害归因器在每次致命伤害前生成确定性 `damage_attribution_context`，按以下硬边界分流：

| 场景编号 | 具体边界情景 | 分类归属 | 判定依据（确定性信号） | 期望结果 |
|---|---|---|---|---|
| **EC-01** | 同伴在狭窄矿道、楼梯或门框寻路绕圈、卡墙窒息或被实体挤压至残血/致死 | **技术故障** (`is_unfair_engine_fault: true`) | `DamageTypes.IN_WALL` / `CRAMMING` 或近 60 tick 内存在 `stuck_detected == true` 且非敌对生物直接攻击 | 拦截致死伤害 -> `surv.recovery.stuck_oscillation` -> 安全复位至主人身旁（Hardcore 亦不死） |
| **EC-02** | 跨主世界/下界/末地传送门时，同伴被刷在悬空传送门外、下界岩浆池上或末地黑曜石台外跌落虚空 | **技术故障** (`is_unfair_engine_fault: true`) | 距离最近一次维度切换 `<= 100 tick`（5s，与 `mort.fault.portal_transition_desync` 统一）或 `portal_transit_grace == true` | 拦截致死伤害 -> `surv.recovery.portal_transit_safety` / `void_pathing_rescue` -> 拉回安全到达台 |
| **EC-03** | 寻路器计算错误导致同伴在**非战斗状态**自己走下末地岛边缘跌入虚空 | **技术故障** (`is_unfair_engine_fault: true`) | `in_combat == false` 且近 60 tick 无敌对击退记录（`last_hostile_knockback_ticks > 60`） | 拦截虚空致死 -> `surv.recovery.void_pathing_rescue` -> 拉回主人最后实心安全格 |
| **EC-04** | 玩家带同伴在末地主岛/外岛贴边激战，同伴被末影龙、潜影贝或敌怪**击飞**坠入虚空 | **合法玩家风险** (`is_unfair_engine_fault: false`, `mort.fault.void_combat_knockback`) | `in_combat == true` 且近 60 tick 存在有效敌对攻击/击退归因 | 移交 `@mortality-designer` 按难度结算（Casual 营地休养 / Adventure 若 `<= 12` 格内有最近实心崖边则将倒地体吸附至崖边开启 600 tick 倒地窗口，否则超时结案 / Hardcore 立即永久死亡） |
| **EC-05** | 同伴在正常战斗中被苦力怕炸飞、被僵尸/骷髅/劫掠兽/凋灵/Boss 围杀致血量归零 | **合法玩家风险** (`is_unfair_engine_fault: false`, `mort.fault.legitimate_combat_damage`) | 有效敌对 `DamageSource`，无停服/卡顿/卡墙故障标志 | 移交 `@mortality-designer` 按难度结算（Casual -> `recovering_at_camp`；Adventure -> `downed` 600 tick；Hardcore -> `permanently_dead`） |
| **EC-06** | 玩家在岩浆湖上方单格搭桥且无护栏，或面对已发出经验警告的岩浆/模组酸液仍强令同伴持续冲锋/贴边硬扛 | **合法玩家风险** (`is_unfair_engine_fault: false`, `mort.fault.legitimate_environmental_hazard`) | 同伴已避险或发出预警，但在有效敌对击退或高危探索中因玩家战术冒进承受合法环境伤害 | 移交 `@mortality-designer` 按难度结算 |
| **EC-07** | 同伴第一次踩到**未知第三方模组**的隐形伤害方块/无明显特征的毒液/旋转齿轮并瞬间暴毙 | **技术故障/首次实证保护** (`is_unfair_engine_fault: true`, `mort.fault.unreliable_terrain_clip` 仅限首次未知秒杀) | 来源不在原版危险表且**尚未**录入当前存档 `save_id` 的经验危险缓存 | 触发首次实证止损：保留 `1.0 HP` 强制弹回安全格、立刻拉黑该模组方块并提示玩家；若玩家之后仍强迫反复硬踩已记录的黑名单危害，则转为 `mort.fault.legitimate_environmental_hazard` |
| **EC-08** | 玩家在 Adventure 模式拉人读条期间，因单人暂停、区块卸载、断线或服务端卡顿尖峰导致时间流逝 | **技术故障** (`is_unfair_engine_fault: true`, `mort.fault.{server_pause_freeze,chunk_unload_suspend,player_disconnect_freeze,server_tick_lag_spike}`) | `server_paused` / `!chunk_loaded` / `owner_disconnected` / `lag_spike_active` | 严格冻结倒地倒计时与读条抖动，绝不离线或卡顿判死 |
| **EC-09** | 玩家在 Adventure 模式拉人读条期间，因未清理周边敌怪被骷髅射断/僵尸击退（读条重置且倒计时不重置），或玩家主动放弃救援撤离导致倒计时耗尽 | **合法玩家风险** (`is_unfair_engine_fault: false`, `mort.fault.rescue_window_expired`) | 正常推进的 `server_tick`（无故障标志）下 `downed_timer_ticks` 归零 | 确定性转为 `permanently_dead`，触发遗物托管与纪念碑流程 |
| **EC-10** | 同一致命事件因网络重传、多插件事件监听或区块重入触发第二次死亡包 | **技术故障/幂等去重** (`is_unfair_engine_fault: true`, `mort.fault.duplicate_death_packet`) | `dedup_death_event_guard == true` 且 `companion_id` 已在 `death_events_processed` 账本中 | 幂等丢弃重复包，不重复掉落、不重复建碑、不重复扣关系 |

---

## 五、确定性本地测试用例矩阵（Deterministic Test Cases）

所有用例均可在无网络、无 LLM、无 GUI 的纯确定性服务端/单测环境中运行，**每条用例均强制断言 `per_tick_llm_calls == 0` 与 `cloud_calls == 0`**。

| 用例编号 | 测试场景 | 初始前置条件 | 确定性输入步骤 | 必过断言 |
|---|---|---|---|---|
| **TC-SURV-01** | 三角色撤退血线与滞回防抖 | 三同伴均存活且处于 `active_follower`，无倒地队友 | 分别令三者血量降至 `39%` / `27%` / `34%`，再缓慢回血至 `45%` / `40%` / `45%`，再回血至 `66%` / `56%` / `61%` | 首次降线全部进入撤退态；中段回血因未达滞回恢复线（`65%`/`55%`/`60%`）均保持掩体不横跳；达线后恢复协战；`llm_calls == 0` |
| **TC-SURV-02** | 战斗瞬间静音与取消在途云端闲聊 | 三人营地共享闲聊正在请求云端（`request_id=req-42`），头顶挂有闲聊气泡 | Tick 100 刷出敌对僵尸进入 8 格触发 `in_combat=true`；Tick 120 模拟迟到的云端回复到达 | Tick 100 当刻立即清空闲聊气泡并发出 `CancellationRequest(req-42)`；Tick 120 迟到回复被 `discard_if_stale` 丢弃；角色切入戒备 |
| **TC-SURV-03** | 静音模式下的战斗生存零发声 | `muted=true`，`offline_mode=true`，艾莉娅跟随中遇苦力怕引信 | 苦力怕进入 3.5 格开始膨胀 | 艾莉娅立即后撤至 `>= 7.5` 格并举盾；零气泡输出、零语音/聊天文本、零云端调用 |
| **TC-SURV-04** | 玩家施救时的双重护卫分工 | Adventure 模式，艾姆柏倒地（`downed`, 600 tick），玩家开始引导拉人，场内有 1 近战僵尸 + 1 远程骷髅 | 艾莉娅与莉拉均存活且满血，执行 80 tick 模拟 | 艾莉娅抢占玩家与僵尸连线中点举盾阻击退；莉拉优先锁定并压制骷髅防箭矢打断；玩家读条顺利完成，艾姆柏转为 `injured` |
| **TC-SURV-05** | 仅剩一名健康同伴的倒地守卫与稳态缓释 | Adventure 模式，艾莉娅倒地（600 tick），艾姆柏存活且玩家被阻隔在 12 格外 | 艾姆柏血量 `60%`，先清除倒地点 2 只敌怪后进入 `<= 2.5` 格稳态照看 200 tick | 清怪期间执行 `guard_downed_teammate_perimeter` 击退清场；进入 `<= 2.5` 格稳态照看 200 tick 期间艾莉娅倒计时仅消耗 `100 tick`（`0.5x` 速率，单次上限 `+300 tick`，仍需玩家引导拉起）；若艾姆柏血量降至 `<= 18%` 则触发停机保命撤离不白送双亡 |
| **TC-SURV-06** | `STAY` 指令下的局部避险与返位 | 玩家显式下达 `STAY` 让艾莉娅停在 `(10, 64, 10)` | 在 `(11, 64, 10)` 倒入岩浆触发 Tier 1 避险；200 tick 后玩家收走岩浆 | 艾莉娅立刻局部侧移 4 格脱险（不改为 `FOLLOW`）；岩浆清除并脱战 100 tick 后自动回到 `(10, 64, 10)` 维持 `STAY` |
| **TC-SURV-07** | 寻路失败与卡死/震荡脱困传送 | 艾姆柏处于 `FOLLOW`，被 2 格高栅栏墙完全隔离在 15 格外；或被强制在 2 个台阶间往返卡死 | 推进 60 tick（寻路失败）/ 100 tick（震荡未解） | 触发 `surv.recovery.pathfinding_failure` / `stuck_oscillation`，通过 `isSafeRecoveryPad` 扫描安全落点无伤传送至玩家附近，不触发任何死亡或扣血 |
| **TC-SURV-08** | 未知第三方模组持续危害实证缓存 | `save_alpha` 与 `save_beta` 加载同一整合包，均含未知方块 `modx:acid_grate` | 在 `save_alpha` 让莉拉首次触碰 `modx:acid_grate` 受非原版持续伤害 | 首次触发保护止损并写入 `save_alpha` 经验黑名单，后续路径自动绕行 `>= 2.5` 格；切到 `save_beta` 验证缓存完全隔离为空 |
| **TC-SURV-09** | 跨主世界/下界/末地传送门安全到达台与 100-tick 保护窗回归（GP-008） | Hardcore 模式，三人 `FOLLOW` 随玩家进入末地传送门，黑曜石台边缘临近虚空 | 玩家跨维抵达末地；在落地后第 `99` 刻模拟跨维失步滑出平台，在第 `101` 刻模拟末影龙战斗击飞出平台 | 三名同伴均经 `isSafeRecoveryPad` 落在黑曜石台内安全实心格并带统一的 `100 tick`（5s）保护帧（与 `mort.fault.portal_transition_desync` 对齐）；第 `99` 刻失步滑落触发 `surv.recovery.void_pathing_rescue` 无伤拉回，第 `101` 刻保护窗到期后的敌对击飞交由 `mort.fault.void_combat_knockback` 正常结算 |
| **TC-SURV-10** | 非战斗寻路落虚空 vs 战斗击飞落虚空 | Hardcore 模式两对照存档 | A 组：`in_combat=false` 寻路滑落 `y=-66`；B 组：`in_combat=true` 被末影龙击飞跌落 `y=-66` | A 组触发 `surv.recovery.void_pathing_rescue` 无伤拉回陆地；B 组按合法玩家风险交由 Hardcore 结算 `permanently_dead` |
| **TC-SURV-11** | 区块卸载/重载与单人暂停冻结倒计时 | Adventure 模式，莉拉 `downed` 剩余 `300 tick` | 先置 `paused=true` 推进 1000 模拟刻；再置 `paused=false, chunk_loaded=false` 推进 1000 刻；最后序列化重载 | 暂停与卸载期间剩余时间严格维持 `300 tick` 不变；重载后精确恢复 `downed` 与 `300 tick` |
| **TC-SURV-12** | 服务端卡顿尖峰保护 | Adventure 模式，玩家正在读条救艾莉娅（已完成 60%），艾姆柏正在走廊移动 | 连续 6 刻注入 `MSPT=320ms` 模拟卡顿尖峰 | 艾姆柏不误触发卡死传送；玩家救援读条获得 20 tick 抖动宽限不被误重置；无虚空/窒息误杀 |
| **TC-SURV-13** | 损坏状态修复遵守永久死亡不可逆 | Hardcore 存档中 `char.lyra == permanently_dead`，`char.aria == active_follower` 但坐标注入 `NaN` | 触发加载自检 `surv.recovery.corrupt_state_rebuild` | 艾莉娅无伤重建至主人安全格；莉拉保持 `permanently_dead` 且拒绝生成实体（零静默复活） |
| **TC-SURV-14** | 离线后端全程生存连续性 | 断开 Python 后端（`offline_mode=true`），三同伴满编遭遇夜间袭击 | 连续模拟 1200 tick 战斗、撤退、救援护卫与脱战归队 | 全部生存 AI 完整执行无报错、无卡顿，`llm_calls == 0`，所有战术提示优雅走本地离线短句 |

---

## 六、端到端实战演练实例（Worked Example：裂隙崖边中断救援）

> **场景设定**：Adventure 难度，主世界深板岩裂隙靠近下界传送门前哨，离线模式（`offline_mode: true`），三人满编（`char.aria`、`char.ember`、`char.lyra` 均为 `active_follower`），玩家此前下达过 `FOLLOW`。当前正在播放一条营地后的轻松路途闲聊。

1. **Tick `0`（突袭触发与 Tier 1 瞬时打断）**：
   - 两只烈焰人（从半开下界门缝游出）与一只深洞骷髅锁定队伍，玩家受击进入 `in_combat = true`。
   - `surv.rule.combat_interrupt_banter`（Rank `10`）当刻抢占：立即清空正在显示的闲聊气泡、取消任何待发送对话、触发 Wave 4 动画 `cancellation_cleanup`（`<= 150ms` 内收起地图与星图册）。
2. **Tick `10–90`（差异化站位展开）**：
   - **艾姆柏（`risk=0.68`, 交战距 `1.5–4.5` 格）**主动前压拦截近逼的烈焰人，利用击退把敌怪挡在传送门护栏外侧；
   - **艾莉娅（`risk=0.38`, 交战距 `4–8` 格）**占住玩家左侧高一格的深板岩台阶，同时检测到右后方悬崖落差 `9` 格，标记高危避让带；
   - **莉拉（`risk=0.45`, 交战距 `6–12` 格）**退至石柱侧翼，优先点压高处骷髅并避开地面蔓延火焰。
3. **Tick `140`（合法战斗倒地与 Tier 2 救援分工）**：
   - 艾姆柏被两道火球连击并承受燃烧伤害，血量跌破 `28%` 后正试图后撤，却被第三发合法敌对火球命中归零。
   - 归因器校验：`in_combat == true`、合法敌对伤害源、无故障标志 -> 移交 `@mortality-designer` Adventure 规则 -> 艾姆柏进入 `downed`（可见倒地窗口 `600 tick / 30s`）。
   - `surv.rule.downed_self_lockout`（Rank `26`）锁定艾姆柏行动；离线提示弹出单行气泡（艾莉娅：“艾姆柏倒了！你快拉她，我挡左侧！”）。
4. **Tick `180`（玩家开始引导拉人 + 护卫协同）**：
   - 玩家贴近艾姆柏按住交互开始救援读条。
   - `surv.rule.rescue_protect_player`（Rank `28`）激活：
     - **艾莉娅**立刻切至玩家与近逼烈焰人的连线中点举盾承伤（即使血量降至 `35%`，因处于急救挡刀特例底线 `22%` 以上仍坚守不退）；
     - **莉拉**执行 `suppress_ranged_interrupters`，持续干扰高台骷髅防止冷箭打断玩家读条。
5. **Tick `220`（单人暂停 + 短暂卡顿尖峰压力测试）**：
   - 玩家按 ESC 暂停 15 秒接电话：`surv.recovery.pause_freeze`（Rank `2`）使 `server_tick` 停滞，倒地剩余窗口严格定格在 `520 tick`，绝不偷走一毫秒。
   - 恢复后 Tick `235` 出现一次 `310ms` 单刻卡顿：`surv.recovery.lag_spike_guard`（Rank `4`）给予救援读条 20 tick 防抖宽限，避免读条无故清零。
6. **Tick `260`（救援成功、护送与脱战恢复）**：
   - 玩家读条完成，艾姆柏转为 `injured`，进入低血掩体护送；艾莉娅和莉拉清理残敌。
   - Tick `380` 脱战满 `100 tick`，三人沿安全实心通道自动恢复玩家的持久化 `FOLLOW` 编队，且全程 **`llm_calls = 0`、`per_tick_llm_calls = 0`**。

---

## 七、Wave 4 动画与音效预留挂钩（非 JSON 引用）

遵循 `DEC-006` 规范：`survival_behavior.json` 中**不写入任何尚未注册的 `anim.*` 或 `audio.*` ID**，所有 Wave 4 联动需求统一登记于下表供 `@animation-director` 与 `@audio-director` 对接：

| 生存事件触发点 | 建议动画挂钩（供 `@animation-director`） | 取消清理要求 | 建议音效挂钩（供 `@audio-director`） | 静音合规 |
|---|---|---|---|---|
| Tier 1 战斗打断 / 警戒进入 | 艾莉娅收图举盾/压低重心；艾姆柏反握扳手提灯护侧；莉拉星晶转亮预警 | `<= 150ms` 强制收起日常道具（地图、茶杯、压叶夹）切入战斗基态 | 短促利落的拔械/盾扣/星晶清鸣（单次，受冷却防刷屏） | 严格遵守 `muted` 与音效分类音量 |
| 苦力怕/岩浆/模组危害急避 | 侧向急停后撤步 + 护目/抬臂挡热浪（艾姆柏下拉护目镜微动作） | 脱离危险格 200ms 内平滑混回常规步态 | 急促靴底擦石声 + 简短警觉呼吸 | 静音下仅留视觉姿态与字幕提示 |
| 低血量战术撤退与回血 | 侧身掩体半蹲、举盾喘息、进食/包扎循环 | 遇近身贴脸即时打断回血动作切入格挡 | 轻微喘息与补给包翻动声 | 严格遵守静音开关 |
| 护卫玩家施救（`shield_player_rescuing`） | 背向玩家、面朝外侧稳步举盾或挥扳手戒备姿态 | 救援结束或取消后 200ms 切回编队/护送态 | 稳重的架盾/武器格挡回响 | 静音下仅留视觉动作 |
| 倒地等待救援（`downed`） | 单膝跪地/扶伤坐姿（slim 骨架可降级为低姿态受击循环） | 救起转为 `injured` 缓步态，或永久死亡转交纪念流程 | 低沉心跳/轻微衣料摩擦（绝不刺耳循环噪音） | 静音下完全依赖 HUD 倒计时与视觉轮廓 |
| 故障安全传送复位（`surv.recovery.*`） | 简洁的淡入落地稳步与拍灰动作（不冒充“魔法瞬移”破坏世界观） | 无常驻锁定 | 极轻的折光步声或默认无声 | 绝不打扰安静探索 |

---

## 八、现有代码库映射与工程待办清单

| 目标模块 | 现有仓库参照（只读观察） | 需新增的工程实现（未来代码冲刺） | 优先级 |
|---|---|---|---|
| 多同伴生存目标栈 | `AriaCompanionEntity.java` (`registerGoals`, `FollowOwnerGoal`) | 引入按 `priority_rank (1..100)` 编排的 `SurvivalGoalManager`：拆分 `FaultFreezeGoal`、`HazardAvoidanceGoal`、`TacticalRetreatGoal`、`RescueGuardGoal`、`ProfileCombatGoal`、`FormationYieldGoal` | P0 |
| 伤害归因与故障分流 | `AriaCompanionEntity.java` (`hurt()`) | 替换原型期无条件免伤，接入 `DamageAttributionContext`（记录近 60 tick 战斗/击退/卡死/跨维/卡顿标志），将技术故障导向 `surv.recovery.*`，将合法风险导向 `mort.*` 难度状态机 | P0 |
| 安全落点与经验危险缓存 | `AriaCompanionEntity.java` (`findSafePositionNear`, `isSafeStandPos`) + `AriaWorldData.java` | 升级为 `isSafeRecoveryPad`（含末地虚空/下界岩浆/落差与黑名单校验），在 `AriaWorldData` 按 `saveId` 持久化 `EmpiricalHazardCache` | P0 |
| 跨维/卸载/暂停/卡顿守卫 | `AriaWorldData.java` + NeoForge 服务端生命周期事件 | 监听 `ServerTickEvent`（计算真实 MSPT 窗口）、`ChunkEvent.Unload`、`PlayerLoggedOutEvent`、`EntityTravelToDimensionEvent`，冻结并持久化倒地计时与同伴状态 | P0 |
| 战斗静音与取消桥接 | `AriaBridgeService.java` + `ActionAllowlist.java` | 在 `in_combat` 边缘上升沿自动向后端下发 `CancellationRequest`、清空非紧急气泡、保留玩家 `FOLLOW`/`STAY` 持久化模式待脱战恢复 | P0 |
| 离线战术短气泡防刷屏 | `AriaCompanionEntity.java` (`setOverheadBubble`, `64` 字符上限) | 接入多同伴单发言者防重锁与 `8s` 冷却，确保气泡单行 `<= 48` 字符且 `muted == true` 时严格零输出 | P1 |
