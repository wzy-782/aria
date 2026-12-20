"""Original authored 512x512 pixel-art texture painter for Ember v2.

Matches the crisp, chunky, Hytale-like tonal-cluster pixel-art aesthetic of
narrative/art/Aria-Trio.png B (de-lit slightly for Minecraft 1.21.1 lighting,
no uniform random noise, no baked directional studio shadows, binary alpha {0, 255}).
"""
from __future__ import annotations

import numpy as np
from ember_geometry import EXPRESSION_NAMES, EYE_SPRITE_PX, FACE_BASE_PX, MOUTH_SPRITE_PX


def _hex(h: str) -> tuple[int, int, int]:
    h = h.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16))


def _ramp(*hexes: str) -> list[tuple[int, int, int]]:
    return [_hex(h) for h in hexes]


# De-lit, harmonious material ramps (index 0 = deepest, last = brightest).
# Never uses pure #000000 or pure #FFFFFF.
RAMPS: dict[str, list[tuple[int, int, int]]] = {
    "skin":          _ramp("#CE855C", "#E49F75", "#F3B98E", "#FBCBA6", "#FDD6B6"),
    "skin_neck":     _ramp("#B26B46", "#C87E55", "#DC9469", "#EBA87D"),
    "skin_ear":      _ramp("#BA714B", "#D38960", "#E8A479", "#F5BE94"),
    "brow":          _ramp("#3E1B10", "#592818", "#6F3420"),
    "hair":          _ramp("#521E13", "#702919", "#91381F", "#AE4926", "#C75F32"),
    "hair_inner":    _ramp("#33120C", "#461910", "#5B2115", "#6E2919"),
    "hair_hi":       _ramp("#632416", "#86331D", "#A84524", "#C45B2F", "#D9723F"),
    "brass":         _ramp("#7D4919", "#B47126", "#DDA03F", "#F2C261", "#FAE096"),
    "gold_star":     _ramp("#9E631F", "#CF8F32", "#EEBE56", "#F9DB82", "#FDF0B8"),
    "brass_dark":    _ramp("#472910", "#633A16", "#804D1E", "#9C6127"),
    "lens":          _ramp("#224F54", "#367F83", "#56B4AE", "#8AD8CE", "#C8F2EA"),
    "goggle_strap":  _ramp("#1E191C", "#2C2529", "#3B3237", "#4D4248"),
    "scarf":         _ramp("#9E480A", "#C96710", "#E88A1A", "#F6AC32", "#FCC454"),
    "shirt":         _ramp("#625839", "#7E724A", "#9A8D5E", "#B3A472", "#C6B784"),
    "shirt_cuff":    _ramp("#706542", "#8D8055", "#A99B6A", "#C0B17E", "#D1C392"),
    "shirt_dark":    _ramp("#2E2A1C", "#3D3725", "#4D462F"),
    "overall":       _ramp("#292328", "#362F35", "#453C43", "#554A52", "#655860"),
    "overall_cuff":  _ramp("#2E282D", "#3D353B", "#4D434A", "#5F535B", "#6F6169"),
    "overall_patch": _ramp("#564648", "#685658", "#7A6668", "#8C7677"),
    "leather":       _ramp("#3A1F16", "#572F21", "#75402D", "#90533A", "#A8684B"),
    "leather_hi":    _ramp("#4A281C", "#6A3A28", "#884E36", "#A36246", "#BA7758"),
    "leather_dark":  _ramp("#24130E", "#341B14", "#47261B", "#5A3123"),
    "glove":         _ramp("#2F1D19", "#462B25", "#5D3931", "#74493E", "#8A5A4D"),
    "boot":          _ramp("#311E1A", "#492C26", "#623C33", "#7B4E41", "#936152"),
    "boot_sole":     _ramp("#231917", "#322422", "#42302D", "#543E3A"),
    "book_cover":    _ramp("#341D13", "#4F2C1D", "#6B3D28", "#854F35"),
    "book_pages":    _ramp("#C7B79B", "#DDD0B6", "#EDE3CE", "#F5EEDF"),
    "tab_amber":     _ramp("#B86A16", "#E39526", "#F5BA4C"),
    "tab_teal":      _ramp("#275E5E", "#3E8C89", "#65B8B2"),
    "tab_rust":      _ramp("#7A2B1A", "#A84128", "#C95E3D"),
    "canvas":        _ramp("#5E563F", "#7A7053", "#948867", "#ABA07D"),
}


def _hash2(x: int, y: int, seed: int) -> float:
    n = (x * 374761393 + y * 668265263 + seed * 1442695041) & 0xFFFFFFFF
    n = ((n ^ (n >> 13)) * 1274126177) & 0xFFFFFFFF
    n = n ^ (n >> 16)
    return (n & 0xFFFF) / 65535.0


def _pick(ramp: list[tuple[int, int, int]], t: float) -> tuple[int, int, int]:
    idx = int(round(max(0.0, min(1.0, t)) * (len(ramp) - 1)))
    return ramp[idx]


