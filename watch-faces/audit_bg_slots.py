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

def _collect_zones(el, ox, oy, out):
    if el.tag == "Group":
        ox += float(el.get("x", 0))
        oy += float(el.get("y", 0))
    if el.tag == "ComplicationSlot":
        sx = ox + float(el.get("x", 0))
        sy = oy + float(el.get("y", 0))
        sw = float(el.get("width", 0))
        sh = float(el.get("height", 0))
        oval = el.find("BoundingOval")
        box = el.find("BoundingBox")
        rbox = el.find("BoundingRoundBox")
        arc = el.find("BoundingArc")
        if oval is not None:
            out.append(("oval", (sx + float(oval.get("x", 0)), sy + float(oval.get("y", 0)),
                                 float(oval.get("width", sw)), float(oval.get("height", sh)))))
        elif box is not None:
            out.append(("box", (sx + float(box.get("x", 0)), sy + float(box.get("y", 0)),
                                float(box.get("width", sw)), float(box.get("height", sh)))))
        elif rbox is not None:
            out.append(("box", (sx + float(rbox.get("x", 0)), sy + float(rbox.get("y", 0)),
                                float(rbox.get("width", sw)), float(rbox.get("height", sh)))))
        elif arc is not None:
            aw = float(arc.get("width", 0))
            ah = float(arc.get("height", aw))
            cw = arc.get("direction", "CLOCKWISE") != "COUNTER_CLOCKWISE"
            out.append(("arc", (sx + float(arc.get("centerX", 0)), sy + float(arc.get("centerY", 0)),
                                aw, ah, float(arc.get("thickness", 10)),
                                float(arc.get("startAngle", 0)), float(arc.get("endAngle", 360)), cw)))
        return
    for ch in el:
        _collect_zones(ch, ox, oy, out)


def zones(slug):
    root = ET.parse(os.path.join(ROOT, slug, "src/main/res/raw/watchface.xml")).getroot()
    out = []
    _collect_zones(root, 0.0, 0.0, out)
    return out


def lum(px):
    # Composite RGBA over black so transparent pixels with nonzero RGB don't read as lit.
    a = px[3] if len(px) >= 4 else 255
    return (px[0] * 299 + px[1] * 587 + px[2] * 114) * a / 255000.0


def main():
    fails, checked = [], 0
    slugs = sorted(d for d in os.listdir(ROOT)
                   if os.path.exists(os.path.join(ROOT, d, "src/main/res/drawable/bg.png"))
                   and os.path.exists(os.path.join(ROOT, d, "src/main/res/raw/watchface.xml")))
    for slug in slugs:
        img = Image.open(os.path.join(ROOT, slug, "src/main/res/drawable/bg.png")).convert("RGBA")
        px = img.load(); W, H = img.size

        def samp(X, Y):
            ix = min(max(int(round(X)), 0), W - 1)
            iy = min(max(int(round(Y)), 0), H - 1)
            return lum(px[ix, iy])

        for kind, g in zones(slug):
            checked += 1
            if kind == "oval":
                x, y, w, h = g
                if w < 20 or h < 20: continue
                cx, cy, rx, ry = x + w / 2, y + h / 2, w / 2, h / 2
                steps, n = [], 180
                for i in range(n):
                    a = 2 * math.pi * i / n
                    ca, sa = math.cos(a), math.sin(a)
                    steps.append(abs(samp(cx + ca * rx * 0.97, cy + sa * ry * 0.97)
                                     - samp(cx + ca * rx * 1.03, cy + sa * ry * 1.03)))
                strong = sum(1 for s in steps if s > 24) / n
                mean = sum(steps) / n
                # A disc outline: most of the perimeter steps at once.
                if strong > 0.55 and mean > 18:
                    fails.append(f"{slug}: {kind} zone ({x:.0f},{y:.0f},{w:.0f}x{h:.0f}) disc outline "
                                 f"(perimeter step {strong:.0%} of angles, mean {mean:.0f})")
            elif kind == "box":
                x, y, w, h = g
                if w < 20 or h < 20: continue
                # Sample inward vs outward along all four edges of the box perimeter.
                d = max(1.5, min(w, h) * 0.04)
                steps = []
                n_h = max(16, int(round(w / 4)))
                n_v = max(16, int(round(h / 4)))
                for i in range(n_h):
                    t = (i + 0.5) / n_h
                    bx = x + t * w
                    steps.append(abs(samp(bx, y + d) - samp(bx, y - d)))
                    steps.append(abs(samp(bx, y + h - d) - samp(bx, y + h + d)))
                for i in range(n_v):
                    t = (i + 0.5) / n_v
                    by = y + t * h
                    steps.append(abs(samp(x + d, by) - samp(x - d, by)))
                    steps.append(abs(samp(x + w - d, by) - samp(x + w + d, by)))
                strong = sum(1 for s in steps if s > 24) / len(steps)
                mean = sum(steps) / len(steps)
                if strong > 0.55 and mean > 18:
                    fails.append(f"{slug}: {kind} zone ({x:.0f},{y:.0f},{w:.0f}x{h:.0f}) box outline "
                                 f"(perimeter step {strong:.0%} of samples, mean {mean:.0f})")
            else:
                cx, cy, w, h, thick, a0, a1, cw = g
                rx, ry = w / 2 - thick / 2, h / 2 - thick / 2
                if rx <= 0 or ry <= 0: continue
                a_start, a_end = (a0, a1) if cw else (a1, a0)
                if abs(a_end - a_start) >= 359.9:
                    continue  # full-circle tracker: no outside span to compare
                span = (a_end - a_start) % 360.0
                if span < 0.01 or span > 300.0:
                    continue  # near-full or degenerate tracker: no outside span to compare
                a_lo = a_start
                a_hi = a_start + span

                def black_frac(lo, hi):
                    cnt = tot = 0
                    a = lo
                    while a < hi:
                        rad = math.radians(a - 90)
                        X = int(round(cx + rx * math.cos(rad)))
                        Y = int(round(cy + ry * math.sin(rad)))
                        if 0 <= X < W and 0 <= Y < H:
                            tot += 1
                            if lum(px[X, Y]) < 8: cnt += 1
                        a += 2
                    return cnt / max(tot, 1)

                inside = black_frac(a_lo, a_hi)
                outside = black_frac(a_hi + 6, a_lo + 360 - 6)
                if inside > 0.92 and outside < 0.75:
                    fails.append(f"{slug}: arc zone ({a0:.0f}-{a1:.0f} r{rx:.0f}) wiped band "
                                 f"(black {inside:.0%} inside vs {outside:.0%} outside span)")
    print(f"checked {checked} slot zones across {len(slugs)} faces")
    if fails:
        print("\n".join(fails)); return 1
    print("OK: no disc outlines / wiped arc bands in any slot zone")
    return 0

if __name__ == "__main__":
    sys.exit(main())
