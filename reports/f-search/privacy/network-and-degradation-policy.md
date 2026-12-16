# Aria F-Search (J5) — Network Security, Credential Isolation & Degradation Policy

- **Author Role**: `privacy` (Privacy, Trigger & Security Architect)
- **Phase**: Phase 2 — Full Specification (incorporating Gate 1 rulings `Q1`–`Q6` & fixes `M-04`, `M-07`, `m-04`, `m-06`)
- **Repository Baseline**: `wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095` (`OpenAiCompatibleCloudProvider.java`, `CloudProviderConfig.java`, `CloudConfigManager.java`, `SessionCredentialStore.java`, `SecretRedactor.java`, `docs/j2_contract.md`, `backend/aria/tools/external_docs.py`)
- **Binding Inputs**: `scratch/FROZEN_BASELINE.md` (`v1.1`, `2026-12-16`), `input/Aria-Module-05-Narrative.md` (`v0.1`, `2026-12-15`)
- **Companion Document**: `output/privacy/search-flow-and-privacy.md` (trigger state machine, allowlist query builder, untrusted evidence sanitizer, `SpoilerGuardIndex`)
- **Evidence Labels Used**:
  - **Observed (`30363f3`)**: Verified directly in `scratch/repo/` source files.
  - **Documented (`FROZEN_BASELINE` / Gate 1)**: Frozen rulings `Q1`–`Q6`.
  - **Proposed J5 Contract**: Target pure-Java 21 security, transport, and degradation specification.

---

## 1. Two-Tier Domain Allowlist & URL Validation Policy (`Q2` + `Q3`)

### 1.1 Contrast Between LLM Endpoint Validation (`30363f3`) and J5 External Web Fetch

**Observed (`CloudProviderConfig.java` L54–L189)**:
- For the player's **chosen LLM endpoint**, `CloudProviderConfig.validateForLiveCall()` allows `https://` for remote hosts and explicitly permits `http://` on syntactically validated loopback literals (`localhost`, strict decimal `127.0.0.0/8`, strict `::1` via non-blocking `isLoopbackHost`), so players can self-host Ollama / LM Studio / local mocks without DNS blocking on the UI thread.

**Proposed J5 Contract (Stricter Policy for Third-Party External Web Fetches)**:
- J5 external web fetch retrieves **untrusted public documentation/metadata** and MUST enforce a strictly narrower transport policy:
  1. **Scheme**: `https://` **ONLY** in production (`http://`, `file://`, `jar://`, `ftp://`, `data://`, `gopher://`, `mailto://`, `javascript:` unconditionally rejected).
  2. **Port**: Default HTTPS port `443` **ONLY** (explicit `port == -1 || port == 443`; all non-443 ports rejected).
  3. **URL Hygiene**: Zero embedded `user:pass@` userinfo, zero whitespace/control/bidi characters, `url.length() <= 512`, zero URL fragments (`#...`).
  4. **Zero Direct IP Literals**: Reject ALL literal IP hostnames—including dotted-decimal IPv4 (`127.0.0.1`, `169.254.169.254`), shorthand IPv4 (`127.1`, `10.1`), dotted octal (`0177.0.0.1`), hex (`0x7f000001`, `0x7f.0.0.1`), decimal integer (`2130706433`), and bracketed IPv6 (`[::1]`, `[::ffff:127.0.0.1]`).
  5. **Offline-Test-Only Loopback Exception**: Local loopback (`http://127.0.0.1:<ephemeral_port>`) is **BLOCKED in production defaults** and permitted ONLY when constructed via an explicit test-only policy factory (`UrlSecurityPolicy.offlineLoopbackStubOnly(pinnedPort)`) strictly inside automated offline verification harnesses (`output/probe/`), which STILL enforces `Redirect.NEVER` and blocks metadata/private IPs (`169.254.169.254`, etc.).

### 1.2 Frozen Two-Tier Host Allowlist (`Q2` Fail-Closed Architecture)

