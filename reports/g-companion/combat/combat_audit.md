# Aria 旅伴战斗与生存行为基线审计报告（`combat_audit.md`）

- **审计角色**：`combat`（战斗与生存分析师）
- **基线仓库与提交**：`/home/wangziyi_google_com/G-Companion/scratch/repo` @ `30363f3fce92d64a106391eed2f660282293e095`
- **上游运行时对照**：本地缓存 NeoForge `21.1.268` / Minecraft `1.21.1` 合并源码与字节码（`neoforge-21.1.268-merged.jar`）
- **只读设计输入**：`Aria-Module-02-First-Meeting.md`、`Aria-Module-03-Daily-Life.md`、`Aria-Module-04-Relationships.md`、`Aria-Module-06-Art-and-Interaction.md`
- **证据分级与边界声明**：
  - 本审计严格基于 `30363f3` 源码与上游 MC 1.21.1 / NeoForge `21.1.268` 字节码的**静态代码核查**，所有代码缺陷均如实归为 `static_code_gap`，缺失机制归为 `unimplemented`，桌面客户端渲染/交互核查归为 `manual_unverified`；**绝不**将静态核查或单元测试冒充实机运行通过。
  - 经 Gate 1 复核与 Coordinator 冻结，本批次唯一最小修复原型已定为 **`MOVE-LAND-01 / CMB-02`**（安全落点与危险方块过滤、准星避让、`isLoaded` 防强加载、拒回退 `player.position()`），由 `fixer` 在隔离仓库内独占实现与留证，其运行态结果由 `coordinator` 汇总实测日志后统一更新至总矩阵。
  - **硬约束声明**：纯 Java NeoForge 1.21.1；普通移动/等待/战斗/避险/倒地/召回行为严格 **0 云端请求**；家仅使用 **`dimension + x, y, z` 坐标**（不引入房屋/床位识别）；**严禁**引入职业、技能树、剧情分支、LLM 战斗决策、物资交互或情绪拒绝；不擅自传送或强制加载区块。

---

## 1. 基线 `30363f3` 战斗与生存真实代码地图

