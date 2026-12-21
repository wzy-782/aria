"""Ember v2 high-fidelity voxel companion geometry (referencing narrative/art/Aria-Trio.png B).

Every cube is tagged stage="blockout" (Stage 2 primary silhouette) or stage="detail" (Stage 3 full
layered geometry). Coordinate system: Blockbench Generic Model (+Y up, -Z front, +X char right).
"""
from __future__ import annotations

import math
from model_core import ModelBuilder, rot_matrix_zyx
import numpy as np

# Material base tints used for Stage 2/3 tinted-clay inspection (not the final pixel-art atlas).
MAT_TINTS: dict[str, tuple[float, float, float]] = {
    "skin": (0.96, 0.75, 0.59),
    "skin_neck": (0.86, 0.62, 0.46),
    "skin_ear": (0.92, 0.69, 0.53),
    "brow": (0.37, 0.17, 0.10),
    "hair": (0.68, 0.25, 0.13),
    "hair_inner": (0.33, 0.12, 0.08),
    "hair_hi": (0.78, 0.31, 0.15),
    "brass": (0.88, 0.65, 0.27),
    "gold_star": (0.95, 0.78, 0.39),
    "brass_dark": (0.52, 0.31, 0.12),
    "lens": (0.42, 0.76, 0.73),
    "goggle_strap": (0.21, 0.18, 0.20),
    "scarf": (0.92, 0.59, 0.15),
    "shirt": (0.63, 0.58, 0.39),
    "shirt_cuff": (0.70, 0.65, 0.44),
    "shirt_dark": (0.32, 0.29, 0.20),
    "overall": (0.27, 0.23, 0.26),
    "overall_cuff": (0.30, 0.26, 0.29),
    "overall_patch": (0.48, 0.40, 0.41),
    "leather": (0.47, 0.26, 0.18),
    "leather_hi": (0.56, 0.33, 0.23),
    "leather_dark": (0.22, 0.12, 0.09),
    "glove": (0.37, 0.22, 0.18),
    "boot": (0.39, 0.24, 0.20),
    "boot_sole": (0.24, 0.17, 0.16),
    "book_cover": (0.42, 0.24, 0.16),
    "book_pages": (0.90, 0.84, 0.72),
    "tab_amber": (0.88, 0.58, 0.18),
    "tab_teal": (0.30, 0.62, 0.60),
    "tab_rust": (0.72, 0.28, 0.18),
    "canvas": (0.58, 0.53, 0.39),
    "face_overlay": (0.96, 0.75, 0.59),
}

EXPRESSION_NAMES = (
    "neutral",
    "gentle_smile",
    "happy",
    "curious",
    "concerned",
    "surprised",
    "sad",
    "annoyed",
    "serious",
    "eyes_closed",
)

EYE_SPRITE_PX = (56, 18)
MOUTH_SPRITE_PX = (28, 12)
FACE_BASE_PX = (48, 48)


def _add_local_box(
    mb: ModelBuilder,
    name: str,
    bone: str,
    frame_origin: tuple[float, float, float],
    frame_rot: tuple[float, float, float],
    local_frm: tuple[float, float, float],
    local_to: tuple[float, float, float],
    **kwargs,
):
    """Places a cube defined in a rotated frame (sharing frame_origin and frame_rot)."""
    ox, oy, oz = frame_origin
    frm = (ox + local_frm[0], oy + local_frm[1], oz + local_frm[2])
    to = (ox + local_to[0], oy + local_to[1], oz + local_to[2])
    return mb.add_cube(name, bone, frm, to, origin=frame_origin, rot=frame_rot, **kwargs)


def _add_local_pos(frame_origin, frame_rot, local_pt):
    R = rot_matrix_zyx(frame_rot)
    p = np.array(frame_origin, dtype=np.float64) + R @ np.array(local_pt, dtype=np.float64)
    return (float(p[0]), float(p[1]), float(p[2]))


def _build_skeleton(mb: ModelBuilder) -> None:
    mb.add_bone("root", None, (0.0, 0.0, 0.0), color=0)
    mb.add_bone("pelvis", "root", (0.0, 13.2, 0.0), color=1)

    # Belt & hip accessories
    mb.add_bone("belt", "pelvis", (0.0, 14.55, 0.0), color=2)
    mb.add_bone("tool_pouch", "belt", (3.25, 13.9, -0.25), color=2)
    mb.add_bone("belt_ring", "belt", (1.35, 13.75, -2.02), color=3)
    mb.add_bone("belt_caliper", "belt", (-1.55, 14.8, 2.02), color=3)
    mb.add_bone("rear_pack", "pelvis", (0.0, 15.6, 2.05), visible=False, color=2)

    # Spine & torso
    mb.add_bone("waist", "pelvis", (0.0, 15.9, 0.0), color=1)
    mb.add_bone("chest", "waist", (0.0, 17.5, 0.0), color=4)
    mb.add_bone("overall_bib", "chest", (0.0, 17.5, -1.65), color=1)
    mb.add_bone("left_strap_star_clasp", "overall_bib", (-1.42, 19.82, -2.05), visible=True, color=3)
    mb.add_bone("left_strap_plain_buckle", "overall_bib", (-1.42, 19.90, -2.02), visible=False, color=3)

    # Neckerchief
    mb.add_bone("scarf", "chest", (0.0, 22.0, 0.0), color=3)
    mb.add_bone("scarf_front", "scarf", (0.0, 21.65, -1.45), color=3)
    mb.add_bone("scarf_tail_r", "scarf", (0.35, 21.6, 1.70), color=3)
    mb.add_bone("scarf_tail_l", "scarf", (-0.35, 21.6, 1.70), color=3)

    # Neck, head, face, goggles, hair
    mb.add_bone("neck", "chest", (0.0, 22.0, 0.05), color=5)
    mb.add_bone("head", "neck", (0.0, 23.1, 0.0), color=5)
    mb.add_bone("brow_r", "head", (1.42, 26.32, -2.60), color=6)
    mb.add_bone("brow_l", "head", (-1.42, 26.32, -2.60), color=6)
    mb.add_bone("face_expr", "head", (0.0, 24.9, -2.60), color=5)
    mb.add_bone("goggles", "head", (0.0, 29.1, -2.45), color=3)

    mb.add_bone("hair_base", "head", (0.0, 26.5, 0.1), color=6)
    mb.add_bone("hair_crown_tuft", "hair_base", (0.0, 29.8, -0.2), color=6)
    mb.add_bone("hair_bang_c", "hair_base", (-0.25, 28.1, -2.70), color=6)
    mb.add_bone("hair_bang_r", "hair_base", (1.35, 28.0, -2.65), color=6)
    mb.add_bone("hair_bang_l", "hair_base", (-1.45, 28.0, -2.65), color=6)
    mb.add_bone("hair_side_r", "hair_base", (2.95, 26.3, -1.6), color=6)
    mb.add_bone("hair_side_l", "hair_base", (-2.95, 26.3, -1.6), color=6)
    mb.add_bone("hair_flare_r", "hair_base", (3.05, 26.6, 0.8), color=6)
    mb.add_bone("hair_flare_l", "hair_base", (-3.05, 26.6, 0.8), color=6)
    mb.add_bone("hair_back_upper", "hair_base", (0.0, 28.6, 2.65), color=6)
    mb.add_bone("hair_back_lower", "hair_base", (0.0, 25.4, 2.65), color=6)

    # Arms (articulated shoulder -> elbow -> wrist)
    mb.add_bone("right_upper_arm", "chest", (3.30, 21.05, 0.05), color=4)
    mb.add_bone("right_forearm", "right_upper_arm", (3.92, 17.00, 0.05), color=5)
    mb.add_bone("right_hand", "right_forearm", (3.92, 13.65, 0.05), color=2)

    mb.add_bone("left_upper_arm", "chest", (-3.30, 21.05, 0.05), color=4)
    mb.add_bone("left_forearm", "left_upper_arm", (-3.92, 17.00, 0.05), color=5)
    mb.add_bone("left_hand", "left_forearm", (-3.92, 13.65, 0.05), color=2)
    mb.add_bone("prop_manual", "left_hand", (-3.92, 12.2, -0.8), visible=False, color=2)

    # Legs (articulated hip -> knee -> ankle; ±1.62 keeps rolled pant cuffs cleanly separated)
    mb.add_bone("right_thigh", "pelvis", (1.62, 13.0, 0.0), color=1)
    mb.add_bone("right_shin", "right_thigh", (1.62, 7.6, 0.0), color=1)
    mb.add_bone("right_foot", "right_shin", (1.62, 2.4, 0.0), color=2)

    mb.add_bone("left_thigh", "pelvis", (-1.62, 13.0, 0.0), color=1)
    mb.add_bone("left_shin", "left_thigh", (-1.62, 7.6, 0.0), color=1)
    mb.add_bone("left_foot", "left_shin", (-1.62, 2.4, 0.0), color=2)

    # Held-item grip anchors (in Blockbench rest-world coords, attached to hand bones)
    mb.add_anchor("right_grip", "right_hand", (3.92, 12.05, -0.35))
    mb.add_anchor("left_grip", "left_hand", (-3.92, 12.05, -0.35))


