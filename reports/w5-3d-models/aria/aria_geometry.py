"""Aria v2 high-fidelity voxel companion geometry (referencing narrative/art/Aria-Trio.png A).

Every cube is tagged stage="blockout" (Stage 2 primary silhouette) or stage="detail" (Stage 3 full
layered geometry). Coordinate system: Blockbench Generic Model (+Y up, -Z front, +X char right).
"""
from __future__ import annotations

import math
import numpy as np
from model_core import ModelBuilder, rot_matrix_zyx

# Material base tints used for Stage 2/3 tinted-clay inspection (not the final pixel-art atlas).
MAT_TINTS: dict[str, tuple[float, float, float]] = {
    "skin": (0.96, 0.75, 0.59),
    "skin_neck": (0.86, 0.62, 0.46),
    "skin_ear": (0.92, 0.69, 0.53),
    "brow": (0.25, 0.13, 0.09),
    "hair": (0.42, 0.20, 0.14),
    "hair_inner": (0.24, 0.11, 0.08),
    "hair_hi": (0.52, 0.26, 0.17),
    "hair_tie": (0.20, 0.11, 0.08),
    "cloak": (0.21, 0.31, 0.43),
    "cloak_hi": (0.27, 0.39, 0.53),
    "cloak_lining": (0.11, 0.16, 0.23),
    "gold_trim": (0.85, 0.63, 0.33),
    "brass": (0.87, 0.64, 0.27),
    "gold_star": (0.95, 0.78, 0.39),
    "brass_dark": (0.50, 0.30, 0.12),
    "shirt": (0.90, 0.85, 0.77),
    "shirt_cuff": (0.94, 0.90, 0.83),
    "shirt_dark": (0.58, 0.52, 0.43),
    "shirt_placket": (0.34, 0.22, 0.17),
    "leather": (0.49, 0.25, 0.16),
    "leather_hi": (0.59, 0.31, 0.20),
    "leather_dark": (0.23, 0.12, 0.08),
    "wrist_wrap": (0.34, 0.20, 0.16),
    "parchment": (0.87, 0.77, 0.63),
    "parchment_dark": (0.44, 0.34, 0.25),
    "trouser": (0.36, 0.22, 0.17),
    "trouser_hi": (0.43, 0.27, 0.21),
    "boot": (0.40, 0.23, 0.18),
    "boot_cuff": (0.52, 0.29, 0.20),
    "boot_dark": (0.25, 0.15, 0.12),
    "boot_sole": (0.23, 0.16, 0.15),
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


def _euler_zyx_from_matrix(R: np.ndarray) -> tuple[float, float, float]:
    """Extracts (rx, ry, rz) in degrees such that Rz @ Ry @ Rx == R."""
    sy = -float(R[2, 0])
    sy = max(-1.0, min(1.0, sy))
    ry = math.asin(sy)
    cy = math.cos(ry)
    if abs(cy) > 1e-6:
        rx = math.atan2(float(R[2, 1]), float(R[2, 2]))
        rz = math.atan2(float(R[1, 0]), float(R[0, 0]))
    else:
        rx = math.atan2(-float(R[1, 2]), float(R[1, 1]))
        rz = 0.0
    return (math.degrees(rx), math.degrees(ry), math.degrees(rz))


def _mat4_rot_about(
    pivot: tuple[float, float, float],
    rot_deg: tuple[float, float, float],
    trans: tuple[float, float, float] = (0.0, 0.0, 0.0),
) -> np.ndarray:
    p = np.array(pivot, dtype=np.float64)
    tr = np.array(trans, dtype=np.float64)
    R = rot_matrix_zyx(rot_deg)
    M = np.eye(4, dtype=np.float64)
    M[:3, :3] = R
    M[:3, 3] = p + tr - R @ p
    return M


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


def _add_local_pos(frame_origin, frame_rot, local_pt) -> tuple[float, float, float]:
    R = rot_matrix_zyx(frame_rot)
    p = np.array(frame_origin, dtype=np.float64) + R @ np.array(local_pt, dtype=np.float64)
    return (float(p[0]), float(p[1]), float(p[2]))


def _compose_rot(parent_rot, child_rot) -> tuple[float, float, float]:
    return _euler_zyx_from_matrix(rot_matrix_zyx(parent_rot) @ rot_matrix_zyx(child_rot))


def _build_skeleton(mb: ModelBuilder) -> None:
    mb.add_bone("root", None, (0.0, 0.0, 0.0), color=0)
    mb.add_bone("pelvis", "root", (0.0, 13.6, 0.0), color=1)

    # Waist belt & right-hip satchel (rz > 0 swings satchel outward +X)
    mb.add_bone("belt", "pelvis", (0.0, 15.55, 0.0), color=2)
    mb.add_bone("satchel", "belt", (3.20, 15.20, -0.05), color=2)

    # Spine & torso (+0.4/+0.5 u taller than Ember)
    mb.add_bone("waist", "pelvis", (0.0, 16.3, 0.0), color=1)
    mb.add_bone("chest", "waist", (0.0, 17.9, 0.0), color=4)

    # Hooded navy cloak, modular throat clasps, shoulder capelet & articulated panels
    mb.add_bone("cloak_collar", "chest", (0.0, 22.3, 0.0), color=7)
    mb.add_bone("throat_star_clasp", "cloak_collar", (0.0, 21.82, -2.18), visible=True, color=3)
    mb.add_bone("throat_plain_clasp", "cloak_collar", (0.0, 21.82, -2.12), visible=False, color=3)
    mb.add_bone("cloak_hood", "cloak_collar", (0.0, 22.45, 1.55), color=7)
    mb.add_bone("cape_shoulder_r", "cloak_collar", (2.35, 22.05, 0.0), color=7)
    mb.add_bone("cape_shoulder_l", "cloak_collar", (-2.35, 22.05, 0.0), color=7)
    mb.add_bone("cloak_back_upper", "cloak_collar", (0.0, 21.75, 1.85), color=7)
    mb.add_bone("cloak_back_lower", "cloak_back_upper", (0.0, 15.55, 2.85), color=7)
    mb.add_bone("cloak_side_r", "cloak_collar", (3.35, 21.25, 1.35), color=7)
    mb.add_bone("cloak_side_l", "cloak_collar", (-3.35, 21.25, 1.35), color=7)

    # Thick 3D side braid parented to chest so 30-40 deg head turns never shove it into the chest
    mb.add_bone("braid_upper", "chest", (2.65, 23.25, 0.65), color=6)
    mb.add_bone("braid_mid", "braid_upper", (2.05, 21.75, -1.85), color=6)
    mb.add_bone("braid_lower", "braid_mid", (1.92, 19.85, -2.35), color=6)

    # Neck, head, face & layered wavy hair
    mb.add_bone("neck", "chest", (0.0, 22.5, 0.05), color=5)
    mb.add_bone("head", "neck", (0.0, 23.6, 0.0), color=5)
    mb.add_bone("brow_r", "head", (1.44, 27.43, -2.60), color=6)
    mb.add_bone("brow_l", "head", (-1.44, 27.43, -2.60), color=6)
    mb.add_bone("face_expr", "head", (0.0, 25.4, -2.60), color=5)

    mb.add_bone("hair_base", "head", (0.0, 27.0, 0.1), color=6)
    mb.add_bone("hair_crown_tuft", "hair_base", (0.0, 30.3, -0.2), color=6)
    mb.add_bone("hair_bang_c", "hair_base", (0.0, 29.4, -2.72), color=6)
    mb.add_bone("hair_bang_r", "hair_base", (1.40, 29.3, -2.68), color=6)
    mb.add_bone("hair_bang_l", "hair_base", (-1.40, 29.3, -2.68), color=6)
    mb.add_bone("hair_side_r", "hair_base", (2.95, 26.8, -1.6), color=6)
    mb.add_bone("hair_side_l", "hair_base", (-2.95, 26.8, -1.6), color=6)
    mb.add_bone("hair_flare_r", "hair_base", (3.05, 27.1, 0.8), color=6)
    mb.add_bone("hair_flare_l", "hair_base", (-3.05, 27.1, 0.8), color=6)
    mb.add_bone("hair_back_upper", "hair_base", (0.0, 29.1, 2.65), color=6)
    mb.add_bone("hair_back_lower", "hair_base", (0.0, 25.9, 2.65), color=6)

    # Arms (+0.5 u over Ember; identical forearm-to-grip delta)
    mb.add_bone("right_upper_arm", "chest", (3.30, 21.55, 0.05), color=4)
    mb.add_bone("right_forearm", "right_upper_arm", (3.92, 17.50, 0.05), color=5)
    mb.add_bone("right_hand", "right_forearm", (3.92, 14.15, 0.05), color=5)

    mb.add_bone("left_upper_arm", "chest", (-3.30, 21.55, 0.05), color=4)
    mb.add_bone("left_forearm", "left_upper_arm", (-3.92, 17.50, 0.05), color=5)
    mb.add_bone("left_hand", "left_forearm", (-3.92, 14.15, 0.05), color=5)
    mb.add_bone("prop_manual", "left_hand", (-3.92, 12.70, -0.80), visible=False, color=3)

    # Legs centered at X = +-1.62 (clean inner boot-cuff separation)
    mb.add_bone("right_thigh", "pelvis", (1.62, 13.4, 0.0), color=1)
    mb.add_bone("right_shin", "right_thigh", (1.62, 7.85, 0.0), color=1)
    mb.add_bone("right_foot", "right_shin", (1.62, 2.45, 0.0), color=2)

    mb.add_bone("left_thigh", "pelvis", (-1.62, 13.4, 0.0), color=1)
    mb.add_bone("left_shin", "left_thigh", (-1.62, 7.85, 0.0), color=1)
    mb.add_bone("left_foot", "left_shin", (-1.62, 2.45, 0.0), color=2)

    mb.add_anchor("right_grip", "right_hand", (3.92, 12.55, -0.35))
    mb.add_anchor("left_grip", "left_hand", (-3.92, 12.55, -0.35))


def _build_head_and_face(mb: ModelBuilder) -> None:
    # Slim visible neck rising cleanly above the open cloak collar
    mb.add_cube("neck_core", "neck", (-0.96, 21.85, -0.90), (0.96, 23.95, 1.00),
                mat="skin_neck", stage="blockout", face_tags={"north": "neck_front"})

    # Bare cuboid head: 6.12 W x 5.90 H x 5.15 D (Y = 23.5..29.4)
    mb.add_cube(
        "head_core", "head",
        (-3.06, 23.5, -2.60), (3.06, 29.4, 2.55),
        mat="skin",
        face_px={"north": FACE_BASE_PX},
        face_mats={"up": "hair_inner", "south": "hair_inner"},
        face_tags={"north": "face_base", "east": "head_side_r", "west": "head_side_l", "down": "chin_under"},
        stage="blockout",
    )

    # Small sculpted ears (right ear peeks cleanly between temple lock and side-rear hair)
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"ear_{side}", "head", (sgn * 3.53, 25.27, -0.21), (0.66, 1.58, 1.16),
                     rot=(0.0, -sgn * 8.0, sgn * 2.5), mat="skin_ear",
                     face_tags={"east" if sgn > 0 else "west": "ear_outer"}, stage="blockout")
        mb.add_box_c(f"ear_rim_{side}", "head", (sgn * 3.71, 25.81, -0.19), (0.34, 0.36, 0.98),
                     rot=(0.0, -sgn * 8.0, sgn * 2.5), mat="skin_ear", shade_bias=0.04, stage="detail")

    # Relaxed, straighter, mature 3D espresso-chestnut eyebrows (matches aria_head.png)
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        bn = f"brow_{side}"
        mb.add_box_c(f"brow_{side}_in", bn, (sgn * 1.32, 27.438, -2.595), (1.05, 0.33, 0.26),
                     rot=(0.0, 0.0, -sgn * 2.0), mat="brow", no_shadow=True, stage="detail")
        mb.add_box_c(f"brow_{side}_out", bn, (sgn * 2.11, 27.382, -2.565), (0.78, 0.26, 0.26),
                     rot=(0.0, 0.0, -sgn * 9.0), mat="brow", no_shadow=True, stage="detail")

    # UV-switched cutout expression planes (0.05 u proud of head_core.north -> zero z-fight)
    mb.add_plane_north(
        "face_eyes", "face_expr",
        -2.99, 25.05, 2.99, 27.04, -2.65,
        px=EYE_SPRITE_PX, uv_slot="eyes", tag="eyes:gentle_smile", stage="detail",
    )
    mb.add_plane_north(
        "face_mouth", "face_expr",
        -1.26, 23.94, 1.26, 24.96, -2.65,
        px=MOUTH_SPRITE_PX, uv_slot="mouth", tag="mouth:gentle_smile", stage="detail",
    )


