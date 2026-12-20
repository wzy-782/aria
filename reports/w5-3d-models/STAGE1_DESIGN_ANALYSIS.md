# Stage 1 — Reference & Design Analysis (Wave 5 High-Fidelity 3D Companions)

## 1. Authoritative Visual Reference & Scope

- **Authoritative target:** `narrative/art/Aria-Trio.png` (`1536×1024`, characters `A` Aria, `B` Ember, `C` Lyra), selected by the owner on 2026-12-20 ("keep the old illustration's design and raise the 3D model fidelity").
- **Canon alignment:** `narrative/characters/{aria,ember,lyra}/README.md` (line 41 of each) already documents `Aria-Trio.png` as the primary visual direction. The alternative palette/outfit text in the pasted redesign brief (honey-blonde Ember, burgundy-waistcoat Aria, jet-black/sage-dress Lyra) is **not** used. Aria's canon age (`27`), all correspondence under `narrative/correspondence/`, and `CompanionPersonaPrompt.java` remain untouched.
- **Pacing:** Ember (`B`) was built first as the visual-quality and pipeline benchmark; following owner approval on 2026-12-20, Aria (`A`) and Lyra (`C`) were completed on the same pipeline (see `reports/w5-3d-models/HANDOFF.md` for final trio stats and verification).
- **Legacy fallback:** `EmberCompanionModel`, `AriaHumanoidCompanionModel`, `ember_field.png`, `aria_companion.png`, `lyra_companion.png`, `reports/e-art/`, and `reports/w4-aria-lyra-skins/` stay intact and selectable via `-Daria.client.legacyModels=true` (and runtime override on `CompanionAppearanceResolver`).
- **Modular / owner-review items carried from `Aria-Trio.png`:**
  - All three figures wear a 4-point gold star clasp (from the retired v1 visual motif). On Ember, `left_strap_star_clasp` (default visible to match `Aria-Trio.png`) and `left_strap_plain_buckle` (default hidden) are separate modular bones so swapping requires zero remodeling.
  - Held props shown in `Aria-Trio.png` (Aria's folded map, Ember's glowing lantern, Lyra's floating cyan cube) are **not** permanently baked into hands so vanilla `ItemInHandLayer` renders real equipped tools, weapons, lanterns, and shields cleanly. Ember includes a hidden-by-default `prop_manual` bone (worn field manual with colored bookmarks) shown only in the `reading_book` pose when hands are empty, plus a compact optional `rear_manual_pouch` / `rear_pack` bone for the back.
  - Lyra's bent-tip deep-purple scholar hat and constellation cloak will be confirmed with the owner at the Ember checkpoint.

## 2. Measured Proportions (`Aria-Trio.png` B — Ember)

Measured on the `506×1024` crop of figure `B` (`y = 928` right boot sole to `y = 22` top of goggles/crown = `906 px`). Mapping `906 px → 31.2 u` (`29.0 px/u`, `16 u = 1 block`) at the existing `EMBER_RENDER_SCALE = 0.9375F` yields:
- Crown height `~30.4 u` → `1.78 blocks` (goggle top `~31.2 u` → `1.83 blocks`; shortest of the three).
- Planned trio heights at `0.9375F`: Ember `~1.78 b` crown, Aria `~1.82 b` crown, Lyra `~1.86 b` crown (excluding hat tip).
- Entity hitbox (`0.6 × 1.8` blocks, `eyeHeight = 1.62F`) is untouched. At `0.9375F`, Ember's visual eye center (`Y ≈ 25.2 u`) sits at `1.48 blocks`, directly above `DialogueCameraController`'s `1.38 block` framing target (`0.85 × 1.62`).
- `CompanionEquipmentScreen` preview (`54×72 px`, `PREVIEW_SCALE = 28`): `~51 px` tall × `~19 px` wide — fits with generous margin.

| Landmark | Crop `y` (px) | Model `Y` (u) | Width × Depth (u) | Notes |
|---|---:|---:|---|---|
| Boot sole & heel | 928–902 | 0.0–0.9 | 2.85 × 4.4 | Split heel + front tread sole with arch gap |
| Boot toe box & vamp | 902–840 | 0.9–3.0 | 2.65 × 4.2 | Stepped beveled toe cap, sloped instep |
| Boot ankle strap & buckle | 835–798 | 3.2–4.5 | 2.85 × 3.0 | 3D hollow square brass buckle on front/outer |
| Rolled pant cuff | 780–730 | 5.0–6.7 | 3.2 × 3.3 | Chunky cuffed charcoal overall hem |
| Knee pivot / patch / strap | 710–635 | 7.6 pivot | 2.65 × 2.75 | Right stepped grey patch; left angled leather strap + brass buckle |
| Crotch / hip pivot | 548 | 13.0 | 5.7 × 3.6 | Legs centered at `X = ±1.55` (`0.45 u` inner clearance) |
| Angled utility belt | 520–480 | 13.8–15.3 | 6.0 × 3.9 | Tilted low on right hip, high on left; big brass buckle, hanging brass square ring, right-hip tool pouch (`Y = 9.5–13.9`) |
| Waist (narrowest) | 448 | 16.3 | 4.8 × 3.1 | Subtle sculpted hourglass taper, overall waistband |
| Overall bib & chest | 450–350 | 16.3–19.8 | 5.6 × 3.5 | Bib `3.8 u` wide, 3D chest pocket with flap, subtle chest contour |
| Shoulders & scarf | 352–268 | 19.6–22.5 | 5.6 × 3.4 | Two-tier folded golden-amber V-neckerchief + rear knot/tails |
| Neck | 276–252 | 22.0–23.2 | 2.0 × 2.0 | Distinct slim neck (`~0.9 u` visible above scarf) |
| Bare head (`head_core`) | 252–75 | 23.0–29.0 | 5.6 × 5.2 | ~3.94 heads tall incl. hair; small sculpted ears at `X = ±2.95` |
| Eyes / brows / mouth | 230–148 | 23.7 / 25.1 / 26.3 | Face `5.6 × 6.0` | Dedicated `48×48` effective face resolution (`>= 32×32`) |
| Layered hair volume | 275–26 | 22.3–30.8 | ~11.2 × 8.8 | Fluffy, swept, multi-tier copper-red rotated voxel lock clusters |
| Brass goggles | 112–22 | 27.6–31.1 | 2×(`2.65×2.45×1.15`) | Tilted on forehead; recessed faceted cyan-teal lenses; dark strap + brass side brackets |
| Arms (shoulder→hand) | 305–580 | 21.1–11.6 | Sleeve `2.5`, cuff `3.05`, forearm `1.85` | Elbow `Y = 17.0`, wrist `Y = 13.6`, fingerless gloves + cuffed wrist wraps + thumb |

*Why this differs sharply from the legacy 61-cube model:* `Aria-Trio.png` is ~3.94 heads tall with a visible slim neck, sculpted `4.8 u` waist, `5.6 u` bare head surrounded by `~11.2 u` of airy layered hair, and `13 u` sleek legs — not vanilla's `8×8×8` head and `8×12×4` torso block.

## 3. Sampled & De-Lit Color Palette (Ember)

`Aria-Trio.png` has a warm parchment key-light cast (`bg = #F9DDBF`, `sclera = #F3D9C4`). Albedos are slightly neutralized and lifted (no baked directional shadows) so they remain crisp under Minecraft 1.21.1's `minecraft_mix_light` (`+Y = 1.00`, `-Z = 0.74`, `±X = 0.50`, `-Y = 0.40`).

| Material | Sampled Ref (lit/mid/dark) | De-lit Albedo Ramp (deep → mid → hi) | Surface Treatment |
|---|---|---|---|
| Skin | `#FDBC87` / `#CF8356` / `#864021` | `#C97E56`, `#E59E72`, `#F6BA90`, `#FCD0AC` | Clean soft clusters, warm cheek/chin/hairline occlusion, crisp warm-tan freckles (`#D88352`, `#C76F42`) |
| Eyes & brows | `#0F0805` / `#261009` / `#8E3211` / `#F3D9C4` | Lash `#180E0B`, iris `#2E140B`→`#6E2812`→`#B04A1E`, sclera `#F6ECE2`, brow `#5E2B19` | Grounded rectangular voxel eyes, thick upper lash wrapping outer corner, no oversized anime sparkle |
| Copper-red hair | `#8F341E` / `#792A19` / `#541E13` | `#4A1B12`, `#6B2718`, `#8E361E`, `#B04926`, `#C96033` | Bold faceted strand clusters, recessed dark roots, warm copper upper/tip edges |
| Brass / gold | `#EC9E40` / `#E7983D` / `#914E1A` | `#7A4618`, `#B37025`, `#DDA03F`, `#F2C261`, `#FAE096` | Crisp beveled metallic rim highlights, dark inner corner rivets/seams |
| Goggle glass | `#83C6B7` / `#68BCAD` / `#2B4E4F` | `#244F54`, `#387D80`, `#56B2AD`, `#86D6CC`, `#C4F0E8` | Stepped 4×3 diagonal faceted pixel-art glass sheen matching `ember_head.png` |
| Goggle strap | `#2E2426` | `#221D20`, `#342C30`, `#493F44` | Dark oiled leather with subtle stitch ticks & brass side sliders |
| Neckerchief | `#E07C19` / `#A24D0C` | `#9E4F0E`, `#CC7116`, `#EA9524`, `#F7B844` | Woven amber-gold cloth, crisp diagonal fold bands, stitched hem |
| Olive shirt | `#BC9E63` / `#9E8655` / `#77643F` | `#5F5537`, `#7D7149`, `#9B8E5E`, `#B5A672`, `#C7B884` | Chunky Hytale-style muted olive-khaki tonal clusters, subtle fold shading, tiny restrained cuff grease smudge |
| Charcoal overalls | `#433738` / `#352C2F` / `#634A49` | `#272226`, `#352E33`, `#453C41`, `#574C52`, patch `#6E5C5E`→`#806C6D` | Bold stepped denim/canvas tonal blocks, fine seam stitching, brass rivets, worn right-knee patch |
| Utility leather | `#723E2D` / `#663423` / `#241511` | `#331B14`, `#542C1F`, `#733E2B`, `#8F5239`, `#A8684A` | Warm chestnut-brown oiled leather, belt punch holes, stitched edges, slight edge wear |
| Gloves & boots | `#663C33` / `#593128` / `#48302D` | `#2B1B18`, `#422823`, `#5B372F`, `#75493D`, `#8E5C4D` | Slightly cooler/darker rugged brown leather, distinct dark tread sole (`#2A1E1C`–`#3D2C29`) |

## 4. Front / Side / Rear Construction Plan

### Ember (`B`, benchmark)
- **Front:** Matches `Aria-Trio.png` B directly — asymmetric swept center-and-side bangs framing forehead/brows, chunky tilted brass goggles, 2-tier golden-amber V-neckerchief, olive rolled-sleeve shirt, charcoal overall bib with 3D stitched chest pocket + small tucked brass ruler/pencil detail, right brass square buckle, left modular 4-point star clasp (or plain brass buckle), angled brown utility belt with front-left brass buckle, belt loops, right-front hanging brass square ring, right-hip 3D leather tool pouch (arched flap, 2 stitched gusset seams, brass square clasp), left-hip small flat utility pocket, stepped lighter-grey 3D-layered patch on right thigh/knee, angled brown leather strap + brass buckle on left thigh, chunky rolled pant cuffs, buckled ankle-strap boots with beveled toe box.
- **Side (left & right):** Distinct small ears peeking between flared front/temple hair locks and layered rear hair; dark goggle strap curving diagonally down/back across the hair with a small brass rectangular slider on each side; sculpted subtle chest/waist/hip S-profile; 3D rolled sleeve cuffs and fingerless glove cuffs; right-hip pouch with visible side gusset and recessed opening under the flap; left-hip slim pocket + thigh-strap brass buckle; boots showing distinct heel block, arch recess, and protruding beveled toe box.
- **Rear (original design consistent with `Aria-Trio.png` & canon):** Goggle strap meeting a small rear brass buckle tucked cleanly through the upper-back hair; 3-tier choppy/flared copper-red rear hair locks (crown, mid-flare, nape) with negative space; yellow neckerchief tied in a neat small rear knot with two short dangling tails; olive shirt back yoke & subtle vertical center pleat; **crossed charcoal overall straps** (with a small stitched leather/brass X-keeper and rear brass buttons) connecting into a shaped rear overall waistband; angled utility belt continuing around the back with belt loops, two stitched rear overall pockets, a compact **brass caliper / measuring-tool loop** on the rear-left belt, and a **modular optional `rear_pack` bone** (compact leather-and-canvas field roll/manual with 3 colored bookmark tabs, default `off` to preserve `Aria-Trio.png`'s clean silhouette, toggleable for owner review).

### Aria (`A`, planned Phase 2) & Lyra (`C`, planned Phase 2)
- **Aria:** Chestnut-brown wavy layered hair + thick articulated multi-segment side braid over right shoulder; warm amber-brown eyes, relaxed brows, composed reassuring smile (sharp shift to `serious`); deep navy hooded cloak (articulated rear/side panels + hood, gold geometric hem trim, modular throat clasp); ivory rolled-sleeve shirt; diagonal brown leather strap + large right-hip satchel with brass buckle and tucked parchment scroll; brown wrist wraps; dark-brown trousers; tall cuffed buckled riding boots.
- **Lyra:** Shoulder-length wavy silver-lavender layered hair; modular bent-tip deep-purple scholar hat with dark band and gold ornament; bright cyan-teal eyes, gentle understated smile; deep-purple articulated long cloak with teal inner lining and gold constellation/hem trim (modular throat clasp); cream tunic/shirt with rolled elbow sleeves, purple vest layer, brown belt + brass buckle, thick leather-bound book slung on right hip; dark plum-brown trousers/leggings; brown cuffed buckled boots.

## 5. Renderer Architecture Evaluation (§9)

| Option | Per-face UV & fractional 0.25 u cubes | Arbitrary 3-axis cube rotation | External mod dep / JAR impact | `ItemInHandLayer` & GUI preview | Verdict |
|---|---|---|---|---|---|
| Vanilla `ModelPart` (`CubeListBuilder`) | **No** — integer box-UV only; fractional cubes collapse or distort UVs at 48–64 px/block | Only via 1 extra `ModelPart` per rotated cube (high `PoseStack` & object overhead) | None | Native | Rejected for v2 (kept for legacy fallback) |
| GeckoLib (NeoForge 1.21.1) | Yes (Bedrock `.geo.json`) | Yes | Adds third-party Maven repo + external runtime mod or JiJ; requires network fetch & breaks single-JAR zero-dep design | Needs custom `GeoEntityRenderer` rewrite & layer adapter | Rejected (unnecessary dependency & rewrite) |
| **Custom pure-Java rigged-cuboid `HumanoidModel` subclass** | **Yes** — exact per-face UV, fractional coords, `512×512` atlas, UV-shifted expression strip | **Yes** — static cube rotations pre-baked into bone-local `float[]` arrays at load time | **None** (uses existing Gson + JOML + `VertexConsumer`) | Native (`MobRenderer` + `ItemInHandLayer` + `InventoryScreen.renderEntityInInventoryFollowsMouse`) | **Selected** |

Key runtime properties of the selected renderer:
- Source `.bbmodel` uses Blockbench `4.10` `model_format: "free"` (`box_uv: false`, `512×512`, embedded PNG matching `ember_v2.png` + relative path) so it opens directly in Desktop and Web Blockbench with no plugin.
- Compact runtime JSON (`assets/aria/entity_models/ember_v2.json`) is parsed once at renderer construction; all static cube rotations are pre-baked into flat `float[]` vertex/normal/UV buffers per bone, in Mojmap 1.21.1 coordinates via `T(x, y, z) = (-x, 24 - y, z)` (`det = +1`, preserving CCW winding) and Euler `ZYX` conjugation `(-rx, -ry, +rz)`.
- Single `RenderType.entityCutoutNoCull` draw pass, **zero** per-frame heap allocations during `renderToBuffer` (pre-allocated scratch `Matrix4f`/`Matrix3f`/`Vector3f`/`Quaternionf` arrays, no `PoseStack.pushPose()` churn per bone).
- All 10 facial expressions (`neutral`, `gentle_smile`, `happy`, `curious`, `concerned`, `surprised`, `sad`, `annoyed`, `serious`, `eyes_closed`) switch via UV-rect offsets on the `face_eyes` and `face_mouth` cutout planes (same `512×512` atlas, zero full-texture swap) plus animated 3D `brow_r`/`brow_l` bones, driven purely client-side from the existing 7 `CompanionMood` values, `blinkAmount`, `dialogueFocused`, `clientThinking`, `busyInCombat`, `hurtTime`, and health ratio.
- `translateToHand(HumanoidArm, PoseStack)` walks the live bone chain to the hand's `grip` anchor and cancels `ItemInHandLayer`'s fixed post-rotation offset `R * ((isLeft ? -1 : 1)/16, 0.125, -0.625) = ((isLeft ? 1 : -1)/16, 10/16, -2/16)` so held items sit precisely in the palm at every elbow/wrist/torso angle.
