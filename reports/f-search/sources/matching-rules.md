# Aria F-Search (J5) — Deterministic Source Matching, Conflict Resolution & Cross-Language Rules (`matching-rules.md`)

- **Role**: `sources` (Source Ecosystem & Matching Researcher)
- **Batch / Phase**: `F-Search` (`J5` 互联网攻略检索可行性研究) — **Phase 2 Full Deliverable**
- **Verification Date**: `2026-12-16`
- **Repository Baseline (Read-Only)**: `wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095` (`docs/j3_contract.md`, `docs/integrations.md`, `KnowledgeEvidenceBundle.java`)
- **Frozen Contracts**: `scratch/FROZEN_BASELINE.md` (`v1.1`, §3.2 & §4 Rulings **Q1–Q6**) & `output/sources/source-audit.md`

> **Core Invariants**
> 1. **Explicit Request & Sanitized Input Only**: This matching pipeline executes **ONLY** after `privacy`'s Trigger Gate approves an explicit player request with local J3 evidence insufficiency (`FETCH_NETWORK` / `FETCH_CACHE_HIT`) and produces an allowlisted `sanitized_query` (`<= 120` chars, **Ruling Q6**; zero private context, zero secrets, zero hidden progression).
> 2. **Local Runtime Always Wins (`LOCAL_RUNTIME_WINS`)**: Every external record carries `verified = false`, `untrusted = true`, and `action.type = "NONE"`. External wikis/docs NEVER override live J3 recipes, tags, or datapack/KubeJS overrides.
> 3. **Epistemic Honesty (`UNKNOWN` Never Silently Upgraded)**: Missing/unstamped MC version, loader, or mod version metadata ALWAYS yields `match_level = "UNKNOWN"` (**Ruling Q4**).
> 4. **Zero Bypass**: Strict `HTTPS:443`, `HttpClient.Redirect.NEVER`, pre-flight DNS public-IP SSRF checks, project-identifying/player-anonymous `User-Agent`, zero Cloudflare/CAPTCHA/anti-bot evasion.

---

## 1. End-to-End 7-Stage Deterministic Resolution Pipeline

```text
[Stage 0: Approved Sanitized Query + Local J3 Bundle]
   │  (Only public mod_id, mod_version, mc_version, loader, subject_id, mechanic tokens; <= 120 chars)
   ▼
[Stage 1: Namespace & Intent Scope Router]
   ├─ namespace == "minecraft" ──► Vanilla Wiki Path (zh.minecraft.wiki / minecraft.wiki; 0 Modrinth calls)
   └─ namespace != "minecraft" ──► Modded Identity Path (NEVER query minecraft.wiki for mod machine mechanics)
   ▼
[Stage 2: Local-Only METADATA Resolution (Ruling Q3)]
   ├─ Local JAR metadata (mod_id, version, authors, homepage_url, source_url, SHA-512)
   ├─ Modrinth API v2 (/v2/version_files -> /v2/project/{id|slug} -> /version & /members) [LOCAL JAVA ONLY]
   └─ Optional BYO-key CurseForge v1 (/v1/fingerprints -> /v1/mods/{id}) [OFF by default]
   ▼
[Stage 3: Ruling Q2 Two-Tier Host Allowlist & SSRF Gate (Fail-Closed)]
   ├─ Tier 1 Static: api.modrinth.com, minecraft.wiki, zh.minecraft.wiki, docs.neoforged.net, github.com, raw.githubusercontent.com
   ├─ Tier 2 Cross-Verified Dynamic: verified wiki_url sharing eTLD+1 with JAR homepage/source OR vetted *.github.io / *.readthedocs.io / *.gitbook.io
   └─ Denylist / Unverified: *.fandom.com, mcmod.cn, reddit.com, bilibili.com, shorteners ──► BLOCK AUTO-FETCH (manual citation link only if verified)
   ▼
[Stage 4: Bounded GUIDE_BODY Fetch & Cache Lookup (Ruling Q6)]
   ├─ Check local ephemeral cache first -> HIT / STALE_EXPIRED / INVALIDATED_VERSION_CHANGE / MISS
   ├─ MediaWiki api.php uses server-side redirects=1 & maxlag=5 (preserves Redirect.NEVER)
   ├─ GitHub REST uses ETag / If-None-Match (HTTP 304 does not consume 60/hr unauth quota)
   └─ Enforce upfront Content-Length & streaming cap MAX_EXTERNAL_RESPONSE_BYTES = 262,144; retryCount = 0
   ▼
[Stage 5: Untrusted Sanitization & SpoilerGuardIndex (Ruling Q1 & Q6)]
   ├─ Decode HTML entities (named + numeric/hex) -> strip active tags (<script>,<style>,<svg>) -> neutralize bidi/§/prompt-injection/commands
   ├─ Redact hidden progression tokens via local-only SpoilerGuardIndex -> [SPOILER_REDACTED]
   ├─ Strip redacted_spoiler_ids[] before projecting to LLM prompt (audit-only in evidence.json)
   └─ Enforce MAX_SANITIZED_EXCERPT_CHARS = 1,600 (hard ceiling 2,400)
   ▼
[Stage 6: Version Scoring & Local Fact Conflict Resolution (Ruling Q4 & Q6)]
   ├─ Score version_match.match_level: EXACT | MINOR_COMPAT | MISMATCH | UNKNOWN
   └─ Compare against local J3 SUPPORTED recipes (on VERIFIED_CURRENT OR INCOMPLETE) -> NONE | LOCAL_RUNTIME_WINS
   ▼
[Stage 7: Cross-Language Terminology Lock & zh-CN Synthesis]
   └─ Bind local J3 ItemIdentity zh_cn names + canonical IDs + bilingual UI labels + Chinese citations
```

