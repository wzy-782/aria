# Aria — Minecraft Java 1.21.1 冒险规划同伴

**Aria** 是一位面向单人 Minecraft Java Edition（`1.21.1` / NeoForge）的旅行制图师同伴。她不是照本宣科的固定攻略机器人，也不是会越权执行指令的自动化外挂，而是记住当前存档里真正发生过的发现、翻车和约定，在玩家问出 **“我们接下来干嘛？”** 时结合眼下处境商量下一步的同行者。

> **状态说明（纯 Java 迁移进行中 — J0/J1/J2/J3 已验收，下一步 J4）**：Aria 已全面转向**纯 Java 单人 NeoForge 1.21.1 模组架构**，默认运行模式为 **`JAVA_LIVE`**（零 Python / 零 Node.js / 零外置 MCP 或本地 HTTP 服务前置；内建原生 Java 异步 OpenAI 兼容云端接入、游戏内简体中文设置界面、整合包物品/配方/标签本地索引、存档与玩家隔离背包/容器感知，以及隐藏任务/未开战利品防泄露可见性过滤；显式指定 `-Daria.runtime.mode=java_offline_test` 可运行纯 Java 离线测试模式；`JAVA_LIVE` 在未配置云端 API Key 时严格 fail-closed，绝不静默伪造答复）。旧版 Python 后端与评测框架（`backend/`、`eval/`、`scripts/`）仅作为迁移对照与开发评测工具保留，详见 [docs/java_migration_plan.md](docs/java_migration_plan.md)、[docs/j2_contract.md](docs/j2_contract.md)、[docs/j3_contract.md](docs/j3_contract.md)、[STATUS.md](STATUS.md) 与 [TESTING.md](TESTING.md)。

---

## 1. 环境要求

- **操作系统**：Windows 11（默认实机运行环境；同时支持 Linux 无头开发与测试）
- **纯 Java 模组核心能力（J1–J3 已实装）**：
  - **J1/J2**：原生 `DialogueViewState` / `AriaDialogueScreen` 与 `AriaSettingsScreen` 简体中文界面；会话内存绑定端点的掩码 API Key 管理（不写入存档/日志）；无阻塞本地回环校验、零自动重试、零空闲后台调用。
  - **J3（整合包理解、背包感知与信息可见性）**：服务端启动与数据包/标签重载时自动采集注册物品（`2,749`+）、标签（`708`+）与运行时 `RecipeManager` 配方（`4,947`+），在独立后台线程增量重建只读本地倒排索引（支持数据包配方覆盖与删除失效）；按 `(saveId, playerUuid)` 隔离随身携带、`VERIFIED_CURRENT` 当前开启容器、`HISTORICAL_OBSERVATION`（保留时间戳）、`INCOMPLETE` 与 `UNKNOWN`（绝不将未知悄悄算成 `0` 或空手），自动规范化双箱坐标避免重复计数并排除玩家自身格子泄露；未打开战利品箱、未加载区块（绝不强加载）及隐藏任务/奖励在构造模型上下文前严格剥离；受支持原版/标准配方给出确切材料缺口，含流体/气体/能量/多方块/自定义机器及 AE2/Refined Storage 存储的配方与容器则诚实标示边界与不支持项。

---

## 2. 模组 JAR 安装与运行模式

请使用一个**独立的测试实例与测试存档**（例如 Prism Launcher / 官方启动器新建的干净 NeoForge 1.21.1 实例），**不要直接覆盖或改动你的主力正式整合包**。

| 文件 | 放入位置 | 是否必需 | 说明 |
|---|---|---|---|
| `aria-neoforge-1.21.1-0.1.0.jar`（本地运行 `.\scripts\build_mod.ps1` 构建于 `mod/build/libs/`） | `<你的独立 MC 1.21.1 NeoForge 实例>/mods/` | **必需** | Aria 原创纯 Java NeoForge 1.21.1 模组（[MIT License](LICENSE)，无外部依赖） |

### 运行模式选择（`aria.runtime.mode` / `ARIA_RUNTIME_MODE`）

- **`java_live`（默认）**：纯 Java 云端推理模式。未配置有效 API Key/服务商时明确提示错误，绝不静默降级或伪造答复。
- **`java_offline_test`（显式开启）**：纯 Java 离线测试模式（JVM 参数 `-Daria.runtime.mode=java_offline_test` 或环境变量 `ARIA_RUNTIME_MODE=java_offline_test`），零网络、零 Python/Node，读取真实主手物品快照并返回带 `[离线测试模式]` 标记的测试回复。
- **`legacy_python_http`（旧版对照）**：仅用于开发者对照历史 Python 本地回环后端（`127.0.0.1:8765`）。

