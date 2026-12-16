# G-Companion 移动、寻路与落点代码审计（`movement_audit.md`）

- **作者**：`move`（移动与寻路分析）
- **核查基线**：`30363f3fce92d64a106391eed2f660282293e095`（只读对照隔离副本 `/home/wangziyi_google_com/G-Companion/scratch/repo` 与上游 MC `1.21.1` / NeoForge `21.1.268` 合并源码 `neoforge-21.1.268-sources.jar`）
- **设计对照源**：只读输入 `/home/wangziyi_google_com/G-Companion/input/`（模块 2、3、4、6）与冻结契约 `BOARD_CONTRACT.md`
- **硬边界声明**：
  1. 纯 Java 21 + NeoForge 1.21.1，无 Python/Node 外部运行时依赖。
  2. 所有普通移动、跟随、等待、回家与召回**必须 100% 本地执行（0 云端/LLM 请求）**；不引入 LLM 移动决策、物资交互或情绪拒绝。
  3. **「家」仅使用维度与坐标（`dimension + x, y, z`）**，绝不引入房屋识别、房间划分或床位系统。
  4. **严禁擅自传送**（未获合法安全落点或违背当前模式时不得瞬移）与**严禁强制加载区块**（任何探测/召回/回家不得触发 `level.getChunk` 式同步强加载）。
  5. **证据分级**：本文全部代码结论均为基于 `30363f3` 真实源码的**静态核对事实**，绝不将静态检查或单元测试冒充实机运行通过；`MOVE-LAND-01` 的真实无头 GameTest 基线失败/修后通过日志由唯一修复作者 `fixer` 独立产出于 `scratch/evidence/`。

---

## 1. 基线真实入口、实体、Goal、寻路与指令链路核对（`30363f3`）

### 1.1 公共注册与实体定义

| 组件 | 真实源码路径与行号 | 真实符号与基线行为 |
|---|---|---|
| 模组公共入口 | `mod/src/main/java/com/aria/companion/AriaMod.java:16-28` | `@Mod("aria")` 构造器（L21–22）调用 `McRegistrationHooks.registerCommon(modEventBus, NeoForge.EVENT_BUS)`，严格无客户端类引用 |
| 公共注册钩子 | `mod/src/main/java/com/aria/companion/game/McRegistrationHooks.java:65-78` | `registerCommon(...)` 以 `COMMON_REGISTERED` 幂等保护，依次注册 `AriaEntities.register(modEventBus)`（L71）、构造并注册 `GameEventCapture` 到 `gameEventBus`（L73–76） |
| 实体类型注册 | `mod/src/main/java/com/aria/companion/game/AriaEntities.java:17-39` | `ENTITY_TYPES` 注册 `aria:companion`（`AriaCompanionEntity::new`，`MobCategory.CREATURE`，`sized(0.6F, 1.8F)`，`eyeHeight(1.62F)`，`clientTrackingRange(10)`，`updateInterval(3)`）；`onAttributeCreation`（L37–39）绑定 `AriaCompanionEntity.createAttributes().build()` |
| 实体基础属性 | `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java:68-74` | `MAX_HEALTH = 40.0D`、`MOVEMENT_SPEED = 0.32D`、`FOLLOW_RANGE = 32.0D`、`KNOCKBACK_RESISTANCE = 0.4D`；无 `ATTACK_DAMAGE`；构造器（L61–66）调用 `setPersistenceRequired()` 并设自定义名称 `"Aria"` |
| 模式枚举 | `mod/src/main/java/com/aria/companion/game/AriaCompanionMode.java:10-46` | 仅有 `IDLE("idle")`、`FOLLOW("follow")`、`STAY("stay")`；`fromWireName`（L25–35）将非法/空值安全回落为 `IDLE`；**无 `HOME` 枚举** |
| 存档持久化 | `mod/src/main/java/com/aria/companion/game/AriaWorldData.java:28-280` | 存于主世界 `SavedData`（`DATA_NAME = "aria_world_identity"`）：`saveId`（稳定 UUID）、`ownerToCompanion`（`UUID -> UUID`）、`ownerModes`（`UUID -> AriaCompanionMode`）、`bookmarks`（最多 `MAX_BOOKMARKS = 64` 条 `LocationBookmark(id, ownerUuid, label, dimension, x, y, z, createdAtMs)`）；**无独立 `home` 坐标字段** |

