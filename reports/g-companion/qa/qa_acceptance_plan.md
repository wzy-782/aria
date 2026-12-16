# G-Companion 独立 QA 验收方案与观测手册（`qa_acceptance_plan.md`）

- **角色与写范围**：独立 QA（`qa`），独占路径 `/home/wangziyi_google_com/G-Companion/output/qa/`
- **核对基线**：隔离仓库 `/home/wangziyi_google_com/G-Companion/scratch/repo` @ `30363f3fce92d64a106391eed2f660282293e095`
- **关联产物**：
  - 完整独立验收矩阵：[qa_matrix.csv](../qa/qa_matrix.csv)（19 条用例：5 `unit_test` + 10 `gametest` + 4 `manual_observation`）
  - 最小样例（已按 Q-FIX-1 / Q-FIX-2 收口）：[SAMPLE_qa_matrix.csv](../qa/SAMPLE_qa_matrix.csv)、[SAMPLE_qa_notes.md](../qa/SAMPLE_qa_notes.md)
  - 离线矩阵校验脚本：[check_matrix.py](../qa/check_matrix.py)
- **硬边界声明**：
  1. 纯 Java 21 + NeoForge `1.21.1`（`21.1.268`），运行期零 Python / Node / 外部守护进程依赖；
  2. 普通旅伴行为（跟随、等待、回家、切维、召回、避险/战斗、离档重进、暂停、区块卸载、断网/无 Key 本地控制）云端请求硬上限 **`cloud_requests_max = 0`**；
  3. 不引入 LLM 移动/战斗决策、物资/仓储交互、情绪拒绝、职业、技能树或剧情分支；「家」**仅使用维度与坐标**（`dimension + x, y, z`），不引入房屋或床位识别；不擅自传送进危险区、不强制加载未加载区块；
  4. **证据分级诚实原则**：本文件基于基线 `30363f3` 静态源码核查编制，**绝不**将单测、Mock 或静态分析宣称为实机通过；`MOVE-LAND-01 / CMB-02`（对应 `QA-GT-002` / `QA-UT-004`）的实测 `observed_fail` / `observed_pass` 运行态将由 `coordinator` 汇总唯一修复作者 `fixer` 的真实执行日志后统一刷新至总表 `output/behavior-matrix.csv`。

---

## 1. 三层验证边界与证据分级体系

### 1.1 三层验证能力与禁止越界声明

| 验证层 (`verification_layer`) | 执行载体与隔离环境 | **能独立证明的内容** | **严禁宣称证明的内容** | 合法 `baseline_status` |
|---|---|---|---|---|
| `unit_test` | Gradle JUnit 5（JDK 21 `JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21`，`env -u ARIA_LLM_API_KEY`，本地 `127.0.0.1` Mock HTTP 与 `GameThreadBridge` 替身） | `AriaWorldData` NBT 存取与 UUID/模式仲裁、`ActionAllowlist` 讨论文本与非法指令拦截、`AriaBridgeService` + `CloudConfigManager` + `OpenAiCompatibleCloudProvider` 在断网/无 Key/离档/切档下的非阻塞与 `0` 云端请求、安全落点纯偏移排序与 `Optional.empty()` 返回契约 | 真实 MC 物理碰撞、方块状态、A* 寻路器、区块加载/卸载、跨维实体迁移、`GoalSelector` 调度、客户端 GUI/暂停/渲染 | `observed_pass`, `observed_fail`, `static_code_gap`, `unimplemented` |
| `gametest` | 无头 NeoForge `1.21.1` `GameTestServer`（`./gradlew runGameTestServer --no-daemon`，`Dist.DEDICATED_SERVER`，纯 Vanilla + Aria 隔离运行） | 真实 `ServerLevel` 下 `AriaCompanionEntity`（`aria:companion`）实体注册/属性、真实 `BlockState`（岩浆块/火/灵魂火/营火/凋零玫瑰/细雪/关闭木门/楼梯/水域/悬空半砖）与碰撞箱、`FollowOwnerGoal` 导航与卡住/重寻路计数、远距未加载坐标 `level.isLoaded()` 非强加载防护、NBT 移出重载模拟卸载、`hurt()` 与药水间接伤、无头实装环境 `0` 云端请求 | 单人集成服务器 `ESC` 暂停冻结（`PauseScreen`）、`GameTestServer` 结构常驻区块的**原地自然距离卸载**、OpenGL 实体与头顶气泡渲染、第一人称准星遮挡观感、中文输入法 IME 与桌面保存退出重进流程 | `observed_pass`, `observed_fail`, `static_code_gap`, `unimplemented` |
| `manual_observation` | 真实交互式 NeoForge `1.21.1` 桌面客户端（独立单人测试存档，断网且不配置 API Key） | 单人 `ESC` 暂停 30s 期间服务端 tick 冻结与客户端壁钟计时一致性、真实视距/模拟距离外的**自然区块卸载与重载**、疾跑/乘船/鞘翅/传送高速移动实机观感、第一人称视野准星遮挡与模型/气泡渲染、中文 IME + `K`/`J` 键交互与真实保存退出重进 | 不可替代自动化回归门禁；在无 GUI 的 Linux 环境中必须保持 `manual_unverified`，严禁用单测或 GameTest 将其标绿 | `manual_unverified`（无 GUI 时强制）；仅真实桌面实机核查后可更新为 `observed_pass` / `observed_fail` |