| Allowlist Tier | Eligible Hosts / Patterns | Verification Requirements & Constraints |
|---|---|---|
| **Tier 1: Built-In Static Allowlist** | `api.modrinth.com` (`METADATA` only)<br>`minecraft.wiki`, `zh.minecraft.wiki` (vanilla `minecraft:*` MediaWiki API)<br>`docs.neoforged.net` (NeoForge docs)<br>`api.github.com`, `github.com`, `raw.githubusercontent.com` (public mod repo metadata/README/docs only, bounded path, conditional `ETag`/`If-None-Match`)<br>Curated vetted official mod wikis audited by `sources` (e.g., `wiki.aidancbrady.com` if promoted to static list, otherwise Tier 2) | - **Modrinth ToS AI Isolation (`Q3`)**: `api.modrinth.com` responses are consumed strictly by local Java code for mod/version identity and `wiki_url`/`source_url` discovery; NEVER forward Modrinth `project.body` prose to cloud LLM endpoints.<br>- **Anti-Bot / ToS Non-Bypass & `mcmod.cn` Final Ruling**: Sites gated by Cloudflare/CAPTCHA/anti-bot challenges (e.g., `minecraft.wiki` under active challenge) MUST degrade cleanly—NEVER bypass challenges, run headless browsers, or solve CAPTCHAs. Per finalized `sources` audit, `www.mcmod.cn` / `mcmod.cn` (no public official API, WAF/anti-crawler/CAPTCHA gates) is **permanently excluded from auto-fetch** (Citation / Manual Player-Link ONLY, enforced in the Explicit Denylist below). |
| **Tier 2: Cross-Verified Dynamic Official Mod Doc Hosts** | Official mod wiki / documentation hosts discovered at runtime (e.g., `wiki.aidancbrady.com` for Mekanism, or `*.github.io` / `*.readthedocs.io` / `*.gitbook.io` author docs) | Permitted for auto-fetch **ONLY if ALL 5 checks pass (fail-closed otherwise)**:<br>1. Passes all §1.1 transport checks (`https://`, port `443`, zero userinfo, zero IP literal) + `Redirect.NEVER` + §2.2 pre-flight DNS public-IP check.<br>2. Host originates from `wiki_url` (or `docs_url`) of a **hash/repo/author-verified** Modrinth (or CurseForge) project matching the installed mod.<br>3. Host either shares the registered **eTLD+1** with the installed mod JAR's `homepage_url`/`source_url` (e.g., `wiki.aidancbrady.com` <-> `aidancbrady.com`) **OR** sits on a vetted static doc platform (`*.github.io`, `*.readthedocs.io`, `*.gitbook.io`) directly linked by that verified project.<br>4. Host is **NOT** on the static denylist below.<br>5. Any host failing (1)–(4) fails closed: **never auto-fetched** (at most shown as an unverified citation link if derived from verified metadata). |
| **Explicit Denylist (Always Blocked)** | URL shorteners (`bit.ly`, `tinyurl.com`, `t.co`, `goo.gl`, `ow.ly`, `is.gd`), ad/monetized mod repost & mirror sites (`9minecraft.*`, `mc-mod.*`, `dl.*`), social/chat invites (`discord.gg`, `discord.com`, `t.me`), Fandom/Wikia (`*.fandom.com`), **MC百科 (`mcmod.cn`, `*.mcmod.cn` — permanently excluded from auto-fetch; Citation / Manual Player-Link ONLY)**, paste/file-drop hosts (`pastebin.com`, `drive.google.com`), arbitrary URLs appearing inside chat, books, item lore, or fetched webpage HTML. | Unconditionally rejected from automated HTTP fetch even if linked from an external page or mod description. External pages can NEVER instruct Aria to fetch arbitrary follow-up links. |

---

## 2. Redirect Restriction, SSRF Defense & JDK 21 DNS-Rebinding Analysis

### 2.1 Zero Automatic Redirects (`HttpClient.Redirect.NEVER`)

**Observed (`OpenAiCompatibleCloudProvider.java` L177, L639–L642)**:
- Aria's cloud LLM `HttpClient` enforces `HttpClient.Redirect.NEVER` and fails safely on any HTTP `3xx` response to prevent cross-origin `Authorization` leakage and open-redirect pivots.