| 组件 / 文件 | 精确行号与符号 | 基线实际职责与边界 |
|---|---|---|
| `mod/src/main/java/com/aria/companion/game/AriaEntities.java` | `L20-L28` `ARIA_COMPANION`; `L37-L39` `onAttributeCreation` | 注册 `aria:companion`（`MobCategory.CREATURE`, `0.6F × 1.8F`, `eyeHeight=1.62F`, `clientTrackingRange=10`, `updateInterval=3`），绑定 `AriaCompanionEntity.createAttributes()` |
| `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java` | `L43-L55` 类声明与同步数据字段; `L68-L74` `createAttributes()`; `L85-L91` `registerGoals()`; `L105-L111` `setCompanionMode`; `L150-L170` NBT 存取; `L196-L231` `tick()`/`enforceDuplicateGuard()`; `L234-L251` `hurt()`; `L263-L373` `findOrDeduplicateCompanion`/`summonOrRecall`/`applyAction`; `L375-L425` `findSafePositionNear`/`isSafeStandPos`; `L437-L614` 3 个内置 Goal | 继承 `PathfinderMob`；仅存 `OwnerUUID` 与 `CompanionMode`；`goalSelector` 仅 5 个非战斗 Goal；**`targetSelector` 完全为空**；**未覆写 `die()`、`addEffect()`、`canBeAffected()`、`fireImmune()`、`doHurtTarget()`、`setPathfindingMalus()`** |
| `mod/src/main/java/com/aria/companion/game/AriaCompanionMode.java` | `L10-L46` `IDLE`, `FOLLOW`, `STAY` | 仅 3 种移动模式，无战斗子状态、无紧跟、无回家、无倒地/休养态 |
| `mod/src/main/java/com/aria/companion/game/AriaWorldData.java` | `L28-L52` 字段; `L173-L236` UUID/模式/去重; `L189-L193` `clearCompanionUuid` | Overworld `SavedData`（`aria_world_identity`）：仅持久化 `saveId`、`ownerToCompanion`、`ownerModes`、`bookmarks`；无生命/倒地/休养/死亡状态或 `STAY` 锚点字段；`clearCompanionUuid` 全仓零调用 |
| `mod/src/main/java/com/aria/companion/game/GameEventCapture.java` | `L186-L201` `register`; `L354-L440` 登录/登出/切维; `L475-L523` `onLivingDeath`; `L792-L923` `/aria` 命令; `L1104-L1156` `LiveGameThreadBridge` | `onLivingDeath` 仅记录 `ServerPlayer` 死亡日志/旧桥事件；**未订阅 `PlayerEvent.PlayerRespawnEvent`**；`/aria summon`、`/aria follow`（失配兜底）、`FOLLOW` 切维与 `J` 键全部直调 `summonOrRecall(player)` |
| `mod/src/main/java/com/aria/companion/bridge/AriaBridgeService.java` | `L280-L291` 直控本地分流; `L337-L372` `issueLocalControl`/`summonOrCallCompanion`; `L1116-L1123` `applyDirectLocalActionAsync` | 纯 Java 模式下直接本地模式控制与召回均 **0 云端请求**；但 `issueLocalControl` 丢弃 `applyCompanionActionOnServerThread` 返回的 `FAILED_UNAVAILABLE` 并仍派发成功气泡 |
| `mod/src/main/java/com/aria/companion/protocol/ActionAllowlist.java` & `AllowedActionType.java` | `AllowedActionType.java:5-9`; `ActionAllowlist.java:36-82` | 仅允许 `NONE`、`FOLLOW`、`STAY`、`LOOK_AT_PLAYER`；无任何战斗指令或 LLM 战斗动作入口（符合安全边界） |
| `mod/src/main/java/com/aria/companion/game/SnapshotCapture.java` | `L2025-L2090` `captureNearbySummary` | `L2035` 用 `entity instanceof Enemy` 判定 `nearby.hostilesNearby`；`L2074-L2089` 采集旅伴在场/模式/距离（死亡或卸载统一上报 `absent`） |
| `mod/src/main/java/com/aria/companion/game/AriaCompanionClientRenderer.java` | `L26-L40` 构造与父类 `HumanoidMobRenderer` | 使用 `PlayerModel`（slim）渲染；经 NeoForge `21.1.268` 字节码确认，父类默认添加 `CustomHeadLayer`/`ElytraLayer`/`ItemInHandLayer`，未添加 `HumanoidArmorLayer`（天然隐藏盔甲外观，保留手持渲染） |
| **现有测试覆盖** | `AriaWorldDataAndGuardTest.java`（4 `@Test`）; `AriaItemRegistryGameTests.java`（6 `@GameTest`）; `J3ModpackAndVisibilityGameTests.java`（4 `@GameTest`） | 对 `AriaCompanionEntity` 实体的战斗、受击、误伤、危险地形、落点与死亡/重生自动化覆盖率为 **0（0 单测 + 0 GameTest）** |

---

## 2. `30363f3` 战斗与生存能力三态审计清单

### 2.1 已实现（Implemented in `30363f3`）

