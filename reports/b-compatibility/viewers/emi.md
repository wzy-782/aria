# EMI (1.21.1 NeoForge) Technical Audit

**Audit target**: `dev.emi:emi-neoforge:1.1.24+1.21.1` (Modrinth release `1.1.24+1.21.1+neoforge`, version ID `5sIPA1To`, published `2026-05-13T06:21:14.878169Z`)  
**Frozen pack context**: **EMI is not installed in the current Aria `.gametest_mods/` baseline** (which pins `jei 19.76.1.484` over 15 JARs / 22 loaded mods). This audit is derived by inspecting the official released NeoForge JAR (`emi-1.1.24+1.21.1+neoforge.jar`, including `dev/emi/emi/jemi/**` bytecode via `javap`) and its published `-sources.jar` / `emilyploszaj/emi` `1.21` branch, cross-checked against `.gametest_mods/` compatibility classes in `create-1.21.1-6.0.10.jar`, `Mekanism-1.21.1-10.7.19.85.jar`, `FarmersDelight-1.21.1-1.3.4.jar`, and `Apotheosis-1.21.1-8.9.0.jar`. Live in-game execution of EMI was **Not Run / Not Live-Verified**.

---

## 1. Version Matrix, Distribution Coordinates, Dependencies & License

| Attribute | Verified Value | Evidence / Source |
|---|---|---|
| Mod ID & Version | `emi` `1.1.24+1.21.1+neoforge` | Modrinth version `5sIPA1To`; `META-INF/neoforge.mods.toml` inside `emi-1.1.24+1.21.1+neoforge.jar` (`Observed`) |
| Supported MC / NeoForge | MC `1.21.1`; NeoForge range `[20.4.72-beta,)` (compiled against NeoForge `21.1.28`) | `gradle.properties` (`minecraft_version=1.21.1`, `neoforge_version=21.1.28`); `neoforge.mods.toml` (`Observed`) |
| Required Runtime Deps | `neoforge` `[20.4.72-beta,)` **only** (`dependencies: []` on Modrinth; zero third-party library deps) | `api.modrinth.com/v2/version/5sIPA1To`; `neoforge.mods.toml` (`architectury` in root `build.gradle` is build-time `architectury-plugin` + Loom only) (`Observed`) |
| License | `MIT` (`The MIT License (MIT)`, Copyright (c) 2022 Emi) | `emilyploszaj/emi@1.21/LICENSE`; `neoforge.mods.toml`; Modrinth `fRiHVvU7` (`Observed`) |
| Modrinth | Project `fRiHVvU7` (`https://modrinth.com/mod/emi`), `client_side: required`, `server_side: optional` | `api.modrinth.com/v2/project/fRiHVvU7` (`Observed`) |
| GitHub | `https://github.com/emilyploszaj/emi/` (branch `1.21`) | Modrinth `source_url`; verified raw sources (`Observed`) |
| Maven Repositories | Sleeping Town (`https://repo.sleeping.town/`) and TerraformersMC (`https://maven.terraformersmc.com/releases/`) | `README.md`; both verified serving `maven-metadata.xml` up to `1.1.24+1.21.1` (`Observed`) |
| Maven Coordinates | Compile API: `dev.emi:emi-neoforge:1.1.24+1.21.1:api`<br>Runtime / full mod: `dev.emi:emi-neoforge:1.1.24+1.21.1`<br>Sources (without `jemi`): `dev.emi:emi-neoforge:1.1.24+1.21.1:sources` | `neoforge/build.gradle` + `repo.sleeping.town/.../emi-neoforge-1.1.24+1.21.1.pom` (`Observed`) |
| Native vs Compat in Frozen Pack | **Native EMI plugins**: `Mekanism 10.7.19.85`, `FarmersDelight 1.3.4`, `Curios 9.6.1+1.21.1`, `mcinsight 0.1.0-beta.5`.<br>**JEI-only (requires EMI+JEI JEMI bridge)**: `Create 6.0.10`, `Apotheosis 8.9.0`, `Patchouli 93`. | `unzip -l` across all 15 JARs in `aria/mod/.gametest_mods/` (`Observed`) |