**Proposed J5 Contract**:
- The J5 external web fetcher MUST configure `HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)`.
- **Any** HTTP `301`, `302`, `303`, `307`, or `308` response is aborted immediately without contacting the `Location` target (blocking `302 -> http://169.254.169.254/latest/meta-data/`, `302 -> http://127.0.0.1:...`, `302 -> file:///etc/passwd`, and cross-domain pivots).
- **Compatibility with MediaWiki Aliases (`#5` + `#6` Alignment)**: Instead of scraping raw HTML wiki paths that rely on HTTP `301`/`302` title canonicalization, J5 queries MediaWiki JSON API endpoints (`/w/api.php?action=query&redirects=1&format=json...`), where redirects are resolved server-side inside the JSON payload with HTTP `200` and zero HTTP `3xx` redirects!

### 2.2 Complete Pre-Flight DNS-to-IP SSRF Validation Matrix (`M-04` Aligned)

Before issuing `HttpClient.sendAsync`, `UrlSecurityPolicy` invokes an injectable `DnsResolver` interface (defaulting in production to `InetAddress.getAllByName(host)` on a bounded non-game thread; mocked deterministically offline in `output/probe/`). Validation **fails closed** if DNS returns zero records, throws an error, or if **ANY** returned IPv4/IPv6 address falls into a blocked range:

| IP Family | Blocked CIDR / Range | Purpose / Threat Blocked | JDK 21 Standard Library Pitfall (`M-04` Note) |
|---|---|---|---|
| **IPv4** | `127.0.0.0/8` | Loopback / local services | Covered by `isLoopbackAddress()`, also check byte[0] == `127` explicitly |
| **IPv4** | `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16` | RFC 1918 private LAN / internal routers | Check explicit CIDR bitmasks (do not rely solely on `isSiteLocalAddress()`) |
| **IPv4** | `169.254.0.0/16` | Link-local & Cloud IMDS (`169.254.169.254`, ECS `169.254.170.2`) | Explicit `(b0 == 169 && b1 == 254)` check in addition to `isLinkLocalAddress()` |
| **IPv4** | **`100.64.0.0/10`** | **RFC 6598 Shared / CGNAT / Tailscale / cloud internal** | **CRITICAL: `InetAddress.isSiteLocalAddress()` returns `false`!** Must check `(b0 == 100 && (b1 & 0xC0) == 0x40)` explicitly! |
| **IPv4** | `0.0.0.0/8`, `255.255.255.255/32` | Unspecified ("this network") & limited broadcast | Explicit `b0 == 0` and all-`0xFF` check |
| **IPv4** | `224.0.0.0/4`, `240.0.0.0/4` | Multicast & Class-E reserved | Explicit `(b0 & 0xF0) >= 224` check |
| **IPv4** | `192.0.0.0/24`, `192.0.2.0/24`, `198.18.0.0/15`, `198.51.100.0/24`, `203.0.113.0/24` | IETF protocol assignments, benchmark & TEST-NET | Explicit CIDR checks |
| **IPv6** | `::1/128`, `::/128` | IPv6 loopback & unspecified | Covered by `isLoopbackAddress()` / `isAnyLocalAddress()` |
| **IPv6** | `fe80::/10` | IPv6 link-local | Explicit `(b0 == 0xFE && (b1 & 0xC0) == 0x80)` |
| **IPv6** | **`fc00::/7`** | **RFC 4193 Unique Local Address (ULA)** | **CRITICAL: `InetAddress.isSiteLocalAddress()` only checks deprecated `fec0::/10` and returns `false` for `fc00::/7`!** Must check `(b0 & 0xFE) == 0xFC` explicitly! |
| **IPv6** | `ff00::/8`, `2001:db8::/32` | IPv6 multicast & documentation | Explicit prefix checks |
| **IPv6** | **`::ffff:0:0/96`** | **IPv4-mapped IPv6** (e.g., `::ffff:127.0.0.1`, `::ffff:169.254.169.254`, `::ffff:100.64.0.1`) | **CRITICAL**: Unwrap bottom 4 bytes (bytes `12..15`) and apply **ALL** IPv4 CIDR checks above! Note `InetAddress.getByAddress` often collapses IPv4-mapped 16-byte arrays into `Inet4Address`, so validate BOTH raw 16-byte form and unwrapped `Inet4Address`. |
| **IPv6** | `64:ff9b::/96`, `2002::/16`, `2001:0000::/32` | NAT64 / 6to4 / Teredo embedded-IPv4 transition tunnels | Block outright or unwrap embedded IPv4 and reject if non-public (safest: block non-standard transition ranges unless globally routable) |

