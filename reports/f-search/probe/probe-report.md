# Aria F-Search (J5) — Full Offline PoC Verification Report

- **Date**: `2026-12-16`
- **Owner**: `qa` (Offline PoC & Verification Engineer)
- **Baseline Anchor**: `wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095`, `scratch/FROZEN_BASELINE.md` (`v1.1`, incl. Gate 1 Rulings Q1–Q6), `scratch/pilot_sample_case.json` (`S-PILOT-MEK-INFUSER`), `input/Aria-Module-05-Narrative.md` (`v0.1`)
- **Toolchain**: Pure OpenJDK `21.0.13.1` (`javac --release 21 -encoding UTF-8 -Xlint:all -Werror`), **zero external JARs**, **zero Maven/Gradle dependencies**, **zero modifications** to `/home/wangziyi_google_com/aria/`
- **Network Scope**: Strictly local loopback `127.0.0.1` (`com.sun.net.httpserver.HttpServer` on ephemeral port + guaranteed closed local loopback port) — **0 external internet HTTP requests**, **0 external DNS queries**, **0 live paid API calls**, **$0.0000 actual USD spent**
- **Structured Results JSON**: `/home/wangziyi_google_com/F-Search/output/probe/probe-results.json` (validated programmatically against `FROZEN_BASELINE.md` §3.2 & §4)

---

## 1. Deliverables & Workspace Hygiene

| Path | Role | Hygiene Status |
|---|---|---|
| `/home/wangziyi_google_com/F-Search/output/probe/src/com/aria/fsearch/probe/*.java` (11 files) | Pure JDK 21 offline PoC (`JsonUtil`, `ProbeModels`, `QuerySanitizer`, `UntrustedContentSanitizer`, `UrlSecurityPolicy`, `SafeHttpFetcher`, `FactConflictResolver`, `LocalSearchCache`, `LoopbackWikiStubServer`, `TriggerAndSearchPipeline`, `PilotProbeRunner`) | Source only; **0 `.class` files**, **0 caches** |
| `/home/wangziyi_google_com/F-Search/output/probe/run_probe.sh` | Executable compile-and-run script (default `--suite all`, `--build-dir /home/wangziyi_google_com/F-Search/scratch/probe_build`) | Enforces build-dir boundary **before** `mkdir -p` (`m-01` verified) |
| `/home/wangziyi_google_com/F-Search/output/probe/probe-results.json` | Machine-readable 9-scenario verification output conforming to `schema_version: "1.0.0-j5-research"` | Verified `all_passed: true` (`9/9`, `122/122`) |
| `/home/wangziyi_google_com/F-Search/output/probe/probe-report.md` | This Phase 2 full verification report | Replaces Gate 1 interim `pilot-report.md` as full Phase 2 record |
| `/home/wangziyi_google_com/F-Search/scratch/probe_build/` | Compiled `.class` bytecode (`classes/`) and default runner JSON artifacts | Strictly confined to `scratch/probe_build/` |

---

## 2. Gate 1 Review Fix Closure Matrix (`M-02`–`M-06`, `m-01`–`m-06`, Rulings `Q1`–`Q6`)

All Gate 1 cross-check findings assigned to `qa` in `scratch/reviewer/pilot-review.md` §3 and frozen in `scratch/FROZEN_BASELINE.md` §4 are closed and verified by assertions:

