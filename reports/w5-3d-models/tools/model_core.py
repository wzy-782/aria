"""Reusable Blockbench (.bbmodel) + runtime JSON model builder and per-face UV packer.

Coordinate convention (Blockbench Generic Model, right-handed):
  +Y up, -Z north (front / face), +Z south (back),
  +X east (character's right, viewer's left), -X west (character's left, viewer's right).
  Euler rotation order: ZYX (R = Rz * Ry * Rx), degrees, around pivot/origin.
  Ground plane: Y = 0.0. 16 model units = 1 Minecraft block.
"""
from __future__ import annotations

import base64
from dataclasses import dataclass, field
import json
import math
from pathlib import Path
import uuid
import numpy as np

FACE_NAMES = ("north", "south", "east", "west", "up", "down")
_UUID_NS = uuid.UUID("7b5f3d12-9c41-4a8e-b620-1e4a9d8c3001")


def det_uuid(key: str) -> str:
    return str(uuid.uuid5(_UUID_NS, key))


def r4(v: float) -> float:
    x = round(float(v), 4)
    return 0.0 if x == 0.0 else x


def rot_matrix_zyx(rot_deg: tuple[float, float, float]) -> np.ndarray:
    rx, ry, rz = (math.radians(a) for a in rot_deg)
    cx, sx = math.cos(rx), math.sin(rx)
    cy, sy = math.cos(ry), math.sin(ry)
    cz, sz = math.cos(rz), math.sin(rz)
    Rx = np.array([[1, 0, 0], [0, cx, -sx], [0, sx, cx]], dtype=np.float64)
    Ry = np.array([[cy, 0, sy], [0, 1, 0], [-sy, 0, cy]], dtype=np.float64)
    Rz = np.array([[cz, -sz, 0], [sz, cz, 0], [0, 0, 1]], dtype=np.float64)
    return Rz @ Ry @ Rx


def face_corners_and_normal(frm: tuple[float, float, float], to: tuple[float, float, float], face: str):
    """Returns 4 CCW corners (TL, BL, BR, TR when viewed from outside) and outward unit normal."""
    x0, y0, z0 = frm
    x1, y1, z1 = to
    if face == "north":
        return [(x1, y1, z0), (x1, y0, z0), (x0, y0, z0), (x0, y1, z0)], (0.0, 0.0, -1.0)
    if face == "south":
        return [(x0, y1, z1), (x0, y0, z1), (x1, y0, z1), (x1, y1, z1)], (0.0, 0.0, 1.0)
    if face == "east":
        return [(x1, y1, z1), (x1, y0, z1), (x1, y0, z0), (x1, y1, z0)], (1.0, 0.0, 0.0)
    if face == "west":
        return [(x0, y1, z0), (x0, y0, z0), (x0, y0, z1), (x0, y1, z1)], (-1.0, 0.0, 0.0)
    if face == "up":
        return [(x0, y1, z0), (x0, y1, z1), (x1, y1, z1), (x1, y1, z0)], (0.0, 1.0, 0.0)
    if face == "down":
        return [(x0, y0, z1), (x0, y0, z0), (x1, y0, z0), (x1, y0, z1)], (0.0, -1.0, 0.0)
    raise ValueError(f"Unknown face: {face}")


def face_world_size(frm: tuple[float, float, float], to: tuple[float, float, float], face: str) -> tuple[float, float]:
    dx, dy, dz = to[0] - frm[0], to[1] - frm[1], to[2] - frm[2]
    if face in ("north", "south"):
        return dx, dy
    if face in ("east", "west"):
        return dz, dy
    return dx, dz


@dataclass
class Bone:
    name: str
    parent: str | None
    pivot: tuple[float, float, float]
    rotation: tuple[float, float, float] = (0.0, 0.0, 0.0)
    visible: bool = True
    color: int = 0


