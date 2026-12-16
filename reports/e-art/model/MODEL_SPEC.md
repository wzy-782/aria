# Ember 3D Model Specification & Verification Report (`MODEL_SPEC.md`)

- **Character**: Ember (Aria E-Art **Wave 2 Revised** prototype sample)
- **Contract**: `/home/wangziyi_google_com/E-Art/scratch/shared/ember_contract.json` (`1.0.0-frozen`, baseline commit `30363f3fce92d64a106391eed2f660282293e095`)
- **Format**: Blockbench 4.x `modded_entity` (`format_version: 4.10`, `box_uv: true`, `128x128` atlas, `16 px/block`)
- **Geometry Summary (Wave 2)**: **61 integer-sized cubes** across **17 bone groups**, **732 outward-CCW triangles** (`0` CW/inverted triangles in both `.obj` and `.gltf`), **3,868 used UV pixels (23.61% atlas utilization)**, **0 UV overlaps**, **0 out-of-bounds faces**, **0 intra-body overlaps**, **0.000u strap-to-pack gap**.
- **Relative Texture Reference**: `../texture/ember_field.png` (no absolute paths anywhere in `.bbmodel`, `.mtl`, or `.gltf`).

---

## 1. Local Tool Availability Audit & Honest Limitations

Direct probe executed in this Linux workspace (`which` + Python module imports):

| Tool / Runtime | Status | Observed Version / Path | Role in This Delivery |
|---|---|---|---|
| `python3` | **Available** | `Python 3.10.12` (`/usr/bin/python3`) | Deterministic model generation, validation, export |
| `numpy` | **Available** | `2.2.6` | Matrix math, SAT OBB checks, software Z-buffer rasterization |
| `node` / `npm` | Available | `/home/wangziyi_google_com/.local/bin/node` | Not needed (offline Python pipeline is self-contained) |
| `git` | Available | `/usr/bin/git` | Read-only baseline reference only |
| `blockbench` | **NOT INSTALLED** | `NOT_FOUND` | Cannot execute live Blockbench GUI open/save/export |
| `blender` | **NOT INSTALLED** | `NOT_FOUND` | Cannot execute live Blender OBJ/glTF import/render |
| `java` / `javac` / `gradle` / `mvn` | **NOT INSTALLED** | `NOT_FOUND` | Cannot compile or launch Minecraft 1.21.1 / NeoForge 21.1.268 |
| `assimp` / `trimesh` / `pygltflib` / `PIL` / `OpenGL` | **NOT INSTALLED** | `NOT_FOUND` / `NOT_INSTALLED` | Replaced by deterministic stdlib+numpy exporters & verifier |

### Explicit Verification Caveats (Observed vs. Unverified)

- **Verified offline (observed)**:
  1. `ember.bbmodel` JSON validity, Blockbench 4.x `modded_entity` schema fields, `box_uv: true`, `128x128` resolution, matching `uv_offset` + `faces` UV rectangles, and deterministic UUIDv5 outliner references.
  2. Every cube has exact integer dimensions `dx, dy, dz >= 1` (preventing `box_uv` 0-texel collapse).
  3. Zero UV overlaps across all `61 x 6 = 366` faces, 100% within `[0, 128] x [0, 128]` and strictly inside assigned four-quadrant regions.
  4. `ember.obj` + `ember.mtl` and `ember.gltf` geometry parity (`732` triangles each, **`0 / 732` CW/inverted triangles** verified via cross-product vs outward normals, valid glTF 2.0 base64 buffer/bufferView/accessor bounds, relative texture path `../texture/ember_field.png`).
  5. Full 15-pose 3D SAT OBB clearance checks, static physical attachment chain (`0.000u` strap-to-pack gap), zero intra-body accessory overlaps, and visual inspection of `ember_uv_layout.png` and `scratch/model/sanity_views.png`.
