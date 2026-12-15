# Aria 叙事与交互设计交付与整合交接手册（`HANDOFF.md`）

- **交付版本**：`design/narrative-v1/`（Schema `1.0.0` + `v1.0.1/v1.0.2` 向后兼容增补）
- **编制角色**：`@creative-director`（整合全部 22 名具名成员产出与独立复验结果）
- **设计边界声明**：本次冲刺为**完整叙事与交互设计交付**，未改动 `backend/`、`mod/`、`character/`、`skills/`、`contracts/` 等任何既有运行时代码或玩家数据；不声称已完成可运行实机玩法、最终 3D 模型、语音录音或数据加载器。

---

## 一、可读全流程通关路线与替代分支（Walkthrough with Alternate Choices）

### 1. 序章《来自星图协会的邀请》（10–20 分钟，可随时跳过）
- **标准新档入口（`pro.node.invitation`）** vs **第 7 日后老档入口（`pro.node.late_save_courier`）**：
  - 两者严格互斥；若固定木石观测哨被毁、地形变动或身处已开发老档，系统无缝切至**便携水晶信标营地兜底（`pro.node.portable_camp_fallback`）**，仅校准随身三脚架、折叠测标尺、手摇铜簧发条与便携铜环，绝不幻觉不存在的石阶或观测哨遗址。
  - **零门槛替代**：玩家随时可选「直接跳过/零分直选（`pro.node.direct_selection` → `pro.ending.skipped_direct`）」或暂缓同行（保留三位书信联络）；之后可通过 `pro.node.recap_entry` 重温跳过的路线，全程 `grant_on_recap: false` 零重复奖励。
- **三条独立路线与混合改道**：
  - **路线 A · 勘测路标（`pro.puzzle.aria_survey_marks`）**：校准风向标与溪岸实线，学会「查看/共享地形注记」交互；艾姆柏在 60 秒二阶提示中顺口提点蝶形铜螺母。
  - **路线 B · 修复机械（`pro.puzzle.ember_mechanism_repair`）**：重置旧铜簧张力，学会「协同检修装置」交互；莉拉在 60 秒提示中帮数卡齿前的节拍。
  - **路线 C · 辨读星符（`pro.puzzle.lyra_rune_star`）**：拓下偏折 `27.7°` 的无名第十三道亮槽（**不剧透 `360/13` 结论**，把揭晓留给世界主线第一章），学会「实证拓印与查证」交互；艾莉娅在 60 秒提示中提醒看影子直边。
  - **混合与改道（`pro.puzzle.mixed_triangulation`）**：中途换路线不再受分数折损，可随时转回纯路线；机会归一化算法（`Earned / Available`）确保绝不因出生点地形运气偏向某位同伴；平局如实并列呈现，最终选择权完全自由。
- **初夜收束（`pro.ending.first_evening_{aria,ember,lyra}`）**：
  - 选定首位 `active_follower`（另两位保持 `correspondence_only`，次日寄来无怨怼、无吃醋的手写短笺）；直到初夜结营才写入 `flag.pro.completed` 并发放幂等星徽（`pro_completion_society_token_v1`），推迟初夜绝不会丢信物。