---

## 2. Client vs Server Architecture, Registration & Reload Lifecycle

### 2.1 `Dist.CLIENT` vs Dedicated / Integrated Server
- **Common / Dedicated Server (`dev.emi.emi.platform.neoforge.EmiNeoForge`, `@Mod("emi")`)**:
  - Calls `EmiMain.init()` (an empty method), registers `EmiPacketHandler::init` networking (including `FillRecipeC2SPacket` / `PingS2CPacket`), sends `PingS2CPacket` on `PlayerEvent.PlayerLoggedInEvent`, and registers the OP-only `/emi` command tree (`permission(2)` via `EmiCommands`, dispatching `CommandS2CPacket` to the player).
  - **Does not discover `@EmiEntrypoint` plugins, load `EmiPlugin` instances, run `EmiData`, or populate `EmiRecipeManager` on `Dist.DEDICATED_SERVER` (`Observed`).** `EmiClient.onServer` only tracks whether the connected server advertises EMI's networking channel for inventory recipe filling.
- **Client (`dev.emi.emi.platform.neoforge.EmiClientNeoForge`, `@EventBusSubscriber(modid = "emi", bus = Bus.MOD, value = Dist.CLIENT)`)**:
  - `FMLClientSetupEvent` runs `EmiClient.init()` (`EmiConfig.loadConfig()`), initializes client packet sender, and subscribes `NeoForge.EVENT_BUS` listeners: `RecipesUpdatedEvent -> EmiReloadManager.reloadRecipes()`, `TagsUpdatedEvent -> EmiReloadManager.reloadTags()`, plus screen foreground/post render listeners.
  - `ModelEvent.RegisterAdditional` registers tag models via `EmiTags.registerTagModels(...)`.
  - `RegisterClientReloadListenersEvent` calls `EmiData.init(...)`, registering client resource reload listeners (`PreparableReloadListener`) under `emi:recipe_defaults`, `emi:recipe_category_properties`, `emi:tag_exclusions`, `emi:recipe_filters`, `emi:index_stacks`, `emi:aliases`, and `emi:recipe_additions`.
  - Many core API helpers touch `Minecraft.getInstance()` at class-load or call time (e.g., `EmiApi.client = Minecraft.getInstance()`, `EmiRegistryImpl.client = Minecraft.getInstance()`, `EmiReloadManager.ReloadWorker` inspecting `client.level.getRecipeManager()` and `client.player.connection.enabledFeatures()`).

### 2.2 Plugin Discovery (`EmiEntrypoint` & `EmiPlugin`)
- `EmiAgnosNeoForge.getPluginsAgnos()` scans `ModList.get().getAllScanData()` for `dev.emi.emi.api.EmiEntrypoint`, instantiates each `EmiPlugin` via public no-arg constructor, and wraps it in `EmiPluginContainer(plugin, modId)`.
- During reload (`EmiReloadManager.ReloadWorker`), plugins are sorted so `"emi"` (`VanillaPlugin`) has priority `0` and all others `1`. If `EmiAgnos.isModLoaded("jei")` (`ModList.get().isLoaded("jei")`), EMI appends `new EmiPluginContainer(new JemiPlugin(), "jemi")`.
- Missing/optional mod behavior: EMI has zero hard third-party dependencies, and plugin calls (`initialize`, `register`, `EmiRecipes.lateRecipes`) are wrapped in `try/catch (Throwable)` logging to `EmiReloadLog` without crashing the client (`Observed`). However, notice **`JemiPlugin.register()`**: if `jei` is present, it enters `while (true) { if (runtime != null) break; Thread.sleep(100); }` waiting for JEI's `onRuntimeAvailable(IJeiRuntime)` (`Observed`).

