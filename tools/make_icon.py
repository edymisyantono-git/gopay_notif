"""Render the UChick launcher icon as PNGs for Android 6-7 launchers (API 23-25).

Android 8+ uses the adaptive icon in res/mipmap-anydpi-v26 (vector drawables). Older launchers
need bitmaps, so this script draws the same design (same coordinates as
res/drawable/ic_launcher_foreground.xml) into res/mipmap-*dpi/ic_launcher.png and
ic_launcher_round.png. Standard library only.

    python -I tools/make_icon.py
"""
import math
import os
import struct
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "..", "app", "src", "main", "res")

DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
SS = 4  # supersampling per axis

RED_TOP = (0xD7, 0x19, 0x19)
RED_BOTTOM = (0x8B, 0x0D, 0x0D)
BLACK = (0x4E, 0x3F, 0x0C)
GOLD_RING = (0xF7, 0x93, 0x1E)
GOLD = (0xFF, 0xD4, 0x3B)

# Design space is the adaptive-icon 108 unit canvas; the legacy icon shows the middle 72 units.
VIEW_MIN, VIEW_SIZE = 18.0, 72.0

SPEAKER = [(37, 48), (44, 48), (53, 40), (53, 68), (44, 60), (37, 60)]
# (chord x, top y, bottom y, radius): arcs bulging to the right, as in the vector path.
WAVES = [(58, 49, 59, 7), (62, 44, 64, 13), (66, 39, 69, 19)]
WAVE_W = 3.5
DISC_R = 30.0
RING_W = 2.5


def in_polygon(x, y, pts):
    inside = False
    j = len(pts) - 1
    for i in range(len(pts)):
        xi, yi = pts[i]
        xj, yj = pts[j]
        if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / (yj - yi) + xi:
            inside = not inside
        j = i
    return inside


def on_wave(x, y, wave):
    cx_chord, y1, y2, r = wave
    half = (y2 - y1) / 2.0
    cy = (y1 + y2) / 2.0
    cx = cx_chord - math.sqrt(r * r - half * half)
    hw = WAVE_W / 2.0
    if x >= cx_chord and abs(math.hypot(x - cx, y - cy) - r) <= hw:
        return True
    return math.hypot(x - cx_chord, y - y1) <= hw or math.hypot(x - cx_chord, y - y2) <= hw


def in_rounded_square(x, y, lo, hi, rad):
    if x < lo or x > hi or y < lo or y > hi:
        return False
    nx = min(max(x, lo + rad), hi - rad)
    ny = min(max(y, lo + rad), hi - rad)
    return math.hypot(x - nx, y - ny) <= rad


def sample(x, y, round_icon):
    """Colour (r, g, b, a) at design-space point (x, y)."""
    if round_icon:
        if math.hypot(x - 54, y - 54) > 35.0:
            return (0, 0, 0, 0)
    elif not in_rounded_square(x, y, 20.0, 88.0, 11.0):
        return (0, 0, 0, 0)
    d = math.hypot(x - 54, y - 54)
    if in_polygon(x, y, SPEAKER) or any(on_wave(x, y, w) for w in WAVES):
        return GOLD + (255,)
    if abs(d - DISC_R) <= RING_W / 2.0:
        return GOLD_RING + (255,)
    if d < DISC_R:
        return BLACK + (255,)
    t = min(max((y - 18.0) / 72.0, 0.0), 1.0)
    return tuple(int(a + (b - a) * t) for a, b in zip(RED_TOP, RED_BOTTOM)) + (255,)


def render(size, round_icon):
    rows = []
    step = VIEW_SIZE / size
    for py in range(size):
        row = bytearray([0])  # PNG filter: none
        for px in range(size):
            acc = [0.0, 0.0, 0.0, 0.0]
            for sy in range(SS):
                for sx in range(SS):
                    x = VIEW_MIN + (px + (sx + 0.5) / SS) * step
                    y = VIEW_MIN + (py + (sy + 0.5) / SS) * step
                    r, g, b, a = sample(x, y, round_icon)
                    acc[0] += r * a
                    acc[1] += g * a
                    acc[2] += b * a
                    acc[3] += a
            n = SS * SS
            alpha = acc[3] / n
            if acc[3] > 0:
                row += bytes([round(acc[0] / acc[3]), round(acc[1] / acc[3]), round(acc[2] / acc[3]), round(alpha)])
            else:
                row += bytes([0, 0, 0, 0])
        rows.append(bytes(row))
    return png(size, size, b"".join(rows))


def png(w, h, raw):
    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)  # 8-bit RGBA
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")


def main():
    for name, size in DENSITIES.items():
        folder = os.path.join(RES, "mipmap-" + name)
        os.makedirs(folder, exist_ok=True)
        for fname, round_icon in (("ic_launcher.png", False), ("ic_launcher_round.png", True)):
            path = os.path.join(folder, fname)
            with open(path, "wb") as f:
                f.write(render(size, round_icon))
            print("wrote", os.path.relpath(path, os.path.join(HERE, "..")), size, "px")


if __name__ == "__main__":
    main()
