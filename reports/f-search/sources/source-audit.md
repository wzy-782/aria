# Aria F-Search (J5) — Full Source Ecosystem Audit (`source-audit.md`)

- **Role**: `sources` (Source Ecosystem & Matching Researcher)
- **Batch / Phase**: `F-Search` (`J5` 互联网攻略检索可行性研究) — **Phase 2 Full Deliverable**
- **Verification Date**: `2026-12-16`
- **Repository Baseline (Read-Only)**: `wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095` (`docs/j3_contract.md`, `docs/integrations.md`, `KnowledgeEvidenceBundle.java`)
- **Frozen Constraints**: `scratch/FROZEN_BASELINE.md` (`v1.1`, including Gate 1 Rulings **Q1–Q6**) & `input/Aria-Module-05-Narrative.md` (`v0.1`)

> **Evidence Classification Discipline**
> - **Documented**: Verified from primary official documentation, terms of use, or project pages retrieved via read-only `search_web` on `2026-12-16` (exact URLs cited in §8).
> - **Observed**: Directly verified in read-only baseline files under `scratch/repo/` and `scratch/pilot_sample_case.json`.
> - **Simulated**: Architecture recommendations, caching policies, and offline routing classifications designed for Aria J5 (zero live HTTP fetches to external sites and zero paid API calls were executed).
> - **`UNKNOWN`**: Undocumented in retrieved official documentation or unverified without a live HTTP probe; never fabricated or silently upgraded.
>
> **Strict Non-Bypass & Privacy Invariant**: Aria MUST NEVER bypass Cloudflare/WAF/JS challenges, CAPTCHAs, WBI/signature protections, login walls, rate limits, or `robots.txt`/ToS scraping bans. All external network calls MUST use a **project-identifying, player-anonymous `User-Agent`** (e.g., `wzy-782/aria-companion/1.5.0 (https://github.com/wzy-782/aria)`), `HttpClient.Redirect.NEVER`, HTTPS port 443 only, pre-flight DNS public-IP SSRF checks, zero API key forwarding, and strict allowlist query minimization.

---

## 1. Executive Summary & Route Eligibility Matrix (All 6 Source Families)

To fulfill Aria's non-negotiable goal — **"Install Aria Mod JAR + configure ONE model API key -> usable consultation immediately"** (`FROZEN_BASELINE.md` §1.1) — external sources are strictly partitioned by **`source_kind`** (`METADATA` vs. `GUIDE_BODY` vs. `SEARCH_SNIPPET`), **authentication burden**, **ToS/anti-bot legality**, and **Ruling Q2 Allowlist Tier**.

| # | Source Family | `source_tier` | Primary `source_kind` | Single-Key Compatible (0 Extra Keys)? | Ruling Q2 Auto-Fetch Eligibility (Route B Default) | Key Access / ToS / Anti-Bot Constraint |
|---|---|---|---|---|---|---|
| **1** | **Modrinth** (`api.modrinth.com/v2`) | `PLATFORM_METADATA` | **`METADATA` ONLY** *(Ruling Q3)* | **YES** (public read endpoints require no key) | **YES — Tier 1 Static** *(local Java metadata resolution only; NEVER send `project.body` to cloud LLMs)* | `300 req/min`; custom `User-Agent` mandatory; ToS bans AI/ML training -> local Java routing only (**Q3**) |
| **2** | **CurseForge** (`api.curseforge.com` v1) | `PLATFORM_METADATA` | **`METADATA` ONLY** | **NO** (mandatory `x-api-key`; OSS cannot hardcode developer key) | **NO by default** *(optional BYO-key enhancement only)* | Formal key approval; OSS hardcoding banned by ToS; must respect `allowModDistribution`; no file mirroring |
| **3** | **Public GitHub Author Docs** (`api.github.com`, `raw.githubusercontent.com`, `github.com`, `*.github.io`) | `OFFICIAL_MOD_DOC` | **`METADATA`** (releases/license) + **`GUIDE_BODY`** (README/docs/Wiki/Pages) | **YES** (public repos require no token; tight unauth REST quota) | **YES — Tier 1 Static** (`github.com`, `raw.githubusercontent.com`) + **Tier 2 Cross-Verified** (`*.github.io`) | Unauth REST `60 req/hr/IP` -> mandatory `ETag`/`If-None-Match` (`304` free); per-repo license compliance |
| **4** | **Official Wikis** (`minecraft.wiki`, `zh.minecraft.wiki`, `docs.neoforged.net`, official mod wikis: Mekanism / Create / AE2) | `COMMUNITY_WIKI` (MC Wiki) / `OFFICIAL_MOD_DOC` (NeoForge & Mod Wikis) | **`GUIDE_BODY`** (+ MediaWiki `SEARCH_SNIPPET`) | **YES** (public MediaWiki/static docs require no key) | **YES — Tier 1 Static** (`minecraft.wiki`, `zh.minecraft.wiki`, `docs.neoforged.net`) + **Tier 2 Cross-Verified** (`wiki.aidancbrady.com`, `wiki.createmod.net`, `guide.appliedenergistics.org`) | Vanilla MC Wiki = `minecraft:*` ONLY, `CC BY-NC-SA 3.0`, Weird Gloop Cloudflare (**never bypass**); MediaWiki `redirects=1` keeps `Redirect.NEVER` strict; mod wiki prose licenses vary (`UNKNOWN` / `CC BY-NC-SA 4.0` / `LGPL`) |
| **5** | **MC 百科** (`www.mcmod.cn`) | `COMMUNITY_WIKI` | **`GUIDE_BODY`** *(human browser)* | **N/A** (no public official API) | **NO — Citation / Manual Player Link ONLY** *(removes legacy `docs/integrations.md` §4.3 draft auto-fetch)* | No public official API; `CC BY-NC-SA 3.0`; strict anti-crawler/WAF/CAPTCHA barriers -> **never bypass or scrape** |
| **6** | **Community Guides** (`ftbwiki.org`, `Fandom`, `Reddit`, `Bilibili`, `贴吧`, blogs/YouTube) | `COMMUNITY_WIKI` / `SEARCH_SNIPPET` | **`GUIDE_BODY`** / **`SEARCH_SNIPPET`** | **NO** (Reddit OAuth/paid API) / **Blocked** (Fandom ToS, Bilibili 412+WBI) | **NO — Denylisted / Never Auto-Fetched in Route B** *(Fandom explicitly denylisted)* | Fandom ToS explicitly bans scraping; Reddit restricts scraping & paid API; Bilibili enforces HTTP `412` + WBI signing; severe staleness & modpack-recipe bias |