### 2.3 Two-Event Reload Bitmask & Dual-Phase Async Threading
EMI reload synchronization differs materially from both vanilla `RecipeManager` and JEI:
1. **`loadedResourcesMask` gate (`EmiReloadManager`)**:
   - `TagsUpdatedEvent` calls `reloadTags()` -> `loadedResourcesMask |= 1`.
   - `RecipesUpdatedEvent` calls `reloadRecipes()` -> `loadedResourcesMask |= 2`.
   - Only when `loadedResourcesMask == 3` (both tags and recipes received on the client) does EMI clear the mask and start `ReloadWorker` (`Observed`). Thus, a **datapack reload** triggers both client sync events and automatically reloads EMI (`reload()`), whereas a **client resource-pack reload** triggers `RegisterClientReloadListenersEvent` (`EmiData`) but does not itself set `loadedResourcesMask == 3` unless tags/recipes also re-sync. Disconnect/screen-unavailable calls `EmiReloadManager.clear()`.
2. **`ReloadWorker` pipeline (off-thread `status: 0 -> 1 -> 2 | -1`)**:
   - Captures `EmiRecipes.recipeIds` from `client.level.getRecipeManager()` (`Identity` map `Recipe<?> -> ResourceLocation`).
   - Runs `plugin.initialize(EmiInitRegistry)` (serializers, `disableStack`/`disableStacks`, `EmiRegistryAdapter` for custom registries like Mekanism `Chemical`).
   - Runs `EmiHidden.reload()` -> `EmiTags.reload()` -> `EmiStackList.reload()` (which hops back to client main thread via `client.submit(...).join()` to build `CreativeModeTabs`, **caveat**: relies on `client.player != null` and `client.level != null`) -> `plugin.register(EmiRegistry)` -> `EmiStackList.bake()` -> `EmiRecipes.lateRecipes` -> `EmiRecipes.bake()` -> `BoM.reload()` -> `EmiPersistentData.load()` -> `EmiSearch.bake()` -> sets `status = 2`.
3. **Secondary sort thread (`EmiRecipes.Worker`)**:
   - `EmiRecipes.bake()` immediately publishes `EmiRecipes.manager = new Manager(..., doSort=false)`, and spawns **another** background `Thread(activeWorker)` (`EmiRecipes.Worker`) to build the sorted `Manager(..., doSort=true)` (`EmiRecipes.manager = manager`, `setWorker(null)`).
   - **Aria synchronization requirement**: `EmiApi.getRecipeManager()` returns `Manager.EMPTY` prior to reload completion, and stale/unsorted data while `EmiReloadManager.isLoaded()` (`status == 2 && (thread == null || !thread.isAlive())`) is false or `EmiRecipes.activeWorker != null`.

---

## 3. Real Java Call Chain for Semantic Extraction

