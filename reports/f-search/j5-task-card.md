# 首个 J5 工程任务卡：`J5-01` 纯 Java 按需权威资料检索与安全前置加固

- **任务卡编号**: `J5-01`（承接 `docs/java_migration_plan.md` §4 `J5` 批次；研究依据 `F-Search` 产出）
- **目标基线**: 基于 `wzy-782/aria` 合并完成后的 `J3.1` + `J4` 主线（当前研究参考提交 `30363f3fce92d64a106391eed2f660282293e095`，**开工前必须重新核对 `HEAD` 与 `STATUS.md`，绝不假设 J3.1/J4 已自动合并**）
- **核心目标**: 在保持**纯 Java 21、零外部运行依赖、玩家仅配 1 个模型 Key** 体验的前提下，交付 **路线 B（已知权威资料直读）** 首版闭环与 2 项 **P0 供应商安全/基线前置修复**。

---

## 1. 开工前置条件与范围边界

### 1.1 前置检查（开工前必做）
1. 核对主仓库 `HEAD`、确认 J3.1 修复与 J4 动态规划契约状态，不破坏既有 J1/J2/J3/J4 全部单测与 NeoForge GameTest。
2. 审阅本批次冻结规范：`output/recommendation.md`、`output/provider-matrix.csv`、`output/evidence.json`、`output/sources/{source-audit,matching-rules}.md`、`output/privacy/{search-flow-and-privacy,network-and-degradation-policy}.md` 与离线参考实现 `output/probe/`。

### 1.2 本卡包含（In Scope）
1. **P0 前置修复（`BE` / `Lead`）**：
   - 更新 `CloudProviderPreset.DEEPSEEK` 默认模型 ID：由已于 `2026-07-24` 退役的 `"deepseek-chat"` 改为 `"deepseek-flash"`。
   - 在 `OpenAiCompatibleCloudProvider.testConnectionAsync` 实施 **`ConnectionTestGuard`（Ruling Q6）**：严禁附带任何搜索工具字段，并拦截含 `:online` / `*-search-preview` / `*-search-api` 后缀的 `modelId`，给出明确简体中文提示，杜绝连接测试触发隐藏搜索计费或泄露文本。
2. **路线 B 纯 Java 按需检索核心管线（`TOOLS` + `Lead`）**：
   - 触发状态机：模块 5 被动事件零调用预门禁（`SKIP_NON_EXPLICIT_EVENT`） + 意图感知 J3 本地充分性判定（`P1`–`P4` 与排除项 `E1`–`E4`，如 `CRAFTING_RECIPE` 本地已 `SUPPORTED` 时返回 `SKIP_LOCAL_SUFFICIENT`）。
   - 白名单优先查询合成器（`<= 120` 字符）+ Layer-2 失败关闭隐私泄露门禁（剔除存档/会话 ID、玩家名/UUID、坐标、种子、密钥、完整背包、私聊、隐藏进度与未开战利品箱）。
   - **两级白名单零凭据抓取器 `PublicDocHttpClient`**：Tier 1 静态白名单（`api.modrinth.com`、`minecraft.wiki`、`zh.minecraft.wiki`、`docs.neoforged.net`、`api.github.com`/`github.com`/`raw.githubusercontent.com`）+ Tier 2 交叉验证官方模组维基；`HTTPS:443`、`Redirect.NEVER`、预检 DNS 全量非公网 IP 拦截（含 `100.64.0.0/10` CGNAT、`fc00::/7` ULA、`::ffff:0:0/96`）、`Content-Length` 预检 + `262,144 B` 流式截断、`retryCount = 0`（对 `429`/反爬/失败）+ `Retry-After` 本地冷却熔断、项目标识且玩家匿名的 `User-Agent`。
   - **Modrinth 本地元数据隔离（Ruling Q3）**：Modrinth API v2 仅在本地 Java 解析模组身份、版本与 `wiki_url`，**严禁**将 `project.body` 正文发给云端 LLM。
   - **不可信网页净化 + 本地 `SpoilerGuardIndex`（Ruling Q1）**：双重 HTML 编码安全净化、11 类规范注入模式中和、`MAX_SANITIZED_EXCERPT_CHARS = 1,600`（硬上限 `2,400`）、在 `ProgressionEntry` 脱敏前采集隐藏词条脱敏为 `[SPOILER_REDACTED]`，且序列化入 LLM prompt 前严格剥离审计字段 `redacted_spoiler_ids[]`。
   - **版本匹配与本地事实优先裁决（Ruling Q4）**：严格区分 `EXACT | MINOR_COMPAT | MISMATCH | UNKNOWN`（无版本标注一律 `UNKNOWN`）；在 J3 `VERIFIED_CURRENT` **或 `INCOMPLETE`** 状态下，只要本地配方 `SUPPORTED`，冲突外网配方一律 `LOCAL_RUNTIME_WINS` 并抑制冲突配方原文。
   - **非存档本地版本感知缓存**：存于世界存档目录外的独立缓存目录（LRU `<= 256` 条 / `<= 10 MiB`，SHA-256 键，按 TTL 与 `modpack_fingerprint`/模组版本变更自动失效）。
