# Aria J5 互联网攻略检索可行性研究与架构建议 (`recommendation.md`)

- **批次与角色**: Aria `F-Search` — J5 互联网攻略检索可行性研究（协调者/主编综合报告）
- **核验日期**: `2026-12-16`
- **代码基线**: `wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095`（只读独立副本 `scratch/repo/`；不假设 J3.1 已合并；零修改会话 A 工作树）
- **游戏与发布约束**: Minecraft `1.21.1` + NeoForge `21.1.268` + 纯 Java 21 单人 Mod（零 Python/Node/后台服务，零新增正式运行时依赖，玩家安装 Mod + 配置 **1 个模型 Key** 即可正常咨询）
- **核心依据**: `input/Aria-Module-05-Narrative.md`、`docs/j2_contract.md`、`docs/j3_contract.md`、`docs/java_migration_plan.md`、`output/providers/provider-audit.md`、`output/provider-matrix.csv`、`output/sources/{source-audit,matching-rules}.md`、`output/privacy/{search-flow-and-privacy,network-and-degradation-policy}.md`、`output/probe/{probe-report.md,probe-results.json}`
- **实测与边界声明**: 本研究全过程执行 **0 次真实付费 API 调用**、**0 次绕过站点防护的抓取**、**0 次外网游戏实机运行**；文档结论严格区分 **官方文档已核实 (`DOCUMENTED`)**、**本地仓库代码实观 (`OBSERVED`)**、**纯 Java 21 离线回环验证 (`OBSERVED_LOCAL_LOOPBACK`)** 与 **待实机/实网核验 (`UNKNOWN`)**。

---

## 1. 一页结论（Executive Summary）

1. **推荐默认路线：路线 B（纯 Java 已知权威资料直读）**，初期默认开关关闭（`web_search_enabled = false`，玩家在设置中一键开启），**零额外 API Key、零新增 Java 第三方 JAR、搜索附加费 `$0.0000`**。
   - **架构组成**：仅在「玩家主动提问 + 本地 J3 证据不足」时，由纯 JDK 21 客户端先用白名单构造公开查询词，再按两级白名单拉取：
     - **元数据层 (`METADATA`，仅本地 Java 解析，绝不转发云端 LLM — Ruling Q3)**：Modrinth API v2（免鉴权、`300 req/min`、JAR 哈希精准定模组与 `wiki_url`）。
     - **攻略正文层 (`GUIDE_BODY`)**：Tier 1 静态白名单（`minecraft.wiki` / `zh.minecraft.wiki` 仅原版、`docs.neoforged.net`、`github.com` / `raw.githubusercontent.com` 仅限已装模组官方仓库且强制 `ETag`） + Tier 2 交叉验证官方模组维基（如 `wiki.aidancbrady.com`、`wiki.createmod.net`、`guide.appliedenergistics.org/1.21.1/`、`*.github.io`/`*.readthedocs.io`/`*.gitbook.io`）。
   - **明确排除出默认自动直读的站点**：`www.mcmod.cn`（无公开官方 API + 反爬/WAF，改为**仅引用/手动链接**，同步修订旧 `docs/integrations.md` §4.3 草案）；`*.fandom.com`（ToS 明确禁止抓取 + 废弃分叉，永久黑名单）；CurseForge（强制 `x-api-key` 且开源项目不得硬编码，仅作为可选 BYO-Key 扩展）；Reddit / Bilibili / 贴吧（鉴权/412+WBI/过时与魔改噪声高，不自动抓取）。
