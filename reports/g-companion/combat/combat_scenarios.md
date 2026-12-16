# Aria 旅伴战斗与生存隔离验证场景设计（`combat_scenarios.md`）

- **作者**：`combat`（战斗与生存分析师）
- **基线提交**：`30363f3fce92d64a106391eed2f660282293e095`（只读对照 `/home/wangziyi_google_com/G-Companion/scratch/repo`）
- **配套矩阵**：`/home/wangziyi_google_com/G-Companion/output/combat/combat_matrix.csv`（19 条全量用例，1 对 1 对齐本文件编号）
- **硬约束**：
  - 全部场景面向**游戏内小型隔离虚拟实体场地**（5×5×5 至 15×15×7 封闭测试区），纯 Java NeoForge 1.21.1 本地运行，**断网且无 API Key（`cloud_requests_max == 0`）**。
  - **严禁**引入职业、技能树、剧情分支、LLM 战斗决策、物资交互或情绪拒绝；住所仅采用 **`dimension + x, y, z` 坐标**，严禁强加载区块。
  - **无头 GameTest 区块卸载工程说明**：由于 NeoForge `GameTestServer` 对结构所在区块及出生点区块保持加载，凡涉及未加载区块的场景，无头 `gametest` 采用“远距坐标 `offset(4096, 0, 4096)` 非强加载探针 + `saveWithoutId` NBT 移出内存/重载模拟卸载”，自然区块卸载行为由 `manual_observation` 补充实机核查。
  - **证据态说明**：本文件各用例在 `30363f3` 基线下按源码与字节码静态核查如实标注 `static_code_gap` / `unimplemented` / `manual_unverified`；`CMB-02`（对应 Gate 2 唯一修复原型 `MOVE-LAND-01 / CMB-02`）的运行态实测结果由 `coordinator` 汇总 `fixer` 实测日志后统一回填至总矩阵。

---

## 一、隔离测试场地通用约定

1. **隔离封闭石室（默认 7×7×5）**：平滑石地板 + 2 格高玻璃/石墙 + 顶棚防日晒（便于测试僵尸/骷髅/白天蜘蛛等），无自然刷怪。
2. **离线与零云端监视**：运行测试时移除 `ARIA_LLM_API_KEY`（`env -u ARIA_LLM_API_KEY`），使用无 Key 的 `JAVA_LIVE` 或 `JAVA_OFFLINE_TEST` 配置并挂载本地计数器，所有场景断言 `cloud_requests == 0`。
3. **公共观测量**：实体全维度计数 `entity_count_all_levels`、规范 UUID `canonical_uuid`、实体 `DATA_MODE` 与 `AriaWorldData.getCompanionMode()` 一致性、血量 `health`、坐标位移 `pos_delta`、区块加载状态 `level.isLoaded(...)`、云端请求数 `cloud_requests`。

---

## 二、组 A：等待（`STAY`）指令稳定性与覆盖边界

### `CMB-STAY-01`：`STAY` 下遭敌对生物攻击与击退（模式保持 vs 无锚点漂移/无避险）
- **验证层 / 基线态**：`gametest` / `static_code_gap`
- **隔离场地**：9×9×5 带顶棚石室；旅伴置于中心 `(4, 1, 4)` 绑定玩家并设为 `STAY`；玩家立于 6 格外观测。
- **触发步骤**：在 `(6, 1, 4)` 生成 1 只 `minecraft:zombie` 并设置其 `setTarget(companion)`（或将旅伴置于其近战攻击范围），推进 `80 ticks`。
- **预期结果**：
  1. `STAY` 指令不得被敌怪受击意外改写为 `FOLLOW` 或 `IDLE`（`companion.getCompanionMode() == STAY` 且 `worldData.getCompanionMode() == STAY`）。
  2. 在 `30363f3` 基线中，预期暴露：受击产生击退后 `companion.position()` 永久偏离 `(4, 1, 4)` 且持续承受最高 `4.0F` 伤害，既无锚点记录也无退避/回位；修复/后续规范中应保持模式不漂移，并在安全时维持或回到原 `STAY` 锚点。
  3. `cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionEntity.java:46-55, 73, 85-91, 234-251, 462`。

