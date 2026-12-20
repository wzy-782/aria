#!/usr/bin/env python3
"""Reproducible stdlib-only generator for Aria & Lyra 64x64 PLAYER_SLIM skins
and the Wave 4A turnaround preview sheet.

Uses only Python 3 standard library modules (no Pillow/numpy).
UV layout verified against Minecraft 1.21.1 / NeoForge 21.1.268
PlayerModel.createMesh(CubeDeformation.NONE, true) and ModelPart.Cube/Polygon.
"""

from __future__ import annotations

import argparse
import math
from pathlib import Path
import struct
import subprocess
import sys
import zlib

REPO_ROOT = Path(__file__).resolve().parents[2]
ARIA_OUT = REPO_ROOT / "mod/src/main/resources/assets/aria/textures/entity/aria_companion.png"
LYRA_OUT = REPO_ROOT / "mod/src/main/resources/assets/aria/textures/entity/lyra_companion.png"
PREVIEW_OUT = REPO_ROOT / "reports/w4-aria-lyra-skins/aria_lyra_turnaround_preview.png"
DEFAULT_BEFORE_REF = "ecddfda48addd01aa2eac79b323c0c19e6e1a1be"

# (name, is_overlay, u, v, dx, dy, dz, x0, y0, z0, grow)
# Model space: +Y down (-8 crown, 0 neck, 12 hip, 24 feet), -Z front, +Z back,
# -X character right, +X character left. Arms sit at y=0..12 as in HumanoidModel.setupAnim.
SLIM_BOXES = [
    ("head", False, 0, 0, 8, 8, 8, -4.0, -8.0, -4.0, 0.0),
    ("body", False, 16, 16, 8, 12, 4, -4.0, 0.0, -2.0, 0.0),
    ("right_arm", False, 40, 16, 3, 12, 4, -7.0, 0.0, -2.0, 0.0),
    ("left_arm", False, 32, 48, 3, 12, 4, 4.0, 0.0, -2.0, 0.0),
    ("right_leg", False, 0, 16, 4, 12, 4, -3.9, 12.0, -2.0, 0.0),
    ("left_leg", False, 16, 48, 4, 12, 4, -0.1, 12.0, -2.0, 0.0),
    ("hat", True, 32, 0, 8, 8, 8, -4.0, -8.0, -4.0, 0.5),
    ("jacket", True, 16, 32, 8, 12, 4, -4.0, 0.0, -2.0, 0.25),
    ("right_sleeve", True, 40, 32, 3, 12, 4, -7.0, 0.0, -2.0, 0.25),
    ("left_sleeve", True, 48, 48, 3, 12, 4, 4.0, 0.0, -2.0, 0.25),
    ("right_pants", True, 0, 32, 4, 12, 4, -3.9, 12.0, -2.0, 0.25),
    ("left_pants", True, 0, 48, 4, 12, 4, -0.1, 12.0, -2.0, 0.25),
]
BOX_BY_NAME = {b[0]: b for b in SLIM_BOXES}


def face_rects(u: int, v: int, dx: int, dy: int, dz: int) -> dict[str, tuple[int, int, int, int]]:
    """Return (x, y, w, h) UV rectangles for each face of an unmirrored MC box.

    Orientation of each texture rectangle (row 0 -> h-1, col 0 -> w-1):
      top:    col x0->x1 (char R->L), row z1->z0 (back->front)
      bottom: col x0->x1 (char R->L), row z1->z0 (back->front)
      right:  col z1->z0 (back->front), row top->bot  (viewer sees char facing R)
      front:  col x0->x1 (char R->L), row top->bot    (viewer sees char R on left)
      left:   col z0->z1 (front->back), row top->bot  (viewer sees char facing L)
      back:   col x1->x0 (char L->R), row top->bot    (viewer sees char L on left)
    """
    return {
        "top": (u + dz, v, dx, dz),
        "bottom": (u + dz + dx, v, dx, dz),
        "right": (u, v + dz, dz, dy),
        "front": (u + dz, v + dz, dx, dy),
        "left": (u + dz + dx, v + dz, dz, dy),
        "back": (u + 2 * dz + dx, v + dz, dx, dy),
    }


def hex_rgba(code: str) -> tuple[int, int, int, int]:
    s = code.lstrip("#")
    return (int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16), 255)


def write_png_rgba(path: Path, w: int, h: int, buf: bytearray) -> None:
    """Write an 8-bit RGBA PNG (color type 6) using only struct and zlib."""
    assert len(buf) == w * h * 4
    stride = w * 4
    raw = bytearray((stride + 1) * h)
    for y in range(h):
        off = y * (stride + 1)
        raw[off] = 0  # filter type None (deterministic, crisp for pixel art)
        raw[off + 1 : off + 1 + stride] = buf[y * stride : (y + 1) * stride]

    def chunk(tag: bytes, payload: bytes) -> bytes:
        crc = zlib.crc32(tag + payload) & 0xFFFFFFFF
        return struct.pack(">I", len(payload)) + tag + payload + struct.pack(">I", crc)

    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)
    idat = zlib.compress(bytes(raw), level=9)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", idat) + chunk(b"IEND", b""))


def read_png_rgba(data: bytes) -> tuple[int, int, bytearray]:
    """Decode an 8-bit RGB or RGBA non-interlaced PNG into an RGBA bytearray."""
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("Not a PNG signature")
    pos = 8
    w = h = bd = ct = 0
    idat = bytearray()
    while pos < len(data):
        ln = struct.unpack(">I", data[pos : pos + 4])[0]
        tag = data[pos + 4 : pos + 8]
        payload = data[pos + 8 : pos + 8 + ln]
        pos += 12 + ln
        if tag == b"IHDR":
            w, h, bd, ct, _cm, _fm, interlace = struct.unpack(">IIBBBBB", payload[:13])
            if bd != 8 or ct not in (2, 6) or interlace != 0:
                raise ValueError(f"Unsupported PNG format bd={bd} ct={ct} interlace={interlace}")
        elif tag == b"IDAT":
            idat.extend(payload)
        elif tag == b"IEND":
            break
    bpp = 4 if ct == 6 else 3
    stride = w * bpp
    raw = zlib.decompress(bytes(idat))
    out = bytearray(w * h * 4)
    prev = bytearray(stride)
    for y in range(h):
        ft = raw[y * (stride + 1)]
        cur = bytearray(raw[y * (stride + 1) + 1 : (y + 1) * (stride + 1)])
        for i in range(stride):
            a = cur[i - bpp] if i >= bpp else 0
            b = prev[i]
            c = prev[i - bpp] if i >= bpp else 0
            if ft == 1:
                cur[i] = (cur[i] + a) & 255
            elif ft == 2:
                cur[i] = (cur[i] + b) & 255
            elif ft == 3:
                cur[i] = (cur[i] + ((a + b) >> 1)) & 255
            elif ft == 4:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                cur[i] = (cur[i] + pr) & 255
            elif ft != 0:
                raise ValueError(f"Unknown PNG filter {ft}")
        if bpp == 4:
            out[y * stride : (y + 1) * stride] = cur
        else:
            for x in range(w):
                si = x * 3
                di = (y * w + x) * 4
                out[di : di + 4] = bytes((cur[si], cur[si + 1], cur[si + 2], 255))
        prev = cur
    return w, h, out


class SkinCanvas:
    def __init__(self, palette: dict[str, str]) -> None:
        self.buf = bytearray(64 * 64 * 4)
        self.pal = {k: hex_rgba(v) for k, v in palette.items()}

    def set_px(self, x: int, y: int, rgba: tuple[int, int, int, int]) -> None:
        i = (y * 64 + x) * 4
        self.buf[i] = rgba[0]
        self.buf[i + 1] = rgba[1]
        self.buf[i + 2] = rgba[2]
        self.buf[i + 3] = rgba[3]

    def paint(self, box_name: str, face: str, rows: list[str]) -> None:
        _n, _ov, u, v, dx, dy, dz, *_ = BOX_BY_NAME[box_name]
        rx, ry, rw, rh = face_rects(u, v, dx, dy, dz)[face]
        if len(rows) != rh:
            raise ValueError(f"{box_name}.{face}: expected {rh} rows, got {len(rows)}")
        for r, line in enumerate(rows):
            tokens = line.split()
            if len(tokens) != rw:
                raise ValueError(f"{box_name}.{face} row {r}: expected {rw} cols, got {len(tokens)} ({line!r})")
            for c, tok in enumerate(tokens):
                if tok == ".":
                    self.set_px(rx + c, ry + r, (0, 0, 0, 0))
                else:
                    if tok not in self.pal:
                        raise KeyError(f"{box_name}.{face} ({c},{r}): unknown token {tok!r}")
                    self.set_px(rx + c, ry + r, self.pal[tok])


