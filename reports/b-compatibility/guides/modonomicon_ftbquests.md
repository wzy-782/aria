# Modonomicon & FTB Quests (1.21.1 NeoForge) — Visibility, Client-vs-Server State & License Boundaries

- **Owner Role**: `guides`
- **Target Baseline**: `30363f3fce92d64a106391eed2f660282293e095` (`wzy-782/aria`, `Minecraft 1.21.1`, `NeoForge 21.1.268`, `Java 21`, `v1.5.0-java-j3`)
- **Evidence Discipline**:
  - **Documented / Observed in Upstream Source**: Directly inspected in pinned Git clones under `/home/wangziyi_google_com/B-Compatibility/scratch/guides/upstream/{modonomicon,ftbquests,ftbteams}/`.
  - **Inferred**: Contract mappings into Aria (`InformationVisibilityPolicy`, `VisibilityLevel`, `ProgressionEntry`) derived strictly from inspected code + `docs/j3_contract.md` + `DefaultInformationVisibilityPolicy.java`.
  - **Not Live-Verified**: Modonomicon, FTB Quests, and FTB Teams JARs are **not** bundled in `.gametest_mods/`, so runtime execution in `GameTestServer` / live client GUI was not executed.

---

## 1. Inspected Primary Sources, Versions & Licenses

| Project | 1.21.1 Version / Tag | Primary GitHub & Pinned Branch / Commit | Declared License & Scope | Redistribution / Reuse Boundary for Aria (`MIT`) |
|---|---|---|---|---|
| **Modonomicon** | `1.110.0` (`neo_version=21.1.265`, `minecraft_version=1.21.1`) | `https://github.com/klikli-dev/modonomicon` — branch `version/1.21.1`, commit `8cc644d9fd0bf5c9f228be6131f566f9b1552412` | **`MIT AND CC-BY-4.0`** (`gradle.properties`, `neoforge.mods.toml`); `.reuse/dep5` assigns **`MIT`** to code/fonts and **`CC-BY-4.0`** to `resources/*`, with `THIRD_PARTY_NOTICES.md` (`BSD-2-Clause`, `Apache-2.0`, `CC0-1.0`). *(Upstream discrepancy noted: `README.md` writes `CC-BY-SA-4.0` while linking `LICENSES/CC-BY-4.0.txt`, whose file text is `Attribution-ShareAlike 4.0 International`.)* | **ZERO code copying** (`AGENTS.md` / `START.txt`) and **ZERO asset redistribution** (`CC-BY-SA-4.0` ShareAlike conflict). Optional runtime soft-adapter only if Modonomicon is installed by the user's pack. |
| **FTB Quests** | `2101.1.41` (tag `v2101.1.41`, `neoforge_version=21.1.265`) | `https://github.com/FTBTeam/FTB-Quests` — branch `1.21.1/main`, commit `a6ec0e1dbeadebb3355c06a82edf76e94fbe3b50` | **`All Rights Reserved`** (`neoforge/src/main/resources/META-INF/neoforge.mods.toml`, `forge/.../mods.toml`) | **Strict ZERO copy, ZERO bundling, ZERO JAR/quest-text redistribution.** Treat installed modpack quest definitions as read-only untrusted data evaluated strictly behind runtime visibility checks. |
| **FTB Teams** *(required dep of FTB Quests)* | `2101.1.12` (dep floor `2101.1.9` in FTB Quests) | `https://github.com/FTBTeam/FTB-Teams` — branch `1.21.1/main`, commit `61da4114cf46c651fa3575bbd00bcf654133dd66` | **`All Rights Reserved`** (`neoforge/src/main/resources/META-INF/neoforge.mods.toml`) | **Strict ZERO copy / ZERO bundling.** Only query team membership via public API if `ftbquests` + `ftbteams` are present at runtime. |

---

## 2. Modonomicon (`klikli-dev/modonomicon`, `1.110.0`)

### 2.1 Client-vs-Server Data & Unlock Architecture

Unlike Patchouli (where book categories/entries/pages exist only on `Dist.CLIENT` in `assets/`), **Modonomicon stores books in server datapacks and evaluates/persists unlock states authoritatively on the server** (**Documented in source**):

