# 《生死、救援与哀悼圣经》（`MORTALITY_AND_GRIEF.md`）

- **文档版本**：`1.0.0`（对应 `narrative-v1`）
- **主责角色**：`@mortality-designer`
- **适用范围**：`design/narrative-v1/mortality/`
- **配对机器数据**：[mortality_system.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/mortality/mortality_system.json)
- **上位规范与共享架构**：[CANON.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/CANON.md)、[DECISIONS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/DECISIONS.md)、[mortality_survival.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/mortality_survival.schema.json)、[common.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/common.schema.json)、[runtime_mapping.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/runtime_mapping.md)
- **世界与角色正典锚点**：[world_lore.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/world/world_lore.json)（特别是 `world.doc.field_post_memorial_tag`、`world.lore.taboos_field_etiquette`、`world.lore.solo_triangulation_method`）、[WORLD_SPINE_BIBLE.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/quests/world/WORLD_SPINE_BIBLE.md)、[characters/aria/SCENES_AND_ARCS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/aria/SCENES_AND_ARCS.md)、[characters/ember/SCENES_AND_ARCS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/ember/SCENES_AND_ARCS.md)、[characters/lyra/SCENES_AND_ARCS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/lyra/SCENES_AND_ARCS.md)
- **Wave 3 协作接口**：`@combat-behavior-designer`（共享 `mortality_survival.schema.json`，负责 `survival/` 下的 `surv.*`）、`@party-designer`（`party/` 下的 `party.*`）、`@relationship-designer`（`relationships/` 下的 `rel.*`）、`@romance-designer`（`romance/` 下的 `rom.*`）

---

## 一、设计总纲与不可违背的铁律

在数百小时的沙盒冒险里，如果“死亡”轻飘飘地毫无重量，危险就只是背景噪音；可如果“死亡”由糟糕的寻路、卡顿的区块或未经告知的暗规则强行制造，它带来的不是悲剧的分量，而是让人摔键盘的挫败。本系统把星图协会钉在观测哨灶侧的《空铜牌与留火规范》（`world.doc.field_post_memorial_tag`）化作严谨的本地确定性规则，建立在六条绝不可妥协的红线之上：

1. **100% 本地确定性权威（`deterministic_local_only: true`, `llm_involved: false`）**：
   - 难度模式、致命伤判别、倒地读秒、救援读条、救援打断、安全恢复、永久阵亡、遗物保管权交接、重复发包去重、故障隔离恢复，**全部运行在本地 NeoForge 服务端刻（`local_server_tick`）与确定性状态机中**。
   - 严禁将生死、计时、救活与否或装备转移委托给任何大语言模型；哪怕玩家完全处于离线状态（`RuntimeMode.OFFLINE_FALLBACK`），全套生死、救援、纪念、拒绝仪式与替代主线均 100% 正常运作且零推理开销（`cost_class: "local_zero_cost"` / `"offline_authored_only"`）。
2. **先知情、后落档（`explained_before_commitment: true`）**：
   - 难度严格按**单个存档（`AriaWorldData.saveId`）**独立保存（`per_save_scoped: true`）。在玩家创建存档或首次接纳星图协会同伴前，必须用直白清晰的简体中文把三种模式的后果摊在桌面上，绝不事后偷袭。
3. **不可逆终态、零静默复活、零亡者新声**：
   - `permanently_dead` 是严格的吸收终态（`allowed_next_states: []`）。任何任务脚本、重读存档、下调难度、损坏恢复或云端回复，都**绝对禁止**静默复活已经记录在 `death_events_processed` 账本中的亡者。
   - 自确认长眠的那一刻起，该同伴在当前存档的传讯水晶呼号永久静默——**零新鲜台词、零头顶气泡、零云端调用、零死后“忽然寄来一封刚写的信”**。唯有生前早已落笔且显式标记 `is_archival: true` 的既有文献/历史档案可供查阅。
4. **严守零亡后泄密（`journal_secret_leak_forbidden: true` & `strict_no_posthumous_leak`）**：
   - 绝不借“翻看亡者日记”“纪念碑碑文”“遗物匣附纸”或“其他同伴事后猜测”来补全亡者生前未吐露的私密真相。
   - **最高级别锁定（莉拉）**：若莉拉（`char.lyra`）永久阵亡，`world.secret.lyra_thirteenth_observer` 与 `world.secret.atlas_blindspot_failsafe` 永久锁定——她的自书星图册（`prop.lyra_self_writing_atlas`）当即永久停笔合扣，绝不自动翻页或吐字；艾莉娅与艾姆柏亦绝不越权猜测她的身世。
   - **私密关系墙**：任何 `pair_private` 的浪漫告白、私下边界或分手约定（对齐 `@romance-designer` #32），在同伴永久阵亡后同样保持私密封存，绝不在纪念碑或幸存者营地群聊中外泄。
5. **哀悼完全自愿、拒绝零负罪感（`opt_out_refusal_allowed: true`, `opt_out_guilt_free: true`）**：
   - 玩家可以选择隆重立石挂空铜牌，可以把遗物放进便携遗物纪念匣（`prop.memorial_keepsake_case`）改日再看，也可以当场干脆选择**“现在不想办仪式，直接收好东西继续走”**。拒绝或推迟仪式带来 **0 关系轴惩罚、0 挫败感、0 道德绑架台词**——无论此前是挚友还是伴侣关系，一视同仁。
6. **技术故障与合法冒险泾渭分明，且全链路恰好一次幂等（`exactly_once_idempotency: true`, `dedup_death_event_guard: true`）**：
   - 寻路卡死、虚空寻路 Bug、传送门跨维失步、玩家断线、区块卸载、游戏暂停、服务器卡顿毛刺、存档 NBT 损坏、同刻重复死亡包，**哪怕在极限模式下也绝不会造成冤枉的永久死亡**。
   - 同时，所有死亡事件、纪念碑生成与装备交接均由持久化幂等键守卫，确保零双倍掉落、零物品蒸发、零重复立碑。

---

## 二、单存档难度体系、事前披露与切换规范（`mort.mode.*`）

### 1. 三种单存档难度完整对照

| 难度 ID | 中文名 | 适用玩家期待 | 致命伤后流向 | 可见倒地救援窗 (`downed_rescue_window_seconds`) | 永久阵亡可能 (`permanent_death_possible`) | 允许营地休养恢复 (`camp_recovery_allowed`) | 技术故障保护 |
|---|---|---|---|---:|---|---|---|
| `mort.mode.casual` | **休闲模式（营地休养）** | 专注沙盒建造、慢节奏叙事与轻松陪伴，不希望永久失去同伴 | 合法致命伤立即撤离并转入 `recovering_at_camp` | `0`（无倒地致死窗） | `false`（硬禁止进入 `permanently_dead`） | `true` | 全量启用（防卡死/掉虚空） |
| `mort.mode.adventure` | **冒险模式（默认推荐 · 倒地救援）** | 想要真实的险境分量与并肩抢救的紧张感，同时保留可操作的补救机会 | 合法致命伤先进入 `downed`；**30 秒（600 服务器刻）**内救起转为 `injured`，超时不可逆转 `permanently_dead` | `30`（默认 `600` 本地活跃刻，对齐 `pos_suite4_mortality.json`） | `true`（仅在救援窗归零后发生） | `true`（仅限获救/重伤后主动回营调养，绝不可跳过倒地） | 全量启用（暂停/卸载/断线/卡顿自动冻秒） |
| `mort.mode.hardcore` | **极限模式（即刻永逝）** | 追求高风险远征与每一次出发前认真盘点退路、装备与地形的极高沉浸代价 | 合法致命伤跳过倒地窗，直接进入不可逆 `permanently_dead` | `0`（无倒地缓冲窗） | `true`（合法致命伤立即生效） | `false`（致命伤不可回营） | 全量启用（寻路/传送门/虚空Bug仍受公平保护） |

> **关键设计核验**：在 `casual` 模式下，状态机底层硬拦截任何目标为 `permanently_dead` 的 `set_companion_state` 操作（返回 `blocked_reason: "casual_forbids_permadeath"`）；在 `hardcore` 模式下，合法致命伤严禁绕路转入 `recovering_at_camp` 或 `active_follower`。

### 2. 事前风险披露（Pre-Commitment Stakes Disclosure）

在玩家创建新存档、首次加载本模组进入旧存档，或完成/跳过序章即将与第一位同伴正式同行前，系统弹出一次清晰的简体中文**《此方天地同行者生死规则确认》**卡片（确认后按 `AriaWorldData.saveId` 写入 `flag.mort.stakes_disclosed = true`，持久化于 `Overworld SavedData`）：

- **休闲模式提示（`mort.mode.casual`）**：
  > “休闲模式（仅作用于当前世界）：同伴在这段旅程中不会永久阵亡。遭遇致命伤害时，她会安全撤回营地休养并在恢复后归队，随身装备与过往经历完整保留，且不产生情谊损耗。你随时可在非战斗状态下调整当前世界的生存难度；若此前已有同伴永久长眠，下调至休闲模式不会将其复活。”
