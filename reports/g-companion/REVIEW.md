# G-Companion 独立审稿与复验报告（`REVIEW.md`）

## Wave 2 Follow-up — Pending 本地反馈、跨模组伤害封顶与指令去重独立审查（`g-companion/pending-feedback-damage-cap`）

- **审查角色**：独立 QA 与审查员 `qa-tester` + 协调者 `coordinator` 独立复验
- **基线与分支**：`origin/main` @ `c998cc1a03e74fc49f5bd06590e69e192029f4d2`（含 PR #16 `7da6e8fc`）-> `g-companion/pending-feedback-damage-cap`
- **终审结论**：**PASS — 0 阻断项（P0/P1），0 禁止文件改动**；基线复现、基线 2,000 击必败复现、全量单测、20/20 连续无头 GameTest 与生产 JAR 字节码/隔离核查全部通过。

### 3.1 文件所有权与并发合并安全审计
- **授权生产文件（6/6 合规）**：
  1. `mod/src/main/java/com/aria/companion/client/dialogue/DialogueViewState.java`：**0 行 import 改动**，仅修改 `onReplyReceived`（L325–365）与 `onError`（L398–435），基于明确桥接字段（`mode == "local_command"`、带 `local-`/`act-local-` 的 `offline_fallback`、`errorCode == "companion_absent"`）识别本地控制结果，绝不匹配文本。
  2. `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java`：公开 `MAX_HOSTILE_DAMAGE_PER_HIT = 4.0F` 并新增 `appliedActionCount`/`getAppliedActionCount()`，零客户端引用。
  3. `mod/src/main/java/com/aria/companion/game/GameEventCapture.java`：**0 行 import 改动**，知识采集代码 **0 改动**；`register(IEventBus)` 末尾新增 1 行 `EventPriority.LOWEST` `onLivingDamagePre` 注册，处理方法紧跟 `executeCharacterSet`（L1141–1156），全部使用 FQN 且非同伴实体立即返回；修改 `executeSummon`/`executeFollow`/`executeStay`/`executeMute`/`executeStatus` 与 `LiveGameThreadBridge.summonOrCallCompanion`；**透明附注**：同步更新 `onPlayerChangedDimension`（L499–504）与 `onPlayerRespawn`（L518–523）两处 Team G 自有 `message.aria.no_safe_landing` 调用传入 `%s` 角色名参数，避免因 lang 键引入 `%s` 导致切维/重生输出字面 `"%s"`。
  4. `mod/src/main/java/com/aria/companion/bridge/AriaBridgeService.java`：**0 行 import 改动**，`dispatchTurnNative` **0 改动**；仅将 `enqueueCompanionControlEvent` 改为 `public` 并加空值/`NONE` 保护（+4/-1）。
  5. `mod/src/main/resources/assets/aria/lang/zh_cn.json` & `en_us.json`：精确仅修改契约 7 个键（各 52 键，UTF-8 JSON 校验通过），均以 `%s` 注入角色名，0 性别代词。
- **授权测试与报告文件（5/5 合规）**：`DialogueViewStateHonestFeedbackTest.java`、`ActiveCharacterAndPortTest.java`、`AriaCompanionBehaviorGameTests.java`（**`g01`–`g09` 含 `g05` 严格 0 行改动**，仅新增 `g10`、`g11`）、`reports/g-companion/HANDOFF.md`、`reports/g-companion/REVIEW.md`。
- **禁止文件与提交卫生核验**：`McRegistrationHooks.java`、`DialogueUiCallback.java`、`runtime/**`、`providers/**`、`planning/**`、`memory/**`、`tools/**`、`inventory/**`、其他 `client/**`、`mod/build.gradle`、`mod/gradle.properties`、根 `STATUS.md` 均 **0 改动**；自动刷新的 `reports/gametest/` 与 `reports/a-planning/run/` 已还原，`mod/.gametest_mods` 未加入追踪。