def _build_hair(mb: ModelBuilder) -> None:
    """Recessed chestnut core under the side-swept outer locks."""
    # --- 1. Inner dark-chestnut skull cap (prevents bald gaps between rotated locks) ---
    mb.add_cube("hair_cap_top", "hair_base", (-3.12, 28.85, -2.42), (3.12, 30.32, 2.82),
                mat="hair_inner", ppu=3.0, shade_bias=-0.04, stage="blockout")
    mb.add_cube("hair_cap_dome", "hair_base", (-2.55, 30.05, -1.95), (2.55, 30.56, 2.25),
                mat="hair", ppu=3.5, shade_bias=0.04, stage="blockout")
    mb.add_cube("hair_cap_back", "hair_base", (-3.14, 23.95, 0.72), (3.14, 29.45, 3.22),
                mat="hair_inner", ppu=3.0, shade_bias=-0.12, stage="blockout")
    mb.add_cube("hair_cap_side_r", "hair_base", (2.52, 26.05, -2.18), (3.38, 29.36, 2.62),
                mat="hair_inner", ppu=3.0, shade_bias=-0.08, stage="blockout")
    mb.add_cube("hair_cap_side_l", "hair_base", (-3.38, 26.05, -2.18), (-2.52, 29.36, 2.62),
                mat="hair_inner", ppu=3.0, shade_bias=-0.08, stage="blockout")


def _build_locks(mb: ModelBuilder) -> None:

    def lock(name, bone, center, size, angles, tone):
        mb.add_box_c(name, 'hair_' + bone, center, size, rot=angles, mat='hair', shade_bias=tone, ppu=4, stage='blockout' if bone == 'base' else 'detail')

    # Shape the crest with one broad bridge so the dark inner cap never shows from above.
    lock('part_shadow', 'base', (0, 29.47, -2.32), (5.72, 1.18, 1.14), (7, 1, 2), 1)
    lock('part_arch', 'crown_tuft', (0.09, 30.41, -1.13), (2.78, 1.04, 3.69), (4, -2, -1), 3)
    lock('part_return', 'base', (0.1, 30.35, 1.66), (2.72, 1.29, 2.43), (-14, 4, 3), 3)
    lock('part_bridge', 'base', (0.15, 30.73, 0.12), (2.49, 0.62, 2.35), (1, 8, -2), 3)
    for (side, s) in [('r', 1), ('l', -1)]:
        flare = 'flare_' + side
        lock('part_' + side, 'base', (1.82 * s, 29.78, -0.36), (2.08, 2.02, 4.14), (4, 6 * s, -4 * s), 3)
        lock('fold_' + side, 'base', (2.78 * s, 29.04, -0.16), (1.65, 2.46, 3.8), (2, 7 * s, -6 * s), 3)
        lock('fold_rear_' + side, 'base', (2.36 * s, 29.01, 1.91), (2.2, 2.25, 2.24), (-12, 7 * s, -22 * s), 2)
        lock('temple_' + side, 'base', (3.34 * s, 28.27, -0.39), (1.52, 2.34, 2.44), (4, 14 * s, -10 * s), 3)
        lock('rise_' + side, flare, (3.75 * s, 27.19, 1.43), (1.46, 3.03, 2.14), (-2, 12 * s, -6 * s), 3)
        lock('roll_' + side, 'base', (3.32 * s, 28.76, 1.13), (1.23, 2.28, 1.59), (-4, 6 * s, -17 * s), 3)
        lock('turn_' + side, flare, (3.88 * s, 25.42, 1.47), (1.5, 1.81, 1.9), (-7, 10 * s, 5 * s), 2)
        lock('nape_' + side, flare, (3.1 * s, 24.73, 1.57), (1.6, 1.27, 2.09), (-9, 18 * s, 26 * s), 1)
        lock('tuck_' + side, flare, (3.19 * s, 25.64, 0.98), (1.15, 2.13, 1.21), (12, -10 * s, -8 * s), 0)
    lock('soft_flick', 'flare_r', (4.49, 25.26, 2.21), (1.35, 1.16, 1.52), (1, -2, 3), 3)
    lock('soft_return', 'flare_r', (3.98, 24.86, 2.25), (1.28, 1.07, 1.46), (6, 8, 14), 2)
    for (i, (x, y, z, width, slant)) in enumerate([(-2.72, 28.55, 2.56, 1.59, 12), (-1.37, 28.86, 3.0, 1.82, 18), (0.02, 29.13, 3.08, 1.85, 20), (1.58, 28.69, 2.94, 1.77, 15), (2.85, 28.17, 2.4, 1.5, 4)]):
        lock(f'sweep_{i}', 'back_upper', (x, y, z), (width, 3.86, 1.64), (-19, x * 8, slant), 2 + i % 2)
        lock(f'ridge_{i}', 'back_upper', (x + 0.26, y - 1.88, z + 0.38), (width + 0.12, 2.45, 1.48), (4, x * 9, slant + 11), 3 - i % 2)
    lock('return_wave', 'back_upper', (3.23, 27.74, 2.69), (1.39, 2.68, 1.74), (-9, 24, 12), 3)
    for (i, (x, y, z, angle)) in enumerate([(-2.52, 25.64, 2.72, 44), (-1.24, 25.26, 3.24, 49), (0.24, 25.16, 3.43, 52), (1.43, 25.14, 3.25, 38), (2.61, 25.39, 2.69, 22)]):
        lock(f'wrap_{i}', 'back_lower', (x, y + 0.31, z), (1.53, 2.84, 1.39), (16, x * 9, angle), 1 + i % 2)
    lock('nape_under', 'back_lower', (0.64, 24.5, 2.77), (4.24, 1.23, 1.37), (16, 8, -4), 0)
    lock('gather', 'back_lower', (2.36, 24.57, 1.82), (1.78, 1.36, 2.04), (18, 22, 15), 2)

    # Portrait B: long, sloping part and a loose curl opposite the braid.
    lock('fringe_root', 'bang_c', (-0.51, 29.55, -2.79), (1.64, 1.74, 1.12), (9, 2, 24), 4)
    lock('fringe_end', 'bang_c', (0.36, 29.06, -3.06), (1.12, 2.43, 1.04), (2, 5, 51), 4)
    lock('curl_r', 'bang_r', (1.99, 28.42, -2.9), (1.0, 2.38, 1.05), (-3, -6, 67), 4)
    lock('curl_fold_r', 'bang_r', (3.34, 27.63, -2.73), (1.13, 1.77, 1.07), (-5, -11, 51), 3)
    lock('curl_l', 'bang_l', (-1.83, 28.98, -2.82), (1.41, 2.43, 1.3), (4, 9, -35), 3)
    lock('curl_fold_l', 'bang_l', (-2.87, 28.14, -2.92), (1.03, 2.02, 0.96), (4, 14, -27), 5)
    lock('fall', 'bang_c', (-0.3, 28.67, -2.84), (0.52, 2.11, 0.6), (6, 5, 26), 3)
    lock('temple_fold', 'bang_r', (2.68, 28.88, -2.08), (1.68, 2.65, 1.76), (6, -8, 12), 3)
    lock('ear_arch', 'bang_r', (3.55, 27.02, -1.12), (1.32, 1.17, 3.3), (-3, -5, 5), 4)
    lock('temple_fall', 'bang_l', (-3.48, 27.73, -2.11), (1.56, 1.85, 2.2), (7, 14, -18), 4)
    lock('wave_outer', 'bang_l', (-4.04, 26.69, -2.2), (1.08, 1.87, 1.34), (-4, 12, -27), 3)
    lock('wave_end', 'bang_l', (-4.82, 25.31, -2.35), (0.56, 2.42, 0.87), (3, 8, -5), 4)
    for (side, s) in [('r', 1), ('l', -1)]:
        bone = 'side_' + side
        lock('shade_' + side, bone, (s * 3.06, 25.49, -1.52), (0.86, 2.91, 1.25), (3, 7 * s, 1 * s), 1)
        lock('sideburn_' + side, bone, (s * 3.14, 25.81, -2.04), (1.18, 2.54, 1.77), (-1, 3 * s, 1 * s), 3)
        x = 2.98
        if s > 0:
            lock('wisp_r', bone, (x, 24.89, -2.69), (0.94, 1.31, 0.91), (3, 4, -2), 4)
            lock('turn_in', bone, (x - 0.11, 24.16, -2.37), (0.72, 1.24, 1.15), (-4, 6, -2), 2)
        else:
            lock('wisp_l', bone, (-x - 0.05, 24.6, -2.42), (0.79, 2.41, 1.02), (1, -6, 3), 3)
        if side == 'l':
            lock('loop', bone, (-3.62, 25.18, -2.27), (0.96, 2.22, 1.39), (4, -7, -17), 4)
            lock('loop_tip', bone, (-3.67, 23.96, -2.56), (0.75, 1.58, 0.86), (8, -10, 27), 3)
            lock('loose_tip', bone, (-3.47, 23.38, -2.81), (0.51, 1.17, 0.7), (4, -9, -8), 4)


