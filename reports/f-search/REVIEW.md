# Aria Team F — Wave 2 生产级外部文档检索审查与复验报告 (`REVIEW.md`)

- **最终审查日期 (UTC)**: `2026-12-18`
- **独立审查人**: `qa-reviewer`（独立审计范围、所有权边界、安全/隐私/反爬/缓存/端到端测试与单次实网冒烟）
- **协调者 / 最终复验人**: `coordinator`（执行最终 `verifyJavaToolchain test build --rerun-tasks`、`runGameTestServer` 与发布 JAR 字节码核查）
- **最终结论**: **PASS（0 `BLOCKER`、0 未闭环 `MAJOR`、0 未闭环 `MINOR` — Wave 2 审查发现的 3 项 `MAJOR` + 4 项 `MINOR` 全部修复并回归通过）**

---

## 1. 审查范围与文件所有权核验

- **基线与分支**：`f-search/production-retrieval` 自 `origin/main`（`50ca4915a064ae6b47c52970953cfa0ef8d6304c`）切出，首提交合并 `origin/f-search/j5-web-search-feasibility`（`25bd65f`，提交 `c600abd`）。
- **允许编辑范围审计（100% 合规，零越界修改）**：
  - `mod/src/main/java/com/aria/companion/external/**`（新增 22 个纯 Java 21 生产文件）
  - `mod/src/test/java/com/aria/companion/external/**`（新增 7 个测试与回环桩文件）
  - `mod/src/main/java/com/aria/companion/game/McRegistrationHooks.java`（**仅** L73 一行初始化替换为 `RouteBExternalKnowledgeService.createProductionDefault()`，构造零 I/O）
  - `mod/src/main/java/com/aria/companion/client/dialogue/SettingsViewState.java`、`AriaSettingsScreen.java`、`mod/src/test/java/com/aria/companion/client/dialogue/SettingsViewStateTest.java`（**仅** 1 行“联网查阅官方文档”开关 + 1 行隐私外发说明及对应测试）
  - `mod/src/main/resources/assets/aria/lang/{zh_cn,en_us}.json`（**仅**在 `screen.aria.settings.endpoint_changed_warn` 后插入 6 个键）
  - `mod/build.gradle`（**仅** `+2` 行：`runs.gameTestServer` 与 `tasks.withType(Test)` 各加 `systemProperty 'aria.externalKnowledge.enabled', 'false'`，零新增依赖）
  - `docs/integrations.md`（§8）、`reports/f-search/{HANDOFF.md,REVIEW.md}`
- **禁止目录零修改核验**：`protocol/**`、`planning/**`、`runtime/**`、`providers/**`、`bridge/**`、`tools/**`、`inventory/**`、`game/**` 其余文件、`AriaConfig.java`、`DialogueViewState.java`、根 `STATUS.md` 均未修改；测试运行临时改写的 `reports/gametest/` 与 `reports/a-planning/run/` 已还原且不纳入提交；`/home/wangziyi_google_com/aria/` 全程干净无改动。

---

## 2. 独立 QA 审查问题闭环记录（Findings #1–#7 全部关闭）

