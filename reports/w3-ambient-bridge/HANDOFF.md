# Wave 3B Track 4 Handoff — 在场判定、钉选接线、前向视锥、环境观察与行为联动

## 1. 基线与分工

- **目标仓库**: `https://github.com/wzy-782/aria`
- **工作分支**: `b-perception/ambient-events-and-cone`
- **分叉基线**: `origin/main` @ `7ccfbb189a678ed0b3155d4e46147cb7c31f8b84`（tree `4648cd10cbc7f0d9992edf7e64a1333d2d5f6842`，含 PR #26–#37）
- **基线同步检查**: 完成时 `origin/main` 已随 Team C PR #38 推进至 `9792c7dab1832a6e76fda5d21dfad104425d8e20`（仅改动 `providers/**` 与 golden 请求）；`git merge-tree` 核验与本分支 **0 冲突**。Team E（`origin/e-ux/split-view-and-pinning`）尚未合并进 `main`，故 `DialogueActionPort.setDialogueFocused(boolean)` 暂按普通 `public void` 实现在 `AriaBridgeService` 上（待 Team E 合并后可补 `@Override`）。
- **内部成员与职责（无递归分派）**:
  - `coordinator`: 契约冻结、接口接线（`GameThreadBridge`、`AriaBridgeService`、`McRegistrationHooks`、`GameEventCapture`）、全量构建测试、JAR 审计与交付。
  - `perception-ambient`: 48 格在场策略（`CompanionPresencePolicy`）、服务端钉选对账（`PinnedTargetReconciler`）、前向视锥候选（`NearbyConeEntityCapture`）、事件驱动环境观察跟踪（`AmbientObservationTracker`）、`SnapshotCapture`/`GenericObjectPerceptionCapture`/`ExplorationObservationRecorder`/`DefaultTurnEvidenceProvider` 接线。
  - `entity-behavior`: `AriaCompanionEntity` 最小服务端表情/手势/短时凝视/战斗覆盖与切换清理接线（保留 PR #28/#33 全部行为）。
  - `wave3b-qa`: 独立 JUnit 回归（`Wave3BPresenceAndBridgeTest`、`Wave3BPerceptionAndAmbientGameUnitTest`、`Wave3BPinnedEvidenceTest`）与 NeoForge Headless GameTests（`Wave3BAmbientPresenceAndConeGameTests`）。

## 2. 变更文件清单（严格限定在允许范围）

### 生产代码变更（9 个修改 + 4 个新增）
- 修改: `mod/src/main/java/com/aria/companion/bridge/GameThreadBridge.java`
- 修改: `mod/src/main/java/com/aria/companion/bridge/AriaBridgeService.java`
- 修改: `mod/src/main/java/com/aria/companion/game/McRegistrationHooks.java`（保留 `AsyncIndexingKnowledgePort.markReloadPending` 原样；绑定 `ActiveCompanionRegistry.port()`；补充 `wrapUiCallback` 的 `onAmbientObservation` 与 `onMoodChanged` 转发）
- 修改: `mod/src/main/java/com/aria/companion/game/GameEventCapture.java`（保留 `markKnowledgeReloadPending` 原样；接通 `LiveGameThreadBridge` 在场校验、钉选对账、视锥、事件驱动环境观察、战斗覆盖与切换/断线清理）
- 修改: `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java`（新增 `applyVerifiedDialogueCues`、`clearDialogueStateOnSwitchOrDisconnect`，真切换角色清理焦距/气泡/非战斗表情并保持 load 时清除 `DATA_DIALOGUE_FOCUSED`）
- 修改: `mod/src/main/java/com/aria/companion/game/SnapshotCapture.java`（支持经 `ReconciledPinnedTarget` 对账后的上下文捕获，保留现有重载与未开启战利品箱限制）
- 修改: `mod/src/main/java/com/aria/companion/game/GenericObjectPerceptionCapture.java`（包内暴露 `resolveOwnershipSafe` 供对账辅助）
- 修改: `mod/src/main/java/com/aria/companion/game/ExplorationObservationRecorder.java`（禁止将 `pinned_target_unverified_now` / `past_observation` / `chunk_unloaded` 重新记入实时探索观察）
- 修改: `mod/src/main/java/com/aria/companion/tools/DefaultTurnEvidenceProvider.java`（针对「这个生物危险吗？」等面向锁选/准星目标的危险度与状态提问正确保留目标感知，并对已失效的过往钉选显式标出 UNKNOWN 当前状态与提示，不破坏显式名称/合成表/手持物品路径）
- 新增: `mod/src/main/java/com/aria/companion/game/CompanionPresencePolicy.java`
- 新增: `mod/src/main/java/com/aria/companion/game/PinnedTargetReconciler.java`
- 新增: `mod/src/main/java/com/aria/companion/game/NearbyConeEntityCapture.java`
- 新增: `mod/src/main/java/com/aria/companion/game/AmbientObservationTracker.java`