### 1.2 区块卸载验证的工程边界声明（Q-FIX-2 收口）
NeoForge `GameTestServer` 会维持测试结构所在区块及出生点区块常驻加载，**无法在结构原点靠原地等待自然触发区块卸载**。因此 QA 将“区块卸载”严格拆分为两层互补验证，避免修复作者或复现者在 GameTest 中踩坑：
1. **无头 `gametest` 确定性验证（`QA-GT-001`、`QA-GT-002`）**：
   - **非强加载探测**：沿用 `J3ModpackAndVisibilityGameTests.java#L532-L537` 已验证范式，对远距未加载坐标 `abs.offset(4096, 0, 4096)` 执行 `isSafeStandPos` / 探测，前后均断言 `!level.isLoaded(farPos)`（确保零同步强加载）；
   - **卸载/重载生命周期模拟**：对已绑定 `owner` 且记录在 `AriaWorldData.ownerToCompanion` 的旅伴调用 `saveWithoutId(CompoundTag)` 序列化后移出内存（保留 `AriaWorldData` 规范 UUID），在“已登记但内存不可见”状态下触发 `applyAction(STAY)`、`summonOrRecall`、`/aria follow` 或切维，再用原 NBT 重建实体加入世界并推进 `>=40 ticks`，验证不克隆、不覆写规范 UUID、且模式与 `AriaWorldData` 同步。
2. **实机 `manual_observation` 自然卸载联验（`QA-MO-002`）**：
   - 在真实单人客户端中将模拟距离设为 `8` 区块，旅伴留守 `STAY`，玩家移动 `>200` 格待区块自然卸载后再返回自然重载，核对 `/aria status` 显示、非强加载、单实体唯一性与状态恢复。

---

## 2. 七大核心 QA 验证场景与基线源码核查要点

