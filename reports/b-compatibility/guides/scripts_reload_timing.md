# Script Mods & Datapack Reload Timing: KubeJS (`2101`) & CraftTweaker (`1.21.1`) vs Aria Capture

- **Owner Role**: `guides`
- **Target Baseline**: `30363f3fce92d64a106391eed2f660282293e095` (`wzy-782/aria`, `Minecraft 1.21.1`, `NeoForge 21.1.268`, `Java 21`, `v1.5.0-java-j3`)
- **Evidence Scope**:
  - **Documented / Observed in Upstream Source & Bytecode**: Directly inspected in shallow clones of `kube-mods/kubejs@2101` (`ba1f722587e57ba08f922dfe9ca119b9345beaa9`), `CraftTweaker/CraftTweaker@1.21.1` (`c0467befe01d83632929378a337b64d44a0cbe67`), `klikli-dev/modonomicon@version/1.21.1`, `FTBTeam/FTB-Quests@1.21.1/main`, Aria baseline `scratch/repo/mod/src/main/java/com/aria/companion/game/{GameEventCapture,RuntimeRegistryAndRecipeCapture,McRegistrationHooks}.java`, `tools/LocalModpackKnowledgeService.java`, and NeoForge bytecode in `compiledWithNeoForge_125e5c2dd1b450928afdb22cda3d202603115aa6_output.jar`.
  - **Not Live-Verified**: KubeJS and CraftTweaker JARs are **not** in `.gametest_mods/`, so multi-mod live `/reload` execution with KubeJS/CraftTweaker installed was not executed in `GameTestServer`.

---

## 1. Inspected Primary Sources, Versions & Licenses

| Mod | 1.21.1 Version | Primary GitHub & Pinned Branch / Commit | License & Critical Compliance Notes |
|---|---|---|---|
| **KubeJS** | `2101.7.2` (`mc=1.21.1`, `neoforge>=21.1.199`, `rhino=2101.2.7-build.81`) | `https://github.com/kube-mods/kubejs` *(Note: `KubeJS-Mods/KubeJS` redirects to `kube-mods/kubejs`)* — branch `2101`, commit `ba1f722587e57ba08f922dfe9ca119b9345beaa9` | **`LGPL-3.0`** (`GNU LGPLv3`, `LICENSE.txt` + `neoforge.mods.toml`). LGPLv3 requires object-file/relinking notices if statically linked or subclassed (*"Defining a subclass of a class defined by the Library is deemed a mode of using an interface provided by the Library"*). **Aria MUST NEVER copy, vendor, bundle, or subclass KubeJS classes** (`AGENTS.md` / `START.txt`); inspect `RecipeManager` / `BuiltInRegistries` purely through standard Vanilla/NeoForge APIs. |
| **CraftTweaker** | `21.0` (`mc=1.21.1`, `neoforge>=21.1.8`, `zencode=0.3.8`) | `https://github.com/CraftTweaker/CraftTweaker` — branch `1.21.1`, commit `c0467befe01d83632929378a337b64d44a0cbe67` | **`MIT`** (`LICENSE`, `neoforge.mods.toml`). Even though MIT permits reuse with notice, Aria's project rules forbid copying third-party mod code or adding modpack script-mod hard dependencies. |

---

## 2. Exact NeoForge 1.21.1 `/reload` & Script-Mutation Execution Order

Verified directly from `compiledWithNeoForge_..._output.jar` (`MinecraftServer.reloadResources`, `ReloadableServerResources`, `PlayerList.reloadResources`, `ClientPacketListener`, `EventHooks.onResourceReload`) combined with KubeJS and CraftTweaker source:

### 2.1 Server-Side Pipeline (`/reload` & World Load)