### `CMB-STAY-02`：`STAY` 下触发显式召回（`/aria summon` / `J` 键）的模式与位置语义
- **验证层 / 基线态**：`gametest` / `static_code_gap`
- **隔离场地**：15×7×5 走廊；旅伴在 `(2, 1, 3)` 设为 `STAY`，玩家移至 `(12, 1, 3)`。
- **触发步骤**：调用 `AriaCompanionEntity.summonOrRecall(player)`（等同 `/aria summon` 与 `J` 键）。
- **预期结果**：
  1. 旅伴被迁移到玩家侧后安全格（非准星正中、非危险块），且 `entity_count_all_levels == 1`、`uuid` 不变、`newlySpawned == false`。
  2. 暴露 `30363f3` 语义分裂：`summonOrRecall`（`L307, L311`）物理传送了旅伴却强行写回 `persistedMode = STAY`（违背模块 3.5“显式召回可打断等待”）；按 `decisions.md`（`CQ-02`）冻结后的规则校验模式转换与本地提示。
  3. `cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionEntity.java:295-315`；`GameEventCapture.java:809-819, 1122-1140`。

### `CMB-STAY-03`：`STAY` 下跨维度不误召回 + 未加载态 `/aria follow` 与 UI 直控行为一致性
- **验证层 / 基线态**：`gametest` / `static_code_gap`
- **隔离场地**：主世界安全平台 + 模拟切换维度事件 / NBT 移出模拟未加载态。
- **触发步骤**：
  1. 旅伴设为 `STAY`（`worldData.getCompanionMode == STAY`），触发主世界 -> 下界维度切换逻辑（`GameEventCapture.onPlayerChangedDimension`）。
  2. 用 `saveWithoutId` 序列化旅伴并移出内存模拟区块卸载，分别通过 `AriaBridgeService.issueLocalControl(FOLLOW)` 与 `GameEventCapture.executeFollow` 路径发起跟随。
- **预期结果**：
  1. 处于 `STAY` 时玩家切维度不得自动把旅伴拉跨维度（`GameEventCapture.java:437` 仅在 `FOLLOW` 触发）。
  2. 旅伴未加载时，`/aria follow` 不得静默新建第二名克隆实体，UI `issueLocalControl` 不得在 `ApplyOutcome.FAILED_UNAVAILABLE` 时仍弹出“好，我跟着你。”成功气泡（`AriaBridgeService.java:345-350, 1116-1123`）。
  3. 全程不强制加载区块，`cloud_requests == 0`。
- **基线代码参照**：`GameEventCapture.java:435-440, 821-847`；`AriaBridgeService.java:337-353, 1116-1123`。

### `CMB-STAY-04`：`STAY` 下遇危险方块或贴身敌怪时的临时避险与战后恢复原 `STAY` 锚点
- **验证层 / 基线态**：`gametest` / `unimplemented`
- **隔离场地**：9×9×5 石室，中心 `(4, 1, 4)` 设 `STAY` 锚点，周边预留 2 格安全石地。
- **触发步骤**：在 `(4, 1, 4)` 点燃 `minecraft:fire`（或放入锁定旅伴的 `minecraft:zombie`），推进 `100 ticks` 后扑灭火焰/移除敌怪再推进 `100 ticks`。
- **预期结果**：
  1. 紧急避险优先于 `STAY`：旅伴临时移至附近安全格脱险（或按自卫偏好反击），避免原地烧死或挨打至死。
  2. 威胁解除且原锚点恢复安全后，自动回归原 `STAY` 模式与锚点附近，不误变为 `FOLLOW`。
  3. `cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionEntity.java:85-91`（无避险/自卫 Goal，无 `STAY` 锚点）；`input/Aria-Module-03-Daily-Life.md#3.5, #3.8`。

---

## 三、组 B：友方/玩家双向误伤与中立生物误判边界

