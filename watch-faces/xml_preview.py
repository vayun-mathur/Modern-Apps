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

OWNER RULE: complications not present render nothing.  Every
ComplicationSlot is EMPTY by default, so the preview paints nothing
for any slot: no sample text, icons, discs, rings or progress.
Complication layouts are provider-rendered only; a slot with no
provider has no layout to paint.

Logged as unsupported (per face, see UNSUPPORTED_LOG): complication
images ([COMPLICATION.*_IMAGE] have no bitmap asset to paint --
nothing is drawn), ambient Variants (active mode only, by design),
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
    "MINUTE": 9, "SECOND": 36, "MILLISECOND": 0,
    "HOUR_ANGLE": (10 % 12) * 30 + 9 * 0.5 + 36 / 120.0,
    "MINUTE_ANGLE": 9 * 6 + 36 / 10.0, "SECOND_ANGLE": 36 * 6,
    "IS_24_HOUR_MODE": 0, "AMPM_STRING_SHORT": "AM",
    "DAY_OF_WEEK_S": "THU", "DAY_OF_WEEK": "THU", "DAY": 24, "DAY_Z": "24",
    "MONTH": 5, "MONTH_Z": "05", "MONTH_S": "MAY", "YEAR": 2018,
    "SECOND_Z": "36", "MINUTE_Z": "09", "TIMEZONE_ABB": "PDT",
}

KIND_SAMPLE = {}
ARC_SAMPLE = {}
SLOT_SAMPLE = {}
RANGED_FRACTION = {}

