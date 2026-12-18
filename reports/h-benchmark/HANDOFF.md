# Aria Team H — Performance & Benchmarking 交接简报 (`reports/h-benchmark/HANDOFF.md`)

> 本文件覆盖 **Wave 2（`main` 基线重测 + 数据驱动性能优化 + 确定性工作量计数回归测试）**，完整保留 Wave 1 原始基线产物（`baseline.md`、`raw/`、`datasets/`）供历史对照。

---

## 1. 分支、基线与合并状态

- **工作分支**：`h-benchmark/main-baseline-optimization`（绝不 force-push，不合并 `main`，不创建 PR）
- **Wave 2 起始基线（`origin/main` 实测起点）**：`50ca4915a064ae6b47c52970953cfa0ef8d6304c`（未修改前复现 `509/509` 单元测试 / `53` 类、`26/26` GameTest 全通过）
- **终验前已合并最新 `origin/main`（无 rebase）**：`3fce5815e87a38e6b6eb3b750aea6d2ca01c7c22`（合并提交 `2d5e74da`，自动合入 Team A PR #15/#17 与 Team G PR #16，**`0` 冲突**，尤其 `GameEventCapture.java` 零冲突）
- **运行环境与隔离纪律**：Minecraft `1.21.1` / NeoForge `21.1.268` / Eclipse Adoptium OpenJDK `21.0.13.1+2-LTS`（纯 Java 21）；全程在独立克隆目录构建与测试，未触碰其他会话工作树或任何真实游戏存档；全程 `env -u ARIA_LLM_API_KEY`，零外网模型调用、零付费凭据、零提交 `reports/gametest/**`、`reports/a-planning/run/**` 或 `mod/.gametest_mods/`。

---

## 2. 提交顺序与优化/修复清单（严格一修复一提交，基线先于生产代码）

### 2.1 Step 1 基线提交（先于任何 `mod/src/main/**` 修改）
1. **`a8563c12`** — `perf(h-benchmark): establish Wave 2 baseline on main 50ca491 before optimizations`
   - 升级纯 Java 压测框架（`AriaPerfBenchmark.java` v2，`62` 项操作 + GC 稳定常驻堆 + 规划器/8 本地工具只测不改）、升级 `audit_benchmark.py`（Wave 2 `9/9 PASS`）、新增 22-Mod 探针 `HBenchmarkMainPerfGameTests.java`（`@GameTestHolder(AriaGameTestMod.MOD_ID)`），归档 3× 22-Mod GameTest 与 4 档合成原始样本至 [`raw/main-50ca491/`](raw/main-50ca491/INDEX.json)，并提交 [`main-50ca491-baseline.md`](main-50ca491-baseline.md)。

### 2.2 Step 2 性能优化提交（6 个独立实测提交，每提交均含同机/同夹具/同 JVM 参数前后实测与 0 答案差异）
2. **`92e2e80a` (`P0a`)** — `perf(capture): single-pass registry/recipe capture optimizations (P0a)`
   - 单次采集内提置 `ModMachineConfigProbe` 快照（`RecipeCaptureContext`）、按采集会话缓存物品/方块/流体/化学品标签候选项与资源包 provenance 清理、增加 `stack.isComponentsPatchEmpty()` 零分配快路径与 `boundJsonObject` 零拷贝快路径、缓存冻结注册表基础物品名称/描述（始终现读实时标签）、`ClassValue` 缓存反射并消除 `RECIPE_RECORD_CACHE` 循环中 `.clear()` 抖动。
   - **22-Mod 实测前后**：冷采集（清缓存，`N=15`）P50 `220.157 -> 72.506 ms`（`-67.1%`，`3.04×`），P95 `236.367 -> 98.114 ms`，瞬态分配 `204.86 -> 67.78 MiB`（`-66.9%`）；同 `RecipeManager` 暖重复 P95 `63.616 -> 26.286 ms`。
