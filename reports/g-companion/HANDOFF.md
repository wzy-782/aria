# Aria G-Companion 交接文档（`HANDOFF.md`）

## Wave 2 Follow-up — Pending 本地反馈、跨模组伤害封顶与指令去重交接（`g-companion/pending-feedback-damage-cap`）

### 3.1 分支、基线与隔离边界
- **团队与批次**：Team G — Companion Behavior（Wave 2 Follow-up: feedback while a question is pending, damage cap that holds with other mods, character name in command messages, single-apply `/aria follow|stay`）
- **仓库与分支**：`https://github.com/wzy-782/aria` 分支 `g-companion/pending-feedback-damage-cap`（基于 `origin/main` @ `c998cc1a03e74fc49f5bd06590e69e192029f4d2` 在独立隔离克隆中开发；已确认 `7da6e8fc741cb82dfd786448cfb6534ec2562b6c`（PR #16）为其祖先；推送前已 `git fetch origin && git merge --no-edit origin/main`，无 rebase）
- **修改前基线复现**：
  - JUnit：**65 测试类 / 587 用例（586 PASS，0 FAIL，0 ERROR，1 opt-in 真模型 SKIP）**
  - GameTests：**32 / 32 PASS**（`8.171s`）
  - **2,000 次 Zombie 15.0 伤害基线失败实证（修改生产代码前）**：仅新增 `g10DamageCapHoldsAcrossTwoThousandZombieHits` 后运行 `runGameTestServer`，32/33 通过，仅 `g10` 稳定失败——**`93 / 2000`（4.65%）**次命中扣血超过 `4.0F`（全部为 **`6.0F`**，`withinCap<=4.0 = 1907`）。经反编译 NeoForge 21.1.268 `LivingEntity.java` 与 `ApothicAttributes-1.21.1-2.11.0.jar` 字节码确认根因：`dev.shadowsoffire.apothic_attributes.impl.AttributeEvents.apothCriticalStrike` 监听 `LivingIncomingDamageEvent`，在 `AriaCompanionEntity.hurt()` 将输入夹紧至 `4.0F` 后再按默认 5% `CRIT_CHANCE` × 1.5× `CRIT_DAMAGE` 将伤害改写为 `6.0F`。
- **工具链与云端约束**：Minecraft `1.21.1` / NeoForge `21.1.268` / JDK `21.0.13.1+2-LTS`（Eclipse Temurin），纯 Java 发行，全程 `env -u ARIA_LLM_API_KEY`，全部本地指令/角色切换/战斗行为保持 **`0` 次云端 HTTP 请求**。