def _build_head_and_face(mb: ModelBuilder) -> None:
    # Slim visible neck
    mb.add_cube("neck_core", "neck", (-0.98, 21.45, -0.90), (0.98, 23.45, 1.00),
                mat="skin_neck", stage="blockout", face_tags={"north": "neck_front"})

    # Crisp Hytale-like cuboid head (5.7 W x 5.9 H x 5.15 D)
    mb.add_cube(
        "head_core", "head",
        (-2.85, 23.0, -2.60), (2.85, 28.9, 2.55),
        mat="skin",
        face_px={"north": FACE_BASE_PX},
        face_mats={"up": "hair_inner", "south": "hair_inner"},
        face_tags={"north": "face_base", "east": "head_side_r", "west": "head_side_l", "down": "chin_under"},
        stage="blockout",
    )

    # Small sculpted ears peeking between cheek lock and side-rear hair
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        cx = sgn * 3.12
        mb.add_box_c(f"ear_{side}", "head", (cx, 24.70, -0.25), (0.68, 1.54, 1.15),
                     rot=(0.0, -sgn * 8.0, sgn * 3.0), mat="skin_ear",
                     face_tags={"east" if sgn > 0 else "west": "ear_outer"}, stage="blockout")
        mb.add_box_c(f"ear_rim_{side}", "head", (sgn * 3.28, 25.23, -0.22), (0.44, 0.38, 0.98),
                     rot=(0.0, -sgn * 8.0, sgn * 3.0), mat="skin_ear", shade_bias=0.04, stage="detail")

    # 3D expressive eyebrows (2 subtly tapered segments each; tucked into forehead so ~0.13u proud)
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        bn = f"brow_{side}"
        mb.add_box_c(f"brow_{side}_in", bn, (sgn * 1.16, 26.44, -2.60), (1.17, 0.35, 0.26),
                     rot=(0.0, 0.0, sgn * 7.0), mat="brow", no_shadow=True, stage="detail")
        mb.add_box_c(f"brow_{side}_out", bn, (sgn * 1.99, 26.48, -2.58), (0.65, 0.26, 0.25),
                     rot=(0.0, 0.0, -sgn * 3.0), mat="brow", no_shadow=True, stage="detail")

    # Independent UV-switched cutout expression planes (same 512x512 atlas, 0.06u proud -> zero z-fight)
    mb.add_plane_north(
        "face_eyes", "face_expr",
        -2.76, 24.38, 2.76, 26.16, -2.66,
        px=EYE_SPRITE_PX, uv_slot="eyes", tag="eyes:gentle_smile", stage="detail",
    )
    mb.add_plane_north(
        "face_mouth", "face_expr",
        -1.25, 23.33, 1.25, 24.29, -2.66,
        px=MOUTH_SPRITE_PX, uv_slot="mouth", tag="mouth:gentle_smile", stage="detail",
    )


def _build_goggles(mb: ModelBuilder) -> None:
    """Chunky beveled brass square goggles with recessed faceted teal lenses & wrapped leather strap."""
    # Two lens cups tilted back onto the forehead & slightly wrapped outward
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        fo = (sgn * 1.82, 29.46, -2.68)
        fr = (21.0, -sgn * 7.5, -sgn * 1.5)
        w, h, d = 2.90, 2.58, 1.24
        bar = 0.43
        hw, hh, hd = w * 0.5, h * 0.5, d * 0.5
        # Solid blockout cup (used as dark recessed backing in detail mode, full box in blockout? Keep backing!)
        _add_local_box(mb, f"goggle_{side}_back", "goggles", fo, fr,
                       (-hw + 0.16, -hh + 0.16, 0.02), (hw - 0.16, hh - 0.16, hd),
                       mat="brass_dark", stage="blockout")
        # 4 chunky brass frame bars with slight notched-corner feel (top/bot slightly narrower than outer bevel)
        _add_local_box(mb, f"goggle_{side}_top", "goggles", fo, fr,
                       (-hw + 0.08, hh - bar, -hd), (hw - 0.08, hh, hd - 0.08),
                       mat="brass", shade_bias=0.09, stage="blockout")
        _add_local_box(mb, f"goggle_{side}_bot", "goggles", fo, fr,
                       (-hw + 0.08, -hh, -hd), (hw - 0.08, -hh + bar, hd - 0.08),
                       mat="brass", shade_bias=-0.03, stage="blockout")
        _add_local_box(mb, f"goggle_{side}_l", "goggles", fo, fr,
                       (-hw, -hh + bar - 0.02, -hd + 0.03), (-hw + bar, hh - bar + 0.02, hd - 0.10),
                       mat="brass", shade_bias=0.02, stage="blockout")
        _add_local_box(mb, f"goggle_{side}_r", "goggles", fo, fr,
                       (hw - bar, -hh + bar - 0.02, -hd + 0.03), (hw, hh - bar + 0.02, hd - 0.10),
                       mat="brass", shade_bias=0.02, stage="blockout")
        # Subtle recessed dark-brass inner bezel (0.25u tall, 0.03u clear of lens east/west -> 0 z-fight)
        _add_local_box(mb, f"goggle_{side}_in_top", "goggles", fo, fr,
                       (-hw + bar + 0.06, hh - bar - 0.12, -hd + 0.24), (hw - bar - 0.06, hh - bar + 0.13, -0.02),
                       mat="brass_dark", stage="detail")
        _add_local_box(mb, f"goggle_{side}_in_bot", "goggles", fo, fr,
                       (-hw + bar + 0.06, -hh + bar - 0.13, -hd + 0.24), (hw - bar - 0.06, -hh + bar + 0.12, -0.02),
                       mat="brass_dark", stage="detail")
        # Recessed faceted cyan-teal glass lens (high-res crisp 16x12 pixel-art facet)
        _add_local_box(mb, f"goggle_{side}_lens", "goggles", fo, fr,
                       (-hw + bar + 0.02, -hh + bar + 0.02, -0.22), (hw - bar - 0.02, hh - bar - 0.02, 0.04),
                       mat="lens", face_px={"north": (16, 12)}, face_tags={"north": "goggle_lens"},
                       stage="blockout")
        # Outer dark-brass hinge lug connecting frame to leather strap
        if sgn > 0:
            _add_local_box(mb, f"goggle_{side}_lug", "goggles", fo, fr,
                           (hw - 0.02, -0.62, -0.18), (hw + 0.44, 0.58, hd - 0.04),
                           mat="brass_dark", shade_bias=0.05, stage="detail")
        else:
            _add_local_box(mb, f"goggle_{side}_lug", "goggles", fo, fr,
                           (-hw - 0.44, -0.62, -0.18), (-hw + 0.02, 0.58, hd - 0.04),
                           mat="brass_dark", shade_bias=0.05, stage="detail")

    # Clean dark-leather center bridge (matches ember_head.png)
    mb.add_box_c("goggle_bridge", "goggles", (0.0, 29.42, -2.76), (1.16, 1.04, 0.86),
                 rot=(21.0, 0.0, 0.0), mat="goggle_strap", stage="blockout")

    # Follow the downward path from each hinge to the nape. Positive X
    # rotation lowers the rear (+Z) end of a side strap in Blockbench.
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"goggle_strap_{side}_0", "goggles",
                     (sgn * 3.58, 28.78, -1.50), (0.54, 1.02, 2.28),
                     rot=(29.5, sgn * 23.0, 0.0), mat="goggle_strap", stage="detail")
        mb.add_box_c(f"goggle_strap_{side}_1", "goggles",
                     (sgn * 3.96, 27.93, 0.20), (0.50, 1.00, 1.98),
                     rot=(20.5, sgn * 2.0, 0.0), mat="goggle_strap", stage="detail")
        mb.add_box_c(f"goggle_strap_{side}_2", "goggles",
                     (sgn * 3.76, 27.43, 1.99), (0.48, 0.95, 2.16),
                     rot=(11.0, -sgn * 14.0, 0.0), mat="goggle_strap", stage="detail")
        mb.add_box_c(f"goggle_strap_{side}_3", "goggles",
                     (sgn * 2.55, 27.21, 3.28), (2.26, 0.91, 0.46),
                     rot=(0.0, sgn * 20.0, sgn * 2.0), mat="goggle_strap", stage="detail")
        mb.add_box_c(f"goggle_slider_{side}", "goggles",
                     (sgn * 4.16, 28.03, -0.05), (0.34, 1.12, 0.88),
                     rot=(20.5, sgn * 2.0, 0.0), mat="brass",
                     face_tags={"east" if sgn > 0 else "west": "brass_slider"}, stage="detail")

    # Rear strap band + brass adjuster buckle (flush against rear hair, crisp continuous band)
    mb.add_box_c("goggle_strap_back", "goggles", (0.0, 27.18, 3.60), (3.42, 0.90, 0.46),
                 mat="goggle_strap", stage="detail")
    mb.add_hollow_buckle("goggle_back_buckle", "goggles", (0.0, 27.18, 3.82),
                         1.18, 1.14, 0.30, 0.25, mat="brass", stage="detail")


