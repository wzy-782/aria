# Aria — Minecraft Java 1.21.1 AI 旅伴与玩法助手模组

**Aria** 是一款面向单人 Minecraft Java Edition（`1.21.1` / NeoForge `21.1.268`）的纯 Java 沉浸式 AI 旅伴模组，以游戏内实体同伴 NPC 的形式同行（同一存档同一时刻仅有一位活跃旅伴）。它帮助玩家在**陌生整合包**里少查攻略、少翻 Wiki，结合当前背包、装备、探索见闻、实际整合包配方与公开文档，回答“这是什么”“怎么合成”“接下来干嘛”，并按存档与角色持续记住你们的共同经历与选定目标。

> **架构状态**：Aria 为**纯 Java 单人 NeoForge `1.21.1` 模组**（`com.aria.companion.*`），玩家侧**无需 Python、Node.js、本地服务器或本地大模型**，只需安装一个模组 JAR 并在游戏内填入云端 OpenAI 兼容 API Key 即可运行。早期迁移对照用的 Python sidecar（`backend/`、`eval/`、`qa/`）已移除，可通过 Git 历史回溯。

---

## 1. 核心能力概览

**[Wave 7 改动与验收记录](docs/wave7.md)** · [Wave 6 改动与实测清单](docs/wave6.md) · [三人离线预览](reports/w5-3d-models/renders/trio_vs_reference.png)。Aria 默认使用 B 版脸型。升级测试时请先停用旧的头像试装资源包，避免覆盖内置模型；不要同时放两个版本的 JAR。

- **纯 Java 云端推理与游戏内配置**：默认 `JAVA_LIVE` 模式，通过 `POST {baseUrl}/chat/completions` 支持 OpenAI（默认模型 `gpt-6-luna`）、DeepSeek（默认 `deepseek-flash`）与自定义 OpenAI 兼容端点（不设模型白名单）。API Key 仅在本次游戏会话内存中暂存（与 Base URL 绑定，绝不写入存档、日志或配置文件）；未配置密钥时严格 fail-closed，绝不静默伪造回复。
  - **重试与截断恢复策略（诚实说明）**：仅当服务端返回 HTTP `400` 且明确拒绝 `max_tokens`、`max_completion_tokens`、`reasoning_effort`、`tools`（含 `tools[...]` / `tools.*`）或 `tool_choice` 参数，或拒绝在 `/v1/chat/completions` 上同时使用函数工具与 `reasoning_effort`（如 `gpt-6-luna`）时，才会做**至多 1 次**参数/协议兼容重试（不硬编码模型名）。遇到 `tools` 与 `reasoning_effort` 冲突时：OpenAI 原生端点（`OPENAI` 预设或 `api.openai.com`）在报错指向 `v1/responses` 时会自动切换至无状态 `POST {baseUrl}/responses`（`store: false`，保留 `reasoning.effort` 与原生工具，回合内按需重放加密推理项并在内存中有界缓存，清除配置、更换密钥或关闭游戏时清空）；第三方 OpenAI 兼容代理（或 `/responses` 返回 `400`/`404`/`405` 降级后）在报错提示允许 `'none'` 时会回退到 `/chat/completions` + `reasoning_effort: "none"`；若仍不支持则回退到显式 JSON `tool_requests`（最终综合轮 `tool_choice: "none"` 的取值错误仅单次降级，不持久禁用原生工具；连接测试与环境观察不带工具，仍走 `/chat/completions`）。兼容偏好在内存中有界缓存（不存密钥，点击「清除配置」会一并重置）。此外，当回复因 `finish_reason=length` 被截断或推理占满为空时，在剩余时间预算内会做**至多 1 次**有界精简恢复调用。普通 `400`（含 `context_length_exceeded`、`invalid_prompt`、`content_policy_violation`）、`401`、`403`、`404`、`405`、`422`、`429`、`5xx`、重定向、超时、网络错误与已取消请求均**不会**自动重试。
