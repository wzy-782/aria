# Team E — Wave 1 Production Renderer Integration Report (Ember)

- **Branch**: `e-art/ember-in-game-renderer`
- **Base Commit (`origin/main`)**: `8de35b958ad7bbf936426f1842ce06e7b7536b90`
- **Platform**: Pure-Java Minecraft `1.21.1` / NeoForge `21.1.268` (JDK `21.0.13.1+2-LTS`; zero GeckoLib or third-party animation/rendering dependencies; `mod/build.gradle` untouched)
- **Scope Boundary**: Strictly client-only rendering integration (`client/render/*`, `AriaCompanionClientRenderer.java`, `McClientHooks.java`, `ember_field.png`, headless unit tests, and `reports/e-art/`). Zero edits to Team G server/common AI files (`AriaCompanionEntity.java`, `AriaEntities.java`, `AriaCompanionMode.java`, etc.) or root `STATUS.md`.

---

## 1. Production Files Delivered

| Path | Role |
|---|---|
| `mod/src/main/java/com/aria/companion/client/render/CompanionAppearanceId.java` | `@OnlyIn(Dist.CLIENT)` appearance enum (`ARIA` → `aria:textures/entity/aria_companion.png`, `EMBER` → `aria:textures/entity/ember_field.png`) with null-safe token parser. |
| `mod/src/main/java/com/aria/companion/client/render/CompanionAppearanceResolver.java` | `@OnlyIn(Dist.CLIENT)` client-side resolver (no server sync change needed): explicit runtime override (`setActiveAppearance`) → JVM property `-Daria.client.companionAppearance=ember\|aria` → entity custom name matching standalone `"ember"` (case-insensitive) or `"艾姆柏"` → `ARIA` fallback. |
| `mod/src/main/java/com/aria/companion/client/render/AriaModelLayers.java` | `@OnlyIn(Dist.CLIENT)` layer location `aria:ember_companion#main` and `EntityRenderersEvent.RegisterLayerDefinitions` handler. |
| `mod/src/main/java/com/aria/companion/client/render/EmberCompanionModel.java` | `@OnlyIn(Dist.CLIENT)` `HumanoidModel<AriaCompanionEntity>` subclass implementing all **61 integer cubes**, **17 Blockbench bone groups**, **5 rotated sub-parts**, rotated `prop_wrench` (`+56°` X), empty `hat` anchor, `128×128` `LayerDefinition`, anti-clipping `applyPose`/`setupAnim`, `STAY` backpack auto-hide + override, auto hand-prop suppression when holding real items, and slim-arm `±0.5F` `translateToHand`. |
| `mod/src/main/java/com/aria/companion/game/AriaCompanionClientRenderer.java` | Updated to extend `MobRenderer<AriaCompanionEntity, HumanoidModel<AriaCompanionEntity>>`, baking both `PlayerModel(PLAYER_SLIM, true)` (Aria) and `EmberCompanionModel(EMBER_LAYER)` (Ember), attaching **ONLY `ItemInHandLayer`** (visual armor suppression: zero `HumanoidArmorLayer`, `CustomHeadLayer`, or `ElytraLayer`), scaling Ember by `0.9375F`, and preserving overhead speech bubbles & nameplate rendering. |
| `mod/src/main/java/com/aria/companion/game/McClientHooks.java` | Registers `AriaModelLayers::registerLayerDefinitions` alongside `AriaCompanionClientRenderer::registerRenderers` on `modEventBus`. |
| `mod/src/main/resources/assets/aria/textures/entity/ember_field.png` | Verified `128×128` 8-bit RGBA binary cutout atlas (3,041 bytes, SHA-256 `0fd9909b4d5d462266e4deace1c3375a166c5066f46d200abe7e4b01e3b85736`, byte-identical to `reports/e-art/texture/ember_field.png`). |
| `mod/src/test/java/com/aria/companion/client/render/EmberCompanionRendererTest.java` | 9 headless JUnit 5 tests verifying `LayerDefinition` baking, 22-part hierarchy, exact 61-cube/UV/inflate parity with `reports/e-art/model/ember.bbmodel`, `128×128` classpath PNG cutout/SHA-256, pose clamps/NaN safety/visibility toggles, slim `translateToHand`, appearance resolution, and visual armor suppression. |
| `mod/src/test/java/com/aria/companion/client/render/ClientRenderDistIsolationTest.java` | 4 headless JUnit 5 tests auditing `@OnlyIn(Dist.CLIENT)` in source & compiled bytecode plus scanning all common/server `.java` and `.class` constant pools for zero `net.minecraft.client.*` or `com.aria.companion.client.render.*` leaks. |

