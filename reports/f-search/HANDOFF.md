# Aria Team F — Wave 2 修复轮（真实站点可用检索）交接单 (`HANDOFF.md`)

- **团队 / 批次**: `Team F — External Knowledge & Tool Calling`（Wave 2 Fix Round：真实站点检索、线性时间提取、相关性门禁、缓存一致性与传输/隐私加固）
- **交付日期 (UTC)**: `2026-12-18`
- **分支与基线**:
  - 工作分支：`f-search/production-retrieval`（在 `b37e4d6fef8f62046ca66caedb7149502376a798` 之上追加提交，零 rebase、零强推）
  - 修复提交：`0822ddf`（A1–A3、B1–B8、C1–C7、D1–D5、E1–E2、P3 与 `live-acceptance-log.md`）
  - 合入主干：`636b201`（无冲突合并 `origin/main` @ `c998cc1a03e74fc49f5bd06590e69e192029f4d2`，包含 PRs #15–#20 及 Team A PR #20 的 `EXTERNAL_PRIVACY_REFUSED` / `external_no_relevant_document` 契约）
- **隔离声明**: 全部开发与测试均在独立克隆 `/home/wangziyi_google_com/F-Search/wave2` 及只读基线 worktree `/home/wangziyi_google_com/F-Search/baseline_b37e4d6` 完成；`/home/wangziyi_google_com/aria/` 全程零改动；未强推、未合并 `main`、未创建 PR、未使用任何付费 API Key。

---

## 1. 关键架构决策与本轮变更汇总

1. **B2(e) MediaWiki 决策**：彻底**删除**未在实网验证的 `api.php` TextExtracts 路径，改为**直接按站点自身文章路径抓取 HTML 条目页**（`minecraft.wiki` / `zh.minecraft.wiki` 与 `/w/...` 用 `/w/<Title>`；`/wiki/...` 用 `/wiki/<Title>`；每站最多 3 个候选标题，404 视为正常且不触发冷却）。单次实网验收中 `minecraft.wiki` 与 `wiki.aidancbrady.com` 的 `robots.txt` 均实测禁止 `api.php` 且放行文章页，验证该决策正确。
2. **A1–A3 线性提取与正文隔离**：删除 `TextAndHtmlExtractor` 内全部整文正则，改写为单遍 `O(n)` 扫描（32 个 1 MiB 病态输入均在 `2–186 ms` 完成）；修复 `<script>`/`<style>` 闭合、`hidden`/`aria-hidden="true"`/`display:none` 跳过及单遍实体解码（不再二次剥离 `<...>`）；仅提取主正文容器（`mw-content-text` > `<main>`/`role="main"`/`<article>` > `<body>`）并跳过 MediaWiki/文档生成器噪音类（`infobox`, `navbox`, `noexcerpt`, `navigation-not-searchable`, `toc`, `mw-editsection`, `mw-jump-link`, `hatnote`, `reference`, `reflist`, `catlinks`, `printfooter`）。
3. **B1 / B3–B8 / C1–C7 / D1–D5 / E1–E2 / P3**：
   - HTML/XHTML/Markdown/纯文本解压上限 `1,048,576` B（到限即停并关闭连接、保留完整 UTF-8 字符、非错误），JSON 与 `robots.txt` 保持 `262,144` B 严格报错；
   - 严格主题/内容词相关性门禁（`NO_RESULTS` / `no_relevant_document`），移除 `PassageSelector` 模组偏置词表，纯主题提问从首段开始，禁止首页/索引页与专题页同列；
   - `ExternalKnowledgeDiskCache` 删除 `stripRawHtml`、原样保存已提取文本与 `robots.txt`、删除损坏/孤儿文件、缓存同站链接（C1）、仅按抓取 URL 建键（C4）、不缓存局部失败结果（C3）、查询缓存 TTL 不超过底层页剩余寿命（C7）；
   - DNS 与流式读取均受截止时间与取消约束，单请求上限 `3,000 ms`，单次 `retrieve` 上限 `10` 次 HTTP 请求，支持 `429`/`503` `Retry-After`（上限 `3,600 s`）及 GitHub `403`/`429` `x-ratelimit-remaining: 0`；
   - 新增 `OnlinePlayerNameRegistry`（`@EventBusSubscriber`）接入生产隐私门禁并支持公开字段豁免，版本字段免 IP 检测，千分位单数免坐标误报，空格/逗号/斜杠三连数均判为坐标；
   - 修复全部可落地 P3 项（见 §4 已知局限说明未改冻结文件项）。