| 能力模块 | 源码位置与符号 | 已实现行为 | 已知边界 |
|---|---|---|---|
| 实体属性基础注册 | `AriaEntities.java:20-39`；`AriaCompanionEntity.java:68-74` | 注册 `MAX_HEALTH=40.0D`、`MOVEMENT_SPEED=0.32D`、`FOLLOW_RANGE=32.0D`、`KNOCKBACK_RESISTANCE=0.4D` | 未注册 `ATTACK_DAMAGE`；40 HP 高于玩家 20 HP 基准 |
| 非战斗 Goal 优先级框架 | `AriaCompanionEntity.java:85-91` | `0:FloatGoal`、`1:FollowOwnerGoal(1.1D, 3.5F, 2.2F, 24.0F)`、`2:LookAtOwnerGoal(10.0F)`、`3:LookAtPlayerGoal(8.0F)`、`4:SafeIdleGoal` | `targetSelector` 为空；`STAY` 阻止 `FollowOwnerGoal` 启动（`L462`），但维持 `LookAtOwnerGoal`（`L545`） |
| 归属玩家直接/投射物误伤屏蔽（部分） | `AriaCompanionEntity.java:238-241` | `source.getEntity()` 非空且 UUID 等于 `getOwnerUuid()` 时，`hurt()` 返回 `false` | 仅对经由 `hurt()` 且 `source.getEntity() == owner` 生效（见 D-3 漏洞） |
| 6 类环境伤害免疫与普通伤害封顶 | `AriaCompanionEntity.java:242-250` | 免疫 `IS_FALL`、`IS_DROWNING`、`IN_WALL`、`CACTUS`、`SWEET_BERRY_BUSH`、`CRAMMING`；其他非 `BYPASSES_INVULNERABILITY` 伤害封顶 `Math.min(amount, 4.0F)` | 不免火/熔岩/岩浆块/爆炸/冰冻/凋零/魔法；虚空等无上限 |
| 定时被动回血与已加载实体去重 | `AriaCompanionEntity.java:205-231` | 每 40 ticks 在 `isAlive()` 且未满血时 `heal(1.0F)`，并执行 `enforceDuplicateGuard()` | 不判断玩家是否在线（见 D-5）；战斗/着火时也无条件回血；去重仅限已加载实体 |
| 玩家死亡事件被动记录 | `GameEventCapture.java:475-523` | `onLivingDeath` 记录玩家死因摘要至 `recentChanges`（非纯 Java 模式入队 `death` 事件） | 忽略旅伴死亡；不触发旅伴随行或状态同步 |
| 本地模式控制与召回 0 云端调用 | `GameEventCapture.java:792-847, 898-923`；`AriaBridgeService.java:280-291, 337-372` | `/aria summon|follow|stay|status`、`J` 键、快捷按钮及 `"跟我来"`/`"在这里等我"` 直控在纯 Java 模式下均不发起任何云端推理 | 符合 `cloud_requests_max == 0` 要求 |

---

### 2.2 有缺陷（Defective in `30363f3` — `static_code_gap`）

#### D-1：旅伴死亡（或未加载）后经 4 条正常路径静默新建满血克隆并覆写 `AriaWorldData` UUID
- **精确证据**：
  - `AriaCompanionEntity.java:43-55, 234-251`：未覆写 `die(DamageSource)`，无倒地/死亡/休养态。`BYPASSES_INVULNERABILITY`（如虚空 `FELL_OUT_OF_WORLD`、`/kill`）在 `L235-L237` 无上限透传；火/熔岩/岩浆块/敌怪/爆炸每 10 ticks 最多造成 `4.0F`（最高 `8.0 HP/s`），远超 `tick()` 每 40 ticks `1.0F`（`0.5 HP/s`，`L205-L208`），持续受击或落熔岩约 5.3 秒即死亡。
  - `GameEventCapture.java:475-478`：`onLivingDeath` 仅处理 `event.getEntity() instanceof ServerPlayer`，完全忽略 `AriaCompanionEntity` 死亡。
  - `AriaWorldData.java:49-52, 189-193`：无生命周期状态字段；`clearCompanionUuid()` 在整个 `mod/src` 零调用；旅伴死亡后 `ownerToCompanion` 保留已死 UUID。
  - `AriaCompanionEntity.java:263-293`：`findOrDeduplicateCompanion` 仅扫描各维度已加载的 `companion.isAlive()`（`L272`），对已死或未加载旅伴均返回 `Optional.empty()`。
  - **4 条静默重建路径**：`/aria summon`（`GameEventCapture.java:815`）、快捷键 `J`（`AriaClientKeybinds.java:52-54` -> `UxClientHooks.java:135-151` -> `AriaBridgeService.java:366-372` -> `GameEventCapture.java:1135`）、`/aria follow` 失配兜底（`GameEventCapture.java:827-830`）、`FOLLOW` 模式切换维度（`GameEventCapture.java:437-439`）——全部进入 `AriaCompanionEntity.summonOrRecall`（`L317-L330`），无条件创建**全新随机 UUID、满血 `40.0F` 实体**并覆写 `worldData.setCompanionUuid(ownerUuid, spawned.getUUID())`（`L329`）。
  - 另 `/aria status`（`GameEventCapture.java:907, 915`）与 `SnapshotCapture.captureNearbySummary`（`SnapshotCapture.java:2074-2089`）均无法区分“未召唤”、“区块卸载”与“已死亡”。