2. **明确不采用路线 A（模型供应商原生联网）作为默认路线**：
   - 经对 2 个内置预设 + 11 个代表性 `OPENAI_COMPATIBLE` 及主流端点核验，**绝不能把某一供应商的联网能力推广给所有兼容接口**：13 个模型端点分裂为 **7 套互不兼容的协议家族**（Responses API、各家私有 Chat `tools[]`、顶层 `enable_search`、必须改走非 OpenAI 原生接口、两轮 `tool_calls` 循环，以及 Groq/本地 Ollama 完全无原生搜索）。
   - **2026 年真实接口断层风险**：DeepSeek 已于 `2026-07-24` 退役 `deepseek-chat`（Aria 基线 `CloudProviderPreset.DEEPSEEK` 存在 **P0 漂移**，需改默认 `deepseek-flash`）；Groq 已于 `2026-09-21` 关闭 Compound 搜索；Perplexity 已于 `2026-09-27` 退役 Sonar `/chat/completions`。
   - **隐私与成本双劣势**：路线 A 由远端模型基于完整 prompt（含原始聊天与箱子坐标）自行拼搜索词，结构性绕过 Aria 客户端白名单并可能泄露给第三方搜索子处理商（`M-07`）；且 OpenAI `gpt-4.1-mini` GA `web_search` 单次搜索附加成本 **`$0.0132`**，是路线 B 摘录输入 token 增量（`~$0.00024`）的 **55 倍**，且无法客户端缓存。
3. **可选增强路线：路线 C（可选独立搜索 API）不作为默认，仅作进阶可选扩展**：
   - Tavily / Brave / Exa / Serper / Perplexity `/search` 均要求**第二个 API Key 和独立账单**，破坏「装 Mod + 填一个模型 Key 即可用」的核心体验。
   - 唯一单 Key 例外是 **DeepSeek 用户**可复用现有 Key 调用 `POST /v1/tools/search` 与 `/v1/tools/fetch`（`$0.75/1K` 成功请求，失败/空结果免费，且保留客户端白名单构造），可作为 J5 后续批次对 DeepSeek 预设的可选补充。
4. **离线可执行 PoC 已验证纯 JDK 21 零依赖可行性**：
   - `output/probe/` 下的 11 个纯 JDK 21 源码文件（零外部依赖、全离线 `127.0.0.1` 回环）已跑通 **9/9 核心场景、122/122 项断言**（缓存命中、TTL 过期与版本/整合包指纹变更失效、版本不符与未标注版本、整合包魔改配方压过外网维基、恶意网页双重编码/提示词注入/SSRF 拦截、隐藏任务防剧透与防元泄露、断网与关闭搜索降级、HTTP 429 零重试与预算耗尽、连续 24 次被动游戏事件零请求），**真实花费 `$0.0000`**。

---

## 2. 三条技术路线横向对比与默认/降级决策