def _build_braid(mb: ModelBuilder) -> None:
    """Thick, chunky, sculpted multi-link 3D side braid draping over right shoulder to Y ~ 18.2 u."""
    # --- braid_upper: gathered nape root curving forward cleanly ABOVE the right shoulder/collar ---
    mb.add_box_c("braid_u_core0", "braid_upper", (2.84, 23.32, 0.42), (1.36, 1.22, 1.88),
                 rot=(22.0, -10.0, 10.0), mat="hair_inner", ppu=3.0, shade_bias=-0.08, stage="detail")
    mb.add_box_c("braid_u_core1", "braid_upper", (2.56, 22.72, -0.96), (1.32, 1.18, 1.94),
                 rot=(32.0, -10.0, 8.0), mat="hair_inner", ppu=3.0, shade_bias=-0.08, stage="detail")
    # Bold, chunky alternating angled criss-cross plait lobes (slightly warmer chestnut, aria_head.png!)
    upper_links = [
        ("braid_u_l0", (3.34, 23.54, 0.70), (1.44, 1.46, 1.56), (-26.0, 22.0, 28.0), 0.07, "hair_hi", "blockout"),
        ("braid_u_l1", (2.58, 23.40, 0.16), (1.38, 1.40, 1.52), (-30.0, -18.0, -26.0), 0.09, "hair_hi", "detail"),
        ("braid_u_l2", (3.20, 23.06, -0.46), (1.48, 1.48, 1.58), (-32.0, 24.0, 32.0), 0.13, "hair_hi", "blockout"),
        ("braid_u_l3", (2.38, 22.84, -1.04), (1.38, 1.42, 1.50), (-36.0, -20.0, -28.0), 0.07, "hair", "detail"),
        ("braid_u_l4", (2.88, 22.44, -1.60), (1.46, 1.48, 1.48), (-22.0, 26.0, 34.0), 0.14, "hair_hi", "blockout"),
        ("braid_u_l5", (2.10, 22.16, -2.00), (1.34, 1.40, 1.36), (-18.0, -22.0, -32.0), 0.07, "hair", "detail"),
    ]
    for nm, ctr, sz, rot, bias, mat, stg in upper_links:
        mb.add_box_c(nm, "braid_upper", ctr, sz, rot=rot, mat=mat, shade_bias=bias,
                     face_tags={"north": "braid_lobe", "east": "braid_lobe", "up": "braid_lobe"}, stage=stg)

    # --- braid_mid: thick, bold alternating vertical plaits (leaves bright ivory shirt beside clasp!) ---
    mb.add_box_c("braid_m_core", "braid_mid", (2.28, 20.88, -2.32), (1.16, 2.02, 0.98),
                 rot=(12.0, -6.0, -3.0), mat="hair_inner", ppu=3.0, shade_bias=-0.12, stage="detail")
    mid_links = [
        ("braid_m_l0", (2.66, 21.48, -2.28), (1.40, 1.50, 1.32), (18.0, 24.0, 36.0), 0.09, "hair_hi", "blockout"),
        ("braid_m_l1", (1.88, 21.14, -2.42), (1.30, 1.44, 1.24), (14.0, -24.0, -34.0), 0.03, "hair", "blockout"),
        ("braid_m_l2", (2.56, 20.52, -2.50), (1.38, 1.48, 1.28), (14.0, 22.0, 34.0), 0.10, "hair_hi", "blockout"),
        ("braid_m_l3", (1.84, 20.18, -2.52), (1.26, 1.38, 1.20), (10.0, -22.0, -32.0), 0.03, "hair", "detail"),
    ]
    for nm, ctr, sz, rot, bias, mat, stg in mid_links:
        mb.add_box_c(nm, "braid_mid", ctr, sz, rot=rot, mat=mat, shade_bias=bias,
                     face_tags={"north": "braid_lobe", "east": "braid_lobe", "west": "braid_lobe"}, stage=stg)

    # --- braid_lower: discreet dark hair-tie + chunky 3-strand tapered fanned tail tip (Y ~ 18.2 u) ---
    mb.add_box_c("braid_tie", "braid_lower", (2.14, 19.62, -2.48), (1.34, 0.34, 1.12),
                 rot=(6.0, -10.0, -4.0), mat="hair_tie", shade_bias=-0.06, stage="detail")
    mb.add_box_c("braid_tip_r", "braid_lower", (2.54, 19.04, -2.44), (1.08, 1.28, 1.08),
                 rot=(4.0, 18.0, 24.0), mat="hair_hi", shade_bias=0.08, stage="blockout")
    mb.add_box_c("braid_tip_l", "braid_lower", (1.72, 19.08, -2.46), (1.02, 1.24, 1.02),
                 rot=(4.0, -18.0, -22.0), mat="hair", shade_bias=0.03, stage="detail")
    mb.add_box_c("braid_tip_c", "braid_lower", (2.12, 18.82, -2.56), (1.02, 1.32, 1.02),
                 rot=(-2.0, -6.0, 4.0), mat="hair_hi", shade_bias=0.11, stage="blockout")
    mb.add_box_c("braid_tip_end", "braid_lower", (2.14, 18.42, -2.50), (0.68, 0.72, 0.72),
                 rot=(-6.0, -8.0, 8.0), mat="hair", shade_bias=0.12, stage="detail")


