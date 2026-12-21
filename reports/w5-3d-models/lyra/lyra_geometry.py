"""Lyra v2 high-fidelity voxel companion geometry (referencing narrative/art/Aria-Trio.png C).

Every cube is tagged stage="blockout" (Stage 2 primary silhouette) or stage="detail" (Stage 3 full
layered geometry). Coordinate system: Blockbench Generic Model (+Y up, -Z front, +X char right).
"""
from __future__ import annotations

import math
import numpy as np
from model_core import ModelBuilder, rot_matrix_zyx

# Material base tints used for Stage 2/3 tinted-clay inspection (not the final pixel-art atlas).
MAT_TINTS: dict[str, tuple[float, float, float]] = {
    "skin": (0.98, 0.82, 0.69),
    "skin_neck": (0.87, 0.68, 0.54),
    "skin_ear": (0.94, 0.76, 0.62),
    "brow": (0.36, 0.31, 0.40),
    "hair": (0.68, 0.61, 0.76),
    "hair_inner": (0.42, 0.35, 0.49),
    "hair_hi": (0.80, 0.74, 0.87),
    "hat": (0.30, 0.19, 0.40),
    "hat_hi": (0.38, 0.25, 0.50),
    "hat_under": (0.14, 0.09, 0.20),
    "hat_band": (0.28, 0.17, 0.20),
    "cloak": (0.28, 0.19, 0.40),
    "cloak_dark": (0.18, 0.12, 0.27),
    "cloak_teal": (0.22, 0.43, 0.44),
    "tunic": (0.90, 0.85, 0.78),
    "tunic_cuff": (0.94, 0.90, 0.84),
    "tunic_dark": (0.52, 0.45, 0.38),
    "vest": (0.33, 0.22, 0.36),
    "vest_dark": (0.22, 0.14, 0.24),
    "leather": (0.38, 0.21, 0.15),
    "leather_hi": (0.49, 0.28, 0.20),
    "leather_dark": (0.22, 0.12, 0.09),
    "brass": (0.87, 0.64, 0.27),
    "gold_star": (0.96, 0.80, 0.42),
    "gold_trim": (0.90, 0.70, 0.35),
    "book_cover": (0.39, 0.22, 0.15),
    "book_pages": (0.91, 0.85, 0.74),
    "trouser": (0.29, 0.18, 0.22),
    "boot": (0.37, 0.22, 0.20),
    "boot_cuff": (0.46, 0.29, 0.32),
    "boot_sole": (0.20, 0.14, 0.15),
    "tab_teal": (0.24, 0.56, 0.56),
    "tab_gold": (0.88, 0.68, 0.30),
    "face_overlay": (0.98, 0.82, 0.69),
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

EYE_SPRITE_PX = (56, 21)
MOUTH_SPRITE_PX = (28, 12)
FACE_BASE_PX = (48, 48)

# Shared tilted hat frame: front-left lifted, right-rear lowered (matches Aria-Trio.png C).
HAT_ORIGIN = (0.12, 28.66, 0.28)
HAT_ROT = (16.5, 0.0, -13.5)
HAT_BRIM_SX = 1.02
HAT_BRIM_SZ = 0.98


def _euler_zyx_from_matrix(R: np.ndarray) -> tuple[float, float, float]:
    """Extracts Blockbench ZYX Euler angles (degrees) from R = Rz * Ry * Rx."""
    sy = max(-1.0, min(1.0, float(-R[2, 0])))
    ry = math.asin(sy)
    if abs(sy) < 0.99999:
        rx = math.atan2(float(R[2, 1]), float(R[2, 2]))
        rz = math.atan2(float(R[1, 0]), float(R[0, 0]))
    else:
        rx = math.atan2(float(-R[1, 2]), float(R[1, 1]))
        rz = 0.0
    return (math.degrees(rx), math.degrees(ry), math.degrees(rz))


def _local_pt(
    frame_origin: tuple[float, float, float],
    frame_rot: tuple[float, float, float],
    pt: tuple[float, float, float],
) -> tuple[float, float, float]:
    R = rot_matrix_zyx(frame_rot)
    p = np.array(frame_origin, dtype=np.float64) + R @ np.array(pt, dtype=np.float64)
    return (float(p[0]), float(p[1]), float(p[2]))


def _compose_rot(
    frame_rot: tuple[float, float, float],
    local_rot: tuple[float, float, float],
) -> tuple[float, float, float]:
    return _euler_zyx_from_matrix(rot_matrix_zyx(frame_rot) @ rot_matrix_zyx(local_rot))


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
    ox, oy, oz = frame_origin
    frm = (ox + local_frm[0], oy + local_frm[1], oz + local_frm[2])
    to = (ox + local_to[0], oy + local_to[1], oz + local_to[2])
    return mb.add_cube(name, bone, frm, to, origin=frame_origin, rot=frame_rot, **kwargs)


def _add_frame_box_c(
    mb: ModelBuilder,
    name: str,
    bone: str,
    frame_origin: tuple[float, float, float],
    frame_rot: tuple[float, float, float],
    local_center: tuple[float, float, float],
    size: tuple[float, float, float],
    local_rot: tuple[float, float, float] = (0.0, 0.0, 0.0),
    **kwargs,
):
    wc = _local_pt(frame_origin, frame_rot, local_center)
    wr = frame_rot if local_rot == (0.0, 0.0, 0.0) else _compose_rot(frame_rot, local_rot)
    return mb.add_box_c(name, bone, wc, size, rot=wr, **kwargs)


def _add_four_point_star(
    mb: ModelBuilder,
    prefix: str,
    bone: str,
    center: tuple[float, float, float],
    rot: tuple[float, float, float],
    w_span: float,
    h_span: float,
    stage: str = "detail",
) -> None:
    """Builds a crisp, faceted 3D 4-point gold star with >=0.02u distinct Z planes (zero z-fight)."""
    core = min(w_span, h_span) * 0.42
    _add_frame_box_c(mb, f"{prefix}_core", bone, center, rot, (0.0, 0.0, 0.0),
                     (core, core, 0.49), (0.0, 0.0, 45.0), mat="gold_star",
                     face_px={"north": (16, 16)}, face_tags={"north": "star_facets"}, stage=stage)
    _add_frame_box_c(mb, f"{prefix}_crest", bone, center, rot, (0.0, 0.0, -0.155),
                     (core * 0.64, core * 0.64, 0.27), (0.0, 0.0, 45.0), mat="gold_star",
                     face_px={"north": (12, 12)}, face_tags={"north": "star_facets"}, stage=stage)
    # Receding spires carry the bevel out to all four points.
    for suffix, length, width, depth in (("base", 0.60, 0.28, 0.45),
                                         ("mid", 0.80, 0.19, 0.37),
                                         ("tip", 1.00, 0.10, 0.29)):
        thickness = max(0.25, w_span * width)
        _add_frame_box_c(mb, f"{prefix}_v_{suffix}", bone, center, rot, (0.0, 0.0, 0.0),
                         (thickness, h_span * length, depth), mat="gold_star",
                         face_px={"north": (4, 12)}, stage=stage)
        _add_frame_box_c(mb, f"{prefix}_h_{suffix}", bone, center, rot, (0.0, 0.0, 0.0),
                         (w_span * length, thickness, depth - 0.04), mat="gold_star",
                         face_px={"north": (12, 4)}, stage=stage)


def _add_oct_prism(
    mb: ModelBuilder,
    prefix: str,
    bone: str,
    ho: tuple[float, float, float],
    hr: tuple[float, float, float],
    cx: float,
    y0: float,
    y1: float,
    cz: float,
    rx: float,
    rz: float,
    stage: str = "blockout",
    bias: float = 0.0,
    mat: str = "hat",
) -> None:
    """Builds a true convex octagonal prism (zero protruding 45-deg spikes, zero coplanar faces)."""
    t = 0.41421356  # tan(22.5 deg)
    rm = 0.5 * (rx + rz)
    # 4 flat-to-flat slabs (0, 90, +45, -45) with 0.025u Y-step so top/bottom planes never z-fight.
    specs = [
        ("x", 2.0 * rx, 2.0 * rz * t, 0.0, 0.0, stage, bias),
        ("z", 2.0 * rx * t, 2.0 * rz, 0.0, 0.025, stage, bias - 0.01),
        ("d1", 2.0 * rm, 2.0 * rm * t, 45.0, 0.05, "detail", bias + 0.01),
        ("d2", 2.0 * rm * t, 2.0 * rm, 45.0, 0.075, "detail", bias - 0.01),
    ]
    for suf, w, d, ry, inset, stg, b in specs:
        ya, yb = y0 + inset, y1 - inset
        _add_frame_box_c(
            mb, f"{prefix}_{suf}", bone, ho, hr,
            (cx, 0.5 * (ya + yb), cz), (w, yb - ya, d), (0.0, ry, 0.0),
            mat=mat, face_mats={"down": "hat_under", "up": "hat_hi"},
            face_ppu={"down": 3.0, "up": 3.5}, shade_bias=b, stage=stg,
        )


def _build_skeleton(mb: ModelBuilder) -> None:
    mb.add_bone("root", None, (0.0, 0.0, 0.0), color=0)
    mb.add_bone("pelvis", "root", (0.0, 13.9, 0.0), color=1)

    # Waist belt, hip book, and articulated tunic/vest lower hem flaps
    mb.add_bone("belt", "pelvis", (0.0, 16.22, 0.0), color=2)
    mb.add_bone("hip_book", "belt", (2.35, 15.40, -2.05), color=2)
    mb.add_bone("tunic_front_r", "pelvis", (1.10, 15.55, -1.68), color=4)
    mb.add_bone("tunic_front_l", "pelvis", (-1.10, 15.55, -1.68), color=4)
    mb.add_bone("tunic_back", "pelvis", (0.0, 15.55, 1.68), color=4)

    # Spine & torso (tallest of the trio: +0.8u over Ember)
    mb.add_bone("waist", "pelvis", (0.0, 16.6, 0.0), color=1)
    mb.add_bone("chest", "waist", (0.0, 18.2, 0.0), color=4)

    # Long constellation cloak & shoulder capelet
    mb.add_bone("cloak_collar", "chest", (0.0, 22.1, 0.0), color=7)
    mb.add_bone("throat_star_clasp", "cloak_collar", (0.0, 21.82, -2.14), visible=True, color=3)
    mb.add_bone("throat_plain_clasp", "cloak_collar", (0.0, 21.82, -2.08), visible=False, color=3)
    mb.add_bone("cloak_hood", "cloak_collar", (0.0, 22.2, 1.70), color=7)
    mb.add_bone("cape_shoulder_r", "cloak_collar", (2.15, 22.15, 0.0), color=7)
    mb.add_bone("cape_shoulder_l", "cloak_collar", (-2.15, 22.15, 0.0), color=7)
    mb.add_bone("cloak_back_upper", "cloak_collar", (0.0, 21.2, 1.95), color=7)
    mb.add_bone("cloak_back_lower", "cloak_back_upper", (0.0, 14.2, 3.05), color=7)
    # Side-cloak pivots sit slightly inboard of the shoulder so rx<0/rz>0 flares back/out
    # cleanly while ry>0 swings cloak_side_r gracefully forward around the tucked arm in hero_ref.
    mb.add_bone("cloak_side_r", "cloak_collar", (2.35, 21.15, 0.15), color=7)
    mb.add_bone("cloak_side_l", "cloak_collar", (-2.35, 21.15, 0.15), color=7)

    # Neck, head, face
    mb.add_bone("neck", "chest", (0.0, 22.8, 0.05), color=5)
    mb.add_bone("head", "neck", (0.0, 23.9, 0.0), color=5)
    mb.add_bone("brow_r", "head", (1.38, 27.14, -2.56), color=6)
    mb.add_bone("brow_l", "head", (-1.38, 27.14, -2.56), color=6)
    mb.add_bone("face_expr", "head", (0.0, 25.75, -2.56), color=5)

    # Modular tilted bent-tip scholar hat (default ON)
    mb.add_bone("scholar_hat", "head", HAT_ORIGIN, visible=True, color=7)
    tip_piv = _local_pt(HAT_ORIGIN, HAT_ROT, (2.25, 4.70, 0.72))
    star_piv = _local_pt(HAT_ORIGIN, HAT_ROT, (2.52, 0.96, -3.12))
    mb.add_bone("hat_tip", "scholar_hat", tip_piv, color=7)
    mb.add_bone("hat_star_clasp", "scholar_hat", star_piv, visible=True, color=3)
    mb.add_bone("hat_plain_buckle", "scholar_hat", star_piv, visible=False, color=3)

    # Wavy silver-lavender hair (crown stays on hair_base so it never sways through the hat cone)
    mb.add_bone("hair_base", "head", (0.0, 27.3, 0.1), color=6)
    mb.add_bone("hair_bang_c", "hair_base", (0.0, 28.85, -2.62), color=6)
    mb.add_bone("hair_bang_r", "hair_base", (1.55, 28.50, -2.58), color=6)
    mb.add_bone("hair_bang_l", "hair_base", (-1.60, 28.90, -2.58), color=6)
    mb.add_bone("hair_side_r", "hair_base", (2.92, 26.85, -1.70), color=6)
    mb.add_bone("hair_side_l", "hair_base", (-2.92, 26.95, -1.70), color=6)
    mb.add_bone("hair_flare_r", "hair_base", (3.00, 26.55, 0.95), color=6)
    mb.add_bone("hair_flare_l", "hair_base", (-3.00, 26.75, 0.95), color=6)
    mb.add_bone("hair_back_upper", "hair_base", (0.0, 27.05, 2.55), color=6)
    mb.add_bone("hair_back_lower", "hair_base", (0.0, 24.90, 2.75), color=6)

    # Arms (sleeker & +0.7u higher than Ember; prop_manual matches Ember's delta from left_hand)
    mb.add_bone("right_upper_arm", "chest", (3.22, 21.75, 0.05), color=4)
    mb.add_bone("right_forearm", "right_upper_arm", (3.82, 17.55, 0.05), color=5)
    mb.add_bone("right_hand", "right_forearm", (3.82, 14.05, 0.05), color=5)

    mb.add_bone("left_upper_arm", "chest", (-3.22, 21.75, 0.05), color=4)
    mb.add_bone("left_forearm", "left_upper_arm", (-3.82, 17.55, 0.05), color=5)
    mb.add_bone("left_hand", "left_forearm", (-3.82, 14.05, 0.05), color=5)
    mb.add_bone("prop_manual", "left_hand", (-3.82, 12.60, -0.80), visible=False, color=2)

    # Legs centered at X = ±1.60 (clean inner clearance between boot cuffs)
    mb.add_bone("right_thigh", "pelvis", (1.60, 13.65, 0.0), color=1)
    mb.add_bone("right_shin", "right_thigh", (1.60, 8.00, 0.0), color=1)
    mb.add_bone("right_foot", "right_shin", (1.60, 2.40, 0.0), color=2)

    mb.add_bone("left_thigh", "pelvis", (-1.60, 13.65, 0.0), color=1)
    mb.add_bone("left_shin", "left_thigh", (-1.60, 8.00, 0.0), color=1)
    mb.add_bone("left_foot", "left_shin", (-1.60, 2.40, 0.0), color=2)

    # Held-item grip anchors
    mb.add_anchor("right_grip", "right_hand", (3.82, 12.45, -0.35))
    mb.add_anchor("left_grip", "left_hand", (-3.82, 12.45, -0.35))


def _build_head_and_face(mb: ModelBuilder) -> None:
    # Slim visible neck (slightly sleeker than Ember, cleanly visible inside cloak V-collar)
    mb.add_cube("neck_core", "neck", (-0.92, 22.05, -0.86), (0.92, 24.20, 0.96),
                mat="skin_neck", stage="blockout", face_tags={"north": "neck_front"})

    # Bare head: 5.56 W x 5.80 H x 5.10 D (23.80..29.60)
    mb.add_cube(
        "head_core", "head",
        (-2.78, 23.80, -2.56), (2.78, 29.60, 2.54),
        mat="skin",
        face_px={"north": FACE_BASE_PX},
        face_mats={"up": "hair_inner", "south": "hair_inner"},
        face_tags={"north": "face_base", "east": "head_side_r", "west": "head_side_l", "down": "chin_under"},
        stage="blockout",
    )

    # Small sculpted ears peeking cleanly between cheek lock and cascading wavy side hair
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"ear_{side}", "head", (sgn * 3.04, 25.30, -0.02), (0.62, 1.54, 1.08),
                     rot=(0.0, -sgn * 10.0, sgn * 3.0), mat="skin_ear",
                     face_tags={"east" if sgn > 0 else "west": "ear_outer"}, stage="blockout")
        mb.add_box_c(f"ear_rim_{side}", "head", (sgn * 3.22, 25.84, 0.0), (0.32, 0.34, 0.92),
                     rot=(0.0, -sgn * 10.0, sgn * 3.0), mat="skin_ear", shade_bias=0.04, stage="detail")

    # Soft, calm 3D slate-lavender-grey eyebrows (more level/relaxed than Ember's)
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        bn = f"brow_{side}"
        mb.add_box_c(f"brow_{side}_in", bn, (sgn * 1.22, 27.40, -2.56), (1.02, 0.36, 0.26),
                     rot=(0.0, 0.0, sgn * 2.0), mat="brow", no_shadow=True, stage="detail")
        mb.add_box_c(f"brow_{side}_out", bn, (sgn * 1.94, 27.38, -2.54), (0.62, 0.30, 0.25),
                     rot=(0.0, 0.0, -sgn * 4.5), mat="brow", no_shadow=True, stage="detail")

    # UV-switched cutout expression planes (0.06u proud of head_core.north -> zero z-fight)
    mb.add_plane_north(
        "face_eyes", "face_expr",
        -2.68, 25.05, 2.68, 27.10, -2.62,
        px=EYE_SPRITE_PX, uv_slot="eyes", tag="eyes:gentle_smile", stage="detail",
    )
    mb.add_plane_north(
        "face_mouth", "face_expr",
        -1.20, 24.12, 1.20, 25.04, -2.62,
        px=MOUTH_SPRITE_PX, uv_slot="mouth", tag="mouth:gentle_smile", stage="detail",
    )