3. **`3d65b399` (`P0b`)** — `perf(capture): tick-spread IncrementalCaptureSession and cross-reload immutable-pack cache (P0b)`
   - 新增 `RuntimeRegistryAndRecipeCapture.IncrementalCaptureSession`（单 tick 上限 `12 ms` / `500` 工作单元，覆盖物品、标签、逐包 provenance、配方分批与定稿），接入 `GameEventCapture.onServerStarted` / `recaptureKnowledgeAsync` / `onServerTickPost`（空闲 tick 单次空判断 `0 B` 分配）；新增保守跨重载不可变包缓存（仅缓存 `vanilla` / `mod:*` 且 `packCount == 1`、未覆盖、非 `UNSUPPORTED` 的配方，校验类/类型/序列化器/注册表身份/配置指纹/所读全部标签哈希与浅层原版签名；绝不缓存外部数据包、`create:dynamic_data` 或自定义不透明原料）。
   - **为什么留在 `Server thread` 分帧而不移到后台线程**：原版 `Ingredient.getItems()` 在读取实时 `BuiltInRegistries.ITEM` 标签绑定时惰性写入非 `volatile` 字段 `itemStacks`；`/reload` 期间主线程关闭旧 `CloseableResourceManager`；`Recipe.CODEC` 与模组配方/配置探测默认主线程亲和。因此所有 MC 对象读取安全留在主线程并分帧限预算，仅不可变纯 Java 索引构建留在后台 `aria-knowledge-indexer`。
   - **22-Mod 实测前后**：全清缓存冷分帧采集（`N=209` 切片，`0 GC`）**P50 `5.598 ms` / P95 `12.221 ms` / Max `29.994 ms`**（相对 `236.367 ms` P95 降幅 **`19.3×`**）；真实 `/reload` Aria 主线程采集（`N=3` 原值，`6/6 < 50 ms`，零死锁通过 `J3ModpackAndVisibilityGameTests`）：加载 `[44.952, 43.224, 46.216]` ms、移除 `[32.637, 36.152, 32.994]` ms（`TagsUpdatedEvent` 总括号降 `-81.2% / -83.3%`）；暖重复 P95 **`8.071 ms`**（`-87.3%`，分配 `3.58 MiB` `-93.8%`）；静默空闲 tick P95 `0.0002 ms` / `0 B`。
4. **`fdd9d6cc` (`P1`)** — `perf(knowledge): eliminate eager tag expansion, shrink index heap, and optimize exact-ID/output lookups (P1)`
   - 移除 `inputItemToRecipeIds` 中冗余的标签成员全展开（查询侧走 `itemToTags -> inputTagToRecipeIds`，保留精确 `ROLE_TOOL`/`ROLE_CATALYST` 评分与 `#tag` 传递重叠语义）；消除 `collectCandidateUsages` 精确 ID 死扫描（`0` 次 `findMatchingItems` 扫描）；零正则词元化与紧凑倒排表、最稀缺词元预过滤与 Step 4 `outputMatchesQueryFast` 优化。
   - **实测前后**：合成 `large` `index_build` P50 `1,510.66 -> 326.66 ms`（`-78.4%`，`4.62×`），GC `60/559 ms -> 5/58 ms`；GC 稳定常驻堆 `large` **`41.812 -> 16.904 MiB`（`-59.6%`）**、22-Mod **`3.240 -> 1.257 MiB`（`-61.2%`）**；22-Mod 异步构建 P50 `120.12 -> 14.76 ms`（`8.14×`），瞬态分配 `100.93 -> 9.67 MiB`（`-90.4%`）；真实 `/reload` 后 `INCOMPLETE` 窗口 `147.77 -> 28.99 ms`（`-80.4%`，`join()` 后 `127.89 -> 13.25 ms` `-89.6%`）；`large` `item_uses.t1000_item_000` **`260×`**、`evidence_generation.item_uses` **`7.62×`**、22-Mod `ev22.targeted_modded_block` `1.87×`（分配 `-84.3%`）。
5. **`4eb345bf` (`P2a`)** — `perf(inventory): add O(1) block-coordinate overlap index and zero-regex coord parser (P2a)`
   - 在 `InventoryScopeStore` 建立 `O(1)` `keysByBlockCoord` 方块坐标重叠索引、`insertSeqByKey` 保序及 `unknownEntryCount` 计数；在 `InventoryContainerSanitizer` 用零正则确定性解析器替代坐标正则。
   - **合成 `large` 实测前后**：`inventory_aggregation.ingest_containers` P50 **`40.261 -> 0.9715 ms`（`41.44×`，`-97.6%`）**，P95 **`44.653 -> 1.7132 ms`（`0 GC`）**，L/S 扩展倍率从 **`133.8×` 降至 `6.0×`**（容器数增 `17×`）。
