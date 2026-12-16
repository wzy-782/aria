# Aria F-Search (`J5` 互联网攻略检索可行性研究) — 审稿、复验与未验证项记录 (`REVIEW.md`)

- **审查日期**: `2026-12-16`
- **协调者 / 复验人**: `coordinator`
- **独立检查人**: `reviewer`（只读审查全部输入、基线代码与交付物；审查底稿归档于 `scratch/reviewer/{pilot-review.md,final-review.md}`）
- **最终结论**: **PASS（0 `BLOCKER`、0 `MAJOR`、Gate 1 全部 7 项 `MAJOR` + 6 项 `MINOR` 已关闭、Gate 3 全部 5 项 `MINOR` 已关闭/说明并完成协调者最终独立复验）**

---

## 1. 审查范围与基线核验

1. **原始只读输入**：
   - `/home/wangziyi_google_com/F-Search/input/Aria-Module-05-Narrative.md`（`v0.1 2026-12-15`，核实目录 `dr-xr-xr-x`、文件 `-r--r--r--` 全程只读未改动）
   - `/home/wangziyi_google_com/F-Search/scratch/FROZEN_BASELINE.md`（`v1.1`）与 `/home/wangziyi_google_com/F-Search/scratch/pilot_sample_case.json`（`S-PILOT-MEK-INFUSER`）
   - 独立只读仓库克隆 `/home/wangziyi_google_com/F-Search/scratch/repo/`，核实 `HEAD = 30363f3fce92d64a106391eed2f660282293e095` 且工作树干净（全程未修改会话 A 的 `/home/wangziyi_google_com/aria/` 或任何共享 `STATUS.md`、构建文件与正式资产）。
   - 核验代码与契约文件：`AGENTS.md`、`docs/j2_contract.md`、`docs/j3_contract.md`、`docs/java_migration_plan.md`、`docs/integrations.md`、`docs/openai_models.md`、`CloudProviderPreset.java`、`CloudProviderConfig.java`、`CloudConfigManager.java`、`SessionCredentialStore.java`、`OpenAiCompatibleCloudProvider.java`、`AriaProtocolModels.java`、`KnowledgeEvidenceBundle.java`、`DefaultInformationVisibilityPolicy.java`、`DefaultTurnEvidenceProvider.java`、`backend/aria/tools/external_docs.py`。
2. **审查交付物清单（全部位于 `/home/wangziyi_google_com/F-Search/output/`）**：
   - 主编根目录交付物：`recommendation.md`、`provider-matrix.csv`、`evidence.json`、`j5-task-card.md`
   - `providers/`：`provider-audit.md`、`provider-rows.csv`、`pilot-sample.md`、`pilot-rows.csv`
   - `sources/`：`source-audit.md`、`matching-rules.md`、`pilot-sample.md`
   - `privacy/`：`search-flow-and-privacy.md`、`network-and-degradation-policy.md`、`pilot-sample.md`
   - `probe/`：`probe-report.md`、`probe-results.json`、`pilot-report.md`（已标注 Gate 1 历史快照）、`run_probe.sh` 及 11 个纯 JDK 21 源码文件 `src/com/aria/fsearch/probe/*.java`

---

## 2. 两阶段交叉检查与问题闭环记录

### 2.1 Gate 1 完整小样交叉检查（`CONDITIONAL PASS` -> 全量修复关闭）

独立检查人 `reviewer` 针对 4 组完整小样共提出 **7 项 `MAJOR`**、**6 项 `MINOR`** 及 **6 项跨组裁决（`Q1`–`Q6`）**，均已冻结至 `FROZEN_BASELINE.md` §4 并在 Phase 2 全部闭环验证：

