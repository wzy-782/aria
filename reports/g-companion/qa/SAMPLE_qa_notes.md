# G-Companion QA Gate 1 最小样例说明（`SAMPLE_qa_notes.md`）

- **核对基线**：`/home/wangziyi_google_com/G-Companion/scratch/repo` @ `30363f3fce92d64a106391eed2f660282293e095`
- **对应样例矩阵**：[SAMPLE_qa_matrix.csv](../qa/SAMPLE_qa_matrix.csv)
- **证据声明**：本步（Gate 1）仅对隔离只读仓库执行静态代码与现有测试清单审计，**未修改**任何源码，亦未运行实机桌面客户端；所有基线状态均如实标注为 `static_code_gap`、`unimplemented` 或 `manual_unverified`，绝不将静态推理或单测模拟当作实机通过。

---

## 1. 三层验证边界与无 GUI 环境复现策略

| 验证层 (`verification_layer`) | 运行载体与工具链 | **能够证明** | **绝不能证明** | 适用场景示例 |
|---|---|---|---|---|
| `unit_test` | Gradle JUnit 5（JDK 21 `JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21`，`env -u ARIA_LLM_API_KEY`，`./gradlew verifyJavaToolchain test`），本地 `127.0.0.1` Mock HTTP / `GameThreadBridge` 替身 | 协议与模式枚举转换、`AriaWorldData` NBT 读写与 UUID 判重逻辑、`ActionAllowlist` 拦截、`AriaBridgeService` 会话切换/取消/断网/无 API Key 时的 `0` 云端请求与非阻塞行为 | 真实 Minecraft 实体寻路、物理碰撞、方块状态、区块加载/卸载、跨维传送、`GoalSelector` 调度或客户端渲染 | `QA-UT-001`（断网且无 Key 下本地直控 + 离档清理 + `0` 云端请求） |
| `gametest` | 无头 NeoForge 1.21.1 `GameTestServer`（`./gradlew runGameTestServer --no-daemon`，`Dist.DEDICATED_SERVER`，纯 Java、0 Python/Node） | 真实 `ServerLevel` 与 `AriaCompanionEntity`（`aria:companion`）实体注册、属性、`FollowOwnerGoal` / `LookAtOwnerGoal` / `SafeIdleGoal`、`GroundPathNavigation`、真实方块地形（窄门/楼梯/水域/岩浆块/火/悬崖）、远距未加载坐标非强加载探测 + NBT 移出重载模拟卸载、`hurt()` 免疫/伤害上限、持久化 NBT 与 `AriaWorldData` 联调、实装环境下普通行为 `0` 云端请求 | 单人集成服务器 `ESC` 暂停冻结（`PauseScreen`）、`GameTestServer` 结构常驻区块的原地自然距离卸载、OpenGL 实体/头顶气泡渲染、第一人称准星遮挡观感、客户端快捷键与交互式退档重进流程 | `QA-GT-001`（按 Q-FIX-2：远距未加载非强加载探测 + NBT 移出重载模拟卸载；自然卸载由 `QA-MO-002` 补足） |
| `manual_observation` | 真实交互式 NeoForge 1.21.1 桌面客户端（单人隔离测试存档，断网且不配置 API Key） | 单人 `ESC` 暂停期间服务端 tick 冻结与客户端壁钟计时一致性、第一人称视角准星遮挡与模型/气泡渲染、真实“保存并退出→主菜单→重进存档”生命周期、玩家主观卡顿与体验观感 | 不可替代自动化回归门禁；无 GUI 的 Linux 容器中只能保持 `manual_unverified`，等待真机按核查步骤逐项实测 | `QA-MO-001`（单人 ESC 暂停、对话界面非暂停、安全落点视野避让与退档重进） |

