# Aria 纯 Java 模组：干净独立实例实机大型整合包（200–400 模组）验证指南

> **适用基准版本**：Aria baseline commit `30363f3fce92d64a106391eed2f660282293e095`（Minecraft `1.21.1` / NeoForge `21.1.268` / Java `21`）
> **安全边界声明**：本指南全程仅使用**全新隔离测试实例**与**全新测试存档**。**严禁**覆盖或修改主力游玩存档、**严禁**改动日常主力整合包实例、**严禁**打包/再分发任何第三方模组 JAR 或游戏资产、**严禁**将真实云端 API Key 写入整合包目录或日志。

---

## 1. 为什么必须区分「GameTest 证据」与「实机大型整合包验收」

当前 H-Benchmark 在无头 Linux 环境下获得的实时 NeoForge `GameTestServer` 证据仅覆盖 **22 个真实模组**（`2,749` 注册物品、`708` 标签、`4,947` 配方），并采用合成基准外推至 `30,000` 物品 / `60,000` 配方。以下维度**只能**在真实桌面客户端 + 200–400 模组整合包实例中实测确认：

| 维度 | 22 模组无头 GameTest 能否证明？ | 实机大型整合包（200–400 模组）必须实测项 |
|---|---|---|
| `RuntimeRegistryAndRecipeCapture` 主线程采集耗时 | 仅证明 22 模组规模（~200 ms 级），**不能**证明 200–400 模组不掉帧 | 进入世界与 `/reload` 时 Server thread 单帧卡顿、是否触发 `Can't keep up!` |
| `LocalModpackKnowledgeService` 后台重建耗时与内存峰值 | 仅证明 ~5,000 配方规模，**不能**证明 3 万–6 万配方下的 GC 停顿与堆占用 | `-Xlog:gc*` 停顿时长、后台线程 `aria-knowledge-indexer` 重建时长与旧快照窗口 |
| 真实大包模组兼容与 `RuntimeDistCleaner` 安全性 | 仅覆盖已纳入的 22 个模组 | 200–400 模组（含 AE2 / Refined Storage / Create / Mekanism / KubeJS / FTB Quests 等）下零崩溃、零 `RuntimeDistCleaner` 报错 |
| OpenGL 客户端渲染、中文 IME 输入法与 UI 缩放 | **完全未验证**（无头服务端不加载 `net.minecraft.client.*`） | `AriaDialogueScreen` / `AriaSettingsScreen` / 伙伴渲染、中文选词、窗口缩放与 Esc 不暂停 |
| AE2 / Refined Storage / 跨维网络存储实机交互 | **完全未验证**（当前 22 模组实例未装 AE2/RS） | 打开 ME 终端 / RS 网格时是否诚实标记 `UNKNOWN`（不虚构库存、不崩溃） |
| 真实云端模型（可选） | **完全未验证**（基准全程 `127.0.0.1` 本地 mock 或离线测试模式） | 如需测试云端，仅在会话内按需输入 Key，观察真实端到端延迟与中文回答质量 |

---

## 2. 准备工作：创建完全隔离的干净测试实例（零污染主力环境）

### 2.1 构建本地 Aria JAR（无需联网下载任何第三方 JAR）

在 Aria 仓库根目录执行（以 Linux/macOS Bash 与 Windows 11 PowerShell 分别给出）：

```bash
# Linux / macOS（使用 JDK 21）
cd /path/to/aria/mod
env -u ARIA_LLM_API_KEY JAVA_HOME=/path/to/aria/.tools/jdk-21 ./gradlew verifyJavaToolchain build --no-daemon
ls -lh build/libs/aria-neoforge-1.21.1-0.1.0.jar
```

```powershell
# Windows 11 PowerShell（使用 JDK 21）
cd C:\path\to\aria
.\scripts\build_mod.ps1
Get-Item .\mod\build\libs\aria-neoforge-1.21.1-0.1.0.jar
```