### 3.2 Wave 2 Follow-up 生产实现清单（6 个生产文件，全部修改）
| 文件路径 | 核心落地内容 |
|---|---|
| `mod/src/main/java/com/aria/companion/client/dialogue/DialogueViewState.java` | 仅修改 `onReplyReceived`（L325–365）与 `onError`（L398–435），`0` 新增方法、`0` import 改动。**明确识别标识（绝不匹配消息文本）**：① 本地控制回复识别为 `reply.mode` 为 `"local_command"`，或 `reply.mode` 为 `"offline_fallback"` 且（`requestId` 以 `"local-"` 开头或 `reply.action.actionId` 以 `"act-local-"` 开头）；② 本地控制缺席错误识别为 `errorCode` 等于 `"companion_absent"`。继续前置执行 `sessionEnded`、`currentSession.matches` 与 `cancelledRequestIds` 守卫（取消/旧会话/已结束会话仍全部丢弃）；本地控制结果在 AI 提问 `pending` 期间不被过滤且不结束 `pending`、不清空 `activeRequestId`/`lastSent*`、不恢复 `draftInput`、不覆盖连接状态，待后续 AI 回答抵达后正常结束 `pending`。 |
| `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java` | 公开 `public static final float MAX_HOSTILE_DAMAGE_PER_HIT = 4.0F;` 并在 `hurt()` 使用；新增内存计数 `appliedActionCount` / `getAppliedActionCount()` 供实测校验 `/aria follow|stay` 精确单次生效。所有既有主人免伤、环境免疫、`BYPASSES_INVULNERABILITY`、护主/通用威胁判定与角色同步均完整保留。 |
| `mod/src/main/java/com/aria/companion/game/GameEventCapture.java` | `0` import 改动、`0` 重排、知识采集代码 `0` 改动。① 在 `register(IEventBus)` 末尾新增 1 行 `gameEventBus.addListener(EventPriority.LOWEST, this::onLivingDamagePre);`，并在 `executeCharacterSet` 正后方新增 `onLivingDamagePre`（使用 FQN `LivingDamageEvent.Pre` / `DamageTypeTags`，非 `AriaCompanionEntity` 立即返回）：挂接 NeoForge 21.1.268 `LivingEntity.actuallyHurt` 在护甲/抗性/附魔减伤与所有更高优先级模组事件之后、吸收与 `setHealth` 之前的最终公开钩子，放行 `BYPASSES_INVULNERABILITY`、二次兜底主人伤害 `0.0F`、将超过 `4.0F` 的伤害封顶回 `4.0F`（低于 `4.0F` 的护甲/抗性减伤保持不变）。② `executeSummon`、`executeFollow`、`executeStay`、`executeMute`、`executeStatus`、`LiveGameThreadBridge.summonOrCallCompanion` 全部传入当前活跃角色展示名（`%s`）；同步为同文件内 `onPlayerChangedDimension`（L501）与 `onPlayerRespawn`（L518）的 `message.aria.no_safe_landing` 补齐 `%s` 参数，防止切维/重生失败打印字面 `"%s"`。③ `executeFollow` / `executeStay` 移除对 `bridgeService.issueLocalControl(...)` 的二次调用：仅通过 `AriaCompanionEntity.applyAction` 单次生效、直接调用实体 `setOverheadBubble` 显示头顶气泡、调用 `bridgeService.enqueueCompanionControlEvent(session, action)` 单次入队控制事件、仅发 1 条聊天提示且向对话历史追加 `0` 条记录。 |
| `mod/src/main/java/com/aria/companion/bridge/AriaBridgeService.java` | 仅将 `enqueueCompanionControlEvent(SessionContext, AllowedActionType)` 改为 `public` 并增加空值/`NONE` 保护（+4/-1，`0` import 改动，`dispatchTurnNative` `0` 改动）。 |
| `mod/src/main/resources/assets/aria/lang/zh_cn.json` & `en_us.json` | 精确仅修改契约列出的 7 个键（`summoned`、`moved_to_player`、`follow_set`、`stay_set`、`no_safe_landing`、`follow_deferred_absent`、`stay_deferred_absent`），统一使用 `%s` 注入活跃角色名，移除全部性别代词（无 `她`/`他`/`her`/`him`/`she`/`he`）。 |

### 3.3 Wave 2 Follow-up 测试更新清单（3 个测试文件，`g05` 零改动）
- `mod/src/test/java/com/aria/companion/client/dialogue/DialogueViewStateHonestFeedbackTest.java`（6/6 PASS）：真实接线 `AriaBridgeService` + `DialogueViewState`，新增 AI 提问 `pending` 期间点击「跟我来」按钮（`APPLIED`）与输入 `"跟我来"`（`FAILED_UNAVAILABLE`）完整校验、Legacy `offline_fallback` 在 `pending` 期间放行本地回复、取消请求（含伪装 `offline_fallback`）及旧/已结束会话继续丢弃。
- `mod/src/test/java/com/aria/companion/game/ActiveCharacterAndPortTest.java`（3/3 PASS）：修正 L104–111 使 `save-one` 与 `save-two` 在切换前后始终持有不同角色（`EMBER -> ARIA -> EMBER` vs `LYRA`），确保跨存档串扰必败。
- `mod/src/gametest/java/com/aria/companion/gametest/AriaCompanionBehaviorGameTests.java`（保留 `g01`–`g09`，**`g05` 0 行改动**，新增 `g10`–`g11`）：
  - `g10DamageCapHoldsAcrossTwoThousandZombieHits`：2,000 次 Zombie `15.0F` 攻击 100% `<= 4.0F`，抗性 II 精确减伤至 `< 4.0F`（含实测触发 Apothic 1.5× 暴击后精确落于 `3.6F`），主人伤害 `0.0F`，`genericKill()` 不封顶；
  - `g11CommandCharacterNamesAndSingleApplyNoDialogueDuplicate`：切至 `Ember` 后验证全部 `/aria` 指令消息命名 `Ember` 且无性别代词；在场 `/aria follow` 与 `/aria stay` 精确单次生效（`appliedActionCount +1`）、设置实体同步气泡、记录型 `DialogueUiCallback` 收到 `0` 条对话回复、控制事件精确入队 `+1`。

