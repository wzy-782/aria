# REI (Roughly Enough Items, 1.21.1 NeoForge) Technical Audit

**Audit target**: `me.shedaniel:RoughlyEnoughItems-neoforge:16.0.799` (Modrinth `16.0.799+neoforge`, version ID `b8gfS9Je`, published `2025-02-16T11:52:49.583980Z`)  
**Frozen pack context**: **REI is not installed in the current Aria `.gametest_mods/` baseline** (which pins `jei 19.76.1.484`; `cloth-config-15.0.166-neoforge.jar` is present, while `architectury-neoforge` is absent). This audit is derived directly from the official released NeoForge artifacts (`RoughlyEnoughItems-16.0.799-neoforge.jar`, `RoughlyEnoughItems-neoforge-16.0.799-sources.jar`, `RoughlyEnoughItems-api-neoforge-16.0.799-sources.jar`, and `shedaniel/RoughlyEnoughItems@16.x-1.21`), cross-checked against all 15 JARs in `.gametest_mods/`. Live in-game execution of REI was **Not Run / Not Live-Verified**.

---

## 1. Version Matrix, Distribution Coordinates, Dependencies & License

| Attribute | Verified Value | Evidence / Source |
|---|---|---|
| Mod ID & Version | `roughlyenoughitems` `16.0.799` (`16.0.799+neoforge` on Modrinth) | `META-INF/neoforge.mods.toml`; Modrinth version `b8gfS9Je` (`Observed`) |
| Supported MC / NeoForge | MC `1.21` – `1.21.1` (runtime initializer checks `>= 1.21` and `< 1.22`); NeoForge `[21.0,)` (built against `21.0.167`) | `RoughlyEnoughItemsInitializer.java`, `neoforge.mods.toml`, `gradle.properties` (`Observed`) |
| Required Runtime Deps | 1. `architectury` `[8,)` (Modrinth `lhGA9TYQ`; built against `13.0.6`)<br>2. `cloth_config` `[10.0,)` (Modrinth `9s6osm5g`; built against `15.0.130`)<br>3. `neoforge` `[21.0,)` | `neoforge.mods.toml`, Modrinth `b8gfS9Je`, Maven POMs (`Observed`). Note `cloth_config 15.0.166` is in `.gametest_mods/`, whereas `architectury` is missing (`Observed`) |
| License | `MIT` (`MIT License`, Copyright (c) 2018-2023 shedaniel) | `shedaniel/RoughlyEnoughItems@16.x-1.21/LICENSE`; `neoforge.mods.toml`; Modrinth `nfn13YXA` (`Observed`) |
| Modrinth | Project `nfn13YXA` (`https://modrinth.com/mod/rei`), `client_side: optional`, `server_side: optional` (separate server-only packaging also exists as `OM4ZYSws`) | `api.modrinth.com/v2/project/nfn13YXA` (`Observed`) |
| GitHub | `https://github.com/shedaniel/RoughlyEnoughItems` (branch `16.x-1.21`) | Modrinth `source_url` (`Observed`) |
| Maven Repository | `https://maven.shedaniel.me/` | Verified `maven-metadata.xml` and POMs (`Observed`) |
| Maven Coordinates | Compile API: `me.shedaniel:RoughlyEnoughItems-api-neoforge:16.0.799`<br>Runtime / full mod: `me.shedaniel:RoughlyEnoughItems-neoforge:16.0.799` (sources jars also published) | `maven.shedaniel.me` POMs (`Observed`) |
| JEI Compat Addon (`REI Plugin Compatibilities`) | Modrinth `1PfY6b5p` stops at `12.0.93` (`1.20.1`, `forge`). **No `1.21.1` NeoForge release exists**, and REI `16.0.799` itself contains **zero** JEI compatibility bridge (`grep -i jei` matches 0 of 780 source files). | Modrinth `1PfY6b5p`; REI `16.0.799` source tree inspection (`Observed`) |
| Native vs Compat in Frozen Pack | **Native REI plugins**: `Curios 9.6.1+1.21.1` (`CuriosReiPlugin`: exclusion zones only), `mcinsight 0.1.0-beta.5`.<br>**Zero native REI plugin**: `Create 6.0.10`, `Mekanism 10.7.19.85`, `FarmersDelight 1.3.4`, `Apotheosis 8.9.0`, `Patchouli 93`. | `unzip -l` across all 15 JARs in `aria/mod/.gametest_mods/` (`Observed`) |

---

## 2. Client vs Server Architecture, Registration & Reload Lifecycle

