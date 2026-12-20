"""Offline scene builder invoking the C++ software rasterizer on actual .bbmodel / runtime JSON assets."""
from __future__ import annotations

from dataclasses import dataclass
import json
import math
import os
from pathlib import Path
import struct
import subprocess
import tempfile
import numpy as np

from model_core import FACE_NAMES, face_corners_and_normal, rot_matrix_zyx
from png_io import read_png

TOOLS_DIR = Path(__file__).resolve().parent
RASTER_SRC = TOOLS_DIR / "rasterizer.cpp"
DEFAULT_BIN = Path(os.environ.get("ARIA_W5_RASTER_BIN", "/tmp/aria_w5_rasterizer"))

MODE_CLAY = 0
MODE_NEUTRAL = 1
MODE_MC_EXACT = 2
MODE_MC_WARM = 3
MODE_HERO_REF = 4
MODE_CLAY_TINT = 5
MODE_MC_FRONT = 6
MODE_SILHOUETTE = 7


def ensure_rasterizer(bin_path: Path = DEFAULT_BIN) -> Path:
    if not bin_path.exists() or bin_path.stat().st_mtime < RASTER_SRC.stat().st_mtime:
        bin_path.parent.mkdir(parents=True, exist_ok=True)
        subprocess.run(
            ["g++", "-O3", "-std=c++17", str(RASTER_SRC), "-lz", "-o", str(bin_path)],
            check=True,
        )
    return bin_path


def _make_mat4(R: np.ndarray, t: np.ndarray) -> np.ndarray:
    M = np.eye(4, dtype=np.float64)
    M[:3, :3] = R
    M[:3, 3] = t
    return M


def _rot_about(pivot: tuple[float, float, float], rot_deg: tuple[float, float, float],
               trans: tuple[float, float, float] = (0.0, 0.0, 0.0)) -> np.ndarray:
    p = np.array(pivot, dtype=np.float64)
    tr = np.array(trans, dtype=np.float64)
    R = rot_matrix_zyx(rot_deg)
    return _make_mat4(R, p + tr - R @ p)


def load_bbmodel_and_meta(bbmodel_path: str | Path, runtime_json_path: str | Path | None = None) -> dict:
    """Loads geometry strictly from .bbmodel, plus optional expression/anchor/slot metadata from runtime JSON."""
    bb = json.loads(Path(bbmodel_path).read_text(encoding="utf-8"))
    meta = json.loads(Path(runtime_json_path).read_text(encoding="utf-8")) if runtime_json_path else {}

    cube_meta: dict[str, dict] = {}
    for b in meta.get("bones", []):
        for c in b.get("cubes", []):
            cube_meta[c["name"]] = c

    elem_by_uuid = {e["uuid"]: e for e in bb["elements"]}
    bones: dict[str, dict] = {}
    bone_order: list[str] = []

    def walk(node: dict, parent: str | None) -> None:
        name = node["name"]
        b_cubes = []
        sub_nodes = []
        for ch in node.get("children", []):
            if isinstance(ch, str):
                e = elem_by_uuid[ch]
                cm = cube_meta.get(e["name"], {})
                b_cubes.append({
                    "name": e["name"],
                    "from": e["from"],
                    "to": e["to"],
                    "origin": e.get("origin", [0, 0, 0]),
                    "rot": e.get("rotation", [0, 0, 0]),
                    "faces": {
                        fn: fd["uv"]
                        for fn, fd in e["faces"].items()
                        if fd.get("texture") is not None
                    },
                    "cutout": cm.get("cutout", False),
                    "double_sided": cm.get("double_sided", False),
                    "uv_slot": cm.get("uv_slot"),
                })
            else:
                sub_nodes.append(ch)
        bones[name] = {
            "name": name,
            "parent": parent,
            "pivot": node.get("origin", [0, 0, 0]),
            "rot": node.get("rotation", [0, 0, 0]),
            "visible": node.get("visibility", True),
            "cubes": b_cubes,
        }
        bone_order.append(name)
        for sn in sub_nodes:
            walk(sn, name)

    for root in bb["outliner"]:
        if isinstance(root, dict):
            walk(root, None)

    return {
        "tex_w": bb["resolution"]["width"],
        "tex_h": bb["resolution"]["height"],
        "bones": bones,
        "bone_order": bone_order,
        "expressions": meta.get("expressions", {}),
        "default_expression": meta.get("default_expression", "gentle_smile"),
        "anchors": meta.get("anchors", {}),
    }


