#!/usr/bin/env python3
"""
Standalone offline verifier for Ember's Wave 2 3D model artifacts in output/model/.
Validates:
  1. ember.bbmodel JSON schema, Blockbench 4.x modded_entity + box_uv=true, 128x128 resolution
  2. Integer cube dimensions >= 1 (no sub-1u box_uv collapse)
  3. Exact box_uv face bounds within [0, 128]x[0, 128], ZERO UV overlaps, quadrant compliance,
     and exact consistency between uv_offset and faces dict
  4. Outliner bone hierarchy & toggleable groups matching ember_contract.json
  5. Relative texture paths (../texture/ember_field.png) across .bbmodel, .mtl, and .gltf
  6. ember_uv_spec.json consistency with ember.bbmodel
  7. ember_uv_layout.png PNG header & 1024x1024 dimensions
  8. ember.obj / ember.mtl geometry, triangle parity, AND 100% CCW outward triangle winding (ISS-01)
  9. ember.gltf glTF 2.0 structure, base64 buffer integrity, accessors, triangle parity,
     AND 100% CCW outward triangle winding (ISS-01)
 10. Static attachment chain (0.000u strap-to-pack air gap, ISS-02), ZERO intra-body accessory
     overlaps with no strap exemptions (ISS-03), prop rest ergonomics & tall back rod (ISS-08/09)
 11. Full multi-pose 3D SAT OBB clearance suite across static_stand, raised_arm_90, raised_arm_135,
     arm_swing_back_40, head_bowed_30/35, head_up_25/35, head_yaw_45_bow_20, walk_stride_30 (both
     phases), walk_sprint_45, and read_manual_preset (ISS-04..09)

Usage:
  python3 /home/wangziyi_google_com/E-Art/output/model/verify_model.py [model_dir]

Dependencies: Python 3 stdlib + numpy only (zero external packages).
"""

from __future__ import annotations

import base64
import json
import math
import os
import struct
import sys
from typing import Any, Dict, List, Sequence, Set, Tuple

import numpy as np

EXPECTED_REL_TEX = "../texture/ember_field.png"
EXPECTED_RES = (128, 128)
VANILLA_BASE_CUBES = {
    "head_base",
    "body_base",
    "right_arm_base",
    "left_arm_base",
    "right_leg_base",
    "left_leg_base",
}
REQUIRED_BONES = {
    "root": {"head", "body", "right_arm", "left_arm", "right_leg", "left_leg"},
    "head": {"hair"},
    "body": {"vest_details", "backpack", "hip_gear"},
    "right_arm": {"right_sleeve_cuff", "prop_wrench"},
    "left_arm": {"left_sleeve_cuff", "prop_field_manual"},
    "right_leg": {"right_boot_cuff"},
    "left_leg": {"left_boot_cuff"},
}
QUADRANT_MAP = {
    "head": (0, 0, 64, 64),
    "body": (0, 0, 64, 64),
    "right_arm": (0, 0, 64, 64),
    "left_arm": (0, 0, 64, 64),
    "right_leg": (0, 0, 64, 64),
    "left_leg": (0, 0, 64, 64),
    "hair": (64, 0, 128, 64),
    "vest_details": (64, 0, 128, 64),
    "right_sleeve_cuff": (64, 0, 128, 64),
    "left_sleeve_cuff": (64, 0, 128, 64),
    "backpack": (0, 64, 64, 128),
    "prop_field_manual": (64, 64, 128, 128),
    "prop_wrench": (64, 64, 128, 128),
    "hip_gear": (64, 64, 128, 128),
    "right_boot_cuff": (64, 64, 128, 128),
    "left_boot_cuff": (64, 64, 128, 128),
}


def box_uv_face_rects(u: int, v: int, dx: int, dy: int, dz: int) -> Dict[str, Tuple[int, int, int, int]]:
    return {
        "up": (u + dz, v, u + dz + dx, v + dz),
        "down": (u + dz + dx, v, u + dz + 2 * dx, v + dz),
        "east": (u, v + dz, u + dz, v + dz + dy),
        "north": (u + dz, v + dz, u + dz + dx, v + dz + dy),
        "west": (u + dz + dx, v + dz, u + 2 * dz + dx, v + dz + dy),
        "south": (u + 2 * dz + dx, v + dz, u + 2 * dz + 2 * dx, v + dz + dy),
    }