### 无 GUI 环境下的可执行无头复现与手工核查衔接
1. **无头可执行部分（待 Gate 2 / Fix 阶段由唯一作者在隔离仓库执行并采集真实日志）**：
   - `unit_test`：`cd /home/wangziyi_google_com/G-Companion/scratch/repo/mod && env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 ./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon`
   - `gametest`：`cd /home/wangziyi_google_com/G-Companion/scratch/repo/mod && env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 ./gradlew --no-daemon --init-script /home/wangziyi_google_com/G-Companion/output/patches/companion-gametest.init.gradle runGameTestServer`（独立运行纯 Vanilla + Aria 旅伴测试须附带上述 `--init-script`，避免裸跑默认 `aria_gametest` 命名空间触发第三方 `.gametest_mods` 依赖）
   - 无头可替代验证项：实体 tick 推进、寻路位移序列、重复寻路次数、危险方块落点判定、`level.isLoaded()` 非强加载校验、跨维实体数量与 UUID、`hurt()` 伤害结算、`AriaBridgeService` + `CloudConfigManager` 断网无 Key `0` HTTP 请求。
2. **必须保留为 `manual_observation` 的手工核查步骤（针对 `QA-MO-001`）**：
   - **准备**：构建纯净模组 JAR 并启动隔离单人测试存档；断开外网且不在 `AriaSettingsScreen` 中填写 API Key；执行 `/aria status` 确认 `实体:在场`、`模式:follow`、`后端:DEGRADED`。
   - **暂停核查**：用常规手段让旅伴血量低于满血（如 `28/40`）并记录 F3 坐标与时间；按 `ESC` 停留在游戏暂停界面满 `30 s` 后恢复，立即比对坐标（`pause_pos_delta == 0`）、血量（`pause_hp_delta == 0`，验证 `tickCount % 40` 回血已暂停）及头顶气泡显示是否错乱（关注 `AriaCompanionClientRenderer.clientBubbleExpiresAtMs` 使用 `System.currentTimeMillis()` 与服务端 `gameTime` 的漂移）。
   - **非暂停对话核查**：按 `K` 打开 `AriaDialogueScreen`（`isPauseScreen() == false`），确认世界实体继续移动、点击本地“在这里等我 / 跟我来”按钮立即生效且日志无出站 HTTP 请求。
   - **落点与准星核查**：面向平地与岩浆块/火对照区按 `J`（`/aria summon`），肉眼与 F3 核对旅伴是否直接挡在准星正中（`findSafePositionNear` 现状首选 `{fwdX, fwdZ}`）或落到危险方块上。
   - **退档重进核查**：执行“保存并退出至标题界面”，等待 `30 s` 后重新进入同一存档，核对世界内仅有 `1` 名旅伴、UUID/模式/血量与退档前一致、无重复生成且日志 `0` 云端请求。

---

## 2. 可量化观测指标与采集方案

