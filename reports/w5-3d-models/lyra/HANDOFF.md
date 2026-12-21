# Lyra v2 — Wave 6 model handoff

## 1. Scope & Reference

- **Authoritative reference:** `narrative/art/Aria-Trio.png` figure `C` (Lyra), matching the owner-confirmed direction (keep the existing illustration's design and raise 3D fidelity; not the alternate jet-black/sage-dress text and not the legacy 64×64 skin).
- **Face:** The default eye measures 1.660 u through the iris including the lash, up from 1.147 u at the same 2.967 u pupil spacing. Short dipped lids frame warm whites and a dark-to-teal iris. The light streak is atlas color only. Warm cheeks, a clear nose area and a small smile keep the expression quiet.
- **Silhouette:** Broad silver-lavender ribbons meet over a complete crown. Nine sloping/flat brim panels replace the fine stairs, with a folded tip and faceted gold stars. The tapered inner mantle moves with the arm above the cream cuffs. The book now clears the seated thigh in the pose audit.
- **Style & pipeline:** Built on the shared `reports/w5-3d-models/tools/` pipeline with no changes to `tools/`, `ember/`, `aria/`, Java sources, `narrative/`, or `STATUS.md`. Reuses the pure-Java `RiggedCompanionModel` runtime JSON contract (`format_version: 1`, single 512×512 RGBA atlas, zero external dependencies).
- **Unbaked prop:** The floating cyan cube in `Aria-Trio.png` C is **not** baked into the model so vanilla `ItemInHandLayer` renders equipped items cleanly. A hidden-by-default open leather-bound notebook (`prop_manual`, cream pages with ink notes and a small star-chart sketch) is shown only in `read_book`.
- **Verification boundary:** All renders and checks in this directory are **offline** (Python + C++ software rasterizer from `lyra_v2.bbmodel`). They are **not** live in-game screenshots and do not prove live graphical client rendering. Java integration, Gradle/JUnit/GameTest runs, and Java `VertexConsumer` parity verification are run by the lead.

## 2. Deliverables & Asset Hashes

| Artifact | Path | Size (bytes) | SHA-256 |
|---|---|---:|---|
| Editable Blockbench source (4.10, `free`, `box_uv: false`, embedded PNG) | `reports/w5-3d-models/lyra/model/lyra_v2.bbmodel` | 284,236 | `1df6c671a9d21a65612b83708511014b5d1d277b3adc48507445f58cb98d1a45` |
| Runtime JSON mesh (synced byte-identically to `mod/src/main/resources/assets/aria/entity_models/lyra_v2.json`) | `reports/w5-3d-models/lyra/model/lyra_v2.json` | 107,755 | `ed3101400db0c99c531872c224d5a5c485cac896979ea4293a0bfb677fb96e40` |
| Original 512×512 RGBA atlas (synced byte-identically to `mod/src/main/resources/assets/aria/textures/entity/lyra_v2.png`) | `reports/w5-3d-models/lyra/textures/lyra_v2.png` | 28,108 | `2d83b103c97f4f3c7ec4a84aad798517fcdda4ef5467776c00159f2b5fbb3e82` |

- **Scripts:** `lyra_geometry.py`, `lyra_textures.py`, `lyra_poses.py`, `lyra_render_suite.py`, `build_lyra.py`.
- **Validation report:** `reports/w5-3d-models/lyra/validation_report.json` (`passed: true`, `errors: []`, `warnings: []`).
- **Offline renders (`reports/w5-3d-models/lyra/renders/`, 16 Python-generated PNGs; Java parity is separate):**
  - Individual views: `lyra_ortho_front.png`, `lyra_ortho_rear.png`, `lyra_ortho_left.png`, `lyra_ortho_right.png`, `lyra_3q_front.png`, `lyra_3q_rear.png`.
  - Sheets: `lyra_vs_reference.png`, `lyra_turnaround_sheet.png`, `lyra_face_closeup.png`, `lyra_hair_closeup.png` (hat-ON and hat-OFF crown views), `lyra_untextured_clay.png`, `lyra_stage2_blockout_sheet.png`, `lyra_expressions_sheet.png`, `lyra_poses_sheet.png`, `lyra_modular_options.png` (hat ON/OFF and star/plain clasps), `lyra_distance_2_6_12.png` (FOV 70, no SSAA, nearest-neighbor, 540p 1:1 + 3×/4× zoom).

### Rebuild (offline)

```bash
python3 -B reports/w5-3d-models/lyra/build_lyra.py --stage clay
python3 -B reports/w5-3d-models/lyra/build_lyra.py --stage full --sync-mod --ssaa 3
```

## 3. Geometry, UV & Validation Stats

From `validation_report.json` (plus deterministic rebuild and contract checks):

| Metric | Value | Target / Note |
|---|---|---|
| Elements | 368 (366 solid cuboids + 2 overlay planes) | 300–600 |
| Bones | 51 (parent-before-child; all rest rotations `0`) | 30–60 |
| Total quads / triangles | 2,198 / 4,396 | Includes hidden modular bones |
| Visible rest quads / triangles | 2,102 / 4,204 | 1,800–3,600 quads |
| Texture atlas | 512×512 RGBA (2,217 islands, `pad=1`, `max_y=416`) | Binary alpha; 0 `#000000`, 0 `#FFFFFF` opaque texels |
| UV utilization | 131,553 texels (50.18% used, 78.33% padded) | 0 UV overlaps |
| Median texel density | 63.5 px/block | 48–64 px/block; 9.0 ppu on the main constellation panel |
| Effective face resolution | 48×48 px (`head_core.north`) | `face_eyes` 56×21, `face_mouth` 28×12 |
| Minimum solid dimension | 0.25 u (`sub_025_count = 0`) | `>= 0.25 u` |
| Inverted / coplanar / detached | 0 / 0 / 0 | Checked with both hat and clasp options |
| Expressions | 11 (10 expressions + `blink_half`) | 10 distinct `(eyes, mouth)` UV pairs; 4 distinct happy/blink/closed states |
| Bounds (model units, hat ON) | `[-7.144, 0.0, -5.966]` to `[7.320, 33.716, 6.524]` | Exact `minY = 0.0` |
| Hat brim X span | `[-7.144, 7.320]` (`14.464 u` wide) | 13.6–14.6 u |
| Hat-ON height (`0.9375F`) | `33.716 u` → `1.976 blocks` | Rest height below 2 blocks |
| Hat-OFF height (`0.9375F`) | `31.452 u` → `1.843 blocks` | Complete crown |
| Hair-in-hat poke check | 0 corners/face-centers outside hat | Additional surface samples above the brim seat: 866 per head/hair box in 16 poses, 48,602 at rest, none exposed |

- **15-axis SAT audit:** All 16 offline poses report `{}` for the configured pairs. A separate check of all four hat/clasp combinations, including hair vs. arms/hands/manual, found no penetration above 0.05 u. The checks sample poses, not every animation frame or every pair of layered cloth panels.
- **Rig:** All 51 bone definitions, grip anchors and expression names match `a277aa0`. Both grip transforms were checked at rest and at a 90° elbow bend. Inspected clay and textured renders with the hat on and off.
- **Determinism & parity:** Rebuilding with `--stage full --no-render` reproduced identical SHA-256 hashes for `lyra_v2.bbmodel`, `lyra_v2.json`, and `lyra_v2.png`; `cmp` confirmed byte-identical copies under `mod/src/main/resources/assets/aria/`.

## 4. Modular Bones & Rig Integration Notes

| Bone | Parent | Default | Notes |
|---|---|---|---|
| `scholar_hat` | `head` | ON | Broad nine-panel brim, folded crown and octagonal band |
| `hat_tip` | `scholar_hat` | ON | Articulated bent, drooping S-curved tip (hides with `scholar_hat`) |
| `hat_star_clasp` | `scholar_hat` | ON | 3D 4-point gold star on front-right hatband |
| `hat_plain_buckle` | `scholar_hat` | OFF | 3D hollow brass buckle with prong (swap with `hat_star_clasp`) |
| `throat_star_clasp` | `cloak_collar` | ON | 3D 4-point gold star at front capelet V |
| `throat_plain_clasp` | `cloak_collar` | OFF | 3D hollow brass buckle (swap with `throat_star_clasp`) |
| `prop_manual` | `left_hand` | OFF | Open leather notebook; shown only in `read_book` |

- Optional `hair_crown_tuft` is intentionally omitted so the finished hair crown stays static on `hair_base` and cannot sway through `scholar_hat`. Optional `cloak_hood` is included as the draped rear cowl.
- **Anchors & key pivots (Blockbench coords):** `right_grip = (3.82, 12.45, -0.35)` on `right_hand`, `left_grip = (-3.82, 12.45, -0.35)` on `left_hand`, `right_forearm = (3.82, 17.55, 0.05)` (`+90°` `rx` elbow bend maps `right_grip` to `(3.82, 17.95, -5.05)`), `pelvis = 13.9`, `waist = 16.6`, `chest = 18.2`, `neck = 22.8`, `head = 23.9`.
- **Exact `rest` pose (`lyra_poses.py`):** `right_upper_arm: (0, 0, 15)`, `left_upper_arm: (0, 0, -13)`, `cloak_side_r: (-2, 0, 2)`, `cloak_side_l: (-2, 0, -2)`.
- **Recommended `RiggedCompanionModel` tuning:**
  - `rAbduct ≈ 15°` (idle/rest; `18–23°` in walk/run/sneak/sit to clear `hip_book`), `lAbduct ≈ -13°`.
  - `wave`: `right_upper_arm` `rot = (16, 0, 84)`, `right_forearm` `rot = (16, 0, 52)`, plus `cape_shoulder_r` `rz = +28°`. Mirror for left wave.
  - `swim`: cap raised forward stroke around `rx = 126°, ry = -12°, rz = -36°` (with `cape_shoulder_r` `(10, 0, 22)`) to stay clear of the wide tilted brim.
  - `cloak_back_upper` / `cloak_back_lower`: `rx < 0` swings backward (`-2°` idle, `-16°/-12°` walk, `-36°/-22°` run, `-26°/-16°` jump, `-10°/-24°` sit).
  - `cloak_side_r` / `cloak_side_l`: `rx < 0` swings backward, `rz > 0` (right) / `rz < 0` (left) flares outward (`(-2, 0, ±2)` rest, `(-3, 0, ±3)` idle, `(-18, 0, 8)` / `(-14, 0, -7)` walk, `(-32, 0, 12)` / `(-28, 0, -12)` run). In `hero_ref` only, `cloak_side_r` uses `pos = (-0.50, -0.10, -0.95), rot = (2, 62, 9)` to drape over the tucked right arm.
  - `cape_shoulder_r` / `cape_shoulder_l`: lift gently with raised arms (`rz = ±12–18°` jump/combat, `±22–28°` swim/wave).
  - `hip_book`: `rx > 0` swings forward, `rz > 0` outward (`(22, 0, 10)` walk, `(40, 0, 14)` run, `(36, 0, 14)` sneak, `(90, 0, 20)` sit).
  - `tunic_front_r` / `tunic_front_l` / `tunic_back`: track thigh pitch (`+24°/+42°/+76°` front on walk/run/sit; `-18°/-34°` back on walk/run).
  - `hat_tip`: subtle trailing lag (`rx = -6°..-14°`, `rz = +2°..+12°`).
  - `read_book`: `prop_manual` uses the exact same offset from `left_hand` and same pose (`pos = (0.8, 0.5, -0.4), rot = (-18, 0, 0)`) as Ember; `head rx = -14°` (vs Ember's `-18°`) keeps her eyes slightly more readable under the hat brim.

## 5. Pending Lead & Live-Client Checks

1. Lead: rerun the Java mesh/grip tests and regenerate `lyra_java_parity.png` from the Java vertex dump and the trio sheet. The prior parity image is not evidence for this revision.
2. Live client and Blockbench GUI were not run. Check the two hat modes, held items, shoulder and book clearance in motion, dialogue/preview framing, low doorways and seats. At 12 blocks the offline 540p view resolves the silhouette better than the iris or smile.