---

## 2. Explicit Separation: Project Metadata (`METADATA`) vs. Guide Body (`GUIDE_BODY`) vs. Search Snippet (`SEARCH_SNIPPET`)

Conflating mod-distribution metadata with operational gameplay guides causes broken matching, ToS violations, and poor answers. Aria strictly enforces the three-way separation defined in `FROZEN_BASELINE.md` §3.2:

| Dimension | `METADATA` (Project & Release Identity) | `GUIDE_BODY` (Operational Documentation) | `SEARCH_SNIPPET` (Discovery Preview) |
|---|---|---|---|
| **Concrete Sources** | Modrinth API v2 (`/project`, `/version`, `/members`, `/version_files`); CurseForge Eternal API v1 (`/mods`, `/files`, `/fingerprints`, optional BYO key); GitHub Releases/Repo API (`/repos/{o}/{r}`, `/releases`) | Official Mod Wikis (`wiki.aidancbrady.com`, `wiki.createmod.net`, `guide.appliedenergistics.org`); Public GitHub `README.md`/`docs/`/Wiki/Pages; Official Minecraft Wiki (`minecraft.wiki`, `zh.minecraft.wiki`, vanilla only); `docs.neoforged.net` (dev/config diagnostics) | MediaWiki `action=query&list=search` snippets; optional Route A/C search engine result snippets |
| **Exact Engineering Role** | Resolves **canonical mod identity** (JAR hash -> project ID, slug, author verification), confirms **exact MC + loader + mod version**, extracts **breaking changelog notes**, and discovers verified **`wiki_url` / `source_url`**. | Supplies **operational mechanics missing from local J3** (`energy_fe_input`, `infuse_type_chemical_buffer`, `side_io_configuration`, multiblock rules, vanilla redstone mechanics). | Ranks candidate canonical URLs/titles before deciding whether to perform a bounded `GUIDE_BODY` fetch. |
| **Hard Boundary Against Conflation** | **Modrinth `project.body` & CurseForge HTML description are marketing overviews, NOT per-machine manuals.** Per **Ruling Q3**, Modrinth `METADATA` stays strictly inside local Java resolution and `project.body` is NEVER sent to cloud LLMs. | **External guide prose NEVER overrides local J3 live facts** (`kubejs` / CraftTweaker / datapack recipes -> `LOCAL_RUNTIME_WINS`) and is ALWAYS wrapped with `verified=false`, `untrusted=true`, `action.type=NONE`. | **NEVER cite a crafting recipe or exact numeric mechanic from a truncated snippet alone.** Must pass full untrusted sanitization before LLM context. |
| **Cache Key & TTL** | Key: `(mod_id, jar_hash_or_version, mc_version, loader)`. TTL: `24h–7d`. Invalidated immediately on `modpack_fingerprint` or mod version change. | Key: `(host, canonical_path_or_title, lang, mod_minor_version)`. TTL: `24h–72h` (vanilla `72h`). Invalidated on mod/MC version change or TTL expiry. | Key: `(source, sanitized_query_hash)`. TTL: `1h–6h`. |

---

## 3. Detailed Audits of All 6 Source Families

### 3.1 Modrinth (`api.modrinth.com/v2`) — Tier 1 `PLATFORM_METADATA` (`METADATA` Only)

| Attribute | Verified Finding | Classification | Official Reference (`2026-12-16`) |
|---|---|---|---|
| **Base URL & Key Endpoints** | `https://api.modrinth.com/v2`: `GET /v2/search` (facets: `project_type`, `versions`, `categories`); `GET /v2/project/{id\|slug}` (`id`, `slug`, `title`, `description`, `body`, `loaders`, `game_versions`, `wiki_url`, `source_url`, `issues_url`, `discord_url`, `license`, `team`); `GET /v2/projects?ids=[...]` (bulk); `GET /v2/project/{id\|slug}/version`; `GET /v2/project/{id\|slug}/members`; `GET /v2/version_file/{hash}` & `POST /v2/version_files` (bulk `sha1`/`sha512` JAR matching). | **Documented** | `https://docs.modrinth.com/api/`, `https://docs.modrinth.com/api/operations/getproject/` |
| **Auth & Single-Key Fit** | **Zero auth token required** for public read-only routes (`Authorization` PAT `mrp_...` / OAuth2 only for writes/private data). **Fully compatible with Aria's zero-extra-key single-key goal.** | **Documented** | `https://docs.modrinth.com/api/` |
| **User-Agent Requirement** | **Mandatory uniquely-identifying `User-Agent`**; generic library defaults (`Java-http-client/...`, `okhttp/...`, `python-requests/...`) risk blocking. Aria standard: **project-identifying, player-anonymous** `wzy-782/aria-companion/1.5.0 (https://github.com/wzy-782/aria)` (never contains player name, UUID, save ID, or OS username). | **Documented** | `https://docs.modrinth.com/api/` |
| **Rate Limits** | **300 requests / minute per IP** (identical anonymous vs. authenticated). Headers: `X-Ratelimit-Limit`, `X-Ratelimit-Remaining`, `X-Ratelimit-Reset` (seconds). Bulk endpoints (`POST /v2/version_files`, `GET /v2/projects`) recommended over per-mod loops. | **Documented** | `https://docs.modrinth.com/api/` |
| **License & ToS (AI/ML Ban)** | Revocable, non-exclusive, non-sublicensable API License for external apps compliant with ToS & Content Rules. **Explicit AI Training Ban**: prohibits using any Modrinth data/content *"to train, develop, or improve any artificial intelligence or machine learning models."* Individual projects retain creator licenses (e.g., Mekanism = `MIT`); backend `labrinth` is `AGPL-3.0`. | **Documented** | `https://modrinth.com/legal/terms`, `https://modrinth.com/mod/mekanism` |
| **Ruling Q3 Enforcement** | Modrinth responses are consumed **strictly locally inside Aria's Java resolver** (`METADATA` identity, exact version match, `wiki_url`/`source_url` discovery). Aria **NEVER forwards Modrinth `project.body` prose to cloud LLM endpoints**, cleanly neutralizing any ToS AI-clause ambiguity. | **Frozen Policy (Ruling Q3)** | `FROZEN_BASELINE.md` §4 Q3 |
| **Pilot Verification (`mekanism`)** | Slug `mekanism` (ID `Ce6I4WUE`), release `10.7.19.85` targets MC `1.21.1` `NeoForge`, MIT license, `wiki_url: https://wiki.aidancbrady.com/`, `source_url: https://github.com/mekanism/Mekanism`, `issues_url: https://github.com/mekanism/Mekanism/issues`. | **Documented** | `https://modrinth.com/mod/mekanism` |
| **Caching & Citations** | Cache locally by `(jar_sha512 \| slug, mc_version, loader, mod_version)`, TTL `24h–7d`, invalidate on `modpack_fingerprint` change; throttle defensively if `X-Ratelimit-Remaining <= 10`. Citation: `Modrinth 项目元数据（<ModName> <Ver> / MC <MC> <Loader>）` + `https://modrinth.com/mod/<slug>`. | **Simulated (Policy)** | Derived from `docs.modrinth.com` & §3.2 |
| **Explicit `UNKNOWN`s** | Exact live `ETag`/`Cache-Control`/`304` header behavior and exact JSON body schema on `HTTP 429` beyond `X-Ratelimit-Reset` (`UNKNOWN` — not live-probed in offline batch). | **`UNKNOWN`** | Verify via single clean live GET in J5 |