def _build_cloak(mb: ModelBuilder) -> None:
    """Hooded deep slate-navy cloak, draped gold-trimmed capelet, modular throat clasps, flared A-line panels."""
    # --- 1. Collar (open V at throat showing slim neck + peek of ivory shirt collar) ---
    mb.add_box_c("collar_back", "cloak_collar", (0.0, 22.58, 1.48), (3.15, 1.02, 0.68),
                 rot=(-10.0, 0.0, 0.0), mat="cloak",
                 face_mats={"north": "cloak_lining"}, shade_bias=-0.04, stage="blockout")
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        # Standing inner/side collar wall framing the neck
        mb.add_box_c(f"collar_side_{side}", "cloak_collar", (sgn * 1.56, 22.52, 0.12), (0.68, 1.08, 2.75),
                     rot=(-8.0, -sgn * 8.0, -sgn * 14.0), mat="cloak",
                     face_mats={"west" if sgn > 0 else "east": "cloak_lining"},
                     shade_bias=0.02, stage="blockout")
        # Front folded collar drape sweeping down-and-in to meet cleanly behind the star clasp
        mb.add_box_c(f"collar_front_{side}", "cloak_collar", (sgn * 1.08, 22.08, -1.52), (2.28, 0.94, 0.84),
                     rot=(-6.0, sgn * 18.0, sgn * 22.0), mat="cloak_hi",
                     face_mats={"up": "cloak_hi", "south": "cloak_lining"},
                     shade_bias=0.05, stage="blockout")
        # Crisp folded outer lapel ridge curving out toward shoulder capelet
        mb.add_box_c(f"collar_lapel_{side}", "cloak_collar", (sgn * 1.72, 22.02, -1.28), (1.92, 0.62, 1.12),
                     rot=(8.0, sgn * 12.0, -sgn * 8.0), mat="cloak_hi",
                     shade_bias=0.08, stage="detail")
    # Small dark-navy center clasp backing pad
    mb.add_box_c("collar_clasp_pad", "cloak_collar", (0.0, 21.82, -1.88), (1.12, 0.78, 0.44),
                 rot=(6.0, 0.0, 0.0), mat="cloak_lining", stage="detail")

    # --- 2. Modular 3D faceted 4-point gold star clasp (default ON; ~2.12 x 2.02 u) ---
    # 45-deg prism bases give real 3D bevel ridges; slim unrotated tips stay crisp 0.25 u sharp!
    sc_y, sc_z = 21.82, -2.22
    mb.add_box_c("star_core", "throat_star_clasp", (0.0, sc_y, sc_z), (0.92, 0.92, 0.42),
                 rot=(4.0, 0.0, 45.0), mat="gold_star", shade_bias=0.08, stage="detail")
    mb.add_box_c("star_crest", "throat_star_clasp", (0.0, sc_y, sc_z - 0.16), (0.48, 0.48, 0.34),
                 rot=(4.0, 0.0, 45.0), mat="gold_star", shade_bias=0.16, stage="detail")
    mb.add_box_c("star_v_base", "throat_star_clasp", (0.0, sc_y, sc_z - 0.04), (0.48, 1.32, 0.48),
                 rot=(4.0, 45.0, 0.0), mat="gold_star", shade_bias=0.06, stage="detail")
    mb.add_box_c("star_v_mid", "throat_star_clasp", (0.0, sc_y, sc_z - 0.01), (0.34, 1.72, 0.34),
                 rot=(4.0, 45.0, 0.0), mat="gold_star", shade_bias=0.10, stage="detail")
    mb.add_box_c("star_v_tip", "throat_star_clasp", (0.0, sc_y, sc_z + 0.02), (0.25, 2.12, 0.26),
                 rot=(4.0, 0.0, 0.0), mat="gold_star", shade_bias=0.14, stage="detail")
    mb.add_box_c("star_h_base", "throat_star_clasp", (0.0, sc_y, sc_z - 0.03), (1.28, 0.46, 0.46),
                 rot=(45.0, 0.0, 0.0), mat="gold_star", shade_bias=0.05, stage="detail")
    mb.add_box_c("star_h_mid", "throat_star_clasp", (0.0, sc_y, sc_z), (1.66, 0.32, 0.32),
                 rot=(45.0, 0.0, 0.0), mat="gold_star", shade_bias=0.09, stage="detail")
    mb.add_box_c("star_h_tip", "throat_star_clasp", (0.0, sc_y, sc_z + 0.05), (2.02, 0.25, 0.25),
                 rot=(4.0, 0.0, 0.0), mat="gold_star", shade_bias=0.12, stage="detail")

    # --- 3. Modular plain antique-brass beveled diamond clasp (default OFF, pure diamond, NO star!) ---
    mb.add_box_c("plain_clasp_back", "throat_plain_clasp", (0.0, sc_y, sc_z + 0.06), (1.18, 1.18, 0.30),
                 rot=(4.0, 0.0, 45.0), mat="brass_dark", shade_bias=-0.02, stage="detail")
    mb.add_box_c("plain_clasp_rim_a", "throat_plain_clasp", (0.0, sc_y, sc_z - 0.02), (1.02, 1.02, 0.32),
                 rot=(4.0, 0.0, 45.0), mat="brass", shade_bias=0.06, stage="detail")
    mb.add_box_c("plain_clasp_in", "throat_plain_clasp", (0.0, sc_y, sc_z - 0.08), (0.68, 0.68, 0.28),
                 rot=(4.0, 0.0, 45.0), mat="brass_dark", shade_bias=0.02, stage="detail")
    mb.add_box_c("plain_clasp_boss", "throat_plain_clasp", (0.0, sc_y, sc_z - 0.14), (0.42, 0.42, 0.26),
                 rot=(4.0, 0.0, 45.0), mat="brass", shade_bias=0.12, stage="detail")

    # --- 4. Folded-back 3D hood resting richly behind collar/shoulders ---
    # Bold chunky outer shoulder-hood cuffs (clearly visible in front-3/4, side & rear!)
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"hood_cuff_{side}", "cloak_hood", (sgn * 3.72, 22.52, 1.48), (2.52, 1.22, 2.42),
                     rot=(-8.0, -sgn * 14.0, -sgn * 14.0), mat="cloak_hi",
                     face_mats={"up": "cloak_lining"}, shade_bias=0.06, stage="blockout")
        mb.add_box_c(f"hood_rim_{side}", "cloak_hood", (sgn * 4.28, 22.90, 1.42), (0.90, 0.74, 2.52),
                     rot=(-8.0, -sgn * 16.0, -sgn * 20.0), mat="cloak_hi",
                     shade_bias=0.10, stage="detail")
        mb.add_box_c(f"hood_wing_{side}", "cloak_hood", (sgn * 4.72, 21.98, 1.76), (1.08, 1.42, 2.12),
                     rot=(-10.0, -sgn * 18.0, -sgn * 24.0), mat="cloak",
                     shade_bias=0.02, stage="detail")
        # Graceful diagonal draped V-fold converging smoothly into the rear hood pouch
        mb.add_box_c(f"hood_fold_{side}", "cloak_hood", (sgn * 1.92, 20.88, 3.38), (2.48, 3.05, 1.06),
                     rot=(-10.0, -sgn * 20.0, -sgn * 28.0), mat="cloak",
                     face_mats={"north": "cloak_lining"}, face_ppu={"north": 3.0},
                     shade_bias=0.03, stage="detail")
        mb.add_box_c(f"hood_drape_{side}", "cloak_hood", (sgn * 1.18, 19.55, 3.60), (1.68, 2.22, 0.84),
                     rot=(8.0, -sgn * 16.0, -sgn * 30.0), mat="cloak_hi",
                     face_mats={"north": "cloak_lining"}, shade_bias=0.06, stage="detail")
    # Recessed dark hood opening cavity & thick rolled rear rim
    mb.add_box_c("hood_cavity", "cloak_hood", (0.0, 22.28, 2.52), (5.58, 0.88, 1.92),
                 rot=(-14.0, 0.0, 0.0), mat="cloak_lining", ppu=3.0, shade_bias=-0.12, stage="detail")
    mb.add_box_c("hood_rim_back", "cloak_hood", (0.0, 22.46, 3.48), (5.72, 0.94, 0.86),
                 rot=(-16.0, 0.0, 0.0), mat="cloak_hi", shade_bias=0.08, stage="blockout")
    # Draped hanging hood pouch tapering softly into a layered V down the upper back (Y ~ 17.6..22.2)
    mb.add_box_c("hood_pouch_up", "cloak_hood", (0.0, 20.92, 3.46), (4.22, 2.48, 1.18),
                 rot=(-12.0, 0.0, 0.0), mat="cloak",
                 face_mats={"north": "cloak_lining"}, face_ppu={"north": 3.0},
                 shade_bias=0.01, stage="blockout")
    mb.add_box_c("hood_pouch_mid", "cloak_hood", (0.0, 19.38, 3.62), (2.78, 1.98, 1.06),
                 rot=(6.0, 0.0, 0.0), mat="cloak",
                 face_mats={"north": "cloak_lining"}, face_ppu={"north": 3.0},
                 shade_bias=-0.01, stage="detail")
    mb.add_box_c("hood_pouch_tip", "cloak_hood", (0.0, 18.22, 3.36), (1.56, 1.56, 0.82),
                 rot=(16.0, 0.0, 45.0), mat="cloak_hi", shade_bias=0.05, stage="detail")

    # --- 5. Draped short shoulder capelet (cape_shoulder_r / l) with stepped gold pixel-art trim ---
    # Smooth curved shell sized to fully enclose the upper arm sleeve at ~16 deg abduction (and
    # rotated slightly outward on cape_shoulder_r when right_upper_arm abducts past 16 deg),
    # opening in a crisp inverted-V over the ivory shirt with the rolled cuff emerging underneath!
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        bn = f"cape_shoulder_{side}"
        in_x = "west" if sgn > 0 else "east"
        out_x = "east" if sgn > 0 else "west"
        # Top shoulder saddle + rounded outer shoulder bevel (completely covers shoulder cap!)
        mb.add_box_c(f"cape_{side}_top", bn, (sgn * 3.42, 22.12, 0.05), (3.42, 0.56, 3.72),
                     rot=(0.0, 0.0, -sgn * 14.0), mat="cloak_hi",
                     face_mats={"down": "cloak_lining"}, face_ppu={"down": 3.0},
                     shade_bias=0.07, stage="blockout")
        mb.add_box_c(f"cape_{side}_bevel", bn, (sgn * 4.82, 21.52, 0.08), (1.42, 0.58, 3.48),
                     rot=(0.0, 0.0, -sgn * 44.0), mat="cloak_hi",
                     face_mats={"down": "cloak_lining"}, shade_bias=0.06, stage="detail")
        # Front-inner diagonal drape opening in a crisp inverted-V from the throat star clasp
        mb.add_box_c(f"cape_{side}_front_in", bn, (sgn * 2.48, 20.98, -1.78), (2.12, 2.36, 0.42),
                     rot=(12.0, sgn * 6.0, sgn * 24.0), mat="cloak",
                     face_mats={"south": "cloak_lining", "down": "cloak_lining"},
                     face_tags={"north": f"cape_hem_in_{side}"},
                     shade_bias=0.04, stage="blockout")
        # Front-mid drape covering the entire front of the upper-arm sleeve cleanly (continuous hem!)
        mb.add_box_c(f"cape_{side}_front_out", bn, (sgn * 4.18, 20.46, -1.68), (2.82, 3.04, 0.44),
                     rot=(10.0, -sgn * 10.0, sgn * 22.0), mat="cloak",
                     face_mats={"south": "cloak_lining", "down": "cloak_lining"},
                     face_tags={"north": f"cape_hem_{side}"},
                     shade_bias=0.05, stage="blockout")
        # Chamfered front-outer corner sealing front_out to cape_side (aligned hem, zero sleeve peek!)
        mb.add_box_c(f"cape_{side}_corner_f", bn, (sgn * 5.26, 20.28, -1.16), (1.62, 3.16, 0.44),
                     rot=(8.0, -sgn * 44.0, sgn * 24.0), mat="cloak",
                     face_mats={"south": "cloak_lining", "down": "cloak_lining"},
                     face_tags={"north": f"cape_hem_{side}"},
                     shade_bias=0.04, stage="detail")
        # Outer-side shoulder drape (inner face stays cleanly outboard of arm sleeve & top of cuff!)
        mb.add_box_c(f"cape_{side}_side", bn, (sgn * 5.66, 20.26, 0.12), (0.44, 3.38, 3.18),
                     rot=(-4.0, -sgn * 4.0, sgn * 28.0), mat="cloak",
                     face_mats={in_x: "cloak_lining", "down": "cloak_lining"},
                     face_ppu={in_x: 3.0},
                     face_tags={out_x: f"cape_hem_side_{side}"},
                     shade_bias=0.03, stage="blockout")
        # Outer-rear sweeping capelet wing (drops lower toward Y ~ 17.2, flowing into cloak_side!)
        mb.add_box_c(f"cape_{side}_rear_out", bn, (sgn * 5.42, 19.62, 1.56), (0.44, 4.18, 2.38),
                     rot=(-12.0, sgn * 28.0, sgn * 26.0), mat="cloak",
                     face_mats={in_x: "cloak_lining", "down": "cloak_lining"},
                     face_ppu={in_x: 3.0},
                     face_tags={out_x: f"cape_hem_side_{side}"},
                     shade_bias=0.01, stage="detail")
        # Rear-shoulder capelet panel bridging smoothly over cloak_back_upper
        mb.add_box_c(f"cape_{side}_back", bn, (sgn * 3.58, 20.12, 2.02), (3.12, 3.68, 0.44),
                     rot=(-12.0, -sgn * 14.0, sgn * 20.0), mat="cloak",
                     face_mats={"north": "cloak_lining", "down": "cloak_lining"},
                     face_ppu={"north": 3.0},
                     face_tags={"south": f"cape_hem_{side}"},
                     shade_bias=0.00, stage="detail")

    # --- 6. Articulated mid-thigh rear cloak panels (Y ~ 9.0..21.8, open front, A-line flare) ---
    # cloak_back_upper (pivot (0, 21.75, 1.85), 5 gently pleated faceted panels)
    upper_panels = [
        ("cloak_bu_c", (0.0, 18.52, 2.38), (2.58, 6.65, 0.42), (-9.5, 0.0, 0.0), 0.02, "blockout"),
        ("cloak_bu_ir", (1.92, 18.50, 2.28), (2.12, 6.62, 0.40), (-9.0, 10.0, 5.0), -0.02, "detail"),
        ("cloak_bu_il", (-1.92, 18.50, 2.28), (2.12, 6.62, 0.40), (-9.0, -10.0, -5.0), -0.02, "detail"),
        ("cloak_bu_or", (3.38, 18.38, 2.02), (1.96, 6.48, 0.40), (-10.0, 22.0, 10.0), 0.01, "blockout"),
        ("cloak_bu_ol", (-3.38, 18.38, 2.02), (1.96, 6.48, 0.40), (-10.0, -22.0, -10.0), 0.01, "blockout"),
    ]
    for nm, ctr, sz, rot, bias, stg in upper_panels:
        mb.add_box_c(nm, "cloak_back_upper", ctr, sz, rot=rot, mat="cloak",
                     face_mats={"north": "cloak_lining", "down": "cloak_lining"},
                     face_ppu={"north": 3.0}, shade_bias=bias, stage=stg)
    # Two subtle vertical sculpted pleat ridges on upper back
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"cloak_bu_pleat_{side}", "cloak_back_upper",
                     (sgn * 1.18, 17.85, 2.58), (0.68, 5.15, 0.34),
                     rot=(-10.5, sgn * 6.0, sgn * 3.0), mat="cloak_hi",
                     face_mats={"north": "cloak_lining"}, shade_bias=0.05, stage="detail")

    # cloak_back_lower (pivot (0, 15.55, 2.85), overlaps upper by ~0.6 u, hem at Y ~ 9.0 u!)
    lower_panels = [
        ("cloak_bl_c", (0.0, 12.42, 3.62), (2.92, 6.85, 0.42), (-12.5, 0.0, 0.0), 0.02, "blockout"),
        ("cloak_bl_ir", (2.28, 12.44, 3.48), (2.42, 6.82, 0.40), (-12.0, 11.0, 7.5), -0.02, "detail"),
        ("cloak_bl_il", (-2.28, 12.44, 3.48), (2.42, 6.82, 0.40), (-12.0, -11.0, -7.5), -0.02, "detail"),
        ("cloak_bl_or", (4.18, 12.48, 3.02), (2.28, 6.68, 0.40), (-12.5, 24.0, 13.5), 0.01, "blockout"),
        ("cloak_bl_ol", (-4.18, 12.48, 3.02), (2.28, 6.68, 0.40), (-12.5, -24.0, -13.5), 0.01, "blockout"),
    ]
    for nm, ctr, sz, rot, bias, stg in lower_panels:
        mb.add_box_c(nm, "cloak_back_lower", ctr, sz, rot=rot, mat="cloak",
                     face_mats={"north": "cloak_lining", "down": "cloak_lining"},
                     face_ppu={"north": 3.0},
                     face_tags={"south": "cloak_hem"}, shade_bias=bias, stage=stg)
    # Matching lower sculpted pleat ridges with hem trim
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"cloak_bl_pleat_{side}", "cloak_back_lower",
                     (sgn * 1.42, 12.46, 3.78), (0.76, 6.68, 0.34),
                     rot=(-13.2, sgn * 6.0, sgn * 5.5), mat="cloak_hi",
                     face_mats={"north": "cloak_lining", "down": "cloak_lining"},
                     face_tags={"south": "cloak_hem"}, shade_bias=0.05, stage="detail")

    # --- 7. Flared side cloak wing panels (cloak_side_r / l, cleanly behind arms & satchel!) ---
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        bn = f"cloak_side_{side}"
        in_x = "west" if sgn > 0 else "east"
        out_x = "east" if sgn > 0 else "west"
        # Upper side wing wrapping smoothly from capelet into lower wing (stays behind scroll & arms)
        mb.add_box_c(f"cloak_s_{side}_up", bn, (sgn * 4.62, 17.85, 2.18), (0.42, 6.52, 2.32),
                     rot=(-10.0, -sgn * 32.0, sgn * 15.0), mat="cloak",
                     face_mats={in_x: "cloak_lining", "down": "cloak_lining"},
                     face_ppu={in_x: 3.0}, shade_bias=0.02, stage="blockout")
        # Lower flared side wing (creates the iconic sweeping A-line edge flanking satchel & left leg!)
        mb.add_box_c(f"cloak_s_{side}_low", bn, (sgn * 5.82, 12.52, 2.94), (0.42, 6.62, 2.68),
                     rot=(-12.5, -sgn * 34.0, sgn * 16.5), mat="cloak",
                     face_mats={in_x: "cloak_lining", "down": "cloak_lining"},
                     face_ppu={in_x: 3.0},
                     face_tags={out_x: "cloak_hem", "north": "cloak_hem_edge"},
                     shade_bias=0.03, stage="blockout")
        # Smooth forward-most angled hem flap (tucked flush with upper wing; crisp gold hem on both sides!)
        mb.add_box_c(f"cloak_s_{side}_edge", bn, (sgn * 5.78, 12.76, 2.38), (0.40, 6.24, 1.56),
                     rot=(-11.5, -sgn * 24.0, sgn * 16.0), mat="cloak_hi",
                     face_mats={in_x: "cloak_lining", "down": "cloak_lining"},
                     face_tags={out_x: "cloak_hem", in_x: "cloak_hem", "north": "cloak_hem_edge"},
                     shade_bias=0.04, stage="detail")
        # Rear corner bridge keeping cloak_side and cloak_back_lower seamless when slightly flared
        mb.add_box_c(f"cloak_s_{side}_bridge", bn, (sgn * 4.92, 12.62, 3.02), (0.40, 6.48, 1.62),
                     rot=(-12.5, -sgn * 56.0, sgn * 15.0), mat="cloak",
                     face_mats={in_x: "cloak_lining", "down": "cloak_lining"},
                     face_tags={out_x: "cloak_hem"},
                     shade_bias=-0.01, stage="detail")


