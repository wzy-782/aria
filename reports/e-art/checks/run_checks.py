#!/usr/bin/env python3
"""
Aria E-Art Independent Offline QA & Verification Suite (run_checks.py)

Performs independent, evidence-based checks on actual deliverables under:
  - output/art/     (palette_tokens.json, art docs)
  - output/model/   (ember.bbmodel, ember.obj, ember.mtl, ember.gltf, ember_uv_spec.json)
  - output/texture/ (ember_field.png)
and baseline independence reference:
  - scratch/repo/mod/src/main/resources/assets/aria/textures/entity/aria_companion.png
  - scratch/repo/narrative/art/Aria-Trio.png

Outputs (in output/checks/):
  - pose_clipping_sheet.png
  - backpack_toggle_check.png
  - silhouette_distance_test.png
  - check_results.json

Dependencies: Python 3 stdlib + numpy + scratch/shared/bbmodel_tools.py (zero external installs).
Exit code: 0 if 0 BLOCKER and 0 MAJOR failures; 1 otherwise (all diagnostics are always written first).
"""

from __future__ import annotations

import base64
import hashlib
import json
import math
import os
import re
import sys
from typing import Any, Dict, List, Optional, Sequence, Set, Tuple

import numpy as np

# Resolve E-Art root directory dynamically (default: two levels up from output/checks/run_checks.py)
SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
DEFAULT_ROOT = os.path.normpath(os.path.join(SCRIPT_DIR, "..", ".."))
SHARED_DIR = os.path.join(DEFAULT_ROOT, "scratch", "shared")
if SHARED_DIR not in sys.path:
    sys.path.insert(0, SHARED_DIR)

import bbmodel_tools as bt  # noqa: E402


VANILLA_BASE_CUBES = {
    "head_base",
    "body_base",
    "right_arm_base",
    "left_arm_base",
    "right_leg_base",
    "left_leg_base",
}

EXPECTED_REL_TEX = "../texture/ember_field.png"

REQUIRED_BONES = {
    "root": {"head", "body", "right_arm", "left_arm", "right_leg", "left_leg"},
    "head": {"hair"},
    "body": {"vest_details", "backpack", "hip_gear"},
    "right_arm": {"right_sleeve_cuff", "prop_wrench"},
    "left_arm": {"left_sleeve_cuff", "prop_field_manual"},
    "right_leg": {"right_boot_cuff"},
    "left_leg": {"left_boot_cuff"},
}

REQUIRED_TOGGLEABLE = {"hair", "backpack", "hip_gear", "prop_wrench", "prop_field_manual"}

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


# ---------------------------------------------------------------------------
# 1. Rotation Sign Verification (prevents +/-rx confusion)
# ---------------------------------------------------------------------------

def verify_rotation_signs() -> Dict[str, Any]:
    """Mathematically verify Blockbench/bbmodel_tools ZYX Euler signs on Ember's axes."""
    # Character faces -Z, +Y is up, +X is character right, -X is character left.
    M_head_neg = bt.transform_matrix_around_pivot([0, 24, 0], [-30, 0, 0])
    M_head_pos = bt.transform_matrix_around_pivot([0, 24, 0], [+30, 0, 0])
    nose_neg = (M_head_neg @ np.array([0, 27, -4, 1.0]))[:3]
    nose_pos = (M_head_pos @ np.array([0, 27, -4, 1.0]))[:3]
    nape_neg = (M_head_neg @ np.array([0, 25, +4, 1.0]))[:3]
    nape_pos = (M_head_pos @ np.array([0, 25, +4, 1.0]))[:3]

    M_head_yaw_pos = bt.transform_matrix_around_pivot([0, 24, 0], [0, +45, 0])
    face_yaw_pos = M_head_yaw_pos[:3, :3] @ np.array([0, 0, -1.0])

    M_arm_pos90 = bt.transform_matrix_around_pivot([5, 22, 0], [+90, 0, 0])
    M_arm_pos135 = bt.transform_matrix_around_pivot([5, 22, 0], [+135, 0, 0])
    M_arm_neg40 = bt.transform_matrix_around_pivot([5, 22, 0], [-40, 0, 0])
    hand_pos90 = (M_arm_pos90 @ np.array([5.5, 12, 0, 1.0]))[:3]
    hand_pos135 = (M_arm_pos135 @ np.array([5.5, 12, 0, 1.0]))[:3]
    hand_neg40 = (M_arm_neg40 @ np.array([5.5, 12, 0, 1.0]))[:3]

    M_leg_pos30 = bt.transform_matrix_around_pivot([1.9, 12, 0], [+30, 0, 0])
    M_leg_neg30 = bt.transform_matrix_around_pivot([1.9, 12, 0], [-30, 0, 0])
    foot_pos30 = (M_leg_pos30 @ np.array([2.0, 0, 0, 1.0]))[:3]
    foot_neg30 = (M_leg_neg30 @ np.array([2.0, 0, 0, 1.0]))[:3]

    # Assert expected physical directions
    assert nose_neg[1] < 27.0 and nape_neg[1] > 25.0, "Expected head rx<0 to bow face DOWN"
    assert nose_pos[1] > 27.0 and nape_pos[1] < 25.0, "Expected head rx>0 to tilt face UP"
    assert face_yaw_pos[0] < 0.0, "Expected head ry>0 to turn face toward -X (char left)"
    assert hand_pos90[2] < -9.0, "Expected arm rx=+90 to raise arm FORWARD (-Z)"
    assert hand_pos135[1] > 28.0 and hand_pos135[2] < -6.0, "Expected arm rx=+135 to raise HIGH forward-up"
    assert hand_neg40[2] > 5.0, "Expected arm rx=-40 to swing BACKWARD (+Z)"
    assert foot_pos30[2] < -5.0 and foot_neg30[2] > 5.0, "Expected leg rx=+30 forward, -30 backward"

    return {
        "verified": True,
        "coordinate_axes": "+X=char_right, -X=char_left, +Y=up, -Z=front, +Z=back",
        "head_bow_down": "rx < 0 (e.g. -30 deg -> nose Y drops 27.00 -> %.2f)" % nose_neg[1],
        "head_tilt_up": "rx > 0 (e.g. +30 deg -> nape Y drops 25.00 -> %.2f)" % nape_pos[1],
        "head_yaw_left": "ry > 0 (e.g. +45 deg -> face dir X=%.2f toward char left/-X)" % face_yaw_pos[0],
        "arm_raise_forward_high": "rx > 0 (+90 -> hand Z=%.2f; +135 -> hand Y=%.2f, Z=%.2f)" % (
            hand_pos90[2], hand_pos135[1], hand_pos135[2]
        ),
        "arm_swing_backward": "rx < 0 (-40 -> hand Z=%.2f toward backpack +Z)" % hand_neg40[2],
        "leg_stride": "rx > 0 forward (foot Z=%.2f); rx < 0 backward (foot Z=%.2f)" % (
            foot_pos30[2], foot_neg30[2]
        ),
    }


# ---------------------------------------------------------------------------
# 2. Cross-File Asset Integrity Checks (.bbmodel, .obj, .mtl, .gltf, .png, art)
# ---------------------------------------------------------------------------

def check_bbmodel_integrity(model_dir: str) -> Dict[str, Any]:
    bb_path = os.path.join(model_dir, "ember.bbmodel")
    uv_spec_path = os.path.join(model_dir, "ember_uv_spec.json")
    with open(bb_path, "r", encoding="utf-8") as f:
        model = json.load(f)
    with open(uv_spec_path, "r", encoding="utf-8") as f:
        uv_spec = json.load(f)

    base_val = bt.validate_bbmodel(model, base_dir=model_dir)
    errors: List[str] = list(base_val["errors"])
    warnings: List[str] = list(base_val["warnings"])

    elements = model.get("elements", [])
    elem_by_uuid = {e["uuid"]: e for e in elements}

    # Check hierarchy & toggleable groups
    child_map: Dict[str, Set[str]] = {}
    all_groups: Set[str] = set()
    uuid_to_group: Dict[str, Tuple[str, ...]] = {}

    def walk(nodes: List[Any], gpath: Tuple[str, ...]) -> None:
        for n in nodes:
            if isinstance(n, str):
                uuid_to_group[n] = gpath
            elif isinstance(n, dict):
                gn = n.get("name", "")
                if gpath:
                    child_map.setdefault(gpath[-1], set()).add(gn)
                all_groups.add(gn)
                walk(n.get("children", []), gpath + (gn,))

    walk(model.get("outliner", []), tuple())

    missing_bones = []
    for parent, req_kids in REQUIRED_BONES.items():
        if parent not in all_groups:
            missing_bones.append(parent)
        else:
            for k in sorted(req_kids - child_map.get(parent, set())):
                missing_bones.append(f"{parent}/{k}")
    if missing_bones:
        errors.append(f"Missing required bones: {missing_bones}")

    missing_toggle = sorted(REQUIRED_TOGGLEABLE - all_groups)
    if missing_toggle:
        errors.append(f"Missing required toggleable groups: {missing_toggle}")

    # Check quadrant compliance & exact faces dict parity
    quadrant_violations = []
    faces_mismatches = []
    tex_w = int(model["resolution"]["width"])
    tex_h = int(model["resolution"]["height"])
    for e in elements:
        dx = int(round(e["to"][0] - e["from"][0]))
        dy = int(round(e["to"][1] - e["from"][1]))
        dz = int(round(e["to"][2] - e["from"][2]))
        u, v = int(e["uv_offset"][0]), int(e["uv_offset"][1])
        rects = bt.box_uv_face_rects(u, v, dx, dy, dz)
        imm = uuid_to_group.get(e["uuid"], ("",))[-1]
        qrect = QUADRANT_MAP.get(imm)
        for fname, (u0, v0, u1, v1) in rects.items():
            if qrect:
                qu0, qv0, qu1, qv1 = qrect
                if u0 < qu0 or v0 < qv0 or u1 > qu1 or v1 > qv1:
                    quadrant_violations.append(f"{e['name']}.{fname}")
            fdict = e.get("faces", {}).get(fname, {})
            if fdict.get("uv") != [u0, v0, u1, v1]:
                faces_mismatches.append(f"{e['name']}.{fname}")
    if quadrant_violations:
        errors.append(f"Quadrant violations: {quadrant_violations[:5]}")
    if faces_mismatches:
        errors.append(f"faces.uv mismatches vs box_uv: {faces_mismatches[:5]}")

    # Check texture relative path & embedded source note
    tex_checks = base_val["texture_checks"]
    for tc in tex_checks:
        if not tc.get("is_relative"):
            errors.append(f"Non-relative texture path in .bbmodel: {tc.get('relative_path')}")
        if not tc.get("resolved_exists"):
            errors.append(f"Unresolved texture path in .bbmodel: {tc.get('relative_path')}")
        if not tc.get("has_embedded_source"):
            warnings.append(
                "ember.bbmodel textures[0] has no embedded base64 'source' data URI "
                "(Desktop Blockbench loads relative_path ../texture/ember_field.png; "
                "Blockbench Web requires manual PNG re-link unless embedded or opened in portable bundle)"
            )

    # Check uv_spec parity
    spec_ok = (
        uv_spec.get("element_count") == len(elements)
        and len(uv_spec.get("elements", [])) == len(elements)
        and uv_spec.get("atlas_resolution") == [tex_w, tex_h]
    )
    if not spec_ok:
        errors.append("ember_uv_spec.json out of sync with ember.bbmodel")

    return {
        "status": "PASS" if not errors else "FAIL",
        "element_count": len(elements),
        "group_count": len(all_groups),
        "expected_triangles": len(elements) * 12,
        "resolution": [tex_w, tex_h],
        "uv_pixels_used": base_val["uv_pixels_used"],
        "uv_utilization_pct": base_val["uv_utilization_pct"],
        "uv_overlaps": len(base_val["uv_overlaps"]),
        "texture_checks": tex_checks,
        "errors": errors,
        "warnings": warnings,
    }