---

## 2. Coordinate Conversion, Animation & Visual Armor-Hiding Verification

### 2.1 Verified Blockbench → Mojmap 1.21.1 Conversion
- Linear transform `T(x, y, z) = (-x, 24 - y, z)` (`S = diag(-1, -1, +1)`), matching vanilla `PlayerModel.createMesh(..., slim=true)`.
- Euler `ZYX` (`Rz · Ry · Rx`) conjugation law: `javaXRot = -rad(bbRx)`, `javaYRot = -rad(bbRy)`, `javaZRot = +rad(bbRz)`.
- Verified independently in `EmberCompanionRendererTest` against `reports/e-art/model/ember.bbmodel`:
  - All `61` cubes present (`0` UV OOB, `0` UV overlaps, `3,868/3,868` opaque texels covered, `0` inverted cubes after negative `CubeDeformation`).
  - Rest bounding box verified (`Y_ground = 24.0F` feet, `bp_rod_upper` protruding above shoulder line, `prop_wrench` angled downward `+56°`).

### 2.2 Native Minecraft-Style Animations & Anti-Clipping Clamps
- Head look clamped to `[-45°, +45°]` yaw and `[-25°, +30°]` pitch (verified `0.000u` accessory clip in `reports/e-art/checks/`).
- Walk limb swing clamped to `[-45°, +45°]` legs and `[-40°, +40°]` arms (verified `0.000u` clip against `hip_gear`, `bp_bedroll`, and `bp_side_pouch`).
- Subtle `ageInTicks` breathing & outward arm sway (`±zRot`), dampened in `AriaCompanionMode.STAY`.
- `backpack.visible` automatically switches to `false` in `STAY` mode (overridable via `setBackpackVisibilityOverride(Boolean)`).
- `propWrench.visible = !hasRightHandItem` and `propFieldManual.visible = !hasLeftHandItem`, keeping `ItemInHandLayer` clash-free when Ember carries real tools, weapons, or shields.

### 2.3 Visual Armor Hiding Invariant
- `AriaCompanionClientRenderer` extends `MobRenderer` directly and attaches **only** `ItemInHandLayer`.
- Verified in source and compiled bytecode: zero `HumanoidArmorLayer`, zero `CustomHeadLayer`, zero `ElytraLayer`. Server-side armor attributes and equipment slots on `AriaCompanionEntity` remain 100% untouched.

---

## 3. Automated Headless Verification Results

All commands executed inside isolated clone on branch `e-art/ember-in-game-renderer` with JDK `21.0.13.1+2-LTS`:

| Command | Result | Highlights |
|---|---|---|
| `env -u ARIA_LLM_API_KEY ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon` | **PASS** (`BUILD SUCCESSFUL in 34s`) | JDK 21 verified across all tasks; **41 test classes / 365 tests / 0 failures / 0 errors / 0 skipped** (13 new `client.render` tests + 352 existing tests). |
| `env -u ARIA_LLM_API_KEY ./gradlew runGameTestServer --no-daemon` | **PASS** (`BUILD SUCCESSFUL in 27s`) | **`All 18 required tests passed :)`** on `forgeserverdev` (`Env=SERVER`, 22 mods loaded) — proves zero dedicated-server `RuntimeDistCleaner` or classloading errors. |
| Production JAR audit (`jar tf mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`) | **PASS** (`292` entries, `902,730` bytes) | Contains `assets/aria/textures/entity/ember_field.png` (exact SHA-256 match) and all 4 `com/aria/companion/client/render/*.class` + `AriaCompanionClientRenderer.class` + `McClientHooks.class`; **0** `.bbmodel`/`.obj`/`.mtl`/`.gltf`/`.py`/`reports/`/preview PNG/third-party mod leaks. |