### 2. 世界主线《断层经纬 · 第十三刻度》（8 章 + 3×8 = 24 结局）
- **零同伴/零恋爱硬约束**：即使全程关闭恋爱、甚至三位同伴全部阵亡（`solo []`），玩家依然可通过 `@worldbuilder` 的 6 份实物/石刻线索（方位环拓片 → 柯林红墨批注 → 灰炉暗管私账 → 下界中继石板 → 第十三档案表决石板 → 协会密匙简表）完整揭晓大断层真相（`world.secret.rift_true_cause`）并抵达 `quest.world.ending.solo_cartographer`。
- **单点交汇与真实分歧**：
  - **Ch.1**：由世界主线独占揭晓 `360/13 = 27.7°` 与被刮去的勘误脚注（承接序章路线 C 拓片）。
  - **Ch.2（艾莉娅交汇）**：面对柯林为阻挡矿商而故意画假图导致探路人摔伤的事实，玩家可支持公开真相、也可提出真实反对意见（“换我是他面对钻探队，也许也会这么干”）。
  - **Ch.3（艾姆柏交汇）**：发现灰炉镇“不熄号”暗接旧纪元下界导热暗管引发复漂微震；玩家可主张留闸限载或直接熔断暗管，并随后进入静默营火喘息（`ch03_hearth_breath`）。
  - **Ch.4–5**：揭露缄星院内部封卷清除（`sealer_faction_purge`），对当前世界异常器物做零模组实证检验；Ch.5 针对 1.16 之前老存档提供拾缝商队+便携信标主世界替代路线。
  - **Ch.6（莉拉单点铺垫）**：若莉拉存活在队，此处**仅**让她认出石板落款是自己的旧笔迹并轻声请求“先别问我”（`flag.world.lyra_signature_seen`），把扉页与休眠协议抉择 100% 留给 `quest.lyra.ch07_windless_mirror_tally`；若莉拉已阵亡，静默跳过，严守亡后不泄密。
  - **Ch.7–8（三条皆有代价的终局）**：
    - **A · 稳层共存（`ch08_path_stabilize`）**：长期巡护微调，代价是终生不得松懈。
    - **B · 重封十三锚（`ch08_path_reseal`）**：艾姆柏（若曾熔封灰炉暗管）真诚为 B 辩护——这一代把苦吞下去，免得后人踩炸矿井。
    - **C · 公开星图不锁界限（`ch08_path_open_charts`）**：刚印出新图当晚，铁砧监理便按公价买走两卷，没挂旗的钻探队连夜在东坡打下第一根桩；收束冷静克制（“至少这一回，大家吵的是同一张图”）。

### 3. 三条个人线与关系/亲密/生死分支亮点
- **艾莉娅《没有终点的地图》**：Ch.4 拥有拒绝（非指责式平静表达）、打断、**警觉应验**（塌落的三块青石与安全绳证明专业谨慎本身没错，错在隐瞒选项）与自主重返 4 条分支；Ch.6 可选真实带代价的「签部分封存令保校准席位但公开塌方边线」，并在 Ch.7 当面承受老巴伦的追问；Ch.8 挚友与成年恋爱等价双终局。
- **艾姆柏《永不停歇的城市》**：Ch.4 转向**社会劳动失误**（未经夜班同意替工人答应三天交期，被玩家拦下或由她主动挡住玩家在房底乱接热管的危险捷径）；Ch.7 互助社双钥共治线中，工班投票决定寒潮月以 45% 负荷运行——直接否决艾姆柏算出的 30% 上限，她忍住越权拉闸的冲动，改为每两时辰亲自守夜抄表。
- **莉拉《不存在的第十三颗星》**：Ch.4 新增零塌方人际危机「衣里藏纸与坦白」；Ch.7 三项选择写入三条真正不同的状态（活人共签条款 / 彻底划除 / 合书铜扣暂搁），全部实质影响 Ch.8 仪式与后续；亡后星图永久静默封存，绝不借遗书泄密。
- **可选成年恋爱与等价挚友**：随时支持中途关闭恋爱（`8/8` 非关闭状态均可平滑转入 `disabled_by_player` 而不丢任务、奖励或队友）；礼物循环永远无法买通好感；全部 33 个私密场景与 18 个私密交互强制检查无第三者在场或 `private_walk_active`。
- **生死与哀悼**：Adventure 600-tick 倒计时遇暂停、区块卸载、掉线与 `MSPT > 120ms` 卡顿全部冻结并保持故障前状态（`preserve_pre_fault_state`）；悼念仪式支持零负罪拒绝；生还者面对同伴离世出现真实压力与旧习反复，而非廉价成长。

---

## 二、完整端到端「数据 → 状态 → 动画 → 音频 → 兜底」链路追踪（Data-to-Animation Trace）

以垂直切片 **Beat 5（旅行分歧改计划）接续 Beat 6（Adventure 遭遇伏击、救援被打断并复救）** 为例，展示从底层事件到客户端骨骼与混音的确定性逐帧链路：