### 2.1 `Dist.CLIENT` vs Dedicated / Integrated Server
REI has an unusually explicit three-tier plugin split (`REIPlugin` -> `REIServerPlugin` & `REIClientPlugin`), **yet recipe/display extraction remains strictly `Dist.CLIENT`**:
- **Common / Dedicated Server (`RoughlyEnoughItemsForge` -> `RoughlyEnoughItemsInitializer.onInitialize()` -> `RoughlyEnoughItemsCore`)**:
  - Runs on both physical sides (`FMLEnvironment.dist`), registers Architectury server-side packet handlers (`RoughlyEnoughItemsNetwork`: `MOVE_ITEMS_PACKET`, `CREATE_ITEMS_PACKET`, etc.), and detects `@REIPlugin` / `@REIPluginCommon` / `@REIPluginDedicatedServer` plugins for two registries:
    - `commonPluginManager` (`REIPlugin`): `EntryTypeRegistry`, `EntrySettingsAdapterRegistry`, `RecipeManagerContext`, `ItemComparatorRegistry`, `FluidComparatorRegistry`, `DisplaySerializerRegistry`, `FluidSupportProvider`.
    - `serverPluginManager` (`REIServerPlugin`): `MenuInfoRegistry`, `SlotAccessorRegistry` (used solely for server-side recipe-transfer slot placement & serialized `Display` validation).
  - On `Env.SERVER`, `RoughlyEnoughItemsCore` registers a `PackType.SERVER_DATA` reload listener invoking `ReloadManagerImpl.reloadPlugins(null, ReloadInterruptionContext.ofNever())`, reloading common + server transfer metadata.
  - **Neither `DisplayRegistry`, `CategoryRegistry`, `EntryRegistry`, nor `BasicFilteringRule` exists on `Dist.DEDICATED_SERVER` (`Observed`).** They live exclusively inside `RoughlyEnoughItemsCoreClient.attachClientInternals()` (`@Environment(EnvType.CLIENT)` / `FMLEnvironment.dist == Dist.CLIENT`).
- **Client (`RoughlyEnoughItemsCoreClient`)**:
  - `attachClientInternals()` attaches `clientPluginManager` (`PluginManager<REIClientPlugin>`), instantiating `DisplayRegistryImpl`, `CategoryRegistryImpl`, `EntryRegistryImpl`, `FilteringRuleTypeRegistryImpl`, `ScreenRegistryImpl`, `ViewsImpl`, etc.
  - `PluginDetectorImpl` discovers client plugins via NeoForge `ModList` annotation scanning for `@REIPlugin` (legacy), `@REIPluginCommon`, `@REIPluginClient`, and `REIPluginProvider` services, plus built-ins (`DefaultClientPluginImpl`, `DefaultClientRuntimePlugin`, `HideIngredientsFromTagsPlugin`).

### 2.2 Two-Stage Reload Lifecycle & Background Threading (`ReloadStage`)
- **Triggers**:
  1. `MixinClientPacketListener` injects `@At("HEAD")` into `ClientPacketListener.handleUpdateRecipes` -> fires `RoughlyEnoughItemsCoreClient.PRE_UPDATE_RECIPES` -> calls `reloadPlugins(null, ReloadStage.START, registryAccess)`.
  2. `MixinClientPacketListener` injects `@At("HEAD")` into `ClientPacketListener.handleUpdateTags` -> fires `POST_UPDATE_TAGS` (marks `HideIngredientsFromTagsPlugin` cache dirty).
  3. Architectury `ClientRecipeUpdateEvent.EVENT` (after vanilla `RecipeManager` sync finishes) -> calls `reloadPlugins(endReload, ReloadStage.END)`.
  4. `ClientPlayerEvent.CLIENT_PLAYER_QUIT` terminates reload tasks (`ReloadManagerImpl.terminateReloadTasks()`).
  5. Fallback self-heal on `ClientGuiEvent.INIT_PRE`: if `ReloadStage.START` ran without `ReloadStage.END` on an `AbstractContainerScreen`, REI forces `ReloadStage.END`.
- **Stage responsibilities (`DisplayRegistryImpl` / `EntryRegistryImpl`)**:
  - `ReloadStage.START`: clears `DisplayRegistry`, `EntryRegistry`, `CategoryRegistry`; collects `registerCategories(...)`, `registerEntries(...)`, and initial `registerDisplays(...)` / `registerFiller(...)`.
  - `ReloadStage.END`: runs `DisplayRegistryImpl.fillSortedRecipes()` over `RecipeManagerContext.getAllSortedRecipes()`, runs `DisplayValidator.validate(display)`, calls `displaysHolder.endReload()`, and runs `EntryRegistryImpl.endReload()` (`refilter()`).