| 评估维度 | 路线 A：供应商原生联网检索<br>*(OpenAI Responses / DeepSeek tools / OpenRouter / Gemini 等)* | 路线 B：已知权威资料直读（**推荐默认**）<br>*(纯 Java：Modrinth 元数据 + 官方 Wiki/GitHub 交叉验证直读)* | 路线 C：可选独立搜索 API<br>*(Tavily / Brave / Exa / Serper / DeepSeek `/v1/tools`)* |
|---|---|---|---|
| **是否满足「1 个模型 Key 即可用」** | 仅限特定厂商；对 Groq、本地 Ollama/LM Studio/vLLM、Gemini OpenAI 兼容层均不可用 | **完全满足（13/13 模型端点通用，含 `$0` 本地 Ollama）** | **不满足（默认需第 2 个 Key）**；仅 DeepSeek `/v1/tools` 对 DeepSeek 用户单 Key 复用 |
| **与现有 `OpenAiCompatibleCloudProvider` (`30363f3`) 兼容度** | **极差**：需维护 7 套协议/引用解析器（`/v1/responses`、`/v1/messages`、Kimi 2 轮循环、Zhipu 工具互斥、DashScope 私有字段、Gemini `searchEntryPoint` HTML ToS） | **极佳**：无需改动聊天协议，仍走统一 `POST /chat/completions`，仅向 prompt 注入有界、净化的 `external_evidence` 并在 `EvidenceRef.sourceUrl` 填来源 | **中等**：聊天协议不变，但需新建独立搜索 HTTP 客户端 + 独立凭据隔离仓 + 厂商适配器 |
| **能否推广到全部 `OPENAI_COMPATIBLE`** | **绝对不能**（协议、计费、引用格式与存续周期完全碎片化） | **完全可推广**（检索与模型解耦） | 依赖第 2 个 Key，非零配置通用 |
| **新增正式 Java 运行时依赖** | 0（纯 JDK 21 `HttpClient` + Gson，但适配器代码面庞大且易因上游退役失效） | **0（纯 JDK 21 `HttpClient` + Gson，已由 `output/probe/` 验证）** | 0（纯 JDK 21 `HttpClient` + Gson） |
| **隐私与隐藏信息隔离（模块 5 / J3）** | **高风险（M-07）**：远端模型见完整 `player_message` 与坐标，自行构造搜索词发往搜索子处理商；`:online`/`*-search-preview` 会让连接测试 `"ping"` 也触发搜索计费 | **最强（端到端可控）**：本地白名单先生成 `<=120` 字公开词；Layer-2 泄露门禁失败关闭；抓取前 `SpoilerGuardIndex` 过滤且 `redacted_spoiler_ids` 仅留审计、不入 LLM | **强（查询可控）**：本地白名单构造查询词 + 本地净化，但多一家第三方搜索商数据接收方 |
| **本地游戏事实权威性 (`LOCAL_RUNTIME_WINS`)** | **弱**：远端模型在生成中直接混合搜索结果与配方，较难截断过期原版配方覆盖 KubeJS 魔改 | **强**：Java 层按字段检出冲突并剥离矛盾外网配方，确保本地 `SUPPORTED` 配方（无论 `VERIFIED_CURRENT` 还是 `INCOMPLETE`）绝对优先 | **强**：同路线 B，由客户端净化、比对版本与裁决冲突后再送 LLM |
| **单问搜索附加成本与缓存收益** | 高且不可客户端缓存：OpenAI GA `$0.0132`/次、OpenRouter Exa `$0.007+`/次、Anthropic `$0.01+`/次、Gemini 3+ 超额 `$0.014`/次（仅 DeepSeek 服务端 `$0` 附加费但 token 膨胀） | **搜索附加费 `$0.0000`**；仅增加 `~600` 摘录输入 token（`gpt-4.1-mini` 约 **`$0.00024`**，`deepseek-flash` 约 **`$0.00009–$0.00018`**）；本地缓存命中为 **`$0.0000` 网络与抓取** | `$0.00075`（DeepSeek）至 `$0.008`（Tavily PAYG）每次搜索 + 单独模型 token；结果可客户端缓存 |
| **对小众/冷门/非标文档模组的覆盖率** | 高（全网搜索索引） | **中-高（依赖 Modrinth/GitHub/官方 Wiki 覆盖；无官方文档的小众模组会诚实降级为本地事实或手工参考链接）** | 高（支持全网或 `site:` 限定检索，适合补齐路线 B 盲区） |
| **合规与反爬风险** | 由模型供应商承担上游抓取合规；但 Gemini 强制渲染 `searchEntryPoint` HTML/CSS 小部件与 MC 文本 GUI 冲突 | 可控且透明：Modrinth 仅本地 `METADATA` 避开 AI 训练条款（Q3）；`mcmod.cn` 仅手动链接；`fandom.com` 永久黑名单；遇到 `minecraft.wiki` Cloudflare 403/429 严格不绕过、直接降级 | 依赖各搜索 API 自身 ToS；Serper 属第三方 SERP 抓取封装且 `$50` 半年包门槛高 |

### 2.1 选定的默认路线与分层降级链路

Aria J5 采用 **「本地优先 → 路线 B 默认（一键开启）→ 全链路无损降级 → 可选路线 C 远期补盲」** 策略，严禁默认启用路线 A：

