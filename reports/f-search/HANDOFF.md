# Aria Team F — Wave 2 生产级外部文档检索交接单 (`HANDOFF.md`)

- **团队 / 批次**: `Team F — External Knowledge & Tool Calling`（Wave 2：生产级纯 Java Route B 互联网官方文档检索）
- **交付日期 (UTC)**: `2026-12-18`
- **分支与基线**:
  - 工作分支：`f-search/production-retrieval`
  - 起点基线：`origin/main` @ `50ca4915a064ae6b47c52970953cfa0ef8d6304c`（合入提交前已再次 `git fetch origin` 确认最新 `origin/main`）
  - 首提交合并研究分支：`origin/f-search/j5-web-search-feasibility`（`25bd65f`，`reports/f-search/` 下 31 个研究产物随生产分支同行，合入提交 `c600abd`）
- **环境隔离声明**: 全部开发与验证均在独立隔离克隆 `/home/wangziyi_google_com/F-Search/wave2` 内完成；只读借用 `/home/wangziyi_google_com/aria/.tools/jdk-21` 与只读符号链接 `mod/.gametest_mods`（写入 `.git/info/exclude`，未暂存/未提交任何 mod jar）；`/home/wangziyi_google_com/aria/` 工作树、共享 `STATUS.md` 及玩家存档全程零触碰；未强推、未合并 `main`、未创建 PR、未使用任何付费 API Key。

---

## 1. Wave 2 成员分工与冻结边界

| 成员 | 职责范围 | 独占写入路径 |
|---|---|---|
| `coordinator` | 分支/基线、内部 SPI 契约冻结、最终全量验收（Gradle/GameTest/JAR/集成同步）、交付报告与推送 | 7 个内部 SPI 文件、`reports/f-search/{HANDOFF.md,REVIEW.md}` |
| `fetch-security-dev` | DNS-pinned TLS 传输、URL/SSRF 安全策略、`robots.txt` (RFC 9309)、限流与 429/反爬冷却、出站隐私兜底、LRU 磁盘缓存 | `UrlSecurityPolicy`、`PinnedTlsHttpTransport`、`RobotsTxtPolicy`、`SafeExternalHttpClient`、`OutboundPrivacyGuard`、`ExternalKnowledgeDiskCache` |
| `sources-dev` | 零模组硬编码的多源发现、Modrinth v2 仅元数据解析、GitHub/MediaWiki/通用 HTML 适配、HTML/Markdown 清洗与 800 字高相关段落摘录 | `TextAndHtmlExtractor`、`PassageSelector`、`ModrinthIdentityResolver`、`GitHubSourceAdapter`、`MediaWikiSourceAdapter`、`GenericHtmlDocAdapter`、`SourceDiscoveryOrchestrator` |
| `integration-dev` | `ExternalKnowledgeRetrievalPort` 生产实现、默认开启开关与配置持久化、设置界面开关行与隐私说明、`McRegistrationHooks` 接入、`mod/build.gradle` 测试禁用开关、`docs/integrations.md` §8 | `ExternalKnowledgeSettings`、`RouteBExternalKnowledgeService`、`McRegistrationHooks.java`（仅 L72–73）、`SettingsViewState.java`、`AriaSettingsScreen.java`、`SettingsViewStateTest.java`、`zh_cn.json`/`en_us.json`、`mod/build.gradle`、`docs/integrations.md` |
| `qa-reviewer` | 离线回环/安全/隐私/缓存/端到端测试、单次礼貌实网冒烟、独立代码与所有权终审 | `mod/src/test/java/com/aria/companion/external/**` |

---

## 2. 变更文件清单