# Measurement-only stock sample payloads (used ONLY when sample=True or
# XML_PREVIEW_SAMPLE=1; shipped preview.png stays EMPTY-honest with sample=False).
SAMPLE_SLOTS = {
    # active (orig/active.png: active20 Plus)
    ("active", "0"): {
        "type": "MONOCHROMATIC_IMAGE",
        "COMPLICATION.MONOCHROMATIC_IMAGE": "runner",
    },
    ("active", "1"): {
        "type": "GOAL_PROGRESS",
        "COMPLICATION.TEXT": "5,275",
        "COMPLICATION.GOAL_PROGRESS_VALUE": 5275.0,
        "COMPLICATION.GOAL_PROGRESS_TARGET_VALUE": 10000.0,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "shoe",
    },
    ("active", "2"): {
        "type": "RANGED_VALUE",
        "COMPLICATION.TEXT": "68",
        "COMPLICATION.RANGED_VALUE_VALUE": 68.0,
        "COMPLICATION.RANGED_VALUE_MIN": 40.0,
        "COMPLICATION.RANGED_VALUE_MAX": 115.0,
        "COMPLICATION.RANGED_VALUE_TYPE": 1,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "heart",
    },
    ("active", "3"): {
        "type": "MONOCHROMATIC_IMAGE",
        "COMPLICATION.MONOCHROMATIC_IMAGE": "fitbit_heart",
    },
    ("active", "4"): {
        "type": "RANGED_VALUE",
        "COMPLICATION.TEXT": "28°",
        "COMPLICATION.RANGED_VALUE_VALUE": 28.0,
        "COMPLICATION.RANGED_VALUE_MIN": 16.0,
        "COMPLICATION.RANGED_VALUE_MAX": 34.0,
        "COMPLICATION.RANGED_VALUE_TYPE": 1,
        "COMPLICATION.RANGED_VALUE_COLORS": ["#FFA8647C", "#FFE8C8D4", "#FFFFFFFF"],
        "COMPLICATION.RANGED_VALUE_COLORS_INTERPOLATE": True,
    },
    ("active", "arc0"): {
        "type": "GOAL_PROGRESS",
        "COMPLICATION.TEXT": "500",
        "COMPLICATION.TITLE": "2K",
        "COMPLICATION.GOAL_PROGRESS_VALUE": 500.0,
        "COMPLICATION.GOAL_PROGRESS_TARGET_VALUE": 2000.0,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "flame",
    },
    ("active", "arc2"): {
        "type": "GOAL_PROGRESS",
        "COMPLICATION.TEXT": "3.1",
        "COMPLICATION.TITLE": "7 mi",
        "COMPLICATION.GOAL_PROGRESS_VALUE": 3.1,
        "COMPLICATION.GOAL_PROGRESS_TARGET_VALUE": 7.0,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "pin",
    },
    ("active", "arc3"): {
        "type": "GOAL_PROGRESS",
        "COMPLICATION.TEXT": "77",
        "COMPLICATION.TITLE": "30",
        "COMPLICATION.GOAL_PROGRESS_VALUE": 77.0,
        "COMPLICATION.GOAL_PROGRESS_TARGET_VALUE": 30.0,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "shoe",
    },
    # reveal (orig/reveal.png: reveal linear)
    ("reveal", "bulb0"): {
        "type": "GOAL_PROGRESS",
        "COMPLICATION.TEXT": "5,275",
        "COMPLICATION.GOAL_PROGRESS_VALUE": 5275.0,
        "COMPLICATION.GOAL_PROGRESS_TARGET_VALUE": 10000.0,
        "COMPLICATION.GOAL_PROGRESS_COLORS": ["#FF64FC88"],
        "COMPLICATION.GOAL_PROGRESS_COLORS_INTERPOLATE": False,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "shoe",
        "_ICON_COLOR": "#FF64FC88",
    },
    ("reveal", "bulb1"): {
        "type": "RANGED_VALUE",
        "COMPLICATION.TEXT": "28°",
        "COMPLICATION.RANGED_VALUE_VALUE": 28.0,
        "COMPLICATION.RANGED_VALUE_MIN": 16.0,
        "COMPLICATION.RANGED_VALUE_MAX": 34.0,
        "COMPLICATION.RANGED_VALUE_TYPE": 1,
        "COMPLICATION.RANGED_VALUE_COLORS": ["#FFB8D5D6", "#FF83E1C1", "#FF67CDF6"],
        "COMPLICATION.RANGED_VALUE_COLORS_INTERPOLATE": True,
    },
    ("reveal", "bulb2"): {
        "type": "SMALL_IMAGE",
        "COMPLICATION.SMALL_IMAGE": "runner_mc",
        "COMPLICATION.SMALL_IMAGE_TYPE": 1,
    },
    ("reveal", "bulb3"): {
        "type": "RANGED_VALUE",
        "COMPLICATION.TEXT": "68",
        "COMPLICATION.RANGED_VALUE_VALUE": 68.0,
        "COMPLICATION.RANGED_VALUE_MIN": 40.0,
        "COMPLICATION.RANGED_VALUE_MAX": 115.0,
        "COMPLICATION.RANGED_VALUE_TYPE": 1,
        "COMPLICATION.RANGED_VALUE_COLORS": ["#FFFC5054"],
        "COMPLICATION.RANGED_VALUE_COLORS_INTERPOLATE": False,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "heart",
        "_ICON_COLOR": "#FFFC5054",
    },
    ("reveal", "bulb4"): {
        "type": "SHORT_TEXT",
        "COMPLICATION.TITLE": "6:32",
        "COMPLICATION.TEXT": "PM",
        "COMPLICATION.MONOCHROMATIC_IMAGE": "sunrise",
        "_ICON_COLOR": "#FFFFAB00",
    },
    ("reveal", "bulb5"): {
        "type": "GOAL_PROGRESS",
        "COMPLICATION.TEXT": "500",
        "COMPLICATION.GOAL_PROGRESS_VALUE": 500.0,
        "COMPLICATION.GOAL_PROGRESS_TARGET_VALUE": 2000.0,
        "COMPLICATION.GOAL_PROGRESS_COLORS": ["#FFDC149C"],
        "COMPLICATION.GOAL_PROGRESS_COLORS_INTERPOLATE": False,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "flame",
        "_ICON_COLOR": "#FFDC149C",
    },
    # modular (orig/modular.png: modular default_arcs)
    ("modular", "bulb7"): {
        "type": "SMALL_IMAGE",
        "COMPLICATION.SMALL_IMAGE": "heart_mc",
        "COMPLICATION.SMALL_IMAGE_TYPE": 1,
    },
    ("modular", "bulb8"): {
        "type": "SMALL_IMAGE",
        "COMPLICATION.SMALL_IMAGE": "sparkle_mc",
        "COMPLICATION.SMALL_IMAGE_TYPE": 1,
    },
    ("modular", "bulb9"): {
        "type": "SMALL_IMAGE",
        "COMPLICATION.SMALL_IMAGE": "runner_mc",
        "COMPLICATION.SMALL_IMAGE_TYPE": 1,
    },
    ("modular", "arc0"): {
        "type": "GOAL_PROGRESS",
        "COMPLICATION.TEXT": "78",
        "COMPLICATION.GOAL_PROGRESS_VALUE": 78.0,
        "COMPLICATION.GOAL_PROGRESS_TARGET_VALUE": 100.0,
        "COMPLICATION.GOAL_PROGRESS_COLORS": ["#FF64FC88"],
        "COMPLICATION.GOAL_PROGRESS_COLORS_INTERPOLATE": False,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "fitbit_heart",
        "_ICON_COLOR": "#FF64FC88",
    },
    ("modular", "arc1"): {
        "type": "RANGED_VALUE",
        "COMPLICATION.TEXT": "68",
        "COMPLICATION.TITLE": "52-137",
        "COMPLICATION.RANGED_VALUE_VALUE": 68.0,
        "COMPLICATION.RANGED_VALUE_MIN": 40.0,
        "COMPLICATION.RANGED_VALUE_MAX": 115.0,
        "COMPLICATION.RANGED_VALUE_TYPE": 1,
        "COMPLICATION.RANGED_VALUE_COLORS": ["#FFFC5054"],
        "COMPLICATION.RANGED_VALUE_COLORS_INTERPOLATE": False,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "heart",
        "_ICON_COLOR": "#FFFC5054",
    },
    ("modular", "arc2"): {
        "type": "GOAL_PROGRESS",
        "COMPLICATION.TEXT": "5,275",
        "COMPLICATION.TITLE": "10K",
        "COMPLICATION.GOAL_PROGRESS_VALUE": 5275.0,
        "COMPLICATION.GOAL_PROGRESS_TARGET_VALUE": 10000.0,
        "COMPLICATION.GOAL_PROGRESS_COLORS": ["#FF64FC88"],
        "COMPLICATION.GOAL_PROGRESS_COLORS_INTERPOLATE": False,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "shoe",
        "_ICON_COLOR": "#FF64FC88",
    },
    ("modular", "arc3"): {
        "type": "RANGED_VALUE",
        "COMPLICATION.TEXT": "68°",
        "COMPLICATION.RANGED_VALUE_VALUE": 68.0,
        "COMPLICATION.RANGED_VALUE_MIN": 50.0,
        "COMPLICATION.RANGED_VALUE_MAX": 70.0,
        "COMPLICATION.RANGED_VALUE_TYPE": 1,
        "COMPLICATION.RANGED_VALUE_COLORS": ["#FFFFF865", "#FFFFC575", "#FFFDA283"],
        "COMPLICATION.RANGED_VALUE_COLORS_INTERPOLATE": True,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "cloud",
        "_ICON_COLOR": "#FFF59A7D",
    },
    # bold_utility (orig/bold_utility.png: boldutility20 layout 3)
    ("bold_utility", "arc0"): {
        "type": "RANGED_VALUE",
        "COMPLICATION.TEXT": "100",
        "COMPLICATION.RANGED_VALUE_VALUE": 100.0,
        "COMPLICATION.RANGED_VALUE_MIN": 0.0,
        "COMPLICATION.RANGED_VALUE_MAX": 100.0,
        "COMPLICATION.RANGED_VALUE_TYPE": 2,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "battery",
    },
    ("bold_utility", "arc1"): {
        "type": "GOAL_PROGRESS",
        "COMPLICATION.TEXT": "5,275",
        "COMPLICATION.GOAL_PROGRESS_VALUE": 5275.0,
        "COMPLICATION.GOAL_PROGRESS_TARGET_VALUE": 10000.0,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "shoe",
    },
    ("bold_utility", "arc2"): {
        "type": "RANGED_VALUE",
        "COMPLICATION.TEXT": "68",
        "COMPLICATION.RANGED_VALUE_VALUE": 68.0,
        "COMPLICATION.RANGED_VALUE_MIN": 40.0,
        "COMPLICATION.RANGED_VALUE_MAX": 115.0,
        "COMPLICATION.RANGED_VALUE_TYPE": 1,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "heart",
    },
    ("bold_utility", "arc3"): {
        "type": "RANGED_VALUE",
        "COMPLICATION.TEXT": "28°",
        "COMPLICATION.RANGED_VALUE_VALUE": 28.0,
        "COMPLICATION.RANGED_VALUE_MIN": 16.0,
        "COMPLICATION.RANGED_VALUE_MAX": 34.0,
        "COMPLICATION.RANGED_VALUE_TYPE": 1,
        "COMPLICATION.RANGED_VALUE_COLORS": ["#FF5D64A2", "#FF9EA4D0", "#FFF2F5FF"],
        "COMPLICATION.RANGED_VALUE_COLORS_INTERPOLATE": True,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "cloud",
    },
    # track (orig/track.png: Track2 main tracker)
    ("track", "0"): {
        "type": "SHORT_TEXT",
        "COMPLICATION.TEXT": "5,275",
        "COMPLICATION.MONOCHROMATIC_IMAGE": "shoe",
    },
    ("track", "trackArc"): {
        "type": "GOAL_PROGRESS",
        "COMPLICATION.GOAL_PROGRESS_VALUE": 5275.0,
        "COMPLICATION.GOAL_PROGRESS_TARGET_VALUE": 10000.0,
    },
    # concentric (orig/concentric.png: concentric20 Dials and Arcs)
    ("concentric", "arc0"): {
        "type": "RANGED_VALUE",
        "COMPLICATION.TEXT": "28°",
        "COMPLICATION.RANGED_VALUE_VALUE": 28.0,
        "COMPLICATION.RANGED_VALUE_MIN": 16.0,
        "COMPLICATION.RANGED_VALUE_MAX": 34.0,
        "COMPLICATION.RANGED_VALUE_TYPE": 1,
        "COMPLICATION.RANGED_VALUE_COLORS": ["#FF766960", "#FFA89E96", "#FFFFFFFF"],
        "COMPLICATION.RANGED_VALUE_COLORS_INTERPOLATE": True,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "cloud",
    },
    ("concentric", "arc1"): {
        "type": "RANGED_VALUE",
        "COMPLICATION.TEXT": "68",
        "COMPLICATION.RANGED_VALUE_VALUE": 68.0,
        "COMPLICATION.RANGED_VALUE_MIN": 40.0,
        "COMPLICATION.RANGED_VALUE_MAX": 115.0,
        "COMPLICATION.RANGED_VALUE_TYPE": 1,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "heart",
    },
    ("concentric", "arc2"): {
        "type": "GOAL_PROGRESS",
        "COMPLICATION.TEXT": "0.85",
        "COMPLICATION.GOAL_PROGRESS_VALUE": 0.85,
        "COMPLICATION.GOAL_PROGRESS_TARGET_VALUE": 1.25,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "pin",
    },
    ("concentric", "arc3"): {
        "type": "GOAL_PROGRESS",
        "COMPLICATION.TEXT": "65",
        "COMPLICATION.GOAL_PROGRESS_VALUE": 65.0,
        "COMPLICATION.GOAL_PROGRESS_TARGET_VALUE": 50.0,
        "COMPLICATION.MONOCHROMATIC_IMAGE": "fitbit_heart",
    },
}