```java
// Client-side only, only after world join + EmiReloadManager.isLoaded() && EmiRecipes.activeWorker == null
EmiRecipeManager manager = EmiApi.getRecipeManager();

for (EmiRecipeCategory category : manager.getCategories()) {
    ResourceLocation categoryId = category.getId();
    List<EmiIngredient> categoryWorkstations = manager.getWorkstations(category);

    for (EmiRecipe recipe : manager.getRecipes(category)) {
        ResourceLocation emiId = recipe.getId();                 // nullable; synthetic IDs have path starting with "/"
        RecipeHolder<?> backing = recipe.getBackingRecipe();     // RecipeManager.byKey(emiId) or ProxyRecipeManager in JEMI

        List<EmiIngredient> inputs = recipe.getInputs();         // per-slot input ingredients
        List<EmiIngredient> catalysts = recipe.getCatalysts();   // per-recipe catalysts (distinct from category workstations)
        List<EmiStack> outputs = recipe.getOutputs();            // output stacks
        boolean treeSupported = recipe.supportsRecipeTree();

        for (EmiIngredient ing : inputs) {
            long amount = ing.getAmount();                       // item count or fluid/chemical mB
            float chance = ing.getChance();                      // native chance [0..1], default 1.0f
            if (ing instanceof TagEmiIngredient tagIng) {
                TagKey<?> tagKey = tagIng.key;                   // exact TagKey when >= 2 members and not collapsed
            } else if (ing instanceof ListEmiIngredient listIng) {
                List<? extends EmiIngredient> parts = listIng.getIngredients(); // alternatives
            }
            for (EmiStack alt : ing.getEmiStacks()) {
                Object key = alt.getKey();                       // Item, Fluid, Chemical, or JemiStack key
                ResourceLocation id = alt.getId();
                ItemStack itemStack = alt.getItemStack();        // non-empty for ItemEmiStack
                DataComponentPatch components = alt.getComponentChanges();
                EmiStack remainder = alt.getRemainder();         // crafting remainder (e.g., bucket)
                // Note: EmiRegistryAdapter also exists for custom registered types like Chemical
            }
        }
        for (EmiStack out : outputs) {
            long count = out.getAmount();
            float chance = out.getChance();                      // used by native plugins (e.g., Farmer's Delight), NOT Create via JEMI
            Object key = out.getKey();
            DataComponentPatch components = out.getComponentChanges();
        }
    }
}
```

### Key Extraction Capabilities & Caveats (`Observed`)
1. **Inputs, Alternatives, Counts & Outputs**:
   - Unlike JEI's `IRecipeManager.getRecipeIngredients(...)` (which flattens slots), `EmiRecipe.getInputs()` preserves per-slot `EmiIngredient` grouping, while `getEmiStacks()` expands alternatives (`ListEmiIngredient` / `TagEmiIngredient` / `EmiStack`).
   - `EmiIngredient.getAmount()` returns `long` for items, fluids (`FluidEmiStack`, NeoForge `NeoForgeEmiStack` / `NeoForgeEmiIngredient` `SizedFluidIngredient`), and custom `EmiStack` implementations (`ChemicalEmiStack`).
   - **Tag Collapse Caveat (`EmiTags.getIngredient` / `EmiTags.tagIngredient`)**: Even when a plugin constructs `EmiIngredient.of(TagKey)` (e.g., `#mekanism:redstone` or `#c:ingots/zinc` if only 1 item/chemical populates the tag in the pack), `EmiTags.tagIngredient` checks `if (list.size() == 1) return new TagEmiIngredient(key, amount).getEmiStacks().get(0).copy().setAmount(amount);` — **collapsing single-member tags into concrete `EmiStack`s and erasing the `TagKey`** (`Observed`). When wrapping a vanilla `Ingredient` via `EmiIngredient.of(Ingredient)` (or in JEMI `EmiIngredient.of(stacks)`), EMI matches expanded stack sets against `EmiTags.SORTED_TAGS`, preferring `minecraft > c > forge > shorter` (`betterTag`), skipping `TagExclusions`, and dropping to `ListEmiIngredient` if items inside `Ingredient` have non-uniform counts or fail an exact tag cover (`Observed`).
