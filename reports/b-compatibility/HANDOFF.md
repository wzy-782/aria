# Aria B-Compatibility（J3.2 前期调研与独立验证）交付交接（HANDOFF）

- **任务批次**：`B-Compatibility`（仅执行本轮调研、PoC 验证、交叉审稿与实施决策，未改动 Aria 生产 Mod 代码，未修改 Session A 的 J3.1 工作树 `/home/wangziyi_google_com/aria`）
- **仓库基线**：调研基线 `wzy-782/aria` 提交 `30363f3fce92d64a106391eed2f660282293e095`（独立只读副本位于 `scratch/repo/`）；已于后续对照并对齐 Session A 推送至 `main` 的 `99b617d671b6fc3a4cbd31bc10644af860eacd73`（`J3.1`，`v1.5.1-java-j3.1`），并推送本批调研产物至分支 `b-compatibility/j3.2-research`（`reports/b-compatibility/`），全程未改动 `STATUS.md`、`mod/` 或本地 `/home/wangziyi_google_com/aria`
- **目标平台**：Minecraft `1.21.1` + NeoForge `21.1.268` + Java `21`（纯 Java 发布，无 Python/Node 玩家端依赖）
- **对齐样例**：主样例 `create:mixing/brass_ingot`（Create `6.0.10`）；次样例 `mekanism:metallurgic_infusing/alloy/infused`（Mekanism `10.7.19.85`）；概率补充样例 `create:crushing/raw_copper`

---

## 1. 交付文件清单（均在 `output/` 下）

### 主编统筹产物
- [DECISION.md](DECISION.md) — 候选对比总表、同一测试配方（`create:mixing/brass_ingot`）对齐矩阵、首选方案（Path A）、淘汰原因、风险缓解及 **J3.2 第一张开发任务卡（`J3.2-T1`）**
- [coverage.csv](coverage.csv) — 基线 `4,947` 配方互斥分区表（不把原因标签次数相加当唯一配方数），严格区分实测 PoC 差集与未实机验证的静态上界
- [sources.md](sources.md) — 所有基线文件、MOD 版本、官方 URL/提交、许可证、分发限制、核验类/方法及证据级别台账
- [REVIEW.md](REVIEW.md) — 两轮独立交叉检查（小样 + 全量）、发现问题、修正闭环及未实机验证项记录
- [HANDOFF.md](HANDOFF.md) — 本交接文档

### Worker 分工产物
1. **`viewers/`（通用查看器）**
   - [PILOT_jei.md](viewers/PILOT_jei.md)（JEI `19.76.1.484` 源码/字节码调用链、上下文与渲染 vs 数据差异）
   - [emi.md](viewers/emi.md)（EMI `1.1.24+1.21.1` 官方 `-sources.jar` 与 `JemiPlugin` 审计）
   - [rei.md](viewers/rei.md)（REI `16.0.799` 官方 `-sources.jar`、缺失 1.21.1 JEI 桥及依赖审计）
   - [VIEWERS_SUMMARY.md](viewers/VIEWERS_SUMMARY.md)（JEI vs EMI vs REI 综合对照与结论）
2. **`machines/`（模组机器机制）**
   - [PILOT_create.md](machines/PILOT_create.md)（Create `6.0.10` 550 条配方根因、三路方案对比与 6 维字段 Known/Unknown 矩阵）
   - [mekanism.md](machines/mekanism.md)（Mekanism `10.7.19.85` 1,262 条 / 25 个活跃类型审计、三路对照与 6 维字段矩阵）
   - [LOOT_TO_MACHINE_EXAMPLE.md](machines/LOOT_TO_MACHINE_EXAMPLE.md)（未开战利品箱 `HIDDEN` -> 背包 -> 可运行 Create 动力搅拌机与 Mekanism 冶金灌注机的端到端链路与待查前置条件）
   - [MACHINES_SUMMARY.md](machines/MACHINES_SUMMARY.md)（Create vs Mekanism 汇总及严格互斥的可恢复配方边界）
