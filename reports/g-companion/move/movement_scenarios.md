# G-Companion 移动、寻路与场景验证设计（`movement_scenarios.md`）

- **作者**：`move`（移动与寻路分析）
- **基线提交**：`30363f3fce92d64a106391eed2f660282293e095`
- **对应矩阵**：`/home/wangziyi_google_com/G-Companion/output/move/move_matrix.csv`（29 条用例与本文一一对应，冻结 12 列格式）
- **验证分层原则**：
  - `unit_test`：纯 Java 状态机、偏移排序、`AriaWorldData` NBT 往返、`ActionAllowlist` 拦截与会话过时判定（无 MC 世界依赖，**不证明实机表现**）。
  - `gametest`：在真实无头 NeoForge 1.21.1 `ServerLevel` 中运行隔离方块/实体/寻路/tick 验证（**不证明客户端 GUI/渲染/单人 ESC 暂停**）。
  - `manual_observation`：真实客户端（含低视距自然区块卸载、鞘翅长距巡航、施工视野避让、存档保存退出重进）手工实机观察。
- **统一硬约束**：全部普通移动/等待/回家/召回场景 `cloud_requests_max = 0`；「家」仅用 `dimension + x, y, z`（无房屋/床位识别）；严禁擅自传送与强制加载区块；不引入 LLM 移动决策、物资交互或情绪拒绝。

---

## 统一可量化观测指标（对接 `qa` 指标口径）

每组场景在执行时按需采集以下 5 类指标：
1. **卡住时长（`stuck_ticks` / 秒）**：实体在 `FOLLOW`/`HOME` 激活态下，位移 `< 0.15` 格的连续 server ticks（20 ticks = 1 秒）。
2. **重复寻路频率（`repath_hz`）**：单位时间调用 `navigation.moveTo(...)` / `createPath(...)` 的次数（基线 `FollowOwnerGoal` 死循环为 `2.0 Hz`，即每 10 ticks 一次）。
3. **位置异常标志（`pos_anomaly`）**：是否落于危险方块（`magma_block`/`fire`/`soul_fire`/`wither_rose`/`powder_snow`/`campfire`/`lava`）、空中/流体、穿墙碰撞（`!level.noCollision(companion)`）、视野正中准星位 `{fwdX, fwdZ}` 或触发未加载区块强加载（`level.isLoaded(farPos)` 由 `false` 变为 `true`）。
4. **状态恢复一致性（`state_consistency`）**：全服该 owner 存活实体数量（恒为 `1`）、实体 UUID 与 `AriaWorldData.ownerToCompanion` 一致性、实体 `DATA_MODE` 与 `AriaWorldData.ownerModes` 一致性、血量与坐标一致性。
5. **云端请求计数（`cloud_requests`）**：全程严格等于 `0`。

---

## 场景组 1：安全落点与准星避让（`MOVE-LAND-01`, `MOVE-LAND-02`）

> 本组中的 `MOVE-LAND-01`（与 `CMB-02` 同源）已由主编冻结为首轮唯一最小修复原型目标。

### `MOVE-LAND-01`（`gametest` | `move` | 基线 `static_code_gap`）
- **测试目标**：验证 `isSafeStandPos` / `findSafePositionNear` / `summonOrRecall` / `FollowOwnerGoal` 的四重安全底线。
- **隔离结构搭建（无头 GameTest）**：
  - **子场景 A（危险地形过滤）**：5×5 平台，中心安全石块供玩家站立；周围 2 格候选圈布满 `minecraft:magma_block`（顶面空气）、`netherrack + minecraft:fire`、`soul_soil + minecraft:soul_fire`、`dirt + minecraft:wither_rose`、`stone + minecraft:powder_snow`、`minecraft:campfire`，仅在玩家侧后方保留 1 块安全 `stone`。
  - **子场景 B（无安全落点防盲目回退）**：玩家立于高空 1×1 `minecraft:oak_slab[type=bottom]`（非 `UP` 坚固顶面）或单格悬空石柱且四周全为空气/熔岩，所有 13 组水平偏移 × `dy ∈ {-1, 0, 1, 2}` 均无安全站立点。
  - **子场景 C（视野正中避让）**：7×7 开阔安全石台，玩家面朝正东（`yRot = -90°`）。
  - **子场景 D（防强制加载区块）**：选取绝对坐标 `origin.offset(4096, 0, 4096)`（先断言 `level.isLoaded(farPos) == false`）。