- **Async execution (`Observed`)**:
  - Controlled by `ConfigObject.getInstance().doesRegisterRecipesInAnotherThread()` (`advanced.miscellaneous.registerRecipesInAnotherThread = true` by default in `ConfigObjectImpl`).
  - When `true`, `ReloadManagerImpl` executes `reloadPlugins0` on a single-threaded daemon executor named **`REI-ReloadPlugins`**.
  - **Aria synchronization requirement**: Reading `DisplayRegistry.getInstance()` or `ViewsImpl` while `PluginManager.areAnyReloading()` or `ReloadManagerImpl.countRunningReloadTasks() > 0` returns incomplete or cancelled results (`ViewsImpl._buildMapFor` explicitly aborts when `PluginManager.areAnyReloading()` is true).
- **Missing-dependency & runtime errors**:
  - Missing **required** `architectury` or `cloth_config` prevents NeoForge mod loading completely (`neoforge.mods.toml` `type="required"`).
  - Inside `DisplayRegistryImpl`, per-recipe filler failures are caught/logged; `PluginManagerImpl` catches plugin exceptions during reload stages. Note `DisplayValidator` skips category-width validation with `return true` if `CategoryRegistry.get(identifier)` throws `NullPointerException` (though `endReload()` logs an error for unregistered categories).

---

## 3. Real Java Call Chain for Semantic Extraction

```java
// Client-side only, after world join AND !PluginManager.areAnyReloading()
// (and ReloadManagerImpl.countRunningReloadTasks() == 0)
DisplayRegistry displayRegistry = DisplayRegistry.getInstance();
CategoryRegistry categoryRegistry = CategoryRegistry.getInstance();
EntryRegistry entryRegistry = EntryRegistry.getInstance();

// 1. Raw registered & validated displays (NOTE: getAll() includes hidden displays!)
for (Map.Entry<CategoryIdentifier<?>, List<Display>> entry : displayRegistry.getAll().entrySet()) {
    CategoryIdentifier<?> categoryId = entry.getKey();
    Optional<? extends CategoryRegistry.CategoryConfiguration<?>> catConfigOpt =
            categoryRegistry.tryGet(categoryId);

    // Optional category-level filtering & workstations:
    boolean categoryVisible = catConfigOpt
            .map(cfg -> categoryRegistry.isCategoryVisible(cfg.getCategory()))
            .orElse(false);
    List<EntryIngredient> workstations = catConfigOpt
            .map(CategoryRegistry.CategoryConfiguration::getWorkstations)
            .orElse(List.of());

    for (Display display : entry.getValue()) {
        // Explicit visibility check required (DisplayVisibilityPredicate + FilteredStacksVisibilityHandler)
        boolean displayVisible = displayRegistry.isDisplayVisible(display);
        Optional<ResourceLocation> recipeId = display.getDisplayLocation(); // data-pack RL or empty
        Object origin = displayRegistry.getDisplayOrigin(display);        // often RecipeHolder<?> if filled

        List<EntryIngredient> inputs = display.getInputEntries();         // slot-grouped alternatives
        List<EntryIngredient> required = display.getRequiredEntries();    // defaults to getInputEntries()
        List<EntryIngredient> outputs = display.getOutputEntries();       // slot-grouped outputs

        for (EntryIngredient slot : inputs) { // EntryIngredient extends List<EntryStack<?>>
            for (EntryStack<?> alt : slot) {
                EntryType<?> type = alt.getType();      // VanillaEntryTypes.ITEM / FLUID / custom
                ResourceLocation id = alt.getIdentifier();
                Object value = alt.getValue();          // ItemStack / dev.architectury.fluid.FluidStack / custom
                // Amounts live ONLY inside payload:
                // - ItemStack -> ((ItemStack) value).getCount()
                // - FluidStack -> ((dev.architectury.fluid.FluidStack) value).getAmount() (1000L = 1B on NeoForge)
            }
        }
    }
}

// 2. Entry list (unfiltered vs filtered)
Stream<EntryStack<?>> allEntries = entryRegistry.getEntryStacks();
List<EntryStack<?>> visibleEntries = entryRegistry.getPreFilteredList();
```

