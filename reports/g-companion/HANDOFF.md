# Aria G-Companion 交接文档（`HANDOFF.md`）

## Wave 1 — 生产代码落地与全量回归交接（`g-companion/production-behavior-fixes`）

### 1.1 分支、基线与隔离边界
- **团队与批次**：Team G — Companion Behavior（Wave 1 Production Implementation）
- **仓库与分支**：`https://github.com/wzy-782/aria` 分支 `g-companion/production-behavior-fixes`（基于 `origin/main` @ `8de35b958ad7bbf936426f1842ce06e7b7536b90` 在独立隔离克隆中开发）
- **工具链**：Minecraft `1.21.1` / NeoForge `21.1.268` / JDK `21.0.13.1`（Eclipse Temurin），纯 Java 发行，全程 `env -u ARIA_LLM_API_KEY`，`0` 云端请求
- **文件边界与零重叠确认**：
  - 仅修改授权生产文件（`AriaCompanionEntity.java`、`GameEventCapture.java`、`ActionAllowlist.java`、`zh_cn.json`、`en_us.json`）、新增测试（`ActionAllowlistTest.java`、`AriaCompanionSafeLandingUnitTest.java`、`AriaCompanionBehaviorGameTests.java`）与本目录交接/审稿文档（`reports/g-companion/HANDOFF.md`、`REVIEW.md`）；
  - 未改动 `AriaCompanionClientRenderer.java`、`McClientHooks.java`、`AriaClientMod.java`、贴图/模型、`McRegistrationHooks.java`、`AriaBridgeService.java`、`JavaTurnRuntime.java`、`OpenAiCompatibleCloudProvider.java`、`SnapshotCapture.java`、`RuntimeRegistryAndRecipeCapture.java`、`tools/`、`inventory/`、`planning/`、`mod/build.gradle`、`mod/gradle.properties`、`STATUS.md` 及 `reports/gametest/*`；
  - 保持所有公共签名向后兼容（`getCompanionMode`、`getOwnerUuid`、`getOverheadBubbleText`、`findSafePositionNear`、`isSafeStandPos`、`summonOrRecall`、`applyAction`、`findOrDeduplicateCompanion` 与 2 参 `SummonResult` 兼容构造器），公共类零 `net.minecraft.client.*` 引用。