@dataclass
class Cube:
    name: str
    bone: str
    frm: tuple[float, float, float]
    to: tuple[float, float, float]
    origin: tuple[float, float, float]
    rotation: tuple[float, float, float] = (0.0, 0.0, 0.0)
    mat: str = "default"
    faces: tuple[str, ...] = FACE_NAMES
    ppu: float | None = None
    face_ppu: dict[str, float] = field(default_factory=dict)
    face_px: dict[str, tuple[int, int]] = field(default_factory=dict)
    face_mats: dict[str, str] = field(default_factory=dict)
    face_tags: dict[str, str] = field(default_factory=dict)
    cutout: bool = False
    double_sided: bool = False
    no_shadow: bool = False
    shade_bias: float = 0.0
    uv_slot: str | None = None  # e.g. "eyes" or "mouth" for runtime UV-rect switching
    uvs: dict[str, tuple[int, int, int, int]] = field(default_factory=dict)
    stage: str = "detail"  # "blockout" or "detail"
    seed: int = 0


@dataclass
class UvSlotRegion:
    key: str
    w: int
    h: int
    cutout: bool = True
    rect: tuple[int, int, int, int] = (0, 0, 0, 0)


class _SkylinePacker:
    """Fast deterministic skyline bottom-left rectangle packer with 1px gutter."""

    def __init__(self, width: int, height: int):
        self.width = width
        self.height = height
        self.skyline: list[tuple[int, int, int]] = [(0, 0, width)]  # (x, y, w)

    def _fit(self, idx: int, w: int, h: int) -> int | None:
        x = self.skyline[idx][0]
        if x + w > self.width:
            return None
        rem = w
        i = idx
        y = 0
        while rem > 0:
            if i >= len(self.skyline):
                return None
            _, sy, sw = self.skyline[i]
            if sy > y:
                y = sy
            if y + h > self.height:
                return None
            rem -= sw
            i += 1
        return y

    def place(self, w: int, h: int) -> tuple[int, int] | None:
        best_y = self.height + 1
        best_w = self.width + 1
        best_idx = -1
        for i in range(len(self.skyline)):
            y = self._fit(i, w, h)
            if y is not None:
                sw = self.skyline[i][2]
                if y < best_y or (y == best_y and sw < best_w):
                    best_y = y
                    best_w = sw
                    best_idx = i
        if best_idx < 0:
            return None
        x = self.skyline[best_idx][0]
        new_node = (x, best_y + h, w)
        self.skyline.insert(best_idx, new_node)
        i = best_idx + 1
        while i < len(self.skyline):
            px, _, pw = self.skyline[i - 1]
            cx, cy, cw = self.skyline[i]
            if cx < px + pw:
                shrink = px + pw - cx
                if cw <= shrink:
                    self.skyline.pop(i)
                    continue
                self.skyline[i] = (cx + shrink, cy, cw - shrink)
            break
        # Merge adjacent equal-height segments
        i = 0
        while i + 1 < len(self.skyline):
            if self.skyline[i][1] == self.skyline[i + 1][1]:
                self.skyline[i] = (self.skyline[i][0], self.skyline[i][1],
                                   self.skyline[i][2] + self.skyline[i + 1][2])
                self.skyline.pop(i + 1)
            else:
                i += 1
        return x, best_y