---

## 2. 每项需求对应测试一览（`b37e4d6` 失败 -> 新提交通过）

在只读 `baseline_b37e4d6` 上编译运行 6 个兼容测试类（`PASS=89 FAIL=30`）并在新代码上全量通过（`122/122` 活跃 external 测试通过）：

- **A1**: `ExternalKnowledgeExtractionTest#a1LinearTimeOnAllPathologicalOneMegabyteInputsAndTruncatedHtml` + `ExternalKnowledgeCacheAndResilienceTest#diskCacheResistsRegexDosCorruptPayloadsOrphanFilesPreservesRobotsAndSkipsIndexRewriteOnRead`（`b37e4d6` 均超时 FAIL -> 新 HEAD < 1s PASS）
- **A2**: `ExternalKnowledgeExtractionTest#a2HandlesScriptLessThanHiddenElementsAndSinglePassEntityDecoding` + `ExternalKnowledgeCacheAndResilienceTest#diskCacheEnforcesLruEntryCapByteCapHtmlStrippingAndShortNegativeCaching`（`b37e4d6` FAIL -> PASS）
- **A3**（含 `>= 600 KB` MediaWiki 构造样例）: `ExternalKnowledgeExtractionTest#a3ExtractsOnlyMainContentFromLargeMediaWikiFixtureAndSelectsLeadAndUsagePassages` + `#a3RespectsVoidElementsInSkippedContainersCapsLongTitleAndFallsBackThroughContainers`（`b37e4d6` FAIL -> PASS）
- **B1**: `ExternalKnowledgeExtractionTest#b1TruncatesOversizedHtmlCleanlyAtUtf8BoundaryAndRejectsOversizedJsonAndRobots` + `ExternalKnowledgeSecurityTest#enforcesJsonByteCapAndAllowsLargeHtmlTextUpToOneMiB` + `#pinnedTlsTransportTruncatesOversizedGzippedHtmlCleanlyEncodesNonAsciiAndEnforcesByteDripperDeadline`（`b37e4d6` FAIL -> PASS）
- **B2**: `ExternalKnowledgeOperationsTest#searchGameplayKnowledgeUsesDirectArticlePagesOnlyNeverApiPhpForVanillaAndModWikis`（`b37e4d6` FAIL -> PASS）
- **B3**: `ExternalKnowledgeOperationsTest#strictRelevanceGateDropsOffTopicPagesEnforcesFirstParagraphRuleAndUnbiasedPassageSelector` + `ExternalKnowledgeToolExecutorE2ETest#lookupModDocumentationReturnsNoResultsWhenFetchedPageIsOffTopic`（`b37e4d6` FAIL -> PASS）
- **B4**: `ExternalKnowledgeOperationsTest#strictRelevanceGateDropsOffTopicPagesEnforcesFirstParagraphRuleAndUnbiasedPassageSelector` + `ExternalKnowledgeExtractionTest#a3ExtractsOnlyMainContentFromLargeMediaWikiFixtureAndSelectsLeadAndUsagePassages`（`b37e4d6` FAIL -> PASS）
- **B5**: `ExternalKnowledgeOperationsTest#wholeWordLinkFilteringRejectsSubstringsQueryStringsAndNonArticleNamespaces`（`b37e4d6` FAIL -> PASS）
- **B6**: `ExternalKnowledgeOperationsTest#githubAdapterCachesDocsListingAnd404SkipsUnrelatedEncodesSpacesServesCachedReadmeAndSupportsRef`（`b37e4d6` FAIL -> PASS）
- **B7**: `ExternalKnowledgeOperationsTest#modrinthConfirmationRequiresBothLoaderAndMcOrSameCodeHostRepoAndRejectsConflictsAndCommunityHosts`（`b37e4d6` FAIL -> PASS）
- **B8**: `ExternalKnowledgeExtractionTest#b8ExtractsOnlySingleExplicitLabelledVersionsAndRejectsUrlProseAndLists` + `ExternalKnowledgeOperationsTest#partialFailureNotCachedDeclaredUrlsPreFilteredAndSafeVersionMismatch`（`b37e4d6` FAIL -> PASS）
- **C1**: `ExternalKnowledgeOperationsTest#cachedLandingFollowsLinksIdenticallyNoCanonicalPoisoningAndC7QueryTtlCapping` + `ExternalKnowledgeOnlinePlayerTest#diskCacheStoresPageLinksAndReportsPageExpiresAtMs`（`b37e4d6` FAIL -> PASS）
- **C2**: `ExternalKnowledgeCacheAndResilienceTest#diskCacheResistsRegexDosCorruptPayloadsOrphanFilesPreservesRobotsAndSkipsIndexRewriteOnRead`（`b37e4d6` FAIL -> PASS）
- **C3**: `ExternalKnowledgeOperationsTest#partialFailureNotCachedDeclaredUrlsPreFilteredAndSafeVersionMismatch`（`b37e4d6` FAIL -> PASS）
- **C4**: `ExternalKnowledgeOperationsTest#cachedLandingFollowsLinksIdenticallyNoCanonicalPoisoningAndC7QueryTtlCapping`（`b37e4d6` FAIL -> PASS）
- **C5**: `ExternalKnowledgeCacheAndResilienceTest#diskCacheResistsRegexDosCorruptPayloadsOrphanFilesPreservesRobotsAndSkipsIndexRewriteOnRead`（`b37e4d6` FAIL -> PASS）
- **C6**: `ExternalKnowledgeCacheAndResilienceTest#diskCacheResistsRegexDosCorruptPayloadsOrphanFilesPreservesRobotsAndSkipsIndexRewriteOnRead`（`b37e4d6` FAIL -> PASS）
- **C7**: `ExternalKnowledgeOperationsTest#cachedLandingFollowsLinksIdenticallyNoCanonicalPoisoningAndC7QueryTtlCapping`（`b37e4d6` FAIL -> PASS）
- **D1**: `ExternalKnowledgeCacheAndResilienceTest#slowDnsRespectsDeadlineAndCancellationAndSingleHttpRequestIsCappedAt3Seconds`（`b37e4d6` FAIL：3000ms -> PASS）
- **D2**: `ExternalKnowledgeCacheAndResilienceTest#retrieveEnforcesTenHttpRequestBudgetAcrossMultipleDeclaredUrlsAndRedirects` + `ExternalKnowledgeSecurityTest#pinnedTlsTransportTruncatesOversizedGzippedHtmlCleanlyEncodesNonAsciiAndEnforcesByteDripperDeadline`（`b37e4d6` FAIL：26 请求 / dripper 超时 -> PASS）
- **D3**: `ExternalKnowledgeCacheAndResilienceTest#http503RetryAfter429LongCooldownAndGithubPrimaryRateLimitAreHonored`（`b37e4d6` FAIL -> PASS）
- **D4**: `ExternalKnowledgeOperationsTest#partialFailureNotCachedDeclaredUrlsPreFilteredAndSafeVersionMismatch`（`b37e4d6` FAIL -> PASS）
- **D5**: `ExternalKnowledgeSecurityTest#pinnedTlsTransportRejectsMismatchedCertHostnameAndUntrustedSelfSignedCert`（说明：`b37e4d6` 已启用 `setEndpointIdentificationAlgorithm("HTTPS")` 与默认信任库，该用例作为变异回归防线，移除该配置即失败，在 `b37e4d6` 与新 HEAD 均 PASS）
- **E1**: `ExternalKnowledgePrivacyAndPolicyTest#privacyGuardAllowsBenignModQueriesCompoundVersionsThousandsNumbersAndPublicFieldPlayerCollision`（`b37e4d6` FAIL -> PASS）+ `ExternalKnowledgeOnlinePlayerTest#onlinePlayerRegistryBlocksRegisteredPlayersAndAllowsPublicFieldCollisions`（新类 `OnlinePlayerNameRegistry` 在 `b37e4d6` 不存在）
- **E2**: `ExternalKnowledgePrivacyAndPolicyTest#privacyGuardRefusesSensitiveQueriesWithZeroTransportRequests`（`[#6]–[#8]`）+ `#privacyGuardAllowsBenignModQueriesCompoundVersionsThousandsNumbersAndPublicFieldPlayerCollision`（`b37e4d6` FAIL -> PASS）
- **P3**: `ExternalKnowledgeSecurityTest#enforcesMultiTenantSameSiteIsolation`、`ExternalKnowledgeCacheAndResilienceTest#robotsTxtPolicyEnforcesRfc9309SpecificAgentGroupPrecedenceAndWildcardApiPhp`、`ExternalKnowledgePrivacyAndPolicyTest#switchDisabledPreventsAllNetworkTrafficAndPrecedenceOrderIsEnforced`（`b37e4d6` 均 FAIL -> PASS）