```text
/reload (MinecraftServer.reloadResources -> ReloadableServerResources.loadResources)
 │
 ├─[1] ResourceManager & Virtual Pack Injection
 │     • KubeJS (WorldLoaderPackConfigMixin / MinecraftServerMixin / ReloadableServerResourcesMixin):
 │         ServerScriptManager.createPackResources injects KubeJS virtual datapacks
 │         (BEFORE_MODS, INTERNAL, REGISTRIES, AFTER_MODS, kubejs/data, LAST);
 │         ReloadableServerResourcesMixin.injectKubeJSPacks calls reloadAndCapture() at HEAD.
 │
 ├─[2] PreparableReloadListeners (ReloadableServerResources.listeners() + AddReloadListenerEvent)
 │     ├─ TagManager:
 │     │    • KubeJS TagLoaderMixin (@At("RETURN") of TagLoader.load) runs ServerEvents.tags
 │     │      (TagLoaderKJS.kjs$customTags) and caches registry tags before apply finishes.
 │     ├─ RecipeManager.apply(map, ...):
 │     │    • KubeJS RecipeManagerMixin (priority=1100):
 │     │        @At("HEAD") customRecipesHead runs ServerEvents.specialRecipes + RecipesKubeEvent.post(this, map),
 │     │        mutating raw JsonElement map BEFORE Vanilla parses RecipeHolders.
 │     │        Vanilla builds RecipeManager.byName & RecipeManager.byType.
 │     │        @At("TAIL") addServerData builds KubeServerData / SyncServerDataPayload.
 │     ├─ ServerFunctionLibrary / ServerAdvancementManager
 │     └─ AddReloadListenerEvent listeners (EventHooks.onResourceReload):
 │          • KubeJS KubeJSReloadListener -> posts ServerEvents.RECIPES_AFTER_LOADED.
 │          • CraftTweaker CTCommonEventHandler.resourceReload (EventPriority.LOW) ->
 │              ScriptReloadListener.apply:
 │                1) Binds CraftTweakerTagRegistry to TagManager;
 │                2) fixRecipeManager(): clones RecipeManager.byType & byName into mutable maps;
 │                3) Executes ZenCode scripts (ActionAddRecipe / ActionRemove* mutate byName & byType live);
 │                4) storeScriptsInRecipes(): appends ScriptRecipe (type=crafttweaker:scripts) to byType ONLY.
 │          • Modonomicon BookDataManager.apply -> parses book/category/entry JSONs (not yet built).
 │
 ├─[3] Tag Binding & TagsUpdatedEvent (MinecraftServer.lambda$reloadResources$30)
 │     • ReloadableServerResources.updateRegistryTags():
 │         1) Registry.bindTags(...) binds finalized tag sets (incl. KubeJS tag mutations);
 │         2) AbstractFurnaceBlockEntity.invalidateCache(); Blocks.rebuildCache();
 │         3) Posts TagsUpdatedEvent(registryAccess, UpdateCause.SERVER_DATA_LOAD, false).
 │         >>> ARIA GameEventCapture.onTagsUpdated fires HERE: captures live RecipeManager + tags! <<<
 │
 └─[4] PlayerList.reloadResources() (still in MinecraftServer.lambda$reloadResources$30)
       1) PlayerAdvancements.reload(server.getAdvancements()) for every online player.
       2) Posts OnDatapackSyncEvent(playerList, null):
            • Modonomicon BookDataManager.onDatapackSync -> builds books & sends SyncBookDataMessage.
            • KubeJS KubeJSPlayerEventHandler.datapackSync -> syncs SyncServerDataPayload.
            • ARIA GameEventCapture.onDatapackSync -> SKIPS rebuild if same tick + RecipeManager + "TagsUpdatedEvent".
       3) Broadcasts ClientboundUpdateTagsPacket to all players.
       4) Broadcasts ClientboundUpdateRecipesPacket(recipeManager.getOrderedRecipes()) to all players.
```

### 2.2 Client-Side Sync Order (`Dist.CLIENT`, Multiplayer & Integrated)

1. **`ClientboundUpdateTagsPacket`** (`ClientPacketListener.handleUpdateTags`):
   - **CraftTweaker** `MixinClientPacketListener` / `MixinClientConfigurationPacketListenerImpl` binds client tags and records `RecipeManagerScriptLoader.updateState(UpdatedState.TAGS, null)` **before** vanilla `TagCollector.updateTags` fires `TagsUpdatedEvent(CLIENT_PACKET_RECEIVED)`.
   - **KubeJS** `KubeJSClientEventHandler.tagsUpdated` dismisses server-script error screens on `CLIENT_PACKET_RECEIVED`.
