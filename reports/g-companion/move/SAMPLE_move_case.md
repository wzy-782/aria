# Gate 1 最小样例：移动、落点安全与区块卸载缺陷追踪（`move`）

- **基线提交**：`30363f3fce92d64a106391eed2f660282293e095`（隔离副本 `/home/wangziyi_google_com/G-Companion/scratch/repo`）
- **运行栈边界**：纯 Java 21 + NeoForge 1.21.1（`neoforge-21.1.268`）；普通移动/跟随/等待/召回严格 **0 云端/LLM 调用**；不引入 LLM 移动决策、物资交互或情绪拒绝；「家」后续仅定义维度与坐标（`dimension + x, y, z`），不引入房屋/床位识别。
- **证据分级声明**：本 Gate 1 样例基于 `30363f3` 源码静态核对 + NeoForge 21.1.268 / MC 1.21.1 上游源码对照（`neoforge-21.1.268-sources.jar`），**尚未在实机或无头 GameTest 中执行验证**；因此基线状态如实标记为 `static_code_gap`，绝不将静态检查冒充实机运行结果。

---

## 1. 高频日常缺陷精确代码追踪：`MOVE-LAND-01`（安全落点判定失效、危险地形误判、无条件回退玩家坐标、阻挡视野正中及未检查区块加载）

### 1.1 调用链路（全链路本地执行，0 云端请求）

1. **公共注册入口**：
   - `mod/src/main/java/com/aria/companion/AriaMod.java:21-22`：`AriaMod(...)` 调用 `McRegistrationHooks.registerCommon(modEventBus, NeoForge.EVENT_BUS)`。
   - `mod/src/main/java/com/aria/companion/game/McRegistrationHooks.java:65-78`：注册 `AriaEntities.register(modEventBus)`（L71）与 `GameEventCapture`（L73–76）。
   - `mod/src/main/java/com/aria/companion/game/AriaEntities.java:20-28`：注册实体 `aria:companion`（`AriaCompanionEntity`，碰撞箱 `0.6F × 1.8F`，`eyeHeight = 1.62F`）。
2. **四条日常触发入口均汇入 `findSafePositionNear` → `isSafeStandPos`**：
   - **手动召回 `/aria summon`**：`GameEventCapture.java:795, 809-819`（`executeSummon`）→ `AriaCompanionEntity.summonOrRecall(player)`（L301）。
   - **快捷键 `J` 呼唤**：`AriaClientKeybinds.java:26-31, 52-54` → `UxClientHooks.java:135-151` → `AriaBridgeService.java:366-372`（`summonOrCallCompanion`）→ `GameEventCapture.LiveGameThreadBridge.summonOrCallCompanion`（L1122–1140）→ `AriaCompanionEntity.summonOrRecall(player)`（L301）。
   - **跨维度切图自动跟随**：`GameEventCapture.java:410-440`（`onPlayerChangedDimension`，当 `worldData.getCompanionMode(uuid) == FOLLOW` 时在 L438 调用 `AriaCompanionEntity.summonOrRecall(player)`）。
   - **跟随超距自动追赶（`>= 24` 格且玩家着地）**：`AriaCompanionEntity.java:87`（注册 `FollowOwnerGoal(this, 1.1D, 3.5F, 2.2F, 24.0F)`）→ `FollowOwnerGoal.tick()`（L512–518）直接调用 `findSafePositionNear(serverLevel, owner)` 并立即 `companion.teleportTo(safe.x, safe.y, safe.z)`。
   - 注：上述入口与直接本地跟随/停留（`GameEventCapture.executeFollow/Stay` L821–847、`AriaBridgeService.issueLocalControl` L337–353、`AriaBridgeService.sendMessage` + `ActionAllowlist.detectDirectLocalCommand` L280–291）在原生 Java 模式下均为 **0 云端调用**。

### 1.2 缺陷精确定位（`mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java`）