### 1.2 Goal 优先级、寻路器与上游 MC 1.21.1 真实交互

- **`AriaCompanionEntity.registerGoals()`（`AriaCompanionEntity.java:85-91`）**：
  - `priority 0`: `FloatGoal(this)` — 上游 `FloatGoal.java:10-14` 构造时自动调用 `mob.getNavigation().setCanFloat(true)`，并在水中超过 `fluidJumpThreshold` 或岩浆中以 80% 概率每 tick 执行 `jumpControl.jump()`。
  - `priority 1`: `FollowOwnerGoal(this, 1.1D, 3.5F, 2.2F, 24.0F)`（`L437-522`，占 `Flag.MOVE | Flag.LOOK`）— 核心跟随 Goal。
  - `priority 2`: `LookAtOwnerGoal(this, 10.0F)`（`L524-574`，占 `Flag.LOOK`）— 当 `isActivelyLookingAtOwner()` 或 `mode == STAY` 且距离 `<= 10` 格时凝视玩家。
  - `priority 3`: `LookAtPlayerGoal(this, Player.class, 8.0F)`（占 `Flag.LOOK`）。
  - `priority 4`: `SafeIdleGoal(this)`（`L576-614`，占 `Flag.LOOK`）— 仅在 `IDLE` 模式下以 `2%` 概率随机平视四周（无随机游走 `RandomStrollGoal`）。
  - `targetSelector`：**完全为空**（零战斗/避险目标）。
- **寻路器真相（结合 MC 1.21.1 上游源码核实）**：
  - `AriaCompanionEntity` 继承 `PathfinderMob`，未覆写 `createNavigation(Level)`，默认使用 `GroundPathNavigation`。
  - `GroundPathNavigation.createPathFinder`（`GroundPathNavigation.java:27-30`）默认调用 `nodeEvaluator.setCanPassDoors(true)`，但**从未调用 `setCanOpenDoors(true)`**；`WalkNodeEvaluator.java:416` 要求 `this.canOpenDoors() && this.canPassDoors()` 才将 `DOOR_WOOD_CLOSED` 转为 `WALKABLE_DOOR`，因此关闭木门在 A* 图中始终为 `DOOR_WOOD_CLOSED`（`malus = -1.0F`，不可通行）。
  - 即使启用 `setCanOpenDoors(true)`，原版 `OpenDoorGoal` / `DoorInteractGoal`（`DoorInteractGoal.java:49-65`）只支持 `DoorBlock.isWoodenDoor(...)`（**不支持 `FenceGateBlock`**），而基线连 `OpenDoorGoal` 都未注册。
  - `FloatGoal` 构造器已将 `canFloat` 设为 `true`，但 `PathType.WATER` / `PathType.WATER_BORDER` 默认代价高达 `8.0F`（`PathType.java:14-15`），且 `PathNavigation.createPath`（`PathNavigation.java:151`）将寻路半径硬截断于 `Attributes.FOLLOW_RANGE = 32.0D`。
  - `PathNavigation.doStuckDetection`（`PathNavigation.java:310-342`）虽自带 100-tick（5 秒）停滞停止逻辑，但 `FollowOwnerGoal.tick()`（`AriaCompanionEntity.java:502-521`）每 `adjustedTickDelay(10)`（`Goal.java:46-52`：`reducedTickDelay(10) = 5` 次 × 每 2 tick 调度 = **10 server ticks = 0.5 秒**）就无条件重调 `getNavigation().moveTo(owner, 1.1D)`，直接覆写并架空了停滞停止机制。

### 1.3 玩家本地移动/召回指令全入口（0 云端请求核验）