### 3.4 Wave 2 Follow-up 实际执行的命令与结果
| 序号 | 执行命令 | 实测结果 | 验证层级 |
|---|---|---|---|
| 1 | `env -u ARIA_LLM_API_KEY ./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon`（修改前基线） | **PASS** — **65 类 / 587 用例（586 PASS，0 FAIL，0 ERROR，1 SKIP）** | 基线复现 |
| 2 | `env -u ARIA_LLM_API_KEY ./gradlew runGameTestServer --no-daemon`（修改前基线） | **PASS** — **32 / 32 GameTests PASS**（`8.171s`） | 基线复现 |
| 3 | `env -u ARIA_LLM_API_KEY ./gradlew runGameTestServer --no-daemon`（仅加 `g10` 未改生产代码） | **预期 FAIL（复现成功）** — 32/33 PASS，仅 `g10` 失败：**`93 / 2000` 次 Zombie 攻击打穿 4.0F 封顶（`maxRemoved = 6.0F`）** | 缺陷复现 |
| 4 | `env -u ARIA_LLM_API_KEY ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon`（最终） | **PASS（46s）** — JDK `21.0.13.1+2-LTS`；**65 类 / 590 用例（589 PASS，0 FAIL，0 ERROR，1 opt-in 真模型 SKIP）**，`BUILD SUCCESSFUL` | `unit_test` + 构建 |
| 5 | `env -u ARIA_LLM_API_KEY ./gradlew runGameTestServer --no-daemon` × **20 次连续运行**（`g05` 未改动） | **20 / 20 PASS（680 / 680 用例，0 flake；总计 40,000 / 40,000 次 Zombie 攻击 `<= 4.0F`）** — Run 01–20 均为 `34 / 34 PASS`（耗时 `8.211s`–`9.069s`，`0` 云端 HTTP） | 稳定性 `gametest` |
| 6 | `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` 字节码与隔离核查 | **PASS** — `1,470,656` 字节 / `428` 条目 / `397` 类全部为 Java 21（`min_major=65, max_major=65`）；**`0`** 个 test/GameTest 泄漏；`javap -v` 全量扫描全部 `370` 个 common/server 类 **`0`** 处 `net/minecraft/client` 引用 | 打包与隔离检查 |

### 3.5 自动化验证边界与待人工桌面客户端目视核查项
- **已由自动化 JUnit + 20 次无头 NeoForge 21.1.268 GameTest（含 ApothicAttributes 等 15 个模组）实证**：AI 提问 `pending` 期间本地控制回复与缺席错误正常展示且不干扰在途 AI 请求；取消/旧会话仍丢弃；40,000 次 Zombie 15.0F 攻击全部 `<= 4.0F` 且抗性 II 可减至 `< 4.0F`；`/aria summon|follow|stay|mute|status` 全量命名当前角色且无性别代词；`/aria follow|stay` 精确单次生效、显示同步气泡、单次入队控制事件且 0 对话面板重复条目。
- **诚实说明的已知模组边界**：若某第三方 Boss 同时附加多种额外元素属性攻击（如 ApothicAttributes `meleeDamageAttributes` 在 `LivingIncomingDamageEvent` 触发独立的 `fire_damage`/`cold_damage`/`current_hp_damage` 嵌套 `hurt()`），每一次独立的伤害事件均被严格封顶在 `<= 4.0F`；本项不试图合并同一 tick 内的多段独立元素伤害。
- **仍需在真实桌面 Minecraft 1.21.1 客户端人工目视确认**：
  1. 向云端模型发出耗时提问（界面显示「正在翻笔记想一想…」`pending` 状态）期间，点击「跟我来」或输入 `"跟我来"`：确认同伴在场/缺席的本地反馈立即出现且不取消在途提问，随后 AI 回答正常到达并结束 `pending`；
  2. 切换 `/aria character ember` 或 `lyra` 后，在客户端聊天栏与对话面板中复核 `/aria summon`、`J` 键呼唤、`/aria follow`、`/aria stay`、`/aria mute`、`/aria status` 的中英文文案角色名及 3D 头顶气泡观感（且 `/aria follow|stay` 不再在对话面板重复追加条目）；
  3. 在整合包环境中让带暴击词条的怪物攻击同伴，目视确认生命条单次扣血不超过 2 颗心（4.0 HP）。