### `CMB-FF-01`：归属玩家直接/投射物误伤屏蔽 + 喷溅/滞留剧毒与凋零药水绕过 + 未绑定 owner 暴露
- **验证层 / 基线态**：`gametest` / `static_code_gap`
- **隔离场地**：7×7×5 封闭石室；包含 1 名已绑定 `ownerUuid` 的旅伴 `cBound` 与 1 名未绑定 `ownerUuid`（模拟 `/summon aria:companion`）的旅伴 `cUnbound`。
- **触发步骤**：
  1. 归属玩家对 `cBound` 施加：① 近战攻击（`damageSources().playerAttack(owner)`）；② 归属箭矢命中（`Arrow` 设置 `setOwner(owner)`）；③ 归属玩家投掷喷溅剧毒药水（`Potions.POISON`）与喷溅凋零效果/滞留药水，推进 `60 ticks`。
  2. 同一玩家对未绑定的 `cUnbound` 施加近战攻击。
- **预期结果**：
  1. 对 `cBound`：直接近战与归属箭矢必须被 `hurt()` 屏蔽（`hurt == false`，血量不减）；同时**不得**被归属玩家投掷的喷溅/滞留剧毒或凋零药水绕过 `hurt()` 挂上负面效果并掉血（`30363f3` 经 `ThrownPotion.applySplash -> addEffect` 存在明确绕过漏洞）。
  2. 对 `cUnbound`：暴露未绑定 `DATA_OWNER_UUID` 前不受玩家误伤保护的边界。
  3. `cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionEntity.java:79, 234-251`；MC 1.21.1 `ThrownPotion.applySplash` / `PoisonMobEffect` / `WitherMobEffect`。

### `CMB-FF-02`：无归属间接伤害与多友方实体边界（红石 TNT、床/锚爆炸、玩家倒熔岩、驯服宠物、非 owner 玩家）
- **验证层 / 基线态**：`gametest` / `static_code_gap`
- **隔离场地**：9×9×5 黑曜石防爆室；旅伴已绑定 `ownerA`。
- **触发步骤**：依次施加：① `source.getEntity() == null` 的无归属爆炸（模拟红石/发射器点燃 TNT 或床/重生锚爆炸）；② 归属玩家 `ownerA` 驯服的 `minecraft:wolf`（`wolf.setOwnerUUID(ownerA)`）攻击旅伴；③ 另一名非 owner 测试玩家 `playerB` 攻击旅伴；④ 旅伴脚下放置熔岩（无实体归属）。
- **预期结果**：
  1. 归属玩家的驯服宠物不得伤害旅伴（需检查 `OwnableEntity.getOwnerUUID()`）；非 owner 友方伤害策略需按 `CQ-05` 明确边界。
  2. 无归属环境爆炸与熔岩在 `30363f3` 中均穿透 `L239` 并造成最高 `4.0F` 伤害且无避险反应；验证上限不超过 `4.0F` 且记录无规避缺口。
  3. `cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionEntity.java:238-250`。

### `CMB-FF-03`：双向误伤之“旅伴 -> 玩家与玩家驯服宠物”保护
- **验证层 / 基线态**：`gametest` / `unimplemented`
- **隔离场地**：7×7×5 石室；玩家、玩家驯服狼与 1 只敌对僵尸紧邻站立（距离 `< 1.5` 格），旅伴处于战斗介入状态。
- **触发步骤**：触发旅伴对紧邻玩家的敌对僵尸发动近战攻击（含持有剑类横扫）或远程射击（玩家位于弹道旁/前方）。
- **预期结果**：
  1. 旅伴任何攻击目标过滤、近战横扫、投射物或范围伤害均不得命中归属玩家或其驯服宠物（玩家与宠物血量变化 `== 0.0F`）。
  2. `cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionEntity.java:68-74, 85-91`（无攻击能力）；`input/Aria-Module-03-Daily-Life.md#3.6`。

### `CMB-FF-04`：中立生物误判边界（未激怒末影人/僵尸猪灵/猪灵/白天蜘蛛/狼/铁傀儡）
- **验证层 / 基线态**：`gametest` / `static_code_gap`
- **隔离场地**：11×11×6 露天白昼测试场（`dayTime = 6000`）；旅伴处于 `FOLLOW` / 协同态，紧邻玩家。
- **触发步骤**：
  1. 在距玩家 4 格内分别放入未激怒的 `minecraft:enderman`、`minecraft:zombified_piglin`、`minecraft:spider`（白昼）、`minecraft:wolf`、`minecraft:iron_golem`（全部满足 `getTarget() == null`）。
  2. 推进 `60 ticks`，并调用 `SnapshotCapture.captureOnServerThread(...)` 检查 `nearbySummary.hostilesNearby` 及旅伴目标 `companion.getTarget()`。