| 入口 | 真实调用链（`30363f3`） | 原生 Java 模式云端请求数 | 备注 / 观察到的不一致 |
|---|---|---:|---|
| `/aria summon` | `GameEventCapture.java:795, 809-819` (`executeSummon`) → `AriaCompanionEntity.summonOrRecall(player)` (`L295-331`) | `0` | 无条件调 `findSafePositionNear`；未加载时忽略 `worldData.getCompanionUuid` 直接新建克隆 |
| 快捷键 `J` | `AriaClientKeybinds.java:26-31, 52-54` → `UxClientHooks.java:135-151` → `AriaBridgeService.java:366-372` → `LiveGameThreadBridge.summonOrCallCompanion` (`GameEventCapture.java:1122-1140`) → `summonOrRecall` | `0` | 与 `/aria summon` 汇入同一缺陷链 |
| `/aria follow` | `GameEventCapture.java:796, 821-835` (`executeFollow`) → `applyAction(FOLLOW)`；若返回 `false` 则再调 `summonOrRecall` + `applyAction(FOLLOW)`；再调 `bridgeService.issueLocalControl(FOLLOW)` | `0` | **入口不对称**：旅伴未加载时 `/aria follow` 隐式触发 `summonOrRecall`（引发克隆！），且重复触发二次 `applyAction` + 气泡 |
| `/aria stay` | `GameEventCapture.java:797, 837-847` (`executeStay`) → `applyAction(STAY)` + `bridgeService.issueLocalControl(STAY)` | `0` | 若旅伴未加载，仅写 `AriaWorldData` 不触发召唤，但重载后 NBT 模式不会向 `AriaWorldData` 同步 |
| 对话面板按钮「跟我来 / 在这里等我」 | `AriaDialogueScreen.java:449-467` → `DialogueViewState.issueLocalControl` (`L281-285`) → `AriaBridgeService.issueLocalControl` (`L337-353`) → `applyDirectLocalActionAsync` (`L1116-1123`) → `LiveGameThreadBridge.applyCompanionActionOnServerThread` (`GameEventCapture.java:1104-1119`) → `applyAction` | `0` | `applyDirectLocalActionAsync` **静默丢弃** `ApplyOutcome.FAILED_UNAVAILABLE`（`L1120`），仍显示“好，我跟着你”气泡 |
| 对话框直输本地口令（如“跟我来”“在这里等我”） | `AriaBridgeService.sendMessage` (`L280-291`) → `ActionAllowlist.detectDirectLocalCommand` (`ActionAllowlist.java:13-61`) → `applyDirectLocalActionAsync` + `deliverLocalDirectReply` (`L1082-1114`) 并直接 `return requestId` | `0` | 含讨论词（`DISCUSSION_MARKERS`, `L23-26`）时拒绝自动移动，安全进入对话管道；`ActionAllowlist.validate`（`L70-82`）拦截未经明确意图的模型动作 |
| `/aria status` | `GameEventCapture.java:806, 898-923` (`executeStatus`) | `0` | `L907, 915` 仅凭 `findOrDeduplicateCompanion` 报告“在场/未召唤”，旅伴未加载时误报“未召唤” |

---

## 2. 六大核心行为链路深度追踪（`30363f3`）

### 2.1 跟随（`FOLLOW`）

- **状态流转**：`AriaCompanionEntity.applyAction(player, FOLLOW)`（`L353-358`）同时更新实体 `DATA_MODE = "follow"` 与 `AriaWorldData.ownerModes`。
- **驱动参数**：`FollowOwnerGoal`（`L87, L437-522`）——启动距离 `3.5F`、停止距离 `2.2F`（形成 `1.3` 格迟滞带防原地抖动）、传送距离 `24.0F`、速度倍率 `1.1D`（基准速度 `0.32D`）。
- **核心缺口**：
  1. **与设计试调值差异**：模块 3 §3.5 试调建议为保持 3–5 格、超过 8 格追赶；当前基线 `2.2–3.5` 格偏紧，易贴身堵门/挡准星。
  2. **超 24 格自动传送缺少安全点可空语义**：`L512-518` 虽检查 `owner.onGround()`，但直接采用 `findSafePositionNear` 返回值并 `teleportTo`，当无安全点时回退 `player.position()` 落入危险区或玩家重合位；开阔平地则优先落入准星正中 `{fwdX, fwdZ}`。
  3. **离地高速移动断链**：玩家鞘翅滑翔、乘船、骑乘或游泳时 `owner.onGround()` 为 `false`（跳过 `L512-518`），一旦拉远至 `> FOLLOW_RANGE (32.0D)`，A* 寻路失效，旅伴原地滞留并迅速掉入未加载区块。
  4. **无开门能力与无卡住退避**：`<24` 格内被关闭木门、栅栏门、2 格深沟或墙体阻隔时，`L510, L520` 以 2.0 Hz 无限重复调用 `navigation.moveTo`，既不尝试开门也不收敛。

