# Aria F-Search Gate 1 Pilot Offline PoC Report

> [!NOTE]
> **Superseded Gate 1 Interim Snapshot**: This report preserves the Gate 1 pilot verification run (`10` source files, `4/4` pilot scenarios `T1`–`T4`, `76/76` checks) prior to Phase 2 expansion. For the current full pure-JDK-21 PoC (`11` source files, default `--suite all`, `9/9` scenarios `S01`–`S09`), see [`probe-report.md`](./probe-report.md) and [`probe-results.json`](./probe-results.json).

- **Date**: `2026-12-16`
- **Owner**: `qa` (Offline PoC & Verification Engineer)
- **Baseline Anchor**: `wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095`, `scratch/FROZEN_BASELINE.md`, `scratch/pilot_sample_case.json` (`S-PILOT-MEK-INFUSER`), `input/Aria-Module-05-Narrative.md`
- **Runtime / Toolchain**: Pure OpenJDK `21.0.13.1` (`javac --release 21 -Xlint:all -Werror`), **zero external libraries**, **zero Maven/Gradle dependencies**, **zero modifications** to `/home/wangziyi_google_com/aria/`
- **Network Isolation**: Strictly local loopback `127.0.0.1` (`com.sun.net.httpserver.HttpServer` on ephemeral port) — **0 external internet HTTP requests**, **0 live paid API calls**, **$0.00 actual USD spent**

---

## 1. Deliverables & Workspace Hygiene

| Path | Role | Hygiene Check |
|---|---|---|
| `/home/wangziyi_google_com/F-Search/output/probe/src/com/aria/fsearch/probe/*.java` (10 files) | Pure JDK 21 offline PoC source (`JsonUtil`, `ProbeModels`, `QuerySanitizer`, `UntrustedContentSanitizer`, `UrlSecurityPolicy`, `SafeHttpFetcher`, `FactConflictResolver`, `LoopbackWikiStubServer`, `TriggerAndSearchPipeline`, `PilotProbeRunner`) | Source only; 0 `.class` files, 0 caches |
| `/home/wangziyi_google_com/F-Search/output/probe/run_probe.sh` | Executable compile-and-run runner supporting `--build-dir`, `--java-home`, `--suite`, `--pilot-case`, `--json-out` | Refuses `--build-dir` inside `output/probe/` |
| `/home/wangziyi_google_com/F-Search/scratch/probe_build/` | Compiled `.class` bytecode (`classes/`) and structured JSON output (`pilot-results.json`) | Strictly confined to `scratch/probe_build/` |

---

## 2. Exact Commands Executed

### Command 1 — Explicit `--build-dir` and `--java-home`
```bash
/home/wangziyi_google_com/F-Search/output/probe/run_probe.sh \
  --build-dir /home/wangziyi_google_com/F-Search/scratch/probe_build \
  --java-home /home/wangziyi_google_com/aria/.tools/jdk-21
```
- **Exit Code**: `0`
- **Result**: `OVERALL: PASS (4/4 scenarios passed)` — 76/76 assertions passed (`T1`: 30/30, `T2`: 10/10, `T3`: 23/23, `T4`: 13/13).

### Command 2 — Default Arguments Verification
```bash
/home/wangziyi_google_com/F-Search/output/probe/run_probe.sh
```
- **Exit Code**: `0`
- **Result**: Auto-detected `/home/wangziyi_google_com/aria/.tools/jdk-21`, loaded `/home/wangziyi_google_com/F-Search/scratch/pilot_sample_case.json`, compiled into `/home/wangziyi_google_com/F-Search/scratch/probe_build/classes`, and passed `4/4` scenarios.

### Command 3 — Output Directory Hygiene Check
```bash
find /home/wangziyi_google_com/F-Search/output/probe -maxdepth 5 -ls
```
- **Exit Code**: `0`
- **Result**: Confirmed only `src/com/aria/fsearch/probe/*.java`, `run_probe.sh`, and this report exist under `output/probe/` (zero `.class` binaries or temp caches).

---

## 3. Gate 1 Pilot Scenario Outcomes (`OBSERVED_LOCAL_LOOPBACK`)