| 场景类别 | 对应 Matrix 用例 | 基线 `30363f3` 真实代码入口与已核查缺口 | 硬通过标准 |
|---|---|---|---|
| **1. 玩家离开世界** | `QA-UT-001`, `QA-UT-002`, `QA-GT-005`, `QA-MO-001` | `GameEventCapture.onPlayerLoggedOut`（`L386-408`）与 `onServerStopping`（`L211-252`）清理会话并调 `AriaBridgeService.onSessionEnded()`（`L215-224`），在途请求被取消且 `0` 云端调用；**缺口**：`AriaCompanionEntity.tick()`（`L205-208`）未判断 `resolveOnlineOwner() != null`，若区块在玩家登出后仍加载（如出生点/专用服），旅伴会继续每 `40 ticks` 自动回血，违背模块 3 §3.4 离线冻结原则。 | 离档/登出立即取消在途请求；离线期间不位移、不自动回血、不掉血、不推理；`cloud_requests == 0`。 |
| **2. 玩家重新进入与切档** | `QA-UT-001`, `QA-UT-002`, `QA-GT-005`, `QA-MO-001` | `onPlayerLoggedIn`（`GameEventCapture.java#L354-384`）在 `existing.isEmpty() && worldData.getCompanionUuid().isEmpty()` 时才首次召唤（避免登录瞬间克隆），并在 `existing.isPresent()` 时同步 `ownerModes`；**缺口**：若登录时旅伴位于未加载区块，`onPlayerLoggedIn` 跳过同步，随后加载实体时 `readAdditionalSaveData`（`AriaCompanionEntity.java#L157-170`）不会向 `AriaWorldData` 对齐模式。 | 重进后全存档 `entity_count == 1`、UUID/模式/血量完全一致；跨档 `A -> null -> B` 零迟到回复/动作串档；`cloud_requests == 0`。 |
| **3. 游戏暂停** | `QA-MO-001`（主责），`QA-GT-005`（服务端时间基线对照） | `AriaDialogueScreen.isPauseScreen()`（`L186-189`）与 `AriaSettingsScreen.isPauseScreen()`（`L217-219`）均返回 `false`（对话/设置不暂停世界）；单人 `ESC` 暂停冻结集成服务器 `gameTime` / `tickCount`（`bubbleClearAtGameTime` L127、`lookAtOwnerUntilTick` L131、`tickCount % 40` L205 随服务端冻结）；**风险点**：`AriaCompanionClientRenderer.clientBubbleExpiresAtMs`（`L57, L91`）使用壁钟 `System.currentTimeMillis()`，长暂停后客户端缓存先于服务端 `DATA_BUBBLE_TEXT` 过期。 | `ESC` 暂停 30s 内 `pos_delta == 0`、`hp_delta == 0`、`tick_advance == 0`；恢复后气泡/动画/寻路无异常；对话面板开关不卡顿且不暂停世界；`cloud_requests == 0`。 |
| **4. 区块卸载与重载** | `QA-GT-001`, `QA-GT-002`, `QA-GT-006`, `QA-MO-002` | `findOrDeduplicateCompanion`（`AriaCompanionEntity.java#L263-293`）仅扫已加载实体；`summonOrRecall`（`L295-331`）与 `executeFollow`（`GameEventCapture.java#L827-830`）未检 `worldData.getCompanionUuid` 即新建克隆并覆写 UUID；`isSafeStandPos`（`L414-416`）调 `getBlockState` 前缺 `isLoaded` 检查；`executeStatus`（`L907, L915`）将未加载旅伴误报为 `"未召唤"`；`readAdditionalSaveData` 不对齐 `AriaWorldData.ownerModes`。 | 绝不强加载未加载区块（`chunk_force_loaded == false`）；不因卸载刷出第 2 名实体或覆写规范 UUID；重载后模式与 `AriaWorldData` 一致；`cloud_requests == 0`。 |
| **5. 路径不可达与地形障碍** | `QA-UT-004`, `QA-UT-005`, `QA-GT-002`, `QA-GT-003`, `QA-GT-004`, `QA-MO-003` | 默认 `GroundPathNavigation`（`AriaCompanionEntity.java#L61-91`）未启 `setCanOpenDoors(true)` 且无 `OpenDoorGoal`（`FloatGoal` 已在构造期启用 `setCanFloat(true)`，但水域高惩罚 + `FollowOwnerGoal` 要求 `owner.onGround()` 且受 `FOLLOW_RANGE=32.0D` 限制，宽水/高速离地易断链）；`FollowOwnerGoal.tick()`（`L501-521`）每 `10 ticks` 无条件调用 `moveTo`（`2.0 Hz`），无卡住检测与退避；`>=24` 格传送与 `summonOrRecall` 均走存在危险方块放行、准星正中优先 `{fwdX, fwdZ}` 及无条件回退 `player.position()` 的 `findSafePositionNear`（`L375-425`）；回家模式（仅维度+坐标）为 `unimplemented`。 | 不拆/放方块；不可达时退避降频（`repath_rate_hz <= 0.5`）而非无限顶墙空转；危险地形不落险、无安全点不盲目回退 `player.position()`；开阔地避让准星正中；可达台阶/水域无穿墙卡死；`cloud_requests == 0`。 |
| **6. 断网与无 API Key** | `QA-UT-001`, `QA-UT-003`, `QA-GT-009`, `QA-MO-004` | 默认 `JAVA_LIVE`（`AriaConfig.java#L18`）启动无网络探测，`OpenAiCompatibleCloudProvider.generateReply`（`L247-249`）缺 Key 直接 `MISSING_CREDENTIALS`（`missing_api_key`）fail-closed，`AriaBridgeService` 本地直控（`L280-291, L337-353`）零云端请求；**缺口**：① `applyDirectLocalActionAsync`（`L1116-1123`）丢弃 `ApplyOutcome`，当实体未加载返回 `FAILED_UNAVAILABLE` 时仍回复 `"好，我跟着你。"`；② 现有 `J2CloudIntegrationBlackBoxTest` 未结合真实 `AriaCompanionEntity` 验证断网无 Key 全链路。 | 端口 `8765` 关闭、无 Python/Node、断网且无 API Key 条件下，全部本地指令/移动/召回/等待正常执行、`caller_block_ms < 250`、普通问答 fail-closed 无伪造回复、全程 `cloud_requests == 0`。 |
| **7. 战斗/受击/死亡后状态边界** | `QA-GT-007`, `QA-GT-008`, `QA-GT-010` | **缺陷（`static_code_gap`）**：① 旅伴死亡后 `onLivingDeath`（`GameEventCapture.java#L475-478`）忽略非玩家实体，`summonOrRecall`/`executeFollow`/切维静默生成满血新 UUID 克隆；② 玩家喷溅剧毒/凋零药水经 `ThrownPotion.applySplash` 绕过 `hurt()`；③ `STAY` 无锚点受击漂移且召回保 `STAY`；**未实现（`unimplemented`）**：`targetSelector`、主动保护、战后恢复、倒地救援、`PlayerRespawnEvent`。 | 严格区分 `static_code_gap` 与 `unimplemented`；死后不得静默克隆覆写 UUID；双向禁止误伤；`cloud_requests == 0`。 |

