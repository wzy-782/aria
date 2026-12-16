# G-Companion 最小修复原型补丁说明（`MOVE-LAND-01 / CMB-02`）

- **补丁文件**：`output/patches/0001-companion-safe-landing-and-gametests.patch`
- **随附独立 Init Script**：`output/patches/companion-gametest.init.gradle`（自包含于 `output/patches/`，无需依赖 `scratch/`）
- **基线提交**：`30363f3fce92d64a106391eed2f660282293e095`（Minecraft `1.21.1` + NeoForge `21.1.268`，JDK `21.0.13.1` Eclipse Adoptium）
- **修复目标**：`MOVE-LAND-01 / CMB-02` —— `AriaCompanionEntity` 安全落点判定、危险地形排除、视野正中（准星位）避让、未加载区块防强加载、无安全点拒绝盲目回退 `player.position()`，以及 `GameEventCapture` 调用处无安全点友好本地中文提示。
- **云端调用约束**：全程严格 `0` 云端请求（运行全部测试均使用 `env -u ARIA_LLM_API_KEY`），不引入 LLM 决策、物资交互、情绪拒绝、倒地/回家等未冻结系统，不修改 `mod/build.gradle`。

---

## 1. 补丁改动文件清单（共 4 个文件，`+957 / -37`）

| 类型 | 文件路径 | 改动摘要 |
|---|---|---|
| 生产代码 | `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java` | ① `isSafeStandPos` 前置空值、`isInWorldBounds` 与 `isLoaded`（零区块强加载），拒绝危险脚下块（`MAGMA_BLOCK`、`BlockTags.CAMPFIRES`、`BlockTags.FIRE`、`CACTUS`、`POINTED_DRIPSTONE`、`WITHER_ROSE`、`POWDER_SNOW`、`SWEET_BERRY_BUSH`、`BlockTags.PORTALS`、`LAVA`/`FluidTags.LAVA`）与危险脚/头占据块（`BlockTags.FIRE`、`BlockTags.CAMPFIRES`、`WITHER_ROSE`、`POWDER_SNOW`、`SWEET_BERRY_BUSH`、`CACTUS`、`POINTED_DRIPSTONE`、`BlockTags.PORTALS`、`COBWEB`、`MAGMA_BLOCK` + 流体/碰撞箱），并增加真实 `0.6 × 1.8` 实体 `AABB` 的 `level.noCollision(...)` 校验；② 新增 `findSafePositionNearSafe(ServerLevel, ServerPlayer)` 返回 `Optional<Vec3>` 及纯逻辑 `buildSafeLandingOffsets(lookX, lookZ)`，优先选侧翼与侧后方安全格、将正前方准星位排至最后兜底，无安全点返回 `Optional.empty()`（兼容旧签名 `findSafePositionNear` 委托并无安全点时返回 `null`，绝不回退 `player.position()`）；③ `SummonResult` 增补 `boolean safeSpotFound`（保留 2 参兼容构造器），`summonOrRecall` 与 `FollowOwnerGoal.tick()` 在无安全落点时绝不传送现有旅伴进危险区、绝不强行生成新实体。 |
| 生产代码 | `mod/src/main/java/com/aria/companion/game/GameEventCapture.java` | 在 `onPlayerLoggedIn`、`onPlayerChangedDimension`、`executeSummon`、`executeFollow`、`summonOrCallCompanion` 5 处调用点检查 `result.safeSpotFound()`：无安全落点时记录延迟日志或通过本地 `Component.literal` 发送简体中文友好提示，不改动 `zh_cn.json`；其中 `executeFollow` 在 `!result.safeSpotFound()` 时仅保留前一行已持久化到 `AriaWorldData` 的 `FOLLOW` 偏好并发送无安全点提示、返回 `0`（不触发 `bridgeService.issueLocalControl` 以免弹出矛盾的“好，我跟着你。”头顶气泡）。 |
| 新增单测 | `mod/src/test/java/com/aria/companion/game/AriaCompanionSafeLandingUnitTest.java` | 5 个纯逻辑 JUnit 测试：面向正东侧翼优先与准星后置、全部 8 个基本/斜向朝向避开准星锥、零向量/`NaN`/`Infinity` 与空参数安全失败关闭、`0.6 × 1.8` 站立碰撞盒几何精度、`SummonResult` 与无 Key `JAVA_LIVE` 零云端契约。 |
| 新增 GameTest | `mod/src/gametest/java/com/aria/companion/gametest/AriaCompanionBehaviorGameTests.java` | 5 组纯 Vanilla + Aria 确定性无头 GameTest（`@GameTestHolder("aria_companion_gametest")`, `@PrefixGameTestTemplate(false)`）：S1 危险地形拒绝 + 侧后单格召回 40 ticks 零扣血；S2 1×1 下半砖悬空熔岩无安全点不强生且不传送现有旅伴；S3 开阔平地朝正东避开 `{+2,0}/{+1,0}` 准星正中；S4 `offset(4096,0,4096)` 未加载区块返回 `false` 且不触发强加载；S5 本地控制与无 Key `JAVA_LIVE` 0 出站 HTTP 请求。 |