| 缺陷子项 | 精确位置与符号 | `30363f3` 实证代码事实 | 违背的设计约定（只读输入模块） |
|---|---|---|---|
| **D1-a：危险方块误判为安全落点** | `AriaCompanionEntity.isSafeStandPos(ServerLevel, BlockPos)`（L411–425）；对照 `AriaCompanionEntity.hurt(DamageSource, float)`（L234–251） | 仅检查 3 项：`belowState.isFaceSturdy(level, below, Direction.UP)`（L417）、`feetState`/`headState` 无流体（L420）、`feetState`/`headState` 碰撞箱为空（L423–424）。在 MC 1.21.1 上游源码中已核实：`MagmaBlock` 顶面为完整刚体（`isFaceSturdy(..., UP) == true`）且 `stepOn` 施加 `hotFloor()` 伤害；`BaseFireBlock`（`fire`/`soul_fire`）无流体且无碰撞箱；`WitherRoseBlock` 无流体且无碰撞箱；`PowderSnowBlock.getCollisionShape` 在无实体上下文（`CollisionContext.empty()`）下返回 `Shapes.empty()`（`PowderSnowBlock.java:106-122`）。`isSafeStandPos` 对上述地形均返回 `true`！而 `hurt()`（L242–249）仅免疫 `IS_FALL`/`IS_DROWNING`/`IN_WALL`/`CACTUS`/`SWEET_BERRY_BUSH`/`CRAMMING`，**未免疫** `HOT_FLOOR`、火焰、细雪冻伤与凋零，旅伴落地后持续掉血。 | 模块 2 §2.3 & 模块 3 §3.5：「选取玩家附近可站立、无明显危险且空间足够的落点」「不落进危险区域」。 |
| **D1-b：无安全落点时无条件回退 `player.position()`** | `AriaCompanionEntity.findSafePositionNear(ServerLevel, ServerPlayer)`（L375–409，特别是 **L408**）；调用点 `summonOrRecall`（L301, L307, L321）与 `FollowOwnerGoal.tick()`（L515–516） | 遍历 13 个水平偏移 × `dy ∈ {0, 1, -1, 2}`（L384–407）全部失败后，L408 直接 `return player.position();`。返回类型非 `Optional<Vec3>`，调用方无法区分「找到安全点」与「无安全点」。当玩家悬空（鞘翅滑翔/跳跃/爬梯）、在熔岩/深水中、乘船或站在悬崖/熔岩上方的 1×1 单格柱/半砖上时，`summonOrRecall`（不检查 `player.onGround()`）与 `FollowOwnerGoal` 仍会强制传送/生成至玩家脚下危险点或重叠坐标。 | 模块 2 §2.3 & 模块 3 §3.5：「若玩家正处于危险或无落脚点的环境，保留原选择/召回请求并在安全时重试，不清方块、不落进危险区域」。 |
| **D1-c：优先将旅伴放到玩家准星正前方** | `AriaCompanionEntity.findSafePositionNear`（L377–385） | L381–382 沿 `player.getLookAngle()` 计算正前方 2 格偏移 `{fwdX, fwdZ}`，并在 L384–385 将 `{fwdX, fwdZ}` 排为 `offsets[0]` 首选候选。开阔平地上几乎每次召回、切维或超距追赶都会把旅伴直接放进玩家视野正中与施工准星位置。 | 模块 3 §3.5：「避让玩家准星、落脚点、施工位置与窄门」「尽量避开视野正中」。 |
| **D1-d：未校验世界边界与已加载区块，存在隐式强制加载区块风险** | `AriaCompanionEntity.isSafeStandPos`（L414–416）；对照 MC 1.21.1 `Level.getBlockState`（`Level.java:406-413`）及同仓 `SnapshotCapture.java:476, 547, 572` | L414–416 直接调用 `level.getBlockState(below/pos/above)`，未像 `SnapshotCapture` 那样先检查 `level.isInWorldBounds(pos) && level.isLoaded(pos)`。MC 1.21.1 `Level.getBlockState` 内部调用 `this.getChunk(...)`，若候选偏移跨入未加载区块将触发同步强制加载区块。 | 模块 2 §2.3 & 模块 3 §3.4：「在附近**已加载**、安全且可站立的位置生成」「不为旅伴强制加载区块」。 |