2. **Catalysts vs Workstations**:
   - Category-level workstations: `EmiRecipeManager.getWorkstations(EmiRecipeCategory)`.
   - Recipe-level catalysts: `EmiRecipe.getCatalysts()` (for inputs not consumed in `BoM` tree breakdown, e.g., Farmer's Delight cutting tool or Mekanism chemical-tank representations).
   - **No separate `RENDER_ONLY` role in `EmiRecipe`**: Native plugins decide whether a visual element is only drawn in `addWidgets(WidgetHolder)` or added to `catalysts` / `inputs`.
3. **Chance Metadata**:
   - **Natively supported in data model (`EmiIngredient.getChance()` / `setChance(float)`, `EmiStack.chance = 1.0f`)**.
   - **Actually used by native EMI plugins that model chance**: Verified in `FarmersDelight-1.21.1-1.3.4.jar` (`EMIPlugin` calls `EmiStack.of(ItemStack).setChance(ChanceResult.chance())` when building `CuttingEmiRecipe`).
   - **Lost on JEI-bridged mods (`JemiRecipe`)**: `JemiIngredientAcceptor.coerceStacks` only regex-parses fluid tooltips (`(^|\s)([\d,]+)\s*mB$`); it does **not** extract chance from JEI rich tooltips, so `JemiRecipe` leaves `chance == 1.0f` (`Observed`).
4. **Hidden, Disabled & Blacklisted State**:
   - **Pack/Plugin Disabled (destructive to `EmiRecipeManager`)**: `EmiInitRegistry.disableStack` / `disableStacks`, `EmiData` `index/stacks` (`"disable": true` + `"removed"`/`"filters"`), `EmiData` `recipe/filters`, `EmiRegistry.removeRecipes(...)`, and `EmiRegistry.removeEmiStacks(...)`.
     - `EmiRecipes.bake()` evaluates all `EmiRecipes.invalidators` (`removeRecipes` predicates + `EmiData.recipeFilters` + any recipe whose `inputs`, `outputs`, or `catalysts` match `EmiHidden.isDisabled(i)`). **Filtered recipes are omitted from `EmiRecipes.manager` completely; EMI has no `.includeHidden()` lookup equivalent to JEI** (`Observed`).
   - **Tag-based hiding (`#c:hidden_from_recipe_viewers`)**: Checked in `EmiStackList.isHiddenFromRecipeViewers()` across `Item`, `Block`, `Fluid`, and registered `EmiRegistryAdapter` registries during `EmiStackList.bake()`, removing matching stacks from `EmiApi.getIndexStacks()` (`Observed`). Notice `EmiHidden.isDisabled()` does not directly test `#c:hidden_from_recipe_viewers` unless excluded/disabled in `EmiTags`/`EmiData`, though `EmiTags.reloadTags()` skips tags whose elements are all in `HIDDEN_FROM_RECIPE_VIEWERS`.
   - **User-hidden (`EmiHidden.hiddenStacks`, persisted in EMI user data)**: Checked by `EmiHidden.isHidden(EmiIngredient)` and applied to `EmiStackList.filteredStacks` (sidebar UI only), **leaving `EmiApi.getIndexStacks()` and `EmiApi.getRecipeManager()` intact** (`Observed`).
5. **Backing `RecipeHolder<?>` & Synthetic Recipes**:
   - `EmiRecipe.getBackingRecipe()` recovers the vanilla `RecipeHolder<?>` when `getId()` matches `RecipeManager` (or `JemiRecipe`'s `originalId` via `ProxyRecipeManager`). Synthetic EMI recipes (`emi:/brewing/...`, `emi:/fuel/...`, `emi:/composting/...`, `emi:/generated/...`, `emi:/world_interaction/...`, `jei:/...`) return `null` unless backed by a real recipe ID. `EmiRecipes.manager.getRecipes()` mixes data-driven recipes with all synthetic recipes registered by `VanillaPlugin` and mod plugins.

---

## 4. Render-Only vs Structured Data Boundary

EMI separates semantic recipe declaration (`getInputs()`, `getCatalysts()`, `getOutputs()`, `getAmount()`, `getChance()`) from widget layout (`addWidgets(WidgetHolder)` -> `SlotWidget`, `TankWidget`, `TextWidget`, `TextureWidget`, `FillingArrowWidget`, `AnimatedTextureWidget`) far more cleanly than JEI:
- **Reliably structured in Java (native plugins)**: Per-slot ingredients, alternatives/tags (subject to the 1-member tag collapse), item/fluid/custom counts (`long`), output chances (`float`, when native plugin calls `setChance`), crafting remainders, per-recipe catalysts, and category workstations.
- **Render-only or opaque (`addWidgets` / `JEMI`)**:
  1. **Machine & kinetic/thermodynamic constraints**: Heat tiers (`HeatCondition.HEATED`), Create RPM/stress impact, Mekanism machine RF/J energy bars (`GuiVerticalPowerBar`), and processing durations/rates remain inside `addWidgets()` textures/text/tooltips — **not** represented on `EmiRecipe`.
  2. **`perTickUsage` rate folding**: Native plugins (like Mekanism's `ItemStackChemicalToItemStackEmiRecipe`) pre-multiply per-tick chemical input by fixed `PROCESS_TIME` (`200`) into `EmiIngredient.getAmount()`, conflating flat-per-craft vs per-tick rates unless inspecting `getBackingRecipe()`.
  3. **Custom non-EMI-native renderers & JEMI-wrapped mods**: Any recipe coming through `JemiPlugin` (`Create 6.0.10`, `Apotheosis 8.9.0`) inherits JEI's render-vs-data gap (`chance` tooltip-only, `RENDER_ONLY` slots omitted from `inputs`/`catalysts`/`outputs`, custom `draw()` widgets opaque, fluid amounts recovered only via `"mB"` regex on tooltips).

---

## 5. Frozen Baseline Alignment Traces

### 5.1 Primary Sample: `create:mixing/brass_ingot` (`create:mixing`, Create `6.0.10`)
Source JSON (`create-1.21.1-6.0.10.jar`: `data/create/recipe/mixing/brass_ingot.json`):
`ingredients: [#c:ingots/copper, #c:ingots/zinc]`, `results: [2x create:brass_ingot]`, `heat_requirement: "heated"`.

- **Create `6.0.10` JAR inspection (`Observed`)**: `create-1.21.1-6.0.10.jar` contains **only** `com/simibubi/create/compat/jei/**`. Create ships **no** native `@EmiEntrypoint` / `EmiPlugin`.
- **EMI alone (without JEI)**: `create:mixing/brass_ingot` is **absent** from `EmiApi.getRecipeManager()`.
- **EMI + JEI (`JemiPlugin` bridge, `Observed` in `emi-1.1.24+1.21.1+neoforge.jar`)**:
  1. `JemiPlugin` detects `jei` loaded, replaces JEI's runtime overlays (`registerRuntime`), waits for JEI `IJeiRuntime`, and wraps Create's `MixingCategory` (`create:mixing`) in `JemiCategory` (only skipping namespaces that have native `@EmiEntrypoint` plugins, such as `mekanism` and `farmersdelight`).
  2. Each Create mixing recipe is wrapped in `JemiRecipe`, executing `MixingCategory.setRecipe(JemiRecipeLayoutBuilder, recipe, EmptyFocusGroup)`:
     - `emiRecipe.getId()` -> `jei:/create/mixing/brass_ingot` (`originalId = create:mixing/brass_ingot`); `getBackingRecipe()` resolves `RecipeHolder<?>` via `ProxyRecipeManager`.
     - `emiRecipe.getInputs()` -> `[slot0, slot1]` from `INPUT` slots via `JemiIngredientAcceptor.build()` (`EmiIngredient.of(stacks)`): `#c:ingots/copper` becomes `TagEmiIngredient` if `>= 2` items exist in the pack or **collapses to `ItemEmiStack(minecraft:copper_ingot)` if size == 1**; `#c:ingots/zinc` collapses to `ItemEmiStack(create:zinc_ingot)` if only Create registers zinc in the pack (`EmiTags.tagIngredient` line `list.size() == 1`).
     - `emiRecipe.getOutputs()` -> `[ItemEmiStack(create:brass_ingot, amount=2, chance=1.0f)]`.
     - `emiRecipe.getCatalysts()` -> `[]` (while `manager.getWorkstations(JemiCategory)` gets `[create:mechanical_mixer, create:basin]` from JEI catalysts; note `BasinCategory` adds `create:blaze_burner` with JEI `RecipeIngredientRole.RENDER_ONLY`, which `JemiRecipe` **drops** because `JemiRecipe.java` lines `69-81` (`JemiRecipe` constructor) only record `INPUT`, `CATALYST`, and `OUTPUT`!).
     - **Lost semantics**: `heat_requirement = "heated"` (`HeatCondition.HEATED`), kinetic RPM/stress requirements, and (on other Create recipes like crushing/washing) stochastic output `chance` (`1.0f` in `JemiRecipe`, only drawn via `CreateRecipeCategory.draw` / `addRichTooltipCallback`).

### 5.2 Secondary Sample: `mekanism:metallurgic_infusing/alloy/infused` (`mekanism:metallurgic_infusing`, Mekanism `10.7.19.85`)
Source JSON (`Mekanism-1.21.1-10.7.19.85.jar`: `data/mekanism/recipe/metallurgic_infusing/alloy/infused.json`):
`chemical_input: {amount: 10, tag: "mekanism:redstone"}`, `item_input: {count: 1, tag: "c:ingots/copper"}`, `output: {count: 1, id: "mekanism:alloy_infused"}`, `per_tick_usage: false`.

- **Mekanism native EMI plugin (`Observed` via `javap` on `Mekanism-1.21.1-10.7.19.85.jar`)**:
  1. `MekanismEmi` implements `EmiPlugin`: `initialize()` registers `ChemicalEmiIngredientSerializer` (`ChemicalEmiStack`) and `CHEMICAL_REGISTRY_ADAPTER` (`EmiRegistryAdapter<Chemical>`).
  2. `MetallurgicInfuserEmiRecipe` (subclass of `MekanismEmiHolderRecipe<ItemStackChemicalToItemStackRecipe>`) builds:
     - `getId()` -> `mekanism:metallurgic_infusing/alloy/infused`; `getBackingRecipe()` returns the `RecipeHolder`.
     - `getInputs()` (`2` elements):
       - `inputs[0]`: `addInputDefinition(recipe.getItemInput())` -> `EmiIngredient` for `#c:ingots/copper` (`amount = 1L`; collapses to `ItemEmiStack` if tag has `1` entry in the pack, `TagEmiIngredient` if `>= 2`).
       - `inputs[1]`: `addInputDefinition(recipe.getChemicalInput(), recipe.perTickUsage() ? 200 : 1)` -> since `perTickUsage == false`, constructs `ChemicalEmiStack(chemicalHolder, 10L)` for `#mekanism:redstone` and runs `EmiIngredient.of(list)`. Because `data/mekanism/tags/mekanism/chemical/redstone.json` in Mekanism `10.7.19.85` contains only `["mekanism:redstone"]`, `EmiTags.tagIngredient` collapses it to **`ChemicalEmiStack(mekanism:redstone, amount=10L)`**, preserving the `Chemical` key and `10L` mB amount cleanly (improving on JEI's `-1L` amount gap!) while erasing the `#mekanism:redstone` tag identity.
     - `getOutputs()` -> `[ItemEmiStack(mekanism:alloy_infused, amount=1L, chance=1.0f)]`.
     - `getCatalysts()` -> `addCatalsyst(recipe.getChemicalInput())` expands `#mekanism:redstone` via `RecipeViewerUtils.getStacksFor(..., true)` into **item-form equivalents** (basic `ChemicalTank` filled with `mekanism:redstone` + `CHEMICAL_CONVERSION` items such as `minecraft:redstone`, `minecraft:redstone_block`, `mekanism:enriched_redstone`) rendered in `SlotType.EXTRA` with `.catalyst(true)`.
     - **Lost semantics in EMI view**: Machine energy consumption / `GuiVerticalPowerBar` (rendered purely visually via `FULL_BAR` inside `addWidgets`), upgrade/speed interactions, and `per_tick_usage` boolean (`false` here; `true` in other Mekanism recipes bakes a `*200` tick constant silently into `inputs` amount).
