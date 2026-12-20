"""Minimal deterministic PNG reader/writer and sheet compositor (Python stdlib + numpy)."""
from __future__ import annotations

import struct
import zlib
from pathlib import Path
import numpy as np


def write_png(path: str | Path, rgba: np.ndarray) -> None:
    arr = np.asarray(rgba, dtype=np.uint8)
    if arr.ndim != 3 or arr.shape[2] not in (3, 4):
        raise ValueError(f"Expected HxWx3 or HxWx4 uint8 array, got {arr.shape}")
    if arr.shape[2] == 3:
        alpha = np.full((arr.shape[0], arr.shape[1], 1), 255, dtype=np.uint8)
        arr = np.concatenate([arr, alpha], axis=2)
    h, w, _ = arr.shape
    raw = np.empty((h, w * 4 + 1), dtype=np.uint8)
    raw[:, 0] = 0
    raw[:, 1:] = arr.reshape(h, w * 4)
    compressed = zlib.compress(raw.tobytes(), level=9)

    def chunk(tag: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)
    out = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", compressed) + chunk(b"IEND", b"")
    p = Path(path)
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_bytes(out)


def read_png(path: str | Path) -> np.ndarray:
    data = Path(path).read_bytes()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError(f"Not a PNG file: {path}")
    pos = 8
    w = h = bit_depth = color_type = interlace = 0
    idat = bytearray()
    while pos < len(data):
        length = struct.unpack(">I", data[pos:pos + 4])[0]
        tag = data[pos + 4:pos + 8]
        payload = data[pos + 8:pos + 8 + length]
        pos += 12 + length
        if tag == b"IHDR":
            w, h, bit_depth, color_type, _, _, interlace = struct.unpack(">IIBBBBB", payload)
        elif tag == b"IDAT":
            idat.extend(payload)
        elif tag == b"IEND":
            break
    if bit_depth != 8 or color_type not in (2, 6) or interlace != 0:
        raise ValueError(f"Unsupported PNG format ({bit_depth}-bit, type={color_type}, interlace={interlace}): {path}")
    bpp = 4 if color_type == 6 else 3
    stride = w * bpp
    raw = zlib.decompress(bytes(idat))
    out = np.zeros((h, stride), dtype=np.uint8)
    for y in range(h):
        ftype = raw[y * (stride + 1)]
        row = np.frombuffer(raw, dtype=np.uint8, count=stride, offset=y * (stride + 1) + 1).copy()
        prev = out[y - 1] if y > 0 else np.zeros(stride, dtype=np.uint8)
        if ftype == 0:
            out[y] = row
        elif ftype == 1:
            for x in range(bpp, stride):
                row[x] = (int(row[x]) + int(row[x - bpp])) & 0xFF
            out[y] = row
        elif ftype == 2:
            out[y] = (row.astype(np.uint16) + prev.astype(np.uint16)).astype(np.uint8)
        elif ftype == 3:
            for x in range(stride):
                a = int(row[x - bpp]) if x >= bpp else 0
                b = int(prev[x])
                row[x] = (int(row[x]) + ((a + b) >> 1)) & 0xFF
            out[y] = row
        elif ftype == 4:
            for x in range(stride):
                a = int(row[x - bpp]) if x >= bpp else 0
                b = int(prev[x])
                c = int(prev[x - bpp]) if x >= bpp else 0
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                row[x] = (int(row[x]) + pr) & 0xFF
            out[y] = row
        else:
            raise ValueError(f"Unknown PNG filter {ftype}")
    img = out.reshape(h, w, bpp)
    if bpp == 3:
        alpha = np.full((h, w, 1), 255, dtype=np.uint8)
        img = np.concatenate([img, alpha], axis=2)
    return img


def resize_nearest(img: np.ndarray, new_w: int, new_h: int) -> np.ndarray:
    h, w = img.shape[:2]
    ys = (np.arange(new_h) * h) // new_h
    xs = (np.arange(new_w) * w) // new_w
    return img[ys][:, xs].copy()


def resize_bilinear(img: np.ndarray, new_w: int, new_h: int) -> np.ndarray:
    h, w = img.shape[:2]
    fy = (np.arange(new_h, dtype=np.float32) + 0.5) * (h / new_h) - 0.5
    fx = (np.arange(new_w, dtype=np.float32) + 0.5) * (w / new_w) - 0.5
    y0 = np.clip(np.floor(fy).astype(np.int32), 0, h - 1)
    x0 = np.clip(np.floor(fx).astype(np.int32), 0, w - 1)
    y1 = np.clip(y0 + 1, 0, h - 1)
    x1 = np.clip(x0 + 1, 0, w - 1)
    wy = np.clip(fy - y0, 0.0, 1.0)[:, None, None]
    wx = np.clip(fx - x0, 0.0, 1.0)[None, :, None]
    f = img.astype(np.float32)
    top = f[y0][:, x0] * (1.0 - wx) + f[y0][:, x1] * wx
    bot = f[y1][:, x0] * (1.0 - wx) + f[y1][:, x1] * wx
    return np.clip(top * (1.0 - wy) + bot * wy + 0.5, 0, 255).astype(np.uint8)