### 2.2 等待（`STAY`）

- **当前实现**：`setCompanionMode(STAY)`（`L105-111`）写入 `DATA_MODE = "stay"` 并调用 `getNavigation().stop()`；`FollowOwnerGoal.canUse/canContinueToUse`（`L462, L481`）立即返回 `false`；`LookAtOwnerGoal`（`L545, L559`）允许在 10 格内保持转向注视玩家；`onPlayerChangedDimension`（`GameEventCapture.java:437`）仅在 `mode == FOLLOW` 时迁徙旅伴，故 `STAY` 切维度默认留守。
- **核心缺口**：
  1. **无等待锚点坐标（`stayAnchor`）**：基线不记录 `STAY` 坐标；旅伴被水流冲走、生物撞击或受击击退后永久偏移原位，且无受险避让（模块 3 §3.5：「在指定位置附近等候，允许避险」）。
  2. **显式召回对 `STAY` 的语义未冻结**：`summonOrRecall`（`L307, L311`）把旅伴传送到玩家旁后强制写回 `persistedMode`（即仍保持 `STAY`），与模块 3 §3.5「显式召回可打断等待和家务」存在口径冲突。
  3. **卸载期模式改写失同步**：见 §2.5 / `MOVE-UNLOAD-01`（若 `FOLLOW` 状态卸载期间执行 `/aria stay`，重载实体 NBT 仍为 `FOLLOW`，重载后直接追跑）。

### 2.3 回家（`HOME` —— **仅维度与坐标，绝不引入房屋/床位识别**）

- **基线状态**：**`unimplemented`**（诚实确认零实现）。
  - `AriaCompanionMode.java:10-13` 仅有 `IDLE` / `FOLLOW` / `STAY`。
  - `AllowedActionType.java:5-9` 与 `ActionAllowlist.java:13-21` 无 `GO_HOME` / `HOME`。
  - `AriaWorldData.java:37-45, 238-279` 虽有 `LocationBookmark`（`/aria bookmark <name>` 仅做记忆书签），但无专用家坐标字段与命令。
- **后续最小规格约定（严格守住“仅维度+坐标”与“不擅自传送/不强加载”红线）**：
  1. **数据模型（零房屋/床位识别）**：在 `AriaWorldData` 增加 `ownerHomes: Map<UUID, HomePoint>`，结构仅含 `record HomePoint(String dimension, double x, double y, double z)`（4 字段，完全不扫描墙体、屋顶、门或 `BedBlock`）。
  2. **本地触发入口（0 云端调用）**：提供 `/aria sethome`（记录当前玩家所在 `dimension + x, y, z`）、`/aria home`（及 `AriaCompanionMode.HOME` / `AllowedActionType.HOME` / 本地短语“回家”）。
  3. **寻路与边界规则**：
     - **同维度且目标区块已加载**：在 `FOLLOW_RANGE` 内优先沿 `GroundPathNavigation` 步行抵达，到达后（距离 `<= 2.5` 格且站立安全）转为安全等待（`STAY` 或 `IDLE`）；长距离同维已加载可采用分段中继点推进（每次只探测已加载区块）。
     - **目标坐标失效（脚下支撑被拆、填入熔岩/火/水、空间被实体方块堵死）**：先在目标坐标附近小半径（仅已加载区块）搜索安全落点；若全部失效，**禁止拆放方块、禁止落入危险区**，原地或最近安全点停下并向玩家发出本地中文提示（对照模块 3 §3.5：「住所失效时提示并在安全位置等候」）。
     - **跨维度或目标区块未加载**：**严禁强制加载区块，严禁擅自盲目跨维传送**；在未获玩家显式护送或明确冻结跨维离队策略前，保持当前安全位置并本地提示玩家“家所在维度/区块当前未加载，已原地安全等候”（是否允许无强加载的逻辑挂起回住所策略待 `decisions.md` 拍板）。

### 2.4 切维度（Dimension Switch）