2. **`ClientboundUpdateRecipesPacket`** (`ClientPacketListener.handleUpdateRecipes`):
   - `RecipeManager.replaceRecipes(packet.getRecipes())` replaces client `RecipeManager` (note: packet uses `server.getRecipeManager().getOrderedRecipes()`, which carries `byType` including CraftTweaker `ScriptRecipe`s!).
   - Rebuilds `ClientRecipeBook` & `SessionSearchTrees`, then calls `ClientHooks.onRecipesUpdated(recipeManager)` -> **`RecipesUpdatedEvent`**:
     - **CraftTweaker** `CTClientEventHandler.onRecipesUpdated` (`NORMAL`) calls `RecipeManagerScriptLoader.updateState(UpdatedState.RECIPES, event::getRecipeManager)`: when `hasAll()` (`TAGS && RECIPES`) and `!Services.CLIENT.isSingleplayer()`, executes synced `ScriptRecipe`s on the client `RecipeManager` and strips `ScriptRecipeType.INSTANCE` from `byType` (`allRecipes.removeAll(ScriptRecipeType.INSTANCE)`).
     - **Modonomicon** `ModonomiconNeo.Client::onRecipesUpdated` (`NORMAL`) builds books & pre-renders Markdown.
     - **JEI** `StartEventObserver` (`LOWEST`) restarts JEI after recipes & tags stabilize.

### 2.3 Reload Command Matrix — Critical Non-`/reload` Traps

| Command / Mod Mechanism | What It Actually Reloads | Fires `TagsUpdatedEvent` / `OnDatapackSyncEvent`? | Effect on Aria `GameEventCapture` (`30363f3`) |
|---|---|---|---|
| **Vanilla `/reload`** | Full datapack reload + KubeJS `ServerScriptManager` + KubeJS tags/recipes + CraftTweaker `ScriptReloadListener` + `PlayerAdvancements` + Modonomicon `BookDataManager` | **YES** (both) | **Triggers Aria capture** (`TagsUpdatedEvent` -> `OnDatapackSyncEvent` deduped). Sees both KubeJS and CraftTweaker recipe/tag mutations. |
| **KubeJS `/kubejs reload server-scripts`** (`KubeJSCommands.reloadServer`, `L367-376`) | Reloads JS script ASTs & `VirtualDataPack`s in `ServerScriptManager` **only**. Does **NOT** rerun `RecipeManager.apply` or `TagManager`; prints *"To reload recipes, tags, loot tables and other datapack things, run '/reload'"*. | **NO** | **Aria stays stale!** `TagsUpdatedEvent` & `OnDatapackSyncEvent` never fire, so `GameEventCapture` continues serving old generation `N` (`VERIFIED_CURRENT`) until `/reload` runs. |
| **KubeJS `/kubejs reload startup-scripts`** (`L360-365`) | Reloads `StartupScriptManager` + sends `ReloadStartupScriptsPayload`. Does **not** register new Forge/NeoForge registry items dynamically. | **NO** | No recipe/tag capture trigger. |
| **KubeJS `/kubejs reload config`** / client | Reloads KubeJS config/client scripts only. | **NO** | No server capture trigger. |
| **CraftTweaker `/ct reload`** (`MiscCommands.java:42-56`) | **No-op on scripts/recipes**: prints clickable `/reload` prompt (`crafttweaker.command.misc.reload.info`). | **NO** | Does nothing until `/reload` is run. |
| **FTB Quests `/ftbquests reload`** (`FTBQuestsCommands.java:160, 465`) | Reloads `config/ftbquests/quests/*.snbt` & world `ftbquests` `TeamData` into `ServerQuestFile.INSTANCE`. Conversely, vanilla `/reload` does **NOT** reload FTB Quests! | **NO** | Completely decoupled from datapack reload; a future FTB Quests provider must invalidate on `/ftbquests reload` / `ClearFileCacheEvent` / `SyncQuestsMessage`, **not** rely only on `TagsUpdatedEvent`. |
| **Modonomicon `/modonomicon reload`** (`ReloadBooksCommand.java:33-36`) | Sends `ReloadResourcesOnClientMessage` only to the invoking player (triggers client resource/font reload, **not** server datapack reload). Server book reloads require `/reload`. | **NO** | Server books only rebuild via `/reload` -> `BookDataManager`. |

---

## 3. Impact on Aria `RuntimeRegistryAndRecipeCapture` & `LocalModpackKnowledgeService`

### 3.1 Verified Wiring in Baseline `30363f3`

