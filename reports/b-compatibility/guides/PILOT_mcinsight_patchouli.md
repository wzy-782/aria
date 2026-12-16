# Phase 1 Pilot — McInsight (`0.1.0-beta.5`) Java-Side Boundary, Patchouli (`1.21.1-93-NEOFORGE`) Visibility & Tri-Domain Separation

- **Owner Role**: `guides`
- **Status**: **Phase 1 Pilot (`PILOT`) — Ready for Coordinator Cross-Review**
- **Target Baseline**: `30363f3fce92d64a106391eed2f660282293e095` (`wzy-782/aria`, `main`; `Minecraft 1.21.1`, `NeoForge 21.1.268`, `Java 21`, `v1.5.0-java-j3`)
- **Evidence Discipline**:
  - **Documented**: Directly observed in upstream source files, `LICENSE`, and `docs/ARCHITECTURE.md` at pinned upstream tags/commits.
  - **Observed**: Directly observed via local `javap` / `unzip` / Python inspection of read-only JARs in `/home/wangziyi_google_com/aria/mod/.gametest_mods/` and baseline files in `/home/wangziyi_google_com/B-Compatibility/scratch/repo/`.
  - **Inferred**: Architectural boundaries and integration recommendations derived strictly from Documented + Observed facts.
  - **Unknown / Not Live-Verified**: Explicitly marked where headless Linux / non-running client prevents runtime execution.

---

## 0. Inspected Primary Sources & Versions

| Subject | Version / Tag | Local Read-Only Artifact / Baseline Path | Primary Upstream Source & License |
|---|---|---|---|
| **McInsight** | `0.1.0-beta.5` | `/home/wangziyi_google_com/aria/mod/.gametest_mods/mcinsight-neoforge-1.21.1-0.1.0-beta.5.jar` | `https://github.com/minetake01/McInsightMCP` (`v0.1.0-beta.5`, commit `1e8ec3e16c882c0797e4b4357db68038be41f7b1`) — **MIT** (`LICENSE`, `META-INF/neoforge.mods.toml`) |
| **Patchouli** | `1.21.1-93-NEOFORGE` | `/home/wangziyi_google_com/aria/mod/.gametest_mods/Patchouli-1.21.1-93-NEOFORGE.jar` | `https://github.com/VazkiiMods/Patchouli` (`release-1.21.1-93`) — **CC-BY-NC-SA-3.0** (`LICENSE`: Creative Commons Attribution-NonCommercial-ShareAlike 3.0 Unported; `META-INF/neoforge.mods.toml`: `CC BY-NC-SA 3.0`) |
| **Create** *(reference sample)* | `6.0.10` | `/home/wangziyi_google_com/aria/mod/.gametest_mods/create-1.21.1-6.0.10.jar` | `LicenseRef-Create-Mod-License` (`reports/gametest/summary.md`) |
| **Apotheosis** *(real Patchouli book audit)* | `8.9.0` | `/home/wangziyi_google_com/aria/mod/.gametest_mods/Apotheosis-1.21.1-8.9.0.jar` | `MIT License (code) / All Rights Reserved (assets)` (`META-INF/neoforge.mods.toml`; `reports/gametest/summary.md` records `LicenseRef-All-Rights-Reserved` — book assets remain ARR) |
| **Aria J3 Baseline** | `30363f3` (`v1.5.0-java-j3`) | `/home/wangziyi_google_com/B-Compatibility/scratch/repo/docs/j3_contract.md`, `docs/integrations.md`, `reports/gametest/summary.md`, `DefaultTurnEvidenceProvider.java`, `DefaultInformationVisibilityPolicy.java`, `RuntimeRegistryAndRecipeCapture.java` | **MIT** (`aria_local`) |

> **Baseline Doc Note**: `docs/integrations.md` §1–2 documents the J1/J2 Python+Node `mcinsight-mcp-server@0.1.0-beta.5` (`npx`, Node `>=22.12`) design, while `docs/j3_contract.md` and `docs/integrations.md` §7 switched Aria to pure Java 21 with zero Python, zero Node.js, and zero external MCP daemon. `reports/gametest/summary.md` §5 confirmed that `mcinsight` `0.1.0-beta.5` loads on `Dist.DEDICATED_SERVER` without starting `InsightHttpServer`.

---

## 1. McInsight (`0.1.0-beta.5`) Java-Side Reusable Boundary

### 1.1 Runtime Execution Matrix (`Dist.CLIENT` vs `Dist.DEDICATED_SERVER` vs Integrated Server)

Verified directly in `McInsightNeoForge.java`, `McInsightNeoForgeClient.java`, `McInsightCommon.java`, `MainThreadExecutor.java`, `GameAccess.java`, and `ClientStateAccessor.java` (**Documented + Observed in JAR bytecode**):