### 2.3 JDK 21 `java.net.http.HttpClient` DNS-Rebinding TOCTOU Caveat & Mitigation

- **Honest Technical Caveat (Observed JDK 21 API Limit)**: Standard JDK 21 `java.net.http.HttpClient` does **not** expose a pluggable per-client `DnsResolver` or custom `SocketFactory` hook; therefore, calling `InetAddress.getAllByName(host)` pre-flight followed by `httpClient.sendAsync(request)` leaves a narrow time-of-check-to-time-of-use (TOCTOU) window if an attacker controls an allowlisted domain's authoritative DNS with `TTL = 0` (DNS rebinding).
- **Layered Mitigation Strategy in Pure JDK 21 (Zero External Dependencies)**:
  1. **Eliminate Attacker-Controlled Domains**: Strict Tier-1 static + Tier-2 cross-verified allowlist (`Q2`) ensures Aria NEVER resolves arbitrary user-supplied or page-scraped domains.
  2. **Disable Redirects (`Redirect.NEVER`)**: Eliminates redirect-to-attacker-DNS pivots.
  3. **Strict TLS Port `443` + Standard CA Hostname Verification (`HttpsURLConnection`/JDK `SSLParameters.setEndpointIdentificationAlgorithm("HTTPS")`)**: Even if a DNS rebinding event pointed `wiki.aidancbrady.com` to `127.0.0.1` or `169.254.169.254`, an internal loopback or cloud metadata endpoint cannot present a valid publicly trusted TLS certificate matching the allowlisted hostname—TLS handshake fails before any HTTP request payload is transmitted!
  4. **Pre-Flight All-IP Validation**: Catches misconfigured local `/etc/hosts`, split-horizon corporate DNS pointing allowlisted hosts to RFC1918/CGNAT/ULA proxies, and poisoned local DNS resolvers before opening any socket.
  5. **Future Option (Only if Untrusted Domains Were Ever Added)**: If a future requirement ever permitted unvetted arbitrary domains (which Aria explicitly rejects), pure-Java socket-level IP pinning via `SSLSocketFactory` + explicit SNI (`SNIHostName`) would be required instead of `java.net.http.HttpClient`.

---

## 3. Byte, Timeout, Threading, Concurrency & Retry Bounds

### 3.1 Canonical Resource & Latency Bounds (Aligned with `OpenAiCompatibleCloudProvider` + `Q6`)