### 3.2 Wave 2 Follow-up 实测验证矩阵（JDK `21.0.13.1+2-LTS` + `env -u ARIA_LLM_API_KEY`）
| 验证项 | 命令与覆盖范围 | 实测结果 |
|---|---|---|
| **修改前基线复现** | `verifyJavaToolchain test --rerun-tasks` + `runGameTestServer`（`c998cc1a`） | **PASS** — `65` 类 / `587` 用例（`586` PASS / `1` opt-in SKIP）；`32 / 32` GameTests PASS（`8.171s`） |
| **基线 2,000 击复现** | 未改生产代码运行新增 `g10DamageCapHoldsAcrossTwoThousandZombieHits` | **复现 FAIL（符合预期）** — **`93 / 2000`（4.65%）** 命中扣血 `6.0F > 4.0F`（ApothicAttributes 5% × 1.5× 暴击穿透） |
| **修复后全量 JUnit + 构建** | `env -u ARIA_LLM_API_KEY ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon` | **PASS（46s）** — `65` 类 / **`590` 用例（589 PASS，0 FAIL，0 ERROR，1 SKIP）**，`BUILD SUCCESSFUL` |
| **修复后连续 20 次 GameTest** | `env -u ARIA_LLM_API_KEY ./gradlew runGameTestServer --no-daemon` × 20（`g05` 未改） | **20 / 20 PASS（680 / 680 用例，0 flake；40,000 / 40,000 次 Zombie 命中 `<= 4.0F`）** — Run 01–20 均 `34 / 34 PASS`（`8.211s`–`9.069s`） |
| **生产 JAR 与专用服隔离** | `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`（`1,470,656` 字节）字节码 + `javap -v` | **PASS** — 全部 `397` 个 `.class` 为 Java 21（`min_major=65, max_major=65`）；`0` test/GameTest 泄漏；全部 `370` 个 common/server 类 **`0`** 处 `net/minecraft/client` 引用 |

### 3.3 明确未验证项（需桌面客户端人工目视）
- 无 GUI 环境下未运行交互式 Minecraft 1.21.1 桌面客户端渲染与实时联网提问：AI 提问 `pending` 期间 UI 视觉过渡、`/aria` 聊天栏与 3D 头顶气泡渲染、以及真机暴击怪物实战观感仍标记为 `manual_unverified`（清单见 `HANDOFF.md` §3.5）。

---

## Wave 2 — 诚实反馈、可选角色与通用威胁规则独立审查（`g-companion/honest-feedback-active-character`）

- **审查角色**：独立 QA 与审查员 `qa-tester` + 协调者 `coordinator` 独立复验
- **基线与分支**：`origin/main` @ `50ca4915a064ae6b47c52970953cfa0ef8d6304c` -> `g-companion/honest-feedback-active-character`
- **终审结论**：**PASS — 0 阻断项（P0/P1），0 文件越界违例**；基线复现、全量单测、3 次连续无头 GameTest、生产 JAR 字节码与专用服隔离检查均已实测通过。

### 2.1 文件所有权与并发合并安全审计
- **授权生产文件（11/11 合规）**：
  1. `mod/src/main/java/com/aria/companion/protocol/ActiveCompanionPort.java`（新增，单方法 `activeCompanion(SessionContext)`，复用 `PlanningCompanionId`）
  2. `mod/src/main/java/com/aria/companion/game/ActiveCompanionRegistry.java`（新增，线程安全 `ConcurrentHashMap` 缓存与静态访问器）
  3. `mod/src/main/java/com/aria/companion/bridge/GameThreadBridge.java`（仅新增向后兼容默认方法 `activeCompanion(SessionContext)`）
  4. `mod/src/main/java/com/aria/companion/bridge/AriaBridgeService.java`：**0 行 import 改动**，**`dispatchTurnNative`（L593-695）0 改动**，全部 diff 严格限定在 `sendMessage` 直控分支、`issueLocalControl`、`handleTurnFailure` 直控回退、`pendingDirectLocalOutcome`、`deliverLocalDirectReply`、`applyDirectLocalActionAsync`、`enqueueCompanionControlEvent`；新增类型均使用 FQN
  5. `mod/src/main/java/com/aria/companion/client/dialogue/DialogueViewState.java`：仅修改 `submitDraft` 直控分支、`issueLocalControl`、`issueLocalControlInternal`，移除乐观确认条目/气泡与硬编码 `"Aria"`
  6. `mod/src/main/java/com/aria/companion/game/AriaWorldData.java`：新增 `OwnerCharacters` 持久化与旧存档兼容回落 `ARIA`
  7. `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java`：`DATA_CHARACTER_ID` 已在 `defineSynchedData` 注册（防客户端生成崩溃），NBT 持久化与同步齐全；`isProtectedFromAttack`（L494-496）改为 `!isActivelyHostileToProtected(mob, owner)` 且全部前置保护优先保留
  8. `mod/src/main/java/com/aria/companion/game/GameEventCapture.java`：**0 行 import 改动**，知识采集代码 **0 改动**；仅在 `onPlayerLoggedIn` / `onPlayerLoggedOut` 各加 1 行缓存维护，`onRegisterCommands` 注册 `/aria character`、`executeCharacterShow`/`executeCharacterSet` 紧跟 `executeStatus`、`LiveGameThreadBridge.activeCompanion` 紧跟 `showOverheadBubbleOnCompanion`，全程使用 FQN
  9. `mod/src/main/java/com/aria/companion/client/render/CompanionAppearanceResolver.java`：保留 `@OnlyIn(Dist.CLIENT)`，移除自定义名匹配，新优先级链完整
  10. `mod/src/main/resources/assets/aria/lang/zh_cn.json` & `en_us.json`：均仅在 `message.aria.no_safe_landing` 正后方插入 3 个 `message.aria.character_*` 键，未改动任何其他行
