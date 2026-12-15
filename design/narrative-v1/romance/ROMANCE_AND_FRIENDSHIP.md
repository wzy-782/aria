# 星图协会成年人浪漫与完整挚友设计圣经（`ROMANCE_AND_FRIENDSHIP.md`）

- **标准域**：`rom.route.*` / `rom.scene.*` / `rom.boundary.*`
- **架构版本**：`narrative-v1`（`1.0.0`）
- **主责角色**：`@romance-designer`
- **配对机器数据**：[romance_routes.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/romance/romance_routes.json)（严格校验于 [relationship_romance.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/relationship_romance.schema.json)）
- **上游依赖与协同契约**：
  - 总正典与视觉锚点：[CANON.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/CANON.md)、[DECISIONS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/DECISIONS.md)
  - Wave 2 个人弧光与 Ch.6/Ch.8 双轨终局：[aria/SCENES_AND_ARCS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/aria/SCENES_AND_ARCS.md)、[ember/SCENES_AND_ARCS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/ember/SCENES_AND_ARCS.md)、[lyra/SCENES_AND_ARCS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/lyra/SCENES_AND_ARCS.md)
  - Wave 3 关系模型（`@relationship-designer`）：`rel.axis.*`（七轴）、`rel.stage.*`（九阶段与迟滞缓冲）、`rel.rule.*`（反刷分/礼物递减/隐私墙/信任修复）
  - Wave 3 组队协议（`@party-designer`）：`party.rule.privacy_shared_context_filter`、`party.rule.privacy_opt_in_private_exchange`、`party.rule.dead_companion_silence_guard`
  - Wave 3 死亡与哀悼（`@mortality-designer`）：`flag.mort.<c>.permanently_dead`、`mort.memorial.*`、亡者静默与无愧疚跳过仪式
  - 验收基准：[pos_suite3_romance.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/validation/fixtures/positive/pos_suite3_romance.json) 与 `scenario_runner.py` Suite 3

> [!IMPORTANT]
> 本设计圣经只涵盖**设计规范、状态机契约与完整简体中文剧本**；不宣称已实装运行时代码、3D 动作或语音素材。所有浪漫与挚友状态转换均为**本地确定性规则权威**（`authority: local_game_deterministic`，`llm_may_mutate_state: false`），并 100% 提供离线精写对白（`offline_safe: true`）。

---

## 一、设计总纲与不可动摇伦理铁律

在数百小时的沙盒旅途中，人与人的亲密应当像一起修过桥、分过烤栗子、在暴雨棚下安静听过雨那样真实自然，而不是一套靠“送花加好感、达标解锁表白、拒绝就掉好感”运转的数值交易机器。本模块确立七条硬性底线，同步固化在 `relationship_romance.schema.json` 的常量约束与离线验证器中：

1. **成年人双向自愿（`adult_only: true`，`opt_in_required: true`）**
   - 艾莉娅（24 岁）、艾姆柏（22 岁）、莉拉（外观约 25 岁的成年人）均为明确成年角色（`adult_confirmed: true`），玩家角色亦按成年同行者对待。
   - 浪漫内容为 **100% 显式可选开关**（`romance_enabled`）。任何从中性/试探/分开状态进入恋爱状态（`mutual_interest`、`committed_romance`、`reconciled_romance`）的迁移，都必须同时满足 `romance_enabled == true` 与 `consent_basis: "mutual_choice"`。
2. **完整挚友等价（`friendship_complete_parity: true`）**
   - **友谊是完整终点，而不是浪漫线的“降级版”或“未达成安慰奖”。**
   - 每位同伴均拥有同等叙事深度、独立情感高光（个人主线 Ch.8 `ch08_ending_friendship` + 专属挚友契约场次 `rom.scene.<c>.friendship_payoff`）、完全同阶的幂等实用奖励（图鉴、纪念物、称号共享同一幂等键）与完全对等的同行资格。即使整局存档关闭 `romance_enabled: false`，玩家也绝不损失任何主线真相、奖励档位或陪伴完整度。
3. **零身份、性别、独占与吃醋预设（`exclusivity_assumed: false`，`jealousy_assumed: false`）**
   - 永不预设玩家的姓名、性别、外貌、背景或恋爱取向；所有简体中文对白默认使用自然开放的第二人称「你」及经玩家同意的可选称呼。
   - 永不默认恋爱必须排他，也不制造狗血的“修罗场/背后吃飞醋”。玩家与每位同伴均可平等协商**专一伴侣**、**双方透明同意的开放式多伴侣联结**、**暂不贴标签的慢节奏亲密**或**长久挚友**。
4. **绝不以浪漫门控内容（`gates_core_story: false`，`gates_rewards: false`，`gates_party_membership: false`）**
   - 婉拒、分手、请求慢一点、或中途关闭浪漫开关，**绝不**锁定任何主线/个人章/支线任务、**绝不**收回纪念物或奖励、**绝不**剥夺同行与营地轮换席位、**绝不**扣除信任或增加恼怒。
5. **双向拒绝权与持久边界记忆（`no_repeated_pressure: true`，`no_guilt_enforcement: true`）**
   - **玩家随时可以拒绝同伴**：单方面说“不”立刻生效，激活持久边界记忆（专属 `rom.boundary.*` + Suite 3 哨兵 `rom.boundary.no_pressure`），同伴以成年人的体面和温度接住，永不反复试探或卖惨。
   - **同伴同样有权拒绝玩家**：当信任与安全感尚未建立、同伴正处于沉重疲惫或刚经历危机、玩家试图用礼物轰炸换取承诺、或跨越已约定的节奏与肢体边界时，同伴会温和、清晰、绝不羞辱地拒绝推进，并定下清醒的步调边界。
6. **反交易化铁律（`gift_loops_guarantee_affection: false`）**
   - 反复塞矿石、食物、鲜花或稀有物品**永远无法保证好感飙升或直接买通浪漫阶段**。礼物遵循严格递减与冷却上限，且浪漫试探硬性依赖真实共历证据标志 `flag.rom.<c>.evidence_bond_earned`。
7. **严格隐私隔离（`pair_private` 硬墙）**
   - 所有私密试探、表白、拒绝、肢体同意、关系协议、分手、尴尬重逢、双向和解与中途关闭浪漫的场景及生成的 `save_observed` 记忆，强制锁定 `witness_scope: {scope: "pair_private", shareable_in_group_banter: false, requires_explicit_disclosure: true}`，并与 `@party-designer` 共享过滤墙。除非玩家明确授权公开（`flag.rom.<c>.disclosed_to_party: true`），否则绝不流入多人闲聊。

---

## 二、九态确定性状态机与关系系统耦合

### 1. 九态流转图（`RomanceStateName`）

```mermaid
stateDiagram-v2
    [*] --> friendship_only : "默认起点（含 romance_enabled=false）"

    friendship_only --> uncertain_signal : "romance_enabled=true + 轴达标 + 真实共历 + 无拒绝边界"
    friendship_only --> disabled_by_player : "玩家全局关闭 romance_enabled=false"

    uncertain_signal --> mutual_interest : "双向自愿互选 (mutual_choice)"
    uncertain_signal --> refused_enduring_friendship : "玩家婉拒 (unilateral) -> 激活 no_pressure"
    uncertain_signal --> friendship_only : "同伴礼貌拒绝未就绪/刷礼推进 -> pace_slowdown"
    uncertain_signal --> disabled_by_player : "中途关闭 romance_enabled=false (0惩罚)"

    mutual_interest --> committed_romance : "双向自愿确认 (mutual_choice)"
    mutual_interest --> refused_enduring_friendship : "任一方温和退回挚友 (unilateral)"
    mutual_interest --> disabled_by_player : "中途关闭 romance_enabled=false (0惩罚)"

    committed_romance --> separated : "任一方提出体面分手 (unilateral) -> 保留任务与同行"
    committed_romance --> disabled_by_player : "中途关闭 romance_enabled=false -> 平滑转入挚友"

    separated --> awkward_reunion : "冷静空间期满后的真实重遇"
    separated --> reconciled_romance : "双向明确同意 + 修复后重聚 (mutual_choice)"
    separated --> refused_enduring_friendship : "确认长久做挚友不再复合"
    separated --> disabled_by_player : "中途关闭 romance_enabled=false"

    awkward_reunion --> reconciled_romance : "双向自愿修复重燃 (mutual_choice + 边界重商)"
    awkward_reunion --> refused_enduring_friendship : "坦诚止步于长久挚友"
    awkward_reunion --> separated : "仍需更多独自呼吸空间"
    awkward_reunion --> disabled_by_player : "中途关闭 romance_enabled=false"

    reconciled_romance --> separated : "随时可再次体面结束，绝不锁死"
    reconciled_romance --> disabled_by_player : "中途关闭 romance_enabled=false -> 平滑转入挚友"

    refused_enduring_friendship --> friendship_only : "仅玩家主动重新开启对话并撤除边界（同伴永不主动重追）"
    refused_enduring_friendship --> disabled_by_player : "玩家全局关闭 romance_enabled=false"

    disabled_by_player --> friendship_only : "玩家日后重新开启开关 -> 回到中性友谊，不自动续旧恋"
```

### 2. 与 `@relationship-designer` 七轴及九阶段（`rel.stage.*`）的 1:1 契约对齐

为确保两份共享 `relationship_romance.schema.json` 的生产文件完全咬合且绝不出现数值抖动，本模块与 `@relationship-designer`（板报 `#33`、`#35`）冻结以下双向同步口径：

| 浪漫状态 (`RomanceStateName`) | 对应的关系阶段 (`rel.stage.*`) | 进入门控（叠加 `rel.axis.*` 与真实共历） | 退出与迟滞保护 |
|---|---|---|---|
| `friendship_only` | `stranger` -> `acquaintance` -> `field_partner` -> `trusted_confidant` -> `lifelong_friend` | 完整独立路径；`lifelong_friend` 准入为 `trust>=78, familiarity>=68, respect>=74, safety>=72, frustration<=20`（无论 `romance_enabled` 开关如何） | 迟滞缓冲防反复横跳（退出 `trust<=65 \|\| frustration>=55`）；AFK/休整零衰减 |
| `uncertain_signal` | `trusted_confidant`（维持） | `romance_enabled==true` + `alive==true` + `trust>=55, respect>=50, safety>=50, affection>=45, frustration<=20` + `flag.rom.<c>.evidence_bond_earned==true` + 无 `no_pressure` / 无 `romance_declined` / 无 `pace_slowdown` | 玩家婉拒 -> `refused_enduring_friendship`；同伴拒绝未就绪推进 -> `friendship_only` |
| `mutual_interest` | `rel.stage.mutual_interest` | 须通过 `mutual_confession` 且 `consent_basis: "mutual_choice"` + `trust>=58, affection>=55, safety>=52, respect>=50, frustration<=25` | 若关闭浪漫则自动无缝映射回 `trusted_confidant` |
| `committed_romance` | `rel.stage.committed_partner` | 须完成双方明确同意（Ch.8 浪漫终局或协议确认），`consent_basis: "mutual_choice"` + `trust>=78, affection>=75, safety>=72, respect>=74, frustration<=20` | 分手 -> `separated`（关系阶段保留 `trusted_confidant` 或经冷却转 `reconciled`，不强降成仇）；关闭浪漫 -> `disabled_by_player` 且关系阶段无损保留为 `lifelong_friend` |
| `refused_enduring_friendship` | `trusted_confidant` / `lifelong_friend` | 玩家婉拒或双方共识退回挚友；立刻写入专属边界 + `rom.boundary.no_pressure` | **同伴永不主动再次发起试探**；仅允许玩家本人主动选择重新打开话题 |
| `separated` | `trusted_confidant` / `field_partner`（和平分手）或 `estranged`（若伴随高恼怒） | 任一方单方面可提出（`unilateral_refusal_or_end`）；写入 `post_breakup_space`；**保留全部已接任务、奖励与同队资格** | 冷静空间结束后进入 `awkward_reunion`；或双方明确修复后进入 `reconciled_romance` |
| `awkward_reunion` | 继承当前阶段 | 距离分手完成冷静期后在营地或旅途重逢 | 三条平等出口：双选复合 / 稳固挚友 / 继续留空间 |
| `reconciled_romance` | `rel.stage.committed_partner`（叠加修复标记 `flag.rom.<c>.reconciled_with_honesty`） | **严格禁止单方面复合**：必须 `requires_mutual_consent: true` + `consent_basis: "mutual_choice"` + `romance_enabled: true` + `frustration<=25` + `trust>=60` | 随时可再次和平分手或关闭浪漫，永无情感陷阱 |
| `disabled_by_player` | `trusted_confidant` / `lifelong_friend`（零降级保留） | 玩家将 `romance_enabled` 设为 `false`，`consent_basis: "global_toggle_off"`，写入 `rom.boundary.<c>_romance_disabled` | 阻止一切后续浪漫触发器；若日后重新打开开关，只复位至中性 `friendship_only`，绝不自动恢复旧恋情 |

### 3. 非法迁移硬拦截（与 `graph_and_state.py` & `scenario_runner.py` 1:1 校验）

1. **`romance_enabled == false` 时企图进入任何恋爱态**：确定性拒绝并返回 `blocked_reason: "romance_disabled"`（`illegal_romance_when_disabled`）。
2. **从 `separated` / `awkward_reunion` / `refused_enduring_friendship` 单方面进入恋爱态**：`requires_mutual_consent` 不为 `true` 或 `consent_basis != "mutual_choice"` 时硬拒绝（`illegal_unilateral_reconciliation` / `requires_mutual_choice`）。
3. **存在 `rom.boundary.no_pressure` 且当前为 `refused_enduring_friendship` 时再次试探推进**：硬拒绝并返回 `blocked_reason: "refusal_boundary_active"`（Suite 3 `s3_refusal_no_pressure` 核心验证项）。
4. **同伴已永久阵亡（`alive == false` / `permanently_dead`）**：所有 `rom.scene.*` 入口条件强制要求 `alive == true`，零死后新台词，零遗物泄密。

---

## 三、持久边界记忆、双向拒绝、反交易化与隐私防线

### 1. 全量 19 条边界记忆注册表（`rom.boundary.*`：1 条跨同伴全局哨兵 + 18 条同伴专属边界）

为完全兼容 Wave 2 已冻结脚本中的边界 ID 与 Suite 3 测试夹具（见 `DEC-008` 与 `relationship_romance.schema.json` `v1.0.1` 增补规范），`romance_routes.json` 正式注册 1 条跨同伴零施压哨兵 `rom.boundary.no_pressure`（`companion_id: "all_companions"`，`boundary_kind: "no_repeated_pressure"`）以及 18 条同伴专属边界；全部拒绝与设界动作均同时维护**同伴专属边界 ID**与 `rom.boundary.no_pressure`：