```text
[层 0] 被动游戏事件 / 非主动请求 (捡物、开箱、闲置、收信、读档、好感变化等)
       └─► SKIP_NON_EXPLICIT_EVENT（0 搜索、0 抓取、0 模型调用，$0.0000）

[层 1] 玩家主动提问 → 本地 J3 证据已充分 (如 CRAFTING_RECIPE 有 SUPPORTED 本地配方 / 背包计数 / 权限边界)
       └─► SKIP_LOCAL_SUFFICIENT（0 搜索、0 抓取；仅走标准本地证据问答）

[层 2] 本地证据不足 (P1–P4 命中，如 FE 供能/化学灌注/侧面配置等 UNSUPPORTED 机制)
       ├─ 开关关闭 (默认 web_search_enabled=false) ──► DEGRADE_DISABLED（0 外网请求，提示可在设置开启）
       ├─ 本地版本感知缓存命中 (HIT)              ──► FETCH_CACHE_HIT（0 外网请求，$0.0000 抓取）
       └─ 路线 B 纯 Java 权威资料直读              ──► FETCH_NETWORK（Tier-1 静态 + Tier-2 交叉验证官方维基；
                                                       Modrinth 仅本地 METADATA；零额外 Key；$0 搜索费）
              │
              ├─ 断网 / 超时 / DNS 失败 / Cloudflare 403 / SSRF 拦截 ──► DEGRADE_OFFLINE
              ├─ HTTP 429 限流（retryCount=0 + Retry-After 冷却）    ──► DEGRADE_RATE_LIMITED
              ├─ 单问/会话配额耗尽                                    ──► DEGRADE_BUDGET_EXHAUSTED
              └─ Layer-2 隐私门禁触发（0 字节发出）                   ──► DEGRADE_DISABLED (privacy_gate_aborted)
                     │
                     ▼
[层 3] 无损回退：仅使用当前整合包本地 J3 权威事实 + 清晰简体中文降级提示（不臆测未知机制；必要时附不抓取的手动查阅参考提示如 MC 百科）

[远期可选扩展（非 J5 首版默认）]
       └─ 仅在路线 B 找不到官方模组文档且用户主动开启扩展时，按需接入路线 C（优先 DeepSeek 预设同 Key `/v1/tools/{search,fetch}`，或用户自填 BYO Key 的 Brave/Tavily），保留完整客户端白名单与防剧透链路。
```

---

## 3. 可调整的单问预算建议与费用公式

### 3.1 统一单问费用公式 (`DOCUMENTED_FORMULA`)

对于一次**玩家主动触发**的外部检索问答，单问总成本由**直接检索/抓取附加费**、**基础对话 Token 费**与**外部摘录增量输入 Token 费**三部分组成（被动游戏事件与 `SKIP_LOCAL_SUFFICIENT` 轮次的检索增量为严格 `$0.0000`）：

$$\text{TurnCost}_{\text{USD}} = \underbrace{\big(N_{\text{search}} \cdot C_{\text{search}} + N_{\text{fetch}} \cdot C_{\text{fetch}}\big)}_{\text{直接搜索/抓取附加费（路线 B = \$0）}} + \underbrace{\frac{T_{\text{in,base}} \cdot (1 - r_{\text{cache}}) + T_{\text{in,web}}}{10^6} \cdot P_{\text{in}} + \frac{T_{\text{in,base}} \cdot r_{\text{cache}}}{10^6} \cdot P_{\text{in,cached}} + \frac{T_{\text{out}}}{10^6} \cdot P_{\text{out}}}_{\text{云端模型 Token 成本（未报告时标记 provider\_reported=false，绝不伪造）}}$$

