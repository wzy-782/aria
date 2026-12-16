# End-to-End Walkthrough: From Unopened Loot & Player Inventory to Usable Create & Mekanism Machines

> **Purpose**: Concrete, contract-aligned trace showing how Aria resolves items starting from a world loot container boundary through crafting and machine processing, explicitly marking **visibility guardrails** (`HIDDEN`) and **world/runtime preconditions (`UNKNOWN`)** that recipes alone can never verify.
> **Baseline Pack**: `30363f3` (`22` loaded mods; `Create 6.0.10` + `Mekanism 10.7.19`; **no `MekanismGenerators`** in `.gametest_mods/`).

---

## Stage 0 — Hard Visibility Boundary: Unopened Loot Container (`HIDDEN`)

Suppose the player stands in front of an unopened dungeon/village chest (`RandomizableContainer` with `getLootTable() != null`).

1. **Snapshot Guard (`SnapshotCapture.java:502-505, 592-595, 604-606`)**:
   - `SnapshotCapture.isUnopenedLootContainer(be)` checks `be instanceof RandomizableContainer rc && rc.getLootTable() != null`.
   - Before any `getItem()` or `isEmpty()` call (which would trigger vanilla `unpackLootTable` and leak/mutate server loot), `SnapshotCapture` records `"unopened_loot_container_restricted"` in `unknownFields` and returns `ObservedContainerRecord.unknown(..., "unopened_loot_container_restricted", List.of())`.
2. **Sanitizer & Policy Enforcement (`InventoryContainerSanitizer.java:27, 82-96`, `DefaultInformationVisibilityPolicy.java:68-83`)**:
   - `DefaultInformationVisibilityPolicy.classifyContainerAccess(playerAuthorized, unopenedLootContainer=true, chunkLoaded, visibilityDeterminable)` returns **`VisibilityLevel.HIDDEN`**.
3. **Required Aria Behavior**:
   - Aria **MUST NOT** inspect, guess, or suggest recipes using items inside an unopened loot chest.
   - Any crafting/machine plan may only read `carriedInventory` (`EvidenceStatus.VERIFIED_CURRENT`) **until** the player opens the chest and server-side loot generation settles.

---

## Stage 1 — Post-Opening Verified Inventory Snapshot (`Observed` Start State)

After the player opens the chest (or mines/picks up drops), `SnapshotCapture` observes the following verified items (`EvidenceStatus.VERIFIED_CURRENT`):

| Verified Item ID | Qty | Origin in Scenario | Used For |
| :--- | :---: | :--- | :--- |
| `minecraft:iron_ingot` | 16 | Opened loot chest / smelted | Iron sheets, iron block, `metallurgic_infuser` |
| `minecraft:copper_ingot` | 8 | Opened loot chest / smelted | `create:mixing/brass_ingot` & `mekanism:alloy_infused` |
| `create:zinc_ingot` | 2 | Smelted `create:raw_zinc` | `create:mixing/brass_ingot` |
| `mekanism:raw_osmium` | 4 | Loot drop / mined ore | Smelt -> `mekanism:ingot_osmium` |
| `minecraft:redstone` | 8 | Opened loot chest | Infuser craft + `chemical_conversion` + `energy_conversion` |
| `minecraft:andesite` | 4 | World stone | `create:andesite_alloy` |
| `minecraft:cobblestone` | 16 | World stone | `minecraft:furnace` |
| `minecraft:oak_planks` | 16 | World wood | `cogwheel`, `large_cogwheel`, `hand_crank` / `water_wheel` |
| `minecraft:stripped_oak_log` | 2 | Stripped log in inventory | `create:andesite_casing` |
| `minecraft:netherrack` | 1 | Opened loot / Nether portal ruin | `create:empty_blaze_burner` |
| `minecraft:coal` | 8 | Loot / fuel | Furnace smelting + `create:blaze_burner` fuel (`FuelType.NORMAL`) |

---

## Stage 2 — Walkthrough A: Create Brass Ingot (`create:mixing/brass_ingot`)

### 2.1 Step-by-Step Recipe & Action Chain