| 同伴 | 边界 ID（`romance_routes.json` 实注册） | `boundary_kind` | 持久化策略 (`persistence_policy`) | 对应来源与触发效果 |
|---|---|---|---|---|
| **全体同伴 (`all_companions`)** | `rom.boundary.no_pressure` | `no_repeated_pressure` | `save_scoped_permanent_unless_player_reenables` | **Suite 3 / DEC-008 全局零施压哨兵**；在任意同伴拒绝或退回挚友时按单角色存档隔离激活（`pair_private`、`no_guilt_enforcement: true`），硬拦截一切后续浪漫再追问与刷礼绕过，直至玩家本人自愿重新开口 |
| **艾莉娅** | `rom.boundary.aria_friendship_boundary` | `romance_declined` | `save_scoped_permanent_unless_player_reenables` | **Wave 2 Ch.8 对齐**；同步置 `rom.boundary.no_pressure`，永久停止浪漫试探，直通完整挚友线 |
| **艾莉娅** | `rom.boundary.aria_touch_consent` | `physical_touch_consent` | `save_scoped_until_mutual_revisit` | 记录肢体接触偏好（牵手/靠肩/只并肩不碰触），未同意前绝不越界 |
| **艾莉娅** | `rom.boundary.aria_relationship_agreement` | `exclusivity_agreement` | `save_scoped_until_mutual_revisit` | 记录双方商定的关系形式（专一 / 开放 / 慢节奏），零吃醋预设 |
| **艾莉娅** | `rom.boundary.aria_pace_slowdown` | `pace_slowdown` | `save_scoped_until_mutual_revisit` | 同伴或玩家要求放慢节奏（含同伴礼貌拒绝过早或刷礼推进） |
| **艾莉娅** | `rom.boundary.aria_romance_disabled` | `romance_globally_disabled` | `save_scoped_permanent_unless_player_reenables` | 中途关闭 `romance_enabled` 时写入，零惩罚切回 `lifelong_friend` |
| **艾莉娅** | `rom.boundary.aria_post_breakup_space` | `post_breakup_space` | `save_scoped_until_mutual_revisit` | 分手后保护呼吸空间与冷静期，避免尴尬期强行贴近 |
| **艾姆柏** | `rom.boundary.ember_friendship_pace` | `romance_declined` | `save_scoped_permanent_unless_player_reenables` | **Wave 2 Ch.8 对齐**；同步置 `rom.boundary.no_pressure`，爽快归入完整挚友线 |
| **艾姆柏** | `rom.boundary.ember_touch_consent` | `physical_touch_consent` | `save_scoped_until_mutual_revisit` | 炉火边半寸空隙确认，充分尊重不触碰或仅轻碰选项 |
| **艾姆柏** | `rom.boundary.ember_relationship_agreement` | `exclusivity_agreement` | `save_scoped_until_mutual_revisit` | 敞亮平等的成年人关系约定，明确兼容透明开放联结 |
| **艾姆柏** | `rom.boundary.ember_pace_slowdown` | `pace_slowdown` | `save_scoped_until_mutual_revisit` | 急刹车/反刷礼冷静边界，防止冲动试探 |
| **艾姆柏** | `rom.boundary.ember_romance_disabled` | `romance_globally_disabled` | `save_scoped_permanent_unless_player_reenables` | 中途关闭浪漫开关，保住全部工坊记忆与同队资格 |
| **艾姆柏** | `rom.boundary.ember_post_breakup_space` | `post_breakup_space` | `save_scoped_until_mutual_revisit` | 体面分手后的工坊共事呼吸空间 |
| **莉拉** | `rom.boundary.lyra_friendship_kept` | `romance_declined` | `save_scoped_permanent_unless_player_reenables` | **Wave 2 Ch.6 对齐**；同步置 `rom.boundary.no_pressure`，永不再借试探打扰 |
| **莉拉** | `rom.boundary.lyra_touch_consent` | `physical_touch_consent` | `save_scoped_until_mutual_revisit` | “不再靠猜，直接发问”的肢体温度与分寸确认 |
| **莉拉** | `rom.boundary.lyra_relationship_agreement` | `exclusivity_agreement` | `save_scoped_until_mutual_revisit` | 不用旧账本盖章的活人契约（专一 / 开放 / 慢行 / 挚友） |
| **莉拉** | `rom.boundary.lyra_pace_slowdown` | `pace_slowdown` | `save_scoped_until_mutual_revisit` | 创伤脆弱期或未建立日常信任时的清醒婉拒与减速边界 |
| **莉拉** | `rom.boundary.lyra_romance_disabled` | `romance_globally_disabled` | `save_scoped_permanent_unless_player_reenables` | 中途关闭浪漫开关，平和回归最舒适的留白挚友席位 |
| **莉拉** | `rom.boundary.lyra_post_breakup_space` | `post_breakup_space` | `save_scoped_until_mutual_revisit` | 分开后保留茶桌半尺礼貌的沉淀期 |

### 2. 反交易化铁律证明（为什么“循环刷礼物”永远买不到爱）

很多沙盒游戏把角色恋爱做成“每天送 20 块烤土豆/宝石 -> 好感满 100 -> 自动求婚”的自动售货机。本设计通过**四重硬锁**彻底根除交易化恋爱：

1. **递减与冷却硬上限（对齐 `@relationship-designer` `rel.rule.gift_diminishing_returns` & `rel.rule.daily_axis_cap_and_diversity`）**
   - 任何单日礼物最多产生 2 次微小正面波动（例如 `+2`、再 `+1`），第 3 次起归零（`+0`），并受 `cooldown_seconds >= 3600` 约束；
   - 连续单调刷礼物**永远无法把 `affection` 推过单日多样性上限**，更无法单独推动 `trust`、`respect` 或 `safety` 达标。
2. **真实共历硬门控（`flag.rom.<c>.evidence_bond_earned`）**
   - 三条 `rom.route.*` 的 `friendship_only -> uncertain_signal` 与 `uncertain_signal -> mutual_interest` 守卫谓词**均强制要求 `flag.rom.<c>.evidence_bond_earned == true`**；
   - 该标志**绝对不由任何赠礼行为写入**，只能通过真实共同经历（例如完成个人主线 Ch.4 碰撞后的真诚修复、一起经历并肩涉险或诚实尊重对方的拒绝与休整节奏）在 `save_observed` 层确定性点亮。
3. **同伴主动拒绝交易式推进（`rom.scene.<c>.companion_refuses_advance`）**
   - 若玩家试图在缺乏真实信任或刚连续塞入大量物品后强行推进浪漫（`flag.rel.<c>.gift_spam_detected == true` 或 `trust < 55` / `flag.rom.<c>.evidence_bond_earned == false`），同伴会直接而体面地拒绝——既不辱骂玩家，也不吃“礼多必从”那一套，明确把话讲在明处并激活 `pace_slowdown` 边界。
4. **边界记忆免疫礼物攻势（`rom.scene.<c>.boundary_memory_check`）**
   - 一旦 `rom.boundary.no_pressure` 或对应 `romance_declined` 边界激活，无论玩家此后赠送多少稀有物品，系统都**绝不解除边界或重新解锁浪漫试探**；同伴会以纯粹挚友的口吻收下普通日用分享（或笑着退回过于贵重的物品），彻底终结“靠送礼磨到她答应”的骚扰模式。

### 3. 成年人关系协议矩阵（`relationship_agreement`）

进入 `mutual_interest` 或 `committed_romance` 后，每位同伴都会与玩家进行一次平等、不设预设的成年人关系协商，提供四个地位完全平等的选项（日后随时可再次温和重商，零违约惩罚）：

| 协议选项 | 写入标志 | 核心含义与多人组队行为 |
|---|---|---|
| **双向一对一专一伴侣** | `flag.rom.<c>.agreement_monogamous: true` | 双方共同选择彼此唯一；仅影响二人私下约定，若玩家日后心意变化可坦诚沟通重商或和平分手，绝无强制锁定。 |
| **透明知情同意的开放式伴侣** | `flag.rom.<c>.agreement_open_bond: true` | 双方清楚彼此享有同时珍视多位成年同伴的自由（只要对所有相关成年人诚实透明、各自自愿）；**零吃醋脚本、零修罗场扣分**，每人关系各自独立生长。 |
| **慢节奏暂不贴标签的亲密** | `flag.rom.<c>.agreement_slow_unlabeled: true` | 承认彼此心意，但不急于定死名分或未来承诺，按每天舒服的步子走。 |
| **随时可退回长久挚友** | 转入 `refused_enduring_friendship` + 友谊边界 | 哪怕已聊到协议阶段，只要觉得“还是当挚友更舒展”，立刻和平落回完整挚友线，零失落惩罚。 |

### 4. 中途干净关闭浪漫、隐私墙与阵亡静默协同

- **中途关闭浪漫（`midrun_romance_disable`）**：无论玩家处于 `friendship_only`、`uncertain_signal`、`mutual_interest`、`committed_romance`、`refused_enduring_friendship`、`separated`、`awkward_reunion` 还是 `reconciled_romance`（全部 8 个非关闭态均已注册直通迁移），将存档设置 `romance_enabled` 切换为 `false` 后，本地状态机立即以 `consent_basis: "global_toggle_off"` 迁入 `disabled_by_player`，同步将关系阶段无损映射为 `lifelong_friend`（原 `committed_partner`）或 `trusted_confidant`（原 `mutual_interest`），并播放一段短而温暖、零愧疚的离线过渡场景。所有个人任务、世界主线、纪念物、队伍栏位与营地日常 **100% 完好无损**。
- **与 `@party-designer` 的隐私防线**：所有浪漫场景（除 `friendship_payoff` 使用 `party_present` 外，共计 33 场 `pair_private` 场景）均强制声明 `witness_scope: {scope: "pair_private", allowed_knowers: ["player", "char.<x>"], excluded_companions: [<另两位>], shareable_in_group_banter: false, requires_explicit_disclosure: true}`，并在 `state_predicates` 中硬性要求 `any(all(party_contains(<另两位>, false)), flag.party.private_walk_active == true)` 独处隔离条件。若营地有其他同伴在场，`party.rule.privacy_opt_in_private_exchange` 会自然安排其余同伴在 8–12 格外忙各自的手头活并点亮 `flag.party.private_walk_active`，既不偷听也不吃醋；除非玩家明确点亮 `flag.rom.<x>.disclosed_to_party: true`，`party.rule.privacy_shared_context_filter` 在构建多人批处理对话前会彻底剔除全部 `pair_private` 记录。
- **与 `@mortality-designer` 的阵亡防线**：一旦 `flag.mort.<c>.permanently_dead == true`，该同伴全部 `rom.scene.*` 永久锁定不可触发（零死后新台词），其生前 `pair_private` 告白、肢体约定与关系协议**永不通过纪念碑、遗物日记或幸存同伴的猜测泄露**（严格同步莉拉 `strict_no_posthumous_leak`），且玩家在任何友谊或伴侣状态下均享有 100% 无愧疚拒绝哀悼仪式的权利（`flag.mort.<c>.ritual_opted_out` 零惩罚）。

---

## 四、艾莉娅（Aria · `char.aria`）浪漫与完整挚友弧光剧本（12 场正片）

- **路由 ID**：`rom.route.aria`
- **情感内核**：艾莉娅在个人主线中最大的功课，是把“在乎一个人就想替对方把险路折起来藏好”的控制惯性，蜕变成“把真图摊平、把决定权交还给彼此，再安心走在你身旁”的成年信任。
  - **浪漫线质地**：克制、笃定、略带冷面自嘲；她的动心藏在“不再拿协会章程当挡箭牌”、“肯把自己的不安直白说出口”、“在罗盘内盖和地图空白格里留出你的位置”，以及绝不以爱为名替你划安全线。
  - **完整挚友线质地**：过命共绘搭档——毫不端架子、冷幽默互怼、并肩量世、互相给磨损的皮护腕缝线；即使关闭浪漫，同样是她生命里最厚实、最完整的一页（衔接 `quest.aria.ch08_ending_friendship`）。
- **核心道具与生活细节**：`prop.aria_field_map`、`prop.aria_brass_compass`、`prop.aria_map_satchel`、`prop.camp_lantern`、扁锡盒（干艾草叶与炒南瓜籽）、大麦根茎炖肉、烤大麦饼与山坡甜浆果、袖口轻捏的默契暗号。

---

### 4.1 隐约试探 · 多留的那一格空坐标（`rom.scene.aria.uncertain_signal` · `pair_private`）

- **触发条件**：`romance_enabled == true`、`alive(char.aria)`、`trust >= 55, respect >= 50, safety >= 50, affection >= 45, frustration <= 20`、`flag.rom.aria.evidence_bond_earned == true`、无拒绝/减速边界。
- **地点与道具**：雨停后的营地木桌；`prop.aria_field_map`、`prop.camp_lantern`、炭笔、扁锡茶盒。

> 傍晚的雨刚歇，防风提灯在木桌角落亮得安稳。艾莉娅刚把玩家磨起毛边的护腕缝好最后一针，剪断粗麻线，顺手把野外测绘图摊平，准备把今天新走过的一段河岸记上去。她的炭笔在地图背面角落的“渡口麦饼好店”旁顿了一拍，多勾出一个极小的空心坐标方框，又自己盯着那方框愣了两秒，耳尖极淡地泛起一点温热，随即干咳一声把炭笔别回挎包皮环。
>
> **艾莉娅**：刚才落笔走神了，在图背多划了个空框……别误会，不是漏记了哪处矿洞。
>
> 她把右肩前的栗棕麻花辫往后拨开，抬眼正视你，没拿一贯的协会外勤章程打圆场，语气温和却比平时慢了半拍。
>
> **艾莉娅**：以前我画图只算干粮、脚程和避雨棚。最近翻图背的时候才发现，我老是在记“这片坡风景好，下次可以带你来看”或者“这家麦饼焦脆，你大概爱吃”。我拿不准这算咱们走得太熟，还是我这边动了点不止于搭档的心思——先画条虚线摆在这儿，你完全不用现在给答复。
>
> - **【选项 A · 回应试探：我也在意你，找个安静的时候认真谈谈】**（`acknowledge_warm_interest` -> 推向 `uncertain_signal` 准备进入 `mutual_confession`）
>   **艾莉娅**：呼……行，那条虚线我就先不擦了。这会儿锅里大麦汤刚好开了，不急着把话说满，等咱俩哪晚都不赶路、手头也清静的时候，再把这张图摊开好好聊。
> - **【选项 B · 坦然慢一点：现在还拿不准，先按现在这样走着】**（`stay_unhurried_uncertain` -> 保持 `uncertain_signal`，无压力）
>   **艾莉娅**：拿不准就拿不准，这比硬给个客套答复实在多了。走一步看一步本来就是咱俩的老规矩——来，趁热盛碗汤，刚削的土豆炖得正好。
> - **【选项 C · 温和划界：我很看重你，但我想一直做纯挚友搭档】**（`clarify_pure_friendship_now` -> 直接转入 `refused_enduring_friendship` + 激活 `aria_friendship_boundary` & `no_pressure`）
>   **艾莉娅**：谢谢你把话说得这么直白，没让我自己瞎猜。那条线我立刻画清，往后绝不越界试探——能做一辈子放心把后背交出去的测绘搭档，对我来说一点也不轻。来，炒南瓜籽推给你一半，明天还按原计划走。

---

### 4.2 双向心意确认 · 挪开罗盘后的实线（`rom.scene.aria.mutual_confession` · `pair_private`）

- **触发条件**：`romance_enabled == true`、`romance_state_is(uncertain_signal)`、`trust >= 58, affection >= 55, safety >= 52, respect >= 50, frustration <= 25`、无拒绝边界。
- **地点与道具**：星夜安静的营地高坡木凳（其余同伴若在营地则自然位于 10 格外各自忙碌）；`prop.aria_brass_compass`、`prop.camp_lantern`、两只热艾草茶杯。