1. `AriaMod` -> `McRegistrationHooks.registerCommon` wires `GameEventCapture` onto `NeoForge.EVENT_BUS` and attaches `AsyncIndexingKnowledgePort(LocalModpackKnowledgeService)` (`McRegistrationHooks.java:73-78, 370-380`).
2. `GameEventCapture` captures on:
   - `ServerStartedEvent` -> `captureAndDispatchKnowledge(server, "ServerStartedEvent")` (`GameEventCapture.java:203-209`)
   - `TagsUpdatedEvent` (`UpdateCause.SERVER_DATA_LOAD` only) -> `captureAndDispatchKnowledge(server, "TagsUpdatedEvent")` (`GameEventCapture.java:277-288`)
   - `OnDatapackSyncEvent` (`player == null`, skipping if `server.getRecipeManager() == lastCapturedRecipeManager && server.getTickCount() == lastCapturedTick && "TagsUpdatedEvent".equals(lastCaptureCause)`) (`GameEventCapture.java:254-275`)
3. `RuntimeRegistryAndRecipeCapture.captureFrom(...)` (`L117-140`) reads `recipeManager.getRecipes()` (`RecipeManager.byName.values()`), resolves tag members from `BuiltInRegistries.ITEM`, and scans `ResourceManager` (`FileToIdConverter.json("recipe")`) via `inspectRecipeProvenance(...)` (`L384-514`).

### 3.2 Concrete Walkthrough: `create:mixing/brass_ingot` Under KubeJS & CraftTweaker Mutations

Assume a modpack modifies `create:mixing/brass_ingot` (`2x create:brass_ingot` from `#c:ingots/copper` + `#c:ingots/zinc`, `heat_requirement: "heated"`):

| Scenario | How Mod Mutates `RecipeManager` & `ResourceManager` | Timing Relative to `GameEventCapture` | Observed / Inferred Outcome & Gaps in `30363f3` |
|---|---|---|---|
| **1. KubeJS `ServerEvents.recipes`** modifies/replaces `create:mixing/brass_ingot` + `/reload` | `RecipeManagerMixin.customRecipesHead` edits raw JSON map before `RecipeManager.apply(...)` parses `MixingRecipe` (`byName` + `byType`). **No JSON file is written into `ResourceManager`** unless script also writes to `ServerEvents.generateData`. | Complete **before** `TagsUpdatedEvent(SERVER_DATA_LOAD)`. `GameEventCapture` captures updated `RecipeManager` immediately on `TagsUpdatedEvent`. | **Recipes (post-Path-A)**: Sees live KubeJS inputs/outputs/heat from `RecipeManager`.<br>**Provenance Gap**: `inspectRecipeProvenance(resourceManager)` still finds `data/create/recipe/mixing/brass_ingot.json` inside `mod/create`, so `source` still reports `"mod:mod/create"` (or `"minecraft_recipe_manager"` if KubeJS removed `create:mixing/brass_ingot` and generated a synthetic `kjs:...` ID)! |
| **2. KubeJS `ServerEvents.tags('item', ...)`** edits `#c:ingots/zinc` + `/reload` | `TagLoaderMixin.customTags` mutates `TagLoader.load` return map; `updateRegistryTags()` binds updated tag onto `BuiltInRegistries.ITEM` right before firing `TagsUpdatedEvent`. | Complete **before** `TagsUpdatedEvent(SERVER_DATA_LOAD)`. | `BuiltInRegistries.ITEM.getTags()` immediately reflects added/removed tag members during `GameEventCapture`. |
| **3. Player edits KubeJS script & runs ONLY `/kubejs reload server-scripts`** | Updates `ServerScriptManager` ASTs; `RecipeManager` untouched. | **Neither `TagsUpdatedEvent` nor `OnDatapackSyncEvent` fires.** | **Stale Data Bug**: Aria keeps serving old `brass_ingot` with `DataFreshness.VERIFIED_CURRENT` until `/reload` runs. |
| **4. CraftTweaker `.zs` script** removes `create:mixing/brass_ingot` + calls `addJsonRecipe("custom_brass", ...)` + `/reload` | `ScriptReloadListener` (`AddReloadListenerEvent`, `EventPriority.LOW`) clones `byType`/`byName` and executes `ActionRemove*` + `ActionAddRecipe` after `RecipeManager.apply`, plus inserts `ScriptRecipe` (`crafttweaker:scripts`) into `byType`. | Complete **before** `TagsUpdatedEvent(SERVER_DATA_LOAD)`. | **Recipes (post-Path-A)**: `recipeManager.getRecipes()` (`byName`) reflects removal + `crafttweaker:custom_brass`.<br>**Provenance & Marker Caveat**: (a) `source` falls back to `"minecraft_recipe_manager"` (no `ResourceManager` JSON); (b) if Aria ever iterates `getOrderedRecipes()` (`byType`) instead of `getRecipes()` (`byName`), `crafttweaker:scripts` `ScriptRecipe`s appear and MUST be filtered out! |
| **5. Async Indexing Window (`AsyncIndexingKnowledgePort`)** | In `30363f3`, `McRegistrationHooks.java:378-380` calls `LocalModpackKnowledgeService.updateFromCaptureAsync(capture)` on `TagsUpdatedEvent` without calling `invalidate(...)` first. *(Post-push note: J3.1 `99b617d` `P2-002` resolved this by tracking `requestedGeneration`/`publishedGeneration`/`invalidationEpoch` and marking mid-reload responses `INCOMPLETE`.)* | Capture is synchronous on server thread; inverted-index rebuild runs async on `aria-knowledge-indexer` daemon thread (`LocalModpackKnowledgeService.java:87`). | On `30363f3`: brief stale `VERIFIED_CURRENT` window during async build. On `99b617d` (`J3.1`): returns `INCOMPLETE` while `requestedGeneration > publishedGeneration`; J3.2 must preserve `P2-002` generation gates. |
| **6. Progression / Modonomicon Reload Timing vs `TagsUpdatedEvent`** | In `PlayerList.reloadResources()`, `PlayerAdvancements.reload` & `OnDatapackSyncEvent` (which builds Modonomicon `BookDataManager`) run **AFTER** `TagsUpdatedEvent(SERVER_DATA_LOAD)`. | **After** `GameEventCapture`'s `TagsUpdatedEvent` capture. | **Critical Decoupling Rule**: Aria MUST NOT tie Advancement/FTB Quests/Modonomicon cache invalidation to `TagsUpdatedEvent` + `GameEventCapture`'s `OnDatapackSyncEvent` skip (`L269-273`). Progression & Guides need their own invalidation hooks (`OnDatapackSyncEvent`, `AdvancementProgressEvent`, `ClearFileCacheEvent` / `SyncQuestsMessage`, `SyncBookUnlockStatesMessage`). |