def _build_torso_and_strap(mb: ModelBuilder) -> None:
    """Warm dark-brown trouser pelvis, sculpted waist, ivory linen shirt, placket & diagonal satchel strap."""
    # --- Pelvis / hips (trousers) ---
    mb.add_cube("pelvis_low", "pelvis", (-2.86, 13.28, -1.78), (2.86, 15.32, 1.80),
                mat="trouser", stage="blockout", face_tags={"north": "trouser_pelvis_f"})
    mb.add_cube("pelvis_up", "pelvis", (-2.60, 15.18, -1.68), (2.60, 16.42, 1.70),
                mat="trouser", shade_bias=0.02, stage="blockout")
    mb.add_cube("pelvis_crotch", "pelvis", (-0.72, 13.02, -1.52), (0.72, 13.55, 1.52),
                mat="trouser", shade_bias=-0.10, stage="detail")
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"hip_side_{side}", "pelvis", (sgn * 2.66, 14.42, 0.02), (0.42, 1.92, 3.08),
                     rot=(0.0, 0.0, sgn * 7.0), mat="trouser", shade_bias=-0.02, stage="detail")
        mb.add_box_c(f"rear_pocket_{side}", "pelvis", (sgn * 1.32, 13.98, 1.82), (1.68, 1.52, 0.28),
                     rot=(0.0, 0.0, sgn * 2.0), mat="trouser_hi", shade_bias=0.02,
                     face_tags={"south": "pocket_stitched"}, stage="detail")
    mb.add_box_c("pelvis_fly", "pelvis", (-0.06, 14.12, -1.76), (0.60, 1.38, 0.26),
                 mat="trouser", shade_bias=-0.06, stage="detail")

    # --- Waist (narrowest sculpted point) ---
    mb.add_cube("waist_band", "waist", (-2.48, 16.05, -1.62), (2.48, 16.58, 1.64),
                mat="trouser_hi", shade_bias=0.02, stage="blockout")
    mb.add_cube("waist_shirt", "waist", (-2.34, 16.48, -1.50), (2.34, 18.12, 1.52),
                mat="shirt", shade_bias=-0.04, stage="blockout")
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"waist_fold_{side}", "waist", (sgn * 2.34, 17.32, 0.02), (0.44, 1.12, 2.68),
                     rot=(0.0, 0.0, -sgn * 10.0), mat="shirt", shade_bias=-0.02, stage="detail")
    mb.add_box_c("waist_placket", "waist", (0.0, 17.30, -1.53), (0.52, 1.52, 0.26),
                 mat="shirt_placket", face_tags={"north": "shirt_placket"}, stage="detail")

    # --- Chest (warm ivory/cream linen shirt) ---
    mb.add_cube("chest_core", "chest", (-2.66, 17.92, -1.58), (2.66, 22.32, 1.62),
                mat="shirt", stage="blockout", face_tags={"north": "shirt_front"})
    mb.add_cube("chest_upper", "chest", (-2.74, 20.08, -1.52), (2.74, 22.10, 1.56),
                mat="shirt", shade_bias=0.03, stage="detail")
    for side, sgn in (("r", 1.0), ("l", -1.0)):
        mb.add_box_c(f"shoulder_slope_{side}", "chest", (sgn * 2.02, 22.24, 0.02), (1.68, 0.58, 2.94),
                     rot=(0.0, 0.0, -sgn * 12.0), mat="shirt", shade_bias=0.05, stage="detail")
        mb.add_box_c(f"chest_taper_{side}", "chest", (sgn * 2.52, 18.88, 0.02), (0.46, 1.88, 2.64),
                     rot=(0.0, 0.0, -sgn * 11.0), mat="shirt", shade_bias=-0.03, stage="detail")
        # Tiny crisp upturned ivory shirt collar peeking inside the open navy cloak collar (aria_head.png!)
        mb.add_box_c(f"shirt_collar_{side}", "chest", (sgn * 0.98, 22.58, -0.78), (0.34, 0.72, 1.28),
                     rot=(-10.0, -sgn * 16.0, -sgn * 10.0), mat="shirt_cuff", shade_bias=0.06, stage="detail")
    # Subtle, restrained, tailored adult front chest contour
    mb.add_box_c("chest_front_up", "chest", (0.0, 20.18, -1.58), (4.68, 2.28, 0.72),
                 rot=(10.0, 0.0, 0.0), mat="shirt", shade_bias=0.04, stage="detail")
    mb.add_box_c("chest_front_low", "chest", (0.0, 18.52, -1.58), (4.42, 1.52, 0.66),
                 rot=(-10.0, 0.0, 0.0), mat="shirt", shade_bias=-0.04, stage="detail")
    # Subtle vertical center dark-brown placket/seam (distinct widths avoid coplanar east/west!)
    mb.add_box_c("chest_placket_up", "chest", (0.0, 20.32, -1.86), (0.60, 2.38, 0.28),
                 rot=(10.0, 0.0, 0.0), mat="shirt_placket",
                 face_tags={"north": "shirt_placket"}, stage="detail")
    mb.add_box_c("chest_placket_low", "chest", (0.0, 18.56, -1.84), (0.56, 1.56, 0.28),
                 rot=(-10.0, 0.0, 0.0), mat="shirt_placket",
                 face_tags={"north": "shirt_placket"}, stage="detail")
    # Subtle rear shirt yoke (visible when cloak billows)
    mb.add_box_c("shirt_back_yoke", "chest", (0.0, 21.25, 1.60), (5.04, 1.58, 0.28),
                 mat="shirt", shade_bias=0.03, stage="detail")

    # --- Diagonal chestnut-brown leather satchel strap (left shoulder -X -> right hip +X, front & back!) ---
    # Note: Rz(+30) tilts a vertical bar's bottom toward +X (right hip) and top toward -X (left shoulder).
    mb.add_box_c("diag_strap_f_up", "chest", (-0.68, 20.48, -1.94), (0.94, 3.12, 0.34),
                 rot=(10.0, 0.0, 30.0), mat="leather",
                 face_tags={"north": "strap_stitched"}, shade_bias=0.04, stage="blockout")
    mb.add_box_c("diag_strap_f_mid", "chest", (0.56, 18.52, -1.96), (0.94, 2.15, 0.34),
                 rot=(-10.0, 0.0, 30.0), mat="leather",
                 face_tags={"north": "strap_stitched"}, shade_bias=0.02, stage="blockout")
    mb.add_box_c("diag_strap_f_low", "waist", (1.68, 16.82, -1.68), (0.92, 2.38, 0.34),
                 rot=(-4.0, 0.0, 30.0), mat="leather",
                 face_tags={"north": "strap_stitched"}, shade_bias=0.00, stage="detail")
    # Clean leather keeper loop on lower-mid front strap (leaves upper chest strap crisp like aria_torso.png!)
    mb.add_box_c("diag_strap_keeper", "chest", (0.52, 18.52, -2.02), (1.16, 0.56, 0.38),
                 rot=(-10.0, 0.0, 30.0), mat="leather_hi", shade_bias=0.06, stage="detail")
    # Over-left-shoulder strap (under capelet)
    mb.add_box_c("diag_strap_top", "chest", (-1.52, 22.34, 0.02), (0.92, 0.34, 3.32),
                 rot=(0.0, 0.0, 8.0), mat="leather", shade_bias=0.02, stage="detail")
    # Rear diagonal strap (left shoulder -X -> right hip +X)
    mb.add_box_c("diag_strap_b_up", "chest", (-0.18, 19.95, 1.72), (0.92, 4.92, 0.32),
                 rot=(-2.0, 0.0, 31.0), mat="leather",
                 face_tags={"south": "strap_stitched"}, shade_bias=-0.02, stage="detail")
    mb.add_box_c("diag_strap_b_low", "waist", (1.68, 16.82, 1.66), (0.92, 2.38, 0.32),
                 rot=(2.0, 0.0, 31.0), mat="leather",
                 face_tags={"south": "strap_stitched"}, shade_bias=-0.03, stage="detail")