# Compact 5x7 ASCII bitmap font for crisp sheet labels without external deps.
_FONT_5X7: dict[str, tuple[str, ...]] = {
    "A": ("01110", "10001", "10001", "11111", "10001", "10001", "10001"),
    "B": ("11110", "10001", "10001", "11110", "10001", "10001", "11110"),
    "C": ("01110", "10001", "10000", "10000", "10000", "10001", "01110"),
    "D": ("11100", "10010", "10001", "10001", "10001", "10010", "11100"),
    "E": ("11111", "10000", "10000", "11110", "10000", "10000", "11111"),
    "F": ("11111", "10000", "10000", "11110", "10000", "10000", "10000"),
    "G": ("01110", "10001", "10000", "10111", "10001", "10001", "01110"),
    "H": ("10001", "10001", "10001", "11111", "10001", "10001", "10001"),
    "I": ("01110", "00100", "00100", "00100", "00100", "00100", "01110"),
    "J": ("00111", "00010", "00010", "00010", "10010", "10010", "01100"),
    "K": ("10001", "10010", "10100", "11000", "10100", "10010", "10001"),
    "L": ("10000", "10000", "10000", "10000", "10000", "10000", "11111"),
    "M": ("10001", "11011", "10101", "10101", "10001", "10001", "10001"),
    "N": ("10001", "11001", "10101", "10011", "10001", "10001", "10001"),
    "O": ("01110", "10001", "10001", "10001", "10001", "10001", "01110"),
    "P": ("11110", "10001", "10001", "11110", "10000", "10000", "10000"),
    "Q": ("01110", "10001", "10001", "10001", "10101", "10010", "01101"),
    "R": ("11110", "10001", "10001", "11110", "10100", "10010", "10001"),
    "S": ("01111", "10000", "10000", "01110", "00001", "00001", "11110"),
    "T": ("11111", "00100", "00100", "00100", "00100", "00100", "00100"),
    "U": ("10001", "10001", "10001", "10001", "10001", "10001", "01110"),
    "V": ("10001", "10001", "10001", "10001", "10001", "01010", "00100"),
    "W": ("10001", "10001", "10001", "10101", "10101", "11011", "10001"),
    "X": ("10001", "10001", "01010", "00100", "01010", "10001", "10001"),
    "Y": ("10001", "10001", "01010", "00100", "00100", "00100", "00100"),
    "Z": ("11111", "00001", "00010", "00100", "01000", "10000", "11111"),
    "0": ("01110", "10001", "10011", "10101", "11001", "10001", "01110"),
    "1": ("00100", "01100", "00100", "00100", "00100", "00100", "01110"),
    "2": ("01110", "10001", "00001", "00110", "01000", "10000", "11111"),
    "3": ("11110", "00001", "00001", "01110", "00001", "00001", "11110"),
    "4": ("00010", "00110", "01010", "10010", "11111", "00010", "00010"),
    "5": ("11111", "10000", "11110", "00001", "00001", "10001", "01110"),
    "6": ("01110", "10000", "11110", "10001", "10001", "10001", "01110"),
    "7": ("11111", "00001", "00010", "00100", "01000", "01000", "01000"),
    "8": ("01110", "10001", "10001", "01110", "10001", "10001", "01110"),
    "9": ("01110", "10001", "10001", "01111", "00001", "00001", "01110"),
    "-": ("00000", "00000", "00000", "11111", "00000", "00000", "00000"),
    "_": ("00000", "00000", "00000", "00000", "00000", "00000", "11111"),
    "+": ("00000", "00100", "00100", "11111", "00100", "00100", "00000"),
    "=": ("00000", "00000", "11111", "00000", "11111", "00000", "00000"),
    "/": ("00001", "00010", "00010", "00100", "01000", "01000", "10000"),
    ".": ("00000", "00000", "00000", "00000", "00000", "01100", "01100"),
    ",": ("00000", "00000", "00000", "00000", "00100", "00100", "01000"),
    ":": ("00000", "01100", "01100", "00000", "01100", "01100", "00000"),
    ";": ("00000", "01100", "01100", "00000", "00100", "00100", "01000"),
    "(": ("00010", "00100", "01000", "01000", "01000", "00100", "00010"),
    ")": ("01000", "00100", "00010", "00010", "00010", "00100", "01000"),
    "[": ("01110", "01000", "01000", "01000", "01000", "01000", "01110"),
    "]": ("01110", "00010", "00010", "00010", "00010", "00010", "01110"),
    "|": ("00100", "00100", "00100", "00100", "00100", "00100", "00100"),
    "%": ("11001", "11010", "00100", "00100", "01011", "10011", "00000"),
    "&": ("01100", "10010", "10100", "01000", "10101", "10010", "01101"),
    "#": ("01010", "11111", "01010", "01010", "11111", "01010", "00000"),
    " ": ("00000", "00000", "00000", "00000", "00000", "00000", "00000"),
}