| Bound / Resource | Baseline LLM (`30363f3`) | Proposed J5 External Fetch Bound | Enforcement Mechanism |
|---|---|---|---|
| **Outbound Request Body Cap** | `MAX_REQUEST_BYTES = 65_536` B | `MAX_EXTERNAL_REQUEST_BYTES = 4_096` B (`MAX_QUERY_CHARS = 120`) | Checked before `HttpRequest.newBuilder()` |
| **Inbound Response Body Cap** | `MAX_RESPONSE_BYTES = 131_072` B (`Content-Length` pre-check L510–L515 + incremental `readBounded` L588–L617) | **`MAX_EXTERNAL_RESPONSE_BYTES = 262_144` B (`256 KiB`)** (`Q6`, `m-06`) | **BOTH** upfront `Content-Length > 262_144` fast-fail **AND** incremental `readBounded` (`8,192` B buffer, immediately closing `InputStream` on overflow—never buffering unbounded HTML into heap) |
| **LLM Prompt Context Slice** | `MAX_KNOWLEDGE_EVIDENCE_BYTES = 18_432` B inside `65_536` B total | `MAX_SANITIZED_EXCERPT_CHARS = 1_600` (hard cap `2_400`); `MAX_EXTERNAL_EVIDENCE_PROMPT_BYTES = 6_144` B | External evidence trims/truncates FIRST so local authoritative J3 `knowledge_evidence` is never starved |
| **Connect Timeout** | `CONNECT_TIMEOUT_MS = 10_000` ms | `<= 4_000` ms (hard cap `5_000` ms) | `HttpClient.Builder.connectTimeout(...)` |
| **Per-Fetch Overall Deadline** | `CloudProviderConfig.timeoutMs` (`default 28_000` ms, `[1_000, 120_000]`) | `<= 6_000` ms per HTTP call (headers + body stream) | `HttpRequest.timeout(...)` + `ScheduledThreadPoolExecutor` stream-abort deadline (matching `OpenAiCompatibleCloudProvider` L455–L468) |
| **Total Search Phase Budget** | N/A | `<= min(9_000 ms, floor(turnTimeoutMs * 0.35))` | Guarantees >= 65% of `turnTimeoutMs` (e.g., `>= 19,000` ms at default `28,000` ms) remains for the cloud LLM synthesis call; degrades cleanly if search phase deadline expires |
| **Cancellation Propagation** | `CancellationToken` cancels `httpFuture` + closes active `InputStream` | Same `CancellationToken` wired across both J5 search phase and LLM phase | Player cancel / world exit immediately aborts in-flight fetch streams |
| **Thread Pools** | Bounded daemon pools (`4` threads, queue `32`, `AbortPolicy`, `allowCoreThreadTimeOut(true)`) | Dedicated J5 bounded daemon pools (`aria-search-http-*`, `aria-search-read-*`, `2`–`4` threads, queue `16`, `AbortPolicy`, daemon=`true`) | Zero blocking of Minecraft server thread or client render thread |
| **Per-Turn Call Caps** | `inferenceRequests = 1` | **`max_search_calls_per_turn = 1`**, **`max_fetches_per_turn = 2`** (Route B: at most 1 metadata lookup + 1–2 doc fetches; cache hits cost `0`) | Enforced by `TurnSearchBudget` counter before every HTTP dispatch |

### 3.2 Retry, `429` Circuit Breaker & Anti-Bot Policy (Billable vs. Non-Billable Split)

| Endpoint Class | Outcome | Retry Policy | Circuit Breaker / Fallback Action |
|---|---|---|---|
| **Billable Endpoints** (Cloud LLM, Route A native search, Route C paid Search APIs) | `429`, `500`, `502`, `503`, `504`, timeout, ambiguous network drop | **`retryCount = 0` STRICTLY** (aligned with `docs/j2_contract.md` §2: zero silent duplicate billing) | On `429`, honor `Retry-After` (clamped `[30s, 300s]`, default `60s`) as a local host cooldown -> return `DEGRADE_RATE_LIMITED` immediately without sleeping inside the turn. |
| **Non-Billable Idempotent Public GET** (Modrinth v2, MediaWiki API, GitHub raw docs) | `429` Too Many Requests | **`retryCount = 0`** (respect upstream rate limits, never busy-wait inside turn) | Parse `Retry-After` (or Modrinth `X-Ratelimit-Reset`), clamp `[30s, 300s]`, trip local per-host cooldown circuit breaker -> return `DEGRADE_RATE_LIMITED` and fall back to local J3. |
| **Non-Billable Idempotent Public GET** | `403` / `503` Cloudflare / Anti-Bot / CAPTCHA Challenge | **`retryCount = 0`** (**STRICT ZERO BYPASS**) | Never retry, never spoof browser fingerprints, never invoke headless browsers or solve CAPTCHAs. Record temporary host backoff (`120s`), degrade cleanly (`DEGRADE_OFFLINE` / source unavailable) to local J3. |
| **Non-Billable Idempotent Public GET** | `4xx` (`400`, `404`, `410`), `3xx` redirect, SSL error, response too large, timeout | **`retryCount = 0`** | Fail fast and degrade cleanly to next allowlisted source (within `max_fetches_per_turn`) or local J3. |
| **Non-Billable Idempotent Public GET** | Transient pre-byte TCP connection reset (optional policy) | Default `0`; at most **`1`** bounded retry ONLY if zero response bytes were received, remaining search phase budget `>= 3,000` ms, and `CancellationToken` not cancelled | Simplest & safest initial J5 default is **`retryCount = 0` everywhere** to keep latency deterministic and code minimal. |