- **触发与断言**：
  - (A) `isSafeStandPos` 对 6 类危险格均返回 `false`；召回后旅伴落于唯一侧后安全石块，推进 40 ticks 血量无衰减。
  - (B) 无安全落点时，`findSafePositionNearSafe` 返回 `Optional.empty()`；`summonOrRecall` 与超 24 格 `FollowOwnerGoal` **不回退至 `player.position()`**，不把现有旅伴传进危险位，也不把新旅伴生成进悬空/熔岩位，并向玩家发送本地中文提示。
  - (C) 开阔平地落点落在玩家侧翼或侧后方，不落在正前方准星位 `{+2, 0}` / `{+1, 0}`。
  - (D) `isSafeStandPos(level, farPos)` 返回 `false` 且调用后 `level.isLoaded(farPos)` 仍为 `false`。
  - 全程 `cloud_requests == 0`。

### `MOVE-LAND-02`（`unit_test` | `move` | 基线 `static_code_gap`）
- **测试目标**：纯逻辑单测覆盖候选偏移排序策略（侧翼/侧后优先于正前方准星）、不同朝向（东/南/西/北及低头/抬头近垂直视线 `horizLen <= 0.01`）的偏移计算、无可用候选返回 `Optional.empty()` 及空输入防护。

---

## 场景组 2：基础跟随与等待模式（`MOVE-FLW-01`, `MOVE-FLW-02`, `MOVE-STAY-01`, `MOVE-STAY-02`）

### `MOVE-FLW-01`（`gametest` | `move` | 基线 `static_code_gap`）
- **场景**：15×5 平坦石台，旅伴设 `FOLLOW` 模式，玩家从距离 1 格平稳移动至 10 格后停步。
- **断言**：距离超过启动阈值后旅伴正常启用 `GroundPathNavigation` 跟进；进入停止缓冲区间后 `getNavigation().isDone()` 收敛，连续 60 ticks 无原地来回抽搐，`stuck_ticks == 0`，`cloud_requests == 0`。
- **基线注记**：`FollowOwnerGoal`（`AriaCompanionEntity.java:87`）参数为 `start=3.5F / stop=2.2F`，偏紧于模块 3.5 的 3–5 格试调区间，且基线零 GameTest 覆盖。

### `MOVE-FLW-02`（`manual_observation` | `move` | 基线 `manual_unverified`）
- **场景**：真实客户端下，玩家在开阔平地搭墙/放箱子并在窄室内频繁转身（静态核查已知 `findSafePositionNear` 存在首选正前方准星位缺陷，实机建造/转身动态走位需手工观察确认）。
- **手工核查项**：记录旅伴落脚点是否持续遮挡准星正中、是否踩占玩家正在放置方块的目标格、右键交互与对话是否顺畅、`cloud_requests == 0`。

### `MOVE-STAY-01`（`gametest` | `move` | 基线 `static_code_gap`）
- **场景**：30×5 走廊，下达 `STAY` 后将玩家移动至 12 格与 28 格（超 `teleportDistance=24`）并保持着地，推进 100 ticks。
- **断言**：`FollowOwnerGoal.canUse()` 恒为 `false`，旅伴原地不动（位移 `< 0.25` 格），**不发生超 24 格自动传送**，`getCompanionMode() == STAY`，`worldData.getCompanionMode() == STAY`，`cloud_requests == 0`。

### `MOVE-STAY-02`（`gametest` | `move` | 基线 `static_code_gap`）
- **场景**：旅伴于原点 `(x0, y0, z0)` 进入 `STAY` 模式，随后在其脚下引入短时水流推力或水平击退冲量使其偏移 3 格，移除推力后观察 80 ticks。
- **断言**：在 `STAY` 模式下若具备等待锚点约定，旅伴应安全停稳于等待点附近而不无限漂移；基线 `AriaCompanionEntity.java:105-111` 无锚点记录，偏移后永久停在被冲走位置（`static_code_gap`）。

---

## 场景组 3：回家模式与家坐标失效（`MOVE-HOME-01`, `MOVE-HOME-02`, `MOVE-HOME-03`）