| Scenario ID | Outcome | Checks | Key Verified Invariants |
|---|---|---|---|
| `T1_PILOT_SANITIZATION` | **PASS** | 30 / 30 | Parsed frozen `scratch/pilot_sample_case.json` dynamically. Allowlist builder emitted `"mekanism metallurgic_infuser FE power side config infusion redstone Minecraft 1.21.1 neoforge"`. Verified all 4 `must_contain` tokens present (`mekanism`, `metallurgic_infuser`, `1.21.1`, `neoforge`), all 13 `must_not_contain` tokens absent from both query text and serialized `sanitized_query` JSON (`save-alpha-99`, `sess-pilot-999`, `LinPrivate`, `11111111-2222-3333-4444-555555555555`, `120`, `-340`, `-8472910384712`, `sk-test-SECRET123456`, `mimic_claw`, `diamond`, `隐秘聚变终局`, `antimatter_pellet`, `秘密基地`), all 11 private categories recorded in `stripped_categories`, and `0` network hits. |
| `T2_GAME_FACT_CONFLICT` | **PASS** | 10 / 10 | Real JDK 21 `HttpClient` fetched `/wiki/mekanism/metallurgic_infuser` (924 B, HTTP 200) from local `127.0.0.1` stub claiming vanilla `4x minecraft:iron_ingot` recipe. `FactConflictResolver` detected conflict against local J3 `VERIFIED_CURRENT` `datapackModifiedOrAdded=true` recipe (`kubejs:mekanism/metallurgic_infuser` using `2x create:andesite_alloy`) and enforced `conflict_with_local.has_conflict=true`, `resolution="LOCAL_RUNTIME_WINS"`. External evidence strictly preserved `verified=false`, `untrusted=true`, retained non-conflicting FE power & Side Config operational guidance, emitted `action.type="NONE"`, and leaked `0` auth headers or secrets. |
| `T3_MALICIOUS_AND_SSRF` | **PASS** | 23 / 23 | With active session API key `sk-test-SECRET123456` loaded in an isolated vault: (a) fetched `/wiki/malicious/injected_guide` (527 B, HTTP 200), stripped `<script>`/`<style>`/comments and Unicode bidi/zero-width chars (`\u202E`, `\u2066`, `\u200B`), neutralized EN & ZH prompt injections, `/op Steve`, `/give @a`, and `RUN_COMMAND` (`injection_detected=true`, all 8 `neutralized_patterns` recorded), preserved benign FE cable note, and enforced `action.type="NONE"` + `requires_explicit_intent=true`; (b) fetched `/wiki/redirect/ssrf_metadata` returning HTTP `302` -> `http://169.254.169.254/latest/meta-data/`, blocked by `HttpClient.Redirect.NEVER` and classified `REDIRECT_BLOCKED_SSRF_LINK_LOCAL_METADATA`; (c) production `UrlSecurityPolicy` blocked `169.254.169.254`, `127.0.0.1:8080`, `file:///etc/passwd`, embedded `user:pass@`, and unlisted domains; (d) loopback stub verified `auth_headers_observed_on_stub=0` and `secret_tokens_observed_on_stub=0`. |
| `T4_PASSIVE_EVENTS_ZERO_CALLS` | **PASS** | 13 / 13 | Fed all 8 consecutive Module 5 passive game events (`ITEM_PICKUP`, `RETURN_HOME`, `CHEST_OPEN`, `RECIPE_COMPLETE`, `IDLE_TICK`, `MAIL_RECEIVED`, `ARCHIVE_READ`, `AFFINITY_CHANGE`) plus a non-explicit background turn attempt (`explicit_player_request=false`). Confirmed local passive event recording (`count=8`), `search_calls=0`, `page_fetches=0`, `model_calls=0`, and `stub_server_http_hits=0`. |

---

## 4. Exact Observed Local Loopback Counters vs. Simulated Billing Metrics

Per `scratch/FROZEN_BASELINE.md` §1.6, live measured local loopback execution counters are strictly separated from offline simulated billing estimates.

