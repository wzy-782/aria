# Viewer Pilot Audit: Just Enough Items (JEI) — MC 1.21.1 NeoForge

- **Scope**: Phase 1 Pilot (`viewers/`), inspecting `jei-1.21.1-neoforge-19.76.1.484.jar`, `create-1.21.1-6.0.10.jar`, `Mekanism-1.21.1-10.7.19.85.jar` (read-only via `unzip` / `javap`), baseline `30363f3fce92d64a106391eed2f660282293e095`, and upstream `mezz/JustEnoughItems` (`1.21.1` branch) + Modrinth + BlameJared Maven.
- **Evidence Classification**: Every class, method signature, bytecode behavior, version constraint, and license statement below is **Documented + Observed** from primary artifacts (`javap -c -p`, JAR manifests/TOML, upstream GitHub/Modrinth/Maven metadata, and Aria's `gametest_report.json`), unless explicitly noted as **Not Live-Verified** (no GUI Minecraft client was launched in this headless environment).

---

## 1. Versions, Distribution Coordinates & License

| Field | Verified Value | Primary Source |
|---|---|---|
| **Mod ID / Name** | `jei` / `Just Enough Items` | `jei-1.21.1-neoforge-19.76.1.484.jar` (`META-INF/neoforge.mods.toml`) |
| **Pinned Version** | `19.76.1.484` (latest `1.21.1` NeoForge release as of `2026-12-16`, published `2026-11-29T02:47:05.998845Z`, commit `ad3a87fe797cffc502fd3cb7ee97734f45adbc37`) | Modrinth API `Eynzc0hl`; BlameJared `maven-metadata.xml` |
| **Minecraft Compatibility** | Modrinth `Eynzc0hl`: `["1.21", "1.21.1"]`; `gradle.properties`: `minecraftVersion=1.21.1` (note: `neoforge.mods.toml` literally emits `versionRange="[1.21, 1.21.1)"` from `minecraftVersionRange=[1.21, 1.21.1)` in `gradle.properties`, yet `jei 19.76.1.484` loaded cleanly on MC `1.21.1` + NeoForge `21.1.268` in `gametest_report.json`) | `META-INF/neoforge.mods.toml`, `mezz/JustEnoughItems@1.21.1:gradle.properties`, `reports/gametest/gametest_report.json` |
| **NeoForge Compatibility** | `neoforge` `versionRange="[21.1.238,)"` (`loaderVersion="[4,)"`), `side="BOTH"`, Java `21` (`neoforgeVersion=21.1.251` in upstream `gradle.properties`; minimum `21.1.238` for `TooltipFlagExtension#shouldDisplayAllInformation`) | `META-INF/neoforge.mods.toml`, `gradle.properties` |
| **Mod Dependencies** | **Required (`BOTH`)**: `mezz_config` `[0.6.10,1.0.0)` (`mezz_config-1.21.1-neoforge-0.7.4-standalone.jar` in `.gametest_mods/`); **Optional (`CLIENT`)**: `mezz_config_gui` `[0.7.1,0.8)` | `META-INF/neoforge.mods.toml`, `mod_inventory.json` |
| **GitHub Repo & Branch** | `https://github.com/mezz/JustEnoughItems` (branch `1.21.1`) | GitHub API (`branches`) |
| **Modrinth / CurseForge** | Modrinth project `u6dRKJwZ`: `https://modrinth.com/mod/jei` (version `Eynzc0hl`: `https://modrinth.com/mod/jei/version/Eynzc0hl`); CurseForge project `238222`: `https://www.curseforge.com/minecraft/mc-mods/jei` | Modrinth API, `gradle.properties` |
| **Maven Repo & Coordinates** | Repo: `https://maven.blamejared.com`<br>- API (`compileOnly`): `mezz.jei:jei-1.21.1-neoforge-api:19.76.1.484` (+ `mezz.jei:jei-1.21.1-common-api:19.76.1.484`)<br>- Full NeoForge runtime: `mezz.jei:jei-1.21.1-neoforge:19.76.1.484` | `NeoForge/build.gradle.kts`, `Common/build.gradle.kts`, BlameJared `maven-metadata.xml` |
| **License & Shading Note** | **The MIT License (MIT)** (`LICENSE.txt` in `mezz/JustEnoughItems@1.21.1`, `license="The MIT License (MIT)"` in `neoforge.mods.toml`). Note: the distributed runtime JAR (`Implementation-Title: modShadeJar`) shades `org.apache.lucene:lucene-core:10.5.0` and `net.mezzdev:deduplicating-runner:0.1.0` under `mezz.jei.modshade.*`, overwriting the JAR's `META-INF/LICENSE.txt` with Lucene's Apache-2.0 + third-party notices. Aria must only `compileOnly` the API (zero bundling/redistribution). | `LICENSE.txt` (`1.21.1`), `META-INF/neoforge.mods.toml`, `META-INF/MANIFEST.MF`, `META-INF/LICENSE.txt` |

---

## 2. Real Java Call Chain (Verified Against `19.76.1.484` Bytecode)

### 2.1 Obtaining the Runtime & Enumerating Categories / Recipes

1. **Plugin Entry (`IModPlugin`)**:
   - Annotate a client-isolated class with `@mezz.jei.api.JeiPlugin` implementing `mezz.jei.api.IModPlugin`.
   - Override `getPluginUid()`, `onRuntimeAvailable(IJeiRuntime runtime)`, `onRuntimeRefreshed()`, and `onRuntimeUnavailable()`.
   - Obtain managers from `IJeiRuntime` (`mezz.jei.library.runtime.JeiRuntime`):
     - `IRecipeManager recipeManager = runtime.getRecipeManager();`
     - `IIngredientManager ingredientManager = runtime.getIngredientManager();`
     - `IIngredientVisibility ingredientVisibility = runtime.getIngredientVisibility();`
     - `IEditModeConfig editModeConfig = runtime.getEditModeConfig();`
     - `IFocusFactory focusFactory = runtime.getJeiHelpers().getFocusFactory();`
2. **Enumerating Categories and Recipes**:
   - `recipeManager.createRecipeCategoryLookup().get()` returns `Stream<IRecipeCategory<?>>` (or `.includeHidden().get()` to include hidden categories / categories whose visible recipes or catalysts are empty — see `RecipeManagerInternal.isCategoryHidden`).
   - For each `IRecipeCategory<T> category`:
     - `RecipeType<T> recipeType = category.getRecipeType();` (`getUid()` -> `ResourceLocation`, `getRecipeClass()` -> `Class<? extends T>`).
     - `recipeManager.createRecipeLookup(recipeType).get()` returns `Stream<T>` (or `.includeHidden().get()`).
     - **ID Extraction**: `ResourceLocation id = category.getRegistryName(recipe);` and `List<ResourceLocation> srcIds = category.getSourceRecipeIds(recipe);`.
       - By default (`IRecipeCategory`), if `T` is `net.minecraft.world.item.crafting.RecipeHolder<?>`, `getRegistryName(recipe)` returns `holder.id()`.
       - For synthetic/JEI-only recipe objects (`IJeiBrewingRecipe`, `IJeiAnvilRecipe`, Create `ConversionRecipe`, `CondensedBlockCuttingRecipe`, etc.), `getRegistryName(recipe)` may return a synthetic ID or `null`.

### 2.2 Extracting Inputs, Alternatives, Counts, Outputs & Catalysts (and Why `getRecipeIngredients` Is Inadequate)

JEI `19.76.1.484` exposes **two** recipe-ingredient paths on `IRecipeManager`. Their internal implementations behave very differently:

| Path | Internal Builder | Preserves Slot Boundaries? | Preserves Per-Slot Alternatives? | Triggers GUI Texture/Widget Allocation? |
|---|---|---|---|---|
| `IRecipeManager.getRecipeIngredients(category, recipe)` | `IngredientSupplierHelper` -> `IngredientSupplierBuilder` -> `RecipeIngredientSupplier` | **NO** — `IngredientSupplierBuilder.lambda$buildIngredientSupplier$2` flat-maps all slots of the same `RecipeIngredientRole` into `Map<RecipeIngredientRole, List<ITypedIngredient<?>>>` | **NO** — two input slots (e.g., `#c:ingots/copper` + `#c:ingots/zinc`) collapse into one undifferentiated `List<ITypedIngredient<?>>` | **NO** — uses `IngredientSlotBuilder` (`IgnoredIngredientSlotBuilder` ignores backgrounds, tooltips, renderers, widgets) |
| `IRecipeManager.createRecipeLayoutDrawable(category, recipe, focusFactory.getEmptyFocusGroup())` | `RecipeLayout.create` -> `RecipeLayoutBuilder` -> `RecipeSlotBuilder` -> `RecipeLayout` | **YES** — `layout.getRecipeSlotsView().getSlotViews()` returns ordered `List<IRecipeSlotView>` | **YES** — each `IRecipeSlotView` holds its own `allIngredients` list (`getAllIngredients()` / `getDisplayedIngredients()`) | **PARTIAL** — calls `category.setRecipe(...)` + `buildRecipeLayout(...)` (which calls `Internal.getTextures()` if `needsRecipeBorder()` or `setShapeless()`, and `ISlottedWidgetFactory.createWidgetForSlots` if `addSlotToWidget` is used), **does NOT call `createRecipeExtras(...)` or `draw(...)`** |

**Verified Per-Slot Extraction Chain (via `IRecipeLayoutDrawable`)**:
1. `Optional<IRecipeLayoutDrawable<T>> layoutOpt = recipeManager.createRecipeLayoutDrawable(category, recipe, focusFactory.getEmptyFocusGroup());`
   - Internally catches `RuntimeException | LinkageError` in `RecipeLayout.create(...)` and returns `Optional.empty()` if a plugin's `setRecipe` fails.
2. `IRecipeSlotsView slotsView = layout.getRecipeSlotsView();`
3. Iterate `IRecipeSlotView slot : slotsView.getSlotViews()`:
   - **Role**: `slot.getRole()` (`RecipeIngredientRole`: `INPUT`, `OUTPUT`, `CATALYST`, `RENDER_ONLY`).
   - **Slot Name (optional)**: `slot.getSlotName()` (`Optional<String>`).
   - **Alternatives**:
     - `slot.getAllIngredients()` (`Stream<ITypedIngredient<?>>`) filters out `null` placeholders (`RecipeSlotIngredients.getAllIngredients`), whereas `slot.getAllIngredientsList()` (`List<ITypedIngredient<?>>`) may contain `null` elements (e.g., empty crafting-grid slots).
     - `slot.getDisplayedIngredients()` (`Stream<ITypedIngredient<?>>`) additionally filters by `IIngredientVisibility.isIngredientVisible(typed)`.
   - **Tag Equivalence (Heuristic)**: `Optional<TagKey<?>> tagKey = slot.getTagKey();`
     - `RecipeSlot.calculateTagKey()` invokes `IIngredientHelper.getTagKeyEquivalent(...)` -> `TagUtil.getTagEquivalent(...)`, which scans the registry's tags and returns the **first** tag whose ordered `HolderSet.Named` matches the slot's item/fluid list **exactly** (`areEquivalent`).
     - Caveat: If multiple tags contain the same single item or exact item list, `findFirst()` returns whichever registry tag iterates first; if a plugin filters/modifies the list or uses a compound ingredient, `getTagKey()` returns `Optional.empty()`.
   - **Typed Ingredient ID, Display Name, and Count/Amount**:
     - For each `ITypedIngredient<?> typed` from `slot.getAllIngredients()`:
       - `IIngredientType<V> type = typed.getType();` (`VanillaTypes.ITEM_STACK` for `ItemStack`, `NeoForgeTypes.FLUID_STACK` for `FluidStack`, or third-party types such as Mekanism `ChemicalStack`).
       - `V value = typed.getIngredient();`
       - `IIngredientHelper<V> helper = ingredientManager.getIngredientHelper(type);`
       - `ResourceLocation id = helper.getResourceLocation(value);`
       - `String uid = helper.getUniqueId(value, UidContext.Recipe);`
       - `String displayName = helper.getDisplayName(value);`
       - `long amount = helper.getAmount(value);`
         - `ItemStackHelper.getAmount(ItemStack)` returns `stack.getCount()`.
         - `FluidIngredientHelper.getAmount(FluidStack)` delegates to `FluidHelper.getAmount(stack)` (mB).
         - **CRITICAL DEFAULT TRAP**: `IIngredientHelper.getAmount(V)` defaults to `-1L`! Third-party helpers that omit overriding `getAmount` — verified directly in `Mekanism-1.21.1-10.7.19.85.jar` `mekanism.client.recipe_viewer.jei.ChemicalStackHelper` — return `-1L` via the JEI API even when the underlying stack carries an amount.
4. **Catalysts**:
   - `IRecipeCatalystLookup catLookup = recipeManager.createRecipeCatalystLookup(recipeType);` (add `.includeHidden()` for hidden catalysts).
   - `catLookup.get()` returns `Stream<ITypedIngredient<?>>` (each registered machine/catalyst stack; `.getItemStack()` convenience filters to `ItemStack`).
   - `catLookup.getGroups()` returns `Stream<Consumer<IIngredientAcceptor<?>>>` preserving each `addRecipeCatalysts(...)` group (e.g., alternative tiers).
   - Note: Some plugins also add catalyst/station items **inside** `setRecipe(...)` with `RecipeIngredientRole.CATALYST` or `RecipeIngredientRole.RENDER_ONLY` (seen in Create's `BasinCategory`).

### 2.3 Chance Metadata (Not Exposed Structurally)

- **Verified Absence in JEI API (`19.76.1.484`)**: `IRecipeSlotView`, `IRecipeSlotDrawable`, `ITypedIngredient`, `IIngredientHelper`, and `IRecipeCategory` contain **zero** methods or fields for probability/chance metadata.
- **How Mods Represent Chance in JEI**:
  - Verified in `create-1.21.1-6.0.10.jar` (`CreateRecipeCategory`, `BasinCategory`, `CrushingCategory`):
    1. Chance `< 1.0f` switches the slot background texture via `setBackground(getRenderedSlot(output), -1, -1)` (`AllGuiTextures.JEI_CHANCE_SLOT` vs `JEI_SLOT`).
    2. Chance is attached as a GUI hover tooltip via `IRecipeSlotBuilder.addRichTooltipCallback(addStochasticTooltip(output))`, which appends a localized `MutableComponent` (`CreateLang.translateDirect("recipe.processing.chance", ...)` formatted in `ChatFormatting.GOLD`) into `ITooltipBuilder` inside `RecipeSlot.getTooltip()`.
  - Therefore, JEI **only renders** chance visually (texture + localized hover string); it **cannot** reliably expose structured probability numbers to Java callers without scraping localized tooltip text or inspecting mod-native `Recipe` objects (`ProcessingOutput.getChance()`).

### 2.4 Hidden / Blacklisted State

Verified across `RecipeManagerInternal`, `IngredientVisibility`, `IngredientBlacklistInternal`, `EditModeConfig`, and `Tags`:
1. **Recipe & Category Hiding (Runtime API)**:
   - `IRecipeManager.hideRecipes(type, recipes)` / `hideRecipeCategory(type)` store exclusions in `RecipeTypeData.hiddenRecipes` and `RecipeManagerInternal.hiddenRecipeTypes`.
   - `createRecipeLookup(type).get()` and `createRecipeCategoryLookup().get()` omit hidden entries by default; pass `.includeHidden()` and diff against default `.get()` to detect hidden state.
2. **Tag-Based Ingredient Hiding (`c:hidden_from_recipe_viewers`)**:
   - `mezz.jei.api.constants.Tags.HIDDEN_FROM_RECIPE_VIEWERS` (`ResourceLocation("c", "hidden_from_recipe_viewers")`), queried via `helper.isHiddenFromRecipeViewersByTags(typed)`.
3. **API Runtime Ingredient Blacklist**:
   - `IIngredientVisibility.hideIngredients(type, ingredients, contexts)` updates `IngredientBlacklistInternal.hiddenIngredientUids` keyed by `UidContext` (`Ingredient` vs `Recipe`).
4. **Player Edit-Mode Blacklist (`config/jei/blacklist.json`)**:
   - `IEditModeConfig.isIngredientHiddenUsingConfigFile(typed)` (persisted per-client in `config/jei/blacklist.json`). Note `IngredientVisibility.isIngredientVisible` only applies `EditModeConfig` when `!toggleState.isEditModeEnabled()`.
5. **Combined Visibility Checks**:
   - Ingredient level: `ingredientVisibility.isIngredientVisible(typedIngredient)` (checks `IngredientBlacklistInternal` -> `c:hidden_from_recipe_viewers` -> `EditModeConfig`) or `UidContext.Recipe` overload.
   - Recipe level: `RecipeManagerInternal.isRecipeVisible` checks `hiddenRecipes` and `FocusLink` ingredient visibility (using `UidContext.Recipe`). Also `RecipeManagerInternal.isCategoryHidden` treats a category as hidden if `hiddenRecipeTypes` contains it, OR if it had catalysts registered and all catalysts became hidden, OR if `getRecipesStream(..., false)` is empty.

---

## 3. Execution Context, Lifecycle, Reload & Missing-Dependency Behavior

### 3.1 `Dist.CLIENT` vs Dedicated Server vs Integrated Server

- **Dedicated Server (`Dist.DEDICATED_SERVER`)**:
  - `JustEnoughItems.<init>(IEventBus, Dist)` (`mezz.jei.neoforge.JustEnoughItems`) registers `MinecraftLocaleSupplier`, `ServerConfig` (`jei-server.toml` for cheat/give permissions), and `NetworkHandler` (recipe-transfer / cheat / item-deletion packets).
  - It checks `if (dist.isClient())` before invoking `JustEnoughItemsClientSafeRunner.registerClient()`.
  - **Consequence**: On a dedicated server, `ForgePluginFinder.getModPlugins()`, `JeiStarter`, `IJeiRuntime`, `IRecipeManager`, `IRecipeCategory`, and `IIngredientManager` **never load or exist**.
- **Client & Integrated Server (`Dist.CLIENT`)**:
  - `JustEnoughItemsClient` initializes `StartEventObserver` on the **client** side.
  - `StartEventObserver` starts `JeiStarter.start()` ONLY after **both** `ClientPlayerNetworkEvent.LoggingIn` (`LOWEST`) AND `RecipesUpdatedEvent` (`LOWEST`) have fired for the active client connection (`observedLogin && observedRecipeSync`), with a fallback check on `ScreenEvent.Init.Pre` when an `AbstractContainerScreen` opens.
  - **Mismatch with Aria's `RuntimeRegistryAndRecipeCapture`**:
    - Aria captures on the **server thread** during `ServerStartedEvent` / `OnDatapackSyncEvent` (`RuntimeRegistryAndRecipeCapture.captureOnServerThread`).
    - At `ServerStartedEvent` time in singleplayer, the client player has not logged in yet and JEI's `IJeiRuntime` is **not yet available** (`onRuntimeAvailable` has not fired).
    - Conversely, on `ClientPlayerNetworkEvent.LoggingOut`, `StartEventObserver` transitions back to `LISTENING` and calls `JeiStarter.stop()` -> `IModPlugin.onRuntimeUnavailable()` -> `Internal.onRuntimeStopped()` (clearing `Internal.jeiRuntime`).
  - **Missing-JEI-on-Server Case** (client has JEI, server does not):
    - `displayTest="IGNORE_SERVER_VERSION"` allows joining.
    - Against a NeoForge server without JEI, NeoForge still syncs `RecipeManager` via `RecipesUpdatedEvent` (`Internal.hasClientSyncedRecipes() == true`), so JEI has full server-synced recipes (`ConnectionToServer.isJeiOnServer()` is `false`, disabling server recipe-transfer packets only).
    - Against a Vanilla server without JEI, `JeiStarter.start()` falls back to `VanillaClientRecipeLoader.getVanillaRecipes(registryAccess)` (vanilla datapack JSONs only).

### 3.2 Registration Lifecycle & Reload Behavior

1. **Startup / Login (`JeiStarter.start()`)**:
   - Calls `IModPlugin`: `configureJei` -> `registerItemSubtypes` / `registerFluidSubtypes` -> `registerIngredients` / `registerExtraIngredients` / `registerIngredientAliases` -> `registerModInfo` -> `registerCategories` / `registerVanillaCategoryExtensions` -> `registerRecipes` -> `registerRecipeCatalysts` -> `registerRecipeTransferHandlers` -> `registerGuiHandlers` -> `registerAdvanced` -> `registerRuntime` -> `onRuntimeAvailable(IJeiRuntime)`.
   - Note: `JeiStarter.start()` asserts `Minecraft.getInstance().level != null` and `ErrorUtil.assertMainThread()` on `addRecipes` / `hideRecipes` (client main thread).
2. **Datapack Reload (`/reload`, KubeJS/datapack recipe changes)**:
   - Server syncs updated `RecipeManager` to client -> `RecipesUpdatedEvent` fires -> `JustEnoughItemsClient.onRecipesUpdatedEvent` updates `Internal.setClientSyncedRecipes(recipes)` -> `StartEventObserver.onRecipesUpdatedEvent` sees `state == JEI_STARTED && Internal.hasClientSyncedRecipes()` and calls `restart()`, which executes `stop()` (`onRuntimeUnavailable`) followed by `start()` (full plugin rebuild + `onRuntimeAvailable` with new `IJeiRuntime`).
3. **Resource Pack Reload (F3+T / textures / lang)**:
   - `JustEnoughItemsClient` registers a `RegisterClientReloadListenersEvent` listener calling `JeiGuiColors.onResourceManagerReload`, `ResourceReloadHandler.onResourceManagerReload` (rebuilds `IngredientFilter`), and `jeiStarter.onRuntimeRefreshed()` (`IModPlugin.onRuntimeRefreshed()`). Recipes/categories are **not** rebuilt on pure client resource reload.

### 3.3 Missing-Dependency / Optional-Dependency Behavior

- If Aria does **not** add a hard dependency on `jei` (or `mezz_config`) in `neoforge.mods.toml`:
  - `ForgePluginFinder.getModPlugins()` discovers plugins via `ModList.get().getAllScanData()` (`@JeiPlugin` bytecode annotation metadata).
  - When JEI is **absent**, NeoForge does not instantiate `@JeiPlugin` classes unless Aria's own code references them.
  - Isolating all `mezz.jei.api.*` imports inside a client-only `@JeiPlugin` adapter class and checking `FMLEnvironment.dist.isClient() && ModList.get().isLoaded("jei")` prevents `NoClassDefFoundError` on dedicated servers and JEI-less clients.

---

## 4. Rendering GUI/Slots vs Reading Structured Semantic Data

| Capability | JEI Can Render GUI/Slots? | JEI Can Reliably Read Structured Semantic Data in Java? | Verified Reason (`19.76.1.484` + Create `6.0.10` + Mekanism `10.7.19.85`) |
|---|---|---|---|
| **Category list & recipe IDs** | Yes | **Partial** | `RecipeHolder<?>` categories expose `getRegistryName` (`ResourceLocation`); synthetic categories (brewing, anvil, Create `ConversionRecipe`, `CondensedBlockCuttingRecipe`) return `null` or synthetic IDs. |
| **Per-slot inputs & alternatives** | Yes | **Conditional (Client-Only)** | `getRecipeIngredients` flattens slots by role (unusable for slot structure). `createRecipeLayoutDrawable(...).getRecipeSlotsView().getSlotViews()` preserves per-slot alternatives, **but** invokes client-side `setRecipe(...)` + `buildRecipeLayout(...)` (which requires `Internal.getTextures()` / client runtime). |
| **Tag identity (`#namespace:tag`)** | Renders tag grid tooltip | **Heuristic Only** | `IRecipeSlotView.getTagKey()` uses `TagUtil.getTagEquivalent` exact ordered list equality (`findFirst()`), not the recipe's original `Ingredient.TagValue`. Ambiguous when tags share identical members; `empty()` for filtered/compound ingredients. |
| **Item & Fluid amounts** | Yes | **Yes (Items/Fluids); Fragile (Custom Types)** | `ItemStackHelper` & `FluidIngredientHelper` implement `getAmount`. `IIngredientHelper.getAmount` defaults to `-1L` (e.g., Mekanism `ChemicalStackHelper` does not override it). Some categories normalize counts or split/combine stacks visually. |
| **Catalyst / Station blocks** | Yes | **Partial** | `createRecipeCatalystLookup` returns catalysts, but some categories place conditional catalysts/machines in `setRecipe` as `CATALYST` or `RENDER_ONLY` slots (`BasinCategory`), or render machines purely in `draw()` (`AnimatedMixer`). |
| **Chance / Probability outputs** | Yes (gold border + hover text) | **No** | Not represented in `IRecipeSlotView` or any JEI API. Only present as custom `IDrawable` slot background + localized `Component` from `IRecipeSlotDrawable.getTooltip()`. |
| **Heat / Energy / FE / Kinetic RPM / SU / Multiblock / Placement** | Yes (text, gauges, 3D animations) | **No** | Drawn directly via `GuiGraphics` inside `IRecipeCategory.draw(...)` / `createRecipeExtras(...)` / `getTooltip(...)` (e.g., `MixingCategory.draw` renders `AnimatedBlazeBurner` + `"Heated"` text; kinetic RPM/SU and basin-below-mixer geometry are absent even from JEI visuals). |

---

## 5. Frozen Sample Trace: `create:mixing/brass_ingot` (`create:mixing`)

Raw JSON (`create-1.21.1-6.0.10.jar`: `data/create/recipe/mixing/brass_ingot.json`):
- `type`: `"create:mixing"`, `heat_requirement`: `"heated"`
- `ingredients`: `[{"tag": "c:ingots/copper"}, {"tag": "c:ingots/zinc"}]`
- `results`: `[{"count": 2, "id": "create:brass_ingot"}]`

### 5.1 Through `CreateJEI` / `MixingCategory` -> JEI API

1. **Plugin Registration (`CreateJEI`)**:
   - `CreateJEI` (`@JeiPlugin`) calls `CreateJEI.loadCategories()` -> builds `MixingCategory.standard` (`RecipeType.createRecipeHolderType(ResourceLocation("create", "mixing"))`, holding `RecipeHolder<BasinRecipe>`).
   - `CreateJEI.consumeTypedRecipes` pulls `Minecraft.getInstance().getConnection().getRecipeManager().getAllRecipesFor(AllRecipeTypes.MIXING.getType())`.
   - `CreateRecipeCategory.registerCatalysts` registers `create:mechanical_mixer` and `create:basin` into JEI's catalyst registry.
2. **`MixingCategory` / `BasinCategory.setRecipe` Execution (when `createRecipeLayoutDrawable` runs)**:
   - Calls `ItemHelper.condenseIngredients(recipe.getIngredients())` -> `[Pair(#c:ingots/copper, 1), Pair(#c:ingots/zinc, 1)]`.
   - For each `Pair`, expands `ingredient.getItems()`, copies each `ItemStack`, sets `count = 1`, and calls `builder.addSlot(RecipeIngredientRole.INPUT, x, y).setBackground(BASIC_SLOT, -1, -1).addItemStacks(stacks)` (**note**: calls `addItemStacks`, not `addIngredients(Ingredient)`).
     - `IRecipeSlotView` #0 (`INPUT`): `getAllIngredients()` -> `ItemStack`s for `#c:ingots/copper` (`count=1`); `getTagKey()` runs heuristic `TagUtil.getTagEquivalent` match (may pick `#c:ingots/copper` or first equivalent single-item tag).
     - `IRecipeSlotView` #1 (`INPUT`): `getAllIngredients()` -> `ItemStack`s for `#c:ingots/zinc` (`count=1`); `getTagKey()` heuristic.
   - `recipe.getFluidIngredients()` is empty (`0` fluid input slots).
   - `recipe.getRollableResults()` -> 1 `ProcessingOutput` (`create:brass_ingot`, `count=2`, `chance=1.0f`):
     - `builder.addSlot(RecipeIngredientRole.OUTPUT, x, y).setBackground(BASIC_SLOT, -1, -1).addItemStack(ItemStack(create:brass_ingot, 2)).addRichTooltipCallback(addStochasticTooltip(output))`.
     - `IRecipeSlotView` #2 (`OUTPUT`): `getAllIngredients()` -> `[ItemStack(create:brass_ingot, 2)]`, `helper.getAmount(...) == 2`.
   - `recipe.getRequiredHeat()` returns `HeatCondition.HEATED`:
     - `HeatCondition.HEATED.testBlazeBurner(HeatLevel.NONE)` is `false` -> `BasinCategory` adds `IRecipeSlotView` #3 with role `RecipeIngredientRole.RENDER_ONLY` containing `create:blaze_burner` (`ItemStack(create:blaze_burner, 1)`).
     - `HeatCondition.HEATED.testBlazeBurner(HeatLevel.KINDLED)` is `true` -> `create:blaze_cake` (`CATALYST`) is **not** added.
3. **What JEI Drops or Only Renders for `brass_ingot`**:
   - **`IRecipeManager.getRecipeIngredients(category, holder)`**: merges slot #0 and slot #1 into one flat `INPUT` list, destroying the two-slot distinction; `RENDER_ONLY` slot (`blaze_burner`) is separated from `CATALYST` (`mechanical_mixer`, `basin`).
   - **`IRecipeManager.createRecipeLayoutDrawable(...)` (`IRecipeSlotsView`)**: preserves slots #0, #1 (`INPUT`), #2 (`OUTPUT`), #3 (`RENDER_ONLY` `blaze_burner`), and `IRecipeCatalystLookup` yields `mechanical_mixer` + `basin`. **However**:
     - `HeatCondition.HEATED` (vs `SUPERHEATED`) is **not** exposed structurally — `MixingCategory.draw` + `BasinCategory.draw` render `AnimatedBlazeBurner` + `GuiGraphics.drawString(font, "Heated", ...)` directly to screen.
     - `AnimatedMixer` and kinetic requirements (mechanical power / minimum RPM / stress / basin placed beneath mixer) are **not** in any slot or JEI API field.

### 5.2 Comparison vs Common/Server `RecipeHolder` & `Recipe.CODEC`

- In `30363f3` `RuntimeRegistryAndRecipeCapture`, `create:mixing/brass_ingot` was marked `UNSUPPORTED` (`dynamic_special_crafting`, `dynamic_or_non_item_output`) strictly because `ProcessingRecipe.isSpecial()` returns `true` (`iconst_1; ireturn`) to hide from the Vanilla Recipe Book (line 534 skipped `getResultItem` when `recipe.isSpecial()`).
- Meanwhile, the underlying `RecipeHolder<BasinRecipe>` (`MixingRecipe`) **already exists on the common/server thread** in `MinecraftServer.getRecipeManager()`:
  - `holder.id()` -> `create:mixing/brass_ingot` (exact, even on dedicated server)
  - `recipe.getIngredients()` -> exact `Ingredient` instances preserving `Ingredient.TagValue` (`#c:ingots/copper`, `#c:ingots/zinc`) without reverse tag guessing
  - `recipe.getResultItem(registries)` -> `ItemStack(create:brass_ingot, 2)` (verified in `ProcessingRecipe.getResultItem` bytecode)
  - `Recipe.CODEC.encodeStart(RegistryOps, recipe)` -> encodes `ingredients`, `results` (with `chance` if `< 1.0f`), `heat_requirement: "heated"`, and `fluidIngredients`/`fluidResults` on common/server without `Dist.CLIENT` or JEI!

---

## 6. Pilot Conclusion (Pre-EMI/REI)

1. **JEI is strictly `Dist.CLIENT`-only for recipe/ingredient data** (`IModPlugin`, `IJeiRuntime`, `IRecipeManager` do not exist on `Dist.DEDICATED_SERVER`, and in singleplayer only initialize after client login + `RecipesUpdatedEvent`, asynchronously from `ServerStartedEvent`).
2. **JEI's `IRecipeSlotsView` is a GUI-slot projection, not a lossless semantic schema**: it hides chance (`ProcessingOutput.getChance()`), heat/temperature (`HeatCondition`), energy/RPM, processing duration, and non-overridden custom ingredient amounts (`IIngredientHelper.getAmount` defaults to `-1L`) inside `draw()` / `addRichTooltipCallback()` / mod classes, and `getTagKey()` is a registry-scan heuristic.
3. **For recipes backed by `RecipeManager` (`create:mixing/brass_ingot`, etc.)**, JEI adds no item/fluid structural data that isn't already obtainable common-side from `RecipeHolder` / `Recipe.CODEC` / optional mod adapters — JEI's unique value would be limited to **client-side** synthetic JEI-only recipes (e.g., `IJeiBrewingRecipe`, `IJeiAnvilRecipe`, `ConversionRecipe`, `IJeiIngredientInfoRecipe`) and client visibility/blacklist (`IEditModeConfig`, `hideRecipes`) if a client-side supplement is ever desired.
