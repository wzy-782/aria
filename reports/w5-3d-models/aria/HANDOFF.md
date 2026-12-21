# Aria v2 — Wave 6 model handoff (portrait B)

> The approved B portrait study is now built in. Its mesh is unchanged, including the eyelids, swept fringe and loose temple curl. All 84 changed atlas pixels are on the fingertips or their one-pixel padding. See [Wave 6](../../../docs/wave6.md) and the [Java comparison](renders/aria_java_parity.png).

## 1. Scope & Reference

- **Authoritative reference:** `narrative/art/Aria-Trio.png` figure `A` (Aria), matching the Ember v2 visual style and pure-Java `RiggedCompanionModel` pipeline (not the alternate burgundy-waistcoat/low-bun text and not the legacy 64x64 skin).
- **Canon & compatibility:** No character canon, hitbox, equipment, legacy assets or save schema changes. The renderer adds a restrained weight shift and forearm pose while idle.
- **Held prop rule:** The folded map shown in `Aria-Trio.png` is **not** permanently baked into Aria's hands so vanilla `ItemInHandLayer` can render equipped items via `right_grip` and `left_grip`. Instead, `prop_manual` (child of `left_hand`, default `visible: false`) holds a 3-panel accordion-folded painted parchment map shown only in the `read_book` pose.
- **Verification boundary:** Offline validation, software renders from the Blockbench source and Java vertex dumps, not client screenshots.

## 2. Deliverables & Asset Hashes

| Artifact | Path | Size (bytes) | SHA-256 |
|---|---|---:|---|
| Editable Blockbench source (4.10, `free`, `box_uv: false`, embedded PNG) | `reports/w5-3d-models/aria/model/aria_v2.bbmodel` | 273,337 | `cd46c1db40c898f6d2f2ee70be3ddbaa3578acbfaeee7bd80bccbf1fccccc063` |
| Runtime JSON mesh (synced byte-identically to `mod/src/main/resources/assets/aria/entity_models/aria_v2.json`) | `reports/w5-3d-models/aria/model/aria_v2.json` | 102,259 | `b13c04395ac69a58fd1510082a1cb4125e1c31d405d3ab71ae7327c0d668fa2b` |
| Original 512x512 RGBA atlas (synced byte-identically to `mod/src/main/resources/assets/aria/textures/entity/aria_v2.png`) | `reports/w5-3d-models/aria/textures/aria_v2.png` | 25,565 | `8dc9eddaa3a19ab8a41a79df99f25f6fbca07fa37128f32d8c59b4feec3da919` |

- **Scripts:** `reports/w5-3d-models/aria/{aria_geometry.py,aria_textures.py,aria_poses.py,aria_render_suite.py,build_aria.py}` (reuses `reports/w5-3d-models/tools/` with no duplication).
- **Validation report:** `reports/w5-3d-models/aria/validation_report.json` (`passed: true`, `errors: []`, `warnings: []`).
- **Offline renders (`reports/w5-3d-models/aria/renders/`, 3x SSAA except 1x nearest-neighbor distance sheet; NOT live in-game screenshots):**
  - Individual views: `aria_ortho_front.png`, `aria_ortho_rear.png`, `aria_ortho_left.png`, `aria_ortho_right.png`, `aria_3q_front.png`, `aria_3q_rear.png`.
  - Sheets: `aria_vs_reference.png`, `aria_turnaround_sheet.png`, `aria_face_closeup.png`, `aria_hair_closeup.png`, `aria_untextured_clay.png`, `aria_stage2_blockout_sheet.png`, `aria_expressions_sheet.png`, `aria_poses_sheet.png`, `aria_modular_options.png`, `aria_distance_2_6_12.png`.

### Rebuild (offline)

```bash
python3 -B reports/w5-3d-models/aria/build_aria.py --stage full --sync-mod --ssaa 3
```

## 3. Geometry, UV & Validation Stats

From `validation_report.json` and the offline contract check:

| Metric | Value | Target / Note |
|---|---|---|
| Elements | 362 (360 solid cuboids + 2 overlay planes) | 300–600 |
| Bones | 48 (exact shared contract, parent-before-child) | 30–60 |
| Total quads / triangles | 2,162 / 4,324 | Includes hidden modular bones |
| Visible rest quads / triangles | 2,120 / 4,240 | 1,800–3,600 quads |
| Texture atlas | 512x512 RGBA, binary alpha `{0, 255}` | 2,181 islands, `pad=1`, `max_y=352` |
| Opaque `#000000` / `#FFFFFF` texels | 0 / 0 | Verified in `build_aria.py` |
| UV utilization | 108,262 texels (41.3% used, 66.92% padded) | 0 UV overlaps |
| Median texel density | 64.0 px/block | 48–64 px/block (`default_ppu=4.0`; `3.0` on inner cap/lining faces) |
| Effective face resolution (`head_core.north`) | 48x48 px | `>= 32x32` px |
| Minimum solid dimension | 0.25 u (`sub_025_count = 0`) | `>= 0.25` u |
| Inverted quads / coplanar overlaps / detached parts | 0 / 0 / 0 | Also 0 coplanar overlaps inside hidden `throat_plain_clasp` and `prop_manual` |
| Expression entries | 11 (10 expressions + `blink_half`) | `default_expression = "gentle_smile"`; 10/10 distinct UV-rect pairs and pixels |
| Bounds (model units) | `[-7.304, 0.0, -3.669]` to `[7.304, 31.412, 4.743]` | Exact `minY = 0.0` (within `1e-4`) |
| Scaled height (`0.9375F`) | 1.841 blocks | Inside `[1.76, 1.89]` blocks; body/eye-line `+0.5 u` above Ember |

