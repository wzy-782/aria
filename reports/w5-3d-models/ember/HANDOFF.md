# Ember v2 — Wave 6 model handoff

## 1. Scope & Reference

- **Authoritative reference:** `narrative/art/Aria-Trio.png` figure `B` (Ember), confirmed by the owner on 2026-12-20 (keep the existing illustration's design and raise 3D model fidelity; do not apply the alternate Section 4 recolor/outfit text).
- **Wave 6 (2026-12-21):** Rebuilt the copper bob around an off-centre part, jaw-length locks and one swept side. Adjusted the goggle cups and strap, raised one brow, opened the eyes and painted a crooked smile, warm cheeks and freckles. The bridge stays unmarked. Reshaped the neckerchief, shoulders, waist, rolled sleeves, elbow joints and trouser legs. Recessed the pouch to clear the thigh.
- **Review:** Compared the [face](renders/ember_face_closeup.png) and [full figure](renders/ember_vs_reference.png) to B, inspected [clay](renders/ember_untextured_clay.png) and [textured hair](renders/ember_hair_closeup.png), then refined the fringe, jaw and elbow bend. A second lip shade keeps the smile connected in the [6-block sample](renders/ember_distance_2_6_12.png). Fine details still alias at distance.
- **Integration:** The mod mesh and texture are synced. The lead regenerated the [Java comparison](renders/ember_java_parity.png) and [trio lineup](../renders/trio_vs_reference.png) for [Wave 6](../../../docs/wave6.md). No live client or Blockbench GUI check.
- **Canon & compatibility:** Aria's canon age (`27`), `narrative/correspondence/*`, `CompanionPersonaPrompt.java`, `CompanionMood` wire protocol, entity hitbox (`0.6 × 1.8` blocks, `eyeHeight = 1.62F`), and `VISUAL_ARMOR_SUPPRESSED = true` are untouched.
- **Reversible legacy fallback:** `EmberCompanionModel`, `AriaHumanoidCompanionModel`, `ember_field.png`, `aria_companion.png`, `lyra_companion.png`, `reports/e-art/`, and `reports/w4-aria-lyra-skins/` remain intact. `CompanionAppearanceId.textureLocation()` continues to return legacy textures. Switch back to legacy models with `-Daria.client.legacyModels=true` (or `CompanionAppearanceResolver.setLegacyModelsOverride(Boolean.TRUE)`). If `ember_v2.json` fails to load, `AriaCompanionClientRenderer` logs a warning and falls back to `EmberCompanionModel`.
- **No external dependencies:** Pure-Java `HumanoidModel` subclass (`RiggedCompanionModel` + `RiggedCompanionMesh` + `CompanionExpression`), single `RenderType.entityCutoutNoCull` draw pass, using existing Gson, JOML, and `VertexConsumer`. No GeckoLib dependency.

## 2. Deliverables & Asset Hashes

| Artifact | Path | Size (bytes) | SHA-256 |
|---|---|---:|---|
| Editable Blockbench source (4.10, `free`, `box_uv: false`, embedded PNG) | `reports/w5-3d-models/ember/model/ember_v2.bbmodel` | 266,470 | `0fb8f4afbb6457b03ff4e1546ac99e6aef62bee34fac26d1e3f6069069627e35` |
| Runtime JSON mesh (byte-identical to `mod/src/main/resources/assets/aria/entity_models/ember_v2.json`) | `reports/w5-3d-models/ember/model/ember_v2.json` | 100,512 | `9dbe7589e0eaf5fb88d38cb737bedb9c65961a3764b09bdef2d62ccdfea2979c` |
| Original 512×512 RGBA atlas (byte-identical to `mod/src/main/resources/assets/aria/textures/entity/ember_v2.png`) | `reports/w5-3d-models/ember/textures/ember_v2.png` | 23,321 | `1078ad2ee382ad196eb61418149d5922c00bbffd181de97666e7a2297b680412` |

- **Validation report:** `reports/w5-3d-models/ember/validation_report.json` (`passed: true`, `errors: []`, `warnings: []`).
- **Stage 1 analysis:** `reports/w5-3d-models/STAGE1_DESIGN_ANALYSIS.md`.
- **Reusable offline pipeline:** `reports/w5-3d-models/tools/` (`rasterizer.cpp`, `png_io.py`, `model_core.py`, `scene_render.py`, `validate_model.py`) and `reports/w5-3d-models/ember/` (`ember_geometry.py`, `ember_textures.py`, `ember_poses.py`, `ember_render_suite.py`, `build_ember.py`).
- **Offline renders (`reports/w5-3d-models/ember/renders/`, all generated from `ember_v2.bbmodel` or Java `VertexConsumer` output; NOT live in-game screenshots):**
  - Individual views: `ember_ortho_front.png`, `ember_ortho_rear.png`, `ember_ortho_left.png`, `ember_ortho_right.png`, `ember_3q_front.png`, `ember_3q_rear.png`.
  - Sheets: `ember_vs_reference.png`, `ember_turnaround_sheet.png`, `ember_face_closeup.png`, `ember_hair_closeup.png`, `ember_untextured_clay.png`, `ember_expressions_sheet.png`, `ember_poses_sheet.png`, `ember_modular_options.png`, `ember_distance_2_6_12.png` (FOV 70, no SSAA, nearest-neighbor, 540p 1:1 + 3×/4× zoom).
  - Blockout: `ember_stage2_blockout_sheet.png`; Java check: `ember_java_parity.png`.

### Rebuild (offline)

Run from the repo root with `ARIA_W5_RASTER_BIN` pointing at a current local build of `reports/w5-3d-models/tools/rasterizer.cpp` (C++17, zlib) and `TMPDIR` set to a local scratch directory.

```bash
export OPENBLAS_NUM_THREADS=1
python3 -B reports/w5-3d-models/ember/build_ember.py --stage full --sync-mod --ssaa 3
```

## 3. Geometry, UV & Validation Stats

From `validation_report.json`:

| Metric | Value | Target / Note |
|---|---|---|
| Elements | 356 (354 solid cuboids + 2 overlay planes) | 300–600 |
| Bones | 46 | ~30–60 |
| Total quads / triangles | 2,126 / 4,252 | 3,600–7,200 tris |
| Visible rest quads / triangles | 1,994 / 3,988 | Default modular visibility |
| Texture atlas | 512×512 RGBA (binary alpha, nearest-neighbor) | 2,145 islands, `pad=1`, `max_y=292` |
| UV utilization | 87,307 texels (33.30% used, 55.35% padded) | 0 UV overlaps |
| Median texel density | 64.0 px/block | 48–64 px/block |
| Effective face resolution | 48×48 px | >= 32×32 px |
| Minimum solid dimension | 0.25 u (`sub_025_count = 0`) | >= 0.25 u |
| Inverted quads / coplanar overlaps / detached parts | 0 / 0 / 0 | `eps = 0.012` coplanar check |
| Expression entries | 11 (10 expressions + `blink_half`) | Same atlas, UV-shifted + 3D brow bones |
| Bounds (model units) | `[-5.330, 0.0, -3.891]` to `[5.990, 31.276, 4.357]` | Grounded at `Y = 0.0` |
| Scaled height (`0.9375F`) | 1.833 blocks (incl. goggles/crown tufts) | Hitbox unchanged (`0.6 × 1.8`) |

- **Eye opening:** At local eye column 8, excluding the upper lash, `gentle_smile` went from 0.860 u to 1.088 / 1.187 u (character right / left). `happy` went from 0.764 u to the same heights. Outer lash extension at column 1 fell from 0.478 to 0.297 u. These are sprite heights scaled to the mesh, not measurements of the concept art.
- **Pose audit:** No configured pair exceeded the 0.05 u clipping threshold in any of the 16 presets, including thigh vs pouch. Additional box checks found hair clear of arms, chest and scarf. Both grips stayed inside the finger blocks; minimum elbow and wrist joint overlap was 0.12 and 0.10 u respectively. These are sampled poses, not continuous animation tests.
- **Compatibility:** Compared with `a277aa0`: all 46 bone definitions (excluding cubes), grip anchors, expression names and default expression match. Repainting the atlas reproduced the pixels. The embedded PNG and both mod resources matched the exported files byte for byte.

## 4. Modular Bones & Expressions

| Bone | Default | Setter / Behavior |
|---|---|---|
| `left_strap_star_clasp` | ON | `RiggedCompanionModel.setUseStarClasp(true)` (matches `Aria-Trio.png`) |
| `left_strap_plain_buckle` | OFF | Shown when `setUseStarClasp(false)` |
| `rear_pack` | OFF | `setRearPackVisible(boolean)` (worn manual with 3 colored bookmark tabs + canvas tool roll) |
| `goggles` | ON | `setGogglesVisible(boolean)` |
| `belt_caliper` | ON | Rear-left belt brass measuring tool |
| `prop_manual` | OFF | Auto-shown only during quiet `STAY` `reading_book` (8 s window per 45 s cycle, empty hands only, outside dialogue/combat) |

- Held props from `Aria-Trio.png` (Ember's lantern) are not baked into the hands so `ItemInHandLayer` renders equipped items via `translateToHand` (which cancels vanilla's fixed `Rx(-90°) * Ry(180°) * ((isLeft ? -1 : 1)/16, 2/16, -10/16)` offset at `right_grip` / `left_grip`).
- All 10 expressions (`neutral`, `gentle_smile`, `happy`, `curious`, `concerned`, `surprised`, `sad`, `annoyed`, `serious`, `eyes_closed`) plus 3-stage blinking (`BLINK_OPEN`, `BLINK_HALF`, `BLINK_CLOSED`) are resolved purely client-side in `CompanionExpression` with zero LLM calls. Calm idle maps to `neutral`; calm dialogue focus (and mesh `default_expression`) maps to `gentle_smile`; `MOOD_HAPPY` maps to `happy`.

## 5. Historical Wave 5 results (2026-12-20, previous mesh only)

- **Java `VertexConsumer` vs `.bbmodel` parity (`ember_java_parity.png`):** Dumped all 2,234 visible rest-pose quads (`right_upper_arm rz=21°`, `left_upper_arm rz=-12°`, `gentle_smile`) from `RiggedCompanionModel.renderToBuffer` and rendered at `380×640`, 3× SSAA, `MODE_MC_EXACT`:
  - 3/4 front: `20 / 243,200` differing pixels (`0.0082%`, `>4`: `0.0037%`), `mean = 0.000371`, `max = 22`.
  - 3/4 rear: `13 / 243,200` differing pixels (`0.0053%`, `>4`: `0.0021%`), `mean = 0.000197`, `max = 18`.
  - Differences are limited to single-subpixel float32/UV-inset rounding; zero mirrored, inverted, or UV-shifted faces.
- **Measured CPU microbenchmark (`RiggedCompanionModelTest`, `VertexConsumer` submission only — NOT GPU FPS):**
  - Run 2 (clean): `v2 = 49.12 us/frame (alloc = 0 B/frame)` vs `legacy = 10.57 us/frame (alloc = 5,056 B/frame)`.
  - Run 1: `v2 = 49.61 us/frame (alloc = 0 B/frame)` vs `legacy = 10.84 us/frame (alloc = 5,056 B/frame)`.
- **Offline Gradle build & JUnit 5** (JDK `21.0.13.1+2-LTS`, 15/15 fixture JARs, `--rerun-tasks --offline --no-build-cache --no-daemon --max-workers=5`, all 7 opt-in/API-key env vars unset):
  - Run 2: **124 suites, 1,245 tests — 1,242 passed, 3 opt-in skipped, 0 failures, 0 errors**, **0 compiler warnings** (`RiggedCompanionModelTest`: 9/9 passed).
  - Run 1 (with `ARIA_DUMP_JAVA_QUADS` set): 1,241 passed, 3 skipped, 1 failed — `Wave3BPresenceAndBridgeTest.midTurnCharacterSwitchSuppressesReplyBubbleMoodGestureAndKeepsConnectionState` (line 470). Root cause is a pre-existing, unrelated test-only race: `AriaBridgeService.java:1381` triggers `onReplyReceived` (counting down `replyLatch`) before line 1385 fires `onOverheadBubble` for turn 1, allowing `ui.clearEvents()` at line 450 to interleave between them. Left untouched to keep this change scoped to rendering.
- **Cold-world `runGameTestServer`** (cleared `run-gametest/world` and `run-gametest/config/aria-preferences.json`): **84/84 passed** in `22.47 s` (`g02` East `{2, 1}`, `turnBlockP95=1.257ms`, `tickMovingP95=0.0176ms`, `breakP95=0.0129ms`, `containerOpenP95=0.1117ms`, `passiveHits=0`, `positiveControlHits=1`, `bodyBytes=18039`). Only the expected vanilla first-boot missing `server.properties` error, two NeoForge `VanillaPackResourcesBuilder` `union:` warnings, and the intentional `ar.me.shared` warning from `wave4b_int_02` appeared.
- **JAR audit (`aria-neoforge-1.21.1-0.1.0.jar`):** `2,619,542` bytes (SHA-256 `95cf0900d3e492167117071f350fb41a99e08dbe9d1768ea99607323fc583496`), `708` entries, `670` classes (all 7 new classes including nested types carry `@OnlyIn(Dist.CLIENT)`; no new synthetic `$1` classes), bytecode major `65`, `10` non-class resources (prior 8 + `ember_v2.json` compressed `30,543` B + `ember_v2.png` compressed `22,453` B), `0` client-to-common leaks, `0` unexpected entries.

## 6. Unverified Live-Client Checks & Known Watch-Items

This environment has no `DISPLAY`, GPU, `Xvfb`, Blender, Blockbench, or `ffmpeg`. Unit tests, headless GameTests, and offline renders do **not** prove live client rendering works. Pending live verification on a graphical machine:

1. Live Minecraft 1.21.1 / NeoForge 21.1.268 screenshots at 2, 6, and 12 blocks (daylight, night/torchlight, and with/without shaders) and live GPU FPS comparison against `-Daria.client.legacyModels=true`.
2. Packaged-JAR `ResourceManager` mesh loading check at client startup and `F3+T` reload (updated from `loadClasspath` to `context.getResourceManager().open(...)` in Phase 2; verify no fallback warning in `latest.log`).
3. Live `ItemInHandLayer` grip orientation for swords, tools, lanterns, shields, and blocks across idle, walk, and combat swing.
4. Live `DialogueCameraController` framing and `CompanionEquipmentScreen` 3D preview framing.
5. Live sitting height in boats/minecarts (updated in Phase 2: `AriaEntities` now sets `Player.DEFAULT_VEHICLE_ATTACHMENT` `0.6 b` and `RiggedCompanionModel` keeps `pelvis` at rest Y with `shin = -28°`) and live swimming posture/transition.
6. Live Blockbench 4.10+ Desktop/Web GUI open and edit/save round-trip of `ember_v2.bbmodel`.
7. Check pouch clearance and elbow bends during live animation transitions, especially when equipping or putting away items.