变量定义：
- $N_{\text{search}} \in [0, B_{\text{search}}]$：本问实际成功计费的搜索 API 调用次数（缓存命中或路线 B 直读为 `0`）。
- $N_{\text{fetch}} \in [0, B_{\text{fetch}}]$：本问实际执行的网页/文档抓取次数（路线 B 公共源 $C_{\text{fetch}} = \$0$；DeepSeek `/v1/tools/fetch` 为 `$0.00075`）。
- $T_{\text{in,base}}$：基础系统提示 + 有界 J3 本地 `knowledge_evidence` 输入 Token（`S-PILOT` 基准假设 `2,500` tokens）；$r_{\text{cache}} \in [0,1]$ 为模型端 Prompt Cache 命中率。
- $T_{\text{in,web}}$：净化后外部摘录新增输入 Token（路线 B 按 Ruling Q6 上限 `1,600` 字符估算 **`~600` tokens**；OpenAI GA `web_search` 在 `gpt-4.1-mini` 上为厂商固定 **`8,000` tokens/次**）。
- $T_{\text{out}}$：模型输出 Token（`S-PILOT` 基准假设 `300` tokens；受 `CloudProviderConfig.maxOutputTokens` 默认 `512` 限制）。
- **重要计费纪律**：`OpenAiCompatibleCloudProvider` 强制 **`retryCount = 0`**，绝不因 `429`/`5xx`/超时静默重试导致重复扣费；推理 Token（`reasoning_tokens`）已计入 `completion_tokens` 绝不重复叠加；未在目录核验价格的自定义兼容端点必须标为 `estimated_cost_usd = null`（fail-closed，不瞎猜价格）。

### 3.2 典型配置单问成本对照（基准：`T_in,base = 2,500`、`T_out = 300`、`r_cache = 0`，`2026-12-16` 公开价目表）