> 营火退成暖红的炭火，提灯调低半寸。艾莉娅从口袋摸出那枚黄铜野外罗盘，没有压住任何纸页，只是干干净净摆在两人中间的木凳上。
>
> **艾莉娅**：之前在图背画了那条虚线，今天我想老老实实把它说清楚。我从十五岁起就怕把心放在谁身上，怕一在乎就忍不住替对方算退路、藏险路，最后把两个人都憋在纸面上。
>
> 她端起温热的铁杯抿了一口，目光清澈而坦荡，没有半点催促或孤注一掷的紧绷。
>
> **艾莉娅**：可跟你一起走了这么多趟，我发现我喜欢你的方式没那么吓人——我还是会操心你带没带够火把、雨天靴子湿没湿，但我不再想把你圈在我划的安全线里。我是真的想以恋人的身份走在你旁边。不过协会第三律同样算数：画图不替人走路。你怎么想，照直说就行。
>
> - **【选项 A · 双向确认：我也喜欢你，愿意和你以恋人身份并肩】**（`confirm_mutual_interest` -> `mutual_interest` + `rel_stage: mutual_interest`，`consent_basis: "mutual_choice"`）
>   **艾莉娅**：听见你亲口应下这一句，我这心里居然比头一回拿到校准绘师印章还踏实。那好，先不急着把后半辈子一口气写满——咱们先从把步调、界限和想一起去的下一个渡口聊明白开始。
> - **【选项 B · 喜欢但想慢一点：我也对你有心意，但希望步子放慢些】**（`confirm_slow_pace` -> `mutual_interest` + `aria_pace_slowdown` 温和控速）
>   **艾莉娅**：慢一点正合我意。慢走才能看清脚底下每一块石头，感情也一样。随时觉得快了就捏一下我袖口，或者直接喊停，我绝不催。
> - **【选项 C · 婉拒恋爱、保留挚友：你对我很重要，但我不想往恋爱方向走】**（`decline_keep_friendship` -> `refused_enduring_friendship` + 激活 `aria_friendship_boundary` & `no_pressure`）
>   **艾莉娅**：明白了。真心的，谢谢你没有因为怕我难过而勉强答应。那扇门我亲自扣实，以后绝不再提、也不让你别扭。把茶喝完吧，明天该画图画图、该赶路赶路，咱俩的交情一点没少。

---

### 4.3 玩家婉拒同伴 · 划清实线，照旧托背（`rom.scene.aria.player_refuses_advance` · `pair_private`）

- **触发条件**：玩家在任一试探/表白窗口主动拒绝艾莉娅的浪漫心意。
- **核心保证**：`no_repeated_pressure: true`，同步写入 `rom.boundary.aria_friendship_boundary` 与 `rom.boundary.no_pressure`，零惩罚、零愧疚、直通完整挚友线。

> 提灯光晕稳稳铺在桌面。听完你明确划清友谊界限的话，艾莉娅安静了不到两秒，眉间没有积起委屈或冷意，反而极自然地呼出一口气，嘴角扬起那种她平时面对实话时才有的干脆笑意。
>
> **艾莉娅**：好，我听清了。说实话，我最怕的不是被拒绝，是对方顾着情面含糊着应承，弄得以后连一块烤麦饼都吃不踏实。你肯直接把实线画明白，说明你真把我当讲理的成年人看。
>
> 她拿起炭笔，把刚才图背那个小小的空心方框干净利落地改成了一枚对称的双人宿营符号，随后盖回笔帽。
>
> **艾莉娅**：这条线我记进脑子里了，以后绝不会借着玩笑或者雨夜气氛再去试探你。咱俩就安安心心做一辈子最过硬的测绘挚友——而且先说好，该替你留的炒南瓜籽和渡口热麦饼，一份都不会克扣。
>
> - **【选项 A · 笑着碰杯：谢谢你这么坦荡，敬咱俩一辈子的好搭档】**（`affirm_warm_friendship`）
>   **艾莉娅**：敬好搭档。行了，夜深风凉，早点歇着——明早你想去修房子还是接着探北坡，喊我一声就行。
> - **【选项 B · 安静坐一会儿：什么也不多说，一起把热茶喝完】**（`quiet_companionable_tea`）
>   **艾莉娅**：嗯，不说了。茶正好温着。

---

### 4.4 同伴礼貌拒绝玩家 · 罗盘还没校稳，别急着画实线（`rom.scene.aria.companion_refuses_advance` · `pair_private`）

- **触发条件**：玩家在 `trust < 55` / `flag.rom.aria.evidence_bond_earned == false` / `flag.rel.aria.gift_spam_detected == true` / 或刚经历重大沉重变故疲惫不堪时，贸然向艾莉娅表白或靠频繁塞礼物催促恋爱关系。
- **核心保证**：展现成年人同伴的独立边界感与反交易化立场——清晰拒绝、不羞辱玩家、不惩罚任务与同行，激活 `rom.boundary.aria_pace_slowdown`。

> 艾莉娅把你刚递到桌上的又一束野花和几块贵重矿石轻轻推回木桌中央，没板着脸，也没有装作没听懂你的意思，只是认真把双手交叉放平在膝上。
>
> **艾莉娅**：先停一步，话我得直着跟你说清楚。今天这一回，我不能答应。
>
> 她的语气稳当、诚恳，没有高高在上的说教，只像外勤测绘员如实报出读数一样坦白。
>
> **艾莉娅**：如果是一直往我包里塞好东西想把关系推快，那真走不通——我挺领你的情，可心意不是拿矿石和烤饼攒出来的账目。咱们一起踩过的路、吵过又谈妥的架，都还没把彼此真正摸透；或者眼下我脑子里刚装满沉重事，根本分不出清醒的心思来答应一段认真关系。我要是糊里糊涂点头，既对不起你，也对不起我自己。
>
> - **【选项 A · 尊重她的边界：你说得对，是我急了，我尊重你的节奏】**（`respect_her_boundary` -> `friendship_only` + `aria_pace_slowdown` + `respect +3`, `safety +3`）
>   **艾莉娅**：谢你没觉得我扫兴，也没怪我话太直。东西你收回去留着打装备，你要真想请客，下回路过渡口分我半块热麦饼就行。咱们慢慢走，不急这一时。
> - **【选项 B · 承认只是想表达关心：好，那咱们先踏实做好搭档】**（`step_back_as_partner` -> `friendship_only` + `aria_pace_slowdown`）
>   **艾莉娅**：嗯，你那份热心我收到了。先一块把眼前这些路走实，别的以后真到火候了再说也不迟。

---

### 4.5 肢体接触同意确认 · 袖口与掌心的分寸（`rom.scene.aria.consent_touch` · `pair_private`）

- **触发条件**：`romance_state_is` 为 `mutual_interest` / `committed_romance` / `reconciled_romance` 且 `romance_enabled == true`。
- **地点与道具**：暮色微凉的营地石阶；`prop.camp_lantern`、余温尚存的木柴火堆。

> 山谷起了一阵晚风，吹得海军蓝斗篷下摆微微翻动。艾莉娅刚把烤热的艾草茶杯放下，手背被晚风吹得微凉。她侧过头看你，眼神柔和却保持着一贯的清澈直白，把手放在两人之间石阶的空处，没有未经询问就覆过来。
>
> **艾莉娅**：刚收完营地手背吹得有点凉。我在想——这会儿我想牵一下你的手，或者靠着你肩膀坐几分钟。不过先问你一声，你现在觉得这样自在吗？要是不太习惯靠这么近，咱们隔半寸烤火我也一样舒坦。
>
> - **【选项 A · 欣然同意：伸手握住她的手，让她靠过来】**（`consent_hold_hands_and_lean` -> 激活 `aria_touch_consent` 舒适牵手标记）
>   **艾莉娅**：你掌心真暖和。……说出来有点好笑，以前走夜路我老攥紧罗盘壮胆，现在握着你的手，反倒觉得不用一直绷着肩膀了。要是待会儿我靠沉了，拍我一下就行。
> - **【选项 B · 轻柔折中：先只握一会儿手，或者就肩膀轻轻挨着就好】**（`consent_light_contact_only` -> 激活 `aria_touch_consent` 轻量接触偏好）
>   **艾莉娅**：好，就这么轻轻搭一会儿手背。这样刚好，风吹不透，也不会觉得拘束。
> - **【选项 C · 今晚想留点身体距离：我想和你坐在一起，但今晚先不碰触】**（`decline_touch_keep_closeness` -> 激活 `aria_touch_consent` 暂不碰触偏好，零尴尬）
>   **艾莉娅**：没问题，那我把火堆再拨旺一点，咱俩隔半尺并排看会儿火星。随时想怎么来你直说，我最喜欢咱俩这种不用硬撑客套的自在。

---

### 4.6 成年人关系协议 · 空白页上的活人约定（`rom.scene.aria.relationship_agreement` · `pair_private`）

- **触发条件**：`romance_state_is` 为 `mutual_interest` / `committed_romance` / `reconciled_romance` 且 `romance_enabled == true`。
- **核心保证**：零独占预设、零吃醋假设；明确兼容专一、透明知情同意的开放多伴侣、慢节奏不贴标签与退回挚友。

> 提灯底下，艾莉娅翻开地图挎包里的一页干净附纸，笑着先摆了摆手。
>
> **艾莉娅**：别紧张，我不是拿协会公文来逼你签卖身契。只是两个成年人既然决定认真处下去，有些规矩摆在桌面上聊透，比日后闷在肚子里瞎猜强一百倍。
>
> 她收起笑意，神情温和而平等，目光安稳落在你脸上。
>
> **艾莉娅**：我从不默认一段感情只有一种画法。有的人喜欢一对一专心守着彼此，有的人心里敞亮、愿意在大家都知情同意的前提下也珍视别的人，也有人只想按当下舒服的步子慢慢走、不急着贴名分。我只认两条底线：第一，对我诚实，不瞒不骗；第二，随时可以改主意重谈。你想把咱们这一页画成什么样？
>
> - **【选项 A · 双向专一伴侣：我希望我们是一对一的专属伴侣】**（`agree_monogamous` -> `flag.rom.aria.agreement_monogamous: true` + `aria_relationship_agreement`）
>   **艾莉娅**：好，我也是这么想的。既然咱俩都认准这一条线，那我就稳稳守着这格坐标；哪天任何一方心里有了变化，咱们依然照直坐下来谈，绝不拖着互相糊弄。
> - **【选项 B · 透明开放联结：我希望保持诚实透明、双方同意的开放式伴侣关系】**（`agree_open_bond` -> `flag.rom.aria.agreement_open_bond: true` + `aria_relationship_agreement`，零吃醋）
>   **艾莉娅**：行，谢谢你大方直说。只要所有相关的人都知情、都自愿，你对我不遮不掩，我绝不会背后酸言酸语或者拿吃醋试探你。对我来说，你留在身边的每一刻是真心愿意留下的，比把你锁在圈里踏实得多。
> - **【选项 C · 慢节奏暂不贴标签：先不急着定死形式，按舒服的步调慢慢走】**（`agree_slow_unlabeled` -> `flag.rom.aria.agreement_slow_unlabeled: true` + `aria_relationship_agreement`）
>   **艾莉娅**：挺好，先画虚线，不强迫自己今天就定终稿。什么时候你想坐下来重新商量，这页纸随时翻开。
> - **【选项 D · 聊完发觉更适合做挚友：坦白说，我还是更自在和你做一辈子挚友】**（`pivot_to_enduring_friendship` -> `refused_enduring_friendship` + `aria_friendship_boundary` & `no_pressure`）
>   **艾莉娅**：这正是坐下来把话聊透的好处。一点都不晚，也没什么好尴尬的——咱俩把这页折好，往后照样是最铁的搭档，谁也不欠谁半分愧疚。

---

### 4.7 体面分手 · 把线画回两条平行路（`rom.scene.aria.breakup_separation` · `pair_private`）

- **触发条件**：`romance_state_is` 为 `committed_romance` / `reconciled_romance` / `mutual_interest`，由玩家主动提出结束恋爱，或双方因步调不合平等决定分开。
- **核心保证**：绝不中断世界/个人任务，绝不收回奖励，绝不强行离队；激活 `aria_post_breakup_space`。

> 营火只剩几缕微弱蓝焰。听完你认真提出想结束这段恋爱关系，艾莉娅低头看了一会儿手里摩挲着的黄铜罗盘，沉默了足足四五秒，没有打断你，也没有红着眼反问“是不是我哪里做得不够好”。
>
> **艾莉娅**：……呼。说一点都不难过那是假话，我没那么铁石心肠。但你能当着我的面认认真真把这句话说出来，而不是慢慢冷着我、等我自己知趣退开，我还是打心底敬重你。
>
> 她把罗盘合上放回口袋，抬头看你时眼眶略微泛酸，脊背却依然挺得笔直而体面。
>
> **艾莉娅**：感情走到岔路口，强拉着往前走只会把两人都磨坏。咱们这就把恋人这一页合上。先给你吃颗定心丸：咱俩手里正在查的图、答应过的渡口和协会公事，一样都不耽误；我不会一走了之，也不会拿冷脸摔给你看。这几天你要是想让我先回营地歇着留点清静，或者照常一起赶路但少聊私事，全按你舒服的来。
>
> - **【选项 A · 保持同行但给彼此一段冷静空间】**（`separate_keep_traveling_space` -> `separated` + `aria_post_breakup_space`）
>   **艾莉娅**：好。明早照常按外勤搭档的步子走，先各自缓一阵子。早点休息吧。
> - **【选项 B · 暂时先在营地各自喘口气，过些天再一起跑图】**（`separate_camp_breather` -> `separated` + `aria_post_breakup_space`，不离队不删档）
>   **艾莉娅**：正合我意，我也需要两三天自己晒晒艾草、理理杂图。营地东角火堆边随时能找着我，回头见。

---

### 4.8 尴尬重逢 · 分路后的第一杯热艾草茶（`rom.scene.aria.awkward_reunion` · `pair_private`）

- **触发条件**：`romance_enabled == true`、`romance_state_is(separated)`、满足独处隔离（`party_contains(<另两位>, false)` 或 `flag.party.private_walk_active == true`）且经过冷静冷却后，在营地避雨棚或旅途驿站重新坐到同一张桌前。
- **质感要求**：真实的人味儿——有一点小心翼翼、有一点习惯性动作卡壳，没有刻薄也没有立刻失忆装没事。

> 下着小雨的傍晚，你在避雨棚木桌旁坐下时，艾莉娅正好端着铁壶过来倒茶。她下意识先伸手把扁锡盒往你手边推了两寸，推到一半指节微微一僵，像是忽然想起现在的分寸，轻咳一声把盒子稳稳停在桌子正中。
>
> **艾莉娅**：……咳。习惯了，顺手推过头了点。这几天没淋着雨吧？
>
> 空气里浮着一点不算难受、却实实在在能摸着的拘谨。艾莉娅自己也察觉到了，端起铁杯抿了一口，忍不住露出一丝极淡的自嘲干笑。
>
> **艾莉娅**：行了，我也别端着一副“刚认识三天的协会同僚”架子演戏了，演得我脖子都酸。刚分开那会儿再碰面，确实有点不知道手脚该往哪儿放。你不用为了照顾我硬找话聊——咱们照实待着就行。
>
> - **【选项 A · 坦诚笑开：确实有点别扭，但挺高兴还能一起喝杯热茶】**（`acknowledge_awkwardness_warmly` -> 保持 `awkward_reunion`，解除僵硬，后续可开放友谊定调或双向重谈）
>   **艾莉娅**：听你这么说我肩膀一下就松了。把话说开就不那么僵了——来吧，南瓜籽今天炒得火候刚好，不咸不苦。
> - **【选项 B · 趁现在说清：我希望咱们彻底安稳退回纯挚友，不再纠结过去】**（`settle_into_steady_friendship` -> `refused_enduring_friendship` + `aria_friendship_boundary` & `no_pressure`）
>   **艾莉娅**：挺好，心里落了地，以后碰面连这点别扭也不用留了。以后就是实打实的老朋友，不再绕弯子。
> - **【选项 C · 诚实表达：我还需要多一点时间消化，先保持普通队友距离】**（`need_more_space` -> 保持 `separated` + 延续 `aria_post_breakup_space`）
>   **艾莉娅**：明白，完全不急。你慢慢来，手头路况图我放桌角了，需要的时候自取。

---

### 4.9 可选双向和解 · 重描一页不假装没折过的图（`rom.scene.aria.mutual_reconciliation` · `pair_private`）

- **触发条件**：`romance_enabled == true`、`romance_state_is(awkward_reunion)` 或 `separated`、冷静期已过、`trust >= 60, respect >= 55, safety >= 55, frustration <= 25`。
- **核心保证**：**必须双方明示同意**（`requires_mutual_consent: true`，`consent_basis: "mutual_choice"`）；绝不假装从没分手过，必须正视上次卡壳的真实原因。