def build_aria() -> bytearray:
    """Aria (27): deep chestnut low ponytail, grey-green eyes, forest-green long
    field coat with neat mend patch, oatmeal linen shirt, walnut crossbody strap
    and left-hip map satchel, brown-grey trousers, shaded brown boots."""
    pal = {
        # Hair: deep chestnut (#4A271A / #6E3E2A / #8F5840 + hue-shifted steps)
        "H0": "#351A10",
        "H1": "#4A271A",
        "H2": "#5C3222",
        "H3": "#6E3E2A",
        "H4": "#7F4B35",
        "H5": "#8F5840",
        "H6": "#9F674D",
        # Muted woven hair tie (echoes antique ochre/linen, restrained)
        "R0": "#6E5A3B",
        "R1": "#9A8054",
        # Skin: warm neutral (#CC9E7E / #ECC2A2 / #F5D4B8 + soft transitions)
        "S0": "#B28263",
        "S1": "#CC9E7E",
        "S2": "#DFB292",
        "S3": "#ECC2A2",
        "S4": "#F5D4B8",
        "SM": "#D19D80",  # subtle gentle mouth/lip shade (no pink blush)
        # Eyes: calm grey-green (#2A3B31 / #587562 / #7FA08A) + warm sclera
        "EP": "#2A3B31",
        "EH": "#70927C",
        "EW": "#EDE4D3",
        "ES": "#E4DBC9",
        "BR": "#6E402D",
        "BS": "#8E5E49",
        # Coat: deep forest green (#1C3128 / #284438 / #365B4B / #4D7764)
        "C0": "#1C3128",
        "C1": "#284438",
        "C2": "#2F5042",
        "C3": "#365B4B",
        "C4": "#416957",
        "C5": "#4D7764",
        "CP": "#5A7662",  # neat tonal mend patch (from #4A6655, reads cleanly at 16px)
        "CS": "#7E8B74",  # neat orderly darning stitch (softened #9EA68F)
        "CT": "#8F9A83",  # subtle top-corner stitch glint (from #9EA68F)
        # Inner shirt: oatmeal linen (#B5A88F / #D9CEB8 / #EAE2CF)
        "T0": "#9D9078",
        "T1": "#B5A88F",
        "T2": "#D9CEB8",
        "T3": "#EAE2CF",
        # Walnut leather (#4A2D1A / #6D4529 / #8A5C3B) + map + plain brass
        "L0": "#361F11",
        "L1": "#4A2D1A",
        "L2": "#6D4529",
        "L3": "#7F5334",
        "L4": "#916341",
        "MP": "#E2D3B1",
        "MS": "#C9B791",
        "MR": "#59808C",
        "BC": "#B8934A",
        "BD": "#8C6D32",
        # Trousers (#4A3F38 ramp) & boots (#3D2315 / #593622 / #734A32)
        "P0": "#2E2622",
        "P1": "#3F352F",
        "P2": "#4A3F38",
        "P3": "#60534A",
        "B0": "#26160D",
        "B1": "#3D2315",
        "B2": "#593622",
        "B3": "#734A32",
        "B4": "#865B40",
    }
    s = SkinCanvas(pal)

    # --- HEAD (base) ---
    # Side-swept part at x=2, sweeping softly to viewer's right (char's left).
    s.paint("head", "front", [
        "H1 H3 H2 H4 H4 H3 H3 H1",
        "H2 H4 H1 H4 H5 H4 H3 H2",
        "H2 H2 S2 S3 S2 H3 H2 H1",
        "H1 BR BS S4 S4 BS BR H1",
        "H1 ES EP S3 S3 EP ES H1",
        "H2 EW EH S4 S4 EH EW H1",
        "S2 S3 S3 S3 S3 S3 S3 H2",
        "S2 S2 S3 SM SM S3 S2 S2",
    ])
    # Right side (col 0=back, col 7=front): hair swept back to low nape, subtle ear/jaw
    s.paint("head", "right", [
        "H1 H2 H3 H4 H4 H3 H3 H2",
        "H2 H3 H4 H5 H4 H4 H3 H2",
        "H2 H3 H3 H4 H4 H3 H3 H2",
        "H1 H2 H3 H3 H3 H3 H2 H2",
        "H1 H2 H2 H3 H3 H2 S1 H1",
        "H1 H1 H2 H2 H2 S2 S2 H2",
        "H0 H1 H1 H2 S1 S2 S3 S2",
        "H0 H1 H1 S0 S1 S2 S2 S2",
    ])
    # Left side (col 0=front, col 7=back): slightly longer side-swept temple lock
    s.paint("head", "left", [
        "H2 H3 H3 H4 H4 H3 H2 H1",
        "H2 H3 H4 H4 H5 H4 H3 H2",
        "H2 H3 H3 H4 H4 H3 H3 H2",
        "H2 H2 H3 H3 H3 H3 H2 H1",
        "H1 S1 H2 H3 H3 H2 H2 H1",
        "H1 S2 S2 H2 H2 H2 H1 H1",
        "H2 S2 S2 S1 H2 H1 H1 H0",
        "S2 S2 S2 S1 S0 H1 H1 H0",
    ])
    # Back (col 0=char L, col 7=char R): strands converging smoothly toward nape center
    s.paint("head", "back", [
        "H1 H2 H3 H2 H3 H3 H2 H1",
        "H2 H3 H5 H3 H4 H5 H3 H2",
        "H2 H4 H5 H3 H5 H4 H3 H2",
        "H1 H3 H4 H2 H3 H4 H2 H1",
        "H1 H2 H3 H2 H3 H3 H2 H1",
        "H0 H1 H2 H3 H3 H2 H1 H0",
        "H0 H1 H1 H2 H2 H1 H1 H0",
        "H0 H0 H1 H0 H0 H1 H0 H0",
    ])
    # Top (row 0=back, row 7=front; col 0=char R, col 7=char L): part at x=2
    s.paint("head", "top", [
        "H1 H2 H3 H3 H3 H3 H2 H1",
        "H2 H3 H3 H4 H4 H3 H3 H2",
        "H2 H4 H3 H4 H5 H4 H3 H2",
        "H3 H4 H2 H5 H5 H4 H4 H2",
        "H3 H5 H2 H5 H6 H5 H4 H3",
        "H3 H4 H1 H4 H5 H5 H4 H3",
        "H2 H4 H1 H4 H5 H4 H3 H2",
        "H2 H3 H2 H4 H4 H3 H3 H2",
    ])
    # Bottom (row 0=back/nape, row 7=front/chin)
    s.paint("head", "bottom", [
        "H0 H0 H1 H0 H0 H1 H0 H0",
        "H0 H1 H1 H1 H1 H1 H1 H0",
        "H1 S0 S0 S0 S0 S0 S0 H1",
        "S0 S0 S1 S1 S1 S1 S0 S0",
        "S0 S1 S1 S1 S1 S1 S1 S0",
        "S0 S1 S1 S2 S2 S1 S1 S0",
        "S1 S1 S2 S2 S2 S2 S1 S1",
        "S1 S1 S2 S2 S2 S2 S1 S1",
    ])

    # --- HAT (overlay, grow=0.5) ---
    # Sculpted side-swept bangs & soft temple framing (keeps both brows & eyes open)
    s.paint("hat", "front", [
        "H2 H4 H3 H4 H5 H4 H3 H2",
        "H3 H5 H2 H5 H6 H5 H4 H3",
        "H3 H3 .  .  .  H4 H3 H2",
        "H2 .  .  .  .  .  .  H3",
        "H2 .  .  .  .  .  .  H2",
        ".  .  .  .  .  .  .  H2",
        ".  .  .  .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
    ])
    s.paint("hat", "right", [
        "H2 H3 H4 H3 H5 H4 H3 H2",
        "H2 H4 H5 H4 H6 H5 H4 H3",
        "H2 H3 H5 H3 H5 H4 H3 H3",
        "H1 H3 H4 H3 H4 H3 .  H2",
        "H1 H2 H3 H2 H3 .  .  H2",
        "H1 H2 H3 H2 .  .  .  .",
        "H1 H2 H1 .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
    ])
    s.paint("hat", "left", [
        "H2 H3 H4 H5 H3 H4 H3 H2",
        "H3 H4 H5 H6 H4 H5 H4 H2",
        "H2 H3 H4 H5 H3 H5 H3 H2",
        "H3 .  H3 H4 H3 H4 H3 H1",
        "H2 .  .  H3 H2 H3 H2 H1",
        "H2 .  .  .  H2 H3 H2 H1",
        ".  .  .  .  .  H1 H2 H1",
        ".  .  .  .  .  .  .  .",
    ])
    # Back: richer chestnut strand ribbons converging into low ponytail knot & muted tie
    s.paint("hat", "back", [
        "H1 H3 H4 H3 H3 H4 H3 H1",
        "H2 H4 H5 H3 H4 H5 H4 H2",
        "H2 H4 H6 H4 H5 H6 H3 H2",
        "H1 H3 H4 H3 H4 H4 H2 H1",
        "H1 H2 H4 H2 H3 H4 H2 H1",
        "H1 H2 H3 H3 H3 H2 H1 H1",
        ".  H1 H2 H3 H3 H2 H1 .",
        ".  .  .  R1 R0 .  .  .",
    ])
    s.paint("hat", "top", [
        "H2 H3 H3 H4 H4 H3 H3 H2",
        "H2 H3 H4 H4 H5 H4 H3 H2",
        "H3 H4 H3 H5 H5 H4 H4 H3",
        "H3 H5 .  H5 H6 H5 H4 H3",
        "H3 H5 .  H5 H6 H5 H4 H3",
        "H3 H4 .  H5 H5 H5 H4 H3",
        "H3 H4 .  H4 H5 H4 H4 H3",
        "H2 H4 H3 H4 H5 H4 H3 H2",
    ])
    s.paint("hat", "bottom", [
        ".  .  .  H1 H1 .  .  .",
        ".  .  .  .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
    ])

    # --- BODY (base) ---
    # Front (col 0=char R, col 7=char L): forest-green coat over oatmeal linen shirt,
    # walnut belt at y=8, sleek diagonal strap from (1,0) to (6,9), satchel at (6..7, 9..11).
    s.paint("body", "front", [
        "C4 L3 T3 S1 S1 T3 C4 C3",
        "C3 L2 T2 T2 T2 T2 C3 C2",
        "C3 C2 T2 T3 T3 T2 C2 C2",
        "C3 C2 T1 T3 T3 T1 C2 C1",
        "C2 C2 C1 T2 T3 C1 C2 C1",
        "C2 C2 C1 T2 T2 C1 C2 C1",
        "C2 C1 C1 T2 T2 C1 C1 C1",
        "C2 C1 C1 T1 T1 C1 C1 C1",
        "C1 L1 L2 BC BD L2 L1 C1",
        "C2 C2 C1 P2 P2 C1 L2 L1",
        "C2 C2 C1 P2 P2 C1 L2 L1",
        "C1 C2 C0 P1 P1 C0 L1 L0",
    ])
    # Back (col 0=char L, col 7=char R): full tailored coat (ponytail & strap float on jacket!)
    s.paint("body", "back", [
        "C3 C4 C4 C0 C0 C4 C4 C3",
        "C3 C4 C4 C0 C0 C4 C4 C3",
        "C3 C4 C3 C0 C0 C3 C4 C3",
        "C2 C2 C2 C0 C0 C2 C2 C2",
        "C2 C3 C3 C1 C1 C3 C3 C2",
        "C2 C3 C4 C1 C1 C4 C3 C2",
        "C1 C3 C3 C1 C2 C3 C3 C1",
        "C1 C2 C3 C2 C2 C3 C2 C1",
        "C1 L1 L2 L2 L2 L2 L1 C1",
        "L1 L2 C3 C2 C2 C3 C3 C2",
        "L1 L2 C3 C2 C2 C3 C3 C2",
        "L0 L1 C2 C1 C1 C2 C2 C1",
    ])
    # Right side (col 0=back, col 3=front): clean coat side + belt
    s.paint("body", "right", [
        "C2 C3 C3 C2",
        "C2 C3 C3 C2",
        "C1 C2 C2 C1",
        "C1 C2 C2 C1",
        "C1 C2 C2 C1",
        "C1 C2 C2 C1",
        "C1 C1 C2 C1",
        "C0 C1 C1 C0",
        "L1 L2 L2 L1",
        "C1 C2 C2 C1",
        "C1 C2 C2 C1",
        "C0 C1 C1 C0",
    ])
    # Left side (col 0=front, col 3=back): coat side + strap/satchel at left hip
    s.paint("body", "left", [
        "C2 C3 C3 C2",
        "C2 C3 C3 C2",
        "C1 C2 C2 C1",
        "C1 C2 C2 C1",
        "C1 C2 C2 C1",
        "C1 C2 C2 C1",
        "C1 C2 C1 C1",
        "C0 C1 C1 C0",
        "L2 L1 L1 L2",
        "L2 MP MS L2",
        "L3 L4 L3 L2",
        "L2 L2 L2 L1",
    ])
    # Top (row 0=back, row 3=front; col 0=char R, col 7=char L): strap at x=1
    s.paint("body", "top", [
        "C4 L3 C4 C1 C1 C4 C4 C3",
        "C4 L3 T2 S0 S0 T2 C4 C3",
        "C4 L3 T2 S1 S1 T2 C4 C3",
        "C4 L3 T3 S1 S1 T3 C4 C3",
    ])
    # Bottom (row 0=back, row 3=front)
    s.paint("body", "bottom", [
        "C0 C1 C1 P0 P0 C1 C1 C0",
        "C0 P0 P0 P0 P0 P0 P0 C0",
        "C0 P0 P0 P0 P0 P0 P0 C0",
        "C0 C1 C0 P0 P0 C0 L0 L0",
    ])

    # --- JACKET (overlay, grow=0.25) ---
    # Front: tailored lapels, sleek 1px diagonal walnut crossbody strap (R shoulder -> L hip),
    # waist belt, and top of left-hip satchel with tiny peeking parchment map corner.
    s.paint("jacket", "front", [
        "C4 L4 T3 .  .  T3 C5 C4",
        "C4 L3 C5 .  .  C5 C4 C3",
        "C3 C4 L4 .  .  C5 C4 C3",
        "C3 C4 L3 .  .  C4 C3 C2",
        "C3 C3 C4 L4 .  C4 C3 C2",
        "C3 C3 C4 .  L3 C4 C3 C2",
        "C3 C3 C4 .  L4 C4 C2 C2",
        "C2 C3 C3 .  .  L3 C2 C2",
        "L1 L2 L2 BC BD L2 L3 L1",
        "C3 C3 C4 .  .  C3 MP MS",
        "C3 C4 C3 .  .  C3 L4 L3",
        "C2 C3 C2 .  .  C2 L3 L2",
    ])
    # Back: raised collar, sleek 2px low chestnut ponytail (y=0..6) floating cleanly over the
    # base coat, crisp diagonal walnut strap (6,0)->(1,8) passing beneath it, waist belt,
    # flared lower coat (y=9..11), and left-hip satchel + peeking map corner.
    s.paint("jacket", "back", [
        "C4 C5 C4 H1 H0 C5 L4 C4",
        ".  .  .  H4 H2 .  L4 .",
        ".  .  .  H5 H2 L4 .  .",
        ".  .  .  H4 H1 L3 .  .",
        ".  .  .  H3 H1 .  .  .",
        ".  .  .  H2 H0 .  .  .",
        ".  .  L4 H1 .  .  .  .",
        ".  L4 .  .  .  .  .  .",
        "L1 L3 L2 L3 L3 L2 L2 L1",
        "MS MP C3 C2 C2 C3 C4 C2",
        "L3 L4 C3 C2 C2 C3 C4 C2",
        "L2 L3 C2 C1 C1 C2 C3 C2",
    ])
    s.paint("jacket", "right", [
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        "L1 L2 L2 L1",
        "C2 C2 C3 C2",
        "C2 C3 C3 C2",
        "C1 C2 C2 C1",
    ])
    s.paint("jacket", "left", [
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        "L2 L1 L1 L2",
        "L3 MP MR L2",
        "L4 L4 L3 L3",
        "L2 L3 L2 L2",
    ])
    s.paint("jacket", "top", [
        "C5 L4 C4 H1 H1 C4 C5 C4",
        "C4 L4 .  .  .  .  C4 C3",
        "C4 L4 .  .  .  .  C4 C3",
        "C5 L4 T3 .  .  T3 C5 C4",
    ])

    # --- SLIM ARMS (3x12x4) ---
    # Right arm (outer = right face, inner = left face)
    s.paint("right_arm", "front", [
        "C5 C4 C3",
        "C4 C4 C2",
        "C4 C3 C2",
        "C3 C3 C2",
        "C3 C3 C1",
        "C2 C2 C1",
        "C3 C3 C2",
        "C1 C1 C0",
        "T2 T3 T1",
        "S2 S3 S1",
        "S3 S4 S2",
        "S2 S2 S1",
    ])
    s.paint("right_arm", "back", [
        "C3 C4 C4",
        "C2 C3 C4",
        "C2 C3 C3",
        "C2 C3 C3",
        "C1 C2 C3",
        "C1 C2 C2",
        "C2 C2 C3",
        "C0 C1 C1",
        "T1 T2 T2",
        "S1 S2 S2",
        "S1 S3 S2",
        "S1 S2 S1",
    ])
    s.paint("right_arm", "right", [
        "C4 C5 C5 C4",
        "C3 C4 C4 C4",
        "C3 C4 C3 C3",
        "C3 C3 C3 C3",
        "C2 C3 C3 C3",
        "C2 C2 C2 C2",
        "C2 C3 C3 C2",
        "C1 C1 C1 C1",
        "T1 T2 T3 T2",
        "S2 S3 S3 S2",
        "S2 S3 S4 S3",
        "S1 S2 S2 S2",
    ])
    s.paint("right_arm", "left", [
        "C1 C2 C2 C1",
        "C1 C2 C2 C1",
        "C1 C1 C2 C1",
        "C0 C1 C1 C1",
        "C0 C1 C1 C0",
        "C0 C1 C1 C0",
        "C1 C1 C1 C1",
        "C0 C0 C0 C0",
        "T0 T1 T1 T0",
        "S0 S1 S1 S0",
        "S1 S2 S2 S1",
        "S0 S1 S1 S0",
    ])
    s.paint("right_arm", "top", [
        "C4 C4 C3",
        "C5 C5 C4",
        "C5 C5 C4",
        "C4 C4 C3",
    ])
    s.paint("right_arm", "bottom", [
        "S0 S1 S0",
        "S1 S2 S1",
        "S1 S2 S1",
        "S1 S1 S0",
    ])

    # Left arm (mirror of right arm: outer = left face, inner = right face)
    s.paint("left_arm", "front", [
        "C3 C4 C5",
        "C2 C4 C4",
        "C2 C3 C4",
        "C2 C3 C3",
        "C1 C3 C3",
        "C1 C2 C2",
        "C2 C3 C3",
        "C0 C1 C1",
        "T1 T3 T2",
        "S1 S3 S2",
        "S2 S4 S3",
        "S1 S2 S2",
    ])
    s.paint("left_arm", "back", [
        "C4 C4 C3",
        "C4 C3 C2",
        "C3 C3 C2",
        "C3 C3 C2",
        "C3 C2 C1",
        "C2 C2 C1",
        "C3 C2 C2",
        "C1 C1 C0",
        "T2 T2 T1",
        "S2 S2 S1",
        "S2 S3 S1",
        "S1 S2 S1",
    ])
    s.paint("left_arm", "left", [
        "C4 C5 C5 C4",
        "C4 C4 C4 C3",
        "C3 C3 C4 C3",
        "C3 C3 C3 C3",
        "C3 C3 C3 C2",
        "C2 C2 C2 C2",
        "C2 C3 C3 C2",
        "C1 C1 C1 C1",
        "T2 T3 T2 T1",
        "S2 S3 S3 S2",
        "S3 S4 S3 S2",
        "S2 S2 S2 S1",
    ])
    s.paint("left_arm", "right", [
        "C1 C2 C2 C1",
        "C1 C2 C2 C1",
        "C1 C2 C1 C1",
        "C1 C1 C1 C0",
        "C0 C1 C1 C0",
        "C0 C1 C1 C0",
        "C1 C1 C1 C1",
        "C0 C0 C0 C0",
        "T0 T1 T1 T0",
        "S0 S1 S1 S0",
        "S1 S2 S2 S1",
        "S0 S1 S1 S0",
    ])
    s.paint("left_arm", "top", [
        "C3 C4 C4",
        "C4 C5 C5",
        "C4 C5 C5",
        "C3 C4 C4",
    ])
    s.paint("left_arm", "bottom", [
        "S0 S1 S0",
        "S1 S2 S1",
        "S1 S2 S1",
        "S0 S1 S1",
    ])

    # --- SLEEVE OVERLAYS (clean folded coat cuff at y=6..7; sleek slim shoulders) ---
    empty3 = [".  .  ."]
    empty4 = [".  .  .  ."]
    s.paint("right_sleeve", "front", [
        *empty3 * 6,
        "C4 C4 C3",
        "C2 C2 C1",
        *empty3 * 4,
    ])
    s.paint("right_sleeve", "back", [
        *empty3 * 6,
        "C3 C4 C4",
        "C1 C2 C2",
        *empty3 * 4,
    ])
    s.paint("right_sleeve", "right", [
        *empty4 * 6,
        "C3 C4 C4 C3",
        "C1 C2 C2 C1",
        *empty4 * 4,
    ])
    s.paint("right_sleeve", "left", [
        *empty4 * 6,
        "C2 C2 C2 C2",
        "C1 C1 C1 C1",
        *empty4 * 4,
    ])

    s.paint("left_sleeve", "front", [
        *empty3 * 6,
        "C3 C4 C4",
        "C1 C2 C2",
        *empty3 * 4,
    ])
    s.paint("left_sleeve", "back", [
        *empty3 * 6,
        "C4 C4 C3",
        "C2 C2 C1",
        *empty3 * 4,
    ])
    s.paint("left_sleeve", "left", [
        *empty4 * 6,
        "C3 C4 C4 C3",
        "C1 C2 C2 C1",
        *empty4 * 4,
    ])
    s.paint("left_sleeve", "right", [
        *empty4 * 6,
        "C2 C2 C2 C2",
        "C1 C1 C1 C1",
        *empty4 * 4,
    ])

    # --- LEGS (base: brown-grey trousers y=0..6, tall brown boots y=7..11) ---
    s.paint("right_leg", "front", [
        "P0 P1 P1 P0",
        "P1 P2 P2 P1",
        "P1 P2 P2 P1",
        "P1 P2 P3 P1",
        "P1 P2 P3 P1",
        "P1 P2 P2 P1",
        "P0 P1 P1 P0",
        "B3 B4 B4 B2",
        "B1 B2 B1 B1",
        "B1 B2 B3 B1",
        "B2 B3 B3 B2",
        "B0 B0 B0 B0",
    ])
    s.paint("right_leg", "back", [
        "P0 P0 P0 P0",
        "P0 P1 P1 P0",
        "P0 P1 P1 P0",
        "P1 P1 P1 P0",
        "P1 P2 P1 P1",
        "P1 P2 P1 P0",
        "P0 P1 P1 P0",
        "B2 B3 B3 B2",
        "B1 B2 B2 B1",
        "B1 B2 B2 B1",
        "B1 B1 B2 B1",
        "B0 B0 B0 B0",
    ])
    s.paint("right_leg", "right", [
        "P0 P1 P1 P0",
        "P0 P1 P1 P1",
        "P0 P1 P2 P1",
        "P1 P1 P2 P1",
        "P1 P2 P2 P2",
        "P1 P1 P2 P1",
        "P0 P1 P1 P0",
        "B2 B3 B4 B3",
        "B1 B2 B2 B2",
        "B1 B2 B2 B3",
        "B1 B2 B3 B3",
        "B0 B0 B0 B0",
    ])
    s.paint("right_leg", "left", [
        "P0 P0 P0 P0",
        "P0 P1 P1 P0",
        "P0 P1 P1 P0",
        "P0 P1 P1 P0",
        "P0 P1 P1 P0",
        "P0 P1 P1 P0",
        "P0 P0 P0 P0",
        "B1 B2 B2 B1",
        "B1 B1 B1 B1",
        "B1 B1 B2 B1",
        "B1 B1 B2 B1",
        "B0 B0 B0 B0",
    ])
    s.paint("right_leg", "top", [
        "P0 P0 P0 P0",
        "P0 P1 P1 P0",
        "P0 P1 P1 P0",
        "P0 P0 P0 P0",
    ])
    s.paint("right_leg", "bottom", [
        "B0 B0 B0 B0",
        "B0 B1 B1 B0",
        "B0 B0 B0 B0",
        "B0 B1 B1 B0",
    ])

    s.paint("left_leg", "front", [
        "P0 P1 P1 P0",
        "P1 P2 P2 P1",
        "P1 P2 P2 P1",
        "P1 P3 P2 P1",
        "P1 P3 P2 P1",
        "P1 P2 P2 P1",
        "P0 P1 P1 P0",
        "B2 B4 B4 B3",
        "B1 B1 B2 B1",
        "B1 B3 B2 B1",
        "B2 B3 B3 B2",
        "B0 B0 B0 B0",
    ])
    s.paint("left_leg", "back", [
        "P0 P0 P0 P0",
        "P0 P1 P1 P0",
        "P0 P1 P1 P0",
        "P0 P1 P1 P1",
        "P1 P1 P2 P1",
        "P0 P1 P2 P1",
        "P0 P1 P1 P0",
        "B2 B3 B3 B2",
        "B1 B2 B2 B1",
        "B1 B2 B2 B1",
        "B1 B2 B1 B1",
        "B0 B0 B0 B0",
    ])
    s.paint("left_leg", "left", [
        "P0 P1 P1 P0",
        "P1 P1 P1 P0",
        "P1 P2 P1 P0",
        "P1 P2 P1 P1",
        "P2 P2 P2 P1",
        "P1 P2 P1 P1",
        "P0 P1 P1 P0",
        "B3 B4 B3 B2",
        "B2 B2 B2 B1",
        "B3 B2 B2 B1",
        "B3 B3 B2 B1",
        "B0 B0 B0 B0",
    ])
    s.paint("left_leg", "right", [
        "P0 P0 P0 P0",
        "P0 P1 P1 P0",
        "P0 P1 P1 P0",
        "P0 P1 P1 P0",
        "P0 P1 P1 P0",
        "P0 P1 P1 P0",
        "P0 P0 P0 P0",
        "B1 B2 B2 B1",
        "B1 B1 B1 B1",
        "B1 B2 B1 B1",
        "B1 B2 B1 B1",
        "B0 B0 B0 B0",
    ])
    s.paint("left_leg", "top", [
        "P0 P0 P0 P0",
        "P0 P1 P1 P0",
        "P0 P1 P1 P0",
        "P0 P0 P0 P0",
    ])
    s.paint("left_leg", "bottom", [
        "B0 B0 B0 B0",
        "B0 B1 B1 B0",
        "B0 B0 B0 B0",
        "B0 B1 B1 B0",
    ])

    # --- PANTS OVERLAY (coat tail y=0..5 + center-back vent + lower-right patch
    #     + left-hip satchel y=0..3 + folded boot cuff y=7) ---
    # Right pants (viewer's LEFT in front, viewer's RIGHT in back)
    s.paint("right_pants", "front", [
        "C2 C3 C2 .",
        "C2 C3 C3 .",
        "C2 C3 C2 .",
        "C2 C3 .  .",
        "C1 C2 .  .",
        "C0 C1 .  .",
        ".  .  .  .",
        "B3 B4 B4 B2",
        *empty4 * 4,
    ])
    # Back of right_pants: col 0 is center-back vent edge; col 1..2 y=2..3 is a neat 2x2 stitched patch
    s.paint("right_pants", "back", [
        "C1 C2 C3 C2",
        "C1 C3 C3 C2",
        "C0 CT CP C2",
        "C0 CP CS C2",
        ".  C1 C2 C1",
        ".  C0 C1 C0",
        ".  .  .  .",
        "B2 B3 B3 B2",
        *empty4 * 4,
    ])
    s.paint("right_pants", "right", [
        "C2 C2 C3 C2",
        "C2 C3 C3 C2",
        "C2 C3 C2 C2",
        "C1 C2 C2 C2",
        "C1 C2 C2 C1",
        "C0 C1 C1 C0",
        ".  .  .  .",
        "B2 B3 B4 B3",
        *empty4 * 4,
    ])

    # Left pants (viewer's RIGHT in front, viewer's LEFT in back) — carries satchel!
    s.paint("left_pants", "front", [
        ".  C2 L3 L4",
        ".  C3 L1 L2",
        ".  C2 L2 L1",
        ".  .  L0 L0",
        ".  .  C2 C1",
        ".  .  C1 C0",
        ".  .  .  .",
        "B2 B4 B4 B3",
        *empty4 * 4,
    ])
    s.paint("left_pants", "back", [
        "L4 L3 C2 C1",
        "L2 L1 C3 C1",
        "L1 L2 C2 C0",
        "L0 L0 C2 C0",
        "C1 C2 C1 .",
        "C0 C1 C0 .",
        ".  .  .  .",
        "B2 B3 B3 B2",
        *empty4 * 4,
    ])
    # Outer left face (col 0=front, col 3=back): crisp satchel flap + plain brass clasp below hand
    s.paint("left_pants", "left", [
        "L4 L4 L3 L3",
        "L2 BC BD L2",
        "L2 L3 L2 L1",
        "L0 L1 L1 L0",
        "C1 C2 C2 C1",
        "C0 C1 C1 C0",
        ".  .  .  .",
        "B3 B4 B3 B2",
        *empty4 * 4,
    ])

    return s.buf