| Component / Lifecycle Hook | `Dist.CLIENT` (Multiplayer Remote) | `Dist.CLIENT` + Integrated Server (Singleplayer) | `Dist.DEDICATED_SERVER` (incl. `GameTestServer`) |
|---|---|---|---|
| **Mod Entry (`McInsightNeoForge`)** | `FMLEnvironment.dist == Dist.CLIENT` branch: binds `NeoForgeTransport(McInsightNeoForgeClient::sendToServer)`, calls `McInsightCommon.initClient()`, registers `McInsightNeoForgeClient` | Same `Dist.CLIENT` init + attaches `MinecraftServer` via `ServerStartedEvent -> McInsightCommon.attachServer(server)` | `else` branch: binds `NeoForgeTransport(payload -> false)`, calls `McInsightCommon.initServer()` (NO `McInsightNeoForgeClient` registration) |
| **`InsightHttpServer` (`127.0.0.1:25580..25599`)** | **Started** in `McInsightCommon.initClient()` when `config.enabled == true` (pure JDK `com.sun.net.httpserver.HttpServer`, daemon pool `"McInsight-HTTP-"`) | **Started** in `initClient()` | **NEVER constructed or started** (`httpServer == null`; `initServer()` only loads `mcinsight.json` & logs) |
| **`MainThreadExecutor` (`McInsightCommon.EXECUTOR`)** | `clientExecutor != null` (`Minecraft.getInstance()`); `activeServer == null` | **Both** `clientExecutor != null` **and** `activeServer != null` | `clientExecutor == null` (`hasClient() == false`); `activeServer != null` (`ServerStartedEvent`) |
| **`GameAccess.getAssetResourceManager`** | `ClientStateAccessor.getResourceManager()` (client resource packs + mod `assets/`) | `ClientStateAccessor.getResourceManager()` | **`null`** (no client resource manager!) |
| **`GameAccess.getDataResourceManager`** | **`null`** (returns `null` when `activeServer == null`) | `server.getResourceManager()` (world datapacks + mod `data/`) | `server.getResourceManager()` |
| **`GameAccess.getRecipeManager`** | Fallback to `ClientStateAccessor.getLevel().getRecipeManager()` | `server.getRecipeManager()` (preferred) | `server.getRecipeManager()` |
| **`GameAccess.clientLanguage`** | `ClientStateAccessor.getLanguageCode()` (e.g. `zh_cn`) | `ClientStateAccessor.getLanguageCode()` | `"en_us"` (`DEFAULT_LANGUAGE`) |
| **Viewer Bridges (`JEI`/`EMI`/`REI`)** | Registered via client viewer plugin entrypoints; `ViewerRegistry.active()` populated when viewer runtime ready | Same | **Empty** (client-only viewer plugins not active on dedicated server) |
| **Multiplayer Packet Bridge (`mcinsight:hello` / `request` / `response`)** | `ServerSync.isAvailable()` true only if server also runs McInsight with matching `PROTOCOL_VERSION = 1` | Not needed (`activeServer != null`, `InsightDispatcher.needsServer()` is `false`) | `ServerPacketHandler` answers **only** `DataScope.SERVER_DATA` endpoints (`InsightDispatcher.exposedToRemoteClients()`), rate-limited `20 req/s/player`, `4` concurrent/player, `16` global, `24 KiB` chunks |

### 1.2 Localhost HTTP (`InsightHttpServer`) vs Pure In-Process Java APIs

1. **Why Aria MUST NOT use `InsightHttpServer` (Loopback HTTP)**:
   - **Dead on `Dist.DEDICATED_SERVER`**: `InsightHttpServer` only exists inside `McInsightCommon.initClient()`. Any server-side or dedicated-server `GameTest` execution cannot reach `127.0.0.1:25580` (`reports/gametest/summary.md` §5).
   - **Unnecessary IPC & Auth Friction in Same JVM**: `InsightHttpServer` binds `127.0.0.1` ports `25580..25599`, rejects non-loopback `Host`/`Origin`/`Sec-Fetch-Site`, requires `Authorization: Bearer <token>` if `config.authToken` is non-empty, and serializes/parses JSON over sockets even when both mods live in the same JVM.
   - **No Visibility Filtering on HTTP Endpoints**: Every HTTP call goes straight to `InsightDispatcher.dispatch`, where `GUIDES_*` has `PlayerScope.NONE` and `ADVANCEMENTS_QUERY` leaks `hidden: true` entries.