def _build_hair(mb: ModelBuilder) -> None:
    """Layered, fluffy, energetic copper-red voxel hair matching Aria-Trio.png B from all 360 degrees."""
    # Inner dark-auburn core / skull cap
    mb.add_cube("hair_cap_top", "hair_base", (-3.15, 28.35, -2.35), (3.15, 29.85, 2.85),
                mat="hair_inner", shade_bias=-0.05, stage="blockout")
    mb.add_cube("hair_cap_dome", "hair_base", (-2.65, 29.55, -1.65), (2.65, 30.48, 2.35),
                mat="hair", shade_bias=0.04, stage="blockout")
    mb.add_cube("hair_cap_back", "hair_base", (-3.18, 23.44, 0.65), (3.18, 28.95, 3.22),
                mat="hair_inner", shade_bias=-0.12, stage="blockout")
    mb.add_cube("hair_cap_side_r", "hair_base", (2.55, 25.45, -2.15), (3.42, 28.88, 2.65),
                mat="hair_inner", shade_bias=-0.08, stage="blockout")
    mb.add_cube("hair_cap_side_l", "hair_base", (-3.42, 25.45, -2.15), (-2.55, 28.88, 2.65),
                mat="hair_inner", shade_bias=-0.08, stage="blockout")
    mb.add_cube("hair_cap_nape", "hair_base", (-2.55, 23.36, 2.15), (2.55, 24.45, 3.32),
                mat="hair_inner", shade_bias=-0.18, stage="blockout")
    # Dark hairline bar tucked high under the goggles (leaves bright open forehead & brows below y=27.8!)
    mb.add_box_c("hair_line_front", "hair_base", (0.0, 28.28, -2.42), (5.95, 0.88, 0.92),
                 rot=(8.0, 0.0, 0.0), mat="hair_inner", shade_bias=-0.10, stage="blockout")

    # Sculpted crown ridges above the goggle strap
    crown_slabs = [
        ("crown_r1", (1.65, 30.25, -0.35), (1.75, 0.92, 3.15), (-6.0, 5.0, -14.0), 0.08),
        ("crown_l1", (-1.55, 30.32, -0.30), (1.80, 0.94, 3.10), (-5.0, -6.0, 13.0), 0.09),
        ("crown_c", (0.05, 30.48, 0.15), (1.55, 0.88, 3.45), (-8.0, 2.0, -2.0), 0.12),
        ("crown_r2", (2.82, 29.45, 0.25), (1.42, 1.25, 3.65), (-8.0, 6.0, -28.0), 0.04),
        ("crown_l2", (-2.80, 29.48, 0.30), (1.42, 1.25, 3.60), (-7.0, -6.0, 27.0), 0.04),
        ("crown_back_r", (1.48, 29.65, 2.25), (1.95, 1.35, 1.85), (-32.0, 8.0, -10.0), 0.05),
        ("crown_back_l", (-1.45, 29.68, 2.22), (1.95, 1.35, 1.85), (-30.0, -8.0, 10.0), 0.05),
        ("crown_back_c", (0.0, 29.85, 2.38), (1.65, 1.25, 1.75), (-34.0, 0.0, 2.0), 0.07),
        # Side-upper puffs sitting right behind/above the diagonal goggle strap
        ("crown_puff_r", (3.32, 28.68, 1.25), (1.18, 1.38, 2.25), (-12.0, 10.0, -20.0), 0.02),
        ("crown_puff_l", (-3.30, 28.72, 1.22), (1.18, 1.38, 2.25), (-12.0, -10.0, 20.0), 0.02),
    ]
    for nm, ctr, sz, rot, bias in crown_slabs:
        mb.add_box_c(nm, "hair_base", ctr, sz, rot=rot, mat="hair", shade_bias=bias, stage="detail")

    # Small sleek crown tufts peeking right behind the goggle rims (blended smoothly into crown)
    mb.add_box_c("tuft_top_r", "hair_crown_tuft", (1.42, 30.52, -1.05), (1.42, 0.56, 1.85),
                 rot=(10.0, 5.0, -10.0), mat="hair_hi", shade_bias=0.06, stage="detail")
    mb.add_box_c("tuft_top_l", "hair_crown_tuft", (-1.48, 30.58, -1.00), (1.46, 0.58, 1.85),
                 rot=(12.0, -6.0, 11.0), mat="hair_hi", shade_bias=0.08, stage="detail")
    mb.add_box_c("tuft_top_mid", "hair_crown_tuft", (0.18, 30.68, 0.95), (1.28, 0.56, 1.85),
                 rot=(-18.0, 8.0, -5.0), mat="hair_hi", shade_bias=0.08, stage="detail")

    # Off-centre part. The point falls between the eyes; the two sweeps turn back
    # around the temples at different heights, rather than extending in front of the ears.
    mb.add_lock_chain(
        "bang_c_main", "hair_bang_c", (-0.46, 28.53, -2.78),
        [
            (0.99, 1.13, 0.77, (7.0, 0.0, 6.0), -0.04),
            (0.77, 1.23, 0.65, (3.0, 3.0, 17.0), 0.00),
            (0.51, 0.46, 0.50, (-6.0, 7.0, 39.0), -0.04),
        ],
        mat="hair_hi", overlap=0.24, stage="blockout",
    )
    mb.add_lock_chain(
        "bang_r_main", "hair_bang_r", (1.37, 28.43, -2.78),
        [
            (1.32, 1.47, 0.99, (8.0, -6.0, 31.0), -0.04),
            (1.18, 1.27, 0.93, (7.0, -8.0, 38.0), 0.01),
            (0.92, 1.30, 0.79, (-9.0, -9.0, 68.0), 0.06),
            (0.63, 1.14, 0.53, (-51.0, -10.0, 72.0), 0.09),
        ],
        overlap=0.26, stage="blockout",
    )
    mb.add_lock_chain(
        "bang_l_main", "hair_bang_l", (-1.65, 28.50, -2.74),
        [
            (1.17, 1.30, 0.98, (9.0, 8.0, -34.0), -0.04),
            (1.08, 1.23, 0.82, (5.0, 11.0, -25.0), 0.00),
            (0.83, 1.27, 0.66, (-17.0, 12.0, -67.0), 0.07),
        ],
        overlap=0.28, stage="blockout",
    )
    for side, sign in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"temple_{side}", f"hair_bang_{side}",
                     (sign * 2.90, 27.06, -2.16), (1.32, 2.64, 1.38),
                     rot=(8.0, -sign * 18.0, sign * 16.0), mat="hair", shade_bias=-0.08, stage="detail")

    # The right lock folds over itself at the jaw; the left sweeps away.
    mb.add_lock_chain(
        "side_r_cheek", "hair_side_r", (3.07, 26.34, -2.14),
        [
            (1.12, 1.63, 1.33, (8.0, -14.0, 0.0), -0.06),
            (0.99, 1.63, 1.23, (9.0, -13.0, -7.0), 0.02),
            (0.79, 0.55, 1.05, (14.0, -15.0, -28.0), -0.01),
        ],
        overlap=0.26, stage="blockout",
    )
    mb.add_box_c("side_r_fold", "hair_side_r", (2.52, 23.48, -2.64), (0.65, 1.04, 0.62),
                 rot=(12.0, -18.0, -20.0), mat="hair_hi", shade_bias=0.04, stage="detail")
    mb.add_lock_chain(
        "side_l_cheek", "hair_side_l", (-3.08, 26.64, -2.22),
        [
            (1.04, 1.96, 1.26, (8.0, 9.0, 1.0), -0.02),
            (0.80, 1.98, 1.09, (5.0, 15.0, -9.0), 0.02),
        ],
        overlap=0.28, stage="blockout",
    )

    # Full bob under the leather band. Dark interior at the nape, broad outer
    # planes swept down behind the ears and a single kicked-out lock on her right.
    for side, sign in (("r", 1.0), ("l", -1.0)):
        bn = f"hair_flare_{side}"
        mb.add_box_c(f"side_{side}_inner", f"hair_side_{side}",
                     (sign * 3.04, 25.06, -1.44), (0.82, 3.62, 1.04),
                     rot=(4.0, -sign * 6.0, sign * 3.0), mat="hair_inner", stage="detail")
        mb.add_box_c(f"flare_{side}_temple", bn,
                     (sign * 3.47, 26.46, -0.68), (1.14, 1.82, 1.84),
                     rot=(-9.0, -sign * 12.0, sign * 15.0), mat="hair", shade_bias=-0.04, stage="detail")
        mb.add_box_c(f"flare_{side}_deep", bn,
                     (sign * 3.04, 25.17, 1.68), (1.26, 3.38, 1.48),
                     rot=(-6.0, sign * 8.0, sign * 8.0), mat="hair_inner", stage="blockout")
        mb.add_lock_chain(
            f"flare_{side}_low", bn, (sign * 3.14, 26.43, 1.90),
            [
                (1.58, 2.06, 1.70, (-11.0, sign * 15.0, sign * 16.0), -0.07),
                (1.08, 1.82, 1.14, (4.0, sign * 12.0, -sign * 7.0), 0.00),
            ],
            stage="blockout",
        )
    mb.add_lock_chain(
        "flare_r_sweep", "hair_flare_r", (3.54, 27.14, 0.58),
        [
            (1.40, 1.53, 1.43, (-23.0, -10.0, 18.0), 0.02),
            (1.26, 1.68, 1.36, (-24.0, -12.0, 39.0), 0.10),
            (0.90, 1.33, 1.02, (-24.0, -9.0, 21.0), 0.08),
        ],
        stage="blockout",
    )
    mb.add_box_c("flare_r_curl", "hair_flare_r", (4.22, 26.92, 1.58), (1.65, 0.82, 1.14),
                 rot=(-3.0, -12.0, 10.0), mat="hair_hi", shade_bias=0.03, stage="detail")
    mb.add_lock_chain(
        "flare_r_flick", "hair_flare_r", (3.49, 26.63, 1.26),
        [(1.17, 1.32, 1.27, (-12.0, 8.0, 40.0), 0.03),
         (0.88, 1.58, 1.04, (-19.0, 9.0, 61.0), 0.15)],
        stage="detail",
    )
    mb.add_lock_chain(
        "flare_l_sweep", "hair_flare_l", (-3.48, 27.04, 0.82),
        [(1.43, 2.08, 1.68, (-11.0, 14.0, -17.0), 0.00),
         (1.05, 1.39, 1.35, (-17.0, 20.0, -33.0), 0.04)],
        stage="blockout",
    )

    # The back follows the curve of the strap. Stagger the parting so the
    # larger copper planes read as a bob rather than stacked rows of spikes.
    for i, (x, y, z, w, ry, rz) in enumerate([
        (-2.23, 29.28, 2.28, 2.02, -24, -12),
        (-0.82, 29.64, 2.64, 1.72, -11, 4),
        (0.78, 29.72, 2.60, 1.98, 8, 8),
        (2.33, 29.22, 2.19, 1.82, 22, 14),
    ]):
        mb.add_box_c(f"back_crown_{i}", "hair_back_upper", (x, y - 0.85, z + 0.28),
                     (w, 1.96, 1.05), rot=(-22, ry, rz), mat="hair", shade_bias=0.05, stage="detail")
    for i, (x, z, w, length, ry, rz, bias) in enumerate([
        (-2.54, 2.41, 1.82, 1.48, -26, -20, -0.03),
        (-1.32, 2.91, 1.92, 1.90, -13, -9, 0.04),
        (0.12, 3.16, 1.66, 1.56, 4, 11, 0.01),
        (1.52, 2.91, 1.82, 1.76, 15, 8, 0.06),
        (2.58, 2.34, 1.68, 1.64, 25, 22, -0.04),
    ]):
        mb.add_lock_chain(
            f"back_wave_{i}", "hair_back_upper", (x, 26.90, z),
            [(w, length, 1.26, (-18, ry, rz), bias),
             (w * 0.81, length * 0.74, 0.98, (-10, ry, rz * 1.42), bias - 0.06)],
            stage="blockout",
        )
    for i, (x, z, w, length, ry, rz) in enumerate([
        (-2.16, 2.66, 1.62, 2.54, -18, -13),
        (-0.62, 3.05, 1.96, 2.36, -6, 7),
        (0.98, 2.94, 1.70, 2.60, 9, 1),
        (2.28, 2.64, 1.64, 2.44, 16, 16),
    ]):
        mb.add_lock_chain(
            f"back_nape_{i}", "hair_back_lower", (x, 25.18, z),
            [(w, length * 0.56, 1.32, (-14, ry, rz), -0.10),
             (w * 0.84, length * 0.44, 1.13, (6, ry + 4, rz * 0.65), -0.08)],
            stage="detail",
        )