---

## Wave 2 — 本地诚实反馈、可选角色与通用威胁判定交接（`g-companion/honest-feedback-active-character`）

### 2.1 分支、基线与隔离边界
- **团队与批次**：Team G — Companion Behavior（Wave 2: honest feedback, active character, generic threat rule）
- **仓库与分支**：`https://github.com/wzy-782/aria` 分支 `g-companion/honest-feedback-active-character`（基于 `origin/main` @ `50ca4915a064ae6b47c52970953cfa0ef8d6304c` 在独立隔离克隆中开发；推送前已 `git fetch origin && git merge origin/main`，无 rebase）
- **修改前基线复现**：**53 测试类 / 509 / 509 JUnit PASS** + **26 / 26 GameTests PASS**（`7.241s`，`0` fail / `0` error / `0` skip）
- **工具链与云端约束**：Minecraft `1.21.1` / NeoForge `21.1.268` / JDK `21.0.13.1+2-LTS`（Eclipse Temurin），纯 Java 发行，全程 `env -u ARIA_LLM_API_KEY`，全部本地指令/角色切换/战斗行为保持 **`0` 次云端 HTTP 请求**
- **跨团队零冲突边界**：
  - `AriaBridgeService.java` 与 `GameEventCapture.java` **0 行 import 改动、0 重排**，新增类型全部使用完全限定名（FQN）；`dispatchTurnNative`（Team A）与知识采集方法（Team H）**0 改动**；
  - `zh_cn.json` 与 `en_us.json` 仅在现有 `"message.aria.no_safe_landing"` 正后方插入 3 个新键（与 Team F 互不重叠）；
  - 未触碰 `McRegistrationHooks.java`、`DialogueUiCallback.java`、`AriaCompanionClientRenderer.java`、`CompanionAppearanceId.java`、`SettingsViewState.java`、`AriaSettingsScreen.java`、`runtime/**`、`providers/**`、`planning/**`、`memory/**`、`tools/**`、`inventory/**`、`mod/build.gradle` 或根 `STATUS.md`。