```mermaid
sequenceDiagram
    participant P as 玩家输入 / Snapshot
    participant MC as 本地状态机 (Java/MC)
    participant N as 叙事/记忆引擎 (PLAN)
    participant A as 动作层 (Slim Rig)
    participant S as 音频与字幕层

    P->>MC: 选「今天不想跑远，先就地补装备」<br/>inter.refusal.travel_disagreement_refuse ($target_companion=char.aria)
    MC->>N: 确定性求值 Predicate + 应用 EffectOp<br/>respect +3, flag.dlg.travel_plan_revised_local=true
    N->>MC: 返回 dlg.multi.slice_travel_refusal_revised_plan<br/>(在线<=1次单发言人 / 离线0次手写)
    MC->>A: 0ms 触发 anim.aria.check_compass (1800ms)
    A->>S: 550ms beat_1 -> audio.sfx.brass_compass_tick
    MC->>A: 1800ms 切 anim.shared.breath_exhale_disagree (1750ms)
    A->>S: 2370ms (-30ms pre-lap) -> audio.voice.aria.disagreement_breath
    MC->>A: 3550ms 切 anim.aria.pass_map_sheet (1650ms)
    A->>S: 4200ms beat_1 -> audio.sfx.parchment_smooth + 字幕(<=48字)
    Note over MC,S: T=5000ms 荒野伏击！in_combat=true (Rank 10 最高战斗中断)
    MC->>MC: surv.rule.combat_interrupt_banter 发射 CancellationRequest<br/>回收地图(<=150ms), 取消在途 LLM
    MC->>A: 0ms 硬切 anim.shared.combat_brace_alert (60ms 混合)
    A->>S: 0ms audio.sfx.combat_interrupt_alert (Rank 100 截停低优)<br/>350ms beat_1 -> audio.voice.shared.combat_alert_intake (Rank 95)
    Note over MC,S: 合法战损使艾莉娅倒地 -> mort.state.downed (本地 600 ticks, llm_involved=false)
    MC->>A: anim.shared.downed_kneel_signal (b1@600ms)
    A->>S: audio.sfx.downed_beacon_pulse (Rank 92) + 视觉倒计时指示器
    P->>MC: 按住 H 键救援 inter.practical.rescue_downed_channel (3.5s/2.0s)
    MC->>A: anim.shared.rescue_stabilize_hold (b1@500ms)
    A->>S: audio.sfx.rescue_channel_tick (Rank 90)
    Note over P,MC: 2.1s 时玩家遭击退 >3格 -> 引导清零，600-tick 倒计时继续
    MC->>A: 0ms anim.shared.rescue_interrupted_recoil (850ms 无硬直)
    A->>S: 0ms 硬停 rescue_channel_tick
    Note over MC: 期间若按 ESC 或 MSPT>120ms -> pause_freeze / lag_spike_guard 冻结 tick 且保留 downed
    P->>MC: 二次按住 H 完成救援 -> 状态 injured (绝不降级他态)
    MC->>A: anim.shared.rescue_recovery_stand (b1@550ms, 3s 保护帧)
    A->>S: audio.sfx.rescue_complete_breath (Rank 88)
```

- **低成本兜底验证**：若客户端未启用定制道具模型层（`prop.aria_field_map` / `prop.aria_brass_compass`），所有 `anim.*` 记录均提供 `low_cost_fallback`（`uses_vanilla_slim_only: true`，复用 Minecraft 1.21.1 原版 `PlayerModel(PLAYER_SLIM)` 持图/蹲伏/举盾姿态）；若开启 `muted=true`，全部音频零硬件输出，文本字幕与头顶单行气泡（`<=48` 字）照常显示（`IMM-001` 已验证）。

---

## 三、两小时日常游玩大纲（含大段舒适静默与零负罪留白）

> **场景设定**：同一存档第 14–16 游戏日，难度 Adventure，队伍 2 人（艾莉娅随行 + 艾姆柏留营），云端模式开启但默认静默节制，玩家本晚**不推主线**，只想扩建谷仓、下矿补铁并试做一块陌生的矿石处理装置。