def _build_scarf(mb: ModelBuilder) -> None:
    """Two-tier folded golden-amber neckerchief with crisp front V-point and rear knot/tails."""
    # Collar ring (slightly tilted forward/down, 6 angled chunky segments)
    mb.add_box_c("scarf_col_b", "scarf", (0.0, 22.15, 1.38), (2.75, 0.88, 0.72),
                 rot=(-8.0, 0.0, 0.0), mat="scarf", shade_bias=-0.06, stage="blockout")
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"scarf_col_s_{side}", "scarf", (sgn * 1.42, 22.02, 0.05), (0.78, 0.94, 2.65),
                     rot=(-10.0, -sgn * 4.0, sgn * 10.0), mat="scarf", shade_bias=-0.02, stage="blockout")
        mb.add_box_c(f"scarf_col_f_{side}", "scarf", (sgn * 0.92, 21.56, -1.35), (1.96, 0.96, 0.84),
                     rot=(-12.0, sgn * 18.0, sgn * 18.0), mat="scarf", shade_bias=0.05, stage="blockout")
        # Upper folded rim puff
        mb.add_box_c(f"scarf_rim_{side}", "scarf", (sgn * 0.98, 22.00, -1.14), (1.74, 0.48, 0.68),
                     rot=(-10.0, sgn * 16.0, sgn * 14.0), mat="scarf", shade_bias=0.10, stage="detail")

    # Front wide draped 2-tier bandana (two seamless overlapping V-ribbons, matches ember_torso.png!)
    mb.add_box_c("scarf_fold_r", "scarf_front", (0.76, 21.44, -1.72), (2.32, 0.86, 0.78),
                 rot=(10.0, 14.0, 25.0), mat="scarf", shade_bias=0.08, stage="blockout")
    mb.add_box_c("scarf_fold_l", "scarf_front", (-0.76, 21.44, -1.68), (2.32, 0.84, 0.76),
                 rot=(10.0, -14.0, -25.0), mat="scarf", shade_bias=0.06, stage="blockout")
    mb.add_box_c("scarf_fold_mid", "scarf_front", (0.0, 21.14, -1.72), (0.98, 0.98, 0.56),
                 rot=(10.0, 0.0, 45.0), mat="scarf", shade_bias=0.10, stage="detail")
    # Lower V-point tucked cleanly under the upper fold so only its crisp bottom triangle shows
    mb.add_box_c("scarf_v_lower_c", "scarf_front", (0.0, 20.95, -1.70), (1.54, 1.54, 0.56),
                 rot=(8.0, 0.0, 45.0), mat="scarf", shade_bias=-0.02, stage="detail")
    mb.add_box_c("scarf_v_wing_r", "scarf_front", (0.68, 20.82, -1.56), (1.36, 0.68, 0.50),
                 rot=(8.0, 12.0, 36.0), mat="scarf", shade_bias=-0.04, stage="detail")
    mb.add_box_c("scarf_v_wing_l", "scarf_front", (-0.68, 20.82, -1.56), (1.36, 0.68, 0.50),
                 rot=(8.0, -12.0, -36.0), mat="scarf", shade_bias=-0.04, stage="detail")

    # Rear knot & two short dangling tails
    mb.add_box_c("scarf_knot", "scarf", (0.0, 21.92, 1.76), (0.96, 0.82, 0.72),
                 rot=(-10.0, 0.0, 8.0), mat="scarf", shade_bias=0.02, stage="detail")
    mb.add_box_c("scarf_tail_r_0", "scarf_tail_r", (0.48, 20.92, 1.88), (0.62, 1.52, 0.34),
                 rot=(-12.0, 6.0, 20.0), mat="scarf", shade_bias=-0.04, stage="detail")
    mb.add_box_c("scarf_tail_l_0", "scarf_tail_l", (-0.42, 21.05, 1.86), (0.58, 1.28, 0.34),
                 rot=(-10.0, -6.0, -16.0), mat="scarf", shade_bias=-0.02, stage="detail")