---

## 4. Explicit Headless Limitation & Manual Desktop Minecraft Client Checklist

> **CRITICAL HONESTY BOUNDARY**: Headless JUnit tests, Gradle builds, JAR audits, and headless `runGameTestServer` do **NOT** exercise a live OpenGL client viewport. Actual in-game visual quality, lighting/AO, negative `CubeDeformation` shader rendering, and third-party mod armor/Curios rendering hooks **must** be verified manually on a desktop Minecraft `1.21.1` / NeoForge `21.1.268` client.

### Step-by-Step Desktop Client Visual Inspection Checklist

1. **Launch & Summon Ember**:
   - Start desktop NeoForge `1.21.1` client with JVM argument `-Daria.client.companionAppearance=ember` (or rename the summoned companion to `Ember` / `艾姆柏` with a Name Tag or `/data merge` in a throwaway test world — never use your real survival save!).
   - Summon companion and confirm **Ember** renders (copper-red short hair, 2×2 amber eyes, olive rolled oily cuffs, charcoal work vest, oversized canvas backpack + protruding brass-tipped tool rod) instead of placeholder Aria.
   - Verify scale matches player height (`~1.875` blocks visual height, eyes aligned with `1.62F` eye level) and feet sit flush on ground (`Y=0`, not floating or sunk).
2. **Silhouette & Distance Readability (3 / 16 / 32 Blocks)**:
   - Inspect from **Front / Left Side / Right Side / Back** at **3 blocks** close-up: confirm zero upside-down/mirrored limbs, zero detached straps, zero inside-out faces, and inspect `bp_top_flap` / `bp_tool_tube_r` & side-hair edges (`ISS-11-NOTE`) under vanilla lighting/shadows for any OpenGL Z-fighting shimmer.
   - Back away to **16 blocks** and **32 blocks** (daylight plains and torchlit cave): confirm copper hair + oversized pack + protruding tool rod silhouette remain readable from behind.
3. **Walking & Looking Animation**:
   - Switch to follow mode (`/aria follow` or companion follow command) and walk/sprint: verify contralateral arm/leg swing stays smooth without arms clipping into `bp_side_pouch` or legs clipping into `hip_gear` / `bp_bedroll`.
   - Circle around Ember: verify head tracks player cleanly within `[-45°, +45°]` yaw without clipping collar/straps.
4. **STAY Mode Backpack Toggle & Overhead Speech Bubble**:
   - Issue stay mode (`/aria stay`): confirm the **backpack & shoulder straps cleanly disappear**, revealing the complete charcoal work vest back with zero holes, and idle motion settles calmly.
   - Trigger dialogue/short reply: verify the custom nameplate and overhead `「...」` speech bubble render cleanly above Ember's head without clipping into the crown hair tufts.
   - Return to follow/idle mode and confirm the backpack reappears cleanly.
5. **Visual Armor Hiding & Held Items / Shields**:
   - Equip full vanilla armor (e.g., Iron/Diamond Helmet, Chestplate, Leggings, Boots) and a representative modded armor piece onto the companion: verify **all equipped armor stays visually hidden** while armor defense stats remain active (e.g., damage reduction verified).
   - Give Ember a main-hand tool/sword (confirm baked `prop_wrench` hides automatically and the held item renders cleanly in her 3px slim right hand via `ItemInHandLayer`) and an off-hand shield/torch (confirm baked `prop_field_manual` hides automatically and the off-hand item renders cleanly).
6. **Aria Fallback Check**:
   - Remove `-Daria.client.companionAppearance=ember` and summon default-named `"Aria"`: verify the original `PlayerModel` + `aria_companion.png` renders unchanged with zero regressions.
