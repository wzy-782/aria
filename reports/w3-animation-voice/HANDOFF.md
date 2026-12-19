# Wave 3A Track 2 交接报告（Team E + Team G：程序化生命感动画、纯净人声音效与语音提示框架）

- **分支**：`e-g/living-animation-and-voice`（在 `fed7ab248bf642b8a01ad3aef510dc16f115d5ea` 上追加本轮评审修复提交）
- **基线**：`origin/main` @ `efb9333fa5a2c6736ea4c4ee786d8d6b9224cfb9`
- **运行约束**：纯 Java Minecraft `1.21.1` / NeoForge `21.1.268`；全部动画、战斗状态与语音提示均在本地运行（`0` 云端 LLM 请求，`ARIA_LLM_API_KEY` 未设置）；不涉及任何自动农牧/挖矿/建造女仆机制；严守文件所有权边界（与 Track 1 `origin/a-c/living-dialogue-brain` 及 Wave 3B 零重叠）。

---

## 1. 变更文件清单（相对 `origin/main` 共 14 个代码/资源/测试文件 + 本目录 2 份报告）

### 生产代码与资源（11 个文件；本轮评审修复触及其中 6 个）
| 文件 | 变更类型 | 职责摘要 |
| --- | --- | --- |
| `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java` | 修改（本轮更新） | 10 个瞬态 `SynchedEntityData` 同步字段（不写 NBT，注视坐标使用 `EntityDataSerializers.LONG` 精确传输 `double` 并校验边界）、Wave 3B 动作/情绪/注视/对话专注/战斗忙碌 API、脱战/多怪/移除原因判定、显式交互/召回清除旧注视点、零伤害受击过滤、纯净原版人声覆写（`null` / `PLAYER_HURT` / `PLAYER_DEATH` / `SoundSource.NEUTRAL`）、`LookAtWorldPointGoal`、`STAY` 空闲环视及零云端微反应 |
| `mod/src/main/java/com/aria/companion/game/CompanionVoiceCue.java` | 新增 | 8 类语义语音提示枚举（`GREET`、`CURIOUS`、`CONFIRM`、`ALERT`、`WORRIED`、`COMBAT_START`、`COMBAT_DONE`、`HURT`）及冷却/战斗分类元数据 |
| `mod/src/main/java/com/aria/companion/game/AriaSounds.java` | 新增 | `DeferredRegister<SoundEvent>` 注册全部 `24`（`3 角色 × 8 提示`）`aria:voice.<char>.<cue>` 音效事件与查询辅助方法 |
| `mod/src/main/java/com/aria/companion/game/CompanionVoiceDispatcher.java` | 新增（本轮更新） | 线程安全 3D 空间语音分发器：全局 `3500ms` / 战斗类 `6000ms` / 单提示 `10000ms–12000ms` 节流、256 槽 access-ordered `LinkedHashMap` LRU、单调默认时钟 `System.nanoTime() / 1_000_000L`、总开关/全局静音/按玩家静音/联动 `/aria mute` 静默模式、音量 `0.85F`、音高 `[0.97F, 1.03F]` |
| `mod/src/main/java/com/aria/companion/game/McRegistrationHooks.java` | 修改（仅 `+1/-0` 行，本轮未动） | 在 `registerCommon(...)` 中紧随 `AriaEntities.register(modEventBus);` 新增 1 行 `AriaSounds.register(modEventBus);` |
| `mod/src/main/resources/assets/aria/sounds.json` | 新增 | 为全部 24 个 `voice.<char>.<cue>` 事件声明 `{"sounds": []}`（无 `subtitle` 字段），保证无 `.ogg` 资产时客户端与服务端启动 0 告警、0 报错 |
| `mod/src/main/java/com/aria/companion/client/render/CompanionProceduralAnimator.java` | 新增（本轮更新，`@OnlyIn(Dist.CLIENT)`） | 纯 Java 无头可测程序化动画求值器：躯干/头部/肩部纵向呼吸（不重复叠加手臂 pitch/roll 呼吸）、`partialTick`-safe 指数头部平滑、5 类缓入缓出手势（修正 `R_z * R_y * R_x` 下挥手外展方向、左右镜像与水平过线门控）、平滑淡入淡出的空闲环视、7 种情绪与 `alert_stance` 无叠加平滑混合、确定性眨眼节拍（不改纹理）、NaN/±Inf 钳制 |
| `mod/src/main/java/com/aria/companion/client/render/CompanionClientPoseState.java` | 新增（本轮更新，`@OnlyIn(Dist.CLIENT)`） | 按 `UUID` 索引的有界 64 槽 LRU 实体动画记忆、`clear()` 同步重置 `clientThinking = false`、小幅 `partialTick` 回抖保持高水位（阈值 `REWIND_THRESHOLD_TICKS = 2.0F`）、大幅回退清除活跃/淡出手势并抑制旧 `(gestureId, nonce)` 重锚、提前归 `"none"` 时 `5.0F` ticks 平滑淡出 |
| `mod/src/main/java/com/aria/companion/client/render/AriaHumanoidCompanionModel.java` | 新增（本轮更新，`@OnlyIn(Dist.CLIENT)`） | `PlayerModel<AriaCompanionEntity>` 纤细模型子类；在 `super.setupAnim` 前钳制 `attackTime`，游泳/鞘翅飞行保留原版 `head.xRot`，挥手时按 `1 - gestureWeight` 衰减基础步态摆幅并放宽外展 `zRot` 钳制，每帧同步全部 6 个外层部件 |
| `mod/src/main/java/com/aria/companion/client/render/EmberCompanionModel.java` | 修改（本轮更新，`@OnlyIn(Dist.CLIENT)`） | 完整保留 `createBodyLayer()`（61 方块 / 3868 纹理像素 / 22 部件树）及 8 参 `applyPose(...)`；刚性 `hair`/`backpack` 父壳保持 `(0, 0, 0)`，仅对 5 个松散子部件（`hair_tuft_crown_r/l`、`hair_nape_tuft_r/l`、`bp_rod_upper`）相对 `getInitialPose()` 施加微摆动并在 `applyPose` 中 `resetPose()`；同步挥手步态衰减与 `150°` 抬臂上限插值 |
| `mod/src/main/java/com/aria/companion/game/AriaCompanionClientRenderer.java` | 修改（`@OnlyIn(Dist.CLIENT)`，本轮未动） | 将 `ariaModel` 切换为 `AriaHumanoidCompanionModel`（保持 `getAriaModel()` 返回 `PlayerModel<AriaCompanionEntity>`），新增 `setClientThinking`/`isClientThinking` 转发，保留 `MobRenderer`、`VISUAL_ARMOR_SUPPRESSED = true`、`EMBER_RENDER_SCALE = 0.9375F` 及仅挂载 `ItemInHandLayer` |