6. **`86eaee73` (`P2b`)** — `perf(inventory): add inverted item-container index, full-scope projection cache, and single-pass countItems (P2b)`
   - 在 `InventoryScopeStore` 建立惰性增量 `itemId -> containerKeys` 倒排索引、`O(1)` 状态计数器与带实时/目标覆盖增量合并的全量投影缓存；在 `SaveScopedInventoryService` 实现单趟多目标 `countItems`、谓词下推与零正则 `ItemMatcher`。
   - **合成 `large` 实测前后（相对 `50ca491`）**：`inspect_filtered` **`525.6×`**（`3.905 -> 0.0074 ms`）、`count_concrete` **`57.6×`**、`count_tag_1000` **`42.6×`**、`inspect_full` **`38.9×`**、`ingest_containers` **`46.8×`**（`0.861 ms`）、`material_shortfall.tag_1000` **`36.7×`**（`14.223 -> 0.387 ms`）、只测不改的 `planning_tool.query_inventory_tag_1000` **`66.5×`** 与 `planning.prepare_turn_open_ended` **`6.44×`**（`31.86 -> 4.95 ms`）。
7. **`43508fb1` (`P2c`)** — `perf(evidence): eliminate redundant shortfall inventory scan, lazy pools, and precompiled patterns (P2c)`
   - 在 `DefaultTurnEvidenceProvider` 复用 `computeAndAttachShortfalls` 已获取的容器快照给 `attachContainersHoldingShortfallMaterials`（每请求最多 `1` 次 `inspectInventoryForItems`、`0` 次全量 `inspectInventory`）、惰性构造 `InventoryPools`、单标签零拷贝集合与预编译 `Pattern`。
   - **实测前后（叠加 `P2b` / 相对 `50ca491`）**：`large` `item_count_tag_1000` **`2.17×`（`64.0×` vs 基线）**、`recipe_diagnosis` **`1.22×`（`62.5×` vs 基线）**；22-Mod `ev22.recipe_diagnosis` `-28.1%`（分配 `68.2 -> 36.8 KiB`）、`tool22.query_inventory_tag_large` `-50.3%`（分配 `94.6 -> 26.7 KiB`）。

### 2.3 独立正确性修复提交（与性能优化分开列示）
8. **`ca394b53`（Correctness Fix — Gap 4b）** — `fix(evidence): check pending reload generation on findRecipeById lookups (Gap 4b)`
   - 仅修改 owned 文件 `DefaultTurnEvidenceProvider.java`（不改 `ModpackKnowledgePort` API，复用已有 `requestedGeneration()` / `publishedGeneration()`），修补 `findRecipeById` 两处调用在异步重载重建期间误标 `VERIFIED_CURRENT` 的缺口，改为一致标记 `INCOMPLETE (index_rebuilding_pending_gen_<N>)`，并配套 3 项确定性门闩测试（`DefaultTurnEvidenceProviderReloadFreshnessTest.java`）。
   - **Wave 1 遗留 4 项缺口最终状态**：(1) 64 成员截断已修复（`50ca491`）；(2) 128 成员截断计数/缺口路径已修复（`resolveTagMembers` 展示接口保留契约 128 上限）；(3) 重叠原料双计已修复（`50ca491` Dinic 最大流）；(4) 重载旧结果窗口——异步重建期已缩短 `-80.4%`（`147.8 -> 24.3 ms`，`join()` 后 `9.4 ms`）且 Gap 4b `findRecipeById` 现已同步降级为 `INCOMPLETE`；主线程派发前窗口（Gap 4a，现压缩至 `40–48 ms`）因 `ModpackKnowledgePort` 接口锁定不增新方法而保留说明。