| 指标类别 | 指标名称与单位 | 精确定义与判定门槛 | 采集方法（对应验证层） |
|---|---|---|---|
| **卡住时长** | `stuck_ticks` (`ticks`) / `stuck_seconds` (`stuck_ticks / 20.0 s`) | `mode == FOLLOW` 且 `distanceTo(owner) > startDistance` 期间，连续满足水平位移 `hypot(x_t - x_{t-1}, z_t - z_{t-1}) < 0.15` 格的连续 tick 数。可达地形（窄门/楼梯/水域）连续卡住 `> 60 ticks (3.0 s)` 判异常；不可达地形（断路/封门）必须在限定窗口内触发降频/停滞处理而非无限顶墙空转。 | `gametest`：在 `GameTestHelper` 逐 tick 回调中采样 `companion.position()`，记录最长连续停滞段与总停滞占比；`manual_observation`：F3 坐标 + 计时秒表。 |
| **重复寻路频率** | `repath_rate_hz` (`次/秒`) / `repath_count_100t` (`次/100 ticks`) | 统计窗口内导航路径重建次数（`FollowOwnerGoal` 调用 `navigation.moveTo(...)` 或 `navigation.getPath()` 对象/终点刷新次数）除以时间窗。基线 `FollowOwnerGoal.tick()`（`AriaCompanionEntity.java:507-520`）每 `10 ticks` 无条件调用一次（`2.0 Hz`），不可达场景无退避机制。验收要求：不可达时须退避降频（如 `<= 0.5 Hz` 或暂停重算直至目标位移/障碍变化）。 | `gametest`：每 tick 检查 `companion.getNavigation().getPath()` 引用/节点变化及 `isInProgress()` 切换，或对目标导航入口做无侵入采样计数。 |
| **位置异常** | 1) `hazard_landing_count` (`次`)<br>2) `inside_solid_collision_ticks` (`ticks`)<br>3) `crosshair_yaw_offset_deg` (`度`)<br>4) `cross_dim_coord_mismatch` (`布尔`) / `chunk_force_loaded` (`布尔`) | 1) 落点 `below/feet/head` 不得命中危险方块（`LAVA`, `MAGMA_BLOCK`, `FIRE`, `SOUL_FIRE`, `CAMPFIRE`, `SOUL_CAMPFIRE`, `WITHER_ROSE`, `POWDER_SNOW`, `CACTUS`, `SWEET_BERRY_BUSH`）或悬空虚空，要求 `== 0`；<br>2) `!level.noCollision(companion)`（穿墙/嵌块）要求 `== 0`；<br>3) 召回/安全传送落点相对玩家水平视线夹角 `|yaw_offset|`，应尽量避开视野正中（如 `> 20°`，基线首候选 `{fwdX, fwdZ}` 约为 `0°`）；<br>4) 切维后 `companion.level().dimension() == player.level().dimension()` 且位置经目标维度安全点校验，未加载区块探测后 `level.isLoaded(pos)` 保持 `false`。 | `gametest`：直接读取 `BlockState`、`level.noCollision(entity)`、`player.getLookAngle()` 与落点向量点积反余弦、`level.isLoaded(pos)`；`manual_observation`：第一人称准星截图/目视 + F3 方块坐标。 |
| **状态恢复一致性** | `(entity_count_all_levels, uuid_match, mode_match, health_delta)` | 跨离开/重进、暂停恢复、区块卸载重载、切维度后：<br>- 全维度遍历存活 `AriaCompanionEntity` 数量恒为 `1`（且无 `dup_coexist_ticks > 0`）；<br>- 实体 `getUUID()` == `AriaWorldData.getCompanionUuid(owner)` == `U0`；<br>- 实体 `getCompanionMode()` == `AriaWorldData.getCompanionMode(owner)`；<br>- 暂停/离档/卸载窗口内 `health_delta == 0.0`（不离线偷回血、不无故重置满血）。 | `unit_test`：`AriaWorldData` NBT 往返断言；`gametest`：全 `server.getAllLevels()` 扫描实体、读取 `Entity.saveWithoutId` / `load` NBT、`AriaWorldData` 与 `getHealth()` 断言；`manual_observation`：`/aria status` + 实体观察。 |
| **云端请求次数** | `cloud_requests_count` (`次`) | **硬门禁：`cloud_requests_max == 0`**。所有普通移动、跟随、等待、回家（仅维度+坐标）、召回、战斗/受击、区块卸载、离档重进、游戏暂停、断网/无 API Key 本地控制均严禁触发任何出站 HTTP / LLM 推理请求。 | `unit_test` & `gametest`：在 `JAVA_LIVE` 下挂载本地 `127.0.0.1` Mock `HttpServer` `AtomicInteger` 计数器 + `env -u ARIA_LLM_API_KEY` + 确认 `127.0.0.1:8765` 关闭；`manual_observation`：断网运行 + 查日志无 `aria.providers.cloud` 发起请求记录。 |

---

## 3. 仓库现有单测与 GameTest 实际覆盖空白清单（基线 `30363f3`）

经逐文件核对 `/home/wangziyi_google_com/G-Companion/scratch/repo/mod/src/`，现有测试数量与覆盖盲区如下：