> 仅复制产出物 `aria-neoforge-1.21.1-0.1.0.jar`（约 550 KB，MIT 许可原创纯 Java 模组，零 Python/Node 依赖）。**不要**把 `mod/.gametest_mods/` 里的测试模组复制进整合包。

### 2.2 在 Prism Launcher（推荐）或独立目录创建隔离实例

1. **方案 A（推荐）：在 Prism Launcher 中“复制/新建”干净测试实例**
   - 如果你要测试某个已有 200–400 模组 NeoForge `1.21.1` 整合包（例如 ATM10 / 自建大型包）：
     - 在 Prism Launcher 右键该整合包 → **Copy Instance（复制实例）**，命名为 `Aria-Bench-200Mod-Clean`；
     - **取消勾选**“Copy saves（复制存档）”，确保新实例的 `saves/` 目录**完全为空**；
     - 确认该实例的 Minecraft 版本为 `1.21.1`、NeoForge 为 `21.1.x`（建议 `>= 21.1.211`，本基准在 `21.1.268` 验证）；
     - 将 `aria-neoforge-1.21.1-0.1.0.jar` 放入新实例的 `minecraft/mods/` 目录（绝不放入原主力实例）。
   - 如果想从零验证纯独立实例：新建一个 `Minecraft 1.21.1 + NeoForge 21.1.268` 空实例，由用户自行从 Modrinth / CurseForge 官方渠道安装目标整合包（不要从非官方渠道下载未审计脚本）。

2. **方案 B：独立无头/专用服务端（用于精确复测服务器 Tick MSPT 与 `/reload` 抖动）**
   - 新建独立目录（例如 `~/mc-aria-clean-server/`），安装官方 NeoForge `1.21.1` 服务端；
   - 放入整合包服务端 `mods/` 与 `aria-neoforge-1.21.1-0.1.0.jar`，使用全新 `world/` 目录启动。

3. **可选观测模组（强烈推荐单独安装于此测试实例，仅用于性能观测）**
   - **Spark**（`spark` for NeoForge 1.21.1，官方 Modrinth/CurseForge 获取）：用于精准采集 `Server thread` 火焰图、MSPT（P50/P95/Max）、GC 停顿与内存分配。

---

## 3. 推荐 JVM 与运行模式参数（含零付费离线与 GC 观测）

### 3.1 零费用纯本地性能/稳定性验收（推荐先跑这一档）

在 Prism Launcher → `Edit Instance` → `Settings` → `Java arguments` 中填入（按本机内存调整 `-Xms/-Xmx`，200–400 模组通常建议 `8G`–`12G`；GC 日志路径请替换为该测试实例内的新目录）：

```text
-Xms8G -Xmx8G
-XX:+UseG1GC
-XX:+UnlockExperimentalVMOptions
-XX:G1NewSizePercent=20
-XX:G1ReservePercent=20
-XX:MaxGCPauseMillis=50
-XX:G1HeapRegionSize=32M
-Daria.runtime.mode=java_offline_test
-Xlog:gc*,gc+age=trace,safepoint:file=logs/aria_gc.log:time,uptime,level,tags:filecount=3,filesize=20M
```

> **参数说明**：
> - `-Daria.runtime.mode=java_offline_test`：显式启用纯 Java 离线测试模式（**零云端 API 调用、零费用**），但依然完整执行真实世界启动采集、数据包重载重建、背包/双箱/拆箱追踪、可见性过滤与 UI 渲染。
> - 如需在第二步验证真实 `JAVA_LIVE` 云端模式（或本地回环 mock HTTP），移除 `-Daria.runtime.mode=java_offline_test`（默认即 `java_live`）；未配置 API Key 时 `java_live` 会严格 fail-closed 报错 `missing_api_key`，绝不静默发请求。
> - **禁用任何预置付费 Key 环境变量**：启动前确保终端未残留 `ARIA_LLM_API_KEY`。
> - 如需记录更细的 Aria 调试日志，可在启动器附加 `-Dforge.logging.console.level=info` 并观察 `logs/debug.log`（NeoForge 默认会把 `DEBUG` 级日志写入 `logs/debug.log`，不会污染控制台）。

