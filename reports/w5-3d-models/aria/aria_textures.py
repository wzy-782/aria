"""Original authored 512x512 pixel-art texture painter for Aria v2.

Matches the crisp, chunky, Hytale-like tonal-cluster pixel-art aesthetic of
narrative/art/Aria-Trio.png A and Ember v2 (de-lit slightly for Minecraft 1.21.1
lighting, zero random 1px static noise, zero baked directional studio shadows,
binary alpha {0, 255}, zero opaque #000000 or #FFFFFF texels).
"""
from __future__ import annotations

import numpy as np
from aria_geometry import EYE_SPRITE_PX, MOUTH_SPRITE_PX


def _hex(h: str) -> tuple[int, int, int]:
    h = h.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16))


def _ramp(*hexes: str) -> list[tuple[int, int, int]]:
    return [_hex(h) for h in hexes]


# De-lit, harmonious material ramps (index 0 = deepest, last = brightest).
# Never uses pure #000000 or pure #FFFFFF.
RAMPS: dict[str, list[tuple[int, int, int]]] = {
    "skin":           _ramp("#CE855C", "#E49F75", "#F3B98E", "#FBCBA6", "#FDD6B6"),
    "skin_neck":      _ramp("#B26B46", "#C87E55", "#DC9469", "#EBA87D"),
    "skin_ear":       _ramp("#BA714B", "#D38960", "#E8A479", "#F5BE94"),
    "brow":           _ramp("#2A150E", "#3D1F15", "#512A1D"),
    # Deep chestnut-brown (distinctly darker/browner and less orange than Ember's copper-red)
    "hair":           _ramp("#361912", "#4D2419", "#653020", "#7C3C27", "#924A30"),
    "hair_inner":     _ramp("#22100C", "#301610", "#401E15", "#50261A"),
    "hair_hi":        _ramp("#431F16", "#5C2B1D", "#753824", "#8C462D", "#A15437"),
    "hair_tie":       _ramp("#20120E", "#2F1B14", "#40251C"),
    # Deep slate-navy cloak, dark lining & warm antique-gold geometric trim
    "cloak":          _ramp("#1D2B3D", "#283C54", "#354F6E", "#456488", "#56789E"),
    "cloak_hi":       _ramp("#23344A", "#304865", "#3F5D80", "#4F7197", "#6184AB"),
    "cloak_lining":   _ramp("#182230", "#1E2A3B", "#243245", "#2B3C52"),
    "gold_trim":      _ramp("#8E5E28", "#B37B3A", "#D9A154", "#F0C678"),
    "brass":          _ramp("#7D4919", "#B47126", "#DDA03F", "#F2C261", "#FAE096"),
    "gold_star":      _ramp("#9E631F", "#CF8F32", "#EEBE56", "#F9DB82", "#FDF0B8"),
    "brass_dark":     _ramp("#472910", "#633A16", "#804D1E", "#9C6127"),
    # Warm ivory/cream linen shirt
    "shirt":          _ramp("#B9A88F", "#D2C3AB", "#E6DAC4", "#F2E9D8", "#F8F2E6"),
    "shirt_cuff":     _ramp("#C6B69E", "#DDD0BA", "#EDE3D0", "#F5EDE0", "#FAF5EB"),
    "shirt_dark":     _ramp("#786955", "#91816B", "#A99982"),
    "shirt_placket":  _ramp("#3E2920", "#55392D", "#6C493A", "#835B49"),
    # Rich chestnut-brown oiled leather (satchel, straps, belt) — warmer/richer than trousers
    "leather":        _ramp("#3D1E14", "#5D2E1E", "#7D3F28", "#995033", "#B26342"),
    "leather_hi":     _ramp("#4D2618", "#6F3723", "#8F4A2F", "#AB5C3C", "#C2704D"),
    "leather_dark":   _ramp("#25130D", "#371B13", "#4A251A", "#5D3021"),
    "wrist_wrap":     _ramp("#2E1B16", "#442922", "#5A372D", "#704639"),
    "parchment":      _ramp("#BFA07A", "#D2B692", "#E2CAA9", "#F0DEC2", "#F6E9D3"),
    "parchment_dark": _ramp("#4E3A28", "#684F38", "#826449"),
    # Warm dark-brown travel trousers & tall cuffed riding boots
    "trouser":        _ramp("#2C1C17", "#3E2821", "#51352B", "#654336", "#785243"),
    "trouser_hi":     _ramp("#37231D", "#4A3128", "#5F3F33", "#734E3F", "#865D4C"),
    "boot":           _ramp("#341F19", "#4D2E25", "#663E31", "#7F4F3E", "#96614D"),
    "boot_cuff":      _ramp("#45271C", "#613727", "#7D4833", "#965940", "#AD6B4F"),
    "boot_dark":      _ramp("#241512", "#341F1A", "#462A23", "#57352C"),
    "boot_sole":      _ramp("#221816", "#312320", "#412F2B", "#533D38"),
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
    """Bold faceted deep-chestnut hair ribbons and plump beveled braid lobes."""
    ramp = RAMPS[mat]
    out = np.empty((h, w, 4), dtype=np.uint8)
    out[:, :, 3] = 255
    face_off = 0.14 if fn == "up" else (-0.18 if fn == "down" else 0.0)
    base_t = 0.52 + bias * 1.35 + face_off
    if tag == "hair_root":
        v_top, v_bot = -0.20, 0.06
    elif tag == "hair_tip":
        v_top, v_bot = 0.02, 0.13
    elif tag == "braid_lobe":
        v_top, v_bot = 0.10, -0.10
    else:
        v_top, v_bot = -0.06, 0.08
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
            if tag == "braid_lobe":
                # Plump rounded highlight crest with crisp recessed plait edges
                if 0.20 <= vf <= 0.62 and (w < 4 or 0 < x < w - 1):
                    t += 0.14
                if h >= 4 and (y == 0 or y == h - 1):
                    t -= 0.14
                if w >= 4 and (x == 0 or x == w - 1):
                    t -= 0.12
            else:
                if mat != "hair_inner" and fn in ("north", "south", "east", "west") and h >= 5:
                    if (tag == "hair_mid" and 0.22 <= vf <= 0.42) or (tag == "hair_root" and 0.58 <= vf <= 0.78):
                        t += 0.11
                if w >= 4 and (x == 0 or x == w - 1) and fn != "up":
                    t -= 0.08
            out[y, x, :3] = _pick(ramp, t)
    return out


def _paint_face_base(w: int, h: int) -> np.ndarray:
    """48x48 clean warm-peach face: NO freckles, NO boxy blush rectangle, whisper-soft warmth.

    head_core.north covers x=[+2.825..-2.825] (u=0..48), y=[29.4..23.5] (v=0..48).
    """
    out = np.empty((h, w, 4), dtype=np.uint8)
    base = _hex("#FBC9A2")
    hi = _hex("#FDD4B3")
    mid = _hex("#F4BA8F")
    soft = _hex("#E9A679")
    shade = _hex("#D99063")

    out[:, :] = (*hi, 255)
    _fill_rgba(out, 0, 0, 3, h, base)
    _fill_rgba(out, w - 3, 0, w, h, base)

    # Soft symmetric hairline occlusion (higher open forehead than Ember; y=28.5..29.4 -> v=0..8)
    _fill_rgba(out, 0, 0, w, 4, shade)
    _fill_rgba(out, 0, 4, w, 7, soft)
    _fill_rgba(out, 0, 7, w, 9, mid)
    # Gentle temple & center-bang soft occlusion
    _fill_rgba(out, 0, 9, 5, 16, soft)
    _fill_rgba(out, w - 5, 9, w, 16, soft)
    _fill_rgba(out, 20, 9, 28, 22, base)

    # Symmetric outer jaw & chin contour
    _fill_rgba(out, 0, 0, 1, h, mid)
    _fill_rgba(out, w - 1, 0, w, h, mid)
    _fill_rgba(out, 0, h - 2, w, h, base)
    _fill_rgba(out, 0, h - 1, w, h, mid)

    # Very subtle eyelid-socket warmth (y=26.4..26.7 -> v=22..25)
    _fill_rgba(out, 4, 22, 18, 25, base)
    _fill_rgba(out, w - 18, 22, w - 4, 25, base)

    # Whisper-soft rounded natural cheek warmth (seamless, barely 1 step warmer, zero boxy rectangle!)
    cheek_outer = _hex("#FDCFB0")
    cheek_inner = _hex("#FCCAA5")
    for cy_c, cx_c in ((38.5, 9.0), (38.5, w - 10.0)):
        for y in range(35, 43):
            for x in range(max(3, int(cx_c - 6)), min(w - 3, int(cx_c + 7))):
                d2 = ((x - cx_c) / 4.8) ** 2 + ((y - cy_c) / 2.8) ** 2
                if d2 <= 0.45:
                    out[y, x, :3] = cheek_inner
                elif d2 <= 1.0:
                    out[y, x, :3] = cheek_outer

    # Barely-there delicate warm nose-tip hint (keeps Aria's clean mature face from aria_head.png)
    _fill_rgba(out, 23, 37, 25, 38, _hex("#F0B287"))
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
    cold_muted: bool = False,
    closed: str | None = None,
    lid_skin_top: int = 0,
) -> None:
    """Draws one calm, mature 18px-wide golden-amber Aria eye into a 56x18 cutout buffer.

    is_right_char=True is viewer's left (outer edge at x0, inner edge at x0+17).
    """
    ew = 18
    lash = _hex("#180D09")
    lash_soft = _hex("#341C13")
    sclera = _hex("#F6ECE2")
    sclera_sh = _hex("#DFCCB9") if not cold_muted else _hex("#D2BEB0")
    iris_pupil = _hex("#1A0B06")
    iris_top = _hex("#261108")
    iris_rim = _hex("#4F2508")
    iris_mid = _hex("#7C3C08") if not cold_muted else _hex("#5E2D08")
    iris_warm = _hex("#C97312") if not cold_muted else _hex("#9E580E")
    iris_glow = _hex("#ECA230") if not cold_muted else _hex("#BD7218")
    lid_skin = _hex("#F0B084") if not cold_muted else _hex("#E7A376")
    lid_crease = _hex("#D4895D") if not cold_muted else _hex("#BE744B")

    def px(lx: int, y: int, col: tuple[int, int, int]) -> None:
        gx = x0 + (lx if is_right_char else (ew - 1 - lx))
        if 0 <= gx < buf.shape[1] and 0 <= y < buf.shape[0]:
            buf[y, gx] = (*col, 255)

    if closed is not None:
        for lx in range(1, ew - 1):
            t = (lx - 8.5) / 8.0
            cy = 10 + int(round(1.5 * (1.0 - t * t)))
            if 3 <= lx <= ew - 4:
                px(lx, cy - 3, lid_crease)
            px(lx, cy, lash)
            px(lx, cy + 1, lash)
            if lx <= 2:
                px(lx, cy - 1, lash)
        return

    # Optional visible skin-toned upper eyelid + crisp crease when lidded/narrowed/blinking
    if lid_skin_top > 0:
        for lx in range(2, ew - 1):
            frac = lx / (ew - 1.0)
            yt = top_y + int(round(outer_droop * (1.0 - frac) + inner_droop * frac))
            for y in range(max(0, yt - lid_skin_top), yt):
                px(lx, y, lid_skin)
        for lx in range(3, ew - 2):
            frac = lx / (ew - 1.0)
            yt = top_y + int(round(outer_droop * (1.0 - frac) + inner_droop * frac))
            cy = yt - lid_skin_top - 1
            if cy >= 0:
                px(lx, cy, lid_crease)

    # Almond-rectangular opening (lx=0 outer wing, lx=17 soft inner corner)
    for lx in range(0, ew):
        frac = lx / (ew - 1.0)
        yt = top_y + int(round(outer_droop * (1.0 - frac) + inner_droop * frac))
        # Subtle mature almond arch on outer/inner ends
        if lx in (0, ew - 1):
            yt_eff = yt + (1 if lx == ew - 1 else 0)
        else:
            yt_eff = yt
        yb = bot_y - int(round(lower_lift * (1.0 - (2.0 * frac - 1.0) ** 2)))
        if lx == 0:
            # Crisp level outer lash wing (matches aria_head.png without an upturned horn pixel!)
            for y in range(yt_eff, min(yt_eff + lash_h, yb)):
                px(lx, y, lash)
            continue
        if lx in (1, 2):
            wrap_end = min(yb - 1, yt_eff + lash_h + (5 if lx == 1 else 6))
            for y in range(yt_eff, wrap_end):
                px(lx, y, lash)
            if lx == 2:
                for y in range(wrap_end, yb - (1 if lower_lift == 0 else 0)):
                    px(lx, y, sclera_sh if y == wrap_end else sclera)
            continue
        if lx == ew - 1:
            for y in range(yt_eff, min(yt_eff + max(2, lash_h - 1), yb)):
                px(lx, y, lash_soft)
            continue

        lh = lash_h if lx < ew - 2 else max(2, lash_h - 1)
        for y in range(yt_eff, min(yt_eff + lh, yb)):
            px(lx, y, lash)

        open_top = yt_eff + lh
        sh_rows = 3 if cold_muted else 2
        for y in range(open_top, yb):
            px(lx, y, sclera_sh if (y - open_top) < sh_rows else sclera)

    # Centered golden-amber iris leaving crisp sclera on both outer & inner sides (aria_head.png!)
    base_ix0 = 6 if iris_w <= 8 else 5
    ix0 = base_ix0 + (iris_shift_x if is_right_char else -iris_shift_x)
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
            if vf < (0.40 if cold_muted else 0.28):
                col = iris_pupil if is_center else iris_top
            elif vf < (0.66 if cold_muted else 0.50):
                col = iris_top if is_edge else (iris_pupil if (is_center and vf < 0.42) else iris_mid)
            else:
                # Faceted warm golden-amber lower iris block matching aria_head.png
                col = iris_rim if is_edge else (iris_glow if (is_center and vf > 0.62) else iris_warm)
            px(lx, y, col)

    if glint and not cold_muted:
        gx = ix0 + (iris_w - 3 if is_right_char else 2)
        gy = top_y + lash_h + 1
        if gy < bot_y - 2:
            px(gx, gy, _hex("#FAF1E6"))