---

## 3. 分层验证结论（严格区分已验证与完全未验证项）

### 3.1 自动化离线测试 + GameTest + JAR 审查（合入 `origin/main` `c998cc1` 后全量实测）
1. **工具链、全量单测与构建**：
   ```bash
   cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 \
     ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon
   ```
   - **结果**：`BUILD SUCCESSFUL`（1m 6s，14/14 tasks）；**`73` 个测试类、`713` 项测试：`711` 通过、`2` 跳过（`ExternalKnowledgeLiveSmokeTest` 与 Team A `DPlanningLiveModelEvalExportTest` 显式 opt-in）、`0` 失败、`0` 错误**。
2. **NeoForge GameTest（含只读 22 模组固件）**：
   ```bash
   cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 \
     ./gradlew runGameTestServer --no-daemon
   ```
   - **结果**：`BUILD SUCCESSFUL`（26s）；**`32/32` GameTests 全部通过**（`8.170 s`），`OnlinePlayerNameRegistry` 与 `RouteBExternalKnowledgeService` 在无头服务端正常装载、零外网请求。
3. **发布 JAR 字节码审查**（`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`，`1,748,989` B，`511` 项）：
   - 全部 **`479`** 个 `.class` 文件为 Java 21（major version `65`）；**`0`** 个测试类；`com/aria/companion/external/*`（82 个类）对 `net/minecraft/client/*` 与 `com/aria/companion/client/*` 引用数为 **`0`**；**`0`** 新增打包第三方库。