> 晴朗的黄昏，艾莉娅把两张地图并排铺在营地石桌上——一张留着旧折痕，另一张是干净补页。她没有急着开口，先给你倒了半杯温艾草茶。
>
> **艾莉娅**：分开这段日子，我没闲着，也没装作什么都没发生过。我把咱们上次之所以走岔的地方反复想明白了——有时候我一紧张就又缩回自己壳里，既怕太粘又怕失去分寸。这些天跟你重新并肩走回正轨，我发现我心里对你的那份认真其实一直都在，只是比以前清醒多了。
>
> 她抬眼看你，态度沉静平等，没有任何情绪施压。
>
> **艾莉娅**：但我绝不单方面替咱们拍板。和好得两个人心里都真愿意、也都看清了彼此的新界限才算数。如果你觉得我们现在这样当好朋友已经最好，我真心认；如果你也愿意把那道旧折痕留着当提醒，重新试着以恋人身份走下去——我想听你亲口告诉我。
>
> - **【选项 A · 双向同意复合：我也认真想过了，我们带着更清楚的边界重新开始】**（`mutual_reconcile_romance` -> `reconciled_romance` + `rel_stage: committed_partner`，`consent_basis: "mutual_choice"`，清除 `aria_post_breakup_space`）
>   **艾莉娅**：好。这回咱们不假装旧折痕不存在，反而拿它当比例尺——以后谁觉得喘不过气、或者哪条边界需要改，当天晚上就在提灯底下直说。欢迎回来，搭档……也欢迎回到我旁边。
> - **【选项 B · 选择长久挚友：我很珍惜这份坦诚，但我们做挚友会更长久】**（`choose_enduring_friendship_instead` -> `refused_enduring_friendship` + `aria_friendship_boundary` & `no_pressure`）
>   **艾莉娅**：嗯，这同样是一个极好的答案。能把一段分开的关系修成一辈子不别扭的挚友，本来就挺了不起的。那这页图咱们就按老搭档的落款签好，以后照旧一起看山看水。

---

### 4.10 中途干净关闭浪漫 · 热汤留着，坐标改回老搭档（`rom.scene.aria.midrun_romance_disable` · `pair_private`）

- **触发条件**：存档中途玩家将 `romance_enabled` 切换为 `false`（先前处于任意浪漫/试探态）。
- **核心保证**：零愧疚、零掉好感、零任务/奖励/同队损失；`consent_basis: "global_toggle_off"` -> `disabled_by_player` + `rel_stage: lifelong_friend`（若此前为 `committed_partner`）或 `trusted_confidant`。

> 营火边，艾莉娅把刚炖好的大麦根茎汤盛出两碗，把更大那碗推到你手边，神情自然笃定，没有一丝失落、冷淡或试探性的叹气。
>
> **艾莉娅**：把浪漫那条线收起来，专注跑图和过日子？完全没问题，我一点都不觉得遗憾。其实说到底，咱俩一起踩过的河滩、熬过的雨夜、还有你拦住我别乱改图的那回，本来就不靠“恋人”这个称呼才算数。
>
> 她敲了敲桌上那枚黄铜罗盘，眼角带出熟悉而干爽的笑意。
>
> **艾莉娅**：那以后我就安安心心站回你最靠谱的测绘挚友席位。手头所有任务、约定和给你的备用罗盘照旧算数，队伍里也永远留着我的靴子印——喝汤吧，土豆炖透了。
>
> - **【选项 A · 安心应下：谢谢你，能这样自在同行真好】**（`confirm_disable_cleanly` -> `disabled_by_player` + `aria_romance_disabled`）
>   **艾莉娅**：本来就该自在。走吧，明早你想去哪块地层，我随时拎包跟上。
> - **【选项 B · 静静碰杯吃饭】**（`silent_warm_meal` -> `disabled_by_player` + `aria_romance_disabled`）
>   **艾莉娅**：慢点吃，锅里还有半勺热汤温着。

---

### 4.11 持久边界记忆与反刷礼校验 · 炒南瓜籽永远算朋友请客（`rom.scene.aria.boundary_memory_check` · `pair_private`）

- **触发条件**：已激活 `aria_friendship_boundary` / `no_pressure` / `aria_pace_slowdown` 后，玩家再次赠送贵重物品或尝试重启浪漫试探。
- **核心保证**：证明边界记忆持久生效且完全免疫“送礼循环攻势”。

> 你递来一件精挑细选的稀有物件，并顺带试探着问起先前划下的那道界限。艾莉娅先把物件接过来端详了一眼，随即笑眯眯地把贵重的那部分轻轻放回你背包沿，只留下一小把顺路采的干艾草叶。
>
> **艾莉娅**：这料子留着你自己锻护甲更划算，别往我挎包里硬塞。咱们早就白纸黑字说清过——我是认真的，那条友谊线我记得清清楚楚，既不会因为你多送几块好矿石就反悔，也不会借着收礼去试探你。
>
> 她晃了晃手里那把带着清苦草香的艾草叶，神态自然得像任何普通傍晚。
>
> **艾莉娅**：干艾草我倒真不客气收下了，今晚正好煮壶新茶分你一半。朋友之间的礼尚往来就该这么轻松——要是哪天你真是自己深思熟虑想重新聊关系的事，你可以直接通过正式长谈告诉我；在这之前，我绝不越半步。
>
> - **【选项 A · 坦然接受：好，是我顺手想分享，咱们喝茶吧】**（`keep_boundary_drink_tea` -> 保持边界不变，零施压）
>   **艾莉娅**：这才对味儿。水刚滚，先剥两颗南瓜籽垫垫。
> - **【选项 B · 玩家主动撤回旧边界：我其实认真考虑过，想撤回之前的限制重新认识彼此的可能】**（`player_voluntarily_reopens_dialogue`，**仅在 `romance_enabled == true` 且玩家显式选择时可用** -> 清除 `aria_friendship_boundary` & `no_pressure`，退回中性 `friendship_only`，绝不跳过步骤直跳恋爱！）
>   **艾莉娅**：你既然是自己认真想通了主动开口，那我尊重你的变化。不过先说好，咱们也不跳步——从最普通的重新相处开始，合拍就慢慢往下走，不合适随时再喊停。

---

### 4.12 完整挚友高光 · 雨夜双灯与《渡口麦饼秘籍》（`rom.scene.aria.friendship_payoff` · `party_present`）

- **触发条件**：`rel_stage_is(lifelong_friend)` 或 `trust >= 78, respect >= 74, safety >= 72`；**100% 独立于 `romance_enabled`**（关闭浪漫、从未试探或拒绝浪漫均可完整触发），与 `quest.aria.ch08_ending_friendship` 形成完整的日常情感闭环。
- **地点与道具**：暴雨夜的营地避雨棚；`prop.aria_field_map`、`prop.aria_map_satchel`、`prop.camp_lantern`、一册用防水蜡布缝好的《东境避雨棚与渡口好麦饼私录》。

> 外头暴雨像倒豆子一样砸在油布棚顶，棚里两盏防风提灯并排亮着。艾莉娅没有画正式的星图公图，而是把一本贴满干树叶、画着歪头狼比例尺、边角还沾着一点点油渍的厚实蜡布手记推到你手边。
>
> **艾莉娅**：别翻正经图册了，今晚给你看我压箱底的私货——这是咱俩一路跑下来记满的《避雨棚火石点与渡口麦饼评级表》。从第一页那家加了炒南瓜籽的焦脆大麦饼，到上周咱俩在青苔崖滑了半截靴子顺手起名的《重力请假处》，全在里头。
>
> 她从扁锡盒里抓出一大把刚炒香的南瓜籽堆在手记旁边，靠着木凳长长舒出一口气，眼神明亮而毫无设防。
>
> **艾莉娅**：以前我总觉得，人这一辈子能碰上一张画得严丝合缝的地图就够本了。后来才明白，比好地图更难得的，是一个能陪你淋透雨、敢戳穿你嘴硬、吵完架还能递给你半块热饼的过命朋友。这份私录我抄了两份，这本归你——以后不管是你一个人在新地层开荒，还是咱俩隔着半片山谷各跑各的线，翻开它就知道老搭档就在下一个渡口等你。
>
> - **【选项 A · 在扉页补上一行自己的注脚并画只歪头狼】**（`cosign_friendship_notebook` -> 写入 `party_present` 共享回忆，无额外重复奖励以保等价）
>   **艾莉娅**：哈哈，你这只狼画得比我还敷衍——行，这下谁也分不清是咱俩谁带的坏头了。收好，明早雨停咱们再去探南边那片新谷。
> - **【选项 B · 什么也不多写，并排剥瓜子听完这场大雨】**（`listen_to_rain_as_lifelong_friends`）
>   **艾莉娅**：嗯，最好的晚上本来就不需要讲太多大道理。听雨吧，老搭档。

---

## 五、艾姆柏（Ember · `char.ember`）浪漫与完整挚友弧光剧本（12 场正片）

- **路由 ID**：`rom.route.ember`
- **情感内核**：艾姆柏在个人主线中最大的蜕变，是走出“一个人扛起整座永不停歇的城市、怕停下来靠向谁就显得拖后腿”的逞强惯性，学会把护目镜彻底摘下来听对方说话，把步调的决定权与坦诚放进彼此手里。
  - **浪漫线质地**：坦荡、滚烫却懂得留半寸空隙、绝不拿热情绑架人；她嘴上平时利索干脆，真动心时反而会因为怕太冲动而罕见地词穷慢下半拍，认认真真确认你的步调。
  - **完整挚友线质地**：能互相照应、也敢当面喊停的过命铁搭档——互怼手艺、分滚烫糖炒栗子、看见你右肩酸了就不动声色接过重活、永远在营地留一盏不晃眼的稳焰灯（衔接 `quest.ember.ch08_ending_friendship`）。
- **核心道具与生活细节**：`prop.ember_goggles`、`prop.ember_lantern`、`prop.ember_wrench_kit`、`prop.ember_tool_pouch`、金黄领巾包着的糖炒栗子、清亮哨音的旧铜壶、四拍水车声。

---

### 5.1 隐约试探 · 剥好壳的那半兜热栗子（`rom.scene.ember.uncertain_signal` · `pair_private`）

- **触发条件**：`romance_enabled == true`、`alive(char.ember)`、`trust >= 55, respect >= 50, safety >= 50, affection >= 45, frustration <= 20`、`flag.rom.ember.evidence_bond_earned == true`、无拒绝/减速边界。
- **地点与道具**：炉火刚退红的营地工作台边；`prop.ember_goggles`、`prop.ember_lantern`、金黄领巾、半纸包糖炒栗子。

> 炉火旁，艾姆柏刚把松动的风箱垫片拧稳，坐下来顺手从灰里扒出几颗糖炒栗子。换平时她都是笑着隔半米抛过来让你接，今晚却安安静静坐在矮木墩上，拿金黄领巾垫着烫壳，一颗一颗剥得干干净净，直到油纸上堆起小小一座温热金黄的栗仁山，她才猛地反应过来自己干了什么。她把额前护目镜拉下来半寸又赶紧推回去，鼻梁上那几颗雀斑在暖光里红得挺诚实。
>
> **艾姆柏**：……咳，我这会儿是不是剥得有点太殷勤了？平时我自己吃栗子哪这么讲斯文，全是边吹气边往嘴里塞。
>
> 她把油纸推到你掌边，收起平时插科打诨的快语速，手指轻轻敲了敲暖光提灯的黄铜框，笑得既坦白又带着一点难得的犹豫。
>
> **艾姆柏**：其实我最近老在犯迷糊——以前我看见好零件、新水车才眼睛发亮，可这阵子每次敲完锤子、一抬头看见你蹲在旁边整理箱子，我心里居然比修顺一台老主炉还踏实。我怕自己又是那股急脾气上头把搭档情分看岔了，就先老实摆个信号在这儿。你不用急着接茬，把栗子吃了再说也成。
>
> - **【选项 A · 笑着回应：你没看岔，我其实也对你有不止搭档的心思】**（`respond_warm_signal` -> 推进 `uncertain_signal` 准备 `mutual_confession`）
>   **艾姆柏**：嚯……听你这么说，我耳朵这下真跟刚出炉的红铜管一个温度了。行，今儿咱先不头脑发烫一口气定终身——改天找个不赶工、不吵闹的傍晚，我把护目镜彻底摘了，咱们安安静静把话说实。
> - **【选项 B · 坦白没想清楚：栗子很香，不过感情这事我还需要点时间想想】**（`need_time_to_think` -> 保持 `uncertain_signal`，零压力）
>   **艾姆柏**：那太正常了！修一台小水车还得空载试三遍呢，更何况两个大活人。你想多久都成，趁热吃栗子，凉了就粉了。
> - **【选项 C · 坦荡定调：我特别珍惜你，但我想一直做你的铁搭档和挚友】**（`clarify_lifelong_partner_only` -> `refused_enduring_friendship` + 激活 `ember_friendship_pace` & `no_pressure`）
>   **艾姆柏**：爽快！我就喜欢你说话直来直去。这句话我记实了，往后绝不再拿这类话试探你——当一辈子能互相照应、互相分栗子的铁搭档，对我来说一样够硬气！

---

### 5.2 双向心意确认 · 摘下护目镜后的直球（`rom.scene.ember.mutual_confession` · `pair_private`）

- **触发条件**：`romance_enabled == true`、`romance_state_is(uncertain_signal)`、`trust >= 58, affection >= 55, safety >= 52, respect >= 50, frustration <= 25`、无拒绝边界、满足独处隔离条件。
- **地点与道具**：营地暖砖矮墙外缘（避开他人）；`prop.ember_goggles`（完整摘下放在砖沿）、`prop.ember_lantern`、温润的姜丝炖梨汤。

> 艾姆柏把那副几乎从不离身的青绿镜片护目镜从额头取下来，端端正正扣在砖墙油布上。没有镜框挡着，她暖棕色的眼睛在提灯柔光里显得格外清亮认真。
>
> **艾姆柏**：护目镜摘了，扳手也收囊里了——我不太会说这种话。就是……最近修东西修到一半，我会想回头看看你在不在。
>
> 她往砖沿靠坐着，手掌平摊在膝盖上，没把急切强压到你脸上。
>
> **艾姆柏**：我喜欢你，不是一时头脑发烫那种。看见你敢直接拦住我、肯跟我一起分担枯燥活计、也肯在雨天什么都不干陪我坐二十分钟，我心里头一回这么踏实。你要是也愿意，咱们就试试当恋人；要是你觉得太快、或者还是当搭档更舒坦，直说一声，我就老老实实退回原位，半点不怪你。
>
> - **【选项 A · 双向确认：我愿意，我也喜欢你】**（`confirm_mutual_romance` -> `mutual_interest` + `rel_stage: mutual_interest`，`consent_basis: "mutual_choice"`）
>   **艾姆柏**：呼——好家伙，我手心居然攥出汗了！你亲口点头了，我总算敢长出一口气。别慌，我不急着把明后年都定死——咱先把怎么相处舒服、怎么互相留余地聊清楚。
> - **【选项 B · 互有好感但希望慢步调：我也喜欢你，不过我想按慢一点的节奏走】**（`confirm_with_slow_pace` -> `mutual_interest` + `ember_pace_slowdown`）
>   **艾姆柏**：没毛病！我这人本来就容易走太急，有你帮着把步子放慢反倒最安心。咱们慢慢来，哪天觉得快了你直接说一声。
> - **【选项 C · 婉拒恋爱、长作挚友：我很喜欢和你同行，但我只想保持纯粹的挚友关系】**（`decline_into_friendship` -> `refused_enduring_friendship` + 激活 `ember_friendship_pace` & `no_pressure`）
>   **艾姆柏**：听清了，也认账。谢谢你没糊弄我，更没委屈你自己。好搭档的分量一点不比恋人轻——来，把这碗姜丝炖梨趁热喝了，明早照旧一块去拧螺丝、跑新图，半点别扭不留。