### 自动化测试（3 个文件，本轮均已更新）
- `mod/src/test/java/com/aria/companion/client/render/CompanionProceduralAnimatorTest.java`（17 项无头单测，含 3D `Quaternionf.rotationZYX` 挥手碰撞扫描、Ember 松散子部件摆动、UUID/回抖/回退/提前淡出、游泳/鞘翅俯仰保留、空闲环视防跳变与 `MOOD_ALERT` + `alert_stance` 防叠加）
- `mod/src/test/java/com/aria/companion/game/AriaSoundsAndVoiceDispatcherTest.java`（7 项无头单测，修复 `owner2` 实测、循环末尾 `resetCooldowns()` 与死代码，并新增 256 槽 LRU 淘汰测试）
- `mod/src/gametest/java/com/aria/companion/gametest/Wave3AAnimationAndVoiceGameTests.java`（6 项 NeoForge 服务端 GameTest：`w3a01`–`w3a06`）

### 本轮评审修复摘要（在 `fed7ab24` 之上）
- **P1（3 项）**：修复 `GESTURE_WAVE` 在 `xRot < -PI/2` 下反向内收穿头（含 `WAVE_BELOW_GATE_END_RAD = Mth.HALF_PI - 0.08F` 覆盖呼吸 `armBobY` 上抬）；修复脱战/等待时 `MOOD_ALERT` 卡死及 `discard()`/多怪中途误发 `COMBAT_DONE`；为 `lookAtWorldPoint` / `lookAtEntityBriefly` / 追踪 tick 增加坐标边界（`|x|, |z| <= 30_000_000`、`|y| <= 20_000_000`）并改用 `EntityDataSerializers.LONG` + `Double.doubleToRawLongBits` / `longBitsToDouble`（删除冗余 `serverLookTargetX/Y/Z`）。
- **P2（7 项）**：Ember 仅摆动 5 个松散子部件；在召回、存活重定位、`LOOK_AT_PLAYER` 与服务端 `mobInteract` 中调用 `clearLookTarget()`；`hurt()` 忽略 `amount <= 0` 或生命+吸收未下降的受击；加固 `CompanionClientPoseState`（`UUID` 键、`clear()` 重置 `clientThinking`、`2.0F` 回退阈值、提前 `"none"` 平滑淡出 `5.0F` ticks）；`AriaHumanoidCompanionModel` 提前清洗 `attackTime` 并保留游泳/鞘翅 `head.xRot`；移除重复手臂 pitch/roll 呼吸、平滑空闲环视权重并消除 `MOOD_ALERT` / `MOOD_WORRIED` / `busyInCombat` 与 `alert_stance` 前倾叠加；修复单测失效断言并补齐回归测试与 `w3a04`–`w3a06`。
- **可选 P3**：已采纳 `CompanionVoiceDispatcher` 的 256 槽 access-ordered `LinkedHashMap` 与 `System.nanoTime() / 1_000_000L`（净删代码）；未移动 `applyBaseHumanoidPose` 与 `AnimationInput.Builder`，避免无必要扩大 diff。