UNSUPPORTED_LOG = {}


def _sample_icon(name, w, h, tint=(255, 255, 255, 255)):
    """Simple vector complication glyphs for measurement-only sample mode."""
    from PIL import Image, ImageDraw
    ss = 4
    W, H = max(4, int(round(w)) * ss), max(4, int(round(h)) * ss)
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    cx, cy = W / 2.0, H / 2.0
    r = min(W, H) * 0.42
    c = tint
    if name == "heart":
        # Classic filled heart
        d.ellipse([cx - r, cy - r * 0.85, cx + r * 0.05, cy + r * 0.15], fill=c)
        d.ellipse([cx - r * 0.05, cy - r * 0.85, cx + r, cy + r * 0.15], fill=c)
        d.polygon([(cx - r * 0.94, cy - r * 0.15), (cx + r * 0.94, cy - r * 0.15), (cx, cy + r * 0.95)], fill=c)
    elif name == "fitbit_heart":
        d.ellipse([cx - r, cy - r * 0.85, cx + r * 0.05, cy + r * 0.15], fill=c)
        d.ellipse([cx - r * 0.05, cy - r * 0.85, cx + r, cy + r * 0.15], fill=c)
        d.polygon([(cx - r * 0.94, cy - r * 0.15), (cx + r * 0.94, cy - r * 0.15), (cx, cy + r * 0.95)], fill=c)
        d.line([(cx - r * 0.4, cy + r * 0.3), (cx + r * 0.4, cy - r * 0.4)], fill=(0, 0, 0, 0), width=max(2, int(r * 0.2)))
    elif name == "heart_mc":
        # Multicolor Fitbit-style heart
        d.ellipse([cx - r, cy - r * 0.85, cx + r * 0.05, cy + r * 0.15], fill=(48, 132, 252, 255))
        d.ellipse([cx - r * 0.05, cy - r * 0.85, cx + r, cy + r * 0.15], fill=(60, 210, 120, 255))
        d.polygon([(cx - r * 0.94, cy - r * 0.15), (cx, cy - r * 0.15), (cx, cy + r * 0.95)], fill=(48, 132, 252, 255))
        d.polygon([(cx, cy - r * 0.15), (cx + r * 0.94, cy - r * 0.15), (cx, cy + r * 0.95)], fill=(252, 70, 60, 255))
    elif name == "sparkle_mc":
        # 4-point Gemini-style curved star
        pts = [(cx, cy - r * 1.05), (cx + r * 0.22, cy - r * 0.22), (cx + r * 1.05, cy),
               (cx + r * 0.22, cy + r * 0.22), (cx, cy + r * 1.05), (cx - r * 0.22, cy + r * 0.22),
               (cx - r * 1.05, cy), (cx - r * 0.22, cy - r * 0.22)]
        d.polygon(pts, fill=(80, 160, 252, 255))
        d.polygon([(cx, cy - r * 1.05), (cx + r * 0.22, cy - r * 0.22), (cx, cy), (cx - r * 0.22, cy - r * 0.22)], fill=(252, 70, 60, 255))
        d.polygon([(cx - r * 1.05, cy), (cx - r * 0.22, cy - r * 0.22), (cx, cy), (cx - r * 0.22, cy + r * 0.22)], fill=(252, 200, 30, 255))
        d.polygon([(cx, cy + r * 1.05), (cx + r * 0.22, cy + r * 0.22), (cx, cy), (cx - r * 0.22, cy + r * 0.22)], fill=(60, 200, 110, 255))
    elif name in ("runner", "runner_mc"):
        rc = (40, 190, 232, 255) if name == "runner_mc" else c
        sw = max(2, int(r * 0.28))
        d.ellipse([cx + r * 0.08, cy - r * 0.92, cx + r * 0.56, cy - r * 0.44], fill=rc)
        d.line([(cx + r * 0.16, cy - r * 0.30), (cx - r * 0.12, cy + r * 0.22)], fill=rc, width=sw)
        d.line([(cx - r * 0.56, cy - r * 0.14), (cx + r * 0.16, cy - r * 0.30), (cx + r * 0.66, cy - r * 0.04)], fill=rc, width=sw)
        d.line([(cx - r * 0.12, cy + r * 0.22), (cx - r * 0.64, cy + r * 0.68)], fill=rc, width=sw)
        d.line([(cx - r * 0.12, cy + r * 0.22), (cx + r * 0.28, cy + r * 0.42), (cx + r * 0.34, cy + r * 0.86)], fill=rc, width=sw)
    elif name == "shoe":
        # Running shoe angled at ~45 deg like Wear OS Steps icon
        pts = [(cx - r * 0.45, cy - r * 0.85), (cx + r * 0.05, cy - r * 0.45),
               (cx + r * 0.35, cy - r * 0.15), (cx + r * 0.85, cy + r * 0.45),
               (cx + r * 0.55, cy + r * 0.82), (cx - r * 0.78, cy - r * 0.28)]
        d.polygon(pts, fill=c)
        d.line([(cx - r * 0.75, cy - r * 0.05), (cx + r * 0.32, cy + r * 0.85)], fill=c, width=max(2, int(r * 0.20)))
    elif name == "flame":
        d.ellipse([cx - r * 0.58, cy - r * 0.1, cx + r * 0.58, cy + r * 0.9], fill=c)
        d.polygon([(cx - r * 0.55, cy + r * 0.3), (cx, cy - r * 0.95), (cx + r * 0.55, cy + r * 0.3)], fill=c)
    elif name == "cloud":
        d.ellipse([cx - r * 0.85, cy - r * 0.1, cx - r * 0.05, cy + r * 0.6], fill=c)
        d.ellipse([cx - r * 0.45, cy - r * 0.55, cx + r * 0.45, cy + r * 0.35], fill=c)
        d.ellipse([cx + r * 0.05, cy - r * 0.15, cx + r * 0.85, cy + r * 0.6], fill=c)
        d.rectangle([cx - r * 0.5, cy + r * 0.1, cx + r * 0.5, cy + r * 0.6], fill=c)
    elif name == "battery":
        d.rectangle([cx - r * 0.25, cy - r * 0.9, cx + r * 0.25, cy - r * 0.68], fill=c)
        d.rounded_rectangle([cx - r * 0.48, cy - r * 0.68, cx + r * 0.48, cy + r * 0.88], radius=r * 0.16, fill=c)
    elif name == "pin":
        d.ellipse([cx - r * 0.58, cy - r * 0.85, cx + r * 0.58, cy + r * 0.3], fill=c)
        d.polygon([(cx - r * 0.5, cy - r * 0.05), (cx + r * 0.5, cy - r * 0.05), (cx, cy + r * 0.92)], fill=c)
        d.ellipse([cx - r * 0.22, cy - r * 0.5, cx + r * 0.22, cy - r * 0.06], fill=(0, 0, 0, 0))
    elif name == "sunrise":
        d.pieslice([cx - r * 0.55, cy - r * 0.35, cx + r * 0.55, cy + r * 0.75], 180, 360, fill=c)
        d.rectangle([cx - r * 0.85, cy + r * 0.3, cx + r * 0.85, cy + r * 0.5], fill=c)
    else:
        d.ellipse([cx - r * 0.6, cy - r * 0.6, cx + r * 0.6, cy + r * 0.6], fill=c)
    return im.resize((max(1, int(round(w))), max(1, int(round(h)))), Image.LANCZOS)


