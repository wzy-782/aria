# Aria Team F — Wave 2 修复轮独立审查与复验报告 (`REVIEW.md`)

- **最终审查日期 (UTC)**: `2026-12-18`
- **独立审查人**: `qa-reviewer`（独立执行 `b37e4d6` 基线失败验证、单次实网验收 `4a–4f`、范围/所有权边界与 `detailMessage` 审计）
- **协调者 / 最终复验人**: `coordinator`（合并 `origin/main` `c998cc1` 后执行全量 `verifyJavaToolchain test build --rerun-tasks`、`runGameTestServer` 与 JAR 字节码核查）
- **最终结论**: **PASS（0 `BLOCKER`、0 `MAJOR`、0 未闭环缺陷；`b37e4d6` 失败矩阵闭环、实网验收 Run #1 `4a–4f` 100% 通过、合并 `origin/main` 后 `711/711` 离线单测 + `32/32` GameTests 全绿）**

---

## 1. 范围与所有权边界审计

- **分支与提交链路**：`f-search/production-retrieval` 严格基于 `b37e4d6fef8f62046ca66caedb7149502376a798` 向前提交（`0822ddf` 修复轮提交 -> `636b201` 无冲突合并 `origin/main` `c998cc1` -> 文档收尾提交），零 rebase、零强推。
- **本轮允许编辑范围核验（100% 合规）**：
  - `mod/src/main/java/com/aria/companion/external/**`（修改 19 个 + 新增 `OnlinePlayerNameRegistry.java`）
  - `mod/src/test/java/com/aria/companion/external/**`（修改 6 个 + 新增 `ExternalKnowledgeExtractionTest.java`、`ExternalKnowledgeOnlinePlayerTest.java`）
  - `mod/src/main/resources/assets/aria/lang/{zh_cn,en_us}.json`（**仅**更新既有键 `screen.aria.settings.external_knowledge_note`）
  - `docs/integrations.md`（§8）、`reports/f-search/{live-acceptance-log.md,HANDOFF.md,REVIEW.md}`
- **禁止目录零改动核验（相对 `b37e4d6`）**：`game/McRegistrationHooks.java`、`mod/build.gradle`、`protocol/**`、`planning/**`、`runtime/**`、`providers/**`、`bridge/**`、`tools/**`、`inventory/**`、其余 `game/**`、`client/**`、`AriaConfig.java`、根 `STATUS.md` 在本轮修复中均零改动；临时改写的 `reports/gametest/` 与 `reports/a-planning/run/` 已还原不提交；`/home/wangziyi_google_com/aria` 与 `/home/wangziyi_google_com/F-Search/baseline_b37e4d6` 均干净无修改。
- **静态不变量核验**：`0` 新增第三方依赖；`com.aria.companion.external.*` `0` 客户端类导入/引用；`0` `api.php` 执行路径（仅 Javadoc 说明）；`0` `MECHANIC_KEYWORDS` / `GENERIC_ZH_TO_EN_CONCEPTS` / `stripRawHtml`。

---

## 2. `qa-reviewer` 基线 `b37e4d6` 失败验证矩阵

将只读 `baseline_b37e4d6` 的 `mod/src/main/java/com/aria/companion/external/*.java` 与本轮 6 个兼容测试类编译至隔离目录运行 JUnit 5（10s 单测超时上限），在 `b37e4d6` 上实测 **`PASS=89 FAIL=30 SKIP=0`**，在新 HEAD 上 **`119/119 PASS`**（另 `ExternalKnowledgeOnlinePlayerTest` 3/3 覆盖新类 `OnlinePlayerNameRegistry` 与新 SPI）：

