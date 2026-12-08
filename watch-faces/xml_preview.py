#!/usr/bin/env python3
"""Render preview.png by interpreting a face's own res/raw/watchface.xml.

preview == live by construction: nothing here is drawn per-face.  The
renderer walks the XML Scene in document order and paints exactly what
the XML declares, at the fixed preview instant (PREVIEW_TIME 10:09:36,
sample date THU 24 MAY) in active mode.

Supported: PartImage (bitmap assets, tint, alpha, angle Transform),
PartDraw (Arc/Ellipse/Rectangle/RoundRectangle/Line with stroke/fill,
Linear/Radial/SweepGradient fills, WeightedStroke flattened to its
first colour, Transform endAngle/startAngle), Text/TimeText/PartText
with the shipped res/font/facefont.ttf (size, alignment, letterSpacing,
lineHeight, weight stroke for BLACK/EXTRA_BOLD, PartText angle),
BitmapFont text from the face's bf_*.png glyphs + Character widths,
TextCircular (elliptical radii, direction, align), Group (x/y translate
+ angle Transform around pivot), AnalogClock / DigitalClock hands
(resource or child PartImage, rotated to 10:09:36) and time text,
ComplicationSlot rendered through the slot's own Complication layout
for its DefaultProviderPolicy type using the same sample-value table
the previous hand-drawn preview used, with own sample provider icons
(heart/shoe/sun by sample value) tinted by the PartImage tintColor,
Condition/Compare on sample/time values, and [HOUR]/[MINUTE]/[SECOND]
style expression arithmetic (floor/clamp/%/comparisons).

Logged as unsupported (per face, see UNSUPPORTED_LOG): PHOTO_IMAGE
complication placeholders (no sample bitmap exists), ambient Variants
(active mode only, by design), and any expression/tag the evaluator
cannot resolve (the element is skipped, never invented).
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

KIND_SAMPLE = {"hr": "68", "steps": "5,275", "weather": "28°", "sec": "36",
               "generic": "68", "comp_hr": "68", "comp_steps": "5,275",
               "ring_hr": "68"}
ARC_SAMPLE = {"track": ["5,275"], "modular": ["78", "68", "5,275", "70"],
              "bold_utility": ["100", "5,275", "68", "28°"],
              "concentric": ["28°", "68", "0.85", "65"],
              "expedition": ["28°", "100", "0.85", "65"],
              "corsa": ["68", "5,275", "28°", "70"],
              "active": ["78", "52-137", "5,275", "70"]}
SLOT_SAMPLE = {
    "abstract": ["68"], "analog": ["68"], "shapes": ["68"],
    "adventure": ["68", "5,275"], "analog_arcs": ["68", "24", "68", "5,275"],
    "pacific": ["68", "68"], "corsa": ["sparkle", "68"], "ink": ["68"] * 4,
    "rotation": ["68"] * 4, "weave": ["68"] * 3, "modular": ["68"] * 3,
    "expedition": ["68", "5,275"], "colorform": ["68"], "active": ["68"] * 5,
    "reveal": ["500", "6:32", "5,275", "68", "28°", "run"], "time_in_time": ["28°", "24", "68"],
    "large_scale": ["68", "68"], "bold_utility": ["36", "68"],
    "chronograph": ["28°"], "curry": ["28°"], "field": ["24"],
    "prime": ["68"], "downtime": ["68"], "school": ["68"],
    "bedtime": ["68"], "track": ["5,275"], "create": ["68"] * 4,
}
RANGED_FRACTION = {"68": 0.68, "5,275": 0.5275, "28°": 0.70, "78": 0.78,
                   "52-137": 0.38, "70": 0.70, "100": 1.0, "0.85": 0.85,
                   "65": 0.65, "36": 0.36, "24": 0.24}

UNSUPPORTED_LOG = {}


def _color(value, config, renderer=None, extra=None):
    if value is None:
        return (255, 255, 255, 255)
    if "extractColor" in value and renderer is not None:
        inner = re.search(r"extractColor\((.*)\)\s*$", value.strip())
        if inner:
            resolved = renderer.eval_expr(inner.group(1), extra)
            if isinstance(resolved, str) and resolved.startswith("#"):
                value = resolved
            else:
                renderer._note(f"extractColor-unsupported:{value[:40]}")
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
    def __init__(self, slug):
        self.slug = slug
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
        bf_root = self.root.find("BitmapFonts")
        if bf_root is not None:
            for bf in bf_root.findall("BitmapFont"):
                chars = {}
                for ch in bf.findall("Character"):
                    try:
                        chars[ch.get("name")] = (ch.get("resource"),
                                                 float(ch.get("width", 0)),
                                                 float(ch.get("height", 0)))
                    except (TypeError, ValueError):
                        continue
                if chars:
                    self.bitmap_fonts[bf.get("name")] = chars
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

        s = re.sub(r"\[CONFIGURATION\.([\w]+)\.(\d+)\]", cfg_sub, expr)
        s = re.sub(r"\[([A-Z_0-9.]+)\]",
                   lambda m: repr(values[m.group(1)]) if isinstance(values.get(m.group(1)), str)
                   else str(values.get(m.group(1), 0)), s)
        s = s.replace("&&", " and ").replace("||", " or ")
        s = re.sub(r"(?<![<>=!])=(?!=)", "==", s)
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

    def font(self, size):
        size = max(1, int(round(float(size))))
        if size in self._font_cache:
            return self._font_cache[size]
        from PIL import ImageFont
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
        self._font_cache[size] = f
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
        from PIL import Image
        tint = _color(tint_value, self.config)
        alpha = tile.split()[3]
        solid = Image.new("RGBA", tile.size, tint[:3] + (255,))
        solid.putalpha(alpha.point(lambda a: a * tint[3] // 255))
        return solid

    def _sample_icon_tile(self, resource, w, h, tint_value, extra):
        """Own sample provider icon, tinted like live (PartImage tintColor).

        Icon choice follows the slot sample value, mirroring the
        generator's preview icon paths: steps -> shoe, degrees ->
        sun, otherwise heart-rate heart.  PHOTO_IMAGE has no sample
        bitmap: a neutral placeholder is drawn and logged.
        """
        from PIL import Image, ImageDraw
        if "PHOTO_IMAGE" in resource:
            self._note("complication-image:photo-placeholder")
            tile = Image.new("RGBA", (max(1, int(w)), max(1, int(h))), (90, 90, 100, 255))
            d = ImageDraw.Draw(tile)
            d.polygon([(w * .15, h * .8), (w * .42, h * .45), (w * .58, h * .62),
                       (w * .72, h * .5), (w * .88, h * .8)], fill=(200, 200, 210, 255))
            d.ellipse([w * .62, h * .15, w * .8, h * .33], fill=(230, 220, 160, 255))
            return tile
        sample = ""
        if extra:
            sample = str(extra.get("COMPLICATION.TEXT", ""))
        ss = 3
        W, H = max(2, int(w * ss)), max(2, int(h * ss))
        tile = Image.new("RGBA", (W, H), (0, 0, 0, 0))
        d = ImageDraw.Draw(tile)
        col = (255, 255, 255, 255)
        if sample == "sparkle":
            # four-point sparkle glyph (own drawing)
            cx, cy = W / 2, H / 2
            pts = [(cx, cy - H * .48), (cx + W * .10, cy - H * .10), (cx + W * .48, cy),
                   (cx + W * .10, cy + H * .10), (cx, cy + H * .48), (cx - W * .10, cy + H * .10),
                   (cx - W * .48, cy), (cx - W * .10, cy - H * .10)]
            d.polygon(pts, fill=col)
            tile = tile.resize((max(1, int(w)), max(1, int(h))), Image.BICUBIC)
            return self._tint(tile, tint_value) if tint_value else tile
        if sample == "run":
            # runner glyph (stick figure, own drawing)
            cx, cy = W / 2, H / 2
            d.ellipse([cx + W * .05, cy - H * .38, cx + W * .22, cy - H * .21], fill=col)
            for (a, b) in [((0.02, -0.18), (-0.20, 0.02)), ((0.02, -0.18), (0.22, -0.02)), ((0.22, -0.02), (0.30, -0.20)), ((0.02, -0.18), (-0.05, 0.10)), ((-0.05, 0.10), (0.12, 0.28)), ((0.12, 0.28), (0.26, 0.34)), ((-0.05, 0.10), (-0.24, 0.26)), ((-0.24, 0.26), (-0.16, 0.38))]:
                d.line([cx + a[0] * W, cy + a[1] * H, cx + b[0] * W, cy + b[1] * H], fill=col, width=max(2, int(W * .09)))
            tile = tile.resize((max(1, int(w)), max(1, int(h))), Image.BICUBIC)
            return self._tint(tile, tint_value) if tint_value else tile
        if sample == "500":
            # calorie drop/flame glyph (own drawing)
            pts = [(W * .5, H * .05), (W * .78, H * .45), (W * .85, H * .68),
                   (W * .68, H * .92), (W * .5, H * .97), (W * .32, H * .92),
                   (W * .15, H * .68), (W * .22, H * .45)]
            d.polygon(pts, fill=col)
            d.ellipse([W * .38, H * .55, W * .62, H * .88], fill=col)
            tile = tile.resize((max(1, int(w)), max(1, int(h))), Image.BICUBIC)
            return self._tint(tile, tint_value) if tint_value else tile
        if "5,275" in sample or "steps" in sample.lower():
            # shoe: sole + upper (generator _shoe_glyph path, simplified)
            pts = [(W * .02, H * .78), (W * .06, H * .52), (W * .28, H * .30),
                   (W * .48, H * .34), (W * .72, H * .48), (W * .96, H * .66),
                   (W * .98, H * .78)]
            d.polygon(pts, fill=col)
            d.rounded_rectangle([0, H * .74, W, H * .94], radius=H * .08, fill=col)
        elif "°" in sample or ":" in sample:
            # sun: disc + rays
            cx, cy, r = W / 2, H / 2, W * .22
            d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=col)
            for k in range(8):
                a = k * math.pi / 4
                d.line([cx + W * .32 * math.cos(a), cy + H * .32 * math.sin(a),
                        cx + W * .46 * math.cos(a), cy + H * .46 * math.sin(a)],
                       fill=col, width=max(2, int(W * .07)))
        else:
            # heart (Material favorite outline, generator _heart_points)
            pts = []
            for t in range(41):
                th = math.pi * t / 20.0
                hx = 16 * math.sin(th) ** 3
                hy = (13 * math.cos(th) - 5 * math.cos(2 * th)
                      - 2 * math.cos(3 * th) - math.cos(4 * th))
                pts.append((W / 2 + hx * W / 38.0, H / 2 - hy * H / 38.0))
            d.polygon(pts, fill=col)
        tile = tile.resize((max(1, int(w)), max(1, int(h))), Image.BICUBIC)
        return self._tint(tile, tint_value) if tint_value else tile

    def _bitmap_tile(self, text, bf_el, extra):
        """Render text with the face's BitmapFont glyph bitmaps."""
        from PIL import Image
        chars = self.bitmap_fonts.get(bf_el.get("family", ""))
        if not chars:
            self._note(f"bitmapfont-missing:{bf_el.get('family')}")
            return None
        size = float(bf_el.get("size", 0)) or None
        heights = [v[2] for v in chars.values() if v[2]] or [size or 20]
        scale = (size / heights[0]) if size else 1.0
        spacing = 0.0
        if bf_el.get("letterSpacing"):
            try:
                lv = float(bf_el.get("letterSpacing"))
                spacing = lv * (size or heights[0]) if abs(lv) < 3 else lv
            except ValueError:
                spacing = 0.0
        glyphs, total_w, max_h = [], 0.0, 1
        for ch in text:
            entry = chars.get(ch) or chars.get(ch.upper()) or chars.get(" ")
            if entry is None:
                self._note(f"bitmapfont-glyph:{ch}")
                glyphs.append(None)
                total_w += (size or heights[0]) * 0.5 + spacing
                continue
            res, cw, chh = entry
            path = os.path.join(self.res_dir, "drawable", res + ".png")
            if not os.path.exists(path):
                self._note(f"missing-resource:{res}")
                glyphs.append(None)
                total_w += cw * scale + spacing
                continue
            g = Image.open(path).convert("RGBA")
            gw, gh = max(1, int(round(cw * scale))), max(1, int(round(chh * scale)))
            if g.size != (gw, gh):
                g = g.resize((gw, gh), Image.BICUBIC)
            g = self._tint(g, bf_el.get("color"))
            glyphs.append(g)
            total_w += cw * scale + spacing
            max_h = max(max_h, gh)
        if not any(glyphs):
            return None
        tile = Image.new("RGBA", (max(1, int(math.ceil(total_w))), max_h), (0, 0, 0, 0))
        cx = 0.0
        for ch, g in zip(text, glyphs):
            entry = chars.get(ch) or chars.get(ch.upper()) or chars.get(" ")
            adv = (entry[1] * scale if entry else (size or heights[0]) * 0.5)
            if g is not None:
                tile.paste(g, (int(round(cx)), max_h - g.height), g)
            cx += adv + spacing
        return tile

    def _gradient_tile(self, grad_el, w, h, extra):
        """Linear/Radial/Sweep gradient tile (0..w, 0..h local coords)."""
        from PIL import Image
        stops = []
        for c in grad_el:
            if c.tag in ("Color", "Stop"):
                try:
                    off = float(c.get("offset", len(stops) / 4.0))
                except ValueError:
                    off = 0.0
                stops.append((off, _color(c.get("color"), self.config, self, extra)))
            elif c.tag == "WeightedStroke":
                stops.append((0.0, _color(c.get("color"), self.config, self, extra)))
        if not stops:
            return None
        stops.sort(key=lambda s: s[0])

        def at(t):
            if t <= stops[0][0]:
                return stops[0][1]
            for (o0, c0), (o1, c1) in zip(stops, stops[1:]):
                if t <= o1:
                    f = 0.0 if o1 == o0 else (t - o0) / (o1 - o0)
                    return tuple(int(c0[i] + (c1[i] - c0[i]) * f) for i in range(4))
            return stops[-1][1]

        img = Image.new("RGBA", (max(1, int(w)), max(1, int(h))))
        px = img.load()
        if grad_el.tag == "RadialGradient":
            cx = float(grad_el.get("centerX", w / 2)); cy = float(grad_el.get("centerY", h / 2))
            rad = max(float(grad_el.get("radius", max(w, h) / 2)), 1.0)
            for yy in range(img.height):
                for xx in range(img.width):
                    px[xx, yy] = at(min(1.0, math.hypot(xx - cx, yy - cy) / rad))
        elif grad_el.tag == "SweepGradient":
            cx = float(grad_el.get("centerX", w / 2)); cy = float(grad_el.get("centerY", h / 2))
            for yy in range(img.height):
                for xx in range(img.width):
                    px[xx, yy] = at((math.degrees(math.atan2(yy - cy, xx - cx)) + 180) / 360.0)
        else:  # LinearGradient
            x0 = float(grad_el.get("x1", 0)); y0 = float(grad_el.get("y1", 0))
            x1 = float(grad_el.get("x2", w)); y1 = float(grad_el.get("y2", 0))
            dx, dy = x1 - x0, y1 - y0
            den = dx * dx + dy * dy or 1.0
            for yy in range(img.height):
                for xx in range(img.width):
                    t = ((xx - x0) * dx + (yy - y0) * dy) / den
                    px[xx, yy] = at(max(0.0, min(1.0, t)))
        return img

    def tag_PartImage(self, el, canvas, ox, oy, extra):
        from PIL import Image
        x, y = ox + float(el.get("x", 0)), oy + float(el.get("y", 0))
        w, h = float(el.get("width", 0)), float(el.get("height", 0))
        img_el = el.find("Image")
        if img_el is None:
            return
        res = img_el.get("resource", "")
        if res.startswith("[COMPLICATION"):
            tile = self._sample_icon_tile(res, w, h, el.get("tintColor"), extra)
            if tile is None:
                self._note(f"complication-image:{res}")
                return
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
        w = int(float(el.get("width", 0))) or 450
        h = int(float(el.get("height", 0))) or 450
        layer = Image.new("RGBA", (max(1, w * ss), max(1, h * ss)), (0, 0, 0, 0))
        d = ImageDraw.Draw(layer)
        for shape in el:
            if shape.tag in ("Transform", "Variant"):
                continue
            self._draw_shape(d, shape, ss, extra, layer)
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

    def _gradient_for(self, parent_el, w, h, extra):
        if parent_el is None:
            return None
        for tag in ("LinearGradient", "RadialGradient", "SweepGradient"):
            g = parent_el.find(tag)
            if g is not None:
                return self._gradient_tile(g, w, h, extra)
        return None

    def _draw_shape(self, d, shape, ss, extra, layer=None):
        from PIL import Image, ImageDraw
        fill_el, stroke_el = shape.find("Fill"), shape.find("Stroke")
        fill = _color(fill_el.get("color"), self.config, self, extra) if fill_el is not None else None
        stroke = _color(stroke_el.get("color"), self.config, self, extra) if stroke_el is not None else None
        thick = float(stroke_el.get("thickness", 1)) if stroke_el is not None else 1
        grad = None
        if fill_el is not None:
            sw = float(shape.get("width", 0)) or 100.0
            sh = float(shape.get("height", 0)) or 100.0
            grad = self._gradient_for(fill_el, int(sw * ss), int(sh * ss), extra)
        if stroke_el is not None:
            ws = stroke_el.find("WeightedStroke")
            if ws is not None:
                stroke = _color(ws.get("color"), self.config, self, extra)
                self._note("weighted-stroke:flattened")
                try:
                    thick = float(ws.get("thickness", thick))
                except (TypeError, ValueError):
                    pass
            sg = self._gradient_for(stroke_el, layer.width if layer is not None else 100,
                                    layer.height if layer is not None else 100, extra)
            if sg is not None:
                self._note("stroke-gradient:flattened")
                stroke = sg.getpixel((sg.width // 2, sg.height // 2))
        if fill is not None and fill[3] == 0:
            fill = None
        if stroke is not None and stroke[3] == 0:
            stroke = None
        if shape.tag == "Ellipse":
            box = [float(shape.get(k)) * ss for k in ("x", "y")]
            box += [(float(shape.get("x")) + float(shape.get("width"))) * ss,
                    (float(shape.get("y")) + float(shape.get("height"))) * ss]
            if grad is not None and layer is not None:
                mask = Image.new("L", layer.size, 0)
                ImageDraw.Draw(mask).ellipse(box, fill=255)
                full = Image.new("RGBA", layer.size, (0, 0, 0, 0))
                full.paste(grad, (int(box[0]), int(box[1])))
                layer.paste(full, (0, 0), mask)
            elif fill:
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
            box = [cx - rw, cy - rh, cx + rw, cy + rh]
            ps, pe = start - 90, end - 90
            if fill:
                d.pieslice(box, ps, pe, fill=fill)
            if stroke:
                if abs((end - start) % 360) < 0.01 and end != start:
                    d.ellipse(box, outline=stroke, width=max(1, int(thick * ss)))
                else:
                    d.arc(box, ps, pe, fill=stroke, width=max(1, int(thick * ss)))
                    if stroke_el is not None and stroke_el.get("cap") == "ROUND":
                        for ang in (start, end):
                            a = math.radians(ang - 90)
                            ex, ey = cx + rw * math.cos(a), cy + rh * math.sin(a)
                            r = thick * ss / 2
                            d.ellipse([ex - r, ey - r, ex + r, ey + r], fill=stroke)
        elif shape.tag in ("Rectangle", "RoundRectangle"):
            box = [float(shape.get(k)) * ss for k in ("x", "y")]
            box += [(float(shape.get("x")) + float(shape.get("width"))) * ss,
                    (float(shape.get("y")) + float(shape.get("height"))) * ss]
            r = float(shape.get("cornerRadiusX", 0)) * ss if shape.tag == "RoundRectangle" else 0
            if grad is not None and layer is not None:
                mask = Image.new("L", layer.size, 0)
                md = ImageDraw.Draw(mask)
                if r:
                    md.rounded_rectangle(box, radius=r, fill=255)
                else:
                    md.rectangle(box, fill=255)
                full = Image.new("RGBA", layer.size, (0, 0, 0, 0))
                full.paste(grad, (int(box[0]), int(box[1])))
                layer.paste(full, (0, 0), mask)
                fill = None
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

    def _text_tile(self, text, font_el, extra):
        from PIL import Image, ImageDraw
        if not text:
            return None
        if font_el is not None and font_el.tag == "BitmapFont":
            tile = self._bitmap_tile(text, font_el, extra)
            if tile is not None:
                return tile
            # fall through to facefont approximation for missing glyphs
        size = float(font_el.get("size", 20)) if font_el is not None else 20
        color = _color(font_el.get("color"), self.config, self, extra) if font_el is not None else (255, 255, 255, 255)
        f = self.font(size)
        weight = font_el.get("weight", "") if font_el is not None else ""
        stroke = 1 if weight in ("BLACK", "EXTRA_BOLD") else 0
        spacing = 0.0
        if font_el is not None and font_el.get("letterSpacing"):
            try:
                lv = float(font_el.get("letterSpacing"))
                spacing = lv * size if abs(lv) < 3 else lv
            except ValueError:
                spacing = 0.0
        line_h = size
        if font_el is not None and font_el.get("lineHeight"):
            try:
                lh = float(font_el.get("lineHeight"))
                line_h = size * lh if lh < 10 else lh
            except ValueError:
                line_h = size
        lines = text.split("\n")
        tmp = ImageDraw.Draw(Image.new("RGBA", (4, 4)))

        def line_width(s):
            return sum(f.getlength(ch) + spacing for ch in s) if spacing else f.getlength(s)

        box = tmp.textbbox((0, 0), lines[0] or "Ag", font=f)
        w = max(1, int(math.ceil(max(line_width(s) for s in lines))) + 4)
        h = max(1, int((box[3] - box[1]) + line_h * (len(lines) - 1)) + 4)
        tile = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        td = ImageDraw.Draw(tile)
        for li, line in enumerate(lines):
            y0 = 2 - box[1] + li * line_h
            if spacing:
                cx = 2.0
                for ch in line:
                    td.text((cx - box[0], y0), ch, font=f, fill=color, stroke_width=stroke, stroke_fill=color)
                    cx += f.getlength(ch) + spacing
            else:
                td.text((2 - box[0], y0), line, font=f, fill=color, stroke_width=stroke, stroke_fill=color)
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
        from PIL import Image
        font_el = el.find("Font")
        if font_el is None:
            font_el = el.find("BitmapFont")
        text = self.resolve_text(font_el, extra)
        if not text:
            return
        cx = ox + float(el.get("centerX"))
        cy = oy + float(el.get("centerY"))
        rx = float(el.get("width")) / 2
        ry = float(el.get("height", el.get("width"))) / 2
        r = max((rx + ry) / 2, 1.0)
        start, end = float(el.get("startAngle", 0)), float(el.get("endAngle", 360))
        clockwise = el.get("direction", "CLOCKWISE") != "COUNTER_CLOCKWISE"
        align = el.get("align", "CENTER")
        f = self.font(float(font_el.get("size", 20)) if font_el is not None and font_el.tag == "Font" else 20)
        widths = []
        for ch in text:
            t = self._text_tile(ch, font_el, extra)
            widths.append(t.width if t is not None else f.getlength(ch))
        total_ang = sum(widths) / r * 180 / math.pi
        # Direction-aware sweep: for COUNTER_CLOCKWISE arcs the
        # angular extent runs from start down to end, so the centre
        # is start - sweep/2 (not the 330deg wrap of (end-start)%360,
        # which placed flipped labels in the opposite quadrant).
        sweep = ((end - start) if clockwise else (start - end)) % 360 or 360.0
        if align == "START":
            cur = start
        elif align == "END":
            cur = start + sweep - total_ang if clockwise else start - sweep + total_ang
        else:
            mid = start + sweep / 2 if clockwise else start - sweep / 2
            cur = mid - total_ang / 2 if clockwise else mid + total_ang / 2
        for ch, chw in zip(text, widths):
            step = chw / r * 180 / math.pi
            a = cur + step / 2 if clockwise else cur - step / 2
            tile = self._text_tile(ch, font_el, extra)
            if tile is None:
                continue
            rad = math.radians(a)
            px, py = cx + rx * math.sin(rad), cy - ry * math.cos(rad)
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
        hh, mm, ss = PREVIEW_TIME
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
                self.render_node(hand, canvas, ox, oy, extra)
                continue
            x = ox + float(hand.get("x", 0)); y = oy + float(hand.get("y", 0))
            w, h = float(hand.get("width", 0)), float(hand.get("height", 0))
            layer = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
            kids = [c for c in hand if c.tag not in ("Variant", "Transform")]
            if kids:
                for kid in kids:
                    self.render_node(kid, layer, x, y, extra)
            else:
                res = hand.get("resource")
                path = os.path.join(self.res_dir, "drawable", res + ".png")
                if not os.path.exists(path):
                    self._note(f"missing-resource:{res}")
                    continue
                tile = Image.open(path).convert("RGBA")
                if (tile.width, tile.height) != (int(w), int(h)):
                    tile = tile.resize((max(1, int(w)), max(1, int(h))), Image.BICUBIC)
                tile = self._tint(tile, hand.get("tintColor"))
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
        for child in el:
            if child.tag == "Compare":
                name = child.get("expression")
                val = self.eval_expr(exprs.get(name, name), extra)
                if val:
                    for gc in child:
                        self.render_node(gc, canvas, ox, oy, extra)
            elif child.tag != "Expressions":
                self.render_node(child, canvas, ox, oy, extra)

    def tag_Compare(self, el, canvas, ox, oy, extra):
        for gc in el:
            self.render_node(gc, canvas, ox, oy, extra)

    def tag_ComplicationSlot(self, el, canvas, ox, oy, extra):
        x, y = ox + float(el.get("x", 0)), oy + float(el.get("y", 0))
        is_arc = el.find("BoundingArc") is not None
        if is_arc:
            samples = ARC_SAMPLE.get(self.slug, ["68", "5,275", "28°", "70"])
            text = samples[self._arc_index % len(samples)]
            self._arc_index += 1
        else:
            samples = SLOT_SAMPLE.get(self.slug, ["68"])
            text = samples[self._slot_index % len(samples)]
            self._slot_index += 1
        fraction = RANGED_FRACTION.get(text, 0.65)
        slot_extra = dict(extra or {})
        slot_extra.update({
            "COMPLICATION.TEXT": text, "COMPLICATION.TITLE": "",
            "COMPLICATION.RANGED_VALUE_VALUE": fraction * 100,
            "COMPLICATION.RANGED_VALUE_MIN": 0, "COMPLICATION.RANGED_VALUE_MAX": 100,
            "COMPLICATION.GOAL_PROGRESS_VALUE": fraction * 100,
        })
        policy = el.find("DefaultProviderPolicy")
        want = policy.get("defaultSystemProviderType") if policy is not None else None
        chosen = None
        for comp in el.findall("Complication"):
            if comp.get("type") == want:
                chosen = comp
                break
        if chosen is None:
            comps = el.findall("Complication")
            chosen = comps[0] if comps else None
        if chosen is None:
            return
        for child in chosen:
            self.render_node(child, canvas, x, y, slot_extra)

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


def render_preview_from_xml(slug):
    renderer = Renderer(slug)
    return renderer.render(), list(renderer.unsupported)


def main():
    import sys
    slugs = sys.argv[1:]
    if not slugs:
        slugs = sorted(d for d in os.listdir(ROOT)
                       if os.path.exists(os.path.join(ROOT, d, "src", "main", "res", "raw", "watchface.xml")))
    for slug in slugs:
        img, unsupported = render_preview_from_xml(slug)
        out = os.path.join(ROOT, slug, "src", "main", "res", "drawable", "preview.png")
        img.convert("RGBA").save(out)
        print(f"{slug}: wrote {out} unsupported={unsupported}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