### 2.1 新增生产源码（`mod/src/main/java/com/aria/companion/external/`，22 个纯 Java 21 文件，零新第三方依赖）
- **内部 SPI 契约（7 个）**：`DnsResolver.java`、`ExternalHttpTransport.java`、`FetchOutcome.java`、`ExternalFetchClient.java`、`ExternalCacheStore.java`、`ExternalDocumentRetriever.java`、`ExternalQueryPrivacyGuard.java`
- **抓取安全、隐私与缓存（6 个）**：`UrlSecurityPolicy.java`、`PinnedTlsHttpTransport.java`、`RobotsTxtPolicy.java`、`SafeExternalHttpClient.java`、`OutboundPrivacyGuard.java`、`ExternalKnowledgeDiskCache.java`
- **通用多源发现与摘录（7 个）**：`TextAndHtmlExtractor.java`、`PassageSelector.java`、`ModrinthIdentityResolver.java`、`GitHubSourceAdapter.java`、`MediaWikiSourceAdapter.java`、`GenericHtmlDocAdapter.java`、`SourceDiscoveryOrchestrator.java`
- **端口实现与开关配置（2 个）**：`ExternalKnowledgeSettings.java`（`DEFAULT_ENABLED = true`，优先级 `aria.externalKnowledge.enabled` > `ARIA_EXTERNAL_KNOWLEDGE_ENABLED` > `<configDir>/aria-external-knowledge.json` > 默认值）、`RouteBExternalKnowledgeService.java`（`BACKEND_ID = "route_b_official_docs"`，构造零 I/O）

### 2.2 允许范围内的最小存量改动（8 个文件）
- `mod/src/main/java/com/aria/companion/game/McRegistrationHooks.java`：仅替换第 73 行默认初始值为 `com.aria.companion.external.RouteBExternalKnowledgeService.createProductionDefault()`（构造零 I/O）
- `mod/src/main/java/com/aria/companion/client/dialogue/SettingsViewState.java` & `AriaSettingsScreen.java`：仅新增“联网查阅官方文档”开关行与一行隐私外发说明，经由 `ExternalKnowledgeSettings` 静态访问器实时读写并立即生效（无需重启）
- `mod/src/main/resources/assets/aria/lang/zh_cn.json` & `en_us.json`：仅在 `screen.aria.settings.endpoint_changed_warn` 后紧邻插入 6 个中英文键
- `mod/build.gradle`：仅在 `runs.gameTestServer` 与 `tasks.withType(Test)` 各新增 1 行 `systemProperty 'aria.externalKnowledge.enabled', 'false'`
- `docs/integrations.md`：新增第 8 节（服务清册、端点、限流、许可条款、官方文档 URL 与核查日期、证据分类与实网冒烟观测表）
- `reports/f-search/HANDOFF.md` & `reports/f-search/REVIEW.md`：更新 Wave 2 交付与审稿记录（保留 Wave 1 归档）

### 2.3 新增与扩充测试（8 个文件）
- `mod/src/test/java/com/aria/companion/external/LoopbackStubHttpTransport.java`（纯 IPv4 `127.0.0.1` 回环测试桩，零外网）
- `mod/src/test/java/com/aria/companion/external/ExternalKnowledgeSecurityTest.java`（55 项：SSRF、全量禁用网段、DNS 绑定防重绑定直连 TLS、重定向、256 KiB 与 gzip 炸弹截断、Content-Type、多租户 `isSameSite`、零凭据头）
- `mod/src/test/java/com/aria/companion/external/ExternalKnowledgePrivacyAndPolicyTest.java`（27 项：坐标/UUID/路径/IP/密钥/玩家名拒发、非误报验证、开关优先级、零构造 I/O）
- `mod/src/test/java/com/aria/companion/external/ExternalKnowledgeCacheAndResilienceTest.java`（7 项：磁盘缓存命中/TTL/版本失效/LRU/无原始 HTML/负缓存、429 冷却、Cloudflare 反爬拒重试、`robots.txt` RFC 9309 组优先级、6s 截止与 `CANCELLED` 取消）
- `mod/src/test/java/com/aria/companion/external/ExternalKnowledgeOperationsTest.java`（7 项：三类操作、未见过模组发现、Modrinth `body`/`modrinth.com` HTML 隔离、GitHub/MediaWiki/通用 HTML 单跳、`minecraft.wiki` `api.php` 被 `robots.txt` 拦截后合规 `/w/` 降级、800 字摘录与版本保留）
- `mod/src/test/java/com/aria/companion/external/ExternalKnowledgeToolExecutorE2ETest.java`（1 项：真实 `DefaultPlanningToolExecutor` 端到端集成、`untrusted=true`、注入剥离、版本失配标记、`LOCAL_RUNTIME_WINS`、热开关禁用）
- `mod/src/test/java/com/aria/companion/external/ExternalKnowledgeLiveSmokeTest.java`（1 项：默认跳过，仅在显式开启 `-Daria.externalKnowledge.liveSmoke=true` 时运行）
- `mod/src/test/java/com/aria/companion/client/dialogue/SettingsViewStateTest.java`（扩充至 11 项：开关持久化、启动参数锁定、零构造 I/O、坏 JSON 兜底）

