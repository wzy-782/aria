# Wave 3 Handoff — Team F: Subject-First, Version-Appropriate Doc Selection

- **Branch**: `f-search/subject-first-evidence`
- **Base**: `origin/main` @ `9ab52bcc3a4366ea6175269cf7a400a836480fb5` (PR #26; verified ancestor, 0 newer commits on `origin/main` at start and on `git ls-remote` before commit; 0 changes under `external/` between PR #24 `4745068` and `9ab52bc`)
- **Pending cross-team branch**: `origin/a-c/living-dialogue-brain` @ `363e8828817d0d9cc870a06a991ffcb0e659ddd1` (not in base; 0 file overlap with `external/` or `reports/w3-doc-selection/`)
- **Target**: Minecraft 1.21.1, NeoForge 21.1.268, Java 21 (Eclipse Temurin `21.0.13.1+2-LTS`), Gradle `8.14.2`, pure Java, zero new dependencies
- **Workspace**: Isolated worktree `/home/wangziyi_google_com/F-Search/w3-doc-selection`; owner checkout `/home/wangziyi_google_com/aria` stayed clean and untouched.

## 1. Scope and Changed Files

Both review hypotheses were reproduced on unmodified `9ab52bc` before editing, plus 10 narrow orchestrator/adapter selection gaps. Only 8 files are in this commit (5 production files totaling `+333/-66`, 2 new test files, and this handoff):

| File | Change | Role |
| --- | --- | --- |
| `mod/src/main/java/com/aria/companion/external/SourceDiscoveryOrchestrator.java` | `+167/-27` | Satisfactory-slot stopping, bounded ranked admission, shared quality/version-fit helpers, `gh-blob`/`gh-repo` ref dedup, wiki fallback deadline C3 guard, precompiled `VERSION_SUFFIX_PATTERN` |
| `mod/src/main/java/com/aria/companion/external/GitHubSourceAdapter.java` | `+59/-15` | Satisfactory-count gating in `retrieve` and `fetchDocsDirectory` (`fetchedCount < 2` kept); paired prune/sort/cap and empty-on-cancel in `buildOutcome` |
| `mod/src/main/java/com/aria/companion/external/GenericHtmlDocAdapter.java` | `+54/-16` | Quality-rank ordering for landing vs followed page, `shouldFollowLink` root/mismatch check, exact-tie-only URL segment version tie-breaker |
| `mod/src/main/java/com/aria/companion/external/MediaWikiSourceAdapter.java` | `+47/-8` | Keep best weak candidate and continue up to `MAX_CANDIDATES_PER_SITE = 3`; preserve weak fallback + non-404 failure on stop; discard on `CANCELLED` |
| `mod/src/main/java/com/aria/companion/external/PassageSelector.java` | `+6/-0` | Treat exact `/overview`, `/docs/overview`, `/wiki/overview` and site-suffixed `Main Page` / `Home` / `* README` titles as landing/index |
| `mod/src/test/java/com/aria/companion/external/W3DocSelectionTest.java` | new, 2,459 lines | 55 offline loopback tests (53 pre-edit + 2 post-snapshot precedence tests) |
| `mod/src/test/java/com/aria/companion/external/W3DocSelectionToolExecutorE2ETest.java` | new, 602 lines | 4 offline E2E tests through `DefaultPlanningToolExecutor` + `RouteBExternalKnowledgeService` + `LocalModpackKnowledgeService` |
| `reports/w3-doc-selection/HANDOFF.md` | new | This handoff |

Unchanged: protocol records, `planning/**`, `providers/**`, `ExternalKnowledgeSettings.java`, transport, URL/robots/privacy policy, `McRegistrationHooks.java`, cache storage format, `mod/build.gradle`, `client/**`, `lang/*.json`, root `STATUS.md`, existing test suites, and all budgets (`DEFAULT_MAX_HTTP_REQUESTS = 10`, `MAX_DOCUMENTS_CAP = 3`, `6,000 ms` call / `3,000 ms` request timeouts, 1-hop HTML limit, 0 new threads or model calls).

## 2. Deterministic Selection Behavior

`SourceDiscoveryOrchestrator.documentQualityRank` assigns one shared total preorder (lower is better; ties keep original discovery order via stable sort):

| Rank | Category | Slot status |
| --- | --- | --- |
| `0` | Dedicated + explicit version match (at least one non-blank page version matches a non-blank installed hint; neither mismatches) | Satisfactory (stops probing) |
| `1` | Dedicated + unknown version (page version strings stay `""`; never derived from descriptor) | Satisfactory (stops probing) |
| `2` | Dedicated + explicit version mismatch (`versionMismatchPossible=true`) | Weak fallback (keeps probing) |
| `3` | Landing/index + explicit version match | Weak fallback (keeps probing) |
| `4` | Landing/index + unknown version | Weak fallback (keeps probing) |
| `5` | Landing/index + explicit version mismatch (`versionMismatchPossible=true`) | Weak fallback (keeps probing) |

Key rules:
- **Strict admission and bounded pool**: `appendUniqueDocs` drops blank, irrelevant, and duplicate canonical-URL docs on entry, stable-sorts paired `(doc, provenance)` records, and trims to `cap` (`<= 3`). Because ranks `0..2` precede `3..5`, trimming never drops a doc that survives B3 landing pruning.
- **Fast path**: `executeModdedRetrieval` stops as soon as `satisfactoryCount >= maxDocs`, and passes `remainingSlots = maxDocs - satisfactoryCount`. Unknown-version dedicated pages stop immediately with zero extra calls.
- **B3 precedence preserved**: Any dedicated doc (`0..2`) still prunes landing docs (`3..5`). Thus a dedicated `1.19.2` guide (flagged `versionMismatchPossible=true`) is kept over a generic `1.21.1` landing page, and `GitHubSourceAdapter` does not spend an extra request on `README` when `docs/` already yielded a dedicated file.
- **Link-hop tie-breaker only**: `GenericHtmlDocAdapter.selectBestSameSiteLink` checks normalized path segments (`+2` MC, `+1` mod, once each) only when `score >= MIN_LINK_FOLLOW_SCORE` and `Double.compare(score, best.score()) == 0`. It never alters `score`, `PageVersionHints`, or returned document version fields. `normalizeVersionToken` now skips regex when `-` is absent and uses a precompiled `VERSION_SUFFIX_PATTERN` to avoid per-segment `Pattern.compile` on long URLs.
- **Cache hygiene (C3/C7)**: `DocWithProvenance` stays paired 1:1 through sorting and pruning, so query-cache TTL is capped only by the selected documents. Any non-404 failure, budget exhaustion, or skipped wiki landing fallback on deadline expiry marks the call partial and skips the 48 h query cache. `CANCELLED` always returns `CANCELLED` with empty docs and no query-cache write.

## 3. Before / After Reproducer Evidence (Synthetic Offline Loopback)

Before editing `9ab52bc`, the 57-test W3 snapshot (`53` in `W3DocSelectionTest` + `4` in `W3DocSelectionToolExecutorE2ETest`) recorded **17 PASS (positive/negative controls) and 40 FAIL**. After editing, all **40** failures flipped to PASS, all **17** controls stayed PASS, and **2** post-snapshot precedence tests also passed (**59/59 PASS**). Fixtures use never-adapted synthetic namespaces (`mossbloom`, `starfen`, `briarhearth`) with `LoopbackStubHttpTransport`.

| Case | Before (`9ab52bc`) | After (fixed) |
| --- | --- | --- |
| Repro A: same-rank landing vs dedicated (`max=1`, fwd) | `docs/` (`req=3`) FAIL | `guide/items/dew_lantern` (`req=5`) PASS |
| Repro A: same-rank reverse (`max=1`, rev) | `guide/items/dew_lantern` (`req=3`) PASS | `guide/items/dew_lantern` (`req=3`, 0 hits to `docs`) PASS |
| Repro A: `docs/` vs GitHub `docs/dew_lantern.md` (fwd/rev) | `docs/` (`req=3`, fwd failed before rev) FAIL | `.../blob/main/docs/dew_lantern.md` (`req=5` each) PASS |
| Repro A: wiki `Main_Page` fallback vs `guide` (`max=1`) | `wiki/Main_Page` (`req=4`) FAIL | `guide/items/dew_lantern` (`req=6`) PASS |
| Repro A: GitHub README vs other HTML dedicated (`max=1`) | `github.com/.../mossbloom` (`req=3`) FAIL | `mossbloom.example/items/dew_lantern` (`req=5`) PASS |
| Repro A: 1 landing + 2 dedicated / 2 landings + 1 dedicated (`max=2`) | `[guide]` / `[docs/, doc/]` (`req=5`) FAIL | `[guide, guides]` / `[guide]` (`req=7` each) PASS |
| Repro B: MC `1.19.2` or mod `1.0.0` before current (`max=1`, fwd) | `docs` (`mm=true`, `req=3`) FAIL | `guide` (`mm=false`, `req=5`) PASS |
| Repro B: wiki `1.19.2` vs `guide` `1.21.1` (`max=1`) | `wiki/Dew_Lantern` (`mm=true`, `req=3`) FAIL | `guide/items/dew_lantern` (`mm=false`, `req=5`) PASS |
| Repro B: `1.19.2` before unknown (`max=1`, fwd) | `docs` (`1.19.2, mm=true`, `req=3`) FAIL | `guide` (`mc=""`, `mod=""`, `mm=false`, `req=5`) PASS |
| Repro B: `max=2` old+cur / 1 old+2 cur | `[old, cur]` / `[old, cur1]` (`req=5`) FAIL | `[cur, old]` (`req=5`) / `[cur1, cur2]` (`req=7`) PASS |
| Repro B: old + unknown + current (`max=2` / `max=3`) | `[old, unk]` (`req=5`) / `[old, unk, cur]` (`req=7`) FAIL | `[cur, unk]` / `[cur, unk, old]` (`req=7` each) PASS |
| Gap: GitHub `/blob/1.19.2` vs `/blob/1.21.1` | `blob/1.19.2` (`req=2`) FAIL | `blob/1.21.1` (`req=3`) PASS |
| Gap: GitHub `docs/` `dew_lantern_a.md` (`1.19.2`) vs `_b.md` (`1.21.1`) | `dew_lantern_a.md` (`req=3`) FAIL | `dew_lantern_b.md` (`req=4`) PASS |
| Gap: GitHub `/wiki` root landing vs `docs/dew_lantern.md` | `.../wiki` (`req=3`) FAIL | `.../docs/dew_lantern.md` (`req=5`) PASS |
| Gap: MediaWiki 2 titles (`1.19.2` / 302 to `Main_Page`) | `Glimmer_Stag` (`req=3`) / `Main_Page` (`req=4`) FAIL | `Bog_Stag` (`req=4` / `req=5`) PASS |
| Gap: HTML `/dew_lantern` (`1.21.1`) linking `/legacy/dew_lantern` | `/legacy/dew_lantern` (`1.19.2`, `req=4`) FAIL | `/dew_lantern` (`1.21.1`, `req=4`) PASS |
| Gap: HTML `/` linking `/1.19.2/` then `/1.21.1/` | `/1.19.2/dew_lantern` (`req=4`) FAIL | `/1.21.1/dew_lantern` (`req=4`, 0 hits to `1.19.2`) PASS |
| Gap: `/overview` and `/start` (`Main Page - Mossbloom Wiki`) | `/overview` / `/start` (`req=3`) FAIL | `guide/items/dew_lantern` (`req=5` each) PASS |
| Gap: wiki fallback skipped on deadline expiry | `wiki.a`, `qPuts=1` (`req=3`) FAIL | `wiki.a`, `qPuts=0`, 0 hits to `Main_Page` (`req=5`) PASS |
| Localized CJK: `mossbloom:dew_lantern` (`露珠提灯`) landing vs GH | `docs/` (`req=3`) FAIL | `.../docs/dew_lantern.md` (`req=5`) PASS |
| Cache parity: `max=2` cold/warm; `max=2` then `max=1` | `[old, cur]` (`req=5`); `docs/` (`req=0`) FAIL | `[cur, old]` (`req=5`, warm `req=0`); `guide` (`req=0`) PASS |
| C7 TTL: old discarded landing / mismatch (1 h left) | `docs`, `ttl=3600` (`req=0`) FAIL | `guide`, `ttl=172800` (`req=2`; 49 h warm `req=0`) PASS |
| C7 TTL: fresh discarded landing, old selected dedicated (8 h left) | `docs/`, `ttl=172800` (`req=2`) FAIL | `guide`, `ttl=28800` (`req=2`; 48 h+5 s refresh `req=2`) PASS |
| Partial C3: `robots` / redirect-denylist / captcha / 429 / 500 | stopped on cand 1, `qPuts=1` (`req=3`) FAIL | kept weak, `qPuts=0` (`req=4` robots, `req=5` others); retry picks `guide` PASS |
| Partial C3: 10-request budget hit on cand 2 hop | stopped at `req=8`, `qPuts=1` FAIL | `req=10` exact, kept `docs-r2`, `qPuts=0`; retry `req=2` picks `v2` PASS |
| Cancel after weak landing / weak mismatch | `OK` with weak doc, `qPuts=1` (`req=3`) FAIL | `CANCELLED`, `docs=[]`, `qPuts=0` (`req=5`) PASS |
| Weak landing + 200 JS-only empty shell | stopped on cand 1 (`req=3`) FAIL | probed cand 2 (`req=5`), kept landing, `qPuts=1` PASS |
| E2E `DefaultPlanningToolExecutor`: landing vs dedicated (`max_docs=1`) | `docs/` (`req=3`) FAIL | `guide` (`req=5`, `inj=true`, `local_runtime_wins`); warm fresh exec `req=0` PASS |
| E2E `DefaultPlanningToolExecutor`: mismatch `max_docs=1` then `2` | `[old]` (`req=3`); `[old, cur]` (`req=2`) FAIL | `[cur]` (`req=5`, no mismatch note); `[cur, old]` (`req=0`, `provider_cache_hit`) PASS |
| Post-snapshot: `1.21.1` landing vs `1.19.2` dedicated (fwd/rev, `max=1,2`) | not in 57-test snapshot | `[guide(1.19.2, mm=true)]` (`req=5` each) PASS |
| Post-snapshot: `1.19.2` vs `1.21.1` landing (`max=1` fwd/rev, `max=2`) | not in 57-test snapshot | `[doc/]` / `[doc/, docs/(mm=true)]` (`req=5` each) PASS |

## 4. Positive and Negative Controls

- **Fast paths and reverse orders**: explicit-match first, unknown-version first, `sameRank_rev`, `mc_rev`, `mod_rev`, and `oldVsUnknown_rev` all stayed at `req=3` (0 hits to candidate 2). Same-site landing-to-dedicated hop stayed PASS (cold `req=4`, warm page-cache `req=0`).
- **Fallback preserved**: weak landing or mismatched doc is retained when candidate 2 is 404 or off-topic (`req=3` before -> `req=5` after, proving candidate 2 is probed).
- **No relevant page**: returns `NO_RESULTS` / `no_relevant_document` (cold `req=5`), warm hit `req=0` (`fromCache=true`), re-probes after the 15 min negative TTL (`req=1`).
- **All-blocked / empty / failed**: denylisted-only (`NO_RESULTS`, `req=1`), `robots.txt` (`DISABLED_BY_POLICY`/`blocked:robots_disallow`, `req=2`), bot challenge (`DISABLED_BY_POLICY`/`blocked:bot_challenge`, `req=3`), 429 (`UNAVAILABLE`/`rate_limited`, `req=3`), 500 (`ERROR`/`http_error:http_500`, `req=3`), and JS-only shell (`NO_RESULTS`, `req=3`) never return `OK` and never write positive query cache (failures are not negative-cached). Declared denylisted URLs alongside a weak doc are D4-dropped (`0` hits to `mossbloom.fandom.com`, `req=3`, `qPuts=1`).
- **Ambiguous same-name & CJK**: `mossbloom` vs `starfen` stay isolated (cold `req=6`, warm `req=0`). Unconfirmed Modrinth `briarhearth` matches (conflicting repo `req=8` probing only declared `briarhearth-real`; conflicting MC `req=4`) make 0 hits to impostor hosts. `starfen:bog_stag` (`沼泽星鹿`) resolves `/wiki/Bog_Stag` (`req=3`).
- **Local authority, privacy, and no-network controls**: `query_recipe` returns trusted `VERIFIED_CURRENT` local override (`starlit_glass`, 0 HTTP calls) and ignores the external page's stale recipe (`amber quartz` / `willow twigs`); prompt injection (`/give`) is stripped with `untrusted_external_data` and `local_runtime_wins`. Private session/save/UUID/player/coord/key/inventory markers are scrubbed (0 leaks on wire or disk, `req=3`). Construction does 0 I/O; disabled switch and direct/executor privacy refusals make 0 requests.

## 5. Commands, Counts, and JAR Audit

Fixture setup: copied (not symlinked) all 15 third-party JARs from `/home/wangziyi_google_com/aria/mod/.gametest_mods/*.jar` into `mod/.gametest_mods/` (excluded from Git). Verified `15/15` SHA-256 hashes and byte sizes against `reports/gametest/mod_inventory.json`, `0` symlinks.

1. **Baseline on `9ab52bc`** (same single-shell command as step 4):
   - `verifyJavaToolchain test build`: `BUILD SUCCESSFUL in 1m 10s`; `81` classes, `771` total, `769` passed, `2` skipped, `0` failed, `0` errors. (2 pre-existing `[removal]` warnings on `OnlinePlayerNameRegistry.java:21`.)
   - `runGameTestServer`: `BUILD SUCCESSFUL in 35s`; `46/46` required GameTests passed in `13.48 s` (22 loaded mods; `HBENCH_MAIN_03` 8 local tools; `HBENCH_MAIN_05` `passiveHits=0`).
   - Note: during the initial baseline `:downloadAssets`, NeoFormRuntime logged `↓ https://piston-meta.mojang.com/v1/packages/891309ce950fb0801459bc9c29c65c50fdda5d60/17.json` despite `--offline`.
2. **Focused BEFORE-edit** (unmodified `9ab52bc` production + 57 W3 tests):
   - `./gradlew test --tests 'com.aria.companion.external.W3DocSelection*' --offline --no-daemon --no-build-cache` -> exit 1 (`12s`), `57` total: `17` passed, `40` failed.
3. **Focused AFTER-edit** (before the final 4-line `VERSION_SUFFIX_PATTERN` precompile):
   - `./gradlew test --tests 'com.aria.companion.external.*' --offline --no-daemon --no-build-cache` -> exit 0 (`34s`), `10` classes, `193` total: `192` passed, `1` skipped (`ExternalKnowledgeLiveSmokeTest`).
4. **Final full offline run** (single shell from isolated repo root, on final code):
   ```bash
   unset ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_EXTERNAL_LIVE_SMOKE ARIA_UPDATE_GOLDENS OPENAI_API_KEY DEEPSEEK_API_KEY
   export JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21
   cd mod
   ./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache && ./gradlew runGameTestServer --offline --no-daemon --no-build-cache
   ```
   - `verifyJavaToolchain test build`: `BUILD SUCCESSFUL in 1m 2s` (`:compileJava`, `:jar`, `:test` executed; `:downloadAssets UP-TO-DATE`; `0` download lines; `0` compiler warnings on incremental compile).
   - JUnit XML (all 83 files freshly written in this run): **`83` classes, `830` total, `828` passed, `2` skipped, `0` failed, `0` errors**.
     - Delta vs baseline: `+2` classes, `+59` tests, `+59` passed (`W3DocSelectionTest` `55/55` + `W3DocSelectionToolExecutorE2ETest` `4/4`). All 8 existing `external` classes unchanged (`133` passed, `1` skipped).
     - Exact 2 opt-in skips: `ExternalKnowledgeLiveSmokeTest#liveAcceptanceSuite4aThrough4f(Path)` (gated on `-Daria.externalKnowledge.liveSmoke=true`) and `DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn()` (gated on `ARIA_LIVE_EVAL=1` plus non-blank `ARIA_LIVE_EVAL_BASE_URL`, `ARIA_LIVE_EVAL_MODEL`, and `ARIA_LIVE_EVAL_API_KEY`).
   - `runGameTestServer`: `BUILD SUCCESSFUL in 31s`; **`46/46` required GameTests passed in `13.64 s`** across `24` batches, `22` loaded mods, `0` `aria` `WARN`/`ERROR` lines, `0` `aria.external` lines, `HBENCH_MAIN_03` 8 local tools, `HBENCH_MAIN_05` `passiveHits=0, positiveControlHits=1, bodyBytes=10222`.
5. **JAR audit** (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`):
   - `1,950,874` bytes, `571` entries, `538` classes (`+1` vs PR #26's `537`: `GitHubSourceAdapter$DocWithProvenance.class`), all major version `65` (Java 21), `7` expected non-class resources, `0` non-`com/aria/companion/` classes, `0` nested JARs/archives, `0` secret-pattern matches, `0` runtime residue (`.aria_runtime`, `aria-external-knowledge.json`, `aria-cloud.json`).
   - Name-scan matches were only pre-existing production classes (`CloudConnectionTestResult`, `OfflineTestModelProvider`, `CredentialStorePort`, `CredentialStorageMode`, `SecretRedactor`, `SessionCredentialStore`); `0` JUnit, GameTest, `LoopbackStub`, or `W3DocSelection` classes.
   - Client linkage: `0` client references across all `502` common/server classes (including all `83` `com/aria/companion/external/*` classes verified via `javap -v`). The `36` client classes are `33` under `com/aria/companion/client/` plus the `3` pre-existing client-dist classes (`AriaClientMod`, `McClientHooks`, `AriaCompanionClientRenderer`).
6. **Cleanup**: Restored the 7 auto-rewritten tracked files (`reports/a-planning/run/manifest.json` and 6 files under `reports/gametest/`). `git diff --check` passed.

## 6. Evidence Separation

| Layer | Status | Scope |
| --- | --- | --- |
| Unit tests (offline) | Run, PASS | Existing repo & `external` unit suites (part of `828` passed) |
| Simulated loopback (offline) | Run, PASS | `W3DocSelectionTest` (`55/55`), `W3DocSelectionToolExecutorE2ETest` (`4/4`), and existing `external` loopback suites via `LoopbackStubHttpTransport` |
| Headless NeoForge GameTest | Run, PASS | `46/46` required tests, 22-mod fixture, `aria.externalKnowledge.enabled=false` |
| Graphical Minecraft client | **Not run** | No display/GUI client launched |
| Live cloud model | **Not run** | No API keys; `DPlanningLiveModelEvalExportTest` skipped |
| Live internet websites | **Not run** | Forbidden in this task; `ExternalKnowledgeLiveSmokeTest` skipped |

## 7. Actual Limits and Remaining Integration Work

This change does **not** guarantee coverage or optimal selection on arbitrary websites. It only ranks and selects among already-permitted Route B sources within the existing request and time budgets.

- **Selection & heuristic limits (intentional, untouched outside proved gaps)**:
  - A `1.21.1` landing page is still pruned behind a dedicated `1.19.2` page (flagged `versionMismatchPossible=true`) per B3.
  - `isLandingOrIndexUrl` does not classify `/guide`, `/items`, `/wiki/<ModName>`, `<org>.github.io/<mod>/`, `/en/latest`, or `/items/<x>/overview` as landing pages, avoiding false positives on single-page guides (such as `/guide` in `ExternalKnowledgeToolExecutorE2ETest`).
  - `GenericHtmlDocAdapter.shouldFollowLink` keeps its exact-match follow rule (lines `521-532`), so a current depth-1 page linking to an exact-match legacy page still spends 1 hop before keeping the current page (`req=4`). It also keeps the 1-hop cap (cannot recover from a body-only mismatch on link 1) and retains an unused private `landingUri` parameter.
  - `GitHubSourceAdapter` still scans only top-level `docs/` files up to `fetchedCount < 2`, keeps Case 1 (`isBlob`) returning immediately on a matched blob, and keeps Case 3d (`/wiki` fallback) gated on `collected.isEmpty()` (so a relevant README on a repo-only URL does not probe `/wiki`, preserving the 0-request cached-README invariant). Its `isTimedOut` guards at `retrieve` / `fetchDocsDirectory` do not record `TIMEOUT` when skipping after a weak doc (no reproducer).
  - `MediaWikiSourceAdapter.retrieveVanilla` does not fall back from a weak ZH page to EN (no reproducer).
  - `buildQueryCacheKey` omits `modName` when both `modId` and `namespace` are blank; `ExternalKnowledgeDiskCache` page keys omit `modId` (collides only if two mods share the exact same URL and versions). Pre-W3 query-cache entries keep their stored order until their `<= 48 h` TTL expires.
  - Extra probing on weak hits increases HTTP requests on cold misses (still strictly capped at 10 per call, e.g. `3 -> 5` on a two-host fallback, `4 -> 8` on `ambig_modrinth_diffRepo`).
- **Out-of-scope cross-team items (not edited; for lead/owner review)**:
  - **Default switch**: `ExternalKnowledgeSettings.java:45` still sets `DEFAULT_ENABLED = true` (from Wave 2). There is zero startup or background network activity (requests run only on explicit tool calls, and tests/GameTests set `aria.externalKnowledge.enabled=false`), but if the owner wants strict opt-in default-off, flip that constant in a separate change.
  - **Executor in-memory cache key**: `DefaultPlanningToolExecutor.java:1897-1903` builds `ExternalCacheKey` without `max_docs`, so calling `max_docs=1` then `max_docs=2` for the same query on one executor instance reuses the `max_docs=1` entry (the disk cache key includes `max=`).
  - **Mod-version patch granularity**: `DefaultPlanningToolExecutor.java:2158-2167` checks strict normalized equality for `modVersion`, while `SourceDiscoveryOrchestrator` uses `strictPatch = false` (e.g. `2.3.0` vs `2.3.5` is treated as matching/satisfactory by Route B, then flagged `versionMismatchPossible=true` by the executor).
  - **Pre-existing warning**: `OnlinePlayerNameRegistry.java:21` emits 2 `[removal]` deprecation warnings for `EventBusSubscriber.bus()`.