- **授权测试与报告文件（7/7 合规）**：
  - `EmberCompanionRendererTest.java`（仅更新解析器断言）、`AriaBridgeHonestFeedbackTest.java`（新建独立桥接测试类，未改动 `AriaBridgeServiceTest` / `AriaBridgeServiceNativeTest`）、`DialogueViewStateHonestFeedbackTest.java`（新建）、`ActiveCharacterAndPortTest.java`（新建）、`AriaCompanionBehaviorGameTests.java`（保留 `g01`–`g06`，新增 `g07`–`g09`）、`reports/g-companion/HANDOFF.md`、`reports/g-companion/REVIEW.md`。
- **禁止文件与提交卫生核验**：`McRegistrationHooks.java`、`DialogueUiCallback.java`、`runtime/**`、`providers/**`、`planning/**`、`memory/**`、`tools/**`、`inventory/**`、其他 `client/**`、`mod/build.gradle`、`mod/gradle.properties`、根 `STATUS.md` 均 **0 改动**；自动刷新的 `reports/gametest/` 与 `reports/a-planning/run/` 已还原，`mod/.gametest_mods` 未被追踪。

### 2.2 Wave 2 实测验证矩阵（JDK `21.0.13.1+2-LTS` + `env -u ARIA_LLM_API_KEY`）
| 验证项 | 命令与覆盖范围 | 实测结果 |
|---|---|---|
| **修改前基线复现** | `verifyJavaToolchain test --rerun-tasks` + `runGameTestServer`（未改 `50ca491`） | **PASS** — `53` 类 / `509 / 509` JUnit PASS；`26 / 26` GameTests PASS（`7.241s`） |
| **Wave 2 全量 JUnit + 构建** | `env -u ARIA_LLM_API_KEY ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon` | **PASS** — `56` 类 / **`520 / 520` tests PASS**（`0` fail / `0` error / `0` skip，净增 3 类 11 单测），`BUILD SUCCESSFUL` |
| **Wave 2 全量无头 GameTest** | `env -u ARIA_LLM_API_KEY ./gradlew runGameTestServer --no-daemon` | **PASS（3/3 连续稳定全绿：QA 2 次 + 协调者 1 次）** — 每次 **`29 / 29` PASS**（20 既有 + `g01`–`g09`，`7.949s` / `7.529s` / `8.019s`，`0` flake，`0` 云端 HTTP） |
| **生产 JAR 与专用服隔离** | `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`（`1,426,431` 字节）字节码 + `javap -v` | **PASS** — 全部 `387` 个 `.class` 均为 Java 21（`min_major=65, max_major=65`）；`0` 个 test / GameTest 类；全部 `360` 个 common/server 类 **`0`** 处 `net/minecraft/client` 引用 |

### 2.3 明确未验证项与保留边界
- **未在真实图形桌面 Minecraft 1.21.1 客户端目视验证**（无 GUI 环境）：Ember 模型/贴图切换实机观感、`lyra` 回落模型与名牌显示、对话界面按钮/输入本地指令交互与 3D 头顶气泡渲染、保存重进视觉表现及 Wave 1 既有 GUI 人工核查项，均保留为 `manual_unverified`（清单见 `HANDOFF.md` §2.5）。
- **设计限定非缺陷项**：`ActiveCompanionPort` 尚未接入 `planning/`、提示词或云端 Provider（后续由 Team A / C 接线），故 AI 回复发言人暂维持 `"Aria"`；角色选择严格仅影响名称与外观，绝不改变指令受理或战斗行为。

---