def _build_belt_and_satchel(mb: ModelBuilder) -> None:
    """Neat brown leather waist belt + large right-hip satchel with brass buckle & hollow rolled scroll."""
    bo = (0.0, 15.55, 0.01)
    br = (0.0, 0.0, -2.0)
    mb.add_ring_wrap("belt_band", "belt", bo, 5.18, 3.44, 1.00, 0.34, rot=br, mat="leather", stage="blockout")
    for c in mb.cubes:
        if c.name == "belt_band_f":
            c.face_tags["north"] = "belt_front"

    # Neat centered 3D hollow square brass buckle + prong
    bk_pos = _add_local_pos(bo, br, (-0.15, 0.0, -2.00))
    mb.add_hollow_buckle("belt_buckle", "belt", bk_pos, 1.48, 1.38, 0.36, 0.28,
                         rot=br, mat="brass", prong=True, stage="detail")
    _add_local_box(mb, "belt_tail", "belt", bo, br,
                   (-1.68, -0.36, -2.12), (-0.82, 0.36, -1.86),
                   mat="leather_hi", face_tags={"north": "belt_front"}, stage="detail")
    # 5 belt loops + right-hip strap junction ring/keeper
    for nm, x0, x1, z0, z1 in (
        ("belt_loop_fr", 1.18, 1.62, -2.12, -1.76),
        ("belt_loop_fl", -1.98, -1.54, -2.14, -1.76),
        ("belt_loop_br", 1.28, 1.74, 1.76, 2.12),
        ("belt_loop_bl", -1.74, -1.28, 1.76, 2.12),
        ("belt_loop_bc", -0.24, 0.24, 1.76, 2.12),
    ):
        _add_local_box(mb, nm, "belt", bo, br, (x0, -0.58, z0), (x1, 0.58, z1),
                       mat="leather_dark", stage="detail")
    # Right-hip diagonal-strap anchor tabs (front & rear) + small brass D-ring
    _add_local_box(mb, "belt_strap_tab_f", "belt", bo, br,
                   (2.08, -0.62, -2.16), (2.98, 0.62, -1.32),
                   mat="leather_hi", shade_bias=0.04, stage="detail")
    _add_local_box(mb, "belt_strap_tab_b", "belt", bo, br,
                   (2.08, -0.62, 1.18), (2.98, 0.62, 2.12),
                   mat="leather", shade_bias=0.0, stage="detail")
    _add_local_box(mb, "belt_hip_ring", "belt", bo, br,
                   (2.76, -0.68, -0.45), (3.12, -0.18, 0.45),
                   mat="brass", shade_bias=0.06, stage="detail")

    # --- Large right-hip oiled-leather satchel (Y ~ 9.0..13.7 u, aria_torso.png & aria_legs.png!) ---
    # Local +X = outward buckled face, +Y = up, -Z = front gusset, +Z = rear gusset.
    po = (4.24, 11.25, -0.05)
    pr = (0.0, 13.0, -2.0)
    # Main body + subtly chamfered bottom base
    _add_local_box(mb, "satchel_body", "satchel", po, pr,
                   (-0.80, -2.02, -1.92), (0.88, 1.92, 1.92),
                   mat="leather", stage="blockout",
                   face_tags={"east": "satchel_front", "north": "satchel_side", "south": "satchel_side"})
    _add_local_box(mb, "satchel_base", "satchel", po, pr,
                   (-0.70, -2.26, -1.80), (0.76, -1.96, 1.80),
                   mat="leather_dark", shade_bias=0.04, stage="detail")
    # Recessed dark interior rim under the arched flap
    _add_local_box(mb, "satchel_mouth", "satchel", po, pr,
                   (-0.66, 1.84, -1.76), (0.72, 2.22, 1.76),
                   mat="leather_dark", shade_bias=-0.08, stage="detail")
    # Arched 3-part stitched flap (slightly narrower on rear-most edge to leave room for the scroll!)
    _add_local_box(mb, "satchel_flap_top", "satchel", po, pr,
                   (-0.84, 2.08, -1.98), (0.78, 2.44, 1.28),
                   mat="leather_hi", shade_bias=0.07, stage="blockout")
    _add_local_box(mb, "satchel_flap_bevel", "satchel", po, pr,
                   (0.60, 1.72, -1.96), (1.08, 2.28, 1.96),
                   mat="leather_hi", shade_bias=0.09, stage="detail")
    _add_local_box(mb, "satchel_flap_front", "satchel", po, pr,
                   (0.76, -0.02, -2.00), (1.14, 1.86, 2.00),
                   mat="leather_hi", shade_bias=0.04, stage="blockout",
                   face_tags={"east": "satchel_flap"})
    # Two subtle vertical flap-seam ridges & recessed front-side gussets
    for tag, zc in (("f", -1.28), ("b", 1.28)):
        _add_local_box(mb, f"satchel_flap_rib_{tag}", "satchel", po, pr,
                       (0.94, 0.02, zc - 0.14), (1.20, 1.82, zc + 0.14),
                       mat="leather", shade_bias=-0.02, stage="detail")
    _add_local_box(mb, "satchel_gusset_f", "satchel", po, pr,
                   (-0.66, -1.86, -2.14), (0.68, 1.68, -1.84),
                   mat="leather", shade_bias=-0.04, stage="detail")
    _add_local_box(mb, "satchel_gusset_b", "satchel", po, pr,
                   (-0.66, -1.86, 1.84), (0.68, 1.68, 2.14),
                   mat="leather", shade_bias=-0.05, stage="detail")
    # Crisp upper gusset strap-collar bands (visible on right side of satchel in aria_legs.png!)
    _add_local_box(mb, "satchel_collar_f", "satchel", po, pr,
                   (-0.74, 1.48, -2.22), (0.74, 2.02, -1.88),
                   mat="leather_hi", shade_bias=0.06, stage="detail")
    _add_local_box(mb, "satchel_collar_b", "satchel", po, pr,
                   (-0.74, 1.48, 1.88), (0.74, 2.02, 2.22),
                   mat="leather_hi", shade_bias=0.05, stage="detail")
    # Vertical center leather strap + keeper tab running under the 3D hollow square brass buckle
    _add_local_box(mb, "satchel_keeper_tab", "satchel", po, pr,
                   (0.72, -1.32, -0.44), (1.08, 0.18, 0.44),
                   mat="leather", shade_bias=0.02, stage="detail")
    _add_local_box(mb, "satchel_buckle_back", "satchel", po, pr,
                   (0.92, -0.68, -0.48), (1.22, 0.56, 0.48),
                   mat="leather_dark", shade_bias=-0.04, stage="detail")
    sbk_pos = _add_local_pos(po, pr, (1.18, -0.06, 0.0))
    sbk_rot = _compose_rot(pr, (0.0, 90.0, 0.0))
    mb.add_hollow_buckle("satchel_buckle", "satchel", sbk_pos, 1.42, 1.48, 0.34, 0.28,
                         rot=sbk_rot, mat="brass", stage="detail")

    # Dual suspension straps linking satchel front & rear up-and-in to the right-hip belt (stays outboard of thigh!)
    mb.add_box_c("satchel_susp_f", "satchel", (3.52, 14.38, -1.58), (0.44, 2.24, 0.76),
                 rot=(8.0, 12.0, 24.0), mat="leather",
                 face_tags={"east": "strap_stitched"}, shade_bias=0.03, stage="detail")
    mb.add_box_c("satchel_susp_b", "satchel", (3.62, 14.42, 0.58), (0.44, 2.22, 0.76),
                 rot=(-10.0, 12.0, 26.0), mat="leather",
                 face_tags={"east": "strap_stitched"}, shade_bias=-0.01, stage="detail")

    # --- 3D hollow-topped true-octagonal rolled parchment scroll tucked into outer-rear of satchel! ---
    so = _add_local_pos(po, pr, (0.04, 3.16, 1.54))
    sr = _compose_rot(pr, (10.0, 0.0, -5.0))  # tilts top slightly back (+Z) & outward (+X), clear of arm & cloak!
    # 8 smooth tangent octagonal walls (alternating height by 0.04 u -> zero coplanar top/bot overlap!)
    scroll_r = 0.56
    for i in range(8):
        ang = i * 45.0
        ar = math.radians(ang)
        wc = _add_local_pos(so, sr, (scroll_r * math.sin(ar), 0.0, -scroll_r * math.cos(ar)))
        wr = _compose_rot(sr, (0.0, -ang, 0.0))
        wh = 2.74 if (i % 2 == 0) else 2.68
        mb.add_box_c(
            f"scroll_wall_{i}", "satchel", wc, (0.58, wh, 0.25),
            rot=wr, mat="parchment",
            face_mats={"south": "parchment_dark"},
            shade_bias=0.05 if (i % 2 == 0) else 0.01,
            stage="blockout" if (i % 2 == 0) else "detail",
        )
    # Deep recessed dark-parchment interior plug so the top reads as a genuine hollow rolled tube!
    _add_local_box(mb, "scroll_hollow_plug", "satchel", so, sr,
                   (-0.44, -1.24, -0.44), (0.44, 0.62, 0.44),
                   mat="parchment_dark", shade_bias=-0.16, stage="detail")
    # Subtle leather lip collar holding the scroll snug inside the satchel's rear-top corner
    _add_local_box(mb, "satchel_scroll_lip", "satchel", po, pr,
                   (-0.82, 1.64, 1.24), (0.86, 2.16, 2.02),
                   mat="leather", shade_bias=-0.02, stage="detail")