| 需求项 | 对应测试方法 | `b37e4d6` 实测结果 | 新 HEAD 结果 |
|---|---|---|---|
| **A1** | `ExternalKnowledgeExtractionTest#a1LinearTimeOnAllPathologicalOneMegabyteInputsAndTruncatedHtml`<br>`ExternalKnowledgeCacheAndResilienceTest#diskCacheResistsRegexDosCorruptPayloadsOrphanFilesPreservesRobotsAndSkipsIndexRewriteOnRead` | **FAIL**（1000ms 超时 / 10s 超时） | **PASS**（< 1s） |
| **A2** | `ExternalKnowledgeExtractionTest#a2HandlesScriptLessThanHiddenElementsAndSinglePassEntityDecoding`<br>`ExternalKnowledgeCacheAndResilienceTest#diskCacheEnforcesLruEntryCapByteCapHtmlStrippingAndShortNegativeCaching` | **FAIL**（`<script>` 清空正文、实体后二次剥离 `<item>`） | **PASS** |
| **A3**（含 `>= 600 KB` MediaWiki 样例） | `ExternalKnowledgeExtractionTest#a3ExtractsOnlyMainContentFromLargeMediaWikiFixtureAndSelectsLeadAndUsagePassages`<br>`ExternalKnowledgeExtractionTest#a3RespectsVoidElementsInSkippedContainersCapsLongTitleAndFallsBackThroughContainers` | **FAIL**（泄露站点噪音与 JSON、标题超 160 字） | **PASS** |
| **B1** | `ExternalKnowledgeExtractionTest#b1TruncatesOversizedHtmlCleanlyAtUtf8BoundaryAndRejectsOversizedJsonAndRobots`<br>`ExternalKnowledgeSecurityTest#enforcesJsonByteCapAndAllowsLargeHtmlTextUpToOneMiB`<br>`ExternalKnowledgeSecurityTest#pinnedTlsTransportTruncatesOversizedGzippedHtmlCleanlyEncodesNonAsciiAndEnforcesByteDripperDeadline` | **FAIL**（大 HTML 报 `BODY_TOO_LARGE` / 超时） | **PASS** |
| **B2** | `ExternalKnowledgeOperationsTest#searchGameplayKnowledgeUsesDirectArticlePagesOnlyNeverApiPhpForVanillaAndModWikis` | **FAIL**（走 `api.php` 且标题派生错） | **PASS** |
| **B3 / B4** | `ExternalKnowledgeOperationsTest#strictRelevanceGateDropsOffTopicPagesEnforcesFirstParagraphRuleAndUnbiasedPassageSelector`<br>`ExternalKnowledgeToolExecutorE2ETest#lookupModDocumentationReturnsNoResultsWhenFetchedPageIsOffTopic` | **FAIL**（无关页返 `OK`、首页与专题页并存） | **PASS** |
| **B5** | `ExternalKnowledgeOperationsTest#wholeWordLinkFilteringRejectsSubstringsQueryStringsAndNonArticleNamespaces` | **FAIL**（子串与非条目链接误跟） | **PASS** |
| **B6** | `ExternalKnowledgeOperationsTest#githubAdapterCachesDocsListingAnd404SkipsUnrelatedEncodesSpacesServesCachedReadmeAndSupportsRef` | **FAIL**（未缓存 `contents/docs`、编码空格失败） | **PASS** |
| **B7** | `ExternalKnowledgeOperationsTest#modrinthConfirmationRequiresBothLoaderAndMcOrSameCodeHostRepoAndRejectsConflictsAndCommunityHosts` | **FAIL**（仅匹配 loader 即错误确认） | **PASS** |
| **B8** | `ExternalKnowledgeExtractionTest#b8ExtractsOnlySingleExplicitLabelledVersionsAndRejectsUrlProseAndLists`<br>`ExternalKnowledgeOperationsTest#partialFailureNotCachedDeclaredUrlsPreFilteredAndSafeVersionMismatch` | **FAIL**（多版本列表误抽 `1.19.2`、`4294967296.0` 抛异常） | **PASS** |
| **C1 / C4 / C7** | `ExternalKnowledgeOperationsTest#cachedLandingFollowsLinksIdenticallyNoCanonicalPoisoningAndC7QueryTtlCapping` | **FAIL**（缓存首页丢链接、canonical 覆盖、TTL 重置） | **PASS** |
| **C2 / C5 / C6** | `ExternalKnowledgeCacheAndResilienceTest#diskCacheResistsRegexDosCorruptPayloadsOrphanFilesPreservesRobotsAndSkipsIndexRewriteOnRead` | **FAIL**（`payload:null` 异常、孤儿文件、`robots.txt` 损毁） | **PASS** |
| **C3 / D4** | `ExternalKnowledgeOperationsTest#partialFailureNotCachedDeclaredUrlsPreFilteredAndSafeVersionMismatch` | **FAIL**（局部失败入缓存、抓 `.json`/黑名单 URL） | **PASS** |
| **D1** | `ExternalKnowledgeCacheAndResilienceTest#slowDnsRespectsDeadlineAndCancellationAndSingleHttpRequestIsCappedAt3Seconds` | **FAIL**（3s DNS 阻塞 500ms 截止） | **PASS** |
| **D2** | `ExternalKnowledgeCacheAndResilienceTest#retrieveEnforcesTenHttpRequestBudgetAcrossMultipleDeclaredUrlsAndRedirects`<br>`ExternalKnowledgeSecurityTest#pinnedTlsTransportTruncatesOversizedGzippedHtmlCleanlyEncodesNonAsciiAndEnforcesByteDripperDeadline` | **FAIL**（发出 26 请求、dripper 超时） | **PASS** |
| **D3** | `ExternalKnowledgeCacheAndResilienceTest#http503RetryAfter429LongCooldownAndGithubPrimaryRateLimitAreHonored` | **FAIL**（503 `Retry-After` 报 `HTTP_ERROR`） | **PASS** |
| **D5** | `ExternalKnowledgeSecurityTest#pinnedTlsTransportRejectsMismatchedCertHostnameAndUntrustedSelfSignedCert` | **PASS**（说明：`b37e4d6` 已有 `HTTPS` 校验与默认 CA，此为变异防线用例） | **PASS** |
| **E1 / E2** | `ExternalKnowledgePrivacyAndPolicyTest#privacyGuardRefusesSensitiveQueriesWithZeroTransportRequests` (`#6`–`#8`)<br>`ExternalKnowledgePrivacyAndPolicyTest#privacyGuardAllowsBenignModQueriesCompoundVersionsThousandsNumbersAndPublicFieldPlayerCollision`<br>`ExternalKnowledgeOnlinePlayerTest#onlinePlayerRegistryBlocksRegisteredPlayersAndAllowsPublicFieldCollisions` | **FAIL**（`1.21.1-10.7.19.65` 与 `4,000,000` 误拒、三连坐标漏放、无 `OnlinePlayerNameRegistry`） | **PASS** |
| **P3** | `ExternalKnowledgeSecurityTest#enforcesMultiTenantSameSiteIsolation`<br>`ExternalKnowledgeCacheAndResilienceTest#robotsTxtPolicyEnforcesRfc9309SpecificAgentGroupPrecedenceAndWildcardApiPhp`<br>`ExternalKnowledgePrivacyAndPolicyTest#switchDisabledPreventsAllNetworkTrafficAndPrecedenceOrderIsEnforced` | **FAIL**（多租户、`robots.txt` 版本 UA/`%70`、`disabled`/`"false"`） | **PASS** |