---

## 2. 给 Wave 3B 的稳定集成接口

### 2.1 `AriaCompanionEntity` 服务端调用与双端同步 API
所有常量与方法均位于 `com.aria.companion.game.AriaCompanionEntity`（common-safe，无客户端依赖），且协议键字符串直接对齐：
- **手势键常量**：`GESTURE_NONE` (`"none"`)、`GESTURE_NOD` (`"nod"`)、`GESTURE_HEAD_TILT` (`"head_tilt"`)、`GESTURE_WAVE` (`"wave"`)、`GESTURE_LOOK_TARGET` (`"look_target"`)、`GESTURE_ALERT_STANCE` (`"alert_stance"`)
- **情绪键常量**：`MOOD_CALM` (`"calm"`)、`MOOD_CURIOUS` (`"curious"`)、`MOOD_HAPPY` (`"happy"`)、`MOOD_WORRIED` (`"worried"`)、`MOOD_ALERT` (`"alert"`)、`MOOD_SURPRISED` (`"surprised"`)、`MOOD_FOCUSED` (`"focused"`)
- **服务端写入接口**：
  - `triggerGesture(String gestureId, int durationTicks)`：持续时间钳制于 `[4, 200]` ticks；每次有效触发都会单调递增 `gestureTriggerNonce`，因此连续两次 `"nod"` 也能在客户端可靠重触发；到期自动归零为 `"none"`（客户端若在播放中途收到 `"none"`，会在 `5.0F` ticks 内平滑淡出）。
  - `setMoodState(String moodId)`：非法值回退为 `"calm"`。
  - `lookAtWorldPoint(double x, double y, double z, int durationTicks)` / `lookAtEntityBriefly(Entity target, int durationTicks)` / `clearLookTarget()`：持续时间钳制于 `[10, 240]` ticks（默认 `DEFAULT_LOOK_TARGET_TICKS = 100`）；非有限值或超出 `|x|, |z| <= 30_000_000.0D`、`|y| <= 20_000_000.0D` 会被拒绝并调用 `clearLookTarget()`；坐标通过 `EntityDataSerializers.LONG` 位级无损同步 `double`。`summonOrRecall`（召回分支）、`relocateSurvivingCompanion`、`applyAction(LOOK_AT_PLAYER)` 与服务端 `mobInteract` 会自动调用 `clearLookTarget()`。
  - `setDialogueFocused(boolean focused)`：对话开启时轻柔朝向主人；若主人离线、死亡、切维度或距离超过 `16` 格会自动清除。
