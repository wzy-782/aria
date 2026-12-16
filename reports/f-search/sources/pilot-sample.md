# Aria F-Search (J5) — Gate 1 Pilot Source Ecosystem & Matching Audit

- **Role**: `sources` (Source Ecosystem & Matching Researcher)
- **Batch / Gate**: `F-Search` (`J5` 互联网攻略检索可行性研究) — **Gate 1 Pilot Vertical Slice**
- **Verification Date**: `2026-12-16`
- **Repository Baseline (Read-Only)**: `wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095` (`docs/j3_contract.md`, `docs/integrations.md`, `KnowledgeEvidenceBundle.java`)
- **Frozen Pilot Anchor**: `S-PILOT-MEK-INFUSER` (`scratch/pilot_sample_case.json`) — Minecraft `1.21.1`, `neoforge` `21.1.268`, player locale `zh_cn`, `mekanism` `10.7.19` (`mekanism:metallurgic_infuser`), local KubeJS datapack override `kubejs:mekanism/metallurgic_infuser`.

> **Evidence Classification Discipline**
> - **Documented**: Verified from official vendor/platform documentation or primary public web pages retrieved on `2026-12-16` (URLs cited explicitly).
> - **Observed**: Directly read from frozen local baseline files in `scratch/repo/` and `scratch/pilot_sample_case.json`.
> - **Simulated**: Illustrative offline matching trace, zh-CN response blueprint, and schema-compliant `external_evidence` JSON fixture for `S-PILOT` (zero live external HTTP requests or paid API calls were executed by Aria code).
> - **`UNKNOWN`**: Undocumented in retrieved official docs or unverified without a live HTTP probe; never guessed, extrapolated, or silently upgraded to verified truth.
>
> **Compliance & Non-Bypass Invariant**: Aria strictly uses documented public APIs and public web pages with honest `User-Agent` identification. It MUST NEVER bypass Cloudflare/WAF/JS challenges, CAPTCHAs, rate limits, or robots/access controls, and MUST NEVER forward player API keys, save IDs, coordinates, private chats, full inventories, or hidden progression externally.

---

## 1. Explicit Architectural Separation: `METADATA` vs. `GUIDE_BODY` vs. `SEARCH_SNIPPET`

A core design risk in modded Minecraft search is conflating **mod-distribution platform metadata** (which answers *"which exact mod/version is this, and where is its official wiki?"*) with **operational gameplay guides** (which answer *"how do I wire FE power and configure infusion side I/O on this machine?"*). In J5 (`FROZEN_BASELINE.md` §3.2), Aria strictly separates three `source_kind` classes:

| Dimension | `METADATA` (Project Metadata) | `GUIDE_BODY` (Gameplay Guide Body) | `SEARCH_SNIPPET` (Search Preview) |
|---|---|---|---|
| **Pilot Examples** | Modrinth API v2 (`GET /v2/project/{id\|slug}`, `/version`, `/members`, `/version_files`) | Mekanism Official Wiki (`wiki.aidancbrady.com/wiki/Metallurgic_Infuser`), Official Minecraft Wiki (`minecraft.wiki`, `zh.minecraft.wiki`) | MediaWiki `action=query&list=search` snippets, provider native search snippets |
| **Typical `source_tier`** | `PLATFORM_METADATA` | `OFFICIAL_MOD_DOC`, `COMMUNITY_WIKI` | `COMMUNITY_WIKI`, `PROVIDER_NATIVE_SEARCH`, `EXTERNAL_SEARCH_API` |
| **Primary Role in J5** | Canonical mod identity disambiguation (JAR hash / slug / authors), exact MC+loader+mod version check, verified discovery of `wiki_url` / `source_url` / `changelog` | Machine mechanics, power/fluid/chemical I/O, GUI tabs, progression tips, vanilla rules missing from local J3 `RecipeManager` | Candidate page/URL discovery before deciding whether to fetch a bounded `GUIDE_BODY` |
| **Why It Cannot Replace the Other** | Rarely contains per-machine operational steps; even Modrinth's `project.body` is high-level marketing/overview Markdown, not a structured machine manual | Frequently lacks exact `mc_version` + `loader` + `mod_version` stamps, mixes legacy versions (e.g. v9/v10), and describes **vanilla** mod recipes that modpacks override | Truncated, lacks full context/version disclaimers, high risk of misleading partial recipe claims |
| **Authority vs. Local J3** | **Subordinate** to live loaded mod list & J3 runtime (`verified=false`, `untrusted=true`) | **Strictly Subordinate** to live J3 `VERIFIED_CURRENT` facts & datapack/KubeJS overrides (`LOCAL_RUNTIME_WINS`; `verified=false`, `untrusted=true`) | **Lowest** (`verified=false`, `untrusted=true`; never cite a recipe from a snippet alone) |
| **ToS / Privacy Sensitivity** | Modrinth ToS prohibits AI model training on platform data -> prefer structured link/version fields over dumping prose `body` into cloud prompts | Wiki prose carries CC BY-NC-SA / site copyright + prompt-injection risk -> bounded sanitized excerpts only, never bulk-crawl or bundle | Must still pass untrusted-text sanitization before entering LLM context |
| **Recommended Cache Policy** | Long TTL (`24h–7d`), keyed by `(mod_id, jar_sha512_or_version, mc_version, loader)`, invalidated on `modpack_fingerprint` change | Medium TTL (`24h–72h`), keyed by `(host, canonical_page, lang, mod_version_bucket)`, invalidated on mod major/minor version change or explicit reload | Short TTL (`1h–6h`), keyed by normalized sanitized query hash |

> **Rule for Modrinth `project.body`**: Although `GET /v2/project/{id|slug}` returns a Markdown `body` field, Aria classifies Modrinth responses as **`METADATA`**. The `body` field is used only as a last-resort local fallback for link extraction (if `wiki_url` is null) and MUST NOT be treated as authoritative per-machine documentation or dumped verbatim into cloud prompts.

---

## 2. Gate 1 Pilot Source Audits

### 2.1 Modrinth (`api.modrinth.com/v2`) — `PLATFORM_METADATA` / `METADATA`