### 2.2 Wave 2 生产实现清单（11 个生产文件：9 修改 + 2 新增）
| 文件路径 | 核心落地内容 |
|---|---|
| `mod/src/main/java/com/aria/companion/protocol/ActiveCompanionPort.java`（新增） | 新增函数式接口 `ActiveCompanionPort`（单方法 `PlanningCompanionId activeCompanion(SessionContext session)` + `DEFAULT_ARIA` 常量），复用 `PlanningCompanionId`（不新建第二枚举），面向 Team A / C 暴露线程安全、非 null、可在非服务端线程读取的当前角色端口。 |
| `mod/src/main/java/com/aria/companion/game/ActiveCompanionRegistry.java`（新增） | 轻量线程安全缓存类，基于 `ConcurrentHashMap` 按归一化 `(saveId, ownerUuid)` 映射当前 `PlanningCompanionId`（缺省恒返回 `ARIA`，永不访问 `MinecraftServer`），提供静态访问器 `port()`、`getInstance()`、`resolve(...)`、`put(...)`、`clear(...)`、`clearOwner(...)`、`clearAll()`。 |
| `mod/src/main/java/com/aria/companion/bridge/GameThreadBridge.java` | 新增向后兼容默认方法 `default PlanningCompanionId activeCompanion(SessionContext session)`（默认 `ARIA`），供 `AriaBridgeService` 在本地回复/气泡中读取当前角色展示名，不破坏既有实现。 |
| `mod/src/main/java/com/aria/companion/bridge/AriaBridgeService.java` | 仅修改直控分支与本地回复相关方法（零 import 改动）：`sendMessage`、`issueLocalControl`、`handleTurnFailure` 直控回退、`deliverLocalDirectReply`、`applyDirectLocalActionAsync`、`enqueueCompanionControlEvent`。`applyDirectLocalActionAsync` 返回非阻塞 `CompletableFuture<ApplyOutcome>`（`NO_OP` 立即完成 `FAILED_UNAVAILABLE`，服务端线程与 UI 投递前双重校验会话新鲜度）；仅在服务端返回结果后按实情投递：`APPLIED` 精准投递 1 次回复+1 次 UI 气泡+1 次实体气泡+1 次控制事件（发言人取当前角色展示名）；`FAILED_UNAVAILABLE` 0 成功文本/0 气泡/0 控制事件，经 `onError(requestId, "companion_absent", ...)` 告知未生效及 `J` / `/aria summon` 呼唤方式；`REJECTED_STALE` 静默丢弃。Legacy 模式下 `handleTurnFailure` 复用 `sendMessage` 已派发的同一 `CompletableFuture`，避免重复执行且同样严格反映服务端结果。 |
| `mod/src/main/java/com/aria/companion/client/dialogue/DialogueViewState.java` | 仅修改 `submitDraft` 直控分支、`issueLocalControl`、`issueLocalControlInternal`：移除乐观自印 `"好，我跟着你。"` / `"行，我先在这儿等你。"`、乐观气泡及硬编码 `"Aria"`；先记录玩家输入回显与清空旧提示再派发 `port.issueLocalControl(action)`（同步场景下保持 `[PLAYER, ARIA/ERROR]` 顺序并保留 `onError` 写入的 `statusNotice`，派发失败时完整回滚回显与队列）。 |
| `mod/src/main/java/com/aria/companion/game/AriaWorldData.java` | 新增按 owner 持久化的 `OwnerCharacters` NBT 列表（存 `PlanningCompanionId.id()`：`aria` / `ember` / `lyra`），提供 `getActiveCharacter(UUID)` 与 `setActiveCharacter(UUID, PlanningCompanionId)`；旧存档无该字段时默认加载为 `ARIA`。 |
| `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java` | ① 新增同步字段 `DATA_CHARACTER_ID`（已在 `defineSynchedData` 正式注册，避免客户端生成崩溃）与 NBT 键 `CharacterId`，提供 `getActiveCharacter()` / `getCharacterId()` / `setActiveCharacter(...)`（同步更新名牌），在 `summonOrRecall`（召唤与召回）和 `enforceDuplicateGuard` 中以 `AriaWorldData` 为唯一真源对齐角色；旧实体 NBT 缺省回落 `ARIA`。② `isProtectedFromAttack` 中非 `Enemy` 且非 `NeutralMob` 的 `Mob` 分支改为 `return !isActivelyHostileToProtected(mob, owner);`（前置玩家/旅伴/村民/驯服与归属生物/玩家造铁傀儡/非 `Mob` 保护全部保持优先不变），兼容未适配的第三方模组敌对生物。 |
| `mod/src/main/java/com/aria/companion/game/GameEventCapture.java` | 仅修改允许范围（零 import 改动）：`onPlayerLoggedIn` / `onPlayerLoggedOut` 各加 1 行同步/清理 `ActiveCompanionRegistry`；`onRegisterCommands` 注册 `/aria character` 与 `/aria character <aria|ember|lyra>`；新增 `executeCharacterShow` / `executeCharacterSet`（在场同步实体数据与名牌，缺席诚实提示已保存并在下次 `/aria summon` 生效）；`LiveGameThreadBridge` 覆写 `activeCompanion(SessionContext)` 委托 `ActiveCompanionRegistry.resolve(session)`。 |
| `mod/src/main/java/com/aria/companion/client/render/CompanionAppearanceResolver.java` | 保留 `@OnlyIn(Dist.CLIENT)`；移除基于自定义名（`"Ember"` / `"艾姆柏"`）的匹配逻辑；优先级调整为：显式覆盖 -> JVM 参数 -> 实体同步角色 ID（`ember` -> `EMBER`，`lyra` / `aria` -> `ARIA`）-> 默认 `ARIA`。 |
| `mod/src/main/resources/assets/aria/lang/zh_cn.json` & `en_us.json` | 仅在 `"message.aria.no_safe_landing"` 后直接插入 3 个键：`message.aria.character_current`、`message.aria.character_switched`、`message.aria.character_switched_absent`（各 52 键，UTF-8 JSON 校验通过）。 |