def compute_bone_matrices(
    model: dict,
    pose: dict[str, dict] | None = None,
    visibility: dict[str, bool] | None = None,
    expression: str | None = None,
) -> tuple[dict[str, np.ndarray], dict[str, bool], dict[str, list[int]]]:
    """Evaluates world-space 4x4 matrices (Blockbench coords) for every bone."""
    pose = pose or {}
    visibility = visibility or {}
    expr_name = expression if expression is not None else model.get("default_expression")
    expr = model.get("expressions", {}).get(expr_name, {}) if expr_name else {}
    expr_bones = expr.get("bones", {})
    uv_overrides = expr.get("uv_slots", {})

    mats: dict[str, np.ndarray] = {}
    vis: dict[str, bool] = {}
    for bn in model["bone_order"]:
        b = model["bones"][bn]
        parent = b["parent"]
        p_vis = True if parent is None else vis[parent]
        own_vis = visibility.get(bn, b["visible"])
        vis[bn] = p_vis and own_vis

        br = list(b["rot"])
        bt = [0.0, 0.0, 0.0]
        if bn in expr_bones:
            er = expr_bones[bn].get("rot", (0, 0, 0))
            et = expr_bones[bn].get("pos", (0, 0, 0))
            br = [br[i] + er[i] for i in range(3)]
            bt = [bt[i] + et[i] for i in range(3)]
        if bn in pose:
            pr = pose[bn].get("rot", (0, 0, 0))
            pt = pose[bn].get("pos", (0, 0, 0))
            br = [br[i] + pr[i] for i in range(3)]
            bt = [bt[i] + pt[i] for i in range(3)]
        local = _rot_about(b["pivot"], tuple(br), tuple(bt))
        mats[bn] = local if parent is None else (mats[parent] @ local)
    return mats, vis, uv_overrides


def build_triangles(
    model: dict,
    pose: dict[str, dict] | None = None,
    visibility: dict[str, bool] | None = None,
    expression: str | None = None,
    cube_tints: dict[str, tuple[float, float, float]] | None = None,
    scale: float = 1.0,
    extra_solid_boxes: list[tuple[np.ndarray, tuple[float, float, float], tuple[float, float, float], tuple[float, float, float], int]] | None = None,
    include_overlays: bool = True,
) -> tuple[list[bytes], dict[str, np.ndarray]]:
    """Returns packed binary Tri records + evaluated bone matrices."""
    mats, vis, uv_overrides = compute_bone_matrices(model, pose, visibility, expression)
    tw, th = float(model["tex_w"]), float(model["tex_h"])
    cube_tints = cube_tints or {}
    tris: list[bytes] = []
    fid = 0
    eps_u = 1e-4 / tw
    eps_v = 1e-4 / th

    for bn in model["bone_order"]:
        if not vis[bn]:
            continue
        Mb = mats[bn]
        for c in model["bones"][bn]["cubes"]:
            if not include_overlays and c.get("uv_slot"):
                continue
            rot = c["rot"]
            if any(abs(a) > 1e-6 for a in rot):
                Mc = Mb @ _rot_about(c["origin"], tuple(rot))
            else:
                Mc = Mb
            R = Mc[:3, :3]
            t = Mc[:3, 3]
            tint = cube_tints.get(c["name"], (0.78, 0.76, 0.73))
            flags = 0
            if c.get("cutout"):
                flags |= 1 | 8  # cutout + no shadow cast for flat face overlays
            if c.get("double_sided"):
                flags |= 2
            slot = c.get("uv_slot")
            for fn, uv in c["faces"].items():
                if slot and slot in uv_overrides:
                    uv = uv_overrides[slot]
                u0, v0, u1, v1 = uv[0] / tw, uv[1] / th, uv[2] / tw, uv[3] / th
                # Tiny inward inset prevents exact-boundary float jitter into neighbor texels.
                su = eps_u if u1 >= u0 else -eps_u
                sv = eps_v if v1 >= v0 else -eps_v
                u0, u1 = u0 + su, u1 - su
                v0, v1 = v0 + sv, v1 - sv
                corners, ln = face_corners_and_normal(tuple(c["from"]), tuple(c["to"]), fn)
                wc = [(R @ np.array(p) + t) * scale for p in corners]
                wn = R @ np.array(ln)
                uvs = [(u0, v0), (u0, v1), (u1, v1), (u1, v0)]
                for i0, i1, i2 in ((0, 1, 2), (0, 2, 3)):
                    tris.append(struct.pack(
                        "<21f2I",
                        wc[i0][0], wc[i0][1], wc[i0][2],
                        wc[i1][0], wc[i1][1], wc[i1][2],
                        wc[i2][0], wc[i2][1], wc[i2][2],
                        uvs[i0][0], uvs[i0][1], uvs[i1][0], uvs[i1][1], uvs[i2][0], uvs[i2][1],
                        wn[0], wn[1], wn[2],
                        tint[0], tint[1], tint[2],
                        flags, fid,
                    ))
                fid += 1

    for M, frm, to, col, eflags in (extra_solid_boxes or []):
        R = M[:3, :3]
        t = M[:3, 3]
        for fn in FACE_NAMES:
            corners, ln = face_corners_and_normal(frm, to, fn)
            wc = [(R @ np.array(p) + t) * scale for p in corners]
            wn = R @ np.array(ln)
            for i0, i1, i2 in ((0, 1, 2), (0, 2, 3)):
                tris.append(struct.pack(
                    "<21f2I",
                    wc[i0][0], wc[i0][1], wc[i0][2],
                    wc[i1][0], wc[i1][1], wc[i1][2],
                    wc[i2][0], wc[i2][1], wc[i2][2],
                    0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                    wn[0], wn[1], wn[2],
                    col[0], col[1], col[2],
                    16 | eflags, fid,
                ))
            fid += 1
    return tris, mats