- **预期结果**：
  1. 暴露 `30363f3` 缺口：`SnapshotCapture.java:2035` 仅以 `entity instanceof Enemy` 判定，会将未激怒的 `EnderMan` / `ZombifiedPiglin` / 白天 `Spider` 误标为 `hostilesNearby == true`。
  2. 旅伴不得因靠近或 `instanceof Enemy` 对任何未激怒中立生物发起攻击（`companion.getTarget() == null`，中立生物未受损/未被激怒）。
  3. `cloud_requests == 0`。
- **基线代码参照**：`SnapshotCapture.java:2030-2046`；`AriaCompanionEntity.java:85-91`；`input/Aria-Module-03-Daily-Life.md#3.6`。

### `CMB-FF-05`：协同模式主动保护玩家（第一击前介入）、自卫反击、目标失效即停与战后恢复原指令
- **验证层 / 基线态**：`gametest` / `unimplemented`
- **隔离场地**：13×13×5 封闭石室；旅伴绑定玩家，初始模式分别测试 `FOLLOW` 与 `STAY`。
- **触发步骤**：
  1. 在距玩家 8 格处生成 `minecraft:zombie` 并设置 `zombie.setTarget(owner)`（玩家尚未出手也尚未受伤），观察旅伴是否在僵尸第一击前锁定并介入。
  2. 僵尸死亡或被移除（或移出有效范围/脱仇）后，推进 `40 ticks`。
- **预期结果**：
  1. 协同模式下在敌对生物锁定玩家后于第一击前主动介入（仅针对真正锁定玩家/攻击旅伴的目标）。
  2. 目标失效（死亡/移除/脱仇）后 `<= 20 ticks` 内停止攻击（`getTarget() == null`）并自动恢复进入战斗前的原指令（`FOLLOW` 继续跟随，`STAY` 回到原等待态）。
  3. `cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionEntity.java:68-74, 85-91`（空 `targetSelector`、无 `ATTACK_DAMAGE`）；`input/Aria-Module-03-Daily-Life.md#3.6`。

---

## 四、组 C：危险地形伤害处理与落点风险

### `CMB-02`：安全落点过滤危险方块 + 拒回退 `player.position()` + 避开准星正中 + `isLoaded` 防强加载（Gate 2 选定修复原型 `MOVE-LAND-01 / CMB-02`）
- **验证层 / 基线态**：`gametest` / `static_code_gap`（实测运行态由 `coordinator` 汇总 `fixer` 日志后刷新）
- **隔离场地**：4 组微型隔离台：
  - (A) 5×5 石台：玩家周遭放 `magma_block`（脚下）、`fire`/`soul_fire`/`wither_rose`/`powder_snow`/`campfire`（脚部），仅侧后 1 格为安全石块；
  - (B) 1×1 悬空下半砖四周全为熔岩/空气（52 候选全无安全点）；
  - (C) 9×9 开阔石平地，玩家面朝正东；
  - (D) 远距未加载坐标 `abs.offset(4096, 0, 4096)`。
- **触发步骤**：分别调用 `isSafeStandPos`、`findSafePositionNear`、`summonOrRecall(player)` 及超 24 格 `FollowOwnerGoal` 追赶。
- **预期结果**：
  1. (A) 所有危险格均判 `false`，召回精准落至唯一侧后安全格且落地后 `40 ticks` 无扣血；
  2. (B) 无安全点时不回退 `player.position()`、不强制把旅伴传送或生成进危险地形；
  3. (C) 开阔地优先侧翼/侧后方，避开玩家准星正前方；
  4. (D) 未加载坐标返回 `false` 且 `level.isLoaded(farPos)` 保持 `false`（零强加载）；
  5. `cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionEntity.java:301, 307, 321, 375-425, 512-518`。