3. **`guides/`（指南、任务、脚本与许可证）**
   - [PILOT_mcinsight_patchouli.md](guides/PILOT_mcinsight_patchouli.md)（McInsight `0.1.0-beta.5` Java 可复用边界、Patchouli `93` `CC-BY-NC-SA-3.0` 与 4 层可见性、指南/任务/配方三分界）
   - [modonomicon_ftbquests.md](guides/modonomicon_ftbquests.md)（Modonomicon `1.110.0` 与 FTB Quests `2101.1.41` + FTB Teams `2101.1.12` 服务端/客户端同步与隐藏规则）
   - [scripts_reload_timing.md](guides/scripts_reload_timing.md)（KubeJS `2101.7.2` 与 CraftTweaker `21.0` 生效时序、`/reload` 陷阱及对 `GameEventCapture` 的影响）
   - [GUIDES_SUMMARY.md](guides/GUIDES_SUMMARY.md)（9 项模组许可证/零复制规则与防剧透护栏总表）
4. **`probe/`（独立 Java PoC）**
   - [PILOT_path_proposal.md](probe/PILOT_path_proposal.md)（候选路径比选与独立构建方案）
   - [POC_REPORT.md](probe/POC_REPORT.md)（Path A PoC 实测报告、可选依赖存在/缺失矩阵、重载验证与客户端最小验证操作/失败信号）
   - [poc_src/](probe/poc_src/main/java/com/aria/probe/PathARecipeProbe.java)（干净的 Java PoC 与 JUnit 5 测试源码、构建脚本与 4 份 JSON 夹具，无任何第三方 JAR/.class）
   - [poc_outputs/](probe/poc_outputs/poc_capture_gen1.json)（实测导出的 4 份结构化 JSON 结果）

---

## 2. 实际执行命令与结果（仅记录实际跑过的命令）

1. **基线独立检出（`coordinator`）**：
   - `git clone --depth 5 https://github.com/wzy-782/aria.git /home/wangziyi_google_com/B-Compatibility/scratch/repo && git -C ... checkout 30363f3fce92d64a106391eed2f660282293e095`
   - **结果**：成功检出 `30363f3`；`/home/wangziyi_google_com/aria` 未被改动。
2. **Path A 独立 Java PoC 编译与测试（`probe`、`coordinator` 复跑、`guides` 独立目录复跑）**：
   - `bash /home/wangziyi_google_com/B-Compatibility/scratch/probe/build.sh`
   - **结果**：基于 JDK `21.0.13.1` 与只读缓存 NeoForge `21.1.268` / MC `1.21.1` / JUnit `5.10.3` 类库编译通过（未写入 `~/.gradle` 或 `aria/`），**`3/3` JUnit 5 测试全部通过**（Coordinator 复跑耗时 `2952 ms`，`guides` 独立复跑耗时 `2977 ms`，`0 failed, 0 skipped`）：
     - `mainProbeSourcesContainZeroClientImports`：确认 `0` 个 `net.minecraft.client.*` 引用。
     - `extractsBrassIngotRawCopperMekanismAlloyAndPreservesCustomDynamicAcrossReload`：在真实 `Bootstrap` + `RecipeManager` + `Recipe.CODEC` + 离线模组序列化器下，实测 `create:mixing/brass_ingot`（`PARTIAL`、`#c:ingots/copper` x1 + `#c:ingots/zinc` x1 -> `create:brass_ingot` x2、`heat_requirement="heated"`）、`create:crushing/raw_copper`（`chance=0.75` `experience_nugget`）、`create:mixing/lava_from_cobble`（空 `getResultItem()` 仍保留 `50 mB` 熔岩输出）、`mekanism:metallurgic_infusing/alloy/infused`（空 `getIngredients()` 下仍提取 `SizedIngredient` 数量 + `#mekanism:redstone` `10` + `per_tick_usage=false`），同时 `minecraft:armor_dye`（`CustomRecipe`）保留 `UNSUPPORTED`，并验证 `Gen 1 -> Gen 2` 数据包重载覆盖/新增/删除生效。
     - `verifiesOptionalDependencyPresentVsMissingWithoutNoClassDefFoundError`：通过隔离 `URLClassLoader` 实测有/无真实 `create-1.21.1-6.0.10.jar` 与 `Mekanism-1.21.1-10.7.19.85.jar` 的软探测，以及禁用 `Recipe.CODEC` / `DataResult.error` 时 `OptionalModAdapter` 存在与缺失两种退化路径（零 `NoClassDefFoundError`）。
