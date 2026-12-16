# G-Companion 独立审稿与复验报告（`REVIEW.md`）

- **批次**：`G-Companion` — NPC 跟随、等待与战斗行为独立验证
- **审查角色**：独立检查人 `reviewer`（初审 `GATE1_REVIEW.md` + 终审 `GATE2_FINAL_REVIEW.md`）+ 协调者 `coordinator` 独立复验
- **核查基线**：`30363f3fce92d64a106391eed2f660282293e095`（隔离副本 `/home/wangziyi_google_com/G-Companion/scratch/repo`，Minecraft `1.21.1` / NeoForge `21.1.268`，JDK `21.0.13.1`）
- **终审签核状态**：**FINAL PASS**（Gate 1 全部 5 项微调 + Gate 2 全部 2 项阻断项与 3 项润色均已闭环并通过协调者实测复验）

---

## 一、审稿范围

1. **只读原始输入对齐**：`/home/wangziyi_google_com/G-Companion/input/` 全部 4 份模块（模块 2《选角与初次相遇》、模块 3《日常生活与自主行为》、模块 4《关系、冲突与救援》、模块 6《美术、声音与交互》）与批次产品硬约束（纯 Java 1.21.1、单存档单旅伴、普通行为 `0` 云端调用、家仅维度与坐标、无擅自传送/强加载区块、无 LLM 决策/物资搬运/情绪拒绝/职业/技能树/剧情分支）。
2. **源码与上游实证核查**：基线 `30363f3` 中 `AriaMod`、`McRegistrationHooks`、`AriaEntities`、`AriaCompanionEntity`、`AriaCompanionMode`、`AriaWorldData`、`GameEventCapture`、`SnapshotCapture`、`AriaBridgeService`、`ActionAllowlist`、`AriaClientKeybinds`、`UxClientHooks`、`AriaDialogueScreen`、`AriaCompanionClientRenderer` 及现有全部 195 个 JUnit 用例与 10 个 GameTest，辅以本地 NeoForge `21.1.268` / MC `1.21.1` 合并源码 Jar 核对。
3. **本轮全部交付物**：
   - `output/move/`（4 文件）、`output/combat/`（4 文件）、`output/qa/`（5 文件）
   - `output/patches/`（`0001-companion-safe-landing-and-gametests.patch`、`companion-gametest.init.gradle`、`README.md`）
   - 顶层汇总：`output/behavior-matrix.csv`（67 行）、`output/decisions.md`、`output/repro-commands.md`
4. **隔离与卫生范围**：验证 `/home/wangziyi_google_com/aria`（Session A 工作树）零改动、零重叠，以及 `output/` 不含任何凭据、第三方 Mod JAR、游戏资产、缓存、世界存档、日志文件或私有仓库副本。

---

## 二、交叉检查发现与修正闭环记录

### 2.1 Gate 1 最小样例交叉检查（全部闭环）

| 问题 ID | 责任人 | 提出问题 | 修正与复验结果 |
|---|---|---|---|
| **M-FIX-1** | `move` | `SAMPLE_move_case.md` L65 误写 `"实测代码"`，易与运行态实测混淆 | 已改为 `"真实源码静态核对"`，并顺手对照 MC 1.21.1 `FloatGoal.java:13` 精校水域 `setCanFloat(true)` 描述（**PASS**） |
| **C-FIX-1** | `combat` | `CMB-01` 将已实现代码的克隆覆写 UUID 缺陷（`static_code_gap`）与未实现倒地救援状态机（`unimplemented`）混在同一行 | 已拆分为 `CMB-01A`（`lifecycle`, `static_code_gap`）与 `CMB-01B`（`lifecycle`, `unimplemented`）（**PASS**） |
| **C-FIX-2** | `combat` | 表头 `"实测影响"` 易与运行态混淆；CSV 文本格未统一加双引号 | 表头已改为 `"游玩影响"`，全部文本列统一 RFC 4180 双引号包裹（**PASS**） |
| **Q-FIX-1** | `qa` | `domain` 列填了细分场景名，与 `move`/`combat` 枚举不统一 | 协调者冻结 5 枚举 `{move, combat, lifecycle, offline_no_key, ui_observation}`，`qa` 已全面对齐（**PASS**） |
| **Q-FIX-2** | `qa` | `QA-GT-001` 未注明 `GameTestServer` 结构区块常驻限制 | 已在 `qa_acceptance_plan.md` §1.2、`SAMPLE_qa_notes.md` 与 `qa_matrix.csv` 明确拆分为“远距非强加载探测 + NBT 移出重载模拟”与“手工实机自然卸载”（**PASS**） |