- **游玩影响**：直接破坏模块 2.4 / 3.5 / 3.6 / 4.9“单存档单旅伴身份一致、禁止借召回/死亡复制实体或满血复活”的核心不变量。

#### D-2：危险地形落点校验漏检 + 无条件回退 `player.position()` + 缺火/熔岩/岩浆块/细雪/凋零避险（Gate 2 首选修复项 `MOVE-LAND-01 / CMB-02`）
- **精确证据**：
  - `AriaCompanionEntity.java:411-425`（`isSafeStandPos`）：仅查脚下 `isFaceSturdy(..., UP)`、脚/头无流体、脚/头 `getCollisionShape().isEmpty()`。经 NeoForge `21.1.268` 字节码核实：
    - 脚下 `minecraft:magma_block` 顶面为完整刚体（`isFaceSturdy==true`），`stepOn` 造成 `hotFloor`（`1.0F / ~10 ticks` = `2.0 HP/s`）——**错误判安全**；
    - 脚部 `minecraft:fire` / `minecraft:soul_fire`（`BaseFireBlock`）与 `minecraft:wither_rose`（`WitherRoseBlock`）无流体且碰撞箱为空——**错误判安全**；
    - 脚部/头部 `minecraft:powder_snow`（`PowderSnowBlock.getCollisionShape`）在 `CollisionContext.empty()` 下返回 `Shapes.empty()`——**错误判安全**；
    - 未调用 `level.isInWorldBounds(...) && level.isLoaded(...)`（`L414-L416` 直调 `level.getBlockState` 存在隐式强制加载区块风险）。
  - `AriaCompanionEntity.java:375-409`（`findSafePositionNear`）：首选正前方准星位 `{fwdX, fwdZ}`（`L381-L385`），全部 52 个候选失败后在 `L408` **无条件返回 `player.position()`**；`summonOrRecall`（`L301`）甚至不检查 `player.onGround()`，可将旅伴强行传送至玩家所在的熔岩、火焰、营火或悬空虚空上方。
  - `AriaCompanionEntity.java:85-91, 242-250`：`hurt()` 未免疫 `IS_FIRE`（`inFire`/`onFire`/`lava`/`hotFloor`/`campfire`）、`IS_EXPLOSION`、`IS_FREEZING`、`WITHER`；且实体无任何避险 Goal（`FloatGoal` 在熔岩中仅原地跳跃不离池）。处于 `STAY`/`IDLE` 或距玩家 `< 3.5` 格的 `FOLLOW` 时，岩浆块（`2.0 HP/s`）、火焰与熔岩（`8.0 HP/s`）净扣血远大于 `0.5 HP/s` 自回，旅伴原地站立直至烧死（岩浆块约 27 秒、熔岩约 5.3 秒）。
- **游玩影响**：下界、洞穴、雪山与营地高频日常触发，单次召回或 24 格自动追赶即可导致旅伴落地即损血甚至烧死。
- **Gate 2 状态**：已由 Coordinator 冻结为唯一最小修复原型（`fixer` 负责落点安全、避开准星、`isLoaded` 防强加载与拒绝不安全回退，详见 `BOARD_CONTRACT.md` §3）；但主动避险 Goal 与火/熔岩脱困仍属后续增强项。