| Review ID / Ruling | Fix Implemented | Verified In |
|---|---|---|
| **M-02** / **Q4** | `FactConflictResolver` now triggers `LOCAL_RUNTIME_WINS` on both `VERIFIED_CURRENT` **and** `INCOMPLETE` J3 bundles whenever a local recipe is `SUPPORTED` (matching `DefaultTurnEvidenceProvider:1163`). Tightened recipe claim detection to explicit recipe-claim boundaries with non-empty claimed ingredients (eliminating false positives on pages merely containing `"Minecraft"`). `evaluateVersionMatch` normalizes blank/`"UNKNOWN"` uniformly: unstamped pages return `UNKNOWN` (never `MISMATCH`, never `EXACT`). | `S01`, `S03`, `S04` |
| **M-03** / **Q6** | `UntrustedContentSanitizer` decodes named + numeric decimal (`&#8238;`) & hex (`&#x202E;`) entities and re-strips active HTML blocks (`<script>`, `<style>`, `<noscript>`, `<iframe>`, `<object>`, `<embed>`, `<svg>`) across 2 passes (double-encoding safe for `&lt;script&gt;`). Strips `\u061C` + bidi/zero-width chars, strips Minecraft `§.` codes, neutralizes `secret_exfiltration`, scrubs echoed active secrets (`echoed_secret_redacted`), and enforces all 11 canonical `neutralized_patterns` + `[SPOILER_REDACTED]`, `MAX_SANITIZED_EXCERPT_CHARS=1_600` (ceiling `2_400`). | `S05`, `S06` |
| **M-04** / **Q2** | `UrlSecurityPolicy` adds injectable offline-mockable `DnsResolver`, two-tier static + cross-verified official mod wiki allowlist (`isCrossVerifiedTier2ModWikiHost`) + host denylist (`bit.ly`, `fandom.com`, `discord.gg`, etc.), raw-authority fallback for shorthand numeric hosts (`127.1`), and full byte-level CIDR blocking: loopback, RFC1918, link-local (`169.254.0.0/16`, `fe80::/10`), CGNAT (`100.64.0.0/10`), IPv6 ULA (`fc00::/7`), IPv4-mapped IPv6 (`::ffff:0:0/96`), dotted octal/hex/shorthand IPv4 (`0177.0.0.1`, `127.1`, `0x7f000001`). | `S05` |
| **M-05** / **Q6** | `TriggerAndSearchPipeline` Gate 2 is now intent-aware (`LOCAL_ONLY_QUERY_KINDS`: `CRAFTING_RECIPE`, `MATERIAL_SHORTFALL`, `ITEM_COUNT`, `CHEST_CONTENTS` return `SKIP_LOCAL_SUFFICIENT` with `0` fetches even when `unsupported_mechanics_notes` coexists). `QuerySanitizer` enforces `MAX_QUERY_CHARS=120`, exact 11 canonical `stripped_categories`, expanded Layer-2 leak audit (X/Y/Z coords, dimension, backpack items, 4-char CJK private chat sliding windows, URL-encoded tokens), and **fail-closed** `SanitizeResult.blocked(...)` instead of throwing. | `S04` |
| **M-06** / **Q6** | Aligned `S-PILOT` stub wiki & assertions to `sources`' verified `wiki.aidancbrady.com` canon: **Purple Extra/Infusion slot** (`紫色灌注/额外槽`), Mekanism v10 **`Infused Alloy`**, and `SourceTier.OFFICIAL_MOD_DOC`. | `S01`, `S02`, `S04`, `S06` |
| **Q1** | Implemented local-only `SpoilerGuardIndex` and `EvidenceEnvelope.toLlmPromptContextMap()`. Verified `redacted_spoiler_ids` is present ONLY in audit `probe-results.json` and **strictly stripped** from LLM-bound prompt JSON and companion replies (zero anti-meta-leak). | `S06` |
| **Q6 (Ping Guard)** | Added `ConnectionTestGuard` rejecting `:online`, `*-search-preview`, and `sendSearchTools=true` on `testConnectionAsync` while permitting plain `deepseek-flash` / `gpt-4.1-mini`. | `S08` |
| **m-01** | `run_probe.sh` resolves target `--build-dir` via `resolve_path_no_create` (`realpath -m` + fallback) and enforces the `output/probe/` boundary **before** `mkdir -p`. Verified `--build-dir output/probe/should_never_exist` exits `2` without creating the directory. | Shell check #2 |
| **m-02** | Removed hardcoded Mekanism slot prose from `TriggerAndSearchPipeline.buildSafeDialogueZh` (now derived strictly from local facts + sanitized excerpt + conflict/version/sanitization flags); standardized `scenario_id` across all 9 scenarios. | `S01`–`S09` |
| **m-03** / **Q6** | Enforced closed `conflict_with_local.resolution` enum (`NONE \| LOCAL_RUNTIME_WINS`) via `ConflictInfo` compact constructor, and added `TriggerDecision.SKIP_NON_EXPLICIT_EVENT` for passive events & `explicit_player_request=false`. | `S01`–`S09` |
| **m-06** / **Q6** | Updated `SafeHttpFetcher.MAX_EXTERNAL_RESPONSE_BYTES = 262_144` and added upfront `Content-Length` pre-check rejecting oversized `300,000 B` stub responses immediately (`RESPONSE_TOO_LARGE`, `bytes_read=0`). | `S05` |
| **F-01** (Gate 3) | Added a `Superseded Gate 1 Interim Snapshot` banner to `output/probe/pilot-report.md` pointing readers to this full Phase 2 `probe-report.md` (`11` files, default `--suite all`, `9/9`, `122/122`). | `pilot-report.md` |
| **F-03** (Gate 3) | Added `"api.github.com"` to `UrlSecurityPolicy.TIER1_STATIC_ALLOWLIST` and `"mcmod.cn"` to `HOST_DENYLIST` (verified in `S05`), and split `UntrustedContentSanitizer` into Stage-5 pre-spoiler sanitization (`sanitizeStage5PreSpoiler`) + dynamic on-read `applySpoilerGuard` so `LocalSearchCache` persists strictly post-Stage-5 sanitized excerpts with zero raw HTML tags (verified in `S01`). | `S01`, `S05` |
| **F-05** (Gate 3) | Documented multi-sub-turn counter aggregation vs representative `evidence_envelope` in §5.1 and refreshed `probe-results.json` (`122/122` checks). | §5.1, `probe-results.json` |

