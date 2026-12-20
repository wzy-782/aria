# Wave 4A — Track 3 Handoff: Aria & Lyra 64×64 Slim Skins + `CompanionAppearanceId.LYRA`

- **Branch:** `w4/aria-lyra-skins` (base `ecddfda48addd01aa2eac79b323c0c19e6e1a1be`)
- **Status:** Complete and verified offline. **Reversible, first-pass 64×64 `PLAYER_SLIM` skins pending owner visual review** — this does **not** lock final 3D models or final character appearances.
- **Scope / Rendering Disclaimer:** **Live in-game 3D rendering in a graphical Minecraft client was NOT run.** `aria_lyra_turnaround_preview.png` is an offline CPU software render (nearest-neighbor cutout + perspective-correct 3/4 view). Unit tests, headless GameTests, and offline renders do not prove live graphical client appearance, animation/lighting behavior, or live cloud LLM behavior.

## 1. Summary of Changes

### Client appearance selection
- `mod/src/main/java/com/aria/companion/client/render/CompanionAppearanceId.java`
  - Added `LYRA("lyra", aria:textures/entity/lyra_companion.png)`.
  - Updated `fromToken` to map `"aria"` / `"艾莉娅"` -> `ARIA` and `"lyra"` / `"莉拉"` -> `LYRA` (alongside `"ember"` / `"艾姆柏"` -> `EMBER`); `null`, blank, and unknown tokens (including `"lira"`) still return `null`.
- `mod/src/main/java/com/aria/companion/client/render/CompanionAppearanceResolver.java`
  - Mapped `PlanningCompanionId.LYRA` -> `CompanionAppearanceId.LYRA` (`EMBER` -> `EMBER`, `ARIA`/`null` -> `ARIA`), keeping `@OnlyIn(Dist.CLIENT)` and the existing priority chain (runtime override > `-Daria.client.companionAppearance=aria|ember|lyra` > synced character id > `ARIA` fallback).
  - No edit to `AriaCompanionClientRenderer.java` was needed: it already resolves `textureLocation()` via `CompanionAppearanceResolver` and uses `ariaModel` (`ModelLayers.PLAYER_SLIM`) for non-`EMBER` appearances.

### First-pass 64×64 `PLAYER_SLIM` skins & reproducible generator
- `mod/src/main/resources/assets/aria/textures/entity/aria_companion.png` (replaced)
  - 64×64 8-bit RGBA (color type 6), 1,786 bytes, SHA-256 `e3efe11292f370020f009fa4e5eefcc56c799ed6d9e35051470925c61cd5087e`.
  - 2,190 opaque texels (1,568 base + 622 overlay: `hat` 233, `jacket` 187, `right_sleeve` 28, `left_sleeve` 28, `right_pants` 73, `left_pants` 73), 53 colors.
  - Deep chestnut hair (`#6E3E2A` ramp) with asymmetric side-swept bangs, tapered temple locks, and a sleek 2px low ponytail gathered at the nape with a muted tie and floating on the `jacket` back overlay; warm neutral skin, calm 2×2 grey-green eyes with warm parchment sclera, soft brows, and a restrained 2px muted lip shade (no pink blush); deep forest-green long field coat (`#365B4B` ramp) with tailored lapels, oatmeal linen shirt, folded sleeve cuffs, open front and restrained center-back vent on `pants` overlay, and a neat 2×2 tonal stitched mend patch on the lower-right back hem; sleek diagonal walnut crossbody strap (right shoulder to left hip) and left-hip satchel with a plain rectangular brass clasp and peeking parchment map corner (`#E2D3B1`); brown-grey trousers (`#4A3F38`) and shaded tall brown boots (`#593622`) with raised cuff rim.
- `mod/src/main/resources/assets/aria/textures/entity/lyra_companion.png` (new)
  - 64×64 8-bit RGBA (color type 6), 1,816 bytes, SHA-256 `ac708fd94f753aff6112cc934d5ae2f09db1f30338db6f5ea7126bd4b34c5be5`.
  - 2,413 opaque texels (1,568 base + 845 overlay: `hat` 275, `jacket` 216, `right_sleeve` 72, `left_sleeve` 72, `right_pants` 105, `left_pants` 105), 42 colors.
  - Luminous cool silver-grey long straight hair (`#B8BCC9` ramp, no wizard hat) with vertical strand ribbons, soft crown sheen, airy curtain bangs, graceful face-framing front locks continuing onto the front shawl, and a wide layered curtain flowing over the upper/mid-back shawl; fair cool-warm skin, expressive 2×2 pale grey-violet eyes, gentle relaxed brows (softer inner pixel, youthful ~25–26 feel), and a delicate 2px muted lip shade; muted ivory vintage collar (`#DCD7CC`) and cuffs, small antique pewter round clasp/buttons (`#8C8982` ramp), deep blue-grey shawl (`#383E54` ramp) draped with a curved upper-sleeve edge and clean back V-hem, dusty slate-blue long box-pleated skirt (`#688099` ramp) to the ankles with a lit center pleat (avoiding a trouser-seam look and matching across the center `pants` overlap), simple dark leather shoes (`#453835`), and a clean back with no backpack.
