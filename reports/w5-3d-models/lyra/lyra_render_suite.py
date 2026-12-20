"""Renders all required offline visual deliverables for Lyra v2 from the actual .bbmodel."""
from __future__ import annotations

from pathlib import Path
import shutil
import numpy as np

from lyra_geometry import EXPRESSION_NAMES, MAT_TINTS
from lyra_poses import get_poses
from png_io import make_grid_sheet, read_png, resize_bilinear, resize_nearest, write_png
from scene_render import (
    MODE_CLAY,
    MODE_HERO_REF,
    MODE_MC_EXACT,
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

    # 1. Orthographic & 3/4 turnaround (generous margin for 34u hat peak, ~14.4u brim, and boot soles)
    tgt = (0.0, 17.0, 0.0)
    ortho_h = 39.0
    tris_rest, _ = build_triangles(model, pose=poses["rest"]["bones"], expression="gentle_smile", cube_tints=tints)
    run_render_batch(atlas, tris_rest, [
        RenderJob(out_dir / "lyra_ortho_front.png", 440, 720, MODE_NEUTRAL, orbit_eye(tgt, 65, 0, 0), tgt, ortho_h, proj=0, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(out_dir / "lyra_ortho_right.png", 440, 720, MODE_NEUTRAL, orbit_eye(tgt, 65, 90, 0), tgt, ortho_h, proj=0, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(out_dir / "lyra_ortho_rear.png", 440, 720, MODE_NEUTRAL, orbit_eye(tgt, 65, 180, 0), tgt, ortho_h, proj=0, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(out_dir / "lyra_ortho_left.png", 440, 720, MODE_NEUTRAL, orbit_eye(tgt, 65, -90, 0), tgt, ortho_h, proj=0, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(out_dir / "lyra_3q_front.png", 440, 720, MODE_NEUTRAL, orbit_eye(tgt, 86, 28, 7), tgt, 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B),
        RenderJob(out_dir / "lyra_3q_rear.png", 440, 720, MODE_NEUTRAL, orbit_eye(tgt, 86, 150, 9), tgt, 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B),
        RenderJob(tmp / "mc_3q_front.png", 440, 720, MODE_MC_EXACT, orbit_eye(tgt, 86, 28, 7), tgt, 26.0, proj=1, ssaa=ssaa, bg_top=MC_SKY_T, bg_bot=MC_SKY_B),
        RenderJob(tmp / "sil_front.png", 440, 720, MODE_SILHOUETTE, orbit_eye(tgt, 65, 0, 0), tgt, ortho_h, proj=0, ssaa=ssaa, bg_top=(0.96, 0.96, 0.95), bg_bot=(0.96, 0.96, 0.95), ground_shadow=0),
        # Face & garment close-ups
        RenderJob(tmp / "face_front.png", 440, 440, MODE_NEUTRAL, orbit_eye((0.0, 27.6, -0.3), 35.0, 0, 2), (0.0, 27.6, -0.3), 26.5, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "face_3q_mc.png", 440, 440, MODE_MC_EXACT, orbit_eye((0.1, 27.6, -0.2), 35.0, 24, 5), (0.1, 27.6, -0.2), 26.5, proj=1, ssaa=ssaa, bg_top=MC_SKY_T, bg_bot=MC_SKY_B, ground_shadow=0),
        RenderJob(tmp / "boots_3q.png", 440, 440, MODE_NEUTRAL, orbit_eye((0.2, 5.6, -0.2), 34.5, 28, 9), (0.2, 5.6, -0.2), 26.5, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B),
        # Hat-ON hair & hat close-ups
        RenderJob(tmp / "hair_on_3qf.png", 400, 400, MODE_NEUTRAL, orbit_eye((0.2, 27.6, 0.2), 38.0, 28, 10), (0.2, 27.6, 0.2), 27.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "hair_on_3qb.png", 400, 400, MODE_NEUTRAL, orbit_eye((0.2, 27.6, 0.2), 38.0, 152, 12), (0.2, 27.6, 0.2), 27.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "hair_on_top.png", 400, 400, MODE_NEUTRAL, orbit_eye((0.2, 27.8, 0.2), 38.0, 18, 52), (0.2, 27.8, 0.2), 27.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
    ])

    write_png(out_dir / "lyra_turnaround_sheet.png", make_grid_sheet(
        [
            ("FRONT ORTHO", read_png(out_dir / "lyra_ortho_front.png")),
            ("RIGHT ORTHO", read_png(out_dir / "lyra_ortho_right.png")),
            ("REAR ORTHO", read_png(out_dir / "lyra_ortho_rear.png")),
            ("LEFT ORTHO", read_png(out_dir / "lyra_ortho_left.png")),
            ("3/4 FRONT (NEUTRAL)", read_png(out_dir / "lyra_3q_front.png")),
            ("3/4 REAR (NEUTRAL)", read_png(out_dir / "lyra_3q_rear.png")),
            ("3/4 FRONT (MC EXACT)", read_png(tmp / "mc_3q_front.png")),
            ("FRONT SILHOUETTE", read_png(tmp / "sil_front.png")),
        ],
        cols=4,
        title="LYRA V2 - TURNAROUND (512X512 ATLAS)",
        subtitle="OFFLINE SOFTWARE RENDER FROM LYRA_V2.BBMODEL - NOT LIVE IN-GAME",
    ))

    # 2. Untextured clay render
    tris_clay, _ = build_triangles(model, pose=poses["rest"]["bones"], cube_tints=tints, include_overlays=False)
    run_render_batch(atlas, tris_clay, [
        RenderJob(tmp / "clay_f.png", 380, 640, MODE_CLAY, orbit_eye(tgt, 86, 26, 7), tgt, 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B),
        RenderJob(tmp / "clay_r.png", 380, 640, MODE_CLAY, orbit_eye(tgt, 65, 90, 0), tgt, ortho_h, proj=0, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "clay_b.png", 380, 640, MODE_CLAY, orbit_eye(tgt, 86, 152, 9), tgt, 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B),
    ])
    write_png(out_dir / "lyra_untextured_clay.png", make_grid_sheet(
        [
            ("3/4 FRONT CLAY", read_png(tmp / "clay_f.png")),
            ("RIGHT ORTHO CLAY", read_png(tmp / "clay_r.png")),
            ("3/4 REAR CLAY", read_png(tmp / "clay_b.png")),
        ],
        cols=3,
        title="LYRA V2 - UNTEXTURED GEOMETRY",
        subtitle="OFFLINE CLAY RENDER FROM LYRA_V2.BBMODEL - NOT LIVE IN-GAME",
    ))

    # 3. Side-by-side comparison vs Aria-Trio.png C (hero_ref, NO floating cube baked!)
    tris_hero, _ = build_triangles(model, pose=poses["hero_ref"]["bones"], expression="gentle_smile", cube_tints=tints)
    htgt = (0.25, 16.9, 0.0)
    run_render_batch(atlas, tris_hero, [
        RenderJob(tmp / "hero_warm.png", 420, 720, MODE_HERO_REF, orbit_eye(htgt, 81, 24, 5), htgt, 25.8, proj=1, ssaa=ssaa, bg_top=PARCH_T, bg_bot=PARCH_B),
        RenderJob(tmp / "hero_neut.png", 420, 720, MODE_NEUTRAL, orbit_eye(htgt, 81, 24, 5), htgt, 25.8, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B),
        RenderJob(tmp / "hero_mc.png", 420, 720, MODE_MC_EXACT, orbit_eye(htgt, 81, 24, 5), htgt, 25.8, proj=1, ssaa=ssaa, bg_top=MC_SKY_T, bg_bot=MC_SKY_B),
        RenderJob(tmp / "hero_mc_warm.png", 420, 720, MODE_MC_WARM, orbit_eye(htgt, 81, 24, 5), htgt, 25.8, proj=1, ssaa=ssaa, bg_top=MC_WARM_T, bg_bot=MC_WARM_B),
        RenderJob(tmp / "hero_face.png", 440, 440, MODE_HERO_REF, orbit_eye((0.1, 27.6, -0.2), 35.0, 24, 5), (0.1, 27.6, -0.2), 26.5, proj=1, ssaa=ssaa, bg_top=PARCH_T, bg_bot=PARCH_B, ground_shadow=0),
        RenderJob(tmp / "hero_torso.png", 440, 440, MODE_NEUTRAL, orbit_eye((0.6, 15.6, -0.2), 35.0, 26, 6), (0.6, 15.6, -0.2), 26.5, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
    ])
    ref_full = _crop_ref(trio, 0.0, 0.916, 0.654, 0.996, 720)
    write_png(out_dir / "lyra_vs_reference.png", make_grid_sheet(
        [
            ("CONCEPT ART (REF)", ref_full),
            ("STUDIO LIT (DEFAULT)", read_png(tmp / "hero_warm.png")),
            ("NEUTRAL (DEFAULT)", read_png(tmp / "hero_neut.png")),
            ("MC 1.21.1 EXACT", read_png(tmp / "hero_mc.png")),
            ("MC TORCHLIGHT", read_png(tmp / "hero_mc_warm.png")),
        ],
        cols=5,
        title="LYRA V2 VS ARIA-TRIO.PNG (C)",
        subtitle="LEFT IS CONCEPT ART; RIGHT 4 ARE OFFLINE RENDERS (NOT LIVE IN-GAME; NO FLOATING CUBE BAKED)",
    ))

    # 4. Face & garment close-ups + Hair & hat close-ups (HAT ON + HAT OFF crown views!)
    ref_head = _crop_ref(trio, 0.0, 0.34, 0.665, 0.955, 440)
    write_png(out_dir / "lyra_face_closeup.png", make_grid_sheet(
        [
            ("CONCEPT ART (REF)", ref_head),
            ("STUDIO 3/4 (HERO)", read_png(tmp / "hero_face.png")),
            ("FRONT (GENTLE SMILE)", read_png(tmp / "face_front.png")),
            ("MC EXACT 3/4", read_png(tmp / "face_3q_mc.png")),
            ("CLOAK, TORSO & BOOK", read_png(tmp / "hero_torso.png")),
            ("LEGS, HEM & BOOTS", read_png(tmp / "boots_3q.png")),
        ],
        cols=3,
        title="LYRA V2 - FACE & GARMENT CLOSE-UPS",
        subtitle="OFFLINE SOFTWARE RENDERS FROM LYRA_V2.BBMODEL (TOP-LEFT IS CONCEPT ART) - NOT LIVE IN-GAME",
    ))

    tris_nohat, _ = build_triangles(
        model, pose=poses["rest"]["bones"], expression="gentle_smile",
        visibility={"scholar_hat": False}, cube_tints=tints,
    )
    run_render_batch(atlas, tris_nohat, [
        RenderJob(tmp / "hair_off_3qf.png", 400, 400, MODE_NEUTRAL, orbit_eye((0.0, 26.8, 0.2), 32.0, 28, 12), (0.0, 26.8, 0.2), 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "hair_off_3qb.png", 400, 400, MODE_NEUTRAL, orbit_eye((0.0, 26.8, 0.2), 32.0, 152, 14), (0.0, 26.8, 0.2), 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "hair_off_top.png", 400, 400, MODE_NEUTRAL, orbit_eye((0.0, 27.0, 0.2), 32.0, 18, 54), (0.0, 27.0, 0.2), 26.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "mod_hat_off.png", 360, 440, MODE_NEUTRAL, orbit_eye((0.0, 26.6, 0.0), 42.0, 24, 8), (0.0, 26.6, 0.0), 27.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
    ])
    write_png(out_dir / "lyra_hair_closeup.png", make_grid_sheet(
        [
            ("HAT ON - 3/4 FRONT", read_png(tmp / "hair_on_3qf.png")),
            ("HAT ON - 3/4 REAR", read_png(tmp / "hair_on_3qb.png")),
            ("HAT ON - TOP (0 POKE)", read_png(tmp / "hair_on_top.png")),
            ("HAT OFF - 3/4 FRONT", read_png(tmp / "hair_off_3qf.png")),
            ("HAT OFF - 3/4 REAR", read_png(tmp / "hair_off_3qb.png")),
            ("HAT OFF - TOP CROWN", read_png(tmp / "hair_off_top.png")),
        ],
        cols=3,
        title="LYRA V2 - HAIR & SCHOLAR HAT CLOSE-UP (ON / OFF)",
        subtitle="OFFLINE NEUTRAL RENDER FROM LYRA_V2.BBMODEL - NOT LIVE IN-GAME",
    ))

    # 5. All 10 facial expressions sheet
    expr_tiles = []
    for ename in EXPRESSION_NAMES:
        etris, _ = build_triangles(model, pose=poses["rest"]["bones"], expression=ename, cube_tints=tints)
        ep = tmp / f"expr_{ename}.png"
        run_render_batch(atlas, etris, [
            RenderJob(ep, 280, 280, MODE_NEUTRAL, orbit_eye((0, 26.6, -0.5), 22.5, 10, 2), (0, 26.6, -0.5), 24.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        ])
        expr_tiles.append((ename.replace("_", " ").upper(), read_png(ep)))
    write_png(out_dir / "lyra_expressions_sheet.png", make_grid_sheet(
        expr_tiles,
        cols=5,
        title="LYRA V2 - 10 FACIAL EXPRESSIONS (SAME 512X512 ATLAS)",
        subtitle="OFFLINE RENDER - UV-SHIFTED EYE/MOUTH PLANES + 3D BROW BONES - NOT LIVE IN-GAME",
    ))

    # 6. Modular options: HAT ON vs HAT OFF, and STAR CLASPS vs PLAIN CLASPS (both hat & throat!)
    tris_plain, _ = build_triangles(
        model, pose=poses["rest"]["bones"], expression="gentle_smile",
        visibility={
            "hat_star_clasp": False, "hat_plain_buckle": True,
            "throat_star_clasp": False, "throat_plain_clasp": True,
        },
        cube_tints=tints,
    )
    run_render_batch(atlas, tris_rest, [
        RenderJob(tmp / "mod_hat_on.png", 360, 440, MODE_NEUTRAL, orbit_eye((0.0, 26.6, 0.0), 42.0, 24, 8), (0.0, 26.6, 0.0), 27.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
        RenderJob(tmp / "mod_stars.png", 360, 440, MODE_NEUTRAL, orbit_eye((0.4, 25.8, -0.4), 30.0, 22, 6), (0.4, 25.8, -0.4), 25.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
    ])
    run_render_batch(atlas, tris_plain, [
        RenderJob(tmp / "mod_plain.png", 360, 440, MODE_NEUTRAL, orbit_eye((0.4, 25.8, -0.4), 30.0, 22, 6), (0.4, 25.8, -0.4), 25.0, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
    ])
    write_png(out_dir / "lyra_modular_options.png", make_grid_sheet(
        [
            ("HAT ON (DEFAULT)", read_png(tmp / "mod_hat_on.png")),
            ("HAT OFF (ALT)", read_png(tmp / "mod_hat_off.png")),
            ("STAR CLASPS (DEFAULT)", read_png(tmp / "mod_stars.png")),
            ("PLAIN CLASPS (ALT)", read_png(tmp / "mod_plain.png")),
        ],
        cols=4,
        title="LYRA V2 - MODULAR ACCESSORY OPTIONS",
        subtitle="OFFLINE NEUTRAL RENDER (HAT + HAT/THROAT CLASPS) - NOT LIVE IN-GAME",
    ))

    # 7. Animation / pose preview sheet (15 poses)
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
            yaw, ptgt, dist, pitch = 60, (0, 18.0, -17.0), 138, 14
        elif pk == "jump":
            yaw, ptgt, dist, pitch = 34, (0, 18.2, 0), 94, 8
        elif pk == "head_track":
            yaw, ptgt, dist, pitch = -14, (0, 16.8, 0), 92, 8
        elif pk == "read_book":
            yaw, ptgt, dist, pitch = 24, (0, 16.6, 0), 92, 11
        elif pk == "hero_ref":
            yaw, ptgt, dist, pitch = 24, (0, 16.8, 0), 92, 6
        elif pk in ("run", "sneak"):
            yaw, ptgt, dist, pitch = 52, (0, 16.2, 2.2), 100, 9
        elif pk == "combat":
            yaw, ptgt, dist, pitch = 32, (0.5, 16.4, 1.0), 100, 8
        elif pk in ("walk", "sit"):
            yaw, ptgt, dist, pitch = 52, (0, 16.2, 1.0), 96, 9
        else:
            yaw, ptgt, dist, pitch = 32, (0, 16.8, 0), 92, 8
        run_render_batch(atlas, ptris, [
            RenderJob(pp, 280, 400, MODE_NEUTRAL, orbit_eye(ptgt, dist, yaw, pitch), ptgt, 27.5, proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0 if pk == "swim" else 1),
        ])
        pose_tiles.append((ps["label"], read_png(pp)))
    write_png(out_dir / "lyra_poses_sheet.png", make_grid_sheet(
        pose_tiles,
        cols=5,
        title="LYRA V2 - ANIMATION & POSE PREVIEWS (15 POSES)",
        subtitle="OFFLINE RENDERS; SWORD/LANTERN ARE GRIP PROXIES (NOT BAKED) - NOT LIVE IN-GAME",
    ))

    # 8. 2, 6, and 12 block offline MC-FOV-70 equivalents (dtgt=1.02 keeps ~2.0b hat tip & soles uncropped!)
    bscale = 0.9375 / 16.0
    tris_blk, _ = build_triangles(model, pose=poses["idle"]["bones"], expression="gentle_smile", scale=bscale)
    dist_tiles = []
    for d_blk in (2.0, 6.0, 12.0):
        dp = tmp / f"dist_{int(d_blk)}.png"
        eye = orbit_eye((0.0, 1.62, 0.0), d_blk, 22, 0)
        eye = (eye[0], 1.62, eye[2])
        dtgt = (0.0, 1.02, 0.0)
        run_render_batch(atlas, tris_blk, [
            RenderJob(dp, 380, 540, MODE_MC_EXACT, eye, dtgt, 70.0, proj=1, ssaa=1, bg_top=MC_SKY_T, bg_bot=MC_SKY_B),
        ])
        img = read_png(dp)
        dist_tiles.append((f"{int(d_blk)} BLOCKS (540P 1:1)", img))
        if d_blk >= 6.0:
            z = 3 if d_blk == 6.0 else 4
            cw, ch = 380 // z, 540 // z
            cx0, cy0 = (380 - cw) // 2, (540 - ch) // 2
            dist_tiles.append((f"{int(d_blk)}B ({z}X ZOOM)", resize_nearest(img[cy0:cy0 + ch, cx0:cx0 + cw], 380, 540)))
    write_png(out_dir / "lyra_distance_2_6_12.png", make_grid_sheet(
        dist_tiles,
        cols=5,
        title="LYRA V2 - 2 / 6 / 12 BLOCK OFFLINE EQUIVALENTS (FOV 70, MC EXACT)",
        subtitle="OFFLINE SOFTWARE RENDER (NO SSAA, NEAREST-NEIGHBOR) - NOT LIVE IN-GAME SCREENSHOTS",
    ))

    shutil.rmtree(tmp, ignore_errors=True)