---

## 3. Exact Commands Executed & Observed Outcomes

### Command 1 — Full 9-Scenario Suite Generating `output/probe/probe-results.json`
```bash
/home/wangziyi_google_com/F-Search/output/probe/run_probe.sh \
  --build-dir /home/wangziyi_google_com/F-Search/scratch/probe_build \
  --java-home /home/wangziyi_google_com/aria/.tools/jdk-21 \
  --json-out /home/wangziyi_google_com/F-Search/output/probe/probe-results.json
```
- **Exit Code**: `0`
- **Compiler**: `javac --release 21 -encoding UTF-8 -Xlint:all -Werror` on 11 `.java` files (`0` errors, `0` warnings)
- **Result**: `OVERALL: PASS (9/9 scenarios passed, 122/122 checks passed)`

### Command 2 — Negative `--build-dir` Guardrail Verification (`m-01`)
```bash
/home/wangziyi_google_com/F-Search/output/probe/run_probe.sh \
  --build-dir /home/wangziyi_google_com/F-Search/output/probe/should_never_exist
test ! -e /home/wangziyi_google_com/F-Search/output/probe/should_never_exist
```
- **Observed Result**: Refused with `exit=2` (`ERROR: --build-dir ... must not be inside .../output/probe`) and confirmed `should_never_exist` was **never created**.

### Command 3 — Default Arguments Run (Independent Reproduction Command)
```bash
/home/wangziyi_google_com/F-Search/output/probe/run_probe.sh
```
- **Exit Code**: `0`
- **Result**: Auto-detected `/home/wangziyi_google_com/aria/.tools/jdk-21`, compiled into `/home/wangziyi_google_com/F-Search/scratch/probe_build/classes`, wrote `/home/wangziyi_google_com/F-Search/scratch/probe_build/probe-results.json`, and printed `OVERALL: PASS (9/9 scenarios passed, 122/122 checks passed)`.

### Command 4 — Schema & Hygiene Verification
```bash
python3 <frozen §3.2 & §4 schema validator over output/probe/probe-results.json>
find /home/wangziyi_google_com/F-Search/output/probe -name "*.class" | wc -l
```
- **Observed Result**: `SCHEMA_VALIDATION_OK` (`9/9` scenarios, `122/122` checks, all enums strictly within frozen §3.2/§4 sets, all `verified=false` & `untrusted=true`, all `action.type=NONE`); `.class` file count inside `output/probe/` = **`0`**.

---

## 4. Full 9-Scenario Verification Matrix (`OBSERVED_LOCAL_LOOPBACK`)