### 2.3 Wave 2 新增/更新测试清单（5 个测试文件）
- `mod/src/test/java/com/aria/companion/bridge/AriaBridgeHonestFeedbackTest.java`（新增，5 `@Test`）：覆盖原生与 Legacy（含离线直控与 `handleTurnFailure` 回退）双运行时、异步队列非阻塞、`FAILED_UNAVAILABLE` / `APPLIED` / `REJECTED_STALE`、角色名（`Aria`/`Ember`/`Lyra`）与 `NO_OP` 桥。
- `mod/src/test/java/com/aria/companion/client/dialogue/DialogueViewStateHonestFeedbackTest.java`（新增，3 `@Test`）：真实接线 `DialogueViewState` + `AriaBridgeService`（异步与同步），验证输入命令与按钮结果到达前 0 成功条目/0 气泡、到达后精准 1 条且角色名准确、缺席/过时会话诚实处理。
- `mod/src/test/java/com/aria/companion/game/ActiveCharacterAndPortTest.java`（新增，3 `@Test`）：覆盖 `AriaWorldData` 角色 NBT 往返与旧存档默认 `ARIA`、`ActiveCompanionPort` / `ActiveCompanionRegistry` 切换/隔离/登出清理与 8 线程并发读写安全。
- `mod/src/test/java/com/aria/companion/client/render/EmberCompanionRendererTest.java`（仅更新解析器断言）：验证新优先级链、`lyra` 回落 `ARIA`、旧自定义名不再误命中。
- `mod/src/gametest/java/com/aria/companion/gametest/AriaCompanionBehaviorGameTests.java`（保留 `g01`–`g06`，新增 `g07`–`g09`）：
  - `g07TypedFollowHonestFeedbackWhenAbsentAndPresent`（缺席输入 `"跟我来"` 诚实报错、召唤 `Ember` 后输入 `"跟我来"` 精准 1 条 `Ember` 确认与气泡，0 云端 HTTP）；
  - `g08CharacterSwitchCommandPersistenceAndNextSummon`（`/aria character` 缺席保存+下次 `/aria summon` 生效、在场切 `lyra`/`ember` 实时改名与同步数据、实体 NBT 往返与无 `CharacterId` 旧 NBT 默认 `ARIA`）；
  - `g09GenericNonEnemyNonNeutralThreatRuleAndAllyProtection`（非 `Enemy` 非 `NeutralMob` 的 `Panda.Gene.AGGRESSIVE` 攻击主人时被 `FOLLOW` 旅伴击杀，同场冷静 `Panda.Gene.NORMAL`、`Villager`、驯服 `Wolf` 全程 0 伤害，无 API Key / 0 云端请求）。

