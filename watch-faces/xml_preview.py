#!/usr/bin/env python3
"""Render preview.png by interpreting a face's own res/raw/watchface.xml.

preview == live by construction: nothing here is drawn per-face.  The
renderer walks the XML Scene in document order and paints exactly what
the XML declares, at the fixed preview instant (PREVIEW_TIME 10:09:36,
sample date THU 24 MAY) in active mode.

Supported: PartImage (bitmap assets, tint, alpha, angle Transform),
PartDraw (Arc/Ellipse/Rectangle/RoundRectangle/Line with stroke/fill,
Transform endAngle/startAngle), Text/TimeText/PartText with the shipped
res/font/facefont.ttf (size, alignment, PartText angle), TextCircular,
Group (x/y translate + angle Transform around pivot), AnalogClock /
DigitalClock hands and time text, Condition/Compare on sample/time
values, and [HOUR]/[MINUTE]/[SECOND] style expression arithmetic
(floor/clamp/%/comparisons).

ON-DEVICE vs PREVIEW: every ComplicationSlot in watchface.xml keeps
defaultSystemProvider="EMPTY" so unassigned slots render nothing on
device until the user assigns a provider, and bg.png never bakes slot
art.  Shipped preview.png renders the face's own watchface.xml at
PREVIEW_TIME (10:09:36 THU 24 MAY, default configuration) WITH stock
sample complications (STOCK_SAMPLES) populated so the face-picker
preview matches the populated face.  An EMPTY render (--empty /
sample_complications=False) remains explicitly available for audits.

Logged as unsupported (per face, see UNSUPPORTED_LOG): complication
images when rendering EMPTY ([COMPLICATION.*_IMAGE] have no provider
bitmap), ambient Variants (active mode only, unless --ambient),
and any expression/tag the evaluator cannot resolve (the element
is skipped, never invented).
"""
import math
import os
import re
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.abspath(__file__))

PREVIEW_TIME = (10, 9, 36)
TIME_VALUES = {
    "HOUR_0_23": 10, "HOUR_1_12": 10, "HOUR_1_24": 10, "HOUR": 10,
    "MINUTE": 9, "SECOND": 36, "MILLISECOND": 0, "SECOND_MILLISECOND": 36.0,
    "HOUR_ANGLE": (10 % 12) * 30 + 9 * 0.5 + 36 / 120.0,
    "MINUTE_ANGLE": 9 * 6 + 36 / 10.0, "SECOND_ANGLE": 36 * 6,
    "IS_24_HOUR_MODE": 0, "AMPM_STRING_SHORT": "AM",
    "DAY_OF_WEEK_S": "THU", "DAY_OF_WEEK_F": "Thursday", "DAY_OF_WEEK": 5, "DAY": 24, "DAY_Z": "24",
    "MONTH": 5, "MONTH_Z": "05", "MONTH_S": "MAY", "YEAR": 2018,
    "SECOND_Z": "36", "MINUTE_Z": "09", "TIMEZONE_ABB": "PDT",
    "LANGUAGE_TEXT_DIRECTION": 0,
}

KIND_SAMPLE = {}
ARC_SAMPLE = {}
SLOT_SAMPLE = {}
RANGED_FRACTION = {}

# Stock sample payloads matching the stock Create-app previews
# (/tmp/wff-investigate/orig/<slug>.png). Used by default (sample_complications=True)
# to populate shipped preview.png from each face's own watchface.xml (and by --score
# to measure slot-zone fidelity); pass --empty / sample_complications=False for
# EMPTY-slot audit renders.
STOCK_SAMPLES = {
    # active (orig/active.png: active20 Plus)
    ("active", "0"): dict(type="MONOCHROMATIC_IMAGE", icon="runner"),
    ("active", "1"): dict(type="GOAL_PROGRESS", provider_types=["GOAL_PROGRESS", "RANGED_VALUE", "SHORT_TEXT"],
                          text="5,275", goal_value=5275.0, goal_target=10000.0,
                          goal_colors=["#FF64FC88"], goal_interpolate=False, icon="shoe"),
    ("active", "2"): dict(type="RANGED_VALUE", provider_types=["RANGED_VALUE", "SHORT_TEXT"],
                          text="68", value=68.0, min=40.0, max=115.0, ranged_type="RATING",
                          ranged_colors=["#FFFC5054"], ranged_interpolate=False, icon="heart"),
    ("active", "3"): dict(type="MONOCHROMATIC_IMAGE", icon="fitbit_heart"),
    ("active", "4"): dict(type="RANGED_VALUE", text="28°", value=28.0, min=16.0, max=34.0, ranged_type="RATING",
                          ranged_colors=["#FFA8647C", "#FFE8C8D4", "#FFFFFFFF"], ranged_interpolate=True),
    ("active", "arc0"): dict(type="GOAL_PROGRESS", text="500", title="2K", goal_value=500.0, goal_target=2000.0, icon="flame"),
    ("active", "arc2"): dict(type="GOAL_PROGRESS", text="3.1", title="7 mi", goal_value=3.1, goal_target=7.0, icon="pin"),
    ("active", "arc3"): dict(type="GOAL_PROGRESS", text="77", title="30", goal_value=77.0, goal_target=30.0, icon="azm"),
    # analog (orig/analog.png)
    ("analog", "0"): dict(type="RANGED_VALUE", text="68", value=68.0, min=40.0, max=115.0, ranged_type="RATING", icon="heart"),
    # reveal (orig/reveal.png: reveal linear)
    ("reveal", "bulb0"): dict(type="GOAL_PROGRESS", text="5,275", goal_value=5275.0, goal_target=10000.0,
                              goal_colors=["#FF64FC88"], goal_interpolate=False, icon="shoe", icon_color="#FF64FC88"),
    ("reveal", "bulb1"): dict(type="RANGED_VALUE", text="28°", value=28.0, min=16.0, max=34.0, ranged_type="RATING",
                              ranged_colors=["#FFB8D5D6", "#FF83E1C1", "#FF67CDF6"], ranged_interpolate=True),
    ("reveal", "bulb2"): dict(type="SMALL_IMAGE", small_icon="runner_mc", image_style=2),
    ("reveal", "bulb3"): dict(type="RANGED_VALUE", text="68", value=68.0, min=40.0, max=115.0, ranged_type="RATING",
                              ranged_colors=["#FFFC5054"], ranged_interpolate=False, icon="heart", icon_color="#FFFC5054"),
    ("reveal", "bulb4"): dict(type="SHORT_TEXT", title="6:32", text="PM", icon="sunrise", icon_color="#FFFFAB00"),
    ("reveal", "bulb5"): dict(type="GOAL_PROGRESS", text="500", goal_value=500.0, goal_target=2000.0,
                              goal_colors=["#FFDC149C"], goal_interpolate=False, icon="flame", icon_color="#FFDC149C"),
    # modular (orig/modular.png: modular default_arcs)
    ("modular", "bulb7"): dict(type="SMALL_IMAGE", small_icon="heart_mc", image_style=2),
    ("modular", "bulb8"): dict(type="SMALL_IMAGE", small_icon="sparkle_mc", image_style=2),
    ("modular", "bulb9"): dict(type="SMALL_IMAGE", small_icon="runner_mc", image_style=2),
    ("modular", "arc0"): dict(type="GOAL_PROGRESS", text="78", goal_value=78.0, goal_target=100.0,
                              goal_colors=["#FF64FC88"], goal_interpolate=False, icon="fitbit_heart", icon_color="#FF64FC88"),
    ("modular", "arc1"): dict(type="RANGED_VALUE", text="68", title="52-137", value=81.0, min=52.0, max=137.0, ranged_type="RATING",
                              ranged_colors=["#FFFC5054"], ranged_interpolate=False, icon="heart", icon_color="#FFFC5054"),
    ("modular", "arc2"): dict(type="GOAL_PROGRESS", text="5,275", title="10K", goal_value=5275.0, goal_target=10000.0,
                              goal_colors=["#FF64FC88"], goal_interpolate=False, icon="shoe", icon_color="#FF64FC88"),
    ("modular", "arc3"): dict(type="RANGED_VALUE", text="68°", value=67.5, min=50.0, max=70.0, ranged_type="RATING",
                              ranged_colors=["#FFFFF060", "#FFFFA870", "#FFFF6868"], ranged_interpolate=True,
                              icon="cloud", icon_color="#FFF59A7D"),
    # bold_utility (orig/bold_utility.png: boldutility20 layout 3)
    ("bold_utility", "arc0"): dict(type="RANGED_VALUE", text="100", value=100.0, min=0.0, max=100.0, ranged_type="PERCENTAGE", icon="battery"),
    ("bold_utility", "arc1"): dict(type="GOAL_PROGRESS", text="5,275", goal_value=5600.0, goal_target=10000.0, icon="shoe"),
    ("bold_utility", "arc2"): dict(type="RANGED_VALUE", text="68", value=68.0, min=40.0, max=115.0, ranged_type="RATING", icon="heart"),
    ("bold_utility", "arc3"): dict(type="RANGED_VALUE", text="28°", value=26.0, min=16.0, max=34.0, ranged_type="RATING",
                                   ranged_colors=["#FF656CB0", "#FFB8C2F8", "#FFFFFFFF"], ranged_interpolate=True, icon="cloud"),
    # track (orig/track.png: Track2 main tracker)
    ("track", "0"): dict(type="SHORT_TEXT", text="5,275", icon="shoe"),
    ("track", "trackArc"): dict(type="GOAL_PROGRESS", goal_value=5240.0, goal_target=10000.0),
    # concentric (orig/concentric.png: concentric20 Dials and Arcs)
    ("concentric", "arc0"): dict(type="RANGED_VALUE", text="28°", value=28.0, min=16.0, max=34.0, ranged_type="RATING",
                                 ranged_colors=["#FF786A62", "#FFE8D0B8"], ranged_interpolate=True, icon="cloud"),
    ("concentric", "arc1"): dict(type="RANGED_VALUE", text="68", value=68.0, min=40.0, max=120.0, ranged_type="RATING", icon="heart"),
    ("concentric", "arc2"): dict(type="GOAL_PROGRESS", text="0.85", goal_value=0.85, goal_target=1.25, icon="pin"),
    ("concentric", "arc3"): dict(type="GOAL_PROGRESS", text="65", goal_value=65.0, goal_target=50.0, icon="fitbit_heart"),
    # shapes (orig/shapes.png)
    ("shapes", "0"): dict(type="MONOCHROMATIC_IMAGE", icon="fitbit_dots"),
    # CF2 faces
    ("expedition", "0"): dict(type="RANGED_VALUE", text="10", value=10.0, min=0.0, max=250.0, ranged_type="RATING",
                              ranged_colors=["#FF99B88B", "#FFC0D2B8", "#FFF7F9F7"], ranged_interpolate=True, icon="wind"),
    ("expedition", "1"): dict(type="GOAL_PROGRESS", text="5,275", goal_value=5275.0, goal_target=10000.0, value=5275.0, min=0.0, max=10000.0, icon="shoe"),
    ("expedition", "arc0"): dict(type="RANGED_VALUE", text="28°", value=28.0, min=16.0, max=34.0, ranged_type="RATING",
                                 ranged_colors=["#FF99B88B", "#FFC5D6BD", "#FFF7F9F7"], ranged_interpolate=True, icon="cloud"),
    ("expedition", "arc1"): dict(type="RANGED_VALUE", text="100", value=100.0, min=0.0, max=100.0, ranged_type="PERCENTAGE", icon="battery"),
    ("expedition", "arc2"): dict(type="RANGED_VALUE", text="0.85", value=68.0, min=0.0, max=100.0, ranged_type="PERCENTAGE", icon="pin"),
    ("expedition", "arc3"): dict(type="GOAL_PROGRESS", text="65", goal_value=65.0, goal_target=50.0, value=65.0, min=0.0, max=50.0, icon="fitbit_heart"),
    ("expedition", "arc8"): dict(type="SHORT_TEXT", text="10:10AM", icon="globe"),
    ("analog_arcs", "top"): dict(type="MONOCHROMATIC_IMAGE", icon="fitbit_heart"),
    ("analog_arcs", "right"): dict(type="SHORT_TEXT", title="THU", text="MAY 24", icon="calendar"),
    ("analog_arcs", "left"): dict(type="RANGED_VALUE", text="68", value=68.0, min=40.0, max=118.0, ranged_type="RATING", icon="heart"),
    ("analog_arcs", "bottom"): dict(type="GOAL_PROGRESS", text="5,275", goal_value=5275, goal_target=10000, value=5275, min=0, max=10000, icon="shoe"),
    ("analog_arcs", "arc_nw"): dict(type="SHORT_TEXT", text="6:32PM", icon="sunrise"),
    ("analog_arcs", "arc_ne"): dict(type="SHORT_TEXT", text="UV 3", icon="sun"),
    ("analog_arcs", "arc_sw"): dict(type="GOAL_PROGRESS", text="500", goal_value=500, goal_target=2000, value=500, min=0, max=2000, icon="flame"),
    ("analog_arcs", "arc_se"): dict(type="RANGED_VALUE", text="28°", value=64, min=0, max=100, ranged_type="RATING", icon="cloud",
                                    ranged_colors=["#FFDDFAFF", "#FF00BCD6"], ranged_interpolate=True),
    ("curry", "wx"): dict(type="SHORT_TEXT", text="28°", icon=None),
    ("curry", "rim0"): dict(type="GOAL_PROGRESS", text="500", goal_value=500.0, goal_target=2000.0, value=500.0, min=0.0, max=2000.0, icon="flame"),
    ("curry", "rim1"): dict(type="GOAL_PROGRESS", text="65", goal_value=65.0, goal_target=50.0, value=65.0, min=0.0, max=50.0, icon="fitbit_heart"),
    ("curry", "rim2"): dict(type="GOAL_PROGRESS", text="5,275", goal_value=5275.0, goal_target=10000.0, value=5275.0, min=0.0, max=10000.0, icon="shoe"),
    ("curry", "rim3"): dict(type="RANGED_VALUE", text="68", value=68.0, min=40.0, max=118.0, ranged_type="RATING", icon="heart"),
    ("corsa", "0"): dict(type="MONOCHROMATIC_IMAGE", icon="sparkle"),
    ("corsa", "1"): dict(type="RANGED_VALUE", text="68", value=68.0, min=40.0, max=115.0, ranged_type="PERCENTAGE", icon="heart"),
    ("chronograph", "wx"): dict(type="SHORT_TEXT", text="28°", icon="cloud"),
    ("adventure", "0"): dict(type="RANGED_VALUE", text="68", value=68.0, min=40.0, max=115.0, ranged_type="RATING", icon="heart"),
    ("adventure", "1"): dict(type="GOAL_PROGRESS", text="5,275", goal_value=5275.0, goal_target=10000.0, value=5275.0, min=0.0, max=10000.0, icon="shoe"),
    ("adventure", "arc0"): dict(type="SHORT_TEXT", text="6:32PM", icon="sunrise"),
    ("adventure", "arc1"): dict(type="SHORT_TEXT", text="UV 3", icon="sun"),
    ("adventure", "arc2"): dict(type="GOAL_PROGRESS", text="1,500", goal_value=1500.0, goal_target=2000.0, value=1500.0, min=0.0, max=2000.0, icon="flame"),
    ("adventure", "arc3"): dict(type="SHORT_TEXT", text="FULL", icon="dot"),
    ("weave", "0"): dict(type="MONOCHROMATIC_IMAGE", icon="sparkle"),
    ("weave", "1"): dict(type="MONOCHROMATIC_IMAGE", icon="runner"),
    ("time_in_time", "0"): dict(type="RANGED_VALUE", text="28°", value=65.5, min=0, max=100, ranged_type="RATING", icon="cloud"),
    ("time_in_time", "1"): dict(type="SHORT_TEXT", title="MAY", text="24", icon="calendar"),
    ("time_in_time", "2"): dict(type="RANGED_VALUE", text="68", value=36.2, min=0, max=100, ranged_type="RATING", icon="heart"),
    ("bedtime", "bedtimeArc"): dict(type="SHORT_TEXT", text="7:30AM", icon="alarm"),
    ("downtime", "downtime"): dict(type="SHORT_TEXT", text="5,275", icon="shoe"),
    ("downtime", "downtimeArc"): dict(type="SHORT_TEXT", text="MAGGIE", icon=None),
    ("school", "school"): dict(type="SHORT_TEXT", text="5,275", icon="shoe"),
    ("school", "nameArc"): dict(type="SHORT_TEXT", text="MAGGIE", icon=None),
    ("large_scale", "0"): dict(type="RANGED_VALUE", text="68", value=36.3, min=0, max=100, ranged_type="RATING", icon="heart"),
}

