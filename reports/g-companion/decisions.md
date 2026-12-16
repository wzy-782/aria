# G-Companion 决策记录与待决事项（`decisions.md`）

- **批次**：`G-Companion`（NPC 跟随、等待与战斗行为独立验证）
- **基线提交**：`30363f3fce92d64a106391eed2f660282293e095`（Minecraft `1.21.1` / NeoForge `21.1.268`，纯 Java 发行）
- **输入依据**：只读 `input/` 模块 2（初遇）、模块 3（日常）、模块 4（关系与救援）、模块 6（美术与交互）及本批次产品约束
- **范围声明**：所有已拍板与待决项均严格限定在纯 Java 本地机制内，**禁止**引入 LLM 行为决策、物资自动搬运/建造/生产、情绪拒绝、职业/技能树/剧情分支、擅自传送或强制加载区块。

---

## 一、本轮已冻结决定（Decided & Enforced）

| 决策 ID | 主题 | 冻结结论 | 依据与权衡 |
|---|---|---|---|
| **DEC-01** | 首轮唯一最小修复原型选择 | 选定 **`MOVE-LAND-01 / CMB-02`**：修复 `AriaCompanionEntity` 安全落点判定（`isSafeStandPos` 危险地形过滤 + `isInWorldBounds && isLoaded` 防强加载 + `0.6×1.8` `AABB` 碰撞检查）、`findSafePositionNearSafe` 侧翼/侧后优先避让准星正中、无安全落点拒绝回退 `player.position()`，以及 `GameEventCapture` 调用处无安全点友好本地提示。 | ① 覆盖每次 `/aria summon`、`J` 呼唤、跨维 `FOLLOW` 与 `>=24` 格追赶，横跨 `move`/`combat`/`qa` 三域；② 模块 2.3 / 3.4 / 3.5 规格 100% 确定，无未决设计冲突；③ 改动仅 2 个主文件 + 2 个新测试文件，与 Session A 变更集 **0 重叠**，不改 `mod/build.gradle`；④ 无头 `GameTest` 100% 确定性拍出基线 4 失败 / 1 通过与修后 5/5 通过证据。 |
| **DEC-02** | 为何本轮暂不把 `MOVE-UNLOAD-01 / CMB-01`（卸载/死亡克隆）或 `MOVE-DOOR-01` 纳入同一补丁 | 严守“首轮仅修影响日常最大的一个可重现缺陷，禁止推倒重写”原则，将 `MOVE-UNLOAD-01 / CMB-01` 与 `MOVE-DOOR-01` 留作已完整立档的下一轮候选。 | ① `CMB-01` 死后若仅禁召回会演变成**首版禁止的硬核永久死亡**，必须先冻结 `DOWNED` 状态机契约（见 OQ-01）；② 未加载区块召回在不强加载前提下需冻结 `generation` 仲裁或延迟回收协议（见 OQ-02）；③ `MOVE-DOOR-01` 含栅栏门定制与卡住退避试调参数（见 OQ-04）。 |
| **DEC-03** | 「家」的数据结构与寻路边界 | **冻结**：「家」仅由 **`(dimension, x, y, z)`** 构成，不引入房屋识别、分房或床位系统；不强制加载未加载区块；不擅自跨维度或无视障碍瞬移。基线 `30363f3` 仅含通用 `LocationBookmark`，独立 `HOME` 模式与回家 Goal 诚实标记为 `unimplemented`。 | 严格符合批次约束“家只用维度和坐标”“不擅自传送或强制加载”及模块 2.3 / 3.5。 |
| **DEC-04** | 普通行为本地执行与零云端调用门禁 | **冻结**：所有跟随、等待、回家、召回、寻路、安全落点、受击/战斗与生命周期恢复逻辑均在纯 Java 本地运行，`cloud_requests_max == 0`。仅在玩家主动提问时允许走云端推理；无 Key / 断网下普通问答按 `missing_api_key` 失败关闭，不得阻塞主线程或伪造回复。 | 符合批次产品约束与模块 3.8 / 6.6；已由无头 GameTest S5 与全量 JUnit 实证 `0` 出站 HTTP 请求。 |
| **DEC-05** | 共享验收矩阵 Schema 与三层证据分级 | 冻结 12 列 Schema（`case_id, domain, scenario, precondition, action_trigger, expected_result, baseline_status, verification_layer, observables, cloud_requests_max, owner, repro_ref`），`domain ∈ {move, combat, lifecycle, offline_no_key, ui_observation}`，`verification_layer ∈ {unit_test, gametest, manual_observation}`。严格禁止将静态审计、JUnit 单测或无头 GameTest 冒充实机客户端通过。 | 落地为 `output/behavior-matrix.csv`（67 条）与离线校验脚本 `output/qa/check_matrix.py`。 |
| **DEC-06** | 无头 `GameTestServer` 独立命名空间与零第三方 Mod 运行策略 | 新增 `AriaCompanionBehaviorGameTests` 使用 `@GameTestHolder("aria_companion_gametest")` + `@PrefixGameTestTemplate(false)` + `@GameTest(template = "empty")`，配合 `output/patches/companion-gametest.init.gradle` 在不改 `mod/build.gradle`、不塞二进制 `.nbt`、不依赖任何第三方 Mod JAR 的前提下独立运行纯 Vanilla + Aria GameTest。 | 经实测 NeoForge `21.1.268` `GameTestRegistry.register` 按 `GameTestHooks.getTemplateNamespace` 过滤命名空间并解析结构模板，此方案与 Session A 零构建文件冲突。 |
| **DEC-07** | `GameTestServer` 区块卸载与 `FakePlayer` 边界声明 | 明确记录两项工程边界：① `GameTestServer` 结构区块常驻加载，故区块卸载验证拆为“远距 `offset(4096,0,4096)` 非强加载探测 + 实体 `saveWithoutId` 移出/重载模拟”（无头）与“低模拟距离自然卸载”（手工实机 `QA-MO-002`/`MOVE-UNLOAD-03`）；② `FakePlayerFactory` 玩家不在 `ServerPlayerList`，因此 `FollowOwnerGoal.tick()` `>=24` 格分支（依赖 `resolveOnlineOwner()`）在本轮无头测试中属共享同一 `findSafePositionNearSafe` 守卫的源码核实，需在实机客户端补测实际行走追赶。 | 坚持工程诚实原则，绝不隐瞒测试夹具边界。 |

