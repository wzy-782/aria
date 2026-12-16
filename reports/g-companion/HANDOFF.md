# Aria G-Companion 独立验证交接文档（`HANDOFF.md`）

## 1. 基线与隔离信息

- **批次名称**：`G-Companion` — NPC 跟随、等待与战斗行为独立验证
- **独立根目录**：`/home/wangziyi_google_com/G-Companion`（`input/` 只读，全部交付物仅位于 `output/`，构建与测试仅在 `scratch/` 内执行）
- **仓库基线提交**：`30363f3fce92d64a106391eed2f660282293e095`（`feat(java): complete J3 modpack data, inventory awareness, visibility and Phase 0 fixes`），检出于独立克隆 `/home/wangziyi_google_com/G-Companion/scratch/repo`
- **目标栈与工具链**：Minecraft `1.21.1` / NeoForge `21.1.268` / JDK `21.0.13.1`（只读引用 `/home/wangziyi_google_com/aria/.tools/jdk-21`），纯 Java 发行、0 Python/Node 运行时依赖、0 云端 Key
- **并发隔离核验**：全程未切换、重置或改写 Session A 工作树 `/home/wangziyi_google_com/aria`、共享 `STATUS.md`、构建文件或正式资产；未假设 J3.1 已合并；本轮补丁 4 个文件与 `/home/wangziyi_google_com/aria` 并发变更集（初查 93 文件，终审快照 238 文件）交集严格为 **0 重叠**

---

## 2. 交付文件清单（`output/` 共 21 个纯文本/脚本/补丁文件）

### 顶层汇总与验收文件
- [behavior-matrix.csv](behavior-matrix.csv)：冻结 12 列统一行为验收矩阵（共 67 条用例：`move=29, combat=19, qa=19`；全部 `cloud_requests_max=0`；已用 `check_matrix.py` 通过 0 errors / 0 warnings 校验）
- [decisions.md](decisions.md)：本轮 7 项已冻结决定（`DEC-01`–`DEC-07`）、9 项待决设计问题（`OQ-01`–`OQ-09`）与 Session A 零重叠核查记录
- [repro-commands.md](repro-commands.md)：一键可复现命令集（基线失败复现、补丁应用、无头 GameTest、全量 JUnit、矩阵校验、卫生检查与无 GUI 手工核查索引）
- [REVIEW.md](REVIEW.md)：Gate 1 + Gate 2 独立审稿记录、问题修正闭环、实测证据与未验证项诚实清单
- [HANDOFF.md](HANDOFF.md)：本交接文档

### 最小修复原型补丁（`output/patches/`，未直接集成至主线）
- [0001-companion-safe-landing-and-gametests.patch](patches/0001-companion-safe-landing-and-gametests.patch)：针对首轮选定缺陷 `MOVE-LAND-01 / CMB-02` 的最小修复与新增单测/GameTest 补丁（4 个文件，`+957 / -37`，不改 `mod/build.gradle`）
- [companion-gametest.init.gradle](patches/companion-gametest.init.gradle)：自包含 Gradle init script，在不修改 `mod/build.gradle`、不塞二进制 `.nbt`、不依赖第三方 Mod JAR 的前提下单独运行纯 Vanilla + Aria 旅伴 GameTest
- [patches/README.md](patches/README.md)：补丁文件说明、Session A 零重叠报告、两阶段失败/通过摘要与复现命令

### 分域研究与验收产物
- **`output/move/`**：[SAMPLE_move_case.md](move/SAMPLE_move_case.md)、[movement_audit.md](move/movement_audit.md)、[movement_scenarios.md](move/movement_scenarios.md)、[move_matrix.csv](move/move_matrix.csv)（29 条）
- **`output/combat/`**：[SAMPLE_combat_case.md](combat/SAMPLE_combat_case.md)、[combat_audit.md](combat/combat_audit.md)、[combat_scenarios.md](combat/combat_scenarios.md)、[combat_matrix.csv](combat/combat_matrix.csv)（19 条）
- **`output/qa/`**：[SAMPLE_qa_matrix.csv](qa/SAMPLE_qa_matrix.csv)、[SAMPLE_qa_notes.md](qa/SAMPLE_qa_notes.md)、[qa_acceptance_plan.md](qa/qa_acceptance_plan.md)、[qa_matrix.csv](qa/qa_matrix.csv)（19 条）、[check_matrix.py](qa/check_matrix.py)（纯 Python 标准库离线校验器）

> **过程证据日志（位于隔离 `scratch/evidence/`，不混入 `output/`）**：`baseline_gametest_fail.log`、`postfix_gametest_pass.log`、`postfix_junit_pass.log`；独立审稿底稿位于 `scratch/reviewer/`。