---

## 3. 五类可量化观测指标与采集规范

### 3.1 指标定义、阈值与基线读数

| 指标类 | 指标字段（对应 Matrix `observables`） | 数学定义与单位 | 验收门槛 | 基线 `30363f3` 静态预期 |
|---|---|---|---|---|
| **1. 卡住时长** | `stuck_ticks` (`ticks`)<br>`stuck_seconds` (`s = ticks / 20.0`) | 在 `mode == FOLLOW` 且 `distanceTo(owner) > startDistance` 期间，连续满足水平位移 `hypot(x_t - x_{t-1}, z_t - z_{t-1}) < 0.15` 格的连续 tick 段长度（取最大连续段与累计停滞比）。 | 可达地形（窄门/楼梯/水域）：`stuck_ticks <= 60` (`<= 3.0 s`)；不可达地形：须在限定窗口进入退避/停滞提示，而非持续撞墙。 | 关闭木门与 6–23 格断路下 `stuck_ticks` 随测试时长线性增长直至超时（永久卡住）。 |
| **2. 重复寻路频率** | `repath_rate_hz` (`次/秒`)<br>`repath_count_100t` (`次/100 ticks`) | 统计窗 `T`（`>= 100 ticks`）内触发 `navigation.moveTo(...)` 或 `navigation.getPath()` 路径实例刷新次数 `N`：`repath_rate_hz = N / (T / 20.0)`。 | 不可达路径进入退避后 `repath_rate_hz <= 0.5 Hz`（`<= 2.5 次/100 ticks`），无高频空转。 | `FollowOwnerGoal.tick()`（`L510, L520`）固定每 `10 ticks` 重算，不可达时恒定 `2.0 Hz`（`10 次/100 ticks`）。 |
| **3. 位置异常** | `hazard_landing_count` (`次`)<br>`inside_solid_collision_ticks` (`ticks`)<br>`crosshair_yaw_offset_deg` (`度`)<br>`cross_dim_coord_mismatch` (`次`)<br>`chunk_force_loaded` (`布尔`) | 1) 落点 `below/feet/head` 命中危险块（`LAVA`, `MAGMA_BLOCK`, `FIRE`, `SOUL_FIRE`, `CAMPFIRE`, `SOUL_CAMPFIRE`, `WITHER_ROSE`, `POWDER_SNOW`, `CACTUS`, `SWEET_BERRY_BUSH`, `NETHER_PORTAL`, `POINTED_DRIPSTONE`）或悬空虚空的次数；<br>2) `!level.noCollision(companion)` 的 tick 数；<br>3) 落点向量 `(pos - playerPos)_XZ` 与 `player.getLookAngle()_XZ` 的水平夹角 `arccos(dot / (|a||b|))`；<br>4) 切维后维度不匹配或坐标未在目标维安全化次数；<br>5) 探测未加载坐标前后 `level.isLoaded(pos)` 由 `false -> true`。 | `hazard_landing_count == 0`；<br>`inside_solid_collision_ticks == 0`；<br>开阔平地 `crosshair_yaw_offset_deg > 20°`；<br>`cross_dim_coord_mismatch == 0`；<br>`chunk_force_loaded == false`。 | `isSafeStandPos` 对岩浆块/火/细雪/凋零玫瑰误返 `true`；`offsets[0] = {fwdX, fwdZ}` 致 `crosshair_yaw_offset_deg ≈ 0°`；`L408` 无条件回退 `player.position()`；缺 `isLoaded` 检查。 |
| **4. 状态恢复一致性** | `entity_count_all_levels` (`个`)<br>`canonical_uuid_equal_U0` (`布尔`)<br>`mode_matches_worlddata` (`布尔`)<br>`health_delta` (`HP`)<br>`dup_coexist_ticks` (`ticks`) | 在离档/重进、暂停/恢复、卸载/重载、切维前后检查：<br>- 全 `server.getAllLevels()` 归属该 owner 的存活实体数；<br>- 实体 `getUUID()` 是否等于 `AriaWorldData.getCompanionUuid(owner)` 及初始 `U0`；<br>- 实体 `getCompanionMode()` 是否等于 `AriaWorldData.getCompanionMode(owner)`；<br>- 冻结窗口内 `hp_after - hp_before`；<br>- 任意 tick 出现 `entity_count > 1` 的持续 tick 数。 | `entity_count_all_levels == 1`；<br>`canonical_uuid_equal_U0 == true`；<br>`mode_matches_worlddata == true`；<br>`health_delta == 0.0`（冻结窗）；<br>`dup_coexist_ticks == 0`。 | 未加载/死后召回与 `/aria follow` 产生双实体并覆写 UUID；`enforceDuplicateGuard` 需等最多 `40 ticks`；NBT 重载不对齐 `ownerModes`；离线加载块继续每 `40 ticks` 回 `1.0 HP`。 |
| **5. 云端请求次数** | `cloud_requests_count` (`次`) | 整个场景窗口内通过 `OpenAiCompatibleCloudProvider`、`AriaHttpClient`、`JavaTurnRuntime` 或本地 Mock HTTP 捕获的出站推理请求总数。 | **硬门禁：`cloud_requests_count == 0`**（`cloud_requests_max = 0`）。 | 纯 Java 下实体/本地控制不引用 HTTP 客户端，预期为 `0`；但缺少结合真实 `AriaCompanionEntity` 的自动化验证。 |