> **硬约束**：家**仅由 `dimension + x, y, z` 构成**，严禁引入房屋识别、屋顶/门检测或床位绑定；严禁强制加载区块或擅自跨维传送。

### `MOVE-HOME-01`（`unit_test` | `move` | 基线 `unimplemented`）
- **场景**：在 `AriaWorldData` 中写入某主人的家坐标 `(dimension="minecraft:overworld", x=120.5, y=64.0, z=-45.5)`，执行 NBT `save` → `load` 往返，再覆盖新坐标并校验多主人隔离。
- **断言**：维度字符串与三维坐标精确无损恢复；无任何床位/建筑结构元数据依赖。

### `MOVE-HOME-02`（`gametest` | `move` | 基线 `unimplemented`）
- **场景**：20×7 安全平地（同维度、全部区块已加载），在距离旅伴 12 格处登记家坐标 `(dim, hx, hy, hz)`，下达本地「回家」指令（0 云端调用）。
- **断言**：旅伴沿 `GroundPathNavigation` 步行抵达目标 `<= 2.5` 格后切换安全等待，全程无擅自传送、无方块破坏、`stuck_ticks == 0`、`cloud_requests == 0`。

### `MOVE-HOME-03`（`gametest` | `move` | 基线 `unimplemented`）
- **场景**：
  - **子场景 A（家坐标失效）**：登记家坐标后挖空该格下方支撑块并在该格放置熔岩或实心石块堵死，然后下达「回家」。
  - **子场景 B（跨维/未加载区块）**：登记家坐标为 `minecraft:the_nether` 或主世界远距未加载坐标 `origin.offset(4096, 0, 4096)`（先验 `isLoaded == false`），下达「回家」。
- **断言**：(A) 仅在附近已加载安全格尝试安全停靠，若全不可用则停在当前安全处并发送本地中文提示，**不拆放方块、不落入熔岩**；(B) **不触发强制加载区块（`level.isLoaded(farPos)` 保持 `false`）、不擅自跨维瞬移**，原地安全等待并本地提示；`cloud_requests == 0`。

---

## 场景组 4：窄门、开关木门、阻塞与栅栏门（`MOVE-DOOR-01`, `MOVE-DOOR-02`, `MOVE-DOOR-03`）

### `MOVE-DOOR-01`（`gametest` | `move` | 基线 `static_code_gap`）
- **场景**：建造 7×7×4 石砖围墙房间，仅在一侧设 1 格宽×2 格高门洞并安装关闭态 `minecraft:oak_door[open=false]`。旅伴置门外 2 格（`FOLLOW`），玩家立于门内 6 格（总距离 `8` 格 `< 24` 格），推进 160 ticks。
- **预期结果**：旅伴通过 `setCanOpenDoors(true)` + `OpenDoorGoal(this, true)` 自主打开木门、顺利穿过 1 格窄门抵达玩家附近（距离 `<= 3.5` 格），并在通过后将木门恢复为关闭态（`DoorBlock.OPEN == false`）；全程不破坏方块、`stuck_ticks <= 40`、`cloud_requests == 0`。
- **基线缺陷**：`AriaCompanionEntity` 既未调用 `setCanOpenDoors(true)` 也未注册 `OpenDoorGoal`，160 ticks 后门仍紧闭、旅伴永久卡在门外并以 2.0 Hz 无限重复寻路。

### `MOVE-DOOR-02`（`gametest` | `move` | 基线 `static_code_gap`）
- **场景**：
  - **子场景 A（窄门后阻塞）**：同上木门结构，但在门后紧贴放置 `minecraft:cobblestone`（或仅留 1 格高矮洞，低于实体 `1.8F` 身高）。
  - **子场景 B（铁门不可手动开启）**：将木门替换为关闭态 `minecraft:iron_door[open=false]`。
- **预期结果**：旅伴不强行穿墙/窒息、不拆放方块、不在 `<24` 格擅自瞬移穿门；连续无进展后触发卡住检测与重寻路退避（`repath_hz` 从 `2.0 Hz` 降至 `<= 0.5 Hz` 或停止空转），`cloud_requests == 0`。

