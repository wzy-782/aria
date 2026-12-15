# Aria — Minecraft Java 1.21.1 冒险规划同伴

**Aria** 是一位面向单人 Minecraft Java Edition（`1.21.1` / NeoForge）的旅行制图师同伴。她不是照本宣科的固定攻略机器人，也不是会越权执行指令的自动化外挂，而是记住当前存档里真正发生过的发现、翻车和约定，在玩家问出 **“我们接下来干嘛？”** 时结合眼下处境商量下一步的同行者。

> **状态说明（诚实边界）**：本仓库已完成全部后端、规划/记忆、工具/MCP 适配、NeoForge 1.21.1 模组编译与打包、全套 137 项自动化测试（后端 79 + QA 黑盒场景 A–H 32 + Gradle JUnit 26）及 Java↔Python 跨进程回环桥接实测。受限于当前无桌面（headless Linux）构建环境，**Windows 11 真实图形客户端渲染/中文 IME 输入**、**运行中 Minecraft + McInsight 模组联调**、以及**付费云端大模型实机对话质量评估**均明确留待你在本机按文末清单验收，绝不以模拟测试冒充实机已通过。

---

## 1. 环境要求

- **操作系统**：Windows 11（默认运行环境；同时支持 Linux 无头开发与测试）
- **Minecraft / 加载器**：Minecraft Java Edition `1.21.1` + NeoForge `21.1.x`（本仓构建验证版本 `21.1.176`）
- **Java**：JDK `21`（仅在从源码重新编译模组或运行游戏时需要；仓库已附带 `mod/gradlew.bat`）
- **Python**：`3.11+`（使用项目内 `.venv`，不修改全局环境）
- **Node.js（可选）**：`22.12+`（仅在使用 `McInsightMCP` 读取整合包实时配方/指南书时需要；缺少 Node 或 McInsight 时自动降级到 Aria 模组自带的基础快照）
- **云端推理**：仅在实机游玩时需要任意 **OpenAI 兼容接口** 与 API Key；离线演示（`mode=fake`）无需任何 Key 或费用，不依赖 Ollama/本地权重/GPU/云服务器。

---

## 2. 模组 JAR 放在哪里（安装位置）

请使用一个**独立的测试实例与测试存档**（例如 Prism Launcher / 官方启动器新建的干净 NeoForge 1.21.1 实例，或单独复制出的 ATM10 测试实例），**不要直接覆盖或改动你的主力正式整合包**。

| 文件 | 放入位置 | 是否必需 | 说明 |
|---|---|---|---|
| `aria-neoforge-1.21.1-0.1.0.jar`（可从本仓库 GitHub Releases `v0.1.0` 直接下载，或运行 `.\scripts\build_mod.ps1` 在 `mod/build/libs/` 本地构建） | `<你的独立 MC 1.21.1 NeoForge 实例>/mods/` | **必需** | Aria 原创 NeoForge 1.21.1 模组（[MIT License](LICENSE)，无额外前置依赖，不依赖 Astra Companion） |
| `McInsight` NeoForge 1.21.1 模组 JAR（请从上游自行下载，本仓不二次分发第三方模组） | `<你的独立 MC 1.21.1 NeoForge 实例>/mods/` | 可选（强烈推荐，整合包必装） | 上游 MIT 项目：<https://github.com/minetake01/McInsightMCP>（也可在 CurseForge 搜索 *McInsight — AI MCP Bridge*）。未安装时 Aria 自动降级为模组内置背包/本地合成表快照。 |

---

## 3. 快速上手（Windows 11 PowerShell）

在项目根目录打开 PowerShell，按以下顺序操作：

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

### 自动化测试与能力探测

```bash
# 1. 全量后端单元测试（合约 + BE + PLAN + TOOLS）
.venv/bin/pytest -v backend/tests/

# 2. 独立 QA 黑盒验收矩阵（覆盖 SPEC.md 场景 A–H，严格模式不允许跳过）
.venv/bin/python qa/run_qa.py --strict

# 3. 跨进程真实桥接联调（已编译 Java 模组 JAR <-> 实时 Python FastAPI 后端）
.venv/bin/python scripts/verify_bridge_roundtrip.py

# 4. McInsightMCP 能力探测（模拟协议 vs 真实 Node MCP 进程握手）
.venv/bin/python -m aria.tools.probe --simulated
.venv/bin/python -m aria.tools.probe --live-mcp --timeout 25

# 5. 可选付费云端模型质量评估（默认绝不自动执行，须显式传 --run-live 与 ARIA_LLM_API_KEY）
.venv/bin/python qa/eval_live.py --dry-run
# 真正运行付费评测前请确认费用：
# ARIA_LLM_API_KEY=... .venv/bin/python qa/eval_live.py --run-live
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
| 合约 v1.0.0、安全边界（回环、鉴权、413 限流、日志脱敏、动作白名单、不可信文本隔离） | 已实现 & 已验证 | `backend/tests/test_contracts_v1.py`（5/5）+ `qa/tests/test_contracts_blackbox.py`（24/24） | 无 |
| Python 后端运行时与 OpenAI 兼容 / 离线模拟 Provider（BE） | 已实现 & 已验证（模拟传输） | `backend/tests/runtime/`（29/29，`httpx.MockTransport` 覆盖超时/429/坏 JSON/未知工具/取消/缺 Key） | 真实付费云端推理质量需用户提供 Key 后运行 `qa/eval_live.py --run-live` |
| 规划器、SQLite 存档级记忆、迁移与本地主动发言闸门（PLAN） | 已实现 & 已验证（真实磁盘 SQLite） | `backend/tests/planning/`（24/24）+ QA 场景 A–H（8/8，含反事实检验、重启与跨档隔离、恶意书本防注入） | 无 |
| McInsightMCP 客户端、快照降级、外部文档开关与上游审计（TOOLS） | 已实现 & 协议实测 | `backend/tests/tools/`（21/21）；真实 `mcinsight-mcp-server@0.1.0-beta.5` Node stdio 握手并发现 12/12 工具；[docs/integrations.md](docs/integrations.md) | 无头 Linux 无运行中 MC 客户端，`mc_status` 正确降级；实机 JEI/KubeJS/Patchouli 需在 Windows MC 实测 |
| NeoForge 1.21.1 原创同伴实体、快照/事件采集、异步桥接与私密中文 UI（MC + UX） | 已实现 & 已编译打包 | `./gradlew test build` 通过（26/26 JUnit 5），产出 `aria-neoforge-1.21.1-0.1.0.jar`；跨进程 Java↔Python 桥接联调通过 | 实机 3D 渲染、寻路、右键交互、Windows 中文 IME 选词与 GUI 缩放需在 Windows 11 客户端按 `qa/live_checklist.md` 实测 |
| 六角色工程报告与项目状态追踪 | 已交付 | `reports/{BE,PLAN,TOOLS,MC,UX,QA}.md`、`qa/results.md`、`STATUS.md` | 可直接按 `STATUS.md` 断点续接 |