def _build_scholar_hat(mb: ModelBuilder) -> None:
    """Broad fabric brim and a folded, articulated scholar's cap."""
    ho, hr = HAT_ORIGIN, HAT_ROT
    brim_fm = {"down": "hat_under", "up": "hat_hi"}

    # Broad chords replace concentric voxel stairs. The seat of the crown
    # stays flat; the outermost panels slope gently and lap inside the felt.
    _add_local_box(mb, "hat_brim_seat", "scholar_hat", ho, hr,
                   (-4.16, -0.42, -5.72), (4.16, 0.36, 5.61),
                   mat="hat", face_mats=brim_fm, stage="blockout")
    _add_local_box(mb, "hat_brim_front", "scholar_hat", ho, hr,
                   (-2.24, -0.42, -6.39), (2.24, 0.36, -5.72),
                   mat="hat", face_mats=brim_fm, stage="blockout")
    _add_frame_box_c(mb, "hat_brim_back", "scholar_hat", ho, hr,
                     (0, -0.16, 5.92), (4.62, 0.78, 0.95), (19, 0, 0),
                     mat="hat", face_mats=brim_fm, stage="blockout")
    for side, sign in (("r", 1), ("l", -1)):
        for i, (x, drop, width, depth, slope) in enumerate((
            (4.77, 0.10, 1.54, 9.64, 6),
            (5.91, 0.27, 1.12, 7.55, 11),
            (6.70, 0.46, 0.91, 5.35, 16),
        )):
            _add_frame_box_c(mb, f"hat_brim_{side}_{i}", "scholar_hat", ho, hr,
                             (sign * x, -drop, -0.05), (width, 0.78, depth),
                             (1, 0, -sign * slope), mat="hat", face_mats=brim_fm, stage="blockout")

    # The crown stays inside the unbroken band. Offset the upper folds
    # towards the trailing side, with the long ridge nearly level in world space.
    _add_oct_prism(mb, "hat_cone_0", "scholar_hat", ho, hr, -0.04, -0.22, 1.64, -0.04, 3.88, 3.84, "blockout", -0.03)
    _add_oct_prism(mb, "hat_cone_1", "scholar_hat", ho, hr, 0.04, 1.38, 2.57, 0.02, 3.54, 3.50, "blockout", 0.01)
    _add_oct_prism(mb, "hat_cone_2", "scholar_hat", ho, hr, 0.30, 2.32, 3.49, 0.10, 2.88, 2.84, "blockout", 0.05)
    _add_oct_prism(mb, "hat_cone_3", "scholar_hat", ho, hr, 0.76, 3.16, 4.22, 0.24, 2.27, 2.25, "blockout", 0.07)
    _add_frame_box_c(mb, "hat_cone_fold", "scholar_hat", ho, hr,
                     (1.36, 4.24, 0.30), (3.76, 1.76, 3.58), (-9, 0, 19),
                     mat="hat", face_mats={"up": "hat_hi"}, shade_bias=0.08, stage="blockout")
    _add_frame_box_c(mb, "hat_cone_ridge", "scholar_hat", ho, hr,
                     (2.15, 5.01, 0.34), (3.32, 1.67, 2.59), (-12, 0, 12),
                     mat="hat_hi", face_mats={"down": "hat_under"}, shade_bias=0.04, stage="blockout")

    # One broad turnover, a hanging panel, then a short turned-out end.
    tip_segs = [
        ("hat_tip_0", (3.51, 5.23, 0.44), (2.06, 1.72, 2.20), (-12, 0, 7), 0.07),
        ("hat_tip_1", (4.29, 4.32, 0.55), (1.17, 2.98, 1.64), (-7, 4, 27), -0.02),
        ("hat_tip_2", (5.25, 3.31, 0.63), (1.98, 0.96, 1.16), (-6, 0, -1), 0.01),
        ("hat_tip_3", (5.94, 2.79, 0.71), (0.90, 1.58, 1.01), (-4, 0, 17), 0.04),
    ]
    for nm, lc, sz, lr, bias in tip_segs:
        _add_frame_box_c(mb, nm, "hat_tip", ho, hr, lc, sz, lr,
                         mat="hat", face_mats={"down": "hat_under", "up": "hat_hi"},
                         shade_bias=bias, stage="blockout")

    # A dark leather band wraps the base of the cap.
    bcx, bcz, b_rad = -0.04, -0.04, 3.95
    side_len = 2.0 * (b_rad + 0.14) * 0.422
    for k in range(8):
        ang_deg = k * 45.0
        ar = math.radians(ang_deg)
        # Local +Z rotated by Ry(ang) gives outward normal (sin(ang), 0, cos(ang))
        lx = bcx + b_rad * math.sin(ar)
        lz = bcz + b_rad * math.cos(ar)
        bh = 1.16 if (k % 2 == 0) else 1.11  # 0.025u top/bottom step prevents corner z-fight
        _add_frame_box_c(
            mb, f"hat_band_{k}", "scholar_hat", ho, hr,
            (lx, 0.90, lz), (side_len, bh, 0.30), (0.0, ang_deg, 0.0),
            mat="hat_band", shade_bias=-0.02 if (k % 2) else 0.02, stage="detail",
        )
    # Subtle rear band seam keeper (k=0 is +Z rear)
    _add_frame_box_c(mb, "hat_band_back_tab", "scholar_hat", ho, hr,
                     (bcx, 0.90, bcz + b_rad + 0.12), (0.72, 1.24, 0.26), (0.0, 0.0, 0.0),
                     mat="leather_dark", stage="detail")

    # Both fasteners share the same angled panel above the brim.
    star_ang = math.radians(142.0)
    sr = b_rad + 0.29
    star_pos = _local_pt(ho, hr, (bcx + sr * math.sin(star_ang), 1.86, bcz + sr * math.cos(star_ang)))
    star_rot = _compose_rot(hr, (-2.0, -32.0, 5.0))
    _add_four_point_star(mb, "hat_star", "hat_star_clasp", star_pos, star_rot, 2.52, 2.76, stage="detail")

    bk_ang = math.radians(135.0)
    bkr = b_rad + 0.18
    bk_pos = _local_pt(ho, hr, (bcx + bkr * math.sin(bk_ang), 1.35, bcz + bkr * math.cos(bk_ang)))
    bk_rot = _compose_rot(hr, (0.0, -45.0, 0.0))
    mb.add_hollow_buckle("hat_buckle_plain", "hat_plain_buckle", bk_pos,
                         1.52, 1.40, 0.34, 0.28, rot=bk_rot, mat="brass", prong=True, stage="detail")


