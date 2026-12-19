# Wave 3 Handoff — Team F: Subject-First, Version-Appropriate Doc Selection

- **Branch**: `f-search/subject-first-evidence` (continues reviewed head `51cb38405d1a216de886cd627d09cda8c4596968`; not yet merged into `main`; no PR opened)
- **Base / merge**: Initial commit `51cb384` branched from `9ab52bcc3a4366ea6175269cf7a400a836480fb5` (PR #26). For this follow-up, fetched `origin/main` at `b88acf89a5cbf8e250822ac801b5e27bb3161ead` (verified ancestor `cae3de63254b36f64b88c1a948f4e0f30668b0d0`, PR #27; also includes PR #28 `72bf932` combat-interaction guard and PR #29 `b88acf8` shared-life pilot; 0 overlap with `external/`). Merged cleanly without rebase as `3b0dfd233a0b7c0b190c069c2d2d95a776375cfd`.
- **Target**: Minecraft 1.21.1, NeoForge 21.1.268, Java 21 (Eclipse Temurin `21.0.13.1+2-LTS`), Gradle `8.14.2`, pure Java, zero new dependencies.
- **Workspace**: Isolated Git worktree; shared owner checkout stayed clean and untouched.

## 1. Scope and Changed Files

This follow-up commit (on top of merge `3b0dfd2`) changes 7 files: 5 production files (`+314/-98`), `W3DocSelectionTest.java` (`+641/-0`), and this handoff. Cumulative diff vs `origin/main` (`b88acf8`) stays strictly inside the 8 owned files (`+587/-104` across the 5 production files):

| File | Follow-up (vs `3b0dfd2`) | Cumulative (vs `b88acf8`) | Role |
| --- | --- | --- | --- |
| `mod/src/main/java/com/aria/companion/external/SourceDiscoveryOrchestrator.java` | `+173/-36` | `+305/-28` | 5-tier strict version ranking, `isSatisfactoryRank`, `computeRemainingSlots`, `descriptor`-aware landing calls, `gh-repo` `subPath` dedup |
| `mod/src/main/java/com/aria/companion/external/PassageSelector.java` | `+60/-11` | `+64/-9` | `hasSpecificObject`, `titleMatchesSubject`, 3-arg `isLandingOrIndexUrl` (root/docs-root always-landing vs conditional deeper index/home), earliest-separator `stripSiteTitleSuffix` |
| `mod/src/main/java/com/aria/companion/external/GitHubSourceAdapter.java` | `+40/-15` | `+90/-21` | Top-`cap` `countSatisfactory` via separate sorted `int[]` (1:1 provenance kept), `descriptor`-aware landing pruning |
| `mod/src/main/java/com/aria/companion/external/GenericHtmlDocAdapter.java` | `+37/-34` | `+79/-38` | Single-pass landing evaluation, zero extra hop at `cap == 1` for satisfactory subject-titled pages, unused `landingUri` removed, `descriptor`-aware landing checks |
| `mod/src/main/java/com/aria/companion/external/MediaWikiSourceAdapter.java` | `+4/-2` | `+49/-8` | Immediate return gated on `isSatisfactoryRank(rank) && rank < bestWeakRank` |
| `mod/src/test/java/com/aria/companion/external/W3DocSelectionTest.java` | `+641/-0` | new, 3,100 lines | 70 offline tests (55 prior with 1 strengthened, 13 pre-edit new, 2 post-snapshot new) |
| `mod/src/test/java/com/aria/companion/external/W3DocSelectionToolExecutorE2ETest.java` | unchanged | new, 602 lines | 4 offline E2E tests through `DefaultPlanningToolExecutor` + `RouteBExternalKnowledgeService` + `LocalModpackKnowledgeService` |
| `reports/w3-doc-selection/HANDOFF.md` | updated | new | This handoff (also removes 3 local filesystem paths from `51cb384`) |

Unchanged: `DefaultPlanningToolExecutor` and `planning/**`, protocol records, `providers/**`, `ExternalKnowledgeSettings.java`, `TextAndHtmlExtractor.java`, transport, URL/robots/privacy policy, `McRegistrationHooks.java`, cache storage format, `mod/build.gradle`, `client/**`, `lang/*.json`, root `STATUS.md`, existing non-W3 test suites, and all budgets (`DEFAULT_MAX_HTTP_REQUESTS = 10`, `MAX_DOCUMENTS_CAP = 3`, `6,000 ms` call / `3,000 ms` request timeouts, 1-hop HTML limit, 0 new threads or model calls).

## 2. Current Deterministic Selection Behavior

`SourceDiscoveryOrchestrator.documentQualityRank` uses one shared 5-tier version preorder (`LANDING_RANK_OFFSET = 5`, `null` -> `10`; lower is better; ties keep discovery order via stable sort). `isExplicitVersionMismatch`, `normalizeVersionToken`, and `parseNumericVersionSafe` stay unchanged so tolerant compatibility warnings (`versionMismatchPossible`) remain separate from exact ranking.

| Dedicated / Landing | Tier | Meaning | Dedicated slot status |
| --- | --- | --- | --- |
| `0` / `5` | `EXACT_MATCH` | Every non-blank target field (at least 1) strictly matches; no inexact or mismatch | Satisfactory (stops probing) |
| `1` / `6` | `PARTIAL_MATCH` | At least 1 non-blank target field strictly matches; other target blank on page | Satisfactory (stops probing) |
| `2` / `7` | `COMPATIBLE_INEXACT` | No hard mismatch (`mm=false`), but a stated field is non-exact vs target (e.g. `2.3.1`, `2.3`, `2.3.x`, `2.3.0.1`, `2.3.0-beta`, `2.3.0+`, `1.21` vs `1.21.0`) | Weak (keeps probing) |
| `3` / `8` | `UNKNOWN` | No stated field compared against a non-blank target (stays `""`; delimiter-only treated as unstated) | Satisfactory (stops probing) |
| `4` / `9` | `MISMATCH` | `isExplicitVersionMismatch` or `alreadyFlaggedMismatch` (`mm=true`) | Weak (keeps probing) |

Key rules:
- **Strict version equality**: trims, lowercases, strips leading `v` before a digit, and strips `+build` only when non-empty after `+` (so `2.3.0+` stays inexact). It does not pad missing `.0`, truncate 4th segments, or strip `-alpha`/`-beta`/`-rc*` or loader suffixes. For `modVersion`, an `MC-` prefix is split only when the remainder starts with a digit or `v`+digit; a page-only `MC-` prefix is stripped only when `targetMc` is non-blank and strictly matches it (kept unstripped when `targetMc` is blank).
- **Non-monotone `2 < 3` handling**: `COMPATIBLE_INEXACT` (`2`) outranks `UNKNOWN` (`3`) so an unversioned page does not displace a same-minor `2.3.1` page, yet `2` keeps probing for `0`/`1` while `3` keeps the existing unknown-version fast path. When `collected` holds any dedicated rank-`2` doc, `computeRemainingSlots` uses `maxDocs - count(rank <= 1)` so an evictable rank-`3` doc cannot shrink the next candidate's slot budget. `MediaWikiSourceAdapter` returns early only when `rank < bestWeakRank`, and `GitHubSourceAdapter.countSatisfactory` counts only the top `cap` ranks.
- **General index classification**: `index`, `index.html`, `index.htm`, `index.md`, `index.php`, `home`, `home.html`, `home.htm`, and `home.md` are always landing at query-less root (`""`), `/docs`, and `/doc` (plus `github.com/{owner}/{repo}/wiki/home`), alongside existing always-landing roots, `/overview`, `/docs/overview`, `/wiki/overview`, `readme`, `main_page`, and titles `main page` / `* readme`. Deeper index/home paths (e.g. `/items/dew_lantern/index`, `/wiki/Index`, `/w/index.php?title=Index`) and bare `index` / `home` titles (raw or after earliest-separator `stripSiteTitleSuffix`) are landing unless `hasSpecificObject(descriptor)` (excluding `MOD`) and `titleMatchesSubject` hold. Substring-only names like `index_card`, `Corporea_Index`, and `Dew Lantern Index` are never flagged.
- **Single-slot hop stop**: `GenericHtmlDocAdapter.shouldFollowLink` still hops on null, irrelevant, or non-satisfactory landing pages (index, `2.3.1`, `1.19.2`). At `cap == 1`, it stops with 0 extra hop when `hasSpecificObject(descriptor)` and `titleMatchesSubject` hold. Non-subject-titled hubs (e.g. `/wiki/MyMod` titled `MyMod Wiki`), `MOD`/null descriptors, and `cap > 1` keep the existing score rule.
- **GitHub subpath dedup**: `candidateDedupKey` appends `subPath` to `gh-repo:` (`gh-repo:owner/repo:ref:subpath`), keeping `tree/main/docs/legacy` and `tree/main/docs/current` distinct while still deduplicating repo root with `/issues`, `/pulls`, `/releases`, and `/discussions` (all `ref=""`, `subPath=""`).
- **Preserved from `51cb384`**: strict relevance admission, bounded pool trimmed to `cap <= 3`, B3 pruning (any dedicated `0..4` prunes landing `5..9`), 1:1 `DocWithProvenance` pairing for C7 TTL, C3 non-caching on partial/failed/budget/deadline-skipped reads, `CANCELLED` returning empty docs, and exact-tie-only HTML versioned-link tie-breaking (with precompiled `VERSION_SUFFIX_PATTERN`).

## 3. Follow-Up Before / After Evidence (Synthetic Offline Loopback)

On unmodified `3b0dfd2` production code, the 72-test W3 snapshot (`68` in `W3DocSelectionTest` + `4` in `W3DocSelectionToolExecutorE2ETest`) recorded **62 PASS and 10 FAIL** (9 new + 1 strengthened; 0 errors). After the fix, all **10** failures flipped to PASS, all **62** prior/control passes stayed PASS (101 prior observation lines unchanged), and **2** post-snapshot tests plus extra strict-tier assertions also passed (**74/74 PASS**). Loopback fixtures use synthetic `.example` hosts and namespaces (`mossbloom`, `starfen`, `briarhearth`); unit-only index assertions also use `Corporea_Index` and `waystones:waystone` on `.example` URLs.

| Case | Before (`3b0dfd2`) | After (fixed) |
| --- | --- | --- |
| 1. `2.3.1` before `2.3.0` (`max=1`, fwd) | `docs` (`2.3.1, mm=false, req=3`) FAIL | `guide` (`2.3.0, mm=false, req=5`) PASS |
| 1. `2.3.0` before `2.3.1` (`max=1`, rev control) | `guide` (`2.3.0, req=3`, 0 hits to `docs`) PASS | unchanged (`req=3`) PASS |
| 1. `2.3.1` vs 404 / `1.0.0` / unversioned `""` | kept `2.3.1`, `req=3` (no probe) FAIL | kept `2.3.1` (`mm=false`), `req=5` each PASS |
| 1. `2.3` vs `2.3.0`; `(1.21.1,2.3.1)` vs `2.3.0` / both | stopped on cand 1 (`req=3`) FAIL | exact `guide` (`req=5` each) PASS |
| 1. `2.3.1` -> `""` -> `2.3.0` (`max=1`) | stopped on `2.3.1` (`req=3`) FAIL | `exact_mod` (`2.3.0, req=7`) PASS |
| 1. `max=2` `(1.21.1,"")` vs `(1.21.1,2.3.0)` | `[docs, guide]` (`req=5`) FAIL | `[guide, docs]` (`req=5`) PASS |
| 1. `versionFitRank` tiers (incl. `2.3.0-beta`, `2.3.0.1`, `2.3.x`, `1.19.2-2.3.0`, `1.21` vs `1.21.0`) | `exact=partial=inexact=0, unk=1, mm=2` FAIL | `exact=0, partial=1, inexact=2, unk=3, mm=4`; `mm=false` PASS |
| 1. MediaWiki `2.3.1` -> `""` -> `2.3.0` (and `-> 404`) | `Legacy_Dew_Lantern` (`2.3.1, req=3`) FAIL | `Dew_Lantern` (`2.3.0, req=5`); 404 keeps `2.3.1` (`req=5`) PASS |
| 1. Post-snapshot: `max=2` `2.3.1` + `""` + GH 2 exact | not in 72-test snapshot | `[dew_lantern_a.md, dew_lantern_b.md]` (`req=8`) PASS |
| 2a. `/docs/index` (title/H1 `Index`) vs dedicated | `docs/index` (`req=3`) FAIL | `guide` (`req=5`); warm `req=0` `fromCache=true`; C7 `ttl=172800` (`req=2`) PASS |
| 2a. `/start` (`Index`, `Index - Mossbloom Docs`), `/docs/index.md` | stopped on cand 1 (`req=3` each) FAIL | `guide` (`req=5` each) PASS |
| 2a. Negative controls (`index_card`, `Corporea_Index`, `dew_lantern/index`, `wiki/Index`) | not penalized (`req=3`; `max=2` `req=2`) PASS | unchanged PASS |
| 2a. Post-snapshot: `MOD`, root/docs-root `index`/`home`, `wiki/Home`, `waystones`, `Index \| Mossbloom - Official Docs` | not in 72-test snapshot | all expected `true`/`false` PASS |
| 2b. `/dew_lantern` (`1.21.1/2.3.0`) linking `/legacy/dew_lantern` (`max=1`) | kept `/dew_lantern`, `req=4` (1 hop) FAIL | kept `/dew_lantern`, `req=3` (0 hops) PASS |
| 2b. Controls: weak `1.19.2`, weak `2.3.1`, hub `/guide`, `max=2` | all hopped (`req=4` each) PASS | unchanged (`req=4` each) PASS |
| 2c. GitHub `tree/main/docs/legacy` (`1.19.2` / `2.3.1`) vs `docs/current` | `docs/legacy/dew_lantern.md` (`req=3`) FAIL | `docs/current/dew_lantern.md` (`req=5` each) PASS |
| 2c. Control: repo root + `/issues` dedup | `NO_RESULTS`, `req=5` (1 `readme`, 1 `wiki`) PASS | unchanged (`req=5`) PASS |

Post-snapshot assertions inside `reproB_versionFitRank_strictTiersAndTolerantMismatch` also passed: `2.3.0+` (`inexact`), `1.2.0-beta` vs `beta` (non-exact) and vs `1.2.0` (`inexact`), `1.2.0-beta.1` vs `beta.1` (`inexact`), `", ,"` (`unknown`), `1.19.2-2.3.0` with blank `targetMc` (`inexact`), and `request == null` / `null` doc (`10` / `unknown`).

Prior `51cb384` controls (all still passing inside the 74 W3 tests): 40/40 initial selection/C3/C7/E2E fixes, 17 initial positive/negative controls, and 2 B3 precedence tests (`1.21.1` landing vs `1.19.2` dedicated; `1.19.2` vs `1.21.1` landing), including `local_runtime_wins`, prompt-injection stripping, privacy scrubbing/refusal, zero startup I/O, disabled switch, 15 min negative cache, and 10-request budget cap.

## 4. Commands, Counts, and JAR Audit

Fixture check: `mod/.gametest_mods/` holds 15 locally copied (0 symlinks, excluded from Git) third-party JARs, verified `15/15` SHA-256 and `size_bytes` matches against `reports/gametest/mod_inventory.json`. All commands below ran locally with `JAVA_HOME` pointing at the project's JDK 21 (`.tools/jdk-21`) and with the 7 environment variables in step 3 unset.

1. **Focused BEFORE-edit (local diagnostic, `3b0dfd2` prod + 72 W3 tests)**:
   - `./gradlew test --tests 'com.aria.companion.external.W3DocSelection*' --offline --no-daemon --no-build-cache` -> exit 1 (`15s`), `72` total: `62` passed, `10` failed. (`:compileJava` printed a deprecation note on `AriaCompanionEntity.java` from merged PR #28, outside allowlist.)
2. **Focused AFTER-edit (local diagnostic, final code)**:
   - `./gradlew test --tests 'com.aria.companion.external.*' --offline --no-daemon --no-build-cache` -> exit 0 (`35s`), `10` classes, `208` total: `207` passed, `1` skipped (`ExternalKnowledgeLiveSmokeTest`).
3. **Final full offline run (single shell from isolated repo root, final code)**:
   ```bash
   unset ARIA_W3_CONTINUITY_STRICT ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY
   cd mod
   ./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache && ./gradlew runGameTestServer --offline --no-daemon --no-build-cache
   ```
   - `verifyJavaToolchain test build`: `BUILD SUCCESSFUL in 1m 3s` (`:jar` and `:test` executed; `:compileJava` and `:compileTestJava` were `UP-TO-DATE` from step 2; `:downloadAssets UP-TO-DATE`; `0` download lines).
   - JUnit XML (all 84 files freshly written in this run): **`84` classes, `850` total, `848` passed, `2` skipped, `0` failed, `0` errors**.
     - Delta vs lead baseline on `51cb384` (`83` classes, `828` passed, `2` skipped): `+1` class / `+5` passed from PR #28 (`W3CombatInteractionTest` `5/5`), plus `+15` passed in `W3DocSelectionTest` (`55 -> 70`). All 8 existing `external` classes unchanged (`133` passed, `1` skipped).
     - Exact 2 opt-in skips: `ExternalKnowledgeLiveSmokeTest#liveAcceptanceSuite4aThrough4f(Path)` (gated on `-Daria.externalKnowledge.liveSmoke=true`) and `DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn()` (gated on `ARIA_LIVE_EVAL=1` plus non-blank `ARIA_LIVE_EVAL_BASE_URL`, `ARIA_LIVE_EVAL_MODEL`, and `ARIA_LIVE_EVAL_API_KEY`).
   - `runGameTestServer`: `BUILD SUCCESSFUL in 35s`; **`53/53` required GameTests passed in `14.90 s`** across `31` batches (`+7` tests / `+7` batches from PR #28 vs `46/46` on `51cb384`), `22` loaded mods, `0` `aria` `WARN`/`ERROR` lines, `0` `aria.external` lines, `HBENCH_MAIN_03` 8 local tools, `HBENCH_MAIN_05` `passiveHits=0, positiveControlHits=1, bodyBytes=10222`.
4. **JAR audit** (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`):
   - `1,953,731` bytes, SHA-256 `e099c64d77705ffdf82d07906ca2695f9b13e852aee476419510f215ca7d646d`, `571` entries (`26` dirs, `538` classes, `7` expected non-class resources: `MANIFEST.MF`, `neoforge.mods.toml`, `en_us.json`, `zh_cn.json`, `sounds.json`, `aria_companion.png`, `ember_field.png`).
   - All `538` classes are major version `65` (Java 21). `0` non-`com/aria/companion/` classes, `0` nested JARs/ZIPs, `0` secret-pattern hits, `0` JUnit/GameTest/`LoopbackStub`/`W3DocSelection`/`W3Combat` classes (name-scan hits are only the pre-existing production classes `CloudConnectionTestResult`, `OfflineTestModelProvider`, `CredentialStorePort`, `CredentialStorageMode`, `SecretRedactor`, `SessionCredentialStore`), and `0` runtime residue (`.aria_runtime`, `aria-external-knowledge.json`, `aria-cloud.json`).
   - Client linkage: `0` references (slash or dot) across all `502` common/server classes to Minecraft/NeoForge/Aria client packages, `blaze3d`, `lwjgl`, `AriaClientMod`, `AriaCompanionClientRenderer`, `McClientHooks`, or `UxClientHooks`; all `83` `external` classes also checked with `javap -v` (`0` hits). The `36` client classes are `33` under `client/` plus the 3 pre-existing client-dist classes.
5. **Cleanup & review**: Restored the 7 auto-rewritten tracked report files (`reports/a-planning/run/manifest.json` and 6 files under `reports/gametest/`). Independent read-only review (`reviewer-w3`) passed with 0 blocking defects.

## 5. Evidence Separation

| Layer | Status | Notes |
| --- | --- | --- |
| Local unit & loopback fixtures | Run, PASS | `848` passed, `2` skipped (synthetic `LoopbackStubHttpTransport`; not real websites) |
| Local headless NeoForge GameTest | Run, PASS | `53/53` required tests, 22-mod fixture, `aria.externalKnowledge.enabled=false` |
| Remote CI | **Not run** | All checks above are local runs; no PR opened |
| Graphical Minecraft client | **Not run** | No GUI client launched |
| Live cloud model / live websites | **Not run** | No API keys; both opt-in live tests skipped |

## 6. Known Limits and Remaining Integration Work

- **Version extraction & ranking limits**:
  - `TextAndHtmlExtractor` (outside allowlist) truncates `2.3.0-beta` to `2.3.0` and returns `""` for `1.19.2-2.3.0`, `2.3.x`, and `2.3.0+build`; those strict-tier cases are verified directly via `versionFitRank`, not HTML parsing.
  - Because loader/prerelease suffixes stay unstripped for exact matching, when an installed JAR reports e.g. `2.3.0-neoforge` or `0.1.0-beta.5`, HTML pages stating `2.3.1` and `2.3.0` both land in rank `2` and tie on discovery order.
  - Because `isExplicitVersionMismatch` stays unchanged, `1.19.2-2.3.0` vs `2.3.0` (with `targetMc=1.21.1`) stays rank `2` (`mm=false`), and standalone `1.21.1-v2.3.0` vs `2.3.0` is flagged as mismatch before the strict `v`+digit branch runs.
  - `["", 2.3.1]` stops at `""` (`req=3`) while `[2.3.1, ""]` keeps `2.3.1` (`req=5`) by design. Across candidates, a second multi-doc adapter does not know candidate 1 already holds rank `2`, so it may stop on its own first rank-`3` doc before a later `2.3.0` doc.
  - `GitHubSourceAdapter.countSatisfactory`'s `docs.size() > limit` branch was checked by code review rather than a dedicated `wiki -> docs/a -> docs/b` test.
- **Index, hop, and subpath limits**:
  - `TextAndHtmlExtractor` prefers `<title>` over `<h1>`, so `<title>Site</title><h1>Index</h1>` at a non-index URL stays unflagged, as do site-prefix titles like `Mossbloom Docs - Index` and non-standard paths (`/guide`, `/items`, `/wiki/<ModName>`, `<org>.github.io/<mod>/`, `/en/latest`, `/items/<x>/overview`).
  - Query-only (`descriptor == null` or `MOD`) lookups treat `/items/<x>/index` as landing. `MediaWikiSourceAdapter` line 205 keeps the 2-arg call (empty title), so a literal `Index` item at `/wiki/Index` retries once via HTML fallback only if `/wiki/Index` 404s. Pluralization in `titleMatchesSubject` can match a hub like `/wiki/Waystones` titled `Waystones Wiki` for `waystones:waystone` at `cap == 1`.
  - Empty/404 sibling `tree/` subpaths can re-try un-negative-cached `readme?ref=...` and `/wiki` (still bounded by the 10-request budget and C3). `tree/main` and `tree/main/docs` have distinct dedup keys (disk cache and canonical-URL dedup prevent duplicate docs).
  - Unchanged from `51cb384`: B3 keeps a dedicated `1.19.2` page over a `1.21.1` landing; `GenericHtmlDocAdapter` keeps its 1-hop cap; `GitHubSourceAdapter` scans top-level `docs/` (`fetchedCount < 2`), keeps Case 1 (`isBlob`) and Case 3d (`/wiki`) and `isTimedOut` guards as before; `MediaWikiSourceAdapter.retrieveVanilla` does not fall back from weak ZH to EN; `buildQueryCacheKey` omits `modName` when `modId` and `namespace` are blank; `ExternalKnowledgeDiskCache` page keys omit `modId`; pre-existing query-cache entries expire within `<= 48 h`.
- **Out-of-scope cross-team items (not edited)**:
  - `ExternalKnowledgeSettings.java:45` still sets `DEFAULT_ENABLED = true` (zero startup/background traffic; tests/GameTests set `aria.externalKnowledge.enabled=false`). Flip separately if strict default-off opt-in is desired.
  - `DefaultPlanningToolExecutor.java:1897-1903` omits `max_docs` from its in-memory `ExternalCacheKey` (left to the separate planning integration pass). Lines `2158-2167` still flag `2.3.1` vs `2.3.0` (and `2.3.0` vs `2.3.0-neoforge`) as `versionMismatchPossible=true` via raw lowercase equality, whereas Route B now prefers exact `2.3.0` during ranking while keeping `isExplicitVersionMismatch` tolerant (`false`) on `2.3.1`.
  - `OnlinePlayerNameRegistry.java:21` retains 2 pre-existing `[removal]` deprecation warnings for `EventBusSubscriber.bus()`.
