# Wave 3A Track 2 独立审查记录（REVIEW.md）

- **审查对象**：分支 `e-g/living-animation-and-voice`（基于 `origin/main` @ `efb9333fa5a2c6736ea4c4ee786d8d6b9224cfb9`，首轮提交 `fed7ab248bf642b8a01ad3aef510dc16f115d5ea` + 本轮评审修复）
- **独立审查人**：`qa-tester` + `coordinator` 复核
- **结论**：**PASS（3 项 P1、7 项 P2 及已采纳 P3 全部闭环，无阻塞项）**

## 1. 文件所有权与零重叠审计
- **本轮变更（相对 `fed7ab24`）**：仅 6 个授权生产文件（`AriaCompanionEntity.java`、`CompanionVoiceDispatcher.java`、`CompanionProceduralAnimator.java`、`CompanionClientPoseState.java`、`AriaHumanoidCompanionModel.java`、`EmberCompanionModel.java`）、3 个授权测试文件及 `reports/w3-animation-voice/{HANDOFF,REVIEW}.md`。
- **相对 `origin/main`**：共 14 个代码/资源/测试文件 + 2 份报告；`McRegistrationHooks.java` 本轮未改动，仍严格为 `+1/-0` 行（`AriaSounds.register(modEventBus);`）；与 Track 1（`origin/a-c/living-dialogue-brain`）文件重叠为 `0`。
- **禁止项与环境**：`protocol/**`、`providers/**`、`runtime/**`、`client/dialogue/**`、`GameEventCapture.java`、`GenericObjectPerceptionCapture.java`、`bridge/**`、`UxClientHooks.java`、PNG 贴图、`STATUS.md`、`README.md`、`TESTING.md`、`mod/build.gradle` 及共享主仓 `/home/wangziyi_google_com/aria` 均未触碰。`runGameTestServer` 自动重写的 6 个 `reports/gametest/` 与 `reports/a-planning/run/` 文件已在提交前通过 `git checkout --` 还原。

## 2. 评审修复逐项核验（Items 1–10 + P3）
| 编号 | 级别 | 结论 | 核验要点 |
| --- | --- | --- | --- |
| 1 | P1 | PASS | `GESTURE_WAVE` 改为 `xRot = -2.35 * w`、右臂负 `zRot`/正 `yRot`（左臂及 `bodyYawDelta` 镜像）、头部向远离挥手侧微倾 `6°`；双模型按 `1 - gestureWeight` 衰减基础步态摆幅并放宽挥手 `zRot` 钳制；`MIN_ARM_PITCH_DELTA_RAD` 与 Ember `MAX_WAVE_ARM_LIFT_RAD` 提至 `150°`（Ember `minX` 随权重线性插值）。QA 扫描发现 `armBobY` 上抬 `-0.11` px 导致水平过线前 `-0.000386` px 亚像素接触后，已将 `WAVE_BELOW_GATE` 调整为 `[HALF_PI - 0.33F, HALF_PI - 0.08F]`，复测双模型 `shaftHead` 均为 `0.000000` px。 |
| 2 | P1 | PASS | `setTarget` 清空时先检查 `selectCombatTarget()`；无后续目标时恢复 `MOOD_CALM`，且仅在 `isDeadOrDying()` 或 `RemovalReason.KILLED` 时触发 `GESTURE_NOD` 与 `COMBAT_DONE`。`w3a04` 覆盖 `/aria stay`、脱战、`discard()` 与双怪连战。 |
| 3 | P1 | PASS | `isValidLookTargetCoord` 统一校验有限性及 `|x|,|z| <= 30_000_000`、`|y| <= 20_000_000`；`DATA_LOOK_TARGET_X/Y/Z` 切换为 `EntityDataSerializers.LONG` 位级同步 `double`，移除 `serverLookTargetX/Y/Z`。`w3a06` 覆盖越界拒绝与 `20_000_000.25` 精确 `entityData` 往返。 |
| 4 | P2 | PASS | Ember `hair` 与 `backpack` 父壳固定 `(0, 0, 0)`，仅 5 个松散子部件相对 `getInitialPose()` 摆动并在 `applyPose` 中 `resetPose()`；`createBodyLayer()` 0 行改动。 |
| 5 | P2 | PASS | `summonOrRecall`（召回分支）、`relocateSurvivingCompanion`、`applyAction(LOOK_AT_PLAYER)` 与服务端 `mobInteract` 均调用 `clearLookTarget()`，由 `w3a06` 覆盖。 |
| 6 | P2 | PASS | `hurt()` 记录受击前 `health + absorption`，仅在 `damaged && amount > 0.0F` 且总值下降时刷新战斗忙碌与 `HURT`，由 `w3a05` 覆盖 0 伤害、友军伤害与无敌帧。 |
| 7 | P2 | PASS | `CompanionClientPoseState` 改为 `UUID` 键、`clear()` 重置 `clientThinking = false`、回退阈值 `2.0F` 且小幅回抖保持高水位、回退清除手势并抑制旧 `(gestureId, nonce)` 重锚、提前 `"none"` 在 `5.0F` ticks 内平滑淡出。Wave 3B Track 3 登出调用与 owner 作用域已写入 `HANDOFF.md`。 |
| 8 | P2 | PASS | `AriaHumanoidCompanionModel.setupAnim` 在 `super.setupAnim` 前清洗 `this.attackTime`，并在 `swimAmount > 0.0F || getFallFlyingTicks() > 4` 时保留原版 `head.xRot`。 |
| 9 | P2 | PASS | 移除重复手臂 pitch/roll 呼吸；空闲环视权重经指数平滑（含速度衰减、`idleWeight` 与 `1 - gestureWeight`）无单帧跳变；`MOOD_ALERT`、`MOOD_WORRIED` 与 `busyInCombat` 均按 `1 - gestureWeight` 与 `alert_stance` 平滑混合。 |
| 10 | P2 | PASS | `AriaSoundsAndVoiceDispatcherTest` 修复 `owner2` 实测、循环末尾 `resetCooldowns()` 与死行 `nowMs.set(91_999L)` 并新增 256 槽 LRU 测试；`CompanionProceduralAnimatorTest` 扩至 17 项；`Wave3AAnimationAndVoiceGameTests` 扩至 6 项（`w3a01`–`w3a06`）。 |
| P3 | 可选 | 部分采纳 | `CompanionVoiceDispatcher` 已切换为 256 槽 access-ordered `LinkedHashMap` 与 `System.nanoTime() / 1_000_000L`；`applyBaseHumanoidPose` / `AnimationInput.Builder` 保留在 `main` 以避免膨胀 diff。 |