2. **Pure In-Process Java Surface (`InsightDispatcher` / Collectors / Indexes)**:
   - **Zero Node/Python in the Mod JAR**: Inspected all `229` entries in `mcinsight-neoforge-1.21.1-0.1.0-beta.5.jar` — **100% Java 21 bytecode** (plus `mcinsight.png`, `neoforge.mods.toml`, and `META-INF/services/net.minetake.mcinsight.platform.IPlatformHelper`). Node.js (`>=22.12`) is required **only** by the separate npm package `mcp-server/`.
   - **In-Process Java Entry Points (when McInsight mod is optionally installed)**:
     - `InsightDispatcher.dispatch(InsightEndpoint endpoint, RequestContext context, Params params)` can be invoked directly in Java (`RequestContext.local(McInsightCommon.getExecutor(), -1)` or `RequestContext.forPlayer(McInsightCommon.getExecutor(), serverPlayer)`), bypassing `InsightHttpServer` completely.
     - Underlying collectors (`GuideIndex`, `GuideQuery`, `AdvancementCollector`, `DataPackView`, `RecipeCollector`, `RegistrySearch`, `EntryInspector`, `TagQuery`) are common-packaged under `net.minetake.mcinsight.*` and dispatch game-state reads via `MainThreadExecutor`.
   - **Four Critical Blockers Preventing Direct Reuse Inside Aria**:
     1. **Unstable Beta Internal API**: `docs/ARCHITECTURE.md` §13 explicitly declares no backward-compatibility guarantees (`0.1.0-beta.5`); McInsight publishes no Maven API artifact for mod-to-mod linking, and `START.txt` prohibits adding production dependencies in this round.
     2. **Guide & Advancement Visibility Leaks (`CRITICAL`)**:
        - `GuideIndex.build()` (`GuideIndex.java:205-225, 273-299`) blindly enumerates raw files in `assets/` & `data/` (`patchouli_books`, `ae2guide`, `guides`, `books`, `lang`) AND walks `config/ftbquests/quests/**/*.snbt` on disk (`Files.walk(questsDirectory, 10)`). `GuideQuery` (`list`, `search`, `page`) has `PlayerScope.NONE` and performs **zero** checks for Patchouli `advancement`, `secret`, `flag`, per-page `advancement`, or FTB Quests hidden/locked dependencies.
        - `AdvancementCollector.describe()` (`AdvancementCollector.java:214-240`) includes `display().title()`, `description()`, `criteria`, `requirements`, and `rewards` alongside `"hidden": true` even when `progress.isDone() == false`. Passing either raw output to an LLM would violate Aria's core non-spoiler invariant.
     3. **Dedicated-Server Guide Blindness (`assets == null`)**: Because `GuideIndex` relies on `GameAccess.getAssetResourceManager(executor)` (`ClientStateAccessor.getResourceManager()`), calling `GuideQuery` on `Dist.DEDICATED_SERVER` sees **zero** `assets/` Patchouli books, GuideME guides, Oracle books, or `lang/*.json` files! Conversely, on a bare multiplayer client (`activeServer == null`, no McInsight on server), `GuideIndex.reportGaps()` marks `datapack_guides` as `DATA_UNAVAILABLE` and `ADVANCEMENTS_QUERY` fails with `SERVER_MOD_REQUIRED`.
     4. **Module Boundary (`docs/j3_contract.md` §7)**: Aria's `com.aria.companion.tools.*` package forbids `net.minecraft.*` imports, and `AGENTS.md` / `START.txt` prohibit copying third-party mod implementations into Aria.

### 1.3 Can Reuse vs Cannot Reuse Boundary (`MIT` License)

`minetake01/McInsightMCP` is licensed under **MIT** (`Copyright (c) 2026 Minetake`). While MIT legally allows code reuse with notice, Aria's project rules (`AGENTS.md`, `START.txt`) forbid copying third-party mod code or adding production mod dependencies in this round. Therefore the exact Java-side boundary is:

| Aspect | Can Aria Adopt / Interface With? | Exact Rule & Rationale |
|---|---|---|
| **Loopback `InsightHttpServer` (`25580..25599`) / `mcp-server` Node process** | **NO** | Breaks pure-Java zero-daemon constraint (`START.txt`), does not exist on `Dist.DEDICATED_SERVER`, leaks unfiltered guide/advancement data. |
| **Copying McInsight `.java` classes into `com.aria.companion.*`** | **NO** | Forbidden by `AGENTS.md` / `START.txt` ("不复制第三方实现", "本轮不向生产 Mod 添加依赖"). |
| **Raw `GuideQuery` / `GuideIndex` output directly to LLM** | **NO** | **Unsafe**: `PlayerScope.NONE`, zero lock/secret/flag evaluation; leaks hidden Patchouli entries and hidden FTB Quests `.snbt` files. |
| **Raw `AdvancementCollector` output directly to LLM** | **NO** | **Unsafe**: returns `hidden: true` advancement titles/descriptions/criteria/rewards before completion. Must filter via `DefaultInformationVisibilityPolicy` (`!hidden || done`). |
| **Design Patterns (clean-room Aria implementation)** | **YES** | (1) Two-phase server-thread capture -> off-thread generational index (`CacheGenerations` data vs resource split -> Aria `generation` + reload listeners); (2) `PartialData` missing-part reporting (`totalKnown: false`, `DATA_UNAVAILABLE`, `SERVER_MOD_REQUIRED` vs fabricating `0`/empty); (3) `RecipeEncoding` (`Recipe.CODEC.encodeStart(RegistryOps, recipe)`) without skipping `recipe.isSpecial()` blindly. |
| **Optional future soft-bridge (only if McInsight is present at runtime, non-guide domains)** | **CONDITIONAL (Recipes/Worldgen/Registry only, post-review)** | If Aria ever optionally queries `InsightDispatcher` in-process, it may read viewer recipe normalization or registry data ONLY behind an isolated optional-mod adapter (`ModList.get().isLoaded("mcinsight")`), NEVER for raw `guides_*` or unfiltered `advancements_query`. |

---

## 2. Patchouli (`1.21.1-93-NEOFORGE`) Visibility & License Boundary

### 2.1 License & No-Copy / Non-Commercial Boundary (`CC-BY-NC-SA-3.0`)

Verified directly from `Patchouli-1.21.1-93-NEOFORGE.jar` (`META-INF/neoforge.mods.toml`: `license="CC BY-NC-SA 3.0"`) and `VazkiiMods/Patchouli@release-1.21.1-93` `LICENSE` (**Creative Commons Attribution-NonCommercial-ShareAlike 3.0 Unported**):