### 3.2 单次实网验收（`2026-12-18T07:03:51Z–07:03:57Z`，Run #1 of 3 — 100% PASS）
完整逐请求日志、返回标题/URL/摘录及缓存 `robots.txt` 转储见 [`reports/f-search/live-acceptance-log.md`](./live-acceptance-log.md)：
- **4a** `"redstone comparator"`：`OK`（`517 ms`），`https://minecraft.wiki/w/Redstone_Comparator`（`664,968 B`），718 字首段摘录含 `"signal"`、无 `{`、无 `"Jump to"`。
- **4b** `"红石比较器"`：`OK`（`516 ms`），`https://zh.minecraft.wiki/w/%E7%BA%A2%E7%9F%B3%E6%AF%94%E8%BE%83%E5%99%A8`（`702,358 B`），743 字摘录含 `"红石比较器"`。
- **4c** Mekanism `"Digital Miner how to use"`：`OK`（`2,321 ms`），`https://wiki.aidancbrady.com/wiki/Digital_Miner`（`180,057 B`），560 字 `Usage:` 摘录含 `"Digital Miner"`（`docs/Development.md` 未抓取）。
- **4d** Farmer's Delight `"Cooking Pot how to cook"`：`OK`（`1,765 ms`），`https://github.com/vectorwing/FarmersDelight/wiki/Cooking-Pot`（`213,953 B`），477 字 `Cooking:` 摘录含 `"Cooking Pot"`。
- **4e** Create `"Mechanical Press usage"`：`NO_RESULTS`（`1,488 ms`，`no_relevant_document`）；`curseforge.com` 预过滤（`0` 次请求），无关 SPA/首页/README 被 B3 拦截。
- **4f** 连续重放 `4a–4e`：全部 5 项结果完全一致、`fromCache=true`、**`0` 次网络请求**（Pass 1 共 `28` 次请求，Pass 2 共 `0` 次，单域名最多 `7` 次，`0` 次 `429`，`0` 次反爬质询）。