---

## 2. 与 Session A 重叠检查（0 重叠）

以只读方式比对 `/home/wangziyi_google_com/aria` 相对基线 `30363f3fce92d64a106391eed2f660282293e095` 的变更文件列表（初查快照为 93 个文件；终审复查快照因 Session A 并发任务演进至 238 个文件）：

- 本补丁 4 个文件与 Session A 变更文件（初查 93 文件与终审复查 238 文件）的交集恒为：**`[]`（0 重叠）**。
- `mod/build.gradle`、`zh_cn.json`、缓存及日志均**未包含**在补丁中。
- 在全新干净的 `30363f3` 临时克隆仓库上实测 `git apply --check --verbose`：**PASS**。

---

## 3. NeoForge `21.1.268` 独立 GameTest 命名空间说明（零 `build.gradle` 改动）

经核查 NeoForge `21.1.268` 上游源码（`GameTestHooks.java:86-99` 与 `GameTestRegistry.java:55,147`）：
- `GameTestRegistry.register(method, allowedNamespaces)` 按 `GameTestHooks.getTemplateNamespace(method)` 过滤 `neoforge.enabledGameTestNamespaces`，并用同一命名空间解析结构模板 `<namespace>:<template>`。
- 若 `@GameTest` 显式写 `templateNamespace = "aria_gametest"`，则启用 `neoforge.enabledGameTestNamespaces = "aria_companion_gametest"` 时测试会被过滤掉。
- 因此 `AriaCompanionBehaviorGameTests` 使用 `@GameTestHolder("aria_companion_gametest")` + `@PrefixGameTestTemplate(false)` + `@GameTest(template = "empty", ...)`，并由随附独立 Gradle init script（`/home/wangziyi_google_com/G-Companion/output/patches/companion-gametest.init.gradle`）在不修改 `mod/build.gradle`、不往补丁中塞入二进制 `.nbt` 的前提下，将现有 `empty.nbt` 别名复制到 `build/resources/gametest/data/aria_companion_gametest/structure/empty.nbt`，实现**纯 Vanilla + Aria（仅加载 `minecraft`、`neoforge`、`aria`、`aria_gametest` 4 个模组，0 第三方模组 JAR）**独立运行这 5 组测试。

---

## 4. 两阶段实测留证摘要

### 阶段 1：未修改基线 `30363f3` 真实失败留证

- **完整日志**：`/home/wangziyi_google_com/G-Companion/scratch/evidence/baseline_gametest_fail.log`
- **构建与运行状态**：`compileJava UP-TO-DATE`（生产代码零改动、零编译错误），`Enabled Gametest Namespaces: [aria_companion_gametest]`，5 项测试执行耗时 `725.1 ms`，**4 项失败 / 1 项通过**（退出码 `4`）：
  - **S1 FAIL**（危险地形）：`MAGMA_BLOCK_FLOOR`、`FIRE_FEET`、`SOUL_FIRE_FEET`、`WITHER_ROSE_FEET`、`POWDER_SNOW_FEET` 全部被误判安全；且 `summonOrRecall` 将旅伴直接召回至 `(floor=magma_block, feet=fire)` 而非唯一安全侧后格。
  - **S2 FAIL**（无安全落点回退）：`S2a` 在 1×1 下半砖+熔岩池上强行生成新旅伴（`newlySpawned=true`）；`S2b` 将原位于安全石台的现有旅伴传送至玩家危险坐标（`distToUnsafePlayer=0.0`）。
  - **S3 FAIL**（视野正中遮挡）：朝正东站于 9×9 开阔石台，实际落点偏移为 `{2, 0}`（正中准星位）。
  - **S4 FAIL**（未加载区块强加载）：对 `offset(4096, 0, 4096)` 调用 `isSafeStandPos` 返回 `safe=true` 且 `loadedAfter=true`，实证触发区块强加载。
  - **S5 PASS**（零云端基线）：本地控制与无 API Key 的 `JAVA_LIVE` 产生 `0` 次出站 HTTP 请求。

### 阶段 2：最小修复后复测全通留证