### 1.2 Wave 1 生产实现清单
| 文件路径 | 核心落地内容 |
|---|---|
| `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java` | ① **安全落点与防强加载**：`isSafeStandPos` 前置 `isInWorldBounds && isLoaded`（零强加载），拒绝岩浆块/火/灵魂火/营火/仙人掌/滴水石锥/凋零玫瑰/细雪/甜浆果丛/传送门/熔岩/蜘蛛网/流体并校验真实 `0.6×1.8` `AABB`；`findSafePositionNearSafe` 优先侧翼/侧后避让玩家准星正中，无安全点返回 `Optional.empty()` 绝不回退 `player.position()`；`SummonResult` 增补 `safeSpotFound`。② **离线冻结与存活迁移**：`tick()` 每 40 ticks 被动回血增加 `resolveOnlineOwner() != null` 门禁（真实主人离线冻结回血；对无头 `GameTest` 专用的 `FakePlayer` 维护受控弱引用并随登出/换主清理）；新增 `relocateSurvivingCompanion` 仅迁移已加载存活实体（保留 UUID/残血/模式、绝不克隆）。③ **安全护主战斗与双向误伤/药水保护**：新增 `Attributes.ATTACK_DAMAGE = 5.0D`、`CompanionMeleeAttackGoal`（优先级 1，优于 `FollowOwnerGoal`）与 `CompanionTargetGoal`；`FOLLOW` 在主人 `14.0` 格牵引半径内护主+自卫（超距/失活立即清目标返主），`STAY` 暂停索敌追击且切入立即清目标停导航，`IDLE` 仅 `8.0` 格内直接受敌怪攻击自卫；`setTarget` 与 `doHurtTarget` 双重拦截保护主人、其他玩家、其他旅伴、村民、所有已驯服生物/坐骑、玩家造铁傀儡、被动生物、冷静中立生物（狼/铁傀儡/末影人/僵尸猪灵/蜜蜂/羊驼/北极熊等）、冷静猪灵及白昼未仇恨蜘蛛；`hurt()` 递归校验 `getEntity()`/`getDirectEntity()`（覆盖 `TraceableEntity`/`OwnableEntity`/已驯服坐骑）阻断主人直/间接误伤，保留 `BYPASSES_INVULNERABILITY` 与 `4.0F` 限伤；覆写 `addEffect(MobEffectInstance, Entity)` 阻断归属主人的有害喷溅药水（`ThrownPotion`）与滞留药水云（`AreaEffectCloud`），保留增益药水与敌怪负面效果。 |
| `mod/src/main/java/com/aria/companion/game/GameEventCapture.java` | 仅改旅伴生命周期与指令段：① 注册 `PlayerEvent.PlayerRespawnEvent` -> `onPlayerRespawn`；`onPlayerRespawn` 与 `onPlayerChangedDimension` 在 `FOLLOW` 下改用 `relocateSurvivingCompanion`（无克隆、无安全点发 `message.aria.no_safe_landing`）；② `onPlayerLoggedIn` 无安全点写延迟日志，`onPlayerLoggedOut` 清理假人弱引用；③ `executeSummon` 与 `LiveGameThreadBridge.summonOrCallCompanion` 遇无安全点发 `message.aria.no_safe_landing`；④ `executeFollow` / `executeStay` 检查 `applyAction` 返回值，旅伴缺席时不再克隆或触发 `issueLocalControl` 假成功气泡，改发 `message.aria.follow_deferred_absent` / `message.aria.stay_deferred_absent` 并返回 `0`。 |
| `mod/src/main/java/com/aria/companion/protocol/ActionAllowlist.java` | 修复 `detectDirectLocalCommand`：保留讨论句前置过滤与单独 `"别动"` 正向 `STAY` 指令；新增中英文否定/禁止/取消前置拦截（覆盖 `"别跟着我"`、`"不要现在跟我来"`、`"别现在跟我来"`、`"不用在这里等我"`、`"别待在这里"`、`"don't follow me"`、`"do not stay here"`、`"stop following me"` 等）；将二级正则补齐起止锚点并改为 `.matches()`。 |
| `mod/src/main/resources/assets/aria/lang/zh_cn.json` & `en_us.json` | 末尾仅追加 3 个键：`message.aria.no_safe_landing`、`message.aria.follow_deferred_absent`、`message.aria.stay_deferred_absent`（各 49 键，UTF-8 JSON 校验通过）。 |
| `mod/src/test/java/com/aria/companion/protocol/ActionAllowlistTest.java` | 新增 6 组 JUnit 测试：中英文正向 `FOLLOW`/`STAY`（含单独 `"别动"`）、全量否定/禁止句式、讨论句过滤、空/无关输入与 `validate()` 边界。 |
| `mod/src/test/java/com/aria/companion/game/AriaCompanionSafeLandingUnitTest.java` | 新增 6 组 JUnit 测试：8 方向侧翼优先与准星后置、`0/NaN/Infinity`/null 边界、`0.6×1.8` 站立盒精度、危险地面/占用方块分类、`SummonResult` 兼容构造器与无 Key `JAVA_LIVE` `0` 云端请求。 |
| `mod/src/gametest/java/com/aria/companion/gametest/AriaCompanionBehaviorGameTests.java` | 新增 6 组集成 NeoForge `@GameTest`（`g01`–`g06`，采用 `@GameTestHolder(AriaGameTestMod.MOD_ID)` + `@PrefixGameTestTemplate(false)` + `template = "empty"`，无需自定义 init script），随标准 `runGameTestServer` 与既有 18 个测试一并运行。 |

### 1.3 Wave 1 实际执行的命令与结果（独立 QA + 协调者双重复验）
| 序号 | 执行命令 | 实测结果 | 验证层级 |
|---|---|---|---|
| 1 | `env -u ARIA_LLM_API_KEY ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon` | **PASS**（JDK `21.0.13.1`；**41 suites / 364/364 tests PASS**，`0` fail / `0` error / `0` skip，含 `ActionAllowlistTest` 6/6、`AriaCompanionSafeLandingUnitTest` 6/6；`BUILD SUCCESSFUL`） | `unit_test` + 构建 |
| 2 | `env -u ARIA_LLM_API_KEY ./gradlew runGameTestServer --no-daemon` | **PASS**（`qa-tester` 连续 3 次 + `coordinator` 独立复验 1 次，共 **4/4 次稳定全绿**，每次均为 **24/24 PASS** = 18 个既有 22 模组测试 + 6 个新增 `AriaCompanionBehaviorGameTests` `g01`–`g06`，`0` flake，`0` 云端请求；耗时 `6.69s`–`7.33s`） | `gametest`（无头实测） |
| 3 | `jar tf mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` + `javap -v` 字节码核查 | **PASS**（`881K` 生产 JAR 含 **`0`** `gametest`/`.gametest_mods` 条目；`AriaCompanionEntity`、`GameEventCapture`、`ActionAllowlist` 全部 13 个类/内部类 **`0`** `net/minecraft/client` 引用） | 打包与隔离检查 |
| 4 | `git checkout -- reports/gametest/` + `git status --short` | **PASS**（还原由既有 18 个 GameTest 自动刷新的 5 个非本团队报告文件，确保提交树 100% 仅含 Team G 文件） | 提交卫生 |