class ModelBuilder:
    def __init__(self, name: str, tex_size: int = 512, default_ppu: float = 4.0):
        self.name = name
        self.tex_size = tex_size
        self.default_ppu = default_ppu
        self.bones: dict[str, Bone] = {}
        self.bone_order: list[str] = []
        self.cubes: list[Cube] = []
        self._cube_names: set[str] = set()
        self.extra_regions: dict[str, UvSlotRegion] = {}
        self.expressions: dict[str, dict] = {}
        self.default_expression: str = "gentle_smile"
        self.anchors: dict[str, dict] = {}
        self.mat_colors: dict[str, tuple[float, float, float]] = {}
        self.pack_stats: dict = {}

    def add_bone(
        self,
        name: str,
        parent: str | None,
        pivot: tuple[float, float, float],
        rotation: tuple[float, float, float] = (0.0, 0.0, 0.0),
        visible: bool = True,
        color: int = 0,
    ) -> Bone:
        if name in self.bones:
            raise ValueError(f"Duplicate bone: {name}")
        if parent is not None and parent not in self.bones:
            raise ValueError(f"Parent bone '{parent}' missing for '{name}'")
        b = Bone(name, parent, tuple(float(v) for v in pivot), tuple(float(v) for v in rotation), visible, color)
        self.bones[name] = b
        self.bone_order.append(name)
        return b

    def add_anchor(self, name: str, bone: str, pos: tuple[float, float, float]) -> None:
        if bone not in self.bones:
            raise ValueError(f"Anchor bone missing: {bone}")
        self.anchors[name] = {"bone": bone, "pos": [r4(v) for v in pos]}

    def add_cube(
        self,
        name: str,
        bone: str,
        frm: tuple[float, float, float],
        to: tuple[float, float, float],
        origin: tuple[float, float, float] | None = None,
        rot: tuple[float, float, float] = (0.0, 0.0, 0.0),
        mat: str = "default",
        faces: tuple[str, ...] = FACE_NAMES,
        ppu: float | None = None,
        face_ppu: dict[str, float] | None = None,
        face_px: dict[str, tuple[int, int]] | None = None,
        face_mats: dict[str, str] | None = None,
        face_tags: dict[str, str] | None = None,
        cutout: bool = False,
        double_sided: bool = False,
        no_shadow: bool = False,
        shade_bias: float = 0.0,
        uv_slot: str | None = None,
        stage: str = "detail",
        seed: int | None = None,
    ) -> Cube:
        if name in self._cube_names:
            raise ValueError(f"Duplicate cube name: {name}")
        if bone not in self.bones:
            raise ValueError(f"Unknown bone '{bone}' for cube '{name}'")
        f = tuple(float(v) for v in frm)
        t = tuple(float(v) for v in to)
        for i in range(3):
            if t[i] < f[i] - 1e-6:
                raise ValueError(f"Inverted cube '{name}' axis {i}: {f} -> {t}")
        for fn in faces:
            fw, fh = face_world_size(f, t, fn)
            if fw <= 1e-5 or fh <= 1e-5:
                raise ValueError(f"Zero-area face '{fn}' on cube '{name}': {f} -> {t}")
        if origin is None:
            orig = ((f[0] + t[0]) * 0.5, (f[1] + t[1]) * 0.5, (f[2] + t[2]) * 0.5)
        else:
            orig = tuple(float(v) for v in origin)
        c = Cube(
            name=name,
            bone=bone,
            frm=f,
            to=t,
            origin=orig,
            rotation=tuple(float(v) for v in rot),
            mat=mat,
            faces=tuple(faces),
            ppu=ppu,
            face_ppu=dict(face_ppu or {}),
            face_px=dict(face_px or {}),
            face_mats=dict(face_mats or {}),
            face_tags=dict(face_tags or {}),
            cutout=cutout,
            double_sided=double_sided,
            no_shadow=no_shadow,
            shade_bias=shade_bias,
            uv_slot=uv_slot,
            stage=stage,
            seed=len(self.cubes) + 1 if seed is None else seed,
        )
        self._cube_names.add(name)
        self.cubes.append(c)
        return c

    def add_box_c(
        self,
        name: str,
        bone: str,
        center: tuple[float, float, float],
        size: tuple[float, float, float],
        rot: tuple[float, float, float] = (0.0, 0.0, 0.0),
        origin: tuple[float, float, float] | None = None,
        **kwargs,
    ) -> Cube:
        cx, cy, cz = center
        sx, sy, sz = size
        frm = (cx - sx * 0.5, cy - sy * 0.5, cz - sz * 0.5)
        to = (cx + sx * 0.5, cy + sy * 0.5, cz + sz * 0.5)
        return self.add_cube(name, bone, frm, to, origin=center if origin is None else origin, rot=rot, **kwargs)

    def add_plane_north(
        self,
        name: str,
        bone: str,
        x0: float,
        y0: float,
        x1: float,
        y1: float,
        z: float,
        px: tuple[int, int],
        mat: str = "face_overlay",
        uv_slot: str | None = None,
        tag: str = "",
        stage: str = "detail",
    ) -> Cube:
        return self.add_cube(
            name,
            bone,
            (x0, y0, z),
            (x1, y1, z),
            mat=mat,
            faces=("north",),
            face_px={"north": px},
            face_tags={"north": tag} if tag else None,
            cutout=True,
            double_sided=False,
            no_shadow=True,
            uv_slot=uv_slot,
            stage=stage,
        )

    def add_lock_chain(
        self,
        prefix: str,
        bone: str,
        root: tuple[float, float, float],
        segments: list[tuple[float, float, float, tuple[float, float, float], float]],
        mat: str = "hair",
        overlap: float = 0.28,
        stage: str = "detail",
        base_bias: float = 0.0,
        tip_bias: float = 0.08,
    ) -> list[Cube]:
        """Builds a curving, tapering multi-segment hair lock hanging along local -Y (or +Y if len<0).

        Each segment is (width_x, length_y, thick_z, (rx, ry, rz), extra_bias).
        Segment starts slightly above `cur` (by `overlap`) and advances `cur` along its rotated -Y axis.
        """
        cur = np.array(root, dtype=np.float64)
        out: list[Cube] = []
        n = len(segments)
        for i, (wx, ly, tz, rot, ebias) in enumerate(segments):
            R = rot_matrix_zyx(rot)
            axis = np.array([0.0, -1.0 if ly > 0 else 1.0, 0.0])
            alen = abs(ly)
            ov = overlap if i > 0 else 0.0
            center = cur + R @ (axis * (alen * 0.5 - ov * 0.5))
            # Tiny deterministic thickness/width step avoids accidental coplanar faces when rot is equal.
            t_frac = i / max(1, n - 1)
            tag = "hair_root" if i == 0 else ("hair_tip" if i == n - 1 else "hair_mid")
            c = self.add_box_c(
                f"{prefix}_{i}",
                bone,
                (float(center[0]), float(center[1]), float(center[2])),
                (wx, alen + ov, tz),
                rot=rot,
                mat=mat,
                shade_bias=base_bias * (1.0 - t_frac) + tip_bias * t_frac + ebias,
                face_tags={fn: tag for fn in FACE_NAMES},
                stage=stage,
            )
            out.append(c)
            cur = cur + R @ (axis * (alen - 0.04))
        return out

    def add_hollow_buckle(
        self,
        prefix: str,
        bone: str,
        center: tuple[float, float, float],
        w: float,
        h: float,
        d: float,
        bar: float,
        rot: tuple[float, float, float] = (0.0, 0.0, 0.0),
        mat: str = "brass",
        prong: bool = False,
        stage: str = "detail",
    ) -> list[Cube]:
        """Builds a true 3D hollow square buckle in local XY plane (depth along Z), zero coplanar overlap."""
        cx, cy, cz = center
        x0, x1 = cx - w * 0.5, cx + w * 0.5
        y0, y1 = cy - h * 0.5, cy + h * 0.5
        z0, z1 = cz - d * 0.5, cz + d * 0.5
        out = [
            self.add_cube(f"{prefix}_top", bone, (x0, y1 - bar, z0), (x1, y1, z1),
                          origin=center, rot=rot, mat=mat, shade_bias=0.06, stage=stage),
            self.add_cube(f"{prefix}_bot", bone, (x0, y0, z0), (x1, y0 + bar, z1),
                          origin=center, rot=rot, mat=mat, shade_bias=-0.04, stage=stage),
            self.add_cube(f"{prefix}_r", bone, (x1 - bar, y0 + bar, z0 + 0.01), (x1, y1 - bar, z1 - 0.01),
                          origin=center, rot=rot, mat=mat, stage=stage),
            self.add_cube(f"{prefix}_l", bone, (x0, y0 + bar, z0 + 0.01), (x0 + bar, y1 - bar, z1 - 0.01),
                          origin=center, rot=rot, mat=mat, stage=stage),
        ]
        if prong:
            pw = max(0.25, min(bar * 0.78, (h - 2 * bar) * 0.60))
            out.append(self.add_cube(
                f"{prefix}_prong", bone,
                (x0 + bar, cy - pw * 0.5, z0 + 0.04),
                (cx + 0.06, cy + pw * 0.5, z1 - 0.04),
                origin=center, rot=rot, mat=mat, shade_bias=0.08, stage=stage,
            ))
        return out

    def add_ring_wrap(
        self,
        prefix: str,
        bone: str,
        center: tuple[float, float, float],
        inner_w: float,
        inner_d: float,
        h: float,
        thick: float,
        rot: tuple[float, float, float] = (0.0, 0.0, 0.0),
        mat: str = "leather",
        stage: str = "detail",
        shade_bias: float = 0.0,
    ) -> list[Cube]:
        """Builds a 4-bar rectangular collar/cuff/strap ring around (inner_w, inner_d) with zero overlap."""
        cx, cy, cz = center
        ix, iz = inner_w * 0.5, inner_d * 0.5
        ox, oz = ix + thick, iz + thick
        y0, y1 = cy - h * 0.5, cy + h * 0.5
        return [
            self.add_cube(f"{prefix}_f", bone, (cx - ox, y0, cz - oz), (cx + ox, y1, cz - iz),
                          origin=center, rot=rot, mat=mat, stage=stage, shade_bias=shade_bias),
            self.add_cube(f"{prefix}_b", bone, (cx - ox, y0, cz + iz), (cx + ox, y1, cz + oz),
                          origin=center, rot=rot, mat=mat, stage=stage, shade_bias=shade_bias - 0.03),
            self.add_cube(f"{prefix}_r", bone, (cx + ix, y0, cz - iz), (cx + ox, y1, cz + iz),
                          origin=center, rot=rot, mat=mat, stage=stage, shade_bias=shade_bias - 0.01),
            self.add_cube(f"{prefix}_l", bone, (cx - ox, y0, cz - iz), (cx - ix, y1, cz + iz),
                          origin=center, rot=rot, mat=mat, stage=stage, shade_bias=shade_bias - 0.01),
        ]

    def register_extra_region(self, key: str, w: int, h: int, cutout: bool = True) -> None:
        if key in self.extra_regions:
            raise ValueError(f"Duplicate extra UV region: {key}")
        self.extra_regions[key] = UvSlotRegion(key, int(w), int(h), cutout=cutout)

    def pack_uvs(self, pad: int = 1, active_only_stage: str | None = None) -> dict:
        """Packs every face + extra expression region onto [0, tex_size)^2 with zero overlap.

        `pad=1` reserves a 1px border on all 4 sides of each island (2px gap between islands)
        so edge-clamped bleed never touches a neighbor.
        """
        packer = _SkylinePacker(self.tex_size, self.tex_size)
        items: list[tuple[int, int, str, object, str]] = []
        # Place extra expression regions & face-priority regions neatly first in a top-left band.
        priority: list[tuple[int, int, str, object, str]] = []
        for key, reg in self.extra_regions.items():
            priority.append((reg.w, reg.h, f"extra:{key}", reg, ""))

        cubes = self.cubes if active_only_stage is None else [c for c in self.cubes if c.stage == active_only_stage]
        for c in cubes:
            c.uvs.clear()
            for fn in c.faces:
                if fn in c.face_px:
                    pw, ph = c.face_px[fn]
                else:
                    fw, fh = face_world_size(c.frm, c.to, fn)
                    ppu = c.face_ppu.get(fn, c.ppu if c.ppu is not None else self.default_ppu)
                    pw = max(1, int(round(fw * ppu)))
                    ph = max(1, int(round(fh * ppu)))
                entry = (pw, ph, f"cube:{c.name}:{fn}", c, fn)
                if c.name in ("head_core", "face_eyes", "face_mouth") and fn == "north":
                    priority.append(entry)
                else:
                    items.append(entry)

        # Sort regular faces by height desc, width desc, then deterministic key.
        priority.sort(key=lambda e: (-e[1], -e[0], e[2]))
        items.sort(key=lambda e: (-e[1], -e[0], e[2]))

        used_px = 0
        padded_px = 0
        max_y = 0
        for pw, ph, key, obj, fn in priority + items:
            bw, bh = pw + 2 * pad, ph + 2 * pad
            pos = packer.place(bw, bh)
            if pos is None:
                raise RuntimeError(
                    f"UV atlas {self.tex_size}x{self.tex_size} overflow placing {key} ({pw}x{ph}, pad={pad}); "
                    f"used={used_px}, padded={padded_px}"
                )
            u0, v0 = pos[0] + pad, pos[1] + pad
            rect = (u0, v0, u0 + pw, v0 + ph)
            if isinstance(obj, UvSlotRegion):
                obj.rect = rect
            else:
                obj.uvs[fn] = rect
            used_px += pw * ph
            padded_px += bw * bh
            max_y = max(max_y, pos[1] + bh)

        total = self.tex_size * self.tex_size
        self.pack_stats = {
            "tex_size": self.tex_size,
            "pad": pad,
            "islands": len(priority) + len(items),
            "used_texels": used_px,
            "padded_texels": padded_px,
            "used_pct": round(100.0 * used_px / total, 2),
            "padded_pct": round(100.0 * padded_px / total, 2),
            "max_y": max_y,
        }
        return self.pack_stats

    def export_bbmodel(
        self,
        path: str | Path,
        texture_png_path: str | Path,
        relative_tex_path: str,
        stage_filter: str | None = None,
    ) -> None:
        cubes = self.cubes if stage_filter is None else [c for c in self.cubes if c.stage == stage_filter]
        tex_bytes = Path(texture_png_path).read_bytes()
        tex_b64 = "data:image/png;base64," + base64.b64encode(tex_bytes).decode("ascii")
        tex_name = Path(relative_tex_path).name

        elements = []
        bone_cubes: dict[str, list[str]] = {bn: [] for bn in self.bone_order}
        for c in cubes:
            uid = det_uuid(f"{self.name}:cube:{c.name}")
            bone_cubes[c.bone].append(uid)
            faces_obj = {}
            for fn in FACE_NAMES:
                if fn in c.uvs:
                    faces_obj[fn] = {"uv": list(c.uvs[fn]), "texture": 0}
                else:
                    faces_obj[fn] = {"uv": [0, 0, 0, 0], "texture": None}
            elem = {
                "name": c.name,
                "box_uv": False,
                "rescale": False,
                "locked": False,
                "render_order": "default",
                "allow_mirror_modeling": False,
                "from": [r4(v) for v in c.frm],
                "to": [r4(v) for v in c.to],
                "autouv": 0,
                "color": self.bones[c.bone].color,
                "origin": [r4(v) for v in c.origin],
                "visibility": True,
                "faces": faces_obj,
                "type": "cube",
                "uuid": uid,
            }
            if any(abs(a) > 1e-6 for a in c.rotation):
                elem["rotation"] = [r4(a) for a in c.rotation]
            elements.append(elem)

        children_map: dict[str | None, list[str]] = {None: []}
        for bn in self.bone_order:
            children_map.setdefault(bn, [])
            children_map.setdefault(self.bones[bn].parent, []).append(bn)

        def build_group(bn: str) -> dict:
            b = self.bones[bn]
            ch: list = list(bone_cubes[bn])
            for sub in children_map.get(bn, []):
                ch.append(build_group(sub))
            g = {
                "name": b.name,
                "origin": [r4(v) for v in b.pivot],
                "color": b.color,
                "uuid": det_uuid(f"{self.name}:bone:{b.name}"),
                "export": True,
                "mirror_uv": False,
                "isOpen": b.parent is None,
                "locked": False,
                "visibility": b.visible,
                "autouv": 0,
                "children": ch,
            }
            if any(abs(a) > 1e-6 for a in b.rotation):
                g["rotation"] = [r4(a) for a in b.rotation]
            return g

        outliner = [build_group(bn) for bn in children_map[None]]
        doc = {
            "meta": {
                "format_version": "4.10",
                "model_format": "free",
                "box_uv": False,
            },
            "name": self.name,
            "model_identifier": self.name,
            "visible_box": [2, 3, 0],
            "variable_placeholders": "",
            "variable_placeholder_buttons": [],
            "timeline_setups": [],
            "unhandled_root_fields": {},
            "resolution": {"width": self.tex_size, "height": self.tex_size},
            "elements": elements,
            "outliner": outliner,
            "textures": [
                {
                    "path": relative_tex_path,
                    "name": tex_name,
                    "folder": "",
                    "namespace": "aria",
                    "id": "0",
                    "width": self.tex_size,
                    "height": self.tex_size,
                    "uv_width": self.tex_size,
                    "uv_height": self.tex_size,
                    "particle": False,
                    "layers_enabled": False,
                    "render_mode": "default",
                    "render_sides": "auto",
                    "frame_time": 1,
                    "frame_order_type": "loop",
                    "frame_order": "",
                    "frame_interpolate": False,
                    "visible": True,
                    "internalChannel": "",
                    "mode": "bitmap",
                    "saved": True,
                    "uuid": det_uuid(f"{self.name}:texture:0"),
                    "relative_path": relative_tex_path,
                    "source": tex_b64,
                }
            ],
        }
        p = Path(path)
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(json.dumps(doc, separators=(",", ":")), encoding="utf-8")

    def export_runtime_json(self, path: str | Path, stage_filter: str | None = None) -> None:
        """Exports compact runtime JSON consumed directly by the pure-Java renderer."""
        cubes = self.cubes if stage_filter is None else [c for c in self.cubes if c.stage == stage_filter]
        by_bone: dict[str, list[dict]] = {bn: [] for bn in self.bone_order}
        for c in cubes:
            entry: dict = {
                "name": c.name,
                "from": [r4(v) for v in c.frm],
                "to": [r4(v) for v in c.to],
                "faces": {fn: list(c.uvs[fn]) for fn in c.faces if fn in c.uvs},
            }
            if any(abs(a) > 1e-6 for a in c.rotation):
                entry["origin"] = [r4(v) for v in c.origin]
                entry["rot"] = [r4(a) for a in c.rotation]
            if c.cutout:
                entry["cutout"] = True
            if c.double_sided:
                entry["double_sided"] = True
            if c.uv_slot:
                entry["uv_slot"] = c.uv_slot
            by_bone[c.bone].append(entry)

        bones_out = []
        for bn in self.bone_order:
            b = self.bones[bn]
            bo: dict = {
                "name": b.name,
                "pivot": [r4(v) for v in b.pivot],
            }
            if b.parent is not None:
                bo["parent"] = b.parent
            if any(abs(a) > 1e-6 for a in b.rotation):
                bo["rot"] = [r4(a) for a in b.rotation]
            if not b.visible:
                bo["visible"] = False
            if by_bone[bn]:
                bo["cubes"] = by_bone[bn]
            bones_out.append(bo)

        doc = {
            "format_version": 1,
            "name": self.name,
            "texture_size": [self.tex_size, self.tex_size],
            "default_expression": self.default_expression,
            "anchors": self.anchors,
            "expressions": self.expressions,
            "bones": bones_out,
        }
        p = Path(path)
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(json.dumps(doc, separators=(",", ":")), encoding="utf-8")