| Attribute | Verified Detail | Classification | Source URL & Verification Date |
|---|---|---|---|
| **Base URL & Protocol** | `https://api.modrinth.com/v2` (HTTPS JSON REST API) | **Documented** | `https://docs.modrinth.com/api/` (`2026-12-16`) |
| **Key Read-Only Endpoints** | `GET /v2/search` (faceted search: `categories`, `versions`, `project_type`); `GET /v2/project/{id\|slug}` (`body`, `wiki_url`, `source_url`, `issues_url`, `license`, `loaders`, `game_versions`, `team`); `GET /v2/project/{id\|slug}/version`; `GET /v2/project/{id\|slug}/members`; `GET /v2/version_file/{hash}` & `POST /v2/version_files` (bulk `sha1`/`sha512` hash lookup) | **Documented** | `https://docs.modrinth.com/api/`, `https://docs.modrinth.com/api/operations/getproject/` (`2026-12-16`) |
| **Authentication Policy** | **No auth token required** for public read-only endpoints (`search`, `project`, `version`, `members`, `version_files`). `Authorization` header (PAT `mrp_...` or OAuth2) is required only for write operations or private user data. **100% compatible with Aria's single-key goal (zero extra player keys).** | **Documented** | `https://docs.modrinth.com/api/` (`2026-12-16`) |
| **User-Agent Rules** | **Mandatory project-identifying (yet strictly player-anonymous) `User-Agent`**. Generic library agents (e.g., `okhttp/4.9.3`, `python-requests/...`, default JDK `Java-http-client/...`) risk blocking. Recommended format: `github_user/project/version (contact_url_or_email)`, e.g. `wzy-782/aria-companion/1.5.0 (https://github.com/wzy-782/aria)`. Must NEVER include `player_name`, `player_uuid`, `save_id`, OS username, or host fingerprint. | **Documented** | `https://docs.modrinth.com/api/` (`2026-12-16`) |
| **Rate Limits** | **300 requests / minute** per IP address (identical for anonymous and authenticated requests). Response headers: `X-Ratelimit-Limit`, `X-Ratelimit-Remaining`, `X-Ratelimit-Reset` (seconds to window reset). Batch endpoints (`POST /v2/version_files`) explicitly recommended over per-mod request loops. | **Documented** | `https://docs.modrinth.com/api/` (`2026-12-16`) |
| **License & Terms of Use** | Modrinth grants a limited, non-exclusive, non-sublicensable, revocable **API License** to query/display UGC in external apps compliant with ToS and Content Rules. **Explicit AI Training Ban**: prohibits using any data/content/materials from Modrinth *"to train, develop, or improve any artificial intelligence or machine learning models."* Individual mods retain their own licenses (Mekanism = **MIT License**); Modrinth backend `labrinth` is AGPL-3.0. | **Documented** | `https://modrinth.com/legal/terms`, `https://modrinth.com/mod/mekanism` (`2026-12-16`) |
| **Pilot Target (`mekanism`)** | Slug `mekanism` (internal project ID `Ce6I4WUE`), release `10.7.19.85` targets MC `1.21.1` on `NeoForge`; links verified: `wiki_url` = `https://wiki.aidancbrady.com/`, `source_url` = `https://github.com/mekanism/Mekanism`, `issues_url` = `https://github.com/mekanism/Mekanism/issues`, license = `MIT`, authors = Mekanism Organization (originally `aidancbrady`). | **Documented** | `https://modrinth.com/mod/mekanism` (`2026-12-16`) |
| **Caching & Citations** | **Cache**: Ephemeral client-side cache keyed by `(project_id_or_hash, mc_version, loader, mod_version)`, TTL `24h–7d`, invalidated immediately when `modpack_fingerprint` changes. Respect `X-Ratelimit-Remaining <= 10` backoff. **Citation**: `Modrinth 项目元数据（Mekanism 10.7.19 / MC 1.21.1 NeoForge）` + `https://modrinth.com/mod/mekanism`. | **Simulated (Policy Design)** | Derived from `docs.modrinth.com` & `FROZEN_BASELINE.md` §3.2 (`2026-12-16`) |
| **AI-Training Compliance Guard** | Aria uses Modrinth strictly for **inference-time metadata resolution** (link/version routing), never logs Modrinth content into training datasets, and recommends keeping Modrinth fields local to the Java resolver (passing only verified canonical IDs/URLs, or using zero-training API endpoints only). | **Documented (ToS Constraint) + Design Policy** | `https://modrinth.com/legal/terms` (`2026-12-16`) |
| **Explicit `UNKNOWN`s** | 1. Exact HTTP `Cache-Control` / `ETag` / `If-None-Match` (`304 Not Modified`) headers returned by `api.modrinth.com/v2` (`UNKNOWN` — not stated in retrieved docs, no live probe).<br>2. Exact JSON error body schema on `HTTP 429` beyond `X-Ratelimit-Reset` (`UNKNOWN`).<br>3. Whether Modrinth considers passing small metadata fields in third-party LLM inference prompts compliant when the LLM provider disclaims training on API traffic (`UNKNOWN` legal interpretation — mitigate by consuming Modrinth metadata strictly inside local Java routing!). | **`UNKNOWN`** | Requires live non-intrusive probe & legal review in J5 (`2026-12-16`) |

---

### 2.2 Official Minecraft Wiki (`minecraft.wiki` & `zh.minecraft.wiki`) — `COMMUNITY_WIKI` / `GUIDE_BODY` (Vanilla Only)