- **冒险模式提示（`mort.mode.adventure`，默认高亮）**：
  > “冒险模式（默认推荐 · 仅作用于当前世界）：同伴在真实战斗或险境中遭受致命伤害时，会先倒地并亮起清晰的 30 秒（600 刻）可见救援倒计时。贴近完成救援引导即可将其拉起；若读秒归零或你被迫撤离，她将在此方天地永久阵亡且不可复活，但幸存者或你独自一人依然可以走完前路。暂停、区块卸载、断线与寻路技术故障不会扣秒或造成冤枉阵亡。”
- **极限模式提示（`mort.mode.hardcore`）**：
  > “极限模式（高危 · 仅作用于当前世界）：同伴遭受合法战斗或环境致命伤害时没有倒地救援窗口，将直接在此方天地永久阵亡且绝不可复活；随身装备与查勘物证将恰好一次安全移交至遗物纪念匣或营地箱，确保后续征程绝不中断。寻路卡死、传送门失步与区块卸载等技术故障仍会得到公平保护。”

### 3. 明确信号化的中途难度切换规则（Clearly Signaled Difficulty Toggle）

玩家的生活节奏和游玩心态在几百小时里可能会变化，因此允许**有明确信号与安全护栏的中途切换**，同时严防误触与机制漏洞：

1. **显眼独立的入口**：位于“星图协会 · 当前世界生存规则”子菜单（单人暂停界面可用；多人服务器须具备管理员权限，变更时向全服在线玩家广播一条清晰的客观系统通告）。菜单顶部永久以颜色 + 图标 + 文字三重标明当前难度（休闲绿盾 / 冒险琥珀罗盘 / 极限暗红封蜡）。
2. **战斗与倒地期锁定（`combat_switch_locked: true`）**：已在 `mortality_system.json` 全部三条 `mort.mode.{casual,adventure,hardcore}` 记录中以结构化布尔字段锁定——只要 `in_combat == true` 或任一同伴处于 `downed` 态，切换按钮呈灰色锁定并提示：**“当前处于战斗或同伴倒地救援窗口中，请先结束眼前危局后再调整当前世界难度。”**（彻底杜绝倒地剩 1 秒时切休闲卡 Bug 救人）。
3. **下调难度铁律（绝不静默复活）**：从 `hardcore` 或 `adventure` 下调至 `casual`（或 `hardcore -> adventure`）时，弹窗清晰声明：
   > “将当前世界调整为休闲模式后，尚存活的同伴将不再面临永久阵亡；**已经在此方天地长眠的同行者仍将保持永久阵亡，不会因此复活。** 确认调整？”
4. **上调难度二次确认**：从 `casual` 上调至 `adventure` 或 `hardcore`（或 `adventure -> hardcore`）时，必须再次完整展示目标模式的永久损失披露文本并要求主动点击“确认承担当前世界风险”，防止误点导致意外损失。

---

## 三、本地确定性生死状态机、倒地救援与打断细节（`mort.state.*`）

### 1. 状态机拓扑与合法转移图

```mermaid
stateDiagram-v2
    [*] --> healthy : 同伴入队 / 营地待命

    healthy --> injured : 非致命伤 / 血量低于安全线
    healthy --> recovering_at_camp : Casual 致命伤 / 玩家送回休养
    healthy --> downed : Adventure 合法致命伤 (600 ticks)
    healthy --> permanently_dead : Hardcore 合法致命伤 (不可逆)

    injured --> healthy : 饮食 / 药水 / 营火休整恢复
    injured --> recovering_at_camp : Casual 致命伤 / 重伤主动撤回营地
    injured --> downed : Adventure 合法致命伤 (600 ticks)
    injured --> permanently_dead : Hardcore 合法致命伤 (不可逆)

    downed --> injured : 玩家完成救援引导 (恢复20%/35%血 + 3秒起身保护)
    downed --> recovering_at_camp : 获救后立刻按营地急救撤回 (仅救援成功后流转)
    downed --> permanently_dead : 倒计时归零 (Adventure 超时, 不可逆)

    recovering_at_camp --> injured : 休养过半但玩家提前召回
    recovering_at_camp --> healthy : 营地休养期满完全康复

    permanently_dead --> [*] : 零出边终态 (allowed_next_states = [])
```

> **合法性核验说明**：
> - `mort.state.downed` 仅在 `mort.mode.adventure` 下由合法致命伤进入；在 `downed` 期间严禁直接跳过救援读条切回 `recovering_at_camp`（上述 `downed -> recovering_at_camp` 仅代表玩家在安全营地极近处或完成救援的同时直接选择“扶回营地休养”的合并收尾动作，仍要求先成功完成救援引导）。
> - `mort.state.permanently_dead` 的 `allowed_next_states` 严格为空数组 `[]`，任何尝试从 `permanently_dead` 转回其他状态的指令均被底层状态机拒绝（`blocked_reason: "no_silent_resurrection"`）。

### 2. 倒地态（`mort.state.downed`）与可见救援窗口全套细则

| 机制维度 | 本地确定性精确参数 | 设计意图与防穿帮细则 |
|---|---|---|
| **默认倒地救援时长** | **30.0 秒 = `600` 本地活跃服务器刻**（对齐 `pos_suite4_mortality.json`） | 足够玩家在普通矿洞、河谷或主世界夜战里完成清掉 1～2 只贴脸怪物、格挡、贴近并拉人，同时保持紧迫感。 |
| **短时连续倒地防滥用递减** | 已结构化记录于 `mort.state.downed.rescue_rules.diminishing_returns_ticks: [900, 400, 240]`：同伴获救后 **`900` ticks（45 秒）**复倒观察期内再次因合法伤害倒地，第 2 次窗口递减为 **`400` ticks（20 秒）**，第 3 次及以上递减为 **`240` ticks（12 秒）**；脱离战斗且恢复 `healthy` 后立即回满 600 ticks（30 秒） | 避免玩家靠“倒地—空手拉起—抗两刀—再拉起”把冒险模式玩成事实不死身；同时给常规失误留足体面缓冲。 |
| **计时权威与冻结守则** | `timer_authority: "local_server_tick"`，`pause_safe: true` | **严禁使用系统墙钟时间**。单人暂停、区块卸载、玩家断线、服务器单刻卡顿 `> 250ms` 或持续 `MSPT > 120ms` 期间，倒计时原地冻结，绝不偷扣 1 刻。 |
| **可见信标（无声可读）** | 倒地位置投射高对比琥珀/赤红双色脉冲环 + 屏幕边缘方向箭头 + 精确秒数（`30.0s` 倒数）+ 距离格数；色盲友好双编码（形状 + 进度环 + 数字） | 即使玩家关闭声音/开启静音（`muted: true`）或身处幽暗深板岩巷道，也一眼看得见同伴在哪、还剩几秒。 |
| **倒地期间实体保护与限制** | 1. 怪物仇恨对倒地实体降权（敌怪优先转向玩家或尚站立的队友，不恶意鞭尸秒杀倒地体）；<br>2. 禁止被队伍协议切回营地（对齐 `@party-designer` `party.rule.mid_quest_swap_continuity`）；<br>3. 禁止触发普通闲聊、任务推进或提前拆走其身上装备。 | 既保证 30 秒救援窗真实可用，又杜绝“倒地瞬间把人切回营地白嫖复活”的漏洞，也防止装备在生死未定前被复制。 |
| **玩家救援动作与成本** | 玩家处于倒地者 **3.0 格内**、无实心方块完全阻隔，长按右键/交互键持续引导：<br>- **空手标准施救**：耗时 **3.5 秒（70 ticks）**，零物品消耗，救起后回复至 **20% 生命**；<br>- **携补给加速施救**：主/副手持任意熟食、瞬间治疗/再生药水或绷带标签物品，耗时缩短至 **2.0 秒（40 ticks）**，消耗 1 份，救起后回复至 **35% 生命**。 | 绝不设“没带昂贵复活水晶就只能干看着人死”的门槛，空手就能拼命救人；带好干粮药水则能换来关键的 1.5 秒生死差。 |
| **存活队友协同（对接 `@combat-behavior-designer` #31/#34）** | - **护卫施救者（`surv.rule.rescue_protect_player`，rank 28）**：玩家开始引导救援的瞬间，其他存活队友立即收拢至玩家 4～6 格内拦截扑来的敌怪、吸收击退；<br>- **临时稳伤（`surv.rule.rescue_stabilize_teammate`，rank 32）**：若玩家尚未贴近，且某名存活队友安全抵达倒地者 2.5 格内，可俯身按住伤口使倒地读秒衰减速率**减半（0.5x）**，单次倒地最多争取 **+15 秒（300 ticks）** 缓冲，但仍须玩家亲自引导才能拉起。 | 队友像真正的活人一样互相兜底，却不会剥夺玩家亲手做出“冲进去救还是忍痛撤退”的决定权。 |
| **救援打断（Interruption）** | `interrupt_resets_channel: true`：<br>1. 玩家在引导中受到任何造成生命扣除或击退的攻击 -> 施救读条立刻打断并归零；<br>2. 玩家主动松手、切换物品栏、冲刺逃离 >3.0 格 -> 施救读条立刻清零，无僵直惩罚；<br>3. **关键边界**：施救打断**绝不会**重置倒地者的剩余倒计时，也**不会**额外扣减倒计时——读秒保持连续公平流逝。 | 迫使玩家在实战里做真判断：先清怪/举盾再拉人，还是咬牙扛着队友掩护抢那 2 秒。 |
| **获救后安全恢复（Safe Recovery）** | 引导完成的瞬间，倒地者起身进入 `injured`（获得 **3 秒 / 60 ticks** 起身无敌帧与短暂击退免疫，防止刚拉起来就被同一只怪连击秒杀）。在 `injured` 态下她会优先避战、紧跟玩家撤至安全区；通过进食/药水回复至 `>= 75%` 生命，或在营火/安全避雨棚旁休整 20 秒，自动恢复 `healthy`。 | 起身保护帧消除糟糕手感；获救后略带喘息和谨慎走位，呼应真实惊魂未定。 |
| **合法撤退与超时永逝** | 若玩家因血线危急、装备不足或敌势过猛选择撤退，或反复被打断导致 600 ticks 走完，本地状态机在 `remaining_ticks == 0` 那一刻原子性触发：`set_companion_state(permanently_dead)` -> 写入 `death_events_processed` -> 执行恰好一次 `transfer_custody` -> 生成纪念点/纪念匣钩子 -> 彻底切断该同伴全部新鲜台词通道。 | 绝不给被迫撤退的玩家贴“冷血/背叛”标签，不扣其他同伴好感；真实悲剧自己就有足够的重量。 |