- **事件驱动的环境观察（诚实说明）**：配置并启用云端模型后，同伴**并非**定时轮询，也不会在挂机站立、捡取物品或破坏原版方块时发起调用（均为 `0` 次）。仅在**进入新群系或维度、踏入结构或看见刷怪笼、首次遇到陌生模组方块或生物、或真实战斗结束后**触发，向所配置的云端模型发送简短事实摘要（不含坐标、背包或聊天），可能消耗 Token，并在本地系统消息区给出可追问的短提示。常规冷却 `100` 秒（群系或维度提示后，高优先级的结构、刷怪笼或战后事件最快 `25` 秒可触发），默认上限每小时 `18` 次（硬上限 `24` 次）。可随时在设置页「免打扰」开关、`/aria mute` 或对话中输入 `先别主动说话` 关闭（与「联网查阅官方文档」相互独立）。
- **通用整合包感知与原生只读调研 Agent（不绑死特定整合包）**：启动及数据包重载时自动索引已安装模组（支持 300+ 模组按内容量排序与分页检索，并从固定白名单文件 `config/bcc-common.toml`、`modrinth.index.json`、`manifest.json` 识别整合包名称与版本）、已注册维度与实体、注册物品、标签与运行时 `RecipeManager` 配方（支持通用 Codec 提取与常见模组机器解析）；采集手持物品（含跨轮换物记录与模组归属）、20 格内准星锁定目标与周围 360° 20 格内最多 8 个可见实体、当前群系/结构/天气/时间、存档隔离的背包与已观察容器，以及探索见闻。旅伴在单轮内通过原生 OpenAI 兼容 `tools` 调用 **23 个受审只读工具**（`20` 个本地 + `3` 个外网，默认上限 `6` 轮 / `16` 次工具调用 / `4` 次外网检索，对话栏实时显示查阅进度，不再停在“我查一下”空话上），可查询物品运行时机制（工具等级/挖掘速度/修复材料/护甲与动物铠甲/食物/属性）、本地公开图鉴（手册、Patchouli、Markdown 与 `lang` 提示/Ponder/JEI 说明，双语搜索与分页）、所属模组公开数据包 JSON 与非执行 ASM 字节码行为摘要。发往云端前执行可见性过滤（剥离未开战利品箱、宝箱/考古/宝库类战利品表与 `loot_modifiers`、未加载区块与隐藏进度/奖励）；不可信图鉴/数据包/字节码进入回合后同样禁止触发移动与记忆写入。
- **问物品和生物**：可以先问“这是什么生物？”，再说“龙”“它能骑吗？”。旅伴会重新看当前可见的对象，同名或看不见时请重新指明。问手持物用途时，优先参考已安装模组随附的公开图鉴。能查到配方不代表知道右键效果。
- **动态冒险规划与长期共同记忆**：
  - 不知道该做什么时，可以顺着上文问“我不知道怎么走啊”；有明确目的地时直接说“村庄怎么走？”。给建议不会自动接任务或让旅伴移动。
  - 结合当前游戏证据提出开放式路线建议，校验事实、材料缺口与前置条件，支持玩家反对后改方案、按存档持久化目标并在再次询问时重评估。
  - 按「存档 × 玩家 × 旅伴」隔离持久化共同记忆（双方约定的计划及改口/完成、玩家转述的未亲历事件、分开重逢后的未目睹物品、亲眼目睹的重生次数），严格区分亲历、转述与未目睹，并过滤现实隐私/密钥/坐标/种子；使用单调世界时间，不因离线或改时间指令扭曲经历；支持中途取消或分离时回滚本轮记忆。可通过 `/aria memory` 查看、导出或二次确认重置。
- **受控外网文档检索**：问到具体模组物品或生物且缺少本地图鉴依据时，旅伴可在回答前查阅外部文档（支持 GitHub Wiki 正文与多行表格提取、最长 `2,400` 字多段摘录、过滤仅标题空壳页与无关通用 README，并标注可能的版本不匹配）。关掉「联网文档」只关闭外部资料检索，不关闭对话模型；相关公开图鉴摘录仍可随问题发给你配置的模型。由 Java 运行时执行受控外网检索（默认开启，可在设置页随时关闭），带 SSRF/TLS 防护、隐私剥离（仅发送模组名、物品名及最多 160 字查询文本，不上传背包、坐标、密钥或账号信息）、有界磁盘缓存与离线降级。
- **6 格同伴装备面板**：支持头、胸、腿、脚、主手、副手共 6 个原版槽位，按「玩家 × 旅伴」独立保存。死亡保留（零掉落）、不主动捡取地面物品；默认隐藏护甲外观（`VISUAL_ARMOR_SUPPRESSED = true`，护甲属性照常生效，保留角色服装与手持物品显示）；允许取下带绑定诅咒的护甲，避免死亡保留槽位被永久锁死。装备内容会作为静默背景随对话上下文提供（空装备时不发送）。
  - **原版 `Mob` 行为说明**：目前仅同步耐久变化与损坏（含不死图腾消耗、荆棘/灵魂疾行等原地损耗）；原版 `Mob` 在普通受击/攻击时不会自动消耗护甲或武器耐久，同伴也不会主动举盾格挡。