### 2.2 Gate 2 补丁初审与全量独立终审（全部闭环）

| 问题 ID | 级别 | 责任人 | 提出问题 | 修正与复验结果 |
|---|---|---|---|---|
| **P-FIX-1** | 阻断（初审） | `fixer` | `GameEventCapture.executeFollow` 在 `!result.safeSpotFound()` 时仍调用 `bridgeService.issueLocalControl(FOLLOW)`，会弹出矛盾的 `"好，我跟着你。"` 头顶气泡；且 `README.md` 引用 `scratch/` 内 init script | 已移除矛盾的 `issueLocalControl` 调用并返回 `0`；同步 `companion-gametest.init.gradle` 至 `output/patches/` 并更新 `README.md`；重跑 GameTest 5/5、JUnit 200/200 与干净 `30363f3` `git apply --check` 全过（**PASS**） |
| **BLK-1** | 阻断（终审） | `coordinator` | `output/repro-commands.md` 原写 `git checkout -- . && git clean -fd`，在含 `git add -N` 索引态的仓库上不会清理新增测试文件，导致后续 `git apply` 以 exit 1 失败 | 已改为 `git reset --hard 30363f3fce92d64a106391eed2f660282293e095 && git clean -fd`；`reviewer` 与 `coordinator` 双重实测 `git apply --check` 与 `git apply` 均 rc=0（**PASS**） |
| **BLK-2** | 阻断（终审） | `qa` | `output/qa/qa_acceptance_plan.md` L111 的 `--init-script` 仍指向 `scratch/companion-gametest.init.gradle` | 已更新为 `/home/wangziyi_google_com/G-Companion/output/patches/companion-gametest.init.gradle`；全 `output/` 扫描 `scratch/companion-gametest` 为 0 命中（**PASS**） |
| **MIN-1** | 轻微 | `coordinator` | `behavior-matrix.csv` 3 行 `repro_ref` 写 `baseline_gametest_fail(4/5)` 易误读为 4 过 5 | 已改为 `baseline_gametest_fail(4fail/1pass)->postfix_gametest_pass(5/5)` 并重跑 `check_matrix.py` 0 errors / 0 warnings（**PASS**） |
| **MIN-2** | 轻微 | `coordinator` / `fixer` | `decisions.md` 与 `patches/README.md` 写“Session A 93 文件”，终审时因并发任务已演进为 238 文件 | 两份文档均已补注检查快照时点（初查 93 文件、终审 238 文件，与本补丁 4 文件交集恒为 `[]` / 0 重叠）（**PASS**） |
| **MIN-3** | 轻微 | `qa` | `SAMPLE_qa_notes.md` L20 裸跑 `runGameTestServer` 未注明独立 init script 路径 | 已补全 `--init-script /home/wangziyi_google_com/G-Companion/output/patches/companion-gametest.init.gradle` 及说明（**PASS**） |

---

## 三、实证证据汇总（严格区分证据层级）

