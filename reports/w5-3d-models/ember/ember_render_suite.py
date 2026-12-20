"""Renders all required Section 11 offline visual deliverables for Ember v2 from the actual .bbmodel."""
from __future__ import annotations

import math
from pathlib import Path
import shutil
import numpy as np

from ember_geometry import EXPRESSION_NAMES, MAT_TINTS
from ember_poses import get_poses
from png_io import make_grid_sheet, read_png, resize_bilinear, resize_nearest, write_png
from scene_render import (
    MODE_CLAY,
    MODE_HERO_REF,
    MODE_MC_EXACT,
    MODE_MC_FRONT,
    MODE_MC_WARM,
    MODE_NEUTRAL,
    MODE_SILHOUETTE,
    RenderJob,
    anchor_matrix,
    build_triangles,
    load_bbmodel_and_meta,
    make_proxy_lantern,
    make_proxy_sword,
    orbit_eye,
    run_render_batch,
)

PARCH_T, PARCH_B = (0.975, 0.91, 0.82), (0.95, 0.87, 0.77)
NEUT_T, NEUT_B = (0.93, 0.93, 0.92), (0.85, 0.85, 0.84)
MC_SKY_T, MC_SKY_B = (0.58, 0.74, 0.94), (0.76, 0.84, 0.74)
MC_WARM_T, MC_WARM_B = (0.24, 0.20, 0.18), (0.18, 0.15, 0.14)


def _crop_ref(trio: np.ndarray, y0: float, y1: float, x0: float, x1: float, target_h: int) -> np.ndarray:
    h, w = trio.shape[:2]
    crop = trio[int(h * y0):int(h * y1), int(w * x0):int(w * x1)]
    ch, cw = crop.shape[:2]
    return resize_bilinear(crop, int(round(cw * target_h / ch)), target_h)