---

## 4. Zero Local File Access, Cache Storage Hygiene & Credential Isolation

### 4.1 Zero Local File Access & Safe Non-World Cache Storage

- **No Arbitrary File Access**: J5 rejects `file://`, `jar://`, `ftp://`, `data://`, and `gopher://` schemes unconditionally; external pages and models are never granted local file read/write tools.
- **Isolated Non-World Cache Directory**:
  - Consistent with `CloudConfigManager` (which persists only 5 non-secret fields outside world saves), optional J5 public-doc caching MUST store entries strictly in a dedicated non-world local directory (e.g., `<mc_config_or_cache>/aria/web_cache/` — **NEVER** inside `saves/<world>/`!).
  - **Opaque Cache Keys**: `SHA-256(normalized_public_query | mc_version | loader | mod_id | mod_version | modpack_fingerprint | source_tier | query_language)` (prevents path traversal and prevents leaking query/pack metadata via filenames).
  - **Sanitized-Only Cache Content**: Store ONLY post-Stage-5 sanitized public excerpts + version/citation metadata + `fetched_at_utc` + `ttl_seconds`. **NEVER** store API keys, `save_id`, `player_uuid`, raw un-sanitized HTML, or `SpoilerGuardIndex` entries (`redacted_spoiler_ids` are computed dynamically per-save at turn time!).
  - **Invalidation & Bounds**: Hard LRU cap (e.g., `<= 256` entries and `<= 10 MB` total disk footprint). Entries expire deterministically by TTL (`cache_status = STALE_EXPIRED`, `72h` for Modrinth `METADATA` and `72h` for official `GUIDE_BODY`, matching `recommendation.md` & `matching-rules.md`) and invalidate immediately whenever `mc_version`, `loader`, `mod_version`, or `modpack_fingerprint` changes (`cache_status = INVALIDATED_VERSION_CHANGE`). Cache refreshes happen **strictly lazily on the next explicit player request**—never via background refresh timers (Module 5).

### 4.2 Structural Credential Isolation & `testConnectionAsync` Guard (`M-07` + `Q6`)

**Observed (`30363f3`)**:
- `SessionCredentialStore.java` (L29–L185): `CredentialStorageMode.SESSION_ONLY`, in-memory `char[]` bound to `CloudProviderConfig.normalizeEndpointBindingKey(baseUrl)`, wiped to `\0` on `clear()` / endpoint change / shutdown, constant-time salted SHA-256 revision matching (`activeRevision`).
- `CloudConfigManager.java` (L50–L54, L333–L339): persists ONLY 5 non-secret fields (`provider_preset`, `base_url`, `model_id`, `timeout_ms`, `max_output_tokens`).
- `SecretRedactor.java` (L16–L119): scrubs exact secrets (raw + URL-encoded), `Bearer`, `sk-`, `X-Api-Key`, `X-Aria-Token`, URL userinfo, and secret query parameters.

**Proposed J5 Credential Safety Invariants**:
1. **Structural Zero-Credential Public Fetcher (Route B)**:
   - `PublicDocHttpClient` MUST NOT accept a `CredentialStorePort` in its constructor.
   - Its request builder explicitly forbids attaching `Authorization`, `Proxy-Authorization`, `X-Api-Key`, `X-Aria-Token`, or `Cookie` headers (and `HttpClient` configures no `CookieHandler` / `Authenticator`).
   - Sends only a minimal, project-identifying, player-anonymous `User-Agent`:
     `AriaCompanion/<aria_version> (Minecraft 1.21.1 NeoForge; read-only docs; https://github.com/wzy-782/aria)`
     — containing **zero** `save_id`, `player_name`, `player_uuid`, `session_id`, or OS username.
2. **Optional Route C Credential Isolation (If Ever Added Later)**:
   - Any optional third-party search API key MUST NEVER be required for baseline operation (`FROZEN_BASELINE.md` §1.1), MUST live in a separate `SessionCredentialStore` instance bound strictly to the search provider's `endpointBindingKey()`, MUST remain `SESSION_ONLY` in memory, and MUST NEVER be cross-forwarded to the LLM provider or to fetched wiki URLs.
