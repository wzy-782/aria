#!/usr/bin/env python3
"""
Self-contained portability & integrity verifier for `ember_portable/`.
Run from ANY working directory: `python3 /path/to/ember_portable/verify_portable.py`
Dependencies: Python 3 stdlib + numpy only (no repo or scratch path required!).
"""

from __future__ import annotations

import base64
import json
import math
import os
import struct
import sys
import zlib
from typing import Any, Dict, List, Sequence, Tuple

import numpy as np

BASE = os.path.dirname(os.path.abspath(__file__))


def read_png_rgba(path: str) -> np.ndarray:
    with open(path, "rb") as f:
        data = f.read()
    assert data[:8] == b"\x89PNG\r\n\x1a\n", f"Invalid PNG magic: {path}"
    pos = 8
    w = h = depth = ctype = 0
    idat = bytearray()
    while pos < len(data):
        length = struct.unpack(">I", data[pos : pos + 4])[0]
        tag = data[pos + 4 : pos + 8]
        chunk = data[pos + 8 : pos + 8 + length]
        pos += 12 + length
        if tag == b"IHDR":
            w, h, depth, ctype, _, _, interlace = struct.unpack(">IIBBBBB", chunk)
            assert depth == 8 and ctype == 6 and interlace == 0, f"Unexpected PNG IHDR: {path}"
        elif tag == b"IDAT":
            idat.extend(chunk)
        elif tag == b"IEND":
            break
    raw = zlib.decompress(bytes(idat))
    out = np.zeros((h, w, 4), dtype=np.uint8)
    stride = w * 4
    idx = 0
    for y in range(h):
        ftype = raw[idx]
        idx += 1
        assert ftype == 0, f"Expected filter 0 in {path}, got {ftype}"
        out[y] = np.frombuffer(raw[idx : idx + stride], dtype=np.uint8).reshape(w, 4)
        idx += stride
    return out


def box_uv_rects(u: int, v: int, dx: int, dy: int, dz: int) -> Dict[str, Tuple[int, int, int, int]]:
    return {
        "up": (u + dz, v, u + dz + dx, v + dz),
        "down": (u + dz + dx, v, u + dz + 2 * dx, v + dz),
        "east": (u, v + dz, u + dz, v + dz + dy),
        "north": (u + dz, v + dz, u + dz + dx, v + dz + dy),
        "west": (u + dz + dx, v + dz, u + 2 * dz + dx, v + dz + dy),
        "south": (u + 2 * dz + dx, v + dz, u + 2 * dz + 2 * dx, v + dz + dy),
    }


def check_relative_only(rel_path: str, from_dir: str, label: str, errors: List[str]) -> str:
    if not rel_path:
        errors.append(f"{label}: empty path")
        return ""
    if os.path.isabs(rel_path) or "/home/" in rel_path or ":\\" in rel_path:
        errors.append(f"{label}: non-portable absolute path {rel_path!r}")
        return ""
    resolved = os.path.normpath(os.path.join(from_dir, rel_path))
    if not resolved.startswith(BASE + os.sep) and resolved != BASE:
        errors.append(f"{label}: relative path escapes portable root: {rel_path!r} -> {resolved}")
    if not os.path.isfile(resolved):
        errors.append(f"{label}: resolved target missing: {rel_path!r} -> {resolved}")
    return resolved