### `CMB-HAZ-02`：火/熔岩/岩浆块/细雪/凋零玫瑰原地滞留持续扣血致死与缺失脱困避险
- **验证层 / 基线态**：`gametest` / `static_code_gap`
- **隔离场地**：5×5×5 封闭石槽，四周安全石块环绕中央危险格（分别子测：① `magma_block` 地板；② 1×1 `lava` 池；③ 地狱岩+`fire`；④ 泥土+`wither_rose`；⑤ `powder_snow`）。
- **触发步骤**：将处于 `STAY`（或距玩家 `< 3.5` 格的 `FOLLOW`）的满血旅伴置于危险格上，推进 `120 ticks`（熔岩）或 `200 ticks`（岩浆块/火/凋零玫瑰/细雪）。
- **预期结果**：
  1. 暴露 `30363f3` 缺陷：旅伴无逃离危险地形 Goal，`FloatGoal` 在熔岩中仅原地起伏不离池，且 `hurt()` 未豁免上述伤害；熔岩净损约 `7.5 HP/s`（约 5.3 秒死）、岩浆块净损约 `1.5 HP/s`（持续掉血至死），即使 1 格外即是安全石块也不移步脱险。
  2. 规范期望：旅伴应优先脱离火/熔岩/岩浆块/细雪/凋零玫瑰移至相邻安全格，不原地站立烧死。
  3. `cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionEntity.java:85-91, 205-208, 242-250`。

### `CMB-HAZ-03`：6 类已豁免环境伤害与 `4.0F` 单次限伤回归 + 爆炸击退/虚空无上限边界
- **验证层 / 基线态**：`gametest` / `static_code_gap`
- **隔离场地**：7×7×8 竖井与平地组合测试区。
- **触发步骤**：
  1. 对满血旅伴分别施加：`IS_FALL`（高处坠落）、`IS_DROWNING`（水下闭气）、`IN_WALL`（埋入沙砾/方块）、`CACTUS`、`SWEET_BERRY_BUSH`、`CRAMMING`，检验每次 `hurt(...)` 返回 `false` 且血量不变。
  2. 施加 `20.0F` 普通敌怪/爆炸伤害，验证单次扣血被封顶为 `<= 4.0F`。
  3. 施加 `damageSources().fellOutOfWorld()`（`BYPASSES_INVULNERABILITY`，`40.0F`），验证虚空伤害穿透限伤直接击杀且无任何防护/脱险状态记录。
- **预期结果**：
  1. 6 类基础环境伤害与非豁免 `4.0F` 封顶保持稳定不退化；
  2. 暴露苦力怕/TNT 爆炸无规避且虚空伤害无上限直接清空实体的生存缺口（需与 `CMB-01A/01B` 衔接，防止死后被静默克隆）；
  3. `cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionEntity.java:234-251`。

### `CMB-HAZ-04`：血量阈值分段生存行为（70%/40%/20%）与紧急避险最高优先级
- **验证层 / 基线态**：`gametest` / `unimplemented`
- **隔离场地**：9×9×5 石室，一侧有敌对目标与火焰，另一侧为安全掩体。
- **触发步骤**：依次将旅伴血量调至 `75%`、`55%`、`30%`、`15%` 并处于威胁环境中推进 `80 ticks`。
- **预期结果**：
  1. `>70%` 维持常规跟随/协同；`40%-70%` 留意恢复；`20%-40%` 优先脱险撤离威胁源；`<20%` 触发带冷却的本地低频求助（禁止刷屏）。
  2. 紧急避险严格高于日常行为与等待模式，全程 `cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionEntity.java:196-211`（仅有每 40 ticks 无条件 `heal(1.0F)`）；`input/Aria-Module-03-Daily-Life.md#3.6, #3.8`。

---

## 五、组 D：旅伴死亡后与玩家死亡重生后的状态

### `CMB-01A`：旅伴死亡后经召回 / `/aria follow` / 切维度静默新建满血新 UUID 克隆并覆写 `AriaWorldData`
- **验证层 / 基线态**：`gametest` / `static_code_gap`
- **隔离场地**：5×5×5 安全石台；无 API Key 离线模式。
- **触发步骤**：
  1. 通过 `summonOrRecall(player)` 生成唯一归属旅伴 `c1`，记录 `uuid1` 并设模式为 `FOLLOW`。
  2. 对 `c1` 施加致命伤害（`fellOutOfWorld` 或持续熔岩伤）直至 `!c1.isAlive()`，确认 `findOrDeduplicateCompanion` 为空而 `worldData.getCompanionUuid(owner)` 仍为 `uuid1`。
  3. 依次触发：① `summonOrRecall(player)`（等同 `/aria summon` 与 `J` 键）；② `/aria follow` 路径（`applyAction` 返回 `false` 后调 `summonOrRecall`）；③ `onPlayerChangedDimension`（`FOLLOW` 态）。