def build_lyra() -> bytearray:
    """Lyra (~25-26, youthful, relaxed, likes looking nice): luminous cool
    silver-grey long straight hair (no wizard hat), pale grey-violet eyes,
    muted ivory vintage collar, antique pewter round buttons, deep blue-grey
    shawl with gentle V-hem, dusty slate-blue long pleated skirt, dark shoes."""
    pal = {
        # Hair: luminous cool silver-grey (#696E7E / #8F93A3 / #B8BCC9 / #DCE0EA)
        "H0": "#696E7E",
        "H1": "#878C9D",
        "H2": "#9FA4B4",
        "H3": "#B8BCC9",
        "H4": "#C9CDD8",
        "H5": "#DCE0EA",
        "H6": "#E7EAF1",
        # Skin: fair cool-warm (#CFA897 / #F0CFC0 / #F7DFD3 + gentle transitions)
        "S0": "#BA9282",
        "S1": "#CFA897",
        "S2": "#E3BEB0",
        "S3": "#F0CFC0",
        "S4": "#F7DFD3",
        "SM": "#D8AEA0",  # delicate muted natural lip hint (no pink blush)
        # Eyes: pale grey-violet (#3E3852 / #847BA3 / #ACA3C7) + muted ivory sclera
        "EM": "#443C5E",
        "EH": "#9287B5",
        "EW": "#EFEAE4",
        "ES": "#E8E3DF",
        "BR": "#9592A4",
        "BS": "#B4AEBC",
        # Shawl: deep blue-grey (#1C1F2B / #282C3D / #383E54 / #4D5570)
        "W0": "#1C1F2B",
        "W1": "#282C3D",
        "W2": "#303548",
        "W3": "#383E54",
        "W4": "#424962",
        "W5": "#4D5570",
        "W6": "#59627F",
        # Dress / pleated skirt: dusty slate-blue (#3B4B5C / #4E6278 / #688099 / #879EB5)
        "D0": "#3B4B5C",
        "D1": "#4E6278",
        "D2": "#5B7189",
        "D3": "#688099",
        "D4": "#778FA7",
        "D5": "#879EB5",
        # Vintage ivory collar & cuff piping (#DCD7CC ramp)
        "I0": "#B4AEA2",
        "I1": "#C9C3B7",
        "I2": "#DCD7CC",
        "I3": "#EAE6DC",
        # Antique pewter round buttons / clasp (#8C8982 ramp)
        "K1": "#8C8982",
        "K2": "#BFBCB4",
        # Simple vintage dark leather shoes (#453835 ramp)
        "F0": "#261E1C",
        "F1": "#342A27",
        "F2": "#453835",
        "F3": "#61504B",
    }
    s = SkinCanvas(pal)

    # --- HEAD (base) ---
    # Youthful softly-parted airy curtain bangs (part near x=3..4), gentle relaxed brows,
    # silky side locks framing the face.
    s.paint("head", "front", [
        "H1 H3 H4 H3 H2 H4 H3 H1",
        "H2 H4 H5 H4 H3 H5 H4 H2",
        "H2 H3 H3 S3 S3 H3 H3 H2",
        "H1 BR BS S4 S4 BS BR H1",
        "H1 ES EM S3 S3 EM ES H1",
        "H1 EW EH S4 S4 EH EW H1",
        "H1 S3 S3 S3 S3 S3 S3 H1",
        "H1 S2 S3 SM SM S3 S2 H1",
    ])
    # Right side (col 0=back, col 7=front): silky straight vertical ribbons + soft cheek curve
    s.paint("head", "right", [
        "H1 H3 H2 H3 H3 H2 H3 H1",
        "H2 H4 H3 H4 H5 H3 H4 H2",
        "H2 H5 H3 H5 H6 H4 H5 H3",
        "H2 H4 H2 H4 H4 H3 H3 H2",
        "H1 H3 H2 H3 H4 H2 S2 H2",
        "H1 H3 H2 H3 H3 S2 S3 H2",
        "H1 H2 H1 H3 H2 S2 S3 H1",
        "H0 H2 H1 H2 H2 S1 S2 H1",
    ])
    # Left side (col 0=front, col 7=back)
    s.paint("head", "left", [
        "H1 H3 H2 H3 H3 H2 H3 H1",
        "H2 H4 H3 H5 H4 H3 H4 H2",
        "H3 H5 H4 H6 H5 H3 H5 H2",
        "H2 H3 H3 H4 H4 H2 H4 H2",
        "H2 S2 H2 H4 H3 H2 H3 H1",
        "H2 S3 S2 H3 H3 H2 H3 H1",
        "H1 S3 S2 H2 H3 H1 H2 H1",
        "H1 S2 S1 H2 H2 H1 H2 H0",
    ])
    # Back (col 0=char L, col 7=char R): wide luminous silky vertical ribbons + angel-ring sheen
    s.paint("head", "back", [
        "H1 H3 H3 H2 H3 H3 H2 H1",
        "H2 H4 H4 H3 H4 H4 H3 H2",
        "H2 H5 H6 H3 H5 H6 H4 H2",
        "H2 H4 H5 H2 H4 H5 H3 H2",
        "H1 H3 H4 H2 H3 H4 H2 H1",
        "H1 H3 H4 H2 H3 H4 H2 H1",
        "H1 H2 H3 H1 H3 H3 H2 H1",
        "H0 H2 H3 H1 H2 H3 H1 H0",
    ])
    # Top (row 0=back, row 7=front): soft off-center part at x=4
    s.paint("head", "top", [
        "H2 H3 H4 H4 H3 H4 H3 H2",
        "H3 H4 H5 H4 H3 H5 H4 H3",
        "H3 H4 H5 H5 H3 H5 H4 H3",
        "H3 H5 H6 H5 H2 H5 H5 H3",
        "H3 H5 H6 H5 H2 H6 H5 H3",
        "H3 H5 H5 H4 H2 H5 H5 H3",
        "H3 H4 H5 H4 H2 H5 H4 H3",
        "H2 H4 H4 H3 H2 H4 H4 H2",
    ])
    # Bottom (row 0=back, row 7=front)
    s.paint("head", "bottom", [
        "H0 H1 H1 H0 H0 H1 H1 H0",
        "H0 H1 H2 H1 H1 H2 H1 H0",
        "H1 H0 S0 S0 S0 S0 H0 H1",
        "H1 S0 S1 S1 S1 S1 S0 H1",
        "H1 S1 S1 S2 S2 S1 S1 H1",
        "H1 S1 S2 S2 S2 S2 S1 H1",
        "H1 S1 S2 S2 S2 S2 S1 H1",
        "H1 S1 S2 S2 S2 S2 S1 H1",
    ])

    # --- HAT (overlay, grow=0.5) ---
    # Airy curtain bangs + graceful long face-framing strands on x=0 and x=7
    s.paint("hat", "front", [
        "H2 H3 H4 H3 H2 H4 H3 H2",
        "H3 H5 H6 H4 H3 H6 H5 H3",
        "H2 H4 H3 .  .  H3 H4 H2",
        "H2 .  .  .  .  .  .  H2",
        "H3 .  .  .  .  .  .  H3",
        "H2 .  .  .  .  .  .  H2",
        "H2 .  .  .  .  .  .  H2",
        "H1 .  .  .  .  .  .  H1",
    ])
    s.paint("hat", "right", [
        "H2 H3 H3 H4 H4 H3 H3 H2",
        "H2 H4 H3 H5 H5 H3 H4 H3",
        "H3 H5 H4 H6 H6 H4 H5 H2",
        "H2 H4 H3 H4 H5 H3 .  H2",
        "H2 H3 H2 H4 H4 H2 .  H3",
        "H1 H3 H2 H3 H3 .  .  H2",
        "H1 H3 H2 H3 H2 .  .  H2",
        "H1 H2 H1 H2 H2 .  .  H1",
    ])
    s.paint("hat", "left", [
        "H2 H3 H3 H4 H4 H3 H3 H2",
        "H3 H4 H3 H5 H5 H3 H4 H2",
        "H2 H5 H4 H6 H6 H4 H5 H3",
        "H2 .  H3 H5 H4 H3 H4 H2",
        "H3 .  H2 H4 H4 H2 H3 H2",
        "H2 .  .  H3 H3 H2 H3 H1",
        "H2 .  .  H2 H3 H2 H3 H1",
        "H1 .  .  H2 H2 H1 H2 H1",
    ])
    s.paint("hat", "back", [
        "H2 H3 H4 H2 H3 H4 H3 H2",
        "H2 H4 H5 H3 H4 H5 H4 H2",
        "H3 H5 H6 H4 H5 H6 H4 H3",
        "H2 H4 H5 H3 H4 H5 H3 H2",
        "H2 H3 H4 H2 H3 H4 H3 H2",
        "H1 H3 H4 H2 H3 H4 H2 H1",
        "H1 H3 H4 H2 H3 H4 H2 H1",
        "H1 H2 H3 H1 H3 H3 H2 H1",
    ])
    s.paint("hat", "top", [
        "H3 H4 H4 H4 H3 H4 H4 H3",
        "H3 H4 H5 H5 H4 H5 H4 H3",
        "H4 H5 H6 H5 .  H5 H5 H4",
        "H4 H5 H6 H5 .  H6 H5 H4",
        "H4 H5 H6 H5 .  H6 H5 H4",
        "H4 H5 H5 H4 .  H5 H5 H4",
        "H3 H5 H5 H4 .  H5 H5 H3",
        "H3 H4 H5 H4 H3 H5 H4 H3",
    ])
    s.paint("hat", "bottom", [
        "H1 H2 H2 H1 H1 H2 H2 H1",
        ".  .  .  .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
    ])

    # --- BODY (base) ---
    # Front: vintage ivory collar, deep blue-grey shawl, fitted dusty slate-blue bodice
    # with small antique pewter round buttons, soft fitted waist (y=8), and a continuous
    # 3-pleat box-pleat skirt top (y=9..11): [D2 D4 D2 D5 | D5 D2 D4 D2] (lit center!).
    s.paint("body", "front", [
        "W4 W4 I2 S2 S2 I2 W4 W4",
        "W3 W4 I3 I2 I2 I3 W4 W3",
        "W3 W3 W2 K2 K1 W2 W3 W3",
        "W2 W3 W2 D3 D2 W2 W3 W2",
        "W2 W2 D1 K2 D2 D1 W2 W2",
        "W1 D1 D3 D3 D2 D3 D1 W1",
        "D1 D3 D4 K2 D2 D4 D3 D1",
        "D1 D2 D3 D3 D2 D3 D2 D1",
        "D0 D1 D0 D1 D1 D0 D1 D0",
        "D1 D3 D2 D4 D4 D2 D3 D1",
        "D2 D4 D2 D5 D5 D2 D4 D2",
        "D2 D4 D2 D5 D5 D2 D4 D2",
    ])
    # Back: deep blue-grey shawl with clean gentle V-hem (y=0..8), soft waist, pleated skirt.
    # (Full shawl drawn on base so under-hair is complete & clean!)
    s.paint("body", "back", [
        "W4 W5 W4 W3 W3 W4 W5 W4",
        "W4 W4 W3 W3 W3 W3 W4 W4",
        "W3 W4 W3 W2 W2 W3 W4 W3",
        "W3 W3 W3 W2 W2 W3 W3 W3",
        "W2 W3 W3 W2 W2 W3 W3 W2",
        "W1 W2 W3 W3 W3 W3 W2 W1",
        "D1 W1 W2 W3 W3 W2 W1 D1",
        "D2 D2 W1 W2 W2 W1 D2 D2",
        "D1 D1 D1 W1 W1 D1 D1 D1",
        "D1 D3 D2 D4 D4 D2 D3 D1",
        "D2 D4 D2 D4 D4 D2 D4 D2",
        "D2 D4 D2 D5 D5 D2 D4 D2",
    ])
    # Right side (col 0=back, col 3=front): shawl dips gently toward back
    s.paint("body", "right", [
        "W3 W4 W4 W3",
        "W3 W4 W4 W3",
        "W2 W3 W3 W2",
        "W2 W3 W3 W2",
        "W2 W2 W2 W1",
        "W1 W1 D1 D1",
        "D1 D2 D2 D1",
        "D1 D2 D2 D1",
        "D0 D1 D1 D0",
        "D1 D3 D2 D1",
        "D2 D3 D2 D2",
        "D2 D4 D2 D2",
    ])
    # Left side (col 0=front, col 3=back)
    s.paint("body", "left", [
        "W3 W4 W4 W3",
        "W3 W4 W4 W3",
        "W2 W3 W3 W2",
        "W2 W3 W3 W2",
        "W1 W2 W2 W2",
        "D1 D1 W1 W1",
        "D1 D2 D2 D1",
        "D1 D2 D2 D1",
        "D0 D1 D1 D0",
        "D1 D2 D3 D1",
        "D2 D2 D3 D2",
        "D2 D2 D4 D2",
    ])
    s.paint("body", "top", [
        "W5 H2 H3 H2 H2 H3 H2 W5",
        "W5 W4 I2 S0 S0 I2 W4 W5",
        "W5 W4 I2 S1 S1 I2 W4 W5",
        "W5 W4 I3 S2 S2 I3 W4 W5",
    ])
    s.paint("body", "bottom", [
        "D0 D1 D1 D0 D0 D1 D1 D0",
        "D0 D0 D0 D0 D0 D0 D0 D0",
        "D0 D0 D0 D0 D0 D0 D0 D0",
        "D0 D1 D1 D0 D0 D1 D1 D0",
    ])

    # --- JACKET (overlay, grow=0.25) ---
    # Front: slender silver-grey front hair locks (x=0,7), crisp ivory vintage collar,
    # draped dark blue-grey shawl with gentle V-hem & round pewter clasp, soft waist & pleats.
    s.paint("jacket", "front", [
        "H3 W5 I3 .  .  I3 W5 H3",
        "H3 W5 I2 I3 I3 I2 W5 H3",
        "H2 W4 W3 K2 K1 W3 W4 H2",
        "H2 W4 W3 .  .  W3 W4 H2",
        "H1 W3 W1 .  .  W1 W3 W3",
        "W2 W1 .  .  .  .  W1 W2",
        ".  .  .  .  .  .  .  .",
        ".  .  .  .  .  .  .  .",
        "D0 D1 D0 W4 W4 D0 D1 D0",
        ".  D3 .  D4 D4 .  D3 .",
        ".  D4 .  D5 D5 .  D4 .",
        "D2 D4 D2 D5 D5 D2 D4 D2",
    ])
    # Back: wide silky layered silver-grey hair flowing over the dark shawl,
    # framed cleanly by the dark shawl's shoulders and crisp gentle V-hem!
    s.paint("jacket", "back", [
        "H1 H3 H4 H2 H3 H4 H3 H1",
        "W4 H3 H4 H2 H4 H4 H2 W4",
        "W4 H4 H5 H3 H4 H5 H3 W4",
        "W3 H3 H5 H2 H4 H5 H2 W3",
        "W3 H3 H4 H2 H3 H4 H2 W3",
        "W1 H2 H3 H1 H3 H3 H1 W1",
        ".  W2 H2 H2 H2 H3 W2 .",
        ".  .  W2 H1 H2 W2 .  .",
        ".  .  .  W1 W1 .  .  .",
        ".  D3 .  D4 D4 .  D3 .",
        ".  D4 .  D4 D4 .  D4 .",
        "D2 D4 D2 D5 D5 D2 D4 D2",
    ])
    s.paint("jacket", "right", [
        "W4 W5 W5 W4",
        "W3 W4 W4 W3",
        "W3 W3 W3 W3",
        "W2 W3 W3 W2",
        "W2 W2 W1 W1",
        "W1 W1 .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        "D2 D4 D2 D2",
    ])
    s.paint("jacket", "left", [
        "W4 W5 W5 W4",
        "W3 W4 W4 W3",
        "W3 W3 W3 W3",
        "W2 W3 W3 W2",
        "W1 W1 W2 W2",
        ".  .  W1 W1",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        ".  .  .  .",
        "D2 D2 D4 D2",
    ])
    s.paint("jacket", "top", [
        "H2 H3 H4 H3 H3 H4 H3 H2",
        "W5 W5 I2 .  .  I2 W5 W5",
        "W5 W5 I2 .  .  I2 W5 W5",
        "H3 W5 I3 .  .  I3 W5 H3",
    ])

    # --- SLIM ARMS (3x12x4) ---
    # Upper shawl drape (y=0..4), dusty slate-blue vintage dress sleeve (y=5..7),
    # muted ivory cuff (y=8), fair hands (y=9..11).
    s.paint("right_arm", "front", [
        "W5 W5 W4",
        "W5 W4 W3",
        "W4 W3 W2",
        "W3 W3 W2",
        "D1 W1 W1",
        "D2 D1 D0",
        "D3 D4 D2",
        "D3 D3 D2",
        "I2 I3 I1",
        "S2 S3 S1",
        "S3 S4 S2",
        "S2 S2 S1",
    ])
    s.paint("right_arm", "back", [
        "W4 W5 W5",
        "W3 W4 W4",
        "W2 W3 W4",
        "W2 W3 W3",
        "W1 W2 D1",
        "D0 D1 D2",
        "D2 D3 D3",
        "D2 D3 D3",
        "I1 I2 I2",
        "S1 S2 S2",
        "S1 S3 S2",
        "S1 S2 S1",
    ])
    s.paint("right_arm", "right", [
        "W4 W5 W6 W5",
        "W4 W5 W5 W4",
        "W3 W4 W4 W4",
        "W3 W3 W4 W3",
        "W2 W1 D1 D1",
        "D1 D1 D2 D2",
        "D2 D3 D4 D3",
        "D2 D3 D3 D3",
        "I1 I2 I3 I2",
        "S2 S3 S3 S2",
        "S2 S3 S4 S3",
        "S1 S2 S2 S2",
    ])
    s.paint("right_arm", "left", [
        "W2 W2 W2 W2",
        "W1 W2 W2 W1",
        "W1 W2 W2 W1",
        "W1 W1 W1 W1",
        "W0 W1 W1 W0",
        "D0 D0 D0 D0",
        "D0 D1 D1 D0",
        "D0 D1 D1 D0",
        "I0 I1 I1 I0",
        "S0 S1 S1 S0",
        "S1 S2 S2 S1",
        "S0 S1 S1 S0",
    ])
    s.paint("right_arm", "top", [
        "W4 W5 W4",
        "W5 W6 W5",
        "W5 W6 W5",
        "W5 W5 W4",
    ])
    s.paint("right_arm", "bottom", [
        "S0 S1 S0",
        "S1 S2 S1",
        "S1 S2 S1",
        "S1 S1 S0",
    ])

    s.paint("left_arm", "front", [
        "W4 W5 W5",
        "W3 W4 W5",
        "W2 W3 W4",
        "W2 W3 W3",
        "W1 W1 D1",
        "D0 D1 D2",
        "D2 D4 D3",
        "D2 D3 D3",
        "I1 I3 I2",
        "S1 S3 S2",
        "S2 S4 S3",
        "S1 S2 S2",
    ])
    s.paint("left_arm", "back", [
        "W5 W5 W4",
        "W4 W4 W3",
        "W4 W3 W2",
        "W3 W3 W2",
        "D1 W2 W1",
        "D2 D1 D0",
        "D3 D3 D2",
        "D3 D3 D2",
        "I2 I2 I1",
        "S2 S2 S1",
        "S2 S3 S1",
        "S1 S2 S1",
    ])
    s.paint("left_arm", "left", [
        "W5 W6 W5 W4",
        "W4 W5 W5 W4",
        "W4 W4 W4 W3",
        "W3 W4 W3 W3",
        "D1 D1 W1 W2",
        "D2 D2 D1 D1",
        "D3 D4 D3 D2",
        "D3 D3 D3 D2",
        "I2 I3 I2 I1",
        "S2 S3 S3 S2",
        "S3 S4 S3 S2",
        "S2 S2 S2 S1",
    ])
    s.paint("left_arm", "right", [
        "W2 W2 W2 W2",
        "W1 W2 W2 W1",
        "W1 W2 W2 W1",
        "W1 W1 W1 W1",
        "W0 W1 W1 W0",
        "D0 D0 D0 D0",
        "D0 D1 D1 D0",
        "D0 D1 D1 D0",
        "I0 I1 I1 I0",
        "S0 S1 S1 S0",
        "S1 S2 S2 S1",
        "S0 S1 S1 S0",
    ])
    s.paint("left_arm", "top", [
        "W4 W5 W4",
        "W5 W6 W5",
        "W5 W6 W5",
        "W4 W5 W5",
    ])
    s.paint("left_arm", "bottom", [
        "S0 S1 S0",
        "S1 S2 S1",
        "S1 S2 S1",
        "S0 S1 S1",
    ])

    # --- SLEEVE OVERLAYS (draped shawl cap on y=0..4, gentle curve + ivory cuff y=8) ---
    empty3 = [".  .  ."]
    empty4 = [".  .  .  ."]
    s.paint("right_sleeve", "front", [
        "W5 W5 W4",
        "W5 W4 W3",
        "W4 W4 W3",
        "W2 W3 W3",
        ".  W1 W1",
        *empty3 * 3,
        "I2 I3 I1",
        *empty3 * 3,
    ])
    s.paint("right_sleeve", "back", [
        "W4 W5 W5",
        "W3 W4 W5",
        "W3 W4 W4",
        "W3 W3 W2",
        "W1 W2 .",
        *empty3 * 3,
        "I1 I2 I2",
        *empty3 * 3,
    ])
    s.paint("right_sleeve", "right", [
        "W4 W5 W6 W5",
        "W4 W5 W5 W4",
        "W3 W4 W4 W4",
        "W2 W3 W3 W2",
        "W1 W1 .  .",
        *empty4 * 3,
        "I1 I2 I3 I2",
        *empty4 * 3,
    ])
    s.paint("right_sleeve", "left", [
        *empty4 * 8,
        "I0 I1 I1 I0",
        *empty4 * 3,
    ])
    s.paint("right_sleeve", "top", [
        "W4 W5 W4",
        "W5 W6 W5",
        "W5 W6 W5",
        "W5 W5 W4",
    ])

    s.paint("left_sleeve", "front", [
        "W4 W5 W5",
        "W3 W4 W5",
        "W3 W4 W4",
        "W3 W3 W2",
        "W1 W1 .",
        *empty3 * 3,
        "I1 I3 I2",
        *empty3 * 3,
    ])
    s.paint("left_sleeve", "back", [
        "W5 W5 W4",
        "W5 W4 W3",
        "W4 W4 W3",
        "W2 W3 W3",
        ".  W2 W1",
        *empty3 * 3,
        "I2 I2 I1",
        *empty3 * 3,
    ])
    s.paint("left_sleeve", "left", [
        "W5 W6 W5 W4",
        "W4 W5 W5 W4",
        "W4 W4 W4 W3",
        "W2 W3 W3 W2",
        ".  .  W1 W1",
        *empty4 * 3,
        "I2 I3 I2 I1",
        *empty4 * 3,
    ])
    s.paint("left_sleeve", "right", [
        *empty4 * 8,
        "I0 I1 I1 I0",
        *empty4 * 3,
    ])
    s.paint("left_sleeve", "top", [
        "W4 W5 W4",
        "W5 W6 W5",
        "W5 W6 W5",
        "W4 W5 W5",
    ])

    # --- LEGS (base: continuous dusty slate-blue pleated skirt y=0..9, dark shoes y=10..11) ---
    # 8px-wide symmetrical 3-pleat box-pleat rhythm matching body y=11:
    #   [D2 D4 D2 D5 | D5 D2 D4 D2] — lit center box-pleat avoids a "trouser seam"
    #   and matches across the tiny right_pants/left_pants center overlap!
    skirt_r_front = [
        "D2 D4 D2 D5",
        "D2 D4 D2 D5",
        "D2 D4 D2 D4",
        "D2 D3 D1 D4",
        "D1 D3 D1 D4",
        "D1 D3 D1 D4",
        "D1 D3 D0 D3",
        "D1 D2 D0 D3",
        "D0 D1 D0 D1",  # subtle vintage hem tuck
        "D1 D2 D1 D2",
    ]
    skirt_l_front = [
        "D5 D2 D4 D2",
        "D5 D2 D4 D2",
        "D4 D2 D4 D2",
        "D4 D1 D3 D2",
        "D4 D1 D3 D1",
        "D4 D1 D3 D1",
        "D3 D0 D3 D1",
        "D3 D0 D2 D1",
        "D1 D0 D1 D0",
        "D2 D1 D2 D1",
    ]
    skirt_side_r = [
        "D2 D4 D2 D2",
        "D2 D4 D1 D3",
        "D2 D4 D1 D3",
        "D1 D3 D1 D3",
        "D1 D3 D1 D3",
        "D1 D3 D0 D2",
        "D1 D2 D0 D2",
        "D0 D2 D0 D2",
        "D0 D1 D0 D1",
        "D1 D2 D1 D2",
    ]
    skirt_side_l = [
        "D2 D2 D4 D2",
        "D3 D1 D4 D2",
        "D3 D1 D4 D2",
        "D3 D1 D3 D1",
        "D3 D1 D3 D1",
        "D2 D0 D3 D1",
        "D2 D0 D2 D1",
        "D2 D0 D2 D0",
        "D1 D0 D1 D0",
        "D2 D1 D2 D1",
    ]
    skirt_inner = ["D0 D1 D1 D0"] * 6 + ["D0 D0 D0 D0"] * 4

    s.paint("right_leg", "front", skirt_r_front + ["F1 F3 F2 F0", "F0 F0 F0 F0"])
    s.paint("right_leg", "back", skirt_l_front + ["F0 F2 F2 F1", "F0 F0 F0 F0"])
    s.paint("right_leg", "right", skirt_side_r + ["F1 F2 F2 F3", "F0 F0 F0 F0"])
    s.paint("right_leg", "left", skirt_inner + ["F0 F1 F1 F0", "F0 F0 F0 F0"])
    s.paint("right_leg", "top", ["D0 D1 D1 D0", "D0 D0 D0 D0", "D0 D0 D0 D0", "D0 D1 D1 D0"])
    s.paint("right_leg", "bottom", ["F0 F0 F0 F0", "F0 F1 F1 F0", "F0 F0 F0 F0", "F0 F1 F1 F0"])

    s.paint("left_leg", "front", skirt_l_front + ["F0 F2 F3 F1", "F0 F0 F0 F0"])
    s.paint("left_leg", "back", skirt_r_front + ["F1 F2 F2 F0", "F0 F0 F0 F0"])
    s.paint("left_leg", "left", skirt_side_l + ["F3 F2 F2 F1", "F0 F0 F0 F0"])
    s.paint("left_leg", "right", skirt_inner + ["F0 F1 F1 F0", "F0 F0 F0 F0"])
    s.paint("left_leg", "top", ["D0 D1 D1 D0", "D0 D0 D0 D0", "D0 D0 D0 D0", "D0 D1 D1 D0"])
    s.paint("left_leg", "bottom", ["F0 F0 F0 F0", "F0 F1 F1 F0", "F0 F0 F0 F0", "F0 F1 F1 F0"])

    # --- PANTS OVERLAY (flowing box-pleated skirt y=0..9 with recessed side creases
    #     at y=1..5 and continuous bell-like lower hem y=6..9; shoes peek out y=10..11) ---
    ov_half_left = [
        "D2 D4 D2 D5",
        "D2 D4 .  D5",
        "D2 D4 .  D4",
        "D2 D3 .  D4",
        "D1 D3 .  D4",
        "D1 D3 .  D4",
        "D1 D3 D0 D3",
        "D1 D2 D0 D3",
        "D0 D1 D0 D1",
        "D1 D2 D1 D3",
        ".  .  .  .",
        ".  .  .  .",
    ]
    ov_half_right = [
        "D5 D2 D4 D2",
        "D5 .  D4 D2",
        "D4 .  D4 D2",
        "D4 .  D3 D2",
        "D4 .  D3 D1",
        "D4 .  D3 D1",
        "D3 D0 D3 D1",
        "D3 D0 D2 D1",
        "D1 D0 D1 D0",
        "D3 D1 D2 D1",
        ".  .  .  .",
        ".  .  .  .",
    ]
    s.paint("right_pants", "front", ov_half_left)
    s.paint("left_pants", "front", ov_half_right)
    s.paint("left_pants", "back", ov_half_left)
    s.paint("right_pants", "back", ov_half_right)
    s.paint("right_pants", "right", [
        "D2 D4 D2 D2",
        "D2 D4 .  D3",
        "D2 D4 .  D3",
        "D1 D3 .  D3",
        "D1 D3 .  D3",
        "D1 D3 .  D2",
        "D1 D2 D0 D2",
        "D0 D2 D0 D2",
        "D0 D1 D0 D1",
        "D1 D2 D1 D2",
        ".  .  .  .",
        ".  .  .  .",
    ])
    s.paint("left_pants", "left", [
        "D2 D2 D4 D2",
        "D3 .  D4 D2",
        "D3 .  D4 D2",
        "D3 .  D3 D1",
        "D3 .  D3 D1",
        "D2 .  D3 D1",
        "D2 D0 D2 D1",
        "D2 D0 D2 D0",
        "D1 D0 D1 D0",
        "D2 D1 D2 D1",
        ".  .  .  .",
        ".  .  .  .",
    ])

    return s.buf