- **真实路径**：`GameEventCapture.onPlayerChangedDimension`（`GameEventCapture.java:410-440`）。
  - 若 `worldData.getCompanionMode(uuid) != FOLLOW`（即 `STAY` 或 `IDLE`）：不迁移旅伴（合乎预期）。
  - 若 `mode == FOLLOW`（`L437-439`）：直接调用 `AriaCompanionEntity.summonOrRecall(player)`。
  - 若原旅伴在源维度已加载：`summonOrRecall`（`L307-309`）调用 `existing.teleportTo(targetLevel, safePos.x, safePos.y, safePos.z, Set.of(), ...)`；上游 `Entity.java:2889-2911` 执行 `unRide()` → `create(level)` → `restoreFrom(this)` → `setRemoved(CHANGED_DIMENSION)` → `level.addDuringTeleport(entity)`，保持同一 UUID。
- **核心缺口**：
  1. **下界/末地落点极高危**：传进下界传送门或末地黑曜石台时，周边常见岩浆块、火焰、熔岩海或虚空；基线 `findSafePositionNear` 既把岩浆块/火当安全格，又在黑曜石台边缘无安全格时无条件回退到 `player.position()`（甚至把旅伴直接塞进下界传送门方块内或准星正中）。
  2. **源维度已卸载时制造双实体**：若玩家在源维度远离旅伴（区块已卸载）后切维，`findOrDeduplicateCompanion` 返回空，`summonOrRecall` 忽略 `worldData.getCompanionUuid` 直接在目标维度新建克隆并覆写规范 UUID，返回源维度后出现双实体。
  3. **传送失败兜底漏洞**：`L307-309` 未检查 `existing.teleportTo(...)` 布尔返回值，若 `targetLevel.getEntity(entityId)` 为空则回落到已标记 `CHANGED_DIMENSION` 移除的旧引用 `existing`。

### 2.5 存档重进与区块卸载（Save Reload & Chunk Unload）

- **登出/关服**：`onPlayerLoggedOut`（`GameEventCapture.java:386-408`）与 `onServerStopping`（`L211-252`）仅清理会话缓存与桥接状态，不修改或删除旅伴实体，单人退出后无后台离线模拟（符合模块 3 §3.4）。
- **登入重进**：`onPlayerLoggedIn`（`GameEventCapture.java:354-384`）：
  - 若 `findOrDeduplicateCompanion` 找到已加载旅伴（`L373-376`）：强制同步 `worldData.getCompanionMode` 并清理多余副本。
  - 若未找到（`L377`）：**专门判断 `else if (worldData.getCompanionUuid(player.getUUID()).isEmpty())` 才调用 `summonOrRecall`**，避免首次之外的登录复制！
- **核心缺口**：
  1. **`summonOrRecall` / `executeFollow` / `onPlayerChangedDimension` 漏掉与登录一致的 `worldData.getCompanionUuid` 校验**：只要旅伴处于未加载区块，上述 3 条路径均会无视已登记的规范 UUID 新建第二个旅伴并覆写 `ownerToCompanion`（破坏“单存档单旅伴”硬不变量）。
  2. **区块重载后模式永久漂移**：旅伴卸载期间 `applyAction`（`L342-348`）写入新模式至 `AriaWorldData`；重载时 `readAdditionalSaveData`（`L157-170`）仅从实体旧 NBT 恢复 `TAG_MODE`，且 `tick()`（`L196-211`）与 `enforceDuplicateGuard()`（`L213-231`）从不向 `AriaWorldData` 对齐模式，导致存档记录/状态命令与实体实际行为撕裂。
  3. **`enforceDuplicateGuard()` 双体乒乓**：`L224-229` 中当规范 UUID 对应的另一实体恰好未加载时，`findEntityAcrossLevels` 返回 `null`，当前副本反将自己升级为规范 UUID，两份实体若轮流加载将永不收敛。
  4. **主人离线仍回血（多人或常驻出生点区块）**：`tick()`（`L205-208`）每 40 ticks 在未检查 `resolveOnlineOwner() != null` 的情况下无条件 `this.heal(1.0F)`。

### 2.6 目标失效（Target Invalidation）