1. **Datapack Book Loading & Sync (`BookDataManager`, `ModonomiconNeo`)**:
   - `ModonomiconNeo` registers `BookDataManager.get()` (a `SimpleJsonResourceReloadListener` reading `data/<ns>/modonomicon/books/...`) on `AddReloadListenerEvent`.
   - During `BookDataManager.apply(...)`, `LoadConditionPreprocessor` (`LoadConditionPreprocessor.java:25-61`) evaluates `"load_condition"` (with backward-compatible fallback on legacy `"condition"`): elements failing load-time checks (e.g., `mod_loaded`) are stripped from the loaded book.
   - `BookDataManager` does **not** finalize book links until `OnDatapackSyncEvent` (`ModonomiconNeo.java:90-101`):
     - On server: `BookDataManager.onDatapackSync(ServerPlayer)` calls `tryBuildBooks(player.level())` (resolving macros server-side and setting `booksBuilt = true`), and sends `SyncBookDataMessage` (`modonomicon:sync_book_data`, skipping memory connections).
     - On client: `Client::onRecipesUpdated` (`RecipesUpdatedEvent`) calls `BookDataManager.get().onRecipesUpdated(Minecraft.getInstance().level)`, building books and pre-rendering Markdown. `RegisterClientReloadListenersEvent` also registers `BookDataManager.Client` (`advancements` title cache for `RequestAdvancementMessage` / `SendAdvancementToClientMessage`, plus font fallback locale cache).

2. **Server-Side Persistent Unlock State (`BookUnlockStateManager` + `BookStatesSaveData`)**:
   - `BookUnlockStateManager.getSaveData(Player)` (`BookUnlockStateManager.java:162-186`) reads/creates `BookStatesSaveData` (`ID = "modonomicon_book_states"`) in `server.overworld().getDataStorage()`, keyed per player `UUID` (`Map<UUID, BookUnlockStates>`).
   - `BookUnlockStates` tracks per `bookId`: `unlockedCategories`, `unlockedEntries`, `unlockedPages` (`entryId -> Set<Integer>`), `readEntries`, and `usedCommands`.
   - `BookUnlockStates.update(ServerPlayer)` (`BookUnlockStates.java:106-225`) loops over all built books, categories, entries, and pages, evaluating `BookCondition.test(context, owner)` and running a fixed-point multipass loop (`requiresMultiPassUnlockTest()`) until chained conditions (`BookEntryUnlockedCondition`, `BookCategoryHasVisibleEntriesCondition`, etc.) stabilize.
   - Re-evaluation triggers (`ModonomiconNeo.java:104-142`):
     - `EntityJoinLevelEvent` -> `updateAndSyncFor(ServerPlayer)` (if `!BookDataManager.areBooksBuilt()`, queues `UUID` in `syncRequestedPlayers`, flushed every 100 server ticks by `handleSyncRequestedPlayers`).
     - `AdvancementProgressEvent` (both `GRANT` when `isDone()` and `REVOKE` when `!isDone()`, covering hidden/displayless advancements) -> `onAdvancement(ServerPlayer)` (immediate end-of-tick coalesced update or 100-tick cooldown queue).
     - Overworld `LevelEvent.Unload` (`!level.isClientSide()`) clears static `saveData` to prevent cross-world bleed.

3. **Client Sync & Singleplayer Race Guard**:
   - Server sends `SyncBookUnlockStatesMessage` (`modonomicon:sync_book_unlock_states`).
   - `SyncBookUnlockStatesMessage.onClientReceived` (`SyncBookUnlockStatesMessage.java:46-58`) explicitly checks `if (minecraft.getSingleplayerServer() == null)` before overwriting `BookUnlockStateManager.saveData` so singleplayer/LAN hosts never clobber live server-side `SavedData`.
   - If a client calls `BookUnlockStateManager.getSaveData(player)` before `saveData` is synced (`BookUnlockStateManager.java:174-184`), it creates an empty `BookStatesSaveData`, logs an error, and sends `RequestSyncBookStatesMessage` to the server.

### 2.2 Exact Visibility & Locking Mechanics

Modonomicon separates **load inclusion**, **unlockability**, **node visibility**, **page visibility**, and **search visibility**:

| Level | Verified Mechanism & Exact Methods | Behavior When Unmet |
|---|---|---|
| **Load-Time Exclusion** | `LoadConditionPreprocessor.process(...)` (`"load_condition"` or legacy `"condition"` when `!testOnLoad()`) | Category/entry JSON removed completely during `BookDataManager.apply`. |
| **Category** | `BookCategory.showCategoryButton()` + `BookUnlockStateManager.isUnlockedFor(player, category)` (`BookParentNodeScreen.java:360`); category `condition` | Category button hidden on parent book screen; category entries excluded from search when locked. |
| **Entry Display State (`BookEntry.getEntryDisplayState`)** | `BookEntry.java:106-135`:<br>1. `isUnlockedFor(player, this)` -> `EntryDisplayState.UNLOCKED`<br>2. If `!parents.isEmpty()`: if `showWhenAnyParentUnlocked()` && `!anyParentsUnlocked`, or `!showWhenAnyParentUnlocked()` && `!allParentsUnlocked` -> `EntryDisplayState.HIDDEN`<br>3. Else `hideWhileLocked()` -> `EntryDisplayState.HIDDEN`, otherwise `EntryDisplayState.LOCKED` | `HIDDEN` (`isVisible() == false`): node not shown at all.<br>`LOCKED` (`isVisible() == true, isUnlocked() == false`): greyed out (`BookCategoryNodeScreen.java:234`), cannot open entry content (`BookCategoryNodeScreen.java:133`). |
| **Entry Search Filtering** | `BookSearchScreen.java:289-292` | Filters to entries where BOTH `isUnlockedFor(player, e.getCategory())` AND `isUnlockedFor(player, e)` are `true`. |
| **Per-Page Conditions** | `BookPage.getCondition()` + `BookContentEntry.getUnlockedPagesFor(player)` -> `BookUnlockStates.getUnlockedPagesIn(entry)` (`BookUnlockStates.java:269-273`) | Individual pages within an unlocked entry stay hidden until their `BookCondition` is met. |
| **First-Read Side Effects & Commands** | `BookEntry.getCommandToRunOnFirstRead()` executed in `BookUnlockStates.read(entry, player)`; `BookCommand` guarded by `canRun(command)` (`maxUses`) | Must never be triggered passively by read-only AI inspection. |

**Gotcha — `BookAdvancementCondition` Client Blindness**: `BookAdvancementCondition.test(context, player)` (`BookAdvancementCondition.java:72-78`) returns `false` on non-`ServerPlayer` clients! Clients do **not** evaluate advancement conditions locally; they rely strictly on server-pushed `SyncBookUnlockStatesMessage` (while only caching advancement *titles* for tooltips via `RequestAdvancementMessage`).

### 2.3 Fail-Closed Mapping for Aria

- Server-side read when `!BookDataManager.get().areBooksBuilt()`, OR client-side read when `saveData == null` (pre-sync), OR any raw scan of `data/*/modonomicon/books/**/*.json` without querying `BookUnlockStateManager` -> **`VisibilityLevel.UNKNOWN`** (return zero gated entries/text).
- `!BookUnlockStateManager.isUnlockedFor(player, category)` OR `entry.getEntryDisplayState(player) != EntryDisplayState.UNLOCKED` (`HIDDEN` or `LOCKED`) -> **`VisibilityLevel.HIDDEN`** (never expose body pages, `commandToRunOnFirstRead`, or unlock conditions of secret branches).
- Unlocked entry -> expose **only** `entry.getUnlockedPagesFor(player)` (`VisibilityLevel.PUBLIC`, marked `untrusted=true`), never calling `readFor(...)` or `ClickReadAllButtonMessage`.

---

## 3. FTB Quests (`FTBTeam/FTB-Quests`, `2101.1.41`) + FTB Teams (`2101.1.12`)

### 3.1 Client-vs-Server Architecture & `TeamData`

FTB Quests is **NOT** a datapack-reloaded system and does **NOT** evaluate per-player unlocks from static `.snbt` files (**Documented in source**):

1. **Quest Definitions vs Progression Save Paths (`ServerQuestFile.java:82-122`)**:
   - **Quest definitions**: Loaded in `LifecycleEvent.SERVER_STARTED` (`FTBQuestsEventHandler.java:90-92` -> `ServerQuestFile.INSTANCE.load(true, true)`) from `<configDir>/ftbquests/quests/**/*.snbt` (**not** `ResourceManager` datapacks).
   - **Progression (`TeamData`)**: Loaded from world save `<worldDir>/ftbquests/<team-uuid>.snbt` (`ServerQuestFile.FTBQUESTS_DATA`) and mapped per **FTB Teams** `Team` UUID via `FTBTeamsAPI.api().getManager().getTeamForPlayerID(player.getUUID())` (`BaseQuestFile.java:1276-1288`).
   - **Why team-scoping matters**: A player in a multiplayer `PartyTeam` shares quest completion/locks/dependency checks (`TeamData.mergeData` on join, `copyData` on party creation in `ServerQuestFile.java:290-309`) with their team, while reward claims can still track per-player (`claimedRewards` / `perPlayerData`). Reading by raw player UUID misses party progress.