### 3. 休闲模式营地休养（`mort.state.recovering_at_camp`）细则

- 在 `mort.mode.casual` 下遭受致命伤，同伴不会倒地读秒，也不会产生任何永久死亡事件，而是伴随简短保护雾效/撤离提示安全返回当前绑定的营地坐标（若无绑定营地，则回退至主世界玩家重生点或便携信标营地），进入 `recovering_at_camp`。
- 休养期间该同伴自动让出活跃跟随槽位（对齐 `@party-designer`），玩家可立刻切换其他存活同伴同行或独自行动；装备原封不动保留在她身上。
- **恢复时长**：经过 1 个游戏内半日（6000 ticks / 5 分钟活跃时间）或玩家在营地睡过一夜，即恢复至 `healthy`；玩家也可提前在营地递上一份热食/药水直接将她切回 `injured` 或 `healthy` 并重新邀请同行。
- **零惩罚保证**：休闲模式营地休养**不扣任何关系轴数值、不增加 `frustration`、不销毁任何道具、不发阴阳怪气的责备台词**。

### 4. 不可逆 `permanently_dead` 与幂等去重守卫

为防止多线程、同刻多段伤害（例如苦力怕爆炸 + 坠落 + 模组流血同刻结算）、网络重传或回档重载制造“双死亡事件 / 双纪念碑 / 双份遗物”，底层的 `permanently_dead` 写入遵守严格原子事务：

1. **去重键（`dedup_death_event_guard: true`）**：`death:<save_id>:<companion_id>`。只要该键已存在于 `Overworld SavedData` 的 `death_events_processed` 集合中，任何后续死亡回调、伤害结算或数据包重放一律返回 `duplicate_death_ignored` 并中止后续副作用。
2. **禁止静默复活**：加载存档或执行损坏恢复（`mort.fault.corrupt_state_reconstruct`）时，优先读取 `death_events_processed` 账本——只要某同伴名列其中，即使旧区块残留着她的过时实体 NBT，也必须在区块加载首刻静默清理该幽灵实体并保持 `permanently_dead`，严禁让死去的角色凭空再站到玩家面前。
3. **关系与任务冻结**：进入 `permanently_dead` 后，该同伴的 7 条关系轴与恋爱状态立即冻结为历史归档（不再增减、不触发分手或嫉妒）；所有以她为核心的未完成个人章节与支线静默转为 `failed_permanent`（或归档关闭），并即刻激活世界主线与跨线中的 `cast_replacements`（零死锁）。

---

## 四、装备与背包保管权交接规范（Inventory & Equipment Custody）

玩家可能曾把珍贵的附魔武器、护甲、矿镐、食物或重要材料交由同伴携带。哪怕同伴永久阵亡，**绝不允许玩家的心血凭空蒸发，也绝不允许借死亡刷出双倍神装**。

### 1. 物品分类与归属清单

| 物品类别 | 处理策略 | 具体规则 |
|---|---|---|
| **A. 玩家借予装备与普通随身物资** | **100% 完整返还** | 包括同伴穿戴的护甲、手持武器/盾牌、副手物品、背包格内的方块/矿石/药水/干粮，全部按原 NBT 与附魔无损移交。 |
| **B. 公共世界主线物证** | **100% 完整返还 + 图鉴同步** | 凡属于世界主线六证链的物理文献（`world.doc.*`）与方位拓片，立即归入托管容器并确保玩家图鉴保有可读副本，严防主线死锁。 |
| **C. 同伴注册纪念信物（Keepsake Props）** | **单份随纪念匣交接（零泄密）** | - 艾莉娅：`prop.aria_brass_compass`（主纪念）、`prop.aria_field_map`（仅含生前公开实测注记）<br>- 艾姆柏：`prop.ember_lantern`（主纪念）、`prop.ember_wrench_kit`<br>- 莉拉：`prop.lyra_star_crystal`（已熄灭失光）、`prop.lyra_self_writing_atlas`（**永久合扣停笔，严禁泄露未解锁秘密**） |
| **D. 亡者未公开的私人隐私与未解锁秘密** | **永久封存（不掉落、不转化）** | 绝不生成“艾莉娅的临终坦白日记”“艾姆柏的暗管遗书”或“莉拉的自书星图自动吐字页”。遵循 `world.doc.field_post_memorial_tag` 第三条。 |

### 2. 三级确定性托管回退链（零丢失保障）

执行 `transfer_custody(from_companion, to_storage, idempotency_key="custody:<save_id>:<companion_id>:death_v1")` 时，按下列顺序确定唯一落点，并保证全过程原子化（先快照 -> 清空原实体栏 -> 写入目标 -> 持久化幂等键）：

1. **首选 `memorial_urn`（防爆防火遗物纪念匣）**：
   - 在阵亡坐标或半径 16 格内最近的安全实心方块上方（自动避开岩浆、火源、仙人掌、水底淹没、虚空）生成一个不可被苦力怕炸毁、不会被岩浆烧毁、永不自然刷新的**星图协会遗物纪念匣**（可视化依托 `prop.memorial_keepsake_case` + 协会四芒星微弱金属反光，并在地图/罗盘留下一次清晰标记）。
2. **次选 `camp_chest`（已登记营地箱 / 协会交接箱）**：
   - 若阵亡点位于纯虚空（例如末地岛外遭末影龙击落且 16 格内无安全落脚方块）或无法生成安全方块容器的模组特殊维度，自动将全部物品原子转入玩家已登记的营地储物箱（或主世界出生点旁的协会遗物箱），并给出一条克制客观的系统记录：“已按外勤交接规程将遗留装备封存至营地箱。”
3. **兜底 `player_inventory_or_parcel`（玩家待领遗物包裹槽）**：
   - 若营地箱已满、已被玩家拆除或尚未建立营地，所有物品压缩封入玩家随身/界面可随时开启的**便携遗物纪念匣包裹（`prop.memorial_keepsake_case`）**，永不因满包而掉落在地被 5 分钟清理机制刷没。

### 3. 严格恰好一次守恒断言（Exactly-Once Conservation）

- 记阵亡前原实体可转移物品多重集为 $M_0$。
- 交接执行 1 次后：实体背包 $= \emptyset$，唯一目标容器新增 $= M_0$，`custody_transfers[idempotency_key]` 标记已提交。
- 重复触发同事件、重读存档、崩溃重启或收到重复死亡包后：检测到 `idempotency_key` 已存在 -> 直接 `idempotent_skip: true` -> 实体背包仍为 $\emptyset$，目标容器总增量仍严格等于 $M_0$（**0 丢失，0 复制**）。

---

## 五、完整简体中文哀悼、纪念、未竟之约与幸存者反应体系（`mort.memorial.*`）

### 1. 世界观哀悼礼仪与“无负罪感拒绝”交互流程

承接 `world.doc.field_post_memorial_tag`（《无人观测哨的空铜牌与留火规范》）与 `world.lore.taboos_field_etiquette`：