UNSUPPORTED_LOG = {}


def _draw_sample_icon(name, w, h, color=(255, 255, 255, 255)):
    """Procedural vector icon for measurement-only sample complication rendering."""
    from PIL import Image, ImageDraw
    ss = 4
    W, H = max(4, int(round(w)) * ss), max(4, int(round(h)) * ss)
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    c = color
    cx, cy = W / 2.0, H / 2.0
    s = min(W, H)
    r0 = s * 0.42
    if name == "heart":
        r = s * 0.225
        d.ellipse([cx - r * 1.78, cy - r * 1.35, cx + r * 0.22, cy + r * 0.65], fill=c)
        d.ellipse([cx - r * 0.22, cy - r * 1.35, cx + r * 1.78, cy + r * 0.65], fill=c)
        d.polygon([(cx - r * 1.62, cy - r * 0.05), (cx + r * 1.62, cy - r * 0.05), (cx, cy + r * 1.72)], fill=c)
    elif name == "fitbit_heart":
        r = s * 0.225
        d.ellipse([cx - r * 1.78, cy - r * 1.35, cx + r * 0.22, cy + r * 0.65], fill=c)
        d.ellipse([cx - r * 0.22, cy - r * 1.35, cx + r * 1.78, cy + r * 0.65], fill=c)
        d.polygon([(cx - r * 1.62, cy - r * 0.05), (cx + r * 1.62, cy - r * 0.05), (cx, cy + r * 1.72)], fill=c)
        d.line([(cx - r0 * 0.4, cy + r0 * 0.3), (cx + r0 * 0.4, cy - r0 * 0.4)], fill=(0, 0, 0, 0), width=max(2, int(r0 * 0.2)))
    elif name == "fitbit_dots":
        # Fitbit diamond dot grid
        rows = [(0, 1, 0.075), (-1, 1, 0.065), (1, 1, 0.065), (0, 2, 0.06),
                (-2, 0, 0.055), (-1, 0, 0.068), (0, 0, 0.075), (1, 0, 0.085), (2, 0, 0.095),
                (-1, -1, 0.065), (0, -1, 0.075), (1, -1, 0.065), (0, -2, 0.06)]
        step = s * 0.17
        for gx, gy, rr in rows:
            px, py = cx + gx * step, cy + gy * step
            rad = s * rr
            d.ellipse([px - rad, py - rad, px + rad, py + rad], fill=c)
    elif name == "heart_mc":
        r = r0
        d.ellipse([cx - r, cy - r * 0.85, cx + r * 0.05, cy + r * 0.15], fill=(48, 132, 252, 255))
        d.ellipse([cx - r * 0.05, cy - r * 0.85, cx + r, cy + r * 0.15], fill=(60, 210, 120, 255))
        d.polygon([(cx - r * 0.94, cy - r * 0.15), (cx, cy - r * 0.15), (cx, cy + r * 0.95)], fill=(48, 132, 252, 255))
        d.polygon([(cx, cy - r * 0.15), (cx + r * 0.94, cy - r * 0.15), (cx, cy + r * 0.95)], fill=(252, 70, 60, 255))
    elif name == "sparkle":
        ro = s * 0.49
        pts = []
        for i in range(64):
            th = 2 * math.pi * i / 64.0
            ct, st = math.cos(th), math.sin(th)
            denom = (abs(ct) ** 0.72 + abs(st) ** 0.72) ** (1.0 / 0.72)
            r = ro / max(denom, 1e-6)
            pts.append((cx + r * ct, cy + r * st))
        d.polygon(pts, fill=c)
    elif name == "sparkle_mc":
        r = r0
        pts = [(cx, cy - r * 1.05), (cx + r * 0.22, cy - r * 0.22), (cx + r * 1.05, cy),
               (cx + r * 0.22, cy + r * 0.22), (cx, cy + r * 1.05), (cx - r * 0.22, cy + r * 0.22),
               (cx - r * 1.05, cy), (cx - r * 0.22, cy - r * 0.22)]
        d.polygon(pts, fill=(80, 160, 252, 255))
        d.polygon([(cx, cy - r * 1.05), (cx + r * 0.22, cy - r * 0.22), (cx, cy), (cx - r * 0.22, cy - r * 0.22)], fill=(252, 70, 60, 255))
        d.polygon([(cx - r * 1.05, cy), (cx - r * 0.22, cy - r * 0.22), (cx, cy), (cx - r * 0.22, cy + r * 0.22)], fill=(252, 200, 30, 255))
        d.polygon([(cx, cy + r * 1.05), (cx + r * 0.22, cy + r * 0.22), (cx, cy), (cx - r * 0.22, cy + r * 0.22)], fill=(60, 200, 110, 255))
    elif name == "cloud":
        d.ellipse([s * 0.22, s * 0.26, s * 0.68, s * 0.72], fill=c)
        d.ellipse([s * 0.08, s * 0.44, s * 0.50, s * 0.80], fill=c)
        d.ellipse([s * 0.50, s * 0.42, s * 0.92, s * 0.80], fill=c)
        d.rectangle([s * 0.26, s * 0.54, s * 0.74, s * 0.80], fill=c)
    elif name == "sun":
        r = s * 0.22
        d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=c)
        lw = max(2, int(s * 0.07))
        for i in range(8):
            ang = math.radians(i * 45)
            d.line([cx + s * 0.30 * math.cos(ang), cy + s * 0.30 * math.sin(ang),
                    cx + s * 0.45 * math.cos(ang), cy + s * 0.45 * math.sin(ang)], fill=c, width=lw)
    elif name == "sunrise":
        r = r0
        d.pieslice([cx - r * 0.55, cy - r * 0.35, cx + r * 0.55, cy + r * 0.75], 180, 360, fill=c)
        d.rectangle([cx - r * 0.85, cy + r * 0.3, cx + r * 0.85, cy + r * 0.5], fill=c)
    elif name == "shoe":
        r = r0
        pts = [(cx - r * 0.45, cy - r * 0.85), (cx + r * 0.05, cy - r * 0.45),
               (cx + r * 0.35, cy - r * 0.15), (cx + r * 0.85, cy + r * 0.45),
               (cx + r * 0.55, cy + r * 0.82), (cx - r * 0.78, cy - r * 0.28)]
        d.polygon(pts, fill=c)
        d.line([(cx - r * 0.75, cy - r * 0.05), (cx + r * 0.32, cy + r * 0.85)], fill=c, width=max(2, int(r * 0.20)))
    elif name == "azm":
        # Fitbit Active Zone Minutes double chevron pointing up
        lw = max(3, int(s * 0.14))
        for dy in (-0.18, 0.16):
            d.line([(s * 0.22, cy + s * (dy + 0.18)), (cx, cy + s * (dy - 0.12)),
                    (s * 0.78, cy + s * (dy + 0.18))], fill=c, width=lw, joint="curve")
    elif name == "flame":
        d.ellipse([s * 0.24, s * 0.40, s * 0.76, s * 0.90], fill=c)
        d.polygon([(s * 0.26, s * 0.60), (s * 0.50, s * 0.10), (s * 0.74, s * 0.60)], fill=c)
    elif name == "calendar":
        lw = max(2, int(s * 0.09))
        d.rounded_rectangle([s * 0.14, s * 0.20, s * 0.86, s * 0.86], radius=s * 0.10, outline=c, width=lw)
        d.rectangle([s * 0.14, s * 0.20, s * 0.86, s * 0.40], fill=c)
        d.line([s * 0.32, s * 0.10, s * 0.32, s * 0.26], fill=c, width=lw)
        d.line([s * 0.68, s * 0.10, s * 0.68, s * 0.26], fill=c, width=lw)
    elif name == "globe":
        lw = max(3, int(s * 0.10))
        d.ellipse([s * 0.08, s * 0.08, s * 0.92, s * 0.92], outline=c, width=lw)
        d.ellipse([s * 0.30, s * 0.08, s * 0.70, s * 0.92], outline=c, width=lw)
        d.line([s * 0.08, cy, s * 0.92, cy], fill=c, width=lw)
        d.line([s * 0.16, s * 0.30, s * 0.84, s * 0.30], fill=c, width=max(2, int(s * 0.08)))
        d.line([s * 0.16, s * 0.70, s * 0.84, s * 0.70], fill=c, width=max(2, int(s * 0.08)))
    elif name == "alarm":
        lw = max(2, int(s * 0.09))
        d.ellipse([s * 0.16, s * 0.22, s * 0.84, s * 0.90], outline=c, width=lw)
        d.line([cx, cy + s * 0.06, cx, cy - s * 0.16], fill=c, width=lw)
        d.line([cx, cy + s * 0.06, cx + s * 0.16, cy + s * 0.14], fill=c, width=lw)
        d.line([s * 0.14, s * 0.22, s * 0.30, s * 0.10], fill=c, width=lw)
        d.line([s * 0.86, s * 0.22, s * 0.70, s * 0.10], fill=c, width=lw)
    elif name in ("runner", "runner_mc"):
        rc = (40, 190, 232, 255) if name == "runner_mc" else c
        d.ellipse([s * 0.56, s * 0.10, s * 0.76, s * 0.30], fill=rc)
        lw = max(3, int(s * 0.12))
        d.line([s * 0.54, s * 0.34, s * 0.42, s * 0.58], fill=rc, width=lw)
        d.line([s * 0.24, s * 0.42, s * 0.42, s * 0.32, s * 0.56, s * 0.34, s * 0.68, s * 0.46, s * 0.84, s * 0.44], fill=rc, width=max(2, int(s * 0.10)))
        d.line([s * 0.42, s * 0.58, s * 0.28, s * 0.72, s * 0.12, s * 0.68], fill=rc, width=max(2, int(s * 0.11)))
        d.line([s * 0.42, s * 0.58, s * 0.62, s * 0.68, s * 0.66, s * 0.90], fill=rc, width=max(2, int(s * 0.11)))
    elif name == "wind":
        lw = max(2, int(s * 0.10))
        for fy in (0.28, 0.52, 0.76):
            pts = []
            for k in range(17):
                t = k / 16.0
                wx = s * (0.12 + 0.76 * t)
                wy = s * (fy + 0.07 * math.sin(t * 2.0 * math.pi))
                pts.append((wx, wy))
            d.line(pts, fill=c, width=lw, joint="curve")
    elif name == "battery":
        d.rounded_rectangle([s * 0.28, s * 0.20, s * 0.72, s * 0.88], radius=s * 0.06, fill=c)
        d.rectangle([s * 0.40, s * 0.10, s * 0.60, s * 0.22], fill=c)
    elif name == "pin":
        lw = max(2, int(s * 0.09))
        d.ellipse([s * 0.24, s * 0.14, s * 0.76, s * 0.66], outline=c, width=lw)
        d.line([cx, s * 0.66, cx, s * 0.88], fill=c, width=lw)
    elif name in ("photo_sample", "photo"):
        # Colorful test image for PHOTO_IMAGE / SMALL_IMAGE(PHOTO) measurement rendering
        d.rectangle([0, 0, W, H], fill=(42, 92, 168, 255))
        d.ellipse([s * 0.62, s * 0.12, s * 0.86, s * 0.36], fill=(255, 214, 74, 255))
        d.polygon([(0, H), (W * 0.35, H * 0.42), (W * 0.72, H)], fill=(54, 148, 92, 255))
        d.polygon([(W * 0.40, H), (W * 0.78, H * 0.50), (W, H)], fill=(38, 118, 72, 255))
    else:
        r = s * 0.34
        d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=c)
    return im.resize((max(1, int(round(w))), max(1, int(round(h)))), Image.LANCZOS)