### 2.4 Step 3 确定性工作量计数回归测试与合并提交
9. **`071f116b`** — `test(perf): add deterministic work-counting regression suite and update Wave-2 bench docs`
   - 新增 `mod/src/test/java/com/aria/companion/perf/` 下 5 个测试文件 / 8 项确定性工作量计数 `@Test`（**零墙钟断言**），并在独立临时克隆中逐项回退 `P0a/P0b/P1/P2a/P2b/P2c` 验证 **7/7 回退必败**；更新便携式一键压测文档 [`bench/BENCH_README.md`](bench/BENCH_README.md)。
10. **`2d5e74da`** — 合并最新 `origin/main`（`3fce5815`），无 rebase，零冲突。

---

## 3. Step 2 硬目标达成总表（明确区分 22-Mod 实机、合成数据与未实测项）

### 3.1 22-Mod 真实 NeoForge `1.21.1` GameTestServer 实测（3× 无争用，`-Xmx4G`，归档于 `raw/opt_commits/06_p2c_evidence_provider_dedup/`）

| 目标项 | `50ca491` 基线 | 优化后（`P0a..P2c` 3× 合并） | 合并 `3fce581` 后终验（单次全套） | 目标达标 |
|---|---:|---:|---:|:---:|
| **1. 主线程单次 Aria 任务 `<= 50 ms` P95** — 冷启采集 | 同步 P50 `220.16` / **P95 `236.37 ms`**（`204.9 MiB`） | 分帧（`N=220` 切片，`0 GC`）P50 `7.03` / **P95 `13.30 ms`** / Max `33.43 ms` | 分帧 P50 `6.50` / **P95 `13.84 ms`** / Max `34.23 ms` | **PASS**（`3.76×` 余量） |
| **1. 主线程单次 Aria 任务 `<= 50 ms` P95** — 暖重复采集 | P50 `54.71` / **P95 `63.62 ms`**（`57.3 MiB`） | P50 `7.26` / **P95 `7.93 ms`**（`3.58 MiB`，`0 GC`） | P50 `7.02` / **P95 `7.35 ms`** | **PASS**（`-87.5%`） |
| **1. 主线程单次 Aria 任务 `<= 50 ms` P95** — 真实 `/reload` | `TagsUpdated` 括号 `328.6–335.9`（载）/ `281.1–306.3 ms`（移） | Aria 主线程原值（`N=3`, `P95=N/A`）：载 **`[41.31, 41.70, 40.42]` ms**、移 **`[34.15, 34.25, 38.26]` ms**（6/6 `< 50 ms`；总括号 `58.2 / 50.8 ms` `-82.5% / -82.9%`） | Aria 主线程：载 **`48.29 ms`**、移 **`35.54 ms`** | **PASS**（零死锁） |
| **2. 每轮对话主线程采集 `< 10 ms` P95** | 模组方块 P95 `1.265 ms` / 异步桥 `1.282 ms` | 模组方块 P95 **`1.013 ms`** / 异步桥 **`1.263 ms`**（`0 GC`） | 模组方块 P95 **`0.762 ms`** | **PASS**（`9.9×` 余量） |
| **3. 稳态每 tick 与事件钩子 `< 1 ms` P95（无分配尖峰）** | 空闲 tick P95 `0.0006 ms`（`0 B`）；第 20 移动 tick `0.0173 ms` | 空闲 tick P95 **`0.0005 ms`（`0 B`）**；第 20 移动 tick `0.0193 ms`；破坏/拾取/开箱/关箱 `0.027–0.156 ms`（`0 GC`） | 空闲 tick P95 **`0.0002 ms`**；第 20 移动 tick `0.0165 ms` | **PASS** |
| **后台索引构建 & 常驻堆（22-Mod）** | 异步构建 P95 `129.69 ms`（`100.9 MiB`）；常驻堆 `3.240 MiB`；重载窗口 `147.8 ms` | 异步构建 P50 **`15.04 ms`**（`-87.5%`）；常驻堆 **`1.257 MiB`（`-61.2%`）**；重载窗口 **`24.26 ms`**（`join()` 后 `9.44 ms`） | 异步构建 P95 **`19.09 ms`**；常驻堆 **`1.259 MiB`** | **大幅改善** |
| **普通游戏事件零模型调用** | `0` HTTP 命中（正对照 `1`） | `0` HTTP 命中（3/3，正对照 `1`） | `0` HTTP 命中（正对照 `1`，载荷 `8,583 B <= 65,536 B`） | **PASS** |