| 时间窗 | 玩家行为 | 同伴自主生活 / 交互 / 沉默行为 | 云端 LLM 调用（设计上限） |
|---|---|---|---|
| `00:00–00:18` | 清晨在营地整理箱子、修补木栅栏 | `life.camp.morning_water_boil`（无台词煮水）、`life.day.aria_ink_dry_check`（68 条静默优先规则之一；零擅动玩家箱子与方块）。**连续 18 分钟无主动插话。** | `0` |
| `00:18–00:25` | 右键唤出轮盘展示陌生铜矿块（`inter.show.unexpected_relic_check`） | 触发 `dyn.tpl.relic_unexpected_find_verify` + `tool_assisted_llm` 调 `McInsightMCP`/快照核验；查不到扩展配方时坦诚告知“眼下查不到这套压制工艺，先别急着接主传动”。 | `2`（工具查证+总结） |
| `00:25–00:52` | 下深板岩矿道挖铁、插火把、修矿车轨道 | `party.rule.formation_tight_spaces_and_player_yield`（窄道单列后撤 2.0 格绝不堵门）、`life.mining.torch_retreat_marker_count`（静默数退路火把）、偶发 1 句 `dlg.aria.travel_cave_draft`（90 秒全局节流）。**27 分钟内仅 1 句短句，其余纯自然环境音。** | `0`（本地手写） |
| `00:52–01:08` | 玩家起身倒水/回消息挂机 AFK 16 分钟 | `life.afk.breathing_room_zero_cloud`（60s 放松站姿 → 300s 找石块坐下擦罗盘 → 900s 安静守火；**零“你还在吗？”催促、零好感衰减、零云端请求**）。 | `0` |
| `01:08–01:15` | 回到屏幕，问“今天不想跑远，帮我看看手头能先做什么” | `party.rule.speaker_selection_routine` 仅选艾莉娅 1 人发言（绝不三倍调用）；读取背包实料给出 2 句建议；玩家拒绝探塔后走 `travel_refusal_grace` 顺畅改主意。 | `1`（单发言人） |
| `01:15–01:38` | 地面突降雷雨，玩家专心搭谷仓屋顶 | `life.weather.rain_cloak_eave_shelter`（自发躲到屋檐下，绝不乱拆/乱放方块）；`audio.amb.campfire_rain_silence` 保持 `>=60%` 留白空域。**23 分钟纯雨声与敲木声。** | `0` |
| `01:38–01:44` | 归营邀请围炉（`inter.camp.invite_sit_hearth`），接着按 `N` 选静默递热杯（`inter.quiet.wordless_nod_and_handwarmer`） | 留营的艾姆柏触发 `life.camp.at_camp_companion_unknowing_welcome`（绝不凭空知道矿洞里发生的事）；三人围火触发 1 次 `batched_group_llm` 合批晚饭闲聊（`privacy_shared_context_filter` 自动剥离所有 `pair_private` 记录）。 | `1`（单次合批） |
| `01:44–02:00` | 玩家想下线前再钓一会儿鱼，直接按 `Esc` 结束对话 | `inter.leave.graceful_mid_chat_pause`（0 扣分、无挽留话术）；水边 `life.fishing.quiet_rod_watch` 陪坐 16 分钟至保存退出。 | `0` |
| **2 小时合计** | **约 100+ 分钟大段舒适静默与常规沙盒劳作** | **零每刻推理、零挂机惩罚、零擅改建筑、零隐私串味** | **总计仅 `4` 次（离线模式 `0` 次）** |

---

## 四、模型调用预算表（架构上限声明 — 非实测遥测）

> **诚实说明**：下表为由 `CostClass` 与 `party_protocol.schema.json` 强制执行的**确定性架构调用上限**（附显式前提假设），**不是**真实云端 API 的实测延迟或吞吐数据。