---

## 4. 关键日志标记（全部来自 `30363f3` 实际源码）

启动并进入世界后，在 `<instance>/minecraft/logs/latest.log`（及 `logs/debug.log`）检索以下**真实存在的日志标记**：

| 阶段 | 期望出现的正常标记（`latest.log` / `debug.log`） | 异常/失败红线标记（出现即需排查） |
|---|---|---|
| 模组通用初始化 | `[aria]: Aria companion common bootstrap initialized (schema v..., runtimeMode=...)` | 任何 `aria` 相关 `ModLoadingException` / `ClassNotFoundException` |
| 客户端 UI 与渲染注册 | `[aria]: Aria companion client UI, settings screen, and renderer hooks wired.` | 任何客户端渲染或按键绑定崩溃 |
| 进入测试世界（服务端启动采集） | `[aria.game.events]: Aria server game bridge attached (knowledgeGen=2)` | `Runtime registry/recipe capture failed (...)` 或 `ModpackKnowledgePort.updateFromCapture failed` |
| 第三方模组兼容性（安全红线） | 零 `RuntimeDistCleaner` 报错 | `[Server thread/ERROR]` 中出现 `RuntimeDistCleaner` / `Attempted to load class net/minecraft/client/...` |
| 玩家提问与证据构造 | 零 `WARN`/`ERROR`；`debug.log` 中不出现任何明文 API Key | `Turn context capture failed safely on server thread`、`TurnEvidenceProvider failed cleanly`、`Main-hand capture failed safely on server thread` |
| 服务器主线程负载观测 | `Reloading!` 前后无长时间卡死 | 反复出现 `Can't keep up! Is the server overloaded? Running ...ms or ... ticks behind` |

> **诚实观测局限提示（Baseline `30363f3`）**：
> 基线 `30363f3` 的生产代码在每次 `/reload` 时**尚未**向 `latest.log` 打印单次 `captureMs` / `buildMs` 的 `INFO` 摘要行（`Aria server game bridge attached (knowledgeGen=...)` 仅在 `ServerStartedEvent` 打印一次）。因此，大型整合包上的采集与后台重建精确耗时**必须结合 Spark 采样（`RuntimeRegistryAndRecipeCapture.captureOnServerThread` 与 `LocalModpackKnowledgeService.buildSnapshot`）、`latest.log` 时间戳以及 `logs/aria_gc.log` 共同读出**，切勿仅凭体感拍脑袋估数。

---

## 5. 分步实机验收流程（建议耗时 15–20 分钟）

### 步骤 1：创建两个隔离测试存档（World A 与 World B）

1. 启动测试实例，记录主菜单加载完成后的已加载模组数（例如 `284 mods loaded`）。
2. 新建单人世界 **`AriaBench_WorldA`**（推荐创造模式 + 超平坦或默认地形，开启作弊以执行 `/reload`、`/spark`、`/aria`）。
3. 进入世界后静置 30 秒等待区块加载平稳，执行：
   - `/aria status` — 确认输出中显示当前存档 `save_id` 前缀、同伴在场状态与模式（`JAVA_OFFLINE_TEST` 或 `JAVA_LIVE`）。
   - 打开 **F3**（或 `F3 + 2` 帧时间/Tick 图，MC 1.21.1 可用 `F3 + 3` 查看 Ping/Tick 面板）记录空载基线 **Server Tick MSPT** 与 FPS。
   - 若安装了 Spark：运行 `/spark tps` 记录基线 `TPS`、`MSPT (min / med / 95%ile / max)` 与堆使用率。

### 步骤 2：观测日常游戏事件（验证零卡顿与零后台模型调用）