| 测试类（路径） | 实有测试数 | 实际已覆盖范围 | 对 `G-Companion` 行为验证的**真实空白** |
|---|---:|---|---|
| `AriaWorldDataAndGuardTest` (`mod/src/test/.../game/AriaWorldDataAndGuardTest.java`) | `4` `@Test` (L14, L45, L75, L91) | `AriaWorldData` 纯内存 NBT 存取（`saveId`, `ownerToCompanion`, `ownerModes`, `bookmarks`）、`resolveDuplicates(UUID, List<UUID>)` 列表去重、`AriaCompanionMode` 字符串/动作转换、`SnapshotCapture` / `GameEventCapture` 工具函数。 | **0 次实例化 `AriaCompanionEntity`**；未测 `findOrDeduplicateCompanion()` 仅扫已加载实体导致的卸载复制漏洞；未测 `enforceDuplicateGuard()` 40-tick 窗口与 UUID 来回覆盖；未测 `GameEventCapture` 登录/登出/切维/指令钩子；未测回家（维度+坐标）导航或目标失效。 |
| `AriaBridgeServiceTest` (`mod/src/test/.../bridge/AriaBridgeServiceTest.java`) | `6` `@Test` (L174–L498) | 旧版 `LEGACY_PYTHON_HTTP` 回环桥：`RUN_COMMAND` 与讨论文本 `FOLLOW` 拦截、过期会话丢弃、取消请求、`EventCoalescer` 去重合并、后端离线时不阻塞且保留本地控制、合法 `LOOK_AT_PLAYER` + 气泡。 | 仅测旧 Python HTTP 路径，且使用伪造 `RecordingGameBridge`（仅把动作加入 `List`）；**从未调用 `GameEventCapture.LiveGameThreadBridge` 或 `AriaCompanionEntity`**。 |
| `AriaBridgeServiceNativeTest` (`mod/src/test/.../bridge/AriaBridgeServiceNativeTest.java`) | `8` `@Test` (L300–L762) | 纯 Java 路径：`JAVA_OFFLINE_TEST` 手持物品问答、离档/切档丢弃在途采集与迟到回复、取消与新消息抢占、普通游戏事件（`pickup/death/dimension_change/location_bookmark`）与直控命令在 `JAVA_OFFLINE_TEST` 下触发 `0` 次 `NativeTurnRuntimePort` 调用、`JAVA_LIVE` fail-closed、生命周期超时、`TurnEvidenceProvider` 线程隔离。 | 1) 使用伪造 `ControllableMainHandBridge` 与 `RecordingNativeRuntime`，**从未驱动真实 `AriaCompanionEntity`**；2) `applyCompanionActionOnServerThread` 恒返回 `APPLIED`，未覆盖旅伴未加载返回 `FAILED_UNAVAILABLE` 时 `AriaBridgeService.applyDirectLocalActionAsync`（L1116-1123）吞掉失败却仍回复 `"好，我跟着你。"` 的缺口；3) 未在 `JAVA_LIVE` + 无 API Key + 断网下联合验证本地移动控制与离档重进。 |
| `J1/J2/J3*BlackBoxTest` (`mod/src/test/.../qa/`) | `7 + 21 + 26` `@Test` | J1 离线手持物问答、J2 `JAVA_LIVE` 无 Key fail-closed / 401/429/500 / 断网超时 / `scenario18` 启动与普通事件 `0` 调用 / `scenario19` 本地固定命令 `0` 调用（在已配 Mock Key 条件下）、J3 模组配方与容器可见性。 | 同样使用 `MainHandOnlyGameBridge` 替身，**0 覆盖真实 `AriaCompanionEntity` 实体移动/等待/寻路/伤害/区块卸载**。 |
| `AriaItemRegistryGameTests` (`mod/src/gametest/.../AriaItemRegistryGameTests.java`) | `6` `@GameTest` (L108–L1281) | 22 模组 `2,749` 物品识别、DataComponent/Curios/36 格背包快照、`RecipeManager`、`j1PureJavaHeldItemQaEndToEnd`、`j2PureJavaCloudProviderWithLocalMockHttpEndToEnd`。 | **0 个测试生成或操作 `AriaCompanionEntity`（`aria:companion`）**；其 `GameThreadBridge` 替身对 `applyCompanionActionOnServerThread` / `summonOrCallCompanion` 均为空实现并返回 `APPLIED/true`。 |
| `J3ModpackAndVisibilityGameTests` (`mod/src/gametest/.../J3ModpackAndVisibilityGameTests.java`) | `4` `@GameTest` (L111–L566) | 实时注册表与配方审计、真实数据包热重载与移除、双箱去重/未开战利品箱/破坏箱子失效/远距未加载区块不强加载探针（L532-552）、J3 E2E Mock HTTP。 | **0 个测试涉及 `AriaCompanionEntity`**；虽有 `level.isLoaded(unloadedPos)` 范式可供旅伴卸载测试复用，但旅伴本体未做任何 GameTest。 |