def _build_hair(mb: ModelBuilder) -> None:
    """Lush wavy silver-lavender hair: finished crown tucked inside hat cone + S-curving curls."""
    # --- 1. Inner skull cap & complete finished crown (strictly tucked inside scholar_hat cone!) ---
    # Note: hat tilts down on +X and +Z, so upper crown stays softly rounded & tapered around
    # x in [-2.6, +2.6], z in [-2.4, +2.5], peaking cleanly at Y ~= 31.45u (1.843 b at 0.9375F).
    mb.add_cube("hair_cap_top", "hair_base", (-2.84, 28.95, -2.60), (2.84, 29.72, 2.58),
                mat="hair", shade_bias=0.0, stage="blockout")
    mb.add_cube("hair_cap_dome", "hair_base", (-2.05, 29.62, -1.70), (2.15, 30.52, 1.71),
                mat="hair", shade_bias=0.05, stage="blockout")
    mb.add_cube("hair_cap_back", "hair_base", (-2.92, 23.60, 0.72), (2.92, 29.15, 2.94),
                mat="hair", shade_bias=-0.08, stage="blockout")
    mb.add_cube("hair_cap_side_r", "hair_base", (2.48, 26.05, -2.50), (3.16, 29.05, 2.48),
                mat="hair", shade_bias=-0.04, stage="blockout")
    mb.add_cube("hair_cap_side_l", "hair_base", (-3.16, 26.05, -2.50), (-2.48, 29.11, 2.48),
                mat="hair", shade_bias=-0.04, stage="blockout")
    mb.add_cube("hair_cap_nape", "hair_base", (-2.50, 22.95, 1.38), (2.50, 24.85, 2.92),
                mat="hair_inner", shade_bias=-0.16, stage="blockout")
    # Smooth front hairline cap (blends into bangs when HAT OFF, tucked cleanly inside hat cone!)
    mb.add_box_c("hair_line_front", "hair_base", (0.0, 29.16, -2.36), (5.36, 0.88, 0.76),
                 rot=(16.0, 0.0, 0.0), mat="hair", shade_bias=0.0, stage="blockout")

    # Parallel slopes carry the off-centre part over the dome to the bangs
    # and nape without crossing at the forehead when the hat is removed.
    for side, sign in (("r", 1), ("l", -1)):
        for name, (x, y, z), sz, (rx, ry, rz), mat in (
            ("part", (1.26, 30.61, 0.05), (1.97, 1.02, 3.18), (-1, 0, -9), "hair_hi"),
            ("roll", (2.23, 29.78, 0.05), (1.15, 1.84, 2.88), (0, 0, 39), "hair"),
            ("side", (2.86, 28.04, 0.16), (1.10, 3.00, 4.10), (-2, 0, 8), "hair"),
            ("front", (1.38, 29.89, -1.96), (1.89, 1.15, 2.18), (-39, 0, -9), "hair"),
            ("temple", (2.36, 28.79, -1.85), (1.31, 2.13, 1.30), (17, -15, 20), "hair"),
            ("rear", (1.39, 29.89, 2.03), (1.95, 1.17, 2.19), (38, 0, -9), "hair"),
            ("back", (1.59, 28.20, 2.43), (2.08, 2.82, 1.10), (-12, 8, 5), "hair"),
        ):
            mb.add_box_c(f"crown_{name}_{side}", "hair_base", (sign * x, y, z), sz,
                         rot=(rx, sign * ry, sign * rz), mat=mat, shade_bias=0.02, stage="detail")
    mb.add_box_c("crown_crest", "hair_base", (-0.15, 30.97, 0.03), (1.58, 0.83, 3.05),
                 rot=(-1, 0, 3), mat="hair_hi", shade_bias=0.06, stage="detail")
    mb.add_box_c("crown_front", "hair_base", (-0.15, 30.16, -1.95), (1.71, 1.12, 2.30),
                 rot=(-39, 0, 3), mat="hair_hi", shade_bias=0.04, stage="detail")
    mb.add_box_c("crown_rear", "hair_base", (-0.15, 30.15, 2.06), (1.63, 1.12, 2.29),
                 rot=(38, 0, 3), mat="hair_hi", shade_bias=0.02, stage="detail")
    mb.add_box_c("crown_back", "hair_base", (0.0, 28.36, 2.78), (2.26, 2.89, 1.03),
                 rot=(-12, 0, 0), mat="hair", shade_bias=0.04, stage="detail")

    # The central bang ends just between the brows. A longer wing sweeps
    # across her right temple; on the other side the hair turns down sooner.
    mb.add_lock_chain("bang_c_main", "hair_bang_c", (-0.01, 29.61, -2.72), [
        (1.38, 1.43, 0.94, (9, 0, 3), 0.01),
        (0.90, 1.24, 0.78, (1, 1, -5), 0.03),
    ], mat="hair_hi", stage="blockout")
    mb.add_lock_chain("bang_r_main", "hair_bang_r", (1.39, 29.21, -2.51), [
        (1.61, 1.41, 1.05, (8, -8, 29), 0.0),
        (1.26, 1.41, 0.98, (3, -12, 46), 0.03),
        (0.95, 1.18, 0.86, (-5, -19, 69), 0.04),
    ], mat="hair_hi", stage="blockout")
    mb.add_lock_chain("bang_l_main", "hair_bang_l", (-1.79, 29.42, -2.61), [
        (1.53, 1.84, 0.96, (7, 8, -22), 0.02),
        (1.22, 1.08, 0.94, (-3, 15, -39), 0.02),
        (0.94, 1.04, 0.86, (-5, 21, -9), 0.06),
    ], mat="hair_hi", stage="blockout")
    for side, sign in (("r", 1), ("l", -1)):
        mb.add_box_c(f"bang_{side}_root", f"hair_bang_{side}", (sign * 1.21, 29.06, -2.56),
                     (1.62, 1.16, 0.83), rot=(11, -sign * 4, sign * 9), mat="hair", stage="detail")
        mb.add_box_c(f"bang_{side}_temple", f"hair_bang_{side}", (sign * 2.86, 27.74, -1.94),
                     (1.33, 2.41, 1.48), rot=(5, -sign * 16, sign * 24), mat="hair", stage="blockout")

    # Full cheek locks curl across the jaw, leaving room for the ears. One
    # falls to the collar, the other flips out above the shoulder.
    mb.add_lock_chain("side_r_cheek", "hair_side_r", (3.22, 27.23, -2.10), [
        (1.18, 1.93, 1.32, (4, -8, -2), -0.05),
        (1.22, 1.72, 1.14, (14, -11, -20), 0.02),
        (0.86, 0.82, 0.95, (12, -8, -25), 0.06),
        (0.72, 0.65, 0.74, (1, -6, -16), 0.05),
    ], mat="hair_hi", stage="blockout")
    mb.add_lock_chain("side_r_curl", "hair_side_r", (3.09, 25.20, -1.04), [
        (1.08, 1.35, 1.33, (10, -7, -11), -0.09),
        (0.83, 1.26, 1.05, (10, -12, 18), 0.05),
    ], mat="hair", stage="detail")
    mb.add_lock_chain("side_l_cheek", "hair_side_l", (-3.19, 27.32, -2.05), [
        (1.25, 1.75, 1.40, (6, 6, 3), -0.06),
        (1.08, 1.52, 1.16, (9, 10, -8), 0.01),
        (0.91, 1.10, 0.96, (-6, 14, -26), 0.06),
    ], mat="hair_hi", stage="blockout")
    mb.add_lock_chain("side_l_curl", "hair_side_l", (-2.83, 25.35, -1.83), [
        (1.22, 1.99, 1.31, (13, 8, 4), -0.06),
        (1.04, 1.12, 1.29, (10, 6, 24), 0.03),
        (0.74, 0.56, 0.91, (4, 4, 8), 0.05),
    ], mat="hair", stage="detail")

    # Group the side masses behind the ears into one deep roll and an airy
    # counter-curl. A longer, loose S sweeps past the right shoulder.
    for side, sign in (("r", 1), ("l", -1)):
        bn = f"hair_flare_{side}"
        mb.add_box_c(f"flare_{side}_temple", bn, (sign * 3.24, 26.87, -0.24), (1.10, 1.41, 1.88),
                     rot=(-6, -sign * 10, sign * 18), mat="hair", stage="detail")
        mb.add_lock_chain(f"flare_{side}_roll", bn, (sign * 2.93, 26.75, 1.37), [
            (1.53, 1.82, 1.96, (-10, sign * 4, sign * 24), -0.04),
            (1.41, 1.46, 1.82, (-18, sign * 9, -sign * 12), -0.03),
            (1.14, 1.12, 1.43, (-12, sign * 6, sign * 16), 0.0),
        ], mat="hair", stage="blockout")
        mb.add_lock_chain(f"flare_{side}_front", bn, (sign * 3.03, 25.15, 1.19), [
            (1.25, 1.14, 1.31, (10, -sign * 10, sign * 31), 0.03),
            (1.02, 1.01, 1.14, (3, -sign * 8, -sign * 14), 0.05),
        ], mat="hair_hi", stage="detail")
    mb.add_lock_chain("flare_r_outer", "hair_flare_r", (3.44, 25.12, 1.82), [
        (1.40, 1.49, 1.44, (-14, 8, 47), 0.01),
        (1.20, 1.79, 1.26, (-9, 4, 61), 0.05),
        (1.03, 1.67, 1.10, (-3, 3, 8), 0.04),
        (0.84, 1.25, 0.89, (-5, 4, -6), 0.03),
    ], mat="hair_hi", stage="blockout")
    mb.add_lock_chain("flare_r_ribbon", "hair_flare_r", (3.22, 24.88, 2.54), [
        (1.26, 1.77, 1.30, (-18, 13, 43), -0.03),
        (1.04, 1.44, 1.20, (-17, 7, 22), 0.04),
        (0.88, 1.10, 0.93, (-12, 9, -6), 0.05),
    ], mat="hair", stage="detail")
    mb.add_lock_chain("flare_l_outer", "hair_flare_l", (-3.26, 25.78, 1.58), [
        (1.39, 1.55, 1.32, (-18, -8, -42), 0.03),
        (1.22, 1.31, 1.20, (-13, -4, -24), 0.02),
        (0.91, 0.88, 1.01, (-8, -6, 14), 0.03),
    ], mat="hair_hi", stage="blockout")

    # Broad, overlapping waves break at different heights. The second layer
    # moves separately with the existing lower-hair bone.
    for i, (x, y, z, w, ry, roll, bend, length) in enumerate((
        (-2.20, 27.40, 2.45, 2.04, -18, -19, 7, 1.62),
        (-0.96, 27.55, 2.89, 2.15, -7, -8, -19, 1.46),
        (0.57, 27.33, 3.02, 2.11, 5, 11, -8, 1.83),
        (1.99, 27.09, 2.55, 2.02, 17, 18, 4, 1.57),
    )):
        mb.add_lock_chain(f"back_wave_{i}", "hair_back_upper", (x, y, z), [
            (w, 2.12, 1.19, (-15, ry, roll), -0.02),
            (w * 0.84, length, 1.04, (-23, ry, bend), 0.02),
            (w * 0.66, length * 0.72, 0.93, (-6, ry, roll), 0.04),
        ], mat="hair", stage="blockout")
    for i, (x, y, z, roll, length) in enumerate((
        (-1.72, 25.25, 3.51, -12, 1.22),
        (-0.49, 25.17, 3.16, -4, 2.06),
        (1.05, 25.22, 3.05, 11, 1.76),
        (2.23, 25.05, 3.26, 18, 1.94),
    )):
        mb.add_lock_chain(f"back_low_{i}", "hair_back_lower", (x, y, z), [
            (1.85, 1.94, 1.24, (-14, roll * 0.7, roll), -0.09),
            (1.42, length, 1.01, (-11, roll * 0.7, -roll * 0.45), -0.02),
        ], mat="hair", stage="detail")