1. 在 `WorldA` 放置：
   - 1 个**双箱**（左半放入 17 个铁锭 + 1 瓶治疗药水 II，右半放入 25 个铁锭 + 1 瓶剧毒药水）；
   - 1 个普通单箱（放入 10 个绿宝石）；
   - 如整合包包含 AE2 / Refined Storage，在旁边放置 1 个 ME 终端或 RS 网格并打开一次；
   - 如整合包包含 Create / Mekanism，在手持槽分别装备一件模组专属带组件道具（如 Create 扳手/黄铜手部零件、Mekanism 原子分解机）。
2. 若装有 Spark，开启 60 秒服务端采样：
   ```text
   /spark profiler start --thread "Server thread" --timeout 60
   ```
3. 依次打开双箱左半 → 关闭 → 打开双箱右半 → 关闭 → 打开单箱 → 关闭 → 破坏单箱 → 走动并拾取若干方块。
4. 观察：
   - 帧率与 MSPT 无肉眼卡顿；
   - 查看 `logs/latest.log` 与抓包/代理日志（如果处于 `JAVA_LIVE`）：日常开箱、关箱、破坏方块、拾取与站立等待期间**必须为 0 次云端 HTTP 请求**。
5. 按 `K`（或右键 Aria）打开私密中文对话面板，测试：
   - 确认中文输入法（微软拼音 / 搜狗 / Fcitx / IBus）选词候选框定位与输入正常；
   - 提问当前主手模组物品用途与配方（如 `怎么做铁镐，我缺什么材料？`），核对回复未发送到公屏聊天栏、未把未开箱战利品/隐藏任务泄露进回答；
   - 若打开过 AE2 / RS 终端，询问箱子/存储里有多少物品时，确认 Aria 诚实标示网络存储为未知/未支持，绝不胡报为 `0`。

### 步骤 3：真实 `/reload` 数据包重载卡顿与陈旧窗口观测

1. 在 `AriaBench_WorldA/datapacks/` 下放入一个临时测试数据包 `aria_bench_reload_test/`，包含：
   - `pack.mcmeta`（`pack_format: 48`）
   - `data/minecraft/recipe/shield.json`（将 `minecraft:shield` 的铁锭改为 `minecraft:copper_ingot`）
   - `data/aria_bench/recipe/copper_torch.json`（新增配方：`1x copper_ingot + 1x coal -> 4x torch`）
2. 开启 Spark 采样（同时采样 `Server thread` 与后台线程 `aria-knowledge-indexer`）：
   ```text
   /spark profiler start --thread "Server thread" --thread "aria-knowledge-indexer" --timeout 30
   ```
3. 执行 `/reload` 并立即记录：
   - 客户端/服务端主线程总卡顿时长（从聊天栏 `Reloading!` 到恢复可移动的秒表/日志时间戳差值，以及 Spark 中 `RuntimeRegistryAndRecipeCapture.captureOnServerThread` 占 `Server thread` 的真实毫秒数）；
   - `aria-knowledge-indexer` 线程在 Spark 中执行 `LocalModpackKnowledgeService.buildSnapshot` 的真实毫秒数；
   - **陈旧快照窗口验证**：`/reload` 完成瞬间立刻在面板询问 `minecraft:shield` 配方，观察是否短暂命中旧铁锭配方（`buildSnapshot` 仍在后台构建时预期可能命中旧快照），等待 1–2 秒后再次询问，确认已切换为新的**铜锭盾牌**配方且 `aria_bench:copper_torch` 可查；
   - 查看 `logs/aria_gc.log` 中对应时间窗的 GC 次数与单次最大停顿（`Pause Young` / `Pause Full`）。
4. 删除 `AriaBench_WorldA/datapacks/aria_bench_reload_test/`，再次执行 `/reload`，确认 `minecraft:shield` 恢复消耗 `minecraft:iron_ingot`，`aria_bench:copper_torch` 完全消失。