---

## 4. Required Design Guardrails for Aria

1. **Always trust live `RecipeManager` over disk/ResourceManager JSON**: Because KubeJS `RecipeManagerMixin` and CraftTweaker `ScriptReloadListener` mutate `RecipeManager` in memory without necessarily writing `data/*/recipe/*.json`, `RuntimeRegistryAndRecipeCapture` must keep treating `RecipeManager` live `RecipeHolder<?>` instances (`Recipe.CODEC` / adapters) as the authoritative source of recipes, treating `ResourceManager` `inspectRecipeProvenance(...)` strictly as *base pack provenance* (noting `"minecraft_recipe_manager"` / `"mod:*"` may reflect in-memory script edits).
2. **Guard against `crafttweaker:scripts` (`ScriptRecipeType`)**: Keep using `recipeManager.getRecipes()` (`byName`) or explicitly skip `crafttweaker:scripts` if `getOrderedRecipes()` (`byType`) is ever used.
3. **Separate Knowledge Generations by Domain**:
   - **Recipes/Tags generation**: invalidated on `ServerStartedEvent`, `TagsUpdatedEvent(SERVER_DATA_LOAD)`, `OnDatapackSyncEvent(null)` (when not already captured on same tick/manager).
   - **Advancements / Modonomicon generation**: invalidated after `PlayerAdvancements.reload` (`OnDatapackSyncEvent`) + `AdvancementProgressEvent` + `SyncBookUnlockStates`.
   - **FTB Quests generation**: invalidated on `ServerQuestFile.load` / `ClearFileCacheEvent` / `SyncQuestsMessage` / `SyncTeamDataMessage` (never on `/reload` alone).
   - **Generation-gated async freshness**: Preserve J3.1 `99b617d` (`P2-002`) `requestedGeneration`/`publishedGeneration`/`invalidationEpoch` gates (reporting `INCOMPLETE` rather than stale `VERIFIED_CURRENT` mid-reload); for deterministic test barriers, await `updateFromCaptureAsync`'s `CompletableFuture`.
4. **Clear Player Messaging on Partial Reloads**: If a modpack ships KubeJS/CraftTweaker and a recipe looks unchanged right after editing scripts, Aria should never claim scripts reloaded unless `/reload` ran (since `/kubejs reload server-scripts` and `/ct reload` explicitly defer recipe/tag reapplication to `/reload`).