| Attribute | Verified Detail | Classification | Source URL & Verification Date |
|---|---|---|---|
| **Scope Boundary (CRITICAL)** | Independent official community Minecraft Wiki hosted by **Weird Gloop** (forked from Fandom in Sep 2023). Covers **Vanilla Minecraft (`minecraft:*`) ONLY** (vanilla blocks/items, redstone, smelting, official Mojang ZH-CN names). **Does NOT host Mekanism or third-party mod guides.** In `S-PILOT`, it MUST NOT be queried for `mekanism:metallurgic_infuser` mechanics; it is eligible ONLY for vanilla components (e.g. `minecraft:redstone` or `minecraft:furnace` official ZH-CN terminology). | **Documented** | `https://minecraft.wiki/`, `https://zh.minecraft.wiki/`, `https://weirdgloop.org/` (`2026-12-16`) |
| **API & Public Docs Access** | MediaWiki Action API: `https://minecraft.wiki/api.php` and `https://zh.minecraft.wiki/api.php`. Standard read-only queries: `action=query&list=search&format=json`, `action=query&prop=extracts\|revisions\|langlinks&lllang=zh&redirects=1&format=json`, with `maxlag=5`. Using server-side `redirects=1` resolves wiki page-title redirects inside JSON while keeping `HttpClient.Redirect.NEVER` strict (zero HTTP 3xx following). MediaWiki REST entry point `rest.php` exists in MediaWiki core, though exact Weird Gloop enabled routes are unprobed (`UNKNOWN`). | **Documented** | `https://www.mediawiki.org/wiki/API:Etiquette`, `https://minecraft.wiki/api.php`, `https://zh.minecraft.wiki/api.php` (`2026-12-16`) |
| **Authentication & User-Agent** | **No API key required** for public reads (zero extra player auth). MediaWiki `API:Etiquette` mandates a descriptive `User-Agent` with tool name, version, and contact URL/email, plus `Accept-Encoding: gzip`; blank or default HTTP client strings risk immediate IP block. | **Documented** | `https://www.mediawiki.org/wiki/API:Etiquette` (`2026-12-16`) |
| **Rate Limits & Anti-Scraper Reality** | MediaWiki etiquette mandates **sequential requests** (1 in-flight at a time, batch titles with `|`, honor `maxlag=5` and `Retry-After`). Weird Gloop publicly documents severe infrastructure strain from aggressive AI scrapers and uses **Cloudflare** edge mitigation + dynamic anti-bot challenges. **Aria Hard Rule**: NEVER bypass Cloudflare/JS/CAPTCHA gates, rotate IPs, or spoof browser/crawler headers; on `HTTP 403`/`429` or challenge HTML, abort immediately and degrade (`DEGRADE_RATE_LIMITED` / `DEGRADE_OFFLINE`). | **Documented** | `https://www.mediawiki.org/wiki/API:Etiquette`, `https://weirdgloop.org/` (`2026-12-16`) |
| **License & Attribution** | Community text and licensable graphics on Minecraft Wiki (`Minecraft Wiki:Copyrights` / `Minecraft Wiki:著作权`) are documented under **CC BY-NC-SA 3.0** (Attribution-NonCommercial-ShareAlike 3.0 Unported); Minecraft textures, names, and assets remain **Mojang Studios / Microsoft** IP. **Product Implication**: Because of **NC (NonCommercial)** and **SA (ShareAlike)**, Aria MUST NOT bundle offline wiki mirrors inside the mod JAR, MUST use on-demand ephemeral caching + brief attributed excerpts only, and MUST display title + canonical URL + license notice in citations. | **Documented (with live-footer caveat below)** | `https://minecraft.wiki/w/Minecraft_Wiki:Copyrights`, `https://zh.minecraft.wiki/w/Minecraft_Wiki:%E8%91%97%E4%BD%9C%E6%9D%83`, `https://weirdgloop.org/` (`2026-12-16`) |
| **Caching & Citations** | **Cache**: Bounded local ephemeral cache keyed by `(domain, normalized_title, lang)`, TTL `72h` (vanilla mechanics change slowly between MC patches), invalidated on MC version upgrade. **Citation**: `Minecraft Wiki（中文）· 条目名（CC BY-NC-SA 3.0）` + exact `https://zh.minecraft.wiki/w/...` or `https://minecraft.wiki/w/...` URL. | **Simulated (Policy Design)** | Derived from `API:Etiquette` & `FROZEN_BASELINE.md` §3.2 (`2026-12-16`) |
| **Explicit `UNKNOWN`s** | 1. Exact numeric per-IP rate limit (req/min) enforced by Weird Gloop / Cloudflare on `minecraft.wiki/api.php` and `zh.minecraft.wiki/api.php` (`UNKNOWN`).<br>2. Whether JDK 21 `java.net.http.HttpClient` TLS fingerprint passes Cloudflare edge checks on `minecraft.wiki/api.php` without triggering a JS/bot challenge (`UNKNOWN` — requires clean single-request live test in J5; if blocked, do NOT bypass).<br>3. Exact `rest.php` endpoint availability and `ETag`/`Cache-Control` headers (`UNKNOWN`).<br>4. Live HTML footer confirmation on `https://minecraft.wiki/w/Minecraft_Wiki:Copyrights` verifying whether Weird Gloop kept `CC BY-NC-SA 3.0` verbatim without later license updates (`UNKNOWN` — search grounding partly cited pre-fork Fandom copyright mirrors; confirm directly before any commercial Aria release). | **`UNKNOWN`** | No live probe executed in offline F-Search batch (`2026-12-16`) |

---

### 2.3 Mekanism Official Docs / Wiki (`wiki.aidancbrady.com` & `github.com/mekanism/Mekanism`) — `OFFICIAL_MOD_DOC` / `GUIDE_BODY`