def _paint_eyes_sprite(name: str) -> np.ndarray:
    w, h = EYE_SPRITE_PX
    buf = np.zeros((h, w, 4), dtype=np.uint8)
    rx0, lx0 = 2, 36
    if name == "eyes_closed":
        _draw_single_eye(buf, rx0, True, 4, 16, closed="gentle")
        _draw_single_eye(buf, lx0, False, 4, 16, closed="gentle")
    elif name == "blink_half":
        _draw_single_eye(buf, rx0, True, 9, 16, lash_h=3, lid_skin_top=4)
        _draw_single_eye(buf, lx0, False, 9, 16, lash_h=3, lid_skin_top=4)
    elif name == "neutral":
        _draw_single_eye(buf, rx0, True, 4, 16, lash_h=3)
        _draw_single_eye(buf, lx0, False, 4, 16, lash_h=3)
    elif name == "gentle_smile":
        _draw_single_eye(buf, rx0, True, 3, 16, lash_h=3, lower_lift=1)
        _draw_single_eye(buf, lx0, False, 3, 16, lash_h=3, lower_lift=1)
    elif name == "happy":
        _draw_single_eye(buf, rx0, True, 3, 16, lash_h=4, lower_lift=2, glint=True)
        _draw_single_eye(buf, lx0, False, 3, 16, lash_h=4, lower_lift=2, glint=True)
    elif name == "curious":
        _draw_single_eye(buf, rx0, True, 3, 16, lash_h=3, iris_shift_x=1, glint=True)
        _draw_single_eye(buf, lx0, False, 5, 16, lash_h=3, iris_shift_x=1, lid_skin_top=1)
    elif name == "concerned":
        _draw_single_eye(buf, rx0, True, 4, 16, lash_h=3, outer_droop=2, iris_w=7)
        _draw_single_eye(buf, lx0, False, 4, 16, lash_h=3, outer_droop=2, iris_w=7)
    elif name == "surprised":
        _draw_single_eye(buf, rx0, True, 2, 16, lash_h=3, iris_w=7, iris_shift_x=1, iris_shift_y=1, glint=True)
        _draw_single_eye(buf, lx0, False, 2, 16, lash_h=3, iris_w=7, iris_shift_x=-1, iris_shift_y=1, glint=True)
    elif name == "sad":
        _draw_single_eye(buf, rx0, True, 5, 16, lash_h=3, outer_droop=3, lid_skin_top=2, iris_shift_y=1)
        _draw_single_eye(buf, lx0, False, 5, 16, lash_h=3, outer_droop=3, lid_skin_top=2, iris_shift_y=1)
    elif name == "annoyed":
        _draw_single_eye(buf, rx0, True, 6, 16, lash_h=3, inner_droop=2, lid_skin_top=2)
        _draw_single_eye(buf, lx0, False, 5, 16, lash_h=3, inner_droop=2, lid_skin_top=1)
    elif name == "serious":
        # Sharp, colder, narrowed, lidded, composed/calculating gaze (not sleepy; no glint, muted amber!)
        _draw_single_eye(buf, rx0, True, 6, 15, lash_h=3, inner_droop=1, lid_skin_top=2, iris_w=7, cold_muted=True)
        _draw_single_eye(buf, lx0, False, 6, 15, lash_h=3, inner_droop=1, lid_skin_top=2, iris_w=7, cold_muted=True)
    else:
        raise ValueError(f"Unknown eye sprite: {name}")
    return buf