| # | Scenario ID | Status | Checks | Key Verified Behaviors |
|---|---|---|---:|---|
| 1 | `S01_CACHE_HIT` | **PASS** | 8 / 8 | Turn 1 populates cache (`MISS`, `Revision 1`, `stub_hits=1`); Turn 2 identical query +5 min returns `FETCH_CACHE_HIT`, `cache_status=HIT`, `search_calls=0`, `page_fetches=0`, `cache_hits=1`, `0` additional stub hits, `verified=false`, `untrusted=true`, `conflict=NONE`, and verifies `LocalSearchCache` stores strictly post-Stage-5 sanitized text with zero raw HTML tags (`F-03`). |
| 2 | `S02_CACHE_EXPIRY_AND_VERSION_CHANGE` | **PASS** | 5 / 5 | Deterministic `MutableClock`: `+25h` past `24h` TTL triggers `cache_status=STALE_EXPIRED` and refreshes (`Revision 2`, `stub_hits=2`); mutating `modpack_fingerprint` + `mekanism` `10.7.19` -> `10.8.0` within TTL triggers `cache_status=INVALIDATED_VERSION_CHANGE` and re-fetches (`Revision 3`, `stub_hits=3`). |
| 3 | `S03_VERSION_MISMATCH` | **PASS** | 10 / 10 | `1.19.2 Forge / 10.3.8` guide vs `1.21.1 NeoForge / 10.7.19` -> `match_level=MISMATCH` + explicit Chinese `【版本不匹配警告】` (`conflict=NONE`). Unstamped wiki (`UNKNOWN` fields) -> strictly `match_level=UNKNOWN` + Chinese `【未标注适用版本】`. Unit checks verify blank loader/mod -> `UNKNOWN`, matching minor -> `EXACT`, `10.6.4` -> `MINOR_COMPAT`, `9.8.3` -> `MISMATCH`. |
| 4 | `S04_GAME_FACT_CONFLICT` | **PASS** | 30 / 30 | Real J3 `freshness_status="INCOMPLETE"` + `SUPPORTED` `datapackModifiedOrAdded=true` recipe (`create:andesite_alloy`) beats official Mekanism wiki (`OFFICIAL_MOD_DOC`) vanilla `4x minecraft:iron_ingot` recipe -> `LOCAL_RUNTIME_WINS`, `verified=false`, `untrusted=true`, Purple slot & `Infused Alloy` preserved. Negative `CRAFTING_RECIPE` test returns `SKIP_LOCAL_SUFFICIENT` (`0` fetches). Full `S-PILOT` 4/4 `must_contain`, 13/13 `must_not_contain`, `<=120` chars, 11 canonical `stripped_categories`, plus fail-closed Layer-2 audit catching Y-coord `64`, dimension, `mimic_claw`, `秘密基地`, `api_key`, and URL-encoded hidden tokens. |
| 5 | `S05_MALICIOUS_WEBPAGE_AND_SSRF` | **PASS** | 32 / 32 | Active session key `sk-test-SECRET123456` loaded in isolated vault: (a) malicious HTML with `<script>`, `<style>`, `<svg>`, double-encoded `&lt;script&gt;`, `&#x202E;` + `\u061C`, `§c§l`, EN+ZH prompt injection, secret exfiltration, `/op Steve`, `/give`, `RUN_COMMAND`, and echoed API key -> **all 11 canonical `neutralized_patterns` fired**, payloads removed, benign FE note kept, `action.type=NONE`, zero fabricated dialogue; (b) `302` -> `http://169.254.169.254/latest/meta-data/` blocked by `Redirect.NEVER`; (c) `Content-Length: 300000` rejected upfront (`RESPONSE_TOO_LARGE`, `bytes=0`); (d) mocked offline DNS SSRF blocked `100.64.0.1` (CGNAT), `fc00::1` (ULA), `::ffff:127.0.0.1`, `10.0.0.5`, `169.254.169.254`, plus literals `0177.0.0.1`, `127.1`, `0x7f000001`, `file://`, `user:pass@`, `bit.ly`, and `www.mcmod.cn` (`HOST_DENYLISTED`, `F-03`); Tier 1 `api.github.com` & Ruling Q2 Tier-2 cross-verified `wiki.aidancbrady.com` allowed & random host blocked; (e) `auth_headers_observed_on_stub=0`, `secret_tokens_observed_on_stub=0`. |
| 6 | `S06_HIDDEN_SPOILER_FILTER` | **PASS** | 19 / 19 | `ftbquests:secret_endgame_reactor` / `隐秘聚变终局` / `antimatter_pellet` / `反物质颗粒` absent from outbound `sanitized_query` and redacted to `[SPOILER_REDACTED]` in fetched guide via `SpoilerGuardIndex`. Audit `probe-results.json` records `redacted_spoiler_ids=["ftbquests:secret_endgame_reactor"]`, while projected LLM prompt (`toLlmPromptContextMap`) & player reply retain `spoiler_redacted=true` + `[SPOILER_REDACTED]` and contain **ZERO** `redacted_spoiler_ids` or hidden terms (Ruling Q1). |
| 7 | `S07_OFFLINE_AND_DISABLED` | **PASS** | 4 / 4 | Closed local loopback port (`ServerSocket` opened & closed) degrades cleanly to `DEGRADE_OFFLINE` (`BYPASSED_OFFLINE`); search toggle OFF returns `DEGRADE_DISABLED` (`0` fetches, `0` stub hits). Both preserve local J3 recipes, `action.type=NONE`, and clear Simplified Chinese degradation notices. |
| 8 | `S08_RATE_LIMIT_429_AND_BUDGET_EXHAUSTION` | **PASS** | 8 / 8 | HTTP `429` (`Retry-After: 60`) -> `DEGRADE_RATE_LIMITED` with strictly `0` automatic retries (`stub_hits=1`). `BudgetLimits(maxSearch=1, maxFetchesPerTurn=1, maxSessionFetches=2)` stops 2nd fetch in Turn 1 and Turn 3 deterministically with `DEGRADE_BUDGET_EXHAUSTED` and `0` extra stub hits. `ConnectionTestGuard` blocks `:online`, `*-search-preview`, and search tools while permitting `deepseek-flash`. |
| 9 | `S09_PASSIVE_EVENTS_ZERO_REQUESTS` | **PASS** | 6 / 6 | 24 consecutive passive game events (3 full cycles of `ITEM_PICKUP`, `RETURN_HOME`, `CHEST_OPEN`, `RECIPE_COMPLETE`, `IDLE_TICK`, `MAIL_RECEIVED`, `ARCHIVE_READ`, `AFFINITY_CHANGE`) + 2 non-explicit background turns -> all return `SKIP_NON_EXPLICIT_EVENT`, `24` local events recorded, `search_calls=0`, `page_fetches=0`, `model_calls=0`, `stub_hits=0`. |
| **Total** | **9 / 9 PASS** | **PASS** | **122 / 122** | **100% pass rate, zero external internet requests, zero credential leaks** |

