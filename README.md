# Aria — Minecraft Java 1.21.1 AI 玩法助手与同伴模组

**Aria** 是一位面向单人 Minecraft Java Edition（`1.21.1` / NeoForge `21.1.268`）的纯 Java AI 玩法助手，以游戏内实体同伴 NPC 的形式呈现。它的核心目标是帮玩家在**陌生整合包**里少查攻略、少翻 Wiki，直接结合当前背包、装备、探索见闻、实际整合包配方与公开文档，回答“这是什么”“怎么用”“接下来干嘛”并持续记住玩家选定的目标。

> **架构状态**：Aria 已完成向**纯 Java 单人 NeoForge `1.21.1` 模组**（`com.aria.companion.*`）的迁移，玩家侧**无需 Python、Node.js、本地服务器或本地大模型**，只需安装一个模组 JAR 并在游戏内填入云端 OpenAI 兼容 API Key 即可运行。早期迁移对照用的 Python sidecar（`backend/`、`eval/`、`qa/`）已移除，如需查阅历史实现可通过 Git 历史回溯。

---

## 1. 核心能力概览

- **纯 Java 云端推理与游戏内配置**：默认 `JAVA_LIVE` 模式，支持 OpenAI / DeepSeek / 自定义 OpenAI 兼容端点；API Key 仅在本次游戏会话内存中暂存（与 Base URL 绑定，绝不写入存档、日志或配置文件），零自动重试、零空闲后台付费调用；未配置密钥时严格 fail-closed，绝不静默伪造回复。
- **通用整合包感知（不绑死特定整合包）**：启动及数据包重载时自动索引已安装模组、注册物品、标签、运行时 `RecipeManager` 配方（支持通用 Codec 提取与常见模组机器解析）；采集玩家视线/手持物品、方块、生物、存档隔离的背包与已观察容器，以及探索见闻（结构、地标、生物遭遇、拾取记录），在发往云端前执行可见性过滤（剥离未开战利品箱、未加载区块与隐藏进度/奖励）。
- **AI 驱动动态冒险规划与目标记忆**：支持结合当前游戏证据提出开放式路线建议，校验事实、材料缺口与前置条件，支持玩家反对后改方案、按存档持久化目标并在再次询问时重评估。
- **生产级外网文档检索与工具调用**：由 Java 运行时执行受控外网检索（Modrinth 模组识别、Minecraft Wiki 与官方公开文档），带 SSRF/TLS 防护、隐私剥离（不上传完整背包或存档坐标）、有界磁盘缓存与离线优雅降级。
- **同伴交互与角色表现**：支持 Aria / Ember（自定义模型渲染）/ Lyra 角色人格上下文注入与原生跟从、等待、召唤、辅助战斗与诚实指令反馈；所有对话均在私密中文界面进行，不泄漏到公屏聊天栏。

---

## 2. 安装与快速上手

请使用**独立的 NeoForge `1.21.1` 测试实例与测试存档**，不要直接覆盖主力正式存档。

### 第一步：构建模组 JAR（需要 JDK 21）

```powershell
# Windows 11 PowerShell
.\scripts\build_mod.ps1
```

```bash
# Linux（支持项目内 .tools/jdk-21 或系统 JAVA_HOME）
./scripts/build_mod.sh
```

构建产物位于 `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`。

### 第二步：放入测试实例并配置云端模型

1. 将 `aria-neoforge-1.21.1-0.1.0.jar` 放入 `<独立 MC 1.21.1 NeoForge 实例>/mods/` 并启动游戏。
2. 进入测试存档后按 `K`（或右键同伴）打开私密中文对话面板，点击右上角 **「设置」**（或从主菜单 `Mods → Aria Companion → Config` 进入）：
   - 选择预设服务商（OpenAI / DeepSeek / 自定义 OpenAI 兼容接口），填写 Base URL 与 Model ID；
   - 在掩码输入框中粘贴 API Key（打开设置与启动游戏均不会自动发起联网请求）；
   - 点击 **「测试连接」** 验证连通性后点击 **「保存」**。
   - **安全说明**：API Key 仅存于本次进程内存，关闭游戏或点击「清除配置」即清空；更换 Base URL 时不会将旧密钥转发给新地址；仅非敏感配置写入 `<gameDir>/config/aria-cloud.json`。