def _build_arms_and_map(mb: ModelBuilder) -> None:
    """Ivory rolled-sleeve arms, brown leather wrist wraps, bare hands with thumbs, and hidden folded map."""
    for side, sgn in (("right", 1.0), ("left", -1.0)):
        sh = "r" if sgn > 0 else "l"
        cx = sgn * 3.92
        ub, fb, hb = f"{side}_upper_arm", f"{side}_forearm", f"{side}_hand"

        # Trim upper sleeve & shoulder cap tucked cleanly inside the draped shoulder capelet
        mb.add_box_c(f"arm_{sh}_sleeve", ub, (sgn * 3.76, 19.32, 0.05), (1.88, 2.68, 1.98),
                     mat="shirt", stage="blockout")
        mb.add_box_c(f"arm_{sh}_shoulder", ub, (sgn * 3.28, 21.02, 0.05), (1.72, 1.08, 1.88),
                     rot=(0.0, 0.0, -sgn * 24.0), mat="shirt", shade_bias=0.04, stage="detail")
        mb.add_box_c(f"arm_{sh}_fold", ub, (sgn * 3.84, 18.88, -0.02), (1.92, 1.18, 2.02),
                     rot=(3.0, 0.0, sgn * 5.0), mat="shirt", shade_bias=0.02, stage="detail")
        # Dark recessed cuff interior cap
        mb.add_box_c(f"arm_{sh}_cuff_in", ub, (cx, 17.56, 0.05), (2.06, 0.42, 2.14),
                     mat="shirt_dark", stage="detail")
        # Chunky 3D rolled ivory elbow-length sleeve cuff emerging cleanly below capelet (aria_torso.png!)
        mb.add_ring_wrap(f"arm_{sh}_cuff", ub, (cx, 17.72, 0.05),
                         2.02, 2.10, 1.26, 0.36, mat="shirt_cuff", shade_bias=0.06, stage="blockout")

        # Bare forearm + overlapping elbow block for clean 90-deg bends
        mb.add_box_c(f"arm_{sh}_elbow", fb, (cx, 17.62, 0.05), (1.64, 1.18, 1.70),
                     mat="skin", shade_bias=-0.04, stage="detail")
        mb.add_box_c(f"arm_{sh}_fore", fb, (cx, 16.02, 0.05), (1.76, 3.22, 1.82),
                     mat="skin", stage="blockout")
        # Neat brown leather wrist wrap (NOT fingerless gloves; matches aria_torso.png!)
        mb.add_ring_wrap(f"wrist_{sh}_wrap", fb, (cx, 14.58, 0.05),
                         1.70, 1.76, 0.96, 0.28, mat="wrist_wrap", shade_bias=0.02, stage="blockout")
        mb.add_box_c(f"wrist_{sh}_tie", fb, (cx + sgn * 1.10, 14.58, 0.05), (0.25, 0.36, 0.38),
                     mat="leather_dark", stage="detail")

        # Bare block-based hand with subtle tapered fingers & sculpted inner thumb
        mb.add_box_c(f"hand_{sh}_palm", hb, (cx, 13.68, 0.05), (1.80, 1.14, 1.86),
                     mat="skin", stage="blockout")
        mb.add_box_c(f"hand_{sh}_fingers", hb, (cx, 12.64, 0.02), (1.74, 1.12, 1.76),
                     mat="skin", face_tags={"north": "fingers", "east": "fingers", "west": "fingers"},
                     stage="blockout")
        mb.add_box_c(f"hand_{sh}_tips", hb, (cx - sgn * 0.08, 12.18, -0.02), (1.50, 0.38, 1.60),
                     mat="skin", shade_bias=-0.05, stage="detail")
        mb.add_box_c(f"hand_{sh}_thumb", hb, (cx - sgn * 0.78, 13.02, -0.78), (0.60, 1.00, 0.66),
                     rot=(18.0, 0.0, -sgn * 14.0), mat="skin", shade_bias=-0.02, stage="detail")

    # --- Hidden-by-default 3-panel open folded parchment map (prop_manual, shown ONLY in read_book) ---
    # Authored directly in RiggedCompanionModel's exact reading-pose frame so zero Java offset is needed!
    m_waist = _mat4_rot_about((0.0, 16.3, 0.0), (-3.0, 0.0, 0.0))
    m_chest = m_waist @ _mat4_rot_about((0.0, 17.9, 0.0), (-5.0, 0.0, 0.0))
    m_lua = m_chest @ _mat4_rot_about((-3.30, 21.55, 0.05), (34.0, -18.0, -12.0))
    m_lfa = m_lua @ _mat4_rot_about((-3.92, 17.50, 0.05), (42.0, -16.0, 20.0))
    m_lh = m_lfa @ _mat4_rot_about((-3.92, 14.15, 0.05), (-12.0, 0.0, 0.0))
    m_pm = m_lh @ _mat4_rot_about((-3.92, 12.70, -0.80), (-18.0, 0.0, 0.0), (0.8, 0.5, -0.4))
    inv_pm = np.linalg.inv(m_pm)

    # Desired world-space map: centered nicely across both hands, gently angled up (rx = -6 deg tilts
    # +Y slightly toward -Z viewer? No, rx = +8 tilts +Y toward +Z Aria; rx = +6 lets BOTH Aria and an
    # elevated 3/4 camera read the painted terrain, winding blue river & red X!).
    map_origin_w = np.array([0.22, 16.92, -6.95], dtype=np.float64)
    map_base_R = rot_matrix_zyx((4.0, 0.0, 0.0))
    # 3 flush accordion-folded panels (exact hinge Y matching: +-1.14*sin(7) ~= +-0.14)
    panels = [
        ("map_panel_r", (2.22, 0.04, 0.0), (2.34, 0.25, 4.42), (0.0, 0.0, 9.0), "map_0"),
        ("map_panel_c", (0.0, 0.0, 0.0), (2.28, 0.25, 4.38), (0.0, 0.0, -7.0), "map_1"),
        ("map_panel_l", (-2.22, -0.04, 0.0), (2.34, 0.25, 4.42), (0.0, 0.0, 9.0), "map_2"),
    ]
    for nm, off, sz, fold_rot, tag in panels:
        cw = map_origin_w + map_base_R @ np.array(off, dtype=np.float64)
        Rw = map_base_R @ rot_matrix_zyx(fold_rot)
        cl = (inv_pm @ np.array([cw[0], cw[1], cw[2], 1.0]))[:3]
        Rl = inv_pm[:3, :3] @ Rw
        mb.add_box_c(
            nm, "prop_manual",
            (float(cl[0]), float(cl[1]), float(cl[2])),
            sz,
            rot=_euler_zyx_from_matrix(Rl),
            mat="parchment",
            face_px={"up": (16, 26), "down": (12, 18)},
            face_tags={"up": tag, "down": "map_back"},
            stage="detail",
        )