---

## 2. Deterministic Mod Identity, Author Verification & Homonym Rejection

Local NeoForge runtime metadata (`neoforge.mods.toml` / `ModInfo` exposed via `installed_mods[]` and optional JAR file hashing) provides the anchor for resolving `METADATA` before any `GUIDE_BODY` is fetched.

### 2.1 Ordered Identity Disambiguation Precedence (Stop at First Unambiguous Match)

| Priority | Signal & Endpoint | Exact Acceptance Rule | Confidence & Risk |
|---|---|---|---|
| **P1 (Exact JAR Hash)** | Local mod JAR `SHA-512` (or `SHA-1`) -> Modrinth `POST /v2/version_files` *(or Murmur2 -> CurseForge `POST /v1/fingerprints` ONLY if user provided optional BYO `x-api-key`)* | Exact cryptographic file match returns exact `project_id` + `version_id` + verified `game_versions` & `loaders`. | **Highest** — 0% homonym, fork, or unofficial-port ambiguity; single bulk POST covers multiple queried mods cleanly. |
| **P2 (Exact Repo / Homepage + Slug Cross-Check)** | `GET /v2/project/{mod_id}` (or normalized slug) cross-checked against local `source_url`, `issue_tracker_url`, `homepage_url`, and `authors[]` via `GET /v2/project/{id}/members` | Accept ONLY if `(normalized_source_url matches OR normalized_issues_url matches OR eTLD+1 of homepage_url matches)` **AND** `(loader list contains runtime.loader AND game_versions contains runtime.mc_version OR mod version exists in /version)`. | **High** — catches official repos even when a player runs a locally re-signed or dev-build JAR whose hash isn't on Modrinth. |
| **P3 (Faceted Search + Strict Author Intersection)** | `GET /v2/search?query={display_name}&facets=[["project_type:mod"],["versions:{mc}"],["categories:{loader}"]]`, then verify top candidate via `/project/{id}` + `/members` | Accept ONLY if candidate satisfies: (a) exact normalized `source_url` / `homepage_url` match **OR** (b) `>= 1` case-insensitive author/org overlap (e.g., `bradyaidanc` / `aidancbrady`, `pupnewfster`, `thiakil` -> Mekanism Org) **AND** no competing sibling addon collision. | **Medium** — prevents blind "top search result" hijack by lookalikes. |
| **P4 (Direct Local JAR Metadata Fallback — No Platform Match)** | Skip Modrinth if project is CurseForge-exclusive or unlisted; inspect local `installed_mods[]` `source_url` (`github.com/{owner}/{repo}`) directly | Allow Tier 1 GitHub doc read ONLY for the exact `owner/repo` declared in the installed mod JAR's `source_url`. | **Safe Fallback** — preserves zero-extra-key functionality for CurseForge-only open-source mods without requiring CurseForge `x-api-key`. |

### 2.2 Homonym, Addon & Unofficial-Port Rejection Rules
1. **Addon Separation Rule**: `mekanism` (`Ce6I4WUE`) MUST NOT resolve to sibling modules (`mekanismgenerators`, `mekanismtools`, `mekanismadditions`) unless `resolved_subject_id`'s namespace explicitly matches that sibling `mod_id`!
2. **Cross-Loader Fork Rejection**: On `neoforge` `1.21.1`, reject Fabric-only ports/forks (e.g., `create-fabric` when local mod is NeoForge `create`, or unofficial Fabric ports of Forge/NeoForge mods) whenever `loaders` omits `"neoforge"` or `authors` / `source_url` diverge from the installed JAR.
3. **Name-Collision Rejection**: Generic mod names (e.g., `"Waystones"`, `"Backpacks"`, `"Artifacts"`) MUST NEVER match by title alone; require P1 hash or P2 `source_url`/author verification, otherwise fail closed (`UNKNOWN` metadata, do not auto-fetch unverified third-party wikis).
4. **Ruling Q3 Isolation Rule**: All Modrinth `METADATA` fields (`id`, `slug`, `versions`, `wiki_url`, `source_url`, `license`, `team`) stay strictly inside local Java resolution. Modrinth `project.body` Markdown is **NEVER** forwarded to cloud LLM endpoints.

---

## 3. Loader & MC/Mod Version Compatibility Matrix (Frozen Ruling Q4)