---

## 3. 快速上手（纯 Java 优先；旧版 Python 桥接见 3.2）

### 3.1 纯 Java 模组构建、游戏内云端配置与自检

```powershell
# Windows 11 PowerShell — 编译纯 Java 模组 JAR（需要 JDK 21）
.\scripts\build_mod.ps1

# 运行 Java 21 工具链检查、J1/J2/J3 纯 Java 黑盒测试与单测（195 项，零 Python/Node，仅本地模拟 HTTP）
cd mod
.\gradlew.bat verifyJavaToolchain test --no-daemon

# 运行真实 NeoForge 1.21.1 服务端 GameTest（10 项，加载 22 个真实隔离模组，含数据包重载、双箱去重与端到端链路）
.\gradlew.bat runGameTestServer --no-daemon
```

将 `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` 放入独立 MC 1.21.1 NeoForge 实例的 `mods/` 目录后启动游戏：
1. **配置云端模型（默认 `JAVA_LIVE` 模式）**：进入独立测试存档后按 `K`（或右键 Aria）打开私密对话面板，点击右上角 **「设置」**（也可从主菜单 `Mods → Aria Companion → Config` 进入）：
   - 选择预设服务商（OpenAI 官方 / DeepSeek / 自定义 OpenAI 兼容接口），填写 Base URL 与模型名称（Model ID）；
   - 在默认圆点掩码的 **API Key** 输入框中粘贴你的密钥（启动游戏或打开设置绝不会自动发起联网/付费请求）；
   - 可点击 **「测试连接」** 主动验证连通性，确认后点击 **「保存」** 返回对话面板；
   - **密钥与配置安全说明**：API Key **仅在本次游戏会话内存中暂存**（关闭游戏或点击「清除配置」即刻清零，绝不写入世界存档、日志或整合包配置；修改 Base URL 时原地址绑定的密钥不会自动转发到新地址）；仅非敏感的 `provider_preset` / `base_url` / `model_id` / `timeout_ms` 会保存到本地客户端配置 `<gameDir>/config/aria-cloud.json`。
2. **离线零费用测试（`JAVA_OFFLINE_TEST`）**：如不连云端仅测试主手采集与 UI，在启动器 JVM 参数中加入 `-Daria.runtime.mode=java_offline_test`。

### 3.2 旧版 Python 本地回环参考模式（仅迁移对照 / 开发者评测）

仅当你需要显式对照旧版 Python 后端（`ARIA_RUNTIME_MODE=legacy_python_http`）或运行 `eval/` 基准评测时才需以下步骤：

### 第一步：初始化项目本地 Python 环境

```powershell
.\scripts\setup.ps1
```

该脚本会：
- 创建项目内 `.venv` 并安装 `requirements.lock` 中锁定的全部依赖；
- 由 `config.example.json` 生成本地 `config.json`（如尚未存在）；
- 检查本机是否安装了可选的 Node.js 22.12+。

### 第二步：零费用离线终端演示（推荐先跑一遍）

无需任何 API Key，直接验证“提问 → 查证 → 提议 → 拒绝改方案 → 重启隔离”的核心循环：

```powershell
# 自动脚本演示（存档 A 提问 -> 拒绝远行改本地合盾 -> 重启 SQLite -> 切换存档 B 无串档）
.\scripts\run_demo.ps1

# 或进入交互式终端自己和 Aria 聊天（显式 fake 模拟模式）
.\scripts\run_demo.ps1 -Interactive
```

### 第三步：本地配置云端 API Key（仅存于后端环境变量）

**安全约束**：API Key **只放在后端进程环境变量中**，绝对不要写入 `config.json`、Minecraft 模组配置或提交到版本库。

```powershell
# 示例：OpenAI 或任意 OpenAI 兼容服务（按需替换 Base URL 与模型名）
$env:ARIA_PROVIDER_BASE_URL = "https://api.openai.com/v1"
$env:ARIA_PROVIDER_MODEL    = "gpt-4.1-mini"
$env:ARIA_LLM_API_KEY       = "你的真实API_Key"
```

如需自定义端口、超时、工具调用上限、是否启用可选外部百科查询（默认关闭）或主动提醒（默认关闭），可编辑本地 `config.json`（完整字段见 `config.example.json` 与 `.env.example`）。

### 第四步：启动顺序