---

### 5.3 玩家婉拒同伴 · 话说敞亮，照样是过命伙计（`rom.scene.ember.player_refuses_advance` · `pair_private`）

- **触发条件**：玩家明确婉拒艾姆柏的浪漫推进。
- **核心保证**：零自卑卖惨、零反复纠缠，同步激活 `rom.boundary.ember_friendship_pace` 与 `rom.boundary.no_pressure`。

> 听见你干干脆脆把友谊边界说出口，艾姆柏先轻轻吐了口气，像卸下了肩上最后一点紧绷，随后脸上立刻重新亮起那种干净敞亮的矿镇姑娘笑意。
>
> **艾姆柏**：妥了！说真的，我宁肯听你大声说“咱俩当最铁的搭档最痛快”，也不想看你为了给我留面子硬憋着点头。你能这么直白，说明我在你心里够格当真朋友。
>
> 她把护目镜重新架回额前，顺手抓起两颗烤栗子抛过来一颗，动作轻快自然，没有一丝强颜欢笑的沉重。
>
> **艾姆柏**：这句话我记心里了，算数——往后绝不再拿恋爱的话缠你、也不借着打趣往回试探。咱俩就是灰炉镇外最合拍的工坊双人组，炉火永远给你留着热茶。
>
> - **【选项 A · 接住栗子碰拳：还是你爽快，一辈子的铁搭档】**（`fistbump_lifelong_friends`）
>   **艾姆柏**：那必须的！走吧，天晚了，先歇足精神，明天去把那片新矿脉摸清。
> - **【选项 B · 微笑点头，安静一起烤火】**（`warm_quiet_hearth`）
>   **艾姆柏**：嗯，啥也不用多补了，烤火吧。

---

### 5.4 同伴礼貌拒绝玩家 · 感情不能拿往工作台堆铜锭买（`rom.scene.ember.companion_refuses_advance` · `pair_private`）

- **触发条件**：玩家在缺乏真实信任与共同经历时表白，或在短时间内连续塞入大量矿石/齿轮/甜食礼物（`flag.rel.ember.gift_spam_detected == true`）试图强推恋爱，或趁她刚因灰炉镇危机精疲力竭时求承诺。
- **核心保证**：艾姆柏坚定反交易化、诚实拒绝未就绪推进，零辱骂、零扣分，激活 `rom.boundary.ember_pace_slowdown`。

> 看着你又往工作台上放下一叠打磨得锃亮的红铜锭和热梨膏，随即趁势问起要不要更进一步，艾姆柏停下手里的钢锉，把护目镜推回额头，认真却毫不尖刻地按住了你的手背外侧木桌沿。
>
> **艾姆柏**：慢着，先停一下。这回我得实实在在说声“不行”。
>
> 她没有嘲笑你，眼神透亮而直率，把那叠红铜锭原样码齐推回你这边。
>
> **艾姆柏**：这些料子你留着盖工坊吧。我挺领你的情，可我喜不喜欢一个人，跟工作台上堆了多少红铜锭、收了多少稀罕东西没关系。咱们要么还没一起攒够互相托底的实打实经历，要么我现在刚扛完一阵重活脑子还没静透；这时候糊里糊涂点头，是对咱俩都不负责。先一起多走几段路再说吧。
>
> - **【选项 A · 痛快认栽并尊重她：你说得在理，我不该急着拿礼物催进度】**（`respect_anti_transactional_boundary` -> `friendship_only` + `ember_pace_slowdown` + `respect +3`, `safety +3`）
>   **艾姆柏**：哈哈，能一句听进去、不跟我置气，这就比一堆铜锭强多了！料子收好留着建工坊，咱俩先踏踏实实一块把眼前的路跑顺，别的以后顺其自然看火候。
> - **【选项 B · 温和退回普通步调：明白了，我们先把彼此当踏实的搭档】**（`return_to_partner_pace` -> `friendship_only` + `ember_pace_slowdown`）
>   **艾姆柏**：好咧，没伤和气。水壶烧开了，先倒一杯暖暖手。

---

### 5.5 肢体接触同意确认 · 炉火边的半寸空隙（`rom.scene.ember.consent_touch` · `pair_private`）

- **触发条件**：`romance_state_is` 为 `mutual_interest` / `committed_romance` / `reconciled_romance` 且 `romance_enabled == true`。
- **地点与道具**：刚修好工具的营地火塘木凳；`prop.ember_lantern`（调暗至柔暖档）、温热清脆响着的铜水壶。

> 干完一整天的活，炉火暖烘烘地烘着鞋底。艾姆柏先认认真真用温水和粗布把手背上的机油和炉灰洗了两遍，又擦干了，才坐回你旁边的长木凳上。她伸出带着两道早年浅烫疤的手，在离你手背半寸的地方稳稳停住，偏头看你，嘴角挂着一点认真又体贴的笑。
>
> **艾姆柏**：洗干净了，一点煤灰都不沾袖子。今天跑完深井其实有点累——我想问问你，这会儿我可以握着你的手歇一会儿，或者往你肩上靠一下吗？要是你这会儿更想自己伸展身子、不被人靠着，直接说就行，我坐旁边烤栗子也一样自在。
>
> - **【选项 A · 伸手迎上去：把手搭进她掌心，让她放心靠着肩膀】**（`consent_full_warmth` -> `ember_touch_consent` 舒适亲近标记）
>   **艾姆柏**：……唔，你肩膀真稳，比工坊里最厚实的栎木梁还管用。让我借靠五分钟就成——你要是也累了，随时把头往这边偏，咱们轮流当靠垫。
> - **【选项 B · 轻松折中：牵一会儿手挺好的，肩膀先留着透口气】**（`consent_hands_only` -> `ember_touch_consent` 牵手偏好）
>   **艾姆柏**：好咧，牵着手正好两只手都暖和。你指节茧子跟我右手居然长在同一个位置，真是天生一块干活的。
> - **【选项 C · 今晚想保持不接触的轻松陪伴：我想挨着火堆陪你坐，但今晚先不碰触】**（`decline_touch_keep_company` -> `ember_touch_consent` 零触碰自在偏好）
>   **艾姆柏**：完全行！那我往旁边挪半掌给咱俩留出伸腿的空儿，刚好火堆正面烤着最暖和。啥时候想怎么待着，你只管开口。

---

### 5.6 成年人关系协议 · 摊在亮处的敞亮规矩（`rom.scene.ember.relationship_agreement` · `pair_private`）

- **触发条件**：`romance_state_is` 为 `mutual_interest` / `committed_romance` / `reconciled_romance` 且 `romance_enabled == true`。
- **核心保证**：零独占预设、零吃醋狗血；清晰表达“敞亮诚实比拴住人更重要”。

> 艾姆柏把防风提灯往桌中挪了半寸，干脆地搓了搓手，像和老熟人摊开聊天一样直爽自然。
>
> **艾姆柏**：咱俩既然都点头往恋爱这边走了，有件事我觉得得趁早摊在亮处聊透——我不喜欢藏着掖着猜规矩，也不认那种“恋爱了就得把对方拴在自己腰带上、看别人一眼就吃飞醋”的死板规矩。
>
> 她暖棕色的眼睛直爽而温柔地看着你。
>
> **艾姆柏**：不管你是想咱们俩一对一专心守着彼此，还是你也同样珍视营地里别的人、想在所有成年人都知情同意的前提下建立开放式伴侣关系，或者只想慢悠悠处着不急着定名分——我只在乎一件事：**心里敞亮、彼此尊重、随时能坐下来重谈**。你觉得哪种方式最让你自在？
>
> - **【选项 A · 双向专一伴侣：我想和你建立一对一的专属伴侣关系】**（`agree_monogamous` -> `flag.rom.ember.agreement_monogamous: true` + `ember_relationship_agreement`）
>   **艾姆柏**：好嘞，一锤定音！一对一守着彼此，简单干脆、我也乐意。往后不管忙得多晚，我的提灯都单单留给你这半张桌。
> - **【选项 B · 透明开放式联结：我希望是双方透明、彼此同意的开放式伴侣】**（`agree_open_bond` -> `flag.rom.ember.agreement_open_bond: true` + `ember_relationship_agreement`）
>   **艾姆柏**：行，敞亮！只要大伙儿都是明白人、各自自愿、你不拿谎话糊弄谁，我压根不玩背后酸溜溜吃醋那一套。我喜欢的是你这个人本身，不是把你关进我的私产工具箱。
> - **【选项 C · 慢节奏暂不贴标签：先按现在舒服的步子慢慢处，不用急着定格式】**（`agree_slow_unlabeled` -> `flag.rom.ember.agreement_slow_unlabeled: true` + `ember_relationship_agreement`）
>   **艾姆柏**：好主意，边走边商量最像咱俩的风格。哪天你想坐下来重新画线，喊我一声就行。
> - **【选项 D · 聊开后选择退回长久挚友：认真想了想，我还是更想和你做一辈子铁搭档】**（`pivot_to_friendship` -> `refused_enduring_friendship` + `ember_friendship_pace` & `no_pressure`）
>   **艾姆柏**：真好，趁早聊出最稳的位置了！一点不亏，也不尴尬——咱俩照旧天南海北一起跑，做一辈子铁搭档。

---

### 5.7 体面分手 · 坦诚分开，不伤和气也不拆伙（`rom.scene.ember.breakup_separation` · `pair_private`）

- **触发条件**：`romance_state_is` 为 `committed_romance` / `reconciled_romance` / `mutual_interest`，由任一方提出结束恋爱关系。
- **核心保证**：零惩罚、不破坏主线或灰炉镇约定、不剥夺同行权；激活 `ember_post_breakup_space`。

> 听你说完想结束这段恋爱关系，艾姆柏没摔扳手，也没急着插话辩解。她慢慢把提灯转小了一格，深吸了一口气，眼底确确实实闪过一阵真切的失落，却还是稳稳接住了你的坦白。
>
> **艾姆柏**：……嘶，心里确实有点像突然被冷风灌了一口，挺酸的。不过你放心，我没怪你，也没觉得你欠我什么。真到觉得步调不对、或者心意变了的时候，能干干脆脆当面直说，才是真尊重。
>
> 她抬手抹了下额角，朝你露出一丝虽然还有点涩、却实打实宽厚的笑。
>
> **艾姆柏**：好，咱们体体面面退回普通搭档。公事和队伍一点不受影响——灰炉镇的账、咱俩答应要修的桥、你背包里那些家伙事儿，全都照旧。这几天你要是想先各自冷静一下，我就留在营地给大伙儿修水壶、打磨垫片；想照常一起下矿也没问题，我绝不甩脸子。
>
> - **【选项 A · 留点呼吸空间，先按普通队友照常同行】**（`separate_keep_party` -> `separated` + `ember_post_breakup_space`）
>   **艾姆柏**：行，那就先把私事放一旁，照常看路干活。谢谢你跟我说实话。
> - **【选项 B · 彼此先在营地错开几天各自缓一缓】**（`separate_camp_space` -> `separated` + `ember_post_breakup_space`）
>   **艾姆柏**：嗯，我也正好一个人清两天炉灰、把脑子吹凉快。营地东头工作台随时见。

---

### 5.8 尴尬重逢 · 哨音响得有点太客气的铜水壶（`rom.scene.ember.awkward_reunion` · `pair_private`）

- **触发条件**：`romance_enabled == true`、`romance_state_is(separated)`、满足独处隔离条件且经过冷静期后在工作台或营地火堆旁重遇。

> 分开几日后，你在营地工作台边正好撞见艾姆柏在烧水。旧铜水壶发出一声圆润轻快的哨音，艾姆柏顺手拎起壶往两只杯里倒水，倒完才发现自己下意识又在你的杯子里多放了两片姜丝和干秋梨。她手在半空定了一拍，耳根微红，随即干脆利落地一拍木桌笑出声来。
>
> **艾姆柏**：得，手比脑子快，又照老习惯多放了姜丝。这会儿站这儿装作刚认识一样喊“您好请喝水”也太别扭了——说实话，再坐一块儿确实有点卡壳，像刚换完新轴还没磨合顺的滑轮。
>
> 她把那只杯子稳稳推到你手边半臂处，神情诚恳又坦然。
>
> **艾姆柏**：不过别扭归别扭，我不想咱俩见了面还得绕着营火走。先喝口热梨汤吧，你不欠我客套，咱怎么自在怎么来。
>
> - **【选项 A · 笑着接过杯子：姜丝正好，坦白讲我也觉得有点别扭，但挺开心能再聊聊】**（`warm_honest_reunion` -> 保持 `awkward_reunion`，打开友谊深化或后续双向协商空间）
>   **艾姆柏**：哈，合着咱俩刚才都绷着劲儿呢！说出来一下就顺气多了——来，坐吧，顺便给你看看我这几天改的新风门。
> - **【选项 B · 顺势定回长久挚友：我很开心别扭散了，往后咱们就稳稳当一辈子好朋友】**（`settle_as_friends` -> `refused_enduring_friendship` + `ember_friendship_pace` & `no_pressure`）
>   **艾姆柏**：成交！心里这块石头彻底落了地。以后就堂堂正正做铁搭档，再也不别扭了。
> - **【选项 C · 诚实说明还需要时间：谢谢热汤，我还需要多缓一阵子】**（`need_more_cooling_time` -> 维持 `separated` + 延续 `ember_post_breakup_space`）
>   **艾姆柏**：没问题，慢慢缓。汤放温了也甜，你慢慢喝，我去西头补水车了。

---

### 5.9 可选双向和解 · 放慢步子重新开始（`rom.scene.ember.mutual_reconciliation` · `pair_private`）

- **触发条件**：`romance_enabled == true`、`romance_state_is(awkward_reunion)` 或 `separated`、冷静期满、`trust >= 60, respect >= 55, safety >= 55, frustration <= 25`。
- **核心保证**：严格要求双向同意（`requires_mutual_consent: true`，`consent_basis: "mutual_choice"`）；直面过去的问题，不装失忆。

> 傍晚的营地石墙边，艾姆柏再次摘下护目镜放在砖沿上。经过分开后的这段静默和重新共事，她整个人比从前更稳当了。
>
> **艾姆柏**：分开那阵子我反复复盘过——以前我虽然嘴上说懂分寸，真一投入感情还是容易跑太快，把自己和你的喘息空当都挤窄了。这阵子退回普通搭档走了一程，我发现那点别扭散掉以后，我还是真心喜欢你、想再跟你并肩往前走。
>
> 她顿了顿，认真地看着你，把选择权完整留给你。
>
> **艾姆柏**：但我绝不单方面做主。和好得两边心里都真愿意才算数。你如果觉得现在当挚友最好，我百分百尊重；如果你也认真想过、愿意把上次卡壳的地方摊开谈顺，重新跟我当伴侣——咱们就一起重新开始。
>
> - **【选项 A · 双向同意复合：我也认真想过了，我们把新边界定稳，重新在一起】**（`mutual_reconcile_romance` -> `reconciled_romance` + `rel_stage: committed_partner`，`consent_basis: "mutual_choice"`，清除 `ember_post_breakup_space`）
>   **艾姆柏**：好！这回咱们谁都不急着猛跑，有卡顿当天火边就直说——真高兴还能牵回你的手。
> - **【选项 B · 选择止步于长久挚友：谢谢你的诚实，我觉得我们当一辈子挚友最合适】**（`choose_friendship_closure` -> `refused_enduring_friendship` + `ember_friendship_pace` & `no_pressure`）
>   **艾姆柏**：敞亮！能把分开的一段路修成这么稳的挚友，已经比啥都难得了。走，分完这包烤栗子，明天接着去闯新地层。