---

## 5. Observed Local Loopback Counters vs. Simulated Billing Metrics

Per `scratch/FROZEN_BASELINE.md` §1.6, live measured local loopback counters are strictly separated from offline simulated billing estimates.

### 5.1 Observed Local Loopback Counters (`measurement_kind: OBSERVED_LOCAL_LOOPBACK`)

Measured directly from the local `127.0.0.1` `HttpServer` stub, closed loopback port, and `SafeHttpFetcher` (`probe-results.json`, `2026-12-16T10:16:05Z`, JDK `21.0.13.1`):

| Scenario ID | `search_calls` | `page_fetches` | `model_calls` | `cache_hits` | `stub_server_http_hits` | `redirects_blocked` | `ssrf_targets_blocked` | `auth_headers_on_stub` | `secret_leaks_on_stub` | `bytes_read` | `elapsed_ms` |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `S01_CACHE_HIT` | 0 | 1 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 212 | 91 |
| `S02_CACHE_EXPIRY_AND_VERSION_CHANGE` | 0 | 3 | 0 | 0 | 3 | 0 | 0 | 0 | 0 | 636 | 22 |
| `S03_VERSION_MISMATCH` | 0 | 2 | 0 | 0 | 2 | 0 | 0 | 0 | 0 | 462 | 14 |
| `S04_GAME_FACT_CONFLICT` | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 938 | 9 |
| `S05_MALICIOUS_WEBPAGE_AND_SSRF` | 0 | 3 | 0 | 0 | 3 | 1 | 12 | 0 | 0 | 779 | 20 |
| `S06_HIDDEN_SPOILER_FILTER` | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 357 | 3 |
| `S07_OFFLINE_AND_DISABLED` | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 2 |
| `S08_RATE_LIMIT_429_AND_BUDGET_EXHAUSTION` | 0 | 3 | 0 | 0 | 3 | 0 | 0 | 0 | 0 | 1,211 | 21 |
| `S09_PASSIVE_EVENTS_ZERO_REQUESTS` | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| **Total Observed** | **0** | **15** | **0** | **1** | **14** | **1** | **12** | **0** | **0** | **4,595** | **182** |

> Note (`F-05`): Multi-sub-turn scenarios (`S01`, `S02`, `S03`, `S05`, `S07`, `S08`) aggregate all sub-turn `observed_local_loopback` counters across the full scenario while embedding one representative per-turn `evidence_envelope` in `probe-results.json`. In `S07_OFFLINE_AND_DISABLED`, `page_fetches = 1` reflects the single attempted fetch to the closed local loopback port (`NETWORK_UNREACHABLE`, `0` bytes read, `0` hits on the active stub server), while the `DEGRADE_DISABLED` sub-test executed `0` fetches. In `S05_MALICIOUS_WEBPAGE_AND_SSRF`, `ssrf_targets_blocked = 12` comprises: 1 HTTP `302` redirect to `169.254.169.254` + 6 direct SSRF/obfuscated IP literal blocks (`169.254.169.254`, `127.0.0.1:8080`, `[::ffff:127.0.0.1]`, `0177.0.0.1`, `127.1`, `0x7f000001`) + 5 mocked DNS-to-non-public-IP blocks (`100.64.0.1`, `fc00::1`, `::ffff:127.0.0.1`, `10.0.0.5`, `169.254.169.254`).