2. **Two-Phase Client Sync (`ServerQuestFile`, `SyncQuestsMessage`, `RequestTeamDataMessage`, `SyncTeamDataMessage`)**:
   - On `PlayerLoggedInAfterTeamEvent` (`ServerQuestFile.java:218-241`), server sends `SyncQuestsMessage(this)`.
   - On client receipt (`SyncQuestsMessage.java:24-32`), `ClientQuestFile.syncFromServer(...)` runs `onReplaced()` (`ClientQuestFile.java:78-85`), which initializes a **dummy placeholder**:
     ```java
     selfTeamData = new TeamData(Util.NIL_UUID, INSTANCE, "Loading...");
     selfTeamData.setLocked(true);
     ```
     and sends `RequestTeamDataMessage.INSTANCE` back to the server.
   - Only after the server replies with `SyncTeamDataMessage` -> `FTBQuestsNetClient.syncTeamData(data)` (`FTBQuestsNetClient.java:36-40`) does `ClientQuestFile.INSTANCE.selfTeamData` hold trustworthy team visibility and completion state.

### 3.2 Complete Visibility & Redaction Rules in FTB Quests

Every layer can independently hide a chapter, quest, task details, description, or reward (**Documented in source**):

| Layer / Field | Exact Class & Method | Exact Visibility / Lock Semantics |
|---|---|---|
| **Global GUI Lock** | `BaseQuestFile.isDisableGui()` (`BaseQuestFile.java:1594`) + `TeamData.isLocked()` (`TeamData.java:739-757`, `SyncLockMessage`) | When locked or GUI disabled, quest interaction/progression is restricted. |
| **Chapter Group** | `ChapterGroup.isVisible(TeamData data)` (`ChapterGroup.java:139-141`) | Visible iff at least one child `Chapter.isVisible(data)` is `true`. |
| **Chapter `always_invisible`** | `Chapter.isVisible(TeamData data)` (`Chapter.java:453-459`); `Quest.isSearchable(TeamData data)` (`Quest.java:886-888`) | If `alwaysInvisible == true`, the entire chapter is hidden (and all quests inside return `isSearchable == false`), even if quests inside are otherwise visible. Non-empty chapters are also hidden when zero child quests/links are visible. |
| **Quest `invisible` & `invisible_until_tasks`** | `Quest.isVisible(TeamData data)` (`Quest.java:861-866`) | If `invisibleUntilCompleted && !data.isCompleted(this)` and either `invisibleUntilTasks == 0` or completed tasks `< invisibleUntilTasks`, quest is **completely invisible** (`false`). |
| **Mutually Exclusive Questlines** | `Quest.isVisible(TeamData data)` (`Quest.java:868-870`): `data.getFile().isHideExcludedQuests() && data.isExcludedByOtherQuestline(this)` | Choice-branch questlines hidden once another branch is chosen. |
| **Dependency-Gated Quest Visibility** | `Quest.isVisible(TeamData data)` (`Quest.java:872-883`):<br>- `hide_until_deps_complete` (tristate -> chapter `hideQuestUntilDepsComplete()`): `data.areDependenciesComplete(this)`<br>- `hide_until_deps_visible` (tristate -> chapter `hideQuestUntilDepsVisible()`): `data.areDependenciesVisible(this)`<br>- Default (both false): `streamDependencies().anyMatch(dep -> dep.isVisible(data))` | Hides locked quest nodes (or hides entire downstream tree until deps are complete/visible). Note: `QuestLink.isVisible(data)` delegates to `getQuest().map(q -> q.isVisible(data)).orElse(false)`. |
| **Quest Tasks & Details Gating** | `Quest.hideDetailsUntilStartable()` (`Quest.java:1155-1157`), checked in `QuestButton.java:177` and `FTBQuestsCommands.java:237` via `TeamData.canStartTasks(quest)` (`TeamData.java:596-604`) | Quest node may appear on canvas, **but tasks & details remain hidden** unless `canStartTasks(quest)` (`ProgressionMode.FLEXIBLE || areDependenciesComplete(quest)`, not excluded, not on repeat cooldown). |
| **Quest Description / Lore Text Gating** | `Quest.getHideTextUntilComplete()` + `Chapter.isHideTextUntilComplete()`, checked in `ViewQuestPanel.java:366-367` (`isCompleted(quest)`) | **Spoiler trap**: Even on an already visible/startable quest, description text & guide link stay hidden until `teamData.isCompleted(quest)`! |
| **Invisible / Blocked Rewards** | `ViewQuestPanel.java:217`: `!teamData.isRewardBlocked(reward) && reward.getAutoClaimType() != RewardAutoClaim.INVISIBLE` | Secret/auto-invisible or team-blocked rewards must not be disclosed. |
| **Edit Mode Bypass** | `BaseQuestFile.canEdit()` / `PermissionsHelper.canPlayerEdit(player)` (`ServerQuestFile.java:235`) | Only creative/OP quest editors see invisible quests; normal players must never bypass via `canEdit()`. |

