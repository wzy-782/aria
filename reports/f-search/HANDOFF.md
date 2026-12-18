# Aria F-Search（J5 互联网攻略检索可行性研究）交接单 (`HANDOFF.md`)

- **批次名称**: `F-Search` — J5 互联网攻略检索可行性研究（研究与独立离线 PoC，零修改正式运行时依赖）
- **完成日期**: `2026-12-16`
- **工作区根目录**: `/home/wangziyi_google_com/F-Search/`（只读输入 `input/`，交付物 `output/`，构建与临时副本 `scratch/`）
- **隔离声明**: 全程未触碰、未切换、未改写会话 A 的 `/home/wangziyi_google_com/aria/` 工作树、共享 `STATUS.md`、构建文件或正式资产；未推送、未发布、未使用任何付费 API Key、未修改全局环境或真实游戏实例。

---

## 1. 基线与成员分工记录

- **仓库基线**: `wzy-782/aria` 独立只读副本 `/home/wangziyi_google_com/F-Search/scratch/repo/`，检出提交 **`30363f3fce92d64a106391eed2f660282293e095`**（`feat(java): complete J3 modpack data, inventory awareness, visibility and Phase 0 fixes`；未假设 J3.1 已合并）。
- **只读输入**: `/home/wangziyi_google_com/F-Search/input/Aria-Module-05-Narrative.md`（`v0.1 2026-12-15`）。
- **Swarm 实际成员与独占写入边界**:
  - `coordinator`（协调者/主编）：`scratch/{SWARM_BOARD.md,FROZEN_BASELINE.md,pilot_sample_case.json}` 及 `output/{recommendation.md,provider-matrix.csv,evidence.json,j5-task-card.md,REVIEW.md,HANDOFF.md}`
  - `providers`：`output/providers/`
  - `sources`：`output/sources/`
  - `privacy`：`output/privacy/`
  - `qa`：`output/probe/`（源码/脚本/报告，零 `.class`/缓存）及 `scratch/probe_build/`（编译产物）
  - `reviewer`（独立检查人）：`scratch/reviewer/`（只读审计全部输入与交付物，完成 Gate 1 小样交叉检查与 Gate 3 终审）

---

## 2. 交付文件清单（`/home/wangziyi_google_com/F-Search/output/`）

### 2.1 主编根目录交付物（6 个文件）
| 文件路径 | 用途 |
|---|---|
| `output/recommendation.md` | 三条路径（原生检索 / 已知资料直读 / 可选独立搜索）全面对比、默认与降级路线决策、可调单问预算档位与费用公式、安全治理冻结规则与 `UNKNOWN` 边界 |
| `output/provider-matrix.csv` | 19 行 × 17 列机器可读供应商能力与计费矩阵（2 个内置预设 + 11 个代表性 `OPENAI_COMPATIBLE`/主流端点 + 6 个 Route C 独立搜索 API） |
| `output/evidence.json` | 符合 `schema_version: "1.0.0-j5-research"` 的 `S-PILOT-MEK-INFUSER` 完整结构化证据示例（含本地权威覆盖、防剧透、净化与费用核算） |
| `output/j5-task-card.md` | 首个 J5 工程任务卡 `J5-01`（含 P0 前置修复、纯 Java 路线 B 范围、角色独占分工与 11 条验收通过条件） |
| `output/REVIEW.md` | Gate 1 小样交叉检查、Gate 3 独立终审、问题修复闭环、实测命令证据与明确未验证项清单 |
| `output/HANDOFF.md` | 本中文交接单 |

### 2.2 各专业子目录交付物
- **`output/providers/`**：
  - `provider-audit.md`（19 个端点的协议差异、知识/搜索/读页分离、计费触发点与 `30363f3` 逐行差距分析）
  - `provider-rows.csv`（与根目录 `provider-matrix.csv` 字节一致的源矩阵）
  - `pilot-sample.md`、`pilot-rows.csv`（Gate 1 小样，已同步修正 M-01 与 m-05）
- **`output/sources/`**：
  - `source-audit.md`（CurseForge、Modrinth、GitHub 作者文档、官方 Wiki、MC 百科、社区攻略的访问方式、许可、鉴权、反爬不绕过策略与 `UNKNOWN` 登记）
  - `matching-rules.md`（项目元数据 vs 攻略正文分离、P1–P4 模组/作者/加载器/版本匹配规则、整合包魔改本地优先裁决、跨语言英查中答与缓存引用规则）
  - `pilot-sample.md`（Gate 1 小样，已对齐最新冻结裁决）
