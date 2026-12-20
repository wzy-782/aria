"""Automated geometry, UV, winding, z-fighting, attachment, and pose-clipping validator."""
from __future__ import annotations

import base64
import hashlib
import json
from pathlib import Path
import numpy as np

from model_core import FACE_NAMES, face_corners_and_normal, rot_matrix_zyx
from png_io import read_png
from scene_render import _rot_about, compute_bone_matrices, load_bbmodel_and_meta


def _clip_poly_halfplane(poly: list[tuple[float, float]], a: tuple[float, float], b: tuple[float, float]) -> list[tuple[float, float]]:
    if not poly:
        return []
    ex, ey = b[0] - a[0], b[1] - a[1]
    def inside(p):
        return ex * (p[1] - a[1]) - ey * (p[0] - a[0]) >= -1e-9
    out = []
    n = len(poly)
    for i in range(n):
        cur = poly[i]
        nxt = poly[(i + 1) % n]
        ic, inx = inside(cur), inside(nxt)
        if ic:
            out.append(cur)
        if ic != inx:
            dx, dy = nxt[0] - cur[0], nxt[1] - cur[1]
            denom = ex * dy - ey * dx
            if abs(denom) > 1e-12:
                t = (ex * (a[1] - cur[1]) - ey * (a[0] - cur[0])) / denom
                out.append((cur[0] + t * dx, cur[1] + t * dy))
    return out


def _poly_area(poly: list[tuple[float, float]]) -> float:
    if len(poly) < 3:
        return 0.0
    s = 0.0
    for i in range(len(poly)):
        x0, y0 = poly[i]
        x1, y1 = poly[(i + 1) % len(poly)]
        s += x0 * y1 - x1 * y0
    return 0.5 * s


def _convex_overlap_area(p1: list[tuple[float, float]], p2: list[tuple[float, float]]) -> float:
    if _poly_area(p2) < 0:
        p2 = list(reversed(p2))
    cur = list(p1)
    for i in range(len(p2)):
        cur = _clip_poly_halfplane(cur, p2[i], p2[(i + 1) % len(p2)])
        if len(cur) < 3:
            return 0.0
    return abs(_poly_area(cur))


def _obb_sat_penetration(c1, R1, h1, c2, R2, h2) -> float:
    """Returns penetration depth (>0 overlapping, <=0 separated by at least -val) via 15-axis SAT."""
    d = c2 - c1
    axes = [R1[:, 0], R1[:, 1], R1[:, 2], R2[:, 0], R2[:, 1], R2[:, 2]]
    for i in range(3):
        for j in range(3):
            ax = np.cross(R1[:, i], R2[:, j])
            ln = float(np.linalg.norm(ax))
            if ln > 1e-5:
                axes.append(ax / ln)
    min_ov = 1e9
    for ax in axes:
        r1 = abs(float(ax @ R1[:, 0])) * h1[0] + abs(float(ax @ R1[:, 1])) * h1[1] + abs(float(ax @ R1[:, 2])) * h1[2]
        r2 = abs(float(ax @ R2[:, 0])) * h2[0] + abs(float(ax @ R2[:, 1])) * h2[1] + abs(float(ax @ R2[:, 2])) * h2[2]
        ov = r1 + r2 - abs(float(ax @ d))
        if ov < min_ov:
            min_ov = ov
    return min_ov


def _collect_obbs(model: dict, mats: dict[str, np.ndarray], vis: dict[str, bool]):
    obbs = []
    for bn in model["bone_order"]:
        if not vis[bn]:
            continue
        Mb = mats[bn]
        for c in model["bones"][bn]["cubes"]:
            rot = c["rot"]
            Mc = Mb @ _rot_about(c["origin"], tuple(rot)) if any(abs(a) > 1e-6 for a in rot) else Mb
            f = np.array(c["from"], dtype=np.float64)
            t = np.array(c["to"], dtype=np.float64)
            lc = 0.5 * (f + t)
            h = np.maximum(0.5 * (t - f), 1e-4)
            R = Mc[:3, :3]
            wc = R @ lc + Mc[:3, 3]
            rad = float(np.linalg.norm(h))
            obbs.append((c["name"], bn, wc, R, h, rad, c.get("uv_slot") is not None))
    return obbs