| 编号 | 原始级别 | 责任角色 | 审查发现的问题 | 修正措施与回归验证证据 | 状态 |
|---|---|---|---|---|---|
| **#1(a)/(b)** | **MAJOR** | `sources-dev` | 单次实网冒烟观测到 `minecraft.wiki/robots.txt` 明确 `Disallow: /*api.php`，导致原版及同样禁 `api.php` 的模组 MediaWiki 站点查询直接失败而无合规降级路径 | 在不绕过 `robots.txt` 的前提下，于 `SourceDiscoveryOrchestrator` 与 `MediaWikiSourceAdapter` 中对 `BLOCKED_ROBOTS` 增加合规 `GenericHtmlDocAdapter` 降级（原版尝试 `/w/<Encoded_Title>`，模组站尝试声明的 HTML 页面）；同步修复 `stripFragment` 对中文 UTF-8 `%XX` 路径二次转义以及提取正文混入 `<head>`/`<title>` 的问题。由 `ExternalKnowledgeOperationsTest.vanillaAndModdedMediaWikiFallBackStrictlyRobotsCompliantWhenApiPhpIsDisallowed` 回归验证（含 `Disallow: /` 场景 `0` 次命中 `/w/`） | **已关闭** |
| **#2** | **MAJOR** | `sources-dev` | 若 `mods.toml` 的 `displayURL` 含 `https://modrinth.com/mod/<slug>`，旧逻辑会将其作为 `GENERIC_HTML` 抓取，进而间接把渲染后的 Modrinth `body`/`description` 作为证据返回 | `ModrinthIdentityResolver.isModrinthHost` 将 `modrinth.com` / `*.modrinth.com` 排除出文档抓取候选，同时保留 `extractModrinthSlugHint` 仅供本地 `api.modrinth.com` 元数据查询。由 `ExternalKnowledgeOperationsTest` 回归验证 | **已关闭** |
| **#3** | **MAJOR** | `sources-dev` | `TextAndHtmlExtractor.isSameSite` 遗漏 `wiki.gg` / `miraheze.org` 等多租户后缀，导致 `GenericHtmlDocAdapter` 单跳可能跨模组 Wiki 跳转 | `TextAndHtmlExtractor.isSameSite` 与 `GenericHtmlDocAdapter` 统一委托给 `UrlSecurityPolicy.isSameSite`。由 `ExternalKnowledgeOperationsTest` 回归验证拦截 `moda.wiki.gg -> modb.wiki.gg` 与 `a.miraheze.org -> b.miraheze.org` | **已关闭** |
| **#4** | **MINOR** | `integration-dev` / `coordinator` | 默认 Gradle `Test` 任务不透传 `-Daria.externalKnowledge.liveSmoke=true` | 为严格遵守 `mod/build.gradle` 所有权边界（仅 `+2` 行），保留不改动 `build.gradle`，并在 `docs/integrations.md` §8.5 文档化 `JAVA_TOOL_OPTIONS="-Daria.externalKnowledge.liveSmoke=true"` 显式触发命令 | **已关闭** |
| **#5** | **MINOR** | `fetch-security-dev` | `RobotsTxtPolicy` 将 `*` 与特定 Agent (`aria`) 组按前缀长度混排而非遵守 RFC 9309 §2.2.1 特定组优先规则 | 拆分为特定组与通配组规则列表，特定组存在时独占生效（空 `Disallow:` 放行全站）。由 `ExternalKnowledgeCacheAndResilienceTest.robotsTxtPolicyEnforcesRfc9309SpecificAgentGroupPrecedenceAndWildcardApiPhp` 回归验证 | **已关闭** |
| **#6** | **MINOR** | `fetch-security-dev` | `OutboundPrivacyGuard` 检查畸形 URL 字段时 `catch` 分支直接返回 `false`，跳过 `IPV4_PATTERN` 检查 | 修复为仅在 `uri.getHost() != null` 时于 `try` 内返回，畸形 URL 穿透至 `IPV4_PATTERN` 拦截。由 `ExternalKnowledgePrivacyAndPolicyTest` 通过 `https://docs.example.com/%5B192.168.1.50%5D` 回归验证 | **已关闭** |
| **#7** | **MINOR** | `sources-dev` & `integration-dev` | 未确认 slug 重复查一次 `/v2/project/{id}`；查询缓存键未包含 `maxDocuments`；`docs/integrations.md` 实网数据与测试数需同步 | `ModrinthIdentityResolver` 增加 `attemptedSlugsOrIds` 去重；`SourceDiscoveryOrchestrator.buildQueryCacheKey` 加入 `max=<maxDocuments>`；同步更新 `docs/integrations.md` §8.2–§8.5。由 `ExternalKnowledgeOperationsTest` 回归验证 | **已关闭** |

---

## 3. 安全测试覆盖逐项审查（`qa-reviewer` 核验通过）

- **DNS 重绑定与协议/端口边界**：`ExternalKnowledgeSecurityTest`（55 项）通过直连回环 TLS 服务器与不可由系统 DNS 解析的 `.invalid` 域名直接验证 `PinnedTlsHttpTransport` 仅连接经预检绑定的 `InetAddress:443`、执行 SNI 与 HTTPS 主机名校验、零二次 DNS 查询；同时覆盖 `http://`/`file://`/非 443 端口/URL 内嵌凭据/控制与双向字符/IP 字面量、全部禁用站点（`mcmod.cn`、CurseForge、Fandom、Reddit、Bilibili、贴吧、搜索引擎及子域）、全量私有/回环/链路本地/云元数据/CGNAT/ULA/IPv4 映射 IPv6/混合公私多 A 记录 DNS 拒绝。
- **重定向、载荷、内容类型与凭据剥离**：手动重定向 1/2 跳成功、3 跳返回 `REDIRECT_LIMIT`、重定向指向私网或黑名单域名立即拦截；`Content-Length` 预检、chunked 流式读取与 gzip 压缩炸弹均严格在 `262,144` 字节截断；非允许 Content-Type 拦截；`Authorization` / `Cookie` / `Proxy-Authorization` / `X-Api-Key` 全链路零发送。
- **隐私门禁、缓存、反爬与时延**：`ExternalKnowledgePrivacyAndPolicyTest`（27 项）验证 UUID、坐标、路径、IP、密钥、玩家名均以 `DISABLED_BY_POLICY` 零请求拦截；`ExternalKnowledgeCacheAndResilienceTest`（7 项）验证磁盘缓存无原始 HTML/脚本/玩家信息、TTL 过期、模组版本变更失效、256 项与 10 MiB LRU 淘汰、429 零重试 + `Retry-After` 冷却、Cloudflare 403/503 零重试冷却、6 秒总时限与 `CANCELLED` 及时取消。
- **无模组硬编码 & 端到端契约**：`ExternalKnowledgeOperationsTest`（7 项）与 `ExternalKnowledgeToolExecutorE2ETest`（1 项）验证代码库完全未提及的虚拟模组（`chronoweave`、`starforge`）全链路检索、Modrinth `body` 零透传、`DefaultPlanningToolExecutor` 注入剥离与 `LOCAL_RUNTIME_WINS`。