def _build_torso_and_overalls(mb: ModelBuilder) -> None:
    """Sculpted olive shirt, tapered waist, charcoal overall bib/straps/hips, and modular star clasp."""
    # --- Pelvis / hips (charcoal overalls) ---
    mb.add_cube("pelvis_low", "pelvis", (-2.88, 12.88, -1.78), (2.88, 14.95, 1.80),
                mat="overall", stage="blockout", face_tags={"north": "overall_pelvis_f"})
    mb.add_cube("pelvis_up", "pelvis", (-2.62, 14.80, -1.68), (2.62, 16.05, 1.70),
                mat="overall", shade_bias=0.02, stage="blockout")
    mb.add_cube("pelvis_crotch", "pelvis", (-0.72, 12.62, -1.52), (0.72, 13.15, 1.52),
                mat="overall", shade_bias=-0.10, stage="detail")
    # Subtle sculpted side-hip taper & rear seat
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"hip_side_{side}", "pelvis", (sgn * 2.68, 14.05, 0.02), (0.42, 1.95, 3.10),
                     rot=(0.0, 0.0, sgn * 7.0), mat="overall", shade_bias=-0.02, stage="detail")
    mb.add_box_c("pelvis_fly", "pelvis", (-0.08, 13.68, -1.76), (0.62, 1.38, 0.26),
                 mat="overall", shade_bias=-0.05, stage="detail")
    # Two stitched 3D rear overall pockets
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"rear_pocket_{side}", "pelvis", (sgn * 1.32, 13.55, 1.82), (1.72, 1.58, 0.28),
                     rot=(0.0, 0.0, sgn * 2.0), mat="overall", shade_bias=0.05,
                     face_tags={"south": "pocket_stitched"}, stage="detail")
    # Left-hip slim utility pocket (visible on right side of ember_torso.png!)
    mb.add_box_c("left_hip_pocket", "pelvis", (-2.88, 13.05, -0.35), (0.46, 2.05, 1.85),
                 rot=(0.0, 0.0, -4.0), mat="overall", shade_bias=0.06,
                 face_tags={"west": "pocket_stitched"}, stage="detail")
    mb.add_box_c("left_hip_pocket_flap", "pelvis", (-2.96, 13.88, -0.35), (0.48, 0.56, 1.92),
                 rot=(0.0, 0.0, -4.0), mat="overall_cuff", shade_bias=0.08, stage="detail")

    # --- Waist (narrowest sculpted point) ---
    mb.add_cube("waist_band", "waist", (-2.32, 15.72, -1.62), (2.32, 16.58, 1.64),
                mat="overall_cuff", shade_bias=0.03, stage="blockout")
    mb.add_cube("waist_shirt", "waist", (-2.16, 16.45, -1.48), (2.16, 17.75, 1.52),
                mat="shirt", shade_bias=-0.04, stage="blockout")
    # Side brass overall-waistband buttons
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"waist_btn_{side}", "waist", (sgn * 2.38, 16.22, -0.25), (0.26, 0.34, 0.34),
                     mat="brass", stage="detail")
        # Subtle bloused shirt fold tucking into waist
        mb.add_box_c(f"waist_fold_{side}", "waist", (sgn * 2.20, 17.08, 0.02), (0.44, 1.16, 2.70),
                     rot=(0.0, 0.0, -sgn * 10.0), mat="shirt", shade_bias=-0.02, stage="detail")

    # --- Chest (olive-green rolled-sleeve shirt) ---
    mb.add_cube("chest_core", "chest", (-2.44, 17.52, -1.58), (2.44, 21.85, 1.62),
                mat="shirt", stage="blockout", face_tags={"south": "shirt_back"})
    mb.add_cube("chest_upper", "chest", (-2.76, 19.65, -1.52), (2.76, 21.62, 1.56),
                mat="shirt", shade_bias=0.03, stage="detail")
    # Sloped shoulder caps
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"shoulder_slope_{side}", "chest", (sgn * 2.05, 21.78, 0.02), (1.72, 0.62, 2.98),
                     rot=(0.0, 0.0, -sgn * 12.0), mat="shirt", shade_bias=0.06, stage="detail")
        # Bias-cut side panel from shoulder to tucked waist
        mb.add_box_c(f"chest_taper_{side}", "chest", (sgn * 2.40, 18.56, 0.02), (0.52, 2.26, 2.78),
                     rot=(0.0, 0.0, -sgn * 11.0), mat="shirt", shade_bias=-0.03, stage="detail")
    # Subtle natural tailored front chest contour (restrained, adult, non-exaggerated)
    mb.add_box_c("chest_front_up", "chest", (0.0, 19.65, -1.56), (4.68, 2.15, 0.68),
                 rot=(10.0, 0.0, 0.0), mat="shirt", shade_bias=0.04, stage="detail")
    mb.add_box_c("chest_front_low", "chest", (0.0, 18.05, -1.56), (4.42, 1.45, 0.62),
                 rot=(-10.0, 0.0, 0.0), mat="shirt", shade_bias=-0.04, stage="detail")
    # Rear shirt yoke & center pleat
    mb.add_box_c("shirt_back_yoke", "chest", (0.0, 20.85, 1.62), (5.12, 1.65, 0.28),
                 mat="shirt", shade_bias=0.04, stage="detail")
    mb.add_box_c("shirt_back_pleat", "chest", (0.0, 18.85, 1.56), (0.92, 2.45, 0.28),
                 mat="shirt", shade_bias=-0.04, stage="detail")

    # --- Overall front bib, chest pocket, and straps ---
    mb.add_box_c("bib_low", "overall_bib", (0.0, 17.34, -1.78), (3.92, 2.28, 0.44),
                 rot=(-6.0, 0.0, 0.0), mat="overall", stage="blockout",
                 face_tags={"north": "overall_bib"})
    mb.add_box_c("bib_up", "overall_bib", (0.0, 19.05, -1.80), (3.96, 1.68, 0.44),
                 rot=(6.0, 0.0, 0.0), mat="overall", shade_bias=0.03, stage="blockout",
                 face_tags={"north": "overall_bib"})
    # 3D stitched chest pocket + proud flap (ember_torso.png!)
    mb.add_box_c("bib_pocket", "overall_bib", (0.0, 17.78, -2.02), (2.70, 2.14, 0.34),
                 rot=(-2.0, 0.0, 0.0), mat="overall", shade_bias=0.05,
                 face_tags={"north": "bib_pocket"}, stage="detail")
    mb.add_box_c("bib_pocket_flap", "overall_bib", (0.0, 18.62, -2.08), (2.80, 0.62, 0.38),
                 rot=(2.0, 0.0, 0.0), mat="overall_cuff", shade_bias=0.09,
                 face_tags={"north": "pocket_flap"}, stage="detail")

    # Front & over-shoulder straps
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"strap_f_{side}", "overall_bib", (sgn * 1.48, 20.68, -1.66), (0.86, 2.25, 0.36),
                     rot=(12.0, 0.0, -sgn * 4.0), mat="overall_cuff", shade_bias=0.02, stage="blockout")
        mb.add_box_c(f"strap_top_{side}", "overall_bib", (sgn * 1.56, 21.92, 0.02), (0.86, 0.36, 3.34),
                     rot=(0.0, 0.0, -sgn * 8.0), mat="overall_cuff", shade_bias=0.05, stage="detail")
        # Rear brass button anchoring crossed strap into waistband
        mb.add_box_c(f"strap_back_btn_{side}", "waist", (sgn * 1.42, 16.25, 1.66), (0.38, 0.38, 0.26),
                     mat="brass", stage="detail")

    # Crossed rear overall straps (slight Z offset prevents coplanar z-fighting at X crossing!)
    mb.add_box_c("strap_back_r", "chest", (0.0, 19.12, 1.72), (0.84, 5.95, 0.32),
                 rot=(-2.0, 0.0, -28.0), mat="overall_cuff", shade_bias=-0.02, stage="detail")
    mb.add_box_c("strap_back_l", "chest", (0.0, 19.12, 1.78), (0.84, 5.95, 0.32),
                 rot=(-2.0, 0.0, 28.0), mat="overall_cuff", shade_bias=0.01, stage="detail")
    mb.add_box_c("strap_back_keeper", "chest", (0.0, 19.12, 1.88), (1.08, 1.08, 0.30),
                 rot=(0.0, 0.0, 45.0), mat="leather", shade_bias=0.02, stage="detail")
    mb.add_box_c("strap_back_rivet", "chest", (0.0, 19.12, 1.98), (0.34, 0.34, 0.25),
                 mat="brass", stage="detail")

    # Right-strap 3D hollow square brass buckle
    mb.add_hollow_buckle("bib_buckle_r", "overall_bib", (1.42, 19.90, -1.96),
                         1.24, 1.14, 0.34, 0.26, rot=(10.0, 0.0, 0.0), mat="brass", stage="detail")

    # Left-strap modular 4-point faceted gold star clasp (default ON, distinct Z depths -> 0 z-fight!)
    sc = (-1.42, 19.82, -2.04)
    mb.add_box_c("star_core", "left_strap_star_clasp", sc, (0.68, 0.68, 0.38),
                 rot=(10.0, 0.0, 45.0), mat="gold_star", face_px={"north": (6, 6)}, stage="detail")
    mb.add_box_c("star_crest", "left_strap_star_clasp", (-1.42, 19.82, -2.12), (0.38, 0.38, 0.28),
                 rot=(10.0, 0.0, 45.0), mat="gold_star", face_px={"north": (4, 4)}, stage="detail")
    mb.add_box_c("star_v_mid", "left_strap_star_clasp", (-1.42, 19.82, -2.02), (0.40, 1.18, 0.34),
                 rot=(10.0, 0.0, 0.0), mat="gold_star", face_px={"north": (4, 8)}, stage="detail")
    mb.add_box_c("star_v_tip", "left_strap_star_clasp", (-1.42, 19.82, -2.02), (0.25, 1.62, 0.28),
                 rot=(10.0, 0.0, 0.0), mat="gold_star", shade_bias=0.12, stage="detail")
    mb.add_box_c("star_h_mid", "left_strap_star_clasp", (-1.42, 19.82, -2.02), (1.06, 0.40, 0.31),
                 rot=(10.0, 0.0, 0.0), mat="gold_star", face_px={"north": (8, 4)}, stage="detail")
    mb.add_box_c("star_h_tip", "left_strap_star_clasp", (-1.42, 19.82, -2.02), (1.52, 0.25, 0.25),
                 rot=(10.0, 0.0, 0.0), mat="gold_star", shade_bias=0.08, stage="detail")

    # Left-strap modular plain brass buckle (default OFF, zero-remodel swap option)
    mb.add_hollow_buckle("bib_buckle_l_plain", "left_strap_plain_buckle", (-1.42, 19.90, -1.96),
                         1.24, 1.14, 0.34, 0.26, rot=(10.0, 0.0, 0.0), mat="brass", stage="detail")