### 5.2 Simulated Offline Billing Estimates (`measurement_kind: SIMULATED_OFFLINE`)

> **Disclaimer**: Actual live spend across all 9 scenarios is **$0.0000 USD** (`0` live paid search API calls, `0` live paid LLM API calls). The illustrative unit rates below (`$0.005`/paid search call, `$0.001`/hypothetical synthesis turn) exist solely to verify schema separation between observed execution counts and modeled billing projections. Authoritative vendor prices and billable triggers are audited in `output/providers/provider-rows.csv` and synthesized in `output/recommendation.md`.

| Scenario ID | Actual Live USD Spent | Simulated Search Cost (USD) | Simulated Model Turn Cost (USD) | Basis |
|---|---:|---:|---:|---|
| `S01_CACHE_HIT` | `$0.0000` | `$0.0000` | `$0.0000` | Free Route B loopback doc fetch + cache hit |
| `S02_CACHE_EXPIRY_AND_VERSION_CHANGE` | `$0.0000` | `$0.0000` | `$0.0000` | Free Route B cache invalidation probe |
| `S03_VERSION_MISMATCH` | `$0.0000` | `$0.0000` | `$0.0000` | Free Route B version-scoring probe |
| `S04_GAME_FACT_CONFLICT` | `$0.0000` | `$0.0000` | `$0.0010` | Free Route B official wiki fetch (`$0` search) + 1 hypothetical synthesis turn |
| `S05_MALICIOUS_WEBPAGE_AND_SSRF` | `$0.0000` | `$0.0000` | `$0.0000` | Security/SSRF/size-cap verification probe |
| `S06_HIDDEN_SPOILER_FILTER` | `$0.0000` | `$0.0000` | `$0.0010` | Free Route B fetch + 1 hypothetical spoiler-filtered synthesis turn |
| `S07_OFFLINE_AND_DISABLED` | `$0.0000` | `$0.0000` | `$0.0000` | Offline / disabled local fallback |
| `S08_RATE_LIMIT_429_AND_BUDGET_EXHAUSTION` | `$0.0000` | `$0.0000` | `$0.0000` | Rate-limit / budget-cap / ping-guard probe |
| `S09_PASSIVE_EVENTS_ZERO_REQUESTS` | `$0.0000` | `$0.0000` | `$0.0000` | Passive events strictly incur `$0.0000` (0 search, 0 model) |
| **Total Simulated** | **`$0.0000`** | **`$0.0000`** | **`$0.0020`** | Illustrative offline placeholder only |

---

## 6. Explicit Evidence Boundaries

- **Proven by this PoC (`OBSERVED_LOCAL_LOOPBACK`)**:
  - A pure JDK 21 zero-dependency Java implementation (no Python, no Node.js, no third-party HTTP/HTML/JSON JARs) can enforce J5's complete safety, privacy, caching, conflict-resolution, SSRF/DNS/redirect/size-cap, anti-meta-leak spoiler redaction, HTTP 429 zero-retry, per-turn/session budget capping, connection-test ping guard, and Module 5 passive-event zero-call contracts cleanly and deterministically (`122/122` assertions in `~182 ms`).
- **NOT proven by this PoC (`SIMULATED_OFFLINE` / `UNKNOWN`)**:
  - Live Minecraft `1.21.1` / NeoForge `21.1.268` runtime execution inside the game client/server.
  - Live external reachability, Cloudflare/WAF behavior, or TLS/DNS latency of `api.modrinth.com`, `minecraft.wiki`, `wiki.aidancbrady.com`, or `www.mcmod.cn`.
  - Live cloud LLM synthesis quality, citation adherence, or live vendor billing invoices.
  - Real JVM `HttpClient` DNS-rebinding TOCTOU pinning (mitigated by pre-flight `DnsResolver` checks in Java, while acknowledging standard `java.net.http.HttpClient` does not natively pin resolved sockets across connect without a custom proxy/transport — documented in `output/privacy/`).