| 编号 | 级别 | 责任角色 | 发现的问题（Gate 1 原始缺陷/失败） | 修正措施与复验证据 | 状态 |
|---|---|---|---|---|---|
| **M-01** | `MAJOR` | `providers` | OpenAI `gpt-4.1-mini` 检索计费误将预览版费率 (`$25/1K`，搜索 token 免费) 与 GA 固定 `8K` token 费 (`$0.0032`) 合并成 `~$0.0282/call`（高估 GA 成本 >2 倍） | 拆分为 GA `web_search` (`$10/1K` + 8K 固定 token = `$0.0132/call`) 与 `web_search_preview` (`$25/1K`，搜索 token 免费 = `$0.0250/call`)；全目录扫描 `$0.0282` 为 `0` 处 | **已关闭** |
| **M-02** | `MAJOR` | `qa` | `FactConflictResolver` 在真实 J3 `INCOMPLETE` 状态下提前退出导致 `LOCAL_RUNTIME_WINS` 失效；且将 `"UNKNOWN"` 误判为 `MISMATCH`、将空白加载器/版本误升格为 `EXACT` | 修复冲突判定覆盖 `VERIFIED_CURRENT` 与 `INCOMPLETE` 下的本地 `SUPPORTED` 配方（`S04` 通过）；统一归一化空白/`"UNKNOWN"` 为 `UNKNOWN`（`S03` 通过） | **已关闭** |
| **M-03** | `MAJOR` | `qa` | `UntrustedContentSanitizer` 在删标签后才解码 HTML 实体且不再二次清洗（`&lt;script&gt;` 逃逸），缺少数字实体 `&#x202E;`、`<svg>`、`\u061C`、`§.`、`secret_exfiltration` 与回显密钥脱敏 | 实现双轮实体解码+标签剥离及全部 11 类规范 `neutralized_patterns`（`S05` 32/32 断言全过） | **已关闭** |
| **M-04** | `MAJOR` | `qa` | `UrlSecurityPolicy` 缺少可注入离线 mock 的 `DnsResolver`，且 Java `isSiteLocalAddress()` 漏掉 CGNAT (`100.64.0.0/10`)、IPv6 ULA (`fc00::/7`) 及八进制/缩写 IP (`0177.0.0.1`、`127.1`) | 新增可注入 `DnsResolver` 与字节级 CIDR/映射 IPv6 掩码检查（`S05` 验证拦截 12 类 SSRF 目标） | **已关闭** |
| **M-05** | `MAJOR` | `qa` + `privacy` | PoC Gate 2 忽略 `query_kind` 导致 `CRAFTING_RECIPE` 误触发外网；Layer-2 泄露审计遗漏 Y 坐标/背包/私聊/URL 编码且抛异常而非失败关闭 | 实现意图感知排除项 `E1`–`E4`（`S04` 负例确认 `CRAFTING_RECIPE` -> `SKIP_LOCAL_SUFFICIENT`、`0` 抓取）；扩展 Layer-2 审计并改为安全失败关闭 | **已关闭** |
| **M-06** | `MAJOR` | `privacy` + `qa` + `sources` | `S-PILOT` 冶金灌注机槽位颜色与合金命名跨组冲突（`sources` 核实官方维基为 **紫色**灌注槽 + v10 `Infused Alloy`，`privacy`/`qa` 误写黄色槽 + v9 `Enriched Alloy`） | 全部文档、JSON 示例与离线 PoC 统一对齐为**紫色**灌注/额外槽 + Mekanism v10 `Infused Alloy` | **已关闭** |
| **M-07** | `MAJOR` | `privacy` + `providers` | 缺少路线 A 远端服务端搜索导致 `player_message` 原始文本绕过客户端白名单的风险分析，及 `testConnectionAsync` `:online`/`*-search-preview` 防计费门禁 | `search-flow-and-privacy.md` §1、`network-and-degradation-policy.md` §4.2、`recommendation.md` 与 `S08` `ConnectionTestGuard` 全面补齐 | **已关闭** |
| **m-01**–**m-06** | `MINOR` | `qa` / `providers` / `coordinator` | `run_probe.sh` 先 `mkdir` 后校验目录边界；`buildSafeDialogueZh` 硬编码文案；`resolution`/`SKIP_NON_EXPLICIT_EVENT` 与安全常量跨组未冻结；CSV `pricing_status` 枚举不闭合；缺 `Content-Length` 预检 | 全部修复：`run_probe.sh` 负向测试返回 `exit=2` 且不建目录；安全常量/枚举/11 模式名全组统一；`Content-Length: 300000` 预检 `0` 字节拦截（`S05`） | **已关闭** |

### 2.2 Gate 3 终审与协调者最终复验（`PASS` -> 5 项 `MINOR` 全部闭环）

独立检查人 `reviewer` 在 Gate 3 终审中确认 **0 `BLOCKER`、0 `MAJOR`**，提出 5 项 `MINOR` 打磨建议（`F-01`–`F-05`），协调者与作者立即完成修复并重新全量复验：