def _build_belt_and_accessories(mb: ModelBuilder) -> None:
    """Angled brown utility belt, brass buckle, hanging ring, right-hip 3D tool pouch, caliper, optional rear pack."""
    bo = (0.0, 14.55, 0.01)
    br = (0.0, 0.0, -10.5)  # drops +X (right hip), lifts -X (left hip)
    # 4-sided angled belt ring (slightly recessed into pelvis so no gaps on tilted corners)
    mb.add_ring_wrap("belt_band", "belt", bo, 5.42, 3.42, 1.08, 0.36, rot=br, mat="leather", stage="blockout")
    # Tag front belt for punch holes & stitching
    for c in mb.cubes:
        if c.name == "belt_band_f":
            c.face_tags["north"] = "belt_front"

    # Large 3D hollow square brass buckle slightly left of center
    bk_pos = _add_local_pos(bo, br, (-0.95, 0.0, -2.02))
    mb.add_hollow_buckle("belt_buckle", "belt", bk_pos, 1.62, 1.56, 0.38, 0.32,
                         rot=br, mat="brass", stage="detail")
    # Belt tail end peeking slightly past the buckle on the right
    _add_local_box(mb, "belt_tail", "belt", bo, br,
                   (-0.15, -0.44, -2.14), (0.85, 0.44, -1.86),
                   mat="leather_hi", face_tags={"north": "belt_front"}, stage="detail")
    # 5 belt loops (including the iconic thicker front-right keeper loop holding the hanging ring!)
    _add_local_box(mb, "belt_loop_fr", "belt", bo, br,
                   (1.02, -0.66, -2.20), (1.66, 0.66, -1.78),
                   mat="leather_hi", shade_bias=0.06, stage="detail")
    _add_local_box(mb, "belt_loop_fl", "belt", bo, br,
                   (-2.38, -0.62, -2.16), (-1.92, 0.62, -1.78),
                   mat="leather_dark", stage="detail")
    _add_local_box(mb, "belt_loop_br", "belt", bo, br,
                   (1.35, -0.62, 1.78), (1.85, 0.62, 2.16),
                   mat="leather_dark", stage="detail")
    _add_local_box(mb, "belt_loop_bl", "belt", bo, br,
                   (-1.85, -0.62, 1.78), (-1.35, 0.62, 2.16),
                   mat="leather_dark", stage="detail")
    _add_local_box(mb, "belt_loop_bc", "belt", bo, br,
                   (-0.26, -0.62, 1.78), (0.26, 0.62, 2.16),
                   mat="leather_dark", stage="detail")
    # Thick angled pouch-mount keeper on right-front corner of belt
    _add_local_box(mb, "belt_pouch_tab", "belt", bo, br,
                   (2.15, -0.68, -2.18), (2.92, 0.62, -1.55),
                   mat="leather", shade_bias=0.03, stage="detail")

    # Hanging 3D hollow square brass ring on front-right (belt_ring bone)
    mb.add_box_c("belt_ring_link", "belt_ring", (1.35, 13.48, -2.08), (0.50, 0.66, 0.34),
                 rot=(0.0, 0.0, -8.0), mat="brass", shade_bias=0.06, stage="detail")
    mb.add_hollow_buckle("belt_ring_sq", "belt_ring", (1.42, 12.66, -2.08),
                         1.28, 1.30, 0.34, 0.27, rot=(4.0, 0.0, -9.0), mat="brass", stage="detail")

    # --- Hero 3D right-hip leather tool pouch (ember_torso.png!) ---
    # Positioned cleanly outboard of right_thigh (x=2.95) with a gentle forward angle (ry=+7)
    # so the 3-panel stitched flap + brass clasp read cleanly in 3/4 view with minimal thigh contact.
    po = (4.02, 11.48, -0.28)
    pr = (0.0, 7.0, 0.75)
    # Recess the inner side to clear the raised thigh patch when carrying a lantern
    _add_local_box(mb, "pouch_body", "tool_pouch", po, pr,
                   (-0.48, -1.88, -1.56), (0.78, 1.56, 1.56),
                   mat="leather", stage="blockout", face_tags={"east": "pouch_front"})
    # Recessed dark interior opening under the arched flap
    _add_local_box(mb, "pouch_mouth", "tool_pouch", po, pr,
                   (-0.56, 1.48, -1.40), (0.62, 1.82, 1.40),
                   mat="leather_dark", stage="detail")
    # Arched 3-part flap (top, chamfered ridge, hanging front flap)
    _add_local_box(mb, "pouch_flap_top", "tool_pouch", po, pr,
                   (-0.62, 1.72, -1.64), (0.70, 2.04, 1.64),
                   mat="leather_hi", shade_bias=0.06, stage="detail")
    _add_local_box(mb, "pouch_flap_bevel", "tool_pouch", po, pr,
                   (0.54, 1.38, -1.61), (0.98, 1.88, 1.61),
                   mat="leather_hi", shade_bias=0.08, stage="detail")
    _add_local_box(mb, "pouch_flap_front", "tool_pouch", po, pr,
                   (0.66, -0.22, -1.64), (1.02, 1.52, 1.64),
                   mat="leather", shade_bias=0.04, stage="blockout", face_tags={"east": "pouch_flap"})
    # Two vertical raised stitched leather ribs (divides pouch into 3 panels just like ember_torso.png!)
    for tag, zc in (("f", -0.66), ("b", 0.66)):
        _add_local_box(mb, f"pouch_rib_up_{tag}", "tool_pouch", po, pr,
                       (0.84, -0.20, zc - 0.14), (1.10, 1.50, zc + 0.14),
                       mat="leather_hi", shade_bias=0.05, stage="detail")
        _add_local_box(mb, f"pouch_rib_low_{tag}", "tool_pouch", po, pr,
                       (0.64, -1.84, zc - 0.14), (0.90, -0.24, zc + 0.14),
                       mat="leather_dark", shade_bias=0.04, stage="detail")
    # Side gusset panels (front -Z and back +Z)
    _add_local_box(mb, "pouch_gusset_f", "tool_pouch", po, pr,
                   (-0.50, -1.68, -1.74), (0.56, 1.32, -1.46),
                   mat="leather", shade_bias=-0.05, stage="detail")
    _add_local_box(mb, "pouch_gusset_b", "tool_pouch", po, pr,
                   (-0.54, -1.68, 1.46), (0.56, 1.32, 1.74),
                   mat="leather", shade_bias=-0.06, stage="detail")
    # Chunky beveled brass square clasp centered on flap bottom
    _add_local_box(mb, "pouch_clasp", "tool_pouch", po, pr,
                   (0.88, -0.60, -0.45), (1.22, 0.36, 0.45),
                   mat="brass", shade_bias=0.08, stage="detail")
    # Belt hanger strap attaching pouch solidly into the angled belt (sits cleanly above thigh y=13.28!)
    _add_local_box(mb, "pouch_hanger", "tool_pouch", po, pr,
                   (-0.92, 1.92, -0.44), (-0.14, 2.92, 0.44),
                   mat="leather_dark", stage="detail")

    # --- Rear-left compact brass caliper / measuring tool in leather loop ---
    mb.add_box_c("caliper_sheath", "belt_caliper", (-1.55, 14.35, 2.12), (0.92, 1.48, 0.42),
                 rot=(0.0, 0.0, -10.0), mat="leather", stage="detail")
    mb.add_box_c("caliper_stem", "belt_caliper", (-1.48, 15.22, 2.14), (0.28, 1.35, 0.25),
                 rot=(0.0, 0.0, -10.0), mat="brass", shade_bias=0.08, stage="detail")
    mb.add_box_c("caliper_jaw", "belt_caliper", (-1.68, 15.68, 2.14), (0.68, 0.26, 0.30),
                 rot=(0.0, 0.0, -10.0), mat="brass", shade_bias=0.10, stage="detail")

    # --- Optional modular rear_pack (default OFF; compact worn manual with visible cream pages + tool roll) ---
    mb.add_box_c("rpack_manual_cover", "rear_pack", (0.55, 15.65, 2.78), (2.15, 2.75, 0.26),
                 rot=(-4.0, 0.0, -8.0), mat="book_cover", stage="detail")
    mb.add_box_c("rpack_manual_back", "rear_pack", (0.55, 15.65, 2.18), (2.15, 2.75, 0.26),
                 rot=(-4.0, 0.0, -8.0), mat="book_cover", stage="detail")
    mb.add_box_c("rpack_manual_spine", "rear_pack", (-0.42, 15.78, 2.48), (0.28, 2.72, 0.78),
                 rot=(-4.0, 0.0, -8.0), mat="book_cover", shade_bias=-0.06, stage="detail")
    mb.add_box_c("rpack_manual_pages", "rear_pack", (0.58, 15.66, 2.48), (1.98, 2.62, 0.48),
                 rot=(-4.0, 0.0, -8.0), mat="book_pages", stage="detail")
    mb.add_box_c("rpack_tab_0", "rear_pack", (0.05, 17.08, 2.52), (0.34, 0.48, 0.25),
                 rot=(-4.0, 0.0, -8.0), mat="tab_amber", stage="detail")
    mb.add_box_c("rpack_tab_1", "rear_pack", (0.58, 17.12, 2.52), (0.34, 0.48, 0.25),
                 rot=(-4.0, 0.0, -8.0), mat="tab_teal", stage="detail")
    mb.add_box_c("rpack_tab_2", "rear_pack", (1.08, 17.04, 2.52), (0.34, 0.48, 0.25),
                 rot=(-4.0, 0.0, -8.0), mat="tab_rust", stage="detail")
    mb.add_box_c("rpack_strap", "rear_pack", (0.55, 15.55, 2.54), (2.32, 0.52, 0.96),
                 rot=(-4.0, 0.0, -8.0), mat="leather_dark", stage="detail")
    mb.add_box_c("rpack_roll", "rear_pack", (0.0, 13.78, 2.58), (3.95, 1.28, 1.28),
                 rot=(0.0, 0.0, -6.0), mat="canvas", stage="detail")
    mb.add_box_c("rpack_roll_strap_r", "rear_pack", (1.15, 13.66, 2.58), (0.38, 1.42, 1.42),
                 rot=(0.0, 0.0, -6.0), mat="leather", stage="detail")
    mb.add_box_c("rpack_roll_strap_l", "rear_pack", (-1.15, 13.90, 2.58), (0.38, 1.42, 1.42),
                 rot=(0.0, 0.0, -6.0), mat="leather", stage="detail")