## Wave 1 — 生产代码实现独立审查与复验（`g-companion/production-behavior-fixes`）

- **审查角色**：独立 QA 与代码审查员 `qa-tester` + 协调者 `coordinator` 独立复验
- **基线与分支**：`origin/main` @ `8de35b958ad7bbf936426f1842ce06e7b7536b90` -> `g-companion/production-behavior-fixes`
- **终审结论**：**PASS — 0 阻断项（P0/P1）**；所有自动构建、单测、24 项集成 GameTest 与生产 JAR 卫生检查均经 `qa-tester` 与 `coordinator` 双重实测通过。

### 1.1 Wave 1 范围、文件所有权与零重叠审查
- **授权修改生产文件（5/5 合规）**：
  1. `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java`（安全落点、防强加载、准星避让、离线回血冻结、存活无克隆迁移、安全护主战斗与双向误伤/药水保护）
  2. `mod/src/main/java/com/aria/companion/game/GameEventCapture.java`（仅限 `register`、`onPlayerLoggedIn`、`onPlayerLoggedOut`、`onPlayerChangedDimension`、`onPlayerRespawn`、`executeSummon`、`executeFollow`、`executeStay`、`LiveGameThreadBridge.summonOrCallCompanion`，未触碰注册表/配方/背包/探索/证据采集代码）
  3. `mod/src/main/java/com/aria/companion/protocol/ActionAllowlist.java`（中英文否定/禁止句式过滤、二级正则锚定、保护单独 `"别动"` 正向 `STAY`）
  4. `mod/src/main/resources/assets/aria/lang/zh_cn.json`（末尾仅追加 3 键）
  5. `mod/src/main/resources/assets/aria/lang/en_us.json`（末尾仅追加 3 键）
- **新增测试文件（3/3 合规）**：
  1. `mod/src/test/java/com/aria/companion/protocol/ActionAllowlistTest.java`（6 `@Test`）
  2. `mod/src/test/java/com/aria/companion/game/AriaCompanionSafeLandingUnitTest.java`（6 `@Test`）
  3. `mod/src/gametest/java/com/aria/companion/gametest/AriaCompanionBehaviorGameTests.java`（6 `@GameTest`，严格使用 `@GameTestHolder(AriaGameTestMod.MOD_ID)` + `@PrefixGameTestTemplate(false)` + `template = "empty"`，无需自定义 init script）
- **禁止目录与跨团队零重叠核验**：`mod/build.gradle`、`mod/gradle.properties`、`STATUS.md`、Team E 客户端渲染/资源（`AriaCompanionClientRenderer`、`McClientHooks`、`AriaClientMod`）、Team A/B/D 文件（`McRegistrationHooks`、`AriaBridgeService`、`JavaTurnRuntime`、`OpenAiCompatibleCloudProvider`、`SnapshotCapture`、`RuntimeRegistryAndRecipeCapture`、`tools/`、`inventory/`、`planning/`）均为 **0 改动**；由 18 个既有 GameTest 自动刷新的 5 个 `reports/gametest/*` 文件已在提交前通过 `git checkout -- reports/gametest/` 还原。

### 1.2 Wave 1 实测证据（全部使用 JDK `21.0.13.1` + `env -u ARIA_LLM_API_KEY`）
| 验证项 | 命令与覆盖范围 | 实测结果 |
|---|---|---|
| **全量 JUnit + 工具链 + 构建** | `env -u ARIA_LLM_API_KEY ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon` | **PASS** — `41` suites / **`364 / 364` tests PASS**（`0` fail / `0` error / `0` skip）；`ActionAllowlistTest` 6/6、`AriaCompanionSafeLandingUnitTest` 6/6 全通 |
| **全量 22 模组无头 GameTest** | `env -u ARIA_LLM_API_KEY ./gradlew runGameTestServer --no-daemon` | **PASS（4/4 次连续全绿：QA 3 次 + 协调者复验 1 次）** — 每次 **`24 / 24` PASS**（18 个既有测试 + 6 个新增 `AriaCompanionBehaviorGameTests` `g01`–`g06`，`6.69s`–`7.33s`，`0` flake，`0` 云端请求） |
| **生产 JAR 与专用服隔离** | `jar tf mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` + `javap -v` | **PASS** — `881K` JAR 含 **`0`** `gametest`/`.gametest_mods` 条目；`AriaCompanionEntity`、`GameEventCapture`、`ActionAllowlist` 全部 13 个类/内部类 **`0`** `net/minecraft/client` 引用 |
| **与设计记录一致性** | 对照 `decisions.md`（DEC-01/04/05）与 `combat/combat_audit.md`（D-2/D-3/D-4/D-5） | **PASS** — 零自主建房/合成/搬运、零情绪拒绝、零强加载区块、零硬核永久死亡、零 LLM 战斗/移动决策 |