---

### 3.2 CurseForge (`api.curseforge.com` — Eternal API v1) — Optional BYO-Key `PLATFORM_METADATA` (`METADATA` Only)

| Attribute | Verified Finding | Classification | Official Reference (`2026-12-16`) |
|---|---|---|---|
| **Base URL & Key Endpoints** | `https://api.curseforge.com` (CurseForge Core / Eternal API v1): `GET /v1/mods/search`, `GET /v1/mods/{modId}`, `GET /v1/mods/{modId}/files`, `POST /v1/fingerprints` & `POST /v1/fingerprints/fuzzy` (Murmur2 local JAR fingerprinting). `ModLoaderType` enum: `0=Any`, `1=Forge`, `2=Cauldron`, `3=LiteLoader`, `4=Fabric`, `5=Quilt`, `6=NeoForge`. `links` (`FModLinks`) exposes `websiteUrl`, `wikiUrl`, `issuesUrl`, `sourceUrl`. | **Documented** | `https://docs.curseforge.com/rest-api/`, `https://console.curseforge.com/` |
| **Auth & Single-Key Conflict (BLOCKER FOR DEFAULT)** | **Mandatory `x-api-key` HTTP header** on all v1 requests (issued only after formal developer application through Overwolf/CurseForge Console). Under CurseForge's 3rd Party Developers API Terms, the API key is **non-transferable and secret** and **CANNOT be hardcoded, embedded, or publicly exposed in an open-source repository or compiled mod JAR**. Open-source tools must adopt a "BYO API key" pattern. **Result: INCOMPATIBLE with Aria's single-key zero-extra-key default experience!** | **Documented** | `https://docs.curseforge.com/rest-api/`, `https://console.curseforge.com/`, CurseForge 3rd Party API Terms |
| **Rate Limits** | Server-side abuse-prevention rate limits return `HTTP 429` or `HTTP 403` when exceeded. Exact universal numeric quota (req/min) is not published as a single fixed public constant (`UNKNOWN` — varies by approved application tier). | **Documented (throttling) + `UNKNOWN` (exact numeric limit)** | `https://docs.curseforge.com/rest-api/` |
| **ToS & Distribution Rules** | 1. **External App Requirement**: Must provide substantial standalone value beyond proxying CurseForge.<br>2. **No Mirroring / Redistribution**: Must never mirror or bulk-redistribute mod files; downloads must flow via official API/CDN tracking.<br>3. **`allowModDistribution` Toggle**: Must strictly respect author opt-out (`allowModDistribution=false`) — never bypass download restrictions. *(Note: Aria is read-only gameplay advice and NEVER downloads or redistributes third-party mod JARs.)*<br>4. **No Scraping Fallback**: Scraping `curseforge.com` web HTML to avoid `x-api-key` violates CurseForge ToS & Cloudflare protections -> **STRICTLY PROHIBITED**. | **Documented** | CurseForge 3rd Party Developers API Terms (`https://console.curseforge.com/`) |
| **`METADATA` vs. `GUIDE_BODY`** | Strictly **`METADATA`** (`links.wikiUrl`, `links.sourceUrl`, `authors`, `latestFilesIndexes` matching `ModLoaderType=6` NeoForge, Murmur2 fingerprint identity). Mod page HTML descriptions are marketing summaries, NOT reliable per-machine guides. | **Documented + Design Policy** | `https://docs.curseforge.com/rest-api/` |
| **J5 Architectural Decision** | **Excluded from zero-extra-key default pipeline.** Support ONLY as an **optional power-user BYO `x-api-key` metadata adapter** (for CurseForge-exclusive mods absent from Modrinth), stored session-only with strict host binding (`api.curseforge.com`, never forwarded across redirects or to wiki hosts). Default discovery for CurseForge-only mods relies on local JAR metadata (`mods.toml` / `neoforge.mods.toml` `displayURL` / `homepage_url` / `source_url`) + GitHub discovery. | **Simulated (Policy)** | Aligned with `FROZEN_BASELINE.md` §1.1 & §4 Q2 |
| **Explicit `UNKNOWN`s** | 1. Exact per-key rate-limit threshold and `Cache-Control`/`ETag` headers on `api.curseforge.com` (`UNKNOWN`).<br>2. Whether CurseForge Terms impose specific restrictions on passing CurseForge mod descriptions into cloud LLM prompts (`UNKNOWN` — mitigated identically to Modrinth by restricting optional CurseForge calls strictly to local Java `METADATA` link/version resolution). | **`UNKNOWN`** | Requires approved dev-console terms inspection if BYO-key adapter is ever built |

---

### 3.3 Public GitHub Author Docs (`api.github.com`, `raw.githubusercontent.com`, `github.com`, `*.github.io`) — Tier 1/2 `OFFICIAL_MOD_DOC` (`METADATA` + `GUIDE_BODY`)