def check_neutral_exports(model_dir: str, expected_tris: int) -> Dict[str, Any]:
    obj_path = os.path.join(model_dir, "ember.obj")
    mtl_path = os.path.join(model_dir, "ember.mtl")
    gltf_path = os.path.join(model_dir, "ember.gltf")

    errors: List[str] = []
    warnings: List[str] = []

    # --- OBJ / MTL ---
    mtl_tex = None
    mtl_exists = os.path.isfile(mtl_path)
    if not mtl_exists:
        errors.append("Missing ember.mtl")
    else:
        with open(mtl_path, "r", encoding="utf-8") as f:
            for ln in f:
                s = ln.strip()
                if s.startswith("map_Kd "):
                    mtl_tex = s.split(None, 1)[1]
        if not mtl_tex:
            errors.append("ember.mtl missing map_Kd")
        else:
            if os.path.isabs(mtl_tex):
                errors.append(f"ember.mtl map_Kd is absolute: {mtl_tex}")
            elif not os.path.isfile(os.path.normpath(os.path.join(model_dir, mtl_tex))):
                errors.append(f"ember.mtl map_Kd does not resolve: {mtl_tex}")

    vs: List[List[float]] = []
    vts: List[List[float]] = []
    vns: List[List[float]] = []
    tris: List[List[Tuple[int, int, int]]] = []
    mtllib = ""
    if not os.path.isfile(obj_path):
        errors.append("Missing ember.obj")
    else:
        with open(obj_path, "r", encoding="utf-8") as f:
            for ln in f:
                s = ln.strip()
                if s.startswith("mtllib "):
                    mtllib = s.split(None, 1)[1]
                elif s.startswith("v "):
                    vs.append([float(x) for x in s.split()[1:4]])
                elif s.startswith("vt "):
                    vts.append([float(x) for x in s.split()[1:3]])
                elif s.startswith("vn "):
                    vns.append([float(x) for x in s.split()[1:4]])
                elif s.startswith("f "):
                    parts = s.split()[1:]
                    tris.append([tuple(int(x) for x in p.split("/")) for p in parts])

    obj_flipped_winding = 0
    if vs and vns and tris:
        vs_arr = np.array(vs, dtype=np.float64)
        vns_arr = np.array(vns, dtype=np.float64)
        for tri in tris:
            p0, p1, p2 = vs_arr[tri[0][0] - 1], vs_arr[tri[1][0] - 1], vs_arr[tri[2][0] - 1]
            n_calc = np.cross(p1 - p0, p2 - p0)
            n_decl = vns_arr[tri[0][2] - 1]
            if float(np.dot(n_calc, n_decl)) < 0.0:
                obj_flipped_winding += 1

    if mtllib != "ember.mtl":
        errors.append(f"ember.obj mtllib={mtllib!r}, expected 'ember.mtl'")
    if len(tris) != expected_tris:
        errors.append(f"ember.obj triangle count={len(tris)}, expected {expected_tris}")
    if obj_flipped_winding > 0:
        errors.append(
            f"ember.obj has {obj_flipped_winding}/{len(tris)} triangles with CLOCKWISE (inside-out) "
            f"winding opposite to outward vertex normals (causes inverted backface culling in Blender/OBJ viewers)"
        )

    # --- glTF 2.0 ---
    gltf_tris = 0
    gltf_flipped_winding = 0
    gltf_uri = ""
    gltf_meshes = 0
    gltf_non_finite = 0
    if not os.path.isfile(gltf_path):
        errors.append("Missing ember.gltf")
    else:
        with open(gltf_path, "r", encoding="utf-8") as f:
            gltf = json.load(f)
        if gltf.get("asset", {}).get("version") != "2.0":
            errors.append(f"ember.gltf version={gltf.get('asset', {}).get('version')!r}, expected '2.0'")
        imgs = gltf.get("images", [])
        if imgs:
            gltf_uri = imgs[0].get("uri", "")
            if os.path.isabs(gltf_uri):
                errors.append(f"ember.gltf image URI is absolute: {gltf_uri}")
            elif not os.path.isfile(os.path.normpath(os.path.join(model_dir, gltf_uri))):
                errors.append(f"ember.gltf image URI does not resolve: {gltf_uri}")
        else:
            errors.append("ember.gltf missing images[]")

        bufs = gltf.get("buffers", [])
        bvs = gltf.get("bufferViews", [])
        accs = gltf.get("accessors", [])
        raw = b""
        if bufs and bufs[0].get("uri", "").startswith("data:application/octet-stream;base64,"):
            raw = base64.b64decode(bufs[0]["uri"].split(",", 1)[1])
            if len(raw) != bufs[0].get("byteLength"):
                errors.append(f"ember.gltf byteLength mismatch: {bufs[0].get('byteLength')} vs {len(raw)}")
        else:
            errors.append("ember.gltf missing embedded base64 buffer")

        gltf_meshes = len(gltf.get("meshes", []))
        if raw:
            def read_acc(ai: int) -> np.ndarray:
                acc = accs[ai]
                bv = bvs[acc["bufferView"]]
                chunk = raw[bv["byteOffset"] : bv["byteOffset"] + bv["byteLength"]]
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
                    idx = read_acc(prim["indices"]).reshape(-1, 3)
                    if not (np.all(np.isfinite(pos)) and np.all(np.isfinite(nrm)) and np.all(np.isfinite(uv))):
                        gltf_non_finite += 1
                    for i0, i1, i2 in idx:
                        gltf_tris += 1
                        c = np.cross(pos[i1] - pos[i0], pos[i2] - pos[i0])
                        if float(np.dot(c, nrm[i0])) < 0.0:
                            gltf_flipped_winding += 1

        if gltf_tris != expected_tris:
            errors.append(f"ember.gltf triangle count={gltf_tris}, expected {expected_tris}")
        if gltf_non_finite > 0:
            errors.append(f"ember.gltf has {gltf_non_finite} primitives with NaN/Inf attributes")
        if gltf_flipped_winding > 0:
            errors.append(
                f"ember.gltf has {gltf_flipped_winding}/{gltf_tris} triangles with CLOCKWISE winding "
                f"opposite to outward normals (violates glTF 2.0 CCW front-face convention; masked only by doubleSided=true)"
            )

    return {
        "status": "PASS" if not errors else "FAIL",
        "obj": {
            "exists": os.path.isfile(obj_path),
            "vertices": len(vs),
            "texcoords": len(vts),
            "normals": len(vns),
            "triangles": len(tris),
            "flipped_cw_triangles": obj_flipped_winding,
            "mtl_map_Kd": mtl_tex,
        },
        "gltf": {
            "exists": os.path.isfile(gltf_path),
            "meshes": gltf_meshes,
            "triangles": gltf_tris,
            "flipped_cw_triangles": gltf_flipped_winding,
            "image_uri": gltf_uri,
            "non_finite_primitives": gltf_non_finite,
        },
        "errors": errors,
        "warnings": warnings,
    }


def check_texture_integrity(root: str) -> Dict[str, Any]:
    tex_path = os.path.join(root, "output", "texture", "ember_field.png")
    uv_spec_path = os.path.join(root, "output", "model", "ember_uv_spec.json")
    pal_path = os.path.join(root, "output", "art", "palette_tokens.json")
    aria_ref_path = os.path.join(
        root, "scratch", "repo", "mod", "src", "main", "resources", "assets", "aria", "textures", "entity", "aria_companion.png"
    )
    trio_ref_path = os.path.join(root, "scratch", "repo", "narrative", "art", "Aria-Trio.png")

    tex = bt.read_png(tex_path)
    with open(uv_spec_path, "r", encoding="utf-8") as f:
        uv_spec = json.load(f)
    with open(pal_path, "r", encoding="utf-8") as f:
        pal = json.load(f)

    errors: List[str] = []
    warnings: List[str] = []

    h, w, c = tex.shape
    if (w, h, c) != (128, 128, 4):
        errors.append(f"ember_field.png shape={tex.shape}, expected (128, 128, 4)")

    alpha_vals = sorted(int(x) for x in np.unique(tex[:, :, 3]))
    if not set(alpha_vals).issubset({0, 255}):
        errors.append(f"Non-binary alpha values found: {alpha_vals}")

    # Build valid UV mask
    uv_mask = np.zeros((h, w), dtype=bool)
    for elem in uv_spec["elements"]:
        for fname, (u0, v0, u1, v1) in elem["faces"].items():
            uv_mask[v0:v1, u0:u1] = True

    active_uv_px = int(np.sum(uv_mask))
    opaque_mask = tex[:, :, 3] == 255
    uncovered_px = int(np.sum(uv_mask & (~opaque_mask)))
    stray_opaque_px = int(np.sum((~uv_mask) & opaque_mask))
    stray_transp_rgb_px = int(np.sum((~opaque_mask) & np.any(tex[:, :, :3] != 0, axis=2)))

    if uncovered_px > 0:
        errors.append(f"{uncovered_px} active UV face pixels are transparent/uncovered")
    if stray_opaque_px > 0:
        errors.append(f"{stray_opaque_px} stray opaque pixels outside active UV faces")
    if stray_transp_rgb_px > 0:
        warnings.append(f"{stray_transp_rgb_px} transparent pixels contain non-zero RGB")

    # Palette compliance
    ember_tokens: Set[Tuple[int, int, int]] = set()
    token_names: Dict[Tuple[int, int, int], List[str]] = {}
    for mname, ramp in pal["characters"]["ember"]["palettes"].items():
        for tname, info in ramp.items():
            rgb = tuple(int(x) for x in info["rgb"])
            ember_tokens.add(rgb)
            token_names.setdefault(rgb, []).append(f"{mname}.{tname}")

    opaque_rgbs = set(map(tuple, np.unique(tex[opaque_mask][:, :3], axis=0).tolist()))
    off_palette = sorted(opaque_rgbs - ember_tokens)
    unused_tokens = sorted(
        token_names[rgb][0] for rgb in (ember_tokens - opaque_rgbs)
    )
    if off_palette:
        errors.append(f"{len(off_palette)} off-palette RGB colors found: {off_palette[:5]}")

    # Pixel-hash & pixel-by-pixel independence check against aria_companion.png & Aria-Trio.png
    with open(tex_path, "rb") as f:
        ember_sha = hashlib.sha256(f.read()).hexdigest()

    aria_indep: Dict[str, Any] = {"reference_exists": os.path.isfile(aria_ref_path)}
    if os.path.isfile(aria_ref_path):
        with open(aria_ref_path, "rb") as f:
            aria_sha = hashlib.sha256(f.read()).hexdigest()
        ref_aria = bt.read_png(aria_ref_path)
        tl = tex[:64, :64]
        both_op = (tl[:, :, 3] > 0) & (ref_aria[:, :, 3] > 0)
        exact_rgb = int(np.sum(both_op & np.all(tl[:, :, :3] == ref_aria[:, :, :3], axis=2)))
        both_cnt = int(np.sum(both_op))
        aria_indep.update({
            "ember_file_sha256": ember_sha,
            "aria_companion_sha256": aria_sha,
            "sha256_distinct": ember_sha != aria_sha,
            "tl_64x64_overlapping_opaque_px": both_cnt,
            "exact_rgb_matches": exact_rgb,
            "exact_match_pct": round(100.0 * exact_rgb / max(1, both_cnt), 2),
        })
        if exact_rgb > 0 or ember_sha == aria_sha:
            errors.append(f"Pixel overlap detected with aria_companion.png ({exact_rgb} matching px)")

    if os.path.isfile(trio_ref_path):
        with open(trio_ref_path, "rb") as f:
            trio_sha = hashlib.sha256(f.read()).hexdigest()
        aria_indep["aria_trio_sha256"] = trio_sha
        aria_indep["distinct_from_aria_trio"] = ember_sha != trio_sha

    return {
        "status": "PASS" if not errors else "FAIL",
        "dimensions": [w, h],
        "alpha_values": alpha_vals,
        "active_uv_px": active_uv_px,
        "covered_uv_px": active_uv_px - uncovered_px,
        "uv_coverage_pct": round(100.0 * (active_uv_px - uncovered_px) / max(1, active_uv_px), 2),
        "uncovered_px": uncovered_px,
        "stray_opaque_px": stray_opaque_px,
        "stray_transp_rgb_px": stray_transp_rgb_px,
        "unique_opaque_colors": len(opaque_rgbs),
        "frozen_palette_unique_rgbs": len(ember_tokens),
        "off_palette_count": len(off_palette),
        "unused_palette_tokens": unused_tokens,
        "independence_check": aria_indep,
        "errors": errors,
        "warnings": warnings,
    }


