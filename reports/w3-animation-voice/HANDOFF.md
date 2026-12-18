# Wave 3A Track 2 交接报告（Team E + Team G：程序化生命感动画、纯净人声音效与语音提示框架）

- **分支**：`e-g/living-animation-and-voice`
- **基线**：`origin/main` @ `efb9333fa5a2c6736ea4c4ee786d8d6b9224cfb9`
- **运行约束**：纯 Java Minecraft `1.21.1` / NeoForge `21.1.268`；全部动画、战斗状态与语音提示均在本地运行（`0` 云端 LLM 请求，`ARIA_LLM_API_KEY` 未设置）；不涉及任何自动农牧/挖矿/建造女仆机制；严守文件所有权边界（与 Track 1 及 Wave 3B 零重叠）。

---

## 1. 变更文件清单（共 14 个代码/资源/测试文件 + 本目录 2 份报告）

### 生产代码与资源（11 个文件）
| 文件 | 变更类型 | 职责摘要 |
| --- | --- | --- |
| `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java` | 修改 | 新增 10 个瞬态 `SynchedEntityData` 同步字段（不写入 NBT）、Wave 3B 动作/情绪/注视/对话专注/战斗忙碌 API、纯净原版人声覆写（`null` / `PLAYER_HURT` / `PLAYER_DEATH` / `SoundSource.NEUTRAL`）、`LookAtWorldPointGoal`、`STAY` 模式空闲环视及零云端微反应 |
| `mod/src/main/java/com/aria/companion/game/CompanionVoiceCue.java` | 新增 | 8 类语义语音提示枚举（`GREET`、`CURIOUS`、`CONFIRM`、`ALERT`、`WORRIED`、`COMBAT_START`、`COMBAT_DONE`、`HURT`）及冷却/战斗分类元数据 |
| `mod/src/main/java/com/aria/companion/game/AriaSounds.java` | 新增 | `DeferredRegister<SoundEvent>` 注册全部 `24`（`3 角色 × 8 提示`）`aria:voice.<char>.<cue>` 音效事件与查询辅助方法 |
| `mod/src/main/java/com/aria/companion/game/CompanionVoiceDispatcher.java` | 新增 | 线程安全 3D 空间语音分发器：全局 `3500ms` / 战斗类 `6000ms` / 单提示 `10000ms–12000ms` 节流、总开关/全局静音/按玩家静音/联动 `/aria mute` 静默模式、音量 `0.85F`、音高 `[0.97F, 1.03F]` |
| `mod/src/main/java/com/aria/companion/game/McRegistrationHooks.java` | 修改（仅 `+1/-0` 行） | 在 `registerCommon(...)` 中紧随 `AriaEntities.register(modEventBus);` 新增 1 行 `AriaSounds.register(modEventBus);` |
| `mod/src/main/resources/assets/aria/sounds.json` | 新增 | 为全部 24 个 `voice.<char>.<cue>` 事件声明 `{"sounds": []}`（无 `subtitle` 字段），保证无 `.ogg` 资产时客户端与服务端启动 0 告警、0 报错 |
| `mod/src/main/java/com/aria/companion/client/render/CompanionProceduralAnimator.java` | 新增（`@OnlyIn(Dist.CLIENT)`） | 纯 Java 无头可测程序化动画求值器：呼吸与移动衰减、`partialTick`-safe 指数头部平滑、5 类缓入缓出手势（含重复 nonce 重触发与持物/战斗保护）、非机械化空闲环视、7 种情绪与战斗/思考姿态、确定性眨眼节拍（不改动纹理）、Ember 头发/背包二次摆动、NaN/±Inf 钳制 |
| `mod/src/main/java/com/aria/companion/client/render/CompanionClientPoseState.java` | 新增（`@OnlyIn(Dist.CLIENT)`） | 有界 64 槽 LRU 按实体动画记忆与客户端思考状态静态钩子（`setClientThinking` / `isClientThinking`） |
| `mod/src/main/java/com/aria/companion/client/render/AriaHumanoidCompanionModel.java` | 新增（`@OnlyIn(Dist.CLIENT)`） | `PlayerModel<AriaCompanionEntity>` 纤细模型子类，将程序化动画叠加到 Aria / Lyra，并在每帧严格同步全部 6 个外层部件（`hat`、`jacket`、`leftSleeve`、`rightSleeve`、`leftPants`、`rightPants`） |
| `mod/src/main/java/com/aria/companion/client/render/EmberCompanionModel.java` | 修改（`@OnlyIn(Dist.CLIENT)`） | 完整保留 61 方块 / 3868 纹理像素 / 22 部件树及 8 参 `applyPose(...)` 防穿模不变量；在 `setupAnim` 与无头 `applyProceduralPose` 中叠加呼吸、平滑注视、手势、头发/背包微摆动，并保留近战挥击与 `hat` 同步 |
| `mod/src/main/java/com/aria/companion/game/AriaCompanionClientRenderer.java` | 修改（`@OnlyIn(Dist.CLIENT)`） | 将 `ariaModel` 切换为 `AriaHumanoidCompanionModel`（保持 `getAriaModel()` 返回 `PlayerModel<AriaCompanionEntity>`），新增 `setClientThinking`/`isClientThinking` 转发，完整保留 `MobRenderer`、`VISUAL_ARMOR_SUPPRESSED = true`、`EMBER_RENDER_SCALE = 0.9375F` 及仅挂载 `ItemInHandLayer` |