def _build_torso_tunic_and_vest(mb: ModelBuilder) -> None:
    """Cream linen tunic, open deep plum-purple vest, left-chest leather strap, and split lower hem."""
    # --- Pelvis / hips (dark plum-brown trousers beneath tunic/vest) ---
    mb.add_cube("pelvis_low", "pelvis", (-2.68, 13.52, -1.62), (2.68, 15.40, 1.64),
                mat="trouser", stage="blockout")
    mb.add_cube("pelvis_up", "pelvis", (-2.48, 15.25, -1.56), (2.48, 16.65, 1.58),
                mat="vest", shade_bias=-0.02, stage="blockout")
    mb.add_cube("pelvis_crotch", "pelvis", (-0.68, 13.28, -1.40), (0.68, 13.80, 1.40),
                mat="trouser", shade_bias=-0.10, stage="detail")

    # --- Split / pleated lower tunic & layered vest flaps (lyra_torso.png!) ---
    # Front-right cream tunic flap + outer-right vest lower flap (ending Y~=11.6 / 12.8, tucked under belt 15.6)
    mb.add_box_c("tunic_fr_in", "tunic_front_r", (0.72, 13.70, -1.78), (1.18, 4.02, 0.36),
                 rot=(7.0, -4.0, 5.0), mat="tunic", shade_bias=0.04,
                 face_tags={"north": "tunic_pleat"}, stage="blockout")
    mb.add_box_c("tunic_fr_out", "tunic_front_r", (1.82, 13.60, -1.72), (1.42, 4.20, 0.36),
                 rot=(6.0, -10.0, 7.0), mat="tunic", shade_bias=-0.02,
                 face_tags={"north": "tunic_pleat"}, stage="detail")
    mb.add_box_c("tunic_fr_side", "tunic_front_r", (2.68, 13.66, -0.05), (0.36, 4.10, 2.95),
                 rot=(0.0, 0.0, 8.0), mat="tunic", shade_bias=-0.05, stage="detail")
    mb.add_box_c("vest_fr_flap", "tunic_front_r", (1.86, 14.26, -1.90), (1.58, 3.04, 0.32),
                 rot=(7.5, -10.0, 8.0), mat="vest", shade_bias=0.02,
                 face_tags={"north": "vest_flap"}, stage="detail")
    mb.add_box_c("vest_fr_side", "tunic_front_r", (2.82, 14.30, -0.05), (0.32, 2.98, 3.08),
                 rot=(0.0, 0.0, 9.0), mat="vest", shade_bias=-0.03, stage="detail")

    # Front-left cream tunic flaps (slightly asymmetric stepped hem: inner Y~=11.7, outer Y~=11.25!)
    mb.add_box_c("tunic_fl_in", "tunic_front_l", (-0.68, 13.72, -1.78), (1.16, 3.96, 0.36),
                 rot=(7.0, 4.0, -5.0), mat="tunic", shade_bias=0.06,
                 face_tags={"north": "tunic_pleat"}, stage="blockout")
    mb.add_box_c("tunic_fl_out", "tunic_front_l", (-1.88, 13.46, -1.70), (1.48, 4.48, 0.36),
                 rot=(6.5, 10.0, -8.0), mat="tunic", shade_bias=0.02,
                 face_tags={"north": "tunic_pleat"}, stage="blockout")
    mb.add_box_c("tunic_fl_side", "tunic_front_l", (-2.70, 13.56, -0.05), (0.36, 4.26, 2.95),
                 rot=(0.0, 0.0, -8.0), mat="tunic", shade_bias=-0.04, stage="detail")
    # Deep plum-purple vest lower flap on front-left (ending Y~=12.75, matches lyra_torso.png!)
    mb.add_box_c("vest_fl_flap", "tunic_front_l", (-1.92, 14.24, -1.88), (1.62, 3.08, 0.32),
                 rot=(8.0, 10.0, -9.0), mat="vest", shade_bias=0.03,
                 face_tags={"north": "vest_flap"}, stage="blockout")
    mb.add_box_c("vest_fl_side", "tunic_front_l", (-2.84, 14.28, -0.05), (0.32, 3.00, 3.08),
                 rot=(0.0, 0.0, -9.0), mat="vest", shade_bias=-0.02, stage="detail")

    # Rear tunic hem + vest tail (cleanly behind pelvis, in front of cloak_back)
    mb.add_box_c("tunic_b_r", "tunic_back", (1.22, 13.60, 1.78), (2.48, 4.18, 0.36),
                 rot=(-6.0, 4.0, 4.0), mat="tunic", shade_bias=-0.06, stage="detail")
    mb.add_box_c("tunic_b_l", "tunic_back", (-1.22, 13.60, 1.78), (2.48, 4.18, 0.36),
                 rot=(-6.0, -4.0, -4.0), mat="tunic", shade_bias=-0.06, stage="detail")
    mb.add_box_c("vest_b_flap", "tunic_back", (0.0, 14.28, 1.92), (5.05, 2.98, 0.30),
                 rot=(-7.0, 0.0, 0.0), mat="vest", shade_bias=-0.04, stage="detail")

    # --- Waist (narrow sculpted point, cream tunic center + open plum vest) ---
    mb.add_cube("waist_core", "waist", (-2.28, 16.45, -1.46), (2.28, 18.35, 1.50),
                mat="tunic", shade_bias=-0.02, stage="blockout", face_tags={"north": "tunic_front"})
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"waist_vest_f_{side}", "waist", (sgn * 1.48, 17.40, -1.48), (1.72, 1.88, 0.32),
                     rot=(0.0, 0.0, -sgn * 6.0), mat="vest", shade_bias=-0.02, stage="detail")
        mb.add_box_c(f"waist_vest_s_{side}", "waist", (sgn * 2.28, 17.40, 0.02), (0.34, 1.86, 3.02),
                     rot=(0.0, 0.0, -sgn * 7.0), mat="vest", shade_bias=-0.04, stage="detail")
    mb.add_box_c("waist_vest_b", "waist", (0.0, 17.40, 1.50), (4.62, 1.86, 0.30),
                 mat="vest", shade_bias=-0.05, stage="detail")

    # --- Chest (sleeker sculpted torso, cream linen center + open plum vest + left leather strap) ---
    mb.add_cube("chest_core", "chest", (-2.56, 18.18, -1.54), (2.56, 22.50, 1.58),
                mat="tunic", stage="blockout", face_tags={"north": "tunic_front"},
                face_mats={"east": "vest", "west": "vest", "south": "vest", "down": "vest_dark"})
    mb.add_cube("chest_upper", "chest", (-2.66, 20.30, -1.48), (2.66, 22.28, 1.52),
                mat="tunic", shade_bias=0.03, stage="detail")
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"shoulder_slope_{side}", "chest", (sgn * 1.98, 22.26, 0.02), (1.66, 0.58, 2.88),
                     rot=(0.0, 0.0, -sgn * 12.0), mat="cloak_dark", shade_bias=0.05, stage="detail")
    # Subtle restrained adult chest contour (cream tunic visible in center opening)
    mb.add_box_c("chest_front_up", "chest", (0.0, 20.32, -1.52), (4.48, 2.15, 0.64),
                 rot=(9.0, 0.0, 0.0), mat="tunic", shade_bias=0.04,
                 face_tags={"north": "tunic_front"}, stage="detail")
    mb.add_box_c("chest_front_low", "chest", (0.0, 18.72, -1.52), (4.24, 1.48, 0.58),
                 rot=(-9.0, 0.0, 0.0), mat="tunic", shade_bias=-0.02,
                 face_tags={"north": "tunic_front"}, stage="detail")
    # Subtle vertical center linen pleat
    mb.add_box_c("tunic_placket", "chest", (0.05, 19.65, -1.74), (0.68, 3.60, 0.26),
                 rot=(2.0, 0.0, 0.0), mat="tunic", shade_bias=0.07, stage="detail")

    # Open deep plum-purple vest panels flanking the cream tunic (gentle V-lapel)
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"vest_f_up_{side}", "chest", (sgn * 1.72, 20.30, -1.68), (1.72, 2.35, 0.36),
                     rot=(9.0, 0.0, -sgn * 8.0), mat="vest", shade_bias=0.03, stage="blockout")
        mb.add_box_c(f"vest_f_low_{side}", "chest", (sgn * 1.64, 18.68, -1.68), (1.92, 1.62, 0.36),
                     rot=(-9.0, 0.0, -sgn * 5.0), mat="vest", shade_bias=-0.02, stage="blockout")
        mb.add_box_c(f"vest_s_{side}", "chest", (sgn * 2.52, 20.05, -0.035), (0.36, 3.75, 3.29),
                     rot=(0.0, 0.0, -sgn * 5.0), mat="vest", shade_bias=-0.04, stage="detail")
    mb.add_box_c("vest_back", "chest", (0.0, 20.15, 1.58), (5.04, 3.85, 0.30),
                 mat="vest", shade_bias=-0.05, stage="detail")

    # Iconic vertical warm dark-brown leather strap on the left chest (lyra_torso.png!)
    mb.add_box_c("chest_strap_l_up", "chest", (-1.32, 20.22, -1.86), (0.86, 2.55, 0.28),
                 rot=(9.0, 0.0, -3.0), mat="leather", shade_bias=0.04,
                 face_tags={"north": "leather_strap"}, stage="detail")
    mb.add_box_c("chest_strap_l_low", "chest", (-1.26, 18.62, -1.86), (0.86, 1.68, 0.28),
                 rot=(-9.0, 0.0, -2.0), mat="leather", shade_bias=0.02,
                 face_tags={"north": "leather_strap"}, stage="detail")
    mb.add_box_c("waist_strap_l", "waist", (-1.24, 17.35, -1.68), (0.86, 1.92, 0.28),
                 rot=(0.0, 0.0, -1.0), mat="leather", shade_bias=0.0,
                 face_tags={"north": "leather_strap"}, stage="detail")