def _color(value, config):
    if value is None:
        return (255, 255, 255, 255)
    m = re.fullmatch(r"\[CONFIGURATION\.([\w.]+)\.(\d+)\]", value.strip())
    if m:
        colors = config.get(m.group(1), [])
        idx = int(m.group(2))
        value = colors[idx] if idx < len(colors) else "#FFFFFFFF"
    value = value.strip()
    if re.fullmatch(r"#[0-9A-Fa-f]{8}", value):
        return tuple(int(value[i:i + 2], 16) for i in (3, 5, 7, 1))
    if re.fullmatch(r"#[0-9A-Fa-f]{6}", value):
        return tuple(int(value[i:i + 2], 16) for i in (1, 3, 5)) + (255,)
    return (255, 255, 255, 255)


class Renderer:
    def __init__(self, slug, sample=False):
        self.slug = slug
        self.sample = bool(sample)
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
        bg = _color(self.root.find("Scene").get("backgroundColor", "#FF000000"), self.config)
        self.img = Image.new("RGBA", (450, 450), bg)

    def _parse_configs(self):
        uc = self.root.find("UserConfigurations")
        if uc is None:
            return
        for conf in uc:
            cid = conf.get("id")
            default = conf.get("defaultValue")
            self.config_default[cid] = default
            if conf.tag == "ColorConfiguration":
                for opt in conf.findall("ColorOption"):
                    if opt.get("id") == default:
                        self.config[cid] = opt.get("colors", "").split()
            elif conf.tag == "ListConfiguration":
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

        def var_sub(m):
            key = m.group(1)
            if key in values:
                v = values[key]
                if v is None:
                    return "None"
                if isinstance(v, (str, list, bool)):
                    return repr(v)
                return str(v)
            if key.startswith("COMPLICATION."):
                return "None"
            return "0"

        s = re.sub(r"\[CONFIGURATION\.([\w]+)\.(\d+)\]", cfg_sub, expr)
        s = re.sub(r"\[([A-Z_0-9.]+)\]", var_sub, s)
        s = s.replace("&&", " and ").replace("||", " or ")
        s = re.sub(r"\bnull\b", "None", s)
        s = re.sub(r"(?<![<>=!])=(?!=)", "==", s)
        # Simple ternary support: "cond ? a : b" -> "(a if cond else b)"
        if "?" in s and ":" in s:
            m = re.fullmatch(r"\s*(.+?)\s*\?\s*(.+?)\s*:\s*(.+)\s*", s)
            if m:
                s = f"(({m.group(2)}) if ({m.group(1)}) else ({m.group(3)}))"
        env = {"floor": math.floor, "ceil": math.ceil, "round": round,
               "clamp": lambda v, lo, hi: max(lo, min(hi, v)),
               "min": min, "max": max, "abs": abs,
               "textLength": lambda v: len(str(v)) if v is not None else 0}
        try:
            return eval(s, {"__builtins__": {}}, env)
        except Exception:
            self._note(f"expression:{expr[:60]}")
            return None

    def resolve_text(self, font_el, extra=None):
        if font_el is None:
            return ""
        tmpl = font_el.find("Template")
        if tmpl is not None:
            fmt = tmpl.text or "%s"
            vals = []
            for p in tmpl.findall("Parameter"):
                v = self.eval_expr(p.get("expression"), extra)
                vals.append("" if v is None else v)
            out, i = fmt, 0
            for v in vals:
                for pat in ("%d", "%s"):
                    j = out.find(pat, i)
                    if j >= 0:
                        rep = str(int(v)) if pat == "%d" and isinstance(v, (int, float)) else str(v)
                        out = out[:j] + rep + out[j + 2:]
                        i = j + len(rep)
                        break
            return out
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
        for child in scene:
            self.render_node(child, self.img, 0.0, 0.0, None)
        UNSUPPORTED_LOG[self.slug] = list(self.unsupported)
        return self.img

    def render_node(self, el, canvas, ox, oy, extra):
        handler = getattr(self, "tag_" + el.tag, None)
        if handler is None:
            if el.tag not in ("Metadata", "Variant", "BoundingOval", "BoundingBox",
                              "BoundingArc", "DefaultProviderPolicy", "Expressions"):
                self._note(f"tag:{el.tag}")
            return
        handler(el, canvas, ox, oy, extra)

    def _alpha(self, el, base=255):
        a = el.get("alpha")
        return int(float(a)) if a is not None else base

    def _transform_angle(self, el, extra):
        for t in el.findall("Transform"):
            if t.get("target") == "angle":
                v = self.eval_expr(t.get("value"), extra)
                if isinstance(v, (int, float)):
                    return float(v)
                self._note(f"transform-angle:{t.get('value', '')[:40]}")
        return 0.0

    def _paste(self, canvas, tile, x, y):
        if tile is not None:
            canvas.paste(tile, (int(round(x)), int(round(y))), tile)

    def _tint(self, tile, tint_value):
        if tint_value is None:
            return tile
        if _color(tint_value, self.config) == (255, 255, 255, 255):
            return tile  # white tint is identity: coloured glyph bitmaps (Create fur) keep their baked colours
        from PIL import Image
        tint = _color(tint_value, self.config)
        alpha = tile.split()[3]
        solid = Image.new("RGBA", tile.size, tint[:3] + (255,))
        solid.putalpha(alpha.point(lambda a: a * tint[3] // 255))
        return solid

    def tag_PartImage(self, el, canvas, ox, oy, extra):
        from PIL import Image
        x, y = ox + float(el.get("x", 0)), oy + float(el.get("y", 0))
        w, h = float(el.get("width", 0)), float(el.get("height", 0))
        img_el = el.find("Image")
        if img_el is None:
            return
        res = img_el.get("resource", "")
        if res.startswith("[COMPLICATION"):
            if self.sample and extra:
                icon_key = res.strip("[]")
                icon_name = extra.get(icon_key)
                if not icon_name:
                    return
                tint_str = el.get("tintColor")
                if tint_str is None and extra.get("_ICON_COLOR"):
                    tint_str = extra["_ICON_COLOR"]
                tint = _color(tint_str, self.config) if tint_str else (255, 255, 255, 255)
                tile = _sample_icon(icon_name, max(1, w), max(1, h), tint=tint)
            else:
                # No provider image in an EMPTY slot: render nothing.
                self._note(f"complication-image:{res}")
                return
        else:
            path = os.path.join(self.res_dir, "drawable", res + ".png")
            if not os.path.exists(path):
                self._note(f"missing-resource:{res}")
                return
            tile = Image.open(path).convert("RGBA")
            if (tile.width, tile.height) != (int(w), int(h)):
                tile = tile.resize((max(1, int(w)), max(1, int(h))), Image.BICUBIC)
            tile = self._tint(tile, el.get("tintColor"))
        alpha = self._alpha(el)
        if alpha != 255:
            tile.putalpha(tile.split()[3].point(lambda a: a * alpha // 255))
        angle = float(el.get("angle", 0) or 0) + self._transform_angle(el, extra)
        if angle:
            px = x + float(el.get("pivotX", 0.5)) * w
            py = y + float(el.get("pivotY", 0.5)) * h
            layer = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
            self._paste(layer, tile, x, y)
            layer = layer.rotate(-angle, resample=Image.BICUBIC, center=(px, py))
            canvas.paste(layer, (0, 0), layer)
        else:
            self._paste(canvas, tile, x, y)

    def tag_PartDraw(self, el, canvas, ox, oy, extra):
        from PIL import Image, ImageDraw
        x, y = ox + float(el.get("x", 0)), oy + float(el.get("y", 0))
        ss = 3
        w = int(float(el.get("width", 0))) or 450
        h = int(float(el.get("height", 0))) or 450
        layer = Image.new("RGBA", (max(1, w * ss), max(1, h * ss)), (0, 0, 0, 0))
        d = ImageDraw.Draw(layer)
        for shape in el:
            if shape.tag in ("Transform", "Variant"):
                continue
            self._draw_shape(d, shape, ss, extra)
        layer = layer.resize((w, h), Image.BICUBIC)
        angle = self._transform_angle(el, extra)
        if angle:
            full = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
            self._paste(full, layer, x, y)
            px = x + float(el.get("pivotX", 0.5)) * w
            py = y + float(el.get("pivotY", 0.5)) * h
            full = full.rotate(-angle, resample=Image.BICUBIC, center=(px, py))
            canvas.paste(full, (0, 0), full)
        else:
            self._paste(canvas, layer, x, y)

    def _draw_shape(self, d, shape, ss, extra):
        fill_el, stroke_el = shape.find("Fill"), shape.find("Stroke")
        fill = _color(fill_el.get("color"), self.config) if fill_el is not None else None
        stroke = _color(stroke_el.get("color"), self.config) if stroke_el is not None else None
        thick = float(stroke_el.get("thickness", 1)) if stroke_el is not None else 1
        if fill is not None and fill[3] == 0:
            fill = None
        if stroke is not None and stroke[3] == 0:
            stroke = None
        if shape.tag == "Ellipse":
            box = [float(shape.get(k)) * ss for k in ("x", "y")]
            box += [(float(shape.get("x")) + float(shape.get("width"))) * ss,
                    (float(shape.get("y")) + float(shape.get("height"))) * ss]
            if fill:
                d.ellipse(box, fill=fill)
            if stroke:
                d.ellipse(box, outline=stroke, width=max(1, int(thick * ss)))
        elif shape.tag == "Arc":
            cx, cy = float(shape.get("centerX")) * ss, float(shape.get("centerY")) * ss
            rw, rh = float(shape.get("width")) * ss / 2, float(shape.get("height")) * ss / 2
            start = float(shape.get("startAngle", 0))
            end = float(shape.get("endAngle", 360))
            for t in shape.findall("Transform"):
                v = self.eval_expr(t.get("value"), extra)
                if isinstance(v, (int, float)):
                    if t.get("target") == "endAngle":
                        end = float(v)
                    elif t.get("target") == "startAngle":
                        start = float(v)
            wstroke_el = shape.find("WeightedStroke")
            if wstroke_el is not None:
                thick = float(wstroke_el.get("thickness", 1))
                w_ss = max(1, int(round(thick * ss)))
                half = thick * ss / 2.0
                box = [cx - rw - half, cy - rh - half, cx + rw + half, cy + rh + half]
                raw_cols = wstroke_el.get("colors", "")
                if raw_cols.startswith("[") and raw_cols.endswith("]"):
                    col_list = (extra or {}).get(raw_cols[1:-1]) or []
                else:
                    col_list = raw_cols.split()
                cols = [_color(c, self.config) for c in col_list if c]
                raw_interp = wstroke_el.get("interpolate", "FALSE")
                if raw_interp.startswith("[") and raw_interp.endswith("]"):
                    interp = bool((extra or {}).get(raw_interp[1:-1], False))
                else:
                    interp = raw_interp.upper() == "TRUE"
                cap_round = wstroke_el.get("cap", "BUTT") == "ROUND"
                sweep = end - start
                if cols and sweep > 0.01:
                    if len(cols) == 1 or not interp:
                        # Single color or discrete segments
                        raw_w = wstroke_el.get("weights", "")
                        if raw_w.startswith("[") and raw_w.endswith("]"):
                            wts = (extra or {}).get(raw_w[1:-1]) or [1.0] * len(cols)
                        elif raw_w:
                            wts = [float(x) for x in raw_w.split()]
                        else:
                            wts = [1.0] * len(cols)
                        gap = float(wstroke_el.get("discreteGap", 0))
                        tot_w = sum(wts) or 1.0
                        avail = max(0.1, sweep - gap * max(0, len(cols) - 1))
                        cur = start
                        for idx, (col, wt) in enumerate(zip(cols, wts)):
                            seg = avail * (wt / tot_w)
                            if seg >= 359.9:
                                d.ellipse(box, outline=col, width=w_ss)
                            else:
                                d.arc(box, cur - 90, cur + seg - 90, fill=col, width=w_ss)
                                if cap_round:
                                    for ang in (cur, cur + seg):
                                        a = math.radians(ang - 90)
                                        ex, ey = cx + rw * math.cos(a), cy + rh * math.sin(a)
                                        d.ellipse([ex - half, ey - half, ex + half, ey + half], fill=col)
                            cur += seg + gap
                    else:
                        # Smooth interpolated color ramp along [start, end]
                        steps = max(24, int(abs(sweep) * 2))
                        for i in range(steps):
                            t0 = i / steps
                            t1 = (i + 1) / steps
                            pos = t0 * (len(cols) - 1)
                            ci = min(len(cols) - 2, int(pos))
                            f = pos - ci
                            c0, c1 = cols[ci], cols[ci + 1]
                            col = tuple(int(c0[k] + (c1[k] - c0[k]) * f) for k in range(4))
                            a0 = start + sweep * t0
                            a1 = start + sweep * t1
                            d.arc(box, a0 - 90, a1 - 90 + 0.4, fill=col, width=w_ss)
                        if cap_round:
                            for ang, col in ((start, cols[0]), (end, cols[-1])):
                                a = math.radians(ang - 90)
                                ex, ey = cx + rw * math.cos(a), cy + rh * math.sin(a)
                                d.ellipse([ex - half, ey - half, ex + half, ey + half], fill=col)
            else:
                half = thick * ss / 2.0
                box = [cx - rw - half, cy - rh - half, cx + rw + half, cy + rh + half]
                ps, pe = start - 90, end - 90
                if fill:
                    d.pieslice([cx - rw, cy - rh, cx + rw, cy + rh], ps, pe, fill=fill)
                if stroke:
                    sweep = end - start
                    if abs(sweep) >= 359.9:
                        d.ellipse(box, outline=stroke, width=max(1, int(round(thick * ss))))
                    elif abs(sweep) > 0.01:
                        d.arc(box, ps, pe, fill=stroke, width=max(1, int(round(thick * ss))))
                        if stroke_el is not None and stroke_el.get("cap") == "ROUND":
                            for ang in (start, end):
                                a = math.radians(ang - 90)
                                ex, ey = cx + rw * math.cos(a), cy + rh * math.sin(a)
                                d.ellipse([ex - half, ey - half, ex + half, ey + half], fill=stroke)
        elif shape.tag in ("Rectangle", "RoundRectangle"):
            box = [float(shape.get(k)) * ss for k in ("x", "y")]
            box += [(float(shape.get("x")) + float(shape.get("width"))) * ss,
                    (float(shape.get("y")) + float(shape.get("height"))) * ss]
            r = float(shape.get("cornerRadiusX", 0)) * ss if shape.tag == "RoundRectangle" else 0
            if r:
                d.rounded_rectangle(box, radius=r, fill=fill, outline=stroke,
                                    width=max(1, int(thick * ss)) if stroke else 1)
            else:
                d.rectangle(box, fill=fill, outline=stroke,
                            width=max(1, int(thick * ss)) if stroke else 1)
        elif shape.tag == "Line":
            x1, y1 = float(shape.get("startX", 0)) * ss, float(shape.get("startY", 0)) * ss
            x2, y2 = float(shape.get("endX", 0)) * ss, float(shape.get("endY", 0)) * ss
            if stroke:
                d.line([x1, y1, x2, y2], fill=stroke, width=max(1, int(thick * ss)))
        else:
            self._note(f"shape:{shape.tag}")

    def _bitmap_tile(self, text, font_el):
        # BitmapFont (family="traced"): compose the shipped bf_*.png
        # glyphs, tinted to the element colour and scaled so the glyph
        # cell height equals the element size (WFF BitmapFont scaling).
        from PIL import Image
        chars = self.bitmap_fonts.get(font_el.get("family"), {})
        if not chars:
            self._note(f"bitmapfont:{font_el.get('family')}")
            return None
        size = float(font_el.get("size", 20))
        color = _color(font_el.get("color"), self.config)
        parts, total_w = [], 0
        for ch in text:
            if ch not in chars:
                continue
            res, cw, chh = chars[ch]
            path = os.path.join(self.res_dir, "drawable", res + ".png")
            if not os.path.exists(path):
                path = os.path.join(self.res_dir, "drawable-nodpi", res + ".png")
            if not os.path.exists(path):
                self._note(f"bitmapfont-resource:{res}")
                continue
            glyph = Image.open(path).convert("RGBA")
            scale = size / chh if chh else 1.0
            nw, nh = max(1, int(round(cw * scale))), max(1, int(round(size)))
            glyph = glyph.resize((nw, nh), Image.LANCZOS)
            parts.append(self._tint(glyph, font_el.get("color")))
            total_w += nw
        if not parts:
            return None
        tile = Image.new("RGBA", (total_w, int(round(size))), (0, 0, 0, 0))
        x = 0
        for glyph in parts:
            tile.paste(glyph, (x, 0), glyph)
            x += glyph.width
        return tile

    def _text_tile(self, text, font_el, extra):
        from PIL import Image, ImageDraw
        if not text:
            return None
        if font_el is not None and font_el.tag == "BitmapFont":
            return self._bitmap_tile(text, font_el)
        size = float(font_el.get("size", 20)) if font_el is not None else 20
        color = _color(font_el.get("color"), self.config) if font_el is not None else (255, 255, 255, 255)
        f = self.font(size, font_el.get("family", "facefont") if font_el is not None else "facefont")
        spacing = 0
        if font_el is not None and font_el.get("letterSpacing"):
            try:
                spacing = float(font_el.get("letterSpacing"))
            except ValueError:
                spacing = 0
        tmp = ImageDraw.Draw(Image.new("RGBA", (4, 4)))
        if spacing:
            width = sum(f.getlength(ch) + spacing for ch in text)
        else:
            width = f.getlength(text)
        box = tmp.textbbox((0, 0), text, font=f)
        w = max(1, int(math.ceil(width)) + 4)
        h = max(1, int(box[3] - box[1]) + 4)
        tile = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        td = ImageDraw.Draw(tile)
        if spacing:
            cx = 2.0
            for ch in text:
                td.text((cx - box[0], 2 - box[1]), ch, font=f, fill=color)
                cx += f.getlength(ch) + spacing
        else:
            td.text((2 - box[0], 2 - box[1]), text, font=f, fill=color)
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
        x, y = ox + float(el.get("x", 0)), oy + float(el.get("y", 0))
        w, h = float(el.get("width", 0)), float(el.get("height", 0))
        angle = float(el.get("angle", 0) or 0) + self._transform_angle(el, extra)
        layer_target = canvas
        if angle:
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
        if angle:
            px = x + float(el.get("pivotX", 0.5)) * w
            py = y + float(el.get("pivotY", 0.5)) * h
            layer_target = layer_target.rotate(-angle, resample=Image.BICUBIC, center=(px, py))
            canvas.paste(layer_target, (0, 0), layer_target)

    def _text_circular(self, el, canvas, ox, oy, extra):
        from PIL import Image, ImageDraw
        font_el = el.find("Font")
        if font_el is None:
            font_el = el.find("BitmapFont")
        text = self.resolve_text(font_el, extra)
        if not text:
            return
        ss = 4
        cx = (ox + float(el.get("centerX"))) * ss
        cy = (oy + float(el.get("centerY"))) * ss
        r = float(el.get("width")) / 2.0 * ss
        start, end = float(el.get("startAngle", 0)), float(el.get("endAngle", 360))
        clockwise = el.get("direction", "CLOCKWISE") != "COUNTER_CLOCKWISE"
        size = float(font_el.get("size", 20)) if font_el is not None else 20
        family = font_el.get("family", "facefont") if font_el is not None else "facefont"
        color = _color(font_el.get("color"), self.config) if font_el is not None else (255, 255, 255, 255)
        f = self.font(size * ss, family)
        tmp = ImageDraw.Draw(Image.new("RGBA", (4, 4)))
        ref = tmp.textbbox((0, 0), "08A", font=f)
        ref_top, ref_bot = ref[1], ref[3]
        ref_h = max(1, int(ref_bot - ref_top) + 4 * ss)
        widths = [f.getlength(ch) for ch in text]
        total_ang = sum(widths) / max(r, 1) * 180 / math.pi
        align = el.get("align", "CENTER")
        if clockwise:
            span = (end - start) % 360 or 360
            if align == "START":
                cur = start
            elif align == "END":
                cur = start + span - total_ang
            else:
                cur = start + span / 2 - total_ang / 2
        else:
            span = (start - end) % 360 or 360
            if align == "START":
                cur = start
            elif align == "END":
                cur = start - span + total_ang
            else:
                cur = start - span / 2 + total_ang / 2
        # Render each glyph at ss=4 and downsample just its rotated tile (exact subpixel, 20x faster than full-canvas ss=4)
        for ch, chw in zip(text, widths):
            step = chw / max(r, 1) * 180 / math.pi
            a = cur + step / 2 if clockwise else cur - step / 2
            if ch.strip():
                ch_box = tmp.textbbox((0, 0), ch, font=f)
                w = max(1, int(math.ceil(max(chw, ch_box[2] - ch_box[0]))) + 4 * ss)
                tile = Image.new("RGBA", (w, ref_h), (0, 0, 0, 0))
                td = ImageDraw.Draw(tile)
                td.text(((w - chw) / 2.0, 2 * ss - ref_top), ch, font=f, fill=color)
                rad = math.radians(a)
                px, py = cx + r * math.sin(rad), cy - r * math.cos(rad)
                rot = -a if clockwise else 180 - a
                rotated = tile.rotate(rot, resample=Image.BICUBIC, expand=True)
                # Preserve exact subpixel fractional offset inside a ss-aligned crop box
                x0_ss = int(round(px - rotated.width / 2.0))
                y0_ss = int(round(py - rotated.height / 2.0))
                bx0 = (x0_ss // ss) * ss
                by0 = (y0_ss // ss) * ss
                bx1 = ((x0_ss + rotated.width + ss - 1) // ss) * ss
                by1 = ((y0_ss + rotated.height + ss - 1) // ss) * ss
                sub = Image.new("RGBA", (max(ss, bx1 - bx0), max(ss, by1 - by0)), (0, 0, 0, 0))
                sub.paste(rotated, (x0_ss - bx0, y0_ss - by0), rotated)
                small = sub.resize((sub.width // ss, sub.height // ss), Image.LANCZOS)
                canvas.paste(small, (bx0 // ss, by0 // ss), small)
            cur += step if clockwise else -step

    def tag_DigitalClock(self, el, canvas, ox, oy, extra):
        for child in el:
            if child.tag == "TimeText":
                self._time_text(child, canvas, ox, oy, extra)
            else:
                self.render_node(child, canvas, ox, oy, extra)

    def _time_text(self, el, canvas, ox, oy, extra):
        fmt = el.get("format", "hh:mm")
        hh, mm, ss = self.values["HOUR_1_12"], self.values["MINUTE"], self.values["SECOND"]
        if fmt == "hh":
            text = str(hh)
        elif fmt == "mm":
            text = f"{mm:02d}"
        elif fmt == "ss":
            text = f"{ss:02d}"
        else:
            text = fmt.replace("hh", str(hh)).replace("mm", f"{mm:02d}").replace("ss", f"{ss:02d}")
        font_el = el.find("Font")
        if font_el is None:
            font_el = el.find("BitmapFont")
        tile = self._text_tile(text, font_el, extra)
        x, y = ox + float(el.get("x", 0)), oy + float(el.get("y", 0))
        self._place_text(canvas, tile, x, y, float(el.get("width", 0)),
                         float(el.get("height", 0)), el.get("align", "CENTER"))

    def tag_AnalogClock(self, el, canvas, ox, oy, extra):
        from PIL import Image
        angles = {"HourHand": self.values["HOUR_ANGLE"],
                  "MinuteHand": self.values["MINUTE_ANGLE"],
                  "SecondHand": self.values["SECOND_ANGLE"]}
        for hand in el:
            if hand.tag not in angles:
                continue
            res = hand.get("resource")
            path = os.path.join(self.res_dir, "drawable", res + ".png")
            if not os.path.exists(path):
                self._note(f"missing-resource:{res}")
                continue
            x = ox + float(hand.get("x", 0)); y = oy + float(hand.get("y", 0))
            w, h = float(hand.get("width", 0)), float(hand.get("height", 0))
            tile = Image.open(path).convert("RGBA")
            if (tile.width, tile.height) != (int(w), int(h)):
                tile = tile.resize((max(1, int(w)), max(1, int(h))), Image.BICUBIC)
            tile = self._tint(tile, hand.get("tintColor"))
            layer = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
            self._paste(layer, tile, x, y)
            px = x + float(hand.get("pivotX", 0.5)) * w
            py = y + float(hand.get("pivotY", 0.5)) * h
            layer = layer.rotate(-angles[hand.tag], resample=Image.BICUBIC, center=(px, py))
            canvas.paste(layer, (0, 0), layer)

    def tag_Group(self, el, canvas, ox, oy, extra):
        from PIL import Image
        x, y = ox + float(el.get("x", 0)), oy + float(el.get("y", 0))
        w, h = float(el.get("width", 0)), float(el.get("height", 0))
        angle = float(el.get("angle", 0) or 0) + self._transform_angle(el, extra)
        alpha = self._alpha(el)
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
                px = x + float(el.get("pivotX", 0.5)) * w
                py = y + float(el.get("pivotY", 0.5)) * h
                target = target.rotate(-angle, resample=Image.BICUBIC, center=(px, py))
            canvas.paste(target, (0, 0), target)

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
                if not matched:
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
        # EMPTY-default: when sample=False (default, used for shipped
        # preview.png), no provider is present and the slot paints nothing.
        # Measurement-only sample mode (sample=True / XML_PREVIEW_SAMPLE=1)
        # binds stock sample data and walks the slot's own <Complication>.
        if el.find("BoundingArc") is not None:
            self._arc_index += 1
        else:
            self._slot_index += 1
        if not self.sample:
            return
        slot_id = el.get("slotId")
        payload = SAMPLE_SLOTS.get((self.slug, slot_id))
        if not payload:
            return
        want_type = payload.get("type")
        comp_extra = dict(extra or {})
        for k, v in payload.items():
            if k != "type":
                comp_extra[k] = v
        sx = ox + float(el.get("x", 0))
        sy = oy + float(el.get("y", 0))
        for comp in el.findall("Complication"):
            if comp.get("type") == want_type:
                for child in comp:
                    self.render_node(child, canvas, sx, sy, comp_extra)
                return

    def tag_ListConfiguration(self, el, canvas, ox, oy, extra):
        # Scene-level layout switch: render only the default option.
        want = self.config_default.get(el.get("id"))
        for opt in el.findall("ListOption"):
            if opt.get("id") == want:
                for child in opt:
                    self.render_node(child, canvas, ox, oy, extra)
                return
        self._note(f"listconfig-no-default:{el.get('id')}")

    def tag_Default(self, el, canvas, ox, oy, extra):
        for child in el:
            self.render_node(child, canvas, ox, oy, extra)

    def tag_ListOption(self, el, canvas, ox, oy, extra):
        for child in el:
            self.render_node(child, canvas, ox, oy, extra)

    def tag_UserConfigurations(self, el, canvas, ox, oy, extra):
        pass


def render_preview_from_xml(slug, sample=False):
    renderer = Renderer(slug, sample=sample)
    return renderer.render(), list(renderer.unsupported)


def main():
    import sys
    args = sys.argv[1:]
    sample = os.environ.get("XML_PREVIEW_SAMPLE") == "1"
    out_dir = None
    slugs = []
    i = 0
    while i < len(args):
        if args[i] == "--sample":
            sample = True
        elif args[i] == "--out-dir" and i + 1 < len(args):
            out_dir = args[i + 1]
            i += 1
        else:
            slugs.append(args[i])
        i += 1
    if not slugs:
        slugs = sorted(d for d in os.listdir(ROOT)
                       if os.path.exists(os.path.join(ROOT, d, "src", "main", "res", "raw", "watchface.xml")))
    if sample and not out_dir:
        out_dir = "/tmp/sample-previews"
    if out_dir:
        os.makedirs(out_dir, exist_ok=True)
    for slug in slugs:
        img, unsupported = render_preview_from_xml(slug, sample=sample)
        if out_dir:
            out = os.path.join(out_dir, f"{slug}.png")
        else:
            out = os.path.join(ROOT, slug, "src", "main", "res", "drawable", "preview.png")
        img.convert("RGBA").save(out)
        print(f"{slug}: wrote {out} sample={sample} unsupported={unsupported}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