---

## 4. 最终分项验证结果（严格区分验证类别）

### 4.1 自动化离线单测 + GameTest + JAR 审查（**已执行并通过**）
| 验证项 | 执行命令 | 实测结果 | 证据类别 |
|---|---|---|---|
| **工具链 + 全量单测 + 构建** | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon` | `BUILD SUCCESSFUL`（43s）；Java `21.0.13.1+2-LTS` 验证通过；**`59` 类 / `610` 测：`609` 通过、`1` 跳过（opt-in live smoke）、`0` 失败、`0` 错误** | 离线自动化实测（回环桩，0 外网） |
| **NeoForge GameTest（22 模组）** | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 ./gradlew runGameTestServer --no-daemon` | `BUILD SUCCESSFUL`（25s）；**`26/26` GameTests 通过**（`7.657 s`） | 本地无头服务端实测（0 外网） |
| **发布 JAR 字节码与卫生检查** | Python `zipfile` + `struct` + JDK 21 `javap -v` 检查 `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` | `1,641,449` B / `481` 项 / `449` 个 `.class` 全为 major `65`（Java 21）；`0` 测试类；`com.aria.companion.external.*`（65 类）与 `McRegistrationHooks` `0` 客户端类引用；`0` 新增打包依赖 | 产物静态字节码核验 |

### 4.2 单次礼貌实网冒烟（**已观测 `2026-12-18`**）
- 以 `JAVA_TOOL_OPTIONS="-Daria.externalKnowledge.liveSmoke=true"` 运行生产 `SafeExternalHttpClient` + `PinnedTlsHttpTransport` 共 1 次（详表见 `docs/integrations.md` §8.5）：
  - `api.modrinth.com/v2/project/mekanism`：`200 OK`（216 ms，gzip，`x-ratelimit-limit=300`）
  - `api.github.com/repos/mekanism/Mekanism/readme`：`200 OK`（207 ms，`application/vnd.github.raw+json`，`x-ratelimit-limit=60`）
  - `raw.githubusercontent.com/mekanism/Mekanism/1.21.1/README.md`：`404 NOT_FOUND`（111 ms）
  - `minecraft.wiki/api.php`：`BLOCKED_ROBOTS`（`robots.txt` `200 OK` 4,150 B 明确 `Disallow: /*api.php`，客户端 `0` 命中 `api.php`、`0` 重试）

### 4.3 明确未验证项（严禁将离线单测或元数据冒烟视为实机通过）
1. **真实 Minecraft `1.21.1` NeoForge 客户端实机运行**：未在图形界面中打开 `AriaSettingsScreen` 核验渲染布局、中文显示与实机热切换，未在真实单人存档中跑完端到端问答。
2. **真实云端大模型联调**：严格 `0` 付费 API Key、`0` 真实模型推理调用；真实 LLM 的工具选择质量与 28 秒多轮总耗时未实测。
3. **`minecraft.wiki` / `zh.minecraft.wiki` 实网 `/w/<Article_Title>` HTML 抓取**：已在回环测试中验证合规降级与 UTF-8 编码，但未在公网实测 Weird Gloop Cloudflare 对 `/w/` HTML 的真实放行/质询状态。
4. **第三方模组文档站实网多样性**：未对任意第三方模组文档站（如 `wiki.aidancbrady.com`、`wiki.createmod.net`、`guide.appliedenergistics.org`）做批量实网探测。

---

## 5. 历史归档：Wave 1 审查记录摘要（`2026-12-16`）

- Wave 1 可行性研究与离线 PoC（基线 `30363f3`）历经 Gate 1 小样交叉检查（7 项 `MAJOR` + 6 项 `MINOR` 全闭环）与 Gate 3 终审（5 项 `MINOR` 全闭环），独立离线 PoC 9/9 场景、122/122 断言全部通过，已归档于 `reports/f-search/probe/` 及对应研究文档。