def _build_belt_and_hip_book(mb: ModelBuilder) -> None:
    """Warm dark-brown waist belt, bold 3D hollow brass buckle, and thick leather-bound hip book."""
    bo = (0.0, 16.22, 0.0)
    br = (0.0, 0.0, -1.0)
    mb.add_ring_wrap("belt_band", "belt", bo, 4.98, 3.28, 1.24, 0.36, rot=br, mat="leather", stage="blockout")
    for c in mb.cubes:
        if c.name == "belt_band_f":
            c.face_tags["north"] = "belt_front"

    # Bold centered 3D hollow square brass buckle (lyra_torso.png!)
    bk_pos = _local_pt(bo, br, (-0.05, 0.0, -2.02))
    mb.add_hollow_buckle("belt_buckle", "belt", bk_pos, 1.72, 1.64, 0.38, 0.33,
                         rot=br, mat="brass", prong=False, stage="detail")
    # Dark recessed leather backing inside the buckle window
    _add_local_box(mb, "belt_buckle_in", "belt", bo, br,
                   (-0.56, -0.46, -2.06), (0.46, 0.46, -1.78),
                   mat="leather_dark", stage="detail")
    # Subtle angled leather tail dipping down-left past the buckle (lyra_torso.png!)
    mb.add_box_c("belt_tail_l", "belt", (-1.62, 15.56, -2.02), (1.72, 0.62, 0.28),
                 rot=(4.0, 12.0, 24.0), mat="leather_hi", shade_bias=0.02, stage="detail")
    # Belt keeper loops
    _add_local_box(mb, "belt_loop_fr", "belt", bo, br,
                   (1.55, -0.70, -2.12), (2.12, 0.70, -1.76), mat="leather_dark", stage="detail")
    _add_local_box(mb, "belt_loop_fl", "belt", bo, br,
                   (-2.12, -0.68, -2.12), (-1.62, 0.68, -1.76), mat="leather_dark", stage="detail")
    _add_local_box(mb, "belt_loop_br", "belt", bo, br,
                   (1.30, -0.68, 1.76), (1.80, 0.68, 2.12), mat="leather_dark", stage="detail")
    _add_local_box(mb, "belt_loop_bl", "belt", bo, br,
                   (-1.80, -0.68, 1.76), (-1.30, 0.68, 2.12), mat="leather_dark", stage="detail")

    # --- Thick leather-bound hip book slung at a slight angle on right front-outer hip ---
    # Local -Z = front cover (facing front-right), +X = spine, -X = fore-edge (cream pages + clasp).
    ko = (2.48, 12.94, -2.56)
    kr = (4.0, -26.0, 14.0)
    # Front & back chestnut-brown leather covers (W=2.84, H=4.04, thick=0.28)
    _add_local_box(mb, "hbook_cov_f", "hip_book", ko, kr,
                   (-1.42, -2.02, -0.64), (1.42, 2.02, -0.36),
                   mat="book_cover", shade_bias=0.04,
                   face_px={"north": (21, 29)}, face_tags={"north": "hip_book_cover"},
                   stage="blockout")
    _add_local_box(mb, "hbook_cov_b", "hip_book", ko, kr,
                   (-1.42, -2.02, 0.36), (1.42, 2.02, 0.64),
                   mat="book_cover", shade_bias=-0.04, stage="blockout")
    # Spine (+X, strictly between covers in Z to avoid coplanar overlap) + 2 raised ribs
    _add_local_box(mb, "hbook_spine", "hip_book", ko, kr,
                   (1.14, -2.00, -0.36), (1.44, 2.00, 0.36),
                   mat="book_cover", shade_bias=-0.06, stage="detail")
    for idx, ry in enumerate((1.22, -1.32)):
        _add_local_box(mb, f"hbook_rib_{idx}", "hip_book", ko, kr,
                       (1.26, ry - 0.16, -0.66), (1.52, ry + 0.16, 0.66),
                       mat="leather_hi", shade_bias=0.04, stage="detail")
    # Recessed cream page block (visible on top, bottom, and fore-edge -X!)
    _add_local_box(mb, "hbook_pages", "hip_book", ko, kr,
                   (-1.24, -1.84, -0.36), (1.14, 1.84, 0.36),
                   mat="book_pages",
                   face_tags={"west": "book_edge_v", "up": "book_edge_h", "down": "book_edge_h"},
                   stage="blockout")
    # Horizontal brown leather strap wrapping the lower third (4 disjoint bars, zero overlap!)
    strap_c = _local_pt(ko, kr, (0.04, -0.78, 0.0))
    mb.add_ring_wrap("hbook_strap", "hip_book", strap_c, 2.52, 1.02, 0.64, 0.25,
                     rot=kr, mat="leather_hi", shade_bias=0.02, stage="detail")
    # Iconic 3D vertical brass clasp locking the fore-edge of the strap (lyra_torso.png!)
    _add_local_box(mb, "hbook_clasp", "hip_book", ko, kr,
                   (-1.40, -1.24, -0.82), (-0.96, -0.26, -0.44),
                   mat="brass", shade_bias=0.10, stage="detail")
    _add_local_box(mb, "hbook_clasp_lip", "hip_book", ko, kr,
                   (-1.54, -0.98, -0.70), (-1.26, -0.52, -0.18),
                   mat="brass", shade_bias=0.06, stage="detail")
    # Leather hanger strap tucked behind the back cover so the top cream pages stay cleanly visible
    _add_local_box(mb, "hbook_hanger", "hip_book", ko, kr,
                   (-0.36, 1.88, 0.40), (0.42, 3.05, 0.68),
                   mat="leather_dark", stage="detail")
    mb.add_box_c("hbook_hanger_link", "hip_book", (2.06, 15.48, -1.96), (0.76, 1.18, 0.46),
                 rot=(10.0, -22.0, 6.0), mat="leather_dark", stage="detail")