| Attribute | Verified Finding | Classification | Official Reference (`2026-12-16`) |
|---|---|---|---|
| **Surfaces & `source_kind` Split** | 1. **`METADATA`**: `https://api.github.com/repos/{owner}/{repo}` (verified `license.spdx_id`, `homepage`, `default_branch`, `archived`), `/releases` & `/releases/tags/{tag}` (version-specific breaking changelogs, e.g., Mekanism `10.6`/`10.7` unified chemical refactor).<br>2. **`GUIDE_BODY`**: `https://raw.githubusercontent.com/{owner}/{repo}/{ref}/README.md` and `docs/*.md`; GitHub Wiki (`https://github.com/{owner}/{repo}/wiki`, e.g., `github.com/mekanism/Mekanism/wiki` for JSON/datapack syntax); GitHub Pages (`https://{owner}.github.io/{repo}/...`, static author docs). | **Documented** | `https://docs.github.com/en/rest`, `https://github.com/mekanism/Mekanism`, `https://github.com/mekanism/Mekanism/wiki` |
| **Auth & Single-Key Fit** | **No GitHub token required** for public repositories -> **compatible with Aria's single-key zero-extra-key goal**, provided Aria stays strictly inside unauthenticated rate budgets via caching and conditional requests. | **Documented** | `https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api` |
| **Rate Limits & Conditional `ETag`** | - **Unauthenticated REST API (`api.github.com`)**: Strictly **60 requests / hour per IP** (vs. `5,000 req/hr` with a token). Headers: `X-RateLimit-Limit`, `X-RateLimit-Remaining`, `X-RateLimit-Reset`.<br>- **Conditional Requests (CRITICAL OPTIMIZATION)**: Passing cached `ETag` via `If-None-Match` yields `HTTP 304 Not Modified` when unchanged, and **`304` responses DO NOT count against the 60/hr primary rate limit!**<br>- **`raw.githubusercontent.com` / GitHub Web / `*.github.io`**: Subject to anti-abuse throttling (`HTTP 429`), exact numeric ceilings undocumented (`UNKNOWN`). | **Documented (REST 60/hr & `304` free) + `UNKNOWN` (raw/web exact limits)** | `https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api`, `https://docs.github.com/en/rest/using-the-rest-api/best-practices-for-using-the-rest-api` |
| **User-Agent & Request Discipline** | GitHub REST API requires a valid `User-Agent` header (requests without `User-Agent` are rejected with `403`). Use Aria's project-identifying, player-anonymous `User-Agent`, `Accept: application/vnd.github+json`, sequential requests, `Redirect.NEVER` (note: construct exact `raw.githubusercontent.com/{owner}/{repo}/{ref}/{path}` URLs directly to avoid `302` download redirects!), and never probe speculative paths in loops. | **Documented** | `https://docs.github.com/en/rest/using-the-rest-api/getting-started-with-the-rest-api` |
| **License & ToS** | Every repository carries its own license (e.g., `mekanism/Mekanism` = `MIT`; `Creators-of-Create/Create` = `MIT` code / some assets `ARR`, `Creators-of-Create/wiki` = `CC BY-NC-SA 4.0`; `AppliedEnergistics/Applied-Energistics-2` & `GuideME` = `LGPL-3.0+`). Aria reads `license` metadata, never bundles upstream docs into the mod JAR, respects GitHub Acceptable Use / no abusive scraping, and attributes `{owner}/{repo}` + tag/branch + canonical URL + license. | **Documented** | `https://github.com/mekanism/Mekanism`, `https://github.com/Creators-of-Create/Create`, `https://github.com/AppliedEnergistics/Applied-Energistics-2` |
| **Ruling Q2 Placement** | `github.com` and `raw.githubusercontent.com` sit in **Tier 1 Static** (scoped strictly to verified `source_url` repos from installed mods + Modrinth cross-check, NOT arbitrary GitHub repos!). `*.github.io` sits in **Tier 2 Cross-Verified Dynamic** (allowed only when linked by a verified Modrinth/CurseForge project matching the installed mod). | **Frozen Policy (Ruling Q2)** | `FROZEN_BASELINE.md` §4 Q2 |
| **Caching & Citations** | Persist `(url, etag, retrieved_at_utc, body_excerpt)` in local ephemeral cache; TTL `24h–72h` (release tag docs `7d`), revalidate via `If-None-Match` (`304` free); stop immediately if `X-RateLimit-Remaining <= 5`. Citation: `GitHub 官方文档（<owner>/<repo> · <path/tag>，<license>）` + URL. | **Simulated (Policy)** | Derived from GitHub REST best practices |
| **Explicit `UNKNOWN`s** | Exact undocumented rate ceilings on `raw.githubusercontent.com`, `github.com/{owner}/{repo}/wiki` HTML, and `*.github.io` (`UNKNOWN`); whether specific mod repos organize player guides under `docs/` vs `README.md` vs external wiki varies per mod (`UNKNOWN` until inspected per repo). | **`UNKNOWN`** | Requires per-mod repo path discovery within budget caps |

---

### 3.4 Official Wikis (`minecraft.wiki`, `zh.minecraft.wiki`, `docs.neoforged.net`, and Official Mod Wikis) — Tier 1/2 `GUIDE_BODY`

This family splits into three functionally distinct sub-tiers so Aria never queries a vanilla wiki for modded mechanics or a developer-API site for player gameplay tutorials:

#### 3.4.1 Official Minecraft Wiki (`minecraft.wiki` & `zh.minecraft.wiki`) — Tier 1 Static (`COMMUNITY_WIKI` / `GUIDE_BODY`, Vanilla Only)
- **Scope Boundary (`Documented`)**: Hosted independently by **Weird Gloop** since the September 2023 community fork from Fandom (`https://minecraft.wiki/`, `https://zh.minecraft.wiki/`, `https://weirdgloop.org/`). Covers **Vanilla Minecraft (`minecraft:*`) ONLY** (redstone components, enchanting, villager mechanics, vanilla blocks/items, official Mojang ZH-CN terminology). **Strictly excluded from modded machine mechanics** (e.g., `mekanism:*`, `create:*`, `ae2:*`).
- **MediaWiki API Access (`Documented`)**:
  - Endpoints: `https://minecraft.wiki/api.php` and `https://zh.minecraft.wiki/api.php` (zero API key required; single-key compatible).
  - Recommended calls: `action=query&list=search&format=json` (`SEARCH_SNIPPET`), `action=query&prop=extracts|revisions|langlinks&lllang=zh&redirects=1&format=json&maxlag=5` (`GUIDE_BODY`).
  - **Server-Side `redirects=1` Invariant**: Resolving wiki title aliases server-side inside JSON guarantees `HttpClient.Redirect.NEVER` remains strict with zero HTTP `3xx` exceptions.
  - Etiquette (`https://www.mediawiki.org/wiki/API:Etiquette`): Mandatory project-identifying, player-anonymous `User-Agent`; `Accept-Encoding: gzip`; strictly sequential requests (`<= 1` in-flight); batch titles with `|`; honor `maxlag=5` and `Retry-After`.
- **Cloudflare & Anti-Scraper Reality (`Documented`)**: Weird Gloop publicly documents severe infrastructure pressure from aggressive AI scrapers (`https://weirdgloop.org/`) and deploys **Cloudflare** edge protections + dynamic anti-bot challenges. **Aria Hard Rule**: NEVER bypass Cloudflare/JS/CAPTCHA challenges or spoof browser headers; on `HTTP 403`/`429` or challenge HTML, degrade immediately (`DEGRADE_RATE_LIMITED` / `DEGRADE_OFFLINE`).
- **Licensing & Attribution (`Documented` with live-footer `UNKNOWN` caveat)**: Community text and licensable graphics are documented under **CC BY-NC-SA 3.0** (`https://minecraft.wiki/w/Minecraft_Wiki:Copyrights`, `https://zh.minecraft.wiki/w/Minecraft_Wiki:%E8%91%97%E4%BD%9C%E6%9D%83`); Mojang Studios / Microsoft retains Minecraft game IP. Because of **NC + SA**, Aria MUST NEVER bundle offline wiki dumps in the mod JAR, MUST store only short-TTL bounded ephemeral excerpts, and MUST display title + URL + `CC BY-NC-SA 3.0` attribution.
- **Explicit `UNKNOWN`s**: Exact Weird Gloop numeric per-IP req/min ceiling; whether JDK 21 `HttpClient` TLS handshakes pass Cloudflare on `minecraft.wiki/api.php` without triggering a challenge; exact `rest.php` enabled routes & `ETag`/`Cache-Control` headers; direct live HTML confirmation of `minecraft.wiki/w/Minecraft_Wiki:Copyrights` footer text (search grounding partially cited pre-fork Fandom copyright mirrors).

#### 3.4.2 NeoForge Official Documentation (`docs.neoforged.net`) — Tier 1 Static (`OFFICIAL_MOD_DOC` / `GUIDE_BODY`, Developer/Diagnostic Scope)
- **Verified Facts (`Documented`, `2026-12-16`)**: Built with Docusaurus, versioned by Minecraft release (e.g. `https://docs.neoforged.net/docs/1.21.1/`). Documentation site is licensed under the **MIT License** (`docs.neoforged.net`), while the underlying NeoForge library (`net.neoforged:neoforge`) is **LGPL-2.1**. Public read-only HTTPS; zero API key needed.
- **Scope Boundary**: Technical **modding & platform documentation** (datapack/recipe JSON migrations, tags, capabilities, data components, 1.21 -> 1.21.1 migration primers), NOT player-facing survival/machine guides. Keep in Tier 1 static allowlist strictly for loader/datapack/tag diagnostics when a question involves NeoForge 1.21.1 platform mechanics; do NOT query it for mod-specific gameplay machines.
- **Explicit `UNKNOWN`s**: Exact CDN rate limits and `ETag`/`Cache-Control` headers (`UNKNOWN`; enforce polite client-side `<= 1 req/sec` and TTL `72h`).

#### 3.4.3 Official Mod Wikis (Representative Ecosystem from `docs/j3_contract.md` §5) — Tier 2 Cross-Verified (`OFFICIAL_MOD_DOC` / `GUIDE_BODY`)

| Mod | Official Wiki / Guide Host | Backing Platform | Verified License (`2026-12-16`) | Versioned URL / Drift Posture | Ruling Q2 Qualification | Explicit `UNKNOWN`s |
|---|---|---|---|---|---|---|
| **Mekanism** (`mekanism` `10.7.19`) | `https://wiki.aidancbrady.com/` (e.g. `/wiki/Metallurgic_Infuser`) | MediaWiki (documented `/w/api.php`) | Mod code: **MIT**; **Wiki prose license: `UNKNOWN`** (treat as copyrighted -> minimal excerpt + URL attribution only) | Mixes v9/v10 articles without guaranteed `1.21.1`/`10.7.19` tag (Mekanism 10.6/10.7 unified `chemical` backend) -> unstamped pages MUST score **`match_level: UNKNOWN`** (**Ruling Q4**) | **Tier 2 Cross-Verified**: `wiki.aidancbrady.com` shares eTLD+1 `aidancbrady.com` with local JAR `homepage_url` AND matches Modrinth `Ce6I4WUE` `wiki_url` | Wiki prose license, exact `/w/api.php` vs `/api.php` live path, server rate limit, `robots.txt`, WAF status, exact page revision date |
| **Create** (`create` `6.0.10`) | `https://wiki.createmod.net/` (backed by `Creators-of-Create/wiki`) | Dedicated official wiki (migrated off GitHub wiki & distinct from Fandom) | Wiki docs: **CC BY-NC-SA 4.0**; Mod code: **MIT** (some assets **ARR**) | Actively maintained official wiki; exact per-page MC `1.21.1` / Create `6.0.x` tagging must be checked per fetched page (if absent -> `UNKNOWN`) | **Tier 2 Cross-Verified** (or candidate vetted Tier 1): linked from official `Creators-of-Create/Create` / Modrinth `wiki_url`; never fall back to `create.fandom.com` (Fandom denylisted!) | Exact public API/JSON endpoint (if any), server rate limit, `ETag`/`Cache-Control`, Cloudflare posture |
| **Applied Energistics 2** (`ae2`) | `https://guide.appliedenergistics.org/1.21.1/` | **GuideME** static web build (mirrors in-game GuideME markdown!) | GuideME & AE2 mod: **LGPL (`LGPL-3.0+`)** | **Gold-Standard Versioned URL (`/1.21.1/`)**: explicitly pins MC `1.21.1` content -> enables **`match_level: EXACT`** when mod minor version aligns! *(Note: in future local guide adapters, GuideME/Patchouli books inside installed JARs beat network fetch.)* | **Tier 2 Cross-Verified**: linked from official AE2 Modrinth/GitHub repo & `appliedenergistics.org` domain | Exact server rate limits, `ETag`/`Cache-Control`, full-text search index format |