### `MOVE-DOOR-03`（`gametest` | `move` | 基线 `unimplemented`）
- **场景**：封闭围栏圈（`oak_fence`）仅留 1 扇关闭态 `minecraft:oak_fence_gate[open=false]`，玩家在围栏内 6 格、旅伴在围栏外 `FOLLOW` 模式。
- **预期结果**：旅伴自主打开木栅栏门、穿行并在通过后关闭栅栏门（符合模块 3 §3.5“允许自主开关木门和栅栏门”“避免把牲畜放走”）。原版 `OpenDoorGoal` 仅支持 `DoorBlock.isWoodenDoor`，基线未实现栅栏门支持。

---

## 场景组 5：台阶与楼梯（`MOVE-STAIR-01`）

### `MOVE-STAIR-01`（`gametest` | `move` | 基线 `static_code_gap`）
- **场景**：在隔离测试结构中串联三段地形：① 4 级下/上半砖台阶（`stone_slab`）上行；② 4 级 `oak_stairs` 转角 1×2 狭窄楼梯井（宽 1 格、净高 2.5–3 格，检验实体 `0.6F × 1.8F` 头部碰撞）；③ 4 级楼梯下行至终点平台。旅伴置起点、玩家置终点（直线距离 `< 20` 格），设 `FOLLOW` 并推进 200 ticks。
- **预期结果**：旅伴沿台阶与楼梯完整上行、拐弯、下行到达玩家附近（距离 `<= 3.5` 格），过程中无头部卡框、无穿墙碰撞异常、`stuck_ticks < 40`、`cloud_requests == 0`。

---

## 场景组 6：水域涉水与横渡（`MOVE-WATER-01`）

### `MOVE-WATER-01`（`gametest` | `move` | 基线 `static_code_gap`）
- **场景**：构建两段水域隔离测试：① 1 格浅水溪流（宽 4 格）；② 3 格深水河道（宽 6 格），两岸提供 1 格台阶缓坡登岸（另设一组 2 格垂直陡岸作为边界观察）。旅伴与玩家分居两岸（距离 10 格 `< 24` 格），设 `FOLLOW` 并推进 240 ticks。
- **预期结果**：
  - 在缓坡岸结构中，旅伴依赖 `FloatGoal` 保持水面漂浮不溺水（且 `hurt()` 免疫 `IS_DROWNING`），成功游过深水并登岸抵达玩家附近，血量满值 `40.0F`；
  - 在 2 格陡岸无法直接登岸时，旅伴浮于水面不沉底溺亡且不无限 2.0 Hz 空转，若玩家已着陆且距离未超阈值不擅自瞬移。
- **基线注记**：`FloatGoal` 构造器已启用 `setCanFloat(true)`，但 `PathType.WATER`/`WATER_BORDER` 高代价（`8.0F`）叠加 `FollowOwnerGoal` 2.0 Hz 重寻路且零 GameTest 实证。

---

## 场景组 7：玩家高速移动（疾跑 / 鞘翅 / 船 / 传送）（`MOVE-SPEED-01`, `MOVE-SPEED-02`, `MOVE-SPEED-03`）

### `MOVE-SPEED-01`（`gametest` | `move` | 基线 `static_code_gap`）
- **场景**：长条形 48×7 安全跑道，旅伴处于 `FOLLOW`；模拟玩家高速疾跑跳跃或直接同维 `/tp` 至 40 格处安全地面（`onGround() == true`），推进 60 ticks。
- **预期结果**：当距离 `>= teleportDistance` 且玩家着陆并存在**已加载安全落点**时，旅伴安全收拢至玩家侧翼/侧后安全位（非准星正中、非危险块），实体数恒为 1、`cloud_requests == 0`。

### `MOVE-SPEED-02`（`gametest` | `move` | 基线 `static_code_gap`）
- **场景**：在隔离 GameTest 模拟玩家**高速离地/水面移动**（`player.setOnGround(false)` 模拟鞘翅滑翔悬空或乘船/深水游泳），将玩家移至距离旅伴 36 格处（超出 `FOLLOW_RANGE = 32.0D` 且 `>= 24.0F`），推进 60 ticks；随后将玩家落至安全地面（`onGround() == true`）再推进 40 ticks。
- **预期结果**：
  - 离地/水上期间：**绝不在半空/深水处强制传送旅伴**（保持原安全位置）；
  - 玩家重新安全着陆后：在旅伴仍处于已加载区块的前提下，安全收拢至玩家附近已加载安全位（避开准星正中），不卡死、不重复生成、`cloud_requests == 0`。