def validate_skin(name: str, buf: bytearray) -> dict[str, float]:
    base_mask = [[False] * 64 for _ in range(64)]
    ov_owner: list[list[str | None]] = [[None] * 64 for _ in range(64)]
    for bname, is_ov, u, v, dx, dy, dz, *_ in SLIM_BOXES:
        for _fname, (rx, ry, rw, rh) in face_rects(u, v, dx, dy, dz).items():
            for y in range(ry, ry + rh):
                for x in range(rx, rx + rw):
                    if is_ov:
                        assert ov_owner[y][x] is None and not base_mask[y][x]
                        ov_owner[y][x] = bname
                    else:
                        assert not base_mask[y][x] and ov_owner[y][x] is None
                        base_mask[y][x] = True

    ov_counts: dict[str, int] = {b[0]: 0 for b in SLIM_BOXES if b[1]}
    luma_sum = 0.0
    r_sum = g_sum = b_sum = 0.0
    opaque = 0
    colors = set()
    for y in range(64):
        for x in range(64):
            i = (y * 64 + x) * 4
            r, g, b, a = buf[i], buf[i + 1], buf[i + 2], buf[i + 3]
            if a not in (0, 255):
                raise AssertionError(f"{name}: non-binary alpha {a} at ({x},{y})")
            if base_mask[y][x]:
                if a != 255:
                    raise AssertionError(f"{name}: transparent base pixel at ({x},{y})")
            elif ov_owner[y][x] is not None:
                if a == 255:
                    ov_counts[ov_owner[y][x]] += 1
            else:
                if a != 0:
                    raise AssertionError(f"{name}: opaque unused/padding pixel at ({x},{y})")
            if a == 255:
                if (r, g, b) in ((0, 0, 0), (255, 255, 255)):
                    raise AssertionError(f"{name}: forbidden pure black/white at ({x},{y})")
                colors.add((r, g, b))
                luma_sum += 0.2126 * r + 0.7152 * g + 0.0722 * b
                r_sum += r
                g_sum += g
                b_sum += b
                opaque += 1
    for k, cnt in ov_counts.items():
        if cnt == 0:
            raise AssertionError(f"{name}: overlay {k} is empty")
    return {
        "opaque": opaque,
        "colors": len(colors),
        "mean_luma": luma_sum / opaque,
        "mean_r": r_sum / opaque,
        "mean_g": g_sum / opaque,
        "mean_b": b_sum / opaque,
        **{f"ov_{k}": v for k, v in ov_counts.items()},
    }