- **15-axis SAT pose-clipping audit (16 poses, 9 `CLIP_PAIRS`):** All 16 poses (`rest`, `hero_ref`, `idle`, `walk`, `run`, `jump`, `swim`, `sneak`, `sit`, `head_track`, `look_player`, `hold_item`, `combat`, `read_book`, `blink`, `wave`) report `{}` (zero overlaps above `0.05 u`), including `r_arm_vs_satchel`, `r_thigh_vs_satchel`, and `legs_vs_cloak_back`.
- **Determinism:** Independent rebuild of `aria_v2.{bbmodel,json,png}` reproduces the exact SHA-256 hashes above. Note that `build_aria.py` appends a trailing newline to `aria_v2.bbmodel` and `aria_v2.json` before syncing and validating.

## 4. Historical Wave 5 rig notes (before the Wave 6 idle shift)

| Bone | Parent | Default | Notes |
|---|---|---|---|
| `throat_star_clasp` | `cloak_collar` | ON | 3D faceted 4-point gold star clasp (matches `Aria-Trio.png` A) |
| `throat_plain_clasp` | `cloak_collar` | OFF | Beveled antique-brass diamond brooch (no star) |
| `prop_manual` | `left_hand` | OFF | 3-panel accordion-folded painted parchment map (green/tan terrain, blue river, red `X`) |
| `satchel` | `belt` | ON | Pivot `(3.20, 15.20, -0.05)`; large right-hip satchel + hollow octagonal rolled scroll |
| `braid_upper` / `braid_mid` / `braid_lower` | `chest` chain | ON | Pivots `(2.65, 23.25, 0.65)`, `(2.05, 21.75, -1.85)`, `(1.92, 19.85, -2.35)` |
| `cloak_hood` | `cloak_collar` | ON | Folded-back 3D hood resting behind collar/shoulders |
| `cape_shoulder_r` / `cape_shoulder_l` | `cloak_collar` | ON | Pivots `(±2.35, 22.05, 0.0)`; draped gold-trimmed shoulder capelet |
| `cloak_back_upper` / `cloak_back_lower` | `cloak_collar` chain | ON | Pivots `(0.0, 21.75, 1.85)` / `(0.0, 15.55, 2.85)`; hem at `Y ≈ 9.0 u` |
| `cloak_side_r` / `cloak_side_l` | `cloak_collar` | ON | Pivots `(±3.35, 21.25, 1.35)`; flared A-line side wings behind arms/satchel |

- **Exact `rest` pose (Blockbench ZYX degrees):**
  `{"right_upper_arm": {"rot": (0, 0, 26)}, "left_upper_arm": {"rot": (0, 0, -15)}, "cape_shoulder_r": {"rot": (0, 0, 8)}}`
- **Anchors & elbow pivot (Blockbench coords):**
  - `right_grip` (`right_hand`): `[3.92, 12.55, -0.35]`
  - `left_grip` (`left_hand`): `[-3.92, 12.55, -0.35]`
  - `right_forearm` pivot: `[3.92, 17.5, 0.05]` (same `(0, -4.95, -0.40)` delta to `right_grip` as Ember; bending `+90°` in `rx` places `right_grip` at `[3.92, 17.90, -4.90]`).