---

## 3. 分层验证结论（严格区分实测与未验证边界）

### 3.1 自动化离线测试 + GameTest + JAR 校验（**已验证**）
所有自动化任务均在 `aria.externalKnowledge.enabled=false`、`env -u ARIA_LLM_API_KEY` 下运行，零公网请求、零付费调用：

1. **工具链、全量单测与构建**：
   ```bash
   cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 \
     ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon
   ```
   - **结果**：`BUILD SUCCESSFUL`（43s，13/13 tasks executed）；Java 21 (`21.0.13.1+2-LTS`) 工具链核验通过。
   - **单测统计**：共 **`59`** 个测试类（较基线 `53` 新增 `+6`），**`610`** 项测试——**`609` 通过、`1` 跳过（`ExternalKnowledgeLiveSmokeTest` 显式 opt-in）、`0` 失败、`0` 错误**。
2. **NeoForge GameTest（含只读 22 模组固件）**：
   ```bash
   cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 \
     ./gradlew runGameTestServer --no-daemon
   ```
   - **结果**：`BUILD SUCCESSFUL`（25s）；**`26/26` GameTests 全部通过**（`7.657 s`），`McRegistrationHooks` 装载生产默认 `RouteBExternalKnowledgeService` 在独立服务端下零客户端类加载、零外网请求、零缓存目录残留。
3. **发布 JAR 字节码与依赖审查**（`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`，`1,641,449` 字节，`481` 项）：
   - **Java 版本**：全部 **`449`** 个 `.class` 文件均为 classfile major version `65`（纯 Java 21）。
   - **零测试类混入**：无任何 `mod/src/test/**` 或 `LoopbackStubHttpTransport` 等测试类。
   - **零公共代码引用客户端类**：经 `javap -v` 全量扫描，`com/aria/companion/external/*`（65 个 `.class`）及 `McRegistrationHooks` 对 `net/minecraft/client/*` 与 `com/aria/companion/client/*` 的引用数为 **`0`**（JAR 内非 `client/` 包中引用客户端类的仅有既有的 3 个客户端专用类 `AriaClientMod`、`McClientHooks`、`AriaCompanionClientRenderer`）。
   - **零新增打包第三方库**：JAR 顶层目录仅为 `META-INF/`、`assets/`、`com/`，无 `jarJar` 或外部依赖包。

### 3.2 单次礼貌实网冒烟（**已观测 `2026-12-18`**，执行 1 次，零 Key/零重试/零绕过）
使用生产 `SafeExternalHttpClient` + `PinnedTlsHttpTransport` + `DnsResolver.SYSTEM`（详表见 `docs/integrations.md` §8.5）：
- `GET https://api.modrinth.com/v2/project/mekanism`：**`200 OK`**（216 ms，5,769 B，gzip，`x-ratelimit-limit: 300`，`remaining: 299`），返回 `wiki_url`/`source_url`/`issues_url` 字段（`body`/`description` 被代码忽略）。
- `GET https://api.github.com/repos/mekanism/Mekanism/readme`（`Accept: application/vnd.github.raw+json`）：**`200 OK`**（207 ms，5,158 B，`etag`，`x-ratelimit-limit: 60`，`remaining: 59`），直返原始 Markdown。
- `GET https://raw.githubusercontent.com/mekanism/Mekanism/1.21.1/README.md`：**`404 NOT_FOUND`**（111 ms，验证猜测分支名易失效，而 `/readme` 端点更稳健）。
- `GET https://minecraft.wiki/api.php?...`（先查 `GET https://minecraft.wiki/robots.txt`）：**`BLOCKED_ROBOTS`**（145 ms，`robots.txt` 返回 `200 OK` 4,150 B，无 Cloudflare 质询，但明确包含 `User-Agent: *` -> `Disallow: /*api.php`、`Disallow: /*rest.php/`、`Disallow: /*?action=`，同时允许 `/w/<Article_Title>`；客户端严格遵守，`0` 次请求打到 `api.php`，`0` 重试）。
- **尚未实网探活的子项**：针对 `minecraft.wiki` / `zh.minecraft.wiki` 的 `/w/<Encoded_Title>` HTML 降级路径已在离线回环中完整验证（含中文 UTF-8 路径与 `robots.txt` 全站禁止场景），但**未在公网实际发起 `/w/` 请求**（遵守单次冒烟额度，真实 Weird Gloop Cloudflare 对 `/w/` HTML 的响应需留待后续实机观察）。