---

## 2. 共享矩阵完整验收条目（冻结 12 列格式）

### 2.1 结构化字段说明

| 字段 | 值 |
|---|---|
| `case_id` | `MOVE-LAND-01` |
| `domain` | `move` |
| `scenario` | 安全落点过滤危险地形、无安全落点时安全拒绝/延后而非回退玩家危险坐标、避开视野正中且不强制加载未加载区块 |
| `precondition` | 纯 Java 离线或未配置云端 Key；测试区构建三组隔离地形：(A) 玩家立于安全石台，周围 2 格候选位布满 `minecraft:magma_block`、燃烧的 `minecraft:fire` 与 `minecraft:powder_snow`，仅侧后方保留 1 处安全石块；(B) 玩家立于 1×1 悬空台阶/半砖且下方为熔岩/虚空（周围 13 组偏移×`dy∈{-1,0,1,2}` 均无安全站立点）；(C) 开阔安全平地，玩家面朝正东（`yaw=-90`） |
| `action_trigger` | 在 (A)(B)(C) 下分别执行 `AriaCompanionEntity.isSafeStandPos` / `findSafePositionNear`、`AriaCompanionEntity.summonOrRecall(player)`（模拟 `/aria summon` 与切维召回）及 `FollowOwnerGoal` 距离 `>=24` 格追赶；全程禁用云端配置 |
| `expected_result` | (A) `isSafeStandPos` 对岩浆块顶面、火焰格、细雪格、凋零玫瑰格全部返回 `false`，召回落点仅选侧后安全石块且旅伴落地后 40 ticks 无环境伤害；(B) 无安全落点时不回退至 `player.position()`，不强制传送进危险区/空中，保留待安全落点时重试且实体不损坏；(C) 开阔地落点优先选侧翼/侧后方而非玩家正前方准星中心 `{fwdX,fwdZ}`；所有探测先过 `isInWorldBounds && isLoaded`，不触发区块强制加载；云端请求数为 `0` |
| `baseline_status` | `static_code_gap` |
| `verification_layer` | `gametest` |
| `observables` | `isSafeStandPos` 布尔返回值（岩浆块/火/细雪/凋零玫瑰）；召回后实体坐标 `(x,y,z)` 与玩家视线夹角/准星重合判定；无安全点时是否发生非法传送及 `companion.getHealth()` 变化；跨未加载区块边界探测前后的已加载区块状态；云端请求计数器 `cloud_requests == 0` |
| `cloud_requests_max` | `0` |
| `owner` | `move` |
| `repro_ref` | `AriaCompanionEntity.java:301,375-425,512-518`（待建 `AriaCompanionBehaviorGameTests#unsafeLandingAndCrosshairAudit`） |

### 2.2 冻结 CSV 行（可直接并入 `output/behavior-matrix.csv`）

```csv
case_id,domain,scenario,precondition,action_trigger,expected_result,baseline_status,verification_layer,observables,cloud_requests_max,owner,repro_ref
MOVE-LAND-01,move,"安全落点过滤危险地形、无安全点不盲目回退玩家坐标、避让准星正中且不强加载区块","纯Java无云端Key;隔离结构含:(A)周围为magma_block/fire/powder_snow仅侧后1格安全;(B)1x1悬空非完整方块四周全空或熔岩;(C)开阔平地玩家面朝正东","分别调用isSafeStandPos/findSafePositionNear/summonOrRecall与FollowOwnerGoal超24格追赶","(A)危险格均判false且落到唯一安全格40ticks无受伤;(B)无安全落点时不回退player.position()不盲目传送;(C)开阔地避开正前方准星位;探测均校验isLoaded不强加载;云端请求为0",static_code_gap,gametest,"isSafeStandPos结果;落点坐标与视线正中偏移;无安全点时实体位移与血量变化;未加载区块检查;cloud_requests==0",0,move,"AriaCompanionEntity.java:301,375-425,512-518"
```