def anchor_matrix(model: dict, mats: dict[str, np.ndarray], anchor_name: str) -> np.ndarray:
    a = model["anchors"][anchor_name]
    Mb = mats[a["bone"]]
    p = np.array(a["pos"], dtype=np.float64)
    out = np.eye(4, dtype=np.float64)
    out[:3, :3] = Mb[:3, :3]
    out[:3, 3] = Mb[:3, :3] @ p + Mb[:3, 3]
    return out


def make_proxy_lantern(grip_mat: np.ndarray) -> list:
    """Simple solid-color proxy lantern (for held-item attachment check only, NOT part of model)."""
    # Hang straight down from grip point using grip world position (keeps lantern vertical).
    M = np.eye(4, dtype=np.float64)
    M[:3, 3] = grip_mat[:3, 3]
    iron = (0.36, 0.25, 0.16)
    brass = (0.72, 0.50, 0.22)
    glow = (1.0, 0.84, 0.36)
    return [
        (M, (-0.9, -1.2, -0.2), (0.9, 0.1, 0.2), iron, 0),
        (M, (-1.1, -1.9, -1.1), (1.1, -1.2, 1.1), brass, 0),
        (M, (-1.8, -2.5, -1.8), (1.8, -1.9, 1.8), iron, 0),
        (M, (-1.35, -5.2, -1.35), (1.35, -2.5, 1.35), glow, 4),
        (M, (-1.6, -5.2, -1.6), (-1.2, -2.5, -1.2), iron, 0),
        (M, (1.2, -5.2, -1.6), (1.6, -2.5, -1.2), iron, 0),
        (M, (-1.6, -5.2, 1.2), (-1.2, -2.5, 1.6), iron, 0),
        (M, (1.2, -5.2, 1.2), (1.6, -2.5, 1.6), iron, 0),
        (M, (-1.85, -5.9, -1.85), (1.85, -5.2, 1.85), iron, 0),
    ]


def make_proxy_sword(grip_mat: np.ndarray) -> list:
    """Simple solid-color proxy sword aligned with hand forward (-Z) for grip-check renders."""
    wood = (0.42, 0.26, 0.16)
    guard = (0.72, 0.56, 0.26)
    steel = (0.76, 0.80, 0.84)
    return [
        (grip_mat, (-0.3, -0.3, -1.2), (0.3, 0.3, 1.8), wood, 0),
        (grip_mat, (-0.45, -1.4, -1.7), (0.45, 1.4, -1.1), guard, 0),
        (grip_mat, (-0.22, -0.65, -9.8), (0.22, 0.65, -1.7), steel, 0),
        (grip_mat, (-0.18, -0.35, -11.0), (0.18, 0.35, -9.8), steel, 0),
    ]