## 3. 专用服隔离与视觉不变量审计
- `ClientRenderDistIsolationTest` **4/4 PASS**；生产 JAR（`aria-neoforge-1.21.1-0.1.0.jar`，`1,944,320` bytes，`570` entries，`537` classes）全部为 Java 21（`major == 65`），`0` 个 `gametest`/`*Test.class` 泄漏，全量 `501` 个 common/server 类字节码中 **`0`** 处 `net/minecraft/client/` 或 `com/aria/companion/client/` 引用（斜杠与点号形式）。（注：20 个目标 common 类的 `javap -v` 抽检在仅改客户端常量 `CompanionProceduralAnimator.java` 的最后一次 `+5/-3` 编辑前完成，未重复执行；全量 501 类 JAR 字节码扫描已在最终 JAR 上重跑通过。）
- `EmberCompanionRendererTest` **9/9 PASS**：61 cubes / 3868 opaque UV texels / 22 部件名、8 参 `applyPose(...)`、`VISUAL_ARMOR_SUPPRESSED = true`、`EMBER_RENDER_SCALE = 0.9375F` 及仅挂载 `ItemInHandLayer` 全部保持不变。

## 4. 实测证据、非阻塞备注与未验证项
- **自动化已证**：JUnit **81 类 / 770 用例（768 PASS，2 opt-in SKIP，0 FAIL）**；NeoForge `runGameTestServer` **45/45 PASS**（23 batches，39 既有 + 6 新增，13.83 s，0 音频/aria 告警或错误）；最终 JAR 审计通过。
- **非阻塞备注**：肩关节帽 `ly < 2` 与 `body_base` 铰链重叠（`-1.43` px）；空闲 `body.zRot` 导致旋转躯干空间 `shaftBodyRot` 为 `-0.0901` / `-0.0291` px；部分情绪头部向挥手侧倾时水平过线存在 `-0.003` 至 `-0.063` px 亚像素接触；多怪切换间 1–2 tick 空窗若次目标恰巧死亡则 `MOOD_ALERT` 需等待下次目标切换。
- **未实机验证**：图形化 Minecraft `1.21.1` 客户端下的 60fps 视觉观感与实际扬声器 / `.ogg` 资源包音频播放（详见 `HANDOFF.md` 第 5 节）。
