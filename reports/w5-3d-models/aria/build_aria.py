"""Builds Aria v2 (.bbmodel, runtime JSON, 512x512 atlas), validates, and renders inspection sheets."""
from __future__ import annotations

import argparse
import hashlib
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

from aria_geometry import EXPRESSION_NAMES, MAT_TINTS, build_aria_model, finalize_expressions
from aria_poses import CLIP_PAIRS, get_poses
from png_io import make_grid_sheet, read_png, resize_bilinear, write_png
from scene_render import (
    MODE_CLAY,
    MODE_CLAY_TINT,
    MODE_SILHOUETTE,
    RenderJob,
    build_triangles,
    load_bbmodel_and_meta,
    orbit_eye,
    run_render_batch,
)
from validate_model import validate

OUT_MODEL = HERE / "model" / "aria_v2.bbmodel"
OUT_RT = HERE / "model" / "aria_v2.json"
OUT_TEX = HERE / "textures" / "aria_v2.png"
OUT_RENDERS = HERE / "renders"
OUT_STATS = HERE / "validation_report.json"

MOD_RT = REPO / "mod/src/main/resources/assets/aria/entity_models/aria_v2.json"
MOD_TEX = REPO / "mod/src/main/resources/assets/aria/textures/entity/aria_v2.png"
REF_TRIO = REPO / "narrative/art/Aria-Trio.png"


def _ensure_eof_newline(path: Path) -> None:
    data = path.read_bytes()
    if not data.endswith(b"\n"):
        path.write_bytes(data + b"\n")


def _paint_flat_placeholder(mb) -> np.ndarray:
    atlas = np.zeros((mb.tex_size, mb.tex_size, 4), dtype=np.uint8)
    for c in mb.cubes:
        for fn, (u0, v0, u1, v1) in c.uvs.items():
            if c.cutout:
                continue
            mat = c.face_mats.get(fn, c.mat)
            rgb = MAT_TINTS.get(mat, (0.75, 0.75, 0.75))
            col = [int(max(1, min(254, round(v * (1.0 + c.shade_bias * 0.4) * 255)))) for v in rgb] + [255]
            atlas[v0:v1, u0:u1] = col
    return atlas


def _crop_ref_aria(target_h: int) -> np.ndarray:
    trio = read_png(REF_TRIO)
    h, w = trio.shape[:2]
    crop = trio[0:int(h * 0.920), 0:int(w * 0.352)]
    ch, cw = crop.shape[:2]
    tw = int(round(cw * target_h / ch))
    return resize_bilinear(crop, tw, target_h)


