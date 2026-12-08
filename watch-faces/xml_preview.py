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
    "MINUTE": 9, "SECOND": 36, "MILLISECOND": 0, "SECOND_MILLISECOND": 36.0,
    "HOUR_ANGLE": (10 % 12) * 30 + 9 * 0.5 + 36 / 120.0,
    "MINUTE_ANGLE": 9 * 6 + 36 / 10.0, "SECOND_ANGLE": 36 * 6,
    "IS_24_HOUR_MODE": 0, "AMPM_STRING_SHORT": "AM",
    "DAY_OF_WEEK_S": "THU", "DAY_OF_WEEK_F": "Thursday", "DAY_OF_WEEK": 5, "DAY": 24, "DAY_Z": "24",
    "MONTH": 5, "MONTH_Z": "05", "MONTH_S": "MAY", "YEAR": 2018,
    "SECOND_Z": "36", "MINUTE_Z": "09", "TIMEZONE_ABB": "PDT",
}

KIND_SAMPLE = {}
ARC_SAMPLE = {}
SLOT_SAMPLE = {}
RANGED_FRACTION = {}

# Measurement-only sample payloads matching the stock Create-app previews
# (/tmp/wff-investigate/orig/<slug>.png). Used ONLY when sample_complications
# is explicitly enabled (--sample-complications / WFF_SAMPLE_COMPLICATIONS=1)
# for measuring slot-zone fidelity; shipped preview.png stays EMPTY-honest.
STOCK_SAMPLES = {
    ("expedition", "0"): dict(type="RANGED_VALUE", text="10", value=100, min=0, max=100, ranged_type=2, icon="wind"),
    ("expedition", "1"): dict(type="GOAL_PROGRESS", text="5,275", goal_value=5275, goal_target=7200, value=5275, min=0, max=7200, icon="shoe"),
    ("expedition", "arc0"): dict(type="RANGED_VALUE", text="28°", title="16", value=28, min=16, max=34, ranged_type=1, icon="cloud"),
    ("expedition", "arc1"): dict(type="RANGED_VALUE", text="100", value=100, min=0, max=100, ranged_type=2, icon="battery"),
    ("expedition", "arc2"): dict(type="RANGED_VALUE", text="0.85", value=68, min=0, max=100, ranged_type=2, icon="pin"),
    ("expedition", "arc3"): dict(type="RANGED_VALUE", text="65", value=25, min=0, max=100, ranged_type=1, icon="heart"),
    ("expedition", "arc8"): dict(type="SHORT_TEXT", text="10:10AM", icon="globe"),
    ("analog_arcs", "top"): dict(type="MONOCHROMATIC_IMAGE", icon="heart"),
    ("analog_arcs", "right"): dict(type="SHORT_TEXT", title="THU", text="MAY 24", icon="calendar"),
    ("analog_arcs", "left"): dict(type="RANGED_VALUE", text="68", value=36.0, min=0, max=100, ranged_type=1, icon="heart"),
    ("analog_arcs", "bottom"): dict(type="GOAL_PROGRESS", text="5,275", goal_value=5275, goal_target=8500, value=5275, min=0, max=8500, icon="shoe"),
    ("analog_arcs", "arc_nw"): dict(type="SHORT_TEXT", text="6:32PM", icon="sun"),
    ("analog_arcs", "arc_ne"): dict(type="SHORT_TEXT", text="UV 3", icon="sun"),
    ("analog_arcs", "arc_sw"): dict(type="GOAL_PROGRESS", text="500", goal_value=500, goal_target=1550, value=500, min=0, max=1550, icon="flame"),
    ("analog_arcs", "arc_se"): dict(type="RANGED_VALUE", text="28°", value=62, min=0, max=100, ranged_type=1, icon=None),
    ("curry", "wx"): dict(type="SHORT_TEXT", text="28°", icon=None),
    ("curry", "rim0"): dict(type="GOAL_PROGRESS", text="500", goal_value=500, goal_target=1800, value=500, min=0, max=1800, icon="flame"),
    ("curry", "rim1"): dict(type="RANGED_VALUE", text="65", value=32, min=0, max=100, ranged_type=1, icon="heart"),
    ("curry", "rim2"): dict(type="GOAL_PROGRESS", text="5,275", goal_value=5275, goal_target=8600, value=5275, min=0, max=8600, icon="shoe"),
    ("curry", "rim3"): dict(type="RANGED_VALUE", text="68", value=34, min=0, max=100, ranged_type=1, icon="heart"),
    ("corsa", "0"): dict(type="MONOCHROMATIC_IMAGE", icon="sparkle"),
    ("corsa", "1"): dict(type="RANGED_VALUE", text="68", value=68, min=0, max=100, ranged_type=2, icon="heart"),
    ("chronograph", "wx"): dict(type="SHORT_TEXT", text="28°", icon="cloud"),
    ("adventure", "0"): dict(type="RANGED_VALUE", text="68", value=35, min=0, max=100, ranged_type=1, icon="heart"),
    ("adventure", "1"): dict(type="GOAL_PROGRESS", text="5,275", goal_value=5275, goal_target=8000, value=5275, min=0, max=8000, icon="shoe"),
    ("adventure", "arc0"): dict(type="SHORT_TEXT", text="6:32PM", icon="sun"),
    ("adventure", "arc1"): dict(type="SHORT_TEXT", text="UV 3", icon="sun"),
    ("adventure", "arc2"): dict(type="GOAL_PROGRESS", text="1,500", goal_value=1500, goal_target=2000, value=1500, min=0, max=2000, icon="flame"),
    ("adventure", "arc3"): dict(type="SHORT_TEXT", text="FULL", icon="dot"),
    ("weave", "0"): dict(type="MONOCHROMATIC_IMAGE", icon="sparkle"),
    ("weave", "1"): dict(type="MONOCHROMATIC_IMAGE", icon="runner"),
    ("field", "datewin"): dict(type="SHORT_TEXT", title="THU", text="24", icon=None),
    ("time_in_time", "0"): dict(type="RANGED_VALUE", text="28°", value=65.5, min=0, max=100, ranged_type=1, icon="cloud"),
    ("time_in_time", "1"): dict(type="SHORT_TEXT", title="MAY", text="24", icon="calendar"),
    ("time_in_time", "2"): dict(type="RANGED_VALUE", text="68", value=36.2, min=0, max=100, ranged_type=1, icon="heart"),
    ("bedtime", "bedtimeArc"): dict(type="SHORT_TEXT", text="7:30AM", icon="alarm"),
    ("downtime", "downtime"): dict(type="SHORT_TEXT", text="5,275", icon="shoe"),
    ("downtime", "downtimeArc"): dict(type="SHORT_TEXT", text="MAGGIE", icon=None),
    ("school", "school"): dict(type="SHORT_TEXT", text="5,275", icon="shoe"),
    ("school", "nameArc"): dict(type="SHORT_TEXT", text="MAGGIE", icon=None),
    ("large_scale", "0"): dict(type="RANGED_VALUE", text="68", value=36.3, min=0, max=100, ranged_type=1, icon="heart"),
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
    if name == "heart":
        # Standard Material heart proportions (~1.1:1 width:height)
        r = s * 0.225
        d.ellipse([cx - r * 1.78, cy - r * 1.35, cx + r * 0.22, cy + r * 0.65], fill=c)
        d.ellipse([cx - r * 0.22, cy - r * 1.35, cx + r * 1.78, cy + r * 0.65], fill=c)
        d.polygon([(cx - r * 1.62, cy - r * 0.05), (cx + r * 1.62, cy - r * 0.05), (cx, cy + r * 1.72)], fill=c)
    elif name == "sparkle":
        # 4-point Gemini/Material sparkle (curved concave diamond)
        ro = s * 0.49
        pts = []
        for i in range(64):
            th = 2 * math.pi * i / 64.0
            # Astroid-like concave 4-point star: |x|^0.72 + |y|^0.72 = 1
            ct, st = math.cos(th), math.sin(th)
            denom = (abs(ct) ** 0.72 + abs(st) ** 0.72) ** (1.0 / 0.72)
            r = ro / max(denom, 1e-6)
            pts.append((cx + r * ct, cy + r * st))
        d.polygon(pts, fill=c)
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
    elif name == "shoe":
        d.polygon([
            (s * 0.10, s * 0.68), (s * 0.22, s * 0.32), (s * 0.40, s * 0.30),
            (s * 0.54, s * 0.50), (s * 0.88, s * 0.58), (s * 0.90, s * 0.74), (s * 0.10, s * 0.74)
        ], fill=c)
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
        lw = max(2, int(s * 0.08))
        d.ellipse([s * 0.10, s * 0.10, s * 0.90, s * 0.90], outline=c, width=lw)
        d.ellipse([s * 0.30, s * 0.10, s * 0.70, s * 0.90], outline=c, width=lw)
        d.line([s * 0.10, cy, s * 0.90, cy], fill=c, width=lw)
    elif name == "alarm":
        lw = max(2, int(s * 0.09))
        d.ellipse([s * 0.16, s * 0.22, s * 0.84, s * 0.90], outline=c, width=lw)
        d.line([cx, cy + s * 0.06, cx, cy - s * 0.16], fill=c, width=lw)
        d.line([cx, cy + s * 0.06, cx + s * 0.16, cy + s * 0.14], fill=c, width=lw)
        d.line([s * 0.14, s * 0.22, s * 0.30, s * 0.10], fill=c, width=lw)
        d.line([s * 0.86, s * 0.22, s * 0.70, s * 0.10], fill=c, width=lw)
    elif name == "runner":
        # Material directions_run silhouette
        d.ellipse([s * 0.56, s * 0.10, s * 0.76, s * 0.30], fill=c)
        lw = max(3, int(s * 0.12))
        # torso leaning forward-right
        d.line([s * 0.54, s * 0.34, s * 0.42, s * 0.58], fill=c, width=lw)
        # back arm & front arm
        d.line([s * 0.24, s * 0.42, s * 0.42, s * 0.32, s * 0.56, s * 0.34, s * 0.68, s * 0.46, s * 0.84, s * 0.44], fill=c, width=max(2, int(s * 0.10)))
        # back leg & front leg
        d.line([s * 0.42, s * 0.58, s * 0.28, s * 0.72, s * 0.12, s * 0.68], fill=c, width=max(2, int(s * 0.11)))
        d.line([s * 0.42, s * 0.58, s * 0.62, s * 0.68, s * 0.66, s * 0.90], fill=c, width=max(2, int(s * 0.11)))
    elif name == "wind":
        lw = max(2, int(s * 0.09))
        for fy in (0.30, 0.52, 0.74):
            d.line([s * 0.14, s * fy, s * 0.82, s * fy], fill=c, width=lw)
    elif name == "battery":
        lw = max(2, int(s * 0.08))
        d.rounded_rectangle([s * 0.28, s * 0.20, s * 0.72, s * 0.88], radius=s * 0.06, fill=c)
        d.rectangle([s * 0.40, s * 0.10, s * 0.60, s * 0.22], fill=c)
    elif name == "pin":
        lw = max(2, int(s * 0.09))
        d.ellipse([s * 0.24, s * 0.14, s * 0.76, s * 0.66], outline=c, width=lw)
        d.line([cx, s * 0.66, cx, s * 0.88], fill=c, width=lw)
    else:
        r = s * 0.34
        d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=c)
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
    def __init__(self, slug, sample_complications=False):
        self.slug = slug
        self.sample_complications = bool(sample_complications)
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

        def val_sub(m):
            k = m.group(1)
            if k not in values:
                return "None" if k.startswith("COMPLICATION.") else "0"
            v = values[k]
            if v is None:
                return "None"
            return repr(v) if isinstance(v, str) else str(v)

        s = re.sub(r"\[CONFIGURATION\.([\w]+)\.(\d+)\]", cfg_sub, expr)
        s = re.sub(r"\[([A-Z_0-9.]+)\]", val_sub, s)
        s = s.replace("&&", " and ").replace("||", " or ")
        s = re.sub(r"\bnull\b", "None", s)
        s = re.sub(r"\btrue\b", "True", s, flags=re.IGNORECASE)
        s = re.sub(r"\bfalse\b", "False", s, flags=re.IGNORECASE)
        s = re.sub(r"(?<![<>=!])=(?!=)", "==", s)
        s = re.sub(r"!(?!=)", " not ", s)
        env = {"floor": math.floor, "ceil": math.ceil, "round": round,
               "clamp": lambda v, lo, hi: max(lo, min(hi, v)),
               "min": min, "max": max, "abs": abs}
        try:
            return eval(s, {"__builtins__": {}}, env)
        except Exception:
            self._note(f"expression:{expr[:60]}")
            return None

    def resolve_text(self, font_el, extra=None):
        if font_el is None:
            return ""
        upper_el = font_el.find("Upper")
        if upper_el is not None:
            return self.resolve_text(upper_el, extra).upper()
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
            if not self.sample_complications or not extra:
                # No provider image in an EMPTY slot: render nothing.
                self._note(f"complication-image:{res}")
                return
            key = res.strip("[]")
            icon_name = extra.get(key)
            if not icon_name:
                return
            tint = _color(el.get("tintColor"), self.config) if el.get("tintColor") else (255, 255, 255, 255)
            alpha = self._alpha(el)
            col = (tint[0], tint[1], tint[2], tint[3] * alpha // 255)
            tile = _draw_sample_icon(icon_name, w, h, col)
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
            return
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
        angle = self._transform_angle(el, extra)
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
        pad = 2
        w = int(float(el.get("width", 0))) or 450
        h = int(float(el.get("height", 0))) or 450
        layer = Image.new("RGBA", (max(1, (w + 2 * pad) * ss), max(1, (h + 2 * pad) * ss)), (0, 0, 0, 0))
        d = ImageDraw.Draw(layer)
        for shape in el:
            if shape.tag in ("Transform", "Variant"):
                continue
            self._draw_shape(d, shape, ss, extra, pad * ss)
        layer = layer.resize((w + 2 * pad, h + 2 * pad), Image.BICUBIC)
        angle = self._transform_angle(el, extra)
        if angle:
            full = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
            self._paste(full, layer, x - pad, y - pad)
            px = x + float(el.get("pivotX", 0.5)) * w
            py = y + float(el.get("pivotY", 0.5)) * h
            full = full.rotate(-angle, resample=Image.BICUBIC, center=(px, py))
            canvas.paste(full, (0, 0), full)
        else:
            self._paste(canvas, layer, x - pad, y - pad)

    def _draw_shape(self, d, shape, ss, extra, off=0):
        fill_el, stroke_el = shape.find("Fill"), shape.find("Stroke")
        fill = _color(fill_el.get("color"), self.config) if fill_el is not None else None
        stroke = _color(stroke_el.get("color"), self.config) if stroke_el is not None else None
        thick = float(stroke_el.get("thickness", 1)) if stroke_el is not None else 1
        if fill is not None and fill[3] == 0:
            fill = None
        if stroke is not None and stroke[3] == 0:
            stroke = None
        if shape.tag == "Ellipse":
            box = [float(shape.get(k)) * ss + off for k in ("x", "y")]
            box += [(float(shape.get("x")) + float(shape.get("width"))) * ss + off,
                    (float(shape.get("y")) + float(shape.get("height"))) * ss + off]
            if fill:
                d.ellipse(box, fill=fill)
            if stroke:
                d.ellipse(box, outline=stroke, width=max(1, int(thick * ss)))
        elif shape.tag == "Arc":
            cx, cy = float(shape.get("centerX")) * ss + off, float(shape.get("centerY")) * ss + off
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
            box = [cx - rw, cy - rh, cx + rw, cy + rh]
            ps, pe = start - 90, end - 90
            if fill:
                d.pieslice(box, ps, pe, fill=fill)
            if stroke:
                t_px = thick * ss
                # WFF Arc strokes are centered on the width x height ellipse;
                # PIL ImageDraw.arc strokes inward from box, so expand by t_px/2.
                sbox = [cx - rw - t_px / 2, cy - rh - t_px / 2, cx + rw + t_px / 2, cy + rh + t_px / 2]
                ccw = shape.get("direction") == "COUNTER_CLOCKWISE"
                if ccw:
                    ps, pe = end - 90, start - 90
                if abs((end - start) % 360) < 0.01 and abs(end - start) >= 359.9:
                    d.ellipse(sbox, outline=stroke, width=max(1, int(round(t_px))))
                elif abs(end - start) > 0.01:
                    d.arc(sbox, ps, pe, fill=stroke, width=max(1, int(round(t_px))))
                    if stroke_el is not None and stroke_el.get("cap") == "ROUND":
                        for ang in (start, end):
                            a = math.radians(ang - 90)
                            ex, ey = cx + rw * math.cos(a), cy + rh * math.sin(a)
                            r = t_px / 2
                            d.ellipse([ex - r, ey - r, ex + r, ey + r], fill=stroke)
        elif shape.tag in ("Rectangle", "RoundRectangle"):
            box = [float(shape.get(k)) * ss + off for k in ("x", "y")]
            box += [(float(shape.get("x")) + float(shape.get("width"))) * ss + off,
                    (float(shape.get("y")) + float(shape.get("height"))) * ss + off]
            r = float(shape.get("cornerRadiusX", 0)) * ss if shape.tag == "RoundRectangle" else 0
            if r:
                d.rounded_rectangle(box, radius=r, fill=fill, outline=stroke,
                                    width=max(1, int(thick * ss)) if stroke else 1)
            else:
                d.rectangle(box, fill=fill, outline=stroke,
                            width=max(1, int(thick * ss)) if stroke else 1)
        elif shape.tag == "Line":
            x1, y1 = float(shape.get("startX", 0)) * ss + off, float(shape.get("startY", 0)) * ss + off
            x2, y2 = float(shape.get("endX", 0)) * ss + off, float(shape.get("endY", 0)) * ss + off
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
        alpha = self._alpha(el)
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
                px = x + float(el.get("pivotX", 0.5)) * w
                py = y + float(el.get("pivotY", 0.5)) * h
                layer_target = layer_target.rotate(-angle, resample=Image.BICUBIC, center=(px, py))
            canvas.paste(layer_target, (0, 0), layer_target)

    def _text_circular(self, el, canvas, ox, oy, extra):
        from PIL import Image
        font_el = el.find("Font")
        if font_el is None:
            font_el = el.find("BitmapFont")
        text = self.resolve_text(font_el, extra)
        if not text:
            return
        cx = ox + float(el.get("centerX"))
        cy = oy + float(el.get("centerY"))
        r = float(el.get("width")) / 2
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
        widths = [f.getlength(ch) + spacing for ch in text]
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
        color = _color(font_el.get("color"), self.config) if font_el is not None else (255, 255, 255, 255)
        tmp = ImageDraw.Draw(Image.new("RGBA", (4, 4)))
        ref_box = tmp.textbbox((0, 0), "H0", font=f)
        line_h = max(1, int(ref_box[3] - ref_box[1]) + 4)
        for ch, chw in zip(text, widths):
            step = chw / max(r, 1) * 180 / math.pi
            a = cur + step / 2 if clockwise else cur - step / 2
            if not ch.strip():
                cur += step if clockwise else -step
                continue
            gw = max(1, int(math.ceil(f.getlength(ch))) + 4)
            tile = Image.new("RGBA", (gw, line_h), (0, 0, 0, 0))
            ImageDraw.Draw(tile).text((2, 2 - ref_box[1]), ch, font=f, fill=color)
            rad = math.radians(a)
            px, py = cx + r * math.sin(rad), cy - r * math.cos(rad)
            rot = -a if clockwise else 180 - a
            rotated = tile.rotate(rot, resample=Image.BICUBIC, expand=True)
            self._paste(canvas, rotated, px - rotated.width / 2, py - rotated.height / 2)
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
        if fmt in ("hh", "h"):
            text = f"{hh:02d}" if fmt == "hh" else str(hh)
        elif fmt == "mm":
            text = f"{mm:02d}"
        elif fmt == "ss":
            text = f"{ss:02d}"
        else:
            text = fmt.replace("hh", f"{hh:02d}").replace("h", str(hh)).replace("mm", f"{mm:02d}").replace("ss", f"{ss:02d}")
        font_el = el.find("Font")
        if font_el is None:
            font_el = el.find("BitmapFont")
        tile = self._text_tile(text, font_el, extra)
        x, y = ox + float(el.get("x", 0)), oy + float(el.get("y", 0))
        self._place_text(canvas, tile, x, y, float(el.get("width", 0)),
                         float(el.get("height", 0)), el.get("align", "CENTER"))

    def tag_AnalogClock(self, el, canvas, ox, oy, extra):
        from PIL import Image
        ax = ox + float(el.get("x", 0))
        ay = oy + float(el.get("y", 0))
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
            x = ax + float(hand.get("x", 0)); y = ay + float(hand.get("y", 0))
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
        angle = self._transform_angle(el, extra)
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
                if not matched:
                    for gc in child:
                        self.render_node(gc, canvas, ox, oy, extra)
            elif child.tag != "Expressions":
                self.render_node(child, canvas, ox, oy, extra)

    def tag_Compare(self, el, canvas, ox, oy, extra):
        for gc in el:
            self.render_node(gc, canvas, ox, oy, extra)

    def tag_ComplicationSlot(self, el, canvas, ox, oy, extra):
        # EMPTY-default: no provider is present, so no Complication
        # layout is provider-rendered and the slot paints nothing.
        # Measurement-only sample rendering runs ONLY when explicitly enabled
        # via sample_complications=True (--sample-complications / WFF_SAMPLE_COMPLICATIONS=1).
        if el.find("BoundingArc") is not None:
            self._arc_index += 1
        else:
            self._slot_index += 1
        if not self.sample_complications:
            return
        sid = el.get("slotId")
        sample = STOCK_SAMPLES.get((self.slug, sid))
        if not sample:
            return
        want_type = sample.get("type", "SHORT_TEXT")
        comp = None
        for c in el.findall("Complication"):
            if c.get("type") == want_type:
                comp = c
                break
        if comp is None:
            return
        sx, sy = ox + float(el.get("x", 0)), oy + float(el.get("y", 0))
        comp_extra = dict(extra) if extra else {}
        comp_extra["COMPLICATION.TEXT"] = sample.get("text")
        comp_extra["COMPLICATION.TITLE"] = sample.get("title")
        comp_extra["COMPLICATION.MONOCHROMATIC_IMAGE"] = sample.get("icon")
        comp_extra["COMPLICATION.SMALL_IMAGE"] = sample.get("small_icon") or sample.get("icon")
        comp_extra["COMPLICATION.PHOTO_IMAGE"] = sample.get("photo")
        comp_extra["COMPLICATION.RANGED_VALUE_VALUE"] = sample.get("value", 0)
        comp_extra["COMPLICATION.RANGED_VALUE_MIN"] = sample.get("min", 0)
        comp_extra["COMPLICATION.RANGED_VALUE_MAX"] = sample.get("max", 100)
        comp_extra["COMPLICATION.RANGED_VALUE_TYPE"] = sample.get("ranged_type", 2)
        comp_extra["COMPLICATION.GOAL_PROGRESS_VALUE"] = sample.get("goal_value", sample.get("value", 0))
        comp_extra["COMPLICATION.GOAL_PROGRESS_TARGET_VALUE"] = sample.get("goal_target", sample.get("max", 100))
        for child in comp:
            self.render_node(child, canvas, sx, sy, comp_extra)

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


def render_preview_from_xml(slug, sample_complications=False):
    renderer = Renderer(slug, sample_complications=sample_complications)
    return renderer.render(), list(renderer.unsupported)


def _slot_zones(slug):
    xml_path = os.path.join(ROOT, slug, "src", "main", "res", "raw", "watchface.xml")
    root = ET.parse(xml_path).getroot()
    zones = []
    for s in root.iter("ComplicationSlot"):
        sid = s.get("slotId")
        sx, sy = float(s.get("x", 0)), float(s.get("y", 0))
        sw, sh = float(s.get("width", 0)), float(s.get("height", 0))
        oval = s.find("BoundingOval")
        box = s.find("BoundingBox")
        arc = s.find("BoundingArc")
        if oval is not None:
            zones.append((sid, "oval", (sx + float(oval.get("x", 0)), sy + float(oval.get("y", 0)),
                                        float(oval.get("width", sw)), float(oval.get("height", sh)))))
        elif box is not None:
            zones.append((sid, "box", (sx + float(box.get("x", 0)), sy + float(box.get("y", 0)),
                                       float(box.get("width", sw)), float(box.get("height", sh)))))
        elif arc is not None:
            zones.append((sid, "arc", (sx + float(arc.get("centerX", 0)), sy + float(arc.get("centerY", 0)),
                                       float(arc.get("width", 0)), float(arc.get("thickness", 16)),
                                       float(arc.get("startAngle", 0)), float(arc.get("endAngle", 360)))))
    return zones


def _in_zone(x, y, kind, g):
    if kind == "oval":
        bx, by, bw, bh = g
        cx, cy, rx, ry = bx + bw / 2.0, by + bh / 2.0, bw / 2.0, bh / 2.0
        return rx > 0 and ry > 0 and ((x - cx) / rx) ** 2 + ((y - cy) / ry) ** 2 <= 1.0
    if kind == "box":
        bx, by, bw, bh = g
        return bx <= x <= bx + bw and by <= y <= by + bh
    cx, cy, aw, th, a0, a1 = g
    dx, dy = x - cx, y - cy
    r = math.hypot(dx, dy)
    if abs(r - aw / 2.0) > th / 2.0 + 2.0:
        return False
    ang = (math.degrees(math.atan2(dx, -dy)) + 360.0) % 360.0
    lo, hi = a0 % 360.0, a1 % 360.0
    if a1 < a0 and (a0 - a1) < 180.0:
        lo, hi = hi, lo
    return (lo <= ang <= hi) if lo <= hi else (ang >= lo or ang <= hi)


def score_slot_zones(slug, sample_complications=False, orig_dir="/tmp/wff-investigate/orig"):
    """Return (slot_pct, non_slot_pct, total_pct, per_slot_dict) pixdiff (>30/255 mean RGB)."""
    from PIL import Image
    orig = Image.open(os.path.join(orig_dir, f"{slug}.png")).convert("RGB").resize((450, 450), Image.LANCZOS)
    img, _ = render_preview_from_xml(slug, sample_complications=sample_complications)
    prev = img.convert("RGB")
    op, pp = orig.load(), prev.load()
    zones = _slot_zones(slug)
    tot_n = tot_big = slot_n = slot_big = non_n = non_big = 0
    per = {z[0]: [0, 0] for z in zones}
    for y in range(450):
        for x in range(450):
            if (x - 225) ** 2 + (y - 225) ** 2 > 220 ** 2:
                continue
            a, b = op[x, y], pp[x, y]
            big = 1 if (abs(a[0] - b[0]) + abs(a[1] - b[1]) + abs(a[2] - b[2])) > 90 else 0
            tot_n += 1
            tot_big += big
            hit = False
            for sid, kind, g in zones:
                if _in_zone(x, y, kind, g):
                    per[sid][0] += 1
                    per[sid][1] += big
                    hit = True
            if hit:
                slot_n += 1
                slot_big += big
            else:
                non_n += 1
                non_big += big
    per_pct = {sid: 100.0 * v[1] / max(v[0], 1) for sid, v in per.items()}
    return (100.0 * slot_big / max(slot_n, 1),
            100.0 * non_big / max(non_n, 1),
            100.0 * tot_big / max(tot_n, 1),
            per_pct)


def main():
    import argparse
    ap = argparse.ArgumentParser(description="Render WFF watchface previews from watchface.xml")
    ap.add_argument("slugs", nargs="*")
    ap.add_argument("--sample-complications", action="store_true",
                    help="Measurement-only sample complication rendering (never overwrites shipped preview.png)")
    ap.add_argument("--score", action="store_true",
                    help="Score slot-zone pixdiff vs stock previews in both sample-mode and EMPTY mode")
    ap.add_argument("--out-dir", default=None,
                    help="Write rendered PNGs to this directory instead of res/drawable/preview.png")
    ap.add_argument("--orig-dir", default="/tmp/wff-investigate/orig")
    args = ap.parse_args()
    sample_mode = args.sample_complications or os.environ.get("WFF_SAMPLE_COMPLICATIONS") == "1"
    slugs = args.slugs
    if not slugs:
        slugs = sorted(d for d in os.listdir(ROOT)
                       if os.path.exists(os.path.join(ROOT, d, "src", "main", "res", "raw", "watchface.xml")))
    if args.score:
        for slug in slugs:
            s_slot, s_non, s_tot, s_per = score_slot_zones(slug, sample_complications=True, orig_dir=args.orig_dir)
            e_slot, e_non, e_tot, _ = score_slot_zones(slug, sample_complications=False, orig_dir=args.orig_dir)
            det = " ".join(f"{k}:{v:.1f}%" for k, v in s_per.items())
            print(f"{slug:13s} sample_slot={s_slot:5.2f}%  EMPTY_slot={e_slot:5.2f}%  non_slot={s_non:5.2f}%  [{det}]")
            if args.out_dir:
                os.makedirs(args.out_dir, exist_ok=True)
                img, _ = render_preview_from_xml(slug, sample_complications=True)
                img.convert("RGBA").save(os.path.join(args.out_dir, f"{slug}.png"))
        return 0
    if sample_mode and not args.out_dir:
        raise SystemExit("Refusing to overwrite shipped preview.png in sample mode; pass --out-dir or --score")
    for slug in slugs:
        img, unsupported = render_preview_from_xml(slug, sample_complications=sample_mode)
        if args.out_dir:
            os.makedirs(args.out_dir, exist_ok=True)
            out = os.path.join(args.out_dir, f"{slug}.png")
        else:
            out = os.path.join(ROOT, slug, "src", "main", "res", "drawable", "preview.png")
        img.convert("RGBA").save(out)
        print(f"{slug}: wrote {out} unsupported={unsupported}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