def _fill_rgba(buf: np.ndarray, x0: int, y0: int, x1: int, y1: int, rgb: tuple[int, int, int], a: int = 255) -> None:
    h, w = buf.shape[:2]
    xa, xb = max(0, x0), min(w, x1)
    ya, yb = max(0, y0), min(h, y1)
    if xa < xb and ya < yb:
        buf[ya:yb, xa:xb] = (rgb[0], rgb[1], rgb[2], a)


def _paint_blocky_clusters(
    w: int, h: int, ramp: list[tuple[int, int, int]], seed: int,
    cw: int, ch: int, base_t: float, amp: float,
    edge_hi: float = 0.0, edge_lo: float = 0.0,
    v_grad: float = 0.0, stagger: bool = False,
) -> np.ndarray:
    """Paints intentional chunky Hytale-like pixel clusters (zero 1px static noise)."""
    out = np.empty((h, w, 4), dtype=np.uint8)
    out[:, :, 3] = 255
    for y in range(h):
        cy = y // ch
        vf = (y + 0.5) / max(1, h)
        for x in range(w):
            sx = x + (cw // 2 if (stagger and (cy & 1)) else 0)
            cx = sx // cw
            # Smooth two-cell coherent cluster value so blocks feel hand-placed
            r = _hash2(cx, cy, seed)
            r_big = _hash2(cx // 2, cy // 2, seed + 97)
            t = base_t + ((r - 0.5) * 0.72 + (r_big - 0.5) * 0.45) * amp
            t += (0.5 - vf) * v_grad
            if h >= 4 and y == 0 and edge_hi:
                t += edge_hi
            elif h >= 4 and y == h - 1 and edge_lo:
                t -= edge_lo
            if w >= 5 and (x == 0 or x == w - 1) and edge_lo > 0:
                t -= edge_lo * 0.45
            out[y, x, :3] = _pick(ramp, t)
    return out


def _paint_hair(w: int, h: int, mat: str, fn: str, tag: str, bias: float, seed: int) -> np.ndarray:
    """Bold elongated faceted copper-red hair ribbons with dark roots and warm upper/tip bevels."""
    ramp = RAMPS[mat]
    out = np.empty((h, w, 4), dtype=np.uint8)
    out[:, :, 3] = 255
    # Non-directional face separation (keeps 3D hair crisp in flat MC lighting without baking a side shadow)
    face_off = 0.14 if fn == "up" else (-0.18 if fn == "down" else 0.0)
    base_t = 0.52 + bias * 1.35 + face_off
    if tag == "hair_root":
        v_top, v_bot = -0.22, 0.06
    elif tag == "hair_tip":
        v_top, v_bot = 0.02, 0.14
    else:
        v_top, v_bot = -0.06, 0.08
    sw = 2 if w >= 4 else 1
    sh = 4 if h >= 8 else max(2, h // 2)
    for y in range(h):
        vf = (y + 0.5) / max(1, h)
        cy = y // sh
        for x in range(w):
            cx = x // sw
            strand = (_hash2(cx, 0, seed) - 0.5) * 0.28
            facet = (_hash2(cx, cy, seed + 31) - 0.5) * 0.22
            t = base_t + strand + facet + (v_top * (1.0 - vf) + v_bot * vf)
            # Subtle crisp faceted sheen band on mid-upper of outer locks
            if mat != "hair_inner" and fn in ("north", "south", "east", "west") and h >= 5:
                if (tag == "hair_mid" and 0.22 <= vf <= 0.42) or (tag == "hair_root" and 0.58 <= vf <= 0.78):
                    t += 0.12
            if w >= 4 and (x == 0 or x == w - 1) and fn != "up":
                t -= 0.08
            out[y, x, :3] = _pick(ramp, t)
    return out


def _paint_goggle_lens(w: int, h: int) -> np.ndarray:
    """Iconic 4x3 stepped diagonal faceted cyan-teal glass lens matching ember_head.png."""
    r = RAMPS["lens"]  # 0=deep, 1=teal, 2=aqua, 3=mint, 4=bright
    grid = [
        [0, 1, 2, 1],
        [1, 2, 3, 2],
        [1, 3, 2, 1],
    ]
    out = np.empty((h, w, 4), dtype=np.uint8)
    out[:, :, 3] = 255
    for y in range(h):
        gy = min(2, (y * 3) // h)
        for x in range(w):
            gx = min(3, (x * 4) // w)
            ci = grid[gy][gx]
            # Crisp diagonal bright mint-white glint block
            if (gx == 2 and gy == 1 and y >= h // 3 and x < (3 * w) // 4 - 1) or (gx == 1 and gy == 2 and y < h - 2):
                ci = 3
            if (x in (w // 2 + 1, w // 2 + 2) and y in (h // 3 + 1, h // 3 + 2)):
                ci = 4
            if y == 0 or x == 0 or x == w - 1:
                ci = max(0, ci - 1)
            out[y, x, :3] = r[ci]
    # Crisp dark recessed top-rim occlusion line
    _fill_rgba(out, 0, 0, w, 1, _hex("#18383C"))
    return out


def _paint_face_base(w: int, h: int) -> np.ndarray:
    """48x48 base face: warm luminous peach skin, soft occlusion, subtle nose dot, crisp freckles.

    head_core.north covers x=[+2.85..-2.85] (u=0..48), y=[28.9..23.0] (v=0..48).
    Eyes & mouth live on separate UV-switched cutout planes (face_eyes, face_mouth).
    """
    out = np.empty((h, w, 4), dtype=np.uint8)
    base = _hex("#FBC9A2")
    hi = _hex("#FDD4B3")
    mid = _hex("#F4BA8F")
    soft = _hex("#E9A679")
    shade = _hex("#D99063")
    # Soft, seamless warm-peach skin (no boxy rectangular blush patch, matching ember_head.png!)
    out[:, :] = (*hi, 255)
    _fill_rgba(out, 0, 0, 3, h, base)
    _fill_rgba(out, w - 3, 0, w, h, base)

    # Soft symmetric hairline/under-goggle occlusion (top of forehead, y=27.5..28.9 -> v=0..12)
    _fill_rgba(out, 0, 0, w, 8, shade)
    _fill_rgba(out, 0, 8, w, 11, soft)
    _fill_rgba(out, 0, 11, w, 13, mid)
    # Subtle soft shadow directly beneath the center bang & temple bangs
    _fill_rgba(out, 0, 13, 5, 19, soft)
    _fill_rgba(out, w - 5, 13, w, 19, soft)
    _fill_rgba(out, 21, 13, 27, 17, base)

    # Gentle outer temple/jaw & chin contour (symmetric, no baked directional shadow)
    _fill_rgba(out, 0, 0, 1, h, mid)
    _fill_rgba(out, w - 1, 0, w, h, mid)
    _fill_rgba(out, 0, h - 2, w, h, base)
    _fill_rgba(out, 0, h - 1, w, h, mid)

    # Very subtle eyelid-socket warmth (around y=25.9..26.2 -> v=22..24)
    _fill_rgba(out, 4, 22, 18, 25, base)
    _fill_rgba(out, w - 18, 22, w - 4, 25, base)

    # Whisper-soft rounded natural cheek warmth (barely 1 step warmer than skin, zero hard rectangle!)
    cheek_soft = _hex("#FBC8A1")
    _fill_rgba(out, 5, 37, 14, 41, cheek_soft)
    _fill_rgba(out, 6, 36, 13, 42, cheek_soft)
    _fill_rgba(out, w - 14, 37, w - 5, 41, cheek_soft)
    _fill_rgba(out, w - 13, 36, w - 6, 42, cheek_soft)

    # Delicate tiny nose-tip shadow dot (matches ember_head.png!)
    _fill_rgba(out, 23, 37, 25, 38, _hex("#E7A378"))
    _fill_rgba(out, 24, 37, 25, 38, _hex("#DC9468"))

    # Signature crisp warm-tan voxel freckles (y=23.6..24.3 -> v=37..43, ember_head.png!)
    f_dk = _hex("#D28052")
    f_md = _hex("#DF9062")
    f_lt = _hex("#EAA074")
    freckles = [
        # Right cheek (viewer's left)
        (4, 38, 2, 2, f_md),
        (8, 37, 2, 2, f_dk),
        (12, 38, 2, 2, f_md),
        (6, 41, 2, 1, f_lt),
        (10, 40, 2, 2, f_md),
        (14, 41, 1, 1, f_lt),
        (3, 41, 1, 1, f_lt),
        # Left cheek (viewer's right, gently asymmetric)
        (34, 38, 2, 2, f_md),
        (38, 37, 2, 2, f_dk),
        (42, 38, 2, 2, f_md),
        (36, 40, 2, 2, f_lt),
        (40, 41, 2, 1, f_md),
        (44, 40, 1, 1, f_lt),
        (33, 41, 1, 1, f_lt),
    ]
    for fx, fy, fw, fh, col in freckles:
        _fill_rgba(out, fx, fy, fx + fw, fy + fh, col)
    return out


def _draw_single_eye(
    buf: np.ndarray,
    x0: int,
    is_right_char: bool,
    top_y: int,
    bot_y: int,
    lash_h: int = 3,
    iris_w: int = 9,
    iris_shift_x: int = 0,
    iris_shift_y: int = 0,
    outer_droop: int = 0,
    inner_droop: int = 0,
    lower_lift: int = 0,
    glint: bool = False,
    closed: str | None = None,
    lid_skin_top: int = 0,
) -> None:
    """Draws one crisp 18px-wide Ember eye into a 56x18 transparent RGBA buffer.

    is_right_char=True is viewer's left (outer edge at x0, inner edge at x0+17).
    """
    ew = 18
    lash = _hex("#190D09")
    lash_soft = _hex("#361B12")
    sclera = _hex("#F8EFE6")
    sclera_sh = _hex("#E2CEC0")
    iris_top = _hex("#271009")
    iris_pupil = _hex("#1B0A06")
    iris_mid = _hex("#6B2611")
    iris_warm = _hex("#AD471C")
    iris_glow = _hex("#C95E28")
    iris_rim = _hex("#43170B")
    lid_skin = _hex("#F1B286")
    lid_crease = _hex("#D88E62")

    def px(lx: int, y: int, col: tuple[int, int, int]) -> None:
        gx = x0 + (lx if is_right_char else (ew - 1 - lx))
        if 0 <= gx < buf.shape[1] and 0 <= y < buf.shape[0]:
            buf[y, gx] = (*col, 255)

    if closed is not None:
        # Subtle warm upper-lid crease + crisp closed lash arc
        for lx in range(1, ew - 1):
            t = (lx - 8.5) / 8.0
            if closed == "gentle":
                cy = 10 + int(round(1.6 * (1.0 - t * t)))
                px(lx, cy - 3, lid_crease) if 3 <= lx <= ew - 4 else None
                px(lx, cy, lash)
                px(lx, cy + 1, lash)
                if lx <= 2:
                    px(lx, cy - 1, lash)
            elif closed == "happy_arc":
                cy = 10 - int(round(2.4 * (1.0 - t * t)))
                px(lx, cy, lash)
                px(lx, cy + 1, lash)
                px(lx, cy + 2, lash_soft)
        return

    # Optional subtle eyelid crease above upper lash
    for lx in range(3, ew - 3):
        cy = top_y - 2 + (1 if lx < 5 else 0)
        if cy >= 0 and lid_skin_top > 0:
            px(lx, cy, lid_crease)

    # Optional visible skin-toned upper eyelid when squinting / half-blinking
    if lid_skin_top > 0:
        for lx in range(2, ew - 1):
            for y in range(max(0, top_y - lid_skin_top), top_y):
                px(lx, y, lid_skin)

    # Compute per-column top & bottom of eye opening (lx=0 is outer, lx=17 is inner)
    for lx in range(0, ew):
        frac = lx / (ew - 1.0)  # 0=outer, 1=inner
        yt = top_y + int(round(outer_droop * (1.0 - frac) + inner_droop * frac))
        # Subtle curved lift at bottom center for warm smiles
        yb = bot_y - int(round(lower_lift * (1.0 - (2.0 * frac - 1.0) ** 2)))
        # Tiny outer wing at lx=0
        if lx == 0:
            for y in range(yt, min(yt + lash_h, yb)):
                px(lx, y, lash)
            continue
        # Outer vertical lash wrap (lx=1..2, tapers cleanly with no stray white notch below!)
        if lx in (1, 2):
            wrap_end = min(yb - 1, yt + lash_h + (5 if lx == 1 else 6))
            for y in range(yt, wrap_end):
                px(lx, y, lash)
            if lx == 2:
                for y in range(wrap_end, yb):
                    px(lx, y, sclera_sh if y == wrap_end else sclera)
            continue
        if lx == ew - 1:
            # Soft crisp inner lash corner
            for y in range(yt + 1, min(yt + lash_h, yb)):
                px(lx, y, lash_soft)
            continue

        # Upper lash
        lh = lash_h if lx < ew - 2 else max(2, lash_h - 1)
        for y in range(yt, min(yt + lh, yb)):
            px(lx, y, lash)

        # Eye interior: sclera + upper shadow
        open_top = yt + lh
        for y in range(open_top, yb):
            px(lx, y, sclera_sh if (y - open_top) < 2 else sclera)

    # Iris (centered slightly toward outer-mid so both sclera sides stay crisp & grounded)
    # In local coords (0=outer, 17=inner): default [5, 5+iris_w) -> 2px outer sclera, 4px inner sclera
    ix0 = 5 + (iris_shift_x if is_right_char else -iris_shift_x)
    ix1 = ix0 + iris_w
    for lx in range(max(3, ix0), min(ew - 1, ix1)):
        frac = lx / (ew - 1.0)
        yt = top_y + int(round(outer_droop * (1.0 - frac) + inner_droop * frac))
        yb = bot_y - int(round(lower_lift * (1.0 - (2.0 * frac - 1.0) ** 2)))
        lh = lash_h if lx < ew - 2 else max(2, lash_h - 1)
        open_top = yt + lh
        open_h = max(1, yb - open_top)
        for y in range(open_top, yb):
            vf = (y - open_top - iris_shift_y) / max(1.0, float(open_h))
            if vf < 0.0:
                continue
            is_edge = (lx == ix0 or lx == ix1 - 1)
            is_center = (ix0 + 2 <= lx <= ix1 - 3)
            if vf < 0.34:
                col = iris_pupil if is_center else iris_top
            elif vf < 0.60:
                col = iris_top if is_edge else (iris_pupil if (is_center and vf < 0.48) else iris_mid)
            else:
                col = iris_rim if is_edge else (iris_glow if (is_center and vf > 0.72) else iris_warm)
            px(lx, y, col)

    # Subtle 1x1 or 2x1 warm catchlight only on bright/surprised expressions (never oversized anime!)
    if glint:
        gx = ix0 + (iris_w - 3 if is_right_char else 2)
        gy = top_y + lash_h + 1
        if gy < bot_y - 2:
            px(gx, gy, _hex("#FAF1E6"))


def _paint_eyes_sprite(name: str) -> np.ndarray:
    w, h = EYE_SPRITE_PX
    buf = np.zeros((h, w, 4), dtype=np.uint8)
    rx0, lx0 = 2, 36  # 18px each, 16px nose-bridge gap
    if name == "eyes_closed":
        _draw_single_eye(buf, rx0, True, 3, 16, closed="gentle")
        _draw_single_eye(buf, lx0, False, 3, 16, closed="gentle")
    elif name == "blink_half":
        _draw_single_eye(buf, rx0, True, 9, 16, lash_h=3, lid_skin_top=5)
        _draw_single_eye(buf, lx0, False, 9, 16, lash_h=3, lid_skin_top=5)
    elif name == "neutral":
        _draw_single_eye(buf, rx0, True, 3, 16, lash_h=3)
        _draw_single_eye(buf, lx0, False, 3, 16, lash_h=3)
    elif name == "gentle_smile":
        _draw_single_eye(buf, rx0, True, 3, 16, lash_h=3, lower_lift=1)
        _draw_single_eye(buf, lx0, False, 3, 16, lash_h=3, lower_lift=1)
    elif name == "happy":
        _draw_single_eye(buf, rx0, True, 2, 16, lash_h=4, lower_lift=2, glint=True)
        _draw_single_eye(buf, lx0, False, 2, 16, lash_h=4, lower_lift=2, glint=True)
    elif name == "curious":
        _draw_single_eye(buf, rx0, True, 2, 16, lash_h=3, iris_shift_x=1, glint=True)
        _draw_single_eye(buf, lx0, False, 4, 16, lash_h=3, iris_shift_x=1, lid_skin_top=1)
    elif name == "concerned":
        _draw_single_eye(buf, rx0, True, 3, 16, lash_h=3, outer_droop=2, iris_w=7)
        _draw_single_eye(buf, lx0, False, 3, 16, lash_h=3, outer_droop=2, iris_w=7)
    elif name == "surprised":
        _draw_single_eye(buf, rx0, True, 1, 16, lash_h=3, iris_w=7, iris_shift_x=1, iris_shift_y=1, glint=True)
        _draw_single_eye(buf, lx0, False, 1, 16, lash_h=3, iris_w=7, iris_shift_x=-1, iris_shift_y=1, glint=True)
    elif name == "sad":
        _draw_single_eye(buf, rx0, True, 4, 16, lash_h=3, outer_droop=3, lid_skin_top=2, iris_shift_y=1)
        _draw_single_eye(buf, lx0, False, 4, 16, lash_h=3, outer_droop=3, lid_skin_top=2, iris_shift_y=1)
    elif name == "annoyed":
        _draw_single_eye(buf, rx0, True, 6, 16, lash_h=3, inner_droop=2, lid_skin_top=3)
        _draw_single_eye(buf, lx0, False, 5, 16, lash_h=3, inner_droop=2, lid_skin_top=2)
    elif name == "serious":
        _draw_single_eye(buf, rx0, True, 4, 16, lash_h=4, inner_droop=2, lid_skin_top=1, iris_w=7)
        _draw_single_eye(buf, lx0, False, 4, 16, lash_h=4, inner_droop=2, lid_skin_top=1, iris_w=7)
    else:
        raise ValueError(f"Unknown eye sprite: {name}")
    return buf


def _paint_mouth_sprite(name: str) -> np.ndarray:
    """Hand-pixelled 28x12 Ember mouth sprites (transparent cutout)."""
    w, h = MOUTH_SPRITE_PX
    buf = np.zeros((h, w, 4), dtype=np.uint8)
    pal = {
        "D": _hex("#23100B"),  # crisp dark outline
        "M": _hex("#522419"),  # warm dark-brown closed-lip line
        "S": _hex("#7B3C2B"),  # softer lip corner / shade
        "T": _hex("#F8F0E7"),  # clean warm-white teeth
        "G": _hex("#DFCEC0"),  # subtle tooth shadow line
        "R": _hex("#943E2E"),  # warm inner mouth
        "L": _hex("#E6A078"),  # subtle lower-lip warmth
    }
    patterns: dict[str, list[str]] = {
        "happy": [
            "............................",
            "............................",
            ".....DD..............DD.....",
            ".....DDDDDDDDDDDDDDDDDD.....",
            "......DTTTTTTTTTTTTTTD......",
            ".......DTTTTTTTTTTTTD.......",
            "........DGGGGGGGGGGD........",
            ".........DTTTTTTTTD.........",
            "..........DDDDDDDD..........",
            "............LLLL............",
            "............................",
            "............................",
        ],
        "gentle_smile": [
            "............................",
            "............................",
            "............................",
            "............................",
            ".......S............S.......",
            "........MM........MM........",
            "..........MMMMMMMM..........",
            "...........LLLLLL...........",
            "............................",
            "............................",
            "............................",
            "............................",
        ],
        "neutral": [
            "............................",
            "............................",
            "............................",
            "............................",
            "............................",
            "........S..........S........",
            ".........MMMMMMMMMM.........",
            "............LLLL............",
            "............................",
            "............................",
            "............................",
            "............................",
        ],
        "curious": [
            "............................",
            "............................",
            "............................",
            "............................",
            "..................S.........",
            "..........SS....MM..........",
            "............MMMM............",
            ".............LL.............",
            "............................",
            "............................",
            "............................",
            "............................",
        ],
        "concerned": [
            "............................",
            "............................",
            "............................",
            "............................",
            "............................",
            "..........MMMMMMMM..........",
            "........SM........MS........",
            "............................",
            "............................",
            "............................",
            "............................",
            "............................",
        ],
        "surprised": [
            "............................",
            "............................",
            "............................",
            "...........DDDDDD...........",
            "..........DTTTTTTD..........",
            "..........DRRRRRRD..........",
            "..........DRRRRRRD..........",
            "..........DRRRRRRD..........",
            "...........DDDDDD...........",
            "............................",
            "............................",
            "............................",
        ],
        "sad": [
            "............................",
            "............................",
            "............................",
            "............................",
            "............................",
            "...........MMMMMM...........",
            ".........MM......MM.........",
            "........S..........S........",
            "............................",
            "............................",
            "............................",
            "............................",
        ],
        "annoyed": [
            "............................",
            "............................",
            "............................",
            "............................",
            "............................",
            "........MMMMMMMMM...........",
            ".................MMM........",
            "....................S.......",
            "............................",
            "............................",
            "............................",
            "............................",
        ],
        "serious": [
            "............................",
            "............................",
            "............................",
            "............................",
            "............................",
            "........MMMMMMMMMMMM........",
            "...........LLLLLL...........",
            "............................",
            "............................",
            "............................",
            "............................",
            "............................",
        ],
        "eyes_closed": [
            "............................",
            "............................",
            "............................",
            "............................",
            "............................",
            "........S..........S........",
            ".........MMMMMMMMMM.........",
            "...........LLLLLL...........",
            "............................",
            "............................",
            "............................",
            "............................",
        ],
    }
    rows = patterns[name]
    for y, row in enumerate(rows):
        for x, ch in enumerate(row):
            if ch in pal:
                buf[y, x] = (*pal[ch], 255)
    return buf


def _add_stitch_border(buf: np.ndarray, col: tuple[int, int, int], step: int = 2, inset: int = 0) -> None:
    h, w = buf.shape[:2]
    if w < 4 or h < 4:
        return
    for x in range(inset, w - inset, step):
        buf[inset, x, :3] = col
        buf[h - 1 - inset, x, :3] = col
    for y in range(inset, h - inset, step):
        buf[y, inset, :3] = col
        buf[y, w - 1 - inset, :3] = col


def _paint_face_tile(c, fn: str, w: int, h: int) -> np.ndarray:
    mat = c.face_mats.get(fn, c.mat)
    tag = c.face_tags.get(fn, "")
    seed = c.seed * 131 + ("north", "south", "east", "west", "up", "down").index(fn) * 17
    bias = c.shade_bias

    if tag == "face_base":
        return _paint_face_base(w, h)
    if tag.startswith("eyes:"):
        return _paint_eyes_sprite(tag.split(":", 1)[1])
    if tag.startswith("mouth:"):
        return _paint_mouth_sprite(tag.split(":", 1)[1])
    if tag == "goggle_lens":
        return _paint_goggle_lens(w, h)

    if mat in ("hair", "hair_inner", "hair_hi"):
        return _paint_hair(w, h, mat, fn, tag, bias, seed)

    if mat == "skin":
        out = np.empty((h, w, 4), dtype=np.uint8)
        r = RAMPS["skin"]
        base = _pick(r, 0.72 + bias)
        out[:, :] = (*base, 255)
        if tag in ("head_side_r", "head_side_l"):
            # Soft cheek/temple gradient & dark hair behind ear (z > 0.5)
            _fill_rgba(out, 0, 0, w, max(1, h // 4), _hex("#4A1B12"))
            if tag == "head_side_r":
                _fill_rgba(out, 0, 0, int(w * 0.42), h, _hex("#4A1B12"))
            else:
                _fill_rgba(out, int(w * 0.58), 0, w, h, _hex("#4A1B12"))
            _fill_rgba(out, 0, h - 2, w, h, r[2])
        elif tag == "chin_under":
            out[:, :] = (*r[1], 255)
        elif tag == "fingers":
            # Subtle vertical finger-separation creases
            for x in range(2, w - 1, 2):
                _fill_rgba(out, x, max(1, h // 3), x + 1, h, r[1])
            _fill_rgba(out, 0, 0, w, 1, r[2])
        else:
            if h >= 6:
                _fill_rgba(out, 0, 0, w, 1, r[2])
                _fill_rgba(out, 0, h - 1, w, h, r[2])
            if w >= 5:
                _fill_rgba(out, 0, 0, 1, h, r[2])
                _fill_rgba(out, w - 1, 0, w, h, r[2])
        return out

    if mat == "skin_neck":
        r = RAMPS["skin_neck"]
        out = _paint_blocky_clusters(w, h, r, seed, 3, 2, 0.55, 0.12, v_grad=-0.45)
        _fill_rgba(out, 0, 0, w, max(1, h // 3), r[0])  # natural chin-under occlusion
        return out

    if mat == "skin_ear":
        r = RAMPS["skin_ear"]
        out = _paint_blocky_clusters(w, h, r, seed, 2, 2, 0.65 + bias, 0.15)
        if tag == "ear_outer" and w >= 3 and h >= 4:
            _fill_rgba(out, 1, 1, w - 1, h - 2, r[0])
        return out

    if mat == "brow":
        return _paint_blocky_clusters(w, h, RAMPS["brow"], seed, 2, 2, 0.55, 0.22, v_grad=0.25)

    if mat in ("brass", "gold_star", "brass_dark"):
        r = RAMPS[mat]
        fo = 0.16 if fn == "up" else (-0.18 if fn == "down" else 0.0)
        out = _paint_blocky_clusters(w, h, r, seed, 3, 2, 0.58 + bias * 1.4 + fo, 0.36, edge_hi=0.18, edge_lo=0.16)
        if tag == "brass_slider" and w >= 3 and h >= 3:
            _fill_rgba(out, 1, 1, w - 1, h - 1, _hex("#6E4016"))
            out[h // 2, w // 2, :3] = _hex("#F2C261")
        return out

    if mat == "lens":
        return _paint_blocky_clusters(w, h, RAMPS["lens"], seed, 2, 2, 0.35, 0.2)

    if mat == "goggle_strap":
        out = _paint_blocky_clusters(w, h, RAMPS["goggle_strap"], seed, 3, 2, 0.48 + bias, 0.28, edge_hi=0.15, edge_lo=0.15)
        return out

    if mat == "scarf":
        r = RAMPS["scarf"]
        fo = 0.12 if fn == "up" else (-0.16 if fn == "down" else 0.0)
        out = _paint_blocky_clusters(w, h, r, seed, 3, 2, 0.56 + bias * 1.3 + fo, 0.30, edge_hi=0.16, edge_lo=0.14, v_grad=0.18)
        if h >= 4:
            # Crisp woven fold line
            _fill_rgba(out, 0, h - 1, w, h, _pick(r, 0.28 + bias))
        return out

    if mat in ("shirt", "shirt_cuff", "shirt_dark"):
        r = RAMPS[mat]
        fo = 0.10 if fn == "up" else (-0.14 if fn == "down" else 0.0)
        out = _paint_blocky_clusters(
            w, h, r, seed, 3, 3, 0.56 + bias * 1.2 + fo, 0.38,
            edge_hi=0.14, edge_lo=0.14, stagger=True,
        )
        # Subtle restrained workshop smudge on right sleeve cuff (canon nod, kept tidy)
        if c.name == "arm_r_cuff_f" and fn == "north" and w >= 8 and h >= 4:
            _fill_rgba(out, 2, h - 2, 5, h - 1, _hex("#6B5D3C"))
        return out

    if mat in ("overall", "overall_cuff"):
        r = RAMPS[mat]
        fo = 0.10 if fn == "up" else (-0.12 if fn == "down" else 0.0)
        out = _paint_blocky_clusters(
            w, h, r, seed, 3, 3, 0.48 + bias * 1.3 + fo, 0.48,
            edge_hi=0.12, edge_lo=0.14, stagger=False,
        )
        if tag == "overall_bib":
            # Subtle clean tailored top/side seam (no loud dotted checkerboard border)
            _fill_rgba(out, 0, 0, 1, h, r[1])
            _fill_rgba(out, w - 1, 0, w, h, r[1])
        elif tag in ("bib_pocket", "pocket_stitched"):
            _add_stitch_border(out, _hex("#52474E"), step=2, inset=0)
            if w >= 6 and h >= 5:
                _fill_rgba(out, 0, 0, w, 2, _hex("#231D22"))  # crisp clean shadow under flap
        elif tag == "pocket_flap":
            _fill_rgba(out, 0, 0, w, 1, r[-1])
            _fill_rgba(out, 0, h - 1, w, h, r[0])
        elif c.name.startswith(("thigh_", "shin_")) and fn in ("north", "south") and w >= 6:
            # Subtle vertical outer/inner denim seam
            _fill_rgba(out, 0, 0, 1, h, r[0])
            _fill_rgba(out, w - 1, 0, w, h, r[0])
        return out

    if mat == "overall_patch":
        r = RAMPS["overall_patch"]
        out = _paint_blocky_clusters(w, h, r, seed, 3, 3, 0.56 + bias, 0.38, edge_hi=0.14, edge_lo=0.12)
        if tag == "patch":
            _add_stitch_border(out, _hex("#826E70"), step=3, inset=0)
        return out

    if mat in ("leather", "leather_hi", "leather_dark"):
        r = RAMPS[mat]
        fo = 0.12 if fn == "up" else (-0.15 if fn == "down" else 0.0)
        out = _paint_blocky_clusters(
            w, h, r, seed, 3, 3, 0.54 + bias * 1.3 + fo, 0.38,
            edge_hi=0.16, edge_lo=0.16,
        )
        if tag == "belt_front" and h >= 3:
            _fill_rgba(out, 0, 0, w, 1, r[-1])
            _fill_rgba(out, 0, h - 1, w, h, r[0])
            # Crisp punch holes along belt midline
            for x in range(2, w - 2, 3):
                out[h // 2, x, :3] = _hex("#23120D")
        elif tag in ("pouch_flap", "pouch_front"):
            if tag == "pouch_flap":
                _fill_rgba(out, 0, 0, w, 1, r[-1])
                _fill_rgba(out, 0, h - 1, w, h, r[1])
                for x in range(1, w - 1, 3):
                    out[max(0, h - 2), x, :3] = _hex("#8C543C")
            else:
                _fill_rgba(out, 0, 0, w, 2, r[0])  # soft occlusion under flap
                _fill_rgba(out, 0, h - 1, w, h, r[0])
        return out

    if mat in ("glove", "boot", "boot_sole"):
        r = RAMPS[mat]
        fo = 0.14 if fn == "up" else (-0.14 if fn == "down" else 0.0)
        out = _paint_blocky_clusters(
            w, h, r, seed, 3, 2, 0.54 + bias * 1.3 + fo, 0.36,
            edge_hi=0.16, edge_lo=0.14,
        )
        if mat == "boot_sole" and fn in ("north", "south", "east", "west") and h >= 3:
            _fill_rgba(out, 0, 0, w, 1, r[-1])  # crisp welt highlight line
            for x in range(0, w, 3):
                out[h - 1, x, :3] = r[0]  # subtle lug tread notch
        return out

    if mat == "book_pages":
        out = _paint_blocky_clusters(w, h, RAMPS["book_pages"], seed, 2, 2, 0.72, 0.2)
        if tag == "book_page" and w >= 6 and h >= 8:
            # Tiny neat handwritten schematic lines & diagram box
            ink = _hex("#5B4A3A")
            for y in range(2, h - 2, 2):
                _fill_rgba(out, 1, y, w - 2, y + 1, ink)
            _fill_rgba(out, 2, 2, w - 3, min(h - 3, 5), _hex("#8C6D4E"))
        return out

    r = RAMPS.get(mat, RAMPS["leather"])
    return _paint_blocky_clusters(w, h, r, seed, 2, 2, 0.55 + bias, 0.28, edge_hi=0.12, edge_lo=0.12)


def _blit_with_bleed(atlas: np.ndarray, rect: tuple[int, int, int, int], tile: np.ndarray, bleed: bool) -> None:
    u0, v0, u1, v1 = rect
    atlas[v0:v1, u0:u1] = tile
    if not bleed:
        return
    th, tw = atlas.shape[:2]
    if v0 > 0:
        atlas[v0 - 1, u0:u1] = tile[0, :]
    if v1 < th:
        atlas[v1, u0:u1] = tile[-1, :]
    if u0 > 0:
        atlas[v0:v1, u0 - 1] = tile[:, 0]
    if u1 < tw:
        atlas[v0:v1, u1] = tile[:, -1]
    if v0 > 0 and u0 > 0:
        atlas[v0 - 1, u0 - 1] = tile[0, 0]
    if v0 > 0 and u1 < tw:
        atlas[v0 - 1, u1] = tile[0, -1]
    if v1 < th and u0 > 0:
        atlas[v1, u0 - 1] = tile[-1, 0]
    if v1 < th and u1 < tw:
        atlas[v1, u1] = tile[-1, -1]


def paint_ember_atlas(mb) -> np.ndarray:
    atlas = np.zeros((mb.tex_size, mb.tex_size, 4), dtype=np.uint8)
    for c in mb.cubes:
        for fn, rect in c.uvs.items():
            u0, v0, u1, v1 = rect
            tile = _paint_face_tile(c, fn, u1 - u0, v1 - v0)
            _blit_with_bleed(atlas, rect, tile, bleed=not c.cutout)

    for key, reg in mb.extra_regions.items():
        if key.startswith("eyes:"):
            tile = _paint_eyes_sprite(key.split(":", 1)[1])
        elif key.startswith("mouth:"):
            tile = _paint_mouth_sprite(key.split(":", 1)[1])
        else:
            continue
        _blit_with_bleed(atlas, reg.rect, tile, bleed=False)

    return atlas