### 3.2 合成压力夹具 `small / medium / large` 实测（纯 Java 21，`-Xms512m -Xmx2g -XX:+UseG1GC`，绝不代表真实 Mod 兼容性）

| 操作（`large` 档：`30k` 物品 / `60k` 配方 / `544` 容器 / `14,252` 堆叠） | `50ca491` 基线 P50 / P95 (ms) | `P0a..P2c` P50 / P95 (ms) | 倍率 / 变化 | 目标与回归门禁 |
|---|---:|---:|---:|---|
| **4. 全部问题类型本地证据解析 `< 150 ms` P95（最重项）** | `material_shortfall.tag_1000` `14.22 / 18.03`；`evidence.item_uses` `10.31 / 11.34` | 最重项 `evidence.item_uses` **`0.969 / 1.063 ms`**；`material_shortfall.tag_1000` **`0.37 / 0.48 ms`** | **`10.64×` / `38.7×`** | **PASS**（余量 **`141×`**） |
| `evidence_generation.item_count_tag_1000` | `8.181 / 8.213` | **`0.128 / 0.186`** | **`64.0×`** | PASS |
| `evidence_generation.recipe_diagnosis` | `6.087 / 6.977` | **`0.097 / 0.124`** | **`62.5×`** | PASS |
| `inventory_aggregation.ingest_containers` | `40.261 / 44.653`（L/S `133.8×`） | **`0.952 / 1.397`**（L/S `5.5×`，`0 GC`） | **`42.29×`** | PASS |
| `inventory_aggregation.inspect_filtered` | `3.905 / 4.039` | **`0.0070 / 0.0189`**（`0 GC`） | **`555.54×`** | PASS |
| `inventory_aggregation.inspect_full` | `5.058 / 5.851` | **`0.137 / 0.172`**（`0 GC`） | **`36.97×`** | PASS |
| `item_uses.t1000_item_000` | `12.579 / 13.004` | **`0.050 / 0.114`** | **`253.03×`** | PASS |
| `index_build` / `reload_index`（预热 `N=10`） | `1,510.7 / 1,529.8` & `1,512.3 / 1,530.7` | **`360.8 / 457.8`** & **`323.4 / 340.1`**（GC `60->5`） | **`4.19×` / `4.68×`** | PASS |
| **GC 稳定常驻堆 (`retained_heap`, `large`)** | `41.812 MiB` | **`16.904 MiB`**（`small` `2.00`、`medium` `9.14 MiB`） | **`-59.6%`** | PASS |
| *只测不改* `planning.prepare_turn_open_ended` | `31.860 / 35.082` | **`5.20 / 6.18`**（`0 GC`） | **`6.13×`** | PASS（`planning/**` 零修改） |
| *只测不改* `planning_tool.query_inventory_tag_1000` | `8.200 / 8.414` | **`0.201 / 0.254`**（`0 GC`） | **`40.88×`** | PASS（`planning/**` 零修改） |
| **5. `<= 10%` 回归门禁 & 结果等价** | `62/62` 基准 | **`0/62` `large` 实质（`> 0.1 ms`）回归**（`8` 项微秒级噪声抖动，最大 `+0.091 ms`）；S/M/L **`62/62` 冷+热 `0` 答案差异** | — | **PASS** |

### 3.3 明确未实测项（严禁外推或视作实机已通过）
1. **真实 200–400 Mod 大型整合包实机测试**：本轮未安装、未分发、未实测真实 200–400 Mod 整合包；虽 `IncrementalCaptureSession` 理论上按 `12 ms / 500` 工作单元分帧，但真实大型整合包的 `MultiPackResourceManager` 包扫描、跨模组 Codec 异常、客户端 FPS/Spark MSPT 与 `/reload` 仍未实测，须按 [`game/real_modpack_steps.md`](game/real_modpack_steps.md) 在干净独立实例实测。
2. **桌面客户端 OpenGL GUI 渲染与中文输入法（IME）**：无头 Linux 环境无法验证客户端渲染与 IME。
3. **AE2 / Refined Storage / KubeJS / FTB Quests 实装运行时**：22-Mod GameTest 未加载上述模组（注：若运行时模组在内存中不经 `ResourceManager` 原地篡改 `vanilla`/`mod:*` 配方，跨重载不可变包缓存已对原版配方校验浅层原料数/产物签名，但第三方自定义配方仍依赖 pack 来源区分）。
4. **真实付费云端模型端到端延迟与质量**：全程 `env -u ARIA_LLM_API_KEY`，未调用真实云端模型。