3. **`testConnectionAsync` Zero-Search-Tool & Suffix Guard (`M-07` + `Q6`)**:
   - `OpenAiCompatibleCloudProvider.testConnectionAsync(...)` (`30363f3` L309–L387, L982–L1000) sends `"ping"` with `max_tokens = 16`.
   - Under J5, `testConnectionAsync` MUST enforce two hard guards:
     1. Probe payloads MUST NEVER attach `tools`, `web_search`, `web_search_options`, or `plugins`.
     2. Validate `candidateConfig.modelId()` before sending `"ping"`: if `modelId` contains `:online` (OpenRouter forced-search suffix) or ends with `-search-preview` / `-search-api` (always-search model variants), **block the probe (or require explicit confirmation after stripping/switching to a plain chat model)** and surface a clear Chinese warning: `"检测到模型名包含联网搜索后缀（如 :online 或 -search-preview），连接测试已拦截以避免对测试消息触发额外搜索计费或泄露原始文本。请改用标准对话模型。"`
4. **Universal Secret Redaction**:
   - Every log line, exception message, HTTP error snippet, cache audit record, and `degradation_notice_zh` MUST pass through `SecretRedactor.redact(..., activeSecrets)` and `SecretRedactor.sanitizeUrlForLog(...)`.

---

## 5. Explicit User-Disabled Search, Budget Accounting & Degradation Policy

### 5.1 User-Controlled Feature Toggle (`web_search_enabled`)

- **Recommended Default**: **`false` (explicit opt-in)** for initial J5 rollout, exposed as a clear single non-secret boolean toggle (`web_search_enabled`) in Aria's in-game Settings UI and persisted alongside the 5 existing non-secret fields in `CloudConfigManager` (strictly outside world saves; zero secrets).
- **Guarantee When Disabled (`web_search_enabled == false`)**:
  - Every eligible turn short-circuits at Trigger Step 3 with `trigger.decision = DEGRADE_DISABLED`, `search_allowed = false`, `search_calls = 0`, `page_fetches = 0`, and **`0` network packets** to any metadata/wiki/search host.
  - Aria still answers normally using authoritative local J3 evidence (`KnowledgeEvidenceBundle`) and transparently informs the player that web lookup is turned off.

### 5.2 Per-Turn & Per-Session Budget Controls & Counter Discipline

| Budget Parameter | Default Value | Hard Safety Ceiling | Behavior on Exhaustion |
|---|---|---|---|
| `max_search_calls_per_turn` | `1` | `2` | Remaining search steps skipped -> `DEGRADE_BUDGET_EXHAUSTED` (answer with any evidence already collected + local J3) |
| `max_fetches_per_turn` | `2` | `3` | Stops fetching additional URLs immediately (`DEGRADE_BUDGET_EXHAUSTED`) |
| `max_search_calls_per_session` | `20` | `100` | Stops all new network searches for current game session until player resets or starts new session (`cache_status = HIT` still works locally at `$0`!) |
| `max_session_search_spend_usd` (Route A/C paid search only; `$0.00` for Route B) | `$0.10` (Route B: `$0.00` / N/A) | `$1.00` | Blocks further billable search calls once documented/estimated spend reaches cap -> `DEGRADE_BUDGET_EXHAUSTED` |

**Measurement Honesty (`FROZEN_BASELINE.md` §3.2 `budget_accounting.measurement_kind`)**:
- Always separate observed runtime request counts (`search_calls`, `page_fetches`, `model_calls`, `cache_hits`) from cost estimates (`estimated_search_cost_usd`, `estimated_model_cost_usd`), tagging every report strictly with `OBSERVED_LOCAL_LOOPBACK`, `SIMULATED_OFFLINE`, or `DOCUMENTED_FORMULA`. Never fabricate provider-reported billing fields (`AriaProtocolModels.UsageStats.providerReported = false` when absent).

### 5.3 Complete Degradation Matrix & Verbatim Simplified Chinese Player Notices (`degradation_notice_zh`)