3. **基线聚合数据与交付目录卫生核查（`coordinator`）**：
   - Python 核查 `gametest_report.json`（`54` 个非零 `RecipeType` 合计 `4,947`）及 `find output/` 禁用文件类型扫描。
   - **结果**：确认 `0` 个 `.jar`/`.class`/`.db`/`.env`/`.token`/世界存档/私有仓库副本进入 `output/`。

---

## 3. 关键发现

1. **基线 2,049 条不支持配方的第一大阻塞点是 `isSpecial()` 误杀 + 缺少 `Recipe.CODEC` 提取**：
   - `RuntimeRegistryAndRecipeCapture.java:534` 将 `recipe.isSpecial()` 等同于 `CustomRecipe`，导致 `Create`（`550` 条）、`Mekanism`（`1,262` 条）、`Farmer's Delight` `CuttingBoardRecipe`（`105` 条）及部分 `Apotheosis` 配方因仅用于“隐藏原版配方书”的 `isSpecial()==true` 而被直接丢弃（打上 `1,944` 次 `dynamic_special_crafting`）。
   - 但**仅修 `isSpecial()` 仍不够**：`0/1,262` 条 Mekanism 配方覆写 `Recipe.getIngredients()`，`453/1,262` 条 Mekanism 与 `5/550` 条 Create 配方在 `getResultItem()` 返回 `EMPTY`，`SequencedAssemblyRecipe` 也不覆写 `getIngredients()`。**必须在 `CustomRecipe || SmithingTrimRecipe` 闸门之后优先执行 `Recipe.CODEC.encodeStart(RegistryOps, recipe)`**（Create 与 Mekanism 均实现双向 `MapCodec`），再走零硬依赖软适配器与标准方法兜底。
2. **JEI / EMI / REI 与 McInsight 均不适合作为主配方来源**：
   - **JEI（`19.76.1.484`）/ EMI（`1.1.24+1.21.1`）/ REI（`16.0.799`）全部仅在 `Dist.CLIENT` 初始化**，专用服务器与无头 `GameTestServer` 上没有任何插件或展示数据，且在客户端异步落后于 `ServerStartedEvent`；同时 JEI 的 `ChemicalStackHelper.getAmount()` 返回 `-1L`、概率只存在于悬停 Tooltip，EMI 会折叠单成员标签（如 `#mekanism:redstone`）且 `JemiRecipe` 丢弃 `RENDER_ONLY` 烈焰人燃烧室与 Create 概率，REI 在 1.21.1 NeoForge 既强依赖缺失的 `architectury` 又无 JEI 兼容层（对 Create/Mekanism/FD/Apotheosis 覆盖均为 `0`）。
   - **McInsight（`0.1.0-beta.5`）**：`InsightHttpServer` 仅在客户端启动，其 `GuideIndex` 绕过权限直接扫描 `assets/` 与 `config/ftbquests/quests/*.snbt`，`AdvancementCollector` 暴露未解锁的 `hidden: true` 进度，而其配方提取底层同样调用 `Recipe.CODEC`。