---

### 5.10 中途干净关闭浪漫 · 灯照样亮着，退回最顺手的搭档位（`rom.scene.ember.midrun_romance_disable` · `pair_private`）

- **触发条件**：玩家中途将 `romance_enabled` 切换为 `false`。
- **核心保证**：零愧疚、零扣分、保留全部剧情、奖励与同队权限；`consent_basis: "global_toggle_off"` -> `disabled_by_player`。

> 艾姆柏把暖光方框提灯稳稳挂回营地支架上，冲你咧嘴一笑，神色干爽敞亮，半分失落抱怨都没有。
>
> **艾姆柏**：把浪漫线关了、踏踏实实专心搞冒险和建营地？完全懂！有的时候人在外面跑久了，就是只想痛痛快快盖房子、挖矿、修奇怪机器，不想操心儿女情长的事。
>
> 她拍了拍腰带上的旧扳手和工具囊，语气一如既往地热络踏实。
>
> **艾姆柏**：你尽管放心，咱俩之间该算数的铁交情、手头没修完的活、还有灰炉镇那本共治手册，一丁点都不会少。我照样提着灯走你侧翼，热栗子也照旧分你一半——走吧，大工程还等着咱们呢！
>
> - **【选项 A · 笑着应好：谢啦艾姆柏，还是你最让人省心】**（`confirm_clean_disable` -> `disabled_by_player` + `ember_romance_disabled`）
>   **艾姆柏**：那是！什么时候想搭红石或者修水车，尽管喊我。
> - **【选项 B · 接过热栗子直接继续手头活计】**（`continue_sandbox_quietly` -> `disabled_by_player` + `ember_romance_disabled`）
>   **艾姆柏**：接着！不耽误你干活，我先把灯芯剪齐。

---

### 5.11 持久边界记忆与反刷礼校验 · 话说清一次我就记牢（`rom.scene.ember.boundary_memory_check` · `pair_private`）

- **触发条件**：激活 `ember_friendship_pace` / `no_pressure` / `ember_pace_slowdown` 后，玩家再次频繁赠礼或试探重启浪漫。

> 看着你提来一大袋精选工具材料并试探着提起从前的暧昧话头，艾姆柏干脆利落地把贵重矿锭挑出来塞回你手里，只顺手拿了两颗寻常铁钉和一个烤苹果。
>
> **艾姆柏**：慢着，这几块好锭你留着打正经家伙！先说清楚啊，上次说好的挚友界限我记得门儿清——我是拿你当过命老朋友，绝不会因为你隔三差五塞重礼就借机越界，也不会反过来拿收礼吊着你。
>
> 她啃了一口脆甜苹果，笑得坦坦荡荡。
>
> **艾姆柏**：苹果和这两颗钉子我当朋友请客收下了。以后除非哪天你是自己想透了、专门坐下来正式撤掉旧约定，否则咱俩就安安稳稳照挚友步调来，半句暧昧话都不多带。
>
> - **【选项 A · 爽快认可：行，是我顺手带给朋友的，吃苹果吧】**（`keep_boundary_as_friends`）
>   **艾姆柏**：嗯，这苹果甜得正点！吃完咱去看看水车轴承。
> - **【选项 B · 玩家主动撤回旧边界：其实我认真考虑过，想撤掉之前不谈恋爱的边界，重新正常认识】**（`player_reopens_dialogue_cleanly`，仅 `romance_enabled == true` 时可见 -> 清除 `ember_friendship_pace` & `no_pressure`，退回中性 `friendship_only`，绝不直跳恋人）
>   **艾姆柏**：你亲口说想把旧界限撤了，那我听你的。不过咱也不跳步，回到最普通的起点慢慢看合不合拍——随时觉得不合适照样直说一声。

---

### 5.12 完整挚友高光 · 四拍水车与营地双人工具架（`rom.scene.ember.friendship_payoff` · `party_present`）

- **触发条件**：`rel_stage_is(lifelong_friend)` 或 `trust >= 78, respect >= 74, safety >= 72`；**100% 独立于 `romance_enabled`**，与 `quest.ember.ch08_ending_friendship` 同频辉映。
- **地点与道具**：营地工坊木棚与溪畔新修水车；`prop.ember_lantern`、`prop.ember_wrench_kit`、一块亲手钉好的双人工具挂板。

> 傍晚的溪水推着修好的老木水车，稳稳敲出“哗、哗、哗、哗”四拍整齐的节拍。艾姆柏把最后一枚木楔钉进营地木棚的横梁上，往左半边挂起她自己的开口扳手，往右半边空出一整排打磨光滑的挂钩，顺手在挂板上方刻了一只歪歪扭扭的双柄防风提灯。
>
> **艾姆柏**：喏，大功告成！右边这半排全是给你留的——你平时随手乱塞的镐子、火把袋、绳卷，以后回来直接往这儿一挂，省得次次翻三个箱子。
>
> 她拍掉手上的木屑，把一壶刚烧响、哨音清润不刺耳的甘草梨茶倒进两只粗陶杯，递给你一只，眼里亮得像刚擦净的黄铜镜。
>
> **艾姆柏**：说句实在话，我离家出来跑图之前，真以为自己这辈子只能一个人闷头修炉子、一个人扛骂名。认识你之后我才懂，什么叫真正过命的铁搭档——你既敢在我头脑发烫的时候一巴掌把我拍醒，也肯在累透的晚上跟我蹲在溪边听五分钟水车声一句话不说。有你这么个一辈子的朋友，这世界再大、断层再怪，我心里都敞亮得很！
>
> - **【选项 A · 把自己的一件常用工具挂上右边木钩，与她碰杯】**（`hang_tool_and_toast_friendship` -> 写入 `party_present` 共享回忆）
>   **艾姆柏**：漂亮！这挂板一下就顺眼多了。敬咱们俩——天亮一起扛活，天黑安心歇觉！
> - **【选项 B · 端着梨茶并排坐在溪坡上，静听五分钟四拍水声】**（`quiet_waterwheel_companionship`）
>   **艾姆柏**：嘘……听，四拍一点没乱。真舒服啊。

---

## 六、莉拉（Lyra · `char.lyra`）浪漫与完整挚友弧光剧本（12 场正片）

- **路由 ID**：`rom.route.lyra`
- **情感内核**：莉拉在个人主线中最大的成长，是放下“躲在从容学者礼貌与翻旧书背后、宁肯典当昨晚热茶的滋味也不敢开口问你”的防御，学会把自书星图反扣在木凳一旁——明知书页永远写不出人心、承诺与明天，依然坦荡直视你，直接开口发问，也真心接受任何诚实的回答。
  - **浪漫线质地**：清透、沉静、毫无煽情却极有重量；她最打动人的温柔不是誓言，而是“不把你当填补记忆空白的锚”、“不靠猜、直接问你今天累不累、愿不愿意牵手”。
  - **完整挚友线质地**：最舒展的留白知己——不必解释沉默、互换《普通日子小抄本》的手写琐事、两只先用滚水烫过的旧铁皮茶杯、随时欢迎独处三天再回来喝茶（衔接 `quest.lyra.ch06_ordinary_days_notebook` 与 `quest.lyra.ch08_ending_friendship`）。
- **核心道具与生活细节**：`prop.lyra_self_writing_atlas`（反扣代表不窥探）、`prop.lyra_star_crystal`（套折纸暖光柔光罩）、`prop.lyra_pointed_hat`（帽带夹细羽蕨叶星边书签）、`prop.camp_lantern`、两只磕了小沿的旧铁皮杯、肉桂大麦茶、短紫灰铅笔、《普通日子小抄本》。

---

### 6.1 隐约试探 · 第二只烫好的铁皮杯与霜花空格（`rom.scene.lyra.uncertain_signal` · `pair_private`）

- **触发条件**：`romance_enabled == true`、`alive(char.lyra)`、`trust >= 55, respect >= 50, safety >= 50, affection >= 45, frustration <= 20`、`flag.rom.lyra.evidence_bond_earned == true`、无拒绝/减速边界。
- **地点与道具**：细雨营地石桌；`prop.lyra_self_writing_atlas`、`prop.lyra_star_crystal`（套着折纸柔光罩）、两只旧铁皮茶杯。

> 细雨轻敲棚檐，两只旧铁皮杯在石桌上冒着细白热气。莉拉手边的自书星图本该合着，却在页边悄然渗出一小朵雪片状的空白霜花。她低头看了一眼，没有像从前那样用一句学者冷笑话遮过去，反而轻轻伸手把厚棕皮封面“啪”地反扣过来，青蓝色的眼眸里浮起一点坦诚又略带自嘲的柔光。
>
> **莉拉**：刚才走神在页角写了一句半拉子的话，星图又按老规矩冻出一朵空白霜花——大概是在提醒我，有些念头本来就不归它管。
>
> 她端起温热的铁皮杯，两只手轻轻拢着杯壁，声音温和而清晰，毫无绕弯试探的压迫感。
>
> **莉拉**：从前我每次烧水习惯烫两只杯子，总拿“旧手艺改不掉”当借口。最近才发觉，这几个月里我是真心在盼着对面坐着的人是你——而且盼着的分量，似乎悄悄越过了寻常同行搭档那条线。我答应过自己不再靠猜，也不拿礼貌当掩护，所以先把这点不确定的心意照实告诉你。你完全不必今天就接话，慢慢喝茶就好。
>
> - **【选项 A · 温和回应：我其实也察觉到了，也很珍惜你对我的这份心意】**（`acknowledge_lyra_signal` -> 推进 `uncertain_signal` 准备 `mutual_confession`）
>   **莉拉**：……嗯，听见你这么答，比在旧书页里翻出十行批注都让人心安。不急，等哪天炉火清静、咱俩都歇透了，我再把星图收远一点，安安静静听你的想法。
> - **【选项 B · 坦诚尚未想清：谢谢你直接说出来，只是我自己还拿不准心意】**（`honestly_uncertain_response` -> 保持 `uncertain_signal`，零压力）
>   **莉拉**：拿不准就照实说“拿不准”，这恰恰是咱们俩最珍贵的默契。别有负担，大麦茶放温了苦味更柔，慢慢喝。
> - **【选项 C · 温和划定纯挚友界限：你是我最信赖的人，但我希望我们一直做纯粹的挚友】**（`clarify_lifelong_friendship_now` -> `refused_enduring_friendship` + 激活 `lyra_friendship_kept` & `no_pressure`）
>   **莉拉**：谢谢你直接告诉我，而不是用客套话敷衍我。那条留白线我稳稳记住，往后绝不再拿这类试探打扰你——能做一辈子不用彼此猜忌、可以安静坐完一场雨的挚友，已经极难得了。

---

### 6.2 双向心意确认 · 反扣星图后的正面发问（`rom.scene.lyra.mutual_confession` · `pair_private`）

- **触发条件**：`romance_enabled == true`、`romance_state_is(uncertain_signal)`、`trust >= 58, affection >= 55, safety >= 52, respect >= 50, frustration <= 25`、无拒绝边界（亦自然衔接 `quest.lyra.ch06_ordinary_days_notebook`）。
- **地点与道具**：晴夜营地木凳炉火边；反扣在凳角远端的 `prop.lyra_self_writing_atlas`、普通炭墨《普通日子小抄本》、折尖紫帽置于膝侧。

> 莉拉摘下折尖深紫学者帽放在身侧，又把腰间那册厚棕皮自书星图解下来，端端正正反扣在木凳最远的那一端。左手掌心的青蓝星晶收成一点柔和微光落回衣袋。她面向你坐直，神情清亮、平实，没有一丝故作神秘的修辞。
>
> **莉拉**：星图放远了，星晶也收起来了——今晚我想彻底用活人的法子跟你说话。
>
> 她微微笑了一下，语气极真诚、极清醒。
>
> **莉拉**：我认真想过很久，确认自己不是因为害怕过去的空白、才急着抓住身边最可靠的人当锚。我喜欢你，是因为和你一起熬糊过麦茶、争论过石槽、也静静听过雨之后，我觉得眼下活着的每一天都比旧纪元任何档案更值得留下。我想以成年恋人的身份和你并肩走下去。……你愿不愿意？如果答案是不愿意，或者还想再缓一缓，也请你一样直接告诉我。
>
> - **【选项 A · 双向同意：我愿意，我也喜欢你，不用靠书猜，以后直接问我就好】**（`confirm_mutual_love` -> `mutual_interest` + `rel_stage: mutual_interest`，`consent_basis: "mutual_choice"`）
>   **莉拉**：……我刚才竟然有点紧张得忘了呼吸。听你亲口说“愿意”，这四个字比星图上任何星轨都亮。那从今晚起，咱俩立个活人规矩：心里有什么拿不准的，都直接开口问，绝不闷着猜。
> - **【选项 B · 心意相通但愿放慢步子：我也喜欢你，但我想先按很缓、很轻的节奏相处】**（`confirm_gentle_slow_pace` -> `mutual_interest` + `lyra_pace_slowdown`）
>   **莉拉**：缓一点反而更踏实。慢热茶才出回甘，关系也一样——一切按咱俩都舒服的步子来。
> - **【选项 C · 婉拒恋爱、守住挚友：我很珍视你，但我希望我们留在挚友的位置】**（`decline_preserve_friendship` -> `refused_enduring_friendship` + 激活 `lyra_friendship_kept` & `no_pressure`）
>   **莉拉**：好，我完全听明白，也真心感谢你的诚实。那页空白我体体面面合上，以后绝不会再试探或让你觉得亏欠。明天照旧我烫两只杯子、你挑路线，一辈子的好挚友，一点不减分。

---

### 6.3 玩家婉拒同伴 · 空着的那一页同样体面（`rom.scene.lyra.player_refuses_advance` · `pair_private`）

- **触发条件**：玩家明确拒绝莉拉的浪漫表白或试探。
- **核心保证**：零负罪、零自贬、零重复施压；同步激活 `rom.boundary.lyra_friendship_kept` 与 `rom.boundary.no_pressure`。

> 炉火轻轻爆开一小声暖响。听见你清楚温和地划下友谊界限后，莉拉微微垂眸静了一息，再抬起头时，青蓝色眼眸里没有一丝酸涩委屈，反倒沉淀出一种由衷的敬意与松弛。
>
> **莉拉**：谢谢你没有出于怜惜或者怕伤我而含糊答应。对我而言，听见一句干净诚实的“我们做挚友吧”，比任何勉强的承诺都珍贵得多。
>
> 她拿起短紫灰铅笔，在膝头的《普通日子小抄本》页角端正画了一枚小小的细羽蕨叶，轻轻合上簿子。
>
> **莉拉**：我向你保证，这道界限我记牢了——绝不会在日后借着星夜、冷笑话或脆弱时刻再去试探你。留白本来就是我最懂得尊重的事。来，把这杯肉桂大麦茶喝完，往后我们依然是最安心的挚友。
>
> - **【选项 A · 温和举杯：谢谢你的通透，敬最舒服的留白挚友】**（`toast_honest_friendship`）
>   **莉拉**：敬最舒服的留白挚友。晚风凉了，早点歇息吧。
> - **【选项 B · 微笑点头，安安静静喝完这壶茶】**（`quiet_tea_closure`）
>   **莉拉**：嗯，不急着说话，把茶喝暖就好。

---

### 6.4 同伴礼貌拒绝玩家 · 书页写不出同意，礼物也替不了诚实（`rom.scene.lyra.companion_refuses_advance` · `pair_private`）

- **触发条件**：玩家在双方尚未建立深厚日常信任时急切索爱、连续赠送大量罕见道具/书卷/鲜花试图强行推进浪漫（`flag.rel.lyra.gift_spam_detected == true`），或趁她刚因失忆/星图反噬心绪脆弱时顺势求承诺。
- **核心保证**：展现莉拉清醒的边界感与反交易化原则，温和拒绝不羞辱、激活 `rom.boundary.lyra_pace_slowdown`。