| Step | Recipe / Action ID | Recipe Type & Baseline `30363f3` Status | Path A Status | Verified Inputs -> Outputs |
| :---: | :--- | :--- | :---: | :--- |
| **A1** | `create:crafting/materials/andesite_alloy` | `minecraft:crafting_shaped` (**`SUPPORTED`**) | `SUPPORTED` | `2 minecraft:andesite` + `2 #c:nuggets/iron` (from `iron_ingot`) -> `1 create:andesite_alloy` |
| **A2** | `create:item_application/andesite_casing_from_log` | `create:item_application` (**`UNSUPPORTED`** — `isSpecial()`) | `PARTIAL` | `#c:stripped_logs` + `create:andesite_alloy` -> `1 create:andesite_casing` |
| **A3** | `create:crafting/kinetics/shaft`, `cogwheel`, `large_cogwheel`, `hand_crank` / `water_wheel` | `minecraft:crafting_shaped` / `shapeless` (**`SUPPORTED`**) | `SUPPORTED` | `andesite_alloy` + `oak_planks` -> kinetic shaft, cogwheels, crank / water wheel |
| **A4** | `create:crafting/kinetics/mechanical_press` | `minecraft:crafting_shaped` (**`SUPPORTED`** once A2 casing resolved) | `SUPPORTED` | `1 shaft` + `1 andesite_casing` + `1 #c:storage_blocks/iron` (`9 iron_ingot`) -> `create:mechanical_press` |
| **A5** | `create:pressing/iron_ingot` | `create:pressing` (**`UNSUPPORTED`** — `isSpecial()`) | `PARTIAL` | `1 #c:ingots/iron` under powered Press (`8.0` SU/RPM) -> `1 create:iron_sheet` (repeat `9x` for `empty_blaze_burner` + `whisk`) |
| **A6** | `create:crafting/kinetics/empty_blaze_burner` | `minecraft:crafting_shaped` (**`SUPPORTED`** once A5 sheets resolved) | `SUPPORTED` | `4 #c:plates/iron` + `1 #c:netherracks` -> `create:empty_blaze_burner` |
| **A7** | **World Capture Action** (`BlazeBurnerBlockItem.interactLivingEntity`) | **Non-recipe world entity/block interaction** | **Precondition Gate** | Use `create:empty_blaze_burner` on an entity in `AllEntityTags.BLAZE_BURNER_CAPTURABLE` (or Blaze Spawner) -> `create:blaze_burner` |
| **A8** | `create:crafting/kinetics/basin`, `whisk`, `mechanical_mixer` | `minecraft:crafting_shaped` (**`SUPPORTED`** once A1, A2, A5 resolved) | `SUPPORTED` | `5 andesite_alloy -> basin`; `2 andesite_alloy + 5 #c:plates/iron -> whisk`; `1 cogwheel + 1 andesite_casing + 1 whisk -> mechanical_mixer` |
| **A9** | **`create:mixing/brass_ingot`** *(Frozen Sample)* | `create:mixing` (**`UNSUPPORTED`** — `isSpecial()`) | `PARTIAL` | `1 #c:ingots/copper` + `1 #c:ingots/zinc` + **`HeatCondition.HEATED`** -> `2 create:brass_ingot` |

> **Why Baseline `30363f3` Stalls at A2, A5, and A9**: Without Path A fixing `ProcessingRecipe.isSpecial()` + extracting `ProcessingRecipeParams` via `Recipe.CODEC`, Aria cannot plan `andesite_casing` (A2), `iron_sheet` (A5), or `brass_ingot` (A9).

### 2.2 Runtime & World Preconditions Still `UNKNOWN` From Create Recipes Alone

Before Aria advises *"place items in the basin and mix brass"*, these in-world checks remain **`UNKNOWN`** unless verified by world inspection:

1. **Chunk & Placement State**: Target blocks are in loaded chunks (`level.isLoaded(pos)`).
2. **Exact 4-Block Vertical Topology (`y-1` .. `y+2`)**:
   - `y - 1`: `create:blaze_burner` (`BasinBlockEntity.getHeatLevel()` checks `getBlockPos().below(1)`).
   - `y`: `create:basin`.
   - `y + 1`: **empty air/clearance** (`MechanicalMixerBlock.canSurvive()` explicitly returns `false` if `BasinBlock.isBasin(level, pos.below())`!).
   - `y + 2`: `create:mechanical_mixer` (`BasinOperatingBlockEntity.getBasin()` checks `worldPosition.below(2)` -> `(y+2)-2 = y`).
3. **Blaze Burner Live Fuel (`BlazeBurnerBlockEntity`)**:
   - `BlazeBurnerBlock.HEAT_LEVEL` must be `KINDLED` (`SEETHING` also satisfies `HEATED`, `SMOULDERING`/`NONE` fail).
   - `remainingBurnTime > 0` ticks fed with `FuelType.NORMAL` (e.g. `minecraft:coal`); a cold `create:blaze_burner` placed from inventory starts unlit (`SMOULDERING`).
4. **Minimum Kinetic Speed (`30.0F` RPM) & Stress Capacity (`KineticNetwork`)**:
   - `MechanicalMixerBlock.getMinimumRequiredSpeedLevel()` returns `IRotate$SpeedLevel.MEDIUM`, which reads `CKinetics.mediumSpeed` = **`30.0F` RPM** (`create-1.21.1-6.0.10.jar`).
   - **Water Wheel trap**: `WaterWheelBlockEntity.getGeneratedSpeed()` is only **`8.0F` RPM** (`CStress` capacity `32.0` -> `256 SU`). Connecting a single Water Wheel directly to the Mixer spins at `8 RPM < 30 RPM` and **will NOT mix**, requiring at least a `4x` cogwheel speed-up (`Large Cogwheel -> Cogwheel` x2 = `32 RPM`, Mixer impact `4.0 * 32 = 128 SU <= 256 SU`!).
   - **Hand Crank alternative**: `HandCrankBlockEntity` runs at **`32` RPM** (`CStress` capacity `8.0` -> `256 SU`, Mixer impact `128 SU <= 256 SU`), draining hunger (`crankHungerMultiplier = 0.01`) only while `inUse > 0` (`10` ticks per click/hold).
   - **Network overstress**: `KineticNetwork` stress capacity must exceed sum of active consumers (`mechanical_press` impact = `8.0`, `mechanical_mixer` = `4.0` per RPM).

---

## Stage 3 — Walkthrough B: Mekanism Infused Alloy (`mekanism:metallurgic_infusing/alloy/infused`)

### 3.1 Step-by-Step Recipe Chain (Within 22-Mod Baseline Without `MekanismGenerators`)

> **Pack Constraint Observed**: `.gametest_mods/` contains `Mekanism-1.21.1-10.7.19.85.jar` only (**no `MekanismGenerators`**). Thus a self-contained early setup powers `mekanism:metallurgic_infuser` via its built-in `ENERGY` slot (`EnergyInventorySlot.fillOrConvert`) using `mekanism:energy_conversion` items rather than assuming a Heat Generator exists.