3. **离线零费用测试模式（可选）**：如只想在无网络环境下测试对话 UI 与手持物品采集，可在启动器 JVM 参数中加入 `-Daria.runtime.mode=java_offline_test`（或设置环境变量 `ARIA_RUNTIME_MODE=java_offline_test`），回复会带 `[离线测试模式]` 标记。

---

## 3. 游戏内操作说明

本地移动与召唤指令在断网或未配置云端模型时依然可用。

| 操作 | 默认按键 / 指令 | 说明 |
|---|---|---|
| 打开私密中文对话面板 | `K`（可在按键设置修改）或 **右键点击同伴** | 支持中文 IME、历史记录滚动、取消等待中的请求、保留未发送草稿 |
| 召唤同伴 | `J` 或 `/aria summon` | 安全生成或传送到身边，单存档每玩家保持一名活跃同伴 |
| 跟随我 | 面板按钮 **跟我来** / 输入 `跟我来` / `/aria follow` | 本地寻路跟随；仅讨论“要不要跟着”或否定指令不会误触发移动 |
| 在这里等我 | 面板按钮 **在这里等我** / 输入 `在这里等我` / `/aria stay` | 原地等待 |
| 免打扰 / 静音 | 面板按钮 **先别主动说话** / `/aria mute` | 屏蔽主动提醒（默认已关闭后台云端主动推理） |
| 记录地点书签 | `/aria bookmark <名称>` | 将当前坐标与维度写入当前存档记忆 |
| 查看状态 | `/aria status` | 仅向玩家本人展示当前存档 ID、同伴模式、书签与连接状态 |

三位旅伴的[现行设定、对白与书信样稿](narrative/README.md)供创作参考，不是存档记忆。游戏使用 [Java 人格提示词](mod/src/main/java/com/aria/companion/providers/CompanionPersonaPrompt.java)，不会自动加载仓库里的文稿。

---

## 4. 开发与自动化测试

详细测试分层、可复现命令与未验证边界见 [TESTING.md](TESTING.md)。所有默认自动化测试均显式清除 `ARIA_LLM_API_KEY`，**零付费云端调用**。

```bash
# Linux：运行 JDK 21 工具链检查 + 全量 Java JUnit 5 测试
./scripts/run_tests.sh

# Linux：同时构建 JAR 并运行 22-mod 无头 NeoForge 1.21.1 GameTestServer
# （首次运行可加 --download-mods，通过标准库 python3 下载隔离固件到 mod/.gametest_mods/）
./scripts/run_tests.sh --build --gametest
```

```powershell
# Windows 11 PowerShell：运行 Java 21 JUnit 5 测试
.\scripts\run_tests.ps1

# 附带构建 JAR 与 22-mod NeoForge 1.21.1 GameTestServer
.\scripts\run_tests.ps1 -Build -IncludeGameTest -DownloadGameTestMods
```

---

## 5. 卸载

从测试实例的 `mods/` 目录删除 `aria-neoforge-1.21.1-0.1.0.jar`，按需删除 `<gameDir>/config/aria-cloud.json`。本模组不修改全局系统设置或其他存档。

---

## 6. 当前验证状态与诚实边界

- **已通过自动化验证（无头 Linux / 零付费 API Key）**：
  - Java 21 编译与全量 JUnit 5 测试套件（`744` 通过、`0` 失败、`2` 个需显式 opt-in 的真云端/真外网测试默认跳过）；
  - 22-mod 真实无头 NeoForge `1.21.1`（`21.1.268`）`runGameTestServer`（`39/39` GameTest 通过）；
  - 独立规划评测自检（`reports/d-acceptance/`）与性能基准自检（`reports/h-benchmark/`）；
  - 产物 JAR（`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`）不含 `gametest` 类、第三方模组或密钥。
- **尚未在真实交互环境验证（需项目方本机实测）**：
  - 真实 Minecraft `1.21.1` 图形客户端渲染（Ember/Aria/Lyra 外观动画、`AriaSettingsScreen` 与中文 IME 选词）；
  - 填入真实云端模型 API Key 的端到端实战游玩体验与回复质量；
  - 公开分发前对 `minecraft.wiki` / `zh.minecraft.wiki` 的站点运维许可与 API Key 分发安全复核。