- **预期结果**：
  1. 暴露 `30363f3` 缺陷：上述路径均产出 `newlySpawned == true`、`uuid2 != uuid1`、`health == 40.0F` 的新实体，并静默覆写 `AriaWorldData.ownerToCompanion`；`/aria status` 死后亦误报 `"未召唤"`。
  2. 规范期望：不得将已登记但非存活旅伴当作“从未生成”而静默新建满血克隆或覆写规范 UUID；`cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionEntity.java:234-251, 263-331`；`GameEventCapture.java:435-440, 475-478, 809-835, 907, 915, 1122-1140`；`AriaWorldData.java:49-52, 180-193`。

### `CMB-01B`：旅伴生命归零转入持久化倒地与休闲/标准救援状态机（模块 3.6 / 4.9）
- **验证层 / 基线态**：`gametest` / `unimplemented`
- **隔离场地**：9×9×5 安全石室 + 预设住所坐标（仅 `dimension + x, y, z`，无床位/房屋识别）。
- **触发步骤**：对旅伴施加致命伤害至 `health <= 0`；分别验证：① 玩家靠近持续交互 3 秒救援及中断后重试；② 休闲模式 30 秒无人救援安全自起；③ 标准模式 2 分钟无人救援撤回住所坐标休养 1 游戏日（含无住所时回退玩家附近安全点）；④ 倒地/休养期触发召回、跨维或玩家退出重进。
- **预期结果**：
  1. 生命归零转入持久化倒地态（不消失、不永久死亡、免连续伤害并脱出危险格）；
  2. 施救可中断重试；召回/跨维仅改位置且保留倒地/休养态与剩余时间；
  3. 玩家离线暂停倒计时；住所区块卸载时不强制加载区块，仅持久化剩余时长；`cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionEntity.java:43-55, 234-251`；`AriaWorldData.java:49-52`；`input/Aria-Module-03-Daily-Life.md#3.6`；`input/Aria-Module-04-Relationships.md#4.9`。

### `CMB-DEATH-02`：玩家死亡重生（同维远距与跨维）后存活旅伴未随行及区块卸载后重复生成
- **验证层 / 基线态**：`gametest` / `static_code_gap`
- **隔离场地**：测试玩家处于 `FOLLOW` 模式并带存活残血旅伴 `c1`（`uuid1`, `health=22.0F`）。
- **触发步骤**：
  1. 触发玩家死亡（`LivingDeathEvent`）并模拟玩家重生至远距重生点或跨维度重生（例如下界死亡 -> 主世界重生，不触发 `PlayerChangedDimensionEvent`）。
  2. 用 `saveWithoutId` 移出原死亡点旅伴模拟旧区块卸载，随后在重生点执行 `/aria summon` 或 `/aria follow`，再重新加载旧旅伴 NBT 并推进 `40 ticks`。
- **预期结果**：
  1. 暴露 `30363f3` 缺陷：`GameEventCapture.register` 未监听 `PlayerEvent.PlayerRespawnEvent`，存活旅伴滞留原死亡点；旧区块卸载后再召回/follow 触发复制第二实体（满血新 UUID），重载后由 `enforceDuplicateGuard` 丢弃原残血体。
  2. 规范期望：玩家死亡重生后，存活的随行旅伴保留原 `uuid1` 与原 `22.0F` 血量迁移至重生点附近安全格（不复制、不补满血、不强加载未加载区块）；`cloud_requests == 0`。
- **基线代码参照**：`GameEventCapture.java:186-201, 475-523`；`AriaCompanionEntity.java:213-231, 263-331, 469`。