---

### 3.5 MC 百科 (`mcmod.cn` / `www.mcmod.cn`) — **Formal Phase 2 Audit & Ruling: Citation / Manual Link ONLY (No Auto-Fetch)**

`FROZEN_BASELINE.md` §4 Q2 explicitly deferred `www.mcmod.cn` (previously listed in legacy Python `docs/integrations.md` §4.3) to Phase 2 ToS/robots/anti-bot verification before deciding auto-fetch eligibility.

| Attribute | Verified Finding | Classification | Official Reference (`2026-12-16`) |
|---|---|---|---|
| **Ecosystem Value for `zh_cn` Players** | Largest Simplified Chinese modded Minecraft knowledge base covering Chinese mod names, item translations, tutorials, and modpack lists. | **Documented** | `https://www.mcmod.cn/` |
| **Official Public API** | **NONE.** `mcmod.cn` does **not** publish an open, documented third-party developer API for general clients/mods. Only select launchers maintain private/authorized data partnerships; community attempts to mirror or build public scrapers face copyright and policy objections. | **Documented** | Community/ecosystem reports & `mcmod.cn` site posture (`2026-12-16`) |
| **Copyright & License** | Publicly editable wiki content on MC百科 is explicitly licensed under **CC BY-NC-SA 3.0** (`知识共享 署名-非商业性使用-相同方式共享 3.0`) unless otherwise stated (`https://www.mcmod.cn/`). Requires attribution, strictly prohibits commercial use (`NC`), requires ShareAlike (`SA`), and site policy opposes unauthorized bulk harvesting/mirroring. | **Documented** | `https://www.mcmod.cn/` (`2026-12-16`) |
| **Anti-Bot / Access Controls** | Deploys strict anti-crawler defenses (request frequency limits, CAPTCHA/Cloudflare/JS verification challenges against automated scrapers). Exact live `robots.txt` directives and live non-browser HTTP status codes are **`UNKNOWN`** (not live-probed in this offline research batch). | **Documented (general anti-bot posture) + `UNKNOWN` (exact live `robots.txt` & HTTP status)** | Ecosystem reports (`2026-12-16`) |
| **Phase 2 Architectural Ruling (Updates Legacy `docs/integrations.md` §4.3)** | **DO NOT auto-fetch or scrape `www.mcmod.cn` in Aria J5.** Remove `www.mcmod.cn` from Route B's automatic fetch allowlist! **Permitted compliant role**: **Citation / Manual Player-Link Only** (e.g., if official EN docs are unavailable or the player wants deeper Chinese community notes, Aria may offer a non-fetched reference URL or tell the player to inspect MC百科 directly in their browser). Automated access may be reconsidered **ONLY** if written authorization / an official API partnership is obtained from MC百科 maintainers. If a user opts into an external Route A/C search provider that surfaces public search snippets mentioning `mcmod.cn`, Aria MUST still NEVER directly scrape `mcmod.cn` behind anti-bot gates and MUST label any snippet `COMMUNITY_WIKI` / `SEARCH_SNIPPET`, `verified=false`, `untrusted=true`. | **Phase 2 Ruling (Aligned with Non-Bypass & Q2)** | `FROZEN_BASELINE.md` §1 & §4 Q2 |

---

### 3.6 Community Guides (`ftbwiki.org`, `Fandom`, `Reddit`, `Bilibili`, `贴吧`, Personal Blogs / YouTube) — **Excluded from Route B Default Auto-Fetch**

| Sub-Source | Access / API / Anti-Bot Reality | License / ToS Constraint (`2026-12-16`) | Gameplay Accuracy & Security Risk | J5 Ruling |
|---|---|---|---|---|
| **Fandom** (`*.fandom.com`, e.g., `minecraft.fandom.com`, `mekanism.fandom.com`, `ftb.fandom.com`) | Customized MediaWiki behind aggressive ads & bot mitigation; **explicitly prohibits scraping**. | Fandom Terms of Use (`https://www.fandom.com/terms-of-use`) **explicitly forbid** using any *"robot, spider, scraper, or other automated means to access the Services for any purpose without express written permission"* (despite underlying CC BY-SA 3.0 / CC BY-NC-SA text). | Abandoned/vandalized forks after communities migrated to `minecraft.wiki` & `wiki.createmod.net`; severe misinformation risk. | **EXPLICITLY DENYLISTED** (Ruling Q2; never auto-fetch). |
| **FTB Wiki** (`ftbwiki.org`) | Standard MediaWiki (`api.php` theoretically available; exact live availability & rate limit **`UNKNOWN`**). | Historically community **CC BY-NC-SA** (`UNKNOWN` exact current version without live footer probe). | Heavy historical skew toward MC `1.7.10` / `1.12.2` / legacy Forge; high `MISMATCH` staleness risk on `1.21.1` NeoForge; frequently conflates FTB modpack tweaks with base mods. | **NOT auto-fetched by default** in Route B; lowest tier if surfaced via optional search snippet, strict `MISMATCH`/`UNKNOWN` warning. |
| **Reddit** (`r/feedthebeast`, `r/allthemods`, etc.) | Unauthenticated scraping / `.json` tricks face `403`/`412` blocks; official Data API requires OAuth registration (`~100 QPM` non-commercial personal tier) and paid enterprise contracts (`~$12,000+/yr` floor) for commercial/AI scale. | Reddit Data API Terms (`https://redditinc.com/policies/data-api-terms`) prohibit unauthorized scraping & AI/ML model training without rightsholder permission; requires deletion compliance. **Incompatible with single-key zero-extra-auth goal.** | High noise, contradictory comments, heavy **modpack-specific bias** (e.g., ATM10/GTNH custom scripts cited as vanilla mod behavior), prompt-injection/troll risk. | **NEVER auto-fetched in Route B.** If surfaced via Route A/C search snippets, lowest authority (`SEARCH_SNIPPET`), strict untrusted sanitization + modpack caveat. |
| **Bilibili (`bilibili.com`) / 百度贴吧 / 个人博客 / YouTube** | Bilibili enforces **HTTP `412 Precondition Failed`** CDN anti-bot JS challenges + **WBI cryptographic parameter signing** (`w_rid`, `buvid3`/`buvid4`); Tieba/blogs enforce login walls, JS rendering, and WAF gates. Exact per-site limits `UNKNOWN`. | Platform ToS prohibit unauthorized automated scraping; video/creator copyright applies (`ARR` unless specified). **Never bypass `412`/WBI/login walls.** | Video transcripts rarely capture exact 1.21.1 NeoForge GUI tabs/IDs; personal blogs lack version tags and carry high stale-recipe & spam/injection risk. | **NEVER auto-fetched in Route B.** Citation/manual-search recommendation only; lowest trust if snippet-surfaced via optional Route A/C. |