- **三位旅伴、分屏对话与在场边界**：支持在 **Aria**、**Ember**、**Lyra** 之间切换，三人均已配备基于 `narrative/art/Aria-Trio.png` 制作的高精度 v2 自定义 3D 模型（纯 Java 渲染、无 GeckoLib 等外部依赖、统一 `0.9375F` 缩放、`512×512` 贴图、10 种纯客户端表情与三段眨眼，骑乘坐高对齐原版玩家 `0.6` 格；可通过 JVM 参数 `-Daria.client.legacyModels=true` 随时回退至旧版 Aria/Lyra 64×64 纤细皮肤与旧版 Ember 3D 模型），具备相同的游戏辅助能力，各自保留独立的记忆与装备。右键对话采用“左侧实景人物、右侧私密对话面板”布局（不泄漏到公屏聊天栏，含灰色无发言者神态/已确认动作记录）；战斗中右键不会弹出大面板，仅在快捷栏上方提示。受击/死亡音已改为原版玩家音效，并预留 24 个默认静默的可插拔短语音事件，详见 [自定义语音资源包指南](docs/voice_resource_pack.md)。
  - **48 格在场限制**：旅伴需与玩家处于同一维度且在 `48` 格以内（区块已加载）才能对话或使用 `V` 快问；真正分开或跨维度时无法远程提问，请先靠近或按 `G` / `/aria summon` 呼唤。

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

需要排查查阅失败时，可在游戏内运行 `/aria trace on` 并在复现后执行 `/aria trace export` 导出自动脱敏的 Markdown 回合追踪（默认关闭，也可加 `-Daria.trace=true` 启动时开启），或临时加 JVM 参数 `-Daria.queryDiagnostics=true` 在日志里查看 `aria.query` 行。不必发完整日志或密钥。

1. 将 `aria-neoforge-1.21.1-0.1.0.jar` 放入 `<独立 MC 1.21.1 NeoForge 实例>/mods/` 并启动游戏。
2. 首次进入存档时，旅伴会在附近安全平地自动出现并发送一次简短操作提示（若周围无安全落脚点，会提示移至开阔平地后按 `G` 或输入 `/aria summon`）。
3. 右键同伴（或按 `V`）打开对话面板后点击 **「设置」**（也可从主菜单 `Mods → Aria Companion → Config` 进入）：
   - 选择预设服务商（OpenAI 默认 `gpt-6-luna` / DeepSeek 默认 `deepseek-flash` / 自定义 OpenAI 兼容接口），填写 Base URL 与 Model ID；
   - 按需点击切换 **「输出上限」**（默认 `8192`，可循环切换 `512` / `1024` / `2048` / `4096` / `8192` / `16384`）与 **「超时」**（默认 `90 秒`，可循环切换 `15` / `30` / `45` / `60` / `90` / `120` 秒），点击「保存」生效；
   - **旧版配置升级提示**：如果你沿用了旧版本生成的 `config/aria-cloud.json`，模组不会自动覆盖你的已有数值；使用 `gpt-6-luna` 等推理模型时，建议在设置页手动将 **「输出上限」** 调至 `8192`（或 `16384`）、**「超时」** 调至 `90 秒` 并保存，以免多轮调研或推理 Token 占满上限导致截断（当输出上限 `<= 2048` 时，规划回合会自动将 `reasoning_effort` 从 `medium` 降至 `low`）；
   - 按需切换 **「免打扰」**（立即生效，无需点保存）与 **「联网文档」**；进入存档后可点击右上角 **「旅伴」** 打开选角界面（仅展示简洁的 Layer-1A 初见印象，切换不会写入“看过选角菜单”的记忆）；
   - 在掩码输入框中粘贴 API Key（打开设置与启动游戏均不会自动发起联网请求），点击 **「测试连接」** 验证后点击 **「保存」**。
   - **安全说明**：API Key 仅存于本次进程内存，关闭游戏、点击「清除配置」或从设置页切入「旅伴」子页面（仅清空未保存的临时输入框）时都会清理明文输入；更换 Base URL 时不会将旧密钥转发给新地址；仅非敏感配置写入 `<gameDir>/config/aria-cloud.json`。
4. **离线零费用测试模式（可选）**：如只想在无网络环境下测试对话 UI 与手持物品采集，可在启动器 JVM 参数中加入 `-Daria.runtime.mode=java_offline_test`（或设置环境变量 `ARIA_RUNTIME_MODE=java_offline_test`），回复会带 `[离线测试模式]` 标记。

---