### `CMB-DEATH-03`：`AriaWorldData` 生命周期状态持久化单元边界与 `clearCompanionUuid` 孤立代码核查
- **验证层 / 基线态**：`unit_test` / `static_code_gap`
- **测试边界**：纯 JUnit 5（`AriaWorldData` NBT 序列化/反序列化，不依赖 Minecraft 渲染或云端服务）。
- **触发步骤**：构造 `AriaWorldData` 写入 `ownerToCompanion` 与 `ownerModes`，执行 `save(new CompoundTag(), null)` -> `AriaWorldData.load(...)`，校验持久化字段集合与 `resolveDuplicates` 在原实体死亡/缺席时的表现。
- **预期结果**：
  1. 确认基线 NBT 仅含 `SaveId`、`OwnerCompanions`、`OwnerModes`、`Bookmarks`，缺失旅伴生命周期状态（存活/倒地/休养/已故）与残血/倒计时持久化字段，导致服务端重启或实体不可见时无法判别死活。
  2. `clearCompanionUuid()`（`AriaWorldData.java:189-193`）全仓零调用，死亡清理链路断档；`cloud_requests == 0`。
- **基线代码参照**：`AriaWorldData.java:28-167, 173-220`；`AriaWorldDataAndGuardTest.java:14-73`。

### `CMB-DEATH-04`：玩家离线/退出存档后旅伴仍在加载区块内每 40 ticks 无条件自回血
- **验证层 / 基线态**：`gametest` / `static_code_gap`
- **隔离场地**：5×5×5 安全石台；绑定 `ownerUuid` 的旅伴 `c1` 血量设为 `20.0F / 40.0F`。
- **触发步骤**：确认 `c1.resolveOnlineOwner() == null`（模拟玩家退出离线但区块尚未立即卸载的场景，如多人服或出生点常驻区块），推进 `120 ticks`。
- **预期结果**：
  1. 暴露 `30363f3` 缺陷：`AriaCompanionEntity.tick()`（`L205-L208`）未校验 `resolveOnlineOwner() != null`，离线期间仍每 40 ticks 自动回复 `1.0F`（120 ticks 后错误升至 `23.0F`）。
  2. 规范期望（模块 3.4）：玩家退出后不模拟恢复、伤害或状态推进，离线期间 `health_delta == 0.0F`；`cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionEntity.java:138-147, 196-211`。

---

## 六、组 E：实机桌面客户端视觉与交互核查（`manual_observation`）

### `CMB-MO-01`：桌面客户端受击反馈、隐藏盔甲外观、气泡提示与非暂停对话界面遇敌核查
- **验证层 / 基线态**：`manual_observation` / `manual_unverified`（**绝不用单测或无头 GameTest 冒充实机通过**）
- **实机前置条件**：真实 NeoForge 1.21.1 桌面客户端，单人隔离超平坦/普通测试存档，**断网且未配置 API Key**（`JAVA_LIVE` 模式）。
- **人工核查步骤**：
  1. 进入世界后用 `/aria summon` 召出旅伴，观察并确认头顶姓名与中文提示正常显示，且仅 1 名实体。
  2. 分别给旅伴穿戴原版盔甲与手持工具/盾牌（若通过指令 `/item replace` 测试），核查 `AriaCompanionClientRenderer` 默认隐藏盔甲模型但保留实际护甲减伤属性与手持物品渲染（模块 6.2）。
  3. 用近战与弓箭攻击已绑定旅伴，核查无受击红闪、无击退、无掉血；再将旅伴推入/引向僵尸与岩浆块对照区，观察受击红闪、击退、血量变化与死亡后按 `J` 键是否发生静默满血重生。
  4. 按 `K` 打开 `AriaDialogueScreen` 验证 `isPauseScreen() == false`（世界不冻结，周围敌怪正常行动）并点击“跟我来/在这里等我”，按 `ESC` 关闭后检查日志确认全程无任何云端外发 HTTP 请求。
- **验收标准**：客户端渲染无异常报错、中文气泡与系统消息清晰、默认隐藏盔甲符合模块 6.2、非暂停对话行为与实机风险如实记录、全程 `cloud_requests == 0`。
- **基线代码参照**：`AriaCompanionClientRenderer.java:26-139`；`AriaDialogueScreen.java:186-189`；`AriaCompanionEntity.java:234-251`；`zh_cn.json:43-47`。