### 自动化测试（3 个新增测试文件）
- `mod/src/test/java/com/aria/companion/client/render/CompanionProceduralAnimatorTest.java`（11 项无头单测）
- `mod/src/test/java/com/aria/companion/game/AriaSoundsAndVoiceDispatcherTest.java`（6 项无头单测）
- `mod/src/gametest/java/com/aria/companion/gametest/Wave3AAnimationAndVoiceGameTests.java`（3 项 NeoForge 服务端 GameTest）

---

## 2. 给 Wave 3B 的稳定集成接口

### 2.1 `AriaCompanionEntity` 服务端调用与双端同步 API
所有常量与方法均位于 `com.aria.companion.game.AriaCompanionEntity`（common-safe，无客户端依赖），且协议键字符串直接对齐：
- **手势键常量**：`GESTURE_NONE` (`"none"`)、`GESTURE_NOD` (`"nod"`)、`GESTURE_HEAD_TILT` (`"head_tilt"`)、`GESTURE_WAVE` (`"wave"`)、`GESTURE_LOOK_TARGET` (`"look_target"`)、`GESTURE_ALERT_STANCE` (`"alert_stance"`)
- **情绪键常量**：`MOOD_CALM` (`"calm"`)、`MOOD_CURIOUS` (`"curious"`)、`MOOD_HAPPY` (`"happy"`)、`MOOD_WORRIED` (`"worried"`)、`MOOD_ALERT` (`"alert"`)、`MOOD_SURPRISED` (`"surprised"`)、`MOOD_FOCUSED` (`"focused"`)
- **服务端写入接口**：
  - `triggerGesture(String gestureId, int durationTicks)`：持续时间钳制于 `[4, 200]` ticks；每次有效触发都会单调递增 `gestureTriggerNonce`，因此连续两次 `"nod"` 也能在客户端可靠重触发；到期自动归零为 `"none"`。
  - `setMoodState(String moodId)`：非法值回退为 `"calm"`。
  - `lookAtWorldPoint(double x, double y, double z, int durationTicks)` / `lookAtEntityBriefly(Entity target, int durationTicks)` / `clearLookTarget()`：持续时间钳制于 `[10, 240]` ticks（默认 `DEFAULT_LOOK_TARGET_TICKS = 100`）；服务端通过 `LookAtWorldPointGoal` 同步转向并自动到期清除。
  - `setDialogueFocused(boolean focused)`：对话开启时轻柔朝向主人；若主人离线、死亡、切维度或距离超过 `16` 格会自动清除。
- **双端（服务端 & 客户端）只读接口**：
  - **`boolean isBusyInCombat()`**：Wave 3B 右键拦截可直接读取！当前存在存活敌对目标 **或** 距上次敌对受击/攻击未满 `60` ticks（`COMBAT_BUSY_LINGER_TICKS`，约 3 秒）时返回 `true`，通过 `DATA_BUSY_IN_COMBAT` 实时同步到客户端。
  - `getActiveGestureId()`、`getGestureTriggerNonce()`、`getGestureDurationTicks()`、`getActiveMoodId()`、`hasLookTarget()`、`getLookTargetX/Y/Z()`、`isDialogueFocused()`。
- **NBT 洁净保证**：上述 10 个同步字段均为瞬态表现状态，**不写入** `addAdditionalSaveData`，读档后自动重置为平静默认值。