| 编号 | 级别 | 责任角色 | Gate 3 发现 | 修正与复验结果 | 状态 |
|---|---|---|---|---|---|
| **F-01** | `MINOR` | `qa` | `output/probe/pilot-report.md` 仍保留 Gate 1 旧数（10 文件/4 场景），与最新 `run_probe.sh` 默认 9 场景不一致 | 顶部加入 `Superseded Gate 1 Interim Snapshot` 声明并指向 `probe-report.md` | **已关闭** |
| **F-02** | `MINOR` | `coordinator` | `output/evidence.json` 使用 `"world_coordinates"` 而 `pilot_sample_case.json`/`privacy`/`probe` 使用 `"coords"` | 统一改为 `"coords"`，与 11 类规范字段 100% 一致 | **已关闭** |
| **F-03** | `MINOR` | `qa` | `UrlSecurityPolicy` 缺少 `"api.github.com"` 白名单与 `"mcmod.cn"` 黑名单；内存 `LocalSearchCache` 缓存原始 HTML 而非净化后文本 | 补齐 `api.github.com` 与 `mcmod.cn` 并在 `S05` 增加断言；`LocalSearchCache` 改为仅存净化后文本、读取时动态执行 `SpoilerGuardIndex`（`S01` 增加断言，总断言升至 `122/122`） | **已关闭** |
| **F-04** | `MINOR` | `privacy` | `network-and-degradation-policy.md` 对 `mcmod.cn` 留有待定措辞，且 Modrinth TTL 写 `24h`（与 `recommendation.md` `72h` 略有偏差） | 更新为 `mcmod.cn` 永久禁止自动抓取（仅手动链接 + 黑名单），并对齐 Modrinth TTL 为 `72h` | **已关闭** |
| **F-05** | `MINOR` | `qa` | 多子轮次场景（`S05`/`S07`/`S08`）JSON 中总计数器为多子轮汇总，单个嵌套 `evidence_envelope` 为代表轮次 | 已在 `probe-report.md` §5.1 显式说明汇总口径，便于审计核对 | **已说明关闭** |

---

## 3. 实际执行的验证命令与实测证据

### 3.1 协调者最终独立复验（`2026-12-16`，OpenJDK `21.0.13.1`，零外网/零付费）
1. **纯 JDK 21 离线 9 场景全量复跑（隔离构建目录 `scratch/coordinator_reverify`）**：
   ```bash
   /home/wangziyi_google_com/F-Search/output/probe/run_probe.sh \
     --build-dir /home/wangziyi_google_com/F-Search/scratch/coordinator_reverify \
     --java-home /home/wangziyi_google_com/aria/.tools/jdk-21 \
     --json-out /home/wangziyi_google_com/F-Search/scratch/coordinator_reverify/reverify-results.json
   ```
   - **实测结果**：`exit 0`；`javac --release 21 -encoding UTF-8 -Xlint:all -Werror` 编译 11 个 `.java` 文件 `0` 警告 `0` 错误；**`OVERALL: PASS (9/9 scenarios passed, 122/122 checks passed)`**。
   - **回环实测计数 (`OBSERVED_LOCAL_LOOPBACK`)**：与 `output/probe/probe-results.json` 逐字段 100% 一致：`search_calls=0`、`page_fetches=15`、`model_calls=0`、`cache_hits=1`、`stub_server_http_hits=14`、`redirects_blocked=1`、`ssrf_targets_blocked=12`、`auth_headers_observed_on_stub=0`、`secret_tokens_observed_on_stub=0`、`total_response_bytes_read=4,595`；**实际云端花费 `$0.0000 USD`**（`SIMULATED_OFFLINE` 占位模拟仅 `$0.0000` 搜索 / `$0.0020` 模型）。
2. **`run_probe.sh` 目录防污染负向门禁复验（`m-01`）**：
   ```bash
   /home/wangziyi_google_com/F-Search/output/probe/run_probe.sh \
     --build-dir /home/wangziyi_google_com/F-Search/output/probe/coord_neg_test \
     --java-home /home/wangziyi_google_com/aria/.tools/jdk-21
   test ! -e /home/wangziyi_google_com/F-Search/output/probe/coord_neg_test
   ```
   - **实测结果**：`exit 2`（拒绝写入 `output/probe/`），确认未创建任何目录。