### 3.3 完全未验证项（严禁推论为已通过）
1. **NeoForge `@EventBusSubscriber` 实机事件触发**：`OnlinePlayerNameRegistry` 的 `PlayerLoggedInEvent` / `PlayerLoggedOutEvent` / `ServerStoppedEvent` 订阅在单元测试中无法触发，未在真实联机/单人会话中实机验证登录登出回调。
2. **真实 Minecraft `1.21.1` 图形客户端**：无头沙箱未启动图形客户端，未目视核验 `AriaSettingsScreen` 渲染排版、更新后的长隐私说明折行与点击热切换。
3. **真实云端大模型端到端联调**：严格 `0` 付费 API Key、`0` 云端模型推理调用，未实测真实 LLM 工具参数生成与 28 秒总时延表现。

---

## 4. 已知局限与未修复 P3 说明

1. **`SettingsViewState.EXTERNAL_KNOWLEDGE_DISCLOSURE_ZH` 硬编码兜底常量（未改）**：本轮 `client/**` 为禁止编辑范围，因此仅更新了 `zh_cn.json` 与 `en_us.json` 中的 `screen.aria.settings.external_knowledge_note`（游戏实际渲染文案）；若资源包缺失触发 fallback，旧常量仍为 Wave 2 初版文案。
2. **`minecraft.wiki` / `zh.minecraft.wiki` `robots.txt` AI 爬虫列表**：两站均在 `### AI bots ###` 下禁止 28 个命名 AI 爬虫访问 `/`；Aria 按玩家主动单次提问在通用 `*` 规则下抓取单页并本地缓存 48 小时，且绝不伪造/修改 `User-Agent`。公开分发前请项目所有者联系 Weird Gloop / 站点管理员确认许可（已记入 `docs/integrations.md §8.2`）。
3. **纯客户端 SPA 文档站**：如 `wiki.createmod.net`（Create 6.0），因页面正文完全由浏览器 JS 渲染，纯 HTTP 抓取会诚实返回 `NO_RESULTS`（`no_relevant_document`）。
4. **中文维基非隐藏提示语**：实网 `4b` 中 `zh.minecraft.wiki` `#mw-content-text` 内有一行未加 `noexcerpt`/`hidden` 的小工具提示句（`"正在加载互动小工具..."`），未影响核心红石比较器机制说明。
5. **坐标正则保守拒发**：按 E2 要求，任意空格/逗号/斜杠分隔的连续三个数字均视为坐标拒发，可能误拒极少数无害三数查询（已接受的隐私权衡）。

---

## 5. 变更的生产与文档文件清单（相对 `origin/main` 仅在允许范围内）

- **本轮新增/修改的生产文件**：
  - `mod/src/main/java/com/aria/companion/external/` 全部 23 个纯 Java 21 文件（新增 `OnlinePlayerNameRegistry.java`，更新其余 19 个文件，`DnsResolver`/`ExternalDocumentRetriever`/`ExternalQueryPrivacyGuard` 保持稳定）
  - `mod/src/main/resources/assets/aria/lang/{zh_cn,en_us}.json`（本轮仅改 `screen.aria.settings.external_knowledge_note`）
  - `docs/integrations.md`（§8）、`reports/f-search/{live-acceptance-log.md,HANDOFF.md,REVIEW.md}`
- **本轮新增/修改的测试文件**：`mod/src/test/java/com/aria/companion/external/` 全部 9 个文件（新增 `ExternalKnowledgeExtractionTest.java`、`ExternalKnowledgeOnlinePlayerTest.java`）
- **Wave 2 初版保留改动（本轮未触碰）**：`McRegistrationHooks.java`（L73）、`SettingsViewState.java`、`AriaSettingsScreen.java`、`SettingsViewStateTest.java`、`mod/build.gradle`（`+2` 行）及 `reports/f-search/` Wave 1 研究归档。

---

## 6. 附注：对抗性审计离线定点修复轮（基于 `12d33fe6`，`2026-12-18`）

