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
    "skin":          _ramp("#BF6440", "#DF885E", "#F7AE7F", "#FFC596", "#FFD3AD"),
    "skin_neck":     _ramp("#B26B46", "#C87E55", "#DC9469", "#EBA87D"),
    "skin_ear":      _ramp("#BA714B", "#D38960", "#E8A479", "#F5BE94"),
    "brow":          _ramp("#37150E", "#522116", "#69281A"),
    "hair":          _ramp("#481819", "#67221B", "#892C1D", "#A83B22", "#C6542E", "#E9713D", "#FA9353"),
    "hair_inner":    _ramp("#301113", "#471617", "#611E17", "#822A1B", "#A83F20"),
    "hair_hi":       _ramp("#54181A", "#722218", "#932E1D", "#B44628", "#CE552C", "#EB763F", "#FEA05D"),
    "brass":         _ramp("#743710", "#B3641D", "#E39B32", "#FFCA60", "#FFEA9D"),
    "gold_star":     _ramp("#9E631F", "#CF8F32", "#EEBE56", "#F9DB82", "#FDF0B8"),
    "brass_dark":    _ramp("#472910", "#633A16", "#804D1E", "#9C6127"),
    "lens":          _ramp("#153C40", "#23726F", "#47B5AC", "#8FE3CB", "#BAEEDD"),
    "goggle_strap":  _ramp("#1E191C", "#2C2529", "#3B3237", "#4D4248"),
    "scarf":         _ramp("#9E480A", "#C96710", "#E88A1A", "#F6AC32", "#FCC454"),
    "shirt":         _ramp("#544D2F", "#766F45", "#9A905F", "#B7AC77", "#CDC48D"),
    "shirt_cuff":    _ramp("#706542", "#8D8055", "#A99B6A", "#C0B17E", "#D1C392"),
    "shirt_dark":    _ramp("#2E2A1C", "#3D3725", "#4D462F"),
    "overall":       _ramp("#211D26", "#312931", "#463C47", "#60515B", "#766470"),
    "overall_cuff":  _ramp("#2E282D", "#3D353B", "#4D434A", "#5F535B", "#6F6169"),
    "overall_patch": _ramp("#564648", "#685658", "#7A6668", "#8C7677"),
    "leather":       _ramp("#321915", "#50231B", "#7B3921", "#A35430", "#CB8050"),
    "leather_hi":    _ramp("#4A281C", "#6A3A28", "#884E36", "#A36246", "#BA7758"),
    "leather_dark":  _ramp("#24130E", "#341B14", "#47261B", "#5A3123"),
    "glove":         _ramp("#2F1D19", "#462B25", "#5D3931", "#74493E", "#8A5A4D"),
    "boot":          _ramp("#28161A", "#422123", "#60312A", "#82442F", "#B36543"),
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
    # Across a cut lock: deep root, a broad highlight across the bend, then
    # a darker return. Keep value changes aligned with the length of the lock.
    face_off = {"up": 0.13, "down": -0.19, "east": 0.02, "west": 0.02}.get(fn, 0.0)
    base = 0.51 + bias + face_off
    for y in range(h):
        v = (y + 0.5) / h
        for x in range(w):
            u = (x + 0.5) / w
            strand = (_hash2(x // 2, 0, seed) - 0.5) * 0.14
            t = base + strand + (_hash2(x // 3, y // 4, seed + 31) - 0.5) * 0.09
            if tag == "hair_root":
                t -= (1.0 - v) * 0.22
            if tag == "hair_tip":
                t -= v * 0.11
            if w >= 4 and x in (0, w - 1):
                t -= 0.07
            if tag and mat != "hair_inner" and fn not in ("up", "down") and h >= 4:
                crest = 0.73 if tag == "hair_root" else 0.26
                if abs(v - crest + 0.18 * (u - 0.5)) < 0.15:
                    t += 0.17 if 0.20 < u < 0.80 else 0.07
            out[y, x, :3] = _pick(ramp, t)
    return out


def _paint_goggle_lens(w: int, h: int) -> np.ndarray:
    """Iconic 4x3 stepped diagonal faceted cyan-teal glass lens matching ember_head.png."""
    r = RAMPS["lens"]  # 0=deep, 1=teal, 2=aqua, 3=mint, 4=bright
    grid = [
        [0, 1, 1, 2],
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
            if (x in (w // 2 + 1, w // 2 + 2) and y in (h // 3 + 1, h // 3 + 2)):
                ci = 4
            if y == 0 or x == 0 or x == w - 1:
                ci = max(0, ci - 1)
            out[y, x, :3] = r[ci]
    # Crisp dark recessed top-rim occlusion line
    _fill_rgba(out, 0, 0, w, 1, _hex("#18383C"))
    return out


def _paint_face_base(w: int, h: int) -> np.ndarray:
    """48x48 base face: warm luminous peach skin, soft occlusion, crisp freckles.

    head_core.north covers x=[+2.85..-2.85] (u=0..48), y=[28.9..23.0] (v=0..48).
    Eyes & mouth live on separate UV-switched cutout planes (face_eyes, face_mouth).
    """
    out = np.empty((h, w, 4), dtype=np.uint8)
    base = _hex("#FFC294")
    hi = _hex("#FFD0A3")
    mid = _hex("#F4AE7E")
    soft = _hex("#E99766")
    shade = _hex("#CF7045")
    # Soft, seamless warm-peach skin (no boxy rectangular blush patch, matching ember_head.png!)
    out[:, :] = (*hi, 255)
    _fill_rgba(out, 0, 0, 3, h, base)
    _fill_rgba(out, w - 3, 0, w, h, base)

    # Short stepped shadow under the goggles and off-centre fringe.
    _fill_rgba(out, 0, 0, w, 8, shade)
    _fill_rgba(out, 0, 8, w, 10, soft)
    _fill_rgba(out, 0, 10, w, 12, mid)
    _fill_rgba(out, 0, 12, w, 14, base)
    _fill_rgba(out, 0, 12, 5, 19, soft)
    _fill_rgba(out, w - 5, 12, w, 19, soft)
    _fill_rgba(out, 21, 14, 31, 17, base)

    # Gentle outer temple/jaw & chin contour (symmetric, no baked directional shadow)
    _fill_rgba(out, 0, 0, 1, h, mid)
    _fill_rgba(out, w - 1, 0, w, h, mid)
    _fill_rgba(out, 0, h - 2, w, h, base)
    _fill_rgba(out, 0, h - 1, w, h, mid)

    # Temple warmth and softly stepped cheeks. Leave the bridge clear.
    for half in (out, out[:, ::-1]):
        _fill_rgba(half, 1, 14, 6, 24, mid)
        _fill_rgba(half, 6, 17, 18, 23, base)
        _fill_rgba(half, 1, 24, 3, 35, mid)
        _fill_rgba(half, 1, 35, 13, 42, base)
        _fill_rgba(half, 2, 36, 16, 40, _hex("#FFBC90"))
        _fill_rgba(half, 3, 37, 12, 41, _hex("#FFB488"))
        _fill_rgba(half, 1, 42, 6, 46, base)
        _fill_rgba(half, 1, 45, 3, 47, mid)

    f_dk, f_md, f_lt = _ramp("#D26F3F", "#DE7E4E", "#EC9162")
    freckles = [
        (5, 37, 2, 2, f_md), (8, 36, 2, 2, f_dk), (12, 37, 2, 2, f_md),
        (7, 40, 1, 1, f_lt), (10, 39, 2, 2, f_md), (9, 41, 1, 1, f_lt),
        (34, 37, 2, 2, f_md), (37, 36, 2, 2, f_md), (41, 37, 2, 2, f_dk),
        (38, 39, 2, 2, f_md), (40, 41, 1, 1, f_lt), (43, 39, 1, 1, f_lt),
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
    iris_w: int = 8,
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
    sclera = _hex("#FFFAF2")
    sclera_sh = _hex("#E9D5CA")
    iris_top = _hex("#381711")
    iris_pupil = _hex("#1B0A06")
    iris_mid = _hex("#82351B")
    iris_warm = _hex("#AF4820")
    iris_glow = _hex("#D16A2E")
    iris_rim = _hex("#632414")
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
        # Short, tapered outer corner. The rest of the sclera remains visible
        # beneath it even when the cheek lifts for a smile.
        if lx < 2:
            for y in range(yt, min(yt + lash_h + (2 if lx == 0 else 3), yb)):
                px(lx, y, lash)
            continue

        # Upper lash
        for y in range(yt, min(yt + lash_h, yb)):
            px(lx, y, lash_soft if lx == ew - 1 else lash)

        # Eye interior: sclera + upper shadow
        open_top = yt + lash_h
        for y in range(open_top, yb):
            px(lx, y, sclera_sh if (y - open_top) < 2 else sclera)

    # Three columns of sclera outside the iris and five inside, before gaze shifts.
    ix0 = 5 + (iris_shift_x if is_right_char else -iris_shift_x)
    ix1 = ix0 + iris_w
    for lx in range(max(3, ix0), min(ew - 1, ix1)):
        frac = lx / (ew - 1.0)
        yt = top_y + int(round(outer_droop * (1.0 - frac) + inner_droop * frac))
        yb = bot_y - int(round(lower_lift * (1.0 - (2.0 * frac - 1.0) ** 2)))
        open_top = yt + lash_h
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

    # A single warm reflection, not an enlarged white pupil highlight.
    if glint:
        gx = ix0 + (iris_w - 3 if is_right_char else 2)
        gy = top_y + lash_h + 1
        if gy < bot_y - 2:
            px(gx, gy, _hex("#F5BC84"))


def _paint_eyes_sprite(name: str) -> np.ndarray:
    w, h = EYE_SPRITE_PX
    buf = np.zeros((h, w, 4), dtype=np.uint8)
    rx0, lx0 = 3, 35  # 18px each, 14px bridge gap
    if name == "eyes_closed":
        _draw_single_eye(buf, rx0, True, 3, 16, closed="gentle")
        _draw_single_eye(buf, lx0, False, 3, 16, closed="gentle")
    elif name == "blink_half":
        _draw_single_eye(buf, rx0, True, 9, 16, lash_h=3, lid_skin_top=5)
        _draw_single_eye(buf, lx0, False, 9, 16, lash_h=3, lid_skin_top=5)
    elif name == "neutral":
        _draw_single_eye(buf, rx0, True, 2, 16)
        _draw_single_eye(buf, lx0, False, 2, 16, inner_droop=1)
    elif name == "gentle_smile":
        _draw_single_eye(buf, rx0, True, 2, 16, glint=True)
        _draw_single_eye(buf, lx0, False, 1, 16, inner_droop=1, glint=True)
    elif name == "happy":
        _draw_single_eye(buf, rx0, True, 2, 17, lower_lift=1, glint=True)
        _draw_single_eye(buf, lx0, False, 1, 17, lower_lift=1, inner_droop=1, glint=True)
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
        "M": _hex("#4A1813"),  # warm dark-brown closed-lip line
        "S": _hex("#813426"),  # softer lip corner / shade
        "T": _hex("#F8F0E7"),  # clean warm-white teeth
        "G": _hex("#DFCEC0"),  # subtle tooth shadow line
        "R": _hex("#943E2E"),  # warm inner mouth
        "L": _hex("#E68F67"),  # subtle lower-lip warmth
    }
    patterns: dict[str, list[str]] = {
        "happy": [
            "............................",
            "............................",
            "............................",
            ".....SDD.............S......",
            "......DDDDDDDDDDDDDDDD......",
            ".......DTTTTTTTTTTTDD.......",
            "........DGGGGGGGGGGD........",
            ".........MTTTTTTTTM.........",
            "..........SMMMMMMS..........",
            "............LLLL............",
            "............................",
            "............................",
        ],
        "gentle_smile": [
            "............................",
            "............................",
            "............................",
            "....................MS......",
            "......S...........SMM.......",
            ".......MMMSSSSSSSMMM........",
            ".........MMMMMMMMM..........",
            "...........LLLLL............",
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
            "...................S........",
            "........SSSSSSSSSMM.........",
            ".........MMMMMMMM...........",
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
    assert len(rows) == h and all(len(row) == w for row in rows)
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
                _fill_rgba(out, x, max(1, h // 3), x + 1, h, r[2])
            _fill_rgba(out, 0, 0, w, 1, r[2])
        else:
            if h >= 6:
                if not c.name.endswith("_fore"):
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
        if fn == "north" and mat == "gold_star":
            # Alternating facets continue from the central diamond into its rays.
            if c.name in ("star_core", "star_crest"):
                out[:h // 2, :w // 2, :3] = r[4]
                out[:h // 2, w // 2:, :3] = r[1]
                out[h // 2:, :w // 2, :3] = r[0]
                out[h // 2:, w // 2:, :3] = r[3]
            elif c.name == "star_v_mid":
                out[:, :w // 2, :3], out[:, w // 2:, :3] = r[3], r[1]
            elif c.name == "star_h_mid":
                out[:h // 2, :, :3], out[h // 2:, :, :3] = r[4], r[0]
        if fn == "north" and mat == "brass":
            if w >= 3:
                out[0, :max(1, w // 3), :3] = r[-1]
            elif h >= 3:
                out[1:3, 0, :3] = r[-1]
        if tag == "brass_slider" and w >= 3 and h >= 3:
            _fill_rgba(out, 1, 1, w - 1, h - 1, r[2])
            out[h // 2, w // 2, :3] = r[0]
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
            _add_stitch_border(out, _hex("#76616A"), step=2, inset=0)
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
        if c.name.endswith(("_toe_cap", "_toe_top")) and fn in ("north", "up"):
            _fill_rgba(out, 1, 0, w // 2, 1, r[-1])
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
