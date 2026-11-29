"""Harmonised dock glyph sizes ("proportional logo normalisation"), from a TV screenshot.

Usage (repo root):
    adb shell screencap -p /sdcard/s.png && adb pull /sdcard/s.png rest.png   # Home, dock at rest
    python -P scripts/icons/dock_metrics.py rest.png [current sizes as w,h dp ...]

Measures each resting glyph's aspect ratio r = w/h and ink density d = filled/(w*h), then:
    k = clamp((d_mean / d) ** 0.35, 0.85, 1.08)       # solid logos smaller, open ones bigger
    w = B * sqrt(r) * k,  h = B / sqrt(r) * k         # same bounding area for every logo
with B chosen so the average height is 15 dp. Circles get +4 % by eye. Paste the result into
IconDatabase.glyphSize. (Dock order in the screenshot must match NAMES.)
"""
import math
import sys

from PIL import Image

NAMES = ["NUVIO", "SPOTIFY", "YOUTUBE", "MOVE", "PLAYSTATION", "SETTINGS"]
CROP = (430, 30, 850, 90)  # dock area at 1280x720
TARGET_H = 15.0


def measure(png: str):
    im = Image.open(png).convert("L").crop(CROP)
    px, (w, h) = im.load(), im.size
    cols = [any(px[x, y] > 40 for y in range(h)) for x in range(w)]
    runs, start = [], None
    for x, on in enumerate(cols + [False]):
        if on and start is None:
            start = x
        if not on and start is not None:
            if runs and start - runs[-1][1] < 4:
                runs[-1] = (runs[-1][0], x)
            else:
                runs.append((start, x))
            start = None
    out = []
    for a, b in runs:
        ys = [y for y in range(h) if any(px[x, y] > 40 for x in range(a, b))]
        y0, y1 = min(ys), max(ys) + 1
        ink = sum(min(px[x, y], 191) / 191 for x in range(a, b) for y in range(y0, y1))
        out.append(((b - a) / (y1 - y0), ink / ((b - a) * (y1 - y0))))
    return out


def main():
    m = measure(sys.argv[1])
    d_mean = sum(d for _, d in m) / len(m)
    raw = [(math.sqrt(r) * k, k / math.sqrt(r)) for r, d in m for k in [min(1.08, max(0.85, (d_mean / d) ** 0.35))]]
    b = TARGET_H / (sum(h for _, h in raw) / len(raw))
    for name, (r, d), (w, h) in zip(NAMES, m, raw):
        print(f"{name:12s} ratio {r:4.2f} density {d:4.2f}  ->  DpSize({w * b:.1f}.dp, {h * b:.1f}.dp)")


if __name__ == "__main__":
    main()