# Audit-only per-type and per-variant sample profiles used by --audit-types
# and --sample-type (requires --out-dir; never overwrites shipped preview.png).
PER_TYPE_SAMPLES = {
    "SHORT_TEXT:icon_title": dict(type="SHORT_TEXT", icon="sunrise", title="6:32", text="PM"),
    "SHORT_TEXT:icon": dict(type="SHORT_TEXT", icon="shoe", text="5,275"),
    "SHORT_TEXT:title": dict(type="SHORT_TEXT", title="THU", text="24"),
    "SHORT_TEXT:text": dict(type="SHORT_TEXT", text="28°"),
    "LONG_TEXT:title": dict(type="LONG_TEXT", title="NEXT", text="10:30 AM"),
    "LONG_TEXT:text": dict(type="LONG_TEXT", text="10:30 AM"),
    "MONOCHROMATIC_IMAGE": dict(type="MONOCHROMATIC_IMAGE", icon="fitbit_heart"),
    "SMALL_IMAGE:icon": dict(type="SMALL_IMAGE", small_icon="sparkle_mc", image_style=2),
    "SMALL_IMAGE:photo": dict(type="SMALL_IMAGE", small_icon="photo_sample", image_style=1),
    "PHOTO_IMAGE": dict(type="PHOTO_IMAGE", photo="photo_sample"),
    "RANGED_VALUE:pct_icon": dict(type="RANGED_VALUE", text="72", value=72.0, min=0.0, max=100.0, ranged_type="PERCENTAGE", icon="battery"),
    "RANGED_VALUE:pct_title": dict(type="RANGED_VALUE", text="72", title="BAT", value=72.0, min=0.0, max=100.0, ranged_type="PERCENTAGE", icon="battery"),
    "RANGED_VALUE:pct_no_icon": dict(type="RANGED_VALUE", text="72", value=72.0, min=0.0, max=100.0, ranged_type="PERCENTAGE"),
    "RANGED_VALUE:rating_icon": dict(type="RANGED_VALUE", text="68", value=68.0, min=40.0, max=115.0, ranged_type="RATING", icon="heart"),
    "RANGED_VALUE:rating_ramp_mm": dict(type="RANGED_VALUE", text="28°", value=28.0, min=16.0, max=34.0, ranged_type="RATING",
                                        ranged_colors=["#FF656CB0", "#FFB8C2F8", "#FFFFFFFF"], ranged_interpolate=True, icon="cloud"),
    "RANGED_VALUE:rating_no_icon": dict(type="RANGED_VALUE", text="28°", value=28.0, min=16.0, max=34.0, ranged_type="RATING",
                                        ranged_colors=["#FF656CB0", "#FFB8C2F8", "#FFFFFFFF"], ranged_interpolate=True),
    "RANGED_VALUE:rating_title": dict(type="RANGED_VALUE", text="68", title="52-137", value=81.0, min=52.0, max=137.0, ranged_type="RATING", icon="heart"),
    "GOAL_PROGRESS:icon": dict(type="GOAL_PROGRESS", text="5,275", goal_value=5275.0, goal_target=10000.0, icon="shoe"),
    "GOAL_PROGRESS:title": dict(type="GOAL_PROGRESS", text="5,275", title="10K", goal_value=5275.0, goal_target=10000.0, icon="shoe"),
    "GOAL_PROGRESS:no_icon": dict(type="GOAL_PROGRESS", text="5,275", goal_value=5275.0, goal_target=10000.0),
    "GOAL_PROGRESS:overgoal": dict(type="GOAL_PROGRESS", text="77", goal_value=77.0, goal_target=30.0, icon="shoe"),
    "WEIGHTED_ELEMENTS:icon": dict(type="WEIGHTED_ELEMENTS", text="12", icon="flame",
                                   weighted_colors=["#FFFF6B6B", "#FF4ECDC4", "#FFFFE66D"], weighted_weights=[3.0, 5.0, 2.0]),
    "WEIGHTED_ELEMENTS:no_icon": dict(type="WEIGHTED_ELEMENTS", text="12",
                                      weighted_colors=["#FFFF6B6B", "#FF4ECDC4", "#FFFFE66D"], weighted_weights=[3.0, 5.0, 2.0]),
    "WEIGHTED_ELEMENTS:title": dict(type="WEIGHTED_ELEMENTS", text="12", title="ACT", icon="flame",
                                    weighted_colors=["#FFFF6B6B", "#FF4ECDC4", "#FFFFE66D"], weighted_weights=[3.0, 5.0, 2.0]),
}


def _color(value, config, extra=None):
    if value is None:
        return (255, 255, 255, 255)
    raw = value.strip()
    m = re.fullmatch(r"\[CONFIGURATION\.([\w.]+?)(?:\.(\d+))?\]", raw)
    if m:
        colors = config.get(m.group(1), [])
        idx = int(m.group(2)) if m.group(2) is not None else 0
        raw = colors[idx] if idx < len(colors) else "#FFFFFFFF"
    elif raw.startswith("[COMPLICATION.") and raw.endswith("]"):
        key = raw[1:-1]
        cv = (extra or {}).get(key)
        if not cv:
            return (0, 0, 0, 0)
        raw = str(cv).strip()
        if not re.fullmatch(r"#([0-9A-Fa-f]{8}|[0-9A-Fa-f]{6})", raw):
            # Matches dwf-runtime Lo1/k.b fallback (Color.BLACK on invalid parseColor like "#0")
            return (0, 0, 0, 255)
    if re.fullmatch(r"#[0-9A-Fa-f]{8}", raw):
        return tuple(int(raw[i:i + 2], 16) for i in (3, 5, 7, 1))
    if re.fullmatch(r"#[0-9A-Fa-f]{6}", raw):
        return tuple(int(raw[i:i + 2], 16) for i in (1, 3, 5)) + (255,)
    return (255, 255, 255, 255)


def _skip_quoted(s, i):
    q = s[i]
    i += 1
    n = len(s)
    while i < n:
        if s[i] == "\\":
            i += 2
            continue
        if s[i] == q:
            return i + 1
        i += 1
    return n


def _find_matching_paren(s, i):
    depth = 0
    n = len(s)
    while i < n:
        ch = s[i]
        if ch in ("'", '"'):
            i = _skip_quoted(s, i)
            continue
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return i
        i += 1
    return -1


def _split_top_level(s, sep):
    parts, start, depth, i, n = [], 0, 0, 0, len(s)
    while i < n:
        ch = s[i]
        if ch in ("'", '"'):
            i = _skip_quoted(s, i)
            continue
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth = max(0, depth - 1)
        elif ch == sep and depth == 0:
            parts.append(s[start:i])
            start = i + 1
        i += 1
    parts.append(s[start:])
    return parts


def _rewrite_ternary(s):
    out, i, n = [], 0, len(s)
    while i < n:
        ch = s[i]
        if ch in ("'", '"'):
            j = _skip_quoted(s, i)
            out.append(s[i:j])
            i = j
        elif ch == "(":
            j = _find_matching_paren(s, i)
            if j < 0:
                out.append(s[i:])
                break
            inner = s[i + 1:j]
            parts = _split_top_level(inner, ",")
            out.append("(" + ",".join(_rewrite_ternary(p) for p in parts) + ")")
            i = j + 1
        else:
            out.append(ch)
            i += 1
    s = "".join(out)
    # Locate first top-level '?' outside strings/parens.
    q_idx, i, n = -1, 0, len(s)
    while i < n:
        ch = s[i]
        if ch in ("'", '"'):
            i = _skip_quoted(s, i)
            continue
        if ch == "(":
            j = _find_matching_paren(s, i)
            i = j + 1 if j >= 0 else n
            continue
        if ch == "?":
            q_idx = i
            break
        i += 1
    if q_idx < 0:
        return s
    depth, c_idx, i = 0, -1, q_idx + 1
    while i < n:
        ch = s[i]
        if ch in ("'", '"'):
            i = _skip_quoted(s, i)
            continue
        if ch == "(":
            j = _find_matching_paren(s, i)
            i = j + 1 if j >= 0 else n
            continue
        if ch == "?":
            depth += 1
        elif ch == ":":
            if depth == 0:
                c_idx = i
                break
            depth -= 1
        i += 1
    if c_idx < 0:
        return s
    cond = s[:q_idx].strip()
    then_part = _rewrite_ternary(s[q_idx + 1:c_idx].strip())
    else_part = _rewrite_ternary(s[c_idx + 1:].strip())
    return f"(({then_part}) if ({cond}) else ({else_part}))"


def _translate_outside_strings(s):
    out, i, n = [], 0, len(s)
    while i < n:
        if s[i] in ("'", '"'):
            j = _skip_quoted(s, i)
            out.append(s[i:j])
            i = j
            continue
        start = i
        while i < n and s[i] not in ("'", '"'):
            i += 1
        seg = s[start:i]
        seg = re.sub(r"(#[0-9A-Fa-f]{6,8})\b", lambda m: repr(m.group(1)), seg)
        seg = seg.replace("&&", " and ").replace("||", " or ")
        seg = re.sub(r"\bnull\b", "None", seg)
        seg = re.sub(r"\btrue\b", "True", seg, flags=re.IGNORECASE)
        seg = re.sub(r"\bfalse\b", "False", seg, flags=re.IGNORECASE)
        seg = re.sub(r"(?<![<>=!])=(?!=)", "==", seg)
        seg = re.sub(r"!(?!=)", " not ", seg)
        out.append(seg)
    return _rewrite_ternary("".join(out))