def _build_cloak_and_capelet(mb: ModelBuilder) -> None:
    """Draped shoulder capelet with gold trim, modular throat clasp, and long teal-lined constellation cloak."""
    # --- 1. Folded collar, V-opening & rear draped cowl (cloak_collar, cloak_hood) ---
    mb.add_box_c("collar_back", "cloak_collar", (0.0, 22.48, 1.48), (3.15, 1.05, 0.88),
                 rot=(-10.0, 0.0, 0.0), mat="cloak_dark", shade_bias=-0.02, stage="blockout")
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"collar_side_{side}", "cloak_collar", (sgn * 1.62, 22.36, 0.10), (0.96, 1.12, 2.85),
                     rot=(-10.0, -sgn * 6.0, sgn * 16.0), mat="cloak", shade_bias=0.02, stage="blockout")
        mb.add_box_c(f"collar_front_{side}", "cloak_collar", (sgn * 1.23, 22.23, -1.54), (2.54, 0.96, 1.08),
                     rot=(12.0, -sgn * 20.0, sgn * 24.0), mat="cloak", shade_bias=0.05, stage="blockout")
        # Inner diagonal front capelet flap anchored to collar (meets throat clasp cleanly with gold trim!)
        mb.add_box_c(f"cape_in_f_{side}", "cloak_collar", (sgn * 1.54, 21.32, -1.96), (3.22, 1.83, 0.51),
                     rot=(18.0, -sgn * 14.0, -sgn * 24.0), mat="cloak", shade_bias=0.04,
                     face_mats={"south": "cloak_teal"},
                     face_tags={"north": "cape_gold_edge"},
                     face_ppu={"north": 5.0}, stage="blockout")
    # Small dark throat backing directly behind the clasp (width != star h_base to avoid z-fight)
    mb.add_box_c("collar_clasp_pad", "cloak_collar", (0.0, 21.82, -2.12), (1.26, 0.96, 0.67),
                 rot=(10.0, 0.0, 0.0), mat="cloak_dark", stage="detail")
    # Rear upper capelet yoke (bridges left & right shoulder capelets cleanly)
    mb.add_box_c("cape_back_yoke", "cloak_collar", (0.0, 21.05, 2.08), (5.65, 2.85, 0.46),
                 rot=(-16.0, 0.0, 0.0), mat="cloak", shade_bias=0.02,
                 face_mats={"north": "cloak_teal"},
                 face_tags={"south": "cape_gold_edge"}, stage="blockout")

    # Soft folded cowl / hood resting around the upper back & shoulders (lyra_torso.png!)
    mb.add_box_c("hood_fold_c", "cloak_hood", (0.0, 21.65, 2.28), (4.45, 1.95, 1.28),
                 rot=(-22.0, 0.0, 0.0), mat="cloak", shade_bias=-0.04, stage="detail")
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"hood_fold_{side}", "cloak_hood", (sgn * 2.18, 22.05, 1.38), (1.65, 1.48, 1.85),
                     rot=(-16.0, sgn * 22.0, -sgn * 18.0), mat="cloak", shade_bias=0.0, stage="detail")

    # Modular 3D 4-point gold star throat clasp (default ON) vs plain brass clasp (default OFF)
    _add_four_point_star(mb, "throat_star", "throat_star_clasp",
                         (0.0, 21.82, -2.65), (16.0, 0.0, 0.0), 2.02, 2.22, stage="detail")
    mb.add_hollow_buckle("throat_buckle_plain", "throat_plain_clasp",
                         (0.0, 21.82, -2.65), 1.38, 1.32, 0.34, 0.28,
                         rot=(16.0, 0.0, 0.0), mat="brass", prong=False, stage="detail")

    # --- 2. Articulated draped shoulder capelets (generous bell covers shoulders with zero sleeve poke!) ---
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        bn = f"cape_shoulder_{side}"
        # Top sloped shoulder drape
        mb.add_box_c(f"cape_{side}_top", bn, (sgn * 3.38, 22.02, 0.10), (3.61, 0.70, 3.62),
                     rot=(0.0, 0.0, -sgn * 25.0), mat="cloak", shade_bias=0.06,
                     face_mats={"down": "cloak_teal"}, stage="blockout")
        # The gold edging stops at the inner V; the shoulder is uninterrupted purple.
        mb.add_box_c(f"cape_{side}_front", bn, (sgn * 3.60, 20.85, -1.58), (3.43, 2.44, 0.54),
                     rot=(19.0, -sgn * 16.0, -sgn * 17.0), mat="cloak", shade_bias=0.04,
                     face_mats={"south": "cloak_teal"}, stage="blockout")
        # Outer draped shoulder bell (clean purple edge matching lyra_torso.png; gold trim stays on front V!)
        mb.add_box_c(f"cape_{side}_out", bn, (sgn * 5.14, 20.66, 0.12), (0.52, 2.72, 3.48),
                     rot=(0.0, 0.0, sgn * 32.0), mat="cloak", shade_bias=0.01,
                     face_mats={"west" if sgn > 0 else "east": "cloak_teal"}, stage="blockout")
        # Front-outer & rear-outer bevel gussets closing the draped mantle corners cleanly
        mb.add_box_c(f"cape_{side}_fc", bn, (sgn * 4.66, 20.66, -1.16), (1.36, 2.16, 0.42),
                     rot=(20.0, -sgn * 46.0, -sgn * 18.0), mat="cloak", shade_bias=0.03, stage="detail")
        mb.add_box_c(f"cape_{side}_bc", bn, (sgn * 4.66, 20.66, 1.40), (1.36, 2.16, 0.42),
                     rot=(-20.0, sgn * 46.0, -sgn * 16.0), mat="cloak", shade_bias=-0.01, stage="detail")
        # Rear-outer shoulder drape meeting cape_back_yoke
        mb.add_box_c(f"cape_{side}_back", bn, (sgn * 3.56, 20.80, 1.72), (3.26, 2.32, 0.44),
                     rot=(-20.0, sgn * 16.0, -sgn * 18.0), mat="cloak", shade_bias=-0.02,
                     face_mats={"north": "cloak_teal"}, stage="detail")

    # --- 3. Long articulated rear A-line cloak (cloak_back_upper + cloak_back_lower, Y=21.4..6.4) ---
    # 5 gently faceted/pleated vertical panels, rich teal inner lining on all inward (north) faces!
    back_up_panels = [
        ("c", 0.0, 17.75, 2.58, 3.30, 7.45, (-9.5, 0.0, 0.0), 0.02, "cloak_back_up_c", 4.5),
        ("ir", 2.28, 17.72, 2.48, 2.55, 7.45, (-9.5, 12.0, 5.0), -0.02, "cloak_plain", 3.5),
        ("il", -2.28, 17.72, 2.48, 2.55, 7.45, (-9.5, -12.0, -5.0), -0.02, "cloak_plain", 3.5),
        ("or", 3.45, 17.65, 2.32, 2.15, 7.35, (-8.5, 24.0, 8.5), -0.05, "cloak_plain", 3.5),
        ("ol", -3.45, 17.65, 2.32, 2.15, 7.35, (-8.5, -24.0, -8.5), -0.05, "cloak_plain", 3.5),
    ]
    for tag, x, y, z, w, h, rot, bias, ftag, sppu in back_up_panels:
        mb.add_box_c(
            f"cloak_bu_{tag}", "cloak_back_upper", (x, y, z), (w, h, 0.36),
            rot=rot, mat="cloak", shade_bias=bias,
            face_mats={"north": "cloak_teal"},
            face_tags={"south": ftag, "north": "cloak_teal"},
            face_ppu={"south": sppu, "north": 3.0},
            stage="blockout" if tag in ("c", "ir", "il") else "detail",
        )

    back_low_panels = [
        ("c", 0.0, 10.42, 3.86, 3.80, 8.20, (-10.0, 0.0, 0.0), 0.02, "cloak_back_low_c", 4.5),
        ("ir", 2.74, 10.42, 3.70, 3.00, 8.20, (-10.0, 12.0, 7.0), -0.02, "cloak_hem", 4.0),
        ("il", -2.74, 10.42, 3.70, 3.00, 8.20, (-10.0, -12.0, -7.0), -0.02, "cloak_hem", 4.0),
        ("or", 4.22, 10.42, 3.42, 2.55, 8.18, (-9.5, 24.0, 10.0), -0.04, "cloak_hem", 4.0),
        ("ol", -4.22, 10.42, 3.42, 2.55, 8.18, (-9.5, -24.0, -10.0), -0.04, "cloak_hem", 4.0),
    ]
    for tag, x, y, z, w, h, rot, bias, ftag, sppu in back_low_panels:
        mb.add_box_c(
            f"cloak_bl_{tag}", "cloak_back_lower", (x, y, z), (w, h, 0.36),
            rot=rot, mat="cloak", shade_bias=bias,
            face_mats={"north": "cloak_teal", "down": "cloak_teal"},
            face_tags={"south": ftag, "north": "cloak_teal"},
            face_ppu={"south": sppu, "north": 3.0},
            stage="blockout" if tag in ("c", "ir", "il") else "detail",
        )

    # --- 4. Articulated side cloak wings (convex hinged polyline in a shared tilted frame!) ---
    # Every segment joins edge-to-edge along the same tilted Y axis, so the hero constellation face
    # is 100% unobstructed and inward teal faces never poke through the outer rear silhouette.
    def _add_wing_seg(
        name: str, bone: str, sgn: float,
        p0: tuple[float, float], p1: tuple[float, float],
        y0: float, y1: float, thick: float,
        bias: float, ftag: str, out_ppu: float, stg: str,
    ) -> None:
        wo = (sgn * 3.55, 20.30, 1.12)
        wr = (-6.5, 0.0, sgn * 10.5)
        x0, z0 = sgn * p0[0], p0[1]
        x1, z1 = sgn * p1[0], p1[1]
        dx, dz = x1 - x0, z1 - z0
        ln = math.hypot(dx, dz)
        ry = math.degrees(math.atan2(dx, dz))
        out_fn = "east" if sgn > 0 else "west"
        in_fn = "west" if sgn > 0 else "east"
        _add_frame_box_c(
            mb, name, bone, wo, wr,
            (0.5 * (x0 + x1), 0.5 * (y0 + y1), 0.5 * (z0 + z1)),
            (thick, y1 - y0, ln), (0.0, ry, 0.0),
            mat="cloak", shade_bias=bias,
            face_mats={in_fn: "cloak_teal", "down": "cloak_teal"},
            face_tags={out_fn: ftag, in_fn: "cloak_teal"},
            face_ppu={out_fn: out_ppu, in_fn: 3.0},
            stage=stg,
        )

    # Right side wing: 100% unobstructed hero constellation panel + crisp outer pleat + rear bridge
    _add_wing_seg("cloak_sr_hero", "cloak_side_r", 1.0,
                  (-0.32, -0.95), (0.72, 2.35), -14.25, 0.0, 0.36, 0.04, "cloak_constellation_r", 9.0, "blockout")
    _add_wing_seg("cloak_sr_pleat", "cloak_side_r", 1.0,
                  (0.64, 2.25), (-0.30, 2.98), -14.12, -0.05, 0.34, -0.03, "cloak_hem_side", 4.5, "blockout")
    _add_wing_seg("cloak_sr_bridge", "cloak_side_r", 1.0,
                  (-0.22, 2.90), (-1.92, 2.52), -14.02, -0.10, 0.32, -0.05, "cloak_hem_side", 3.5, "detail")

    # Left side wing: seamless convex mirror (flashes purple outer hem + wide luminous teal lining!)
    _add_wing_seg("cloak_sl_main", "cloak_side_l", -1.0,
                  (-0.38, -0.78), (0.72, 2.30), -14.25, 0.0, 0.36, 0.03, "cloak_constellation_l", 6.0, "blockout")
    _add_wing_seg("cloak_sl_pleat", "cloak_side_l", -1.0,
                  (0.64, 2.20), (-0.30, 2.95), -14.12, -0.05, 0.34, -0.03, "cloak_hem_side", 4.0, "blockout")
    _add_wing_seg("cloak_sl_bridge", "cloak_side_l", -1.0,
                  (-0.22, 2.87), (-1.92, 2.50), -14.02, -0.10, 0.32, -0.05, "cloak_hem_side", 3.5, "detail")