def _paint_mouth_sprite(name: str) -> np.ndarray:
    """Hand-pixelled 28x12 Aria mouth sprites (warm composed default; flat cool serious)."""
    w, h = MOUTH_SPRITE_PX
    buf = np.zeros((h, w, 4), dtype=np.uint8)
    pal = {
        "D": _hex("#23100B"),
        "M": _hex("#4F2318"),
        "S": _hex("#7A3C2B"),
        "T": _hex("#F8F0E7"),
        "R": _hex("#984232"),
        "L": _hex("#E7A27A"),
    }
    patterns: dict[str, list[str]] = {
        # Graceful, warm, mature open smile (softer than Ember's wide cheeky grin)
        "happy": [
            "............................",
            "............................",
            "............................",
            "......SM............MS......",
            ".......DDDDDDDDDDDDDD.......",
            "........DTTTTTTTTTTD........",
            ".........DTTTTTTTTD.........",
            "..........DRRRRRRD..........",
            "...........DDDDDD...........",
            "............LLLL............",
            "............................",
            "............................",
        ],
        # Signature sleek, warm curved reassuring smile matching aria_head.png
        "gentle_smile": [
            "............................",
            "............................",
            "............................",
            "............................",
            ".......S............S.......",
            "........MM........MM........",
            "..........MMMMMMMM..........",
            "............LLLL............",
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
            ".................S..........",
            "..........S....MM...........",
            "...........MMMM.............",
            "............LL..............",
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
            "............DDDD............",
            "...........DTTTTD...........",
            "...........DRRRRD...........",
            "...........DRRRRD...........",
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
            ".........MMMMMMMM...........",
            ".................MM.........",
            "...................S........",
            "............................",
            "............................",
            "............................",
            "............................",
        ],
        # Flat, crisp, cool, calm mouth (zero upturn, stark contrast to gentle_smile & happy)
        "serious": [
            "............................",
            "............................",
            "............................",
            "............................",
            "............................",
            ".........DDDDDDDDDD.........",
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
            ".........S........S.........",
            "..........MM....MM..........",
            "............MMMM............",
            "............LLLL............",
            "............................",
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


def _apply_cape_gold_trim(buf: np.ndarray, seed: int, slim: bool = False) -> None:
    """Paints sleek stepped warm antique-gold crenellated pixel-art trim along capelet hem (aria_torso.png)."""
    h, w = buf.shape[:2]
    if h < 6:
        return
    g = RAMPS["gold_trim"]  # 0=deep, 1=antique, 2=mid, 3=bright
    navy_dk = RAMPS["cloak"][0]
    bw = 3 if w >= 9 else 2
    _fill_rgba(buf, 0, h - 1, w, h, navy_dk)
    for x in range(w):
        bx = x // bw
        tone = g[3] if _hash2(bx, 1, seed) > 0.55 else g[2]
        tone_lo = g[2] if _hash2(bx, 2, seed) > 0.45 else g[1]
        if slim:
            # Crisp 2-3px inner-lapel stepped border leaving rich navy dominant
            buf[h - 2, x, :3] = tone_lo if (bx % 2 == 0) else tone
            if bx % 2 == 1:
                buf[h - 3, x, :3] = tone
            continue
        # Lower stepped gold ribbon (y = h-2) + crisp 2px crenellated battlement blocks (y = h-4..h-3)
        if bx % 4 != 3:
            buf[h - 2, x, :3] = tone_lo
            buf[h - 3, x, :3] = tone if (bx % 2 == 0) else tone_lo
        else:
            buf[h - 2, x, :3] = g[1]
        if bx % 2 == 1:
            buf[h - 4, x, :3] = g[3] if (bx % 4 == 1) else g[2]


def _apply_cloak_hem_trim(buf: np.ndarray, seed: int, is_edge: bool = False) -> None:
    """Paints crisp 2-row alternating antique-gold checkerboard hem trim (aria_full.png / aria_legs.png)."""
    h, w = buf.shape[:2]
    if h < 8:
        return
    g = RAMPS["gold_trim"]
    navy_dk = RAMPS["cloak"][0]
    # 2px deep-navy bottom margin, then two 3px-tall rows of alternating 3px-wide gold squares
    _fill_rgba(buf, 0, h - 1, w, h, navy_dk)
    if is_edge:
        _fill_rgba(buf, 0, h - 5, w, h - 2, g[2])
        return
    bw = 3 if w >= 6 else 2
    for x in range(w):
        bx = x // bw
        c_lo = g[2] if _hash2(bx, 0, seed) > 0.4 else g[1]
        c_hi = g[3] if _hash2(bx, 1, seed) > 0.5 else g[2]
        if bx % 2 == 0:
            _fill_rgba(buf, x, h - 5, x + 1, h - 2, c_lo)
            buf[h - 5, x, :3] = c_hi
        else:
            _fill_rgba(buf, x, h - 8, x + 1, h - 5, c_lo)
            buf[h - 8, x, :3] = c_hi


def _build_full_map_canvas() -> np.ndarray:
    """Builds a continuous 48x26 painted folded parchment map (u: -X -> +X across map_2, map_1, map_0).

    Note: on 'up' face, u=0 is -X (viewer's right when facing Aria), u=47 is +X (viewer's left),
    v=0 is -Z (front edge), v=25 is +Z (Aria's edge). So red X sits near u=8..13 (viewer's right!).
    """
    W, H = 48, 26
    out = np.empty((H, W, 4), dtype=np.uint8)
    out[:, :, 3] = 255
    p_ramp = RAMPS["parchment"]
    tan = _ramp("#C5A77B", "#D6BC92", "#E4CFA9", "#EDE0C4")
    grn = _ramp("#66763E", "#7B8C4F", "#90A062", "#A4B276")
    riv = _ramp("#2A749A", "#3F93BC", "#63B3D6")
    red_dk, red_hi = _hex("#98221B"), _hex("#C83428")

    # Blocky parchment base + 3px border
    for y in range(H):
        for x in range(W):
            r = _hash2(x // 3, y // 3, 701)
            if x < 3 or x >= W - 3 or y < 3 or y >= H - 3:
                out[y, x, :3] = _pick(p_ramp, 0.58 + (r - 0.5) * 0.35)
                continue
            # Green blocky forest/meadow clusters (matching aria_torso.png!)
            is_green = (
                (x >= 32 and y >= 7)
                or (x >= 28 and 10 <= y <= 19)
                or (x >= 38 and y >= 3)
                or (13 <= x <= 23 and 4 <= y <= 10)
                or (4 <= x <= 14 and y >= 15)
                or (16 <= x <= 24 and y >= 17)
            )
            if is_green:
                out[y, x, :3] = _pick(grn, 0.48 + (r - 0.5) * 0.65)
            else:
                out[y, x, :3] = _pick(tan, 0.56 + (r - 0.5) * 0.55)

    # Subtle inner map frame line
    border_ink = _hex("#9E835F")
    _fill_rgba(out, 3, 3, W - 3, 4, border_ink)
    _fill_rgba(out, 3, H - 4, W - 3, H - 3, border_ink)
    _fill_rgba(out, 3, 3, 4, H - 3, border_ink)
    _fill_rgba(out, W - 4, 3, W - 3, H - 3, border_ink)

    # Crisp winding stepped blue river crossing diagonally across the 3 panels
    river_segs = [
        (30, 5, 38, 7),
        (26, 7, 32, 9),
        (24, 9, 28, 12),
        (19, 11, 26, 13),
        (16, 13, 21, 16),
        (13, 16, 18, 19),
        (11, 19, 15, 22),
    ]
    for i, (x0, y0, x1, y1) in enumerate(river_segs):
        _fill_rgba(out, x0, y0, x1, y1, riv[1 if i % 2 == 0 else 2])
        _fill_rgba(out, x0, y0, x1, y0 + 1, riv[0])

    # Crisp small red 'X' on the tan clearing (viewer's right, matching aria_torso.png!)
    cx, cy = 9, 10
    for d in range(-2, 3):
        for ox in (0, 1):
            col = red_hi if abs(d) <= 1 else red_dk
            out[cy + d, cx + d + ox, :3] = col
            out[cy + d, cx - d + ox, :3] = col

    # Subtle fold-crease shading along panel seams (x=15,16 and x=31,32)
    for fx in (15, 16, 31, 32):
        out[:, fx, :3] = np.clip(out[:, fx, :3].astype(np.float32) * 0.88, 1, 254).astype(np.uint8)
    return out


_MAP_CANVAS = _build_full_map_canvas()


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
    if tag in ("map_0", "map_1", "map_2"):
        # map_2 is -X (0..16), map_1 is center (16..32), map_0 is +X (32..48)
        idx = {"map_2": 0, "map_1": 1, "map_0": 2}[tag]
        return _MAP_CANVAS[:, idx * 16:(idx + 1) * 16].copy()
    if tag == "map_back":
        out = _paint_blocky_clusters(w, h, RAMPS["parchment"], seed, 3, 3, 0.56, 0.28, edge_hi=0.10, edge_lo=0.14)
        if h >= 8:
            _fill_rgba(out, 0, h // 2, w, h // 2 + 1, RAMPS["parchment"][0])
        return out

    if mat in ("hair", "hair_inner", "hair_hi"):
        return _paint_hair(w, h, mat, fn, tag, bias, seed)

    if mat == "skin":
        out = np.empty((h, w, 4), dtype=np.uint8)
        r = RAMPS["skin"]
        out[:, :] = (*_pick(r, 0.72 + bias), 255)
        if tag in ("head_side_r", "head_side_l"):
            hk = _hex("#311610")
            _fill_rgba(out, 0, 0, w, max(1, h // 4), hk)
            if tag == "head_side_r":
                _fill_rgba(out, 0, 0, int(w * 0.42), h, hk)
            else:
                _fill_rgba(out, int(w * 0.58), 0, w, h, hk)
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
        out = _paint_blocky_clusters(w, h, r, seed, 3, 2, 0.55, 0.12, v_grad=-0.45)
        _fill_rgba(out, 0, 0, w, max(1, h // 3), r[0])
        return out

    if mat == "skin_ear":
        r = RAMPS["skin_ear"]
        out = _paint_blocky_clusters(w, h, r, seed, 2, 2, 0.65 + bias, 0.15)
        if tag == "ear_outer" and w >= 3 and h >= 4:
            _fill_rgba(out, 1, 1, w - 1, h - 2, r[0])
        return out

    if mat == "brow":
        return _paint_blocky_clusters(w, h, RAMPS["brow"], seed, 2, 2, 0.52, 0.18, v_grad=0.20)

    if mat in ("cloak", "cloak_hi", "cloak_lining"):
        r = RAMPS[mat]
        fo = 0.12 if fn == "up" else (-0.14 if fn == "down" else 0.0)
        amp = 0.44 if mat != "cloak_lining" else 0.28
        out = _paint_blocky_clusters(
            w, h, r, seed, 3, 3, 0.52 + bias * 1.25 + fo, amp,
            edge_hi=0.10, edge_lo=0.10, stagger=True,
        )
        if tag.startswith("cape_hem_in"):
            _apply_cape_gold_trim(out, seed, slim=True)
        elif tag.startswith("cape_hem"):
            _apply_cape_gold_trim(out, seed, slim=False)
        elif tag == "cloak_hem":
            _apply_cloak_hem_trim(out, seed, is_edge=False)
        elif tag == "cloak_hem_edge":
            _apply_cloak_hem_trim(out, seed, is_edge=True)
        return out

    if mat in ("brass", "gold_star", "brass_dark", "gold_trim"):
        r = RAMPS[mat]
        fo = 0.16 if fn == "up" else (-0.18 if fn == "down" else 0.0)
        return _paint_blocky_clusters(w, h, r, seed, 3, 2, 0.58 + bias * 1.4 + fo, 0.34, edge_hi=0.18, edge_lo=0.16)

    if mat in ("shirt", "shirt_cuff", "shirt_dark"):
        r = RAMPS[mat]
        fo = 0.10 if fn == "up" else (-0.14 if fn == "down" else 0.0)
        return _paint_blocky_clusters(
            w, h, r, seed, 3, 3, 0.60 + bias * 1.2 + fo, 0.34,
            edge_hi=0.14, edge_lo=0.12, stagger=True,
        )

    if mat == "shirt_placket":
        r = RAMPS["shirt_placket"]
        out = _paint_blocky_clusters(w, h, r, seed, 2, 3, 0.50 + bias, 0.26)
        if tag == "shirt_placket" and h >= 5:
            # Subtle tiny horn/antique-brass buttons down the placket
            for y in range(2, h - 1, 4):
                out[y, w // 2, :3] = _hex("#C4A57B")
        return out

    if mat in ("leather", "leather_hi", "leather_dark", "wrist_wrap"):
        r = RAMPS[mat]
        fo = 0.12 if fn == "up" else (-0.15 if fn == "down" else 0.0)
        out = _paint_blocky_clusters(
            w, h, r, seed, 3, 3, 0.54 + bias * 1.3 + fo, 0.40,
            edge_hi=0.16, edge_lo=0.16,
        )
        if tag == "belt_front" and h >= 3:
            _fill_rgba(out, 0, 0, w, 1, r[-1])
            _fill_rgba(out, 0, h - 1, w, h, r[0])
            for x in range(2, w - 2, 3):
                out[h // 2, x, :3] = _hex("#23120D")
        elif tag == "strap_stitched" and w >= 3 and h >= 4:
            for y in range(1, h - 1, 3):
                out[y, 0, :3] = r[min(len(r) - 1, 3)]
                out[y, w - 1, :3] = r[1]
        elif tag == "satchel_flap":
            _fill_rgba(out, 0, 0, w, 1, r[-1])
            _fill_rgba(out, 0, h - 1, w, h, r[0])
            for x in range(1, w - 1, 3):
                out[max(0, h - 2), x, :3] = _hex("#C9835E")
        elif tag == "satchel_front":
            # Crisp dark occlusion band right beneath the flap edge (mid-height)
            mid_y = max(1, h // 2 - 1)
            _fill_rgba(out, 0, mid_y, w, min(h, mid_y + 2), r[0])
            _fill_rgba(out, 0, h - 1, w, h, r[0])
        return out

    if mat in ("parchment", "parchment_dark"):
        r = RAMPS[mat]
        fo = 0.14 if fn == "up" else (-0.12 if fn == "down" else 0.0)
        return _paint_blocky_clusters(w, h, r, seed, 3, 3, 0.62 + bias * 1.2 + fo, 0.30, edge_hi=0.14, edge_lo=0.12)

    if mat in ("trouser", "trouser_hi"):
        r = RAMPS[mat]
        fo = 0.10 if fn == "up" else (-0.12 if fn == "down" else 0.0)
        out = _paint_blocky_clusters(
            w, h, r, seed, 3, 3, 0.58 + bias * 1.3 + fo, 0.52,
            edge_hi=0.12, edge_lo=0.14, stagger=False,
        )
        if tag == "pocket_stitched":
            _add_stitch_border(out, _hex("#765242"), step=3, inset=0)
            if w >= 5 and h >= 5:
                _fill_rgba(out, 0, 0, w, 2, _hex("#271813"))
        elif tag == "pocket_flap":
            _fill_rgba(out, 0, 0, w, 1, r[-1])
            _fill_rgba(out, 0, h - 1, w, h, r[0])
        elif tag == "thigh_front_l" and w >= 8 and h >= 18:
            # Subtle, neat-repair stitching nod (canon-faithful, understated)
            _fill_rgba(out, 0, 0, 1, h, r[0])
            _fill_rgba(out, w - 1, 0, w, h, r[0])
            stitch = _hex("#8C6754")
            for y in range(h - 9, h - 4, 2):
                out[y, w - 3, :3] = stitch
            for x in range(w - 6, w - 2, 2):
                out[h - 9, x, :3] = stitch
        elif c.name.startswith(("thigh_", "shin_")) and fn in ("north", "south") and w >= 6:
            _fill_rgba(out, 0, 0, 1, h, r[0])
            _fill_rgba(out, w - 1, 0, w, h, r[0])
        return out

    if mat in ("boot", "boot_cuff", "boot_dark", "boot_sole"):
        r = RAMPS[mat]
        fo = 0.14 if fn == "up" else (-0.14 if fn == "down" else 0.0)
        out = _paint_blocky_clusters(
            w, h, r, seed, 3, 2 if mat != "boot_cuff" else 3,
            0.54 + bias * 1.3 + fo, 0.36,
            edge_hi=0.16, edge_lo=0.14,
        )
        if mat == "boot_sole" and fn in ("north", "south", "east", "west") and h >= 3:
            _fill_rgba(out, 0, 0, w, 1, r[-1])
            for x in range(0, w, 3):
                out[h - 1, x, :3] = r[0]
        return out

    r = RAMPS.get(mat, RAMPS["leather"])
    return _paint_blocky_clusters(w, h, r, seed, 2, 2, 0.52 + bias, 0.24, edge_hi=0.10, edge_lo=0.10)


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


def paint_aria_atlas(mb) -> np.ndarray:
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