---

## 4. 修改的生产文件清单（供 Team B 规划参考，相对 `origin/main` 仅 13 个文件）

- `mod/src/main/java/com/aria/companion/game/GameEventCapture.java`（**`0` 行 import 修改**，仅修改允许的知识采集方法、`onServerTickPost`、经主审授权的 `onServerStopping` 两行停服清理及 `recaptureKnowledgeAsync` Javadoc，并新增私有字段/辅助方法；已与 Team G PR #16 零冲突合并）
- `mod/src/main/java/com/aria/companion/game/RuntimeRegistryAndRecipeCapture.java`
- `mod/src/main/java/com/aria/companion/game/recipe/BoundedRecipeCodecExtractor.java`
- `mod/src/main/java/com/aria/companion/game/recipe/RecipeCaptureContext.java` *(新增)*
- `mod/src/main/java/com/aria/companion/game/recipe/mods/CreateRecipeInterpreter.java`
- `mod/src/main/java/com/aria/companion/game/recipe/mods/MekanismRecipeInterpreter.java`
- `mod/src/main/java/com/aria/companion/game/recipe/mods/ModMachineConfigProbe.java`
- `mod/src/main/java/com/aria/companion/game/recipe/mods/ModRecipeInterpreters.java`
- `mod/src/main/java/com/aria/companion/inventory/InventoryContainerSanitizer.java`
- `mod/src/main/java/com/aria/companion/inventory/InventoryScopeStore.java`
- `mod/src/main/java/com/aria/companion/inventory/SaveScopedInventoryService.java`
- `mod/src/main/java/com/aria/companion/tools/DefaultTurnEvidenceProvider.java`
- `mod/src/main/java/com/aria/companion/tools/LocalModpackKnowledgeService.java`

> **严格未修改**：`SnapshotCapture.java`、`GenericObjectPerceptionCapture.java`、`ExplorationObservationRecorder.java`、`InstalledModCatalogService.java`、`planning/**`、`runtime/**`、`providers/**`、`memory/**`、`bridge/**`、`client/**`、`protocol/**`、`AriaCompanionEntity.java`、`AriaWorldData.java`、`McRegistrationHooks.java`、`mod/build.gradle`、根目录 `STATUS.md`。

---

## 5. 最终验收命令与精确结果（合并 `origin/main` `3fce5815` 后）

| 检查项 | 精确命令 | 实测结果 |
|---|---|---|
| 1. 工具链 + 全量单测 + 构建 | `cd mod && env -u ARIA_LLM_API_KEY ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon` | **PASS**（41s；**`564` 单元测试 / `66` 测试类：`563` PASS、`0` FAIL、`0` ERROR、`1` SKIP** — 跳过项为 Team A 显式 opt-in 联网评估 `DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn`） |
| 2. 22-Mod 真实 GameTestServer | `cd mod && env -u ARIA_LLM_API_KEY ./gradlew runGameTestServer --no-daemon` | **PASS**（32s；**`35/35` GameTest 全通过**，耗时 `13.68 s`；已恢复 `reports/gametest` 与 `reports/a-planning/run`） |
| 3. 产物 JAR 审计 | `aria-neoforge-1.21.1-0.1.0.jar`（SHA-256 `efd451839e42c4c293f2a509ad52d12d8362039cddc2b51cd3ab096712b91056`） | **PASS**（`436/436` 类均为 Java 21 `major=65`，`409` 个 common 类 `0` 处 `client` 引用，`0` 测试/GameTest/基准类，`0` 第三方 JAR 或凭据） |
| 4. 压测框架无依赖自检 | `env -i PATH="/usr/bin:/bin" reports/h-benchmark/bench/run_bench.sh --self-test` | **PASS**（`7/7` 校验组通过，零 Java/Gradle 依赖） |
| 5. 合并后 `pilot` 纯 Java 复跑 | `reports/h-benchmark/bench/run_bench.sh --tier pilot --jar mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar --fixture reports/h-benchmark/datasets/pilot.json --jvm-args "-Xms512m -Xmx2g -XX:+UseG1GC"` | **PASS**（冷 `62/62` + 热 `62/62` 全通过，`http_hits = 0`，`5/5` 独立冷启 PID） |
| 6. 确定性计数测试回退验证 | 独立临时克隆逐提交回退 `P0a/P0b/P1/P2a/P2b/P2c` 运行 `com.aria.companion.perf.*` | **PASS**（`7/7` 验证：未回退 `8/8 PASS`，逐一回退均准确触发对应计数测试 FAIL） |