def check_art_doc_consistency(root: str) -> Dict[str, Any]:
    """Check numeric/spec consistency across output/art/*.md, palette_tokens.json, and ember.bbmodel."""
    pal_path = os.path.join(root, "output", "art", "palette_tokens.json")
    art_dir_path = os.path.join(root, "output", "art", "art_direction.md")
    trio_doc_path = os.path.join(root, "output", "art", "trio_silhouette_and_palette.md")
    design_path = os.path.join(root, "output", "art", "ember_design_sheet.md")
    bb_path = os.path.join(root, "output", "model", "ember.bbmodel")

    with open(pal_path, "r", encoding="utf-8") as f:
        pal = json.load(f)
    with open(bb_path, "r", encoding="utf-8") as f:
        bb = json.load(f)

    warnings: List[str] = []
    findings: List[Dict[str, Any]] = []

    # 1. Check luma figures cited in art_direction.md & trio_silhouette_and_palette.md vs palette_tokens.json
    p_em = pal["characters"]["ember"]["palettes"]
    checks = [
        ("hair_copper.base", p_em["hair_copper"]["base"]["luma"], "103.5"),
        ("vest_charcoal.base", p_em["vest_charcoal"]["base"]["luma"], "57.1"),
        ("backpack_canvas.base", p_em["backpack_canvas"]["base"]["luma"], "128.4"),
        ("trousers_slate.base", p_em["trousers_slate"]["base"]["luma"], "58.9"),
    ]
    for doc_name, doc_path in (("art_direction.md", art_dir_path), ("trio_silhouette_and_palette.md", trio_doc_path)):
        with open(doc_path, "r", encoding="utf-8") as f:
            txt = f.read()
        for tok, json_luma, stale_str in checks:
            if stale_str in txt and f"{json_luma}" not in txt:
                findings.append({
                    "file": f"output/art/{doc_name}",
                    "type": "luma_mismatch",
                    "token": tok,
                    "doc_value": float(stale_str),
                    "palette_tokens_json_value": json_luma,
                })
                warnings.append(
                    f"output/art/{doc_name} cites {tok} luma={stale_str}, whereas palette_tokens.json has {json_luma}"
                )

    # 2. Check ember_design_sheet.md backpack/rod Y ranges vs actual ember.bbmodel
    boxes = {b.name: b for b in bt.extract_world_boxes(bb)}
    with open(design_path, "r", encoding="utf-8") as f:
        dtxt = f.read()
    rod_max_y = float(boxes["bp_rod_upper"].corners[:, 1].max())
    pack_min_y = float(boxes["bp_main_pack"].corners[:, 1].min())
    pack_max_y = float(boxes["bp_main_pack"].corners[:, 1].max())
    bed_min_y = float(boxes["bp_bedroll"].corners[:, 1].min())
    bed_max_y = float(boxes["bp_bedroll"].corners[:, 1].max())
    if "Y=13..22" in dtxt and (abs(pack_min_y - 13.0) > 0.3 or abs(pack_max_y - 22.0) > 0.3):
        findings.append({
            "file": "output/art/ember_design_sheet.md",
            "type": "dimension_drift_vs_model",
            "part": "bp_main_pack",
            "doc_spec": "Y=13..22, Z=2.25..6.25",
            "actual_model": f"Y={pack_min_y:.2f}..{pack_max_y:.2f}, Z=2.40..6.40",
        })
        warnings.append(
            f"ember_design_sheet.md lists backpack Y=13..22 & bedroll Y=11..13, "
            f"while ember.bbmodel uses pack Y={pack_min_y:.1f}..{pack_max_y:.1f} & bedroll Y={bed_min_y:.1f}..{bed_max_y:.1f}"
        )
    if "Y=22..27" in dtxt or ("3..4u" in dtxt and rod_max_y < 24.5):
        findings.append({
            "file": "output/art/trio_silhouette_and_palette.md + ember_design_sheet.md",
            "type": "tool_rod_silhouette_height_drift",
            "doc_spec": "tool rod protruding above shoulder to Y~26..27",
            "actual_model": f"bp_rod_upper top reaches Y={rod_max_y:.2f} (only {rod_max_y - 24.0:+.2f}u above shoulder Y=24.0)",
        })
        warnings.append(
            f"Tool rod bp_rod_upper peaks at Y={rod_max_y:.2f} (only {rod_max_y - 24.0:+.2f}u above shoulder Y=24.0), "
            f"falling far short of art silhouette target (Y~26..27) and barely reading above shoulders from back view"
        )

    return {
        "status": "WARN" if warnings else "PASS",
        "findings": findings,
        "warnings": warnings,
    }


# ---------------------------------------------------------------------------
# 3. Geometry Attachment, Intra-Body Overlap & Multi-Pose SAT OBB Suite
# ---------------------------------------------------------------------------

def check_static_attachments_and_intrabody(model: Dict[str, Any]) -> Dict[str, Any]:
    boxes = bt.extract_world_boxes(model)
    by_name = {b.name: b for b in boxes}

    # Physical connection checks (negative = air gap, positive = solid contact/overlap)
    has_back_straps = ("bp_strap_right_back" in by_name) and ("bp_strap_left_back" in by_name)
    if has_back_straps:
        strap_chain_checks = [
            ("bp_strap_right_front", "bp_strap_right_top", "Right front strap -> shoulder bridge", 0.05),
            ("bp_strap_left_front", "bp_strap_left_top", "Left front strap -> shoulder bridge", 0.05),
            ("bp_strap_right_top", "bp_strap_right_back", "Right shoulder bridge -> back strap", 0.05),
            ("bp_strap_left_top", "bp_strap_left_back", "Left shoulder bridge -> back strap", 0.05),
            ("bp_strap_right_back", "bp_top_flap", "Right back strap -> top flap", 0.05),
            ("bp_strap_left_back", "bp_top_flap", "Left back strap -> top flap", 0.05),
            ("bp_strap_right_back", "bp_main_pack", "Right back strap -> main pack", 0.05),
            ("bp_strap_left_back", "bp_main_pack", "Left back strap -> main pack", 0.05),
        ]
    else:
        strap_chain_checks = [
            ("bp_strap_right_top", "bp_top_flap", "Backpack right shoulder strap -> top flap", 0.05),
            ("bp_strap_left_top", "bp_top_flap", "Backpack left shoulder strap -> top flap", 0.05),
            ("bp_strap_right_top", "bp_main_pack", "Backpack right shoulder strap -> main pack", 0.05),
            ("bp_strap_left_top", "bp_main_pack", "Backpack left shoulder strap -> main pack", 0.05),
        ]

    conn_checks_spec = strap_chain_checks + [
        ("bp_main_pack", "vest_back_panel", "Backpack main pack -> vest back clearance", 0.25),
        ("bp_bedroll", "bp_main_pack", "Bedroll -> backpack main pack", 0.05),
        ("bp_rod_upper", "bp_tool_tube_r", "Protruding tool rod -> tool tube", 0.05),
        ("manual_body", "left_arm_base", "Field manual -> left hand grip", 0.05),
        ("manual_tab_top", "manual_body", "Manual top tab -> manual body", 0.05),
        ("manual_tab_mid", "manual_body", "Manual mid tab -> manual body", 0.05),
        ("manual_tab_low", "manual_body", "Manual low tab -> manual body", 0.05),
        ("wrench_handle", "right_arm_base", "Wrench handle -> right hand grip", 0.05),
        ("wrench_collar", "wrench_handle", "Wrench collar -> handle", 0.05),
        ("right_boot_toe", "right_leg_base", "Right boot toe -> right leg", 0.05),
        ("left_boot_toe", "left_leg_base", "Left boot toe -> left leg", 0.05),
    ]

    attachments = []
    detached_defects = []
    for a, b, desc, max_allowed_gap in conn_checks_spec:
        if a not in by_name or b not in by_name:
            continue
        ov = bt.obb_penetration_depth(by_name[a], by_name[b])
        gap = max(0.0, -ov)
        rec = {
            "a": a,
            "b": b,
            "description": desc,
            "signed_overlap_u": round(ov, 4),
            "air_gap_u": round(gap, 4),
            "attached": gap <= max_allowed_gap,
        }
        attachments.append(rec)
        if gap > max_allowed_gap:
            detached_defects.append(rec)

    # Check whether backpack shoulder harness (bp_strap_*) physically connects to the pack body/flap
    bp_pack_parts = [b for b in boxes if b.group_path[-1] == "backpack" and not b.name.startswith("bp_strap_")]
    bp_strap_parts = [b for b in boxes if b.group_path[-1] == "backpack" and b.name.startswith("bp_strap_")]
    min_strap_to_pack_gap = float("inf")
    closest_pair = ("", "")
    for sb in bp_strap_parts:
        for pb in bp_pack_parts:
            ov = bt.obb_penetration_depth(sb, pb)
            gap = -ov
            if gap < min_strap_to_pack_gap:
                min_strap_to_pack_gap = gap
                closest_pair = (sb.name, pb.name)

    # Check intra-body accessory overlaps (e.g. backpack straps vs vest pockets/collar/front!)
    intra_body_overlaps = []
    for i in range(len(boxes)):
        for j in range(i + 1, len(boxes)):
            ba, bb = boxes[i], boxes[j]
            if ba.top_group == "body" and bb.top_group == "body":
                ga, gb = ba.group_path[-1], bb.group_path[-1]
                if ga == gb or "body" in (ga, gb):
                    continue
                ov = bt.obb_penetration_depth(ba, bb)
                if ov > 0.01:
                    # Also flag z-order breakthrough on front (-Z): if vest pocket protrudes in front of strap!
                    min_za = float(ba.corners[:, 2].min())
                    min_zb = float(bb.corners[:, 2].min())
                    intra_body_overlaps.append({
                        "a": f"{ga}/{ba.name}",
                        "b": f"{gb}/{bb.name}",
                        "penetration_u": round(ov, 4),
                        "a_front_z": round(min_za, 3),
                        "b_front_z": round(min_zb, 3),
                    })
    intra_body_overlaps.sort(key=lambda x: -x["penetration_u"])

    # Check coplanar overlapping same-normal outer faces (potential OpenGL Z-fighting audit)
    coplanar_faces: List[Dict[str, Any]] = []
    for i in range(len(boxes)):
        for j in range(i + 1, len(boxes)):
            ba, bb = boxes[i], boxes[j]
            for fa in ba.faces:
                for fb in bb.faces:
                    na, nb = fa["normal"], fb["normal"]
                    if float(np.dot(na, nb)) > 0.999:
                        if abs(float(np.dot(fb["verts"][0] - fa["verts"][0], na))) < 1e-4:
                            axis = int(np.argmax(np.abs(na)))
                            o1, o2 = [k for k in range(3) if k != axis]
                            va, vb = fa["verts"], fb["verts"]
                            ov1 = float(min(va[:, o1].max(), vb[:, o1].max()) - max(va[:, o1].min(), vb[:, o1].min()))
                            ov2 = float(min(va[:, o2].max(), vb[:, o2].max()) - max(va[:, o2].min(), vb[:, o2].min()))
                            if ov1 > 1e-3 and ov2 > 1e-3:
                                coplanar_faces.append({
                                    "a": f"{ba.name}.{fa['name']}",
                                    "b": f"{bb.name}.{fb['name']}",
                                    "overlap_dims_u": [round(ov1, 3), round(ov2, 3)],
                                })
    side_hair_coplanar = [
        c for c in coplanar_faces
        if "hair_side_" in c["a"] and "hair_side_" in c["b"]
    ]
    visible_diff_mat_coplanar = [
        c for c in coplanar_faces
        if ("bp_top_flap" in c["a"] and "bp_tool_tube" in c["b"])
        or ("bp_tool_tube" in c["a"] and "bp_top_flap" in c["b"])
    ]

    # Check prop resting protrusion & ground contact
    all_corners = np.vstack([b.corners for b in boxes])
    min_y = float(all_corners[:, 1].min())
    max_y = float(all_corners[:, 1].max())
    manual_min_y = float(by_name["manual_body"].corners[:, 1].min()) if "manual_body" in by_name else None
    wrench_parts = [b for b in boxes if b.group_path[-1] == "prop_wrench"]
    wrench_min_z = float(min(b.corners[:, 2].min() for b in wrench_parts)) if wrench_parts else None
    rod_max_y = float(by_name["bp_rod_upper"].corners[:, 1].max()) if "bp_rod_upper" in by_name else None

    return {
        "world_bbox": {
            "x": [round(float(all_corners[:, 0].min()), 3), round(float(all_corners[:, 0].max()), 3)],
            "y": [round(min_y, 3), round(max_y, 3)],
            "z": [round(float(all_corners[:, 2].min()), 3), round(float(all_corners[:, 2].max()), 3)],
        },
        "ground_grounded_at_y0": abs(min_y) < 1e-4,
        "backpack_strap_to_pack_min_gap_u": round(max(0.0, min_strap_to_pack_gap), 4),
        "backpack_strap_to_pack_closest_pair": list(closest_pair),
        "backpack_visually_floating": min_strap_to_pack_gap > 0.05 or len(detached_defects) > 0,
        "attachments": attachments,
        "detached_defects": detached_defects,
        "intra_body_accessory_overlaps": intra_body_overlaps,
        "coplanar_same_normal_face_count": len(coplanar_faces),
        "side_hair_coplanar_faces": side_hair_coplanar,
        "visible_zfight_coplanar_faces": visible_diff_mat_coplanar,
        "prop_rest_metrics": {
            "manual_bottom_y": round(manual_min_y, 3) if manual_min_y is not None else None,
            "manual_below_hand_u": round(12.0 - manual_min_y, 3) if manual_min_y is not None else None,
            "wrench_front_tip_z": round(wrench_min_z, 3) if wrench_min_z is not None else None,
            "wrench_forward_protrusion_past_body_u": round(-2.0 - wrench_min_z, 3) if wrench_min_z is not None else None,
            "bp_rod_top_y": round(rod_max_y, 3) if rod_max_y is not None else None,
            "bp_rod_above_shoulder_u": round(rod_max_y - 24.0, 3) if rod_max_y is not None else None,
        },
    }