| 交互类别 | CostClass | 单次触发上限 | 每刻 (Per-Tick) 调用 | 发言人数与上下文边界 | 离线 / 慢模型 / 静音兜底 |
|---|---|---:|---:|---|---|
| 移动、战斗、倒地计时、救援、生活循环、动作/音频 | `local_zero_cost` | `0` | `0` | 纯本地游戏状态机 | 100% 本地运行，与后端无关 |
| 必经剧情、序章、悼念、世界文献、明确沉默 | `offline_authored_only` | `0` | `0` | 确定性谓词求值 | 全手写简体中文 `offline_lines` |
| 1–3 人在队时的常规提问 | `single_speaker_llm` | `1` | `0` | 本地确定性选 **1** 位活体发言人（永不默认 3× 调用） | 手写离线句或过时丢弃（`discard_if_stale`） |
| 2–3 人营地共享闲聊 | `batched_group_llm` | `1` | `0` | 单次合批调用；前置过滤器剥离一切 `pair_private`/`author_only`/未目击事实 | 手写离线合批句或自然静默 |
| 1 对 1 私密表白/边界/秘密场景 | `private_scene_llm` | `1` | `0` | 严格隔离至 `pair_private`，要求他人在外或 `private_walk_active` | 手写私密离线句 |
| 未知模组物品/被魔改配方查证 | `tool_assisted_llm` | `<= 2` | `0` | 只读 `McInsightMCP` / 快照验证；工具超时不重试死循环 | `honest_uncertainty_line`（坦承未知，绝不硬编） |

---

## 五、资产清单计数与离线校验实测输出