3. **程序化 CSV / JSON Schema / 费用算术 / 交付物卫生全检（Python 3）**：
   - `output/provider-matrix.csv` 与 `output/providers/provider-rows.csv` 字节完全一致：19 行 × 17 列，0 空单元格，`pricing_status` 严格属于 `DOCUMENTED | PARTIAL_UNKNOWN | UNKNOWN`，0 处 `$0.0282`。
   - `output/evidence.json` 通过全部 §3.2 / §4 契约断言（`public_query_text` 91 字符 `<= 120`；4/4 必含词、0 敏感词；`coords` 对齐；`verified=false`、`untrusted=true`、`LOCAL_RUNTIME_WINS`）。
   - `output/` 卫生扫描：**0** 个 `.class`/`.jar`/`.zip`/`.png`/`.ogg`/`.mca`/`.dat`/`.git`/缓存/游戏资产/世界存档/私有仓库副本；**0** 个真实 API Key（仅保留 `pilot_sample_case.json` 合成测试串 `sk-test-SECRET123456` 与文档示例占位符）。
4. **独立官方文档抽查（`reviewer` 只读 `search_web`，`2026-12-16`）**：
   - 独立复核 15 项高影响外部事实（未提交任何私有源码或玩家数据）：DeepSeek `deepseek-chat` `2026-07-24` 退役及 `2026-11-18` `$0` 服务端工具费 + `$0.75/1K` 独立 Search/Fetch API、OpenAI GA `$10/1K + 8K tok` vs Preview `$25/1K`、OpenRouter Exa 费率、Google Gemini `$14/1K` + `searchEntryPoint`、Perplexity `2026-09-27` Sonar 退役、Groq Compound `2026-09-21` 下线、CurseForge `x-api-key` + `ModLoaderType=6`、Modrinth AI/ML ToS、Minecraft Wiki `CC BY-NC-SA 3.0`、Create `CC BY-NC-SA 4.0`、AE2 `1.21.1` GuideME 路径、Brave/Tavily 费率、Mekanism v10 `Infused Alloy` 均获证实。

---

## 4. 失败项与明确未验证项（诚实边界）

### 4.1 失败项
- **本轮离线验证与审稿最终状态：0 失败项**（全部 122 项自动化断言、CSV/Schema 校验与卫生扫描均 100% 通过；Gate 1 与 Gate 3 发现的问题均已修复并复验闭环）。

### 4.2 明确未验证项（严禁将静态审查、离线回环或模拟测试当作实机通过）
1. **Minecraft `1.21.1` / NeoForge `21.1.268` 实机运行未验证**：本轮为独立离线研究与 PoC，未修改主仓 `aria/`，未在真实 Minecraft 客户端/服务端与重型整合包中运行、未验证 Windows 图形界面与中文输入法。
2. **外部公开站点实网行为未探活**：未向 `api.modrinth.com`、`minecraft.wiki/api.php`、`zh.minecraft.wiki/api.php`、`wiki.aidancbrady.com`、`wiki.createmod.net`、`guide.appliedenergistics.org` 或 `www.mcmod.cn` 发送真实 Java HTTP 请求；其中 JDK 21 `HttpClient` 是否触发 Weird Gloop Cloudflare 质询、`wiki.aidancbrady.com` 的确切 API 路径/文稿许可/限流及各站实时 `ETag`/`304`/`429` 响应头仍属 **`UNKNOWN`**，需留待 `J5-01` 实网单次礼貌探活。
3. **付费云端模型与搜索 API 实测未执行**：本轮严格 `0` 付费调用；各供应商账号级 RPM/TPM、客户端中途超时取消时的远端计费规则、`PARTIAL_UNKNOWN` 子档费率（DashScope `agent`/`agent_max`、Zhipu 国际版、Moonshot 国际版、火山方舟控制台细分档、Ollama Cloud 免费配额）及 DeepSeek/xAI/DashScope/Moonshot 原始引用 JSON 字段路径仍需在获得授权的实网冒烟中核对。
4. **JDK 21 DNS Rebinding 极短 TOCTOU 窗口**：纯标准库 `java.net.http.HttpClient` 无内置 socket IP pinning 钩子，离线 PoC 通过可注入 `DnsResolver` 验证了全量 CIDR 拦截逻辑，生产安全依赖「两级受控白名单 + `Redirect.NEVER` + 严格 HTTPS:443 CA 证书主机名校验 + 预检 DNS 全 IP 拒绝」多层防线。