- **`output/privacy/`**：
  - `search-flow-and-privacy.md`（模块 5 被动事件零请求预门禁、10 步触发状态机、意图感知充分性判定、白名单优先查询合成 + Layer-2 失败关闭隐私门禁、`SpoilerGuardIndex` 防元泄露与 3 路线隐私对比）
  - `network-and-degradation-policy.md`（两级白名单、HTTPS:443、`Redirect.NEVER`、全量 CIDR+CGNAT+ULA+IPv4 映射 IPv6 SSRF 拦截、JDK 21 DNS-rebinding 说明、262,144 B 字节/超时/零重试边界、零凭据隔离、`testConnectionAsync` 门禁与 8 类中文降级提示）
  - `pilot-sample.md`（Gate 1 小样，已同步修正 M-06、M-07）
- **`output/probe/`**：
  - `src/com/aria/fsearch/probe/*.java`（11 个纯 JDK 21 零外部依赖源码文件：`FactConflictResolver`、`JsonUtil`、`LocalSearchCache`、`LoopbackWikiStubServer`、`PilotProbeRunner`、`ProbeModels`、`QuerySanitizer`、`SafeHttpFetcher`、`TriggerAndSearchPipeline`、`UntrustedContentSanitizer`、`UrlSecurityPolicy`）
  - `run_probe.sh`（一键离线编译运行脚本，默认编译至 `scratch/probe_build/` 且先校验再建目录，拒绝污染 `output/probe/`）
  - `probe-report.md`、`probe-results.json`（9 场景 122 项断言离线实测报告与机器可读结果，严格区分回环实测计数与模拟费用）
  - `pilot-report.md`（已标注 Gate 1 历史快照并指向 `probe-report.md`）

---

## 3. 实际执行的命令与结果

| 序号 | 执行命令 | 实测结果 | 证据类别 |
|---|---|---|---|
| 1 | `git -C /home/wangziyi_google_com/F-Search/scratch/repo rev-parse HEAD` | `30363f3fce92d64a106391eed2f660282293e095`（工作树干净） | 本地仓库实观 |
| 2 | `/home/wangziyi_google_com/F-Search/output/probe/run_probe.sh --build-dir /home/wangziyi_google_com/F-Search/scratch/coordinator_reverify --java-home /home/wangziyi_google_com/aria/.tools/jdk-21 --json-out .../reverify-results.json` | **`exit 0`**；`javac --release 21 -Xlint:all -Werror` 0 警告编译 11 文件；**`9/9` 场景、`122/122` 断言全部通过**；回环实测：`search_calls=0`、`page_fetches=15`、`model_calls=0`、`cache_hits=1`、`stub_hits=14`、`redirects_blocked=1`、`ssrf_blocked=12`、`auth_headers=0`、`secret_leaks=0`、`bytes=4,595`；实际付费 `$0.0000` | 本地离线回环实测 (`OBSERVED_LOCAL_LOOPBACK`) |
| 3 | `/home/wangziyi_google_com/F-Search/output/probe/run_probe.sh --build-dir /home/wangziyi_google_com/F-Search/output/probe/coord_neg_test --java-home /home/wangziyi_google_com/aria/.tools/jdk-21` | **`exit 2`**（拦截写入 `output/probe/`）且确认未创建目标目录 | 本地脚本实测 |
| 4 | Python 3 联合校验脚本（CSV 19×17、Schema、反泄露、复验计数比对、卫生扫描） | **`ALL_COORDINATOR_CHECKS_PASSED`**（`provider-matrix.csv` 与 `provider-rows.csv` 字节一致；`evidence.json` 合法且 0 敏感词泄露；`output/` 下 0 个 `.class`/`.jar`/游戏资产/缓存/存档/私有仓库副本/真实 API Key） | 本地自动化复验 |

> **诚实声明**：以上所有离线回环测试、静态文档核查与脚本校验**均不等于** Minecraft `1.21.1` NeoForge 实机通过，也**不证明**外网维基 Cloudflare 连通性或付费云端真实账单表现。

---

## 4. 关键发现

