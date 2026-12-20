"""Builds Lyra v2 (.bbmodel, runtime JSON, 512x512 atlas), validates, and renders inspection sheets."""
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

from lyra_geometry import (
    EXPRESSION_NAMES,
    HAT_BRIM_SX,
    HAT_BRIM_SZ,
    HAT_ORIGIN,
    HAT_ROT,
    MAT_TINTS,
    build_lyra_model,
    finalize_expressions,
)
from lyra_poses import CLIP_PAIRS, get_poses
from model_core import face_corners_and_normal, rot_matrix_zyx
from png_io import make_grid_sheet, read_png, resize_bilinear, write_png
from scene_render import (
    MODE_CLAY,
    MODE_CLAY_TINT,
    MODE_SILHOUETTE,
    RenderJob,
    _rot_about,
    build_triangles,
    compute_bone_matrices,
    load_bbmodel_and_meta,
    orbit_eye,
    run_render_batch,
)
from validate_model import validate

OUT_MODEL = HERE / "model" / "lyra_v2.bbmodel"
OUT_RT = HERE / "model" / "lyra_v2.json"
OUT_TEX = HERE / "textures" / "lyra_v2.png"
OUT_RENDERS = HERE / "renders"
OUT_STATS = HERE / "validation_report.json"

MOD_RT = REPO / "mod/src/main/resources/assets/aria/entity_models/lyra_v2.json"
MOD_TEX = REPO / "mod/src/main/resources/assets/aria/textures/entity/lyra_v2.png"
REF_TRIO = REPO / "narrative/art/Aria-Trio.png"
RENDER_SCALE = 0.9375


def _ensure_eof_newline(path: Path) -> None:
    data = path.read_bytes()
    if data and not data.endswith(b"\n"):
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


def _crop_ref_lyra(target_h: int) -> np.ndarray:
    trio = read_png(REF_TRIO)
    h, w = trio.shape[:2]
    # Clean crop around Lyra (C), excluding Ember's lantern (x<996) and the "C" label (y>=945).
    crop = trio[0:int(h * 0.916), int(w * 0.654):int(w * 0.996)]
    ch, cw = crop.shape[:2]
    return resize_bilinear(crop, int(round(cw * target_h / ch)), target_h)


def _measure_bounds(model: dict, visibility: dict[str, bool] | None = None) -> tuple[np.ndarray, np.ndarray]:
    mats, vis, _ = compute_bone_matrices(model, visibility=visibility)
    bmin = np.array([1e9, 1e9, 1e9])
    bmax = np.array([-1e9, -1e9, -1e9])
    for bn in model["bone_order"]:
        if not vis[bn]:
            continue
        Mb = mats[bn]
        for c in model["bones"][bn]["cubes"]:
            rot = c["rot"]
            Mc = Mb @ _rot_about(c["origin"], tuple(rot)) if any(abs(a) > 1e-6 for a in rot) else Mb
            R, t = Mc[:3, :3], Mc[:3, 3]
            for fn in c["faces"]:
                corners, _ = face_corners_and_normal(tuple(c["from"]), tuple(c["to"]), fn)
                wc = np.array([R @ np.array(p) + t for p in corners])
                bmin = np.minimum(bmin, wc.min(axis=0))
                bmax = np.maximum(bmax, wc.max(axis=0))
    return bmin, bmax