本轮严格离线定点修复对抗性审计发现的 **6 项 P1**、**7 项 P2** 与 **3 项 P3** 缺陷，仅修改允许列表内的 9 个 `external/` 主源码文件、4 个 `external/` 测试文件及本交接/审查附注（零实网请求，未修改 `live-acceptance-log.md`、`docs/integrations.md`、`lang/*.json`、`client/**`、`McRegistrationHooks.java` 或 `mod/build.gradle`）：

- **P1 修复**：
  1. `TextAndHtmlExtractor.findTagEnd`：`quote == 0` 抵达边界返回 `-1`；未闭合引号回退（`firstGtInQuote`）每遍上限 `MAX_UNCLOSED_QUOTE_FALLBACKS = 4`，覆盖全部 5 处调用点并保留单未闭合引号正文恢复（`"<a'>'".repeat(200_000)` 实测 `16 ms`，加 `"` `22 ms`）。
  2. `TextAndHtmlExtractor` 全量切片扫描改用 JDK 21 三参 `String.indexOf(..., end)`（`hasDisplayNoneStyle`、`percentDecodeUtf8Lenient`、`scanMarkdownLineLinks`、`appendDecodedEntitiesOnce` 等全部有界切片，1 MiB 病态用例实测 `38–213 ms`）。
  3. `ModrinthIdentityResolver.selectBestSearchCandidate`（及全部 `ModrinthIdentityResolver` / `GitHubSourceAdapter` Gson 解析）改用 `isJsonArray()` 类型检查并捕获 `JsonParseException | IllegalStateException | ClassCastException`，确保 `{"hits":null|"err"|{}}` 绝不抛出 `ClassCastException` 变成 `ERROR`。
- **P2 / P3 修复**：`OutboundPrivacyGuard` 收紧 `THOUSANDS_GROUPED_NUMBER` 负向前瞻拒绝 `120,100,-30`/`120,100, 64` 同时放行 `4,000,000 FE`；`PassageSelector` 删除 `HEADING_LINE_PATTERN` 正则改线性 `parseHeadingLine`（50k 空格标题 `1–2 ms`）并支持无空格中文主题+方面查询（`"红石比较器合成配方"` / `"红石比较器减法模式"`）；`SourceDiscoveryOrchestrator.isEligibleDocumentUrl` 改用 `UrlSecurityPolicy.validateSyntaxAndHost(trimmed).allowed()` 预过滤 `localhost`/`dev.local`/`intranet`/`example.com:`；`MediaWikiSourceAdapter` 传播中转英及多候选瞬态失败防 48h 误缓存，且非标模组首页 `/wiki/MyMod` 优先尝试 `/wiki/<Subject>` 并在 404 后回落链接跟随；`GitHubSourceAdapter` 在 `docs/` 遭遇 `TIMEOUT`/`REQUEST_BUDGET_EXCEEDED` 时零网络返回磁盘缓存 README（`CANCELLED` 仍立即中止）；`ExternalKnowledgeDiskCache` 拒收并清理空 `{"payload":{}}` 与残留 `*.tmp`；`RobotsTxtPolicy.normalizePath` 对非 ASCII 路径执行 UTF-8 百分号编码匹配。
- **离线验证结果**（`env -u ARIA_LLM_API_KEY -u ARIA_EXTERNAL_LIVE_SMOKE`，`--no-build-cache --no-daemon`）：
  - `verifyJavaToolchain test build --rerun-tasks --no-build-cache --no-daemon`：**`BUILD SUCCESSFUL`**（1m 5s）；**`73` 类 / `724` 测：`722` 通过、`2` 跳过（显式 opt-in）、`0` 失败、`0` 错误**（其中 `com.aria.companion.external.*` 8 类 `133` 通过、`1` 跳过、`0` 失败；`0` 次外网请求）。
  - `runGameTestServer --no-build-cache --no-daemon`：**`BUILD SUCCESSFUL`**（27s）；**`32/32` GameTests 通过**（`8.875 s`）。
  - 发布 JAR 复核（`1,755,052` B）：`479/479` 纯 Java 21（major `65`）、`0` 测试类、`external/*` `0` 客户端引用、`0` 新增打包依赖。