### `MOVE-SPEED-03`（`manual_observation` | `move` | 基线 `manual_unverified`）
- **场景**：真实客户端实机连续测试：穿戴鞘翅烟花飞行 >300 格、乘橡木船横渡海洋、骑马高速奔跑以及使用 `/tp` 跨数百格传送后落地。
- **手工核查项**：观察高速移动过程中是否有危险落点瞬移、落地后实体是否安全恢复跟随或按未加载规则提示、全服实体数量（`/aria status` 与实体排查）恒为 1、无明显卡顿、0 云端调用。

---

## 场景组 8：断路与悬崖（`MOVE-CLIFF-01`）

### `MOVE-CLIFF-01`（`gametest` | `move` | 基线 `static_code_gap`）
- **场景**：搭建两座 5×5 石台（高度 `y+6`），中间以 3 格宽、6 格深的断崖（底部铺熔岩/空气）隔开；玩家立于对岸石台（直线距离 `9` 格 `< 24` 格），旅伴在起始石台 `FOLLOW` 模式，推进 160 ticks。
- **预期结果**：
  - 旅伴停在起始石台安全边缘，**绝不盲目跳下悬崖/落入熔岩**；
  - 连续无进展达到卡住阈值后，重寻路进入退避收敛（`repath_hz` 不持续维持 `2.0 Hz` 死循环），不拆放方块、不擅自瞬移；
  - 若在另一子场景中玩家站立于 1×1 悬空桥 over 熔岩且距离 `>= 24` 格，因无安全落点也**不回退 `player.position()`**；`cloud_requests == 0`。

---

## 场景组 9：切维度（`MOVE-DIM-01`, `MOVE-DIM-02`）

### `MOVE-DIM-01`（`gametest` | `lifecycle` | 基线 `static_code_gap`）
- **场景**：旅伴在主世界处于 `FOLLOW` 模式并已加载，记录其 `uuid0` 与 `health0`；触发玩家切换至下界（`ServerLevel.NETHER`）且目标落点周边放置安全石台与若干岩浆块/火焰干扰（另设无安全落点对照组），触发 `PlayerEvent.PlayerChangedDimensionEvent`。
- **预期结果**：
  - 目标维有安全已加载落点时：原实体经跨维传送迁入目标维安全位（避开岩浆块/火与准星正中），UUID 仍为 `uuid0`，全服所有维度存活旅伴总数恒为 `1`；
  - 目标维无安全落点时：不盲目回退 `player.position()`，保留安全状态待重试；
  - 全程 `cloud_requests == 0`。

### `MOVE-DIM-02`（`gametest` | `lifecycle` | 基线 `static_code_gap`）
- **场景**：旅伴在主世界设为 `STAY`（另测 `IDLE`），玩家切换至下界，推进 40 ticks 后玩家切回主世界。
- **预期结果**：`onPlayerChangedDimension`（`GameEventCapture.java:437`）因模式非 `FOLLOW` 不迁移旅伴；旅伴始终留在主世界原坐标，UUID 与 `STAY`/`IDLE` 模式不变，全服实体总数恒为 `1`，`cloud_requests == 0`。

---

## 场景组 10：存档重进与离线暂停（`MOVE-RELOAD-01`, `MOVE-RELOAD-02`）

### `MOVE-RELOAD-01`（`unit_test` | `lifecycle` | 基线 `static_code_gap`）
- **场景**：复用并扩展 `AriaWorldDataAndGuardTest`：测试 `saveId` 稳定性、多存档隔离、`ownerToCompanion` 规范 UUID、`ownerModes` 持久化、`resolveDuplicates` 多实体去重仲裁，并重点补测“规范 UUID 已登记但对应实体因未加载未出现在 `liveCompanionUuids` 中”的边界仲裁。
- **预期结果**：NBT `save` / `load` 全字段精确一致；当已登记规范 UUID 仅处于未加载态时，不被新副本轻易覆写引发双体乒乓；`cloud_requests == 0`。
- **基线缺口**：现有 `AriaWorldDataAndGuardTest.java:63-69` 仅将不在 `liveCompanionUuids` 中的规范 UUID 视为“已消失”并直接覆盖（`AriaWorldData.java:206-211`），未区分“实体卸载”与“实体移除”。