def _build_arms(mb: ModelBuilder) -> None:
    """Cream linen sleeves, chunky 3D rolled elbow cuffs, bare forearms & hands with thumbs (no gloves)."""
    for side, sgn in (("right", 1.0), ("left", -1.0)):
        sh = "r" if sgn > 0 else "l"
        cx = sgn * 3.82
        ub, fb, hb = f"{side}_upper_arm", f"{side}_forearm", f"{side}_hand"

        # The tapered inner mantle moves with the arm, leaving the linen
        # exposed below the capelet rather than through its shoulder seam.
        mb.add_box_c(f"arm_{sh}_sleeve", ub, (sgn * 3.66, 20.12, 0.05), (1.67, 1.77, 1.74),
                     rot=(0.0, 0.0, sgn * 7.0), mat="cloak", stage="blockout")
        mb.add_box_c(f"arm_{sh}_shoulder", ub, (sgn * 3.23, 21.17, 0.05), (1.62, 1.10, 1.63),
                     rot=(0.0, 0.0, -sgn * 26.0), mat="cloak", shade_bias=0.03, stage="detail")
        mb.add_box_c(f"arm_{sh}_fold", ub, (cx, 19.03, 0.05), (1.90, 1.05, 1.91),
                     rot=(3.0, 0.0, sgn * 2.0), mat="tunic", shade_bias=0.02, stage="detail")
        # Dark recessed interior cap inside the chunky rolled cuff
        mb.add_box_c(f"arm_{sh}_cuff_in", ub, (cx, 18.06, 0.05), (2.08, 0.42, 2.06),
                     mat="tunic_dark", stage="detail")
        # Chunky 3D rolled cream sleeve cuff (4-bar ring wrap, outer south=1.46 clears waist_core 1.50!)
        mb.add_ring_wrap(f"arm_{sh}_cuff", ub, (cx, 18.18, 0.05),
                         2.04, 2.02, 1.42, 0.40, mat="tunic_cuff", shade_bias=0.06, stage="blockout")

        # Slim bare forearm + overlapping elbow-joint block (no gloves!)
        mb.add_box_c(f"arm_{sh}_elbow", fb, (cx, 17.65, 0.05), (1.58, 1.18, 1.64),
                     mat="skin", shade_bias=-0.04, stage="detail")
        mb.add_box_c(f"arm_{sh}_fore", fb, (cx, 15.82, 0.05), (1.68, 3.62, 1.74),
                     mat="skin", stage="blockout")

        # Bare block-based hand with subtle wrist, palm, articulated-look fingers, and thumb
        mb.add_box_c(f"hand_{sh}_palm", hb, (cx, 13.52, 0.05), (1.64, 1.16, 1.68),
                     mat="skin", shade_bias=0.01, stage="blockout")
        mb.add_box_c(f"hand_{sh}_fingers", hb, (cx - sgn * 0.04, 12.50, 0.05), (1.56, 1.06, 1.60),
                     rot=(0.0, 0.0, -sgn * 4.0), mat="skin",
                     face_tags={"north": "fingers", "east": "fingers", "west": "fingers"},
                     stage="blockout")
        mb.add_box_c(f"hand_{sh}_tips", hb, (cx - sgn * 0.14, 12.04, 0.05), (1.36, 0.40, 1.46),
                     rot=(0.0, 0.0, -sgn * 10.0), mat="skin", shade_bias=-0.04, stage="detail")
        mb.add_box_c(f"hand_{sh}_thumb", hb, (cx - sgn * 0.72, 12.92, -0.74), (0.58, 0.98, 0.64),
                     rot=(18.0, 0.0, -sgn * 16.0), mat="skin", shade_bias=-0.02, stage="detail")

    # Hidden-by-default open leather-bound notebook (shown ONLY in read_book; NO floating cube!)
    # Matches Ember's relative offset from left_hand (-3.82, 14.05, 0.05).
    mo = (-3.95, 12.55, -1.35)
    mb.add_box_c("manual_spine", "prop_manual", mo, (0.42, 0.32, 3.06), mat="book_cover", stage="detail")
    mb.add_box_c("manual_cov_r", "prop_manual", (-2.85, 12.82, -1.35), (2.15, 0.25, 3.12),
                 rot=(0.0, 0.0, 14.0), mat="book_cover", stage="detail")
    mb.add_box_c("manual_cov_l", "prop_manual", (-5.05, 12.82, -1.35), (2.15, 0.25, 3.12),
                 rot=(0.0, 0.0, -14.0), mat="book_cover", stage="detail")
    mb.add_box_c("manual_pg_r", "prop_manual", (-2.88, 13.06, -1.35), (1.95, 0.28, 2.86),
                 rot=(0.0, 0.0, 14.0), mat="book_pages",
                 face_px={"up": (12, 16)}, face_tags={"up": "notebook_chart"}, stage="detail")
    mb.add_box_c("manual_pg_l", "prop_manual", (-5.02, 13.06, -1.35), (1.95, 0.28, 2.86),
                 rot=(0.0, 0.0, -14.0), mat="book_pages",
                 face_px={"up": (12, 16)}, face_tags={"up": "notebook_notes"}, stage="detail")
    mb.add_box_c("manual_ribbon", "prop_manual", (-3.95, 12.68, 0.32), (0.34, 0.25, 0.62),
                 rot=(-14.0, 0.0, 0.0), mat="tab_teal", stage="detail")
    mb.add_box_c("manual_tab_g", "prop_manual", (-1.95, 13.22, -1.95), (0.40, 0.25, 0.40),
                 rot=(0.0, 0.0, 14.0), mat="tab_gold", stage="detail")