- **双端（服务端 & 客户端）只读接口**：
  - **`boolean isBusyInCombat()`**：Wave 3B 右键拦截可直接读取。当前存在存活敌对目标 **或** 距上次造成实际生命/吸收下降的敌对受击/有效攻击未满 `60` ticks（`COMBAT_BUSY_LINGER_TICKS`，约 3 秒）时返回 `true`，通过 `DATA_BUSY_IN_COMBAT` 实时同步到客户端。
  - `getActiveGestureId()`、`getGestureTriggerNonce()`、`getGestureDurationTicks()`、`getActiveMoodId()`、`hasLookTarget()`、`getLookTargetX/Y/Z()`、`isDialogueFocused()`。
- **NBT 洁净保证**：上述 10 个同步字段均为瞬态表现状态，**不写入** `addAdditionalSaveData`，读档后自动重置为平静默认值。

### 2.2 客户端“思考中”动画钩子与登出清理（Wave 3B Track 3 必读）
- 在 `Dist.CLIENT` 上调用 `AriaCompanionClientRenderer.setClientThinking(true)`（或 `CompanionClientPoseState.setClientThinking(true)`），待回复到达/取消时设回 `false`；非战斗状态下旅伴会呈现轻微好奇歪头倾听姿态。
- **Wave 3B Track 3 接入要求**：`CompanionClientPoseState.clear()` 会清空按 `UUID` 索引的 64 槽姿态缓存并同时重置 `clientThinking = false`。因本轮不修改 `UxClientHooks.java`，请 Wave 3B Track 3 在 `UxClientHooks.onClientLoggingOut` 中调用 `CompanionClientPoseState.clear()`，并将 `clientThinking` 作用范围限定到本地玩家自己拥有的旅伴实体（当前为客户端全局布尔开关，联机/多旅伴场景需按 owner 过滤）。

### 2.3 自动零云端微反应与触发时机
- **召唤 / 召回成功**：清除旧注视点（召回）+ `wave`（22 ticks）+ `CompanionVoiceCue.GREET`
- **应用 `FOLLOW` / `STAY`**：朝向主人 + `nod`（16 ticks）+ `CompanionVoiceCue.CONFIRM`
- **进入战斗（锁定敌对目标）**：情绪转 `alert` + `CompanionVoiceCue.COMBAT_START`
- **受到敌对实际伤害**（`amount > 0` 且 `health + absorption` 下降）：刷新 `isBusyInCombat()` 60-tick 窗口 + `CompanionVoiceCue.HURT`（受战斗冷却节流；0 伤害、友军伤害、无敌帧与完全减免受击均忽略）
- **退出战斗**：先调用 `selectCombatTarget()` 检查是否仍有其他敌对目标。仅在无后续目标时将 `alert` 恢复为 `calm`（覆盖 `/aria stay`、拉脱、主人死亡/旁观、中立化）；且仅在目标 `isDeadOrDying()` 或 `RemovalReason.KILLED` 时触发 `nod`（18 ticks）+ `CompanionVoiceCue.COMBAT_DONE`（`DISCARDED`、`UNLOADED_TO_CHUNK`、`CHANGED_DIMENSION` 与多怪中途击杀均不触发）。
- **Wave 3B 额外提示**：在服务端调用 `CompanionVoiceDispatcher.playCue(companion, CompanionVoiceCue.<CUE>)` 即可触发 `GREET` / `CURIOUS` / `ALERT` / `WORRIED`，冷却与 `/aria mute` 静音均已自动处理。