#### D-3：玩家/友方误伤屏蔽存在药水状态效果与间接伤害绕过 + 中立生物误判陷阱
- **精确证据**：
  - **状态效果绕过 `hurt()`**：经 NeoForge `21.1.268` `ThrownPotion.applySplash` 字节码核实，归属玩家投掷的**喷溅/滞留剧毒或凋零药水**（非瞬间效果）直接调用 `LivingEntity.addEffect(MobEffectInstance, Entity)`，**完全绕过** `AriaCompanionEntity.hurt()`（`L238-L241`）；随后 `PoisonMobEffect` / `WitherMobEffect` 周期扣血时 `source.getEntity() == null`，`hurt()` 正常放行扣血（`AriaCompanionEntity` 未覆写 `addEffect` / `canBeAffected`）。注：瞬间伤害药水走 `applyInstantenousEffect` 带 owner 归属，会被 `hurt()` 正常拦截。
  - **无归属间接伤害与未绑定窗口**：红石/发射器点燃 TNT、下界/末地床与重生锚爆炸、玩家倒熔岩或打火石点火均使 `source.getEntity() == null`，绕过 `L239` 造成最高 `4.0F` 伤害；此外通过 `/summon aria:companion` 生成但尚未交互绑定前，`DATA_OWNER_UUID` 为 `Optional.empty()`（`L79`），玩家攻击直接生效；多人联机中非 owner 友方玩家及归属玩家驯服的宠物（`source.getEntity()` 为宠物 UUID）亦不受 `L239` 保护。
  - **中立生物误判陷阱**：`SnapshotCapture.java:2035` 仅以 `if (entity instanceof Enemy)` 标记 `nearby.hostilesNearby = true`。在 MC 1.21.1 中，未激怒的 `EnderMan`、`ZombifiedPiglin`、`Piglin` 及白天 `Spider` 均继承 `Monster implements Enemy`，仅凭 `instanceof Enemy` 会将完全中立的生物误判为敌对，若后续战斗目标选择沿用此口径将直接违背模块 3.6“不能只凭靠近就认定中立生物敌对”。
- **游玩影响**：战斗中玩家投掷毒/凋零药水或布设环境陷阱仍会误伤旅伴；若未来战斗复用 `instanceof Enemy` 将引发旅伴主动挑衅末影人与僵尸猪灵群的严重事故。

#### D-4：`STAY` 指令缺少锚点与避险、显式召回与模式语义分裂、以及指令与 UI 行为不一致
- **精确证据**：
  - `AriaCompanionEntity.java:46-55, 73, 85-91`：`STAY` 仅禁用 `FollowOwnerGoal`（`L462`），不记录等待锚点坐标，也无受击避险/归位逻辑；受僵尸/骷髅或爆炸击退（`KNOCKBACK_RESISTANCE=0.4`）后永久偏离等待点且原地持续挨打。
  - `AriaCompanionEntity.java:300-314`：`summonOrRecall(player)` 将 `STAY` 中的旅伴传送至玩家身边（`L307`），却在 `L311` 继续写入 `active.setCompanionMode(persistedMode)`（仍为 `STAY`），导致物理上已强行打断等待位置，但模式仍锁定 `STAY`，与模块 3.5“显式召回可打断等待和家务”语义不一致。
  - `GameEventCapture.java:827-831` vs `AriaBridgeService.java:337-353, 1116-1123`：旅伴处于未加载区块时，`/aria follow` 见 `applyAction` 返回 `false` 会兜底调 `summonOrRecall`（引发克隆风险）；而 UI 按钮/对话“跟我来”调 `issueLocalControl(FOLLOW)` -> `applyDirectLocalActionAsync` 丢弃 `FAILED_UNAVAILABLE` 且不召回，却仍向玩家弹出 `"好，我跟着你。"` 气泡（`AriaBridgeService.java:347-349`）。
- **游玩影响**：玩家难以信赖 `STAY` 安全守点，召回后“人来了但锁死在原地”，且 UI 气泡与实际状态脱节。