---

## 3. Top-3 可重现移动/落点/卸载缺陷候选（按日常游玩影响排序）

> 以下 3 项均严格来自 `30363f3` 真实源码静态核对，且涉及文件（`AriaCompanionEntity.java`、`GameEventCapture.java`、`AriaWorldData.java`）**均与 Session A 修改集合零冲突**（对照 `BOARD_CONTRACT.md` §3）。

### 排名 #1：`MOVE-LAND-01` — 安全落点判定缺失危险方块过滤、无条件回退 `player.position()`、优先挡准星及缺 `isLoaded` 校验
- **代码位置**：`AriaCompanionEntity.java:301, 307, 321, 375-425, 512-518`（`summonOrRecall`、`findSafePositionNear`、`isSafeStandPos`、`FollowOwnerGoal.tick`）与 `L242-250`（`hurt` 未免疫岩浆块/火/冻伤/凋零）。
- **日常影响（最高）**：覆盖每一次召唤、`J` 呼唤、`/aria summon`、切维传送与 `>=24` 格自动追赶。下界/废墟传送门（岩浆块、火）、雪山（细雪）、渡海乘船、搭建单格高空桥或开阔地建造时高频触发：旅伴要么落地即烧/烫/冻伤、要么在悬空/危险处强行叠落到玩家坐标、要么每次都被精准塞进玩家准星正中。
- **最小复现思路**：
  1. 在隔离 GameTest 平台放置 `magma_block`、`netherrack + fire`、`stone + powder_snow`、`dirt + wither_rose`，断言 `AriaCompanionEntity.isSafeStandPos(level, pos)` 返回值（基线全部错误返回 `true`）。
  2. 将测试玩家置于 1×1 `oak_slab`（下半砖，非 `UP` 完整面）周围全为空气/熔岩的环境，调用 `findSafePositionNear(level, player)` / `summonOrRecall(player)`（基线错误回退到 `player.position()` 并强制移动实体）。
  3. 开阔平地让玩家朝正东，调用 `findSafePositionNear`（基线落点恒为玩家正前方 2 格 `{+2, 0}`）。
- **直接复现能力**：
  - **GameTest（可直接、100% 确定性复现）**：真实 `ServerLevel` + 真实 `BlockState`（`MagmaBlock`/`FireBlock`/`PowderSnowBlock`/`WitherRoseBlock`）直接调用静态方法与实体生成/召回，无需 GUI。
  - **JUnit（部分）**：偏移排序与回退决策若抽离纯逻辑辅助函数可单测；真实方块状态/碰撞箱依赖 GameTest。

### 排名 #2：`MOVE-DOOR-01` — 无法开关木门/栅栏门、深水/高速离地场景断链、以及 `<24` 格不可达时无限高频重复寻路卡死
- **代码位置**：
  - `AriaCompanionEntity.java:61-66, 85-91`：沿用默认 `GroundPathNavigation`，未调用 `setCanOpenDoors(true)`，且 `registerGoals()` 未注册 `OpenDoorGoal` 或栅栏门交互目标（MC 1.21.1 `GroundPathNavigation.java:27-30` 仅设 `canPassDoors=true`，`WalkNodeEvaluator.java:416` 要求 `canOpenDoors()==true` 才将关闭木门视为 `WALKABLE_DOOR`；注：`FloatGoal` 构造器 `FloatGoal.java:13` 已启用 `setCanFloat(true)`，但 `PathType.WATER`/`WATER_BORDER` 默认代价为 `8.0F`，且玩家游泳/乘船时 `owner.onGround()==false` 叠加 `FOLLOW_RANGE=32.0D` 上限导致宽水域容易断链）。
  - `AriaCompanionEntity.java:437-522`（`FollowOwnerGoal`）：`startDistance=3.5F, stopDistance=2.2F, teleportDistance=24.0F`；`canContinueToUse()`（L480–488）只看 `distSqr > 2.2²`；`tick()`（L502–521）每隔 `adjustedTickDelay(10)`（10 server ticks = 0.5s，即 2.0 Hz）无条件调用 `getNavigation().moveTo(owner, 1.1D)`，**无卡住计时、无位置进展检测、无退避策略**（覆盖了 `PathNavigation.doStuckDetection` 的 100-tick 停滞停止）；且 L513 要求 `owner.onGround()`，玩家乘船/游泳/鞘翅飞行超过 `FOLLOW_RANGE=32` 格（L72）时既无法寻路也不会触发安全追赶。