- **NOT verified in this environment (explicit limitation)**:
  - **Valid `.bbmodel` / `.obj` / `.gltf` files and offline software renders do NOT prove verified Blockbench GUI round-trip, Blender viewport shading, or NeoForge 1.21.1 in-game runtime execution.**
  - Real-world Blockbench 4.x opening, Java entity export, Mojmap `LayerDefinition` compilation, negative `CubeDeformation` UV/normal rendering in-game, Minecraft lighting/culling (`RenderType.entityCutoutNoCull`), and live third-party armor/item interactions remain to be tested on a workstation with Blockbench 4.x and JDK 21 + NeoForge 21.1.268.

---

## 2. Wave 1 → Wave 2 Revision Summary (Resolving Review ISS-01..09 & ISS-11)

| Issue ID | Severity | Wave 1 Measured | Wave 2 Measured | Geometric Fix Applied |
|---|---|---|---|---|
| **ISS-01** | `BLOCKER` | `708/708` CW inverted tris in OBJ & glTF | **`0/732` CW tris** (100% CCW outward) | Re-exported with fixed `bbmodel_tools.py`; added explicit OBJ & glTF CCW winding assertions to `verify_model.py`. |
| **ISS-02** | `MAJOR` | `1.450u` strap-to-pack air gap (floating backpack) | **`0.000u` air gap** (`bp_main_pack` ↔ `vest_back_panel` tightened to `0.050u`) | Added `bp_strap_right_back` & `bp_strap_left_back` (`1x3x1`, BL `[24,87]`/`[30,87]`) solidly joining harness into both `bp_top_flap` (`+0.40u`) and `bp_main_pack` (`+0.05u`). |
| **ISS-03** | `MAJOR` | `16` intra-body overlaps (`0.600u` pocket-through-strap, `0.800u` strap-vs-vest) | **`0` intra-body overlaps** (no strap exemptions!) | Moved `vest_pocket_*` inboard (`X=±[0.8..2.8]`), placed slim `bp_strap_*_front` (`inflate=-0.30`) cleanly outboard (`X=±[2.95..3.35]`) & flush on vest front (`Z=[-2.70..-2.30]`), and layered `hip_gear` flush in front with zero overlap. |
| **ISS-04** | `MAJOR` | `arm_swing_back_40`: `6` hits, max `0.700u` (`bp_side_pouch_r/l` & `bp_top_flap`) | **`0` hits (`0.000u`)** | Constrained entire backpack across arm-swing zone to `|X| <= 3.95`: `bp_main_pack` `6x8x4` (`X=[-3,3]`), `bp_side_pouch_*` (`X=±[2.95,3.95]`), `bp_top_flap` `7x2x4` (`X=±3.65`), `bp_bedroll` `8x2x2` (`X=±3.85`). |
| **ISS-05** | `MAJOR` | `walk_stride_30`: `0.589u` (`hip_gear`), `0.092u` (`bp_bedroll`); `walk_sprint_45`: `1.010u` | **`0` hits (`0.000u`)** across `walk_stride_30`, opposite phase, AND `walk_sprint_45`! | Raised `hip_gear` to `Y>=13.10`, flush on `Z<=-2.0`; raised `bp_main_pack` to `Y=13.20..21.20` and `bp_bedroll` to `Y=11.65..13.35, Z=4.05..5.75`. |
| **ISS-06** | `MAJOR` | `raised_arm_135` (`rz=0`): `5` hits, max `0.700u` (`hair_side_right_lock`) | **`0.250u` max** (`0.000u` hair clip with shoulder abduction `rz=-10°`) | Tightened side hair to `|X| <= 4.25` (`hair_side_*_upper`, `hair_side_*_lock`), lifted `hair_side_*_lock` to `Y=26.0..28.0`, trimmed `hair_bangs_upper` to `8x2x1` (`|X|<=4.0`) and `hair_bang_strand_r/sweep_l` to `|X|<=4.2`. |
| **ISS-07** | `MAJOR` | `head_bowed_30` `0.877u`, `head_up_25` `1.044u`, `head_yaw_45_bow_20` `1.168u` | **`0` accessory hits (`0.000u`)** on ALL THREE poses! | Aligned `vest_front_*`/`vest_back_panel` to `Y=14.0..22.0`, lowered `vest_collar_*` to `Y=21.3..22.3`, routed shoulder-yoke harness bridge (`bp_strap_*_top`, `1x1x6`, `Y=22.05..22.45`) cleanly below head pitch/yaw sweep while keeping `0.000u` `hair`-vs-`backpack` even at `±35°`. |
| **ISS-08** | `MAJOR` | `manual_body` `Y_min=9.40` (`2.60u` below hand); `prop_wrench` `Z_min=-7.05`; `read_manual` `ry=-10°` & `0.957u` clip | **`manual_body` `Y_min=10.90` (`1.10u` below hand); `prop_wrench` angled `-56°` (`Z_min=-4.17`); `read_manual_preset` `ry=+12°`, `0` hits (`0.000u`)** | Lifted `prop_field_manual` into palm; rotated `prop_wrench` group `-56°` on X with compact `1x1x5` handle for natural relaxed carry; fixed `READ_MANUAL_POSE` (`head:[-20,+12,0]`, `left_arm:[+58,-4,-10]`, `right_arm:[+18,+4,+8]`). |
| **ISS-09** | `MINOR` | `bp_rod_upper` peaked at `Y=24.06` (`+0.06u` above shoulder, buried inside head silhouette) | **`bp_rod_upper` `1x6x1` angled `[12,0,-32]` peaks at `Y=26.62, X=6.42` (`+2.62u` above shoulder, cleanly breaks dead-back silhouette outside ear/shoulder!)** | Mounted on outer-right back holster (`Z=6.0..7.0`) angling diagonally up-right-back; `0.000u` clip against head/hair/arms across all 15 poses. |
| **ISS-11** | `MINOR` | `vest_back_panel` `7u` wide left `0.5u` shoulder step; no Web Blockbench PNG note | **`vest_back_panel` widened to `8x8x1` (`X=±3.95`, seamless full-width vest back)** + Web Blockbench note added in §5 | Preserved 47/59 Wave 1 UV islands untouched; all 12 resized cubes kept their exact original `uv_offset`. |