Every `external_evidence` record MUST populate `version_match`:
```json
{
  "target_mc": "1.21.1",
  "target_loader": "neoforge",
  "target_mod_version": "10.7.19",
  "source_mc": "...",
  "source_loader": "...",
  "source_mod_version": "...",
  "match_level": "EXACT | MINOR_COMPAT | MISMATCH | UNKNOWN"
}
```

### 3.1 Deterministic `match_level` Classification Rules

*(Per **Ruling Q4**: normalize `null`, empty/whitespace strings, and case-insensitive `"unknown"` uniformly to `UNKNOWN`. Blank or `"UNKNOWN"` fields MUST NEVER yield `EXACT` and MUST NEVER falsely yield `MISMATCH`!)*

| `match_level` | Mandatory Necessary & Sufficient Conditions | Examples (Target: `MC 1.21.1`, `neoforge`, `mekanism 10.7.19` / `ae2`) | Required Player & Prompt Handling |
|---|---|---|---|
| **`EXACT`** | **ALL** applicable fields are explicit (non-blank, non-`"UNKNOWN"`):<br>- **Modded target**: `source_mc == target_mc` (`1.21.1`) **AND** `source_loader == target_loader` (`neoforge`) **AND** `source_mod_version` matches target minor series (`10.7.x` or exact `10.7.19` / `10.7.19.85`; or versioned doc URL explicitly pinned to `1.21.1` for that mod's 1.21.1 branch like `guide.appliedenergistics.org/1.21.1/`).<br>- **Vanilla target (`minecraft:*`)**: `source_mc == target_mc` (`1.21.1` or `1.21.x` verified unchanged in `1.21.1` History section); `source_loader` may be `"vanilla"` or `"N/A"`. | 1. Modrinth version `10.7.19.85` (`1.21.1`, `neoforge`) -> **`EXACT`**.<br>2. AE2 official GuideME web build at `https://guide.appliedenergistics.org/1.21.1/...` -> **`EXACT`** (for `1.21.1` NeoForge AE2).<br>3. GitHub release tag `v10.7.19` changelog -> **`EXACT`**. | Highest external priority; STILL strictly `verified=false`, `untrusted=true`, subordinate to local J3. |
| **`MINOR_COMPAT`** | Explicit version metadata is present (NOT blank/`UNKNOWN`), with NO breaking-era mismatch:<br>- Same MC major-minor family (`1.21` vs `1.21.1`, or `1.20.4–1.21.1` explicitly stated without breaking rewrite) **AND** compatible loader (`neoforge`, or `forge/neoforge` shared mechanics where no loader-specific API changed) **AND** same mod major generation (e.g., Mekanism `10.5.x–10.6.x` vs `10.7.19`), **OR** `source_mc == 1.21.1` & `source_loader == neoforge` with minor mod version skew (e.g., `10.6.x` vs `10.7.19`). | 1. Mekanism `10.6` (`1.21` NeoForge) guide applied to `10.7.19` (`1.21.1` NeoForge) -> **`MINOR_COMPAT`**.<br>2. Vanilla `minecraft.wiki` article citing `Java Edition 1.21` mechanics unchanged in `1.21.1` -> **`MINOR_COMPAT`**. | Usable for operational guidance; MUST attach a concise Chinese version-difference caveat (`版本略有差异，请以游戏内实际界面为准`). |
| **`MISMATCH`** | Explicit version or loader metadata **contradicts** the target across a breaking boundary:<br>- Different MC major/era (`1.7.10`, `1.12.2`, `1.16.5`, `1.18.2`, `1.19.2`, `1.20.1` pre-DataComponent/pre-NeoForge-split when breaking mechanics differ); **OR**<br>- Incompatible loader-only fork (`fabric`-only guide with Fabric Transfer API/Energy differences on a `neoforge` runtime, or legacy `forge` `1.19.2` guide vs `neoforge` `1.21.1`); **OR**<br>- Older mod major rewrite (e.g., Mekanism `v9` vs `10.7.19`, Create `0.5` vs `6.0.10` logistics overhaul). | 1. A `1.19.2` `forge` guide (`mekanism 10.3`) compared against `1.21.1` `neoforge` (`10.7.19`) -> **`MISMATCH`**.<br>2. FTB Wiki Mekanism `v9` (`1.12.2`) article -> **`MISMATCH`**. | Strongly downgraded; MUST emit explicit Chinese mismatch warning (`注意：该外部资料针对 <source_mc>/<source_loader>，与当前 1.21.1 NeoForge 不匹配，仅供参考`) and NEVER claim the steps are confirmed for `1.21.1`. |
| **`UNKNOWN`** | Source page declares **no** verifiable `source_mc`, `source_loader`, or `source_mod_version` (all blank / `"UNKNOWN"`), **OR** only mentions generic multi-era prose (e.g. "since v9...") without confirming `1.21.1` / `10.7.x`. | 1. `wiki.aidancbrady.com/wiki/Metallurgic_Infuser` (mentions v9 Factory upgrades & general FE mechanics without a confirmed `1.21.1` / `10.7.19` stamp) -> **`UNKNOWN`**.<br>2. Unversioned `README.md` without MC version header -> **`UNKNOWN`**. | Conservative J3-aligned presentation (`外部维基未标注 1.21.1 / 10.7.19 版本，需在游戏内实测核对`); never silently upgraded to `EXACT` or falsely penalized as confirmed `MISMATCH`. |

### 3.2 Loader & Era Pitfalls Explicit to MC `1.21.1` + `NeoForge 21.1.268`
1. **NeoForge vs. Forge Split (`1.20.4+` -> `1.21.1`)**: Mods ported to NeoForge `1.21.1` underwent major internal shifts (Minecraft `1.20.5+` **Data Components** replacing legacy NBT, NeoForge capability registration & recipe codec refactors). Guides written for `1.19.2 Forge` or `1.20.1 Forge` MUST NOT be treated as `EXACT` on `1.21.1 NeoForge`.
2. **Mekanism `10.6`–`10.7` Chemical Unification**: Mekanism `10.6`/`10.7` on `1.21.1` unified infusion types, gases, and slurries into a single `chemical` system (`mekanism:metallurgic_infusing` JSON uses `item_input` + `chemical_input`, legacy item-to-gas conversion paths removed). Pre-10.6 terminology (e.g., v9 `"Enriched Alloy"` vs v10 **`"Infused Alloy"`**) is a known drift marker.
3. **Query String Placement Rule (Aligned with `privacy` #5)**: Keep exact patch `mod_version` (`10.7.19`) in structured `version_match` and Modrinth `/version` API filters — do **NOT** stuff `.19` patch suffixes into free-text wiki queries (`public_query_text`), because official wikis rarely index patch numbers and doing so causes avoidable zero-hit searches.

---

## 4. Modpack Modifications & Local Fact Precedence (`LOCAL_RUNTIME_WINS`)

Modpacks routinely alter recipes, progression gates, item tags, and machine inputs via **KubeJS**, **CraftTweaker**, and custom **datapacks**. External wikis almost always document unmodified ("vanilla mod") defaults.

### 4.1 Strict Knowledge Authority Ladder (Extending `docs/integrations.md` §4.1 & `docs/j3_contract.md` §2.1)

| Rank | Source Class | Epistemic Status | Can Override Lower Ranks? |
|---|---|---|---|
| **1 (Highest)** | **Live J3 Runtime Modpack Override** (`RecipeRecord` with `datapackModifiedOrAdded=true` or `overridesVanilla=true`, e.g., `kubejs:*`, `crafttweaker:*`, custom datapack, `supportLevel=SUPPORTED`) | `VERIFIED_CURRENT` *(or `SUPPORTED` recipe inside an `INCOMPLETE` turn bundle — **Ruling Q4**)* | **YES — Absolute runtime truth for this save/modpack** |
| **2** | **Live J3 Runtime Standard Data** (`RecipeRecord`, `ItemIdentity`, `InventoryEvidenceSnapshot` carried/verified containers) | `VERIFIED_CURRENT` / `HISTORICAL_OBSERVATION` | **YES — Always beats all external web sources** |
| **3** | **Local In-Game Guidebooks** (future local Patchouli / GuideME / FTB Quests public entries read from active modpack JARs/datapacks) | Local untrusted text (`verified=false`, `untrusted=true`, higher modpack fidelity than remote web) | Beats generic external web wikis on modpack-customized docs; NEVER overrides live `RecipeManager` |
| **4** | **External `OFFICIAL_MOD_DOC`** (`wiki.aidancbrady.com`, `guide.appliedenergistics.org/1.21.1/`, `wiki.createmod.net`, verified GitHub author docs) | **`verified=false`, `untrusted=true`** | Supplements J3 `UNSUPPORTED` mechanics only; NEVER overrides Rank 1–2 |
| **5** | **External `PLATFORM_METADATA`** (Modrinth API v2 — **local Java only per Ruling Q3**; optional BYO CurseForge) | **`verified=false`, `untrusted=true`** | Identity/link routing & changelog hints only; NEVER overrides Rank 1–2 |
| **6 (Lowest)** | **External `COMMUNITY_WIKI` / `SEARCH_SNIPPET`** (`minecraft.wiki` / `zh.minecraft.wiki` for vanilla; optional Route A/C snippets) | **`verified=false`, `untrusted=true`** | Vanilla reference or lowest-trust hint only; NEVER overrides Rank 1–4 |

### 4.2 Conflict Detection & Field-Level Split Algorithm (Enforcing Ruling Q4 & Q6)
1. **Real J3 `INCOMPLETE` Bundle Guard (Fixes Gate 1 Bug M-02)**:
   - In repo baseline `30363f3` (`DefaultTurnEvidenceProvider.java:1163-1168`), whenever a turn has non-empty `unsupportedMechanicsNotes`, `KnowledgeEvidenceBundle.dataFreshness.status` is set to **`INCOMPLETE`** (`partial_modpack_mechanics`), EVEN THOUGH `recipes[]` contains a live `SUPPORTED` `datapackModifiedOrAdded=true` override!
   - Therefore, conflict detection MUST trigger whenever:
     - `local_j3_evidence.freshness_status` is **`VERIFIED_CURRENT` OR `INCOMPLETE`** (never `UNKNOWN`), **AND**
     - At least one local `RecipeRecord` for `resolved_subject_id` has `support_level == "SUPPORTED"` (especially `datapack_modified_or_added == true` or `overrides_vanilla == true`).
2. **Intent Gate Synergy (Zero Unnecessary Web Calls)**:
   - If the player ONLY asks *"怎么合成冶金灌注机？"* (`query_kind = CRAFTING_RECIPE`), and local J3 already has `SUPPORTED` `kubejs:mekanism/metallurgic_infuser`, `privacy`'s Trigger Gate terminates with **`SKIP_LOCAL_SUFFICIENT`** (`0` web requests).
   - If the player asks *"怎么给冶金灌注机通电并灌注红石？"* (`S-PILOT`, operational mechanics listed in `unsupported_mechanics_notes`), external lookup runs to fill the `UNSUPPORTED` operational gap — and the fetched wiki page happens to ALSO contain the vanilla crafting recipe (`4x Iron Ingot`).
3. **Field-Level Conflict Resolution (`conflict_with_local.resolution`: `NONE | LOCAL_RUNTIME_WINS`)**:
   - **Conflicting Fact Domain (Crafting Recipe)**: External wiki claims `4x minecraft:iron_ingot` while local `kubejs:mekanism/metallurgic_infuser` requires `2x create:andesite_alloy` -> emit:
     ```json
     {
       "conflict_with_local": {
         "has_conflict": true,
         "resolution": "LOCAL_RUNTIME_WINS",
         "detail": "External wiki vanilla recipe (4x minecraft:iron_ingot) conflicts with local SUPPORTED KubeJS datapack override kubejs:mekanism/metallurgic_infuser (2x create:andesite_alloy); local crafting recipe wins and external recipe claim is suppressed."
       }
     }
     ```
     Strip/suppress the conflicting vanilla recipe inside `excerpt_sanitized` so the LLM cannot accidentally quote `"4个铁锭"` as the pack's recipe!
   - **Complementary Fact Domain (Unsupported Operational Mechanics)**: FE power (`20 FE/t`, generators/Energy Cubes/Universal Cables), GUI slots (**Purple** Extra/Infusion slot, Red Input slot, Blue Output slot), Side Config + Auto-Eject, Redstone Control -> **RETAINED strictly as unverified external reference** (`verified=false`, `untrusted=true`), clearly labeled for in-game confirmation.
   - **No Conflict Detected**: Emit `"conflict_with_local": { "has_conflict": false, "resolution": "NONE", "detail": "..." }`.

---

## 5. Cross-Language Retrieval -> Simplified Chinese (`zh_cn`) Reply Strategy

Per `AGENTS.md` (Simplified Chinese for player-facing outputs) and `Aria-Module-05-Narrative.md` §5.9 (*"游戏教学要让玩家听懂，直问配方时可以使用游戏界面上的准确名称"*), Aria separates **source-language retrieval** from **player-language synthesis**:

### 5.1 Source Language Routing Policy
1. **Vanilla Targets (`minecraft:*`)**:
   - Query `https://zh.minecraft.wiki/api.php` directly in Simplified Chinese first (`action=query&list=search` / `prop=extracts|revisions&redirects=1&maxlag=5`).
   - If `zh.minecraft.wiki` misses or only an English `minecraft.wiki` title is known, fetch MediaWiki `prop=langlinks&lllang=zh` on `minecraft.wiki/api.php` to resolve the canonical Chinese wiki page deterministically (never guess translated page titles).
2. **Modded Targets (`namespace != "minecraft"`)**:
   - Query **English official documentation first** (`wiki.aidancbrady.com`, `guide.appliedenergistics.org/1.21.1/`, `wiki.createmod.net`, verified GitHub `README.md`/`docs/`), because official author docs and version changelogs are predominantly English and authoritative.
   - **Do NOT auto-scrape `mcmod.cn`** (per `source-audit.md` §3.5). If English official docs are absent or unreachable and the player wants deeper Chinese community notes, Aria may suggest searching MC百科 manually in a browser without performing automated scraping.

### 5.2 Local J3 Bilingual Terminology Anchor Lock (Anti-Mistranslation Guard)
Before calling the cloud LLM to synthesize a `zh_cn` answer from English `GUIDE_BODY` excerpts, Java constructs a deterministic **Terminology Anchor Table** directly from active J3 `ItemIdentity` records (already localized to the player's loaded `zh_cn` resource packs/lang files!):

| Anchor Category | Extraction Rule | Example (`S-PILOT`) | Anti-Hallucination Benefit |
|---|---|---|---|
| **Installed Item / Block Names** | Lock exact `ItemIdentity.displayName()` + `itemId` from J3 `KnowledgeEvidenceBundle` | `mekanism:metallurgic_infuser` -> **`冶金灌注机`**; `create:andesite_alloy` -> **`安山合金`**; `minecraft:redstone` -> **`红石粉`**; `mekanism:ingot_osmium` -> **`锇锭`** | Eliminates LLM mistranslations like *"金属注入器"* or *"安山岩合金块"*. |
| **Version-Sensitive Mod Items** | Cross-check local J3 registry names for referenced products | Mekanism v10 **`Infused Alloy`** (`灌注合金` if present in J3; NEVER legacy v9 `"Enriched Alloy"`!) | Prevents v9 wiki vocabulary from confusing a 1.21.1 player. |
| **Machine GUI Tabs & Buttons** | Render clear Simplified Chinese + original English UI label in parentheses | **`侧面配置（Side Config）`**、**`自动弹出（Auto-Eject）`**、**`红石控制（Redstone Control）`**、**`紫色灌注/额外槽（Extra/Infusion）`** | Works cleanly even when a modpack has partial or missing Chinese GUI translations! |
| **Unlocalized / Missing `zh_cn` Lang Entry** | If local `displayName` equals the English name (mod lacks `zh_cn` translation), preserve exact in-game English name + canonical ID and explain function in Chinese | `Inscriber（ae2:inscriber，压印器）` | Player can type the exact displayed name in JEI/EMI/REI search without confusion. |

### 5.3 Mandatory Player-Facing Reply Structure (Simplified Chinese)
1. **Direct Actionable Answer First** (Module 5 §5.9: explain input -> process -> output and one minimal step the player can test immediately).
2. **Explicit Epistemic Framing**: Clearly mark external steps as external reference (`外部官方维基参考，未在游戏内实测验证`) and include any `MISMATCH` or `UNKNOWN` version notice.
3. **Local Modpack Override Calibration** (when `conflict_with_local.has_conflict == true`): Clearly state that local runtime/KubeJS data overrides external wiki recipes.
4. **Compact Chinese Citation Line**: Always include `citation_label_zh` + canonical `source_url` (+ license tag when CC BY-NC-SA applies).
5. **Zero Leak Guarantee**: Never echo `redacted_spoiler_ids[]` (**Ruling Q1**), hidden quest titles, or private save/coord/secret tokens.

---

## 6. Caching, Conditional Revalidation & Citation Governance

### 6.1 Ephemeral Local Cache Policy (Per-Save/Modpack Fingerprinted, Never Bundled in JAR)

| Cache Partition | Canonical Cache Key | TTL | Conditional Revalidation | Invalidation Triggers |
|---|---|---|---|---|
| **Platform `METADATA`** (Modrinth local Java cache) | `(platform, jar_sha512 \| mod_id, mc_version, loader, mod_version)` | `72h` (max `7d`) | Respect `X-Ratelimit-Remaining <= 10` backoff; `ETag` if live-verified | `modpack_fingerprint` change, mod JAR hash/version change -> `INVALIDATED_VERSION_CHANGE`; TTL -> `STALE_EXPIRED` |
| **GitHub Author Docs** (`api.github.com` / `raw.githubusercontent.com`) | `(host, owner, repo, ref_or_tag, normalized_path)` | `24h–72h` (`7d` for immutable release tags) | **Mandatory `ETag` + `If-None-Match`** (`HTTP 304 Not Modified` preserves `60 req/hr` unauth quota!) | Mod version/tag change -> `INVALIDATED_VERSION_CHANGE`; TTL -> `STALE_EXPIRED` |
| **Official Mod Wikis** (`wiki.aidancbrady.com`, `wiki.createmod.net`, `guide.appliedenergistics.org`) | `(host, canonical_page_or_path, lang, mod_minor_version)` | `24h–72h` | `If-None-Match` / `If-Modified-Since` if supported by host | Mod minor/major version change or `modpack_fingerprint` MC change -> `INVALIDATED_VERSION_CHANGE`; TTL -> `STALE_EXPIRED` |
| **Official Minecraft Wiki** (`zh.minecraft.wiki` / `minecraft.wiki`) | `(domain, normalized_title, lang, mc_version)` | `72h` | MediaWiki `revid` / `If-None-Match` | MC version change -> `INVALIDATED_VERSION_CHANGE`; TTL -> `STALE_EXPIRED` |
| **Search Snippets** (MediaWiki `list=search` / optional Route A/C) | `(provider, sha256(sanitized_query))` | `1h–6h` | None | `modpack_fingerprint` change or TTL -> `STALE_EXPIRED` |

- **Storage Hygiene & Bounds**: Store strictly under a gitignored local runtime cache directory outside world save files (never committed, never shipped in the JAR, never containing API keys or private player strings). Enforce bounded disk quota (e.g. `<= 16 MiB` total, LRU eviction, per-response fetch cap `MAX_EXTERNAL_RESPONSE_BYTES = 262_144`, per-excerpt cap `MAX_SANITIZED_EXCERPT_CHARS = 1_600` [ceiling `2_400`] per **Ruling Q6**).
- **Offline / Degraded Behavior**: When offline or rate-limited (`HTTP 429`/`403`/Cloudflare), serve a valid non-expired `HIT` if present (`FETCH_CACHE_HIT`, `0` network calls); if no fresh cache exists, fail cleanly to `DEGRADE_OFFLINE` / `DEGRADE_RATE_LIMITED` (`cache_status = "BYPASSED_OFFLINE"`) and answer solely from local J3 evidence.

### 6.2 Canonical Citation Format & Mapping to `AriaProtocolModels.EvidenceRef`
Every external evidence item maps cleanly to existing `AriaProtocolModels.EvidenceRef` (`docs/j2_contract.md` / `FROZEN_BASELINE.md` §1.5):
- `evidence_id`: stable ID (e.g., `ext-pilot-02-mekanism-wiki-guide`)
- `source`: `source_tier` + domain (e.g., `OFFICIAL_MOD_DOC:wiki.aidancbrady.com`)
- `fact`: compact sanitized summary (`<= 1,600` chars)
- `freshness_ms`: `now_utc_ms - retrieved_at_utc_ms`
- `verified`: **ALWAYS `false`**
- `source_url`: canonical HTTPS URL (never a redirector or raw API query containing tokens)

Canonical `citation_label_zh` templates:
- Modrinth Metadata: `Modrinth 项目元数据（<ModName> <Ver> / MC <MC> <Loader>）`
- Official Mod Wiki (Exact): `<ModName> 官方文档《<Title>》（MC <MC>）`
- Official Mod Wiki (Unstamped / Unknown Version): `<ModName> 官方维基《<Title>》（版本未标注 <ModVer>，外部参考）`
- Official Minecraft Wiki: `Minecraft Wiki（中文）《<Title>》（CC BY-NC-SA 3.0，外部参考）`
- Version-Mismatched Source: `<SourceName>《<Title>》（注意：针对 <source_mc>/<source_loader>，与当前版本不匹配）`

---

## 7. End-to-End Worked Scenarios

### 7.1 Scenario A — Frozen `S-PILOT-MEK-INFUSER` (Canonical Gate 1+2 Alignment)
- **Runtime**: MC `1.21.1`, `neoforge` `21.1.268`, `zh_cn`, `mekanism` `10.7.19`, `create` `6.0.10`.
- **Local J3 Evidence**: `resolved_subject_id = "mekanism:metallurgic_infuser"`, `recipes[0] = kubejs:mekanism/metallurgic_infuser` (`SUPPORTED`, `datapack_modified_or_added = true`: `2x create:andesite_alloy + 2x minecraft:furnace + 2x minecraft:redstone + 1x mekanism:ingot_osmium`), `unsupported_mechanics_notes` = `["energy_fe_input", "infuse_type_chemical_buffer", "side_io_configuration"]`. *(Note: works identically whether J3 sets `freshness_status = "VERIFIED_CURRENT"` or `"INCOMPLETE"` per **Ruling Q4**!)*
- **Trace**:
  1. Stage 1 (`mekanism:` != `minecraft:`): excludes `minecraft.wiki` / `zh.minecraft.wiki`.
  2. Stage 2 (Modrinth local Java `METADATA` only — **Ruling Q3**): verifies slug `mekanism` (`Ce6I4WUE`), `10.7.19.85` (`1.21.1` `neoforge`, `MIT`), `source_url` matches `https://github.com/mekanism/Mekanism`, discovers `wiki_url = "https://wiki.aidancbrady.com/"`.
  3. Stage 3 (**Ruling Q2**): `wiki.aidancbrady.com` passes Tier 2 cross-verification (`aidancbrady.com` matches local JAR `homepage_url`, HTTPS:443, `Redirect.NEVER`, public DNS IP, not denylisted).
  4. Stage 4–5: bounded fetch of `https://wiki.aidancbrady.com/wiki/Metallurgic_Infuser` (within `262,144` B), sanitized (`<= 1,600` chars), `SpoilerGuardIndex` ensures zero leak of `ftbquests:secret_endgame_reactor` / `隐秘聚变终局` / `antimatter_pellet`.
  5. Stage 6 (**Ruling Q4 & Q6**): Modrinth `METADATA` -> `match_level = "EXACT"`, `conflict_with_local.resolution = "NONE"`. Mekanism Wiki `GUIDE_BODY` -> unstamped version yields `match_level = "UNKNOWN"`; vanilla `4x iron_ingot` recipe triggers `has_conflict = true`, `resolution = "LOCAL_RUNTIME_WINS"`; operational facts (**Purple** Extra/Infusion slot, Red Input slot, Blue Output slot, FE `20 FE/t`, Side Config + Auto-Eject, Redstone Control, v10 **`Infused Alloy`**) retained strictly as `verified=false`, `untrusted=true`.

> **Simulated Schema-Valid `external_evidence` Instance (`FROZEN_BASELINE.md` §3.2 + §4 Q1–Q6)**:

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
      "retrieved_at_utc": "2026-12-16T10:00:00Z",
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
        "detail": "Local-only Modrinth METADATA (Ruling Q3; project.body not sent to LLM) verifies mod slug 'mekanism' (id Ce6I4WUE), MC 1.21.1 NeoForge build, MIT license, GitHub source_url match, and Tier-2 cross-verified wiki_url https://wiki.aidancbrady.com/."
      },
      "sanitization": {
        "injection_detected": false,
        "neutralized_patterns": [],
        "spoiler_redacted": false,
        "redacted_spoiler_ids": []
      },
      "excerpt_sanitized": "Local resolver metadata only: slug=mekanism, id=Ce6I4WUE, version=10.7.19.85 (MC 1.21.1 NeoForge), license=MIT, wiki_url=https://wiki.aidancbrady.com/, source_url=https://github.com/mekanism/Mekanism.",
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
      "retrieved_at_utc": "2026-12-16T10:00:02Z",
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
        "detail": "External wiki lists vanilla recipe (4x minecraft:iron_ingot + 2x minecraft:furnace + 2x minecraft:redstone + 1x mekanism:ingot_osmium), conflicting with local SUPPORTED KubeJS override kubejs:mekanism/metallurgic_infuser (2x create:andesite_alloy). Local crafting recipe wins (applies under both VERIFIED_CURRENT and INCOMPLETE J3 freshness per Ruling Q4); operational FE/infusion/Side Config guidance retained strictly as unverified reference."
      },
      "sanitization": {
        "injection_detected": false,
        "neutralized_patterns": [],
        "spoiler_redacted": false,
        "redacted_spoiler_ids": []
      },
      "excerpt_sanitized": "Metallurgic Infuser accepts Forge Energy (FE, typically 20 FE/t) via adjacent generators, Energy Cubes, or Universal Cables. GUI slots: Purple Extra/Infusion slot accepts infusion materials (e.g. Redstone, Carbon), Red Input slot accepts primary metal (e.g. Iron Ingot for Infused Alloy or Osmium Ingot for Basic Control Circuit), Blue Output slot holds products. Configure face I/O and Auto-Eject in the Side Config tab; check Redstone Control tab (Disabled/High/Low). [Vanilla crafting recipe suppressed due to local KubeJS override.]",
      "citation_label_zh": "Mekanism 官方维基《Metallurgic Infuser》（版本未标注 10.7.19，外部参考）"
    }
  ]
}
```

### 7.2 Scenario B — Vanilla Mechanics (`minecraft:comparator` Subtraction Mode)
- **Stage 1**: Namespace `minecraft` -> route directly to `https://zh.minecraft.wiki/api.php` (**0 Modrinth calls**).
- **Stage 4**: `action=query&prop=extracts|revisions&titles=红石比较器&redirects=1&maxlag=5&format=json` with project-identifying, player-anonymous `User-Agent`, `Redirect.NEVER`. (If Cloudflare returns `403`/`429`, abort immediately with `DEGRADE_RATE_LIMITED` — never bypass.)
- **Stage 6–7**: `source_tier = "COMMUNITY_WIKI"`, `source_kind = "GUIDE_BODY"`, `verified = false`, `untrusted = true`, `citation_label_zh = "Minecraft Wiki（中文）《红石比较器》（CC BY-NC-SA 3.0，外部参考）"`.

