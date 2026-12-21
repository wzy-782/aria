# Wave 5 — High-Fidelity 3D Companion Models Handoff (Aria, Ember, Lyra)

> Historical Wave 5 measurements below refer to the original assets. The current sources, atlases, pose sheets and Java comparisons were rebuilt for [Wave 6](../../docs/wave6.md).

## 1. Scope, Reference & Compatibility

- **Authoritative reference:** `narrative/art/Aria-Trio.png` (`1536×1024`; `A` Aria, `B` Ember, `C` Lyra), confirmed by the owner on 2026-12-20 (keep the existing illustration's designs and raise 3D model fidelity; do not apply the alternate Section 4 recolor/outfit text).
- **Status:** All three companions are complete and integrated in pure Java (Phase 1: Ember benchmark, [`ember/HANDOFF.md`](ember/HANDOFF.md); Phase 2: Aria [`aria/HANDOFF.md`](aria/HANDOFF.md), Lyra [`lyra/HANDOFF.md`](lyra/HANDOFF.md), trio lineup, and renderer hardening). See [`STAGE1_DESIGN_ANALYSIS.md`](STAGE1_DESIGN_ANALYSIS.md) for Stage 1 proportions and reference analysis.
- **Canon & invariants preserved:** Aria's canon age (`27`), `narrative/correspondence/*`, `CompanionPersonaPrompt.java` (zero system-prompt byte growth; Lyra keeps `58 B` headroom under `11,000 B`), `CompanionMood` wire protocol, entity hitbox (`0.6 × 1.8` blocks, `eyeHeight = 1.62F`), and `VISUAL_ARMOR_SUPPRESSED = true` are untouched.
- **No external dependencies:** Pure-Java `HumanoidModel` subclass (`RiggedCompanionModel` + `RiggedCompanionMesh` + `CompanionExpression`), single `RenderType.entityCutoutNoCull` pass using existing Gson, JOML, and `VertexConsumer`. No GeckoLib dependency.
- **Reversible legacy fallback:** `EmberCompanionModel`, `AriaHumanoidCompanionModel`, `ember_field.png`, `aria_companion.png`, `lyra_companion.png`, `reports/e-art/`, and `reports/w4-aria-lyra-skins/` remain intact. `CompanionAppearanceId.textureLocation()` continues to return legacy textures. Pass `-Daria.client.legacyModels=true` (or call `CompanionAppearanceResolver.setLegacyModelsOverride(Boolean.TRUE)`) to use legacy models. If any `*_v2.json` fails to load, `AriaCompanionClientRenderer` logs a warning and falls back to that companion's legacy model.

> **Offline-render notice:** Every PNG under `reports/w5-3d-models/` is an offline software render generated from the actual `.bbmodel` or Java `VertexConsumer` quad output (or a comparison against `narrative/art/Aria-Trio.png`). None of them are live Minecraft screenshots.

## 2. Trio Geometry, UV, Parity & Asset Summary

All three models pass `validate_model.validate` (`passed: true`, `errors: []`, `warnings: []`) with `512×512` RGBA atlases, binary alpha `{0, 255}`, zero opaque `#000000`/`#FFFFFF`, `48×48` effective face resolution, `min_solid_dim_u = 0.25` (`sub_025_count = 0`), zero UV overlaps, zero inverted quads, zero coplanar overlaps, zero detached components, exact `minY = 0.0`, zero non-zero bone rest rotations, 11 expression entries (10 distinct expressions + `blink_half`, `default_expression = "gentle_smile"`), deterministic rebuilds, and byte-identical copies under `mod/src/main/resources/assets/aria/`.

| Metric | Aria (`aria_v2`) | Ember (`ember_v2`) | Lyra (`lyra_v2`) |
|---|---|---|---|
| Elements (solid + overlay) | 412 (410 + 2) | 396 (394 + 2) | 454 (452 + 2) |
| Bones | 48 | 46 | 51 |
| Total quads / tris | 2,462 / 4,924 | 2,366 / 4,732 | 2,714 / 5,428 |
| Visible rest quads / tris | 2,420 / 4,840 | 2,234 / 4,468 | 2,618 / 5,236 |
| UV used / padded | 41.90% / 69.60% (109,840 px) | 33.69% / 57.09% (88,326 px) | 47.06% / 77.84% (123,364 px) |
| UV islands / `max_y` | 2,481 / 365 | 2,385 / 300 | 2,733 / 410 |
| Median texel density | 64.0 px/block | 64.0 px/block | 63.0 px/block (`cloak_sr_hero.east` 6.0 ppu) |
| Bounds (model units) | `[-7.304, 0, -3.658]`..`[7.304, 31.42, 4.743]` | `[-5.906, 0, -3.871]`..`[6.078, 31.276, 5.101]` | `[-7.425, 0, -6.559]`..`[7.005, 33.985, 6.704]` |
| Scaled height (`0.9375F`) | 1.841 b | 1.833 b (incl. tuft/goggles) | 1.991 b hat ON / 1.846 b hat OFF (brim 14.43 u) |
| 16-pose SAT clipping | 16/16 clean | 6/16 clean; only `r_thigh_vs_pouch` 0.075–0.331 u | 15/16 clean; only `sit` `r_thigh_vs_book` 0.074 u |
| Parity front (`380×640`) | 21/243,200 (0.0086%, `>4`: 0.0049%, mean 0.000566, max 19) | 20/243,200 (0.0082%, `>4`: 0.0037%, mean 0.000371, max 22) | 18/243,200 (0.0074%, `>4`: 0.0025%, mean 0.000358, max 21) |
| Parity rear (`380×640`) | 24/243,200 (0.0099%, `>4`: 0.0012%, mean 0.000112, max 14) | 13/243,200 (0.0053%, `>4`: 0.0021%, mean 0.000197, max 18) | 18/243,200 (0.0074%, `>4`: 0.0016%, mean 0.000270, max 19) |
| Offline renders | 17 PNGs (`aria/renders/`) | 17 PNGs (`ember/renders/`) | 17 PNGs (`lyra/renders/`) |

Parity compares `RiggedCompanionModel.renderToBuffer` quad dumps (exact `rest` pose, `gentle_smile`) against `.bbmodel` at `380×640`, 3× SSAA, `MODE_MC_EXACT`. Remaining differences are single-subpixel float32/UV-inset rounding. Shared trio lineup renders live in `reports/w5-3d-models/renders/trio_vs_reference.png` and `trio_lineup_ortho.png` (each character rendered individually with identical camera framing and its own `1024×1024` shadow map, then stitched horizontally).

### Asset Sizes & SHA-256

| File | Raw bytes | JAR comp bytes | SHA-256 |
|---|---:|---:|---|
| `aria/model/aria_v2.bbmodel` | 311,804 | — | `147799049406be508b2208ffa1e2af87a2e376cbdccb77f94d6689e99c0555be` |
| `assets/aria/entity_models/aria_v2.json` | 117,908 | 32,438 | `395d72bbda67d4bc826b77fd7d23d192291d2720498ef6fefb59f9c9795cd7dc` |
| `assets/aria/textures/entity/aria_v2.png` | 29,237 | 26,856 | `774e8fd6560a82218fc32b1015bf52c61a0f366edaa0a21c55ac4d7d982178b9` |
| `ember/model/ember_v2.bbmodel` | 294,404 | — | `c18abef7a14d65c616ef6170e6323633c5895d7896db33ffa8c0dec330097e08` |
| `assets/aria/entity_models/ember_v2.json` | 112,616 | 30,543 | `014b29b3ded752319654836a0f9f2738d96265621e09e70cc0145c22ea3f93df` |
| `assets/aria/textures/entity/ember_v2.png` | 24,458 | 22,455 | `30061da251bf6987f4d4001b6f5719b188b227c603685afb4319bc48dfc8d27a` |
| `lyra/model/lyra_v2.bbmodel` | 342,038 | — | `c6b39ef318ae1356320dbd90c38daa16ff8b20caa530a3460ec3a3aecf3191ba` |
| `assets/aria/entity_models/lyra_v2.json` | 132,284 | 35,162 | `1f33af824adba4ebbb19184505596d66be737fba14568e2e106de0ad3107cdad` |
| `assets/aria/textures/entity/lyra_v2.png` | 29,941 | 27,570 | `621a4f02485f4e4b40c41cd70e6e3811766b00f675fa88f3b5802f23f92f2201` |

## 3. Modular Toggles & Runtime Integration

| Option | Default | Bones | Setter (`RiggedCompanionModel`) |
|---|---|---|---|
| 4-point gold star clasps | ON | Aria `throat_star_clasp`/`throat_plain_clasp`; Ember `left_strap_star_clasp`/`left_strap_plain_buckle`; Lyra `throat_star_clasp`/`throat_plain_clasp` + `hat_star_clasp`/`hat_plain_buckle` | `setUseStarClasp(boolean)` |
| Ember rear pack | OFF | `rear_pack` (worn manual + tool roll) | `setRearPackVisible(boolean)` |
| Ember goggles | ON | `goggles` | `setGogglesVisible(boolean)` |
| Lyra scholar hat | ON | `scholar_hat` (finished hair crown underneath) | `setHatVisible(boolean)` |
| Quiet reading prop | OFF | `prop_manual` (Aria: folded 3-panel map; Ember: worn manual; Lyra: open leather notebook) | Auto-shown only in quiet `STAY` `reading_book` with empty hands (suppressed when dead, hurt, sleeping, or sitting) |

Held props from `Aria-Trio.png` (map, lantern, floating cyan cube) are not baked into hands so `ItemInHandLayer` renders equipped items cleanly via `translateToHand`. No in-game settings UI buttons were added for the modular setters yet; they stay code-level defaults pending owner feedback.

Key integration changes:
- **`assets/aria/entity_models/` + `ResourceManager`:** Moved runtime JSON meshes out of `assets/aria/models/entity/` so vanilla `ModelBakery.MODEL_LISTER` does not parse them as `BlockModel` on startup or `F3+T`. `AriaCompanionClientRenderer` loads them via `context.getResourceManager().open(resource)` to support resource-pack overrides alongside `*_v2.png` and avoid `ModuleClassLoader` scanning order issues.
- **Unified scale & per-frame snapshot:** `AriaCompanionClientRenderer` indexes `RiggedCompanionModel[]` by `ordinal()` (no `enum switch` in `@OnlyIn(Dist.CLIENT)` classes), exposes `getHighFidelityModel(CompanionAppearanceId)`, applies `0.9375F` to all v2 models and legacy Ember (`1.0F` for legacy Aria/Lyra), and snapshots `this.model` plus appearance/legacy state in `render()` with `try/finally` restore.
- **Seated height (`AriaEntities`):** Added `.vehicleAttachment(Player.DEFAULT_VEHICLE_ATTACHMENT)` (`0.6 b`, matching vanilla `Player` instead of the default `AT_FEET` `0.0 b`) and kept `RiggedCompanionModel` seated `pelvis` Y at `0.0F` (`shin = -28°`). This aligns seated height, nameplate, overhead bubble, hitbox, and dialogue camera for both v2 and legacy models.
- **Selection-screen accents:** Updated `CompanionSelectScreen` accent bars to `0xFF3D6085` (Aria), `0xFFB34B26` (Ember), and `0xFF7B569E` (Lyra).
- **Animation & expressions:** Character-specific motion (Aria controlled with steady `SERIOUS`, Ember energetic with curious lean, Lyra relaxed contrapposto and gentle head tilt faded out during wave) plus secondary motion for hair, braid, cloak panels, shoulder capelets, satchel, hip book, tunic, and Lyra's `hat_tip`. All 10 expressions plus 3-stage blinking run client-side with zero LLM calls.
- **Code-review hardening (Phase 2):** Bounded `RiggedCompanionMesh.load`/`parse` (`readNBytes(MAX_JSON_BYTES + 1)`, pre-allocation `MAX_CUBES` and `<= 6` faces checks, Gson exceptions wrapped to `IllegalArgumentException`, unknown/multi-face `uv_slot` and degenerate UV-inset rejection, `@OnlyIn(Dist.CLIENT)` records); `CompanionExpression` returns `EYES_CLOSED` when sleeping or `hp <= 0`; `RiggedCompanionModel` fixes still-water swim threshold (`!riding`), clamps swimming head tracking (`±24°` yaw, `-4°` min extra upward pitch so total lift caps at `+26°`), prioritizes `sitting` before `swimming`, guards `applyRigPose` reading against `sitting` and `hp <= 0` (`NaN` stays alive), removes duplicate chest breath, corrects `hairPitchDeltaRad` sign, blends wave arms with `lerpBbRotDeg` and side-cloak wave lift by gesture weight, keeps offhand raised during attacks, normalizes `moodId`, makes `applyExpression` idempotent, and removes unused fields/getters/setters. Expanded `RiggedCompanionModelTest` to 10 tests covering all three models, parser bounds, animation/expression edge cases, `@OnlyIn(Dist.CLIENT)` across all 11 client classes, and the CPU benchmark.

## 4. Measured CPU Microbenchmark (NOT GPU FPS)

From `RiggedCompanionModelTest` (`VertexConsumer` submission only, single companion, headless JDK `21.0.13.1+2-LTS`; **not** GPU FPS):

| Model | Time (µs/frame) | Allocation (B/frame) |
|---|---:|---:|
| `aria_v2` | 53.61 | 0 |
| `ember_v2` | 49.29 | 0 |
| `lyra_v2` | 57.32 | 0 |
| `legacy_ember` | 11.27 | 5,056 |
| `legacy_slim` | 3.74 | 3,384 |

## 5. Verification Results (2026-12-20)

All Gradle runs used JDK `21.0.13.1+2-LTS`, 15/15 isolated fixture JARs (22 loaded mods), `--offline --no-build-cache --no-daemon`, and all 7 opt-in/API-key environment variables unset (note: under `--rerun-tasks`, `:downloadAssets` still logged fetching Mojang asset index `17.json` metadata).

- **Full offline build & JUnit 5** (`verifyJavaToolchain test build --rerun-tasks --max-workers=5`, with `ARIA_DUMP_JAVA_QUADS_DIR` set): **124 suites, 1,246 tests — 1,243 passed, 3 opt-in skipped, 0 failures, 0 errors**, **0 compiler warnings**.
- **Strict W3 continuity gate** (`ARIA_W3_CONTINUITY_STRICT=true`): **13/13 scenarios PASS** (`W3ContinuityAcceptanceTest` `8/8`, `W3ContinuityScorerTest` `28/28`).
- **Cold-world `runGameTestServer` (2/2 consecutive runs, clearing `world` and `aria-preferences.json`):**
  - Run 1: **84/84 passed** in `21.76 s` (`g02` East `{2, 1}`, `w3_05` live Boat co-passenger PASS, `turnBlockP95=1.3384ms`, `tickMovingP95=0.0218ms`, `breakP95=0.0174ms`, `containerOpenP95=0.1029ms`, `passiveHits=0`, `positiveControlHits=1`, `bodyBytes=18039`). Zero ERRORs; only 2 NeoForge `VanillaPackResourcesBuilder` `union:` WARNs and 1 intentional `ar.me.shared` WARN (`wave4b_int_02`).
  - Run 2: **84/84 passed** in `22.15 s` (`g02` East `{2, 1}`, `w3_05` live Boat co-passenger PASS, `turnBlockP95=0.964ms`, `tickMovingP95=0.0251ms`, `breakP95=0.0105ms`, `containerOpenP95=0.1273ms`, `passiveHits=0`, `positiveControlHits=1`, `bodyBytes=18039`). Zero ERRORs; only the 2 `union:` WARNs and 1 intentional `ar.me.shared` WARN.
- **JAR audit (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`):** `2,747,655` bytes (`+215,233` B vs Wave 4's `2,532,422` B; 6 v2 assets total `446,485` B raw / `175,078` B compressed), SHA-256 `06cbe3c0ffb728eb4ad58db5e15c1b001691738c05a903ba5001bc6d1e2a8834`, `711` entries, `670` classes (major `65`, zero new synthetic `$1` classes), `14` non-class resources, `0` client-to-common leaks, `0` unexpected entries.
- **Standalone self-checks (run in Phase 2 prior to docs/render-only edits; none of their inputs changed):** `validate_letters.py` PASS (17 materials, 0 errors, 1 expected warning for absent `input/`), `d-planning` 19 tests OK, `d-acceptance` `overall_passed=True` (`failures=0`), `h-benchmark` `7/7` PASS, `bash -n scripts/run_tests.sh` OK, and `py_compile` 20/20 Wave 5 `.py` files OK.
- **Pre-existing unrelated race note:** In Phase 1 Run 1, `Wave3BPresenceAndBridgeTest.midTurnCharacterSwitchSuppressesReplyBubbleMoodGestureAndKeepsConnectionState` (line 470) failed once due to a pre-existing race between `AriaBridgeService.java:1381` (`onReplyReceived`) and `:1385` (`onOverheadBubble`) across `ui.clearEvents()` at `:450`. It passed in Phase 1 Run 2 and in Phase 2, and was left untouched to keep Wave 5 scoped to rendering.

## 6. Offline Rebuild Commands

Requires `g++` (C++17 + `zlib`) and `python3` with `numpy`:

```bash
g++ -O3 -Wall -Wextra -std=c++17 reports/w5-3d-models/tools/rasterizer.cpp -lz -o /tmp/aria_w5_rasterizer
python3 -B reports/w5-3d-models/aria/build_aria.py --stage full --sync-mod --ssaa 3
python3 -B reports/w5-3d-models/ember/build_ember.py --stage full --sync-mod --ssaa 3
python3 -B reports/w5-3d-models/lyra/build_lyra.py --stage full --sync-mod --ssaa 3
python3 -B reports/w5-3d-models/build_trio_lineup.py --ssaa 3
```

## 7. Unverified Live-Client Checks & Watch-Items

This host has no `DISPLAY`, GPU, `Xvfb`, Blender, Blockbench, or `ffmpeg`. Automated tests, headless GameTests, and offline renders do not prove live client rendering works. Pending interactive verification:

1. Live Minecraft `1.21.1` / NeoForge `21.1.268` screenshots at 2, 6, and 12 blocks (daylight, night/torchlight, and with/without shaders) and live GPU FPS compared against `-Daria.client.legacyModels=true`.
2. Packaged-JAR `ResourceManager` loading of all three `aria:entity_models/*_v2.json` meshes at startup and `F3+T` reload (confirm no fallback warning in `latest.log`).
3. Live `ItemInHandLayer` grip orientation for swords, tools, lanterns, shields, and blocks across idle, walk, and combat swing.
4. Live `DialogueCameraController` framing, `CompanionSelectScreen` accent bars, and `CompanionEquipmentScreen` 3D preview framing (by math, Lyra's `1.991 b` hat leaves ~6 px top margin and ~8 px bottom margin inside the `52×70 px` scissor).
5. Live seated height in boats, rafts, and minecarts with `Player.DEFAULT_VEHICLE_ATTACHMENT` (`0.6 b`), plus swimming posture and transitions.
6. Lyra's `1.991 b` hat visual clearance under 2-block doorways (hitbox remains `0.6 × 1.8`, nameplate bottom `2.075 b`, overhead bubble `~2.66 b`).
7. Blockbench 4.10+ Desktop/Web GUI open and edit/save round-trip of `aria_v2.bbmodel`, `ember_v2.bbmodel`, and `lyra_v2.bbmodel`.
8. Minor SAT contacts: Ember `r_thigh_vs_pouch` (`0.075–0.331 u`) and Lyra `sit` `r_thigh_vs_book` (`0.074 u`).