### 3.2 分层采集实现钩子
- **`unit_test` 采集**：通过 `AtomicInteger` 挂载至本地 `127.0.0.1` Mock `HttpServer` / `RecordingNativeRuntime` 统计 `cloud_requests_count`；通过 `System.nanoTime()` 记录 `caller_block_ms`；直接断言 `AriaWorldData` NBT 往返字段与候选偏移水平夹角。
- **`gametest` 采集**：在 `GameTestHelper` 中通过每 tick 采样器（`helper.onEachTick(...)` 或连续 `runAtTickTime`）记录 `Vec3` 序列、`navigation.getPath()` 变更计数、`level.noCollision(companion)`、`companion.getHealth()`、`server.getAllLevels()` 存活旅伴列表、`level.isLoaded(farPos)` 以及本地 Mock HTTP `AtomicInteger` 计数。
- **`manual_observation` 采集**：使用 `F3` 调试屏记录坐标 `(X, Y, Z)`、面向角 `Facing` 与区块实体计数 `E:`；使用 `/aria status` 查实体/模式/后端状态；用系统秒表计时 `30 s` 暂停与离线窗口；检索客户端 `logs/latest.log` 确认无 `aria.providers.cloud` 出站请求或未捕获异常。

---

## 4. 仓库现有测试实际覆盖空白总表（基线 `30363f3`）

经逐文件核对 `/home/wangziyi_google_com/G-Companion/scratch/repo/mod/src/`：