#### D-5：缺失 `PlayerEvent.PlayerRespawnEvent` 导致玩家死亡重生后旅伴滞留/复制 + 离线仍每 40 ticks 自动回血
- **精确证据**：
  - `GameEventCapture.java:186-201` 未注册 `PlayerEvent.PlayerRespawnEvent`；玩家死亡后（尤其下界/末地死亡重生回主世界，注意 `PlayerRespawnEvent` 不触发 `PlayerChangedDimensionEvent`），`FollowOwnerGoal.canUse()`（`AriaCompanionEntity.java:469`）因维度不同返回 `false`，存活旅伴滞留死亡点；原区块卸载后一旦玩家召回或 `/aria follow`，因 `findOrDeduplicateCompanion` 仅查已加载实体而复制第二名旅伴。
  - `AriaCompanionEntity.java:205-208`：`tick()` 每 40 ticks 仅判断 `getHealth() < getMaxHealth() && isAlive()` 即 `heal(1.0F)`，未检查 `resolveOnlineOwner() != null`（多人服或区块保持加载且玩家离线时持续自动回血，违背模块 3.4“玩家退出后不模拟恢复或伤害”）。
- **游玩影响**：违背模块 3.5“玩家死亡后仍存活旅伴随玩家回重生点且不复制/不补满血”与模块 3.4 离线冻结原则。

#### D-6：基础生命值（40 HP）与无条件自回（0.5 HP/s）偏离模块 3.1 / 3.6 设计基准
- **精确证据**：`AriaCompanionEntity.java:70`（`MAX_HEALTH=40.0D`）与 `L205-L208`（无条件每 40 ticks `heal(1.0F)`）。
- **游玩影响**：与模块 3.6“双方基础属性采用同一基准（玩家 20 HP）”及模块 3.1“受伤后脱险/休息/恢复物品恢复”存在口径差异，需在 `decisions.md` 拍板。

---

### 2.3 未实现（Unimplemented in `30363f3`）

| 序号 | 未实现机制 | 规范出处 | `30363f3` 缺口证据 |
|---|---|---|---|
| **U-1** | **主动/被动战斗目标选择与攻击执行**（含 `ATTACK_DAMAGE` 属性、`targetSelector`、近战/远程攻击 Goal） | 模块 3.6 | `AriaCompanionEntity.java:68-74` 无 `ATTACK_DAMAGE`；`L85-L91` `targetSelector` 为空，无任何攻击 Goal |
| **U-2** | **保护玩家（敌对生物锁定玩家后在第一击前主动介入）与自卫反击** | 模块 3.6 | 无监控 `Mob.getTarget() == owner` 或 `OwnerHurtByTargetGoal`/`HurtByTargetGoal` 实现 |
| **U-3** | **4 种战斗偏好（主动 / 协同[默认] / 自卫 / 避战）与目标失效即时停手** | 模块 3.6 | `AriaCompanionMode.java` 与 `AriaWorldData.java` 无战斗偏好字段与目标失效重置逻辑 |
| **U-4** | **战后自动恢复原指令**（恢复进战前的 `FOLLOW` / `STAY` / `IDLE` / 回家坐标） | 派工 #2 + 模块 3.5/3.6 | 无战前模式/锚点栈，无脱战恢复状态机 |
| **U-5** | **双向误伤之“旅伴 -> 玩家/友方宠物”保护** | 模块 3.6 | 因无攻击逻辑，尚未实现攻击前友方目标过滤、近战横扫豁免与弹道/AoE 友伤阻断 |
| **U-6** | **倒地（Downed）与休闲/标准双档救援及休养状态机**（0 HP 拦截转倒地、3 秒持续交互救援与中断重试、休闲 30 秒安全自起、标准 2 分钟回住所休养 1 游戏日、无住所安全回退、召回/跨维/重生保留倒地与剩余时间、离线暂停、卸载不强加载） | 模块 3.6 / 4.9 | `AriaCompanionEntity` 无 `die()` 拦截与倒地态；`AriaWorldData` 无倒地/休养/剩余时间字段 |
| **U-7** | **生命阈值分段生存行为**（`>70%` 常规、`40%-70%` 留意恢复、`20%-40%` 优先脱险、`<20%` 低频本地求助）与**紧急避险优先于日常/等待**（主动离开熔岩/火/岩浆块/苦力怕爆炸范围） | 模块 3.6 / 3.8 | 无血量分段状态机，无危险地形逃离 Goal，未覆写 `setPathfindingMalus` |
| **U-8** | **玩家死亡重生后存活旅伴自动随行**（保留生命值与状态回重生点） | 模块 3.5 / 4.9 | `GameEventCapture.java:186-201` 未监听 `PlayerEvent.PlayerRespawnEvent` |
| **U-9** | **`AriaCompanionEntity` 战斗/生存自动化测试覆盖** | 派工 #2 / #3 | 现有 195 `@Test` + 10 `@GameTest` 对 `AriaCompanionEntity` 覆盖均为 `0` |