| 方案组合 | 额外 Key? | 单次检索附加费 (`N=1`) | 外部内容输入 Token 增量 | 单问估算总费用（首次未缓存） | 缓存命中复问增量 | 对比结论 |
|---|---|---:|---:|---:|---:|---|
| **路线 B（推荐）+ 本地 Ollama / LM Studio** | 否（0 云 Key） | **`$0.00000`** | `$0.00000` | **`$0.00000`** | **`$0.00000`** | 零云端费用，离线隐私最佳 |
| **路线 B（推荐）+ `deepseek-flash`** *(闲时 / 忙时)* | 否（1 Key） | **`$0.00000`** | `$0.00009` / `$0.00018` | **`$0.00065`** / **`$0.00129`** | **`$0.00000`** 抓取 | 付费云端中最低成本 |
| **路线 B（推荐）+ `openai` (`gpt-4.1-mini`)** | 否（1 Key） | **`$0.00000`** | **`$0.00024`** | **`$0.00172`** | **`$0.00000`** 抓取 | 较 OpenAI 原生 GA 搜索增量低 **55×** |
| **路线 B（推荐）+ `openai` (`gpt-6-luna`)** | 否（1 Key） | **`$0.00000`** | `$0.00006` | **`$0.00046`** | **`$0.00000`** 抓取 | 极低单问成本（`<=272K` 标准档） |
| 路线 C（DeepSeek 同 Key `/v1/tools/{search,fetch}`）+ `deepseek-flash` | 否（仅 DeepSeek） | `$0.00150` (`1`搜+`1`抓) | `$0.00009` / `$0.00018` | `$0.00215` / `$0.00279` | **`$0.00000`** 抓取 | 最便宜的客户端可控全网补盲方案 |
| 路线 C（Brave `$5/1K` / Tavily `$8/1K` 免费额度外）+ `gpt-4.1-mini` | **是（第 2 Key）** | `$0.00500`–`$0.00800` | `$0.00024` | `$0.00672`–`$0.00972` | **`$0.00000`** 抓取 | 免费额度内可试，超额与多 Key 门槛高 |
| 路线 A — OpenAI GA `web_search` (`gpt-4.1-mini`, `/v1/responses`) | 否（仅 OpenAI） | `$0.01000` | `$0.00320` *(固定 8K tok)* | **`$0.01468`** *(若代理循环 $N$ 次则叠加 `$0.0132 \times N$)* | 不可客户端缓存 (`$0.0132`/次) | 单问约路线 B 的 **8.5× 总价 / 55× 检索增量** |
| 路线 A — OpenAI `web_search_preview` *(非推理)* | 否（仅 OpenAI） | `$0.02500` | `$0.00000` *(搜索 tok 免费)* | **`$0.02648`** | 不可客户端缓存 (`$0.0250`/次) | 退役过渡档，切勿与 GA 8K 费混算（M-01） |
| 路线 A — OpenRouter `openrouter:web_search` (Exa `auto`) | 否（仅 OR） | `$0.00700` *(深度 `$0.012–$0.015`)* | 供应商可控 (`~2K–4K` tok) | `$0.007+` + 模型 token *(含 `:free` 模型也收搜索费!)* | 不可客户端缓存 | `:online` 后缀会让 `"ping"` 也扣搜索费 |
| 路线 A — DeepSeek `deepseek_web_search` (`deepseek-flash`) | 否（仅 DS） | `$0.00000` *(2026-11-18 起)* | 约 `$0.00045–$0.00180` *(估算，`UNKNOWN`)* | 仅 token（思考模式会显著放大） | 不可客户端缓存 | 远端读取原始 prompt，存在 M-07 隐私风险 |

### 3.3 可调整预算档位建议（配置全部非密化持久化于 `CloudConfigManager`）

| 预算参数 | 保守省钱档 | **推荐默认档（Standard）** | 深度排查档（上限受硬顶保护） | 不可突破硬上限（Hard Ceiling） |
|---|---:|---:|---:|---:|
| `web_search_enabled` | `false` | **`false`（设置内一键开启）** | `true` | 用户手动控制，绝不自动开启 |
| `max_search_calls_per_turn` | `1` | **`1`** | `2` | **`2`** |
| `max_fetches_per_turn` | `1` | **`2`** *(1 元数据 + 1 维基)* | `3` | **`3`** |
| `max_search_calls_per_session` | `10` | **`20`** | `50` | **`100`** |
| `max_session_search_spend_usd` *(仅路线 A/C)* | `$0.05` | **`$0.10`** *(路线 B 为 `$0.00`)* | `$0.50` | **`$1.00`** |
| 检索阶段超时上限 | `5,000 ms` | **`min(9,000 ms, 35% × timeoutMs)`** | `10,000 ms` | `<= 10,000 ms`（留足 `>=65%` 给 LLM） |
| 单页响应体字节上限 | `131,072 B` | **`262,144 B` (`256 KiB`)** | `262,144 B` | **`262,144 B`**（`Content-Length` 预检 + 流式截断） |
| 净化摘录字符上限 | `1,000` | **`1,600`** | `2,400` | **`2,400`**（总外部证据 `<= 6,144 B`，优先保本地 J3） |
| 本地非存档缓存配额 | `128 条 / 5 MiB` | **`256 条 / 10 MiB` (LRU)** | `256 条 / 10 MiB` | `<= 16 MiB`；TTL: 元数据/维基 `72h`、GitHub 分支 `24h`、搜索片段 `6h` |

---

## 4. 关键安全、隐私与数据治理冻结规则（来自 Gate 1–2 交叉审计）

1. **P0 仓库基线修复前置项（本轮不改 `aria/`，写入 J5 首个任务卡）**：
   - `CloudProviderPreset.DEEPSEEK` 默认值仍为已于 `2026-07-24` 退役的 `deepseek-chat`，必须更新为 `deepseek-flash`。
   - `OpenAiCompatibleCloudProvider.testConnectionAsync` 必须加入 `ConnectionTestGuard`（Ruling Q6）：绝不附带搜索工具，且拦截包含 `:online` 或 `*-search-preview` 的 `modelId`，防止用户点击「测试连接」产生隐蔽搜索计费或泄露原始测试消息。
2. **隐私与防剧透闭环（Ruling Q1 + M-05）**：
   - 严禁基于黑名单正则清洗原始 `player_message` 充当搜索词；必须使用**白名单结构化合成器**（仅允许已注册 `mod_id`、`mc_version`、`loader`、物品注册 path 与受控机制词表，`<= 120` 字符）+ **Layer-2 失败关闭泄露门禁**（检测原始/小写/NFKC/URL 编码的存档 ID、会话 ID、玩家名/UUID、X/Y/Z 坐标、维度、种子、API Key、完整背包、私聊、隐藏任务与未开战利品箱；一旦命中 0 字节发出，安全回退本地 J3）。
   - 因 `30363f3` 的 `ProgressionEntry` 构造器已防御性清空 `HIDDEN`/`UNKNOWN` 标题与奖励，J5 必须在红字隐藏前在本地 JVM 内存构建 **`SpoilerGuardIndex`** 对抓取正文脱敏为 `[SPOILER_REDACTED]`；且 **`redacted_spoiler_ids[]` 仅限离线审计/本地日志，序列化到 LLM prompt 前必须彻底剥离**（防元泄露）。
3. **两级白名单、SSRF 与零凭据隔离（Ruling Q2 + M-04）**：
   - 生产环境外部资料客户端 `PublicDocHttpClient` 构造器**不接收 `CredentialStorePort`**，禁止发送 `Authorization`/`X-Api-Key`/`Cookie`，强制 `HTTPS:443`、`HttpClient.Redirect.NEVER`（MediaWiki 通过 `redirects=1` 在服务端 JSON 内完成重定向）、禁止所有直接/八进制/十六进制/缩写 IP 字面量，并执行预检 DNS 全量 IP 过滤（拦截回环、RFC1918、链路本地 `169.254.0.0/16` & `fe80::/10`、**CGNAT `100.64.0.0/10`**、**IPv6 ULA `fc00::/7`** 及解包 **IPv4 映射 IPv6 `::ffff:0:0/96`**）。
   - 诚实记录 JDK 21 `java.net.http.HttpClient` 无内置 per-client DNS pinning 的 TOCTOU 边界，依靠「两级受控白名单 + `Redirect.NEVER` + 严格 HTTPS:443 CA 证书主机名校验 + 预检 DNS 全 IP 拒绝」多层兜底。
4. **本地事实优先与版本诚实性（Ruling Q4 + M-02 + M-06）**：
   - 冲突判定必须同时覆盖 `freshness_status == VERIFIED_CURRENT` **与 `INCOMPLETE`**（因 `DefaultTurnEvidenceProvider.java:1163` 在存在 `unsupportedMechanicsNotes` 时会将整包标为 `INCOMPLETE`），只要存在本地 `SUPPORTED` 配方（尤其是 `datapackModifiedOrAdded=true`），外网原版配方冲突一律 `LOCAL_RUNTIME_WINS`。
   - 外部页面缺少明确 MC/加载器/模组版本标记时，严格标为 `match_level = "UNKNOWN"`（绝不静默升格为 `EXACT`，也不误判为 `MISMATCH`）。
   - 跨语言检索默认抓取英文官方模组文档，通过本地 J3 `ItemIdentity` 术语锚定表（如 `冶金灌注机`、`安山合金`、`红石粉`、`Infused Alloy`、`侧面配置（Side Config）`、`紫色灌注/额外槽`）输出准确简体中文回答。

---

## 5. 待实机/实网核验的 `UNKNOWN` 边界清单

以下项目无法在本轮离线研究与零付费验证中证明，必须留待 J5 工程实网冒烟测试逐一确认（绝不将模拟测试当作实机通过）：
1. **外部公共源实网连通性**：JDK 21 `HttpClient` 访问 `minecraft.wiki/api.php`、`zh.minecraft.wiki/api.php` 时是否触发 Weird Gloop Cloudflare 质询；`wiki.aidancbrady.com` 的实际 MediaWiki 路径（`/w/api.php` vs `/api.php`）、文稿协议与限流阈值；Modrinth/GitHub/Create/AE2 实网 `ETag`/`304`/`429` 响应头细节。
2. **供应商账号级与边缘计费细节**：各家账号 Tier 的真实 RPM/TPM；客户端超时取消后服务端已发起搜索是否免计费；DashScope `agent`/`agent_max`、Zhipu `api.z.ai` USD、Moonshot 国际版与 Volcengine Ark 控制台细分费率；DeepSeek/xAI/DashScope/Moonshot 具体原始引用 JSON 字段路径。
3. **真实游戏客户端与整合包验证**：Minecraft `1.21.1` NeoForge `21.1.268` 客户端内中文输入法、设置界面开关交互、真实重型整合包内 20+ 模组的 Modrinth 哈希命中率与多模组并发超时表现。