- **Recommended `RiggedCompanionModel` animation tuning (Blockbench degrees):**
  - `rAbduct`: `25.0F + 5.0F * moveAmt + 2.0F * runBlend` (idle `25°` with `12°` elbow bend clears the satchel and scroll; straight-arm `rest` needs `26°`; walk/run backswing uses `30–32°` to clear the scroll).
  - `lAbduct`: `-14.0F - 4.0F * moveAmt`.
  - `cape_shoulder_r/l`: sized cleanly around `~16°` arm abduction. Follow arm abduction smoothly via `rz = ±clamp((|armRz| - 16) * 0.8, 0, 48)` (for `wave` at `102°`, `rz = 48°`) and pitch via `rx = clamp(armRx * 0.35, -10, 28)` to avoid upper-sleeve poke-through.
  - `cloak_back_upper` / `cloak_back_lower`: `rx < 0` swings backward (`+Z`). Walk: `(-14°, -12°)`; run: `(-28°, -22°)`; airborne: `(-22°, -18°)`; swim: `(-18°, -12°)`; sneak: `(-6°, +6°)`; sit: `(-8°, -28°)`.
  - `cloak_side_r/l`: match `cloak_back_upper` `rx` (slightly softer, e.g. `0.9x`) and flare outward `rz = ±(5° * moveAmt + 5° * runBlend)` (`±10°` airborne, `±8°` sit).
  - `braid_upper` / `braid_mid` / `braid_lower`: keep `braid_upper` steady (or tiny `<= 3°` sway) so it stays anchored to the overlapping nape gather across `±35–40°` head turns. Swing `braid_mid` and `braid_lower` with `rx >= 0` (forward, never negative into the chest: `4–14°` when leaning/running/jumping) and `rz >= 0` (outward `+X`, `2–10°`).
  - `satchel`: `rz > 0` swings outward (`+X`); `2°` idle, `6°` walk, `12°` run, `14°` airborne, `10°` swim/sneak, `20°` sit (with `rx = -4°`), plus gentle `±6°` stride sway.
  - `read_book` / `prop_manual`: **no custom Java offset needed.** The 3 map panels are baked directly in `RiggedCompanionModel`'s existing `reading` pose frame (`left_upper_arm=(34, -18, -12)`, `left_forearm=(42, -16, 20)`, `left_hand=(-12, 0, 0)`, `prop_manual pos=(0.8, 0.5, -0.4) rot=(-18, 0, 0)`, `right_upper_arm=(32, 18, 18)`, `right_forearm=(44, 16, -22)`, `right_hand=(-18, 0, 0)`), with `cape_shoulder_r/l rx=10°` recommended. (In `aria_poses.py`, `waist` also leans `-3°`; at `waist=0°` the map simply pitches `3°` more level with the chest.)
  - Expressions: `serious` uses lowered steady brows (`y = -0.28, rz = ±6.5°`), narrowed lidded eyes with muted amber and no glint, and a flat calm mouth for a sharp contrast against `gentle_smile` and `happy`.

## 5. Visual Refinement Summary & Minor Watch-Items

- **Stage 2/3 clay passes:** Fixed upper-arm sleeve poke-through by rebuilding `cape_shoulder_r/l` as a smooth curved 8-panel shell and trimming the hidden upper sleeve; reshaped the rear hood into a tapered V-drape; sharpened the 4-point star clasp tips; widened/shifted the side braid outward to leave bright ivory shirt beside the clasp; raised `satchel` pivot to `(3.20, 15.20, -0.05)` and moved suspension straps outboard to clear `sit`; eliminated all 21 initial coplanar overlaps.
- **Pass 2 → Pass 3 textured refinement:** Replaced the concentric-square scroll with a true 8-wall tangent octagonal hollow tube (dark inner walls + recessed plug) and cleared the final `0.179 u` `rest` `r_arm_vs_satchel` clip (16/16 `{}`); slimmed and aligned the capelet stepped antique-gold trim so deep slate-navy stays dominant; simplified `throat_plain_clasp` to a pure beveled diamond brooch; flattened the outer eye-lash wing, brightened the golden-amber iris, smoothed `gentle_smile`, softened cheek warmth, and sharpened `serious` (less drowsy, more calculating); lifted trouser tonal contrast and softened strap/pocket stitching; filled minor rear-hair pockets; aligned the 3 `prop_manual` accordion-map hinges and shifted the map slightly forward/up over the cupped hands; tightened `aria_vs_reference.png` scale and added an `OPEN MAP (READ POSE)` tile to `aria_modular_options.png`.
- **Minor remaining watch-items (for lead / live-client review):**
  1. `RiggedCompanionModel` now wires the `cape_shoulder_r/l` follow rule alongside `throat_star_clasp` / `throat_plain_clasp`, `satchel`, `braid_*`, and `cloak_*` (see `reports/w5-3d-models/HANDOFF.md`); verify visually in live play that no upper-sleeve poke-through appears during `wave` or wide swings.
  2. In `aria_vs_reference.png` (`hero_ref`, `yaw = 22°`), the satchel sits slightly more edge-on than the 2D concept illustration's stylized perspective, and the right elbow slightly overlaps the front edge of the scroll top; both are fully unobstructed in `SATCHEL & SCROLL` (`aria_modular_options.png`).
  3. At `CompanionEquipmentScreen` preview scale, check horizontal margin for Aria's flared cloak (`X = ±7.304 u`, wider than Ember's `±6.078 u`), and verify live `ItemInHandLayer`, `DialogueCameraController`, sitting cloak drape, and Blockbench 4.10+ open/save on a graphical client.