# --- Minimal 5x7 bitmap font for crisp preview sheet labels ---
FONT_5X7 = {
    "A": ["01110", "10001", "10001", "11111", "10001", "10001", "10001"],
    "B": ["11110", "10001", "10001", "11110", "10001", "10001", "11110"],
    "C": ["01110", "10001", "10000", "10000", "10000", "10001", "01110"],
    "D": ["11100", "10010", "10001", "10001", "10001", "10010", "11100"],
    "E": ["11111", "10000", "10000", "11110", "10000", "10000", "11111"],
    "F": ["11111", "10000", "10000", "11110", "10000", "10000", "10000"],
    "G": ["01110", "10001", "10000", "10111", "10001", "10001", "01110"],
    "H": ["10001", "10001", "10001", "11111", "10001", "10001", "10001"],
    "I": ["01110", "00100", "00100", "00100", "00100", "00100", "01110"],
    "J": ["00111", "00010", "00010", "00010", "10010", "10010", "01100"],
    "K": ["10001", "10010", "10100", "11000", "10100", "10010", "10001"],
    "L": ["10000", "10000", "10000", "10000", "10000", "10000", "11111"],
    "M": ["10001", "11011", "10101", "10101", "10001", "10001", "10001"],
    "N": ["10001", "11001", "10101", "10011", "10001", "10001", "10001"],
    "O": ["01110", "10001", "10001", "10001", "10001", "10001", "01110"],
    "P": ["11110", "10001", "10001", "11110", "10000", "10000", "10000"],
    "Q": ["01110", "10001", "10001", "10001", "10101", "10010", "01101"],
    "R": ["11110", "10001", "10001", "11110", "10100", "10010", "10001"],
    "S": ["01111", "10000", "10000", "01110", "00001", "00001", "11110"],
    "T": ["11111", "00100", "00100", "00100", "00100", "00100", "00100"],
    "U": ["10001", "10001", "10001", "10001", "10001", "10001", "01110"],
    "V": ["10001", "10001", "10001", "10001", "10001", "01010", "00100"],
    "W": ["10001", "10001", "10001", "10101", "10101", "11011", "10001"],
    "X": ["10001", "10001", "01010", "00100", "01010", "10001", "10001"],
    "Y": ["10001", "10001", "01010", "00100", "00100", "00100", "00100"],
    "Z": ["11111", "00001", "00010", "00100", "01000", "10000", "11111"],
    "0": ["01110", "10011", "10101", "10101", "11001", "10001", "01110"],
    "1": ["00100", "01100", "00100", "00100", "00100", "00100", "01110"],
    "2": ["01110", "10001", "00001", "00110", "01000", "10000", "11111"],
    "3": ["11110", "00001", "00001", "01110", "00001", "00001", "11110"],
    "4": ["00010", "00110", "01010", "10010", "11111", "00010", "00010"],
    "5": ["11111", "10000", "11110", "00001", "00001", "10001", "01110"],
    "6": ["01110", "10000", "11110", "10001", "10001", "10001", "01110"],
    "7": ["11111", "00001", "00010", "00100", "01000", "01000", "01000"],
    "8": ["01110", "10001", "10001", "01110", "10001", "10001", "01110"],
    "9": ["01110", "10001", "10001", "01111", "00001", "00001", "01110"],
    "/": ["00001", "00010", "00010", "00100", "01000", "01000", "10000"],
    "-": ["00000", "00000", "00000", "11111", "00000", "00000", "00000"],
    "+": ["00000", "00100", "00100", "11111", "00100", "00100", "00000"],
    ":": ["00000", "00100", "00100", "00000", "00100", "00100", "00000"],
    ".": ["00000", "00000", "00000", "00000", "00000", "00100", "00100"],
    ",": ["00000", "00000", "00000", "00000", "00100", "00100", "01000"],
    "|": ["00100", "00100", "00100", "00100", "00100", "00100", "00100"],
    "(": ["00010", "00100", "01000", "01000", "01000", "00100", "00010"],
    ")": ["01000", "00100", "00010", "00010", "00010", "00100", "01000"],
    "&": ["01100", "10010", "10100", "01000", "10101", "10010", "01101"],
    "#": ["01010", "11111", "01010", "01010", "11111", "01010", "00000"],
    "_": ["00000", "00000", "00000", "00000", "00000", "00000", "11111"],
    "=": ["00000", "00000", "11111", "00000", "11111", "00000", "00000"],
    " ": ["00000"] * 7,
}