- `reports/w4-aria-lyra-skins/generate_skins.py` (new)
  - Python 3 stdlib-only (`struct`, `zlib`, `math`, `subprocess`, `pathlib`, `argparse`, `sys`) deterministic generator and preview renderer. Reads the pre-Wave-4 `aria_companion.png` via `git show ecddfda48addd01aa2eac79b323c0c19e6e1a1be:...` (overridable with `--before-ref`, falling back to `HEAD`).
- `reports/w4-aria-lyra-skins/aria_lyra_turnaround_preview.png` (new)
  - 1760×1260 RGBA preview sheet, SHA-256 `25351e44aa504de1eeb0486a2d09451a0ca1ba229fb3b6aed6f2641dc4b43a4f`.
  - Includes Before (old Aria front/back, 10×), New Aria and New Lyra (front/right/back/left at 10× with expanded overlays, 3/4 front & 3/4 back, base-only front/back, left side without arm), 14× face close-ups, 1:1 and 2× distant-readability thumbnails on 6 swatches (neutral, daylight sky/grass, grass, oak, stone, deepslate), and 3× 64×64 flat UV sheets on a transparency checkerboard.

### Tests
- `mod/src/test/java/com/aria/companion/client/render/EmberCompanionRendererTest.java`
  - Minimal update adding `LYRA` id/texture, `fromToken` checks (`"艾莉娅"`, `"lyra"`, `" Lyra "`, `"莉拉"`), `resolve(LYRA, ...) == LYRA`, and removing `"lyra"` from the `ARIA` fallback list. All Ember and `VISUAL_ARMOR_SUPPRESSED` assertions remain intact.
- `mod/src/test/java/com/aria/companion/client/render/Wave4AriaLyraSkinsTest.java` (new, 4 tests)
  - Cross-checks all 12 `PLAYER_SLIM` UV boxes (offsets, dimensions, `dx=3` arms, `mirror=false`) directly against `AriaHumanoidCompanionModel.createSlimBodyLayer()`.
  - Checks raw PNG IHDR (64×64, bit depth 8, color type 6), binary alpha (`0`/`255`), 100% opaque base (1,568 texels), 100% transparent unused/padding (960 texels, explicitly including the leftover classic 4px-arm columns `u+10..u+11` top/bottom and `u+14..u+15` side strips on all 4 slim arm/sleeve boxes), zero `#000000` / `#FFFFFF`, and non-empty outer overlays (all 6 parts).
  - Checks `aria_companion.png` ≠ `lyra_companion.png` and BT.709 luminance/hue separation (overall, hair back, coat vs. skirt).
  - Checks `CompanionAppearanceId.values()` (`ARIA`, `EMBER`, `LYRA`), classpath texture existence for all 3, `fromToken` edge cases, and full `CompanionAppearanceResolver` priority rules including static override / system property lifecycle.

## 2. UV Verification & Color Separation

Verified against Minecraft 1.21.1 / NeoForge 21.1.268 `PlayerModel.createMesh`, `HumanoidModel.createMesh`, and `LayerDefinitions` (`PLAYER_SLIM`) via `javap`, plus `ModelPart.Cube` and `ModelPart.Polygon` vertex-to-UV winding:
- All 12 rendered `PLAYER_SLIM` boxes are unmirrored (`ear` and `cloak` are not rendered by `AriaCompanionClientRenderer` and remain transparent).
- `bottom` (`Direction.UP`) swaps `v0`/`v1` (`f11` -> `f10`), so texture row 0 is back (`+Z`, nape/heel) and the last row is front (`-Z`, chin/toe).
- `ModelPart.Cube` packs `dx=3` slim-arm faces contiguously (`4+3+4+3=14` side width, `3+3=6` top/bottom width), so the unused classic 4px-arm columns sit at `u+10..u+11` (top/bottom) and `u+14..u+15` (side band) — all kept at alpha `0`.

| Metric (BT.709 luma / HSV hue) | Aria | Lyra | Delta |
|---|---|---|---|
| All opaque pixels | luma 80.9, RGB (90.8, 79.9, 62.7), hue 36.4° | luma 125.4, RGB (119.1, 125.8, 140.6), hue 220.9° | +44.5 luma |
| Hair (`head` back) | luma 58.5, hue 16.8° | luma 177.6, hue 223.3° | +119.1 luma, 153.5° hue |
| Primary garment (`body` back / `right_leg` front) | coat luma 74.4, hue 153.5° | skirt luma 111.9, hue 210.7° | 57.2° hue |

## 3. Visual Self-Review Iterations