---

## 二、待决机制与下一轮需拍板事项（Open Questions — Deferred for Next Milestone）

以下待决项综合了 `move`（§5）、`combat`（`CQ-01`–`CQ-08`）与 `qa` 的全部审计发现，**本轮不擅自猜测实现**，供主线集成前统一拍板：

| 编号 | 领域 | 待决问题 | 基线现状 vs 规范冲突 | 推荐拍板方向 |
|---|---|---|---|---|
| **OQ-01** (`CQ-01`) | `combat` / `lifecycle` | 旅伴生命归零后如何衔接倒地/救援状态机，防止 `summonOrRecall` / `/aria follow` / 切维静默新建满血克隆？ | `30363f3` 无 `die()` 拦截与倒地态，死亡后召回即静默刷出满血新 UUID 克隆；模块 3.6/4.9 要求首版不永久死亡、进入休闲/标准倒地态且召回保留倒地与剩余时间。 | 短期先在 `AriaWorldData` 区分实体生命周期状态（避免静默覆写）；正式实现时在 `hurt()`/`die()` 拦截归零进入持久化 `DOWNED` 状态（保持同一 UUID，召回仅迁位不清倒地）。 |
| **OQ-02** (`move` #1) | `move` / `lifecycle` | 旅伴在**未加载区块**时，如何在绝不强制加载区块前提下同时满足“显式召回”与“单存档单旅伴、无双体/模式漂移”？ | `findOrDeduplicateCompanion` 仅扫已加载实体；卸载期 `/aria stay` 与区块重载 NBT 失同步；`/aria follow` 与切维会刷重复实体。 | ① 先做无争议微修：实体加载首 tick 与 `AriaWorldData.getCompanionMode` 对齐、禁止 `/aria follow` 在未加载时新建实体、`/aria status` 区分“未加载”与“未召唤”；② 显式召回未加载实体采用 `AriaWorldData` `instanceGeneration` 令牌 + 状态快照持久化，旧区块重载首 tick 见旧代号静默 `discard()`，全程 0 强加载。 |
| **OQ-03** (`CQ-02` / `move` #2) | `move` / `combat` | 显式召回（`/aria summon` / `J` 键）对 `STAY` 模式的语义：是否打断等待？ | `AriaCompanionEntity.java:311` 保持 `STAY`（传到身边仍锁原地）；模块 3.5 写“显式召回可打断等待和家务”。 | 推荐冻结为：显式召回若原为 `STAY` 则切换为 `IDLE`（或 `FOLLOW`，二选一明确写入提示文案），避免“人来了却锁死原地”的困惑。 |
| **OQ-04** (`move` #3) | `move` / `qa` | 关闭木门/木栅栏门通行与 `<24` 格不可达卡住的退避阈值与距离参数 | `30363f3` 无开门能力，每 10 ticks（`2.0 Hz`）无限重试 `moveTo`，反复重置 `PathNavigation.doStuckDetection`；模块 3.5 建议 3–5 格停靠、>8 格追赶、可开木门/栅栏门。 | 优先启用 `GroundPathNavigation.setCanOpenDoors(true)` + `OpenDoorGoal(this, true)`，并给 `FollowOwnerGoal` 增加进展检测与指数退避（如 10→20→40→80 ticks，`<=0.5 Hz`），**绝不**在 `<24` 格擅自穿墙传送；栅栏门作为单独小目标评估。 |
| **OQ-05** (`CQ-03`) | `combat` / `move` | `STAY` 模式下的坐标锚点、紧急避险半径与脱险归位规则 | `30363f3` 无 `STAY` 锚点，受击击退永久偏移且站在火/岩浆块上烧死；模块 3.5/3.8 要求等待允许避险、安全优先。 | `STAY` 持久化锚点 `(dimension, x, y, z)`；遇火/熔岩/敌怪允许 `<= 6~8` 格短距避险，威胁清除且原锚点安全后自动归位；原锚点变危险则就近安全点重定锚并本地提示。 |
| **OQ-06** (`CQ-04`) | `combat` | 基础血量基准（`40.0D` vs 玩家 `20.0D`）及离线时每 40 ticks 自动回血修复 | `AriaCompanionEntity.java:70, 205-208` 为 `40.0D` 且不检查 `resolveOnlineOwner()` 离线持续回血；模块 3.4 要求离线冻结、模块 3.6 写同基准。 | ① 离线冻结（`resolveOnlineOwner() != null` 才执行恢复）无争议，建议下轮直接合入；② `40 HP` vs `20 HP` 待引入战斗/倒地状态机时统一拍板。 |
| **OQ-07** (`CQ-05` / `CQ-06`) | `combat` | 双向误伤（玩家喷溅/滞留剧毒与凋零药水、驯服宠物、无归属爆炸）与主动保护敌我判定标准 | `hurt()` 被 `ThrownPotion.applySplash -> addEffect` 绕过；`SnapshotCapture.java:2035` 用 `instanceof Enemy` 误判未激怒末影人/僵尸猪灵/白天蜘蛛。 | ① 覆写 `addEffect` 屏蔽归属玩家来源负面效果，并屏蔽玩家驯服宠物误伤；② 后续战斗目标选择严格以 `mob instanceof Mob m && m.getTarget() == owner`（辅以 `NeutralMob` 激怒目标）为准，禁止仅靠 `instanceof Enemy` 攻击中立生物。 |
| **OQ-08** (`CQ-07` / `move` #5) | `lifecycle` / `move` | 玩家死亡重生（`PlayerRespawnEvent`）时 `STAY` 旅伴是否随行，以及高速离地（鞘翅/船）滞后恢复策略 | `30363f3` 未监听 `PlayerRespawnEvent`；`FollowOwnerGoal` 要求 `owner.onGround()` 导致飞行/乘船超 `FOLLOW_RANGE=32` 断链。 | `FOLLOW`（及可选 `IDLE`）存活旅伴监听 `PlayerRespawnEvent` 保留血量随行至重生点安全格；`STAY` 留守家坐标是否随行需明确二选一；高速离地绝不在空中/水上强传，待玩家着陆安全且旅伴已加载时收拢。 |
| **OQ-09** (`CQ-08` / `move` #4) | `move` / `combat` | 「回家」指令与标准模式休养在目标维度不同或家区块未加载时的行为，以及 `ActionAllowlist` 否定句误命中 | 家坐标跨维/未加载不可强加载；`ActionAllowlist.java:15,20` 未锚定正则可能误命中“不要立刻跟我来”；`AriaBridgeService.applyDirectLocalActionAsync` 丢弃 `FAILED_UNAVAILABLE` 仍弹成功气泡。 | ① 跨维/未加载回家不强加载、原地安全等待并本地提示（标准休养仅持久化剩余有效游玩时长）；② 下轮同步补齐 `ActionAllowlist` 否定词前置拦截与 `FAILED_UNAVAILABLE` 真实反馈。 |

---

## 三、Session A 并发重叠核查结论

以只读方式核查 `/home/wangziyi_google_com/aria` 相对 `30363f3fce92d64a106391eed2f660282293e095` 的并发变更集（2026-12-16 10:04 初查 93 个文件，10:10 终审快照因并发任务推进增至 238 个文件，含 `McRegistrationHooks.java`、`RuntimeRegistryAndRecipeCapture.java`、`J3ModpackAndVisibilityGameTests.java` 等）：
- 本轮补丁 `output/patches/0001-companion-safe-landing-and-gametests.patch` 仅涉及 `AriaCompanionEntity.java`、`GameEventCapture.java`、`AriaCompanionSafeLandingUnitTest.java`、`AriaCompanionBehaviorGameTests.java` 共 **4 个文件**，与 Session A **重叠数为 0**。
- 未来若在主线集成时需将 `aria_companion_gametest` 纳入默认 `runGameTestServer` 配置，需协调 `mod/build.gradle`（避免并发修改共享构建文件）。