---

## 3. 职责检查点逐条核对摘要

1. **已有战斗目标选择**：**未实现**（`targetSelector` 为空；`SnapshotCapture.java:2035` 仅在快照侧用 `entity instanceof Enemy` 扫描附近敌对且存在中立生物误判）。
2. **保护玩家**：**未实现**（无法在敌对生物锁定玩家后于第一击前介入，亦无玩家受击反击）。
3. **自保**：**仅静态减伤，无主动自保**（实现 6 类环境免疫、非豁免 `4.0F` 限伤与每 40 ticks 无条件回 1 HP；无反击、无脱险、无火/熔岩/岩浆块/爆炸/细雪/凋零防护，站危险块会活活烧死）。
4. **战斗结束恢复原指令**：**未实现**（尚无战斗状态与战前模式/锚点恢复机制）。
5. **倒地与死亡后的状态**：**倒地未实现；死亡后存在严重状态破坏缺陷**（旅伴可被虚空或持续火/熔岩/怪物杀灭，死亡后 4 条正常路径静默新建满血新 UUID 克隆并覆写 `AriaWorldData`；玩家死亡重生后无随行迁移）。

---

## 4. 未定机制待决问题清单（供 `decisions.md` 冻结）

以下待决问题均严格限定在纯 Java 本地机制边界内，**不引入任何职业、技能树、剧情分支、LLM 战斗决策或情绪拒绝**：