| 测试文件（全路径简写） | 实有测试数 | 实际验证对象 | 针对 `G-Companion` 的覆盖空白 |
|---|---:|---|---|
| `src/test/.../game/AriaWorldDataAndGuardTest.java` | `4` `@Test` | `AriaWorldData` 纯内存 NBT 存取、`resolveDuplicates` 列表去重、`AriaCompanionMode` 转换、`SnapshotCapture`/`GameEventCapture` 静态 helper | **0 实例化 `AriaCompanionEntity`**；未测未加载区块下规范 UUID 保护、未测 `enforceDuplicateGuard`、未测 `GameEventCapture` 登录/登出/切维/指令钩子、未测家坐标（维度+坐标）。 |
| `src/test/.../bridge/AriaBridgeServiceTest.java` | `6` `@Test` | 旧版 `LEGACY_PYTHON_HTTP` 桥：`ActionAllowlist` 拦截、过期会话丢弃、取消、`EventCoalescer`、旧后端离线本地控制 | 仅覆盖旧 Python HTTP 桥 + 伪造 `RecordingGameBridge`，未调用 `LiveGameThreadBridge` 或真实旅伴实体。 |
| `src/test/.../bridge/AriaBridgeServiceNativeTest.java` | `8` `@Test` | 纯 Java 桥：`JAVA_OFFLINE_TEST` 手持物问答、离档/切档清理、取消/抢占、`JAVA_OFFLINE_TEST` 普通事件与直控 `0` runtime 调用、`JAVA_LIVE` fail-closed、生命周期超时、`TurnEvidenceProvider` | 使用伪造 `ControllableMainHandBridge`（`applyCompanionActionOnServerThread` 恒返 `APPLIED`），未暴露 `applyDirectLocalActionAsync`（L1116-1123）吞掉 `FAILED_UNAVAILABLE` 却误报跟随成功的问题；未在 `JAVA_LIVE` + 无 Key + 断网组合下测旅伴控制。 |
| `src/test/.../qa/J1NativeJavaBlackBoxTest.java` 等（J1/J2/J3） | `7 + 21 + 26` `@Test` | J1 离线问答、J2 `JAVA_LIVE` 云端错误分类/零重试/无 Key fail-closed/事件与固定命令 `0` HTTP（已配 Mock Key）、J3 模组配方与容器可见性 | 全部基于 `MainHandOnlyGameBridge` 替身，**0 覆盖真实 `AriaCompanionEntity`**。 |
| `src/gametest/.../AriaItemRegistryGameTests.java` | `6` `@GameTest` | 22 模组 `2,749` 物品、DataComponent/Curios/36 格背包快照、`RecipeManager`、J1/J2 手持物问答 E2E | **0 个测试生成或操作 `aria:companion`**；其内部 `GameThreadBridge` 对旅伴动作均为 no-op。 |
| `src/gametest/.../J3ModpackAndVisibilityGameTests.java` | `4` `@GameTest` | 实时注册表/配方、数据包热重载移除、双箱去重/未开战利品箱/断箱失效/远距未加载区块探针（L532-552）、J3 E2E | **0 个测试涉及 `AriaCompanionEntity`**（仅其 L532-552 远距 `level.isLoaded` 探测范式可供旅伴卸载测试复用）。 |
| **全仓汇总** | **`195` `@Test` + `10` `@GameTest`** | 物品/配方/容器/云端配置/对话状态机 | **`AriaCompanionEntity` 自动化覆盖为 `0`（0 单测 + 0 GameTest）**。 |

---

## 5. 无 GUI 环境无头复现与实机手工核查步骤

### 5.1 无 GUI Linux 环境可执行命令（只读/隔离执行）

> **注意**：`qa` 在本任务中不修改 `scratch/repo`；以下命令供 `fixer` / `coordinator` 在隔离仓库 `/home/wangziyi_google_com/G-Companion/scratch/repo` 中复现（**零写入 `/home/wangziyi_google_com/aria`**，仅只读引用其 JDK 21 工具链，且始终 `env -u ARIA_LLM_API_KEY`）：