- **ShareAlike (`LICENSE` §4b)**: Any Adaptation of Patchouli code/works must be distributed under `CC-BY-NC-SA-3.0` (or compatible NC-SA license).
- **NonCommercial (`LICENSE` §4c)**: Prohibits exercise of licensed rights primarily intended for or directed toward commercial advantage or private monetary compensation.
- **Hard Boundary for Aria (`MIT`)**:
  1. **ZERO Code Copying**: Aria **MUST NEVER** copy, paste, adapt, or vendor any class from `vazkii.patchouli.*` (including `common.*`, `client.*`, `mixin.*`, or `vazkii.patchouli.api.stub.*`) into Aria's repository. Doing so would introduce a `CC-BY-NC-SA-3.0` ShareAlike + NonCommercial conflict into Aria's MIT codebase.
  2. **ZERO Bundling**: Aria **MUST NEVER** redistribute or jar-in-jar `Patchouli-1.21.1-93-NEOFORGE.jar`.
  3. **Book Content Licenses Are Separate**: Third-party Patchouli books carry their own copyrights (e.g. `Apotheosis` `8.9.0` declares `MIT License (code) / All Rights Reserved (assets)` in `META-INF/neoforge.mods.toml`, so book assets remain All Rights Reserved), so Aria may only read player-installed books locally in-session as **untrusted data**, never bundle or redistribute book texts.
  4. **Safe Integration Mechanism**: Only clean-room Aria code (or optional compileOnly/reflection soft-adapter against public/installed `Patchouli` at runtime if Patchouli is loaded by the user's modpack) with zero copied Patchouli code.

### 2.2 Client-vs-Server Architecture (`BookRegistry` vs `Book.contents`)

Verified against `NeoForgeModInitializer.java`, `NeoForgeClientInitializer.java`, `BookRegistry.java`, `Book.java`, `BookFolderLoader.java`, `BookContents.java`, `BookContentsBuilder.java`, `BookContentResourceListenerLoader.java`, `BookContentResourceDirectLoader.java`, `BookContentExternalLoader.java`, `ReloadContentsHandler.java`, and `NeoForgeNetworkHandler.java` (**Documented + Observed via `javap`**):

1. **What exists on BOTH sides (`Dist.CLIENT` and `Dist.DEDICATED_SERVER`)**:
   - `NeoForgeModInitializer.onInitialize(FMLCommonSetupEvent)` calls `BookRegistry.INSTANCE.init()`.
   - `BookRegistry.init()` scans mod JAR roots (`mod.getRootPaths()`) for `data/<modId>/patchouli_books/*/book.json` and calls `BookFolderLoader.findBooks()` for external `.minecraft/patchouli_books/*/book.json`, storing `Book` metadata objects in `BookRegistry.INSTANCE.books` (`Map<ResourceLocation, Book>`).
   - `Book` constructor (`Book.java:142-149`) enforces `use_resource_pack == true` for all non-external books (since MC 1.20), meaning **only `book.json` lives in `data/`, while all `categories/`, `entries/`, `templates/` live in client-side `assets/<ns>/patchouli_books/<book>/<lang>/...`**.
   - `ServerStartedEvent` calls `ReloadContentsHandler.dataReloaded(server)` -> sends `MessageReloadBookContents` (`patchouli:reload_books`) to clients (`NeoForgeNetworkHandler.sendReloadBookContents`).
2. **What exists ONLY on `Dist.CLIENT`**:
   - `Book.contents` (`BookContents`) is populated **exclusively** by `Book.reloadContents(Level, boolean)` (javadoc: *"Must only be called on client"*), invoked by `ClientBookRegistry.INSTANCE.reload()`.
   - `ClientBookRegistry.INSTANCE` (`vazkii.patchouli.client.book.*`), `BookCategory`, `BookEntry`, `BookPage`, `ClientAdvancements`, `PersistentData`, and all loaders (`BookContentResourceListenerLoader` registered on `RegisterClientReloadListenersEvent`, `BookContentResourceDirectLoader`, `BookContentExternalLoader`) are **client-only** and import `net.minecraft.client.Minecraft` / GUI classes.
   - **On `Dist.DEDICATED_SERVER`**, `book.getContents()` returns `BookContents.empty(this, null)` (`categories` = empty, `entries` = empty). Attempting to load `BookEntry` / `BookCategory` / `ClientAdvancements` on `Dist.DEDICATED_SERVER` would crash with `ClassNotFoundException` / NeoForge `RuntimeDistCleaner` error.

### 2.3 Exact Visibility & Locking Mechanics (Verified Classes & Methods)

Patchouli enforces visibility in **four stacked layers** on the client, backed by `NeoForgePatchouliConfig` (`ModConfig.Type.CLIENT`) and `ClientAdvancements`:

1. **Layer 1 — Config Flags (Load-Time Exclusion via `canAdd`)**:
   - `BookCategory.canAdd()` (`BookCategory.java:135-137`), `BookEntry.canAdd()` (`BookEntry.java:193-195`), `BookPage.canAdd(Book)` (`BookPage.java:73-75`) check `flag.isEmpty() || PatchouliConfig.getConfigFlag(flag)` (supports `!` NOT, `&` AND, `|` OR in `PatchouliConfig.java:42-85`).
   - Built-in flags (`mod:<id>`, `debug`, `advancements_disabled`, `testing_mode`, `advancements_disabled_<bookid>`) are populated in `PatchouliConfig.reloadBuiltinFlags()`; mods also set runtime flags via `PatchouliAPI.get().setConfigFlag(...)`.
   - **Observed Real-Mod Usage (`Apotheosis-1.21.1-8.9.0.jar`)**: Under `assets/apotheosis/patchouli_books/apoth_chronicle/<lang>/entries/`, **`en_us/entries/` contains `109` entries** (`106` flagged / `3` unflagged: `43` `"apotheosis:adventure"`, `43` `"apotheosis:enchanting"`, `11` `"apotheosis:potion"`, `5` `"apotheosis:spawner"`, `1` `"apotheosis:village"`, `3` compound flags). Across **all `6` languages** (`en_us`: `109`, `ja_jp`: `106`, `pt_br`: `107`, `tr_tr`: `60`, `uk_ua`: `107`, `zh_cn`: `107` = `596` localized entry JSONs), **`584` (`98.0%`) carry a non-empty `"flag"`** (`251` `"apotheosis:adventure"`, `231` `"apotheosis:enchanting"`, `51` `"apotheosis:potion"`, `21` `"apotheosis:spawner"`, `6` `"apotheosis:garden"`, `5` `"apotheosis:village"`, `19` compound flags; `12` unflagged). Entries/categories/pages failing `canAdd()` are excluded during `BookContentsBuilder` load and never appear in `BookContents`.
2. **Layer 2 — Global & Per-Book Advancement Config (`Book.advancementsEnabled()`)**:
   - `Book.advancementsEnabled()` (`Book.java:212-215`): `!PatchouliConfig.get().disableAdvancementLocking() && !PatchouliConfig.get().noAdvancementBooks().contains(id.toString())`.
   - Because `NeoForgePatchouliConfig` registers `SPEC` as `ModConfig.Type.CLIENT`, a dedicated server does not even own these client preferences.
3. **Layer 3 — Entry, Category & Per-Page Advancement Locking + `secret` Hiding**:
   - **`BookEntry`** (`BookEntry.java:41-45, 109-113, 151-183`):
     - `updateLockStatus()`: sets `locked = advancement != null && !ClientAdvancements.hasDone(advancement.toString())`. Also checks `turnin != null && ClientAdvancements.hasDone(turnin.toString())` to refresh `EntryDisplayState.PENDING`.
     - `isLocked()`:
       ```java
       // Verified in BookEntry.java:170-175 and BookEntry.class bytecode
       if (isSecret()) { return locked; }
       return getBook().advancementsEnabled() && locked;
       ```
       **Subtlety**: When `secret == true`, `isLocked()` stays `true` until `advancement` is completed **even if `disableAdvancementLocking=true` or the book is listed in `noAdvancementBooks`**!
     - `shouldHide()`: `isSecret() && isLocked()`. When `true`, `GuiBookEntryList.init()` / `GuiBookLanding.init()` / `GuiBookIndex` remove the entry completely (hidden existence).
     - When `isLocked() == true` and `!isSecret()`: `GuiButtonEntry.renderWidget()` replaces the title with `patchouli.gui.lexicon.locked` (`"Locked"`) and renders a lock icon instead of the real icon; `GuiBookEntry.canBeOpened()`, `GuiBookEntry.navigateToEntry()`, and `BookContents.setTopEntry()` all block opening when `entry.isLocked()`.
   - **`BookCategory`** (`BookCategory.java:84-125`):
     - `updateLockStatus(boolean rootOnly)`: empty categories (`children.isEmpty() && entries.isEmpty()`) are unlocked; otherwise `locked = true` unless at least one child category or entry is `!isLocked()`.
     - `isLocked()`: `getBook().advancementsEnabled() && locked`. `shouldHide()`: `isSecret() && isLocked()`. `GuiBookCategory.canBeOpened()` blocks `!category.isLocked()`. `GuiButtonCategory` displays `"Locked"` tooltip instead of category name when locked.
   - **`BookPage`** (`BookPage.java:34, 52-54` & `BookEntry.getPages()` lines `109-113`):
     - Each page can specify its own `"advancement"` field; `isPageUnlocked()` returns `advancement == null || advancement.isEmpty() || ClientAdvancements.hasDone(advancement)`.
     - `BookEntry.getPages()` filters `realPages` by `BookPage::isPageUnlocked` whenever `book.advancementsEnabled()` is true (returning `NO_PAGE` if none are unlocked). **Gotcha**: An unlocked entry can still hide individual late-game pages!
   - **`PageQuest` & `PersistentData`** (`PageQuest.java:20-43`, `PersistentData.java:27, 117-155`):
     - `PageQuest.isCompleted(book)` checks `ClientAdvancements.hasDone(trigger.toString())` if `trigger != null`, or `PersistentData.data.getBookData(book).completedManualQuests` (stored in global `.minecraft/patchouli_data.json`, **not** world-save-scoped!).
4. **Layer 4 — `ClientAdvancements` Sync Timing & Trust Boundary**:
   - `MixinClientAdvancements` (`@Mixin(net.minecraft.client.multiplayer.ClientAdvancements.class)`) injects at `RETURN` of `update(ClientboundUpdateAdvancementsPacket)` -> `ClientAdvancements.onClientPacket()`.
   - Before the first packet (`gotFirstAdvPacket == false`), `ClientAdvancements.hasDone(...)` returns `false` for all advancements (Patchouli deliberately defers `ClientBookRegistry.INSTANCE.reload()` until the first packet arrives; `PlayerLoggingOut` resets `gotFirstAdvPacket = false`).
   - `ClientAdvancements.hasDone(String)` accesses `Minecraft.getInstance().getConnection().getAdvancements()` via `AccessorClientAdvancements.getProgress()`.

### 2.4 Visibility Policy Mapping for Aria (`InformationVisibilityPolicy` / `VisibilityLevel`)

| Condition | Target Visibility in Aria | Exact Policy Enforcement |
|---|---|---|
| Dedicated server (`Dist.DEDICATED_SERVER`) OR `ClientBookRegistry` not yet synced (`!gotFirstAdvPacket` / `book.getContents().isErrored()`) OR Patchouli absent / raw JSON read without lock evaluator | **`VisibilityLevel.UNKNOWN`** | Return **zero** gated/book entries; never parse raw `assets/*/patchouli_books/*.json` as `PUBLIC` when unlock/flag state cannot be verified. |
| `!category.canAdd()` OR `!entry.canAdd()` (config flag false) | **`VisibilityLevel.HIDDEN`** (excluded) | Feature disabled by mod/pack config (`flag`); never surface as existing content. |
| `category.isLocked()` OR `entry.isLocked()` OR `entry.shouldHide()` | **`VisibilityLevel.HIDDEN`** | Strip title, icon, summary, pages, `advancement` unlock requirement, and `extra_recipe_mappings` before `KnowledgeEvidenceBundle` construction (`ProgressionEntry` constructor already clears fields whenever `visibility != PUBLIC`). |
| Entry unlocked, specific `BookPage` has `!page.isPageUnlocked()` | **Per-page `HIDDEN`** | Filter out locked pages (`!isPageUnlocked()`) before indexing/summarizing the entry's text; never leak locked page text. |
| `category.canAdd()` && `entry.canAdd()` && `!category.isLocked()` && `!entry.isLocked()` && synced | **`VisibilityLevel.PUBLIC`** (untrusted text) | Expose only unlocked pages (`BookPage::isPageUnlocked`), sanitize markup/commands (`$(...)` macros, untrusted text neutralization), and label source as `patchouli` (`untrusted=true`, lower authority than live `RecipeManager`). |

---

## 3. Tri-Domain Separation: In-Game Guides vs Quests/Progression vs Recipes

### 3.1 Domain Contract Boundaries

To prevent recipe hallucination, progression spoilers, and authority inversion, Aria's `v1.5.0-java-j3` architecture must enforce strict separation across three independent domains:

| Axis | 1. **Recipes Domain** | 2. **Quests & Progression Domain** | 3. **In-Game Guides Domain** |
|---|---|---|---|
| **Core Question Answered** | *"What inputs/catalysts/conditions produce item X, or what can item X craft?"* | *"What tasks/advancements/milestones has THIS player unlocked or completed in THIS save?"* | *"How does a mod author explain a mechanic, machine setup, or lore?"* |
| **Aria Contract Port / Type** | `ModpackKnowledgePort` (`RecipeRecord`, `ItemUsageEntry`, `MaterialShortfallEntry`) | `ProgressionSupplier` + `InformationVisibilityPolicy` (`ProgressionEntry`, `VisibilityLevel`) | Proposed read-only `GuideKnowledgePort` *(deferred past J3)* gated by `InformationVisibilityPolicy` |
| **Authoritative Runtime Source** | Server/World `RecipeManager` + datapack/KubeJS/CraftTweaker overrides + optional viewer/machine adapters | Server `PlayerAdvancements` (`ServerPlayer`), FTB Quests team/player state, Patchouli `turnin`/`PageQuest` | Patchouli `BookContents` (unlocked only), Create Ponder lang/scenes, GuideME, Modonomicon, Oracle, mod doc lang keys |
| **Side Authority (`Dist`)** | Authoritative on server thread (`MinecraftServer.getRecipeManager()`) | Authoritative on server thread (Advancements / FTB Quests) or client post-sync (`Patchouli` UI) | Mostly client-side (`assets/`), **unavailable** on `Dist.DEDICATED_SERVER` |
| **Reload / Invalidation Trigger** | Datapack reload (`AddReloadListenerEvent` / `OnDatapackSyncEvent` / `TagsUpdatedEvent`) | Player progression event / advancement packet / FTB Quests team sync / datapack reload | Resource pack reload (`RegisterClientReloadListenersEvent`) + advancement sync (`ClientAdvancements.onClientPacket`) + datapack reload |
| **Default Visibility / Trust** | `PUBLIC` recipe facts (unless mod explicitly hides recipe via recipe-stage/viewer hide); never treated as progression unlock | **Fail-closed `UNKNOWN`/`HIDDEN`** unless `PUBLIC` or completed/unlocked for `(saveId, playerUuid)` | **Fail-closed `UNKNOWN`/`HIDDEN`** if book/entry/page lock state is undeterminable; text always **untrusted** (`sanitize_untrusted_text`) |
| **Authority Precedence (`docs/integrations.md` §4.1)** | **Highest (`300–450`)**: live datapack/script runtime beats everything | Authoritative for **completion/unlock state only** (never defines recipes) | **Lower (`200`)**: descriptive guidance ONLY; **never overrides** live `RecipeManager` recipes |

### 3.2 Non-Negotiable Cross-Domain Rules

1. **Recipes NEVER leak Quests; Guides NEVER override Recipes**:
   - Even if a recipe is known (`RecipeRecord`), Aria must **not** expose hidden advancements, hidden FTB Quests chapters, or secret Patchouli entries tied to that item (`DefaultInformationVisibilityPolicy`).
   - Conversely, even if a Patchouli book or Ponder lang string describes how a machine works (or quotes an outdated recipe), `RecipeRecord` from live `RecipeManager` always wins (`450/400/350/300` vs `200`).
2. **Never collapse Guides and Quests into one flat text index (McInsight anti-pattern)**:
   - McInsight's `mc_guides` lumps `patchouli`, `guideme`, `ftbquests`, `oracle`, and `lang` into one unauthenticated file search. In Aria, **quests/progression state** (`ProgressionEntry`) and **unlocked guide prose** must remain distinct contracts with explicit `sourceMod`, `VisibilityLevel`, and `DataFreshness` (`VERIFIED_CURRENT` / `INCOMPLETE` / `UNKNOWN`).
3. **Never leak hidden entries when permission/unlock state is absent**:
   - When running on `Dist.DEDICATED_SERVER` (or before advancement/quest sync, or when a book has unknown gate logic), Aria reports `hasUnknownVisibilityProgression = true` / `UNKNOWN` and returns **zero** gated guide/quest text.

### 3.3 Reference Walkthrough: `create:mixing/brass_ingot` (`create` `6.0.10`)

Inspected directly in `create-1.21.1-6.0.10.jar`:

| Domain | Concrete Observed Data for `create:mixing/brass_ingot` | Current `30363f3` Status & Exact Boundary |
|---|---|---|
| **1. Recipes Domain** (`data/create/recipe/mixing/brass_ingot.json`) | `type`: `create:mixing`<br>`ingredients`: `[{"tag": "c:ingots/copper"}, {"tag": "c:ingots/zinc"}]`<br>`results`: `[{"count": 2, "id": "create:brass_ingot"}]`<br>`heat_requirement`: `"heated"` | Currently **`UNSUPPORTED`** in `30363f3` (`RuntimeRegistryAndRecipeCapture` stops at `recipe.isSpecial()` and lacks Create `ProcessingRecipe`/`HeatCondition`/RPM extraction). Fixing this belongs **exclusively** in the **Recipes Domain** (structured `RecipeRecord` extraction + honest `heat_required` / `kinetic_energy` flags), **never** by scraping Ponder text. |
| **2. Quests & Progression Domain** (`data/create/advancement/*.json` + modpack quests) | `create:mechanical_mixer` (parent `create:chute`, trigger `create:mechanical_mixer_builtin`, `"Mixing It Up"`) and `create:brass` (parent `create:diving_suit`, trigger `minecraft:inventory_changed` on `create:brass_ingot`). Modpacks may also gate `create:brass_ingot` behind FTB Quests or secret Patchouli entries. | **Player-scoped & save-scoped**: Aria only treats `create:mechanical_mixer` / `create:brass` as completed if verified from `ServerPlayer.getAdvancements()` (or synced client progress if non-hidden); if progression provider is unbound or state is `hidden: true` & incomplete, `DefaultInformationVisibilityPolicy` withholds title/rewards (`VisibilityLevel.HIDDEN`/`UNKNOWN`). Knowing the brass recipe does **not** expose hidden downstream quests. |
| **3. In-Game Guides Domain** (Create Ponder + `assets/create/lang/en_us.json` / hypothetical Patchouli book) | Create `6.0.10` ships **no** `patchouli_books` in its JAR; its in-game guide is **Ponder** (`com.simibubi.create.foundation.ponder.*` code-registered scenes + structure NBT + lang keys `create.ponder.mechanical_mixer.header` / `.text_1..4` and `create.ponder.basin.text_1..9`, e.g. *"Some of those recipes may require the heat of a Blaze Burner"*). | **Descriptive context only (`untrusted=true`)**: Ponder lang text explains *why* a Mixer + Basin + Blaze Burner are used together, complementing `RecipeRecord` without being authoritative if a pack changes `brass_ingot` via KubeJS/datapack. If a modpack adds a Patchouli guide entry for Brass gated by `"advancement": "create:mechanical_mixer"` or `"secret": true`, Aria must verify Patchouli's client-side `canAdd()` + `!isLocked()` + `isPageUnlocked()` (else treat as `HIDDEN`/`UNKNOWN`). |

---

## 4. Phase 2 Scope (Pending Coordinator Cross-Review)

Upon coordinator approval of this pilot, `guides/` will complete:
1. **`Modonomicon` (`klikli-dev/modonomicon`, `version/1.21.1`)**: license check, server-vs-client book/condition/unlock architecture, reload & sync hooks.
2. **`FTB Quests` (`FTBTeam/FTB-Quests`, `1.21.1`)**: license check, `Quest` / `Chapter` visibility (`invisible`, `hide_until_deps_complete`, `TeamData` server-vs-client sync, why raw `config/ftbquests/quests/*.snbt` file reads violate visibility).
3. **`KubeJS` (`kube-mods/kubejs`, `2101`, `LGPL-3.0`) & `CraftTweaker` (`CraftTweaker/CraftTweaker`, `1.21.1`, `MIT`)**: exact script reload / `RecipeManager` / datapack / tag effective timing (`AddReloadListenerEvent`, `OnDatapackSyncEvent`, `/reload`, `/kubejs reload`, `/ct reload`) and integration with Aria's `RuntimeRegistryAndRecipeCapture` generation invalidation.
4. Final consolidated `output/guides/` deliverables aligned with `viewers/`, `machines/`, and `probe/`.