def _render_clay_stage(mb, tag: str, stage_filter: str | None, ref_crop_h: int = 600) -> None:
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

    tgt = (0.0, 15.8, 0.2)
    tw = int(round(ref_crop_h * 0.62))
    tris_rest, _ = build_triangles(model, pose=poses["rest"]["bones"], cube_tints=tints, include_overlays=False)
    bg_t, bg_b = (0.93, 0.92, 0.90), (0.85, 0.84, 0.82)
    jobs = [
        RenderJob(tmp_dir / f"{tag}_front.png", tw, ref_crop_h, MODE_CLAY, orbit_eye(tgt, 60, 0, 0), tgt, 35.8, proj=0, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_right.png", tw, ref_crop_h, MODE_CLAY, orbit_eye(tgt, 60, 90, 0), tgt, 35.8, proj=0, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_back.png", tw, ref_crop_h, MODE_CLAY, orbit_eye(tgt, 60, 180, 0), tgt, 35.8, proj=0, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_left.png", tw, ref_crop_h, MODE_CLAY, orbit_eye(tgt, 60, -90, 0), tgt, 35.8, proj=0, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_sil.png", tw, ref_crop_h, MODE_SILHOUETTE, orbit_eye(tgt, 60, 0, 0), tgt, 35.8, proj=0, bg_top=(0.96, 0.95, 0.93), bg_bot=(0.96, 0.95, 0.93), ground_shadow=0),
    ]
    if stage_filter is None:
        jobs.extend([
            RenderJob(tmp_dir / f"{tag}_hair_f.png", 440, 440, MODE_CLAY_TINT, orbit_eye((0.2, 25.0, -0.2), 34, 24, 8), (0.2, 25.0, -0.2), 26.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
            RenderJob(tmp_dir / f"{tag}_hair_b.png", 440, 440, MODE_CLAY_TINT, orbit_eye((0.2, 25.2, 0.4), 34, 152, 10), (0.2, 25.2, 0.4), 26.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
            RenderJob(tmp_dir / f"{tag}_hair_s.png", 440, 440, MODE_CLAY_TINT, orbit_eye((0.2, 25.2, 0.2), 34, 90, 8), (0.2, 25.2, 0.2), 26.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
            RenderJob(tmp_dir / f"{tag}_hair_t.png", 440, 440, MODE_CLAY_TINT, orbit_eye((0.0, 27.2, 0.2), 30, 18, 52), (0.0, 27.2, 0.2), 26.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
            RenderJob(tmp_dir / f"{tag}_boots.png", 440, 440, MODE_CLAY_TINT, orbit_eye((0.0, 5.2, -0.4), 32, 26, 10), (0.0, 5.2, -0.4), 26.0, proj=1, bg_top=bg_t, bg_bot=bg_b),
        ])
    run_render_batch(atlas, tris_rest, jobs)

    tris_hero, _ = build_triangles(model, pose=poses["hero_ref"]["bones"], cube_tints=tints, include_overlays=False)
    hero_jobs = [
        RenderJob(tmp_dir / f"{tag}_hero_clay.png", tw, ref_crop_h, MODE_CLAY, orbit_eye((0.2, 15.6, 0.0), 80, 22, 6), (0.2, 15.6, 0.0), 25.5, proj=1, bg_top=bg_t, bg_bot=bg_b),
        RenderJob(tmp_dir / f"{tag}_hero_tint.png", tw, ref_crop_h, MODE_CLAY_TINT, orbit_eye((0.2, 15.6, 0.0), 80, 22, 6), (0.2, 15.6, 0.0), 25.5, proj=1, bg_top=(0.97, 0.90, 0.80), bg_bot=(0.95, 0.87, 0.76)),
    ]
    if stage_filter is None:
        hero_jobs.append(
            RenderJob(tmp_dir / f"{tag}_satchel.png", 440, 440, MODE_CLAY_TINT, orbit_eye((3.4, 12.2, 0.0), 26, 54, 16), (3.4, 12.2, 0.0), 26.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0)
        )
    run_render_batch(atlas, tris_hero, hero_jobs)

    n_cubes = sum(len(b["cubes"]) for b in model["bones"].values())
    ref_img = _crop_ref_aria(ref_crop_h)
    sheet = make_grid_sheet(
        [
            ("REF (ARIA-TRIO A)", ref_img),
            ("HERO TINTED", read_png(tmp_dir / f"{tag}_hero_tint.png")),
            ("HERO CLAY", read_png(tmp_dir / f"{tag}_hero_clay.png")),
            ("FRONT ORTHO", read_png(tmp_dir / f"{tag}_front.png")),
            ("RIGHT ORTHO", read_png(tmp_dir / f"{tag}_right.png")),
            ("BACK ORTHO", read_png(tmp_dir / f"{tag}_back.png")),
            ("LEFT ORTHO", read_png(tmp_dir / f"{tag}_left.png")),
            ("SILHOUETTE", read_png(tmp_dir / f"{tag}_sil.png")),
        ],
        cols=4,
        title=f"ARIA V2 - {tag.upper()} ({n_cubes} ELEMENTS, UNTEXTURED)",
        subtitle="OFFLINE SOFTWARE RENDER FROM .BBMODEL - NOT LIVE IN-GAME",
    )
    write_png(OUT_RENDERS / f"aria_{tag}_sheet.png", sheet)

    if stage_filter is None:
        hsheet = make_grid_sheet(
            [
                ("HAIR & BRAID 3/4 FRONT", read_png(tmp_dir / f"{tag}_hair_f.png")),
                ("HAIR & BRAID RIGHT", read_png(tmp_dir / f"{tag}_hair_s.png")),
                ("HAIR & HOOD 3/4 BACK", read_png(tmp_dir / f"{tag}_hair_b.png")),
                ("CROWN TOP", read_png(tmp_dir / f"{tag}_hair_t.png")),
                ("SATCHEL & SCROLL", read_png(tmp_dir / f"{tag}_satchel.png")),
                ("BOOTS & CUFFS", read_png(tmp_dir / f"{tag}_boots.png")),
            ],
            cols=3,
            title=f"ARIA V2 - {tag.upper()} DETAIL CLOSE-UPS",
            subtitle="OFFLINE TINTED-CLAY RENDER FROM .BBMODEL - NOT LIVE IN-GAME",
        )
        write_png(OUT_RENDERS / f"aria_{tag}_details.png", hsheet)


def _check_contract(atlas: np.ndarray, rt_path: Path, rep: dict) -> dict:
    """Verifies JUnit-level atlas and expression-slot invariants."""
    alpha = atlas[:, :, 3]
    opaque = alpha == 255
    rgb = atlas[:, :, :3]
    pure_black = int(np.sum(opaque & np.all(rgb == 0, axis=2)))
    pure_white = int(np.sum(opaque & np.all(rgb == 255, axis=2)))
    non_binary = int(np.sum((alpha != 0) & (alpha != 255)))
    if pure_black or pure_white or non_binary:
        raise AssertionError(
            f"Atlas invariant failed: pure_black={pure_black}, pure_white={pure_white}, non_binary={non_binary}"
        )

    rt = json.loads(rt_path.read_text(encoding="utf-8"))
    exprs = rt["expressions"]
    pairs = {
        (tuple(exprs[e]["uv_slots"]["eyes"]), tuple(exprs[e]["uv_slots"]["mouth"]))
        for e in EXPRESSION_NAMES
    }
    if len(pairs) != 10:
        raise AssertionError(f"Expected 10 distinct (eyes, mouth) UV-rect pairs, got {len(pairs)}")
    happy_m = tuple(exprs["happy"]["uv_slots"]["mouth"])
    happy_e = tuple(exprs["happy"]["uv_slots"]["eyes"])
    closed_m = tuple(exprs["eyes_closed"]["uv_slots"]["mouth"])
    closed_e = tuple(exprs["eyes_closed"]["uv_slots"]["eyes"])
    half_e = tuple(exprs["blink_half"]["uv_slots"]["eyes"])
    if len({(happy_e, happy_m), (half_e, happy_m), (closed_e, happy_m), (closed_e, closed_m)}) != 4:
        raise AssertionError("happy blink-stage UV pairs must all differ from eyes_closed")

    # Exact minY check (stricter than validate_model's 0.02 warning)
    min_y = rep["stats"]["bounds_min_u"][1]
    if abs(min_y) > 1e-4:
        raise AssertionError(f"Expected abs(minY) <= 1e-4, got {min_y}")
    return {
        "pure_black_opaque": pure_black,
        "pure_white_opaque": pure_white,
        "non_binary_alpha": non_binary,
        "distinct_expression_uv_pairs": len(pairs),
        "happy_blink_distinct": True,
    }


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--stage", choices=("clay", "full", "assets"), default="clay")
    ap.add_argument("--sync-mod", action="store_true")
    ap.add_argument("--ssaa", type=int, default=2)
    args = ap.parse_args()

    if args.stage == "clay":
        mb_b = build_aria_model(include_expressions=False)
        _render_clay_stage(mb_b, "stage2_blockout", stage_filter="blockout", ref_crop_h=560)
        mb_d = build_aria_model(include_expressions=True)
        _render_clay_stage(mb_d, "stage3_detail", stage_filter=None, ref_crop_h=600)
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
        shutil.rmtree(tmp_dir, ignore_errors=True)
        print("PACK:", json.dumps(mb_d.pack_stats))
        print("VALIDATE:", json.dumps(rep, indent=2))
        return

    from aria_textures import paint_aria_atlas

    mb = build_aria_model(include_expressions=True)
    pack = mb.pack_uvs(pad=1)
    finalize_expressions(mb)
    atlas = paint_aria_atlas(mb)
    write_png(OUT_TEX, atlas)
    mb.export_bbmodel(OUT_MODEL, OUT_TEX, "../textures/aria_v2.png")
    mb.export_runtime_json(OUT_RT)
    _ensure_eof_newline(OUT_MODEL)
    _ensure_eof_newline(OUT_RT)

    if args.sync_mod:
        MOD_RT.parent.mkdir(parents=True, exist_ok=True)
        MOD_TEX.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(OUT_RT, MOD_RT)
        shutil.copyfile(OUT_TEX, MOD_TEX)

    hair = {name for name in mb.bones if name.startswith('hair_')}
    arms = {f'{side}_{part}' for side in ('right', 'left') for part in ('upper_arm', 'forearm', 'hand')}
    pairs = CLIP_PAIRS + [('hair_vs_arms', hair, arms), ('hair_vs_chest', hair, {'chest'})]
    rep = validate(OUT_MODEL, OUT_RT, OUT_TEX, poses=get_poses(), clip_pairs=pairs)
    rep["pack_stats"] = pack
    contract = _check_contract(atlas, OUT_RT, rep)
    OUT_STATS.write_text(json.dumps(rep, indent=2) + "\n", encoding="utf-8")
    print("PACK:", json.dumps(pack))
    print("CONTRACT:", json.dumps(contract))
    print("VALIDATE:", json.dumps(
        {k: rep[k] for k in ("passed", "errors", "warnings", "stats", "zfight_sample", "sub_025_sample", "pose_clips")},
        indent=2,
    ))
    for p in (OUT_MODEL, OUT_RT, OUT_TEX):
        b = p.read_bytes()
        print(f"HASH {p.name}: {len(b)} bytes  {hashlib.sha256(b).hexdigest()}")

    if args.stage == "full":
        from aria_render_suite import render_all_deliverables
        render_all_deliverables(mb, OUT_MODEL, OUT_RT, OUT_TEX, OUT_RENDERS, REF_TRIO, ssaa=args.ssaa)


if __name__ == "__main__":
    main()
