# Wave 3A Track 2 独立审查记录（REVIEW.md）

- **审查对象**：分支 `e-g/living-animation-and-voice`（基于 `origin/main` @ `efb9333fa5a2c6736ea4c4ee786d8d6b9224cfb9`）
- **独立审查人**：`qa-tester` + `coordinator` 复核
- **结论**：**PASS（无阻塞项）**

## 1. 文件所有权与零重叠审计
- **变更集合**：严格限定在契约授权的 14 个代码/资源/测试文件及本报告目录（`reports/w3-animation-voice/`），`0` 个越界改动：
  - `McRegistrationHooks.java`：严格 `+1/-0` 行（仅在 `registerCommon(...)` 增加 `AriaSounds.register(modEventBus);`）。
  - 禁止目录确认未改动：`protocol/**`、`providers/**`、`runtime/**`、`client/dialogue/**`、`game/GameEventCapture.java`、`game/GenericObjectPerceptionCapture.java`、`bridge/**`、`assets/aria/textures/**`、`assets/aria/lang/**`、`STATUS.md`、`README.md`、`TESTING.md`、`mod/build.gradle`。
  - 共享主工作树 `/home/wangziyi_google_com/aria` 确认未触碰；GameTest 自动重写的 `reports/gametest/` 与 `reports/a-planning/run/` 副产物已在提交前通过 `git checkout --` 清理，`mod/.gametest_mods` 未纳入暂存。

## 2. 专用服隔离与视觉不变量审计
- `ClientRenderDistIsolationTest` **4/4 PASS**：全部 7 个 `client/render/*.java`（含新增 3 个类）源码与编译字节码均声明 `@OnlyIn(Dist.CLIENT)`；全部 common/server 类（含 `AriaCompanionEntity`、`AriaSounds`、`CompanionVoiceCue`、`CompanionVoiceDispatcher`、`McRegistrationHooks`）源码与编译 JAR 字节码均为 `0` 客户端类引用。
- `EmberCompanionRendererTest` **9/9 PASS**：`EmberCompanionModel.createBodyLayer()` 0 行改动（61 cubes / 3868 opaque UV texels / 22 部件名），8 参 `applyPose(...)` 与所有防穿模钳制、`VISUAL_ARMOR_SUPPRESSED = true`、`EMBER_RENDER_SCALE = 0.9375F`、仅挂载 `ItemInHandLayer` 全部保持原样通过。

## 3. 审查中发现并已闭环的微调项
- **已修复**：初版 `CompanionProceduralAnimator` 仅在 `mood == alert/worried` 或显式 `GESTURE_ALERT_STANCE` 时输出戒备前倾与护卫臂姿；协调者复核后由 `anim-render-dev` 补充了 `busyInCombat && calm` 时的戒备姿态分支，并由 `qa-tester` 在 `CompanionProceduralAnimatorTest` 中增加回归断言通过。
- **已核验**：通过查阅 NeoForge `1.21.1` `SoundManager.java`、`SoundEngine.java`、`ComponentUtils.java` 源码确认 `sounds.json` 使用 `{"sounds": []}` 且省略 `subtitle` 可在启动/重载时产生 0 缺失音效/缺失字幕告警，无 `.ogg` 播放时走 `EMPTY_SOUND` 安全静默不崩溃。

## 4. 实测证据与未验证项区分
- **自动化已证**：JUnit **81 类 / 763 用例（761 PASS，2 opt-in SKIP，0 FAIL）**；NeoForge `runGameTestServer` **42/42 PASS**（39 既有 + 3 新增）；生产 JAR `535/535` Java 21 洁净。
- **尚未实机目视/听觉验证**：真实 OpenGL 客户端下的 60fps 动作观感、近战持物动态视觉及挂载第三方 `.ogg` 语音资源包后的实际声音回放（已明确列入 `HANDOFF.md` 第 5 节）。