> 莉拉轻轻合上膝头的普通压叶夹，把你连续递来的几件珍贵古物和花束原封不动摆回石桌中央，指尖收回袖口，语气始终温和平静，却透着清晰不可含糊的分寸。
>
> **莉拉**：请先停一下，这件事我必须坦诚地拒绝你。
>
> 她抬眼平视着你，没有丝毫指责或居高临下的评判，只是认真把自己的底线铺开。
>
> **莉拉**：我很感激你的好意，可认真的一段关系，既不能靠不断送珍贵物件攒够筹码换来，也不该在我刚陷入失忆慌乱、或者彼此还没真正在日常里彼此托底的时候仓促定下。如果我只因为收了礼、或者一时心软就点头，那这段关系从第一页起就是虚的——我宁可此刻诚实地说“我还不行”，也不愿日后拿敷衍辜负咱们之间的体面。
>
> - **【选项 A · 真诚尊重她的决定：抱歉我操之过急了，我尊重你现在的边界】**（`respect_lyra_refusal` -> `friendship_only` + `lyra_pace_slowdown` + `respect +3`, `safety +3`）
>   **莉拉**：不必自责，你能立刻停下来听我说完，反而让我觉得格外安心。这些贵重物件你收好留作旅途之用；如果哪天顺路带两颗热烤栗子分着吃，那倒随时欢迎。咱们先踏踏实实按老朋友的步子走。
> - **【选项 B · 平静退回寻常同行节奏：明白，我们先把注意力放回一起看路和解谜】**（`return_to_calm_companionship` -> `friendship_only` + `lyra_pace_slowdown`）
>   **莉拉**：嗯，这样最从容。水快开了，先坐下喝杯热麦茶吧。

---

### 6.5 肢体接触同意确认 · 沾着微凉墨香的手与发问权（`rom.scene.lyra.consent_touch` · `pair_private`）

- **触发条件**：`romance_state_is` 为 `mutual_interest` / `committed_romance` / `reconciled_romance` 且 `romance_enabled == true`。
- **地点与道具**：主世界晴夜炉火木凳；`prop.camp_lantern`、刚洗净沾着淡淡炭墨香的双手、两只热铁皮杯。

> 刚抄完一页《普通日子小抄本》，莉拉用温水洗净指腹上的蓝黑炭墨，甩干水珠，坐在暖和的炉火边轻声笑了一下。她看着你搭在木凳上的手，没有擅自碰上去，而是兑现了她最珍视的那条约定——直接开口问你。
>
> **莉拉**：刚才说好以后不再靠猜，那我现在就行使一次发问权。我手刚用温水冲过，指尖还有一点凉——这会儿我想轻轻牵一会儿你的手，或者借你肩膀靠几分钟听火柴噼啪响。你现在觉得这样舒服吗？要是想留点自己的空位，也照直告诉我。
>
> - **【选项 A · 温和迎上：伸手裹住她微凉的指尖，让她安心靠过来】**（`consent_hold_and_lean` -> `lyra_touch_consent` 舒适亲近）
>   **莉拉**：……原来不用猜对方是不是勉强、直接握住一只暖手，感觉这么安稳。等我指尖暖透了，你要是想活动肩膀，随时拍我一下。
> - **【选项 B · 轻柔折中：牵着手暖一会儿挺好，先并排坐着喝茶】**（`consent_hands_warmth_only` -> `lyra_touch_consent` 牵手偏好）
>   **莉拉**：好，就这么握一会儿手。暖意透进指节里，比暖手炉还管用。
> - **【选项 C · 今晚偏好留白距离：我想和你并肩坐着，但今晚不碰触会更放松】**（`decline_touch_keep_warmth` -> `lyra_touch_consent` 留白不触碰偏好）
>   **莉拉**：好极了，谢谢你直说。那我把星晶调成柔光放在咱俩中间，各自捧着热杯安静坐会儿——留白也一样很近。

---

### 6.6 成年人关系协议 · 不用旧账本盖章的活人契约（`rom.scene.lyra.relationship_agreement` · `pair_private`）

- **触发条件**：`romance_state_is` 为 `mutual_interest` / `committed_romance` / `reconciled_romance` 且 `romance_enabled == true`。
- **核心保证**：零独占假设、零吃醋狗血；清晰表达“诚实透明比独占更让活人安心”。

> 莉拉没有翻开自书星图，只是从怀里取出普通棉线装订的《普通日子小抄本》，却连笔也没拧开，温声对你笑笑。
>
> **莉拉**：这页不记进任何书里，只放在你我口头上谈明白。旧纪元的档案总爱把一切定成唯一标准，可活人的亲密本来就不止一种形状。
>
> 她的青蓝眼眸澄澈平和，没有一丝试探或设套。
>
> **莉拉**：无论你心仪一对一的专一伴侣，还是你在同样珍视其他成年同伴的同时、希望我们建立一份彼此知情透明、皆出自自愿的开放式联结，又或者只愿轻轻松松慢行、暂不定名分——我都不会用猜忌和吃醋去试探你。对我而言，唯一不可缺的，是**坦诚相告，以及随时可以重新商量**。你希望我们以哪种方式相处？
>
> - **【选项 A · 双向专一伴侣：我希望我们是一对一的专属伴侣】**（`agree_monogamous` -> `flag.rom.lyra.agreement_monogamous: true` + `lyra_relationship_agreement`）
>   **莉拉**：好，我也乐意如此。那这份一对一的默契，咱们就凭活人的诚意守着；日后若有丝毫变化，依然先当面开口商量。
> - **【选项 B · 透明知情同意的开放式伴侣：我希望是坦诚透明、各方自愿的开放式成年伴侣】**（`agree_open_bond` -> `flag.rom.lyra.agreement_open_bond: true` + `lyra_relationship_agreement`）
>   **莉拉**：我由衷欣赏你的坦白。只要相关的人都知情且自愿、不涉欺瞒，我绝不会暗地比较或生无谓的醋意。知道你每一次坐在我对面喝茶，都是出于自由而清醒的选择，反而让我最安心。
> - **【选项 C · 慢节奏不贴标签：暂不定死名分，顺着舒服的步调慢慢体会】**（`agree_slow_unlabeled` -> `flag.rom.lyra.agreement_slow_unlabeled: true` + `lyra_relationship_agreement`）
>   **莉拉**：极好，先留一段干干净净的白页，等哪天你想起个名字、或者想换种走法，我们随时再聊。
> - **【选项 D · 聊清后回归挚友：想明白之后，我觉得还是做一辈子留白挚友最让我自在】**（`pivot_to_lifelong_friendship` -> `refused_enduring_friendship` + `lyra_friendship_kept` & `no_pressure`）
>   **莉拉**：能在此刻把最舒服的位置找准，再好不过。这份坦诚本身就值得干一杯热茶——我们安安稳稳退回挚友席位，零遗憾、零勉强。

---

### 6.7 体面分手 · 调稳星晶，合上这一章（`rom.scene.lyra.breakup_separation` · `pair_private`）

- **触发条件**：`romance_state_is` 为 `committed_romance` / `reconciled_romance` / `mutual_interest`，由任一方提出和平结束恋爱。
- **核心保证**：零责难、零剧透、不离队、不卡任务、激活 `lyra_post_breakup_space`。

> 听完你慎重提出结束这段恋爱关系，莉拉掌心低悬的青蓝星晶轻轻晃了一下，旋即被她稳稳合拢在手心里，重新恢复平和的静光。她沉默了两三息，没有急着挤出完美的微笑，而是诚实流露出一点平静的涩意。
>
> **莉拉**：……说不觉得空落落，那是骗你。但我当初说过，我喜欢的是没有保证书的活人相处——既然没有保证书，就意味着无论哪一天你觉得我们不再适合做恋人，你都有权干干净净地说出来。
>
> 她抬起头，眼神清透而体面，把那份成年人的尊重守到了底。
>
> **莉拉**：好，我们把恋人这一章平静合上。你不必担心队伍、旧碑查证或者我们答应过彼此的日常：我不会消失，也不会把我们的私事泄露给营地里任何人。接下来这段日子，你想让我留在营地安静压压树叶给你留空间，还是照旧并肩跑图但退回寻常同僚分寸，都按你最不累的方式来。
>
> - **【选项 A · 保持同行，各自留出清晰的冷静距离】**（`separate_keep_traveling` -> `separated` + `lyra_post_breakup_space`）
>   **莉拉**：明白。那明天照旧各自带好行囊看路，私事暂且放一放。晚安。
> - **【选项 B · 暂时先在营地错开一阵，各自沉淀】**（`separate_camp_space` -> `separated` + `lyra_post_breakup_space`）
>   **莉拉**：也好，正好我也静下心整理这阵子的普通手记。想找我说话或者一起出发时，我就在营地火边。

---

### 6.8 尴尬重逢 · 两只铁皮杯间的半尺礼貌（`rom.scene.lyra.awkward_reunion` · `pair_private`）

- **触发条件**：`romance_enabled == true`、`romance_state_is(separated)`、满足独处隔离条件且经过冷静期后再次在营地石桌同席喝茶。

> 几日后的微雨傍晚，你在石桌旁落座。莉拉已经把热水烧开，手比脑子快地烫好了两只铁皮杯，刚要把第二只推到你手边，忽然顿住手腕，改为极规整地摆在离你半尺远的桌面上。她自己盯着那半尺礼貌距离看了两秒，忍不住极轻地笑了一声，语气卸下紧绷、带点自嘲。
>
> **莉拉**：瞧我这副如临大敌量尺子的架势——把杯子摆远半寸，倒像在折光台档案室接待初次拜访的贵客。抱歉，分开后头一回单独坐下来，确实还有点拿不准怎么说话才显得自然。
>
> 她双手捧起自己的杯子，温和看向你。
>
> **莉拉**：但我想，至少我们不用假装彼此不熟。喝口热大麦茶吧，今天火候稳，没泡苦。
>
> - **【选项 A · 轻笑接过杯子：确实还有点拘谨，但能这样诚实聊聊天挺舒服的】**（`acknowledge_awkward_reunion` -> 维持 `awkward_reunion`，打破僵局）
>   **莉拉**：嗯，把“有点拘谨”直接摆在桌上，反倒立刻不那么拘谨了。这阵子在外面跑图，有没有撞见什么古怪的新地形？
> - **【选项 B · 趁机定回长久挚友：这份别扭过去以后，我们安心做一辈子挚友吧】**（`settle_into_lifelong_friendship` -> `refused_enduring_friendship` + `lyra_friendship_kept` & `no_pressure`）
>   **莉拉**：极好。心里清亮落地，以后两只杯子摆多近都不必犯嘀咕了。敬老朋友。
> - **【选项 C · 坦白还需要更多沉淀时间：谢谢热茶，我还需要再多一点安静空间】**（`need_more_quiet_space` -> 保持 `separated` + 延续 `lyra_post_breakup_space`）
>   **莉拉**：完全明白，我绝不催你。这壶茶留在这儿温着，你慢慢喝。

---

### 6.9 可选双向和解 · 明知曾走岔，仍愿重新开口问（`rom.scene.lyra.mutual_reconciliation` · `pair_private`）

- **触发条件**：`romance_enabled == true`、`romance_state_is(awkward_reunion)` 或 `separated`、冷静期已满、`trust >= 60, respect >= 55, safety >= 55, frustration <= 25`。
- **核心保证**：严格双向自愿（`requires_mutual_consent: true`，`consent_basis: "mutual_choice"`）；绝不抹除分开的记忆，诚实重商边界。

> 炉火宁静的夜晚，莉拉翻开《普通日子小抄本》新的一页，却把分开那段时间记下的几行字原样留着，没有撕掉也没有涂改。
>
> **莉拉**：分开后我没把那段日子撕掉，因为那也是我们真真切切走过的一段路。安静想透之后我明白，之前我还是偶尔会悄悄退回礼貌外壳里，把话咽下去半截。这些天重新和你像普通朋友那样喝茶看雨，我发现那份喜欢并没有褪掉，反而比从前更踏实、更不怕直说。
>
> 她合上小抄本，目光清朗平等，不带一丝催逼。
>
> **莉拉**：但复合绝不能由我一厢情愿定夺。如果你觉得现在这样当挚友最自在，我真心珍惜；如果你也同样认真想过，愿意带着我们各自学到的分寸，重新以恋人的身份一起往下写这一页——我想亲耳听你回答。
>
> - **【选项 A · 双向同意复合：我也认真想过了，不抹掉过去，带着更坦诚的约定重新在一起】**（`mutual_reconcile_romance` -> `reconciled_romance` + `rel_stage: committed_partner`，`consent_basis: "mutual_choice"`，清除 `lyra_post_breakup_space`）
>   **莉拉**：好。那我们把分开的那一页留作提醒，从今天这页重新落笔——往后无论高兴还是疲惫，谁都不许再闷着猜，直接开口问。真好，还能再牵回你的手。
> - **【选项 B · 选择止步于长久挚友：我很感激这份坦诚，但作为挚友同行会让我们更长久】**（`choose_enduring_friendship` -> `refused_enduring_friendship` + `lyra_friendship_kept` & `no_pressure`）
>   **莉拉**：这是一个同样温柔而清醒的决定。能走过聚散依然彼此托付信任，这样的挚友本就千金难换。来，续一杯热麦茶吧。

---

### 6.10 中途干净关闭浪漫 · 收好星图，回到最安心的留白席位（`rom.scene.lyra.midrun_romance_disable` · `pair_private`）

- **触发条件**：玩家中途将 `romance_enabled` 设为 `false`。
- **核心保证**：零愧疚、零失落施压、保住全部任务、奖励与同队资格；`consent_basis: "global_toggle_off"` -> `disabled_by_player`。

> 营地提灯温柔地亮着。莉拉替你倒满一杯温热大麦茶，神情从容清亮，仿佛刚刚只是合上一本不急着读的闲书，没有半分委屈或冷淡。
>
> **莉拉**：把浪漫这一栏收起来，安安心心只谈同行、查碑和过日子？完全可以，而且我一点也不觉得少了什么。我们一起走过的雨夜、改写过的扉页、还有你在我发慌时帮我新泡的那壶肉桂茶，从来不靠某一种身份头衔才作数。
>
> 她把那枚细羽蕨叶星边书签夹回普通小抄本，笑意温和坦荡。
>
> **莉拉**：往后我就安安稳稳守在你最舒心的挚友位置。所有手头的线索、约定和同行资格分毫不减——茶还热着，明早想去哪儿，咱们照旧说走就走。
>
> - **【选项 A · 安心应下：谢谢你莉拉，这样真的特别轻松】**（`confirm_disable_cleanly` -> `disabled_by_player` + `lyra_romance_disabled`）
>   **莉拉**：轻松自在，本来就是长途同行最重要的事。喝茶吧。
> - **【选项 B · 静静喝完这杯热麦茶】**（`quiet_disable_closure` -> `disabled_by_player` + `lyra_romance_disabled`）
>   **莉拉**：嗯，听会儿风声也好。

---

### 6.11 持久边界记忆与反刷礼校验 · 我记得那条线，绝不越半步（`rom.scene.lyra.boundary_memory_check` · `pair_private`）

- **触发条件**：激活 `lyra_friendship_kept` / `no_pressure` / `lyra_pace_slowdown` 后，玩家再次频繁送礼或以试探口吻询问浪漫可能。

