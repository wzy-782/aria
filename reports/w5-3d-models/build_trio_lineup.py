"""Renders the Wave 5 side-by-side 3-character lineup (Aria, Ember, Lyra) and vs Aria-Trio.png.

Each character is rendered individually from its actual .bbmodel at an identical camera height,
distance, and FOV/ortho-height (so each gets a full 1024x1024 shadow map and its own centered
ground contact shadow), then stitched horizontally across a matching vertical background gradient.
All 3D renders are offline software renders, NOT live Minecraft screenshots.
"""
from __future__ import annotations

import argparse
from pathlib import Path
import shutil
import sys
import numpy as np

ROOT = Path(__file__).resolve().parent
REPO = ROOT.parent.parent
TOOLS = ROOT / "tools"
sys.path.insert(0, str(TOOLS))
for cid in ("aria", "ember", "lyra"):
    sys.path.insert(0, str(ROOT / cid))

from png_io import make_grid_sheet, read_png, resize_bilinear, write_png
from scene_render import (
    MODE_CLAY,
    MODE_HERO_REF,
    MODE_MC_EXACT,
    MODE_NEUTRAL,
    MODE_SILHOUETTE,
    RenderJob,
    build_triangles,
    load_bbmodel_and_meta,
    orbit_eye,
    run_render_batch,
)

PARCH_T, PARCH_B = (0.975, 0.91, 0.82), (0.95, 0.87, 0.77)
NEUT_T, NEUT_B = (0.93, 0.93, 0.92), (0.85, 0.85, 0.84)
MC_SKY_T, MC_SKY_B = (0.58, 0.74, 0.94), (0.76, 0.84, 0.74)
SIL_BG = (0.96, 0.96, 0.95)


def _load_poses(cid: str) -> dict[str, dict]:
    mod = __import__(f"{cid}_poses")
    return mod.get_poses()