def _build_arms(mb: ModelBuilder) -> None:
    """Articulated arms with sculpted olive sleeves, chunky 3D rolled cuffs, bare forearms, fingerless gloves."""
    for side, sgn in (("right", 1.0), ("left", -1.0)):
        sh = "r" if sgn > 0 else "l"
        cx = sgn * 3.92
        ub, fb, hb = f"{side}_upper_arm", f"{side}_forearm", f"{side}_hand"

        # Upper arm sleeve (lowered top so sloped shoulder cap rounds the silhouette cleanly)
        mb.add_box_c(f"arm_{sh}_sleeve", ub, (cx, 19.53, 0.05), (2.18, 2.44, 2.36),
                     mat="shirt", stage="blockout")
        mb.add_box_c(f"arm_{sh}_shoulder", ub, (sgn * 3.50, 20.91, 0.05), (2.52, 1.40, 2.42),
                     rot=(0.0, 0.0, -sgn * 23.0), mat="shirt", shade_bias=0.05, stage="detail")
        # Subtle sleeve crease facet
        mb.add_box_c(f"arm_{sh}_fold", ub, (cx + sgn * 0.08, 19.32, -0.02), (2.16, 1.25, 2.32),
                     rot=(4.0, 0.0, sgn * 6.0), mat="shirt", shade_bias=0.02, stage="detail")
        # Dark recessed cuff interior cap
        mb.add_box_c(f"arm_{sh}_cuff_in", ub, (cx, 18.03, 0.05), (2.12, 0.42, 2.27),
                     mat="shirt_dark", stage="detail")
        # Roll above the joint so the bend reads as a bare elbow, not a mitten
        mb.add_ring_wrap(f"arm_{sh}_cuff", ub, (cx, 18.22, 0.05),
                         2.06, 2.18, 1.16, 0.38, mat="shirt_cuff", shade_bias=0.06, stage="blockout")

        # A single joint on the forearm tucks into the cuff even at full flexion.
        mb.add_box_c(f"arm_{sh}_elbow", fb, (cx, 17.12, 0.05), (1.72, 1.64, 1.78),
                     mat="skin", shade_bias=-0.04, stage="blockout")
        mb.add_box_c(f"arm_{sh}_fore", fb, (cx, 15.55, 0.05), (1.78, 3.18, 1.84),
                     mat="skin", stage="blockout")
        # Chunky 3D fingerless-glove wrist cuff (ember_torso.png!)
        mb.add_ring_wrap(f"glove_{sh}_cuff", fb, (cx, 14.21, 0.05),
                         1.72, 1.78, 1.08, 0.31, mat="glove", shade_bias=0.04, stage="blockout")
        mb.add_box_c(f"glove_{sh}_snap", fb, (cx + sgn * 1.14, 14.21, 0.05), (0.25, 0.30, 0.30),
                     mat="brass", stage="detail")

        # Hand: fingerless glove palm wrap + exposed voxel fingers + sculpted inner thumb
        mb.add_box_c(f"glove_{sh}_palm", hb, (cx, 13.18, 0.05), (1.96, 1.18, 2.02),
                     mat="glove", shade_bias=-0.02, stage="blockout")
        mb.add_box_c(f"hand_{sh}_fingers", hb, (cx, 12.12, 0.02), (1.76, 1.12, 1.78),
                     mat="skin", face_tags={"north": "fingers", "east": "fingers", "west": "fingers"},
                     stage="blockout")
        mb.add_box_c(f"hand_{sh}_tips", hb, (cx - sgn * 0.08, 11.68, -0.02), (1.52, 0.38, 1.62),
                     mat="skin", shade_bias=-0.05, stage="detail")
        mb.add_box_c(f"hand_{sh}_thumb", hb, (cx - sgn * 0.78, 12.52, -0.78), (0.62, 1.02, 0.68),
                     rot=(18.0, 0.0, -sgn * 14.0), mat="skin", shade_bias=-0.02, stage="detail")

    # Hidden-by-default open field manual for `reading_book` pose (attached to left_hand)
    mo = (-4.05, 12.15, -1.35)
    mb.add_box_c("manual_spine", "prop_manual", mo, (0.42, 0.32, 3.10), mat="book_cover", stage="detail")
    mb.add_box_c("manual_cov_r", "prop_manual", (-2.95, 12.42, -1.35), (2.15, 0.25, 3.12),
                 rot=(0.0, 0.0, 14.0), mat="book_cover", stage="detail")
    mb.add_box_c("manual_cov_l", "prop_manual", (-5.15, 12.42, -1.35), (2.15, 0.25, 3.12),
                 rot=(0.0, 0.0, -14.0), mat="book_cover", stage="detail")
    mb.add_box_c("manual_pg_r", "prop_manual", (-2.98, 12.66, -1.35), (1.95, 0.28, 2.86),
                 rot=(0.0, 0.0, 14.0), mat="book_pages", face_tags={"up": "book_page"}, stage="detail")
    mb.add_box_c("manual_pg_l", "prop_manual", (-5.12, 12.66, -1.35), (1.95, 0.28, 2.86),
                 rot=(0.0, 0.0, -14.0), mat="book_pages", face_tags={"up": "book_page"}, stage="detail")
    mb.add_box_c("manual_tab_a", "prop_manual", (-2.05, 12.82, -2.10), (0.42, 0.25, 0.42),
                 rot=(0.0, 0.0, 14.0), mat="tab_amber", stage="detail")
    mb.add_box_c("manual_tab_b", "prop_manual", (-2.05, 12.82, -1.05), (0.42, 0.25, 0.42),
                 rot=(0.0, 0.0, 14.0), mat="tab_teal", stage="detail")