> 见你又捧来一整叠珍稀抄本与干花并试探着提起从前的暧昧话头，莉拉温和一笑，把过于贵重的典籍抄本轻轻推回你手边，只接过一片普普通通、边缘还沾着露水的细羽蕨叶。
>
> **莉拉**：这份贵重抄本你留着换补给或收进藏书箱吧，我不能拿它当别的心意收下。你之前划下的那条挚友界限我一直记得很清楚——我不会因为礼物越送越多就打破约定去试探你，也不会把朋友之间的来往算成感情筹码。
>
> 她把那片普通的细羽蕨叶妥帖夹进木板压叶夹，眼神干净柔和。
>
> **莉拉**：这片叶子我当老朋友顺手捎的小礼物收下，刚好补齐压叶夹最后一块空位。除非哪一天你是自己深思熟虑、主动提出想撤回旧边界重新认识，否则我永远为你守住这份清净自在的友谊。
>
> - **【选项 A · 轻松一笑：只是顺手带给朋友的，压叶夹刚好用得上就好】**（`keep_boundary_warmly`）
>   **莉拉**：嗯，这样最舒服。来，刚烘好的大麦粒特别香，分你半杯。
> - **【选项 B · 玩家主动撤回旧边界：我认真想过很久，想撤回之前的限制，重新给彼此顺其自然的可能】**（`player_voluntarily_reopens_dialogue`，仅 `romance_enabled == true` 时可见 -> 清除 `lyra_friendship_kept` & `no_pressure`，回到中性 `friendship_only`，绝不跳过步骤直跳恋人）
>   **莉拉**：既然是你自己清醒思量后的主动决定，我尊重这份变化。那我们一样不急着跳步，先回到最寻常的相处里慢慢看，任何时候想停下来都随时算数。

---

### 6.12 完整挚友高光 · 《普通日子小抄本》互换的一页（`rom.scene.lyra.friendship_payoff` · `party_present`）

- **触发条件**：`rel_stage_is(lifelong_friend)` 或 `trust >= 78, respect >= 74, safety >= 72`；**100% 独立于 `romance_enabled`**，与 `quest.lyra.ch08_ending_friendship` 完整呼应。
- **地点与道具**：晴朗微风的营地火堆边；《普通日子小抄本》、普通蓝黑防水炭墨、细羽蕨叶星边书签、两只磕了小沿的旧铁皮杯。

> 自书星图安静合拢在远处箱盖上，今晚的主角只有那本用粗棉线手缝的《普通日子小抄本》。莉拉用极普通的蓝黑防水墨水在最后一张活页上写完一行小字，小心撕下留给自己的一半，把另一半推到你面前，旁放着那截削得很短的紫灰铅笔。
>
> **莉拉**：我刚才算了一下，这本小抄本记的净是些折光台绝不会归档的“没用小事”——哪条河谷的青蛙跳得最准、哪回泡肉桂茶忘了控火苦得咱俩一起皱眉、还有哪天你一声不吭把屋顶补好、我坐在台阶上安静缝完了斗篷金边。
>
> 她端起温热的铁皮杯，眼底带着彻底卸下孤独之后的清澈笑意。
>
> **莉拉**：我曾经找了六年“我从哪儿来”，到头来却是在你身旁明白了一件更实在的事：人这一生能碰上一个不用解释沉默、不会逼你交出底牌、也不必用任何多余名分去捆绑的终身挚友，本身就是最稳固的归处。这半页留给你，写一句你最想记下的普通小事吧——以后哪怕我们各自在世界的两端忙活，翻开它就知道还有人替自己烫着第二只杯子。
>
> - **【选项 A · 用紫灰铅笔在纸页写下一件共同经历的平凡小事并交换夹好】**（`exchange_ordinary_day_note` -> 写入 `party_present` 共享回忆）
>   **莉拉**：字迹真好看，而且挑的竟然是那回烤栗子差点烤焦的蠢事——好，这半页我妥妥夹在细羽蕨叶星边书签旁边，这辈子都丢不了。
> - **【选项 B · 不必落笔，轻轻碰杯后并肩安静看十五分钟晴朗夜空】**（`silent_starlit_friendship`）
>   **莉拉**：留白也写得极好。今晚的风很静，咱们就这么坐一会儿吧，老朋友。

---

## 七、完整端到端实演轨迹（Worked Examples）

### 轨迹 A（艾莉娅）：完整纯挚友 + 婉拒 + 持久边界记忆 + 反刷礼防线 + 等价终局

1. **前置共历建立**：玩家在当前存档完成艾莉娅个人线第四章真诚修复（`flag.rom.aria.evidence_bond_earned = true`），七轴达标（`trust=62, familiarity=52, respect=58, safety=58, affection=50, frustration=6`），`romance_enabled = true`。
2. **隐约试探触发**：在营地避雨棚触发 `rom.scene.aria.uncertain_signal`（`witness_scope: pair_private`，`shareable_in_group_banter: false`，艾姆柏与莉拉自动在 10 格外忙各自手头活）。
3. **玩家明确婉拒**：玩家选择 `clarify_pure_friendship_now`（或随后进入 `rom.scene.aria.player_refuses_advance`）：
   - 确定性执行 `set_romance_state(char.aria, "refused_enduring_friendship", consent_basis="unilateral_refusal_or_end")`；
   - 同步激活 `set_boundary(char.aria, "rom.boundary.aria_friendship_boundary", active=true)` 与 Suite 3 跨同伴哨兵 `set_boundary(char.aria, "rom.boundary.no_pressure", active=true)`；
   - **零数值惩罚**：`trust`/`respect`/`safety` 不降反稳（不增 `frustration`），`rel_stage` 保持 `trusted_confidant` 并继续自然迈向 `lifelong_friend`。
4. **反刷礼与零重复施压检验**：
   - 次日玩家尝试连续赠送 5 块稀有矿石/烤麦饼：`rel.rule.gift_diminishing_returns` 在第 3 次起截断为 `+0`；
   - 任何系统或事件企图调用 `set_romance_state(char.aria, "mutual_interest", ...)` 均被本地状态机硬拦截（`applied: false, blocked_reason: "refusal_boundary_active"`）；
   - 触发 `rom.scene.aria.boundary_memory_check`，艾莉娅笑着退回贵重矿石、收下干艾草叶并明确保证永不借收礼试探。
5. **群聊隐私隔离验证**：当晚三人营地闲聊触发 `batched_group_llm`（`party.rule.privacy_shared_context_filter`），上述 `pair_private` 试探与婉拒记忆 `dyn.mem.aria_rom_boundary_kept` 被严格剥离出共享上下文，艾姆柏与莉拉**完全不知情也绝不提及**。
6. **等价完整挚友回报**：玩家正常完成 Ch.8 `quest.aria.ch08_open_horizon_choice -> quest.aria.ch08_ending_friendship` 与 `rom.scene.aria.friendship_payoff`（`party_present`），获得完全同阶的 `prop.aria_brass_compass`（幂等键 `reward:aria.ch08.master_keepsake:v1`）与《无尽图共绘者》称号（幂等键 `reward:aria.ch08.ending_title:v1`），情感与实用回报零缩水。

---

### 轨迹 B（艾姆柏）：开放协议恋爱 -> 体面分手 -> 尴尬重逢 -> 双向和解 -> 中途关闭浪漫开关

1. **双向确认与开放协议**：
   - `rom.scene.ember.uncertain_signal` -> `rom.scene.ember.mutual_confession`（`confirm_mutual_romance` -> `mutual_interest`，`consent_basis: "mutual_choice"`）-> `rom.scene.ember.consent_touch`（确认炉火边牵手偏好）-> `rom.scene.ember.relationship_agreement`（选择 `agree_open_bond`，写入 `flag.rom.ember.agreement_open_bond = true`；若玩家同时与莉拉处于知情同意的开放联结，两人各自独立演进，零吃醋脚本与扣分）。
   - 完成 Ch.8 `quest.ember.ch08_ending_romance` 进入 `committed_romance` / `committed_partner`。
2. **体面分手不毁任务**：
   - 此时世界主线 `quest.world.ch04_sealer_audit` 正在进行。玩家在 `rom.scene.ember.breakup_separation` 选择 `separate_keep_party`：
   - 状态确定性迁入 `separated`（`consent_basis: "unilateral_refusal_or_end"`），写入 `rom.boundary.ember_post_breakup_space`；
   - `quest.world.ch04_sealer_audit` 保持 `active`，`char.ember` 保持 `active_follower`（或按玩家选择自由切至 `at_camp`），已领奖励与灰炉镇图纸分毫不损。
3. **非法单方面复合拦截 -> 尴尬重逢 -> 双向和解**：
   - 若企图以 `consent_basis: "unilateral_refusal_or_end"` 直接拉回 `reconciled_romance`，确定性引擎硬拒绝（`blocked_reason: "requires_mutual_choice"`）；
   - 冷静冷却后触发 `rom.scene.ember.awkward_reunion`（姜丝梨汤的真实微尬与温和化冰）-> 双方均意愿重聚时触发 `rom.scene.ember.mutual_reconciliation`（`mutual_reconcile_romance`，`requires_mutual_consent: true`，`consent_basis: "mutual_choice"`）-> 成功迁入 `reconciled_romance` 并清除 `ember_post_breakup_space`。
4. **中途关闭浪漫开关（`romance_enabled = false`）**：
   - 玩家在存档中途决定专注建造与探险，将全局 `romance_enabled` 设为 `false`：
   - 确定性触发 `rom.scene.ember.midrun_romance_disable` -> `set_romance_state(char.ember, "disabled_by_player", consent_basis="global_toggle_off")` + `set_rel_stage(char.ember, "lifelong_friend")` + `set_boundary(char.ember, "rom.boundary.ember_romance_disabled", active=true)`；
   - 此后对任意同伴（含未进入过恋爱的莉拉）的任何恋爱推进尝试均被硬拦截（`blocked_reason: "romance_disabled"`）；所有主线、个人章、奖励、同队资格 100% 完好，零愧疚提示。

---

## 八、跨系统对齐矩阵与 Wave 4 表现挂钩

### 1. 与 Wave 2 个人终局的 1:1 机械等价与边界对齐表

| 同伴 | 浪漫路由 ID | Wave 2 个人抉择与双轨终局 | Wave 2 冻结边界 ID（本文件 1:1 注册） | 挚友 vs 恋爱共享幂等奖励键（零数值差） |
|---|---|---|---|---|
| **艾莉娅** | `rom.route.aria` | `quest.aria.ch08_open_horizon_choice` -> `ch08_ending_friendship` / `ch08_ending_romance` | `rom.boundary.aria_friendship_boundary` | `reward:aria.ch08.master_keepsake:v1`、`reward:aria.ch08.ending_title:v1` |
| **艾姆柏** | `rom.route.ember` | `quest.ember.ch08_the_city_that_rests` -> `ch08_ending_friendship` / `ch08_ending_romance` | `rom.boundary.ember_friendship_pace` | `reward:quest.ember.ch08_handbook:v1`、`reward:quest.ember.ch08_keepsake:v1` |
| **莉拉** | `rom.route.lyra` | `quest.lyra.ch06_ordinary_days_notebook` & `quest.lyra.ch08_unwritten_thirteenth_star` -> `ch08_ending_friendship` / `ch08_ending_romance` | `rom.boundary.lyra_friendship_kept` | `reward:quest.lyra.ch08_final_{chart,keepsake,title}:v1` |

### 2. 与 Wave 3 兄弟模块的接口对齐汇总

- **对接 `@relationship-designer`（`design/narrative-v1/relationships/relationships.json`）**：
  - 消费七轴 `rel.axis.{trust,familiarity,affection,respect,safety,curiosity,frustration}`、阶段 `rel.stage.{trusted_confidant,lifelong_friend,mutual_interest,committed_partner,estranged,reconciled}` 与规则 `rel.rule.{gift_diminishing_returns,daily_axis_cap_and_diversity,repair_boundary_respect_recovery,privacy_wall_pair_vs_banter}`；
  - 统一标志：`flag.rom.{aria,ember,lyra}.evidence_bond_earned`、`flag.rom.{aria,ember,lyra}.disclosed_to_party`、`flag.rel.{aria,ember,lyra}.gift_spam_detected`。
- **对接 `@party-designer`（`design/narrative-v1/party/party_protocol.json`）**：
  - 全部 33 个非挚友高光 `rom.scene.*` 严格声明 `pair_private`、`shareable_in_group_banter: false`、`requires_explicit_disclosure: true`，无缝接入 `party.rule.privacy_shared_context_filter` 与 `party.rule.privacy_opt_in_private_exchange`；
  - 全部 3 个 `friendship_payoff` 场景声明 `party_present`、`shareable_in_group_banter: true`，可自然成为营地共享暖心回忆。
- **对接 `@mortality-designer`（`design/narrative-v1/mortality/mortality_system.json`）**：
  - 全部 36 个 `rom.scene.*` 强制包含 `{"op": "alive", "companion": "<c>", "expected": true}`，并在死亡事件触发后彻底静默；
  - 生前 `pair_private` 告白与关系协议在同伴永久阵亡后随 `flag.mort.<c>.permanently_dead` 自动封存，绝不通过纪念碑、遗物日记或幸存者闲聊外泄（严格遵守莉拉 `strict_no_posthumous_leak`），且任何关系下均可无愧疚跳过哀悼仪式（`flag.mort.<c>.ritual_opted_out` 零惩罚）。

### 3. 给 Wave 4（`@dialogue-designer` / `@animation-director` / `@audio-director`）的建议表现挂钩

> [!NOTE]
> 为保证 Wave 3 阶段离线校验器 `run_validation.py --mode full`（`strict_refs=True`）保持 `0` 断裂引用，`romance_routes.json` 不直接硬编码尚未冻结的 Wave 4 `anim.*`/`audio.*` ID；下表为 Wave 4 注册并回绑的建议接口清单。

| 建议 Wave 4 ID | 所属领域 | 绑定道具 / 动作与声景说明 | 对应场景与隐私要求 |
|---|---|---|---|
| `anim.aria.compass_set_aside_open` | `@animation-director` | 移开压图的 `prop.aria_brass_compass`，双指摊平纸角并抬头平视 | `aria.mutual_confession` / `mutual_reconciliation`（`pair_private`） |
| `anim.aria.sleeve_tug_gentle` | `@animation-director` | 轻捏衣袖半拍后自然松开，低成本 slim 兜底为轻点头微倾 | `aria.consent_touch`（仅同意触碰后播放） |
| `anim.ember.goggles_remove_table` | `@animation-director` | 双手取下 `prop.ember_goggles` 端正搁在油布上，露出完整眼神 | `ember.mutual_confession` / `mutual_reconciliation`（`pair_private`） |
| `anim.ember.hand_pause_half_inch` | `@animation-director` | 伸手停在半寸外等待回应，收放自然无强迫感 | `ember.consent_touch`（`pair_private`） |
| `anim.lyra.atlas_close_far_end` | `@animation-director` | 解下 `prop.lyra_self_writing_atlas` 反扣于木凳远端，收敛 `prop.lyra_star_crystal` | `lyra.mutual_confession` / `relationship_agreement`（`pair_private`） |
| `anim.lyra.mug_slide_polite_gap` | `@animation-director` | 烫好两只铁皮杯，把第二只顿住半拍后端正放于半尺礼貌距离 | `lyra.awkward_reunion`（`pair_private`） |
| `audio.sfx.camp_tea_pour_quiet` | `@audio-director` | 暖壶倾倒与旧铁皮杯轻碰微响（遵守全局静音开关） | 三人 `uncertain_signal` / `awkward_reunion` / `friendship_payoff` |
| `audio.amb.hearth_embers_soft` | `@audio-director` | 低音量炭火轻爆与棚外细雨留白床音，绝不用煽情弦乐强推气氛 | 全部 `pair_private` 私密对话与静默节拍 |
| `dlg.{aria,ember,lyra}.private_warmth_guard` | `@dialogue-designer` | 伴侣独处日常短句（<=48 字头顶气泡），强制 `pair_private` 与 `no_repeated_pressure` | 确认关系后营地独处闲聊，禁入 `dlg.multi.*` |