def validate(
    bbmodel_path: str | Path,
    runtime_json_path: str | Path,
    texture_path: str | Path,
    render_scale: float = 0.9375,
    poses: dict[str, dict] | None = None,
    clip_pairs: list[tuple[str, set[str], set[str]]] | None = None,
    coplanar_eps: float = 0.012,
    attach_tol: float = 0.14,
) -> dict:
    errors: list[str] = []
    warnings: list[str] = []

    bb_raw = Path(bbmodel_path).read_text(encoding="utf-8")
    rt_raw = Path(runtime_json_path).read_text(encoding="utf-8")
    for label, txt in (("bbmodel", bb_raw), ("runtime_json", rt_raw)):
        for bad in ("/" + "home/", "/" + "mnt/", "/" + "Users/", "C:\\Users\\"):
            if bad in txt:
                errors.append(f"{label} contains forbidden absolute path prefix")

    bb = json.loads(bb_raw)
    rt = json.loads(rt_raw)
    tex_bytes = Path(texture_path).read_bytes()
    tex_sha = hashlib.sha256(tex_bytes).hexdigest()
    atlas = read_png(texture_path)
    th, tw = atlas.shape[:2]

    # 1. Schema & embedded texture check
    if bb.get("meta", {}).get("format_version") != "4.10":
        errors.append("bbmodel format_version != 4.10")
    if bb.get("meta", {}).get("model_format") != "free":
        errors.append("bbmodel model_format != free")
    if bb.get("meta", {}).get("box_uv") is not False:
        errors.append("bbmodel box_uv != false")
    if (bb["resolution"]["width"], bb["resolution"]["height"]) != (tw, th):
        errors.append(f"bbmodel resolution mismatch vs PNG {tw}x{th}")
    if tuple(rt["texture_size"]) != (tw, th):
        errors.append(f"runtime texture_size mismatch vs PNG {tw}x{th}")
    src = bb["textures"][0].get("source", "")
    prefix = "data:image/png;base64,"
    if not src.startswith(prefix):
        errors.append("bbmodel texture missing embedded PNG data URI")
    else:
        emb = base64.b64decode(src[len(prefix):])
        if hashlib.sha256(emb).hexdigest() != tex_sha:
            errors.append("bbmodel embedded PNG SHA-256 differs from texture file")

    # 2. Outliner UUID uniqueness & 1-to-1 parity with runtime JSON
    elem_uuids = [e["uuid"] for e in bb["elements"]]
    if len(elem_uuids) != len(set(elem_uuids)):
        errors.append("Duplicate element UUID in bbmodel")
    seen_uuids: list[str] = []
    def walk_u(n):
        for ch in n.get("children", []):
            if isinstance(ch, str):
                seen_uuids.append(ch)
            else:
                walk_u(ch)
    for r in bb["outliner"]:
        walk_u(r)
    if sorted(seen_uuids) != sorted(elem_uuids):
        errors.append("bbmodel outliner does not reference every element exactly once")

    model = load_bbmodel_and_meta(bbmodel_path, runtime_json_path)
    rt_cubes = {c["name"]: c for b in rt["bones"] for c in b.get("cubes", [])}
    bb_cubes = {e["name"]: e for e in bb["elements"]}
    if set(rt_cubes.keys()) != set(bb_cubes.keys()):
        errors.append(f"Cube set mismatch bbmodel ({len(bb_cubes)}) vs runtime ({len(rt_cubes)})")
    else:
        for name, rc in rt_cubes.items():
            bc = bb_cubes[name]
            if rc["from"] != bc["from"] or rc["to"] != bc["to"]:
                errors.append(f"Cube bounds mismatch on {name}")
            if rc.get("rot", [0, 0, 0]) != bc.get("rotation", [0, 0, 0]):
                errors.append(f"Cube rotation mismatch on {name}")
            bf = {fn: fd["uv"] for fn, fd in bc["faces"].items() if fd.get("texture") is not None}
            if rc["faces"] != bf:
                errors.append(f"Cube face UVs mismatch on {name}")

    # 3. Alpha & UV overlap check (including expression UV slots)
    alpha = atlas[:, :, 3]
    semi = int(np.sum((alpha != 0) & (alpha != 255)))
    if semi > 0:
        errors.append(f"Texture has {semi} non-binary alpha texels")

    owner = np.full((th, tw), -1, dtype=np.int32)
    owner_names: list[str] = []
    uv_overlaps: list[str] = []
    opaque_holes = 0
    used_texels = 0
    total_quads = 0
    solid_cubes = 0
    plane_cubes = 0
    min_dim = 1e9
    sub_quarter: list[str] = []
    face_res = None
    ppu_samples = []

    def claim_rect(label: str, rect: list[int], require_opaque: bool) -> None:
        nonlocal used_texels, opaque_holes
        u0, v0, u1, v1 = rect
        if not (0 <= u0 < u1 <= tw and 0 <= v0 < v1 <= th):
            errors.append(f"UV OOB/degenerate on {label}: {rect}")
            return
        sub = owner[v0:v1, u0:u1]
        if np.any(sub != -1):
            first = int(sub[sub != -1][0])
            uv_overlaps.append(f"{label} overlaps {owner_names[first]}")
        else:
            oid = len(owner_names)
            owner_names.append(label)
            owner[v0:v1, u0:u1] = oid
            used_texels += (u1 - u0) * (v1 - v0)
        if require_opaque:
            holes = int(np.sum(alpha[v0:v1, u0:u1] != 255))
            if holes:
                opaque_holes += holes
                if opaque_holes <= 20:
                    errors.append(f"Transparent texel ({holes}) in opaque face {label}")

    slot_default_rects: set[tuple[int, int, int, int]] = set()
    for bn in model["bone_order"]:
        for c in model["bones"][bn]["cubes"]:
            dx, dy, dz = (c["to"][i] - c["from"][i] for i in range(3))
            if min(dx, dy, dz) <= 1e-5:
                plane_cubes += 1
            else:
                solid_cubes += 1
                md = min(dx, dy, dz)
                min_dim = min(min_dim, md)
                if md < 0.249:
                    sub_quarter.append(f"{c['name']}({md:.2f})")
            for fn, uv in c["faces"].items():
                total_quads += 1
                claim_rect(f"{c['name']}:{fn}", uv, require_opaque=not c.get("cutout", False))
                if c.get("uv_slot"):
                    slot_default_rects.add(tuple(uv))
                if c["name"] == "head_core" and fn == "north":
                    face_res = [uv[2] - uv[0], uv[3] - uv[1]]
                elif not c.get("uv_slot"):
                    fw = dx if fn in ("north", "south", "up", "down") else dz
                    if fw >= 1.0:
                        ppu_samples.append((uv[2] - uv[0]) / fw)

    seen_expr_rects = set(slot_default_rects)
    for ename, ed in model.get("expressions", {}).items():
        for slot, rect in ed.get("uv_slots", {}).items():
            tr = tuple(rect)
            if tr in seen_expr_rects:
                continue  # intentional reuse of default or shared expression sprite
            seen_expr_rects.add(tr)
            claim_rect(f"expr:{ename}:{slot}", rect, require_opaque=False)

    if uv_overlaps:
        errors.append(f"{len(uv_overlaps)} UV overlaps (first: {uv_overlaps[:5]})")

    # 4. Winding, bounding box, and coplanar z-fighting on default-visible rest pose
    mats, vis, _ = compute_bone_matrices(model)
    bmin = np.array([1e9, 1e9, 1e9])
    bmax = np.array([-1e9, -1e9, -1e9])
    inverted = 0
    vis_quads = 0
    quads = []  # (name, fn, wn, d, wc, qmin, qmax, is_overlay)
    for bn in model["bone_order"]:
        if not vis[bn]:
            continue
        Mb = mats[bn]
        for c in model["bones"][bn]["cubes"]:
            rot = c["rot"]
            Mc = Mb @ _rot_about(c["origin"], tuple(rot)) if any(abs(a) > 1e-6 for a in rot) else Mb
            R, t = Mc[:3, :3], Mc[:3, 3]
            for fn in c["faces"]:
                vis_quads += 1
                corners, ln = face_corners_and_normal(tuple(c["from"]), tuple(c["to"]), fn)
                wc = np.array([R @ np.array(p) + t for p in corners])
                wn = R @ np.array(ln)
                wn = wn / np.linalg.norm(wn)
                g = np.cross(wc[1] - wc[0], wc[2] - wc[0])
                if float(g @ wn) <= 0.0:
                    inverted += 1
                qmin = wc.min(axis=0)
                qmax = wc.max(axis=0)
                bmin = np.minimum(bmin, qmin)
                bmax = np.maximum(bmax, qmax)
                quads.append((c["name"], fn, wn, float(wn @ wc[0]), wc, qmin, qmax, c.get("uv_slot") is not None))

    if inverted:
        errors.append(f"{inverted} inverted (non-CCW) quads")
    if abs(float(bmin[1])) > 0.02:
        warnings.append(f"Feet minY = {bmin[1]:.4f} (expected 0.0)")

    # Fast coplanar same-facing overlap check
    zfight_pairs: list[str] = []
    nq = len(quads)
    qmins = np.array([q[5] for q in quads])
    qmaxs = np.array([q[6] for q in quads])
    qns = np.array([q[2] for q in quads])
    qds = np.array([q[3] for q in quads])
    for i in range(nq):
        if i + 1 >= nq:
            break
        # Vectorized candidate filter
        dots = qns[i + 1:] @ qns[i]
        mask = (dots > 0.9995) & (np.abs(qds[i + 1:] - qds[i]) < coplanar_eps)
        if not np.any(mask):
            continue
        mask &= np.all(qmins[i + 1:] <= qmaxs[i] + coplanar_eps, axis=1)
        mask &= np.all(qmaxs[i + 1:] >= qmins[i] - coplanar_eps, axis=1)
        idxs = np.nonzero(mask)[0] + (i + 1)
        if len(idxs) == 0:
            continue
        n = qns[i]
        ref = np.array([0.0, 1.0, 0.0]) if abs(n[1]) < 0.9 else np.array([1.0, 0.0, 0.0])
        uax = np.cross(ref, n); uax /= np.linalg.norm(uax)
        vax = np.cross(n, uax)
        p1 = [(float(p @ uax), float(p @ vax)) for p in quads[i][4]]
        for j in idxs:
            if quads[i][0] == quads[j][0]:
                continue
            p2 = [(float(p @ uax), float(p @ vax)) for p in quads[j][4]]
            area = _convex_overlap_area(p1, p2)
            if area > 0.005:
                zfight_pairs.append(f"{quads[i][0]}.{quads[i][1]} <-> {quads[j][0]}.{quads[j][1]} (area={area:.3f})")
    if zfight_pairs:
        warnings.append(f"{len(zfight_pairs)} coplanar same-facing overlaps (potential z-fighting)")

    # 5. Detached-part connectivity check (visible cubes)
    obbs = _collect_obbs(model, mats, vis)
    no = len(obbs)
    parent_uf = list(range(no))
    def find(x):
        while parent_uf[x] != x:
            parent_uf[x] = parent_uf[parent_uf[x]]
            x = parent_uf[x]
        return x
    def union(a, b):
        ra, rb = find(a), find(b)
        if ra != rb:
            parent_uf[ra] = rb
    for i in range(no):
        _, _, c1, R1, h1, r1, _ = obbs[i]
        for j in range(i + 1, no):
            if find(i) == find(j):
                continue
            _, _, c2, R2, h2, r2, _ = obbs[j]
            if float(np.linalg.norm(c1 - c2)) > r1 + r2 + attach_tol:
                continue
            if _obb_sat_penetration(c1, R1, h1, c2, R2, h2) >= -attach_tol:
                union(i, j)
    comps: dict[int, list[str]] = {}
    for i in range(no):
        comps.setdefault(find(i), []).append(obbs[i][0])
    detached: list[list[str]] = []
    if len(comps) > 1:
        ordered = sorted(comps.values(), key=len, reverse=True)
        detached = ordered[1:]
        errors.append(f"{len(detached)} detached component(s): {[c[:5] for c in detached[:6]]}")

    # 6. Pose clipping audit
    pose_clips: dict[str, dict[str, float]] = {}
    if poses and clip_pairs:
        for pname, pspec in poses.items():
            pmats, pvis, _ = compute_bone_matrices(model, pspec.get("bones"), pspec.get("vis"))
            pobbs = _collect_obbs(model, pmats, pvis)
            by_bone: dict[str, list] = {}
            for o in pobbs:
                if not o[6]:
                    by_bone.setdefault(o[1], []).append(o)
            hits: dict[str, float] = {}
            for label, set_a, set_b in clip_pairs:
                la = [o for bn in set_a for o in by_bone.get(bn, [])]
                lb = [o for bn in set_b for o in by_bone.get(bn, [])]
                max_pen = 0.0
                for oa in la:
                    for ob in lb:
                        if float(np.linalg.norm(oa[2] - ob[2])) > oa[5] + ob[5]:
                            continue
                        pen = _obb_sat_penetration(oa[2], oa[3], oa[4], ob[2], ob[3], ob[4])
                        if pen > max_pen:
                            max_pen = pen
                if max_pen > 0.05:
                    hits[label] = round(max_pen, 3)
            pose_clips[pname] = hits

    med_ppu = float(np.median(ppu_samples)) if ppu_samples else 0.0
    return {
        "passed": len(errors) == 0,
        "errors": errors,
        "warnings": warnings,
        "stats": {
            "total_elements": solid_cubes + plane_cubes,
            "solid_cuboids": solid_cubes,
            "overlay_planes": plane_cubes,
            "bones": len(model["bone_order"]),
            "total_quads": total_quads,
            "total_triangles": total_quads * 2,
            "visible_rest_quads": vis_quads,
            "visible_rest_triangles": vis_quads * 2,
            "texture_size": [tw, th],
            "texture_sha256": tex_sha,
            "texture_bytes": len(tex_bytes),
            "runtime_json_bytes": len(rt_raw.encode("utf-8")),
            "bbmodel_bytes": len(bb_raw.encode("utf-8")),
            "used_uv_texels": used_texels,
            "uv_utilization_pct": round(100.0 * used_texels / (tw * th), 2),
            "uv_overlaps": len(uv_overlaps),
            "median_px_per_block": round(med_ppu * 16.0, 1),
            "face_resolution_px": face_res,
            "min_solid_dim_u": round(min_dim, 3),
            "sub_025_count": len(sub_quarter),
            "inverted_quads": inverted,
            "coplanar_overlaps": len(zfight_pairs),
            "detached_components": len(detached),
            "expressions": len(model.get("expressions", {})),
            "bounds_min_u": [round(float(v), 3) for v in bmin],
            "bounds_max_u": [round(float(v), 3) for v in bmax],
            "height_blocks_scaled": round(float(bmax[1] - bmin[1]) / 16.0 * render_scale, 3),
        },
        "zfight_sample": zfight_pairs[:25],
        "sub_025_sample": sub_quarter[:20],
        "detached": detached[:10],
        "pose_clips": pose_clips,
    }