- **机器可读 CSV**：[inventory_counts.csv](file:///home/wangziyi_google_com/aria/design/narrative-v1/inventory_counts.csv)
- **离线单命令**（Python `3.12.13` 标准库零外部依赖，已于 `2026-12-15T14:03:58Z` 独立复跑）：
  ```bash
  .venv/bin/python design/narrative-v1/validation/run_validation.py --mode full --verbose
  ```
- **实测退出码与摘要**（详录见 [validation_report.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/validation/reports/validation_report.md)）：
  - 退出码：**`0`（PASS）**（孤立破坏语料非零退出 `exit=1` 已独立复验）
  - Draft 2020-12 Schema 完整性：**`12 / 12 PASS`**（`0` 错误）；正/反例 Schema 示例：**`2 / 2 PASS`**
  - 生产 JSON 校验：**`27 / 27 PASS`**（`0` Schema 错误）
  - 生产唯一库存：**`1,417` 原始 / `1,417` 唯一 / `0` 剔除重复或换参灌水 / `0` 图与状态错误 / `0` 警告 / `0` 遗留缺口**
  - 故意破坏的对抗性反例夹具：**`17 / 17` 全部拦截（100%）**
  - 可执行验收套件（`ACCEPTANCE.md` 1–6 + Suite 7 真实语料图遍历）：**`68 / 68 PASS`**（`S1: 11/11`、`S2: 11/11`、`S3: 8/8`、`S4: 13/13`、`S5: 6/6`、`S6: 7/7`、`S7: 12/12`）

| 资产类别 | 唯一数 | 验收目标 | 缺口 | 资产类别 | 唯一数 | 验收目标 | 缺口 |
|---|---:|---:|---:|---|---:|---:|---:|
| `world_eras` | 5 | 3 | 0 | `world_factions` | 6 | 3 | 0 |
| `world_lore_entries` | 18 | 10 | 0 | `world_documents` | 20 | 18 | 0 |
| `world_secrets` | 10 | 6 | 0 | `characters` | 3 | 3 | 0 |
| `prologue_nodes` | 16 | 8 | 0 | `world_chapters` | 26 | 6 | 0 |
| `personal_chapters` | 41 | 18 | 0 | `side_quests` | 50 | 45 | 0 |
| `relationship_rules` | 35 | — | 0 | `romance_scenes` | 58 | — | 0 |
| `mortality_rules` | 28 | — | 0 | `party_rules` | 28 | — | 0 |
| `survival_rules` | 26 | — | 0 | `interactions` | 114 | 100 | 0 |
| `life_reactions` | 117 | 100 | 0 | `dialogue_lines` | 566 | 450 | 0 |
| `animations` | 82 | 60 | 0 | `audio_cues` | 64 | 20 | 0 |
| `dynamic_templates` | 52 | 50 | 0 | `memory_callbacks` | 52 | 50 | 0 |

---

## 六、独立审阅发现：修订前 vs 修订后

| 审阅方 | 修订前发现 | 关键修复摘要 | 复验结果 |
|---|---|---|---|
| `@narrative-qa` | 1 项全局断链缺陷（`75` 处 `rom.boundary.no_pressure` 未注册，导致 `exit=1`） | `DEC-008` 增补 `v1.0.1` Schema 并注册全局 `rom.boundary.no_pressure`；升级 Suite 7 真实语料遍历与 5 项跨域深度审计 | **PASS (`exit=0`)**, `17/17` 反例、`68/68` 套件 |
| `@gameplay-reviewer` | **12 项**（3 Critical / 6 High / 3 Medium）：53 处共享交互硬编码 `char.aria`、键位冲突（`F`/`J`）、卡顿错降为 `injured`、常见物品自动跳支线、序章结算过早、传送门 80/100/120 tick 漂移等 | `DEC-009` 增补 `v1.0.2` Schema 参数化 `$target_companion` 与 `preserve_pre_fault_state`；重绑零冲突键位与 `<=8` 项翻页轮盘；统一 100 tick；关闭 6 支线误跳；修齐序章与老存档兜底 | **`12 / 12 resolved` (`0` open)** |
| `@immersion-reviewer` | **10 项**（4 Critical / 4 High / 2 Medium）：448/536 对白静音误锁、15 条悲伤无目击门控、3 条矛盾 `at_camp && party_contains`、双“老巴伦”重名、提示词含破墙词与“第十三观测员秘密”、`Aria-Trio.png` 左右手与帽星偏移等 | 静音仅限主动闲聊（`147/542`）；补齐目击/拒办/私密隔离门控；艾姆柏父亲统一改名**老耿**；全面清零破墙术语与提示词泄密；全量对齐 `Aria-Trio.png`（莉拉星晶左手、帽星右前侧、卷袖短衫） | **`10 / 10 resolved` (`0` open)** |
| `@creative-critic` | **21 项初审 + 2 项复审微调 = 23 项**：盲测 A 仅 `21/24`（无道具 `2/5`）；世界 Ch.6 与莉拉 Ch.7 重复揭晓；序章剧透 `360/13`；路径 B 缺支持者、C 缺代价；艾莉娅 Ch.6 伪抉择/Ch.4 缺谨慎应验；艾姆柏重复跳过测试与 `停机闸` 刷屏；`铁哥们` 性别假设等 | 拆清 Ch.6/Ch.7 与序章/Ch.1 揭示归属；为路径 B/C、艾莉娅 Ch.4/6、艾姆柏 Ch.4/7、莉拉 Ch.4/7 补足真实冲突与代价；重写三套差异化道歉/哀悼/无道具句法并限频；盲测集 B 提升至 **`23/24`（无道具 `13/14`，92.9%）** | **`23 / 23 resolved` (`0` open)** |

### 诚实记录的非阻断残余与未覆盖边界
1. **非阻断微小残余（供后续工程/文案顺手收尾）**：
   - `RELATIONSHIP_SYSTEM.md:229` 一处散文仍写“银桦叶书签”（全部 JSON 与其余圣经已统一为 `细羽蕨叶星边书签`）。
   - `dialogue/ember_lines.json` 中破折号 `——` 出现在 `48/181`（27%）行中，后续实机配音可按需微调频次。
   - `mortality_system.json` 中 4 处引擎结算提示仍含“本存档”字样；`pro.puzzle.lyra_rune_star` 的 `fallback.behavior` 开发者说明仍含 `360/13`（无障碍面板上线时只展示 `30.0° vs 27.7°`）。
   - 跨模块事件总线需为少量语义同义旗标建立别名映射（如 `flag.mort.grief_callbacks_opted_out` ↔ `flag.dyn.pref.grief_callbacks_opted_out`，见 `IMMERSION_REVIEW.md` §3）。
2. **明确未覆盖边界（必须由实机开发与真人测试验证）**：
   - 真实 Minecraft 1.21.1 / NeoForge JVM 运行时加载、世界生成、实体寻路碰撞、岩浆/虚空物理击退与区块卸载并发。
   - 3D 纤细模型道具骨骼渲染、姿态混合、斗篷/坐姿穿模调优与客户端键位体验。
   - 真实中文配音、音效混音、3D 衰减与实时云端 LLM 延迟/温度调参。
   - **真人盲测与真人试玩**：`@creative-critic` 的集 B 盲测（`23/24`）系已阅句法指南后的 AI 编审结果，不能替代真人读者的无先验盲测与长周期实玩手感评测。

---

## 七、分领域优先交接积压表（Engineering / Art / Audio Backlog）

### 1. 工程研发积压（详见 [schemas/runtime_mapping.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/runtime_mapping.md)）
- **P0（首个可玩闭环）**：
  1. `eng.p0.multi_companion_registry`：`AriaWorldData` 从单同伴升级为 3 同伴注册表（`char.{aria,ember,lyra}`）与生命周期状态机。
  2. `eng.p0.narrative_state_engine`：实现 `common.schema.json` 30 种声明式 `Predicate`（含 `$target_companion` 插值）+ 19 种确定性 `EffectOp`、断点与幂等奖励账本。
  3. `eng.p0.snapshot_and_event_v1_1`：向后兼容增补 `WorldSnapshot.{weather, loaded_mods, party_roster, difficulty_mode, romance_enabled}` 与 `GameEvent.{companion_id, witnesses}`。
  4. `eng.p0.mortality_and_rescue_ticks`：纯本地服务端 tick 倒计时（600 ticks + 暂停/卸载/掉线/`MSPT>120ms` 冻结 + `preserve_pre_fault_state`）、100-tick 传送门保护、防重死与一次性装备交接。
  5. `eng.p0.privacy_witness_filter`：SQLite 增补 `epistemic_layer` / `witness_scope_json` 与查询期硬过滤（零私密串味）。
  6. `eng.p0.speaker_selector_and_offline_router`：单发言人选择器、单次合批闲聊通道、离线/超时/静音确定性降级（`muted` 不锁主动文本）。
- **P1（完整故事与鲜活体验）**：
  7. `eng.p1.relationship_and_romance_store`：7 轴关系与滞回阈值、每日反刷礼上限、边界记忆与中途无损关闭恋爱。
  8. `eng.p1.interaction_radial_and_life_ai`：8 扇区翻页轮盘 + 零冲突键位（`H`/`Alt+1..3`/`Alt+X`）+ 本地零 LLM 营地生活调度器（强制不改玩家建筑/箱子）+ `flag.life.signal.*` 传感器。
  9. `eng.p1.animation_and_audio_hooks`：基于 `PlayerModel(PLAYER_SLIM)` 的动作层状态机、道具渲染挂点、音频优先级闪避与字幕渲染。
- **P2（扩展动态变体）**：
  10. `eng.p2.dynamic_template_slot_validator`：云端槽位填充的 R1–R10 确定性拒收器与双存档实证防幻觉校验。

### 2. 美术与动画积压（详见 [animations/ANIMATION_DIRECTION.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/animations/ANIMATION_DIRECTION.md)）
- **P0**：基于 `Aria-Trio.png` 完成三位同伴纤细模型贴图与共享四芒金星徽章、优先实现 `33` 条原版姿态复用 + `22` 条姿态层覆盖动作、确保全部 `82` 条动作均具备 `low_cost_fallback`；验证核心 5 件道具（地图、黄铜罗盘、护目镜、提灯、自书星图与左手青蓝星晶）挂点不穿模。
- **P1**：制作 `27` 条定制道具附件几何与动画节拍（特别是 Ch.4 专属折角/展平、救援跪姿与击退 0ms 脱手、营地静坐与披风避雨）。
- **P2**：扩展季节天气外观微调、钓鱼/睡袋细节与多人营地坐姿高度自适应。

### 3. 音频与配音积压（详见 [audio/AUDIO_DIRECTION.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/audio/AUDIO_DIRECTION.md)）
- **P0（29 条优先资产）**：制作核心道具音效（拆蜡封、展羊皮图、罗盘滴答、护目镜卡扣、提灯轻碰、星晶微鸣、遗物异响）、Rank 88–100 战斗/倒地/救援音效链、营地雨夜留白底噪（`-48` 至 `-42 LUFS`）与三角色核心非言语反应（叹息、轻笑、停顿换气），实现 5 组侧链闪避与全静音字幕兜底。
- **P1（33 条中优资产）**：录制/合成 8 首原创室内乐动机短段（协会主题、三位个人动机、记忆回调余韵、静默追思）与三角色试音定调（严格按发音表校验 `艾姆柏 bó`、`缄星院 jiān`）。
- **P2（2 条扩展资产）**：扩展多维度环境层与可选本地 TTS 兜底测试。