---

## 3. 实际执行的命令与结果（全部为本次真实运行）

| 序号 | 执行内容与核心命令 | 实际结果 | 验证层级 |
|---|---|---|---|
| 1 | **阶段 1：未修改基线 `30363f3` 运行新增 5 组无头 GameTest**（`env -u ARIA_LLM_API_KEY ./gradlew --no-daemon --init-script ... runGameTestServer`，`compileJava UP-TO-DATE`） | **4 失败 / 1 通过**（`725.1 ms`，退出码 `4`）：S1（岩浆块/火/灵魂火/凋零玫瑰/细雪误判安全并落入岩浆块+火）、S2（1×1 下半砖+熔岩强生新实体且将安全原旅伴传至玩家危险坐标）、S3（开阔平地朝东落入准星正中 `{2,0}`）、S4（远距未加载格返回 `safe=true, loadedAfter=true` 触发强加载）均真实失败；S5（本地控制+无 Key `JAVA_LIVE` `0` 出站 HTTP）通过 | `gametest`（实测） |
| 2 | **补丁洁净应用复验**（协调者执行 `git reset --hard 30363f3... && git clean -fd && git apply --check --verbose && git apply`） | **PASS**（退出码 `0`，4 个文件全部干净应用） | 补丁检查 |
| 3 | **阶段 2：修后无头 NeoForge 1.21.1 `GameTestServer` 协调者独立复验**（`env -u ARIA_LLM_API_KEY ./gradlew --no-daemon --init-script .../output/patches/companion-gametest.init.gradle runGameTestServer`） | **5/5 PASS**（`All 5 required tests passed :)`，`BUILD SUCCESSFUL in 14s`，仅加载 Vanilla + NeoForge + Aria + AriaGameTest 4 模组，0 第三方 Mod，0 云端请求） | `gametest`（实测） |
| 4 | **阶段 2：JDK 21 工具链核验 + 全量 JUnit 协调者独立复验**（`env -u ARIA_LLM_API_KEY ./gradlew --no-daemon verifyJavaToolchain test --rerun-tasks`） | **25 suites / 200 tests PASS**（原 195 + 新增 `AriaCompanionSafeLandingUnitTest` 5 个，0 fail / 0 error / 0 skip，`BUILD SUCCESSFUL in 29s`） | `unit_test`（实测） |
| 5 | **离线行为矩阵校验**（`python3 output/qa/check_matrix.py --repo-root scratch/repo --fail-on-warnings output/behavior-matrix.csv` 及三大分域 CSV） | **PASS**（67 行汇总矩阵及 29 / 19 / 19 分域矩阵均 `0 errors, 0 warnings`；无虚构类名、无行号越界） | 离线脚本校验 |
| 6 | **产物卫生与零污染扫描**（扫描违禁后缀、残留 `scratch/` 引用与 `/home/wangziyi_google_com/aria` 目标文件状态） | **PASS**（`output/` 0 个 JAR/资产/凭据/日志/存档/缓存；0 条失效路径；`/home/wangziyi_google_com/aria` 对应 4 文件 0 修改） | 卫生核验 |

> **诚实边界声明**：上述自动测试与无头 `GameTestServer` **不能**代替真实 Minecraft 1.21.1 图形客户端实机验证。全部 **9 条 `manual_observation`** 用例（单人 `ESC` 暂停 30s、真实低视距自然区块卸载、鞘翅/船高速移动观感、第一人称准星与气泡/隐藏盔甲渲染、中文 IME 与退档重进）均诚实保持 **`manual_unverified`**；此外 `FollowOwnerGoal.tick()` `>=24` 格超距追赶因 `FakePlayerFactory` 不在 `ServerPlayerList` 内属源码级核实而非假人 tick 实测。

---

## 4. 关键发现