1. **先启动本地 Python 后端**（仅绑定回环 `127.0.0.1:8765`，自动在 `.aria_runtime/secret.token` 生成本地鉴权密钥）：
   ```powershell
   # 实机云端模式（需要上面已设置 ARIA_LLM_API_KEY）
   .\scripts\start_backend.ps1 -Mode live

   # 或者：不花钱测试游戏内 UI/桥接，显式启动离线模拟后端
   .\scripts\start_backend.ps1 -Mode fake
   ```
2. **确认健康检查通过**（脚本会自动轮询 `http://127.0.0.1:8765/v1/health` 并在就绪时提示 `Ready`）。
3. **启动独立 NeoForge 1.21.1 Minecraft 客户端**，进入一个隔离测试存档。
   - **重要提示**：Minecraft 模组默认从当前工作目录读取 `.aria_runtime/secret.token`；若启动器工作目录与本仓库目录不同，请设置环境变量 `ARIA_SECRET_PATH=<本仓库绝对路径>\.aria_runtime\secret.token`（或设置与该文件内容相同的 `ARIA_AUTH_TOKEN`）。
4. **游玩结束后停止后端**：
   ```powershell
   .\scripts\stop_backend.ps1
   ```

---

## 4. 游戏内控制与交互方式

所有对话都在**私密中文面板**中进行，绝不发送到公共聊天栏；且本地动作（跟随、停留、召唤、免打扰）在后端断开或无网络时依然可用。

| 操作方式 | 默认按键 / 指令 | 说明 |
|---|---|---|
| 打开私密中文对话面板 | `K`（可在 控制设置 → `Aria 同伴` 修改）或 **右键点击 Aria** | 支持中文 IME 输入、历史滚动、等待动画、取消本次提问、按 `Esc` 关闭不暂停游戏、暂存未发送草稿 |
| 召唤 / 呼唤 Aria | `J` 或 `/aria summon` | 安全生成或传送到身边，内置防重复生成（同一存档每玩家仅保留一名 Aria） |
| 跟随我 | 对话面板按钮 **跟我来** / 直接输入 `跟我来` / `/aria follow` | 纯本地寻路与移动；仅当玩家讨论“要不要跟着”时**不会**误触发移动 |
| 在这里等我 | 对话面板按钮 **在这里等我** / 直接输入 `在这里等我` / `/aria stay` | 留在原地并面向玩家 |
| 静音 / 免打扰 | 对话面板按钮 **先别主动说话** / 输入 `先别主动说话` / `/aria mute` | 默认本就关闭后台云端主动发言；开启静音后进一步屏蔽一切主动提醒 |
| 记录地点书签 | `/aria bookmark <名称>`（如 `/aria bookmark 河对岸高塔`） | 将当前坐标与维度持久化写入存档记忆 |
| 查看同伴状态 | `/aria status` | 仅向玩家本人显示存档 `save_id`、同伴模式、书签数与连接状态 |

### 编辑 Aria 性格与情境指令

以下 UTF-8 Markdown 文件可随时直接编辑，独立于各存档事实记忆（虚构背景不会污染当前存档历史）：
- 人格与行为：[character/SOUL.md](character/SOUL.md)、[character/LORE.md](character/LORE.md)、[character/BEHAVIOR.md](character/BEHAVIOR.md)
- 按需加载的情境技能：[skills/exploration.md](skills/exploration.md)、[skills/equipment.md](skills/equipment.md)、[skills/survival.md](skills/survival.md)、[skills/progression.md](skills/progression.md)

---

## 5. 开发、测试与验证命令

### 从源码重新编译模组 JAR（需要 JDK 21）

```powershell
# Windows 11 PowerShell
.\scripts\build_mod.ps1
```

```bash
# Linux（使用项目内 .tools/jdk-21 或系统 JAVA_HOME）
./scripts/build_mod.sh
```

### 自动化测试、L3 真实 Minecraft GameTest 与 L4 评测（完整命令见 [TESTING.md](TESTING.md)）

```powershell
# Windows 11 一键运行 L1/L2 后端与数据保真 + QA A–H + Verifier 反例 + L4 离线演练 + Java JUnit（零付费）
.\scripts\run_tests.ps1

# 附带 L3 真实 NeoForge 1.21.1 GameTestServer（含 22 个真实隔离模组）与跨进程桥接测试
.\scripts\run_tests.ps1 -IncludeGameTest -DownloadGameTestMods -IncludeBridgeE2E
```