### Key Extraction Capabilities & Caveats (`Observed`)
1. **Inputs, Alternatives, Counts & Outputs**:
   - `Display.getInputEntries()` and `getOutputEntries()` return `List<EntryIngredient>`, where each `EntryIngredient` implements `List<EntryStack<?>>` — preserving slot grouping and alternative stacks cleanly!
   - **Tag identity is erased by default (`Observed`)**: `EntryIngredients.ofIngredient(Ingredient)` eagerly calls `ingredient.getItems()` and stores plain `EntryStack<ItemStack>` objects in an `ImmutableEntryIngredient`. `EntryIngredientSetting` defines **only `FOCUS_UUID`** (no `TagKey` metadata). Callers can only recover `TagKey` by checking `displayRegistry.getDisplayOrigin(display)` (`RecipeHolder<?>`) or guessing via `EntryStack.getTagsFor()`.
   - **No unified `getAmount()` on `EntryStack`**: Unlike EMI (`EmiIngredient.getAmount() -> long`), REI has no cross-type amount accessor on `EntryStack` or `EntryDefinition`; extractors must switch on `VanillaEntryTypes.ITEM` (`ItemStack.getCount()`), `VanillaEntryTypes.FLUID` (`dev.architectury.fluid.FluidStack.getAmount()`, using Architectury's `1000L` mB bucket unit on NeoForge), or mod-specific custom `EntryType` payloads.
   - **Dynamic displays not in `getAll()`**: Categories driven by `DynamicDisplayGenerator` (`registerDisplayGenerator` / `registerGlobalDisplayGenerator`) synthesize displays lazily during GUI lookup (`ViewsImpl._buildMapFor`), so they do **not** appear in `DisplayRegistry.getAll()` static snapshots.
2. **Catalysts & Workstations**:
   - `Display` has **no `getCatalysts()` method** (`Observed`).
   - Category-level workstations exist via `CategoryRegistry.get(id).getWorkstations()` (`List<EntryIngredient>`).
   - Inside `DisplayCategory.setupDisplay(display, bounds)`, `Slot.markInput()`, `Slot.markOutput()`, and `Slot.unmarkInputOrOutput()` only set `byte` notice marks (`INPUT=1`, `OUTPUT=2`, `UN_MARKED=0`), with no `CATALYST` semantic slot role (`Observed`).
3. **Chance Metadata**:
   - **Absent from REI's data model (`Observed`)**: Neither `Display`, `EntryIngredient`, `EntryIngredientSetting`, `EntryStack`, nor `EntryStack.Settings` has any probability/chance field (`Settings` only holds `RENDERER`, `TOOLTIP_PROCESSOR`, `CONTAINING_NS`, `TOOLTIP_APPEND_EXTRA`, `FLUID_RENDER_RATIO`, `FLUID_AMOUNT_VISIBLE`).
   - Any probabilistic recipe plugin in REI renders chance strictly as custom tooltip text (`EntryStack.tooltip(...)` / `tooltipProcessor`) or category widget labels (`Widgets.createLabel`), i.e., **render-only**.
4. **Hidden, Blacklisted & Visibility State**:
   - **Raw vs filtered displays**: `DisplayRegistry.getAll()` returns **all** registered & validated displays, including hidden ones. Visibility requires calling `displayRegistry.isDisplayVisible(display)` (and `categoryRegistry.isCategoryVisible(category)`).
   - **Built-in & rule-based stack filtering (`EntryRegistry.getPreFilteredList()`)**:
     - `HideIngredientsFromTagsPlugin` registers a built-in `FilteringRule` checking **`c:hidden_from_recipe_viewers`** across `Registries.ITEM`, `Registries.BLOCK`, and `Registries.FLUID` tags (`POST_UPDATE_TAGS` invalidates cache).
     - Mod plugins can hide/show entries via `REIClientPlugin.registerBasicEntryFiltering(BasicFilteringRule<?>)` or `EntryRegistry.removeEntryIf(...)` / custom `FilteringRule`.
     - User blacklist lives in `ConfigObject.getInstance().getFilteredStackProviders()` (`ManualFilteringRule`).
   - **Cascade from hidden entries to displays**: `FilteredStacksVisibilityHandler` (when `ConfigObject.shouldFilterDisplays()` is `true`, the default in `ConfigObjectImpl`) caches `FilteringRule` evaluations across displays and returns `EventResult.interruptFalse()` from `isDisplayVisible(...)` when a display contains filtered stacks, without deleting the display from `DisplayRegistry.getAll()`.

---

## 4. Render-Only vs Structured Data Boundary

REI's `Display` model sits midway between JEI and EMI:
- **Reliably structured in Java (when a native REI plugin exists)**: Per-slot `EntryIngredient` grouping, alternatives list, item/fluid counts (via typed value unwrapping), recipe ID (`getDisplayLocation()`), `RecipeHolder<?>` origin (`getDisplayOrigin()`), and category workstations (`CategoryConfiguration.getWorkstations()`).
- **Render-only or missing from REI semantics**:
  1. **Chance / probability**: Completely unmodeled; tooltip/widget-text only.
  2. **Original `TagKey` / sized-ingredient intent**: Flattened to concrete `EntryStack` lists by `EntryIngredients.ofIngredient(...)`.
  3. **Per-recipe catalysts & process metadata**: Heat levels, RPM/SU, energy (FE/J), per-tick vs per-craft chemical/fluid rates, and custom conditions live exclusively inside `DisplayCategory.setupDisplay(T, Rectangle)` `Widget` lists (labels, textures, animated progress bars, tooltips).
  4. **Dynamic generators**: `DynamicDisplayGenerator` displays only materialize on interactive view queries, not in `DisplayRegistry.getAll()`.
  5. **Ecosystem coverage collapse on 1.21.1 NeoForge**: Unlike EMI (which retains JEMI) and JEI (primary target), REI has **no JEI bridge** on `1.21.1` NeoForge, so any JEI-only or JEI+EMI mod leaves `DisplayRegistry` completely empty for that mod's custom recipe types.

---

## 5. Frozen Baseline Alignment Traces

### 5.1 Primary Sample: `create:mixing/brass_ingot` (`create:mixing`, Create `6.0.10`)
Source JSON (`create-1.21.1-6.0.10.jar`: `data/create/recipe/mixing/brass_ingot.json`):
`ingredients: [#c:ingots/copper, #c:ingots/zinc]`, `results: [2x create:brass_ingot]`, `heat_requirement: "heated"`.

- **Coverage status (`Observed`)**: **Missing / Not Supported in REI `16.0.799` on MC `1.21.1` NeoForge.**
  - `create-1.21.1-6.0.10.jar` contains only `com/simibubi/create/compat/jei/**` (zero REI classes/plugins).
  - `RoughlyEnoughItems-16.0.799-neoforge.jar` contains zero JEI compatibility layer, and `REI Plugin Compatibilities` has no `1.21.1` release.
  - **Result in `DisplayRegistry`**: No `CategoryIdentifier` for `create:mixing`, no `DisplayFiller` registered for `MixingRecipe` / `StandardProcessingRecipe`, **0 displays** for `create:mixing/brass_ingot`. (By inspection, only vanilla-compatible `minecraft:*` recipe types in `DefaultClientPlugin` — crafting/smelting/blasting/smoking/campfire/stonecutting/smithing/anvil/brewing — would appear in REI for items whose recipes use vanilla types.)

### 5.2 Secondary Sample: `mekanism:metallurgic_infusing/alloy/infused` (`mekanism:metallurgic_infusing`, Mekanism `10.7.19.85`)
Source JSON (`Mekanism-1.21.1-10.7.19.85.jar`: `data/mekanism/recipe/metallurgic_infusing/alloy/infused.json`):
`chemical_input: {amount: 10, tag: "mekanism:redstone"}`, `item_input: {count: 1, tag: "c:ingots/copper"}`, `output: {count: 1, id: "mekanism:alloy_infused"}`, `per_tick_usage: false`.

- **Coverage status (`Observed`)**: **Missing / Not Supported in REI `16.0.799` on MC `1.21.1` NeoForge.**
  - `Mekanism-1.21.1-10.7.19.85.jar` contains `mekanism/client/recipe_viewer/jei/` and `mekanism/client/recipe_viewer/emi/` only — **no** `rei/` package (`Observed` via `unzip -l`).
  - Neither Mekanism nor REI registers a custom `EntryType<ChemicalStack>`, `DisplayCategory`, or `DisplayFiller` for `mekanism:metallurgic_infusing`.
  - **Result in `DisplayRegistry`**: **0 displays** for `mekanism:metallurgic_infusing/alloy/infused` (and all `1,262` loaded Mekanism recipes across all `25` active machine types in the frozen baseline, including every chemical-using recipe; note `gas_or_chemical_mechanics: 453` in `j3_gametest_metrics.json` is an incomplete heuristic count across Mekanism + Apothic Enchanting rather than Mekanism's full chemical recipe set).