def render_all_deliverables(
    mb,
    bb_path: Path,
    rt_path: Path,
    tex_path: Path,
    out_dir: Path,
    ref_trio_path: Path,
    ssaa: int = 2,
) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    tmp = out_dir / "_tmp_full"
    tmp.mkdir(parents=True, exist_ok=True)

    atlas = read_png(tex_path)
    model = load_bbmodel_and_meta(bb_path, rt_path)
    tints = {c.name: MAT_TINTS.get(c.mat, (0.78, 0.76, 0.73)) for c in mb.cubes}
    poses = get_poses()
    trio = read_png(ref_trio_path)

    # 1. Orthographic & 3/4 turnaround (individual deliverables + combined sheet)
    tgt = (0.0, 15.6, 0.0)
    tris_rest, _ = build_triangles(model, pose=poses["rest"]["bones"], expression="gentle_smile", cube_tints=tints)
    run_render_batch(atlas, tris_rest, [
        RenderJob(out_dir / "ember_ortho_front.png", 420, 720, MODE_NEUTRAL, orbit_eye(tgt, 60, 0, 0), tgt, 35.0, proj=0, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(out_dir / "ember_ortho_right.png", 420, 720, MODE_NEUTRAL, orbit_eye(tgt, 60, 90, 0), tgt, 35.0, proj=0, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(out_dir / "ember_ortho_rear.png", 420, 720, MODE_NEUTRAL, orbit_eye(tgt, 60, 180, 0), tgt, 35.0, proj=0, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(out_dir / "ember_ortho_left.png", 420, 720, MODE_NEUTRAL, orbit_eye(tgt, 60, -90, 0), tgt, 35.0, proj=0, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(out_dir / "ember_3q_front.png", 420, 720, MODE_NEUTRAL, orbit_eye(tgt, 78, 28, 8), tgt, 25.5, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B),
        RenderJob(out_dir / "ember_3q_rear.png", 420, 720, MODE_NEUTRAL, orbit_eye(tgt, 78, 150, 10), tgt, 25.5, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B),
        RenderJob(tmp / "mc_3q_front.png", 420, 720, MODE_MC_EXACT, orbit_eye(tgt, 78, 28, 8), tgt, 25.5, proj=1, ssaa=ssaa, bg_top=MC_SKY_T, bg_bot=MC_SKY_B),
        RenderJob(tmp / "sil_front.png", 420, 720, MODE_SILHOUETTE, orbit_eye(tgt, 60, 0, 0), tgt, 35.0, proj=0, ssaa=ssaa, bg_top=(0.96, 0.96, 0.95), bg_bot=(0.96, 0.96, 0.95), ground_shadow=0),
        # Face & hair close-ups
        RenderJob(tmp / "face_front.png", 440, 440, MODE_NEUTRAL, orbit_eye((0, 26.2, -0.5), 27.5, 0, 2), (0, 26.2, -0.5), 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "face_3q_neut.png", 440, 440, MODE_NEUTRAL, orbit_eye((0, 26.2, -0.3), 28.0, 24, 5), (0, 26.2, -0.3), 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "face_3q_mc.png", 440, 440, MODE_MC_EXACT, orbit_eye((0, 26.2, -0.3), 28.0, 24, 5), (0, 26.2, -0.3), 26.0, proj=1, ssaa=ssaa, bg_top=MC_SKY_T, bg_bot=MC_SKY_B, ground_shadow=0),
        RenderJob(tmp / "hair_3qf.png", 420, 420, MODE_NEUTRAL, orbit_eye((0, 26.8, 0.1), 29, 32, 12), (0, 26.8, 0.1), 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "hair_right.png", 420, 420, MODE_NEUTRAL, orbit_eye((0, 26.8, 0.2), 29, 90, 8), (0, 26.8, 0.2), 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "hair_3qb.png", 420, 420, MODE_NEUTRAL, orbit_eye((0, 26.8, 0.2), 29, 152, 12), (0, 26.8, 0.2), 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "hair_top.png", 420, 420, MODE_NEUTRAL, orbit_eye((0, 27.0, 0.2), 29, 15, 52), (0, 27.0, 0.2), 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        # Torso & boots close-ups
        RenderJob(tmp / "torso_3q.png", 420, 420, MODE_NEUTRAL, orbit_eye((0.2, 16.5, 0.0), 30, 26, 6), (0.2, 16.5, 0.0), 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "boots_3q.png", 420, 420, MODE_NEUTRAL, orbit_eye((0.0, 5.2, -0.4), 28, 30, 10), (0.0, 5.2, -0.4), 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B),
    ])

    write_png(out_dir / "ember_turnaround_sheet.png", make_grid_sheet(
        [
            ("FRONT ORTHO", read_png(out_dir / "ember_ortho_front.png")),
            ("RIGHT ORTHO", read_png(out_dir / "ember_ortho_right.png")),
            ("REAR ORTHO", read_png(out_dir / "ember_ortho_rear.png")),
            ("LEFT ORTHO", read_png(out_dir / "ember_ortho_left.png")),
            ("3/4 FRONT (NEUTRAL)", read_png(out_dir / "ember_3q_front.png")),
            ("3/4 REAR (NEUTRAL)", read_png(out_dir / "ember_3q_rear.png")),
            ("3/4 FRONT (MC EXACT)", read_png(tmp / "mc_3q_front.png")),
            ("FRONT SILHOUETTE", read_png(tmp / "sil_front.png")),
        ],
        cols=4,
        title="EMBER V2 - TURNAROUND (512X512 ATLAS)",
        subtitle="OFFLINE SOFTWARE RENDER FROM EMBER_V2.BBMODEL - NOT LIVE IN-GAME",
    ))

    # 2. Untextured clay render (deliverable)
    tris_clay, _ = build_triangles(model, pose=poses["rest"]["bones"], cube_tints=tints, include_overlays=False)
    run_render_batch(atlas, tris_clay, [
        RenderJob(tmp / "clay_f.png", 360, 620, MODE_CLAY, orbit_eye(tgt, 78, 26, 8), tgt, 25.5, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B),
        RenderJob(tmp / "clay_r.png", 360, 620, MODE_CLAY, orbit_eye(tgt, 60, 90, 0), tgt, 35.0, proj=0, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "clay_b.png", 360, 620, MODE_CLAY, orbit_eye(tgt, 78, 152, 10), tgt, 25.5, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B),
    ])
    write_png(out_dir / "ember_untextured_clay.png", make_grid_sheet(
        [
            ("3/4 FRONT CLAY", read_png(tmp / "clay_f.png")),
            ("RIGHT ORTHO CLAY", read_png(tmp / "clay_r.png")),
            ("3/4 REAR CLAY", read_png(tmp / "clay_b.png")),
        ],
        cols=3,
        title="EMBER V2 - UNTEXTURED GEOMETRY",
        subtitle="OFFLINE CLAY RENDER FROM EMBER_V2.BBMODEL - NOT LIVE IN-GAME",
    ))

    # 3. Side-by-side comparison vs Aria-Trio.png B (hero pose, happy & gentle_smile, studio + MC exact + warm)
    tris_hero_happy, _ = build_triangles(model, pose=poses["hero_ref"]["bones"], expression="happy", cube_tints=tints)
    tris_hero_gentle, _ = build_triangles(model, pose=poses["hero_ref"]["bones"], expression="gentle_smile", cube_tints=tints)
    run_render_batch(atlas, tris_hero_happy, [
        RenderJob(tmp / "hero_warm.png", 380, 720, MODE_HERO_REF, orbit_eye((0, 15.3, 0), 78, 22, 6), (0, 15.3, 0), 24.8, proj=1, ssaa=ssaa, bg_top=PARCH_T, bg_bot=PARCH_B),
        RenderJob(tmp / "hero_face_happy.png", 440, 440, MODE_HERO_REF, orbit_eye((0, 26.2, -0.3), 28.0, 22, 6), (0, 26.2, -0.3), 26.0, proj=1, ssaa=ssaa, bg_top=PARCH_T, bg_bot=PARCH_B, ground_shadow=0),
    ])
    run_render_batch(atlas, tris_hero_gentle, [
        RenderJob(tmp / "hero_neut.png", 380, 720, MODE_NEUTRAL, orbit_eye((0, 15.3, 0), 78, 22, 6), (0, 15.3, 0), 24.8, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B),
        RenderJob(tmp / "hero_mc.png", 380, 720, MODE_MC_EXACT, orbit_eye((0, 15.3, 0), 78, 22, 6), (0, 15.3, 0), 24.8, proj=1, ssaa=ssaa, bg_top=MC_SKY_T, bg_bot=MC_SKY_B),
        RenderJob(tmp / "hero_mc_warm.png", 380, 720, MODE_MC_WARM, orbit_eye((0, 15.3, 0), 78, 22, 6), (0, 15.3, 0), 24.8, proj=1, ssaa=ssaa, bg_top=MC_WARM_T, bg_bot=MC_WARM_B),
    ])
    ref_full = _crop_ref(trio, 0.0, 0.925, 0.355, 0.655, 720)
    write_png(out_dir / "ember_vs_reference.png", make_grid_sheet(
        [
            ("CONCEPT ART (REF)", ref_full),
            ("STUDIO LIT (HAPPY)", read_png(tmp / "hero_warm.png")),
            ("NEUTRAL (DEFAULT)", read_png(tmp / "hero_neut.png")),
            ("MC 1.21.1 EXACT", read_png(tmp / "hero_mc.png")),
            ("MC TORCHLIGHT", read_png(tmp / "hero_mc_warm.png")),
        ],
        cols=5,
        title="EMBER V2 VS ARIA-TRIO.PNG (B)",
        subtitle="LEFT IS CONCEPT ART; RIGHT 4 ARE OFFLINE RENDERS (NOT LIVE IN-GAME; NO LANTERN BAKED)",
    ))

    # 4. Face & detail close-up sheet + Hair close-up sheet
    ref_head = _crop_ref(trio, 0.01, 0.30, 0.375, 0.615, 440)
    write_png(out_dir / "ember_face_closeup.png", make_grid_sheet(
        [
            ("CONCEPT ART (REF)", ref_head),
            ("STUDIO 3/4 (HAPPY)", read_png(tmp / "hero_face_happy.png")),
            ("FRONT (GENTLE SMILE)", read_png(tmp / "face_front.png")),
            ("MC EXACT 3/4", read_png(tmp / "face_3q_mc.png")),
            ("TORSO & POUCH", resize_bilinear(read_png(tmp / "torso_3q.png"), 440, 440)),
            ("LEGS & BOOTS", resize_bilinear(read_png(tmp / "boots_3q.png"), 440, 440)),
        ],
        cols=3,
        title="EMBER V2 - FACE & GARMENT CLOSE-UPS",
        subtitle="OFFLINE SOFTWARE RENDERS FROM EMBER_V2.BBMODEL (TOP-LEFT IS CONCEPT ART)",
    ))

    write_png(out_dir / "ember_hair_closeup.png", make_grid_sheet(
        [
            ("3/4 FRONT", read_png(tmp / "hair_3qf.png")),
            ("RIGHT SIDE", read_png(tmp / "hair_right.png")),
            ("3/4 REAR", read_png(tmp / "hair_3qb.png")),
            ("TOP CROWN", read_png(tmp / "hair_top.png")),
        ],
        cols=2,
        title="EMBER V2 - HAIR & GOGGLES CLOSE-UP",
        subtitle="OFFLINE NEUTRAL RENDER FROM EMBER_V2.BBMODEL - NOT LIVE IN-GAME",
    ))

    # 5. All 10 facial expressions sheet (+ blink_half check)
    expr_tiles = []
    for ename in EXPRESSION_NAMES:
        etris, _ = build_triangles(model, pose=poses["rest"]["bones"], expression=ename, cube_tints=tints)
        ep = tmp / f"expr_{ename}.png"
        run_render_batch(atlas, etris, [
            RenderJob(ep, 280, 280, MODE_NEUTRAL, orbit_eye((0, 25.8, -0.5), 22, 10, 2), (0, 25.8, -0.5), 24.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        ])
        expr_tiles.append((ename.replace("_", " ").upper(), read_png(ep)))
    write_png(out_dir / "ember_expressions_sheet.png", make_grid_sheet(
        expr_tiles,
        cols=5,
        title="EMBER V2 - 10 FACIAL EXPRESSIONS (SAME 512X512 ATLAS)",
        subtitle="UV-SHIFTED EYE/MOUTH PLANES + 3D EYEBROW BONES - ZERO FULL-TEXTURE SWAP",
    ))

    # 6. Modular toggle comparison (star clasp vs plain buckle, rear_pack off vs on)
    t_plain, _ = build_triangles(
        model, pose=poses["rest"]["bones"], expression="gentle_smile",
        visibility={"left_strap_star_clasp": False, "left_strap_plain_buckle": True},
    )
    t_pack, _ = build_triangles(
        model, pose=poses["rest"]["bones"], expression="gentle_smile",
        visibility={"rear_pack": True},
    )
    run_render_batch(atlas, t_plain, [
        RenderJob(tmp / "mod_plain.png", 360, 360, MODE_NEUTRAL, orbit_eye((0, 19.2, -0.4), 20, 16, 4), (0, 19.2, -0.4), 24.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
    ])
    run_render_batch(atlas, tris_rest, [
        RenderJob(tmp / "mod_star.png", 360, 360, MODE_NEUTRAL, orbit_eye((0, 19.2, -0.4), 20, 16, 4), (0, 19.2, -0.4), 24.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "mod_nopack.png", 360, 360, MODE_NEUTRAL, orbit_eye((0, 16.5, 0.2), 28, 160, 8), (0, 16.5, 0.2), 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
    ])
    run_render_batch(atlas, t_pack, [
        RenderJob(tmp / "mod_pack.png", 360, 360, MODE_NEUTRAL, orbit_eye((0, 16.5, 0.2), 28, 160, 8), (0, 16.5, 0.2), 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
    ])
    write_png(out_dir / "ember_modular_options.png", make_grid_sheet(
        [
            ("STAR CLASP (DEFAULT)", read_png(tmp / "mod_star.png")),
            ("PLAIN BUCKLE (ALT)", read_png(tmp / "mod_plain.png")),
            ("REAR PACK OFF (DEFAULT)", read_png(tmp / "mod_nopack.png")),
            ("REAR PACK ON (ALT)", read_png(tmp / "mod_pack.png")),
        ],
        cols=4,
        title="EMBER V2 - MODULAR ACCESSORY OPTIONS",
        subtitle="OFFLINE NEUTRAL RENDER - FOR OWNER REVIEW",
    ))

    # 7. Animation / pose preview sheet (all 14 states + wave)
    pose_keys = [
        "idle", "walk", "run", "jump", "swim",
        "sneak", "sit", "head_track", "look_player", "hold_item",
        "combat", "read_book", "blink", "wave", "hero_ref",
    ]
    pose_tiles = []
    for pk in pose_keys:
        ps = poses[pk]
        _, mats = build_triangles(model, pose=ps["bones"], visibility=ps.get("vis"), expression=ps["expr"])
        extra = []
        for pr in ps.get("props", ()):
            if pr == "sword_r":
                extra.extend(make_proxy_sword(anchor_matrix(model, mats, "right_grip")))
            elif pr == "lantern_l":
                extra.extend(make_proxy_lantern(anchor_matrix(model, mats, "left_grip")))
        ptris, _ = build_triangles(
            model, pose=ps["bones"], visibility=ps.get("vis"),
            expression=ps["expr"], extra_solid_boxes=extra,
        )
        pp = tmp / f"pose_{pk}.png"
        if pk == "swim":
            yaw, ptgt, dist, pitch = 60, (0, 18.0, -16.0), 126, 14
        elif pk == "head_track":
            yaw, ptgt, dist, pitch = -14, (0, 15.0, 0), 82, 8
        elif pk == "read_book":
            yaw, ptgt, dist, pitch = 28, (0, 15.0, 0), 82, 16
        elif pk in ("walk", "run", "sit", "sneak"):
            yaw, ptgt, dist, pitch = 52, (0, 15.0, 0), 82, 9
        else:
            yaw, ptgt, dist, pitch = 34, (0, 15.0, 0), 82, 9
        run_render_batch(atlas, ptris, [
            RenderJob(pp, 270, 390, MODE_NEUTRAL, orbit_eye(ptgt, dist, yaw, pitch), ptgt, 27.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0 if pk == "swim" else 1),
        ])
        pose_tiles.append((ps["label"], read_png(pp)))
    write_png(out_dir / "ember_poses_sheet.png", make_grid_sheet(
        pose_tiles,
        cols=5,
        title="EMBER V2 - ANIMATION & POSE PREVIEWS (15 POSES)",
        subtitle="OFFLINE RENDERS; SWORD/LANTERN ARE SOLID-COLOR GRIP PROXIES (NOT BAKED INTO MODEL)",
    ))

    # 8. 2, 6, and 12 block offline MC-FOV-70 equivalents (explicitly NOT live in-game screenshots!)
    # Scale model to actual blocks: (1/16) * 0.9375, player eye at y=1.62 blocks, vertical FOV 70 deg (1080p-equiv crop).
    bscale = 0.9375 / 16.0
    tris_blk, _ = build_triangles(model, pose=poses["idle"]["bones"], expression="gentle_smile", scale=bscale)
    dist_tiles = []
    for d_blk in (2.0, 6.0, 12.0):
        dp = tmp / f"dist_{int(d_blk)}.png"
        # Render at 480x540 with vertical FOV matching a 540px-tall (half-1080p) slice or full 70-deg 540p frame
        eye = orbit_eye((0.0, 1.62, 0.0), d_blk, 22, 0)
        eye = (eye[0], 1.62, eye[2])
        dtgt = (0.0, 0.95, 0.0)
        run_render_batch(atlas, tris_blk, [
            RenderJob(dp, 380, 540, MODE_MC_EXACT, eye, dtgt, 70.0, proj=1, ssaa=1, bg_top=MC_SKY_T, bg_bot=MC_SKY_B),
        ])
        img = read_png(dp)
        dist_tiles.append((f"{int(d_blk)} BLOCKS (540P 1:1)", img))
        if d_blk >= 6.0:
            # Also save a 3x/4x nearest-neighbor zoomed crop of the center so readability is easy to inspect
            z = 3 if d_blk == 6.0 else 4
            cw, ch = 380 // z, 540 // z
            cx0, cy0 = (380 - cw) // 2, (540 - ch) // 2
            dist_tiles.append((f"{int(d_blk)}B ({z}X ZOOM)", resize_nearest(img[cy0:cy0 + ch, cx0:cx0 + cw], 380, 540)))
    write_png(out_dir / "ember_distance_2_6_12.png", make_grid_sheet(
        dist_tiles,
        cols=5,
        title="EMBER V2 - 2 / 6 / 12 BLOCK OFFLINE EQUIVALENTS (FOV 70, MC EXACT)",
        subtitle="OFFLINE SOFTWARE RENDER (NO SSAA, NEAREST-NEIGHBOR) - NOT LIVE IN-GAME SCREENSHOTS",
    ))

    shutil.rmtree(tmp, ignore_errors=True)