def _check_hair_in_hat(model: dict) -> list[str]:
    """Checks every hair/head cube corner above the hat brim underside is enclosed by a hat cube."""
    mats, vis, _ = compute_bone_matrices(model)
    R_hat = rot_matrix_zyx(HAT_ROT)
    o_hat = np.array(HAT_ORIGIN, dtype=np.float64)

    # Collect inverse transforms of all scholar_hat cubes (cone, band, brim)
    hat_obbs = []
    for c in model["bones"]["scholar_hat"]["cubes"]:
        rot = c["rot"]
        Mc = mats["scholar_hat"] @ (_rot_about(c["origin"], tuple(rot)) if any(abs(a) > 1e-6 for a in rot) else np.eye(4))
        f = np.array(c["from"], dtype=np.float64)
        t = np.array(c["to"], dtype=np.float64)
        hat_obbs.append((Mc[:3, :3].T, Mc[:3, 3], f - 0.01, t + 0.01))

    # Also build a coarse brim-bottom map in hat-local XZ so we only flag points above the brim.
    brim_top: dict[tuple[int, int], float] = {}
    for c in model["bones"]["scholar_hat"]["cubes"]:
        if not c["name"].startswith("hat_brim_"):
            continue
        lf = np.array(c["from"]) - o_hat
        lt = np.array(c["to"]) - o_hat
        ix0, ix1 = int(round(lf[0] / HAT_BRIM_SX)), int(round(lt[0] / HAT_BRIM_SX))
        iz0, iz1 = int(round(lf[2] / HAT_BRIM_SZ)), int(round(lt[2] / HAT_BRIM_SZ))
        for ix in range(ix0, ix1):
            for iz in range(iz0, iz1):
                brim_top[(ix, iz)] = max(brim_top.get((ix, iz), -99.0), float(lt[1]))

    pokes: list[str] = []
    for bn in model["bone_order"]:
        if not (bn.startswith("hair_") or bn == "head") or not vis[bn]:
            continue
        Mb = mats[bn]
        for c in model["bones"][bn]["cubes"]:
            rot = c["rot"]
            Mc = Mb @ (_rot_about(c["origin"], tuple(rot)) if any(abs(a) > 1e-6 for a in rot) else np.eye(4))
            f, t = c["from"], c["to"]
            # Sample 8 corners + 6 face centers
            pts = [(x, y, z) for x in (f[0], t[0]) for y in (f[1], t[1]) for z in (f[2], t[2])]
            mx, my, mz = 0.5 * (f[0] + t[0]), 0.5 * (f[1] + t[1]), 0.5 * (f[2] + t[2])
            pts += [(f[0], my, mz), (t[0], my, mz), (mx, f[1], mz), (mx, t[1], mz), (mx, my, f[2]), (mx, my, t[2])]
            for p in pts:
                wp = Mc[:3, :3] @ np.array(p) + Mc[:3, 3]
                lp = R_hat.T @ (wp - o_hat)
                cell = (int(np.floor(lp[0] / HAT_BRIM_SX)), int(np.floor(lp[2] / HAT_BRIM_SZ)))
                bt = brim_top.get(cell, 0.25 if (abs(lp[0]) < 3.0 and abs(lp[2]) < 3.0) else 99.0)
                if lp[1] <= bt - 0.02:
                    continue
                inside = False
                for Rt, tr, hf, ht in hat_obbs:
                    q = Rt @ (wp - tr)
                    if np.all(q >= hf) and np.all(q <= ht):
                        inside = True
                        break
                if not inside:
                    pokes.append(f"{c['name']} lp=({lp[0]:.2f},{lp[1]:.2f},{lp[2]:.2f}) wp=({wp[0]:.2f},{wp[1]:.2f},{wp[2]:.2f})")
                    break
    return pokes