**核心空白结论**：基线 `30363f3` 共有 `195` 个 JUnit 用例与 `10` 个真实 `@GameTest`，但 **`AriaCompanionEntity` 本体的自动化测试覆盖率为 `0`（0 单测 + 0 GameTest）**，且“玩家离开/重进、单人暂停、区块卸载、路径不可达、战斗/受伤/死亡后状态、回家（仅维度+坐标）”全部缺乏独立自动化验收。

---

## 4. QA 视角：基线 `30363f3` 最大可重现缺陷候选（按日常影响与复现确定性排序）

以下候选均严格基于 `30363f3` 源码核查，明确区分**已实现代码中的缺陷**与**尚未实现的功能**，且涉及文件（`AriaCompanionEntity.java`, `GameEventCapture.java`, `AriaWorldData.java`）均**不在 Session A 重叠风险名单内**：

### 候选 #1（最高优先级）：未加载区块与旅伴死亡后的重复生成、规范 UUID 覆盖及模式漂移
- **精确代码位置**：
  - `AriaCompanionEntity.java#L263-L293`（`findOrDeduplicateCompanion` 仅遍历 `server.getAllLevels()` 中 `level.getAllEntities()` 已加载实体，对未加载区块返回 `Optional.empty()`）；
  - `AriaCompanionEntity.java#L295-L331`（`summonOrRecall` 未核查 `worldData.getCompanionUuid(ownerUuid)`，当已加载列表为空时直接 `create` + `addFreshEntity` 生成第 2 名实体并覆盖 `ownerToCompanion`）；
  - `GameEventCapture.java#L821-L835`（`executeFollow` 见 `applyAction` 返回 `false` 即调用 `summonOrRecall`，在旅伴未加载或已死亡时直接刷出复制体/意外复活）；
  - `GameEventCapture.java#L435-L439`（`onPlayerChangedDimension` 在 `ownerModes == FOLLOW` 时无条件调用 `summonOrRecall`，跨维时若旅伴已卸载或已死同样触发复制或意外复活）；
  - `AriaCompanionEntity.java#L157-L170`（`readAdditionalSaveData` 仅从实体 NBT 恢复 `TAG_MODE`，区块重载时不与 `AriaWorldData.getCompanionMode(ownerUuid)` 同步，导致卸载期间下达的 `/aria stay` 在重载后被旧 NBT 覆盖回 `FOLLOW`）；
  - `GameEventCapture.java#L907,L915`（`executeStatus` 将未加载区块中的已存在旅伴误报为 `"未召唤"`）。
- **日常影响与复现性**：单存档单旅伴与状态恢复一致性是最硬约束（模块 2 §2.4、模块 3 §3.4–3.5）；可在无头 `runGameTestServer` 中 **100% 确定性复现**，直接触发 `entity_count > 1`、`canonical_uuid` 变更与 `mode` 漂移。