class Canvas:
    def __init__(self, w: int, h: int, bg: tuple[int, int, int]) -> None:
        self.w = w
        self.h = h
        self.buf = bytearray(bytes((bg[0], bg[1], bg[2], 255)) * (w * h))

    def fill_rect(self, x: int, y: int, w: int, h: int, rgb: tuple[int, int, int]) -> None:
        x0 = max(0, x)
        y0 = max(0, y)
        x1 = min(self.w, x + w)
        y1 = min(self.h, y + h)
        if x0 >= x1 or y0 >= y1:
            return
        row = bytes((rgb[0], rgb[1], rgb[2], 255)) * (x1 - x0)
        for yy in range(y0, y1):
            off = (yy * self.w + x0) * 4
            self.buf[off : off + len(row)] = row

    def fill_rect_alpha(self, x: int, y: int, w: int, h: int, rgb: tuple[int, int, int], alpha: float) -> None:
        x0 = max(0, x)
        y0 = max(0, y)
        x1 = min(self.w, x + w)
        y1 = min(self.h, y + h)
        inv = 1.0 - alpha
        for yy in range(y0, y1):
            for xx in range(x0, x1):
                i = (yy * self.w + xx) * 4
                self.buf[i] = int(self.buf[i] * inv + rgb[0] * alpha)
                self.buf[i + 1] = int(self.buf[i + 1] * inv + rgb[1] * alpha)
                self.buf[i + 2] = int(self.buf[i + 2] * inv + rgb[2] * alpha)

    def rect_border(self, x: int, y: int, w: int, h: int, rgb: tuple[int, int, int]) -> None:
        self.fill_rect(x, y, w, 1, rgb)
        self.fill_rect(x, y + h - 1, w, 1, rgb)
        self.fill_rect(x, y, 1, h, rgb)
        self.fill_rect(x + w - 1, y, 1, h, rgb)

    def text(self, x: int, y: int, s: str, rgb: tuple[int, int, int], scale: int = 1, center: bool = False) -> None:
        s = s.upper()
        if center:
            x -= (len(s) * 6 * scale - scale) // 2
        cx = x
        for ch in s:
            glyph = FONT_5X7.get(ch, FONT_5X7[" "])
            for r, line in enumerate(glyph):
                for c, bit in enumerate(line):
                    if bit == "1":
                        self.fill_rect(cx + c * scale, y + r * scale, scale, scale, rgb)
            cx += 6 * scale

    def blit_face_scaled(
        self,
        skin: bytearray,
        rx: int,
        ry: int,
        rw: int,
        rh: int,
        dx0: float,
        dy0: float,
        dx1: float,
        dy1: float,
        shade: float = 1.0,
    ) -> None:
        """Nearest-neighbor blit of a UV rect into floating-point target bounds."""
        ix0 = max(0, int(round(dx0)))
        iy0 = max(0, int(round(dy0)))
        ix1 = min(self.w, int(round(dx1)))
        iy1 = min(self.h, int(round(dy1)))
        tw = dx1 - dx0
        th = dy1 - dy0
        if tw <= 0 or th <= 0:
            return
        for py in range(iy0, iy1):
            ty = int(((py + 0.5 - dy0) / th) * rh)
            ty = 0 if ty < 0 else (rh - 1 if ty >= rh else ty)
            for px in range(ix0, ix1):
                tx = int(((px + 0.5 - dx0) / tw) * rw)
                tx = 0 if tx < 0 else (rw - 1 if tx >= rw else tx)
                si = ((ry + ty) * 64 + (rx + tx)) * 4
                if skin[si + 3] == 0:
                    continue
                di = (py * self.w + px) * 4
                self.buf[di] = min(255, int(skin[si] * shade))
                self.buf[di + 1] = min(255, int(skin[si + 1] * shade))
                self.buf[di + 2] = min(255, int(skin[si + 2] * shade))