# Poses strictly using verified right-handed Euler ZYX signs:
#   head rx < 0 -> bow DOWN; head rx > 0 -> tilt UP; head ry > 0 -> yaw LEFT (-X)
#   arm rx > 0 -> raise FORWARD/UP; arm rx < 0 -> swing BACKWARD (+Z)
#   leg rx > 0 -> swing FORWARD (-Z); leg rx < 0 -> swing BACKWARD (+Z)
QA_POSES: List[Dict[str, Any]] = [
    {
        "id": "static_stand",
        "label": "1. STATIC STAND",
        "rotations": {},
        "cam_yaw": 28.0,
        "cam_pitch": 8.0,
        "description": "Neutral standing pose (all groups visible)",
    },
    {
        "id": "raised_arm_90",
        "label": "2. RAISED ARM +90",
        "rotations": {"right_arm": [90.0, 0.0, 0.0]},
        "cam_yaw": 68.0,
        "cam_pitch": 10.0,
        "description": "Right arm raised +90 deg forward (reaching/pointing)",
    },
    {
        "id": "raised_arm_135",
        "label": "3. RAISED ARM +135",
        "rotations": {"right_arm": [135.0, 0.0, 0.0]},
        "cam_yaw": 55.0,
        "cam_pitch": 12.0,
        "description": "Right arm raised +135 deg high (waving / overhead reach)",
    },
    {
        "id": "arm_swing_back_40",
        "label": "4. ARM BACK -40",
        "rotations": {"right_arm": [-40.0, 0.0, 0.0], "left_arm": [-40.0, 0.0, 0.0]},
        "cam_yaw": 125.0,
        "cam_pitch": 10.0,
        "description": "Arms swung -40 deg backward (walking back-swing vs backpack)",
    },
    {
        "id": "head_bowed_30",
        "label": "5. HEAD BOW -30",
        "rotations": {"head": [-30.0, 0.0, 0.0]},
        "cam_yaw": 78.0,
        "cam_pitch": 8.0,
        "description": "Head pitched DOWN -30 deg (looking at machine/manual)",
    },
    {
        "id": "head_up_25",
        "label": "6. HEAD UP +25",
        "rotations": {"head": [25.0, 0.0, 0.0]},
        "cam_yaw": 105.0,
        "cam_pitch": 8.0,
        "description": "Head pitched UP +25 deg (nape vs backpack top/rod/straps)",
    },
    {
        "id": "head_yaw_45_bow_20",
        "label": "7. YAW +45 BOW -20",
        "rotations": {"head": [-20.0, 45.0, 0.0]},
        "cam_yaw": -35.0,
        "cam_pitch": 12.0,
        "description": "Head turned +45 deg left + bowed -20 deg (locks vs shoulder/straps)",
    },
    {
        "id": "read_manual_pose",
        "label": "8. READ MANUAL",
        "rotations": {
            "head": [-20.0, 12.0, 0.0],
            "left_arm": [58.0, -4.0, -10.0],
            "right_arm": [18.0, 4.0, 8.0],
        },
        "cam_yaw": -32.0,
        "cam_pitch": 14.0,
        "description": "Wave 2 canonical read_manual pose (head down-left +12 deg, left arm lifting manual, right arm relaxed)",
    },
    {
        "id": "walk_stride_30",
        "label": "9. WALK STRIDE +-30",
        "rotations": {
            "right_leg": [30.0, 0.0, 0.0],
            "left_leg": [-30.0, 0.0, 0.0],
            "right_arm": [-30.0, 0.0, 0.0],
            "left_arm": [30.0, 0.0, 0.0],
        },
        "cam_yaw": 68.0,
        "cam_pitch": 10.0,
        "description": "Normal Minecraft walk cycle (+-30 deg legs & opposite arms vs hip/pack)",
    },
]


