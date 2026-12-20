# Wave 3B Track 4 Handoff — 在场判定、钉选接线、前向视锥、环境观察与行为联动（Targeted Follow-Up）

## 1. 基线、合并状态与分工

- **目标仓库**: `https://github.com/wzy-782/aria`
- **工作分支**: `b-perception/ambient-events-and-cone`
- **初始分叉基线**: `origin/main` @ `7ccfbb189a678ed0b3155d4e46147cb7c31f8b84`（含 PR #26–#37）
- **本轮延续基线**: `103c8d9875c917ea444b6775a1a1c7cd9d593226`
- **已合入最新 `origin/main`**: `736c4ee20c59e692d6ab333180220095e5762883`（两次干净 `--no-ff` 合并，分别纳入 PR #38 `9792c7d`、Team A PR #39 `bb2078e` 与 Team E PR #40 `736c4ee`；0 冲突，无 rebase/force-push）
- **本轮内部成员与职责（严格文件独占，无递归分派）**:
  - `coordinator`: 契约冻结、`GameThreadBridge`/`AriaBridgeService`/`GameEventCapture` 集成接线、`origin/main` 合并、全量 JUnit + 两轮全新空档 `runGameTestServer` 复验、JAR 审计、`HANDOFF.md` 更新与分支推送。
  - `game-core-dev`: 独占 `CompanionPresencePolicy`、`NearbyConeEntityCapture`、`AmbientObservationTracker`（`#2`/`#3`/`#7`/`#8`）。
  - `evidence-qa-dev`: 独占 `DefaultTurnEvidenceProvider`（`#4`）及对应 JUnit 回归（`Wave3BPinnedEvidenceTest`、`Wave3BPerceptionAndAmbientGameUnitTest`、`Wave3BPresenceAndBridgeTest`）。
  - `gametest-fix-dev`: 独占 `Wave3BAmbientPresenceAndConeGameTests`（`#1` 修复冷世界 `wave3b_01` 区块就绪超时与资源泄漏）。

## 2. 本轮新增修改清单（严格限定在允许范围）

### 生产代码
- `mod/src/main/java/com/aria/companion/bridge/GameThreadBridge.java`
  - `#5`: `CompanionPresenceResult` 新增可选标准化 `dimension` 字段（保留 4 参兼容构造及无参/1 参工厂默认值 `""`）；新增 11 参 `applyCompanionCuesOnServerThread(..., String expectedDimension)` 默认转发原 10 参接口以兼容旧测试双端。
- `mod/src/main/java/com/aria/companion/bridge/AriaBridgeService.java`
  - `#5`: 记录回合 `startedDimension` 与近期环境观察 `PendingAmbientOrigin`；`dispatchAmbientReaction` 派发前先经 `checkCompanionPresenceAsync` 核对在场/角色/维度（分离/切换/跨维直接拒绝并零云端调用）；异步交付环境观察、`onMoodChanged("ambient")`、回合回复与实体提示前二次校验维度与角色；`onAmbientObservation` 与 `onMoodChanged` 在等待在场校验前捕获期望角色并校验匹配；`onMoodChanged("reply")` 在无活跃回合时直接返回不穿透；`onCompanionCharacterSwitched` 保留前一角色的已核验情绪条目，被抑制的环境情绪通过 `putIfAbsent` 保持基线不通过 `getCurrentMood()` 泄漏。
  - `#6`: `captureTurnContextForSendAsync` 为 `null` 或同步抛错时回退结果明确传 `null` 而非未验证原始 `pinnedTarget`。
  - `#9`: PR #40 合入后为 `setDialogueFocused(boolean focused)` 补上 `@Override` 并清理待合并注释；将 `buildCompanionAbsentMessage` 中的 `"请先按 J 或输入 /aria summon 呼唤 "` 改为 `"请先按召唤按键或输入 /aria summon 呼唤 "`；`java_local_planning` / `local_command` 的中性连接状态分支加 `"ok".equalsIgnoreCase(reply.status)` 守卫。
- `mod/src/main/java/com/aria/companion/game/CompanionPresencePolicy.java`
  - `#8`: 新增 `ResolvedPresence` 与 `evaluateWithCompanion`，单次实体查找同步产出在场结论与同维已加载同伴；`findOwnedCompanionEntity` 在存在规范 `canonicalUuid` 时先尝试 O(1) `ServerLevel.getEntity(canonicalUuid)`（异常安全兼容测试双端），命中存活实体时跳过全图 `getAllEntities()` 扫描。
- `mod/src/main/java/com/aria/companion/game/NearbyConeEntityCapture.java`
  - `#8`: 先轻量收集并按 `distanceSqr`、`entityId` 排序前向视锥候选，再逐个校验 `hasClearLineOfSight` 与采集快照，集满 `MAX_ENTITIES`（5）即停止。