---

## 6. 剩余风险与后续最小步骤

1. **真实 200–400 Mod 实机验证**：待在干净独立实例按 [`game/real_modpack_steps.md`](game/real_modpack_steps.md) 实测真实大型整合包的分帧启动总 tick 数、Spark MSPT 与 `/reload` 耗时。
2. **Gap 4a 派发前窗口**：当前 `ModpackKnowledgePort` 保持不变，主线程 `/reload` 采集期间（已压至 `40–48 ms`）旧快照仍带 `VERIFIED_CURRENT`；若后续允许扩展 `ModpackKnowledgePort` 增加 `markReloadPending(long nextGen)`，可将 Gap 4a 彻底归零。
3. **跨重载不可变包缓存假设**：依赖第三方模组（如 KubeJS / CraftTweaker）通过非 `vanilla`/`mod:*` 来源包注入修改；若未来接入直接反射篡改内存 `Recipe<?>` 实例且伪装为 `mod:*` 来源的模组，建议提供配置开关关闭 `IMMUTABLE_PACK_RECIPE_CACHE`。
4. **技术负责人合入前动作**：审阅已推送分支 `origin h-benchmark/main-baseline-optimization` 与 [`REVIEW.md`](REVIEW.md)，确认 13 个生产文件变更列表后发起 PR。

---

## 7. 主审代码评审缺陷闭环附注（Lead Review Fix Round）

在推送分支 `2d72180c` 之上合并最新 `origin/main`（`c998cc1a03e74fc49f5bd06590e69e192029f4d2`，合并提交 `a973cdef`，含 PR #18/#19/#20，**`0` 冲突**，无 rebase），并按主审意见闭环全部 `2` 项 P1、`2` 项 P2 与 `5` 项 P3 清理（仅修改已授权的 5 个自有生产文件 + 3 个测试文件，未新增任何多 MB `raw/` 归档）：

### 7.1 闭环清单（全部配套零墙钟断言的确定性单测）
- **[P1-1] `RuntimeRegistryAndRecipeCapture.java`**（关闭 `IMMUTABLE_PACK_RECIPE_CACHE` 跨 `/reload` 过时配方漏洞）：
  1. `ShallowVanillaSignature` 纳入 `AbstractCookingRecipe.getCookingTime()` 及零分配校验 `matchesShallowVanillaSignature`。
  2. `SmithingTransformRecipe` / `SmithingTrimRecipe` 跳过 `IMMUTABLE_PACK_RECIPE_CACHE` 读写。
  3. 每次采集自动检测运行时配方改写环境（`installedMods` 含 `kubejs`/`crafttweaker`/`zenscript`/`morejs` 或 `ResourceManager.listPacks()` 含非标准虚拟脚本包，且对 `vanilla`/`mod/*`/`mod_data`/`create:dynamic_data` 等标准/内建包零误报）；检测到后禁用无完整实时签名的缓存命中与写入。
  4. 即使未检测到脚本模组，对具备非空原料或非空产物的非原版单包配方也附加并校验实时浅层签名。