3. **最小设置与引用呈现（`UX` + `BE`）**：
   - 在 `CloudConfigManager` 非密配置增加 `web_search_enabled`（**默认 `false` 手动开启**）及可调单问/会话配额字段（默认单问 `1` 搜 `2` 抓、会话 `20` 次）。
   - 在 `AriaSettingsScreen` 增加清晰的简体中文「按需联网查阅官方文档」开关、隐私说明与预算上限项；在回答中透出规范中文引用（`EvidenceRef.sourceUrl`，`verified=false`）及 8 类清晰降级提示（`degradation_notice_zh`）。
   - 对无公开官方 API 或反爬站点（如 `www.mcmod.cn`）提供**不自动抓取的手动查阅参考提示**，绝不绕过反爬/Cloudflare/CAPTCHA。

### 1.3 明确不包含（Out of Scope / Non-Goals）
- **不做路线 A**（不接入 OpenAI `/v1/responses`、Anthropic `/v1/messages`、Gemini 原生接地、Kimi 多轮 `$web_search`、Zhipu/DashScope/Ark 私有搜索扩展）。
- **不做路线 C**（不在 `J5-01` 接入 Tavily/Brave/Exa/Serper 等需第 2 个 Key 的搜索 API；DeepSeek `/v1/tools/search` 留待 `J5-02` 视路线 B 覆盖率决定）。
- **不硬编码 CurseForge `x-api-key`**、不抓取 `*.fandom.com` / `mcmod.cn` / Reddit / Bilibili、不打包离线维基镜像进 Mod JAR。
- **不升级 MC `1.21.1` / NeoForge `21.1.268`**、不引入任何新的第三方 Java 运行时依赖（仍仅用 JDK 21 标准库 + Minecraft 内置 Gson/SLF4J）。

---

## 2. 独占文件所有权分工（对齐 `docs/java_migration_plan.md` §3）

| 角色 | 独占写入范围 | 主要交付 |
|---|---|---|
| **Lead** | `com.aria.companion.protocol.*`, `AriaBridgeService` J5 接线, `docs/j5_contract.md`, `docs/integrations.md`（修订移除 `mcmod.cn` 自动抓取）, `assets/aria/lang/{zh_cn,en_us}.json`, `mod/src/gametest/`, `STATUS.md` | 冻结 `WebSearchConfig`、`ExternalEvidenceRecord`、`WebLookupPort` 协议；总集成、全量构建与文档同步 |
| **BE** | `com.aria.companion.providers.{CloudProviderPreset,CloudConfigManager,OpenAiCompatibleCloudProvider,ConnectionTestGuard}`（若 `CloudProviderPreset` 归 Lead 协议包则由 Lead 同步改 `deepseek-flash`）, `mod/src/test/java/com/aria/companion/providers/` | P0 `deepseek-flash` 切换、`ConnectionTestGuard`、非密配置读写扩展、LLM prompt 外部证据有界序列化（`<= 6,144 B`，不挤占本地 J3，且剥离 `redacted_spoiler_ids`）、`EvidenceRef.sourceUrl` 映射 |
| **TOOLS** | `com.aria.companion.tools.web.*`（新子包：`WebSearchTriggerGate`, `AllowlistQueryBuilder`, `PublicDocHttpClient`, `UrlSecurityPolicy`, `ModIdentityResolver`, `UntrustedContentSanitizer`, `SpoilerGuardIndex`, `LocalWebEvidenceCache`, `ExternalFactConflictResolver`）, `mod/src/test/java/com/aria/companion/tools/web/` | 完整纯 JDK 21 路线 B 检索、缓存、两级白名单/SSRF、净化、防剧透、跨语言术语锚定与冲突裁决实现（参考 `output/probe/src/` 离线原型） |
| **UX** | `com.aria.companion.client.dialogue.{SettingsViewState,AriaSettingsScreen,DialogueViewState}`, `mod/src/test/java/com/aria/companion/client/dialogue/` | 「按需联网查阅官方文档」默认关闭开关、预算参数控件、引用来源与降级提示展示 |
| **QA** | `qa/j5_verification.md`, `mod/src/test/java/com/aria/companion/qa/J5WebLookupBlackBoxTest.java`, `reports/QA.md` | 独立黑盒离线回环验证（覆盖全部 9 类必测场景 + 反元泄露 + J1–J4 零回归）；绝不修改生产代码 |