- `mod/src/main/java/com/aria/companion/game/AmbientObservationTracker.java`
  - `#2`: `onEntityEngaged`/`onEntityEngagedTracked` 永不置位战斗状态；`recordCombatEngaged` 拒绝非生物、被排除实体及非威胁实体，仅置位 `inCombat`；`onCompanionCombatState`/`Tracked` 仅在真实 `companionWasBusyInCombat && !nowBusy` 跳变时产出 `combat_aftermath`；`isThreateningEntity` 校验存活与攻击/敌对状态；新增 `clearCombatState`。
  - `#3`: 新增 `TrackedAmbientRequest` 与 `*Tracked` 重载及 `rollbackSkippedEmit`，在保留短期 `minEmitIntervalMs` 防连发冷却的前提下，回滚 `skipped_*` 完成时的每小时计数槽位与新写入去重/已见记录。
  - `#7`: 新增会话级有界 LRU `seenOnceKeys`（上限 `MAX_SEEN_ONCE_KEYS_PER_PLAYER = 1024`，随 `clearPlayer`/`clearAll` 清空并在 `skipped_*` 时回滚），用于陌生模组方块（`block|<id>`）与非威胁陌生模组生物（`entity_passive|<id>`），避免 3 分钟后重复播报「发现未见过的模组方块」；群系/维度切换、威胁生物遭遇与战后收尾保留冷却去重。
  - `#8`: `onBlockBreakOrInteract`/`Tracked` 对 `minecraft` 与 `aria` 命名空间方块在光线检测与方块实体读取前直接短路。
- `mod/src/main/java/com/aria/companion/game/GameEventCapture.java`
  - `#2`: `onEntityInteract` 强制 `target instanceof LivingEntity`；`onLivingDamagePre`、`onLivingChangeTarget` 与 `maybeDispatchCombatAftermathOnKill` 均经 `resolvePresentCompanionForAmbient` 与威胁判定守门（`onLivingChangeTarget` 在同伴非忙战时不武装 `onCompanionCombatState`，被动动物击杀 0 `combat_aftermath`）；切维、重生及离场/静音/未开启 `JAVA_LIVE` 时清空 `inCombat` 状态。
  - `#3`: `submitAmbientTrackedIfPresent` 在 `dispatchAmbientReaction` 以 `skipped_*` 状态完成时调用 `ambientTracker.rollbackSkippedEmit`。
  - `#5`/`#6`/`#8`/`#9`: `LiveGameThreadBridge` 在 `CompanionPresenceResult` 中填充玩家当前维度并在 `applyCompanionCuesOnServerThread` 校验 `expectedDimension`；`checkCompanionPresenceAsync` 捕获 `Throwable` 严格 fail-closed；`captureTurnContextForSendAsync` 在在场校验未确认前捕获异常直接返回 `separated`；`maybeDispatchBlockAmbient` 在在场校验前快筛 `minecraft`/`aria` 方块；`resolvePresentCompanionForAmbient` 与 `maybeDispatchTickAmbientAndCombatState` 改用 `evaluateWithCompanion` 消除二次查找；`onServerStopping` 补清 `lastDimensionChangeMsByPlayer`、`busyInCombatByPlayer`、`ambientTracker`。
- `mod/src/main/java/com/aria/companion/tools/DefaultTurnEvidenceProvider.java`
  - `#4`: 将 `isSightTargetDangerOrStateQuestion` 中的原始 `String.contains` 替换为词边界正则 `Pattern`；优先排除手持线索（`手里`/`手上`/`主手`/`holding`/`in my hand`）及非准星通用问题（`is it safe to ...`、`这个模组`/`这个地方`/`这个世界`/`哪个...更`/`有什么...怪物`）；要求真实直指准星目标短语而非孤立 `怪物`/`生物`/`这个`/`it`；改写无目标/无钉选提示（L1500–L1502）以兼容 `nearby_entities_in_view` 前向候选而不自相矛盾。

### 测试与回归
- `mod/src/gametest/java/com/aria/companion/gametest/Wave3BAmbientPresenceAndConeGameTests.java`
  - `#1`: 针对 `wave3b_01` 引入 `forceAndLoadChunkRing` 强加载并同步准备中心及 `[-2..2]` 邻环区块（覆盖主世界与 `DIM-1` `(0,0)`）、`awaitPositionsEntityTicking` 有界 `managedBlock` + `pollTask()` 推进、Tick 320 早停并输出三项 `isPositionEntityTicking` 布尔诊断、以及单一幂等 `cleanup` 确保任何路径均释放测试实体/桥接/玩家/强加载票据。
- `mod/src/test/java/com/aria/companion/tools/Wave3BPinnedEvidenceTest.java`
  - `#4`: 补全 7 个反例 + `「我手里这个安全吗？」`（含手持法杖走 `HELD_ITEM`）不误入准星 `UNKNOWN`、4 个正例仍正常命中，及 10 格远实体 `nearby_entities_in_view` 非矛盾提示验证。
- `mod/src/test/java/com/aria/companion/game/Wave3BPerceptionAndAmbientGameUnitTest.java`
  - `#2`/`#3`/`#7`/`#10`: 新增 `ambientObservationTrackerEnforcesCombatAftermathGatingRollbackAndSessionScopedDedup`；将未开启战利品容器对照改用已注册模组箱子方块 `lumina_flora:star_chest`；补加 `assertFalse(factSummary.contains("PlayerSecretBoss"))`。