| 编号 | 待决问题 | 冲突/空白来源 | 建议冻结方向（供 Coordinator 裁定） |
|---|---|---|---|
| **CQ-01** | 旅伴死亡与未加载在 `summonOrRecall` / `/aria follow` / 切维中的最小安全契约 | D-1 vs 模块 3.6/4.9（首版禁止永久死亡但又禁克隆/禁借召回满血复活） | 短期防线：先区分“已登记实体暂未加载”与“生命归零”；长期（首版正式态）：生命归零必须拦截进入持久化 `DOWNED` 状态（保留同一 UUID），召回仅迁移位置而不清除倒地态或补满血 |
| **CQ-02** | 显式召回（`/aria summon` / `J` 键）对 `STAY` 模式的语义 | D-4：`AriaCompanionEntity.java:311` 保留 `STAY` vs 模块 3.5“显式召回可打断等待” | 建议冻结为：显式召回把 `STAY` 切换为 `IDLE`（或 `FOLLOW`，二选一明确文档化）并给出本地提示；绝不静默把旅伴瞬移后继续锁死在旧 `STAY` 锚点语义下 |
| **CQ-03** | `STAY` 模式下的避险/自卫最大偏离半径与回位规则 | 模块 3.5“允许避险” + 模块 3.8“紧急安全优先” vs `30363f3` 无锚点 | 建议：`STAY` 记录锚点 `(dimension, x, y, z)`；遇火/熔岩/敌怪时允许在 `<= 6~8` 格内短距避险/自卫，脱离威胁且原锚点安全后自动返回锚点；锚点本身变危险时在最近安全格重新驻留并本地提示 |
| **CQ-04** | 基础生命值（`40.0D` vs `20.0D`）与无条件每 40 ticks 回血（`0.5 HP/s`）的口径对齐 | D-6：`AriaCompanionEntity.java:70, 205-208` vs 模块 3.6“同一基准”与模块 3.1 | 建议在正式引入战斗/倒地前统一决策：保持临时 `40.0D` 过渡，或在接入倒地救援后对齐玩家 `20.0D` 并把无条件回血改为脱战/安全态低速恢复（且玩家离线时暂停） |
| **CQ-05** | 间接误伤与药水/多人友伤的精确屏蔽白名单 | D-3：喷溅剧毒/凋零绕过 `hurt()`、无 owner TNT/床/锚爆炸、玩家驯服宠物与非 owner 玩家 | 建议冻结：① 覆盖 `addEffect` 屏蔽归属玩家来源（`effectSource == owner`）的负面效果（`!effect.isBeneficial()`）；② 屏蔽归属玩家驯服宠物（`OwnableEntity.getOwnerUUID() == ownerUuid`）的误伤；③ 无归属环境爆炸（红石 TNT/床/锚）按正常环境伤害+避险处理；④ 旅伴攻击前强制校验不锁定玩家及玩家驯服实体 |
| **CQ-06** | 主动保护（第一击前介入）与中立生物判定的精确条件 | 模块 3.6 + D-3 `SnapshotCapture.java:2035` `instanceof Enemy` 陷阱 | 建议冻结：禁止仅凭 `instanceof Enemy` + 距离攻击！协同模式第一击前介入条件严格限定为：`mob instanceof Mob m && m.getTarget() == owner`（辅以 `m instanceof NeutralMob n && ownerUuid.equals(n.getPersistentAngerTarget())`），并排除已驯服于玩家的实体与目标已死亡/超距/跨维失效态 |
| **CQ-07** | 玩家死亡重生（含跨维度）时，处于 `STAY` 留守家（维度+坐标）的旅伴是否随行回重生点 | 模块 3.5“仍存活旅伴随玩家回重生点” vs `STAY` 明确留守意图 | 建议冻结：`FOLLOW`（及可选 `IDLE` 同场景近距）存活旅伴随玩家回重生点（保留血量与状态）；明确 `STAY`（尤其是留守已登记家庭坐标 `dimension + x, y, z`）的旅伴是否保留留守或一律随行需二选一拍板 |
| **CQ-08** | 标准模式无人救援“回住所休养 1 游戏日”与无住所回退的最小坐标契约 | 模块 3.6 / 4.9 + 本批次“家仅维度+坐标，不强加载区块”约束 | 建议冻结：住所仅读取 `AriaWorldData` 中登记的家庭坐标 `(dimension, x, y, z)`（无房屋/床位识别）；若住所区块未加载，不强制加载区块，仅持久化休养状态与剩余有效游玩时长；若未设置住所，则以玩家附近安全落点作为临时休养点 |

---

## 5. 范围禁令核对（Scope Non-Goals）

本审计与后续战斗/生存验证**严格禁止**引入以下越界内容：
1. 职业系统、等级成长、技能树或角色先天战斗属性差异（模块 3.6/3.7 明确基础属性同基准、无等级/技能树）。
2. 剧情分支、好感/积怨/恋爱数值联动或**情绪拒绝**（不得因情绪拒绝保护、跟随或避险）。
3. **LLM 战斗决策**或任何云端推理触发（所有目标选择、避险、模式切换、倒地与救援均为纯 Java 本地逻辑，`cloud_requests_max == 0`）。
4. 背包/箱子/食物消耗等物资交互耦合（留待独立阶段，不与本批次移动/战斗基线验证混做）。
5. 擅自传送进危险地形或强制加载未加载区块。