### 1.3 Stage 3 审校期间发现并当场闭环的问题 + 非阻断观察
- **已当场修复的测试稳定性问题**：初次连续跑测发现若随机 GameTest 起点贴近区块边界（`z % 16 < 2`），侧翼落点偏移可能跨入非实体 tick 边界区块造成 ~12.5% 偶发抖动；`qa-tester` 通过 `chunkCenterBase(helper, ...)` 将 6 组测试区全部居中锚定至 GameTest 结构所在 `ChunkPos` 中心并加入 `tickCount` 实测断言，复测 4/4 次 24/24 全绿（`0` flake）。
- **非阻断观察（P2/P3，留待后续波次评估，不越界当前改动范围）**：
  1. `[P2]` 覆写 `addEffect(MobEffectInstance, Entity)` 已实证阻断所有原版主人喷溅与滞留药水云负面效果；若未来有第三方模组直接调用 `LivingEntity.forceAddEffect` 绕过 `addEffect`，再按需评估兼容；
  2. `[P2]` `AriaCompanionEntity` 尚未配置 `PathType.DANGER_FIRE`/`DAMAGE_FIRE` 寻路代价或主动逃离火海 Goal（已记入 `combat_audit.md` U-7）；
  3. `[P2]` 服务端 `/aria follow` 与 `/aria stay` 缺席时已诚实返回 `0` 与 `*_deferred_absent`，但客户端对话界面按钮经 `AriaBridgeService.issueLocalControl`（本轮禁止改动文件）仍沿用乐观气泡，留待下一波次对齐；
  4. `[P3]` `ActionAllowlist` 中文否定列表包含单字 `"别"`，因单独 `"别动"` 在否定检查前通过精确正则放行，当前全量正负用例无误杀；后续若扩展含 `"别"` 的新正向指令须复核优先级。

### 1.4 明确未验证项（严禁将 JUnit / 无头 GameTest 当作实机客户端通过）
- 当前环境无图形桌面，未运行交互式 Minecraft 1.21.1 桌面客户端。以下项目仍保持 `manual_unverified`，需在真机客户端按 [qa_acceptance_plan.md](qa/qa_acceptance_plan.md) §5.2 补测：
  - 单人 `ESC` 游戏暂停 30 秒冻结表现与客户端气泡壁钟一致性；
  - 第一人称视角准星遮挡观感、实体与隐藏盔甲/手持物渲染；
  - 低模拟距离下玩家真实走远触发的自然区块卸载与返程重载；
  - 鞘翅/乘船/坐骑高速移动观感、中文 IME 实时输入及“保存退出→重进存档”完整交互。

---

## Wave 0 归档审稿记录（原 `30363f3` 基线独立验证）

- **批次**：`G-Companion` — NPC 跟随、等待与战斗行为独立验证（基线 `30363f3fce92d64a106391eed2f660282293e095`）
- **终审签核状态**：**FINAL PASS**（Gate 1 全部 5 项微调 M-FIX-1、C-FIX-1/2、Q-FIX-1/2 + Gate 2 全部阻断项 P-FIX-1、BLK-1/2 与润色项 MIN-1/2/3 全部闭环）
- **Wave 0 实证摘要**：
  - 未修改 `30363f3` 基线无头 GameTest：**4 失败 / 1 通过**（实证 S1 危险块误判、S2 1×1 下半砖+熔岩强生/误传、S3 朝东落准星 `{2,0}`、S4 未加载坐标强加载；S5 0 云端通过）；
  - Wave 0 最小原型补丁后复测：**5/5 GameTest PASS**、**25 suites / 200 tests JUnit PASS**、`behavior-matrix.csv`（67 行）经 `check_matrix.py` **0 errors, 0 warnings**。
  - Wave 1 已将上述安全落点补丁正式集成至 `mod/src/main/`，并进一步落地了安全护主战斗、双向误伤与药水保护、离线回血冻结、`PlayerRespawnEvent` 无克隆迁移、`ActionAllowlist` 否定句修复与 `/aria follow`/`/aria stay` 缺席诚实反馈。