### 3.3 真实 Minecraft 客户端实机运行（**未验证**）
- 当前环境为无图形界面的 Linux 沙箱，**未启动真实 Minecraft 1.21.1 NeoForge 图形客户端**：
  - 未目视核验 `AriaSettingsScreen` 在不同 GUI Scale / 分辨率下的按钮排版、中文折行与隐私说明显示；
  - 未在实机游戏内点击切换“联网查阅官方文档”开关并验证整合包真实对话体验。

### 3.4 真实云端大模型联调（**未验证**）
- 全程严格 `0` 付费 API Key、`0` 真实云端大模型调用：
  - 未实测真实 LLM 在不同模组问题上选择 `lookup_mod_documentation` / `search_gameplay_knowledge` / `retrieve_public_guide` 工具调用参数的准确率与多轮 28 秒总预算表现；
  - 仅通过 `ExternalKnowledgeToolExecutorE2ETest` 对接真实 `DefaultPlanningToolExecutor` 验证了协议解析、注入剥离、版本冲突标注与 `LOCAL_RUNTIME_WINS`。

---

## 4. 已知风险与遗留注意事项

1. **`minecraft.wiki` / `zh.minecraft.wiki` 实网 `/w/` 可达性**：`minecraft.wiki/robots.txt` 已实测禁止 `/*api.php`，代码已合规降级至 `/w/<Encoded_Title>` HTML；若实际访问 `/w/` 时 Weird Gloop Cloudflare 返回质询（`403`/`503`），Aria 会按策略诚实返回 `BLOCKED_BOT_CHALLENGE` 冷却并交由模型凭本地数据或明确说明作答，绝不绕过反爬。
2. **无文档/非标文档站模组**：若某模组既未在 `mods.toml` 声明有效文档 URL，也无法在 Modrinth v2 通过元数据交叉核验，或官网依赖前端 SPA 渲染（无服务端静态 HTML 正文），Aria 将诚实返回 `NO_RESULTS`，不会捏造信息。
3. **800 字符摘录预算**：单文档上限受冻结协议 `ExternalDocumentEvidence`（800 字符）约束，复杂多方块机器长文可能仅覆盖与提问关键词最匹配的段落；如后续实机反馈不足，需由 Lead 与 Team A 联合评估协议变更。
4. **默认开关策略**：当前按技术负责人要求设为 `ExternalKnowledgeSettings.DEFAULT_ENABLED = true`（集中为单一命名常量，若项目所有者决定保守默认关闭，只需改这一处常量及对应单测预期）。
5. **与并行团队的集成顺序**：`origin/a-planning/tools-for-questions` 与 `origin/g-companion/honest-feedback-active-character` 尚未合入 `main`；待合入后建议由技术负责人做一次实机带 Key 烟雾验证（开启设置开关，分别提问原版红石机制与已安装陌生模组机制）。

---

## 5. 历史归档：Wave 1 可行性研究交接摘要（`2026-12-16`，基线 `30363f3`）

- Wave 1 独立离线研究与 PoC（`origin/f-search/j5-web-search-feasibility` @ `25bd65f`）已通过合并提交 `c600abd` 完整保留于本分支 `reports/f-search/` 下（含 `recommendation.md`、`provider-matrix.csv`、`evidence.json`、`j5-task-card.md`、`providers/`、`sources/`、`privacy/`、`probe/`）。
- Wave 1 核心结论（选用纯 Java 零额外 Key 的 Route B 已知权威资料直读；禁止自动抓取 `mcmod.cn`/CurseForge/Fandom/Reddit/Bilibili/贴吧；Modrinth 严格仅做元数据解析绝不返回 `body`）已在 Wave 2 中完整落地为生产代码。其中 Wave 1 建议的「Java 触发状态机与本地事实冲突裁决器」已按 Wave 2 架构分工交由 Team A（模型自主工具调用 + `DefaultPlanningToolExecutor` / `ClaimVerificationEngine`）统一承载，两项 Provider P0 修复亦由 Team A 单独跟进；默认开关由技术负责人在 Wave 2 拍板为 `DEFAULT_ENABLED = true`。