---

## 3. Coordinate System & Bone Hierarchy

Strictly follows `ember_contract.json`:
- Origin `[0, 0, 0]` = ground center between feet (`Y = 0` feet, `Y = 12` hips, `Y = 24` neck/shoulders, `Y = 32` head crown, crown cowlick tufts `~33.5u`).
- Axes: `+Y` up, `-Z` front (face / North), `+Z` back (backpack / South), `+X` character's right (East), `-X` character's left (West).
- Euler rotation order: `ZYX` (`R = Rz * Ry * Rx`, right-handed degrees around group `origin`).
- Verified motion signs: head bow down = `rx < 0`, head look up = `rx > 0`, head turn toward char left (manual hand) = `ry > 0`; arm raise forward/up = `rx > 0`, arm swing backward = `rx < 0`; leg step forward = `rx > 0`, leg push back = `rx < 0`.
- Pixel density: `16 px/block` (`1.0` texel per model unit across all 61 cubes; no mixed-resolution faces).

### Hierarchy & Independent Toggle Groups (61 Cubes, 17 Groups)

| Group Path | Pivot `[x, y, z]` | Cubes | Toggleable | UV Quadrant | Purpose |
|---|---|---:|---|---|---|
| `root` | `[0, 0, 0]` | — | No | — | Ground root anchor |
| `root/head` | `[0, 24, 0]` | 1 (`head_base` 8×8×8) | No | TL `[0, 0]` | Vanilla slim head base (amber eyes at `Y=26..28` on `-Z`) |
| `root/head/hair` | `[0, 24, 0]` | 15 | **Yes** | TR | 3D copper-red tousled short hair (crown cap, 2 cowlicks, `8x2x1` bangs clearing eyes, tightened `|X|<=4.25` side locks `Y>=26.0`, layered back + choppy nape tufts `Y>=24.4`) |
| `root/body` | `[0, 24, 0]` | 1 (`body_base` 8×12×4) | No | TL `[16, 16]` | Vanilla slim torso base (work shirt + vest shoulder yoke `Y=22..24`) |
| `root/body/vest_details` | `[0, 24, 0]` | 7 | Optional | TR | Heavy work vest sculpted front panels (`3x8x1`), full-width seamless back panel (`8x8x1`, `X=±3.95`), inboard work pockets (`X=±[0.8..2.8]`), lowered lapels (`Y=21.3..22.3`) |
| `root/body/backpack` | `[0, 24, 0]` | 16 | **Yes** | BL | Oversized canvas tool pack (`6x8x4`, `Y=13.2..21.2`), overhanging lid (`7x2x4`, `Y<=21.45`), 2 buckle straps, back pocket (`5x4x1`), L/R side pouches (`|X|<=3.95`), raised bedroll (`8x2x2`, `Y=11.65..13.35, Z=4.05..5.75`), continuous closed harness (`front` + `top` + `back`), holster + diagonal brass rod (`1x6x1`, tip `Y=26.62, X=6.42`) |
| `root/body/hip_gear` | `[0, 12, 0]` | 3 | **Yes** | BR | Raised waist belt buckle (`Y=13.15..13.65`), front-right leather pouch & front-left tool sheath (`Y=13.10..14.60`, flush on `Z<=-2.0`, `0.000u` stride/sprint clip) |
| `root/right_arm` | `[5, 22, 0]` | 1 (`right_arm_base` 3×12×4) | No | TL `[40, 16]` | Vanilla slim 3u right arm |
| `root/right_arm/right_sleeve_cuff` | `[5, 22, 0]` | 1 | Optional | TR | Rolled-up work-shirt sleeve ring (`Y=16.6..18.6`, inner `X=4.05`) |
| `root/right_arm/prop_wrench` | `[5.5, 12.6, -0.5]` (rot `[-56,0,0]`) | 4 | **Yes** | BR | Forged iron/brass open-end spanner angled `-56°` downward in natural relaxed carry (`Z_min=-4.17`) |
| `root/left_arm` | `[-5, 22, 0]` | 1 (`left_arm_base` 3×12×4) | No | TL `[32, 48]` | Vanilla slim 3u left arm |
| `root/left_arm/left_sleeve_cuff` | `[-5, 22, 0]` | 1 | Optional | TR | Matching rolled-up work-shirt sleeve ring (inner `X=-4.05`) |
| `root/left_arm/prop_field_manual` | `[-5, 13, 0]` | 4 | **Yes** | BR | Leather field manual snugly seated in left palm (`Y=10.90..15.10`) + 3 protruding colored classification tabs |
| `root/right_leg` | `[1.9, 12, 0]` | 1 (`right_leg_base` 4×12×4) | No | TL `[0, 16]` | Vanilla right leg (work pants + boot base) |
| `root/right_leg/right_boot_cuff` | `[1.9, 4, 0]` | 2 | Optional | BR | Chunky cuffed leather work-boot rim (inner `X=+0.05`) + grounded toe cap (`Y=0.0`) |
| `root/left_leg` | `[-1.9, 12, 0]` | 1 (`left_leg_base` 4×12×4) | No | TL `[16, 48]` | Vanilla left leg (work pants + boot base) |
| `root/left_leg/left_boot_cuff` | `[-1.9, 4, 0]` | 2 | Optional | BR | Matching cuffed leather work-boot rim (inner `X=-0.05`) + grounded toe cap (`Y=0.0`) |