- **[P1-2] `GameEventCapture.java`**：在 `onServerStopping` 中 `knowledgeGeneration.incrementAndGet()` 之后立即调用 `cancelActiveCaptureSession("server_stopping")` 并设置 `this.activeCaptureGeneration = stopGen`（`0` 行 import 修改），防止退出单人存档时泄漏停服 `MinecraftServer` 引用或遗留未完成 future。
- **[P2-1] `InventoryScopeStore.java`**：修正 `STORAGE_VARIANT_ORDER` 比较器为 `Boolean.compare(a.componentSensitive, b.componentSensitive)`，与 `SaveScopedInventoryService.ITEM_TOTAL_ORDER` 一致（平庸普通变体优先于带组件变体）。
- **[P2-2] `RuntimeRegistryAndRecipeCapture.java`**：`ItemMetaCache` 增加 `WeakReference<net.minecraft.locale.Language>`（取自 common 安全的 `Language.getInstance()`，零 `client` 引用）并在 `computeContextFingerprint` 混入 `displayNamesFingerprint`，确保单人服切换语言（`en_us` ↔ `zh_cn`）后立即刷新物品与配方显示名。
- **[P3-1..4] 清理与补齐**：`InventoryScopeStore.onSessionEnded` 降级 `VERIFIED_CURRENT` 时同步清理 `containersWithUnsupportedReasons`；`DefaultTurnEvidenceProvider` 第 3 处 `svc.findRecipeById(usage.recipeId())` 回退循环补齐 `publishedGeneration()` 异步重载新鲜度检查；删除死私有方法 `RuntimeRegistryAndRecipeCapture.getOrBuildItemMetaCache` 与 `InventoryContainerSanitizer.containsAny`；补充 `GameEventCapture.recaptureKnowledgeAsync()` 分帧完成且禁止主线程同步阻塞的 Javadoc。

### 7.2 缺陷闭环终验结果（合并 `c998cc1a` 后）

| 检查项 | 精确命令 | 实测结果 |
|---|---|---|
| 1. 工具链 + 全量单测 + 构建 | `cd mod && env -u ARIA_LLM_API_KEY ./gradlew verifyJavaToolchain test build --rerun-tasks --no-build-cache --no-daemon` | **PASS**（43s；**`606` 单元测试 / `71` 测试类：`605` PASS、`0` FAIL、`0` ERROR、`1` SKIP** — 跳过项为 `DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn`；新增 8 项确定性回归测试零墙钟断言） |
| 2. 22-Mod 真实 GameTestServer（3 次复验） | `cd mod && env -u ARIA_LLM_API_KEY ./gradlew runGameTestServer --no-build-cache --no-daemon` | **PASS**（3/3 次 **`37/37` GameTest 全通过**，`13.26–13.94 s`；冷分帧切片 P95 `[13.40, 10.52, 14.31]` ms；真实 `/reload` Aria 主线程原值加载 `[45.04, 54.24, 45.38]` ms（中位 **`45.38 ms`**）、移除 `[38.24, 33.81, 36.58]` ms（中位 **`36.58 ms`**）；已还原 `reports/gametest` 与 `reports/a-planning/run`） |
| 3. 压测框架无依赖自检 | `env -i PATH="/usr/bin:/bin" reports/h-benchmark/bench/run_bench.sh --self-test` | **PASS**（**`7/7`**） |
| 4. 产物 JAR 与 import 审计 | `aria-neoforge-1.21.1-0.1.0.jar`（SHA-256 `22f9eb011f408aa6cd7af7876dce9334d01c5157fa199fe0b83516da26bcb5ef`） | **PASS**（`439/439` 类均为 Java 21 `major=65`，`409` 个 common 类 `0` 处 `client` 引用，`0` 测试/GameTest/基准类，`GameEventCapture.java` `0` 行 import 修改） |

- **剩余边界说明**：对于**未声明脚本模组/虚拟包**的未知模组在内存中直接篡改纯流体或自定义字段配方（`getIngredients()` 为空且 `getResultItem()` 为空），跨重载不可变包缓存仍无法通过通用浅层签名感知（详见 [`REVIEW.md`](REVIEW.md) §8）；真实 200–400 Mod 大包、客户端 GUI/IME 与实装 KubeJS/CraftTweaker 运行时仍未实测。