def draw_text(canvas: np.ndarray, x: int, y: int, text: str, color=(40, 32, 28, 255), scale: int = 2) -> None:
    h, w = canvas.shape[:2]
    col = np.array(color if len(color) == 4 else (*color, 255), dtype=np.uint8)
    cx = x
    for ch in text.upper():
        glyph = _FONT_5X7.get(ch, _FONT_5X7[" "])
        for gy, row in enumerate(glyph):
            for gx, bit in enumerate(row):
                if bit == "1":
                    y0, y1 = max(0, y + gy * scale), min(h, y + (gy + 1) * scale)
                    x0, x1 = max(0, cx + gx * scale), min(w, cx + (gx + 1) * scale)
                    if y0 < y1 and x0 < x1:
                        canvas[y0:y1, x0:x1] = col
        cx += 6 * scale


def text_width(text: str, scale: int = 2) -> int:
    return max(0, len(text) * 6 * scale - scale)


def make_grid_sheet(
    tiles: list[tuple[str, np.ndarray]],
    cols: int,
    title: str = "",
    subtitle: str = "",
    bg=(242, 236, 226, 255),
    fg=(38, 30, 26, 255),
    pad: int = 12,
    label_h: int = 26,
    label_scale: int = 2,
) -> np.ndarray:
    if not tiles:
        raise ValueError("tiles must not be empty")
    rows = (len(tiles) + cols - 1) // cols
    tw = max(img.shape[1] for _, img in tiles)
    th = max(img.shape[0] for _, img in tiles)
    header_h = (34 if title else 0) + (22 if subtitle else 0) + (8 if (title or subtitle) else 0)
    W = pad + cols * (tw + pad)
    H = header_h + pad + rows * (th + label_h + pad)
    sheet = np.empty((H, W, 4), dtype=np.uint8)
    sheet[:, :] = np.array(bg, dtype=np.uint8)
    cy = 12
    if title:
        draw_text(sheet, pad, cy, title, fg, scale=3 if text_width(title, 3) < W - 2 * pad else 2)
        cy += 30
    if subtitle:
        draw_text(sheet, pad, cy, subtitle, (95, 82, 72, 255), scale=2 if text_width(subtitle, 2) < W - 2 * pad else 1)
    for idx, (label, img) in enumerate(tiles):
        r, c = divmod(idx, cols)
        x0 = pad + c * (tw + pad)
        y0 = header_h + pad + r * (th + label_h + pad)
        ih, iw = img.shape[:2]
        ox = x0 + (tw - iw) // 2
        oy = y0 + (th - ih) // 2
        if img.shape[2] == 4:
            a = img[:, :, 3:4].astype(np.float32) / 255.0
            dst = sheet[oy:oy + ih, ox:ox + iw, :3].astype(np.float32)
            sheet[oy:oy + ih, ox:ox + iw, :3] = np.clip(img[:, :, :3] * a + dst * (1.0 - a) + 0.5, 0, 255).astype(np.uint8)
            sheet[oy:oy + ih, ox:ox + iw, 3] = 255
        else:
            sheet[oy:oy + ih, ox:ox + iw, :3] = img
        # Subtle 1px frame
        border = np.array((198, 188, 174, 255), dtype=np.uint8)
        sheet[oy:oy + 1, ox:ox + iw] = border
        sheet[oy + ih - 1:oy + ih, ox:ox + iw] = border
        sheet[oy:oy + ih, ox:ox + 1] = border
        sheet[oy:oy + ih, ox + iw - 1:ox + iw] = border
        sc = label_scale
        if text_width(label, sc) > tw and sc > 1:
            sc = 1
        lx = x0 + max(0, (tw - text_width(label, sc)) // 2)
        ly = y0 + th + (label_h - 7 * sc) // 2
        draw_text(sheet, lx, ly, label, fg, scale=sc)
    return sheet