1. **基线 `30363f3` 旅伴自动化测试覆盖率为 `0`**：全仓 195 个 JUnit 与 10 个 GameTest 均未实例化或驱动真实 `AriaCompanionEntity`（`aria:companion`），且基线**无任何战斗逻辑**（`targetSelector` 为空、无 `ATTACK_DAMAGE`）、**无倒地/救援状态机**、**无独立「家」坐标模式**、**未监听 `PlayerRespawnEvent`**。
2. **首轮选定并完成最小修复原型的日常头号缺陷（`MOVE-LAND-01 / CMB-02`）**：`AriaCompanionEntity.isSafeStandPos` / `findSafePositionNear` 存在四重连带问题——误放行岩浆块/火/灵魂火/凋零玫瑰/细雪（叠加 `hurt()` 不免这些伤害导致落地原地烧死）、无安全点时无条件回退 `player.position()`、首选玩家准星正前方 `{fwdX, fwdZ}` 遮挡视野施工、以及调用 `level.getBlockState` 前缺 `isInWorldBounds && isLoaded` 实证触发未加载区块强加载。最小补丁已在无头 GameTest 与全量 JUnit 形成“基线 4 败 1 过 -> 修后 5/5 + 200/200 全通”闭环。
3. **本轮确认、留待下轮拍板与修复的三大高频遗留缺陷**：
   - **未加载区块与死后静默克隆 + 模式漂移**（`MOVE-UNLOAD-01/02`、`CMB-01A`）：`findOrDeduplicateCompanion` 仅扫已加载实体，导致未加载或死亡后执行召回/`/aria follow`/切维时静默新建满血新 UUID 克隆并覆写 `AriaWorldData`，且实体重载不与 `AriaWorldData.ownerModes` 对齐；
   - **闭门阻断与 `<24` 格不可达 `2.0 Hz` 重寻路风暴**（`MOVE-DOOR-01/02`、`MOVE-CLIFF-01`）：未启用 `setCanOpenDoors(true)` 与 `OpenDoorGoal`，且 `FollowOwnerGoal` 每 10 ticks 无条件 `moveTo` 重置原版卡住检测；
   - **受击/误伤与状态细节缺口**（`CMB-FF-01/04`、`CMB-DEATH-04`、`MOVE-INVAL-03`）：玩家喷溅/滞留剧毒与凋零药水经 `addEffect` 绕过 `hurt()` 误伤屏蔽；`SnapshotCapture.java:2035` 仅用 `instanceof Enemy` 将未激怒末影人/僵尸猪灵/白天蜘蛛判敌；玩家离线后实体仍在已加载区块每 40 ticks 回血；`ActionAllowlist.java:15,20` 未锚定正则误命中“不要立刻跟我来”；`AriaBridgeService` 丢弃 `FAILED_UNAVAILABLE` 仍弹出跟随成功气泡。

---

## 5. 待决事项（详见 `decisions.md` `OQ-01`–`OQ-09`）

1. **生命归零与未加载区块的统一生命周期契约（`OQ-01` / `OQ-02`）**：拍板如何在“绝不强制加载区块”与“首版禁止永久死亡”约束下，用 `DOWNED` 持久化态与 `instanceGeneration` 令牌闭环解决死后误复活和未加载复制。
2. **显式召回对 `STAY` 的模式语义（`OQ-03`）**：拍板 `/aria summon` / `J` 呼唤将 `STAY` 切换为 `IDLE` 还是 `FOLLOW`（修复基线移人但仍锁死 `STAY` 的割裂）。
3. **开门通行与不可达退避阈值（`OQ-04`）**：拍板木门/木栅栏门范围、3–5 格停靠试调值与 `<24` 格卡住指数退避策略。
4. **后续战斗接入前必须冻结的边界（`OQ-05`–`OQ-08`）**：`STAY` 锚点与避险半径、`40 HP` vs `20 HP` 基准、离线冻结回血、药水/驯服宠物双向误伤白名单、协同模式“第一击前介入且不误判中立生物”的 `Mob.getTarget() == owner` 判定条件，以及玩家死亡重生时 `STAY` 旅伴是否随行。
5. **「回家」（仅 `dimension + x, y, z`）跨维/未加载回退与否定句/失败气泡收口（`OQ-09`）**。

---

## 6. 下次最小可执行步骤

1. **审阅与择机合入安全落点补丁**（与 Session A 零冲突）：在目标开发分支用 [repro-commands.md](repro-commands.md) §2/§4 复验并应用 [0001-companion-safe-landing-and-gametests.patch](patches/0001-companion-safe-landing-and-gametests.patch)。
2. **在带 GUI 的 NeoForge 1.21.1 单人隔离测试存档中完成 9 项手工核查**：按 [qa_acceptance_plan.md](qa/qa_acceptance_plan.md) §5.2 逐项实测 `ESC` 暂停、`FollowOwnerGoal` 24 格真实走动追赶、自然区块卸载与断网无 Key 实机交互，并将结果回填矩阵。
3. **拍板 `decisions.md` 中的 `OQ-01`–`OQ-04` 后启动下一轮最小修复**：优先顺序建议为 ① 区块重载模式同步 + 离线停回血 + 禁 `/aria follow` 未加载克隆，② 木门自主开关（`setCanOpenDoors(true)` + `OpenDoorGoal`）与 `<24` 格不可达寻路退避。