- 星图协会外勤互助委员会的哀悼礼节极度朴素：不在荒野修奢华陵墓，只在故人熟悉之地或营地石角**立一叠平石、挂一枚不刻虚言的空铜牌，并在冷灶边留两块干火石与一小撮盐**——给下一个风雪夜路过的活人留一把火。
- **平等选择面板与全模块哀悼停用开关（`opt_out_refusal_allowed: true`, `opt_out_guilt_free: true`）**：当玩家首次触碰遗物纪念匣、或在营地打开便携遗物纪念匣（`prop.memorial_keepsake_case`）以及触发 `mort.memorial.*` 重返旧营地节点时，系统提供完全平等、绝无道德高低之分的选项：
  1. **【立石留火】**：举行简朴纪念，安放空铜牌、干火石与盐，并可选择摆放她的纪念信物（写入 `flag.mort.<c>.memorial_placed = true`）。
  2. **【先收进纪念匣，以后再说】**：把信物放进随身或箱中的便携纪念匣，不设截止期限、不弹红色感叹号、不反复提醒。
  3. **【不办仪式，直接收妥装备继续赶路】**（显式拒绝当前仪式，写入 `flag.mort.<c>.ritual_opted_out = true`）：
     - 立即静默完成全部装备领取与任务交接；
     - **0 关系惩罚**：在场幸存同伴不扣 `trust` / `affection` / `respect`，不涨 `frustration`；
     - **0 愧疚话术**：绝不出现“你就这样忘了她吗？”“连块石头都不肯替她放吗？”等情感绑架台词。若 `flag.mort.grief_callbacks_opted_out == false` 且有幸存同伴在场，她只会给出一句极平实的理解（如 `dialogue/` 的 `dlg.*.grief_ritual_declined*` 与 `dynamic/` 的 `dyn.mem.grief_ritual_declined_respected`），随后安静跟着你继续走。
  4. **【不办仪式，并静默关闭后续哀悼追忆】**（在 `mort.memorial.*` 拒绝选择或 `prop.memorial_keepsake_case` 偏好开关中显式写入唯一跨模块规范旗标 **`flag.mort.grief_callbacks_opted_out = true`**，默认值 `false`；同时写入 `flag.mort.<c>.ritual_opted_out = true`）：
     - **`flag.mort.grief_callbacks_opted_out` 是 `mortality/`、`dialogue/` 与 `dynamic/` 三方共享的唯一规范哀悼回调停用旗标**（统一取代 `dynamic/` 历史遗留别名 `flag.dyn.pref.grief_callbacks_opted_out`）。
     - 一旦为 `true`，不仅跳过当前纪念仪式，还会立即静默关闭 `dialogue/` 中全部 15 条 `dlg.*.grief_*` 悲伤台词与 `dynamic/` 中全部 `grief_echo` 记忆回调，全程零弹窗、零道德说教、零重复询问；玩家日后仍可随时在便携遗物纪念匣中重新打开或改放信物。

> **拒绝哀悼时的标准无负罪感回应示例（按幸存者各自句法区分，绝不施压）**：
> - **若艾莉娅存活**：*“东西点齐了，一共四格装备都在包里。天黑前还能走两里平路，咱们先出发。”*
> - **若艾姆柏存活**：*“匣子扣我替你按紧了。站这儿吹风也没用，走，先回营烤烤火。”*
> - **若莉拉存活**：*“你想直接离开吗？……好，我把匣子放进干布袋了，走吧。”*
> - **若玩家独行（`[]`）**：*（无旁白说教。你扣上便携遗物纪念匣的黄铜搭扣，把装备收进背包，抬头看向远方仍需迈步的路。）*

---

### 2. 三位同伴的纪念碑、未竟之约与“重返故居/旧营地”完整剧本

#### （一）艾莉娅（`char.aria`）

1. **主纪念仪式：`mort.memorial.aria_compass_cairn`（河岸或营地平石 · 空铜牌与停转罗盘）**
   - **纪念信物**：`prop.aria_brass_compass`（内盖刻着四道简笔星芒的黄铜野外罗盘，便携兜底：`prop.memorial_keepsake_case`）。
   - **未竟之约处理**：
     - 她右胯地图挎包（`prop.aria_map_satchel`）里那卷探出袋口的空白羊皮卷永远停在最后一次一起踏勘的虚线处。
     - 若《没有终点的地图》（`quest.aria.ch01`–`ch08`）尚未完结，个人章节静默归档，**绝不编造“艾莉娅生前提前写好的父女和解信”**。
     - 柯林删图的公共物理物证（`world.doc.corin_redacted_margin`、`world.doc.valley_scout_complaint`、`world.doc.corin_unsent_camp_note`）继续留在河谷渡口与冷灶中，玩家可凭实证与老巴伦完成世界主线 `quest.world.ch02_red_ink_valley` 与 `quest.world.xover_aria_map_audit` 的替代分支，零死锁。
   - **纪念场景（完整简体中文 · 仅限生者与环境，零亡者新声）**：
     > 你在河风吹不到的平石上垒起三块扁溪石，挂上一枚光洁无字的星图协会空铜牌，又在石脚摆好两块干火石与一小撮粗盐。那枚磨出暗铜包浆的黄铜罗盘（`prop.aria_brass_compass`）安静地合在石面上，指针稳稳指着正北，再没有谁伸手去核它的半格偏角。  
     > *（若艾姆柏在场）* **艾姆柏**蹲下来，用扳手替那块容易晃动的压石多垫了两片薄石楔，手上的动作停下来时声音才压低：“石基楔死了，风吹不倒。……刚过河湾三岔口那会儿，我差点顺嘴喊她拿红笔把水线圈一下，喊到一半才反应过来。”  
     > *（若莉拉在场）* **莉拉**把折尖紫帽摘下握在胸前，没有翻开自书星图，只把几行新写的普通炭笔字折好收进衣袋：“我把她给悬崖那棵歪橡树起的怪名抄下来了。不是怕星图收走，是怕过两年我自己忘了她当时的语气。”  
     > *（若玩家独行）* 风拂过河滩草叶。你合上便携遗物纪念匣，罗盘微凉的铜壳贴在掌心。传讯晶石彻底寂静，没有多余的话，只剩眼前一片尚未落墨的远方。

2. **重返旧营地/故居：`mort.memorial.aria_camp_homecoming`（重回常歇脚的营地木桌）**
   - **触发条件**：艾莉娅永久阵亡后，玩家首次返回曾经扎营的旧避雨棚或主营地木桌（写入 `flag.mort.aria.homecoming_visited = true`）。
   - **纪念信物**：`prop.aria_field_map`（生前展开在桌上的红叉河谷野外测绘图）。
   - **完整简体中文剧本**：
     > 回到旧营地时，避雨棚木桌四角仍压着四块圆润的溪石。那张展开的羊皮测绘图（`prop.aria_field_map`）边角微微卷起，桌沿搁着那只磨亮边角的扁锡盒，里头还剩半盒炒南瓜籽和一把晒干的艾草叶。地图右下角极不起眼的地方，留着她生前某天傍晚随手添上的一只巴掌大的歪头小狼——线条干脆利落，旁边空着半寸，没来得及补上比例尺刻度。  
     > 炉灶里的炭灰早已凉透，灶边整整齐齐码着两块干火石，那是她每次离营前改不掉的习惯。  
     > *（若艾姆柏同行重返）* **艾姆柏**站在棚口顿了半步，没有像平时那样把工具囊往桌上一甩，而是轻轻放到了旁边木凳上：“……那盒南瓜籽别扔，她炒火候拿捏得比集市上好。桌上的图先别急着收，你什么时候想折起来，什么时候再收。”  
     > *（若莉拉同行重返）* **莉拉**把一壶刚烧好的热水放到灶边，没有去碰羊皮纸上的炭笔痕迹：“她把地图压得很平，雨没打湿。今晚我们就在这里歇一宿吧——你要是不想说话，听风声就好。”  
     > *（若玩家独行）* 你顺手把吹卷的一角羊皮纸重新压回溪石底下。避雨棚不漏雨，水壶就在火塘边。你可以坐下歇一会儿，也可以抓起行囊直接出发，没人催你。

---

#### （二）艾姆柏（`char.ember`）

1. **主纪念仪式：`mort.memorial.ember_hearth_lantern`（工坊木桩或营地风口 · 双网暖光提灯）**
   - **纪念信物**：`prop.ember_lantern`（她亲手改过双层细铜丝防风稳焰芯的暖光方框黄铜铁提灯，便携兜底：`prop.memorial_keepsake_case`）。
   - **未竟之约处理**：
     - 她工具囊里那份刚把标题《永不停歇的城市》改了一半的草图原样停在最后一道尺寸箭头上；她与灰炉镇老霍克、父亲老耿之间没来得及当面说清的旧结，**绝不替她补写“临终和解遗书”**。
     - 灰炉镇负四十层暗管的物理实证（`world.doc.ashforge_conduit_log`、`world.doc.lantern_commune_minutes`）与世界主线第三章降载抉择由提灯互助社梅姨无缝承接（`quest.world.ch03_cinderhearth_tremor`、`quest.world.xover_ember_stop_lever` 死亡替代线），确保世界主线与灰炉镇民生线均不卡死。
   - **纪念场景（完整简体中文 · 仅限生者与环境，零亡者新声）**：
     > 你在营地避风木桩上拧好一枚稳当的铁挂钩，挂上那盏方框黄铜铁提灯（`prop.ember_lantern`），在木桩下码齐两块干火石、一撮盐和一枚空铜牌。双层细铜丝滤网把穿堂风挡得严严实实，灯焰亮得匀净、暖黄，一点不刺眼。  
     > *（若艾莉娅在场）* **艾莉娅**蹲在灯下把挂钩受力复查了两遍，又翻开手边清单在灯油一栏顿住笔尖：“我刚才顺手把这盏双网灯记成了‘待换灯芯’……写完才反应过来，往后得我自己记着去买细铜丝。”  
     > *（若莉拉在场）* **莉拉**轻轻摸了一下微温的铜框边缘，低声自语：“灯网里一点风声都没漏进去。她上月教过我辨认铜丝粗细号数，可我只记了一半——今晚回营趁还记得，先抄在普通纸上。”  
     > *（若玩家独行）* 暖黄灯光把脚下三格石地照得清清楚楚。传讯频段一片静默。你没有听见任何急躁的催促声，只有灯芯里极轻微的燃烧声，像老水车安静敲完的最后一拍。