### 2.2 客户端“思考中”动画钩子（Wave 3B 对话等待态）
- 在 `Dist.CLIENT` 上调用 `AriaCompanionClientRenderer.setClientThinking(true)`（或 `CompanionClientPoseState.setClientThinking(true)`），待回复到达/取消时设回 `false`；非战斗状态下旅伴会呈现出轻微好奇歪头倾听姿态。

### 2.3 自动零云端微反应与触发时机
- **召唤 / 召回成功**：`wave`（22 ticks）+ `CompanionVoiceCue.GREET`
- **应用 `FOLLOW` / `STAY`**：朝向主人 + `nod`（16 ticks）+ `CompanionVoiceCue.CONFIRM`
- **进入战斗（锁定敌对目标）**：情绪转 `alert` + `CompanionVoiceCue.COMBAT_START`
- **受到敌对伤害**：刷新 `isBusyInCombat()` 60-tick 窗口 + `CompanionVoiceCue.HURT`（受战斗冷却节流，连击不刷屏）
- **击败当前敌对目标**：`nod`（18 ticks）+ `alert -> calm` + `CompanionVoiceCue.COMBAT_DONE`
- **Wave 3B 额外提示**：若 Wave 3B 在打开对话或播报主动提醒时希望播放 `GREET` / `CURIOUS` / `ALERT` / `WORRIED` 语音，只需在服务端调用 `CompanionVoiceDispatcher.playCue(companion, CompanionVoiceCue.<CUE>)`，冷却与 `/aria mute` 静音均已自动处理。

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
   - 统计：**81 个测试类 / 763 个用例（761 PASS，2 opt-in SKIP，0 FAIL，0 ERROR）**
   - 关键新增与回归套件：`CompanionProceduralAnimatorTest` **11/11**、`AriaSoundsAndVoiceDispatcherTest` **6/6**、`EmberCompanionRendererTest` **9/9**、`ClientRenderDistIsolationTest` **4/4**。

2. **全量 NeoForge Headless GameTest**：
   ```bash
   cd mod && env -u ARIA_LLM_API_KEY -u ARIA_UPDATE_GOLDENS -u ARIA_EXTERNAL_LIVE_SMOKE ./gradlew runGameTestServer --no-daemon
   ```
   - 结果：**BUILD SUCCESSFUL**（34s），**42/42 PASS**（39 既有 + 3 新增 Wave 3A：`w3a01`、`w3a02`、`w3a03`），耗时 `14.62 s`。
   - 日志审计：**0** 条提及 `aria:voice`、`sounds.json`、`Missing sound`、`Missing subtitle` 或含 `aria` 的 `WARN`/`ERROR`。

3. **生产 JAR 卫生与专用服字节码隔离审计**：
   - 目标：`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`（`1,937,949` bytes，`568` entries，`535` classes）
   - 核验：`535/535` class 均为 Java 21 (`major == 65`)；`0` 个 `gametest` / `*Test.class` 泄漏；`assets/aria/sounds.json` 已正确打入；全量 `500` 个 common/server 类字节码中 **`0`** 处引用 `net/minecraft/client/` 或 `com/aria/companion/client/render/`。

---

## 5. 未经实机验证的边界（需在图形化 Minecraft `1.21.1` 客户端目视/听觉确认）

以下项目无法仅通过无头 JUnit 和 `GameTestServer` 证明，需在真实图形化 Minecraft `1.21.1` NeoForge 客户端中抽检：
1. **60fps 视觉观感与手感**：Aria/Lyra 纤细模型与 Ember 3D 模型的呼吸幅度、头部平滑阻尼、`nod`/`head_tilt`/`wave`/`look_target`/`alert_stance` 过渡自然度、`STAY` 模式下空闲环视节奏、持剑/近战挥击时手部与外层袖套/道具无穿模。
2. **实际扬声器音频表现**：受击/死亡播放原版 `PLAYER_HURT` / `PLAYER_DEATH`（无僵尸/怪物音效），以及在加载测试 `.ogg` 资源包后 3D 空间语音定位、音量（`0.85F`）与音高微扰（`0.97–1.03`）听感。
3. **眨眼渲染钩子说明**：为了绝对不破坏 `aria_companion.png` / `ember_field.png` 现有纹理及 61 方块 / 3868 像素 UV 不变量，本轮已完成确定性眨眼节拍求值（`PoseDelta.blinkAmount()`，3–6 秒间隔、`~0.14s` 闭合时长），供后续专门的美术眼睑层或着色器阶段直接消费，当前未改动任何 PNG 贴图。