Three rendered passes of `aria_lyra_turnaround_preview.png` were visually inspected:
1. **Pass 1:** Initial full skin build and preview sheet. Identified heavy outer-brow overlap on Aria (`hat (6,3)`), ponytail/strap blending on Aria's back, slightly boxy 1px shoulder-cap sleeve overlays, duplicate side map pixel, slightly furrowed inner-dark brow on Lyra, off-center skirt crease resembling a trouser seam, and missing `_`/`=` glyphs in the preview bitmap font.
2. **Pass 2:** Opened both characters' bangs and tapered Aria's temple locks; floated Aria's sleek 2px ponytail and crisp 1px diagonal strap on `jacket` over a complete base coat back; removed Aria's `y=0` sleeve shoulder-cap overlay and unified the satchel map peek at `body y=9`; flipped Lyra's brow gradient (softer inner pixel), refined silky vertical hair ribbons and 2px side cheek curve, curved the upper-sleeve shawl hem, cleaned up the back shawl V-hem, replaced the skirt with a symmetrical 3-pleat lit-center box-pleat, and added `_`/`=` to the preview font.
3. **Pass 3:** Removed a single lapel button adjacent to Aria's front diagonal strap for a cleaner line, tightened value contrast on Aria's 2×2 lower-right back mend patch so it reads as one cohesive stitched patch, and softened Lyra's upper skirt pleat creases (`D2` -> `D1` -> `D0` toward the hem) for more natural drapery.

## 4. Verification Results

- **Gradle build & JUnit** (`./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --rerun-tasks --max-workers=4`, JDK 21.0.13.1):
  - `BUILD SUCCESSFUL` (14 actionable tasks executed).
  - **106 suites, 1,154 tests, 1,151 passed, 0 failures, 0 errors, 3 skipped** (env-gated: `ExternalKnowledgeLiveSmokeTest`, `DPlanningLiveModelEvalExportTest`, `W3ContinuityAcceptanceTest`).
  - `Wave4AriaLyraSkinsTest`: 4/4; `EmberCompanionRendererTest`: 9/9; `ClientRenderDistIsolationTest`: 4/4.
- **Cold-world GameTest** (`rm -rf run-gametest/world run-gametest/config/aria-preferences.json` then `./gradlew runGameTestServer --offline --no-daemon --no-build-cache --max-workers=4`):
  - `BUILD SUCCESSFUL` (22 loaded mods, including 15 fixture JARs in `mod/.gametest_mods/`).
  - **69/69 required GameTests passed** in 19.18 s.
- **Built JAR audit** (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`, 2,353,051 bytes, SHA-256 `dbe3446e4e3f266c09ee6f3c1e22c6bd6e330b52ff864e10fdeba4eadfd7e342`):
  - 621 files total: **613 `.class` files** (all Java 21 major version `65`; 563 common-side classes, **0 common-side client leaks**).
  - **8 non-class resources**: `META-INF/MANIFEST.MF`, `META-INF/neoforge.mods.toml`, `assets/aria/lang/en_us.json`, `assets/aria/lang/zh_cn.json`, `assets/aria/sounds.json`, `assets/aria/textures/entity/aria_companion.png`, `assets/aria/textures/entity/ember_field.png`, `assets/aria/textures/entity/lyra_companion.png`.
  - 0 unexpected entries (no `.py`, preview PNG, or `HANDOFF.md`).
- **Auto-generated files restored:** `reports/a-planning/run/manifest.json` and `reports/gametest/*` (`gametest_report.json`, `j3_2_t1_gametest_metrics.json`, `j3_2_t1_per_recipe_after.json`, `j3_gametest_metrics.json`, `summary.md`).

## 5. Caveats & Minor Follow-Ups (Outside This Track's Allowed Files)

- **Owner visual review & live client check:** Review `aria_lyra_turnaround_preview.png` and inspect both skins in a live Minecraft 1.21.1 client under daylight/torchlight, walking, crouching, and head-turn poses (especially the vanilla `0.5px` `jacket`/`pants` overlap at `y=11.75..12.25`, `right_pants`/`left_pants` center overlap, and Lyra's skirt split while walking on the standard `PLAYER_SLIM` rig).
- **Mouth subtlety:** Both skins use a very subtle 2px muted skin-tone lip hint at `y=7` (matching Ember's subtle `y=7` chin shading, no cartoon grin or pink blush); if the owner prefers strictly flat skin at `y=7`, adjust `SM` in `generate_skins.py`.
- **Untouched renderer files:** `AriaCompanionClientRenderer.scale` currently applies `EMBER_RENDER_SCALE` (`0.9375F`) only to `EMBER`, so Aria and Lyra continue rendering at `1.0F`. Javadocs in `AriaCompanionClientRenderer.java` and `AriaHumanoidCompanionModel.java` still refer to the prior "Lyra fallback" / single Aria texture; both files were left untouched per track boundaries.