```bash
# Linux 一键运行全部离线测试（加 --gametest --bridge-e2e 可同步跑 L3 真实 GameTest 与跨进程桥接）
./scripts/run_tests.sh --bridge-e2e

# 1. 全量后端单测与数据保真测试（合约 + BE + PLAN + TOOLS + Fidelity = 98 项）
.venv/bin/pytest -v backend/tests/

# 2. 独立 QA 黑盒验收矩阵（场景 A–H，32 项）与 Verifier 独立反例集（26 项）
.venv/bin/python qa/run_qa.py --strict
.venv/bin/pytest -v qa/verification/

# 3. L3 真实 Minecraft NeoForge 1.21.1 GameTestServer（22 真实模组 / 2,749 物品）
.venv/bin/python scripts/setup_gametest_mods.py --verify-only
(cd mod && JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew verifyJavaToolchain test runGameTestServer --no-daemon)

# 4. L4 60 场景动态规划评测集校验与零费用离线演练（绝不将假模型分数冒充真实模型能力）
.venv/bin/pytest -v eval/tests/
.venv/bin/python -m eval.cli validate
.venv/bin/python -m eval.cli dry-run --out-dir reports/evaluation

# 5. 可选付费云端模型单模型 / 三阶段 GPT-6 预算受控对比评测（默认绝不自动执行，须显式传 --live 与 ARIA_LLM_API_KEY）
# 内置 $9.00 停机线 / $10.00 硬上限原子账本（支持 OpenAI Responses API: gpt-6-luna / gpt-6.1-terra / gpt-6.2-sol）：
# ARIA_LLM_API_KEY=... .venv/bin/python -m eval.live_benchmark --stage all --live --out-dir reports/live_benchmark
# 报告与 7 张 SVG 图表输出在 reports/live_benchmark/（详见 reports/live_benchmark/executive_summary.md 与 docs/openai_models.md）

# 6. McInsightMCP 能力探测与跨进程桥接联调
.venv/bin/python -m aria.tools.probe --simulated
.venv/bin/python -m aria.tools.probe --live-mcp --timeout 25
.venv/bin/python scripts/verify_bridge_roundtrip.py
```

### 5 分钟实机手动验收路线

请在 Windows 11 上启动独立 NeoForge 1.21.1 客户端后，按以下两份清单验收：
- 完整 5 分钟端到端验收清单：[qa/live_checklist.md](qa/live_checklist.md)
- 细节补充：实体/移动清单见 [reports/MC.md](reports/MC.md)，中文 IME/焦点/UI 缩放清单见 [reports/UX.md](reports/UX.md)，云端模型评分标准见 [qa/rubric.md](qa/rubric.md)。

---

## 6. 常见问题排查（Troubleshooting）

1. **对话面板顶部显示 `离线` 或报 401 未授权**
   - 确认已运行 `.\scripts\start_backend.ps1` 且 `http://127.0.0.1:8765/v1/health` 返回 `status: "ok"`。
   - 若 Minecraft 启动器工作目录不在本仓库根目录，请为启动器 JVM/进程设置环境变量 `ARIA_SECRET_PATH=<仓库路径>\.aria_runtime\secret.token`，使模组读取到与后端一致的本地密钥。
   - 后端离线期间，**跟我来 / 在这里等我 / `/aria summon`** 等本地控制仍可正常使用，未发送草稿也会保留。
2. **云端模式下返回 `missing_api_key`**
   - 属预期安全保护：Aria 在 `live` 模式下**绝不**静默降级成假剧本误导玩家。请先设置 `$env:ARIA_LLM_API_KEY`，或显式改用 `-Mode fake` 进行离线演示。
3. **McInsight 未连接 / 查不到整合包特殊配方**
   - 确认独立 MC 实例 `mods/` 中已放入对应 NeoForge 1.21.1 的 McInsight 模组，且本机 Node.js 版本 `>= 22.12`。
   - 可运行 `.venv/bin/python -m aria.tools.probe --live-mcp` 查看精确诊断。未安装 McInsight 时，Aria 仍可通过自带快照检查随身背包、基础原版配方、已观察箱子与村民交易，但对未支持的模组机器会明确说明“手头查不到”。
4. **导出或清空某个存档的记忆**
   - 在交互式终端演示中可使用 `/export` 与 `/reset`；也可向本地后端发送带 `X-Aria-Token` 的 `POST /v1/memory/export` 或 `POST /v1/memory/reset`（清空必须显式传入 `confirm: true` 与匹配的 `confirm_save_id`，仅影响当前存档）。

---

## 7. 卸载（Uninstall）

1. 运行 `.\scripts\stop_backend.ps1` 停止本地服务。
2. 从测试实例的 `mods/` 目录删除 `aria-neoforge-1.21.1-0.1.0.jar`（以及如不再需要的 McInsight 模组 JAR）。
3. 如需清理本地数据库、日志、本地密钥与虚拟环境，直接删除本仓库内的 `.aria_runtime/`、`.venv/`、`.tools/` 及 `config.json` 即可。本工程未改动任何全局系统设置或正式存档。