### `MOVE-RELOAD-02`（`manual_observation` | `lifecycle` | 基线 `manual_unverified`）
- **场景**：真实单人存档中，分别在 `FOLLOW` 与 `STAY` 模式下记录旅伴坐标、UUID、血量与模式；保存退出至标题界面等待 10 秒后重新进入同一存档（断网 / 无 API Key）。
- **手工核查项**：重进后旅伴实体数量恒为 1、未触发重复生成、模式与坐标与退出前一致、无离线期间状态消耗或异常回血、0 云端请求。

---

## 场景组 11：区块卸载与重载（`MOVE-UNLOAD-01`, `MOVE-UNLOAD-02`, `MOVE-UNLOAD-03`）

> **工程边界声明（对齐 `GATE1_REVIEW.md` Q-FIX-2）**：NeoForge `GameTestServer` 会保持测试结构及出生点附近区块常驻加载，无法在结构原地自然触发原版区块卸载。因此将区块卸载拆分为**两层互补验证**：
> - `gametest`（`MOVE-UNLOAD-01`, `MOVE-UNLOAD-02`）：采用“远距未加载坐标 `offset(4096,0,4096)` 非强加载探测（保证 `level.isLoaded == false`）+ `saveWithoutId(tag)` 移出内存模拟卸载 + `load(tag)` 重载恢复”进行 100% 确定性自动化验证；
> - `manual_observation`（`MOVE-UNLOAD-03`）：在真实客户端低模拟距离下进行自然区块卸载与返程重载实机验证。

### `MOVE-UNLOAD-01`（`gametest` | `lifecycle` | 基线 `static_code_gap`）
- **场景**：生成旅伴并设 `STAY`（写入 `AriaWorldData` 与实体 `DATA_MODE`）；用 `saveWithoutId(tag)` 持久化 NBT 后将实体移出已加载世界（保留 `worldData` 中的 `canonicalUuid`）；期间对玩家执行 `applyAction(player, FOLLOW)` 更新 `AriaWorldData` 为 `FOLLOW`；同时对远距未加载坐标 `offset(4096, 0, 4096)` 确认 `isSafeStandPos` 返回 `false` 且 `level.isLoaded` 保持 `false`；最后用旧 NBT 重建并重新加入实体，推进 45 ticks。
- **预期结果**：实体重载后自动向 `AriaWorldData.getCompanionMode(ownerUuid)` 对齐，实体 `getCompanionMode()` 与 `worldData.getCompanionMode()` 均为 `FOLLOW`（反向 `FOLLOW -> STAY` 同理），不出现状态撕裂；`cloud_requests == 0`。
- **基线缺陷**：`AriaCompanionEntity.readAdditionalSaveData`（`L162-164`）与 `tick()`（`L196-211`）从不向 `AriaWorldData` 对齐模式，重载后实体永久停留在旧模式。

### `MOVE-UNLOAD-02`（`gametest` | `lifecycle` | 基线 `static_code_gap`）
- **场景**：在 `AriaWorldData` 已登记 `ownerToCompanion = uuid0` 但实体当前不在任何 `level.getAllEntities()`（模拟旅伴处于未加载区块）的状态下，依次执行 `/aria status`、`/aria follow`、`/aria summon`。
- **预期结果**：
  - `/aria status` 明确反馈旅伴已存在但当前未加载（不误报 `实体:未召唤`）；
  - `/aria follow` 仅更新持久化模式而不隐式调用 `summonOrRecall` 制造重复克隆；
  - 绝不通过强制加载旧区块检索实体，也绝不在不清理/失效旧实体令牌的前提下静默生成新 UUID 克隆破坏单存档单旅伴；`cloud_requests == 0`。

### `MOVE-UNLOAD-03`（`manual_observation` | `lifecycle` | 基线 `manual_unverified`）
- **场景**：真实客户端（模拟距离 5 区块）令旅伴 `STAY` 于据点，玩家直线跑出 250 格使据点区块自然卸载；远距下达 `/aria status` / `/aria stay` / UI 指令后步行返回据点使区块自然重载。
- **手工核查项**：核对返回据点时无双旅伴短暂并存或原旅伴消失、模式与预期一致、日志无异常报错、0 云端请求。