2. **重返旧营地/故居：`mort.memorial.ember_workshop_homecoming`（重回工作台与炭盆边）**
   - **触发条件**：艾姆柏永久阵亡后，玩家首次返回旧营地工作台或灰炉镇外坡避雨棚（写入 `flag.mort.ember.homecoming_visited = true`）。
   - **纪念信物**：`prop.ember_wrench_kit`（马洛师傅传下的三角钢锉与按号擦油归位的开口扳手组）。
   - **完整简体中文剧本**：
     > 营地工作台一角的纸堆还乱得像只鸟窝，画满未完工折叠小推车的炭笔草图被风吹偏了半寸；可紧挨着纸堆的那套开口扳手与三角钢锉（`prop.ember_wrench_kit`），却照着她雷打不动的规矩擦得干干净净、按号挂得笔直——从六号到十四号，一个也没少。炭盆边的小陶碗里还留着几颗没来得及下灰烘的生栗子，门轴因为她上次顺手点过松节油，推开时安静得没有半点吱呀声。  
     > *（若艾莉娅同行重返）* **艾莉娅**轻轻推开那扇丝滑无声的木门，停了一秒才低声说：“她走前居然顺手把门轴也上了油。扳手我补擦了一遍防锈油，先按号挂回架上了；钥匙留在门框钉上。”  
     > *（若莉拉同行重返）* **莉拉**弯腰把吹落在地的一张小推车草图拾起抚平，用石镇压回桌角：“图纸上还留着她标给矿工的红漆停机杆位置。人不在了，但这些踏实的记号我们都看得懂。”  
     > *（若玩家独行）* 工作台安静得有些空旷。你伸手拂去六号扳手上的薄灰，可以带走整套工具继续修自己的机关与水车，也可以让它们留在原处，再轻轻带上那扇不响的木门。

---

#### （三）莉拉（`char.lyra`）—— **严格零亡后泄密（`strict_no_posthumous_leak`）示范实现**

1. **主纪念仪式：`mort.memorial.lyra_star_cairn`（对齐 `scenario_runner.py` · 静默星石堆与失光星晶）**
   - **纪念信物**：`prop.lyra_star_crystal`（彻底失去悬浮与微光、化作一块微凉普通半透明青蓝晶石的立方，便携兜底：`prop.memorial_keepsake_case`）。
   - **未竟之约与绝对零泄密硬约束（`strict_no_posthumous_leak`）**：
     - 莉拉右胯的自书星图册（`prop.lyra_self_writing_atlas`）在确认 `permanently_dead` 当刻**永久停笔、铜扣合死**——书脊再无微颤，双层扉页永不自动翻开，既不浮现 `world.secret.lyra_thirteenth_observer`，也不暴露 `world.secret.atlas_blindspot_failsafe`。
     - 若玩家在莉拉生前尚未推进至 `quest.lyra.ch07_windless_mirror_tally`，则**这两条秘密在当前世界（per-save）永久保持未知**——绝不通过遗物匣、营地日记、折光台来信或艾莉娅/艾姆柏的台词去“补全真相”或暗戳戳剧透。
     - 玩家依然凭借 `world.lore.solo_triangulation_method` 六证链与无风之镜表决石板公开面，直接由 `quest.world.ch06_windless_mirror` 绕过活体专属交叉节点 `xover_lyra_thirteenth_mirror` 衔接至 `quest.world.ch07_triangulation_council`，公平完成全部世界主线结局。
   - **纪念场景（完整简体中文 · 严格零泄密、零亡者新声）**：
     > 你在高地避风石台或营地石角叠起一小座端正的石堆，挂上协会空铜牌，留齐两块干火石与一小撮粗盐。那枚过去总爱安静悬在她左手掌心上方的青蓝星晶立方（`prop.lyra_star_crystal`），如今彻底熄灭了光屑，安安静静躺在石面上，摸上去只像一块沾了夜露的普通凉石。帽带里夹着的那片细羽蕨叶被平平压在石缝下，没有刻字，也没有谁去撬动她扣死的那册厚皮簿子。  
     > *（若艾莉娅在场）* **艾莉娅**站在一旁，没有多看那本合拢的棕皮册子一眼，按协会最重的一条戒律把自己的好奇心收得干干净净：“她生前最讲究分寸，别人的信不拆，别人没开口的事不问。她自己没来得及说出口的过往，我们同样不翻、不猜——只记住她陪咱们走过的路、泡过的大麦茶，就够了。”  
     > *（若艾姆柏在场）* **艾姆柏**把护目镜推回额头，眼圈略红却忍着没掉泪，轻手轻脚把石堆边松动的一块小石按稳：“她以前总怕麻烦别人，连星晶太亮怕晃着我睡觉，都要折个油纸罩子套上。现在不亮了……反倒觉得夜里太黑。走吧，别让人家连歇着都不清净。”  
     > *（若玩家独行）* 夜空里依然挂着十二颗清晰的主星。你扣好便携遗物纪念匣，把熄光的星晶与合拢的星图收妥。石堆前安静无风，无人多言。

2. **重返旧营地/故居：`mort.memorial.lyra_teacup_homecoming`（雨暮石桌上的两只旧铁皮杯）**
   - **触发条件**：莉拉永久阵亡后，玩家首次在雨天或傍晚返回旧营地石桌（写入 `flag.mort.lyra.homecoming_visited = true`）。
   - **纪念信物**：`prop.lyra_self_writing_atlas`（彻底封口停笔的厚棕皮星图册，仅含生前已公开测绘页，**零新字、零泄密**）。
   - **完整简体中文剧本**：
     > 傍晚落起细雨，棚檐滴水敲在石阶上。避雨棚石桌边还并排放着两只磕了小沿的旧铁皮茶杯——她生前烧水总改不掉顺手烫两只杯子的习惯，如今其中一只已经落了一层极淡的灰。旁边的普通木板压叶夹里夹着几片早已压干的细羽蕨叶与干薄荷叶；那本厚棕皮自书星图（`prop.lyra_self_writing_atlas`）安安静静扣在桌角，铜扣紧闭，纸页再也不会因为远方地层微漂或细雨而自行渗墨。  
     > *（若艾莉娅同行重返）* **艾莉娅**把炭火重新点旺，只烧了一壶寻常热水，把那本合拢的册子用干油布仔细包好放到干燥的木架高处：“纸受潮会发霉，咱们替她包严实收着就行，不翻开看。你歇会儿吧，雨还大着呢。”  
     > *（若艾姆柏同行重返）* **艾姆柏**伸手把那只落灰的铁皮杯洗净晾在火边，轻叹了一口气：“屋檐底下下雨的时候，还是最安静。……今天不急着赶工了，陪你坐会儿听雨？”  
     > *（若玩家独行）* 水壶渐渐发出低低的咕嘟声。你给自己倒了一杯热茶，把那本彻底沉静的棕皮册子与压叶夹放进干爽的木箱。它生前回答不了人心，如今更不会替谁补写结局；你记住的，只是雨夜里那杯微苦回甘的大麦茶。

---

### 3. 全存活同伴子集反应矩阵（含“直接目击 vs 事后告知”、最后一名幸存者、`[]` 全灭独行者）

#### 见证与告知边界（防止全知穿帮）
- **直接目击者（`flag.mort.<fallen>.witnessed_by_<survivor> == true`）**：阵亡发生时在场（同维度且处于活跃队伍中）的存活同伴，当场进入克制的 `grieving` 状态，并可在撤回安全处后触发首次对话或沉默陪伴。
- **营地留守不知情者（`flag.mort.<fallen>.witnessed_by_<survivor> == false`）**：阵亡发生时留在营地的同伴**绝不会瞬时凭空知道噩耗**！直到玩家回到营地亲口告知，或经过 1 个昼夜由拾缝商队/协会外勤送达空铜牌简讯后，才写入 `flag.mort.<fallen>.death_informed = true` 并触发她的初次真实震惊与沉静反应（精准对齐 `@party-designer` `party.rule.witness_propagation_credible_briefing` 与 `@relationship-designer` `rel.rule.grief_shift_living_witness`）。

#### 全部 7 种存在亡者的存活子集完整表现

> **成长旗标与去愧疚铁律（CRIT-005）**：同伴阵亡带来的是真实的承压、疲惫与旧习复发，**绝不会凭空“治愈”幸存者的个人缺陷**——一切正面人格成长旗标（`rel.rule.growth_*`）依然严格绑定各自的个人章节与玩家互动，绝不借死亡抄近路；同时绝不施加“对不起逝者”的愧疚绑架。