### 步骤 4：跨存档切换与内存清理验证（Save-Switch Checklist）

1. 在 `WorldA` 保持刚才的箱子观察记录后，退回主菜单（观察 `latest.log` 服务端正常关闭，无线程挂起或死锁）。
2. 新建并进入完全独立的第二个测试世界 **`AriaBench_WorldB`**。
3. 核对以下 5 项清单：
   - [ ] `/aria status` 显示的 `save_id` 前缀与 `WorldA` **完全不同**；
   - [ ] 打开对话面板询问 `WorldA` 中双箱里的 42 个铁锭或书签地点：Aria **完全不知道** `WorldA` 的容器与物品（零跨存档串档）；
   - [ ] 退回 `WorldA` 重新进入：先前开启的箱子不再被声称为 `VERIFIED_CURRENT`（当前正打开），而是降级为 `HISTORICAL_OBSERVATION`（或需重新打开才恢复实时核验）；
   - [ ] 连续切换 `WorldA → WorldB → WorldA` 共 3 次后，通过 `/spark heapsummary` 或 `logs/aria_gc.log` 观察 Full GC 后常驻堆内存（Live Set）未持续单调暴涨；
   - [ ] 退出游戏后检查 `config/aria-cloud.json` 与 `logs/latest.log` / `logs/debug.log`：确认**零明文 API Key** 落盘或泄露。

---

## 6. 实机验收通过标准 vs GameTest 仅限证据对照表

| 验收条目 | 22 模组 GameTest 结论（已测） | 实机大型整合包（200–400 模组）通过门槛（建议记录实际观测值） |
|---|---|---|
| 启动与全量注册表加载 | 22 模组 / 2,749 物品 / 4,947 配方零崩溃、零 `RuntimeDistCleaner` | 目标 200–400 模组零崩溃、零 `RuntimeDistCleaner`、零 `capture failed` WARN |
| `/reload` 服务器主线程采集卡顿 | 22 模组单次采集 ~180–230 ms（`Server thread`） | 记录真实 `RuntimeRegistryAndRecipeCapture` 耗时；如大包 > 1,000 ms 需明确标注为已知大包重载瓶颈（不可宣称无感） |
| 后台异步索引重建与陈旧窗口 | 22 模组后台构建 ~20–130 ms（`aria-knowledge-indexer`），构建期间并发读取返回旧代快照 | 记录 Spark 中 `buildSnapshot` 真实耗时及切换后新配方生效秒数；绝不出现永久卡在旧代或 `indexReady=false` |
| 日常游戏事件 0 模型调用 | 实测开/关箱、拆箱、重载、25 ticks 期间 `httpHits = 0` | 实机 60s 游玩 + 开关箱/拆箱/重载期间 `0` 次意外云端请求 |
| 跨存档隔离与卸载清理 | 单元测试 + GameTest 证实零串档 & `invalidate` 返回 `UNKNOWN` | `WorldA ↔ WorldB` 实机切换 3 次零串档、堆内存可回收、无线程泄漏 |
| 客户端 GUI / 中文 IME / AE2/RS 边界 | **未测**（无头服务端限制） | 实机逐项勾选通过，留存脱敏截图/Spark 摘要/日志时间戳作为实机证据 |

---

## 7. 测试后清理（零残留）

1. 直接在 Prism Launcher 中删除整个测试实例 `Aria-Bench-200Mod-Clean`（或删除独立测试目录 `~/mc-aria-clean-server/`）。
2. 如在本次实机测试中临时输入过云端 API Key：关闭游戏即从内存清零；如需确认，可检查测试实例删除前 `config/aria-cloud.json` 中不含密钥字段。
3. **请勿**将测试实例中的 `mods/`、`saves/`、`logs/` 完整文件直接提交到任何代码仓库或 benchmark 输出目录；仅提取脱敏后的指标表格（模组数量、物品/配方/标签数、Spark 关键方法耗时、GC 停顿统计、验收勾选状态）即可。