## 3. 游戏内操作说明

本地移动、召唤与免打扰指令在断网或未配置云端模型时依然可用。所有默认按键均可在 Minecraft 按键设置中修改。

| 操作 | 默认按键 / 指令 | 说明 |
|---|---|---|
| 打开对话 / 指物快问 | **右键点击同伴** 或 `V` | 右键打开分屏对话（战斗中屏蔽）；`V` 在开窗时锁定 20 格内准星目标（可清除、排除同伴，战斗中旅伴在 48 格内仍可用） |
| 打开同伴装备 | **Shift + 右键同伴** / 面板 **「装备」** / `/aria equipment` | 需在同维度 `8` 格以内且非战斗中；6 格装备按角色独立保存、死亡保留 |
| 召唤 / 呼唤同伴 | `G` / 面板 **「呼唤」** / `/aria summon` | 优先安全生成或传送至玩家前侧方视野内；跨维度或超过 48 格时可召回 |
| 跟随 / 停留切换 | 面板单键（**跟随中** / **停留中** / **待命中**）/ `/aria follow` / `/aria stay` | 也可在对话中直接输入 `跟我来`、`在这里等我`（离线本地执行），或在联网对话中用自然语言表达明确意图（如“你在这儿等我一会儿”）；仅讨论或否定不会误触发，按钮与灰色回执仅在服务端确认后更新 |
| 免打扰（静音） | 设置页 **「免打扰」** / `/aria mute [on\|off]` / 对话输入 `先别主动说话` 或 `可以主动说话了` | 暂停事件驱动环境观察与短语音提示，仅回复主动提问；精确短语本地立即生效、零云端调用且不打断进行中的回合 |
| 切换同行旅伴 | 设置页右上角 **「旅伴」** / `/aria character [aria\|ember\|lyra]` | 不带参数时查看当前角色；每位旅伴保留独立记忆与装备 |
| 共同记忆管理 | `/aria memory [status\|export\|reset\|reset confirm]` | 查看当前旅伴记忆计数；导出脱敏 JSON 至 `.aria_runtime/exports/`（不含密钥、家坐标、聊天记录或其他角色/存档）；`reset` 仅提示确认，`reset confirm` 清除当前旅伴的共同记忆、规划目标与偏好（保留共享家坐标、装备、其他旅伴与其他存档；当前会话未持久化的短期聊天记录独立保留） |
| 诊断回合追踪 | `/aria trace [status\|on\|off\|export\|clear]` | 默认关闭（可用 `-Daria.trace=true` 开启）；仅在当前会话内存保留最近 `20` 轮并自动脱敏（含当前 API Key 与 UUID），仅在显式执行 `export` 时写入 `.aria_runtime/exports/trace-*.md` |
| 复制当前对话 | 对话面板内 `Ctrl+Shift+C`（macOS 为 `Cmd+Shift+C`） | 复制最近最多 `80` 条、总计不超过 `64,000` 字符的脱敏对话记录（超长时保留最新消息并提示实际复制条数） |
| 记录地点书签 | `/aria bookmark <名称>` | 将当前坐标与维度写入当前存档记忆 |
| 查看状态 | `/aria status` | 仅向玩家本人展示当前存档 ID、同伴模式、位置/距离、书签与连接状态 |

> **中文输入法（IME）提示**：对话面板已调整按键分发顺序，让输入框与输入法组件优先处理 `Esc`、`Enter` 与翻页键。但在 Windows **独占全屏（`F11`）** 下，LWJGL 3 OpenGL 会遮挡系统原生输入法候选词窗口（与原版聊天栏相同）；若看不到选词框，请改用**窗口化 / 无边框全屏**，或安装客户端输入法模组（如 IngameIME / IMBlocker）。

三位旅伴的[现行设定、对白与书信样稿](narrative/README.md)供创作参考，不是存档记忆。游戏使用 [Java 人格提示词](mod/src/main/java/com/aria/companion/providers/CompanionPersonaPrompt.java)，不会自动加载仓库里的文稿；17 份已编目书信与档案目前尚未接入游戏内投递机制。

---

## 4. 开发与自动化测试

详细测试分层、可复现命令与未验证边界见 [TESTING.md](TESTING.md)。所有默认自动化测试均显式清除 7 个 opt-in 与 API Key 环境变量（含 `ARIA_LLM_API_KEY`、`OPENAI_API_KEY`、`DEEPSEEK_API_KEY`），**零付费云端调用**。