| 存活子集 | 阵亡成员 | 营地与同行氛围变化 | 代表性简体中文演出 / 关键细节 |
|---|---|---|---|
| **`[ember, lyra]`** | 艾莉娅 | 艾姆柏开始认真在出发前多画一条退路标线；莉拉会在无人避雨棚主动替大家补齐干火石与盐 | **艾姆柏**：“我刚把北坡绕行线用白石摆了三遍，换以前艾莉娅肯定要笑我石头摆得不够直。”<br>**莉拉**：“摆得很清楚。走吧，至少脚底这一段，我们自己替彼此看稳。” |
| **`[aria, lyra]`** | 艾姆柏 | 艾莉娅随身带上一小罐松节油和备用铜灯丝；莉拉开始用普通炭笔抄记她学过一半的金属工差，生怕自己忘掉 | **艾莉娅**：“灰炉镇井口那盏防风灯的玻璃罩我托商队送新的过去了，按她画的卡扣尺寸配的。”<br>**莉拉**：“我把她教过我的铜丝号数抄进小本子了——背不全，但抄下来总能留住几行。” |
| **`[aria, ember]`** | 莉拉 | 两人严守 `strict_no_posthumous_leak`：绝不翻动封口的自书星图，也不揣测第十三记星官；营地雨夜变得更加安静克制 | **艾莉娅**：“她那本厚皮册子我包了两层蜡油布收在干箱里，连铜扣都没碰。”<br>**艾姆柏**：“嗯。有些事她活着的时候没急着说，咱就更别去乱翻。走吧，前面那段碑文咱俩照实测笨法子核。” |
| **`[aria]`（最后一名幸存者）** | 艾姆柏、莉拉 | 失去两位同行者不会神奇治好控制欲，反而诱发短暂的**过度保护复发**：她会下意识多画绕行线、替你重筛路线；这份紧绷需靠玩家当面推回才逐步缓和，绝不跳过个人线成长 | **艾莉娅** *（把改过三遍的草图推到桌中，手指压着罗盘边缘却没有遮掩）*：“这几天我又开始替你挑路了，连南坡稳路都多画了三道警戒线——我自己知道，老毛病又犯了。少两个人看着侧翼，我心里发虚。你要是嫌烦，直接把罗盘从我手里拿走。” |
| **`[ember]`（最后一名幸存者）** | 艾莉娅、莉拉 | 失去两位伙伴并没有让她“瞬间成熟”，反而打乱了她原有的利落节奏——她要么把炉子烧得太旺只想听点动静，要么拧螺丝时莫名慢半拍；绝无愧疚式自我鞭挞，只有真实的疲惫与发冷的手劲 | **艾姆柏** *（把护目镜推上额头，低头看着捏着六号扳手的手指，语气干涩直白）*：“工坊里静得邪门，今早我把炉火架得太旺，没别的，就是想听点动静。我现在拧每颗螺丝都慢半拍，不是长进了，是手在抖。下回进巷道你多盯着我点。” |
| **`[lyra]`（最后一名幸存者）** | 艾莉娅、艾姆柏 | 失去两位同行者并未替她卸下学者外壳，相反会让她短暂**退回克制与抄录的防御习惯**——反复把逝者生前随口说过的普通琐事记进小抄本怕自己遗忘；敞开心扉依然需要玩家在日常里一步步建立 | **莉拉** *（合上手边写得密密麻麻的普通小抄本，声音轻而发紧）*：“我把她们俩说过的几句玩笑话全抄下来了——不是怕星图收走，是怕我自己过两年也忘得只剩个轮廓。这几天我说话又绕回去像刚认识那会儿了，你不用哄我；今天想各自忙手头的活还是坐着喝杯热水，直接开口问我就好。” |
| **`[]`（全员长眠 · 独行者 `solo`）** | 艾莉娅、艾姆柏、莉拉 | 营地彻底归于开阔、克制的寂静；所有任务由六步实体物证链 + 地方实证人物（老巴伦、梅姨、拾缝商队、沈长老）无缝接续；零复活、零幻听、零亡者新讯 | *（营地冷灶旁并排收着便携遗物纪念匣，或空荡荡的木桌上只亮着一盏防风营地提灯 `prop.camp_lantern`。）* 拾缝商队信使在木箱上留下一封公函，落款来自老巴伦、梅姨与折光台外勤处，只谈修好的路标、冬煤与公开换算简表，无人替逝者代笔。你按《独立三角复测法》（`world.lore.solo_triangulation_method`）独立算清第十三刻度，最终抵达 `quest.world.ending.solo_cartographer`——炉火还温着，远方的山路安静地横在眼前。 |

---

### 4. 替代任务路径与零死锁保障表（Replacement Quest Paths）

| 阵亡同伴 | 关闭的个人内容 | 自动接管的世界主线与跨线替代节点（100% 注册 ID） | 关键物证 / 替换执行人（零泄密） |
|---|---|---|---|
| **`char.aria`** | `quest.aria.ch01`–`ch08`、`quest.aria.sq01`–`sq16` 静默收束 | `quest.world.ch02_red_ink_valley`、`quest.world.xover_aria_map_audit`、`quest.lyra.sq13_side_aria_route_wager`、`quest.world.ending.{ember_lyra,ember_only,lyra_only,solo_cartographer}` | 老巴伦（守炉乡老会）+ `world.doc.corin_redacted_margin` + `world.doc.valley_scout_complaint` + `world.doc.corin_unsent_camp_note`（仅证公共删图事实，不代演父女私情） |
| **`char.ember`** | `quest.ember.ch01`–`ch08`、`quest.ember.sq01`–`sq16` 静默收束 | `quest.world.ch03_cinderhearth_tremor`、`quest.world.xover_ember_stop_lever`、`quest.aria.sq13_side_ember_drainage_bet`、`quest.lyra.sq14_side_ember_thermal_sketch`、`quest.world.ending.{aria_lyra,aria_only,lyra_only,solo_cartographer}` | 梅姨（提灯互助社）+ `world.doc.ashforge_conduit_log` + `world.doc.lantern_commune_minutes`（独立完成暗管降载与冬暖方案） |
| **`char.lyra`** | `quest.lyra.ch01`–`ch08`、`quest.lyra.sq01`–`sq16` 静默收束 | `quest.world.ch06_windless_mirror` -> 直接安全绕过活体专属交叉 `xover_lyra_thirteenth_mirror` 衔接至 `quest.world.ch07_triangulation_council`、`quest.aria.sq14_side_lyra_unnamed_star_margin`、`quest.world.ending.{aria_ember,aria_only,ember_only,solo_cartographer}` | `world.doc.thirteenth_archive_tally` 石背三套公开方程 + `world.doc.society_cipher_key` + `world.lore.solo_triangulation_method`（**绝不解锁 `lyra_thirteenth_observer` 与 `atlas_blindspot_failsafe`**） |
| **全员 (`[]`)** | 全部三条个人线静默收束 | 完整世界主线 `quest.world.ch01_thirteenth_notch` -> `quest.world.ch08_meridian_reckoning` -> `quest.world.ending.solo_cartographer` | 六步实体物证链 + 便携测绘信标 `prop.portable_survey_beacon` + 公共换算简表，100% 独行通关 |

---

## 六、完整故障矩阵：技术故障 vs 合法冒险风险（`mort.fault.*`）

### 1. 本地确定性前置判别原则（Fault Classifier）

在任何致命伤害或危急事件提交给生死状态机之前，本地服务端（`local_zero_cost`, `llm_involved: false`）必须先跑一遍确定性故障判别器。**判别金律**：

> **凡缺乏合法玩家风险归因、或由引擎/寻路/同步/暂停/卡顿/损坏/重复发包引发的事件，一律归类为 `is_unfair_engine_fault: true` —— 即使处于 `hardcore` 极限模式，也严禁触发永久阵亡！**  
> **反之，凡由真实敌对战斗、受击击退、玩家主动带队踏入危险区、忽视实证危险警示或救援读秒合法耗尽所引发的伤害，一律归类为 `is_unfair_engine_fault: false`，严格按当前存档难度结算，绝不暗中放水作弊。**

### 2. 全量 14 条故障与合法风险判定矩阵（覆盖 Schema 全部 11 类 `fault_category` 及 Suite 4 全场景）