---

## 4. 128×128 Four-Quadrant UV Atlas & Wave 2 UV Changelog

Machine-readable face coordinates live in [ember_uv_spec.json](ember_uv_spec.json); visual color-coded pixel grid lives in [ember_uv_layout.png](ember_uv_layout.png).

- **Q1 TL `[0..64, 0..64]`**: Core slim humanoid body (vanilla 64×64 slim UV offsets; **0 UV changes in Wave 2**).
- **Q2 TR `[64..128, 0..64]`**: `hair` (15 cubes), `vest_details` (7 cubes), `sleeve_cuffs` (2 cubes).
- **Q3 BL `[0..64, 64..128]`**: `backpack` (16 cubes, including new `bp_strap_right_back` & `bp_strap_left_back`).
- **Q4 BR `[64..128, 64..128]`**: `prop_field_manual` (4 cubes), `prop_wrench` (4 cubes), `hip_gear` (3 cubes), `boot_cuffs` (4 cubes).

### Exact Wave 1 → Wave 2 UV Diff (for `@texture` Sync)

**47 of 59 original cubes are 100% unchanged.** Every resized cube kept its exact original `uv_offset`:

| Change | Element Name | Quadrant | Size (W1 → W2) | `uv_offset` | New Island BBox `[u0,v0,u1,v1]` |
|---|---|---|---|---|---|
| **ADDED** | `bp_strap_right_back` | BL | `NEW → [1, 3, 1]` | `[24, 87]` | `[24, 87, 28, 91]` |
| **ADDED** | `bp_strap_left_back` | BL | `NEW → [1, 3, 1]` | `[30, 87]` | `[30, 87, 34, 91]` |
| **RESIZED** | `hair_bangs_upper` | TR | `[9,2,1] → [8,2,1]` | `[102, 19]` | `[102, 19, 120, 22]` |
| **RESIZED** | `vest_back_panel` | TR | `[7,10,1] → [8,8,1]` | `[64, 30]` | `[64, 30, 82, 39]` |
| **RESIZED** | `vest_front_right` | TR | `[3,10,1] → [3,8,1]` | `[82, 30]` | `[82, 30, 90, 39]` |
| **RESIZED** | `vest_front_left` | TR | `[3,10,1] → [3,8,1]` | `[92, 30]` | `[92, 30, 100, 39]` |
| **RESIZED** | `bp_main_pack` | BL | `[8,8,4] → [6,8,4]` | `[0, 64]` | `[0, 64, 20, 76]` |
| **RESIZED** | `bp_top_flap` | BL | `[8,2,4] → [7,2,4]` | `[26, 64]` | `[26, 64, 48, 70]` |
| **RESIZED** | `bp_front_pocket` | BL | `[6,4,1] → [5,4,1]` | `[26, 71]` | `[26, 71, 38, 76]` |
| **RESIZED** | `bp_bedroll` | BL | `[9,2,2] → [8,2,2]` | `[0, 78]` | `[0, 78, 20, 82]` |
| **RESIZED** | `bp_strap_right_top` | BL | `[1,1,5] → [1,1,6]` | `[34, 78]` | `[34, 78, 48, 85]` |
| **RESIZED** | `bp_strap_left_top` | BL | `[1,1,5] → [1,1,6]` | `[48, 78]` | `[48, 78, 62, 85]` |
| **RESIZED** | `bp_rod_upper` | BL | `[1,3,1] → [1,6,1]` | `[18, 87]` | `[18, 87, 22, 94]` |
| **RESIZED** | `wrench_handle` | BR | `[1,1,6] → [1,1,5]` | `[80, 64]` | `[80, 64, 92, 70]` |