def _stitch(paths: list[Path]) -> np.ndarray:
    return np.concatenate([read_png(p) for p in paths], axis=1)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--ssaa", type=int, default=3)
    args = ap.parse_args()
    ssaa = args.ssaa

    out_dir = ROOT / "renders"
    tmp = out_dir / "_tmp_trio"
    tmp.mkdir(parents=True, exist_ok=True)

    # Identical camera framing across all 3 so relative heights (0.9375F uniform scale) are exact.
    # Lyra's bent-tip hat reaches ~34.2 u, so target Y=16.8 with ortho_h=37.6 / fov=26.8 leaves clean margin.
    tile_w, tile_h = 480, 878
    target = (0.0, 16.8, 0.0)
    dist = 82.0
    hero_fov = 26.2
    ortho_h = 37.6

    specs = [
        ("aria", 24.0, "gentle_smile"),
        ("ember", 22.0, "happy"),
        ("lyra", 26.0, "gentle_smile"),
    ]

    try:
        for cid, hero_yaw, hero_expr in specs:
            cdir = ROOT / cid
            model = load_bbmodel_and_meta(cdir / "model" / f"{cid}_v2.bbmodel", cdir / "model" / f"{cid}_v2.json")
            atlas = read_png(cdir / "textures" / f"{cid}_v2.png")
            poses = _load_poses(cid)

            tris_hero, _ = build_triangles(model, pose=poses["hero_ref"]["bones"], expression=hero_expr)
            tris_hero_mc, _ = build_triangles(model, pose=poses["hero_ref"]["bones"], expression="gentle_smile")
            tris_rest, _ = build_triangles(model, pose=poses["rest"]["bones"], expression="gentle_smile")
            tris_clay, _ = build_triangles(model, pose=poses["rest"]["bones"], include_overlays=False)

            run_render_batch(atlas, tris_hero, [
                RenderJob(tmp / f"{cid}_hero.png", tile_w, tile_h, MODE_HERO_REF,
                          orbit_eye(target, dist, hero_yaw, 5.5), target, hero_fov,
                          proj=1, ssaa=ssaa, bg_top=PARCH_T, bg_bot=PARCH_B),
            ])
            run_render_batch(atlas, tris_hero_mc, [
                RenderJob(tmp / f"{cid}_mc.png", tile_w, tile_h, MODE_MC_EXACT,
                          orbit_eye(target, dist, hero_yaw, 5.5), target, hero_fov,
                          proj=1, ssaa=ssaa, bg_top=MC_SKY_T, bg_bot=MC_SKY_B),
            ])
            run_render_batch(atlas, tris_rest, [
                RenderJob(tmp / f"{cid}_front.png", 440, 720, MODE_NEUTRAL,
                          orbit_eye(target, 80.0, 0.0, 0.0), target, ortho_h,
                          proj=0, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
                RenderJob(tmp / f"{cid}_rear.png", 440, 720, MODE_NEUTRAL,
                          orbit_eye(target, 80.0, 180.0, 0.0), target, ortho_h,
                          proj=0, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B, ground_shadow=0),
                RenderJob(tmp / f"{cid}_sil.png", 440, 720, MODE_SILHOUETTE,
                          orbit_eye(target, 80.0, 0.0, 0.0), target, ortho_h,
                          proj=0, ssaa=ssaa, bg_top=SIL_BG, bg_bot=SIL_BG, ground_shadow=0),
            ])
            run_render_batch(atlas, tris_clay, [
                RenderJob(tmp / f"{cid}_clay.png", 440, 720, MODE_CLAY,
                          orbit_eye(target, dist, 24.0, 6.0), target, hero_fov,
                          proj=1, ssaa=ssaa, bg_top=NEUT_T, bg_bot=NEUT_B),
            ])

        ids = ["aria", "ember", "lyra"]
        hero_row = _stitch([tmp / f"{c}_hero.png" for c in ids])
        mc_row = _stitch([tmp / f"{c}_mc.png" for c in ids])
        front_row = _stitch([tmp / f"{c}_front.png" for c in ids])
        rear_row = _stitch([tmp / f"{c}_rear.png" for c in ids])
        sil_row = _stitch([tmp / f"{c}_sil.png" for c in ids])
        clay_row = _stitch([tmp / f"{c}_clay.png" for c in ids])

        trio_ref = read_png(REPO / "narrative/art/Aria-Trio.png")
        rh, rw = trio_ref.shape[:2]
        ref_crop = trio_ref[0:int(rh * 0.915), :]
        target_w = hero_row.shape[1]
        ref_scaled = resize_bilinear(ref_crop, target_w, int(round(ref_crop.shape[0] * target_w / ref_crop.shape[1])))

        write_png(out_dir / "trio_vs_reference.png", make_grid_sheet(
            [
                ("CONCEPT ART - NARRATIVE/ART/ARIA-TRIO.PNG (A: ARIA, B: EMBER, C: LYRA)", ref_scaled),
                ("V2 3D MODELS - STUDIO LIT HERO POSES (NO HELD PROPS BAKED)", hero_row),
                ("V2 3D MODELS - MC 1.21.1 EXACT LIGHTING (DEFAULT GENTLE_SMILE)", mc_row),
            ],
            cols=1,
            title="ARIA TRIO V2 - SIDE-BY-SIDE LINEUP VS CONCEPT ART",
            subtitle="TOP IS CONCEPT ART; LOWER 2 ROWS ARE OFFLINE RENDERS FROM ACTUAL .BBMODEL ASSETS (NOT LIVE IN-GAME)",
        ))

        write_png(out_dir / "trio_lineup_ortho.png", make_grid_sheet(
            [
                ("FRONT ORTHOGRAPHIC (EXACT SHARED SCALE, 0.9375F)", front_row),
                ("REAR ORTHOGRAPHIC (EXACT SHARED SCALE, 0.9375F)", rear_row),
                ("UNTEXTURED CLAY (3/4 FRONT)", clay_row),
                ("FRONT SILHOUETTE", sil_row),
            ],
            cols=2,
            title="ARIA TRIO V2 - SHARED-SCALE ORTHO, CLAY & SILHOUETTE LINEUP",
            subtitle="OFFLINE SOFTWARE RENDERS FROM ARIA_V2 / EMBER_V2 / LYRA_V2 .BBMODEL - NOT LIVE IN-GAME",
        ))
        print("Saved trio_vs_reference.png and trio_lineup_ortho.png")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    main()