- `mod/src/test/java/com/aria/companion/bridge/Wave3BPresenceAndBridgeTest.java` & `mod/src/test/java/com/aria/companion/bridge/AriaBridgeHonestFeedbackTest.java`
  - `#5`/`#6`/`#9`: 新增 `crossDimensionAndSwitchGuardsSuppressStaleAmbientRepliesMoodAndUnvalidatedPins`；补全 `java_local_planning` 在 `status="ok"` vs `"error"` 下的连接状态校验，并将 `companion_absent` 召唤键提示同步对齐 `"召唤按键"`（不再硬编码旧 `J` 键）。

## 3. 根因说明与 Wave 4 留待项

- **`wave3b_01` 全新空档超时根因**: 原实现仅对目标中心区块调用 `addRegionTicket(..., 3, ..., true)` 与 `getChunk(...)`，未加载晋升 `FullChunkStatus.ENTITY_TICKING` 所需的 `[-2..2]` 周边邻环；在删除世界冷启动时，400 个无节流 GameTest tick 在 1 秒内跑完而 `DIM-1` 后台区块生成仍未将 `entityManager.canPositionTick` 推至就绪，`ran` 始终为 `false`，进而跳过内部 `finally` 导致桥接与强加载票据泄漏。
- **Wave 4 遗留项（本批严禁修改 `runtime/**`，记录于此）**: 当对话回合在服务端回复交付瞬间发现同伴刚分离（48 格/跨维），`AriaBridgeService` 会正确拦截玩家可见回复、气泡、表情/手势与情绪变更并返回 `companion_separated`，但 `JavaTurnRuntime` 在交付回调触发前已经将内部对话历史、`sessionMoods` 与 `pendingObservation` 写入运行时状态；待 Wave 4 在 `runtime/**` 侧增加事后提交门控或回滚。

## 4. 最终修改后全量验证证据

- **测试环境**: JDK 21 Toolchain、Gradle `--offline --no-daemon --no-build-cache`；所有实盘与评审环境变量均 `unset`；22 模组测试夹具 15 个第三方 JAR 经 SHA-256 核验与 `reports/gametest/mod_inventory.json` 全部 `15/15` 一致。
- **A. 全量 JUnit 单元与构建**（`./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache`）:
  - **`BUILD SUCCESSFUL`（1m 15s）**
  - XML 实测汇总: **100 个测试套件 / 1,093 条用例：1,090 通过，3 条既有 opt-in 用例跳过（`ExternalKnowledgeLiveSmokeTest#liveAcceptanceSuite4aThrough4f`、`DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn`、`W3ContinuityAcceptanceTest#strictContinuityAcceptanceGateIfOptedIn`），0 失败，0 错误**。
- **B. 两轮全新空档 NeoForge 1.21.1 Headless GameTest**（每次执行前先 `rm -rf run-gametest/world`，再执行 `./gradlew runGameTestServer --offline --no-daemon --no-build-cache`）:
  - **Run #1**: **`65 GAME TESTS COMPLETE IN 19.63 s`，`All 65 required tests passed :)`**（`HBENCH_MAIN_05`: `passiveHits=0, positiveControlHits=1, bodyBytes=10743`；`HBENCH_MAIN_01`: `items=2749, recipes=4947`；`HBENCH_MAIN_02`: `turnBlockP95=0.3781ms, tickMovingP95=0.0048ms`）。
  - **Run #2**: **`65 GAME TESTS COMPLETE IN 19.42 s`，`All 65 required tests passed :)`**（`HBENCH_MAIN_05`: `passiveHits=0, positiveControlHits=1, bodyBytes=10743`；`HBENCH_MAIN_01`: `items=2749, recipes=4947`；`HBENCH_MAIN_02`: `turnBlockP95=0.3509ms, tickMovingP95=0.0087ms`）。
- **C. 可选严格连续性门控诊断**（`ARIA_W3_CONTINUITY_STRICT=true ./gradlew test --tests '*W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn' --offline --no-daemon --no-build-cache`）:
  - PR #39 合入后：**7 PASS / 6 NOT_IMPLEMENTED**（`w3c-01`、`w3c-04`、`w3c-05`、`w3c-06`、`w3c-11`、`w3c-13`）**/ 0 FAIL**（退出码 1 为预期门控阻断 6 项尚未实现的 Wave 4 场景）。
- **D. 产物 JAR 审计**:
  - `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`: **`2,269,475` bytes / `600` classes / `7` resources**。
  - classfile major 版本全部为 `[65]`（Java 21）；`bad_entries=[]`（无 `gametest`/测试类/嵌套 JAR）；`resource_leaks=[]`（无密钥或个人路径）；`common_client_refs=[]`（通用侧零客户端引用）。
- **E. 未实测边界**:
  - 未启动图形客户端窗口渲染与交互验证；所有联网测试均指向本地 loopback mock HTTP，未使用真实 API key 或真实付费云端推理。