### 3.1 阶段 1：未修改基线 `30363f3` 真实失败证据（`gametest` 层）
- **日志**：`/home/wangziyi_google_com/G-Companion/scratch/evidence/baseline_gametest_fail.log`
- **关键核实**：`compileJava UP-TO-DATE`（生产代码零改动、零编译错误），纯 Vanilla + Aria 4 模组（0 第三方 Mod JAR），`env -u ARIA_LLM_API_KEY`，耗时 `725.1 ms`，**4 项失败 / 1 项通过**（退出码 `4`）：
  1. **S1 FAIL**：`MAGMA_BLOCK_FLOOR`、`FIRE_FEET`、`SOUL_FIRE_FEET`、`WITHER_ROSE_FEET`、`POWDER_SNOW_FEET` 全部被 `isSafeStandPos` 误判为 `true`；`summonOrRecall` 直接落至 `(floor=magma_block, feet=fire)` 而非唯一安全侧后格。
  2. **S2 FAIL**：玩家位于 1×1 下半砖+熔岩池上（无安全落点）时，`S2a` 强行生成新旅伴（`newlySpawned=true`），`S2b` 把原安全石台现有旅伴传送至玩家危险坐标（`distToUnsafePlayer=0.0`）。
  3. **S3 FAIL**：9×9 开阔石台玩家面朝正东，`findSafePositionNear` 落点偏移为 `{2, 0}`（正中准星位）。
  4. **S4 FAIL**：远距未加载坐标 `offset(4096, 0, 4096)` 调用 `isSafeStandPos` 返回 `safe=true` 且 `loadedAfter=true`，**实证触发区块强加载**。
  5. **S5 PASS**：本地控制与无 Key `JAVA_LIVE` 出站 HTTP 请求计数为 `0`。

### 3.2 阶段 2：最小修复后实测通过证据（`gametest` + `unit_test` 层，协调者独立复验通过）
- **补丁规模**：`output/patches/0001-companion-safe-landing-and-gametests.patch`（`4 files changed, 957 insertions(+), 37 deletions(-)`，仅改 `AriaCompanionEntity.java`、`GameEventCapture.java` + 新增 `AriaCompanionSafeLandingUnitTest.java`、`AriaCompanionBehaviorGameTests.java`，与 Session A **0 重叠**）。
- **干净应用复验**：协调者执行 `git reset --hard 30363f3fce92d64a106391eed2f660282293e095 && git clean -fd && git apply --check --verbose && git apply`，退出码 `0`。
- **无头 NeoForge 1.21.1 `GameTestServer` 复验**：使用 `output/patches/companion-gametest.init.gradle` + `env -u ARIA_LLM_API_KEY`，**`5/5 PASS`**（`All 5 required tests passed :)`，`BUILD SUCCESSFUL in 14s`；S1 落地安全侧后格 40 ticks `HP=40.0` 零扣血、S2 拒强生且保留原旅伴在安全石台、S3 朝东落侧翼 `{0,-2}`、S4 未加载返 `false` 且 `isLoaded=false`、S5 出站 HTTP = `0`）。
- **JDK 21 工具链 + 全量 JUnit 复验**：`env -u ARIA_LLM_API_KEY ./gradlew --no-daemon verifyJavaToolchain test --rerun-tasks`，JDK `21.0.13.1`，**`25 suites / 200 tests PASS`**（原 195 + 新增 `AriaCompanionSafeLandingUnitTest` 5 个，0 fail / 0 error / 0 skip，`BUILD SUCCESSFUL in 29s`）。
- **上游零强加载复核**：独立检查人已核实 MC 1.21.1 `Level.java:895-897` 中 `getChunkForCollisions` 传 `load=false`，确认 `isSafeStandPos` 新增的 `level.noCollision(companionStandingBox(pos))` 即使在区块边缘也绝不强加载相邻区块。

### 3.3 离线矩阵校验与目录卫生证据
- `python3 output/qa/check_matrix.py --repo-root scratch/repo --fail-on-warnings output/behavior-matrix.csv`：**PASS（67 rows, 0 errors, 0 warnings）**；三大分域矩阵（29 + 19 + 19）在 `--no-observed --fail-on-warnings` 下均 **PASS（0 errors, 0 warnings）**。
- `reviewer` 另行基于未改动 `30363f3` 逐行复核 67 行 `repro_ref`：**0 虚构文件、0 行号越界**。
- `output/` 违禁文件扫描（`.jar/.nbt/.png/.dat/.env*/.key/.log/.class`）：**0 命中**；`/home/wangziyi_google_com/aria` 中本批次 4 个目标文件路径修改数为 **0**。

---

## 四、已知失败、基线遗留缺陷与明确未验证项（严禁把单测/无头测试当实机通过）