### 2.4 Wave 2 实际执行的命令与结果（QA + 协调者独立复验）
| 序号 | 执行命令 | 实测结果 | 验证层级 |
|---|---|---|---|
| 1 | `env -u ARIA_LLM_API_KEY ./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon`（修改前基线） | **PASS** — **53 测试类 / 509 / 509 tests PASS**（`0` fail / `0` error / `0` skip） | 基线复现 |
| 2 | `env -u ARIA_LLM_API_KEY ./gradlew runGameTestServer --no-daemon`（修改前基线） | **PASS** — **26 / 26 GameTests PASS**（`7.241s`） | 基线复现 |
| 3 | `env -u ARIA_LLM_API_KEY ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon`（最终） | **PASS** — JDK `21.0.13.1+2-LTS`；**56 测试类 / 520 / 520 tests PASS**（`0` fail / `0` error / `0` skip，净增 3 类 11 单测；`BUILD SUCCESSFUL`） | `unit_test` + 构建 |
| 4 | `env -u ARIA_LLM_API_KEY ./gradlew runGameTestServer --no-daemon`（最终，QA 2 次 + 协调者 1 次） | **PASS（3/3 次连续全绿，0 flake）** — 每次均 **29 / 29 GameTests PASS**（20 既有 + `g01`–`g09`，耗时 `7.949s` / `7.529s` / `8.019s`，`0` 云端 HTTP） | `gametest`（无头实测） |
| 5 | `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` 字节码与隔离核查 | **PASS** — `1,426,431` 字节 / `418` 条目 / `387` 类全部为 Java 21（`major=65`，`0` 个 Java 22+ 类）；**`0`** 个 test / GameTest / `.gametest_mods` 泄漏；`javap -v` 全量扫描全部 `360` 个 common/server 类 **`0`** 处 `net/minecraft/client` 引用 | 打包与隔离检查 |

### 2.5 已知范围边界与后续对接说明（诚实声明）
- **AI 回复发言人尚未接入 `ActiveCompanionPort`（按 Wave 2 范围刻意不越界）**：`ActiveCompanionPort`（静态入口 `ActiveCompanionRegistry.port()`）已提供线程安全、非服务端线程可读的查询能力，但**本轮未接入 `planning/`、提示词或云端模型 Provider**（该接线归属后续 Team A 与 Team C 任务）。因此，当前**本地控制回复与头顶气泡**已使用当前角色展示名（`Aria` / `Ember` / `Lyra`），而**云端/AI 问答回复仍会以 `Aria` 发言**，直至 Team A / C 完成接线。
- **Lyra 专属 3D 模型尚未交付**：`/aria character lyra` 已完整持久化并在本地回复/名牌使用 `"Lyra"`，但渲染层当前按预期回落到 Aria 纤细模型，待后续美术资产落地后在 `CompanionAppearanceResolver` 接入即可。
- **自动化验证 vs 实机桌面 Minecraft 1.21.1 客户端人工目视清单**：
  - **已由自动化 JUnit + 无头 NeoForge 21.1.268 GameTest 实证**：异步/同步本地指令诚实反馈（原生 + Legacy `handleTurnFailure`）、缺席不产生假成功或假气泡、过时会话零投递、`/aria character` 缺席保存/在场切换/NBT 持久化、`ActiveCompanionPort` 并发安全、非 `Enemy`/非 `NeutralMob` 敌对生物拦截与友方/中立保护、以及全流程 `0` 云端 HTTP 请求与 Wave 1 全部既有行为无回归。
  - **仍需在真实桌面 Minecraft 1.21.1 客户端由人工目视确认**：
    1. 召唤同伴后执行 `/aria character ember`：确认实体外观立即切换为 Ember 3D 模型与 `ember_field.png` 贴图、名牌显示 `Ember`、无渲染崩溃或姿态错位；
    2. 执行 `/aria character lyra`：确认名牌变为 `Lyra` 且外观安全回落为 Aria 模型；切回 `/aria character aria` 恢复 Aria 模型与名牌；
    3. 退出存档再重新进入：确认角色选择、实体外观与名牌跨重载保持一致；
    4. 打开私密对话面板点击「跟我来」「在这里等我」或直接输入 `"跟我来"`：分别在同伴在场（检查当前角色名发言人、单条不重复、3D 头顶气泡观感）与同伴未召唤/远处未加载（检查仅出现诚实提示、无假成功气泡）下核验 UI 体验；
    5. 结合 Wave 1 未验证项复核单人 `ESC` 暂停、自然区块卸载、高速移动与中文 IME 实时输入。

---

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