### 候选 #2：安全落点 `findSafePositionNear` / `isSafeStandPos` 放行危险方块、无条件回退到玩家坐标且默认挡住准星正中
- **精确代码位置**：
  - `AriaCompanionEntity.java#L411-L425`（`isSafeStandPos` 未检查 `level.isLoaded(pos)`，且仅判顶面坚固 + 无流体 + 碰撞箱为空，导致 `MAGMA_BLOCK` 地面、`FIRE`/`SOUL_FIRE`/`WITHER_ROSE`/`POWDER_SNOW` 脚部与头部格全部误判为安全）；
  - `AriaCompanionEntity.java#L381-L385`（候选列表首项 `{fwdX, fwdZ}` 固定取玩家朝向正前方 2 格，直接将旅伴放到玩家准星/视野正中，违背模块 3 §3.5“避让玩家准星……尽量避开视野正中”）；
  - `AriaCompanionEntity.java#L408`（52 个候选全失败时无条件 `return player.position()`，玩家身处岩浆/水/1×1 悬崖/鞘翅滞空时仍把旅伴硬塞进玩家位置或危险点）；
  - `AriaCompanionEntity.java#L512-L519`（`FollowOwnerGoal.tick` 距离 `>= 24` 格即调用上述不安全落点直接传送，无“无安全点则保留请求并重试”机制）。
- **日常影响与复现性**：每次 `/aria summon`、按 `J`、跨维和远距追赶都会命中；可在无头 `runGameTestServer` 构造岩浆块/火焰/细雪/1×1 高台隔离地形 **100% 确定性复现**。

### 候选 #3：闭门与不可达路径下的永久卡死与 `2.0 Hz` 重复寻路风暴
- **精确代码位置**：
  - `AriaCompanionEntity.java#L61-L91`（使用默认 `GroundPathNavigation`，未启用 `setCanOpenDoors(true)`，未注册 `OpenDoorGoal`，单扇关闭木门即完全阻断跟随）；
  - `AriaCompanionEntity.java#L501-L521`（`FollowOwnerGoal.tick` 每 `10 ticks` = `0.5 s` 固定调用 `getNavigation().moveTo(owner, speedModifier)`，无路径可达性检查、无位移停滞检测、无指数退避，距离 `4–23` 格不可达时永久卡住且持续以 `2.0 次/秒` 空转寻路）。
- **日常影响与复现性**：玩家进出带门建筑、过沟壑/围栏时高频发生；可在 `runGameTestServer` 搭设关门窄道/断桥场景 **100% 确定性复现**并直接量化 `stuck_ticks` 与 `repath_rate_hz`。

### 候选 #4：生命周期边缘缺陷与明确区分的“未实现项”
- **已实现代码的边缘缺陷（`static_code_gap`）**：
  1. `AriaBridgeService.java#L283-L291,L1116-L1123`：`applyDirectLocalActionAsync` 丢弃 `ApplyOutcome`，旅伴未加载时返回 `FAILED_UNAVAILABLE` 却仍由 `deliverLocalDirectReply` 回复 `"好，我跟着你。"`；
  2. `AriaCompanionEntity.java#L205-L208`：`tick()` 未检查 `resolveOnlineOwner() != null`，若区块在玩家离线后仍保持加载（如出生点区块/专用服），旅伴会在离线期间继续每 `40 ticks` 自动回血，违背模块 3 §3.4 离线冻结原则；
  3. `AriaCompanionClientRenderer.java#L57,L91-L95`：客户端气泡过期用 `System.currentTimeMillis()`，与服务端 `gameTime` 在单人 `ESC` 暂停期间存在时间基准不一致（`manual_observation` 需核查）。
- **明确属于基线 `unimplemented` 的项（绝不伪装为已实现回归）**：
  - 战斗目标选择与主动保护（`targetSelector` 为空，无 `ATTACK_DAMAGE` 属性）；
  - 倒地与休闲/标准救援状态机（无 `die()` 覆写与倒地态）；
  - 玩家死亡重生随行（`GameEventCapture.register` L186-201 未注册 `PlayerEvent.PlayerRespawnEvent`）；
  - 回家模式（家仅用维度 + 坐标 `dimension + x, y, z`，当前仅存 `LocationBookmark`，无 `HOME` 模式或回家导航目标）。