- **已实现的局部防护**：
  - `FollowOwnerGoal.canUse / canContinueToUse`（`L465-486`）与 `LookAtOwnerGoal`（`L537-558`）均检查：`owner == null`（离线）、`!owner.isAlive()`（死亡）、`owner.isSpectator()`（旁观模式）、`owner.level() != companion.level()`（不同维度），触发后 `FollowOwnerGoal.stop()`（`L496-499`）清空引用并停止寻路。
  - `AriaBridgeService` + `LiveGameThreadBridge`（`GameEventCapture.java:1104-1169`）通过 `isSessionStillCurrent(session)` 拦截过期会话/切档后的延迟动作（返回 `REJECTED_STALE`）。
- **核心缺口**：
  1. **缺 `PlayerEvent.PlayerRespawnEvent` 监听**：`GameEventCapture.register()`（`L186-201`）未注册玩家重生事件，玩家死亡回出生点/床位后，存活的旅伴滞留原死亡地直至卸载，违背模块 3 §3.5（“玩家死亡后，仍存活的旅伴随玩家回到重生点”）与模块 4 §4.9。
  2. **家坐标失效无检测**：因 `HOME` 未实现，尚无目标坐标失效回退与本地提示机制。

---

## 3. 原有约定 vs 基线 `30363f3` 差距对照（召回 / 寻路失败 / 安全落点）

| 能力域 | 设计文档原有约定（模块 2/3/4/6） | `30363f3` 基线现状 | 核心差距与红线违背点 |
|---|---|---|---|
| **安全落点** | 模块 2 §2.3 & 3 §3.5：在附近**已加载**、可站立、无明显危险、空间足够的点落地；**避开视野正中/准星**；无安全点则保留请求并重试，**不清方块、不落进危险区** | `isSafeStandPos`（L411–425）仅验底面坚固 + 脚头无流体 + 无碰撞箱；`findSafePositionNear`（L375–409）首选正前方 `{fwdX, fwdZ}`，全败则 `return player.position()`（L408） | **四重违背**：① 放行岩浆块/火/灵魂火/细雪/凋零玫瑰；② 无条件回退 `player.position()`；③ 首选准星正中；④ `getBlockState` 前缺 `isLoaded` 校验（有同步强加载风险）。**（已选定为本轮唯一最小修复原型 `MOVE-LAND-01 / CMB-02`）** |
| **召回机制** | 模块 2 §2.4 & 3 §3.5：单存档单旅伴绝不复制；随时可召回（含跨维）；显式召回可打断等待和家务；无安全点保留请求重试；禁止强制加载区块 | `summonOrRecall`（L295–331）先扫已加载实体，找不到直接新建新 UUID 实体并覆盖 `AriaWorldData`；找到则强行传送且保留旧模式 `persistedMode` | **三重差距**：① 未加载时静默复制实体并覆写规范 UUID；② 无安全点时无条件传送进危险处；③ 显式召回不打断 `STAY`（语义待冻结） |
| **寻路失败与障碍** | 模块 3 §3.5：正常移动优先寻路，允许自主开关木门和栅栏门并尽量恢复门态；禁放/拆方块；无进展先重规划，反复失败或过远才选安全落点追赶；不盲跳悬崖 | 默认 `GroundPathNavigation` 未开 `setCanOpenDoors(true)`、无 `OpenDoorGoal`/栅栏门支持；`FollowOwnerGoal` 仅靠 `>=24` 格且 `owner.onGround()` 直接传送，`<24` 格无进展时每 10 ticks（2.0 Hz）死循环重寻路 | **四重差距**：① 闭门/栅栏门永久卡死；② `<24` 格断路/墙体 2.0 Hz 重寻路风暴且无退避；③ 离地高速（鞘翅/船/游泳）`>32` 格彻底断链；④ 无自主门态恢复 |
| **区块卸载与离线** | 模块 3 §3.4：卸载时保存状态并暂停，**绝不为旅伴强制加载区块**；玩家退出后无离线模拟；重载后重新核对状态一致性 | 未加载时 `findOrDeduplicateCompanion` 不可见；`/aria status` 误报未召唤；`readAdditionalSaveData` 不对齐 `AriaWorldData` 模式；`tick()` 离线仍回血 | **三重差距**：① 卸载后模式漂移；② 未加载态触发重复生成；③ `isSafeStandPos` 缺 `isLoaded` 存在隐式强加载隐患 |
| **回家（仅维度+坐标）** | 模块 3 §3.5 & 批次约束：仅按已指定 `dimension + x, y, z` 返回，失效时提示并在安全处等候；不引入房屋/床位识别；不擅自传送/强加载 | 仅有通用 `/aria bookmark`，无 `HOME` 模式、无家坐标、无回家目标 | 完全 `unimplemented` |