---

## 5. Exact Blockbench 4.x Import & Editing Steps

1. Preserve relative folder layout (`model/ember.bbmodel` + `texture/ember_field.png`), or open the assembled portable bundle under `output/ember_portable/`.
2. **Desktop Blockbench 4.10+**: **File → Open Model** → select `ember.bbmodel`. Verify **File → Project** shows Format `Modded Entity`, Box UV `Enabled`, Texture Size `128 x 128`. Desktop Blockbench resolves `relative_path: "../texture/ember_field.png"` automatically.
3. **Web Blockbench note (`ISS-11`)**: `ember.bbmodel` intentionally omits an embedded base64 `source` string so the model file never drifts out of sync with `../texture/ember_field.png`. When opening in browser-only Web Blockbench (which cannot auto-read parent directories), right-click `ember_field.png` in the **Textures** panel → **Change File** → select `ember_field.png`.
4. Toggle eye icons in **Outliner** on `hair`, `backpack`, `hip_gear`, `prop_wrench`, and `prop_field_manual` to preview home backpack-off or tool-free states.
5. For NeoForge 1.21.1 export: **File → Export → Export Java Entity** (Mojmap 1.17+ / 1.21).

---

## 6. NeoForge 1.21.1 `LayerDefinition` Mapping Notes