### 3.3 Why Reading Raw `.snbt` Files (`McInsight GuideIndex` Anti-Pattern) Violates Aria's Policy

Inspecting `GuideIndex.java` in `mcinsight-neoforge-1.21.1-0.1.0-beta.5.jar` confirmed McInsight walks `config/ftbquests/quests/**/*.snbt` on disk with `PlayerScope.NONE`. In Aria, reading `.snbt` files raw on disk is **strictly forbidden** as a player-facing source because:
1. `.snbt` files mix public starter quests, `always_invisible` secret chapters, `invisible` / `hide_until_deps_complete` endgame quests, `hide_details_until_startable` tasks, `hide_text_until_complete` spoilers, and `RewardAutoClaim.INVISIBLE` / command rewards in plain text with zero evaluation.
2. Static `.snbt` quest files contain **no `TeamData`** (`<world>/ftbquests/<team-uuid>.snbt`, party merges, `locked`, `rewardsBlocked`, `ProgressionMode`), nor FTB Teams memberships.
3. Without live `ServerQuestFile.INSTANCE.getTeamData(player)` (server) or synced post-`SyncTeamDataMessage` `ClientQuestFile.INSTANCE.selfTeamData` (`!Util.NIL_UUID.equals(selfTeamData.getTeamId())`), trustworthiness of visibility is **absent**.

### 3.4 Fail-Closed Mapping into `DefaultInformationVisibilityPolicy`

| Condition in FTB Quests | Aria `VisibilityLevel` | Required Enforcement (`ProgressionEntry` / `KnowledgeEvidenceBundle`) |
|---|---|---|
| `ServerQuestFile.INSTANCE == null` (on server), OR on client `!ClientQuestFile.exists()` / `selfTeamData == null` / `Util.NIL_UUID.equals(selfTeamData.getTeamId())` (`"Loading..."` placeholder), OR raw `.snbt` scan without `TeamData` | **`VisibilityLevel.UNKNOWN`** | Return **zero** quest entries; set `hasUnknownVisibilityProgression = true` + explicit `unknownReasons` (never `PUBLIC`). |
| `file.isDisableGui()` OR `teamData.isLocked()` | **`VisibilityLevel.UNKNOWN` / `HIDDEN`** | Do not disclose locked quest tree details (`ProgressionEntry` fields stripped). |
| `!chapterGroup.isVisible(teamData)` OR `!chapter.isVisible(teamData)` OR `!quest.isVisible(teamData)` | **`VisibilityLevel.HIDDEN`** | Completely withhold quest/chapter title, tasks, description, rewards, and dependency spoilers (`ProgressionEntry` clears fields whenever `visibility != PUBLIC`). |
| `quest.isVisible(teamData)` AND `quest.hideDetailsUntilStartable()` && `!teamData.canStartTasks(quest)` | **`PUBLIC` title only (details `HIDDEN`)** | Expose only high-level existence if needed; **strip** tasks, requirements (`visibleRequirements = List.of()`), and rewards. |
| `quest.isVisible(teamData)` AND `hide_text_until_complete` && `!teamData.isCompleted(quest)` | **`PUBLIC` header (`summary` redacted)** | **Withhold** quest description text & guide page link until `teamData.isCompleted(quest)`. |
| `quest.isVisible(teamData)` && `canStartTasks(quest)` (or not hidden) | **`VisibilityLevel.PUBLIC`** | Filter rewards by `!isRewardBlocked && autoClaim != INVISIBLE`; sanitize all quest titles/subtitles/descriptions as **untrusted text** (`AGENTS.md`). |