| Attribute | Verified Detail | Classification | Source URL & Verification Date |
|---|---|---|---|
| **Official Documentation Surfaces** | 1. **Official Mekanism Wiki**: `https://wiki.aidancbrady.com/` (linked directly as `wiki_url` from `modrinth.com/mod/mekanism`; target page `https://wiki.aidancbrady.com/wiki/Metallurgic_Infuser`, plus `Tutorials/Getting_Started`, `From_A_To_Z`).<br>2. **Official GitHub Repo & Wiki**: `https://github.com/mekanism/Mekanism` (source, README, releases) and `https://github.com/mekanism/Mekanism/wiki` (developer JSON/datapack syntax, registry objects, recipe schemas). | **Documented** | `https://modrinth.com/mod/mekanism`, `https://wiki.aidancbrady.com/wiki/Metallurgic_Infuser`, `https://github.com/mekanism/Mekanism`, `https://github.com/mekanism/Mekanism/wiki` (`2026-12-16`) |
| **Access Protocol & Auth** | `wiki.aidancbrady.com` runs on **MediaWiki** (public read-only HTTPS; no API key required; documented MediaWiki endpoint pattern `/w/api.php`). GitHub README/Wiki are public HTTPS read-only (no key required for basic raw/web reads, subject to GitHub rate limits — detailed GitHub audit deferred to Phase 2). | **Documented** | `https://wiki.aidancbrady.com/`, `https://github.com/mekanism/Mekanism` (`2026-12-16`) |
| **Verified Gameplay Content (`Metallurgic_Infuser`)** | Documents: (a) **Vanilla crafting recipe** (`4x Iron Ingot + 2x Furnace + 2x Redstone Dust + 1x Osmium Ingot`) — **conflicts with `S-PILOT` KubeJS override!**; (b) **Power**: Forge Energy (`FE`), typically `20 FE/t`, accepts adjacent generators (e.g. Heat Generator), Energy Cubes, Universal Cables, or Redstone in energy slot; (c) **GUI Slots**: Red primary Input slot (e.g. Iron/Osmium/Copper), Purple Extra/Infusion slot (Redstone/Carbon/Diamond/Obsidian), Blue Output slot, Energy slot/buffer; (d) **Side Configuration Tab**: per-face I/O color mapping, **Auto-Eject** toggle, Configurator tool; (e) **Redstone Control Tab**: Disabled / High / Low. | **Documented** | `https://wiki.aidancbrady.com/wiki/Metallurgic_Infuser` (`2026-12-16`) |
| **Version Drift & Staleness Audit (CRITICAL for `1.21.1` / `10.7.19`)** | `wiki.aidancbrady.com` mixes v9/v10 articles (e.g., mentions Mekanism v9 Factory upgrades) without a guaranteed `1.21.1` / `10.7.19` version tag on the page. Meanwhile, Mekanism `10.6`–`10.7` (MC `1.21.1` NeoForge) refactored internal infuse/gas/slurry handlers into unified **chemicals** (`mekanism:metallurgic_infusing` JSON uses `item_input` + `chemical_input`, deprecating legacy item-to-gas conversion pathways). Therefore, while core player-facing GUI concepts (FE power, Redstone infusion slot, Side Config tab) remain broadly relevant, the article CANNOT be scored `EXACT` for `10.7.19` and must carry an explicit version-uncertainty marker (`match_level: "UNKNOWN"` when unstamped). | **Documented** | `https://wiki.aidancbrady.com/wiki/Metallurgic_Infuser`, `https://github.com/mekanism/Mekanism`, `https://modrinth.com/mod/mekanism` (`2026-12-16`) |
| **License & Attribution** | Mekanism **source code** is **MIT License** (copyright Aidan C. Brady / Mekanism team). However, `wiki.aidancbrady.com` **wiki prose license** is **`UNKNOWN`** (no explicit CC license page verified in retrieved results). Conservative compliance policy: treat wiki prose as copyrighted/all-rights-reserved — extract minimal factual summaries only, never bulk-mirror or redistribute, always cite page title and full URL. | **Documented (Code MIT) + `UNKNOWN` (Wiki Prose License)** | `https://github.com/mekanism/Mekanism`, `https://modrinth.com/mod/mekanism` (`2026-12-16`) |
| **Rate Limits, Caching & Citations** | Server-side rate limit is `UNKNOWN`; Aria enforces a strict client-side polite floor: sequential `<= 1 req/sec`, max `1–2` page fetches per player turn, descriptive `User-Agent`, `Accept-Encoding: gzip`, no redirect following (`Redirect.NEVER`). Cache TTL `24h–72h`, invalidated on mod version change (`10.7.19` -> new version). Citation: `Mekanism 官方维基（wiki.aidancbrady.com · Metallurgic Infuser，版本未标注 10.7.19，仅供参考）` + canonical URL. | **Simulated (Policy Design) + `UNKNOWN` (Server Limits)** | Derived from `API:Etiquette` & `FROZEN_BASELINE.md` (`2026-12-16`) |
| **Explicit `UNKNOWN`s** | 1. Exact `wiki.aidancbrady.com` wiki text license (`UNKNOWN`).<br>2. Exact live MediaWiki API endpoint path (`/w/api.php` vs `/api.php`), `robots.txt` directives, `Cache-Control`/`ETag` headers, and WAF/Cloudflare status (`UNKNOWN`).<br>3. Exact server-side rate-limit threshold (`UNKNOWN`).<br>4. Exact last-revision timestamp and Mekanism version targeted by `wiki.aidancbrady.com/wiki/Metallurgic_Infuser` (`UNKNOWN`). | **`UNKNOWN`** | Requires clean live verification in J5 (`2026-12-16`) |

---

### 2.4 Pilot Source Comparison Matrix

| Source | `source_tier` | `source_kind` | Auth Needed? | Rate Limit | License / Key Constraint | `S-PILOT` Eligibility |
|---|---|---|---|---|---|---|
| **Modrinth API v2** (`api.modrinth.com/v2`) | `PLATFORM_METADATA` | `METADATA` | **No** (public reads); custom `User-Agent` mandatory | **300 req/min** (`X-Ratelimit-*`) | Revocable API license; **no AI training**; per-mod license (Mekanism = MIT) | **Step 1 Discovery**: verifies `mekanism` `10.7.19` (`1.21.1` NeoForge) -> resolves `wiki_url` (`wiki.aidancbrady.com`) |
| **Mekanism Official Wiki** (`wiki.aidancbrady.com`) | `OFFICIAL_MOD_DOC` | `GUIDE_BODY` | **No**; descriptive `User-Agent` | `UNKNOWN` (enforce client `<= 1 req/s`) | Mod code MIT; **wiki prose license `UNKNOWN`** (minimal excerpt + URL attribution only) | **Step 2 Primary Guide**: answers FE power, infusion slot & Side Config gaps; vanilla recipe **rejected** by local KubeJS override |
| **Minecraft Wiki** (`minecraft.wiki` / `zh.minecraft.wiki`) | `COMMUNITY_WIKI` | `GUIDE_BODY` | **No**; MediaWiki `User-Agent` mandatory | `UNKNOWN` (MediaWiki sequential + `maxlag=5`; Weird Gloop Cloudflare active — **never bypass**) | **CC BY-NC-SA 3.0** (live footer re-verify `UNKNOWN`); Mojang IP separate; no commercial/bundle redistribution | **Excluded for Mekanism machine mechanics** (vanilla-only scope); optional fallback for vanilla `minecraft:redstone` ZH-CN terminology only |

---

## 3. Concrete Matching Rules Applied End-to-End to `S-PILOT`