Grounded in baseline `AriaCompanionClientRenderer.java` (commit `30363f3f`):
- Coordinate mapping: root pivots `(-bb_x, 24.0F - bb_y, bb_z)`; child bone offsets `(-(cx - px), -(cy - py), cz - pz)`; cube boxes `texOffs(u, v).addBox(px - tx, py - ty, fz - pz, dx, dy, dz, new CubeDeformation(inf))`.
- Register `LayerDefinition.create(meshdefinition, 128, 128)` via `EntityRenderersEvent.RegisterLayerDefinitions`.
- Note on `prop_wrench`: its group carries static `rotation: [-56, 0, 0]` around `[5.5, 12.6, -0.5]`; map this to `PartPose.offsetAndRotation(...)` on the child `prop_wrench` `PartDefinition` and verify X-rotation sign in-game once JDK 21 + NeoForge 21.1.268 is available.
- Armor-hidden-by-default: omitting `HumanoidArmorLayer` (matching baseline `AriaCompanionClientRenderer`) hides armor visuals while keeping equipment stats and `ItemInHandLayer` intact; toggle `backpack.visible`, `propWrench.visible`, `propFieldManual.visible` directly on baked `ModelPart` children.

---

## 7. Deliverables & Verification Commands

All outputs live in `/home/wangziyi_google_com/E-Art/output/model/`:
- [ember.bbmodel](ember.bbmodel) — Blockbench 4.10 `modded_entity` (`box_uv: true`, 128×128, 61 cubes, 17 groups)
- [ember.obj](ember.obj) + [ember.mtl](ember.mtl) — Neutral Wavefront OBJ/MTL (`732` CCW tris, `0` CW tris, `map_Kd ../texture/ember_field.png`)
- [ember.gltf](ember.gltf) — Neutral glTF 2.0 (`16` named mesh nodes, `732` CCW tris, `0` CW tris, embedded base64 buffer, nearest-neighbor sampler, `alphaMode: MASK`, URI `../texture/ember_field.png`)
- [ember_uv_spec.json](ember_uv_spec.json) — Machine-readable Wave 2 element geometry, `uv_offset`, 6-face rects, and face orientation guide
- [ember_uv_layout.png](ember_uv_layout.png) — 1024×1024 color-coded Wave 2 UV template PNG (8 px/texel)
- [verify_model.py](verify_model.py) — Standalone Wave 2 verifier (schema, UV, CCW winding, attachment chain, intra-body overlaps, 11+3 pose SAT OBB suite)
- [MODEL_SPEC.md](MODEL_SPEC.md) — This document

Generator & scratch diagnostics in `/home/wangziyi_google_com/E-Art/scratch/model/`:
- [build_ember_model.py](file:///home/wangziyi_google_com/E-Art/scratch/model/build_ember_model.py)
- [sanity_views.png](file:///home/wangziyi_google_com/E-Art/scratch/model/sanity_views.png)
- [pose_clearance_report.json](file:///home/wangziyi_google_com/E-Art/scratch/model/pose_clearance_report.json)

```bash
python3 /home/wangziyi_google_com/E-Art/scratch/model/build_ember_model.py
python3 /home/wangziyi_google_com/E-Art/output/model/verify_model.py
```