---

## 4. Two-Tier Allowlist & Denylist Governance (Frozen Ruling Q2)

Integrating our Phase 2 audits with `FROZEN_BASELINE.md` §4 Q2 yields the final **Fail-Closed Allowlist Policy** for Route B direct fetching:

1. **Tier 1 — Built-In Static Allowlist (Zero Extra Keys)**:
   - `api.modrinth.com` (`PLATFORM_METADATA` / `METADATA` — **local Java resolution ONLY per Ruling Q3**)
   - `minecraft.wiki` & `zh.minecraft.wiki` (`COMMUNITY_WIKI` / `GUIDE_BODY` — **vanilla `minecraft:*` scope ONLY**, MediaWiki `api.php` + `redirects=1` + `maxlag=5`; zero Cloudflare bypass)
   - `docs.neoforged.net` (`OFFICIAL_MOD_DOC` / `GUIDE_BODY` — **NeoForge loader/datapack diagnostic scope ONLY**)
   - `api.github.com`, `github.com`, `raw.githubusercontent.com` (`OFFICIAL_MOD_DOC` — **strictly scoped to `owner/repo` verified against an installed mod's `source_url` + Modrinth cross-check**, with mandatory `ETag`/`If-None-Match`)
   - *(Explicitly **REMOVED** from legacy `docs/integrations.md` §4.3 draft: `www.mcmod.cn` -> moved to **Citation / Manual Player-Link Only** due to lack of public API + anti-bot barriers.)*
2. **Tier 2 — Cross-Verified Dynamic Official Mod Wiki Hosts (Fail-Closed)**:
   - A mod-specific documentation host (e.g., `wiki.aidancbrady.com`, `wiki.createmod.net`, `guide.appliedenergistics.org`, `*.github.io`, `*.readthedocs.io`, `*.gitbook.io`) is eligible for auto-fetch **ONLY IF ALL FIVE gates pass**:
     1. **Network Safety**: `https://` on port `443`, zero userinfo, zero IP literals (incl. octal/hex/IPv4-mapped IPv6), `HttpClient.Redirect.NEVER`, pre-flight DNS check rejecting loopback, RFC1918, link-local (`169.254.0.0/16`, `fe80::/10`), CGNAT (`100.64.0.0/10`), IPv6 ULA (`fc00::/7`), `::ffff:0:0/96`, unspecified, and multicast IPs.
     2. **Verified Project Origin**: Host comes from `wiki_url` (or `source_url`/homepage) of a **hash-, repo-, or author-verified** Modrinth (or optional BYO-key CurseForge) project matching an actually installed mod.
     3. **Domain Ownership or Vetted Doc Platform**: Host shares registered eTLD+1 with the installed mod JAR's `homepage_url` / `source_url` (e.g., `wiki.aidancbrady.com` <-> `aidancbrady.com`) **OR** resides on a vetted static documentation platform (`*.github.io`, `*.readthedocs.io`, `*.gitbook.io`) explicitly linked by that verified project.
     4. **Denylist Clean**: Host is NOT on the permanent denylist below.
     5. **Fail-Closed Default**: Any host failing checks (1)–(4) MUST NOT be auto-fetched (may only be shown to the player as an unverified external reference link if verified in local mod metadata).
3. **Permanent Auto-Fetch Denylist**:
   - `*.fandom.com` (ToS scraping ban + abandoned forks)
   - `www.mcmod.cn` / `mcmod.cn` (no official public API + anti-bot barriers -> manual player-link only)
   - `reddit.com`, `bilibili.com`, `tieba.baidu.com`, `youtube.com`, `discord.gg` / `discord.com`
   - URL shorteners (`bit.ly`, `tinyurl.com`, `t.co`, etc.), ad-monetized mod repost/mirror sites (9minecraft, etc.), and all `http://` cleartext endpoints.

---

## 5. Licensing, AI-Training Clauses & Compliance Guardrails

| Compliance Risk | Affected Sources | Mandatory Aria J5 Control |
|---|---|---|
| **Explicit AI/ML Training Prohibitions** | **Modrinth** (`modrinth.com/legal/terms`), **Reddit** (`data-api-terms`), **Weird Gloop** anti-AI-scraper stance | 1. **Ruling Q3**: Consume Modrinth `METADATA` strictly locally in Java; NEVER send `project.body` to cloud LLMs.<br>2. Never log, persist, or aggregate fetched external text into model training/fine-tuning datasets.<br>3. Warn players in docs to choose cloud API tiers with zero-training-on-API-traffic policies. |
| **NonCommercial (`NC`) & ShareAlike (`SA`) Content Licenses** | `minecraft.wiki` & `zh.minecraft.wiki` (`CC BY-NC-SA 3.0`), `wiki.createmod.net` (`CC BY-NC-SA 4.0`), `mcmod.cn` (`CC BY-NC-SA 3.0`), `ftbwiki.org` (`CC BY-NC-SA`) | 1. **NEVER bundle offline wiki dumps or mirrors inside Aria's distributed mod JAR.**<br>2. Fetch strictly on-demand per explicit player request into a bounded local ephemeral cache (`<= 1,600` char sanitized excerpts, hard cap `2,400` per **Ruling Q6**).<br>3. Always preserve attribution (`citation_label_zh` + canonical URL + license label).<br>4. Flag commercial-distribution review if Aria is ever monetized commercially. |
| **Unknown Wiki Prose Licenses** | `wiki.aidancbrady.com` (`UNKNOWN` prose license vs. MIT mod code) & arbitrary Tier 2 mod wikis | Treat conservatively as copyrighted/ARR: extract minimal factual operational summaries only, enforce strict `MAX_SANITIZED_EXCERPT_CHARS = 1,600`, always link back to the canonical official page. |
| **Proprietary API Key Non-Redistribution** | **CurseForge** Eternal API v1 (`x-api-key`) | NEVER hardcode or ship a shared developer `x-api-key` in Aria's source or JAR; keep CurseForge excluded from default single-key operation (optional user BYO key only). |
| **Anti-Bot / Cloudflare / WBI Gates** | `minecraft.wiki`, `zh.minecraft.wiki`, `mcmod.cn`, `bilibili.com`, `fandom.com`, `reddit.com` | **Zero-Bypass Rule**: Never solve/evade CAPTCHAs, JS challenges, Cloudflare WAF, or WBI signatures; never spoof browser User-Agents or rotate proxies. On `403`/`412`/`429`/challenge HTML -> abort immediately (`DEGRADE_RATE_LIMITED` / `DEGRADE_OFFLINE`). |

---

## 6. Consolidated `UNKNOWN` Register (Live Verification Required in J5 Engineering)

Every item below could not be verified from public primary docs without executing live external HTTP probes (prohibited in this offline research batch) and MUST be verified cleanly (single polite request, zero bypass) before J5 production enablement:

1. **Modrinth (`api.modrinth.com/v2`)**: Exact live `ETag` / `Cache-Control` / `304` headers and exact JSON payload on `HTTP 429` beyond `X-Ratelimit-Reset`.
2. **CurseForge (`api.curseforge.com`)**: Exact per-key numeric rate limits, `ETag`/`Cache-Control` headers, and exact ToS stance on LLM inference prompts (relevant only if an optional BYO-key adapter is ever implemented).
3. **GitHub Raw / Wiki / Pages**: Exact undocumented abuse-throttling thresholds on `raw.githubusercontent.com`, `github.com/{o}/{r}/wiki`, and `*.github.io`.
4. **Minecraft Wiki (`minecraft.wiki` & `zh.minecraft.wiki`)**: (a) Exact Weird Gloop per-IP req/min ceiling; (b) whether vanilla JDK 21 `java.net.http.HttpClient` TLS handshakes pass Cloudflare on `/api.php` without triggering anti-bot challenges; (c) exact enabled `rest.php` routes and `ETag`/`Cache-Control` headers; (d) direct live HTML footer confirmation of `Minecraft_Wiki:Copyrights` (`CC BY-NC-SA 3.0` vs. any post-fork update).
5. **Mekanism Official Wiki (`wiki.aidancbrady.com`)**: Exact wiki prose license (separate from MIT mod code), live MediaWiki API endpoint path (`/w/api.php` vs. `/api.php`), `robots.txt`, rate limits, WAF posture, and exact target Mekanism version of `Metallurgic_Infuser`.
6. **Create (`wiki.createmod.net`) & AE2 (`guide.appliedenergistics.org`) & NeoForge (`docs.neoforged.net`)**: Exact CDN rate limits, `ETag`/`Cache-Control` headers, and whether `wiki.createmod.net` exposes a JSON/API endpoint vs. static HTML only.
7. **MC百科 (`www.mcmod.cn`)**: Exact live `robots.txt` directives and live non-browser HTTP status codes (irrelevant to default auto-fetch since `mcmod.cn` is already ruled **Citation / Manual Link Only**, but recorded honestly as `UNKNOWN`).
8. **FTB Wiki (`ftbwiki.org`)**: Exact current Creative Commons version string and live `api.php` availability/rate limits (not auto-fetched by default).

---

## 7. Verified Official Documentation & Primary URL Index (`2026-12-16`)

1. **Modrinth API v2 Docs**: `https://docs.modrinth.com/api/`, `https://docs.modrinth.com/api/operations/getproject/`
2. **Modrinth Terms of Use & Mekanism Listing**: `https://modrinth.com/legal/terms`, `https://modrinth.com/mod/mekanism`
3. **CurseForge Eternal API v1 & Developer Console**: `https://docs.curseforge.com/rest-api/`, `https://console.curseforge.com/`
4. **GitHub REST API Rate Limits & Conditional Requests**: `https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api`, `https://docs.github.com/en/rest/using-the-rest-api/best-practices-for-using-the-rest-api`, `https://docs.github.com/en/rest/using-the-rest-api/getting-started-with-the-rest-api`
5. **MediaWiki API Etiquette**: `https://www.mediawiki.org/wiki/API:Etiquette`
6. **Official Minecraft Wiki (EN & ZH) & Weird Gloop**: `https://minecraft.wiki/api.php`, `https://zh.minecraft.wiki/api.php`, `https://minecraft.wiki/w/Minecraft_Wiki:Copyrights`, `https://zh.minecraft.wiki/w/Minecraft_Wiki:%E8%91%97%E4%BD%9C%E6%9D%83`, `https://weirdgloop.org/`
7. **NeoForge Official Documentation**: `https://docs.neoforged.net/docs/1.21.1/`
8. **Mekanism Official Wiki & GitHub**: `https://wiki.aidancbrady.com/`, `https://wiki.aidancbrady.com/wiki/Metallurgic_Infuser`, `https://github.com/mekanism/Mekanism`, `https://github.com/mekanism/Mekanism/wiki`
9. **Create Official Wiki & GitHub**: `https://wiki.createmod.net/`, `https://github.com/Creators-of-Create/Create`
10. **Applied Energistics 2 Official 1.21.1 Guide & GitHub**: `https://guide.appliedenergistics.org/1.21.1/`, `https://github.com/AppliedEnergistics/Applied-Energistics-2`
11. **MC百科 (`mcmod.cn`)**: `https://www.mcmod.cn/`
12. **Community Platform Terms & Policies**: `https://www.fandom.com/terms-of-use`, `https://redditinc.com/policies/data-api-terms`, `https://ftbwiki.org/`