def _build_legs_and_boots(mb: ModelBuilder) -> None:
    """Warm dark-brown trousers with small 3D thigh pockets & tall cuffed notched buckled riding boots."""
    for side, sgn in (("right", 1.0), ("left", -1.0)):
        sh = "r" if sgn > 0 else "l"
        cx = sgn * 1.62
        tb, sb, fb = f"{side}_thigh", f"{side}_shin", f"{side}_foot"

        # Thigh + subtle knee-taper & overlapping knee-joint cap
        mb.add_box_c(f"thigh_{sh}", tb, (cx, 10.72, 0.0), (2.54, 5.92, 2.68),
                     mat="trouser", stage="blockout",
                     face_tags={"north": f"thigh_front_{sh}"})
        mb.add_box_c(f"thigh_{sh}_knee_fold", tb, (cx, 8.28, -0.06), (2.48, 1.08, 2.62),
                     rot=(-5.0, 0.0, 0.0), mat="trouser", shade_bias=0.03, stage="detail")
        mb.add_box_c(f"knee_{sh}_joint", sb, (cx, 7.86, 0.0), (2.30, 1.32, 2.40),
                     mat="trouser", shade_bias=-0.06, stage="detail")

        # Short trouser shin tucking cleanly into the tall cuffed riding boot
        mb.add_box_c(f"shin_{sh}_pant", sb, (cx, 7.05, 0.0), (2.40, 1.98, 2.46),
                     mat="trouser", shade_bias=-0.03, stage="blockout")

        # Tall boot shaft (darker brown visible inside the front cuff notch & between cuff and ankle strap)
        mb.add_box_c(f"boot_{sh}_shaft", sb, (cx, 4.35, 0.05), (2.32, 4.18, 2.42),
                     mat="boot_dark", shade_bias=0.02, stage="blockout")

        # Chunky folded-over top boot cuff (outer width 3.02 -> 0.22 u clean gap between inner cuffs!)
        # Includes the iconic front-center vertical notch + slightly recessed upper tab (aria_legs.png!).
        ix, iz = 1.18, 1.24
        thick = 0.33
        ox, oz = ix + thick, iz + thick  # ox = 1.51 -> inner edge at |X| = 0.11
        cz = 0.05
        y0, y1 = 4.92, 6.72
        notch_hw = 0.28
        # Front left & right cuff wings (disjoint around the center vertical notch!)
        mb.add_cube(f"boot_cuff_{sh}_fl", sb, (cx - ox, y0, cz - oz), (cx - notch_hw, y1, cz - iz),
                    mat="boot_cuff", shade_bias=0.05, stage="blockout")
        mb.add_cube(f"boot_cuff_{sh}_fr", sb, (cx + notch_hw, y0, cz - oz), (cx + ox, y1, cz - iz),
                    mat="boot_cuff", shade_bias=0.05, stage="blockout")
        # Upper-center recessed tab bridging the top of the notch (leaves y=4.92..5.88 open!)
        mb.add_cube(f"boot_cuff_{sh}_ftab", sb, (cx - notch_hw, 5.88, cz - oz + 0.07), (cx + notch_hw, y1 - 0.02, cz - iz),
                    mat="boot_cuff", shade_bias=-0.02, stage="detail")
        # Back & side cuff bars (disjoint, zero coplanar overlap)
        mb.add_cube(f"boot_cuff_{sh}_b", sb, (cx - ox, y0, cz + iz), (cx + ox, y1, cz + oz),
                    mat="boot_cuff", shade_bias=-0.02, stage="blockout")
        mb.add_cube(f"boot_cuff_{sh}_r", sb, (cx + ix, y0, cz - iz), (cx + ox, y1, cz + iz),
                    mat="boot_cuff", shade_bias=0.02, stage="blockout")
        mb.add_cube(f"boot_cuff_{sh}_l", sb, (cx - ox, y0, cz - iz), (cx - ix, y1, cz + iz),
                    mat="boot_cuff", shade_bias=0.02, stage="blockout")
        # Crisp slightly-lighter top fold rim strictly above y1
        mb.add_ring_wrap(f"boot_cuff_rim_{sh}", sb, (cx, y1 + 0.13, cz),
                         2.38, 2.50, 0.26, 0.27, mat="boot_cuff", shade_bias=0.11, stage="detail")

        # Chunky ankle strap + 3D hollow square brass buckle (aria_legs.png!)
        mb.add_ring_wrap(f"boot_{sh}_strap", sb, (cx, 3.78, 0.05),
                         2.26, 2.36, 1.12, 0.31, mat="boot", shade_bias=0.04, stage="detail")
        mb.add_hollow_buckle(f"boot_{sh}_buckle", sb, (cx, 3.78, -1.48),
                             1.42, 1.38, 0.34, 0.28, mat="brass", stage="detail")

        # Foot: split heel + front tread sole with arch gap (strictly grounded at Y = 0.0!), beveled toe box
        mb.add_cube(f"boot_{sh}_heel", fb, (cx - 1.40, 0.0, -0.04), (cx + 1.40, 0.88, 1.54),
                    mat="boot_sole", stage="blockout")
        mb.add_cube(f"boot_{sh}_sole_f", fb, (cx - 1.44, 0.0, -3.00), (cx + 1.44, 0.82, -0.52),
                    mat="boot_sole", stage="blockout")
        mb.add_cube(f"boot_{sh}_welt", fb, (cx - 1.36, 0.74, -2.90), (cx + 1.36, 1.06, 1.44),
                    mat="boot_sole", shade_bias=0.06, stage="detail")
        mb.add_cube(f"boot_{sh}_rear", fb, (cx - 1.24, 0.98, -0.78), (cx + 1.24, 2.74, 1.36),
                    mat="boot", shade_bias=-0.03, stage="blockout")
        mb.add_cube(f"boot_{sh}_counter", fb, (cx - 1.29, 1.06, 0.92), (cx + 1.29, 2.04, 1.48),
                    mat="boot", shade_bias=0.03, stage="detail")
        mb.add_cube(f"boot_{sh}_toe", fb, (cx - 1.28, 1.02, -2.82), (cx + 1.28, 2.30, -0.62),
                    mat="boot", shade_bias=0.05, stage="blockout")
        mb.add_box_c(f"boot_{sh}_vamp", fb, (cx, 2.24, -1.52), (2.40, 0.82, 1.62),
                     rot=(-24.0, 0.0, 0.0), mat="boot", shade_bias=0.07, stage="detail")
        mb.add_box_c(f"boot_{sh}_toe_cap", fb, (cx, 1.64, -2.70), (2.36, 1.08, 0.36),
                     rot=(6.0, 0.0, 0.0), mat="boot", shade_bias=0.09, stage="detail")
        mb.add_box_c(f"boot_{sh}_toe_top", fb, (cx, 2.26, -2.26), (2.28, 0.34, 0.98),
                     rot=(-8.0, 0.0, 0.0), mat="boot_cuff", shade_bias=0.06, stage="detail")

    # Small 3D thigh pockets (visible in aria_legs.png!)
    # Left thigh: outer-side travel pocket + flap
    mb.add_box_c("thigh_pocket_l", "left_thigh", (-2.88, 11.28, -0.18), (0.36, 2.02, 1.62),
                 rot=(0.0, 0.0, -2.0), mat="trouser_hi", shade_bias=0.04,
                 face_tags={"west": "pocket_stitched"}, stage="detail")
    mb.add_box_c("thigh_pocket_l_flap", "left_thigh", (-2.94, 12.06, -0.18), (0.38, 0.52, 1.68),
                 rot=(0.0, 0.0, -2.0), mat="trouser_hi", shade_bias=0.09,
                 face_tags={"west": "pocket_flap"}, stage="detail")
    # Right thigh: front-outer travel pocket + flap (matches aria_legs.png & stays clear of satchel!)
    mb.add_box_c("thigh_pocket_r", "right_thigh", (2.18, 10.92, -1.36), (1.18, 1.96, 0.30),
                 rot=(0.0, 0.0, 1.0), mat="trouser_hi", shade_bias=0.04,
                 face_tags={"north": "pocket_stitched"}, stage="detail")
    mb.add_box_c("thigh_pocket_r_flap", "right_thigh", (2.18, 11.68, -1.42), (1.24, 0.50, 0.32),
                 rot=(0.0, 0.0, 1.0), mat="trouser_hi", shade_bias=0.09,
                 face_tags={"north": "pocket_flap"}, stage="detail")


def _register_expressions(mb: ModelBuilder) -> None:
    """Registers extra non-overlapping UV regions for the 10 expressions + half-blink."""
    for ename in EXPRESSION_NAMES:
        if ename != "gentle_smile":
            mb.register_extra_region(f"eyes:{ename}", *EYE_SPRITE_PX, cutout=True)
            mb.register_extra_region(f"mouth:{ename}", *MOUTH_SPRITE_PX, cutout=True)
    mb.register_extra_region("eyes:blink_half", *EYE_SPRITE_PX, cutout=True)


def finalize_expressions(mb: ModelBuilder) -> None:
    """Populates mb.expressions using packed UV rects and Aria's composed 3D brow poses."""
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

    # brow_r (+X): Rz(+deg) lifts outer end & lowers inner end; Rz(-deg) lifts inner end.
    # Aria's default brows are relaxed and straighter than Ember's; `serious` drops them low & steady
    # (composed, colder, calculating — NOT an angry cartoon scowl!).
    brow_poses = {
        "neutral":       ((0.0, 0.00, 0.0), (0.0, 0.0, 0.0),   (0.0, 0.00, 0.0), (0.0, 0.0, 0.0)),
        "gentle_smile":  ((0.0, 0.04, 0.0), (0.0, 0.0, -2.0),  (0.0, 0.04, 0.0), (0.0, 0.0, 2.0)),
        "happy":         ((0.0, 0.12, 0.0), (0.0, 0.0, -4.0),  (0.0, 0.12, 0.0), (0.0, 0.0, 4.0)),
        "curious":       ((0.0, 0.20, 0.0), (0.0, 0.0, -7.0),  (0.0, -0.05, 0.0), (0.0, 0.0, -5.0)),
        "concerned":     ((0.0, 0.06, 0.0), (0.0, 0.0, -12.0), (0.0, 0.06, 0.0), (0.0, 0.0, 12.0)),
        "surprised":     ((0.0, 0.30, 0.0), (0.0, 0.0, -5.0),  (0.0, 0.30, 0.0), (0.0, 0.0, 5.0)),
        "sad":           ((0.0, -0.02, 0.0), (0.0, 0.0, -16.0), (0.0, -0.02, 0.0), (0.0, 0.0, 16.0)),
        "annoyed":       ((0.0, -0.18, 0.0), (0.0, 0.0, 13.0), (0.0, -0.08, 0.0), (0.0, 0.0, -9.0)),
        "serious":       ((0.0, -0.28, 0.0), (0.0, 0.0, 6.5),  (0.0, -0.28, 0.0), (0.0, 0.0, -6.5)),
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
    mb.expressions["blink_half"] = {
        "uv_slots": {"eyes": list(mb.extra_regions["eyes:blink_half"].rect)},
        "bones": {},
    }


def build_aria_model(include_expressions: bool = True, ppu: float = 4.0) -> ModelBuilder:
    mb = ModelBuilder("aria_v2", tex_size=512, default_ppu=ppu)
    mb.mat_colors = dict(MAT_TINTS)
    _build_skeleton(mb)
    _build_head_and_face(mb)
    _build_hair(mb)
    body_start = len(mb.cubes)
    _build_braid(mb)
    _build_cloak(mb)
    _build_torso_and_strap(mb)
    _build_belt_and_satchel(mb)
    _build_arms_and_map(mb)
    _build_legs_and_boots(mb)
    # Retain the original garment/strap pixel patterns across the head redesign.
    for i, cube in enumerate(mb.cubes[body_start:], start=132):
        cube.seed = i
    _build_locks(mb)
    if include_expressions:
        _register_expressions(mb)
    return mb