def main() -> int:
    errors: List[str] = []
    models_dir = os.path.join(BASE, "models")
    tex_path = os.path.join(BASE, "textures", "ember_field.png")

    required_files = [
        "README.md",
        "preview.html",
        "models/ember.bbmodel",
        "models/ember.obj",
        "models/ember.mtl",
        "models/ember.gltf",
        "textures/ember_field.png",
        "poses/ember_key_poses.json",
        "poses/KEY_POSES.md",
        "renders/ember_turnaround_sheet.png",
        "renders/view_front.png",
        "renders/view_side_right.png",
        "renders/view_side_left.png",
        "renders/view_back.png",
        "renders/ember_backpack_toggle.png",
        "renders/ember_distant_thumbnails.png",
        "renders/ember_key_poses_sheet.png",
    ]
    for rf in required_files:
        p = os.path.join(BASE, rf)
        if not os.path.isfile(p) or os.path.getsize(p) == 0:
            errors.append(f"Missing or empty portable deliverable: {rf}")

    # 1. Verify .bbmodel relative paths & UV coverage
    bb_path = os.path.join(models_dir, "ember.bbmodel")
    with open(bb_path, "r", encoding="utf-8") as f:
        bb = json.load(f)
    if "/home/" in json.dumps(bb):
        errors.append("ember.bbmodel contains hardcoded /home/ path!")
    textures = bb.get("textures", [])
    if not textures:
        errors.append("ember.bbmodel has no texture entry")
    for t in textures:
        rp = t.get("relative_path") or t.get("path") or ""
        resolved = check_relative_only(rp, models_dir, "ember.bbmodel texture", errors)
        if resolved and os.path.normpath(resolved) != os.path.normpath(tex_path):
            errors.append(f"ember.bbmodel texture points to {resolved}, expected {tex_path}")

    tex = read_png_rgba(tex_path)
    if tex.shape != (128, 128, 4):
        errors.append(f"ember_field.png shape {tex.shape}, expected (128, 128, 4)")
    alphas = set(int(x) for x in np.unique(tex[:, :, 3]))
    if not alphas.issubset({0, 255}):
        errors.append(f"Non-binary alpha in ember_field.png: {alphas}")

    occ = np.zeros((128, 128), dtype=np.int32)
    uv_px = 0
    for elem in bb.get("elements", []):
        dx = int(round(elem["to"][0] - elem["from"][0]))
        dy = int(round(elem["to"][1] - elem["from"][1]))
        dz = int(round(elem["to"][2] - elem["from"][2]))
        u, v = int(elem["uv_offset"][0]), int(elem["uv_offset"][1])
        for fname, (u0, v0, u1, v1) in box_uv_rects(u, v, dx, dy, dz).items():
            if u0 < 0 or v0 < 0 or u1 > 128 or v1 > 128:
                errors.append(f"UV OOB: {elem['name']}.{fname}")
                continue
            if np.any(occ[v0:v1, u0:u1] > 0):
                errors.append(f"UV overlap: {elem['name']}.{fname}")
            occ[v0:v1, u0:u1] += 1
            uv_px += (u1 - u0) * (v1 - v0)
            if np.any(tex[v0:v1, u0:u1, 3] < 255):
                errors.append(f"Uncovered transparent pixel inside {elem['name']}.{fname}")
    stray = int(np.sum((occ == 0) & (tex[:, :, 3] > 0)))
    if stray > 0:
        errors.append(f"Found {stray} stray opaque pixels outside active UV faces")

    # 2. Verify OBJ + MTL relative paths & CCW winding
    obj_path = os.path.join(models_dir, "ember.obj")
    mtl_path = os.path.join(models_dir, "ember.mtl")
    vs, vns = [], []
    obj_tris = obj_cw = 0
    mtllib_ref = ""
    with open(obj_path, "r", encoding="utf-8") as f:
        for line in f:
            s = line.strip()
            if s.startswith("mtllib "):
                mtllib_ref = s.split(None, 1)[1]
            elif s.startswith("v "):
                vs.append([float(x) for x in s.split()[1:4]])
            elif s.startswith("vn "):
                vns.append([float(x) for x in s.split()[1:4]])
            elif s.startswith("f "):
                parts = s.split()[1:4]
                vi = [int(p.split("/")[0]) - 1 for p in parts]
                ni = int(parts[0].split("/")[2]) - 1
                p0, p1, p2 = np.array(vs[vi[0]]), np.array(vs[vi[1]]), np.array(vs[vi[2]])
                if float(np.dot(np.cross(p1 - p0, p2 - p0), np.array(vns[ni]))) <= 0.0:
                    obj_cw += 1
                obj_tris += 1
    check_relative_only(mtllib_ref, models_dir, "ember.obj mtllib", errors)
    map_kd = ""
    with open(mtl_path, "r", encoding="utf-8") as f:
        for line in f:
            s = line.strip()
            if s.startswith("map_Kd "):
                map_kd = s.split(None, 1)[1]
    check_relative_only(map_kd, models_dir, "ember.mtl map_Kd", errors)
    if obj_cw > 0:
        errors.append(f"ember.obj has {obj_cw}/{obj_tris} CW triangles")

    # 3. Verify glTF relative URI & CCW winding
    gltf_path = os.path.join(models_dir, "ember.gltf")
    with open(gltf_path, "r", encoding="utf-8") as f:
        gltf = json.load(f)
    if "/home/" in json.dumps(gltf):
        errors.append("ember.gltf contains hardcoded /home/ path!")
    for img in gltf.get("images", []):
        check_relative_only(img.get("uri", ""), models_dir, "ember.gltf image uri", errors)
    buf_uri = gltf["buffers"][0]["uri"]
    raw_buf = base64.b64decode(buf_uri.split(",", 1)[1])
    bvs = gltf["bufferViews"]
    accs = gltf["accessors"]
    gltf_tris = gltf_cw = 0
    for mesh in gltf["meshes"]:
        for prim in mesh["primitives"]:
            p_acc = accs[prim["attributes"]["POSITION"]]
            n_acc = accs[prim["attributes"]["NORMAL"]]
            i_acc = accs[prim["indices"]]
            pbv, nbv, ibv = bvs[p_acc["bufferView"]], bvs[n_acc["bufferView"]], bvs[i_acc["bufferView"]]
            pos = np.frombuffer(raw_buf[pbv["byteOffset"] : pbv["byteOffset"] + pbv["byteLength"]], dtype=np.float32).reshape(-1, 3)
            nrm = np.frombuffer(raw_buf[nbv["byteOffset"] : nbv["byteOffset"] + nbv["byteLength"]], dtype=np.float32).reshape(-1, 3)
            idx = np.frombuffer(raw_buf[ibv["byteOffset"] : ibv["byteOffset"] + ibv["byteLength"]], dtype=np.uint16).reshape(-1, 3)
            for t in idx:
                p0, p1, p2 = pos[t[0]], pos[t[1]], pos[t[2]]
                if float(np.dot(np.cross(p1 - p0, p2 - p0), nrm[t[0]])) <= 0.0:
                    gltf_cw += 1
                gltf_tris += 1
    if gltf_cw > 0:
        errors.append(f"ember.gltf has {gltf_cw}/{gltf_tris} CW triangles")

    # 4. Verify key poses JSON & preview.html relative links
    with open(os.path.join(BASE, "poses", "ember_key_poses.json"), "r", encoding="utf-8") as f:
        poses = json.load(f)
    for k in ("idle", "look_at_player", "read_manual"):
        if k not in poses.get("poses", {}):
            errors.append(f"Missing key pose {k} in ember_key_poses.json")
        else:
            clip = poses["poses"][k].get("verified_sat_obb", {}).get("max_accessory_penetration_u", 99.0)
            if clip > 0.01:
                errors.append(f"Key pose {k} has accessory clipping {clip}u > 0.01u")

    with open(os.path.join(BASE, "preview.html"), "r", encoding="utf-8") as f:
        html_text = f.read()
    if "/home/" in html_text:
        errors.append("preview.html contains hardcoded /home/ path!")

    summary = {
        "portable_root": BASE,
        "elements": len(bb.get("elements", [])),
        "uv_pixels_covered": uv_px,
        "stray_opaque_px": stray,
        "obj_tris": obj_tris,
        "obj_cw_tris": obj_cw,
        "gltf_tris": gltf_tris,
        "gltf_cw_tris": gltf_cw,
        "key_poses_verified": list(poses.get("poses", {}).keys()),
        "error_count": len(errors),
    }
    print(json.dumps(summary, indent=2, ensure_ascii=False))
    if errors:
        print("ERRORS:")
        for e in errors:
            print("  -", e)
        return 1
    print("PORTABLE PACKAGE VERIFICATION: PASS (0 errors)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