3. **必须严守三域边界、许可证限制与热重载契约**：
   - 指南（Patchouli 客户端 4 层锁 & `CC-BY-NC-SA-3.0` 禁复制；Modonomicon 服务端 `BookStatesSaveData`；FTB Quests `All Rights Reserved` & `TeamData` 防剧透门禁）、进度（`ServerPlayer.getAdvancements()`）与配方（`RecipeManager`）不能混用；在缺乏可信解锁状态时必须 Fail-Closed 返回 `UNKNOWN`/`HIDDEN`。
   - **KubeJS（`LGPL-3.0` 禁复制/子类化）与 CraftTweaker（`MIT`）**：`/kubejs reload server-scripts` 与 `/ct reload` **不会**刷新 `RecipeManager` 与标签，必须运行 `/reload`；`/reload` 期间 `McRegistrationHooks` 应在异步重建索引前先调用 `invalidate(...)` 消除旧代数瞬时脏读；`PlayerAdvancements.reload` 与 Modonomicon 建书晚于 `TagsUpdatedEvent`，不能共用 `GameEventCapture` 的同 tick 去重。
4. **基线聚合数据口径提醒**：
   - `j3_gametest_metrics.json` 中 `unsupportedCategoryCounts` 求和为 `11,026`（单配方多标签 + `OBS-J3-002` 双前缀重复），绝不能当作唯一配方数。`4,947` 条配方的真实互斥构成为：`2,867 SUPPORTED + 31 PARTIAL + 550 Create + 1,262 Mekanism + 237 残余`；其中 `31 PARTIAL` 与 `27` 条 `dynamic_special_crafting` 残余、`87` 条 `apotheosis/apothic_*` 在仅靠聚合 JSON 时无法精确归属到单条 ID，需实机抓包核对。

---

## 4. 待决事项与未验证项（严禁当作已实机通过）

1. **全量 22 模组 `runGameTestServer` 实机前后差集尚未运行**：本轮不改动生产 Mod 且独立 PoC 使用离线测试序列化器，因此只有 PoC 样集（`0/4 -> 4/4` 模组样例转为 `PARTIAL`）可计为已验证差集；`1,812`（Create+Mekanism）/`1,917`（含 FD `cutting`）属于静态/结构上界预测，待 J3.2-T1 实跑差集核定。
2. **未在真实图形客户端验证**：无 `DISPLAY`/GUI，JEI/EMI/REI 客户端界面行为、Patchouli 同步与 `/reload` 客户端交互均为源码/字节码静态审计，未实机运行。
3. **未装包模组实测缺口**：`Modonomicon`、`FTB Quests`、`FTB Teams`、`KubeJS`、`CraftTweaker`、`EMI`、`REI` 均未包含在 `.gametest_mods/` 中，结论基于 1.21.1 官方源码与 Maven 发行包。
4. **PoC 转正集成（`J3.2-T1`）待修正项**：`CodecRecipeSchemaExtractor` 需按 `recipeType`/字段名区分 Mekanism `ChemicalStack` 输出与 Create `FluidStack` 输出（不能只凭 `amount + id` 判成 `FLUID`），并补齐输出物品 `DataComponents` 透传及 `OptionalModAdapter` 化学输入结构化回退（不依赖 `toString()`）。

---

## 5. 下次最小可执行步骤

1. 基于 `origin/main` @ `99b617d671b6fc3a4cbd31bc10644af860eacd73`（已包含 J3.1 的 `P1-001` `DinicMaxFlow`、`P1-002` `4,096` 非标签上限、`P2-001` 栈级投影与 `P2-002` 代数刷新门控）及 [DECISION.md](DECISION.md) §5–§6 的 **`J3.2-T1` 任务卡**，在独立开发分支/副本修改 `RuntimeRegistryAndRecipeCapture`、`LocalModpackKnowledgeService` 与 `McRegistrationHooks`（保留 `P1-001..P2-002` 与 `captureRecipeCoverageReport`，不新增第三方 Mod 依赖）。
2. 在 `mod/` 中运行 `./gradlew verifyJavaToolchain test --rerun-tasks --no-daemon` 与 `./gradlew runGameTestServer --no-daemon`，记录 `99b617d`（`2,867 SUPPORTED / 31 PARTIAL / 2,049 UNSUPPORTED`）与 `J3.2-T1` 修改后的**真实 `RecipeSupportLevel` 前后差集**。