### 4.1 基线 `30363f3` 已确认但本轮未修复的遗留缺陷（保留为下一轮候选）
1. **未加载区块与旅伴死亡后的重复生成、UUID 覆写与模式重载失同步**（`MOVE-UNLOAD-01/02`、`CMB-01A`、`QA-GT-001/007`）：`static_code_gap`，涉及未决生命周期设计（见 `decisions.md` OQ-01/OQ-02），未纳入本轮单缺陷最小补丁。
2. **关闭木门/木栅栏门阻断与 `<24` 格不可达 `2.0 Hz` 无限重复寻路**（`MOVE-DOOR-01/02/03`、`MOVE-CLIFF-01`、`QA-GT-003`）：`static_code_gap` / `unimplemented`（见 OQ-04）。
3. **玩家喷溅/滞留剧毒与凋零药水经 `addEffect` 绕过 `hurt()` 误伤保护、`SnapshotCapture` `instanceof Enemy` 中立生物误判、`STAY` 缺锚点与召回保留 `STAY` 语义冲突、离线每 40 ticks 自动回血、`ActionAllowlist` 否定句误命中、`AriaBridgeService` 丢弃 `FAILED_UNAVAILABLE` 仍弹成功气泡**：均已精确立档为 `static_code_gap`（详见 `output/move/`、`output/combat/`、`output/qa/` 与 `decisions.md` OQ-03/05/06/07/09）。

### 4.2 基线 `30363f3` 诚实标定的未实现项（共 12 行 `unimplemented`）
- 回家模式与独立 `(dimension, x, y, z)` 坐标导航（`MOVE-HOME-01/02/03`、`QA-UT-005`）
- 战斗目标选择（`targetSelector` 为空、无 `ATTACK_DAMAGE`）、主动保护、双向攻击误伤屏蔽、战后恢复原指令、血量阈值分段生存（`CMB-FF-03/05`、`CMB-HAZ-04`、`CMB-STAY-04`、`QA-GT-010`）
- 生命归零倒地与休闲/标准救援休养状态机（`CMB-01B`）
- `PlayerEvent.PlayerRespawnEvent` 玩家重生后存活旅伴随行（`MOVE-INVAL-01`）
- 木栅栏门自主开关与恢复（`MOVE-DOOR-03`）

### 4.3 明确未验证项（Unverified Scope — 不得宣称实机通过）
1. **全部 9 条 `manual_observation` 场景（`manual_unverified`）**：当前为无 GUI Linux 环境，未启动交互式 NeoForge 1.21.1 桌面客户端，以下场景**未实机验证**：
   - `QA-MO-001`：单人 `ESC` 暂停 30 秒冻结、非暂停对话屏、`J` 呼唤视觉准星与保存退档重进
   - `QA-MO-002` / `MOVE-UNLOAD-03`：低模拟距离真实长距移动自然区块卸载与返程重载
   - `QA-MO-003` / `MOVE-SPEED-03`：鞘翅长距飞行、乘船跨海、骑乘与长距 `/tp` 实机观感
   - `QA-MO-004`：断网无 Key 下中文 IME 直控、快捷按钮、私聊不泄漏公屏与头顶气泡壁钟渲染
   - `MOVE-FLW-02`：施工放块与转身场景准星避让观感
   - `MOVE-RELOAD-02`：单人存档退出等待 10s 重进实体状态核对
   - `CMB-MO-01`：隐藏盔甲模型、手持物渲染、归属玩家击打无红闪与遇敌气泡
2. **`FollowOwnerGoal.tick()` `>=24` 格超距自动追赶实机 tick 路径**：`AriaCompanionBehaviorGameTests` S2 已无头实证 `summonOrRecall` 无安全落点拒回退，但因 `FakePlayerFactory` 假人不在 `ServerPlayerList` 中，`FollowOwnerGoal` 经 `resolveOnlineOwner()` 触发 `>=24` 格分支属于共享同一 `findSafePositionNearSafe` 守卫的源码级核实，尚未在带真实登录客户端玩家的环境中实际走 tick 触发。
3. **22 模组整合包联测（`aria_gametest` 原有全量套件）**：本轮隔离环境严格不含第三方 Mod JAR，仅验证了纯 Vanilla + Aria 独立 `aria_companion_gametest`（5/5 PASS）与全量 JUnit（200/200 PASS）；带 22 个第三方模组的整合包联测需在包含合法本地 `.gametest_mods` 的环境中另行执行。