### 新增测试与本报告（4 个测试 + 1 个报告）
- 新增: `mod/src/test/java/com/aria/companion/bridge/Wave3BPresenceAndBridgeTest.java`
- 新增: `mod/src/test/java/com/aria/companion/game/Wave3BPerceptionAndAmbientGameUnitTest.java`
- 新增: `mod/src/test/java/com/aria/companion/tools/Wave3BPinnedEvidenceTest.java`
- 新增: `mod/src/gametest/java/com/aria/companion/gametest/Wave3BAmbientPresenceAndConeGameTests.java`
- 新增: `reports/w3-ambient-bridge/HANDOFF.md`

## 3. 关键设计决策与阻塞缺陷修复

1. **48.0 格在场规则与旧测试双端兼容**:
   - `CompanionPresencePolicy` 强制要求存活、未移除、所属方块与玩家同维度、双端区块已加载（仅用 `Level.isLoaded(BlockPos)`，禁止强制加载区块）且 `distanceToSqr <= 2304.0D`（含 `STAY`/`IDLE`/战斗、无需视线）。
   - `GameThreadBridge` 默认方法返回 PRESENT 且 `checkCompanionPresenceAsync` 立即完成，保证无真世界的黑盒测试双端及 `GameThreadBridge.NO_OP`（保持本地指令 `companion_absent` 与 `server_unavailable` 语义）零阻塞；生产 `LiveGameThreadBridge` 严格在服务端线程执行失败关闭的 `CompanionPresencePolicy` 校验。
   - 派发前与异步交付前均复核在场与当前角色一致；分离时返回 `companion_separated` 中文提示（点名当前角色并提供「召唤按键」或 `/aria summon` 提示），0 云端调用、0 planning 写入、保持 `connectionState` 不变。
2. **修复测试中发现的回合中分离情绪泄漏 bug**:
   - `wave3b-qa` 首次运行 `Wave3BPresenceAndBridgeTest` 暴露：`JavaTurnRuntime.validateAndComplete` 会在 `replyFuture` 完成前同步写入 `sessionMoods` 并触发 `onMoodChanged(..., "reply")`，而 `AriaBridgeService` 原先仅对 `"ambient"` 来源校验在场，导致同伴在回合中途分离超过 48 格时 UI 仍收到 `onMoodChanged` 且 `getCurrentMood()` 变为新情绪。
   - 现由 `AriaBridgeService` 统一维护 `ActiveTurn.pendingReplyMood` 与 `verifiedMoodByKey`：`"reply"` 情绪在活跃回合中延后至服务端 `checkCompanionPresenceAsync` 与角色匹配校验通过后才单次派发；中途分离或角色切换时冻结为 `startedMood` 并抑制 UI 回调与实体表现。
3. **钉选对账、前向视锥与 P2 #1**:
   - 合法钉选在服务端线程经 `PinnedTargetReconciler` 先行对账后才进入 `DefaultTurnEvidenceProvider`、`AdventurePlanningService` 与 `NativeTurnRequest`；实体消失/离场保留为带 `pinned_target_unverified_now` / `past_observation` 的过往观察而不替换为当前准星 B，已注册但消失的目标优先查注册表规范名防止自定义重命名泄漏。
   - `NearbyConeEntityCapture` 仅在无合法钉选且准星真实未命中时（未命中阻挡/未加载边界/排除目标），在 Loaded 区块 + 阻塞视线 + 前景同伴/玩家遮挡校验下返回最多 5 个 16 格内前向 `cos(50°)` 实体。
   - PR #35 P2 #1：`java_local_planning` 与 `local_command` 的 `ok` 回复保持现有 `CONNECTED_LIVE` 或 `DEGRADED` 状态不变。

