"""Builds Ember v2 (.bbmodel, runtime JSON, 512x512 atlas), validates, and renders inspection sheets."""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import shutil
import sys
import numpy as np

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
TOOLS = ROOT / "tools"
REPO = ROOT.parent.parent
sys.path.insert(0, str(TOOLS))
sys.path.insert(0, str(HERE))

from ember_geometry import EXPRESSION_NAMES, MAT_TINTS, build_ember_model, finalize_expressions
from ember_poses import CLIP_PAIRS, get_poses
from png_io import make_grid_sheet, read_png, resize_bilinear, write_png
from scene_render import (
    MODE_CLAY,
    MODE_CLAY_TINT,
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
from validate_model import validate

OUT_MODEL = HERE / "model" / "ember_v2.bbmodel"
OUT_RT = HERE / "model" / "ember_v2.json"
OUT_TEX = HERE / "textures" / "ember_v2.png"
OUT_RENDERS = HERE / "renders"
OUT_STATS = HERE / "validation_report.json"

MOD_RT = REPO / "mod/src/main/resources/assets/aria/entity_models/ember_v2.json"
MOD_TEX = REPO / "mod/src/main/resources/assets/aria/textures/entity/ember_v2.png"
REF_TRIO = REPO / "narrative/art/Aria-Trio.png"


def _paint_flat_placeholder(mb) -> np.ndarray:
    atlas = np.zeros((mb.tex_size, mb.tex_size, 4), dtype=np.uint8)
    for c in mb.cubes:
        for fn, (u0, v0, u1, v1) in c.uvs.items():
            if c.cutout:
                continue
            mat = c.face_mats.get(fn, c.mat)
            rgb = MAT_TINTS.get(mat, (0.75, 0.75, 0.75))
            col = [int(max(0, min(255, round(v * (1.0 + c.shade_bias * 0.4) * 255)))) for v in rgb] + [255]
            atlas[v0:v1, u0:u1] = col
    return atlas


def _crop_ref_ember(target_h: int) -> np.ndarray:
    trio = read_png(REF_TRIO)
    h, w = trio.shape[:2]
    # Tight crop around Ember (B) excluding the "B" letter below y=940
    crop = trio[0:int(h * 0.925), int(w * 0.355):int(w * 0.655)]
    ch, cw = crop.shape[:2]
    tw = int(round(cw * target_h / ch))
    return resize_bilinear(crop, tw, target_h)


def _render_clay_stage(mb, tag: str, stage_filter: str | None, ref_crop_h: int = 640) -> None:
    tmp_dir = OUT_RENDERS / "_tmp"
    tmp_dir.mkdir(parents=True, exist_ok=True)
    tmp_bb = tmp_dir / f"{tag}.bbmodel"
    tmp_rt = tmp_dir / f"{tag}.json"
    tmp_tex = tmp_dir / f"{tag}.png"

    mb.pack_uvs(pad=1, active_only_stage=stage_filter)
    atlas = _paint_flat_placeholder(mb)
    write_png(tmp_tex, atlas)
    mb.export_bbmodel(tmp_bb, tmp_tex, f"./{tag}.png", stage_filter=stage_filter)
    mb.export_runtime_json(tmp_rt, stage_filter=stage_filter)

    model = load_bbmodel_and_meta(tmp_bb, tmp_rt)
    tints = {c.name: MAT_TINTS.get(c.mat, (0.78, 0.76, 0.73)) for c in mb.cubes}
    poses = get_poses()

    tgt = (0.0, 15.6, 0.0)
    tris_rest, _ = build_triangles(model, pose=poses["rest"]["bones"], cube_tints=tints, include_overlays=False)
    bg_t, bg_b = (0.93, 0.92, 0.90), (0.85, 0.84, 0.82)
    jobs = [
        RenderJob(tmp_dir / f"{tag}_front.png", 340, ref_crop_h, MODE_CLAY, orbit_eye(tgt, 60, 0, 0), tgt, 35.0, proj=0, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_right.png", 340, ref_crop_h, MODE_CLAY, orbit_eye(tgt, 60, 90, 0), tgt, 35.0, proj=0, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_back.png", 340, ref_crop_h, MODE_CLAY, orbit_eye(tgt, 60, 180, 0), tgt, 35.0, proj=0, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_left.png", 340, ref_crop_h, MODE_CLAY, orbit_eye(tgt, 60, -90, 0), tgt, 35.0, proj=0, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_sil.png", 340, ref_crop_h, MODE_SILHOUETTE, orbit_eye(tgt, 60, 0, 0), tgt, 35.0, proj=0, bg_top=(0.96, 0.95, 0.93), bg_bot=(0.96, 0.95, 0.93), ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_hair_f.png", 420, 420, MODE_CLAY_TINT, orbit_eye((0, 26.8, 0.0), 28, 28, 12), (0, 26.8, 0.0), 26.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_hair_b.png", 420, 420, MODE_CLAY_TINT, orbit_eye((0, 26.8, 0.2), 28, 152, 12), (0, 26.8, 0.2), 26.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_hair_s.png", 420, 420, MODE_CLAY_TINT, orbit_eye((0, 26.8, 0.2), 28, 90, 8), (0, 26.8, 0.2), 26.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_hair_t.png", 420, 420, MODE_CLAY_TINT, orbit_eye((0, 27.0, 0.2), 28, 18, 52), (0, 27.0, 0.2), 26.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
    ]
    run_render_batch(atlas, tris_rest, jobs)

    tris_hero, _ = build_triangles(model, pose=poses["hero_ref"]["bones"], cube_tints=tints, include_overlays=False)
    run_render_batch(atlas, tris_hero, [
        RenderJob(tmp_dir / f"{tag}_hero_clay.png", 340, ref_crop_h, MODE_CLAY, orbit_eye((0, 15.6, 0), 78, 22, 6), (0, 15.6, 0), 25.0, proj=1, bg_top=bg_t, bg_bot=bg_b),
        RenderJob(tmp_dir / f"{tag}_hero_tint.png", 340, ref_crop_h, MODE_CLAY_TINT, orbit_eye((0, 15.6, 0), 78, 22, 6), (0, 15.6, 0), 25.0, proj=1, bg_top=(0.97, 0.90, 0.80), bg_bot=(0.95, 0.87, 0.76)),
    ])

    n_cubes = sum(len(b["cubes"]) for b in model["bones"].values())
    ref_img = _crop_ref_ember(ref_crop_h)
    sheet = make_grid_sheet(
        [
            ("REF (ARIA-TRIO B)", ref_img),
            ("HERO TINTED", read_png(tmp_dir / f"{tag}_hero_tint.png")),
            ("HERO CLAY", read_png(tmp_dir / f"{tag}_hero_clay.png")),
            ("FRONT ORTHO", read_png(tmp_dir / f"{tag}_front.png")),
            ("RIGHT ORTHO", read_png(tmp_dir / f"{tag}_right.png")),
            ("BACK ORTHO", read_png(tmp_dir / f"{tag}_back.png")),
            ("LEFT ORTHO", read_png(tmp_dir / f"{tag}_left.png")),
            ("SILHOUETTE", read_png(tmp_dir / f"{tag}_sil.png")),
        ],
        cols=4,
        title=f"EMBER V2 - {tag.upper()} ({n_cubes} ELEMENTS, UNTEXTURED)",
        subtitle="OFFLINE SOFTWARE RENDER FROM .BBMODEL - NOT LIVE IN-GAME",
    )
    write_png(OUT_RENDERS / f"ember_{tag}_sheet.png", sheet)

    if stage_filter is None:
        hsheet = make_grid_sheet(
            [
                ("HAIR 3/4 FRONT", read_png(tmp_dir / f"{tag}_hair_f.png")),
                ("HAIR RIGHT", read_png(tmp_dir / f"{tag}_hair_s.png")),
                ("HAIR 3/4 BACK", read_png(tmp_dir / f"{tag}_hair_b.png")),
                ("HAIR TOP", read_png(tmp_dir / f"{tag}_hair_t.png")),
            ],
            cols=2,
            title=f"EMBER V2 - {tag.upper()} HAIR & GOGGLES CLOSE-UP",
            subtitle="OFFLINE TINTED-CLAY RENDER FROM .BBMODEL",
        )
        write_png(OUT_RENDERS / f"ember_{tag}_hair.png", hsheet)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--stage", choices=("clay", "full"), default="clay")
    ap.add_argument("--sync-mod", action="store_true")
    ap.add_argument("--ssaa", type=int, default=2)
    args = ap.parse_args()

    if args.stage == "clay":
        mb_b = build_ember_model(include_expressions=False)
        _render_clay_stage(mb_b, "stage2_blockout", stage_filter="blockout", ref_crop_h=560)
        mb_d = build_ember_model(include_expressions=True)
        _render_clay_stage(mb_d, "stage3_detail", stage_filter=None, ref_crop_h=600)
        # Validate Stage 3 geometry
        finalize_expressions(mb_d)
        tmp_dir = OUT_RENDERS / "_tmp"
        mb_d.export_runtime_json(tmp_dir / "stage3_detail.json")
        rep = validate(
            tmp_dir / "stage3_detail.bbmodel",
            tmp_dir / "stage3_detail.json",
            tmp_dir / "stage3_detail.png",
            poses=get_poses(),
            clip_pairs=CLIP_PAIRS,
        )
        print("PACK:", json.dumps(mb_d.pack_stats))
        print("VALIDATE:", json.dumps(rep, indent=2))
        return

    # Full textured build (Stages 4-7)
    from ember_textures import paint_ember_atlas
    from ember_render_suite import render_all_deliverables

    mb = build_ember_model(include_expressions=True)
    pack = mb.pack_uvs(pad=1)
    finalize_expressions(mb)
    atlas = paint_ember_atlas(mb)
    write_png(OUT_TEX, atlas)
    mb.export_bbmodel(OUT_MODEL, OUT_TEX, "../textures/ember_v2.png")
    mb.export_runtime_json(OUT_RT)

    if args.sync_mod:
        MOD_RT.parent.mkdir(parents=True, exist_ok=True)
        MOD_TEX.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(OUT_RT, MOD_RT)
        shutil.copyfile(OUT_TEX, MOD_TEX)

    rep = validate(OUT_MODEL, OUT_RT, OUT_TEX, poses=get_poses(), clip_pairs=CLIP_PAIRS)
    rep["pack_stats"] = pack
    OUT_STATS.write_text(json.dumps(rep, indent=2) + "\n", encoding="utf-8")
    print("PACK:", json.dumps(pack))
    print("VALIDATE:", json.dumps({k: rep[k] for k in ("passed", "errors", "warnings", "stats", "zfight_sample", "pose_clips")}, indent=2))

    render_all_deliverables(mb, OUT_MODEL, OUT_RT, OUT_TEX, OUT_RENDERS, REF_TRIO, ssaa=args.ssaa)


if __name__ == "__main__":
    main()
