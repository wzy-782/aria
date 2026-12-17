# G-Companion 独立审稿与复验报告（`REVIEW.md`）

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