def _build_legs_and_boots(mb: ModelBuilder) -> None:
    """Articulated legs, right stepped patch, left angled thigh strap, rolled cuffs, buckled boots."""
    for side, sgn in (("right", 1.0), ("left", -1.0)):
        sh = "r" if sgn > 0 else "l"
        cx = sgn * 1.62
        tb, sb, fb = f"{side}_thigh", f"{side}_shin", f"{side}_foot"

        # Thigh + hip-overlap & knee-joint inner cap (zero gap on 90° bend)
        mb.add_box_c(f"thigh_{sh}", tb, (cx, 10.42, 0.0), (2.66, 5.72, 2.76),
                     mat="overall", stage="blockout")
        mb.add_box_c(f"knee_{sh}_joint", sb, (cx, 7.62, 0.0), (2.32, 1.32, 2.42),
                     mat="overall", shade_bias=-0.06, stage="detail")

        # Shin trouser + chunky 3D rolled pant cuff (outer width 3.06 -> 0.18u clean gap between legs!)
        mb.add_box_c(f"shin_{sh}_pant", sb, (cx, 6.38, 0.0), (2.54, 2.62, 2.64),
                     mat="overall", shade_bias=-0.02, stage="blockout")
        mb.add_ring_wrap(f"pant_cuff_{sh}", sb, (cx, 5.78, 0.0),
                         2.38, 2.50, 1.56, 0.34, mat="overall_cuff", shade_bias=0.05, stage="blockout")
        # Subtle top fold ridge sitting strictly above pant_cuff (zero coplanar overlap!)
        mb.add_ring_wrap(f"pant_cuff_rim_{sh}", sb, (cx, 6.69, 0.0),
                         2.40, 2.52, 0.26, 0.28, mat="overall_cuff", shade_bias=0.10, stage="detail")

        # Narrower rugged leather boot shaft + ankle strap + 3D hollow square brass buckle
        mb.add_box_c(f"boot_{sh}_shaft", sb, (cx, 3.72, 0.06), (2.34, 2.92, 2.44),
                     mat="boot", shade_bias=-0.04, stage="blockout")
        mb.add_ring_wrap(f"boot_{sh}_strap", sb, (cx, 3.82, 0.06),
                         2.28, 2.38, 1.12, 0.32, mat="boot", shade_bias=0.05, stage="detail")
        mb.add_hollow_buckle(f"boot_{sh}_buckle", sb, (cx, 3.82, -1.48),
                             1.38, 1.38, 0.34, 0.28, mat="brass", stage="detail")

        # Foot: split heel + front tread sole (with crisp arch gap!), welt, heel counter, beveled toe box & vamp
        mb.add_cube(f"boot_{sh}_heel", fb, (cx - 1.42, 0.0, -0.06), (cx + 1.42, 0.86, 1.54),
                    mat="boot_sole", stage="blockout")
        mb.add_cube(f"boot_{sh}_sole_f", fb, (cx - 1.46, 0.0, -3.02), (cx + 1.46, 0.80, -0.52),
                    mat="boot_sole", stage="blockout")
        mb.add_cube(f"boot_{sh}_welt", fb, (cx - 1.38, 0.72, -2.92), (cx + 1.38, 1.04, 1.44),
                    mat="boot_sole", shade_bias=0.06, stage="detail")
        mb.add_cube(f"boot_{sh}_rear", fb, (cx - 1.24, 0.96, -0.78), (cx + 1.24, 2.72, 1.36),
                    mat="boot", shade_bias=-0.03, stage="blockout")
        mb.add_cube(f"boot_{sh}_counter", fb, (cx - 1.30, 1.04, 0.92), (cx + 1.30, 2.02, 1.48),
                    mat="boot", shade_bias=0.03, stage="detail")
        mb.add_cube(f"boot_{sh}_toe", fb, (cx - 1.30, 1.00, -2.84), (cx + 1.30, 2.28, -0.62),
                    mat="boot", shade_bias=0.04, stage="blockout")
        mb.add_box_c(f"boot_{sh}_vamp", fb, (cx, 2.22, -1.52), (2.42, 0.82, 1.62),
                     rot=(-24.0, 0.0, 0.0), mat="boot", shade_bias=0.06, stage="detail")
        mb.add_box_c(f"boot_{sh}_toe_cap", fb, (cx, 1.62, -2.72), (2.38, 1.08, 0.36),
                     rot=(6.0, 0.0, 0.0), mat="boot", shade_bias=0.08, stage="detail")
        mb.add_box_c(f"boot_{sh}_toe_top", fb, (cx, 2.24, -2.28), (2.30, 0.34, 0.98),
                     rot=(-8.0, 0.0, 0.0), mat="boot", shade_bias=0.09, stage="detail")

    # Right thigh stepped lighter-grey mend patch (disjoint non-overlapping rectangles -> zero z-fight!)
    rcx = 1.62
    mb.add_cube("patch_r_mid", "right_thigh", (rcx - 0.96, 8.58, -1.46), (rcx + 0.98, 9.52, -1.20),
                mat="overall_patch", face_tags={"north": "patch"}, stage="detail")
    mb.add_cube("patch_r_top", "right_thigh", (rcx - 0.62, 9.52, -1.46), (rcx + 0.48, 10.34, -1.20),
                mat="overall_patch", shade_bias=0.04, face_tags={"north": "patch"}, stage="detail")
    mb.add_cube("patch_r_bot", "right_thigh", (rcx - 0.48, 7.82, -1.46), (rcx + 0.68, 8.58, -1.20),
                mat="overall_patch", shade_bias=-0.03, face_tags={"north": "patch"}, stage="detail")
    mb.add_cube("patch_r_side", "right_thigh", (rcx + 1.14, 8.58, -1.42), (rcx + 1.40, 9.48, -0.72),
                mat="overall_patch", shade_bias=-0.02, face_tags={"east": "patch"}, stage="detail")

    # Left thigh angled brown leather strap + 3D hollow square brass buckle (ember_legs.png!)
    so = (-1.62, 9.05, 0.0)
    sr = (0.0, 0.0, -12.0)
    mb.add_ring_wrap("thigh_strap_l", "left_thigh", so, 2.56, 2.70, 0.98, 0.26,
                     rot=sr, mat="leather", stage="detail")
    tbk = _add_local_pos(so, sr, (-0.98, 0.0, -1.52))
    mb.add_hollow_buckle("thigh_buckle_l", "left_thigh", tbk, 1.24, 1.24, 0.32, 0.26,
                         rot=(0.0, 22.0, -12.0), mat="brass", stage="detail")


def _register_expressions(mb: ModelBuilder) -> None:
    """Registers extra non-overlapping UV regions for the 10 expressions + half-blink."""
    # `gentle_smile` is the default painted directly on `face_eyes` and `face_mouth` cubes.
    for ename in EXPRESSION_NAMES:
        if ename != "gentle_smile":
            mb.register_extra_region(f"eyes:{ename}", *EYE_SPRITE_PX, cutout=True)
            mb.register_extra_region(f"mouth:{ename}", *MOUTH_SPRITE_PX, cutout=True)
    mb.register_extra_region("eyes:blink_half", *EYE_SPRITE_PX, cutout=True)


def finalize_expressions(mb: ModelBuilder) -> None:
    """Populates mb.expressions using the packed UV rects and Ember-specific 3D brow poses."""
    eyes_cube = next(c for c in mb.cubes if c.name == "face_eyes")
    mouth_cube = next(c for c in mb.cubes if c.name == "face_mouth")

    def eye_rect(name: str) -> list[int]:
        if name == "gentle_smile":
            return list(eyes_cube.uvs["north"])
        return list(mb.extra_regions[f"eyes:{name}"].rect)

    def mouth_rect(name: str) -> list[int]:
        if name == "gentle_smile":
            return list(mouth_cube.uvs["north"])
        return list(mb.extra_regions[f"mouth:{name}"].rect)

    # Note on brow_r (+X) Z-rotation: Rz(+deg) lifts outer (+X) end & lowers inner (-X) end (confident/furrowed)!
    # Rz(-deg) lifts inner end & lowers outer end (concerned/sad)! Mirrored on brow_l (-X).
    # Ember lifts her left brow slightly higher when amused, independent of head tilt.
    brow_poses = {
        "neutral":       ((0.0, 0.00, 0.0), (0.0, 0.0, 1.0),   (0.0, 0.08, 0.0), (0.0, 0.0, -5.0)),
        "gentle_smile":  ((0.0, 0.02, 0.0), (0.0, 0.0, 2.0),   (0.0, 0.20, 0.0), (0.0, 0.0, -9.0)),
        "happy":         ((0.0, 0.05, 0.0), (0.0, 0.0, 4.0),   (0.0, 0.18, 0.0), (0.0, 0.0, -10.0)),
        "curious":       ((0.0, 0.22, 0.0), (0.0, 0.0, -8.0),  (0.0, -0.06, 0.0), (0.0, 0.0, -9.0)),
        "concerned":     ((0.0, 0.06, 0.0), (0.0, 0.0, -14.0), (0.0, 0.06, 0.0), (0.0, 0.0, 14.0)),
        "surprised":     ((0.0, 0.34, 0.0), (0.0, 0.0, -6.0),  (0.0, 0.34, 0.0), (0.0, 0.0, 6.0)),
        "sad":           ((0.0, -0.02, 0.0), (0.0, 0.0, -18.0), (0.0, -0.02, 0.0), (0.0, 0.0, 18.0)),
        "annoyed":       ((0.0, -0.18, 0.0), (0.0, 0.0, 15.0), (0.0, -0.10, 0.0), (0.0, 0.0, -12.0)),
        "serious":       ((0.0, -0.14, 0.0), (0.0, 0.0, 12.0), (0.0, -0.14, 0.0), (0.0, 0.0, -12.0)),
        "eyes_closed":   ((0.0, -0.02, 0.0), (0.0, 0.0, -2.0), (0.0, -0.02, 0.0), (0.0, 0.0, 2.0)),
    }
    mb.default_expression = "gentle_smile"
    mb.expressions = {}
    for ename in EXPRESSION_NAMES:
        pr, rr, pl, rl = brow_poses[ename]
        mb.expressions[ename] = {
            "uv_slots": {
                "eyes": eye_rect(ename),
                "mouth": mouth_rect(ename),
            },
            "bones": {
                "brow_r": {"pos": list(pr), "rot": list(rr)},
                "brow_l": {"pos": list(pl), "rot": list(rl)},
            },
        }
    # Half-blink eye override slot for smooth procedural blinking (not counted as an 11th mood)
    mb.expressions["blink_half"] = {
        "uv_slots": {"eyes": list(mb.extra_regions["eyes:blink_half"].rect)},
        "bones": {},
    }


def build_ember_model(include_expressions: bool = True, ppu: float = 4.0) -> ModelBuilder:
    mb = ModelBuilder("ember_v2", tex_size=512, default_ppu=ppu)
    mb.mat_colors = dict(MAT_TINTS)
    _build_skeleton(mb)
    _build_head_and_face(mb)
    _build_goggles(mb)
    _build_hair(mb)
    _build_scarf(mb)
    _build_torso_and_overalls(mb)
    _build_belt_and_accessories(mb)
    _build_arms(mb)
    _build_legs_and_boots(mb)
    if include_expressions:
        _register_expressions(mb)
    return mb