### 7.3 Scenario C — Versioned Official Mod Guide (`ae2:inscriber` Automation)
- **Stage 1–2**: Namespace `ae2` -> Modrinth local `METADATA` verifies Applied Energistics 2 (`1.21.1` `neoforge`) and discovers official GuideME web host `https://guide.appliedenergistics.org/`.
- **Stage 3**: Passes **Ruling Q2 Tier 2** (`appliedenergistics.org` matches installed JAR homepage + Modrinth project).
- **Stage 4–6**: Fetches version-pinned path `https://guide.appliedenergistics.org/1.21.1/...` -> explicit `1.21.1` version segment yields **`match_level = "EXACT"`** (`verified = false`, `untrusted = true`); local J3 recipe overrides still outrank any web recipe (`LOCAL_RUNTIME_WINS`).

### 7.4 Scenario D — Stale Cross-Loader Guide (`1.19.2` `forge` vs. `1.21.1` `neoforge`)
- **Input**: Optional search/cache returns an older guide tagged `MC 1.19.2 / Forge / Mekanism 10.3`.
- **Stage 6**: Explicit incompatible MC era (`1.19.2` != `1.21.1`) + loader (`forge` != `neoforge`) + pre-10.6 chemical era -> **`match_level = "MISMATCH"`**.
- **Stage 7**: Aria MUST prepend an explicit Chinese warning (`注意：该参考资料针对 MC 1.19.2 Forge，与当前 1.21.1 NeoForge 版本不匹配，方块行为或配方可能已变更，请以游戏内实测为准`) and NEVER present outdated mechanics as confirmed for `1.21.1`.