---

## 3. 语音资源包即插即用接入指南（零代码改动）

当前模组内置的 `assets/aria/sounds.json` 将全部 24 个事件映射为 `{"sounds": []}`，无 `.ogg` 时 100% 静音且启动零告警。若后续希望为 Aria / Ember / Lyra 放入语音 `.ogg`（单声道、Vorbis 编码以支持 3D 空间衰减），只需制作一个标准 Minecraft `1.21.1` 资源包（`pack_format: 34`）：

```text
aria-voice-pack/
├── pack.mcmeta
└── assets/
    └── aria/
        ├── sounds.json
        └── sounds/
            └── voice/
                ├── aria/
                │   ├── greet.ogg
                │   ├── curious.ogg
                │   ├── confirm.ogg
                │   ├── alert.ogg
                │   ├── worried.ogg
                │   ├── combat_start.ogg
                │   ├── combat_done.ogg
                │   └── hurt.ogg
                ├── ember/
                │   └── ...（同上 8 个 .ogg，可按需只提供部分）
                └── lyra/
                    └── ...（同上 8 个 .ogg）
```

资源包内 `assets/aria/sounds.json` 示例（可按需只覆盖已录制的条目，支持多条随机变体；如需字幕可额外添加 `"subtitle"` 及配套 `assets/aria/lang/*.json`）：
```json
{
  "voice.aria.greet": {
    "replace": true,
    "sounds": [
      "aria:voice/aria/greet"
    ]
  },
  "voice.aria.confirm": {
    "replace": true,
    "sounds": [
      "aria:voice/aria/confirm"
    ]
  },
  "voice.ember.combat_start": {
    "replace": true,
    "sounds": [
      "aria:voice/ember/combat_start"
    ]
  }
}
```

> **Minecraft `1.21.1` `SoundManager` / `SoundEngine` 源码核验备注**：
> - 启动/重载阶段（`SoundManager.prepare`/`apply` + `SoundEngine.reload`）：`{"sounds": []}` 且省略 `subtitle` 会将 24 个事件全部写入 `SoundManager.registry` 且不触发 `validateSoundResource` 与缺失字幕检查，因此启动日志 **0 WARN / 0 ERROR**。
> - 运行播放阶段（`SoundEngine.play`）：在未加载语音资源包时，`WeighedSoundEvents.getSound` 返回 `SoundManager.EMPTY_SOUND`（保持完全静音且不抛异常），Minecraft `ONLY_WARN_ONCE` 最多对每个未配音频的事件在单次资源重载内打印一次 `Unable to play empty soundEvent`。装入带 `.ogg` 的资源包后即自动播放 3D 声音。

---

## 4. 实际执行的验证命令与结果

环境：JDK `21.0.13.1+2-LTS`，隔离克隆 `/home/wangziyi_google_com/G-Companion/scratch/wave3a-repo`，全程取消 `ARIA_LLM_API_KEY`、`ARIA_UPDATE_GOLDENS`、`ARIA_EXTERNAL_LIVE_SMOKE`。