1. **推荐默认路线为路线 B（纯 Java 已知权威资料直读，默认开关关闭、一键开启）**：仅需玩家现有的 **1 个模型 Key**、零新增 Java 依赖、搜索附加费 **`$0.0000`**，通用于全部 13 个模型端点（含 `$0` 本地 Ollama/LM Studio/vLLM），且端到端掌控白名单查询词、SSRF 拦截、防剧透与 `LOCAL_RUNTIME_WINS` 冲突裁决。
2. **路线 A（供应商原生联网）不可作为默认，且绝不能把单家能力推广给所有 `OPENAI_COMPATIBLE`**：13 个模型端点分裂为 7 套不兼容协议；2026 年已发生 3 起重大下线/退役（DeepSeek `deepseek-chat` `2026-07-24`、Groq Compound `2026-09-21`、Perplexity Sonar `/chat/completions` `2026-09-27`）；远端服务端搜索存在绕过本地白名单泄露原始聊天与坐标的结构性隐私风险（`M-07`）；OpenAI `gpt-4.1-mini` GA `web_search` 单次成本 `$0.0132` 约为路线 B 摘录增量 `$0.00024` 的 **55 倍**。
3. **发现 2 项必须前置到 `J5-01` 的 P0 基线隐患**：
   - `CloudProviderPreset.DEEPSEEK` 默认模型仍为已退役的 `deepseek-chat`，必须改为 `deepseek-flash`。
   - `OpenAiCompatibleCloudProvider.testConnectionAsync` 的 `"ping"` 若遇用户手动填写 `:online` 或 `*-search-preview`，会触发隐蔽搜索计费与文本外发，必须加 `ConnectionTestGuard` 拦截。
4. **数据源与合规关键定案**：
   - **Modrinth** 严格限于本地 Java `METADATA` 解析，绝不把 `project.body` 转发给云端 LLM（规避其 ToS AI/ML 训练禁止条款）。
   - **MC 百科 (`www.mcmod.cn`)** 因无公开官方 API 且存在反爬/WAF，正式移出自动抓取白名单，改为**仅引用/手动查阅链接**（同步修订旧 `docs/integrations.md` §4.3 草案）。
   - **CurseForge** 因强制 `x-api-key` 且 ToS 禁止开源项目硬编码密钥，不进入单 Key 默认链路（仅可作可选 BYO-Key 扩展）。
   - **Fandom / Reddit / Bilibili / 贴吧** 均不纳入路线 B 自动抓取。
5. **J3 深度耦合修复洞察**：基线 `30363f3` 的 `DefaultTurnEvidenceProvider` 在存在 `unsupportedMechanicsNotes` 时会将整包标为 `INCOMPLETE`，且 `ProgressionEntry` 会提前清空隐藏任务字段；因此 J5 必须在 `INCOMPLETE` 状态下照常执行 `LOCAL_RUNTIME_WINS` 配方冲突保护，并在隐藏字段被清空前于本地 JVM 内存构建 `SpoilerGuardIndex`，且序列化入 LLM 前彻底剥离 `redacted_spoiler_ids[]`。

---

## 5. 待决事项与下次最小步骤

### 5.1 待决事项（留待后续工程与产品拍板）
1. **产品拍板**：确认 J5 首版开关默认值保持 `web_search_enabled = false`（保守手动开启，零意外网络访问）还是允许在首次遇到不支持机器机制时通过单次弹窗引导玩家手动开启。
2. **实网冒烟待核验（`UNKNOWN` 项）**：`J5-01` 开工前用单次礼貌 Java HTTP 请求确认 `minecraft.wiki/api.php`、`zh.minecraft.wiki/api.php` 对 JDK 21 `HttpClient` 的 Cloudflare 响应，以及 `wiki.aidancbrady.com` 的实际 MediaWiki 路径与文稿许可。
3. **远期路线 C 取舍**：视 `J5-01` 路线 B 在重型整合包中的官方文档命中率，再决定是否在 `J5-02` 为 DeepSeek 预设增加同 Key `/v1/tools/{search,fetch}` 可选补盲，或为高阶玩家提供可选 BYO-Key Brave/Tavily 扩展。

### 5.2 下次最小可执行步骤
1. 待会话 A 的 **J3.1** 修复及 **J4**（动态冒险规划）合入主仓库后，核对主仓最新 `HEAD` 与 `STATUS.md`。
2. 审阅并批准 [`output/j5-task-card.md`](./j5-task-card.md)，在独立工程分支上启动 **`J5-01` 第一小步**：先完成 2 项 P0 修复（`CloudProviderPreset.DEEPSEEK` 改为 `deepseek-flash` + `ConnectionTestGuard` 拦截 `:online`/`*-search-preview` 并补齐单测），再按任务卡将 `output/probe/src/` 的纯 Java 21 离线原型迁移整合为正式 `com.aria.companion.tools.web.*` 包。