---

## 3. 验收通过条件（Acceptance Criteria）

全部以下条件必须在无付费调用、无外部 Python/Node 依赖条件下通过，方可宣布 `J5-01` 完成：

1. **构建与零新增依赖**: `mod/build.gradle` 零新增第三方运行时依赖；`./gradlew verifyJavaToolchain test --no-daemon` 100% 通过（含既有 J1/J2/J3/J4 全部测试无回归）且 `runGameTestServer` 通过。
2. **P0 修复验证**: `CloudProviderPreset.DEEPSEEK.defaultModelId()` 为 `"deepseek-flash"`；`testConnectionAsync` 对含 `:online` / `*-search-preview` 的 `modelId` 直接拦截并输出中文告警，发送 `0` 个网络请求。
3. **被动事件零请求（模块 5 红线）**: 连续注入 20+ 次被动游戏事件（捡物、回家、开箱、合成完成、闲置、收信、读档、好感变化）及启动/切换存档，实测 `search_calls = 0`、`page_fetches = 0`、`model_calls = 0`。
4. **本地充分不联网 & 开关关闭零请求**: 对已存在本地 `SUPPORTED` 配方的 `CRAFTING_RECIPE` 提问返回 `SKIP_LOCAL_SUFFICIENT`（`0` 抓取）；`web_search_enabled = false` 时返回 `DEGRADE_DISABLED`（`0` 抓取）并附清晰中文提示。
5. **隐私白名单与防剧透闭环**: 含存档 ID、玩家名/UUID、坐标、种子、API Key、完整背包、私聊、隐藏任务的 `S-PILOT` 用例，出站查询严格 `<= 120` 字符且不含任何敏感词；抓取正文中的隐藏任务剧透被脱敏为 `[SPOILER_REDACTED]`，且序列化后的 LLM 请求体 **绝对不含** `redacted_spoiler_ids` 与隐藏词条。
6. **缓存命中、过期与版本变更失效**: 相同公开查询二次命中 `FETCH_CACHE_HIT`（`0` 抓取）；超过 TTL 触发 `STALE_EXPIRED`；`modpack_fingerprint` 或模组版本变更触发 `INVALIDATED_VERSION_CHANGE`；缓存目录位于世界存档之外且不包含任何密钥或原始 HTML。
7. **版本不符与本地魔改优先**: `1.19.2 Forge` 攻略判定 `MISMATCH` 并带中文告警；无版本标注页面判定 `UNKNOWN`；本地 J3 `INCOMPLETE` + `SUPPORTED` KubeJS 魔改配方压过外网原版配方（`LOCAL_RUNTIME_WINS`），且所有外部证据恒为 `verified=false`、`untrusted=true`、`action.type="NONE"`。
8. **恶意网页、SSRF 与零凭据隔离**: 双重编码 `&lt;script&gt;`、`&#x202E;`、`<svg>`、中英文提示词注入、`/op` 与回显密钥全部中和；`302` 重定向、超限 `Content-Length > 262,144 B`、非白名单域名、`100.64.0.1` / `fc00::1` / `::ffff:127.0.0.1` / `169.254.169.254` / `0177.0.0.1` / `file://` 全部拦截；外部抓取请求观测到 `0` 个 `Authorization` 头与 `0` 个密钥泄露。
9. **断网、限流与预算耗尽**: 断网/不可达降级 `DEGRADE_OFFLINE`；HTTP `429` 零自动重试（`retryCount = 0`）并触发 `Retry-After` 冷却降级 `DEGRADE_RATE_LIMITED`；超过单问/会话配额触发 `DEGRADE_BUDGET_EXHAUSTED` 并停止发包。
10. **Modrinth ToS 隔离（Ruling Q3）**: 自动化断言确认 Modrinth API 返回的 `project.body` 绝不会出现在发往云端 LLM 的 HTTP 请求体中。
11. **诚实边界与回滚**: 所有模拟/回环测试结论明确标注为离线验证（不等同实机联网通过）；单机实网单次礼貌冒烟检查（验证 `api.modrinth.com` / `minecraft.wiki` / `wiki.aidancbrady.com` 的实际响应头与 Cloudflare 行为）单独记入 `docs/integrations.md`；关闭 `web_search_enabled = false` 可瞬时无损回退至纯本地 J3 行为。