---

## 4. 已验证缺陷汇总与 Session A 重叠核查

| 优先级 | 缺陷 ID | 涉及源码文件（`30363f3`） | Session A 重叠检查（对照 `BOARD_CONTRACT.md` §3） | 本轮处置 |
|---:|---|---|---|---|
| **#1** | `MOVE-LAND-01`（与 `CMB-02` 同源） | `AriaCompanionEntity.java`、`GameEventCapture.java` | **零重叠** | **已冻结为本轮唯一最小修复原型**（由 `fixer` 实施并留证） |
| **#2** | `MOVE-DOOR-01` | `AriaCompanionEntity.java` | **零重叠** | 纳入 `movement_scenarios.md`、`move_matrix.csv` 与后续优先级清单 |
| **#3** | `MOVE-UNLOAD-01`（与 `CMB-01` 交集） | `AriaCompanionEntity.java`、`GameEventCapture.java`、`AriaWorldData.java` | **零重叠** | 纳入完整验收矩阵与 `decisions.md` 待决架构拍板 |
| 次要项 | `MOVE-HOME-01` / `MOVE-INVAL-01` / `MOVE-STAY-02` / `MOVE-LOCAL-02` | `AriaCompanionEntity.java`、`AriaCompanionMode.java`、`AriaWorldData.java`、`GameEventCapture.java`、`AriaBridgeService.java` | **零重叠** | 诚实标为 `unimplemented` 或 `static_code_gap` 进入矩阵追踪 |

---

## 5. 待决设计约定清单（供 `output/decisions.md` 收口）

1. **未加载区块内旅伴的显式召回机制（不强加载区块前提下）**：当 `AriaWorldData.ownerToCompanion` 已有规范 UUID 且原实体处于未加载区块时，如何在**绝不强制加载旧区块**的前提下既响应玩家显式召回，又杜绝返回旧区块时双实体并存？建议方案：记录 `lastKnownChunk` + `pendingDiscardOldUuid` / `activeInstanceToken`（或 `generation` 递增号）于 `AriaWorldData`，旧区块重载时在实体加载首 tick 依据 `generation` 静默销毁过期副本，同时仅当显式召回/重连且玩家确认才迁移并保留持久化状态（血量/模式等），**禁止** `/aria follow` 隐式触发新建实体。
2. **显式召回是否打断 `STAY` 模式**：基线 `summonOrRecall`（`L311`）保留 `STAY`；模块 3 §3.5 提出「显式召回可打断等待和家务」。建议明确：`/aria summon` / `J` 显式召回时，若原为 `STAY` 则切回 `IDLE`（或 `FOLLOW`，二者择一冻结）并本地提示，确保玩家召回后无需再额外敲一次指令。
3. **跟随距离与 `<24` 格不可达处理**：基线为 `start=3.5F / stop=2.2F / tp=24.0F`；模块 3 §3.5 试调建议为保持 3–5 格、>8 格追赶。需拍板是否收紧停靠缓冲（防贴身）以及 `<24` 格连续卡住（如被铁门/玻璃墙/2 格深沟隔开）超过 N 秒后的行为：采用指数退避（例如 10 → 20 → 40 → 80 ticks）+ 原地安全等待并给低频本地提示，**绝不擅自瞬移越过玩家有意设置的墙体/屏障**。
4. **「回家」跨维/未加载边界**：已冻结「家」仅存 `dimension + x, y, z` 且禁止强加载区块；需拍板旅伴处于不同维度或家坐标区块未加载时执行 `/aria home`，是仅原地安全等待并本地提示，还是允许记录「计划回家」并在该区块/维度已加载时自动寻路前往。
5. **高速离地（鞘翅/船/坐骑）滞后处理**：`FollowOwnerGoal.tick`（`L513`）要求 `owner.onGround()`，导致玩家乘船/鞘翅远行必然丢下旅伴。需拍板：是否等待玩家**下次安全着陆且附近存在已加载安全点**时（且旅伴尚未卸载）再安全收拢，或在卸载后走第 1 项的合规显式召回流程，**绝不在玩家悬空/水上强行传送**。
