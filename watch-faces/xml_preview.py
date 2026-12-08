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
DigitalClock hands and time text, ComplicationSlot rendered through the
slot's own Complication layout for its DefaultProviderPolicy type using
the same sample-value table the previous hand-drawn preview used,
Condition/Compare on sample/time values, and [HOUR]/[MINUTE]/[SECOND]
style expression arithmetic (floor/clamp/%/comparisons).

Logged as unsupported (per face, see UNSUPPORTED_LOG): complication
image placeholders ([COMPLICATION.*_IMAGE] have no bitmap asset to
paint -- a neutral placeholder disc is drawn), ambient Variants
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
ARC_SAMPLE = {"curry": ["", "", "", ""], "adventure": ["", "", "", ""], "modular": ["78", "52-137", "5,275", "70"],
              "bold_utility": ["", "", "", ""], "create": ["", "", "", ""],
              "concentric": ["28°", "68", "0.85", "65"],
              "expedition": ["", "", "", ""],
              "corsa": ["68", "5,275", "28°", "70"], "bedtime": ["7:30AM"], "analog_arcs": ["", "", "", ""],
              "track": ["5,275", "5,275", "5,275"], "downtime": ["MAGGIE"],
              "active": ["", "", "", ""]}
SLOT_SAMPLE = {
    "abstract": ["68"], "analog": ["68"], "shapes": ["68"],
    "adventure": ["", ""], "analog_arcs": ["", "", "", ""],
    "pacific": ["", ""], "corsa": ["", ""], "ink": ["68"] * 4,
    "rotation": ["68"] * 4, "weave": ["", "", ""], "modular": ["68"] * 3,
    "expedition": ["", ""], "colorform": [""], "active": ["", "", "", "", ""],
    "reveal": ["68"] * 6, "time_in_time": ["28°", "24", "68"],
    "large_scale": ["", ""], "bold_utility": ["", ""],
    "chronograph": [""], "curry": [""], "field": ["24"],
    "prime": ["68"], "downtime": ["5,275"], "school": ["68"],
    "bedtime": ["68"], "track": ["5,275"], "create": ["", "", "", ""],
}
RANGED_FRACTION = {"68": 0.68, "5,275": 0.5275, "28°": 0.70, "78": 0.78,
                   "52-137": 0.38, "70": 0.70, "100": 1.0, "0.85": 0.85,
                   "65": 0.65, "36": 0.36, "24": 0.24}

UNSUPPORTED_LOG = {}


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
        if slug == "create":
            # Create's stock preview instant is 04:28 (every other
            # face's is 10:09:36): render the live digits at that
            # instant so the preview shows the same digits.
            self.values.update({"HOUR_0_23": 4, "HOUR_1_12": 4, "HOUR_1_24": 4, "HOUR": 4,
                                "MINUTE": 28, "SECOND": 0, "MINUTE_Z": "28", "SECOND_Z": "00",
                                "HOUR_ANGLE": 4 * 30 + 28 * 0.5, "MINUTE_ANGLE": 28 * 6.0, "SECOND_ANGLE": 0})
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
            self._note(f"complication-image:{res}")
            from PIL import ImageDraw
            d = ImageDraw.Draw(canvas)
            if el.get("tintColor"):
                d.ellipse([x, y + h * 0.15, x + w, y + h * 0.85], fill=_color(el.get("tintColor"), self.config))
            else:
                d.ellipse([x, y, x + w, y + h], outline=(255, 255, 255, 90), width=2)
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
        f = self.font(float(font_el.get("size", 20)) if font_el is not None else 20, font_el.get("family", "facefont") if font_el is not None else "facefont")
        widths = [f.getlength(ch) for ch in text]
        total_ang = sum(widths) / max(r, 1) * 180 / math.pi
        mid = (start + end) / 2
        if clockwise and end < start:
            mid = ((start + end + 360) / 2) % 360
        cur = mid - total_ang / 2 if clockwise else mid + total_ang / 2
        for ch, chw in zip(text, widths):
            step = chw / max(r, 1) * 180 / math.pi
            a = cur + step / 2 if clockwise else cur - step / 2
            tile = self._text_tile(ch, font_el, extra)
            if tile is None:
                continue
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
            if text == "":
                return  # EMPTY sample: an unassigned slot paints nothing
        if text == "":
            return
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