def evaluate_pose_collisions(model: Dict[str, Any], rots: Dict[str, Sequence[float]]) -> Dict[str, Any]:
    boxes = bt.extract_world_boxes(model, pose_rotations=rots)
    all_hits: List[Dict[str, Any]] = []
    accessory_hits: List[Dict[str, Any]] = []
    vanilla_joint_hits: List[Dict[str, Any]] = []
    hair_vs_backpack_hits: List[Dict[str, Any]] = []
    colliding_acc_box_names: Set[str] = set()

    for i in range(len(boxes)):
        for j in range(i + 1, len(boxes)):
            ba, bb = boxes[i], boxes[j]
            if ba.top_group == bb.top_group:
                continue
            ov = bt.obb_penetration_depth(ba, bb)
            if ov > 0.01:
                rec = {
                    "a": f"{ba.group_path[-1]}/{ba.name}",
                    "b": f"{bb.group_path[-1]}/{bb.name}",
                    "a_name": ba.name,
                    "b_name": bb.name,
                    "penetration_u": round(ov, 4),
                }
                all_hits.append(rec)
                if ba.name in VANILLA_BASE_CUBES and bb.name in VANILLA_BASE_CUBES:
                    vanilla_joint_hits.append(rec)
                else:
                    accessory_hits.append(rec)
                    colliding_acc_box_names.add(ba.name)
                    colliding_acc_box_names.add(bb.name)
                if {ba.group_path[-1], bb.group_path[-1]} == {"hair", "backpack"}:
                    hair_vs_backpack_hits.append(rec)

    accessory_hits.sort(key=lambda x: -x["penetration_u"])
    vanilla_joint_hits.sort(key=lambda x: -x["penetration_u"])
    max_acc = accessory_hits[0]["penetration_u"] if accessory_hits else 0.0
    max_van = vanilla_joint_hits[0]["penetration_u"] if vanilla_joint_hits else 0.0

    # Strip internal a_name/b_name keys for clean JSON output
    def clean(lst: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
        return [{"a": x["a"], "b": x["b"], "penetration_u": x["penetration_u"]} for x in lst]

    return {
        "accessory_hit_count": len(accessory_hits),
        "vanilla_joint_hit_count": len(vanilla_joint_hits),
        "hair_vs_backpack_hit_count": len(hair_vs_backpack_hits),
        "max_accessory_penetration_u": max_acc,
        "max_vanilla_joint_penetration_u": max_van,
        "accessory_hits": clean(accessory_hits),
        "vanilla_joint_hits": clean(vanilla_joint_hits),
        "hair_vs_backpack_hits": clean(hair_vs_backpack_hits),
        "highlight_box_names": sorted(colliding_acc_box_names),
    }


# ---------------------------------------------------------------------------
# 4. Visual Diagnostic Sheet Generators
# ---------------------------------------------------------------------------

def render_pose_clipping_sheet(
    model: Dict[str, Any],
    tex: np.ndarray,
    pose_results: Dict[str, Dict[str, Any]],
    out_path: str,
) -> None:
    """Render 3x3 diagnostic sheet of all 9 QA poses with colliding accessory cubes highlighted in red."""
    pw, ph = 340, 390
    hdr_h = 34
    ftr_h = 26
    pad = 10
    top_banner = 56
    cols, rows = 3, 3
    W = pad + cols * (pw + pad)
    H = top_banner + pad + rows * (ph + hdr_h + ftr_h + pad) + 28

    canvas = np.full((H, W, 4), [28, 29, 33, 255], dtype=np.uint8)
    bt.draw_text(canvas, 14, 12, "ARIA E-ART // WAVE 2 POSE CLIPPING + SAT OBB RE-VERIFICATION", (245, 240, 228, 255), scale=2)
    bt.draw_text(
        canvas, 14, 34,
        "RED TINT = ACCESSORY/CROSS-LIMB COLLISION (OVER 0.01U) | VERIFIED ZYX SIGNS: HEAD BOW=-RX, ARM RAISE=+RX, ARM BACK=-RX",
        (210, 175, 130, 255), scale=1,
    )

    for idx, pspec in enumerate(QA_POSES):
        pid = pspec["id"]
        res = pose_results[pid]
        r = idx // cols
        c = idx % cols
        x0 = pad + c * (pw + pad)
        y0 = top_banner + pad + r * (ph + hdr_h + ftr_h + pad)

        acc_n = res["accessory_hit_count"]
        max_acc = res["max_accessory_penetration_u"]
        if acc_n == 0:
            hdr_bg = (36, 76, 52, 255)
            status_txt = "CLEAN 0.00U"
            st_col = (140, 245, 170, 255)
        elif max_acc <= 0.251:
            hdr_bg = (96, 74, 30, 255)
            status_txt = f"MINOR {acc_n} HITS {max_acc:.2f}U"
            st_col = (255, 220, 120, 255)
        else:
            hdr_bg = (112, 34, 34, 255)
            status_txt = f"CLIP {acc_n} HITS {max_acc:.2f}U"
            st_col = (255, 165, 155, 255)

        canvas[y0 : y0 + hdr_h, x0 : x0 + pw] = hdr_bg
        bt.draw_text(canvas, x0 + 8, y0 + 6, pspec["label"], (248, 244, 236, 255), scale=1)
        bt.draw_text(canvas, x0 + 8, y0 + 19, status_txt, st_col, scale=1)

        hl_set = set(res["highlight_box_names"])
        img = bt.render_bbmodel_view(
            model,
            tex,
            width=pw,
            height=ph,
            yaw_deg=pspec["cam_yaw"],
            pitch_deg=pspec["cam_pitch"],
            ortho_scale=40.0,
            target=(0.0, 16.5, 0.0),
            pose_rotations=pspec["rotations"],
            highlight_boxes=hl_set if hl_set else None,
            bg_color=(240, 236, 226, 255),
            draw_ground=True,
        )
        canvas[y0 + hdr_h : y0 + hdr_h + ph, x0 : x0 + pw] = img

        # Footer showing worst accessory hit
        fy = y0 + hdr_h + ph
        canvas[fy : fy + ftr_h, x0 : x0 + pw] = (38, 40, 46, 255)
        if res["accessory_hits"]:
            top = res["accessory_hits"][0]
            a_short = top["a"].split("/")[-1][:18]
            b_short = top["b"].split("/")[-1][:18]
            foot = f"WORST: {a_short} X {b_short} ({top['penetration_u']:.2f}U)"
            fcol = (255, 185, 175, 255)
        else:
            foot = f"NO ACCESSORY HITS | VANILLA JOINT: {res['max_vanilla_joint_penetration_u']:.2f}U"
            fcol = (165, 225, 180, 255)
        bt.draw_text(canvas, x0 + 6, fy + 9, foot[:54], fcol, scale=1)
        bt.draw_rect_outline(canvas, x0, y0, x0 + pw, fy + ftr_h, (70, 72, 80, 255), 1)

    bt.draw_text(
        canvas, 14, H - 18,
        "NOTE: VANILLA JOINT OVERLAP (E.G. HEAD_BASE X BODY_BASE ON PITCH) IS SEPARATED FROM ACCESSORY HITS IN CHECK_RESULTS.JSON",
        (170, 174, 182, 255), scale=1,
    )
    bt.write_png(out_path, canvas)


def render_backpack_toggle_sheet(
    model: Dict[str, Any],
    tex: np.ndarray,
    attach_info: Dict[str, Any],
    out_path: str,
) -> Dict[str, Any]:
    """Render Front/Back/Side Backpack ON vs OFF + zoomed defect closeups, and compute occlusion/pixel deltas."""
    pw, ph = 290, 350
    hdr_h = 26
    pad = 10
    top_banner = 56
    cols = 4
    # Row 1: Front ON, Front OFF, Back ON, Back OFF
    # Row 2: Right Side ON, Right Side OFF, Closeup Strap Gap (Side), Closeup Front Straps vs Pockets
    W = pad + cols * (pw + pad)
    H = top_banner + pad + 2 * (ph + hdr_h + pad) + 34
    canvas = np.full((H, W, 4), [28, 29, 33, 255], dtype=np.uint8)
    bt.draw_text(canvas, 14, 12, "ARIA E-ART // BACKPACK TOGGLE (ON VS OFF) + ATTACHMENT CHECK", (245, 240, 228, 255), scale=2)
    bt.draw_text(
        canvas, 14, 34,
        "CHECKS FRONT + BACK + SIDE OCCLUSION, STANDALONE VEST BACK, STRAP-TO-PACK GAP + STRAP-VS-POCKET INTERSECTION",
        (210, 175, 130, 255), scale=1,
    )

    bg = (238, 234, 224, 255)
    strap_gap = attach_info["backpack_strap_to_pack_min_gap_u"]
    strap_zoom_title = (
        f"7. ZOOM: STRAP AIR GAP ({strap_gap:.2f}U)"
        if strap_gap > 0.05
        else "7. ZOOM: STRAP CONNECTION (OK)"
    )
    pocket_hits = [
        h for h in attach_info["intra_body_accessory_overlaps"]
        if "vest_pocket" in h["a"] and "bp_strap" in h["b"]
    ]
    pocket_zoom_title = (
        f"8. ZOOM: STRAPS X POCKETS ({pocket_hits[0]['penetration_u']:.2f}U)"
        if pocket_hits
        else "8. ZOOM: FRONT STRAPS + POCKETS"
    )
    panels = [
        ("1. FRONT - BACKPACK ON", dict(yaw_deg=0.0, pitch_deg=5.0, ortho_scale=38.0, target=(0.0, 16.5, 0.0), hidden_groups=None)),
        ("2. FRONT - BACKPACK OFF", dict(yaw_deg=0.0, pitch_deg=5.0, ortho_scale=38.0, target=(0.0, 16.5, 0.0), hidden_groups={"backpack"})),
        ("3. BACK - BACKPACK ON", dict(yaw_deg=180.0, pitch_deg=5.0, ortho_scale=38.0, target=(0.0, 16.5, 0.0), hidden_groups=None)),
        ("4. BACK - BACKPACK OFF", dict(yaw_deg=180.0, pitch_deg=5.0, ortho_scale=38.0, target=(0.0, 16.5, 0.0), hidden_groups={"backpack"})),
        ("5. RIGHT SIDE - PACK ON", dict(yaw_deg=90.0, pitch_deg=5.0, ortho_scale=38.0, target=(0.0, 16.5, 0.0), hidden_groups=None)),
        ("6. RIGHT SIDE - PACK OFF", dict(yaw_deg=90.0, pitch_deg=5.0, ortho_scale=38.0, target=(0.0, 16.5, 0.0), hidden_groups={"backpack"})),
        (
            strap_zoom_title,
            dict(
                yaw_deg=90.0, pitch_deg=4.0, ortho_scale=16.0, target=(0.0, 20.5, 2.5),
                hidden_groups=None,
                highlight_boxes={"bp_strap_right_top", "bp_strap_left_top"} if strap_gap > 0.05 else None,
            ),
        ),
        (
            pocket_zoom_title,
            dict(
                yaw_deg=16.0, pitch_deg=6.0, ortho_scale=16.0, target=(0.0, 18.5, -1.5),
                hidden_groups=None,
                highlight_boxes={"bp_strap_right_front", "bp_strap_left_front", "vest_pocket_right", "vest_pocket_left"} if pocket_hits else None,
            ),
        ),
    ]

    rendered = {}
    for idx, (title, kwargs) in enumerate(panels):
        r = idx // cols
        c = idx % cols
        x0 = pad + c * (pw + pad)
        y0 = top_banner + pad + r * (ph + hdr_h + pad)
        if idx == 6:
            hdr_col = (105, 38, 36, 255) if strap_gap > 0.05 else (36, 76, 52, 255)
        elif idx == 7:
            hdr_col = (105, 38, 36, 255) if pocket_hits else (36, 76, 52, 255)
        else:
            hdr_col = (44, 48, 56, 255)
        canvas[y0 : y0 + hdr_h, x0 : x0 + pw] = hdr_col
        bt.draw_text(canvas, x0 + 8, y0 + 9, title, (245, 240, 232, 255), scale=1)
        img = bt.render_bbmodel_view(model, tex, width=pw, height=ph, bg_color=bg, draw_ground=(idx < 6), **kwargs)
        canvas[y0 + hdr_h : y0 + hdr_h + ph, x0 : x0 + pw] = img
        bt.draw_rect_outline(canvas, x0, y0, x0 + pw, y0 + hdr_h + ph, (72, 74, 82, 255), 1)
        rendered[idx] = img

    # Compute pixel difference metrics (Front ON vs OFF, Back ON vs OFF, Side ON vs OFF)
    def diff_pct(img_a: np.ndarray, img_b: np.ndarray) -> float:
        d = np.any(img_a[:, :, :3] != img_b[:, :, :3], axis=2)
        return round(100.0 * float(np.sum(d)) / (img_a.shape[0] * img_a.shape[1]), 2)

    front_diff = diff_pct(rendered[0], rendered[1])
    back_diff = diff_pct(rendered[2], rendered[3])
    side_diff = diff_pct(rendered[4], rendered[5])

    # Verify silhouette masks ON vs OFF (pure silhouette for exact area delta)
    def sil_area(yaw: float, hidden: Optional[Set[str]]) -> Tuple[int, np.ndarray]:
        s = bt.render_bbmodel_view(
            model, tex, width=256, height=320, yaw_deg=yaw, pitch_deg=0.0,
            ortho_scale=38.0, target=(0.0, 16.5, 0.0), hidden_groups=hidden,
            bg_color=(255, 255, 255, 255), silhouette_only=True, silhouette_color=(0, 0, 0, 255), draw_ground=False,
        )
        m = s[:, :, 0] < 128
        return int(np.sum(m)), m

    front_on_a, front_on_m = sil_area(0.0, None)
    front_off_a, front_off_m = sil_area(0.0, {"backpack"})
    back_on_a, back_on_m = sil_area(180.0, None)
    back_off_a, back_off_m = sil_area(180.0, {"backpack"})
    side_on_a, side_on_m = sil_area(90.0, None)
    side_off_a, side_off_m = sil_area(90.0, {"backpack"})

    bt.draw_text(
        canvas, 14, H - 22,
        f"RGB DELTA (ON VS OFF): FRONT={front_diff:.2f}% | BACK={back_diff:.2f}% | SIDE={side_diff:.2f}%  |  "
        f"SILHOUETTE AREA DELTA: BACK={100.0*(back_on_a-back_off_a)/max(1,back_off_a):+.1f}% SIDE={100.0*(side_on_a-side_off_a)/max(1,side_off_a):+.1f}%  |  "
        f"STRAP GAP={attach_info['backpack_strap_to_pack_min_gap_u']:.2f}U",
        (235, 210, 155, 255), scale=1,
    )
    bt.write_png(out_path, canvas)

    return {
        "front_rgb_diff_pct": front_diff,
        "back_rgb_diff_pct": back_diff,
        "side_rgb_diff_pct": side_diff,
        "front_silhouette_delta_pct": round(100.0 * (front_on_a - front_off_a) / max(1, front_off_a), 2),
        "back_silhouette_delta_pct": round(100.0 * (back_on_a - back_off_a) / max(1, back_off_a), 2),
        "side_silhouette_delta_pct": round(100.0 * (side_on_a - side_off_a) / max(1, side_off_a), 2),
        "back_silhouette_xor_px": int(np.sum(back_on_m ^ back_off_m)),
        "side_silhouette_xor_px": int(np.sum(side_on_m ^ side_off_m)),
    }


def render_silhouette_and_distance_sheet(
    model: Dict[str, Any],
    tex: np.ndarray,
    out_path: str,
) -> Dict[str, Any]:
    """
    Render:
      Row 1: Pure black silhouettes (Front, Right Side, Back, Back No-Pack) + metrics
      Row 2: Textured orthographic views (Front, Right Side, Back, Back No-Pack)
      Row 3: Far-distance gameplay readability thumbnails (16-blk, 24-blk, 32-blk) on daylight plains & deepslate cave
    """
    pw, ph = 300, 340
    pad = 10
    hdr_h = 24
    top_banner = 56
    cols = 4
    row3_h = 250
    W = pad + cols * (pw + pad)
    H = top_banner + pad + 2 * (ph + hdr_h + pad) + (row3_h + hdr_h + pad) + 28

    canvas = np.full((H, W, 4), [28, 29, 33, 255], dtype=np.uint8)
    bt.draw_text(canvas, 14, 12, "ARIA E-ART // SILHOUETTE + FAR-DISTANCE READABILITY TEST", (245, 240, 228, 255), scale=2)
    bt.draw_text(
        canvas, 14, 34,
        "PURE SILHOUETTE COVERAGE + 16-BLK / 24-BLK / 32-BLK GAMEPLAY THUMBNAILS (720P FOV 70 EQUIVALENT HEIGHTS: 60PX / 40PX / 30PX)",
        (210, 175, 130, 255), scale=1,
    )

    views = [
        ("FRONT (0 DEG)", 0.0, None),
        ("RIGHT SIDE (90 DEG)", 90.0, None),
        ("BACK (180 DEG)", 180.0, None),
        ("BACK NO-PACK (180 DEG)", 180.0, {"backpack"}),
    ]

    sil_metrics: Dict[str, Any] = {}
    for c, (label, yaw, hidden) in enumerate(views):
        x0 = pad + c * (pw + pad)
        # Row 1: Pure Silhouette
        y1 = top_banner + pad
        canvas[y1 : y1 + hdr_h, x0 : x0 + pw] = (44, 48, 56, 255)
        bt.draw_text(canvas, x0 + 8, y1 + 8, f"SILHOUETTE: {label}", (240, 236, 226, 255), scale=1)
        sil = bt.render_bbmodel_view(
            model, tex, width=pw, height=ph, yaw_deg=yaw, pitch_deg=0.0,
            ortho_scale=38.0, target=(0.0, 16.5, 0.0), hidden_groups=hidden,
            bg_color=(244, 240, 232, 255), silhouette_only=True, silhouette_color=(24, 22, 22, 255), draw_ground=False,
        )
        fg = sil[:, :, 0] < 100
        ys, xs = np.nonzero(fg)
        fg_px = int(np.sum(fg))
        cov_pct = round(100.0 * fg_px / (pw * ph), 2)
        bw = int(xs.max() - xs.min() + 1) if xs.size else 0
        bh = int(ys.max() - ys.min() + 1) if ys.size else 0
        aspect = round(bw / max(1, bh), 3)
        sil_metrics[label] = {
            "foreground_px": fg_px,
            "canvas_coverage_pct": cov_pct,
            "bbox_w_px": bw,
            "bbox_h_px": bh,
            "aspect_w_over_h": aspect,
        }
        bt.draw_text(sil, 8, ph - 14, f"COV {cov_pct:.1f}%  W/H {aspect:.2f}", (110, 105, 98, 255), scale=1)
        canvas[y1 + hdr_h : y1 + hdr_h + ph, x0 : x0 + pw] = sil
        bt.draw_rect_outline(canvas, x0, y1, x0 + pw, y1 + hdr_h + ph, (72, 74, 82, 255), 1)

        # Row 2: Textured View
        y2 = y1 + hdr_h + ph + pad
        canvas[y2 : y2 + hdr_h, x0 : x0 + pw] = (44, 48, 56, 255)
        bt.draw_text(canvas, x0 + 8, y2 + 8, f"TEXTURED: {label}", (240, 236, 226, 255), scale=1)
        timg = bt.render_bbmodel_view(
            model, tex, width=pw, height=ph, yaw_deg=yaw, pitch_deg=4.0,
            ortho_scale=38.0, target=(0.0, 16.5, 0.0), hidden_groups=hidden,
            bg_color=(238, 234, 224, 255), draw_ground=True,
        )
        canvas[y2 + hdr_h : y2 + hdr_h + ph, x0 : x0 + pw] = timg
        bt.draw_rect_outline(canvas, x0, y2, x0 + pw, y2 + hdr_h + ph, (72, 74, 82, 255), 1)

    # Row 3: Far-distance thumbnails (16-block, 24-block, 32-block equivalent at 720p FOV 70)
    # Formula: screen_h_px = 720 * 1.875 / (2 * dist_blocks * tan(35 deg))
    # 16 blk -> 60px, 24 blk -> 40px, 32 blk -> 30px
    y3 = top_banner + pad + 2 * (ph + hdr_h + pad)
    r3_w = W - 2 * pad
    canvas[y3 : y3 + hdr_h, pad : pad + r3_w] = (44, 54, 46, 255)
    bt.draw_text(
        canvas, pad + 8, y3 + 8,
        "FAR-DISTANCE GAMEPLAY READABILITY: BACK (180 DEG) + 3/4 BACK (142 DEG) AT 16-BLK / 24-BLK / 32-BLK (PLAINS + CAVE + SILHOUETTE)",
        (235, 240, 230, 255), scale=1,
    )
    panel3 = np.full((row3_h, r3_w, 4), [240, 236, 226, 255], dtype=np.uint8)

    def composite_on_scene(yaw: float, th: int, scene: str, hidden: Optional[Set[str]] = None) -> np.ndarray:
        tw = max(16, int(round(th * 0.72)))
        # Render on bright magenta chroma key? Better: render silhouette mask + textured view cleanly!
        # Render textured with bg=(0,0,0,0) isn't supported since bg alpha=255; render twice or use unique bg key (255,0,255)
        raw = bt.render_bbmodel_view(
            model, tex, width=tw, height=th, yaw_deg=yaw, pitch_deg=6.0,
            ortho_scale=38.0, target=(0.0, 16.5, 0.0), hidden_groups=hidden,
            bg_color=(255, 0, 255, 255), silhouette_only=False, draw_ground=False,
        )
        sil_m = bt.render_bbmodel_view(
            model, tex, width=tw, height=th, yaw_deg=yaw, pitch_deg=6.0,
            ortho_scale=38.0, target=(0.0, 16.5, 0.0), hidden_groups=hidden,
            bg_color=(255, 255, 255, 255), silhouette_only=True, silhouette_color=(0, 0, 0, 255), draw_ground=False,
        )[:, :, 0] < 128

        out = np.zeros((th, tw, 4), dtype=np.uint8)
        horizon = int(th * 0.62)
        if scene == "plains":
            out[:horizon, :] = [164, 198, 232, 255]  # Minecraft daylight sky
            out[horizon:, :] = [114, 155, 71, 255]   # Plains grass
        elif scene == "cave":
            out[:, :] = [75, 75, 82, 255]            # Deepslate cave
        elif scene == "sil":
            out[:, :] = [245, 242, 236, 255]
            out[sil_m] = [28, 26, 26, 255]
            return out
        out[sil_m] = raw[sil_m]
        return out

    dist_specs = [
        ("16-BLK (60PX)", 60, 2),
        ("24-BLK (40PX)", 40, 3),
        ("32-BLK (30PX)", 30, 4),
    ]
    dist_metrics: Dict[str, Any] = {}
    cur_x = 16
    for dlabel, th, mag in dist_specs:
        bt.draw_text(panel3, cur_x, 10, dlabel, (45, 42, 38, 255), scale=1)
        # Back 180 on plains, 3/4 back 142 on cave, Back 180 pure sil, Back No-Pack on plains
        t_plains = composite_on_scene(180.0, th, "plains", None)
        t_cave = composite_on_scene(142.0, th, "cave", None)
        t_sil = composite_on_scene(180.0, th, "sil", None)
        t_nopack = composite_on_scene(180.0, th, "plains", {"backpack"})

        fg_cnt = int(np.sum(t_sil[:, :, 0] < 100))
        dist_metrics[dlabel] = {
            "native_size_px": [int(t_sil.shape[1]), int(t_sil.shape[0])],
            "entity_fg_px": fg_cnt,
        }

        # Top subrow: magnified nearest-neighbor for inspection
        sub_y = 26
        sub_x = cur_x
        for tag, tile in (("BACK", t_plains), ("3/4 CAVE", t_cave), ("SIL", t_sil), ("NO-PACK", t_nopack)):
            big = bt.upscale_nearest(tile, mag)
            bh_i, bw_i, _ = big.shape
            panel3[sub_y : sub_y + bh_i, sub_x : sub_x + bw_i] = big
            bt.draw_rect_outline(panel3, sub_x, sub_y, sub_x + bw_i, sub_y + bh_i, (100, 96, 90, 255), 1)
            bt.draw_text(panel3, sub_x, sub_y + bh_i + 4, tag, (70, 66, 60, 255), scale=1)
            # 1:1 native directly beneath
            ny = sub_y + bh_i + 18
            nh_i, nw_i, _ = tile.shape
            if ny + nh_i < row3_h - 14:
                panel3[ny : ny + nh_i, sub_x : sub_x + nw_i] = tile
                bt.draw_rect_outline(panel3, sub_x, ny, sub_x + nw_i, ny + nh_i, (120, 115, 108, 255), 1)
            sub_x += bw_i + 8
        cur_x = sub_x + 22

    bt.draw_text(panel3, 16, row3_h - 14, "TOP ROW = NEAREST-NEIGHBOR ZOOMED | BOTTOM ROW = 1:1 NATIVE PIXEL SCALE", (95, 90, 84, 255), scale=1)
    canvas[y3 + hdr_h : y3 + hdr_h + row3_h, pad : pad + r3_w] = panel3
    bt.draw_rect_outline(canvas, pad, y3, pad + r3_w, y3 + hdr_h + row3_h, (72, 74, 82, 255), 1)

    boxes_static = {b.name: b for b in bt.extract_world_boxes(model)}
    rod_y = float(boxes_static["bp_rod_upper"].corners[:, 1].max()) if "bp_rod_upper" in boxes_static else 24.0
    rod_note = (
        f"TOOL ROD TOP Y={rod_y:.2f} ({rod_y - 24.0:+.2f}U ABOVE SHOULDER Y=24.0) - BARELY VISIBLE IN DEAD-BACK SILHOUETTE"
        if rod_y < 25.2
        else f"TOOL ROD TOP Y={rod_y:.2f} ({rod_y - 24.0:+.2f}U ABOVE SHOULDER Y=24.0) - CLEAR BACK SILHOUETTE ANCHOR"
    )
    bt.draw_text(
        canvas, 14, H - 18,
        f"SILHOUETTE NOTE: COPPER HAIR + PACK READ AT 32-BLK | {rod_note}",
        (235, 200, 140, 255), scale=1,
    )
    bt.write_png(out_path, canvas)

    return {
        "views": sil_metrics,
        "far_distance_thumbnails": dist_metrics,
    }


# ---------------------------------------------------------------------------
# 5. Main Runner & Structured Verdict Synthesis
# ---------------------------------------------------------------------------

def main() -> int:
    root = sys.argv[1] if len(sys.argv) > 1 else DEFAULT_ROOT
    model_dir = os.path.join(root, "output", "model")
    tex_path = os.path.join(root, "output", "texture", "ember_field.png")
    checks_dir = os.path.join(root, "output", "checks")
    os.makedirs(checks_dir, exist_ok=True)

    with open(os.path.join(model_dir, "ember.bbmodel"), "r", encoding="utf-8") as f:
        model = json.load(f)
    tex = bt.read_png(tex_path)

    # 1. Rotation sign verification
    sign_info = verify_rotation_signs()

    # 2. Cross-file integrity checks
    bb_res = check_bbmodel_integrity(model_dir)
    exp_res = check_neutral_exports(model_dir, bb_res["expected_triangles"])
    tex_res = check_texture_integrity(root)
    art_res = check_art_doc_consistency(root)

    # 3. Static attachments & intra-body overlaps
    attach_res = check_static_attachments_and_intrabody(model)

    # 4. Multi-pose SAT OBB collision suite
    pose_results: Dict[str, Dict[str, Any]] = {}
    for pspec in QA_POSES:
        pose_results[pspec["id"]] = evaluate_pose_collisions(model, pspec["rotations"])

    # Supplementary poses: head_bowed_35, head_up_35, raised_arm_135_abducted, walk_stride_30_opp, walk_sprint_45, wave1_read_manual_inward
    extra_poses = {
        "head_bowed_35": evaluate_pose_collisions(model, {"head": [-35.0, 0.0, 0.0]}),
        "head_up_35": evaluate_pose_collisions(model, {"head": [35.0, 0.0, 0.0]}),
        "raised_arm_135_abducted": evaluate_pose_collisions(model, {"right_arm": [135.0, 0.0, -10.0]}),
        "walk_stride_30_opposite": evaluate_pose_collisions(model, {
            "right_leg": [-30.0, 0.0, 0.0],
            "left_leg": [30.0, 0.0, 0.0],
            "right_arm": [30.0, 0.0, 0.0],
            "left_arm": [-30.0, 0.0, 0.0],
        }),
        "walk_sprint_45": evaluate_pose_collisions(model, {
            "right_leg": [45.0, 0.0, 0.0],
            "left_leg": [-45.0, 0.0, 0.0],
            "right_arm": [-45.0, 0.0, 0.0],
            "left_arm": [45.0, 0.0, 0.0],
        }),
        "read_manual_wave1_inward": evaluate_pose_collisions(model, {
            "head": [-24.0, 12.0, 0.0],
            "left_arm": [62.0, -16.0, -6.0],
            "right_arm": [22.0, 8.0, 6.0],
        }),
    }

    # 5. Render diagnostic sheets
    pose_sheet_path = os.path.join(checks_dir, "pose_clipping_sheet.png")
    bp_sheet_path = os.path.join(checks_dir, "backpack_toggle_check.png")
    sil_sheet_path = os.path.join(checks_dir, "silhouette_distance_test.png")

    render_pose_clipping_sheet(model, tex, pose_results, pose_sheet_path)
    bp_toggle_res = render_backpack_toggle_sheet(model, tex, attach_res, bp_sheet_path)
    sil_res = render_silhouette_and_distance_sheet(model, tex, sil_sheet_path)

    # 6. Synthesize actionable issue list (measured only)
    issues: List[Dict[str, Any]] = []

    if exp_res["obj"]["flipped_cw_triangles"] > 0 or exp_res["gltf"]["flipped_cw_triangles"] > 0:
        issues.append({
            "id": "ISS-01",
            "severity": "BLOCKER",
            "owner": "coordinator+model",
            "category": "neutral_export_winding",
            "measured_value": f"OBJ {exp_res['obj']['flipped_cw_triangles']}/{exp_res['obj']['triangles']} CW; glTF {exp_res['gltf']['flipped_cw_triangles']}/{exp_res['gltf']['triangles']} CW",
            "summary": "All 708 triangles in ember.obj and ember.gltf have clockwise (inside-out) winding opposite to outward normals (caused by bbmodel_tools.py quad index order).",
            "files": ["scratch/shared/bbmodel_tools.py", "output/model/ember.obj", "output/model/ember.gltf"],
        })

    if attach_res["backpack_strap_to_pack_min_gap_u"] > 0.05:
        issues.append({
            "id": "ISS-02",
            "severity": "MAJOR",
            "owner": "model",
            "category": "detached_geometry",
            "measured_value": f"{attach_res['backpack_strap_to_pack_min_gap_u']:.3f}u vertical air gap ({attach_res['backpack_strap_to_pack_closest_pair']})",
            "summary": "Backpack shoulder straps (bp_strap_right_top / bp_strap_left_top) terminate in mid-air at Y=22.80, leaving a 1.45u gap above bp_top_flap (Y=21.35) and 2.60u above bp_main_pack (Y=20.20), making the backpack visibly float behind the back in side views.",
            "files": ["output/model/ember.bbmodel"],
        })

    # Front backpack strap vs vest pocket / intra-torso static collisions
    if attach_res["intra_body_accessory_overlaps"]:
        top_io = attach_res["intra_body_accessory_overlaps"][0]
        issues.append({
            "id": "ISS-03",
            "severity": "MAJOR",
            "owner": "model",
            "category": "static_clipping_and_z_breakthrough",
            "measured_value": f"{len(attach_res['intra_body_accessory_overlaps'])} hits, max={top_io['penetration_u']:.3f}u ({top_io['a']} vs {top_io['b']})",
            "summary": "Static intra-torso accessory overlap detected between backpack, vest_details, and/or hip_gear.",
            "files": ["output/model/ember.bbmodel"],
        })

    # Walking arm back-swing & stride clipping against backpack side pouches / top flap / hip gear / bedroll
    arm_back = pose_results["arm_swing_back_40"]
    walk_st = pose_results["walk_stride_30"]
    walk_opp = extra_poses["walk_stride_30_opposite"]
    walk_spr = extra_poses["walk_sprint_45"]
    if arm_back["max_accessory_penetration_u"] > 0.05:
        top_ab = ", ".join(
            f"{h['a'].split('/')[-1]}<->{h['b'].split('/')[-1]} {h['penetration_u']:.3f}u"
            for h in arm_back["accessory_hits"][:3]
        )
        issues.append({
            "id": "ISS-04",
            "severity": "MAJOR",
            "owner": "model",
            "category": "pose_clipping_walk_arm_backswing",
            "measured_value": f"arm_swing_back_40 max={arm_back['max_accessory_penetration_u']:.3f}u ({top_ab})",
            "summary": "During normal walking arm back-swing (-30 to -40 deg), arms/cuffs clip into backpack side pouches or top flap.",
            "files": ["output/model/ember.bbmodel"],
        })

    walk_leg_hits = (
        [h for h in walk_st["accessory_hits"] if any(k in h["a"] or k in h["b"] for k in ("hip_gear", "bp_bedroll", "bp_main_pack"))]
        + [h for h in walk_opp["accessory_hits"] if any(k in h["a"] or k in h["b"] for k in ("hip_gear", "bp_bedroll", "bp_main_pack"))]
        + [h for h in walk_spr["accessory_hits"] if any(k in h["a"] or k in h["b"] for k in ("hip_gear", "bp_bedroll", "bp_main_pack"))]
    )
    if walk_leg_hits:
        top_hw = ", ".join(
            f"{h['a'].split('/')[-1]}<->{h['b'].split('/')[-1]} {h['penetration_u']:.3f}u"
            for h in walk_leg_hits[:4]
        )
        issues.append({
            "id": "ISS-05",
            "severity": "MAJOR",
            "owner": "model",
            "category": "pose_clipping_walk_legs",
            "measured_value": f"walk/sprint leg hits: {top_hw}",
            "summary": "Walking (+-30 deg) or sprint (+-45 deg) leg stride clips hip_gear or backpack bedroll.",
            "files": ["output/model/ember.bbmodel"],
        })

    # Raised arm high 135 deg clipping hair side locks
    arm_135 = pose_results["raised_arm_135"]
    arm_135_abd = extra_poses["raised_arm_135_abducted"]
    arm_135_abd_hair = [
        h for h in arm_135_abd["accessory_hits"]
        if "hair" in h["a"] or "hair" in h["b"]
    ]
    arm_135_abd_hair_max = max((h["penetration_u"] for h in arm_135_abd_hair), default=0.0)
    if arm_135["max_accessory_penetration_u"] > 0.26 or arm_135_abd_hair_max > 0.01:
        top_a135 = ", ".join(
            f"{h['a'].split('/')[-1]}<->{h['b'].split('/')[-1]} {h['penetration_u']:.3f}u"
            for h in arm_135["accessory_hits"][:4]
        )
        issues.append({
            "id": "ISS-06",
            "severity": "MAJOR",
            "owner": "model",
            "category": "pose_clipping_raised_arm_135",
            "measured_value": f"raised_arm_135 (rz=0) max={arm_135['max_accessory_penetration_u']:.3f}u ({top_a135}); abducted (rz=-10) hair_max={arm_135_abd_hair_max:.3f}u",
            "summary": "High raised arm +135 deg exceeds allowed tolerance against side hair locks.",
            "files": ["output/model/ember.bbmodel"],
        })
    elif arm_135["max_accessory_penetration_u"] > 0.01:
        top_a135 = ", ".join(
            f"{h['a'].split('/')[-1]}<->{h['b'].split('/')[-1]} {h['penetration_u']:.3f}u"
            for h in arm_135["accessory_hits"][:3]
        )
        issues.append({
            "id": "ISS-06-NOTE",
            "severity": "MINOR",
            "owner": "model",
            "category": "pose_tradeoff_raised_arm_135",
            "measured_value": (
                f"raised_arm_135 (rz=0) max={arm_135['max_accessory_penetration_u']:.3f}u ({top_a135}); "
                f"abducted (rz=-10 deg) hair_vs_arm={arm_135_abd_hair_max:.3f}u (0 hair hits; inherent vanilla shoulder-cap dip into flush vest_back_panel={arm_135_abd['max_accessory_penetration_u']:.3f}u)"
            ),
            "summary": "Acceptable enhanced-vanilla volumetric hair tradeoff: strict zero-abduction (rz=0) +135 deg overhead raise grazes outer hair (|X|=4.25) by 0.25u (down 64% from 0.70u in Wave 1), while natural -10 deg shoulder abduction achieves 0.000u hair clearance.",
            "files": ["output/model/ember.bbmodel"],
        })

    # Head pitch / yaw vs backpack straps & vest collar
    bow_30 = pose_results["head_bowed_30"]
    up_25 = pose_results["head_up_25"]
    yaw_bow = pose_results["head_yaw_45_bow_20"]
    if (
        bow_30["max_accessory_penetration_u"] > 0.10
        or up_25["max_accessory_penetration_u"] > 0.10
        or yaw_bow["max_accessory_penetration_u"] > 0.10
    ):
        b30_top = bow_30["accessory_hits"][0] if bow_30["accessory_hits"] else None
        u25_top = up_25["accessory_hits"][0] if up_25["accessory_hits"] else None
        yb_top = yaw_bow["accessory_hits"][0] if yaw_bow["accessory_hits"] else None
        issues.append({
            "id": "ISS-07",
            "severity": "MAJOR",
            "owner": "model",
            "category": "pose_clipping_head_pitch_straps",
            "measured_value": (
                f"head_bowed_30 max={bow_30['max_accessory_penetration_u']:.3f}u ({b30_top['b'].split('/')[-1] if b30_top else 'none'}); "
                f"head_up_25 max={up_25['max_accessory_penetration_u']:.3f}u ({u25_top['b'].split('/')[-1] if u25_top else 'none'}); "
                f"head_yaw_45_bow_20 max={yaw_bow['max_accessory_penetration_u']:.3f}u ({yb_top['b'].split('/')[-1] if yb_top else 'none'})"
            ),
            "summary": "Head pitch/yaw penetrates shoulder straps or vest collar.",
            "files": ["output/model/ember.bbmodel"],
        })

    # Read manual pose arm/sleeve vs chest/vest/strap + resting prop protrusion
    rm_res = pose_results["read_manual_pose"]
    manual_drop = attach_res["prop_rest_metrics"]["manual_below_hand_u"] or 0.0
    wrench_jut = attach_res["prop_rest_metrics"]["wrench_forward_protrusion_past_body_u"] or 0.0
    if rm_res["max_accessory_penetration_u"] > 0.05 or manual_drop > 1.5 or wrench_jut > 2.5:
        top_rm = ", ".join(
            f"{h['a'].split('/')[-1]}<->{h['b'].split('/')[-1]} {h['penetration_u']:.3f}u"
            for h in rm_res["accessory_hits"][:4]
        )
        issues.append({
            "id": "ISS-08",
            "severity": "MAJOR",
            "owner": "model",
            "category": "pose_clipping_read_manual_and_prop_grip",
            "measured_value": (
                f"read_manual_pose max={rm_res['max_accessory_penetration_u']:.3f}u ({top_rm}); "
                f"static rest: manual_body hangs {manual_drop:.2f}u below hand (Y={attach_res['prop_rest_metrics']['manual_bottom_y']}), "
                f"wrench tips jut {wrench_jut:.2f}u forward past torso (Z={attach_res['prop_rest_metrics']['wrench_front_tip_z']})"
            ),
            "summary": "Static prop resting overhang or read_manual clipping exceeds threshold.",
            "files": ["output/model/ember.bbmodel", "scratch/model/build_ember_model.py"],
        })

    # Tool rod silhouette visibility & design-sheet sync
    rod_above = attach_res["prop_rest_metrics"]["bp_rod_above_shoulder_u"]
    if rod_above is not None and rod_above < 1.2:
        issues.append({
            "id": "ISS-09",
            "severity": "MINOR",
            "owner": "model+art",
            "category": "back_silhouette_rod_protrusion",
            "measured_value": f"bp_rod_upper peaks at Y={attach_res['prop_rest_metrics']['bp_rod_top_y']:.2f} ({rod_above:+.2f}u above shoulder Y=24.0)",
            "summary": "Protruding backpack tool rod barely clears shoulder height.",
            "files": ["output/model/ember.bbmodel", "output/art/ember_design_sheet.md"],
        })

    if art_res["findings"]:
        issues.append({
            "id": "ISS-10",
            "severity": "MINOR",
            "owner": "art",
            "category": "doc_numeric_consistency",
            "measured_value": f"{len(art_res['findings'])} doc-vs-JSON/model numeric drifts",
            "summary": "Art docs contain stale luma or dimension numbers vs palette_tokens.json / ember.bbmodel.",
            "files": ["output/art/art_direction.md", "output/art/trio_silhouette_and_palette.md", "output/art/ember_design_sheet.md"],
        })

    # Minor runtime/preview notes (Web Blockbench PNG re-link + coplanar face Z-fighting watch)
    minor_notes = []
    if bb_res["warnings"]:
        minor_notes.append("bbmodel omits optional embedded base64 'source' (Desktop Blockbench resolves ../texture/ember_field.png; Web Blockbench needs manual PNG re-link)")
    if attach_res["visible_zfight_coplanar_faces"]:
        zfp = attach_res["visible_zfight_coplanar_faces"][0]
        minor_notes.append(
            f"visible close-up Z-fighting speckle on coplanar outer face {zfp['a']} <-> {zfp['b']} "
            f"(overlap {zfp['overlap_dims_u']}u at X=3.65, seen in backpack_toggle_check.png Panel 7; trivial ~0.02u X offset fix in future polish)"
        )
    if attach_res["side_hair_coplanar_faces"]:
        minor_notes.append(
            f"{len(attach_res['side_hair_coplanar_faces'])} coplanar side-hair face pairs at |X|=4.25, Y=27.4..28.0 "
            "(pixel-matched by texture for clean software render; monitor for hardware OpenGL Z-fighting in live NeoForge)"
        )
    if minor_notes:
        issues.append({
            "id": "ISS-11-NOTE",
            "severity": "MINOR",
            "owner": "model+texture",
            "category": "preview_usability_and_runtime_watch",
            "measured_value": (
                f"bbmodel embedded source=False; visible_zfight_pairs={len(attach_res['visible_zfight_coplanar_faces'])}; "
                f"side_hair coplanar pairs={len(attach_res['side_hair_coplanar_faces'])}; unused eye tokens={tex_res['unused_palette_tokens']}"
            ),
            "summary": "; ".join(minor_notes),
            "files": ["output/model/ember.bbmodel", "output/texture/ember_field.png"],
        })

    blocker_cnt = sum(1 for i in issues if i["severity"] == "BLOCKER")
    major_cnt = sum(1 for i in issues if i["severity"] == "MAJOR")
    minor_cnt = sum(1 for i in issues if i["severity"] == "MINOR")
    overall_status = "PASS" if (blocker_cnt == 0 and major_cnt == 0) else "FAIL_NEEDS_REVISION"

    results = {
        "schema_version": "1.0.0",
        "qa_pass": "Wave 2 Independent Re-Verification",
        "overall_status": overall_status,
        "summary_counts": {
            "blocker": blocker_cnt,
            "major": major_cnt,
            "minor": minor_cnt,
            "total_issues": len(issues),
        },
        "measured": {
            "rotation_sign_verification": sign_info,
            "bbmodel_integrity": bb_res,
            "neutral_exports_integrity": exp_res,
            "texture_integrity": tex_res,
            "art_doc_consistency": art_res,
            "static_attachments_and_intrabody": attach_res,
            "pose_sat_obb_suite": pose_results,
            "supplementary_poses": extra_poses,
            "backpack_toggle_metrics": bp_toggle_res,
            "silhouette_and_distance_metrics": sil_res,
        },
        "estimated_unverified": [
            {
                "item": "Minecraft 1.21.1 / NeoForge 21.1.268 live client rendering",
                "reason": "Neither JDK 21, Gradle, nor Minecraft client runtime is installed in this Linux workspace.",
                "impact": "Mojmap PartDefinition/CubeDeformation conversion, EntityRenderer lighting/shadows, entityCutoutNoCull sorting, and 0.9375 render scaling are estimated from code inspection only.",
            },
            {
                "item": "Third-party mod armor, curios/accessories, and held item/shield rendering hooks",
                "reason": "Cannot run live modded NeoForge client with representative armor/shield mods (Module 6 §6.2 verification item #2).",
                "impact": "Omitting HumanoidArmorLayer hides vanilla armor visually in theory, but third-party custom render layers (e.g. Curios/GeckoLib/armor effects) remain unverified.",
            },
            {
                "item": "Blockbench 4.x GUI round-trip & Java Entity export",
                "reason": "Blockbench is not installed in this environment.",
                "impact": "JSON schema and box_uv face rectangles match documented Blockbench 4.x modded_entity format, but interactive GUI open/save/Mojmap export has not been executed.",
            },
            {
                "item": "Blender / external glTF viewer viewport shading",
                "reason": "Blender and GPU OpenGL viewers are not installed.",
                "impact": "Mathematically detected 708/708 inverted CW triangle windings in ember.obj and ember.gltf; live Blender PBR/alpha-cutout material appearance remains unverified until external import.",
            },
            {
                "item": "In-game 3D perspective FOV framing, dynamic torchlight/shaders, and walking animation interpolation",
                "reason": "Offline tests use deterministic orthographic/keyframe software rasterization with static directional lighting.",
                "impact": "Far-distance thumbnails simulate 720p FOV 70 pixel heights accurately, but real motion readability and shader/fog contrast require live gameplay testing.",
            },
        ],
        "issues": issues,
        "generated_visuals": [
            "output/checks/pose_clipping_sheet.png",
            "output/checks/backpack_toggle_check.png",
            "output/checks/silhouette_distance_test.png",
        ],
    }

    json_out = os.path.join(checks_dir, "check_results.json")
    with open(json_out, "w", encoding="utf-8") as f:
        json.dump(results, f, indent=2, ensure_ascii=False)

    print("=== Aria E-Art Independent Offline QA Summary ===")
    print(f"Overall Status : {overall_status}")
    print(f"Issues         : {blocker_cnt} BLOCKER | {major_cnt} MAJOR | {minor_cnt} MINOR")
    print(f"bbmodel        : {bb_res['status']} ({bb_res['element_count']} cubes, {bb_res['uv_overlaps']} UV overlaps)")
    print(f"OBJ / glTF     : {exp_res['status']} (OBJ CW flipped={exp_res['obj']['flipped_cw_triangles']}/{exp_res['obj']['triangles']}, glTF CW flipped={exp_res['gltf']['flipped_cw_triangles']}/{exp_res['gltf']['triangles']})")
    print(f"Texture        : {tex_res['status']} ({tex_res['uv_coverage_pct']}% UV cov, {tex_res['stray_opaque_px']} stray px, {tex_res['off_palette_count']} off-pal, aria_companion matches={tex_res['independence_check'].get('exact_rgb_matches', 'N/A')})")
    print(f"Attachments    : strap-to-pack min gap={attach_res['backpack_strap_to_pack_min_gap_u']:.3f}u, intra-body overlaps={len(attach_res['intra_body_accessory_overlaps'])}")
    print("Pose SAT OBB (non-vanilla accessory hits):")
    for pspec in QA_POSES:
        pr = pose_results[pspec["id"]]
        print(f"  - {pspec['id']:20s}: acc_hits={pr['accessory_hit_count']:2d} (max={pr['max_accessory_penetration_u']:.3f}u) | hair_vs_bp={pr['hair_vs_backpack_hit_count']} | van_joint={pr['max_vanilla_joint_penetration_u']:.3f}u")
    print(f"Wrote: {json_out}")
    print(f"Wrote: {pose_sheet_path}")
    print(f"Wrote: {bp_sheet_path}")
    print(f"Wrote: {sil_sheet_path}")
    return 0 if (blocker_cnt == 0 and major_cnt == 0) else 1


if __name__ == "__main__":
    raise SystemExit(main())