| 故障/事件 ID | `fault_category` | 非公平引擎故障？ | 对接 `@combat-behavior-designer` 源规则 | 处理策略 (`resolution_policy`) | 恢复后状态 | 与正常玩家冒险风险的清晰界线 |
|---|---|---|---|---|---|---|
| `mort.fault.pathfinding_stuck_hazard` | `pathfinding_fault` | **`true`** | `surv.recovery.pathfinding_failure`, `surv.recovery.stuck_oscillation` | `safe_warp_to_owner` | `active_follower` | **技术故障**：非战斗或跟随途中 AI 寻路卡墙窒息、实体挤压（entity cramming）、在 1 格岩浆/仙人掌/浆果丛边缘原地高频抽搐超过 60 ticks。<br>**合法风险区分**：若处于战斗中因敌怪主动推挤或玩家挖掘塌方落入岩浆，则不命中本项，走合法伤害。 |
| `mort.fault.unreliable_terrain_clip` | `pathfinding_fault` | **`true`** | `surv.recovery.unreliable_modded_terrain` | `safe_warp_to_owner` | `active_follower` | **技术故障**：模组动态机械结构（如移动平台/升降梯/旋转装配体）、活塞瞬时夹穿或非常规碰撞箱卡进实心方块导致穿模窒息。<br>**合法风险区分**：玩家主动引导同伴走进明确可见且已给出经验警示的粉碎机/陷阱机关，归为合法环境风险。 |
| `mort.fault.void_pathing_bug` | `void_fall` | **`true`** | `surv.recovery.void_pathing_rescue` | `safe_warp_to_owner` | `active_follower` | **技术故障**：无敌怪击退且无玩家指令驱动下，AI 寻路算法算错路点自行踏出末地浮岛边缘、区块缝隙或空岛路径边界坠入虚空。<br>**合法风险区分**：在末地遭末影龙/潜影贝击退或玩家带队硬闯无护栏战斗细桥坠落，属于 `mort.fault.void_combat_knockback`。 |
| `mort.fault.portal_transition_desync` | `portal_transition` | **`true`** | `surv.recovery.portal_transit_safety`（已全线统一 `100` ticks） | `safe_warp_to_owner` | `active_follower` | **技术故障**：跨越主世界/下界/末地/模组维度传送门时发生实体失步、落地卡进黑曜石门框窒息、落点悬空于岩浆海上方，或玩家尚未加载完目标区块前的落地抢攻（全链路统一提供 **5 秒 / `100` ticks** 跨维安全到达保护与安全落脚平台，与 `surv.rule.portal_pad_safety` / `surv.recovery.portal_transit_safety` / `surv.recovery.void_pathing_rescue` 1:1 对齐）。<br>**合法风险区分**：传送完成且 100 ticks 安全到达保护窗结束后，玩家主动领队离开传送门平台迎战烈焰人/恶魂，属合法风险。 |
| `mort.fault.player_disconnect_freeze` | `disconnect` | **`true`** | `surv.recovery.owner_disconnect_suspend` | `freeze_rescue_timer` | `downed` | **技术故障**：玩家客户端掉线、崩溃或退出服务器瞬间，立即冻结同伴所受一切后续伤害与倒地读秒，直至玩家重新连线且客户端加载完成（额外给 40 ticks 重连缓冲）。<br>**合法风险区分**：玩家保持在线且主动撤离战区，不触发断线冻结。 |
| `mort.fault.chunk_unload_suspend` | `chunk_unload` | **`true`** | `surv.recovery.chunk_unload_suspend` | `defer_until_chunk_loaded` | `downed` | **技术故障**：同伴所在区块因超出模拟距离、玩家跨维或区块卸载而暂停模拟时，严格挂起倒地倒计时与环境伤害；重读存档与重载区块精确恢复剩余刻数，杜绝“人一走远同伴就静默死在后台”。<br>**合法风险区分**：同区块实时加载且玩家在场却未施救，计时正常流逝。 |
| `mort.fault.server_pause_freeze` | `server_pause` | **`true`** | `surv.recovery.pause_freeze` | `freeze_rescue_timer` | `downed` | **技术故障**：单人按 ESC 暂停、局域网暂停或服务端 tick 冻结时，倒地计时严格依赖活跃 `local_server_tick` 自动静止，绝不用系统真实时间扣除哪怕 1 毫秒。<br>**合法风险区分**：正常未暂停游戏流程下计时持续运行。 |
| `mort.fault.server_tick_lag_spike` | `tick_lag` | **`true`** | `surv.recovery.lag_spike_guard` | `freeze_rescue_timer` | `preserve_pre_fault_state` | **技术故障（GP-003 严格保原态）**：服务端单刻停顿 `> 250ms` 或持续 `MSPT > 120ms`（对齐 `@combat-behavior-designer` #31），立刻冻结倒地读秒、抑制卡顿回弹造成的瞬时连段伤害堆积与施救读条误判中断，待 TPS 恢复平滑后**严格维持故障前原状态**（健康/随行保持 `active_follower`、负伤保持 `injured`、倒地保持 `downed` 与精确剩余刻数——绝不把健康同伴降级为 `injured`，也绝不跳过 3.5s/2.0s 施救读条把倒地者免费拉起）。<br>**合法风险区分**：平稳高帧/正常 20 TPS 下的真实高伤连击，按正常规则结算。 |
| `mort.fault.corrupt_state_reconstruct` | `corrupt_state` | **`true`** | `surv.recovery.corrupt_state_rebuild` | `reconstruct_safe_camp_state` | `at_camp` | **技术故障**：存档 NBT 损坏、坐标出现 `NaN`/非法越界、枚举值损毁、或存活账本与实体 UUID 失联。<br>**铁律边界**：先核对 `death_events_processed`——若该同伴**不在**阵亡账本中，则安全重建至营地 `at_camp` 并保全装备；若**已在**阵亡账本中，严格维持 `permanently_dead`（**绝不借损坏修复静默复活亡者**！）。 |
| `mort.fault.duplicate_death_packet` | `duplicate_death_packet` | **`true`** | （死亡系统底层守卫） | `idempotent_dedup_ignore` | `permanently_dead` | **技术故障**：同刻多源致命伤、模组兼容事件重复触发、网络包重传或回档重载重复投递同一死亡事件 -> 经 `dedup_death_event_guard` 与 `death_events_processed` 幂等吞并，保证只立 1 座纪念点、只转移 1 份装备、不重复刷屏。 |
| `mort.fault.legitimate_combat_damage` | `legitimate_combat_damage` | **`false`** | — | `apply_normal_difficulty_rules` | `downed` | **合法风险**：同伴在拥有有效寻路与正常模拟的实战中承受敌对生物（僵尸围攻、骷髅齐射、苦力怕爆破、凋灵、监守者、模组 Boss 等）致命打击。按当前世界（per-save）难度结算（Casual 回营 / Adventure 600 ticks 倒地 / Hardcore 瞬时永逝）。 |
| `mort.fault.legitimate_environmental_hazard` | `legitimate_environmental_hazard` | **`false`** | — | `apply_normal_difficulty_rules` | `downed` | **合法风险**：玩家主动领队深入岩浆湖、深井落石（如 Ch.3/Ch.5 合法险境）、高崖跌落、水下憋气或模组已知致命机关，且同伴已发出经验警示或处于实时战斗/玩家主导行进中。按当前难度正常结算。<br>**冒险模式深岩浆海三级干岸兜底（GP-008）**：若在岩浆海或深水中进入 `downed`，先在 **12 格**内搜寻干燥实心岸沿；若超过 12 格全为岩浆海，则扩展至 **32 格**内最近实心岸沿；若仍无干岸（如横渡广阔下界岩浆海中心），则锚定回**玩家/同伴踏入液体前最后踩实的实心岸边坐标（或在脚下生成临时冷却浮石并熄灭表面明火）**，确保 600 ticks 救援窗真实可达而非变相极限秒杀。 |
| `mort.fault.void_combat_knockback` | `void_fall` | **`false`** | — | `apply_normal_difficulty_rules` | `downed`（冒险 12 格内崖沿）/ `permanently_dead`（开阔虚空或极限） | **合法风险**：在末地或虚空地带因敌对击退（末影龙冲撞、潜影贝漂浮跌落、敌怪推搡）或玩家主动带队横穿无护栏战斗细桥失足坠落虚空。<br>**分难度公平落点（GP-008 对齐）**：Casual 安全回营（`recovering_at_camp`）；Adventure 默认若 12 格内存在最近实心崖沿则将倒地体锚定回崖沿进入 `downed`（600 ticks 救援窗），若处于全开阔无崖虚空则转入 `permanently_dead` 且装备经 `camp_chest`/`player_inventory_or_parcel` 零丢失交接；Hardcore 立即 `permanently_dead` 并确保装备零丢失转交营地箱。 |
| `mort.fault.rescue_window_expired` | `legitimate_combat_damage` | **`false`** | — | `apply_normal_difficulty_rules` | `permanently_dead` | **合法风险（冒险模式专属结算）**：同伴因合法战斗或环境危险倒地后，在无暂停/无卸载/无卡顿的真实 600 活跃刻内，玩家施救被合法击退打断未及再救，或评估敌势后主动撤退保命导致倒计时自然归零 -> 确定性转入不可逆 `permanently_dead`。 |

---

## 七、端到端完整走查范例（Worked Example）

> 本走查完整演示 **Suite 4 核心链路**：冒险模式合法倒地 -> 队友护卫 -> 施救被打断 -> 暂停与卡顿冻秒 -> 合法撤离超时永逝 -> 重复死亡包幂等拦截 -> 装备恰好一次转移 -> 拒绝仪式零扣分 -> 重返旧营地 -> 替代主线无缝通关（全程 **0 LLM 生存调用**）。