---

## 8. 诚实能力与验证矩阵

| 模块 / 能力 | 状态 | 实际验证证据 | 局限 / 待实机确认项 |
|---|---|---|---|
| 合约 v1.0.0 (+ v1.1.0 向后兼容 `accessories` / 组件协议) 与安全边界 | 已实现 & 已验证 | `backend/tests/test_contracts_v1.py`（5/5）+ `qa/tests/test_contracts_blackbox.py`（24/24） | 无 |
| 数据保真与物品识别修复（36+ 完整背包、紧凑组件、Curios 反射、按需 `inspect_item`、显式 `completeness`、`ICustomIngredient` 兼容） | 已实现 & 已验证（含修复前失败对照） | `backend/tests/fidelity/`（19/19）+ `SnapshotCaptureFidelityTest`（5/5）+ `qa/verification/`（26/26，记录修复前复现证据） | 无 |
| Python 后端运行时、规划器、SQLite 存档级记忆、McInsightMCP 适配与安全防御 | 已实现 & 已验证 | `backend/tests/`（98/98）+ `qa/run_qa.py --strict`（32/32）+ 真实 `mcinsight-mcp-server@0.1.0-beta.5` stdio 发现 12/12 工具 | 付费云端对话质量需显式 `--live` 实测 |
| L3 真实 Minecraft 1.21.1 NeoForge GameTest（含真实第三方模组） | 已实现 & 真实 MC 服务端实测 | `./gradlew verifyJavaToolchain test runGameTestServer`（31 JUnit + **4/4 真实 `@GameTest` 通过**）：22 真实模组、2,749 注册物品（2,748/2,748 识别、90/90 耐久、97/97 属性、126/126 食物、188/188 非原版组件键、3/3 真实 Curios+Artifacts 饰品、4,947 配方/54 配方类型、0 序列化失败）；报告见 [reports/gametest/summary.md](reports/gametest/summary.md) | 166 个仅依赖模组流体/气体自定义输入的配方需客户端 McInsight 解析；McInsight 服务端不启 HTTP（仅 `Dist.CLIENT` 启动） |
| L4 动态冒险规划基准评测框架（60 场景 / 20 类别 / 15 指标 / 多模型对比 / 可选 Judge） | 已实现 & 离线演练验证 | `eval/tests/`（19/19）+ `eval.cli validate`（60 场景全过）+ `eval.cli dry-run` 生成 JSON/CSV/MD（明确标注 `is_real_model_evaluation=false`）；见 [reports/evaluation/summary.md](reports/evaluation/summary.md) | 本会话零付费 API 调用；真实云端模型智能水平须由用户使用 `--live` 评测 |
| NeoForge `1.21.1`（`21.1.268`）纯 Java 模组与 J3 实测验证（J1 + J2 + J3 全量验收） | 已实现、已构建 & 独立 QA 验收通过（`APPROVED`） | `./gradlew verifyJavaToolchain test --rerun-tasks`（**195/195 JUnit 5**，含 J3 黑盒 26/26、J2 21/21、J1 7/7、L1 单测 141/141）；`./gradlew runGameTestServer`（**10/10 真实 `@GameTest`**，22 模组 / 2,749 物品 / 4,947 配方：2,867 SUPPORTED / 31 PARTIAL / 2,049 UNSUPPORTED，真实数据包覆盖删除 gen `2->3->4`，双箱去重/战利品/拆箱/未加载区块，`0` `RuntimeDistCleaner` 报错）；`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`（550,210 B，187/187 Java 21 类）；详见 [docs/j3_contract.md](docs/j3_contract.md) 与 [qa/j3_verification.md](qa/j3_verification.md) | 1) 真实付费云端模型对话质量尚未实测（仅本地 `127.0.0.1` mock HTTP）；<br>2) Windows 11 OpenGL 客户端渲染、IME 选词及客户端 McInsight 待桌面实机验收；<br>3) AE2 / Refined Storage / 跨维网络存储暂标记 `UNKNOWN` 且未纳入本次 22 模组测试实例 |
| 独立 QA 审查与完整复现文档 | 已交付 | [qa/j1_verification.md](qa/j1_verification.md)、[qa/j2_verification.md](qa/j2_verification.md)、[qa/j3_verification.md](qa/j3_verification.md)、[TESTING.md](TESTING.md)、[STATUS.md](STATUS.md) | 可直接按 [STATUS.md](STATUS.md) 与 [docs/j3_contract.md](docs/j3_contract.md) 推进 **J4 动态冒险规划** |