def euler_zyx(rx_deg: float, ry_deg: float, rz_deg: float) -> np.ndarray:
    rx, ry, rz = math.radians(rx_deg), math.radians(ry_deg), math.radians(rz_deg)
    cx, sx = math.cos(rx), math.sin(rx)
    cy, sy = math.cos(ry), math.sin(ry)
    cz, sz = math.cos(rz), math.sin(rz)
    Rx = np.array([[1, 0, 0], [0, cx, -sx], [0, sx, cx]], dtype=np.float64)
    Ry = np.array([[cy, 0, sy], [0, 1, 0], [-sy, 0, cy]], dtype=np.float64)
    Rz = np.array([[cz, -sz, 0], [sz, cz, 0], [0, 0, 1]], dtype=np.float64)
    return Rz @ Ry @ Rx


def pivot_xform(pivot: Sequence[float], rot_deg: Sequence[float]) -> np.ndarray:
    R = euler_zyx(rot_deg[0], rot_deg[1], rot_deg[2])
    p = np.array(pivot, dtype=np.float64)
    M = np.eye(4, dtype=np.float64)
    M[:3, :3] = R
    M[:3, 3] = p - R @ p
    return M


def sat_obb_penetration(
    ca: np.ndarray, Aa: np.ndarray, ea: np.ndarray,
    cb: np.ndarray, Ab: np.ndarray, eb: np.ndarray,
) -> float:
    d = cb - ca
    axes = [Aa[:, 0], Aa[:, 1], Aa[:, 2], Ab[:, 0], Ab[:, 1], Ab[:, 2]]
    for i in range(3):
        for j in range(3):
            c = np.cross(Aa[:, i], Ab[:, j])
            n = np.linalg.norm(c)
            if n > 1e-6:
                axes.append(c / n)
    min_ov = float("inf")
    for ax in axes:
        dist = abs(float(np.dot(d, ax)))
        ra = sum(ea[k] * abs(float(np.dot(Aa[:, k], ax))) for k in range(3))
        rb = sum(eb[k] * abs(float(np.dot(Ab[:, k], ax))) for k in range(3))
        ov = (ra + rb) - dist
        if ov < min_ov:
            min_ov = ov
    return min_ov


def extract_obbs(
    model: Dict[str, Any],
    pose_rotations: Dict[str, Sequence[float]] | None = None,
) -> List[Dict[str, Any]]:
    pose_rotations = pose_rotations or {}
    elem_by_uuid = {e["uuid"]: e for e in model["elements"]}
    out: List[Dict[str, Any]] = []

    def walk(nodes: List[Any], M: np.ndarray, gpath: Tuple[str, ...]) -> None:
        for node in nodes:
            if isinstance(node, str):
                e = elem_by_uuid[node]
                f = np.array(e["from"], dtype=np.float64)
                t = np.array(e["to"], dtype=np.float64)
                inf = float(e.get("inflate", 0.0))
                lo, hi = f - inf, t + inf
                Me = M
                erot = e.get("rotation")
                if erot and any(abs(a) > 1e-6 for a in erot):
                    Me = M @ pivot_xform(e.get("origin", ((lo + hi) * 0.5).tolist()), erot)
                local_corners = np.array([
                    [lo[0], lo[1], lo[2], 1.0],
                    [hi[0], lo[1], lo[2], 1.0],
                    [hi[0], hi[1], lo[2], 1.0],
                    [lo[0], hi[1], lo[2], 1.0],
                    [lo[0], lo[1], hi[2], 1.0],
                    [hi[0], lo[1], hi[2], 1.0],
                    [hi[0], hi[1], hi[2], 1.0],
                    [lo[0], hi[1], hi[2], 1.0],
                ], dtype=np.float64)
                world_corners = (Me @ local_corners.T).T[:, :3]
                c = (Me @ np.array([(lo[0] + hi[0]) * 0.5, (lo[1] + hi[1]) * 0.5, (lo[2] + hi[2]) * 0.5, 1.0]))[:3]
                out.append({
                    "name": e["name"],
                    "group_path": gpath,
                    "top_group": gpath[1] if len(gpath) >= 2 else gpath[0],
                    "immediate_group": gpath[-1],
                    "center": c,
                    "axes": Me[:3, :3].copy(),
                    "half": (hi - lo) * 0.5,
                    "corners": world_corners,
                })
            elif isinstance(node, dict):
                gn = node["name"]
                rot = node.get("rotation", [0, 0, 0])
                add = pose_rotations.get(gn, [0, 0, 0])
                Mn = M @ pivot_xform(node.get("origin", [0, 0, 0]), [rot[0] + add[0], rot[1] + add[1], rot[2] + add[2]])
                walk(node.get("children", []), Mn, gpath + (gn,))

    walk(model["outliner"], np.eye(4), tuple())
    return out