1. **初始条件**：存档 `save_rift_01`，难度 `mort.mode.adventure`（`flag.mort.stakes_disclosed = true`），三人满编，当前推进至世界主线 Ch.3 灰炉镇深板岩暗道（`quest.world.ch03_cinderhearth_tremor`），同行者为艾姆柏（`char.ember`）与艾莉娅（`char.aria`），莉拉（`char.lyra`）留在地面营地休整（`at_camp`）。
2. **合法致命伤触发（`T = 10000` ticks）**：
   - 地鸣引发合法落石与深层敌怪围攻，艾姆柏在掩护矿道阀门时血量归零。
   - 故障判别器检查：寻路正常、非传送门、无卡顿、处于真实战斗 -> 命中 `mort.fault.legitimate_combat_damage`（`is_unfair_engine_fault: false`）。
   - 状态机按 `mort.mode.adventure` 将 `char.ember` 切换至 `mort.state.downed`，启动可见倒计时 `downed_timers["char.ember"] = 600`（30.0 秒），投射双编码脉冲信标；`party.rule.mid_quest_swap_continuity` 禁止把她切回营地。
3. **施救尝试与合法打断（`T = 10120` -> `10160` ticks）**：
   - 玩家冲到艾姆柏 2 格内手持烤土豆长按施救（加速读条 2.0s / 40 ticks）；同时艾莉娅触发 `surv.rule.rescue_protect_player` 挡住左侧骷髅。
   - 引导至 1.3s（26 ticks）时，一只潜伏在盲区的敌怪从后方击中玩家并造成击退 -> 触发 `interrupt_resets_channel: true`，施救读条清零，而艾姆柏剩余倒计时仍保持连贯的 `440` ticks（不回满、不额外扣秒）。
4. **技术故障插入验证（暂停 + 卡顿）**：
   - 此时玩家突然有事按 ESC 暂停游戏 2 分钟 -> `mort.fault.server_pause_freeze` 生效，`downed_timers["char.ember"]` 纹丝不动仍为 `440` ticks。
   - 恢复后服务端因后台区块加载出现一次 `320ms` 单刻停顿 -> `mort.fault.server_tick_lag_spike`（stall > 250ms）介入冻结该段毛刺，绝不吞掉救援秒数。
5. **艰难撤退与超时永逝（`T = 10600` ticks）**：
   - 玩家自身只剩 2 颗心且装备破损，评估强救将全军覆没，选择拉着艾莉娅撤出深井。
   - 440 活跃刻后（总计 600 活跃刻耗尽），命中 `mort.fault.rescue_window_expired`，本地原子事务执行：
     - `char.ember` 转入 `mort.state.permanently_dead`（`allowed_next_states: []`）；
     - 写入 `death_events_processed += "death:save_rift_01:char.ember"`、`flag.mort.ember.permanently_dead = true`、`flag.mort.ember.witnessed_by_aria = true`（**注意**：留守营地的 `char.lyra` 此刻 `witnessed_by_lyra = false`，尚不知情！）；
     - 同一刻某模组流血钩子重复发来一条死亡事件 -> 命中 `mort.fault.duplicate_death_packet` 直接 `idempotent_skip: true`。
6. **装备恰好一次守恒交接**：
   - `transfer_custody("char.ember", "memorial_urn", "custody:save_rift_01:char.ember:death_v1")` 将艾姆柏携带的附魔钻石镐、干粮及注册信物 `prop.ember_lantern` 一次性封入矿井安全平地上的防火防爆遗物纪念匣，原实体栏清空；重读存档校验结果：0 丢失、0 复制。
7. **无负罪感拒绝仪式 -> 随后重返旧营地**：
   - 玩家重返井口取回装备时，在 `mort.memorial.ember_hearth_lantern` 面板选择**“不办仪式，先收好东西继续走”** -> 写入 `flag.mort.ember.ritual_opted_out = true`（若同时勾选静默关闭后续哀悼追忆，则一并写入 `flag.mort.grief_callbacks_opted_out = true` 以静音全部 `dialogue/` 与 `dynamic/` 哀悼回调；本范例保留默认 `false`），艾莉娅给出一句平实理解，**0 关系扣分、0 挫败感**。
   - 回到地面营地后，玩家主动告知莉拉噩耗（`flag.mort.ember.death_informed = true`），并走近营地工作台触发 `mort.memorial.ember_workshop_homecoming`（看到按号擦油挂齐的 `prop.ember_wrench_kit` 与无声木门），两人在安静的雨夜里无煽情地消化失落。
8. **主线无阻塞推进**：
   - `char.ember` 的传讯频段自阵亡起永久静默（`attempt_fresh_speech -> blocked: speaker_permanently_dead`）；
   - 世界主线 Ch.3 与 `quest.world.xover_ember_stop_lever` 自动切入提灯互助社梅姨替换支线，凭借实体日志 `world.doc.ashforge_conduit_log` 顺利完成降载，并在后续通关中抵达 `[aria, lyra]` 专属终局 `quest.world.ending.aria_lyra`。

---

## 八、跨团队契约汇总与 Wave 4 表现建议钩子

### 1. 已冻结的共享标志位与跨波次契约

| 标志位 / 契约键 | 写入时机 | 下游消费方 |
|---|---|---|
| `flag.mort.stakes_disclosed` | 玩家确认当前世界（`AriaWorldData.saveId`）难度披露卡 | 启动流程 / 难度切换 UI |
| `flag.mort.<c>.permanently_dead` (`aria\|ember\|lyra`) | 同伴进入 `permanently_dead` | `@party-designer`、`@relationship-designer`、`@romance-designer`、全部任务节点 |
| `flag.mort.<c>.witnessed_by_<w>`（及汇总 `flag.mort.<c>.death_witnessed` / `flag.mort.<c>.death_informed`） | 阵亡目击或事后告知 | `@relationship-designer`（`rel.rule.grief_shift_living_witness`）、`@party-designer`（`party.rule.witness_propagation_credible_briefing`） |
| `flag.mort.<c>.memorial_placed` / `flag.mort.<c>.ritual_opted_out` (`aria\|ember\|lyra`) | 玩家选择立碑或无负罪感跳过该同伴仪式 | `@relationship-designer`（确保 0 惩罚）、`dialogue/`（`grief_ritual_declined*`）、`dynamic/`（`grief_ritual_declined_respected`）、`interactions/`（`target_ritual_opted_out` 别名映射） |
| `flag.mort.grief_callbacks_opted_out` | 玩家在 `mort.memorial.*` 停用选择或 `prop.memorial_keepsake_case` 开关中停用后续哀悼追忆（默认 `false`） | **单一跨模块规范旗标**：`dialogue/`（全部 `dlg.*.grief_*` 门控）、`dynamic/`（全部 `grief_echo` 记忆回调，统一取代废弃别名 `flag.dyn.pref.grief_callbacks_opted_out`）、`schemas/id_manifest.json` |
| `flag.mort.<c>.homecoming_visited` | 阵亡后首次重返故居/旧营地 | `@companion-life`、`@dialogue-designer` |
| `flag.mort.<c>.custody_transferred` | `transfer_custody` 原子提交完成 | 存档守恒校验 / 遗物匣 UI |
| `flag.mort.all_companions_fallen` | `survivor_count == 0` | `@party-designer`（`party.rule.zero_survivor_solo_protocol`）、`quest.world.ending.solo_cartographer` |

### 2. 给 Wave 4（`@animation-director` / `@audio-director`）的建议表现钩子

> **合规声明（DEC-006）**：为保持 Wave 3 阶段离线校验器 `run_validation.py --mode full`（`strict_refs=True`）严格 `0 broken_ref`，`mortality_system.json` 中不写入尚未注册的 Wave 4 `anim.*` / `audio.*` ID；下列建议锚点仅登记于本圣经供 Wave 4 统一认领与回绑。

| 场景 / 状态 | 建议动画 ID (`anim.*`) | 建议音效/声景 ID (`audio.*`) | 表现与静音无障碍要求 |
|---|---|---|---|
| `mort.state.downed`（倒地待救） | `anim.shared.downed_kneel_signal`（低成本兜底：半蹲伏地 + 举手微颤） | `audio.sfx.downed_beacon_pulse`（柔和低频脉动，绝不刺耳尖叫） | 必须配高对比双编码视觉倒计时环，静音时 100% 可读 |
| 玩家救援引导 / 队友稳伤 | `anim.shared.rescue_stabilize_hold`（单膝跪地按压止血/拉扶起身） | `audio.sfx.rescue_channel_tick`、`audio.sfx.rescue_complete_breath` | 引导打断时立刻止音并复位姿态（`cancellation_cleanup`） |
| 休闲撤回 / 营地休养 | `anim.shared.camp_rest_lean`（靠木柱坐歇、轻按肩臂） | `audio.sfx.camp_retreat_soft_step` | 语调平和，不营造惊悚或责备感 |
| 空铜牌立石留火纪念 | `anim.shared.memorial_place_flint_salt`（俯身平放两块火石与盐、挂空铜牌） | `audio.sfx.brass_tag_hang_quiet`、`audio.amb.memorial_cold_hearth` | 允许零配乐纯环境风声，尊重静音开关 |
| 重返故居 / 旧营地 | `anim.shared.camp_homecoming_pause`（门坎停步半息、轻抚桌面旧物） | `audio.amb.overworld_rain_shelter`、`audio.motif.quiet_remembrance` | 克制极简，严禁过度煽情弦乐轰炸 |