def draw_ortho(
    canvas: Canvas,
    skin: bytearray,
    view: str,
    cx: float,
    top_y: float,
    scale: float,
    overlays: bool = True,
    expand_overlays: bool = True,
    hide_parts: set[str] | None = None,
    shadow: bool = True,
) -> None:
    """Draw an exact orthographic view (front/back/right/left) of a PLAYER_SLIM skin.

    Uses legs centered at x=-2/+2 (touching cleanly, no 0.2px seam) for crisp
    integer-pixel orthographic alignment, while keeping true 0.5/0.25 grow on overlays.
    """
    hidden = hide_parts or set()
    # Ground contact shadow
    if shadow and scale >= 4:
        sw = int((11 if view in ("front", "back") else 6) * scale)
        sh = max(3, int(0.6 * scale))
        canvas.fill_rect_alpha(int(cx - sw / 2), int(top_y + 32 * scale - sh // 3), sw, sh, (90, 82, 74), 0.20)

    def box_bounds(name: str) -> tuple[float, float, float, float, float, float, float]:
        _n, is_ov, _u, _v, dx, dy, dz, x0, y0, z0, grow = BOX_BY_NAME[name]
        if name in ("right_leg", "right_pants"):
            x0 = -4.0
        elif name in ("left_leg", "left_pants"):
            x0 = 0.0
        g = grow if (is_ov and expand_overlays) else 0.0
        return x0 - g, y0 - g, z0 - g, x0 + dx + g, y0 + dy + g, z0 + dz + g, g

    if view == "front":
        order = [
            "right_leg", "left_leg", "body", "right_arm", "left_arm",
            "right_pants", "left_pants", "jacket", "right_sleeve", "left_sleeve",
            "head", "hat",
        ]
        face = "front"
    elif view == "back":
        order = [
            "left_leg", "right_leg", "body", "left_arm", "right_arm",
            "left_pants", "right_pants", "jacket", "left_sleeve", "right_sleeve",
            "head", "hat",
        ]
        face = "back"
    elif view == "right":
        # Viewer at -X looking toward +X (char faces RIGHT on screen)
        order = [
            "right_leg", "body", "head",
            "right_pants", "jacket", "hat",
            "right_arm", "right_sleeve",
        ]
        face = "right"
    elif view == "left":
        # Viewer at +X looking toward -X (char faces LEFT on screen)
        order = [
            "left_leg", "body", "head",
            "left_pants", "jacket", "hat",
            "left_arm", "left_sleeve",
        ]
        face = "left"
    else:
        raise ValueError(view)

    for name in order:
        if name in hidden:
            continue
        _n, is_ov, u, v, dx, dy, dz, *_ = BOX_BY_NAME[name]
        if is_ov and not overlays:
            continue
        x0, y0, z0, x1, y1, z1, _g = box_bounds(name)
        rx, ry, rw, rh = face_rects(u, v, dx, dy, dz)[face]
        if view == "front":
            sx0, sx1 = cx + x0 * scale, cx + x1 * scale
        elif view == "back":
            sx0, sx1 = cx - x1 * scale, cx - x0 * scale
        elif view == "right":
            sx0, sx1 = cx - z1 * scale, cx - z0 * scale
        else:  # left
            sx0, sx1 = cx + z0 * scale, cx + z1 * scale
        sy0 = top_y + (y0 + 8.0) * scale
        sy1 = top_y + (y1 + 8.0) * scale
        canvas.blit_face_scaled(skin, rx, ry, rw, rh, sx0, sy0, sx1, sy1)


def draw_3d(
    canvas: Canvas,
    skin: bytearray,
    cx: float,
    cy: float,
    box_w: int,
    box_h: int,
    yaw_deg: float,
    pitch_deg: float,
    scale: float,
) -> None:
    """Perspective-correct software 3D render matching MC 1.21.1 ModelPart.Cube/Polygon UVs.

    yaw_deg=0 looks at front (-Z), yaw_deg=180 looks at back (+Z).
    Positive yaw orbits camera toward +X (character's left, showing Aria's satchel!).
    """
    # Convert model space (+Y down, -Z front, +X char L) to camera-friendly world:
    # wx = x, wy = -(y - 8.0) (up, centered on torso), wz = -z (+Z = front toward yaw=0 camera)
    yaw = math.radians(yaw_deg)
    pitch = math.radians(pitch_deg)
    cyaw, syaw = math.cos(yaw), math.sin(yaw)
    cpit, spit = math.cos(pitch), math.sin(pitch)
    cam_dist = 64.0
    fov_scale = scale * cam_dist

    # Soft directional daylight matching vanilla-like 3/4 readability
    lx, ly, lz = 0.35, 0.78, 0.52
    ll = math.sqrt(lx * lx + ly * ly + lz * lz)
    lx, ly, lz = lx / ll, ly / ll, lz / ll

    def to_cam(mx: float, my: float, mz: float) -> tuple[float, float, float]:
        wx, wy, wz = mx, 8.0 - my, -mz
        # Orbit camera by yaw around Y, then pitch around X
        rx = wx * cyaw - wz * syaw
        rz = wx * syaw + wz * cyaw
        ry = wy * cpit - rz * spit
        rz2 = wy * spit + rz * cpit
        depth = cam_dist - rz2
        return rx, ry, depth

    def to_world_n(nx: float, ny: float, nz: float) -> tuple[float, float, float]:
        return nx, -ny, -nz

    x_orig = int(cx - box_w // 2)
    y_orig = int(cy - box_h // 2)
    zbuf = [1e9] * (box_w * box_h)

    # Soft elliptical ground shadow
    sh_y = int(cy + (16.0 * cpit) * scale)
    sh_rx = int(5.8 * scale)
    sh_ry = max(3, int(2.0 * scale))
    for dy in range(-sh_ry, sh_ry + 1):
        for dx in range(-sh_rx, sh_rx + 1):
            d2 = (dx / sh_rx) ** 2 + (dy / sh_ry) ** 2
            if d2 <= 1.0:
                px, py = int(cx) + dx, sh_y + dy
                if 0 <= px < canvas.w and 0 <= py < canvas.h:
                    a = 0.22 * (1.0 - d2)
                    i = (py * canvas.w + px) * 4
                    canvas.buf[i] = int(canvas.buf[i] * (1 - a) + 78 * a)
                    canvas.buf[i + 1] = int(canvas.buf[i + 1] * (1 - a) + 72 * a)
                    canvas.buf[i + 2] = int(canvas.buf[i + 2] * (1 - a) + 65 * a)

    def raster_tri(
        p0: tuple[float, float, float, float, float],
        p1: tuple[float, float, float, float, float],
        p2: tuple[float, float, float, float, float],
        shade: float,
    ) -> None:
        # p = (sx, sy, inv_z, u_over_z, v_over_z)
        x0, y0, w0, u0, v0 = p0
        x1, y1, w1, u1, v1 = p1
        x2, y2, w2, u2, v2 = p2
        area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
        if abs(area) < 1e-6:
            return
        inv_area = 1.0 / area
        minx = max(0, int(math.floor(min(x0, x1, x2))))
        maxx = min(box_w - 1, int(math.ceil(max(x0, x1, x2))))
        miny = max(0, int(math.floor(min(y0, y1, y2))))
        maxy = min(box_h - 1, int(math.ceil(max(y0, y1, y2))))
        for py in range(miny, maxy + 1):
            fy = py + 0.5
            for px in range(minx, maxx + 1):
                fx = px + 0.5
                b0 = ((x1 - fx) * (y2 - fy) - (y1 - fy) * (x2 - fx)) * inv_area
                if b0 < -1e-5:
                    continue
                b1 = ((x2 - fx) * (y0 - fy) - (y2 - fy) * (x0 - fx)) * inv_area
                if b1 < -1e-5:
                    continue
                b2 = 1.0 - b0 - b1
                if b2 < -1e-5:
                    continue
                inv_z = b0 * w0 + b1 * w1 + b2 * w2
                z = 1.0 / inv_z
                zi = py * box_w + px
                if z >= zbuf[zi]:
                    continue
                tu = (b0 * u0 + b1 * u1 + b2 * u2) * z
                tv = (b0 * v0 + b1 * v1 + b2 * v2) * z
                tx = max(0, min(63, int(tu)))
                ty = max(0, min(63, int(tv)))
                si = (ty * 64 + tx) * 4
                if skin[si + 3] == 0:
                    continue
                zbuf[zi] = z
                gx = x_orig + px
                gy = y_orig + py
                if 0 <= gx < canvas.w and 0 <= gy < canvas.h:
                    di = (gy * canvas.w + gx) * 4
                    canvas.buf[di] = min(255, int(skin[si] * shade))
                    canvas.buf[di + 1] = min(255, int(skin[si + 1] * shade))
                    canvas.buf[di + 2] = min(255, int(skin[si + 2] * shade))

    for bname, is_ov, u, v, dx, dy, dz, bx0, by0, bz0, grow in SLIM_BOXES:
        # Match clean leg separation + tiny bias for overlay overlap order
        if bname in ("right_leg", "right_pants"):
            bx0 = -4.0
        elif bname in ("left_leg", "left_pants"):
            bx0 = 0.0
        g = grow
        if bname == "jacket":
            g += 0.008  # deterministic tie-break against pants at y=11.75..12.25
        elif bname == "left_pants":
            g += 0.003
        x0, y0, z0 = bx0 - g, by0 - g, bz0 - g
        x1, y1, z1 = bx0 + dx + g, by0 + dy + g, bz0 + dz + g
        # Exact MC 1.21.1 ModelPart.Cube vertices
        v7 = (x0, y0, z0)
        v0 = (x1, y0, z0)
        v1 = (x1, y1, z0)
        v2 = (x0, y1, z0)
        v3 = (x0, y0, z1)
        v4 = (x1, y0, z1)
        v5 = (x1, y1, z1)
        v6 = (x0, y1, z1)
        f4 = float(u)
        f5 = float(u + dz)
        f6 = float(u + dz + dx)
        f7 = float(u + dz + 2 * dx)
        f8 = float(u + 2 * dz + dx)
        f9 = float(u + 2 * dz + 2 * dx)
        f10 = float(v)
        f11 = float(v + dz)
        f12 = float(v + dz + dy)
        eps = 0.001
        polys = [
            ((v4, v3, v7, v0), f5 + eps, f10 + eps, f6 - eps, f11 - eps, (0, -1, 0)),  # DOWN (top)
            ((v1, v2, v6, v5), f6 + eps, f11 - eps, f7 - eps, f10 + eps, (0, 1, 0)),   # UP (bottom)
            ((v7, v3, v6, v2), f4 + eps, f11 + eps, f5 - eps, f12 - eps, (-1, 0, 0)),  # WEST (char R)
            ((v0, v7, v2, v1), f5 + eps, f11 + eps, f6 - eps, f12 - eps, (0, 0, -1)),  # NORTH (front)
            ((v4, v0, v1, v5), f6 + eps, f11 + eps, f8 - eps, f12 - eps, (1, 0, 0)),   # EAST (char L)
            ((v3, v4, v5, v6), f8 + eps, f11 + eps, f9 - eps, f12 - eps, (0, 0, 1)),   # SOUTH (back)
        ]
        for verts, pu0, pv0, pu1, pv1, nrm in polys:
            # Polygon maps [0]->(u1,v0), [1]->(u0,v0), [2]->(u0,v1), [3]->(u1,v1)
            uvs = ((pu1, pv0), (pu0, pv0), (pu0, pv1), (pu1, pv1))
            wnx, wny, wnz = to_world_n(*nrm)
            # Rotate light with camera horizontally so back 3/4 is also pleasantly lit
            clx = lx * cyaw + lz * syaw
            clz = -lx * syaw + lz * cyaw
            ndotl = wnx * clx + wny * ly + wnz * clz
            shade = 0.84 + 0.22 * max(-0.35, ndotl)
            if wny > 0.5:
                shade = 1.05
            elif wny < -0.5:
                shade = 0.68
            proj = []
            for (mx, my, mz), (tu, tv) in zip(verts, uvs):
                rx, ry, depth = to_cam(mx, my, mz)
                inv_z = 1.0 / depth
                sx = box_w * 0.5 + rx * fov_scale * inv_z
                sy = box_h * 0.5 - ry * fov_scale * inv_z
                proj.append((sx, sy, inv_z, tu * inv_z, tv * inv_z))
            raster_tri(proj[0], proj[1], proj[2], shade)
            raster_tri(proj[0], proj[2], proj[3], shade)


def draw_uv_sheet(canvas: Canvas, skin: bytearray, x: int, y: int, scale: int) -> None:
    c1 = (224, 219, 210)
    c2 = (202, 196, 186)
    for py in range(64):
        for px in range(64):
            si = (py * 64 + px) * 4
            if skin[si + 3] > 0:
                rgb = (skin[si], skin[si + 1], skin[si + 2])
            else:
                rgb = c1 if ((px // 4 + py // 4) % 2 == 0) else c2
            canvas.fill_rect(x + px * scale, y + py * scale, scale, scale, rgb)
    canvas.rect_border(x - 1, y - 1, 64 * scale + 2, 64 * scale + 2, (120, 114, 106))


def draw_panel(
    canvas: Canvas,
    x: int,
    y: int,
    w: int,
    h: int,
    title: str,
    subtitle: str,
    accent: tuple[int, int, int],
) -> int:
    hdr_h = 44
    canvas.fill_rect(x, y, w, hdr_h, (42, 41, 40))
    canvas.fill_rect(x, y + hdr_h - 3, w, 3, accent)
    canvas.fill_rect(x, y + hdr_h, w, h - hdr_h, (242, 237, 229))
    canvas.rect_border(x, y, w, h, (66, 63, 60))
    canvas.text(x + 14, y + 9, title, (244, 240, 232), scale=2)
    canvas.text(x + 14, y + 28, subtitle, (190, 184, 175), scale=1)
    return y + hdr_h


def draw_face_closeup(canvas: Canvas, skin: bytearray, cx: float, top_y: float, scale: float) -> None:
    # Base head front (8x8) + expanded hat front (9x9)
    canvas.blit_face_scaled(skin, 8, 8, 8, 8, cx - 4 * scale, top_y, cx + 4 * scale, top_y + 8 * scale)
    canvas.blit_face_scaled(
        skin, 40, 8, 8, 8,
        cx - 4.5 * scale, top_y - 0.5 * scale,
        cx + 4.5 * scale, top_y + 8.5 * scale,
    )


def render_preview(old_aria: bytearray, aria: bytearray, lyra: bytearray, out_path: Path) -> None:
    W, H = 1760, 1260
    c = Canvas(W, H, (28, 28, 28))

    # Top banner
    c.text(24, 16, "ARIA & LYRA // WAVE 4A 64X64 PLAYER SLIM SKINS (FIRST-PASS PREVIEW)", (244, 240, 232), scale=2)
    c.text(
        24, 38,
        "REVERSIBLE FIRST PASS PENDING OWNER REVIEW | BINARY ALPHA 0/255 | EXACT MC 1.21.1 SLIM UVS (3PX ARMS) | PALETTE: REPORTS/E-ART/ART/PALETTE_TOKENS.JSON",
        (185, 180, 172), scale=1,
    )
    c.fill_rect(0, 56, W, 3, (88, 117, 98))
    c.fill_rect(W // 2, 56, W // 2, 3, (104, 128, 153))

    lbl = (72, 68, 63)
    sub_lbl = (118, 112, 104)

    # --- ROW 1: BEFORE (OLD ARIA) + NEW ARIA ---
    r1_y, r1_h = 74, 424
    by = draw_panel(c, 20, r1_y, 380, r1_h, "BEFORE: OLD ARIA", "PLACEHOLDER (10X, OVERLAYS ON)", (130, 102, 76))
    draw_ortho(c, old_aria, "front", 120, by + 26, 10)
    c.text(120, by + 356, "FRONT", lbl, 1, center=True)
    draw_ortho(c, old_aria, "back", 300, by + 26, 10)
    c.text(300, by + 356, "BACK", lbl, 1, center=True)

    ay = draw_panel(
        c, 416, r1_y, 1324, r1_h,
        "NEW ARIA // ARIA_COMPANION.PNG",
        "CHESTNUT LOW PONYTAIL | GREY-GREEN EYES | FOREST COAT + MEND PATCH | WALNUT LEFT-HIP SATCHEL & MAP (10X + 3/4 + BASE)",
        (54, 91, 75),
    )
    draw_ortho(c, aria, "front", 516, ay + 26, 10)
    c.text(516, ay + 356, "FRONT (0)", lbl, 1, center=True)
    draw_ortho(c, aria, "right", 672, ay + 26, 10)
    c.text(672, ay + 356, "RIGHT (CHAR R)", lbl, 1, center=True)
    draw_ortho(c, aria, "back", 828, ay + 26, 10)
    c.text(828, ay + 356, "BACK (180)", lbl, 1, center=True)
    draw_ortho(c, aria, "left", 984, ay + 26, 10)
    c.text(984, ay + 356, "LEFT (CHAR L)", lbl, 1, center=True)

    # 3/4 front & 3/4 back (angled toward +X = char left so satchel + strap shine!)
    draw_3d(c, aria, 1170, ay + 188, 220, 356, yaw_deg=32.0, pitch_deg=14.0, scale=9.2)
    c.text(1170, ay + 356, "3/4 FRONT (L-HIP)", lbl, 1, center=True)
    draw_3d(c, aria, 1390, ay + 188, 220, 356, yaw_deg=148.0, pitch_deg=14.0, scale=9.2)
    c.text(1390, ay + 356, "3/4 BACK (L-HIP)", lbl, 1, center=True)

    # Divider + Base-only (6x) + Left torso no-arm (6x)
    c.fill_rect(1506, ay + 18, 1, r1_h - 80, (212, 206, 196))
    draw_ortho(c, aria, "front", 1566, ay + 26, 5.5, overlays=False)
    c.text(1566, ay + 212, "BASE FRONT", sub_lbl, 1, center=True)
    draw_ortho(c, aria, "back", 1672, ay + 26, 5.5, overlays=False)
    c.text(1672, ay + 212, "BASE BACK", sub_lbl, 1, center=True)
    draw_ortho(c, aria, "left", 1620, ay + 232, 3.6, hide_parts={"left_arm", "left_sleeve"}, shadow=False)
    c.text(1620, ay + 356, "L-SIDE (NO ARM)", sub_lbl, 1, center=True)

    # --- ROW 2: FACE CLOSE-UPS + NEW LYRA ---
    r2_y, r2_h = 514, 424
    fy = draw_panel(c, 20, r2_y, 380, r2_h, "FACE CLOSE-UPS (14X)", "HEAD + EXPANDED HAT OVERLAY (NO BLUSH)", (118, 114, 130))
    draw_face_closeup(c, aria, 120, fy + 32, 14)
    c.text(120, fy + 162, "NEW ARIA", lbl, 1, center=True)
    c.text(120, fy + 174, "GREY-GREEN EYES", sub_lbl, 1, center=True)
    draw_face_closeup(c, lyra, 300, fy + 32, 14)
    c.text(300, fy + 162, "NEW LYRA", lbl, 1, center=True)
    c.text(300, fy + 174, "GREY-VIOLET EYES", sub_lbl, 1, center=True)
    draw_face_closeup(c, old_aria, 120, fy + 218, 12)
    c.text(120, fy + 332, "OLD ARIA (12X)", sub_lbl, 1, center=True)
    # Pair back-view comparison at 4x
    draw_ortho(c, aria, "back", 262, fy + 204, 3.8, shadow=False)
    draw_ortho(c, lyra, "back", 336, fy + 204, 3.8, shadow=False)
    c.text(299, fy + 332, "BACK PAIR (3.8X)", sub_lbl, 1, center=True)

    ly = draw_panel(
        c, 416, r2_y, 1324, r2_h,
        "NEW LYRA // LYRA_COMPANION.PNG",
        "SILVER-GREY LONG HAIR (NO HAT) | GREY-VIOLET EYES | IVORY COLLAR + PEWTER | DARK SHAWL V-HEM | PLEATED SKIRT (10X)",
        (104, 128, 153),
    )
    draw_ortho(c, lyra, "front", 516, ly + 26, 10)
    c.text(516, ly + 356, "FRONT (0)", lbl, 1, center=True)
    draw_ortho(c, lyra, "right", 672, ly + 26, 10)
    c.text(672, ly + 356, "RIGHT (CHAR R)", lbl, 1, center=True)
    draw_ortho(c, lyra, "back", 828, ly + 26, 10)
    c.text(828, ly + 356, "BACK (180)", lbl, 1, center=True)
    draw_ortho(c, lyra, "left", 984, ly + 26, 10)
    c.text(984, ly + 356, "LEFT (CHAR L)", lbl, 1, center=True)

    draw_3d(c, lyra, 1170, ly + 188, 220, 356, yaw_deg=-30.0, pitch_deg=14.0, scale=9.2)
    c.text(1170, ly + 356, "3/4 FRONT", lbl, 1, center=True)
    draw_3d(c, lyra, 1390, ly + 188, 220, 356, yaw_deg=150.0, pitch_deg=14.0, scale=9.2)
    c.text(1390, ly + 356, "3/4 BACK", lbl, 1, center=True)

    c.fill_rect(1506, ly + 18, 1, r2_h - 80, (212, 206, 196))
    draw_ortho(c, lyra, "front", 1566, ly + 26, 5.5, overlays=False)
    c.text(1566, ly + 212, "BASE FRONT", sub_lbl, 1, center=True)
    draw_ortho(c, lyra, "back", 1672, ly + 26, 5.5, overlays=False)
    c.text(1672, ly + 212, "BASE BACK", sub_lbl, 1, center=True)
    draw_ortho(c, lyra, "left", 1620, ly + 232, 3.6, hide_parts={"left_arm", "left_sleeve"}, shadow=False)
    c.text(1620, ly + 356, "L-SIDE (NO ARM)", sub_lbl, 1, center=True)

    # --- ROW 3: DISTANT READABILITY SWATCHES + 64x64 FLAT UV SHEETS (3X) ---
    r3_y, r3_h = 954, 272
    dy = draw_panel(
        c, 20, r3_y, 1020, r3_h,
        "DISTANT READABILITY // 1:1 & 2X BIOME SWATCHES",
        "EACH SWATCH: ARIA (FRONT/BACK) + LYRA (FRONT/BACK) AT 2X (TOP) AND 1:1 NATIVE PIXEL (BOTTOM)",
        (114, 155, 71),
    )
    swatches = [
        ("NEUTRAL", (226, 220, 210), (226, 220, 210)),
        ("DAYLIGHT", (164, 198, 232), (114, 155, 71)),
        ("GRASS #729B47", (114, 155, 71), (114, 155, 71)),
        ("OAK #A2824E", (162, 130, 78), (162, 130, 78)),
        ("STONE #7D7D7D", (125, 125, 125), (125, 125, 125)),
        ("DEEPSLATE", (75, 75, 82), (75, 75, 82)),
    ]
    sw_w, sw_h, gap = 152, 178, 13
    for idx, (sname, top_rgb, bot_rgb) in enumerate(swatches):
        sx = 38 + idx * (sw_w + gap)
        sy = dy + 16
        c.fill_rect(sx, sy, sw_w, sw_h, top_rgb)
        if bot_rgb != top_rgb:
            c.fill_rect(sx, sy + 62, sw_w, 48, bot_rgb)
            c.fill_rect(sx, sy + 140, sw_w, sw_h - 140, bot_rgb)
        c.rect_border(sx, sy, sw_w, sw_h, (95, 90, 84))
        # 2x row (14*2=28 wide, 32*2=64 tall)
        xs2 = [sx + 22, sx + 56, sx + 96, sx + 130]
        draw_ortho(c, aria, "front", xs2[0], sy + 18, 2, expand_overlays=False, shadow=False)
        draw_ortho(c, aria, "back", xs2[1], sy + 18, 2, expand_overlays=False, shadow=False)
        draw_ortho(c, lyra, "front", xs2[2], sy + 18, 2, expand_overlays=False, shadow=False)
        draw_ortho(c, lyra, "back", xs2[3], sy + 18, 2, expand_overlays=False, shadow=False)
        # 1:1 row (14x32)
        xs1 = [sx + 34, sx + 58, sx + 94, sx + 118]
        draw_ortho(c, aria, "front", xs1[0], sy + 122, 1, expand_overlays=False, shadow=False)
        draw_ortho(c, aria, "back", xs1[1], sy + 122, 1, expand_overlays=False, shadow=False)
        draw_ortho(c, lyra, "front", xs1[2], sy + 122, 1, expand_overlays=False, shadow=False)
        draw_ortho(c, lyra, "back", xs1[3], sy + 122, 1, expand_overlays=False, shadow=False)
        c.text(sx + sw_w // 2, sy + sw_h + 10, sname, lbl, 1, center=True)

    uy = draw_panel(
        c, 1056, r3_y, 684, r3_h,
        "64X64 FLAT UV SHEETS (3X)",
        "CHECKERBOARD = ALPHA 0 (UNUSED REGIONS & SLIM-ARM TRAILING COLS)",
        (140, 137, 130),
    )
    for idx, (uname, buf) in enumerate([("OLD ARIA", old_aria), ("NEW ARIA", aria), ("NEW LYRA", lyra)]):
        ux = 1080 + idx * 222
        draw_uv_sheet(c, buf, ux, uy + 12, 3)
        c.text(ux + 96, uy + 210, uname, lbl, 1, center=True)

    # Footer disclaimer
    c.text(
        24, H - 20,
        "OFFLINE CPU SOFTWARE RENDER (NEAREST-NEIGHBOR CUTOUT, STDLIB PYTHON) - NOT A LIVE MINECRAFT / NEOFORGE 1.21.1 SCREENSHOT",
        (165, 160, 152), scale=1,
    )

    write_png_rgba(out_path, W, H, c.buf)


def load_old_aria(ref: str) -> bytearray:
    rel = "mod/src/main/resources/assets/aria/textures/entity/aria_companion.png"
    for candidate in (ref, "HEAD"):
        res = subprocess.run(
            ["git", "show", f"{candidate}:{rel}"],
            cwd=REPO_ROOT,
            capture_output=True,
            check=False,
        )
        if res.returncode == 0 and res.stdout:
            w, h, buf = read_png_rgba(res.stdout)
            if (w, h) != (64, 64):
                raise ValueError(f"Expected 64x64 old aria from {candidate}, got {w}x{h}")
            return buf
    raise RuntimeError(f"Could not read original {rel} from git ref {ref!r} or HEAD")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--before-ref", default=DEFAULT_BEFORE_REF, help="Git ref for the before-comparison Aria skin")
    args = ap.parse_args()

    old_aria = load_old_aria(args.before_ref)
    aria = build_aria()
    lyra = build_lyra()

    a_stats = validate_skin("aria", aria)
    l_stats = validate_skin("lyra", lyra)

    write_png_rgba(ARIA_OUT, 64, 64, aria)
    write_png_rgba(LYRA_OUT, 64, 64, lyra)
    render_preview(old_aria, aria, lyra, PREVIEW_OUT)

    print("aria:", {k: (round(v, 2) if isinstance(v, float) else v) for k, v in a_stats.items()})
    print("lyra:", {k: (round(v, 2) if isinstance(v, float) else v) for k, v in l_stats.items()})
    print("wrote:", ARIA_OUT.relative_to(REPO_ROOT), LYRA_OUT.relative_to(REPO_ROOT), PREVIEW_OUT.relative_to(REPO_ROOT))
    return 0


if __name__ == "__main__":
    sys.exit(main())