- **日常影响（极高）**：玩家进出带木门/栅栏门的据点、过河或隔着 6–20 格悬崖/围栏活动属于最高频日常场景。基线中只要随手关上门，旅伴就会顶在门外每 0.5 秒重复执行一次失败寻路并永久卡死，违背模块 3 §3.5「允许自主开关木门和栅栏门」「无进展时先重新规划」。
- **最小复现思路**：
  1. 在 GameTest 中建造封闭 5×5 石墙围栏，仅留 1 扇关闭的 `oak_door`；旅伴置门外、玩家置门内 6 格（`< 24` 格），设 `FOLLOW` 模式。
  2. 运行 120–160 ticks，观测：门仍为关闭态（`OPEN == false`）、旅伴停滞门外且与玩家距离始终 `> 3.5` 格、`navigation.moveTo(...)` 每 10 ticks 重复触发。
  3. 同步可加一组断路/2 格宽深坑用例（距离 10 格 `< 24` 格），观测旅伴在崖边持续重复寻路且无卡住状态收敛。
- **直接复现能力**：
  - **GameTest（可直接、100% 确定性复现）**：真实 `GroundPathNavigation` + `oak_door` 方块状态 + tick 推进即可稳定复现。
  - **JUnit（有限）**：仅能单测抽离后的卡住检测/退避状态机，无法替代 MC 寻路器验证。

### 排名 #3：`MOVE-UNLOAD-01` — 旅伴进入未加载区块后触发重复生成（破坏单存档单旅伴）、模式重载失同步与状态误报
- **代码位置**：
  - `AriaCompanionEntity.java:263-293`（`findOrDeduplicateCompanion`）：遍历 `level.getAllEntities()`（L271），**仅覆盖已加载实体**。
  - `AriaCompanionEntity.java:295-331`（`summonOrRecall`）：当 `existingOpt.isEmpty()`（例如原旅伴在未加载区块）时，**未检查 `worldData.getCompanionUuid(ownerUuid)`**（对比 `GameEventCapture.onPlayerLoggedIn` L377 已做该检查），L317–329 直接生成全新实体并用新 UUID 覆盖 `AriaWorldData`，留下磁盘中旧实体形成一档双人；当旧区块后续重新加载时，在最多 40 ticks 窗口内（`tickCount % 40 == 0`，L205/209）两体并存，且若新体先卸载则 `enforceDuplicateGuard()`（L224–229）因 `findEntityAcrossLevels` 返回 `null` 会把规范 UUID 反向改写回旧体，导致双实体反复乒乓。
  - `GameEventCapture.java:821-835`（`executeFollow`）与 `L435-439`（`onPlayerChangedDimension`）：未加载时 `applyAction` 返回 `false`，`/aria follow`（L828–830）与切维跟随（L438）会隐式调用 `summonOrRecall` 制造重复实体；`executeStatus`（L907, L915）将未加载旅伴误报为 `实体:未召唤`（违背模块 2 §2.4「实体暂时不可见不能直接判为从未选过」）。
  - `AriaCompanionEntity.java:157-170, 196-211, 342-349`（模式重载失同步）：旅伴未加载时执行 `/aria stay` 或 UI「跟我来」，`applyAction`（L344–348）将新模式写入 `AriaWorldData` 并返回 `false`；待玩家走回原区块、旅伴经 `readAdditionalSaveData`（L162–164）从实体 NBT 重载后，恢复的是**旧模式**且 `readAdditionalSaveData`/`tick()`/`enforceDuplicateGuard()` 均不向 `AriaWorldData` 对齐，导致 `/aria status` 显示新模式而实体持续按旧模式行动（例如显示 `stay` 却继续追着玩家跑，或显示 `follow` 却原地不动）。