```bash
# Linux：运行 JDK 21 工具链检查 + 全量 Java JUnit 5 测试
./scripts/run_tests.sh

# Linux：同时构建 JAR 并运行无头 NeoForge 1.21.1 GameTestServer（15 个固件 JAR / 22 个已加载模组）
# （首次运行可加 --download-mods，通过标准库 python3 下载隔离固件到 mod/.gametest_mods/）
./scripts/run_tests.sh --build --gametest
```

```powershell
# Windows 11 PowerShell：运行 Java 21 JUnit 5 测试
.\scripts\run_tests.ps1

# 附带构建 JAR 与 NeoForge 1.21.1 GameTestServer
.\scripts\run_tests.ps1 -Build -IncludeGameTest -DownloadGameTestMods
```

---

## 5. 卸载

从测试实例的 `mods/` 目录删除 `aria-neoforge-1.21.1-0.1.0.jar`，并按需删除以下本地文件/目录：

- `<gameDir>/config/aria-cloud.json`（非敏感云端模型配置）
- `<gameDir>/config/aria-preferences.json`（免打扰偏好）
- `<gameDir>/config/aria-external-knowledge.json`（联网文档开关偏好）
- `<gameDir>/.aria_runtime/`（含 `planning_memory/` 规划与共同记忆、`external_knowledge_cache/` 外网文档缓存、`exports/` 手动导出的记忆 JSON 与诊断追踪 `trace-*.md`）

本模组不修改全局系统设置或其他存档（各测试存档内的同伴实体 UUID、模式、书签与装备存放在对应存档自身的 `data/` 中）。

---

## 6. 当前验证状态与诚实边界

- **已通过自动化验证（无头 Linux / 零付费 API Key）**：
  - Java 21 编译（有弃用提示）与全量 JUnit 5 测试套件（`146` 个测试类、`1,428` 项总计：`1,425` 通过、`0` 失败、`3` 个需显式 opt-in 的测试默认跳过）；
  - 严格 W3 连续性验收门禁（`ARIA_W3_CONTINUITY_STRICT=true`）：`13/13` 场景通过（`W3ContinuityAcceptanceTest` `8/8`、`W3ContinuityScorerTest` `28/28`）；
  - 真实无头 NeoForge `1.21.1`（`21.1.268`）`runGameTestServer`（`15` 个隔离固件 JAR、`22` 个已加载模组）：连续两次冷启动 `87/87` GameTest 通过；
  - 独立标准库 Python 自检（于 `45d8ed9` 运行，后续 `pre.2` 仅改动云端提供方代码、未重跑）：书信校验（`reports/c-letters/validate_letters.py`，`17` 份材料通过、`0` 错误、`1` 条缺少 `input/` 目录提示）、规划校验器（`reports/d-planning/eval/`，`19` 项通过）、验收器自检（`reports/d-acceptance/`，通过）与性能基准自检（`reports/h-benchmark/`，`7/7` 通过）；
  - 产物 JAR（`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`）仅含 Java 21 字节码（`752` 个类、`major=65`）与 `14` 个非类资源（含三位旅伴的 `entity_models/*_v2.json`、`textures/entity/*_v2.png` 及旧版回退贴图），不含 `gametest` 类、第三方模组、客户端侧越界引用或密钥。
- **尚未在真实交互环境验证（需本机实测）**：
  - 真实 Minecraft `1.21.1` 图形客户端渲染与交互（Aria/Ember/Lyra v2 高精度 3D 模型、表情、动画与 `-Daria.client.legacyModels=true` 回退、2/6/12 格实机画面、GPU 帧率、光影兼容、手持物品握持、坐船/矿车坐高、Lyra 戴帽 `1.991` 格高度通过两格门洞、Blockbench 桌面端打开回写、`CompanionEquipmentScreen` 预览框与 Shift+右键、`CompanionSelectScreen`、`AriaSettingsScreen`、真实 Netty C2S 发包、自定义语音资源包播放及中文 IME 选词；`reports/w5-3d-models/` 下的渲染图均为离线软件渲染，并非实机截图）；
  - 填入真实云端模型 API Key（如 `gpt-6-luna`）后的真实 `POST /v1/responses`（`store: false` 与加密推理项重放）连通性、端到端实战游玩体验、自然语言跟随/停留、长期记忆回提、重生语气、延迟与 Token 消耗；
  - Windows PowerShell 脚本 `scripts/run_tests.ps1`（本轮在 Linux 无 `pwsh` 环境下仅做静态检查）；
  - 公开广泛分发前对 `minecraft.wiki` / `zh.minecraft.wiki` 的 Weird Gloop 站点运维许可与 API Key 分发安全复核。