### 1.4 自动化验证 vs 实机桌面客户端未验证边界（诚实声明）
- **已由真实 JVM / 无头 NeoForge 21.1.268 实证**：安全落点 8 类危险方块拒绝、40t 零扣血、1×1 悬空熔岩拒回退、远距未加载坐标零强加载、朝东侧翼落点避准星、离线 80t 回血冻结、`relocateSurvivingCompanion` 保留 UUID/残血不克隆、`FOLLOW` 击杀锁定主人的 `Zombie`、冷静中立/村民/驯服宠 `0` 伤且 `doHurtTarget==false`、`STAY` 零追击（漂移 `0.0`）、主人近战/箭矢/喷溅药水/滞留药水云 `0` 伤且 `0` 负面效果、`/aria stay`/`/aria follow` 缺席诚实返回 `0` 与 `*_deferred_absent`、`/aria summon` 无安全点返回 `0` 与 `no_safe_landing`、负向中英文口令拦截，以及全流程 `0` 出站 HTTP 请求。
- **尚未实机验证（需交互式桌面 Minecraft 1.21.1 客户端人工核查）**：单人 `ESC` 暂停 30 秒体验、第一人称视角准星观感与实体/头顶气泡/隐藏盔甲渲染、低模拟距离玩家真实跑图触发的自然区块卸载、鞘翅/乘船高速移动观感、中文 IME 实时输入与“保存退出→重进存档”完整客户端流程（详见 [qa_acceptance_plan.md](qa/qa_acceptance_plan.md) §5.2）。

### 1.5 后续演进与下一步最小步骤（Wave 2 候选，本轮刻意不越界）
1. 在带 GUI 的 NeoForge 1.21.1 单人隔离测试存档中完成上述手工核查并回填结果；
2. 审阅并合并 PR（`g-companion/production-behavior-fixes` -> `main`）；
3. 后续按 [decisions.md](decisions.md) 推进 Wave 2 候选：木门自主开关（`setCanOpenDoors(true)` + `OpenDoorGoal`）与不可达寻路退避、`AriaBridgeService.issueLocalControl` 客户端 UI 缺席气泡一致性、实体区块重载首 tick 模式对齐、`STAY` 锚点避险归位、战斗路径火险 malus 及生命归零倒地救援状态机（`OQ-01`–`OQ-05`）。

---

## Wave 0 归档记录（行为独立验证与原型补丁，原 `30363f3` 基线）

### 1. 基线与隔离信息

- **批次名称**：`G-Companion` — NPC 跟随、等待与战斗行为独立验证
- **独立根目录**：`/home/wangziyi_google_com/G-Companion`（`input/` 只读，全部交付物仅位于 `output/`，构建与测试仅在 `scratch/` 内执行）
- **仓库基线提交**：`30363f3fce92d64a106391eed2f660282293e095`（`feat(java): complete J3 modpack data, inventory awareness, visibility and Phase 0 fixes`），检出于独立克隆 `/home/wangziyi_google_com/G-Companion/scratch/repo`
- **目标栈与工具链**：Minecraft `1.21.1` / NeoForge `21.1.268` / JDK `21.0.13.1`（只读引用 `/home/wangziyi_google_com/aria/.tools/jdk-21`），纯 Java 发行、0 Python/Node 运行时依赖、0 云端 Key
- **并发隔离核验**：全程未切换、重置或改写 Session A 工作树 `/home/wangziyi_google_com/aria`、共享 `STATUS.md`、构建文件或正式资产；未假设 J3.1 已合并；本轮补丁 4 个文件与 `/home/wangziyi_google_com/aria` 并发变更集（初查 93 文件，终审快照 238 文件）交集严格为 **0 重叠**

---

### 2. Wave 0 归档文件清单（21 个文件）

- 顶层汇总与验收：[behavior-matrix.csv](behavior-matrix.csv)（67 条，`cloud_requests_max=0`）、[decisions.md](decisions.md)（`DEC-01`–`DEC-07` 与 `OQ-01`–`OQ-09`）、[repro-commands.md](repro-commands.md)、[REVIEW.md](REVIEW.md)、[HANDOFF.md](HANDOFF.md)
- 原型补丁归档（Wave 1 已正式合入 `mod/src/main/`）：[0001-companion-safe-landing-and-gametests.patch](patches/0001-companion-safe-landing-and-gametests.patch)、[companion-gametest.init.gradle](patches/companion-gametest.init.gradle)、[patches/README.md](patches/README.md)
- 分域研究与验收：`move/`（[SAMPLE_move_case.md](move/SAMPLE_move_case.md)、[movement_audit.md](move/movement_audit.md)、[movement_scenarios.md](move/movement_scenarios.md)、[move_matrix.csv](move/move_matrix.csv)）、`combat/`（[SAMPLE_combat_case.md](combat/SAMPLE_combat_case.md)、[combat_audit.md](combat/combat_audit.md)、[combat_scenarios.md](combat/combat_scenarios.md)、[combat_matrix.csv](combat/combat_matrix.csv)）、`qa/`（[SAMPLE_qa_matrix.csv](qa/SAMPLE_qa_matrix.csv)、[SAMPLE_qa_notes.md](qa/SAMPLE_qa_notes.md)、[qa_acceptance_plan.md](qa/qa_acceptance_plan.md)、[qa_matrix.csv](qa/qa_matrix.csv)、[check_matrix.py](qa/check_matrix.py)）