def _check_atlas_and_expressions(atlas: np.ndarray, rt_path: Path) -> dict:
    alpha = atlas[:, :, 3]
    non_bin = int(np.sum((alpha != 0) & (alpha != 255)))
    opaque = alpha == 255
    rgb = atlas[:, :, :3]
    pure_black = int(np.sum(opaque & np.all(rgb == 0, axis=2)))
    pure_white = int(np.sum(opaque & np.all(rgb == 255, axis=2)))

    rt = json.loads(rt_path.read_text(encoding="utf-8"))
    exprs = rt["expressions"]
    pairs = set()
    for ename in EXPRESSION_NAMES:
        uv = exprs[ename]["uv_slots"]
        pairs.add((tuple(uv["eyes"]), tuple(uv["mouth"])))
    happy_uv = exprs["happy"]["uv_slots"]
    closed_uv = exprs["eyes_closed"]["uv_slots"]
    half_eyes = tuple(exprs["blink_half"]["uv_slots"]["eyes"])
    blink_set = {
        (tuple(happy_uv["eyes"]), tuple(happy_uv["mouth"])),
        (half_eyes, tuple(happy_uv["mouth"])),
        (tuple(closed_uv["eyes"]), tuple(happy_uv["mouth"])),
        (tuple(closed_uv["eyes"]), tuple(closed_uv["mouth"])),
    }
    return {
        "non_binary_alpha": non_bin,
        "opaque_pure_black": pure_black,
        "opaque_pure_white": pure_white,
        "distinct_expression_uv_pairs": len(pairs),
        "happy_blink_distinct_states": len(blink_set),
    }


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

    tgt = (0.0, 17.0, 0.0)
    ortho_h = 38.5
    tw = 360
    tris_rest, _ = build_triangles(model, pose=poses["rest"]["bones"], cube_tints=tints, include_overlays=False)
    bg_t, bg_b = (0.93, 0.92, 0.90), (0.85, 0.84, 0.82)
    jobs = [
        RenderJob(tmp_dir / f"{tag}_front.png", tw, ref_crop_h, MODE_CLAY, orbit_eye(tgt, 65, 0, 0), tgt, ortho_h, proj=0, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_right.png", tw, ref_crop_h, MODE_CLAY, orbit_eye(tgt, 65, 90, 0), tgt, ortho_h, proj=0, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_back.png", tw, ref_crop_h, MODE_CLAY, orbit_eye(tgt, 65, 180, 0), tgt, ortho_h, proj=0, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_left.png", tw, ref_crop_h, MODE_CLAY, orbit_eye(tgt, 65, -90, 0), tgt, ortho_h, proj=0, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        RenderJob(tmp_dir / f"{tag}_sil.png", tw, ref_crop_h, MODE_SILHOUETTE, orbit_eye(tgt, 65, 0, 0), tgt, ortho_h, proj=0, bg_top=(0.96, 0.95, 0.93), bg_bot=(0.96, 0.95, 0.93), ground_shadow=0),
    ]
    if stage_filter is None:
        ht = (0.2, 27.6, 0.2)
        jobs += [
            RenderJob(tmp_dir / f"{tag}_hair_f.png", 400, 400, MODE_CLAY_TINT, orbit_eye(ht, 38, 24, 10), ht, 27.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
            RenderJob(tmp_dir / f"{tag}_hair_b.png", 400, 400, MODE_CLAY_TINT, orbit_eye(ht, 38, 152, 12), ht, 27.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
            RenderJob(tmp_dir / f"{tag}_hair_t.png", 400, 400, MODE_CLAY_TINT, orbit_eye(ht, 38, 18, 52), ht, 27.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        ]
    run_render_batch(atlas, tris_rest, jobs)

    tris_hero, _ = build_triangles(model, pose=poses["hero_ref"]["bones"], cube_tints=tints, include_overlays=False)
    run_render_batch(atlas, tris_hero, [
        RenderJob(tmp_dir / f"{tag}_hero_clay.png", tw, ref_crop_h, MODE_CLAY, orbit_eye((0, 16.9, 0), 86, 24, 6), (0, 16.9, 0), 25.5, proj=1, bg_top=bg_t, bg_bot=bg_b),
        RenderJob(tmp_dir / f"{tag}_hero_tint.png", tw, ref_crop_h, MODE_CLAY_TINT, orbit_eye((0, 16.9, 0), 86, 24, 6), (0, 16.9, 0), 25.5, proj=1, bg_top=(0.97, 0.90, 0.80), bg_bot=(0.95, 0.87, 0.76)),
    ])

    n_cubes = sum(len(b["cubes"]) for b in model["bones"].values())
    ref_img = _crop_ref_lyra(ref_crop_h)
    sheet = make_grid_sheet(
        [
            ("REF (ARIA-TRIO C)", ref_img),
            ("HERO TINTED", read_png(tmp_dir / f"{tag}_hero_tint.png")),
            ("HERO CLAY", read_png(tmp_dir / f"{tag}_hero_clay.png")),
            ("FRONT ORTHO", read_png(tmp_dir / f"{tag}_front.png")),
            ("RIGHT ORTHO", read_png(tmp_dir / f"{tag}_right.png")),
            ("BACK ORTHO", read_png(tmp_dir / f"{tag}_back.png")),
            ("LEFT ORTHO", read_png(tmp_dir / f"{tag}_left.png")),
            ("SILHOUETTE", read_png(tmp_dir / f"{tag}_sil.png")),
        ],
        cols=4,
        title=f"LYRA V2 - {tag.upper()} ({n_cubes} ELEMENTS, UNTEXTURED)",
        subtitle="OFFLINE SOFTWARE RENDER FROM .BBMODEL - NOT LIVE IN-GAME",
    )
    write_png(OUT_RENDERS / f"lyra_{tag}_sheet.png", sheet)

    if stage_filter is None:
        tris_nohat, _ = build_triangles(
            model, pose=poses["rest"]["bones"], visibility={"scholar_hat": False},
            cube_tints=tints, include_overlays=False,
        )
        ht2 = (0.0, 26.8, 0.2)
        run_render_batch(atlas, tris_nohat, [
            RenderJob(tmp_dir / f"{tag}_nohat_f.png", 400, 400, MODE_CLAY_TINT, orbit_eye(ht2, 32, 26, 12), ht2, 26.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
            RenderJob(tmp_dir / f"{tag}_nohat_b.png", 400, 400, MODE_CLAY_TINT, orbit_eye(ht2, 32, 152, 14), ht2, 26.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
            RenderJob(tmp_dir / f"{tag}_nohat_t.png", 400, 400, MODE_CLAY_TINT, orbit_eye(ht2, 32, 18, 54), ht2, 26.0, proj=1, bg_top=bg_t, bg_bot=bg_b, ground_shadow=0),
        ])
        hsheet = make_grid_sheet(
            [
                ("HAT ON 3/4 FRONT", read_png(tmp_dir / f"{tag}_hair_f.png")),
                ("HAT ON 3/4 BACK", read_png(tmp_dir / f"{tag}_hair_b.png")),
                ("HAT ON TOP", read_png(tmp_dir / f"{tag}_hair_t.png")),
                ("HAT OFF 3/4 FRONT", read_png(tmp_dir / f"{tag}_nohat_f.png")),
                ("HAT OFF 3/4 BACK", read_png(tmp_dir / f"{tag}_nohat_b.png")),
                ("HAT OFF TOP", read_png(tmp_dir / f"{tag}_nohat_t.png")),
            ],
            cols=3,
            title=f"LYRA V2 - {tag.upper()} HAIR & HAT CLOSE-UP",
            subtitle="OFFLINE TINTED-CLAY RENDER FROM .BBMODEL - NOT LIVE IN-GAME",
        )
        write_png(OUT_RENDERS / f"lyra_{tag}_hair.png", hsheet)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--stage", choices=("clay", "full"), default="clay")
    ap.add_argument("--sync-mod", action="store_true")
    ap.add_argument("--ssaa", type=int, default=2)
    ap.add_argument("--no-render", action="store_true")
    args = ap.parse_args()

    if args.stage == "clay":
        mb_b = build_lyra_model(include_expressions=False)
        _render_clay_stage(mb_b, "stage2_blockout", stage_filter="blockout", ref_crop_h=560)
        mb_d = build_lyra_model(include_expressions=True)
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
        mdl = load_bbmodel_and_meta(tmp_dir / "stage3_detail.bbmodel", tmp_dir / "stage3_detail.json")
        nh_min, nh_max = _measure_bounds(mdl, {"scholar_hat": False})
        pokes = _check_hair_in_hat(mdl)
        print("PACK:", json.dumps(mb_d.pack_stats))
        print(f"HAT_OFF maxY={nh_max[1]:.3f}u ({nh_max[1]/16*RENDER_SCALE:.3f}b) minY={nh_min[1]:.4f}")
        print(f"HAIR_IN_HAT pokes ({len(pokes)}):", pokes[:20])
        print("VALIDATE:", json.dumps(rep, indent=2))
        shutil.rmtree(tmp_dir, ignore_errors=True)
        return

    from lyra_textures import paint_lyra_atlas
    from lyra_render_suite import render_all_deliverables

    mb = build_lyra_model(include_expressions=True)
    pack = mb.pack_uvs(pad=1)
    finalize_expressions(mb)
    atlas = paint_lyra_atlas(mb)
    write_png(OUT_TEX, atlas)
    mb.export_bbmodel(OUT_MODEL, OUT_TEX, "../textures/lyra_v2.png")
    mb.export_runtime_json(OUT_RT)
    _ensure_eof_newline(OUT_MODEL)
    _ensure_eof_newline(OUT_RT)

    if args.sync_mod:
        MOD_RT.parent.mkdir(parents=True, exist_ok=True)
        MOD_TEX.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(OUT_RT, MOD_RT)
        shutil.copyfile(OUT_TEX, MOD_TEX)

    rep = validate(OUT_MODEL, OUT_RT, OUT_TEX, poses=get_poses(), clip_pairs=CLIP_PAIRS)
    mdl = load_bbmodel_and_meta(OUT_MODEL, OUT_RT)
    on_min, on_max = _measure_bounds(mdl)
    nh_min, nh_max = _measure_bounds(mdl, {"scholar_hat": False})
    hat_only_mats, _, _ = compute_bone_matrices(mdl)
    hat_xs = []
    for c in mdl["bones"]["scholar_hat"]["cubes"]:
        if c["name"].startswith("hat_brim_"):
            Mc = hat_only_mats["scholar_hat"] @ _rot_about(c["origin"], tuple(c["rot"]))
            for x in (c["from"][0], c["to"][0]):
                for y in (c["from"][1], c["to"][1]):
                    for z in (c["from"][2], c["to"][2]):
                        hat_xs.append(float((Mc[:3, :3] @ np.array((x, y, z)) + Mc[:3, 3])[0]))
    pokes = _check_hair_in_hat(mdl)
    extra = _check_atlas_and_expressions(atlas, OUT_RT)
    rep["pack_stats"] = pack
    rep["extra_checks"] = {
        **extra,
        "exact_min_y_u": round(float(on_min[1]), 6),
        "hat_brim_x_range_u": [round(min(hat_xs), 3), round(max(hat_xs), 3)],
        "hat_brim_width_u": round(max(hat_xs) - min(hat_xs), 3),
        "hat_on_max_y_u": round(float(on_max[1]), 3),
        "hat_on_height_blocks_scaled": round(float(on_max[1] - on_min[1]) / 16.0 * RENDER_SCALE, 3),
        "hat_off_max_y_u": round(float(nh_max[1]), 3),
        "hat_off_height_blocks_scaled": round(float(nh_max[1] - nh_min[1]) / 16.0 * RENDER_SCALE, 3),
        "hair_hat_poke_count": len(pokes),
        "hair_hat_poke_sample": pokes[:10],
        "bbmodel_sha256": hashlib.sha256(OUT_MODEL.read_bytes()).hexdigest(),
        "runtime_json_sha256": hashlib.sha256(OUT_RT.read_bytes()).hexdigest(),
    }
    OUT_STATS.write_text(json.dumps(rep, indent=2) + "\n", encoding="utf-8")
    print("PACK:", json.dumps(pack))
    print("EXTRA:", json.dumps(rep["extra_checks"], indent=2))
    print("VALIDATE:", json.dumps({
        k: rep[k] for k in ("passed", "errors", "warnings", "stats", "zfight_sample", "sub_025_sample", "pose_clips")
    }, indent=2))

    if not args.no_render:
        render_all_deliverables(mb, OUT_MODEL, OUT_RT, OUT_TEX, OUT_RENDERS, REF_TRIO, ssaa=args.ssaa)


if __name__ == "__main__":
    main()