```bash
# 1. 离线校验行为矩阵 CSV Schema、枚举、引号、cloud_requests_max==0、证据分级及源码路径/行号（纯 Python 标准库，0 外部依赖）
python3 /home/wangziyi_google_com/G-Companion/output/qa/check_matrix.py \
  --repo-root /home/wangziyi_google_com/G-Companion/scratch/repo \
  /home/wangziyi_google_com/G-Companion/output/qa/SAMPLE_qa_matrix.csv \
  /home/wangziyi_google_com/G-Companion/output/qa/qa_matrix.csv

# 2. L1/L2 纯 Java 21 JUnit 5 全量测试（0 Python/Node，0 云端 Key，端口 8765 关闭）
cd /home/wangziyi_google_com/G-Companion/scratch/repo/mod && \
  env -u ARIA_LLM_API_KEY \
  JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 \
  PATH="/home/wangziyi_google_com/aria/.tools/jdk-21/bin:$PATH" \
  ./gradlew --no-daemon verifyJavaToolchain test --rerun-tasks

# 3. L3 无头 NeoForge 1.21.1 旅伴专属 GameTestServer（使用自包含交付目录中的独立 init script，纯 Vanilla + Aria 零第三方 Mod，不改 build.gradle）
cd /home/wangziyi_google_com/G-Companion/scratch/repo/mod && \
  env -u ARIA_LLM_API_KEY \
  JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 \
  PATH="/home/wangziyi_google_com/aria/.tools/jdk-21/bin:$PATH" \
  ./gradlew --no-daemon --init-script /home/wangziyi_google_com/G-Companion/output/patches/companion-gametest.init.gradle runGameTestServer
```

### 5.2 真实桌面客户端手工核查清单（仅在具备 GUI 时执行，完成前一律标 `manual_unverified`）

- [ ] **前置准备**：构建纯净 JAR 并放入隔离测试客户端实例；**断开外网**、确保未设置 `ARIA_LLM_API_KEY` 且 `AriaSettingsScreen` 未填 API Key；新建全新隔离单人超平坦/生存测试存档（不触碰日常存档）；执行 `/aria status` 核对 `实体:在场`、`后端:DEGRADED`。
- [ ] **`QA-MO-001` 单人 `ESC` 暂停、非暂停面板与退档重进**：
  1. 设 `FOLLOW` 并令旅伴受损至 `<40 HP`（例如 `28/40`），打开 `F3` 记录坐标与实体数；
  2. 按 `ESC` 停留在游戏暂停菜单满 `30 s` 后恢复：核对旅伴未移动、未自动回血（`hp_delta == 0`）、未掉血；若暂停前刚触发头顶气泡，记录恢复后气泡显示是否异常（检查壁钟与 `gameTime` 偏差）；
  3. 按 `K` 打开 `AriaDialogueScreen`：确认世界未暂停（旅伴/环境继续活动），按 `Esc` 关闭无卡顿；
  4. 在平地与岩浆块/火对照区按 `J` 呼唤：核对旅伴不落入危险块，开阔平地不直接挡在第一人称准星正中；
  5. 点击“保存并退出至标题界面”，等待 `30 s` 后重进同一存档：核对世界内仅 `1` 名旅伴，UUID/模式/血量一致，日志无任何出站 HTTP 请求。
- [ ] **`QA-MO-002` 长距自然区块卸载与重载**：
  1. 调模拟距离为 `8` 区块，令旅伴在出生点执行 `/aria stay`，记录坐标与受损血量；
  2. 向单方向跑出 `>200` 格确认原区块卸载，运行 `/aria status` 记录显示文本；分别验证直接返回自然重载与远距指令后返回重载，确认全存档仅 `1` 名旅伴、无双人并存、无模式漂移、不强加载区块。
- [ ] **`QA-MO-003` 高速移动实机观感**：
  1. `FOLLOW` 模式下依次疾跑 `60` 格、乘船过 `40` 格宽水域、鞘翅滑翔落地与悬空、长距传送至安全台与 `1×1` 悬空危险柱；
  2. 核对无穿墙嵌块、无空中/危险点强行叠落到玩家位置、汇合不挡准星。
- [ ] **`QA-MO-004` 断网无 Key 客户端交互与中文 IME**：
  1. 按 `K` 打开私聊面板，依次点击“跟我来”/“在这里等我”按钮并用中文 IME 输入提交，核对即时响应且私聊不泄漏到公屏聊天栏；
  2. 输入普通问题 `这个有什么用？`，核对显示清晰中文缺 Key 提示且无伪造回复；
  3. 检查 `logs/latest.log`，确认全程出站云端请求数为 `0`。