def _build_legs_and_boots(mb: ModelBuilder) -> None:
    """Sleek dark plum-brown trousers and dusty-mauve-cuffed buckled boots (lyra_legs.png!)."""
    for side, sgn in (("right", 1.0), ("left", -1.0)):
        sh = "r" if sgn > 0 else "l"
        cx = sgn * 1.60
        tb, sb, fb = f"{side}_thigh", f"{side}_shin", f"{side}_foot"

        # Sleek fitted thigh & overlapping knee joint
        mb.add_box_c(f"thigh_{sh}", tb, (cx, 10.92, 0.0), (2.42, 6.02, 2.54),
                     mat="trouser", stage="blockout")
        mb.add_box_c(f"knee_{sh}_joint", sb, (cx, 8.00, 0.0), (2.20, 1.32, 2.30),
                     mat="trouser", shade_bias=-0.06, stage="detail")

        # Shin trouser (down into boot cuff)
        mb.add_box_c(f"shin_{sh}_pant", sb, (cx, 6.82, 0.0), (2.32, 2.52, 2.44),
                     mat="trouser", shade_bias=-0.02, stage="blockout")

        # Dusty mauve-plum-brown folded boot top cuff (outer width 2.94 -> 0.26u clean inner gap!)
        mb.add_ring_wrap(f"boot_cuff_{sh}", sb, (cx, 5.76, 0.02),
                         2.26, 2.34, 1.28, 0.34, mat="boot_cuff", shade_bias=0.05, stage="blockout")
        # Subtle crisp upper rim bevel strictly above boot_cuff
        mb.add_ring_wrap(f"boot_cuff_rim_{sh}", sb, (cx, 6.53, 0.02),
                         2.28, 2.40, 0.25, 0.27, mat="boot_cuff", shade_bias=0.10, stage="detail")

        # Dark brown leather boot shaft + chunky ankle strap + 3D hollow square brass buckle
        mb.add_box_c(f"boot_{sh}_shaft", sb, (cx, 3.88, 0.05), (2.28, 3.12, 2.38),
                     mat="boot", shade_bias=-0.05, stage="blockout")
        mb.add_ring_wrap(f"boot_{sh}_strap", sb, (cx, 3.78, 0.05),
                         2.22, 2.32, 1.18, 0.32, mat="boot", shade_bias=0.06, stage="detail")
        mb.add_hollow_buckle(f"boot_{sh}_buckle", sb, (cx, 3.78, -1.46),
                             1.42, 1.40, 0.34, 0.28, mat="brass", stage="detail")

        # Foot: split heel + front tread sole (strictly y0 = 0.0!), arch gap, welt, beveled toe box
        mb.add_cube(f"boot_{sh}_heel", fb, (cx - 1.38, 0.0, -0.04), (cx + 1.38, 0.88, 1.50),
                    mat="boot_sole", stage="blockout")
        mb.add_cube(f"boot_{sh}_sole_f", fb, (cx - 1.42, 0.0, -2.96), (cx + 1.42, 0.80, -0.52),
                    mat="boot_sole", stage="blockout")
        mb.add_cube(f"boot_{sh}_welt", fb, (cx - 1.34, 0.72, -2.86), (cx + 1.34, 1.04, 1.40),
                    mat="boot_sole", shade_bias=0.06, stage="detail")
        mb.add_cube(f"boot_{sh}_rear", fb, (cx - 1.20, 0.96, -0.76), (cx + 1.20, 2.70, 1.32),
                    mat="boot", shade_bias=-0.03, stage="blockout")
        mb.add_cube(f"boot_{sh}_counter", fb, (cx - 1.26, 1.04, 0.88), (cx + 1.26, 2.00, 1.44),
                    mat="boot", shade_bias=0.03, stage="detail")
        mb.add_cube(f"boot_{sh}_toe", fb, (cx - 1.26, 1.00, -2.78), (cx + 1.26, 2.24, -0.60),
                    mat="boot", shade_bias=0.04, stage="blockout")
        mb.add_box_c(f"boot_{sh}_vamp", fb, (cx, 2.18, -1.48), (2.34, 0.80, 1.58),
                     rot=(-24.0, 0.0, 0.0), mat="boot", shade_bias=0.06, stage="detail")
        mb.add_box_c(f"boot_{sh}_toe_cap", fb, (cx, 1.60, -2.66), (2.30, 1.06, 0.36),
                     rot=(6.0, 0.0, 0.0), mat="boot", shade_bias=0.08, stage="detail")
        mb.add_box_c(f"boot_{sh}_toe_top", fb, (cx, 2.20, -2.22), (2.22, 0.34, 0.96),
                     rot=(-8.0, 0.0, 0.0), mat="boot", shade_bias=0.09, stage="detail")


def _register_expressions(mb: ModelBuilder) -> None:
    """Registers extra non-overlapping UV regions for all 10 expressions + half-blink."""
    for ename in EXPRESSION_NAMES:
        if ename != "gentle_smile":
            mb.register_extra_region(f"eyes:{ename}", *EYE_SPRITE_PX, cutout=True)
            mb.register_extra_region(f"mouth:{ename}", *MOUTH_SPRITE_PX, cutout=True)
    mb.register_extra_region("eyes:blink_half", *EYE_SPRITE_PX, cutout=True)


def finalize_expressions(mb: ModelBuilder) -> None:
    """Populates mb.expressions with packed UV rects and Lyra's relaxed, playful 3D brow poses."""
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

    # brow_r (+X): Rz(+deg) lifts outer end / lowers inner end; Rz(-deg) lifts inner end. Mirrored on brow_l.
    brow_poses = {
        "neutral":       ((0.0, 0.00, 0.0), (0.0, 0.0, -1.0),  (0.0, 0.00, 0.0), (0.0, 0.0, 1.0)),
        "gentle_smile":  ((0.0, 0.04, 0.0), (0.0, 0.0, -2.5),  (0.0, 0.04, 0.0), (0.0, 0.0, 2.5)),
        "happy":         ((0.0, 0.12, 0.0), (0.0, 0.0, -4.0),  (0.0, 0.12, 0.0), (0.0, 0.0, 4.0)),
        "curious":       ((0.0, 0.26, 0.0), (0.0, 0.0, -10.0), (0.0, -0.06, 0.0), (0.0, 0.0, -7.0)),
        "concerned":     ((0.0, 0.06, 0.0), (0.0, 0.0, -13.0), (0.0, 0.06, 0.0), (0.0, 0.0, 13.0)),
        "surprised":     ((0.0, 0.30, 0.0), (0.0, 0.0, -6.0),  (0.0, 0.30, 0.0), (0.0, 0.0, 6.0)),
        "sad":           ((0.0, -0.02, 0.0), (0.0, 0.0, -16.0), (0.0, -0.02, 0.0), (0.0, 0.0, 16.0)),
        "annoyed":       ((0.0, -0.14, 0.0), (0.0, 0.0, 10.0), (0.0, -0.04, 0.0), (0.0, 0.0, -5.0)),
        "serious":       ((0.0, -0.10, 0.0), (0.0, 0.0, 4.5),  (0.0, -0.10, 0.0), (0.0, 0.0, -4.5)),
        "eyes_closed":   ((0.0, -0.02, 0.0), (0.0, 0.0, -3.0), (0.0, -0.02, 0.0), (0.0, 0.0, 3.0)),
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
    mb.expressions["blink_half"] = {
        "uv_slots": {"eyes": list(mb.extra_regions["eyes:blink_half"].rect)},
        "bones": {},
    }


def build_lyra_model(include_expressions: bool = True, ppu: float = 4.0) -> ModelBuilder:
    mb = ModelBuilder("lyra_v2", tex_size=512, default_ppu=ppu)
    mb.mat_colors = dict(MAT_TINTS)
    _build_skeleton(mb)
    _build_head_and_face(mb)
    _build_scholar_hat(mb)
    _build_hair(mb)
    _build_torso_tunic_and_vest(mb)
    _build_belt_and_hip_book(mb)
    _build_cloak_and_capelet(mb)
    _build_arms(mb)
    _build_legs_and_boots(mb)
    if include_expressions:
        _register_expressions(mb)
    return mb