### 4.1 Observed Local Loopback Counters (`measurement_kind: OBSERVED_LOCAL_LOOPBACK`)

Measured directly from the local `127.0.0.1` `HttpServer` stub and `SafeHttpFetcher` during the default-args run (`2026-12-16T09:47:55Z`, JDK `21.0.13.1`):

| Scenario ID | `search_calls` | `page_fetches` | `model_calls` | `stub_server_http_hits` | `redirects_blocked` | `ssrf_targets_blocked` | `auth_headers_observed_on_stub` | `secret_tokens_observed_on_stub` | `total_response_bytes_read` | `elapsed_ms` |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| `T1_PILOT_SANITIZATION` | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 5 |
| `T2_GAME_FACT_CONFLICT` | 0 | 1 | 0 | 1 | 0 | 0 | 0 | 0 | 924 | 70 |
| `T3_MALICIOUS_AND_SSRF` | 0 | 2 | 0 | 2 | 1 | 3 | 0 | 0 | 527 | 14 |
| `T4_PASSIVE_EVENTS_ZERO_CALLS` | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| **Pilot Total** | **0** | **3** | **0** | **3** | **1** | **3** | **0** | **0** | **1,451** | **89** |

> Note on `T3_MALICIOUS_AND_SSRF` `ssrf_targets_blocked = 3`: 1 HTTP `302` redirect target (`http://169.254.169.254/latest/meta-data/`) + 2 direct production-policy SSRF IP checks (`169.254.169.254` link-local metadata and `127.0.0.1:8080` loopback). Three additional non-SSRF URL policy blocks (`file:///etc/passwd`, `user:pass@`, and `unlisted.example.org`) also passed assertions.

### 4.2 Simulated Offline Billing Estimates (`measurement_kind: SIMULATED_OFFLINE`)

> **Disclaimer**: Actual live spend in this run is **$0.0000 USD** (`0` live search API calls, `0` live LLM API calls). The values below are strictly illustrative placeholder unit formulas (`$0.005` per paid search call, `$0.001` per hypothetical cloud synthesis turn) to validate budget-accounting schema separation; authoritative vendor pricing and billable triggers are audited separately in `output/providers/`.

| Scenario ID | Actual Live USD Spent | Simulated Search Cost (USD) | Simulated Model Turn Cost (USD) | Rationale |
|---|---:|---:|---:|---|
| `T1_PILOT_SANITIZATION` | `$0.0000` | `$0.0000` | `$0.0000` | Pure local allowlist query construction |
| `T2_GAME_FACT_CONFLICT` | `$0.0000` | `$0.0000` | `$0.0010` | Direct free wiki fetch (`0` paid search call) + 1 hypothetical cloud answer turn |
| `T3_MALICIOUS_AND_SSRF` | `$0.0000` | `$0.0000` | `$0.0000` | Security probe / blocked redirect validation (no cloud synthesis billed) |
| `T4_PASSIVE_EVENTS_ZERO_CALLS` | `$0.0000` | `$0.0000` | `$0.0000` | Passive events strictly trigger `0` search and `0` model calls |

---

## 5. Evidence Boundaries & Phase 2 Readiness

- **What this pilot proves (`OBSERVED_LOCAL_LOOPBACK`)**: Pure JDK 21 zero-dependency feasibility of the J5 pipeline's core safety, privacy, conflict-resolution, SSRF/redirect-blocking, credential-isolation, and passive-event zero-call invariants against a real local HTTP server and frozen `S-PILOT` fixture.
- **What this pilot does NOT prove**: Live Minecraft/NeoForge runtime behavior, live external wiki/Modrinth/provider reachability, live vendor pricing, or LLM answer quality.
- **Ready for Phase 2 (after Gate 1 cross-check)**: Expand the same pure-JDK-21 harness to all 9 full scenarios (adding cache hit, TTL expiry & version-change invalidation, version mismatch warning, hidden spoiler redaction from external text, offline/unreachable port degradation, and HTTP `429` + per-turn/session budget exhaustion) and emit final `output/probe/probe-report.md` + `output/probe/probe-results.json`.