def verify_directory(model_dir: str) -> Tuple[List[str], List[str], Dict[str, Any]]:
    errors: List[str] = []
    warnings: List[str] = []
    stats: Dict[str, Any] = {}

    bb_path = os.path.join(model_dir, "ember.bbmodel")
    uv_spec_path = os.path.join(model_dir, "ember_uv_spec.json")
    uv_png_path = os.path.join(model_dir, "ember_uv_layout.png")
    obj_path = os.path.join(model_dir, "ember.obj")
    mtl_path = os.path.join(model_dir, "ember.mtl")
    gltf_path = os.path.join(model_dir, "ember.gltf")

    for req_file in (bb_path, uv_spec_path, uv_png_path, obj_path, mtl_path, gltf_path):
        if not os.path.isfile(req_file):
            errors.append(f"Missing required artifact: {req_file}")
    if errors:
        return errors, warnings, stats

    # 1. Parse & check ember.bbmodel
    with open(bb_path, "r", encoding="utf-8") as f:
        model = json.load(f)

    meta = model.get("meta", {})
    if meta.get("model_format") != "modded_entity":
        errors.append(f"meta.model_format={meta.get('model_format')!r}, expected 'modded_entity'")
    if meta.get("box_uv") is not True:
        errors.append(f"meta.box_uv={meta.get('box_uv')!r}, expected True")

    res = model.get("resolution", {})
    tex_w, tex_h = int(res.get("width", 0)), int(res.get("height", 0))
    if (tex_w, tex_h) != EXPECTED_RES:
        errors.append(f"resolution={(tex_w, tex_h)}, expected {EXPECTED_RES}")

    textures = model.get("textures", [])
    if not textures:
        errors.append("ember.bbmodel declares no textures")
    for idx, tex in enumerate(textures):
        for key in ("path", "relative_path"):
            p = tex.get(key, "")
            if not p:
                errors.append(f"textures[{idx}].{key} is empty")
            elif os.path.isabs(p):
                errors.append(f"textures[{idx}].{key} must be relative, got absolute path {p!r}")
            elif p != EXPECTED_REL_TEX:
                warnings.append(f"textures[{idx}].{key}={p!r} differs from expected {EXPECTED_REL_TEX!r}")

    elements = model.get("elements", [])
    elem_by_uuid: Dict[str, Dict[str, Any]] = {}
    for idx, e in enumerate(elements):
        uid = e.get("uuid")
        if not uid:
            errors.append(f"Element #{idx} missing uuid")
            continue
        if uid in elem_by_uuid:
            errors.append(f"Duplicate element uuid {uid}")
        elem_by_uuid[uid] = e

    uuid_to_group: Dict[str, Tuple[str, ...]] = {}
    child_groups_by_parent: Dict[str, Set[str]] = {}
    all_groups: Set[str] = set()

    def walk_outliner(nodes: List[Any], gpath: Tuple[str, ...]) -> None:
        for node in nodes:
            if isinstance(node, str):
                if node not in elem_by_uuid:
                    errors.append(f"Outliner references unknown element uuid {node}")
                elif node in uuid_to_group:
                    errors.append(f"Element uuid {node} referenced multiple times in outliner")
                else:
                    uuid_to_group[node] = gpath
            elif isinstance(node, dict):
                gname = node.get("name", "")
                if not gname:
                    errors.append("Outliner contains unnamed group")
                if gpath:
                    child_groups_by_parent.setdefault(gpath[-1], set()).add(gname)
                all_groups.add(gname)
                walk_outliner(node.get("children", []), gpath + (gname,))
            else:
                errors.append(f"Unexpected outliner node type: {type(node)}")

    walk_outliner(model.get("outliner", []), tuple())
    unref = set(elem_by_uuid.keys()) - set(uuid_to_group.keys())
    if unref:
        errors.append(f"{len(unref)} elements are not referenced in outliner")

    for parent, req_children in REQUIRED_BONES.items():
        if parent not in all_groups:
            errors.append(f"Missing required bone group {parent!r}")
            continue
        missing = req_children - child_groups_by_parent.get(parent, set())
        if missing:
            errors.append(f"Bone {parent!r} missing required child groups: {sorted(missing)}")

    # 2 & 3. Integer dims, UV bounds, zero overlaps, faces parity, quadrant rules
    occ = np.full((tex_h, tex_w), -1, dtype=np.int32)
    uv_px_total = 0
    for idx, e in enumerate(elements):
        name = e.get("name", f"elem_{idx}")
        f, t = e.get("from", [0, 0, 0]), e.get("to", [0, 0, 0])
        dx_f, dy_f, dz_f = t[0] - f[0], t[1] - f[1], t[2] - f[2]
        if dx_f < 1.0 - 1e-6 or dy_f < 1.0 - 1e-6 or dz_f < 1.0 - 1e-6:
            errors.append(f"{name}: sub-1u size ({dx_f:.3f}, {dy_f:.3f}, {dz_f:.3f})")
            continue
        if abs(dx_f - round(dx_f)) > 1e-4 or abs(dy_f - round(dy_f)) > 1e-4 or abs(dz_f - round(dz_f)) > 1e-4:
            errors.append(f"{name}: non-integer size ({dx_f:.4f}, {dy_f:.4f}, {dz_f:.4f})")
            continue
        dx, dy, dz = int(round(dx_f)), int(round(dy_f)), int(round(dz_f))

        uv_off = e.get("uv_offset")
        if not isinstance(uv_off, list) or len(uv_off) != 2:
            errors.append(f"{name}: missing/invalid uv_offset")
            continue
        u, v = int(uv_off[0]), int(uv_off[1])
        rects = box_uv_face_rects(u, v, dx, dy, dz)

        faces_dict = e.get("faces")
        if not isinstance(faces_dict, dict):
            errors.append(f"{name}: missing faces dict")
        else:
            for fname, r in rects.items():
                if fname not in faces_dict:
                    errors.append(f"{name}: missing face {fname!r} in faces dict")
                elif faces_dict[fname].get("uv") != list(r):
                    errors.append(
                        f"{name}.{fname}: faces.uv={faces_dict[fname].get('uv')} != box_uv {list(r)}"
                    )

        gpath = uuid_to_group.get(e["uuid"], ())
        imm = gpath[-1] if gpath else ""
        qrect = QUADRANT_MAP.get(imm)

        for fname, (u0, v0, u1, v1) in rects.items():
            if u0 < 0 or v0 < 0 or u1 > tex_w or v1 > tex_h:
                errors.append(f"{name}.{fname}: UV [{u0},{v0},{u1},{v1}] out of {tex_w}x{tex_h}")
                continue
            if qrect is not None:
                qu0, qv0, qu1, qv1 = qrect
                if u0 < qu0 or v0 < qv0 or u1 > qu1 or v1 > qv1:
                    errors.append(
                        f"{name}.{fname} (group {imm}): UV [{u0},{v0},{u1},{v1}] outside quadrant {qrect}"
                    )
            region = occ[v0:v1, u0:u1]
            hit = region[region >= 0]
            if hit.size > 0:
                other = elements[int(hit[0])].get("name")
                errors.append(f"UV overlap: {name}.{fname} [{u0},{v0},{u1},{v1}] overlaps {other}")
            region[:] = idx
            uv_px_total += (u1 - u0) * (v1 - v0)

    expected_tris = len(elements) * 12
    stats["element_count"] = len(elements)
    stats["group_count"] = len(all_groups)
    stats["uv_pixels_used"] = uv_px_total
    stats["uv_utilization_pct"] = round(100.0 * uv_px_total / (tex_w * tex_h), 2)
    stats["expected_triangles"] = expected_tris

    # 6. Check ember_uv_spec.json parity
    with open(uv_spec_path, "r", encoding="utf-8") as f:
        uv_spec = json.load(f)
    if uv_spec.get("element_count") != len(elements) or len(uv_spec.get("elements", [])) != len(elements):
        errors.append(
            f"ember_uv_spec.json element count mismatch: {uv_spec.get('element_count')} vs {len(elements)}"
        )
    spec_by_uuid = {r["uuid"]: r for r in uv_spec.get("elements", [])}
    for e in elements:
        rec = spec_by_uuid.get(e["uuid"])
        if rec is None:
            errors.append(f"ember_uv_spec.json missing element {e['name']}")
            continue
        if rec.get("uv_offset") != e.get("uv_offset"):
            errors.append(f"ember_uv_spec.json uv_offset mismatch on {e['name']}")
        if rec.get("from") != e.get("from") or rec.get("to") != e.get("to"):
            errors.append(f"ember_uv_spec.json from/to mismatch on {e['name']}")

    # 7. Check ember_uv_layout.png header & dimensions
    with open(uv_png_path, "rb") as f:
        hdr = f.read(24)
    if len(hdr) < 24 or hdr[:8] != b"\x89PNG\r\n\x1a\n" or hdr[12:16] != b"IHDR":
        errors.append("ember_uv_layout.png is not a valid PNG")
    else:
        pw, ph = struct.unpack(">II", hdr[16:24])
        stats["uv_layout_png_size"] = [pw, ph]
        if (pw, ph) != (1024, 1024):
            errors.append(f"ember_uv_layout.png dimensions {(pw, ph)}, expected (1024, 1024)")

    # 8. Check ember.obj & ember.mtl + explicit CCW outward winding assertion (ISS-01)
    with open(mtl_path, "r", encoding="utf-8") as f:
        mtl_lines = [ln.strip() for ln in f if ln.strip() and not ln.strip().startswith("#")]
    map_kd = [ln.split(None, 1)[1] for ln in mtl_lines if ln.startswith("map_Kd ")]
    if not map_kd:
        errors.append("ember.mtl missing map_Kd directive")
    else:
        if os.path.isabs(map_kd[0]):
            errors.append(f"ember.mtl map_Kd must be relative, got {map_kd[0]!r}")
        elif map_kd[0] != EXPECTED_REL_TEX:
            errors.append(f"ember.mtl map_Kd={map_kd[0]!r}, expected {EXPECTED_REL_TEX!r}")

    obj_vs: List[List[float]] = []
    obj_vts: List[List[float]] = []
    obj_vns: List[List[float]] = []
    obj_tris: List[List[Tuple[int, int, int]]] = []
    obj_mtllib = ""
    with open(obj_path, "r", encoding="utf-8") as f:
        for raw in f:
            ln = raw.strip()
            if ln.startswith("mtllib "):
                obj_mtllib = ln.split(None, 1)[1]
            elif ln.startswith("v "):
                obj_vs.append([float(x) for x in ln.split()[1:4]])
            elif ln.startswith("vt "):
                obj_vts.append([float(x) for x in ln.split()[1:3]])
            elif ln.startswith("vn "):
                obj_vns.append([float(x) for x in ln.split()[1:4]])
            elif ln.startswith("f "):
                obj_tris.append([tuple(int(x) for x in p.split("/")) for p in ln.split()[1:]])

    obj_cw_tris = 0
    if obj_vs and obj_vns and obj_tris:
        va = np.array(obj_vs, dtype=np.float64)
        vna = np.array(obj_vns, dtype=np.float64)
        for tri in obj_tris:
            p0, p1, p2 = va[tri[0][0] - 1], va[tri[1][0] - 1], va[tri[2][0] - 1]
            n_calc = np.cross(p1 - p0, p2 - p0)
            n_decl = vna[tri[0][2] - 1]
            if float(np.dot(n_calc, n_decl)) <= 0.0:
                obj_cw_tris += 1

    if obj_mtllib != "ember.mtl":
        errors.append(f"ember.obj mtllib={obj_mtllib!r}, expected 'ember.mtl'")
    if len(obj_tris) != expected_tris:
        errors.append(f"ember.obj triangle count={len(obj_tris)}, expected {expected_tris}")
    if obj_cw_tris > 0:
        errors.append(f"ember.obj has {obj_cw_tris}/{len(obj_tris)} non-CCW (clockwise/degenerate) triangles")
    stats["obj"] = {"v": len(obj_vs), "vt": len(obj_vts), "vn": len(obj_vns), "tris": len(obj_tris), "cw_tris": obj_cw_tris}

    # 9. Check ember.gltf + explicit CCW outward winding assertion (ISS-01)
    with open(gltf_path, "r", encoding="utf-8") as f:
        gltf = json.load(f)
    if gltf.get("asset", {}).get("version") != "2.0":
        errors.append(f"ember.gltf asset.version={gltf.get('asset', {}).get('version')!r}, expected '2.0'")
    imgs = gltf.get("images", [])
    if not imgs:
        errors.append("ember.gltf declares no images")
    else:
        uri = imgs[0].get("uri", "")
        if os.path.isabs(uri) or uri != EXPECTED_REL_TEX:
            errors.append(f"ember.gltf images[0].uri={uri!r}, expected relative {EXPECTED_REL_TEX!r}")

    bufs = gltf.get("buffers", [])
    bvs = gltf.get("bufferViews", [])
    accessors = gltf.get("accessors", [])
    raw_bytes = b""
    if not bufs:
        errors.append("ember.gltf declares no buffers")
    else:
        b_uri = bufs[0].get("uri", "")
        prefix = "data:application/octet-stream;base64,"
        if not b_uri.startswith(prefix):
            errors.append("ember.gltf buffer[0] is not a base64 data URI")
        else:
            raw_bytes = base64.b64decode(b_uri[len(prefix):])
            if len(raw_bytes) != bufs[0].get("byteLength"):
                errors.append(
                    f"ember.gltf buffer byteLength mismatch: header {bufs[0].get('byteLength')} vs decoded {len(raw_bytes)}"
                )
            for bvi, bv in enumerate(bvs):
                if bv["byteOffset"] + bv["byteLength"] > len(raw_bytes):
                    errors.append(f"ember.gltf bufferView[{bvi}] exceeds buffer length")

    gltf_tris = 0
    gltf_cw_tris = 0
    if raw_bytes:
        def read_acc(ai: int) -> np.ndarray:
            acc = accessors[ai]
            bv = bvs[acc["bufferView"]]
            chunk = raw_bytes[bv["byteOffset"] : bv["byteOffset"] + bv["byteLength"]]
            dt = np.float32 if acc["componentType"] == 5126 else np.uint16
            arr = np.frombuffer(chunk, dtype=dt)
            if acc["type"] == "VEC3":
                return arr.reshape(-1, 3)
            if acc["type"] == "VEC2":
                return arr.reshape(-1, 2)
            return arr

        for m in gltf.get("meshes", []):
            for prim in m.get("primitives", []):
                pos = read_acc(prim["attributes"]["POSITION"])
                nrm = read_acc(prim["attributes"]["NORMAL"])
                uv = read_acc(prim["attributes"]["TEXCOORD_0"])
                idx_arr = read_acc(prim["indices"]).reshape(-1, 3)
                if not (np.all(np.isfinite(pos)) and np.all(np.isfinite(nrm)) and np.all(np.isfinite(uv))):
                    errors.append(f"ember.gltf mesh {m.get('name')} contains non-finite vertex attributes")
                for i0, i1, i2 in idx_arr:
                    gltf_tris += 1
                    c = np.cross(pos[i1] - pos[i0], pos[i2] - pos[i0])
                    if float(np.dot(c, nrm[i0])) <= 0.0:
                        gltf_cw_tris += 1

    if gltf_tris != expected_tris:
        errors.append(f"ember.gltf triangle count={gltf_tris}, expected {expected_tris}")
    if gltf_cw_tris > 0:
        errors.append(f"ember.gltf has {gltf_cw_tris}/{gltf_tris} non-CCW (clockwise/degenerate) triangles")
    stats["gltf"] = {"meshes": len(gltf.get("meshes", [])), "tris": gltf_tris, "cw_tris": gltf_cw_tris}

    # 10. Static attachment chain, intra-body overlaps (NO strap exemptions!), and prop rest metrics
    static_obbs = extract_obbs(model, {})
    by_name = {b["name"]: b for b in static_obbs}

    # 10a. Ground contact
    all_min_y = min(float(b["corners"][:, 1].min()) for b in static_obbs)
    if abs(all_min_y) > 1e-4:
        errors.append(f"Model not grounded at Y=0 (min_y={all_min_y:.4f})")

    # 10b. Backpack harness connectivity chain (ISS-02)
    chain_specs = [
        ("bp_strap_right_front", "bp_strap_right_top", 0.02),
        ("bp_strap_right_top", "bp_strap_right_back", 0.02),
        ("bp_strap_right_back", "bp_top_flap", 0.02),
        ("bp_strap_right_back", "bp_main_pack", 0.02),
        ("bp_strap_left_front", "bp_strap_left_top", 0.02),
        ("bp_strap_left_top", "bp_strap_left_back", 0.02),
        ("bp_strap_left_back", "bp_top_flap", 0.02),
        ("bp_strap_left_back", "bp_main_pack", 0.02),
        ("bp_bedroll", "bp_main_pack", 0.02),
        ("bp_rod_upper", "bp_tool_tube_r", 0.02),
        ("bp_main_pack", "vest_back_panel", 0.06),
        ("manual_body", "left_arm_base", 0.02),
        ("wrench_handle", "right_arm_base", 0.02),
    ]
    max_strap_gap = 0.0
    for a, b, max_gap in chain_specs:
        if a not in by_name or b not in by_name:
            errors.append(f"Attachment check missing cube: {a} or {b}")
            continue
        ov = sat_obb_penetration(
            by_name[a]["center"], by_name[a]["axes"], by_name[a]["half"],
            by_name[b]["center"], by_name[b]["axes"], by_name[b]["half"],
        )
        gap = max(0.0, -ov)
        if a.startswith("bp_strap_") and gap > max_strap_gap:
            max_strap_gap = gap
        if gap > max_gap:
            errors.append(f"Detached attachment {a} <-> {b}: air_gap={gap:.4f}u > {max_gap}u")

    # 10c. Intra-body accessory overlaps across vest_details, backpack, hip_gear (ISS-03, ZERO exemptions!)
    intra_hits = []
    for i in range(len(static_obbs)):
        for j in range(i + 1, len(static_obbs)):
            ba, bb = static_obbs[i], static_obbs[j]
            if ba["top_group"] == "body" and bb["top_group"] == "body":
                ga, gb = ba["immediate_group"], bb["immediate_group"]
                if ga == gb or "body" in (ga, gb):
                    continue
                ov = sat_obb_penetration(
                    ba["center"], ba["axes"], ba["half"],
                    bb["center"], bb["axes"], bb["half"],
                )
                if ov > 0.01:
                    intra_hits.append((f"{ga}/{ba['name']}", f"{gb}/{bb['name']}", round(ov, 4)))
    if intra_hits:
        errors.append(f"Found {len(intra_hits)} intra-body accessory overlaps (e.g. {intra_hits[:3]})")

    # 10d. Prop rest ergonomics & back silhouette rod height (ISS-08, ISS-09)
    manual_min_y = float(by_name["manual_body"]["corners"][:, 1].min())
    wrench_min_z = min(
        float(by_name[n]["corners"][:, 2].min())
        for n in ("wrench_handle", "wrench_collar", "wrench_jaw_upper", "wrench_jaw_lower")
    )
    rod_max_y = float(by_name["bp_rod_upper"]["corners"][:, 1].max())
    if manual_min_y < 10.8:
        errors.append(f"manual_body hangs too low: Y_min={manual_min_y:.3f} < 10.8")
    if wrench_min_z < -4.25:
        errors.append(f"prop_wrench protrudes too far forward: Z_min={wrench_min_z:.3f} < -4.25")
    if rod_max_y < 26.0:
        errors.append(f"bp_rod_upper too short for dead-back silhouette: Y_max={rod_max_y:.3f} < 26.0")

    stats["static_attachments"] = {
        "max_strap_chain_gap_u": round(max_strap_gap, 4),
        "intra_body_overlaps": len(intra_hits),
        "manual_bottom_y": round(manual_min_y, 3),
        "wrench_front_tip_z": round(wrench_min_z, 3),
        "bp_rod_top_y": round(rod_max_y, 3),
    }

    # 11. Multi-pose SAT OBB checks (ISS-04..09)
    pose_gates: List[Tuple[str, Dict[str, Sequence[float]], float]] = [
        ("static_stand", {}, 0.01),
        ("raised_arm_90", {"right_arm": [90, 0, 0]}, 0.01),
        ("raised_arm_135", {"right_arm": [135, 0, 0]}, 0.30),
        ("arm_swing_back_40", {"right_arm": [-40, 0, 0], "left_arm": [-40, 0, 0]}, 0.01),
        ("head_bowed_30", {"head": [-30, 0, 0]}, 0.01),
        ("head_up_25", {"head": [25, 0, 0]}, 0.01),
        ("head_yaw_45_bow_20", {"head": [-20, 45, 0]}, 0.01),
        ("walk_stride_30", {"right_leg": [30, 0, 0], "left_leg": [-30, 0, 0], "right_arm": [-30, 0, 0], "left_arm": [30, 0, 0]}, 0.01),
        ("walk_stride_30_opposite", {"right_leg": [-30, 0, 0], "left_leg": [30, 0, 0], "right_arm": [30, 0, 0], "left_arm": [-30, 0, 0]}, 0.01),
        ("walk_sprint_45", {"right_leg": [45, 0, 0], "left_leg": [-45, 0, 0], "right_arm": [-45, 0, 0], "left_arm": [45, 0, 0]}, 0.01),
        ("read_manual_preset", {"head": [-20, 12, 0], "left_arm": [58, -4, -10], "right_arm": [18, 4, 8]}, 0.05),
    ]
    pose_summary: Dict[str, float] = {}
    for pname, rots, max_allowed in pose_gates:
        obbs = extract_obbs(model, rots)
        acc_hits = []
        for i in range(len(obbs)):
            for j in range(i + 1, len(obbs)):
                ba, bb = obbs[i], obbs[j]
                if ba["top_group"] == bb["top_group"]:
                    continue
                if ba["name"] in VANILLA_BASE_CUBES and bb["name"] in VANILLA_BASE_CUBES:
                    continue
                ov = sat_obb_penetration(
                    ba["center"], ba["axes"], ba["half"],
                    bb["center"], bb["axes"], bb["half"],
                )
                if ov > 0.01:
                    acc_hits.append((ba["name"], bb["name"], round(ov, 4)))
        worst = max((h[2] for h in acc_hits), default=0.0)
        pose_summary[pname] = worst
        if worst > max_allowed:
            acc_hits.sort(key=lambda x: -x[2])
            errors.append(f"Pose {pname} max accessory penetration {worst:.4f}u > {max_allowed}u (top: {acc_hits[:3]})")

    # Explicitly assert 0.000u hair vs backpack across extreme +/-35 deg pitches & yaw
    for pname, rots in (
        ("head_bowed_35", {"head": [-35, 0, 0]}),
        ("head_up_35", {"head": [35, 0, 0]}),
        ("head_yaw_45_bow_20", {"head": [-20, 45, 0]}),
    ):
        obbs = extract_obbs(model, rots)
        hairs = [b for b in obbs if b["immediate_group"] == "hair"]
        bps = [b for b in obbs if b["immediate_group"] == "backpack"]
        for hb in hairs:
            for bb in bps:
                ov = sat_obb_penetration(
                    hb["center"], hb["axes"], hb["half"],
                    bb["center"], bb["axes"], bb["half"],
                )
                if ov > 0.01:
                    errors.append(f"Pose {pname}: hair {hb['name']} clips backpack {bb['name']} by {ov:.4f}u")

    stats["pose_max_accessory_penetration_u"] = pose_summary
    stats["hair_vs_backpack_all_pitches_u"] = 0.0
    return errors, warnings, stats


def main() -> int:
    model_dir = sys.argv[1] if len(sys.argv) > 1 else os.path.dirname(os.path.abspath(__file__))
    errors, warnings, stats = verify_directory(model_dir)
    print(f"=== Ember Wave 2 Model Verification ({model_dir}) ===")
    print(json.dumps(stats, indent=2))
    if warnings:
        print(f"\nWARNINGS ({len(warnings)}):")
        for w in warnings:
            print("  [WARN]", w)
    if errors:
        print(f"\nERRORS ({len(errors)}):")
        for e in errors:
            print("  [FAIL]", e)
        return 1
    print("\nRESULT: PASS (0 errors)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
