#!/usr/bin/env python3
"""Edge audit: no painted disc outline may sit inside a slot zone in bg.png.

For every ComplicationSlot oval/box zone in each face's watchface.xml,
sample bg.png along the zone boundary: a painted (or cleared) disc shows
up as a strong, uniform radial step all around the perimeter, whereas
dial art continuing through the zone (rim arcs, ticks, gradients)
crosses the boundary only at isolated angles.  Arc (BoundingArc) zones
are checked for a wiped band: the fraction of the band that is pure
black while the same radius just outside the slot's angular span is
not.  Prints one line per failing zone; exit 1 if any fail.
"""
import math, os, sys
import xml.etree.ElementTree as ET
from PIL import Image

ROOT = os.path.dirname(os.path.abspath(__file__))

def zones(slug):
    root = ET.parse(os.path.join(ROOT, slug, "src/main/res/raw/watchface.xml")).getroot()
    out = []
    for s in root.iter("ComplicationSlot"):
        sx, sy = float(s.get("x", 0)), float(s.get("y", 0))
        oval, box, arc = s.find("BoundingOval"), s.find("BoundingBox"), s.find("BoundingArc")
        if oval is not None:
            out.append(("oval", (sx + float(oval.get("x", 0)), sy + float(oval.get("y", 0)),
                                 float(oval.get("width", 0)), float(oval.get("height", 0)))))
        elif box is not None:
            out.append(("box", (sx + float(box.get("x", 0)), sy + float(box.get("y", 0)),
                                float(box.get("width", 0)), float(box.get("height", 0)))))
        elif arc is not None:
            out.append(("arc", (sx + float(arc.get("centerX", 0)), sy + float(arc.get("centerY", 0)),
                                float(arc.get("width", 0)), float(arc.get("thickness", 10)),
                                float(arc.get("startAngle", 0)), float(arc.get("endAngle", 360)))))
    return out

def lum(px):
    return (px[0] * 299 + px[1] * 587 + px[2] * 114) / 1000.0

def main():
    fails, checked = [], 0
    slugs = sorted(d for d in os.listdir(ROOT)
                   if os.path.exists(os.path.join(ROOT, d, "src/main/res/drawable/bg.png"))
                   and os.path.exists(os.path.join(ROOT, d, "src/main/res/raw/watchface.xml")))
    for slug in slugs:
        img = Image.open(os.path.join(ROOT, slug, "src/main/res/drawable/bg.png")).convert("RGBA")
        px = img.load(); W, H = img.size
        for kind, g in zones(slug):
            checked += 1
            if kind in ("oval", "box"):
                x, y, w, h = g
                if w < 20 or h < 20: continue
                cx, cy, rx, ry = x + w / 2, y + h / 2, w / 2, h / 2
                steps, n = [], 180
                for i in range(n):
                    a = 2 * math.pi * i / n
                    ca, sa = math.cos(a), math.sin(a)
                    def at(r):
                        X, Y = int(cx + ca * rx * r), int(cy + sa * ry * r)
                        return lum(px[min(max(X, 0), W - 1), min(max(Y, 0), H - 1)])
                    steps.append(abs(at(0.97) - at(1.03)))
                strong = sum(1 for s in steps if s > 24) / n
                mean = sum(steps) / n
                # A disc outline: most of the perimeter steps at once.
                if strong > 0.55 and mean > 18:
                    fails.append(f"{slug}: {kind} zone ({x:.0f},{y:.0f},{w:.0f}x{h:.0f}) disc outline "
                                 f"(perimeter step {strong:.0%} of angles, mean {mean:.0f})")
            else:
                cx, cy, w, thick, a0, a1 = g
                r = w / 2 - thick / 2
                def black_frac(a_lo, a_hi):
                    cnt = tot = 0
                    a = a_lo
                    while a < a_hi:
                        rad = math.radians(a - 90)
                        X, Y = int(cx + r * math.cos(rad)), int(cy + r * math.sin(rad))
                        if 0 <= X < W and 0 <= Y < H:
                            tot += 1
                            if lum(px[X, Y]) < 8: cnt += 1
                        a += 2
                    return cnt / max(tot, 1)
                if (a1 - a0) % 360 > 300: continue  # near-full tracker: no outside span to compare
                inside = black_frac(a0, a1)
                outside = black_frac(a1 + 6, a0 + 360 - 6)
                if inside > 0.92 and outside < 0.75:
                    fails.append(f"{slug}: arc zone ({a0:.0f}-{a1:.0f} r{r:.0f}) wiped band "
                                 f"(black {inside:.0%} inside vs {outside:.0%} outside span)")
    print(f"checked {checked} slot zones across {len(slugs)} faces")
    if fails:
        print("\n".join(fails)); return 1
    print("OK: no disc outlines / wiped arc bands in any slot zone")
    return 0

if __name__ == "__main__":
    sys.exit(main())