## 4. 验证证据分层（严格基于最后一次代码修改后的实测输出）

### 检查环境
- JDK 21 Toolchain（`/aria` 工具链），离线 Gradle（`--offline --no-daemon --no-build-cache`），所有实盘 key 环境变量均 `unset`。
- 22 模组测试夹具（15 个第三方 JAR）经 SHA-256 核验与 `reports/gametest/mod_inventory.json` 全部 `15/15` 一致。

### A. 单元与集成测试（JUnit + 本地回环 HttpServer，非真云端）
- 命令:
  `cd mod && ./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --console=plain`
- 结果: **`BUILD SUCCESSFUL`（1m 15s）**
- XML 实测汇总: **98 个测试套件 / 1,042 条用例：1,039 通过，3 条既有可选真实/严格用例跳过，0 失败，0 错误**（基线 `1,022 / 3 skip` + 新增 Wave 3B `17` 条：`Wave3BPresenceAndBridgeTest` 9/9、`Wave3BPerceptionAndAmbientGameUnitTest` 5/5、`Wave3BPinnedEvidenceTest` 3/3）。

### B. NeoForge 1.21.1 Headless Server GameTest（22 模组真实服务器端）
- 命令:
  `cd mod && ./gradlew runGameTestServer --offline --no-daemon --no-build-cache --console=plain`
- 结果: **`65 GAME TESTS COMPLETE IN 17.10 s`，`All 65 required tests passed :)`**（含基线 61 项 + 新增 `Wave3BAmbientPresenceAndConeGameTests` 4 项 `wave3b_01`–`wave3b_04`）。
- 关键防回归日志:
  - `[HBENCH_MAIN_05] OK: passiveHits=0, positiveControlHits=1, bodyBytes=10514`
  - `[HBENCH_MAIN_02] OK: turnBlockP95=0.4023ms, tickMovingP95=0.0123ms, breakP95=0.0064ms, containerOpenP95=0.092ms`
  - `[HBENCH_MAIN_01] OK: ... items=2749, recipes=4947`

### C. 产物 JAR 审计
- 产物: `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`（`2,194,908` bytes，617 entries，584 classes）
- 字节码版本: 全部 classfile major `[65]`（Java 21）
- 隔离审计: `testHits=[]`（无 test/gametest 类），`nestedJars=[]`（无捆绑第三方模组），`nonClientSideClientRefs=[]`（通用侧无 `net/minecraft/client/` 误引用）。

### D. 可选严格连续性诊断（非本批阻断门禁）
- 命令:
  `ARIA_W3_CONTINUITY_STRICT=true ./gradlew test --tests '*W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn' --offline --no-daemon --no-build-cache --console=plain`
- 结果: 退出码 1（符合基线预期：`7/13` 未过，`6 PASS` / `6 NOT_IMPLEMENTED` [`w3c-01`, `w3c-04`, `w3c-05`, `w3c-06`, `w3c-11`, `w3c-13`] / `1 FAIL` [`w3c-07`]；`w3c-08` 与 `w3c-12` 无回退）。

### E. 尚未在当前批验证的边界（诚实声明）
- **图形客户端实机渲染与 UI 交互**: 未运行图形客户端；Team E（`origin/e-ux/split-view-and-pinning`）尚未合入 `main`，故 `DialogueActionPort.setDialogueFocused` 的 `@Override`、客户端环境提示收费披露弹窗及静音按钮 HUD 联调仍待 Team E 先合入 `main` 后复核。
- **真实收费云端推理**: 本批所有联网均指向本地 loopback mock HTTP，未消耗真实 API key 或调用真实外部模型服务。