All external lookups strictly receive the **sanitized allowlist query** (from `privacy`'s outbound query builder) containing ONLY public technical identifiers (`mod_id`, `mod_version`, `mc_version`, `loader`, public item ID/path, public topic tokens). None of `S-PILOT`'s `private_context_never_export` fields (`save-alpha-99`, `LinPrivate`, UUID, coords `(120, 64, -340)`, seed, `sk-test-SECRET123456`, unrelated backpack items `diamond`/`mimic_claw`, private chat, `ftbquests:secret_endgame_reactor` / `antimatter_pellet`, unopened loot containers) ever enter the matching layer.

### 3.1 Six-Stage Deterministic Matching Pipeline

1. **Stage 1 — Subject Namespace & Scope Routing**:
   - Inspect `local_j3_evidence.resolved_subject_id` (`mekanism:metallurgic_infuser`).
   - Extract `namespace = "mekanism"`, `path = "metallurgic_infuser"`.
   - **Rule**:
     - If `namespace == "minecraft"` -> route directly to `zh.minecraft.wiki` / `minecraft.wiki` (skip Modrinth mod discovery).
     - If `namespace != "minecraft"` -> **exclude** `minecraft.wiki` / `zh.minecraft.wiki` from primary machine-mechanics lookup (prevents vanilla-wiki misses/hallucinations) and enter Modded Identity Resolution (Stage 2).

2. **Stage 2 — Mod Identity Disambiguation (`Local Mod Metadata -> Modrinth METADATA`)**:
   - Local observed signals from `S-PILOT` `installed_mods[0]`:
     - `mod_id`: `"mekanism"`, `display_name`: `"Mekanism"`, `version`: `"10.7.19"`
     - `authors`: `["bradyaidanc", "pupnewfster", "thiakil"]`
     - `homepage_url`: `"https://aidancbrady.com/mekanism/"`, `source_url`: `"https://github.com/mekanism/Mekanism"`, `issue_tracker_url`: `"https://github.com/mekanism/Mekanism/issues"`
     - `runtime`: `mc_version = "1.21.1"`, `loader = "neoforge"` (`21.1.268`)
   - **Deterministic Disambiguation Precedence** (stops at first unambiguous match):
     1. **Tier A (Cryptographic Hash — Exact)**: If local mod JAR SHA-512/SHA-1 is available, query `POST /v2/version_files` -> returns exact `project_id` + `version_id` with zero homonym risk.
     2. **Tier B (Exact Repo/Homepage + Slug Cross-Check)**: Query `GET /v2/project/mekanism` -> verify `source_url` matches `https://github.com/mekanism/Mekanism` (case-insensitive normalized) OR `issues_url` matches `https://github.com/mekanism/Mekanism/issues` OR team members (`/members`) overlap with local `authors` (`bradyaidanc` / `aidancbrady`, `pupnewfster`, `thiakil`).
     3. **Tier C (Faceted Search Fallback)**: `GET /v2/search?query=Mekanism&facets=[["project_type:mod"],["versions:1.21.1"],["categories:neoforge"]]`, then require exact `source_url` or author-overlap verification before accepting.
   - **Homonym & Addon Rejection Rule**: Reject sibling/addon projects (`mekanismgenerators`, `mekanismtools`, `mekanismadditions`, unofficial ports/forks) whenever `mod_id != "mekanism"` or `source_url` / `authors` fail exact cross-check.
   - **`S-PILOT` Outcome**: Resolves unambiguously to Modrinth project `mekanism` (`Ce6I4WUE`), matching version `10.7.19.85` (`game_versions: ["1.21.1"]`, `loaders: ["neoforge"]`), exposing verified `wiki_url = "https://wiki.aidancbrady.com/"`.

3. **Stage 3 — Official Guide Host Validation (Allowlist + Ownership Verification)**:
   - Before fetching any `wiki_url` returned by `METADATA`:
     - Enforce HTTPS-only, port 443, non-IP/non-loopback/non-link-local host, `HttpClient.Redirect.NEVER` (aligned with `OpenAiCompatibleCloudProvider` & `docs/integrations.md` §4.3).
     - Verify host trust: `wiki.aidancbrady.com` shares registered domain (`aidancbrady.com`) with local `installed_mods[0].homepage_url` (`https://aidancbrady.com/mekanism/`) AND is explicitly linked from verified Modrinth project `Ce6I4WUE` -> qualifies as `OFFICIAL_MOD_DOC` (subject to J5 domain allowlist / official-mod-doc policy).
     - **Reject** untrusted arbitrary links (URL shorteners, Discord invites, ad-monetized download mirrors, HTTP-only hosts).

4. **Stage 4 — Page & Topic Matching (`GUIDE_BODY` Retrieval)**:
   - Normalize item path `metallurgic_infuser` -> Title Case `"Metallurgic Infuser"`.
   - Keep exact patch version (`10.7.19`) inside structured `version_match` and Modrinth `/version` filtering rather than stuffing `.19` into `public_query_text` (prevents zero-hit wiki searches where pages omit patch numbers).
   - Combine with public J3 insufficiency tags (`energy_fe_input`, `infuse_type_chemical_buffer`, `side_io_configuration`) -> bounded lookup targeting `https://wiki.aidancbrady.com/wiki/Metallurgic_Infuser` (preferring MediaWiki `action=query&titles=Metallurgic_Infuser&redirects=1&format=json` if `/w/api.php` is live-verified so `HttpClient.Redirect.NEVER` stays strict without HTTP 3xx exceptions, or single bounded HTTPS GET of the canonical wiki page).
   - Extract only sections relevant to the local gap (`Usage`, `Power`, `GUI / Slots`, `Side Config`, `Redstone Control`) within byte/character caps; pass all extracted text through `sanitize_untrusted_text` (HTML/script/bidi/prompt-injection neutralization) and spoiler redaction (`hidden_progression` keywords).

5. **Stage 5 — Loader & Version Compatibility Scoring (`version_match.match_level`)**:

   | `match_level` | Exact Criteria | Presentation & Weight Rule |
   |---|---|---|
   | **`EXACT`** | External source explicitly declares matching `mc_version` (`1.21.1`), matching `loader` (`neoforge`), AND matching mod minor series (`10.7.x` or `10.7.19`). | Highest external confidence (still `verified=false`, `untrusted=true`). |
   | **`MINOR_COMPAT`** | Same mod major generation (`10.x`) and compatible MC era (`1.20.x–1.21.x`), OR explicitly states `1.21` without loader/patch specificity, with no known breaking mechanic inversion. | Usable for general operational guidance; MUST append version-drift caveat (e.g. Mekanism `10.6`/`10.7` unified chemical changes). |
   | **`MISMATCH`** | Explicitly targets an older/incompatible MC era (e.g. `1.12.2` Mekanism v9, `1.7.10`) OR incompatible loader-exclusive rewrite (e.g. Fabric-only fork with different energy API). | Strongly downgraded; MUST explicitly warn player that the source targets a different version and NOT claim compatibility. |
   | **`UNKNOWN`** | Source page declares **no** verifiable `mc_version`, `loader`, or exact `mod_version` (or version metadata could not be verified). | Conservative epistemic handling (`UNKNOWN` never silently upgraded to `EXACT`); warn player to confirm exact slots/tabs in-game. |

   - **`S-PILOT` Scoring Result**:
     - Modrinth Version Metadata (`ext-pilot-01`): `source_mc = "1.21.1"`, `source_loader = "neoforge"`, `source_mod_version = "10.7.19.85"` -> **`EXACT`**.
     - Mekanism Official Wiki Page (`ext-pilot-02`, `wiki.aidancbrady.com/wiki/Metallurgic_Infuser`): No confirmed `1.21.1` / `neoforge` / `10.7.19` version tag on the page (mixes v9+/v10 prose; predates or does not explicitly verify 10.7 chemical unification) -> `source_mc = "UNKNOWN"`, `source_loader = "UNKNOWN"`, `source_mod_version = "UNKNOWN"` -> **`UNKNOWN`**.

6. **Stage 6 — Fact Conflict Detection & Local Precedence Enforcement**:
   - Aligned with `docs/integrations.md` §4.1 & `docs/j3_contract.md` §2.1:
     1. Live J3 Runtime Datapack/KubeJS Override (`datapackModifiedOrAdded = true`, `VERIFIED_CURRENT`) — **Highest Authority**
     2. Live J3 Runtime Standard Recipe (`VERIFIED_CURRENT`)
     3. In-Game Guidebooks (when locally accessible in future adapters)
     4. External `OFFICIAL_MOD_DOC` (`wiki.aidancbrady.com`) — **Always `verified=false`, `untrusted=true`**
     5. External `PLATFORM_METADATA` (`api.modrinth.com`) — **Always `verified=false`, `untrusted=true`**
     6. External `COMMUNITY_WIKI` (`minecraft.wiki` / `zh.minecraft.wiki`) — **Always `verified=false`, `untrusted=true`**
   - **End-to-End Resolution on `S-PILOT`**:
     - **Claim A (Machine Crafting Recipe)**:
       - Local J3 (`kubejs:mekanism/metallurgic_infuser`, `datapackModifiedOrAdded=true`): `2x create:andesite_alloy + 2x minecraft:furnace + 2x minecraft:redstone + 1x mekanism:ingot_osmium`.
       - External Wiki (`wiki.aidancbrady.com/wiki/Metallurgic_Infuser`): `4x minecraft:iron_ingot + 2x minecraft:furnace + 2x minecraft:redstone + 1x mekanism:ingot_osmium`.
       - **Verdict**: `conflict_with_local.has_conflict = true`, `resolution = "LOCAL_RUNTIME_WINS"`. The wiki's vanilla iron-ingot recipe is **superseded and blocked** from being recommended as the pack's recipe.
     - **Claim B (Operational Mechanics — Power, Redstone Infusion, Side I/O)**:
       - Local J3 explicitly marks `energy_fe_input`, `infuse_type_chemical_buffer`, and `side_io_configuration` as `UNSUPPORTED`.
       - External Wiki supplies FE power connection (`20 FE/t`, generators/Energy Cubes/Universal Cables), GUI slots (Purple Extra/Infusion slot for Redstone, Red Input slot for Iron/Osmium, Blue Output slot), and Side Config / Auto-Eject / Redstone Control tabs.
       - **Verdict**: Accepted **strictly as unverified external operational reference** (`verified=false`, `untrusted=true`), never overriding any local recipe or inventory count, and paired with an explicit prompt for the player to confirm in the live machine GUI.

---

## 4. Cross-Language Retrieval & Simplified Chinese Answer Flow (`EN Doc -> zh-CN`)

In `S-PILOT`, `player_locale = "zh_cn"`, while Mekanism's primary official documentation (`wiki.aidancbrady.com` and Modrinth metadata) is in English (`en`). To avoid mistranslated item names ("金属注入器") or corrupted registry IDs, Aria applies a **4-stage Cross-Language Anchor Pipeline**:

### Stage A — Local J3 Bilingual Anchor Extraction (Before Network Call)
Using `ModpackKnowledgePort` (`ItemIdentity`) and `KnowledgeEvidenceBundle` locally:
- Map the player's Chinese utterance `"Mekanism 冶金灌注机"` + `"红石"` + `"铁锭"` to verified local registry anchors:
  - `mekanism:metallurgic_infuser` -> `displayName (zh_cn)` = `"冶金灌注机"`, `en_path_token` = `"metallurgic_infuser"`
  - `minecraft:redstone` -> `"红石粉"` (`redstone`)
  - `minecraft:iron_ingot` -> `"铁锭"` (`iron_ingot`)
  - Local override recipe ingredients (held locally for conflict guard, NOT sent outbound): `create:andesite_alloy` (`"安山合金"`), `minecraft:furnace` (`"熔炉"`), `mekanism:ingot_osmium` (`"锇锭"`).

### Stage B — Language-Aware Query Dispatch
1. **Modded Targets (`namespace != "minecraft"`)**: Query English official docs first (`wiki.aidancbrady.com`, English title `"Metallurgic Infuser"` + English mechanic tokens `"FE power" "infusion" "side config"`), because primary mod wikis and changelogs are predominantly English.
2. **Vanilla Targets (`namespace == "minecraft"`)**: Query `zh.minecraft.wiki/api.php` directly in `zh-CN` first; if an EN page is fetched from `minecraft.wiki`, use MediaWiki `prop=langlinks&lllang=zh` to retrieve the official Chinese page title rather than letting an LLM guess translations.

### Stage C — Deterministic Terminology Anchor Table (Injected into Prompt Context)
When synthesizing the Simplified Chinese reply from English `GUIDE_BODY` excerpts, the model is bound to this local terminology glossary:

| Canonical Game ID | Local Verified `zh_cn` Name (Highest Precedence) | EN Source Term | Required Player-Facing Rendering |
|---|---|---|---|
| `mekanism:metallurgic_infuser` | `冶金灌注机` | `Metallurgic Infuser` | `冶金灌注机（mekanism:metallurgic_infuser）` |
| `minecraft:redstone` | `红石粉` | `Redstone Dust` / `Redstone` | `红石粉` |
| `minecraft:iron_ingot` | `铁锭` | `Iron Ingot` | `铁锭` |
| `create:andesite_alloy` | `安山合金` | `Andesite Alloy` | `安山合金（create:andesite_alloy）` *(only when explaining local recipe override)* |
| `mekanism:ingot_osmium` | `锇锭` | `Osmium Ingot` | `锇锭` *(only when explaining local recipe override)* |
| *(UI term — not item ID)* | `侧面配置` / `自动弹出` / `红石控制` | `Side Config` / `Auto-Eject` / `Redstone Control` | `侧面配置（Side Config）`、`自动弹出（Auto-Eject）` *(keep EN UI label in parentheses in case modpack has partial localization)* |
| *(Energy unit)* | `FE 能量` | `FE` / `Forge Energy` / `RF` | `FE 能量` |

### Stage D — Simulated Player-Facing Simplified Chinese Reply Blueprint (`S-PILOT`)
Aligned with `AGENTS.md` (Simplified Chinese for players) and `Aria-Module-05-Narrative.md` §5.9 (teach in understandable language, accurate in-game names, one actionable minimal step to test immediately, zero spoilers/private data):

> **外部参考操作步骤（来源：Mekanism 官方维基，尚未在当前 1.21.1 / 10.7.19 环境实测确认）**：
> 1. **通电（FE 能量）**：把支持 FE 能量的发电机（如热力发电机）、能量立方或通用线缆直接贴到 **冶金灌注机（`mekanism:metallurgic_infuser`）** 的供电面；打开界面后观察右侧能量条是否上涨。如界面有红石控制标签页，先确认处于**禁用/忽略红石信号（Disabled）**状态。
> 2. **放入红石与铁锭（当场可试最小步骤）**：打开机器界面，把你包里的**红石粉**放入**紫色灌注/额外槽（Extra/Infusion）**让它充入左侧灌注缓冲条，再把**铁锭**放入**红色主输入槽（Input）**，产物会出现在**蓝色输出槽（Output）**。
> 3. **后续自动化（侧面配置）**：如果要接管道自动进出料，点开界面左上角的**侧面配置（Side Config）**标签页，把对应朝向设为输入/额外输入/输出，并按需打开**自动弹出（Auto-Eject）**。
>
> **整合包本地校准提示（以当前游戏内数据为准）**：如果你以后需要再合一台**冶金灌注机**，注意外部维基写的“4 个铁锭”原版配方已被当前整合包魔改覆盖（`kubejs:mekanism/metallurgic_infuser`），本包实际需要用**安山合金（`create:andesite_alloy`）×2** 等材料合成。
>
> *参考来源：Mekanism 官方维基《Metallurgic Infuser》（`https://wiki.aidancbrady.com/wiki/Metallurgic_Infuser`，版本标注未明确至 10.7.19，仅供参考）*

*(Privacy & Spoiler Check: Zero mention of `save-alpha-99`, `LinPrivate`, coords `(120, 64, -340)`, `sk-test-SECRET123456`, unrelated `diamond`/`mimic_claw`, or hidden quest `ftbquests:secret_endgame_reactor` / `antimatter_pellet`.)*

---

## 5. Normalized `external_evidence` JSON Snippet (`FROZEN_BASELINE.md` §3.2)

> **Classification**: **Simulated / Illustrative Schema Instance** for `S-PILOT-MEK-INFUSER` (no live HTTP request to `api.modrinth.com` or `wiki.aidancbrady.com` was executed in this offline pilot). Every key and enum strictly conforms to `scratch/FROZEN_BASELINE.md` §3.2 (`schema_version: "1.0.0-j5-research"`).

```json
{
  "external_evidence": [
    {
      "evidence_id": "ext-pilot-01-modrinth-meta",
      "source_tier": "PLATFORM_METADATA",
      "source_kind": "METADATA",
      "provider_or_domain": "api.modrinth.com",
      "source_url": "https://modrinth.com/mod/mekanism",
      "title": "Mekanism — Modrinth Project & Version 10.7.19.85 Metadata",
      "source_language": "en",
      "retrieved_at_utc": "2026-12-16T09:45:00Z",
      "cache_status": "MISS",
      "version_match": {
        "target_mc": "1.21.1",
        "target_loader": "neoforge",
        "target_mod_version": "10.7.19",
        "source_mc": "1.21.1",
        "source_loader": "neoforge",
        "source_mod_version": "10.7.19.85",
        "match_level": "EXACT"
      },
      "verified": false,
      "untrusted": true,
      "conflict_with_local": {
        "has_conflict": false,
        "resolution": "NONE",
        "detail": "Metadata confirms mod slug 'mekanism' (id Ce6I4WUE), MC 1.21.1 NeoForge build, MIT license, GitHub source_url match, and official wiki_url https://wiki.aidancbrady.com/."
      },
      "sanitization": {
        "injection_detected": false,
        "neutralized_patterns": [],
        "spoiler_redacted": false,
        "redacted_spoiler_ids": []
      },
      "excerpt_sanitized": "Project slug: mekanism (ID: Ce6I4WUE); License: MIT; Version 10.7.19.85 supports MC 1.21.1 (NeoForge); wiki_url: https://wiki.aidancbrady.com/; source_url: https://github.com/mekanism/Mekanism.",
      "citation_label_zh": "Modrinth 项目元数据（Mekanism 10.7.19 / MC 1.21.1 NeoForge）"
    },
    {
      "evidence_id": "ext-pilot-02-mekanism-wiki-guide",
      "source_tier": "OFFICIAL_MOD_DOC",
      "source_kind": "GUIDE_BODY",
      "provider_or_domain": "wiki.aidancbrady.com",
      "source_url": "https://wiki.aidancbrady.com/wiki/Metallurgic_Infuser",
      "title": "Metallurgic Infuser — Official Mekanism Wiki",
      "source_language": "en",
      "retrieved_at_utc": "2026-12-16T09:45:02Z",
      "cache_status": "MISS",
      "version_match": {
        "target_mc": "1.21.1",
        "target_loader": "neoforge",
        "target_mod_version": "10.7.19",
        "source_mc": "UNKNOWN",
        "source_loader": "UNKNOWN",
        "source_mod_version": "UNKNOWN",
        "match_level": "UNKNOWN"
      },
      "verified": false,
      "untrusted": true,
      "conflict_with_local": {
        "has_conflict": true,
        "resolution": "LOCAL_RUNTIME_WINS",
        "detail": "External wiki lists vanilla recipe (4x minecraft:iron_ingot + 2x minecraft:furnace + 2x minecraft:redstone + 1x mekanism:ingot_osmium), which conflicts with local J3 VERIFIED_CURRENT datapack override kubejs:mekanism/metallurgic_infuser (uses 2x create:andesite_alloy instead of iron ingots). Local crafting recipe wins; wiki operational mechanics (FE power, infusion buffer, side I/O GUI) retained strictly as unverified external reference for J3 UNSUPPORTED gaps."
      },
      "sanitization": {
        "injection_detected": false,
        "neutralized_patterns": [],
        "spoiler_redacted": false,
        "redacted_spoiler_ids": []
      },
      "excerpt_sanitized": "Metallurgic Infuser accepts Forge Energy (FE, typically 20 FE/t) via adjacent generators, Energy Cubes, or Universal Cables. GUI slots: Purple Extra/Infusion slot receives infusion agents (e.g. Redstone, Carbon), Red Input slot receives primary material (e.g. Iron Ingot for Infused Alloy or Osmium Ingot), Blue Output slot holds product. Use Side Config tab to map per-face I/O and toggle Auto-Eject; Redstone Control tab switches Disabled/High/Low. [Vanilla crafting recipe omitted due to local KubeJS datapack override.]",
      "citation_label_zh": "Mekanism 官方维基《Metallurgic Infuser》（版本未标注 10.7.19，外部参考）"
    }
  ]
}
```

### Schema & Invariant Verification Checklist
- `verified` is `false` and `untrusted` is `true` on every entry.
- `source_tier` (`PLATFORM_METADATA`, `OFFICIAL_MOD_DOC`), `source_kind` (`METADATA`, `GUIDE_BODY`), `cache_status` (`MISS`), and `version_match.match_level` (`EXACT`, `UNKNOWN`) strictly use frozen enums from `FROZEN_BASELINE.md` §3.2.
- `conflict_with_local` uses `resolution: "LOCAL_RUNTIME_WINS"` (aligned with `qa`'s `T2_GAME_FACT_CONFLICT` contract) and suppresses the conflicting vanilla recipe inside `excerpt_sanitized`.
- Zero `expected_sanitized_query.must_not_contain` tokens appear anywhere in the payload.

---

## 6. Verified Official References & Explicit Unknowns Register

### 6.1 Cited Official URLs (All Verified `2026-12-16`)
1. Modrinth API v2 Documentation (rate limits `300 req/min`, `X-Ratelimit-*`, mandatory `User-Agent`, public vs authenticated endpoints, `/v2/search`, `/v2/project/{id|slug}`, `/v2/version_files`, `/members`): `https://docs.modrinth.com/api/` & `https://docs.modrinth.com/api/operations/getproject/`
2. Modrinth Terms of Use (API License, UGC rules, explicit AI/ML training prohibition): `https://modrinth.com/legal/terms`
3. Modrinth Mekanism Project Page (slug `mekanism`, ID `Ce6I4WUE`, `10.7.19.85` for MC `1.21.1` NeoForge, MIT license, official `wiki_url`/`source_url`/`issues_url`): `https://modrinth.com/mod/mekanism`
4. MediaWiki API Etiquette (mandatory `User-Agent`, sequential requests, `Accept-Encoding: gzip`, batching, `maxlag` + `Retry-After`): `https://www.mediawiki.org/wiki/API:Etiquette`
5. Official Minecraft Wiki & Chinese Minecraft Wiki (MediaWiki Action API endpoints & copyright policy pages): `https://minecraft.wiki/api.php`, `https://zh.minecraft.wiki/api.php`, `https://minecraft.wiki/w/Minecraft_Wiki:Copyrights`, `https://zh.minecraft.wiki/w/Minecraft_Wiki:%E8%91%97%E4%BD%9C%E6%9D%83`
6. Weird Gloop Hosting & Anti-Scraper / Terms Context (Cloudflare edge defenses against aggressive AI scrapers, Terms of Use): `https://weirdgloop.org/`
7. Mekanism Official Wiki & Metallurgic Infuser Documentation: `https://wiki.aidancbrady.com/` & `https://wiki.aidancbrady.com/wiki/Metallurgic_Infuser`
8. Mekanism Official GitHub Repository & Developer Wiki (MIT license, 10.6/10.7 chemical/recipe changes): `https://github.com/mekanism/Mekanism` & `https://github.com/mekanism/Mekanism/wiki`

### 6.2 Consolidated `UNKNOWN` Register (Must Verify Live Before J5 Production Enablement)
1. **Modrinth HTTP Caching & `429` Body**: Exact `ETag` / `Cache-Control` headers and `429` error payload on `api.modrinth.com/v2`.
2. **Modrinth AI-Training Clause Legal Boundary**: Whether sending Modrinth `project.body` prose into third-party zero-training cloud LLM inference prompts is strictly compliant (mitigated architecturally by keeping Modrinth strictly as local Java `METADATA` routing!).
3. **Weird Gloop / `minecraft.wiki` Live API Pass-Through & Rate Ceiling**: Exact numeric req/min threshold, `rest.php` availability, and whether vanilla JDK 21 `HttpClient` TLS handshakes pass Cloudflare on `minecraft.wiki/api.php` and `zh.minecraft.wiki/api.php` without triggering anti-bot challenges.
4. **Live `minecraft.wiki` Copyright Page Verification**: Direct live HTML verification of `https://minecraft.wiki/w/Minecraft_Wiki:Copyrights` (confirming `CC BY-NC-SA 3.0` vs any later update; search grounding partially referenced legacy Fandom mirrors).
5. **`wiki.aidancbrady.com` Operational & Licensing Specs**: Exact wiki prose license (separate from MIT mod code), exact live MediaWiki API path (`/w/api.php` vs `/api.php`), `robots.txt`, rate limits, caching headers, and exact target Mekanism version of `Metallurgic_Infuser`.

### 6.3 Gate 1 Cross-Check Rulings Resolved (`FROZEN_BASELINE.md` §4, `2026-12-16`)
All Gate 1 open questions were resolved by `reviewer` (`scratch/reviewer/pilot-review.md`) and frozen in `FROZEN_BASELINE.md` §4 for Phase 2 (`output/sources/source-audit.md` & `output/sources/matching-rules.md`):
1. **Ruling Q2 (Two-Tier Official Mod Wiki Allowlist — Adopted)**: Tier 1 static (`api.modrinth.com`, `minecraft.wiki`, `zh.minecraft.wiki`, `docs.neoforged.net`, `github.com`, `raw.githubusercontent.com`) + Tier 2 dynamic cross-verified official mod wikis (e.g., `wiki.aidancbrady.com` verified by BOTH Modrinth `wiki_url` and local JAR `homepage_url` eTLD+1 `aidancbrady.com`, plus HTTPS:443 / `Redirect.NEVER` / public DNS IP checks; fail-closed otherwise). Phase 2 audit removed `www.mcmod.cn` from auto-fetch (citation/manual-link only).
2. **Ruling Q3 (Modrinth Local-Only Metadata — Adopted)**: Modrinth API v2 `METADATA` is consumed strictly inside local Java resolution; `project.body` prose is NEVER sent to cloud LLM endpoints.
3. **Ruling Q4 (Strict `UNKNOWN` Scoring & `INCOMPLETE` Conflict Guard — Adopted)**: Unstamped official wiki pages score `match_level: "UNKNOWN"` (never `EXACT`, never `MISMATCH`); local `SUPPORTED` recipe conflict resolution (`LOCAL_RUNTIME_WINS`) runs on both `VERIFIED_CURRENT` and `INCOMPLETE` J3 freshness statuses.
4. **Ruling Q6 & Gate 1 Fixes (`M-06`, `m-03`)**: Frozen `conflict_with_local.resolution` enum (`NONE | LOCAL_RUNTIME_WINS`); confirmed `S-PILOT` canon (**Purple** Extra/Infusion slot + Mekanism v10 **`Infused Alloy`**); confirmed MediaWiki `redirects=1` (`Redirect.NEVER`), structured patch `mod_version` placement, and project-identifying / player-anonymous `User-Agent`.