- **日常影响（高）**：玩家让旅伴在家 `STAY` 后外出探险超过模拟距离、鞘翅/乘船跑远、跨维传送或死亡重生（`GameEventCapture` 亦未监听 `PlayerRespawnEvent`）均会令旅伴区块卸载，随后任意一次 `/aria status`、`/aria follow`、`/aria summon`、`J` 呼唤或走回区块都会撞上重复实体或模式失同步。
- **最小复现思路**：
  1. **模式失同步复现（GameTest）**：生成旅伴并设 `STAY`，用 `saveWithoutId(tag)` 序列化其 NBT 后模拟卸载（移除内存实体但保留 `worldData` 中 `canonicalUuid`）；随后调用 `applyAction(player, FOLLOW)`（更新 `AriaWorldData` 为 `FOLLOW`）；再用该 NBT 重建并加载实体（触发 `readAdditionalSaveData` + 推进 40+ ticks），断言实体 `getCompanionMode()` 仍停留在旧值 `STAY` 而 `worldData.getCompanionMode()` 已为 `FOLLOW`。
  2. **重复实体复现（GameTest）**：在 `worldData` 已登记 `ownerToCompanion = originalUuid` 且原实体处于未加载态（不在 `level.getAllEntities()`）时调用 `summonOrRecall(player)` 或 `executeFollow`，观测其 `newlySpawned() == true` 且生成了不同 UUID 的第二个实体并覆盖了规范 UUID。
- **直接复现能力**：
  - **GameTest（可直接复现）**：NBT 重载模式失同步与“已登记规范 UUID 但实体未加载时 `summonOrRecall` 生成新 UUID 实体”均可在无头 GameTest 中稳定复现；真实多区块自然卸载亦可结合低视距/跨区块移动测试，并辅以人工存档重进观察确认。
  - **JUnit（部分）**：`AriaWorldData` 的 UUID/模式仲裁规则与去重状态机可由 JUnit 覆盖（现有 `AriaWorldDataAndGuardTest` 尚未覆盖未加载态决策）。

---

## 4. 附：本域（`move`）待后续 Gate 2 展开核查的已确认未实现项（诚实边界）

- **「回家」模式与坐标存储**：`AriaCompanionMode` 仅含 `IDLE/FOLLOW/STAY`（L10–13），`AllowedActionType` 仅含 `NONE/FOLLOW/STAY/LOOK_AT_PLAYER`（L5–9）；`AriaWorldData` 仅有通用 `LocationBookmark`（`/aria bookmark`），尚无独立的 `home`（仅维度 + 坐标）存储、设置命令与回家寻路目标，基线状态为 `unimplemented`。
- **玩家死亡重生后旅伴随行**：`GameEventCapture.register()`（L186–201）未监听 `PlayerEvent.PlayerRespawnEvent`，`onLivingDeath`（L475–523）仅记录事件日志，玩家死亡重生回出生点/床位后旅伴滞留原地直至卸载，基线状态为 `unimplemented`。
- **显式召回对 `STAY` 模式的语义**：当前 `summonOrRecall`（L311）保持 `persistedMode`（若原为 `STAY`，召回后原地继续 `STAY`），而模块 3 §3.5 提到「显式召回可打断等待和家务」——需在 Gate 2 与 `coordinator` / `combat` 在 `decisions.md` 中冻结统一约定（召回是否转 `IDLE`/`FOLLOW` 或保持 `STAY`）。