---

## 3. 最终分项验证结果（严格区分验证类别）

### 3.1 自动化离线测试 + GameTest + JAR 审计（合入 `origin/main` `c998cc1` 后）
| 验证项 | 命令 | 实测结果 | 证据类别 |
|---|---|---|---|
| **工具链 + 全量单测 + 构建** | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon` | `BUILD SUCCESSFUL`（1m 6s）；**`73` 类 / `713` 测：`711` 通过、`2` 跳过、`0` 失败、`0` 错误** | 离线自动化实测（0 外网） |
| **NeoForge GameTest（22 模组）** | `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 ./gradlew runGameTestServer --no-daemon` | `BUILD SUCCESSFUL`（26s）；**`32/32` GameTests 通过**（`8.170 s`） | 无头服务端实测（0 外网） |
| **发布 JAR 字节码与卫生检查** | Python `zipfile`/`struct` + JDK 21 `javap -v` 检查 `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` | `1,748,989` B / `511` 项 / `479` `.class` 全为 major `65`（Java 21）；`0` 测试类；`com.aria.companion.external.*`（82 类）`0` 客户端引用；`0` 新增打包依赖 | 产物静态字节码核验 |

### 3.2 单次实网验收（`4a–4f`，Run #1 of 3）
- 已由 `qa-reviewer` 使用真实 `PinnedTlsHttpTransport` + `DnsResolver.SYSTEM` 在 `2026-12-18T07:03:51Z–07:03:57Z` 执行完毕并 100% 通过（`28` 次请求 Pass 1，`0` 次请求 Pass 2 `4f` 缓存重放，`0` 次 `429`，`0` 次反爬质询），完整记录见 [`reports/f-search/live-acceptance-log.md`](./live-acceptance-log.md)。

### 3.3 完全未验证项
1. `OnlinePlayerNameRegistry` 的 NeoForge `@EventBusSubscriber` 实机登录/登出/停服事件回调（无法通过 JUnit 单元测试覆盖）。
2. 真实 Minecraft `1.21.1` 图形客户端 `AriaSettingsScreen` 渲染、长隐私说明折行与界面热切换。
3. 真实云端大模型带 Key 端到端工具调用循环与 28 秒总时延表现。

---

## 4. 历史归档
- Wave 2 初版独立审查（`b37e4d6`：`59` 类 `609/609` 离线单测 + `26/26` GameTests，Findings #1–#7 闭环）与 Wave 1 可行性研究审查（`25bd65f`：9 场景 122 断言离线 PoC）均完整保留在 Git 提交历史及 `reports/f-search/` 归档目录中。