1. **全量 JUnit 5 单测 + 生产构建**：
   ```bash
   cd mod && env -u ARIA_LLM_API_KEY -u ARIA_UPDATE_GOLDENS -u ARIA_EXTERNAL_LIVE_SMOKE ./gradlew verifyJavaToolchain test build --no-daemon
   ```
   - 结果：**BUILD SUCCESSFUL**（57s）
   - 统计：**81 个测试类 / 770 个用例（768 PASS，2 opt-in SKIP，0 FAIL）**
   - 关键套件：`CompanionProceduralAnimatorTest` **17/17**、`AriaSoundsAndVoiceDispatcherTest` **7/7**、`EmberCompanionRendererTest` **9/9**、`ClientRenderDistIsolationTest` **4/4**。
   - 3D 挥手 `Quaternionf.rotationZYX` 扫描（每模型 14,200 姿态，4 种情绪，站立及行走 `limbSwingAmount` 至 `1.0`，左右臂，容差 `-1e-4` px）：右手 `X = [-10.54, -7.17]`（横向行程 `3.37` px）、`Y = [-4.81, -2.73]`，左手镜像 `X = [7.17, 10.54]`；Aria 与 Ember 的 `raisedHead`、`shaftHead`、`shaftBody` 均为 `0.000000` px（旋转头部空间 `raisedHeadRot`/`shaftHeadRot`：Aria `+0.0050` px、Ember `+0.0068` px）；Ember 背包 `shaftPack = fullPack = +0.1050` px、`fullPackRot = +0.0136` px。

2. **全量 NeoForge Headless GameTest**：
   ```bash
   cd mod && env -u ARIA_LLM_API_KEY -u ARIA_UPDATE_GOLDENS -u ARIA_EXTERNAL_LIVE_SMOKE ./gradlew runGameTestServer --no-daemon
   ```
   - 结果：**BUILD SUCCESSFUL**（32s），**45/45 PASS**（23 batches，39 既有 + 6 新增 Wave 3A：`w3a01`–`w3a06`），测试耗时 `13.83 s`。
   - 日志审计：**0** 条提及 `aria:voice`、`sounds.json`、缺失音效或缺失字幕的记录，**0** 条含 `aria` 的 `WARN`/`ERROR`。

3. **生产 JAR 卫生与专用服字节码隔离审计**：
   - 目标：`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`（`1,944,320` bytes，`570` entries，`537` classes）
   - 核验：`537/537` class 均为 Java 21 (`major == 65`)；`0` 个 `gametest` / `*Test.class` 泄漏；`assets/aria/sounds.json` 已正确打入；全量 `501` 个 common/server 类字节码中 **`0`** 处引用 `net/minecraft/client/` 或 `com/aria/companion/client/`（斜杠与点号形式均已检查）。

---

## 5. 已知边界与未经实机验证项

1. **几何与行为细节说明（非阻塞）**：
   - 挥手时肩关节帽（`ly < 2`，紧邻枢轴 `(-5, 2, 0)`）与 `body_base` 存在原版铰链式重叠（`capBody = -1.43` px；原版静止外展 `zRot = +0.08` 时 `(1, -2, 0)` 亦在 `-3.84`）。空闲 `body.zRot`（`±0.015` rad）使旋转躯干空间 `shaftBodyRot` 最小为 `-0.0901` px（Aria）/ `-0.0291` px（Ember）；部分情绪向挥手侧微倾头部时水平过线处存在 `-0.003` 至 `-0.063` px 亚像素接触。
   - 多怪场景中，若第 2 只敌对怪恰好在第 1 只清空目标后、`CompanionTargetGoal` 接管前的 1–2 tick 空窗内死亡，`MOOD_ALERT` 会等待下一次目标切换或显式 `setMoodState` 才会重置。
   - 眨眼节拍已在 `PoseDelta.blinkAmount()` 就绪（3–6 秒间隔、`~0.14s` 时长），未改动 `aria_companion.png` / `ember_field.png` 以保护现有 UV 不变量。
2. **需在图形化 Minecraft `1.21.1` 客户端目视/听觉确认**：
   - 60fps 下 Aria/Lyra 与 Ember 的呼吸、头部平滑、外展挥手（站立/行走/左右手/提前取消淡出）、Ember 5 个松散发簇与天线杆微摆动、游泳/鞘翅头部俯仰、空闲环视及 `alert_stance` 过渡观感。
   - 受击/死亡原版 `PLAYER_HURT` / `PLAYER_DEATH` 听感，以及挂载 `.ogg` 语音资源包后的 3D 空间语音回放、音量（`0.85F`）与音高微扰（`0.97–1.03`）。