Every failure or restriction below degrades gracefully to **local authoritative J3 evidence** (`0` crashes, `0` silent hangs, `0` fabricated game facts, `action.type = "NONE"`):

| # | Condition / Failure Mode | `trigger.decision` | External Network Calls | Fallback Behavior | Exact Player-Facing `degradation_notice_zh` |
|---|---|---|---|---|---|
| 1 | **Player disabled web search (or default opt-in OFF)** | `DEGRADE_DISABLED` | `0` | Answer with local J3 recipes/inventory/unsupported-mechanics notes only | `"联网攻略检索当前未开启，已仅根据当前整合包本地数据进行回答；如需查询外部模组机制，可在 Aria 设置中手动开启。"` |
| 2 | **Offline / DNS failure / TCP unreachable / search phase timeout** | `DEGRADE_OFFLINE` | `0` (offline) or `<= 1` failed attempt (`retryCount = 0`) | Answer with local J3 evidence (or valid cached local data if available) | `"当前无法连接外部攻略源（离线或网络超时），已自动回退为当前整合包本地数据回答；未查询到的机器机制暂不臆测。"` |
| 3 | **Upstream HTTP `429` Too Many Requests / Active `Retry-After` Cooldown** | `DEGRADE_RATE_LIMITED` | `0` retries (`retryCount = 0`; `0` calls during cooldown) | Trip per-host cooldown (`30–300s`); serve local J3 evidence | `"外部攻略源当前触发访问频率限制（HTTP 429），为避免重复请求已暂停联网检索并进入冷却，本次仅依据当前整合包本地数据回答。"` |
| 4 | **Per-turn or per-session search/fetch/spend budget exhausted** | `DEGRADE_BUDGET_EXHAUSTED` | `0` additional calls | Serve cached hits (if any) + local J3 evidence without exceeding cap | `"本次对话或当前会话的联网检索配额已用尽，已停止新增外部请求，改用当前整合包本地数据与已有缓存继续回答。"` |
| 5 | **Upstream `403` Cloudflare / Anti-Bot / CAPTCHA Gate** | `DEGRADE_OFFLINE` (internal reason: `upstream_antibot_blocked`) | `0` bypass attempts (`retryCount = 0`) | Strict non-bypass; record temporary host backoff; serve local J3 evidence | `"目标外部维基站点当前存在访问验证限制，Aria 不会绕过站点防护，本次已回退为当前整合包本地数据回答。"` |
| 6 | **SSRF / Non-Allowlisted Host / `3xx` Redirect / Oversized Response (`> 262,144` B)** | `DEGRADE_OFFLINE` (internal reason: `network_policy_blocked`) | Aborted pre-connect or on headers (`0` redirect follows) | Log redacted security category locally; serve local J3 evidence | `"外部攻略地址未通过安全策略校验（非白名单域名、重定向、内网地址或响应过大），已安全拦截并回退为本地数据回答。"` |
| 7 | **Layer-2 Privacy Leak Gate Triggered** | `DEGRADE_DISABLED` (internal reason: `privacy_gate_aborted`) | **`0` bytes sent** | Fail-closed abort (no exception); log category label only; serve local J3 | `"为保护存档与个人隐私信息，本次外部检索请求已安全中止，改用当前整合包本地数据为你回答。"` |
| 8 | **Version Mismatch (`MISMATCH`) or Unstamped Wiki (`UNKNOWN`) or Local Conflict (`LOCAL_RUNTIME_WINS`)** | `FETCH_NETWORK` / `FETCH_CACHE_HIT` (non-fatal advisory) | Within budget | Keep `verified=false`, `untrusted=true`; enforce `LOCAL_RUNTIME_WINS` over contradicting external recipe | - **`MISMATCH`**: `"注意：检索到的外部攻略对应不同游戏/模组版本，内容仅供参考，具体配方与机制请以当前整合包实机为准。"`<br>- **`UNKNOWN` + `LOCAL_RUNTIME_WINS`**: `"注意：外部维基未标注版本且部分配方与当前整合包魔改冲突，配方一律以当前整合包本地数据为准，机器操作说明仅供参考。"` |