---

## 场景组 12：目标失效（`MOVE-INVAL-01`, `MOVE-INVAL-02`, `MOVE-INVAL-03`）

### `MOVE-INVAL-01`（`gametest` | `lifecycle` | 基线 `unimplemented`）
- **场景**：旅伴以 `FOLLOW` 跟随玩家至距离重生点 80 格处，旅伴先受伤降至 `28.0F` 血量；随后玩家死亡并重生回出生点安全区域。
- **预期结果**：玩家死亡瞬间 `FollowOwnerGoal` 立即停止追逐；玩家重生后通过 `PlayerRespawnEvent` 将仍存活的同一旅伴安全迁移至重生点附近已加载安全格，保持原 UUID 与真实血量 `28.0F`（不复制、不借玩家死亡补满血量），`cloud_requests == 0`。
- **基线注记**：`GameEventCapture.register()`（`L186-201`）未注册 `PlayerEvent.PlayerRespawnEvent`，旅伴滞留原死亡点直至卸载。

### `MOVE-INVAL-02`（`gametest` | `lifecycle` | 基线 `static_code_gap`）
- **场景**：(A) 旅伴正在 `FOLLOW` 追逐玩家，将玩家切为旁观模式（`GameType.SPECTATOR`）；(B) 玩家离线（`resolveOnlineOwner() == null`）但旅伴停留在常驻区块且血量 `30.0F`，推进 80 ticks。
- **预期结果**：(A) 玩家切旁观后 `FollowOwnerGoal.canContinueToUse()`（`L484`）立即返回 `false` 并停止寻路；(B) 主人离线期间旅伴不继续追逐且不执行离线自动回血（血量保持 `30.0F`）；基线 `tick()`（`L205-208`）未检查主人在线仍每 40 ticks 回 `1.0F`。

### `MOVE-INVAL-03`（`unit_test` | `lifecycle` | 基线 `static_code_gap`）
- **场景**：纯 JUnit 测试 `ActionAllowlist.detectDirectLocalCommand` / `validate` 与 `AriaBridgeService`：
  1. 输入讨论性语句（如 `"我们要不要跟着走？"`）及**否定性语句**（如 `"不要立刻跟我来"`、`"别先在这里等我"`），验证均不误触发本地移动；
  2. 在会话切换/退出（`onSessionEnded` / `onSessionStarted(newSession)`）后投递旧会话的移动动作，验证被 `REJECTED_STALE` 拦截且不作用于当前会话实体；
  3. 全程 `cloud_requests == 0`。
- **基线缺口**：`ActionAllowlist.java:15, 20, 50-59` 对第 2 条正则使用未锚定的 `.find()` 且 `DISCUSSION_MARKERS`（`L23-26`）未包含否定词（`不要`/`别`），导致 `"不要立刻跟我来"` / `"别先在这里等我"` 误命中 `FOLLOW` / `STAY`；另 `AriaBridgeService.applyDirectLocalActionAsync`（`L1116-1123`）丢弃服务端返回的 `ApplyOutcome`。

---

## 场景组 13：纯本地 0 云端请求硬约束（`MOVE-LOCAL-01`）

### `MOVE-LOCAL-01`（`gametest` | `offline_no_key` | 基线 `static_code_gap`）
- **场景**：清空 `ARIA_LLM_API_KEY`、在 `JAVA_LIVE` 未配置任何云端服务商（或指向不可达本地哨兵端口以计数出站请求）的前提下，连续执行 `/aria summon`、`/aria follow`、`/aria stay`、`/aria status`、`AriaBridgeService.issueLocalControl(FOLLOW/STAY)`、`AriaBridgeService.sendMessage("跟我来", false)`、`AriaBridgeService.sendMessage("在这里等我", false)`，并测试旅伴未加载时调用 UI 快捷按钮的反馈一致性。
- **预期结果**：全部普通移动与召回控制 100% 本地完成；出站 HTTP / 云端请求计数严格为 `0`；当后端 `applyCompanionActionOnServerThread` 返回 `FAILED_UNAVAILABLE` 时，UI 气泡不得误报「已开始跟随」（基线 `AriaBridgeService.java:345-350, 1116-1123` 异步丢弃 `ApplyOutcome` 并立即发成功气泡）。
