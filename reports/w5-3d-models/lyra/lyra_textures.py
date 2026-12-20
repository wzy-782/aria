"""Original authored 512x512 pixel-art texture painter for Lyra v2.

Matches the crisp, chunky, Hytale-like tonal-cluster pixel-art aesthetic of
narrative/art/Aria-Trio.png C (de-lit & lifted slightly for Minecraft 1.21.1 lighting,
no uniform random noise, no baked directional studio shadows, binary alpha {0, 255},
zero opaque #000000 or #FFFFFF texels).
"""
from __future__ import annotations

import numpy as np
from lyra_geometry import EYE_SPRITE_PX, MOUTH_SPRITE_PX


def _hex(h: str) -> tuple[int, int, int]:
    h = h.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16))


def _ramp(*hexes: str) -> list[tuple[int, int, int]]:
    return [_hex(h) for h in hexes]


# De-lit, harmonious material ramps (index 0 = deepest, last = brightest).
# Never uses pure #000000 or pure #FFFFFF.
RAMPS: dict[str, list[tuple[int, int, int]]] = {
    "skin":         _ramp("#D69872", "#E7B08A", "#F4C7A4", "#FCD8BC", "#FEE3CC"),
    "skin_neck":    _ramp("#B97B57", "#CE8E68", "#E0A37D", "#EEB793"),
    "skin_ear":     _ramp("#C4845F", "#DA9B75", "#ECB38E", "#F7CAA8"),
    "brow":         _ramp("#4B4054", "#5B4E65", "#6A5C75"),
    "hair":         _ramp("#604F6E", "#837096", "#A694BA", "#C5B6D8", "#DFD5EC"),
    "hair_inner":   _ramp("#423450", "#554466", "#6A577D", "#7F6B94"),
    "hair_hi":      _ramp("#746187", "#9683AB", "#B7A6CC", "#D2C5E3", "#E8E0F2"),
    "hat":          _ramp("#221530", "#332047", "#472D61", "#5D3C7C", "#734D96"),
    "hat_hi":       _ramp("#2D1C3F", "#402859", "#553674", "#6B478E", "#8159A6"),
    "hat_under":    _ramp("#150D1E", "#1D1229", "#271836", "#322045"),
    "hat_band":     _ramp("#341F26", "#422830", "#4F3039", "#5A3740", "#6A424C"),
    "cloak":        _ramp("#241836", "#34234C", "#453063", "#583E7A", "#6B4E91"),
    "cloak_dark":   _ramp("#191127", "#231836", "#2F2046", "#3C2A57"),
    "cloak_teal":   _ramp("#224648", "#2F5E60", "#3D7879", "#4E9290", "#5FA6A3"),
    "gold_trim":    _ramp("#B07834", "#DDA44E", "#F4CB78", "#FCE6A8"),
    "brass":        _ramp("#7D4919", "#B47126", "#DDA03F", "#F2C261", "#FAE096"),
    "gold_star":    _ramp("#9E631F", "#CF8F32", "#EEBE56", "#F9DB82", "#FDF0B8"),
    "tunic":        _ramp("#B8A790", "#D0C1AB", "#E4D8C5", "#F1E8D9", "#F7F1E7"),
    "tunic_cuff":   _ramp("#C4B49E", "#DAD0BC", "#EAE0CF", "#F4ECE0", "#F9F4EC"),
    "tunic_dark":   _ramp("#5F5143", "#746453", "#8A7966"),
    "vest":         _ramp("#2D1E32", "#402B46", "#543A5B", "#684A70", "#795882"),
    "vest_dark":    _ramp("#211625", "#2E1F33", "#3D2943"),
    "leather":      _ramp("#361D16", "#4D2A1F", "#643728", "#784330", "#8A4E36"),
    "leather_hi":   _ramp("#46261C", "#5E3426", "#764230", "#8A4E36", "#9E5E43"),
    "leather_dark": _ramp("#24130E", "#331B14", "#43241B", "#542E22"),
    "book_cover":   _ramp("#3D2218", "#522E20", "#683B28", "#7E4730", "#91543A"),
    "book_pages":   _ramp("#C7B596", "#D9C9AD", "#E8DCC4", "#F2E8D2"),
    "trouser":      _ramp("#291920", "#3B242D", "#4E303B", "#623E4B"),
    "boot_cuff":    _ramp("#4B2E34", "#5D3940", "#6F444B", "#82525A", "#926068"),
    "boot":         _ramp("#301D1B", "#442926", "#583532", "#6E443F", "#84554E"),
    "boot_sole":    _ramp("#231819", "#2F2021", "#3B292A", "#463132"),
    "tab_teal":     _ramp("#225658", "#358080", "#54A8A6"),
    "tab_gold":     _ramp("#B07834", "#DDA44E", "#F4CB78"),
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


def _set_px(buf: np.ndarray, x: int, y: int, rgb: tuple[int, int, int]) -> None:
    h, w = buf.shape[:2]
    if 0 <= x < w and 0 <= y < h:
        buf[y, x] = (rgb[0], rgb[1], rgb[2], 255)


def _draw_line(buf: np.ndarray, x0: int, y0: int, x1: int, y1: int, rgb: tuple[int, int, int]) -> None:
    """Crisp 1px Bresenham line for constellation embroidery."""
    dx = abs(x1 - x0)
    dy = -abs(y1 - y0)
    sx = 1 if x0 < x1 else -1
    sy = 1 if y0 < y1 else -1
    err = dx + dy
    x, y = x0, y0
    while True:
        _set_px(buf, x, y, rgb)
        if x == x1 and y == y1:
            break
        e2 = 2 * err
        if e2 >= dy:
            err += dy
            x += sx
        if e2 <= dx:
            err += dx
            y += sy


def _draw_star_node(buf: np.ndarray, cx: int, cy: int, big: bool = False) -> None:
    g = RAMPS["gold_trim"]
    if big:
        _fill_rgba(buf, cx - 1, cy - 1, cx + 1, cy + 1, g[2])
        _set_px(buf, cx - 1, cy - 1, g[3])
        _set_px(buf, cx, cy, g[1])
    else:
        _fill_rgba(buf, cx, cy, cx + 2, cy + 2, g[2])
        _set_px(buf, cx, cy, g[3])
        _set_px(buf, cx + 1, cy + 1, g[1])


def _draw_sparkle(buf: np.ndarray, cx: int, cy: int, rx: int = 2, ry: int = 3) -> None:
    g = RAMPS["gold_trim"]
    for dy in range(-ry, ry + 1):
        _set_px(buf, cx, cy + dy, g[2] if abs(dy) <= 1 else g[1])
    for dx in range(-rx, rx + 1):
        _set_px(buf, cx + dx, cy, g[2] if abs(dx) <= 1 else g[1])
    _set_px(buf, cx, cy, g[3])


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
    """Soft, faceted silver-lavender wavy hair ribbons with cool-lavender depth and gentle sheen."""
    ramp = RAMPS[mat]
    out = np.empty((h, w, 4), dtype=np.uint8)
    out[:, :, 3] = 255
    face_off = 0.14 if fn == "up" else (-0.16 if fn == "down" else 0.0)
    base_t = 0.56 + bias * 1.25 + face_off
    if tag == "hair_root":
        v_top, v_bot = -0.20, 0.06
    elif tag == "hair_tip":
        v_top, v_bot = 0.02, 0.12
    else:
        v_top, v_bot = -0.05, 0.08
    sw = 2 if w >= 4 else 1
    sh = 4 if h >= 8 else max(2, h // 2)
    for y in range(h):
        vf = (y + 0.5) / max(1, h)
        cy = y // sh
        for x in range(w):
            cx = x // sw
            strand = (_hash2(cx, 0, seed) - 0.5) * 0.26
            facet = (_hash2(cx, cy, seed + 31) - 0.5) * 0.20
            t = base_t + strand + facet + (v_top * (1.0 - vf) + v_bot * vf)
            if mat != "hair_inner" and fn in ("north", "south", "east", "west") and h >= 5:
                if (tag == "hair_mid" and 0.24 <= vf <= 0.44) or (tag == "hair_root" and 0.56 <= vf <= 0.76):
                    t += 0.12
            if w >= 4 and (x == 0 or x == w - 1) and fn != "up":
                t -= 0.07
            out[y, x, :3] = _pick(ramp, t)
    return out


def _paint_face_base(w: int, h: int) -> np.ndarray:
    """48x48 base face: clean fair warm-peach skin, NO freckles, whisper-soft rounded cheek warmth.

    head_core.north covers x=[+2.78..-2.78] (u=0..48), y=[29.60..23.80] (v=0..48).
    """
    out = np.empty((h, w, 4), dtype=np.uint8)
    hi = _hex("#FEE2CA")
    base = _hex("#FBD5B6")
    mid = _hex("#F2C39F")
    soft = _hex("#E6AE89")
    shade = _hex("#D59772")

    out[:, :] = (*hi, 255)
    _fill_rgba(out, 0, 0, 3, h, base)
    _fill_rgba(out, w - 3, 0, w, h, base)

    # Soft symmetric hairline / under-hat occlusion (y=28.3..29.6 -> v=0..11)
    _fill_rgba(out, 0, 0, w, 7, shade)
    _fill_rgba(out, 0, 7, w, 10, soft)
    _fill_rgba(out, 0, 10, w, 12, mid)
    # Soft shadow beneath temple bangs & center bang (plus tucked upper-temple hair corners for HAT OFF)
    _fill_rgba(out, 0, 12, 5, 18, soft)
    _fill_rgba(out, w - 5, 12, w, 18, soft)
    temple_hair = _hex("#9482A9")
    _fill_rgba(out, 0, 0, 4, 14, temple_hair)
    _fill_rgba(out, w - 4, 0, w, 14, temple_hair)
    _fill_rgba(out, 20, 12, 28, 17, base)
    _fill_rgba(out, 21, 17, 27, 24, base)

    # Gentle outer temple/jaw & chin contour (below tucked temple hair)
    _fill_rgba(out, 0, 14, 1, h, mid)
    _fill_rgba(out, w - 1, 14, w, h, mid)
    _fill_rgba(out, 0, h - 2, w, h, base)
    _fill_rgba(out, 0, h - 1, w, h, mid)

    # Subtle eyelid-socket warmth (around y=26.7..27.0 -> v=21..24)
    _fill_rgba(out, 4, 21, 18, 24, base)
    _fill_rgba(out, w - 18, 21, w - 4, 24, base)

    # Whisper-soft, feathered rounded cheek warmth (barely 1 step warmer, NO boxy/oval patch!)
    cheek_outer = _hex("#FDDCC1")
    cheek_inner = _hex("#FCD4B5")
    for cx0 in (5, w - 13):
        _fill_rgba(out, cx0, 37, cx0 + 8, 41, cheek_outer)
        _fill_rgba(out, cx0 + 1, 36, cx0 + 7, 42, cheek_outer)
        _fill_rgba(out, cx0 + 2, 38, cx0 + 6, 40, cheek_inner)

    # Very delicate tiny nose-tip hint (even softer than Ember, matching lyra_head.png)
    _fill_rgba(out, 23, 36, 25, 37, _hex("#F0BC98"))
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
    """Draws one crisp 18px-wide Lyra eye (relaxed upper lid, bright clear cyan-teal iris)."""
    ew = 18
    lash = _hex("#171115")
    lash_soft = _hex("#332733")
    sclera = _hex("#F5EFEA")
    sclera_sh = _hex("#DDD4D2")
    iris_pupil = _hex("#10242C")
    iris_top = _hex("#142E38")
    iris_mid = _hex("#1E6D7A")
    iris_bright = _hex("#2FA9B4")
    iris_glow = _hex("#6CDCE2")
    iris_rim = _hex("#1A4F5A")
    lid_skin = _hex("#F2C29E")
    lid_crease = _hex("#DBA07B")

    def px(lx: int, y: int, col: tuple[int, int, int]) -> None:
        gx = x0 + (lx if is_right_char else (ew - 1 - lx))
        if 0 <= gx < buf.shape[1] and 0 <= y < buf.shape[0]:
            buf[y, gx] = (*col, 255)

    if closed is not None:
        for lx in range(1, ew - 1):
            t = (lx - 8.5) / 8.0
            if closed == "gentle":
                cy = 10 + int(round(1.8 * (1.0 - t * t)))
                if 3 <= lx <= ew - 4:
                    px(lx, cy - 3, lid_crease)
                px(lx, cy, lash)
                px(lx, cy + 1, lash)
                if lx <= 2:
                    px(lx, cy, lash)
                    px(0, cy + 1, lash_soft)
            elif closed == "happy_arc":
                cy = 10 - int(round(2.2 * (1.0 - t * t)))
                px(lx, cy, lash)
                px(lx, cy + 1, lash)
        return

    # Subtle eyelid crease for relaxed/half-lidded expressions
    for lx in range(3, ew - 3):
        cy = top_y - 2 + (1 if lx < 5 else 0)
        if cy >= 0 and lid_skin_top > 0:
            px(lx, cy, lid_crease)

    if lid_skin_top > 0:
        for lx in range(2, ew - 1):
            for y in range(max(0, top_y - lid_skin_top), top_y):
                px(lx, y, lid_skin)

    # Eye opening (lx=0 outer, lx=17 inner); subtle calm slightly-soft outer corner
    for lx in range(0, ew):
        frac = lx / (ew - 1.0)
        yt = top_y + int(round(outer_droop * (1.0 - frac) + inner_droop * frac))
        yb = bot_y - int(round(lower_lift * (1.0 - (2.0 * frac - 1.0) ** 2)))
        if lx == 0:
            # Soft calm outer lash flick (1px lower than Ember's sharp wing)
            for y in range(yt + 1, min(yt + lash_h + 1, yb)):
                px(lx, y, lash)
            continue
        if lx in (1, 2):
            wrap_end = min(yb - 1, yt + lash_h + (5 if lx == 1 else 6))
            for y in range(yt + (1 if lx == 1 else 0), wrap_end):
                px(lx, y, lash)
            if lx == 2:
                for y in range(wrap_end, yb):
                    px(lx, y, sclera_sh if y == wrap_end else sclera)
            continue
        if lx == ew - 1:
            for y in range(yt + 1, min(yt + lash_h, yb)):
                px(lx, y, lash_soft)
            continue

        lh = lash_h if lx < ew - 2 else max(2, lash_h - 1)
        for y in range(yt, min(yt + lh, yb)):
            px(lx, y, lash)

        open_top = yt + lh
        for y in range(open_top, yb):
            px(lx, y, sclera_sh if (y - open_top) < 2 else sclera)

    # Bright clear cyan-teal iris (slightly more toward inner-center like lyra_head.png, not cross-eyed)
    ix0 = 6 + (iris_shift_x if is_right_char else -iris_shift_x)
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
            if vf < 0.24:
                col = iris_pupil if is_center else iris_top
            elif vf < 0.46:
                col = iris_top if is_edge else (iris_pupil if (is_center and vf < 0.34) else iris_mid)
            else:
                col = iris_rim if is_edge else (iris_glow if (is_center and vf > 0.60) else iris_bright)
            px(lx, y, col)

    if glint:
        gx = ix0 + (iris_w - 3 if is_right_char else 2)
        gy = top_y + lash_h + 1
        if gy < bot_y - 2:
            px(gx, gy, _hex("#F4FAFB"))


def _paint_eyes_sprite(name: str) -> np.ndarray:
    w, h = EYE_SPRITE_PX
    buf = np.zeros((h, w, 4), dtype=np.uint8)
    rx0, lx0 = 2, 36
    if name == "eyes_closed":
        _draw_single_eye(buf, rx0, True, 4, 16, closed="gentle")
        _draw_single_eye(buf, lx0, False, 4, 16, closed="gentle")
    elif name == "blink_half":
        _draw_single_eye(buf, rx0, True, 9, 16, lash_h=3, lid_skin_top=5)
        _draw_single_eye(buf, lx0, False, 9, 16, lash_h=3, lid_skin_top=5)
    elif name == "neutral":
        # Serene, slightly more relaxed upper lid than Ember
        _draw_single_eye(buf, rx0, True, 4, 16, lash_h=3, outer_droop=1, lid_skin_top=1)
        _draw_single_eye(buf, lx0, False, 4, 16, lash_h=3, outer_droop=1, lid_skin_top=1)
    elif name == "gentle_smile":
        # Matches lyra_head.png: bright clear cyan-teal, calm relaxed soft outer corner
        _draw_single_eye(buf, rx0, True, 3, 16, lash_h=3, outer_droop=1, lower_lift=1)
        _draw_single_eye(buf, lx0, False, 3, 16, lash_h=3, outer_droop=1, lower_lift=1)
    elif name == "happy":
        _draw_single_eye(buf, rx0, True, 3, 16, lash_h=4, lower_lift=2, glint=True)
        _draw_single_eye(buf, lx0, False, 3, 16, lash_h=4, lower_lift=2, glint=True)
    elif name == "curious":
        # Playfully asymmetric! Right eye slightly wider, left gently relaxed, subtle sideward gaze
        _draw_single_eye(buf, rx0, True, 2, 16, lash_h=3, iris_shift_x=1, glint=True)
        _draw_single_eye(buf, lx0, False, 5, 16, lash_h=3, outer_droop=1, iris_shift_x=1, lid_skin_top=2)
    elif name == "concerned":
        _draw_single_eye(buf, rx0, True, 4, 16, lash_h=3, outer_droop=2, iris_w=7, iris_shift_x=1)
        _draw_single_eye(buf, lx0, False, 4, 16, lash_h=3, outer_droop=2, iris_w=7, iris_shift_x=-1)
    elif name == "surprised":
        _draw_single_eye(buf, rx0, True, 1, 16, lash_h=3, iris_w=7, iris_shift_x=1, iris_shift_y=1, glint=True)
        _draw_single_eye(buf, lx0, False, 1, 16, lash_h=3, iris_w=7, iris_shift_x=-1, iris_shift_y=1, glint=True)
    elif name == "sad":
        _draw_single_eye(buf, rx0, True, 5, 16, lash_h=3, outer_droop=3, lid_skin_top=2, iris_shift_y=1)
        _draw_single_eye(buf, lx0, False, 5, 16, lash_h=3, outer_droop=3, lid_skin_top=2, iris_shift_y=1)
    elif name == "annoyed":
        # Mildly unimpressed / half-lidded (distinct from Ember's sharp glare)
        _draw_single_eye(buf, rx0, True, 6, 16, lash_h=3, inner_droop=1, lid_skin_top=3)
        _draw_single_eye(buf, lx0, False, 5, 16, lash_h=3, inner_droop=1, lid_skin_top=2)
    elif name == "serious":
        # Calm, steady, unreadable (level slightly-narrowed gaze, not angry)
        _draw_single_eye(buf, rx0, True, 5, 16, lash_h=3, inner_droop=1, lid_skin_top=2, iris_w=8)
        _draw_single_eye(buf, lx0, False, 5, 16, lash_h=3, inner_droop=1, lid_skin_top=2, iris_w=8)
    else:
        raise ValueError(f"Unknown eye sprite: {name}")
    return buf


def _paint_mouth_sprite(name: str) -> np.ndarray:
    """Hand-pixelled 28x12 Lyra mouth sprites (understated, gentle, playfully subtle)."""
    w, h = MOUTH_SPRITE_PX
    buf = np.zeros((h, w, 4), dtype=np.uint8)
    pal = {
        "D": _hex("#2B1615"),  # crisp dark plum-brown outline
        "M": _hex("#5B2E28"),  # warm muted-brown closed-lip line (matches lyra_head.png!)
        "S": _hex("#854B40"),  # soft lip corner
        "T": _hex("#F7EFE8"),  # delicate upper-tooth tint
        "R": _hex("#A8504B"),  # soft rosy inner mouth
        "P": _hex("#C76B64"),  # gentle tongue highlight
        "L": _hex("#EBAFA0"),  # whisper-soft lower-lip tint
    }
    patterns: dict[str, list[str]] = {
        "gentle_smile": [
            "............................",
            "............................",
            "............................",
            "............................",
            ".........M........M.........",
            ".........MM......MM.........",
            "..........MMMMMMMM..........",
            "............LLLL............",
            "............................",
            "............................",
            "............................",
            "............................",
        ],
        "happy": [
            "............................",
            "............................",
            "............................",
            ".......S............S.......",
            "........DDDDDDDDDDDD........",
            "........DTTTTTTTTTTD........",
            ".........DRRRRRRRRD.........",
            "..........DRPPPPRD..........",
            "...........DDDDDD...........",
            "............LLLL............",
            "............................",
            "............................",
        ],
        "neutral": [
            "............................",
            "............................",
            "............................",
            "............................",
            "............................",
            ".........S........S.........",
            "..........MMMMMMMM..........",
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
            "..................M.........",
            "...........S....MM..........",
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
            "...........MMMMMM...........",
            ".........SM......MS.........",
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
            "............DDDD............",
            "...........DRRRRD...........",
            "...........DRRRRD...........",
            "...........DRPPRD...........",
            "............DDDD............",
            "............................",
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
            "..........M......M..........",
            ".........S........S.........",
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
            ".........MMMMMMM............",
            "................MMM.........",
            "...................S........",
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
            ".........MMMMMMMMMM.........",
            "............LLLL............",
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
            ".........MM......MM.........",
            "...........MMMMMM...........",
            "............LLLL............",
            "............................",
            "............................",
            "............................",
        ],
    }
    for y, row in enumerate(patterns[name]):
        for x, ch in enumerate(row):
            if ch in pal:
                buf[y, x] = (*pal[ch], 255)
    return buf


def _paint_gold_hem(buf: np.ndarray, ppu_y: float, ppu_x: float, seed: int) -> None:
    """Paints Lyra's stepped gold geometric crenellated hem border (matching lyra_legs.png!)."""
    h, w = buf.shape[:2]
    g = RAMPS["gold_trim"]
    margin = max(2, int(round(0.75 * ppu_y)))
    band_h = max(2, int(round(0.55 * ppu_y)))
    y_bot = h - margin
    y_top = max(0, y_bot - band_h)
    # Horizontal gold band with subtle chunky tonal modulation
    bw = max(2, int(round(0.55 * ppu_x)))
    for x in range(w):
        ci = 2 if (_hash2(x // bw, 1, seed) > 0.35) else 1
        _fill_rgba(buf, x, y_top, x + 1, y_bot, g[ci])
        if band_h >= 3:
            _set_px(buf, x, y_top, g[min(3, ci + 1)])
            _set_px(buf, x, y_bot - 1, g[0])

    # Stepped pixel-crown crenellation above the band: 2 side teeth + 1 taller floating center tooth
    unit_x = max(2, int(round(0.55 * ppu_x)))
    unit_y = max(2, int(round(0.58 * ppu_y)))
    crown_w = unit_x * 3
    if w < crown_w:
        unit_x = max(1, w // 3)
        crown_w = unit_x * 3
    # One bold centered/slightly-offset crown on each cloak panel (matches lyra_legs.png, zero clipped teeth!)
    if w >= crown_w * 2 + unit_x * 2:
        gap = (w - 2 * crown_w) // 3
        starts = [gap, gap * 2 + crown_w]
    else:
        starts = [(w - crown_w) // 2 + (unit_x // 2 if w >= crown_w + unit_x * 3 else 0)]
    for ox in starts:
        _fill_rgba(buf, ox, y_top - unit_y, ox + unit_x, y_top, g[1])
        _fill_rgba(buf, ox, y_top - unit_y, ox + unit_x, y_top - unit_y + 1, g[2])
        _fill_rgba(buf, ox + unit_x * 2, y_top - unit_y, ox + unit_x * 3, y_top, g[1])
        _fill_rgba(buf, ox + unit_x * 2, y_top - unit_y, ox + unit_x * 3, y_top - unit_y + 1, g[2])
        _fill_rgba(buf, ox + unit_x, y_top - unit_y * 2 - 1, ox + unit_x * 2, y_top - unit_y + 1, g[2])
        _fill_rgba(buf, ox + unit_x, y_top - unit_y * 2 - 1, ox + unit_x * 2, y_top - unit_y * 2, g[3])


def _paint_constellation_r(buf: np.ndarray) -> None:
    """Hero gold constellation embroidery on cloak_sr_hero.east (matches lyra_torso.png!).

    u=0 is rear (viewer's left), u=w-1 is front (viewer's right, beside hip book).
    """
    h, w = buf.shape[:2]
    g = RAMPS["gold_trim"]

    def pt(uf: float, vf: float) -> tuple[int, int]:
        return (int(round(uf * (w - 1))), int(round(vf * (h - 1))))

    # Upper 5-node Y-hook constellation (bright crisp gold lines & 2x2 glowing star nodes!)
    u0, u1, u2, u3, u4 = pt(0.64, 0.16), pt(0.58, 0.23), pt(0.22, 0.29), pt(0.76, 0.32), pt(0.52, 0.39)
    for a, b in ((u0, u1), (u1, u2), (u1, u3), (u3, u4)):
        _draw_line(buf, a[0], a[1], b[0], b[1], g[2])
    for n in (u0, u1, u2, u3, u4):
        _draw_star_node(buf, n[0], n[1], big=True)

    # Middle 4-point sparkle star + tiny companion node
    ms, mn = pt(0.28, 0.50), pt(0.54, 0.51)
    _draw_line(buf, ms[0], ms[1], mn[0], mn[1], g[2])
    _draw_sparkle(buf, ms[0], ms[1], rx=2, ry=3)
    _draw_star_node(buf, mn[0], mn[1], big=True)

    # Lower 4-node zig-zag constellation
    l0, l1, l2, l3 = pt(0.74, 0.58), pt(0.68, 0.68), pt(0.36, 0.71), pt(0.18, 0.77)
    for a, b in ((l0, l1), (l1, l2), (l2, l3)):
        _draw_line(buf, a[0], a[1], b[0], b[1], g[2])
    for n in (l0, l1, l2, l3):
        _draw_star_node(buf, n[0], n[1], big=True)


def _paint_constellation_subtle(buf: np.ndarray, variant: str) -> None:
    """Tasteful subtle constellation continuation on left side and rear center cloak panels."""
    h, w = buf.shape[:2]
    g = RAMPS["gold_trim"]

    def pt(uf: float, vf: float) -> tuple[int, int]:
        return (int(round(uf * (w - 1))), int(round(vf * (h - 1))))

    if variant == "left":
        a, b, c = pt(0.34, 0.28), pt(0.66, 0.37), pt(0.44, 0.48)
        _draw_line(buf, a[0], a[1], b[0], b[1], g[1])
        _draw_line(buf, b[0], b[1], c[0], c[1], g[1])
        for n in (a, b, c):
            _draw_star_node(buf, n[0], n[1], big=True)
        sp = pt(0.62, 0.64)
        _draw_sparkle(buf, sp[0], sp[1], rx=2, ry=3)
    elif variant == "back_up":
        a, b, c, d = pt(0.30, 0.42), pt(0.54, 0.54), pt(0.74, 0.46), pt(0.48, 0.76)
        for p, q in ((a, b), (b, c), (b, d)):
            _draw_line(buf, p[0], p[1], q[0], q[1], g[1])
        for n in (a, b, c, d):
            _set_px(buf, n[0], n[1], g[3])
            _set_px(buf, n[0] + 1, n[1], g[2])
    elif variant == "back_low":
        sp = pt(0.50, 0.28)
        _draw_sparkle(buf, sp[0], sp[1], rx=2, ry=3)
        a, b, c = pt(0.26, 0.50), pt(0.52, 0.56), pt(0.74, 0.46)
        _draw_line(buf, a[0], a[1], b[0], b[1], g[1])
        _draw_line(buf, b[0], b[1], c[0], c[1], g[1])
        for n in (a, b, c):
            _set_px(buf, n[0], n[1], g[3])
            _set_px(buf, n[0], n[1] + 1, g[2])


def _paint_hip_book_cover(w: int, h: int, seed: int) -> np.ndarray:
    """21x29 chestnut-brown leather cover with embossed gold star motif (matches lyra_torso.png!)."""
    r = RAMPS["book_cover"]
    g = RAMPS["gold_trim"]
    out = _paint_blocky_clusters(w, h, r, seed, 4, 4, 0.48, 0.34, edge_hi=0.18, edge_lo=0.18)
    # Subtle beveled leather frame & recessed blind-tooled border
    _fill_rgba(out, 0, 0, w, 1, r[-1])
    _fill_rgba(out, 0, h - 1, w, h, r[0])
    _fill_rgba(out, 0, 0, 1, h, r[0])
    _fill_rgba(out, w - 1, 0, w, h, r[-1])
    _fill_rgba(out, 2, 2, w - 2, 3, r[1])
    _fill_rgba(out, 2, h - 3, w - 2, h - 2, r[1])
    # Slender tapered embossed gold 4-point star + diagonal rays (odd 21x29 -> crisp 1px tips!)
    cx, cy = w // 2, int(round(h * 0.35))
    # Subtle dark recessed shadow under embossing
    _fill_rgba(out, cx + 1, cy - 4, cx + 2, cy + 6, r[0])
    _fill_rgba(out, cx - 3, cy + 1, cx + 5, cy + 2, r[0])
    # Slender vertical spire (1px tips, 3px inner bevel)
    for dy in range(-5, 6):
        _set_px(out, cx, cy + dy, g[3] if abs(dy) <= 1 else (g[2] if abs(dy) <= 3 else g[1]))
    for dy in (-2, -1, 1, 2):
        _set_px(out, cx - 1, cy + dy, g[1] if abs(dy) == 2 else g[2])
        _set_px(out, cx + 1, cy + dy, g[0] if abs(dy) == 2 else g[1])
    # Slender horizontal spire (1px tips)
    for dx in range(-4, 5):
        _set_px(out, cx + dx, cy, g[3] if abs(dx) <= 1 else (g[2] if abs(dx) <= 3 else g[1]))
    # Crisp tiny diagonal accent ticks (matches lyra_torso.png!)
    for dx, dy in ((-2, -2), (2, -2), (-2, 2), (2, 2)):
        _set_px(out, cx + dx, cy + dy, g[1])
    _set_px(out, cx, cy, g[3])
    return out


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
    if tag == "hip_book_cover":
        return _paint_hip_book_cover(w, h, seed)

    if mat in ("hair", "hair_inner", "hair_hi"):
        return _paint_hair(w, h, mat, fn, tag, bias, seed)

    if mat == "skin":
        out = np.empty((h, w, 4), dtype=np.uint8)
        r = RAMPS["skin"]
        base = _pick(r, 0.74 + bias)
        out[:, :] = (*base, 255)
        if tag in ("head_side_r", "head_side_l"):
            hair_dk = _hex("#554466")
            _fill_rgba(out, 0, 0, w, max(1, int(h * 0.36)), hair_dk)
            if tag == "head_side_r":
                _fill_rgba(out, 0, 0, int(w * 0.42), h, hair_dk)
            else:
                _fill_rgba(out, int(w * 0.58), 0, w, h, hair_dk)
            _fill_rgba(out, 0, h - 2, w, h, r[2])
        elif tag == "chin_under":
            out[:, :] = (*r[1], 255)
        elif tag == "fingers":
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
        out = _paint_blocky_clusters(w, h, r, seed, 3, 2, 0.56, 0.12, v_grad=-0.42)
        _fill_rgba(out, 0, 0, w, max(1, h // 3), r[0])
        return out

    if mat == "skin_ear":
        r = RAMPS["skin_ear"]
        out = _paint_blocky_clusters(w, h, r, seed, 2, 2, 0.66 + bias, 0.14)
        if tag == "ear_outer" and w >= 3 and h >= 4:
            _fill_rgba(out, 1, 1, w - 1, h - 2, r[0])
        return out

    if mat == "brow":
        return _paint_blocky_clusters(w, h, RAMPS["brow"], seed, 2, 2, 0.55, 0.22, v_grad=0.22)

    if mat in ("hat", "hat_hi", "hat_under"):
        r = RAMPS[mat]
        fo = 0.08 if fn == "up" else (-0.10 if fn == "down" else 0.0)
        # Keep brim strips free of dark per-box borders so the merged voxel-circle reads seamlessly!
        is_brim = c.name.startswith("hat_brim_")
        return _paint_blocky_clusters(
            w, h, r, seed, 3, 3, 0.52 + bias * 1.2 + fo, 0.34,
            edge_hi=0.0 if is_brim else 0.12,
            edge_lo=0.0 if is_brim else 0.12,
            stagger=False,
        )

    if mat == "hat_band":
        r = RAMPS["hat_band"]
        out = _paint_blocky_clusters(w, h, r, seed, 3, 2, 0.52 + bias, 0.32, edge_hi=0.18, edge_lo=0.18)
        return out

    if mat == "cloak_teal":
        r = RAMPS["cloak_teal"]
        return _paint_blocky_clusters(w, h, r, seed, 3, 3, 0.60 + bias, 0.46, edge_lo=0.08, v_grad=-0.10)

    if mat in ("cloak", "cloak_dark"):
        r = RAMPS[mat]
        fo = 0.10 if fn == "up" else (-0.12 if fn == "down" else 0.0)
        dx, dy, dz = (c.to[i] - c.frm[i] for i in range(3))
        fw = dx if fn in ("north", "south", "up", "down") else dz
        fh = dy if fn in ("north", "south", "east", "west") else dz
        ppu_x = w / max(0.25, fw)
        ppu_y = h / max(0.25, fh)
        cw = max(3, int(round(0.75 * ppu_x)))
        ch = max(3, int(round(0.75 * ppu_y)))
        out = _paint_blocky_clusters(
            w, h, r, seed, cw, ch, 0.50 + bias * 1.25 + fo, 0.38,
            edge_hi=0.10, edge_lo=0.10,
        )
        if tag == "cape_gold_edge" and h >= 3:
            g = RAMPS["gold_trim"]
            th = 2 if h >= 8 else 1
            _fill_rgba(out, 0, h - th, w, h, g[1])
            _fill_rgba(out, 0, h - th, w, h - th + 1, g[2])
        elif tag == "cloak_constellation_r":
            _paint_gold_hem(out, ppu_y, ppu_x, seed)
            _paint_constellation_r(out)
        elif tag == "cloak_constellation_l":
            _paint_gold_hem(out, ppu_y, ppu_x, seed)
            _paint_constellation_subtle(out, "left")
        elif tag == "cloak_back_up_c":
            _paint_constellation_subtle(out, "back_up")
        elif tag == "cloak_back_low_c":
            _paint_gold_hem(out, ppu_y, ppu_x, seed)
            _paint_constellation_subtle(out, "back_low")
        elif tag in ("cloak_hem", "cloak_hem_side"):
            _paint_gold_hem(out, ppu_y, ppu_x, seed)
        return out

    if mat in ("tunic", "tunic_cuff", "tunic_dark"):
        r = RAMPS[mat]
        fo = 0.08 if fn == "up" else (-0.12 if fn == "down" else 0.0)
        out = _paint_blocky_clusters(
            w, h, r, seed, 3, 3, 0.58 + bias * 1.2 + fo, 0.36,
            edge_hi=0.12, edge_lo=0.12, stagger=True,
        )
        if tag in ("tunic_pleat", "tunic_front") and w >= 4:
            # Subtle crisp vertical linen fold shading
            _fill_rgba(out, 0, 0, 1, h, r[1])
            _fill_rgba(out, w - 1, 0, w, h, r[1])
            if tag == "tunic_pleat" and h >= 6:
                _fill_rgba(out, 0, 0, w, 2, r[1])
                _fill_rgba(out, 0, h - 1, w, h, r[2])
        return out

    if mat in ("vest", "vest_dark"):
        r = RAMPS[mat]
        fo = 0.10 if fn == "up" else (-0.12 if fn == "down" else 0.0)
        out = _paint_blocky_clusters(
            w, h, r, seed, 3, 3, 0.50 + bias * 1.25 + fo, 0.36,
            edge_hi=0.12, edge_lo=0.14,
        )
        if tag == "vest_flap" and h >= 4:
            _fill_rgba(out, 0, h - 1, w, h, r[0])
            _fill_rgba(out, 0, 0, 1, h, r[1])
            _fill_rgba(out, w - 1, 0, w, h, r[1])
        return out

    if mat in ("brass", "gold_star", "gold_trim"):
        r = RAMPS[mat]
        fo = 0.16 if fn == "up" else (-0.18 if fn == "down" else 0.0)
        return _paint_blocky_clusters(w, h, r, seed, 3, 2, 0.60 + bias * 1.35 + fo, 0.34, edge_hi=0.18, edge_lo=0.16)

    if mat in ("leather", "leather_hi", "leather_dark", "book_cover"):
        r = RAMPS[mat]
        fo = 0.12 if fn == "up" else (-0.15 if fn == "down" else 0.0)
        out = _paint_blocky_clusters(w, h, r, seed, 3, 3, 0.54 + bias * 1.3 + fo, 0.36, edge_hi=0.16, edge_lo=0.16)
        if tag == "belt_front" and h >= 3:
            _fill_rgba(out, 0, 0, w, 1, r[-1])
            _fill_rgba(out, 0, h - 1, w, h, r[0])
            for x in range(2, w - 2, 4):
                out[h // 2, x, :3] = _hex("#23120D")
        elif tag == "leather_strap" and w >= 3:
            _fill_rgba(out, 0, 0, 1, h, r[1])
            _fill_rgba(out, w - 1, 0, w, h, r[-1])
        return out

    if mat == "book_pages":
        r = RAMPS["book_pages"]
        out = _paint_blocky_clusters(w, h, r, seed, 2, 2, 0.72, 0.22)
        if tag == "book_edge_v":
            for x in range(0, w, 2):
                _fill_rgba(out, x, 0, x + 1, h, r[1])
        elif tag == "book_edge_h":
            for y in range(0, h, 2):
                _fill_rgba(out, 0, y, w, y + 1, r[1])
        elif tag == "notebook_notes" and w >= 8 and h >= 10:
            ink = _hex("#52413B")
            for y in range(2, h - 2, 2):
                end = w - 2 if (y % 4 == 0) else w - 4
                _fill_rgba(out, 2, y, end, y + 1, ink)
        elif tag == "notebook_chart" and w >= 8 and h >= 10:
            ink = _hex("#4A4058")
            teal = _hex("#2D6F74")
            gold = _hex("#B88232")
            _draw_line(out, 3, 3, 7, 5, teal)
            _draw_line(out, 7, 5, 5, 9, teal)
            _draw_line(out, 7, 5, 9, 4, teal)
            for sx, sy in ((3, 3), (7, 5), (5, 9), (9, 4)):
                _set_px(out, sx, sy, gold)
            _fill_rgba(out, 2, 12, w - 2, 13, ink)
            _fill_rgba(out, 2, 14, w - 4, 15, ink)
        return out

    if mat == "trouser":
        r = RAMPS["trouser"]
        out = _paint_blocky_clusters(w, h, r, seed, 3, 3, 0.50 + bias * 1.2, 0.42, edge_hi=0.10, edge_lo=0.12)
        if c.name.startswith(("thigh_", "shin_")) and fn in ("north", "south") and w >= 6:
            _fill_rgba(out, 0, 0, 1, h, r[0])
            _fill_rgba(out, w - 1, 0, w, h, r[0])
        return out

    if mat in ("boot", "boot_cuff", "boot_sole"):
        r = RAMPS[mat]
        fo = 0.14 if fn == "up" else (-0.14 if fn == "down" else 0.0)
        out = _paint_blocky_clusters(w, h, r, seed, 3, 2, 0.54 + bias * 1.25 + fo, 0.36, edge_hi=0.16, edge_lo=0.14)
        if mat == "boot_sole" and fn in ("north", "south", "east", "west") and h >= 3:
            _fill_rgba(out, 0, 0, w, 1, r[-1])
            for x in range(0, w, 3):
                out[h - 1, x, :3] = r[0]
        return out

    r = RAMPS.get(mat, RAMPS["leather"])
    return _paint_blocky_clusters(w, h, r, seed, 2, 2, 0.55 + bias, 0.26, edge_hi=0.12, edge_lo=0.12)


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


def paint_lyra_atlas(mb) -> np.ndarray:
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