@dataclass
class RenderJob:
    out_path: str | Path
    w: int
    h: int
    mode: int
    eye: tuple[float, float, float]
    target: tuple[float, float, float]
    fov_or_h: float
    proj: int = 1  # 0=ortho, 1=persp
    ssaa: int = 2
    up: tuple[float, float, float] = (0.0, 1.0, 0.0)
    bg_top: tuple[float, float, float] = (0.95, 0.92, 0.87)
    bg_bot: tuple[float, float, float] = (0.90, 0.86, 0.80)
    ground_shadow: int = 1
    light_yaw_deg: float = 0.0


def orbit_eye(target: tuple[float, float, float], dist: float, yaw_deg: float, pitch_deg: float) -> tuple[float, float, float]:
    """yaw=0 looks from -Z (front); yaw=+30 orbits toward +X (character's right / viewer's left, matching Aria-Trio!)."""
    yr = math.radians(yaw_deg)
    pr = math.radians(pitch_deg)
    cp = math.cos(pr)
    return (
        target[0] + dist * cp * math.sin(yr),
        target[1] + dist * math.sin(pr),
        target[2] - dist * cp * math.cos(yr),
    )


def run_render_batch(atlas_rgba: np.ndarray, tris: list[bytes], jobs: list[RenderJob]) -> None:
    bin_path = ensure_rasterizer()
    arr = np.ascontiguousarray(atlas_rgba, dtype=np.uint8)
    th, tw = arr.shape[:2]
    with tempfile.TemporaryDirectory(prefix="aria_w5_r_") as td:
        scene_p = Path(td) / "scene.bin"
        jobs_p = Path(td) / "jobs.txt"
        with open(scene_p, "wb") as f:
            f.write(struct.pack("<3I", 0x41524933, tw, th))
            f.write(arr.tobytes())
            f.write(struct.pack("<I", len(tris)))
            for tb in tris:
                f.write(tb)
        lines = []
        for j in jobs:
            op = Path(j.out_path)
            op.parent.mkdir(parents=True, exist_ok=True)
            lines.append(
                f"{op} {j.w} {j.h} {j.ssaa} {j.mode} {j.proj} {j.fov_or_h:.6f} "
                f"{j.eye[0]:.6f} {j.eye[1]:.6f} {j.eye[2]:.6f} "
                f"{j.target[0]:.6f} {j.target[1]:.6f} {j.target[2]:.6f} "
                f"{j.up[0]:.6f} {j.up[1]:.6f} {j.up[2]:.6f} "
                f"{j.bg_top[0]:.4f} {j.bg_top[1]:.4f} {j.bg_top[2]:.4f} "
                f"{j.bg_bot[0]:.4f} {j.bg_bot[1]:.4f} {j.bg_bot[2]:.4f} "
                f"{j.ground_shadow} {j.light_yaw_deg:.3f}"
            )
        jobs_p.write_text("\n".join(lines) + "\n", encoding="utf-8")
        subprocess.run([str(bin_path), str(scene_p), str(jobs_p)], check=True)


def render_java_quad_dump(dump_path: str | Path, atlas_path: str | Path, jobs: list[RenderJob]) -> int:
    """Renders quads dumped verbatim from Java VertexConsumer (after LivingEntityRenderer's upright transform).

    Text format: one quad per line:
      x0 y0 z0 u0 v0 x1 y1 z1 u1 v1 x2 y2 z2 u2 v2 x3 y3 z3 u3 v3 nx ny nz
    """
    atlas = read_png(atlas_path)
    tris: list[bytes] = []
    fid = 0
    for line in Path(dump_path).read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        vals = [float(x) for x in line.split()]
        if len(vals) != 23:
            raise ValueError(f"Expected 23 floats per quad, got {len(vals)}")
        pts = [(vals[i * 5], vals[i * 5 + 1], vals[i * 5 + 2]) for i in range(4)]
        uvs = [(vals[i * 5 + 3], vals[i * 5 + 4]) for i in range(4)]
        nx, ny, nz = vals[20], vals[21], vals[22]
        for i0, i1, i2 in ((0, 1, 2), (0, 2, 3)):
            tris.append(struct.pack(
                "<21f2I",
                *pts[i0], *pts[i1], *pts[i2],
                *uvs[i0], *uvs[i1], *uvs[i2],
                nx, ny, nz,
                0.8, 0.8, 0.8,
                1 | 2, fid,  # entityCutoutNoCull
            ))
        fid += 1
    run_render_batch(atlas, tris, jobs)
    return fid