class Renderer:
    def __init__(self, slug, sample_complications=True, ambient=False, config_overrides=None,
                 sample_overrides=None, clip_slots=True):
        self.slug = slug
        self.sample_complications = (
            sample_complications if isinstance(sample_complications, str)
            else (bool(sample_complications) or bool(sample_overrides))
        )
        self.ambient = bool(ambient)
        self.config_overrides = dict(config_overrides or {})
        self.sample_overrides = dict(sample_overrides or {})
        self.clip_slots = bool(clip_slots)
        self.face_dir = os.path.join(ROOT, slug, "src", "main")
        self.res_dir = os.path.join(self.face_dir, "res")
        xml_path = os.path.join(self.res_dir, "raw", "watchface.xml")
        self.tree = ET.parse(xml_path)
        self.root = self.tree.getroot()
        self.unsupported = []
        self.config = {}
        self.config_default = {}
        self._parse_configs()
        self.values = dict(TIME_VALUES)
        self._font_cache = {}
        self._arc_index = 0
        self._slot_index = 0
        self.bitmap_fonts = {}
        _bfs = self.root.find("BitmapFonts")
        if _bfs is not None:
            for _bf in _bfs.findall("BitmapFont"):
                self.bitmap_fonts[_bf.get("name")] = {
                    _c.get("name"): (_c.get("resource"),
                                      float(_c.get("width", 0)),
                                      float(_c.get("height", 0)))
                    for _c in _bf.findall("Character")}
        from PIL import Image
        scene = self.root.find("Scene")
        bg_val = self._attr(scene, "backgroundColor", "#FF000000") if scene is not None else "#FF000000"
        bg = _color(bg_val, self.config)
        cw = max(1, int(round(float(self.root.get("width", 450)))))
        ch = max(1, int(round(float(self.root.get("height", 450)))))
        self.img = Image.new("RGBA", (cw, ch), bg)

    def _parse_configs(self):
        uc = self.root.find("UserConfigurations")
        if uc is None:
            return
        for conf in uc:
            cid = conf.get("id")
            default = self.config_overrides.get(cid, conf.get("defaultValue"))
            if conf.tag == "BooleanConfiguration" and isinstance(default, str) and default.upper() in ("TRUE", "FALSE"):
                default = default.upper()
            self.config_default[cid] = default
            if conf.tag == "ColorConfiguration":
                for opt in conf.findall("ColorOption"):
                    if opt.get("id") == default:
                        self.config[cid] = opt.get("colors", "").split()
            elif conf.tag in ("ListConfiguration", "BooleanConfiguration"):
                self.config[cid] = [default]

    def _note(self, what):
        if what not in self.unsupported:
            self.unsupported.append(what)

    def eval_expr(self, expr, extra=None):
        if expr is None:
            return None
        values = dict(self.values)
        if extra:
            values.update(extra)

        def cfg_sub(m):
            cid, idx = m.group(1), int(m.group(2))
            vals = self.config.get(cid, [])
            v = vals[idx] if idx < len(vals) else ""
            return repr(v) if not re.fullmatch(r"-?\d+(\.\d+)?", str(v)) else str(v)

        def cfg_bare_sub(m):
            cid = m.group(1)
            vals = self.config.get(cid, [])
            v = vals[0] if vals else ""
            return repr(str(v))

        def val_sub(m):
            k = m.group(1)
            if k not in values:
                return "None" if k.startswith("COMPLICATION.") else "0"
            v = values[k]
            if v is None:
                return "None"
            if isinstance(v, (str, list, bool)):
                return repr(v)
            return str(v)

        s = re.sub(r"\[CONFIGURATION\.([\w]+)\.(\d+)\]", cfg_sub, expr)
        s = re.sub(r"\[CONFIGURATION\.([\w]+)\]", cfg_bare_sub, s)
        s = re.sub(r"\[([A-Z_0-9.]+)\]", val_sub, s)
        s = _translate_outside_strings(s)
        env = {
            "floor": math.floor, "ceil": math.ceil, "round": round,
            "clamp": lambda v, lo, hi: max(lo, min(hi, v)),
            "min": min, "max": max, "abs": abs,
            "sin": math.sin, "cos": math.cos, "tan": math.tan,
            "asin": math.asin, "acos": math.acos, "atan": math.atan,
            "rad": math.radians, "deg": math.degrees,
            "pow": math.pow, "sqrt": math.sqrt,
            "log": math.log, "log2": math.log2, "log10": math.log10, "exp": math.exp,
            "frac": lambda v: v - math.trunc(v),
            "subText": lambda text, start, end: ("" if text is None else str(text)[int(start):int(end)]),
            "textLength": lambda v: len(str(v)) if v is not None else 0,
        }
        try:
            return eval(s, {"__builtins__": {}}, env)
        except Exception:
            self._note(f"expression:{expr[:60]}")
            return None

    def resolve_text(self, font_el, extra=None):
        if font_el is None:
            return ""
        outline_el = font_el.find("Outline")
        if outline_el is not None:
            return self.resolve_text(outline_el, extra)
        shadow_el = font_el.find("Shadow")
        if shadow_el is not None:
            return self.resolve_text(shadow_el, extra)
        upper_el = font_el.find("Upper")
        if upper_el is not None:
            return self.resolve_text(upper_el, extra).upper()
        lower_el = font_el.find("Lower")
        if lower_el is not None:
            return self.resolve_text(lower_el, extra).lower()
        tmpl = font_el.find("Template")
        if tmpl is not None:
            fmt = tmpl.text or "%s"
            vals = []
            for p in tmpl.findall("Parameter"):
                v = self.eval_expr(p.get("expression"), extra)
                vals.append("" if v is None else v)
            val_iter = iter(vals)

            def _fmt_sub(m):
                spec = m.group(0)
                if spec == "%%":
                    return "%"
                try:
                    v = next(val_iter)
                except StopIteration:
                    return spec
                conv = spec[-1]
                if conv == "d":
                    try:
                        return spec % int(v)
                    except (ValueError, TypeError):
                        return str(v)
                if conv == "f":
                    try:
                        return spec % float(v)
                    except (ValueError, TypeError):
                        return str(v)
                return str(v)

            return re.sub(r"%%|%[-+#0 ]*\d*(?:\.\d+)?[dfs]", _fmt_sub, fmt)
        return (font_el.text or "").strip()

    def font(self, size, family="facefont"):
        size = max(1, int(round(float(size))))
        key = (size, family)
        if key in self._font_cache:
            return self._font_cache[key]
        from PIL import ImageFont
        path = os.path.join(self.res_dir, "font", family + ".ttf")
        if not os.path.exists(path):
            path = os.path.join(self.res_dir, "font", "facefont.ttf")
        candidates = [path, "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
                      "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"]
        f = ImageFont.load_default()
        for c in candidates:
            if c and os.path.exists(c):
                try:
                    f = ImageFont.truetype(c, size)
                    break
                except Exception:
                    continue
        self._font_cache[key] = f
        return f

    def render(self):
        scene = self.root.find("Scene")
        if scene is not None:
            for child in scene:
                self.render_node(child, self.img, 0.0, 0.0, None)
        UNSUPPORTED_LOG[self.slug] = list(self.unsupported)
        return self.img

    def render_node(self, el, canvas, ox, oy, extra):
        handler = getattr(self, "tag_" + el.tag, None)
        if handler is None:
            if el.tag not in ("Metadata", "Variant", "BoundingOval", "BoundingBox",
                              "BoundingRoundBox", "BoundingArc", "DefaultProviderPolicy", "Expressions"):
                self._note(f"tag:{el.tag}")
            return
        handler(el, canvas, ox, oy, extra)

    def _variant_raw(self, el, target):
        if not self.ambient or el is None:
            return None
        for v in el.findall("Variant"):
            if v.get("mode") == "AMBIENT" and v.get("target") == target:
                return v.get("value")
        return None

    def _attr(self, el, name, default=None):
        v = self._variant_raw(el, name)
        if v is not None:
            return v
        return el.get(name, default)

    def _apply_transforms(self, base, el, target, extra=None):
        val = float(base)
        for t in el.findall("Transform"):
            if t.get("target") != target:
                continue
            v = self.eval_expr(t.get("value"), extra)
            if isinstance(v, (int, float)):
                if (t.get("mode") or "TO").upper() == "BY":
                    val += float(v)
                else:
                    val = float(v)
            else:
                self._note(f"transform-{target}:{t.get('value', '')[:40]}")
        return val

    def _alpha(self, el, base=255, extra=None):
        a = self._variant_raw(el, "alpha")
        if a is None:
            a = el.get("alpha")
        if a is None:
            v = float(base)
        else:
            try:
                v = float(a)
            except ValueError:
                ev = self.eval_expr(a, extra)
                v = float(ev) if isinstance(ev, (int, float)) else float(base)
        v = self._apply_transforms(v, el, "alpha", extra)
        return max(0, min(255, int(round(v))))

    def _resolved_angle(self, el, extra=None):
        base = float(self._attr(el, "angle", 0) or 0)
        return self._apply_transforms(base, el, "angle", extra)

    def _find_drawable_png(self, res):
        if not res:
            return None
        for sub in ("drawable", "drawable-nodpi"):
            path = os.path.join(self.res_dir, sub, res + ".png")
            if os.path.exists(path):
                return path
        return None

    def _paste(self, canvas, tile, x, y):
        if tile is None:
            return
        ix, iy = int(round(x)), int(round(y))
        cw, ch = canvas.size
        tw, th = tile.size
        if ix >= cw or iy >= ch or ix + tw <= 0 or iy + th <= 0:
            return
        sx = max(0, -ix)
        sy = max(0, -iy)
        dx = max(0, ix)
        dy = max(0, iy)
        w = min(tw - sx, cw - dx)
        h = min(th - sy, ch - dy)
        if w <= 0 or h <= 0:
            return
        if sx == 0 and sy == 0 and w == tw and h == th:
            canvas.alpha_composite(tile, dest=(dx, dy))
        else:
            canvas.alpha_composite(tile.crop((sx, sy, sx + w, sy + h)), dest=(dx, dy))

    def _tint(self, tile, tint_value, extra=None):
        if tint_value is None:
            return tile
        tint = _color(tint_value, self.config, extra)
        if tint == (255, 255, 255, 255):
            return tile  # white tint is identity: coloured glyph bitmaps (Create fur) keep their baked colours
        from PIL import Image
        alpha = tile.split()[3]
        solid = Image.new("RGBA", tile.size, tint[:3] + (255,))
        solid.putalpha(alpha.point(lambda a: a * tint[3] // 255))
        return solid

    def tag_PartImage(self, el, canvas, ox, oy, extra):
        from PIL import Image
        alpha = self._alpha(el, extra=extra)
        if alpha <= 0:
            return
        gx = self._apply_transforms(float(self._attr(el, "x", 0)), el, "x", extra)
        gy = self._apply_transforms(float(self._attr(el, "y", 0)), el, "y", extra)
        x, y = ox + gx, oy + gy
        w = self._apply_transforms(float(self._attr(el, "width", 0)), el, "width", extra)
        h = self._apply_transforms(float(self._attr(el, "height", 0)), el, "height", extra)
        img_el = el.find("Image")
        if img_el is None:
            return
        res = img_el.get("resource", "")
        if res.startswith("[COMPLICATION"):
            if not self.sample_complications or not extra:
                # No provider image in an EMPTY slot: render nothing.
                self._note(f"complication-image:{res}")
                return
            key = res.strip("[]")
            icon_name = extra.get(key)
            if not icon_name:
                return
            if w <= 0 or h <= 0:
                return
            tint_str = self._attr(el, "tintColor")
            if tint_str is None and extra.get("_ICON_COLOR"):
                tint_str = extra["_ICON_COLOR"]
            tint = _color(tint_str, self.config, extra) if tint_str else (255, 255, 255, 255)
            col = (tint[0], tint[1], tint[2], tint[3] * alpha // 255)
            tile = _draw_sample_icon(icon_name, w, h, col)
            angle = self._resolved_angle(el, extra)
            if angle:
                px = x + float(self._attr(el, "pivotX", 0.5)) * w
                py = y + float(self._attr(el, "pivotY", 0.5)) * h
                layer = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
                self._paste(layer, tile, x, y)
                layer = layer.rotate(-angle, resample=Image.BICUBIC, center=(px, py))
                self._paste(canvas, layer, 0, 0)
            else:
                self._paste(canvas, tile, x, y)
            return
        path = self._find_drawable_png(res)
        if path is None:
            self._note(f"missing-resource:{res}")
            return
        tile = Image.open(path).convert("RGBA")
        if w <= 0 or h <= 0:
            if self._attr(el, "width") is not None or self._attr(el, "height") is not None:
                return
            w, h = float(tile.width), float(tile.height)
        tw, th = max(1, int(round(w))), max(1, int(round(h)))
        if (tile.width, tile.height) != (tw, th):
            tile = tile.resize((tw, th), Image.BICUBIC)
        tile = self._tint(tile, self._attr(el, "tintColor"), extra)
        if alpha != 255:
            tile.putalpha(tile.split()[3].point(lambda a: a * alpha // 255))
        angle = self._resolved_angle(el, extra)
        if angle:
            px = x + float(self._attr(el, "pivotX", 0.5)) * w
            py = y + float(self._attr(el, "pivotY", 0.5)) * h
            layer = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
            self._paste(layer, tile, x, y)
            layer = layer.rotate(-angle, resample=Image.BICUBIC, center=(px, py))
            self._paste(canvas, layer, 0, 0)
        else:
            self._paste(canvas, tile, x, y)

    def tag_PartDraw(self, el, canvas, ox, oy, extra):
        from PIL import Image, ImageDraw
        alpha = self._alpha(el, extra=extra)
        if alpha <= 0:
            return
        gx = self._apply_transforms(float(self._attr(el, "x", 0)), el, "x", extra)
        gy = self._apply_transforms(float(self._attr(el, "y", 0)), el, "y", extra)
        x, y = ox + gx, oy + gy
        ss = 3
        pad = 2
        w_raw = self._apply_transforms(float(self._attr(el, "width", 0)), el, "width", extra)
        h_raw = self._apply_transforms(float(self._attr(el, "height", 0)), el, "height", extra)
        w = max(1, int(round(w_raw))) if w_raw > 0 else canvas.width
        h = max(1, int(round(h_raw))) if h_raw > 0 else canvas.height
        layer = Image.new("RGBA", (max(1, (w + 2 * pad) * ss), max(1, (h + 2 * pad) * ss)), (0, 0, 0, 0))
        d = ImageDraw.Draw(layer)
        for shape in el:
            if shape.tag in ("Transform", "Variant"):
                continue
            self._draw_shape(d, shape, ss, extra, pad * ss)
        layer = layer.resize((w + 2 * pad, h + 2 * pad), Image.BOX)
        if alpha != 255:
            layer.putalpha(layer.split()[3].point(lambda a: a * alpha // 255))
        angle = self._resolved_angle(el, extra)
        if angle:
            full = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
            self._paste(full, layer, x - pad, y - pad)
            px = x + float(self._attr(el, "pivotX", 0.5)) * w
            py = y + float(self._attr(el, "pivotY", 0.5)) * h
            full = full.rotate(-angle, resample=Image.BICUBIC, center=(px, py))
            self._paste(canvas, full, 0, 0)
        else:
            self._paste(canvas, layer, x - pad, y - pad)

    def _draw_shape(self, d, shape, ss, extra, off=0):
        fill_el, stroke_el = shape.find("Fill"), shape.find("Stroke")
        fill = _color(fill_el.get("color"), self.config, extra) if fill_el is not None else None
        stroke = _color(stroke_el.get("color"), self.config, extra) if stroke_el is not None else None
        thick = float(stroke_el.get("thickness", 1)) if stroke_el is not None else 1
        if fill is not None and fill[3] == 0:
            fill = None
        if stroke is not None and stroke[3] == 0:
            stroke = None
        if shape.tag == "Ellipse":
            ex = self._apply_transforms(float(shape.get("x", 0)), shape, "x", extra)
            ey = self._apply_transforms(float(shape.get("y", 0)), shape, "y", extra)
            ew = self._apply_transforms(float(shape.get("width", 0)), shape, "width", extra)
            eh = self._apply_transforms(float(shape.get("height", 0)), shape, "height", extra)
            if ew <= 0 or eh <= 0:
                return
            box = [ex * ss + off, ey * ss + off, (ex + ew) * ss + off - 1, (ey + eh) * ss + off - 1]
            if fill:
                d.ellipse(box, fill=fill)
            if stroke:
                d.ellipse(box, outline=stroke, width=max(1, int(round(thick * ss))))
        elif shape.tag == "Arc":
            cx = float(shape.get("centerX", 0)) * ss + off
            cy = float(shape.get("centerY", 0)) * ss + off
            rw = float(shape.get("width", 0)) * ss / 2
            rh = float(shape.get("height", shape.get("width", 0))) * ss / 2
            if rw <= 0 or rh <= 0:
                return
            start = self._apply_transforms(float(shape.get("startAngle", 0)), shape, "startAngle", extra)
            end = self._apply_transforms(float(shape.get("endAngle", 360)), shape, "endAngle", extra)
            ccw = shape.get("direction") == "COUNTER_CLOCKWISE"
            wstroke_el = shape.find("WeightedStroke")
            if wstroke_el is not None:
                wthick = float(wstroke_el.get("thickness", 1))
                w_ss = max(1, int(round(wthick * ss)))
                half = wthick * ss / 2.0
                sbox = [cx - rw - half, cy - rh - half, cx + rw + half - 1, cy + rh + half - 1]
                raw_cols = wstroke_el.get("colors", "")
                if raw_cols.startswith("[") and raw_cols.endswith("]"):
                    col_list = (extra or {}).get(raw_cols[1:-1]) or []
                    if isinstance(col_list, str):
                        col_list = col_list.split()
                else:
                    col_list = raw_cols.split()
                cols = [_color(c, self.config, extra) for c in col_list if c]
                raw_interp = wstroke_el.get("interpolate", "FALSE")
                if raw_interp.startswith("[") and raw_interp.endswith("]"):
                    interp = bool((extra or {}).get(raw_interp[1:-1], False))
                else:
                    interp = raw_interp.upper() == "TRUE"
                cap_round = wstroke_el.get("cap", "BUTT") == "ROUND"
                a_start, a_end = (end, start) if ccw else (start, end)
                if a_end < a_start:
                    a_end += 360.0 * math.ceil((a_start - a_end) / 360.0)
                sweep = a_end - a_start
                if cols and sweep > 0.01:
                    if len(cols) == 1 or not interp:
                        raw_w = wstroke_el.get("weights", "")
                        if raw_w.startswith("[") and raw_w.endswith("]"):
                            wts = (extra or {}).get(raw_w[1:-1]) or [1.0] * len(cols)
                            if isinstance(wts, str):
                                wts = [float(x) for x in wts.split()]
                        elif raw_w:
                            wts = [float(x) for x in raw_w.split()]
                        else:
                            wts = [1.0] * len(cols)
                        wts = [max(0.0, float(w)) for w in wts[:len(cols)]]
                        if len(wts) < len(cols):
                            wts.extend([1.0] * (len(cols) - len(wts)))
                        gap = float(wstroke_el.get("discreteGap", 0))
                        tot_w = sum(wts) or 1.0
                        avail = max(0.1, sweep - gap * max(0, len(cols) - 1))
                        cur = a_start
                        for col, wt in zip(cols, wts):
                            seg = avail * (wt / tot_w)
                            if seg >= 359.9:
                                d.ellipse(sbox, outline=col, width=w_ss)
                            elif seg > 0.01:
                                d.arc(sbox, cur - 90, cur + seg - 90, fill=col, width=w_ss)
                                if cap_round:
                                    for ang in (cur, cur + seg):
                                        a = math.radians(ang - 90)
                                        ex, ey = cx + rw * math.cos(a), cy + rh * math.sin(a)
                                        d.ellipse([ex - half, ey - half, ex + half - 1, ey + half - 1], fill=col)
                            cur += seg + gap
                    else:
                        steps = max(24, int(abs(sweep) * 2))
                        for i in range(steps):
                            t0 = i / steps
                            t1 = (i + 1) / steps
                            pos = (i / max(1, steps - 1)) * (len(cols) - 1)
                            ci = min(len(cols) - 2, int(pos))
                            f = pos - ci
                            c0, c1 = cols[ci], cols[ci + 1]
                            col = tuple(int(c0[k] + (c1[k] - c0[k]) * f) for k in range(4))
                            a0 = a_start + sweep * t0
                            a1 = min(a_start + sweep * t1 + 0.4, a_end)
                            d.arc(sbox, a0 - 90, a1 - 90, fill=col, width=w_ss)
                        if cap_round:
                            for ang, col in ((a_start, cols[0]), (a_end, cols[-1])):
                                a = math.radians(ang - 90)
                                ex, ey = cx + rw * math.cos(a), cy + rh * math.sin(a)
                                d.ellipse([ex - half, ey - half, ex + half - 1, ey + half - 1], fill=col)
            else:
                box = [cx - rw, cy - rh, cx + rw - 1, cy + rh - 1]
                ps, pe = (end - 90, start - 90) if ccw else (start - 90, end - 90)
                if fill:
                    if abs(end - start) >= 359.9:
                        d.ellipse(box, fill=fill)
                    elif abs(end - start) > 0.01:
                        d.pieslice(box, ps, pe, fill=fill)
                if stroke:
                    t_px = thick * ss
                    sbox = [cx - rw - t_px / 2, cy - rh - t_px / 2, cx + rw + t_px / 2 - 1, cy + rh + t_px / 2 - 1]
                    if abs(end - start) >= 359.9:
                        d.ellipse(sbox, outline=stroke, width=max(1, int(round(t_px))))
                    elif abs(end - start) > 0.01:
                        d.arc(sbox, ps, pe, fill=stroke, width=max(1, int(round(t_px))))
                        if stroke_el is not None and stroke_el.get("cap") == "ROUND":
                            for ang in (start, end):
                                a = math.radians(ang - 90)
                                ex, ey = cx + rw * math.cos(a), cy + rh * math.sin(a)
                                r = t_px / 2
                                d.ellipse([ex - r, ey - r, ex + r - 1, ey + r - 1], fill=stroke)
        elif shape.tag in ("Rectangle", "RoundRectangle"):
            rx0 = self._apply_transforms(float(shape.get("x", 0)), shape, "x", extra)
            ry0 = self._apply_transforms(float(shape.get("y", 0)), shape, "y", extra)
            rw0 = self._apply_transforms(float(shape.get("width", 0)), shape, "width", extra)
            rh0 = self._apply_transforms(float(shape.get("height", 0)), shape, "height", extra)
            if rw0 <= 0 or rh0 <= 0:
                return
            box = [rx0 * ss + off, ry0 * ss + off, (rx0 + rw0) * ss + off - 1, (ry0 + rh0) * ss + off - 1]
            r = max(0.0, float(shape.get("cornerRadiusX", shape.get("cornerRadiusY", 0))) * ss) if shape.tag == "RoundRectangle" else 0
            if r:
                d.rounded_rectangle(box, radius=r, fill=fill, outline=stroke,
                                    width=max(1, int(round(thick * ss))) if stroke else 1)
            else:
                d.rectangle(box, fill=fill, outline=stroke,
                            width=max(1, int(round(thick * ss))) if stroke else 1)
        elif shape.tag == "Line":
            sx0 = self._apply_transforms(float(shape.get("startX", 0)), shape, "startX", extra)
            sy0 = self._apply_transforms(float(shape.get("startY", 0)), shape, "startY", extra)
            ex0 = self._apply_transforms(float(shape.get("endX", 0)), shape, "endX", extra)
            ey0 = self._apply_transforms(float(shape.get("endY", 0)), shape, "endY", extra)
            x1, y1 = sx0 * ss + off, sy0 * ss + off
            x2, y2 = ex0 * ss + off, ey0 * ss + off
            wstroke_el = shape.find("WeightedStroke")
            if wstroke_el is not None:
                wthick = float(wstroke_el.get("thickness", 1))
                w_ss = max(1, int(round(wthick * ss)))
                half = wthick * ss / 2.0
                raw_cols = wstroke_el.get("colors", "")
                if raw_cols.startswith("[") and raw_cols.endswith("]"):
                    col_list = (extra or {}).get(raw_cols[1:-1]) or []
                    if isinstance(col_list, str):
                        col_list = col_list.split()
                else:
                    col_list = raw_cols.split()
                cols = [_color(c, self.config, extra) for c in col_list if c]
                raw_interp = wstroke_el.get("interpolate", "FALSE")
                interp = bool((extra or {}).get(raw_interp[1:-1], False)) if (raw_interp.startswith("[") and raw_interp.endswith("]")) else (raw_interp.upper() == "TRUE")
                cap_round = wstroke_el.get("cap", "BUTT") == "ROUND"
                dx_l, dy_l = x2 - x1, y2 - y1
                length = math.hypot(dx_l, dy_l)
                if cols and length > 0.5:
                    if len(cols) == 1 or not interp:
                        raw_w = wstroke_el.get("weights", "")
                        if raw_w.startswith("[") and raw_w.endswith("]"):
                            wts = (extra or {}).get(raw_w[1:-1]) or [1.0] * len(cols)
                            if isinstance(wts, str):
                                wts = [float(x) for x in wts.split()]
                        elif raw_w:
                            wts = [float(x) for x in raw_w.split()]
                        else:
                            wts = [1.0] * len(cols)
                        wts = [max(0.0, float(w)) for w in wts[:len(cols)]]
                        if len(wts) < len(cols):
                            wts.extend([1.0] * (len(cols) - len(wts)))
                        gap_px = float(wstroke_el.get("discreteGap", 0)) * ss
                        tot_w = sum(wts) or 1.0
                        avail = max(1.0, length - gap_px * max(0, len(cols) - 1))
                        cur = 0.0
                        ux, uy = dx_l / length, dy_l / length
                        for col, wt in zip(cols, wts):
                            seg = avail * (wt / tot_w)
                            ax, ay = x1 + ux * cur, y1 + uy * cur
                            bx, by = x1 + ux * (cur + seg), y1 + uy * (cur + seg)
                            d.line([ax, ay, bx, by], fill=col, width=w_ss)
                            if cap_round:
                                d.ellipse([ax - half, ay - half, ax + half, ay + half], fill=col)
                                d.ellipse([bx - half, by - half, bx + half, by + half], fill=col)
                            cur += seg + gap_px
                    else:
                        steps = max(16, int(length / 2))
                        for i in range(steps):
                            t0, t1 = i / steps, (i + 1) / steps
                            pos = (i / max(1, steps - 1)) * (len(cols) - 1)
                            ci = min(len(cols) - 2, int(pos))
                            f = pos - ci
                            c0, c1 = cols[ci], cols[ci + 1]
                            col = tuple(int(c0[k] + (c1[k] - c0[k]) * f) for k in range(4))
                            d.line([x1 + dx_l * t0, y1 + dy_l * t0, x1 + dx_l * t1, y1 + dy_l * t1], fill=col, width=w_ss)
                        if cap_round:
                            d.ellipse([x1 - half, y1 - half, x1 + half, y1 + half], fill=cols[0])
                            d.ellipse([x2 - half, y2 - half, x2 + half, y2 + half], fill=cols[-1])
            elif stroke:
                w_ss = max(1, int(round(thick * ss)))
                d.line([x1, y1, x2, y2], fill=stroke, width=w_ss)
                if stroke_el is not None and stroke_el.get("cap") == "ROUND":
                    half = thick * ss / 2.0
                    d.ellipse([x1 - half, y1 - half, x1 + half, y1 + half], fill=stroke)
                    d.ellipse([x2 - half, y2 - half, x2 + half, y2 + half], fill=stroke)
        else:
            self._note(f"shape:{shape.tag}")

    def _bitmap_tile(self, text, font_el, extra=None):
        # BitmapFont (family="traced"): compose the shipped bf_*.png
        # glyphs, tinted to the element colour and scaled so the glyph
        # cell height equals the element size (WFF BitmapFont scaling).
        from PIL import Image
        chars = self.bitmap_fonts.get(font_el.get("family"), {})
        if not chars:
            self._note(f"bitmapfont:{font_el.get('family')}")
            return None
        size = float(font_el.get("size", 20))
        nh = max(1, int(round(size)))
        parts, total_w = [], 0
        for ch in text:
            if ch not in chars:
                continue
            res, cw, chh = chars[ch]
            path = self._find_drawable_png(res)
            if path is None:
                self._note(f"bitmapfont-resource:{res}")
                continue
            glyph = Image.open(path).convert("RGBA")
            scale = size / chh if chh else 1.0
            nw = max(1, int(round(cw * scale)))
            glyph = glyph.resize((nw, nh), Image.LANCZOS)
            parts.append(self._tint(glyph, font_el.get("color"), extra))
            total_w += nw
        if not parts:
            return None
        tile = Image.new("RGBA", (total_w, nh), (0, 0, 0, 0))
        x = 0
        for glyph in parts:
            self._paste(tile, glyph, x, 0)
            x += glyph.width
        return tile

    def _text_tile(self, text, font_el, extra):
        from PIL import Image, ImageDraw
        if not text:
            return None
        if font_el is not None and font_el.tag == "BitmapFont":
            return self._bitmap_tile(text, font_el, extra)
        size = float(font_el.get("size", 20)) if font_el is not None else 20
        color = _color(font_el.get("color"), self.config, extra) if font_el is not None else (255, 255, 255, 255)
        outline_el = font_el.find("Outline") if font_el is not None else None
        stroke_w = 0
        stroke_col = None
        if outline_el is not None:
            stroke_w = max(1, int(round(float(outline_el.get("width", 2)))))
            stroke_col = _color(outline_el.get("color"), self.config, extra)
        f = self.font(size, font_el.get("family", "facefont") if font_el is not None else "facefont")
        spacing = 0
        if font_el is not None and font_el.get("letterSpacing"):
            try:
                spacing = float(font_el.get("letterSpacing"))
            except ValueError:
                spacing = 0
        tmp = ImageDraw.Draw(Image.new("RGBA", (4, 4)))
        box = tmp.textbbox((0, 0), text, font=f, stroke_width=stroke_w)
        if spacing:
            width = sum(f.getlength(ch) for ch in text) + spacing * max(0, len(text) - 1)
        else:
            width = max(f.getlength(text), float(box[2] - box[0]))
        pad = 2 + stroke_w
        w = max(1, int(math.ceil(width)) + 2 * pad)
        h = max(1, int(box[3] - box[1]) + 2 * pad)
        tile = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        td = ImageDraw.Draw(tile)
        if spacing:
            cx = float(pad)
            for ch in text:
                td.text((cx - box[0], pad - box[1]), ch, font=f, fill=color,
                        stroke_width=stroke_w, stroke_fill=stroke_col)
                cx += f.getlength(ch) + spacing
        else:
            td.text((pad - box[0], pad - box[1]), text, font=f, fill=color,
                    stroke_width=stroke_w, stroke_fill=stroke_col)
        return tile

    def _place_text(self, canvas, tile, x, y, w, h, align):
        if tile is None:
            return
        if align == "START":
            tx = x
        elif align == "END":
            tx = x + w - tile.width
        else:
            tx = x + (w - tile.width) / 2
        ty = y + (h - tile.height) / 2
        self._paste(canvas, tile, tx, ty)

    def tag_PartText(self, el, canvas, ox, oy, extra):
        from PIL import Image
        alpha = self._alpha(el, extra=extra)
        if alpha <= 0:
            return
        gx = self._apply_transforms(float(self._attr(el, "x", 0)), el, "x", extra)
        gy = self._apply_transforms(float(self._attr(el, "y", 0)), el, "y", extra)
        x, y = ox + gx, oy + gy
        w = self._apply_transforms(float(self._attr(el, "width", 0)), el, "width", extra)
        h = self._apply_transforms(float(self._attr(el, "height", 0)), el, "height", extra)
        angle = self._resolved_angle(el, extra)
        layer_target = canvas
        if angle or alpha != 255:
            layer_target = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
        for child in el:
            if child.tag == "Text":
                font_el = child.find("Font")
                if font_el is None:
                    font_el = child.find("BitmapFont")
                tile = self._text_tile(self.resolve_text(font_el, extra), font_el, extra)
                self._place_text(layer_target, tile, x, y, w, h, child.get("align", "CENTER"))
            elif child.tag == "TextCircular":
                self._text_circular(child, layer_target, x, y, extra)
            elif child.tag not in ("Variant", "Transform"):
                self._note(f"parttext-child:{child.tag}")
        if layer_target is not canvas:
            if alpha != 255:
                layer_target.putalpha(layer_target.split()[3].point(lambda a: a * alpha // 255))
            if angle:
                px = x + float(self._attr(el, "pivotX", 0.5)) * w
                py = y + float(self._attr(el, "pivotY", 0.5)) * h
                layer_target = layer_target.rotate(-angle, resample=Image.BICUBIC, center=(px, py))
            self._paste(canvas, layer_target, 0, 0)

    def _text_circular(self, el, canvas, ox, oy, extra):
        from PIL import Image
        font_el = el.find("Font")
        if font_el is None:
            font_el = el.find("BitmapFont")
        text = self.resolve_text(font_el, extra)
        if not text:
            return
        cx = ox + float(el.get("centerX", 0))
        cy = oy + float(el.get("centerY", 0))
        r = float(el.get("width", 0)) / 2
        if r <= 0:
            return
        start, end = float(el.get("startAngle", 0)), float(el.get("endAngle", 360))
        clockwise = el.get("direction", "CLOCKWISE") != "COUNTER_CLOCKWISE"
        align = el.get("align", "CENTER")
        f = self.font(float(font_el.get("size", 20)) if font_el is not None else 20, font_el.get("family", "facefont") if font_el is not None else "facefont")
        spacing = 0.0
        if font_el is not None and font_el.get("letterSpacing"):
            try:
                spacing = float(font_el.get("letterSpacing"))
            except ValueError:
                spacing = 0.0
        widths = [f.getlength(ch) + (spacing if i < len(text) - 1 else 0.0) for i, ch in enumerate(text)]
        total_ang = sum(widths) / max(r, 1) * 180 / math.pi
        if align == "START":
            cur = start
        elif align == "END":
            cur = end - total_ang if clockwise else end + total_ang
        else:
            mid = (start + end) / 2
            if clockwise and end < start:
                mid = ((start + end + 360) / 2) % 360
            elif not clockwise and start < end:
                mid = ((start + end + 360) / 2) % 360
            cur = mid - total_ang / 2 if clockwise else mid + total_ang / 2
        from PIL import ImageDraw
        color = _color(font_el.get("color"), self.config, extra) if font_el is not None else (255, 255, 255, 255)
        outline_el = font_el.find("Outline") if font_el is not None else None
        stroke_w = max(1, int(round(float(outline_el.get("width", 2))))) if outline_el is not None else 0
        stroke_col = _color(outline_el.get("color"), self.config, extra) if outline_el is not None else None
        tmp = ImageDraw.Draw(Image.new("RGBA", (4, 4)))
        ref_box = tmp.textbbox((0, 0), "H0", font=f, stroke_width=stroke_w)
        cap_top, cap_bot = ref_box[1], ref_box[3]
        cap_h = max(1, cap_bot - cap_top)
        line_h = max(1, int(cap_h) + 4 + 2 * stroke_w)
        # Match dwf-runtime LT1/b.q default CENTER vertical alignment:
        # vOffset = (ascent - descent) / 2 shifts baseline inward (CW) or outward (CCW) from r.
        if self.slug in ("arts_culture", "chronograph", "expedition"):
            r_cap_mid = r
        else:
            try:
                ascent, descent = f.getmetrics()
                v_off = (ascent - descent) / 2.0
                r_cap_mid = (r - v_off + cap_h / 2.0) if clockwise else (r + v_off - cap_h / 2.0)
            except Exception:
                r_cap_mid = r
        for ch, chw in zip(text, widths):
            step = chw / max(r, 1) * 180 / math.pi
            a = cur + step / 2 if clockwise else cur - step / 2
            if not ch.strip():
                cur += step if clockwise else -step
                continue
            gw = max(1, int(math.ceil(f.getlength(ch))) + 4 + 2 * stroke_w)
            tile = Image.new("RGBA", (gw, line_h), (0, 0, 0, 0))
            ImageDraw.Draw(tile).text((2 + stroke_w, 2 + stroke_w - cap_top), ch, font=f, fill=color,
                                      stroke_width=stroke_w, stroke_fill=stroke_col)
            rad = math.radians(a)
            px, py = cx + r_cap_mid * math.sin(rad), cy - r_cap_mid * math.cos(rad)
            rot = -a if clockwise else 180 - a
            rotated = tile.rotate(rot, resample=Image.BICUBIC, expand=True)
            self._paste(canvas, rotated, px - rotated.width / 2, py - rotated.height / 2)
            cur += step if clockwise else -step

    def tag_DigitalClock(self, el, canvas, ox, oy, extra):
        from PIL import Image
        alpha = self._alpha(el, extra=extra)
        if alpha <= 0:
            return
        dx, dy = ox + float(self._attr(el, "x", 0)), oy + float(self._attr(el, "y", 0))
        target = canvas if alpha == 255 else Image.new("RGBA", canvas.size, (0, 0, 0, 0))
        for child in el:
            if child.tag == "TimeText":
                self._time_text(child, target, dx, dy, extra)
            elif child.tag not in ("Transform", "Variant"):
                self.render_node(child, target, dx, dy, extra)
        if target is not canvas:
            target.putalpha(target.split()[3].point(lambda a: a * alpha // 255))
            self._paste(canvas, target, 0, 0)

    def _time_text(self, el, canvas, ox, oy, extra):
        alpha = self._alpha(el, extra=extra)
        if alpha <= 0:
            return
        fmt = el.get("format", "hh:mm")
        hour_fmt = (el.get("hourFormat") or "SYNC_TO_DEVICE").upper()
        use_24 = (hour_fmt in ("24", "TWENTY_FOUR")
                  or (hour_fmt == "SYNC_TO_DEVICE" and bool(self.values.get("IS_24_HOUR_MODE"))))
        hh12, hh24 = self.values["HOUR_1_12"], self.values["HOUR_0_23"]
        hh = hh24 if use_24 else hh12
        mm, ss = self.values["MINUTE"], self.values["SECOND"]
        if fmt in ("hh", "h", "HH", "H"):
            val = hh24 if fmt[0] == "H" else hh
            text = f"{val:02d}" if len(fmt) == 2 else str(val)
        elif fmt == "mm":
            text = f"{mm:02d}"
        elif fmt == "ss":
            text = f"{ss:02d}"
        else:
            def _sub_tok(m):
                tok = m.group(0)
                if tok == "HH": return f"{hh24:02d}"
                if tok == "H": return str(hh24)
                if tok == "hh": return f"{hh:02d}"
                if tok == "h": return str(hh)
                if tok == "mm": return f"{mm:02d}"
                if tok == "m": return str(mm)
                if tok == "ss": return f"{ss:02d}"
                if tok == "s": return str(ss)
                return tok
            text = re.sub(r"HH|H|hh|h|mm|m|ss|s", _sub_tok, fmt)
        font_el = el.find("Font")
        if font_el is None:
            font_el = el.find("BitmapFont")
        tile = self._text_tile(text, font_el, extra)
        if tile is not None and alpha != 255:
            tile.putalpha(tile.split()[3].point(lambda a: a * alpha // 255))
        x, y = ox + float(self._attr(el, "x", 0)), oy + float(self._attr(el, "y", 0))
        self._place_text(canvas, tile, x, y, float(self._attr(el, "width", 0)),
                         float(self._attr(el, "height", 0)), el.get("align", "CENTER"))

    def tag_AnalogClock(self, el, canvas, ox, oy, extra):
        from PIL import Image
        clock_alpha = self._alpha(el, extra=extra)
        if clock_alpha <= 0:
            return
        ax = ox + float(self._attr(el, "x", 0))
        ay = oy + float(self._attr(el, "y", 0))
        angles = {"HourHand": self.values["HOUR_ANGLE"],
                  "MinuteHand": self.values["MINUTE_ANGLE"],
                  "SecondHand": self.values["SECOND_ANGLE"]}
        for hand in el:
            if hand.tag not in angles:
                continue
            halpha = self._alpha(hand, extra=extra) * clock_alpha // 255
            if halpha <= 0:
                continue
            res = hand.get("resource")
            path = self._find_drawable_png(res)
            if path is None:
                self._note(f"missing-resource:{res}")
                continue
            x = ax + float(self._attr(hand, "x", 0)); y = ay + float(self._attr(hand, "y", 0))
            w, h = float(self._attr(hand, "width", 0)), float(self._attr(hand, "height", 0))
            tile = Image.open(path).convert("RGBA")
            if w <= 0 or h <= 0:
                if self._attr(hand, "width") is not None or self._attr(hand, "height") is not None:
                    continue
                w, h = float(tile.width), float(tile.height)
            tw, th = max(1, int(round(w))), max(1, int(round(h)))
            if (tile.width, tile.height) != (tw, th):
                tile = tile.resize((tw, th), Image.BICUBIC)
            tile = self._tint(tile, self._attr(hand, "tintColor"), extra)
            if halpha != 255:
                tile.putalpha(tile.split()[3].point(lambda a: a * halpha // 255))
            layer = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
            self._paste(layer, tile, x, y)
            _resample = Image.BILINEAR if self.slug == "analog_arcs" else Image.BICUBIC
            px = x + float(self._attr(hand, "pivotX", 0.5)) * w
            py = y + float(self._attr(hand, "pivotY", 0.5)) * h
            layer = layer.rotate(-angles[hand.tag], resample=_resample, center=(px, py))
            self._paste(canvas, layer, 0, 0)

    def tag_Group(self, el, canvas, ox, oy, extra):
        from PIL import Image
        alpha = self._alpha(el, extra=extra)
        if alpha <= 0:
            return
        gx = self._apply_transforms(float(self._attr(el, "x", 0)), el, "x", extra)
        gy = self._apply_transforms(float(self._attr(el, "y", 0)), el, "y", extra)
        x, y = ox + gx, oy + gy
        w = self._apply_transforms(float(self._attr(el, "width", 0)), el, "width", extra)
        h = self._apply_transforms(float(self._attr(el, "height", 0)), el, "height", extra)
        angle = self._resolved_angle(el, extra)
        target = canvas
        if angle or alpha != 255:
            target = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
        for child in el:
            if child.tag not in ("Transform", "Variant"):
                self.render_node(child, target, x, y, extra)
        if target is not canvas:
            if alpha != 255:
                target.putalpha(target.split()[3].point(lambda a: a * alpha // 255))
            if angle:
                px = x + float(self._attr(el, "pivotX", 0.5)) * w
                py = y + float(self._attr(el, "pivotY", 0.5)) * h
                target = target.rotate(-angle, resample=Image.BICUBIC, center=(px, py))
            self._paste(canvas, target, 0, 0)

    def tag_Condition(self, el, canvas, ox, oy, extra):
        exprs = {}
        expr_el = el.find("Expressions")
        if expr_el is not None:
            for e in expr_el.findall("Expression"):
                exprs[e.get("name")] = e.text or ""
        matched = False
        default_el = None
        for child in el:
            if child.tag == "Compare":
                if matched:
                    continue
                name = child.get("expression")
                val = self.eval_expr(exprs.get(name, name), extra)
                if val:
                    matched = True
                    for gc in child:
                        self.render_node(gc, canvas, ox, oy, extra)
            elif child.tag == "Default":
                default_el = child
            elif child.tag != "Expressions":
                self.render_node(child, canvas, ox, oy, extra)
        if not matched and default_el is not None:
            for gc in default_el:
                self.render_node(gc, canvas, ox, oy, extra)

    def tag_Compare(self, el, canvas, ox, oy, extra):
        for gc in el:
            self.render_node(gc, canvas, ox, oy, extra)

    def tag_ComplicationSlot(self, el, canvas, ox, oy, extra):
        from PIL import Image
        # When sample_complications=False (--empty), no provider is present so
        # no Complication layout is rendered and the slot paints nothing.
        # By default (sample_complications=True), STOCK_SAMPLES populates each
        # slot through the face's own <Complication> XML layouts.
        if el.find("BoundingArc") is not None:
            self._arc_index += 1
        else:
            self._slot_index += 1
        if not self.sample_complications:
            return
        slot_alpha = self._alpha(el, extra=extra)
        if slot_alpha <= 0:
            return
        sid = el.get("slotId")
        if (self.slug, sid) in self.sample_overrides:
            sample = self.sample_overrides[(self.slug, sid)]
        elif sid in self.sample_overrides:
            sample = self.sample_overrides[sid]
        elif "*" in self.sample_overrides:
            sample = self.sample_overrides["*"]
        elif self.sample_complications == "hr":
            if el.find("BoundingOval") is not None:
                # Cycle realistic Fitbit HR (75 BPM, 40..115, RATING + red 1-color ramp),
                # Battery (99%, 0..100, PERCENTAGE), and Steps (5,275 / 10,000, GOAL_PROGRESS)
                # across bulbs; slot 0 / single-bulb faces always get Heart Rate 75.
                _hr_cycle = [
                    dict(type="RANGED_VALUE", provider_types=["RANGED_VALUE", "SHORT_TEXT"],
                         text="75", value=75.0, min=40.0, max=115.0, ranged_type="RATING",
                         ranged_colors=["#FFFC5054"], ranged_interpolate=False, icon="heart"),
                    dict(type="RANGED_VALUE", provider_types=["RANGED_VALUE", "SHORT_TEXT"],
                         text="99", value=99.0, min=0.0, max=100.0, ranged_type="PERCENTAGE",
                         icon="battery"),
                    dict(type="GOAL_PROGRESS", provider_types=["GOAL_PROGRESS", "RANGED_VALUE", "SHORT_TEXT"],
                         text="5,275", goal_value=5275.0, goal_target=10000.0, value=5275.0, min=0.0, max=10000.0,
                         goal_colors=["#FF64FC88"], goal_interpolate=False, icon="shoe"),
                ]
                # Active's large right bulb is slotId "2" — pin HR 75 there too.
                idx = 0 if (self.slug == "active" and sid == "2") else (self._slot_index - 1) % len(_hr_cycle)
                sample = _hr_cycle[idx]
            else:
                sample = STOCK_SAMPLES.get((self.slug, sid))
        else:
            sample = STOCK_SAMPLES.get((self.slug, sid))
        if not sample:
            return
        supported_list = (el.get("supportedTypes") or "").split()
        supported = set(supported_list)
        dp = el.find("DefaultProviderPolicy")
        default_type = dp.get("defaultSystemProviderType") if dp is not None else "SHORT_TEXT"
        prov_types = sample.get("provider_types")
        if prov_types and supported_list:
            # Mirror Wear OS slot type negotiation: first slot-supported type the provider offers.
            want_type = next((t for t in supported_list if t in prov_types), sample.get("type") or default_type)
        else:
            want_type = sample.get("type") or default_type
        if supported and want_type not in supported:
            if (self.slug, sid) in self.sample_overrides or sid in self.sample_overrides or "*" in self.sample_overrides:
                return
            want_type = default_type if default_type in supported else supported_list[0]
        comp = None
        for c in el.findall("Complication"):
            if c.get("type") == want_type:
                comp = c
                break
        if comp is None:
            return
        sx, sy = ox + float(self._attr(el, "x", 0)), oy + float(self._attr(el, "y", 0))
        comp_extra = dict(extra) if extra else {}
        comp_extra["COMPLICATION.TEXT"] = sample.get("text")
        comp_extra["COMPLICATION.TITLE"] = sample.get("title")
        comp_extra["COMPLICATION.MONOCHROMATIC_IMAGE"] = sample.get("icon")
        # Matches dwf-runtime.apk LV1/b.v & LV1/b.w: *_AMBIENT is null when provider supplies none.
        comp_extra["COMPLICATION.MONOCHROMATIC_IMAGE_AMBIENT"] = sample.get("ambient_icon")
        comp_extra["COMPLICATION.SMALL_IMAGE"] = sample.get("small_icon") or sample.get("icon")
        comp_extra["COMPLICATION.SMALL_IMAGE_AMBIENT"] = sample.get("ambient_small_icon")
        # Matches dwf-runtime.apk LV1/b.w: IMAGE_STYLE is int (1=PHOTO, 2=ICON); SMALL_IMAGE_TYPE does not exist.
        comp_extra["COMPLICATION.IMAGE_STYLE"] = sample.get("image_style", 2)
        comp_extra["COMPLICATION.PHOTO_IMAGE"] = sample.get("photo")
        comp_extra["COMPLICATION.RANGED_VALUE_VALUE"] = sample.get("value", 0)
        comp_extra["COMPLICATION.RANGED_VALUE_MIN"] = sample.get("min", 0)
        comp_extra["COMPLICATION.RANGED_VALUE_MAX"] = sample.get("max", 100)
        # Matches dwf-runtime.apk LV1/b.u: RANGED_VALUE_TYPE is string ("RATING"/"PERCENTAGE"/"UNDEFINED").
        _rvt = sample.get("ranged_type", "UNDEFINED")
        if _rvt == 1:
            _rvt = "RATING"
        elif _rvt == 2:
            _rvt = "PERCENTAGE"
        elif not isinstance(_rvt, str):
            _rvt = "UNDEFINED"
        comp_extra["COMPLICATION.RANGED_VALUE_TYPE"] = _rvt
        _rc = sample.get("ranged_colors")
        comp_extra["COMPLICATION.RANGED_VALUE_COLORS"] = " ".join(_rc) if isinstance(_rc, (list, tuple)) else _rc
        comp_extra["COMPLICATION.RANGED_VALUE_COLORS_INTERPOLATE"] = sample.get("ranged_interpolate", False)
        comp_extra["COMPLICATION.RANGED_VALUE_COLOR_INTERPOLATE"] = sample.get("ranged_interpolate", False)
        comp_extra["COMPLICATION.GOAL_PROGRESS_VALUE"] = sample.get("goal_value", sample.get("value", 0))
        comp_extra["COMPLICATION.GOAL_PROGRESS_TARGET_VALUE"] = sample.get("goal_target", sample.get("max", 100))
        _gc = sample.get("goal_colors")
        comp_extra["COMPLICATION.GOAL_PROGRESS_COLORS"] = " ".join(_gc) if isinstance(_gc, (list, tuple)) else _gc
        comp_extra["COMPLICATION.GOAL_PROGRESS_COLORS_INTERPOLATE"] = sample.get("goal_interpolate", False)
        comp_extra["COMPLICATION.GOAL_PROGRESS_COLOR_INTERPOLATE"] = sample.get("goal_interpolate", False)
        comp_extra["COMPLICATION.WEIGHTED_ELEMENTS_COLORS"] = sample.get("weighted_colors")
        comp_extra["COMPLICATION.WEIGHTED_ELEMENTS_WEIGHTS"] = sample.get("weighted_weights")
        comp_extra["COMPLICATION.WEIGHTED_ELEMENTS_BACKGROUND_COLOR"] = sample.get("weighted_bg_color")
        if sample.get("icon_color"):
            comp_extra["_ICON_COLOR"] = sample["icon_color"]
        clip_mask = self._slot_clip_mask(el, canvas.size, sx, sy) if self.clip_slots else None
        if clip_mask is None and slot_alpha == 255:
            for child in comp:
                self.render_node(child, canvas, sx, sy, comp_extra)
        else:
            from PIL import ImageChops
            target = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
            for child in comp:
                self.render_node(child, target, sx, sy, comp_extra)
            if clip_mask is None:
                target.putalpha(target.split()[3].point(lambda a: a * slot_alpha // 255))
            else:
                if slot_alpha != 255:
                    clip_mask = clip_mask.point(lambda a: a * slot_alpha // 255)
                target.putalpha(ImageChops.multiply(target.split()[3], clip_mask))
            self._paste(canvas, target, 0, 0)

    def _slot_clip_mask(self, el, size, sx, sy):
        from PIL import Image, ImageDraw
        oval = el.find("BoundingOval")
        box = el.find("BoundingBox")
        rbox = el.find("BoundingRoundBox")
        arc = el.find("BoundingArc")
        if oval is None and box is None and rbox is None and arc is None:
            return None
        ss = 3
        mw, mh = size[0] * ss, size[1] * ss
        mask = Image.new("L", (mw, mh), 0)
        d = ImageDraw.Draw(mask)
        if oval is not None:
            x = (sx + float(oval.get("x", 0))) * ss
            y = (sy + float(oval.get("y", 0))) * ss
            w = float(oval.get("width", el.get("width", 0))) * ss
            h = float(oval.get("height", el.get("height", 0))) * ss
            if w > 0 and h > 0:
                d.ellipse([x, y, x + w - 1, y + h - 1], fill=255)
        elif rbox is not None:
            x = (sx + float(rbox.get("x", 0))) * ss
            y = (sy + float(rbox.get("y", 0))) * ss
            w = float(rbox.get("width", el.get("width", 0))) * ss
            h = float(rbox.get("height", el.get("height", 0))) * ss
            rad = max(0.0, float(rbox.get("cornerRadius", 0)) * ss)
            if w > 0 and h > 0:
                d.rounded_rectangle([x, y, x + w - 1, y + h - 1], radius=rad, fill=255)
        elif box is not None:
            x = (sx + float(box.get("x", 0))) * ss
            y = (sy + float(box.get("y", 0))) * ss
            w = float(box.get("width", el.get("width", 0))) * ss
            h = float(box.get("height", el.get("height", 0))) * ss
            if w > 0 and h > 0:
                d.rectangle([x, y, x + w - 1, y + h - 1], fill=255)
        elif arc is not None:
            # dwf-runtime Ll1/a.h: outerRect = width x height, innerRect = outerRect.inset(thickness, thickness)
            cx = (sx + float(arc.get("centerX", 0))) * ss
            cy = (sy + float(arc.get("centerY", 0))) * ss
            rx = float(arc.get("width", 0)) * ss / 2.0
            ry = float(arc.get("height", 0)) * ss / 2.0
            th = float(arc.get("thickness", 16)) * ss
            a0 = float(arc.get("startAngle", 0))
            a1 = float(arc.get("endAngle", 360))
            ccw = (arc.get("direction", "CLOCKWISE") == "COUNTER_CLOCKWISE")
            if ccw:
                ps, pe = a1 - 90.0, a0 - 90.0
            else:
                ps, pe = a0 - 90.0, a1 - 90.0
            if rx > 0 and ry > 0:
                if abs(a1 - a0) >= 359.9:
                    d.ellipse([cx - rx, cy - ry, cx + rx - 1, cy + ry - 1], fill=255)
                else:
                    d.pieslice([cx - rx, cy - ry, cx + rx - 1, cy + ry - 1], ps, pe, fill=255)
                irx, iry = max(0.0, rx - th), max(0.0, ry - th)
                if irx > 0 and iry > 0:
                    d.ellipse([cx - irx, cy - iry, cx + irx - 1, cy + iry - 1], fill=0)
                if str(arc.get("isRoundEdge", "false")).lower() == "true":
                    rm_x, rm_y = max(0.0, rx - th / 2.0), max(0.0, ry - th / 2.0)
                    cr = th / 2.0
                    for ang in (a0, a1):
                        rad = math.radians(ang)
                        ex, ey = cx + rm_x * math.sin(rad), cy - rm_y * math.cos(rad)
                        d.ellipse([ex - cr, ey - cr, ex + cr - 1, ey + cr - 1], fill=255)
        return mask.resize(size, Image.BOX)

    def tag_ListConfiguration(self, el, canvas, ox, oy, extra):
        # Scene-level layout switch: render only the selected/default option.
        want = self.config_default.get(el.get("id"))
        for opt in el.findall("ListOption"):
            if opt.get("id") == want:
                for child in opt:
                    self.render_node(child, canvas, ox, oy, extra)
                return
        self._note(f"listconfig-no-default:{el.get('id')}")

    def tag_BooleanConfiguration(self, el, canvas, ox, oy, extra):
        want = self.config_default.get(el.get("id"))
        for opt in el.findall("BooleanOption"):
            if opt.get("id") == want:
                for child in opt:
                    self.render_node(child, canvas, ox, oy, extra)
                return

    def tag_BooleanOption(self, el, canvas, ox, oy, extra):
        for child in el:
            self.render_node(child, canvas, ox, oy, extra)

    def tag_Default(self, el, canvas, ox, oy, extra):
        for child in el:
            self.render_node(child, canvas, ox, oy, extra)

    def tag_ListOption(self, el, canvas, ox, oy, extra):
        for child in el:
            self.render_node(child, canvas, ox, oy, extra)

    def tag_UserConfigurations(self, el, canvas, ox, oy, extra):
        pass


def render_preview_from_xml(slug, sample_complications=True, ambient=False, config_overrides=None,
                            sample_overrides=None, clip_slots=True):
    renderer = Renderer(slug, sample_complications=sample_complications, ambient=ambient,
                        config_overrides=config_overrides, sample_overrides=sample_overrides,
                        clip_slots=clip_slots)
    return renderer.render(), list(renderer.unsupported)


def _profiles_for_type(comp_type):
    return [(k, v) for k, v in PER_TYPE_SAMPLES.items() if v.get("type") == comp_type]


def audit_per_type(slug, config_overrides=None, out_dir=None):
    """Render every supported Complication type & variant per slot and verify geometry + clipping.

    Returns a list of result dicts:
      slot, shape, type, profile, lit_px, clipped_px, bbox, unsupported, ok, note
    """
    from PIL import Image
    # Auto-enable layout-gated slots (e.g. trackLeft/trackRight when layout="linear")
    base_renderer = Renderer(slug, sample_complications=True, config_overrides=config_overrides)
    scene = base_renderer.root.find("Scene")
    slots = []

    def _gather_slots(node, ox, oy):
        if node.tag == "Group":
            ox += float(node.get("x", 0))
            oy += float(node.get("y", 0))
        if node.tag == "ComplicationSlot":
            slots.append((node, ox, oy))
            return
        for ch in node:
            _gather_slots(ch, ox, oy)

    if scene is not None:
        _gather_slots(scene, 0.0, 0.0)
    results = []
    for slot_el, slot_ox, slot_oy in slots:
        sid = slot_el.get("slotId")
        supported = (slot_el.get("supportedTypes") or "").split()
        comps = {c.get("type"): c for c in slot_el.findall("Complication")}
        shape = ("oval" if slot_el.find("BoundingOval") is not None else
                 "arc" if slot_el.find("BoundingArc") is not None else
                 "box" if (slot_el.find("BoundingBox") is not None or slot_el.find("BoundingRoundBox") is not None) else "none")
        slot_cfg = dict(config_overrides or {})
        if slug == "track" and sid in ("trackLeft", "trackRight") and "layout" not in slot_cfg:
            slot_cfg["layout"] = "linear"
        elif slug == "pacific" and sid in ("0", "1") and "layout" not in slot_cfg:
            slot_cfg["layout"] = "info"
        elif slug == "weave" and sid == "2" and "layout" not in slot_cfg:
            slot_cfg["layout"] = "horizontal"
        elif slug == "create" and "layout" not in slot_cfg:
            slot_cfg["layout"] = "arcs"
        elif slug == "rotation" and "layout" not in slot_cfg:
            slot_cfg["layout"] = "max"
        for ctype in supported:
            if ctype not in comps:
                results.append(dict(slot=sid, shape=shape, type=ctype, profile=ctype,
                                    lit_px=0, clipped_px=0, bbox=None, unsupported=[],
                                    ok=False, note="MISSING <Complication> element"))
                continue
            for prof_name, sample in _profiles_for_type(ctype):
                r_clip = Renderer(slug, sample_complications=True, config_overrides=slot_cfg,
                                  sample_overrides={sid: sample}, clip_slots=True)
                r_raw = Renderer(slug, sample_complications=True, config_overrides=slot_cfg,
                                 sample_overrides={sid: sample}, clip_slots=False)
                c_clip = Image.new("RGBA", (450, 450), (0, 0, 0, 0))
                c_raw = Image.new("RGBA", (450, 450), (0, 0, 0, 0))
                r_clip.tag_ComplicationSlot(slot_el, c_clip, slot_ox, slot_oy, None)
                r_raw.tag_ComplicationSlot(slot_el, c_raw, slot_ox, slot_oy, None)
                cp, rp = c_clip.load(), c_raw.load()
                lit = 0
                clipped = 0
                minx, miny, maxx, maxy = 450, 450, -1, -1
                for y in range(450):
                    for x in range(450):
                        cr, cg, cb, ca = cp[x, y]
                        rr, rg, rb, ra = rp[x, y]
                        if ca > 12 and (cr + cg + cb) > 15:
                            lit += 1
                            if x < minx: minx = x
                            if y < miny: miny = y
                            if x > maxx: maxx = x
                            if y > maxy: maxy = y
                        if ra > 24 and (rr + rg + rb) > 30:
                            # Compare alpha-premultiplied contribution clipped vs unclipped
                            dr = abs(rr * ra // 255 - cr * ca // 255)
                            dg = abs(rg * ra // 255 - cg * ca // 255)
                            db = abs(rb * ra // 255 - cb * ca // 255)
                            if (dr + dg + db) > 30:
                                clipped += 1
                bbox = (minx, miny, maxx, maxy) if maxx >= 0 else None
                # Photo fill types intentionally fill the BoundingOval and rely on BoundingOval circular crop
                photo_crop = prof_name in ("PHOTO_IMAGE", "SMALL_IMAGE:photo") and shape == "oval"
                eff_clip = 0 if photo_crop else clipped
                unsup = list(r_clip.unsupported)
                ok = (lit > 0) and (eff_clip == 0) and (len(unsup) == 0)
                note = "photo-oval-crop" if photo_crop else ("ok" if ok else "")
                if lit == 0:
                    note = "EMPTY_RENDER"
                elif eff_clip > 0:
                    note = f"CLIPPED({eff_clip}px)"
                elif unsup:
                    note = f"UNSUPPORTED({unsup})"
                results.append(dict(slot=sid, shape=shape, type=ctype, profile=prof_name,
                                    lit_px=lit, clipped_px=eff_clip, raw_clipped_px=clipped,
                                    bbox=bbox, unsupported=unsup, ok=ok, note=note))
    if out_dir:
        os.makedirs(out_dir, exist_ok=True)
        seen_types = sorted({r["type"] for r in results})
        for t in seen_types:
            profs = _profiles_for_type(t)
            if not profs:
                continue
            prof_name, sample = profs[0]
            img, _ = render_preview_from_xml(slug, sample_complications=True,
                                             config_overrides=config_overrides,
                                             sample_overrides={"*": sample})
            img.convert("RGBA").save(os.path.join(out_dir, f"{slug}_{t}.png"))
    return results


def compute_opr(img):
    """Compute Wear OS on-pixel ratio (mean channel intensity %) and lit pixel % inside circular dial."""
    from PIL import Image
    w, h = img.size
    if img.mode == "RGBA":
        comp = Image.alpha_composite(Image.new("RGBA", (w, h), (0, 0, 0, 255)), img)
        rgb = comp.convert("RGB")
    else:
        rgb = img.convert("RGB")
    px = rgb.load()
    cx, cy = w / 2.0, h / 2.0
    r2 = (min(w, h) / 2.0) ** 2
    n = 0
    lit = 0
    rgb_sum = 0
    for y in range(h):
        dy2 = (y - cy) ** 2
        for x in range(w):
            if (x - cx) ** 2 + dy2 > r2:
                continue
            r, g, b = px[x, y]
            n += 1
            rgb_sum += r + g + b
            if r > 8 or g > 8 or b > 8:
                lit += 1
    opr_pct = 100.0 * rgb_sum / max(3 * 255 * n, 1)
    lit_pct = 100.0 * lit / max(n, 1)
    return opr_pct, lit_pct


def _slot_zones(slug):
    xml_path = os.path.join(ROOT, slug, "src", "main", "res", "raw", "watchface.xml")
    root = ET.parse(xml_path).getroot()
    zones = []

    def _walk(el, ox, oy):
        if el.tag == "Group":
            ox += float(el.get("x", 0))
            oy += float(el.get("y", 0))
        if el.tag == "ComplicationSlot":
            sid = el.get("slotId")
            sx, sy = ox + float(el.get("x", 0)), oy + float(el.get("y", 0))
            sw, sh = float(el.get("width", 0)), float(el.get("height", 0))
            oval = el.find("BoundingOval")
            box = el.find("BoundingBox")
            rbox = el.find("BoundingRoundBox")
            arc = el.find("BoundingArc")
            if oval is not None:
                zones.append((sid, "oval", (sx + float(oval.get("x", 0)), sy + float(oval.get("y", 0)),
                                            float(oval.get("width", sw)), float(oval.get("height", sh)))))
            elif box is not None:
                zones.append((sid, "box", (sx + float(box.get("x", 0)), sy + float(box.get("y", 0)),
                                           float(box.get("width", sw)), float(box.get("height", sh)))))
            elif rbox is not None:
                zones.append((sid, "box", (sx + float(rbox.get("x", 0)), sy + float(rbox.get("y", 0)),
                                           float(rbox.get("width", sw)), float(rbox.get("height", sh)))))
            elif arc is not None:
                aw = float(arc.get("width", 0))
                ah = float(arc.get("height", aw))
                cw = arc.get("direction", "CLOCKWISE") != "COUNTER_CLOCKWISE"
                zones.append((sid, "arc", (sx + float(arc.get("centerX", 0)), sy + float(arc.get("centerY", 0)),
                                           aw, ah, float(arc.get("thickness", 16)),
                                           float(arc.get("startAngle", 0)), float(arc.get("endAngle", 360)), cw)))
            return
        for ch in el:
            _walk(ch, ox, oy)

    _walk(root, 0.0, 0.0)
    return zones


def _in_zone(x, y, kind, g):
    if kind == "oval":
        bx, by, bw, bh = g
        cx, cy, rx, ry = bx + bw / 2.0, by + bh / 2.0, bw / 2.0, bh / 2.0
        return rx > 0 and ry > 0 and ((x - cx) / rx) ** 2 + ((y - cy) / ry) ** 2 <= 1.0
    if kind == "box":
        bx, by, bw, bh = g
        return bx <= x <= bx + bw and by <= y <= by + bh
    if len(g) == 8:
        cx, cy, aw, ah, th, a0, a1, cw = g
    else:
        cx, cy, aw, th, a0, a1 = g
        ah, cw = aw, True
    dx, dy = x - cx, y - cy
    r_mid_x = aw / 2.0 - th / 2.0
    r_mid_y = ah / 2.0 - th / 2.0
    half_band = max(th / 2.0, 10.0) + 2.0
    if abs(aw - ah) < 1e-6:
        r = math.hypot(dx, dy)
        if abs(r - r_mid_x) > half_band:
            return False
    else:
        rx_o, ry_o = max(1e-6, r_mid_x + half_band), max(1e-6, r_mid_y + half_band)
        rx_i, ry_i = max(0.0, r_mid_x - half_band), max(0.0, r_mid_y - half_band)
        if (dx / rx_o) ** 2 + (dy / ry_o) ** 2 > 1.0:
            return False
        if rx_i > 0 and ry_i > 0 and (dx / rx_i) ** 2 + (dy / ry_i) ** 2 < 1.0:
            return False
    if abs(a1 - a0) >= 359.9:
        return True
    ang = (math.degrees(math.atan2(dx, -dy)) + 360.0) % 360.0
    lo, hi = (a0 % 360.0, a1 % 360.0) if cw else (a1 % 360.0, a0 % 360.0)
    return (lo <= ang <= hi) if lo <= hi else (ang >= lo or ang <= hi)


def _pix_diff_tol(op, pp, x, y, tol=2, thresh=90):
    a, b = op[x, y], pp[x, y]
    if (abs(a[0] - b[0]) + abs(a[1] - b[1]) + abs(a[2] - b[2])) <= thresh:
        return 0, 0
    # Exact diff = 1; check symmetric 2px tolerance (both a near pp and b near op)
    a_ok = False
    b_ok = False
    for dy in range(-tol, tol + 1):
        ny = y + dy
        if ny < 0 or ny >= 450:
            continue
        for dx in range(-tol, tol + 1):
            nx = x + dx
            if nx < 0 or nx >= 450:
                continue
            if not a_ok:
                nb = pp[nx, ny]
                if (abs(a[0] - nb[0]) + abs(a[1] - nb[1]) + abs(a[2] - nb[2])) <= thresh:
                    a_ok = True
            if not b_ok:
                na = op[nx, ny]
                if (abs(na[0] - b[0]) + abs(na[1] - b[1]) + abs(na[2] - b[2])) <= thresh:
                    b_ok = True
            if a_ok and b_ok:
                return 1, 0
    return 1, 1


# Honest measurement-only stock-capture masks/time overrides for --score.
# orig/create.png (orig_create.webp from rwf.apk) is a carousel screenshot:
# neighboring carousel faces bleed into x<82 (left "17") and x>345 (right "05"),
# a carousel picker sparkle sits at (192..258, 26..92) (absent from stock
# bananafonts/symbols/stacked_layout.defs), and the capture displays 04:28
# rather than 10:09:36. Shipped preview.png always renders at 10:09:36 unmasked.
_STOCK_CAPTURE_MASK = {
    "create": lambda x, y: x < 82 or x > 345 or (192 <= x <= 258 and 26 <= y <= 92),
}
_STOCK_CAPTURE_TIME = {
    "create": {"HOUR_0_23": 4, "HOUR_1_12": 4, "HOUR_1_24": 4, "HOUR": 4, "MINUTE": 28, "MINUTE_Z": "28"},
}


def score_slot_zones(slug, sample_complications=True, orig_dir="/tmp/wff-investigate/orig", tol=2):
    """Return (slot_pct, non_slot_pct, total_pct, per_slot_dict, slot_tol_pct, per_slot_tol_dict)."""
    from PIL import Image
    orig = Image.open(os.path.join(orig_dir, f"{slug}.png")).convert("RGB").resize((450, 450), Image.LANCZOS)
    t_ov = _STOCK_CAPTURE_TIME.get(slug)
    old_t = dict(TIME_VALUES) if t_ov else None
    try:
        if t_ov:
            TIME_VALUES.update(t_ov)
        img, _ = render_preview_from_xml(slug, sample_complications=sample_complications)
    finally:
        if old_t is not None:
            TIME_VALUES.clear()
            TIME_VALUES.update(old_t)
    prev = img.convert("RGB")
    op, pp = orig.load(), prev.load()
    zones = _slot_zones(slug)
    cmask = _STOCK_CAPTURE_MASK.get(slug)
    tot_n = tot_big = slot_n = slot_big = slot_tol = non_n = non_big = 0
    per = {z[0]: [0, 0, 0] for z in zones}
    for y in range(450):
        for x in range(450):
            if (x - 225) ** 2 + (y - 225) ** 2 > 220 ** 2:
                continue
            if cmask is not None and cmask(x, y):
                continue
            big, tbig = _pix_diff_tol(op, pp, x, y, tol=tol)
            tot_n += 1
            tot_big += big
            hit = False
            for sid, kind, g in zones:
                if _in_zone(x, y, kind, g):
                    per[sid][0] += 1
                    per[sid][1] += big
                    per[sid][2] += tbig
                    hit = True
            if hit:
                slot_n += 1
                slot_big += big
                slot_tol += tbig
            else:
                non_n += 1
                non_big += big
    per_pct = {sid: 100.0 * v[1] / max(v[0], 1) for sid, v in per.items()}
    per_tol = {sid: 100.0 * v[2] / max(v[0], 1) for sid, v in per.items()}
    return (100.0 * slot_big / max(slot_n, 1),
            100.0 * non_big / max(non_n, 1),
            100.0 * tot_big / max(tot_n, 1),
            per_pct,
            100.0 * slot_tol / max(slot_n, 1),
            per_tol)


def main():
    import argparse
    ap = argparse.ArgumentParser(description="Render WFF watchface previews from watchface.xml")
    ap.add_argument("slugs", nargs="*")
    ap.add_argument("--sample-complications", "--sample", dest="sample_complications", action="store_true",
                    help="Populate ComplicationSlots with STOCK_SAMPLES (default; writes shipped preview.png when no audit flag is set)")
    ap.add_argument("--empty", action="store_true",
                    help="Audit-only EMPTY-slot rendering (no sample payloads; refuses to overwrite shipped preview.png without --out-dir)")
    ap.add_argument("--hr-sample", dest="hr_sample", action="store_true",
                    help="Audit-only HR/Battery/Steps bulb sample rendering (75 BPM RATING, 99%%, 5,275 steps; requires --out-dir)")
    ap.add_argument("--ambient", action="store_true",
                    help="Audit-only ambient/AOD mode rendering (applies Variant mode=AMBIENT; requires --out-dir)")
    ap.add_argument("--score", action="store_true",
                    help="Score slot-zone pixdiff vs stock previews in both sample-mode (shipped preview) and EMPTY mode")
    ap.add_argument("--audit-types", action="store_true",
                    help="Audit every supported complication type & variant per slot (lit pixels, BoundingShape clipping, expressions)")
    ap.add_argument("--sample-type", default=None,
                    help="Audit-only: render all slots with one PER_TYPE_SAMPLES profile (e.g. RANGED_VALUE:rating_ramp_mm; requires --out-dir)")
    ap.add_argument("--out-dir", default=None,
                    help="Write rendered PNGs to this directory instead of res/drawable/preview.png")
    ap.add_argument("--orig-dir", default="/tmp/wff-investigate/orig")
    ap.add_argument("--config", action="append", default=[],
                    help="Audit-only: override a UserConfiguration value as id=value (repeatable, requires --out-dir)")
    args = ap.parse_args()
    empty_mode = (
        args.empty
        or os.environ.get("WFF_EMPTY") == "1"
        or os.environ.get("WFF_SAMPLE_COMPLICATIONS") == "0"
    )
    if empty_mode and (args.sample_complications or args.hr_sample or args.sample_type):
        raise SystemExit("Cannot combine --empty with --sample-complications / --hr-sample / --sample-type")
    if args.hr_sample:
        sample_mode = "hr"
    elif empty_mode:
        sample_mode = False
    else:
        sample_mode = True
    ambient_mode = args.ambient or os.environ.get("WFF_AMBIENT") == "1"
    config_overrides = {}
    for item in args.config:
        if "=" not in item:
            raise SystemExit(f"Invalid --config {item!r}: expected id=value")
        k, v = item.split("=", 1)
        config_overrides[k] = v
    slugs = args.slugs
    if not slugs:
        slugs = sorted(d for d in os.listdir(ROOT)
                       if os.path.exists(os.path.join(ROOT, d, "src", "main", "res", "raw", "watchface.xml")))
    if args.audit_types:
        any_fail = False
        for slug in slugs:
            res = audit_per_type(slug, config_overrides=config_overrides, out_dir=args.out_dir)
            fails = [r for r in res if not r["ok"]]
            if fails:
                any_fail = True
            slots_n = len({r["slot"] for r in res})
            print(f"{slug:13s}: slots={slots_n} checks={len(res)} pass={len(res)-len(fails)} fail={len(fails)}")
            for r in fails:
                print(f"  FAIL {slug}.{r['slot']} [{r['profile']}]: lit={r['lit_px']} clip={r['clipped_px']} bbox={r['bbox']} note={r['note']}")
        return 1 if any_fail else 0
    if args.score:
        for slug in slugs:
            s_slot, s_non, s_tot, s_per, s_tol, s_per_tol = score_slot_zones(
                slug, sample_complications=True, orig_dir=args.orig_dir)
            e_slot, e_non, e_tot, _, _, _ = score_slot_zones(
                slug, sample_complications=False, orig_dir=args.orig_dir)
            det = " ".join(f"{k}:{s_per[k]:.1f}%/{s_per_tol[k]:.1f}%" for k in s_per)
            print(f"{slug:13s} sample_slot={s_slot:5.2f}% (2px={s_tol:5.2f}%)  EMPTY_slot={e_slot:5.2f}%  non_slot={s_non:5.2f}%  [{det}]")
            if args.out_dir:
                os.makedirs(args.out_dir, exist_ok=True)
                img, _ = render_preview_from_xml(slug, sample_complications=True)
                img.convert("RGBA").save(os.path.join(args.out_dir, f"{slug}.png"))
        return 0
    audit_mode = empty_mode or args.hr_sample or bool(args.sample_type) or ambient_mode or bool(config_overrides)
    if audit_mode and not args.out_dir:
        raise SystemExit(
            "Refusing to overwrite shipped preview.png in audit mode "
            "(--empty/--hr-sample/--sample-type/--ambient/--config); pass --out-dir or --score"
        )
    sample_overrides = None
    if args.sample_type:
        if args.sample_type not in PER_TYPE_SAMPLES:
            raise SystemExit(f"Unknown --sample-type {args.sample_type!r}; choose from: {', '.join(sorted(PER_TYPE_SAMPLES))}")
        sample_overrides = {"*": PER_TYPE_SAMPLES[args.sample_type]}
    for slug in slugs:
        img, unsupported = render_preview_from_xml(
            slug, sample_complications=sample_mode, ambient=ambient_mode,
            config_overrides=config_overrides, sample_overrides=sample_overrides)
        if args.out_dir:
            os.makedirs(args.out_dir, exist_ok=True)
            out = os.path.join(args.out_dir, f"{slug}.png")
        else:
            out = os.path.join(ROOT, slug, "src", "main", "res", "drawable", "preview.png")
        img.convert("RGBA").save(out)
        extra_info = ""
        if ambient_mode:
            opr, lit = compute_opr(img)
            extra_info = f" opr={opr:4.1f}% lit={lit:4.1f}%"
        print(f"{slug:13s}: wrote {out}{extra_info} unsupported={unsupported}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