1. **无头 NeoForge GameTest（5/5 PASS）**：
   - **完整日志**：`/home/wangziyi_google_com/G-Companion/scratch/evidence/postfix_gametest_pass.log`
   - **实测结果**：使用 `output/patches/companion-gametest.init.gradle` 运行，`All 5 required tests passed :)`（`518.4 ms`，`BUILD SUCCESSFUL`）：
     - **S1 PASS**：全部危险块被拒绝，旅伴精准落至唯一侧后安全格 `(-1, 0, -2)`，持续观测 `40 ticks` 后存活且 `HP=40.0` 零扣血；
     - **S2 PASS**：无安全落点时拒绝新建危险实体，并保持现有旅伴留在原安全石台不动；
     - **S3 PASS**：开阔平地朝正东落于侧翼偏移 `{0, -2}`，避开正前方准星位 `{+2, 0}/{+1, 0}`；
     - **S4 PASS**：远距未加载坐标返回 `false` 且 `level.isLoaded(...)` 保持 `false`（零强加载），世界高度越界坐标亦安全返回 `false`；
     - **S5 PASS**：本地 `summonOrRecall`、`applyAction(FOLLOW/STAY)`、`issueLocalControl`、本地直达命令 `"跟我来"` 与无 Key `JAVA_LIVE` 常规提问（`missing_api_key` 失败关闭）均产生 `0` 次出站 HTTP 请求。
2. **全量 JUnit + JDK 21 工具链校验（200/200 PASS）**：
   - **完整日志**：`/home/wangziyi_google_com/G-Companion/scratch/evidence/postfix_junit_pass.log`
   - **实测结果**：`verifyJavaToolchain` 通过（JDK `21.0.13.1`），共 `25` 个测试类、`200` 个测试（原 `195` + 新增 `AriaCompanionSafeLandingUnitTest` `5`）全部通过，`0` failures / `0` errors / `0` skipped，`BUILD SUCCESSFUL`。

> **验证边界诚实声明**：
> 1. S2 已通过无头 `GameTest` 实证 `summonOrRecall` 在无安全落点时拒绝强生且不传送现有旅伴至危险位置；而 `FollowOwnerGoal.tick()` `>=24` 格追赶传送分支（因 `FakePlayerFactory` 创建的假人不在 `ServerPlayerList` 内，`resolveOnlineOwner()` 对假人返回 `null`）与 `summonOrRecall` 共享同一 `findSafePositionNearSafe` 守卫（空 `Optional` 时不传送并停止寻路），属于代码级与契约级核实而非假人 tick 实测。
> 2. 上述日志实证了纯 Vanilla + Aria 真实 NeoForge `21.1.268` / MC `1.21.1` 服务端逻辑与纯 Java 单元测试；不含图形客户端渲染（视角观感、聊天提示渲染、真实玩家走动触发 `FollowOwnerGoal` 24 格追赶与低视距自然区块卸载）或 22 模组整合包联测（该部分需按 `output/qa/qa_acceptance_plan.md` 进行人工实机或带 `.gametest_mods` 的扩展验证）。

---

## 5. 一键复现命令

### 5.1 在干净 `30363f3` 仓库校验并应用补丁

```bash
git apply --check --verbose /home/wangziyi_google_com/G-Companion/output/patches/0001-companion-safe-landing-and-gametests.patch
git apply /home/wangziyi_google_com/G-Companion/output/patches/0001-companion-safe-landing-and-gametests.patch
```

### 5.2 运行 5 组独立无头 GameTest（纯 Vanilla + Aria，0 第三方模组，0 云端 Key）

```bash
export JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21
export ARIA_JDK21_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21
export PATH="$JAVA_HOME/bin:$PATH"

cd /home/wangziyi_google_com/G-Companion/scratch/repo/mod
env -u ARIA_LLM_API_KEY ./gradlew --no-daemon \
  --init-script /home/wangziyi_google_com/G-Companion/output/patches/companion-gametest.init.gradle \
  runGameTestServer
```

### 5.3 运行全量 JUnit 单元测试与 JDK 21 工具链校验

```bash
export JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21
export ARIA_JDK21_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21
export PATH="$JAVA_HOME/bin:$PATH"

cd /home/wangziyi_google_com/G-Companion/scratch/repo/mod
env -u ARIA_LLM_API_KEY ./gradlew --no-daemon verifyJavaToolchain test --rerun-tasks
```

### 5.4 附：`companion-gametest.init.gradle` 内容参考

```groovy
allprojects {
    afterEvaluate { proj ->
        if (proj.plugins.hasPlugin('net.neoforged.moddev')) {
            proj.neoForge.runs.named('gameTestServer') { run ->
                run.systemProperties.put('neoforge.enabledGameTestNamespaces', 'aria_companion_gametest')
            }
            proj.tasks.named('processGametestResources') {
                from(proj.file('src/gametest/resources/data/aria_gametest/structure/empty.nbt')) {
                    into 'data/aria_companion_gametest/structure'
                }
            }
        }
    }
}
```