| Step | Recipe ID | Recipe Type & Baseline `30363f3` Status | Path A Status | Verified Inputs -> Outputs |
| :---: | :--- | :--- | :---: | :--- |
| **M1** | `minecraft:furnace` | `minecraft:crafting_shaped` (**`SUPPORTED`**) | `SUPPORTED` | `8 minecraft:cobblestone` -> `minecraft:furnace` |
| **M2** | `mekanism:processing/osmium/ingot/from_raw_smelting` | `minecraft:smelting` (**`SUPPORTED`**) | `SUPPORTED` | `1 mekanism:raw_osmium` + fuel (`coal`) -> `1 mekanism:ingot_osmium` |
| **M3** | `mekanism:metallurgic_infuser` | `minecraft:crafting_shaped` (**`SUPPORTED`**) | `SUPPORTED` | `4 #c:ingots/iron` + `2 minecraft:furnace` + `2 #c:dusts/redstone` + `1 #c:ingots/osmium` -> `1 mekanism:metallurgic_infuser` |
| **M4** | `mekanism:chemical_conversion/redstone/from_dust` | `mekanism:chemical_conversion` (**`UNSUPPORTED`** — `isSpecial()`, empty `getResultItem()`) | `PARTIAL` | `1 #c:dusts/redstone` in `EXTRA` slot (`infusionSlot`) -> `10 mB mekanism:redstone` chemical |
| **M5** | `mekanism:energy_conversion/redstone` | `mekanism:energy_conversion` (**`UNSUPPORTED`** — `isSpecial()`, empty `getResultItem()`) | `PARTIAL` | `1 #c:dusts/redstone` in `POWER` slot (`energySlot`) -> `10,000 J` (`= 4,000 FE` at `forgeConversionRate = 2.5`) |
| **M6** | **`mekanism:metallurgic_infusing/alloy/infused`** *(Frozen Sample)* | `mekanism:metallurgic_infusing` (**`UNSUPPORTED`** — `isSpecial()`, empty `getIngredients()`) | `PARTIAL` | `1 #c:ingots/copper` (`INPUT`) + `10 mB #mekanism:redstone` (`per_tick_usage: false`) + `200` ticks @ `50 J/t` (= `10,000 J`) -> `1 mekanism:alloy_infused` |

*(Bootstrap note: `mekanism:enriching/enriched/redstone` converts `1 redstone -> 1 enriched_redstone` worth `80 mB` (`8x` efficiency), but crafting `mekanism:enrichment_chamber` itself requires `4 alloys/basic` (`mekanism:alloy_infused`) + `2 basic_control_circuit` + `steel_casing`, so step M4/M6 must run first!)*

### 3.2 Runtime & World Preconditions Still `UNKNOWN` From Mekanism Recipes Alone

1. **Energy Budget (`UsageConfig` + `MekanismUtils` Upgrade Math)**:
   - Base cost is NOT in `alloy/infused.json`: `TileEntityMetallurgicInfuser` runs `200` ticks at `UsageConfig.metallurgicInfuser = 50 J/t` (`= 20 FE/t`), consuming **`10,000 J` (`4,000 FE`)** per ingot — matching `1` redstone dust via M5 (`10,000 J`).
   - If `Upgrade.SPEED` or `Upgrade.ENERGY` are installed in the tile entity, duration becomes `200 * 10^(-frac(SPEED))` ticks and draw becomes `ceil(50 * 10^(2*frac(SPEED) - frac(ENERGY)))` J/t (**`UNKNOWN`** without reading tile upgrades/stored buffer).
2. **Internal Chemical Tank State (`infusionTank`)**:
   - Buffer must hold `>= 10 mB` of `mekanism:redstone` and must **not** hold leftover incompatible chemical (e.g. `mekanism:carbon`), which blocks redstone insertion until dumped (`IHasDumpButton`).
3. **Facing & `SideConfig` Routing (`AttachedSideConfig.EXTRA_MACHINE` vs Runtime `TileComponentConfig`)**:
   - Manual GUI insertion works regardless of side config, **but** any hopper/pipe automation depends on facing + `TileComponentConfig`:
     - Default `EXTRA_MACHINE` item preset (`AttachedSideConfig$LightConfigInfo`): `RIGHT = OUTPUT`, `BOTTOM = EXTRA` (redstone), `BACK = ENERGY`, `FRONT/LEFT/TOP = INPUT`, `isEjecting = false`.
     - Default Chemical & Energy configs: `INPUT_ONLY` (all sides accept input).
   - World-time Configurator clicks or carried `MekanismDataComponents.SIDE_CONFIG` can alter any face (`RelativeSide.getDirection(facing)`) -> **`UNKNOWN`** from recipes.
4. **Redstone Control & Security (`RedstoneMode`, `TileComponentSecurity`)**:
   - Machine `RedstoneControl` (`DISABLED` / `HIGH` / `LOW`) and `SecurityMode` (`PUBLIC` / `PRIVATE` / `TRUSTED` owned by `ownerUUID`) can block operation or access in multiplayer (**`UNKNOWN`** from recipes).
